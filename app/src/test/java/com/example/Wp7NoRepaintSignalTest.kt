package com.example

import com.example.data.quant.QuantIndicatorEngine
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.OhlcvCandle
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * WP7 [P1] — Evaluasi sinyal entry (`evaluateStrategySignal`) wajib bebas repaint:
 * seluruh indikator pemicu (RSI, EMA, BB, volume, support, ATR, arah makro H4/D1, close)
 * dihitung eksklusif dari candle tertutup, sementara chart UI (`chartSeriesByTf`) tetap realtime.
 */
class Wp7NoRepaintSignalTest {

  private val engine = QuantIndicatorEngine()

  private fun nowSec(): Long = System.currentTimeMillis() / 1000L

  private fun buildSeries(
    count: Int,
    stepSec: Long,
    nowSec: Long,
    priceAt: (Int) -> Double,
    volumeAt: (Int) -> Double = { 1_000.0 },
  ): List<OhlcvCandle> {
    val lastClosedTs = nowSec - stepSec - 60L
    return (0 until count).map { i ->
      val close = priceAt(i)
      val prev = if (i == 0) close - 0.1 else priceAt(i - 1)
      val open = prev
      OhlcvCandle(
        timestampSec = lastClosedTs - (count - 1 - i) * stepSec,
        open = open,
        high = maxOf(open, close) + 0.35,
        low = minOf(open, close) - 0.35,
        close = close,
        volume = volumeAt(i),
      )
    }
  }

  private fun buildPairAnalysis(
    nowSec: Long,
    price: Double,
    shortMap: Map<ShortTimeframe, List<OhlcvCandle>>,
    longMap: Map<MacroTimeframe, List<OhlcvCandle>>,
  ): MarketAnalysisState = engine.buildMarketAnalysis(
    exchange = Exchange.BINANCE,
    symbol = "BTC/USDT",
    ticker = LiveTickerSnapshot(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      lastPrice = price,
      high24h = price * 1.05,
      low24h = price * 0.95,
      change24hPct = 1.5,
      latencyMs = 15L,
      isWebSocketLive = true,
      fetchedAtMillis = nowSec * 1000L,
    ),
    selectedMacroTf = MacroTimeframe.D1,
    selectedChartTf = ChartTimeframe.M15,
    shortTermCandles = shortMap,
    longTermCandles = longMap,
  )

  private fun buildRealisticPullbackSeries(
    count: Int,
    stepSec: Long,
    nowSec: Long,
    basePrice: Double = 100.0,
  ): List<OhlcvCandle> {
    val lastClosedTs = nowSec - stepSec - 60L
    return (0 until count).map { i ->
      val isLastClosed = i == count - 1
      val wave = if (i < count - 5) basePrice + (i % 4) * 0.25 else basePrice - (count - 1 - i) * 0.12
      val open = if (isLastClosed) wave - 0.05 else wave + 0.10
      val close = if (isLastClosed) wave + 0.12 else wave - 0.05
      val low = minOf(open, close) - 0.20
      val high = maxOf(open, close) + 0.20
      OhlcvCandle(
        timestampSec = lastClosedTs - (count - 1 - i) * stepSec,
        open = open,
        high = high,
        low = low,
        close = close,
        volume = if (isLastClosed) 1_100.0 else 1_000.0,
      )
    }
  }

