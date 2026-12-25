package com.example.ui.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingFlat
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BotExecutionMode
import com.example.model.ChartIndicatorMode
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.LongTermTrend
import com.example.model.MacdTrend
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.MarketMakerSide
import com.example.model.PendingOrder
import com.example.model.MarketMovementAlarm
import com.example.model.MarketMovementAlarmType
import com.example.model.MarketRegime
import com.example.model.MarketVerdict
import com.example.model.MomentumDirection
import com.example.model.OrderbookDepthAnalysis
import com.example.model.PerAssetDirectionalReport
import com.example.model.ShortTermMomentum
import com.example.model.ShortTimeframe
import com.example.ui.QuantPulseUiState
import com.example.ui.components.AltcoinRadarSectionCard
import com.example.ui.components.AnalisaRingkasWithStrategyCard
import com.example.ui.components.FeeAndSimulationAccordionCard
import com.example.ui.components.GlossaryTermChip
import com.example.ui.components.MarketRegimeStyleBanner
import com.example.ui.components.MassiveMovementAlarmStrip
import com.example.ui.components.MultiTimeframeHorizonAccordionCard
import com.example.ui.components.PriceEmaChart
import com.example.ui.components.PrimaryStrategyAccuracyBadge
import com.example.ui.components.RrCalculatorModalBottomSheet
import com.example.ui.components.StrategyAccuracyAccordionCard
import com.example.ui.components.TechnicalAlgorithmAccordionCard
import com.example.ui.components.TechnicalBreakdownSection
import com.example.ui.components.TopCoinOpportunitiesStrip
import com.example.ui.components.TradingGlossarySheet
import com.example.ui.components.UiErrorClassifier
import com.example.ui.components.UiPreferences
import com.example.ui.components.UnifiedTradingSetupCard
import com.example.ui.components.VicoRealtimeChartPanel
import com.example.ui.components.VicoRealtimePanelTab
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
import com.example.util.CurrencyFormatter

private enum class MarketAnalysisSubTab(
  val id: String,
  val label: String,
) {
  SUMMARY("summary", "Ringkasan"),
  CHART_ORDERBOOK("chart_orderbook", "Grafik"),
  SCANNER_ALARMS("scanner_alarms", "Pemindai"),
  PROJECTION_AUDIT("projection_audit", "Audit"),
}

