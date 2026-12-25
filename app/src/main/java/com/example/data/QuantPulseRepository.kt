package com.example.data

import com.example.data.bot.AdaptiveBotOrchestrator
import com.example.data.bot.ClockDriftGuard
import com.example.data.bot.DailyDrawdownBreaker
import com.example.data.bot.BacktestSimulator
import com.example.data.bot.DowntrendStrategyEngine
import com.example.data.bot.FullMarketScanSnapshot
import com.example.data.bot.FullMarketScreener
import com.example.data.bot.MultiSlotPortfolioManager
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PerAssetDirectionAnalyzer
import com.example.data.bot.PositionRecoveryManager
import com.example.data.local.ExchangeApiCredentials
import com.example.data.local.PersistedAppData
import com.example.data.local.SettingsDataStore
import com.example.data.local.SignalLedgerDatabaseHelper
import com.example.data.local.SignalLedgerEvaluator
import com.example.data.network.ExchangeCandleBundle
import com.example.data.network.ExchangePolicyDetector
import com.example.data.network.LiveExchangeDataSource
import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.PolicyDetectionBundle
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.ExchangePolicyAlert
import com.example.model.ExchangePolicySnapshot
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.MarketPriceQuote
import com.example.model.OhlcvCandle
import com.example.model.ShortTimeframe
import com.example.model.SyncedExchangeFeeSchedule
import android.util.Log
import com.example.model.TopCoinOpportunity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow

/** K1 — Single Source of Truth macro timeframe for all bot decisions, diagnostics, and ledger recording. */
val BOT_MACRO_TIMEFRAME: MacroTimeframe = MacroTimeframe.D1

