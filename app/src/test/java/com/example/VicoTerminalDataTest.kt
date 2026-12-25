package com.example

import com.example.model.ChartPoint
import com.example.ui.components.buildVicoMomentumSummary
import com.example.ui.components.formatRsiAxisTick
import com.example.ui.components.orderedVisiblePoints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP-S8f: summary chips, chart series and X-axis labels must share one ordered candle
 * array, and RSI axis labels are integers.
 */
class VicoTerminalDataTest {

  private fun point(
    ts: Long,
    rsi: Double,
    macd: Double = 0.0,
    bb: Double = 0.5,
  ) = ChartPoint(
    label = "t$ts",
    price = 100.0 + (ts % 7),
    ema9 = 100.0,
    ema21 = 100.0,
    ema200 = 100.0,
    bbUpper = 101.0,
    bbMiddle = 100.0,
    bbLower = 99.0,
    timestampSec = ts,
    rsi14 = rsi,
    macdHist = macd,
    bbPercentB = bb,
    bbWidthPct = 2.0,
  )

  @Test
  fun summaryComesFromTheSameLastCandleAsTheChart() {
    val points = listOf(point(1, 40.0, 1.0, 0.4), point(2, 32.5, -0.8, 0.12))
    val summary = buildVicoMomentumSummary(points)!!
    assertEquals(32.5, summary.rsi14, 0.0)
    assertEquals(-0.8, summary.macdHist, 0.0)
    assertEquals(0.12, summary.bbPercentB, 0.0)
    assertEquals(-7.5, summary.rsiSlope, 1e-9)
  }

  @Test
  fun rsiAxisTicksAreIntegersWithoutDecimals() {
    assertEquals("0", formatRsiAxisTick(0.0))
    assertEquals("30", formatRsiAxisTick(29.999))
    assertEquals("50", formatRsiAxisTick(50.0))
    assertEquals("70", formatRsiAxisTick(69.6))
    assertEquals("100", formatRsiAxisTick(100.0))
  }

  @Test
  fun visibleWindowEndsAtTheNewestCandleEvenWhenInputIsDescending() {
    val descending = (60 downTo 1).map { point(it.toLong(), 50.0) }
    val visible = orderedVisiblePoints(descending, maxBars = 48)
    assertEquals(48, visible.size)
    assertEquals(60L, visible.last().timestampSec)
    assertEquals(13L, visible.first().timestampSec)
  }

  @Test
  fun marketMetricComesFromTheSameLastCandleAsTheChart() {
    val bullish = listOf(
      point(1, 50.0).copy(ema9 = 110.0, ema21 = 100.0, price = 105.0),
    )
    assertEquals("Trend MA", com.example.ui.components.buildVicoMarketMetric(bullish)!!.title)
    assertEquals("Bullish", com.example.ui.components.buildVicoMarketMetric(bullish)!!.value)

    val bearish = listOf(point(1, 50.0).copy(ema9 = 90.0, ema21 = 100.0, price = 95.0))
    assertEquals("Bearish", com.example.ui.components.buildVicoMarketMetric(bearish)!!.value)

    val sideways = listOf(point(1, 50.0).copy(ema9 = 100.0, ema21 = 100.0, price = 101.0))
    assertEquals("Sideways", com.example.ui.components.buildVicoMarketMetric(sideways)!!.value)
  }

  @Test
  fun viewportPinsTheLatestCandleAtTheRightEdge() {
    val viewport = com.example.ui.components.vicoViewport()
    assertTrue("Vico must start at the newest candle, not index 0", viewport.startAtLatest)
    assertTrue(viewport.scrollEnabled)
    assertEquals(48, viewport.maxBars)
  }

  @Test
  fun oscillatorAxisFormatsZeroAndCompactsLargeValues() {
    assertEquals("0", com.example.ui.components.formatOscillatorAxisTick(0.0))
    assertEquals("0", com.example.ui.components.formatOscillatorAxisTick(-0.00001))
    assertEquals("1.9M", com.example.ui.components.formatOscillatorAxisTick(1_900_000.0))
    assertEquals("0.1234", com.example.ui.components.formatOscillatorAxisTick(0.1234))
  }
}
