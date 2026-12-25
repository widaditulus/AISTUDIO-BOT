package com.example

import com.example.data.bot.MarkerPlacement
import com.example.data.bot.ResolvedTradeMarker
import com.example.data.bot.TradeMarkerSide
import com.example.data.bot.assignBadgeLanes
import com.example.data.bot.buildCandleBuckets
import com.example.data.bot.normalizeToUtcMillis
import com.example.data.bot.parseTimeframeDurationMs
import com.example.data.bot.resolveByTimeLabel
import com.example.data.bot.resolveTradeMarkerPlacement
import com.example.data.network.RetrofitClient
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.ChartPoint
import com.example.model.OhlcvCandle
import com.example.ui.components.computeDynamicChartYBounds
import com.example.ui.components.sanitizeChartPoints
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Marker bucketing across timeframes, candle autoscale proportions, timeframe
 * aggregation identities and the loopback-only HTTP guard.
 */
class ChartMarkerAndScaleTest {
  private val baseMs = 1_767_225_600_000L // 2026-01-01T00:00:00Z
  private val fixedTs = baseMs + (10 * 3600 + 17 * 60 + 30) * 1000L // 10:17:30 UTC

  private fun point(
    price: Double,
    high: Double = price,
    low: Double = price,
    ema9: Double = price,
    ema21: Double = price,
    ema200: Double = price,
    bbU: Double = price,
    bbM: Double = price,
    bbL: Double = price,
    timestampSec: Long = 0L,
  ) = ChartPoint(
    label = "bar",
    price = price,
    ema9 = ema9,
    ema21 = ema21,
    ema200 = ema200,
    bbUpper = bbU,
    bbMiddle = bbM,
    bbLower = bbL,
    open = price,
    high = high,
    low = low,
    timestampSec = timestampSec,
  )

  @Test
  fun `timestamp lands in the same candle bucket across 5m 10m 15m 60m and 4H`() {
    val expectedOpenMinutes = mapOf(
      "5m" to 615,
      "10m" to 610,
      "15m" to 615,
      "60m" to 600,
      "4h" to 480,
    )
    expectedOpenMinutes.forEach { (tf, expectedMinute) ->
      val duration = parseTimeframeDurationMs(tf) ?: run {
        fail("duration $tf")
        return@forEach
      }
      val opens = (0 until 200).map { baseMs + it * duration }
      val buckets = buildCandleBuckets(opens, duration)
      val placement = resolveTradeMarkerPlacement(fixedTs, buckets)
      assertTrue("$tf -> $placement", placement is MarkerPlacement.InRange)
      placement as MarkerPlacement.InRange
      assertEquals("$tf open", baseMs + expectedMinute * 60_000L, placement.bucketOpenMs)
      assertEquals("$tf close", placement.bucketOpenMs + duration, placement.bucketCloseMs)
      // Epoch seconds are normalized exactly once (no WIB offset, no double scale).
      assertEquals(placement, resolveTradeMarkerPlacement(fixedTs / 1000L, buckets))
    }
  }

  @Test
  fun chartMapper_matchesClosedAndOpenMarkersByTimestampOn4hAnd1d() {
    listOf("4h", "1d").forEach { tf ->
      val duration = parseTimeframeDurationMs(tf)!!
      val opens = (0 until 50).map { baseMs + it * duration }
      val buckets = buildCandleBuckets(opens, duration)
      val labels = opens.map { ts ->
        val totalMin = ((ts / 60_000L) % 1440L).toInt()
        "%02d:%02d".format(totalMin / 60, totalMin % 60)
      }

      // Closed marker: exact timestamp must land on bar 30 of any timeframe.
      val exactTs = opens[30] + duration / 2
      val exact = resolveTradeMarkerPlacement(exactTs, buckets)
      assertTrue("$tf exact", exact is MarkerPlacement.InRange)
      assertEquals("$tf exact index", 30, (exact as MarkerPlacement.InRange).bucketIndex)

      // Open marker: only HH:mm exists and repeats across days. The hint from the
      // closed SELL marker must win over an earlier same-clock bar.
      val byLabel = resolveByTimeLabel(labels[30], labels, buckets, referenceIndexHint = 30)
      assertTrue("$tf label", byLabel is MarkerPlacement.InRange)
      assertEquals("$tf label index", 30, (byLabel as MarkerPlacement.InRange).bucketIndex)
    }
  }

