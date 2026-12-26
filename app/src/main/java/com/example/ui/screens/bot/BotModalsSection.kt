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
import androidx.compose.runtime.LaunchedEffect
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
import com.example.data.bot.CapitalSplitMath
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
import com.example.model.PendingOrder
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
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.round
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import com.example.model.ClosedTradeRecord
import com.example.ui.components.LocalUiDensityMode
import com.example.ui.components.SpotUiPolicy
import com.example.ui.components.UiDensityMode

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun BotRiskSettingsModalSheet(
  config: BotConfig,
  riskGate: RiskGateResult,
  settings: AppSettings,
  availableQuoteBalance: Double = 0.0,
  activeUsedCapital: Double = 0.0,
  slotCount: Int = 1,
  executionMode: BotExecutionMode = BotExecutionMode.PAPER_SIMULATION,
  onSaveBotConfig: (
    targetExchange: Exchange,
    activePairs: Set<String>,
    strategy: ScalpingStrategy,
    entryTimeframe: ShortTimeframe,
    macroGuardrailEnabled: Boolean,
    orderCapitalText: String,
    capitalAllocationPct: Int,
    maxOpenPositionsText: String,
    stopLossText: String,
    takeProfitText: String,
    trailingStopEnabled: Boolean,
    holdUntilProfitEnabled: Boolean,
    maxDailyLossText: String,
    maxConsecutiveLosses: Int,
    lossCooldownMinutes: Int,
    trailingPullbackText: String,
    dcaTriggerDropText: String,
  ) -> Unit,
  onOpenFeeEditor: (Exchange) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val targetExchange = config.targetExchange
  val activePairs = config.activePairs
  val selectedStrategy = config.strategy
  var entryTf by remember(config) { mutableStateOf(config.entryTimeframe) }
  var macroGuardrail by remember(config) { mutableStateOf(config.macroGuardrailEnabled) }
  // Draft capital is keyed to the SSOT value + account mode + exchange/pair, so a
  // reopen, rotate, resume, mode switch or exchange switch can never show stale numbers.
  val capitalSsotKey = listOf(
    config.orderCapital.toString(),
    config.capitalAllocationPct.toString(),
    executionMode.id,
    config.targetExchange.id,
    config.activePairs.firstOrNull().orEmpty(),
  )
  var capitalAllocationPct by remember(capitalSsotKey) {
    mutableIntStateOf(config.capitalAllocationPct.coerceIn(40, 90))
  }
  var capitalText by remember(capitalSsotKey) {
    mutableStateOf(config.orderCapital.toBigDecimal().stripTrailingZeros().toPlainString())
  }
  LaunchedEffect(capitalSsotKey) {
    capitalAllocationPct = config.capitalAllocationPct.coerceIn(40, 90)
    capitalText = config.orderCapital.toBigDecimal().stripTrailingZeros().toPlainString()
  }
  var maxPosText by remember(config) { mutableStateOf(config.maxOpenPositions.coerceIn(1, 7).toString()) }
  var slText by remember(config) { mutableStateOf(config.stopLossPercent.toString()) }
  var tpText by remember(config) { mutableStateOf(config.takeProfitPercent.toString()) }
  var holdUntilProfit by remember(config) { mutableStateOf(config.isProfitOnlyGuardActive) }
  var trailingStop by remember(config) { mutableStateOf(if (config.isProfitOnlyGuardActive) true else config.trailingStopEnabled) }
  var maxDailyLossText by remember(config) { mutableStateOf(config.maxDailyLossPercent.toString()) }
  var maxConsecutiveLosses by remember(config) { mutableIntStateOf(config.maxConsecutiveLosses) }
  var lossCooldownMinutes by remember(config) { mutableIntStateOf(config.lossCooldownMinutes) }
  var trailingPullbackText by remember(config) { mutableStateOf(config.trailingPullbackPercent.toString()) }
  var dcaTriggerText by remember(config) { mutableStateOf(config.dcaTriggerDropPct.toString()) }

  val spotLocked = !false
  val lockStopLoss = holdUntilProfit || spotLocked
  val primaryBotPair = activePairs.firstOrNull() ?: targetExchange.pairs.first()
  val primaryQuote = targetExchange.quoteCurrencyForPair(primaryBotPair)
  val feeProfile = settings.feeProfileFor(targetExchange, primaryBotPair)
  val capitalScale = CapitalSplitMath.quoteScale(primaryQuote)
  val parsedCapitalBd = capitalText.replace(",", ".")
    .toBigDecimalOrNull()
    ?.max(BigDecimal.ZERO)
    ?.setScale(capitalScale, RoundingMode.HALF_UP)
    ?: BigDecimal.ZERO
  val parsedCapital = parsedCapitalBd.toDouble()
  val parsedTp = tpText.replace(",", ".").toDoubleOrNull() ?: 0.0
  val parsedSl = slText.replace(",", ".").toDoubleOrNull() ?: 0.0
  val parsedDcaTrigger = dcaTriggerText.replace(",", ".").toDoubleOrNull() ?: 0.0
  val parsedMaxPos = (maxPosText.toIntOrNull() ?: 0).coerceIn(0, 7)
  val parsedDailyLoss = maxDailyLossText.replace(",", ".").toDoubleOrNull() ?: -1.0
  val parsedTrailingPullback = trailingPullbackText.replace(",", ".").toDoubleOrNull() ?: 0.0
  val minOrderQuoteBd = CapitalSplitMath.minimumOrderNotional(targetExchange, primaryQuote)
  val minOrderQuote = minOrderQuoteBd.toDouble()

  val rrSummary = remember(parsedSl, parsedTp, feeProfile, parsedCapital, lockStopLoss) {
    BotRiskEvaluator.computeRiskRewardSummary(
      stopLossPct = parsedSl,
      takeProfitPct = parsedTp,
      feeProfile = feeProfile,
      orderCapital = parsedCapital,
      antiCutlossEnabled = lockStopLoss,
    )
  }

  val isTpBelowBreakEven = !rrSummary.isTpValid
  val isSlInvalid = !lockStopLoss && !rrSummary.isSlValid
  val isDcaInvalid = lockStopLoss && parsedDcaTrigger !in 0.5..BotRiskEvaluator.MAX_STOP_LOSS_PCT
  val isCapitalTooSmall = parsedCapitalBd > BigDecimal.ZERO && parsedCapitalBd < minOrderQuoteBd
  val isDailyLossInvalid = parsedDailyLoss !in 0.0..50.0
  val isPullbackInvalid = parsedTrailingPullback !in BotRiskEvaluator.MIN_TRAILING_PULLBACK_PCT..BotRiskEvaluator.MAX_TRAILING_PULLBACK_PCT
  val isFormValid = !isTpBelowBreakEven &&
    !isSlInvalid &&
    !isDcaInvalid &&
    !isCapitalTooSmall &&
    !isDailyLossInvalid &&
    !isPullbackInvalid &&
    parsedMaxPos in 1..7

  val netProfitPct = rrSummary.expectedNetProfitPct
  val estimatedNetProfitValue = rrSummary.expectedNetProfitValue

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = CardSurface,
    contentColor = TextPrimary,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 14.dp)
        .padding(bottom = 24.dp)
        .testTag("bot_risk_settings_modal_sheet"),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
            text = "Pengaturan Bot · ${targetExchange.displayName}",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "${selectedStrategy.shortNumberLabel}: ${selectedStrategy.titleId}",
            style = MaterialTheme.typography.labelSmall,
            color = Ema21Cyan, softWrap = true,
          )
        }
        IconButton(onClick = onDismiss) {
          Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Tutup pengaturan bot",
            tint = TextSecondary,
          )
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("Timeframe Pemicu Entry", style = MaterialTheme.typography.labelMedium, color = TextMuted)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          ShortTimeframe.entries.forEach { tf ->
            val selected = tf == entryTf
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) BullishEmeraldSoft else ElevatedSurface)
                .border(1.dp, if (selected) BullishEmerald else BorderSubtle, RoundedCornerShape(8.dp))
                .clickable { entryTf = tf }
                .padding(vertical = 8.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = tf.key,
                style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                color = if (selected) BullishEmerald else TextSecondary,
              )
            }
          }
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
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
          Text("Guardrail Jebakan Makro & Trap 4H (Mode Auto)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
          Text("Tahan entry baru saat koreksi bearish atau false breakout 4H tanpa konfirmasi reversal", style = MaterialTheme.typography.bodySmall, color = TextMuted)
        }
        Switch(
          checked = macroGuardrail,
          onCheckedChange = { macroGuardrail = it },
          colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = BullishEmerald),
        )
      }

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

      // Capital & Position Sizing + Capital Allocation Slider + Max Positions Stepper
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          RiskTextField(
            label = "Modal/Order ($capitalAllocationPct% · $primaryQuote)",
            value = capitalText,
            onValueChange = { capitalText = it },
            isError = isCapitalTooSmall,
            enabled = false,
            modifier = Modifier.weight(1.25f),
          )
          Column(
            modifier = Modifier.weight(0.95f),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text("Maks Slot Aktif (1–7)", style = MaterialTheme.typography.labelSmall, color = TextMuted)
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(CardSurface)
                .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp)),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Box(
                modifier = Modifier
                  .minimumInteractiveComponentSize()
                  .clickable {
                    val minAllowed = maxOf(1, activePairs.size.coerceAtMost(7))
                    val next = (parsedMaxPos.coerceAtLeast(1) - 1).coerceIn(minAllowed, 7)
                    maxPosText = next.toString()
                  }
                  .testTag("bot_max_pos_minus"),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Default.Remove,
                  contentDescription = "Kurangi maksimal posisi",
                  tint = TextPrimary,
                  modifier = Modifier.size(18.dp),
                )
              }
              Text(
                text = "${parsedMaxPos.coerceIn(1, 7)}",
                style = MonoTabularStyle.copy(fontSize = 15.sp, fontWeight = FontWeight.Bold),
                color = Ema21Cyan,
              )
              Box(
                modifier = Modifier
                  .minimumInteractiveComponentSize()
                  .clickable {
                    val next = (parsedMaxPos.coerceAtLeast(1) + 1).coerceIn(1, 7)
                    maxPosText = next.toString()
                  }
                  .testTag("bot_max_pos_plus"),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Default.Add,
                  contentDescription = "Tambah maksimal posisi",
                  tint = TextPrimary,
                  modifier = Modifier.size(18.dp),
                )
              }
            }
          }
        }

        if (isCapitalTooSmall) {
          Text(
            text = "Minimal order ${targetExchange.displayName} adalah ${CurrencyFormatter.formatPrice(minOrderQuote, primaryQuote)} agar tidak ditolak bursa.",
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
            color = BearishRose,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Alokasi Ukuran Order (atur di tab Kontrol)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
          Text(
            text = "$capitalAllocationPct%",
            style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
        }
        fun applyAllocationPct(rawPct: Int) {
          val newPct = CapitalSplitMath.clampAllocationPct(rawPct)
          if (newPct == capitalAllocationPct) return
          val nextCapital = CapitalSplitMath.reallocateSlotCapital(
            currentCapital = parsedCapitalBd,
            currentPct = capitalAllocationPct,
            newPct = newPct,
            balance = availableQuoteBalance,
            slots = slotCount,
            quoteCurrency = primaryQuote,
            activeUsedCapital = activeUsedCapital,
          )
          capitalAllocationPct = newPct
          capitalText = nextCapital.stripTrailingZeros().toPlainString()
        }
        Slider(
          value = capitalAllocationPct.coerceIn(40, 90).toFloat(),
          onValueChange = { rawPct ->
            applyAllocationPct((round(rawPct / 5f) * 5f).toInt())
          },
          valueRange = 40f..90f,
          enabled = false,
          colors = SliderDefaults.colors(
            thumbColor = Ema21Cyan,
            activeTrackColor = Ema21Cyan,
            inactiveTrackColor = BorderSubtle,
          ),
          modifier = Modifier.testTag("bot_capital_allocation_slider"),
        )
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          listOf(40, 50, 60, 70, 80, 90).forEach { pctPreset ->
            val selected = capitalAllocationPct == pctPreset
            Box(
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) Ema21Cyan.copy(alpha = 0.2f) else CardSurface)
                .border(1.dp, if (selected) Ema21Cyan else BorderSubtle, RoundedCornerShape(7.dp))
                .clickable(enabled = false) { applyAllocationPct(pctPreset) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "$pctPreset%",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (selected) Ema21Cyan else TextSecondary,
              )
            }
          }
        }
      }

      // Adjustable Stop-Loss / DCA Trigger & Take-Profit Limit Controllers
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(ElevatedSurface)
          .border(
            1.dp,
            if (isTpBelowBreakEven || isSlInvalid || isDcaInvalid) BearishRose else BorderHighlight,
            RoundedCornerShape(12.dp),
          )
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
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
            Icon(imageVector = Icons.Default.Tune, contentDescription = null, tint = Ema21Cyan, modifier = Modifier.size(16.dp))
            Text(
              text = when {
                spotLocked -> "Kontrol Take-Profit (Spot · NO_LOSS_SELL Permanen)"
                holdUntilProfit -> "Kontrol DCA Trigger & Take-Profit"
                SpotUiPolicy.showsStopLoss() ->
                  "Kontrol Batas Stop-Loss & Take-Profit"
                else -> "Kontrol Take-Profit (Spot · NO_LOSS_SELL)"
              },
              style = MaterialTheme.typography.titleSmall,
              color = TextPrimary,
            )
          }
          val rrColor = when {
            lockStopLoss -> BullishEmerald
            rrSummary.riskRewardRatio >= 1.4 -> BullishEmerald
            rrSummary.riskRewardRatio >= 1.2 -> AmberSignal
            else -> BearishRose
          }
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(50))
              .background(rrColor.copy(alpha = 0.14f))
              .padding(horizontal = 10.dp, vertical = 4.dp),
          ) {
            Text(
              text = when {
                spotLocked -> "Permanen di Spot"
                holdUntilProfit -> "Anti-Rugi • Tanpa SL"
                SpotUiPolicy.showsRiskReward() ->
                  "R:R 1 : ${CurrencyFormatter.formatDecimal(rrSummary.riskRewardRatio, 2)}"
                else -> "NO_LOSS_SELL • Tanpa SL otomatis"
              },
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = rrColor,
            )
          }
        }

        if (!SpotUiPolicy.showsStopLoss()) {
          Text(
            text = SpotUiPolicy.SPOT_NO_SL_WARNING,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = AmberSignal,
            softWrap = true,
          )
        }
        if (SpotUiPolicy.showsRiskReward() &&
          !lockStopLoss && rrSummary.isTpValid && rrSummary.isSlValid && rrSummary.riskRewardRatio < 1.2
        ) {
          Text(
            text = "Peringatan R:R < 1 : 1.20 setelah fee/pajak. Naikkan Take-Profit, rapatkan Stop-Loss, atau aktifkan Anti-Cutloss Spot.",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = BearishRose,
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = if (lockStopLoss) "Batas Stop-Loss (Dinonaktifkan)" else "Batas Stop-Loss (%)",
            style = MaterialTheme.typography.labelMedium,
            color = if (lockStopLoss) TextMuted else BearishRose,
          )
          Text(
            text = if (lockStopLoss) {
              if (spotLocked) "Permanen di Spot · Jual Rugi Diblokir" else "Jual Rugi Diblokir (0 Cutloss)"
            } else {
              "-${CurrencyFormatter.formatDecimal(parsedSl.coerceAtLeast(0.0), 2)}% • Est. -${CurrencyFormatter.formatPrice(rrSummary.estimatedSlLossValue, primaryQuote)}"
            },
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (lockStopLoss) BullishEmerald else BearishRose,
          )
        }
        Slider(
          value = parsedSl.toFloat().coerceIn(0.3f, 15.0f),
          onValueChange = { rawSl ->
            if (!lockStopLoss) {
              val snapped = (round(rawSl * 10.0) / 10.0).coerceIn(
                BotRiskEvaluator.MIN_STOP_LOSS_PCT,
                BotRiskEvaluator.MAX_STOP_LOSS_PCT,
              )
              slText = snapped.toString()
            }
          },
          enabled = !lockStopLoss,
          valueRange = 0.3f..15.0f,
          colors = SliderDefaults.colors(
            thumbColor = BearishRose,
            activeTrackColor = BearishRose,
            inactiveTrackColor = BorderSubtle,
            disabledThumbColor = TextMuted,
            disabledActiveTrackColor = BorderSubtle,
          ),
          modifier = Modifier
            .alpha(if (lockStopLoss) 0.42f else 1f)
            .testTag("bot_stop_loss_slider"),
        )

        if (lockStopLoss) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "Batas Trigger Averaging / DCA (-%)",
              style = MaterialTheme.typography.labelMedium,
              color = Ema21Cyan,
            )
            Text(
              text = "-${CurrencyFormatter.formatDecimal(parsedDcaTrigger.coerceAtLeast(0.0), 2)}% • Smart Recovery",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = Ema21Cyan,
            )
          }
          Slider(
            value = parsedDcaTrigger.toFloat().coerceIn(0.5f, 15.0f),
            onValueChange = { rawDca ->
              val snapped = (round(rawDca * 10.0) / 10.0).coerceIn(0.5, BotRiskEvaluator.MAX_STOP_LOSS_PCT)
              dcaTriggerText = snapped.toString()
            },
            valueRange = 0.5f..15.0f,
            colors = SliderDefaults.colors(
              thumbColor = Ema21Cyan,
              activeTrackColor = Ema21Cyan,
              inactiveTrackColor = BorderSubtle,
            ),
            modifier = Modifier.testTag("bot_dca_trigger_slider"),
          )
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1.5, 2.5, 4.0, 6.0).forEach { dcaPreset ->
              val selected = kotlin.math.abs(parsedDcaTrigger - dcaPreset) < 0.05
              Box(
                modifier = Modifier
                  .weight(1f)
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(7.dp))
                  .background(if (selected) Ema21Cyan.copy(alpha = 0.2f) else CardSurface)
                  .border(1.dp, if (selected) Ema21Cyan else BorderSubtle, RoundedCornerShape(7.dp))
                  .clickable { dcaTriggerText = dcaPreset.toString() },
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "-${dcaPreset}%",
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = if (selected) Ema21Cyan else TextSecondary,
                )
              }
            }
          }
        } else {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(1.2, 1.8, 2.5, 4.0).forEach { slPreset ->
              val selected = kotlin.math.abs(parsedSl - slPreset) < 0.05
              Box(
                modifier = Modifier
                  .weight(1f)
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(7.dp))
                  .background(if (selected) BearishRoseSoft else CardSurface)
                  .border(1.dp, if (selected) BearishRose else BorderSubtle, RoundedCornerShape(7.dp))
                  .clickable { slText = slPreset.toString() },
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "-${slPreset}%",
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = if (selected) BearishRose else TextSecondary,
                )
              }
            }
          }
        }

        val tpSliderMin = ((kotlin.math.ceil((feeProfile.minRequiredTpPct + 0.1) * 10.0)) / 10.0).coerceAtLeast(0.5)
        val tpSliderMax = 25.0
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Batas Take-Profit (%)",
            style = MaterialTheme.typography.labelMedium,
            color = BullishEmerald,
          )
          Text(
            text = "+${CurrencyFormatter.formatDecimal(parsedTp.coerceAtLeast(0.0), 2)}% • Net +${CurrencyFormatter.formatPrice(estimatedNetProfitValue, primaryQuote)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (isTpBelowBreakEven) BearishRose else BullishEmerald,
          )
        }
        Slider(
          value = parsedTp.toFloat().coerceIn(tpSliderMin.toFloat(), tpSliderMax.toFloat()),
          onValueChange = { rawTp ->
            val snapped = (round(rawTp * 10.0) / 10.0).coerceIn(tpSliderMin, BotRiskEvaluator.MAX_TAKE_PROFIT_PCT)
            tpText = snapped.toString()
          },
          valueRange = tpSliderMin.toFloat()..tpSliderMax.toFloat(),
          colors = SliderDefaults.colors(
            thumbColor = BullishEmerald,
            activeTrackColor = BullishEmerald,
            inactiveTrackColor = BorderSubtle,
          ),
          modifier = Modifier.testTag("bot_take_profit_slider"),
        )
        val tpPresets = remember(feeProfile.minRequiredTpPct, targetExchange) {
          val baseRec = if (targetExchange == Exchange.INDODAX) 3.2 else 2.2
          val baseFloor = round((feeProfile.minRequiredTpPct + 0.6) * 10.0) / 10.0
          listOf(
            maxOf(baseFloor, if (targetExchange == Exchange.INDODAX) 2.4 else 1.6),
            baseRec,
            maxOf(baseRec + 1.0, 4.2),
            6.0,
          )
            .map { round(it * 10.0) / 10.0 }
            .distinct()
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          tpPresets.forEach { tpPreset ->
            val selected = kotlin.math.abs(parsedTp - tpPreset) < 0.05
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) BullishEmeraldSoft else CardSurface)
                .border(1.dp, if (selected) BullishEmerald else BorderSubtle, RoundedCornerShape(7.dp))
                .clickable { tpText = tpPreset.toString() },
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "+${tpPreset}%",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (selected) BullishEmerald else TextSecondary,
              )
            }
          }
        }

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
          if (holdUntilProfit) {
            RiskTextField(
              label = "Trigger DCA (-%)",
              value = dcaTriggerText,
              onValueChange = { dcaTriggerText = it },
              isError = isDcaInvalid,
              modifier = Modifier.weight(1f).testTag("bot_dca_trigger_input"),
            )
          } else {
            RiskTextField(
              label = "Input Stop-Loss (%)",
              value = slText,
              onValueChange = { slText = it },
              isError = isSlInvalid,
              modifier = Modifier.weight(1f).testTag("bot_stop_loss_input"),
            )
          }
          RiskTextField(
            label = "Input Take-Profit (%)",
            value = tpText,
            onValueChange = { tpText = it },
            isError = isTpBelowBreakEven,
            modifier = Modifier.weight(1f).testTag("bot_take_profit_input"),
          )
        }
        if (isSlInvalid) {
          Text(
            text = "Stop-Loss wajib antara ${BotRiskEvaluator.MIN_STOP_LOSS_PCT}% – ${BotRiskEvaluator.MAX_STOP_LOSS_PCT}%.",
            style = MaterialTheme.typography.bodySmall,
            color = BearishRose,
          )
        }
        if (isDcaInvalid) {
          Text(
            text = "Trigger Averaging / DCA wajib antara 0.5% – ${BotRiskEvaluator.MAX_STOP_LOSS_PCT}%.",
            style = MaterialTheme.typography.bodySmall,
            color = BearishRose,
          )
        }
      }

      FeeTaxBreakEvenCalculatorBox(
        feeProfile = feeProfile,
        quoteCurrency = primaryQuote,
        estimatedNetProfitValue = estimatedNetProfitValue,
        netProfitPct = netProfitPct,
        isTpTooSmall = isTpBelowBreakEven,
        onOpenFeeEditor = { onOpenFeeEditor(targetExchange) },
      )

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Batas Rugi Harian (Circuit-Breaker)",
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
          )
          Text(
            text = if (parsedDailyLoss <= 0.0) "Nonaktif" else "Maks -${CurrencyFormatter.formatDecimal(parsedDailyLoss, 1)}%/hari",
            style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
            color = if (parsedDailyLoss <= 0.0) TextMuted else AmberSignal,
          )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(2.0 to "-2%", 3.5 to "-3.5%", 5.0 to "-5%", 0.0 to "Off").forEach { (limitVal, label) ->
            val selected = kotlin.math.abs(parsedDailyLoss - limitVal) < 0.05
            val tagSuffix = limitVal.toString().replace('.', '_')
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) AmberSignalSoft else CardSurface)
                .border(1.dp, if (selected) AmberSignal else BorderSubtle, RoundedCornerShape(7.dp))
                .clickable { maxDailyLossText = limitVal.toString() }
                .testTag("daily_loss_preset_$tagSuffix"),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = label,
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (selected) AmberSignal else TextSecondary,
              )
            }
          }
        }
        if (parsedDailyLoss > 0.0) {
          Slider(
            value = parsedDailyLoss.toFloat().coerceIn(0.5f, 25.0f),
            onValueChange = { raw ->
              val snapped = (round(raw * 2.0) / 2.0).coerceIn(0.5, 25.0)
              maxDailyLossText = snapped.toString()
            },
            valueRange = 0.5f..25.0f,
            colors = SliderDefaults.colors(
              thumbColor = AmberSignal,
              activeTrackColor = AmberSignal,
              inactiveTrackColor = BorderSubtle,
            ),
            modifier = Modifier.testTag("bot_max_daily_loss_slider"),
          )
        }

        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Jeda Otomatis Loss Beruntun",
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
          )
          Text(
            text = if (maxConsecutiveLosses == 0) "Nonaktif" else "${maxConsecutiveLosses}x Loss → Jeda ${lossCooldownMinutes}m",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (maxConsecutiveLosses == 0) TextMuted else Ema21Cyan,
          )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
          listOf(2 to "2x", 3 to "3x", 5 to "5x", 0 to "Off").forEach { (streakVal, label) ->
            val selected = maxConsecutiveLosses == streakVal
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(7.dp))
                .background(if (selected) Ema21Cyan.copy(alpha = 0.2f) else CardSurface)
                .border(1.dp, if (selected) Ema21Cyan else BorderSubtle, RoundedCornerShape(7.dp))
                .clickable { maxConsecutiveLosses = streakVal }
                .testTag("consec_loss_preset_$streakVal"),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = label,
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (selected) Ema21Cyan else TextSecondary,
              )
            }
          }
        }
        if (maxConsecutiveLosses > 0) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(10, 15, 30, 60).forEach { mins ->
              val selected = lossCooldownMinutes == mins
              Box(
                modifier = Modifier
                  .weight(1f)
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(7.dp))
                  .background(if (selected) BullishEmeraldSoft else CardSurface)
                  .border(1.dp, if (selected) BullishEmerald else BorderSubtle, RoundedCornerShape(7.dp))
                  .clickable { lossCooldownMinutes = mins },
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = "Jeda ${mins}m",
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = if (selected) BullishEmerald else TextSecondary,
                )
              }
            }
          }
        }
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(if (lockStopLoss) BullishEmeraldSoft else ElevatedSurface)
          .border(
            1.dp,
            if (lockStopLoss) BullishEmerald.copy(alpha = 0.7f) else BorderSubtle,
            RoundedCornerShape(10.dp),
          )
          .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
          Text(
            text = if (spotLocked) "Anti-Cutloss Spot · Permanen di Spot" else "Anti-Cutloss Spot (Jual Hanya Saat Untung)",
            style = MaterialTheme.typography.titleSmall,
            color = if (lockStopLoss) BullishEmerald else TextPrimary,
          )
          Text(
            text = "Khusus trading Spot: tahan koin saat harga turun sementara, hanya jual saat harga melewati Break-Even + TP.",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
          )
        }
        Switch(
          checked = lockStopLoss,
          onCheckedChange = { enabled ->
            if (!spotLocked) {
              holdUntilProfit = enabled
              if (enabled) {
                trailingStop = true
                if (parsedDcaTrigger !in 0.5..BotRiskEvaluator.MAX_STOP_LOSS_PCT) {
                  dcaTriggerText = BotRiskEvaluator.DEFAULT_DCA_TRIGGER_DROP_PCT.toString()
                }
              }
            }
          },
          enabled = !spotLocked,
          colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = BullishEmerald),
          modifier = Modifier.testTag("hold_until_profit_switch"),
        )
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text("Trailing Stop Otomatis (Anti-Rugi)", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
            Text(
              text = if (lockStopLoss) {
                "Dikunci ON otomatis saat Anti-Cutloss / Spot aktif (eksekusi hanya di atas BEP + profit)"
              } else {
                "Aktif hanya di atas Titik Impas (+fee & pajak)"
              },
              style = MaterialTheme.typography.bodySmall,
              color = if (lockStopLoss) BullishEmerald else TextMuted,
            )
          }
          Switch(
            checked = if (lockStopLoss) true else trailingStop,
            onCheckedChange = { enabled ->
              if (!lockStopLoss) {
                trailingStop = enabled
              }
            },
            enabled = !lockStopLoss,
            colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = BullishEmerald),
            modifier = Modifier.testTag("trailing_stop_switch"),
          )
        }
        if (lockStopLoss || trailingStop) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("Toleransi Turun dari Puncak (Pullback)", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            Text(
              text = "${CurrencyFormatter.formatDecimal(parsedTrailingPullback.coerceAtLeast(0.0), 2)}%",
              style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
              color = Ema21Cyan,
            )
          }
          Slider(
            value = parsedTrailingPullback.toFloat().coerceIn(0.2f, 3.0f),
            onValueChange = { raw ->
              val snapped = (round(raw * 10.0) / 10.0).coerceIn(
                BotRiskEvaluator.MIN_TRAILING_PULLBACK_PCT,
                BotRiskEvaluator.MAX_TRAILING_PULLBACK_PCT,
              )
              trailingPullbackText = snapped.toString()
            },
            valueRange = 0.2f..3.0f,
            colors = SliderDefaults.colors(
              thumbColor = Ema21Cyan,
              activeTrackColor = Ema21Cyan,
              inactiveTrackColor = BorderSubtle,
            ),
            modifier = Modifier.testTag("bot_trailing_pullback_slider"),
          )
        }
      }

      Button(
        onClick = {
          onSaveBotConfig(
            targetExchange,
            activePairs,
            selectedStrategy,
            entryTf,
            macroGuardrail,
            capitalText,
            capitalAllocationPct,
            maxPosText,
            slText,
            tpText,
            if (holdUntilProfit) true else trailingStop,
            holdUntilProfit,
            maxDailyLossText,
            maxConsecutiveLosses,
            lossCooldownMinutes,
            trailingPullbackText,
            dcaTriggerText,
          )
        },
        enabled = isFormValid,
        colors = ButtonDefaults.buttonColors(
          containerColor = Ema21Cyan,
          contentColor = ObsidianBg,
          disabledContainerColor = BorderHighlight,
          disabledContentColor = TextMuted,
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .testTag("save_bot_config_button"),
      ) {
        Icon(imageVector = Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text("Simpan Pengaturan Bot", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
      }
    }
  }
}

