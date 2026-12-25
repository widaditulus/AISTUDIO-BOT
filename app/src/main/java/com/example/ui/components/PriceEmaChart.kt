package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ChartIndicatorMode
import com.example.model.ChartPoint
import com.example.model.ChartTimeframe
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.BearishRose
import com.example.ui.theme.BorderHighlight
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.BullishEmerald
import com.example.ui.theme.CardSurface
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.Ema200Violet
import com.example.ui.theme.Ema21Cyan
import com.example.ui.theme.MonoTabularStyle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.CurrencyFormatter
import kotlin.math.roundToInt

enum class PriceChartRenderStyle(val label: String) {
  CANDLESTICK("Candle"),
  LINE("Garis"),
}

internal const val DEFAULT_VISIBLE_CANDLE_COUNT = 48

internal fun sliceDefaultVisibleCandles(
  points: List<ChartPoint>,
  maxBars: Int = DEFAULT_VISIBLE_CANDLE_COUNT,
): List<ChartPoint> {
  if (points.size <= maxBars) return points
  return points.takeLast(maxBars.coerceAtLeast(2))
}

/**
 * Drops invalid prices, then (only when every point has a real timestamp)
 * sorts ascending and de-duplicates by timestamp keeping the newest bar.
 * Timestamp-less synthetic charts keep their original order.
 */
internal fun sanitizeChartPoints(points: List<ChartPoint>): List<ChartPoint> {
  val valid = points.filter { it.price.isFinite() && it.price > 0.0 }
  if (valid.size < 2 || valid.any { it.timestampSec <= 0L }) return valid
  return valid.sortedBy { it.timestampSec }.associateBy { it.timestampSec }.values.toList()
}

internal data class LastPriceBadge(val price: Double, val isBullish: Boolean, val label: String)

/** Live "Last" badge follows the newest candle close, colored by its direction. */
internal fun lastPriceBadge(points: List<ChartPoint>): LastPriceBadge? {
  val last = points.lastOrNull() ?: return null
  if (!last.price.isFinite() || last.price <= 0.0) return null
  return LastPriceBadge(last.price, last.isBullishCandle, "Last")
}

internal data class LevelBadgeWindow(
  val inRange: List<Triple<String, Double, Color>>,
  val above: List<Triple<String, Double, Color>>,
  val below: List<Triple<String, Double, Color>>,
)

/**
 * Keeps at most [maxPerSide] out-of-range badges per side (nearest to the plot first) so
 * TP/Entry/SL chips never stack past the chart bounds on 360dp. Every level stays visible
 * in the chip grid below the chart.
 */
internal fun partitionLevelBadges(
  levels: List<Triple<String, Double, Color>>,
  minVal: Double,
  maxVal: Double,
  maxPerSide: Int = 2,
): LevelBadgeWindow = LevelBadgeWindow(
  inRange = levels.filter { (_, p, _) -> p in minVal..maxVal },
  above = levels.filter { (_, p, _) -> p > maxVal }.sortedBy { it.second }.take(maxPerSide.coerceAtLeast(0)),
  below = levels.filter { (_, p, _) -> p < minVal }.sortedByDescending { it.second }.take(maxPerSide.coerceAtLeast(0)),
)

/** Clamps an overlay badge so it never exceeds the plot area. */
internal fun clampBadgeTopDp(rawTopDp: Float, chartHeightDp: Float, badgeHeightDp: Float): Float =
  rawTopDp.coerceIn(0f, (chartHeightDp - badgeHeightDp).coerceAtLeast(0f))

internal data class DynamicChartYBounds(
  val minVal: Double,
  val maxVal: Double,
)

