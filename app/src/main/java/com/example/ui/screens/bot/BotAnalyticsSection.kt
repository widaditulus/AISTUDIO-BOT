package com.example.ui.screens.bot

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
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
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.NoLossHealthMetrics
import com.example.data.bot.FullMarketScanSnapshot
import com.example.data.bot.FullMarketScreener
import com.example.data.bot.RiskGateResult
import com.example.data.bot.ScreenerSignalTag
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.ActiveSlotStatus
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
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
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

@Composable
fun BotRiskConfigurationCard(
  config: BotConfig,
  riskGate: RiskGateResult,
  strategyStats: Map<ScalpingStrategy, StrategyPerformanceStats>,
  advisory: BotStrategyAdvisory?,
  isLiveMode: Boolean,
  isBotRunning: Boolean,
  isRefreshingAdvisory: Boolean,
  onRefreshAdvisory: () -> Unit,
  onApplyRecommendedStrategy: () -> Unit,
  onSelectStrategy: (ScalpingStrategy) -> Unit,
  onOpenAssetSelector: () -> Unit,
  onOpenSettingsSheet: () -> Unit,
) {
  var isExpanded by rememberSaveable(isBotRunning) { mutableStateOf(isBotRunning) }
  val primaryBotPair = config.activePairs.firstOrNull() ?: config.targetExchange.pairs.first()
  val primaryQuote = config.targetExchange.quoteCurrencyForPair(primaryBotPair)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp)
      .testTag("bot_risk_config_card"),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .clickable { isExpanded = !isExpanded }
        .testTag("bot_risk_config_expand_button"),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Shield,
          contentDescription = "Strategi, Biaya & Manajemen Risiko",
          tint = BullishEmerald,
          modifier = Modifier.size(18.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Strategi, Biaya & Manajemen Risiko",
            style = MaterialTheme.typography.titleMedium,
            color = TextPrimary,
          )
          Text(
            text = "${config.strategy.shortNumberLabel} · TP +${config.takeProfitPercent}% / " +
              if (false) {
                if (config.isProfitOnlyGuardActive) "Anti-Rugi" else "SL -${config.stopLossPercent}%"
              } else {
                "NO_LOSS_SELL"
              } +
              " · ${CurrencyFormatter.formatPrice(config.orderCapital, primaryQuote)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = TextMuted, softWrap = true,
          )
        }
      }
      Icon(
        imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
        contentDescription = if (isExpanded) "Ciutkan konfigurasi strategi & risiko" else "Buka konfigurasi strategi & risiko",
        tint = TextSecondary,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Button(
        onClick = onOpenSettingsSheet,
        colors = ButtonDefaults.buttonColors(containerColor = Ema21Cyan, contentColor = ObsidianBg),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .testTag("open_bot_settings_sheet_button"),
      ) {
        Icon(imageVector = Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(17.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = "Pengaturan Bot",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          softWrap = true,
        )
      }

      OutlinedButton(
        onClick = onOpenAssetSelector,
        shape = RoundedCornerShape(10.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, BorderHighlight),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .testTag("bot_config_open_asset_selector_button"),
      ) {
        Icon(imageVector = Icons.Default.Radar, contentDescription = null, tint = Ema21Cyan, modifier = Modifier.size(17.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = "Pair (${config.activePairs.size}/7)",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          softWrap = true,
        )
      }
    }

    AnimatedVisibility(visible = isExpanded) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        LiveBotMarketAdvisoryCard(
          advisory = advisory,
          isLiveMode = isLiveMode,
          isRefreshing = isRefreshingAdvisory,
          onRefreshAdvisory = onRefreshAdvisory,
          onApplyRecommendedStrategy = onApplyRecommendedStrategy,
        )

        ScalpingStrategyGrid2x2(
          selectedStrategy = config.strategy,
          targetExchange = config.targetExchange,
          strategyStats = strategyStats,
          primaryPair = primaryBotPair,
          recommendedStrategy = advisory?.recommendedStrategy,
          onSelectStrategy = onSelectStrategy,
        )

        val guardColor = if (riskGate.allowed) BullishEmerald else BearishRose
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (riskGate.allowed) BullishEmeraldSoft else BearishRoseSoft)
            .border(1.dp, guardColor.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = if (riskGate.allowed) Icons.Default.Security else Icons.Default.WarningAmber,
            contentDescription = "Status Kontrol Risiko",
            tint = guardColor,
            modifier = Modifier.size(18.dp),
          )
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
              text = if (riskGate.allowed) {
                "Proteksi Risiko Aktif • Entry Diizinkan"
              } else {
                "PROTEKSI RISIKO: ${riskGate.reasonCode}"
              },
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
              color = guardColor,
            )
            Text(
              text = if (riskGate.allowed) {
                String.format(
                  Locale.US,
                  "Drawdown hari ini: -%.2f%% • Loss beruntun: %d/%s",
                  riskGate.dailyDrawdownPct,
                  riskGate.consecutiveLossStreak,
                  if (config.maxConsecutiveLosses > 0) config.maxConsecutiveLosses.toString() else "Off",
                )
              } else {
                riskGate.reasonDetail
              },
              style = MaterialTheme.typography.labelSmall,
              color = TextPrimary,
            )
          }
        }
      }
    }
  }
}

