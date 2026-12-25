package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ChartPoint
import com.example.model.ChartTimeframe
import com.example.model.MomentumSignalBias
import com.example.model.PairMomentumIndicators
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
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberBottom
import com.patrykandpatrick.vico.compose.cartesian.axis.rememberStart
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberCandlestickCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLine
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.common.ProvideVicoTheme
import com.patrykandpatrick.vico.compose.common.component.rememberLineComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.fill
import com.patrykandpatrick.vico.compose.m3.common.rememberM3VicoTheme
import com.patrykandpatrick.vico.core.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.core.cartesian.Scroll
import com.patrykandpatrick.vico.core.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.core.cartesian.data.CartesianChartModelProducer
import com.patrykandpatrick.vico.core.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.core.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.core.cartesian.data.candlestickSeries
import com.patrykandpatrick.vico.core.cartesian.data.columnSeries
import com.patrykandpatrick.vico.core.cartesian.data.lineSeries
import com.patrykandpatrick.vico.core.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.core.cartesian.layer.LineCartesianLayer
import kotlin.math.abs
import kotlin.math.roundToInt

enum class VicoRealtimePanelTab(val label: String) {
  CANDLESTICK("Candle"),
  VOLUME("Volume"),
  RSI("RSI (14)"),
  MACD("MACD"),
}

