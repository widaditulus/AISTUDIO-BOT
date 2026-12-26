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
import com.example.data.bot.CapitalSourceResolver
import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.ExternalTradeHistorySync
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.buildCapitalPlan
import com.example.data.bot.FullMarketScanSnapshot
import com.example.data.bot.FullMarketScreener
import com.example.data.bot.RiskGateResult
import com.example.data.bot.ScreenerSignalTag
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.ActiveSlotStatus
import com.example.model.usedCapitalForDisplay
import com.example.service.BackgroundServicePolicy
import com.example.model.AppSettings
import com.example.model.AssetTierTag
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotMarketMode
import com.example.model.BotSignalDiagnostic
import com.example.model.BotState
import com.example.model.ExternalTradeRecord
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
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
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
import com.example.ui.theme.QuantColors
import com.example.ui.theme.QuantDimens
import com.example.ui.theme.QuantRadius
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.quantCardShape
import com.example.util.BotCsvExporter
import com.example.util.BotExportFormat
import com.example.util.CurrencyFormatter
import kotlin.math.roundToInt
import com.example.util.PortfolioValuationCalculator
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.round
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import com.example.model.ClosedTradeRecord
import com.example.ui.components.LocalUiDensityMode
import com.example.ui.components.UiDensityMode

enum class BotSubTab(val label: String, val tagSuffix: String) {
  KONTROL("Kontrol", "beranda"),
  POSISI("Posisi", "strategi"),
  ANALISA("Laporan", "aktivitas"),
}

enum class BotDeepLinkTarget {
  POSITIONS,
  LOGS,
  RISK_SETTINGS,
  API,
}

data class BotDeepLinkRequest(
  val target: BotDeepLinkTarget,
  val requestId: Long = System.nanoTime(),
)

/** Restores old saved enum names after the WP-S6 rename (I-7). Enum name ANALISA intentionally preserved. */
val BotSubTabSaver: androidx.compose.runtime.saveable.Saver<BotSubTab, String> =
  androidx.compose.runtime.saveable.Saver(
    save = { it.name },
    restore = { raw ->
      when (raw) {
        "BERANDA" -> BotSubTab.KONTROL
        "STRATEGI" -> BotSubTab.POSISI
        "AKTIVITAS" -> BotSubTab.ANALISA
        else -> BotSubTab.entries.firstOrNull { it.name == raw } ?: BotSubTab.KONTROL
      }
    },
  )

@Composable
fun BotExchangeSelectorCard(
  selectedExchange: Exchange,
  isLiveMode: Boolean,
  onSelectExchange: (Exchange) -> Unit,
) {
  val accentColor = if (isLiveMode) BullishEmerald else Ema21Cyan
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = if (isLiveMode) "Bursa Eksekusi Akun Asli" else "Bursa Target Trading",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      Text(
        text = if (isLiveMode) {
          "Pilih exchange target (Indodax, Binance, atau HTX) untuk eksekusi akun asli."
        } else {
          "Otomatis menyesuaikan pasangan koin, biaya, modal, dan target profit sesuai bursa."
        },
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Exchange.entries.forEach { ex ->
        val selected = ex == selectedExchange
        Box(
          modifier = Modifier
            .weight(1f)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(12.dp))
            .background(
              if (selected) {
                if (isLiveMode) BullishEmeraldSoft else Ema21Cyan.copy(alpha = 0.16f)
              } else {
                ElevatedSurface
              },
            )
            .border(1.dp, if (selected) accentColor.copy(alpha = 0.7f) else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable { onSelectExchange(ex) }
            .padding(vertical = 9.dp, horizontal = 6.dp)
            .testTag("bot_quick_exchange_${ex.id}"),
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
              text = ex.displayName,
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
              color = if (selected) accentColor else TextSecondary,
              maxLines = 1,
            )
            Text(
              text = ex.quoteCurrency,
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
              color = if (selected) accentColor.copy(alpha = 0.9f) else TextMuted,
            )
          }
        }
      }
    }
  }
}

@Composable
fun KontrolActivePositionsCard(
  positions: List<OpenPosition>,
  targetExchange: Exchange,
  onOpenPositionsTab: () -> Unit,
  onSelectMonitorPair: (String) -> Unit,
) {
  val quote = targetExchange.quoteCurrency
  val totalFloatingValue = positions.sumOf {
    it.unrealizedNetPnlValue.takeIf { v -> v.isFinite() } ?: 0.0
  }
  val pnlColor = when {
    totalFloatingValue > 0.0 -> BullishEmerald
    totalFloatingValue < 0.0 -> BearishRose
    else -> TextSecondary
  }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, if (positions.isNotEmpty()) BullishEmerald.copy(alpha = 0.55f) else BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("kontrol_active_positions_card"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Posisi Aktif (${positions.size})",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = if (positions.isEmpty()) {
            "Belum ada posisi terbuka di ${targetExchange.displayName}."
          } else {
            "Floating Net: ${CurrencyFormatter.formatSignedMoney(totalFloatingValue, quote)}"
          },
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
          color = pnlColor,
        )
      }
      OutlinedButton(
        onClick = onOpenPositionsTab,
        border = androidx.compose.foundation.BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.65f)),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("kontrol_open_positions_tab_button"),
      ) {
        Text(
          text = if (positions.isEmpty()) "Buka Posisi" else "Kelola (${positions.size})",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
      }
    }

    if (positions.isNotEmpty()) {
      positions.take(3).forEach { pos ->
        val rowPnlColor = if (pos.unrealizedNetPnlPercent >= 0.0) BullishEmerald else BearishRose
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedSurface)
            .border(1.dp, rowPnlColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
            .clickable { onSelectMonitorPair(pos.pair) }
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("kontrol_active_position_${pos.id}"),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
              text = "${pos.pair} · T${pos.activeTranches}/${pos.maxTranches}",
              style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
              color = TextPrimary,
            )
            Text(
              text = "Entry ${CurrencyFormatter.formatPrice(pos.entryPrice, targetExchange.quoteCurrencyForPair(pos.pair))} · BEP ${CurrencyFormatter.formatPrice(pos.breakEvenPrice, targetExchange.quoteCurrencyForPair(pos.pair))}",
              style = MaterialTheme.typography.labelSmall,
              color = TextMuted,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Text(
            text = String.format(Locale.US, "%+.2f%%", pos.unrealizedNetPnlPercent),
            style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
            color = rowPnlColor,
          )
        }
      }
    }
  }
}

@Composable
fun KontrolCollapsibleSectionHeader(
  title: String,
  subtitle: String,
  isExpanded: Boolean,
  testTag: String,
  onToggle: () -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 48.dp)
      .clip(RoundedCornerShape(12.dp))
      .background(ElevatedSurface)
      .border(1.dp, if (isExpanded) Ema21Cyan.copy(alpha = 0.55f) else BorderSubtle, RoundedCornerShape(12.dp))
      .clickable(onClick = onToggle)
      .padding(horizontal = 12.dp, vertical = 10.dp)
      .testTag(testTag),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = title,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
      )
    }
    Icon(
      imageVector = if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
      contentDescription = if (isExpanded) "Tutup $title" else "Buka $title",
      tint = if (isExpanded) Ema21Cyan else TextSecondary,
      modifier = Modifier.size(22.dp),
    )
  }
}

