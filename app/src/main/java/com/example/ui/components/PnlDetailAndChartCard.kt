package com.example.ui.components

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.ClosedTradeRecord
import com.example.model.PnlAnalyticsSummary
import com.example.model.PnlEquityPoint
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.AmberSignalSoft
import com.example.ui.theme.BearishRose
import com.example.ui.theme.BearishRoseSoft
import com.example.ui.theme.BorderHighlight
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.BullishEmerald
import com.example.ui.theme.BullishEmeraldSoft
import com.example.ui.theme.CardSurface
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.Ema21Cyan
import com.example.ui.theme.MonoTabularStyle
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.CurrencyFormatter
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class TradePnlFilter(val label: String) {
  ALL("Semua"),
  PROFIT("Profit"),
  LOSS("Loss"),
}

@Composable
fun PnlDetailAndChartCard(
  analytics: PnlAnalyticsSummary,
  onExportCsv: (() -> Unit)? = null,
  onExportJson: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  var selectedFilter by remember(analytics.isLiveMode) { mutableStateOf(TradePnlFilter.ALL) }
  val accentColor = if (analytics.isLiveMode) BullishEmerald else AmberSignal
  val totalPnlPositive = analytics.combinedNetPnl >= 0.0
  val totalPnlColor = if (totalPnlPositive) BullishEmerald else BearishRose
  val quote = analytics.quoteCurrency

  val filteredTrades = remember(analytics.closedTrades, selectedFilter) {
    when (selectedFilter) {
      TradePnlFilter.ALL -> analytics.closedTrades
      TradePnlFilter.PROFIT -> analytics.closedTrades.filter { it.netPnlValue > 0.0 }
      TradePnlFilter.LOSS -> analytics.closedTrades.filter { it.netPnlValue <= 0.0 }
    }
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp)
      .testTag("pnl_detail_and_chart_card"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    // Header
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f).padding(end = 6.dp),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ShowChart,
          contentDescription = "Analitik PnL & Grafik Ekuitas",
          tint = accentColor,
          modifier = Modifier.size(19.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Detail PnL & Grafik Transaksi",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary, softWrap = true,
          )
          Text(
            text = if (analytics.isLiveMode) "Akun Asli Spot" else "Modal Simulasi (Paper)",
            style = MaterialTheme.typography.labelSmall,
            color = accentColor,
          )
        }
      }

      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(50))
          .background(if (totalPnlPositive) BullishEmeraldSoft else BearishRoseSoft)
          .padding(horizontal = 9.dp, vertical = 4.dp),
      ) {
        Text(
          text = "ROI ${CurrencyFormatter.formatSignedPercent(analytics.roiPct)}",
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
          color = totalPnlColor,
        )
      }
    }

    if (onExportCsv != null || onExportJson != null) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Ekspor Performa & Riwayat",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted, softWrap = true,
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (onExportCsv != null) {
            OutlinedButton(
              onClick = onExportCsv,
              colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
              border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.7f)),
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
              shape = RoundedCornerShape(8.dp),
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("export_pnl_csv_button"),
            ) {
              Icon(
                imageVector = Icons.Default.Download,
                contentDescription = "Ekspor metrik PnL & log bot ke CSV",
                modifier = Modifier.size(15.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = "CSV",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              )
            }
          }
          if (onExportJson != null) {
            OutlinedButton(
              onClick = onExportJson,
              colors = ButtonDefaults.outlinedButtonColors(contentColor = BullishEmerald),
              border = BorderStroke(1.dp, BullishEmerald.copy(alpha = 0.7f)),
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
              shape = RoundedCornerShape(8.dp),
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("export_pnl_json_button"),
            ) {
              Icon(
                imageVector = Icons.Default.Download,
                contentDescription = "Ekspor metrik PnL & log bot ke JSON",
                modifier = Modifier.size(15.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = "JSON",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              )
            }
          }
        }
      }
    }

    // 1. Waterfall Detailed PnL Breakdown
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(11.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderHighlight, RoundedCornerShape(11.dp))
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Total PnL (Realized + Floating)",
            style = MaterialTheme.typography.labelMedium,
            color = TextMuted,
            softWrap = true,
          )
          Text(
            text = CurrencyFormatter.formatSignedMoney(analytics.combinedNetPnl, quote),
            style = MonoTabularStyle.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold),
            color = totalPnlColor,
            softWrap = true,
          )
        }
        Column(horizontalAlignment = Alignment.End) {
          Text(
            text = "Modal Awal / Basis",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            softWrap = true,
          )
          Text(
            text = CurrencyFormatter.formatPrice(analytics.initialCapital, quote),
            style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = TextPrimary,
            maxLines = 1,
            softWrap = false,
          )
        }
      }
      Text(
        text = "Realized ${CurrencyFormatter.formatSignedMoney(analytics.realizedNetPnl, quote)} + Floating ${CurrencyFormatter.formatSignedMoney(analytics.floatingNetPnl, quote)}",
        modifier = Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
        softWrap = true,
      )

      HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

      PnlBreakdownLine(
        label = "Laba Kotor (Gross PnL)",
        value = CurrencyFormatter.formatSignedMoney(analytics.realizedGrossPnl, quote),
        valueColor = if (analytics.realizedGrossPnl >= 0.0) BullishEmerald else BearishRose,
      )
      PnlBreakdownLine(
        label = "Total Potongan Fee & Pajak (Buy+Sell)",
        value = if (analytics.totalFeeAndTaxPaid > 0.0) "-${CurrencyFormatter.formatPrice(analytics.totalFeeAndTaxPaid, quote)}" else CurrencyFormatter.formatPrice(0.0, quote),
        valueColor = AmberSignal,
      )
      PnlBreakdownLine(
        label = "Realized Net PnL (Tutup Posisi)",
        value = CurrencyFormatter.formatSignedMoney(analytics.realizedNetPnl, quote),
        valueColor = if (analytics.realizedNetPnl >= 0.0) BullishEmerald else BearishRose,
      )
      PnlBreakdownLine(
        label = "Floating Net PnL (Posisi Aktif)",
        value = CurrencyFormatter.formatSignedMoney(analytics.floatingNetPnl, quote),
        valueColor = if (analytics.floatingNetPnl >= 0.0) Ema21Cyan else BearishRose,
      )
    }

    // 2. Performance Quality Grid (Today, Avg, Exit win-rate, Fees, Drawdown, Best/Worst)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
      PnlQualityTile(
        label = "PnL Hari Ini",
        value = CurrencyFormatter.formatSignedMoney(analytics.todayNetPnl, quote),
        subValue = CurrencyFormatter.formatSignedPercent(analytics.todayNetPnlPct),
        valueColor = if (analytics.todayNetPnl >= 0.0) BullishEmerald else BearishRose,
        modifier = Modifier.weight(1f),
      )
      PnlQualityTile(
        label = "Rata-rata Profit / Trade",
        value = CurrencyFormatter.formatSignedMoney(analytics.avgProfitPerTrade, quote),
        subValue = "${analytics.totalTrades} trade",
        valueColor = if (analytics.avgProfitPerTrade >= 0.0) BullishEmerald else BearishRose,
        modifier = Modifier.weight(1f),
      )
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
      PnlQualityTile(
        label = "Win Rate Exit",
        value = "${CurrencyFormatter.formatDecimal(analytics.winRatePct, 1)}%",
        subValue = "${analytics.winCount}W / ${analytics.lossCount}L · bias no-loss",
        valueColor = if (analytics.winRatePct >= 50.0) BullishEmerald else AmberSignal,
        modifier = Modifier.weight(1f),
      )
      PnlQualityTile(
        label = "Total Fee + Pajak",
        value = "-${CurrencyFormatter.formatPrice(analytics.totalFeeAndTaxPaid, quote)}",
        subValue = "Trading ${CurrencyFormatter.formatPrice(analytics.tradingFeePaid, quote)} · PPh ${CurrencyFormatter.formatPrice(analytics.taxPaid, quote)}",
        valueColor = AmberSignal,
        modifier = Modifier.weight(1f),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
      PnlQualityTile(
        label = "Profit Factor",
        value = if (analytics.totalTrades == 0) "-" else "${CurrencyFormatter.formatDecimal(analytics.profitFactor, 2)}x",
        subValue = "${analytics.winCount}W / ${analytics.lossCount}L",
        valueColor = if (analytics.profitFactor >= 1.2) BullishEmerald else TextPrimary,
        modifier = Modifier.weight(1f),
      )
      PnlQualityTile(
        label = "Max Drawdown",
        value = if (analytics.totalTrades == 0) "-" else "-${CurrencyFormatter.formatDecimal(analytics.maxDrawdownPct, 2)}%",
        subValue = "Nominal -${CurrencyFormatter.formatPrice(analytics.initialCapital * analytics.maxDrawdownPct / 100.0, quote)} · dari puncak",
        valueColor = if (analytics.maxDrawdownPct > 5.0) BearishRose else AmberSignal,
        modifier = Modifier.weight(1f),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
      PnlQualityTile(
        label = "Rata-rata Win / Loss",
        value = CurrencyFormatter.formatSignedMoney(analytics.avgWinValue, quote),
        subValue = "Loss: ${CurrencyFormatter.formatSignedMoney(analytics.avgLossValue, quote)}",
        valueColor = BullishEmerald,
        modifier = Modifier.weight(1f),
      )
      PnlQualityTile(
        label = "Trade Terbaik / Terburuk",
        value = CurrencyFormatter.formatSignedMoney(analytics.bestTradeNetPnl, quote),
        subValue = "Min: ${CurrencyFormatter.formatSignedMoney(analytics.worstTradeNetPnl, quote)}",
        valueColor = Ema21Cyan,
        modifier = Modifier.weight(1f),
      )
    }

    // 3. Interactive Cumulative PnL Equity Curve Chart
    CumulativePnlEquityChart(
      points = analytics.equityCurve,
      quoteCurrency = quote,
      isLiveMode = analytics.isLiveMode,
    )

    HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

    // 4. Closed Transactions Ledger Header + Filter Chips
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Transaksi PnL Selesai (${filteredTrades.size})",
        style = MaterialTheme.typography.titleSmall,
        color = TextPrimary,
      )
      Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        TradePnlFilter.entries.forEach { filter ->
          val active = filter == selectedFilter
          val chipColor = when (filter) {
            TradePnlFilter.ALL -> Ema21Cyan
            TradePnlFilter.PROFIT -> BullishEmerald
            TradePnlFilter.LOSS -> BearishRose
          }
          Box(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(7.dp))
              .background(if (active) chipColor.copy(alpha = 0.2f) else ElevatedSurface)
              .border(1.dp, if (active) chipColor else BorderSubtle, RoundedCornerShape(7.dp))
              .clickable { selectedFilter = filter }
              .padding(horizontal = 10.dp, vertical = 6.dp)
              .testTag("pnl_filter_${filter.name.lowercase()}"),
          ) {
            Text(
              text = filter.label,
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = if (active) chipColor else TextSecondary,
            )
          }
        }
      }
    }

    if (filteredTrades.isEmpty()) {
      RegisteredText(
        text = if (analytics.closedTrades.isEmpty()) {
          if (analytics.isLiveMode) {
            "Belum ada transaksi selesai di Akun Asli. Setiap order jual (TP/SL/Trailing/Tutup Manual) akan tercatat detail Entry, Exit, Fee, Pajak, dan Net PnL di sini."
          } else {
            "Belum ada transaksi selesai di Simulasi. Tutup posisi atau biarkan bot menyentuh TP/SL untuk melihat grafik PnL & rincian tiap transaksi."
          }
        } else {
          "Tidak ada transaksi pada filter '${selectedFilter.label}'."
        },
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        filteredTrades.take(25).forEach { trade ->
          ClosedTradeDetailRow(trade = trade, displayQuote = quote)
        }
      }
    }
  }
}