private enum class PemindaiAlarmTypeFilter(val id: String, val label: String) {
  ALL("all", "Semua Tipe"),
  BREAKOUT("breakout", "Lonjakan / Breakout"),
  RSI("rsi", "RSI Ekstrem"),
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
fun MarketAnalysisScreen(
  uiState: QuantPulseUiState,
  onSelectExchange: (Exchange) -> Unit,
  onOpenCoinPicker: () -> Unit,
  onSelectScannerOpportunity: (Exchange, String) -> Unit,
  onSelectScannerTimeframe: (ShortTimeframe) -> Unit,
  onRefreshScanner: () -> Unit,
  onSelectMovementAlarm: (MarketMovementAlarm) -> Unit,
  onDismissMovementAlarm: (String) -> Unit,
  onOpenAlertSettings: () -> Unit = {},
  onSelectMacroTf: (MacroTimeframe) -> Unit,
  onSelectChartTf: (ChartTimeframe) -> Unit,
  onSelectChartIndicatorMode: (ChartIndicatorMode) -> Unit,
  onSelectMarketMakerSide: (MarketMakerSide) -> Unit,
  onUpdateMarketMakerEntryPrice: (String) -> Unit,
  onUseMarketMakerBuyPriceForSell: (Double) -> Unit,
  isLiveMode: Boolean = false,
  makerGateEnabled: Boolean = true,
  pendingBuyByLevel: Map<Int, PendingOrder> = emptyMap(),
  duplicateLevels: Set<Int> = emptySet(),
  onPlaceAntriBuy: (Int, Double, Double) -> Unit = { _, _, _ -> },
  onCancelAntriBuy: (String) -> Unit = {},
  onApplyOpportunityToBot: () -> Unit,
  onArmDefensiveCapitulationBot: () -> Unit = {},
  onOpenBottomFishingCalculator: () -> Unit = {},
  onOpenFeeEditor: (Exchange) -> Unit,
  onSyncFeesNow: () -> Unit,
  onRetry: () -> Unit,
  onRefreshAltcoinRadar: () -> Unit = {},
  onTargetAltcoinInBot: (Exchange, String) -> Unit = { _, _ -> },
  onUpdateManualRrRatio: (Double?) -> Unit = {},
  onResetManualRrRatio: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val analysis = uiState.marketAnalysis
  val activeFeeProfile = uiState.settings.feeProfileFor(uiState.selectedExchange, uiState.selectedPair)
  var activeSubTab by rememberSaveable { mutableStateOf(MarketAnalysisSubTab.SUMMARY) }
  var isRrCalculatorOpen by rememberSaveable { mutableStateOf(false) }

  val context = LocalContext.current
  var readAlarmIds by remember { mutableStateOf(UiPreferences.getReadAlarmIds(context)) }
  var clearedAlarmIds by remember { mutableStateOf(UiPreferences.getClearedAlarmIds(context)) }
  var alarmExchangeFilter by rememberSaveable { mutableStateOf<String?>(null) }
  var alarmTypeFilter by rememberSaveable { mutableStateOf(PemindaiAlarmTypeFilter.ALL) }

  val visibleAlarms = remember(uiState.marketMovementAlarms, clearedAlarmIds) {
    uiState.marketMovementAlarms.filter { it.id !in clearedAlarmIds }
  }
  val unreadAlarmsCount = remember(visibleAlarms, readAlarmIds) {
    visibleAlarms.count { it.id !in readAlarmIds }
  }
  val filteredAlarms = remember(visibleAlarms, alarmExchangeFilter, alarmTypeFilter) {
    visibleAlarms.filter { alarm ->
      val exMatch = alarmExchangeFilter == null || alarm.exchange.id == alarmExchangeFilter
      val typeMatch = when (alarmTypeFilter) {
        PemindaiAlarmTypeFilter.ALL -> true
        PemindaiAlarmTypeFilter.BREAKOUT ->
          alarm.type == MarketMovementAlarmType.SHARP_SURGE ||
            alarm.type == MarketMovementAlarmType.SHARP_DROP ||
            alarm.type == MarketMovementAlarmType.PRICE_BREAKOUT
        PemindaiAlarmTypeFilter.RSI ->
          alarm.type == MarketMovementAlarmType.RSI_OVERSOLD ||
            alarm.type == MarketMovementAlarmType.RSI_OVERBOUGHT
      }
      exMatch && typeMatch
    }
  }

  LazyColumn(
    modifier = modifier.fillMaxSize(),
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    stickyHeader(key = "sticky_market_header") {
      StickyMarketTickerHeader(
        selectedExchange = uiState.selectedExchange,
        selectedPair = uiState.selectedPair,
        isInternetConnected = uiState.isInternetConnected,
        analysis = analysis,
      )
    }

    item {
      ExchangeAndPairSelectorBar(
        selectedExchange = uiState.selectedExchange,
        selectedPair = uiState.selectedPair,
        selectedMacroTf = uiState.selectedMacroTf,
        onSelectExchange = onSelectExchange,
        onOpenCoinPicker = onOpenCoinPicker,
        onSelectMacroTf = onSelectMacroTf,
      )
    }

    item {
      MarketAnalysisSubTabBar(
        selectedSubTab = activeSubTab,
        alarmsCount = unreadAlarmsCount,
        onSelectSubTab = { activeSubTab = it },
      )
    }

    if (activeSubTab == MarketAnalysisSubTab.SCANNER_ALARMS) {
      item {
        PemindaiAlarmControlBar(
          totalAlarms = visibleAlarms.size,
          unreadAlarms = unreadAlarmsCount,
          selectedExchangeId = alarmExchangeFilter,
          selectedType = alarmTypeFilter,
          onSelectExchangeId = { alarmExchangeFilter = it },
          onSelectType = { alarmTypeFilter = it },
          onMarkAllRead = {
            val next = readAlarmIds + visibleAlarms.map { it.id }
            readAlarmIds = next
            UiPreferences.setReadAlarmIds(context, next)
          },
          onClearAll = {
            val idsToClear = visibleAlarms.map { it.id }
            val nextCleared = clearedAlarmIds + idsToClear
            clearedAlarmIds = nextCleared
            UiPreferences.setClearedAlarmIds(context, nextCleared)
            idsToClear.forEach(onDismissMovementAlarm)
          },
        )
      }

      if (filteredAlarms.isNotEmpty()) {
        item {
          MassiveMovementAlarmStrip(
            exchange = uiState.selectedExchange,
            alarms = filteredAlarms,
            readAlarmIds = readAlarmIds,
            onMarkAlarmRead = { id ->
              val next = readAlarmIds + id
              readAlarmIds = next
              UiPreferences.setReadAlarmIds(context, next)
            },
            onSelectAlarm = { alarm ->
              val next = readAlarmIds + alarm.id
              readAlarmIds = next
              UiPreferences.setReadAlarmIds(context, next)
              onSelectMovementAlarm(alarm)
              activeSubTab = MarketAnalysisSubTab.SUMMARY
            },
            onDismissAlarm = { id ->
              val nextCleared = clearedAlarmIds + id
              clearedAlarmIds = nextCleared
              UiPreferences.setClearedAlarmIds(context, nextCleared)
              onDismissMovementAlarm(id)
            },
            onOpenAlertSettings = onOpenAlertSettings,
          )
        }
      } else {
        item {
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(12.dp))
              .background(CardSurface)
              .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
              .padding(14.dp)
              .testTag("pemindai_alarms_empty_state"),
          ) {
            Text(
              text = if (visibleAlarms.isEmpty()) {
                "Tidak ada alarm aktif saat ini. Pantau Radar Top 7 & RSI di bawah."
              } else {
                "Tidak ada alarm yang cocok dengan filter bursa/tipe saat ini."
              },
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
        }
      }

      item {
        AltcoinRadarSectionCard(
          exchange = uiState.selectedExchange,
          selectedPair = uiState.selectedPair,
          scanSnapshot = uiState.activeFullMarketScan(),
          isScanning = uiState.isScanningFullMarket,
          maxItems = 50,
          onRefreshScan = onRefreshAltcoinRadar,
          onInspectAltcoin = { ex, pair ->
            onSelectScannerOpportunity(ex, pair)
            activeSubTab = MarketAnalysisSubTab.SUMMARY
          },
          onTargetAltcoinInBot = onTargetAltcoinInBot,
          onOpenAllScanner = onOpenCoinPicker,
        )
      }

      item {
        TopCoinOpportunitiesStrip(
          selectedExchange = uiState.selectedExchange,
          selectedPair = uiState.selectedPair,
          selectedScannerTimeframe = uiState.selectedScannerTimeframe,
          opportunitiesByExchange = uiState.topOpportunitiesByExchange,
          isLoading = uiState.isScanningTopOpportunities,
          onSelectScannerTimeframe = onSelectScannerTimeframe,
          onRefreshScanner = onRefreshScanner,
          onSelectOpportunity = { ex, pair ->
            onSelectScannerOpportunity(ex, pair)
            activeSubTab = MarketAnalysisSubTab.SUMMARY
          },
        )
      }
    } else if (uiState.isInitialLoading && analysis == null) {
      item {
        LiveMarketLoadingCard(exchange = uiState.selectedExchange, pair = uiState.selectedPair)
      }
    } else if (uiState.marketError != null && analysis == null) {
      item {
        LiveMarketErrorCard(
          errorMessage = uiState.marketError,
          isInternetConnected = uiState.isInternetConnected,
          onRetry = onRetry,
        )
      }
    } else if (analysis != null) {
      if (uiState.marketError != null) {
        item {
          LiveMarketErrorBanner(
            errorMessage = uiState.marketError,
            isInternetConnected = uiState.isInternetConnected,
            onRetry = onRetry,
          )
        }
      }

      when (activeSubTab) {
        MarketAnalysisSubTab.SUMMARY -> {
          if (visibleAlarms.isNotEmpty()) {
            item {
              CompactAlarmSummaryPill(
                alarms = visibleAlarms,
                onOpenAlarmsTab = { activeSubTab = MarketAnalysisSubTab.SCANNER_ALARMS },
              )
            }
          }

          item {
            MarketVerdictHeroCard(
              analysis = analysis,
            )
          }

          item {
            val chartPoints = analysis.chartSeriesByTf[analysis.selectedChartTf].orEmpty()
            val chartTitle = when (uiState.selectedChartIndicatorMode) {
              ChartIndicatorMode.EMA -> "Grafik Harga & EMA (${analysis.symbol})"
              ChartIndicatorMode.BOLLINGER_BANDS -> "Grafik & Bollinger Bands (${analysis.symbol})"
              ChartIndicatorMode.BOTH -> "Grafik, EMA & BB (${analysis.symbol})"
            }
            PriceEmaChart(
              title = chartTitle,
              points = chartPoints,
              quoteCurrency = analysis.quoteCurrency,
              selectedTf = analysis.selectedChartTf,
              indicatorMode = uiState.selectedChartIndicatorMode,
              onSelectTf = onSelectChartTf,
              onSelectIndicatorMode = onSelectChartIndicatorMode,
              isPositiveTrend = analysis.confluenceScore >= 0,
              entryLevelPrice = analysis.opportunityPlan.buyPullbackPrice,
              breakEvenLevelPrice = analysis.opportunityPlan.breakevenPrice,
              takeProfitLevelPrice = analysis.opportunityPlan.targetTakeProfitPrice,
              stopLossLevelPrice = analysis.opportunityPlan.stopLossPrice,
              showVolumeHistogram = true,
              chartHeight = 212.dp,
            )
          }

          uiState.perAssetDirectionalReport?.let { directionalReport ->
            item {
              PerAssetDirectionalReportCard(report = directionalReport)
            }
          }

          item {
            UnifiedTradingSetupCard(
              analysis = analysis,
              marketMakerPlan = uiState.customMarketMakerPlan ?: analysis.marketMakerPlan,
              selectedMarketMakerSide = uiState.selectedMarketMakerSide,
              marketMakerEntryPriceInput = uiState.marketMakerEntryPriceInput,
              isLiveBotMode = uiState.botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
              onSelectMarketMakerSide = onSelectMarketMakerSide,
              onUpdateMarketMakerEntryPrice = onUpdateMarketMakerEntryPrice,
              onUseMarketMakerBuyPriceForSell = onUseMarketMakerBuyPriceForSell,
              isLiveMode = isLiveMode,
              makerGateEnabled = makerGateEnabled,
              pendingBuyByLevel = pendingBuyByLevel,
              duplicateLevels = duplicateLevels,
              onPlaceAntriBuy = onPlaceAntriBuy,
              onCancelAntriBuy = onCancelAntriBuy,
              onApplyOpportunityToBot = onApplyOpportunityToBot,
              onArmDefensiveCapitulationBot = onArmDefensiveCapitulationBot,
              onOpenBottomFishingCalculator = onOpenBottomFishingCalculator,
              manualRrRatio = uiState.settings.manualRrRatio,
              onOpenRrCalculator = { isRrCalculatorOpen = true },
            )
          }

          item {
            AltcoinRadarSectionCard(
              exchange = uiState.selectedExchange,
              selectedPair = uiState.selectedPair,
              scanSnapshot = uiState.activeFullMarketScan(),
              isScanning = uiState.isScanningFullMarket,
              maxItems = 4,
              onRefreshScan = onRefreshAltcoinRadar,
              onInspectAltcoin = onSelectScannerOpportunity,
              onTargetAltcoinInBot = onTargetAltcoinInBot,
              onOpenAllScanner = onOpenCoinPicker,
            )
          }

          item {
            AnalisaRingkasWithStrategyCard(
              analysis = analysis,
              onSelectChartTf = onSelectChartTf,
              onSelectMacroTf = onSelectMacroTf,
            )
          }

          item {
            OrderbookMicrostructureCard(
              orderbook = analysis.orderbookDepth,
              quoteCurrency = analysis.quoteCurrency,
              expandedDetails = false,
            )
          }
        }

        MarketAnalysisSubTab.CHART_ORDERBOOK -> {
          item {
            val chartPoints = analysis.chartSeriesByTf[analysis.selectedChartTf].orEmpty()
            val chartTitle = when (uiState.selectedChartIndicatorMode) {
              ChartIndicatorMode.EMA -> "Harga, Volume & EMA (${analysis.symbol})"
              ChartIndicatorMode.BOLLINGER_BANDS -> "Harga, Volume & BB (${analysis.symbol})"
              ChartIndicatorMode.BOTH -> "Harga, EMA & BB (${analysis.symbol})"
            }
            PriceEmaChart(
              title = chartTitle,
              points = chartPoints,
              quoteCurrency = analysis.quoteCurrency,
              selectedTf = analysis.selectedChartTf,
              indicatorMode = uiState.selectedChartIndicatorMode,
              onSelectTf = onSelectChartTf,
              onSelectIndicatorMode = onSelectChartIndicatorMode,
              isPositiveTrend = analysis.confluenceScore >= 0,
              entryLevelPrice = analysis.opportunityPlan.buyPullbackPrice,
              breakEvenLevelPrice = analysis.opportunityPlan.breakevenPrice,
              takeProfitLevelPrice = analysis.opportunityPlan.targetTakeProfitPrice,
              stopLossLevelPrice = analysis.opportunityPlan.stopLossPrice,
              showVolumeHistogram = true,
              chartHeight = 228.dp,
            )
          }

          uiState.perAssetDirectionalReport?.let { directionalReport ->
            item {
              PerAssetDirectionalReportCard(report = directionalReport)
            }
          }

          item {
            val chartPoints = analysis.chartSeriesByTf[analysis.selectedChartTf].orEmpty()
            VicoRealtimeChartPanel(
              symbol = analysis.symbol,
              quoteCurrency = analysis.quoteCurrency,
              selectedTf = analysis.selectedChartTf,
              points = chartPoints,
              momentumIndicators = analysis.momentumIndicators,
              defaultTab = VicoRealtimePanelTab.RSI,
            )
          }

          item {
            OrderbookMicrostructureCard(
              orderbook = analysis.orderbookDepth,
              quoteCurrency = analysis.quoteCurrency,
              expandedDetails = true,
            )
          }

          item {
            TechnicalBreakdownSection(
              symbol = analysis.symbol,
              quoteCurrency = analysis.quoteCurrency,
              breakdown = analysis.technicalBreakdown,
            )
          }
        }

        MarketAnalysisSubTab.SCANNER_ALARMS -> Unit

        MarketAnalysisSubTab.PROJECTION_AUDIT -> {
          item {
            StrategyAccuracyAccordionCard(
              exchange = analysis.exchange,
              pair = analysis.symbol,
              marketRegime = analysis.marketRegime,
              accuracyRows = analysis.strategyAccuracyRows,
              recentHistory = analysis.recentSignalHistory,
            )
          }

          item {
            FeeAndSimulationAccordionCard(
              exchange = analysis.exchange,
              pair = analysis.symbol,
              feeSpec = analysis.feeSpec,
              feeProfile = activeFeeProfile,
              estimatedSlippagePct = analysis.estimatedSlippagePct,
              plan = analysis.opportunityPlan,
              isSyncingFees = uiState.isSyncingFees,
              onOpenFeeEditor = { onOpenFeeEditor(analysis.exchange) },
              onSyncFeesNow = onSyncFeesNow,
            )
          }

          item {
            MultiTimeframeHorizonAccordionCard(
              quoteCurrency = analysis.quoteCurrency,
              setups = analysis.multiTimeframeSetups,
            )
          }

          item {
            TechnicalAlgorithmAccordionCard(
              symbol = analysis.symbol,
              quoteCurrency = analysis.quoteCurrency,
              breakdown = analysis.technicalBreakdown,
              content = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                  SectionHeader(
                    title = "Proyeksi Momentum Jangka Pendek",
                    subtitle = "Dihitung real-time dari candle 5m, 10m (Resampled), 15m, & 1H",
                  )
                  ShortTermMomentumGrid(shortTermMap = analysis.shortTerm)
                  SectionHeader(
                    title = "Analisa Tren Jangka Panjang",
                    subtitle = "Struktur makro 4H, 1D, 1W dengan EMA 50/200, ADX (14) & S/R",
                  )
                  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    analysis.longTerm.forEach { trend ->
                      LongTermTrendCard(
                        trend = trend,
                        quoteCurrency = analysis.quoteCurrency,
                        isHighlighted = trend.timeframe == analysis.selectedMacroTf,
                      )
                    }
                  }
                  TechnicalBreakdownSection(
                    symbol = analysis.symbol,
                    quoteCurrency = analysis.quoteCurrency,
                    breakdown = analysis.technicalBreakdown,
                  )
                }
              },
            )
          }
        }
      }
    }
  }

  if (isRrCalculatorOpen && analysis != null) {
    RrCalculatorModalBottomSheet(
      analysis = analysis,
      feeProfile = activeFeeProfile,
      currentManualRr = uiState.settings.manualRrRatio,
      onApplyRr = { ratio -> onUpdateManualRrRatio(ratio) },
      onResetAuto = onResetManualRrRatio,
      onDismiss = { isRrCalculatorOpen = false },
    )
  }
}