@Composable
fun VirtualWalletsCard(
  wallets: VirtualWallets,
  targetExchange: Exchange,
  activeQuote: String,
  reservedQuote: Double = 0.0,
  onOpenWalletModal: () -> Unit,
) {
  val activeBalance = (wallets.availableFor(activeQuote) - reservedQuote).coerceAtLeast(0.0)
  val isBalanceEmpty = activeBalance <= 0.0
  val isUsdtActive = !activeQuote.equals("IDR", ignoreCase = true)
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
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Default.AccountBalanceWallet,
          contentDescription = "Saldo Virtual",
          tint = AmberSignal,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Saldo Virtual (${targetExchange.displayName})",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
      }

      OutlinedButton(
        onClick = onOpenWalletModal,
        border = androidx.compose.foundation.BorderStroke(1.dp, AmberSignal.copy(alpha = 0.7f)),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("manage_wallet_button"),
      ) {
        Text(
          text = if (isBalanceEmpty) "Isi Saldo" else "Kelola Saldo",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = AmberSignal,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(
        modifier = Modifier
          .weight(1f)
          .clip(RoundedCornerShape(12.dp))
          .background(ElevatedSurface)
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = if (isUsdtActive) "Dompet USDT (Aktif)" else "Dompet USDT (Binance/HTX)",
          style = MaterialTheme.typography.labelMedium,
          color = if (isUsdtActive) BullishEmerald else TextMuted, softWrap = true,
        )
        Text(
          text = CurrencyFormatter.formatUsd(wallets.usdtAvailable),
          style = MonoTabularStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
          color = if (wallets.usdtAvailable > 0.0) BullishEmerald else TextMuted,
          softWrap = true,
        )
      }

      Column(
        modifier = Modifier
          .weight(1f)
          .clip(RoundedCornerShape(12.dp))
          .background(ElevatedSurface)
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = if (!isUsdtActive) "Dompet IDR (Aktif)" else "Dompet IDR (Indodax)",
          style = MaterialTheme.typography.labelMedium,
          color = if (!isUsdtActive) Ema21Cyan else TextMuted,
          softWrap = true,
        )
        Text(
          text = CurrencyFormatter.formatIdr(wallets.idrAvailable),
          style = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
          color = if (wallets.idrAvailable > 0.0) Ema21Cyan else TextMuted,
          softWrap = true,
        )
      }
    }

    if (isBalanceEmpty) {
      Text(
        text = "Saldo virtual $activeQuote untuk ${targetExchange.displayName} masih 0. Ketuk Isi Saldo untuk memulai simulasi.",
        style = MaterialTheme.typography.labelSmall,
        color = AmberSignal,
      )
    }
  }
}

@Composable
fun StickyBotActionBar(
  isBotRunning: Boolean,
  isLiveMode: Boolean,
  isInternetConnected: Boolean,
  isLiveApiVerified: Boolean,
  isPaperStartBlocked: Boolean,
  pairCount: Int,
  strategyLabel: String,
  onRequestToggleBot: () -> Unit,
) {
  val statusColor = when {
    !isBotRunning -> BearishRose
    !isInternetConnected || (isLiveMode && !isLiveApiVerified) -> AmberSignal
    else -> BullishEmerald
  }
  val pulseAlpha = if (isBotRunning) {
    val infiniteTransition = rememberInfiniteTransition(label = "bot_pulse")
    val animated by infiniteTransition.animateFloat(
      initialValue = 1f,
      targetValue = 0.28f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 800),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "pulse_alpha",
    )
    animated
  } else {
    1f
  }
  val statusLabel = when {
    !isBotRunning -> "Bot Jeda"
    !isInternetConnected -> "Menunggu Internet"
    isLiveMode && !isLiveApiVerified -> "Verifikasi API"
    else -> "Berjalan (latar belakang)"
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(11.dp))
      .background(CardSurface)
      .border(1.dp, if (isBotRunning) statusColor.copy(alpha = 0.7f) else BorderSubtle, RoundedCornerShape(11.dp))
      .padding(horizontal = 10.dp, vertical = 6.dp)
      .testTag("sticky_bot_action_bar"),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      modifier = Modifier.weight(1f).padding(end = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Box(
        modifier = Modifier
          .size(10.dp)
          .alpha(pulseAlpha)
          .clip(CircleShape)
          .background(statusColor),
      )
      Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(
          text = "$statusLabel • ${if (isLiveMode) "Akun Asli" else "Simulasi"}",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = statusColor,
          softWrap = true,
        )
        Text(
          text = "$pairCount Pair • $strategyLabel",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
          softWrap = true,
        )
      }
    }

    Button(
      onClick = onRequestToggleBot,
      enabled = isBotRunning || !isPaperStartBlocked,
      colors = ButtonDefaults.buttonColors(
        containerColor = if (isBotRunning) BearishRose else BullishEmerald,
        contentColor = if (isBotRunning) TextPrimary else ObsidianBg,
        disabledContainerColor = BorderHighlight,
        disabledContentColor = TextMuted,
      ),
      contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
      shape = RoundedCornerShape(12.dp),
      modifier = Modifier
        .heightIn(min = 48.dp)
        .testTag("master_bot_toggle_button"),
    ) {
      Icon(
        imageVector = if (isBotRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
        contentDescription = if (isBotRunning) "Hentikan Bot" else "Aktifkan Bot",
        modifier = Modifier.size(18.dp),
      )
      Spacer(modifier = Modifier.width(6.dp))
      Text(
        text = if (isBotRunning) "Hentikan Bot" else "Aktifkan Bot",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        maxLines = 1,
      )
    }
  }
}