@Composable
fun FeeTaxBreakEvenCalculatorBox(
  feeProfile: ExchangeFeeProfile,
  quoteCurrency: String,
  estimatedNetProfitValue: Double,
  netProfitPct: Double,
  isTpTooSmall: Boolean,
  onOpenFeeEditor: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(ElevatedSurface)
      .border(1.dp, if (isTpTooSmall) BearishRose else BorderHighlight, RoundedCornerShape(12.dp))
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(imageVector = Icons.Default.Calculate, contentDescription = null, tint = Ema21Cyan, modifier = Modifier.size(16.dp))
        Text("Kalkulator Fee, Pajak & Break-Even", style = MaterialTheme.typography.titleSmall, color = Ema21Cyan)
      }
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(if (feeProfile.isManualOverride) AmberSignalSoft else BullishEmeraldSoft)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        ) {
          Text(
            text = if (feeProfile.isManualOverride) "MANUAL" else if (feeProfile.isAutoSynced) "TERKINI" else "STANDAR",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (feeProfile.isManualOverride) AmberSignal else BullishEmerald,
          )
        }
        Box(
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(6.dp))
            .background(CardSurface)
            .border(1.dp, Ema21Cyan.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
            .clickable(onClick = onOpenFeeEditor)
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("bot_edit_fee_button"),
        ) {
          Text(
            text = "Edit Biaya",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
        }
      }
    }

    val syncTimeNote = if (feeProfile.lastUpdatedMillis > 0L && !feeProfile.isManualOverride) {
      "${feeProfile.sourceLabel} • ${CurrencyFormatter.formatWibTimestamp(feeProfile.lastUpdatedMillis)}"
    } else {
      feeProfile.sourceLabel
    }
    Text(
      text = "Sumber: $syncTimeNote",
      style = MaterialTheme.typography.bodySmall,
      color = TextMuted,
    )

    FeeBreakdownRow(
      label = "Beli All-In (Taker)",
      value = "${CurrencyFormatter.formatFeePercent(feeProfile.entryCostPct)}%",
      valueColor = TextPrimary,
    )
    if (!feeProfile.isManualOverride && (feeProfile.buyTaxPct > 0.0 || feeProfile.buyBourseFeePct > 0.0)) {
      FeeBreakdownRow(
        label = "  Rincian Beli (Service / Tax / Bursa)",
        value = "${CurrencyFormatter.formatFeePercent(feeProfile.buyServiceFeePct)}% + ${CurrencyFormatter.formatFeePercent(feeProfile.buyTaxPct)}% + ${CurrencyFormatter.formatFeePercent(feeProfile.buyBourseFeePct)}%",
        valueColor = TextMuted,
      )
    }
    FeeBreakdownRow(
      label = "Jual All-In (Taker)",
      value = "${CurrencyFormatter.formatFeePercent(feeProfile.exitCostPct)}%",
      valueColor = TextPrimary,
    )
    if (!feeProfile.isManualOverride && (feeProfile.sellTaxPct > 0.0 || feeProfile.sellBourseFeePct > 0.0)) {
      FeeBreakdownRow(
        label = "  Rincian Jual (Service / Tax / Bursa)",
        value = "${CurrencyFormatter.formatFeePercent(feeProfile.sellServiceFeePct)}% + ${CurrencyFormatter.formatFeePercent(feeProfile.sellTaxPct)}% + ${CurrencyFormatter.formatFeePercent(feeProfile.sellBourseFeePct)}%",
        valueColor = if (feeProfile.sellTaxPct > 0.0) AmberSignal else TextMuted,
      )
    }
    FeeBreakdownRow(
      label = "Maker All-In (Beli / Jual)",
      value = "${CurrencyFormatter.formatFeePercent(feeProfile.makerBuyCostPct)}% / ${CurrencyFormatter.formatFeePercent(feeProfile.makerSellCostPct)}%",
      valueColor = Ema21Cyan,
    )

    HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

    FeeBreakdownRow(
      label = "Total Round-Trip (Taker / Maker)",
      value = "${CurrencyFormatter.formatFeePercent(feeProfile.totalRoundTripPct)}% / ${CurrencyFormatter.formatFeePercent(feeProfile.makerRoundTripPct)}%",
      valueColor = AmberSignal,
      bold = true,
    )

    if (isTpTooSmall) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .background(BearishRoseSoft)
          .border(1.dp, BearishRose.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
          .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(imageVector = Icons.Default.ErrorOutline, contentDescription = null, tint = BearishRose, modifier = Modifier.size(18.dp))
        Text(
          text = "Target TP terlalu kecil, hasil bersih akan rugi setelah dipotong fee & pajak!",
          style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
          color = BearishRose,
        )
      }
    } else {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .background(BullishEmeraldSoft)
          .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text("Estimasi Net Profit per TP Hit", style = MaterialTheme.typography.bodySmall, color = BullishEmerald)
        Text(
          text = "${CurrencyFormatter.formatSignedMoney(estimatedNetProfitValue, quoteCurrency)} (+${CurrencyFormatter.formatDecimal(netProfitPct, 2)}%)",
          style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
          color = BullishEmerald,
        )
      }
    }
  }
}

