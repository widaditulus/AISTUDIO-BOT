package com.example

import com.example.data.network.ExchangeCandleBundle
import com.example.data.network.buildMacroCandlesMap
import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.OhlcvCandle
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP3 [P0] — Data fail-closed (K5):
 * 1. computeLongTermTrend data kosong tidak boleh mengembalikan isAboveEma200/isGoldenCross=true atau menambah skor.
 * 2. calculateAdx14 data pendek tidak boleh default 18.0 (fail-closed 0.0).
 * 3. LiveExchangeDataSource: 4H/1D kosong tidak boleh disamarkan dengan fallback 1H.
 * 4. synchronizeCandlesWithLivePrice: rasio < 0.35 atau > 3.0 tidak boleh menskala ulang riwayat; data tidak valid -> entry ditolak.
 * 5. Candle terakhir yang sudah tutup (timestamp + durasi <= sekarang) tidak boleh ditimpa harga live atau dibuang sebagai forming.
 */
class Wp3DataFailClosedTest {

  private val engine = QuantIndicatorEngine()
  private val analyzer = MarketStructureAnalyzer(engine)

  private fun flatCandles(count: Int, startSec: Long, stepSec: Long, price: Double = 100.0): List<OhlcvCandle> =
    (0 until count).map { i ->
      OhlcvCandle(
        timestampSec = startSec + i * stepSec,
        open = price,
        high = price * 1.01,
        low = price * 0.99,
        close = price,
        volume = 100.0,
      )
    }