  private fun assertAllStrategiesNoRepaint(
    nowSec: Long,
    closed5m: List<OhlcvCandle>,
    closed15m: List<OhlcvCandle>,
    closed60m: List<OhlcvCandle>,
    closed4h: List<OhlcvCandle>,
    closed1d: List<OhlcvCandle>,
    formingPriceA: Double,
    formingPriceB: Double,
    formingHighB: Double,
    formingLowB: Double,
    formingVolumeB: Double,
  ) {
    val forming5mA = OhlcvCandle(nowSec - 60L, formingPriceA, formingPriceA + 0.2, formingPriceA - 0.2, formingPriceA, 1_000.0)
    val forming5mB = OhlcvCandle(nowSec - 60L, formingPriceA, formingHighB, formingLowB, formingPriceB, formingVolumeB)
    val forming15mA = OhlcvCandle(nowSec - 60L, formingPriceA, formingPriceA + 0.2, formingPriceA - 0.2, formingPriceA, 1_000.0)
    val forming15mB = OhlcvCandle(nowSec - 60L, formingPriceA, formingHighB, formingLowB, formingPriceB, formingVolumeB)
    val forming60mA = OhlcvCandle(nowSec - 60L, formingPriceA, formingPriceA + 0.2, formingPriceA - 0.2, formingPriceA, 1_000.0)
    val forming60mB = OhlcvCandle(nowSec - 60L, formingPriceA, formingHighB, formingLowB, formingPriceB, formingVolumeB)
    val forming4hA = OhlcvCandle(nowSec - 60L, formingPriceA, formingPriceA + 0.2, formingPriceA - 0.2, formingPriceA, 1_000.0)
    val forming4hB = OhlcvCandle(nowSec - 60L, formingPriceA, formingHighB, formingLowB, formingPriceB, formingVolumeB)
    val forming1dA = OhlcvCandle(nowSec - 60L, formingPriceA, formingPriceA + 0.2, formingPriceA - 0.2, formingPriceA, 1_000.0)
    val forming1dB = OhlcvCandle(nowSec - 60L, formingPriceA, formingHighB, formingLowB, formingPriceB, formingVolumeB)

    val shortA = mapOf(
      ShortTimeframe.M5 to (closed5m + forming5mA),
      ShortTimeframe.M15 to (closed15m + forming15mA),
      ShortTimeframe.M60 to (closed60m + forming60mA),
    )
    val shortB = mapOf(
      ShortTimeframe.M5 to (closed5m + forming5mB),
      ShortTimeframe.M15 to (closed15m + forming15mB),
      ShortTimeframe.M60 to (closed60m + forming60mB),
    )
    val longA = mapOf(
      MacroTimeframe.H4 to (closed4h + forming4hA),
      MacroTimeframe.D1 to (closed1d + forming1dA),
    )
    val longB = mapOf(
      MacroTimeframe.H4 to (closed4h + forming4hB),
      MacroTimeframe.D1 to (closed1d + forming1dB),
    )

    val analysisA = buildPairAnalysis(nowSec, formingPriceA, shortA, longA)
    val analysisB = buildPairAnalysis(nowSec, formingPriceB, shortB, longB)

    // Chart UI wajib tetap realtime (tidak dibekukan)
    val lastChartA = analysisA.chartSeriesByTf[ChartTimeframe.M15]?.lastOrNull()?.price
    val lastChartB = analysisB.chartSeriesByTf[ChartTimeframe.M15]?.lastOrNull()?.price
    assertNotEquals("Chart UI M15 wajib tetap mengikuti harga live", lastChartA, lastChartB)

    ScalpingStrategy.entries.forEach { strategy ->
      val sigA = engine.evaluateStrategySignal(strategy, analysisA, shortA, longA)
      val sigB = engine.evaluateStrategySignal(strategy, analysisB, shortB, longB)
      org.junit.Assert.assertTrue(
        "$strategy harus mencapai evaluasi indikator S1-S4, dapat: ${sigA.reasonId}",
        sigA.reasonId.startsWith("S1 ") ||
          sigA.reasonId.startsWith("S2 ") ||
          sigA.reasonId.startsWith("S3 ") ||
          sigA.reasonId.startsWith("S4 "),
      )
      assertEquals("$strategy triggered berubah karena forming candle", sigA.triggered, sigB.triggered)
      assertEquals("$strategy score berubah karena forming candle", sigA.score, sigB.score)
      assertEquals("$strategy customStopLossPrice berubah karena forming candle", sigA.customStopLossPrice, sigB.customStopLossPrice)
      assertEquals("$strategy reasonId (indikator pemicu) berubah karena forming candle", sigA.reasonId, sigB.reasonId)
    }
  }

