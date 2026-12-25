package com.example.ui.screens.bot

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.bot.AltcoinOpportunity
import com.example.data.bot.BotRiskEvaluator
import com.example.data.bot.CapitalAmmoAssessment
import com.example.data.bot.CapitalAmmoGuard
import com.example.data.bot.FullMarketScanSnapshot
import com.example.data.bot.FullMarketScreener
import com.example.data.bot.RiskGateResult
import com.example.data.bot.ScreenerSignalTag
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.ActiveSlotStatus
import com.example.model.feeBreakdown
import com.example.model.toPositionSlotMetrics
import com.example.model.AppSettings
import com.example.model.AssetTierTag
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotMarketMode
import com.example.model.BotSignalDiagnostic
import com.example.model.BotState
import com.example.model.BotStrategyAdvisory
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.ExecutionLog
import com.example.model.LiveApiConnectionStatus
import com.example.model.LogStatus
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.MarketRegime
import com.example.model.MarketVerdict
import com.example.model.OpenPosition
import com.example.model.PortfolioStats
import com.example.model.RiskDashboardMetrics
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.StrategyPerformanceStats
import com.example.model.Structural4hClassification
import com.example.model.Structural4hSnapshot
import com.example.model.VirtualWallets
import com.example.ui.QuantPulseUiState
import com.example.ui.components.AutoAltcoinOrchestratorBotCard
import com.example.ui.components.BotExecutionModeSelector
import com.example.ui.components.ExchangePolicyBannerCard
import com.example.ui.components.FirstRunWizardCard
import com.example.ui.components.LiveAccountSecurityCard
import com.example.ui.components.LiveBotMarketAdvisoryCard
import com.example.ui.components.LiveBotTradingMonitorDialog
import com.example.ui.components.LiveBotTradingTerminalCard
import com.example.ui.components.PnlDetailAndChartCard
import com.example.ui.components.RealtimePortfolioCard
import com.example.ui.components.RegisteredText
import com.example.ui.components.ScalpingStrategyGrid2x2
import com.example.ui.components.SmartMarketRegimeAlertBanner
import com.example.ui.components.UiPreferences
import com.example.ui.theme.AccentIndigo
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
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.QuantColors
import com.example.ui.theme.QuantDimens
import com.example.ui.theme.QuantMetricNumberStyle
import com.example.ui.theme.QuantRadius
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.quantCardShape
import com.example.ui.theme.quantInsetShape
import com.example.util.BotCsvExporter
import com.example.util.BotExportFormat
import com.example.util.CurrencyFormatter
import com.example.util.PortfolioValuationCalculator
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.round
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import com.example.model.ClosedTradeRecord
import com.example.ui.components.LocalUiDensityMode
import com.example.ui.components.UiDensityMode


enum class PositionsHistoryTab(val label: String, val tagSuffix: String) {
  POSISI("Posisi", "posisi"),
  RIWAYAT("Riwayat", "riwayat"),
}

@Composable
fun BotPositionsOrHistorySegmentedRow(
  selectedTab: PositionsHistoryTab,
  openPositionsCount: Int,
  closedTradesCount: Int,
  onSelectTab: (PositionsHistoryTab) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(QuantRadius.pill))
      .background(QuantColors.surfaceLevel2)
      .border(1.dp, QuantColors.hairline, RoundedCornerShape(QuantRadius.pill))
      .padding(4.dp)
      .testTag("bot_positions_history_segmented"),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    PositionsHistoryTab.entries.forEach { tab ->
      val active = selectedTab == tab
      val count = if (tab == PositionsHistoryTab.POSISI) openPositionsCount else closedTradesCount
      val containerColor by animateColorAsState(
        targetValue = if (active) AccentIndigo else Color.Transparent,
        animationSpec = tween(durationMillis = 180),
        label = "positions_segment_container",
      )
      val contentColor by animateColorAsState(
        targetValue = if (active) TextPrimary else TextSecondary,
        animationSpec = tween(durationMillis = 180),
        label = "positions_segment_content",
      )
      Row(
        modifier = Modifier
          .weight(1f)
          .clip(RoundedCornerShape(QuantRadius.pill))
          .background(containerColor)
          .clickable { onSelectTab(tab) }
          .minimumInteractiveComponentSize()
          .padding(horizontal = 10.dp, vertical = 9.dp)
          .testTag("bot_positions_segment_${tab.tagSuffix}"),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "${tab.label} ($count)",
          style = MaterialTheme.typography.labelMedium.copy(
            fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
          ),
          color = contentColor,
          softWrap = true,
        )
      }
    }
  }
}

