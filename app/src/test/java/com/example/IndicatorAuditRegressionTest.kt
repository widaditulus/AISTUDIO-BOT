package com.example

import com.example.data.bot.BotTradingChartMapper
import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.BotConfig
import com.example.model.ChartPoint
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.OhlcvCandle
import com.example.ui.components.buildVicoSeriesSnapshot
import com.example.ui.components.computeDynamicChartYBounds
import com.example.util.CurrencyFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression coverage for the chart/indicator audit: warmup handling, NaN/Infinity
 * sanitation, RSI/ATR/Bollinger edge cases, timeframe-consistent series snapshots,
 * and price-label formatting for very large IDR and sub-cent USDT values.
 */
class IndicatorAuditRegressionTest {
  private val engine = QuantIndicatorEngine()

  private fun candle(
    ts: Long,
    open: Double,
    high: Double,
    low: Double,
    close: Double,
    volume: Double = 100.0,
  ) = OhlcvCandle(ts, open, high, low, close, volume)

  private fun point(
    label: String = "10:00",
    price: Double,
    open: Double = price,
    high: Double = price,
    low: Double = price,
    ema9: Double = price,
    ema21: Double = price,
    ema200: Double = price,
    bbU: Double = price,
    bbM: Double = price,
    bbL: Double = price,
    volume: Double = 10.0,
    rsi: Double = 50.0,
    macdLine: Double = 0.0,
    macdSignal: Double = 0.0,
    macdHist: Double = 0.0,
  ) = ChartPoint(
    label = label,
    price = price,
    ema9 = ema9,
    ema21 = ema21,
    ema200 = ema200,
    bbUpper = bbU,
    bbMiddle = bbM,
    bbLower = bbL,
    volume = volume,
    open = open,
    high = high,
    low = low,
    rsi14 = rsi,
    macdLine = macdLine,
    macdSignal = macdSignal,
    macdHist = macdHist,
  )

  @Test
  fun `ema series handles empty single non-finite and warmup without zeros`() {
    assertTrue(engine.calculateEmaSeries(emptyList(), 9).isEmpty())

    val single = engine.calculateEmaSeries(listOf(100.0), 9)
    assertEquals(1, single.size)
    assertEquals(100.0, single[0], 0.0)

    val withNaN = engine.calculateEmaSeries(listOf(100.0, Double.NaN, 102.0), 9)
    assertEquals(3, withNaN.size)
    assertTrue(withNaN.all { it.isFinite() })

    val series = engine.calculateEmaSeries(listOf(10.0, 11.0, 12.0, 13.0, 14.0), 3)
    assertEquals(5, series.size)
    assertTrue(series.all { it.isFinite() && it > 0.0 })
    assertEquals(10.0, series[0], 1e-9)
  }

  @Test
  fun `rsi handles empty flat and all-gain markets and stays within bounds`() {
    assertEquals(50.0, engine.calculateRsi14(emptyList()), 0.0)
    assertEquals(50.0, engine.calculateRsi14(List(30) { 100.0 }), 1e-9)
    assertEquals(100.0, engine.calculateRsi14((1..30).map { it.toDouble() }), 1e-9)

    val mixed = engine.calculateRsiSeries(
      listOf(100.0, 102.0, 101.0, 104.0, 103.0, 105.0, 104.0, 106.0, 105.0, 107.0, 106.0, 108.0, 107.0, 109.0, 108.0, 110.0),
    )
    assertTrue(mixed.all { it.isFinite() && it in 0.0..100.0 })

    val shortInput = engine.calculateRsiSeries(listOf(100.0, 101.0))
    assertEquals(listOf(50.0, 50.0), shortInput)
  }