  @Test
  fun allStrategies_doNotRepaintWhenFormingCandleSpikesUp() {
    val now = nowSec()
    val closed5m = buildRealisticPullbackSeries(40, ShortTimeframe.M5.durationSec, now, 100.0)
    val closed15m = buildRealisticPullbackSeries(40, ShortTimeframe.M15.durationSec, now, 100.0)
    val closed60m = buildSeries(210, ShortTimeframe.M60.durationSec, now, { 70.0 + it * 0.145 })
    val closed4h = buildSeries(210, MacroTimeframe.H4.durationSec, now, { 70.0 + it * 0.145 })
    val closed1d = buildSeries(210, MacroTimeframe.D1.durationSec, now, { 70.0 + it * 0.145 })

    // Rasio formingPriceB / close (~155/100.35 = 1.54x) tetap di dalam batas valid WP3 (0.35..3.0)
    assertAllStrategiesNoRepaint(
      nowSec = now,
      closed5m = closed5m,
      closed15m = closed15m,
      closed60m = closed60m,
      closed4h = closed4h,
      closed1d = closed1d,
      formingPriceA = 100.35,
      formingPriceB = 155.0,
      formingHighB = 180.0,
      formingLowB = 98.0,
      formingVolumeB = 500_000.0,
    )
  }

  @Test
  fun allStrategies_doNotRepaintWhenFormingCandleCrashesDown() {
    val now = nowSec()
    val closed5m = buildRealisticPullbackSeries(40, ShortTimeframe.M5.durationSec, now, 100.0)
    val closed15m = buildRealisticPullbackSeries(40, ShortTimeframe.M15.durationSec, now, 100.0)
    val closed60m = buildSeries(210, ShortTimeframe.M60.durationSec, now, { 130.0 - it * 0.14 })
    val closed4h = buildSeries(210, MacroTimeframe.H4.durationSec, now, { 130.0 - it * 0.14 })
    val closed1d = buildSeries(210, MacroTimeframe.D1.durationSec, now, { 130.0 - it * 0.14 })

    // Rasio formingPriceB / close (~55/100.35 = 0.55x) tetap di dalam batas valid WP3 (0.35..3.0)
    assertAllStrategiesNoRepaint(
      nowSec = now,
      closed5m = closed5m,
      closed15m = closed15m,
      closed60m = closed60m,
      closed4h = closed4h,
      closed1d = closed1d,
      formingPriceA = 100.35,
      formingPriceB = 55.0,
      formingHighB = 103.0,
      formingLowB = 45.0,
      formingVolumeB = 800_000.0,
    )
  }

  @Test
  fun evaluateStrategySignal_ignoresCorruptedLiveTechnicalBreakdownSnapshot() {
    val now = nowSec()
    val closed5m = buildRealisticPullbackSeries(40, ShortTimeframe.M5.durationSec, now, 100.0)
    val closed15m = buildRealisticPullbackSeries(40, ShortTimeframe.M15.durationSec, now, 100.0)
    val closed60m = buildSeries(210, ShortTimeframe.M60.durationSec, now, { 70.0 + it * 0.145 })
    val closed4h = buildSeries(210, MacroTimeframe.H4.durationSec, now, { 70.0 + it * 0.145 })
    val closed1d = buildSeries(210, MacroTimeframe.D1.durationSec, now, { 70.0 + it * 0.145 })
    val shortMap = mapOf(
      ShortTimeframe.M5 to closed5m,
      ShortTimeframe.M15 to closed15m,
      ShortTimeframe.M60 to closed60m,
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to closed4h,
      MacroTimeframe.D1 to closed1d,
    )
    val base = buildPairAnalysis(now, 100.35, shortMap, longMap)
    val tampered = base.copy(
      technicalBreakdown = base.technicalBreakdown.copy(
        rsi14 = 12.0,
        volumeSpikeRatio = 9.9,
        ema9 = 500.0,
        ema21 = 10.0,
        ema200 = 1.0,
        bbLower = 500.0,
        nearestSupport = 500.0,
        atr14 = 0.001,
      ),
    )

    ScalpingStrategy.entries.forEach { strategy ->
      val sigBase = engine.evaluateStrategySignal(strategy, base, shortMap, longMap)
      val sigTampered = engine.evaluateStrategySignal(strategy, tampered, shortMap, longMap)
      assertEquals("$strategy harus mengabaikan technicalBreakdown live", sigBase, sigTampered)
    }
  }
}
