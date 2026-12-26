package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.BOT_MACRO_TIMEFRAME
import com.example.data.HybridBotRepositoryRouter
import com.example.data.QuantPulseRepository
import com.example.data.TradingBotRepository
import com.example.data.bot.ApiErrorRateBreaker
import com.example.data.bot.LiveManualBuyBalancePolicy
import com.example.data.bot.LiveRefPricePolicy
import com.example.data.bot.PositionMismatchDetector
import com.example.data.bot.BotEntryGuard
import com.example.data.bot.BotRiskEvaluator
import com.example.data.bot.ClockDriftGuard
import com.example.data.bot.DailyDrawdownBreaker
import com.example.data.bot.EntryDiagnosticBuilder
import com.example.data.bot.NewEntrySafetyGate
import com.example.data.bot.PublicServerClockSync
import com.example.data.bot.CapitalAmmoAssessment
import com.example.data.bot.CapitalAmmoGuard
import com.example.data.bot.CapitalSourceResolver
import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.buildCapitalPlan
import com.example.data.bot.CostGuardExitPermission
import com.example.data.bot.DowntrendStrategyDecision
import com.example.data.bot.ExitFailurePolicy
import com.example.data.bot.LivePriceFreshness
import com.example.data.bot.SafeSellQuantity
import com.example.data.bot.LiveSafetyOrderInput
import com.example.data.bot.LiveSafetyOrderPolicy
import com.example.data.bot.LiveMakerOrderExecutor
import com.example.data.bot.MakerFirstLiveGate
import com.example.data.bot.MakerFirstOrderRouter
import com.example.data.bot.MakerLimitExecution
import com.example.data.bot.MakerLimitRequest
import com.example.data.bot.MakerOrderSide
import com.example.data.bot.MakerQuote
import com.example.data.bot.NoLossHealthMetrics
import com.example.data.bot.computeNoLossHealthMetrics
import com.example.data.bot.FullMarketScanSnapshot
import com.example.data.bot.FullMarketScreener
import com.example.data.bot.OrchestrationDecision
import com.example.data.bot.ExternalTradeHistorySync
import com.example.data.bot.OrderIdentity
import com.example.data.bot.PendingOrderReconciler
import com.example.data.bot.PositionRecoveryManager
import com.example.data.bot.clearSubmittingOrder
import com.example.data.bot.markPendingReconcileState
import com.example.data.bot.persistLiveOrderState
import com.example.data.bot.persistLiveSellOutcome
import com.example.data.bot.persistOrderIntentBeforePost
import com.example.data.bot.RawLiquidityEngine
import com.example.data.bot.SlotAllocationPlan
import com.example.data.local.ExchangeApiCredentials
import com.example.data.local.ExecutionConfigStore
import com.example.data.local.ExecutionEngineConfig
import com.example.data.local.ExecutionEngineMode
import com.example.data.local.SecureApiCredentialStore
import com.example.data.local.SettingsDataStore
import com.example.data.local.SignalLedgerDatabaseHelper
import com.example.data.local.VpsConnectionStatus
import com.example.data.local.VpsConnectionTestResult
import com.example.data.network.AmbiguousOrderException
import com.example.data.network.ExchangeCandleBundle
import com.example.data.network.OrderReconcileOutcome
import com.example.data.network.OrderReconcileResult
import com.example.data.network.ExchangePolicyDetector
import com.example.data.network.VpsExchangeStatusDto
import com.example.data.quant.BearishDecisionGuard
import com.example.data.quant.BearishEntryGate
import com.example.data.quant.MomentumAlertEvaluator
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.ActiveSlotStatus
import com.example.model.AlertSoundProfile
import com.example.model.AppSettings
import com.example.model.AssetTierTag
import com.example.model.BacktestSimulationReport
import com.example.model.MomentumAlertSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotSignalDiagnostic
import com.example.model.BotState
import com.example.model.BotStrategyAdvisory
import com.example.model.BottomFishingCrashSeverity
import com.example.model.CalculatorAmountMode
import com.example.model.CalculatorOrderType
import com.example.model.CalculatorSubMode
import com.example.model.ChartIndicatorMode
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.ExternalTradeRecord
import com.example.model.ExchangeFeeProfile
import com.example.model.ExchangePolicyAlert
import com.example.model.ExchangePolicyAnnouncement
import com.example.model.ExchangePolicySnapshot
import com.example.model.ExecutionLog
import com.example.model.LiveApiConnectionStatus
import com.example.model.LiveStopChoice
import com.example.model.LiveTickerSnapshot
import com.example.model.LogStatus
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MainTab
import com.example.model.MarketAnalysisState
import com.example.model.MarketMakerSide
import com.example.model.MarketMakerSpotPlan
import com.example.model.MarketMovementAlarm
import com.example.model.MarketMovementAlarmType
import com.example.model.MarketRegime
import com.example.model.MomentumDirection
import com.example.model.OhlcvCandle
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.PerAssetDirectionalReport
import com.example.model.PolicyAlertSeverity
import com.example.model.PolicyChangeCategory
import com.example.model.RiskDashboardMetrics
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.Structural4hClassification
import com.example.model.SyncedExchangeFeeSchedule
import com.example.model.TopCoinOpportunity
import com.example.model.latestClosedCandleTimestampSec
import com.example.service.BotTradingForegroundService
import com.example.service.BackgroundServicePolicy
import com.example.service.CriticalAlertNotifier
import com.example.service.LiveGuardAlertNotifier
import com.example.service.LiveGuardAlertPolicy
import com.example.service.NetworkConnectivityMonitor
import com.example.util.CurrencyFormatter
import com.example.util.StructuredLogger
import com.example.util.PortfolioValuationCalculator
import com.example.util.RrTargetCalculator
import com.example.util.TradeFeeCalculator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.round

data class QuantPulseUiState(
  val selectedTab: MainTab = MainTab.ANALYSIS,
  val settings: AppSettings = AppSettings(),
  val selectedExchange: Exchange = Exchange.INDODAX,
  val selectedPair: String = "BTC/IDR",
  val selectedMacroTf: MacroTimeframe = MacroTimeframe.D1,
  val selectedChartTf: ChartTimeframe = ChartTimeframe.M15,
  val selectedChartIndicatorMode: ChartIndicatorMode = ChartIndicatorMode.EMA,
  val availablePairsByExchange: Map<Exchange, List<String>> = Exchange.entries.associateWith { it.pairs },
  val topOpportunitiesByExchange: Map<Exchange, List<TopCoinOpportunity>> = emptyMap(),
  val selectedScannerTimeframe: ShortTimeframe = ShortTimeframe.M15,
  val lastScannerUpdatedMillis: Long = 0L,
  val marketMovementAlarms: List<MarketMovementAlarm> = emptyList(),
  val dismissedAlarmKeys: Set<String> = emptySet(),
  val isScanningTopOpportunities: Boolean = false,
  val isCoinPickerOpen: Boolean = false,
  val marketAnalysis: MarketAnalysisState? = null,
  val selectedMarketMakerSide: MarketMakerSide? = null,
  val marketMakerEntryPriceInput: String = "",
  val customMarketMakerPlan: MarketMakerSpotPlan? = null,
  val isInitialLoading: Boolean = true,
  val isRefreshing: Boolean = false,
  val marketError: String? = null,
  val botState: BotState = BotState(),
  val selectedBotMonitorPair: String? = null,
  val selectedBotChartTf: ChartTimeframe = ChartTimeframe.M15,
  val isBotLiveScreenExpanded: Boolean = false,
  val botSignalDiagnostic: BotSignalDiagnostic? = null,
  val botAdvisoryAnalysis: MarketAnalysisState? = null,
  val botStrategyAdvisory: BotStrategyAdvisory? = null,
  val isRefreshingBotAdvisory: Boolean = false,
  val liveApiStatusByExchange: Map<Exchange, LiveApiConnectionStatus> = Exchange.entries.associateWith {
    LiveApiConnectionStatus(exchange = it)
  },
  val isVerifyingLiveApi: Boolean = false,
  val isSyncingFees: Boolean = false,
  val policySnapshotsByExchange: Map<Exchange, ExchangePolicySnapshot> = emptyMap(),
  val policyAnnouncementsByExchange: Map<Exchange, List<ExchangePolicyAnnouncement>> = emptyMap(),
  val policyAlerts: List<ExchangePolicyAlert> = emptyList(),
  val isCheckingPolicy: Boolean = false,
  val isPolicyModalOpen: Boolean = false,
  val feeEditorExchange: Exchange? = null,
  val isSettingsOpen: Boolean = false,
  val isWalletModalOpen: Boolean = false,
  val isSavingWalletBalances: Boolean = false,
  val walletModalError: String? = null,
  val pendingBotToggleTarget: Boolean? = null,
  val calculatorExchange: Exchange = Exchange.INDODAX,
  val calculatorPair: String = "BTC/IDR",
  val calculatorBuyPriceInput: String = "",
  val calculatorSellPriceInput: String = "",
  val calculatorAmountInput: String = "1000000",
  val calculatorAmountMode: CalculatorAmountMode = CalculatorAmountMode.CAPITAL,
  val calculatorBuyOrderType: CalculatorOrderType = CalculatorOrderType.TAKER,
  val calculatorSellOrderType: CalculatorOrderType = CalculatorOrderType.TAKER,
  val calculatorUseCustomFees: Boolean = false,
  val calculatorCustomBuyFeeInput: String = "",
  val calculatorCustomSellFeeInput: String = "",
  val calculatorSubMode: CalculatorSubMode = CalculatorSubMode.PROFIT_FEE,
  val bottomFishingLivePriceInput: String = "",
  val bottomFishingBudgetInput: String = "5000000",
  val bottomFishingSeverity: BottomFishingCrashSeverity = BottomFishingCrashSeverity.SHARP,
  val bottomFishingUseMakerOrders: Boolean = true,
  val livePricesSnapshot: Map<String, Double> = emptyMap(),
  val change24hByKey: Map<String, Double> = emptyMap(),
  val isRefreshingSpotHoldings: Boolean = false,
  val portfolioLastUpdatedMillis: Long = 0L,
  val isInternetConnected: Boolean = true,
  val isRuntimeHydrated: Boolean = false,
  val executionConfig: ExecutionEngineConfig = ExecutionEngineConfig(),
  val vpsTestResult: VpsConnectionTestResult = VpsConnectionTestResult(),
  val vpsConnectionError: String? = null,
  val vpsLastSyncedMillis: Long = 0L,
  val vpsLastLatencyMs: Long? = null,
  val vpsRuntimeMode: String = "unknown",
  val vpsRuntimeModeReason: String = "",
  val vpsExchangeConnectionStatus: Map<String, VpsExchangeStatusDto> = emptyMap(),
  val vpsPendingOrdersCount: Int = 0,
  val vpsLastContextMessage: String = "",
  val vpsDecisionReasonsByPair: Map<String, Map<String, Any>> = emptyMap(),
  val fullMarketScanByExchange: Map<Exchange, FullMarketScanSnapshot> = emptyMap(),
  val isScanningFullMarket: Boolean = false,
  val orchestratorDecision: OrchestrationDecision = OrchestrationDecision(),
  val perAssetDirectionalReport: PerAssetDirectionalReport? = null,
  val riskDashboardMetrics: RiskDashboardMetrics = RiskDashboardMetrics(),
  val activeSlotsSummary: List<ActiveSlotStatus> = emptyList(),
  val noLossHealthMetrics: NoLossHealthMetrics? = null,
  val orphanHoldings: List<com.example.model.OrphanHolding> = emptyList(),
  val detectedExternalTrades: List<ExternalTradeRecord> = emptyList(),
  val capitalAmmoAssessment: CapitalAmmoAssessment? = null,
  val backtestSimulationReport: BacktestSimulationReport? = null,
  val isRunningBacktest: Boolean = false,
  val bestBidAskByKey: Map<String, Pair<Double, Double>> = emptyMap(),
  val pendingEmergencyClosePositionId: String? = null,
  val snackbarMessage: String? = null,
  val backgroundServiceStoppedBySystem: Boolean = false,
  val botNavigationRequest: com.example.ui.screens.bot.BotDeepLinkRequest? = null,
) {
  fun activeFullMarketScan(): FullMarketScanSnapshot? = fullMarketScanByExchange[selectedExchange]

  fun botFullMarketScan(): FullMarketScanSnapshot? = fullMarketScanByExchange[botState.config.targetExchange]

  val unreadPolicyAlertsCount: Int
    get() = policyAlerts.count { !it.isRead && it.category != PolicyChangeCategory.FEE_OR_TAX }

  fun resolvedBotMonitorPair(): String {
    val ex = botState.config.targetExchange
    val isLive = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val validActive = botState.config.activePairs
    val openMatching = botState.openPositions
      .firstOrNull { it.isLiveOrder == isLive && it.exchange == ex }
      ?.pair
    val selected = selectedBotMonitorPair?.takeIf { candidate ->
      candidate.isNotBlank() && (
        candidate in validActive ||
          candidate in ex.pairs ||
          botState.openPositions.any { it.exchange == ex && it.pair == candidate } ||
          botState.closedTrades.any { it.exchange == ex && it.pair == candidate }
        )
    }
    return selected ?: openMatching ?: validActive.firstOrNull() ?: ex.pairs.first()
  }
}

/** Live must run the same net-floor gate as Paper, including single-pair mode. */
internal fun requiresLiveCostGate(autoAltcoinMode: Boolean): Boolean = true

/** BearishEntryGate is the single macro gate; H4/D1 downtrend must not double-block. */
internal fun liveMacroBlocked(
  bearishGateBlocked: Boolean,
  h4Down: Boolean,
  d1Down: Boolean,
  macroGuardrailEnabled: Boolean,
): Boolean = bearishGateBlocked

/** Fail-closed: new BUY is blocked when analysis is invalid or macro D1 is unavailable. */
internal fun newBuyBlockedByInvalidMacroOrData(analysis: MarketAnalysisState?): String? {
  if (analysis == null) {
    return "Analisa pasar belum tersedia — entry BUY baru ditahan (fail-closed)."
  }
  if (!analysis.isDataValid) {
    return analysis.dataInvalidReasonId ?: "Data pasar tidak valid — entry ditahan (fail-closed)."
  }
  val d1 = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.D1 }
  if (d1 == null || !d1.isDataAvailable) {
    return "Data makro D1 tidak tersedia — entry BUY baru ditahan (fail-closed)."
  }
  return null
}

/** D1 direction map for trailing-pullback adaptation. Missing D1 keeps the default 0.70% trail. */
internal fun d1DirectionMapFromUi(state: QuantPulseUiState): Map<String, MacroDirection> {
  val analyses = listOfNotNull(state.botAdvisoryAnalysis, state.marketAnalysis)
  val out = linkedMapOf<String, MacroDirection>()
  analyses.forEach { analysis ->
    val d1 = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.D1 } ?: return@forEach
    if (!d1.isDataAvailable) return@forEach
    out.putIfAbsent("${analysis.exchange.id}|${analysis.symbol}", d1.direction)
  }
  return out
}

class QuantPulseViewModel(application: Application) : AndroidViewModel(application) {
  private val repository = QuantPulseRepository(
    settingsDataStore = SettingsDataStore(application.applicationContext),
    signalLedgerHelper = SignalLedgerDatabaseHelper(application.applicationContext),
  )
  private val executionConfigStore = ExecutionConfigStore(application.applicationContext)
  private val hybridBotRouter = HybridBotRepositoryRouter(repository)
  private val credentialStore = SecureApiCredentialStore(application.applicationContext)
  private val networkMonitor = NetworkConnectivityMonitor(application.applicationContext)

  private val _uiState = MutableStateFlow(
    QuantPulseUiState(isInternetConnected = networkMonitor.isConnected.value),
  )
  val uiState: StateFlow<QuantPulseUiState> = _uiState.asStateFlow()

  private var latestCandleBundle: ExchangeCandleBundle? = null
  private var latestBotAdvisoryBundle: ExchangeCandleBundle? = null
  private val livePricesByKey = ConcurrentHashMap<String, Double>()
  private val livePriceFetchedAtByKey = ConcurrentHashMap<String, Long>()
  private val liveChange24hByKey = ConcurrentHashMap<String, Double>()
  private val atrPctByKey = ConcurrentHashMap<String, Double>()
  private val bestBidAskByKey = ConcurrentHashMap<String, Pair<Double, Double>>()
  private val previousRsiByKey = ConcurrentHashMap<String, Double>()
  private val lastAlertDispatchedMillisByKey = ConcurrentHashMap<String, Long>()
  private val botMutationMutex = Mutex()
  private val vpsSyncMutex = Mutex()
  private val liveOrderExecutionMutex = Mutex()
  private val makerOrderExecutor = LiveMakerOrderExecutor()
  private val feeSyncMutex = Mutex()
  private val policyCheckMutex = Mutex()
  private val autoVerifyMutex = Mutex()
  private var lastFeeSyncMillis = 0L
  private var lastPolicyCheckMillis = 0L
  private var lastBulkMarketPricesMillis = 0L
  private var lastLiveSpotRefreshMillis = 0L
  private var lastAutoVerifyAttemptMillis = 0L
  private var lastMultiExchangeScannerMillis = 0L
  private var lastFullMarketScanMillis = 0L
  private var lastPendingReconcileMillis = 0L
  private val pendingReconcileMutex = Mutex()
  private val externalTradeHistoryMutex = Mutex()
  private var backgroundPairScanIndex = 0
  private var binanceWsJob: Job? = null
  private var fetchAnalysisJob: Job? = null
  private var botAdvisoryJob: Job? = null
  private var scannerJob: Job? = null
  private var fullMarketScanJob: Job? = null
  private var vpsPollingJob: Job? = null
  private var clockSyncJob: Job? = null
  private val clockDriftGuard = ClockDriftGuard()
  private val apiErrorRateBreaker = ApiErrorRateBreaker()
  private val publicServerClockSync = PublicServerClockSync { exchange ->
    repository.liveSpotTradingClient.syncPublicServerClock(exchange)
  }
  @Volatile private var dailyDrawdownState = DailyDrawdownBreaker.BreakerState()
  @Volatile private var lastPersistedDrawdownState = DailyDrawdownBreaker.BreakerState()
  @Volatile private var lastPersistedClockSnapshot = ClockDriftGuard.Snapshot()
  @Volatile private var lastCandleSyncMillis = 0L
  @Volatile var lastPositionEvalHeartbeatMillis: Long = 0L

  private fun activeTradingRepository(
    config: ExecutionEngineConfig = _uiState.value.executionConfig,
  ): TradingBotRepository = hybridBotRouter.forMode(config.executionMode)

  init {
    viewModelScope.launch {
      val initialData = repository.appDataFlow.first()
      dailyDrawdownState = repository.loadDailyDrawdownBreaker()
      lastPersistedDrawdownState = dailyDrawdownState
      val restoredClock = repository.loadClockSyncSnapshot()
      clockDriftGuard.restore(restoredClock)
      lastPersistedClockSnapshot = restoredClock
      val initialExecRaw = executionConfigStore.executionConfigFlow.first()
      val initialExecConfig = initialExecRaw.copy(
        vpsBaseUrl = initialExecRaw.vpsBaseUrl.ifBlank { initialData.settings.customVpsUrl },
        vpsApiToken = initialExecRaw.vpsApiToken.ifBlank { initialData.settings.apiToken },
      )
      if (initialExecConfig != initialExecRaw || initialExecConfig.vpsApiToken.isNotBlank()) {
        executionConfigStore.saveExecutionConfig(initialExecConfig)
      }
      val syncedInitialSettings = initialData.settings.copy(
        customVpsUrl = initialExecConfig.vpsBaseUrl,
        apiToken = initialExecConfig.vpsApiToken,
      )
      if (initialData.settings.apiToken.isNotBlank()) {
        repository.saveAppSettings(syncedInitialSettings)
      }
      val targetEx = initialData.botState.config.targetExchange
      val resolvedRestored = resolveRestoredBotRunningState(
        persistedBot = initialData.botState,
        hasStoredCredentialsForTarget = credentialStore.hasCredentials(targetEx),
      )
      val startupRecovery = repository.positionRecoveryManager.reconcileOnStartupOrRestart(
        botState = resolvedRestored,
        settings = syncedInitialSettings,
        livePricesByKey = livePricesByKey,
        bestBidAskByKey = bestBidAskByKey,
      )
      val restoredBot = startupRecovery.updatedBotState.also { resolved ->
        if (resolved != initialData.botState) {
          repository.saveBotState(resolved)
        }
      }

      val storedStatuses = Exchange.entries.associateWith { ex ->
        if (credentialStore.hasCredentials(ex)) {
          LiveApiConnectionStatus(
            exchange = ex,
            maskedApiKey = credentialStore.getMaskedApiKey(ex),
            verificationMessage = if (restoredBot.isRunning &&
              restoredBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
              restoredBot.config.targetExchange == ex
            ) {
              "API Key terenkripsi tersimpan. Memverifikasi ulang izin Trade-Only secara otomatis..."
            } else {
              "API Key terenkripsi tersimpan. Menghubungkan otomatis saat online..."
            },
          )
        } else {
          LiveApiConnectionStatus(exchange = ex)
        }
      }
      _uiState.update { state ->
        val syncedSelectedExchange = if (restoredBot.executionMode == BotExecutionMode.PAPER_SIMULATION) {
          restoredBot.config.targetExchange
        } else {
          state.selectedExchange
        }
        val syncedSelectedPair = if (restoredBot.executionMode == BotExecutionMode.PAPER_SIMULATION) {
          restoredBot.config.activePairs.firstOrNull { pair ->
            pair in syncedSelectedExchange.pairs ||
              pair.endsWith("/${syncedSelectedExchange.quoteCurrency}", ignoreCase = true)
          } ?: syncedSelectedExchange.pairs.first()
        } else {
          state.selectedPair
        }
        val updated = state.copy(
          selectedExchange = syncedSelectedExchange,
          selectedPair = syncedSelectedPair,
          settings = syncedInitialSettings,
          executionConfig = initialExecConfig,
          botState = restoredBot,
          detectedExternalTrades = restoredBot.detectedExternalTrades,
          liveApiStatusByExchange = storedStatuses,
          policySnapshotsByExchange = initialData.policySnapshots,
          policyAlerts = initialData.policyAlerts.filter { it.category != PolicyChangeCategory.FEE_OR_TAX },
          isInternetConnected = networkMonitor.isConnected.value,
          isRuntimeHydrated = true,
        )
        enrichStateWithRiskAndSlots(
          updated.copy(
            botSignalDiagnostic = buildDiagnosticFor(updated),
            botStrategyAdvisory = buildBotAdvisoryFor(updated),
          ),
        )
      }

      val hasActiveLiveOnInit = restoredBot.openPositions.any { it.isLiveOrder }
      val hasActivePendingOnInit = restoredBot.pendingOrders.any { it.isActive }
      if (initialExecConfig.isVpsCloud) {
        if (ExecutionEngineMode.shouldStopForegroundServiceForVps(hasActiveLiveOnInit, hasActivePendingOnInit)) {
          BotTradingForegroundService.stop(getApplication())
        } else {
          BotTradingForegroundService.startOrSync(getApplication())
        }
      } else if (restoredBot.isRunning || hasActiveLiveOnInit || hasActivePendingOnInit) {
        BotTradingForegroundService.startOrSync(getApplication())
      }
      if (initialData.settings.alertSettings.pushNotificationsEnabled) {
        CriticalAlertNotifier.ensureHighPriorityChannel(getApplication())
      }
      LiveGuardAlertNotifier.ensureChannel(getApplication())
      startPublicServerClockSyncLoop()
      if (restoredBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
        launch { reconcilePendingOrdersInternal(force = true) }
        launch { syncExternalTradeHistoryInternal() }
      }

      // Observe ExecutionConfigStore reactively so UI & repository mode switch immediately without APK restart
      launch {
        executionConfigStore.executionConfigFlow.collect { reactiveConfig ->
          _uiState.update { state ->
            state.copy(
              executionConfig = reactiveConfig,
              settings = state.settings.copy(
                customVpsUrl = reactiveConfig.vpsBaseUrl,
                apiToken = reactiveConfig.vpsApiToken,
              ),
              vpsConnectionError = if (!reactiveConfig.isVpsCloud) null else state.vpsConnectionError,
            )
          }
          val curBot = _uiState.value.botState
          val hasLive = curBot.openPositions.any { it.isLiveOrder }
          val hasPending = curBot.pendingOrders.any { it.isActive }
          if (reactiveConfig.isVpsCloud) {
            if (ExecutionEngineMode.shouldStopForegroundServiceForVps(hasLive, hasPending)) {
              BotTradingForegroundService.stop(getApplication())
            } else {
              BotTradingForegroundService.startOrSync(getApplication())
              ExecutionEngineMode.vpsSwitchBlockReason(hasLive, hasPending)?.let { reason ->
                _uiState.update { state ->
                  state.copy(snackbarMessage = state.snackbarMessage ?: reason)
                }
              }
            }
            ensureVpsPollingLoopActive()
          } else {
            vpsPollingJob?.cancel()
            vpsPollingJob = null
            if (curBot.isRunning || hasLive || hasPending) {
              BotTradingForegroundService.startOrSync(getApplication())
            }
          }
        }
      }

      // Observe live internet availability so bot pauses HTTP gracefully offline & auto-resumes online
      launch {
        var prevConnected = networkMonitor.isConnected.value
        networkMonitor.isConnected.collect { connected ->
          _uiState.update { it.copy(isInternetConnected = connected) }
          if (connected && !prevConnected) {
            onInternetRestored()
          } else if (!connected && prevConnected) {
            binanceWsJob?.cancel()
            val curBot = _uiState.value.botState
            if (curBot.isRunning) {
              appendRuntimeSystemLog(
                action = "MENUNGGU INTERNET",
                detailId = "Koneksi internet terputus. Bot tetap aktif dan akan otomatis lanjut saat online.",
                status = LogStatus.WARNING,
              )
            }
          }
          prevConnected = connected
        }
      }

      // Initial real-time fetch + auto-verify saved Trade-Only API keys + start Binance WebSocket
      if (networkMonitor.isConnected.value) {
        launch { autoVerifyAllStoredCredentials() }
        if (initialData.settings.autoSyncFees) {
          launch { syncAllExchangeFees(showFeedback = false) }
        }
        launch { checkAllExchangePolicies(showFeedback = false) }
        launch { refreshExchangeCatalogAndOpportunities(_uiState.value.selectedExchange) }
        launch { refreshFullMarketAltcoinScreener(_uiState.value.selectedExchange, forceRefresh = false) }
        launch { refreshBulkMarketPricesForPortfolio(_uiState.value.selectedExchange) }
        fetchFullMarketAnalysis(showSpinner = false)
        restartStreamIfBinance()
      }

      // 3-second real-time ticker polling loop (skips cleanly while offline)
      launch {
        while (isActive) {
          delay(3_000L)
          if (!networkMonitor.isConnected.value) continue
          val s = _uiState.value
          val wsRecent = s.selectedExchange == Exchange.BINANCE &&
            s.marketAnalysis?.isWebSocketLive == true &&
            (System.currentTimeMillis() - (s.marketAnalysis.updatedAtMillis)) < 2_500L

          if (!wsRecent) {
            val res = repository.fetchLiveTicker(s.selectedExchange, s.selectedPair)
            res.onSuccess { ticker ->
              applyLiveTicker(ticker)
            }
          }

          val botEx = s.botState.config.targetExchange
          val botPair = s.resolvedBotMonitorPair()
          if ((s.botState.isRunning || s.selectedTab == MainTab.BOT_TRADING) &&
            (botEx != s.selectedExchange || botPair != s.selectedPair)
          ) {
            launch {
              repository.fetchLiveTicker(botEx, botPair).onSuccess { botTicker ->
                applyBotMonitorLiveTicker(botTicker)
              }
            }
          }
        }
      }

      // 10-second full OHLCV indicator recalculation & continuous bot execution loop
      launch {
        while (isActive) {
          delay(10_000L)
          if (!networkMonitor.refreshNow()) {
            _uiState.update { it.copy(isInternetConnected = false) }
            continue
          }
          val nowMs = System.currentTimeMillis()
          val botNow = _uiState.value.botState
          val targetEx = botNow.config.targetExchange

          // Keep Live Trade-Only API verification fresh if bot is active with saved keys
          if (botNow.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
            !isExchangeVerifiedTradeOnly(targetEx) &&
            credentialStore.hasCredentials(targetEx) &&
            (nowMs - lastAutoVerifyAttemptMillis) >= 15_000L
          ) {
            launch { autoVerifyAllStoredCredentials() }
          }

          if (_uiState.value.settings.autoSyncFees &&
            (nowMs - lastFeeSyncMillis) >= 300_000L
          ) {
            launch { syncAllExchangeFees(showFeedback = false) }
          }
          if ((nowMs - lastPolicyCheckMillis) >= 300_000L) {
            launch { checkAllExchangePolicies(showFeedback = false) }
          }
          val isLiveConnected = isExchangeVerifiedTradeOnly(targetEx)
          if ((botNow.openPositions.isNotEmpty() || isLiveConnected || botNow.isRunning) &&
            (nowMs - lastBulkMarketPricesMillis) >= 15_000L
          ) {
            launch { refreshBulkMarketPricesForPortfolio(targetEx) }
          }
          if (botNow.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
            isLiveConnected &&
            (nowMs - lastLiveSpotRefreshMillis) >= 30_000L
          ) {
            launch { refreshLiveSpotHoldings(showFeedback = false) }
          }
          if (botNow.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
            isLiveConnected &&
            botNow.pendingOrders.any { it.isActive } &&
            (nowMs - lastPendingReconcileMillis) >= 20_000L
          ) {
            launch { reconcilePendingOrdersInternal(force = false) }
          }
          if ((nowMs - lastMultiExchangeScannerMillis) >= 60_000L && !_uiState.value.isScanningTopOpportunities) {
            launch { refreshAllExchangesMomentumScanner(timeframe = _uiState.value.selectedScannerTimeframe) }
          }
          if ((nowMs - lastFullMarketScanMillis) >= 30_000L && !_uiState.value.isScanningFullMarket) {
            val activeEx = _uiState.value.selectedExchange
            val botEx = _uiState.value.botState.config.targetExchange
            launch {
              refreshFullMarketAltcoinScreener(activeEx, forceRefresh = false)
              if (botEx != activeEx) {
                refreshFullMarketAltcoinScreener(botEx, forceRefresh = false)
              }
            }
          }
          fetchFullMarketAnalysis(showSpinner = false)
          evaluateBackgroundBotPairsIfNeeded()
        }
      }
    }
  }

  fun selectTab(tab: MainTab) {
    _uiState.update { it.copy(selectedTab = tab) }
    if (tab == MainTab.BOT_TRADING) {
      val botEx = _uiState.value.botState.config.targetExchange
      viewModelScope.launch {
        refreshBulkMarketPricesForPortfolio(botEx)
        if (_uiState.value.fullMarketScanByExchange[botEx] == null && !_uiState.value.isScanningFullMarket) {
          refreshFullMarketAltcoinScreener(botEx, forceRefresh = false)
        }
      }
      refreshBotAdvisoryAnalysisIfNeeded(force = false)
    }
  }

  fun navigateToBotSection(target: com.example.ui.screens.bot.BotDeepLinkTarget) {
    val req = com.example.ui.screens.bot.BotDeepLinkRequest(
      target = target,
      requestId = System.nanoTime(),
    )
    _uiState.update { it.copy(selectedTab = MainTab.BOT_TRADING, botNavigationRequest = req) }
    selectTab(MainTab.BOT_TRADING)
  }

  fun consumeBotNavigationRequest() {
    _uiState.update { it.copy(botNavigationRequest = null) }
  }

  fun selectExchange(exchange: Exchange) {
    selectExchangeAndPair(exchange = exchange, pair = exchange.pairs.first(), syncPaperBot = true)
  }

  private fun selectExchangeAndPair(
    exchange: Exchange,
    pair: String,
    syncPaperBot: Boolean = true,
  ) {
    val normalizedPair = pair.trim().uppercase()
    latestCandleBundle = null
    fetchAnalysisJob?.cancel()
    if (syncPaperBot || exchange != _uiState.value.botState.config.targetExchange) {
      botAdvisoryJob?.cancel()
    }
    _uiState.update {
      it.copy(
        selectedExchange = exchange,
        selectedPair = normalizedPair,
        marketAnalysis = null,
        marketMovementAlarms = emptyList(),
        marketMakerEntryPriceInput = "",
        customMarketMakerPlan = null,
        isCoinPickerOpen = false,
        isInitialLoading = true,
        marketError = null,
      )
    }
    if (syncPaperBot && _uiState.value.botState.executionMode == BotExecutionMode.PAPER_SIMULATION) {
      syncPaperBotToActiveExchange(
        exchange = exchange,
        preferredPair = normalizedPair,
        showFeedback = false,
      )
    }
    restartStreamIfBinance()
    fetchAnalysisJob = viewModelScope.launch {
      launch { refreshExchangeCatalogAndOpportunities(exchange) }
      launch { refreshFullMarketAltcoinScreener(exchange, forceRefresh = false) }
      launch { refreshBulkMarketPricesForPortfolio(exchange) }
      if (_uiState.value.settings.autoSyncFees) {
        launch { syncSingleExchangeFee(exchange, normalizedPair) }
      }
      launch { checkSingleExchangePolicy(exchange, normalizedPair) }
      fetchFullMarketAnalysis(showSpinner = true)
    }
  }

  private fun syncPaperBotToActiveExchange(
    exchange: Exchange,
    preferredPair: String? = null,
    showFeedback: Boolean = false,
  ) {
    viewModelScope.launch {
      var changed = false
      var needsRunningSync = false
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        if (currentBot.executionMode != BotExecutionMode.PAPER_SIMULATION) return@withLock
        if (currentBot.config.targetExchange == exchange) return@withLock
        val candidatePair = preferredPair ?: exchange.pairs.first()
        val feeProfile = _uiState.value.settings.feeProfileFor(exchange, candidatePair)
        val updatedConfig = syncBotConfigToExchange(
          oldConfig = currentBot.config,
          newExchange = exchange,
          feeProfile = feeProfile,
          preferredPair = preferredPair,
        )
        val updatedBot = currentBot.copy(config = updatedConfig)
        repository.saveBotState(updatedBot)
        changed = true
        needsRunningSync = updatedBot.isRunning
        val primaryQuote = exchange.quoteCurrencyForPair(
          updatedConfig.activePairs.firstOrNull() ?: exchange.pairs.first(),
        )
        _uiState.update { state ->
          val next = state.copy(
            botState = updatedBot,
            snackbarMessage = if (showFeedback) {
              "Bot Simulasi disesuaikan ke ${exchange.displayName} ($primaryQuote)"
            } else {
              state.snackbarMessage
            },
          )
          next.copy(
            botSignalDiagnostic = buildDiagnosticFor(next),
            botStrategyAdvisory = buildBotAdvisoryFor(next),
          )
        }
      }
      if (changed) {
        if (needsRunningSync && !_uiState.value.executionConfig.isVpsCloud) {
          BotTradingForegroundService.startOrSync(getApplication())
        }
        refreshBotAdvisoryAnalysisIfNeeded(force = false)
      }
    }
  }

  fun selectBotTargetExchange(exchange: Exchange) {
    viewModelScope.launch {
      var shouldSyncAnalysis = false
      var primaryPairForSync = exchange.pairs.first()
      var needsRunningSync = false
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        if (currentBot.config.targetExchange == exchange) {
          shouldSyncAnalysis = currentBot.executionMode == BotExecutionMode.PAPER_SIMULATION &&
            _uiState.value.selectedExchange != exchange
          primaryPairForSync = currentBot.config.activePairs.firstOrNull() ?: exchange.pairs.first()
          return@withLock
        }
        val feeProfile = _uiState.value.settings.feeProfileFor(exchange, exchange.pairs.first())
        val updatedConfig = syncBotConfigToExchange(
          oldConfig = currentBot.config,
          newExchange = exchange,
          feeProfile = feeProfile,
        )
        primaryPairForSync = updatedConfig.activePairs.firstOrNull() ?: exchange.pairs.first()
        val isLiveMode = currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
        val needsVerificationPause = currentBot.isRunning &&
          isLiveMode &&
          !isExchangeVerifiedTradeOnly(exchange)
        val updatedBot = currentBot.copy(
          config = updatedConfig,
          isRunning = if (needsVerificationPause) false else currentBot.isRunning,
        )
        repository.saveBotState(updatedBot)
        needsRunningSync = updatedBot.isRunning || needsVerificationPause
        shouldSyncAnalysis = currentBot.executionMode == BotExecutionMode.PAPER_SIMULATION &&
          _uiState.value.selectedExchange != exchange

        val quote = exchange.quoteCurrencyForPair(primaryPairForSync)
        _uiState.update { state ->
          val next = state.copy(
            botState = updatedBot,
            snackbarMessage = when {
              needsVerificationPause ->
                "Bursa bot diubah ke ${exchange.displayName}. Bot dijeda — verifikasi API ${exchange.displayName} dulu."
              currentBot.executionMode == BotExecutionMode.PAPER_SIMULATION ->
                "Bot Simulasi disesuaikan ke ${exchange.displayName} ($quote)"
              else ->
                "Bursa target bot diatur ke ${exchange.displayName} ($quote)"
            },
          )
          val enriched = next.copy(
            botSignalDiagnostic = buildDiagnosticFor(next),
            botStrategyAdvisory = buildBotAdvisoryFor(next),
          )
          enrichStateWithRiskAndSlots(enriched)
        }
      }

      if (needsRunningSync && !_uiState.value.executionConfig.isVpsCloud) {
        BotTradingForegroundService.startOrSync(getApplication())
      }
      if (shouldSyncAnalysis) {
        selectExchangeAndPair(exchange = exchange, pair = primaryPairForSync, syncPaperBot = false)
      } else {
        launch { refreshBulkMarketPricesForPortfolio(exchange) }
        if (_uiState.value.fullMarketScanByExchange[exchange] == null && !_uiState.value.isScanningFullMarket) {
          launch { refreshFullMarketAltcoinScreener(exchange, forceRefresh = false) }
        }
        if (_uiState.value.settings.autoSyncFees) {
          launch { syncSingleExchangeFee(exchange, primaryPairForSync) }
        }
        refreshBotAdvisoryAnalysisIfNeeded(force = false)
      }
    }
  }

  fun selectPair(pair: String) {
    val normalized = pair.trim().uppercase()
    latestCandleBundle = null
    fetchAnalysisJob?.cancel()
    _uiState.update {
      it.copy(
        selectedPair = normalized,
        marketAnalysis = null,
        marketMakerEntryPriceInput = "",
        customMarketMakerPlan = null,
        isCoinPickerOpen = false,
        isInitialLoading = true,
        marketError = null,
      )
    }
    restartStreamIfBinance()
    fetchAnalysisJob = viewModelScope.launch {
      val activeEx = _uiState.value.selectedExchange
      if (_uiState.value.settings.autoSyncFees) {
        launch { syncSingleExchangeFee(activeEx, normalized) }
      }
      launch { checkSingleExchangePolicy(activeEx, normalized) }
      fetchFullMarketAnalysis(showSpinner = true)
    }
  }

  fun selectScannerOpportunity(exchange: Exchange, pair: String) {
    if (exchange == _uiState.value.selectedExchange) {
      selectPair(pair)
    } else {
      selectExchangeAndPair(exchange = exchange, pair = pair, syncPaperBot = true)
    }
  }

  fun loadCoinIntoAnalyzer(exchange: Exchange, pair: String) {
    _uiState.update { it.copy(selectedTab = MainTab.ANALYSIS) }
    selectScannerOpportunity(exchange = exchange, pair = pair)
  }

  fun selectScannerTimeframe(timeframe: ShortTimeframe) {
    if (_uiState.value.selectedScannerTimeframe == timeframe &&
      _uiState.value.topOpportunitiesByExchange.size == Exchange.entries.size
    ) {
      return
    }
    _uiState.update { it.copy(selectedScannerTimeframe = timeframe) }
    scannerJob?.cancel()
    scannerJob = viewModelScope.launch {
      refreshAllExchangesMomentumScanner(timeframe = timeframe)
    }
  }

  fun refreshMomentumScannerNow() {
    if (!networkMonitor.refreshNow()) {
      _uiState.update {
        it.copy(
          isInternetConnected = false,
          snackbarMessage = "Koneksi internet offline — tidak dapat memindai RSI saat ini.",
        )
      }
      return
    }
    scannerJob?.cancel()
    scannerJob = viewModelScope.launch {
      refreshAllExchangesMomentumScanner(timeframe = _uiState.value.selectedScannerTimeframe)
    }
  }

  fun openCoinPicker() {
    _uiState.update { it.copy(isCoinPickerOpen = true) }
    val activeEx = _uiState.value.selectedExchange
    if ((_uiState.value.availablePairsByExchange[activeEx]?.size ?: 0) <= activeEx.pairs.size) {
      viewModelScope.launch {
        val pairs = repository.fetchSupportedPairs(activeEx)
        _uiState.update { state ->
          state.copy(availablePairsByExchange = state.availablePairsByExchange + (activeEx to pairs))
        }
      }
    }
    if (_uiState.value.fullMarketScanByExchange[activeEx] == null && !_uiState.value.isScanningFullMarket) {
      refreshFullMarketAltcoinScreenerNow(activeEx, forceRefresh = false)
    }
  }

  fun closeCoinPicker() {
    _uiState.update { it.copy(isCoinPickerOpen = false) }
  }

  fun refreshFullMarketAltcoinScreenerNow(
    exchange: Exchange = _uiState.value.selectedExchange,
    forceRefresh: Boolean = true,
  ) {
    if (!networkMonitor.refreshNow()) {
      _uiState.update {
        it.copy(
          isInternetConnected = false,
          snackbarMessage = "Koneksi internet offline — tidak dapat memindai Altcoin Radar saat ini.",
        )
      }
      return
    }
    fullMarketScanJob?.cancel()
    fullMarketScanJob = viewModelScope.launch {
      refreshFullMarketAltcoinScreener(exchange = exchange, forceRefresh = forceRefresh)
    }
  }

  fun selectAltcoinFromRadar(
    exchange: Exchange,
    symbol: String,
    applyToBot: Boolean = false,
  ) {
    _uiState.update { it.copy(isCoinPickerOpen = false) }
    selectScannerOpportunity(exchange = exchange, pair = symbol)
    if (applyToBot) {
      viewModelScope.launch {
        botMutationMutex.withLock {
          val currentBot = _uiState.value.botState
          if (currentBot.isRunning) {
            _uiState.update {
              it.copy(snackbarMessage = "Hentikan bot terlebih dahulu untuk mengubah daftar pair.")
            }
            return@withLock
          }
          val baseAsset = symbol.substringBefore('/').trim().uppercase(Locale.US)
          if (baseAsset in QuantIndicatorEngine.STABLECOIN_BASES) {
            _uiState.update {
              it.copy(snackbarMessage = "Pair stablecoin ($symbol) dikecualikan dari target trading bot.")
            }
            return@withLock
          }
          val feeProfile = _uiState.value.settings.feeProfileFor(exchange, symbol)
          val syncedConfig = if (currentBot.config.targetExchange != exchange) {
            syncBotConfigToExchange(currentBot.config, exchange, feeProfile, preferredPair = symbol)
              .copy(autoAltcoinMode = false)
          } else {
            val nextPairs = (currentBot.config.activePairs + symbol).take(7).toSet()
            currentBot.config.copy(
              autoAltcoinMode = false,
              activePairs = nextPairs,
              maxOpenPositions = maxOf(currentBot.config.maxOpenPositions, nextPairs.size).coerceIn(1, 7),
              isTop7RadarSynced = false,
            )
          }
          val updatedBot = currentBot.copy(config = syncedConfig)
          val execConfig = _uiState.value.executionConfig
          activeTradingRepository(execConfig).saveBotConfig(updatedBot, execConfig)
          _uiState.update { state ->
            val scan = state.fullMarketScanByExchange[exchange]
            val decision = buildOrchestrationWithMultiSlot(
              botState = updatedBot,
              scan = scan,
              btcRegime = state.marketAnalysis?.marketRegime,
              liveStatus = state.liveApiStatusByExchange[exchange],
            )
            enrichStateWithRiskAndSlots(
              state.copy(
                botState = updatedBot,
                selectedBotMonitorPair = symbol,
                orchestratorDecision = decision,
                snackbarMessage = "Target $symbol (${exchange.displayName}) ditambahkan ke pantauan bot",
              ),
            )
          }
        }
      }
    }
  }

  fun selectMacroTimeframe(tf: MacroTimeframe) {
    _uiState.update { it.copy(selectedMacroTf = tf) }
    val bundle = latestCandleBundle
    if (bundle != null) {
      val feeProfile = _uiState.value.settings.feeProfileFor(bundle.ticker.exchange, bundle.ticker.symbol)
      val baseAnalysis = repository.recomputeAnalysisPure(
        bundle = bundle,
        macroTf = tf,
        chartTf = _uiState.value.selectedChartTf,
        feeProfile = feeProfile,
        previousAudited = _uiState.value.marketAnalysis,
      )
      val updatedAnalysis = applyManualRrToAnalysis(baseAnalysis, _uiState.value.settings) ?: baseAnalysis
      _uiState.update {
        val next = it.copy(
          marketAnalysis = updatedAnalysis,
          customMarketMakerPlan = buildCustomPlanIfNeeded(updatedAnalysis, it.marketMakerEntryPriceInput, it.settings),
        )
        next.copy(
          botSignalDiagnostic = buildDiagnosticFor(next),
          botStrategyAdvisory = buildBotAdvisoryFor(next),
        )
      }
    } else {
      viewModelScope.launch { fetchFullMarketAnalysis(showSpinner = false) }
    }
  }

  fun selectChartTimeframe(tf: ChartTimeframe) {
    _uiState.update { state ->
      state.copy(
        selectedChartTf = tf,
        marketAnalysis = state.marketAnalysis?.copy(selectedChartTf = tf),
      )
    }
    val bundle = latestCandleBundle ?: return
    val snap = _uiState.value
    viewModelScope.launch {
      val report = withContext(Dispatchers.IO) {
        computePerAssetDirectionalReportFor(
          exchange = bundle.ticker.exchange,
          symbol = bundle.ticker.symbol,
          chartTf = tf,
          bundle = bundle,
          settings = snap.settings,
          botConfig = snap.botState.config,
        )
      }
      _uiState.update { cur ->
        if (cur.selectedExchange == bundle.ticker.exchange &&
          cur.selectedPair == bundle.ticker.symbol &&
          cur.selectedChartTf == tf
        ) {
          cur.copy(perAssetDirectionalReport = report)
        } else {
          cur
        }
      }
    }
  }

  fun selectChartIndicatorMode(mode: ChartIndicatorMode) {
    _uiState.update { it.copy(selectedChartIndicatorMode = mode) }
  }

  fun selectMarketMakerSide(side: MarketMakerSide) {
    _uiState.update { current ->
      val nextSide = if (current.selectedMarketMakerSide == side) null else side
      val customPlan = buildCustomPlanIfNeeded(current.marketAnalysis, current.marketMakerEntryPriceInput, current.settings)
      current.copy(
        selectedMarketMakerSide = nextSide,
        customMarketMakerPlan = customPlan,
      )
    }
  }

  fun updateMarketMakerEntryPrice(rawInput: String) {
    _uiState.update { current ->
      val customPlan = buildCustomPlanIfNeeded(current.marketAnalysis, rawInput, current.settings)
      current.copy(
        marketMakerEntryPriceInput = rawInput,
        customMarketMakerPlan = customPlan,
      )
    }
  }

  fun applyMarketMakerPriceToSellMode(price: Double) {
    val quote = _uiState.value.marketAnalysis?.quoteCurrency ?: _uiState.value.selectedExchange.quoteCurrency
    val formattedPlain = formatPlainEditablePrice(price, quote)
    _uiState.update { current ->
      val customPlan = buildCustomPlanIfNeeded(current.marketAnalysis, formattedPlain, current.settings)
      current.copy(
        selectedMarketMakerSide = MarketMakerSide.SELL,
        marketMakerEntryPriceInput = formattedPlain,
        customMarketMakerPlan = customPlan,
      )
    }
  }

  /** Manual Antri Beli from the 40/40/20 level cards (simulation by default, live only via gate). */
  fun placeAntriBuyOrder(zoneIndex: Int, price: Double, allocationPct: Double) {
    viewModelScope.launch {
      refreshDrawdownFromCurrentEquity()
      val gate = evaluateNewBuySafety()
      if (!gate.allowed) {
        StructuredLogger.log(
          StructuredLogger.Event.ENTRY_BLOCKED,
          StructuredLogger.newCorrelationId(),
          mapOf("path" to "ANTRI_BUY", "reason" to gate.reasonCode, "detail" to gate.reasonDetail),
        )
        maybeDispatchLiveGuardForGate(gate)
        _uiState.update { it.copy(snackbarMessage = gate.blockReasonForUi) }
        return@launch
      }
      val pre = _uiState.value
      if (pre.botState.openPositionsCorrupt) {
        _uiState.update {
          it.copy(snackbarMessage = "Data posisi terbuka rusak. Entry baru diblokir sampai record korup dipulihkan.")
        }
        return@launch
      }
      val antriAnalysis = pre.botAdvisoryAnalysis?.takeIf {
        it.exchange == pre.botState.config.targetExchange && it.symbol.equals(pre.selectedPair, ignoreCase = true)
      } ?: pre.marketAnalysis?.takeIf {
        it.exchange == pre.botState.config.targetExchange && it.symbol.equals(pre.selectedPair, ignoreCase = true)
      }
      newBuyBlockedByInvalidMacroOrData(antriAnalysis)?.let { reason ->
        _uiState.update { it.copy(snackbarMessage = reason) }
        return@launch
      }
      if (pre.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY && !MakerFirstLiveGate.ENABLED) {
        releaseLocalMakerPendingsIfNeeded()
        _uiState.update { it.copy(snackbarMessage = "Antri Beli maker belum aktif di mode Live.") }
        return@launch
      }
      // Real exchange precision only matters on the LIVE maker path; simulation keeps exact card prices.
      val needsLiveQuantization =
        pre.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY && MakerFirstLiveGate.ENABLED
      val quantRules = if (needsLiveQuantization) {
        repository.liveSpotTradingClient.quantizationRules(
          pre.botState.config.targetExchange,
          pre.selectedPair,
        )
      } else {
        null
      }
      var liveAttempt: LiveAttempt? = null
      botMutationMutex.withLock {
        val s = _uiState.value
        val ex = s.botState.config.targetExchange
        val pair = s.selectedPair
        val quote = ex.quoteCurrencyForPair(pair)
        val feeProfile = s.settings.feeProfileFor(ex, pair)
        val activeBuys = s.botState.pendingOrders.filter {
          it.isActive && it.side.equals("BUY", ignoreCase = true) &&
            it.exchange == ex && it.pair.equals(pair, ignoreCase = true)
        }
        val plan = com.example.data.bot.AntriBuyPlanner.plan(
          com.example.data.bot.AntriBuyPlanInput(
            zoneIndex = zoneIndex,
            price = price,
            allocationPct = allocationPct,
            freeQuote = s.botState.freeQuoteFor(ex, quote),
            allocationBaseQuote = s.botState.antriBuyAllocationBase(ex, quote, pair),
            tickSize = quantRules?.tickSize ?: 1.0,
            stepSize = quantRules?.stepSize ?: 0.00000001,
            minNotional = if (needsLiveQuantization) {
              quantRules?.minNotional?.takeIf { it > 0.0 } ?: CapitalAmmoGuard.minimumOrderFor(ex, quote)
            } else {
              0.0
            },
            simulation = s.botState.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
            makerGateEnabled = MakerFirstLiveGate.ENABLED,
            postOnlySupported = MakerFirstOrderRouter.supportsPostOnly(ex),
            activeBuyLevels = activeBuys.size,
            hasActiveNonMakerBuy = activeBuys.any { !it.isMaker },
          ),
        )
        when (plan) {
          is com.example.data.bot.AntriBuyPlan.Rejected ->
            _uiState.update { it.copy(snackbarMessage = "Antri Beli ditolak: ${plan.reason}") }

          is com.example.data.bot.AntriBuyPlan.Place -> {
            val clientOrderId = if (ex == Exchange.BINANCE) {
              java.util.UUID.randomUUID().toString()
            } else {
              "qp" + java.util.UUID.randomUUID().toString().replace("-", "")
            }
            val pending = PendingOrder(
              clientOrderId = clientOrderId,
              exchange = ex,
              pair = pair,
              side = "BUY",
              createdAtMillis = System.currentTimeMillis(),
              sentQuoteAmount = plan.quoteAmount,
              sentCoinQty = plan.coinQty,
              limitPrice = plan.limitPrice,
              makerLevel = zoneIndex,
              isMaker = true,
            )
            val locked = PendingOrderReconciler.markPending(s.botState, pending)
            if (locked.pendingOrders.none { it.clientOrderId == clientOrderId && it.isActive }) {
              _uiState.update { it.copy(snackbarMessage = "Antri Beli ditolak: batas level atau saldo terreservasi.") }
              return@withLock
            }
            repository.saveBotState(locked)
            _uiState.update {
              it.copy(
                botState = locked,
                snackbarMessage = if (plan.useLiveApi) {
                  "Limit Buy maker level ${zoneIndex + 1} dikirim..."
                } else {
                  "Antri Beli simulasi level ${zoneIndex + 1} di ${CurrencyFormatter.formatPrice(plan.limitPrice, quote)}."
                },
              )
            }
            if (plan.useLiveApi) liveAttempt = LiveAttempt(locked, pending, plan, feeProfile)
          }
        }
      }
      // Network I/O happens after the mutation lock is released.
      liveAttempt?.let { attempt ->
        submitAntriBuyLimit(attempt.state, attempt.pending, attempt.plan, attempt.feeProfile)
      }
    }
  }

  private data class LiveAttempt(
    val state: BotState,
    val pending: PendingOrder,
    val plan: com.example.data.bot.AntriBuyPlan.Place,
    val feeProfile: com.example.model.ExchangeFeeProfile,
  )

  private suspend fun submitAntriBuyLimit(
    state: BotState,
    pending: PendingOrder,
    plan: com.example.data.bot.AntriBuyPlan.Place,
    feeProfile: com.example.model.ExchangeFeeProfile,
  ) {
    val creds = credentialStore.getCredentials(pending.exchange)
    if (creds == null || !isExchangeVerifiedTradeOnly(pending.exchange)) {
      _uiState.update { it.copy(snackbarMessage = "Kredensial Trade-Only diperlukan; order tetap tersimpan sebagai pending.") }
      return
    }
    val placement = try {
      repository.liveSpotTradingClient.placeLimitSpotOrder(
        credentials = creds,
        pair = pending.pair,
        isBuy = true,
        coinQty = plan.coinQty,
        limitPrice = plan.limitPrice,
        feePct = feeProfile.buyFeePct,
        taxPct = feeProfile.buyTaxPct,
        executionMode = state.executionMode,
        clientOrderId = pending.clientOrderId,
        postOnly = plan.postOnly,
      )
    } catch (_: Exception) {
      apiErrorRateBreaker.recordPrivateFailure()
      null
    }
    if (placement == null || placement.outcome == com.example.data.network.LimitOrderPlacementOutcome.AMBIGUOUS) {
      return
    }
    apiErrorRateBreaker.recordPrivateSuccess()
    if (placement.outcome != com.example.data.network.LimitOrderPlacementOutcome.ACCEPTED) {
      botMutationMutex.withLock {
        val updated = PendingOrderReconciler.applyCancelConfirmed(
          state = _uiState.value.botState,
          clientOrderId = pending.clientOrderId,
          executedCoinQty = placement.executedCoinQty,
          executedQuoteAmount = placement.executedQuoteAmount,
          isMaker = placement.isMaker,
          message = "Limit BUY ditolak bursa: ${placement.message}",
        )
        repository.saveBotState(updated)
        _uiState.update { it.copy(botState = updated) }
      }
    }
  }

  /** Cancel a manual Antri Beli level; live reservations are only released after a final cancel. */
  fun cancelAntriBuyOrder(clientOrderId: String) {
    viewModelScope.launch {
      val s = _uiState.value
      val pending = s.botState.pendingOrders.firstOrNull { it.clientOrderId == clientOrderId && it.isActive }
        ?: return@launch
      if (s.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
        !MakerFirstLiveGate.ENABLED &&
        pending.isMaker
      ) {
        if (pending.filledCoinQty > 0.0 || pending.adoptedQty > 0.0) {
          _uiState.update {
            it.copy(snackbarMessage = "Antri Beli maker punya fill lokal; rekonsiliasi manual sebelum membatalkan.")
          }
          return@launch
        }
        botMutationMutex.withLock {
          val updated = PendingOrderReconciler.applyCancelConfirmed(
            state = _uiState.value.botState,
            clientOrderId = clientOrderId,
            executedCoinQty = 0.0,
            executedQuoteAmount = 0.0,
            isMaker = true,
            message = "Antri Beli maker dibatalkan lokal: gate Live masih nonaktif.",
          )
          repository.saveBotState(updated)
          _uiState.update {
            it.copy(botState = updated, snackbarMessage = "Antri Beli maker dibatalkan lokal; API cancel live tidak dipanggil.")
          }
        }
        return@launch
      }
      if (s.botState.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
        botMutationMutex.withLock {
          val updated = PendingOrderReconciler.applyCancelConfirmed(
            state = _uiState.value.botState,
            clientOrderId = clientOrderId,
            executedCoinQty = 0.0,
            executedQuoteAmount = 0.0,
            isMaker = pending.isMaker,
            message = "Dibatalkan (simulasi).",
          )
          repository.saveBotState(updated)
          _uiState.update { it.copy(botState = updated, snackbarMessage = "Antri Beli simulasi dibatalkan; saldo dilepas.") }
        }
        return@launch
      }
      val creds = credentialStore.getCredentials(pending.exchange)
      if (creds == null || !isExchangeVerifiedTradeOnly(pending.exchange)) {
        _uiState.update { it.copy(snackbarMessage = "Kredensial Trade-Only diperlukan untuk membatalkan order bursa.") }
        return@launch
      }
      val res = try {
        val cancelled = repository.liveSpotTradingClient.cancelSpotOrder(
          credentials = creds,
          pair = pending.pair,
          clientOrderId = clientOrderId,
          side = pending.side,
          openCoinQty = pending.sentCoinQty,
          openQuoteAmount = pending.sentQuoteAmount,
          executionMode = s.botState.executionMode,
        )
        apiErrorRateBreaker.recordPrivateSuccess()
        cancelled
      } catch (_: Exception) {
        apiErrorRateBreaker.recordPrivateFailure()
        null
      }
      if (res?.isCanceled == true) {
        botMutationMutex.withLock {
          val updated = PendingOrderReconciler.applyCancelConfirmed(
            state = _uiState.value.botState,
            clientOrderId = clientOrderId,
            executedCoinQty = res.executedCoinQty,
            executedQuoteAmount = res.executedQuoteAmount,
            isMaker = res.isMaker,
            message = res.message,
          )
          repository.saveBotState(updated)
          _uiState.update { it.copy(botState = updated, snackbarMessage = "Order bursa dibatalkan; reservasi saldo dilepas.") }
        }
      } else {
        _uiState.update { it.copy(snackbarMessage = "Cancel belum final; order tetap aktif dan saldo tetap terkunci.") }
      }
    }
  }

  private fun formatPlainEditablePrice(price: Double, quoteCurrency: String): String {
    val absVal = abs(price)
    if (quoteCurrency.equals("IDR", ignoreCase = true) && absVal >= 1000.0) {
      return String.format(Locale.US, "%.0f", price)
    }
    val decimals = when {
      absVal < 0.01 -> 8
      absVal < 1.0 -> 5
      absVal < 100.0 -> 4
      else -> 2
    }
    return String.format(Locale.US, "%.${decimals}f", price)
  }

  private fun buildCustomPlanIfNeeded(
    analysis: MarketAnalysisState?,
    entryInput: String,
    settings: AppSettings,
  ): MarketMakerSpotPlan? {
    analysis ?: return null
    val parsed = CurrencyFormatter.parseFlexiblePrice(entryInput, analysis.quoteCurrency) ?: return null
    val computed = repository.computeCustomSellPlan(
      analysis = analysis,
      entryPrice = parsed,
      feeProfile = settings.feeProfileFor(analysis.exchange, analysis.symbol),
    )
    return analysis.marketMakerPlan.copy(
      defaultSellReferencePrice = parsed,
      breakEvenSellPrice = computed.breakEvenPrice,
      sellTargets = computed.targets,
      sellSummaryNote = computed.note,
    )
  }

  fun applyAnalysisOpportunityToBot() {
    val analysis = _uiState.value.marketAnalysis ?: return
    val plan = analysis.opportunityPlan
    if (plan.isNoTradeZone) {
      _uiState.update {
        it.copy(
          snackbarMessage = "Status WAIT & SEE / NO-TRADE ZONE aktif: ${plan.noTradeReasonId.ifBlank { "Risk/Reward belum aman setelah biaya." }}",
        )
      }
      return
    }

    viewModelScope.launch {
      var snackbarText = ""
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val oldConfig = currentBot.config
        val newExchange = analysis.exchange
        val feeProfile = _uiState.value.settings.feeProfileFor(newExchange, analysis.symbol)
        val newConfig = normalizeOpportunityBotConfig(
          oldConfig = oldConfig,
          analysis = analysis,
          feeProfile = feeProfile,
        )

        val needsVerificationReset = currentBot.isRunning &&
          currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
          newExchange != oldConfig.targetExchange &&
          !isExchangeVerifiedTradeOnly(newExchange)

        val updatedBot = currentBot.copy(
          config = newConfig,
          isRunning = if (needsVerificationReset) false else currentBot.isRunning,
        )
        repository.saveBotState(updatedBot)
        val modeLabel = if (updatedBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) "Bot Akun Asli" else "Bot Simulasi"
        val riskSuffix = if (analysis.isPrimaryStrategyHighRisk) {
          " · Peringatan: Historis RISIKO TINGGI (TAHAN) — tetap seleksi manual!"
        } else {
          " · Status LAYAK"
        }
        snackbarText = if (needsVerificationReset) {
          "Target ${analysis.symbol} diterapkan ke $modeLabel. Bot dijeda — verifikasi API ${newExchange.displayName} dulu.$riskSuffix"
        } else {
          "Target ${analysis.symbol} (${newExchange.displayName}, TF ${plan.recommendedTimeframe.key}) diterapkan ke $modeLabel$riskSuffix"
        }
        _uiState.update {
          val updated = it.copy(
            botState = updatedBot,
            botAdvisoryAnalysis = analysis,
            selectedTab = MainTab.BOT_TRADING,
            snackbarMessage = snackbarText,
          )
          updated.copy(
            botSignalDiagnostic = buildDiagnosticFor(updated),
            botStrategyAdvisory = buildBotAdvisoryFor(updated),
          )
        }
      }
    }
  }

  fun armDefensiveCapitulationFromNoTrade() {
    val analysis = _uiState.value.marketAnalysis ?: return
    viewModelScope.launch {
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val oldConfig = currentBot.config
        val newExchange = analysis.exchange
        val feeProfile = _uiState.value.settings.feeProfileFor(newExchange, analysis.symbol)
        val baseNormalized = normalizeOpportunityBotConfig(
          oldConfig = oldConfig,
          analysis = analysis,
          feeProfile = feeProfile,
        )
        val preserveProfitGuard = oldConfig.isProfitOnlyGuardActive
        val defensiveConfig = baseNormalized.withStrategyPreset(
          newStrategy = ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE,
          exchange = newExchange,
          baseNormalCapital = baseNormalized.orderCapital,
        ).copy(
          targetExchange = newExchange,
          activePairs = setOf(analysis.symbol),
          capitalAllocationPct = 50,
          maxOpenPositions = 1,
          macroGuardrailEnabled = false,
          trailingStopEnabled = true,
          holdUntilProfitEnabled = preserveProfitGuard,
          noLossSellEnabled = preserveProfitGuard,
        )

        val needsVerificationReset = currentBot.isRunning &&
          currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
          newExchange != oldConfig.targetExchange &&
          !isExchangeVerifiedTradeOnly(newExchange)

        val updatedBot = currentBot.copy(
          config = defensiveConfig,
          isRunning = if (needsVerificationReset) false else currentBot.isRunning,
        )
        repository.saveBotState(updatedBot)
        val guide = analysis.opportunityPlan.dipBounceGuide
        val dipText = guide?.let {
          " Target jaring pantulan: ${CurrencyFormatter.formatPrice(it.deepBounceBuyPrice, analysis.quoteCurrency)}."
        }.orEmpty()
        _uiState.update {
          val updated = it.copy(
            botState = updatedBot,
            botAdvisoryAnalysis = analysis,
            selectedBotMonitorPair = analysis.symbol,
            selectedTab = MainTab.BOT_TRADING,
            snackbarMessage = "Mode Defensif Kapitulasi (50% modal, Max 1 posisi) disiapkan untuk ${analysis.symbol}.$dipText",
          )
          updated.copy(
            botSignalDiagnostic = buildDiagnosticFor(updated),
            botStrategyAdvisory = buildBotAdvisoryFor(updated),
          )
        }
      }
    }
  }

  fun manualRefresh() {
    fetchAnalysisJob?.cancel()
    _uiState.update {
      it.copy(
        marketError = null,
        isInitialLoading = (it.marketAnalysis == null),
        isRefreshing = true,
      )
    }
    fetchAnalysisJob = viewModelScope.launch {
      if (_uiState.value.executionConfig.isVpsCloud) {
        launch { syncVpsStateOnce(showFeedback = false) }
      }
      launch { refreshExchangeCatalogAndOpportunities(_uiState.value.selectedExchange) }
      launch { refreshFullMarketAltcoinScreener(_uiState.value.selectedExchange, forceRefresh = true) }
      val botEx = _uiState.value.botState.config.targetExchange
      if (botEx != _uiState.value.selectedExchange && _uiState.value.botState.config.autoAltcoinMode) {
        launch { refreshFullMarketAltcoinScreener(botEx, forceRefresh = true) }
      }
      launch { refreshBulkMarketPricesForPortfolio(botEx) }
      if (_uiState.value.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY && isExchangeVerifiedTradeOnly(botEx)) {
        launch { refreshLiveSpotHoldings(showFeedback = false) }
      }
      if (_uiState.value.settings.autoSyncFees) {
        launch { syncAllExchangeFees(showFeedback = false) }
      }
      launch { checkAllExchangePolicies(showFeedback = false) }
      if (_uiState.value.selectedTab == MainTab.BOT_TRADING) {
        refreshBotAdvisoryAnalysisIfNeeded(force = true)
      }
      fetchFullMarketAnalysis(showSpinner = true)
    }
  }

  fun openPolicyMonitor() {
    _uiState.update { it.copy(isPolicyModalOpen = true) }
  }

  fun closePolicyMonitor() {
    _uiState.update { it.copy(isPolicyModalOpen = false) }
  }

  fun markAllPolicyAlertsRead() {
    viewModelScope.launch {
      policyCheckMutex.withLock {
        val readAlerts = _uiState.value.policyAlerts.map { it.copy(isRead = true) }
        repository.savePolicyState(_uiState.value.policySnapshotsByExchange, readAlerts)
        _uiState.update { it.copy(policyAlerts = readAlerts) }
      }
    }
  }

  fun clearPolicyAlerts() {
    viewModelScope.launch {
      policyCheckMutex.withLock {
        repository.savePolicyState(_uiState.value.policySnapshotsByExchange, emptyList())
        _uiState.update { it.copy(policyAlerts = emptyList(), snackbarMessage = "Riwayat peringatan kebijakan dibersihkan") }
      }
    }
  }

  fun checkAllExchangePolicies(showFeedback: Boolean = false) {
    viewModelScope.launch {
      policyCheckMutex.withLock {
        _uiState.update { it.copy(isCheckingPolicy = true) }
        val snap = _uiState.value
        val bundles = coroutineScope {
          Exchange.entries.map { ex ->
            async {
              val targetPair = when {
                ex == snap.selectedExchange -> snap.selectedPair
                ex == snap.botState.config.targetExchange ->
                  snap.botState.config.activePairs.firstOrNull() ?: ex.pairs.first()
                else -> ex.pairs.first()
              }
              val syncedFee = snap.settings.syncedFeesByExchange[ex]
              val res = repository.inspectExchangePolicy(ex, targetPair, syncedFee).getOrNull()
              if (res != null) ex to res else null
            }
          }.awaitAll().filterNotNull().toMap()
        }
        if (bundles.isNotEmpty()) {
          lastPolicyCheckMillis = System.currentTimeMillis()
          applyPolicyInspectionResults(bundles, showFeedback = showFeedback)
        } else {
          _uiState.update {
            it.copy(
              isCheckingPolicy = false,
              snackbarMessage = if (showFeedback) {
                "Gagal memeriksa kebijakan bursa saat ini. Periksa koneksi internet."
              } else {
                it.snackbarMessage
              },
            )
          }
        }
      }
    }
  }

  private suspend fun checkSingleExchangePolicy(exchange: Exchange, pair: String) {
    policyCheckMutex.withLock {
      val syncedFee = _uiState.value.settings.syncedFeesByExchange[exchange]
      val res = repository.inspectExchangePolicy(exchange, pair, syncedFee).getOrNull() ?: return@withLock
      applyPolicyInspectionResults(mapOf(exchange to res), showFeedback = false)
    }
  }

  private suspend fun applyPolicyInspectionResults(
    bundles: Map<Exchange, com.example.data.network.PolicyDetectionBundle>,
    showFeedback: Boolean,
  ) {
    val stateNow = _uiState.value
    val prevSnapshots = stateNow.policySnapshotsByExchange
    val newSnapshots = prevSnapshots.toMutableMap()
    val newAnnouncements = stateNow.policyAnnouncementsByExchange.toMutableMap()
    val newlyDetectedAlerts = mutableListOf<ExchangePolicyAlert>()
    val nowMs = System.currentTimeMillis()

    bundles.forEach { (ex, bundle) ->
      val prev = prevSnapshots[ex]
      val curr = bundle.snapshot
      // Suppress noisy FEE_OR_TAX popups — official fee constants live in ExchangeFeeRegistry
      newlyDetectedAlerts += ExchangePolicyDetector.detectPolicyChanges(prev, curr, nowMs)
        .filter { it.category != PolicyChangeCategory.FEE_OR_TAX }

      // Check if exchange minimum order exceeds BotConfig.orderCapital
      val botCfg = stateNow.botState.config
      if (curr.exchange == botCfg.targetExchange &&
        curr.pair in botCfg.activePairs &&
        curr.minOrderQuote > botCfg.orderCapital &&
        (prev == null || !prev.pair.equals(curr.pair, ignoreCase = true) || prev.minOrderQuote != curr.minOrderQuote)
      ) {
        val quote = ex.quoteCurrencyForPair(curr.pair)
        newlyDetectedAlerts += ExchangePolicyAlert(
          id = "pol-${ex.id}-cap-${curr.pair}-$nowMs",
          exchange = ex,
          pair = curr.pair,
          category = PolicyChangeCategory.ORDER_LIMIT_OR_PRECISION,
          severity = PolicyAlertSeverity.WARNING,
          titleId = "${ex.displayName}: Modal Bot < Minimum Order",
          detailId = "Modal bot (${CurrencyFormatter.formatPrice(botCfg.orderCapital, quote)}) lebih kecil dari batas minimal order ${curr.pair} (${CurrencyFormatter.formatPrice(curr.minOrderQuote, quote)}).",
          previousValue = CurrencyFormatter.formatPrice(botCfg.orderCapital, quote),
          newValue = "Min ${CurrencyFormatter.formatPrice(curr.minOrderQuote, quote)}",
          detectedAtMillis = nowMs,
        )
      }

      newSnapshots[ex] = curr
      if (bundle.announcements.isNotEmpty()) {
        newAnnouncements[ex] = bundle.announcements
      }
    }

    val existingNonFeeAlerts = stateNow.policyAlerts.filter { it.category != PolicyChangeCategory.FEE_OR_TAX }
    val existingIds = existingNonFeeAlerts.map { it.id }.toSet()
    val uniqueNewAlerts = newlyDetectedAlerts.filter { it.id !in existingIds }
    val mergedAlerts = (uniqueNewAlerts + existingNonFeeAlerts).take(30)
    repository.savePolicyState(newSnapshots, mergedAlerts)

    val feedbackMsg = when {
      uniqueNewAlerts.isNotEmpty() ->
        "Perubahan kebijakan terdeteksi: ${uniqueNewAlerts.first().titleId}"
      showFeedback ->
        "Pemindaian selesai — kebijakan Indodax, Binance & HTX sesuai baseline terkini."
      else -> stateNow.snackbarMessage
    }

    _uiState.update { state ->
      state.copy(
        policySnapshotsByExchange = newSnapshots,
        policyAnnouncementsByExchange = newAnnouncements,
        policyAlerts = mergedAlerts,
        isCheckingPolicy = false,
        snackbarMessage = feedbackMsg,
      )
    }
  }

  fun openSettings() {
    _uiState.update { it.copy(isSettingsOpen = true) }
  }

  fun closeSettings() {
    _uiState.update { it.copy(isSettingsOpen = false) }
  }

  fun openFeeEditor(exchange: Exchange) {
    _uiState.update { it.copy(feeEditorExchange = exchange) }
  }

  fun closeFeeEditor() {
    _uiState.update { it.copy(feeEditorExchange = null) }
  }

  fun saveExchangeCustomFees(
    exchange: Exchange,
    useAutoLatest: Boolean,
    takerBuyPct: Double,
    takerSellPct: Double,
    makerBuyPct: Double,
    makerSellPct: Double,
  ) {
    val existing = _uiState.value.settings
    val nextManualExchanges = if (useAutoLatest) {
      existing.manualFeeExchanges - exchange
    } else {
      existing.manualFeeExchanges + exchange
    }
    val nextCustomBuy = existing.customBuyFees + (exchange to takerBuyPct.coerceIn(0.0, 5.0))
    val nextCustomSell = existing.customSellFees + (exchange to takerSellPct.coerceIn(0.0, 5.0))
    val nextTakerFees = existing.customTakerFees + (exchange to maxOf(takerBuyPct, takerSellPct).coerceIn(0.0, 5.0))
    val nextMakerBuy = existing.customMakerBuyFees + (exchange to makerBuyPct.coerceIn(0.0, 5.0))
    val nextMakerSell = existing.customMakerSellFees + (exchange to makerSellPct.coerceIn(0.0, 5.0))

    val updated = existing.copy(
      autoSyncFees = if (useAutoLatest) true else existing.autoSyncFees,
      manualFeeExchanges = nextManualExchanges,
      customTakerFees = nextTakerFees,
      customBuyFees = nextCustomBuy,
      customSellFees = nextCustomSell,
      customMakerBuyFees = nextMakerBuy,
      customMakerSellFees = nextMakerSell,
    )

    viewModelScope.launch {
      persistUpdatedSettingsAndRecompute(
        updated = updated,
        closeSettingsModal = false,
        snackbarText = if (useAutoLatest) {
          "Biaya ${exchange.displayName} memakai tarif terkini otomatis"
        } else {
          "Biaya ${exchange.displayName} disimpan: Beli ${CurrencyFormatter.formatFeePercent(takerBuyPct)}% • Jual ${CurrencyFormatter.formatFeePercent(takerSellPct)}%"
        },
      )
      if (useAutoLatest) {
        val targetPair = if (_uiState.value.selectedExchange == exchange) {
          _uiState.value.selectedPair
        } else {
          _uiState.value.botState.config.activePairs.firstOrNull() ?: exchange.pairs.first()
        }
        syncSingleExchangeFee(exchange, targetPair, showFeedback = false)
      }
    }
  }

  fun resetExchangeFeesToLatest(exchange: Exchange) {
    val existing = _uiState.value.settings
    val pairForReset = if (_uiState.value.selectedExchange == exchange) {
      _uiState.value.selectedPair
    } else {
      _uiState.value.botState.config.activePairs.firstOrNull() ?: exchange.pairs.first()
    }
    val official = existing.defaultOfficialProfileFor(exchange, pairForReset)
    val updated = existing.copy(
      autoSyncFees = true,
      manualFeeExchanges = existing.manualFeeExchanges - exchange,
      customTakerFees = existing.customTakerFees + (exchange to official.exitCostPct),
      customBuyFees = existing.customBuyFees + (exchange to official.entryCostPct),
      customSellFees = existing.customSellFees + (exchange to official.exitCostPct),
      customMakerBuyFees = existing.customMakerBuyFees + (exchange to official.makerBuyCostPct),
      customMakerSellFees = existing.customMakerSellFees + (exchange to official.makerSellCostPct),
    )
    viewModelScope.launch {
      persistUpdatedSettingsAndRecompute(
        updated = updated,
        closeSettingsModal = false,
        snackbarText = "Biaya ${exchange.displayName} di-reset ke tarif resmi terkini",
      )
      syncSingleExchangeFee(exchange, pairForReset, showFeedback = false)
    }
  }

  fun openWalletModal() {
    _uiState.update { it.copy(isWalletModalOpen = true, walletModalError = null) }
  }

  fun closeWalletModal() {
    if (_uiState.value.isSavingWalletBalances) return
    _uiState.update { it.copy(isWalletModalOpen = false, walletModalError = null) }
  }

  fun clearWalletModalError() {
    _uiState.update { it.copy(walletModalError = null) }
  }

  fun testAlertSound(profile: AlertSoundProfile) {
    CriticalAlertNotifier.playInAppSound(
      context = getApplication(),
      profile = profile,
      bypassDebounce = true,
    )
  }

  fun openPairFromAlertIntent(exchangeId: String?, symbol: String?) {
    val targetEx = exchangeId?.let { Exchange.fromId(it) } ?: return
    val targetPair = symbol?.trim()?.uppercase()?.takeIf { it.isNotBlank() } ?: return
    _uiState.update { it.copy(selectedTab = MainTab.ANALYSIS) }
    if (_uiState.value.selectedExchange == targetEx) {
      if (_uiState.value.selectedPair != targetPair) {
        selectPair(targetPair)
      }
    } else {
      selectExchangeAndPair(exchange = targetEx, pair = targetPair, syncPaperBot = false)
    }
  }

  fun testVpsConnection(
    vpsBaseUrl: String,
    vpsApiToken: String,
  ) {
    viewModelScope.launch {
      _uiState.update {
        it.copy(
          vpsTestResult = VpsConnectionTestResult(
            status = VpsConnectionStatus.TESTING,
            message = "Menghubungkan / Bangun... (tunggu maks. ${com.example.data.network.RetrofitClient.VPS_READ_TIMEOUT_SECONDS} detik bila server Render sedang sleep)",
            checkedAtMillis = System.currentTimeMillis(),
          ),
        )
      }
      val testConfig = ExecutionEngineConfig(
        executionMode = ExecutionEngineMode.VPS_CLOUD,
        vpsBaseUrl = vpsBaseUrl.trim(),
        vpsApiToken = vpsApiToken.trim(),
      )
      val result = hybridBotRouter.vpsRepository.testVpsConnection(testConfig)
      _uiState.update {
        val connected = result.status == VpsConnectionStatus.CONNECTED
        it.copy(
          vpsTestResult = result,
          vpsLastLatencyMs = result.latencyMs ?: it.vpsLastLatencyMs,
          vpsLastSyncedMillis = if (connected) result.checkedAtMillis else it.vpsLastSyncedMillis,
          vpsConnectionError = when {
            it.executionConfig.isVpsCloud && connected -> null
            it.executionConfig.isVpsCloud && !connected -> result.message
            else -> it.vpsConnectionError
          },
          snackbarMessage = if (connected) {
            "VPS ${result.status.labelId} (${result.latencyMs ?: 0} ms)"
          } else {
            "Tes koneksi VPS ${result.status.labelId}: ${result.message}"
          },
        )
      }
    }
  }

  fun retryVpsConnection() {
    viewModelScope.launch {
      syncVpsStateOnce(showFeedback = true)
    }
  }

  fun switchToLocalFallbackMode() {
    viewModelScope.launch {
      vpsPollingJob?.cancel()
      vpsPollingJob = null
      executionConfigStore.updateExecutionMode(ExecutionEngineMode.LOCAL_DEVICE)
      _uiState.update {
        it.copy(
          executionConfig = it.executionConfig.copy(executionMode = ExecutionEngineMode.LOCAL_DEVICE),
          vpsConnectionError = null,
          vpsRuntimeMode = "unknown",
          vpsRuntimeModeReason = "",
          vpsExchangeConnectionStatus = emptyMap(),
          vpsPendingOrdersCount = 0,
          vpsLastContextMessage = "",
          snackbarMessage = "Dialihkan ke Mode Lokal (HP) — bot berjalan mandiri di perangkat ini",
        )
      }
      if (_uiState.value.botState.isRunning) {
        BotTradingForegroundService.startOrSync(getApplication())
      }
    }
  }

  private fun ensureVpsPollingLoopActive() {
    if (vpsPollingJob?.isActive == true) return
    vpsPollingJob = viewModelScope.launch {
      while (isActive) {
        val cfg = _uiState.value.executionConfig
        if (!cfg.isVpsCloud) break
        if (networkMonitor.isConnected.value) {
          syncVpsStateOnce(showFeedback = false)
        }
        delay(5_000L)
      }
    }
  }

  private suspend fun syncVpsStateOnce(showFeedback: Boolean) {
    val snap = _uiState.value
    val cfg = snap.executionConfig
    if (!cfg.isVpsCloud) return

    vpsSyncMutex.withLock {
      val latestSnap = _uiState.value
      val latestCfg = latestSnap.executionConfig
      if (!latestCfg.isVpsCloud) return@withLock

      val res = hybridBotRouter.vpsRepository.syncBotAndMarketState(
        currentBotState = latestSnap.botState,
        selectedExchange = latestSnap.selectedExchange,
        selectedPair = latestSnap.selectedPair,
        macroTf = latestSnap.selectedMacroTf,
        chartTf = latestSnap.selectedChartTf,
        settings = latestSnap.settings,
        config = latestCfg,
      )
      res.onSuccess { sync ->
        val vpsFetchedAt = System.currentTimeMillis()
        sync.livePricesByKey.forEach { (k, price) ->
          if (price.isFinite() && price > 0.0) {
            livePricesByKey[k] = price
            rememberLivePriceFreshness(k, vpsFetchedAt)
          }
        }
        val mainKey = "${latestSnap.selectedExchange.id}|${latestSnap.selectedPair}"
        sync.marketPrice?.let {
          livePricesByKey[mainKey] = it
          rememberLivePriceFreshness(mainKey, vpsFetchedAt)
        }

        _uiState.update { cur ->
          val updatedAnalysis = cur.marketAnalysis?.let { existing ->
            existing.copy(
              price = sync.marketPrice ?: existing.price,
              high24h = sync.high24h ?: existing.high24h,
              low24h = sync.low24h ?: existing.low24h,
              change24h = sync.change24h ?: existing.change24h,
              confluenceScore = sync.confluenceScore ?: existing.confluenceScore,
              marketRegime = sync.marketRegime ?: existing.marketRegime,
              summaryId = sync.summaryId ?: existing.summaryId,
              technicalBreakdown = sync.rsi14?.let { r ->
                existing.technicalBreakdown.copy(rsi14 = r)
              } ?: existing.technicalBreakdown,
              structural4h = sync.structural4h ?: existing.structural4h,
              latencyMs = sync.latencyMs,
              updatedAtMillis = sync.syncedAtMillis,
            )
          }
          val next = cur.copy(
            botState = sync.botState,
            marketAnalysis = updatedAnalysis,
            livePricesSnapshot = livePricesByKey.toMap(),
            vpsConnectionError = null,
            vpsLastSyncedMillis = sync.syncedAtMillis,
            vpsLastLatencyMs = sync.latencyMs,
            vpsRuntimeMode = sync.vpsRuntimeMode ?: cur.vpsRuntimeMode,
            vpsRuntimeModeReason = sync.vpsRuntimeModeReason ?: cur.vpsRuntimeModeReason,
            vpsExchangeConnectionStatus = sync.exchangeConnectionStatus.ifEmpty { cur.vpsExchangeConnectionStatus },
            vpsPendingOrdersCount = sync.pendingOrdersCount,
            vpsLastContextMessage = sync.lastContextMessage ?: cur.vpsLastContextMessage,
            vpsDecisionReasonsByPair = sync.decisionReasonsByPair.ifEmpty { cur.vpsDecisionReasonsByPair },
            vpsTestResult = if (cur.vpsTestResult.status != VpsConnectionStatus.TESTING) {
              VpsConnectionTestResult(
                status = VpsConnectionStatus.CONNECTED,
                latencyMs = sync.latencyMs,
                message = "Sinkronisasi /api/state OK (${sync.latencyMs} ms).",
                checkedAtMillis = sync.syncedAtMillis,
              )
            } else {
              cur.vpsTestResult
            },
            snackbarMessage = if (showFeedback) {
              "Sinkronisasi VPS berhasil (${sync.latencyMs} ms)"
            } else {
              cur.snackbarMessage
            },
          )
          next.copy(
            botSignalDiagnostic = buildDiagnosticFor(next),
            botStrategyAdvisory = buildBotAdvisoryFor(next),
          )
        }
      }.onFailure { err ->
        val errMsg = err.localizedMessage ?: "Koneksi ke server VPS terputus / timeout."
        _uiState.update { cur ->
          cur.copy(
            vpsConnectionError = errMsg,
            vpsTestResult = if (cur.vpsTestResult.status != VpsConnectionStatus.TESTING) {
              VpsConnectionTestResult(
                status = VpsConnectionStatus.FAILED,
                latencyMs = null,
                message = errMsg,
                checkedAtMillis = System.currentTimeMillis(),
              )
            } else {
              cur.vpsTestResult
            },
            snackbarMessage = if (showFeedback) "Gagal terhubung ke VPS: $errMsg" else cur.snackbarMessage,
          )
        }
      }
    }
  }

  fun saveSettings(
    customVpsUrl: String,
    apiToken: String,
    executionMode: ExecutionEngineMode = _uiState.value.executionConfig.executionMode,
    autoSyncFees: Boolean,
    manualFeeExchanges: Set<Exchange>,
    customBuyFees: Map<Exchange, Double>,
    customSellFees: Map<Exchange, Double>,
    customMakerBuyFees: Map<Exchange, Double>,
    customMakerSellFees: Map<Exchange, Double>,
    alertSettings: MomentumAlertSettings = _uiState.value.settings.alertSettings,
  ) {
    val trimmedUrl = ExecutionEngineConfig.normalizeInputUrl(customVpsUrl)
    if (trimmedUrl.isNotEmpty()) {
      val parsedUrl = trimmedUrl.toHttpUrlOrNull()
      val isHttps = parsedUrl != null && parsedUrl.scheme.equals("https", ignoreCase = true)
      val isLocalHttp = parsedUrl != null &&
        parsedUrl.scheme.equals("http", ignoreCase = true) &&
        ExecutionEngineConfig.isLocalVpsHost(parsedUrl.host)
      if (parsedUrl == null || (!isHttps && !isLocalHttp)) {
        _uiState.update {
          it.copy(
            snackbarMessage = if (parsedUrl != null && parsedUrl.scheme.equals("http", ignoreCase = true)) {
              "Server VPS publik wajib menggunakan HTTPS (contoh: https://123.45.67.89:8000). HTTP hanya diizinkan untuk localhost/127.0.0.1."
            } else {
              "URL VPS wajib menggunakan protokol HTTPS yang valid (contoh: https://123.45.67.89:8000)."
            },
          )
        }
        return
      }
    } else if (executionMode == ExecutionEngineMode.VPS_CLOUD) {
      _uiState.update {
        it.copy(snackbarMessage = "Masukkan URL Server VPS (contoh: https://123.45.67.89:8000) untuk Mode VPS — Pemantauan Saja.")
      }
      return
    }
    if (executionMode == ExecutionEngineMode.VPS_CLOUD) {
      val curBot = _uiState.value.botState
      val hasActiveLive = curBot.openPositions.any { it.isLiveOrder }
      val hasActivePending = curBot.pendingOrders.any { it.isActive }
      if (!ExecutionEngineMode.canSwitchToVpsCloud(hasActiveLive, hasActivePending)) {
        _uiState.update {
          it.copy(
            snackbarMessage = ExecutionEngineMode.vpsSwitchBlockReason(hasActiveLive, hasActivePending)
              ?: ExecutionEngineMode.VPS_SWITCH_BLOCKED_LIVE_OPEN_MSG,
          )
        }
        return
      }
    }

    val existingSettings = _uiState.value.settings
    val cleanAlertSettings = alertSettings.sanitized()
    if (cleanAlertSettings != existingSettings.alertSettings) {
      lastAlertDispatchedMillisByKey.clear()
    }
    if (cleanAlertSettings.pushNotificationsEnabled) {
      CriticalAlertNotifier.ensureHighPriorityChannel(getApplication())
    }
    val nextExecConfig = ExecutionEngineConfig(
      executionMode = executionMode,
      vpsBaseUrl = trimmedUrl,
      vpsApiToken = apiToken.trim(),
    )
    val updated = existingSettings.copy(
      customVpsUrl = trimmedUrl,
      apiToken = apiToken.trim(),
      autoSyncFees = autoSyncFees,
      manualFeeExchanges = manualFeeExchanges,
      customTakerFees = customBuyFees.mapValues { (ex, buy) -> maxOf(buy, customSellFees[ex] ?: buy) },
      customBuyFees = customBuyFees,
      customSellFees = customSellFees,
      customMakerBuyFees = customMakerBuyFees,
      customMakerSellFees = customMakerSellFees,
      alertSettings = cleanAlertSettings,
    )
    val previousExecConfig = _uiState.value.executionConfig
    val vpsEndpointChanged = executionMode == ExecutionEngineMode.VPS_CLOUD && (
      previousExecConfig.executionMode != ExecutionEngineMode.VPS_CLOUD ||
        previousExecConfig.vpsBaseUrl.trim().trimEnd('/') != trimmedUrl.trimEnd('/') ||
        previousExecConfig.vpsApiToken.trim() != apiToken.trim()
      )
    viewModelScope.launch {
      executionConfigStore.saveExecutionConfig(nextExecConfig)
      if (vpsEndpointChanged || executionMode != ExecutionEngineMode.VPS_CLOUD) {
        _uiState.update { cur ->
          cur.copy(
            vpsLastSyncedMillis = if (vpsEndpointChanged) 0L else cur.vpsLastSyncedMillis,
            vpsConnectionError = null,
            vpsRuntimeMode = "unknown",
            vpsRuntimeModeReason = "",
            vpsExchangeConnectionStatus = emptyMap(),
            vpsPendingOrdersCount = 0,
            vpsLastContextMessage = "",
            vpsTestResult = if (vpsEndpointChanged) VpsConnectionTestResult() else cur.vpsTestResult,
          )
        }
      }
      persistUpdatedSettingsAndRecompute(
        updated = updated,
        closeSettingsModal = true,
        snackbarText = if (executionMode == ExecutionEngineMode.VPS_CLOUD) {
          "Pengaturan disimpan · Mode VPS — Pemantauan Saja aktif"
        } else if (autoSyncFees) {
          "Pengaturan Mode Lokal HP, fee & alarm berhasil disimpan"
        } else {
          "Pengaturan Mode Lokal HP, fee manual & alarm berhasil disimpan"
        },
      )
      if (executionMode == ExecutionEngineMode.VPS_CLOUD) {
        val curBot = _uiState.value.botState
        val hasLive = curBot.openPositions.any { it.isLiveOrder }
        val hasPending = curBot.pendingOrders.any { it.isActive }
        if (ExecutionEngineMode.shouldStopForegroundServiceForVps(hasLive, hasPending)) {
          BotTradingForegroundService.stop(getApplication())
        } else {
          BotTradingForegroundService.startOrSync(getApplication())
        }
        ensureVpsPollingLoopActive()
        syncVpsStateOnce(showFeedback = false)
      } else if (_uiState.value.botState.isRunning ||
        _uiState.value.botState.openPositions.any { it.isLiveOrder } ||
        _uiState.value.botState.pendingOrders.any { it.isActive }
      ) {
        BotTradingForegroundService.startOrSync(getApplication())
      }
      if (autoSyncFees) {
        syncAllExchangeFees(showFeedback = false)
      }
    }
  }

  private suspend fun persistUpdatedSettingsAndRecompute(
    updated: AppSettings,
    closeSettingsModal: Boolean,
    snackbarText: String,
  ) {
    repository.saveAppSettings(updated)
    botMutationMutex.withLock {
      val currentBot = _uiState.value.botState
      val botPair = currentBot.config.activePairs.firstOrNull()
        ?: currentBot.config.targetExchange.pairs.first()
      val targetFee = updated.feeProfileFor(currentBot.config.targetExchange, botPair)
      val safeBot = if (currentBot.config.takeProfitPercent <= targetFee.minRequiredTpPct) {
        currentBot.copy(
          config = currentBot.config.copy(
            takeProfitPercent = round((targetFee.minRequiredTpPct + 0.15) * 100.0) / 100.0,
          ),
        )
      } else {
        currentBot
      }
      val updatedBot = repository.paperBotEngine.updatePositionsWithLivePrices(
        botState = safeBot,
        livePricesByKey = livePricesByKey,
        settings = updated,
      )
      repository.saveBotState(updatedBot)
      val bundle = latestCandleBundle
      val updatedAnalysis = if (bundle != null) {
        val base = repository.recomputeAnalysisPure(
          bundle = bundle,
          macroTf = _uiState.value.selectedMacroTf,
          chartTf = _uiState.value.selectedChartTf,
          feeProfile = updated.feeProfileFor(bundle.ticker.exchange, bundle.ticker.symbol),
          previousAudited = _uiState.value.marketAnalysis,
        )
        applyManualRrToAnalysis(base, updated) ?: base
      } else {
        applyManualRrToAnalysis(_uiState.value.marketAnalysis, updated) ?: _uiState.value.marketAnalysis
      }
      val advisoryBundle = latestBotAdvisoryBundle
      val updatedAdvisoryAnalysis = if (advisoryBundle != null) {
        val baseAdvisory = repository.botAnalysisFor(
          bundle = advisoryBundle,
          chartTf = _uiState.value.selectedBotChartTf,
          feeProfile = updated.feeProfileFor(advisoryBundle.ticker.exchange, advisoryBundle.ticker.symbol),
          previousAudited = _uiState.value.botAdvisoryAnalysis,
        )
        applyManualRrToAnalysis(baseAdvisory, updated) ?: baseAdvisory
      } else {
        applyManualRrToAnalysis(_uiState.value.botAdvisoryAnalysis, updated) ?: _uiState.value.botAdvisoryAnalysis
      }
      _uiState.update {
        val next = it.copy(
          settings = updated,
          botState = updatedBot,
          marketAnalysis = updatedAnalysis,
          botAdvisoryAnalysis = updatedAdvisoryAnalysis,
          customMarketMakerPlan = buildCustomPlanIfNeeded(updatedAnalysis, it.marketMakerEntryPriceInput, updated),
          isSettingsOpen = if (closeSettingsModal) false else it.isSettingsOpen,
          snackbarMessage = snackbarText,
        )
        next.copy(
          botSignalDiagnostic = buildDiagnosticFor(next),
          botStrategyAdvisory = buildBotAdvisoryFor(next),
        )
      }
    }
  }

  fun updateManualRrRatio(ratio: Double?) {
    val cleanRr = ratio?.takeIf { it.isFinite() }?.coerceIn(
      RrTargetCalculator.MIN_RR_RATIO,
      RrTargetCalculator.MAX_RR_RATIO,
    )
    viewModelScope.launch {
      repository.saveManualRrRatio(cleanRr)
      val snap = _uiState.value
      val updatedSettings = snap.settings.copy(manualRrRatio = cleanRr)
      val bundle = latestCandleBundle
      val baseAnalysis = if (bundle != null) {
        repository.recomputeAnalysisPure(
          bundle = bundle,
          macroTf = snap.selectedMacroTf,
          chartTf = snap.selectedChartTf,
          feeProfile = updatedSettings.feeProfileFor(bundle.ticker.exchange, bundle.ticker.symbol),
          previousAudited = snap.marketAnalysis,
        )
      } else {
        snap.marketAnalysis
      }
      val recomputedAnalysis = applyManualRrToAnalysis(baseAnalysis, updatedSettings) ?: baseAnalysis
      val advisoryBundle = latestBotAdvisoryBundle
      val baseAdvisory = if (advisoryBundle != null) {
        repository.botAnalysisFor(
          bundle = advisoryBundle,
          chartTf = snap.selectedBotChartTf,
          feeProfile = updatedSettings.feeProfileFor(advisoryBundle.ticker.exchange, advisoryBundle.ticker.symbol),
          previousAudited = snap.botAdvisoryAnalysis,
        )
      } else {
        snap.botAdvisoryAnalysis
      }
      val updatedAdvisoryAnalysis = applyManualRrToAnalysis(baseAdvisory, updatedSettings) ?: baseAdvisory
      val msg = if (cleanRr != null) {
        "R:R kustom 1 : ${CurrencyFormatter.formatDecimal(cleanRr, 2)} diterapkan ke Rencana Eksekusi."
      } else {
        "R:R dikembalikan ke mode Otomatis."
      }
      _uiState.update { cur ->
        val next = cur.copy(
          settings = updatedSettings,
          marketAnalysis = recomputedAnalysis,
          botAdvisoryAnalysis = updatedAdvisoryAnalysis,
          customMarketMakerPlan = buildCustomPlanIfNeeded(recomputedAnalysis, cur.marketMakerEntryPriceInput, updatedSettings),
          snackbarMessage = msg,
        )
        next.copy(
          botSignalDiagnostic = buildDiagnosticFor(next),
          botStrategyAdvisory = buildBotAdvisoryFor(next),
        )
      }
    }
  }

  fun resetManualRrRatio() {
    updateManualRrRatio(null)
  }

  fun syncAllExchangeFees(showFeedback: Boolean = false) {
    viewModelScope.launch {
      feeSyncMutex.withLock {
        _uiState.update { it.copy(isSyncingFees = true) }
        val stateSnap = _uiState.value
        val results: Map<Exchange, SyncedExchangeFeeSchedule> = coroutineScope {
          Exchange.entries.map { ex ->
            async {
              val targetPair = when {
                ex == stateSnap.selectedExchange -> stateSnap.selectedPair
                ex == stateSnap.botState.config.targetExchange ->
                  stateSnap.botState.config.activePairs.firstOrNull() ?: ex.pairs.first()
                else -> ex.pairs.first()
              }
              val creds = if (isExchangeVerifiedTradeOnly(ex)) credentialStore.getCredentials(ex) else null
              val synced = repository.syncExchangeFeeSchedule(ex, targetPair, creds).getOrNull()
              if (synced != null) ex to synced else null
            }
          }.awaitAll().filterNotNull().toMap()
        }
        if (results.isNotEmpty()) {
          lastFeeSyncMillis = System.currentTimeMillis()
          applySyncedFeeSchedules(results, showFeedback = showFeedback)
        } else {
          _uiState.update {
            it.copy(
              isSyncingFees = false,
              snackbarMessage = if (showFeedback) {
                "Gagal menyinkronkan biaya exchange. Periksa koneksi internet Anda."
              } else {
                it.snackbarMessage
              },
            )
          }
        }
      }
    }
  }

  private suspend fun syncSingleExchangeFee(
    exchange: Exchange,
    pair: String,
    showFeedback: Boolean = false,
  ) {
    if (_uiState.value.settings.isManualModeFor(exchange)) return
    feeSyncMutex.withLock {
      val creds = if (isExchangeVerifiedTradeOnly(exchange)) credentialStore.getCredentials(exchange) else null
      val res = repository.syncExchangeFeeSchedule(exchange, pair, creds)
      res.onSuccess { schedule ->
        applySyncedFeeSchedules(mapOf(exchange to schedule), showFeedback = showFeedback)
      }
    }
  }

  private suspend fun applySyncedFeeSchedules(
    newSchedules: Map<Exchange, SyncedExchangeFeeSchedule>,
    showFeedback: Boolean,
  ) {
    val currentSettings = _uiState.value.settings
    val mergedSchedules = currentSettings.syncedFeesByExchange + newSchedules
    val updatedBuyFees = currentSettings.customBuyFees.toMutableMap()
    val updatedSellFees = currentSettings.customSellFees.toMutableMap()
    val updatedTakerFees = currentSettings.customTakerFees.toMutableMap()
    val updatedMakerBuyFees = currentSettings.customMakerBuyFees.toMutableMap()
    val updatedMakerSellFees = currentSettings.customMakerSellFees.toMutableMap()

    newSchedules.forEach { (ex, schedule) ->
      if (!currentSettings.isManualModeFor(ex)) {
        val allInBuy = schedule.takerBuyFeePct + schedule.buyTaxPct
        val allInSell = schedule.takerSellFeePct + schedule.sellTaxPct
        updatedBuyFees[ex] = allInBuy
        updatedSellFees[ex] = allInSell
        updatedTakerFees[ex] = maxOf(allInBuy, allInSell)
        updatedMakerBuyFees[ex] = schedule.makerBuyFeePct + schedule.buyTaxPct
        updatedMakerSellFees[ex] = schedule.makerSellFeePct + schedule.sellTaxPct
      }
    }

    val updatedSettings = currentSettings.copy(
      customTakerFees = updatedTakerFees,
      customBuyFees = updatedBuyFees,
      customSellFees = updatedSellFees,
      customMakerBuyFees = updatedMakerBuyFees,
      customMakerSellFees = updatedMakerSellFees,
      syncedFeesByExchange = mergedSchedules,
    )
    repository.saveAppSettings(updatedSettings)

    var tpAutoAdjusted = false
    botMutationMutex.withLock {
      val currentBot = _uiState.value.botState
      val targetEx = currentBot.config.targetExchange
      val botPrimaryPair = currentBot.config.activePairs.firstOrNull() ?: targetEx.pairs.first()
      val targetFeeProfile = updatedSettings.feeProfileFor(targetEx, botPrimaryPair)
      val safeBot = if (!updatedSettings.isManualModeFor(targetEx) &&
        currentBot.config.takeProfitPercent <= targetFeeProfile.minRequiredTpPct
      ) {
        tpAutoAdjusted = true
        currentBot.copy(
          config = currentBot.config.copy(
            takeProfitPercent = round((targetFeeProfile.minRequiredTpPct + 0.15) * 100.0) / 100.0,
          ),
        )
      } else {
        currentBot
      }

      val updatedBot = repository.paperBotEngine.updatePositionsWithLivePrices(
        botState = safeBot,
        livePricesByKey = livePricesByKey,
        settings = updatedSettings,
      )
      repository.saveBotState(updatedBot)

      val s = _uiState.value
      val bundle = latestCandleBundle
      val updatedAnalysis = if (bundle != null) {
        val base = repository.recomputeAnalysisPure(
          bundle = bundle,
          macroTf = s.selectedMacroTf,
          chartTf = s.selectedChartTf,
          feeProfile = updatedSettings.feeProfileFor(bundle.ticker.exchange, bundle.ticker.symbol),
          previousAudited = s.marketAnalysis,
        )
        applyManualRrToAnalysis(base, updatedSettings) ?: base
      } else {
        applyManualRrToAnalysis(s.marketAnalysis, updatedSettings) ?: s.marketAnalysis
      }

      val updatedSnapshots = s.policySnapshotsByExchange.toMutableMap()
      newSchedules.forEach { (ex, sc) ->
        val prev = updatedSnapshots[ex]
        if (prev != null && prev.pair.equals(sc.syncedPair, ignoreCase = true)) {
          updatedSnapshots[ex] = prev.copy(
            takerBuyFeePct = sc.takerBuyFeePct,
            takerSellFeePct = sc.takerSellFeePct,
            makerBuyFeePct = sc.makerBuyFeePct,
            makerSellFeePct = sc.makerSellFeePct,
          )
        }
      }
      val cleanAlerts = s.policyAlerts.filter { it.category != PolicyChangeCategory.FEE_OR_TAX }

      // Fee sync stays completely silent unless explicitly triggered via showFeedback == true
      val nextSnackbar = if (showFeedback) {
        val labels = newSchedules.entries.joinToString(", ") { (ex, sc) ->
          val buyAllIn = sc.takerBuyFeePct + sc.buyTaxPct
          val sellAllIn = sc.takerSellFeePct + sc.sellTaxPct
          "${ex.displayName} ${CurrencyFormatter.formatFeePercent(buyAllIn)}%/${CurrencyFormatter.formatFeePercent(sellAllIn)}%"
        }
        "Biaya Buy/Sell tersinkronisasi: $labels"
      } else {
        s.snackbarMessage
      }

      val advisoryBundle = latestBotAdvisoryBundle
      val updatedAdvisoryAnalysis = if (advisoryBundle != null) {
        repository.botAnalysisFor(
          bundle = advisoryBundle,
          chartTf = s.selectedBotChartTf,
          feeProfile = updatedSettings.feeProfileFor(advisoryBundle.ticker.exchange, advisoryBundle.ticker.symbol),
          previousAudited = s.botAdvisoryAnalysis,
        )
      } else {
        s.botAdvisoryAnalysis
      }

      _uiState.update { state ->
        val next = state.copy(
          settings = updatedSettings,
          botState = updatedBot,
          marketAnalysis = updatedAnalysis,
          botAdvisoryAnalysis = updatedAdvisoryAnalysis,
          customMarketMakerPlan = buildCustomPlanIfNeeded(updatedAnalysis, state.marketMakerEntryPriceInput, updatedSettings),
          policySnapshotsByExchange = updatedSnapshots,
          policyAlerts = cleanAlerts,
          isSyncingFees = false,
          snackbarMessage = nextSnackbar,
        )
        next.copy(
          botSignalDiagnostic = buildDiagnosticFor(next),
          botStrategyAdvisory = buildBotAdvisoryFor(next),
        )
      }
    }
  }

  fun saveWalletBalances(
    usdtText: String,
    idrText: String,
    resetAllSimulation: Boolean,
  ) {
    val currentStateSnapshot = _uiState.value
    val currentBot = currentStateSnapshot.botState
    val execConfig = currentStateSnapshot.executionConfig
    val isVpsPaperMode = execConfig.isVpsCloud && currentBot.executionMode == BotExecutionMode.PAPER_SIMULATION
    if (isVpsPaperMode && currentStateSnapshot.isSavingWalletBalances) return
    if (resetAllSimulation &&
      currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    ) {
      _uiState.update { it.copy(snackbarMessage = "Reset simulasi tidak tersedia pada mode Live Spot.") }
      return
    }
    val usdtVal = if (resetAllSimulation) 0.0 else usdtText.replace(",", ".").toDoubleOrNull()
    val idrVal = if (resetAllSimulation) 0.0 else idrText.replace(".", "").replace(",", ".").toDoubleOrNull()
    if (usdtVal == null || idrVal == null || usdtVal < 0.0 || idrVal < 0.0 || !usdtVal.isFinite() || !idrVal.isFinite()) {
      _uiState.update {
        it.copy(
          walletModalError = if (isVpsPaperMode) "Nominal saldo virtual tidak valid (angka >= 0)." else it.walletModalError,
          snackbarMessage = "Nominal saldo virtual tidak valid",
        )
      }
      return
    }
    if (isVpsPaperMode) {
      _uiState.update { it.copy(isSavingWalletBalances = true, walletModalError = null) }
      viewModelScope.launch {
        val result = activeTradingRepository(execConfig).updatePaperBalance(
          currentState = currentBot,
          usdtBalance = usdtVal,
          idrBalance = idrVal,
          config = execConfig,
        )
        result.onSuccess { updatedBot ->
          botMutationMutex.withLock {
            _uiState.update {
              it.copy(
                botState = updatedBot,
                isWalletModalOpen = false,
                isSavingWalletBalances = false,
                walletModalError = null,
                vpsConnectionError = null,
                snackbarMessage = if (resetAllSimulation) {
                  "Saldo virtual VPS di-reset ke 0"
                } else {
                  "Saldo virtual VPS disimpan"
                },
              )
            }
          }
        }.onFailure { err ->
          val msg = err.message?.takeIf { it.isNotBlank() } ?: "Gagal menyimpan saldo virtual ke VPS."
          _uiState.update {
            it.copy(
              isSavingWalletBalances = false,
              walletModalError = msg,
              snackbarMessage = msg,
            )
          }
        }
      }
      return
    }
    viewModelScope.launch {
      botMutationMutex.withLock {
        val updatedBot = repository.paperBotEngine.updateVirtualWalletBalances(
          currentState = _uiState.value.botState,
          usdtBalance = usdtVal,
          idrBalance = idrVal,
          resetAllSimulation = resetAllSimulation,
        )
        repository.saveBotState(updatedBot, markWalletConfigured = true)
        _uiState.update {
          it.copy(
            botState = updatedBot,
            isWalletModalOpen = false,
            walletModalError = null,
            snackbarMessage = if (resetAllSimulation) "Simulasi & saldo virtual di-reset ke 0" else "Saldo virtual disimpan",
          )
        }
      }
    }
  }

  fun applyVirtualWalletPreset(
    idrAmount: Double? = null,
    usdtAmount: Double? = null,
  ) {
    viewModelScope.launch {
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val targetUsdt = usdtAmount?.takeIf { it.isFinite() && it >= 0.0 } ?: currentBot.wallets.usdtAvailable
        val targetIdr = idrAmount?.takeIf { it.isFinite() && it >= 0.0 } ?: currentBot.wallets.idrAvailable
        val updatedBot = repository.paperBotEngine.updateVirtualWalletBalances(
          currentState = currentBot,
          usdtBalance = targetUsdt,
          idrBalance = targetIdr,
          resetAllSimulation = false,
        )
        repository.saveBotState(updatedBot, markWalletConfigured = true)
        val label = when {
          idrAmount != null -> CurrencyFormatter.formatIdr(targetIdr)
          usdtAmount != null -> CurrencyFormatter.formatUsd(targetUsdt)
          else -> "Saldo diperbarui"
        }
        _uiState.update {
          it.copy(
            botState = updatedBot,
            snackbarMessage = "Saldo virtual preset diterapkan: $label",
          )
        }
      }
    }
  }

  fun resetPaperSimulationNow() {
    if (_uiState.value.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
      _uiState.update { it.copy(snackbarMessage = "Reset simulasi tidak tersedia pada mode Live Spot.") }
      return
    }
    viewModelScope.launch {
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val execConfig = _uiState.value.executionConfig
        val resetResult = activeTradingRepository(execConfig).resetSimulation(
          currentState = currentBot,
          config = execConfig,
        )
        resetResult.onSuccess { updatedBot ->
          _uiState.update {
            it.copy(
              botState = updatedBot,
              vpsConnectionError = if (execConfig.isVpsCloud) null else it.vpsConnectionError,
              snackbarMessage = if (execConfig.isVpsCloud) {
                "Perintah reset simulasi terkirim ke VPS · Posisi & statistik dibersihkan"
              } else {
                "Simulasi di-reset · Posisi paper & statistik dibersihkan ke modal awal"
              },
            )
          }
        }.onFailure { err ->
          _uiState.update {
            it.copy(
              vpsConnectionError = if (execConfig.isVpsCloud) err.localizedMessage else it.vpsConnectionError,
              snackbarMessage = err.localizedMessage ?: "Gagal mereset simulasi di server VPS",
            )
          }
        }
      }
    }
  }

  fun selectBotExecutionMode(mode: BotExecutionMode) {
    viewModelScope.launch {
      var targetExForRefresh: Exchange? = null
      botMutationMutex.withLock {
        val updated = _uiState.value.botState.copy(
          executionMode = mode,
          isRunning = false,
        )
        repository.saveBotState(updated)
        targetExForRefresh = updated.config.targetExchange
        _uiState.update {
          val next = it.copy(
            botState = updated,
            snackbarMessage = if (mode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
              "Mode Akun Asli aktif — Bot hanya diizinkan Buy & Sell Spot (tanpa transfer dana keluar)"
            } else {
              "Mode Simulasi (Paper) aktif"
            },
          )
          next.copy(botStrategyAdvisory = buildBotAdvisoryFor(next))
        }
      }
      refreshBotAdvisoryAnalysisIfNeeded(force = false)
      syncForegroundServiceForCurrentBot()
      if (mode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
        launch { syncPublicServerClockNow() }
      }
      targetExForRefresh?.let { ex ->
        launch { refreshBulkMarketPricesForPortfolio(ex) }
        if (mode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY && isExchangeVerifiedTradeOnly(ex)) {
          launch { refreshLiveSpotHoldings(showFeedback = false) }
        }
      }
    }
  }

  fun refreshLiveSpotHoldings(showFeedback: Boolean = true) {
    val botState = _uiState.value.botState
    val exchange = botState.config.targetExchange
    val creds = credentialStore.getCredentials(exchange)
    if (creds == null) {
      if (showFeedback) {
        _uiState.update {
          it.copy(snackbarMessage = "Masukkan & verifikasi API Key Trade-Only ${exchange.displayName} dulu untuk tarik saldo Spot.")
        }
      }
      return
    }
    viewModelScope.launch {
      _uiState.update { it.copy(isRefreshingSpotHoldings = true) }
      try {
        val quote = PortfolioValuationCalculator.resolveQuoteCurrencyForBot(_uiState.value.botState)
        val status = repository.liveSpotTradingClient.verifyAndFetchBalance(
          credentials = creds,
          confirmedNoWithdrawScope = true,
          quoteCurrency = quote,
        )
        lastLiveSpotRefreshMillis = System.currentTimeMillis()
        apiErrorRateBreaker.recordPrivateSuccess()
        // T4: detect POSITION_MISMATCH on the latest local qty BEFORE any recovery adjustment.
        val mismatches = PositionMismatchDetector.detect(
          _uiState.value.botState.openPositions,
          status.spotHoldings,
        )
        if (mismatches.isNotEmpty()) {
          LiveGuardAlertNotifier.dispatchIfEligible(
            context = getApplication(),
            executionMode = _uiState.value.botState.executionMode,
            reason = LiveGuardAlertPolicy.Reason.POSITION_MISMATCH,
            detail = mismatches.joinToString("; ") { m ->
              "POSITION_MISMATCH ${m.pair} lokal=${m.localQty} bursa=${m.exchangeQty}"
            },
          )
        }
        botMutationMutex.withLock {
          val latest = _uiState.value.botState
          val liveRecovery = repository.positionRecoveryManager.reconcileOnStartupOrRestart(
            botState = latest,
            settings = _uiState.value.settings,
            livePricesByKey = livePricesByKey,
            liveHoldingsByExchange = mapOf(exchange to status.spotHoldings),
          )
          val nextBot = if (liveRecovery.mutated) liveRecovery.updatedBotState else latest
          if (liveRecovery.mutated) {
            repository.saveBotState(nextBot)
          }
          _uiState.update { state ->
            state.copy(
              botState = nextBot,
              liveApiStatusByExchange = state.liveApiStatusByExchange + (exchange to status),
              portfolioLastUpdatedMillis = lastLiveSpotRefreshMillis,
            )
          }
        }
        reconcilePendingOrdersInternal(force = false)
        syncExternalTradeHistoryInternal()
        _uiState.update { state ->
          state.copy(
            orphanHoldings = repository.positionRecoveryManager.detectOrphanHoldings(
              holdings = status.spotHoldings,
              positions = state.botState.openPositions,
            ),
            isRefreshingSpotHoldings = false,
            liveApiStatusByExchange = state.liveApiStatusByExchange + (exchange to status),
            portfolioLastUpdatedMillis = lastLiveSpotRefreshMillis,
            snackbarMessage = if (showFeedback) {
              val coinCount = status.spotHoldings.count { !it.isCashQuote }
              "Saldo Spot ${exchange.displayName} diperbarui ($coinCount aset koin aktif)"
            } else {
              state.snackbarMessage
            },
          )
        }
        val orphans = _uiState.value.orphanHoldings
        if (orphans.isNotEmpty()) {
          LiveGuardAlertNotifier.dispatchIfEligible(
            context = getApplication(),
            executionMode = _uiState.value.botState.executionMode,
            reason = LiveGuardAlertPolicy.Reason.ORPHAN_HOLDING,
            detail = "ORPHAN_HOLDING: ${orphans.size} aset tanpa posisi lokal.",
          )
        }
        refreshBulkMarketPricesForPortfolio(exchange)
      } catch (secErr: SecurityException) {
        apiErrorRateBreaker.recordPrivateFailure()
        _uiState.update { it.copy(isRefreshingSpotHoldings = false) }
        handleSecurityViolation(exchange, secErr)
      } catch (e: CancellationException) { throw e } catch (err: Exception) {
        apiErrorRateBreaker.recordPrivateFailure()
        _uiState.update { state ->
          state.copy(
            isRefreshingSpotHoldings = false,
            snackbarMessage = if (showFeedback) {
              err.localizedMessage ?: "Gagal menarik saldo Spot ${exchange.displayName}"
            } else {
              state.snackbarMessage
            },
          )
        }
      }
    }
  }

  fun verifyAndSaveLiveApiKey(
    exchange: Exchange,
    apiKey: String,
    apiSecret: String,
    confirmedNoWithdrawScope: Boolean,
  ) {
    viewModelScope.launch {
      _uiState.update { it.copy(isVerifyingLiveApi = true) }
      val cleanKey = com.example.data.network.LiveSpotTradingClient.sanitizeCredentialInput(apiKey)
      val cleanSecret = com.example.data.network.LiveSpotTradingClient.sanitizeCredentialInput(apiSecret)
      val existingCreds = credentialStore.getCredentials(exchange)

      val resolvedKey = cleanKey.ifBlank { existingCreds?.apiKey.orEmpty() }
      val resolvedSecret = cleanSecret.ifBlank { existingCreds?.apiSecret.orEmpty() }

      if (resolvedKey.isBlank() || resolvedSecret.isBlank()) {
        _uiState.update {
          it.copy(
            isVerifyingLiveApi = false,
            snackbarMessage = when {
              resolvedKey.isBlank() && resolvedSecret.isBlank() ->
                "Masukkan API Key dan API Secret ${exchange.displayName} terlebih dahulu"
              resolvedKey.isBlank() ->
                "Masukkan API Key ${exchange.displayName} terlebih dahulu"
              else ->
                "Masukkan API Secret ${exchange.displayName} terlebih dahulu"
            },
          )
        }
        return@launch
      }

      val credsToUse = ExchangeApiCredentials(exchange, resolvedKey, resolvedSecret)
      val hasNewInput = cleanKey.isNotBlank() || cleanSecret.isNotBlank()

      try {
        val quote = if (exchange == Exchange.INDODAX) {
          val firstPair = _uiState.value.botState.config.activePairs.firstOrNull()
          if (firstPair != null) exchange.quoteCurrencyForPair(firstPair) else exchange.quoteCurrency
        } else {
          exchange.quoteCurrency
        }
        val status = repository.liveSpotTradingClient.verifyAndFetchBalance(
          credentials = credsToUse,
          confirmedNoWithdrawScope = confirmedNoWithdrawScope,
          quoteCurrency = quote,
        )
        if (hasNewInput) {
          credentialStore.saveCredentials(exchange, resolvedKey, resolvedSecret)
        }
        lastLiveSpotRefreshMillis = System.currentTimeMillis()
        _uiState.update { state ->
          state.copy(
            isVerifyingLiveApi = false,
            liveApiStatusByExchange = state.liveApiStatusByExchange + (exchange to status),
            portfolioLastUpdatedMillis = lastLiveSpotRefreshMillis,
            snackbarMessage = "Akun ${exchange.displayName} terverifikasi Trade-Only (Hanya Buy & Sell Spot)",
          )
        }
        launch { refreshBulkMarketPricesForPortfolio(exchange) }
        if (_uiState.value.settings.autoSyncFees) {
          val feePair = if (_uiState.value.selectedExchange == exchange) {
            _uiState.value.selectedPair
          } else {
            _uiState.value.botState.config.activePairs.firstOrNull() ?: exchange.pairs.first()
          }
          launch { syncSingleExchangeFee(exchange, feePair, showFeedback = false) }
        }
      } catch (secErr: SecurityException) {
        if (secErr.localizedMessage?.contains("centang konfirmasi", ignoreCase = true) == true) {
          _uiState.update { state ->
            state.copy(
              isVerifyingLiveApi = false,
              snackbarMessage = secErr.localizedMessage,
            )
          }
        } else {
          handleSecurityViolation(exchange, secErr)
        }
      } catch (e: CancellationException) { throw e } catch (err: Exception) {
        val failStatus = LiveApiConnectionStatus(
          exchange = exchange,
          isConnected = false,
          isVerifiedTradeOnly = false,
          hasForbiddenWithdrawOrTransferPermission = false,
          maskedApiKey = credentialStore.getMaskedApiKey(exchange),
          verificationMessage = err.localizedMessage ?: "Gagal terhubung ke ${exchange.displayName}",
        )
        _uiState.update { state ->
          state.copy(
            isVerifyingLiveApi = false,
            liveApiStatusByExchange = state.liveApiStatusByExchange + (exchange to failStatus),
            snackbarMessage = err.localizedMessage ?: "Verifikasi API ${exchange.displayName} gagal",
          )
        }
      }
    }
  }

  fun clearLiveApiKey(exchange: Exchange) {
    viewModelScope.launch {
      credentialStore.clearCredentials(exchange)
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val stoppedBot = if (currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
          currentBot.config.targetExchange == exchange
        ) {
          currentBot.copy(isRunning = false).also { repository.saveBotState(it) }
        } else {
          currentBot
        }
        _uiState.update { state ->
          state.copy(
            botState = stoppedBot,
            liveApiStatusByExchange = state.liveApiStatusByExchange + (exchange to LiveApiConnectionStatus(exchange = exchange)),
            snackbarMessage = "API Key ${exchange.displayName} dihapus dari perangkat",
          )
        }
      }
    }
  }

  fun requestBotToggle() {
    val s = _uiState.value
    val target = !s.botState.isRunning
    if (target && s.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY && !s.executionConfig.isVpsCloud) {
      val ex = s.botState.config.targetExchange
      if (!isExchangeVerifiedTradeOnly(ex)) {
        _uiState.update {
          it.copy(
            snackbarMessage = "Verifikasi API Key Trade-Only (tanpa Withdraw/Transfer) untuk ${ex.displayName} dulu sebelum aktifkan Bot Akun Asli.",
          )
        }
        return
      }
    } else if (target && s.botState.executionMode == BotExecutionMode.PAPER_SIMULATION) {
      val validationError = validatePaperStartSelection(s)
      if (validationError != null) {
        _uiState.update { it.copy(snackbarMessage = validationError) }
        return
      }
    }
    _uiState.update { it.copy(pendingBotToggleTarget = target) }
  }

  fun dismissBotToggleDialog() {
    _uiState.update { it.copy(pendingBotToggleTarget = null) }
  }

  fun confirmBotToggle() {
    val target = _uiState.value.pendingBotToggleTarget ?: return
    _uiState.update { it.copy(pendingBotToggleTarget = null) }
    viewModelScope.launch {
      val preSnap = _uiState.value
      val preExec = preSnap.executionConfig
      if (preExec.isVpsCloud) {
        val currentBot = preSnap.botState
        val currentSettings = preSnap.settings
        if (target && currentBot.executionMode == BotExecutionMode.PAPER_SIMULATION) {
          val validationError = validatePaperStartSelection(preSnap)
          if (validationError != null) {
            _uiState.update { it.copy(snackbarMessage = validationError) }
            return@launch
          }
        }
        val hasLive = currentBot.openPositions.any { it.isLiveOrder }
        val hasPending = currentBot.pendingOrders.any { it.isActive }
        if (ExecutionEngineMode.shouldStopForegroundServiceForVps(hasLive, hasPending)) {
          BotTradingForegroundService.stop(getApplication())
        }
        val activeRepo = activeTradingRepository(preExec)
        val commandResult = if (target) {
          activeRepo.startBot(currentBot, currentSettings, preExec)
        } else {
          activeRepo.stopBot(currentBot, "Bot dihentikan oleh pengguna", preExec)
        }
        commandResult.onSuccess { updated ->
          val meta = hybridBotRouter.vpsRepository.lastRuntimeMetadata
          val modeCode = meta.runtimeMode
          val startMessage = when (modeCode) {
            "live_full" -> "Bot VPS 24/7 aktif — Eksekusi Penuh (Live VPS)"
            "paper_full" -> "Bot VPS 24/7 aktif — Eksekusi Penuh (Paper)"
            "live_blocked_no_credentials" ->
              "Mode VPS Pemantauan Saja (Live belum aktif: ${meta.runtimeModeReason.orEmpty().ifBlank { "kredensial env belum aktif" }})"
            else -> "Bot VPS 24/7 aktif"
          }
          _uiState.update {
            it.copy(
              botState = updated,
              vpsConnectionError = null,
              vpsRuntimeMode = modeCode ?: it.vpsRuntimeMode,
              vpsRuntimeModeReason = meta.runtimeModeReason ?: it.vpsRuntimeModeReason,
              vpsExchangeConnectionStatus = meta.exchangeConnectionStatus.ifEmpty { it.vpsExchangeConnectionStatus },
              vpsPendingOrdersCount = meta.pendingOrdersCount,
              vpsLastContextMessage = meta.lastContextMessage ?: it.vpsLastContextMessage,
              snackbarMessage = if (target) startMessage else "Bot VPS 24/7 dihentikan — entry & Safety Order berhenti",
            )
          }
          if (target) {
            ensureVpsPollingLoopActive()
            refreshBotAdvisoryAnalysisIfNeeded(force = true)
          }
        }.onFailure { err ->
          val msg = err.localizedMessage ?: "Gagal mengirim perintah bot ke server VPS"
          _uiState.update {
            it.copy(
              vpsConnectionError = msg,
              snackbarMessage = msg,
            )
          }
        }
        return@launch
      }

      botMutationMutex.withLock {
        val stateSnapshot = _uiState.value
        val currentBot = stateSnapshot.botState
        val currentSettings = stateSnapshot.settings
        val execConfig = stateSnapshot.executionConfig
        if (target && currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
          if (!isExchangeVerifiedTradeOnly(currentBot.config.targetExchange)) {
            _uiState.update {
              it.copy(snackbarMessage = "Koneksi Trade-Only ${currentBot.config.targetExchange.displayName} belum terverifikasi.")
            }
            return@withLock
          }
        } else if (target && currentBot.executionMode == BotExecutionMode.PAPER_SIMULATION) {
          val validationError = validatePaperStartSelection(stateSnapshot)
          if (validationError != null) {
            _uiState.update { it.copy(snackbarMessage = validationError) }
            return@withLock
          }
        }

        val activeRepo = activeTradingRepository(execConfig)

        val startedOrStopped = if (target) {
          activeRepo.startBot(currentBot, currentSettings, execConfig).getOrElse { currentBot.copy(isRunning = true) }
        } else {
          activeRepo.stopBot(currentBot, "Bot dihentikan oleh pengguna", execConfig).getOrElse { currentBot.copy(isRunning = false) }
        }
        val updated = if (target) {
          val ex = startedOrStopped.config.targetExchange
          val quote = startedOrStopped.config.activePairs.firstOrNull()
            ?.let { ex.quoteCurrencyForPair(it) }
            ?: ex.quoteCurrency
          val liveHoldingsStatus = if (startedOrStopped.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
            isExchangeVerifiedTradeOnly(ex)
          ) {
            credentialStore.getCredentials(ex)?.let { creds ->
              runCatching {
                repository.liveSpotTradingClient.verifyAndFetchBalance(
                  credentials = creds,
                  confirmedNoWithdrawScope = true,
                  quoteCurrency = quote,
                )
              }.getOrNull()
            }
          } else {
            null
          }
          val recoveryOnStart = repository.positionRecoveryManager.reconcileOnStartupOrRestart(
            botState = startedOrStopped,
            settings = currentSettings,
            livePricesByKey = livePricesByKey,
            liveHoldingsByExchange = liveHoldingsStatus?.let { mapOf(ex to it.spotHoldings) } ?: emptyMap(),
          )
          if (recoveryOnStart.mutated) {
            repository.saveBotState(recoveryOnStart.updatedBotState)
          }
          if (liveHoldingsStatus != null) {
            _uiState.update {
              it.copy(liveApiStatusByExchange = it.liveApiStatusByExchange + (ex to liveHoldingsStatus))
            }
          }
          recoveryOnStart.updatedBotState
        } else {
          startedOrStopped
        }
        val hasPendingLocal = updated.pendingOrders.any { it.isActive }
        val hasLiveLocal = updated.openPositions.any { it.isLiveOrder }
        if (target) {
          BotTradingForegroundService.startOrSync(getApplication())
        } else if (!hasPendingLocal && !hasLiveLocal) {
          BotTradingForegroundService.stop(getApplication())
        }
        val modeLabel = if (updated.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
          "Bot Akun Asli (Spot Buy/Sell Only)"
        } else {
          "Bot Simulasi"
        }
        val activeRegime = _uiState.value.botAdvisoryAnalysis?.marketRegime
          ?: _uiState.value.marketAnalysis?.marketRegime
        val regimeLockSuffix = if (target && activeRegime == MarketRegime.BEARISH_CORRECTION) {
          " · Regime Safety Lock aktif: entry Tranche 1 ditahan hingga konfirmasi reversal 15m/60m"
        } else {
          ""
        }
        _uiState.update { state ->
          val next = state.copy(
            botState = updated,
            snackbarMessage = if (target) {
              "$modeLabel aktif — berjalan terus selama internet tersambung$regimeLockSuffix"
            } else {
              "$modeLabel dihentikan"
            },
          )
          enrichStateWithRiskAndSlots(
            next.copy(
              botSignalDiagnostic = buildDiagnosticFor(next),
              botStrategyAdvisory = buildBotAdvisoryFor(next),
            ),
          )
        }
        if (target) {
          refreshBotAdvisoryAnalysisIfNeeded(force = true)
          launch { syncPublicServerClockNow() }
        }
      }
      if (target && _uiState.value.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
        reconcilePendingOrdersInternal(force = true)
      }
    }
  }

  /**
   * Explicit live-spot stop choice: never silently sells or cancels exchange orders.
   */
  fun confirmLiveStop(choice: LiveStopChoice) {
    _uiState.update { it.copy(pendingBotToggleTarget = null) }
    val execConfig = _uiState.value.executionConfig
    if (execConfig.isVpsCloud && choice != LiveStopChoice.EMERGENCY_SELL) {
      emergencyStopVpsBot(
        reason = if (choice == LiveStopChoice.CANCEL_PENDING) {
          "Live Stop VPS: antrean & entry dihentikan oleh pengguna"
        } else {
          "Live Stop VPS: dijeda & posisi tetap ditahan"
        },
      )
      return
    }
    if (choice == LiveStopChoice.EMERGENCY_SELL) {
      if (execConfig.isVpsCloud) {
        emergencyStopVpsBot(reason = "Emergency Stop VPS sebelum evaluasi jual darurat")
      }
      emergencySellAllLivePositions()
      return
    }
    viewModelScope.launch {
      val snapshot = _uiState.value.botState
      if (snapshot.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) return@launch
      val ex = snapshot.config.targetExchange
      // Network cancels happen BEFORE the mutation lock so UI/other bot work is never stalled.
      val cancelResults = if (choice == LiveStopChoice.CANCEL_PENDING) {
        val creds = credentialStore.getCredentials(ex)
        snapshot.pendingOrders
          .filter { it.isActive && it.exchange == ex && it.side.equals("BUY", ignoreCase = true) }
          .map { pending ->
            val result = if (creds == null || !isExchangeVerifiedTradeOnly(ex)) {
              null
            } else {
              try {
                repository.liveSpotTradingClient.cancelSpotOrder(
                  credentials = creds,
                  pair = pending.pair,
                  clientOrderId = pending.clientOrderId,
                  side = pending.side,
                  openCoinQty = pending.sentCoinQty,
                  openQuoteAmount = pending.sentQuoteAmount,
                  executionMode = snapshot.executionMode,
                )
              } catch (_: Exception) {
                apiErrorRateBreaker.recordPrivateFailure()
                null
              }
            }
            pending.clientOrderId to result
          }
      } else {
        emptyList()
      }
      botMutationMutex.withLock {
        val current = _uiState.value.botState
        if (current.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) return@withLock
        var updated = current.copy(isRunning = false)
        var canceledCount = 0
        var retainedCount = 0
        if (choice == LiveStopChoice.CANCEL_PENDING) {
          updated = updated.copy(
            pendingFvgOrders = updated.pendingFvgOrders.filterNot {
              it.exchangeId.equals(ex.id, ignoreCase = true)
            },
          )
          val applied = PendingOrderReconciler.applyCancelResults(updated, cancelResults)
          updated = applied.state
          canceledCount = applied.canceledCount
          retainedCount = applied.retainedCount
        }
        val log = ExecutionLog(
          id = "log-${System.nanoTime()}",
          timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
          exchange = ex,
          pair = updated.config.activePairs.firstOrNull() ?: ex.pairs.first(),
          action = if (choice == LiveStopChoice.CANCEL_PENDING) {
            "LIVE STOP • ORDER TERTUNDA DIBATALKAN"
          } else {
            "LIVE STOP • POSISI DITAHAN"
          },
          detailId = if (choice == LiveStopChoice.CANCEL_PENDING) {
            when {
              retainedCount > 0 ->
                "Cancel bursa: $canceledCount terkonfirmasi, $retainedCount TETAP aktif (bursa belum pasti/tidak terhubung). Posisi tetap HOLDING."
              canceledCount > 0 ->
                "Cancel bursa terkonfirmasi untuk $canceledCount order. Antrean aplikasi dikosongkan. Posisi tetap HOLDING."
              else ->
                "Antrean Buy/DCA aplikasi dikosongkan. Posisi dan koin yang sudah terbeli tetap HOLDING."
            }
          } else {
            "Entry baru dihentikan. Posisi dan order di bursa tidak disentuh (mode aman)."
          },
          feeAmount = 0.0,
          taxAmount = 0.0,
          price = 0.0,
          status = LogStatus.CLOSED,
          isLiveOrder = true,
        )
        updated = updated.copy(executionLogs = (listOf(log) + updated.executionLogs).take(40))
        repository.saveBotState(updated)
        val hasActivePending = updated.pendingOrders.any { it.isActive }
        val hasActiveLive = updated.openPositions.any { it.isLiveOrder }
        if (!hasActivePending && !hasActiveLive) {
          BotTradingForegroundService.stop(getApplication())
        } else if (hasActivePending) {
          BotTradingForegroundService.startOrSync(getApplication())
        }
        _uiState.update { state ->
          enrichStateWithRiskAndSlots(
            state.copy(
              botState = updated,
              snackbarMessage = if (choice == LiveStopChoice.CANCEL_PENDING) {
                if (retainedCount > 0) {
                  "Bot dihentikan · $retainedCount order TETAP aktif di bursa/aplikasi · posisi ditahan"
                } else {
                  "Bot dihentikan · antrean tertunda dibatalkan · posisi tetap ditahan"
                }
              } else if (hasActivePending) {
                "Entry baru dihentikan · layanan tetap aktif untuk memantau order pending yang tersisa"
              } else {
                "Bot dihentikan · posisi tetap ditahan (HOLDING)"
              },
            ),
          )
        }
      }
      if (choice == LiveStopChoice.CANCEL_PENDING) {
        refreshLiveSpotHoldings(showFeedback = false)
      }
    }
  }

  /**
   * WP-S8e seam: only non-emergency paths can ever choose a maker limit order, and only when
   * [MakerFirstLiveGate] is enabled. Emergency paths call the market client directly.
   */
  private suspend fun makerLimitOrMarket(
    credentials: com.example.data.local.ExchangeApiCredentials,
    state: BotState,
    exchange: Exchange,
    pair: String,
    side: MakerOrderSide,
    coinQty: Double,
    bestBid: Double,
    bestAsk: Double,
    minProfitableExit: Double,
    passesNetFloor: Boolean,
    feePct: Double,
    taxPct: Double,
    persist: suspend (BotState) -> Boolean,
  ): MakerLimitExecution {
    val quote = exchange.quoteCurrencyForPair(pair)
    val tick = when {
      exchange == Exchange.INDODAX && quote.equals("IDR", ignoreCase = true) -> 1.0
      exchange == Exchange.INDODAX -> 0.01
      else -> 0.00000001
    }
    val makerQuote = MakerQuote(
      bestBid = bestBid,
      bestAsk = bestAsk,
      tickSize = tick,
      minExitMaker = minProfitableExit,
      minExitTaker = minProfitableExit,
    )
    val plannedPrice = if (side == MakerOrderSide.BUY) {
      MakerFirstOrderRouter.buyMakerPrice(makerQuote)
    } else {
      MakerFirstOrderRouter.sellMakerPrice(makerQuote)
    }
    fun freshId(): String = if (exchange == Exchange.BINANCE) {
      java.util.UUID.randomUUID().toString()
    } else {
      "qp" + java.util.UUID.randomUUID().toString().replace("-", "")
    }
    val request = MakerLimitRequest(
      exchange = exchange,
      pair = pair,
      side = side,
      coinQty = coinQty,
      limitPrice = plannedPrice,
      bestBid = bestBid,
      bestAsk = bestAsk,
      tickSize = tick,
      minProfitableExit = minProfitableExit,
      passesNetFloor = passesNetFloor,
      clientOrderId = freshId(),
      nextClientOrderId = freshId(),
    )
    return makerOrderExecutor.execute(
      state = state,
      request = request,
      persist = persist,
      place = { pending, postOnly ->
        repository.liveSpotTradingClient.placeLimitSpotOrder(
          credentials = credentials,
          pair = pair,
          isBuy = side == MakerOrderSide.BUY,
          coinQty = coinQty,
          limitPrice = plannedPrice,
          feePct = feePct,
          taxPct = taxPct,
          executionMode = state.executionMode,
          clientOrderId = pending.clientOrderId,
          postOnly = postOnly,
        )
      },
      gateEnabled = MakerFirstLiveGate.ENABLED,
    )
  }

  private fun emergencySellAllLivePositions() {
    viewModelScope.launch {
      liveOrderExecutionMutex.withLock {
        val snapshot = _uiState.value
        val ex = snapshot.botState.config.targetExchange
        val creds = credentialStore.getCredentials(ex)
        if (creds == null || !isExchangeVerifiedTradeOnly(ex)) {
          _uiState.update {
            it.copy(snackbarMessage = "Koneksi Trade-Only ${ex.displayName} dibutuhkan untuk Jual Paksa Darurat.")
          }
          return@withLock
        }
        botMutationMutex.withLock {
          val stopped = _uiState.value.botState.copy(isRunning = false)
          repository.saveBotState(stopped)
          _uiState.update { it.copy(botState = stopped) }
        }
        // K3: leftover Live maker/Antri pendings never reached the exchange while the gate is off.
        releaseLocalMakerPendingsIfNeeded()
        val buyPendings = _uiState.value.botState.pendingOrders.filter {
          it.isActive && it.exchange == ex && it.side.equals("BUY", ignoreCase = true)
        }
        if (buyPendings.isNotEmpty()) {
          val cancelResults = buyPendings.map { pending ->
            pending.clientOrderId to try {
              repository.liveSpotTradingClient.cancelSpotOrder(
                credentials = creds,
                pair = pending.pair,
                clientOrderId = pending.clientOrderId,
                side = pending.side,
                openCoinQty = pending.sentCoinQty,
                openQuoteAmount = pending.sentQuoteAmount,
                executionMode = _uiState.value.botState.executionMode,
              )
            } catch (_: Exception) {
              apiErrorRateBreaker.recordPrivateFailure()
              null
            }
          }
          when (val emergencyGate = com.example.data.bot.MarketSellGate.decideEmergency(cancelResults)) {
            is com.example.data.bot.MarketSellGate.EmergencySellDecision.ConfirmManually -> {
              _uiState.update {
                it.copy(
                  snackbarMessage = "Jual paksa ditahan: ${emergencyGate.reason} Konfirmasi manual diperlukan karena order BUY/Antri mungkin masih aktif.",
                )
              }
              return@withLock
            }
            com.example.data.bot.MarketSellGate.EmergencySellDecision.Proceed -> {
              botMutationMutex.withLock {
                val latest = _uiState.value.botState
                val applied = PendingOrderReconciler.applyCancelResults(latest, cancelResults)
                repository.saveBotState(applied.state)
                _uiState.update { it.copy(botState = applied.state) }
              }
            }
          }
        }
        val targetIds = _uiState.value.botState.openPositions
          .filter { it.isLiveOrder && it.exchange == ex }
          .map { it.id }
        var sold = 0
        var failed = 0
        var persistFailedCount = 0
        targetIds.forEach { positionId ->
          val pos = _uiState.value.botState.openPositions.firstOrNull { it.id == positionId && it.isLiveOrder }
            ?: return@forEach
          syncCachedBestBidAsk(pos.exchange, pos.pair)
          val fetchedTicker = repository.fetchLiveTicker(pos.exchange, pos.pair).getOrNull()
          if (fetchedTicker != null && fetchedTicker.lastPrice.isFinite() && fetchedTicker.lastPrice > 0.0) {
            val tickerKey = "${pos.exchange.id}|${pos.pair}"
            livePricesByKey[tickerKey] = fetchedTicker.lastPrice
            rememberLivePriceFreshness(tickerKey, fetchedTicker.fetchedAtMillis)
          }
          val fresh = livePricesByKey["${pos.exchange.id}|${pos.pair}"]
            ?: fetchedTicker?.lastPrice
            ?: pos.bestBidPrice.takeIf { it.isFinite() && it > 0.0 }
            ?: pos.currentPrice
          val feeProfile = _uiState.value.settings.feeProfileFor(pos.exchange, pos.pair)
          val safeSell = resolveFreshSafeLiveSellQty(creds, pos, fresh)
          if (safeSell.isQtyMismatch || safeSell.qty <= 0.0) {
            failed += 1
            return@forEach
          }
          val intent = prepareAndPersistOrderIntent(
            exchange = pos.exchange,
            pair = pos.pair,
            side = "SELL",
            sentQuoteAmount = 0.0,
            sentCoinQty = safeSell.qty,
            positionId = pos.id,
            safetyIntent = null,
            pathTag = "EMERGENCY_SELL_ALL",
          ) ?: run {
            failed += 1
            return@forEach
          }
          try {
            val dustRules = liveSellDustRules(pos.exchange, pos.pair)
            val sellRes = repository.liveSpotTradingClient.placeSpotSell(
              credentials = creds,
              pair = pos.pair,
              coinQuantity = safeSell.qty,
              referencePrice = fresh,
              feePct = feeProfile.sellFeePct,
              taxPct = feeProfile.sellTaxPct,
              executionMode = _uiState.value.botState.executionMode,
              referenceTimestampMs = referenceTimestampMsFor(pos.exchange, pos.pair),
              bestBidPrice = bestBidAskByKey["${pos.exchange.id}|${pos.pair}"]?.first ?: 0.0,
              bestAskPrice = bestBidAskByKey["${pos.exchange.id}|${pos.pair}"]?.second ?: 0.0,
              clientOrderIdOverride = intent.clientOrderId,
            )
            botMutationMutex.withLock {
              val latest = _uiState.value.botState
              val recorded = repository.paperBotEngine.recordLiveSellExecution(
                currentState = latest,
                positionId = pos.id,
                result = sellRes,
                actionLabel = "JUAL PAKSA DARURAT (SEMUA)",
                status = LogStatus.WARNING,
                stepSize = dustRules.first,
                minNotional = dustRules.second,
              )
              val recordedCleared = clearSubmittingOrder(recorded, intent.clientOrderId)
              val persist = persistLiveSellOutcome(
                recordedState = recordedCleared,
                exchange = pos.exchange,
                pair = pos.pair,
                positionId = pos.id,
                result = sellRes,
                save = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
              )
              if (!persist.saved) persistFailedCount += 1
              _uiState.update { state ->
                enrichStateWithRiskAndSlots(state.copy(botState = persist.state))
              }
            }
            sold += 1
          } catch (e: CancellationException) {
            throw e
          } catch (amb: AmbiguousOrderException) {
            botMutationMutex.withLock {
              val base = if (amb.clientOrderId != intent.clientOrderId) {
                clearSubmittingOrder(_uiState.value.botState, intent.clientOrderId)
              } else {
                _uiState.value.botState
              }
              val latest = base.markPendingReconcile(
                exchange = pos.exchange,
                pair = pos.pair,
                clientOrderId = amb.clientOrderId.ifBlank { intent.clientOrderId },
                side = "SELL",
                markPosition = true,
                sentQuoteAmount = 0.0,
                sentCoinQty = safeSell.qty,
              )
              repository.saveBotState(latest)
              _uiState.update { it.copy(botState = latest) }
            }
            failed += 1
          } catch (rej: Exception) {
            apiErrorRateBreaker.recordPrivateFailure()
            if (isExplicitPrePostOrExchangeRejection(rej)) {
              clearSubmittingAfterRejection(intent.clientOrderId)
            } else {
              promoteSubmittingToPendingReconcile(
                exchange = pos.exchange,
                pair = pos.pair,
                clientOrderId = intent.clientOrderId,
                side = "SELL",
                markPosition = true,
                sentQuoteAmount = 0.0,
                sentCoinQty = safeSell.qty,
                positionId = pos.id,
              )
            }
            failed += 1
          }
        }
        val remainingLive = _uiState.value.botState.openPositions.count { it.isLiveOrder }
        val remainingPending = _uiState.value.botState.pendingOrders.count { it.isActive }
        if (remainingLive == 0 && remainingPending == 0) {
          BotTradingForegroundService.stop(getApplication())
        }
        botMutationMutex.withLock {
          _uiState.update { state ->
            enrichStateWithRiskAndSlots(
              state.copy(
                snackbarMessage = "Jual paksa selesai: $sold terjual, $failed gagal · " +
                  "$remainingLive posisi live tersisa" +
                  if (persistFailedCount > 0) {
                    " · $persistFailedCount order sukses tetapi state gagal disimpan (PENDING_RECONCILE)"
                  } else {
                    ""
                  },
              ),
            )
          }
        }
        val quote = _uiState.value.botState.openPositions.firstOrNull { it.exchange == ex }
          ?.let { ex.quoteCurrencyForPair(it.pair) }
          ?: ex.quoteCurrency
        runCatching {
          repository.liveSpotTradingClient.verifyAndFetchBalance(
            credentials = creds,
            confirmedNoWithdrawScope = true,
            quoteCurrency = quote,
          )
        }.getOrNull()?.let { status ->
          _uiState.update { it.copy(liveApiStatusByExchange = it.liveApiStatusByExchange + (ex to status)) }
        }
      }
    }
  }

  fun onBackgroundServiceTimedOut() {
    val stopped = BackgroundServicePolicy.statusAfterTimeout(_uiState.value.botState)
    _uiState.update {
      it.copy(
        botState = stopped,
        backgroundServiceStoppedBySystem = true,
        snackbarMessage = "Layanan latar belakang dihentikan sistem Android (batas dataSync). Bot dihentikan; posisi tidak terlindungi sampai aplikasi dibuka kembali.",
      )
    }
    CriticalAlertNotifier.dispatchServiceTimeout(getApplication())
    LiveGuardAlertNotifier.dispatchIfEligible(
      context = getApplication(),
      executionMode = stopped.executionMode,
      reason = LiveGuardAlertPolicy.Reason.UNEXPECTED_STOP,
      detail = LiveGuardAlertPolicy.defaultDetail(LiveGuardAlertPolicy.Reason.UNEXPECTED_STOP),
    )
    viewModelScope.launch { repository.saveBotState(stopped) }
  }

  fun stopBotFromUserAction() {
    val execConfig = _uiState.value.executionConfig
    if (execConfig.isVpsCloud) {
      emergencyStopVpsBot("Bot dihentikan oleh pengguna")
      return
    }
    viewModelScope.launch {
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        if (!currentBot.isRunning) {
          val hasLive = currentBot.openPositions.any { it.isLiveOrder }
          val hasPending = currentBot.pendingOrders.any { it.isActive }
          if (!hasLive && !hasPending) {
            BotTradingForegroundService.stop(getApplication())
          }
          return@withLock
        }

        val isLive = currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
        val stopLog = ExecutionLog(
          id = "log-${System.nanoTime()}",
          timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
          exchange = currentBot.config.targetExchange,
          pair = currentBot.config.activePairs.firstOrNull() ?: currentBot.config.targetExchange.pairs.first(),
          action = "BOT DIHENTIKAN USER",
          detailId = "Bot dihentikan melalui tombol Hentikan Bot pada notifikasi.",
          feeAmount = 0.0,
          taxAmount = 0.0,
          price = 0.0,
          status = LogStatus.CLOSED,
          isLiveOrder = isLive,
        )
        val updated = currentBot.copy(
          isRunning = false,
          executionLogs = (listOf(stopLog) + currentBot.executionLogs).take(40),
        )
        repository.saveBotState(updated)
        val hasPending = updated.pendingOrders.any { it.isActive }
        val hasLive = updated.openPositions.any { it.isLiveOrder }
        if (!hasPending && !hasLive) {
          BotTradingForegroundService.stop(getApplication())
        }
        _uiState.update {
          it.copy(
            botState = updated,
            snackbarMessage = if (hasPending) {
              "Bot dihentikan · layanan latar tetap aktif karena masih ada order pending/SUBMITTING"
            } else {
              "Bot dihentikan oleh pengguna"
            },
          )
        }
      }
    }
  }

  fun emergencyStopVpsBot(
    reason: String = "Emergency Stop VPS aktif: entry baru & Safety Order dihentikan",
  ) {
    viewModelScope.launch {
      val snapshot = _uiState.value
      val currentBot = snapshot.botState
      val execConfig = snapshot.executionConfig
      if (!execConfig.isVpsCloud) return@launch
      val hasLive = currentBot.openPositions.any { it.isLiveOrder }
      val hasPending = currentBot.pendingOrders.any { it.isActive }
      if (ExecutionEngineMode.shouldStopForegroundServiceForVps(hasLive, hasPending)) {
        BotTradingForegroundService.stop(getApplication())
      }
      hybridBotRouter.vpsRepository.emergencyStopBot(
        currentState = currentBot,
        reason = reason,
        config = execConfig,
      ).onSuccess { updated ->
        val meta = hybridBotRouter.vpsRepository.lastRuntimeMetadata
        _uiState.update {
          it.copy(
            botState = updated,
            vpsConnectionError = null,
            vpsRuntimeMode = meta.runtimeMode ?: it.vpsRuntimeMode,
            vpsRuntimeModeReason = meta.runtimeModeReason ?: it.vpsRuntimeModeReason,
            vpsExchangeConnectionStatus = meta.exchangeConnectionStatus.ifEmpty { it.vpsExchangeConnectionStatus },
            vpsPendingOrdersCount = meta.pendingOrdersCount,
            vpsLastContextMessage = meta.lastContextMessage ?: it.vpsLastContextMessage,
            snackbarMessage = "Emergency Stop VPS aktif — entry baru & Safety Order dihentikan",
          )
        }
      }.onFailure { err ->
        val msg = err.localizedMessage ?: "Gagal mengirim Emergency Stop ke server VPS"
        _uiState.update {
          it.copy(
            vpsConnectionError = msg,
            snackbarMessage = msg,
          )
        }
      }
    }
  }

  private suspend fun appendRuntimeSystemLog(
    action: String,
    detailId: String,
    status: LogStatus,
  ) {
    botMutationMutex.withLock {
      val currentBot = _uiState.value.botState
      val log = ExecutionLog(
        id = "log-${System.nanoTime()}",
        timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
        exchange = currentBot.config.targetExchange,
        pair = currentBot.config.activePairs.firstOrNull() ?: currentBot.config.targetExchange.pairs.first(),
        action = action,
        detailId = detailId,
        feeAmount = 0.0,
        taxAmount = 0.0,
        price = 0.0,
        status = status,
        isLiveOrder = currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      val updated = currentBot.copy(
        executionLogs = (listOf(log) + currentBot.executionLogs).take(40),
      )
      repository.saveBotState(updated)
      _uiState.update { it.copy(botState = updated) }
    }
  }

  private suspend fun autoVerifyAllStoredCredentials() {
    autoVerifyMutex.withLock {
      lastAutoVerifyAttemptMillis = System.currentTimeMillis()
      for (ex in Exchange.entries) {
        val creds = credentialStore.getCredentials(ex) ?: continue
        val currentStatus = _uiState.value.liveApiStatusByExchange[ex]
        if (currentStatus?.isVerifiedTradeOnly == true) continue
        val cfg = _uiState.value.botState.config
        val quote = if (ex == Exchange.INDODAX) {
          val firstPair = cfg.activePairs.firstOrNull()
          if (firstPair != null) ex.quoteCurrencyForPair(firstPair) else ex.quoteCurrency
        } else {
          ex.quoteCurrency
        }
        try {
          val verifiedStatus = repository.liveSpotTradingClient.verifyAndFetchBalance(
            credentials = creds,
            confirmedNoWithdrawScope = true,
            quoteCurrency = quote,
          )
          lastLiveSpotRefreshMillis = System.currentTimeMillis()
          _uiState.update { state ->
            state.copy(
              liveApiStatusByExchange = state.liveApiStatusByExchange + (ex to verifiedStatus),
              portfolioLastUpdatedMillis = lastLiveSpotRefreshMillis,
            )
          }
        } catch (secErr: SecurityException) {
          handleSecurityViolation(ex, secErr)
        } catch (e: CancellationException) { throw e } catch (_: Exception) {
          // Transient network failure: keep saved credentials & bot running, retry when online
        }
      }
    }
  }

  private suspend fun onInternetRestored() {
    val curBot = _uiState.value.botState
    if (curBot.isRunning) {
      appendRuntimeSystemLog(
        action = "KONEKSI PULIH",
        detailId = "Internet tersambung kembali — bot otomatis melanjutkan pemantauan & eksekusi.",
        status = LogStatus.SUCCESS,
      )
    }
    autoVerifyAllStoredCredentials()
    restartStreamIfBinance()
    refreshExchangeCatalogAndOpportunities(_uiState.value.selectedExchange)
    refreshBulkMarketPricesForPortfolio(_uiState.value.botState.config.targetExchange)
    fetchFullMarketAnalysis(showSpinner = false)
    if (_uiState.value.executionConfig.isVpsCloud) {
      syncVpsStateOnce(showFeedback = false)
    } else {
      evaluateBackgroundBotPairsIfNeeded()
    }
  }

  override fun onCleared() {
    fetchAnalysisJob?.cancel()
    botAdvisoryJob?.cancel()
    scannerJob?.cancel()
    binanceWsJob?.cancel()
    vpsPollingJob?.cancel()
    networkMonitor.unregister()
    super.onCleared()
  }

  fun selectScalpingStrategy(strategy: ScalpingStrategy) {
    viewModelScope.launch {
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val currentCfg = currentBot.config
        val presetConfig = currentCfg.withStrategyPreset(
          newStrategy = strategy,
          exchange = currentCfg.targetExchange,
        )
        val newConfig = presetConfig.copy(
          maxOpenPositions = maxOf(presetConfig.maxOpenPositions, currentCfg.activePairs.size).coerceIn(1, 7),
        )
        val updatedBot = currentBot.copy(config = newConfig)
        repository.saveBotState(updatedBot)
        _uiState.update {
          val next = it.copy(
            botState = updatedBot,
            snackbarMessage = "${strategy.shortNumberLabel}: ${strategy.titleId} diterapkan",
          )
          enrichStateWithRiskAndSlots(
            next.copy(
              botSignalDiagnostic = buildDiagnosticFor(next),
              botStrategyAdvisory = buildBotAdvisoryFor(next),
            ),
          )
        }
      }
    }
  }

  fun switchToBearishDefensiveStrategy() {
    selectScalpingStrategy(ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE)
  }

  fun applyIndodaxSpotBuyLowSellHighPreset() {
    viewModelScope.launch {
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val oldCfg = currentBot.config
        val idrPairs = if (oldCfg.targetExchange == Exchange.INDODAX && oldCfg.activePairs.isNotEmpty()) {
          oldCfg.activePairs
        } else {
          setOf("BTC/IDR", "ETH/IDR", "SOL/IDR")
        }
        val baseCapital = if (oldCfg.targetExchange == Exchange.INDODAX && oldCfg.orderCapital >= 10_000.0) {
          oldCfg.orderCapital
        } else {
          1_000_000.0
        }
        val rawPreset = oldCfg.withStrategyPreset(
          newStrategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
          exchange = Exchange.INDODAX,
          baseNormalCapital = baseCapital,
        )
        val preset = BotRiskEvaluator.normalizeAndValidateBotConfig(
          rawPreset.copy(
            activePairs = idrPairs,
            maxOpenPositions = maxOf(rawPreset.maxOpenPositions, idrPairs.size).coerceIn(1, 7),
            holdUntilProfitEnabled = true,
            noLossSellEnabled = true,
            trailingStopEnabled = true,
            macroGuardrailEnabled = false,
            trailingPullbackPercent = BotRiskEvaluator.DEFAULT_INDODAX_TRAILING_PULLBACK_PCT,
            dcaTriggerDropPct = BotRiskEvaluator.DEFAULT_DCA_TRIGGER_DROP_PCT,
          ),
        )
        val updatedBot = currentBot.copy(config = preset)
        repository.saveBotState(updatedBot)
        _uiState.update {
          val next = it.copy(
            botState = updatedBot,
            snackbarMessage = "Mode Spot Beli Rendah · Jual Tinggi (Anti-Cutloss) diterapkan untuk Indodax",
          )
          enrichStateWithRiskAndSlots(
            next.copy(
              botSignalDiagnostic = buildDiagnosticFor(next),
              botStrategyAdvisory = buildBotAdvisoryFor(next),
            ),
          )
        }
      }
      refreshBotAdvisoryAnalysisIfNeeded(force = false)
    }
  }

  fun applyRecommendedBotStrategy() {
    val advisory = _uiState.value.botStrategyAdvisory ?: return
    viewModelScope.launch {
      botMutationMutex.withLock {
        val stateNow = _uiState.value
        val currentBot = stateNow.botState
        val primaryPair = currentBot.config.activePairs.firstOrNull()
          ?: currentBot.config.targetExchange.pairs.first()
        val feeProfile = stateNow.settings.feeProfileFor(currentBot.config.targetExchange, primaryPair)
        val rawConfig = applyStrategyAdvisoryToBotConfig(
          oldConfig = currentBot.config,
          advisory = advisory,
          feeProfile = feeProfile,
        )
        val newConfig = rawConfig.copy(
          maxOpenPositions = maxOf(rawConfig.maxOpenPositions, currentBot.config.activePairs.size).coerceIn(1, 7),
        )
        val updatedBot = currentBot.copy(config = newConfig)
        repository.saveBotState(updatedBot)
        _uiState.update { state ->
          val next = state.copy(
            botState = updatedBot,
            snackbarMessage = "Rekomendasi ${advisory.recommendedStrategy.shortNumberLabel} (${advisory.recommendedStrategy.titleId}) diterapkan · TP +${newConfig.takeProfitPercent}%",
          )
          enrichStateWithRiskAndSlots(
            next.copy(
              botSignalDiagnostic = buildDiagnosticFor(next),
              botStrategyAdvisory = buildBotAdvisoryFor(next),
            ),
          )
        }
      }
    }
  }

  fun openBotLiveTradingScreen() {
    _uiState.update { it.copy(isBotLiveScreenExpanded = true) }
    refreshBotAdvisoryAnalysisIfNeeded(force = false)
  }

  fun closeBotLiveTradingScreen() {
    _uiState.update { it.copy(isBotLiveScreenExpanded = false) }
  }

  fun selectBotMonitorPair(pair: String) {
    val normalized = pair.trim().uppercase()
    if (normalized.isBlank()) return
    _uiState.update { it.copy(selectedBotMonitorPair = normalized) }
    refreshBotAdvisoryAnalysisIfNeeded(force = true)
  }

  fun selectBotChartTimeframe(tf: ChartTimeframe) {
    _uiState.update { it.copy(selectedBotChartTf = tf) }
    val snap = _uiState.value
    val botPair = snap.resolvedBotMonitorPair()
    val bundle = latestBotAdvisoryBundle?.takeIf {
      it.ticker.exchange == snap.botState.config.targetExchange && it.ticker.symbol == botPair
    } ?: latestCandleBundle?.takeIf {
      it.ticker.exchange == snap.botState.config.targetExchange && it.ticker.symbol == botPair
    }
    if (bundle != null) {
      val feeProfile = snap.settings.feeProfileFor(bundle.ticker.exchange, bundle.ticker.symbol)
      val recomputed = repository.botAnalysisFor(
        bundle = bundle,
        chartTf = tf,
        feeProfile = feeProfile,
        previousAudited = snap.botAdvisoryAnalysis,
      )
      _uiState.update { state ->
        state.copy(
          botAdvisoryAnalysis = recomputed,
          botSignalDiagnostic = buildDiagnosticFor(state.copy(botAdvisoryAnalysis = recomputed)),
          botStrategyAdvisory = buildBotAdvisoryFor(state.copy(botAdvisoryAnalysis = recomputed)),
        )
      }
    } else {
      refreshBotAdvisoryAnalysisIfNeeded(force = true)
    }
  }

  fun refreshBotAdvisoryAnalysisIfNeeded(force: Boolean = false) {
    val snap = _uiState.value
    val cfg = snap.botState.config
    val targetEx = cfg.targetExchange
    val primaryPair = snap.resolvedBotMonitorPair()

    val matchingMainBundle = latestCandleBundle?.takeIf {
      it.ticker.exchange == targetEx && it.ticker.symbol == primaryPair
    }
    val matchingMain = snap.marketAnalysis?.takeIf {
      it.exchange == targetEx && it.symbol == primaryPair
    }
    if (!force && matchingMain != null) {
      val syncedAdvisory = if (
        matchingMain.selectedMacroTf == BOT_MACRO_TIMEFRAME &&
        matchingMain.selectedChartTf == snap.selectedBotChartTf
      ) {
        if (matchingMainBundle != null) latestBotAdvisoryBundle = matchingMainBundle
        matchingMain
      } else if (matchingMainBundle != null) {
        latestBotAdvisoryBundle = matchingMainBundle
        val feeProfile = snap.settings.feeProfileFor(targetEx, primaryPair)
        repository.botAnalysisFor(
          bundle = matchingMainBundle,
          chartTf = snap.selectedBotChartTf,
          feeProfile = feeProfile,
          previousAudited = matchingMain,
        )
      } else {
        null
      }
      if (syncedAdvisory != null) {
        _uiState.update { state ->
          val synced = state.copy(botAdvisoryAnalysis = syncedAdvisory, isRefreshingBotAdvisory = false)
          synced.copy(
            botSignalDiagnostic = buildDiagnosticFor(synced),
            botStrategyAdvisory = buildBotAdvisoryFor(synced),
          )
        }
        return
      }
    }

    val matchingCached = snap.botAdvisoryAnalysis?.takeIf {
      it.exchange == targetEx && it.symbol == primaryPair && it.selectedChartTf == snap.selectedBotChartTf
    }
    if (!force && matchingCached != null &&
      (System.currentTimeMillis() - matchingCached.updatedAtMillis) < 20_000L
    ) {
      _uiState.update { state ->
        state.copy(
          botSignalDiagnostic = buildDiagnosticFor(state),
          botStrategyAdvisory = buildBotAdvisoryFor(state),
          isRefreshingBotAdvisory = false,
        )
      }
      return
    }

    botAdvisoryJob?.cancel()
    botAdvisoryJob = viewModelScope.launch {
      _uiState.update { it.copy(isRefreshingBotAdvisory = true) }
      val currentSnap = _uiState.value
      val feeProfile = currentSnap.settings.feeProfileFor(targetEx, primaryPair)
      val res = repository.fetchLiveCandlesAndAnalyze(
        exchange = targetEx,
        symbol = primaryPair,
        macroTf = BOT_MACRO_TIMEFRAME,
        chartTf = currentSnap.selectedBotChartTf,
        feeProfile = feeProfile,
      )
      res.onSuccess { (bundle, analysis) ->
        latestBotAdvisoryBundle = bundle
        val key = "${analysis.exchange.id}|${analysis.symbol}"
        livePricesByKey[key] = analysis.price
        liveChange24hByKey[key] = analysis.change24h
        rememberLivePriceFreshness(key, bundle.ticker.fetchedAtMillis)
        if (analysis.technicalBreakdown.atrPct.isFinite() && analysis.technicalBreakdown.atrPct > 0.0) {
          atrPctByKey[key] = analysis.technicalBreakdown.atrPct
        }
        _uiState.update { state ->
          val next = state.copy(
            botAdvisoryAnalysis = analysis,
            isRefreshingBotAdvisory = false,
            livePricesSnapshot = livePricesByKey.toMap(),
            change24hByKey = liveChange24hByKey.toMap(),
            portfolioLastUpdatedMillis = System.currentTimeMillis(),
          )
          next.copy(
            botSignalDiagnostic = buildDiagnosticFor(next),
            botStrategyAdvisory = buildBotAdvisoryFor(next),
          )
        }
      }.onFailure { err ->
        _uiState.update { state ->
          state.copy(
            isRefreshingBotAdvisory = false,
            snackbarMessage = if (force) {
              "Gagal memperbarui analisa pasar bot ($primaryPair): ${err.localizedMessage ?: "Cek koneksi"}"
            } else {
              state.snackbarMessage
            },
          )
        }
      }
    }
  }

  fun saveBotConfig(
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
    maxDailyLossText: String = _uiState.value.botState.config.maxDailyLossPercent.toString(),
    maxConsecutiveLosses: Int = _uiState.value.botState.config.maxConsecutiveLosses,
    lossCooldownMinutes: Int = _uiState.value.botState.config.lossCooldownMinutes,
    trailingPullbackText: String = _uiState.value.botState.config.trailingPullbackPercent.toString(),
    dcaTriggerDropText: String = _uiState.value.botState.config.dcaTriggerDropPct.toString(),
  ) {
    val settings = _uiState.value.settings
    val maxPos = maxOpenPositionsText.toIntOrNull()
    val sl = stopLossText.replace(",", ".").toDoubleOrNull()
    val tp = takeProfitText.replace(",", ".").toDoubleOrNull()
    val maxDailyLoss = maxDailyLossText.replace(",", ".").toDoubleOrNull()
    val trailingPullback = trailingPullbackText.replace(",", ".").toDoubleOrNull()
    val dcaTrigger = dcaTriggerDropText.replace(",", ".").toDoubleOrNull()
    val primaryPair = activePairs.firstOrNull() ?: targetExchange.pairs.first()
    val quote = targetExchange.quoteCurrencyForPair(primaryPair)
    val feeProfile = settings.feeProfileFor(targetExchange, primaryPair)
    val minOrder = CapitalSplitMath.minimumOrderNotional(targetExchange, quote).toDouble()
    val rawCapital = orderCapitalText.replace(",", ".").toDoubleOrNull()
    // Strict BigDecimal HALF_UP clamp: never NaN/negative and never above available quote cash.
    val availableQuoteForCapital = CapitalSourceResolver.availableQuoteBalance(
      isLive = _uiState.value.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      liveStatus = _uiState.value.liveApiStatusByExchange[targetExchange],
      wallets = _uiState.value.botState.wallets,
      quoteCurrency = quote,
    )
    val capital = rawCapital?.takeIf { it.isFinite() && it >= 0.0 }?.let { raw ->
      val bd = BigDecimal.valueOf(raw)
      val upper = BigDecimal.valueOf(availableQuoteForCapital)
        .takeIf { availableQuoteForCapital.isFinite() && availableQuoteForCapital > 0.0 }
      (if (upper != null) bd.min(upper) else bd)
        .setScale(CapitalSplitMath.quoteScale(quote), RoundingMode.HALF_UP)
        .toDouble()
    } ?: rawCapital

    val slValid = holdUntilProfitEnabled ||
      (sl != null && sl.isFinite() && sl in BotRiskEvaluator.MIN_STOP_LOSS_PCT..BotRiskEvaluator.MAX_STOP_LOSS_PCT)
    val dcaValid = !holdUntilProfitEnabled ||
      (dcaTrigger != null && dcaTrigger.isFinite() && dcaTrigger in 0.5..BotRiskEvaluator.MAX_STOP_LOSS_PCT)

    if (capital == null || capital < minOrder || !capital.isFinite() ||
      maxPos == null || maxPos !in 1..7 ||
      !slValid || !dcaValid ||
      tp == null || !tp.isFinite() || tp <= feeProfile.minRequiredTpPct || tp > BotRiskEvaluator.MAX_TAKE_PROFIT_PCT ||
      maxDailyLoss == null || !maxDailyLoss.isFinite() || maxDailyLoss !in 0.0..50.0 ||
      trailingPullback == null || !trailingPullback.isFinite() ||
      trailingPullback !in BotRiskEvaluator.MIN_TRAILING_PULLBACK_PCT..BotRiskEvaluator.MAX_TRAILING_PULLBACK_PCT
    ) {
      val reason = when {
        capital == null || capital < minOrder ->
          "Modal/order minimal ${CurrencyFormatter.formatPrice(minOrder, quote)} pada ${targetExchange.displayName}"
        maxPos == null || maxPos !in 1..7 ->
          "Maksimal Slot Aktif wajib antara 1 – 7 slot"
        !slValid ->
          "Batas Stop-Loss wajib antara ${BotRiskEvaluator.MIN_STOP_LOSS_PCT}% – ${BotRiskEvaluator.MAX_STOP_LOSS_PCT}%"
        !dcaValid ->
          "Batas Trigger Averaging / DCA wajib antara 0.5% – ${BotRiskEvaluator.MAX_STOP_LOSS_PCT}%"
        tp == null || !tp.isFinite() || tp <= feeProfile.minRequiredTpPct ->
          "Target TP harus lebih besar dari ${CurrencyFormatter.formatFeePercent(feeProfile.minRequiredTpPct)}% agar untung bersih"
        tp > BotRiskEvaluator.MAX_TAKE_PROFIT_PCT ->
          "Batas Take-Profit maksimal ${BotRiskEvaluator.MAX_TAKE_PROFIT_PCT}%"
        maxDailyLoss == null || !maxDailyLoss.isFinite() || maxDailyLoss !in 0.0..50.0 ->
          "Batas rugi harian wajib antara 0% (Nonaktif) hingga 50%"
        trailingPullback == null || !trailingPullback.isFinite() ||
          trailingPullback !in BotRiskEvaluator.MIN_TRAILING_PULLBACK_PCT..BotRiskEvaluator.MAX_TRAILING_PULLBACK_PCT ->
          "Toleransi trailing pullback wajib antara ${BotRiskEvaluator.MIN_TRAILING_PULLBACK_PCT}% – ${BotRiskEvaluator.MAX_TRAILING_PULLBACK_PCT}%"
        else -> "Periksa modal, maks slot (1-7), SL/DCA, dan TP (> break-even)"
      }
      _uiState.update { it.copy(snackbarMessage = reason) }
      return
    }

    val safeSlValue = sl?.takeIf { it.isFinite() && it in BotRiskEvaluator.MIN_STOP_LOSS_PCT..BotRiskEvaluator.MAX_STOP_LOSS_PCT }
      ?: _uiState.value.botState.config.stopLossPercent
    val safeDcaValue = dcaTrigger?.takeIf { it.isFinite() && it in 0.5..BotRiskEvaluator.MAX_STOP_LOSS_PCT }
      ?: _uiState.value.botState.config.dcaTriggerDropPct

    val currentCfg = _uiState.value.botState.config
    val sanitizedPairs = activePairs
      .filter { pair ->
        pair.isNotBlank() &&
          pair.substringBefore('/').trim().uppercase(Locale.US) !in QuantIndicatorEngine.STABLECOIN_BASES
      }
      .take(7)
      .toSet()
    val enforcedMaxPos = maxOf(maxPos, sanitizedPairs.size).coerceIn(1, 7)
    val newConfig = BotRiskEvaluator.normalizeAndValidateBotConfig(
      BotConfig(
        targetExchange = targetExchange,
        activePairs = sanitizedPairs,
        strategy = strategy,
        entryTimeframe = entryTimeframe,
        macroGuardrailEnabled = macroGuardrailEnabled,
        orderCapital = capital,
        capitalAllocationPct = capitalAllocationPct.coerceIn(40, 90),
        maxOpenPositions = enforcedMaxPos,
        stopLossPercent = safeSlValue,
        takeProfitPercent = tp,
        trailingStopEnabled = if (holdUntilProfitEnabled) true else trailingStopEnabled,
        holdUntilProfitEnabled = holdUntilProfitEnabled,
        noLossSellEnabled = holdUntilProfitEnabled,
        maxDailyLossPercent = maxDailyLoss,
        maxConsecutiveLosses = maxConsecutiveLosses.coerceIn(0, 10),
        lossCooldownMinutes = lossCooldownMinutes.coerceIn(5, 240),
        trailingPullbackPercent = trailingPullback,
        dcaTriggerDropPct = safeDcaValue,
        autoAltcoinMode = currentCfg.autoAltcoinMode,
        isTop7RadarSynced = currentCfg.isTop7RadarSynced && sanitizedPairs.size == 7,
      ),
    )

    viewModelScope.launch {
      var shouldSyncAnalysis = false
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val needsVerificationReset = currentBot.isRunning &&
          currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
          targetExchange != currentBot.config.targetExchange &&
          !isExchangeVerifiedTradeOnly(targetExchange)

        shouldSyncAnalysis = currentBot.executionMode == BotExecutionMode.PAPER_SIMULATION &&
          _uiState.value.selectedExchange != targetExchange

        val updatedBot = currentBot.copy(
          config = newConfig,
          isRunning = if (needsVerificationReset) false else currentBot.isRunning,
        )
        val execConfig = _uiState.value.executionConfig
        activeTradingRepository(execConfig).saveBotConfig(updatedBot, execConfig)
        _uiState.update {
          val next = it.copy(
            botState = updatedBot,
            snackbarMessage = if (needsVerificationReset) {
              "Pengaturan disimpan. Bot dijeda — verifikasi API ${targetExchange.displayName} terlebih dahulu."
            } else if (newConfig.isProfitOnlyGuardActive) {
              "Pengaturan (${strategy.titleId}) tersimpan • Anti-Cutloss & Trailing Stop ON"
            } else {
              "Pengaturan bot (${strategy.titleId}) berhasil disimpan"
            },
          )
          enrichStateWithRiskAndSlots(
            next.copy(
              botSignalDiagnostic = buildDiagnosticFor(next),
              botStrategyAdvisory = buildBotAdvisoryFor(next),
            ),
          )
        }
      }
      if (shouldSyncAnalysis) {
        selectExchangeAndPair(exchange = targetExchange, pair = primaryPair, syncPaperBot = false)
      } else {
        refreshBotAdvisoryAnalysisIfNeeded(force = false)
      }
    }
  }

  fun toggleNoLossSellMode(enabled: Boolean) {
    viewModelScope.launch {
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val updatedCfg = BotRiskEvaluator.normalizeAndValidateBotConfig(
          currentBot.config.copy(
            noLossSellEnabled = enabled,
            holdUntilProfitEnabled = enabled,
            trailingStopEnabled = if (enabled) true else currentBot.config.trailingStopEnabled,
          ),
        )
        val updatedBot = currentBot.copy(config = updatedCfg)
        val execConfig = _uiState.value.executionConfig
        activeTradingRepository(execConfig).saveBotConfig(updatedBot, execConfig)
        _uiState.update { cur ->
          val next = cur.copy(
            botState = updatedBot,
            snackbarMessage = if (enabled) {
              "Proteksi Profit & Trailing Stop aktif: penjualan rugi dikunci"
            } else {
              "Proteksi Profit dinonaktifkan"
            },
          )
          next.copy(
            botSignalDiagnostic = buildDiagnosticFor(next),
            botStrategyAdvisory = buildBotAdvisoryFor(next),
          )
        }
      }
    }
  }

  private fun mutateBotSelection(
    blockOnRunning: Boolean = true,
    snackbarOverride: String? = null,
    transform: (BotConfig, FullMarketScanSnapshot?) -> Pair<BotConfig, String?>,
  ) {
    viewModelScope.launch {
      var shouldRefreshScan = false
      var targetExForScan: Exchange? = null
      botMutationMutex.withLock {
        val stateBefore = _uiState.value
        val currentBot = stateBefore.botState
        if (blockOnRunning && currentBot.isRunning) {
          _uiState.update {
            it.copy(snackbarMessage = "Hentikan bot terlebih dahulu untuk mengubah konfigurasi modal/pair.")
          }
          return@withLock
        }
        val currentCfg = currentBot.config
        val scan = stateBefore.fullMarketScanByExchange[currentCfg.targetExchange]
        val (nextCfgRaw, customMsg) = transform(currentCfg, scan)
        val normalizedCfg = BotRiskEvaluator.normalizeAndValidateBotConfig(
          nextCfgRaw.copy(
            maxOpenPositions = maxOf(nextCfgRaw.maxOpenPositions, nextCfgRaw.activePairs.size).coerceIn(1, 7),
          ),
        )
        if (normalizedCfg == currentCfg) {
          if (customMsg != null || snackbarOverride != null) {
            _uiState.update { it.copy(snackbarMessage = snackbarOverride ?: customMsg) }
          }
          return@withLock
        }
        val updatedBot = currentBot.copy(config = normalizedCfg)
        val execConfig = stateBefore.executionConfig
        activeTradingRepository(execConfig).saveBotConfig(updatedBot, execConfig)
        shouldRefreshScan = normalizedCfg.autoAltcoinMode &&
          stateBefore.fullMarketScanByExchange[normalizedCfg.targetExchange] == null
        targetExForScan = normalizedCfg.targetExchange
        _uiState.update { cur ->
          val curScan = cur.fullMarketScanByExchange[normalizedCfg.targetExchange]
          val decision = buildOrchestrationWithMultiSlot(
            botState = updatedBot,
            scan = curScan,
            btcRegime = cur.marketAnalysis?.marketRegime,
            liveStatus = cur.liveApiStatusByExchange[normalizedCfg.targetExchange],
          )
          val nextMonitorPair = when {
            normalizedCfg.autoAltcoinMode && !decision.lockedPair.isNullOrBlank() -> decision.lockedPair
            cur.selectedBotMonitorPair != null && cur.selectedBotMonitorPair in normalizedCfg.activePairs -> cur.selectedBotMonitorPair
            normalizedCfg.activePairs.isNotEmpty() -> normalizedCfg.activePairs.first()
            else -> cur.selectedBotMonitorPair
          }
          val next = cur.copy(
            botState = updatedBot,
            orchestratorDecision = decision,
            selectedBotMonitorPair = nextMonitorPair,
            snackbarMessage = snackbarOverride ?: customMsg,
          )
          enrichStateWithRiskAndSlots(
            next.copy(
              botSignalDiagnostic = buildDiagnosticFor(next),
              botStrategyAdvisory = buildBotAdvisoryFor(next),
            ),
          )
        }
      }
      val scanEx = targetExForScan
      if (shouldRefreshScan && scanEx != null) {
        refreshFullMarketAltcoinScreenerNow(scanEx, forceRefresh = true)
      }
    }
  }

  fun setBotSelectionMode(autoRadar: Boolean) {
    mutateBotSelection(blockOnRunning = true) { cfg, scan ->
      val nextCfg = cfg.copy(autoAltcoinMode = autoRadar)
      val msg = if (autoRadar) {
        val topHint = scan?.top7Radar?.firstOrNull()?.symbol ?: "memindai..."
        "Mode Auto-Radar Top 7 aktif (Fokus 1 Slot terbaik: $topHint)"
      } else {
        "Mode Checklist Manual aktif — pilih hingga $MAX_BOT_ACTIVE_PAIRS pair."
      }
      nextCfg to msg
    }
  }

  fun toggleBotActivePair(pair: String) {
    val cleanPair = pair.trim()
    if (cleanPair.isBlank()) return
    val base = cleanPair.substringBefore('/').trim().uppercase(Locale.US)
    if (base in QuantIndicatorEngine.STABLECOIN_BASES) {
      _uiState.update {
        it.copy(snackbarMessage = "Pair stablecoin ($cleanPair) tidak diperdagangkan bot.")
      }
      return
    }
    mutateBotSelection(blockOnRunning = true) { cfg, _ ->
      val maxPairs = MAX_BOT_ACTIVE_PAIRS
      val alreadySelected = cleanPair in cfg.activePairs
      if (alreadySelected) {
        val updated = cfg.activePairs - cleanPair
        cfg.copy(
          autoAltcoinMode = false,
          activePairs = updated,
          isTop7RadarSynced = false,
        ) to "$cleanPair dihapus dari daftar (${updated.size}/$maxPairs pair)"
      } else if (cfg.activePairs.size >= maxPairs) {
        cfg to "Maksimal $maxPairs pair aktif tercapai. Hapus salah satu pair untuk mengganti."
      } else {
        val updated = cfg.activePairs + cleanPair
        cfg.copy(
          autoAltcoinMode = false,
          activePairs = updated,
          maxOpenPositions = maxOf(cfg.maxOpenPositions, updated.size).coerceIn(1, maxPairs),
          isTop7RadarSynced = false,
        ) to "$cleanPair ditambahkan (${updated.size}/$maxPairs pair)"
      }
    }
  }

  fun addBotActivePairs(pairs: List<String>) {
    val validCandidates = pairs.asSequence()
      .map { it.trim() }
      .filter { it.isNotBlank() }
      .filter { pair ->
        val base = pair.substringBefore('/').trim().uppercase(Locale.US)
        base !in QuantIndicatorEngine.STABLECOIN_BASES
      }
      .distinct()
      .toList()
    if (validCandidates.isEmpty()) return
    mutateBotSelection(blockOnRunning = true) { cfg, _ ->
      val maxPairs = MAX_BOT_ACTIVE_PAIRS
      val remaining = (maxPairs - cfg.activePairs.size).coerceAtLeast(0)
      if (remaining == 0) {
        cfg to "Maksimal $maxPairs pair aktif tercapai. Hapus salah satu pair untuk mengganti."
      } else {
        val toAdd = validCandidates.filter { it !in cfg.activePairs }.take(remaining)
        if (toAdd.isEmpty()) {
          cfg to null
        } else {
          val updated = cfg.activePairs + toAdd
          cfg.copy(
            autoAltcoinMode = false,
            activePairs = updated,
            maxOpenPositions = maxOf(cfg.maxOpenPositions, updated.size).coerceIn(1, maxPairs),
            isTop7RadarSynced = false,
          ) to "${toAdd.size} pair ditambahkan (${updated.size}/$maxPairs pair)"
        }
      }
    }
  }

  fun removeBotActivePair(pair: String) {
    val cleanPair = pair.trim()
    if (cleanPair.isBlank()) return
    mutateBotSelection(blockOnRunning = true) { cfg, _ ->
      if (cleanPair !in cfg.activePairs) {
        cfg to null
      } else {
        val updated = cfg.activePairs - cleanPair
        cfg.copy(
          autoAltcoinMode = false,
          activePairs = updated,
          isTop7RadarSynced = false,
        ) to "$cleanPair dihapus (${updated.size} pair tersisa)"
      }
    }
  }

  fun resetBotActivePairs() {
    mutateBotSelection(blockOnRunning = true) { cfg, _ ->
      cfg.copy(
        autoAltcoinMode = false,
        activePairs = emptySet(),
        isTop7RadarSynced = false,
      ) to "Daftar pair dikosongkan. Pilih minimal 1 aset kripto untuk mengaktifkan bot."
    }
  }

  fun autoAllocateBotCapital() {
    autoAllocateBotCapitalWithPct(90)
  }

  fun autoAllocateBotCapitalWithPct(allocationPct: Int) {
    val safePct = allocationPct.coerceIn(40, 90)
    val reservePct = 100 - safePct
    mutateBotSelection(blockOnRunning = true) { cfg, _ ->
      val stateSnap = _uiState.value
      val ex = cfg.targetExchange
      val primaryPair = cfg.activePairs.firstOrNull() ?: ex.pairs.first()
      val quote = ex.quoteCurrencyForPair(primaryPair)
      val isLive = stateSnap.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
      val availableBalance = CapitalSourceResolver.availableQuoteBalance(
        isLive = isLive,
        liveStatus = stateSnap.liveApiStatusByExchange[ex],
        wallets = stateSnap.botState.wallets,
        quoteCurrency = quote,
      )
      if (!cfg.autoAltcoinMode && cfg.activePairs.isEmpty()) {
        return@mutateBotSelection cfg to "Pilih minimal 1 aset kripto terlebih dahulu."
      }
      if (!availableBalance.isFinite() || availableBalance <= 0.0) {
        return@mutateBotSelection cfg to "Saldo $quote masih 0. Isi saldo terlebih dahulu."
      }
      val activeUsedCapital = stateSnap.botState.openPositions
        .filter { it.exchange == ex && it.isLiveOrder == isLive }
        .sumOf { it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0 }
      val slotCount = if (cfg.autoAltcoinMode) {
        1
      } else {
        cfg.activePairs.size.coerceIn(1, CapitalSplitMath.DEFAULT_MAX_SLOTS)
      }
      val plan = buildCapitalPlan(
        freeCash = availableBalance,
        activeUsedCapital = activeUsedCapital,
        allocationPct = safePct,
        activeSlots = slotCount,
        quoteCurrency = quote,
      )
      val perSlotBd = plan.perSlotBudget
      val perSlot = perSlotBd.toDouble()
      val deployableDouble = plan.allocatedEquity.toDouble()
      val minOrderBd = CapitalSplitMath.minimumOrderNotional(ex, quote)
      val minOrder = minOrderBd.toDouble()
      if (!CapitalSplitMath.meetsMinimum(plan.tranche1Capital, minOrderBd)) {
        return@mutateBotSelection cfg to "Alokasi $safePct% (${CurrencyFormatter.formatPrice(deployableDouble, quote)}) dibagi $slotCount slot (${CurrencyFormatter.formatPrice(perSlot, quote)}) · T1 ${CurrencyFormatter.formatPrice(plan.tranche1Capital.toDouble(), quote)} masih di bawah minimal order ${CurrencyFormatter.formatPrice(minOrder, quote)}."
      }
      // Both fields are the canonical source for sizing: the executor reads
      // orderCapital, while the rest of the UI reads capitalAllocationPct.
      cfg.copy(orderCapital = perSlot, capitalAllocationPct = safePct) to
        "Modal/slot dibagi rata ($safePct%) ke ${CurrencyFormatter.formatPrice(perSlot, quote)} ($slotCount slot · cadangan $reservePct%)"
    }
  }

  fun toggleAutoAltcoinMode(enabled: Boolean) {
    setBotSelectionMode(enabled)
  }

  fun pickTop7RadarPairs() {
    val snapshotBefore = _uiState.value
    val targetEx = snapshotBefore.botState.config.targetExchange
    val hasScan = snapshotBefore.fullMarketScanByExchange[targetEx] != null
    mutateBotSelection(blockOnRunning = true) { cfg, scan ->
      val ex = cfg.targetExchange
      val radarPairs = scan?.top7Radar?.map { it.symbol }?.distinct().orEmpty()
      val btcPair = if (ex == Exchange.INDODAX) "BTC/IDR" else "BTC/USDT"
      val ethPair = if (ex == Exchange.INDODAX) "ETH/IDR" else "ETH/USDT"
      val fallbackCatalog = (_uiState.value.availablePairsByExchange[ex] ?: ex.pairs)
        .filter { pair ->
          val base = pair.substringBefore('/').trim().uppercase(Locale.US)
          base !in QuantIndicatorEngine.STABLECOIN_BASES &&
            !pair.equals(btcPair, ignoreCase = true) &&
            !pair.equals(ethPair, ignoreCase = true)
        }
      val selectedTop7 = if (radarPairs.isNotEmpty()) {
        val merged = (listOf(btcPair, ethPair) + radarPairs + fallbackCatalog)
          .filter { pair ->
            pair.substringBefore('/').trim().uppercase(Locale.US) !in QuantIndicatorEngine.STABLECOIN_BASES
          }
          .distinct()
        val mega = merged.filter { it.equals(btcPair, ignoreCase = true) || it.equals(ethPair, ignoreCase = true) }
        val alts = merged.filterNot { it.equals(btcPair, ignoreCase = true) || it.equals(ethPair, ignoreCase = true) }.take(5)
        (mega + alts).take(7).toSet()
      } else {
        (listOf(btcPair, ethPair) + fallbackCatalog.take(5)).distinct().take(7).toSet()
      }
      val nextCfg = cfg.copy(
        autoAltcoinMode = false,
        activePairs = selectedTop7,
        maxOpenPositions = maxOf(cfg.maxOpenPositions, selectedTop7.size).coerceIn(1, 7),
        isTop7RadarSynced = true,
      )
      nextCfg to "Top 7 Radar (BTC, ETH + 5 Altcoin) disinkronkan ke ${nextCfg.maxOpenPositions} slot aktif"
    }
    if (!hasScan && !snapshotBefore.botState.isRunning) {
      refreshFullMarketAltcoinScreenerNow(targetEx, forceRefresh = true)
    }
  }

  /**
   * Ambiguous POST: keep the local position (never delete on uncertainty) and
   * persist an explicit PENDING_RECONCILE marker with the clientOrderId.
   */
  private fun BotState.markPendingReconcile(
    exchange: Exchange,
    pair: String,
    clientOrderId: String,
    side: String,
    markPosition: Boolean,
    sentQuoteAmount: Double,
    sentCoinQty: Double,
    positionId: String? = null,
  ): BotState = markPendingReconcileState(
    state = this,
    exchange = exchange,
    pair = pair,
    clientOrderId = clientOrderId,
    side = side,
    markPosition = markPosition,
    sentQuoteAmount = sentQuoteAmount,
    sentCoinQty = sentCoinQty,
    positionId = positionId,
  )

  /**
   * [K1 + T1] Centralized pre-POST guard for live orders:
   * - If [safetyIntent] is non-null (`NEW_BUY` or `SAFETY_ORDER`), enforces [NewEntrySafetyGate]
   *   (ClockDriftGuard -> DailyDrawdownBreaker -> ApiErrorRateBreaker) before any order POST.
   * - Generates an exchange-compliant `clientOrderId`.
   * - Persists `PendingOrder(status = SUBMITTING)` synchronously to local storage under
   *   [botMutationMutex] (no network I/O held under lock). Returns `null` if locked or save fails.
   */
  private suspend fun prepareAndPersistOrderIntent(
    exchange: Exchange,
    pair: String,
    side: String,
    sentQuoteAmount: Double,
    sentCoinQty: Double,
    positionId: String? = null,
    safetyIntent: NewEntrySafetyGate.Intent? = null,
    pathTag: String,
    refPrice: Double = 0.0,
  ): PendingOrder? {
    if (safetyIntent != null) {
      val riskGate = evaluateNewBuySafety(safetyIntent)
      if (!riskGate.allowed) {
        maybeDispatchLiveGuardForGate(riskGate)
        val guardLog = ExecutionLog(
          id = "log-${System.nanoTime()}",
          timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
          exchange = exchange,
          pair = pair,
          action = "LIVE ${safetyIntent.name} DITAHAN (${riskGate.reasonCode})",
          detailId = riskGate.reasonDetail,
          feeAmount = 0.0,
          taxAmount = 0.0,
          price = refPrice,
          status = LogStatus.SKIPPED,
          isLiveOrder = true,
        )
        botMutationMutex.withLock {
          val latest = _uiState.value.botState
          val updated = latest.copy(executionLogs = (listOf(guardLog) + latest.executionLogs).take(40))
          repository.saveBotState(updated)
          _uiState.update {
            it.copy(
              botState = updated,
              snackbarMessage = "Order $pathTag $pair ditahan: ${riskGate.reasonDetail}",
            )
          }
        }
        return null
      }
    }
    val clientOrderId = if (exchange == Exchange.BINANCE) {
      java.util.UUID.randomUUID().toString()
    } else {
      "qp" + java.util.UUID.randomUUID().toString().replace("-", "")
    }
    val pending = PendingOrder(
      clientOrderId = clientOrderId,
      exchange = exchange,
      pair = pair,
      side = side.uppercase(),
      createdAtMillis = System.currentTimeMillis(),
      sentQuoteAmount = sentQuoteAmount.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
      sentCoinQty = sentCoinQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
      positionId = positionId,
      status = PendingOrderStatus.SUBMITTING,
    )
    val result = botMutationMutex.withLock {
      val latest = _uiState.value.botState
      val persisted = persistOrderIntentBeforePost(
        state = latest,
        pendingOrder = pending,
        save = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
      )
      if (persisted.allowedToPost) {
        _uiState.update { enrichStateWithRiskAndSlots(it.copy(botState = persisted.state)) }
      }
      persisted
    }
    if (!result.allowedToPost) {
      StructuredLogger.log(
        StructuredLogger.Event.ORDER_SUBMIT,
        StructuredLogger.newCorrelationId(),
        mapOf("path" to pathTag, "pair" to pair, "side" to side, "aborted" to "PRE_POST_PERSIST_FAILED"),
      )
      _uiState.update {
        it.copy(snackbarMessage = result.rejectReason ?: "Gagal menyimpan niat order lokal; POST dibatalkan.")
      }
      return null
    }
    return result.pendingOrder
  }

  private fun isExplicitPrePostOrExchangeRejection(err: Exception): Boolean =
    com.example.data.bot.isExplicitPrePostOrExchangeRejection(err)

  private suspend fun clearSubmittingAfterRejection(clientOrderId: String) {
    botMutationMutex.withLock {
      val latest = _uiState.value.botState
      val cleared = clearSubmittingOrder(latest, clientOrderId)
      if (cleared != latest) {
        repository.saveBotState(cleared)
        _uiState.update { enrichStateWithRiskAndSlots(it.copy(botState = cleared)) }
      }
    }
  }

  private suspend fun promoteSubmittingToPendingReconcile(
    exchange: Exchange,
    pair: String,
    clientOrderId: String,
    side: String,
    markPosition: Boolean,
    sentQuoteAmount: Double,
    sentCoinQty: Double,
    positionId: String? = null,
  ) {
    botMutationMutex.withLock {
      val marked = _uiState.value.botState.markPendingReconcile(
        exchange = exchange,
        pair = pair,
        clientOrderId = clientOrderId,
        side = side,
        markPosition = markPosition,
        sentQuoteAmount = sentQuoteAmount,
        sentCoinQty = sentCoinQty,
        positionId = positionId,
      )
      repository.saveBotState(marked)
      _uiState.update { enrichStateWithRiskAndSlots(it.copy(botState = marked)) }
    }
  }

  private fun attachPartialBuyRemainder(
    booked: BotState,
    result: com.example.data.network.LiveOrderExecutionResult,
    exchange: Exchange,
    pair: String,
    positionIdHint: String? = null,
  ): BotState {
    if (!(result.remainingOpenQty.isFinite() && result.remainingOpenQty > 0.0)) return booked
    val positionId = positionIdHint
      ?: booked.openPositions.firstOrNull {
        it.isLiveOrder &&
          it.exchange == exchange &&
          it.pair.equals(pair, ignoreCase = true) &&
          (
            it.clientOrderId == result.clientOrderId ||
              it.sourceOrderId == result.orderId ||
              it.lastSafetyOrderClientOrderId == result.clientOrderId
            )
      }?.id
      ?: return booked
    return PendingOrderReconciler.markPending(
      booked,
      PendingOrderReconciler.remainderPendingAfterPartialBuy(
        clientOrderId = result.clientOrderId.ifBlank { "order-${result.orderId}" },
        exchange = exchange,
        pair = pair,
        remainingQuote = result.remainingOpenQty,
        positionId = positionId,
        adoptedQty = result.executedCoinQty,
        filledQuoteAmount = result.quoteTotal,
        isMaker = result.isMaker,
      ),
    )
  }

  private suspend fun releaseLocalMakerPendingsIfNeeded() {
    val snap = _uiState.value.botState
    val released = PendingOrderReconciler.releaseLocalMakerPendingsWhenGateOff(
      state = snap,
      executionMode = snap.executionMode,
      makerGateEnabled = MakerFirstLiveGate.ENABLED,
    )
    if (released == snap) return
    botMutationMutex.withLock {
      val current = _uiState.value.botState
      val again = PendingOrderReconciler.releaseLocalMakerPendingsWhenGateOff(
        state = current,
        executionMode = current.executionMode,
        makerGateEnabled = MakerFirstLiveGate.ENABLED,
      )
      if (again != current) {
        repository.saveBotState(again)
        _uiState.update { it.copy(botState = again) }
      }
    }
  }

  private fun rememberLivePriceFreshness(key: String, fetchedAtMillis: Long) {
    if (fetchedAtMillis > 0L) {
      livePriceFetchedAtByKey[key] = fetchedAtMillis
    }
  }

  private fun referenceTimestampMsFor(exchange: Exchange, pair: String): Long =
    LivePriceFreshness.timestampMs(livePriceFetchedAtByKey, exchange.id, pair)

  /**
   * Fresh free-coin clamp for every live SELL path. Balance I/O stays outside
   * [botMutationMutex] and [_uiState.update].
   */
  private suspend fun resolveFreshSafeLiveSellQty(
    credentials: ExchangeApiCredentials,
    position: OpenPosition,
    referencePrice: Double,
  ): SafeSellQuantity {
    val quote = position.exchange.quoteCurrencyForPair(position.pair)
    val status = runCatching {
      repository.liveSpotTradingClient.verifyAndFetchBalance(
        credentials = credentials,
        confirmedNoWithdrawScope = true,
        quoteCurrency = quote,
      )
    }.getOrNull()
    if (status != null) {
      apiErrorRateBreaker.recordPrivateSuccess()
      _uiState.update {
        it.copy(liveApiStatusByExchange = it.liveApiStatusByExchange + (position.exchange to status))
      }
    } else {
      apiErrorRateBreaker.recordPrivateFailure()
    }
    val baseAsset = position.pair.substringBefore('/')
    val freeBase = status?.spotHoldings
      ?.firstOrNull { it.asset.equals(baseAsset, ignoreCase = true) }
      ?.freeQty ?: 0.0
    val price = referencePrice.takeIf { it.isFinite() && it > 0.0 }
      ?: position.currentPrice.coerceAtLeast(1e-9)
    val minSellQty = CapitalAmmoGuard.minimumOrderFor(position.exchange, quote) / price
    return ExitFailurePolicy.resolveSafeSellQty(
      acquiredCoinQty = position.acquiredCoinQty,
      freeBaseQty = freeBase,
      minQty = minSellQty,
    )
  }

  private suspend fun liveSellDustRules(exchange: Exchange, pair: String): Pair<Double, Double> {
    val rules = runCatching {
      repository.liveSpotTradingClient.quantizationRules(exchange, pair)
    }.getOrNull()
    return (rules?.stepSize ?: 0.0) to (rules?.minNotional ?: 0.0)
  }

  fun onAppForegrounded() {
    viewModelScope.launch {
      val bot = _uiState.value.botState
      if (bot.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) return@launch
      refreshLiveSpotHoldings(showFeedback = false)
      reconcilePendingOrdersInternal(force = true)
      syncExternalTradeHistoryInternal()
    }
  }

  fun reconcilePendingOrdersNow() {
    viewModelScope.launch {
      val bot = _uiState.value.botState
      if (bot.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
        _uiState.update { it.copy(snackbarMessage = "Rekonsiliasi pending hanya untuk mode Live Spot.") }
        return@launch
      }
      _uiState.update { it.copy(snackbarMessage = "Rekonsiliasi order pending ke bursa...") }
      reconcilePendingOrdersInternal(force = true)
      syncExternalTradeHistoryInternal()
      val remaining = _uiState.value.botState.pendingOrders.count { it.isActive }
      _uiState.update {
        it.copy(
          snackbarMessage = if (remaining == 0) {
            "Rekonsiliasi pending selesai; tidak ada order aktif."
          } else {
            "Rekonsiliasi pending selesai; $remaining order masih aktif/UNCERTAIN."
          },
        )
      }
    }
  }

  fun manuallyResolvePendingOrder(
    clientOrderId: String,
    reason: String,
  ) {
    viewModelScope.launch {
      var resolved = false
      botMutationMutex.withLock {
        val current = _uiState.value.botState
        val updated = PendingOrderReconciler.resolvePendingManually(
          state = current,
          clientOrderId = clientOrderId,
          reason = reason,
        )
        if (updated != current) {
          repository.saveBotState(updated)
          resolved = true
          _uiState.update {
            enrichStateWithRiskAndSlots(
              it.copy(
                botState = updated,
                snackbarMessage = "Order pending $clientOrderId diselesaikan manual & dicatat ke audit log.",
              ),
            )
          }
        }
      }
      if (resolved) {
        syncForegroundServiceForCurrentBot()
      }
    }
  }

  /**
   * Read-only reconcile of every active PendingOrder. Never sends a new order.
   * Network I/O stays outside [botMutationMutex] and [_uiState.update].
   */
  private suspend fun reconcilePendingOrdersInternal(force: Boolean = false) {
    if (!pendingReconcileMutex.tryLock()) return
    try {
      val nowMs = System.currentTimeMillis()
      if (!force && (nowMs - lastPendingReconcileMillis) < 20_000L) return
      val snap = _uiState.value
      if (snap.botState.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) return
      releaseLocalMakerPendingsIfNeeded()
      // [K1] Reconcile SUBMITTING orders first before anything else unlocks new entries.
      val pendingOrders = _uiState.value.botState.pendingOrders
        .filter { it.isActive }
        .sortedBy { if (it.status == PendingOrderStatus.SUBMITTING) 0 else 1 }
      if (pendingOrders.isEmpty()) {
        lastPendingReconcileMillis = nowMs
        return
      }
      lastPendingReconcileMillis = nowMs
      for (pending in pendingOrders) {
        val creds = credentialStore.getCredentials(pending.exchange) ?: continue
        if (!isExchangeVerifiedTradeOnly(pending.exchange)) continue
        val fee = snap.settings.feeProfileFor(pending.exchange, pending.pair)
        val isBuy = pending.side.equals("BUY", ignoreCase = true)
        val cachedRef = livePricesByKey["${pending.exchange.id}|${pending.pair}"]
        // Never substitute 1.0. Invalid cache is passed as 0.0 so parsers fail-closed
        // only when fill fields themselves are incomplete.
        val refPrice = cachedRef?.takeIf { LiveRefPricePolicy.isValid(it) } ?: 0.0
        StructuredLogger.log(
          StructuredLogger.Event.ORDER_RECONCILE,
          StructuredLogger.newCorrelationId(),
          mapOf("pair" to pending.pair, "side" to pending.side, "clientOrderId" to pending.clientOrderId),
        )
        val result = try {
          val reconciled = repository.liveSpotTradingClient.reconcileOrderByClientId(
            credentials = creds,
            pair = pending.pair,
            side = pending.side,
            clientOrderId = pending.clientOrderId,
            quoteOrCoinQty = if (isBuy) pending.sentQuoteAmount else pending.sentCoinQty,
            referencePrice = refPrice,
            feePct = if (isBuy) fee.buyFeePct else fee.sellFeePct,
            taxPct = if (isBuy) fee.buyTaxPct else fee.sellTaxPct,
            executionMode = snap.botState.executionMode,
            createdAtMillis = pending.createdAtMillis,
          )
          if (reconciled.outcome == OrderReconcileOutcome.UNCERTAIN && reconciled.countsAsPrivateApiError) {
            apiErrorRateBreaker.recordPrivateFailure()
          } else {
            apiErrorRateBreaker.recordPrivateSuccess()
          }
          reconciled
        } catch (e: CancellationException) {
          throw e
        } catch (err: Exception) {
          apiErrorRateBreaker.recordPrivateFailure()
          OrderReconcileResult(
            outcome = OrderReconcileOutcome.UNCERTAIN,
            message = err.localizedMessage ?: "Rekonsiliasi order gagal.",
          )
        }
        val checkNowMs = System.currentTimeMillis()
        // [T2] Confirm absence via read-only trade history ONLY after grace period + consecutive NOT_FOUNDs.
        val shouldConfirmHistoryAbsent = result.outcome == OrderReconcileOutcome.NOT_FOUND &&
          (checkNowMs - pending.createdAtMillis).coerceAtLeast(0L) >= PendingOrderReconciler.NOT_FOUND_GRACE_PERIOD_MS &&
          (pending.notFoundConfirmations + 1) >= PendingOrderReconciler.REQUIRED_CONSECUTIVE_NOT_FOUND
        val historyConfirmedAbsent = if (shouldConfirmHistoryAbsent) {
          val historyFetch = runCatching {
            repository.liveSpotTradingClient.fetchSpotTradeHistory(
              credentials = creds,
              pair = pending.pair,
              startTimeMs = (pending.createdAtMillis - 60_000L).coerceAtLeast(0L),
              executionMode = snap.botState.executionMode,
            )
          }.getOrNull()
          val matchedTrade = historyFetch?.parse?.trades?.any { trade ->
            PendingOrderReconciler.matchesTradeHistoryForNotFoundCheck(
              pending = pending,
              trade = trade,
              exchangeOrderId = result.execution?.orderId.orEmpty(),
            )
          } ?: true
          historyFetch?.isUsable == true && !matchedTrade
        } else {
          false
        }
        botMutationMutex.withLock {
          val current = _uiState.value.botState
          val updated = PendingOrderReconciler.applyResult(
            state = current,
            clientOrderId = pending.clientOrderId,
            result = result,
            engine = repository.paperBotEngine,
            settings = _uiState.value.settings,
            nowMillis = checkNowMs,
            historyConfirmedAbsent = historyConfirmedAbsent,
          )
          if (updated != current) {
            repository.saveBotState(updated)
            _uiState.update { enrichStateWithRiskAndSlots(it.copy(botState = updated)) }
          }
        }
      }
    } finally {
      pendingReconcileMutex.unlock()
    }
  }

  /**
   * Phase 1 read-only external trade detection. Network I/O stays outside
   * [botMutationMutex] and [_uiState.update]. Never mutates positions.
   */
  private suspend fun syncExternalTradeHistoryInternal() {
    if (!externalTradeHistoryMutex.tryLock()) return
    try {
      val snap = _uiState.value
      if (snap.botState.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) return
      val exchange = snap.botState.config.targetExchange
      if (!isExchangeVerifiedTradeOnly(exchange)) return
      val creds = credentialStore.getCredentials(exchange) ?: return
      val pairs = (
        snap.botState.config.activePairs +
          snap.botState.openPositions.filter { it.exchange == exchange }.map { it.pair } +
          snap.botState.detectedExternalTrades.filter { it.exchange == exchange }.map { it.pair }
        ).map { ExternalTradeHistorySync.toCanonicalPair(it, exchange) }
        .filter { it.contains("/") }
        .distinct()
      if (pairs.isEmpty()) return

      val fetchResults = pairs.map { pair ->
        val key = ExternalTradeHistorySync.storageKey(exchange, pair)
        val startMs = snap.botState.lastSyncedTradeTimeMsByKey[key] ?: 0L
        val correlationId = StructuredLogger.newCorrelationId()
        val fetched = try {
          repository.liveSpotTradingClient.fetchSpotTradeHistory(
            credentials = creds,
            pair = pair,
            startTimeMs = startMs,
            executionMode = snap.botState.executionMode,
          )
        } catch (e: CancellationException) {
          throw e
        } catch (err: Exception) {
          StructuredLogger.log(
            StructuredLogger.Event.TRADE_HISTORY_SYNC,
            correlationId,
            mapOf(
              "exchange" to exchange.id,
              "pair" to pair,
              "ok" to false,
              "reason" to (err.message ?: err::class.java.simpleName),
            ),
          )
          com.example.data.bot.ExternalTradeHistoryFetchResult(
            exchange = exchange,
            pair = pair,
            success = false,
            errorMessage = err.message ?: "fetch gagal",
          )
        }
        if (!fetched.isUsable) {
          StructuredLogger.log(
            StructuredLogger.Event.TRADE_HISTORY_SYNC,
            correlationId,
            mapOf(
              "exchange" to exchange.id,
              "pair" to pair,
              "ok" to false,
              "reason" to fetched.errorMessage.ifBlank { fetched.parse.errorMessage },
            ),
          )
        } else {
          StructuredLogger.log(
            StructuredLogger.Event.TRADE_HISTORY_SYNC,
            correlationId,
            mapOf(
              "exchange" to exchange.id,
              "pair" to pair,
              "ok" to true,
              "count" to fetched.parse.trades.size,
            ),
          )
        }
        fetched
      }

      botMutationMutex.withLock {
        val latest = _uiState.value.botState
        var next = latest
        fetchResults.forEach { fetched ->
          next = ExternalTradeHistorySync.applyPairSyncResult(
            state = next,
            exchange = fetched.exchange,
            pair = fetched.pair,
            fetch = fetched,
          )
        }
        if (next != latest) {
          repository.saveBotState(next)
        }
        _uiState.update { state ->
          state.copy(
            botState = next,
            detectedExternalTrades = next.detectedExternalTrades,
          )
        }
      }
    } finally {
      externalTradeHistoryMutex.unlock()
    }
  }

  /**
   * Fase 2 one-click adoption of a detected external trade. All position math
   * runs in the pure [ExternalTradeHistorySync.adoptExternalTrade] under
   * [botMutationMutex] against the latest bot state; persistence happens
   * outside the UI-state update lambda and outside the live-order mutex.
   * Invalid or already-adopted trades are a fail-closed no-op: the trade
   * stays detected and POSITION_MISMATCH / RECONCILE_REQUIRED are kept.
   */
  fun adoptExternalTrade(trade: ExternalTradeRecord) {
    viewModelScope.launch {
      val correlationId = StructuredLogger.newCorrelationId()
      var adoptedState: BotState? = null
      botMutationMutex.withLock {
        val latest = _uiState.value.botState
        val next = ExternalTradeHistorySync.adoptExternalTrade(latest, trade)
        if (next != latest) {
          repository.saveBotState(next)
          adoptedState = next
        }
      }
      StructuredLogger.log(
        StructuredLogger.Event.TRADE_HISTORY_SYNC,
        correlationId,
        mapOf(
          "action" to "adopt_external_trade",
          "exchange" to trade.exchange.id,
          "pair" to trade.pair,
          "side" to trade.side,
          "ok" to (adoptedState != null),
        ),
      )
      val result = adoptedState
      if (result != null) {
        _uiState.update { state ->
          state.copy(
            botState = result,
            detectedExternalTrades = result.detectedExternalTrades,
            snackbarMessage = "Trade eksternal ${trade.pair} diadopsi ke posisi bot.",
          )
        }
      } else {
        _uiState.update { state ->
          state.copy(
            snackbarMessage = "Adopsi dibatalkan: trade sudah diproses atau tidak valid; posisi tidak diubah.",
          )
        }
      }
    }
  }

  /**
   * Fase 2 ignore: consume the trade id (rolling cap 500/pair), drop the
   * detection, advance the watermark. Active positions are never touched.
   * Same locking/persistence discipline as [adoptExternalTrade].
   */
  fun ignoreExternalTrade(trade: ExternalTradeRecord) {
    viewModelScope.launch {
      val correlationId = StructuredLogger.newCorrelationId()
      var ignoredState: BotState? = null
      botMutationMutex.withLock {
        val latest = _uiState.value.botState
        val next = ExternalTradeHistorySync.applyIgnoreExternalTrade(latest, trade)
        if (next != latest) {
          repository.saveBotState(next)
          ignoredState = next
        }
      }
      StructuredLogger.log(
        StructuredLogger.Event.TRADE_HISTORY_SYNC,
        correlationId,
        mapOf(
          "action" to "ignore_external_trade",
          "exchange" to trade.exchange.id,
          "pair" to trade.pair,
          "side" to trade.side,
          "ok" to (ignoredState != null),
        ),
      )
      val result = ignoredState
      if (result != null) {
        _uiState.update { state ->
          state.copy(
            botState = result,
            detectedExternalTrades = result.detectedExternalTrades,
            snackbarMessage = "Trade eksternal ${trade.pair} diabaikan.",
          )
        }
      } else {
        _uiState.update { state ->
          state.copy(
            snackbarMessage = "Abaikan dibatalkan: trade tidak valid atau sudah diproses.",
          )
        }
      }
    }
  }

  /** Live entry size: SSOT per-slot plan, capped by the radar slot plan, then T1 = 20%. */
  private fun resolveLiveEntryCapital(
    cfg: BotConfig,
    slotPlan: SlotAllocationPlan?,
    botState: BotState,
    freeCash: Double,
    quote: String,
  ): Double {
    val activeUsed = botState.openPositions
      .filter { it.isLiveOrder && it.exchange == cfg.targetExchange }
      .sumOf { it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0 }
    val activeSlots = if (cfg.autoAltcoinMode) 1 else cfg.activePairs.size.coerceIn(1, CapitalSplitMath.DEFAULT_MAX_SLOTS)
    val plan = buildCapitalPlan(
      freeCash = freeCash,
      activeUsedCapital = activeUsed,
      allocationPct = cfg.capitalAllocationPct,
      activeSlots = activeSlots,
      quoteCurrency = quote,
    )
    val slotBudget = slotPlan?.allocationPerSlotQuote
      ?.takeIf { it.isFinite() && it > 0.0 }
      ?.let { minOf(plan.perSlotBudget.toDouble(), it) }
      ?: plan.perSlotBudget.toDouble()
    // live_spot is Spot: always T1 = 20%, regardless of the profit-guard flag.
    return CapitalSplitMath.trancheCapital(BigDecimal.valueOf(slotBudget), 20).toDouble()
  }

  /**
   * One live Spot Safety Order (SO2-4) per cycle. Fail-closed: pending/corrupt
   * orders, cooldown, drawdown, bearish gate, cash and slot cap all must pass.
   * The position is merged ONLY after the exchange proves a fill.
   */
  private suspend fun executeLiveSafetyOrderIfEligible(positionId: String): Boolean {
    val snap = _uiState.value
    val cfg = snap.botState.config
    val pos = snap.botState.openPositions.firstOrNull { it.id == positionId && it.isLiveOrder }
      ?: return false
    if (pos.activeTranches >= pos.maxTranches) return false
    val quote = pos.exchange.quoteCurrencyForPair(pos.pair)
    val liveStatus = snap.liveApiStatusByExchange[pos.exchange]
    val freeCash = CapitalSourceResolver.availableQuoteBalance(
      isLive = true,
      liveStatus = liveStatus,
      wallets = snap.botState.wallets,
      quoteCurrency = quote,
    )
    val plan = repository.paperBotEngine.resolveCapitalPlan(cfg, snap.botState, freeCash, quote, isLive = true)
    val nextAmount = plan.slotState(pos.activeTranches).remainingEntryAmounts
      .firstOrNull()?.toDouble() ?: return false
    val bundle = latestBotAdvisoryBundle?.takeIf {
      it.ticker.exchange == pos.exchange && it.ticker.symbol.equals(pos.pair, ignoreCase = true)
    } ?: return false
    val candidateAnalysis = snap.botAdvisoryAnalysis?.takeIf {
      it.exchange == pos.exchange && it.symbol.equals(pos.pair, ignoreCase = true)
    } ?: snap.marketAnalysis?.takeIf {
      it.exchange == pos.exchange && it.symbol.equals(pos.pair, ignoreCase = true)
    } ?: return false
    val feeProfileForSo = snap.settings.feeProfileFor(pos.exchange, pos.pair)
    val analysis = ensureBotMacroAnalysis(
      candidate = candidateAnalysis,
      bundle = bundle,
      feeProfile = feeProfileForSo,
    ) ?: return false
    val resolvedEntry = BearishEntryGate.resolveEntryCandlesWithTimeframe(cfg.entryTimeframe, bundle.shortTermCandles)
    val nowSoSec = System.currentTimeMillis() / 1000L
    val gate = BearishEntryGate.evaluate(
      analysis = analysis,
      evalCandles = resolvedEntry.candles,
      shortTermCandles = bundle.shortTermCandles,
      config = cfg,
      settings = snap.settings,
      indicatorEngine = repository.indicatorEngine,
      pairAllowedByOrchestrator = repository.adaptiveOrchestrator.isPairAllowedToBypassBtcBearishLock(
        cfg,
        pos.pair,
        snap.fullMarketScanByExchange[cfg.targetExchange],
      ),
      resolvedTimeframe = resolvedEntry.timeframe,
      nowSec = nowSoSec,
    )
    val rawSoEval = repository.paperBotEngine.liquidityEngine.evaluateClosedCandleMicrostructure(
      exchange = pos.exchange,
      pair = pos.pair,
      candles = resolvedEntry.candles,
      includesLiveFormingCandle = true,
      timeframeDurationSec = resolvedEntry.timeframe.durationSec,
      nowSec = nowSoSec,
    )
    if (rawSoEval.isBullTrapDetected) return false
    val cooldownMs = maxOf(
      15L * 60_000L,
      com.example.data.bot.parseTimeframeDurationMs(cfg.entryTimeframe.key) ?: 0L,
    )
    val requiredDd = BearishDecisionGuard.dynamicSafetyOrderDistancePct(
      cfg.dcaTriggerDropPct,
      analysis.technicalBreakdown.atrPct,
      atrMultiplier = 1.5,
    ).coerceIn(0.5, 25.0)
    val decision = LiveSafetyOrderPolicy.evaluate(
      LiveSafetyOrderInput(
        hasActivePendingOrder = snap.botState.hasActivePendingOrder(pos.exchange, pos.pair),
        pendingOrdersCorrupt = snap.botState.pendingOrdersCorrupt,
        activeTranches = pos.activeTranches,
        maxTranches = pos.maxTranches,
        lastSafetyOrderAtMillis = pos.lastSafetyOrderAtMillis,
        nowMillis = System.currentTimeMillis(),
        cooldownMs = cooldownMs,
        lastEntryPrice = pos.lastEntryPrice,
        currentPrice = analysis.price,
        requiredDrawdownPct = requiredDd,
        bearishGateAllows = !gate.isBlocked,
        freeCash = freeCash,
        nextSoCapital = nextAmount,
        usedCapital = pos.capitalAllocated,
        perSlotBudget = plan.perSlotBudget.toDouble(),
      ),
    )
    if (!decision.allowed) return false
    // [T1] Safety Order (SO2-SO4) MUST pass risk breakers before any maker or market order.
    val soRiskGate = evaluateNewBuySafety(NewEntrySafetyGate.Intent.SAFETY_ORDER)
    if (!soRiskGate.allowed) {
      maybeDispatchLiveGuardForGate(soRiskGate)
      val soGuardLog = ExecutionLog(
        id = "log-${System.nanoTime()}",
        timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
        exchange = pos.exchange,
        pair = pos.pair,
        action = "LIVE SO DITAHAN (${soRiskGate.reasonCode})",
        detailId = soRiskGate.reasonDetail,
        feeAmount = 0.0,
        taxAmount = 0.0,
        price = analysis.price,
        status = LogStatus.SKIPPED,
        isLiveOrder = true,
      )
      botMutationMutex.withLock {
        val latest = _uiState.value.botState
        val updated = latest.copy(executionLogs = (listOf(soGuardLog) + latest.executionLogs).take(40))
        repository.saveBotState(updated)
        _uiState.update { it.copy(botState = updated, snackbarMessage = "SO ${pos.pair} ditahan: ${soRiskGate.reasonDetail}") }
      }
      return false
    }
    val creds = credentialStore.getCredentials(pos.exchange) ?: return false
    if (!isExchangeVerifiedTradeOnly(pos.exchange)) return false
    val fee = snap.settings.feeProfileFor(pos.exchange, pos.pair)
    val bidAsk = bestBidAskByKey["${pos.exchange.id}|${pos.pair}"]
    val soRefPrice = bidAsk?.first?.takeIf { it.isFinite() && it > 0.0 } ?: analysis.price
    val (soResistanceTf, soResistanceCandles) = resolveClosedResistanceInput(bundle.shortTermCandles)
    val makerSo = makerLimitOrMarket(
      credentials = creds,
      persist = { candidate -> botMutationMutex.withLock { runCatching { repository.saveBotState(candidate) }.isSuccess } },
      state = _uiState.value.botState,
      exchange = pos.exchange,
      pair = pos.pair,
      side = MakerOrderSide.BUY,
      coinQty = nextAmount / soRefPrice.coerceAtLeast(1e-9),
      bestBid = bidAsk?.first ?: 0.0,
      bestAsk = bidAsk?.second ?: 0.0,
      minProfitableExit = pos.minProfitableExitPrice,
      passesNetFloor = repository.paperBotEngine.passesDynamicNetProfitFloor(
        entryPrice = soRefPrice,
        takeProfitPct = snap.botState.config.takeProfitPercent,
        feeProfile = fee,
        resistanceCandles = soResistanceCandles,
        timeframeDurationSec = soResistanceTf.durationSec,
        nowSec = nowSoSec,
      ),
      feePct = fee.buyFeePct,
      taxPct = fee.buyTaxPct,
    )
    if (makerSo !is MakerLimitExecution.UseMarket) {
      if (makerSo is MakerLimitExecution.Submitted) {
        _uiState.update {
          it.copy(
            botState = makerSo.state,
            snackbarMessage = "Maker limit SO ${pos.pair} menunggu fill (#${makerSo.placement.orderId}).",
          )
        }
        return true
      }
      val blocked = makerSo as MakerLimitExecution.Blocked
      _uiState.update {
        it.copy(snackbarMessage = "Maker limit SO ${pos.pair} tidak dikirim. ${blocked.userMessage}")
      }
      return false
    }
    if (!LiveRefPricePolicy.isValid(analysis.price)) {
      _uiState.update { it.copy(snackbarMessage = LiveRefPricePolicy.REJECT_MESSAGE) }
      return false
    }
    val intent = prepareAndPersistOrderIntent(
      exchange = pos.exchange,
      pair = pos.pair,
      side = "BUY",
      sentQuoteAmount = nextAmount,
      sentCoinQty = 0.0,
      positionId = pos.id,
      safetyIntent = NewEntrySafetyGate.Intent.SAFETY_ORDER,
      pathTag = "LIVE_SO_BUY",
      refPrice = analysis.price,
    ) ?: return false
    val clientOrderId = intent.clientOrderId
    return try {
      val result = repository.liveSpotTradingClient.placeSpotBuy(
        credentials = creds,
        pair = pos.pair,
        quoteAmount = nextAmount,
        referencePrice = analysis.price,
        feePct = fee.buyFeePct,
        taxPct = fee.buyTaxPct,
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
        referenceTimestampMs = referenceTimestampMsFor(pos.exchange, pos.pair),
        bestBidPrice = bidAsk?.first ?: 0.0,
        bestAskPrice = bidAsk?.second ?: 0.0,
        clientOrderIdOverride = clientOrderId,
      )
      apiErrorRateBreaker.recordPrivateSuccess()
      botMutationMutex.withLock {
        val currentBeforeBook = _uiState.value.botState
        val merged = repository.paperBotEngine.recordLiveSafetyOrderFill(
          currentState = currentBeforeBook,
          positionId = pos.id,
          result = result,
          allocationPct = CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT[pos.activeTranches],
          settings = snap.settings,
        )
        val mergedCleared = clearSubmittingOrder(merged, clientOrderId)
        val mergedWithRemainder = attachPartialBuyRemainder(
          booked = mergedCleared,
          result = result,
          exchange = pos.exchange,
          pair = pos.pair,
          positionIdHint = pos.id,
        )
        val persist = persistLiveOrderState(
          state = mergedWithRemainder,
          pendingOrder = PendingOrder(
            clientOrderId = result.clientOrderId.ifBlank { clientOrderId },
            exchange = pos.exchange,
            pair = pos.pair,
            side = "BUY",
            createdAtMillis = System.currentTimeMillis(),
            sentQuoteAmount = nextAmount,
            positionId = pos.id,
            alreadyBooked = true,
          ),
          save = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
        )
        _uiState.update {
          it.copy(
            botState = persist.state,
            snackbarMessage = if (persist.saved) {
              "Safety Order ${pos.pair} T${pos.activeTranches + 1}/${pos.maxTranches} tercatat."
            } else {
              "SO ${pos.pair} sukses di bursa tetapi state gagal disimpan; rekonsiliasi diperlukan."
            },
          )
        }
      }
      true
    } catch (e: CancellationException) {
      throw e
    } catch (amb: AmbiguousOrderException) {
      apiErrorRateBreaker.recordPrivateFailure()
      botMutationMutex.withLock {
        val base = if (amb.clientOrderId != clientOrderId) {
          clearSubmittingOrder(_uiState.value.botState, clientOrderId)
        } else {
          _uiState.value.botState
        }
        val marked = base.markPendingReconcile(
          exchange = pos.exchange,
          pair = pos.pair,
          clientOrderId = amb.clientOrderId.ifBlank { clientOrderId },
          side = "BUY",
          markPosition = false,
          sentQuoteAmount = nextAmount,
          sentCoinQty = 0.0,
          positionId = pos.id,
        )
        repository.saveBotState(marked)
        _uiState.update {
          it.copy(
            botState = marked,
            snackbarMessage = "SO ${pos.pair} ambigu · PENDING_RECONCILE; tranche tidak dinaikkan.",
          )
        }
      }
      false
    } catch (err: Exception) {
      apiErrorRateBreaker.recordPrivateFailure()
      if (isExplicitPrePostOrExchangeRejection(err)) {
        clearSubmittingAfterRejection(clientOrderId)
      } else {
        promoteSubmittingToPendingReconcile(
          exchange = pos.exchange,
          pair = pos.pair,
          clientOrderId = clientOrderId,
          side = "BUY",
          markPosition = false,
          sentQuoteAmount = nextAmount,
          sentCoinQty = 0.0,
          positionId = pos.id,
        )
      }
      botMutationMutex.withLock {
        val latest = _uiState.value.botState
        val log = ExecutionLog(
          id = "log-${System.nanoTime()}",
          timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
          exchange = pos.exchange,
          pair = pos.pair,
          action = "LIVE SO BUY GAGAL",
          detailId = err.localizedMessage ?: err::class.java.simpleName,
          feeAmount = 0.0,
          taxAmount = 0.0,
          price = analysis.price,
          status = LogStatus.WARNING,
          isLiveOrder = true,
        )
        val updated = latest.copy(errorLogs = (listOf(log) + latest.errorLogs).take(200))
        repository.saveBotState(updated)
        _uiState.update { it.copy(botState = updated, snackbarMessage = "Safety Order ${pos.pair} gagal: ${log.detailId}") }
      }
      false
    }
  }

  fun triggerManualPaperBuyOnLivePrice() {
    val initialSnapshot = _uiState.value
    val cfgSnapshot = initialSnapshot.botState.config
    val pairToBuy = BotEntryGuard.resolveManualBuyPair(
      selectedExchange = initialSnapshot.selectedExchange,
      selectedPair = initialSnapshot.selectedPair,
      config = cfgSnapshot,
    )

    viewModelScope.launch {
      val entrySnapshot = _uiState.value.botState
      val isLiveBuy = entrySnapshot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
      BotEntryGuard.manualBuyBlockReason(
        botState = entrySnapshot,
        exchange = cfgSnapshot.targetExchange,
        pair = pairToBuy,
        isLive = isLiveBuy,
      )?.let { reason ->
        _uiState.update { it.copy(snackbarMessage = reason) }
        return@launch
      }
      refreshDrawdownFromCurrentEquity()
      persistSafetyStateIfChanged()
      val safety = evaluateNewBuySafety()
      if (!safety.allowed) {
        StructuredLogger.log(
          StructuredLogger.Event.ENTRY_BLOCKED,
          StructuredLogger.newCorrelationId(),
          mapOf("path" to "MANUAL_BUY", "pair" to pairToBuy, "reason" to safety.reasonCode, "detail" to safety.reasonDetail),
        )
        maybeDispatchLiveGuardForGate(safety)
        _uiState.update { it.copy(snackbarMessage = safety.blockReasonForUi ?: safety.reasonDetail) }
        return@launch
      }
      val manualSnap = _uiState.value
      val manualAnalysis = manualSnap.botAdvisoryAnalysis?.takeIf {
        it.exchange == cfgSnapshot.targetExchange && it.symbol.equals(pairToBuy, ignoreCase = true)
      } ?: manualSnap.marketAnalysis?.takeIf {
        it.exchange == cfgSnapshot.targetExchange && it.symbol.equals(pairToBuy, ignoreCase = true)
      }
      newBuyBlockedByInvalidMacroOrData(manualAnalysis)?.let { reason ->
        StructuredLogger.log(
          StructuredLogger.Event.ENTRY_BLOCKED,
          StructuredLogger.newCorrelationId(),
          mapOf("path" to "MANUAL_BUY", "pair" to pairToBuy, "reason" to "MACRO_D1_OR_DATA_INVALID", "detail" to reason),
        )
        _uiState.update { it.copy(snackbarMessage = reason) }
        return@launch
      }
      val cachedPrice = livePricesByKey["${cfgSnapshot.targetExchange.id}|$pairToBuy"]
      val livePrice = cachedPrice ?: repository.fetchLiveTicker(cfgSnapshot.targetExchange, pairToBuy).getOrNull()?.also { t ->
        val k = "${cfgSnapshot.targetExchange.id}|$pairToBuy"
        livePricesByKey[k] = t.lastPrice
        liveChange24hByKey[k] = t.change24hPct
        rememberLivePriceFreshness(k, t.fetchedAtMillis)
      }?.lastPrice

      if (livePrice == null || livePrice <= 0.0) {
        _uiState.update { it.copy(snackbarMessage = "Gagal mengambil harga live $pairToBuy dari ${cfgSnapshot.targetExchange.displayName}") }
        return@launch
      }

      val matchingManualBundle = latestBotAdvisoryBundle?.takeIf {
        it.ticker.exchange == cfgSnapshot.targetExchange && it.ticker.symbol.equals(pairToBuy, ignoreCase = true)
      } ?: latestCandleBundle?.takeIf {
        it.ticker.exchange == cfgSnapshot.targetExchange && it.ticker.symbol.equals(pairToBuy, ignoreCase = true)
      }
      val (manualResTf, manualResCandles) = if (matchingManualBundle != null) {
        resolveClosedResistanceInput(matchingManualBundle.shortTermCandles)
      } else {
        ShortTimeframe.M60 to repository.fetchHistoricalCandlesForBacktest(
          exchange = cfgSnapshot.targetExchange,
          symbol = pairToBuy,
          timeframe = ShortTimeframe.M60,
          limit = 60,
        )
      }

      val mode = _uiState.value.botState.executionMode
      if (mode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
        liveOrderExecutionMutex.withLock {
          val s = _uiState.value
          val cfg = s.botState.config
          val creds = credentialStore.getCredentials(cfg.targetExchange)
          val apiStatus = s.liveApiStatusByExchange[cfg.targetExchange]
          if (!isExchangeVerifiedTradeOnly(cfg.targetExchange) || creds == null) {
            _uiState.update {
              it.copy(snackbarMessage = "Verifikasi API Key Trade-Only ${cfg.targetExchange.displayName} dulu sebelum Buy Spot Asli.")
            }
            return@withLock
          }
          val quote = cfg.targetExchange.quoteCurrencyForPair(pairToBuy)
          val availQuote = availableSpotQuoteBalance(apiStatus, quote)
          val entryCapital = resolveLiveEntryCapital(
            cfg = cfg,
            slotPlan = s.orchestratorDecision.slotAllocationPlan,
            botState = s.botState,
            freeCash = (availQuote - s.botState.reservedQuoteFor(cfg.targetExchange, quote)).coerceAtLeast(0.0),
            quote = quote,
          )
          LiveManualBuyBalancePolicy.blockReason(
            exchangeName = cfg.targetExchange.displayName,
            quote = quote,
            availableQuote = availQuote,
            entryCapital = entryCapital,
            apiStatusPresent = apiStatus != null,
          )?.let { reason ->
            _uiState.update { it.copy(snackbarMessage = reason) }
            return@withLock
          }
          val feeProfile = s.settings.feeProfileFor(cfg.targetExchange, pairToBuy)
          val manualBidAsk = bestBidAskByKey["${cfg.targetExchange.id}|$pairToBuy"]
          val manualRef = manualBidAsk?.first?.takeIf { it.isFinite() && it > 0.0 } ?: livePrice
          val makerManual = makerLimitOrMarket(
            credentials = creds,
            persist = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
            state = s.botState,
            exchange = cfg.targetExchange,
            pair = pairToBuy,
            side = MakerOrderSide.BUY,
            coinQty = entryCapital / manualRef.coerceAtLeast(1e-9),
            bestBid = manualBidAsk?.first ?: 0.0,
            bestAsk = manualBidAsk?.second ?: 0.0,
            minProfitableExit = 0.0,
            passesNetFloor = repository.paperBotEngine.passesDynamicNetProfitFloor(
              entryPrice = manualRef,
              takeProfitPct = cfg.takeProfitPercent,
              feeProfile = feeProfile,
              resistanceCandles = manualResCandles,
              timeframeDurationSec = manualResTf.durationSec,
              nowSec = System.currentTimeMillis() / 1000L,
            ),
            feePct = feeProfile.buyFeePct,
            taxPct = feeProfile.buyTaxPct,
          )
          if (makerManual !is MakerLimitExecution.UseMarket) {
            if (makerManual is MakerLimitExecution.Submitted) {
              _uiState.update {
                it.copy(
                  botState = makerManual.state,
                  snackbarMessage = "Maker limit BUY $pairToBuy menunggu fill (#${makerManual.placement.orderId}).",
                )
              }
            } else {
              val blocked = makerManual as MakerLimitExecution.Blocked
              _uiState.update {
                it.copy(snackbarMessage = "Maker limit BUY $pairToBuy tidak dikirim. ${blocked.userMessage}")
              }
            }
            return@withLock
          }
          if (!LiveRefPricePolicy.isValid(livePrice)) {
            _uiState.update {
              it.copy(snackbarMessage = LiveRefPricePolicy.REJECT_MESSAGE)
            }
            return@withLock
          }
          val intent = prepareAndPersistOrderIntent(
            exchange = cfg.targetExchange,
            pair = pairToBuy,
            side = "BUY",
            sentQuoteAmount = entryCapital,
            sentCoinQty = 0.0,
            safetyIntent = NewEntrySafetyGate.Intent.NEW_BUY,
            pathTag = "MANUAL_LIVE_BUY",
            refPrice = livePrice,
          ) ?: return@withLock
          try {
            StructuredLogger.log(
              StructuredLogger.Event.ORDER_SUBMIT,
              StructuredLogger.newCorrelationId(),
              mapOf("path" to "MANUAL_LIVE_BUY", "pair" to pairToBuy, "side" to "BUY"),
            )
            val orderResult = repository.liveSpotTradingClient.placeSpotBuy(
              credentials = creds,
              pair = pairToBuy,
              quoteAmount = entryCapital,
              referencePrice = livePrice,
              feePct = feeProfile.buyFeePct,
              taxPct = feeProfile.buyTaxPct,
              executionMode = s.botState.executionMode,
              referenceTimestampMs = referenceTimestampMsFor(cfg.targetExchange, pairToBuy),
              bestBidPrice = bestBidAskByKey["${cfg.targetExchange.id}|$pairToBuy"]?.first ?: 0.0,
              bestAskPrice = bestBidAskByKey["${cfg.targetExchange.id}|$pairToBuy"]?.second ?: 0.0,
              clientOrderIdOverride = intent.clientOrderId,
            )
            apiErrorRateBreaker.recordPrivateSuccess()
            var savedBot = _uiState.value.botState
            var persistWarning: String? = null
            botMutationMutex.withLock {
              val executed = repository.paperBotEngine.recordLiveBuyExecution(
                currentState = _uiState.value.botState,
                result = orderResult,
                strategy = cfg.strategy,
                reasonText = "Manual Buy Spot",
                settings = _uiState.value.settings,
              )
              val executedCleared = clearSubmittingOrder(executed, intent.clientOrderId)
              val executedWithRemainder = attachPartialBuyRemainder(
                booked = executedCleared,
                result = orderResult,
                exchange = cfg.targetExchange,
                pair = pairToBuy,
              )
              val persist = persistLiveOrderState(
                state = executedWithRemainder,
                pendingOrder = PendingOrder(
                  clientOrderId = orderResult.clientOrderId.ifBlank { intent.clientOrderId },
                  exchange = cfg.targetExchange,
                  pair = pairToBuy,
                  side = "BUY",
                  createdAtMillis = System.currentTimeMillis(),
                  sentQuoteAmount = entryCapital,
                  isMaker = orderResult.isMaker,
                  filledCoinQty = orderResult.executedCoinQty,
                  filledQuoteAmount = orderResult.quoteTotal,
                ),
                save = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
              )
              savedBot = persist.state
              if (!persist.saved) {
                persistWarning = "Order BUY sukses, tetapi state gagal disimpan. Order masuk antrean pemulihan; jangan retry sebelum rekonsiliasi."
              }
            }
            val refreshedBalance = runCatching {
              repository.liveSpotTradingClient.verifyAndFetchBalance(
                credentials = creds,
                confirmedNoWithdrawScope = true,
                quoteCurrency = quote,
              )
            }.getOrNull()
            _uiState.update { state ->
              val currentStatus = state.liveApiStatusByExchange[cfg.targetExchange]
              val nextStatus = refreshedBalance ?: currentStatus?.let { st ->
                if (st.quoteCurrency.equals(quote, ignoreCase = true)) {
                  st.copy(quoteBalanceAvailable = (st.quoteBalanceAvailable - orderResult.quoteTotal).coerceAtLeast(0.0))
                } else {
                  st
                }
              }
              state.copy(
                botState = savedBot,
                liveApiStatusByExchange = if (nextStatus != null) {
                  state.liveApiStatusByExchange + (cfg.targetExchange to nextStatus)
                } else {
                  state.liveApiStatusByExchange
                },
                livePricesSnapshot = livePricesByKey.toMap(),
                change24hByKey = liveChange24hByKey.toMap(),
                portfolioLastUpdatedMillis = System.currentTimeMillis(),
                snackbarMessage = persistWarning
                  ?: "Order Spot BUY Asli $pairToBuy berhasil (#${orderResult.orderId})",
              )
            }
          } catch (secErr: SecurityException) {
            clearSubmittingAfterRejection(intent.clientOrderId)
            handleSecurityViolation(cfg.targetExchange, secErr)
          } catch (e: CancellationException) {
            throw e
          } catch (amb: AmbiguousOrderException) {
            botMutationMutex.withLock {
              val base = if (amb.clientOrderId != intent.clientOrderId) {
                clearSubmittingOrder(_uiState.value.botState, intent.clientOrderId)
              } else {
                _uiState.value.botState
              }
              val marked = base.markPendingReconcile(
                exchange = cfg.targetExchange,
                pair = pairToBuy,
                clientOrderId = amb.clientOrderId.ifBlank { intent.clientOrderId },
                side = "BUY",
                markPosition = false,
                sentQuoteAmount = entryCapital,
                sentCoinQty = 0.0,
              )
              repository.saveBotState(marked)
              _uiState.update {
                it.copy(
                  botState = marked,
                  snackbarMessage = "Status BUY ${amb.clientOrderId} ambigu · PENDING_RECONCILE. Cek order & saldo di bursa sebelum retry.",
                )
              }
            }
          } catch (err: Exception) {
            apiErrorRateBreaker.recordPrivateFailure()
            if (isExplicitPrePostOrExchangeRejection(err)) {
              clearSubmittingAfterRejection(intent.clientOrderId)
            } else {
              promoteSubmittingToPendingReconcile(
                exchange = cfg.targetExchange,
                pair = pairToBuy,
                clientOrderId = intent.clientOrderId,
                side = "BUY",
                markPosition = false,
                sentQuoteAmount = entryCapital,
                sentCoinQty = 0.0,
              )
            }
            _uiState.update { it.copy(snackbarMessage = err.localizedMessage ?: "Order Buy Spot gagal") }
          }
        }
        return@launch
      }

      botMutationMutex.withLock {
        val s = _uiState.value
        val cfg = s.botState.config
        val quote = cfg.targetExchange.quoteCurrencyForPair(pairToBuy)
        val available = s.botState.freeQuoteFor(cfg.targetExchange, quote)
        val capitalPlan = repository.paperBotEngine.resolveCapitalPlan(
          cfg = cfg,
          state = s.botState,
          freeCash = available,
          quote = quote,
          isLive = false,
        )
        val entryCapital = capitalPlan.tranche1Capital.toDouble()
        if (available < entryCapital) {
          _uiState.update { it.copy(snackbarMessage = "Saldo virtual $quote tidak cukup untuk T1 20% (${CurrencyFormatter.formatPrice(entryCapital, quote)}). Top-up di Kelola Saldo Virtual.") }
          return@withLock
        }

        StructuredLogger.log(
          StructuredLogger.Event.ORDER_SUBMIT,
          StructuredLogger.newCorrelationId(),
          mapOf("path" to "MANUAL_PAPER_BUY", "pair" to pairToBuy, "side" to "BUY"),
        )
        val updatedBot = repository.paperBotEngine.openVirtualLongPosition(
          currentState = s.botState,
          exchange = cfg.targetExchange,
          pair = pairToBuy,
          entryPrice = livePrice,
          capital = entryCapital,
          signalScore = s.marketAnalysis?.confluenceScore ?: 50,
          entryTfLabel = cfg.entryTimeframe.key,
          settings = s.settings,
          enforceWalletBalance = true,
        )
        repository.saveBotState(updatedBot)
        _uiState.update {
          it.copy(
            botState = updatedBot,
            livePricesSnapshot = livePricesByKey.toMap(),
            change24hByKey = liveChange24hByKey.toMap(),
            portfolioLastUpdatedMillis = System.currentTimeMillis(),
            snackbarMessage = "Simulasi Beli $pairToBuy dieksekusi pada harga live",
          )
        }
      }
    }
  }

  fun requestEmergencyForceClose(positionId: String) {
    _uiState.update { it.copy(pendingEmergencyClosePositionId = positionId) }
  }

  fun dismissEmergencyForceClose() {
    _uiState.update { it.copy(pendingEmergencyClosePositionId = null) }
  }

  fun confirmEmergencyForceClose() {
    val positionId = _uiState.value.pendingEmergencyClosePositionId ?: return
    _uiState.update { it.copy(pendingEmergencyClosePositionId = null) }
    viewModelScope.launch {
      val targetPos = _uiState.value.botState.openPositions.firstOrNull { it.id == positionId } ?: return@launch
      syncCachedBestBidAsk(targetPos.exchange, targetPos.pair)
      val fetchedTicker = repository.fetchLiveTicker(targetPos.exchange, targetPos.pair).getOrNull()
      val fresh = fetchedTicker?.lastPrice
        ?: livePricesByKey["${targetPos.exchange.id}|${targetPos.pair}"]
      if (fresh != null && fresh.isFinite() && fresh > 0.0) {
        val forceKey = "${targetPos.exchange.id}|${targetPos.pair}"
        livePricesByKey[forceKey] = fresh
        if (fetchedTicker != null) {
          rememberLivePriceFreshness(forceKey, fetchedTicker.fetchedAtMillis)
        }
      }

      if (targetPos.isLiveOrder) {
        liveOrderExecutionMutex.withLock {
          val s = _uiState.value
          val pos = s.botState.openPositions.firstOrNull { it.id == positionId && it.isLiveOrder } ?: return@withLock
          val creds = credentialStore.getCredentials(pos.exchange)
          if (creds == null || !isExchangeVerifiedTradeOnly(pos.exchange)) {
            _uiState.update { it.copy(snackbarMessage = "Koneksi Trade-Only ${pos.exchange.displayName} dibutuhkan untuk Tutup Paksa Darurat.") }
            return@withLock
          }
          val feeProfile = s.settings.feeProfileFor(pos.exchange, pos.pair)
          val quote = pos.exchange.quoteCurrencyForPair(pos.pair)
          // Emergency stays MARKET, but never oversell while a pair limit order may still be open.
          releaseLocalMakerPendingsIfNeeded()
          val pendings = PendingOrderReconciler.pendingOrdersToCancelForClose(
            _uiState.value.botState.pendingOrders,
            pos.exchange,
            pos.pair,
          )
          val cancelResults = pendings.map { p ->
            p.clientOrderId to try {
              repository.liveSpotTradingClient.cancelSpotOrder(
                credentials = creds,
                pair = p.pair,
                clientOrderId = p.clientOrderId,
                side = p.side,
                openCoinQty = p.sentCoinQty,
                openQuoteAmount = p.sentQuoteAmount,
                executionMode = s.botState.executionMode,
              )
            } catch (_: Exception) {
              apiErrorRateBreaker.recordPrivateFailure()
              null
            }
          }
          when (val emergencyGate = com.example.data.bot.MarketSellGate.decideEmergency(cancelResults)) {
            is com.example.data.bot.MarketSellGate.EmergencySellDecision.ConfirmManually -> {
              _uiState.update {
                it.copy(
                  snackbarMessage = "JUAL PAKSA ditahan: ${emergencyGate.reason} Konfirmasi manual diperlukan karena order limit mungkin masih aktif.",
                )
              }
              return@withLock
            }
            com.example.data.bot.MarketSellGate.EmergencySellDecision.Proceed -> {
              if (cancelResults.isNotEmpty()) {
                botMutationMutex.withLock {
                  val latest = _uiState.value.botState
                  val applied = PendingOrderReconciler.applyCancelResults(latest, cancelResults)
                  repository.saveBotState(applied.state)
                  _uiState.update { it.copy(botState = applied.state) }
                }
              }
            }
          }
          val forceRefPrice = fresh ?: pos.bestBidPrice.takeIf { it > 0.0 } ?: pos.currentPrice
          val safeSell = resolveFreshSafeLiveSellQty(creds, pos, forceRefPrice)
          if (safeSell.isQtyMismatch || safeSell.qty <= 0.0) {
            _uiState.update {
              it.copy(snackbarMessage = "Tutup Paksa ${pos.pair} ditahan: ${safeSell.reason}")
            }
            return@withLock
          }
          val intent = prepareAndPersistOrderIntent(
            exchange = pos.exchange,
            pair = pos.pair,
            side = "SELL",
            sentQuoteAmount = 0.0,
            sentCoinQty = safeSell.qty,
            positionId = positionId,
            safetyIntent = null,
            pathTag = "EMERGENCY_FORCE_CLOSE",
          ) ?: return@withLock
          try {
            val dustRules = liveSellDustRules(pos.exchange, pos.pair)
            val sellRes = repository.liveSpotTradingClient.placeSpotSell(
              credentials = creds,
              pair = pos.pair,
              coinQuantity = safeSell.qty,
              referencePrice = forceRefPrice,
              feePct = feeProfile.sellFeePct,
              taxPct = feeProfile.sellTaxPct,
              executionMode = s.botState.executionMode,
              referenceTimestampMs = referenceTimestampMsFor(pos.exchange, pos.pair),
              bestBidPrice = bestBidAskByKey["${pos.exchange.id}|${pos.pair}"]?.first ?: 0.0,
              bestAskPrice = bestBidAskByKey["${pos.exchange.id}|${pos.pair}"]?.second ?: 0.0,
              clientOrderIdOverride = intent.clientOrderId,
            )
            var persistFailed = false
            botMutationMutex.withLock {
              val freshBotState = repository.paperBotEngine.updatePositionsWithLivePrices(
                _uiState.value.botState,
                livePricesByKey,
                _uiState.value.settings,
                bestBidAskByKey,
              )
              val recorded = repository.paperBotEngine.recordLiveSellExecution(
                currentState = freshBotState,
                positionId = positionId,
                result = sellRes,
                actionLabel = "TUTUP PAKSA DARURAT (MANUAL)",
                status = LogStatus.WARNING,
                stepSize = dustRules.first,
                minNotional = dustRules.second,
              )
              val recordedCleared = clearSubmittingOrder(recorded, intent.clientOrderId)
              val persist = persistLiveSellOutcome(
                recordedState = recordedCleared,
                exchange = pos.exchange,
                pair = pos.pair,
                positionId = positionId,
                result = sellRes,
                save = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
              )
              persistFailed = !persist.saved
            }
            val refreshedBalance = runCatching {
              repository.liveSpotTradingClient.verifyAndFetchBalance(
                credentials = creds,
                confirmedNoWithdrawScope = true,
                quoteCurrency = quote,
              )
            }.getOrNull()
            botMutationMutex.withLock {
              val latestBotState = _uiState.value.botState
              _uiState.update { state ->
                enrichStateWithRiskAndSlots(
                  state.copy(
                    botState = latestBotState,
                    liveApiStatusByExchange = if (refreshedBalance != null) {
                      state.liveApiStatusByExchange + (pos.exchange to refreshedBalance)
                    } else {
                      state.liveApiStatusByExchange
                    },
                    livePricesSnapshot = livePricesByKey.toMap(),
                    change24hByKey = liveChange24hByKey.toMap(),
                    bestBidAskByKey = bestBidAskByKey.toMap(),
                    portfolioLastUpdatedMillis = System.currentTimeMillis(),
                    snackbarMessage = if (persistFailed) {
                      "Order SELL ${pos.pair} sukses di bursa, tetapi state gagal disimpan. Retry SELL diblokir sampai rekonsiliasi."
                    } else {
                      "Tutup Paksa Darurat ${pos.pair} dieksekusi (#${sellRes.orderId})"
                    },
                  ),
                )
              }
            }
          } catch (secErr: SecurityException) {
            clearSubmittingAfterRejection(intent.clientOrderId)
            handleSecurityViolation(pos.exchange, secErr)
          } catch (e: CancellationException) {
            throw e
          } catch (amb: AmbiguousOrderException) {
            botMutationMutex.withLock {
              val base = if (amb.clientOrderId != intent.clientOrderId) {
                clearSubmittingOrder(_uiState.value.botState, intent.clientOrderId)
              } else {
                _uiState.value.botState
              }
              val marked = base.markPendingReconcile(
                exchange = pos.exchange,
                pair = pos.pair,
                clientOrderId = amb.clientOrderId.ifBlank { intent.clientOrderId },
                side = "SELL",
                markPosition = true,
                sentQuoteAmount = 0.0,
                sentCoinQty = safeSell.qty,
              )
              repository.saveBotState(marked)
              _uiState.update {
                it.copy(
                  botState = marked,
                  snackbarMessage = "Status SELL ${amb.clientOrderId} ambigu · PENDING_RECONCILE. Cek bursa sebelum retry.",
                )
              }
            }
          } catch (err: Exception) {
            apiErrorRateBreaker.recordPrivateFailure()
            if (isExplicitPrePostOrExchangeRejection(err)) {
              clearSubmittingAfterRejection(intent.clientOrderId)
            } else {
              promoteSubmittingToPendingReconcile(
                exchange = pos.exchange,
                pair = pos.pair,
                clientOrderId = intent.clientOrderId,
                side = "SELL",
                markPosition = true,
                sentQuoteAmount = 0.0,
                sentCoinQty = safeSell.qty,
                positionId = positionId,
              )
            }
            _uiState.update { it.copy(snackbarMessage = err.localizedMessage ?: "Gagal Tutup Paksa Darurat") }
          }
        }
        return@launch
      }

      botMutationMutex.withLock {
        val s = _uiState.value
        val botWithFreshPrice = repository.paperBotEngine.updatePositionsWithLivePrices(
          s.botState,
          livePricesByKey,
          s.settings,
          bestBidAskByKey,
        )
        val updated = repository.paperBotEngine.forceEmergencyClosePosition(
          currentState = botWithFreshPrice,
          positionId = positionId,
          settings = s.settings,
          confirmedByUser = true,
        )
        repository.saveBotState(updated)
        _uiState.update {
          enrichStateWithRiskAndSlots(
            it.copy(
              botState = updated,
              livePricesSnapshot = livePricesByKey.toMap(),
              change24hByKey = liveChange24hByKey.toMap(),
              bestBidAskByKey = bestBidAskByKey.toMap(),
              portfolioLastUpdatedMillis = System.currentTimeMillis(),
              snackbarMessage = "Tutup Paksa Darurat ${targetPos.pair} selesai dieksekusi.",
            ),
          )
        }
      }
    }
  }

  fun closePositionNow(positionId: String) {
    viewModelScope.launch {
      val initialTarget = _uiState.value.botState.openPositions.firstOrNull { it.id == positionId } ?: return@launch
      syncCachedBestBidAsk(initialTarget.exchange, initialTarget.pair)
      val fetchedTicker = repository.fetchLiveTicker(initialTarget.exchange, initialTarget.pair).getOrNull()
      val fresh = fetchedTicker?.lastPrice
        ?: livePricesByKey["${initialTarget.exchange.id}|${initialTarget.pair}"]
      if (fresh != null) {
        val closeKey = "${initialTarget.exchange.id}|${initialTarget.pair}"
        livePricesByKey[closeKey] = fresh
        if (fetchedTicker != null) {
          rememberLivePriceFreshness(closeKey, fetchedTicker.fetchedAtMillis)
        }
      }

      if (initialTarget.isLiveOrder) {
        liveOrderExecutionMutex.withLock {
          val s = _uiState.value
          val target = s.botState.openPositions.firstOrNull { it.id == positionId && it.isLiveOrder } ?: return@withLock
          val creds = credentialStore.getCredentials(target.exchange)
          if (creds == null || !isExchangeVerifiedTradeOnly(target.exchange)) {
            _uiState.update { it.copy(snackbarMessage = "Koneksi Trade-Only ${target.exchange.displayName} dibutuhkan untuk jual posisi live.") }
            return@withLock
          }
          val feeProfile = s.settings.feeProfileFor(target.exchange, target.pair)
          val quote = target.exchange.quoteCurrencyForPair(target.pair)
          val key = "${target.exchange.id}|${target.pair}"
          val bidAsk = bestBidAskByKey[key]
          val refBid = bidAsk?.first ?: target.bestBidPrice.takeIf { it > 0.0 } ?: (fresh ?: target.currentPrice)
          val costEval = repository.paperBotEngine.costGuard.evaluateExitPermission(
            position = target.copy(currentPrice = fresh ?: target.currentPrice),
            bestBidPrice = refBid,
            feeProfile = feeProfile,
            isCatastrophicCircuitBreakerTriggered = key in computeCatastrophicBreakerPairs(s.botState),
          )
          if (!costEval.allowed) {
            _uiState.update {
              it.copy(
                pendingEmergencyClosePositionId = positionId,
                snackbarMessage = "Diblokir Cost Guard (+0.80% Floor): Net ${String.format(Locale.US, "%.2f", costEval.estimatedNetProfitPct)}% < Min Exit ${CurrencyFormatter.formatPrice(costEval.minProfitableExitPrice, quote)}. Konfirmasi jika ingin Tutup Paksa Darurat.",
              )
            }
            return@withLock
          }
          releaseLocalMakerPendingsIfNeeded()
          val pendingsToCancel = PendingOrderReconciler.pendingOrdersToCancelForClose(
            _uiState.value.botState.pendingOrders,
            target.exchange,
            target.pair,
          )
          val cancelResults = pendingsToCancel.map { p ->
            p.clientOrderId to try {
              repository.liveSpotTradingClient.cancelSpotOrder(
                credentials = creds,
                pair = p.pair,
                clientOrderId = p.clientOrderId,
                side = p.side,
                openCoinQty = p.sentCoinQty,
                openQuoteAmount = p.sentQuoteAmount,
                executionMode = s.botState.executionMode,
              )
            } catch (_: Exception) {
              apiErrorRateBreaker.recordPrivateFailure()
              null
            }
          }
          val sellGate = com.example.data.bot.MarketSellGate.decide(cancelResults)
          if (!sellGate.canSell) {
            _uiState.update {
              it.copy(snackbarMessage = "MARKET SELL dibatalkan: ${sellGate.reason}")
            }
            return@withLock
          }
          if (cancelResults.isNotEmpty()) {
            botMutationMutex.withLock {
              val latest = _uiState.value.botState
              val applied = PendingOrderReconciler.applyCancelResults(latest, cancelResults)
              repository.saveBotState(applied.state)
              _uiState.update { it.copy(botState = applied.state) }
            }
          }
          val safeSell = resolveFreshSafeLiveSellQty(creds, target, refBid)
          if (safeSell.isQtyMismatch || safeSell.qty <= 0.0) {
            _uiState.update {
              it.copy(snackbarMessage = "Jual ${target.pair} ditahan: ${safeSell.reason}")
            }
            return@withLock
          }
          val makerExit = makerLimitOrMarket(
            credentials = creds,
            persist = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
            state = s.botState,
            exchange = target.exchange,
            pair = target.pair,
            side = MakerOrderSide.SELL,
            coinQty = safeSell.qty,
            bestBid = refBid,
            bestAsk = bidAsk?.second ?: refBid,
            minProfitableExit = costEval.minProfitableExitPrice,
            passesNetFloor = true,
            feePct = feeProfile.sellFeePct,
            taxPct = feeProfile.sellTaxPct,
          )
          if (makerExit !is MakerLimitExecution.UseMarket) {
            if (makerExit is MakerLimitExecution.Submitted) {
              _uiState.update {
                it.copy(
                  botState = makerExit.state,
                  snackbarMessage = "Maker limit SELL ${target.pair} menunggu fill (#${makerExit.placement.orderId}).",
                )
              }
            } else {
              val blocked = makerExit as MakerLimitExecution.Blocked
              _uiState.update {
                it.copy(snackbarMessage = "Maker limit SELL ${target.pair} tidak dikirim. ${blocked.userMessage}")
              }
            }
            return@withLock
          }
          val intent = prepareAndPersistOrderIntent(
            exchange = target.exchange,
            pair = target.pair,
            side = "SELL",
            sentQuoteAmount = 0.0,
            sentCoinQty = safeSell.qty,
            positionId = positionId,
            safetyIntent = null,
            pathTag = "MANUAL_LIVE_SELL",
          ) ?: return@withLock
          try {
            val dustRules = liveSellDustRules(target.exchange, target.pair)
            val sellRes = repository.liveSpotTradingClient.placeSpotSell(
              credentials = creds,
              pair = target.pair,
              coinQuantity = safeSell.qty,
              referencePrice = costEval.referenceBidOrAskPrice,
              feePct = feeProfile.sellFeePct,
              taxPct = feeProfile.sellTaxPct,
              executionMode = s.botState.executionMode,
              referenceTimestampMs = referenceTimestampMsFor(target.exchange, target.pair),
              bestBidPrice = bestBidAskByKey["${target.exchange.id}|${target.pair}"]?.first ?: 0.0,
              bestAskPrice = bestBidAskByKey["${target.exchange.id}|${target.pair}"]?.second ?: 0.0,
              clientOrderIdOverride = intent.clientOrderId,
            )
            var persistFailed = false
            botMutationMutex.withLock {
              val freshBotState = repository.paperBotEngine.updatePositionsWithLivePrices(
                _uiState.value.botState,
                livePricesByKey,
                _uiState.value.settings,
                bestBidAskByKey,
              )
              val recorded = repository.paperBotEngine.recordLiveSellExecution(
                currentState = freshBotState,
                positionId = positionId,
                result = sellRes,
                actionLabel = "TUTUP POSISI SPOT (+0.80% FLOOR)",
                status = LogStatus.CLOSED,
                stepSize = dustRules.first,
                minNotional = dustRules.second,
              )
              val recordedCleared = clearSubmittingOrder(recorded, intent.clientOrderId)
              val persist = persistLiveSellOutcome(
                recordedState = recordedCleared,
                exchange = target.exchange,
                pair = target.pair,
                positionId = positionId,
                result = sellRes,
                save = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
              )
              persistFailed = !persist.saved
            }
            val refreshedBalance = runCatching {
              repository.liveSpotTradingClient.verifyAndFetchBalance(
                credentials = creds,
                confirmedNoWithdrawScope = true,
                quoteCurrency = quote,
              )
            }.getOrNull()
            botMutationMutex.withLock {
              val latestBotState = _uiState.value.botState
              _uiState.update { state ->
                enrichStateWithRiskAndSlots(
                  state.copy(
                    botState = latestBotState,
                    liveApiStatusByExchange = if (refreshedBalance != null) {
                      state.liveApiStatusByExchange + (target.exchange to refreshedBalance)
                    } else {
                      state.liveApiStatusByExchange
                    },
                    livePricesSnapshot = livePricesByKey.toMap(),
                    change24hByKey = liveChange24hByKey.toMap(),
                    bestBidAskByKey = bestBidAskByKey.toMap(),
                    portfolioLastUpdatedMillis = System.currentTimeMillis(),
                    snackbarMessage = if (persistFailed) {
                      "Order SELL ${target.pair} sukses di bursa, tetapi state gagal disimpan. Retry SELL diblokir sampai rekonsiliasi."
                    } else {
                      "Order Spot SELL Asli ${target.pair} berhasil (#${sellRes.orderId})"
                    },
                  ),
                )
              }
            }
          } catch (secErr: SecurityException) {
            clearSubmittingAfterRejection(intent.clientOrderId)
            handleSecurityViolation(target.exchange, secErr)
          } catch (e: CancellationException) {
            throw e
          } catch (amb: AmbiguousOrderException) {
            botMutationMutex.withLock {
              val base = if (amb.clientOrderId != intent.clientOrderId) {
                clearSubmittingOrder(_uiState.value.botState, intent.clientOrderId)
              } else {
                _uiState.value.botState
              }
              val marked = base.markPendingReconcile(
                exchange = target.exchange,
                pair = target.pair,
                clientOrderId = amb.clientOrderId.ifBlank { intent.clientOrderId },
                side = "SELL",
                markPosition = true,
                sentQuoteAmount = 0.0,
                sentCoinQty = safeSell.qty,
              )
              repository.saveBotState(marked)
              _uiState.update {
                it.copy(
                  botState = marked,
                  snackbarMessage = "Status SELL ${amb.clientOrderId} ambigu · PENDING_RECONCILE. Cek bursa sebelum retry.",
                )
              }
            }
          } catch (err: Exception) {
            apiErrorRateBreaker.recordPrivateFailure()
            if (isExplicitPrePostOrExchangeRejection(err)) {
              clearSubmittingAfterRejection(intent.clientOrderId)
            } else {
              promoteSubmittingToPendingReconcile(
                exchange = target.exchange,
                pair = target.pair,
                clientOrderId = intent.clientOrderId,
                side = "SELL",
                markPosition = true,
                sentQuoteAmount = 0.0,
                sentCoinQty = safeSell.qty,
                positionId = positionId,
              )
            }
            _uiState.update { it.copy(snackbarMessage = err.localizedMessage ?: "Order Sell Spot gagal") }
          }
        }
        return@launch
      }

      botMutationMutex.withLock {
        val s = _uiState.value
        val botWithFreshPrice = repository.paperBotEngine.updatePositionsWithLivePrices(
          s.botState,
          livePricesByKey,
          s.settings,
          bestBidAskByKey,
        )
        val (updated, blockedByNoLoss) = repository.paperBotEngine.closePositionWithGuard(
          currentState = botWithFreshPrice,
          positionId = positionId,
          settings = s.settings,
        )
        repository.saveBotState(updated)
        _uiState.update {
          enrichStateWithRiskAndSlots(
            it.copy(
              botState = updated,
              livePricesSnapshot = livePricesByKey.toMap(),
              change24hByKey = liveChange24hByKey.toMap(),
              bestBidAskByKey = bestBidAskByKey.toMap(),
              portfolioLastUpdatedMillis = System.currentTimeMillis(),
              pendingEmergencyClosePositionId = if (blockedByNoLoss) positionId else it.pendingEmergencyClosePositionId,
              snackbarMessage = if (blockedByNoLoss) {
                "SELL_BLOCKED_BELOW_NET_FLOOR: Net profit < +0.80% — konfirmasi Tutup Paksa Darurat jika ingin menutup rugi."
              } else {
                "Posisi ditutup (Profit Bersih ≥ +0.80%) pada harga live"
              },
            ),
          )
        }
      }
    }
  }

  fun consumeSnackbar() {
    _uiState.update { it.copy(snackbarMessage = null) }
  }

  fun showFeedbackMessage(message: String) {
    _uiState.update { it.copy(snackbarMessage = message) }
  }

  private fun restartStreamIfBinance() {
    binanceWsJob?.cancel()
    val s = _uiState.value
    if (s.selectedExchange == Exchange.BINANCE) {
      binanceWsJob = viewModelScope.launch {
        repository.observeBinanceStream(s.selectedPair).collect { ticker ->
          applyLiveTicker(ticker)
        }
      }
    }
  }

  fun dismissMarketMovementAlarm(alarmId: String) {
    _uiState.update { state ->
      val alarm = state.marketMovementAlarms.firstOrNull { it.id == alarmId }
      val nextDismissed = if (alarm != null) {
        state.dismissedAlarmKeys + "${alarm.exchange.id}|${alarm.symbol}|${alarm.type.name}"
      } else {
        state.dismissedAlarmKeys
      }
      state.copy(
        marketMovementAlarms = state.marketMovementAlarms.filterNot { it.id == alarmId },
        dismissedAlarmKeys = nextDismissed,
      )
    }
  }

  fun openPairFromMovementAlarm(alarm: MarketMovementAlarm) {
    if (_uiState.value.selectedExchange == alarm.exchange) {
      selectPair(alarm.symbol)
    } else {
      selectExchangeAndPair(alarm.exchange, alarm.symbol)
    }
  }

  private fun applyLiveTicker(ticker: LiveTickerSnapshot) {
    val key = "${ticker.exchange.id}|${ticker.symbol}"
    val previousPrice = livePricesByKey[key]
    livePricesByKey[key] = ticker.lastPrice
    liveChange24hByKey[key] = ticker.change24hPct
    rememberLivePriceFreshness(key, ticker.fetchedAtMillis)

    syncCachedBestBidAsk(ticker.exchange, ticker.symbol)
    val syncedBundle = latestCandleBundle?.takeIf {
      it.ticker.exchange == ticker.exchange && it.ticker.symbol == ticker.symbol
    }?.let { existingBundle ->
      val syncedShort = existingBundle.shortTermCandles.mapValues { (_, list) ->
        syncLastCandleWithPrice(list, ticker.lastPrice)
      }
      val syncedLong = existingBundle.longTermCandles.mapValues { (_, list) ->
        syncLastCandleWithPrice(list, ticker.lastPrice)
      }
      existingBundle.copy(
        ticker = ticker,
        shortTermCandles = syncedShort,
        longTermCandles = syncedLong,
      ).also { latestCandleBundle = it }
    }

    val syncedBotBundle = latestBotAdvisoryBundle?.takeIf {
      it.ticker.exchange == ticker.exchange && it.ticker.symbol == ticker.symbol
    }?.let { existingBundle ->
      val syncedShort = existingBundle.shortTermCandles.mapValues { (_, list) ->
        syncLastCandleWithPrice(list, ticker.lastPrice)
      }
      val syncedLong = existingBundle.longTermCandles.mapValues { (_, list) ->
        syncLastCandleWithPrice(list, ticker.lastPrice)
      }
      existingBundle.copy(
        ticker = ticker,
        shortTermCandles = syncedShort,
        longTermCandles = syncedLong,
      ).also { latestBotAdvisoryBundle = it }
    }

    refreshDrawdownFromCurrentEquity()
    val pendingBuyBlocked = !evaluateNewBuySafety().allowed
    viewModelScope.launch {
    var spotBotToPersist: BotState? = null
    botMutationMutex.withLock {
    _uiState.update { current ->
      val updatedAnalysis = if (syncedBundle != null) {
        val feeProfile = current.settings.feeProfileFor(ticker.exchange, ticker.symbol)
        val base = repository.recomputeAnalysisPure(
          bundle = syncedBundle,
          macroTf = current.selectedMacroTf,
          chartTf = current.selectedChartTf,
          feeProfile = feeProfile,
          previousAudited = current.marketAnalysis,
        )
        applyManualRrToAnalysis(base, current.settings) ?: base
      } else {
        current.marketAnalysis
      }

      val activeBotEx = current.botState.config.targetExchange
      val activeBotPair = current.resolvedBotMonitorPair()
      val updatedBotAdvisory = if (syncedBotBundle != null) {
        val feeProfile = current.settings.feeProfileFor(ticker.exchange, ticker.symbol)
        repository.botAnalysisFor(
          bundle = syncedBotBundle,
          chartTf = current.selectedBotChartTf,
          feeProfile = feeProfile,
          previousAudited = current.botAdvisoryAnalysis,
        )
      } else if (syncedBundle != null &&
        syncedBundle.ticker.exchange == activeBotEx &&
        syncedBundle.ticker.symbol == activeBotPair
      ) {
        latestBotAdvisoryBundle = syncedBundle
        if (updatedAnalysis != null &&
          updatedAnalysis.selectedMacroTf == BOT_MACRO_TIMEFRAME &&
          updatedAnalysis.selectedChartTf == current.selectedBotChartTf
        ) {
          updatedAnalysis
        } else {
          val feeProfile = current.settings.feeProfileFor(ticker.exchange, ticker.symbol)
          repository.botAnalysisFor(
            bundle = syncedBundle,
            chartTf = current.selectedBotChartTf,
            feeProfile = feeProfile,
            previousAudited = current.botAdvisoryAnalysis,
          )
        }
      } else if (updatedAnalysis != null &&
        updatedAnalysis.exchange == activeBotEx &&
        updatedAnalysis.symbol == activeBotPair &&
        updatedAnalysis.selectedMacroTf == BOT_MACRO_TIMEFRAME &&
        updatedAnalysis.selectedChartTf == current.selectedBotChartTf
      ) {
        updatedAnalysis
      } else {
        current.botAdvisoryAnalysis
      }

      val updatedBot = repository.paperBotEngine.updatePositionsWithLivePrices(
        botState = current.botState,
        livePricesByKey = livePricesByKey,
        settings = current.settings,
        bestBidAskByKey = bestBidAskByKey,
      )
      val spotBot = if (current.botState.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
        repository.paperBotEngine.evaluatePendingLimitBuys(
          state = updatedBot,
          livePrices = livePricesByKey.toMap(),
          settings = current.settings,
          newEntryBlocked = pendingBuyBlocked,
        )
      } else {
        updatedBot
      }
      if (spotBot != updatedBot) spotBotToPersist = spotBot

      val tickerAlarmCandidates = if (ticker.exchange == current.selectedExchange || current.settings.alertSettings.monitorAllExchanges) {
        MomentumAlertEvaluator.evaluateTickerQuotes(
          exchange = ticker.exchange,
          quotesByPair = mapOf(ticker.symbol to (ticker.lastPrice to ticker.change24hPct)),
          previousPricesByPair = previousPrice?.let { mapOf(ticker.symbol to it) } ?: emptyMap(),
          alertSettings = current.settings.alertSettings,
          dismissedAlarmKeys = current.dismissedAlarmKeys,
          nowMillis = ticker.fetchedAtMillis,
        )
      } else {
        emptyList()
      }

      if (tickerAlarmCandidates.isNotEmpty()) {
        dispatchCriticalAlertsIfEligible(
          candidates = tickerAlarmCandidates,
          settings = current.settings,
          nowMillis = ticker.fetchedAtMillis,
        )
      }

      val mergedAlarms = if (tickerAlarmCandidates.isNotEmpty()) {
        mergeMovementAlarms(current.marketMovementAlarms, tickerAlarmCandidates)
      } else {
        current.marketMovementAlarms
      }

      val next = enrichStateWithRiskAndSlots(
        current.copy(
          marketAnalysis = updatedAnalysis,
          botAdvisoryAnalysis = updatedBotAdvisory,
          customMarketMakerPlan = buildCustomPlanIfNeeded(updatedAnalysis, current.marketMakerEntryPriceInput, current.settings),
          marketMovementAlarms = mergedAlarms,
          botState = spotBot,
          livePricesSnapshot = livePricesByKey.toMap(),
          change24hByKey = liveChange24hByKey.toMap(),
          bestBidAskByKey = bestBidAskByKey.toMap(),
          portfolioLastUpdatedMillis = ticker.fetchedAtMillis,
        ),
      )
      if ((updatedAnalysis != null &&
          updatedAnalysis.exchange == next.botState.config.targetExchange &&
          updatedAnalysis.symbol in next.botState.config.activePairs) ||
        syncedBotBundle != null
      ) {
        next.copy(
          botSignalDiagnostic = buildDiagnosticFor(next),
          botStrategyAdvisory = buildBotAdvisoryFor(next),
        )
      } else {
        next
      }
    }
    }

    spotBotToPersist?.let { filled ->
      repository.saveBotState(filled)
    }
    persistSafetyStateIfChanged()

    val liveSnapshot = _uiState.value
    if (liveSnapshot.botState.isRunning &&
      liveSnapshot.botState.openPositions.any { it.exchange == ticker.exchange && it.pair == ticker.symbol }
    ) {
      processOpenPositionExitsFromLivePrices()
    }
    }
  }

  private fun applyBotMonitorLiveTicker(ticker: LiveTickerSnapshot) {
    val key = "${ticker.exchange.id}|${ticker.symbol}"
    livePricesByKey[key] = ticker.lastPrice
    liveChange24hByKey[key] = ticker.change24hPct
    rememberLivePriceFreshness(key, ticker.fetchedAtMillis)
    syncCachedBestBidAsk(ticker.exchange, ticker.symbol)

    val syncedBotBundle = latestBotAdvisoryBundle?.takeIf {
      it.ticker.exchange == ticker.exchange && it.ticker.symbol == ticker.symbol
    }?.let { existingBundle ->
      val syncedShort = existingBundle.shortTermCandles.mapValues { (_, list) ->
        syncLastCandleWithPrice(list, ticker.lastPrice)
      }
      val syncedLong = existingBundle.longTermCandles.mapValues { (_, list) ->
        syncLastCandleWithPrice(list, ticker.lastPrice)
      }
      existingBundle.copy(
        ticker = ticker,
        shortTermCandles = syncedShort,
        longTermCandles = syncedLong,
      ).also { latestBotAdvisoryBundle = it }
    }

    viewModelScope.launch {
    botMutationMutex.withLock {
    _uiState.update { current ->
      val updatedBotAdvisory = if (syncedBotBundle != null) {
        val feeProfile = current.settings.feeProfileFor(ticker.exchange, ticker.symbol)
        repository.botAnalysisFor(
          bundle = syncedBotBundle,
          chartTf = current.selectedBotChartTf,
          feeProfile = feeProfile,
          previousAudited = current.botAdvisoryAnalysis,
        )
      } else {
        current.botAdvisoryAnalysis
      }
      val updatedBot = repository.paperBotEngine.updatePositionsWithLivePrices(
        botState = current.botState,
        livePricesByKey = livePricesByKey,
        settings = current.settings,
        bestBidAskByKey = bestBidAskByKey,
      )
      val next = enrichStateWithRiskAndSlots(
        current.copy(
          botState = updatedBot,
          botAdvisoryAnalysis = updatedBotAdvisory,
          livePricesSnapshot = livePricesByKey.toMap(),
          change24hByKey = liveChange24hByKey.toMap(),
          bestBidAskByKey = bestBidAskByKey.toMap(),
          portfolioLastUpdatedMillis = ticker.fetchedAtMillis,
        ),
      )
      next.copy(
        botSignalDiagnostic = buildDiagnosticFor(next),
        botStrategyAdvisory = buildBotAdvisoryFor(next),
      )
    }
    }

    val liveSnapshot = _uiState.value
    if (liveSnapshot.botState.isRunning &&
      liveSnapshot.botState.openPositions.any { it.exchange == ticker.exchange && it.pair == ticker.symbol }
    ) {
      processOpenPositionExitsFromLivePrices()
    }
    }
  }

  private fun syncLastCandleWithPrice(candles: List<OhlcvCandle>, livePrice: Double): List<OhlcvCandle> {
    if (candles.isEmpty() || livePrice <= 0.0) return candles
    val last = candles.last()
    val updatedLast = last.copy(
      close = livePrice,
      high = maxOf(last.high, livePrice),
      low = minOf(last.low, livePrice),
    )
    return candles.dropLast(1) + updatedLast
  }

  private suspend fun refreshBulkMarketPricesForPortfolio(exchange: Exchange) {
    val bulkQuotes = repository.fetchAllMarketPrices(exchange)
    if (bulkQuotes.isEmpty()) return
    val openExchanges = _uiState.value.botState.openPositions.map { it.exchange }.distinct().filter { it != exchange }
    val indodaxNeededForConversion = exchange != Exchange.INDODAX && !livePricesByKey.containsKey("${Exchange.INDODAX.id}|USDT/IDR")
    val indodaxQuotes = if (indodaxNeededForConversion || Exchange.INDODAX in openExchanges) {
      repository.fetchAllMarketPrices(Exchange.INDODAX)
    } else {
      emptyMap()
    }
    val extraOpenQuotes = buildMap {
      putAll(indodaxQuotes)
      for (otherEx in openExchanges) {
        if (otherEx != Exchange.INDODAX) {
          putAll(repository.fetchAllMarketPrices(otherEx))
        }
      }
    }
    val previousForExchange = mutableMapOf<String, Double>()
    val currentPairsForExchange = mutableMapOf<String, Pair<Double, Double>>()
    bulkQuotes.forEach { (key, quote) ->
      val pair = key.substringAfter('|', "")
      if (pair.isNotBlank()) {
        livePricesByKey[key]?.let { previousForExchange[pair] = it }
        currentPairsForExchange[pair] = quote.lastPrice to quote.change24hPct
        syncCachedBestBidAsk(exchange, pair)
      }
      livePricesByKey[key] = quote.lastPrice
      liveChange24hByKey[key] = quote.change24hPct
      rememberLivePriceFreshness(key, System.currentTimeMillis())
    }
    extraOpenQuotes.forEach { (key, quote) ->
      livePricesByKey[key] = quote.lastPrice
      liveChange24hByKey[key] = quote.change24hPct
      rememberLivePriceFreshness(key, System.currentTimeMillis())
    }
    lastBulkMarketPricesMillis = System.currentTimeMillis()
    botMutationMutex.withLock {
      val stateNow = _uiState.value
      val breakerPairs = computeCatastrophicBreakerPairs(stateNow.botState)
      val (evaluatedBot, paperExited) = if (!stateNow.executionConfig.isVpsCloud &&
        stateNow.botState.isRunning &&
        stateNow.botState.executionMode == BotExecutionMode.PAPER_SIMULATION
      ) {
        repository.paperBotEngine.evaluatePaperExitsOnly(
          currentState = stateNow.botState,
          livePricesByKey = livePricesByKey,
          settings = stateNow.settings,
          atrPctByKey = atrPctByKey,
          bestBidAskByKey = bestBidAskByKey,
          catastrophicBreakerPairs = breakerPairs,
          d1DirectionByKey = d1DirectionMapFromUi(stateNow),
        )
      } else {
        repository.paperBotEngine.updatePositionsWithLivePrices(
          botState = stateNow.botState,
          livePricesByKey = livePricesByKey,
          settings = stateNow.settings,
          bestBidAskByKey = bestBidAskByKey,
        ) to false
      }
      if (paperExited) {
        repository.saveBotState(evaluatedBot)
      }
      val detectedAlarms = if (exchange == stateNow.selectedExchange || stateNow.settings.alertSettings.monitorAllExchanges) {
        MomentumAlertEvaluator.evaluateTickerQuotes(
          exchange = exchange,
          quotesByPair = currentPairsForExchange,
          previousPricesByPair = previousForExchange,
          alertSettings = stateNow.settings.alertSettings,
          dismissedAlarmKeys = stateNow.dismissedAlarmKeys,
          nowMillis = lastBulkMarketPricesMillis,
        )
      } else {
        emptyList()
      }
      if (detectedAlarms.isNotEmpty()) {
        dispatchCriticalAlertsIfEligible(
          candidates = detectedAlarms,
          settings = stateNow.settings,
          nowMillis = lastBulkMarketPricesMillis,
        )
      }
      val preservedNonTickerAlarms = stateNow.marketMovementAlarms.filter {
        it.type == MarketMovementAlarmType.RSI_OVERSOLD ||
          it.type == MarketMovementAlarmType.RSI_OVERBOUGHT ||
          it.exchange != exchange
      }
      val nextAlarms = mergeMovementAlarms(preservedNonTickerAlarms, detectedAlarms)
      _uiState.update { state ->
        enrichStateWithRiskAndSlots(
          state.copy(
            botState = evaluatedBot,
            marketMovementAlarms = nextAlarms,
            livePricesSnapshot = livePricesByKey.toMap(),
            change24hByKey = liveChange24hByKey.toMap(),
            bestBidAskByKey = bestBidAskByKey.toMap(),
            portfolioLastUpdatedMillis = lastBulkMarketPricesMillis,
          ),
        )
      }
    }

    val afterBulk = _uiState.value.botState
    if (afterBulk.isRunning &&
      afterBulk.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
      afterBulk.openPositions.any { it.isLiveOrder }
    ) {
      evaluateLiveSpotExitsOnly()
    }
  }

  private suspend fun refreshExchangeCatalogAndOpportunities(exchange: Exchange) {
    val tf = _uiState.value.selectedScannerTimeframe
    _uiState.update { it.copy(isScanningTopOpportunities = true) }
    try {
      kotlinx.coroutines.coroutineScope {
        val pairsDeferred = async { repository.fetchSupportedPairs(exchange) }
        val shouldScanAll = _uiState.value.topOpportunitiesByExchange.size < Exchange.entries.size ||
          (System.currentTimeMillis() - lastMultiExchangeScannerMillis) >= 45_000L
        val activeSettings = _uiState.value.settings
        val allOppsDeferred = if (shouldScanAll) {
          async { repository.fetchAllExchangesMomentumScanner(tf, activeSettings) }
        } else {
          async { mapOf(exchange to repository.fetchTopCoinOpportunities(exchange, tf, activeSettings)) }
        }
        val pairs = pairsDeferred.await()
        val scannedMap = allOppsDeferred.await()
        val nowMs = System.currentTimeMillis()
        if (shouldScanAll && scannedMap.values.any { it.isNotEmpty() }) {
          lastMultiExchangeScannerMillis = nowMs
        }
        val currentState = _uiState.value
        val mergedOppsPreview = buildMap {
          putAll(currentState.topOpportunitiesByExchange)
          scannedMap.forEach { (ex, list) ->
            if (list.isNotEmpty()) put(ex, list)
          }
        }
        val scannerAlarms = MomentumAlertEvaluator.evaluateScannerOpportunities(
          opportunitiesByExchange = mergedOppsPreview,
          activeExchange = exchange,
          previousRsiByKey = previousRsiByKey,
          alertSettings = currentState.settings.alertSettings,
          dismissedAlarmKeys = currentState.dismissedAlarmKeys,
          nowMillis = nowMs,
        )
        mergedOppsPreview.forEach { (ex, list) ->
          list.forEach { opp ->
            if (opp.rsi14.isFinite()) {
              previousRsiByKey["${ex.id}|${opp.symbol}"] = opp.rsi14
            }
          }
        }
        if (scannerAlarms.isNotEmpty()) {
          dispatchCriticalAlertsIfEligible(
            candidates = scannerAlarms,
            settings = currentState.settings,
            nowMillis = nowMs,
          )
        }
        _uiState.update { state ->
          val mergedAlarms = if (scannerAlarms.isNotEmpty()) {
            mergeMovementAlarms(state.marketMovementAlarms, scannerAlarms)
          } else {
            state.marketMovementAlarms
          }
          state.copy(
            availablePairsByExchange = state.availablePairsByExchange + (exchange to pairs),
            topOpportunitiesByExchange = mergedOppsPreview,
            lastScannerUpdatedMillis = if (scannedMap.values.any { it.isNotEmpty() }) nowMs else state.lastScannerUpdatedMillis,
            marketMovementAlarms = mergedAlarms,
            isScanningTopOpportunities = false,
          )
        }
      }
    } catch (e: CancellationException) { throw e } catch (_: Exception) {
      _uiState.update { it.copy(isScanningTopOpportunities = false) }
    }
  }

  private suspend fun refreshAllExchangesMomentumScanner(timeframe: ShortTimeframe) {
    _uiState.update { it.copy(isScanningTopOpportunities = true) }
    try {
      val scannedMap = repository.fetchAllExchangesMomentumScanner(timeframe, _uiState.value.settings)
      val nowMs = System.currentTimeMillis()
      if (scannedMap.values.any { it.isNotEmpty() }) {
        lastMultiExchangeScannerMillis = nowMs
      }
      val currentState = _uiState.value
      val mergedOpps = buildMap {
        putAll(currentState.topOpportunitiesByExchange)
        scannedMap.forEach { (ex, list) ->
          if (list.isNotEmpty()) put(ex, list)
        }
      }
      val scannerAlarms = MomentumAlertEvaluator.evaluateScannerOpportunities(
        opportunitiesByExchange = mergedOpps,
        activeExchange = currentState.selectedExchange,
        previousRsiByKey = previousRsiByKey,
        alertSettings = currentState.settings.alertSettings,
        dismissedAlarmKeys = currentState.dismissedAlarmKeys,
        nowMillis = nowMs,
      )
      mergedOpps.forEach { (ex, list) ->
        list.forEach { opp ->
          if (opp.rsi14.isFinite()) {
            previousRsiByKey["${ex.id}|${opp.symbol}"] = opp.rsi14
          }
        }
      }
      if (scannerAlarms.isNotEmpty()) {
        dispatchCriticalAlertsIfEligible(
          candidates = scannerAlarms,
          settings = currentState.settings,
          nowMillis = nowMs,
        )
      }
      _uiState.update { state ->
        val mergedAlarms = if (scannerAlarms.isNotEmpty()) {
          mergeMovementAlarms(state.marketMovementAlarms, scannerAlarms)
        } else {
          state.marketMovementAlarms
        }
        state.copy(
          topOpportunitiesByExchange = mergedOpps,
          lastScannerUpdatedMillis = if (scannedMap.values.any { it.isNotEmpty() }) nowMs else state.lastScannerUpdatedMillis,
          marketMovementAlarms = mergedAlarms,
          isScanningTopOpportunities = false,
        )
      }
    } catch (e: CancellationException) { throw e } catch (_: Exception) {
      _uiState.update { it.copy(isScanningTopOpportunities = false) }
    }
  }

  private suspend fun refreshFullMarketAltcoinScreener(
    exchange: Exchange,
    forceRefresh: Boolean = false,
  ) {
    _uiState.update { it.copy(isScanningFullMarket = true) }
    try {
      val scanRes = repository.scanFullExchangeAltcoins(
        exchange = exchange,
        settings = _uiState.value.settings,
        forceRefresh = forceRefresh,
      )
      scanRes.onSuccess { snapshot ->
        lastFullMarketScanMillis = System.currentTimeMillis()
        snapshot.opportunities.forEach { opp ->
          val key = "${exchange.id}|${opp.symbol}"
          if (opp.lastPrice.isFinite() && opp.lastPrice > 0.0) {
            livePricesByKey[key] = opp.lastPrice
            liveChange24hByKey[key] = opp.change24hPct
            rememberLivePriceFreshness(key, lastFullMarketScanMillis)
          }
          if (opp.bestBidPrice.isFinite() && opp.bestBidPrice > 0.0 && opp.bestAskPrice.isFinite() && opp.bestAskPrice > 0.0) {
            bestBidAskByKey[key] = opp.bestBidPrice to opp.bestAskPrice
          }
          if (opp.atr15mPct.isFinite() && opp.atr15mPct > 0.0) {
            atrPctByKey[key] = opp.atr15mPct
          }
        }
        _uiState.update { state ->
          val updatedMap = state.fullMarketScanByExchange + (exchange to snapshot)
          val botCfg = state.botState.config
          val botScan = updatedMap[botCfg.targetExchange]
          val decision = buildOrchestrationWithMultiSlot(
            botState = state.botState,
            scan = botScan,
            btcRegime = state.marketAnalysis?.marketRegime,
            liveStatus = state.liveApiStatusByExchange[botCfg.targetExchange],
          )
          enrichStateWithRiskAndSlots(
            state.copy(
              fullMarketScanByExchange = updatedMap,
              orchestratorDecision = decision,
              bestBidAskByKey = bestBidAskByKey.toMap(),
              isScanningFullMarket = false,
            ),
          )
        }
      }.onFailure {
        _uiState.update { it.copy(isScanningFullMarket = false) }
      }
    } catch (e: CancellationException) { throw e } catch (_: Exception) {
      _uiState.update { it.copy(isScanningFullMarket = false) }
    }
  }

  private suspend fun fetchFullMarketAnalysis(showSpinner: Boolean) {
    if (showSpinner) {
      _uiState.update { it.copy(isRefreshing = true) }
    }
    val snapshot = _uiState.value
    val requestedExchange = snapshot.selectedExchange
    val requestedPair = snapshot.selectedPair
    val feeProfile = snapshot.settings.feeProfileFor(requestedExchange, requestedPair)
    val result = repository.fetchLiveCandlesAndAnalyze(
      exchange = requestedExchange,
      symbol = requestedPair,
      macroTf = snapshot.selectedMacroTf,
      chartTf = snapshot.selectedChartTf,
      feeProfile = feeProfile,
    )

    // Discard stale response if user switched exchange/pair mid-flight
    val latestSelection = _uiState.value
    if (latestSelection.selectedExchange != requestedExchange || latestSelection.selectedPair != requestedPair) {
      return
    }

    result.onSuccess { (bundle, analysis) ->
      latestCandleBundle = bundle
      val mainKey = "${analysis.exchange.id}|${analysis.symbol}"
      livePricesByKey[mainKey] = analysis.price
      liveChange24hByKey[mainKey] = analysis.change24h
      rememberLivePriceFreshness(mainKey, bundle.ticker.fetchedAtMillis)
      lastCandleSyncMillis = System.currentTimeMillis()
      apiErrorRateBreaker.recordPublicCandleSuccess()
      syncCachedBestBidAsk(analysis.exchange, analysis.symbol)
      if (analysis.technicalBreakdown.atrPct.isFinite() && analysis.technicalBreakdown.atrPct > 0.0) {
        atrPctByKey[mainKey] = analysis.technicalBreakdown.atrPct
      }

      // Refresh any open positions belonging to other pairs/exchanges with fresh prices if bot has them
      val distinctOtherKeys = _uiState.value.botState.openPositions
        .map { it.exchange to it.pair }
        .distinct()
        .filter { (ex, pair) -> ex != analysis.exchange || pair != analysis.symbol }

      distinctOtherKeys.forEach { (ex, pair) ->
        repository.fetchLiveTicker(ex, pair).onSuccess { t ->
          val k = "${ex.id}|$pair"
          livePricesByKey[k] = t.lastPrice
          liveChange24hByKey[k] = t.change24hPct
          rememberLivePriceFreshness(k, t.fetchedAtMillis)
          syncCachedBestBidAsk(ex, pair)
        }
      }

      val botAnalysis = ensureBotMacroAnalysis(
        candidate = analysis,
        bundle = bundle,
        feeProfile = feeProfile,
      ) ?: repository.botAnalysisFor(
        bundle = bundle,
        chartTf = snapshot.selectedChartTf,
        feeProfile = feeProfile,
        previousAudited = analysis,
      )
      runBotCycleForBundle(bundle = bundle, analysis = botAnalysis)

      val directionalReport = withContext(Dispatchers.IO) {
        val snapNow = _uiState.value
        computePerAssetDirectionalReportFor(
          exchange = analysis.exchange,
          symbol = analysis.symbol,
          chartTf = snapNow.selectedChartTf,
          bundle = bundle,
          settings = snapNow.settings,
          botConfig = snapNow.botState.config,
        )
      }

      val nowAnalysisMs = System.currentTimeMillis()
      val stateSnapshot = _uiState.value
      val rsiKey = "${analysis.exchange.id}|${analysis.symbol}"
      val prevRsi = previousRsiByKey[rsiKey]
      val analysisAlarms = MomentumAlertEvaluator.evaluateAnalysisThresholds(
        analysis = analysis,
        previousRsi = prevRsi,
        alertSettings = stateSnapshot.settings.alertSettings,
        dismissedAlarmKeys = stateSnapshot.dismissedAlarmKeys,
        nowMillis = nowAnalysisMs,
      )
      if (analysis.technicalBreakdown.rsi14.isFinite()) {
        previousRsiByKey[rsiKey] = analysis.technicalBreakdown.rsi14
      }
      if (analysisAlarms.isNotEmpty()) {
        dispatchCriticalAlertsIfEligible(
          candidates = analysisAlarms,
          settings = stateSnapshot.settings,
          nowMillis = nowAnalysisMs,
        )
      }

      val monitoredBotPair = stateSnapshot.resolvedBotMonitorPair()
      val shouldSyncBotAdvisory = analysis.exchange == stateSnapshot.botState.config.targetExchange &&
        analysis.symbol == monitoredBotPair
      val syncedBotAdvisory = if (shouldSyncBotAdvisory) {
        latestBotAdvisoryBundle = bundle
        if (analysis.selectedMacroTf == BOT_MACRO_TIMEFRAME &&
          analysis.selectedChartTf == stateSnapshot.selectedBotChartTf
        ) {
          analysis
        } else {
          repository.botAnalysisFor(
            bundle = bundle,
            chartTf = stateSnapshot.selectedBotChartTf,
            feeProfile = feeProfile,
            previousAudited = analysis,
          )
        }
      } else {
        null
      }

      _uiState.update {
        val syncedBot = repository.paperBotEngine.updatePositionsWithLivePrices(
          botState = it.botState,
          livePricesByKey = livePricesByKey,
          settings = it.settings,
          bestBidAskByKey = bestBidAskByKey,
        )
        val mergedAlarms = if (analysisAlarms.isNotEmpty()) {
          mergeMovementAlarms(it.marketMovementAlarms, analysisAlarms)
        } else {
          it.marketMovementAlarms
        }
        val effectiveAnalysis = applyManualRrToAnalysis(analysis, it.settings) ?: analysis
        val next = enrichStateWithRiskAndSlots(
          it.copy(
            marketAnalysis = effectiveAnalysis,
            perAssetDirectionalReport = directionalReport ?: it.perAssetDirectionalReport,
            marketMovementAlarms = mergedAlarms,
            botAdvisoryAnalysis = syncedBotAdvisory ?: it.botAdvisoryAnalysis,
            customMarketMakerPlan = buildCustomPlanIfNeeded(effectiveAnalysis, it.marketMakerEntryPriceInput, it.settings),
            botState = syncedBot,
            livePricesSnapshot = livePricesByKey.toMap(),
            change24hByKey = liveChange24hByKey.toMap(),
            bestBidAskByKey = bestBidAskByKey.toMap(),
            portfolioLastUpdatedMillis = nowAnalysisMs,
            isInitialLoading = false,
            isRefreshing = false,
            marketError = null,
          ),
        )
        next.copy(
          botSignalDiagnostic = buildDiagnosticFor(next),
          botStrategyAdvisory = buildBotAdvisoryFor(next),
        )
      }
    }.onFailure { err ->
      apiErrorRateBreaker.recordPublicCandleFailure()
      val offline = !networkMonitor.refreshNow()
      _uiState.update {
        it.copy(
          isInternetConnected = !offline,
          isInitialLoading = false,
          isRefreshing = false,
          marketError = if (offline) {
            "Tidak ada koneksi internet. Bot tetap aktif & otomatis lanjut begitu internet kembali."
          } else {
            "Gagal memuat data live ${requestedExchange.displayName} ($requestedPair): ${err.localizedMessage ?: "Pastikan simbol terdaftar di bursa"}"
          },
        )
      }
    }
  }

  private suspend fun evaluateBackgroundBotPairsIfNeeded() {
    val snapshot = _uiState.value
    if (snapshot.executionConfig.isVpsCloud) return
    val bot = snapshot.botState
    if (!bot.isRunning) return
    val cfg = bot.config
    val lockedAltcoin = if (cfg.autoAltcoinMode) snapshot.orchestratorDecision.lockedPair else null
    val activeList = (cfg.activePairs + listOfNotNull(lockedAltcoin)).distinct()
    if (activeList.isEmpty()) return

    val candidatePairs = if (cfg.targetExchange == snapshot.selectedExchange) {
      activeList.filter { it != snapshot.selectedPair }
    } else {
      activeList
    }
    if (candidatePairs.isEmpty()) return

    val pairToScan = if (lockedAltcoin != null && lockedAltcoin in candidatePairs && (backgroundPairScanIndex % 2 == 0)) {
      backgroundPairScanIndex = (backgroundPairScanIndex + 1) % candidatePairs.size
      lockedAltcoin
    } else {
      val p = candidatePairs[backgroundPairScanIndex % candidatePairs.size]
      backgroundPairScanIndex = (backgroundPairScanIndex + 1) % candidatePairs.size
      p
    }

    val feeProfile = snapshot.settings.feeProfileFor(cfg.targetExchange, pairToScan)
    val bgResult = repository.fetchLiveCandlesAndAnalyze(
      exchange = cfg.targetExchange,
      symbol = pairToScan,
      macroTf = BOT_MACRO_TIMEFRAME,
      chartTf = snapshot.selectedChartTf,
      feeProfile = feeProfile,
    )
    bgResult.onSuccess { (bundle, analysis) ->
      val key = "${analysis.exchange.id}|${analysis.symbol}"
      livePricesByKey[key] = analysis.price
      liveChange24hByKey[key] = analysis.change24h
      rememberLivePriceFreshness(key, bundle.ticker.fetchedAtMillis)
      syncCachedBestBidAsk(analysis.exchange, analysis.symbol)
      if (analysis.technicalBreakdown.atrPct.isFinite() && analysis.technicalBreakdown.atrPct > 0.0) {
        atrPctByKey[key] = analysis.technicalBreakdown.atrPct
      }
      runBotCycleForBundle(bundle = bundle, analysis = analysis)
      _uiState.update {
        val syncedBot = repository.paperBotEngine.updatePositionsWithLivePrices(
          botState = it.botState,
          livePricesByKey = livePricesByKey,
          settings = it.settings,
          bestBidAskByKey = bestBidAskByKey,
        )
        enrichStateWithRiskAndSlots(
          it.copy(
            botState = syncedBot,
            livePricesSnapshot = livePricesByKey.toMap(),
            change24hByKey = liveChange24hByKey.toMap(),
            bestBidAskByKey = bestBidAskByKey.toMap(),
            portfolioLastUpdatedMillis = System.currentTimeMillis(),
          ),
        )
      }
    }
  }

  private suspend fun runBotCycleForBundle(
    bundle: ExchangeCandleBundle,
    analysis: MarketAnalysisState,
  ): BotState {
    if (_uiState.value.executionConfig.isVpsCloud) {
      return _uiState.value.botState
    }
    val scanSnap = _uiState.value.fullMarketScanByExchange[analysis.exchange]
    val botFeeProfile = _uiState.value.settings.feeProfileFor(bundle.ticker.exchange, bundle.ticker.symbol)
    val botAnalysis = ensureBotMacroAnalysis(
      candidate = analysis,
      bundle = bundle,
      feeProfile = botFeeProfile,
    ) ?: repository.botAnalysisFor(
      bundle = bundle,
      chartTf = analysis.selectedChartTf,
      feeProfile = botFeeProfile,
      previousAudited = analysis,
    )
    refreshDrawdownFromCurrentEquity()
    persistSafetyStateIfChanged()
    val paperSafety = evaluateNewBuySafety()
    var finalBot = botMutationMutex.withLock {
      val currentBot = _uiState.value.botState
      val settings = _uiState.value.settings
      val breakerPairs = computeCatastrophicBreakerPairs(currentBot)
      val (evaluatedPaperBot, paperMutated) = withContext(Dispatchers.Default) {
        repository.paperBotEngine.evaluateBotWithRealMarket(
          currentState = currentBot,
          analysis = botAnalysis,
          shortTermCandles = bundle.shortTermCandles,
          longTermCandles = bundle.longTermCandles,
          livePricesByKey = livePricesByKey,
          settings = settings,
          atrPctByKey = atrPctByKey,
          scanSnapshot = scanSnap,
          bestBidAskByKey = bestBidAskByKey,
          catastrophicBreakerPairs = breakerPairs,
          newEntryBlockReason = paperSafety.blockReasonForUi,
        )
      }
      if (paperMutated) {
        repository.saveBotState(evaluatedPaperBot)
        _uiState.update { state ->
          val downtrendDecision = evaluateDowntrendDecisionForBundle(
            exchange = evaluatedPaperBot.config.targetExchange,
            symbol = botAnalysis.symbol,
            bundle = bundle,
            scan = state.fullMarketScanByExchange[evaluatedPaperBot.config.targetExchange],
            settings = state.settings,
          )
          val updatedDecision = buildOrchestrationWithMultiSlot(
            botState = evaluatedPaperBot,
            scan = state.fullMarketScanByExchange[evaluatedPaperBot.config.targetExchange],
            btcRegime = botAnalysis.marketRegime,
            liveStatus = state.liveApiStatusByExchange[evaluatedPaperBot.config.targetExchange],
            downtrendDecision = downtrendDecision,
          )
          enrichStateWithRiskAndSlots(
            state.copy(
              botState = evaluatedPaperBot,
              orchestratorDecision = updatedDecision,
            ),
          )
        }
      }
      evaluatedPaperBot
    }

    if (finalBot.isRunning && finalBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
      finalBot = evaluateLiveSpotBotCycle(
        analysis = botAnalysis,
        bundle = bundle,
      )
    }

    persistSafetyStateIfChanged()
    return finalBot
  }

  private suspend fun processOpenPositionExitsFromLivePrices() {
    val snapshot = _uiState.value.botState
    val hasLivePositions = snapshot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
      snapshot.openPositions.any { it.isLiveOrder }
    // [K3] Never skip local exit evaluation while live_spot positions remain open.
    if (_uiState.value.executionConfig.isVpsCloud && !hasLivePositions) return
    if ((!snapshot.isRunning && !hasLivePositions) || snapshot.openPositions.isEmpty()) return
    // [T3] Record position-evaluation heartbeat so ForegroundService watchdog can detect stalls.
    lastPositionEvalHeartbeatMillis = System.currentTimeMillis()

    if (snapshot.executionMode == BotExecutionMode.PAPER_SIMULATION) {
      botMutationMutex.withLock {
        val currentBot = _uiState.value.botState
        val settings = _uiState.value.settings
        val breakerPairs = computeCatastrophicBreakerPairs(currentBot)
        val (evaluated, mutated) = repository.paperBotEngine.evaluatePaperExitsOnly(
          currentState = currentBot,
          livePricesByKey = livePricesByKey,
          settings = settings,
          atrPctByKey = atrPctByKey,
          bestBidAskByKey = bestBidAskByKey,
          catastrophicBreakerPairs = breakerPairs,
          d1DirectionByKey = d1DirectionMapFromUi(_uiState.value),
        )
        if (mutated) {
          repository.saveBotState(evaluated)
          _uiState.update { enrichStateWithRiskAndSlots(it.copy(botState = evaluated)) }
        }
      }
    } else if (hasLivePositions) {
      evaluateLiveSpotExitsOnly()
    }
  }

  private suspend fun evaluateLiveSpotExitsOnly() {
    liveOrderExecutionMutex.withLock {
      val working = _uiState.value.botState
      val hasLivePositions = working.openPositions.any { it.isLiveOrder }
      if ((!working.isRunning && !hasLivePositions) || working.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) return@withLock
      lastPositionEvalHeartbeatMillis = System.currentTimeMillis()
      val exits = repository.paperBotEngine.findLiveExitCandidates(
        botState = working,
        atrPctByKey = atrPctByKey,
        settings = _uiState.value.settings,
        bestBidAskByKey = bestBidAskByKey,
        catastrophicBreakerPairs = computeCatastrophicBreakerPairs(working),
        d1DirectionByKey = d1DirectionMapFromUi(_uiState.value),
      )
      if (exits.isEmpty()) return@withLock
      val refreshedExchanges = executeLiveExitsInternal(exits)
      val primaryQuote = exits.firstOrNull()?.first?.let { it.exchange.quoteCurrencyForPair(it.pair) }
      refreshBalancesForExchanges(refreshedExchanges, primaryQuote)
    }
  }

  private suspend fun recordLiveSellFailure(
    posId: String,
    exchange: Exchange,
    pair: String,
    errorMessage: String,
    qtyMismatch: Boolean = false,
  ): com.example.model.OpenPosition? {
    var result: com.example.model.OpenPosition? = null
    botMutationMutex.withLock {
      val latest = _uiState.value.botState
      val now = System.currentTimeMillis()
      val positions = latest.openPositions.map { p ->
        if (p.id != posId) {
          p
        } else {
          val count = p.sellFailureCount + 1
          val exhausted = qtyMismatch || ExitFailurePolicy.isExhausted(count)
          val updated = p.copy(
            sellFailureCount = count,
            lastSellFailureAtMillis = now,
            nextSellRetryAtMillis = if (exhausted) Long.MAX_VALUE else ExitFailurePolicy.nextRetryAtMillis(now, count),
            sellRetryExhausted = exhausted,
            lastSellError = errorMessage,
            qtyMismatch = qtyMismatch || p.qtyMismatch,
          )
          result = updated
          updated
        }
      }
      val errLog = ExecutionLog(
        id = "log-${System.nanoTime()}",
        timestamp = CurrencyFormatter.formatWibTimestamp(now),
        exchange = exchange,
        pair = pair,
        action = if (qtyMismatch) "QTY_MISMATCH" else "LIVE SELL ERROR",
        detailId = errorMessage,
        feeAmount = 0.0,
        taxAmount = 0.0,
        price = 0.0,
        status = LogStatus.WARNING,
        isLiveOrder = true,
      )
      val updated = latest.copy(
        openPositions = positions,
        errorLogs = (listOf(errLog) + latest.errorLogs).take(200),
      )
      repository.saveBotState(updated)
      _uiState.update { it.copy(botState = updated) }
    }
    if (qtyMismatch) {
      LiveGuardAlertNotifier.dispatchIfEligible(
        context = getApplication(),
        executionMode = _uiState.value.botState.executionMode,
        reason = LiveGuardAlertPolicy.Reason.POSITION_MISMATCH,
        detail = "POSITION_MISMATCH $pair: $errorMessage",
      )
    }
    return result
  }

  private suspend fun executeLiveExitsInternal(
    exits: List<Triple<com.example.model.OpenPosition, String, LogStatus>>,
  ): Set<Exchange> {
    val settings = _uiState.value.settings
    val exchangesToRefreshBalance = mutableSetOf<Exchange>()
    val breakerPairs = computeCatastrophicBreakerPairs(_uiState.value.botState)
    for ((pos, actionLabel, logStatus) in exits) {
      if (pos.sellRetryExhausted) continue
      if (System.currentTimeMillis() < pos.nextSellRetryAtMillis) continue
      val creds = credentialStore.getCredentials(pos.exchange) ?: continue
      if (!isExchangeVerifiedTradeOnly(pos.exchange)) continue

      val feeProfile = settings.feeProfileFor(pos.exchange, pos.pair)
      val key = "${pos.exchange.id}|${pos.pair}"
      val bidAsk = bestBidAskByKey[key]
      val refBid = bidAsk?.first ?: pos.bestBidPrice.takeIf { it > 0.0 } ?: pos.currentPrice
      val costEval = repository.paperBotEngine.costGuard.evaluateExitPermission(
        position = pos,
        bestBidPrice = refBid,
        feeProfile = feeProfile,
        isCatastrophicCircuitBreakerTriggered = key in breakerPairs,
      )
      if (!costEval.allowed) {
        continue
      }
      // Open BUY Antri levels must never fill after this position is sold.
      releaseLocalMakerPendingsIfNeeded()
      val openBuyLevels = PendingOrderReconciler.pendingOrdersToCancelForClose(
        _uiState.value.botState.pendingOrders,
        pos.exchange,
        pos.pair,
      ).filter { it.side.equals("BUY", ignoreCase = true) }
      if (openBuyLevels.isNotEmpty()) {
        val cancelResults = openBuyLevels.map { p ->
          p.clientOrderId to try {
            repository.liveSpotTradingClient.cancelSpotOrder(
              credentials = creds,
              pair = p.pair,
              clientOrderId = p.clientOrderId,
              side = p.side,
              openCoinQty = p.sentCoinQty,
              openQuoteAmount = p.sentQuoteAmount,
              executionMode = _uiState.value.botState.executionMode,
            )
          } catch (_: Exception) {
            apiErrorRateBreaker.recordPrivateFailure()
            null
          }
        }
        val buyCancelGate = com.example.data.bot.MarketSellGate.decide(cancelResults)
        if (!buyCancelGate.canSell) {
          _uiState.update {
            it.copy(snackbarMessage = "Auto-SELL ${pos.pair} ditunda: ${buyCancelGate.reason}")
          }
          continue
        }
        botMutationMutex.withLock {
          val latest = _uiState.value.botState
          val applied = PendingOrderReconciler.applyCancelResults(latest, cancelResults)
          repository.saveBotState(applied.state)
          _uiState.update { it.copy(botState = applied.state) }
        }
      }
      val quote = pos.exchange.quoteCurrencyForPair(pos.pair)
      val freshStatus = _uiState.value.liveApiStatusByExchange[pos.exchange]
        ?: runCatching {
          repository.liveSpotTradingClient.verifyAndFetchBalance(
            credentials = creds,
            confirmedNoWithdrawScope = true,
            quoteCurrency = quote,
          )
        }.getOrNull()?.also { st ->
          _uiState.update {
            it.copy(liveApiStatusByExchange = it.liveApiStatusByExchange + (pos.exchange to st))
          }
        }
      val baseAsset = pos.pair.substringBefore('/')
      val freeBase = freshStatus?.spotHoldings
        ?.firstOrNull { it.asset.equals(baseAsset, ignoreCase = true) }
        ?.freeQty ?: 0.0
      val minSellQty = CapitalAmmoGuard.minimumOrderFor(pos.exchange, quote) /
        (costEval.referenceBidOrAskPrice.takeIf { it.isFinite() && it > 0.0 }
          ?: pos.currentPrice.coerceAtLeast(1e-9))
      val safeSell = ExitFailurePolicy.resolveSafeSellQty(
        acquiredCoinQty = pos.acquiredCoinQty,
        freeBaseQty = freeBase,
        minQty = minSellQty,
      )
      if (safeSell.isQtyMismatch) {
        recordLiveSellFailure(
          posId = pos.id,
          exchange = pos.exchange,
          pair = pos.pair,
          errorMessage = "QTY_MISMATCH: ${safeSell.reason}",
          qtyMismatch = true,
        )
        continue
      }
      val autoBidAsk = bestBidAskByKey["${pos.exchange.id}|${pos.pair}"]
      val makerAutoExit = makerLimitOrMarket(
        credentials = creds,
        persist = { candidate -> botMutationMutex.withLock { runCatching { repository.saveBotState(candidate) }.isSuccess } },
        state = _uiState.value.botState,
        exchange = pos.exchange,
        pair = pos.pair,
        side = MakerOrderSide.SELL,
        coinQty = safeSell.qty,
        bestBid = autoBidAsk?.first ?: pos.currentPrice,
        bestAsk = autoBidAsk?.second ?: pos.currentPrice,
        minProfitableExit = costEval.minProfitableExitPrice,
        passesNetFloor = true,
        feePct = feeProfile.sellFeePct,
        taxPct = feeProfile.sellTaxPct,
      )
      if (makerAutoExit !is MakerLimitExecution.UseMarket) {
        if (makerAutoExit is MakerLimitExecution.Submitted) {
          _uiState.update {
            it.copy(
              botState = makerAutoExit.state,
              snackbarMessage = "Maker limit SELL ${pos.pair} menunggu fill (#${makerAutoExit.placement.orderId}).",
            )
          }
        } else {
          val blocked = makerAutoExit as MakerLimitExecution.Blocked
          _uiState.update {
            it.copy(snackbarMessage = "Maker limit SELL ${pos.pair} tidak dikirim. ${blocked.userMessage}")
          }
        }
        continue
      }
      val intent = prepareAndPersistOrderIntent(
        exchange = pos.exchange,
        pair = pos.pair,
        side = "SELL",
        sentQuoteAmount = 0.0,
        sentCoinQty = safeSell.qty,
        positionId = pos.id,
        safetyIntent = null,
        pathTag = "AUTO_LIVE_EXIT",
      ) ?: continue
      try {
        val dustRules = liveSellDustRules(pos.exchange, pos.pair)
        val sellRes = repository.liveSpotTradingClient.placeSpotSell(
          credentials = creds,
          pair = pos.pair,
          coinQuantity = safeSell.qty,
          referencePrice = pos.currentPrice,
          feePct = feeProfile.sellFeePct,
          taxPct = feeProfile.sellTaxPct,
          executionMode = _uiState.value.botState.executionMode,
          referenceTimestampMs = referenceTimestampMsFor(pos.exchange, pos.pair),
          bestBidPrice = bestBidAskByKey["${pos.exchange.id}|${pos.pair}"]?.first ?: 0.0,
          bestAskPrice = bestBidAskByKey["${pos.exchange.id}|${pos.pair}"]?.second ?: 0.0,
          clientOrderIdOverride = intent.clientOrderId,
        )
        exchangesToRefreshBalance += pos.exchange
        botMutationMutex.withLock {
          val latest = repository.paperBotEngine.updatePositionsWithLivePrices(
            _uiState.value.botState,
            livePricesByKey,
            _uiState.value.settings,
          )
          val recorded = repository.paperBotEngine.recordLiveSellExecution(
            currentState = latest,
            positionId = pos.id,
            result = sellRes,
            actionLabel = actionLabel,
            status = logStatus,
            stepSize = dustRules.first,
            minNotional = dustRules.second,
          )
          val recordedCleared = clearSubmittingOrder(recorded, intent.clientOrderId)
          val updated = recordedCleared.copy(
            openPositions = recordedCleared.openPositions.map { p ->
              if (p.id == pos.id) {
                p.copy(
                  sellFailureCount = 0,
                  lastSellFailureAtMillis = 0L,
                  nextSellRetryAtMillis = 0L,
                  sellRetryExhausted = false,
                  lastSellError = "",
                  qtyMismatch = false,
                )
              } else {
                p
              }
            },
          )
          val persist = persistLiveSellOutcome(
            recordedState = updated,
            exchange = pos.exchange,
            pair = pos.pair,
            positionId = pos.id,
            result = sellRes,
            save = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
          )
          _uiState.update {
            it.copy(
              botState = persist.state,
              snackbarMessage = if (!persist.saved) {
                "Order SELL ${pos.pair} sukses di bursa, tetapi state gagal disimpan. Retry SELL diblokir sampai rekonsiliasi."
              } else {
                it.snackbarMessage
              },
            )
          }
        }
      } catch (secErr: SecurityException) {
        clearSubmittingAfterRejection(intent.clientOrderId)
        handleSecurityViolation(pos.exchange, secErr)
        return exchangesToRefreshBalance
      } catch (e: CancellationException) {
        throw e
      } catch (amb: AmbiguousOrderException) {
        botMutationMutex.withLock {
          val base = if (amb.clientOrderId != intent.clientOrderId) {
            clearSubmittingOrder(_uiState.value.botState, intent.clientOrderId)
          } else {
            _uiState.value.botState
          }
          val marked = base.markPendingReconcile(
            exchange = pos.exchange,
            pair = pos.pair,
            clientOrderId = amb.clientOrderId.ifBlank { intent.clientOrderId },
            side = "SELL",
            markPosition = true,
            sentQuoteAmount = 0.0,
            sentCoinQty = pos.acquiredCoinQty,
          )
          repository.saveBotState(marked)
          _uiState.update {
            it.copy(
              botState = marked,
              snackbarMessage = "Status SELL ${amb.clientOrderId} ambigu · PENDING_RECONCILE. Auto-exit dijeda sampai rekonsiliasi.",
            )
          }
        }
        val failed = recordLiveSellFailure(
          posId = pos.id,
          exchange = pos.exchange,
          pair = pos.pair,
          errorMessage = "Ambiguous ${amb.clientOrderId}: ${amb.message ?: "status tidak pasti"}",
        )
        if (failed?.sellRetryExhausted == true) {
          CriticalAlertNotifier.dispatchCriticalSellFailure(
            context = getApplication(),
            exchange = pos.exchange,
            pair = pos.pair,
            reason = failed.lastSellError,
            manualAction = "Rekonsiliasi order di bursa lalu tutup posisi manual jika perlu.",
          )
        }
      } catch (err: Exception) {
        if (isExplicitPrePostOrExchangeRejection(err)) {
          clearSubmittingAfterRejection(intent.clientOrderId)
        } else {
          promoteSubmittingToPendingReconcile(
            exchange = pos.exchange,
            pair = pos.pair,
            clientOrderId = intent.clientOrderId,
            side = "SELL",
            markPosition = true,
            sentQuoteAmount = 0.0,
            sentCoinQty = safeSell.qty,
            positionId = pos.id,
          )
        }
        val failed = recordLiveSellFailure(
          posId = pos.id,
          exchange = pos.exchange,
          pair = pos.pair,
          errorMessage = err.localizedMessage ?: "Gagal kirim order jual Spot",
        )
        if (failed?.sellRetryExhausted == true) {
          CriticalAlertNotifier.dispatchCriticalSellFailure(
            context = getApplication(),
            exchange = pos.exchange,
            pair = pos.pair,
            reason = failed.lastSellError,
            manualAction = "Cek saldo bebas & order di bursa, lalu tutup posisi manual atau rekonsiliasi.",
          )
        }
      }
    }
    return exchangesToRefreshBalance
  }

  private suspend fun refreshBalancesForExchanges(
    exchanges: Set<Exchange>,
    preferredQuote: String? = null,
  ) {
    for (ex in exchanges) {
      val creds = credentialStore.getCredentials(ex) ?: continue
      val quote = preferredQuote ?: ex.quoteCurrency
      runCatching {
        repository.liveSpotTradingClient.verifyAndFetchBalance(
          credentials = creds,
          confirmedNoWithdrawScope = true,
          quoteCurrency = quote,
        )
      }.onSuccess { updatedStatus ->
        _uiState.update { state ->
          state.copy(
            liveApiStatusByExchange = state.liveApiStatusByExchange + (ex to updatedStatus),
            portfolioLastUpdatedMillis = System.currentTimeMillis(),
          )
        }
      }
    }
  }

  private suspend fun evaluateLiveSpotBotCycle(
    analysis: MarketAnalysisState,
    bundle: ExchangeCandleBundle,
  ): BotState {
    return liveOrderExecutionMutex.withLock {
      var workingState = _uiState.value.botState
      if (!workingState.isRunning || workingState.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
        return@withLock workingState
      }
      val settings = _uiState.value.settings
      val exchangesToRefreshBalance = mutableSetOf<Exchange>()

      // 1. Execute TP / Auto-BEP / Trailing Stop / Emergency Guard SELL inside Spot Account
      val exits = repository.paperBotEngine.findLiveExitCandidates(
        botState = workingState,
        atrPctByKey = atrPctByKey,
        settings = settings,
        bestBidAskByKey = bestBidAskByKey,
        catastrophicBreakerPairs = computeCatastrophicBreakerPairs(workingState),
        d1DirectionByKey = d1DirectionMapFromUi(_uiState.value),
      )
      exchangesToRefreshBalance += executeLiveExitsInternal(exits)

      // 1b. Live Spot Safety Orders SO2-4 for already-open positions (fail-closed).
      val soCandidateIds = _uiState.value.botState.openPositions
        .filter { it.isLiveOrder && it.exchange == _uiState.value.botState.config.targetExchange }
        .map { it.id }
      for (id in soCandidateIds) {
        if (executeLiveSafetyOrderIfEligible(id)) break
      }

      // 2. Evaluate new BUY signal on target exchange (Trade-Only inside Spot Account)
      val latestBot = _uiState.value.botState
      val cfg = latestBot.config
      val scanSnap = _uiState.value.fullMarketScanByExchange[cfg.targetExchange]
      val liveOpenPositions = latestBot.openPositions.filter { it.isLiveOrder }
      val apiStatusForSlot = _uiState.value.liveApiStatusByExchange[cfg.targetExchange]
      val downtrendDecision = evaluateDowntrendDecisionForBundle(
        exchange = cfg.targetExchange,
        symbol = analysis.symbol,
        bundle = bundle,
        scan = scanSnap,
        settings = settings,
      )
      val orchDecision = buildOrchestrationWithMultiSlot(
        botState = latestBot,
        scan = scanSnap,
        btcRegime = analysis.marketRegime,
        liveStatus = apiStatusForSlot,
        downtrendDecision = downtrendDecision,
      )
      val activePolicySnap = _uiState.value.policySnapshotsByExchange[analysis.exchange]
      val blockedByPolicy = activePolicySnap != null &&
        activePolicySnap.pair.equals(analysis.symbol, ignoreCase = true) &&
        (activePolicySnap.isSuspendedOrMaintenance || !activePolicySnap.isSpotTradingAllowed)
      val isPairTargeted = (analysis.symbol in cfg.activePairs) ||
        (cfg.autoAltcoinMode && orchDecision.lockedPair?.equals(analysis.symbol, ignoreCase = true) == true)

      if (latestBot.isRunning &&
        latestBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
        analysis.exchange == cfg.targetExchange &&
        isPairTargeted &&
        !blockedByPolicy &&
        !orchDecision.shouldPauseBot
      ) {
        val alreadyOpen = PositionRecoveryManager().isPairBlockedForNewEntry(
          botState = latestBot,
          exchange = analysis.exchange,
          pair = analysis.symbol,
        )
        val liveOpenCount = liveOpenPositions.size
        val effectiveLiveMaxPositions = if (cfg.autoAltcoinMode) {
          (orchDecision.slotAllocationPlan?.maxConcurrentSlots ?: 1).coerceAtLeast(1)
        } else {
          cfg.maxOpenPositions
        }
        val lockedByPendingFvgOtherPair = cfg.autoAltcoinMode &&
          latestBot.pendingFvgOrders.isNotEmpty() &&
          latestBot.pendingFvgOrders.none { it.pair.equals(analysis.symbol, ignoreCase = true) }

        val resolvedLiveEntry = BearishEntryGate.resolveEntryCandlesWithTimeframe(cfg.entryTimeframe, bundle.shortTermCandles)
        val evalCandlesForCooldown = resolvedLiveEntry.candles
        val nowLiveMs = System.currentTimeMillis()
        val latestClosedCandleTsSec = latestClosedCandleTimestampSec(
          candles = evalCandlesForCooldown,
          timeframeDurationSec = resolvedLiveEntry.timeframe.durationSec,
          nowMillis = nowLiveMs,
        )
        val inLiveExitCooldown = latestBot.isPairInExitCooldown(
          exchange = analysis.exchange,
          pair = analysis.symbol,
          isLive = true,
          nowMillis = nowLiveMs,
          latestClosedCandleTsSec = latestClosedCandleTsSec,
        )

        if (!alreadyOpen && !lockedByPendingFvgOtherPair && !inLiveExitCooldown && liveOpenCount < effectiveLiveMaxPositions) {
          val h4Trend = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.H4 }
          val d1Trend = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.D1 }

          val signal = repository.indicatorEngine.evaluateStrategySignal(
            strategy = cfg.strategy,
            analysis = analysis,
            shortTermCandles = bundle.shortTermCandles,
            longTermCandles = bundle.longTermCandles,
            nowSec = nowLiveMs / 1000L,
          )
          StructuredLogger.log(
            StructuredLogger.Event.SIGNAL_EVALUATED,
            StructuredLogger.newCorrelationId(),
            mapOf(
              "pair" to analysis.symbol,
              "triggered" to signal.triggered,
              "strategy" to cfg.strategy.id,
            ),
          )

          val bearishEntryGate = BearishEntryGate.evaluate(
            analysis = analysis,
            evalCandles = resolvedLiveEntry.candles,
            shortTermCandles = bundle.shortTermCandles,
            config = cfg,
            settings = settings,
            indicatorEngine = repository.indicatorEngine,
            pairAllowedByOrchestrator = repository.adaptiveOrchestrator.isPairAllowedToBypassBtcBearishLock(
              config = cfg,
              symbol = analysis.symbol,
              scanSnapshot = scanSnap,
            ),
            resolvedTimeframe = resolvedLiveEntry.timeframe,
            nowSec = nowLiveMs / 1000L,
          )
          val bearishRegimeLocked = bearishEntryGate.isBlocked

          val feeProfileCheck = settings.feeProfileFor(cfg.targetExchange, analysis.symbol)
          val (resistanceTf, resistanceCandles) = resolveClosedResistanceInput(bundle.shortTermCandles)
          val passesNetFloor = if (requiresLiveCostGate(cfg.autoAltcoinMode)) {
            val oppPasses = orchDecision.lockedOpportunity?.passesNetProfitFloor ?: true
            oppPasses && repository.paperBotEngine.passesDynamicNetProfitFloor(
              entryPrice = analysis.price,
              takeProfitPct = cfg.takeProfitPercent,
              feeProfile = feeProfileCheck,
              resistanceCandles = resistanceCandles,
              timeframeDurationSec = resistanceTf.durationSec,
              nowSec = nowLiveMs / 1000L,
            )
          } else {
            true
          }
          val lockedOpp = orchDecision.lockedOpportunity
          val spreadBlockedPathA = cfg.autoAltcoinMode &&
            lockedOpp != null &&
            lockedOpp.symbol.equals(analysis.symbol, ignoreCase = true) &&
            lockedOpp.recommendedStrategy in setOf(ScalpingStrategy.MOMENTUM_IMPULSE, ScalpingStrategy.EMA_PULLBACK_TREND) &&
            !lockedOpp.isPathAMarketSpreadValid
          val macroBlocked = liveMacroBlocked(
            bearishGateBlocked = bearishRegimeLocked,
            h4Down = h4Trend?.direction == MacroDirection.DOWNTREND,
            d1Down = d1Trend?.direction == MacroDirection.DOWNTREND,
            macroGuardrailEnabled = cfg.macroGuardrailEnabled,
          )
          if (!macroBlocked && passesNetFloor && !spreadBlockedPathA && signal.triggered) {
            refreshDrawdownFromCurrentEquity()
            val liveSafety = evaluateNewBuySafety()
            if (!liveSafety.allowed) {
              StructuredLogger.log(
                StructuredLogger.Event.ENTRY_BLOCKED,
                StructuredLogger.newCorrelationId(),
                mapOf("path" to "LIVE_AUTO_BUY", "pair" to analysis.symbol, "reason" to liveSafety.reasonCode),
              )
              maybeDispatchLiveGuardForGate(liveSafety)
            }
            val creds = credentialStore.getCredentials(cfg.targetExchange)
            val apiStatus = _uiState.value.liveApiStatusByExchange[cfg.targetExchange]
            val pairQuote = cfg.targetExchange.quoteCurrencyForPair(analysis.symbol)
            val availQuote = availableSpotQuoteBalance(apiStatus, pairQuote)
            val liveEntryCapital = resolveLiveEntryCapital(
              cfg = cfg,
              slotPlan = orchDecision.slotAllocationPlan,
              botState = latestBot,
              freeCash = (availQuote - latestBot.reservedQuoteFor(cfg.targetExchange, pairQuote)).coerceAtLeast(0.0),
              quote = pairQuote,
            )
            val riskGate = BotRiskEvaluator.evaluateEntryRiskGate(
              botState = latestBot,
              pair = analysis.symbol,
              liveAvailableQuoteBalance = availQuote,
            )
            if (!riskGate.allowed) {
              val actionTag = "LIVE RISK GUARD (${riskGate.reasonCode})"
              val alreadyLogged = latestBot.executionLogs.firstOrNull { it.isLiveOrder }?.let {
                it.pair == analysis.symbol && it.action == actionTag
              } == true
              if (!alreadyLogged) {
                val guardLog = ExecutionLog(
                  id = "log-${System.nanoTime()}",
                  timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
                  exchange = analysis.exchange,
                  pair = analysis.symbol,
                  action = actionTag,
                  detailId = riskGate.reasonDetail,
                  feeAmount = 0.0,
                  taxAmount = 0.0,
                  price = analysis.price,
                  status = LogStatus.SKIPPED,
                  isLiveOrder = true,
                )
                botMutationMutex.withLock {
                  val fresh = _uiState.value.botState
                  workingState = fresh.copy(executionLogs = (listOf(guardLog) + fresh.executionLogs).take(40))
                  repository.saveBotState(workingState)
                  _uiState.update { it.copy(botState = workingState) }
                }
              }
            } else if (liveSafety.allowed &&
              creds != null &&
              isExchangeVerifiedTradeOnly(cfg.targetExchange) &&
              apiStatus != null &&
              availQuote >= liveEntryCapital
            ) {
              val feeProfile = settings.feeProfileFor(cfg.targetExchange, analysis.symbol)
              val entryBidAsk = bestBidAskByKey["${cfg.targetExchange.id}|${analysis.symbol}"]
              val entryRef = entryBidAsk?.first?.takeIf { it.isFinite() && it > 0.0 } ?: analysis.price
              StructuredLogger.log(
                StructuredLogger.Event.ORDER_SUBMIT,
                StructuredLogger.newCorrelationId(),
                mapOf("path" to "LIVE_AUTO_BUY", "pair" to analysis.symbol, "side" to "BUY"),
              )
              val makerEntry = makerLimitOrMarket(
                credentials = creds,
                persist = { candidate -> botMutationMutex.withLock { runCatching { repository.saveBotState(candidate) }.isSuccess } },
                state = _uiState.value.botState,
                exchange = cfg.targetExchange,
                pair = analysis.symbol,
                side = MakerOrderSide.BUY,
                coinQty = liveEntryCapital / entryRef.coerceAtLeast(1e-9),
                bestBid = entryBidAsk?.first ?: 0.0,
                bestAsk = entryBidAsk?.second ?: 0.0,
                minProfitableExit = 0.0,
                passesNetFloor = repository.paperBotEngine.passesDynamicNetProfitFloor(
                  entryPrice = entryRef,
                  takeProfitPct = cfg.takeProfitPercent,
                  feeProfile = feeProfile,
                  resistanceCandles = resistanceCandles,
                  timeframeDurationSec = resistanceTf.durationSec,
                  nowSec = nowLiveMs / 1000L,
                ),
                feePct = feeProfile.buyFeePct,
                taxPct = feeProfile.buyTaxPct,
              )
              if (makerEntry !is MakerLimitExecution.UseMarket) {
                if (makerEntry is MakerLimitExecution.Submitted) {
                  _uiState.update {
                    it.copy(
                      botState = makerEntry.state,
                      snackbarMessage = "Maker limit BUY ${analysis.symbol} menunggu fill (#${makerEntry.placement.orderId}).",
                    )
                  }
                } else {
                  val blocked = makerEntry as MakerLimitExecution.Blocked
                  _uiState.update {
                    it.copy(snackbarMessage = "Maker limit BUY ${analysis.symbol} tidak dikirim. ${blocked.userMessage}")
                  }
                }
                return@withLock _uiState.value.botState
              }
              if (!LiveRefPricePolicy.isValid(analysis.price)) {
                _uiState.update { it.copy(snackbarMessage = LiveRefPricePolicy.REJECT_MESSAGE) }
                return@withLock _uiState.value.botState
              }
              val intent = prepareAndPersistOrderIntent(
                exchange = cfg.targetExchange,
                pair = analysis.symbol,
                side = "BUY",
                sentQuoteAmount = liveEntryCapital,
                sentCoinQty = 0.0,
                safetyIntent = NewEntrySafetyGate.Intent.NEW_BUY,
                pathTag = "LIVE_AUTO_BUY",
                refPrice = analysis.price,
              ) ?: return@withLock _uiState.value.botState
              try {
                val buyRes = repository.liveSpotTradingClient.placeSpotBuy(
                  credentials = creds,
                  pair = analysis.symbol,
                  quoteAmount = liveEntryCapital,
                  referencePrice = analysis.price,
                  feePct = feeProfile.buyFeePct,
                  taxPct = feeProfile.buyTaxPct,
                  executionMode = _uiState.value.botState.executionMode,
                  referenceTimestampMs = referenceTimestampMsFor(cfg.targetExchange, analysis.symbol),
                  bestBidPrice = bestBidAskByKey["${cfg.targetExchange.id}|${analysis.symbol}"]?.first ?: 0.0,
                  bestAskPrice = bestBidAskByKey["${cfg.targetExchange.id}|${analysis.symbol}"]?.second ?: 0.0,
                  clientOrderIdOverride = intent.clientOrderId,
                )
                apiErrorRateBreaker.recordPrivateSuccess()
                exchangesToRefreshBalance += cfg.targetExchange
                botMutationMutex.withLock {
                  val executed = repository.paperBotEngine.recordLiveBuyExecution(
                    currentState = _uiState.value.botState,
                    result = buyRes,
                    strategy = cfg.strategy,
                    reasonText = signal.reasonId,
                    settings = _uiState.value.settings,
                    customStopLossPrice = signal.customStopLossPrice ?: analysis.smcStructure?.sweepStopLossPrice,
                  )
                  val executedCleared = clearSubmittingOrder(executed, intent.clientOrderId)
                  val executedWithRemainder = attachPartialBuyRemainder(
                    booked = executedCleared,
                    result = buyRes,
                    exchange = cfg.targetExchange,
                    pair = analysis.symbol,
                  )
                  val persist = persistLiveOrderState(
                    state = executedWithRemainder,
                    pendingOrder = PendingOrder(
                      clientOrderId = buyRes.clientOrderId.ifBlank { intent.clientOrderId },
                      exchange = cfg.targetExchange,
                      pair = analysis.symbol,
                      side = "BUY",
                      createdAtMillis = System.currentTimeMillis(),
                      sentQuoteAmount = liveEntryCapital,
                      isMaker = buyRes.isMaker,
                      filledCoinQty = buyRes.executedCoinQty,
                      filledQuoteAmount = buyRes.quoteTotal,
                    ),
                    save = { candidate -> runCatching { repository.saveBotState(candidate) }.isSuccess },
                  )
                  workingState = persist.state
                  _uiState.update {
                    it.copy(
                      botState = workingState,
                      snackbarMessage = if (!persist.saved) {
                        "Order BUY sukses, tetapi state gagal disimpan. Order masuk antrean pemulihan; jangan retry sebelum rekonsiliasi."
                      } else {
                        it.snackbarMessage
                      },
                    )
                  }
                }
              } catch (secErr: SecurityException) {
                clearSubmittingAfterRejection(intent.clientOrderId)
                handleSecurityViolation(cfg.targetExchange, secErr)
                return@withLock _uiState.value.botState
              } catch (e: CancellationException) {
                throw e
              } catch (amb: AmbiguousOrderException) {
                botMutationMutex.withLock {
                  val base = if (amb.clientOrderId != intent.clientOrderId) {
                    clearSubmittingOrder(_uiState.value.botState, intent.clientOrderId)
                  } else {
                    _uiState.value.botState
                  }
                  val marked = base.markPendingReconcile(
                    exchange = cfg.targetExchange,
                    pair = analysis.symbol,
                    clientOrderId = amb.clientOrderId.ifBlank { intent.clientOrderId },
                    side = "BUY",
                    markPosition = false,
                    sentQuoteAmount = liveEntryCapital,
                    sentCoinQty = 0.0,
                  )
                  repository.saveBotState(marked)
                  _uiState.update {
                    it.copy(
                      botState = marked,
                      snackbarMessage = "Status BUY ${amb.clientOrderId} ambigu · PENDING_RECONCILE. Entry baru pair ini ditahan.",
                    )
                  }
                }
              } catch (err: Exception) {
                apiErrorRateBreaker.recordPrivateFailure()
                if (isExplicitPrePostOrExchangeRejection(err)) {
                  clearSubmittingAfterRejection(intent.clientOrderId)
                } else {
                  promoteSubmittingToPendingReconcile(
                    exchange = cfg.targetExchange,
                    pair = analysis.symbol,
                    clientOrderId = intent.clientOrderId,
                    side = "BUY",
                    markPosition = false,
                    sentQuoteAmount = liveEntryCapital,
                    sentCoinQty = 0.0,
                  )
                }
                val errLog = ExecutionLog(
                  id = "log-${System.nanoTime()}",
                  timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
                  exchange = analysis.exchange,
                  pair = analysis.symbol,
                  action = "LIVE BUY DITOLAK / GAGAL",
                  detailId = err.localizedMessage ?: "Order Buy Spot gagal",
                  feeAmount = 0.0,
                  taxAmount = 0.0,
                  price = analysis.price,
                  status = LogStatus.WARNING,
                  isLiveOrder = true,
                )
                botMutationMutex.withLock {
                  val fresh = _uiState.value.botState
                  workingState = fresh.copy(executionLogs = (listOf(errLog) + fresh.executionLogs).take(40))
                  repository.saveBotState(workingState)
                  _uiState.update { it.copy(botState = workingState) }
                }
              }
            }
          }
        }
      }

      // Refresh Spot account balance after any real buy/sell execution
      for (ex in exchangesToRefreshBalance) {
        val creds = credentialStore.getCredentials(ex) ?: continue
        val quote = ex.quoteCurrencyForPair(analysis.symbol)
        runCatching {
          repository.liveSpotTradingClient.verifyAndFetchBalance(
            credentials = creds,
            confirmedNoWithdrawScope = true,
            quoteCurrency = quote,
          )
        }.onSuccess { updatedStatus ->
          _uiState.update { state ->
            state.copy(
              liveApiStatusByExchange = state.liveApiStatusByExchange + (ex to updatedStatus),
              portfolioLastUpdatedMillis = System.currentTimeMillis(),
            )
          }
        }
      }

      _uiState.value.botState
    }
  }

  private fun availableSpotQuoteBalance(
    status: LiveApiConnectionStatus?,
    quoteCurrency: String,
  ): Double = CapitalSourceResolver.availableQuoteBalance(
    isLive = true,
    liveStatus = status,
    wallets = _uiState.value.botState.wallets,
    quoteCurrency = quoteCurrency,
  )

  private fun isExchangeVerifiedTradeOnly(exchange: Exchange): Boolean {
    val status = _uiState.value.liveApiStatusByExchange[exchange] ?: return false
    return status.isVerifiedTradeOnly &&
      !status.hasForbiddenWithdrawOrTransferPermission &&
      credentialStore.hasCredentials(exchange)
  }

  private suspend fun handleSecurityViolation(exchange: Exchange, error: Throwable) {
    val message = error.localizedMessage
    if (!com.example.data.network.SecurityViolationPolicy.shouldClearCredentials(error)) {
      _uiState.update {
        it.copy(
          isVerifyingLiveApi = false,
          snackbarMessage = "Error sementara (bukan pelanggaran izin): ${message ?: error::class.java.simpleName}. Kredensial tetap disimpan.",
        )
      }
      return
    }
    credentialStore.clearCredentials(exchange)
    var stoppedBot = _uiState.value.botState
    botMutationMutex.withLock {
      val currentBot = _uiState.value.botState
      if (currentBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
        stoppedBot = currentBot.copy(isRunning = false)
        repository.saveBotState(stoppedBot)
      } else {
        stoppedBot = currentBot
      }
    }
    val rejectedStatus = LiveApiConnectionStatus(
      exchange = exchange,
      isConnected = false,
      isVerifiedTradeOnly = false,
      hasForbiddenWithdrawOrTransferPermission = true,
      maskedApiKey = "",
      verificationMessage = message ?: "DITOLAK KEAMANAN: Nonaktifkan izin Withdraw & Transfer!",
    )
    val secAlert = ExchangePolicyAlert(
      id = "pol-${exchange.id}-sec-${System.currentTimeMillis()}",
      exchange = exchange,
      pair = "API TRADE-ONLY",
      category = PolicyChangeCategory.API_SECURITY_POLICY,
      severity = PolicyAlertSeverity.CRITICAL,
      titleId = "Peringatan Keamanan API ${exchange.displayName}",
      detailId = message ?: "API Key ditolak karena izin Withdraw/Transfer aktif atau endpoint diblokir.",
      previousValue = "Trade-Only",
      newValue = "Izin Berbahaya Diblokir",
      detectedAtMillis = System.currentTimeMillis(),
    )
    val mergedAlerts = (listOf(secAlert) + _uiState.value.policyAlerts).take(30)
    repository.savePolicyState(_uiState.value.policySnapshotsByExchange, mergedAlerts)
    _uiState.update { state ->
      state.copy(
        isVerifyingLiveApi = false,
        botState = stoppedBot,
        policyAlerts = mergedAlerts,
        liveApiStatusByExchange = state.liveApiStatusByExchange + (exchange to rejectedStatus),
        snackbarMessage = message ?: "API Key ditolak karena izin Withdraw/Transfer aktif",
      )
    }
  }

  // --- Trade Fee & Net Profit Calculator ---

  fun selectCalculatorExchange(exchange: Exchange) {
    _uiState.update { state ->
      val prevQuote = state.calculatorExchange.quoteCurrencyForPair(state.calculatorPair)
      val nextPair = if (state.calculatorExchange == exchange) {
        state.calculatorPair
      } else {
        (state.availablePairsByExchange[exchange] ?: exchange.pairs).firstOrNull() ?: exchange.pairs.first()
      }
      val nextQuote = exchange.quoteCurrencyForPair(nextPair)
      val nextAmount = adjustCalculatorAmountOnQuoteChange(
        currentMode = state.calculatorAmountMode,
        currentAmount = state.calculatorAmountInput,
        prevQuote = prevQuote,
        nextQuote = nextQuote,
      )
      val nextBuyPrice = if (state.calculatorExchange != exchange) "" else state.calculatorBuyPriceInput
      val nextSellPrice = if (state.calculatorExchange != exchange) "" else state.calculatorSellPriceInput
      val nextBfPrice = if (state.calculatorExchange != exchange) "" else state.bottomFishingLivePriceInput
      val nextBfBudget = if (prevQuote == nextQuote) {
        state.bottomFishingBudgetInput
      } else if (nextQuote == "IDR") {
        "5000000"
      } else {
        "500"
      }
      val profile = state.settings.feeProfileFor(exchange, nextPair)
      state.copy(
        calculatorExchange = exchange,
        calculatorPair = nextPair,
        calculatorAmountInput = nextAmount,
        calculatorBuyPriceInput = nextBuyPrice,
        calculatorSellPriceInput = nextSellPrice,
        bottomFishingLivePriceInput = nextBfPrice,
        bottomFishingBudgetInput = nextBfBudget,
        calculatorCustomBuyFeeInput = CurrencyFormatter.formatFeePercent(
          if (state.calculatorBuyOrderType == CalculatorOrderType.MAKER) profile.makerBuyCostPct else profile.entryCostPct,
        ),
        calculatorCustomSellFeeInput = CurrencyFormatter.formatFeePercent(
          if (state.calculatorSellOrderType == CalculatorOrderType.MAKER) profile.makerSellCostPct else profile.exitCostPct,
        ),
      )
    }
  }

  fun selectCalculatorPair(pair: String) {
    _uiState.update { state ->
      val prevQuote = state.calculatorExchange.quoteCurrencyForPair(state.calculatorPair)
      val nextQuote = state.calculatorExchange.quoteCurrencyForPair(pair)
      val nextAmount = adjustCalculatorAmountOnQuoteChange(
        currentMode = state.calculatorAmountMode,
        currentAmount = state.calculatorAmountInput,
        prevQuote = prevQuote,
        nextQuote = nextQuote,
      )
      val nextBfBudget = if (prevQuote == nextQuote) {
        state.bottomFishingBudgetInput
      } else if (nextQuote == "IDR") {
        "5000000"
      } else {
        "500"
      }
      val profile = state.settings.feeProfileFor(state.calculatorExchange, pair)
      state.copy(
        calculatorPair = pair,
        calculatorAmountInput = nextAmount,
        calculatorBuyPriceInput = if (state.calculatorPair != pair) "" else state.calculatorBuyPriceInput,
        calculatorSellPriceInput = if (state.calculatorPair != pair) "" else state.calculatorSellPriceInput,
        bottomFishingLivePriceInput = if (state.calculatorPair != pair) "" else state.bottomFishingLivePriceInput,
        bottomFishingBudgetInput = nextBfBudget,
        calculatorCustomBuyFeeInput = CurrencyFormatter.formatFeePercent(
          if (state.calculatorBuyOrderType == CalculatorOrderType.MAKER) profile.makerBuyCostPct else profile.entryCostPct,
        ),
        calculatorCustomSellFeeInput = CurrencyFormatter.formatFeePercent(
          if (state.calculatorSellOrderType == CalculatorOrderType.MAKER) profile.makerSellCostPct else profile.exitCostPct,
        ),
      )
    }
  }

  fun syncCalculatorFromLiveMarket() {
    viewModelScope.launch {
      val s = _uiState.value
      val targetEx = s.selectedExchange
      val targetPair = s.selectedPair
      val livePrice = s.marketAnalysis?.takeIf {
        it.exchange == targetEx && it.symbol == targetPair
      }?.price ?: livePricesByKey["${targetEx.id}|$targetPair"]
        ?: repository.fetchLiveTicker(targetEx, targetPair).getOrNull()?.lastPrice

      _uiState.update { state ->
        val prevQuote = state.calculatorExchange.quoteCurrencyForPair(state.calculatorPair)
        val nextQuote = targetEx.quoteCurrencyForPair(targetPair)
        val nextAmount = adjustCalculatorAmountOnQuoteChange(
          currentMode = state.calculatorAmountMode,
          currentAmount = state.calculatorAmountInput,
          prevQuote = prevQuote,
          nextQuote = nextQuote,
        )
        val buyText = livePrice?.let { formatEditableCalcPrice(it, nextQuote) } ?: state.calculatorBuyPriceInput
        val sellText = livePrice?.let { formatEditableCalcPrice(it * 1.02, nextQuote) } ?: state.calculatorSellPriceInput
        val profile = state.settings.feeProfileFor(targetEx, targetPair)
        state.copy(
          calculatorExchange = targetEx,
          calculatorPair = targetPair,
          calculatorAmountInput = nextAmount,
          calculatorBuyPriceInput = buyText,
          calculatorSellPriceInput = sellText,
          calculatorCustomBuyFeeInput = CurrencyFormatter.formatFeePercent(
            if (state.calculatorBuyOrderType == CalculatorOrderType.MAKER) profile.makerBuyCostPct else profile.entryCostPct,
          ),
          calculatorCustomSellFeeInput = CurrencyFormatter.formatFeePercent(
            if (state.calculatorSellOrderType == CalculatorOrderType.MAKER) profile.makerSellCostPct else profile.exitCostPct,
          ),
          snackbarMessage = if (livePrice != null) {
            "Harga live $targetPair (${targetEx.displayName}) dimasukkan ke kalkulator"
          } else {
            "Gagal mengambil harga live, silakan ketik harga beli manual"
          },
        )
      }
    }
  }

  fun fillCalculatorBuyWithLivePrice() {
    viewModelScope.launch {
      val s = _uiState.value
      val ex = s.calculatorExchange
      val pair = s.calculatorPair
      val quote = ex.quoteCurrencyForPair(pair)
      val livePrice = s.marketAnalysis?.takeIf {
        it.exchange == ex && it.symbol == pair
      }?.price ?: livePricesByKey["${ex.id}|$pair"]
        ?: repository.fetchLiveTicker(ex, pair).getOrNull()?.lastPrice

      if (livePrice == null) {
        _uiState.update { it.copy(snackbarMessage = "Harga live $pair belum tersedia") }
        return@launch
      }
      _uiState.update {
        it.copy(calculatorBuyPriceInput = formatEditableCalcPrice(livePrice, quote))
      }
    }
  }

  fun updateCalculatorBuyPrice(input: String) {
    _uiState.update { it.copy(calculatorBuyPriceInput = input) }
  }

  fun updateCalculatorSellPrice(input: String) {
    _uiState.update { it.copy(calculatorSellPriceInput = input) }
  }

  fun applyCalculatorSellGainPercent(gainPct: Double) {
    val s = _uiState.value
    val quote = s.calculatorExchange.quoteCurrencyForPair(s.calculatorPair)
    val buyPrice = CurrencyFormatter.parseFlexiblePrice(s.calculatorBuyPriceInput, quote)
    if (buyPrice == null || buyPrice <= 0.0) {
      _uiState.update { it.copy(snackbarMessage = "Isi Harga Beli terlebih dahulu") }
      return
    }
    val targetSell = (buyPrice * (1.0 + gainPct / 100.0)).coerceAtLeast(0.0)
    _uiState.update { it.copy(calculatorSellPriceInput = formatEditableCalcPrice(targetSell, quote)) }
  }

  fun applyCalculatorBreakEvenPrice() {
    val s = _uiState.value
    val quote = s.calculatorExchange.quoteCurrencyForPair(s.calculatorPair)
    val buyPrice = CurrencyFormatter.parseFlexiblePrice(s.calculatorBuyPriceInput, quote)
    if (buyPrice == null || buyPrice <= 0.0) {
      _uiState.update { it.copy(snackbarMessage = "Isi Harga Beli terlebih dahulu") }
      return
    }
    val profile = s.settings.feeProfileFor(s.calculatorExchange, s.calculatorPair)
    val buyPct = if (s.calculatorUseCustomFees) {
      s.calculatorCustomBuyFeeInput.replace(",", ".").toDoubleOrNull()
        ?: if (s.calculatorBuyOrderType == CalculatorOrderType.MAKER) profile.makerBuyCostPct else profile.entryCostPct
    } else {
      if (s.calculatorBuyOrderType == CalculatorOrderType.MAKER) profile.makerBuyCostPct else profile.entryCostPct
    }
    val sellPct = if (s.calculatorUseCustomFees) {
      s.calculatorCustomSellFeeInput.replace(",", ".").toDoubleOrNull()
        ?: if (s.calculatorSellOrderType == CalculatorOrderType.MAKER) profile.makerSellCostPct else profile.exitCostPct
    } else {
      if (s.calculatorSellOrderType == CalculatorOrderType.MAKER) profile.makerSellCostPct else profile.exitCostPct
    }
    val bep = TradeFeeCalculator.computeBreakEvenSellPrice(
      buyPrice = buyPrice,
      buyFeeAndTaxPct = buyPct,
      sellFeeAndTaxPct = sellPct,
      amountMode = s.calculatorAmountMode,
    ) ?: return
    _uiState.update {
      it.copy(
        calculatorSellPriceInput = formatEditableCalcPrice(bep, quote),
        snackbarMessage = "Harga Jual diisi ke titik impas (BEP)",
      )
    }
  }

  fun updateCalculatorAmount(input: String) {
    _uiState.update { it.copy(calculatorAmountInput = input) }
  }

  fun selectCalculatorAmountMode(mode: CalculatorAmountMode) {
    _uiState.update { state ->
      if (state.calculatorAmountMode == mode) return@update state
      val quote = state.calculatorExchange.quoteCurrencyForPair(state.calculatorPair)
      val nextAmount = when (mode) {
        CalculatorAmountMode.CAPITAL -> if (quote == "IDR") "1000000" else "100"
        CalculatorAmountMode.COIN_QTY -> "1"
      }
      state.copy(
        calculatorAmountMode = mode,
        calculatorAmountInput = nextAmount,
      )
    }
  }

  fun applyCalculatorAmountPreset(amountText: String) {
    _uiState.update { it.copy(calculatorAmountInput = amountText) }
  }

  fun selectCalculatorBuyOrderType(orderType: CalculatorOrderType) {
    _uiState.update { state ->
      val profile = state.settings.feeProfileFor(state.calculatorExchange, state.calculatorPair)
      val pct = if (orderType == CalculatorOrderType.MAKER) profile.makerBuyCostPct else profile.entryCostPct
      state.copy(
        calculatorBuyOrderType = orderType,
        calculatorCustomBuyFeeInput = if (!state.calculatorUseCustomFees) {
          CurrencyFormatter.formatFeePercent(pct)
        } else {
          state.calculatorCustomBuyFeeInput
        },
      )
    }
  }

  fun selectCalculatorSellOrderType(orderType: CalculatorOrderType) {
    _uiState.update { state ->
      val profile = state.settings.feeProfileFor(state.calculatorExchange, state.calculatorPair)
      val pct = if (orderType == CalculatorOrderType.MAKER) profile.makerSellCostPct else profile.exitCostPct
      state.copy(
        calculatorSellOrderType = orderType,
        calculatorCustomSellFeeInput = if (!state.calculatorUseCustomFees) {
          CurrencyFormatter.formatFeePercent(pct)
        } else {
          state.calculatorCustomSellFeeInput
        },
      )
    }
  }

  fun toggleCalculatorCustomFees(enabled: Boolean) {
    _uiState.update { state ->
      val profile = state.settings.feeProfileFor(state.calculatorExchange, state.calculatorPair)
      val buyPct = if (state.calculatorBuyOrderType == CalculatorOrderType.MAKER) profile.makerBuyCostPct else profile.entryCostPct
      val sellPct = if (state.calculatorSellOrderType == CalculatorOrderType.MAKER) profile.makerSellCostPct else profile.exitCostPct
      state.copy(
        calculatorUseCustomFees = enabled,
        calculatorCustomBuyFeeInput = CurrencyFormatter.formatFeePercent(buyPct),
        calculatorCustomSellFeeInput = CurrencyFormatter.formatFeePercent(sellPct),
      )
    }
  }

  fun updateCalculatorCustomBuyFee(input: String) {
    _uiState.update { it.copy(calculatorCustomBuyFeeInput = input) }
  }

  fun updateCalculatorCustomSellFee(input: String) {
    _uiState.update { it.copy(calculatorCustomSellFeeInput = input) }
  }

  fun resetCalculatorInputs() {
    _uiState.update { state ->
      val quote = state.calculatorExchange.quoteCurrencyForPair(state.calculatorPair)
      val defaultAmount = when (state.calculatorAmountMode) {
        CalculatorAmountMode.CAPITAL -> if (quote == "IDR") "1000000" else "100"
        CalculatorAmountMode.COIN_QTY -> "1"
      }
      state.copy(
        calculatorBuyPriceInput = "",
        calculatorSellPriceInput = "",
        calculatorAmountInput = defaultAmount,
        calculatorUseCustomFees = false,
        bottomFishingLivePriceInput = "",
        bottomFishingBudgetInput = if (quote == "IDR") "5000000" else "500",
        bottomFishingSeverity = BottomFishingCrashSeverity.SHARP,
        bottomFishingUseMakerOrders = true,
      )
    }
  }

  // --- Bottom-Fishing Calculator ---

  fun selectCalculatorSubMode(mode: CalculatorSubMode) {
    _uiState.update { it.copy(calculatorSubMode = mode) }
    if (mode == CalculatorSubMode.BOTTOM_FISHING && _uiState.value.bottomFishingLivePriceInput.isBlank()) {
      syncBottomFishingFromMarket(showToast = false)
    }
  }

  fun openBottomFishingCalculatorForActiveMarket(fromBotTab: Boolean = false) {
    val s = _uiState.value
    val targetEx = if (fromBotTab) s.botState.config.targetExchange else s.selectedExchange
    val targetPair = if (fromBotTab) s.resolvedBotMonitorPair() else s.selectedPair
    val quote = targetEx.quoteCurrencyForPair(targetPair)
    val cachedAnalysis = listOfNotNull(s.marketAnalysis, s.botAdvisoryAnalysis).firstOrNull {
      it.exchange == targetEx && it.symbol.equals(targetPair, ignoreCase = true)
    }
    val livePrice = cachedAnalysis?.price ?: livePricesByKey["${targetEx.id}|$targetPair"]
    val budgetDefault = if (s.botState.config.orderCapital > 0.0 && targetEx == s.botState.config.targetExchange) {
      val botQuote = targetEx.quoteCurrencyForPair(s.resolvedBotMonitorPair())
      if (botQuote == quote) formatPlainEditablePrice(s.botState.config.orderCapital, quote)
      else if (quote == "IDR") "5000000" else "500"
    } else if (quote == "IDR") {
      "5000000"
    } else {
      "500"
    }
    _uiState.update { state ->
      state.copy(
        selectedTab = MainTab.FEE_CALCULATOR,
        calculatorSubMode = CalculatorSubMode.BOTTOM_FISHING,
        calculatorExchange = targetEx,
        calculatorPair = targetPair,
        bottomFishingLivePriceInput = livePrice?.let { formatEditableCalcPrice(it, quote) }
          ?: state.bottomFishingLivePriceInput,
        bottomFishingBudgetInput = budgetDefault,
      )
    }
    if (livePrice == null) {
      syncBottomFishingFromMarket(showToast = false)
    }
  }

  fun syncBottomFishingFromMarket(showToast: Boolean = true) {
    viewModelScope.launch {
      val s = _uiState.value
      val targetEx = s.calculatorExchange
      val targetPair = s.calculatorPair
      val quote = targetEx.quoteCurrencyForPair(targetPair)
      val matched = listOfNotNull(s.marketAnalysis, s.botAdvisoryAnalysis).firstOrNull {
        it.exchange == targetEx && it.symbol.equals(targetPair, ignoreCase = true)
      }
      val livePrice = matched?.price
        ?: livePricesByKey["${targetEx.id}|$targetPair"]
        ?: repository.fetchLiveTicker(targetEx, targetPair).getOrNull()?.also { t ->
          livePricesByKey["${targetEx.id}|$targetPair"] = t.lastPrice
          liveChange24hByKey["${targetEx.id}|$targetPair"] = t.change24hPct
          rememberLivePriceFreshness("${targetEx.id}|$targetPair", t.fetchedAtMillis)
        }?.lastPrice

      _uiState.update { state ->
        state.copy(
          bottomFishingLivePriceInput = livePrice?.let { formatEditableCalcPrice(it, quote) }
            ?: state.bottomFishingLivePriceInput,
          snackbarMessage = if (showToast) {
            if (livePrice != null) {
              "Data live & support $targetPair dimuat ke Kalkulator Bottom-Fishing"
            } else {
              "Gagal mengambil harga live $targetPair — isi harga acuan manual"
            }
          } else {
            state.snackbarMessage
          },
        )
      }
    }
  }

  fun updateBottomFishingLivePrice(input: String) {
    _uiState.update { it.copy(bottomFishingLivePriceInput = input) }
  }

  fun updateBottomFishingBudget(input: String) {
    _uiState.update { it.copy(bottomFishingBudgetInput = input) }
  }

  fun applyBottomFishingBudgetPreset(presetRaw: String) {
    _uiState.update { it.copy(bottomFishingBudgetInput = presetRaw) }
  }

  fun selectBottomFishingSeverity(severity: BottomFishingCrashSeverity) {
    _uiState.update { it.copy(bottomFishingSeverity = severity) }
  }

  fun toggleBottomFishingUseMaker(useMaker: Boolean) {
    _uiState.update { it.copy(bottomFishingUseMakerOrders = useMaker) }
  }

  fun applyBottomFishingTierToProfitCalculator(
    entryPrice: Double,
    allocatedCapital: Double,
    targetSellPrice: Double,
  ) {
    val s = _uiState.value
    val quote = s.calculatorExchange.quoteCurrencyForPair(s.calculatorPair)
    val orderType = if (s.bottomFishingUseMakerOrders) CalculatorOrderType.MAKER else CalculatorOrderType.TAKER
    val profile = s.settings.feeProfileFor(s.calculatorExchange, s.calculatorPair)
    val buyPct = if (orderType == CalculatorOrderType.MAKER) profile.makerBuyCostPct else profile.entryCostPct
    val sellPct = if (orderType == CalculatorOrderType.MAKER) profile.makerSellCostPct else profile.exitCostPct
    _uiState.update { state ->
      state.copy(
        calculatorSubMode = CalculatorSubMode.PROFIT_FEE,
        calculatorAmountMode = CalculatorAmountMode.CAPITAL,
        calculatorBuyOrderType = orderType,
        calculatorSellOrderType = orderType,
        calculatorBuyPriceInput = formatEditableCalcPrice(entryPrice, quote),
        calculatorSellPriceInput = formatEditableCalcPrice(targetSellPrice, quote),
        calculatorAmountInput = formatEditableCalcPrice(allocatedCapital, quote),
        calculatorUseCustomFees = false,
        calculatorCustomBuyFeeInput = CurrencyFormatter.formatFeePercent(buyPct),
        calculatorCustomSellFeeInput = CurrencyFormatter.formatFeePercent(sellPct),
        snackbarMessage = "Titik akumulasi dimuat ke Kalkulator Profit & Fee untuk audit biaya rinci.",
      )
    }
  }

  private fun adjustCalculatorAmountOnQuoteChange(
    currentMode: CalculatorAmountMode,
    currentAmount: String,
    prevQuote: String,
    nextQuote: String,
  ): String {
    if (currentMode == CalculatorAmountMode.COIN_QTY || prevQuote == nextQuote) {
      return currentAmount
    }
    return if (nextQuote == "IDR") "1000000" else "100"
  }

  private fun resolveClosedResistanceInput(
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
  ): Pair<ShortTimeframe, List<OhlcvCandle>> {
    val m60 = shortTermCandles[ShortTimeframe.M60].orEmpty()
    if (m60.size >= 12) return ShortTimeframe.M60 to m60
    val m15 = shortTermCandles[ShortTimeframe.M15].orEmpty()
    if (m15.isNotEmpty()) return ShortTimeframe.M15 to m15
    val m5 = shortTermCandles[ShortTimeframe.M5].orEmpty()
    if (m5.isNotEmpty()) return ShortTimeframe.M5 to m5
    return ShortTimeframe.M60 to emptyList()
  }

  private fun ensureBotMacroAnalysis(
    candidate: MarketAnalysisState?,
    bundle: ExchangeCandleBundle?,
    feeProfile: ExchangeFeeProfile,
  ): MarketAnalysisState? {
    if (candidate == null) return null
    if (candidate.selectedMacroTf == BOT_MACRO_TIMEFRAME) return candidate
    if (bundle == null) return null
    return repository.botAnalysisFor(
      bundle = bundle,
      chartTf = candidate.selectedChartTf,
      feeProfile = feeProfile,
      previousAudited = candidate,
    )
  }

  private fun buildDiagnosticFor(state: QuantPulseUiState): BotSignalDiagnostic {
    val cfg = state.botState.config
    val monitorPair = state.resolvedBotMonitorPair()
    val matchingAnalysis = state.botAdvisoryAnalysis?.takeIf {
      it.exchange == cfg.targetExchange && it.symbol == monitorPair
    } ?: state.marketAnalysis?.takeIf {
      it.exchange == cfg.targetExchange && it.symbol == monitorPair
    } ?: state.botAdvisoryAnalysis?.takeIf {
      it.exchange == cfg.targetExchange && it.symbol in cfg.activePairs
    } ?: state.marketAnalysis?.takeIf {
      it.exchange == cfg.targetExchange && it.symbol in cfg.activePairs
    }
    val bundle = latestBotAdvisoryBundle?.takeIf {
      matchingAnalysis != null &&
        it.ticker.exchange == matchingAnalysis.exchange &&
        it.ticker.symbol == matchingAnalysis.symbol
    } ?: latestCandleBundle?.takeIf {
      matchingAnalysis != null &&
        it.ticker.exchange == matchingAnalysis.exchange &&
        it.ticker.symbol == matchingAnalysis.symbol
    }
    val feeProfile = state.settings.feeProfileFor(
      exchange = cfg.targetExchange,
      pair = matchingAnalysis?.symbol ?: monitorPair,
    )
    val botAnalysis = ensureBotMacroAnalysis(
      candidate = matchingAnalysis,
      bundle = bundle,
      feeProfile = feeProfile,
    )
    val baseDiagnostic = repository.indicatorEngine.computeBotSignalDiagnostic(
      config = cfg,
      analysis = botAnalysis,
      shortTermCandles = bundle?.shortTermCandles.orEmpty(),
      longTermCandles = bundle?.longTermCandles.orEmpty(),
      feeProfile = feeProfile,
      settings = state.settings,
      pairAllowedByOrchestrator = repository.adaptiveOrchestrator.isPairAllowedToBypassBtcBearishLock(
        config = cfg,
        symbol = botAnalysis?.symbol ?: monitorPair,
        scanSnapshot = state.botFullMarketScan(),
      ),
    )
    return EntryDiagnosticBuilder.enrich(
      base = baseDiagnostic,
      decision = evaluateNewBuySafety(),
      lastCandleSyncMillis = lastCandleSyncMillis,
    )
  }

  private fun buildBotAdvisoryFor(state: QuantPulseUiState): BotStrategyAdvisory? {
    val cfg = state.botState.config
    val monitorPair = state.resolvedBotMonitorPair()
    val targetAnalysis = state.botAdvisoryAnalysis?.takeIf {
      it.exchange == cfg.targetExchange && it.symbol == monitorPair
    } ?: state.marketAnalysis?.takeIf {
      it.exchange == cfg.targetExchange && it.symbol == monitorPair
    } ?: state.botAdvisoryAnalysis?.takeIf {
      it.exchange == cfg.targetExchange && it.symbol in cfg.activePairs
    } ?: state.marketAnalysis?.takeIf {
      it.exchange == cfg.targetExchange && it.symbol in cfg.activePairs
    } ?: return null

    val bundle = latestBotAdvisoryBundle?.takeIf {
      it.ticker.exchange == targetAnalysis.exchange &&
        it.ticker.symbol == targetAnalysis.symbol
    } ?: latestCandleBundle?.takeIf {
      it.ticker.exchange == targetAnalysis.exchange &&
        it.ticker.symbol == targetAnalysis.symbol
    }
    val feeProfile = state.settings.feeProfileFor(
      exchange = cfg.targetExchange,
      pair = targetAnalysis.symbol.ifBlank { monitorPair },
    )
    val botAnalysis = ensureBotMacroAnalysis(
      candidate = targetAnalysis,
      bundle = bundle,
      feeProfile = feeProfile,
    ) ?: return null
    return repository.indicatorEngine.computeBotStrategyAdvisory(
      analysis = botAnalysis,
      config = cfg,
      feeProfile = feeProfile,
      isLiveMode = state.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
    )
  }

  private fun formatEditableCalcPrice(price: Double, quoteCurrency: String): String {
    val absVal = abs(price)
    if (quoteCurrency.equals("IDR", ignoreCase = true) && absVal >= 1000.0) {
      return String.format(Locale.US, "%.0f", price)
    }
    val decimals = when {
      absVal < 0.001 -> 8
      absVal < 1.0 -> 5
      absVal < 100.0 -> 4
      else -> 2
    }
    return String.format(Locale.US, "%.${decimals}f", price).trimEnd('0').trimEnd('.')
  }

  private fun dispatchCriticalAlertsIfEligible(
    candidates: List<MarketMovementAlarm>,
    settings: AppSettings,
    nowMillis: Long,
  ) {
    if (candidates.isEmpty()) return
    val (toDispatch, nextMap) = MomentumAlertEvaluator.filterDispatchableAlarms(
      alarms = candidates,
      lastDispatchedMillisByKey = lastAlertDispatchedMillisByKey,
      cooldownMinutes = settings.alertSettings.cooldownMinutes,
      nowMillis = nowMillis,
    )
    if (toDispatch.isEmpty()) return
    lastAlertDispatchedMillisByKey.clear()
    lastAlertDispatchedMillisByKey.putAll(nextMap)
    CriticalAlertNotifier.dispatchAlerts(
      context = getApplication(),
      alarms = toDispatch,
      alertSettings = settings.alertSettings,
    )
  }

  private fun mergeMovementAlarms(
    existing: List<MarketMovementAlarm>,
    incoming: List<MarketMovementAlarm>,
  ): List<MarketMovementAlarm> {
    if (incoming.isEmpty()) return existing
    val byKey = LinkedHashMap<String, MarketMovementAlarm>()
    incoming.forEach { byKey[MomentumAlertEvaluator.alarmKey(it)] = it }
    existing.forEach { alarm ->
      val key = MomentumAlertEvaluator.alarmKey(alarm)
      if (!byKey.containsKey(key)) {
        byKey[key] = alarm
      }
    }
    return byKey.values
      .sortedWith(
        compareByDescending<MarketMovementAlarm> { it.isCriticalPriority }
          .thenByDescending { it.detectedAtMillis }
          .thenByDescending { maxOf(abs(it.rapidDeltaPct), abs(it.change24hPct)) },
      )
      .take(8)
  }

  fun runHistoricalBacktestSimulation() {
    if (_uiState.value.isRunningBacktest) return
    val snap = _uiState.value
    val exchange = snap.calculatorExchange
    val pair = snap.calculatorPair
    val quote = exchange.quoteCurrencyForPair(pair)
    val tf = when (snap.selectedChartTf) {
      ChartTimeframe.H1 -> ShortTimeframe.M60
      else -> ShortTimeframe.M15
    }
    val initialCap = CurrencyFormatter.parseFlexiblePrice(snap.calculatorAmountInput, quote)
      ?.takeIf { it.isFinite() && it > 0.0 }
      ?: if (quote.equals("IDR", ignoreCase = true)) 1_000_000.0 else 100.0
    val feeProfile = snap.settings.feeProfileFor(exchange, pair)
    _uiState.update { it.copy(isRunningBacktest = true) }
    viewModelScope.launch {
      val report = withContext(Dispatchers.IO) {
        val fetchedCandles = repository.fetchHistoricalCandlesForBacktest(
          exchange = exchange,
          symbol = pair,
          timeframe = tf,
          limit = 120,
        )
        val cachedCandles = latestCandleBundle?.takeIf {
          it.ticker.exchange == exchange && it.ticker.symbol.equals(pair, ignoreCase = true)
        }?.shortTermCandles?.get(tf).orEmpty()
        val candlesToSim = if (fetchedCandles.size >= 35) fetchedCandles else cachedCandles
        repository.backtestSimulator.runWalkForwardSimulation(
          exchange = exchange,
          pair = pair,
          timeframeLabel = tf.key,
          candles = candlesToSim,
          initialCapital = initialCap,
          feeProfile = feeProfile,
          usedLiveExchangeData = fetchedCandles.size >= 35,
          includesLiveFormingCandle = true,
        )
      }
      _uiState.update { state ->
        state.copy(
          isRunningBacktest = false,
          backtestSimulationReport = report,
          snackbarMessage = "Backtest Walk-Forward $pair (${tf.key}) selesai · ${report.totalTradesExecuted} trade",
        )
      }
    }
  }

  private fun syncCachedBestBidAsk(exchange: Exchange, symbol: String) {
    val cached = repository.getCachedBestBidAsk(exchange, symbol) ?: return
    if (cached.first.isFinite() && cached.first > 0.0 && cached.second.isFinite() && cached.second > 0.0) {
      bestBidAskByKey["${exchange.id}|$symbol"] = cached
    }
  }

  private fun computeCatastrophicBreakerPairs(botState: BotState): Set<String> {
    if (botState.openPositions.isEmpty()) return emptySet()
    val result = mutableSetOf<String>()
    botState.openPositions.forEach { pos ->
      if (!pos.emergencyCrashBreakerEnabled) return@forEach
      val key = "${pos.exchange.id}|${pos.pair}"
      val chg24h = liveChange24hByKey[key] ?: 0.0
      if (pos.unrealizedNetPnlPercent < -15.0 || chg24h <= -15.0) {
        result += key
      }
    }
    return result
  }

  private fun computePerAssetDirectionalReportFor(
    exchange: Exchange,
    symbol: String,
    chartTf: ChartTimeframe,
    bundle: ExchangeCandleBundle?,
    settings: AppSettings,
    botConfig: BotConfig,
  ): PerAssetDirectionalReport? {
    bundle ?: return null
    val shortTf = when (chartTf) {
      ChartTimeframe.H1 -> ShortTimeframe.M60
      else -> ShortTimeframe.M15
    }
    val candles = bundle.shortTermCandles[shortTf]?.takeIf { it.size >= RawLiquidityEngine.MIN_CLOSED_CANDLES + 2 }
      ?: bundle.shortTermCandles[ShortTimeframe.M15]?.takeIf { it.size >= RawLiquidityEngine.MIN_CLOSED_CANDLES + 2 }
      ?: bundle.shortTermCandles[ShortTimeframe.M5].orEmpty()
    if (candles.isEmpty()) return null
    val key = "${exchange.id}|$symbol"
    val feeProfile = settings.feeProfileFor(exchange, symbol)
    return repository.perAssetDirectionAnalyzer.analyzeAsset(
      exchange = exchange,
      pair = symbol,
      timeframeLabel = chartTf.label,
      candles = candles,
      feeProfile = feeProfile,
      bestBidAsk = bestBidAskByKey[key],
      includesLiveFormingCandle = true,
    )
  }

  fun capitalAmmoAssessmentFor(state: QuantPulseUiState): CapitalAmmoAssessment {
    val cfg = state.botState.config
    val ex = cfg.targetExchange
    val primaryPair = cfg.activePairs.firstOrNull() ?: ex.pairs.first()
    val quote = ex.quoteCurrencyForPair(primaryPair)
    val isLive = state.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val availableBalance = CapitalSourceResolver.availableQuoteBalance(
      isLive = isLive,
      liveStatus = state.liveApiStatusByExchange[ex],
      wallets = state.botState.wallets,
      quoteCurrency = quote,
    )
    val openMatching = state.botState.openPositions.filter { it.isLiveOrder == isLive && it.exchange == ex }
    val activeUsedCapital = openMatching.sumOf {
      it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0
    }
    val slotCount = if (cfg.autoAltcoinMode) {
      1
    } else {
      cfg.activePairs.size.coerceIn(1, CapitalSplitMath.DEFAULT_MAX_SLOTS)
    }
    val selectedCount = slotCount
    val perSlot = buildCapitalPlan(
      freeCash = availableBalance,
      activeUsedCapital = activeUsedCapital,
      allocationPct = cfg.capitalAllocationPct,
      activeSlots = slotCount,
      quoteCurrency = quote,
    ).perSlotBudget.toDouble()
    return CapitalAmmoGuard.assess(
      exchange = ex,
      quoteCurrency = quote,
      availableBalance = availableBalance,
      capitalPerSlot = perSlot,
      selectedCount = selectedCount,
      maxSlotsConfigured = cfg.maxOpenPositions.coerceIn(1, 7),
    )
  }

  private fun validatePaperStartSelection(state: QuantPulseUiState): String? {
    val botState = state.botState
    val cfg = botState.config
    val hasRecoveryOrOpenPaper = botState.openPositions.any { !it.isLiveOrder && it.exchange == cfg.targetExchange }
    val ammo = capitalAmmoAssessmentFor(state)
    if (!cfg.autoAltcoinMode && ammo.isZeroSelection && !hasRecoveryOrOpenPaper) {
      return "Pilih minimal 1 aset kripto untuk mengaktifkan bot."
    }
    if (ammo.isBalanceEmpty && !hasRecoveryOrOpenPaper) {
      return "Saldo virtual masih 0. Input & simpan saldo di Kelola Saldo terlebih dahulu."
    }
    if (!ammo.isPerSlotAboveMinimum && !hasRecoveryOrOpenPaper) {
      return "Modal/order per slot di bawah batas minimal ${cfg.targetExchange.displayName} (${CurrencyFormatter.formatPrice(ammo.minimumOrderNotional, ammo.quoteCurrency)})."
    }
    if (ammo.isOverSelected && !hasRecoveryOrOpenPaper) {
      return "Saldo ${ammo.quoteCurrency} (dengan buffer 10%) hanya cukup untuk ${ammo.maxSafeSlots} slot pada modal ${CurrencyFormatter.formatPrice(ammo.capitalPerSlot, ammo.quoteCurrency)}/slot. Kurangi pair atau gunakan Bagi Rata Modal."
    }
    if (!cfg.autoAltcoinMode && ammo.isOverConfiguredSlots && !hasRecoveryOrOpenPaper) {
      return "Maksimal ${ammo.maxSlotsConfigured} slot aktif. Naikkan Maks Slot atau kurangi pilihan."
    }
    return null
  }

  private fun enrichStateWithRiskAndSlots(state: QuantPulseUiState): QuantPulseUiState {
    val summary = PortfolioValuationCalculator.computeRealtimeSummary(
      botState = state.botState,
      liveStatus = state.liveApiStatusByExchange[state.botState.config.targetExchange],
      livePricesByKey = livePricesByKey,
      change24hByKey = liveChange24hByKey,
      lastUpdatedMillis = state.portfolioLastUpdatedMillis,
    )
    val pnlAnalytics = PortfolioValuationCalculator.computePnlAnalytics(
      botState = state.botState,
      summary = summary,
      livePricesByKey = livePricesByKey,
    )
    val riskMetrics = PortfolioValuationCalculator.computeRiskDashboardMetrics(
      pnlSummary = pnlAnalytics,
      botState = state.botState,
      livePricesByKey = livePricesByKey,
    )
    val activeSlots = buildActiveSlotStatuses(state)
    val ammoAssessment = capitalAmmoAssessmentFor(state)
    val ex = state.botState.config.targetExchange
    val quote = PortfolioValuationCalculator.resolveQuoteCurrencyForBot(state.botState)
    val isLive = state.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val freeCash = CapitalSourceResolver.availableQuoteBalance(
      isLive = isLive,
      liveStatus = state.liveApiStatusByExchange[ex],
      wallets = state.botState.wallets,
      quoteCurrency = quote,
    )
    val activeSlotsCount = if (state.botState.config.autoAltcoinMode) {
      1
    } else {
      state.botState.config.activePairs.size.coerceIn(1, CapitalSplitMath.DEFAULT_MAX_SLOTS)
    }
    val noLossHealth = computeNoLossHealthMetrics(
      openPositions = state.botState.openPositions.filter { it.isLiveOrder == isLive },
      closedTrades = state.botState.closedTrades.filter { it.isLiveOrder == isLive },
      freeCashBalance = freeCash,
      allocationPct = state.botState.config.capitalAllocationPct,
      activeSlots = activeSlotsCount,
      quoteCurrency = quote,
      settings = state.settings,
    )
    return state.copy(
      riskDashboardMetrics = riskMetrics,
      activeSlotsSummary = activeSlots,
      capitalAmmoAssessment = ammoAssessment,
      noLossHealthMetrics = noLossHealth,
      bestBidAskByKey = bestBidAskByKey.toMap(),
    )
  }

  private fun buildActiveSlotStatuses(state: QuantPulseUiState): List<ActiveSlotStatus> {
    val botState = state.botState
    val cfg = botState.config
    val isLive = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val ex = cfg.targetExchange
    val openMatching = botState.openPositions.filter { it.isLiveOrder == isLive && it.exchange == ex }
    val pendingOrders = botState.pendingFvgOrders.filter { it.exchangeId.equals(ex.id, ignoreCase = true) }
    val scanOpps = state.fullMarketScanByExchange[ex]?.top7Radar.orEmpty()

    val orderedPairs = if (cfg.autoAltcoinMode) {
      val recoveryPairsCount = (openMatching.map { it.pair } + pendingOrders.map { it.pair }).distinct().size
      val limit = maxOf(1, recoveryPairsCount).coerceIn(1, 7)
      buildList {
        openMatching.forEach { add(it.pair) }
        pendingOrders.forEach { add(it.pair) }
        state.orchestratorDecision.lockedPair?.let { add(it) }
        if (isEmpty()) {
          scanOpps.firstOrNull()?.symbol?.let { add(it) }
        }
      }.distinct().take(limit)
    } else {
      val limit = maxOf(cfg.maxOpenPositions, cfg.activePairs.size, openMatching.size).coerceIn(1, 7)
      buildList {
        openMatching.forEach { add(it.pair) }
        pendingOrders.forEach { add(it.pair) }
        cfg.activePairs.forEach { add(it) }
      }.distinct().take(limit)
    }

    val quoteForBudget = ex.quoteCurrencyForPair(orderedPairs.firstOrNull() ?: cfg.activePairs.firstOrNull() ?: ex.pairs.first())
    val availableCash = CapitalSourceResolver.availableQuoteBalance(
      isLive = isLive,
      liveStatus = state.liveApiStatusByExchange[ex],
      wallets = botState.wallets,
      quoteCurrency = quoteForBudget,
    )
    val activeUsedCapital = openMatching.sumOf {
      it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0
    }
    val activeSlots = if (cfg.autoAltcoinMode) {
      1
    } else {
      cfg.activePairs.size.coerceIn(1, CapitalSplitMath.DEFAULT_MAX_SLOTS)
    }
    val plan = buildCapitalPlan(
      freeCash = availableCash,
      activeUsedCapital = activeUsedCapital,
      allocationPct = cfg.capitalAllocationPct,
      activeSlots = activeSlots,
      quoteCurrency = quoteForBudget,
    )
    val slotBudget = plan.perSlotBudget.toDouble()

    return orderedPairs.mapIndexed { idx, pair ->
      val openPos = openMatching.firstOrNull { it.pair.equals(pair, ignoreCase = true) }
      val pendingFvg = pendingOrders.firstOrNull { it.pair.equals(pair, ignoreCase = true) }
      val opp = scanOpps.firstOrNull { it.symbol.equals(pair, ignoreCase = true) }
      val quote = ex.quoteCurrencyForPair(pair)
      val statusLabel = when {
        openPos != null && openPos.recoveryModeActive -> "HOLDING_RECOVERY"
        openPos != null -> "HOLDING PROFIT TARGET"
        pendingFvg != null -> "LIMIT BUY AKTIF"
        opp?.funnelSkipReasonId?.contains("TRAP", ignoreCase = true) == true -> "JEBAKAN BULL TRAP"
        else -> "MENUNGGU JEJAK LIKUIDITAS"
      }
      val bullet = plan.slotState(openPos?.activeTranches ?: 0)
      ActiveSlotStatus(
        slotIndex = idx + 1,
        pair = pair,
        tierTag = FullMarketScreener.tierTagForSymbol(pair),
        allocatedCapital = openPos?.capitalAllocated ?: slotBudget,
        quoteCurrency = quote,
        executionStatus = statusLabel,
        isActivePosition = openPos != null,
        isRecoveryHolding = openPos?.recoveryModeActive == true,
        isTrapBlocked = statusLabel == "JEBAKAN BULL TRAP",
        targetExitPrice = openPos?.minProfitableExitPrice,
        unrealizedNetPnlPct = openPos?.unrealizedNetPnlPercent,
        marketSide = "SPOT",
        slotBudget = slotBudget,
        trancheCount = openPos?.activeTranches ?: 0,
        maxTranches = 4,
        remainingSoBudget = bullet.remainingSoBudget.toDouble(),
        remainingEntriesCount = bullet.remainingEntriesCount,
        nextSoAmount = bullet.remainingEntryAmounts.firstOrNull()?.toDouble() ?: 0.0,
        positionId = openPos?.id,
      )
    }
  }

  private fun buildOrchestrationWithMultiSlot(
    botState: BotState,
    scan: FullMarketScanSnapshot?,
    btcRegime: MarketRegime?,
    liveStatus: LiveApiConnectionStatus?,
    downtrendDecision: DowntrendStrategyDecision? = null,
  ): OrchestrationDecision {
    val cfg = botState.config
    val isLive = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val matchingPositions = botState.openPositions.filter { it.isLiveOrder == isLive }
    val primaryPair = cfg.activePairs.firstOrNull() ?: cfg.targetExchange.pairs.first()
    val quote = cfg.targetExchange.quoteCurrencyForPair(primaryPair)
    val reserved = botState.reservedQuoteFor(cfg.targetExchange, quote)
    val freeCash = if (isLive) {
      (availableSpotQuoteBalance(liveStatus, quote) - reserved).coerceAtLeast(0.0)
    } else {
      botState.freeQuoteFor(cfg.targetExchange, quote)
    }
    val slotPlan = repository.multiSlotManager.computeAllocationPlan(
      exchange = cfg.targetExchange,
      quoteCurrency = quote,
      freeCashBalance = freeCash,
      openPositions = matchingPositions,
      pendingFvgPairs = botState.pendingFvgOrders.map { it.pair }.toSet(),
      radarCandidates = scan?.top7Radar.orEmpty(),
      requestedMaxSlots = cfg.maxOpenPositions.coerceIn(1, 7),
    )
    return repository.adaptiveOrchestrator.evaluateOrchestration(
      config = cfg,
      scanSnapshot = scan,
      btcRegime = btcRegime,
      existingPendingFvgOrders = botState.pendingFvgOrders,
      openPositions = matchingPositions,
      slotPlan = slotPlan,
      downtrendDecision = downtrendDecision,
    )
  }

  private fun evaluateDowntrendDecisionForBundle(
    exchange: Exchange,
    symbol: String,
    bundle: ExchangeCandleBundle,
    scan: FullMarketScanSnapshot?,
    settings: AppSettings,
  ): DowntrendStrategyDecision? {
    val candles15m = bundle.shortTermCandles[ShortTimeframe.M15].orEmpty()
    val candles1h = bundle.shortTermCandles[ShortTimeframe.M60].orEmpty()
    val candles4h = bundle.longTermCandles[MacroTimeframe.H4].orEmpty()
    if (candles15m.size < 25 || candles1h.size < 55 || candles4h.size < 55) return null
    val cfg = _uiState.value.botState.config
    return repository.downtrendStrategyEngine.evaluateDowntrendStrategy(
      exchange = exchange,
      symbol = symbol,
      candles15m = candles15m,
      candles1h = candles1h,
      candles4h = candles4h,
      feeProfile = settings.feeProfileFor(exchange, symbol),
      radarTop5 = scan?.top7Radar.orEmpty(),
      includesLiveFormingCandle = true,
    )
  }

  private fun startPublicServerClockSyncLoop() {
    clockSyncJob?.cancel()
    clockSyncJob = viewModelScope.launch {
      syncPublicServerClockNow()
      while (isActive) {
        delay(ClockDriftGuard.SYNC_INTERVAL_MS)
        syncPublicServerClockNow()
      }
    }
  }

  private suspend fun syncPublicServerClockNow() {
    val exchange = _uiState.value.botState.config.targetExchange
    val before = clockDriftGuard.snapshot()
    publicServerClockSync.syncPublicServerClock(exchange, clockDriftGuard)
    val after = clockDriftGuard.snapshot()
    if (after != before) {
      repository.saveClockSyncSnapshot(after)
      lastPersistedClockSnapshot = after
    }
    val check = clockDriftGuard.evaluate(System.currentTimeMillis())
    if (!check.allowed && check.reasonCode == ClockDriftGuard.REASON_DRIFT) {
      LiveGuardAlertNotifier.dispatchIfEligible(
        context = getApplication(),
        executionMode = _uiState.value.botState.executionMode,
        reason = LiveGuardAlertPolicy.Reason.CLOCK_DRIFT_EXCEEDED,
        detail = check.reasonDetail,
      )
    }
  }

  private fun currentLiveQuoteBalance(): Double {
    val bot = _uiState.value.botState
    val quote = bot.config.targetExchange.quoteCurrency
    return availableSpotQuoteBalance(_uiState.value.liveApiStatusByExchange[bot.config.targetExchange], quote)
  }

  private fun refreshDrawdownFromCurrentEquity() {
    val bot = _uiState.value.botState
    val equity = DailyDrawdownBreaker.currentEquity(
      botState = bot,
      liveAvailableQuoteBalance = currentLiveQuoteBalance(),
    )
    dailyDrawdownState = DailyDrawdownBreaker.evaluate(
      previous = dailyDrawdownState,
      currentEquity = equity,
      nowMillis = System.currentTimeMillis(),
    ).state
  }

  private fun evaluateNewBuySafety(
    intent: NewEntrySafetyGate.Intent = NewEntrySafetyGate.Intent.NEW_BUY,
  ): NewEntrySafetyGate.Decision {
    val bot = _uiState.value.botState
    val equity = DailyDrawdownBreaker.currentEquity(
      botState = bot,
      liveAvailableQuoteBalance = currentLiveQuoteBalance(),
    )
    return NewEntrySafetyGate.evaluate(
      intent = intent,
      clockGuard = clockDriftGuard,
      drawdownState = dailyDrawdownState,
      currentEquity = equity,
      apiBreaker = apiErrorRateBreaker,
      nowMillis = System.currentTimeMillis(),
    )
  }

  private suspend fun persistSafetyStateIfChanged() {
    if (DailyDrawdownBreaker.hasChanged(lastPersistedDrawdownState, dailyDrawdownState)) {
      repository.saveDailyDrawdownBreaker(dailyDrawdownState)
      lastPersistedDrawdownState = dailyDrawdownState
      if (dailyDrawdownState.tripped) {
        LiveGuardAlertNotifier.dispatchIfEligible(
          context = getApplication(),
          executionMode = _uiState.value.botState.executionMode,
          reason = LiveGuardAlertPolicy.Reason.DAILY_DRAWDOWN_BREAKER,
          detail = "DAILY_DRAWDOWN_BREAKER: ${"%.2f".format(java.util.Locale.US, dailyDrawdownState.drawdownPct)}% ≥ ${"%.2f".format(java.util.Locale.US, dailyDrawdownState.thresholdPct)}%.",
        )
      }
    }
    val clock = clockDriftGuard.snapshot()
    if (clock != lastPersistedClockSnapshot) {
      repository.saveClockSyncSnapshot(clock)
      lastPersistedClockSnapshot = clock
    }
  }

  private fun maybeDispatchLiveGuardForGate(decision: NewEntrySafetyGate.Decision) {
    val reason = when (decision.reasonCode) {
      ClockDriftGuard.REASON_DRIFT, ClockDriftGuard.REASON_UNSYNCED, ClockDriftGuard.REASON_SYNC_FAILED, ClockDriftGuard.REASON_STALE ->
        LiveGuardAlertPolicy.Reason.CLOCK_DRIFT_EXCEEDED
      DailyDrawdownBreaker.REASON_CODE -> LiveGuardAlertPolicy.Reason.DAILY_DRAWDOWN_BREAKER
      else -> return
    }
    LiveGuardAlertNotifier.dispatchIfEligible(
      context = getApplication(),
      executionMode = _uiState.value.botState.executionMode,
      reason = reason,
      detail = decision.reasonDetail,
    )
  }

  private fun syncForegroundServiceForCurrentBot() {
    val state = _uiState.value
    val hasActiveLive = state.botState.openPositions.any { it.isLiveOrder }
    val hasActivePending = state.botState.pendingOrders.any { it.isActive }
    val shouldStopForVps = state.executionConfig.isVpsCloud &&
      ExecutionEngineMode.shouldStopForegroundServiceForVps(hasActiveLive, hasActivePending)
    if (shouldStopForVps || (!state.botState.isRunning && !hasActiveLive && !hasActivePending)) {
      BotTradingForegroundService.stop(getApplication())
    } else {
      BotTradingForegroundService.startOrSync(getApplication())
    }
  }

  companion object {
    const val MAX_BOT_ACTIVE_PAIRS = 7
    const val MASSIVE_24H_SURGE_THRESHOLD_PCT = 6.0
    const val MASSIVE_24H_DROP_THRESHOLD_PCT = -6.0
    const val RAPID_STEP_MOVE_THRESHOLD_PCT = 2.5

    fun applyManualRrToAnalysis(
      analysis: MarketAnalysisState?,
      settings: AppSettings,
    ): MarketAnalysisState? {
      if (analysis == null) return null
      val manualRr = settings.sanitizedManualRrRatio() ?: return analysis
      val plan = analysis.opportunityPlan
      val feeProfile = settings.feeProfileFor(analysis.exchange, analysis.symbol)
      val projection = RrTargetCalculator.computeTarget(
        exchange = analysis.exchange,
        pair = analysis.symbol,
        entryPrice = plan.buyPullbackPrice,
        stopLossPrice = plan.stopLossPrice,
        feeProfile = feeProfile,
        targetRrRatio = manualRr,
        isMakerOrder = false,
      ) ?: return analysis
      return analysis.copy(
        opportunityPlan = plan.copy(
          targetTakeProfitPrice = projection.targetPrice,
          takeProfitPct = projection.grossGainPct,
          netProfitAfterFeePct = projection.netProfitAfterFeePct,
          breakevenPrice = projection.breakEvenPrice,
          riskRewardRatio = manualRr,
        ),
      )
    }

    fun applyStrategyAdvisoryToBotConfig(
      oldConfig: BotConfig,
      advisory: BotStrategyAdvisory,
      feeProfile: ExchangeFeeProfile,
    ): BotConfig {
      val primaryPair = oldConfig.activePairs.firstOrNull() ?: oldConfig.targetExchange.pairs.first()
      val quote = oldConfig.targetExchange.quoteCurrencyForPair(primaryPair)
      val minOrderFloor = if (quote.equals("IDR", ignoreCase = true)) 10_000.0 else 5.0
      val prevRatio = (oldConfig.capitalAllocationPct.coerceIn(10, 100) / 100.0)
      val defaultNormal = if (quote.equals("IDR", ignoreCase = true)) 5_000_000.0 else 500.0
      val normalCapital = (oldConfig.orderCapital / prevRatio).takeIf { it > 0.0 && it.isFinite() } ?: defaultNormal
      val scaledCapital = maxOf(
        minOrderFloor,
        round((normalCapital * (advisory.recommendedCapitalAllocationPct / 100.0)) * 100.0) / 100.0,
      )
      val minTpFloor = round((feeProfile.minRequiredTpPct + 0.25) * 100.0) / 100.0
      val safeTp = maxOf(advisory.recommendedTakeProfitPct, minTpFloor)
      val keepProfitOnlyGuard = oldConfig.isProfitOnlyGuardActive || advisory.recommendedHoldUntilProfit
      return BotRiskEvaluator.normalizeAndValidateBotConfig(
        oldConfig.copy(
          strategy = advisory.recommendedStrategy,
          entryTimeframe = advisory.recommendedEntryTimeframe,
          macroGuardrailEnabled = advisory.recommendedMacroGuardrail,
          holdUntilProfitEnabled = keepProfitOnlyGuard,
          noLossSellEnabled = keepProfitOnlyGuard,
          trailingStopEnabled = if (keepProfitOnlyGuard) true else advisory.recommendedTrailingStop,
          takeProfitPercent = round(safeTp * 100.0) / 100.0,
          stopLossPercent = round(advisory.recommendedStopLossPct * 100.0) / 100.0,
          maxOpenPositions = advisory.recommendedMaxPositions.coerceAtLeast(1),
          capitalAllocationPct = advisory.recommendedCapitalAllocationPct.coerceIn(10, 100),
          orderCapital = scaledCapital,
        ),
      )
    }

    fun normalizeOpportunityBotConfig(
      oldConfig: BotConfig,
      analysis: MarketAnalysisState,
      feeProfile: ExchangeFeeProfile,
    ): BotConfig {
      val oldQuote = oldConfig.activePairs.firstOrNull()?.let {
        oldConfig.targetExchange.quoteCurrencyForPair(it)
      } ?: oldConfig.targetExchange.quoteCurrency
      val newExchange = analysis.exchange
      val newQuote = newExchange.quoteCurrencyForPair(analysis.symbol)
      val minOrderFloor = if (newQuote.equals("IDR", ignoreCase = true)) 10_000.0 else 5.0
      val rawCapital = if (!oldQuote.equals(newQuote, ignoreCase = true)) {
        val base = if (newQuote.equals("IDR", ignoreCase = true)) 5_000_000.0 else 500.0
        base * (oldConfig.capitalAllocationPct.coerceIn(1, 100) / 100.0)
      } else {
        oldConfig.orderCapital
      }
      val adjustedCapital = maxOf(minOrderFloor, rawCapital)
      val updatedPairs = if (oldConfig.targetExchange == newExchange) {
        val sameQuoteExisting = oldConfig.activePairs.filter {
          newExchange.quoteCurrencyForPair(it).equals(newQuote, ignoreCase = true)
        }
        (listOf(analysis.symbol) + sameQuoteExisting).distinct().take(7).toSet()
      } else {
        setOf(analysis.symbol)
      }
      val minTpFloor = round((feeProfile.minRequiredTpPct + 0.15) * 100.0) / 100.0
      val plan = analysis.opportunityPlan
      return oldConfig.copy(
        targetExchange = newExchange,
        activePairs = updatedPairs,
        maxOpenPositions = maxOf(oldConfig.maxOpenPositions, updatedPairs.size).coerceIn(1, MAX_BOT_ACTIVE_PAIRS),
        entryTimeframe = plan.recommendedTimeframe,
        orderCapital = adjustedCapital,
        takeProfitPercent = maxOf(round(plan.takeProfitPct * 100.0) / 100.0, minTpFloor),
        stopLossPercent = round(plan.stopLossPct * 100.0) / 100.0,
      )
    }

    fun syncBotConfigToExchange(
      oldConfig: BotConfig,
      newExchange: Exchange,
      feeProfile: ExchangeFeeProfile,
      preferredPair: String? = null,
    ): BotConfig {
      val oldPrimaryPair = oldConfig.activePairs.firstOrNull() ?: oldConfig.targetExchange.pairs.first()
      val oldQuote = oldConfig.targetExchange.quoteCurrencyForPair(oldPrimaryPair)

      val targetPairs = if (oldConfig.targetExchange == newExchange) {
        val validExisting = oldConfig.activePairs.filter { it.isNotBlank() }
        if (validExisting.isNotEmpty()) validExisting.toSet() else newExchange.pairs.take(3).toSet()
      } else {
        val preferred = preferredPair?.trim()?.uppercase()?.takeIf { candidate ->
          candidate.isNotBlank() && (
            candidate in newExchange.pairs ||
              candidate.endsWith("/${newExchange.quoteCurrency}", ignoreCase = true)
            )
        }
        val defaults = newExchange.pairs.take(3)
        if (preferred != null) {
          (listOf(preferred) + defaults).distinct().take(MAX_BOT_ACTIVE_PAIRS).toSet()
        } else {
          defaults.toSet()
        }
      }

      val newPrimaryPair = targetPairs.firstOrNull() ?: newExchange.pairs.first()
      val newQuote = newExchange.quoteCurrencyForPair(newPrimaryPair)
      val minOrderFloor = if (newQuote.equals("IDR", ignoreCase = true)) 10_000.0 else 5.0
      val allocRatio = oldConfig.capitalAllocationPct.coerceIn(10, 100) / 100.0
      val rawCapital = if (!oldQuote.equals(newQuote, ignoreCase = true)) {
        val defaultBase = if (newQuote.equals("IDR", ignoreCase = true)) 5_000_000.0 else 500.0
        defaultBase * allocRatio
      } else {
        oldConfig.orderCapital
      }
      val adjustedCapital = maxOf(minOrderFloor, round(rawCapital * 100.0) / 100.0)
      val minTpFloor = round((feeProfile.minRequiredTpPct + 0.15) * 100.0) / 100.0
      val nextTp = maxOf(oldConfig.strategy.tpFor(newExchange), minTpFloor)
      val nextSl = oldConfig.strategy.slFor(newExchange)
      val oldDefaultTrail = BotRiskEvaluator.defaultTrailingPullbackFor(oldConfig.targetExchange)
      val nextTrail = if (kotlin.math.abs(oldConfig.trailingPullbackPercent - oldDefaultTrail) < 0.01) {
        BotRiskEvaluator.defaultTrailingPullbackFor(newExchange)
      } else {
        oldConfig.trailingPullbackPercent
      }

      return BotRiskEvaluator.normalizeAndValidateBotConfig(
        oldConfig.copy(
          targetExchange = newExchange,
          activePairs = targetPairs,
          maxOpenPositions = maxOf(oldConfig.maxOpenPositions, targetPairs.size).coerceIn(1, 7),
          orderCapital = adjustedCapital,
          takeProfitPercent = round(nextTp * 100.0) / 100.0,
          stopLossPercent = round(nextSl * 100.0) / 100.0,
          trailingPullbackPercent = nextTrail,
        ),
      )
    }

    fun detectMovementAlarmsFromQuotes(
      exchange: Exchange,
      quotesByPair: Map<String, Pair<Double, Double>>,
      previousPricesByPair: Map<String, Double> = emptyMap(),
      dismissedAlarmKeys: Set<String> = emptySet(),
      nowMillis: Long = System.currentTimeMillis(),
      alertSettings: MomentumAlertSettings = MomentumAlertSettings(),
    ): List<MarketMovementAlarm> {
      return MomentumAlertEvaluator.evaluateTickerQuotes(
        exchange = exchange,
        quotesByPair = quotesByPair,
        previousPricesByPair = previousPricesByPair,
        alertSettings = alertSettings,
        dismissedAlarmKeys = dismissedAlarmKeys,
        nowMillis = nowMillis,
        useBreakoutTypeForRapidSurge = false,
      )
    }

    /**
     * Preserves isRunning = true across restarts for BOTH Paper Simulation and Live Spot Trade-Only
     * bots as long as internet / stored encrypted credentials exist, stopping only on explicit user action
     * or missing Live credentials.
     */
    fun resolveRestoredBotRunningState(
      persistedBot: BotState,
      hasStoredCredentialsForTarget: Boolean,
    ): BotState {
      return if (
        persistedBot.isRunning &&
        persistedBot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY &&
        !hasStoredCredentialsForTarget
      ) {
        persistedBot.copy(isRunning = false)
      } else {
        persistedBot
      }
    }
  }
}

