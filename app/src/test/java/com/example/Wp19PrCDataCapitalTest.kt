package com.example

import com.example.data.bot.AntriBuyPlan
import com.example.data.bot.AntriBuyPlanInput
import com.example.data.bot.AntriBuyPlanner
import com.example.data.bot.MakerFirstLiveGate
import com.example.data.bot.PendingOrderReconciler
import com.example.data.network.assembleIndodaxShortTermCandlesFailClosed
import com.example.data.network.assembleShortTermCandlesFailClosed
import com.example.data.network.candleBundleValidity
import com.example.data.quant.BearishEntryGate
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroTimeframe
import com.example.model.MarketRegime
import com.example.model.OhlcvCandle
import com.example.model.PendingOrder
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.VirtualWallets
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP19 PR-C — Integritas Data & Modal: T6, T7, T9.
 */
class Wp19PrCDataCapitalTest {

  private val engine = QuantIndicatorEngine()

  private fun readSource(relativeUnderJava: String): String {
    val candidates = sequenceOf(
      File("src/main/java/com/example/$relativeUnderJava"),
      File("app/src/main/java/com/example/$relativeUnderJava"),
    )
    return candidates.first { it.isFile }.readText()
  }

  private fun candles(count: Int, startSec: Long, stepSec: Long, price: Double): List<OhlcvCandle> =
    (0 until count).map { i ->
      OhlcvCandle(
        timestampSec = startSec + i * stepSec,
        open = price,
        high = price * 1.01,
        low = price * 0.99,
        close = price,
        volume = 100.0 + i,
      )
    }

  private fun s3ShortAndLong(nowSec: Long): Pair<Map<ShortTimeframe, List<OhlcvCandle>>, Map<MacroTimeframe, List<OhlcvCandle>>> {
    val start = nowSec - 80L * 900L
    fun series(step: Long, price: Double) = candles(80, start, step, price)
    val shortMap = mapOf(
      ShortTimeframe.M5 to series(300L, 100.0),
      ShortTimeframe.M10 to series(600L, 100.0),
      ShortTimeframe.M15 to series(900L, 100.0),
      ShortTimeframe.M60 to series(3600L, 100.0),
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to series(14400L, 100.0),
      MacroTimeframe.D1 to series(86400L, 100.0),
      MacroTimeframe.W1 to series(604800L, 100.0),
    )
    return shortMap to longMap
  }

  @Test
  fun t6_failedTimeframeStaysEmptyAndNeverSubstitutesAnotherTf() {
    val c5m = candles(20, 1_700_000_000L, 300L, 101.0)
    val c15m = candles(20, 1_700_000_000L, 900L, 202.0)
    val c1h = candles(20, 1_700_000_000L, 3600L, 303.0)

    val missing5m = assembleShortTermCandlesFailClosed(
      c5m = emptyList(),
      c15m = c15m,
      c1h = c1h,
      resample5mTo10m = engine::resample5mTo10m,
    )
    assertTrue("M5 gagal harus tetap kosong, bukan diisi 15m/1h", missing5m.candles[ShortTimeframe.M5].orEmpty().isEmpty())
    assertTrue("M10 tanpa M5 harus kosong, bukan TF lain", missing5m.candles[ShortTimeframe.M10].orEmpty().isEmpty())
    assertEquals(c15m, missing5m.candles[ShortTimeframe.M15])
    assertEquals(c1h, missing5m.candles[ShortTimeframe.M60])
    assertFalse(missing5m.isDataValid)
    assertTrue(missing5m.candles[ShortTimeframe.M5].orEmpty().none { it.close == 202.0 || it.close == 303.0 })

    val missing15m = assembleShortTermCandlesFailClosed(
      c5m = c5m,
      c15m = emptyList(),
      c1h = c1h,
      resample5mTo10m = engine::resample5mTo10m,
    )
    assertTrue(missing15m.candles[ShortTimeframe.M15].orEmpty().isEmpty())
    assertEquals(c5m, missing15m.candles[ShortTimeframe.M5])
    assertFalse(missing15m.isDataValid)
    assertTrue(missing15m.candles[ShortTimeframe.M15].orEmpty().none { it.close == 101.0 })

    val missing1h = assembleShortTermCandlesFailClosed(
      c5m = c5m,
      c15m = c15m,
      c1h = emptyList(),
      resample5mTo10m = engine::resample5mTo10m,
    )
    assertTrue(missing1h.candles[ShortTimeframe.M60].orEmpty().isEmpty())
    assertFalse(missing1h.isDataValid)

    val happy = assembleShortTermCandlesFailClosed(
      c5m = c5m,
      c15m = c15m,
      c1h = c1h,
      resample5mTo10m = engine::resample5mTo10m,
    )
    assertTrue(happy.isDataValid)
    assertEquals(c5m, happy.candles[ShortTimeframe.M5])
    assertEquals(c15m, happy.candles[ShortTimeframe.M15])
    assertEquals(c1h, happy.candles[ShortTimeframe.M60])
    assertTrue(happy.candles[ShortTimeframe.M10].orEmpty().isNotEmpty())
    assertTrue(happy.candles[ShortTimeframe.M10].orEmpty().all { it.close == 101.0 })
  }