@Composable
fun VicoRealtimeChartPanel(
  symbol: String,
  quoteCurrency: String,
  selectedTf: ChartTimeframe,
  points: List<ChartPoint>,
  momentumIndicators: PairMomentumIndicators?,
  defaultTab: VicoRealtimePanelTab = VicoRealtimePanelTab.CANDLESTICK,
  modifier: Modifier = Modifier,
) {
  var activeTab by remember(defaultTab) { mutableStateOf(defaultTab) }

  val viewport = remember { vicoViewport() }
  val visiblePoints = remember(points) { orderedVisiblePoints(points, viewport.maxBars) }

  // Producers are scoped to the active timeframe so a TF switch can never render
  // the previous timeframe's indicator arrays under the new title/axis labels.
  val candleProducer = remember(selectedTf) { CartesianChartModelProducer() }
  val volumeProducer = remember(selectedTf) { CartesianChartModelProducer() }
  val rsiProducer = remember(selectedTf) { CartesianChartModelProducer() }
  val macdProducer = remember(selectedTf) { CartesianChartModelProducer() }

  val hasEnoughPoints = visiblePoints.size >= 2

  LaunchedEffect(selectedTf, visiblePoints) {
    if (visiblePoints.size >= 2) {
      val snapshot = buildVicoSeriesSnapshot(visiblePoints)
      candleProducer.runTransaction {
        candlestickSeries(
          x = snapshot.xIndices,
          opening = snapshot.opening,
          closing = snapshot.closing,
          low = snapshot.low,
          high = snapshot.high,
        )
      }
      volumeProducer.runTransaction {
        columnSeries {
          series(x = snapshot.xIndices, y = snapshot.volumeUp)
          series(x = snapshot.xIndices, y = snapshot.volumeDown)
        }
      }
      rsiProducer.runTransaction {
        lineSeries {
          series(x = snapshot.xIndices, y = snapshot.rsi)
          series(x = snapshot.xIndices, y = List(snapshot.rsi.size) { 70.0 })
          series(x = snapshot.xIndices, y = List(snapshot.rsi.size) { 30.0 })
          series(x = snapshot.xIndices, y = List(snapshot.rsi.size) { 50.0 })
        }
      }
      macdProducer.runTransaction {
        columnSeries {
          series(x = snapshot.xIndices, y = snapshot.macdHist)
        }
        lineSeries {
          series(x = snapshot.xIndices, y = snapshot.macdLine)
          series(x = snapshot.xIndices, y = snapshot.macdSignal)
        }
      }
    }
  }

  val bottomTimeFormatter = remember(visiblePoints) {
    CartesianValueFormatter { _, value, _ ->
      val idx = value.roundToInt()
      visiblePoints.getOrNull(idx)?.label ?: ""
    }
  }

  val priceAxisFormatter = remember(quoteCurrency) {
    CartesianValueFormatter { _, value, _ ->
      CurrencyFormatter.formatPrice(value, quoteCurrency)
    }
  }

  val volumeAxisFormatter = remember {
    CartesianValueFormatter { _, value, _ ->
      formatCompactAxisNumber(value)
    }
  }

  val oscAxisFormatter = remember {
    CartesianValueFormatter { _, value, _ -> formatOscillatorAxisTick(value) }
  }

  val rsiAxisFormatter = remember {
    CartesianValueFormatter { _, value, _ -> formatRsiAxisTick(value) }
  }

  val dynamicYBounds = remember(visiblePoints) {
    computeDynamicChartYBounds(visiblePoints, paddingFraction = 0.05)
  }
  val candleRangeProvider = remember(dynamicYBounds) {
    CartesianLayerRangeProvider.fixed(
      minY = dynamicYBounds.minVal,
      maxY = dynamicYBounds.maxVal,
    )
  }

  val rsiRangeProvider = remember {
    CartesianLayerRangeProvider.fixed(minY = 0.0, maxY = 100.0)
  }

  val maxMacdAbs = remember(visiblePoints) {
    visiblePoints.maxOfOrNull { maxOf(abs(it.macdLine), abs(it.macdSignal), abs(it.macdHist)) }
      ?.takeIf { it > 0.0 && it.isFinite() } ?: 1.0
  }
  val macdRangeProvider = remember(maxMacdAbs) {
    val bound = maxMacdAbs * 1.15
    CartesianLayerRangeProvider.fixed(minY = -bound, maxY = bound)
  }

  val biasBadge = when (momentumIndicators?.signalBias) {
    MomentumSignalBias.STRONG_BUY -> "STRONG BUY" to BullishEmerald
    MomentumSignalBias.BUY_BIAS -> "BUY BIAS" to BullishEmerald
    MomentumSignalBias.SELL_BIAS -> "SELL BIAS" to BearishRose
    MomentumSignalBias.STRONG_SELL -> "STRONG SELL" to BearishRose
    MomentumSignalBias.NEUTRAL, null -> "NEUTRAL" to AmberSignal
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("vico_realtime_chart_panel"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ShowChart,
          contentDescription = "Grafik Candlestick & Momentum Real-Time Vico",
          tint = Ema21Cyan,
          modifier = Modifier.size(18.dp),
        )
        Column {
          Text(
            text = "Vico Live Terminal · $symbol (${selectedTf.label})",
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
            softWrap = true,
          )
          Text(
            text = "Candlestick OHLC, Volume & Oscillator Momentum (${momentumIndicators?.exchange?.displayName ?: "Live"})",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            softWrap = true,
          )
        }
      }

      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(biasBadge.second.copy(alpha = 0.16f))
          .border(1.dp, biasBadge.second.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
          .padding(horizontal = 8.dp, vertical = 4.dp),
      ) {
        Text(
          text = biasBadge.first,
          style = MonoTabularStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.Bold),
          color = biasBadge.second,
        )
      }
    }

    // Equal-width 4-tab segmented bar with 48dp accessible touch targets
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
        .padding(4.dp),
      horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      VicoRealtimePanelTab.entries.forEach { tab ->
        val selected = tab == activeTab
        Box(
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) Ema21Cyan.copy(alpha = 0.20f) else Color.Transparent)
            .border(
              width = 1.dp,
              color = if (selected) Ema21Cyan else Color.Transparent,
              shape = RoundedCornerShape(7.dp),
            )
            .clickable { activeTab = tab }
            .padding(horizontal = 4.dp, vertical = 8.dp)
            .testTag("vico_tab_${tab.name.lowercase()}"),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = tab.label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = if (selected) Ema21Cyan else TextSecondary,
            softWrap = true,
          )
        }
      }
    }

    if (!hasEnoughPoints) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(180.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Menunggu minimal 2 candlestick real-time untuk Vico...",
          style = MaterialTheme.typography.bodySmall,
          color = TextMuted,
        )
      }
    } else {
      val axisLabel = rememberTextComponent(
        color = TextMuted,
        textSize = 9.sp,
      )
      val axisLine = rememberLineComponent(fill = fill(BorderHighlight))
      val guideline = rememberLineComponent(fill = fill(BorderSubtle.copy(alpha = 0.55f)))

      ProvideVicoTheme(
        theme = rememberM3VicoTheme(
          columnCartesianLayerColors = listOf(Ema21Cyan, BullishEmerald, AmberSignal),
          lineCartesianLayerColors = listOf(Ema21Cyan, BearishRose, BullishEmerald),
        ),
      ) {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .padding(start = 6.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
        ) {
          when (activeTab) {
            VicoRealtimePanelTab.CANDLESTICK -> {
              CartesianChartHost(
                chart = rememberCartesianChart(
                  rememberCandlestickCartesianLayer(
                    rangeProvider = candleRangeProvider,
                  ),
                  startAxis = VerticalAxis.rememberStart(
                    label = axisLabel,
                    line = axisLine,
                    guideline = guideline,
                    valueFormatter = priceAxisFormatter,
                  ),
                  bottomAxis = HorizontalAxis.rememberBottom(
                    label = axisLabel,
                    line = axisLine,
                    guideline = null,
                    valueFormatter = bottomTimeFormatter,
                  ),
                ),
                modelProducer = candleProducer,
                scrollState = rememberVicoScrollState(
                  scrollEnabled = viewport.scrollEnabled,
                  initialScroll = if (viewport.startAtLatest) Scroll.Absolute.End else Scroll.Absolute.Start,
                ),
                modifier = Modifier
                  .fillMaxWidth()
                  .height(260.dp)
                  .testTag("vico_candlestick_chart"),
              )
            }

            VicoRealtimePanelTab.VOLUME -> {
              CartesianChartHost(
                chart = rememberCartesianChart(
                  rememberColumnCartesianLayer(
                    columnProvider = ColumnCartesianLayer.ColumnProvider.series(
                      rememberLineComponent(
                        fill = fill(BullishEmerald.copy(alpha = 0.78f)),
                        thickness = 7.dp,
                      ),
                      rememberLineComponent(
                        fill = fill(BearishRose.copy(alpha = 0.72f)),
                        thickness = 7.dp,
                      ),
                    ),
                  ),
                  startAxis = VerticalAxis.rememberStart(
                    label = axisLabel,
                    line = axisLine,
                    guideline = guideline,
                    valueFormatter = volumeAxisFormatter,
                  ),
                  bottomAxis = HorizontalAxis.rememberBottom(
                    label = axisLabel,
                    line = axisLine,
                    guideline = null,
                    valueFormatter = bottomTimeFormatter,
                  ),
                ),
                modelProducer = volumeProducer,
                scrollState = rememberVicoScrollState(
                  scrollEnabled = viewport.scrollEnabled,
                  initialScroll = if (viewport.startAtLatest) Scroll.Absolute.End else Scroll.Absolute.Start,
                ),
                modifier = Modifier
                  .fillMaxWidth()
                  .height(190.dp)
                  .testTag("vico_volume_chart"),
              )
            }

            VicoRealtimePanelTab.RSI -> {
              CartesianChartHost(
                chart = rememberCartesianChart(
                  rememberLineCartesianLayer(
                    lineProvider = LineCartesianLayer.LineProvider.series(
                      LineCartesianLayer.rememberLine(
                        fill = LineCartesianLayer.LineFill.single(fill(Ema21Cyan)),
                      ),
                      LineCartesianLayer.rememberLine(
                        fill = LineCartesianLayer.LineFill.single(fill(BearishRose.copy(alpha = 0.55f))),
                      ),
                      LineCartesianLayer.rememberLine(
                        fill = LineCartesianLayer.LineFill.single(fill(BullishEmerald.copy(alpha = 0.55f))),
                      ),
                      LineCartesianLayer.rememberLine(
                        fill = LineCartesianLayer.LineFill.single(fill(TextMuted.copy(alpha = 0.55f))),
                      ),
                    ),
                    rangeProvider = rsiRangeProvider,
                  ),
                  startAxis = VerticalAxis.rememberStart(
                    label = axisLabel,
                    line = axisLine,
                    guideline = guideline,
                    valueFormatter = rsiAxisFormatter,
                  ),
                  bottomAxis = HorizontalAxis.rememberBottom(
                    label = axisLabel,
                    line = axisLine,
                    guideline = null,
                    valueFormatter = bottomTimeFormatter,
                  ),
                ),
                modelProducer = rsiProducer,
                scrollState = rememberVicoScrollState(
                  scrollEnabled = viewport.scrollEnabled,
                  initialScroll = if (viewport.startAtLatest) Scroll.Absolute.End else Scroll.Absolute.Start,
                ),
                modifier = Modifier
                  .fillMaxWidth()
                  .height(190.dp)
                  .testTag("vico_rsi_chart"),
              )
            }

            VicoRealtimePanelTab.MACD -> {
              CartesianChartHost(
                chart = rememberCartesianChart(
                  rememberColumnCartesianLayer(
                    columnProvider = ColumnCartesianLayer.ColumnProvider.series(
                      rememberLineComponent(
                        fill = fill(Ema200Violet.copy(alpha = 0.52f)),
                        thickness = 5.dp,
                      ),
                    ),
                    rangeProvider = macdRangeProvider,
                  ),
                  rememberLineCartesianLayer(
                    lineProvider = LineCartesianLayer.LineProvider.series(
                      LineCartesianLayer.rememberLine(
                        fill = LineCartesianLayer.LineFill.single(fill(Ema21Cyan)),
                      ),
                      LineCartesianLayer.rememberLine(
                        fill = LineCartesianLayer.LineFill.single(fill(AmberSignal)),
                      ),
                    ),
                    rangeProvider = macdRangeProvider,
                  ),
                  startAxis = VerticalAxis.rememberStart(
                    label = axisLabel,
                    line = axisLine,
                    guideline = guideline,
                    valueFormatter = oscAxisFormatter,
                  ),
                  bottomAxis = HorizontalAxis.rememberBottom(
                    label = axisLabel,
                    line = axisLine,
                    guideline = null,
                    valueFormatter = bottomTimeFormatter,
                  ),
                ),
                modelProducer = macdProducer,
                scrollState = rememberVicoScrollState(
                  scrollEnabled = viewport.scrollEnabled,
                  initialScroll = if (viewport.startAtLatest) Scroll.Absolute.End else Scroll.Absolute.Start,
                ),
                modifier = Modifier
                  .fillMaxWidth()
                  .height(190.dp)
                  .testTag("vico_macd_chart"),
              )
            }
          }
        }
      }
    }

    if (activeTab == VicoRealtimePanelTab.RSI) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("OB 70", style = MaterialTheme.typography.labelSmall, color = BearishRose.copy(alpha = 0.9f))
        Text("50", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text("OS 30", style = MaterialTheme.typography.labelSmall, color = BullishEmerald.copy(alpha = 0.9f))
      }
    }

    // Symmetrical 2x2 Momentum Summary Grid (RSI, MACD, Bollinger Bands %B, Fee).
    // RSI/MACD/BB read the SAME ordered candle array as every Vico series above.
    val summary = remember(visiblePoints) { buildVicoMomentumSummary(visiblePoints) }
    val marketMetric = remember(visiblePoints) { buildVicoMarketMetric(visiblePoints) }
    if (summary != null) {
      val rsiColor = when {
        summary.rsi14 <= 35.0 -> BullishEmerald
        summary.rsi14 >= 68.0 -> BearishRose
        else -> Ema21Cyan
      }
      val macdColor = if (summary.macdHist >= 0.0) BullishEmerald else BearishRose
      val bbColor = when {
        summary.bbPercentB <= 0.05 -> BullishEmerald
        summary.bbPercentB >= 0.95 -> AmberSignal
        else -> Ema21Cyan
      }
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          OscillatorMetricChip(
            title = "RSI (14)",
            value = "${CurrencyFormatter.formatDecimal(summary.rsi14, 1)} ${if (summary.rsiSlope >= 0) "↗" else "↘"}",
            subtitle = when {
              summary.rsi14 <= 30.0 -> "Oversold"
              summary.rsi14 >= 70.0 -> "Overbought"
              else -> "Netral"
            },
            accentColor = rsiColor,
            modifier = Modifier.weight(1f),
          )
          OscillatorMetricChip(
            title = "MACD Hist",
            value = formatCompactSigned(summary.macdHist),
            subtitle = if (summary.macdHist >= 0.0) "Positif" else "Negatif",
            accentColor = macdColor,
            modifier = Modifier.weight(1f),
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          OscillatorMetricChip(
            title = "Bollinger %B",
            value = "${CurrencyFormatter.formatDecimal(summary.bbPercentB * 100.0, 0)}% · W ${CurrencyFormatter.formatDecimal(summary.bbWidthPct, 2)}%",
            subtitle = when {
              summary.bbPercentB <= 0.05 -> "Lower Support"
              summary.bbPercentB >= 0.95 -> "Upper Breakout"
              else -> "Normal"
            },
            accentColor = bbColor,
            modifier = Modifier.weight(1f),
          )
          OscillatorMetricChip(
            title = marketMetric?.title ?: "Trend MA",
            value = marketMetric?.value ?: "—",
            subtitle = marketMetric?.subtitle ?: "Data belum cukup",
            accentColor = when (marketMetric?.value) {
              "Bullish" -> BullishEmerald
              "Bearish" -> BearishRose
              else -> AmberSignal
            },
            modifier = Modifier.weight(1f),
          )
        }
      }
    }
  }
}