@Composable
private fun PositionMetricRow(
  label: String,
  value: String,
  valueColor: Color,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 5.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted,
      softWrap = true,
    )
    Text(
      text = value,
      style = QuantMetricNumberStyle,
      color = valueColor,
      softWrap = true,
    )
  }
}

@Composable
fun ClosedTradesHistorySection(
  closedTrades: List<ClosedTradeRecord>,
  isLiveMode: Boolean,
  onExportCsv: () -> Unit,
  onExportJson: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val density = LocalUiDensityMode.current
  val cardPad = if (density == UiDensityMode.COMPACT) 10.dp else 14.dp
  val gap = if (density == UiDensityMode.COMPACT) 6.dp else 8.dp

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(cardPad)
      .testTag("bot_closed_trades_history_section"),
    verticalArrangement = Arrangement.spacedBy(gap),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = if (isLiveMode) "Riwayat Transaksi Asli" else "Riwayat Transaksi Simulasi",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = "${closedTrades.size} transaksi tertutup (Net setelah fee & pajak)",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
        )
      }
      if (closedTrades.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
          OutlinedButton(
            onClick = onExportCsv,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("history_export_csv_button"),
          ) {
            Text("CSV", style = MaterialTheme.typography.labelSmall, color = Ema21Cyan)
          }
          OutlinedButton(
            onClick = onExportJson,
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("history_export_json_button"),
          ) {
            Text("JSON", style = MaterialTheme.typography.labelSmall, color = Ema21Cyan)
          }
        }
      }
    }

    if (closedTrades.isEmpty()) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(18.dp)
          .testTag("bot_closed_trades_empty"),
        contentAlignment = Alignment.Center,
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Text(
            text = "Belum ada riwayat transaksi tertutup.",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
            color = TextPrimary,
          )
          Text(
            text = "Transaksi yang selesai ditutup akan tampil lengkap dengan fee, pajak, dan Net PnL.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
        }
      }
    } else {
      closedTrades.sortedByDescending { it.closedAtMillis }.take(100).forEach { trade ->
        val isWin = trade.netPnlValue >= 0.0
        val pnlColor = if (isWin) BullishEmerald else BearishRose
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedSurface)
            .border(1.dp, pnlColor.copy(alpha = 0.28f), RoundedCornerShape(10.dp))
            .padding(cardPad)
            .testTag("closed_trade_card_${trade.id}"),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
          ) {
            Text(
              text = "${trade.pair} · ${trade.exchange.displayName}",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
              color = TextPrimary,
              softWrap = true,
              modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Text(
              text = CurrencyFormatter.formatSignedPercent(trade.netPnlPct),
              style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
              color = pnlColor,
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Top,
          ) {
            Text(
              text = "${CurrencyFormatter.formatPrice(trade.entryPrice, trade.quoteCurrency)} → ${CurrencyFormatter.formatPrice(trade.exitPrice, trade.quoteCurrency)}",
              style = MonoTabularStyle.copy(fontSize = 11.sp),
              color = TextSecondary,
              softWrap = true,
              modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            Text(
              text = (if (isWin) "+" else "") + CurrencyFormatter.formatPrice(trade.netPnlValue, trade.quoteCurrency),
              style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
              color = pnlColor,
            )
          }
          Text(
            text = "Modal: ${CurrencyFormatter.formatPrice(trade.capitalAllocated, trade.quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = TextPrimary,
            softWrap = true,
          )
          val moneyScale = if (trade.quoteCurrency.equals("IDR", ignoreCase = true)) 0 else 8
          val grossBd = java.math.BigDecimal.valueOf(trade.grossPnlValue)
            .setScale(moneyScale, java.math.RoundingMode.HALF_UP)
          val netBd = java.math.BigDecimal.valueOf(trade.netPnlValue)
            .setScale(moneyScale, java.math.RoundingMode.HALF_UP)
          Text(
            text = "Laba Kotor: ${CurrencyFormatter.formatPrice(grossBd.toDouble(), trade.quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = TextSecondary,
            softWrap = true,
          )
          val feeParts = trade.feeBreakdown()
          Text(
            text = "Biaya Trading BUY: -${CurrencyFormatter.formatPrice(feeParts.buyFee.toDouble(), trade.quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = AmberSignal,
            softWrap = true,
          )
          Text(
            text = "Biaya Trading SELL: -${CurrencyFormatter.formatPrice(feeParts.sellFee.toDouble(), trade.quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = AmberSignal,
            softWrap = true,
          )
          Text(
            text = "Pajak (PPN/PPh)${if (feeParts.isEstimated) " (est)" else ""}: -${CurrencyFormatter.formatPrice(feeParts.tax.toDouble(), trade.quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = AmberSignal,
            softWrap = true,
          )
          Text(
            text = "Total Biaya & Pajak: -${CurrencyFormatter.formatPrice(feeParts.total.toDouble(), trade.quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = AmberSignal,
            softWrap = true,
          )
          Text(
            text = "Laba Bersih: ${if (netBd.signum() > 0) "+" else ""}${CurrencyFormatter.formatPrice(netBd.toDouble(), trade.quoteCurrency)} (${CurrencyFormatter.formatSignedPercent(trade.netPnlPct)})",
            style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
            color = pnlColor,
            softWrap = true,
          )
          Text(
            text = "${trade.exitReason} · Fee/Pajak ${CurrencyFormatter.formatPrice(trade.totalFeeTax, trade.quoteCurrency)}",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            softWrap = true,
          )
          Text(
            text = trade.closedAtLabel,
            style = MonoTabularStyle.copy(fontSize = 10.5.sp),
            color = TextMuted,
          )
        }
      }
    }
  }
}