  @Test
  fun t6_indodaxDoesNotRelabelFifteenMinuteAsFiveMinute() {
    val c15m = candles(16, 1_700_000_000L, 900L, 202.0)
    val c1h = candles(16, 1_700_000_000L, 3600L, 303.0)
    val assembled = assembleIndodaxShortTermCandlesFailClosed(
      c1m = emptyList(),
      c15m = c15m,
      c1h = c1h,
      resample1mToMinutes = engine::resample1mToMinutes,
      resample5mTo10m = engine::resample5mTo10m,
    )
    assertTrue(assembled.candles[ShortTimeframe.M5].orEmpty().isEmpty())
    assertTrue(assembled.candles[ShortTimeframe.M10].orEmpty().isEmpty())
    assertEquals(c15m, assembled.candles[ShortTimeframe.M15])
    assertEquals(c1h, assembled.candles[ShortTimeframe.M60])
    assertFalse(assembled.isDataValid)
  }

  @Test
  fun t6_sourceHasNoCrossTimeframeSubstitutionAndInvalidBundleBlocksBuy() {
    val src = readSource("data/network/LiveExchangeDataSource.kt")
    assertFalse("M5 tidak boleh diisi TF lain", src.contains("c5m.ifEmpty"))
    assertFalse("M15 tidak boleh diisi effective5m", src.contains("c15m.ifEmpty { effective5m }"))
    assertFalse("M60 tidak boleh diisi TF lebih pendek", src.contains("c1h.ifEmpty { c15m"))
    assertFalse("Indodax M5 tidak boleh fallback 15m/1h", src.contains("c5mFrom1m.ifEmpty { c15m"))
    assertTrue(src.contains("assembleShortTermCandlesFailClosed") || src.contains("isDataValid"))

    val shortMap = mapOf(
      ShortTimeframe.M5 to emptyList<OhlcvCandle>(),
      ShortTimeframe.M10 to emptyList(),
      ShortTimeframe.M15 to candles(20, 1_700_000_000L, 900L, 100.0),
      ShortTimeframe.M60 to candles(20, 1_700_000_000L, 3600L, 100.0),
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to candles(20, 1_700_000_000L, 14400L, 100.0),
      MacroTimeframe.D1 to candles(20, 1_700_000_000L, 86400L, 100.0),
      MacroTimeframe.W1 to candles(20, 1_700_000_000L, 604800L, 100.0),
    )
    val validity = candleBundleValidity(shortMap, longMap)
    assertFalse(validity.isDataValid)

    val analysis = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = LiveTickerSnapshot(Exchange.BINANCE, "BTC/USDT", 100.0, 101.0, 99.0, 0.0, 10L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )
    assertFalse("Analisa harus fail-closed saat M5 kosong", analysis.isDataValid)
    val signal = engine.evaluateStrategySignal(
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )
    assertFalse("BUY tidak boleh terpicu saat data TF tidak valid", signal.triggered)
  }