@Composable
fun BotLiveDiagnosticCard(
  diagnostic: BotSignalDiagnostic?,
  botState: BotState,
  onApplySpotBuyLowPreset: () -> Unit,
) {
  val cfg = botState.config
  val isIndodaxSpotBuyLowActive = cfg.targetExchange == Exchange.INDODAX &&
    cfg.strategy == ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE &&
    cfg.holdUntilProfitEnabled

  val statusColor = when {
    diagnostic?.isBlockedByMacro == true -> AmberSignal
    diagnostic?.isReadyToBuy == true -> BullishEmerald
    else -> Ema21Cyan
  }
  val statusBg = when {
    diagnostic?.isBlockedByMacro == true -> AmberSignalSoft
    diagnostic?.isReadyToBuy == true -> BullishEmeraldSoft
    else -> ElevatedSurface
  }
  val badgeLabel = when {
    diagnostic?.isBlockedByMacro == true -> "Ditahan Makro"
    diagnostic?.isReadyToBuy == true -> "Siap Beli"
    else -> "Memantau Diskon"
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp)
      .testTag("bot_live_diagnostic_card"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        Text(
          text = if (diagnostic?.isReadyToBuy == true) {
            "Siap Beli — Semua Syarat Terpenuhi"
          } else {
            "Kenapa belum beli?"
          },
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = when {
            cfg.isProfitOnlyGuardActive ->
              "Mode Anti-Rugi aktif: entry terkonfirmasi 4H, keluar hanya saat profit bersih memadai."
            else ->
              "Tanpa stop-loss otomatis (NO_LOSS_SELL) — rugi tidak dibatasi otomatis saat harga turun."
          },
          style = MaterialTheme.typography.bodySmall,
          color = TextMuted,
        )
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(50))
          .background(statusBg)
          .padding(horizontal = 9.dp, vertical = 4.dp),
      ) {
        Text(
          text = badgeLabel,
          style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = statusColor,
        )
      }
    }

    if (diagnostic != null) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, statusColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = diagnostic.headline,
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = statusColor,
          softWrap = true,
        )
        Text(
          text = diagnostic.detail,
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
          softWrap = true,
        )
        if (diagnostic.checks.isNotEmpty()) {
          Spacer(modifier = Modifier.height(4.dp))
          Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            diagnostic.checks.forEach { check ->
              val checkColor = if (check.passed) BullishEmerald else BearishRose
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(8.dp))
                  .background(CardSurface)
                  .border(1.dp, checkColor.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                  .padding(horizontal = 8.dp, vertical = 6.dp)
                  .testTag("diagnostic_check_${check.id}"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
              ) {
                Icon(
                  imageVector = if (check.passed) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                  contentDescription = if (check.passed) "Lulus ${check.label}" else "Gagal ${check.label}",
                  tint = checkColor,
                  modifier = Modifier.size(16.dp).padding(top = 2.dp),
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                  Text(
                    text = "${check.label} · ${if (check.passed) "LULUS" else "TAHAN"}",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = checkColor,
                    softWrap = true,
                  )
                  Text(
                    text = check.detail,
                    style = MaterialTheme.typography.labelSmall,
                    color = TextSecondary,
                    softWrap = true,
                  )
                }
              }
            }
          }
        }
        if (diagnostic.livePrice > 0.0) {
          Spacer(modifier = Modifier.height(2.dp))
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
          ) {
            Text(
              text = "RSI ${diagnostic.timeframeLabel}: ${CurrencyFormatter.formatDecimal(diagnostic.rsi14, 1)}",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
              color = Ema21Cyan,
            )
            Text(
              text = "Support: ${CurrencyFormatter.formatPrice(diagnostic.supportPrice, diagnostic.quoteCurrency)}",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
              color = TextMuted,
            )
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
        ) {
          Text(
            text = "Impas (BEP): +${CurrencyFormatter.formatFeePercent(diagnostic.breakEvenGainPct)}%",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = AmberSignal,
            softWrap = true,
            modifier = Modifier.weight(1f),
          )
          Text(
            text = "Net TP: ${CurrencyFormatter.formatSignedMoney(diagnostic.expectedNetProfitValue, diagnostic.quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = BullishEmerald,
            softWrap = true,
            modifier = Modifier.weight(1f),
          )
        }
        Text(
          text = buildString {
            append("Sync jam server: ")
            append(
              if (diagnostic.lastClockSyncMillis > 0L) {
                CurrencyFormatter.formatWibTimestamp(diagnostic.lastClockSyncMillis)
              } else {
                "belum ada"
              },
            )
            append(" · Sync candle: ")
            append(
              if (diagnostic.lastCandleSyncMillis > 0L) {
                CurrencyFormatter.formatWibTimestamp(diagnostic.lastCandleSyncMillis)
              } else {
                "belum ada"
              },
            )
          },
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
          softWrap = true,
        )
      }
    }

    if (!isIndodaxSpotBuyLowActive) {
      OutlinedButton(
        onClick = onApplySpotBuyLowPreset,
        border = androidx.compose.foundation.BorderStroke(1.dp, BullishEmerald),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .testTag("apply_indodax_spot_preset_button"),
      ) {
        Text(
          text = "Gunakan Preset Indodax Spot: Beli Rendah · Jual Tinggi (Anti-Cutloss)",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = BullishEmerald, softWrap = true,
        )
      }
    }
  }
}