@Composable
private fun LiveMarketLoadingCard(exchange: Exchange, pair: String) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(16.dp))
      .padding(28.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    CircularProgressIndicator(color = BullishEmerald, strokeWidth = 3.dp)
    Text(
      text = "Mengambil data OHLCV real-time $pair dari ${exchange.displayName}...",
      style = MaterialTheme.typography.bodyMedium,
      color = TextSecondary,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun LiveMarketErrorCard(
  errorMessage: String,
  isInternetConnected: Boolean,
  onRetry: () -> Unit,
) {
  val category = UiErrorClassifier.classify(errorMessage, isInternetConnected = isInternetConnected)
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, category.accentColor.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
      .padding(20.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Icon(
      imageVector = category.icon,
      contentDescription = category.title,
      tint = category.accentColor,
      modifier = Modifier.size(36.dp),
    )
    Text(
      text = category.badgeLabel,
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
      color = category.accentColor,
    )
    Text(
      text = category.title,
      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
      color = TextPrimary,
      textAlign = TextAlign.Center,
    )
    Text(
      text = "Penyebab: ${category.causeSummary}",
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
      textAlign = TextAlign.Center,
    )
    Text(
      text = "Solusi: ${category.solutionSummary}",
      style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
      color = Ema21Cyan,
      textAlign = TextAlign.Center,
    )
    if (errorMessage.isNotBlank()) {
      Text(
        text = "Detail: $errorMessage",
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
        textAlign = TextAlign.Center, softWrap = true,
      )
    }
    Button(
      onClick = onRetry,
      colors = ButtonDefaults.buttonColors(containerColor = BullishEmerald, contentColor = ObsidianBg),
      modifier = Modifier
        .heightIn(min = 48.dp)
        .testTag("retry_market_button"),
    ) {
      Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(6.dp))
      Text("Coba Lagi", fontWeight = FontWeight.Bold)
    }
  }
}

@Composable
private fun LiveMarketErrorBanner(
  errorMessage: String,
  isInternetConnected: Boolean,
  onRetry: () -> Unit,
) {
  val category = UiErrorClassifier.classify(errorMessage, isInternetConnected = isInternetConnected)
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(category.accentColor.copy(alpha = 0.14f))
      .border(1.dp, category.accentColor.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
      .padding(horizontal = 12.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      modifier = Modifier.weight(1f).padding(end = 8.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = category.icon,
        contentDescription = category.title,
        tint = category.accentColor,
        modifier = Modifier.size(18.dp),
      )
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "${category.badgeLabel} • ${category.solutionSummary}",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary, softWrap = true,
        )
        if (errorMessage.isNotBlank()) {
          Text(
            text = errorMessage,
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary, softWrap = true,
          )
        }
      }
    }
    OutlinedButton(
      onClick = onRetry,
      border = androidx.compose.foundation.BorderStroke(1.dp, category.accentColor.copy(alpha = 0.7f)),
      contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
      shape = RoundedCornerShape(8.dp),
      modifier = Modifier
        .minimumInteractiveComponentSize()
        .testTag("retry_market_banner_button"),
    ) {
      Text(
        text = "Coba Lagi",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PemindaiAlarmControlBar(
  totalAlarms: Int,
  unreadAlarms: Int,
  selectedExchangeId: String?,
  selectedType: PemindaiAlarmTypeFilter,
  onSelectExchangeId: (String?) -> Unit,
  onSelectType: (PemindaiAlarmTypeFilter) -> Unit,
  onMarkAllRead: () -> Unit,
  onClearAll: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
      .padding(10.dp)
      .testTag("pemindai_filter_bar"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Filter Alarm & Aksi Cepat",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      Text(
        text = if (unreadAlarms > 0) "$unreadAlarms baru / $totalAlarms aktif" else "$totalAlarms aktif",
        style = MaterialTheme.typography.labelSmall,
        color = Ema21Cyan,
      )
    }

    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      FilterChip(
        selected = selectedExchangeId == null,
        onClick = { onSelectExchangeId(null) },
        label = { Text("Semua Bursa", style = MaterialTheme.typography.labelSmall) },
        modifier = Modifier.minimumInteractiveComponentSize().testTag("pemindai_filter_exchange_all"),
        colors = FilterChipDefaults.filterChipColors(
          selectedContainerColor = Ema21Cyan.copy(alpha = 0.2f),
          selectedLabelColor = Ema21Cyan,
          containerColor = ElevatedSurface,
          labelColor = TextSecondary,
        ),
      )
      Exchange.entries.forEach { ex ->
        val selected = selectedExchangeId == ex.id
        FilterChip(
          selected = selected,
          onClick = { onSelectExchangeId(if (selected) null else ex.id) },
          label = { Text(ex.displayName, style = MaterialTheme.typography.labelSmall) },
          modifier = Modifier.minimumInteractiveComponentSize().testTag("pemindai_filter_exchange_${ex.id}"),
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = BullishEmeraldSoft,
            selectedLabelColor = BullishEmerald,
            containerColor = ElevatedSurface,
            labelColor = TextSecondary,
          ),
        )
      }
      PemindaiAlarmTypeFilter.entries.forEach { typeFilter ->
        val selected = selectedType == typeFilter
        FilterChip(
          selected = selected,
          onClick = { onSelectType(typeFilter) },
          label = { Text(typeFilter.label, style = MaterialTheme.typography.labelSmall) },
          modifier = Modifier.minimumInteractiveComponentSize().testTag("pemindai_filter_type_${typeFilter.id}"),
          colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = AmberSignalSoft,
            selectedLabelColor = AmberSignal,
            containerColor = ElevatedSurface,
            labelColor = TextSecondary,
          ),
        )
      }
    }

    if (totalAlarms > 0) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = onMarkAllRead,
          enabled = unreadAlarms > 0,
          shape = RoundedCornerShape(8.dp),
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .testTag("pemindai_mark_all_read_button"),
        ) {
          Icon(
            imageVector = Icons.Default.DoneAll,
            contentDescription = "Tandai semua dibaca",
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Tandai semua dibaca", softWrap = true)
        }
        OutlinedButton(
          onClick = onClearAll,
          border = androidx.compose.foundation.BorderStroke(1.dp, BearishRose.copy(alpha = 0.65f)),
          shape = RoundedCornerShape(8.dp),
          modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .testTag("pemindai_clear_all_button"),
        ) {
          Icon(
            imageVector = Icons.Default.DeleteSweep,
            contentDescription = "Hapus semua alarm",
            tint = BearishRose,
            modifier = Modifier.size(16.dp),
          )
          Spacer(modifier = Modifier.width(6.dp))
          Text("Hapus semua", color = BearishRose, softWrap = true)
        }
      }
    }
  }
}