  @Test
  fun `1 computeLongTermTrend empty data is unavailable false flags and adds zero macro score`() {
    val trend = engine.computeLongTermTrend(MacroTimeframe.D1, emptyList(), currentPrice = 100.0)
    assertFalse("Empty macro data must set isDataAvailable=false", trend.isDataAvailable)
    assertFalse("Empty macro data must not claim isAboveEma200=true", trend.isAboveEma200)
    assertFalse("Empty macro data must not claim isGoldenCross=true", trend.isGoldenCross)
    assertEquals(0.0, trend.adx14, 1e-9)
    assertEquals(MacroDirection.RANGING, trend.direction)

    // With flat short-term candles (0 momentum bias) and empty D1 candles, confluence must not gain +18 macro score
    val flat15m = flatCandles(30, 1_700_000_000L, 900L, price = 100.0)
    val analysisEmptyMacro = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = LiveTickerSnapshot(Exchange.BINANCE, "BTC/USDT", 100.0, 101.0, 99.0, 0.0, 10L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to flat15m,
        ShortTimeframe.M10 to flat15m,
        ShortTimeframe.M15 to flat15m,
        ShortTimeframe.M60 to flat15m,
      ),
      longTermCandles = emptyMap(),
    )
    val d1 = analysisEmptyMacro.longTerm.first { it.timeframe == MacroTimeframe.D1 }
    assertFalse(d1.isDataAvailable)
    assertFalse(d1.isAboveEma200)
    assertFalse(d1.isGoldenCross)
    assertEquals(0.0, d1.adx14, 1e-9)
    val expectedShortOnly = kotlin.math.round(analysisEmptyMacro.shortTerm.values.map { it.score }.average() * 0.40).toInt()
    assertEquals(
      "Empty D1 must contribute exactly 0 macro score (expected short-only $expectedShortOnly, got ${analysisEmptyMacro.confluenceScore})",
      expectedShortOnly,
      analysisEmptyMacro.confluenceScore,
    )
  }

  @Test
  fun `2 calculateAdx14 returns 0 on short or insufficient candles instead of fabricated 18`() {
    assertEquals(0.0, engine.calculateAdx14(emptyList()), 1e-9)
    assertEquals(0.0, engine.calculateAdx14(flatCandles(10, 1_700_000_000L, 900L)), 1e-9)
    assertEquals(0.0, engine.calculateAdx14(flatCandles(28, 1_700_000_000L, 900L)), 1e-9)
  }

  @Test
  fun `3 macro candle map keeps missing 4H and 1D empty instead of substituting 1H`() {
    val c1h = flatCandles(50, 1_700_000_000L, 3600L, price = 100.0)
    val macroMap = buildMacroCandlesMap(c4h = emptyList(), c1d = emptyList(), c1w = emptyList())
    assertTrue("Missing 4H must stay empty, not fall back to 1H", macroMap[MacroTimeframe.H4].orEmpty().isEmpty())
    assertTrue("Missing 1D must stay empty, not fall back to 1H", macroMap[MacroTimeframe.D1].orEmpty().isEmpty())
    assertTrue("Missing 1W must stay empty", macroMap[MacroTimeframe.W1].orEmpty().isEmpty())

    val bundle = ExchangeCandleBundle(
      ticker = LiveTickerSnapshot(Exchange.BINANCE, "BTC/USDT", 100.0, 101.0, 99.0, 0.0, 10L),
      shortTermCandles = mapOf(ShortTimeframe.M60 to c1h),
      longTermCandles = macroMap,
      unavailableMacroTimeframes = macroMap.filterValues { it.isEmpty() }.keys,
    )
    assertTrue(MacroTimeframe.H4 in bundle.unavailableMacroTimeframes)
    assertTrue(MacroTimeframe.D1 in bundle.unavailableMacroTimeframes)
  }

  @Test
  fun `4 extreme live price ratio never rescales history marks data invalid and blocks entry`() {
    val candles = flatCandles(30, 1_700_000_000L, 900L, price = 100.0)
    val originalClose0 = candles.first().close
    val originalHigh10 = candles[10].high

    // Too low (0.20x < 0.35x)
    val lowRes = engine.synchronizeCandlesWithLivePriceValidated(candles, livePrice = 20.0)
    assertFalse("Ratio 0.20x must mark data invalid", lowRes.isDataValid)
    assertNotNull(lowRes.invalidReasonId)
    assertEquals("History must NOT be rescaled", originalClose0, lowRes.candles.first().close, 1e-9)
    assertEquals("History must NOT be rescaled", originalHigh10, lowRes.candles[10].high, 1e-9)

    // Too high (4.0x > 3.0x)
    val highRes = engine.synchronizeCandlesWithLivePriceValidated(candles, livePrice = 400.0)
    assertFalse("Ratio 4.0x must mark data invalid", highRes.isDataValid)
    assertNotNull(highRes.invalidReasonId)
    assertEquals("History must NOT be rescaled", originalClose0, highRes.candles.first().close, 1e-9)

    // buildMarketAnalysis flags isDataValid=false and evaluateStrategySignal refuses entry with readable reason
    val analysis = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = LiveTickerSnapshot(Exchange.BINANCE, "BTC/USDT", 400.0, 410.0, 99.0, 300.0, 10L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to candles,
        ShortTimeframe.M10 to candles,
        ShortTimeframe.M15 to candles,
        ShortTimeframe.M60 to candles,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to candles,
        MacroTimeframe.D1 to candles,
        MacroTimeframe.W1 to candles,
      ),
    )
    assertFalse(analysis.isDataValid)
    assertNotNull(analysis.dataInvalidReasonId)

    val signal = engine.evaluateStrategySignal(
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      analysis = analysis,
      shortTermCandles = mapOf(ShortTimeframe.M5 to candles, ShortTimeframe.M15 to candles),
      longTermCandles = mapOf(MacroTimeframe.D1 to candles),
    )
    assertFalse("Entry must be blocked when data ratio is invalid", signal.triggered)
    assertTrue("Reason must explain invalid price data: ${signal.reasonId}", signal.reasonId.contains("tidak valid", ignoreCase = true))
  }

  @Test
  fun `5 closed last candle is neither overwritten by live price nor dropped as forming`() {
    val startSec = 1_700_000_000L
    val durSec = 900L // 15m
    val candles = flatCandles(5, startSec, durSec, price = 100.0)
    val lastTs = candles.last().timestampSec
    val nowAfterClose = lastTs + durSec + 10L // last candle is ALREADY CLOSED
    val nowWhileForming = lastTs + durSec - 10L // last candle is STILL FORMING

    // Closed candle must NOT be overwritten by livePrice
    val syncClosed = engine.synchronizeCandlesWithLivePriceValidated(
      candles = candles,
      livePrice = 115.0,
      timeframeDurationSec = durSec,
      nowSec = nowAfterClose,
    )
    assertTrue(syncClosed.isDataValid)
    assertEquals("Closed candle close must not be overwritten", 100.0, syncClosed.candles.last().close, 1e-9)
    assertEquals("Closed candle high must not be overwritten", 101.0, syncClosed.candles.last().high, 1e-9)

    // Forming candle IS still updated with livePrice
    val syncForming = engine.synchronizeCandlesWithLivePriceValidated(
      candles = candles,
      livePrice = 115.0,
      timeframeDurationSec = durSec,
      nowSec = nowWhileForming,
    )
    assertEquals(115.0, syncForming.candles.last().close, 1e-9)
    assertEquals(115.0, syncForming.candles.last().high, 1e-9)

    // closedSlice keeps closed last candle when timestamp + duration <= now
    val kept = analyzer.closedSlice(
      candles = candles,
      includesLiveFormingCandle = true,
      timeframeDurationSec = durSec,
      nowSec = nowAfterClose,
    )
    assertEquals("Already-closed last candle must NOT be dropped", 5, kept.size)
    assertEquals(lastTs, kept.last().timestampSec)

    // closedSlice drops genuinely forming last candle when timestamp + duration > now
    val dropped = analyzer.closedSlice(
      candles = candles,
      includesLiveFormingCandle = true,
      timeframeDurationSec = durSec,
      nowSec = nowWhileForming,
    )
    assertEquals("Still-forming last candle must be dropped", 4, dropped.size)
  }
}
