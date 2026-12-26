package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudQueue
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ViewCompact
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.bot.BotRiskEvaluator
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.MultiSlotPortfolioManager
import com.example.data.local.ExecutionEngineConfig
import com.example.data.local.ExecutionEngineMode
import com.example.data.local.VpsConnectionStatus
import com.example.data.local.VpsConnectionTestResult
import com.example.data.network.VpsExchangeStatusDto
import com.example.model.AlertSoundProfile
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.Exchange
import com.example.model.LiveApiConnectionStatus
import com.example.model.MomentumAlertSettings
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
import com.example.ui.theme.QuantRadius
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.quantSheetShape
import com.example.util.BotConfigExporter
import com.example.util.CurrencyFormatter
import java.net.URI
import java.util.Locale
import kotlin.math.roundToInt

private enum class SettingsSectionTab(
  val id: String,
  val label: String,
  val searchKeywords: String,
) {
  GENERAL(
    id = "general",
    label = "Umum",
    searchKeywords = "umum preferensi mata uang idr usdt ekspor konfigurasi json backup notifikasi alarm push suara rsi oversold overbought breakout cooldown semua bursa tentang info install apk chrome safari resampling 10m quantpulse quantum pro",
  ),
  EXCHANGE_API(
    id = "exchange_api",
    label = "Bursa & API",
    searchKeywords = "bursa biaya fee pajak ppn pph taker maker manual auto sinkronisasi indodax binance htx vps api url server token x-api-token lokal hp cloud execution engine tes koneksi kredensial",
  ),
  RISK_BOT(
    id = "risk_bot",
    label = "Risiko & Bot",
    searchKeywords = "risiko bot slot batas indodax binance htx risk reward r:r rr spot no_loss_sell 0.80 hard stop loss eksekusi strategi modal drawdown cooldown",
  ),
  APPEARANCE(
    id = "appearance",
    label = "Tampilan",
    searchKeywords = "tampilan kepadatan density compact comfortable tema gelap dark mode oled kontras bahasa indonesia zona waktu wib",
  ),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsModalSheet(
  currentSettings: AppSettings,
  executionConfig: ExecutionEngineConfig = ExecutionEngineConfig(),
  vpsTestResult: VpsConnectionTestResult = VpsConnectionTestResult(),
  isSyncingFees: Boolean,
  onSyncFeesNow: () -> Unit,
  onTestVpsConnection: (vpsBaseUrl: String, apiToken: String) -> Unit = { _, _ -> },
  onTestAlertSound: (AlertSoundProfile) -> Unit,
  onRequestNotificationPermissionIfNeeded: () -> Unit,
  onSaveSettings: (
    customVpsUrl: String,
    apiToken: String,
    executionMode: ExecutionEngineMode,
    autoSyncFees: Boolean,
    manualFeeExchanges: Set<Exchange>,
    customBuyFees: Map<Exchange, Double>,
    customSellFees: Map<Exchange, Double>,
    customMakerBuyFees: Map<Exchange, Double>,
    customMakerSellFees: Map<Exchange, Double>,
    alertSettings: MomentumAlertSettings,
  ) -> Unit,
  onDismiss: () -> Unit,
  botConfig: BotConfig = BotConfig(),
  botExecutionMode: BotExecutionMode = BotExecutionMode.PAPER_SIMULATION,
  liveApiStatusByExchange: Map<Exchange, LiveApiConnectionStatus> = emptyMap(),
  uiDensityMode: UiDensityMode = LocalUiDensityMode.current,
  onUiDensityModeChange: (UiDensityMode) -> Unit = {},
  preferredAllocationPct: Int = 90,
  onPreferredAllocationPctChange: (Int) -> Unit = {},
  hasActiveLiveSpotPositions: Boolean = false,
  hasActivePendingOrders: Boolean = false,
  vpsLastSyncedMillis: Long = 0L,
  vpsConnectionError: String? = null,
  vpsRuntimeMode: String = "unknown",
  vpsRuntimeModeReason: String = "",
  vpsExchangeConnectionStatus: Map<String, VpsExchangeStatusDto> = emptyMap(),
) {
  val context = LocalContext.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  var selectedExecutionMode by remember(executionConfig.executionMode) {
    mutableStateOf(executionConfig.executionMode)
  }
  var customVpsUrl by remember(executionConfig.vpsBaseUrl, currentSettings.customVpsUrl) {
    mutableStateOf(executionConfig.vpsBaseUrl.ifBlank { currentSettings.customVpsUrl })
  }
  var apiToken by remember(executionConfig.vpsApiToken, currentSettings.apiToken) {
    mutableStateOf(executionConfig.vpsApiToken.ifBlank { currentSettings.apiToken })
  }
  var showApiToken by remember { mutableStateOf(false) }
  var autoSyncFees by remember(currentSettings.autoSyncFees) { mutableStateOf(currentSettings.autoSyncFees) }
  var manualFeeExchanges by remember(currentSettings.manualFeeExchanges) {
    mutableStateOf(currentSettings.manualFeeExchanges)
  }

  val initialAlert = currentSettings.alertSettings.sanitized()
  var pushEnabled by remember(initialAlert) { mutableStateOf(initialAlert.pushNotificationsEnabled) }
  var inAppSoundEnabled by remember(initialAlert) { mutableStateOf(initialAlert.inAppSoundEnabled) }
  var soundProfile by remember(initialAlert) { mutableStateOf(initialAlert.soundProfile) }
  var rsiAlertsEnabled by remember(initialAlert) { mutableStateOf(initialAlert.rsiAlertsEnabled) }
  var rsiOversold by remember(initialAlert) { mutableDoubleStateOf(initialAlert.rsiOversoldThreshold) }
  var rsiOverbought by remember(initialAlert) { mutableDoubleStateOf(initialAlert.rsiOverboughtThreshold) }
  var breakoutAlertsEnabled by remember(initialAlert) { mutableStateOf(initialAlert.breakoutAlertsEnabled) }
  var breakoutPct by remember(initialAlert) { mutableDoubleStateOf(initialAlert.priceBreakoutPctThreshold) }
  var cooldownMinutes by remember(initialAlert) { mutableIntStateOf(initialAlert.cooldownMinutes) }
  var monitorAllExchanges by remember(initialAlert) { mutableStateOf(initialAlert.monitorAllExchanges) }

  var selectedDensity by remember(uiDensityMode) { mutableStateOf(uiDensityMode) }

  val buyFeeInputs = remember {
    mutableStateMapOf<Exchange, String>().apply {
      Exchange.entries.forEach { ex -> put(ex, CurrencyFormatter.formatFeePercent(currentSettings.buyFeeFor(ex))) }
    }
  }
  val sellFeeInputs = remember {
    mutableStateMapOf<Exchange, String>().apply {
      Exchange.entries.forEach { ex -> put(ex, CurrencyFormatter.formatFeePercent(currentSettings.sellFeeFor(ex))) }
    }
  }
  val makerBuyFeeInputs = remember {
    mutableStateMapOf<Exchange, String>().apply {
      Exchange.entries.forEach { ex -> put(ex, CurrencyFormatter.formatFeePercent(currentSettings.makerBuyFeeFor(ex))) }
    }
  }
  val makerSellFeeInputs = remember {
    mutableStateMapOf<Exchange, String>().apply {
      Exchange.entries.forEach { ex -> put(ex, CurrencyFormatter.formatFeePercent(currentSettings.makerSellFeeFor(ex))) }
    }
  }

  LaunchedEffect(currentSettings.syncedFeesByExchange, autoSyncFees, manualFeeExchanges) {
    if (autoSyncFees) {
      Exchange.entries.forEach { ex ->
        if (ex !in manualFeeExchanges) {
          val official = currentSettings.feeProfileFor(ex)
          val synced = currentSettings.syncedFeesByExchange[ex]
          buyFeeInputs[ex] = CurrencyFormatter.formatFeePercent(synced?.let { it.takerBuyFeePct + it.buyTaxPct } ?: official.entryCostPct)
          sellFeeInputs[ex] = CurrencyFormatter.formatFeePercent(synced?.let { it.takerSellFeePct + it.sellTaxPct } ?: official.exitCostPct)
          makerBuyFeeInputs[ex] = CurrencyFormatter.formatFeePercent(synced?.let { it.makerBuyFeePct + it.buyTaxPct } ?: official.makerBuyCostPct)
          makerSellFeeInputs[ex] = CurrencyFormatter.formatFeePercent(synced?.let { it.makerSellFeePct + it.sellTaxPct } ?: official.makerSellCostPct)
        }
      }
    }
  }

  var selectedTab by rememberSaveable { mutableStateOf(SettingsSectionTab.GENERAL) }
  var searchQuery by rememberSaveable { mutableStateOf("") }

  val trimmedQuery = searchQuery.trim().lowercase()
  val isSearching = trimmedQuery.isNotEmpty()
  fun shouldShowSection(tab: SettingsSectionTab): Boolean =
    if (isSearching) tab.searchKeywords.contains(trimmedQuery) || tab.label.lowercase().contains(trimmedQuery)
    else selectedTab == tab

  val trimmedVpsUrl = customVpsUrl.trim()
  val vpsUrlError: String? = when {
    selectedExecutionMode != ExecutionEngineMode.VPS_CLOUD -> null
    trimmedVpsUrl.isBlank() -> "URL server VPS wajib diisi saat Mode VPS Cloud dipilih."
    !trimmedVpsUrl.startsWith("http://", ignoreCase = true) && !trimmedVpsUrl.startsWith("https://", ignoreCase = true) ->
      "URL harus diawali https:// atau http:// (cth: https://aistudio-bot.onrender.com)."
    runCatching { URI(trimmedVpsUrl) }.getOrNull()?.host.isNullOrBlank() ->
      "Format host/port URL tidak valid."
    else -> null
  }
  val vpsUrlHttpWarning: String? = if (
    selectedExecutionMode == ExecutionEngineMode.VPS_CLOUD &&
    vpsUrlError == null &&
    trimmedVpsUrl.startsWith("http://", ignoreCase = true)
  ) {
    val host = runCatching { URI(trimmedVpsUrl).host.orEmpty() }.getOrDefault("")
    if (!ExecutionEngineConfig.isLocalVpsHost(host)) {
      "Android memblokir http:// untuk IP LAN/publik ($host). Wajib gunakan https:// agar koneksi aman & diizinkan."
    } else null
  } else null
  val apiTokenWarning: String? = if (
    selectedExecutionMode == ExecutionEngineMode.VPS_CLOUD && apiToken.isBlank()
  ) {
    "Token X-API-Token masih kosong; server VPS berpotensi menolak koneksi (HTTP 401/403)."
  } else null

  val cardPadding = if (selectedDensity == UiDensityMode.COMPACT) 10.dp else 14.dp
  val sectionGap = if (selectedDensity == UiDensityMode.COMPACT) 8.dp else 12.dp

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = QuantColors.surfaceLevel1,
    contentColor = TextPrimary,
    shape = quantSheetShape(),
    dragHandle = {
      Box(
        modifier = Modifier
          .padding(vertical = 10.dp)
          .width(40.dp)
          .height(4.dp)
          .clip(RoundedCornerShape(QuantRadius.pill))
          .background(QuantColors.hairline),
      )
    },
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .navigationBarsPadding()
        .imePadding()
        .padding(horizontal = 16.dp)
        .padding(bottom = 16.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(text = "Pengaturan", style = MaterialTheme.typography.headlineSmall, color = TextPrimary)
        IconButton(
          onClick = onDismiss,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("close_settings_button"),
        ) {
          Icon(imageVector = Icons.Default.Close, contentDescription = "Tutup Pengaturan", tint = TextMuted)
        }
      }

      OutlinedTextField(
        value = searchQuery,
        onValueChange = { searchQuery = it },
        placeholder = {
          Text(
            text = "Cari pengaturan (fee, VPS, risiko, kepadatan, RSI)...",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
          )
        },
        leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null, tint = Ema21Cyan) },
        trailingIcon = {
          if (searchQuery.isNotEmpty()) {
            IconButton(
              onClick = { searchQuery = "" },
              modifier = Modifier.minimumInteractiveComponentSize(),
            ) {
              Icon(imageVector = Icons.Default.Close, contentDescription = "Hapus pencarian", tint = TextMuted)
            }
          }
        },
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyMedium.copy(color = TextPrimary),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = Ema21Cyan,
          unfocusedBorderColor = BorderHighlight,
          focusedContainerColor = ElevatedSurface,
          unfocusedContainerColor = ElevatedSurface,
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("settings_search_input"),
      )

      if (!isSearching) {
        PrimaryTabRow(
          selectedTabIndex = SettingsSectionTab.entries.indexOf(selectedTab),
          containerColor = ElevatedSurface,
          contentColor = Ema21Cyan,
          indicator = {
            TabRowDefaults.PrimaryIndicator(
              modifier = Modifier.tabIndicatorOffset(SettingsSectionTab.entries.indexOf(selectedTab)),
              color = Ema21Cyan,
            )
          },
          divider = { HorizontalDivider(color = BorderSubtle) },
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp)),
        ) {
          SettingsSectionTab.entries.forEach { tab ->
            val active = selectedTab == tab
            Tab(
              selected = active,
              onClick = { selectedTab = tab },
              text = {
                Text(
                  text = tab.label,
                  style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
                    fontSize = 11.5.sp,
                  ),
                  color = if (active) Ema21Cyan else TextSecondary, softWrap = true,
                )
              },
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("settings_tab_${tab.id}"),
            )
          }
        }
      }

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f, fill = false)
          .verticalScroll(rememberScrollState())
          .padding(bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(sectionGap),
      ) {
        if (isSearching && SettingsSectionTab.entries.none { shouldShowSection(it) }) {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .background(ElevatedSurface)
              .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
              .padding(16.dp)
              .testTag("settings_search_empty"),
          ) {
            Text(
              text = "Tidak ada opsi pengaturan cocok dengan \"$searchQuery\".",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
        }

        if (shouldShowSection(SettingsSectionTab.GENERAL)) {
          SettingsGeneralTabContent(
            botConfig = botConfig,
            botExecutionMode = botExecutionMode,
            pushEnabled = pushEnabled,
            inAppSoundEnabled = inAppSoundEnabled,
            soundProfile = soundProfile,
            monitorAllExchanges = monitorAllExchanges,
            rsiAlertsEnabled = rsiAlertsEnabled,
            rsiOversold = rsiOversold,
            rsiOverbought = rsiOverbought,
            breakoutAlertsEnabled = breakoutAlertsEnabled,
            breakoutPct = breakoutPct,
            cooldownMinutes = cooldownMinutes,
            cardPadding = cardPadding,
            onPushChange = { enabled ->
              pushEnabled = enabled
              if (enabled) onRequestNotificationPermissionIfNeeded()
            },
            onInAppSoundChange = { inAppSoundEnabled = it },
            onSoundProfileChange = { soundProfile = it },
            onTestAlertSound = onTestAlertSound,
            onMonitorAllExchangesChange = { monitorAllExchanges = it },
            onRsiAlertsChange = { rsiAlertsEnabled = it },
            onRsiOversoldChange = { rounded ->
              rsiOversold = rounded
              if (rsiOverbought < rounded + 10.0) rsiOverbought = (rounded + 10.0).coerceAtMost(90.0)
            },
            onRsiOverboughtChange = { next ->
              rsiOverbought = next.coerceIn(maxOf(55.0, rsiOversold + 10.0), 90.0)
            },
            onBreakoutAlertsChange = { breakoutAlertsEnabled = it },
            onBreakoutPctChange = { breakoutPct = it },
            onCooldownChange = { cooldownMinutes = it },
          )
        }

        if (shouldShowSection(SettingsSectionTab.EXCHANGE_API)) {
          SettingsExchangeApiTabContent(
            currentSettings = currentSettings,
            selectedExecutionMode = selectedExecutionMode,
            customVpsUrl = customVpsUrl,
            apiToken = apiToken,
            showApiToken = showApiToken,
            vpsUrlError = vpsUrlError,
            vpsUrlHttpWarning = vpsUrlHttpWarning,
            apiTokenWarning = apiTokenWarning,
            vpsTestResult = vpsTestResult,
            autoSyncFees = autoSyncFees,
            manualFeeExchanges = manualFeeExchanges,
            buyFeeInputs = buyFeeInputs,
            sellFeeInputs = sellFeeInputs,
            makerBuyFeeInputs = makerBuyFeeInputs,
            makerSellFeeInputs = makerSellFeeInputs,
            isSyncingFees = isSyncingFees,
            liveApiStatusByExchange = liveApiStatusByExchange,
            cardPadding = cardPadding,
            hasActiveLiveSpotPositions = hasActiveLiveSpotPositions,
            hasActivePendingOrders = hasActivePendingOrders,
            vpsLastSyncedMillis = vpsLastSyncedMillis,
            vpsConnectionError = vpsConnectionError,
            vpsRuntimeMode = vpsRuntimeMode,
            vpsRuntimeModeReason = vpsRuntimeModeReason,
            vpsExchangeConnectionStatus = vpsExchangeConnectionStatus,
            onSelectExecutionMode = { mode ->
              if (mode != ExecutionEngineMode.VPS_CLOUD ||
                ExecutionEngineMode.canSwitchToVpsCloud(hasActiveLiveSpotPositions, hasActivePendingOrders)
              ) {
                selectedExecutionMode = mode
              }
            },
            onVpsUrlChange = { customVpsUrl = it },
            onApiTokenChange = { apiToken = it },
            onToggleShowApiToken = { showApiToken = !showApiToken },
            onTestVpsConnection = { onTestVpsConnection(customVpsUrl, apiToken) },
            onAutoSyncFeesChange = { autoSyncFees = it },
            onSyncFeesNow = onSyncFeesNow,
            onToggleManualExchange = { ex ->
              manualFeeExchanges = if (ex in manualFeeExchanges) manualFeeExchanges - ex else manualFeeExchanges + ex
            },
            onFeeInputChange = { ex, field, value ->
              if (autoSyncFees) manualFeeExchanges = manualFeeExchanges + ex
              when (field) {
                "buy" -> buyFeeInputs[ex] = value
                "sell" -> sellFeeInputs[ex] = value
                "makerBuy" -> makerBuyFeeInputs[ex] = value
                "makerSell" -> makerSellFeeInputs[ex] = value
              }
            },
          )
        }

        if (shouldShowSection(SettingsSectionTab.RISK_BOT)) {
          SettingsRiskBotTabContent(
            botConfig = botConfig,
            botExecutionMode = botExecutionMode,
            currentSettings = currentSettings,
            preferredAllocationPct = preferredAllocationPct,
            onPreferredAllocationPctChange = { pct ->
              UiPreferences.setPreferredAllocationPct(context, pct)
              onPreferredAllocationPctChange(pct)
            },
            cardPadding = cardPadding,
          )
        }

        if (shouldShowSection(SettingsSectionTab.APPEARANCE)) {
          SettingsAppearanceTabContent(
            selectedDensity = selectedDensity,
            cardPadding = cardPadding,
            onSelectDensity = { mode ->
              selectedDensity = mode
              UiPreferences.setUiDensityMode(context, mode)
              onUiDensityModeChange(mode)
            },
          )
        }
        Spacer(modifier = Modifier.height(16.dp))
      }

      Button(
        onClick = {
          val updatedBuyFees = Exchange.entries.associateWith { ex ->
            buyFeeInputs[ex]?.replace(",", ".")?.toDoubleOrNull()?.coerceIn(0.0, 5.0)
              ?: currentSettings.buyFeeFor(ex)
          }
          val updatedSellFees = Exchange.entries.associateWith { ex ->
            sellFeeInputs[ex]?.replace(",", ".")?.toDoubleOrNull()?.coerceIn(0.0, 5.0)
              ?: currentSettings.sellFeeFor(ex)
          }
          val updatedMakerBuyFees = Exchange.entries.associateWith { ex ->
            makerBuyFeeInputs[ex]?.replace(",", ".")?.toDoubleOrNull()?.coerceIn(0.0, 5.0)
              ?: currentSettings.makerBuyFeeFor(ex)
          }
          val updatedMakerSellFees = Exchange.entries.associateWith { ex ->
            makerSellFeeInputs[ex]?.replace(",", ".")?.toDoubleOrNull()?.coerceIn(0.0, 5.0)
              ?: currentSettings.makerSellFeeFor(ex)
          }
          val updatedAlertSettings = MomentumAlertSettings(
            pushNotificationsEnabled = pushEnabled,
            inAppSoundEnabled = inAppSoundEnabled,
            soundProfile = soundProfile,
            rsiAlertsEnabled = rsiAlertsEnabled,
            rsiOversoldThreshold = rsiOversold,
            rsiOverboughtThreshold = rsiOverbought,
            breakoutAlertsEnabled = breakoutAlertsEnabled,
            priceBreakoutPctThreshold = breakoutPct,
            cooldownMinutes = cooldownMinutes,
            monitorAllExchanges = monitorAllExchanges,
          ).sanitized()
          UiPreferences.setUiDensityMode(context, selectedDensity)
          onUiDensityModeChange(selectedDensity)
          onSaveSettings(
            customVpsUrl,
            apiToken,
            selectedExecutionMode,
            autoSyncFees,
            manualFeeExchanges,
            updatedBuyFees,
            updatedSellFees,
            updatedMakerBuyFees,
            updatedMakerSellFees,
            updatedAlertSettings,
          )
        },
        colors = ButtonDefaults.buttonColors(containerColor = BullishEmerald, contentColor = ObsidianBg),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
          .fillMaxWidth()
          .height(50.dp)
          .testTag("save_settings_button"),
      ) {
        Text("Simpan Pengaturan", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
      }
    }
  }
}