@Composable
private fun OscillatorMetricChip(
  title: String,
  value: String,
  subtitle: String,
  accentColor: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(8.dp))
      .background(ElevatedSurface)
      .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
      .padding(horizontal = 10.dp, vertical = 7.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = "$title · $subtitle",
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted,
      softWrap = true,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
      color = accentColor,
      softWrap = true,
    )
  }
}

internal data class VicoMomentumSummary(
  val rsi14: Double,
  val rsiSlope: Double,
  val macdHist: Double,
  val bbPercentB: Double,
  val bbWidthPct: Double,
)

internal data class VicoMarketMetric(
  val title: String,
  val value: String,
  val subtitle: String,
)

/** 4th summary slot: a market metric from the exact same ordered candle array. */
internal fun buildVicoMarketMetric(points: List<ChartPoint>): VicoMarketMetric? {
  val last = points.lastOrNull() ?: return null
  val trend = when {
    last.ema9 > last.ema21 && last.price >= last.ema21 -> "Bullish"
    last.ema9 < last.ema21 && last.price <= last.ema21 -> "Bearish"
    else -> "Sideways"
  }
  return VicoMarketMetric(title = "Trend MA", value = trend, subtitle = "EMA9 vs EMA21")
}

internal data class VicoViewport(
  val maxBars: Int,
  val startAtLatest: Boolean,
  val scrollEnabled: Boolean,
)