@Composable
private fun ExchangeAndPairSelectorBar(
  selectedExchange: Exchange,
  selectedPair: String,
  selectedMacroTf: MacroTimeframe,
  onSelectExchange: (Exchange) -> Unit,
  onOpenCoinPicker: () -> Unit,
  onSelectMacroTf: (MacroTimeframe) -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // Header + Row 1: Exchange Selector Tiles (matches BotExchangeSelectorCard)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Bursa & Pasangan Analisa",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      Text(
        text = selectedExchange.quoteCurrency,
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        color = BullishEmerald,
      )
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Max),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Exchange.entries.forEach { exchange ->
        val selected = exchange == selectedExchange
        Box(
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(9.dp))
            .background(if (selected) BullishEmeraldSoft else ElevatedSurface)
            .border(1.dp, if (selected) BullishEmerald else BorderSubtle, RoundedCornerShape(9.dp))
            .clickable { onSelectExchange(exchange) }
            .padding(vertical = 8.dp, horizontal = 4.dp)
            .testTag("exchange_pill_${exchange.id}"),
          contentAlignment = Alignment.Center,
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
              text = exchange.displayName,
              style = MaterialTheme.typography.labelLarge.copy(
                fontWeight = FontWeight.Bold,
              ),
              color = if (selected) BullishEmerald else TextSecondary,
              maxLines = 1,
            )
            Text(
              text = exchange.quoteCurrency,
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
              color = if (selected) BullishEmerald.copy(alpha = 0.9f) else TextMuted,
            )
          }
        }
      }
    }

    // Row 2: Full-width Coin Pair Picker Trigger (spacious, balanced)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .clip(RoundedCornerShape(10.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderHighlight, RoundedCornerShape(10.dp))
        .clickable(onClick = onOpenCoinPicker)
        .padding(horizontal = 12.dp, vertical = 9.dp)
        .testTag("pair_dropdown_trigger"),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Search,
          contentDescription = "Cari Koin",
          tint = Ema21Cyan,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Pasangan Koin",
          style = MaterialTheme.typography.labelMedium,
          color = TextMuted,
          maxLines = 1,
        )
      }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(Ema21Cyan.copy(alpha = 0.14f))
            .border(1.dp, Ema21Cyan.copy(alpha = 0.55f), RoundedCornerShape(7.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        ) {
          Text(
            text = selectedPair,
            style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan, softWrap = true,
          )
        }
        Icon(
          imageVector = Icons.Default.KeyboardArrowDown,
          contentDescription = "Pilih Pair",
          tint = TextSecondary,
        )
      }
    }

    // Row 3: Aligned Macro Timeframe Reference Row (4H, 1D, 1W)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Referensi Makro",
        style = MaterialTheme.typography.labelMedium,
        color = TextMuted,
        modifier = Modifier.padding(end = 10.dp),
      )
      Row(
        modifier = Modifier.weight(1f),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        MacroTimeframe.entries.forEach { tf ->
          val active = tf == selectedMacroTf
          Box(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(8.dp))
              .background(if (active) Ema21Cyan.copy(alpha = 0.20f) else ElevatedSurface)
              .border(1.dp, if (active) Ema21Cyan else BorderSubtle, RoundedCornerShape(8.dp))
              .clickable { onSelectMacroTf(tf) }
              .padding(vertical = 7.dp)
              .testTag("macro_tf_${tf.apiValue}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = tf.label,
              style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
              color = if (active) Ema21Cyan else TextSecondary,
            )
          }
        }
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MarketVerdictHeroCard(
  analysis: MarketAnalysisState,
) {
  val quote = analysis.quoteCurrency
  val isUp24h = analysis.change24h >= 0.0
  val verdictColor = when (analysis.verdict) {
    MarketVerdict.STRONG_BULLISH, MarketVerdict.BULLISH_BIAS -> BullishEmerald
    MarketVerdict.BEARISH_TREND -> BearishRose
    MarketVerdict.RELIEF_RALLY, MarketVerdict.SIDEWAYS -> AmberSignal
  }
  val verdictBg = when (analysis.verdict) {
    MarketVerdict.STRONG_BULLISH, MarketVerdict.BULLISH_BIAS -> BullishEmeraldSoft
    MarketVerdict.BEARISH_TREND -> BearishRoseSoft
    MarketVerdict.RELIEF_RALLY, MarketVerdict.SIDEWAYS -> AmberSignalSoft
  }
  val verdictLabel = when (analysis.verdict) {
    MarketVerdict.STRONG_BULLISH -> "STRONG BULLISH"
    MarketVerdict.BULLISH_BIAS -> "BULLISH BIAS"
    MarketVerdict.BEARISH_TREND -> "BEARISH TREND"
    MarketVerdict.RELIEF_RALLY -> "RELIEF RALLY"
    MarketVerdict.SIDEWAYS -> "SIDEWAYS"
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Full-width price + wrapping status pills. The API badge may grow to 3 digits
    // (API 158ms) without ever clipping the 24h percentage.
    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Text(
        text = CurrencyFormatter.formatPrice(analysis.price, quote),
        style = MonoTabularStyle.copy(fontSize = 22.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
        softWrap = true,
      )
      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (isUp24h) BullishEmeraldSoft else BearishRoseSoft)
            .border(1.dp, (if (isUp24h) BullishEmerald else BearishRose).copy(alpha = 0.5f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            text = "24j ${CurrencyFormatter.formatSignedPercent(analysis.change24h)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (isUp24h) BullishEmerald else BearishRose,
            softWrap = true,
          )
        }
        Text(
          text = CurrencyFormatter.formatWibTimestamp(analysis.updatedAtMillis),
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
          softWrap = true,
        )
        Row(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(5.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Icon(
            imageVector = Icons.Default.Speed,
            contentDescription = null,
            tint = TextMuted,
            modifier = Modifier.size(9.dp),
          )
          Text(
            text = if (analysis.isWebSocketLive) "WS Live" else "API ${analysis.latencyMs}ms",
            style = MonoTabularStyle.copy(
              fontSize = com.example.ui.components.HeaderBadgePolicy.SECONDARY_FONT_SP.sp,
              fontWeight = FontWeight.Normal,
            ),
            color = TextMuted,
            softWrap = true,
          )
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(verdictBg)
            .border(1.dp, verdictColor, RoundedCornerShape(7.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("market_verdict_badge"),
        ) {
          Text(
            text = verdictLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = verdictColor,
            softWrap = true,
          )
        }
      }
    }

    // 3-Column Market Snapshot Grid (mirrors BotTradingScreen PortfolioMiniStatsRow)
    val rsi14 = analysis.technicalBreakdown.rsi14
    val atrPct = analysis.technicalBreakdown.atrPct
    val rsiColor = when {
      rsi14 <= 35.0 -> BullishEmerald
      rsi14 >= 68.0 -> BearishRose
      else -> Ema21Cyan
    }
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Max),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text("Tertinggi 24j", style = MaterialTheme.typography.labelSmall, color = TextMuted, softWrap = true)
        Text(
          text = CurrencyFormatter.formatPrice(analysis.high24h, quote),
          style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
          color = BullishEmerald,
          softWrap = true,
        )
        Text("High 24H", style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp), color = TextSecondary)
      }
      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text("Terendah 24j", style = MaterialTheme.typography.labelSmall, color = TextMuted, softWrap = true)
        Text(
          text = CurrencyFormatter.formatPrice(analysis.low24h, quote),
          style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
          color = BearishRose,
          softWrap = true,
        )
        Text("Low 24H", style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp), color = TextSecondary)
      }
      Column(
        modifier = Modifier
          .weight(0.85f)
          .fillMaxHeight()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text("RSI · ATR", style = MaterialTheme.typography.labelSmall, color = TextMuted, softWrap = true)
        Text(
          text = CurrencyFormatter.formatDecimal(rsi14, 1),
          style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
          color = rsiColor,
          softWrap = true,
        )
        Text(
          text = "ATR ${CurrencyFormatter.formatDecimal(atrPct, 2)}%",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
          color = TextSecondary,
          softWrap = true,
        )
      }
    }

    // Confluence Meter (-100 to +100) + Sleek Market Regime Banner + Strategy Accuracy
    ConfluenceMeterBar(
      score = analysis.confluenceScore,
      accentColor = verdictColor,
    )

    MarketRegimeStyleBanner(
      regime = analysis.marketRegime,
      recommendedStyle = analysis.recommendedTradingStyle,
      plan = analysis.opportunityPlan,
      quoteCurrency = quote,
      livePrice = analysis.price,
    )

    PrimaryStrategyAccuracyBadge(
      badgeText = analysis.primaryAccuracyBadge,
      isHighRisk = analysis.isPrimaryStrategyHighRisk,
    )
  }
}