  @Test
  fun t7_missingD1BlocksNewBuyEvenWhenMacroScoreWouldBeZero() {
    val nowSec = 1_800_000_000L
    val (shortMap, longMap) = s3ShortAndLong(nowSec)
    val analysisMissingD1 = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = LiveTickerSnapshot(
        exchange = Exchange.BINANCE,
        symbol = "BTC/USDT",
        lastPrice = 100.0,
        high24h = 101.0,
        low24h = 99.0,
        change24hPct = 0.0,
        latencyMs = 10L,
        fetchedAtMillis = nowSec * 1000L,
      ),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap - MacroTimeframe.D1,
    )
    val d1 = analysisMissingD1.longTerm.first { it.timeframe == MacroTimeframe.D1 }
    assertFalse(d1.isDataAvailable)
    assertFalse("D1 hilang harus menandai analisa tidak valid", analysisMissingD1.isDataValid)

    val signal = engine.evaluateStrategySignal(
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      analysis = analysisMissingD1,
      shortTermCandles = shortMap,
      longTermCandles = longMap - MacroTimeframe.D1,
    )
    assertFalse("D1 tidak tersedia tidak boleh lolos sebagai BUY", signal.triggered)
    assertTrue(
      "Alasan harus menyebut D1/makro: ${signal.reasonId}",
      signal.reasonId.contains("D1", ignoreCase = true) ||
        signal.reasonId.contains("makro", ignoreCase = true) ||
        signal.reasonId.contains("tidak valid", ignoreCase = true),
    )

    val gate = BearishEntryGate.evaluate(
      analysis = analysisMissingD1.copy(marketRegime = MarketRegime.WEAK_BULLISH),
      evalCandles = shortMap[ShortTimeframe.M15].orEmpty(),
      shortTermCandles = shortMap,
      config = BotConfig(targetExchange = Exchange.BINANCE, autoAltcoinMode = false),
      settings = AppSettings(),
      indicatorEngine = engine,
      pairAllowedByOrchestrator = false,
      nowSec = nowSec,
    )
    assertTrue("BearishEntryGate wajib menahan entry baru saat D1 tidak tersedia", gate.isBlocked)