internal fun computeDynamicChartYBounds(
  visiblePoints: List<ChartPoint>,
  paddingFraction: Double = 0.10,
): DynamicChartYBounds {
  if (visiblePoints.isEmpty()) return DynamicChartYBounds(0.0, 1.0)
  var rawMin = Double.POSITIVE_INFINITY
  var rawMax = Double.NEGATIVE_INFINITY
  // Autoscale strictly from valid candle low/high envelopes. ema200 / Bollinger
  // edges stay excluded: an extreme long-term average must not flatten the
  // short-term candle viewport (existing test contract).
  visiblePoints.forEach { pt ->
    val high = pt.high.takeIf { it.isFinite() && it > 0.0 }
    val low = pt.low.takeIf { it.isFinite() && it > 0.0 }
    if (high != null && low != null && high >= low) {
      if (low < rawMin) rawMin = low
      if (high > rawMax) rawMax = high
    }
  }
  if (!rawMin.isFinite() || !rawMax.isFinite()) return DynamicChartYBounds(0.0, 1.0)
  val rawSpan = (rawMax - rawMin).takeIf { it > 0.0 && it.isFinite() }
    ?: (rawMax * 0.05).coerceAtLeast(1e-12)
  val pad = rawSpan * paddingFraction.coerceAtLeast(0.0)
  val minVal = (rawMin - pad).coerceAtLeast(0.0)
  val maxVal = rawMax + pad
  return DynamicChartYBounds(minVal = minVal, maxVal = maxVal)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PriceEmaChart(
  title: String,
  points: List<ChartPoint>,
  quoteCurrency: String,
  selectedTf: ChartTimeframe,
  indicatorMode: ChartIndicatorMode,
  onSelectTf: (ChartTimeframe) -> Unit,
  onSelectIndicatorMode: (ChartIndicatorMode) -> Unit,
  isPositiveTrend: Boolean,
  entryLevelPrice: Double? = null,
  breakEvenLevelPrice: Double? = null,
  takeProfitLevelPrice: Double? = null,
  stopLossLevelPrice: Double? = null,
  showVolumeHistogram: Boolean = true,
  defaultCandleStyle: Boolean = true,
  chartHeight: Dp = 260.dp,
  modifier: Modifier = Modifier,
) {
  val screenWidthDp = LocalConfiguration.current.screenWidthDp
  val visiblePoints = remember(points, screenWidthDp) {
    val maxBars = (screenWidthDp / 7.5f).roundToInt().coerceIn(40, 60)
    sliceDefaultVisibleCandles(sanitizeChartPoints(points), maxBars)
  }
  var selectedIndex by remember(visiblePoints) { mutableStateOf<Int?>(null) }
  var renderStyle by remember {
    mutableStateOf(if (defaultCandleStyle) PriceChartRenderStyle.CANDLESTICK else PriceChartRenderStyle.LINE)
  }
  val accentColor = if (isPositiveTrend) BullishEmerald else BearishRose
  val activePoint = selectedIndex?.let { idx -> visiblePoints.getOrNull(idx) } ?: visiblePoints.lastOrNull()

  val showEma = indicatorMode == ChartIndicatorMode.EMA || indicatorMode == ChartIndicatorMode.BOTH
  val showBb = indicatorMode == ChartIndicatorMode.BOLLINGER_BANDS || indicatorMode == ChartIndicatorMode.BOTH

  val overlayLevels = remember(
    entryLevelPrice,
    breakEvenLevelPrice,
    takeProfitLevelPrice,
    stopLossLevelPrice,
  ) {
    buildList {
      takeProfitLevelPrice?.takeIf { it.isFinite() && it > 0.0 }?.let { add(Triple("TP", it, BullishEmerald)) }
      breakEvenLevelPrice?.takeIf { it.isFinite() && it > 0.0 }?.let { add(Triple("BEP", it, AmberSignal)) }
      entryLevelPrice?.takeIf { it.isFinite() && it > 0.0 }?.let { add(Triple("Entry", it, Ema21Cyan)) }
      stopLossLevelPrice?.takeIf { it.isFinite() && it > 0.0 }?.let { add(Triple("SL", it, BearishRose)) }
    }
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // Header: full-width title/subtitle, timeframe selector on its own wrapping row.
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
          softWrap = true,
        )
        Text(
          text = "Sentuh atau geser grafik untuk inspeksi OHLC & RSI",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
          softWrap = true,
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        ChartTimeframe.entries.forEach { tf ->
          val active = tf == selectedTf
          Box(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(8.dp))
              .background(if (active) accentColor.copy(alpha = 0.20f) else ElevatedSurface)
              .border(
                width = 1.dp,
                color = if (active) accentColor else BorderSubtle,
                shape = RoundedCornerShape(8.dp),
              )
              .clickable {
                selectedIndex = null
                onSelectTf(tf)
              }
              .padding(horizontal = 6.dp, vertical = 6.dp)
              .testTag("chart_tf_${tf.label.lowercase()}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = tf.label,
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = if (active) accentColor else TextSecondary,
              softWrap = true,
            )
          }
        }
      }
    }

    // Full-width Symmetrical Controls: Render Style (left) & Indicator Overlay (right)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier
          .weight(0.42f)
          .clip(RoundedCornerShape(9.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
          .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        PriceChartRenderStyle.entries.forEach { style ->
          val active = style == renderStyle
          Box(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(7.dp))
              .background(if (active) accentColor.copy(alpha = 0.22f) else Color.Transparent)
              .border(
                width = 1.dp,
                color = if (active) accentColor.copy(alpha = 0.8f) else Color.Transparent,
                shape = RoundedCornerShape(7.dp),
              )
              .clickable { renderStyle = style }
              .padding(horizontal = 4.dp, vertical = 6.dp)
              .testTag("chart_style_${style.name.lowercase()}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = style.label,
              style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = if (active) accentColor else TextSecondary,
              softWrap = true,
            )
          }
        }
      }

      Row(
        modifier = Modifier
          .weight(0.58f)
          .clip(RoundedCornerShape(9.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
          .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        ChartIndicatorMode.entries.forEach { mode ->
          val active = mode == indicatorMode
          val shortLabel = when (mode) {
            ChartIndicatorMode.EMA -> "EMA"
            ChartIndicatorMode.BOLLINGER_BANDS -> "BB"
            ChartIndicatorMode.BOTH -> "EMA+BB"
          }
          Box(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(7.dp))
              .background(if (active) Ema21Cyan.copy(alpha = 0.20f) else Color.Transparent)
              .border(
                width = 1.dp,
                color = if (active) Ema21Cyan.copy(alpha = 0.8f) else Color.Transparent,
                shape = RoundedCornerShape(7.dp),
              )
              .clickable { onSelectIndicatorMode(mode) }
              .padding(horizontal = 4.dp, vertical = 6.dp)
              .testTag("chart_indicator_${mode.name.lowercase()}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = shortLabel,
              style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = if (active) Ema21Cyan else TextSecondary,
              softWrap = true,
            )
          }
        }
      }
    }

    // Main Chart Viewport Card (mirrors LiveBotExecutionChart cleanliness)
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(11.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderHighlight, RoundedCornerShape(11.dp))
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (activePoint != null) {
        val candleColor = if (activePoint.isBullishCandle) BullishEmerald else BearishRose
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = activePoint.label,
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "O ${CurrencyFormatter.formatPrice(activePoint.open, quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 10.5.sp),
            color = TextSecondary,
          )
          Text(
            text = "H ${CurrencyFormatter.formatPrice(activePoint.high, quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 10.5.sp),
            color = BullishEmerald,
          )
          Text(
            text = "L ${CurrencyFormatter.formatPrice(activePoint.low, quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 10.5.sp),
            color = BearishRose,
          )
          Text(
            text = "C ${CurrencyFormatter.formatPrice(activePoint.close, quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
            color = candleColor,
          )
          Text(
            text = "RSI ${CurrencyFormatter.formatDecimal(activePoint.rsi14, 1)}",
            style = MonoTabularStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
        }
      }

      if (visiblePoints.size >= 2) {
        val yBounds = remember(visiblePoints) {
          computeDynamicChartYBounds(visiblePoints, paddingFraction = 0.05)
        }
        val minVal = yBounds.minVal
        val maxVal = yBounds.maxVal
        val levelWindow = remember(overlayLevels, minVal, maxVal) {
          partitionLevelBadges(overlayLevels, minVal, maxVal)
        }
        val inRangeOverlays = levelWindow.inRange
        val outOfRangeAbove = levelWindow.above
        val outOfRangeBelow = levelWindow.below
        val lastBadge = remember(visiblePoints) { lastPriceBadge(visiblePoints) }
        val maxVol = remember(visiblePoints) {
          visiblePoints.maxOfOrNull { it.volume.takeIf { v -> v.isFinite() && v > 0.0 } ?: 0.0 } ?: 0.0
        }
        val range = (maxVal - minVal).takeIf { it > 0.0 && it.isFinite() } ?: (maxVal * 0.02).coerceAtLeast(1e-12)

        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(chartHeight),
        ) {
          Canvas(
            modifier = Modifier
              .fillMaxSize()
              .pointerInput(visiblePoints) {
                detectTapGestures { offset ->
                  val step = size.width.toFloat() / visiblePoints.size.coerceAtLeast(1).toFloat()
                  val sidePad = (step * 0.45f).coerceIn(4.dp.toPx(), 12.dp.toPx())
                  val rightGutter = 88.dp.toPx()
                  val usableW = (size.width.toFloat() - sidePad - rightGutter).coerceAtLeast(1f)
                  val ratio = ((offset.x - sidePad) / usableW).coerceIn(0f, 1f)
                  selectedIndex = (ratio * (visiblePoints.size - 1)).roundToInt().coerceIn(0, visiblePoints.lastIndex)
                }
              }
              .pointerInput(visiblePoints) {
                detectDragGestures(
                  onDragEnd = { },
                  onDragCancel = { },
                ) { change, _ ->
                  change.consume()
                  val step = size.width.toFloat() / visiblePoints.size.coerceAtLeast(1).toFloat()
                  val sidePad = (step * 0.45f).coerceIn(4.dp.toPx(), 12.dp.toPx())
                  val rightGutter = 88.dp.toPx()
                  val usableW = (size.width.toFloat() - sidePad - rightGutter).coerceAtLeast(1f)
                  val ratio = ((change.position.x - sidePad) / usableW).coerceIn(0f, 1f)
                  selectedIndex = (ratio * (visiblePoints.size - 1)).roundToInt().coerceIn(0, visiblePoints.lastIndex)
                }
              },
          ) {
            val w = size.width
            val h = size.height
            val topPad = 10.dp.toPx()
            val bottomPad = 10.dp.toPx()
            val usableH = (h - topPad - bottomPad).coerceAtLeast(1f)
            val candleStep = w / visiblePoints.size.coerceAtLeast(1).toFloat()
            val sidePad = (candleStep * 0.45f).coerceIn(4.dp.toPx(), 12.dp.toPx())
            // Dedicated right price gutter: candles never run under TP/BEP/Entry/SL chips.
            val rightGutter = 88.dp.toPx()
            val usableW = (w - sidePad - rightGutter).coerceAtLeast(1f)

            fun yFor(value: Double): Float {
              val safe = value.takeIf { it.isFinite() } ?: minVal
              val norm = ((safe - minVal) / range).toFloat().coerceIn(0f, 1f)
              return topPad + usableH * (1f - norm)
            }

            fun xFor(index: Int): Float {
              return if (visiblePoints.size <= 1) {
                (w - rightGutter) / 2f
              } else {
                sidePad + (index.toFloat() / (visiblePoints.size - 1).toFloat()) * usableW
              }
            }

            val dashEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            val levelDashEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 6f), 0f)
            listOf(0.2f, 0.5f, 0.8f).forEach { frac ->
              val gy = topPad + usableH * frac
              drawLine(
                color = BorderHighlight.copy(alpha = 0.55f),
                start = Offset(0f, gy),
                end = Offset(w, gy),
                strokeWidth = 1.dp.toPx(),
                pathEffect = dashEffect,
              )
            }

            clipRect(left = 0f, top = 0f, right = w, bottom = h) {
              // Bottom Volume Histogram Bars
              if (showVolumeHistogram && maxVol > 0.0) {
                val volBandH = usableH * 0.22f
                val barWidth = (usableW / visiblePoints.size.toFloat() * 0.62f).coerceIn(2.dp.toPx(), 10.dp.toPx())
                val baselineY = h - bottomPad
                visiblePoints.forEachIndexed { index, pt ->
                  val v = pt.volume.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                  if (v > 0.0) {
                    val barH = ((v / maxVol).toFloat().coerceIn(0.04f, 1f)) * volBandH
                    val cx = xFor(index)
                    val isUpBar = pt.isBullishCandle
                    val barColor = if (isUpBar) {
                      BullishEmerald.copy(alpha = 0.28f)
                    } else {
                      BearishRose.copy(alpha = 0.26f)
                    }
                    drawRect(
                      color = barColor,
                      topLeft = Offset((cx - barWidth / 2f).coerceAtLeast(0f), baselineY - barH),
                      size = androidx.compose.ui.geometry.Size(barWidth, barH),
                    )
                  }
                }
              }

              val areaPath = Path()
              val pricePath = Path()
              val ema9Path = Path()
              val ema21Path = Path()
              val ema200Path = Path()
              val bbUpperPath = Path()
              val bbMiddlePath = Path()
              val bbLowerPath = Path()
              val bbFillPath = Path()

              visiblePoints.forEachIndexed { index, pt ->
                val x = xFor(index)
                val yPrice = yFor(pt.price)
                val yEma9 = yFor(pt.ema9)
                val yEma21 = yFor(pt.ema21)
                val yEma200 = yFor(pt.ema200)
                val yBbU = yFor(pt.bbUpper)
                val yBbM = yFor(pt.bbMiddle)
                val yBbL = yFor(pt.bbLower)

                if (index == 0) {
                  pricePath.moveTo(x, yPrice)
                  areaPath.moveTo(x, h)
                  areaPath.lineTo(x, yPrice)
                  ema9Path.moveTo(x, yEma9)
                  ema21Path.moveTo(x, yEma21)
                  ema200Path.moveTo(x, yEma200)
                  bbUpperPath.moveTo(x, yBbU)
                  bbMiddlePath.moveTo(x, yBbM)
                  bbLowerPath.moveTo(x, yBbL)
                  bbFillPath.moveTo(x, yBbU)
                } else {
                  pricePath.lineTo(x, yPrice)
                  areaPath.lineTo(x, yPrice)
                  ema9Path.lineTo(x, yEma9)
                  ema21Path.lineTo(x, yEma21)
                  ema200Path.lineTo(x, yEma200)
                  bbUpperPath.lineTo(x, yBbU)
                  bbMiddlePath.lineTo(x, yBbM)
                  bbLowerPath.lineTo(x, yBbL)
                  bbFillPath.lineTo(x, yBbU)
                }
                if (index == visiblePoints.lastIndex) {
                  areaPath.lineTo(x, h)
                  areaPath.close()
                }
              }

              if (showBb) {
                for (index in visiblePoints.lastIndex downTo 0) {
                  bbFillPath.lineTo(xFor(index), yFor(visiblePoints[index].bbLower))
                }
                bbFillPath.close()
                drawPath(
                  path = bbFillPath,
                  color = Ema21Cyan.copy(alpha = 0.11f),
                )
                drawPath(
                  path = bbUpperPath,
                  color = Ema21Cyan.copy(alpha = 0.85f),
                  style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
                )
                drawPath(
                  path = bbMiddlePath,
                  color = TextMuted.copy(alpha = 0.75f),
                  style = Stroke(width = 1.1.dp.toPx(), pathEffect = dashEffect),
                )
                drawPath(
                  path = bbLowerPath,
                  color = Ema21Cyan.copy(alpha = 0.85f),
                  style = Stroke(width = 1.4.dp.toPx(), cap = StrokeCap.Round),
                )
              }

              if (renderStyle == PriceChartRenderStyle.LINE) {
                drawPath(
                  path = areaPath,
                  brush = Brush.verticalGradient(
                    colors = listOf(accentColor.copy(alpha = 0.22f), Color.Transparent),
                    startY = topPad,
                    endY = h,
                  ),
                )
              }

              if (showEma) {
                drawPath(
                  path = ema200Path,
                  color = Ema200Violet,
                  style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                  path = ema21Path,
                  color = Ema21Cyan,
                  style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                  path = ema9Path,
                  color = AmberSignal,
                  style = Stroke(width = 1.3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
              }

              // Execution Level Horizontal Dashed Lines (only rendered inside visible dynamic Y-range)
              inRangeOverlays.forEach { (_, priceLevel, lvlColor) ->
                val ly = yFor(priceLevel)
                drawLine(
                  color = lvlColor.copy(alpha = 0.85f),
                  start = Offset(0f, ly),
                  end = Offset(w, ly),
                  strokeWidth = 1.35.dp.toPx(),
                  pathEffect = levelDashEffect,
                )
              }

              if (renderStyle == PriceChartRenderStyle.CANDLESTICK) {
                val bodyWidth = ((usableW / visiblePoints.size.coerceAtLeast(1).toFloat()) * 0.70f)
                  .coerceIn(3.dp.toPx(), 11.dp.toPx())
                val wickWidth = 1.25.dp.toPx()
                val minBodyH = 1.dp.toPx()
                visiblePoints.forEachIndexed { index, pt ->
                  val cx = xFor(index)
                  val yHigh = yFor(pt.high)
                  val yLow = yFor(pt.low)
                  val yOpen = yFor(pt.open)
                  val yClose = yFor(pt.close)
                  val candleColor = if (pt.isBullishCandle) BullishEmerald else BearishRose
                  drawLine(
                    color = candleColor.copy(alpha = 0.9f),
                    start = Offset(cx, yHigh),
                    end = Offset(cx, yLow),
                    strokeWidth = wickWidth,
                    cap = StrokeCap.Round,
                  )
                  val bodyTop = minOf(yOpen, yClose)
                  val rawBodyH = kotlin.math.abs(yClose - yOpen)
                  val bodyH = rawBodyH.coerceAtLeast(minBodyH)
                  drawRect(
                    color = candleColor,
                    topLeft = Offset((cx - bodyWidth / 2f).coerceIn(0f, (w - bodyWidth).coerceAtLeast(0f)), bodyTop),
                    size = androidx.compose.ui.geometry.Size(bodyWidth, bodyH),
                  )
                }
              } else {
                drawPath(
                  path = pricePath,
                  color = accentColor,
                  style = Stroke(width = 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
              }

              if (lastBadge != null) {
                val ly = yFor(lastBadge.price)
                val lx = xFor(visiblePoints.lastIndex)
                drawLine(
                  color = (if (lastBadge.isBullish) BullishEmerald else BearishRose).copy(alpha = 0.9f),
                  start = Offset(lx, ly),
                  end = Offset(w, ly),
                  strokeWidth = 1.2.dp.toPx(),
                  pathEffect = dashEffect,
                )
              }

              val highlightIdx = selectedIndex ?: visiblePoints.lastIndex
              val hx = xFor(highlightIdx)
              val hy = yFor(visiblePoints[highlightIdx].price)
              if (selectedIndex != null) {
                drawLine(
                  color = TextMuted.copy(alpha = 0.65f),
                  start = Offset(hx, 0f),
                  end = Offset(hx, h),
                  strokeWidth = 1.dp.toPx(),
                  pathEffect = dashEffect,
                )
              }
              drawCircle(
                color = accentColor.copy(alpha = 0.3f),
                radius = 7.dp.toPx(),
                center = Offset(hx, hy),
              )
              drawCircle(
                color = accentColor,
                radius = 3.5.dp.toPx(),
                center = Offset(hx, hy),
              )
            }
          }

          if (lastBadge != null) {
            val yNorm = ((lastBadge.price - minVal) / range).coerceIn(0.0, 1.0)
            val yDp = 10.dp + (chartHeight - 20.dp) * (1f - yNorm.toFloat())
            val badgeTop = clampBadgeTopDp(yDp.value, chartHeight.value, 18f).dp
            val badgeColor = if (lastBadge.isBullish) BullishEmerald else BearishRose
            Box(
              modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = badgeTop, end = 2.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(badgeColor.copy(alpha = 0.18f))
                .border(1.dp, badgeColor, RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 1.5.dp)
                .testTag("chart_last_price_badge"),
            ) {
              Text(
                text = "Last ${CurrencyFormatter.formatCompactPrice(lastBadge.price, quoteCurrency)}",
                style = MonoTabularStyle.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                color = badgeColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }

          // Top-right Y-axis ceiling + out-of-range TP/Entry badges (keeps candle viewport unflattened)
          Column(
            modifier = Modifier.align(Alignment.TopEnd),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Text(
              text = "H ${CurrencyFormatter.formatPrice(maxVal, quoteCurrency)}",
              style = MonoTabularStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
              color = TextSecondary,
              modifier = Modifier
                .background(CardSurface.copy(alpha = 0.9f), RoundedCornerShape(4.dp))
                .border(1.dp, BorderSubtle, RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 2.dp),
            )
            outOfRangeAbove.forEach { (lbl, priceVal, lvlColor) ->
              Text(
                text = "↑ $lbl ${CurrencyFormatter.formatPrice(priceVal, quoteCurrency)}",
                style = MonoTabularStyle.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                color = lvlColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                  .background(CardSurface.copy(alpha = 0.92f), RoundedCornerShape(4.dp))
                  .border(1.dp, lvlColor.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                  .padding(horizontal = 5.dp, vertical = 1.5.dp)
                  .testTag("chart_out_of_range_${lbl.lowercase()}"),
              )
            }
          }

          // Bottom-right Y-axis floor + out-of-range SL/BEP badges
          Column(
            modifier = Modifier.align(Alignment.BottomEnd),
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            outOfRangeBelow.forEach { (lbl, priceVal, lvlColor) ->
              Text(
                text = "↓ $lbl ${CurrencyFormatter.formatPrice(priceVal, quoteCurrency)}",
                style = MonoTabularStyle.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold),
                color = lvlColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                  .background(CardSurface.copy(alpha = 0.92f), RoundedCornerShape(4.dp))
                  .border(1.dp, lvlColor.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                  .padding(horizontal = 5.dp, vertical = 1.5.dp)
                  .testTag("chart_out_of_range_${lbl.lowercase()}"),
              )
            }
            Text(
              text = "L ${CurrencyFormatter.formatPrice(minVal, quoteCurrency)}",
              style = MonoTabularStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
              color = TextSecondary,
              modifier = Modifier
                .background(CardSurface.copy(alpha = 0.9f), RoundedCornerShape(4.dp))
                .border(1.dp, BorderSubtle, RoundedCornerShape(4.dp))
                .padding(horizontal = 5.dp, vertical = 2.dp),
            )
          }
        }
      } else {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .height(120.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "Data candlestick belum cukup untuk menampilkan grafik indikator.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
        }
      }
    }

    // Compact Legend Strip below viewport
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(10.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      if (renderStyle == PriceChartRenderStyle.CANDLESTICK) {
        LegendDot(color = BullishEmerald, label = "Bull")
        LegendDot(color = BearishRose, label = "Bear")
      } else {
        LegendDot(color = accentColor, label = "Harga")
      }
      if (showEma) {
        LegendDot(color = AmberSignal, label = "EMA 9")
        LegendDot(color = Ema21Cyan, label = "EMA 21")
        LegendDot(color = Ema200Violet, label = "EMA 200")
      }
      if (showBb) {
        LegendDot(color = Ema21Cyan, label = "BB (20,2)")
      }
      if (showVolumeHistogram && visiblePoints.any { it.volume > 0.0 }) {
        LegendDot(color = BullishEmerald.copy(alpha = 0.6f), label = "Vol")
      }
    }

    // Symmetrical 2x2 Level Chips Grid (TP / BEP / Entry / SL) matching SetupPriceCard grid
    if (overlayLevels.isNotEmpty()) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        overlayLevels.chunked(2).forEach { rowItems ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .height(IntrinsicSize.Max),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            rowItems.forEach { (lbl, priceVal, lvlColor) ->
              Column(
                modifier = Modifier
                  .weight(1f)
                  .fillMaxHeight()
                  .clip(RoundedCornerShape(9.dp))
                  .background(lvlColor.copy(alpha = 0.11f))
                  .border(1.dp, lvlColor.copy(alpha = 0.50f), RoundedCornerShape(9.dp))
                  .padding(horizontal = 9.dp, vertical = 7.dp)
                  .testTag("chart_overlay_chip_${lbl.lowercase()}"),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                  Box(
                    modifier = Modifier
                      .size(6.dp)
                      .clip(CircleShape)
                      .background(lvlColor),
                  )
                  Text(
                    text = lbl,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = lvlColor,
                    softWrap = true,
                  )
                }
                Text(
                  text = CurrencyFormatter.formatPrice(priceVal, quoteCurrency),
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = TextPrimary,
                  softWrap = true,
                )
              }
            }
            if (rowItems.size == 1) {
              Spacer(modifier = Modifier.weight(1f))
            }
          }
        }
      }
    }
  }
}

@Composable
private fun LegendDot(color: Color, label: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    Box(
      modifier = Modifier
        .size(7.dp)
        .clip(CircleShape)
        .background(color),
    )
    Spacer(modifier = Modifier.width(4.dp))
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = TextSecondary,
      softWrap = true,
    )
  }
}