@Composable
private fun ConfluenceMeterBar(
  score: Int,
  accentColor: Color,
) {
  val targetFraction = ((score + 100) / 200f).coerceIn(0.02f, 1f)
  val animatedFraction by animateFloatAsState(
    targetValue = targetFraction,
    animationSpec = tween(durationMillis = 400),
    label = "confluence_anim",
  )

  Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column {
        Text(
          text = "Skor Konfluensi",
          style = MaterialTheme.typography.labelMedium,
          color = TextMuted,
        )
        Text(
          text = "40% Momentum Pendek + 60% Tren Makro",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
      }
      Text(
        text = if (score > 0) "+$score / +100" else "$score / +100",
        style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
        color = accentColor,
      )
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(9.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(ElevatedSurface),
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth(animatedFraction)
          .height(9.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(
            Brush.horizontalGradient(
              colors = listOf(
                BearishRose.copy(alpha = 0.80f),
                AmberSignal.copy(alpha = 0.82f),
                BullishEmerald.copy(alpha = 0.84f),
              ),
            ),
          ),
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Text("-100", style = MaterialTheme.typography.labelSmall, color = TextMuted)
      Text("0", style = MaterialTheme.typography.labelSmall, color = TextMuted)
      Text("+100", style = MaterialTheme.typography.labelSmall, color = TextMuted)
    }
  }
}

@Composable
private fun ShortTermMomentumGrid(
  shortTermMap: Map<ShortTimeframe, ShortTermMomentum>,
) {
  val items = ShortTimeframe.entries.mapNotNull { shortTermMap[it] }

  BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
    val isWide = maxWidth >= 600.dp
    if (isWide) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        items.forEach { item ->
          ShortTermCard(momentum = item, modifier = Modifier.weight(1f))
        }
      }
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(2).forEach { pairRow ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            pairRow.forEach { item ->
              ShortTermCard(momentum = item, modifier = Modifier.weight(1f))
            }
            if (pairRow.size == 1) Spacer(modifier = Modifier.weight(1f))
          }
        }
      }
    }
  }
}

