package com.example.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.delay
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.bot.BotEntryGuard
import com.example.data.bot.BotRiskEvaluator
import com.example.data.bot.CapitalAmmoGuard
import com.example.data.bot.CapitalSourceResolver
import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.buildCapitalPlan
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.ExternalTradeRecord
import com.example.model.LiveApiConnectionStatus
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MarketVerdict
import com.example.model.PendingOrder
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.VirtualWallets
import com.example.ui.QuantPulseUiState
import com.example.ui.components.AutoAltcoinOrchestratorBotCard
import com.example.ui.components.BotExecutionModeSelector
import com.example.ui.components.ExchangePolicyBannerCard
import com.example.ui.components.FirstRunWizardCard
import com.example.ui.components.HeaderBadgePolicy
import com.example.ui.components.LiveAccountSecurityCard
import com.example.ui.components.LiveBotTradingMonitorDialog
import com.example.ui.components.LiveBotTradingTerminalCard
import com.example.ui.components.LocalUiDensityMode
import com.example.ui.components.PnlDetailAndChartCard
import com.example.ui.components.RealtimePortfolioCard
import com.example.ui.components.UiDensityMode
import com.example.ui.components.UiPreferences
import com.example.ui.components.VpsStatusFormatter
import com.example.ui.screens.bot.ActivePairsRunningCard
import com.example.ui.screens.bot.BotAssetSelectorBottomSheet
import com.example.ui.screens.bot.BotDeepLinkTarget
import com.example.ui.screens.bot.BotExchangeSelectorCard
import com.example.ui.screens.bot.BotLiveDiagnosticCard
import com.example.ui.screens.bot.BotMasterControlCard
import com.example.ui.screens.bot.BotPositionsOrHistorySegmentedRow
import com.example.ui.screens.bot.BotRiskConfigurationCard
import com.example.ui.screens.bot.BotRiskSettingsModalSheet
import com.example.ui.screens.bot.BotSubTab
import com.example.ui.screens.bot.BotSubTabSegmentedBar
import com.example.ui.screens.bot.BottomFishingQuickLaunchCard
import com.example.ui.screens.bot.CapitalSplitSelectorCard
import com.example.ui.screens.bot.ClosedTradesHistorySection
import com.example.ui.screens.bot.EmergencyForceCloseDialog
import com.example.ui.screens.bot.ExternalTradeDetectionBanner
import com.example.ui.screens.bot.ExecutionLogsSection
import com.example.ui.screens.bot.KontrolActivePositionsCard
import com.example.ui.screens.bot.KontrolCollapsibleSectionHeader
import com.example.ui.screens.bot.LockedRecoveryBannerCard
import com.example.ui.screens.bot.ManualPendingResolveConfirmationDialog
import com.example.ui.screens.bot.NoLossHealthCard
import com.example.ui.screens.bot.OpenPositionsSection
import com.example.ui.screens.bot.OrphanHoldingsCard
import com.example.ui.screens.bot.PositionsHistoryTab
import com.example.ui.screens.bot.ProfitOnlyGuardControlCard
import com.example.ui.screens.bot.RiskManagementDashboardCard
import com.example.ui.screens.bot.StickyBotActionBar
import com.example.ui.screens.bot.StickyBotMarketHeader
import com.example.ui.screens.bot.Structural4hGatekeeperCard
import com.example.ui.screens.bot.VirtualWalletsCard
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.BearishRose
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.BullishEmerald
import com.example.ui.theme.CardSurface
import com.example.ui.theme.Ema21Cyan
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.BotCsvExporter
import com.example.util.BotExportFormat
import com.example.util.PortfolioValuationCalculator
import kotlinx.coroutines.launch