@Composable
fun SafetySummaryRow(label: String, value: String, valueColor: Color = TextPrimary) {
  Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
    Text(text = label, style = MaterialTheme.typography.bodySmall, color = TextMuted)
    RegisteredText(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
      color = valueColor,
    )
  }
}

@Composable
fun ProfitOnlyGuardControlCard(
  config: BotConfig,
  isBotRunning: Boolean,
  onToggleNoLossSell: (Boolean) -> Unit,
) {
  val enabled = config.isProfitOnlyGuardActive
  val spotLocked = config.isSpotNoLossLocked
  val bufferLabel = if (config.targetExchange == Exchange.INDODAX) "+0,30% di atas BEP (Taker + Pajak)" else "+0,25% di atas BEP (Maker/Taker)"
  var isExpanded by rememberSaveable(isBotRunning) { mutableStateOf(isBotRunning) }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(if (enabled) BullishEmeraldSoft.copy(alpha = 0.45f) else CardSurface)
      .border(1.dp, if (enabled) BullishEmerald.copy(alpha = 0.45f) else BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp)
      .testTag("profit_only_guard_card"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .clickable { isExpanded = !isExpanded }
          .padding(end = 8.dp)
          .testTag("profit_only_guard_expand_button"),
      ) {
        Icon(
          imageVector = Icons.Default.Shield,
          contentDescription = "Proteksi Profit-Only",
          tint = if (enabled) BullishEmerald else AmberSignal,
          modifier = Modifier.size(18.dp),
        )
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Proteksi Profit (NO_LOSS_SELL + Hold) · ${MultiExchangeCostGuard.profitFloorLabel()}" +
              if (spotLocked) " · Permanen di Spot" else "",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = if (enabled) BullishEmerald else TextPrimary,
          )
          Text(
            text = when {
              spotLocked -> "Permanen di Spot • Penjualan rugi dikunci (+0.80% net)"
              enabled -> "Aktif • Penjualan rugi dikunci"
              false -> "Stop-Loss standar (-${config.stopLossPercent}%)"
              else -> "NO_LOSS_SELL • tanpa stop-loss otomatis"
            },
            style = MaterialTheme.typography.labelSmall,
            color = if (enabled) BullishEmerald else AmberSignal,
          )
        }
        Icon(
          imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
          contentDescription = if (isExpanded) "Ciutkan detail Proteksi Profit" else "Buka detail Proteksi Profit",
          tint = TextSecondary,
        )
      }
      Switch(
        checked = enabled,
        onCheckedChange = onToggleNoLossSell,
        enabled = !spotLocked,
        colors = SwitchDefaults.colors(
          checkedThumbColor = ObsidianBg,
          checkedTrackColor = BullishEmerald,
        ),
        modifier = Modifier.testTag("no_loss_sell_switch"),
      )
    }

    AnimatedVisibility(visible = isExpanded) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = when {
            spotLocked ->
              "Permanen di Spot: NO_LOSS_SELL mengunci penjualan di bawah Net BEP +0.80%. Toggle tidak dapat mematikan proteksi ini."
            enabled ->
              "Aktif: Menahan penjualan di bawah Net BEP, memakai 4 tahap Smart Recovery (DCA -${config.dcaTriggerDropPct}%) dan Trailing TP ${config.trailingPullbackPercent}%."
            else ->
              "Spot: tanpa stop-loss otomatis (NO_LOSS_SELL) — rugi tidak dibatasi otomatis saat harga turun."
          },
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Buffer Keluar Min: $bufferLabel",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = if (enabled) BullishEmerald else TextMuted, softWrap = true,
            modifier = Modifier.weight(1f),
          )
          val modeBadgeColor = if (enabled) BullishEmerald else AmberSignal
          val modeBadgeBg = if (enabled) BullishEmeraldSoft else AmberSignalSoft
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(50))
              .background(modeBadgeBg)
              .padding(horizontal = 8.dp, vertical = 3.dp),
          ) {
            Text(
              text = when {
                spotLocked -> "Permanen di Spot"
                enabled -> "Anti-Rugi"
                false -> "Standar SL"
                else -> "NO_LOSS_SELL"
              },
              style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = modeBadgeColor,
              softWrap = true,
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Structural4hGatekeeperCard(
  structural: Structural4hSnapshot?,
  quoteCurrency: String,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp)
      .testTag("structural_4h_gatekeeper_card"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        Text(
          text = "Filter Struktur 4J & Alarm Breakout",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = if (structural != null) {
            "Close 4J berikutnya: ${structural.nextCloseWibLabel.ifBlank { "WIB" }} (${structural.countdownToWibCloseMin}m lagi)"
          } else {
            "Memantau level Support / Resistance & penutupan candle 4J (WIB)..."
          },
          style = MaterialTheme.typography.bodySmall,
          color = TextMuted,
        )
      }

      if (structural != null) {
        val badgeColor = when (structural.classification) {
          Structural4hClassification.VALID_BREAKOUT_BULL,
          Structural4hClassification.FALSE_BREAKDOWN_SPRING -> BullishEmerald
          Structural4hClassification.FALSE_BREAKOUT_TRAP,
          Structural4hClassification.VALID_BREAKOUT_BEAR -> BearishRose
          Structural4hClassification.NEUTRAL_RANGE -> AmberSignal
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(badgeColor.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag("structural_4h_badge"),
        ) {
          Text(
            text = structural.classification.labelId,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = badgeColor,
          )
        }
      }
    }

    if (structural != null) {
      if (structural.tier1Triggered && structural.tier1Message.isNotBlank()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(AmberSignalSoft)
            .border(1.dp, AmberSignal.copy(alpha = 0.7f), RoundedCornerShape(9.dp))
            .padding(horizontal = 9.dp, vertical = 7.dp)
            .testTag("tier1_intracandle_alarm_banner"),
          horizontalArrangement = Arrangement.spacedBy(7.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Default.WarningAmber,
            contentDescription = "Tier 1 Intracandle Pre-Alert",
            tint = AmberSignal,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = structural.tier1Message,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = AmberSignal,
          )
        }
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column {
          Text("Support S_4H", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          Text(
            text = if (structural.s4h > 0.0) CurrencyFormatter.formatPrice(structural.s4h, quoteCurrency) else "-",
            style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
            color = BullishEmerald,
          )
        }
        Column {
          Text("Resistance R_4H", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          Text(
            text = if (structural.r4h > 0.0) CurrencyFormatter.formatPrice(structural.r4h, quoteCurrency) else "-",
            style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
            color = BearishRose,
          )
        }
        Column(horizontalAlignment = Alignment.End) {
          Text("ATR 4H / RSI", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          Text(
            text = "${CurrencyFormatter.formatDecimal(structural.atr4hPct, 2)}% · ${CurrencyFormatter.formatDecimal(structural.rsi14_4h, 1)}",
            style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
        }
      }

      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        val gateColor = if (structural.entryPermitted) BullishEmerald else BearishRose
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(gateColor.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag("structural_4h_entry_gate_chip"),
        ) {
          Text(
            text = if (structural.entryPermitted) "Entry 4J Diizinkan" else "Entry 4J Ditahan",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = gateColor,
          )
        }

        if (structural.tier2ConfirmedEvent) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(50))
              .background(BullishEmeraldSoft)
              .padding(horizontal = 10.dp, vertical = 4.dp),
          ) {
            Text(
              text = "Terkonfirmasi",
              style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = BullishEmerald,
            )
          }
        }

        if (structural.exchange == Exchange.INDODAX || structural.crossExchangeVariancePct != null) {
          val anchorOk = structural.crossExchangeConfirmed
          val anchorColor = if (anchorOk) Ema21Cyan else BearishRose
          val varText = structural.crossExchangeVariancePct?.let {
            " (${CurrencyFormatter.formatDecimal(it, 2)}%)"
          }.orEmpty()
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(50))
              .background(anchorColor.copy(alpha = 0.14f))
              .padding(horizontal = 10.dp, vertical = 4.dp),
          ) {
            Text(
              text = if (anchorOk) "Harga Sinkron$varText" else "Anomali Harga Lokal$varText",
              style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = anchorColor,
            )
          }
        }
      }

      if (structural.entryBlockReason.isNotBlank()) {
        Text(
          text = structural.entryBlockReason,
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
      }
    }
  }
}