@Composable
fun BotSubTabSegmentedBar(
  selectedTab: BotSubTab,
  openPositionsCount: Int,
  logsCount: Int,
  onSelectTab: (BotSubTab) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    BotSubTab.entries.forEach { tab ->
      val selected = tab == selectedTab
      val badgeSuffix = when (tab) {
        BotSubTab.KONTROL -> if (openPositionsCount > 0) " ($openPositionsCount)" else ""
        BotSubTab.ANALISA -> if (logsCount > 0) " ($logsCount)" else ""
        else -> ""
      }
      Box(
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .clip(RoundedCornerShape(10.dp))
          .background(if (selected) Ema21Cyan.copy(alpha = 0.16f) else Color.Transparent)
          .clickable { onSelectTab(tab) }
          .padding(horizontal = 6.dp, vertical = 6.dp)
          .testTag("bot_subtab_${tab.tagSuffix}"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = tab.label + badgeSuffix,
          style = MaterialTheme.typography.labelMedium.copy(
            fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
          ),
          color = if (selected) Ema21Cyan else TextSecondary,
          softWrap = true,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BotMasterControlCard(
  botState: BotState,
  runningPairs: List<String>,
  autoLockedPair: String?,
  openPositionPairs: Set<String>,
  pendingFvgPairs: Set<String>,
  monitoredPair: String,
  autoUniverseCount: Int,
  ammoAssessment: CapitalAmmoAssessment,
  isInternetConnected: Boolean,
  isLiveApiVerified: Boolean,
  showBearishRegimeAlert: Boolean,
  activeSymbol: String,
  onSelectMonitorPair: (String) -> Unit,
  onSetSelectionMode: (Boolean) -> Unit,
  onRemovePair: (String) -> Unit,
  onResetPairs: () -> Unit,
  onOpenAssetSelectorSheet: () -> Unit,
  onAutoAllocateCapital: () -> Unit,
  onSwitchToBearishDefensive: () -> Unit,
  onReconcilePendingOrders: () -> Unit = {},
  onRequestManualResolvePendingOrder: (PendingOrder) -> Unit = {},
  detectedExternalTrades: List<ExternalTradeRecord> = emptyList(),
  onAdoptExternalTrade: (ExternalTradeRecord) -> Unit = {},
  onIgnoreExternalTrade: (ExternalTradeRecord) -> Unit = {},
) {
  val isLiveMode = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
  val cfg = botState.config
  val isAutoMode = cfg.autoAltcoinMode
  val maxPairCap = 7
  val selectedManualPairs = remember(cfg.activePairs) { cfg.activePairs.toList() }
  val displayedChips = remember(
    isAutoMode,
    selectedManualPairs,
    runningPairs,
    autoLockedPair,
    openPositionPairs,
    pendingFvgPairs,
  ) {
    if (isAutoMode) {
      (listOfNotNull(autoLockedPair) + openPositionPairs + pendingFvgPairs).distinct()
    } else {
      (selectedManualPairs + openPositionPairs + pendingFvgPairs).distinct()
    }
  }
  val pulseAlpha = if (botState.isRunning) {
    val infiniteTransition = rememberInfiniteTransition(label = "bot_pulse")
    val animated by infiniteTransition.animateFloat(
      initialValue = 1f,
      targetValue = 0.25f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 800),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "pulse_alpha",
    )
    animated
  } else {
    1f
  }

  val statusColor = when {
    !botState.isRunning -> BearishRose
    !isInternetConnected || (isLiveMode && !isLiveApiVerified) -> AmberSignal
    else -> BullishEmerald
  }
  val statusTitle = when {
    !botState.isRunning -> "Bot Dijeda"
    !isInternetConnected -> "Bot Aktif · Menunggu Internet"
    isLiveMode && !isLiveApiVerified -> "Bot Aktif · Verifikasi API"
    else -> "Bot Aktif · Latar Belakang"
  }
  val runtimeSubtitle = when {
    !botState.isRunning -> "${cfg.strategy.shortNumberLabel}: ${cfg.strategy.titleId}"
    !isInternetConnected -> "Koneksi terputus — bot tetap siap dan lanjut otomatis saat internet kembali."
    else -> "Memantau di latar belakang; Android 15+ dapat menghentikan layanan dataSync."
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, if (botState.isRunning) statusColor.copy(alpha = 0.55f) else BorderSubtle, RoundedCornerShape(16.dp))
      .padding(14.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        modifier = Modifier.weight(1f).padding(end = 6.dp),
      ) {
        Box(
          modifier = Modifier
            .size(10.dp)
            .alpha(pulseAlpha)
            .clip(CircleShape)
            .background(statusColor),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = statusTitle,
            style = MaterialTheme.typography.titleMedium,
            color = statusColor,
          )
          Text(
            text = runtimeSubtitle,
            style = MaterialTheme.typography.labelSmall,
            color = if (botState.isRunning && !isInternetConnected) AmberSignal else TextSecondary,
            softWrap = true,
          )
          if (botState.isRunning) {
            Text(
              text = BackgroundServicePolicy.DATA_SYNC_WARNING,
              style = MaterialTheme.typography.labelSmall,
              color = AmberSignal,
              softWrap = true,
            )
          }
        }
      }

      Row(
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (cfg.isProfitOnlyGuardActive) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(50))
              .background(BullishEmeraldSoft)
              .padding(horizontal = 8.dp, vertical = 4.dp),
          ) {
            Text(
              text = "Anti-Rugi",
              style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = BullishEmerald,
            )
          }
        }
        val isLive = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (isLive) BullishEmeraldSoft else AmberSignalSoft)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
          Text(
            text = if (isLive) "Akun Asli" else "Simulasi",
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (isLive) BullishEmerald else AmberSignal,
          )
        }
      }
    }

    if (isLiveMode) {
      OutlinedButton(
        onClick = onReconcilePendingOrders,
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .testTag("reconcile_pending_orders_button"),
      ) {
        Text(
          text = "Rekonsiliasi Order Pending",
          softWrap = true,
        )
      }

      val activePendings = botState.pendingOrders.filter { it.isActive }
      if (activePendings.isNotEmpty()) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(AmberSignalSoft)
            .border(1.dp, AmberSignal.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(10.dp)
            .testTag("active_pending_orders_section"),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "Order Tertunda Aktif (${activePendings.size})",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = AmberSignal,
            softWrap = true,
          )
          activePendings.forEach { pending ->
            val quote = pending.exchange.quoteCurrencyForPair(pending.pair)
            val statusColor = when (pending.status) {
              PendingOrderStatus.RECONCILE_FAILED -> BearishRose
              PendingOrderStatus.UNCERTAIN, PendingOrderStatus.SUBMITTING -> AmberSignal
              else -> Ema21Cyan
            }
            val amountLabel = buildString {
              if (pending.sentQuoteAmount > 0.0) {
                append(CurrencyFormatter.formatPrice(pending.sentQuoteAmount, quote))
              }
              if (pending.sentCoinQty > 0.0) {
                if (isNotEmpty()) append(" · ")
                append("${CurrencyFormatter.formatCoinQty(pending.sentCoinQty)} koin")
              }
            }
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(CardSurface)
                .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
                .padding(8.dp)
                .testTag("pending_order_item_${pending.clientOrderId}"),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "${pending.pair} · ${pending.side} (${pending.exchange.displayName})",
                  style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                  color = TextPrimary,
                  modifier = Modifier.weight(1f).padding(end = 6.dp),
                  softWrap = true,
                )
                Box(
                  modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(statusColor.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                  Text(
                    text = pending.status.name,
                    style = MonoTabularStyle.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    color = statusColor,
                    maxLines = 1,
                    softWrap = false,
                  )
                }
              }
              Text(
                text = "ID: ${pending.clientOrderId}" + if (amountLabel.isNotBlank()) " · $amountLabel" else "",
                style = MonoTabularStyle.copy(fontSize = 11.sp),
                color = TextSecondary,
                softWrap = true,
              )
              if (pending.lastMessage.isNotBlank()) {
                Text(
                  text = pending.lastMessage,
                  style = MaterialTheme.typography.bodySmall,
                  color = TextSecondary,
                  softWrap = true,
                )
              }
              OutlinedButton(
                onClick = { onRequestManualResolvePendingOrder(pending) },
                modifier = Modifier
                  .fillMaxWidth()
                  .heightIn(min = 48.dp)
                  .testTag("resolve_pending_order_button_${pending.clientOrderId}"),
              ) {
                Text(
                  text = "Selesaikan Manual",
                  color = AmberSignal,
                  fontWeight = FontWeight.Bold,
                  softWrap = true,
                )
              }
            }
          }
        }
      }
    }

    ExternalTradeDetectionBanner(
      trades = detectedExternalTrades,
      openPositions = botState.openPositions,
      onAdoptExternalTrade = onAdoptExternalTrade,
      onIgnoreExternalTrade = onIgnoreExternalTrade,
    )

    if (botState.pendingOrdersCorrupt) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(BearishRoseSoft)
          .border(1.dp, BearishRose.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
          .padding(10.dp)
          .testTag("pending_orders_corrupt_banner"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Text(
          text = "PENDING ORDER CORRUPT · ORDER LIVE DIBLOKIR",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = BearishRose,
          softWrap = true,
        )
        Text(
          text = "Data pending order rusak atau berisi exchange/pair tak dikenal. Order live baru diblokir sampai dipulihkan. Jangan hapus data manual tanpa rekonsiliasi bursa.",
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
          softWrap = true,
        )
      }
    }

    if (botState.isRunning) {
      val summaryQuote = ammoAssessment.quoteCurrency
      val modePositions = botState.openPositions.filter {
        it.exchange == cfg.targetExchange && it.isLiveOrder == isLiveMode
      }
      val activeUsedTotal = modePositions.sumOf {
        it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0
      }
      val activeSlots = if (isAutoMode) 1 else cfg.activePairs.size.coerceIn(1, 7)
      val plan = buildCapitalPlan(
        freeCash = ammoAssessment.availableBalance,
        activeUsedCapital = activeUsedTotal,
        allocationPct = cfg.capitalAllocationPct,
        activeSlots = activeSlots,
        quoteCurrency = summaryQuote,
      )
      val remainingSoGlobal = plan.perSlotBudget
        .multiply(BigDecimal.valueOf(modePositions.size.toLong()))
        .subtract(BigDecimal.valueOf(activeUsedTotal), MathContext.DECIMAL128)
        .max(BigDecimal.ZERO)
      val totalRemainingEntries = modePositions.sumOf { (4 - it.activeTranches).coerceAtLeast(0) }
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Text(
          text = "Dana Terpakai: ${CurrencyFormatter.formatPrice(activeUsedTotal, summaryQuote)}",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
          color = Ema21Cyan,
          softWrap = true,
        )
        Text(
          text = "Sisa Peluru SO Global: ${CurrencyFormatter.formatPrice(remainingSoGlobal.toDouble(), summaryQuote)}",
          style = MonoTabularStyle.copy(fontSize = 11.sp),
          color = TextSecondary,
          softWrap = true,
        )
        Text(
          text = "Total Sisa Entry: ${totalRemainingEntries}x · Status Slot/SO: ${modePositions.size}/${activeSlots} Slot · Peluru SO Siaga",
          style = MonoTabularStyle.copy(fontSize = 11.sp),
          color = TextSecondary,
          softWrap = true,
        )
        Text(
          text = "Kas Cadangan Luar Bot: ${CurrencyFormatter.formatPrice(plan.reserveCash.toDouble(), summaryQuote)}",
          style = MonoTabularStyle.copy(fontSize = 11.sp),
          color = AmberSignal,
          softWrap = true,
        )
      }
    }

    // Hybrid Checklist Asset Selector Overview Panel
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .padding(12.dp)
        .testTag("bot_active_pairs_overview"),
      verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
            text = "Pair Aset Kripto Dijalankan Bot",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = buildString {
              append("${cfg.targetExchange.displayName} • ${cfg.strategy.shortNumberLabel}")
              if (isAutoMode) {
                append(if (autoUniverseCount > 0) " • Scan $autoUniverseCount Altcoin" else " • Auto-Radar Top 7")
              }
            },
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            softWrap = true,
          )
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Ema21Cyan.copy(alpha = 0.14f))
            .padding(horizontal = 9.dp, vertical = 4.dp)
            .testTag("bot_total_pairs_badge"),
        ) {
          Text(
            text = if (isAutoMode) {
              "Auto • 1 Slot"
            } else {
              "${selectedManualPairs.size} / $maxPairCap Pair"
            },
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
            maxLines = 1,
          )
        }
      }

      // Segmented Mode Pill: Checklist Manual vs Auto-Radar Top 7
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(CardSurface)
          .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Box(
          modifier = Modifier
            .weight(1f)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(7.dp))
            .background(if (!isAutoMode) Ema21Cyan.copy(alpha = 0.2f) else Color.Transparent)
            .border(
              width = 1.dp,
              color = if (!isAutoMode) Ema21Cyan else Color.Transparent,
              shape = RoundedCornerShape(7.dp),
            )
            .clickable { onSetSelectionMode(false) }
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .testTag("bot_mode_manual_pill"),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "Checklist Manual",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = if (!isAutoMode) Ema21Cyan else TextSecondary,
            softWrap = true,
          )
        }
        Box(
          modifier = Modifier
            .weight(1f)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(7.dp))
            .background(if (isAutoMode) BullishEmeraldSoft else Color.Transparent)
            .border(
              width = 1.dp,
              color = if (isAutoMode) BullishEmerald else Color.Transparent,
              shape = RoundedCornerShape(7.dp),
            )
            .clickable { onSetSelectionMode(true) }
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .testTag("bot_mode_auto_pill"),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = "Auto-Radar Top 7",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = if (isAutoMode) BullishEmerald else TextSecondary,
            softWrap = true,
          )
        }
      }

      if (displayedChips.isEmpty()) {
        Text(
          text = if (isAutoMode) {
            "Auto-Radar siap memindai peluang #1 terbaik di ${cfg.targetExchange.displayName}."
          } else {
            "Belum ada pair terpilih. Ketuk + Semua Aset untuk memilih minimal 1 aset kripto."
          },
          style = MaterialTheme.typography.bodySmall,
          color = if (isAutoMode) TextSecondary else AmberSignal,
        )
      } else {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          displayedChips.forEach { pair ->
            val isOpenPos = pair in openPositionPairs
            val isAuto = autoLockedPair != null && autoLockedPair.equals(pair, ignoreCase = true)
            val isFvg = pair in pendingFvgPairs
            val isMonitored = monitoredPair.equals(pair, ignoreCase = true)
            val canRemoveChip = !botState.isRunning && !isAutoMode && (pair in cfg.activePairs)
            val chipAccent = when {
              isOpenPos -> BullishEmerald
              isAuto -> Ema21Cyan
              isFvg -> AmberSignal
              isMonitored -> Ema21Cyan
              else -> TextSecondary
            }
            val roleTag = buildList {
              if (isAuto) add("Auto #1")
              if (isOpenPos) add("Aktif")
              if (isFvg) add("FVG")
            }.joinToString("·")

            Row(
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(8.dp))
                .background(
                  when {
                    isOpenPos -> BullishEmeraldSoft
                    isMonitored -> Ema21Cyan.copy(alpha = 0.18f)
                    else -> CardSurface
                  },
                )
                .border(
                  width = if (isMonitored || isOpenPos) 1.2.dp else 1.dp,
                  color = if (isMonitored || isOpenPos || isAuto) chipAccent.copy(alpha = 0.8f) else BorderSubtle,
                  shape = RoundedCornerShape(8.dp),
                )
                .clickable { onSelectMonitorPair(pair) }
                .padding(start = 9.dp, end = if (canRemoveChip) 2.dp else 9.dp, top = 2.dp, bottom = 2.dp)
                .testTag("bot_running_pair_chip_$pair"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Text(
                text = pair,
                style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                color = if (isOpenPos) BullishEmerald else if (isMonitored || isAuto) Ema21Cyan else TextPrimary,
                softWrap = true,
              )
              if (roleTag.isNotEmpty()) {
                Text(
                  text = roleTag,
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = chipAccent,
                  softWrap = true,
                )
              }
              if (canRemoveChip) {
                IconButton(
                  onClick = { onRemovePair(pair) },
                  modifier = Modifier.testTag("bot_remove_pair_$pair"),
                ) {
                  Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Hapus $pair",
                    tint = TextMuted,
                    modifier = Modifier.size(16.dp),
                  )
                }
              }
            }
          }
        }
      }

      if (!botState.isRunning && !isAutoMode) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedButton(
            onClick = onOpenAssetSelectorSheet,
            shape = RoundedCornerShape(9.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.75f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
            modifier = Modifier
              .weight(1f)
              .heightIn(min = 48.dp)
              .testTag("bot_open_asset_selector_button"),
          ) {
            Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(17.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = "+ Semua Aset",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
              maxLines = 1,
            )
          }

          if (selectedManualPairs.isNotEmpty()) {
            TextButton(
              onClick = onResetPairs,
              modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag("bot_reset_pairs_button"),
            ) {
              Icon(
                imageVector = Icons.Default.RestartAlt,
                contentDescription = "Reset pair terpilih",
                tint = BearishRose,
                modifier = Modifier.size(17.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text(
                text = "Reset",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = BearishRose,
              )
            }
          }
        }
      }

      if (!botState.isRunning) {
        val readyPairCount = if (isAutoMode) 1 else selectedManualPairs.size
        val estimateSlots = when {
          isAutoMode -> 1
          isLiveMode -> CapitalSourceResolver
            .remainingEntrySlots(openPositionPairs.size, cfg.maxOpenPositions)
            .coerceAtLeast(1)
          else -> CapitalSplitMath.resolveSlotCount(
            activePairs = selectedManualPairs,
            openPairs = openPositionPairs,
            pendingPairs = pendingFvgPairs,
            maxSlots = cfg.maxOpenPositions,
          )
        }
        val estimateQuote = ammoAssessment.quoteCurrency
        val estimateScale = CapitalSplitMath.quoteScale(estimateQuote)
        val estimateActiveUsed = botState.openPositions
          .filter { it.exchange == cfg.targetExchange && it.isLiveOrder == isLiveMode }
          .sumOf { it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0 }
        val perSlotEstimate = buildCapitalPlan(
          freeCash = ammoAssessment.availableBalance,
          activeUsedCapital = estimateActiveUsed,
          allocationPct = cfg.capitalAllocationPct,
          activeSlots = estimateSlots,
          quoteCurrency = estimateQuote,
        ).perSlotBudget
        val estimatedCapital = perSlotEstimate
          .multiply(BigDecimal.valueOf(estimateSlots.toLong()))
          .setScale(estimateScale, RoundingMode.HALF_UP)
          .toDouble()
        Text(
          text = "Siap Jalan: $readyPairCount Pair Terpilih · Estimasi Modal ${CurrencyFormatter.formatPrice(estimatedCapital, estimateQuote)} ($estimateSlots slot · ${cfg.capitalAllocationPct.coerceIn(40, 90)}% · ${CurrencyFormatter.formatPrice(perSlotEstimate.toDouble(), estimateQuote)}/slot)",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
          color = TextSecondary,
          modifier = Modifier.testTag("bot_idle_summary_line"),
        )
      }
    }

    // CapitalAmmoGuard Warning Banner + Auto-Split 90% Action
    if (!ammoAssessment.isSafeToStart) {
      val isSevereError = ammoAssessment.isZeroSelection || ammoAssessment.isBalanceEmpty || !ammoAssessment.isPerSlotAboveMinimum
      val bannerColor = if (isSevereError) BearishRose else AmberSignal
      val bannerBg = if (isSevereError) BearishRoseSoft else AmberSignalSoft
      val warningText = when {
        ammoAssessment.isZeroSelection ->
          "Belum ada aset kripto terpilih. Ketuk + Semua Aset dan pilih minimal 1 pair."
        ammoAssessment.isBalanceEmpty ->
          "Saldo virtual ${ammoAssessment.quoteCurrency} masih 0. Isi saldo sebelum mengaktifkan bot."
        !ammoAssessment.isPerSlotAboveMinimum ->
          "Modal per slot (${CurrencyFormatter.formatPrice(ammoAssessment.capitalPerSlot, ammoAssessment.quoteCurrency)}) di bawah minimal ${ammoAssessment.exchange.displayName} (${CurrencyFormatter.formatPrice(ammoAssessment.minimumOrderNotional, ammoAssessment.quoteCurrency)})."
        ammoAssessment.isOverSelected ->
          "Saldo ${ammoAssessment.quoteCurrency} (dengan buffer 10% = ${CurrencyFormatter.formatPrice(ammoAssessment.deployableBudget, ammoAssessment.quoteCurrency)}) hanya cukup ${ammoAssessment.maxSafeSlots} slot @ ${CurrencyFormatter.formatPrice(ammoAssessment.capitalPerSlot, ammoAssessment.quoteCurrency)}/slot (lebih ${ammoAssessment.shortfallSlots} slot)."
        else ->
          "Jumlah pilihan (${ammoAssessment.selectedCount}) melebihi batas Maks Slot (${ammoAssessment.maxSlotsConfigured})."
      }
      val splitScale = if (ammoAssessment.quoteCurrency.equals("IDR", ignoreCase = true)) 0 else 2
      val canSuggestSplit = !ammoAssessment.isZeroSelection &&
        !ammoAssessment.isBalanceEmpty &&
        ammoAssessment.selectedCount > 0 &&
        ammoAssessment.deployableBudget > 0.0 &&
        ammoAssessment.suggestedCapitalPerSlot >= ammoAssessment.minimumOrderNotional
      val flooredSuggested = if (canSuggestSplit) {
        BigDecimal.valueOf(ammoAssessment.deployableBudget)
          .divide(BigDecimal.valueOf(ammoAssessment.selectedCount.toLong()), splitScale, RoundingMode.FLOOR)
          .toDouble()
      } else {
        0.0
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(bannerBg)
          .border(1.dp, bannerColor.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
          .padding(10.dp)
          .testTag("capital_ammo_warning_banner"),
        verticalArrangement = Arrangement.spacedBy(7.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
          Icon(
            imageVector = Icons.Default.WarningAmber,
            contentDescription = "Peringatan Kecukupan Saldo",
            tint = bannerColor,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = warningText,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = TextPrimary,
            modifier = Modifier.weight(1f),
          )
        }
        if (canSuggestSplit && flooredSuggested >= ammoAssessment.minimumOrderNotional && !botState.isRunning) {
          OutlinedButton(
            onClick = onAutoAllocateCapital,
            shape = RoundedCornerShape(9.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, bannerColor),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = bannerColor),
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .testTag("bot_auto_allocate_capital_button"),
          ) {
            Text(
              text = "Bagi Rata Modal (90% Saldo) → ${CurrencyFormatter.formatPrice(flooredSuggested, ammoAssessment.quoteCurrency)} / slot",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
              softWrap = true,
            )
          }
        }
      }
    }

    if (showBearishRegimeAlert) {
      SmartMarketRegimeAlertBanner(
        activeSymbol = activeSymbol,
        currentStrategy = cfg.strategy,
        onSwitchToStrategy4 = onSwitchToBearishDefensive,
      )
    }
  }
}