/**
 * Slim orchestrator/host for the Bot Trading screen.
 * Delegates section UI to focused files under `com.example.ui.screens.bot`.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun BotTradingScreen(
  uiState: QuantPulseUiState,
  onSelectExecutionMode: (BotExecutionMode) -> Unit,
  onVerifyLiveApiKey: (Exchange, String, String, Boolean) -> Unit,
  onClearLiveApiKey: (Exchange) -> Unit,
  onOpenWalletModal: () -> Unit,
  onRequestToggleBot: () -> Unit,
  onSelectBotExchange: (Exchange) -> Unit,
  onSelectStrategy: (ScalpingStrategy) -> Unit,
  onSwitchToBearishDefensive: () -> Unit,
  onApplySpotBuyLowPreset: () -> Unit,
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
  onManualPaperBuy: () -> Unit,
  onClosePositionNow: (String) -> Unit,
  onRefreshLiveHoldings: () -> Unit,
  onReconcilePendingOrders: () -> Unit = {},
  onManualResolvePendingOrder: (clientOrderId: String, reason: String) -> Unit = { _, _ -> },
  onAdoptExternalTrade: (ExternalTradeRecord) -> Unit = {},
  onIgnoreExternalTrade: (ExternalTradeRecord) -> Unit = {},
  onOpenPolicyMonitor: () -> Unit,
  onCheckPoliciesNow: () -> Unit,
  onOpenFeeEditor: (Exchange) -> Unit,
  onRefreshAdvisory: () -> Unit,
  onApplyRecommendedStrategy: () -> Unit,
  onFeedbackMessage: (String) -> Unit,
  onSelectBotMonitorPair: (String) -> Unit = {},
  onSelectBotChartTimeframe: (ChartTimeframe) -> Unit = {},
  onOpenBotLiveScreen: () -> Unit = {},
  onCloseBotLiveScreen: () -> Unit = {},
  onApplyWalletPreset: (Double?, Double?) -> Unit = { _, _ -> },
  onResetSimulation: () -> Unit = {},
  onOpenBottomFishingCalculator: () -> Unit = {},
  onToggleNoLossSell: (Boolean) -> Unit = {},
  onToggleAutoAltcoinMode: (Boolean) -> Unit = {},
  onSetBotSelectionMode: (Boolean) -> Unit = onToggleAutoAltcoinMode,
  onToggleBotActivePair: (String) -> Unit = {},
  onAddBotActivePairs: (List<String>) -> Unit = {},
  onRemoveBotActivePair: (String) -> Unit = {},
  onResetBotActivePairs: () -> Unit = {},
  onAutoAllocateBotCapital: () -> Unit = {},
  onAutoAllocateBotCapitalWithPct: (Int) -> Unit = { _ -> onAutoAllocateBotCapital() },
  preferredAllocationPct: Int? = null,
  onPreferredAllocationPctChange: (Int) -> Unit = {},
  onOpenAllMarketScanner: () -> Unit = {},
  onRefreshAltcoinRadar: (Exchange) -> Unit = {},
  onPickTop7Radar: () -> Unit = {},
  onRequestEmergencyForceClose: (String) -> Unit = {},
  onConfirmEmergencyForceClose: () -> Unit = {},
  onDismissEmergencyForceClose: () -> Unit = {},
  onConsumeBotNavigationRequest: () -> Unit = {},
  onEmergencyStopVps: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  var isAssetSheetOpen by remember { mutableStateOf(false) }
  var isRiskSettingsSheetOpen by remember { mutableStateOf(false) }
  var pendingOrderToManuallyResolve by remember { mutableStateOf<PendingOrder?>(null) }
  var isRiskSectionExpanded by rememberSaveable { mutableStateOf(false) }
  var isAccountSectionExpanded by rememberSaveable { mutableStateOf(false) }
  var isPairsSectionExpanded by rememberSaveable { mutableStateOf(false) }
  var isDiagnosticExpanded by rememberSaveable { mutableStateOf(false) }
  var forceShowApiCardInKontrol by rememberSaveable { mutableStateOf(false) }
  val botListState = rememberLazyListState()
  val uiScope = rememberCoroutineScope()
  var selectedSubTab by rememberSaveable(stateSaver = com.example.ui.screens.bot.BotSubTabSaver) {
    mutableStateOf(BotSubTab.KONTROL)
  }
  var selectedPositionsSegment by rememberSaveable { mutableStateOf(PositionsHistoryTab.POSISI) }
  val context = LocalContext.current
  val densityMode = LocalUiDensityMode.current
  val listSpacing = if (densityMode == UiDensityMode.COMPACT) 8.dp else 10.dp
  var wizardCompleted by rememberSaveable { mutableStateOf(UiPreferences.isFirstRunWizardDone(context)) }
  val botState = uiState.botState
  val configuredAllocationPct = botState.config.capitalAllocationPct
    .takeIf { it in CapitalSplitMath.MIN_ALLOCATION_PCT..CapitalSplitMath.MAX_ALLOCATION_PCT }
    ?: preferredAllocationPct
    ?: UiPreferences.getPreferredAllocationPct(context)
  var localAllocationPct by remember(configuredAllocationPct) { mutableStateOf(configuredAllocationPct) }
  val activeAllocationPct = localAllocationPct
  val analysis = uiState.marketAnalysis
  val isLiveMode = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
  val activeStats = botState.statsForMode()
  val displayedPositions = botState.openPositions.filter { it.isLiveOrder == isLiveMode }
  val displayedClosedTrades = botState.closedTrades.filter { it.isLiveOrder == isLiveMode }
  val displayedLogs = botState.executionLogs.filter { it.isLiveOrder == isLiveMode }
  val botMonitorPair = uiState.resolvedBotMonitorPair()
  val activeLiveStatus = uiState.liveApiStatusByExchange[botState.config.targetExchange]
    ?: LiveApiConnectionStatus(exchange = botState.config.targetExchange)
  val portfolioSummary = remember(
    botState,
    activeLiveStatus,
    uiState.livePricesSnapshot,
    uiState.change24hByKey,
    uiState.portfolioLastUpdatedMillis,
  ) {
    PortfolioValuationCalculator.computeRealtimeSummary(
      botState = botState,
      liveStatus = activeLiveStatus,
      livePricesByKey = uiState.livePricesSnapshot,
      change24hByKey = uiState.change24hByKey,
      lastUpdatedMillis = uiState.portfolioLastUpdatedMillis,
    )
  }
  val pnlAnalytics = remember(botState, portfolioSummary, uiState.livePricesSnapshot) {
    PortfolioValuationCalculator.computePnlAnalytics(
      botState = botState,
      summary = portfolioSummary,
      livePricesByKey = uiState.livePricesSnapshot,
    )
  }

  var pendingReportExport by remember { mutableStateOf<Triple<String, Int, Int>?>(null) }
  var pendingExportFormat by remember { mutableStateOf(BotExportFormat.CSV) }

  fun handleDocumentCreated(uri: android.net.Uri?, expectedFormat: BotExportFormat) {
    val snapshot = pendingReportExport
    val format = pendingExportFormat
    pendingReportExport = null
    if (uri != null) {
      val content = snapshot?.first ?: if (expectedFormat == BotExportFormat.JSON) {
        BotCsvExporter.buildBotReportJson(botState = botState, analytics = pnlAnalytics)
      } else {
        BotCsvExporter.buildBotReportCsv(botState = botState, analytics = pnlAnalytics)
      }
      val activeFormat = if (snapshot != null) format else expectedFormat
      val logCount = snapshot?.second ?: displayedLogs.size
      val tradeCount = snapshot?.third ?: pnlAnalytics.closedTrades.size
      BotCsvExporter.writeReportToUri(context.contentResolver, uri, content, activeFormat)
        .onSuccess {
          onFeedbackMessage("Laporan ${activeFormat.label} bot diekspor ($logCount log & $tradeCount transaksi)")
        }
        .onFailure { err ->
          onFeedbackMessage("Gagal mengekspor ${activeFormat.label}: ${err.localizedMessage ?: "Kesalahan penyimpanan"}")
        }
    }
  }

  val exportCsvLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument(BotExportFormat.CSV.mimeType),
  ) { uri -> handleDocumentCreated(uri, BotExportFormat.CSV) }
  val exportJsonLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument(BotExportFormat.JSON.mimeType),
  ) { uri -> handleDocumentCreated(uri, BotExportFormat.JSON) }

  val triggerExport: (BotExportFormat) -> Unit = { format ->
    val content = when (format) {
      BotExportFormat.CSV -> BotCsvExporter.buildBotReportCsv(botState = botState, analytics = pnlAnalytics)
      BotExportFormat.JSON -> BotCsvExporter.buildBotReportJson(botState = botState, analytics = pnlAnalytics)
    }
    pendingExportFormat = format
    pendingReportExport = Triple(content, displayedLogs.size, pnlAnalytics.closedTrades.size)
    val fileName = BotCsvExporter.suggestedFileName(botState = botState, format = format)
    when (format) {
      BotExportFormat.CSV -> exportCsvLauncher.launch(fileName)
      BotExportFormat.JSON -> exportJsonLauncher.launch(fileName)
    }
  }
  val triggerExportCsv = { triggerExport(BotExportFormat.CSV) }
  val triggerExportJson = { triggerExport(BotExportFormat.JSON) }

  val d1Direction = analysis?.longTerm?.firstOrNull { it.timeframe == MacroTimeframe.D1 }?.direction
  val isBearishRegime = d1Direction == MacroDirection.DOWNTREND || analysis?.verdict == MarketVerdict.BEARISH_TREND
  val showRegimeAlert = isBearishRegime && (
    botState.config.strategy == ScalpingStrategy.MOMENTUM_IMPULSE ||
      botState.config.strategy == ScalpingStrategy.EMA_PULLBACK_TREND
    )
  val primaryBotPairForRisk = botState.config.activePairs.firstOrNull()
    ?: botState.config.targetExchange.pairs.first()
  val liveRiskGate = remember(botState, activeLiveStatus, primaryBotPairForRisk) {
    BotRiskEvaluator.evaluateEntryRiskGate(
      botState = botState,
      pair = primaryBotPairForRisk,
      liveAvailableQuoteBalance = CapitalSourceResolver.availableQuoteBalance(
        isLive = true,
        liveStatus = activeLiveStatus,
        wallets = botState.wallets,
        quoteCurrency = botState.config.targetExchange.quoteCurrencyForPair(primaryBotPairForRisk),
      ),
    )
  }

  val stickyBotAnalysis = uiState.botAdvisoryAnalysis?.takeIf {
    it.exchange == botState.config.targetExchange && it.symbol == botMonitorPair
  } ?: analysis?.takeIf {
    it.exchange == botState.config.targetExchange && it.symbol == botMonitorPair
  }
  val stickyFallbackPrice = uiState.livePricesSnapshot["${botState.config.targetExchange.id}|$botMonitorPair"] ?: 0.0
  val stickyFallbackChange = uiState.change24hByKey["${botState.config.targetExchange.id}|$botMonitorPair"]
  val autoLockedPair = if (botState.config.autoAltcoinMode) uiState.orchestratorDecision.lockedPair else null
  val openPositionPairs = remember(displayedPositions, botState.config.targetExchange) {
    displayedPositions.filter { it.exchange == botState.config.targetExchange }.map { it.pair }
  }
  val pendingFvgPairs = remember(botState.pendingFvgOrders, botState.config.targetExchange) {
    botState.pendingFvgOrders
      .filter { it.exchangeId.equals(botState.config.targetExchange.id, ignoreCase = true) }
      .map { it.pair }
  }
  val allRunningPairs = remember(botState.config.activePairs, autoLockedPair, openPositionPairs, pendingFvgPairs) {
    (botState.config.activePairs.toList() + listOfNotNull(autoLockedPair) + openPositionPairs + pendingFvgPairs).distinct()
  }
  val autoUniverseCount = uiState.fullMarketScanByExchange[botState.config.targetExchange]?.totalUniversePairs ?: 0
  val targetEx = botState.config.targetExchange
  val quoteForAmmo = targetEx.quoteCurrencyForPair(botState.config.activePairs.firstOrNull() ?: targetEx.pairs.first())
  val activeOpenLivePositions = displayedPositions.filter { it.exchange == targetEx }
  val activeUsedCapital = activeOpenLivePositions.sumOf {
    it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0
  }
  val capitalBreakdown = CapitalSourceResolver.quoteCapitalBreakdown(
    isLive = isLiveMode,
    liveStatus = activeLiveStatus,
    wallets = botState.wallets,
    quoteCurrency = quoteForAmmo,
    activeUsedCapital = activeUsedCapital,
  )
  val sizingQuoteCash = capitalBreakdown.free
  val remainingEntrySlots = CapitalSourceResolver.remainingEntrySlots(
    activeOpenPositions = activeOpenLivePositions.size,
    maxSlots = botState.config.maxOpenPositions,
  )
  val sizingSlots = if (botState.config.autoAltcoinMode) {
    1
  } else {
    botState.config.activePairs.size.coerceIn(1, CapitalSplitMath.DEFAULT_MAX_SLOTS)
  }
  val sizingPlan = buildCapitalPlan(
    freeCash = sizingQuoteCash,
    activeUsedCapital = activeUsedCapital,
    allocationPct = botState.config.capitalAllocationPct,
    activeSlots = sizingSlots,
    quoteCurrency = quoteForAmmo,
  )
  val sizingPerSlot = sizingPlan.perSlotBudget
  // Draft resets whenever the SSOT value, account mode or exchange/quote changes.
  LaunchedEffect(configuredAllocationPct, botState.executionMode, quoteForAmmo) {
    localAllocationPct = configuredAllocationPct
  }
  val ammoAssessment = remember(
    targetEx,
    quoteForAmmo,
    uiState.capitalAmmoAssessment,
    isLiveMode,
    sizingQuoteCash,
    sizingPerSlot,
    botState.wallets,
    botState.config.orderCapital,
    botState.config.autoAltcoinMode,
    botState.config.activePairs,
    botState.config.maxOpenPositions,
  ) {
    uiState.capitalAmmoAssessment ?: CapitalAmmoGuard.assess(
      exchange = targetEx,
      quoteCurrency = quoteForAmmo,
      availableBalance = sizingQuoteCash,
      capitalPerSlot = sizingPerSlot.toDouble(),
      selectedCount = when {
        botState.config.autoAltcoinMode -> 1
        isLiveMode -> remainingEntrySlots
        else -> botState.config.activePairs.size
      },
      maxSlotsConfigured = botState.config.maxOpenPositions.coerceIn(1, 7),
    )
  }
  val hasRecoveryPositions = remember(displayedPositions) { displayedPositions.any { !it.isLiveOrder } }
  val isPaperStartBlocked = !botState.isRunning &&
    botState.executionMode == BotExecutionMode.PAPER_SIMULATION &&
    !hasRecoveryPositions &&
    (!ammoAssessment.isSafeToStart || (!botState.config.autoAltcoinMode && botState.config.activePairs.isEmpty()))
  val isNoTradeActive = analysis?.opportunityPlan?.isNoTradeZone == true

  val showFirstRunWizard = !isLiveMode &&
    botState.wallets.usdtAvailable <= 0.0 &&
    botState.wallets.idrAvailable <= 0.0 &&
    !botState.isRunning &&
    !wizardCompleted
  val hasLockedRecoveryBanner = uiState.riskDashboardMetrics.lockedRecoveryPairsCount > 0
  val hasOrphanHoldingsBanner = uiState.orphanHoldings.isNotEmpty()
  val detectedExternalTrades = uiState.detectedExternalTrades.ifEmpty { botState.detectedExternalTrades }
  val hasExternalTradeBanner = detectedExternalTrades.isNotEmpty()
  val isUnverifiedLiveBanner = isLiveMode && !activeLiveStatus.isVerifiedTradeOnly

  val pendingBotNav = uiState.botNavigationRequest
  LaunchedEffect(pendingBotNav?.requestId) {
    val req = pendingBotNav ?: return@LaunchedEffect
    when (req.target) {
      BotDeepLinkTarget.POSITIONS -> {
        selectedSubTab = BotSubTab.POSISI
        selectedPositionsSegment = PositionsHistoryTab.POSISI
        androidx.compose.runtime.withFrameNanos { }
        botListState.scrollToItem(0)
      }
      BotDeepLinkTarget.LOGS -> {
        selectedSubTab = BotSubTab.ANALISA
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        val logsIdx = botListState.layoutInfo.totalItemsCount.minus(1).coerceAtLeast(0)
        botListState.scrollToItem(logsIdx)
      }
      BotDeepLinkTarget.RISK_SETTINGS -> {
        selectedSubTab = BotSubTab.KONTROL
        isRiskSectionExpanded = true
        val bannersBeforeRisk =
          (if (showFirstRunWizard) 1 else 0) +
            (if (hasLockedRecoveryBanner) 1 else 0) +
            (if (hasOrphanHoldingsBanner) 1 else 0) +
            (if (isUnverifiedLiveBanner) 1 else 0)
        val riskConfigIdx = 4 + bannersBeforeRisk
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        botListState.scrollToItem(riskConfigIdx.coerceAtMost((botListState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)))
      }
      BotDeepLinkTarget.API -> {
        selectedSubTab = BotSubTab.KONTROL
        isAccountSectionExpanded = true
        forceShowApiCardInKontrol = true
        val bannersBeforeRisk =
          (if (showFirstRunWizard) 1 else 0) +
            (if (hasLockedRecoveryBanner) 1 else 0) +
            (if (hasOrphanHoldingsBanner) 1 else 0)
        val apiIdx = if (isUnverifiedLiveBanner) {
          3 + bannersBeforeRisk
        } else {
          3 + bannersBeforeRisk +
            1 + (if (isRiskSectionExpanded) 2 else 0) +
            1 + (if (isDiagnosticExpanded) 1 else 0) +
            1 + // kontrol_toggle_account_capital_header
            2   // kontrol_execution_mode + kontrol_exchange_selector
        }
        androidx.compose.runtime.withFrameNanos { }
        androidx.compose.runtime.withFrameNanos { }
        botListState.scrollToItem(apiIdx.coerceAtMost((botListState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)))
      }
    }
    onConsumeBotNavigationRequest()
  }

  LazyColumn(
    state = botListState,
    modifier = modifier.fillMaxSize().testTag("bot_trading_lazy_list"),
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(listSpacing),
  ) {
    stickyHeader(key = "sticky_bot_header") {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .background(ObsidianBg.copy(alpha = 0.98f))
          .padding(bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        StickyBotMarketHeader(
          targetExchange = botState.config.targetExchange,
          pair = botMonitorPair,
          runningPairCount = allRunningPairs.size,
          autoAltcoinMode = botState.config.autoAltcoinMode,
          isBotRunning = botState.isRunning,
          isInternetConnected = uiState.isInternetConnected,
          analysis = stickyBotAnalysis,
          fallbackPrice = stickyFallbackPrice,
          fallbackChange24h = stickyFallbackChange,
        )
        StickyBotActionBar(
          isBotRunning = botState.isRunning,
          isLiveMode = isLiveMode,
          isInternetConnected = uiState.isInternetConnected,
          isLiveApiVerified = activeLiveStatus.isVerifiedTradeOnly,
          isPaperStartBlocked = isPaperStartBlocked,
          pairCount = allRunningPairs.size,
          strategyLabel = botState.config.strategy.shortNumberLabel,
          onRequestToggleBot = onRequestToggleBot,
        )
        if (uiState.executionConfig.isVpsCloud) {
          val isVpsConnected = HeaderBadgePolicy.isVpsProvenConnected(
            isInternetConnected = uiState.isInternetConnected,
            vpsConnectionError = uiState.vpsConnectionError,
            vpsLastSyncedMillis = uiState.vpsLastSyncedMillis,
            vpsTestStatus = uiState.vpsTestResult.status,
          )
          val runtimeModeNormalized = uiState.vpsRuntimeMode.trim().lowercase()
          val isBlocked = runtimeModeNormalized == "live_blocked_no_credentials"
          val isLiveFull = runtimeModeNormalized == "live_full"
          val bannerAccent = when {
            !isVpsConnected || isBlocked -> BearishRose
            isLiveFull -> BullishEmerald
            runtimeModeNormalized == "paper_full" -> Ema21Cyan
            else -> AmberSignal
          }
          val activePairs = botState.config.activePairs.ifEmpty { listOf(botMonitorPair) }
          var rollIndex by remember(activePairs) { mutableStateOf(0) }
          LaunchedEffect(activePairs) {
            while (true) {
              delay(3000L)
              if (activePairs.isNotEmpty()) {
                rollIndex = (rollIndex + 1) % activePairs.size
              }
            }
          }
          val rollingPair = activePairs.toList().getOrNull(rollIndex % maxOf(1, activePairs.size)) ?: botMonitorPair
          val pairDecisionData = uiState.vpsDecisionReasonsByPair[rollingPair]
          val pairReasonRaw = pairDecisionData?.get("reason") as? String ?: uiState.vpsLastContextMessage
          val rollingStatusText = if (pairReasonRaw.isNotBlank()) {
            VpsStatusFormatter.formatDecisionReason(pairReasonRaw)
          } else {
            "Memantau kondisi pasar"
          }

          val bannerStatus = VpsStatusFormatter.formatBanner(
            vpsRuntimeMode = uiState.vpsRuntimeMode,
            isVpsConnected = isVpsConnected,
            isBlocked = isBlocked,
            vpsConnectionError = uiState.vpsConnectionError,
            vpsRuntimeModeReason = uiState.vpsRuntimeModeReason,
            vpsPendingOrdersCount = uiState.vpsPendingOrdersCount,
            vpsLastContextMessage = uiState.vpsLastContextMessage,
            activePairFallback = botMonitorPair,
            isBotRunning = botState.isRunning,
          )
          val displaySubtitle = if (activePairs.size > 1) {
            "$rollingPair • Rotasi (${rollIndex + 1}/${activePairs.size})"
          } else {
            rollingPair
          }
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(CardSurface)
              .border(BorderStroke(1.dp, bannerAccent.copy(alpha = 0.45f)), RoundedCornerShape(10.dp))
              .padding(horizontal = 12.dp, vertical = 8.dp)
              .testTag("vps_bot_runtime_banner"),
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
              ) {
                Text(
                  text = bannerStatus.title,
                  style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                  ),
                  color = bannerAccent,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
                if (displaySubtitle.isNotBlank()) {
                  Text(
                    text = displaySubtitle,
                    style = MaterialTheme.typography.labelSmall.copy(
                      fontWeight = FontWeight.SemiBold,
                      fontSize = 11.sp,
                    ),
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                  )
                }
              }
              if (botState.isRunning) {
                OutlinedButton(
                  onClick = onEmergencyStopVps,
                  modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("emergency_stop_vps_button"),
                  shape = RoundedCornerShape(8.dp),
                  border = BorderStroke(1.dp, BearishRose.copy(alpha = 0.7f)),
                  colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = BearishRose.copy(alpha = 0.14f),
                    contentColor = BearishRose,
                  ),
                  contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                ) {
                  Text(
                    text = "Hentikan Darurat VPS",
                    style = MaterialTheme.typography.labelSmall.copy(
                      fontWeight = FontWeight.Bold,
                      fontSize = 11.sp,
                    ),
                    maxLines = 1,
                    softWrap = false,
                  )
                }
              }
            }
            Text(
              text = if (activePairs.size > 1) "Status ($rollingPair): $rollingStatusText" else "Status: $rollingStatusText",
              modifier = Modifier
                .fillMaxWidth()
                .testTag("vps_runtime_status_text"),
              style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 11.sp,
                lineHeight = 15.sp,
              ),
              color = if (!isVpsConnected || isBlocked) BearishRose else TextSecondary,
              maxLines = 2,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        BotSubTabSegmentedBar(
          selectedTab = selectedSubTab,
          openPositionsCount = displayedPositions.size,
          logsCount = displayedLogs.size,
          onSelectTab = { selectedSubTab = it },
        )
      }
    }

    when (selectedSubTab) {
      BotSubTab.KONTROL -> {
        // Prominent Kontrol items above the fold: active positions, live terminal, and critical safety blocks.
        item(key = "kontrol_active_positions") {
          KontrolActivePositionsCard(
            positions = displayedPositions,
            targetExchange = botState.config.targetExchange,
            onOpenPositionsTab = {
              selectedSubTab = BotSubTab.POSISI
              selectedPositionsSegment = PositionsHistoryTab.POSISI
            },
            onSelectMonitorPair = onSelectBotMonitorPair,
          )
        }
        if (hasExternalTradeBanner) {
          item(key = "beranda_external_trades") {
            ExternalTradeDetectionBanner(
              trades = detectedExternalTrades,
              openPositions = botState.openPositions,
              onAdoptExternalTrade = onAdoptExternalTrade,
              onIgnoreExternalTrade = onIgnoreExternalTrade,
            )
          }
        }
        item(key = "beranda_live_terminal") {
          AnimatedVisibility(visible = botState.isRunning || displayedPositions.isNotEmpty() || displayedClosedTrades.isNotEmpty()) {
            LiveBotTradingTerminalCard(
              botState = botState,
              monitorPair = botMonitorPair,
              selectedChartTf = uiState.selectedBotChartTf,
              analysis = uiState.botAdvisoryAnalysis,
              livePricesSnapshot = uiState.livePricesSnapshot,
              change24hByKey = uiState.change24hByKey,
              isRefreshing = uiState.isRefreshingBotAdvisory,
              onSelectPair = onSelectBotMonitorPair,
              onSelectTimeframe = onSelectBotChartTimeframe,
              onRefreshNow = onRefreshAdvisory,
              onClosePositionNow = onClosePositionNow,
              onOpenFullScreen = onOpenBotLiveScreen,
            )
          }
        }
        if (showFirstRunWizard) {
          item(key = "beranda_first_run_wizard") {
            FirstRunWizardCard(
              targetExchange = botState.config.targetExchange,
              wallets = botState.wallets,
              reservedQuote = botState.reservedQuoteFor(
                botState.config.targetExchange,
                botState.config.targetExchange.quoteCurrency,
              ),
              selectedStrategy = botState.config.strategy,
              activePairsCount = botState.config.activePairs.size,
              autoAltcoinMode = botState.config.autoAltcoinMode,
              onSelectExchange = onSelectBotExchange,
              onApplyWalletPreset = onApplyWalletPreset,
              onOpenWalletModal = onOpenWalletModal,
              onPickTop7Radar = {
                onSetBotSelectionMode(false)
                onPickTop7Radar()
              },
              onOpenAssetSelector = { isAssetSheetOpen = true },
              onSelectStrategy = onSelectStrategy,
              onStartSimulation = {
                wizardCompleted = true
                UiPreferences.setFirstRunWizardDone(context, true)
                onRequestToggleBot()
              },
              onSkipWizard = {
                wizardCompleted = true
                UiPreferences.setFirstRunWizardDone(context, true)
              },
            )
          }
        }
        if (hasLockedRecoveryBanner) {
          item(key = "beranda_locked_recovery") {
            LockedRecoveryBannerCard(
              metrics = uiState.riskDashboardMetrics,
              floatingPnl = portfolioSummary.floatingNetPnlValue,
              lockedPositions = botState.openPositions.filter { it.recoveryModeActive },
            )
          }
        }
        if (hasOrphanHoldingsBanner) {
          item(key = "beranda_orphan_holdings") {
            OrphanHoldingsCard(uiState.orphanHoldings)
          }
        }
        if (isUnverifiedLiveBanner) {
          item(key = "beranda_live_api_connect") {
            LiveAccountSecurityCard(
              targetExchange = botState.config.targetExchange,
              status = activeLiveStatus,
              isVerifying = uiState.isVerifyingLiveApi,
              onVerifyAndConnect = onVerifyLiveApiKey,
              onClearCredentials = onClearLiveApiKey,
            )
          }
        }

        // Collapsible 1: Strategy, Risk Config & Anti-Loss Guard (moved from Laporan)
        item(key = "kontrol_toggle_risk_strategy_header") {
          KontrolCollapsibleSectionHeader(
            title = "Strategi, Risiko & Anti-Rugi",
            subtitle = "${botState.config.strategy.shortNumberLabel} · ${if (botState.config.isProfitOnlyGuardActive) "NO_LOSS_SELL Aktif" else "Proteksi Custom"}",
            isExpanded = isRiskSectionExpanded,
            testTag = "kontrol_toggle_risk_strategy",
            onToggle = { isRiskSectionExpanded = !isRiskSectionExpanded },
          )
        }
        if (isRiskSectionExpanded) {
          item(key = "strategi_risk_config") {
            BotRiskConfigurationCard(
              config = botState.config,
              riskGate = liveRiskGate,
              strategyStats = activeStats.strategyStats,
              advisory = uiState.botStrategyAdvisory,
              isLiveMode = isLiveMode,
              isBotRunning = botState.isRunning,
              isRefreshingAdvisory = uiState.isRefreshingBotAdvisory,
              onRefreshAdvisory = onRefreshAdvisory,
              onApplyRecommendedStrategy = onApplyRecommendedStrategy,
              onSelectStrategy = onSelectStrategy,
              onOpenAssetSelector = { isAssetSheetOpen = true },
              onOpenSettingsSheet = { isRiskSettingsSheetOpen = true },
            )
          }
          item(key = "strategi_profit_guard") {
            ProfitOnlyGuardControlCard(
              config = botState.config,
              isBotRunning = botState.isRunning,
              onToggleNoLossSell = onToggleNoLossSell,
            )
          }
        }

        // Collapsible 2: "Kenapa belum beli?" Diagnostic from Engine
        item(key = "kontrol_toggle_why_not_buying_header") {
          KontrolCollapsibleSectionHeader(
            title = "Kenapa belum beli?",
            subtitle = uiState.botSignalDiagnostic?.headline ?: "Lihat syarat lulus/gagal langsung dari mesin bot",
            isExpanded = isDiagnosticExpanded,
            testTag = "kontrol_toggle_why_not_buying",
            onToggle = { isDiagnosticExpanded = !isDiagnosticExpanded },
          )
        }
        if (isDiagnosticExpanded) {
          item(key = "kontrol_live_diagnostic") {
            BotLiveDiagnosticCard(
              diagnostic = uiState.botSignalDiagnostic,
              botState = botState,
              onApplySpotBuyLowPreset = onApplySpotBuyLowPreset,
            )
          }
        }

        // Collapsible 3: Account Mode, Exchange, API, Wallet & Capital Allocation
        item(key = "kontrol_toggle_account_capital_header") {
          KontrolCollapsibleSectionHeader(
            title = "Mode Akun, Bursa, API & Modal",
            subtitle = "${if (isLiveMode) "Akun Asli" else "Simulasi"} · ${botState.config.targetExchange.displayName} · Alokasi ${activeAllocationPct}%",
            isExpanded = isAccountSectionExpanded,
            testTag = "kontrol_toggle_account_capital",
            onToggle = { isAccountSectionExpanded = !isAccountSectionExpanded },
          )
        }
        if (isAccountSectionExpanded) {
          item(key = "kontrol_execution_mode") {
            BotExecutionModeSelector(selectedMode = botState.executionMode, onSelectMode = onSelectExecutionMode)
          }
          item(key = "kontrol_exchange_selector") {
            BotExchangeSelectorCard(
              selectedExchange = botState.config.targetExchange,
              isLiveMode = isLiveMode,
              onSelectExchange = onSelectBotExchange,
            )
          }
          if (!isUnverifiedLiveBanner && (isLiveMode || forceShowApiCardInKontrol)) {
            item(key = "beranda_live_api_connect_collapsible") {
              LiveAccountSecurityCard(
                targetExchange = botState.config.targetExchange,
                status = activeLiveStatus,
                isVerifying = uiState.isVerifyingLiveApi,
                onVerifyAndConnect = onVerifyLiveApiKey,
                onClearCredentials = onClearLiveApiKey,
              )
            }
          }
          if (!isLiveMode) {
            item(key = "kontrol_virtual_wallet") {
              VirtualWalletsCard(
                wallets = botState.wallets,
                targetExchange = botState.config.targetExchange,
                activeQuote = portfolioSummary.quoteCurrency,
                reservedQuote = botState.reservedQuoteFor(
                  botState.config.targetExchange,
                  portfolioSummary.quoteCurrency,
                ),
                onOpenWalletModal = onOpenWalletModal,
              )
            }
          }
          item(key = "beranda_realtime_portfolio") {
            RealtimePortfolioCard(
              summary = portfolioSummary,
              isRefreshingHoldings = uiState.isRefreshingSpotHoldings,
              onRefreshLiveHoldings = onRefreshLiveHoldings,
              onApplyWalletPreset = onApplyWalletPreset,
              onResetSimulation = onResetSimulation,
            )
          }
          item(key = "kontrol_capital_split_selector") {
            CapitalSplitSelectorCard(
              availableBalance = sizingQuoteCash,
              quoteCurrency = quoteForAmmo,
              slotCount = sizingSlots,
              selectedAllocationPct = activeAllocationPct,
              configuredAllocationPct = botState.config.capitalAllocationPct,
              isBotRunning = botState.isRunning,
              isLiveMode = isLiveMode,
              lockedCapital = capitalBreakdown.locked,
              totalEquity = capitalBreakdown.totalEquity,
              activeUsedCapital = activeUsedCapital,
              minimumOrderNotional = CapitalSplitMath.minimumOrderNotional(targetEx, quoteForAmmo).toDouble(),
              activeOrderCapital = botState.config.orderCapital,
              onSelectAllocationPct = { pct -> localAllocationPct = pct },
              onApplySplit = { pct ->
                localAllocationPct = pct
                onAutoAllocateBotCapitalWithPct(pct)
              },
            )
          }
          if (!botState.isRunning && displayedPositions.isEmpty() && displayedClosedTrades.isEmpty()) {
            item(key = "beranda_idle_guidance") {
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .clip(RoundedCornerShape(14.dp))
                  .background(CardSurface)
                  .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
                  .padding(14.dp)
                  .testTag("posisi_idle_guidance_card"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(
                  modifier = Modifier.weight(1f).padding(end = 10.dp),
                  verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                  Text(
                    text = "Siap Memulai Bot",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = TextPrimary,
                  )
                  Text(
                    text = "Ketuk Aktifkan Bot di atas, lihat tab Posisi, atau uji dengan Beli Simulasi.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextSecondary,
                  )
                }
                OutlinedButton(
                  onClick = { selectedSubTab = BotSubTab.POSISI },
                  border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.6f)),
                  contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                  shape = RoundedCornerShape(10.dp),
                  modifier = Modifier.heightIn(min = 48.dp).testTag("bot_posisi_goto_kontrol_button"),
                ) {
                  Text("Buka Posisi", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), color = Ema21Cyan)
                }
              }
            }
          }
        }

        // Collapsible 4: Pair Targets & Auto Orchestrator Scanner
        item(key = "kontrol_toggle_pairs_scanner_header") {
          KontrolCollapsibleSectionHeader(
            title = "Pair Target & Radar Auto",
            subtitle = if (botState.config.autoAltcoinMode) "Auto Altcoin ($autoUniverseCount pair)" else "${allRunningPairs.size} Pair Terpilih",
            isExpanded = isPairsSectionExpanded,
            testTag = "kontrol_toggle_pairs_scanner",
            onToggle = { isPairsSectionExpanded = !isPairsSectionExpanded },
          )
        }
        if (isPairsSectionExpanded) {
          item(key = "strategi_master_pairs") {
            BotMasterControlCard(
              botState = botState,
              runningPairs = allRunningPairs,
              autoLockedPair = autoLockedPair,
              openPositionPairs = openPositionPairs.toSet(),
              pendingFvgPairs = pendingFvgPairs.toSet(),
              monitoredPair = botMonitorPair,
              autoUniverseCount = autoUniverseCount,
              ammoAssessment = ammoAssessment,
              isInternetConnected = uiState.isInternetConnected,
              isLiveApiVerified = activeLiveStatus.isVerifiedTradeOnly,
              showBearishRegimeAlert = showRegimeAlert,
              activeSymbol = analysis?.symbol ?: uiState.selectedPair,
              onSelectMonitorPair = onSelectBotMonitorPair,
              onSetSelectionMode = onSetBotSelectionMode,
              onRemovePair = onRemoveBotActivePair,
              onResetPairs = onResetBotActivePairs,
              onOpenAssetSelectorSheet = { isAssetSheetOpen = true },
              onAutoAllocateCapital = onAutoAllocateBotCapital,
              onSwitchToBearishDefensive = onSwitchToBearishDefensive,
              onReconcilePendingOrders = onReconcilePendingOrders,
              onRequestManualResolvePendingOrder = { pendingOrderToManuallyResolve = it },
              detectedExternalTrades = detectedExternalTrades,
              onAdoptExternalTrade = onAdoptExternalTrade,
              onIgnoreExternalTrade = onIgnoreExternalTrade,
            )
          }
          item(key = "strategi_auto_orchestrator") {
            AutoAltcoinOrchestratorBotCard(
              autoAltcoinMode = botState.config.autoAltcoinMode,
              decision = uiState.orchestratorDecision,
              pendingFvgOrders = botState.pendingFvgOrders,
              targetExchange = botState.config.targetExchange,
              onToggleAutoAltcoin = onSetBotSelectionMode,
              onOpenAllScanner = onOpenAllMarketScanner,
            )
          }
        }
      }

      BotSubTab.POSISI -> {
        item(key = "posisi_history_segmented_control") {
          BotPositionsOrHistorySegmentedRow(
            selectedTab = selectedPositionsSegment,
            openPositionsCount = displayedPositions.size,
            closedTradesCount = displayedClosedTrades.size,
            onSelectTab = { selectedPositionsSegment = it },
          )
        }
        item(key = "posisi_history_animated_content") {
          AnimatedContent(
            targetState = selectedPositionsSegment,
            transitionSpec = {
              (fadeIn(animationSpec = tween(160)) togetherWith fadeOut(animationSpec = tween(120)))
                .using(SizeTransform(clip = false))
            },
            label = "positions_history_content",
          ) { segment ->
            when (segment) {
              PositionsHistoryTab.POSISI -> Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
              ) {
                if (hasExternalTradeBanner) {
                  ExternalTradeDetectionBanner(
              trades = detectedExternalTrades,
              openPositions = botState.openPositions,
              onAdoptExternalTrade = onAdoptExternalTrade,
              onIgnoreExternalTrade = onIgnoreExternalTrade,
            )
                }
                if (botState.isRunning) {
                  ActivePairsRunningCard(
                    slots = uiState.activeSlotsSummary,
                    targetExchange = botState.config.targetExchange,
                    onSelectMonitorPair = { pair ->
                      onSelectBotExchange(botState.config.targetExchange)
                      onSelectBotMonitorPair(pair)
                      selectedSubTab = BotSubTab.KONTROL
                      uiScope.launch { botListState.scrollToItem(0) }
                    },
                    availableCash = sizingQuoteCash,
                  )
                }
                OpenPositionsSection(
                  positions = displayedPositions,
                  targetExchange = botState.config.targetExchange,
                  isLiveMode = isLiveMode,
                  isProfitOnlyGuardActive = botState.config.isProfitOnlyGuardActive,
                  manualBuyPair = BotEntryGuard.resolveManualBuyPair(
                    selectedExchange = uiState.selectedExchange,
                    selectedPair = uiState.selectedPair,
                    config = botState.config,
                  ),
                  manualBuyT1Capital = sizingPlan.tranche1Capital.toDouble(),
                  slotStatuses = uiState.activeSlotsSummary,
                  onManualPaperBuy = onManualPaperBuy,
                  onClosePositionNow = onClosePositionNow,
                  onRequestEmergencyForceClose = onRequestEmergencyForceClose,
                )
              }
              PositionsHistoryTab.RIWAYAT -> ClosedTradesHistorySection(
                closedTrades = displayedClosedTrades,
                isLiveMode = isLiveMode,
                onExportCsv = triggerExportCsv,
                onExportJson = triggerExportJson,
              )
            }
          }
        }
      }

      BotSubTab.ANALISA -> {
        item(key = "aktivitas_pnl_chart") {
          PnlDetailAndChartCard(
            analytics = pnlAnalytics,
            onExportCsv = triggerExportCsv,
            onExportJson = triggerExportJson,
          )
        }
        item(key = "aktivitas_no_loss_health") {
          NoLossHealthCard(uiState.noLossHealthMetrics)
        }
        item(key = "strategi_risk_dashboard") {
          RiskManagementDashboardCard(
            metrics = uiState.riskDashboardMetrics,
            isBotRunning = botState.isRunning,
          )
        }
        item(key = "strategi_structural_4h") {
          Structural4hGatekeeperCard(
            structural = stickyBotAnalysis?.structural4h,
            quoteCurrency = portfolioSummary.quoteCurrency,
          )
        }
        item(key = "strategi_live_diagnostic") {
          BotLiveDiagnosticCard(
            diagnostic = uiState.botSignalDiagnostic,
            botState = botState,
            onApplySpotBuyLowPreset = onApplySpotBuyLowPreset,
          )
        }
        if (!botState.isRunning || isNoTradeActive) {
          item(key = "strategi_bottom_fishing_launch") {
            BottomFishingQuickLaunchCard(
              isBotRunning = botState.isRunning,
              isNoTradeActive = isNoTradeActive,
              activePair = botMonitorPair,
              onOpenBottomFishingCalculator = onOpenBottomFishingCalculator,
            )
          }
        }
        item(key = "strategi_policy_banner") {
          val botPrimaryPair = botState.config.activePairs.firstOrNull() ?: botState.config.targetExchange.pairs.first()
          ExchangePolicyBannerCard(
            exchange = botState.config.targetExchange,
            pair = botPrimaryPair,
            snapshot = uiState.policySnapshotsByExchange[botState.config.targetExchange],
            feeProfile = uiState.settings.feeProfileFor(botState.config.targetExchange, botPrimaryPair),
            policyAlerts = uiState.policyAlerts,
            isCheckingPolicy = uiState.isCheckingPolicy,
            onOpenPolicyMonitor = onOpenPolicyMonitor,
            onCheckPoliciesNow = onCheckPoliciesNow,
          )
        }
        item(key = "aktivitas_execution_logs") {
          ExecutionLogsSection(
            logs = displayedLogs,
            isLiveMode = isLiveMode,
            onExportCsv = triggerExportCsv,
            onExportJson = triggerExportJson,
          )
        }
      }
    }
  }

  val pendingEmergencyId = uiState.pendingEmergencyClosePositionId
  if (pendingEmergencyId != null) {
    val emergencyPos = displayedPositions.firstOrNull { it.id == pendingEmergencyId }
      ?: botState.openPositions.firstOrNull { it.id == pendingEmergencyId }
    EmergencyForceCloseDialog(
      position = emergencyPos,
      onConfirm = onConfirmEmergencyForceClose,
      onDismiss = onDismissEmergencyForceClose,
    )
  }

  if (isRiskSettingsSheetOpen) {
    BotRiskSettingsModalSheet(
      config = botState.config,
      riskGate = liveRiskGate,
      settings = uiState.settings,
      availableQuoteBalance = sizingQuoteCash,
      activeUsedCapital = activeUsedCapital,
      slotCount = sizingSlots,
      executionMode = botState.executionMode,
      onSaveBotConfig = { ex, pairs, strat, tf, macro, cap, allocPct, maxPos, sl, tp, trail, holdProfit, maxLoss, maxConsec, cooldown, pullback, dca ->
        onSaveBotConfig(ex, pairs, strat, tf, macro, cap, allocPct, maxPos, sl, tp, trail, holdProfit, maxLoss, maxConsec, cooldown, pullback, dca)
        isRiskSettingsSheetOpen = false
      },
      onOpenFeeEditor = onOpenFeeEditor,
      onDismiss = { isRiskSettingsSheetOpen = false },
    )
  }

  if (isAssetSheetOpen) {
    val allAvailable = uiState.availablePairsByExchange[targetEx] ?: targetEx.pairs
    BotAssetSelectorBottomSheet(
      targetExchange = targetEx,
      config = botState.config,
      allExchangePairs = allAvailable,
      openPositionPairs = openPositionPairs.toSet(),
      pendingFvgPairs = pendingFvgPairs.toSet(),
      fullMarketScan = uiState.fullMarketScanByExchange[targetEx],
      isScanningRadar = uiState.isScanningFullMarket,
      livePricesSnapshot = uiState.livePricesSnapshot,
      change24hByKey = uiState.change24hByKey,
      onRefreshRadar = { onRefreshAltcoinRadar(targetEx) },
      onPickTop7Radar = onPickTop7Radar,
      onTogglePair = onToggleBotActivePair,
      onAddPairs = { list -> if (list.isNotEmpty()) onAddBotActivePairs(list) },
      onResetPairs = onResetBotActivePairs,
      onSetSelectionMode = onSetBotSelectionMode,
      onDismiss = { isAssetSheetOpen = false },
    )
  }

  if (uiState.isBotLiveScreenExpanded) {
    LiveBotTradingMonitorDialog(
      botState = botState,
      monitorPair = botMonitorPair,
      selectedChartTf = uiState.selectedBotChartTf,
      analysis = uiState.botAdvisoryAnalysis,
      livePricesSnapshot = uiState.livePricesSnapshot,
      change24hByKey = uiState.change24hByKey,
      isRefreshing = uiState.isRefreshingBotAdvisory,
      onSelectPair = onSelectBotMonitorPair,
      onSelectTimeframe = onSelectBotChartTimeframe,
      onRefreshNow = onRefreshAdvisory,
      onClosePositionNow = onClosePositionNow,
      onRequestToggleBot = onRequestToggleBot,
      onDismiss = onCloseBotLiveScreen,
    )
  }

  pendingOrderToManuallyResolve?.let { targetPending ->
    ManualPendingResolveConfirmationDialog(
      pendingOrder = targetPending,
      onConfirm = { reason ->
        onManualResolvePendingOrder(targetPending.clientOrderId, reason)
        pendingOrderToManuallyResolve = null
      },
      onDismiss = { pendingOrderToManuallyResolve = null },
    )
  }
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
  com.example.ui.screens.bot.VirtualWalletModalDialog(
    wallets = wallets,
    onSaveWallets = onSaveWallets,
    onDismiss = onDismiss,
    allowReset = allowReset,
    isSaving = isSaving,
    errorMessage = errorMessage,
    onClearError = onClearError,
  )
}

@Composable
fun BotSafetyConfirmationDialog(
  targetRunning: Boolean,
  botState: BotState,
  settings: com.example.model.AppSettings,
  isVpsCloud: Boolean = false,
  vpsRuntimeMode: String? = null,
  vpsRuntimeModeReason: String = "",
  onConfirm: () -> Unit,
  onDismiss: () -> Unit,
) {
  com.example.ui.screens.bot.BotSafetyConfirmationDialog(
    targetRunning = targetRunning,
    botState = botState,
    settings = settings,
    isVpsCloud = isVpsCloud,
    vpsRuntimeMode = vpsRuntimeMode,
    vpsRuntimeModeReason = vpsRuntimeModeReason,
    onConfirm = onConfirm,
    onDismiss = onDismiss,
  )
}
