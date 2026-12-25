package com.example

import androidx.compose.ui.graphics.Color
import com.example.model.ChartPoint
import com.example.ui.components.clampBadgeTopDp
import com.example.ui.components.lastPriceBadge
import com.example.ui.components.partitionLevelBadges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Layer-only chart labels: Last badge follows the newest candle and badges stay in bounds. */
class PriceChartOverlayTest {

  private fun point(price: Double, open: Double = price) = ChartPoint(
    label = "t",
    price = price,
    ema9 = price,
    ema21 = price,
    ema200 = price,
    bbUpper = price,
    bbMiddle = price,
    bbLower = price,
    open = open,
  )

  @Test
  fun lastBadgeUsesNewestCandleAndItsDirection() {
    val bullish = lastPriceBadge(listOf(point(100.0), point(101.0, open = 100.0)))!!
    assertEquals(101.0, bullish.price, 0.0)
    assertEquals("Last", bullish.label)
    assertTrue(bullish.isBullish)

    val bearish = lastPriceBadge(listOf(point(100.0), point(99.0, open = 100.0)))!!
    assertFalse(bearish.isBullish)
    assertNull(lastPriceBadge(emptyList()))
    assertNull(lastPriceBadge(listOf(point(0.0))))
  }

  @Test
  fun outOfRangeBadgesAreCappedPerSide() {
    val levels = listOf(
      Triple("TP", 130.0, Color.Green),
      Triple("Entry", 120.0, Color.Blue),
      Triple("SL", 70.0, Color.Red),
      Triple("BEP", 80.0, Color.Yellow),
      Triple("Mid", 100.0, Color.Gray),
    )
    val window = partitionLevelBadges(levels, minVal = 90.0, maxVal = 110.0, maxPerSide = 2)
    assertEquals(listOf("Mid"), window.inRange.map { it.first })
    assertEquals(listOf("Entry", "TP"), window.above.map { it.first })
    assertEquals(listOf("BEP", "SL"), window.below.map { it.first })
  }

  @Test
  fun badgeOffsetNeverExceedsPlot() {
    assertEquals(0f, clampBadgeTopDp(-5f, 228f, 18f), 0f)
    assertEquals(100f, clampBadgeTopDp(100f, 228f, 18f), 0f)
    assertEquals(210f, clampBadgeTopDp(300f, 228f, 18f), 0f)
  }
}