@Composable
fun BottomFishingQuickLaunchCard(
  isBotRunning: Boolean,
  isNoTradeActive: Boolean,
  activePair: String,
  onOpenBottomFishingCalculator: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(CardSurface)
      .border(1.dp, Ema21Cyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = Icons.Default.Calculate,
        contentDescription = "Kalkulator Bottom-Fishing",
        tint = Ema21Cyan,
        modifier = Modifier.size(18.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "Kalkulator Bottom-Fishing (Siaga Manual)",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = when {
            !isBotRunning && isNoTradeActive ->
              "Bot off & $activePair di NO-TRADE ZONE. Hitung support krusial, proyeksi jatuh ekstrem, & 3 tangga Limit beli bawah yang aman."
            !isBotRunning ->
              "Bot sedang non-aktif. Cek support krusial & rencana akumulasi bertahap ($activePair) sebelum harga memantul."
            else ->
              "$activePair terdeteksi NO-TRADE ZONE. Gunakan kalkulator Bottom-Fishing untuk merencanakan antrean Limit manual."
          },
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
      }
    }

    OutlinedButton(
      onClick = onOpenBottomFishingCalculator,
      shape = RoundedCornerShape(10.dp),
      colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("bot_open_bottom_fishing_calc_button"),
    ) {
      Icon(
        imageVector = Icons.Default.Calculate,
        contentDescription = null,
        modifier = Modifier.size(17.dp),
      )
      Spacer(modifier = Modifier.width(6.dp))
      Text(
        text = "Buka Kalkulator Bottom-Fishing ($activePair)",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        softWrap = true,
      )
    }
  }
}

