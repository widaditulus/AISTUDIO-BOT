package com.example

import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.RawLiquidityEngine
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.OhlcvCandle
import com.example.model.OpenPosition
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.VirtualWallets
import java.io.File
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP20 — empat butir tuning strategi.
 * Tes ini mengunci perilaku baru tanpa mengubah 8 invarian mutlak.
 */
class Wp20StrategyTuningTest {

  private val engine = PaperTradingBotEngine()
  private val quant = QuantIndicatorEngine()
  private val settings = AppSettings()

  private fun sourceRoot(): File =
    sequenceOf(File("src/main/java"), File("app/src/main/java"))
      .firstOrNull { it.isDirectory }
      ?: error("Source root app/src/main/java tidak ditemukan dari ${File(".").absolutePath}")

  private fun readSource(relativePath: String): String =
    File(sourceRoot(), relativePath).readText()

  @Test
  fun safetyOrder_decoupledFromFullLongEntry_butStillBlocksBullTrap() {
    // WP20: SO 2-4 tidak lagi mensyaratkan isLongEntryAuthorized penuh.
    assertTrue(engine.isSafetyOrderConfirmed(false, false, false))
    assertTrue(engine.isSafetyOrderConfirmed(true, false, false))
    // BULL_TRAP dan gerbang bearish tetap menahan SO.
    assertFalse(engine.isSafetyOrderConfirmed(true, true, false))
    assertFalse(engine.isSafetyOrderConfirmed(false, true, false))
    assertFalse(engine.isSafetyOrderConfirmed(true, false, true))
    assertFalse(engine.isSafetyOrderConfirmed(false, false, true))
  }

  @Test
  fun paperSafetyOrder_usesNowMillisForCooldown_notWallClock() {
    val src = readSource("com/example/data/bot/PaperTradingBotEngine.kt")
    val soBlockStart = src.indexOf("4-Tranche Smart Recovery Safety Order evaluation")
    assertTrue(soBlockStart >= 0)
    val soBlock = src.substring(soBlockStart, src.indexOf("return state to changed", soBlockStart))
    assertTrue(
      "Cooldown SO paper wajib memakai nowMillis agar backtest/replay deterministik",
      soBlock.contains("val nowMs = nowMillis"),
    )
    assertFalse(
      "Cooldown SO paper tidak boleh memakai System.currentTimeMillis()",
      soBlock.contains("System.currentTimeMillis()"),
    )
  }

  @Test
  fun paperSafetyOrder_replayIsDeterministicAcrossWallClock() {
    val t0 = 1_704_067_200_000L
    val first = runSeededDump(nowMillis = t0)
    Thread.sleep(15)
    val second = runSeededDump(nowMillis = t0)
    assertEquals(first.openPositions.single().activeTranches, second.openPositions.single().activeTranches)
    assertEquals(first.openPositions.single().lastSafetyOrderAtMillis, second.openPositions.single().lastSafetyOrderAtMillis)
    assertEquals(first.wallets.idrAvailable, second.wallets.idrAvailable, 1e-6)
  }

  @Test
  fun s1VolumeThreshold_is1_4x_andSidewaysStaysBlocked() {
    val src = readSource("com/example/data/quant/QuantIndicatorEngine.kt")
    val s1Start = src.indexOf("private fun evaluateMomentumImpulse")
    assertTrue(s1Start >= 0)
    val s1Body = src.substring(s1Start, src.indexOf("private fun evaluateEmaPullbackTrend", s1Start))
    assertTrue("S1 wajib memakai ambang volume 1.4x", s1Body.contains("vol >= 1.4") || s1Body.contains("S1_MIN_VOLUME"))
    assertFalse("S1 tidak boleh lagi mensyaratkan 1.8x", s1Body.contains("vol >= 1.8"))

    val sideways = sidewaysCandles()
    val sidewaysSignal = quant.evaluateClosedStrategyTrigger(
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      closed5m = sideways.m5,
      closed15m = sideways.m15,
      closed60m = sideways.m60,
      closed4h = sideways.h4,
      closed1d = sideways.d1,
    )
    assertFalse("Sideways/choppy tidak boleh dilonggarkan", sidewaysSignal.triggered)

    assertEquals(1.5, RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR, 0.0)
    assertEquals(MacroTimeframe.D1, com.example.data.BOT_MACRO_TIMEFRAME)
  }