  @Test
  fun `normalize seconds versus milliseconds`() {
    assertEquals(1_700_000_000_000L, normalizeToUtcMillis(1_700_000_000L))
    assertEquals(1_700_000_000_000L, normalizeToUtcMillis(1_700_000_000_000L))
  }

  @Test
  fun `markers outside the candle window are explicit and never snapped`() {
    val duration = parseTimeframeDurationMs("5m")!!
    val buckets = buildCandleBuckets((0 until 10).map { baseMs + it * duration }, duration)
    assertTrue(resolveTradeMarkerPlacement(baseMs - 1L, buckets) is MarkerPlacement.OutOfRangeLeft)
    assertTrue(resolveTradeMarkerPlacement(baseMs + 10 * duration, buckets) is MarkerPlacement.OutOfRangeRight)
    assertTrue(resolveTradeMarkerPlacement(baseMs, buckets) is MarkerPlacement.InRange)
  }

  @Test
  fun `appending a live candle never moves an existing marker`() {
    val duration = parseTimeframeDurationMs("15m")!!
    val opens = (0 until 60).map { baseMs + it * duration }
    val before = resolveTradeMarkerPlacement(fixedTs, buildCandleBuckets(opens, duration)) as MarkerPlacement.InRange
    val withLive = opens + (baseMs + 60 * duration)
    val after = resolveTradeMarkerPlacement(fixedTs, buildCandleBuckets(withLive, duration)) as MarkerPlacement.InRange
    assertEquals(before, after)
  }

  @Test
  fun `multiple markers on one candle get deterministic unique lanes`() {
    val bucket = MarkerPlacement.InRange(7, baseMs, baseMs + 60_000L)
    val markers = listOf(
      ResolvedTradeMarker("sell", TradeMarkerSide.SELL, 110.0, 2000L, bucket),
      ResolvedTradeMarker("dca", TradeMarkerSide.DCA, 105.0, 2000L, bucket),
      ResolvedTradeMarker("buy", TradeMarkerSide.BUY, 100.0, 2000L, bucket),
    )
    val first = assignBadgeLanes(markers)
    val second = assignBadgeLanes(markers.reversed())
    assertEquals(
      first.map { it.id to it.badgeLane },
      second.map { it.id to it.badgeLane },
    )
    assertEquals(listOf(0, 1, 2), first.map { it.badgeLane }.sorted())
    assertEquals(listOf("buy", "dca", "sell"), first.map { it.id })
  }

  @Test
  fun `candle autoscale ignores warmup zeros and keeps candles above 70 percent of pane`() {
    val points = (0 until 60).map { i ->
      val p = 100.0 + (i % 7)
      point(
        price = p,
        high = p + 0.8,
        low = p - 0.8,
        ema9 = 0.0,
        ema21 = Double.NaN,
        ema200 = 0.0,
        bbU = 0.0,
        bbL = 0.0,
      )
    }
    val bounds = computeDynamicChartYBounds(points)
    val rawSpan = points.maxOf { it.high } - points.minOf { it.low }
    val fill = rawSpan / (bounds.maxVal - bounds.minVal)
    assertTrue("fill=$fill", fill >= 0.70)
    assertTrue(bounds.minVal > 0.0)
    assertTrue(bounds.maxVal.isFinite())
  }

  @Test
  fun `flat price gets symmetric bounds and never collapses`() {
    val points = List(10) { point(price = 50_000.0) }
    val bounds = computeDynamicChartYBounds(points)
    assertTrue(bounds.maxVal > bounds.minVal)
    assertEquals(100_000.0, bounds.maxVal + bounds.minVal, 1e-6)
  }

  @Test
  fun `scales stay proportional for 40 120 300 and 500 bars`() {
    listOf(40, 120, 300, 500).forEach { count ->
      val points = (0 until count).map { i ->
        val p = 1_000.0 + i * 3.5
        point(price = p, high = p + 2.0, low = p - 2.0)
      }
      val bounds = computeDynamicChartYBounds(points)
      assertTrue(bounds.minVal.isFinite() && bounds.maxVal.isFinite())
      val fill = (points.maxOf { it.high } - points.minOf { it.low }) / (bounds.maxVal - bounds.minVal)
      assertTrue("count=$count fill=$fill", fill >= 0.70)
    }
  }