@Composable
private fun SettingsGeneralTabContent(
  botConfig: BotConfig,
  botExecutionMode: BotExecutionMode,
  pushEnabled: Boolean,
  inAppSoundEnabled: Boolean,
  soundProfile: AlertSoundProfile,
  monitorAllExchanges: Boolean,
  rsiAlertsEnabled: Boolean,
  rsiOversold: Double,
  rsiOverbought: Double,
  breakoutAlertsEnabled: Boolean,
  breakoutPct: Double,
  cooldownMinutes: Int,
  cardPadding: androidx.compose.ui.unit.Dp,
  onPushChange: (Boolean) -> Unit,
  onInAppSoundChange: (Boolean) -> Unit,
  onSoundProfileChange: (AlertSoundProfile) -> Unit,
  onTestAlertSound: (AlertSoundProfile) -> Unit,
  onMonitorAllExchangesChange: (Boolean) -> Unit,
  onRsiAlertsChange: (Boolean) -> Unit,
  onRsiOversoldChange: (Double) -> Unit,
  onRsiOverboughtChange: (Double) -> Unit,
  onBreakoutAlertsChange: (Boolean) -> Unit,
  onBreakoutPctChange: (Double) -> Unit,
  onCooldownChange: (Int) -> Unit,
) {
  val context = LocalContext.current
  val clipboard = LocalClipboardManager.current
  var exportStatus by remember { mutableStateOf<String?>(null) }
  var guideExpanded by remember { mutableStateOf(false) }

  val saveJsonLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("application/json"),
  ) { uri ->
    if (uri != null) {
      val json = BotConfigExporter.exportSanitizedConfigJson(botConfig, botExecutionMode)
      val saved = runCatching {
        context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray(Charsets.UTF_8)) }
        true
      }.getOrDefault(false)
      exportStatus = if (saved) "Konfigurasi JSON berhasil disimpan tanpa kredensial." else "Gagal menyimpan berkas JSON."
    }
  }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    SettingsGroupHeader("PREFERENSI & EKSPOR", "Mata uang tampilan, konfigurasi aman, dan panduan instalasi.")
    // Preferensi Dasar & Mata Uang Tampilan
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_general_currency_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "Preferensi Dasar & Mata Uang",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      SettingsInfoRow("Mata Uang Bursa Aktif", "${botConfig.targetExchange.displayName} (${botConfig.targetExchange.quoteCurrency})", Ema21Cyan)
      SettingsInfoRow("Mode Eksekusi Bot", botExecutionMode.labelId, if (botExecutionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) AmberSignal else BullishEmerald)
      SettingsInfoRow("Sumber Data Pasar", "API Publik Langsung Bursa", TextPrimary)
    }

    // Ekspor Konfigurasi (BotConfigExporter)
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, Ema21Cyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_export_config_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text(
        text = "Ekspor Konfigurasi Bot (JSON)",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      Text(
        text = "Ekspor parameter strategi, risiko, dan slot dalam format JSON aman tanpa API key, secret, atau token VPS.",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = {
            val json = BotConfigExporter.exportSanitizedConfigJson(botConfig, botExecutionMode)
            clipboard.setText(AnnotatedString(json))
            exportStatus = "JSON konfigurasi disalin ke clipboard (tanpa kredensial)."
          },
          shape = RoundedCornerShape(9.dp),
          border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.7f)),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
          modifier = Modifier
            .weight(1f)
            .minimumInteractiveComponentSize()
            .testTag("settings_copy_config_json_button"),
        ) {
          Icon(imageVector = Icons.Default.ContentCopy, contentDescription = null, tint = Ema21Cyan, modifier = Modifier.size(15.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Salin JSON", style = MaterialTheme.typography.labelMedium, color = Ema21Cyan, maxLines = 1)
        }
        Button(
          onClick = { saveJsonLauncher.launch("quantpulse_config.json") },
          colors = ButtonDefaults.buttonColors(containerColor = Ema21Cyan, contentColor = ObsidianBg),
          shape = RoundedCornerShape(9.dp),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
          modifier = Modifier
            .weight(1f)
            .minimumInteractiveComponentSize()
            .testTag("settings_export_config_json_button"),
        ) {
          Icon(imageVector = Icons.Default.Download, contentDescription = null, modifier = Modifier.size(15.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Simpan File", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1)
        }
      }
      exportStatus?.let { msg ->
        Text(
          text = msg,
          style = MaterialTheme.typography.labelSmall,
          color = BullishEmerald,
          modifier = Modifier.testTag("settings_export_config_status"),
        )
      }
    }

    SettingsGroupHeader("NOTIFIKASI & ALARM", "Push, suara, ambang RSI, breakout, dan jeda ulang anti-spam.")
    // Notifikasi & Alarm Momentum
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, AmberSignal.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("alert_settings_section"),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(imageVector = Icons.Default.NotificationsActive, contentDescription = "Alarm Momentum & RSI", tint = AmberSignal, modifier = Modifier.size(18.dp))
        Column {
          Text("Alarm Push & Suara RSI / Breakout", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
          Text("Notifikasi saat momentum koin melewati ambang batas.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }
      }

      HorizontalDivider(color = BorderSubtle)

      AlertToggleRow(
        title = "Notifikasi Push Prioritas Tinggi",
        subtitle = if (pushEnabled) "Aktif: Banner heads-up & getar saat target tercapai" else "Nonaktif: Hanya tampil di strip aplikasi",
        checked = pushEnabled,
        onCheckedChange = onPushChange,
        testTag = "alert_push_switch",
      )

      AlertToggleRow(
        title = "Suara Alarm Dalam Aplikasi",
        subtitle = if (inAppSoundEnabled) "Profil: ${soundProfile.labelId}" else "Senyap (tanpa bunyi alarm in-app)",
        checked = inAppSoundEnabled,
        onCheckedChange = onInAppSoundChange,
        testTag = "alert_sound_switch",
      )

      if (inAppSoundEnabled) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Profil Suara Alarm", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
          OutlinedButton(
            onClick = { onTestAlertSound(soundProfile) },
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("test_alert_sound_button"),
          ) {
            Icon(imageVector = Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Tes Suara Alarm", tint = Ema21Cyan, modifier = Modifier.size(16.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Tes Suara", style = MaterialTheme.typography.labelMedium, color = Ema21Cyan)
          }
        }
        Row(
          modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          AlertSoundProfile.entries.forEach { profile ->
            FilterChip(
              selected = soundProfile == profile,
              onClick = { onSoundProfileChange(profile) },
              label = { Text(profile.labelId, style = MaterialTheme.typography.labelSmall) },
              colors = FilterChipDefaults.filterChipColors(
                selectedContainerColor = AmberSignalSoft,
                selectedLabelColor = AmberSignal,
                containerColor = CardSurface,
                labelColor = TextSecondary,
              ),
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("sound_profile_${profile.id}"),
            )
          }
        }
      }

      AlertToggleRow(
        title = "Pantau Semua Bursa (Indodax, Binance, HTX)",
        subtitle = if (monitorAllExchanges) "Scanner lintas bursa memicu alarm otomatis" else "Hanya bursa yang sedang dipilih",
        checked = monitorAllExchanges,
        onCheckedChange = onMonitorAllExchangesChange,
        testTag = "alert_all_exchanges_switch",
      )

      HorizontalDivider(color = BorderSubtle)

      AlertToggleRow(
        title = "Alarm Ambang RSI(14)",
        subtitle = "Picu saat RSI <= ${rsiOversold.toInt()} (Oversold) atau >= ${rsiOverbought.toInt()} (Overbought)",
        checked = rsiAlertsEnabled,
        onCheckedChange = onRsiAlertsChange,
        testTag = "alert_rsi_switch",
      )

      AnimatedVisibility(visible = rsiAlertsEnabled) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Batas Bawah RSI Oversold", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Text("<= ${rsiOversold.toInt()}", style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = BullishEmerald)
          }
          Slider(
            value = rsiOversold.toFloat(),
            onValueChange = { onRsiOversoldChange(kotlin.math.round(it.toDouble()).coerceIn(15.0, 45.0)) },
            valueRange = 15f..45f,
            colors = SliderDefaults.colors(thumbColor = BullishEmerald, activeTrackColor = BullishEmerald, inactiveTrackColor = CardSurface),
            modifier = Modifier.testTag("alert_rsi_oversold_slider"),
          )
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Batas Atas RSI Overbought", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Text(">= ${rsiOverbought.toInt()}", style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = AmberSignal)
          }
          Slider(
            value = rsiOverbought.toFloat(),
            onValueChange = { onRsiOverboughtChange(kotlin.math.round(it.toDouble())) },
            valueRange = 55f..85f,
            colors = SliderDefaults.colors(thumbColor = AmberSignal, activeTrackColor = AmberSignal, inactiveTrackColor = CardSurface),
            modifier = Modifier.testTag("alert_rsi_overbought_slider"),
          )
        }
      }

      AlertToggleRow(
        title = "Alarm Breakout & Lonjakan Harga",
        subtitle = "Picu saat gerak cepat >= ${String.format(Locale.US, "%.1f%%", breakoutPct)} atau tembus Resistance",
        checked = breakoutAlertsEnabled,
        onCheckedChange = onBreakoutAlertsChange,
        testTag = "alert_breakout_switch",
      )

      AnimatedVisibility(visible = breakoutAlertsEnabled) {
        Column {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("Ambang Breakout Harga (%)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Text("+/- ${String.format(Locale.US, "%.1f%%", breakoutPct)}", style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = Ema21Cyan)
          }
          Slider(
            value = breakoutPct.toFloat(),
            onValueChange = { onBreakoutPctChange((kotlin.math.round(it * 2.0) / 2.0).coerceIn(1.0, 15.0)) },
            valueRange = 1.0f..15.0f,
            colors = SliderDefaults.colors(thumbColor = Ema21Cyan, activeTrackColor = Ema21Cyan, inactiveTrackColor = CardSurface),
            modifier = Modifier.testTag("alert_breakout_pct_slider"),
          )
        }
      }

      Text("Jeda Ulang Alarm (Cooldown Anti-Spam)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        listOf(1, 3, 5, 15, 30).forEach { mins ->
          FilterChip(
            selected = cooldownMinutes == mins,
            onClick = { onCooldownChange(mins) },
            label = { Text("${mins}m", style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold)) },
            colors = FilterChipDefaults.filterChipColors(
              selectedContainerColor = BullishEmeraldSoft,
              selectedLabelColor = BullishEmerald,
              containerColor = CardSurface,
              labelColor = TextSecondary,
            ),
            modifier = Modifier.minimumInteractiveComponentSize().testTag("alert_cooldown_${mins}m"),
          )
        }
      }
    }

    // Tentang & Panduan APK
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_about_card"),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(imageVector = Icons.Default.Info, contentDescription = "Tentang QuantPulse", tint = Ema21Cyan, modifier = Modifier.size(18.dp))
        Text("QuantPulse", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = TextPrimary)
      }
      Text(
        text = "Terminal analitik dan eksekusi bot kripto lintas bursa (Indodax IDR, Binance & HTX USDT) dengan Closed-Candle Verification, Fee/Pajak Riil, serta Profit-Only Exit Guard.",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
        .clickable { guideExpanded = !guideExpanded }
        .padding(cardPadding)
        .testTag("vps_guide_accordion"),
    ) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.weight(1f)) {
          Icon(imageVector = Icons.Default.InstallMobile, contentDescription = null, tint = AmberSignal, modifier = Modifier.size(18.dp))
          Text("Panduan Install Manual APK & Stabilitas HP", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
        }
        Icon(imageVector = if (guideExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null, tint = TextMuted)
      }
      AnimatedVisibility(visible = guideExpanded) {
        Column(modifier = Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          HorizontalDivider(color = BorderSubtle)
          GuideItem("Install Manual APK di HP Android", "Unduh/salin berkas APK ke HP Android lalu buka lewat File Manager. Aktifkan 'Izinkan dari sumber ini' jika diminta.")
          GuideItem("Izin Notifikasi & Baterai (Bot Latar Belakang)", "Izinkan notifikasi pada Android 13+ dan atur Penghemat Baterai QuantPulse ke 'Tidak Dibatasi'. Android 15+ tetap dapat menghentikan layanan dataSync; posisi tidak terlindungi saat itu.")
          GuideItem("Resampling Candle 10m", "Candle 10m dibangun otomatis dari 5m (atau 1m pada Indodax) secara real-time.")
        }
      }
    }
  }
}

