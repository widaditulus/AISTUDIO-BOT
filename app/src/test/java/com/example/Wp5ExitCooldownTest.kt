package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.LogStatus
import com.example.model.MacroTimeframe
import com.example.model.OhlcvCandle
import com.example.model.OpenPosition
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.VirtualWallets
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP5 [P0] — Cooldown setelah jual (live & paper) wajib persisten lintas restart,
 * mencegah re-entry pada closed candle yang sama, tidak menghalangi SO2–SO4 maupun exit,
 * serta tidak menambah I/O SQLite/disk di dalam `botMutationMutex` atau `_uiState.update`.
 */
class Wp5ExitCooldownTest {

  private fun sourceRoot(): File =
    sequenceOf(File("src/main/java"), File("app/src/main/java"))
      .firstOrNull { it.isDirectory }
      ?: error("Source root app/src/main/java tidak ditemukan dari ${File(".").absolutePath}")

  private fun readSource(relativePath: String): String =
    File(sourceRoot(), relativePath).readText()

  private fun extractFunctionBody(source: String, functionSignaturePrefix: String): String {
    val start = source.indexOf(functionSignaturePrefix)
    assertTrue("Fungsi tidak ditemukan: $functionSignaturePrefix", start >= 0)
    val braceStart = source.indexOf('{', start)
    assertTrue("Kurung pembuka tidak ditemukan untuk: $functionSignaturePrefix", braceStart >= 0)
    var depth = 0
    for (i in braceStart until source.length) {
      when (source[i]) {
        '{' -> depth++
        '}' -> {
          depth--
          if (depth == 0) return source.substring(start, i + 1)
        }
      }
    }
    error("Kurung penutup tidak seimbang untuk: $functionSignaturePrefix")
  }

  private fun uptrendCandles(count: Int, stepSec: Long, endPrice: Double, nowSec: Long): List<OhlcvCandle> {
    val start = endPrice - 0.15 * (count - 1)
    return (0 until count).map { i ->
      val close = (start + 0.15 * i).coerceAtLeast(1.0)
      val open = (close - 0.08).coerceAtLeast(1.0)
      OhlcvCandle(
        timestampSec = nowSec - (count - 1 - i) * stepSec,
        open = open,
        high = close * 1.004,
        low = open * 0.996,
        close = close,
        volume = 1_500.0 + (i % 5) * 100.0,
      )
    }
  }

  private fun profitablePaperState(): BotState = BotState(
    executionMode = BotExecutionMode.PAPER_SIMULATION,
    isRunning = true,
    wallets = VirtualWallets(
      usdtAvailable = 500.0,
      idrAvailable = 0.0,
      usdtInitialCapital = 500.0,
      idrInitialCapital = 0.0,
    ),
    config = BotConfig(
      targetExchange = Exchange.BINANCE,
      activePairs = setOf("BTC/USDT"),
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      entryTimeframe = ShortTimeframe.M15,
      orderCapital = 100.0,
      takeProfitPercent = 1.5,
      lossCooldownMinutes = 30,
      holdUntilProfitEnabled = true,
      noLossSellEnabled = true,
      trailingStopEnabled = true,
    ),
  )