@Composable
fun PortfolioMiniStatsRow(
  stats: PortfolioStats,
  targetExchange: Exchange,
  quoteCurrency: String,
  activePositionsCount: Int,
) {
  val quote = quoteCurrency
  val netPnl = if (quote == "IDR") stats.realizedNetPnlIdr else stats.realizedNetPnlUsdt
  val feesPaid = if (quote == "IDR") stats.totalFeesTaxesIdr else stats.totalFeesTaxesUsdt
  val pnlColor = if (netPnl >= 0.0) BullishEmerald else BearishRose

  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    StatMiniCard(
      label = "Net PnL ($quote)",
      value = CurrencyFormatter.formatSignedMoney(netPnl, quote),
      subValue = "${stats.totalTradesClosed} Trade",
      valueColor = pnlColor,
      modifier = Modifier.weight(1.1f),
    )
    StatMiniCard(
      label = "Total Fee/Pajak",
      value = CurrencyFormatter.formatPrice(feesPaid, quote),
      subValue = targetExchange.displayName,
      valueColor = AmberSignal,
      modifier = Modifier.weight(1.05f),
    )
    StatMiniCard(
      label = "Win Rate",
      value = "${CurrencyFormatter.formatDecimal(stats.winRatePercent, 1)}%",
      subValue = "$activePositionsCount Posisi",
      valueColor = Ema21Cyan,
      modifier = Modifier.weight(0.85f),
    )
  }
}