  @Test
  fun `bollinger bands stay ordered and never fake-clamp the lower band to zero`() {
    assertTrue(engine.calculateBollingerBandsSeries(emptyList()).isEmpty())

    val tiny = listOf(0.0000012, 0.0000010, 0.0000015, 0.0000009, 0.0000011)
    val bands = engine.calculateBollingerBandsSeries(tiny, period = 3, stdDevMultiplier = 2.0)
    assertEquals(tiny.size, bands.size)
    bands.forEach { (upper, middle, lower) ->
      assertTrue(upper.isFinite() && middle.isFinite() && lower.isFinite())
      assertTrue(upper >= middle)
      assertTrue(middle >= lower)
    }

    val wide = engine.calculateBollingerBandsSeries(listOf(1.0, 100.0, 1.0), period = 3, stdDevMultiplier = 2.0)
    assertTrue("lower band must not be clamped to a fake 0.0", wide.last().third < 0.0)
  }

  @Test
  fun `atr follows true range formula and is safe on flat or single candles`() {
    val flat = List(20) { candle(it * 60L, 100.0, 100.0, 100.0, 100.0) }
    assertEquals(0.0, engine.calculateAtr14(flat), 1e-9)

    val single = engine.calculateAtr14(listOf(candle(0, 100.0, 102.0, 98.0, 100.0)))
    assertTrue(single.isFinite() && single >= 0.0)

    val known = listOf(
      candle(0, 10.0, 12.0, 8.0, 10.0),
      candle(60, 10.0, 11.0, 9.0, 10.0),
    )
    assertEquals(2.0, engine.calculateAtr14(known, 14), 1e-9)
    assertTrue(engine.calculateAtr14(emptyList()) >= 0.0)
  }

  @Test
  fun `chart series mapping keeps every field finite and index-aligned`() {
    val candles = listOf(
      candle(0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN),
      candle(60, 100.0, 101.0, 99.0, 100.5),
      candle(120, 100.5, 102.0, 100.0, 101.0),
    )
    val points = engine.buildChartSeries(candles, ChartTimeframe.M15)

    assertEquals(candles.size, points.size)
    points.forEachIndexed { idx, pt ->
      val values = listOf(
        pt.price, pt.open, pt.high, pt.low, pt.ema9, pt.ema21, pt.ema200,
        pt.bbUpper, pt.bbMiddle, pt.bbLower, pt.rsi14,
        pt.macdLine, pt.macdSignal, pt.macdHist, pt.bbPercentB, pt.bbWidthPct,
      )
      assertTrue("point $idx contains non-finite values: $values", values.all { it.isFinite() })
      assertTrue(pt.high >= pt.low)
      assertEquals(candles[idx].timestampSec, pt.timestampSec)
    }
  }