private enum class PnlChartPeriod(val label: String, val windowMs: Long?) {
  ALL("Semua", null),
  H24("24J", 24L * 3_600_000L),
  D7("7H", 7L * 24L * 3_600_000L),
  D30("30H", 30L * 24L * 3_600_000L),
}

@Composable
private fun CumulativePnlEquityChart(
  points: List<PnlEquityPoint>,
  quoteCurrency: String,
  isLiveMode: Boolean,
) {
  var selectedPeriod by remember { mutableStateOf(PnlChartPeriod.ALL) }
  var showPerTradeBars by remember { mutableStateOf(false) }
  val visiblePoints = remember(points, selectedPeriod) {
    val lastTs = points.maxOfOrNull { it.atMillis } ?: 0L
    val window = selectedPeriod.windowMs
    if (window == null || lastTs <= 0L) {
      points
    } else {
      val cutoff = lastTs - window
      points.filter { it.atMillis == 0L || it.atMillis >= cutoff }
    }
  }
  var selectedIdx by remember(visiblePoints) { mutableStateOf<Int?>(null) }
  val activePoint = selectedIdx?.let { visiblePoints.getOrNull(it) } ?: visiblePoints.lastOrNull()

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(11.dp))
      .background(ElevatedSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(11.dp))
      .padding(10.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = "Grafik PnL (Realized + Floating)",
      style = MaterialTheme.typography.titleSmall,
      color = TextPrimary,
      softWrap = true,
    )
    if (activePoint != null) {
      val ptColor = if (activePoint.cumulativeNetPnl >= 0.0) BullishEmerald else BearishRose
      Text(
        text = "${activePoint.label}: ${CurrencyFormatter.formatSignedMoney(activePoint.cumulativeNetPnl, quoteCurrency)}",
        style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
        color = ptColor,
        softWrap = true,
      )
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      PnlChartPeriod.entries.forEach { period ->
        val active = period == selectedPeriod
        Box(
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(7.dp))
            .background(if (active) Ema21Cyan.copy(alpha = 0.18f) else ElevatedSurface)
            .border(1.dp, if (active) Ema21Cyan else BorderSubtle, RoundedCornerShape(7.dp))
            .clickable { selectedPeriod = period }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
          Text(
            text = period.label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = if (active) Ema21Cyan else TextSecondary,
          )
        }
      }
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      listOf(false to "Kurva PnL", true to "Per Trade").forEach { (bars, label) ->
        val active = showPerTradeBars == bars
        Box(
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(7.dp))
            .background(if (active) BullishEmerald.copy(alpha = 0.18f) else ElevatedSurface)
            .border(1.dp, if (active) BullishEmerald else BorderSubtle, RoundedCornerShape(7.dp))
            .clickable { showPerTradeBars = bars }
            .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
          Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = if (active) BullishEmerald else TextSecondary,
          )
        }
      }
    }

    if (activePoint != null && activePoint.pair.isNotBlank()) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = "${activePoint.pair} • ${activePoint.exitReason}",
          style = MaterialTheme.typography.labelSmall,
          color = Ema21Cyan,
          softWrap = true,
        )
        Text(
          text = "Trade PnL: ${CurrencyFormatter.formatSignedMoney(activePoint.tradeNetPnl, quoteCurrency)} (${CurrencyFormatter.formatSignedPercent(activePoint.tradeNetPnlPct)})",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
          color = if (activePoint.tradeNetPnl >= 0.0) BullishEmerald else BearishRose,
          softWrap = true,
        )
      }
    }

    if (visiblePoints.size >= 2) {
      val seriesValues = remember(visiblePoints, showPerTradeBars) {
        (if (showPerTradeBars) {
          visiblePoints.map { it.tradeNetPnl }
        } else {
          visiblePoints.map { it.cumulativeNetPnl }
        }).filter { it.isFinite() }
      }
      val minVal = remember(seriesValues) { min(0.0, seriesValues.minOrNull() ?: 0.0) }
      val maxVal = remember(seriesValues) { max(0.0, seriesValues.maxOrNull() ?: 0.0) }
      val span = (maxVal - minVal).takeIf { it > 0.0 && it.isFinite() } ?: 1.0
      val paddedMin = minVal - span * 0.10
      val paddedMax = maxVal + span * 0.12
      val paddedRange = (paddedMax - paddedMin).coerceAtLeast(1e-6)
      val terminalPositive = (visiblePoints.lastOrNull()?.cumulativeNetPnl ?: 0.0) >= 0.0
      val lineColor = if (terminalPositive) BullishEmerald else BearishRose
      val yLabels = remember(paddedMin, paddedRange, quoteCurrency) {
        (0..4).map { i ->
          CurrencyFormatter.formatCompactPrice(paddedMin + paddedRange * (i / 4.0), quoteCurrency)
        }
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(155.dp),
      ) {
        Column(
          modifier = Modifier
            .width(52.dp)
            .fillMaxHeight()
            .padding(vertical = 8.dp),
          verticalArrangement = Arrangement.SpaceBetween,
          horizontalAlignment = Alignment.End,
        ) {
          yLabels.asReversed().forEach { label ->
            Text(
              text = label,
              style = MonoTabularStyle.copy(fontSize = 9.sp),
              color = TextMuted,
              maxLines = 1,
            )
          }
        }
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        ) {
        Canvas(
          modifier = Modifier
            .fillMaxSize()
            .pointerInput(visiblePoints) {
              detectTapGestures { offset ->
                val ratio = (offset.x / size.width.toFloat()).coerceIn(0f, 1f)
                selectedIdx = (ratio * (visiblePoints.size - 1)).roundToInt().coerceIn(0, visiblePoints.lastIndex)
              }
            }
            .pointerInput(visiblePoints) {
              detectDragGestures { change, _ ->
                change.consume()
                val ratio = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                selectedIdx = (ratio * (visiblePoints.size - 1)).roundToInt().coerceIn(0, visiblePoints.lastIndex)
              }
            },
        ) {
          val w = size.width
          val h = size.height
          val padX = 12f
          val padY = 12f
          val usableW = (w - padX * 2f).coerceAtLeast(1f)
          val usableH = (h - padY * 2f).coerceAtLeast(1f)

          fun xFor(idx: Int): Float = padX + (idx.toFloat() / (visiblePoints.size - 1).toFloat()) * usableW
          fun yFor(v: Double): Float {
            val safe = v.takeIf { it.isFinite() } ?: 0.0
            val norm = ((safe - paddedMin) / paddedRange).toFloat().coerceIn(0f, 1f)
            return h - padY - norm * usableH
          }

          val zeroY = yFor(0.0)

          // Five horizontal grid lines aligned with the Y-axis labels.
          (0..4).forEach { i ->
            val gy = padY + usableH * (i / 4f)
            drawLine(
              color = BorderSubtle.copy(alpha = 0.55f),
              start = Offset(padX, gy),
              end = Offset(w - padX, gy),
              strokeWidth = 1f,
            )
          }
          // 0-BEP dashed baseline
          drawLine(
            color = AmberSignal.copy(alpha = 0.7f),
            start = Offset(padX, zeroY),
            end = Offset(w - padX, zeroY),
            strokeWidth = 1.6f,
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f),
          )

          if (showPerTradeBars) {
            val barW = (usableW / visiblePoints.size.toFloat() * 0.62f).coerceIn(2f, 12f)
            visiblePoints.forEachIndexed { idx, pt ->
              val x = xFor(idx)
              val y = yFor(pt.tradeNetPnl)
              val top = minOf(y, zeroY)
              val barH = kotlin.math.abs(y - zeroY).coerceAtLeast(1f)
              drawRect(
                color = (if (pt.tradeNetPnl >= 0.0) BullishEmerald else BearishRose).copy(alpha = 0.85f),
                topLeft = Offset(x - barW / 2f, top),
                size = Size(barW, barH),
              )
            }
          } else {
            val linePath = Path()
            val areaPath = Path()
            visiblePoints.forEachIndexed { idx, pt ->
              val x = xFor(idx)
              val y = yFor(pt.cumulativeNetPnl)
              if (idx == 0) {
                linePath.moveTo(x, y)
                areaPath.moveTo(x, zeroY)
                areaPath.lineTo(x, y)
              } else {
                linePath.lineTo(x, y)
                areaPath.lineTo(x, y)
              }
              if (idx == visiblePoints.lastIndex) {
                areaPath.lineTo(x, zeroY)
                areaPath.close()
              }
            }

            drawPath(
              path = areaPath,
              brush = Brush.verticalGradient(
                colors = listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)),
              ),
            )
            drawPath(
              path = linePath,
              color = lineColor,
              style = Stroke(width = 3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
          }

          // Highlight selected crosshair
          val focusIdx = selectedIdx?.coerceIn(0, visiblePoints.lastIndex)
          if (focusIdx != null) {
            val fx = xFor(focusIdx)
            drawLine(
              color = BorderHighlight,
              start = Offset(fx, padY),
              end = Offset(fx, h - padY),
              strokeWidth = 1.6f,
              pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f),
            )
          }

          // Nodes only in curve mode
          if (!showPerTradeBars) {
            visiblePoints.forEachIndexed { idx, pt ->
              val x = xFor(idx)
              val y = yFor(pt.cumulativeNetPnl)
              val nodeColor = when {
                idx == 0 -> AmberSignal
                pt.isFloatingTerminal -> Ema21Cyan
                pt.isWin -> BullishEmerald
                else -> BearishRose
              }
              val isFocused = focusIdx == idx
              drawCircle(
                color = nodeColor,
                radius = if (isFocused) 7.5f else 5f,
                center = Offset(x, y),
              )
              if (isFocused || pt.isFloatingTerminal) {
                drawCircle(
                  color = nodeColor.copy(alpha = 0.3f),
                  radius = if (isFocused) 13f else 10f,
                  center = Offset(x, y),
                )
              }
            }
          }
        }
        }
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(start = 52.dp, top = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        val first = visiblePoints.firstOrNull()
        val mid = visiblePoints.getOrNull(visiblePoints.size / 2)
        val last = visiblePoints.lastOrNull()
        listOf(first, mid, last).forEach { pt ->
          Text(
            text = pt?.label.orEmpty(),
            style = MonoTabularStyle.copy(fontSize = 9.sp),
            color = TextMuted,
            maxLines = 1,
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Garis putus-putus: Titik 0 (Impas) • Geser grafik untuk cek per transaksi",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted, softWrap = true,
        )
      }
    } else {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .height(74.dp)
          .clip(RoundedCornerShape(8.dp))
          .background(CardSurface),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = if (isLiveMode) {
            "Grafik kurva PnL Akun Asli aktif setelah ≥ 1 posisi terbuka atau transaksi selesai."
          } else {
            "Grafik kurva PnL Simulasi aktif setelah ≥ 1 posisi terbuka atau transaksi selesai."
          },
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
          modifier = Modifier.padding(horizontal = 12.dp),
        )
      }
    }
  }
}