class QuantPulseRepository(
  private val settingsDataStore: SettingsDataStore,
  private val signalLedgerHelper: SignalLedgerDatabaseHelper? = null,
  private val liveExchangeDataSource: LiveExchangeDataSource = LiveExchangeDataSource(),
  val indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
  val paperBotEngine: PaperTradingBotEngine = PaperTradingBotEngine(),
  val liveSpotTradingClient: LiveSpotTradingClient = LiveSpotTradingClient(),
  val policyDetector: ExchangePolicyDetector = ExchangePolicyDetector(),
  val fullMarketScreener: FullMarketScreener = FullMarketScreener(indicatorEngine),
  val adaptiveOrchestrator: AdaptiveBotOrchestrator = AdaptiveBotOrchestrator(),
  val downtrendStrategyEngine: DowntrendStrategyEngine = DowntrendStrategyEngine(indicatorEngine),
  val multiSlotManager: MultiSlotPortfolioManager = MultiSlotPortfolioManager(),
  val positionRecoveryManager: PositionRecoveryManager = PositionRecoveryManager(),
  val perAssetDirectionAnalyzer: PerAssetDirectionAnalyzer = PerAssetDirectionAnalyzer(indicatorEngine),
  val backtestSimulator: BacktestSimulator = BacktestSimulator(indicatorEngine),
) {
  val appDataFlow: Flow<PersistedAppData> = settingsDataStore.appDataFlow

  fun getCachedBestBidAsk(exchange: Exchange, symbol: String): Pair<Double, Double>? =
    liveExchangeDataSource.getCachedBestBidAsk(exchange, symbol)

  suspend fun fetchHistoricalCandlesForBacktest(
    exchange: Exchange,
    symbol: String,
    timeframe: ShortTimeframe,
    limit: Int = 120,
  ): List<OhlcvCandle> {
    val direct = try {
      if (limit >= 1000) {
        liveExchangeDataSource.fetchBacktestClosedCandles(exchange, symbol, timeframe, limit)
      } else {
        liveExchangeDataSource.fetchMultiTimeframeCandles(exchange, symbol, limit)[timeframe].orEmpty()
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.w(TAG, "fetchMultiTimeframeCandles failed for ${exchange.id}|$symbol (${timeframe.key}): ${e.message}")
      emptyList()
    }
    return direct
  }

  suspend fun fetchLiveCandlesAndAnalyze(
    exchange: Exchange,
    symbol: String,
    macroTf: MacroTimeframe,
    chartTf: ChartTimeframe,
    feeProfile: ExchangeFeeProfile = AppSettings().feeProfileFor(exchange),
  ): Result<Pair<ExchangeCandleBundle, MarketAnalysisState>> {
    return try {
      val bundle = liveExchangeDataSource.fetchAllCandlesAndTicker(exchange, symbol)
      val baseAnalysis = recomputeAnalysisPure(
        bundle = bundle,
        macroTf = macroTf,
        chartTf = chartTf,
        feeProfile = feeProfile,
      )
      val auditedBotAnalysis = if (macroTf == BOT_MACRO_TIMEFRAME) {
        syncSignalLedgerAudit(
          analysis = baseAnalysis,
          bundle = bundle,
          feeProfile = feeProfile,
          recordNewSignal = true,
        )
      } else {
        val botBase = botAnalysisFor(
          bundle = bundle,
          chartTf = chartTf,
          feeProfile = feeProfile,
        )
        syncSignalLedgerAudit(
          analysis = botBase,
          bundle = bundle,
          feeProfile = feeProfile,
          recordNewSignal = true,
        )
      }
      val auditedAnalysis = if (macroTf == BOT_MACRO_TIMEFRAME) {
        auditedBotAnalysis
      } else {
        baseAnalysis.copy(
          strategyAccuracyRows = auditedBotAnalysis.strategyAccuracyRows,
          primaryAccuracyBadge = auditedBotAnalysis.primaryAccuracyBadge,
          recentSignalHistory = auditedBotAnalysis.recentSignalHistory,
          isPrimaryStrategyHighRisk = auditedBotAnalysis.isPrimaryStrategyHighRisk,
        )
      }
      Result.success(bundle to auditedAnalysis)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  suspend fun fetchLiveTicker(exchange: Exchange, symbol: String): Result<LiveTickerSnapshot> {
    return try {
      Result.success(liveExchangeDataSource.fetchLiveTicker(exchange, symbol))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  suspend fun fetchSupportedPairs(exchange: Exchange): List<String> =
    liveExchangeDataSource.fetchExchangeSupportedPairs(exchange)

  suspend fun fetchTopCoinOpportunities(
    exchange: Exchange,
    timeframe: ShortTimeframe = ShortTimeframe.M15,
    settings: AppSettings = AppSettings(),
  ): List<TopCoinOpportunity> =
    liveExchangeDataSource.fetchTopCoinOpportunities(exchange, timeframe, settings)

  suspend fun fetchAllExchangesMomentumScanner(
    timeframe: ShortTimeframe = ShortTimeframe.M15,
    settings: AppSettings = AppSettings(),
  ): Map<Exchange, List<TopCoinOpportunity>> =
    liveExchangeDataSource.fetchAllExchangesMomentumScanner(timeframe, settings)

  suspend fun fetchAllMarketPrices(exchange: Exchange): Map<String, MarketPriceQuote> =
    liveExchangeDataSource.fetchAllMarketPrices(exchange)

  suspend fun scanFullExchangeAltcoins(
    exchange: Exchange,
    settings: AppSettings = AppSettings(),
    forceRefresh: Boolean = false,
  ): Result<FullMarketScanSnapshot> = try {
    Result.success(
      fullMarketScreener.scanExchange(
        exchange = exchange,
        provider = liveExchangeDataSource,
        settings = settings,
        forceRefresh = forceRefresh,
        maxStage2Candidates = FullMarketScreener.STAGE2_RADAR_FETCH_COUNT,
      ),
    )
  } catch (e: CancellationException) {
    throw e
  } catch (e: Exception) {
    Result.failure(e)
  }

  suspend fun syncExchangeFeeSchedule(
    exchange: Exchange,
    pair: String,
    credentials: ExchangeApiCredentials?,
  ): Result<SyncedExchangeFeeSchedule> {
    return try {
      val schedule = if (credentials != null) {
        liveSpotTradingClient.fetchAuthenticatedExchangeFees(
          credentials = credentials,
          pair = pair,
          publicFallbackFetcher = { ex, sym ->
            liveExchangeDataSource.fetchPublicExchangeFeeSchedule(ex, sym)
          },
        )
      } else {
        liveExchangeDataSource.fetchPublicExchangeFeeSchedule(exchange, pair)
      }
      Result.success(schedule)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  fun observeBinanceStream(symbol: String): Flow<LiveTickerSnapshot> =
    liveExchangeDataSource.observeBinanceMiniTicker(symbol)

  /** Pure market analysis computation with zero SQLite / ledger I/O (safe inside mutex or _uiState.update). */
  fun recomputeAnalysisPure(
    bundle: ExchangeCandleBundle,
    macroTf: MacroTimeframe,
    chartTf: ChartTimeframe,
    feeProfile: ExchangeFeeProfile = AppSettings().feeProfileFor(bundle.ticker.exchange, bundle.ticker.symbol),
    previousAudited: MarketAnalysisState? = null,
  ): MarketAnalysisState {
    val base = indicatorEngine.buildMarketAnalysis(
      exchange = bundle.ticker.exchange,
      symbol = bundle.ticker.symbol,
      ticker = bundle.ticker,
      selectedMacroTf = macroTf,
      selectedChartTf = chartTf,
      shortTermCandles = bundle.shortTermCandles,
      longTermCandles = bundle.longTermCandles,
      feeProfile = feeProfile,
      orderbookDepth = bundle.orderbookDepth,
    )
    val validityAdjusted = if (!bundle.isDataValid) {
      base.copy(
        isDataValid = false,
        dataInvalidReasonId = bundle.dataInvalidReasonId
          ?: base.dataInvalidReasonId
          ?: "Data timeframe tidak valid — entry ditahan (fail-closed).",
      )
    } else {
      base
    }
    val samePair = previousAudited != null &&
      previousAudited.exchange == validityAdjusted.exchange &&
      previousAudited.symbol == validityAdjusted.symbol
    return if (samePair) {
      validityAdjusted.copy(
        strategyAccuracyRows = previousAudited.strategyAccuracyRows,
        primaryAccuracyBadge = previousAudited.primaryAccuracyBadge,
        recentSignalHistory = previousAudited.recentSignalHistory,
        isPrimaryStrategyHighRisk = previousAudited.isPrimaryStrategyHighRisk,
      )
    } else {
      validityAdjusted
    }
  }

  /** Pure bot analysis anchored strictly to K1 [BOT_MACRO_TIMEFRAME] with zero SQLite / ledger I/O. */
  fun botAnalysisFor(
    bundle: ExchangeCandleBundle,
    chartTf: ChartTimeframe,
    feeProfile: ExchangeFeeProfile = AppSettings().feeProfileFor(bundle.ticker.exchange, bundle.ticker.symbol),
    previousAudited: MarketAnalysisState? = null,
  ): MarketAnalysisState = recomputeAnalysisPure(
    bundle = bundle,
    macroTf = BOT_MACRO_TIMEFRAME,
    chartTf = chartTf,
    feeProfile = feeProfile,
    previousAudited = previousAudited,
  )

  fun recomputeWithUpdatedBundle(
    bundle: ExchangeCandleBundle,
    macroTf: MacroTimeframe,
    chartTf: ChartTimeframe,
    feeProfile: ExchangeFeeProfile = AppSettings().feeProfileFor(bundle.ticker.exchange),
  ): MarketAnalysisState {
    val baseAnalysis = recomputeAnalysisPure(
      bundle = bundle,
      macroTf = macroTf,
      chartTf = chartTf,
      feeProfile = feeProfile,
    )
    val botAudited = if (macroTf == BOT_MACRO_TIMEFRAME) {
      syncSignalLedgerAudit(
        analysis = baseAnalysis,
        bundle = bundle,
        feeProfile = feeProfile,
        recordNewSignal = false,
      )
    } else {
      syncSignalLedgerAudit(
        analysis = botAnalysisFor(bundle = bundle, chartTf = chartTf, feeProfile = feeProfile),
        bundle = bundle,
        feeProfile = feeProfile,
        recordNewSignal = false,
      )
    }
    return if (macroTf == BOT_MACRO_TIMEFRAME) {
      botAudited
    } else {
      baseAnalysis.copy(
        strategyAccuracyRows = botAudited.strategyAccuracyRows,
        primaryAccuracyBadge = botAudited.primaryAccuracyBadge,
        recentSignalHistory = botAudited.recentSignalHistory,
        isPrimaryStrategyHighRisk = botAudited.isPrimaryStrategyHighRisk,
      )
    }
  }

  private fun syncSignalLedgerAudit(
    analysis: MarketAnalysisState,
    bundle: ExchangeCandleBundle,
    feeProfile: ExchangeFeeProfile,
    recordNewSignal: Boolean,
  ): MarketAnalysisState {
    val helper = signalLedgerHelper ?: return analysis
    return runCatching {
      val candles15m = indicatorEngine.synchronizeCandlesWithLivePrice(
        bundle.shortTermCandles[ShortTimeframe.M15].orEmpty(),
        analysis.price,
      )
      helper.evaluatePendingSignals(
        exchange = analysis.exchange,
        pair = analysis.symbol,
        candles = candles15m,
        livePrice = analysis.price,
        feeProfile = feeProfile,
        nowMillis = analysis.updatedAtMillis,
      )
      val primaryStrategyName = indicatorEngine.preferredAccuracyStrategyNameForRegime(analysis.marketRegime)
      if (recordNewSignal && !analysis.opportunityPlan.isNoTradeZone) {
        val plan = analysis.opportunityPlan
        helper.recordSignalIfValid(
          exchange = analysis.exchange,
          pair = analysis.symbol,
          timeframe = plan.recommendedTimeframe.key,
          strategyName = primaryStrategyName,
          marketRegime = analysis.marketRegime,
          entryPrice = plan.buyPullbackPrice,
          breakevenPrice = plan.breakevenPrice,
          netTpPrice = plan.targetTakeProfitPrice,
          slPrice = plan.stopLossPrice,
          createdAtMillis = analysis.updatedAtMillis,
        )
      }
      val history = helper.getHistory(analysis.exchange, analysis.symbol, limit = 40)
      val accuracyHistory = helper.getAllForAccuracy(analysis.exchange, analysis.symbol)
      val mergedRows = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(
        backtestRows = analysis.strategyAccuracyRows,
        history = accuracyHistory,
      )
      val (badge, isHighRisk) = SignalLedgerEvaluator.buildPrimaryAccuracyBadge(
        rows = mergedRows,
        preferredStrategyName = primaryStrategyName,
      )
      analysis.copy(
        strategyAccuracyRows = mergedRows,
        primaryAccuracyBadge = badge,
        recentSignalHistory = history,
        isPrimaryStrategyHighRisk = isHighRisk,
      )
    }.getOrElse { err ->
      Log.e(TAG, "syncSignalLedgerAudit failed for ${analysis.exchange.id}|${analysis.symbol}", err)
      analysis
    }
  }

  fun computeCustomSellPlan(
    analysis: MarketAnalysisState,
    entryPrice: Double,
    feeProfile: ExchangeFeeProfile,
  ): com.example.data.quant.QuantIndicatorEngine.ComputedSellPlan {
    val selectedMacro = analysis.longTerm.firstOrNull { it.timeframe == analysis.selectedMacroTf }
      ?: analysis.longTerm.first()
    return indicatorEngine.computeMarketMakerSellPlan(
      entryPrice = entryPrice,
      livePrice = analysis.price,
      verdict = analysis.verdict,
      selectedMacro = selectedMacro,
      breakdown = analysis.technicalBreakdown,
      feeProfile = feeProfile,
    )
  }

  suspend fun inspectExchangePolicy(
    exchange: Exchange,
    pair: String,
    syncedFee: SyncedExchangeFeeSchedule?,
  ): Result<PolicyDetectionBundle> {
    return try {
      Result.success(policyDetector.inspectExchangePolicy(exchange, pair, syncedFee))
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Result.failure(e)
    }
  }

  suspend fun saveAppSettings(settings: AppSettings) = settingsDataStore.saveAppSettings(settings)
  suspend fun saveManualRrRatio(ratio: Double?) = settingsDataStore.saveManualRrRatio(ratio)
  suspend fun saveBotState(botState: BotState, markWalletConfigured: Boolean = false) =
    settingsDataStore.saveBotState(botState, markWalletConfigured)

  suspend fun loadDailyDrawdownBreaker() = settingsDataStore.loadDailyDrawdownBreaker()
  suspend fun saveDailyDrawdownBreaker(state: DailyDrawdownBreaker.BreakerState) =
    settingsDataStore.saveDailyDrawdownBreaker(state)
  suspend fun loadClockSyncSnapshot() = settingsDataStore.loadClockSyncSnapshot()
  suspend fun saveClockSyncSnapshot(snapshot: ClockDriftGuard.Snapshot) =
    settingsDataStore.saveClockSyncSnapshot(snapshot)
  suspend fun savePolicyState(
    snapshots: Map<Exchange, ExchangePolicySnapshot>,
    alerts: List<ExchangePolicyAlert>,
  ) = settingsDataStore.savePolicyState(snapshots, alerts)

  companion object {
    private const val TAG = "QuantPulseRepository"
  }
}