@Composable
private fun FeeBreakdownRow(label: String, value: String, valueColor: Color, bold: Boolean = false) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = if (bold) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodySmall,
      color = if (bold) TextPrimary else TextMuted,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = if (bold) 13.sp else 12.sp, fontWeight = if (bold) FontWeight.Bold else FontWeight.Medium),
      color = valueColor,
    )
  }
}

@Composable
private fun RiskTextField(
  label: String,
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
  isError: Boolean = false,
  enabled: Boolean = true,
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    isError = isError,
    enabled = enabled,
    label = {
      Text(text = label, style = MaterialTheme.typography.labelMedium, softWrap = true)
    },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    textStyle = MonoTabularStyle.copy(fontSize = 14.sp, color = TextPrimary),
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = if (isError) BearishRose else Ema21Cyan,
      unfocusedBorderColor = if (isError) BearishRose else BorderHighlight,
      focusedContainerColor = ElevatedSurface,
      unfocusedContainerColor = ElevatedSurface,
    ),
    shape = RoundedCornerShape(10.dp),
    modifier = modifier,
  )
}

@Composable
fun VirtualWalletModalDialog(
  wallets: VirtualWallets,
  onSaveWallets: (usdtText: String, idrText: String, resetAllSimulation: Boolean) -> Unit,
  onDismiss: () -> Unit,
  allowReset: Boolean = true,
  isSaving: Boolean = false,
  errorMessage: String? = null,
  onClearError: () -> Unit = {},
) {
  var usdtText by remember(wallets) {
    mutableStateOf(
      if (wallets.usdtAvailable == 0.0) "0" else wallets.usdtAvailable.toBigDecimal().stripTrailingZeros().toPlainString(),
    )
  }
  var idrText by remember(wallets) {
    mutableStateOf(if (wallets.idrAvailable == 0.0) "0" else wallets.idrAvailable.toLong().toString())
  }

  AlertDialog(
    onDismissRequest = { if (!isSaving) onDismiss() },
    containerColor = CardSurface,
    titleContentColor = TextPrimary,
    textContentColor = TextSecondary,
    icon = {
      Icon(
        imageVector = Icons.Default.AccountBalanceWallet,
        contentDescription = null,
        tint = AmberSignal,
        modifier = Modifier.size(30.dp),
      )
    },
    title = {
      Text("Kelola Saldo Virtual", style = MaterialTheme.typography.titleMedium)
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
          text = "Masukkan nominal saldo simulasi USDT (Binance & HTX) dan IDR (Indodax), lalu ketuk Simpan Saldo.",
          style = MaterialTheme.typography.bodySmall,
        )
        RiskTextField(
          label = "Saldo Virtual USDT",
          value = usdtText,
          onValueChange = {
            usdtText = it
            if (errorMessage != null) onClearError()
          },
          enabled = !isSaving,
          modifier = Modifier.fillMaxWidth().testTag("wallet_usdt_input"),
        )
        RiskTextField(
          label = "Saldo Virtual IDR (Rp)",
          value = idrText,
          onValueChange = {
            idrText = it
            if (errorMessage != null) onClearError()
          },
          enabled = !isSaving,
          modifier = Modifier.fillMaxWidth().testTag("wallet_idr_input"),
        )
        if (!errorMessage.isNullOrBlank()) {
          Text(
            text = errorMessage,
            style = MaterialTheme.typography.bodySmall,
            color = BearishRose,
            modifier = Modifier.testTag("wallet_modal_error_text"),
          )
        }
        if (allowReset) {
          OutlinedButton(
            onClick = { onSaveWallets("0", "0", true) },
            enabled = !isSaving,
            border = androidx.compose.foundation.BorderStroke(1.dp, BearishRose.copy(alpha = 0.6f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = BearishRose),
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .testTag("reset_simulation_button"),
          ) {
            Icon(imageVector = Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Reset Saldo ke 0", style = MaterialTheme.typography.labelMedium)
          }
        }
      }
    },
    confirmButton = {
      Button(
        onClick = { onSaveWallets(usdtText, idrText, false) },
        enabled = !isSaving,
        colors = ButtonDefaults.buttonColors(containerColor = BullishEmerald, contentColor = ObsidianBg),
        modifier = Modifier.heightIn(min = 48.dp).testTag("save_wallet_button"),
      ) {
        if (isSaving) {
          CircularProgressIndicator(
            color = ObsidianBg,
            strokeWidth = 2.dp,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
        }
        Text("Simpan Saldo", fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, enabled = !isSaving) {
        Text("Batal", color = TextMuted)
      }
    },
  )
}


@Composable
fun BotSafetyConfirmationDialog(
  targetRunning: Boolean,
  botState: BotState,
  settings: AppSettings,
  isVpsCloud: Boolean = false,
  vpsRuntimeMode: String? = null,
  vpsRuntimeModeReason: String = "",
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  val primaryPair = botState.config.activePairs.firstOrNull() ?: botState.config.targetExchange.pairs.first()
  val feeProfile = settings.feeProfileFor(botState.config.targetExchange, primaryPair)
  val isLive = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
  val vpsModeLabel = when (vpsRuntimeMode?.trim()?.lowercase()) {
    "paper_full" -> "VPS · Eksekusi Penuh (Paper)"
    "live_full" -> "VPS · Eksekusi Penuh (Live VPS)"
    "live_blocked_no_credentials" -> "VPS · Pemantauan Saja"
    else -> "VPS — Pemantauan Saja"
  }
  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = CardSurface,
    titleContentColor = TextPrimary,
    textContentColor = TextSecondary,
    icon = {
      Icon(
        imageVector = if (targetRunning) Icons.Default.Security else Icons.Default.WarningAmber,
        contentDescription = null,
        tint = if (targetRunning) BullishEmerald else AmberSignal,
        modifier = Modifier.size(30.dp),
      )
    },
    title = {
      Text(
        text = if (isLive) {
          "Konfirmasi Bot Akun Asli (Spot)"
        } else {
          "Konfirmasi Aktivasi Bot Simulasi"
        },
        style = MaterialTheme.typography.titleMedium,
      )
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = when {
            !targetRunning ->
              if (isVpsCloud) {
                "Perintah berhenti akan dikirim ke server VPS. Entry baru dan Safety Order dihentikan segera; posisi terbuka tetap dijaga pagar NO_LOSS_SELL."
              } else {
                "Bot akan dihentikan sekarang dan tidak lagi memantau sinyal atau mengeksekusi transaksi otomatis."
              }
            isVpsCloud && vpsRuntimeMode == "live_full" ->
              "Eksekusi Penuh (Live VPS): server VPS terkonfirmasi siap menjalankan order Spot riil 24/7 menggunakan kredensial env VPS."
            isVpsCloud && vpsRuntimeMode == "paper_full" ->
              "Eksekusi Penuh (Paper): server VPS menjalankan siklus entry, Safety Order, dan exit simulasi 24/7 secara otomatis."
            isVpsCloud && vpsRuntimeMode == "live_blocked_no_credentials" ->
              "Peringatan Fail-Closed: Live VPS belum aktif (${vpsRuntimeModeReason.ifBlank { "kredensial env / flag belum aktif" }}). VPS berjalan dalam Pemantauan Saja."
            isVpsCloud ->
              "Perintah dikirim ke server VPS 24/7 untuk menjalankan mode aktif sesuai konfigurasi server."
            isLive ->
              "Perhatian: Bot akan mengeksekusi beli dan jual nyata pada akun trading Spot Anda (izin penarikan dan transfer tetap diblokir penuh)."
            else ->
              "Tinjau bursa target, modal per order, target profit, dan biaya round-trip sebelum mengaktifkan bot simulasi."
          },
          style = MaterialTheme.typography.bodyMedium,
          color = if ((isLive && targetRunning) || (isVpsCloud && vpsRuntimeMode == "live_blocked_no_credentials")) AmberSignal else TextSecondary,
        )
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ElevatedSurface)
            .padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          SafetySummaryRow(
            "Mesin Eksekusi",
            if (isVpsCloud) vpsModeLabel else "Lokal HP (Latar Belakang)",
            valueColor = if (isVpsCloud) Ema21Cyan else BullishEmerald,
          )
          SafetySummaryRow("Mode Bot", if (isLive) "Akun Asli (Spot)" else "Simulasi (Paper)")
          SafetySummaryRow("Strategi Aktif", botState.config.strategy.titleId)
          SafetySummaryRow("Bursa Target", botState.config.targetExchange.displayName)
          SafetySummaryRow(
            "Pasangan Aktif (${botState.config.activePairs.size} Pair)",
            botState.config.activePairs.take(7).joinToString(", "),
            valueColor = Ema21Cyan,
          )
          SafetySummaryRow(
            "Modal per Order (${botState.config.capitalAllocationPct}%)",
            CurrencyFormatter.formatPrice(
              botState.config.orderCapital,
              botState.config.targetExchange.quoteCurrencyForPair(primaryPair),
            ),
          )
          SafetySummaryRow(
            "Proteksi Profit",
            when {
              botState.config.isProfitOnlyGuardActive ->
                "+0,80% Profit Bersih + Fee/Pajak • Pemulihan DCA"
              else -> "Stop-Loss -${botState.config.stopLossPercent}%"
            },
            valueColor = if (botState.config.isProfitOnlyGuardActive) BullishEmerald else TextPrimary,
          )
          SafetySummaryRow("Take-Profit", "+${botState.config.takeProfitPercent}%")
          SafetySummaryRow(
            "Batas Rugi Harian",
            if (botState.config.maxDailyLossPercent > 0.0) "-${botState.config.maxDailyLossPercent}%" else "Nonaktif",
          )
          SafetySummaryRow(
            "Jeda Loss Beruntun",
            if (botState.config.maxConsecutiveLosses > 0) "${botState.config.maxConsecutiveLosses}x → ${botState.config.lossCooldownMinutes}m" else "Nonaktif",
          )
          SafetySummaryRow(
            "Total Biaya Round-Trip",
            "${CurrencyFormatter.formatFeePercent(feeProfile.totalRoundTripPct)}%",
            valueColor = AmberSignal,
          )
        }
      }
    },
    confirmButton = {
      Button(
        onClick = onConfirm,
        colors = ButtonDefaults.buttonColors(
          containerColor = if (targetRunning) BullishEmerald else BearishRose,
          contentColor = if (targetRunning) ObsidianBg else TextPrimary,
        ),
        modifier = Modifier.testTag("confirm_bot_toggle_button"),
      ) {
        Text(if (targetRunning) "Aktifkan Bot" else "Hentikan Bot", fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.testTag("cancel_bot_toggle_button")) {
        Text("Batal", color = TextMuted)
      }
    },
  )
}