data class RadarSelectorEntry(
  val rank: Int,
  val symbol: String,
  val tierTag: AssetTierTag,
  val opportunity: AltcoinOpportunity?,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NoLossHealthCard(metrics: NoLossHealthMetrics?) {
  if (metrics == null) return
  val quote = metrics.quoteCurrency
  val ddColor = when {
    metrics.floatingDrawdownPct >= 5.0 -> BearishRose
    metrics.floatingDrawdownPct > 0.0 -> AmberSignal
    else -> BullishEmerald
  }
  fun duration(ms: Long): String {
    val h = ms / 3_600_000L
    val m = (ms % 3_600_000L) / 60_000L
    return if (h > 0) "${h}j ${m}m" else "${m}m"
  }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("no_loss_health_card"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = "Kesehatan NO_LOSS_SELL",
      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
      color = TextPrimary,
      softWrap = true,
    )
    Text(
      text = "Nilai bersih jika dijual sekarang (setelah fee & pajak)",
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted,
      softWrap = true,
    )
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      NoLossChip("Floating DD", "-${CurrencyFormatter.formatDecimal(metrics.floatingDrawdownPct, 2)}%", ddColor)
      NoLossChip("Floating PnL", CurrencyFormatter.formatSignedMoney(metrics.floatingPnl, quote), if (metrics.floatingPnl >= 0.0) BullishEmerald else BearishRose)
      NoLossChip("Avg Hold", metrics.avgHoldingMillis?.let { duration(it) } ?: "Belum ada data", TextSecondary)
      NoLossChip("Max Hold", duration(metrics.maxActiveHoldingMillis), if (metrics.isMaxHoldingWarning) AmberSignal else TextSecondary)
      NoLossChip("Cadangan SO", CurrencyFormatter.formatPrice(metrics.remainingSoReserve, quote), Ema21Cyan)
      NoLossChip(
        if (metrics.isCashSufficientForNextSo) "Siap SO" else "Kas Kurang",
        CurrencyFormatter.formatPrice(metrics.nextSoAmount, quote),
        if (metrics.isCashSufficientForNextSo) BullishEmerald else BearishRose,
      )
    }
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(5.dp)
        .clip(RoundedCornerShape(50))
        .background(BorderSubtle),
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth(metrics.trancheProgressFraction.toFloat())
          .height(5.dp)
          .clip(RoundedCornerShape(50))
          .background(Ema21Cyan),
      )
    }
    Text(
      text = "${metrics.trancheProgressLabel} · Cadangan SO: ${CurrencyFormatter.formatPrice(metrics.remainingSoReserve, quote)}",
      style = MonoTabularStyle.copy(fontSize = 11.sp),
      color = TextSecondary,
      softWrap = true,
    )
  }
}