@Composable
fun StatMiniCard(
  label: String,
  value: String,
  subValue: String,
  valueColor: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(11.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium,
      color = TextMuted,
      softWrap = true,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
      color = valueColor,
      softWrap = true,
    )
    Text(
      text = subValue,
      style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
      color = TextSecondary,
      softWrap = true,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StickyBotMarketHeader(
  targetExchange: Exchange,
  pair: String,
  runningPairCount: Int,
  autoAltcoinMode: Boolean,
  isBotRunning: Boolean,
  isInternetConnected: Boolean,
  analysis: MarketAnalysisState?,
  fallbackPrice: Double,
  fallbackChange24h: Double?,
) {
  val quote = analysis?.quoteCurrency ?: targetExchange.quoteCurrencyForPair(pair)
  val livePrice = analysis?.price?.takeIf { it.isFinite() && it > 0.0 } ?: fallbackPrice
  // Prefer the live ticker map (same source as the terminal's "24j" label); the
  // analysis snapshot can lag and used to show a different 24h percentage.
  val changePct = fallbackChange24h?.takeIf { it.isFinite() } ?: analysis?.change24h
  val regime = analysis?.marketRegime
  val regimeColor = when (regime) {
    MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH -> BullishEmerald
    MarketRegime.SIDEWAYS_RANGING, null -> AmberSignal
    MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND -> BearishRose
  }
  val regimeBg = when (regime) {
    MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH -> BullishEmeraldSoft
    MarketRegime.SIDEWAYS_RANGING, null -> AmberSignalSoft
    MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND -> BearishRoseSoft
  }
  val botBadgeColor = when {
    !isInternetConnected -> BearishRose
    isBotRunning -> BullishEmerald
    else -> AmberSignal
  }
  val botBadgeText = when {
    !isInternetConnected -> "Offline"
    isBotRunning -> "Aktif"
    else -> "Jeda"
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .background(ObsidianBg.copy(alpha = 0.96f))
      .padding(bottom = 4.dp)
      .clip(RoundedCornerShape(14.dp))
      .background(ElevatedSurface)
      .padding(horizontal = 12.dp, vertical = 6.dp)
      .testTag("sticky_bot_header_bar"),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Text(
      text = "${targetExchange.displayName} · $pair · $runningPairCount Pair${if (autoAltcoinMode) " (Auto)" else ""}",
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
      color = TextMuted,
      softWrap = true,
    )
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      Text(
        text = if (livePrice > 0.0) {
          CurrencyFormatter.formatPrice(livePrice, quote)
        } else {
          "Mengambil harga..."
        },
        style = MonoTabularStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
        softWrap = true,
      )
      if (changePct != null && changePct.isFinite()) {
        val up = changePct >= 0.0
        Text(
          text = CurrencyFormatter.formatSignedPercent(changePct),
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
          color = if (up) BullishEmerald else BearishRose,
          softWrap = true,
        )
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(50))
          .background(botBadgeColor.copy(alpha = 0.14f))
          .padding(horizontal = 8.dp, vertical = 3.dp),
      ) {
        Text(
          text = botBadgeText,
          style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = botBadgeColor,
          softWrap = true,
        )
      }
      if (regime != null) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(regimeBg)
            .padding(horizontal = 8.dp, vertical = 3.dp)
            .testTag("sticky_bot_regime_badge"),
        ) {
          Text(
            text = regime.labelId,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = regimeColor,
            softWrap = true,
          )
        }
      }
    }
  }
}