@Composable
fun LiveStopOptionsDialog(
  botState: BotState,
  settings: AppSettings,
  onPauseHold: () -> Unit,
  onCancelPending: () -> Unit,
  onEmergencySell: () -> Unit,
  onDismiss: () -> Unit,
) {
  val livePositions = botState.openPositions.filter { it.isLiveOrder }
  val pendingCount = botState.pendingFvgOrders.size
  var emergencyArmed by remember { mutableStateOf(false) }
  val quote = livePositions.firstOrNull()?.let { it.exchange.quoteCurrencyForPair(it.pair) }
    ?: botState.config.targetExchange.quoteCurrencyForPair(
      botState.config.activePairs.firstOrNull() ?: botState.config.targetExchange.pairs.first(),
    )
  val scale = if (quote.equals("IDR", ignoreCase = true)) 0 else 8
  val estimatedNet = remember(botState, settings) {
    livePositions.fold(BigDecimal.ZERO) { acc, pos ->
      val fee = settings.feeProfileFor(pos.exchange, pos.pair)
      val price = pos.bestBidPrice.takeIf { it.isFinite() && it > 0.0 }
        ?: pos.currentPrice.takeIf { it.isFinite() && it > 0.0 }
        ?: pos.entryPrice
      val qty = pos.acquiredCoinQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
      val gross = BigDecimal.valueOf(qty).multiply(BigDecimal.valueOf(price), MathContext.DECIMAL128)
      val costRate = BigDecimal.valueOf(fee.sellFeePct + fee.sellTaxPct)
        .divide(BigDecimal.valueOf(100), MathContext.DECIMAL128)
      val netProceeds = gross.multiply(BigDecimal.ONE.subtract(costRate), MathContext.DECIMAL128)
      acc.add(netProceeds).subtract(BigDecimal.valueOf(pos.capitalAllocated))
    }.setScale(scale, RoundingMode.HALF_UP)
  }
  val estimatedNetValue = estimatedNet.toDouble()

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = CardSurface,
    titleContentColor = TextPrimary,
    textContentColor = TextSecondary,
    icon = {
      Icon(
        imageVector = Icons.Default.WarningAmber,
        contentDescription = null,
        tint = AmberSignal,
        modifier = Modifier.size(30.dp),
      )
    },
    title = {
      Text("Hentikan Bot Akun Asli", style = MaterialTheme.typography.titleMedium)
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
        Text(
          text = "Pilih tindakan untuk ${livePositions.size} posisi Live dan $pendingCount order tertunda. Tidak ada aksi otomatis di akun asli.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
          softWrap = true,
        )
        LiveStopOptionRow(
          title = "1. Jeda & Tahan Posisi",
          description = "Default aman: entry baru berhenti, posisi tetap HOLDING, dan order di bursa tidak disentuh.",
          accent = BullishEmerald,
          testTag = "live_stop_pause_hold",
          onClick = onPauseHold,
        )
        LiveStopOptionRow(
          title = "2. Batalkan Order Tertunda",
          description = if (pendingCount > 0) {
            "Membatalkan $pendingCount antrean Buy/DCA dan mencoba cancel order aktif di bursa. Order yang belum terkonfirmasi tetap aktif (fail-closed)."
          } else {
            "Tidak ada antrean Buy/DCA tertunda di aplikasi."
          },
          accent = Ema21Cyan,
          enabled = pendingCount > 0,
          testTag = "live_stop_cancel_pending",
          onClick = onCancelPending,
        )
        if (!emergencyArmed) {
          LiveStopOptionRow(
            title = "3. Jual Paksa Darurat (2 Langkah)",
            description = "Estimasi rugi bersih setelah fee & pajak akan ditampilkan sebelum konfirmasi kedua.",
            accent = BearishRose,
            enabled = livePositions.isNotEmpty(),
            testTag = "live_stop_emergency_arm",
            onClick = { emergencyArmed = true },
          )
        } else {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(BearishRoseSoft)
              .border(1.dp, BearishRose.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
              .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
          ) {
            Text(
              text = "Estimasi bersih setelah fee & pajak (PPN/PPh): ${CurrencyFormatter.formatSignedMoney(estimatedNetValue, quote)}",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = BearishRose,
              softWrap = true,
            )
            Text(
              text = "Ini akan mengirim market sell untuk ${livePositions.size} posisi. Tindakan manual dan tidak dapat dibatalkan.",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary,
              softWrap = true,
            )
            Button(
              onClick = onEmergencySell,
              colors = ButtonDefaults.buttonColors(
                containerColor = BearishRose,
                contentColor = TextPrimary,
              ),
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .testTag("live_stop_emergency_confirm"),
            ) {
              Text("Konfirmasi Jual Paksa Sekarang", fontWeight = FontWeight.Bold, softWrap = true)
            }
          }
        }
      }
    },
    confirmButton = {},
    dismissButton = {
      TextButton(onClick = onDismiss, modifier = Modifier.testTag("live_stop_cancel_dialog")) {
        Text("Batal", color = TextMuted)
      }
    },
  )
}

