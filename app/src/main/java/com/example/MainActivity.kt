package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Calculate
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.UiErrorClassifier
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.model.BotExecutionMode
import com.example.model.LiveStopChoice
import com.example.model.MainTab
import com.example.service.BotTradingForegroundService
import com.example.service.CriticalAlertNotifier
import com.example.ui.QuantPulseUiState
import com.example.ui.QuantPulseViewModel
import com.example.ui.components.CommandPaletteDialog
import com.example.ui.components.ExchangeFeeEditorModalSheet
import com.example.ui.components.ExchangePolicyMonitorModalSheet
import com.example.ui.components.HeaderBadgePolicy
import com.example.ui.components.LiveTopAltcoinTickerStrip
import com.example.ui.components.RegisteredText
import androidx.compose.runtime.CompositionLocalProvider
import com.example.ui.components.LocalUiDensityMode
import com.example.ui.components.SettingsModalSheet
import com.example.ui.components.TradingGlossarySheet
import com.example.ui.components.UiPreferences
import com.example.ui.components.UniversalCoinPickerDialog
import com.example.ui.screens.BotSafetyConfirmationDialog
import com.example.ui.screens.bot.LiveStopOptionsDialog
import com.example.ui.screens.BotTradingScreen
import com.example.ui.screens.FeeCalculatorScreen
import com.example.ui.screens.MarketAnalysisScreen
import com.example.ui.screens.VirtualWalletModalDialog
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
import com.example.ui.theme.QuantPulseTheme
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.CurrencyFormatter