@Composable
fun LockedRecoveryBannerCard(
  metrics: RiskDashboardMetrics,
  floatingPnl: Double = 0.0,
  lockedPositions: List<OpenPosition> = emptyList(),
) {
  val isFloatingGreen = floatingPnl >= 0.0
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(AmberSignalSoft)
      .border(1.dp, AmberSignal.copy(alpha = 0.5f), RoundedCornerShape(16.dp))
      .padding(14.dp)
      .testTag("locked_recovery_banner"),
    horizontalArrangement = Arrangement.spacedBy(10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = Icons.Default.WarningAmber,
      contentDescription = "Posisi Menunggu Pemulihan",
      tint = AmberSignal,
      modifier = Modifier.size(20.dp),
    )
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = if (isFloatingGreen) {
          "Menunggu Target Net ${MultiExchangeCostGuard.profitFloorLabel()} · ${metrics.lockedRecoveryPairsCount} Posisi"
        } else {
          "Posisi Menunggu Pemulihan · ${metrics.lockedRecoveryPairsCount} Posisi"
        },
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = AmberSignal,
      )
      Text(
        text = "Modal tertahan ${CurrencyFormatter.formatPrice(metrics.lockedRecoveryCapital, metrics.quoteCurrency)} menunggu rebound melewati +0,80% Net Profit setelah biaya transaksi.",
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
        softWrap = true,
      )
      if (lockedPositions.isEmpty()) {
        Text(
          text = "Rincian per koin belum tersedia.",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
          softWrap = true,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
          lockedPositions.sortedBy { it.pair }.forEach { pos ->
            val posQuote = pos.exchange.quoteCurrencyForPair(pos.pair)
            val isBase = pos.activeTranches <= 1
            val posFloatingColor = if (pos.unrealizedNetPnlPercent >= 0.0) BullishEmerald else BearishRose
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .background(CardSurface.copy(alpha = 0.62f))
                .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
              verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
              Text(
                text = "${pos.pair}${if (isBase) " · Base" else ""}",
                style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                color = TextPrimary,
                softWrap = true,
              )
              Text(
                text = "T${pos.activeTranches}/${pos.maxTranches} · ${pos.trancheCapitalPctUsed}%",
                style = MonoTabularStyle.copy(fontSize = 11.sp),
                color = Ema21Cyan,
                softWrap = true,
              )
              Text(
                text = "Modal tertahan ${CurrencyFormatter.formatPrice(pos.capitalAllocated, posQuote)}",
                style = MonoTabularStyle.copy(fontSize = 11.sp),
                color = TextSecondary,
                softWrap = true,
              )
              Text(
                text = "Floating ${CurrencyFormatter.formatSignedPercent(pos.unrealizedNetPnlPercent)}",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = posFloatingColor,
                softWrap = true,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun ExternalTradeDetectionBanner(
  trades: List<ExternalTradeRecord>,
  openPositions: List<OpenPosition> = emptyList(),
  onAdoptExternalTrade: (ExternalTradeRecord) -> Unit = {},
  onIgnoreExternalTrade: (ExternalTradeRecord) -> Unit = {},
) {
  if (trades.isEmpty()) return
  val buyCount = trades.count { it.isBuy }
  val sellCount = trades.count { it.isSell }
  val sideLabel = when {
    buyCount > 0 && sellCount > 0 -> "BELI/JUAL"
    sellCount > 0 -> "JUAL"
    else -> "BELI"
  }
  var pendingAdoptTradeId by remember { mutableStateOf<String?>(null) }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(AmberSignalSoft)
      .border(1.dp, AmberSignal.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("external_trade_detection_banner"),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Text(
      text = "Terdeteksi ${trades.size} transaksi manual di bursa ($sideLabel)",
      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
      color = AmberSignal,
      softWrap = true,
    )
    Text(
      text = "Tinjau ringkasan perubahan, lalu adopsi ke posisi bot atau abaikan. Qty dan harga rata-rata hanya berubah setelah kamu menekan Konfirmasi Adopsi.",
      style = MaterialTheme.typography.bodySmall,
      color = TextPrimary,
      softWrap = true,
    )
    trades.take(8).forEachIndexed { index, trade ->
      val quote = trade.exchange.quoteCurrencyForPair(trade.pair)
      val feeLabel = when {
        trade.feeBase > java.math.BigDecimal.ZERO && trade.feeQuote > java.math.BigDecimal.ZERO ->
          "fee ${CurrencyFormatter.formatCoinQty(trade.feeBase.toDouble())} ${trade.pair.substringBefore("/")} + ${CurrencyFormatter.formatPrice(trade.feeQuote.toDouble(), quote)}"
        trade.feeBase > java.math.BigDecimal.ZERO ->
          "fee ${CurrencyFormatter.formatCoinQty(trade.feeBase.toDouble())} ${trade.feeCurrency.ifBlank { trade.pair.substringBefore("/") }}"
        else ->
          "fee ${CurrencyFormatter.formatPrice(trade.feeQuote.toDouble(), quote)}"
      }
      val timeLabel = CurrencyFormatter.formatWibTimestamp(trade.timestampMs)
      Text(
        text = "${trade.pair} · ${if (trade.isSell) "JUAL" else "BELI"} · " +
          "${CurrencyFormatter.formatPrice(trade.price.toDouble(), quote)} · " +
          "qty ${CurrencyFormatter.formatCoinQty(trade.netBaseQty.toDouble())} · $feeLabel · $timeLabel",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
        color = TextSecondary,
        softWrap = true,
      )
      val preview = ExternalTradeHistorySync.previewExternalAdoption(
        BotState(openPositions = openPositions),
        trade,
      )
      if (preview != null) {
        val previewText = if (!preview.positionFound && preview.isBuy) {
          "Posisi baru (tracking eksternal): Qty 0 → ${CurrencyFormatter.formatCoinQty(preview.qtyAfter.toDouble())} · " +
            "Avg entry baru ${CurrencyFormatter.formatPrice(preview.avgAfter.toDouble(), quote)} · " +
            "Lantai NO_LOSS_SELL +0,80% ${CurrencyFormatter.formatPrice(preview.minProfitableExitAfter, quote)}"
        } else {
          "Qty ${CurrencyFormatter.formatCoinQty(preview.qtyBefore.toDouble())} → ${CurrencyFormatter.formatCoinQty(preview.qtyAfter.toDouble())} · " +
            "Avg entry ${CurrencyFormatter.formatPrice(preview.avgBefore.toDouble(), quote)} → ${CurrencyFormatter.formatPrice(preview.avgAfter.toDouble(), quote)} · " +
            "Lantai NO_LOSS_SELL +0,80% ${CurrencyFormatter.formatPrice(preview.minProfitableExitBefore, quote)} → ${CurrencyFormatter.formatPrice(preview.minProfitableExitAfter, quote)}" +
            if (preview.positionWillClose) " · Posisi ditutup (habis/dust)" else ""
        }
        Text(
          text = previewText,
          style = MonoTabularStyle.copy(fontSize = 11.sp),
          color = TextSecondary,
          softWrap = true,
        )
        if (pendingAdoptTradeId == trade.tradeId) {
          Text(
            text = "Konfirmasi adopsi mengubah posisi seperti ringkasan di atas. Lanjutkan?",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = TextPrimary,
            softWrap = true,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
              onClick = {
                onAdoptExternalTrade(trade)
                pendingAdoptTradeId = null
              },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("external_trade_adopt_confirm_button_$index"),
            ) {
              Text(text = "Konfirmasi Adopsi", softWrap = true)
            }
            OutlinedButton(
              onClick = { pendingAdoptTradeId = null },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("external_trade_adopt_cancel_button_$index"),
            ) {
              Text(text = "Batal", softWrap = true)
            }
          }
        } else {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Button(
              onClick = { pendingAdoptTradeId = trade.tradeId },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("external_trade_adopt_button_$index"),
            ) {
              Text(text = "Adopsi ke Posisi Bot", softWrap = true)
            }
            OutlinedButton(
              onClick = { onIgnoreExternalTrade(trade) },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("external_trade_ignore_button_$index"),
            ) {
              Text(text = "Abaikan", softWrap = true)
            }
          }
        }
      }
    }
  }
}

@Composable
fun OrphanHoldingsCard(orphans: List<com.example.model.OrphanHolding>) {
  if (orphans.isEmpty()) return
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(AmberSignalSoft)
      .border(1.dp, AmberSignal.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("orphan_holdings_card"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
      text = "Saldo Yatim · ORPHAN_HOLDING (${orphans.size} Aset)",
      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
      color = AmberSignal,
      softWrap = true,
    )
    Text(
      text = "Koin ada di bursa tetapi tidak punya posisi lokal. Tidak dijual otomatis; rekonsiliasi manual.",
      style = MaterialTheme.typography.bodySmall,
      color = TextPrimary,
      softWrap = true,
    )
    orphans.forEach { o ->
      Text(
        text = "${o.exchange.displayName} · ${o.asset}: ${CurrencyFormatter.formatCoinQty(o.quantity)}" +
          if (o.estimatedValueQuote > 0.0) " (≈ ${CurrencyFormatter.formatPrice(o.estimatedValueQuote, o.quoteCurrency)})" else "",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
        color = TextSecondary,
        softWrap = true,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ActivePairsRunningCard(
  slots: List<ActiveSlotStatus>,
  targetExchange: Exchange,
  onSelectMonitorPair: (String) -> Unit,
  availableCash: Double = 0.0,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(quantCardShape())
      .background(QuantColors.surfaceLevel1)
      .border(1.dp, QuantColors.hairline, quantCardShape())
      .padding(QuantDimens.cardPadding())
      .testTag("active_pairs_running_card"),
    verticalArrangement = Arrangement.spacedBy(QuantDimens.rowGap()),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        Text(
          text = "Slot Pair Aktif (${slots.size})",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = "${targetExchange.displayName} • Terisolasi & dipantau real-time",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(50))
          .background(Ema21Cyan.copy(alpha = 0.14f))
          .padding(horizontal = 10.dp, vertical = 4.dp),
      ) {
        Text(
          text = "${slots.size} Slot",
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
      }
    }

    if (slots.isEmpty()) {
      Text(
        text = "Belum ada slot aktif. Pilih Top 7 Radar atau pair aktif di konfigurasi bawah.",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    } else {
      slots.forEach { slot ->
        val statusColor = when {
          slot.isRecoveryHolding -> AmberSignal
          slot.isTrapBlocked -> BearishRose
          slot.isActivePosition -> BullishEmerald
          slot.executionStatus.contains("LIMIT", ignoreCase = true) -> Ema21Cyan
          else -> TextSecondary
        }
        val tierColor = if (slot.tierTag == AssetTierTag.UTAMA_BTC_ETH) AmberSignal else Ema21Cyan
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(QuantRadius.chip))
            .background(QuantColors.surfaceLevel2)
            .border(1.dp, statusColor.copy(alpha = 0.55f), RoundedCornerShape(QuantRadius.chip))
            .clickable { onSelectMonitorPair(slot.pair) }
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("active_slot_row_${slot.slotIndex}"),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            FlowRow(
              verticalArrangement = Arrangement.spacedBy(4.dp),
              horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
              Text(
                text = "Slot ${slot.slotIndex} · ${slot.pair}",
                style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                color = TextPrimary,
              )
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(QuantRadius.pill))
                  .background(tierColor.copy(alpha = 0.16f))
                  .padding(horizontal = 6.dp, vertical = 2.dp),
              ) {
                Text(
                  text = slot.tierTag.badgeText,
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = tierColor,
                  softWrap = true,
                )
              }
              Text(
                text = "→",
                style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                color = Ema21Cyan,
              )
            }
            Text(
              text = "${slot.executionStatus} • Modal ${CurrencyFormatter.formatPrice(slot.allocatedCapital, slot.quoteCurrency)}",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
              color = statusColor,
              softWrap = true,
            )
            Text(
              text = "T${slot.trancheCount}/${slot.maxTranches} · Terpakai ${CurrencyFormatter.formatPrice(slot.usedCapitalForDisplay, slot.quoteCurrency)} · Sisa SO ${CurrencyFormatter.formatPrice(slot.remainingSoBudget, slot.quoteCurrency)}",
              style = MonoTabularStyle.copy(fontSize = 11.sp),
              color = TextSecondary,
              softWrap = true,
            )
            Text(
              text = if (slot.remainingEntriesCount > 0) {
                "Bisa entry ${slot.remainingEntriesCount}x lagi · berikutnya ${CurrencyFormatter.formatPrice(slot.nextSoAmount, slot.quoteCurrency)}"
              } else {
                "0x lagi · Peluru slot penuh (tahan tunggu Min Exit)"
              },
              style = MonoTabularStyle.copy(fontSize = 11.sp),
              color = if (slot.remainingEntriesCount > 0) Ema21Cyan else AmberSignal,
              softWrap = true,
            )
            if (availableCash > 0.0 && slot.nextSoAmount > availableCash) {
              Text(
                text = "Kas bebas tidak cukup untuk SO berikutnya (butuh ${CurrencyFormatter.formatPrice(slot.nextSoAmount, slot.quoteCurrency)}, tersedia ${CurrencyFormatter.formatPrice(availableCash, slot.quoteCurrency)})",
                style = MaterialTheme.typography.labelSmall,
                color = BearishRose,
                softWrap = true,
              )
            }
          }

          Column(horizontalAlignment = Alignment.End) {
            slot.unrealizedNetPnlPct?.let { pnl ->
              Text(
                text = CurrencyFormatter.formatSignedPercent(pnl),
                style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                color = if (pnl >= 0.0) BullishEmerald else BearishRose,
              )
            }
            slot.targetExitPrice?.takeIf { it > 0.0 }?.let { tgt ->
              Text(
                text = "Min Exit ${CurrencyFormatter.formatPrice(tgt, slot.quoteCurrency)}",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = BullishEmerald,
              )
            } ?: Text(
              text = slot.marketSide,
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = TextMuted,
            )
          }
        }
      }
    }
  }
}