@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OpenPositionsSection(
  positions: List<OpenPosition>,
  targetExchange: Exchange,
  isLiveMode: Boolean,
  isProfitOnlyGuardActive: Boolean,
  manualBuyPair: String,
  manualBuyT1Capital: Double,
  slotStatuses: List<ActiveSlotStatus> = emptyList(),
  onManualPaperBuy: () -> Unit,
  onClosePositionNow: (String) -> Unit,
  onRequestEmergencyForceClose: (String) -> Unit,
) {
  val manualBuyQuote = targetExchange.quoteCurrencyForPair(manualBuyPair)
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Posisi Terbuka (${positions.size})",
        style = MaterialTheme.typography.titleMedium,
        color = TextPrimary,
      )
      OutlinedButton(
        onClick = onManualPaperBuy,
        border = androidx.compose.foundation.BorderStroke(1.dp, BullishEmerald.copy(alpha = 0.7f)),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("manual_paper_buy_button"),
      ) {
        Icon(imageVector = Icons.Default.AddShoppingCart, contentDescription = null, tint = BullishEmerald, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(5.dp))
        Text(
          text = com.example.data.bot.BotEntryGuard.manualBuyButtonLabel(
            pair = manualBuyPair,
            isLive = isLiveMode,
            exchange = targetExchange,
          ),
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = BullishEmerald,
          softWrap = true,
        )
      }
    }

    if (!isLiveMode) {
      Text(
        text = "Aset Terpilih: $manualBuyPair (${targetExchange.displayName})",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
        color = TextPrimary,
        softWrap = true,
      )
      Text(
        text = "Nominal Entry (T1 20%): ${CurrencyFormatter.formatPrice(manualBuyT1Capital, manualBuyQuote)}",
        style = MonoTabularStyle.copy(fontSize = 11.sp),
        color = TextSecondary,
        softWrap = true,
      )
    }

    if (positions.isEmpty()) {
      Text(
        text = if (isLiveMode) {
          "Belum ada posisi terbuka. Bot Akun Asli hanya menjalankan transaksi beli & jual Spot tanpa akses transfer keluar."
        } else {
          "Belum ada posisi terbuka. Aktifkan bot untuk entry otomatis sesuai sinyal live, atau ketuk Beli Simulasi untuk mencoba."
        },
        style = MaterialTheme.typography.bodyMedium,
        color = TextSecondary,
      )
    } else {
      positions.forEach { pos ->
        val quote = pos.exchange.quoteCurrencyForPair(pos.pair)
        val isUp = pos.unrealizedNetPnlPercent >= 0.0
        val pnlColor = if (isUp) BullishEmerald else BearishRose
        val minProfitTarget = pos.minProfitableExitPrice.takeIf { it.isFinite() && it > 0.0 } ?: pos.breakEvenPrice
        val profitTargetReady = pos.currentPrice >= minProfitTarget && pos.unrealizedNetPnlValue > 0.0
        val spanToMinProfit = (minProfitTarget - pos.entryPrice).coerceAtLeast(minProfitTarget * 0.0025)
        val progressToMinProfit = if (profitTargetReady) {
          1f
        } else {
          ((pos.currentPrice - pos.entryPrice + spanToMinProfit * 0.25) / (spanToMinProfit * 1.25))
            .toFloat()
            .coerceIn(0.05f, 0.98f)
        }
        val distToMinExitPct = if (pos.currentPrice > 0.0) {
          ((minProfitTarget - pos.currentPrice) / pos.currentPrice) * 100.0
        } else {
          0.0
        }

        val animatedCardBorder by animateColorAsState(
          targetValue = when {
            profitTargetReady -> BullishEmerald.copy(alpha = 0.55f)
            pos.recoveryModeActive -> AmberSignal.copy(alpha = 0.55f)
            else -> QuantColors.hairline
          },
          animationSpec = tween(durationMillis = 220),
          label = "open_position_border",
        )
        val animatedCardBackground by animateColorAsState(
          targetValue = if (profitTargetReady) BullishEmeraldSoft.copy(alpha = 0.55f) else QuantColors.surfaceLevel2,
          animationSpec = tween(durationMillis = 220),
          label = "open_position_background",
        )

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(quantCardShape())
            .background(animatedCardBackground)
            .border(1.dp, animatedCardBorder, quantCardShape())
            .padding(QuantDimens.cardPadding()),
          verticalArrangement = Arrangement.spacedBy(QuantDimens.sectionGap()),
        ) {
          // Zona atas: identitas pair, bursa, dan badge mode/arah (FlowRow, aman 360dp).
          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(QuantRadius.pill))
                .background(if (pos.isLiveOrder) BullishEmeraldSoft else AmberSignalSoft)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
              Text(
                text = if (pos.isLiveOrder) "Asli" else "Simulasi",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (pos.isLiveOrder) BullishEmerald else AmberSignal,
              )
            }
            Text(
              text = pos.pair,
              style = MonoTabularStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
              color = TextPrimary,
            )
            Text(
              text = "${pos.strategy.shortNumberLabel} · ${pos.exchange.displayName}",
              style = MaterialTheme.typography.labelMedium,
              color = TextMuted,
              softWrap = true,
            )
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(QuantRadius.pill))
                .background(QuantColors.surfaceLevel1)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
              Text(
                text = "Qty ${CurrencyFormatter.formatCoinQty(pos.acquiredCoinQty)}",
                style = QuantMetricNumberStyle.copy(fontSize = 11.sp),
                color = TextSecondary,
              )
            }
          }

          // Zona tengah: metrik harga & PnL bertumpuk vertikal (tanpa ellipsis).
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .clip(quantInsetShape())
              .background(QuantColors.surfaceLevel1)
              .border(1.dp, QuantColors.hairline, quantInsetShape())
              .padding(QuantDimens.insetPadding()),
          ) {
            PositionMetricRow(
              label = "Harga Masuk (Avg Entry)",
              value = CurrencyFormatter.formatPrice(pos.entryPrice, quote),
              valueColor = TextSecondary,
            )
            HorizontalDivider(color = QuantColors.hairline.copy(alpha = 0.6f), thickness = 1.dp)
            PositionMetricRow(
              label = "Harga Saat Ini",
              value = CurrencyFormatter.formatPrice(pos.currentPrice, quote),
              valueColor = TextPrimary,
            )
            HorizontalDivider(color = QuantColors.hairline.copy(alpha = 0.6f), thickness = 1.dp)
            PositionMetricRow(
              label = "Target Keluar Bersih (Min Profit Exit)",
              value = CurrencyFormatter.formatPrice(minProfitTarget, quote),
              valueColor = BullishEmerald,
            )
            HorizontalDivider(color = QuantColors.hairline.copy(alpha = 0.6f), thickness = 1.dp)
            PositionMetricRow(
              label = "Net PnL Berjalan",
              value = "${CurrencyFormatter.formatSignedMoney(pos.unrealizedNetPnlValue, quote)} (${CurrencyFormatter.formatSignedPercent(pos.unrealizedNetPnlPercent)})",
              valueColor = pnlColor,
            )

            // Same SSOT as Slot Pair Aktif: never recompute capital from Double here.
            val slotMetrics = slotStatuses
              .firstOrNull { it.positionId == pos.id }
              ?.toPositionSlotMetrics()
            val usedCapital = slotMetrics?.usedCapital ?: pos.capitalAllocated
            val remainingSo = slotMetrics?.remainingSoBudget ?: 0.0
            val trancheCount = slotMetrics?.trancheCount ?: pos.activeTranches
            val maxTranches = slotMetrics?.maxTranches ?: pos.maxTranches
            val remainingCount = slotMetrics?.remainingEntriesCount
              ?: (maxTranches - trancheCount).coerceAtLeast(0)
            val nextSo = slotMetrics?.nextSoAmount ?: 0.0
            HorizontalDivider(color = QuantColors.hairline.copy(alpha = 0.6f), thickness = 1.dp)
            PositionMetricRow(
              label = "Dana Digunakan (Modal Terpakai)",
              value = CurrencyFormatter.formatPrice(usedCapital, quote),
              valueColor = BullishEmerald,
            )
            HorizontalDivider(color = QuantColors.hairline.copy(alpha = 0.6f), thickness = 1.dp)
            PositionMetricRow(
              label = "Sisa Peluru SO",
              value = CurrencyFormatter.formatPrice(remainingSo, quote),
              valueColor = TextSecondary,
            )
            Text(
              text = when (trancheCount) {
                1 -> "Posisi T1/4 (Entry Awal) · Menunggu SO2"
                2 -> "Posisi SO2/4 (2 Tranche terisi)"
                3 -> "Posisi SO3/4 (3 Tranche terisi)"
                4 -> "Posisi SO4/4 (Peluru Penuh) · Tahan tunggu Min Exit"
                else -> "Posisi T$trancheCount/$maxTranches"
              },
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = AmberSignal,
              softWrap = true,
            )
            Text(
              text = if (remainingCount > 0) {
                "Sisa ${remainingCount}x entry SO (berikutnya ${CurrencyFormatter.formatPrice(nextSo, quote)})"
              } else {
                "0x lagi · Tahan tunggu Min Exit"
              },
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
              softWrap = true,
            )
          }

          // Zona bawah: strip lantai profit +0.80% NO_LOSS_SELL dan progres ke Min Exit.
          val floorLocked = profitTargetReady || pos.breakevenLocked
          val floorColor = if (floorLocked) BullishEmerald else AmberSignal
          val floorBackground = if (floorLocked) BullishEmeraldSoft else AmberSignalSoft
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .clip(quantInsetShape())
              .background(floorBackground)
              .border(1.dp, floorColor.copy(alpha = 0.5f), quantInsetShape())
              .padding(horizontal = QuantDimens.insetPadding(), vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            FlowRow(
              horizontalArrangement = Arrangement.spacedBy(6.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
              modifier = Modifier.fillMaxWidth(),
            ) {
              Icon(
                imageVector = if (floorLocked) Icons.Default.Lock else Icons.Default.Shield,
                contentDescription = "Status lantai profit",
                tint = floorColor,
                modifier = Modifier.size(14.dp),
              )
              Text(
                text = "Lantai Profit +0.80% · NO_LOSS_SELL",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = floorColor,
                softWrap = true,
              )
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(QuantRadius.pill))
                  .background(floorColor.copy(alpha = 0.16f))
                  .padding(horizontal = 8.dp, vertical = 2.dp),
              ) {
                Text(
                  text = if (floorLocked) "TERKUNCI" else "MENUNGGU",
                  style = QuantMetricNumberStyle.copy(fontSize = 10.5.sp),
                  color = floorColor,
                )
              }
            }
            Text(
              text = "Net BEP: ${CurrencyFormatter.formatPrice(pos.breakEvenPrice, quote)}",
              style = QuantMetricNumberStyle,
              color = AmberSignal,
              softWrap = true,
            )
            Text(
              text = if (profitTargetReady) {
                "Siap Ambil Profit: harga live sudah melewati lantai profit bersih."
              } else {
                "Butuh +${CurrencyFormatter.formatDecimal(distToMinExitPct.coerceAtLeast(0.0), 2)}% ke Min Exit sebelum SELL diizinkan."
              },
              style = MaterialTheme.typography.labelSmall,
              color = if (profitTargetReady) BullishEmerald else TextPrimary,
              softWrap = true,
            )
            LinearProgressIndicator(
              progress = { progressToMinProfit },
              color = if (profitTargetReady) BullishEmerald else Ema21Cyan,
              trackColor = BorderSubtle,
              modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            )
          }

          FlowRow(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(CardSurface)
                .padding(horizontal = 9.dp, vertical = 3.dp)
                .testTag("open_pos_tranche_${pos.id}"),
            ) {
              Text(
                text = "Tranche ${pos.activeTranches}/${pos.maxTranches} (${pos.trancheCapitalPctUsed}%)",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = Ema21Cyan,
              )
            }

            if (pos.breakevenLocked && pos.dynamicStopLossPrice > 0.0) {
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(50))
                  .background(BullishEmeraldSoft)
                  .padding(horizontal = 9.dp, vertical = 3.dp)
                  .testTag("open_pos_bep_locked_${pos.id}"),
              ) {
                Text(
                  text = "Lantai Profit · ${CurrencyFormatter.formatPrice(pos.dynamicStopLossPrice, quote)}",
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = BullishEmerald,
                )
              }
            }

            if (pos.recoveryModeActive) {
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(50))
                  .background(AmberSignalSoft)
                  .padding(horizontal = 9.dp, vertical = 3.dp)
                  .testTag("open_pos_recovery_${pos.id}"),
              ) {
                Text(
                  text = "Pemulihan DCA",
                  style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = AmberSignal,
                )
              }
            }

            if (pos.sellBlockedCount > 0 || pos.lastSellGateStatus == "SELL_BLOCKED_BELOW_NET_BEP") {
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(50))
                  .background(BearishRoseSoft)
                  .padding(horizontal = 9.dp, vertical = 3.dp),
              ) {
                Text(
                  text = "Jual Ditahan (${pos.sellBlockedCount}x)",
                  style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = BearishRose,
                )
              }
            }
          }

          val sellBlockedByGuard = isProfitOnlyGuardActive && !profitTargetReady
          OutlinedButton(
            onClick = { onClosePositionNow(pos.id) },
            colors = ButtonDefaults.outlinedButtonColors(
              contentColor = if (sellBlockedByGuard) AmberSignal else BearishRose,
            ),
            border = androidx.compose.foundation.BorderStroke(
              1.dp,
              if (sellBlockedByGuard) AmberSignal.copy(alpha = 0.7f) else BearishRose.copy(alpha = 0.7f),
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
              .fillMaxWidth()
              .minimumInteractiveComponentSize()
              .testTag("close_position_${pos.id}"),
          ) {
            Icon(
              imageVector = if (sellBlockedByGuard) Icons.Default.Shield else Icons.Default.Close,
              contentDescription = if (sellBlockedByGuard) "Proteksi Profit Aktif" else "Tutup Posisi",
              modifier = Modifier.size(15.dp),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = if (sellBlockedByGuard) {
                "Menunggu Profit Bersih >= +0,80%"
              } else {
                "Tutup Posisi (Market Sell)"
              },
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            )
          }

          if (sellBlockedByGuard) {
            OutlinedButton(
              onClick = { onRequestEmergencyForceClose(pos.id) },
              colors = ButtonDefaults.outlinedButtonColors(contentColor = BearishRose),
              border = androidx.compose.foundation.BorderStroke(1.dp, BearishRose.copy(alpha = 0.65f)),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
              shape = RoundedCornerShape(9.dp),
              modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag("emergency_force_close_${pos.id}"),
            ) {
              Icon(
                imageVector = Icons.Default.WarningAmber,
                contentDescription = "Tutup Paksa Darurat",
                modifier = Modifier.size(14.dp),
              )
              Spacer(modifier = Modifier.width(6.dp))
              Text(
                text = "Tutup Paksa Darurat (2-Langkah)",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun ExecutionLogsSection(
  logs: List<ExecutionLog>,
  isLiveMode: Boolean,
  onExportCsv: () -> Unit,
  onExportJson: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = if (isLiveMode) "Timeline Aktivitas (Akun Asli)" else "Timeline Aktivitas (Simulasi)",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          softWrap = true,
        )
        Text(
          text = "${logs.size} catatan • Ekspor laporan transaksi ke CSV atau JSON",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
          softWrap = true,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = onExportCsv,
          colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
          border = androidx.compose.foundation.BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.55f)),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier
            .weight(1f)
            .minimumInteractiveComponentSize()
            .testTag("export_bot_csv_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Download,
            contentDescription = "Ekspor riwayat dan performa bot ke file CSV",
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(5.dp))
          Text(
            text = "Ekspor CSV",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          )
        }

        OutlinedButton(
          onClick = onExportJson,
          colors = ButtonDefaults.outlinedButtonColors(contentColor = BullishEmerald),
          border = androidx.compose.foundation.BorderStroke(1.dp, BullishEmerald.copy(alpha = 0.55f)),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier
            .weight(1f)
            .minimumInteractiveComponentSize()
            .testTag("export_bot_json_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Download,
            contentDescription = "Ekspor riwayat dan performa bot ke file JSON",
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(5.dp))
          Text(
            text = "Ekspor JSON",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          )
        }
      }
    }

    if (logs.isEmpty()) {
      Text(
        text = if (isLiveMode) {
          "Belum ada aktivitas transaksi pada akun asli Spot."
        } else {
          "Belum ada aktivitas bot simulasi."
        },
        style = MaterialTheme.typography.bodyMedium,
        color = TextSecondary,
      )
    } else {
      logs.forEachIndexed { index, log ->
        val statusColor = when (log.status) {
          LogStatus.SUCCESS -> BullishEmerald
          LogStatus.SKIPPED -> AmberSignal
          LogStatus.WARNING -> BearishRose
          LogStatus.CLOSED -> Ema21Cyan
        }
        val statusIcon = when (log.status) {
          LogStatus.SUCCESS -> Icons.Default.CheckCircle
          LogStatus.SKIPPED -> Icons.Default.Shield
          LogStatus.WARNING -> Icons.Default.WarningAmber
          LogStatus.CLOSED -> Icons.Default.CheckCircle
        }
        val cleanAction = log.action
          .replace("NO_LOSS_SELL", "Anti-Rugi")
          .replace("®", "Simulasi")
          .trim()
        val cleanDetail = log.detailId
          .replace("NO_LOSS_SELL", "Anti-Rugi")
          .replace("®", "Simulasi")
          .trim()
        val quote = log.exchange.quoteCurrencyForPair(log.pair)

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalAlignment = Alignment.Top,
        ) {
          Box(
            modifier = Modifier
              .padding(top = 2.dp)
              .size(28.dp)
              .clip(CircleShape)
              .background(statusColor.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = statusIcon,
              contentDescription = null,
              tint = statusColor,
              modifier = Modifier.size(15.dp),
            )
          }

          Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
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
                Text(
                  text = log.pair,
                  style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                  color = TextPrimary,
                )
                Box(
                  modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(ElevatedSurface)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                  Text(
                    text = log.exchange.displayName,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    color = TextSecondary,
                  )
                }
                Text(text = log.timestamp, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold), color = TextMuted)
              }
              if (log.price > 0.0) {
                Text(
                  text = CurrencyFormatter.formatPrice(log.price, quote),
                  style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                  color = TextPrimary,
                )
              }
            }

            Text(
              text = cleanAction,
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = statusColor,
            )
            Text(
              text = cleanDetail,
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            if (log.feeAmount > 0.0 || log.taxAmount > 0.0) {
              Text(
                text = "Biaya: ${CurrencyFormatter.formatPrice(log.feeAmount, quote)} • Pajak: ${CurrencyFormatter.formatPrice(log.taxAmount, quote)}",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = AmberSignal,
              )
            }
          }
        }
        if (index < logs.lastIndex) {
          HorizontalDivider(color = BorderSubtle.copy(alpha = 0.6f), thickness = 1.dp)
        }
      }
    }
  }
}