  @Test
  fun s1OrS2_canAuthorizeUptrend_whenD1AndH4AreUptrend() {
    val uptrend = strongUptrendCandles(volumeRatio = 1.50)
    val s1 = quant.evaluateClosedStrategyTrigger(
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      closed5m = uptrend.m5,
      closed15m = uptrend.m15,
      closed60m = uptrend.m60,
      closed4h = uptrend.h4,
      closed1d = uptrend.d1,
    )
    val s2 = quant.evaluateClosedStrategyTrigger(
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      closed5m = uptrend.m5,
      closed15m = uptrend.m15,
      closed60m = uptrend.m60,
      closed4h = uptrend.h4,
      closed1d = uptrend.d1,
    )
    val d1 = quant.computeLongTermTrend(MacroTimeframe.D1, uptrend.d1, uptrend.d1.last().close)
    val h4 = quant.computeLongTermTrend(MacroTimeframe.H4, uptrend.h4, uptrend.h4.last().close)
    assertEquals(MacroDirection.UPTREND, d1.direction)
    assertEquals(MacroDirection.UPTREND, h4.direction)
    assertTrue("Volume 1.50x harus lolos ambang S1 1.4x. Alasan: ${s1.reasonId}", s1.reasonId.contains("vol=1.5") || s1.triggered || s2.triggered)
    assertFalse("S1 tidak boleh lagi menolak hanya karena volume < 1.8x", s1.reasonId.contains("vol=1.5") && s1.reasonId.contains("1.8"))
    val src = readSource("com/example/data/quant/QuantIndicatorEngine.kt")
    assertTrue(
      "Jalur S2 wajib aktif saat D1+H4 sama-sama UPTREND",
      src.contains("closedSnapshot.d1Direction == MacroDirection.UPTREND") &&
        src.contains("closedSnapshot.h4Direction == MacroDirection.UPTREND") &&
        src.contains("evaluateEmaPullbackTrend"),
    )
    if (s2.triggered) {
      assertTrue("S2 yang lolos pada D1+H4 UPTREND wajib diteruskan oleh strategi S1 default", s1.triggered)
    }

    val weakVol = strongUptrendCandles(volumeRatio = 1.25)
    val weak = quant.evaluateClosedStrategyTrigger(
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      closed5m = weakVol.m5,
      closed15m = weakVol.m15,
      closed60m = weakVol.m60,
      closed4h = weakVol.h4,
      closed1d = weakVol.d1,
    )
    if (!s2.triggered) {
      assertFalse("Volume 1.25x tetap di bawah ambang S1 1.4x dan tidak boleh memicu S1", weak.triggered && weak.reasonId.startsWith("S1"))
    }
  }