  @Test
  fun `micro USDT and large IDR prices remain finite and non-zero`() {
    val micro = List(20) { i ->
      point(price = 0.00012 + i * 1e-7, high = 0.00013 + i * 1e-7, low = 0.00011 + i * 1e-7)
    }
    val microBounds = computeDynamicChartYBounds(micro)
    assertTrue(microBounds.minVal > 0.0)
    assertTrue(microBounds.maxVal > microBounds.minVal)

    val large = List(20) { i ->
      val p = 870_000_000.0 + i * 1_000_000.0
      point(price = p, high = p + 500_000.0, low = p - 500_000.0)
    }
    val largeBounds = computeDynamicChartYBounds(large)
    assertTrue(largeBounds.minVal.isFinite() && largeBounds.maxVal.isFinite())
    assertTrue(largeBounds.maxVal > 800_000_000.0)
  }

  @Test
  fun `chart point sanitizer sorts and dedupes only when timestamps exist`() {
    val withTs = listOf(
      point(price = 3.0, timestampSec = 300L),
      point(price = 1.0, timestampSec = 100L),
      point(price = 4.0, timestampSec = 300L),
    )
    val clean = sanitizeChartPoints(withTs)
    assertEquals(listOf(100L, 300L), clean.map { it.timestampSec })
    assertEquals(4.0, clean.last().price, 0.0)

    val noTs = listOf(point(price = 2.0), point(price = 1.0))
    assertEquals(listOf(2.0, 1.0), sanitizeChartPoints(noTs).map { it.price })
  }

  @Test
  fun `10m aggregation preserves OHLCV identities`() {
    val engine = QuantIndicatorEngine()
    val fiveMin = (0 until 6).map {
      OhlcvCandle(
        timestampSec = it * 300L,
        open = 100.0 + it,
        high = 102.0 + it,
        low = 99.0 + it,
        close = 101.0 + it,
        volume = 10.0 * (it + 1),
      )
    }
    val tenMin = engine.resample5mTo10m(fiveMin)
    assertEquals(3, tenMin.size)
    val first = tenMin.first()
    assertEquals(fiveMin[0].open, first.open, 0.0)
    assertEquals(maxOf(fiveMin[0].high, fiveMin[1].high), first.high, 0.0)
    assertEquals(minOf(fiveMin[0].low, fiveMin[1].low), first.low, 0.0)
    assertEquals(fiveMin[1].close, first.close, 0.0)
    assertEquals(fiveMin[0].volume + fiveMin[1].volume, first.volume, 0.0)

    val oneMin = (0 until 10).map {
      OhlcvCandle(it * 60L, 100.0 + it, 101.0 + it, 99.0 + it, 100.5 + it, 10.0)
    }
    val tenFromOne = engine.resample1mToMinutes(oneMin, 10)
    assertEquals(1, tenFromOne.size)
    assertEquals(100.0, tenFromOne[0].open, 0.0)
    assertEquals(110.0, tenFromOne[0].high, 0.0)
    assertEquals(99.0, tenFromOne[0].low, 0.0)
    assertEquals(109.5, tenFromOne[0].close, 0.0)
    assertEquals(100.0, tenFromOne[0].volume, 0.0)
  }

  @Test
  fun `retrofit https guard allows loopback only and rejects public http`() {
    assertEquals("http://127.0.0.1:8080/", RetrofitClient.ensureTrailingSlash("http://127.0.0.1:8080"))
    assertEquals("http://localhost:8080/", RetrofitClient.ensureTrailingSlash("http://localhost:8080"))
    assertEquals("https://bot.example.com/api/", RetrofitClient.ensureTrailingSlash("https://bot.example.com/api"))

    assertTrue(RetrofitClient.isLocalOnlyHost("127.0.0.1"))
    assertTrue(RetrofitClient.isLocalOnlyHost("localhost"))
    assertFalse(RetrofitClient.isLocalOnlyHost("203.0.113.5"))
    try {
      RetrofitClient.ensureTrailingSlash("http://203.0.113.5:8080")
      fail("public http must be rejected")
    } catch (expected: IllegalArgumentException) {
      assertTrue(expected.message.orEmpty().contains("HTTPS"))
    }
  }
}