@Composable
fun EmergencyForceCloseDialog(
  position: OpenPosition?,
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = CardSurface,
    titleContentColor = BearishRose,
    textContentColor = TextSecondary,
    icon = {
      Icon(
        imageVector = Icons.Default.WarningAmber,
        contentDescription = "Peringatan Tutup Paksa Darurat",
        tint = BearishRose,
        modifier = Modifier.size(30.dp),
      )
    },
    title = {
      Text(
        text = "Konfirmasi Tutup Paksa Darurat",
        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
      )
    },
    text = {
      val posText = if (position != null) {
        val quote = position.exchange.quoteCurrencyForPair(position.pair)
        "Posisi ${position.pair} saat ini masih di bawah Floor +0.80% Net Profit (${CurrencyFormatter.formatSignedMoney(position.unrealizedNetPnlValue, quote)} / ${CurrencyFormatter.formatSignedPercent(position.unrealizedNetPnlPercent)}). Menutup paksa sekarang akan merealisasikan kerugian atau biaya transaksi."
      } else {
        "Posisi ini saat ini ditahan oleh Anti-Rugi karena belum mencapai +0.80% Net Profit setelah fee, pajak, dan slippage."
      }
      Column(
        modifier = Modifier.testTag("emergency_force_close_dialog"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(text = posText, style = MaterialTheme.typography.bodyMedium, color = TextPrimary)
        Text(
          text = "Apakah Anda yakin ingin melewati pelindung Anti-Rugi dan menjual paksa posisi ini di harga pasar saat ini?",
          style = MaterialTheme.typography.bodySmall,
          color = BearishRose,
        )
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        colors = ButtonDefaults.buttonColors(containerColor = BearishRose, contentColor = TextPrimary),
        modifier = Modifier.testTag("confirm_emergency_force_close_button"),
      ) {
        Text("Ya, Tutup Paksa Sekarang", fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.testTag("cancel_emergency_force_close_button")) {
        Text("Pertahankan (Anti-Rugi)", color = BullishEmerald)
      }
    },
  )
}