/**
 * Interactive 40%–90% capital split slider with BigDecimal HALF_UP precision preview.
 * Prevents text truncation on ~360dp devices by placing metrics on separate wrapped rows.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CapitalSplitSelectorCard(
  availableBalance: Double,
  quoteCurrency: String,
  slotCount: Int,
  selectedAllocationPct: Int,
  configuredAllocationPct: Int = selectedAllocationPct,
  isBotRunning: Boolean,
  isLiveMode: Boolean = false,
  lockedCapital: Double = 0.0,
  totalEquity: Double = availableBalance,
  activeUsedCapital: Double = 0.0,
  minimumOrderNotional: Double,
  activeOrderCapital: Double = 0.0,
  onSelectAllocationPct: (Int) -> Unit,
  onApplySplit: (Int) -> Unit,
  modifier: Modifier = Modifier,
) {
  val density = LocalUiDensityMode.current
  val cardPad = if (density == UiDensityMode.COMPACT) 10.dp else 14.dp
  val rowGap = if (density == UiDensityMode.COMPACT) 5.dp else 7.dp
  val pctTicks = listOf(40, 50, 60, 70, 80, 90)
  val safePct = selectedAllocationPct.coerceIn(40, 90)
  val safeConfiguredPct = configuredAllocationPct.coerceIn(40, 90)
  val reservePct = 100 - safePct
  val safeSlots = slotCount.coerceAtLeast(1)
  val scale = CapitalSplitMath.quoteScale(quoteCurrency)
  val safeBalance = if (availableBalance.isFinite() && availableBalance > 0.0) availableBalance else 0.0

  val plan = buildCapitalPlan(
    freeCash = safeBalance,
    activeUsedCapital = activeUsedCapital,
    allocationPct = safePct,
    activeSlots = safeSlots,
    quoteCurrency = quoteCurrency,
  )
  val activePlan = buildCapitalPlan(
    freeCash = safeBalance,
    activeUsedCapital = activeUsedCapital,
    allocationPct = safeConfiguredPct,
    activeSlots = safeSlots,
    quoteCurrency = quoteCurrency,
  )
  val totalEquityValue = plan.totalEquity.toDouble()
  val allocatedValue = plan.allocatedEquity.toDouble()
  val reserveValue = plan.reserveCash.toDouble()
  val perSlotValue = plan.perSlotBudget.toDouble()
  val tranche1Value = plan.tranche1Capital.toDouble()
  val safetyBudgetValue = plan.totalSafetyOrderBudget.toDouble()
  val activePerSlotValue = activePlan.perSlotBudget.toDouble()
  val safeMinOrderBd = BigDecimal.valueOf(minimumOrderNotional.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
  val isAboveMinimum = safeBalance > 0.0 && CapitalSplitMath.meetsMinimum(plan.tranche1Capital, safeMinOrderBd)

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(cardPad)
      .testTag("capital_split_selector_card"),
    verticalArrangement = Arrangement.spacedBy(rowGap),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Pembagian Modal (Bagi Rata per Slot)",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
        softWrap = true,
        modifier = Modifier.weight(1f).padding(end = 8.dp),
      )
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(50))
          .background(Ema21Cyan.copy(alpha = 0.16f))
          .border(1.dp, Ema21Cyan.copy(alpha = 0.5f), RoundedCornerShape(50))
          .padding(horizontal = 10.dp, vertical = 4.dp)
          .testTag("capital_split_value_badge"),
      ) {
        Text(
          text = "$safePct%",
          style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
      }
    }
    Text(
      text = "Geser untuk merencanakan alokasi saldo (40%–90%). Nominal per slot adalah rencana; baris Aktif adalah nilai yang dipakai executor.",
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
      softWrap = true,
    )

    Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
      Slider(
        value = safePct.toFloat(),
        onValueChange = { raw ->
          onSelectAllocationPct(raw.roundToInt().coerceIn(40, 90))
        },
        enabled = !isBotRunning,
        valueRange = 40f..90f,
        colors = SliderDefaults.colors(
          thumbColor = Ema21Cyan,
          activeTrackColor = Ema21Cyan,
          inactiveTrackColor = BorderSubtle,
        ),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("capital_split_slider"),
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        pctTicks.forEach { pct ->
          val active = safePct == pct
          Box(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(8.dp))
              .background(if (active) Ema21Cyan.copy(alpha = 0.16f) else Color.Transparent)
              .clickable(enabled = !isBotRunning) { onSelectAllocationPct(pct) }
              .padding(horizontal = 2.dp, vertical = 4.dp)
              .testTag("capital_split_pct_$pct"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "$pct%",
              style = MonoTabularStyle.copy(
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
              ),
              color = if (active) Ema21Cyan else TextSecondary,
            )
          }
        }
      }
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      CapitalSplitPreviewRow(
        label = "Total Ekuitas (Kas + Posisi Terbuka)",
        value = CurrencyFormatter.formatPrice(totalEquityValue, quoteCurrency),
        valueColor = TextPrimary,
      )
      if (isLiveMode) {
        CapitalSplitPreviewRow(
          label = "Saldo Bebas (Free)",
          value = CurrencyFormatter.formatPrice(safeBalance, quoteCurrency),
          valueColor = Ema21Cyan,
        )
        CapitalSplitPreviewRow(
          label = "Modal Terkunci (Locked)",
          value = CurrencyFormatter.formatPrice(lockedCapital, quoteCurrency),
          valueColor = AmberSignal,
        )
      }
      CapitalSplitPreviewRow(
        label = "Total Alokasi Bot ($safePct%)",
        value = CurrencyFormatter.formatPrice(allocatedValue, quoteCurrency),
        valueColor = BullishEmerald,
      )
      CapitalSplitPreviewRow(
        label = "Alokasi Bot ($safePct%) ÷ $safeSlots slot",
        value = "${CurrencyFormatter.formatPrice(perSlotValue, quoteCurrency)} / slot",
        valueColor = if (isAboveMinimum || safeBalance <= 0.0) Ema21Cyan else BearishRose,
        bold = true,
      )
      CapitalSplitPreviewRow(
        label = "Cadangan Luar Bot",
        value = CurrencyFormatter.formatPrice(reserveValue, quoteCurrency),
        valueColor = AmberSignal,
      )
      HorizontalDivider(color = BorderSubtle)
      CapitalSplitPreviewRow(
        label = "T1 Entry (20% slot)",
        value = CurrencyFormatter.formatPrice(tranche1Value, quoteCurrency),
        valueColor = Ema21Cyan,
      )
      CapitalSplitPreviewRow(
        label = "Cadangan SO 2–4 (80% slot)",
        value = CurrencyFormatter.formatPrice(safetyBudgetValue, quoteCurrency),
        valueColor = TextSecondary,
      )
    }

    Text(
      text = "Aktif saat ini: $safeConfiguredPct% · ${CurrencyFormatter.formatPrice(activePerSlotValue, quoteCurrency)}/slot (dipakai executor · T1 20% · SO 80%)",
      style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
      color = Ema21Cyan,
      softWrap = true,
    )
    if (isBotRunning) {
      Text(
        text = "Hentikan bot untuk menerapkan pembagian modal baru.",
        style = MaterialTheme.typography.labelSmall,
        color = AmberSignal,
        softWrap = true,
      )
    }

    if (safeBalance > 0.0 && !isAboveMinimum) {
      Text(
        text = "Nominal per slot di bawah minimal order (${CurrencyFormatter.formatPrice(minimumOrderNotional, quoteCurrency)}). Kurangi jumlah slot atau naikkan rasio/saldo.",
        style = MaterialTheme.typography.labelSmall,
        color = BearishRose,
        softWrap = true,
      )
    }

    Button(
      onClick = { onApplySplit(safePct) },
      enabled = !isBotRunning && isAboveMinimum,
      colors = ButtonDefaults.buttonColors(
        containerColor = Ema21Cyan,
        contentColor = ObsidianBg,
        disabledContainerColor = ElevatedSurface,
        disabledContentColor = TextMuted,
      ),
      shape = RoundedCornerShape(10.dp),
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("apply_capital_split_button"),
    ) {
      Text(
        text = "Terapkan Bagi Rata $safePct% (${CurrencyFormatter.formatPrice(perSlotValue, quoteCurrency)} / slot)",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        softWrap = true,
      )
    }
  }
}

@Composable
private fun CapitalSplitPreviewRow(
  label: String,
  value: String,
  valueColor: Color,
  bold: Boolean = false,
) {
  Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = TextSecondary,
      softWrap = true,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(
        fontSize = if (bold) 13.5.sp else 12.sp,
        fontWeight = FontWeight.Bold,
      ),
      color = valueColor,
      softWrap = true,
    )
  }
}