    val diagnostic = engine.computeBotSignalDiagnostic(
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      ),
      analysis = analysisMissingD1,
      shortTermCandles = shortMap,
      longTermCandles = longMap - MacroTimeframe.D1,
      feeProfile = AppSettings().feeProfileFor(Exchange.BINANCE, "BTC/USDT"),
      nowSec = nowSec,
    )
    assertFalse(diagnostic.isReadyToBuy)
  }

  @Test
  fun t7_availableD1KeepsHappyPathUnblockedByMacroAvailability() {
    val nowSec = 1_800_000_000L
    val (shortMap, longMap) = s3ShortAndLong(nowSec)
    val analysis = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = LiveTickerSnapshot(
        exchange = Exchange.BINANCE,
        symbol = "BTC/USDT",
        lastPrice = 100.0,
        high24h = 101.0,
        low24h = 99.0,
        change24hPct = 0.0,
        latencyMs = 10L,
        fetchedAtMillis = nowSec * 1000L,
      ),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )
    assertTrue(analysis.longTerm.first { it.timeframe == MacroTimeframe.D1 }.isDataAvailable)
    assertTrue(analysis.isDataValid)

    val gate = BearishEntryGate.evaluate(
      analysis = analysis.copy(marketRegime = MarketRegime.WEAK_BULLISH),
      evalCandles = shortMap[ShortTimeframe.M15].orEmpty(),
      shortTermCandles = shortMap,
      config = BotConfig(targetExchange = Exchange.BINANCE, autoAltcoinMode = false),
      settings = AppSettings(),
      indicatorEngine = engine,
      pairAllowedByOrchestrator = false,
      nowSec = nowSec,
    )
    assertFalse("D1 tersedia + rezim non-bearish tidak boleh diblokir hanya karena ketersediaan makro", gate.isBlocked)
    assertEquals(MacroTimeframe.D1, com.example.data.BOT_MACRO_TIMEFRAME)
  }

  @Test
  fun t9_sequentialAntriUsesFreePlusSamePairReservationAsBase() {
    assertEquals(listOf(40.0, 40.0, 20.0), AntriBuyPlanner.LEVEL_ALLOCATION_PCT)

    val wallet = BotState(wallets = VirtualWallets(usdtAvailable = 1_000.0))
    val firstPending = PendingOrder(
      clientOrderId = "antri-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 400.0,
      sentCoinQty = 4.0,
      isMaker = true,
      makerLevel = 0,
    )
    val afterFirst = PendingOrderReconciler.markPending(wallet, firstPending)
    val free = afterFirst.freeQuoteFor(Exchange.BINANCE, "USDT")
    val reservedSamePair = afterFirst.reservedAntriQuoteForPair(Exchange.BINANCE, "BTC/USDT")
    val base = afterFirst.antriBuyAllocationBase(Exchange.BINANCE, "USDT", "BTC/USDT")
    assertEquals(600.0, free, 1e-9)
    assertEquals(400.0, reservedSamePair, 1e-9)
    assertEquals(1_000.0, base, 1e-9)

    val otherPairReserved = PendingOrderReconciler.markPending(
      afterFirst,
      firstPending.copy(clientOrderId = "eth-1", pair = "ETH/USDT", sentQuoteAmount = 100.0, sentCoinQty = 1.0),
    )
    assertEquals(
      "Reservasi pair lain tidak boleh masuk basis Antri pair ini",
      900.0,
      otherPairReserved.antriBuyAllocationBase(Exchange.BINANCE, "USDT", "BTC/USDT"),
      1e-9,
    )

    fun plan(zone: Int, pct: Double, freeQuote: Double, allocationBase: Double) = AntriBuyPlanner.plan(
      AntriBuyPlanInput(
        zoneIndex = zone,
        price = 100.0,
        allocationPct = pct,
        freeQuote = freeQuote,
        tickSize = 0.01,
        stepSize = 0.0001,
        minNotional = 5.0,
        simulation = true,
        makerGateEnabled = false,
        postOnlySupported = true,
        activeBuyLevels = 1,
        allocationBaseQuote = allocationBase,
      ),
    ) as AntriBuyPlan.Place

    val shrinkingBugWouldBe = free * 0.40
    val second = plan(zone = 1, pct = 40.0, freeQuote = free, allocationBase = base)
    val thirdFree = free - second.quoteAmount
    val third = plan(zone = 2, pct = 20.0, freeQuote = thirdFree, allocationBase = base)
    assertEquals("Level 2 harus 40% dari basis 1000, bukan 40% dari sisa 600", 400.0, second.quoteAmount, 1e-9)
    assertEquals("Level 3 harus 20% dari basis 1000", 200.0, third.quoteAmount, 1e-9)
    assertTrue(second.quoteAmount > shrinkingBugWouldBe)

    val vm = readSource("ui/QuantPulseViewModel.kt")
    val body = vm.substringAfter("fun placeAntriBuyOrder(")
      .substringBefore("private suspend fun submitAntriBuyLimit")
    assertTrue(body.contains("freeQuoteFor(ex, quote)"))
    assertTrue(
      "placeAntriBuyOrder harus memakai basis free + reservasi Antri pair yang sama",
      body.contains("antriBuyAllocationBase") || body.contains("allocationBaseQuote"),
    )
  }

  @Test
  fun invariantsRemainUnchanged() {
    assertFalse(MakerFirstLiveGate.ENABLED)
    assertEquals(listOf(40.0, 40.0, 20.0), AntriBuyPlanner.LEVEL_ALLOCATION_PCT)
    assertEquals(
      listOf(20, 20, 30, 30),
      com.example.data.bot.CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT.toList(),
    )
    assertEquals(0.80, com.example.data.bot.MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT, 0.0)
    assertEquals(1.5, com.example.data.bot.RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR, 0.0)
    assertEquals(MacroTimeframe.D1, com.example.data.BOT_MACRO_TIMEFRAME)
    val gate = readSource("data/bot/MakerExecutionCoordinator.kt")
    assertTrue(gate.contains("const val ENABLED: Boolean = false"))
    val client = readSource("data/network/LiveSpotTradingClient.kt")
    assertTrue(client.contains("object TradeOnlySecurityGuard"))
    val futures = Exchange.entries.joinToString { it.name }
    assertFalse(futures.contains("FUTURES"))
  }
}