@Composable
private fun SettingsExchangeApiTabContent(
  currentSettings: AppSettings,
  selectedExecutionMode: ExecutionEngineMode,
  customVpsUrl: String,
  apiToken: String,
  showApiToken: Boolean,
  vpsUrlError: String?,
  vpsUrlHttpWarning: String?,
  apiTokenWarning: String?,
  vpsTestResult: VpsConnectionTestResult,
  autoSyncFees: Boolean,
  manualFeeExchanges: Set<Exchange>,
  buyFeeInputs: Map<Exchange, String>,
  sellFeeInputs: Map<Exchange, String>,
  makerBuyFeeInputs: Map<Exchange, String>,
  makerSellFeeInputs: Map<Exchange, String>,
  isSyncingFees: Boolean,
  liveApiStatusByExchange: Map<Exchange, LiveApiConnectionStatus>,
  cardPadding: androidx.compose.ui.unit.Dp,
  hasActiveLiveSpotPositions: Boolean = false,
  hasActivePendingOrders: Boolean = false,
  vpsLastSyncedMillis: Long = 0L,
  vpsConnectionError: String? = null,
  vpsRuntimeMode: String = "unknown",
  vpsRuntimeModeReason: String = "",
  vpsExchangeConnectionStatus: Map<String, VpsExchangeStatusDto> = emptyMap(),
  onSelectExecutionMode: (ExecutionEngineMode) -> Unit,
  onVpsUrlChange: (String) -> Unit,
  onApiTokenChange: (String) -> Unit,
  onToggleShowApiToken: () -> Unit,
  onTestVpsConnection: () -> Unit,
  onAutoSyncFeesChange: (Boolean) -> Unit,
  onSyncFeesNow: () -> Unit,
  onToggleManualExchange: (Exchange) -> Unit,
  onFeeInputChange: (Exchange, String, String) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    SettingsGroupHeader("KONEKSI & EKSEKUSI", "Status API bursa, mode mesin bot, dan konfigurasi server VPS.")
    // Ringkasan Status Koneksi API & Kredensial Bursa
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_api_status_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(imageVector = Icons.Default.Security, contentDescription = null, tint = BullishEmerald, modifier = Modifier.size(18.dp))
        Text("Status Koneksi API Bursa", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = TextPrimary)
      }
      Exchange.entries.forEach { ex ->
        val status = liveApiStatusByExchange[ex]
        val connected = status?.isConnected == true
        val statusLabel = when {
          status?.hasForbiddenWithdrawOrTransferPermission == true -> "Izin Ditolak"
          connected && status.isVerifiedTradeOnly -> "Terhubung · Trade-Only (" +
            (if (status.permissionVerification == com.example.model.PermissionVerification.VERIFIED_BY_API) "API" else "Atestasi") + ")"
          connected -> "Terhubung"
          else -> "Belum Terhubung"
        }
        val statusColor = when {
          status?.hasForbiddenWithdrawOrTransferPermission == true -> BearishRose
          connected -> BullishEmerald
          else -> TextMuted
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
          Column(modifier = Modifier.weight(1f)) {
            Text(ex.displayName, style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold), color = TextPrimary)
            val keyMask = status?.maskedApiKey.orEmpty()
            if (keyMask.isNotBlank()) {
              Text("Key: $keyMask", style = MonoTabularStyle.copy(fontSize = 11.sp), color = TextSecondary)
            }
          }
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(6.dp))
              .background(statusColor.copy(alpha = 0.14f))
              .padding(horizontal = 8.dp, vertical = 4.dp),
          ) {
            Text(statusLabel, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = statusColor)
          }
        }
      }
      Text(
        text = "Gunakan API Key Spot tanpa izin Withdraw/Transfer. Kredensial disimpan terenkripsi di perangkat.",
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
      )
    }

    // Mode Mesin Bot (Execution Engine: Lokal HP vs VPS Cloud 24/7)
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(
          width = 1.dp,
          color = if (selectedExecutionMode == ExecutionEngineMode.VPS_CLOUD) Ema21Cyan.copy(alpha = 0.65f) else BullishEmerald.copy(alpha = 0.55f),
          shape = RoundedCornerShape(12.dp),
        )
        .padding(cardPadding)
        .testTag("execution_engine_settings_section"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text("Mode Mesin Bot (Execution Engine)", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = TextPrimary)
      Text("Pilih eksekusi lokal di HP atau server VPS 24/7 (Paper penuh, Live Spot bila kredensial env VPS aktif, atau Pemantauan Saja).", style = MaterialTheme.typography.bodySmall, color = TextSecondary)

      ExecutionEngineMode.entries.forEach { mode ->
        val isSelected = selectedExecutionMode == mode
        val isDisabled = mode == ExecutionEngineMode.VPS_CLOUD &&
          !ExecutionEngineMode.canSwitchToVpsCloud(hasActiveLiveSpotPositions, hasActivePendingOrders)
        val accent = if (mode == ExecutionEngineMode.VPS_CLOUD) Ema21Cyan else BullishEmerald
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(if (isSelected) accent.copy(alpha = 0.12f) else CardSurface)
            .border(1.dp, if (isSelected) accent else BorderSubtle, RoundedCornerShape(10.dp))
            .clickable(enabled = !isDisabled) { onSelectExecutionMode(mode) }
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .minimumInteractiveComponentSize()
            .testTag("execution_mode_${mode.id}"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          RadioButton(
            selected = isSelected,
            enabled = !isDisabled,
            onClick = { onSelectExecutionMode(mode) },
            colors = RadioButtonDefaults.colors(selectedColor = accent, unselectedColor = TextMuted),
          )
          Icon(
            imageVector = if (mode == ExecutionEngineMode.VPS_CLOUD) Icons.Default.CloudQueue else Icons.Default.PhoneAndroid,
            contentDescription = mode.titleId,
            tint = if (isDisabled) TextMuted else if (isSelected) accent else TextSecondary,
            modifier = Modifier.size(20.dp),
          )
          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
              text = mode.titleId,
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
              color = if (isDisabled) TextMuted else TextPrimary,
            )
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(accent.copy(alpha = if (isDisabled) 0.08f else 0.18f))
                .padding(horizontal = 6.dp, vertical = 2.dp),
            ) {
              Text(
                text = mode.badgeLabel,
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (isDisabled) TextMuted else accent,
                maxLines = 1,
                softWrap = false,
              )
            }
            Text(mode.descriptionId, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            if (isDisabled) {
              Text(
                ExecutionEngineMode.vpsSwitchBlockReason(hasActiveLiveSpotPositions, hasActivePendingOrders)
                  ?: ExecutionEngineMode.VPS_SWITCH_BLOCKED_LIVE_OPEN_MSG,
                style = MaterialTheme.typography.bodySmall,
                color = AmberSignal,
              )
            }
          }
        }
      }

      AnimatedVisibility(visible = selectedExecutionMode == ExecutionEngineMode.VPS_CLOUD) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CardSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .padding(10.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text("Konfigurasi Server VPS Python FastAPI", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold), color = Ema21Cyan)
          OutlinedTextField(
            value = customVpsUrl,
            onValueChange = onVpsUrlChange,
            label = { Text("URL Server VPS") },
            placeholder = { Text("https://aistudio-bot.onrender.com") },
            isError = vpsUrlError != null,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            textStyle = MonoTabularStyle.copy(fontSize = 13.sp, color = TextPrimary),
            colors = OutlinedTextFieldDefaults.colors(
              focusedBorderColor = if (vpsUrlError != null) BearishRose else Ema21Cyan,
              unfocusedBorderColor = if (vpsUrlError != null) BearishRose else BorderHighlight,
              errorBorderColor = BearishRose,
              focusedContainerColor = ElevatedSurface,
              unfocusedContainerColor = ElevatedSurface,
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().testTag("settings_base_url_input"),
          )
          if (vpsUrlError != null || vpsUrlHttpWarning != null) {
            Text(
              text = vpsUrlError ?: vpsUrlHttpWarning.orEmpty(),
              style = MaterialTheme.typography.labelSmall,
              color = if (vpsUrlError != null) BearishRose else AmberSignal,
              modifier = Modifier.testTag("settings_vps_url_validation"),
            )
          }
          OutlinedTextField(
            value = apiToken,
            onValueChange = onApiTokenChange,
            label = { Text("API Secret Token (X-API-Token)") },
            placeholder = { Text("Masukkan token rahasia server VPS") },
            isError = apiTokenWarning != null,
            singleLine = true,
            visualTransformation = if (showApiToken) VisualTransformation.None else PasswordVisualTransformation(),
            trailingIcon = {
              IconButton(onClick = onToggleShowApiToken, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(
                  imageVector = if (showApiToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                  contentDescription = if (showApiToken) "Sembunyikan token" else "Tampilkan token",
                  tint = TextMuted,
                )
              }
            },
            textStyle = MonoTabularStyle.copy(fontSize = 13.sp, color = TextPrimary),
            colors = OutlinedTextFieldDefaults.colors(
              focusedBorderColor = if (apiTokenWarning != null) AmberSignal else Ema21Cyan,
              unfocusedBorderColor = if (apiTokenWarning != null) AmberSignal else BorderHighlight,
              errorBorderColor = AmberSignal,
              focusedContainerColor = ElevatedSurface,
              unfocusedContainerColor = ElevatedSurface,
            ),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth().testTag("settings_token_input"),
          )
          if (apiTokenWarning != null) {
            Text(
              text = apiTokenWarning,
              style = MaterialTheme.typography.labelSmall,
              color = AmberSignal,
              modifier = Modifier.testTag("settings_api_token_validation"),
            )
          }
          val isTesting = vpsTestResult.status == VpsConnectionStatus.TESTING
          OutlinedButton(
            onClick = onTestVpsConnection,
            enabled = !isTesting,
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
            border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.75f)),
            modifier = Modifier.fillMaxWidth().minimumInteractiveComponentSize().testTag("test_vps_connection_button"),
          ) {
            if (isTesting) {
              CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Ema21Cyan, strokeWidth = 2.dp)
              Spacer(modifier = Modifier.width(8.dp))
              Text("Menghubungkan / Bangun...", style = MaterialTheme.typography.labelLarge)
            } else {
              Icon(imageVector = Icons.Default.WifiTethering, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(8.dp))
              Text("Uji Koneksi VPS", style = MaterialTheme.typography.labelLarge)
            }
          }
          val effectiveStatus = when {
            vpsTestResult.status == VpsConnectionStatus.TESTING -> VpsConnectionStatus.TESTING
            vpsTestResult.status != VpsConnectionStatus.IDLE -> vpsTestResult.status
            vpsConnectionError != null -> VpsConnectionStatus.FAILED
            vpsLastSyncedMillis > 0L -> VpsConnectionStatus.CONNECTED
            else -> VpsConnectionStatus.IDLE
          }
          val effectiveMessage = when {
            vpsTestResult.status == VpsConnectionStatus.TESTING ->
              vpsTestResult.message.ifBlank { "Menghubungkan / Bangun..." }
            vpsTestResult.status != VpsConnectionStatus.IDLE -> vpsTestResult.message
            vpsConnectionError != null -> vpsConnectionError
            vpsLastSyncedMillis > 0L -> "Terhubung ke server VPS."
            else -> "Belum ada hasil ping. Tekan \"Uji Koneksi VPS\" untuk memeriksa koneksi."
          }
          val statusColor = when (effectiveStatus) {
            VpsConnectionStatus.CONNECTED -> BullishEmerald
            VpsConnectionStatus.FAILED -> BearishRose
            VpsConnectionStatus.TESTING -> Ema21Cyan
            VpsConnectionStatus.IDLE -> TextMuted
          }
          val statusLabel = when (effectiveStatus) {
            VpsConnectionStatus.IDLE -> "Terputus"
            else -> effectiveStatus.labelId
          }
          val lastPingLabel = if (vpsLastSyncedMillis > 0L) {
            "Ping terakhir: ${com.example.util.CurrencyFormatter.formatWibTimestamp(vpsLastSyncedMillis)}"
          } else {
            "Ping terakhir: Belum ada"
          }
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(8.dp))
              .background(statusColor.copy(alpha = 0.12f))
              .border(1.dp, statusColor.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
              .padding(horizontal = 10.dp, vertical = 8.dp)
              .testTag("vps_connection_test_status"),
            verticalArrangement = Arrangement.spacedBy(3.dp),
          ) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
              Text(
                text = "Status: $statusLabel",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = statusColor,
              )
              vpsTestResult.latencyMs?.let {
                Text(
                  text = "Latency: $it ms",
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = statusColor,
                )
              }
            }
            Text(
              text = lastPingLabel,
              style = MonoTabularStyle.copy(fontSize = 11.sp),
              color = TextSecondary,
              modifier = Modifier.testTag("vps_last_ping_timestamp"),
            )
            if (effectiveMessage.isNotBlank()) {
              Text(
                text = effectiveMessage,
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
              )
            }
          }
          val isVpsProvenOk = effectiveStatus == VpsConnectionStatus.CONNECTED
          val runtimeDisplayLabel = HeaderBadgePolicy.vpsRuntimeModeDisplayLabel(
            vpsRuntimeMode = vpsRuntimeMode,
            isVpsConnected = isVpsProvenOk,
          )
          val runtimeAccent = when {
            !isVpsProvenOk -> BearishRose
            vpsRuntimeMode == "live_full" -> BullishEmerald
            vpsRuntimeMode == "paper_full" -> Ema21Cyan
            else -> AmberSignal
          }
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(8.dp))
              .background(runtimeAccent.copy(alpha = 0.10f))
              .border(1.dp, runtimeAccent.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
              .padding(horizontal = 10.dp, vertical = 8.dp)
              .testTag("vps_runtime_status_card"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = "Status Eksekusi VPS",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
              Text(
                text = runtimeDisplayLabel,
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = runtimeAccent,
              )
            }
            if (vpsRuntimeMode == "live_blocked_no_credentials" || !isVpsProvenOk) {
              val warnText = if (!isVpsProvenOk) {
                "Peringatan: VPS belum terhubung; eksekusi live VPS tidak aktif."
              } else {
                "Peringatan: ${vpsRuntimeModeReason.ifBlank { "Eksekusi Live VPS diblokir (kredensial env atau ENABLE_LIVE_VPS_EXECUTION belum aktif)." }}"
              }
              Text(
                text = warnText,
                style = MaterialTheme.typography.labelSmall,
                color = AmberSignal,
              )
            } else if (vpsRuntimeModeReason.isNotBlank()) {
              Text(
                text = vpsRuntimeModeReason,
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
            }
            if (vpsExchangeConnectionStatus.isNotEmpty()) {
              HorizontalDivider(color = BorderSubtle)
              Exchange.entries.forEach { ex ->
                val exStatus = vpsExchangeConnectionStatus[ex.displayName.uppercase()]
                  ?: vpsExchangeConnectionStatus[ex.id.uppercase()]
                  ?: vpsExchangeConnectionStatus[ex.name]
                if (exStatus != null) {
                  val configured = exStatus.configured == true
                  val circuitOpen = exStatus.circuitOpen == true
                  val exColor = when {
                    circuitOpen -> BearishRose
                    configured -> BullishEmerald
                    else -> TextMuted
                  }
                  val exText = when {
                    circuitOpen -> "Circuit Terbuka (${exStatus.consecutiveFailures ?: 0}x)"
                    configured -> "Env API Siap"
                    else -> "Env API Belum Ada"
                  }
                  Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                  ) {
                    Text(ex.displayName, style = MaterialTheme.typography.labelSmall, color = TextPrimary)
                    Text(exText, style = MonoTabularStyle.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = exColor)
                  }
                }
              }
            }
          }
        }
      }
    }

    SettingsGroupHeader("BIAYA & PAJAK", "Sinkronisasi tarif taker/maker per bursa dan mode edit manual.")
    // Biaya & Pajak Bursa (Indodax, Binance, HTX)
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
        .padding(cardPadding),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text("Otomatis Update Biaya Buy & Sell", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
          Text(
            text = if (autoSyncFees) "Auto-sync aktif dari API publik/akun Trade-Only." else "Manual: Gunakan angka biaya yang Anda isi.",
            style = MaterialTheme.typography.bodySmall,
            color = if (autoSyncFees) BullishEmerald else AmberSignal,
          )
        }
        Switch(
          checked = autoSyncFees,
          onCheckedChange = onAutoSyncFeesChange,
          colors = SwitchDefaults.colors(checkedThumbColor = ObsidianBg, checkedTrackColor = BullishEmerald, uncheckedThumbColor = TextSecondary, uncheckedTrackColor = CardSurface),
          modifier = Modifier.testTag("auto_sync_fees_switch"),
        )
      }

      OutlinedButton(
        onClick = onSyncFeesNow,
        enabled = !isSyncingFees,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
        border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.7f)),
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("sync_fees_now_button"),
      ) {
        if (isSyncingFees) {
          CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Ema21Cyan, strokeWidth = 2.dp)
          Spacer(modifier = Modifier.width(8.dp))
          Text("Menyinkronkan Biaya Live...", style = MaterialTheme.typography.labelLarge)
        } else {
          Icon(imageVector = Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(8.dp))
          Text("Sinkronkan Biaya Live Sekarang", style = MaterialTheme.typography.labelLarge)
        }
      }

      Exchange.entries.forEach { ex ->
        val profile = currentSettings.feeProfileFor(ex)
        val isManualEx = !autoSyncFees || (ex in manualFeeExchanges)
        val buyText = buyFeeInputs[ex] ?: CurrencyFormatter.formatFeePercent(profile.entryCostPct)
        val sellText = sellFeeInputs[ex] ?: CurrencyFormatter.formatFeePercent(profile.exitCostPct)
        val makerBuyText = makerBuyFeeInputs[ex] ?: CurrencyFormatter.formatFeePercent(profile.makerBuyCostPct)
        val makerSellText = makerSellFeeInputs[ex] ?: CurrencyFormatter.formatFeePercent(profile.makerSellCostPct)
        val parsedBuy = buyText.replace(",", ".").toDoubleOrNull()?.coerceIn(0.0, 5.0) ?: profile.entryCostPct
        val parsedSell = sellText.replace(",", ".").toDoubleOrNull()?.coerceIn(0.0, 5.0) ?: profile.exitCostPct
        val parsedMakerBuy = makerBuyText.replace(",", ".").toDoubleOrNull()?.coerceIn(0.0, 5.0) ?: profile.makerBuyCostPct
        val parsedMakerSell = makerSellText.replace(",", ".").toDoubleOrNull()?.coerceIn(0.0, 5.0) ?: profile.makerSellCostPct
        val effectiveRoundTrip = parsedBuy + parsedSell
        val timeBadge = if (profile.lastUpdatedMillis > 0L) CurrencyFormatter.formatWibTimestamp(profile.lastUpdatedMillis) else "PRO Terkini"

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CardSurface)
            .border(1.dp, if (isManualEx) AmberSignal.copy(alpha = 0.55f) else BorderSubtle, RoundedCornerShape(10.dp))
            .padding(10.dp),
          verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
              Text(ex.displayName, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = TextPrimary)
              Text(
                text = if (isManualEx) "Edit Manual All-In aktif" else if (profile.isAutoSynced) "Auto Terkini • $timeBadge" else "Tarif Standar",
                style = MaterialTheme.typography.labelSmall,
                color = if (isManualEx) AmberSignal else BullishEmerald,
              )
            }
            Box(
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(7.dp))
                .background(if (isManualEx) AmberSignalSoft else BullishEmeraldSoft)
                .border(1.dp, if (isManualEx) AmberSignal else BullishEmerald, RoundedCornerShape(7.dp))
                .clickable(enabled = autoSyncFees) { onToggleManualExchange(ex) }
                .padding(horizontal = 10.dp, vertical = 8.dp)
                .testTag("toggle_manual_fee_${ex.id}"),
            ) {
              Text(
                text = if (!autoSyncFees) "MANUAL GLOBAL" else if (isManualEx) "EDIT MANUAL ✓" else "AUTO · UBAH?",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (isManualEx) AmberSignal else BullishEmerald,
              )
            }
          }
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FeeEditField("Taker Beli (%)", buyText, { onFeeInputChange(ex, "buy", it) }, isManualEx, Modifier.weight(1f).testTag("fee_buy_input_${ex.id}"))
            FeeEditField("Taker Jual (%)", sellText, { onFeeInputChange(ex, "sell", it) }, isManualEx, Modifier.weight(1f).testTag("fee_sell_input_${ex.id}"))
          }
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FeeEditField("Maker Beli (%)", makerBuyText, { onFeeInputChange(ex, "makerBuy", it) }, isManualEx, Modifier.weight(1f).testTag("fee_maker_buy_input_${ex.id}"))
            FeeEditField("Maker Jual (%)", makerSellText, { onFeeInputChange(ex, "makerSell", it) }, isManualEx, Modifier.weight(1f).testTag("fee_maker_sell_input_${ex.id}"))
          }
          Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(
              text = if (ex == Exchange.INDODAX && !isManualEx) {
                "PRO IDR: Srv ${CurrencyFormatter.formatFeePercent(profile.buyServiceFeePct)}% + Bursa ${CurrencyFormatter.formatFeePercent(profile.buyBourseFeePct)}% • PPh Jual ${CurrencyFormatter.formatFeePercent(profile.sellTaxPct)}%"
              } else {
                "Maker ${CurrencyFormatter.formatFeePercent(parsedMakerBuy)}%/${CurrencyFormatter.formatFeePercent(parsedMakerSell)}% • ${if (isManualEx) "Custom" else profile.sourceLabel}"
              },
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
              modifier = Modifier.weight(1f),
            )
            Text("RT ${CurrencyFormatter.formatFeePercent(effectiveRoundTrip)}%", style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = AmberSignal)
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsRiskBotTabContent(
  botConfig: BotConfig,
  botExecutionMode: BotExecutionMode,
  currentSettings: AppSettings,
  preferredAllocationPct: Int,
  onPreferredAllocationPctChange: (Int) -> Unit,
  cardPadding: androidx.compose.ui.unit.Dp,
) {
  val feeProfile = currentSettings.feeProfileFor(botConfig.targetExchange)
  val rrSummary = remember(botConfig, feeProfile) {
    BotRiskEvaluator.computeRiskRewardSummary(
      stopLossPct = botConfig.stopLossPercent,
      takeProfitPct = botConfig.takeProfitPercent,
      feeProfile = feeProfile,
      orderCapital = botConfig.orderCapital,
      antiCutlossEnabled = botConfig.isProfitOnlyGuardActive,
    )
  }

  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    SettingsGroupHeader("ALOKASI & BATAS SLOT", "Rasio modal default, kapasitas slot bursa, dan parameter eksekusi.")
    // Default Rasio Alokasi Modal (Slider 40%–90%)
    val pctTicks = listOf(40, 50, 60, 70, 80, 90)
    val safePct = preferredAllocationPct.coerceIn(40, 90)
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, Ema21Cyan.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_allocation_ratio_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Default Rasio Alokasi Modal",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
          modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Ema21Cyan.copy(alpha = 0.16f))
            .border(1.dp, Ema21Cyan.copy(alpha = 0.5f), RoundedCornerShape(50))
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .testTag("settings_allocation_value_badge"),
        ) {
          Text(
            text = "$safePct%",
            style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
        }
      }
      Text(
        text = "Geser untuk mengatur persentase default saldo (40%–90%) yang dibagi rata ke seluruh slot aktif (${100 - safePct}% tersimpan sebagai cadangan fee & slippage).",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Slider(
          value = safePct.toFloat(),
          onValueChange = { raw ->
            onPreferredAllocationPctChange(raw.roundToInt().coerceIn(40, 90))
          },
          valueRange = 40f..90f,
          colors = SliderDefaults.colors(
            thumbColor = Ema21Cyan,
            activeTrackColor = Ema21Cyan,
            inactiveTrackColor = BorderSubtle,
          ),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_allocation_slider"),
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
                .background(if (active) Ema21Cyan.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
                .clickable { onPreferredAllocationPctChange(pct) }
                .padding(horizontal = 2.dp, vertical = 4.dp)
                .testTag("settings_allocation_pct_$pct"),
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
      SettingsInfoRow("Rasio Aktif / Cadangan", "$safePct% dipakai · ${100 - safePct}% cadangan", Ema21Cyan)
    }

    // Batas Slot per Bursa
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_slot_limits_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(imageVector = Icons.Default.Tune, contentDescription = null, tint = Ema21Cyan, modifier = Modifier.size(18.dp))
        Text("Batas Slot per Bursa", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = TextPrimary)
      }
      Exchange.entries.forEach { ex ->
        val rec = MultiSlotPortfolioManager.recommendedMaxSlotsForExchange(ex)
        SettingsInfoRow(
          label = ex.displayName,
          value = "Rekomendasi $rec · Maks ${MultiSlotPortfolioManager.ABSOLUTE_MAX_SLOTS}",
          valueColor = if (ex == botConfig.targetExchange) Ema21Cyan else TextPrimary,
        )
      }
      SettingsInfoRow("Slot Aktif Saat Ini", "${botConfig.maxOpenPositions} slot (${botConfig.activePairs.size} pair)", BullishEmerald)
    }

    // Ringkasan Risk:Reward & Parameter Eksekusi
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_risk_reward_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text("Parameter Risk:Reward & Eksekusi Aktif", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = TextPrimary)
      SettingsInfoRow("Strategi & Timeframe", "${botConfig.strategy.name} · ${botConfig.entryTimeframe.labelId}", TextPrimary)
      SettingsInfoRow("Modal per Order", CurrencyFormatter.formatPrice(botConfig.orderCapital, botConfig.targetExchange.quoteCurrency), Ema21Cyan)
      SettingsInfoRow("SL / TP Konfigurasi", "-${String.format(Locale.US, "%.2f%%", botConfig.stopLossPercent)} / +${String.format(Locale.US, "%.2f%%", botConfig.takeProfitPercent)}", AmberSignal)
      SettingsInfoRow(
        label = "Rasio Risk:Reward (Bersih)",
        value = if (rrSummary.isAntiCutlossRiskUnbounded) "Tidak Terbatas (Hold Profit)" else "1 : ${String.format(Locale.US, "%.2f", rrSummary.riskRewardRatio)}",
        valueColor = if (rrSummary.isAntiCutlossRiskUnbounded) AmberSignal else BullishEmerald,
      )
      if (rrSummary.riskDisclosureNote.isNotBlank()) {
        Text(rrSummary.riskDisclosureNote, style = MaterialTheme.typography.labelSmall, color = AmberSignal)
      }
      HorizontalDivider(color = BorderSubtle)
      SettingsInfoRow("Batas Rugi Harian", "${String.format(Locale.US, "%.1f%%", botConfig.maxDailyLossPercent)}", BearishRose)
      SettingsInfoRow("Stop Berturut-turut & Jeda", "${botConfig.maxConsecutiveLosses}x loss · ${botConfig.lossCooldownMinutes}m", TextPrimary)
      SettingsInfoRow("Mode Akun Bot", botExecutionMode.labelId, if (botExecutionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) AmberSignal else BullishEmerald)
    }

    SettingsGroupHeader("KEAMANAN SPOT", "Lantai profit bersih NO_LOSS_SELL dan proteksi posisi.")
    // Aturan Keamanan Spot
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, BullishEmerald.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_spot_safety_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(imageVector = Icons.Default.Shield, contentDescription = null, tint = BullishEmerald, modifier = Modifier.size(18.dp))
        Text("Aturan Keamanan Spot", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = TextPrimary)
      }
      SettingsInfoRow("Spot NO_LOSS_SELL Floor", "+${String.format(Locale.US, "%.2f%%", MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT)} Net (Terkunci)", BullishEmerald)
      Text(
        text = "Mode Spot menolak penjualan rugi di bawah Best_Bid + fee/pajak + lantai net +0,80%.",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      SettingsInfoRow(
        label = "Status Guard Saat Ini",
        value = when {
          botConfig.isSpotNoLossLocked -> "Permanen di Spot · NO_LOSS_SELL Aktif"
          botConfig.isProfitOnlyGuardActive -> "NO_LOSS_SELL Aktif"
          else -> "Standar SL/TP"
        },
        valueColor = if (botConfig.isProfitOnlyGuardActive) BullishEmerald else TextSecondary,
      )
      SettingsInfoRow(
        label = "Mode Bursa",
        value = "Spot-Only",
        valueColor = BullishEmerald,
      )
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsAppearanceTabContent(
  selectedDensity: UiDensityMode,
  cardPadding: androidx.compose.ui.unit.Dp,
  onSelectDensity: (UiDensityMode) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
    SettingsGroupHeader("TAMPILAN & BAHASA", "Kepadatan antarmuka, tema gelap institusional, dan zona waktu audit.")
    // Sakelar Kepadatan Tampilan (Compact vs Comfortable)
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, Ema21Cyan.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_density_card"),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(imageVector = Icons.Default.ViewCompact, contentDescription = null, tint = Ema21Cyan, modifier = Modifier.size(18.dp))
        Text("Kepadatan Tampilan", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = TextPrimary)
      }
      Text(
        text = "Pilih kepadatan spasi kartu dan baris data. Disimpan otomatis di preferensi tampilan lokal tanpa mengubah konfigurasi bot.",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      SingleChoiceSegmentedButtonRow(
        modifier = Modifier
          .fillMaxWidth()
          .testTag("settings_density_segmented_row"),
      ) {
        UiDensityMode.entries.forEachIndexed { index, mode ->
          val active = selectedDensity == mode
          SegmentedButton(
            selected = active,
            onClick = { onSelectDensity(mode) },
            shape = SegmentedButtonDefaults.itemShape(index = index, count = UiDensityMode.entries.size),
            colors = SegmentedButtonDefaults.colors(
              activeContainerColor = Ema21Cyan.copy(alpha = 0.2f),
              activeContentColor = Ema21Cyan,
              activeBorderColor = Ema21Cyan,
              inactiveContainerColor = CardSurface,
              inactiveContentColor = TextSecondary,
              inactiveBorderColor = BorderSubtle,
            ),
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .testTag("settings_density_${mode.id}"),
          ) {
            Text(
              text = mode.label,
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold),
            )
          }
        }
      }
      Text(
        text = selectedDensity.description,
        style = MaterialTheme.typography.labelSmall,
        color = Ema21Cyan,
      )
    }

    // Tema, Bahasa & Zona Waktu
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
        .padding(cardPadding)
        .testTag("settings_appearance_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(imageVector = Icons.Default.DarkMode, contentDescription = "Tema Gelap Institusional", tint = Ema21Cyan, modifier = Modifier.size(18.dp))
        Text("Tampilan, Tema & Bahasa", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = TextPrimary)
      }
      Text(
        text = "Mode Gelap Institusional (ObsidianBg) dikunci sebagai kalibrasi standar QuantPulse agar grafik candlestick, indikator EMA/BB, dan kontras angka PnL tetap tajam.",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
      HorizontalDivider(color = BorderSubtle)
      SettingsInfoRow("Bahasa Antarmuka", "Indonesia (ID)", BullishEmerald)
      SettingsInfoRow("Zona Waktu Audit", "WIB (UTC+7)", Ema21Cyan)
    }
  }
}