@Composable
private fun LiveStopOptionRow(
  title: String,
  description: String,
  accent: Color,
  testTag: String,
  enabled: Boolean = true,
  onClick: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedSurface)
      .border(1.dp, if (enabled) accent.copy(alpha = 0.65f) else BorderSubtle, RoundedCornerShape(10.dp))
      .clickable(enabled = enabled, onClick = onClick)
      .padding(10.dp)
      .testTag(testTag),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
      color = if (enabled) accent else TextMuted,
      softWrap = true,
    )
    Text(
      text = description,
      style = MaterialTheme.typography.labelSmall,
      color = TextSecondary,
      softWrap = true,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotAssetSelectorBottomSheet(
  targetExchange: Exchange,
  config: BotConfig,
  allExchangePairs: List<String>,
  openPositionPairs: Set<String>,
  pendingFvgPairs: Set<String>,
  fullMarketScan: FullMarketScanSnapshot?,
  isScanningRadar: Boolean,
  livePricesSnapshot: Map<String, Double>,
  change24hByKey: Map<String, Double>,
  onRefreshRadar: () -> Unit,
  onPickTop7Radar: () -> Unit,
  onTogglePair: (String) -> Unit,
  onAddPairs: (List<String>) -> Unit = { list -> list.forEach(onTogglePair) },
  onResetPairs: () -> Unit,
  onSetSelectionMode: (Boolean) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var selectedSheetTab by rememberSaveable { mutableIntStateOf(0) }
  var searchQuery by rememberSaveable { mutableStateOf("") }
  val maxPairs = 7
  val selectedCount = config.activePairs.size
  val remainingPairs = (maxPairs - selectedCount).coerceAtLeast(0)
  val isPairCapReached = selectedCount >= maxPairs

  val radarEntries = remember(fullMarketScan, targetExchange) {
    val quote = targetExchange.quoteCurrency
    val defaultMegaCaps = listOf("BTC/$quote", "ETH/$quote")
    val scanned = fullMarketScan?.top7Radar?.takeIf { it.isNotEmpty() }
      ?: fullMarketScan?.opportunities.orEmpty()
        .filter { opp ->
          val base = opp.symbol.substringBefore('/').trim().uppercase(Locale.US)
          base !in QuantIndicatorEngine.STABLECOIN_BASES
        }
        .distinctBy { it.symbol.uppercase(Locale.US) }
    val liveRows = scanned.take(7).mapIndexed { idx, opp ->
      RadarSelectorEntry(
        rank = idx + 1,
        symbol = opp.symbol,
        tierTag = opp.tierTag,
        opportunity = opp,
      )
    }
    if (liveRows.size >= 7) {
      liveRows
    } else {
      val existingSymbols = liveRows.map { it.symbol.uppercase(Locale.US) }.toSet()
      val fallbackUniverse = (defaultMegaCaps + targetExchange.pairs).distinct()
      val supplemental = fallbackUniverse
        .asSequence()
        .filter { pair ->
          val base = pair.substringBefore('/').trim().uppercase(Locale.US)
          base !in QuantIndicatorEngine.STABLECOIN_BASES && pair.uppercase(Locale.US) !in existingSymbols
        }
        .take(7 - liveRows.size)
        .mapIndexed { offset, pair ->
          RadarSelectorEntry(
            rank = liveRows.size + offset + 1,
            symbol = pair,
            tierTag = FullMarketScreener.tierTagForSymbol(pair),
            opportunity = null,
          )
        }
        .toList()
      (liveRows + supplemental).sortedBy {
        if (it.tierTag == AssetTierTag.UTAMA_BTC_ETH) 0 else 1
      }.mapIndexed { idx, item -> item.copy(rank = idx + 1) }
    }
  }

  val liquidityVolumeByPair = remember(fullMarketScan) {
    fullMarketScan?.opportunities.orEmpty().associate {
      it.symbol.uppercase(Locale.US) to it.quoteVolume24h
    }
  }

  val filteredAllPairs = remember(
    allExchangePairs,
    radarEntries,
    config.activePairs,
    openPositionPairs,
    pendingFvgPairs,
    liquidityVolumeByPair,
    searchQuery,
    targetExchange,
  ) {
    val radarSet = radarEntries.map { it.symbol.uppercase(Locale.US) }.toSet()
    val combined = (radarEntries.map { it.symbol } + allExchangePairs + targetExchange.pairs + config.activePairs.toList())
      .map { it.trim() }
      .filter { pair ->
        if (pair.isBlank()) return@filter false
        val base = pair.substringBefore('/').trim().uppercase(Locale.US)
        base !in QuantIndicatorEngine.STABLECOIN_BASES
      }
      .distinctBy { it.uppercase(Locale.US) }
      .sortedWith(
        compareByDescending<String> { liquidityVolumeByPair[it.uppercase(Locale.US)] ?: -1.0 }
          .thenByDescending { it in openPositionPairs || it in pendingFvgPairs }
          .thenByDescending { it.uppercase(Locale.US) in radarSet }
          .thenByDescending { it in config.activePairs },
      )
    val q = searchQuery.trim()
    if (q.isEmpty()) {
      combined
    } else {
      combined.filter { it.contains(q, ignoreCase = true) }
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = CardSurface,
    contentColor = TextPrimary,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp)
        .padding(bottom = 18.dp)
        .testTag("bot_asset_selector_bottom_sheet"),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
            text = "Checklist Aset Bot · ${targetExchange.displayName}",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Diurutkan likuiditas tertinggi. Stablecoin dikecualikan.",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (remainingPairs > 0) Ema21Cyan.copy(alpha = 0.16f) else AmberSignalSoft)
            .border(1.dp, (if (remainingPairs > 0) Ema21Cyan else AmberSignal).copy(alpha = 0.7f), RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("asset_sheet_remaining_slots_badge"),
        ) {
          Text(
            text = "Sisa $remainingPairs pair ($selectedCount/$maxPairs)",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (remainingPairs > 0) Ema21Cyan else AmberSignal,
          )
        }
      }

      if (isPairCapReached && !config.autoAltcoinMode) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(AmberSignalSoft)
            .border(1.dp, AmberSignal.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Icon(
            imageVector = Icons.Default.WarningAmber,
            contentDescription = null,
            tint = AmberSignal,
            modifier = Modifier.size(16.dp),
          )
          Text(
            text = "Maksimal $maxPairs pair aktif tercapai. Hapus salah satu untuk mengganti.",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = TextPrimary,
          )
        }
      }

      TabRow(
        selectedTabIndex = selectedSheetTab,
        containerColor = ElevatedSurface,
        contentColor = Ema21Cyan,
        modifier = Modifier.clip(RoundedCornerShape(10.dp)),
      ) {
        Tab(
          selected = selectedSheetTab == 0,
          onClick = { selectedSheetTab = 0 },
          modifier = Modifier.testTag("asset_sheet_tab_radar"),
          text = {
            Text(
              text = "Radar Top 7",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            )
          },
        )
        Tab(
          selected = selectedSheetTab == 1,
          onClick = { selectedSheetTab = 1 },
          modifier = Modifier.testTag("asset_sheet_tab_all"),
          text = {
            Text(
              text = "Seluruh Aset ${targetExchange.displayName}",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), softWrap = true,
            )
          },
        )
      }

      if (selectedSheetTab == 0) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          OutlinedButton(
            onClick = {
              onSetSelectionMode(false)
              onPickTop7Radar()
            },
            shape = RoundedCornerShape(9.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, BullishEmerald.copy(alpha = 0.7f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = BullishEmerald),
            modifier = Modifier
              .weight(1f)
              .heightIn(min = 48.dp)
              .testTag("asset_sheet_pick_top7_button"),
          ) {
            Text(
              text = "Pilih Top 7",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            )
          }
          OutlinedButton(
            onClick = onRefreshRadar,
            shape = RoundedCornerShape(9.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.7f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
            modifier = Modifier.heightIn(min = 48.dp),
          ) {
            if (isScanningRadar) {
              CircularProgressIndicator(color = Ema21Cyan, strokeWidth = 2.dp, modifier = Modifier.size(14.dp))
            } else {
              Icon(imageVector = Icons.Default.Refresh, contentDescription = "Pindai ulang", modifier = Modifier.size(16.dp))
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text(
              text = if (isScanningRadar) "Scan..." else "Pindai",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            )
          }
        }

        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          items(radarEntries, key = { it.symbol }) { entry ->
            val opp = entry.opportunity
            val checked = entry.symbol in config.activePairs
            val hasOpenPos = entry.symbol in openPositionPairs
            val hasPendingOrder = entry.symbol in pendingFvgPairs
            val scoreColor = when {
              opp == null -> AmberSignal
              opp.potentialScore >= 80 -> BullishEmerald
              opp.potentialScore >= 60 -> Ema21Cyan
              else -> AmberSignal
            }
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(9.dp))
                .background(if (checked) Ema21Cyan.copy(alpha = 0.14f) else ElevatedSurface)
                .border(1.dp, if (checked) Ema21Cyan else BorderSubtle, RoundedCornerShape(9.dp))
                .clickable { onTogglePair(entry.symbol) }
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("asset_sheet_radar_row_${entry.symbol}"),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  Text(
                    text = "#${entry.rank} ${entry.symbol}",
                    style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                    color = if (checked) Ema21Cyan else TextPrimary,
                  )
                  Text(
                    text = if (opp != null) "Skor ${opp.potentialScore}" else entry.tierTag.badgeText,
                    style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    color = scoreColor,
                  )
                  if (hasOpenPos) {
                    AssetStatusMiniPill(label = "POSISI", accent = BullishEmerald)
                  } else if (hasPendingOrder) {
                    AssetStatusMiniPill(label = "ANTRI", accent = Ema21Cyan)
                  }
                }
                Text(
                  text = if (opp != null) {
                    "ATR ${CurrencyFormatter.formatDecimal(opp.atr15mPct, 2)}% • Spread ${CurrencyFormatter.formatDecimal(opp.spreadPct, 2)}% • ${opp.recommendedStrategy.shortNumberLabel}"
                  } else {
                    "Kandidat likuid siap dijalankan bot"
                  },
                  style = MaterialTheme.typography.labelSmall,
                  color = TextSecondary, softWrap = true,
                )
              }
              Checkbox(
                checked = checked,
                onCheckedChange = { onTogglePair(entry.symbol) },
                colors = CheckboxDefaults.colors(
                  checkedColor = Ema21Cyan,
                  checkmarkColor = ObsidianBg,
                ),
                modifier = Modifier.testTag("asset_sheet_radar_checkbox_${entry.symbol}"),
              )
            }
          }
        }
      } else {
        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          placeholder = { Text("Cari aset (mis. SOL, PEPE, XRP)...") },
          leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null, tint = Ema21Cyan) },
          trailingIcon = {
            if (searchQuery.isNotEmpty()) {
              IconButton(onClick = { searchQuery = "" }) {
                Icon(imageVector = Icons.Default.Close, contentDescription = "Hapus pencarian", tint = TextMuted)
              }
            }
          },
          singleLine = true,
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Ema21Cyan,
            unfocusedBorderColor = BorderSubtle,
            focusedContainerColor = ElevatedSurface,
            unfocusedContainerColor = ElevatedSurface,
          ),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("asset_sheet_search_input"),
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = {
              onSetSelectionMode(false)
              val candidates = filteredAllPairs.filter { it !in config.activePairs }.take(remainingPairs)
              if (candidates.isNotEmpty()) {
                onAddPairs(candidates)
              }
            },
            enabled = remainingPairs > 0 && filteredAllPairs.any { it !in config.activePairs },
            shape = RoundedCornerShape(9.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, BullishEmerald.copy(alpha = 0.7f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = BullishEmerald),
            modifier = Modifier
              .weight(1.3f)
              .heightIn(min = 48.dp)
              .testTag("asset_sheet_select_all_filtered_button"),
          ) {
            Text(
              text = "Pilih Semua Filter (+$remainingPairs)",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), softWrap = true,
            )
          }
          OutlinedButton(
            onClick = onResetPairs,
            enabled = selectedCount > 0,
            shape = RoundedCornerShape(9.dp),
            border = androidx.compose.foundation.BorderStroke(1.dp, BearishRose.copy(alpha = 0.65f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = BearishRose),
            modifier = Modifier
              .weight(0.9f)
              .heightIn(min = 48.dp)
              .testTag("asset_sheet_clear_all_button"),
          ) {
            Text(
              text = "Kosongkan",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              maxLines = 1,
            )
          }
        }

        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 300.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          items(filteredAllPairs, key = { it }) { pair ->
            val checked = pair in config.activePairs
            val hasOpenPos = pair in openPositionPairs
            val hasPendingOrder = pair in pendingFvgPairs
            val quote = targetExchange.quoteCurrencyForPair(pair)
            val priceKey = "${targetExchange.id}|$pair"
            val livePrice = livePricesSnapshot[priceKey]
            val change24h = change24hByKey[priceKey]
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(9.dp))
                .background(if (checked) Ema21Cyan.copy(alpha = 0.14f) else ElevatedSurface)
                .border(1.dp, if (checked) Ema21Cyan else BorderSubtle, RoundedCornerShape(9.dp))
                .clickable { onTogglePair(pair) }
                .padding(horizontal = 10.dp, vertical = 6.dp)
                .testTag("asset_sheet_all_row_$pair"),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                  Text(
                    text = pair,
                    style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                    color = if (checked) Ema21Cyan else TextPrimary,
                  )
                  if (hasOpenPos) {
                    AssetStatusMiniPill(label = "POSISI", accent = BullishEmerald)
                  } else if (hasPendingOrder) {
                    AssetStatusMiniPill(label = "ANTRI", accent = Ema21Cyan)
                  }
                }
                val subtitle = buildString {
                  append(FullMarketScreener.tierTagForSymbol(pair).badgeText)
                  if (livePrice != null && livePrice > 0.0) {
                    append(" • ${CurrencyFormatter.formatPrice(livePrice, quote)}")
                  }
                  if (change24h != null && change24h.isFinite()) {
                    append(" (${CurrencyFormatter.formatSignedPercent(change24h)})")
                  }
                }
                Text(
                  text = subtitle,
                  style = MonoTabularStyle.copy(fontSize = 11.sp),
                  color = TextSecondary, softWrap = true,
                )
              }
              Checkbox(
                checked = checked,
                onCheckedChange = { onTogglePair(pair) },
                colors = CheckboxDefaults.colors(
                  checkedColor = Ema21Cyan,
                  checkmarkColor = ObsidianBg,
                ),
                modifier = Modifier.testTag("asset_sheet_all_checkbox_$pair"),
              )
            }
          }
        }
      }

      Button(
        onClick = onDismiss,
        colors = ButtonDefaults.buttonColors(containerColor = Ema21Cyan, contentColor = ObsidianBg),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
          .fillMaxWidth()
          .height(48.dp)
          .testTag("asset_sheet_done_button"),
      ) {
        Text(
          text = "Selesai ($selectedCount Pair Terpilih)",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        )
      }
    }
  }
}