class MainActivity : ComponentActivity() {
  private var pendingAlertTarget by mutableStateOf<Pair<String, String>?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    extractAlertTarget(intent)?.let { pendingAlertTarget = it }
    enableEdgeToEdge()
    setContent {
      QuantPulseTheme {
        QuantPulseApp(
          pendingAlertTarget = pendingAlertTarget,
          onConsumedAlertTarget = { pendingAlertTarget = null },
        )
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    extractAlertTarget(intent)?.let { pendingAlertTarget = it }
  }

  private fun extractAlertTarget(intent: Intent?): Pair<String, String>? {
    val ex = intent?.getStringExtra(CriticalAlertNotifier.EXTRA_ALERT_EXCHANGE) ?: return null
    val pair = intent.getStringExtra(CriticalAlertNotifier.EXTRA_ALERT_PAIR) ?: return null
    return ex to pair
  }
}

@Composable
fun QuantPulseApp(
  pendingAlertTarget: Pair<String, String>? = null,
  onConsumedAlertTarget: () -> Unit = {},
) {
  val context = LocalContext.current
  val app = context.applicationContext as QuantPulseApplication
  val viewModel: QuantPulseViewModel = viewModel(
    viewModelStoreOwner = app,
    factory = app.defaultViewModelProviderFactory,
  )
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }
  val notificationPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
    onResult = { granted ->
      // Ensure foreground service notification updates only in LOCAL_DEVICE mode
      val currentState = viewModel.uiState.value
      if (!currentState.executionConfig.isVpsCloud && currentState.botState.isRunning) {
        BotTradingForegroundService.startOrSync(app)
      }
      if (!granted) {
        viewModel.showFeedbackMessage("Izin notifikasi ditolak — alarm tetap muncul di strip layar & suara in-app.")
      }
    },
  )

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        viewModel.onAppForegrounded()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(uiState.isRuntimeHydrated, pendingAlertTarget) {
    val target = pendingAlertTarget
    if (uiState.isRuntimeHydrated && target != null) {
      viewModel.openPairFromAlertIntent(target.first, target.second)
      onConsumedAlertTarget()
    }
  }

  val hasActiveLiveOrders = uiState.botState.openPositions.any { it.isLiveOrder }
  val hasActivePendingOrders = uiState.botState.pendingOrders.any { it.isActive }
  LaunchedEffect(
    uiState.isRuntimeHydrated,
    uiState.botState.isRunning,
    uiState.botState.executionMode,
    uiState.executionConfig.isVpsCloud,
    hasActiveLiveOrders,
    hasActivePendingOrders,
  ) {
    if (uiState.isRuntimeHydrated) {
      val shouldStopForVps = uiState.executionConfig.isVpsCloud &&
        com.example.data.local.ExecutionEngineMode.shouldStopForegroundServiceForVps(
          hasActiveLiveSpotPositions = hasActiveLiveOrders,
          hasActivePendingOrders = hasActivePendingOrders,
        )
      if (shouldStopForVps || (!uiState.executionConfig.isVpsCloud && !uiState.botState.isRunning && !hasActiveLiveOrders && !hasActivePendingOrders)) {
        BotTradingForegroundService.stop(app)
      } else {
        BotTradingForegroundService.startOrSync(app)
      }
    }
  }

  LaunchedEffect(uiState.snackbarMessage) {
    val msg = uiState.snackbarMessage
    if (msg != null) {
      snackbarHostState.showSnackbar(msg)
      viewModel.consumeSnackbar()
    }
  }

  BackHandler(enabled = uiState.selectedTab != MainTab.ANALYSIS) {
    viewModel.selectTab(MainTab.ANALYSIS)
  }

  var glossarySheetQuery by rememberSaveable { mutableStateOf<String?>(null) }
  var showCommandPalette by rememberSaveable { mutableStateOf(false) }
  var uiDensityMode by remember { mutableStateOf(UiPreferences.getUiDensityMode(context)) }
  var preferredAllocationPct by remember { mutableStateOf(UiPreferences.getPreferredAllocationPct(context)) }

  CompositionLocalProvider(LocalUiDensityMode provides uiDensityMode) {
  BoxWithConstraints(
    modifier = Modifier
      .fillMaxSize()
      .background(ObsidianBg),
  ) {
    val useNavigationRail = maxWidth >= 600.dp

    val isLiveBotMode = uiState.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val activePositionsBadge = uiState.botState.openPositions.count { it.isLiveOrder == isLiveBotMode }
    val activeAlarmsBadge = uiState.marketMovementAlarms.size

    Row(modifier = Modifier.fillMaxSize()) {
      if (useNavigationRail) {
        QuantPulseNavigationRail(
          selectedTab = uiState.selectedTab,
          isLiveBotMode = isLiveBotMode,
          alarmsBadgeCount = activeAlarmsBadge,
          openPositionsBadgeCount = activePositionsBadge,
          onSelectTab = viewModel::selectTab,
        )
      }

      Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = ObsidianBg,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = {
          SnackbarHost(hostState = snackbarHostState) { data ->
            Snackbar(
              snackbarData = data,
              containerColor = ElevatedSurface,
              contentColor = TextPrimary,
              actionColor = Ema21Cyan,
              dismissActionContentColor = TextSecondary,
              shape = RoundedCornerShape(12.dp),
              modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .border(1.dp, BorderHighlight, RoundedCornerShape(12.dp)),
            )
          }
        },
        topBar = {
          Column {
            QuantPulseTopHeader(
              uiState = uiState,
              onRefresh = viewModel::manualRefresh,
              onOpenPolicyMonitor = viewModel::openPolicyMonitor,
              onOpenGlossary = { glossarySheetQuery = "" },
              onOpenCommandPalette = { showCommandPalette = true },
              onOpenSettings = viewModel::openSettings,
              onOpenAllScanner = viewModel::openCoinPicker,
            )
            LiveTopAltcoinTickerStrip(
              exchange = uiState.selectedExchange,
              selectedPair = uiState.selectedPair,
              scanSnapshot = uiState.activeFullMarketScan(),
              isScanning = uiState.isScanningFullMarket,
              autoAltcoinMode = uiState.botState.config.autoAltcoinMode,
              orchestratorDecision = uiState.orchestratorDecision,
              onSelectAltcoin = { ex, pair ->
                viewModel.selectAltcoinFromRadar(exchange = ex, symbol = pair, applyToBot = false)
              },
              onOpenAllScanner = viewModel::openCoinPicker,
              activeBotPairs = (
                uiState.botState.openPositions.map { it.pair } +
                  uiState.botState.config.activePairs
                ).distinct(),
            )
          }
        },
        bottomBar = {
          if (!useNavigationRail) {
            QuantPulseBottomBar(
              selectedTab = uiState.selectedTab,
              isLiveBotMode = isLiveBotMode,
              alarmsBadgeCount = activeAlarmsBadge,
              openPositionsBadgeCount = activePositionsBadge,
              onSelectTab = viewModel::selectTab,
            )
          }
        },
      ) { innerPadding ->
        Column(
          modifier = Modifier
            .fillMaxSize()
            .padding(innerPadding),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          AnimatedVisibility(
            visible = uiState.executionConfig.isVpsCloud && uiState.vpsConnectionError != null,
          ) {
            VpsConnectionWarningBanner(
              errorMessage = uiState.vpsConnectionError.orEmpty(),
              onRetryConnection = viewModel::retryVpsConnection,
              onSwitchToLocalMode = viewModel::switchToLocalFallbackMode,
              modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 840.dp)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            )
          }

          Box(
            modifier = Modifier
              .fillMaxSize()
              .widthIn(max = 840.dp),
          ) {
            when (uiState.selectedTab) {
              MainTab.ANALYSIS -> MarketAnalysisScreen(
                uiState = uiState,
                onSelectExchange = viewModel::selectExchange,
                onOpenCoinPicker = viewModel::openCoinPicker,
                onSelectScannerOpportunity = viewModel::selectScannerOpportunity,
                onSelectScannerTimeframe = viewModel::selectScannerTimeframe,
                onRefreshScanner = viewModel::refreshMomentumScannerNow,
                onSelectMovementAlarm = viewModel::openPairFromMovementAlarm,
                onDismissMovementAlarm = viewModel::dismissMarketMovementAlarm,
                onOpenAlertSettings = viewModel::openSettings,
                onSelectMacroTf = viewModel::selectMacroTimeframe,
                onSelectChartTf = viewModel::selectChartTimeframe,
                onSelectChartIndicatorMode = viewModel::selectChartIndicatorMode,
                onSelectMarketMakerSide = viewModel::selectMarketMakerSide,
                onUpdateMarketMakerEntryPrice = viewModel::updateMarketMakerEntryPrice,
                onUseMarketMakerBuyPriceForSell = viewModel::applyMarketMakerPriceToSellMode,
                isLiveMode = uiState.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
                makerGateEnabled = com.example.data.bot.MakerFirstLiveGate.ENABLED,
                pendingBuyByLevel = com.example.ui.components.AntriBuyUiMapper.pendingByLevel(
                  pendings = uiState.botState.pendingOrders,
                  exchange = uiState.selectedExchange,
                  pair = uiState.selectedPair,
                ).byLevel,
                duplicateLevels = com.example.ui.components.AntriBuyUiMapper.pendingByLevel(
                  pendings = uiState.botState.pendingOrders,
                  exchange = uiState.selectedExchange,
                  pair = uiState.selectedPair,
                ).duplicateLevels,
                onPlaceAntriBuy = viewModel::placeAntriBuyOrder,
                onCancelAntriBuy = viewModel::cancelAntriBuyOrder,
                onApplyOpportunityToBot = viewModel::applyAnalysisOpportunityToBot,
                onArmDefensiveCapitulationBot = viewModel::armDefensiveCapitulationFromNoTrade,
                onOpenBottomFishingCalculator = {
                  viewModel.openBottomFishingCalculatorForActiveMarket(fromBotTab = false)
                },
                onOpenFeeEditor = viewModel::openFeeEditor,
                onSyncFeesNow = { viewModel.syncAllExchangeFees(showFeedback = true) },
                onRetry = viewModel::manualRefresh,
                onRefreshAltcoinRadar = {
                  viewModel.refreshFullMarketAltcoinScreenerNow(uiState.selectedExchange, forceRefresh = true)
                },
                onTargetAltcoinInBot = { ex, pair ->
                  viewModel.selectAltcoinFromRadar(exchange = ex, symbol = pair, applyToBot = true)
                },
                onUpdateManualRrRatio = viewModel::updateManualRrRatio,
                onResetManualRrRatio = viewModel::resetManualRrRatio,
              )
              MainTab.BOT_TRADING -> BotTradingScreen(
                uiState = uiState,
                onSelectExecutionMode = viewModel::selectBotExecutionMode,
                onVerifyLiveApiKey = viewModel::verifyAndSaveLiveApiKey,
                onClearLiveApiKey = viewModel::clearLiveApiKey,
                onOpenWalletModal = viewModel::openWalletModal,
                onRequestToggleBot = viewModel::requestBotToggle,
                onSelectBotExchange = viewModel::selectBotTargetExchange,
                onSelectStrategy = viewModel::selectScalpingStrategy,
                onSwitchToBearishDefensive = viewModel::switchToBearishDefensiveStrategy,
                onApplySpotBuyLowPreset = viewModel::applyIndodaxSpotBuyLowSellHighPreset,
                onSaveBotConfig = viewModel::saveBotConfig,
                onManualPaperBuy = viewModel::triggerManualPaperBuyOnLivePrice,
                onClosePositionNow = viewModel::closePositionNow,
                onRefreshLiveHoldings = { viewModel.refreshLiveSpotHoldings(showFeedback = true) },
                onReconcilePendingOrders = { viewModel.reconcilePendingOrdersNow() },
                onManualResolvePendingOrder = viewModel::manuallyResolvePendingOrder,
                onAdoptExternalTrade = viewModel::adoptExternalTrade,
                onIgnoreExternalTrade = viewModel::ignoreExternalTrade,
                onOpenPolicyMonitor = viewModel::openPolicyMonitor,
                onCheckPoliciesNow = { viewModel.checkAllExchangePolicies(showFeedback = true) },
                onOpenFeeEditor = viewModel::openFeeEditor,
                onRefreshAdvisory = { viewModel.refreshBotAdvisoryAnalysisIfNeeded(force = true) },
                onApplyRecommendedStrategy = viewModel::applyRecommendedBotStrategy,
                onFeedbackMessage = viewModel::showFeedbackMessage,
                onSelectBotMonitorPair = viewModel::selectBotMonitorPair,
                onSelectBotChartTimeframe = viewModel::selectBotChartTimeframe,
                onOpenBotLiveScreen = viewModel::openBotLiveTradingScreen,
                onCloseBotLiveScreen = viewModel::closeBotLiveTradingScreen,
                onApplyWalletPreset = viewModel::applyVirtualWalletPreset,
                onResetSimulation = viewModel::resetPaperSimulationNow,
                onOpenBottomFishingCalculator = {
                  viewModel.openBottomFishingCalculatorForActiveMarket(fromBotTab = true)
                },
                onToggleNoLossSell = viewModel::toggleNoLossSellMode,
                onToggleAutoAltcoinMode = viewModel::toggleAutoAltcoinMode,
                onSetBotSelectionMode = viewModel::setBotSelectionMode,
                onToggleBotActivePair = viewModel::toggleBotActivePair,
                onAddBotActivePairs = viewModel::addBotActivePairs,
                onRemoveBotActivePair = viewModel::removeBotActivePair,
                onResetBotActivePairs = viewModel::resetBotActivePairs,
                onAutoAllocateBotCapital = viewModel::autoAllocateBotCapital,
                onAutoAllocateBotCapitalWithPct = viewModel::autoAllocateBotCapitalWithPct,
                preferredAllocationPct = preferredAllocationPct,
                onPreferredAllocationPctChange = { preferredAllocationPct = it },
                onOpenAllMarketScanner = viewModel::openCoinPicker,
                onRefreshAltcoinRadar = { ex ->
                  viewModel.refreshFullMarketAltcoinScreenerNow(ex, forceRefresh = true)
                },
                onPickTop7Radar = viewModel::pickTop7RadarPairs,
                onRequestEmergencyForceClose = viewModel::requestEmergencyForceClose,
                onConfirmEmergencyForceClose = viewModel::confirmEmergencyForceClose,
                onDismissEmergencyForceClose = viewModel::dismissEmergencyForceClose,
                onConsumeBotNavigationRequest = viewModel::consumeBotNavigationRequest,
                onEmergencyStopVps = { viewModel.emergencyStopVpsBot() },
              )
              MainTab.FEE_CALCULATOR -> FeeCalculatorScreen(
                uiState = uiState,
                onSelectExchange = viewModel::selectCalculatorExchange,
                onSelectPair = viewModel::selectCalculatorPair,
                onSelectSubMode = viewModel::selectCalculatorSubMode,
                onSyncFromLiveMarket = viewModel::syncCalculatorFromLiveMarket,
                onFillBuyWithLivePrice = viewModel::fillCalculatorBuyWithLivePrice,
                onBuyPriceChange = viewModel::updateCalculatorBuyPrice,
                onSellPriceChange = viewModel::updateCalculatorSellPrice,
                onApplySellGainPct = viewModel::applyCalculatorSellGainPercent,
                onApplyBreakEvenPrice = viewModel::applyCalculatorBreakEvenPrice,
                onSelectAmountMode = viewModel::selectCalculatorAmountMode,
                onAmountChange = viewModel::updateCalculatorAmount,
                onApplyAmountPreset = viewModel::applyCalculatorAmountPreset,
                onSelectBuyOrderType = viewModel::selectCalculatorBuyOrderType,
                onSelectSellOrderType = viewModel::selectCalculatorSellOrderType,
                onToggleCustomFees = viewModel::toggleCalculatorCustomFees,
                onCustomBuyFeeChange = viewModel::updateCalculatorCustomBuyFee,
                onCustomSellFeeChange = viewModel::updateCalculatorCustomSellFee,
                onResetInputs = viewModel::resetCalculatorInputs,
                onOpenFeeEditor = viewModel::openFeeEditor,
                onSyncBottomFishingFromMarket = {
                  viewModel.syncBottomFishingFromMarket(showToast = true)
                },
                onBottomFishingLivePriceChange = viewModel::updateBottomFishingLivePrice,
                onBottomFishingBudgetChange = viewModel::updateBottomFishingBudget,
                onApplyBottomFishingBudgetPreset = viewModel::applyBottomFishingBudgetPreset,
                onSelectBottomFishingSeverity = viewModel::selectBottomFishingSeverity,
                onToggleBottomFishingUseMaker = viewModel::toggleBottomFishingUseMaker,
                onAuditBottomFishingTier = viewModel::applyBottomFishingTierToProfitCalculator,
                onRunHistoricalBacktest = viewModel::runHistoricalBacktestSimulation,
              )
            }
          }
        }
      }
    }
  }

  val pendingToggle = uiState.pendingBotToggleTarget
  val liveStopWithExposure = pendingToggle == false &&
    uiState.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
    (uiState.botState.openPositions.any { it.isLiveOrder } ||
      uiState.botState.pendingFvgOrders.isNotEmpty())
  if (pendingToggle != null) {
    if (liveStopWithExposure) {
      LiveStopOptionsDialog(
        botState = uiState.botState,
        settings = uiState.settings,
        onPauseHold = { viewModel.confirmLiveStop(LiveStopChoice.PAUSE_HOLD) },
        onCancelPending = { viewModel.confirmLiveStop(LiveStopChoice.CANCEL_PENDING) },
        onEmergencySell = { viewModel.confirmLiveStop(LiveStopChoice.EMERGENCY_SELL) },
        onDismiss = viewModel::dismissBotToggleDialog,
      )
    } else {
      BotSafetyConfirmationDialog(
        targetRunning = pendingToggle,
        botState = uiState.botState,
        settings = uiState.settings,
        isVpsCloud = uiState.executionConfig.isVpsCloud,
        vpsRuntimeMode = uiState.vpsRuntimeMode,
        vpsRuntimeModeReason = uiState.vpsRuntimeModeReason,
        onConfirm = {
          if (pendingToggle && !uiState.executionConfig.isVpsCloud && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
              context,
              Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
              notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
          }
          viewModel.confirmBotToggle()
        },
        onDismiss = viewModel::dismissBotToggleDialog,
      )
    }
  }

  if (uiState.isWalletModalOpen) {
    VirtualWalletModalDialog(
      wallets = uiState.botState.wallets,
      onSaveWallets = viewModel::saveWalletBalances,
      onDismiss = viewModel::closeWalletModal,
      allowReset = uiState.botState.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      isSaving = uiState.isSavingWalletBalances,
      errorMessage = uiState.walletModalError,
      onClearError = viewModel::clearWalletModalError,
    )
  }

  if (uiState.isCoinPickerOpen) {
    UniversalCoinPickerDialog(
      exchange = uiState.selectedExchange,
      selectedPair = uiState.selectedPair,
      availablePairs = uiState.availablePairsByExchange[uiState.selectedExchange] ?: uiState.selectedExchange.pairs,
      onSelectPair = viewModel::selectPair,
      onDismiss = viewModel::closeCoinPicker,
      fullMarketScan = uiState.activeFullMarketScan(),
      isScanningFullMarket = uiState.isScanningFullMarket,
      autoAltcoinMode = uiState.botState.config.autoAltcoinMode,
      orchestratorDecision = uiState.orchestratorDecision,
      onToggleAutoAltcoinMode = viewModel::toggleAutoAltcoinMode,
      onSelectAltcoinFromRadar = viewModel::selectAltcoinFromRadar,
      onRefreshFullMarketScanner = {
        viewModel.refreshFullMarketAltcoinScreenerNow(uiState.selectedExchange, forceRefresh = true)
      },
    )
  }

  val feeEditorEx = uiState.feeEditorExchange
  if (feeEditorEx != null) {
    ExchangeFeeEditorModalSheet(
      initialExchange = feeEditorEx,
      currentSettings = uiState.settings,
      activePairForExchange = { ex ->
        when {
          ex == uiState.selectedExchange -> uiState.selectedPair
          ex == uiState.botState.config.targetExchange ->
            uiState.botState.config.activePairs.firstOrNull() ?: ex.pairs.first()
          else -> ex.pairs.first()
        }
      },
      isSyncingFees = uiState.isSyncingFees,
      onSyncNow = { viewModel.syncAllExchangeFees(showFeedback = true) },
      onSaveExchangeFees = viewModel::saveExchangeCustomFees,
      onResetExchangeToLatest = viewModel::resetExchangeFeesToLatest,
      onDismiss = viewModel::closeFeeEditor,
    )
  }

  if (uiState.isSettingsOpen) {
    SettingsModalSheet(
      currentSettings = uiState.settings,
      executionConfig = uiState.executionConfig,
      vpsTestResult = uiState.vpsTestResult,
      isSyncingFees = uiState.isSyncingFees,
      onSyncFeesNow = { viewModel.syncAllExchangeFees(showFeedback = true) },
      onTestVpsConnection = viewModel::testVpsConnection,
      onTestAlertSound = viewModel::testAlertSound,
      onRequestNotificationPermissionIfNeeded = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
          ) == PackageManager.PERMISSION_GRANTED
          if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
          }
        }
      },
      onSaveSettings = viewModel::saveSettings,
      onDismiss = viewModel::closeSettings,
      botConfig = uiState.botState.config,
      botExecutionMode = uiState.botState.executionMode,
      liveApiStatusByExchange = uiState.liveApiStatusByExchange,
      uiDensityMode = uiDensityMode,
      onUiDensityModeChange = { uiDensityMode = it },
      preferredAllocationPct = preferredAllocationPct,
      onPreferredAllocationPctChange = { preferredAllocationPct = it },
      hasActiveLiveSpotPositions = hasActiveLiveOrders,
      hasActivePendingOrders = hasActivePendingOrders,
      vpsLastSyncedMillis = uiState.vpsLastSyncedMillis,
      vpsConnectionError = uiState.vpsConnectionError,
      vpsRuntimeMode = uiState.vpsRuntimeMode,
      vpsRuntimeModeReason = uiState.vpsRuntimeModeReason,
      vpsExchangeConnectionStatus = uiState.vpsExchangeConnectionStatus,
    )
  }

  if (uiState.isPolicyModalOpen) {
    ExchangePolicyMonitorModalSheet(
      snapshotsByExchange = uiState.policySnapshotsByExchange,
      announcementsByExchange = uiState.policyAnnouncementsByExchange,
      alerts = uiState.policyAlerts,
      feeProfileFor = { ex ->
        val pairForEx = when {
          ex == uiState.selectedExchange -> uiState.selectedPair
          ex == uiState.botState.config.targetExchange ->
            uiState.botState.config.activePairs.firstOrNull() ?: ex.pairs.first()
          else -> ex.pairs.first()
        }
        uiState.settings.feeProfileFor(ex, pairForEx)
      },
      isCheckingPolicy = uiState.isCheckingPolicy,
      onCheckAllNow = { viewModel.checkAllExchangePolicies(showFeedback = true) },
      onMarkAllRead = viewModel::markAllPolicyAlertsRead,
      onClearAlerts = viewModel::clearPolicyAlerts,
      onDismiss = viewModel::closePolicyMonitor,
    )
  }
  if (showCommandPalette) {
    CommandPaletteDialog(
      onGoAnalysis = { viewModel.selectTab(MainTab.ANALYSIS) },
      onGoBot = { viewModel.selectTab(MainTab.BOT_TRADING) },
      onGoBotPositions = {
        viewModel.navigateToBotSection(com.example.ui.screens.bot.BotDeepLinkTarget.POSITIONS)
      },
      onGoBotLogs = {
        viewModel.navigateToBotSection(com.example.ui.screens.bot.BotDeepLinkTarget.LOGS)
      },
      onGoBotRiskSettings = {
        viewModel.navigateToBotSection(com.example.ui.screens.bot.BotDeepLinkTarget.RISK_SETTINGS)
      },
      onGoBotApi = {
        viewModel.navigateToBotSection(com.example.ui.screens.bot.BotDeepLinkTarget.API)
      },
      onGoCalculator = { viewModel.selectTab(MainTab.FEE_CALCULATOR) },
      onOpenCoinPicker = viewModel::openCoinPicker,
      onOpenGlossary = { q -> glossarySheetQuery = q },
      onOpenSettings = viewModel::openSettings,
      onDismiss = { showCommandPalette = false },
    )
  }

  glossarySheetQuery?.let { initialQ ->
    TradingGlossarySheet(
      initialQuery = initialQ,
      onDismiss = { glossarySheetQuery = null },
    )
  }
  } // End CompositionLocalProvider
}