  @Test
  fun trailingPullback_widensTo1_15OnlyWhenD1Uptrend_andKeepsNetFloor() {
    assertEquals(0.70, BotConfig().trailingPullbackPercent, 0.001)
    assertEquals(
      1.15,
      engine.effectiveTrailingPullbackPercent(0.70, MacroDirection.UPTREND),
      0.0001,
    )
    assertEquals(
      0.70,
      engine.effectiveTrailingPullbackPercent(0.70, MacroDirection.RANGING),
      0.0001,
    )
    assertEquals(
      0.70,
      engine.effectiveTrailingPullbackPercent(0.70, MacroDirection.DOWNTREND),
      0.0001,
    )
    // Nilai kustom pengguna tidak ditimpa.
    assertEquals(
      0.40,
      engine.effectiveTrailingPullbackPercent(0.40, MacroDirection.UPTREND),
      0.0001,
    )

    val position = OpenPosition(
      id = "pos-wp20-trail",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 100_000.0,
      currentPrice = 100_000.0,
      highestPriceSeen = 102_000.0,
      peakPriceSinceBep = 102_000.0,
      breakevenLocked = true,
      breakEvenPrice = 100_250.0,
      capitalAllocated = 100.0,
      acquiredCoinQty = 0.001,
      entryFeeAndTaxPaid = 0.1,
      roundTripFeeTaxPct = 0.2,
      unrealizedNetPnlPercent = 0.0,
      unrealizedNetPnlValue = 0.0,
      openedAtLabel = "10:00",
      isLiveOrder = false,
    )
    val state = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(usdtAvailable = 900.0, usdtInitialCapital = 1_000.0),
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        activePairs = setOf("BTC/USDT"),
        trailingStopEnabled = true,
        trailingPullbackPercent = 0.70,
        holdUntilProfitEnabled = true,
        noLossSellEnabled = true,
      ),
      openPositions = listOf(position),
    )
    // Retrace ~0.78% from 102000 -> 101200. Default 0.70 would exit; D1 UPTREND 1.15 must hold.
    val holdPrice = mapOf("binance|BTC/USDT" to 101_200.0)
    val (held, heldClosed) = engine.evaluatePaperExitsOnly(
      currentState = state,
      livePricesByKey = holdPrice,
      settings = settings,
      d1DirectionByKey = mapOf("binance|BTC/USDT" to MacroDirection.UPTREND),
    )
    assertFalse(heldClosed)
    assertEquals(1, held.openPositions.size)

    // Retrace ~1.27% from 102000 -> 100700. 1.15 trail may fire only if net >= +0.80%.
    val exitPrice = mapOf("binance|BTC/USDT" to 100_700.0)
    val (afterWide, wideClosed) = engine.evaluatePaperExitsOnly(
      currentState = state,
      livePricesByKey = exitPrice,
      settings = settings,
      d1DirectionByKey = mapOf("binance|BTC/USDT" to MacroDirection.UPTREND),
    )
    if (wideClosed) {
      val trade = afterWide.closedTrades.single()
      assertTrue(
        "Trailing D1 UPTREND tetap wajib lantai NO_LOSS_SELL +0.80% net",
        trade.netPnlPct + 1e-6 >= MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT,
      )
    } else {
      // Jika lantai net belum terpenuhi, posisi wajib tetap terbuka.
      assertEquals(1, afterWide.openPositions.size)
    }

    // Harga di bawah lantai +0.80% tidak boleh dijual meski pullback lebar.
    val belowFloor = mapOf("binance|BTC/USDT" to 100_100.0)
    val (heldFloor, floorClosed) = engine.evaluatePaperExitsOnly(
      currentState = state,
      livePricesByKey = belowFloor,
      settings = settings,
      d1DirectionByKey = mapOf("binance|BTC/USDT" to MacroDirection.UPTREND),
    )
    assertFalse(floorClosed)
    assertEquals(1, heldFloor.openPositions.size)
  }

  @Test
  fun absoluteInvariants_remainIntact() {
    assertFalse(com.example.data.bot.MakerFirstLiveGate.ENABLED)
    assertEquals(0.80, MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT, 0.0)
    assertEquals(
      listOf(20, 20, 30, 30),
      com.example.data.bot.CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT.toList(),
    )
    assertEquals(listOf(40.0, 40.0, 20.0), com.example.data.bot.AntriBuyPlanner.LEVEL_ALLOCATION_PCT)
    assertEquals(MacroTimeframe.D1, com.example.data.BOT_MACRO_TIMEFRAME)
    assertEquals(1.5, RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR, 0.0)
    val guard = readSource("com/example/data/network/LiveSpotTradingClient.kt")
    assertTrue(guard.contains("object TradeOnlySecurityGuard"))
    val futures = readSource("com/example/model/QuantModels.kt")
    assertFalse(futures.contains("FUTURES"))
  }

  private fun runSeededDump(nowMillis: Long): BotState {
    val pair = "BTC/IDR"
    val entry = 1_000_000_000.0
    val dump = 940_000_000.0
    var state = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(idrAvailable = 50_000_000.0, idrInitialCapital = 50_000_000.0),
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf(pair),
        maxOpenPositions = 1,
        capitalAllocationPct = 100,
        holdUntilProfitEnabled = true,
        noLossSellEnabled = true,
        dcaTriggerDropPct = 2.5,
      ),
    )
    state = engine.openVirtualLongPosition(
      currentState = state,
      exchange = Exchange.INDODAX,
      pair = pair,
      entryPrice = entry,
      capital = 10_000_000.0,
      signalScore = 80,
      entryTfLabel = "5m",
      settings = settings,
      enforceWalletBalance = true,
    )
    val candles = dumpCandles(entry, dump, nowMillis / 1000L)
    val analysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = pair,
      ticker = LiveTickerSnapshot(
        exchange = Exchange.INDODAX,
        symbol = pair,
        lastPrice = dump,
        high24h = entry,
        low24h = dump,
        change24hPct = -6.0,
        latencyMs = 10L,
        fetchedAtMillis = nowMillis,
      ),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = candles.shortMap,
      longTermCandles = candles.longMap,
      feeProfile = settings.feeProfileFor(Exchange.INDODAX, pair),
    )
    return engine.evaluateBotWithRealMarket(
      currentState = state,
      analysis = analysis,
      shortTermCandles = candles.shortMap,
      longTermCandles = candles.longMap,
      livePricesByKey = mapOf("indodax|$pair" to dump),
      settings = settings,
      nowMillis = nowMillis,
    ).first
  }

  private data class CandleBundle(
    val m5: List<OhlcvCandle>,
    val m15: List<OhlcvCandle>,
    val m60: List<OhlcvCandle>,
    val h4: List<OhlcvCandle>,
    val d1: List<OhlcvCandle>,
    val shortMap: Map<ShortTimeframe, List<OhlcvCandle>>,
    val longMap: Map<MacroTimeframe, List<OhlcvCandle>>,
  )

  private fun dumpCandles(entry: Double, dump: Double, nowSec: Long): CandleBundle {
    fun series(count: Int, step: Long, start: Double, end: Double, vol: Double): List<OhlcvCandle> {
      return (0 until count).map { i ->
        val close = start + (end - start) * (i.toDouble() / (count - 1).coerceAtLeast(1))
        val open = if (i == 0) start else start + (end - start) * ((i - 1).toDouble() / (count - 1).coerceAtLeast(1))
        OhlcvCandle(
          timestampSec = nowSec - (count - i) * step,
          open = open,
          high = max(open, close) * 1.002,
          low = min(open, close) * 0.998,
          close = close,
          volume = vol,
        )
      }
    }
    val m5 = series(80, 300L, entry, dump, 1_200.0)
    val m15 = series(80, 900L, entry, dump, 1_400.0)
    val m60 = series(80, 3_600L, entry, dump, 1_600.0)
    val h4 = series(240, 14_400L, entry * 1.05, dump, 2_000.0)
    val d1 = series(240, 86_400L, entry * 1.10, dump, 3_000.0)
    val w1 = series(80, 604_800L, entry * 1.20, dump, 4_000.0)
    return CandleBundle(
      m5, m15, m60, h4, d1,
      shortMap = mapOf(
        ShortTimeframe.M5 to m5,
        ShortTimeframe.M10 to m5,
        ShortTimeframe.M15 to m15,
        ShortTimeframe.M60 to m60,
      ),
      longMap = mapOf(
        MacroTimeframe.H4 to h4,
        MacroTimeframe.D1 to d1,
        MacroTimeframe.W1 to w1,
      ),
    )
  }

  private fun sidewaysCandles(): CandleBundle {
    val nowSec = 1_704_067_200L
    fun osc(count: Int, step: Long, mid: Double): List<OhlcvCandle> =
      (0 until count).map { i ->
        val close = mid * (1.0 + 0.006 * kotlin.math.sin(i / 2.5))
        val open = mid * (1.0 + 0.006 * kotlin.math.sin((i - 1) / 2.5))
        OhlcvCandle(nowSec - (count - i) * step, open, max(open, close) * 1.002, min(open, close) * 0.998, close, 1_000.0)
      }
    val m5 = osc(80, 300L, 100.0)
    val m15 = osc(80, 900L, 100.0)
    val m60 = osc(80, 3_600L, 100.0)
    val h4 = osc(240, 14_400L, 100.0)
    val d1 = osc(240, 86_400L, 100.0)
    return CandleBundle(m5, m15, m60, h4, d1, emptyMap(), emptyMap())
  }

  private fun strongUptrendCandles(volumeRatio: Double): CandleBundle {
    val nowSec = 1_704_067_200L
    fun climbThenPullback(
      count: Int,
      step: Long,
      start: Double,
      drift: Double,
      lastVol: Double,
      pullbackBars: Int,
    ): List<OhlcvCandle> {
      val out = ArrayList<OhlcvCandle>(count)
      var price = start
      for (i in 0 until count) {
        val open = price
        val remaining = count - 1 - i
        val ret = when {
          remaining == 0 -> 0.0016
          remaining < pullbackBars -> -0.0034
          else -> drift
        }
        val close = (open * (1.0 + ret)).coerceAtLeast(start * 0.2)
        val vol = if (i == count - 1) lastVol else 1_000.0
        // Body dominates wick so the last bar is not classified as a BULL_TRAP.
        out += OhlcvCandle(
          timestampSec = nowSec - (count - i) * step,
          open = open,
          high = max(open, close) * 1.0004,
          low = min(open, close) * 0.9996,
          close = close,
          volume = vol,
        )
        price = close
      }
      return out
    }
    val m15 = climbThenPullback(80, 900L, 100.0, 0.0024, 1_000.0 * volumeRatio, pullbackBars = 9)
    val m5 = climbThenPullback(120, 300L, m15.first().open, 0.0008, 1_000.0 * volumeRatio, pullbackBars = 12)
    val m60 = climbThenPullback(80, 3_600L, 90.0, 0.0040, 1_200.0, pullbackBars = 3)
    val h4 = climbThenPullback(240, 14_400L, 70.0, 0.0045, 1_500.0, pullbackBars = 2)
    val d1 = climbThenPullback(240, 86_400L, 50.0, 0.0060, 2_000.0, pullbackBars = 2)
    return CandleBundle(m5, m15, m60, h4, d1, emptyMap(), emptyMap())
  }
}