  @Test
  fun `full sell cooldown persists across engine restart and blocks live and paper re-entry`() {
    val engineSource = readSource("com/example/data/bot/PaperTradingBotEngine.kt")
    val dataStoreSource = readSource("com/example/data/local/SettingsDataStore.kt")
    val vmSource = readSource("com/example/ui/QuantPulseViewModel.kt")
    val modelsSource = readSource("com/example/model/QuantModels.kt")

    // 1. Cooldown tidak boleh lagi bergantung pada ConcurrentHashMap in-memory
    assertFalse(
      "PaperTradingBotEngine tidak boleh menyimpan cooldown hanya di ConcurrentHashMap in-memory",
      engineSource.contains("pairExitCooldownUntilMillis"),
    )

    // 2. BotState & SettingsDataStore wajib menyimpan cooldown + closed candle ts secara persisten
    assertTrue(
      "BotState harus memiliki field persisten exitCooldownUntilByPair",
      modelsSource.contains("exitCooldownUntilByPair"),
    )
    assertTrue(
      "BotState harus memiliki field persisten lastExitClosedCandleTsByPair",
      modelsSource.contains("lastExitClosedCandleTsByPair"),
    )
    assertTrue(
      "BotState harus menyediakan SSOT isPairInExitCooldown",
      modelsSource.contains("fun isPairInExitCooldown("),
    )
    assertTrue(
      "SettingsDataStore harus menyimpan exit cooldown secara persisten",
      dataStoreSource.contains("BOT_EXIT_COOLDOWN_UNTIL_JSON") &&
        dataStoreSource.contains("BOT_LAST_EXIT_CANDLE_TS_JSON"),
    )

    // 3. Jalur Live wajib memeriksa isPairInExitCooldown sebelum entry BUY baru
    val liveCycleBody = extractFunctionBody(vmSource, "private suspend fun evaluateLiveSpotBotCycle(")
    assertTrue(
      "evaluateLiveSpotBotCycle wajib menolak entry baru selama isPairInExitCooldown",
      liveCycleBody.contains("isPairInExitCooldown("),
    )

    // 4. Perilaku lintas restart: Engine #1 jual penuh -> Engine #2 baru (memori kosong) tetap menolak entry
    val settings = AppSettings()
    val engine1 = PaperTradingBotEngine()
    val opened = engine1.openVirtualLongPosition(
      currentState = profitablePaperState(),
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 100.0,
      capital = 50.0,
      signalScore = 85,
      entryTfLabel = "15m",
      settings = settings,
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      reasonOverride = "test-entry",
      enforceWalletBalance = true,
    )
    val posId = opened.openPositions.first().id
    val lifted = opened.copy(
      openPositions = opened.openPositions.map {
        it.copy(currentPrice = 104.0, bestBidPrice = 104.0, bestAskPrice = 104.05)
      },
    )
    val afterFullSell = engine1.closePositionWithGuard(
      currentState = lifted,
      positionId = posId,
      settings = settings,
    ).first
    assertTrue("Posisi paper harus tertutup setelah jual penuh", afterFullSell.openPositions.isEmpty())
    assertTrue("closedTrades harus bertambah 1", afterFullSell.closedTrades.size == 1)

    // Engine #2 baru mensimulasikan proses mati & aplikasi restart
    val nowSec = afterFullSell.closedTrades.first().closedAtMillis / 1_000L
    val ticker = LiveTickerSnapshot(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      lastPrice = 104.0,
      high24h = 105.0,
      low24h = 99.0,
      change24hPct = 2.0,
      latencyMs = 15L,
      fetchedAtMillis = nowSec * 1_000L,
    )
    val shortMap = mapOf(
      ShortTimeframe.M5 to uptrendCandles(80, 300L, 104.0, nowSec),
      ShortTimeframe.M10 to uptrendCandles(80, 600L, 104.0, nowSec),
      ShortTimeframe.M15 to uptrendCandles(80, 900L, 104.0, nowSec),
      ShortTimeframe.M60 to uptrendCandles(80, 3_600L, 104.0, nowSec),
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to uptrendCandles(240, 14_400L, 104.0, nowSec),
      MacroTimeframe.D1 to uptrendCandles(240, 86_400L, 104.0, nowSec),
      MacroTimeframe.W1 to uptrendCandles(240, 604_800L, 104.0, nowSec),
    )
    val analysis = QuantIndicatorEngine().buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = ticker,
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      feeProfile = settings.feeProfileFor(Exchange.BINANCE, "BTC/USDT"),
    )
    val engine2 = PaperTradingBotEngine()
    val (afterRestartEval, _) = engine2.evaluateBotWithRealMarket(
      currentState = afterFullSell,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      livePricesByKey = mapOf("binance|BTC/USDT" to 104.0),
      settings = settings,
    )
    assertTrue(
      "Engine baru pasca-restart WAJIB menolak entry baru selama masa cooldown setelah jual penuh",
      afterRestartEval.openPositions.isEmpty(),
    )
  }

  @Test
  fun `same closed candle does not trigger second entry after profit cooldown timer expires`() {
    val engineSource = readSource("com/example/data/bot/PaperTradingBotEngine.kt")
    assertTrue(
      "evaluateBotWithRealMarket wajib memeriksa latestClosedCandleTimestampSec untuk mencegah double entry pada closed candle yang sama",
      engineSource.contains("latestClosedCandleTimestampSec"),
    )
    val modelsSource = readSource("com/example/model/QuantModels.kt")
    assertTrue(
      "BotState harus mendukung pemeriksaan lastExitClosedCandleTsByPair di isPairInExitCooldown",
      modelsSource.contains("latestClosedCandleTsSec"),
    )

    val exitTimeMs = 1_765_000_000_000L
    val closedCandleTs = (exitTimeMs / 1_000L) - 900L
    val stateAfterProfitSell = profitablePaperState().withRecordedFullExitCooldown(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      isLive = false,
      closedAtMillis = exitTimeMs,
      realizedNetPnl = 2.5,
      exitClosedCandleTsSec = closedCandleTs,
    )

    // 1. 30 detik setelah jual -> ditolak (timer cooldown 60s masih aktif)
    assertTrue(
      "Harus ditolak 30s setelah jual (timer cooldown 60s)",
      stateAfterProfitSell.isPairInExitCooldown(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        isLive = false,
        nowMillis = exitTimeMs + 30_000L,
        latestClosedCandleTsSec = closedCandleTs,
      ),
    )

    // 2. 120 detik setelah jual (timer 60s sudah habis) TETAPI closed candle masih sama -> tetap ditolak!
    assertTrue(
      "Harus tetap ditolak pada closed candle yang sama walau timer 60s sudah lewat",
      stateAfterProfitSell.isPairInExitCooldown(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        isLive = false,
        nowMillis = exitTimeMs + 120_000L,
        latestClosedCandleTsSec = closedCandleTs,
      ),
    )

    // 3. Setelah closed candle baru selesai (+900s) & timer habis -> diizinkan kembali
    assertFalse(
      "Harus diizinkan saat timer sudah lewat dan closed candle baru sudah selesai",
      stateAfterProfitSell.isPairInExitCooldown(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        isLive = false,
        nowMillis = exitTimeMs + 120_000L,
        latestClosedCandleTsSec = closedCandleTs + 900L,
      ),
    )

    // 4. Live dan Paper cooldown terisolasi (penjualan simulasi tidak mengunci live)
    assertFalse(
      "Cooldown PAPER tidak boleh memblokir mode LIVE",
      stateAfterProfitSell.isPairInExitCooldown(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        isLive = true,
        nowMillis = exitTimeMs + 30_000L,
        latestClosedCandleTsSec = closedCandleTs,
      ),
    )
  }

  @Test
  fun `partial sell keeps position open for SO and exit without blocking NO_LOSS_SELL or emergency exit`() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val fee = settings.feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    val livePos = OpenPosition(
      id = "live-pos-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      entryPrice = 100.0,
      currentPrice = 103.0,
      highestPriceSeen = 104.0,
      breakEvenPrice = 100.2,
      bestBidPrice = 103.0,
      bestAskPrice = 103.05,
      capitalAllocated = 100.0,
      acquiredCoinQty = 1.0,
      entryFeeAndTaxPaid = 0.1,
      roundTripFeeTaxPct = fee.totalRoundTripPct,
      unrealizedNetPnlPercent = 2.8,
      unrealizedNetPnlValue = 2.8,
      isLiveOrder = true,
      openedAtLabel = "01/01 00:00",
      openedAtMillis = 1_765_000_000_000L,
      activeTranches = 1,
      maxTranches = 4,
    )
    val initialLive = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      isRunning = true,
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        activePairs = setOf("BTC/USDT"),
        strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
        entryTimeframe = ShortTimeframe.M15,
        orderCapital = 100.0,
        takeProfitPercent = 1.5,
        lossCooldownMinutes = 30,
        holdUntilProfitEnabled = true,
        noLossSellEnabled = true,
        trailingStopEnabled = true,
      ),
      openPositions = listOf(livePos),
    )

    // Jual parsial (0.4 dari 1.0 koin)
    val afterPartial = engine.recordLiveSellExecution(
      currentState = initialLive,
      positionId = livePos.id,
      result = LiveOrderExecutionResult(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        side = "SELL",
        orderId = "ord-partial-1",
        clientOrderId = "cid-partial-1",
        executedCoinQty = 0.4,
        executedPrice = 103.0,
        quoteTotal = 41.2,
        estimatedFee = 0.04,
        estimatedTax = 0.0,
      ),
      actionLabel = "TP PARTIAL",
      status = LogStatus.CLOSED,
    )
    assertEquals("Sisa posisi harus tetap terbuka", 1, afterPartial.openPositions.size)
    assertEquals(0.6, afterPartial.openPositions.first().acquiredCoinQty, 1e-6)
    assertTrue(
      "Jual parsial tidak boleh mengaktifkan exitCooldownUntilByPair",
      afterPartial.exitCooldownUntilByPair.isEmpty(),
    )
    // Exit candidate (NO_LOSS_SELL / TP trailing) untuk sisa posisi TIDAK boleh terblokir cooldown
    val liveExits = engine.findLiveExitCandidates(
      botState = afterPartial,
      settings = settings,
    )
    assertTrue("Exit sisa posisi setelah jual parsial tidak boleh terblokir", liveExits.isNotEmpty())

    // Paper exit (NO_LOSS_SELL / TP) juga TIDAK boleh terblokir meskipun closedTrades mencatat full sell sebelumnya
    val recentFullSellRecord = ClosedTradeRecord(
      id = "prev-paper-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      entryPrice = 95.0,
      exitPrice = 98.0,
      coinQty = 0.5,
      capitalAllocated = 47.5,
      grossProceeds = 49.0,
      entryFeeTax = 0.05,
      exitFeeTax = 0.05,
      totalFeeTax = 0.1,
      grossPnlValue = 1.5,
      netPnlValue = 1.4,
      netPnlPct = 2.9,
      exitReason = "TP NET HIT",
      openedAtLabel = "01/01 00:00",
      openedAtMillis = System.currentTimeMillis() - 120_000L,
      closedAtLabel = "01/01 00:01",
      closedAtMillis = System.currentTimeMillis() - 5_000L,
      isLiveOrder = false,
      quoteCurrency = "USDT",
    )
    val paperOpenWithCooldown = profitablePaperState().copy(
      openPositions = listOf(
        livePos.copy(
          id = "paper-pos-1",
          isLiveOrder = false,
          entryPrice = 100.0,
          currentPrice = 104.0,
          highestPriceSeen = 105.0,
          peakPriceSinceBep = 105.0,
          bestBidPrice = 104.0,
        ),
      ),
      closedTrades = listOf(recentFullSellRecord),
    )
    val (afterPaperExit, paperMutated) = engine.evaluatePaperExitsOnly(
      currentState = paperOpenWithCooldown,
      livePricesByKey = mapOf("binance|BTC/USDT" to 104.0),
      settings = settings,
    )
    assertTrue("Exit paper (NO_LOSS_SELL / TP) tidak boleh terhalang cooldown", paperMutated)
    assertTrue("Posisi paper yang memenuhi TP harus ditutup", afterPaperExit.openPositions.isEmpty())

    // SO2–SO4 check di PaperTradingBotEngine & QuantPulseViewModel tidak boleh dicegat cooldown
    val vmSource = readSource("com/example/ui/QuantPulseViewModel.kt")
    val liveSoBody = extractFunctionBody(vmSource, "private suspend fun executeLiveSafetyOrderIfEligible(")
    assertFalse(
      "executeLiveSafetyOrderIfEligible (SO2–SO4) tidak boleh terhalang isPairInExitCooldown",
      liveSoBody.contains("isPairInExitCooldown"),
    )
  }
}