@Composable
private fun ClosedTradeDetailRow(
  trade: ClosedTradeRecord,
  displayQuote: String,
) {
  val quote = trade.quoteCurrency.ifBlank { displayQuote }
  val isWin = trade.netPnlValue > 0.0
  val pnlColor = if (isWin) BullishEmerald else BearishRose
  val modeBadgeBg = if (trade.isLiveOrder) BullishEmeraldSoft else AmberSignalSoft
  val modeBadgeColor = if (trade.isLiveOrder) BullishEmerald else AmberSignal

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedSurface)
      .border(1.dp, pnlColor.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
      .padding(10.dp),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f).padding(end = 6.dp),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(modeBadgeBg)
            .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
          Text(
            text = if (trade.isLiveOrder) "Asli" else "Simulasi",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = modeBadgeColor,
          )
        }
        Text(
          text = trade.pair,
          style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary,
          softWrap = true,
        )
        Text(
          text = trade.exchange.displayName,
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
          softWrap = true,
        )
      }

      Column(horizontalAlignment = Alignment.End) {
        Text(
          text = CurrencyFormatter.formatSignedMoney(trade.netPnlValue, quote),
          style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
          color = pnlColor,
        )
        Text(
          text = CurrencyFormatter.formatSignedPercent(trade.netPnlPct),
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = pnlColor,
        )
      }
    }

    val reasonColor = when {
      trade.netPnlValue < 0.0 -> BearishRose
      trade.netPnlValue > 0.0 -> BullishEmerald
      else -> Ema21Cyan
    }
    Box(
      modifier = Modifier
        .clip(RoundedCornerShape(5.dp))
        .background(CardSurface)
        .border(1.dp, reasonColor.copy(alpha = 0.45f), RoundedCornerShape(5.dp))
        .padding(horizontal = 6.dp, vertical = 3.dp)
        .testTag("closed_trade_reason_${trade.id}"),
    ) {
      Text(
        text = "${trade.strategy.shortNumberLabel} · ${trade.exitReason}",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
        color = reasonColor, softWrap = true,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column {
        Text("Harga Beli → Jual", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(
          text = "${CurrencyFormatter.formatPrice(trade.entryPrice, quote)} → ${CurrencyFormatter.formatPrice(trade.exitPrice, quote)}",
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
          color = TextPrimary,
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text("Qty & Modal", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(
          text = "${CurrencyFormatter.formatCoinQty(trade.coinQty)} • ${CurrencyFormatter.formatPrice(trade.capitalAllocated, quote)}",
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
          color = TextSecondary,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Gross: ${CurrencyFormatter.formatSignedMoney(trade.grossPnlValue, quote)} • Fee+Pajak: -${CurrencyFormatter.formatPrice(trade.totalFeeTax, quote)}",
        style = MonoTabularStyle.copy(fontSize = 11.sp),
        color = AmberSignal, softWrap = true,
        modifier = Modifier.weight(1f).padding(end = 6.dp),
      )
      Text(
        text = buildString {
          append(trade.closedAtLabel)
          if (trade.orderId.isNotBlank()) append(" • #${trade.orderId.takeLast(6)}")
        },
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun PnlBreakdownLine(
  label: String,
  value: String,
  valueColor: Color,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
      modifier = Modifier.weight(1f).padding(end = 6.dp),
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
      color = valueColor,
    )
  }
}

@Composable
private fun PnlQualityTile(
  label: String,
  value: String,
  subValue: String,
  valueColor: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
      .padding(9.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted, softWrap = true,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
      color = valueColor, softWrap = true,
    )
    Text(
      text = subValue,
      style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
      color = TextSecondary, softWrap = true,
    )
  }
}