@Composable
private fun ShortTermCard(
  momentum: ShortTermMomentum,
  modifier: Modifier = Modifier,
) {
  val dirColor = when (momentum.direction) {
    MomentumDirection.BULLISH -> BullishEmerald
    MomentumDirection.BEARISH -> BearishRose
    MomentumDirection.NEUTRAL -> AmberSignal
  }
  val dirBg = when (momentum.direction) {
    MomentumDirection.BULLISH -> BullishEmeraldSoft
    MomentumDirection.BEARISH -> BearishRoseSoft
    MomentumDirection.NEUTRAL -> AmberSignalSoft
  }
  val dirLabel = when (momentum.direction) {
    MomentumDirection.BULLISH -> "BULLISH"
    MomentumDirection.BEARISH -> "BEARISH"
    MomentumDirection.NEUTRAL -> "NETRAL"
  }
  val dirIcon = when (momentum.direction) {
    MomentumDirection.BULLISH -> Icons.AutoMirrored.Filled.TrendingUp
    MomentumDirection.BEARISH -> Icons.AutoMirrored.Filled.TrendingDown
    MomentumDirection.NEUTRAL -> Icons.AutoMirrored.Filled.TrendingFlat
  }

  val barFill = ((momentum.score + 100) / 200f).coerceIn(0.05f, 1f)
  val isVolSpikeHigh = momentum.volumeSpike >= 1.3

  Column(
    modifier = modifier
      .clip(RoundedCornerShape(12.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
      .padding(10.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Column {
      Text(
        text = momentum.timeframe.labelId,
        style = MaterialTheme.typography.titleSmall,
        color = TextPrimary, softWrap = true,
      )
      Text(
        text = momentum.timeframe.subtitleId,
        style = MaterialTheme.typography.bodySmall,
        color = TextMuted, softWrap = true,
      )
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(dirBg)
          .border(1.dp, dirColor.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
          .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Icon(imageVector = dirIcon, contentDescription = dirLabel, tint = dirColor, modifier = Modifier.size(13.dp))
        Text(
          text = dirLabel,
          style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = dirColor,
        )
      }

      Text(
        text = if (momentum.score > 0) "+${momentum.score}" else "${momentum.score}",
        style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
        color = dirColor,
      )
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(5.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(ElevatedSurface),
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth(barFill)
          .height(5.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(dirColor),
      )
    }

    HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

    MetricLine(
      label = "RSI (14)",
      value = CurrencyFormatter.formatDecimal(momentum.rsi14, 1),
      valueColor = when {
        momentum.rsi14 >= 65.0 -> BullishEmerald
        momentum.rsi14 <= 35.0 -> BearishRose
        else -> TextPrimary
      },
    )
    MetricLine(
      label = "MACD",
      value = if (momentum.macdTrend == MacdTrend.RISING) "▲ Naik" else "▼ Turun",
      valueColor = if (momentum.macdTrend == MacdTrend.RISING) BullishEmerald else BearishRose,
    )
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(text = "Vol Spike", style = MaterialTheme.typography.bodySmall, color = TextMuted)
      Row(
        modifier = if (isVolSpikeHigh) {
          Modifier
            .clip(RoundedCornerShape(4.dp))
            .background(AmberSignalSoft)
            .padding(horizontal = 5.dp, vertical = 1.dp)
        } else {
          Modifier
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        if (isVolSpikeHigh) {
          Icon(imageVector = Icons.Default.Bolt, contentDescription = null, tint = AmberSignal, modifier = Modifier.size(12.dp))
        }
        Text(
          text = "${CurrencyFormatter.formatDecimal(momentum.volumeSpike, 2)}x",
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
          color = if (isVolSpikeHigh) AmberSignal else TextSecondary,
        )
      }
    }
  }
}

@Composable
private fun LongTermTrendCard(
  trend: LongTermTrend,
  quoteCurrency: String,
  isHighlighted: Boolean,
) {
  val dirColor = when (trend.direction) {
    MacroDirection.UPTREND -> BullishEmerald
    MacroDirection.DOWNTREND -> BearishRose
    MacroDirection.RANGING -> AmberSignal
  }
  val dirBg = when (trend.direction) {
    MacroDirection.UPTREND -> BullishEmeraldSoft
    MacroDirection.DOWNTREND -> BearishRoseSoft
    MacroDirection.RANGING -> AmberSignalSoft
  }
  val dirLabel = when (trend.direction) {
    MacroDirection.UPTREND -> "UPTREND"
    MacroDirection.DOWNTREND -> "DOWNTREND"
    MacroDirection.RANGING -> "RANGING"
  }
  val adxLabel = when {
    trend.adx14 >= 25.0 -> "Tren Kuat"
    trend.adx14 >= 20.0 -> "Tren Sedang"
    else -> "Tren Lemah"
  }
  val emaStatus = buildString {
    append(if (trend.isAboveEma200) "Di atas EMA 200" else "Di bawah EMA 200")
    append(" • ")
    append(if (trend.isGoldenCross) "Golden Cross" else "Death Cross")
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(CardSurface)
      .border(
        width = 1.dp,
        color = if (isHighlighted) Ema21Cyan else BorderSubtle,
        shape = RoundedCornerShape(12.dp),
      )
      .padding(11.dp),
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
        modifier = Modifier.weight(1f),
      ) {
        Box(
          modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderHighlight, RoundedCornerShape(8.dp)),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = trend.timeframe.label,
            style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
            color = if (isHighlighted) Ema21Cyan else TextPrimary,
          )
        }
        Column {
          Text(text = emaStatus, style = MaterialTheme.typography.titleSmall, color = TextPrimary)
          Text(
            text = "ADX ${CurrencyFormatter.formatDecimal(trend.adx14, 1)} — $adxLabel",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
          )
        }
      }

      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(7.dp))
          .background(dirBg)
          .border(1.dp, dirColor.copy(alpha = 0.55f), RoundedCornerShape(7.dp))
          .padding(horizontal = 8.dp, vertical = 3.dp),
      ) {
        Text(
          text = dirLabel,
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = dirColor,
        )
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
        .padding(horizontal = 10.dp, vertical = 7.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column {
        Text(text = "Support (30-bar Low)", style = MaterialTheme.typography.labelMedium, color = BullishEmerald)
        Text(
          text = CurrencyFormatter.formatPrice(trend.support, quoteCurrency),
          style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(text = "Resistance (30-bar High)", style = MaterialTheme.typography.labelMedium, color = BearishRose)
        Text(
          text = CurrencyFormatter.formatPrice(trend.resistance, quoteCurrency),
          style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
      }
    }
  }
}

@Composable
private fun MetricLine(label: String, value: String, valueColor: Color) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(text = label, style = MaterialTheme.typography.bodySmall, color = TextMuted)
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
      color = valueColor,
    )
  }
}