@Composable
private fun AssetStatusMiniPill(
  label: String,
  accent: Color,
) {
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(50))
      .background(accent.copy(alpha = 0.16f))
      .padding(horizontal = 8.dp, vertical = 2.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = accent,
      maxLines = 1,
    )
  }
}

@Composable
fun ManualPendingResolveConfirmationDialog(
  pendingOrder: PendingOrder,
  onConfirm: (reason: String) -> Unit,
  onDismiss: () -> Unit,
) {
  var reasonText by remember(pendingOrder.clientOrderId) {
    mutableStateOf("Sudah diverifikasi di riwayat bursa; order tidak aktif")
  }
  val quote = pendingOrder.exchange.quoteCurrencyForPair(pendingOrder.pair)
  val nominalText = buildString {
    if (pendingOrder.sentQuoteAmount > 0.0) {
      append(CurrencyFormatter.formatPrice(pendingOrder.sentQuoteAmount, quote))
    }
    if (pendingOrder.sentCoinQty > 0.0) {
      if (isNotEmpty()) append(" · ")
      append("${CurrencyFormatter.formatCoinQty(pendingOrder.sentCoinQty)} koin")
    }
  }.ifBlank { "-" }

  AlertDialog(
    onDismissRequest = onDismiss,
    containerColor = CardSurface,
    title = {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Default.WarningAmber,
          contentDescription = "Peringatan penyelesaian manual order pending",
          tint = AmberSignal,
        )
        Text(
          text = "Selesaikan Order Pending Manual",
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
      }
    },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
          text = "Pastikan Anda sudah memeriksa riwayat order dan saldo di ${pendingOrder.exchange.displayName} sebelum membuka blokir lokal ini. Tindakan ini dicatat ke audit log.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
          softWrap = true,
        )
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
            .padding(10.dp),
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Text(
            text = "${pendingOrder.pair} · ${pendingOrder.side} (${pendingOrder.exchange.displayName})",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Status: ${pendingOrder.status.name}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
            color = AmberSignal,
          )
          Text(
            text = "Client Order ID: ${pendingOrder.clientOrderId}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = TextSecondary,
            softWrap = true,
          )
          Text(
            text = "Nominal/Qty: $nominalText",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = TextSecondary,
          )
          if (pendingOrder.lastMessage.isNotBlank()) {
            Text(
              text = "Catatan: ${pendingOrder.lastMessage}",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
              softWrap = true,
            )
          }
        }
        OutlinedTextField(
          value = reasonText,
          onValueChange = { reasonText = it },
          label = { Text("Alasan Penyelesaian (Wajib)") },
          singleLine = false,
          maxLines = 3,
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = AmberSignal,
            unfocusedBorderColor = BorderSubtle,
            focusedTextColor = TextPrimary,
            unfocusedTextColor = TextPrimary,
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("manual_resolve_pending_reason_input"),
        )
      }
    },
    confirmButton = {
      Button(
        onClick = { onConfirm(reasonText.trim()) },
        enabled = reasonText.isNotBlank(),
        colors = ButtonDefaults.buttonColors(containerColor = AmberSignal, contentColor = ObsidianBg),
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("confirm_manual_resolve_pending_button"),
      ) {
        Text("Konfirmasi Selesai", fontWeight = FontWeight.Bold)
      }
    },
    dismissButton = {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("cancel_manual_resolve_pending_button"),
      ) {
        Text("Batal", color = TextMuted)
      }
    },
  )
}