@Composable
private fun QuantPulseTopHeader(
  uiState: QuantPulseUiState,
  onRefresh: () -> Unit,
  onOpenPolicyMonitor: () -> Unit,
  onOpenGlossary: () -> Unit,
  onOpenCommandPalette: () -> Unit,
  onOpenSettings: () -> Unit,
  onOpenAllScanner: () -> Unit,
) {
  val activeExchange = when (uiState.selectedTab) {
    MainTab.ANALYSIS -> uiState.selectedExchange
    MainTab.BOT_TRADING -> uiState.botState.config.targetExchange
    MainTab.FEE_CALCULATOR -> uiState.calculatorExchange
  }

  val spinTransition = rememberInfiniteTransition(label = "refresh_spin")
  val rotation by spinTransition.animateFloat(
    initialValue = 0f,
    targetValue = if (uiState.isRefreshing) 360f else 0f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 700, easing = LinearEasing),
    ),
    label = "refresh_rotation",
  )

  val pulseAlpha by spinTransition.animateFloat(
    initialValue = 1f,
    targetValue = 0.3f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 850),
      repeatMode = RepeatMode.Reverse,
    ),
    label = "live_dot_pulse",
  )

  val updatedWib = uiState.marketAnalysis?.updatedAtMillis?.let {
    CurrencyFormatter.formatWibTimestamp(it)
  } ?: "Menghubungkan..."

  Surface(color = CardSurface, tonalElevation = 2.dp) {
    Column(modifier = Modifier.statusBarsPadding()) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Image(
          painter = painterResource(id = R.drawable.quantpulse_icon_fg_1796485913415),
          contentDescription = "Quantum ® Pro",
          contentScale = ContentScale.Crop,
          modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp)),
        )
        Text(
          text = "QuantPulse",
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold, fontSize = 14.sp),
          color = TextPrimary,
          maxLines = 1,
          softWrap = false,
          modifier = Modifier
            .weight(1f)
            .padding(start = 8.dp),
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
          IconButton(
            onClick = onOpenGlossary,
            modifier = Modifier.size(40.dp).testTag("header_glossary_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.MenuBook,
              contentDescription = "Glosarium Trading",
              tint = Ema21Cyan,
            )
          }

          IconButton(
            onClick = onOpenCommandPalette,
            modifier = Modifier.size(40.dp).testTag("header_command_palette_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Search,
              contentDescription = "Pintasan Cepat",
              tint = TextPrimary,
            )
          }

          val unreadPolicies = uiState.unreadPolicyAlertsCount
          IconButton(
            onClick = onOpenPolicyMonitor,
            modifier = Modifier.size(40.dp).testTag("header_policy_button"),
          ) {
            BadgedBox(
              badge = {
                if (unreadPolicies > 0) {
                  Badge(
                    containerColor = BearishRose,
                    contentColor = TextPrimary,
                  ) {
                    Text(
                      text = if (unreadPolicies > 9) "9+" else unreadPolicies.toString(),
                      fontSize = 10.sp,
                      fontWeight = FontWeight.Bold,
                    )
                  }
                }
              },
            ) {
              Icon(
                imageVector = Icons.Default.Policy,
                contentDescription = "Monitor Kebijakan Exchange",
                tint = if (unreadPolicies > 0) AmberSignal else TextPrimary,
              )
            }
          }

          IconButton(
            onClick = onRefresh,
            modifier = Modifier.size(40.dp).testTag("header_refresh_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Refresh,
              contentDescription = "Muat Ulang",
              tint = TextPrimary,
              modifier = Modifier.rotate(if (uiState.isRefreshing) rotation else 0f),
            )
          }

          IconButton(
            onClick = onOpenSettings,
            modifier = Modifier.size(40.dp).testTag("header_settings_button"),
          ) {
            Icon(
              imageVector = Icons.Default.Settings,
              contentDescription = "Pengaturan",
              tint = TextPrimary,
            )
          }
        }
      }

      // Full-width status strip: never squeezed by the action icons.
      @OptIn(ExperimentalLayoutApi::class)
      FlowRow(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp)
          .padding(bottom = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        // Header and the bot price/chart must read the same pair on the Bot tab.
        val headerPair = if (uiState.selectedTab == MainTab.BOT_TRADING) {
          uiState.resolvedBotMonitorPair()
        } else {
          uiState.selectedPair
        }
        val headerPairLabel = if (uiState.botState.config.autoAltcoinMode && uiState.orchestratorDecision.lockedPair != null) {
          "Auto · ${uiState.orchestratorDecision.lockedPair}"
        } else {
          "${activeExchange.displayName} · $headerPair"
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(com.example.ui.theme.ElevatedSurface)
            .clickable(onClick = onOpenAllScanner)
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .testTag("header_pair_selector_chip"),
        ) {
          Text(
            text = headerPairLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
            softWrap = true,
          )
        }
        val isLiveMode = uiState.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
        val isBotRunning = uiState.botState.isRunning
        val modeBadge = HeaderBadgePolicy.modeBadge(isLive = isLiveMode, isRunning = isBotRunning)
        val modeColor = if (isLiveMode) BearishRose else AmberSignal
        val modeBg = if (isLiveMode) BearishRose.copy(alpha = 0.20f) else AmberSignal.copy(alpha = 0.16f)

        val isOnline = uiState.isInternetConnected
        val dotColor = if (isOnline) BullishEmerald else BearishRose
        val statusPrefix = HeaderBadgePolicy.connectionLabel(isOnline, updatedWib)

        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Box(
            modifier = Modifier
              .size(5.dp)
              .alpha(if (isOnline) pulseAlpha else 1f)
              .clip(CircleShape)
              .background(dotColor),
          )
          Text(
            text = statusPrefix,
            style = MonoTabularStyle.copy(
              fontSize = HeaderBadgePolicy.SECONDARY_FONT_SP.sp,
              fontWeight = FontWeight.Normal,
            ),
            color = TextMuted,
            softWrap = true,
          )
        }
        if (uiState.marketAnalysis?.isStale() == true) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(50))
              .background(AmberSignalSoft)
              .padding(horizontal = 7.dp, vertical = 2.dp),
          ) {
            Text(
              text = "Data Tertunda",
              style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = AmberSignal,
              softWrap = true,
            )
          }
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(modeBg)
            .border(1.dp, modeColor.copy(alpha = 0.9f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 3.dp)
            .testTag("header_mode_badge"),
        ) {
          Text(
            text = modeBadge.label,
            style = MaterialTheme.typography.labelSmall.copy(
              fontSize = HeaderBadgePolicy.MODE_FONT_SP.sp,
              fontWeight = FontWeight.Black,
            ),
            color = modeColor,
            softWrap = true,
          )
        }
        val isVpsEngine = uiState.executionConfig.isVpsCloud
        val isVpsConnected = HeaderBadgePolicy.isVpsProvenConnected(
          isInternetConnected = uiState.isInternetConnected,
          vpsConnectionError = uiState.vpsConnectionError,
          vpsLastSyncedMillis = uiState.vpsLastSyncedMillis,
          vpsTestStatus = uiState.vpsTestResult.status,
        )
        val engineBadge = HeaderBadgePolicy.engineBadge(
          isVpsCloud = isVpsEngine,
          isBotRunning = isBotRunning,
          isVpsConnected = isVpsConnected,
          vpsRuntimeMode = uiState.vpsRuntimeMode,
        )
        val (engineFg, engineBg, engineBorder) = when (engineBadge.tone) {
          com.example.ui.components.EngineBadgeTone.LOCAL_ACTIVE -> Triple(
            BullishEmerald,
            BullishEmerald.copy(alpha = 0.16f),
            BullishEmerald.copy(alpha = 0.45f),
          )
          com.example.ui.components.EngineBadgeTone.LOCAL_PAUSED -> Triple(
            TextMuted,
            ElevatedSurface.copy(alpha = 0.65f),
            BorderSubtle,
          )
          com.example.ui.components.EngineBadgeTone.VPS_CONNECTED -> Triple(
            Ema21Cyan,
            Ema21Cyan.copy(alpha = 0.16f),
            Ema21Cyan.copy(alpha = 0.45f),
          )
          com.example.ui.components.EngineBadgeTone.VPS_DISCONNECTED -> Triple(
            BearishRose,
            BearishRose.copy(alpha = 0.16f),
            BearishRose.copy(alpha = 0.55f),
          )
        }
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(engineBg)
            .border(1.dp, engineBorder, RoundedCornerShape(50))
            .padding(horizontal = 7.dp, vertical = 2.dp)
            .testTag("header_execution_engine_badge"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Box(
            modifier = Modifier
              .size(6.dp)
              .alpha(if (engineBadge.isPulsing) pulseAlpha else 1f)
              .clip(CircleShape)
              .background(engineFg),
          )
          Text(
            text = engineBadge.label,
            style = MaterialTheme.typography.labelSmall.copy(
              fontSize = HeaderBadgePolicy.SECONDARY_FONT_SP.sp,
              fontWeight = FontWeight.SemiBold,
            ),
            color = engineFg,
            softWrap = true,
          )
        }
      }
      HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
    }
  }
}