@Composable
private fun SectionHeader(title: String, subtitle: String) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Box(
      modifier = Modifier
        .size(8.dp)
        .clip(CircleShape)
        .background(BullishEmerald),
    )
    Column {
      Text(text = title, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
      Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = TextMuted)
    }
  }
}

@Composable
private fun StickyMarketTickerHeader(
  selectedExchange: Exchange,
  selectedPair: String,
  isInternetConnected: Boolean,
  analysis: MarketAnalysisState?,
) {
  val quote = analysis?.quoteCurrency ?: selectedExchange.quoteCurrencyForPair(selectedPair)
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
  val connColor = when {
    !isInternetConnected -> BearishRose
    analysis?.isWebSocketLive == true -> BullishEmerald
    else -> Ema21Cyan
  }
  val connText = when {
    !isInternetConnected -> "Offline"
    analysis?.isWebSocketLive == true -> "WS Live"
    analysis != null -> "API ${analysis.latencyMs}ms"
    else -> "Memuat..."
  }

  Row(
    modifier = Modifier
      .fillMaxWidth()
      .background(ObsidianBg.copy(alpha = 0.96f))
      .padding(bottom = 4.dp)
      .clip(RoundedCornerShape(11.dp))
      .background(ElevatedSurface)
      .border(1.dp, BorderHighlight, RoundedCornerShape(11.dp))
      .padding(horizontal = 10.dp, vertical = 7.dp)
      .testTag("sticky_market_header_bar"),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
      Text(
        text = "${selectedExchange.displayName} · $selectedPair",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
        color = TextMuted, softWrap = true,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = if (analysis != null && analysis.price > 0.0) {
            CurrencyFormatter.formatPrice(analysis.price, quote)
          } else {
            "Mengambil harga..."
          },
          style = MonoTabularStyle.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary, softWrap = true,
        )
        if (analysis != null) {
          val up = analysis.change24h >= 0.0
          Text(
            text = CurrencyFormatter.formatSignedPercent(analysis.change24h),
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (up) BullishEmerald else BearishRose,
            maxLines = 1,
          )
        }
      }
    }

    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(connColor.copy(alpha = 0.14f))
          .border(1.dp, connColor.copy(alpha = 0.5f), RoundedCornerShape(6.dp))
          .padding(horizontal = 6.dp, vertical = 3.dp),
      ) {
        Text(
          text = connText,
          style = MonoTabularStyle.copy(
            fontSize = com.example.ui.components.HeaderBadgePolicy.SECONDARY_FONT_SP.sp,
            fontWeight = FontWeight.Normal,
          ),
          color = if (isInternetConnected) TextMuted else connColor,
          maxLines = 1,
        )
      }

      if (regime != null) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(regimeBg)
            .border(1.dp, regimeColor.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 3.dp)
            .testTag("sticky_regime_badge"),
        ) {
          Text(
            text = regime.labelId,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = regimeColor,
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
private fun MarketAnalysisSubTabBar(
  selectedSubTab: MarketAnalysisSubTab,
  alarmsCount: Int,
  onSelectSubTab: (MarketAnalysisSubTab) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
      .padding(4.dp),
    horizontalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    MarketAnalysisSubTab.entries.forEach { tab ->
      val active = tab == selectedSubTab
      val textLabel = if (tab == MarketAnalysisSubTab.SCANNER_ALARMS && alarmsCount > 0) {
        "${tab.label} ($alarmsCount)"
      } else {
        tab.label
      }
      Box(
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .clip(RoundedCornerShape(9.dp))
          .background(if (active) Ema21Cyan.copy(alpha = 0.20f) else Color.Transparent)
          .border(1.dp, if (active) Ema21Cyan else Color.Transparent, RoundedCornerShape(9.dp))
          .clickable { onSelectSubTab(tab) }
          .padding(horizontal = 4.dp, vertical = 8.dp)
          .testTag("analysis_subtab_${tab.id}"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = textLabel,
          style = MaterialTheme.typography.labelMedium.copy(
            fontSize = 11.5.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.SemiBold,
          ),
          color = if (active) Ema21Cyan else TextSecondary, softWrap = true,
        )
      }
    }
  }
}

@Composable
private fun CompactAlarmSummaryPill(
  alarms: List<MarketMovementAlarm>,
  onOpenAlarmsTab: () -> Unit,
) {
  val top = alarms.firstOrNull() ?: return
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(10.dp))
      .background(AmberSignalSoft)
      .border(1.dp, AmberSignal.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
      .clickable(onClick = onOpenAlarmsTab)
      .padding(horizontal = 10.dp, vertical = 7.dp)
      .testTag("compact_alarm_summary_pill"),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      modifier = Modifier.weight(1f).padding(end = 6.dp),
    ) {
      Icon(
        imageVector = Icons.Default.Bolt,
        contentDescription = "Alarm Momentum Aktif",
        tint = AmberSignal,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = "${alarms.size} Alarm Aktif · ${top.symbol} (${top.type.labelId})",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = AmberSignal, softWrap = true,
      )
    }
    Text(
      text = "Buka Pemindai →",
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
      color = TextPrimary,
    )
  }
}