@Composable
private fun NoLossChip(label: String, value: String, color: Color) {
  Column(
    modifier = Modifier
      .clip(RoundedCornerShape(8.dp))
      .background(ElevatedSurface)
      .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
      .padding(horizontal = 8.dp, vertical = 5.dp),
    verticalArrangement = Arrangement.spacedBy(1.dp),
  ) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = TextMuted, softWrap = true)
    Text(value, style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = color, softWrap = true)
  }
}

@Composable
fun RiskManagementDashboardCard(
  metrics: RiskDashboardMetrics,
  isBotRunning: Boolean,
) {
  var isExpanded by rememberSaveable(isBotRunning) { mutableStateOf(isBotRunning) }
  val ddColor = when {
    metrics.currentDrawdownPct >= 8.0 -> BearishRose
    metrics.currentDrawdownPct >= 3.0 -> AmberSignal
    else -> BullishEmerald
  }
  val sharpeColor = when {
    metrics.sharpeRatioEstimate >= 1.5 -> BullishEmerald
    metrics.sharpeRatioEstimate >= 0.5 -> Ema21Cyan
    else -> AmberSignal
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp)
      .testTag("risk_management_dashboard_card"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .clickable { isExpanded = !isExpanded }
        .testTag("risk_dashboard_expand_button"),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Security,
          contentDescription = "Dasbor Manajemen Risiko",
          tint = Ema21Cyan,
          modifier = Modifier.size(18.dp),
        )
        Column {
          Text(
            text = "Manajemen Risiko & Margin",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Drawdown -${CurrencyFormatter.formatDecimal(metrics.currentDrawdownPct, 2)}% · Sharpe ${CurrencyFormatter.formatDecimal(metrics.sharpeRatioEstimate, 2)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = TextMuted, softWrap = true,
          )
        }
      }

      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(BullishEmeraldSoft)
            .padding(horizontal = 9.dp, vertical = 3.dp),
        ) {
          Text(
            text = "Spot Only",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = BullishEmerald,
          )
        }
        Icon(
          imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
          contentDescription = if (isExpanded) "Ciutkan dasbor risiko" else "Buka dasbor risiko",
          tint = TextSecondary,
        )
      }
    }

    AnimatedVisibility(visible = isExpanded) {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
          StatMiniCard(
            label = "Drawdown Kini",
            value = "-${CurrencyFormatter.formatDecimal(metrics.currentDrawdownPct, 2)}%",
            subValue = "Max -${CurrencyFormatter.formatDecimal(metrics.maxDrawdownPct, 2)}%",
            valueColor = ddColor,
            modifier = Modifier.weight(1f),
          )
          StatMiniCard(
            label = "Sharpe Ratio",
            value = CurrencyFormatter.formatDecimal(metrics.sharpeRatioEstimate, 2),
            subValue = metrics.sharpeStatusLabel,
            valueColor = sharpeColor,
            modifier = Modifier.weight(1f),
          )
        }


      }
    }
  }
}