@Composable
private fun VpsConnectionWarningBanner(
  errorMessage: String,
  onRetryConnection: () -> Unit,
  onSwitchToLocalMode: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(BearishRoseSoft)
      .border(1.dp, BearishRose.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
      .padding(horizontal = 12.dp, vertical = 10.dp)
      .testTag("vps_disconnect_banner"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    val category = UiErrorClassifier.classify(errorMessage)
    Row(
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = category.icon,
        contentDescription = category.title,
        tint = category.accentColor,
        modifier = Modifier.padding(top = 2.dp).size(18.dp),
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(
          text = category.badgeLabel,
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = category.accentColor,
        )
        Text(
          text = "Koneksi VPS Cloud Terputus / Timeout",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = BearishRose,
        )
        Text(
          text = "Penyebab: ${category.causeSummary}",
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
        Text(
          text = "Solusi: ${category.solutionSummary}",
          style = MaterialTheme.typography.labelMedium,
          color = Ema21Cyan,
        )
        if (errorMessage.isNotBlank()) {
          Text(
            text = "Detail: $errorMessage",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedButton(
        onClick = onRetryConnection,
        shape = RoundedCornerShape(8.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.8f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .testTag("vps_retry_button"),
      ) {
        Text(
          text = "Coba Hubungkan Ulang",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Button(
        onClick = onSwitchToLocalMode,
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
          containerColor = AmberSignal,
          contentColor = ObsidianBg,
        ),
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .testTag("vps_fallback_local_button"),
      ) {
        Text(
          text = "Alihkan ke Mode Lokal",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Composable
private fun QuantPulseBottomBar(
  selectedTab: MainTab,
  isLiveBotMode: Boolean,
  alarmsBadgeCount: Int = 0,
  openPositionsBadgeCount: Int = 0,
  onSelectTab: (MainTab) -> Unit,
) {
  val botTabLabel = if (isLiveBotMode) "Bot Asli" else "Bot Trading"
  Column {
    HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
    NavigationBar(containerColor = CardSurface, contentColor = TextPrimary) {
      NavigationBarItem(
        selected = selectedTab == MainTab.ANALYSIS,
        onClick = { onSelectTab(MainTab.ANALYSIS) },
        icon = {
          BadgedBox(
            badge = {
              if (alarmsBadgeCount > 0) {
                Badge(containerColor = AmberSignal, contentColor = ObsidianBg) {
                  Text(if (alarmsBadgeCount > 9) "9+" else alarmsBadgeCount.toString(), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
              }
            },
          ) {
            Icon(
              imageVector = if (selectedTab == MainTab.ANALYSIS) Icons.Filled.Analytics else Icons.Outlined.Analytics,
              contentDescription = "Analisa Pasar",
            )
          }
        },
        label = { Text("Analisa Pasar", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = NavigationBarItemDefaults.colors(
          selectedIconColor = BullishEmerald,
          selectedTextColor = BullishEmerald,
          indicatorColor = BullishEmeraldSoft,
          unselectedIconColor = TextSecondary,
          unselectedTextColor = TextSecondary,
        ),
        modifier = Modifier.testTag("nav_tab_analysis"),
      )
      NavigationBarItem(
        selected = selectedTab == MainTab.BOT_TRADING,
        onClick = { onSelectTab(MainTab.BOT_TRADING) },
        icon = {
          BadgedBox(
            badge = {
              if (openPositionsBadgeCount > 0) {
                Badge(containerColor = BullishEmerald, contentColor = ObsidianBg) {
                  Text(if (openPositionsBadgeCount > 9) "9+" else openPositionsBadgeCount.toString(), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                }
              }
            },
          ) {
            Icon(
              imageVector = if (selectedTab == MainTab.BOT_TRADING) Icons.Filled.SmartToy else Icons.Outlined.SmartToy,
              contentDescription = botTabLabel,
            )
          }
        },
        label = { Text(botTabLabel, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = NavigationBarItemDefaults.colors(
          selectedIconColor = BullishEmerald,
          selectedTextColor = BullishEmerald,
          indicatorColor = BullishEmeraldSoft,
          unselectedIconColor = TextSecondary,
          unselectedTextColor = TextSecondary,
        ),
        modifier = Modifier.testTag("nav_tab_bot"),
      )
      NavigationBarItem(
        selected = selectedTab == MainTab.FEE_CALCULATOR,
        onClick = { onSelectTab(MainTab.FEE_CALCULATOR) },
        icon = {
          Icon(
            imageVector = if (selectedTab == MainTab.FEE_CALCULATOR) Icons.Filled.Calculate else Icons.Outlined.Calculate,
            contentDescription = "Kalkulasi Biaya",
          )
        },
        label = { Text("Kalkulasi", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        colors = NavigationBarItemDefaults.colors(
          selectedIconColor = BullishEmerald,
          selectedTextColor = BullishEmerald,
          indicatorColor = BullishEmeraldSoft,
          unselectedIconColor = TextSecondary,
          unselectedTextColor = TextSecondary,
        ),
        modifier = Modifier.testTag("nav_tab_calculator"),
      )
    }
  }
}

@Composable
private fun QuantPulseNavigationRail(
  selectedTab: MainTab,
  isLiveBotMode: Boolean,
  alarmsBadgeCount: Int = 0,
  openPositionsBadgeCount: Int = 0,
  onSelectTab: (MainTab) -> Unit,
) {
  val botTabLabel = if (isLiveBotMode) "Bot Asli" else "Bot Trading"
  NavigationRail(
    containerColor = CardSurface,
    contentColor = TextPrimary,
    modifier = Modifier.fillMaxHeight(),
  ) {
    Spacer(modifier = Modifier.weight(1f))
    NavigationRailItem(
      selected = selectedTab == MainTab.ANALYSIS,
      onClick = { onSelectTab(MainTab.ANALYSIS) },
      icon = {
        BadgedBox(
          badge = {
            if (alarmsBadgeCount > 0) {
              Badge(containerColor = AmberSignal, contentColor = ObsidianBg) {
                Text(if (alarmsBadgeCount > 9) "9+" else alarmsBadgeCount.toString(), fontSize = 10.sp, fontWeight = FontWeight.Bold)
              }
            }
          },
        ) {
          Icon(
            imageVector = if (selectedTab == MainTab.ANALYSIS) Icons.Filled.Analytics else Icons.Outlined.Analytics,
            contentDescription = "Analisa Pasar",
          )
        }
      },
      label = { Text("Analisa") },
      colors = NavigationRailItemDefaults.colors(
        selectedIconColor = BullishEmerald,
        selectedTextColor = BullishEmerald,
        indicatorColor = BullishEmeraldSoft,
        unselectedIconColor = TextMuted,
        unselectedTextColor = TextMuted,
      ),
      modifier = Modifier.testTag("rail_tab_analysis"),
    )
    NavigationRailItem(
      selected = selectedTab == MainTab.BOT_TRADING,
      onClick = { onSelectTab(MainTab.BOT_TRADING) },
      icon = {
        BadgedBox(
          badge = {
            if (openPositionsBadgeCount > 0) {
              Badge(containerColor = BullishEmerald, contentColor = ObsidianBg) {
                Text(if (openPositionsBadgeCount > 9) "9+" else openPositionsBadgeCount.toString(), fontSize = 10.sp, fontWeight = FontWeight.Bold)
              }
            }
          },
        ) {
          Icon(
            imageVector = if (selectedTab == MainTab.BOT_TRADING) Icons.Filled.SmartToy else Icons.Outlined.SmartToy,
            contentDescription = botTabLabel,
          )
        }
      },
      label = { Text(botTabLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
      colors = NavigationRailItemDefaults.colors(
        selectedIconColor = BullishEmerald,
        selectedTextColor = BullishEmerald,
        indicatorColor = BullishEmeraldSoft,
        unselectedIconColor = TextMuted,
        unselectedTextColor = TextMuted,
      ),
      modifier = Modifier.testTag("rail_tab_bot"),
    )
    NavigationRailItem(
      selected = selectedTab == MainTab.FEE_CALCULATOR,
      onClick = { onSelectTab(MainTab.FEE_CALCULATOR) },
      icon = {
        Icon(
          imageVector = if (selectedTab == MainTab.FEE_CALCULATOR) Icons.Filled.Calculate else Icons.Outlined.Calculate,
          contentDescription = "Kalkulasi Biaya",
        )
      },
      label = { Text("Kalkulasi") },
      colors = NavigationRailItemDefaults.colors(
        selectedIconColor = BullishEmerald,
        selectedTextColor = BullishEmerald,
        indicatorColor = BullishEmeraldSoft,
        unselectedIconColor = TextMuted,
        unselectedTextColor = TextMuted,
      ),
      modifier = Modifier.testTag("rail_tab_calculator"),
    )
    Spacer(modifier = Modifier.weight(1f))
  }
}