/** Compact 360dp viewport: newest candle pinned at the right edge. */
internal fun vicoViewport(): VicoViewport =
  VicoViewport(maxBars = DEFAULT_VISIBLE_CANDLE_COUNT, startAtLatest = true, scrollEnabled = true)

/** Oscillator Y-axis: exact zero prints as `0`, never `0.0000`. */
internal fun formatOscillatorAxisTick(value: Double): String {
  if (!value.isFinite()) return "0"
  val absVal = abs(value)
  return when {
    absVal < 0.00005 -> "0"
    absVal >= 1000.0 -> formatCompactAxisNumber(value)
    absVal >= 1.0 -> CurrencyFormatter.formatDecimal(value, 2)
    else -> CurrencyFormatter.formatDecimal(value, 4).trimEnd('0').trimEnd('.')
  }
}

/** Summary chips must read the same last candle as the chart series. */
internal fun buildVicoMomentumSummary(points: List<ChartPoint>): VicoMomentumSummary? {
  val last = points.lastOrNull() ?: return null
  val previous = points.getOrNull(points.lastIndex - 1)
  return VicoMomentumSummary(
    rsi14 = last.rsi14.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 50.0,
    rsiSlope = if (previous != null) last.rsi14 - previous.rsi14 else 0.0,
    macdHist = last.macdHist.takeIf { it.isFinite() } ?: 0.0,
    bbPercentB = last.bbPercentB.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.5,
    bbWidthPct = last.bbWidthPct.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
  )
}