  @Test
  fun `bot chart mapper ignores warmup zeros and NaN when shaping the y scale`() {
    val points = listOf(
      point(price = 100.0, ema9 = 0.0, ema21 = Double.NaN, ema200 = Double.NaN),
      point(price = 110.0),
    )
    val mapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = points,
      openPositions = emptyList(),
      closedTrades = emptyList(),
      config = BotConfig(),
    )
    assertTrue(mapped.minChartValue.isFinite())
    assertTrue(mapped.maxChartValue.isFinite())
    assertTrue(mapped.minChartValue > 0.0)
    assertEquals(100.0, mapped.minChartValue, 1e-9)
    assertEquals(110.0, mapped.maxChartValue, 1e-9)
  }

  @Test
  fun `dynamic y bounds ignore non-finite values and distant ema200 or bands`() {
    val bounds = computeDynamicChartYBounds(
      listOf(
        point(price = 100.0, high = 101.0, low = 99.0, ema200 = 150.0, bbU = 160.0, bbL = 80.0),
        point(price = 105.0),
      ),
    )
    assertTrue(bounds.minVal.isFinite() && bounds.maxVal.isFinite())
    // Established contract: distant ema200 / Bollinger levels must not stretch the viewport.
    assertTrue(bounds.maxVal < 110.0)
    assertTrue(bounds.minVal > 95.0)

    val nanOnly = computeDynamicChartYBounds(
      listOf(point(price = Double.NaN, high = Double.NaN, low = Double.NaN, ema9 = Double.NaN)),
    )
    assertTrue(nanOnly.minVal.isFinite() && nanOnly.maxVal.isFinite())
    assertTrue(nanOnly.maxVal > nanOnly.minVal)
  }

  @Test
  fun `vico snapshot is finite and volume follows candle direction`() {
    val snapshot = buildVicoSeriesSnapshot(
      listOf(
        point(price = 100.0, open = 99.0, high = 101.0, low = 98.0, volume = 5.0, rsi = Double.NaN, macdHist = Double.NaN),
        point(price = 99.0, open = 100.0, high = 101.0, low = 97.0, volume = 7.0, rsi = 120.0),
      ),
    )
    assertEquals(listOf(0, 1), snapshot.xIndices)
    val allValues = snapshot.opening + snapshot.closing + snapshot.low + snapshot.high +
      snapshot.volume + snapshot.volumeUp + snapshot.volumeDown +
      snapshot.rsi + snapshot.macdHist + snapshot.macdLine + snapshot.macdSignal
    assertTrue(allValues.all { it.isFinite() })

    assertEquals(5.0, snapshot.volumeUp[0], 1e-9)
    assertEquals(0.0, snapshot.volumeDown[0], 1e-9)
    assertEquals(0.0, snapshot.volumeUp[1], 1e-9)
    assertEquals(7.0, snapshot.volumeDown[1], 1e-9)
    assertEquals(50.0, snapshot.rsi[0], 1e-9)
    assertEquals(100.0, snapshot.rsi[1], 1e-9)
    assertTrue(snapshot.high.indices.all { snapshot.high[it] >= snapshot.low[it] })

    val empty = buildVicoSeriesSnapshot(emptyList())
    assertTrue(empty.xIndices.isEmpty())
    assertTrue(empty.opening.isEmpty() && empty.rsi.isEmpty())
  }

  @Test
  fun `price labels keep large IDR grouped and small USDT below one visible`() {
    val idr = CurrencyFormatter.formatPrice(1_234_567_890.0, "IDR")
    assertTrue(idr.contains("1.234.567.890"))

    val smallUsdt = CurrencyFormatter.formatPrice(0.00012345, "USDT")
    assertNotEquals("$0.00", smallUsdt)
    assertTrue(smallUsdt.contains("0.00012345"))

    assertTrue(CurrencyFormatter.formatPrice(Double.NaN, "USDT").isNotBlank())
    assertTrue(CurrencyFormatter.formatPrice(Double.POSITIVE_INFINITY, "IDR").isNotBlank())
  }

  @Test
  fun `market structure fvg edges align with real candle timestamps and stay finite`() {
    val candles = (0 until 40).map { i ->
      val base = 100.0 + i * 0.5
      candle(i * 300L, base - 0.1, base + 0.2, base - 0.2, base + 0.15, 10.0)
    }
    val analysis = MarketStructureAnalyzer().analyze(candles, includesLiveFormingCandle = true)

    assertTrue(analysis.evaluatedClosePrice.isFinite())
    assertTrue(analysis.evaluatedCandleTimestampSec > 0L)
    val fvg = analysis.activeFvg
    assertTrue("expected an active bullish FVG for the synthetic gap series", fvg != null)
    if (fvg != null) {
      assertTrue(fvg.lowEdge.isFinite() && fvg.highEdge.isFinite())
      assertTrue(fvg.highEdge > fvg.lowEdge)
      assertTrue(candles.any { it.timestampSec == fvg.impulseCandleTimestampSec })
      assertTrue(fvg.candlesRemainingTtl >= 0)
    }
  }

  @Test
  fun `market structure analysis is safe on empty and single candle input`() {
    val empty = MarketStructureAnalyzer().analyze(emptyList())
    assertEquals(0L, empty.evaluatedCandleTimestampSec)
    assertFalse(empty.detailId.isBlank())

    val one = MarketStructureAnalyzer().analyze(listOf(candle(0, 100.0, 101.0, 99.0, 100.5)))
    assertTrue(one.evaluatedClosePrice.isFinite())
    assertFalse(one.detailId.isBlank())
  }
}