@Composable
private fun OrderbookMicrostructureCard(
  orderbook: OrderbookDepthAnalysis?,
  quoteCurrency: String,
  expandedDetails: Boolean,
) {
  if (orderbook == null) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .background(CardSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
        .padding(12.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.Default.Shield,
        contentDescription = "Orderbook Depth",
        tint = Ema21Cyan,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = "Kedalaman Orderbook & Spread Guard sedang dimuat dari bursa...",
        style = MaterialTheme.typography.bodySmall,
        color = TextMuted,
      )
    }
    return
  }

  val spreadAccent = if (orderbook.isSpreadSafe) BullishEmerald else BearishRose
  val spreadBg = if (orderbook.isSpreadSafe) BullishEmeraldSoft else BearishRoseSoft
  val totalDepth = (orderbook.bidDepthQuote + orderbook.askDepthQuote).coerceAtLeast(1e-9)
  val bidFraction = (orderbook.bidDepthQuote / totalDepth).toFloat().coerceIn(0.08f, 0.92f)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, if (orderbook.isSpreadSafe) BorderSubtle else BearishRose.copy(alpha = 0.65f), RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("orderbook_microstructure_card"),
    verticalArrangement = Arrangement.spacedBy(9.dp),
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
        Icon(
          imageVector = if (orderbook.isSpreadSafe) Icons.Default.Shield else Icons.Default.WarningAmber,
          contentDescription = "Mikro-Struktur Orderbook",
          tint = spreadAccent,
          modifier = Modifier.size(17.dp),
        )
        Text(
          text = "Mikro-Struktur Orderbook (${orderbook.levelsAnalyzed} Level)",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary, softWrap = true,
        )
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(spreadBg)
          .border(1.dp, spreadAccent.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
          .padding(horizontal = 7.dp, vertical = 3.dp),
      ) {
        Text(
          text = if (orderbook.isSpreadSafe) {
            "Spread ${CurrencyFormatter.formatDecimal(orderbook.spreadPct, 2)}% AMAN"
          } else {
            "SPREAD GUARD AKTIF"
          },
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = spreadAccent,
        )
      }
    }

    // Symmetrical 2-Column Bid vs Ask Grid (mirrors VirtualWalletsCard)
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Max),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
          .clip(RoundedCornerShape(9.dp))
          .background(ElevatedSurface)
          .border(1.dp, BullishEmerald.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
          .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = "Bid Depth (${(bidFraction * 100f).toInt()}%)",
          style = MaterialTheme.typography.labelSmall,
          color = BullishEmerald,
          maxLines = 1,
        )
        Text(
          text = CurrencyFormatter.formatPrice(orderbook.bidDepthQuote, quoteCurrency),
          style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary, softWrap = true,
        )
        if (expandedDetails) {
          Text(
            text = "Best Bid: ${CurrencyFormatter.formatPrice(orderbook.bestBid, quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = TextSecondary, softWrap = true,
          )
        }
      }

      Column(
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
          .clip(RoundedCornerShape(9.dp))
          .background(ElevatedSurface)
          .border(1.dp, BearishRose.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
          .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = "Ask Depth (${100 - (bidFraction * 100f).toInt()}%) · ${CurrencyFormatter.formatDecimal(orderbook.bidAskRatio, 2)}x",
          style = MaterialTheme.typography.labelSmall,
          color = BearishRose, softWrap = true,
        )
        Text(
          text = CurrencyFormatter.formatPrice(orderbook.askDepthQuote, quoteCurrency),
          style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary, softWrap = true,
        )
        if (expandedDetails) {
          Text(
            text = "Best Ask: ${CurrencyFormatter.formatPrice(orderbook.bestAsk, quoteCurrency)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = TextSecondary, softWrap = true,
          )
        }
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(7.dp)
        .clip(RoundedCornerShape(999.dp))
        .background(BearishRose.copy(alpha = 0.75f)),
    ) {
      Box(
        modifier = Modifier
          .fillMaxWidth(bidFraction)
          .fillMaxHeight()
          .background(BullishEmerald),
      )
    }

    // Buy Wall / Absorption / Spoofing Badges
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      if (orderbook.hasBuyWall) {
        MicroBadgePill("Buy Wall Aktif", BullishEmerald, BullishEmeraldSoft)
      }
      if (orderbook.hasAbsorption) {
        MicroBadgePill("Absorption Tekanan Jual", Ema21Cyan, Ema21Cyan.copy(alpha = 0.14f))
      }
      if (orderbook.hasSpoofingRisk) {
        MicroBadgePill("Waspada Spoofing / Ask Wall", AmberSignal, AmberSignalSoft)
      }
      if (!orderbook.hasBuyWall && !orderbook.hasAbsorption && !orderbook.hasSpoofingRisk) {
        val bidPct = bidFraction * 100.0
        val askPct = (1.0 - bidFraction) * 100.0
        val pressureLabel = OrderbookDepthAnalysis.classifyPressure(bidPct, askPct)
        val (pColor, pBg) = when (pressureLabel) {
          "Tekanan Beli Dominan" -> BullishEmerald to BullishEmeraldSoft
          "Tekanan Jual Dominan" -> BearishRose to BearishRoseSoft
          else -> TextSecondary to ElevatedSurface
        }
        MicroBadgePill(pressureLabel, pColor, pBg)
      }
    }

    if (expandedDetails || !orderbook.isSpreadSafe) {
      Text(
        text = orderbook.guardReasonId,
        style = MaterialTheme.typography.bodySmall,
        color = if (orderbook.isSpreadSafe) TextSecondary else BearishRose,
      )
    }
  }
}

@Composable
private fun MicroBadgePill(
  text: String,
  color: Color,
  background: Color,
) {
  Box(
    modifier = Modifier
      .clip(RoundedCornerShape(6.dp))
      .background(background)
      .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
      .padding(horizontal = 7.dp, vertical = 3.dp),
  ) {
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = color,
      maxLines = 1,
    )
  }
}

@Composable
private fun PerAssetDirectionalReportCard(
  report: PerAssetDirectionalReport,
) {
  val dirUpper = report.directionLabel.uppercase()
  val accentColor = when {
    dirUpper.contains("NAIK") || dirUpper.contains("LONG") || dirUpper.contains("BULL") -> BullishEmerald
    dirUpper.contains("TURUN") || dirUpper.contains("SHORT") || dirUpper.contains("BEAR") -> BearishRose
    else -> AmberSignal
  }
  val accentBg = when {
    accentColor == BullishEmerald -> BullishEmeraldSoft
    accentColor == BearishRose -> BearishRoseSoft
    else -> AmberSignalSoft
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, accentColor.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("per_asset_directional_report_card"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        Text(
          text = "Analisa Arah & Prediksi Aset (${report.pair})",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = "${report.exchange.displayName} • TF ${report.timeframeLabel} • ${report.marketModeLabel} • Evaluasi Closed Candle",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted, softWrap = true,
        )
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(7.dp))
          .background(accentBg)
          .border(1.dp, accentColor.copy(alpha = 0.7f), RoundedCornerShape(7.dp))
          .padding(horizontal = 8.dp, vertical = 4.dp),
      ) {
        Text(
          text = "${report.directionLabel} · Skor ${report.confidencePct}/100",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = accentColor,
          maxLines = 1,
          softWrap = false,
        )
      }
    }

    val points = listOf(
      "1. Arah & Skor Heuristik" to report.point1Header,
      "2. Bukti Likuiditas" to report.point2Proof,
      "3. Target Profit Net" to report.point3Target,
      "4. Batas Invalidasi" to report.point4Invalidation,
      "5. Status Eksekusi Bot" to report.point5BotStatus,
    )

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      points.forEachIndexed { idx, (label, text) ->
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = if (idx == 0) accentColor else Ema21Cyan,
          )
          Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
        }
        if (idx < points.lastIndex) {
          HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
        }
      }
    }

    if (report.walkForwardSampleTrades > 0) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .background(ElevatedSurface)
          .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Walk-Forward ${report.walkForwardWins}W/${report.walkForwardLosses}L/${report.walkForwardTimeouts}T",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
          maxLines = 1,
          softWrap = false,
        )
        Text(
          text = "Win ${CurrencyFormatter.formatDecimal(report.walkForwardNetWinRatePct, 1)}% • Net ${CurrencyFormatter.formatSignedPercent(report.walkForwardNetProfitPct)}",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = if (report.walkForwardNetProfitPct >= 0.0) BullishEmerald else AmberSignal,
          maxLines = 1,
          softWrap = false,
        )
      }
    }

    var glossaryInitialQuery by rememberSaveable { mutableStateOf<String?>(null) }
    var showExplainPlain by rememberSaveable(report.pair) { mutableStateOf(false) }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      listOf("ATR", "R:R", "FVG", "BEP", "Breakout").forEach { term ->
        GlossaryTermChip(
          label = term,
          onClick = { glossaryInitialQuery = term },
        )
      }
      Box(
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(8.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderHighlight, RoundedCornerShape(8.dp))
          .clickable { showExplainPlain = !showExplainPlain }
          .padding(horizontal = 9.dp, vertical = 5.dp)
          .testTag("analysis_plain_explain_toggle"),
      ) {
        Text(
          text = if (showExplainPlain) "Tutup Penjelasan" else "Apa artinya ini?",
          style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = AmberSignal,
          maxLines = 1,
          softWrap = false,
        )
      }
    }

    if (showExplainPlain) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(9.dp))
          .background(ElevatedSurface)
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = "Ringkasan Bahasa Sederhana",
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = AmberSignal,
        )
        Text(
          text = "Analisa ini membaca pergerakan candle tertutup (bukan tebakan). Jika status STANDBY, bot memilih menunggu agar Anda tidak membeli terlalu mahal. Skor ${report.confidencePct}/100 adalah nilai kelengkapan syarat, bukan jaminan untung. Hasil Walk-Forward di atas sudah menghitung rugi dan batas waktu secara jujur.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
      }
    }

    glossaryInitialQuery?.let { initialQ ->
      TradingGlossarySheet(
        initialQuery = initialQ,
        onDismiss = { glossaryInitialQuery = null },
      )
    }
  }
}