/** Integer RSI Y-axis labels: 0/30/50/70/100, never 0.0000 or .00. */
internal fun formatRsiAxisTick(value: Double): String =
  if (!value.isFinite()) "0" else value.roundToInt().coerceIn(0, 100).toString()

/** Newest window: sanitize (ascending, de-duplicated) before slicing the last N bars. */
internal fun orderedVisiblePoints(
  points: List<ChartPoint>,
  maxBars: Int = DEFAULT_VISIBLE_CANDLE_COUNT,
): List<ChartPoint> = sliceDefaultVisibleCandles(sanitizeChartPoints(points), maxBars)

/**
 * Sanitized, timeframe-consistent series snapshot. All values are finite and
 * candle high/low are guaranteed to enclose open/close so Vico never receives
 * NaN coordinates or inverted candles.
 */
internal data class VicoSeriesSnapshot(
  val xIndices: List<Int>,
  val opening: List<Double>,
  val closing: List<Double>,
  val low: List<Double>,
  val high: List<Double>,
  val volume: List<Double>,
  val volumeUp: List<Double>,
  val volumeDown: List<Double>,
  val rsi: List<Double>,
  val macdHist: List<Double>,
  val macdLine: List<Double>,
  val macdSignal: List<Double>,
)

internal fun buildVicoSeriesSnapshot(points: List<ChartPoint>): VicoSeriesSnapshot {
  fun safe(value: Double, fallback: Double): Double = value.takeIf { it.isFinite() } ?: fallback

  val closing = points.map { safe(it.price, 0.0) }
  val opening = points.mapIndexed { i, p -> safe(p.open, closing[i]) }
  val high = points.mapIndexed { i, p -> maxOf(safe(p.high, closing[i]), opening[i], closing[i]) }
  val low = points.mapIndexed { i, p -> minOf(safe(p.low, closing[i]), opening[i], closing[i]) }
  val volume = points.map { safe(it.volume, 0.0).coerceAtLeast(0.0) }
  val isUp = points.mapIndexed { i, _ -> closing[i] >= opening[i] }

  return VicoSeriesSnapshot(
    xIndices = points.indices.toList(),
    opening = opening,
    closing = closing,
    low = low,
    high = high,
    volume = volume,
    volumeUp = volume.mapIndexed { i, v -> if (isUp[i]) v else 0.0 },
    volumeDown = volume.mapIndexed { i, v -> if (isUp[i]) 0.0 else v },
    rsi = points.map { safe(it.rsi14, 50.0).coerceIn(0.0, 100.0) },
    macdHist = points.map { safe(it.macdHist, 0.0) },
    macdLine = points.map { safe(it.macdLine, 0.0) },
    macdSignal = points.map { safe(it.macdSignal, 0.0) },
  )
}

private fun formatCompactAxisNumber(value: Double): String {
  if (!value.isFinite()) return "0"
  val absVal = abs(value)
  return when {
    absVal >= 1_000_000_000.0 -> CurrencyFormatter.formatDecimal(value / 1_000_000_000.0, 1) + "B"
    absVal >= 1_000_000.0 -> CurrencyFormatter.formatDecimal(value / 1_000_000.0, 1) + "M"
    absVal >= 1_000.0 -> CurrencyFormatter.formatDecimal(value / 1_000.0, 1) + "K"
    else -> CurrencyFormatter.formatDecimal(value, 1)
  }
}

private fun formatCompactSigned(value: Double): String {
  if (!value.isFinite()) return "0.00"
  val sign = if (value >= 0.0) "+" else "-"
  val absVal = abs(value)
  val num = when {
    absVal >= 1000.0 -> formatCompactAxisNumber(absVal)
    absVal >= 1.0 -> CurrencyFormatter.formatDecimal(absVal, 2)
    else -> CurrencyFormatter.formatDecimal(absVal, 4)
  }
  return "$sign$num"
}