@Composable
private fun SettingsGroupHeader(title: String, subtitle: String? = null) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(top = 4.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp),
      color = Ema21Cyan,
      softWrap = true,
    )
    if (subtitle != null) {
      Text(
        text = subtitle,
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
        softWrap = true,
      )
    }
  }
}

@Composable
private fun SettingsInfoRow(
  label: String,
  value: String,
  valueColor: androidx.compose.ui.graphics.Color,
) {
  Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary, softWrap = true)
    Text(value, style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold), color = valueColor, softWrap = true)
  }
}

@Composable
private fun AlertToggleRow(
  title: String,
  subtitle: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit,
  testTag: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(text = title, style = MaterialTheme.typography.labelLarge, color = TextPrimary)
      Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
    Spacer(modifier = Modifier.width(8.dp))
    Switch(
      checked = checked,
      onCheckedChange = onCheckedChange,
      colors = SwitchDefaults.colors(
        checkedThumbColor = ObsidianBg,
        checkedTrackColor = BullishEmerald,
        uncheckedThumbColor = TextSecondary,
        uncheckedTrackColor = CardSurface,
      ),
      modifier = Modifier.testTag(testTag),
    )
  }
}

@Composable
private fun GuideItem(title: String, body: String) {
  Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
    RegisteredText(text = title, style = MaterialTheme.typography.labelLarge, color = Ema21Cyan)
    RegisteredText(text = body, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
  }
}

@Composable
private fun FeeEditField(
  label: String,
  value: String,
  onValueChange: (String) -> Unit,
  enabled: Boolean,
  modifier: Modifier = Modifier,
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    enabled = enabled,
    label = { Text(label, style = MaterialTheme.typography.labelMedium) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    textStyle = MonoTabularStyle.copy(fontSize = 13.sp, color = if (enabled) TextPrimary else TextSecondary),
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = Ema21Cyan,
      unfocusedBorderColor = BorderHighlight,
      disabledBorderColor = BorderSubtle,
      focusedContainerColor = ElevatedSurface,
      unfocusedContainerColor = ElevatedSurface,
      disabledContainerColor = ElevatedSurface.copy(alpha = 0.6f),
      disabledTextColor = TextSecondary,
      disabledLabelColor = TextMuted,
    ),
    shape = RoundedCornerShape(8.dp),
    modifier = modifier,
  )
}
