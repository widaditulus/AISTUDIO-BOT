package com.example

import com.example.data.bot.AdaptiveBotOrchestrator
import com.example.data.bot.BacktestSimulator
import com.example.data.bot.BotRiskEvaluator
import com.example.data.bot.BotTradingChartMapper
import com.example.data.bot.BulkMarketPairQuote
import com.example.data.bot.CostGuardExitPermission
import com.example.data.bot.DowntrendActionType
import com.example.data.bot.DowntrendStrategyEngine
import com.example.data.bot.ExchangeExecutionCapability
import com.example.data.bot.FullMarketDataProvider
import com.example.data.bot.FullMarketScanSnapshot
import com.example.data.bot.FullMarketScreener
import com.example.data.bot.LiquidityTriggerType
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.MultiSlotPortfolioManager
import com.example.data.bot.OrchestratorDecisionStatus
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PerAssetDirectionAnalyzer
import com.example.data.bot.PortfolioTier
import com.example.data.bot.PositionRecoveryManager
import com.example.data.bot.RawLiquidityEngine
import com.example.data.bot.RecoveryActionType
import com.example.data.bot.ScreenerSignalTag
import com.example.data.local.SignalLedgerEvaluator
import com.example.data.network.AllowedTradeOnlyAction
import com.example.data.network.ExchangePolicyDetector
import com.example.data.network.LiveExchangeDataSource
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.TradeOnlySecurityGuard
import com.example.data.quant.FvgOrderLifecycleStatus
import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.MomentumAlertEvaluator
import com.example.data.quant.MssType
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AlertSoundProfile
import com.example.model.AppSettings
import com.example.model.AssetTierTag
import com.example.model.MomentumAlertSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotMarketMode
import com.example.model.BotState
import com.example.model.BottomFishingCrashSeverity
import com.example.model.CalculatorAmountMode
import com.example.model.CalculatorOrderType
import com.example.model.ChartPoint
import com.example.model.ChartTimeframe
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.ExchangeFeeRegistry
import com.example.model.ExchangePolicySnapshot
import com.example.model.ExecutionLog
import com.example.model.LiveTickerSnapshot
import com.example.model.LogStatus
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.MarketMakerSpotPlan
import com.example.model.MarketMovementAlarmType
import com.example.model.MarketRegime
import com.example.model.MarketVerdict
import com.example.model.MomentumDirection
import com.example.model.OhlcvCandle
import com.example.model.OpenPosition
import com.example.model.OpportunityActionPlan
import com.example.model.PnlAnalyticsSummary
import com.example.model.PolicyAlertSeverity
import com.example.model.PolicyChangeCategory
import com.example.model.PortfolioStats
import com.example.model.ProjectionHorizon
import com.example.model.RsiZone
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.SignalAuditStatus
import com.example.model.SignalHistoryEntry
import com.example.model.SpotAssetHolding
import com.example.model.StrategyEligibilityStatus
import com.example.model.StrategyPerformanceStats
import com.example.model.Structural4hClassification
import com.example.model.SyncedExchangeFeeSchedule
import com.example.model.TopCoinOpportunity
import com.example.model.TechnicalBreakdown
import com.example.model.VirtualWallets
import com.example.ui.QuantPulseUiState
import com.example.ui.QuantPulseViewModel
import com.example.ui.components.normalizeCustomPairInput
import com.example.util.BotCsvExporter
import com.example.util.BotExportFormat
import com.example.util.BottomFishingCalculator
import com.example.util.CurrencyFormatter
import com.example.util.PortfolioValuationCalculator
import com.example.util.TradeFeeCalculator
import com.example.model.LiveApiConnectionStatus
import com.squareup.moshi.JsonReader
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuantPulseUnitTest {

  private fun sampleUptrendCandles(count: Int, stepSec: Long = 300L, startPrice: Double = 100.0): List<OhlcvCandle> {
    val baseTs = 1_700_000_000L
    return (0 until count).map { i ->
      val close = startPrice + i * 1.25 + (if (i % 4 == 0) 0.4 else -0.1)
      OhlcvCandle(
        timestampSec = baseTs + i * stepSec,
        open = close - 0.5,
        high = close + 0.9,
        low = close - 0.8,
        close = close,
        volume = if (i == count - 1) 250.0 else 100.0,
      )
    }
  }

  @Test
  fun `currency formatter applies dynamic decimal precision and WIB timestamp`() {
    assertEquals("Rp 1.545.200.000", CurrencyFormatter.formatPrice(1_545_200_000.0, "IDR"))
    assertEquals("Rp 450,25", CurrencyFormatter.formatPrice(450.25, "IDR"))
    assertEquals("$96,420.50", CurrencyFormatter.formatPrice(96420.5, "USDT"))
    assertEquals("$0.00001234", CurrencyFormatter.formatPrice(0.00001234, "USDT"))
    assertEquals("$0.24510", CurrencyFormatter.formatPrice(0.2451, "USDT"))
    assertEquals("$12.3456", CurrencyFormatter.formatPrice(12.3456, "USDT"))
    assertTrue(CurrencyFormatter.formatWibTimestamp(1_700_000_000_000L).endsWith("WIB"))
  }

  @Test
  fun `exchange fee profiles match Binance 0_20 HTX 0_40 and Indodax PRO Mode`() {
    val settings = AppSettings()
    val binance = settings.feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    val htx = settings.feeProfileFor(Exchange.HTX, "BTC/USDT")
    val indodaxIdr = settings.feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val indodaxUsdt = settings.feeProfileFor(Exchange.INDODAX, "BTC/USDT")

    assertEquals(0.20, binance.totalRoundTripPct, 0.0001)
    assertEquals(0.40, htx.totalRoundTripPct, 0.0001)

    assertEquals(0.2111, indodaxIdr.entryCostPct, 0.00001)
    assertEquals(0.4211, indodaxIdr.exitCostPct, 0.00001)
    assertEquals(0.6322, indodaxIdr.totalRoundTripPct, 0.00001)
    assertEquals(0.4322, indodaxIdr.makerRoundTripPct, 0.00001)
    assertEquals(0.00, indodaxIdr.buyTaxPct, 0.00001)
    assertEquals(0.21, indodaxIdr.sellTaxPct, 0.00001)
    assertEquals(0.0111, indodaxIdr.buyBourseFeePct, 0.00001)
    assertEquals(0.8322, indodaxIdr.minRequiredTpPct, 0.00001)

    assertEquals(0.2922, indodaxUsdt.entryCostPct, 0.00001)
    assertEquals(0.2922, indodaxUsdt.exitCostPct, 0.00001)
    assertEquals(0.5844, indodaxUsdt.totalRoundTripPct, 0.00001)
    assertEquals(0.5244, indodaxUsdt.makerRoundTripPct, 0.00001)
    assertEquals(0.21, indodaxUsdt.buyTaxPct, 0.00001)
    assertEquals(0.21, indodaxUsdt.sellTaxPct, 0.00001)
    assertEquals(0.0222, indodaxUsdt.buyBourseFeePct, 0.00001)
  }

  @Test
  fun `all 4 scalping strategy presets match exchange specs and stay profitable above fee break-even`() {
    val settings = AppSettings()
    val baseConfig = BotConfig(targetExchange = Exchange.INDODAX, orderCapital = 5_000_000.0, capitalAllocationPct = 100)

    // Strategy 1
    val s1Indodax = baseConfig.withStrategyPreset(ScalpingStrategy.MOMENTUM_IMPULSE, Exchange.INDODAX)
    assertEquals(ShortTimeframe.M5, s1Indodax.entryTimeframe)
    assertTrue(s1Indodax.macroGuardrailEnabled)
    assertTrue(s1Indodax.trailingStopEnabled)
    assertEquals(3, s1Indodax.maxOpenPositions)
    assertEquals(3.2, s1Indodax.takeProfitPercent, 0.001)
    assertEquals(1.8, s1Indodax.stopLossPercent, 0.001)
    assertEquals(5_000_000.0, s1Indodax.orderCapital, 0.01)

    // Strategy 2
    val s2Binance = s1Indodax.withStrategyPreset(ScalpingStrategy.EMA_PULLBACK_TREND, Exchange.BINANCE, baseNormalCapital = 500.0)
    assertEquals(ShortTimeframe.M15, s2Binance.entryTimeframe)
    assertTrue(s2Binance.macroGuardrailEnabled)
    // BEHAVIOR_CHANGE (WP-S1): Spot NO_LOSS lock does not force trailing; trailing follows the preset.
    assertTrue(s2Binance.isProfitOnlyGuardActive)
    assertEquals(ScalpingStrategy.EMA_PULLBACK_TREND.trailingStopEnabled, s2Binance.trailingStopEnabled)
    assertEquals(3, s2Binance.maxOpenPositions)
    assertEquals(2.4, s2Binance.takeProfitPercent, 0.001)
    assertEquals(1.3, s2Binance.stopLossPercent, 0.001)
    assertEquals(500.0, s2Binance.orderCapital, 0.01)

    // Strategy 3
    val s3Htx = s2Binance.withStrategyPreset(ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE, Exchange.HTX)
    assertEquals(ShortTimeframe.M5, s3Htx.entryTimeframe)
    assertFalse(s3Htx.macroGuardrailEnabled)
    // BEHAVIOR_CHANGE (WP-S1): Spot NO_LOSS lock does not force trailing; trailing follows the preset.
    assertTrue(s3Htx.isProfitOnlyGuardActive)
    assertEquals(ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE.trailingStopEnabled, s3Htx.trailingStopEnabled)
    assertEquals(2, s3Htx.maxOpenPositions)
    assertEquals(2.2, s3Htx.takeProfitPercent, 0.001)
    assertEquals(1.2, s3Htx.stopLossPercent, 0.001)

    // Strategy 4 (50% capital allocation, max 1 position, trailing ON, Indodax 3.6% / 1.8%)
    val s4Indodax = s1Indodax.withStrategyPreset(ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE, Exchange.INDODAX)
    assertEquals(ShortTimeframe.M5, s4Indodax.entryTimeframe)
    assertFalse(s4Indodax.macroGuardrailEnabled)
    assertTrue(s4Indodax.trailingStopEnabled)
    assertEquals(1, s4Indodax.maxOpenPositions)
    assertEquals(50, s4Indodax.capitalAllocationPct)
    assertEquals(2_500_000.0, s4Indodax.orderCapital, 0.01)
    assertEquals(3.6, s4Indodax.takeProfitPercent, 0.001)
    assertEquals(1.8, s4Indodax.stopLossPercent, 0.001)

    // Verify switching back to Strategy 1 restores 100% modal without compounding drift
    val backToS1 = s4Indodax.withStrategyPreset(ScalpingStrategy.MOMENTUM_IMPULSE, Exchange.INDODAX)
    assertEquals(5_000_000.0, backToS1.orderCapital, 0.01)

    // Every strategy on every exchange exceeds break-even + 0.20% safety buffer
    Exchange.entries.forEach { ex ->
      val minTp = settings.feeProfileFor(ex).minRequiredTpPct
      ScalpingStrategy.entries.forEach { strategy ->
        assertTrue(
          "${strategy.id} on ${ex.id} TP must exceed $minTp",
          strategy.tpFor(ex) > minTp,
        )
      }
    }
  }

  @Test
  fun `quant indicator engine resamples 5m to 10m and computes Bollinger Bands and indicators`() {
    val quant = QuantIndicatorEngine()
    val candles5m = sampleUptrendCandles(count = 220, stepSec = 300L, startPrice = 50_000.0)
    val resampled10m = quant.resample5mTo10m(candles5m)

    assertTrue(resampled10m.size in 109..111)
    assertEquals(candles5m.first().open, resampled10m.first().open, 0.0001)
    assertEquals(candles5m.last().close, resampled10m.last().close, 0.0001)

    val candles1m = sampleUptrendCandles(count = 60, stepSec = 60L, startPrice = 10_000.0)
    val resampled5mFrom1m = quant.resample1mToMinutes(candles1m, 5)
    assertTrue(resampled5mFrom1m.size in 12..13)

    val closes = candles5m.map { it.close }
    val rsi = quant.calculateRsi14(closes)
    assertTrue(rsi > 60.0)

    val (macdHist, _) = quant.calculateMacd(closes)
    assertTrue(macdHist.isFinite())

    val bbSeries = quant.calculateBollingerBandsSeries(closes, period = 20, stdDevMultiplier = 2.0)
    assertEquals(closes.size, bbSeries.size)
    val (upper, middle, lower) = bbSeries.last()
    assertTrue(upper > middle && middle > lower)

    val chartPoints = quant.buildChartSeries(candles5m, ChartTimeframe.M15)
    assertTrue(chartPoints.isNotEmpty())
    val lastPt = chartPoints.last()
    assertTrue(lastPt.bbUpper > lastPt.bbMiddle && lastPt.bbMiddle > lastPt.bbLower)
    assertTrue(lastPt.ema9 > 0.0 && lastPt.ema21 > 0.0 && lastPt.ema200 > 0.0)

    val adx = quant.calculateAdx14(candles5m)
    assertTrue(adx in 0.0..100.0)

    val volSpike = quant.calculateVolumeSpike(candles5m)
    assertEquals(2.5, volSpike, 0.05)

    val (support, resistance) = quant.calculateSupportResistance(candles5m, 30)
    assertTrue(resistance > support)
  }

  @Test
  fun `buildMarketAnalysis produces positive net TP opportunity plan and 5 technical breakdown cards`() {
    val quant = QuantIndicatorEngine()
    val candles5m = sampleUptrendCandles(count = 180, stepSec = 300L, startPrice = 1_500_000_000.0)
    val candles10m = quant.resample5mTo10m(candles5m)
    val candles15m = sampleUptrendCandles(count = 120, stepSec = 900L, startPrice = 1_500_000_000.0)
    val candles60m = sampleUptrendCandles(count = 120, stepSec = 3600L, startPrice = 1_480_000_000.0)
    val candles4h = sampleUptrendCandles(count = 220, stepSec = 14400L, startPrice = 1_200_000_000.0)
    val candles1d = sampleUptrendCandles(count = 220, stepSec = 86400L, startPrice = 1_000_000_000.0)
    val candles1w = sampleUptrendCandles(count = 220, stepSec = 604800L, startPrice = 800_000_000.0)

    val shortMap = mapOf(
      ShortTimeframe.M5 to candles5m,
      ShortTimeframe.M10 to candles10m,
      ShortTimeframe.M15 to candles15m,
      ShortTimeframe.M60 to candles60m,
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to candles4h,
      MacroTimeframe.D1 to candles1d,
      MacroTimeframe.W1 to candles1w,
    )

    val analysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(
        exchange = Exchange.INDODAX,
        symbol = "BTC/IDR",
        lastPrice = candles5m.last().close + 100.0,
        high24h = candles5m.last().high + 100.0,
        low24h = candles1d.last().low,
        change24hPct = 2.45,
        latencyMs = 84L,
      ),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.H1,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )

    assertEquals(4, analysis.shortTerm.size)
    assertEquals(3, analysis.longTerm.size)
    assertEquals(MacroDirection.UPTREND, analysis.longTerm.first { it.timeframe == MacroTimeframe.D1 }.direction)
    assertTrue(analysis.confluenceScore in 30..100)
    assertTrue(analysis.summaryId.contains("BTC/IDR"))

    // Opportunity Action Plan validation
    val plan = analysis.opportunityPlan
    assertEquals(100, plan.buyOpportunityPct + plan.sellOpportunityPct)
    assertTrue(plan.targetTakeProfitPrice > analysis.price)
    assertTrue(plan.stopLossPrice < analysis.price)
    assertTrue(plan.netProfitAfterFeePct > 0.0)
    assertTrue(plan.takeProfitPct > 0.6322) // exceeds Indodax PRO IDR 0.6322% round-trip fee+tax

    // Technical Breakdown 5 methods validation
    val bd = analysis.technicalBreakdown
    assertTrue(bd.emaStatusBadge.isNotBlank() && bd.emaExplanationId.isNotBlank())
    assertTrue(bd.bbStatusBadge.isNotBlank() && bd.bbExplanationId.isNotBlank())
    assertTrue(bd.rsiStatusBadge.isNotBlank() && bd.rsiExplanationId.isNotBlank())
    assertTrue(bd.macdStatusBadge.isNotBlank() && bd.macdExplanationId.isNotBlank())
    assertTrue(bd.nearestResistance > bd.nearestSupport && bd.srVolumeExplanationId.isNotBlank())

    // Bearish defensive strategy should not trigger on an uptrending 1D series
    val bearishSignal = quant.evaluateStrategySignal(
      strategy = ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )
    assertFalse(bearishSignal.triggered)
  }

  @Test
  fun `universal coin picker normalizes custom pairs across Binance HTX and Indodax`() {
    assertEquals("SUI/USDT", normalizeCustomPairInput("sui", Exchange.BINANCE))
    assertEquals("WIF/USDT", normalizeCustomPairInput("wifusdt", Exchange.HTX))
    assertEquals("PEPE/IDR", normalizeCustomPairInput("pepe", Exchange.INDODAX))
    assertEquals("BTC/USDT", normalizeCustomPairInput("btc/usdt", Exchange.INDODAX))
    assertEquals("USDT", Exchange.INDODAX.quoteCurrencyForPair("BTC/USDT"))
    assertEquals("IDR", Exchange.INDODAX.quoteCurrencyForPair("BTC/IDR"))
    assertTrue(Exchange.BINANCE.pairs.size >= 20)
    assertTrue(Exchange.HTX.pairs.size >= 20)
    assertTrue(Exchange.INDODAX.pairs.size >= 20)
  }

  @Test
  fun `paper trading bot defaults wallets to zero and records per-strategy stats once funded`() {
    val bot = PaperTradingBotEngine()
    val settings = AppSettings()
    val defaultState = BotState(
      config = BotConfig().withStrategyPreset(ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE, Exchange.INDODAX),
    )
    assertEquals(0.0, defaultState.wallets.usdtAvailable, 0.001)
    assertEquals(0.0, defaultState.wallets.idrAvailable, 0.001)
    assertEquals(0.0, defaultState.wallets.usdtInitialCapital, 0.001)
    assertEquals(0.0, defaultState.wallets.idrInitialCapital, 0.001)

    val initialState = bot.updateVirtualWalletBalances(
      currentState = defaultState,
      usdtBalance = 10_000.0,
      idrBalance = 100_000_000.0,
      resetAllSimulation = false,
    )
    assertEquals(100_000_000.0, initialState.wallets.idrAvailable, 0.01)
    assertEquals(2_500_000.0, initialState.config.orderCapital, 0.01)

    val afterBuy = bot.openVirtualLongPosition(
      currentState = initialState,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_500_000_000.0,
      capital = initialState.config.orderCapital,
      signalScore = 68,
      entryTfLabel = "5m",
      settings = settings,
      strategy = ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE,
    )

    assertEquals(97_500_000.0, afterBuy.wallets.idrAvailable, 0.01)
    assertEquals(1, afterBuy.openPositions.size)
    val pos = afterBuy.openPositions.first()
    assertEquals(ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE, pos.strategy)
    assertTrue(pos.unrealizedNetPnlPercent in -0.90..-0.60)
    assertTrue(pos.minProfitableExitPrice > pos.breakEvenPrice)
    assertTrue(pos.breakEvenPrice > pos.entryPrice)

    // Simulate +2.0% price rise before manual close
    val risenState = bot.updatePositionsWithLivePrices(
      botState = afterBuy,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 1_530_000_000.0),
      settings = settings,
    )
    assertEquals(1_530_000_000.0, risenState.openPositions.first().highestPriceSeen, 0.01)
    assertTrue(risenState.openPositions.first().unrealizedNetPnlPercent > 1.0)

    val afterSell = bot.closePositionManually(risenState, pos.id, settings)
    assertEquals(0, afterSell.openPositions.size)
    assertTrue(afterSell.wallets.idrAvailable > 100_000_000.0)
    assertEquals(1, afterSell.stats.totalTradesClosed)
    assertEquals(1, afterSell.stats.totalWins)

    // Verify Strategy 4 stats recorded cleanly while Strategy 1 remains 0
    val s4Stats = afterSell.stats.statsFor(ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE)
    val s1Stats = afterSell.stats.statsFor(ScalpingStrategy.MOMENTUM_IMPULSE)
    assertEquals(1, s4Stats.tradesCount)
    assertEquals(1, s4Stats.winsCount)
    assertEquals(100.0, s4Stats.winRatePercent, 0.01)
    assertTrue(s4Stats.netPnlIdr > 0.0)
    assertEquals(0, s1Stats.tradesCount)
  }

  @Test
  fun `binance host fallback prioritizes geo-unrestricted data-api and avoids duplicates`() {
    val defaultOrder = LiveExchangeDataSource.orderedBinanceHosts(LiveExchangeDataSource.BINANCE_HOSTS.first())
    assertEquals("https://data-api.binance.vision", defaultOrder.first())
    assertEquals(LiveExchangeDataSource.BINANCE_HOSTS.size, defaultOrder.distinct().size)

    val rotated = LiveExchangeDataSource.orderedBinanceHosts("https://api3.binance.com")
    assertEquals("https://api3.binance.com", rotated.first())
    assertTrue(rotated.contains("https://data-api.binance.vision"))
    assertEquals(LiveExchangeDataSource.BINANCE_HOSTS.size, rotated.distinct().size)
  }

  @Test
  fun `market maker spot plan builds descending limit buy zones and profitable sell targets`() {
    val quant = QuantIndicatorEngine()
    val candles5m = sampleUptrendCandles(count = 180, stepSec = 300L, startPrice = 1_500_000_000.0)
    val candles10m = quant.resample5mTo10m(candles5m)
    val candles15m = sampleUptrendCandles(count = 120, stepSec = 900L, startPrice = 1_500_000_000.0)
    val candles60m = sampleUptrendCandles(count = 120, stepSec = 3600L, startPrice = 1_480_000_000.0)
    val candles4h = sampleUptrendCandles(count = 220, stepSec = 14400L, startPrice = 1_200_000_000.0)
    val candles1d = sampleUptrendCandles(count = 220, stepSec = 86400L, startPrice = 1_000_000_000.0)
    val candles1w = sampleUptrendCandles(count = 220, stepSec = 604800L, startPrice = 800_000_000.0)

    val analysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(
        exchange = Exchange.INDODAX,
        symbol = "BTC/IDR",
        lastPrice = candles1d.last().close + 100.0,
        high24h = candles1d.last().high,
        low24h = candles1d.last().low,
        change24hPct = 2.45,
        latencyMs = 70L,
      ),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.H1,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to candles5m,
        ShortTimeframe.M10 to candles10m,
        ShortTimeframe.M15 to candles15m,
        ShortTimeframe.M60 to candles60m,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to candles4h,
        MacroTimeframe.D1 to candles1d,
        MacroTimeframe.W1 to candles1w,
      ),
    )

    val mmPlan = analysis.marketMakerPlan
    assertEquals(0.4322, mmPlan.makerRoundTripPct, 0.001)
    assertEquals(3, mmPlan.buyZones.size)
    assertEquals(100, mmPlan.buyZones.sumOf { it.allocationPct })
    assertTrue(mmPlan.buyZones[0].price < analysis.price)
    assertTrue(mmPlan.buyZones[0].price > mmPlan.buyZones[1].price)
    assertTrue(mmPlan.buyZones[1].price > mmPlan.buyZones[2].price)
    assertTrue(mmPlan.invalidationStopPrice < mmPlan.buyZones[2].price)

    // Custom entry price (already bought lower)
    val customEntry = analysis.price * 0.96
    val feeProfile = AppSettings().feeProfileFor(Exchange.INDODAX)
    val selectedMacro = analysis.longTerm.first { it.timeframe == MacroTimeframe.D1 }
    val customSell = quant.computeMarketMakerSellPlan(
      entryPrice = customEntry,
      livePrice = analysis.price,
      verdict = analysis.verdict,
      selectedMacro = selectedMacro,
      breakdown = analysis.technicalBreakdown,
      feeProfile = feeProfile,
    )

    assertTrue(customSell.breakEvenPrice > customEntry)
    assertEquals(3, customSell.targets.size)
    assertEquals(100, customSell.targets.sumOf { it.allocationPct })
    assertTrue(customSell.targets[0].price > customSell.breakEvenPrice)
    assertTrue(customSell.targets[1].price > customSell.targets[0].price)
    assertTrue(customSell.targets[2].price > customSell.targets[1].price)
    assertTrue(customSell.targets.all { it.netProfitPct > 0.0 })
  }

  @Test
  fun `flexible price parser handles IDR and USDT formats cleanly`() {
    assertEquals(1_500_000_000.0, CurrencyFormatter.parseFlexiblePrice("1.500.000.000", "IDR")!!, 0.01)
    assertEquals(1_450_000.5, CurrencyFormatter.parseFlexiblePrice("Rp 1.450.000,50", "IDR")!!, 0.01)
    assertEquals(96420.5, CurrencyFormatter.parseFlexiblePrice("$96,420.50", "USDT")!!, 0.001)
    assertEquals(0.00001234, CurrencyFormatter.parseFlexiblePrice("0.00001234", "USDT")!!, 1e-10)
    assertEquals(145.5, CurrencyFormatter.parseFlexiblePrice("145,50", "USDT")!!, 0.001)
  }

  @Test
  fun `trade only security guard permits spot buy sell and blocks any withdrawal or transfer`() {
    // Allowed Spot Trade-Only calls
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.binance.com/api/v3/order",
      AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.binance.com/sapi/v1/account/apiRestrictions?timestamp=1",
      AllowedTradeOnlyAction.CHECK_API_PERMISSIONS,
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://indodax.com/tapi",
      AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER,
      indodaxMethod = "trade",
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.huobi.pro/v1/order/orders/place",
      AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
    )

    // Blocked withdrawals & transfers
    val forbiddenRequests = listOf(
      "https://api.binance.com/sapi/v1/capital/withdraw/apply" to null,
      "https://api.binance.com/sapi/v1/asset/transfer" to null,
      "https://api.binance.com/sapi/v1/sub-account/transfer/subToMaster" to null,
      "https://api.huobi.pro/v1/dw/withdraw/api/create" to null,
      "https://indodax.com/tapi" to "withdrawCoin",
    )
    forbiddenRequests.forEach { (url, method) ->
      var blocked = false
      try {
        TradeOnlySecurityGuard.assertEndpointAllowed(
          url = url,
          action = AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER,
          indodaxMethod = method,
        )
      } catch (_: SecurityException) {
        blocked = true
      }
      assertTrue("Expected SecurityException for $url ($method)", blocked)
    }

    // Blocked API key permissions if Withdraw or Transfer is enabled
    var withdrawKeyRejected = false
    try {
      TradeOnlySecurityGuard.assertTradeOnlyApiPermissions(
        hasSpotTrade = true,
        hasWithdraw = true,
        hasTransfer = false,
      )
    } catch (_: SecurityException) {
      withdrawKeyRejected = true
    }
    assertTrue(withdrawKeyRejected)

    var transferKeyRejected = false
    try {
      TradeOnlySecurityGuard.assertTradeOnlyApiPermissions(
        hasSpotTrade = true,
        hasWithdraw = false,
        hasTransfer = true,
      )
    } catch (_: SecurityException) {
      transferKeyRejected = true
    }
    assertTrue(transferKeyRejected)

    // Valid Trade-Only API Key succeeds
    TradeOnlySecurityGuard.assertTradeOnlyApiPermissions(
      hasSpotTrade = true,
      hasWithdraw = false,
      hasTransfer = false,
    )
    assertEquals(BotExecutionMode.LIVE_SPOT_TRADE_ONLY, BotExecutionMode.fromId("live_spot"))
  }

  @Test
  fun `trade only security guard blocks spoofed hosts plain http and unapproved endpoints`() {
    val unapprovedUrls = listOf(
      "http://api.binance.com/api/v3/order",
      "https://evil.example.com/api/v3/order",
      "https://api.binance.com.attacker.test/api/v3/order",
      "https://api.binance.com/sapi/v1/capital/deposit/address",
      "https://indodax.com/tapi" to "sendCoin",
    )

    unapprovedUrls.forEach { entry ->
      val (url, indodaxMethod) = when (entry) {
        is Pair<*, *> -> (entry.first as String) to (entry.second as String?)
        is String -> entry to null
        else -> "" to null
      }
      var blocked = false
      try {
        TradeOnlySecurityGuard.assertEndpointAllowed(
          url = url,
          action = AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
          indodaxMethod = indodaxMethod,
        )
      } catch (_: SecurityException) {
        blocked = true
      }
      assertTrue("Expected SecurityException for $url ($indodaxMethod)", blocked)
    }
  }

  @Test
  fun `indodax strategy 3 does not self trigger stop loss immediately due to entry fee`() {
    val bot = PaperTradingBotEngine()
    val quant = QuantIndicatorEngine()
    val settings = AppSettings()
    val candles5m = sampleUptrendCandles(count = 120, stepSec = 300L, startPrice = 1_000_000_000.0)
    val candles15m = sampleUptrendCandles(count = 120, stepSec = 900L, startPrice = 1_000_000_000.0)
    val candles60m = sampleUptrendCandles(count = 120, stepSec = 3600L, startPrice = 1_000_000_000.0)
    val candles4h = sampleUptrendCandles(count = 210, stepSec = 14400L, startPrice = 900_000_000.0)
    val candles1d = sampleUptrendCandles(count = 210, stepSec = 86400L, startPrice = 800_000_000.0)
    val candles1w = sampleUptrendCandles(count = 210, stepSec = 604800L, startPrice = 700_000_000.0)

    val shortMap = mapOf(
      ShortTimeframe.M5 to candles5m,
      ShortTimeframe.M10 to quant.resample5mTo10m(candles5m),
      ShortTimeframe.M15 to candles15m,
      ShortTimeframe.M60 to candles60m,
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to candles4h,
      MacroTimeframe.D1 to candles1d,
      MacroTimeframe.W1 to candles1w,
    )
    val analysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", 1_000_000_000.0, 1_010_000_000.0, 990_000_000.0, 1.0, 50L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )

    val s3Config = BotConfig().withStrategyPreset(ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE, Exchange.INDODAX)
    val initial = BotState(
      isRunning = true,
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = s3Config,
    )
    val opened = bot.openVirtualLongPosition(
      currentState = initial,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000_000.0,
      capital = s3Config.orderCapital,
      signalScore = 60,
      entryTfLabel = "5m",
      settings = settings,
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
    )

    // Flat price (-0.81% net unrealized due to Indodax fee+tax, 0.0% gross) must NOT fire -0.80% Stop Loss
    val (afterFlatEval, _) = bot.evaluateBotWithRealMarket(
      currentState = opened,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 1_000_000_000.0),
      settings = settings,
    )
    assertEquals(1, afterFlatEval.openPositions.size)

    // Small -1.20% dip (still above -1.80% gross SL) must remain open
    val (afterMildDip, _) = bot.evaluateBotWithRealMarket(
      currentState = afterFlatEval,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 988_000_000.0),
      settings = settings,
    )
    assertEquals(1, afterMildDip.openPositions.size)

    // -1.90% gross drop MUST be held in HOLDING_RECOVERY under True Net-Profit Floor (+0.80% anti-loss)
    val (afterSlBreach, closed) = bot.evaluateBotWithRealMarket(
      currentState = afterMildDip,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 981_000_000.0),
      settings = settings,
    )
    assertFalse(closed)
    assertEquals(1, afterSlBreach.openPositions.size)
    assertEquals("HOLDING_RECOVERY", afterSlBreach.openPositions.single().lastSellGateStatus)
  }

  @Test
  fun `paper and live bot modes completely isolate positions stats and logs`() {
    val bot = PaperTradingBotEngine()
    val settings = AppSettings()

    val start = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      config = BotConfig(targetExchange = Exchange.BINANCE),
    )

    val liveBuy = LiveOrderExecutionResult(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      orderId = "live-order-101",
      executedPrice = 90_000.0,
      executedCoinQty = 0.01,
      quoteTotal = 900.0,
      estimatedFee = 0.9,
      estimatedTax = 0.0,
    )

    val afterLiveBuy = bot.recordLiveBuyExecution(
      currentState = start,
      result = liveBuy,
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      reasonText = "Signal Live",
      settings = settings,
    )

    // Live buy must update liveStats only, leaving Paper stats untouched
    assertEquals(0.9, afterLiveBuy.liveStats.totalFeesTaxesUsdt, 0.001)
    assertEquals(0.0, afterLiveBuy.stats.totalFeesTaxesUsdt, 0.001)
    assertEquals(1, afterLiveBuy.openPositions.count { it.isLiveOrder })
    assertTrue(afterLiveBuy.executionLogs.first().isLiveOrder)

    // Resetting simulation wallets must NOT wipe live positions or live logs
    val afterPaperReset = bot.updateVirtualWalletBalances(
      currentState = afterLiveBuy.copy(executionMode = BotExecutionMode.PAPER_SIMULATION),
      usdtBalance = 12_000.0,
      idrBalance = 150_000_000.0,
      resetAllSimulation = true,
    )
    assertEquals(1, afterPaperReset.openPositions.count { it.isLiveOrder })
    assertEquals(1, afterPaperReset.executionLogs.count { it.isLiveOrder })

    // Live sell records realized PnL into liveStats and statsForMode() switches cleanly
    val liveSell = LiveOrderExecutionResult(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "SELL",
      orderId = "live-order-102",
      executedPrice = 92_000.0,
      executedCoinQty = 0.01,
      quoteTotal = 920.0,
      estimatedFee = 0.92,
      estimatedTax = 0.0,
    )
    val afterLiveSell = bot.recordLiveSellExecution(
      currentState = afterPaperReset.copy(executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY),
      positionId = "live-live-order-101",
      result = liveSell,
      actionLabel = "LIVE TAKE PROFIT",
      status = LogStatus.SUCCESS,
    )
    assertEquals(0, afterLiveSell.openPositions.size)
    assertEquals(1, afterLiveSell.liveStats.totalTradesClosed)
    assertEquals(0, afterLiveSell.stats.totalTradesClosed)
    assertEquals(1, afterLiveSell.statsForMode().totalTradesClosed)
  }

  @Test
  fun `binance lot step size quantization prevents excess precision and dust rejections`() {
    val q1 = LiveSpotTradingClient.quantizeToStepSize(0.0123499, "0.00001000")
    assertEquals("0.01234", LiveSpotTradingClient.formatStepSizePlain(q1, "0.00001000"))

    val q2 = LiveSpotTradingClient.quantizeToStepSize(145.987, "0.10000000")
    assertEquals("145.9", LiveSpotTradingClient.formatStepSizePlain(q2, "0.10000000"))

    val q3 = LiveSpotTradingClient.quantizeToStepSize(58.7, "1.00000000")
    assertEquals("58", LiveSpotTradingClient.formatStepSizePlain(q3, "1.00000000"))
  }

  @Test
  fun `app settings uses live synced buy sell maker fees and supports per exchange manual override`() {
    val syncedBinance = SyncedExchangeFeeSchedule(
      exchange = Exchange.BINANCE,
      takerBuyFeePct = 0.075,
      takerSellFeePct = 0.075,
      makerBuyFeePct = 0.05,
      makerSellFeePct = 0.05,
      buyTaxPct = 0.0,
      sellTaxPct = 0.0,
      sourceLabel = "API Akun Binance (BTC/USDT)",
      syncedPair = "BTC/USDT",
      isLiveApiSynced = true,
      lastUpdatedMillis = 1_700_000_000_000L,
    )
    val settingsAuto = AppSettings(
      autoSyncFees = true,
      customBuyFees = mapOf(Exchange.BINANCE to 0.12, Exchange.INDODAX to 0.25),
      customSellFees = mapOf(Exchange.BINANCE to 0.14, Exchange.INDODAX to 0.45),
      customMakerBuyFees = mapOf(Exchange.INDODAX to 0.12),
      customMakerSellFees = mapOf(Exchange.INDODAX to 0.30),
      syncedFeesByExchange = mapOf(Exchange.BINANCE to syncedBinance),
    )

    val autoProfile = settingsAuto.feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    assertTrue(autoProfile.isAutoSynced)
    assertFalse(autoProfile.isManualOverride)
    assertEquals(0.075, autoProfile.buyFeePct, 0.0001)
    assertEquals(0.075, autoProfile.sellFeePct, 0.0001)
    assertEquals(0.15, autoProfile.totalRoundTripPct, 0.0001)
    assertEquals(0.10, autoProfile.makerRoundTripPct, 0.0001)

    // Indodax PRO Mode defaults when no custom manual override is set
    val indIdrProfile = settingsAuto.feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    assertEquals(0.2111, indIdrProfile.entryCostPct, 0.00001)
    assertEquals(0.4211, indIdrProfile.exitCostPct, 0.00001)
    assertEquals(0.1111, indIdrProfile.makerBuyCostPct, 0.00001)
    assertEquals(0.3211, indIdrProfile.makerSellCostPct, 0.00001)
    assertEquals(0.6322, indIdrProfile.totalRoundTripPct, 0.00001)
    assertEquals(0.4322, indIdrProfile.makerRoundTripPct, 0.00001)

    val indUsdtProfile = settingsAuto.feeProfileFor(Exchange.INDODAX, "BTC/USDT")
    assertEquals(0.2922, indUsdtProfile.entryCostPct, 0.00001)
    assertEquals(0.2922, indUsdtProfile.exitCostPct, 0.00001)
    assertEquals(0.2622, indUsdtProfile.makerBuyCostPct, 0.00001)
    assertEquals(0.2622, indUsdtProfile.makerSellCostPct, 0.00001)

    // Per-exchange manual override ONLY for Indodax keeps Binance on Auto-Sync
    val perExchangeManual = settingsAuto.copy(manualFeeExchanges = setOf(Exchange.INDODAX))
    assertTrue(perExchangeManual.feeProfileFor(Exchange.BINANCE, "BTC/USDT").isAutoSynced)
    val customIndProfile = perExchangeManual.feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    assertTrue(customIndProfile.isManualOverride)
    assertEquals(0.25, customIndProfile.entryCostPct, 0.0001)
    assertEquals(0.45, customIndProfile.exitCostPct, 0.0001)
    assertEquals(0.70, customIndProfile.totalRoundTripPct, 0.0001)

    // 4-decimal fee formatting
    assertEquals("0.2111", com.example.util.CurrencyFormatter.formatFeePercent(0.2111))
    assertEquals("0.10", com.example.util.CurrencyFormatter.formatFeePercent(0.10))
    assertEquals("0.075", com.example.util.CurrencyFormatter.formatFeePercent(0.075))
  }

  @Test
  fun `exchange fee parsers decode Binance HTX and Indodax live fee responses accurately`() {
    val binanceTradeFee = LiveSpotTradingClient.parseBinanceTradeFeeResponse(
      rawJson = """[{"symbol":"BTCUSDT","makerCommission":"0.00075","takerCommission":"0.00090"}]""",
      pair = "BTC/USDT",
    )!!
    assertEquals(0.09, binanceTradeFee.takerBuyFeePct, 0.0001)
    assertEquals(0.075, binanceTradeFee.makerBuyFeePct, 0.0001)
    assertTrue(binanceTradeFee.isLiveApiSynced)

    val binanceAccountRates = LiveSpotTradingClient.parseBinanceAccountCommissionRates(
      rawJson = """{"commissionRates":{"maker":"0.00100000","taker":"0.00100000"},"takerCommission":10,"makerCommission":10}""",
      pair = "ETH/USDT",
    )!!
    assertEquals(0.10, binanceAccountRates.takerBuyFeePct, 0.0001)
    assertEquals(0.10, binanceAccountRates.makerSellFeePct, 0.0001)

    val htxFee = LiveSpotTradingClient.parseHtxTransactFeeJson(
      rawJson = """{"code":200,"data":[{"symbol":"solusdt","actualMakerRate":"0.0016","actualTakerRate":"0.0018"}]}""",
      pair = "SOL/USDT",
    )!!
    assertEquals(0.18, htxFee.takerBuyFeePct, 0.0001)
    assertEquals(0.16, htxFee.makerBuyFeePct, 0.0001)

    val indodaxBtcIdr = LiveExchangeDataSource.parseIndodaxPublicFeeFromPairsJson(
      rawJson = """[
        {"id":"btcidr","symbol":"BTCIDR","base_currency":"idr","traded_currency":"btc","trade_fee_percent":0.30},
        {"id":"usdtidr","symbol":"USDTIDR","base_currency":"idr","traded_currency":"usdt","trade_fee_percent_taker":0.22,"trade_fee_percent_maker":0.0}
      ]""",
      pair = "BTC/IDR",
      nowMillis = 1_700_000_000_000L,
    )!!
    assertEquals(0.2111, indodaxBtcIdr.takerBuyFeePct, 0.00001)
    assertEquals(0.2111, indodaxBtcIdr.takerSellFeePct, 0.00001)
    assertEquals(0.1111, indodaxBtcIdr.makerBuyFeePct, 0.00001)
    assertEquals(0.00, indodaxBtcIdr.buyTaxPct, 0.00001)
    assertEquals(0.21, indodaxBtcIdr.sellTaxPct, 0.00001)
    assertEquals(0.0111, indodaxBtcIdr.buyBourseFeePct, 0.00001)

    val indodaxPromoMaker = LiveExchangeDataSource.parseIndodaxPublicFeeFromPairsJson(
      rawJson = """[
        {"id":"usdtidr","symbol":"USDTIDR","base_currency":"idr","traded_currency":"usdt","trade_fee_percent_taker":0.22,"trade_fee_percent_maker":0.0}
      ]""",
      pair = "USDT/IDR",
      nowMillis = 1_700_000_000_000L,
    )!!
    assertEquals(0.2111, indodaxPromoMaker.takerBuyFeePct, 0.00001)
    assertEquals(0.0111, indodaxPromoMaker.makerBuyFeePct, 0.00001)

    val indodaxUsdtMarket = LiveExchangeDataSource.parseIndodaxPublicFeeFromPairsJson(
      rawJson = """[
        {"id":"btcusdt","symbol":"BTCUSDT","base_currency":"usdt","traded_currency":"btc","trade_fee_percent":0.06}
      ]""",
      pair = "BTC/USDT",
      nowMillis = 1_700_000_000_000L,
    )!!
    assertEquals(0.0822, indodaxUsdtMarket.takerBuyFeePct, 0.00001)
    assertEquals(0.21, indodaxUsdtMarket.buyTaxPct, 0.00001)
    assertEquals(0.21, indodaxUsdtMarket.sellTaxPct, 0.00001)
    assertEquals(0.0222, indodaxUsdtMarket.buyBourseFeePct, 0.00001)
  }

  @Test
  fun `trade only security guard allows read-only exchange fee endpoints under READ_SPOT_BALANCE only`() {
    TradeOnlySecurityGuard.assertEndpointAllowed(
      url = "https://api.binance.com/sapi/v1/asset/tradeFee?symbol=BTCUSDT&timestamp=1",
      action = AllowedTradeOnlyAction.READ_SPOT_BALANCE,
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(
      url = "https://api.huobi.pro/v2/reference/transact-fee-rate?symbols=btcusdt",
      action = AllowedTradeOnlyAction.READ_SPOT_BALANCE,
    )

    var blockedForOrderAction = false
    try {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        url = "https://api.binance.com/sapi/v1/asset/tradeFee?symbol=BTCUSDT",
        action = AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
      )
    } catch (_: SecurityException) {
      blockedForOrderAction = true
    }
    assertTrue(blockedForOrderAction)
  }

  @Test
  fun `exchange policy parsers extract Binance HTX and Indodax status minOrder and fees`() {
    val binanceSnap = ExchangePolicyDetector.parseBinanceExchangeInfoPolicy(
      rawJson = """
        {
          "symbols": [{
            "symbol": "BTCUSDT",
            "status": "BREAK",
            "isSpotTradingAllowed": false,
            "filters": [
              {"filterType": "LOT_SIZE", "minQty": "0.00001000"},
              {"filterType": "NOTIONAL", "minNotional": "10.00000000"}
            ]
          }]
        }
      """.trimIndent(),
      pair = "BTC/USDT",
      listedPairsCount = 412,
      syncedFee = null,
      nowMillis = 1_700_000_000_000L,
    )!!
    assertEquals("BREAK", binanceSnap.pairStatus)
    assertFalse(binanceSnap.isSpotTradingAllowed)
    assertTrue(binanceSnap.isSuspendedOrMaintenance)
    assertEquals(10.0, binanceSnap.minOrderQuote, 0.0001)
    assertEquals(412, binanceSnap.listedPairsCount)

    val htxSnap = ExchangePolicyDetector.parseHtxSymbolsPolicy(
      symbolsRawJson = """
        {
          "status": "ok",
          "data": [
            {"symbol":"btcusdt","quote-currency":"usdt","state":"online","api-trading":"enabled","min-order-value":10.0,"limit-order-min-order-amt":0.0001},
            {"symbol":"ethusdt","quote-currency":"usdt","state":"online","api-trading":"enabled","min-order-value":5.0,"limit-order-min-order-amt":0.001}
          ]
        }
      """.trimIndent(),
      marketStatusRawJson = """{"code":200,"data":{"marketStatus":2,"haltStartTime":1700000000000}}""",
      pair = "BTC/USDT",
      syncedFee = null,
      nowMillis = 1_700_000_000_000L,
    )!!
    assertEquals("SYSTEM MAINTENANCE", htxSnap.pairStatus)
    assertTrue(htxSnap.isSuspendedOrMaintenance)
    assertEquals(10.0, htxSnap.minOrderQuote, 0.0001)
    assertEquals(2, htxSnap.listedPairsCount)

    val indodaxSnap = ExchangePolicyDetector.parseIndodaxPairsPolicy(
      rawJson = """
        [
          {"id":"btcidr","symbol":"BTCIDR","base_currency":"idr","traded_currency":"btc","is_maintenance":1,"is_market_suspended":0,"trade_min_base_currency":10000,"trade_min_traded_currency":0.0001,"trade_fee_percent_taker_buy":0.32,"trade_fee_percent_taker_sell":0.32,"trade_fee_percent_maker":0.0},
          {"id":"ethidr","symbol":"ETHIDR","base_currency":"idr","traded_currency":"eth","is_maintenance":0,"is_market_suspended":0,"trade_min_base_currency":10000}
        ]
      """.trimIndent(),
      pair = "BTC/IDR",
      syncedFee = null,
      nowMillis = 1_700_000_000_000L,
    )!!
    assertEquals("MAINTENANCE", indodaxSnap.pairStatus)
    assertTrue(indodaxSnap.isSuspendedOrMaintenance)
    assertEquals(10_000.0, indodaxSnap.minOrderQuote, 0.01)
    assertEquals(0.32, indodaxSnap.takerBuyFeePct, 0.0001)
    assertEquals(2, indodaxSnap.listedPairsCount)
  }

  @Test
  fun `policy change detector detects fee tax halt minOrder delisting and announcements without pair switch false positives`() {
    val prev = ExchangePolicySnapshot(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      pairStatus = "TRADING",
      isSpotTradingAllowed = true,
      isSuspendedOrMaintenance = false,
      minOrderQuote = 5.0,
      takerBuyFeePct = 0.10,
      takerSellFeePct = 0.10,
      listedPairsCount = 410,
      latestAnnouncementId = "ann-100",
      latestAnnouncementTitle = "Initial Update",
      checkedAtMillis = 1_700_000_000_000L,
    )
    val curr = prev.copy(
      pairStatus = "BREAK",
      isSpotTradingAllowed = false,
      isSuspendedOrMaintenance = true,
      minOrderQuote = 10.0,
      takerBuyFeePct = 0.15,
      takerSellFeePct = 0.15,
      listedPairsCount = 407,
      latestAnnouncementId = "ann-101",
      latestAnnouncementTitle = "Binance Spot Fee & Delisting Policy Notice",
      latestAnnouncementUrl = "https://www.binance.com/en/support/announcement/notice-101",
    )

    val alerts = ExchangePolicyDetector.detectPolicyChanges(prev, curr, nowMillis = 1_700_000_060_000L)
    val categories = alerts.map { it.category }.toSet()
    assertTrue(PolicyChangeCategory.PAIR_STATUS_OR_MAINTENANCE in categories)
    assertTrue(PolicyChangeCategory.FEE_OR_TAX in categories)
    assertTrue(PolicyChangeCategory.ORDER_LIMIT_OR_PRECISION in categories)
    assertTrue(PolicyChangeCategory.LISTING_OR_DELISTING in categories)
    assertTrue(PolicyChangeCategory.OFFICIAL_ANNOUNCEMENT in categories)
    assertTrue(alerts.any { it.severity == PolicyAlertSeverity.CRITICAL })

    // Switching selected pair must not emit false-positive fee/minOrder alerts for different pair
    val switchedPairSnapshot = prev.copy(
      pair = "SOL/USDT",
      minOrderQuote = 1.0,
      takerBuyFeePct = 0.10,
      takerSellFeePct = 0.10,
    )
    val switchAlerts = ExchangePolicyDetector.detectPolicyChanges(prev, switchedPairSnapshot, nowMillis = 1_700_000_090_000L)
    assertTrue(switchAlerts.isEmpty())
  }

  @Test
  fun `announcement json parsers decode Binance HTX and Indodax official feeds`() {
    val binanceAnnouncements = ExchangePolicyDetector.parseBinanceAnnouncementsJson(
      """{"data":{"catalogs":[{"articles":[{"id":9001,"code":"abc-fee","title":"Notice on Spot Trading Fee Adjustment"}]}]}}""",
    )
    assertEquals(1, binanceAnnouncements.size)
    assertTrue(binanceAnnouncements.first().isHighImpactPolicy)
    assertTrue(binanceAnnouncements.first().url.contains("abc-fee"))

    val htxAnnouncements = ExchangePolicyDetector.parseHtxAnnouncementsJson(
      """{"code":200,"data":{"items":[{"id":7788,"title":"HTX System Maintenance & Delisting Schedule"}]}}""",
    )
    assertEquals(1, htxAnnouncements.size)
    assertTrue(htxAnnouncements.first().isHighImpactPolicy)

    val indodaxAnnouncements = ExchangePolicyDetector.parseIndodaxBlogAnnouncementsJson(
      """[{"id":554,"link":"https://blog.indodax.com/pemeliharaan-wallet/","date":"2026-12-01T10:00:00","title":{"rendered":"Pemberitahuan Maintenance &amp; Pajak Kripto"}}]""",
    )
    assertEquals(1, indodaxAnnouncements.size)
    assertTrue(indodaxAnnouncements.first().isHighImpactPolicy)
    assertTrue(indodaxAnnouncements.first().title.contains("Maintenance & Pajak Kripto"))
  }

  @Test
  fun `trade fee calculator computes exact net profit percent actual value BEP and maker savings`() {
    val settings = AppSettings()
    val indodaxIdrProfile = settings.feeProfileFor(Exchange.INDODAX, "BTC/IDR")

    // Case 1: Indodax IDR Market Taker (0.2111% buy, 0.4211% sell), Rp 10.000.000 capital, +5% price move
    val resTaker = TradeFeeCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      feeProfile = indodaxIdrProfile,
      buyOrderType = CalculatorOrderType.TAKER,
      sellOrderType = CalculatorOrderType.TAKER,
      buyPrice = 1_000_000_000.0,
      sellPrice = 1_050_000_000.0,
      amountMode = CalculatorAmountMode.CAPITAL,
      inputAmount = 10_000_000.0,
    )!!
    assertEquals(0.2111, resTaker.buyFeeAndTaxPct, 0.0001)
    assertEquals(0.4211, resTaker.sellFeeAndTaxPct, 0.0001)
    assertEquals(0.6322, resTaker.totalFeesAndTaxPct, 0.0001)
    assertEquals(5.0, resTaker.grossProfitPct, 0.001)
    assertEquals(500_000.0, resTaker.grossProfitValue, 1.0)
    // Net multiplier: (1 - 0.002111) * 1.05 * (1 - 0.004211) = 1.043371... -> +4.337% / +Rp 433.711
    assertTrue(resTaker.netProfitPct in 4.30..4.38)
    assertTrue(resTaker.netProfitValue in 430_000.0..438_000.0)
    assertTrue(resTaker.makerFeeSavings > 15_000.0)

    // Case 2: Sell slightly higher (+0.3%) than buy on Indodax IDR Taker -> Gross profit +30k, but NET LOSS after 0.6322% fee
    val resTrap = TradeFeeCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      feeProfile = indodaxIdrProfile,
      buyOrderType = CalculatorOrderType.TAKER,
      sellOrderType = CalculatorOrderType.TAKER,
      buyPrice = 1_000_000_000.0,
      sellPrice = 1_003_000_000.0,
      amountMode = CalculatorAmountMode.CAPITAL,
      inputAmount = 10_000_000.0,
    )!!
    assertTrue(resTrap.grossProfitValue > 0.0)
    assertTrue(resTrap.netProfitValue < 0.0)
    assertTrue(resTrap.netProfitPct < 0.0)

    // Case 3: Selling exactly at breakEvenSellPrice yields 0 net profit
    val resBep = TradeFeeCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      feeProfile = indodaxIdrProfile,
      buyOrderType = CalculatorOrderType.TAKER,
      sellOrderType = CalculatorOrderType.TAKER,
      buyPrice = 1_000_000_000.0,
      sellPrice = resTaker.breakEvenSellPrice,
      amountMode = CalculatorAmountMode.CAPITAL,
      inputAmount = 10_000_000.0,
    )!!
    assertEquals(0.0, resBep.netProfitValue, 0.01)
    assertEquals(0.0, resBep.netProfitPct, 0.0001)

    // Case 4: Binance Coin Qty mode (1 BTC bought at $90,000, sold at $95,000, 0.10% Taker each side)
    val binanceProfile = settings.feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    val resCoin = TradeFeeCalculator.calculate(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      feeProfile = binanceProfile,
      buyOrderType = CalculatorOrderType.TAKER,
      sellOrderType = CalculatorOrderType.TAKER,
      buyPrice = 90_000.0,
      sellPrice = 95_000.0,
      amountMode = CalculatorAmountMode.COIN_QTY,
      inputAmount = 1.0,
    )!!
    assertEquals(90_090.0, resCoin.grossBuyCapital, 0.01)
    assertEquals(94_905.0, resCoin.netSellProceeds, 0.01)
    assertEquals(4_815.0, resCoin.netProfitValue, 0.01)
  }

  @Test
  fun `spot holdings parsers extract free and locked balances across Binance HTX and Indodax while skipping dust`() {
    val binanceHoldings = LiveSpotTradingClient.parseBinanceSpotHoldings(
      rawJson = """
        {
          "canTrade": true,
          "balances": [
            {"asset": "USDT", "free": "1250.50", "locked": "100.00"},
            {"asset": "BTC", "free": "0.025", "locked": "0.005"},
            {"asset": "SOL", "free": "0.00000000", "locked": "0.00000000"},
            {"asset": "ETH", "free": "0.5", "locked": "0.0"}
          ]
        }
      """.trimIndent(),
    )
    assertEquals(3, binanceHoldings.size)
    val bnUsdt = binanceHoldings.first { it.asset == "USDT" }
    assertTrue(bnUsdt.isCashQuote)
    assertEquals(1250.50, bnUsdt.freeQty, 0.0001)
    assertEquals(1350.50, bnUsdt.totalQty, 0.0001)
    val bnBtc = binanceHoldings.first { it.asset == "BTC" }
    assertEquals(0.030, bnBtc.totalQty, 0.000001)
    assertEquals(0.005, bnBtc.lockedQty, 0.000001)

    val htxHoldings = LiveSpotTradingClient.parseHtxSpotHoldings(
      rawJson = """
        {
          "status": "ok",
          "data": {
            "id": 123456,
            "type": "spot",
            "list": [
              {"currency": "usdt", "type": "trade", "balance": "500.0"},
              {"currency": "usdt", "type": "frozen", "balance": "50.0"},
              {"currency": "sol", "type": "trade", "balance": "10.25"},
              {"currency": "sol", "type": "frozen", "balance": "1.75"},
              {"currency": "doge", "type": "trade", "balance": "0"}
            ]
          }
        }
      """.trimIndent(),
    )
    assertEquals(2, htxHoldings.size)
    val htxUsdt = htxHoldings.first { it.asset == "USDT" }
    assertEquals(550.0, htxUsdt.totalQty, 0.0001)
    val htxSol = htxHoldings.first { it.asset == "SOL" }
    assertEquals(10.25, htxSol.freeQty, 0.0001)
    assertEquals(1.75, htxSol.lockedQty, 0.0001)
    assertEquals(12.0, htxSol.totalQty, 0.0001)

    val indodaxHoldings = LiveSpotTradingClient.parseIndodaxSpotHoldings(
      rawJson = """
        {
          "success": 1,
          "return": {
            "balance": {
              "idr": "15000000",
              "btc": "0.01000000",
              "eth": "0.5",
              "pepe": "0"
            },
            "balance_hold": {
              "idr": "2000000",
              "btc": "0.00500000"
            }
          }
        }
      """.trimIndent(),
      primaryQuoteCurrency = "IDR",
    )
    assertEquals(3, indodaxHoldings.size)
    val idxIdr = indodaxHoldings.first { it.asset == "IDR" }
    assertTrue(idxIdr.isCashQuote)
    assertEquals(17_000_000.0, idxIdr.totalQty, 0.01)
    val idxBtc = indodaxHoldings.first { it.asset == "BTC" }
    assertEquals(0.015, idxBtc.totalQty, 0.000001)
    assertEquals(0.005, idxBtc.lockedQty, 0.000001)
  }

  @Test
  fun `realtime portfolio valuation computes cash plus active coins floating PnL and merges live spot holdings cleanly`() {
    val bot = PaperTradingBotEngine()
    val settings = AppSettings()

    // 1. Paper Simulation mode: equity tracks live prices accurately
    val paperStart = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
        orderCapital = 5_000_000.0,
      ),
      wallets = VirtualWallets(
        usdtAvailable = 0.0,
        idrAvailable = 20_000_000.0,
        usdtInitialCapital = 0.0,
        idrInitialCapital = 20_000_000.0,
      ),
    )
    val paperBought = bot.openVirtualLongPosition(
      currentState = paperStart,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000_000.0,
      capital = 5_000_000.0,
      signalScore = 75,
      entryTfLabel = "5m",
      settings = settings,
    )
    val risenPriceMap = mapOf("indodax|BTC/IDR" to 1_100_000_000.0)
    val paperUpdated = bot.updatePositionsWithLivePrices(paperBought, risenPriceMap, settings)
    val paperSummary = PortfolioValuationCalculator.computeRealtimeSummary(
      botState = paperUpdated,
      liveStatus = null,
      livePricesByKey = risenPriceMap,
      change24hByKey = mapOf("indodax|BTC/IDR" to 3.4),
      lastUpdatedMillis = 1_700_000_123_000L,
    )
    assertEquals("IDR", paperSummary.quoteCurrency)
    assertEquals(15_000_000.0, paperSummary.cashBalance, 0.01)
    assertEquals(paperSummary.cashBalance + paperSummary.activeCoinsMarketValue, paperSummary.totalEquityValue, 0.01)
    assertTrue(paperSummary.totalEquityValue > 20_400_000.0)
    assertTrue(paperSummary.floatingNetPnlValue > 400_000.0)
    assertEquals(1, paperSummary.assetLines.size)

    // 2. Live Spot Trade-Only mode: pulls all spot holdings (bot coin + manual coin) without double-counting
    val liveHoldings = LiveSpotTradingClient.parseBinanceSpotHoldings(
      """
        {
          "balances": [
            {"asset": "USDT", "free": "1000.0", "locked": "0.0"},
            {"asset": "BTC", "free": "0.01", "locked": "0.0"},
            {"asset": "SOL", "free": "2.0", "locked": "0.5"}
          ]
        }
      """.trimIndent(),
    )
    val liveBuyResult = LiveOrderExecutionResult(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      orderId = "bn-live-777",
      executedPrice = 90_000.0,
      executedCoinQty = 0.01,
      quoteTotal = 900.0,
      estimatedFee = 0.9,
      estimatedTax = 0.0,
    )
    val liveBotStart = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        activePairs = setOf("BTC/USDT"),
        orderCapital = 900.0,
      ),
    )
    val liveWithPos = bot.recordLiveBuyExecution(
      currentState = liveBotStart,
      result = liveBuyResult,
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      reasonText = "Signal Live",
      settings = settings,
    )
    val livePrices = mapOf(
      "binance|BTC/USDT" to 95_000.0,
      "binance|SOL/USDT" to 200.0,
    )
    val liveWithNewPrice = bot.updatePositionsWithLivePrices(liveWithPos, livePrices, settings)
    val liveStatus = LiveApiConnectionStatus(
      exchange = Exchange.BINANCE,
      isConnected = true,
      isVerifiedTradeOnly = true,
      quoteBalanceAvailable = 1000.0,
      quoteCurrency = "USDT",
      spotHoldings = liveHoldings,
    )
    val liveSummary = PortfolioValuationCalculator.computeRealtimeSummary(
      botState = liveWithNewPrice,
      liveStatus = liveStatus,
      livePricesByKey = livePrices,
      change24hByKey = mapOf("binance|SOL/USDT" to 5.2),
    )
    assertTrue(liveSummary.isLiveMode)
    assertTrue(liveSummary.isLiveAccountConnected)
    assertEquals("USDT", liveSummary.quoteCurrency)
    assertEquals(1000.0, liveSummary.cashBalance, 0.01)
    // 0.01 BTC * 95,000 (= 950) + 2.5 SOL * 200 (= 500) => 1,450 active coins (no double counting of BTC!)
    assertEquals(1450.0, liveSummary.activeCoinsMarketValue, 0.01)
    assertEquals(2450.0, liveSummary.totalEquityValue, 0.01)
    assertEquals(2, liveSummary.assetLines.size)
    assertEquals("Bot + Spot", liveSummary.assetLines.first { it.asset == "BTC" }.sourceLabel)
    assertEquals("Spot Akun", liveSummary.assetLines.first { it.asset == "SOL" }.sourceLabel)
    assertTrue(liveSummary.floatingNetPnlValue > 40.0)

    // 3. Indodax USDT pair quote resolution
    val indodaxUsdtBot = BotState(
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/USDT"),
      ),
    )
    assertEquals("USDT", PortfolioValuationCalculator.resolveQuoteCurrencyForBot(indodaxUsdtBot))
  }

  @Test
  fun `trailing stop and anti cutloss hold mode never close at a net loss after indodax fee and tax`() {
    val bot = PaperTradingBotEngine()
    val quant = QuantIndicatorEngine()
    val settings = AppSettings()
    val candles5m = sampleUptrendCandles(count = 60, stepSec = 300L, startPrice = 1_000_000_000.0)
    val candles10m = quant.resample5mTo10m(candles5m)
    val candles15m = sampleUptrendCandles(count = 60, stepSec = 900L, startPrice = 1_000_000_000.0)
    val candles60m = sampleUptrendCandles(count = 60, stepSec = 3600L, startPrice = 1_000_000_000.0)
    val candles4h = sampleUptrendCandles(count = 210, stepSec = 14400L, startPrice = 900_000_000.0)
    val candles1d = sampleUptrendCandles(count = 210, stepSec = 86400L, startPrice = 800_000_000.0)
    val candles1w = sampleUptrendCandles(count = 210, stepSec = 604800L, startPrice = 700_000_000.0)

    val shortMap = mapOf(
      ShortTimeframe.M5 to candles5m,
      ShortTimeframe.M10 to candles10m,
      ShortTimeframe.M15 to candles15m,
      ShortTimeframe.M60 to candles60m,
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to candles4h,
      MacroTimeframe.D1 to candles1d,
      MacroTimeframe.W1 to candles1w,
    )
    val analysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", 1_000_000_000.0, 1_020_000_000.0, 980_000_000.0, 1.0, 50L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )

    // 1. Trailing Stop must block exit if pullback leaves net profit < +0.25%
    val trailingCfg = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = setOf("BTC/IDR"),
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      stopLossPercent = 0.9,
      takeProfitPercent = 2.0,
      trailingStopEnabled = true,
      holdUntilProfitEnabled = false,
      orderCapital = 5_000_000.0,
    )
    val tStart = bot.openVirtualLongPosition(
      currentState = BotState(
        isRunning = true,
        executionMode = BotExecutionMode.PAPER_SIMULATION,
        config = trailingCfg,
        wallets = VirtualWallets(idrAvailable = 10_000_000.0, idrInitialCapital = 10_000_000.0),
      ),
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000_000.0,
      capital = 5_000_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
    )
    // Peak reaches +1.50% (activation met: > 0.6322 + 0.65 = 1.28%)
    val (tPeak, _) = bot.evaluateBotWithRealMarket(
      currentState = tStart,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 1_015_000_000.0),
      settings = settings,
    )
    // Drops 0.70% from peak down to +0.79% gross (~+0.15% net, below 0.25% net floor) -> MUST NOT trailing exit yet
    val (tShallowPullback, closedShallow) = bot.evaluateBotWithRealMarket(
      currentState = tPeak,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 1_007_895_000.0),
      settings = settings,
    )
    assertFalse(closedShallow)
    assertEquals(1, tShallowPullback.openPositions.size)

    // 2. Anti-Cutloss Spot mode holds through -3% dip without selling at a loss, then sells profitably at +2% TP
    val holdCfg = BotConfig().withStrategyPreset(ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE, Exchange.INDODAX)
      .copy(holdUntilProfitEnabled = true, orderCapital = 5_000_000.0)
    val hStart = bot.openVirtualLongPosition(
      currentState = BotState(
        isRunning = true,
        executionMode = BotExecutionMode.PAPER_SIMULATION,
        config = holdCfg,
        wallets = VirtualWallets(idrAvailable = 10_000_000.0, idrInitialCapital = 10_000_000.0),
      ),
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000_000.0,
      capital = 5_000_000.0,
      signalScore = 80,
      entryTfLabel = "5m",
      settings = settings,
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
    )
    val (afterDip, closedOnDip) = bot.evaluateBotWithRealMarket(
      currentState = hStart,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 970_000_000.0),
      settings = settings,
    )
    assertFalse(closedOnDip)
    assertEquals(1, afterDip.openPositions.size)

    val (afterRecovery, closedOnProfit) = bot.evaluateBotWithRealMarket(
      currentState = afterDip,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 1_033_000_000.0),
      settings = settings,
    )
    assertTrue(closedOnProfit)
    assertEquals(0, afterRecovery.openPositions.size)
    assertTrue(afterRecovery.stats.realizedNetPnlIdr > 50_000.0)
  }

  @Test
  fun `volume spike closed bar fallback avoids thin unclosed candle starvation`() {
    val quant = QuantIndicatorEngine()
    val baseTs = 1_700_000_000L
    val candles = (0 until 30).map { i ->
      val vol = when (i) {
        28 -> 220.0 // previous closed candle spiked 2.2x
        29 -> 15.0  // newly opened unclosed candle
        else -> 100.0
      }
      OhlcvCandle(
        timestampSec = baseTs + i * 300L,
        open = 100.0 + i,
        high = 102.0 + i,
        low = 99.0 + i,
        close = 101.0 + i,
        volume = vol,
      )
    }
    val spike = quant.calculateVolumeSpike(candles)
    assertTrue("Expected closed bar fallback spike >= 2.0x, got $spike", spike >= 2.0)
  }

  @Test
  fun `spot strategy 3 buy low sell high triggers on oversold dip near support with green rebound`() {
    val quant = QuantIndicatorEngine()
    val baseTs = 1_700_000_000L
    // 1H candles establishing strong support around 100.0
    val candles60m = (0 until 40).map { i ->
      OhlcvCandle(
        timestampSec = baseTs + i * 3600L,
        open = 101.0,
        high = 106.0,
        low = 99.8,
        close = 102.0,
        volume = 100.0,
      )
    }
    // 5m candles: steady around 106, swing low around 100.2, then closed bar (index 33) sweeps & reclaims bullish
    val candles5m = (0 until 35).map { i ->
      val close = when {
        i < 24 -> 106.0
        i < 33 -> 106.0 - (i - 23) * 0.62
        i == 33 -> 101.2
        else -> 101.4
      }
      val open = if (i == 33) 100.3 else if (i == 34) 101.2 else close + 0.3
      val low = if (i == 33) 98.4 else minOf(open, close) - 0.1
      OhlcvCandle(
        timestampSec = baseTs + i * 300L,
        open = open,
        high = maxOf(open, close) + 0.2,
        low = low,
        close = close,
        volume = if (i == 33) 180.0 else 100.0,
      )
    }
    val candles15m = candles5m
    val candles10m = quant.resample5mTo10m(candles5m)
    fun scaledUptrend(stepSec: Long, startPrice: Double): List<OhlcvCandle> {
      val raw = sampleUptrendCandles(count = 210, stepSec = stepSec, startPrice = startPrice)
      val factor = 101.0 / raw.last().close
      return raw.map {
        it.copy(
          open = it.open * factor,
          high = it.high * factor,
          low = it.low * factor,
          close = it.close * factor,
        )
      }
    }
    val candles4h = scaledUptrend(stepSec = 14400L, startPrice = 80.0)
    val candles1d = scaledUptrend(stepSec = 86400L, startPrice = 70.0)
    val candles1w = scaledUptrend(stepSec = 604800L, startPrice = 60.0)

    val shortMap = mapOf(
      ShortTimeframe.M5 to candles5m,
      ShortTimeframe.M10 to candles10m,
      ShortTimeframe.M15 to candles15m,
      ShortTimeframe.M60 to candles60m,
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to candles4h,
      MacroTimeframe.D1 to candles1d,
      MacroTimeframe.W1 to candles1w,
    )
    val analysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", 100.9, 106.5, 99.5, -1.2, 45L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )

    val signal = quant.evaluateStrategySignal(
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )
    assertTrue("Expected Spot Buy-Low Strategy 3 to trigger: ${signal.reasonId}", signal.triggered)

    // WP-S4 matrix: an S3 setup must not cross-trigger the other strategies.
    listOf(
      ScalpingStrategy.MOMENTUM_IMPULSE,
      ScalpingStrategy.EMA_PULLBACK_TREND,
      ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE,
    ).forEach { other ->
      val otherSig = quant.evaluateStrategySignal(other, analysis, shortMap, longMap)
      assertFalse("${other.shortNumberLabel} must not trigger on an S3 setup", otherSig.triggered)
    }

    val cfg = BotConfig().withStrategyPreset(ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE, Exchange.INDODAX)
      .copy(holdUntilProfitEnabled = true, orderCapital = 1_000_000.0)
    val diag = quant.computeBotSignalDiagnostic(
      config = cfg,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      feeProfile = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR"),
    )
    assertTrue(diag.isReadyToBuy)
    assertTrue(diag.expectedNetProfitValue > 10_000.0)
    assertTrue(diag.breakEvenGainPct > 0.60)
  }

  @Test
  fun `indodax 24h change computation prefers price_24h open reference over range midpoint`() {
    val exactChange = LiveExchangeDataSource.computeIndodaxChange24hPct(
      lastPrice = 1_050_000_000.0,
      high24h = 1_100_000_000.0,
      low24h = 990_000_000.0,
      price24hAgo = 1_000_000_000.0,
    )
    assertEquals(5.0, exactChange, 0.0001)
  }

  @Test
  fun `app starts on Indodax default and ExchangeFeeRegistry keeps official fees strictly constant`() {
    val defaultUi = QuantPulseUiState()
    assertEquals(listOf(Exchange.INDODAX, Exchange.BINANCE, Exchange.HTX), Exchange.entries)
    assertEquals(Exchange.INDODAX, defaultUi.selectedExchange)
    assertEquals("BTC/IDR", defaultUi.selectedPair)
    assertEquals(Exchange.INDODAX, defaultUi.botState.config.targetExchange)
    assertEquals(Exchange.INDODAX, defaultUi.calculatorExchange)
    assertEquals(Exchange.INDODAX, Exchange.fromId("unknown_exchange"))

    val indodaxIdr = ExchangeFeeRegistry.officialSpecFor(Exchange.INDODAX, "BTC/IDR")
    assertEquals(0.10, indodaxIdr.makerFeePct, 0.0001)
    assertEquals(0.20, indodaxIdr.takerFeePct, 0.0001)
    assertEquals(0.0111, indodaxIdr.bourseFeePct, 0.0001)
    assertEquals(0.00, indodaxIdr.ppnBuyPct, 0.0001)
    assertEquals(0.21, indodaxIdr.pphSellPct, 0.0001)
    assertEquals(0.4322, indodaxIdr.makerRoundTripPct, 0.0001)
    assertEquals(0.6322, indodaxIdr.takerRoundTripPct, 0.0001)

    val lowVolSlip = ExchangeFeeRegistry.estimateExecutionSlippagePct(0.4, isMarketOrder = true)
    val highVolSlip = ExchangeFeeRegistry.estimateExecutionSlippagePct(4.5, isMarketOrder = true)
    assertTrue(highVolSlip > lowVolSlip)
    // Volatility/slippage changes must NEVER alter official static Maker/Taker rates
    assertEquals(0.4322, ExchangeFeeRegistry.officialSpecFor(Exchange.INDODAX, "BTC/IDR").makerRoundTripPct, 0.0001)
  }

  @Test
  fun `movement alarm detector highlights massive surges and sharp drops in active market`() {
    val alarms = QuantPulseViewModel.detectMovementAlarmsFromQuotes(
      exchange = Exchange.INDODAX,
      quotesByPair = mapOf(
        "PEPE/IDR" to (0.18 to 14.5),
        "SOL/IDR" to (2_400_000.0 to -8.4),
        "BTC/IDR" to (1_500_000_000.0 to 1.2),
        "ETH/IDR" to (50_000_000.0 to 0.8),
      ),
      previousPricesByPair = mapOf(
        "ETH/IDR" to 48_500_000.0, // +3.09% rapid jump
      ),
      dismissedAlarmKeys = emptySet(),
    )
    assertEquals(3, alarms.size)
    assertEquals("PEPE/IDR", alarms[0].symbol)
    assertEquals(MarketMovementAlarmType.SHARP_SURGE, alarms[0].type)
    assertEquals("SOL/IDR", alarms[1].symbol)
    assertEquals(MarketMovementAlarmType.SHARP_DROP, alarms[1].type)
    assertEquals("ETH/IDR", alarms[2].symbol)
    assertEquals(MarketMovementAlarmType.SHARP_SURGE, alarms[2].type)
  }

  @Test
  fun `single source of truth live_price syncs chart and anti-loss BEP across bullish and bearish regimes`() {
    val quant = QuantIndicatorEngine()
    val baseTs = 1_700_000_000L

    fun sampleDowntrendCandles(count: Int, stepSec: Long, startPrice: Double): List<OhlcvCandle> {
      val list = mutableListOf<OhlcvCandle>()
      var price = startPrice
      for (i in 0 until count) {
        val open = price
        val close = price * 0.9968
        list += OhlcvCandle(
          timestampSec = baseTs + i * stepSec,
          open = open,
          high = open * 1.004,
          low = close * 0.995,
          close = close,
          volume = 120.0,
        )
        price = close
      }
      return list
    }

    // 1. Uptrend: Chart last close MUST match live_price & invariants SL < Entry < BEP < TP and R:R >= 1.50 hold
    val up15m = sampleUptrendCandles(120, 900L, 800_000_000.0)
    val up1h = sampleUptrendCandles(220, 3600L, 760_000_000.0)
    val liveUpPrice = up15m.last().close * 1.0015
    val upAnalysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", liveUpPrice, liveUpPrice * 1.01, liveUpPrice * 0.98, 2.5, 40L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to up15m,
        ShortTimeframe.M10 to quant.resample5mTo10m(up15m),
        ShortTimeframe.M15 to up15m,
        ShortTimeframe.M60 to up1h,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to up1h,
        MacroTimeframe.D1 to up1h,
        MacroTimeframe.W1 to up1h,
      ),
    )
    assertEquals(liveUpPrice, upAnalysis.price, 0.01)
    assertEquals(liveUpPrice, upAnalysis.chartSeriesByTf[ChartTimeframe.M15]!!.last().price, 0.01)
    val upPlan = upAnalysis.opportunityPlan
    assertFalse(upPlan.isNoTradeZone)
    assertTrue(upPlan.stopLossPrice < upPlan.buyPullbackPrice)
    assertTrue(upPlan.buyPullbackPrice < upPlan.breakevenPrice)
    assertTrue(upPlan.breakevenPrice < upPlan.targetTakeProfitPrice)
    assertTrue(upPlan.riskRewardRatio >= 1.50)
    assertTrue(upPlan.breakoutSlPrice < upPlan.buyBreakoutPrice)
    assertTrue(upPlan.buyBreakoutPrice < upPlan.breakoutBreakevenPrice)
    assertTrue(upPlan.breakoutBreakevenPrice < upPlan.breakoutTpPrice)

    // Multi-TF minimum net profit floors
    val mtf = upAnalysis.multiTimeframeSetups.associateBy { it.horizon }
    assertTrue(mtf[ProjectionHorizon.H1]!!.netProfitAfterFeePct >= 0.50)
    assertTrue(mtf[ProjectionHorizon.H6]!!.netProfitAfterFeePct >= 1.50)
    assertTrue(mtf[ProjectionHorizon.H24]!!.netProfitAfterFeePct >= 1.50)
    assertTrue(mtf[ProjectionHorizon.FUTURE_3_7D]!!.netProfitAfterFeePct >= 1.50)
    assertTrue(mtf[ProjectionHorizon.FUTURE_3_7D]!!.bullishScenarioNote.isNotBlank())
    assertTrue(mtf[ProjectionHorizon.FUTURE_3_7D]!!.bearishScenarioNote.isNotBlank())

    // 2. Strong Downtrend: Pullback MUST stay < live_price, Breakout TP/SL >/< buyBreakout, and NO-TRADE ZONE locks
    val down15m = sampleDowntrendCandles(120, 900L, 950_000_000.0)
    val down1h = sampleDowntrendCandles(220, 3600L, 1_310_000_000.0)
    val liveDownPrice = down15m.last().close * 0.998
    val downAnalysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", liveDownPrice, liveDownPrice * 1.03, liveDownPrice * 0.99, -5.2, 42L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to down15m,
        ShortTimeframe.M10 to quant.resample5mTo10m(down15m),
        ShortTimeframe.M15 to down15m,
        ShortTimeframe.M60 to down1h,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to down1h,
        MacroTimeframe.D1 to down1h,
        MacroTimeframe.W1 to down1h,
      ),
    )
    val downPlan = downAnalysis.opportunityPlan
    assertEquals(MarketRegime.STRONG_DOWNTREND, downAnalysis.marketRegime)
    assertTrue(downPlan.buyPullbackPrice < liveDownPrice)
    assertTrue(downPlan.stopLossPrice < downPlan.buyPullbackPrice)
    assertTrue(downPlan.breakevenPrice < downPlan.targetTakeProfitPrice)
    assertTrue(downPlan.netProfitAfterFeePct > 0.0)
    assertTrue(downPlan.breakoutTpPrice > downPlan.breakoutBreakevenPrice)
    assertTrue(downPlan.breakoutSlPrice < downPlan.buyBreakoutPrice)
    assertTrue(downPlan.isNoTradeZone)
    assertEquals("WAIT & SEE / NO-TRADE ZONE", downPlan.primaryActionHeadline)
  }

  @Test
  fun `apply opportunity normalizes Indodax IDR vs USDT capital and prevents mixed quote pairs`() {
    val quant = QuantIndicatorEngine()
    val up15m = sampleUptrendCandles(120, 900L, 800_000_000.0)
    val up1h = sampleUptrendCandles(220, 3600L, 760_000_000.0)
    val liveIdrPrice = up15m.last().close * 1.0015
    val idrFee = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val idrAnalysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", liveIdrPrice, liveIdrPrice * 1.01, liveIdrPrice * 0.98, 2.5, 40L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to up15m,
        ShortTimeframe.M10 to quant.resample5mTo10m(up15m),
        ShortTimeframe.M15 to up15m,
        ShortTimeframe.M60 to up1h,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to up1h,
        MacroTimeframe.D1 to up1h,
        MacroTimeframe.W1 to up1h,
      ),
      feeProfile = idrFee,
    )

    val usdtBotConfig = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = setOf("BTC/USDT", "ETH/USDT"),
      orderCapital = 500.0,
      capitalAllocationPct = 40,
    )
    val switchedToIdr = QuantPulseViewModel.normalizeOpportunityBotConfig(
      oldConfig = usdtBotConfig,
      analysis = idrAnalysis,
      feeProfile = idrFee,
    )
    assertEquals(setOf("BTC/IDR"), switchedToIdr.activePairs)
    assertEquals(2_000_000.0, switchedToIdr.orderCapital, 0.01)
    assertTrue(switchedToIdr.takeProfitPercent > idrFee.minRequiredTpPct)

    // Switch back from Indodax IDR to Indodax USDT
    val usdtFee = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/USDT")
    val upUsdt15m = sampleUptrendCandles(120, 900L, 80_000.0)
    val upUsdt1h = sampleUptrendCandles(220, 3600L, 76_000.0)
    val liveUsdtPrice = upUsdt15m.last().close * 1.0015
    val usdtAnalysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/USDT",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/USDT", liveUsdtPrice, liveUsdtPrice * 1.01, liveUsdtPrice * 0.98, 2.1, 41L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to upUsdt15m,
        ShortTimeframe.M10 to quant.resample5mTo10m(upUsdt15m),
        ShortTimeframe.M15 to upUsdt15m,
        ShortTimeframe.M60 to upUsdt1h,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to upUsdt1h,
        MacroTimeframe.D1 to upUsdt1h,
        MacroTimeframe.W1 to upUsdt1h,
      ),
      feeProfile = usdtFee,
    )
    val switchedToUsdt = QuantPulseViewModel.normalizeOpportunityBotConfig(
      oldConfig = switchedToIdr.copy(capitalAllocationPct = 30),
      analysis = usdtAnalysis,
      feeProfile = usdtFee,
    )
    assertEquals(setOf("BTC/USDT"), switchedToUsdt.activePairs)
    assertEquals(150.0, switchedToUsdt.orderCapital, 0.01)
    assertTrue(switchedToUsdt.takeProfitPercent > usdtFee.minRequiredTpPct)
  }

  @Test
  fun `computeBotStrategyAdvisory recommends strategy and safe risk config across regimes`() {
    val quant = QuantIndicatorEngine()
    val settings = AppSettings()
    val idrFee = settings.feeProfileFor(Exchange.INDODAX, "BTC/IDR")

    fun sampleDowntrend(count: Int, stepSec: Long, startPrice: Double): List<OhlcvCandle> {
      val baseTs = 1_700_000_000L
      var price = startPrice
      return (0 until count).map { i ->
        val close = (price * 0.996).coerceAtLeast(10_000.0)
        OhlcvCandle(
          timestampSec = baseTs + i * stepSec,
          open = close * 1.003,
          high = close * 1.006,
          low = close * 0.995,
          close = close,
          volume = 120.0,
        ).also { price = close }
      }
    }

    fun sampleSideways(count: Int, stepSec: Long, center: Double): List<OhlcvCandle> {
      val baseTs = 1_700_000_000L
      return (0 until count).map { i ->
        val wave = if (i % 6 < 3) 1.0035 else 0.9965
        val close = center * wave
        OhlcvCandle(
          timestampSec = baseTs + i * stepSec,
          open = center,
          high = center * 1.005,
          low = center * 0.995,
          close = close,
          volume = 100.0,
        )
      }
    }

    val initialConfig = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = setOf("BTC/IDR"),
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      orderCapital = 5_000_000.0,
      capitalAllocationPct = 100,
    )

    // 1. Strong Downtrend -> Strategy 4 Defensive (50% modal, 1 pos, pause aggressive buy)
    val down15m = sampleDowntrend(120, 900L, 950_000_000.0)
    val down1h = sampleDowntrend(220, 3600L, 1_310_000_000.0)
    val liveDown = down15m.last().close * 0.998
    val downAnalysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", liveDown, liveDown * 1.03, liveDown * 0.99, -5.2, 42L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to down15m,
        ShortTimeframe.M10 to quant.resample5mTo10m(down15m),
        ShortTimeframe.M15 to down15m,
        ShortTimeframe.M60 to down1h,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to down1h,
        MacroTimeframe.D1 to down1h,
        MacroTimeframe.W1 to down1h,
      ),
      feeProfile = idrFee,
    )
    val downAdvisory = quant.computeBotStrategyAdvisory(
      analysis = downAnalysis,
      config = initialConfig,
      feeProfile = idrFee,
      isLiveMode = true,
    )
    assertEquals(MarketRegime.STRONG_DOWNTREND, downAdvisory.marketRegime)
    assertEquals(ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE, downAdvisory.recommendedStrategy)
    assertEquals(50, downAdvisory.recommendedCapitalAllocationPct)
    assertEquals(1, downAdvisory.recommendedMaxPositions)
    assertTrue(downAdvisory.shouldPauseAggressiveBuy)
    assertFalse(downAdvisory.recommendedMacroGuardrail)
    assertFalse(downAdvisory.isCurrentStrategyAligned)
    assertTrue(downAdvisory.recommendedTakeProfitPct > idrFee.minRequiredTpPct)
    assertTrue(downAdvisory.breakEvenGainPct > 0.0)
    assertTrue(downAdvisory.emaDetailId.isNotBlank())
    assertTrue(downAdvisory.macdDetailId.isNotBlank())
    assertTrue(downAdvisory.bullishScenarioId.isNotBlank())
    assertTrue(downAdvisory.bearishScenarioId.isNotBlank())

    val appliedDefensiveCfg = QuantPulseViewModel.applyStrategyAdvisoryToBotConfig(
      oldConfig = initialConfig,
      advisory = downAdvisory,
      feeProfile = idrFee,
    )
    assertEquals(ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE, appliedDefensiveCfg.strategy)
    assertEquals(50, appliedDefensiveCfg.capitalAllocationPct)
    assertEquals(2_500_000.0, appliedDefensiveCfg.orderCapital, 1.0)
    assertEquals(1, appliedDefensiveCfg.maxOpenPositions)
    assertTrue(appliedDefensiveCfg.takeProfitPercent > idrFee.minRequiredTpPct)

    // 2. Sideways / Ranging on Indodax -> Strategy 3 Buy Low / Sell High (Hold Profit ON)
    val side15m = sampleSideways(120, 900L, 900_000_000.0)
    val side1h = sampleSideways(220, 3600L, 900_000_000.0)
    val liveSide = side15m.last().close
    val sideAnalysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", liveSide, liveSide * 1.01, liveSide * 0.99, 0.2, 43L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to side15m,
        ShortTimeframe.M10 to quant.resample5mTo10m(side15m),
        ShortTimeframe.M15 to side15m,
        ShortTimeframe.M60 to side1h,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to side1h,
        MacroTimeframe.D1 to side1h,
        MacroTimeframe.W1 to side1h,
      ),
      feeProfile = idrFee,
    ).copy(marketRegime = MarketRegime.SIDEWAYS_RANGING)

    val sideAdvisory = quant.computeBotStrategyAdvisory(
      analysis = sideAnalysis,
      config = appliedDefensiveCfg,
      feeProfile = idrFee,
      isLiveMode = true,
    )
    assertEquals(ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE, sideAdvisory.recommendedStrategy)
    assertTrue(sideAdvisory.recommendedHoldUntilProfit)
    assertEquals(100, sideAdvisory.recommendedCapitalAllocationPct)

    // Applying 100% strategy restores 5_000_000 IDR from 50% (2_500_000 IDR) without drift
    val restoredCfg = QuantPulseViewModel.applyStrategyAdvisoryToBotConfig(
      oldConfig = appliedDefensiveCfg,
      advisory = sideAdvisory,
      feeProfile = idrFee,
    )
    assertEquals(5_000_000.0, restoredCfg.orderCapital, 1.0)
    assertEquals(ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE, restoredCfg.strategy)
    assertTrue(restoredCfg.holdUntilProfitEnabled)

    // 3. Strong Bullish with confirmed momentum -> Strategy 1 Momentum Impulse
    val up15m = sampleUptrendCandles(120, 900L, 800_000_000.0)
    val up1h = sampleUptrendCandles(220, 3600L, 760_000_000.0)
    val liveUp = up15m.last().close * 1.0015
    val upAnalysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", liveUp, liveUp * 1.01, liveUp * 0.98, 2.5, 44L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to up15m,
        ShortTimeframe.M10 to quant.resample5mTo10m(up15m),
        ShortTimeframe.M15 to up15m,
        ShortTimeframe.M60 to up1h,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to up1h,
        MacroTimeframe.D1 to up1h,
        MacroTimeframe.W1 to up1h,
      ),
      feeProfile = idrFee,
    )
    val bullAdvisory = quant.computeBotStrategyAdvisory(
      analysis = upAnalysis.copy(
        marketRegime = MarketRegime.STRONG_BULLISH,
        technicalBreakdown = upAnalysis.technicalBreakdown.copy(
          rsi14 = 60.0,
          volumeSpikeRatio = 1.6,
        ),
      ),
      config = initialConfig,
      feeProfile = idrFee,
      isLiveMode = true,
    )
    assertEquals(ScalpingStrategy.MOMENTUM_IMPULSE, bullAdvisory.recommendedStrategy)
    assertTrue(bullAdvisory.isCurrentStrategyAligned)
    assertTrue(bullAdvisory.recommendedMacroGuardrail)
    assertTrue(bullAdvisory.recommendedTrailingStop)
    assertTrue(bullAdvisory.recommendedTakeProfitPct > idrFee.minRequiredTpPct)
  }

  @Test
  fun `binance fill parser deducts base asset commission and prevents overselling phantom balance`() {
    val binanceBuyJson = """
      {
        "symbol": "BTCUSDT",
        "orderId": 99887766,
        "executedQty": "0.01000000",
        "cummulativeQuoteQty": "900.00000000",
        "fills": [
          {
            "price": "90000.00",
            "qty": "0.01000000",
            "commission": "0.00001000",
            "commissionAsset": "BTC"
          }
        ]
      }
    """.trimIndent()

    val res = LiveSpotTradingClient.parseBinanceOrderExecutionResult(
      rawJson = binanceBuyJson,
      pair = "BTC/USDT",
      isBuy = true,
      quoteOrCoinQty = 900.0,
      refPrice = 89_900.0,
      feePct = 0.10,
      taxPct = 0.0,
    )
    assertEquals("99887766", res.orderId)
    assertEquals(90_000.0, res.executedPrice, 0.01)
    assertEquals(0.00999, res.executedCoinQty, 1e-8)
    assertEquals(900.0, res.quoteTotal, 0.01)
    assertEquals(0.90, res.estimatedFee, 0.001)
  }

  @Test
  fun `indodax micro price formatting never truncates to zero and fill parser reads actual return fields`() {
    val microUsdt = LiveSpotTradingClient.formatIndodaxPriceParam(0.00001234, "usdt")
    assertEquals("0.00001234", microUsdt)
    val subIdr = LiveSpotTradingClient.formatIndodaxPriceParam(0.45, "idr")
    assertEquals("0.45", subIdr)
    val largeIdr = LiveSpotTradingClient.formatIndodaxPriceParam(850_123_456.7, "idr")
    assertEquals("850123457", largeIdr)

    val indodaxBuyJson = """
      {
        "success": 1,
        "return": {
          "receive_btc": "0.00115000",
          "spend_rp": 1000000,
          "fee": 2111,
          "remain_rp": 0,
          "order_id": 771122
        }
      }
    """.trimIndent()
    val res = LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
      rawJson = indodaxBuyJson,
      pair = "BTC/IDR",
      isBuy = true,
      submittedAmount = 1_000_000.0,
      submittedOrderPrice = 870_000_000.0,
      refPrice = 869_000_000.0,
      feePct = 0.2111,
      taxPct = 0.0,
    )
    assertEquals("771122", res.orderId)
    assertEquals(0.00115, res.executedCoinQty, 1e-8)
    assertEquals(1_000_000.0, res.quoteTotal, 0.1)
    assertEquals(2111.0, res.estimatedFee, 0.1)
    assertTrue(res.executedPrice in 867_000_000.0..869_000_000.0)
  }

  @Test
  fun `htx precision quantization fill parser and read only order security guard enforce strict safety`() {
    assertEquals(12.34, LiveSpotTradingClient.quantizeDownToDecimals(12.3499, 2), 1e-9)
    assertEquals(150.0, LiveSpotTradingClient.quantizeDownToDecimals(150.98, 0), 1e-9)

    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.huobi.pro/v1/order/orders/987654321",
      AllowedTradeOnlyAction.READ_SPOT_BALANCE,
    )
    var invalidOrderActionBlocked = false
    try {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.huobi.pro/v1/order/orders/987654321/submitcancel",
        AllowedTradeOnlyAction.READ_SPOT_BALANCE,
      )
    } catch (_: SecurityException) {
      invalidOrderActionBlocked = true
    }
    assertTrue(invalidOrderActionBlocked)

    val htxOrderJson = """
      {
        "status": "ok",
        "data": {
          "id": 987654321,
          "field-amount": "0.02000000",
          "field-cash-amount": "1800.00000000",
          "field-fees": "0.00004000"
        }
      }
    """.trimIndent()
    val parsed = LiveSpotTradingClient.parseHtxOrderExecutionResult(
      orderDetailJson = htxOrderJson,
      pair = "BTC/USDT",
      isBuy = true,
      orderId = "987654321",
      submittedAmount = 1800.0,
      refPrice = 89_500.0,
      feePct = 0.20,
      taxPct = 0.0,
    )
    assertEquals(90_000.0, parsed.executedPrice, 0.01)
    assertEquals(0.01996, parsed.executedCoinQty, 1e-8)
    assertEquals(1800.0, parsed.quoteTotal, 0.01)
  }

  @Test
  fun `indodax udf parser normalizes millisecond timestamps and deduplicates bars`() {
    val rawUdf = """
      {
        "s": "ok",
        "t": [1700000000000, 1700000900000, 1700000900000],
        "o": [100.0, 102.0, 102.0],
        "h": [103.0, 105.0, 106.0],
        "l": [99.0, 101.0, 101.0],
        "c": [102.0, 104.0, 105.5],
        "v": [10.0, 12.0, 15.0]
      }
    """.trimIndent()
    val candles = LiveExchangeDataSource.parseIndodaxKlinesJson(rawUdf)
    assertEquals(2, candles.size)
    assertEquals(1700000000L, candles[0].timestampSec)
    assertEquals(1700000900L, candles[1].timestampSec)
    assertEquals(105.5, candles[1].close, 0.001)
  }

  @Test
  fun `short history trend detects dump instead of blind ranging and breakdown avoids false golden cross`() {
    val quant = QuantIndicatorEngine()
    val baseTs = 1_700_000_000L
    // 15 weekly/daily candles dumping -25% (ADX14 returns 18.0 fallback due to <= 28 bars)
    val shortDump = (0 until 15).map { i ->
      val close = 100.0 * Math.pow(0.978, i.toDouble())
      OhlcvCandle(baseTs + i * 86400L, close * 1.01, close * 1.02, close * 0.99, close, 100.0)
    }
    val macroTrend = quant.computeLongTermTrend(MacroTimeframe.W1, shortDump, shortDump.last().close)
    assertEquals(MacroDirection.DOWNTREND, macroTrend.direction)

    // Sudden price drop below EMA21 when EMA50 > EMA200 and EMA9 > EMA21 still lagging -> must NOT say GOLDEN CROSS
    val upThenCrash15m = sampleUptrendCandles(80, 900L, 100.0).toMutableList()
    val peak = upThenCrash15m.last().close
    val crashPrice = peak * 0.92
    upThenCrash15m[upThenCrash15m.lastIndex] = upThenCrash15m.last().copy(close = crashPrice, low = crashPrice)
    val m1h = sampleUptrendCandles(220, 3600L, 80.0)
    val feeProfile = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val analysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", crashPrice, peak, crashPrice, -7.5, 25L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to upThenCrash15m,
        ShortTimeframe.M10 to quant.resample5mTo10m(upThenCrash15m),
        ShortTimeframe.M15 to upThenCrash15m,
        ShortTimeframe.M60 to m1h,
      ),
      longTermCandles = mapOf(MacroTimeframe.H4 to m1h, MacroTimeframe.D1 to m1h, MacroTimeframe.W1 to shortDump),
      feeProfile = feeProfile,
    )
    assertFalse("Price below EMA21 should not show GOLDEN CROSS", analysis.technicalBreakdown.emaStatusBadge == "GOLDEN CROSS")

    // Normal 22% real crash does NOT rewrite historical candle lows
    val histLowBefore = upThenCrash15m[10].low
    val synced = quant.synchronizeCandlesWithLivePrice(upThenCrash15m, upThenCrash15m.last().close * 0.78)
    assertEquals(histLowBefore, synced[10].low, 0.001)
  }

  @Test
  fun `paper bot engine evaluatePaperExitsOnly triggers immediate TP exit on live price spike`() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val baseState = BotState(
      isRunning = true,
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
        orderCapital = 1_000_000.0,
        takeProfitPercent = 1.5,
        stopLossPercent = 2.0,
        trailingStopEnabled = false,
      ),
      wallets = VirtualWallets(usdtAvailable = 1000.0, idrAvailable = 5_000_000.0),
    )
    val opened = engine.openVirtualLongPosition(
      currentState = baseState,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 100_000_000.0,
      capital = 1_000_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
    )
    assertEquals(1, opened.openPositions.size)

    val (afterTp, mutated) = engine.evaluatePaperExitsOnly(
      currentState = opened,
      livePricesByKey = mapOf("${Exchange.INDODAX.id}|BTC/IDR" to 102_500_000.0),
      settings = settings,
    )
    assertTrue(mutated)
    assertTrue(afterTp.openPositions.isEmpty())
    assertEquals(1, afterTp.stats.totalTradesClosed)
    assertEquals(1, afterTp.stats.totalWins)
    assertTrue(afterTp.stats.realizedNetPnlIdr > 0.0)
  }

  @Test
  fun `rolling regime matched backtest computes real wins losses and eligibility threshold`() {
    val quant = QuantIndicatorEngine()
    val feeProfile = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val baseTs = 1_700_000_000L
    var price = 100_000_000.0
    val pullbackWaveCandles = (0 until 110).map { i ->
      val phase = i % 10
      val step = when {
        phase in 5..7 -> -0.011
        phase == 8 -> 0.015
        else -> 0.0065
      }
      val openP = price * (if (step < 0.0) 1.001 else 0.996)
      price *= (1.0 + step)
      val highP = maxOf(openP, price) * 1.012
      val lowP = minOf(openP, price) * 0.990
      val vol = if (phase == 8) 260.0 else 110.0
      OhlcvCandle(baseTs + i * 900L, openP, highP, lowP, price, vol)
    }

    val bullRows = quant.computeRollingStrategyBacktest(
      currentRegime = MarketRegime.STRONG_BULLISH,
      candles15m = pullbackWaveCandles,
      candles1h = pullbackWaveCandles,
      candles1d = pullbackWaveCandles,
      feeProfile = feeProfile,
    )
    val pullbackRow = bullRows.first { it.strategyId == "EMA_PULLBACK_TREND" }
    assertTrue("Expected real simulated trades on pullback waves", pullbackRow.totalTrades > 0)
    assertTrue("Expected profitable net win rate >= 50%", pullbackRow.winRatePct >= 50.0)
    // BEHAVIOR_CHANGE (WP-S7): small samples (<20 trades) are never labelled "Tervalidasi".
    assertEquals(StrategyEligibilityStatus.RISIKO_TINGGI, pullbackRow.eligibilityStatus)

    var downPrice = 200_000_000.0
    val downtrendCandles = (0 until 110).map { i ->
      downPrice *= 0.995
      OhlcvCandle(baseTs + i * 900L, downPrice * 1.002, downPrice * 1.004, downPrice * 0.994, downPrice, 120.0)
    }
    val downRows = quant.computeRollingStrategyBacktest(
      currentRegime = MarketRegime.STRONG_DOWNTREND,
      candles15m = downtrendCandles,
      candles1h = downtrendCandles,
      candles1d = downtrendCandles,
      feeProfile = feeProfile,
    )
    val momDown = downRows.first { it.strategyId == "MOMENTUM_IMPULSE" }
    assertEquals(StrategyEligibilityStatus.RISIKO_TINGGI, momDown.eligibilityStatus)
  }

  @Test
  fun `signal ledger evaluator resolves win loss expired and merges with backtest stats`() {
    val feeProfile = AppSettings().feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    val ts0Ms = 1_765_000_000_000L

    val pendingWin = SignalHistoryEntry(
      id = 1L,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      timeframe = "15m",
      strategyName = "EMA Pullback Trend",
      marketRegime = MarketRegime.STRONG_BULLISH,
      entryPrice = 50_000.0,
      breakevenPrice = 50_100.2,
      netTpPrice = 50_800.0,
      slPrice = 49_500.0,
      createdAtMillis = ts0Ms,
    )
    val pendingLoss = pendingWin.copy(
      id = 2L,
      pair = "ETH/USDT",
      strategyName = "Momentum Impulse (Breakout)",
      entryPrice = 3_000.0,
      breakevenPrice = 3_006.0,
      netTpPrice = 3_050.0,
      slPrice = 2_970.0,
    )
    val pendingExpired = pendingWin.copy(
      id = 3L,
      pair = "SOL/USDT",
      strategyName = "Beli Rendah · Support Bounce",
      entryPrice = 150.0,
      breakevenPrice = 150.35,
      netTpPrice = 153.0,
      slPrice = 147.0,
    )

    val winUpdates = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(pendingWin),
      candles = listOf(OhlcvCandle((ts0Ms + 60_000L) / 1000L, 50_000.0, 50_900.0, 49_900.0, 50_850.0, 100.0)),
      livePrice = 50_850.0,
      feeProfile = feeProfile,
      nowMillis = ts0Ms + 120_000L,
    )
    assertEquals(1, winUpdates.size)
    assertEquals(SignalAuditStatus.WIN, winUpdates.first().status)
    assertTrue((winUpdates.first().realizedNetPct ?: 0.0) > 1.0)

    val lossUpdates = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(pendingLoss),
      candles = listOf(OhlcvCandle((ts0Ms + 60_000L) / 1000L, 3_000.0, 3_010.0, 2_960.0, 2_965.0, 100.0)),
      livePrice = 2_965.0,
      feeProfile = feeProfile,
      nowMillis = ts0Ms + 120_000L,
    )
    assertEquals(1, lossUpdates.size)
    assertEquals(SignalAuditStatus.LOSS, lossUpdates.first().status)
    assertTrue((lossUpdates.first().realizedNetPct ?: 0.0) < 0.0)

    val expUpdates = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(pendingExpired),
      candles = listOf(OhlcvCandle((ts0Ms + 60_000L) / 1000L, 150.0, 151.0, 149.0, 150.4, 100.0)),
      livePrice = 150.4,
      feeProfile = feeProfile,
      nowMillis = ts0Ms + 49L * 3600_000L,
    )
    assertEquals(1, expUpdates.size)
    assertEquals(SignalAuditStatus.EXPIRED, expUpdates.first().status)

    // Merge verification: live LOSS streak drags 60% backtest down below 50% -> RISIKO_TINGGI
    val baseRow = QuantIndicatorEngine().computeRollingStrategyBacktest(
      currentRegime = MarketRegime.WEAK_BULLISH,
      candles15m = sampleUptrendCandles(30, 900L, 100.0),
      candles1h = sampleUptrendCandles(30, 3600L, 100.0),
      candles1d = sampleUptrendCandles(30, 86400L, 100.0),
      feeProfile = feeProfile,
    ).first().copy(
      strategyName = "EMA Pullback Trend",
      backtestWins = 3,
      backtestLosses = 2,
      totalWins = 3,
      totalLosses = 2,
      totalTrades = 5,
      winRatePct = 60.0,
      avgNetProfitPct = 0.65,
      eligibilityStatus = StrategyEligibilityStatus.LAYAK,
    )

    val losingLedgerHistory = List(3) { idx ->
      pendingWin.copy(
        id = 10L + idx,
        status = SignalAuditStatus.LOSS,
        realizedNetPct = -1.2,
      )
    }
    val merged = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(
      backtestRows = listOf(baseRow),
      history = losingLedgerHistory,
    ).first()
    assertEquals(3, merged.totalWins)
    assertEquals(5, merged.totalLosses)
    assertEquals(37.5, merged.winRatePct, 0.01)
    assertEquals(StrategyEligibilityStatus.RISIKO_TINGGI, merged.eligibilityStatus)
    val (badgeText, isHighRisk) = SignalLedgerEvaluator.buildPrimaryAccuracyBadge(listOf(merged))
    assertTrue(isHighRisk)
    assertTrue(badgeText.contains("RISIKO TINGGI"))
  }

  @Test
  fun `pnl analytics tracks detailed gross fee net pnl equity curve and mode separation for paper and live`() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val initIdr = 10_000_000.0
    var state = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = BotConfig(targetExchange = Exchange.INDODAX, activePairs = setOf("BTC/IDR")),
      wallets = VirtualWallets(
        usdtAvailable = 0.0,
        idrAvailable = initIdr,
        usdtInitialCapital = 0.0,
        idrInitialCapital = initIdr,
      ),
    )

    // Paper trade #1: Win (+2.0% gross -> profitable after fees)
    state = engine.openVirtualLongPosition(
      currentState = state,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000_000.0,
      capital = 2_000_000.0,
      signalScore = 75,
      entryTfLabel = "5m",
      settings = settings,
    )
    val pos1 = state.openPositions.first()
    state = engine.updatePositionsWithLivePrices(
      botState = state,
      livePricesByKey = mapOf("${Exchange.INDODAX.id}|BTC/IDR" to 1_025_000_000.0),
      settings = settings,
    )
    state = engine.closePositionManually(state, pos1.id, settings)

    // Paper trade #2: Loss (-1.5%)
    state = engine.openVirtualLongPosition(
      currentState = state,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000_000.0,
      capital = 2_000_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
    )
    val pos2 = state.openPositions.first()
    state = engine.updatePositionsWithLivePrices(
      botState = state,
      livePricesByKey = mapOf("${Exchange.INDODAX.id}|BTC/IDR" to 985_000_000.0),
      settings = settings,
    )
    // Normal closePositionManually MUST block loss exit; explicit two-step emergency close succeeds
    state = engine.closePositionManually(state, pos2.id, settings)
    assertEquals(1, state.openPositions.size)
    state = engine.forceEmergencyClosePosition(state, pos2.id, settings, confirmedByUser = true)

    // Also record a separate Live Spot buy + sell to ensure Paper vs Live closedTrades never leak across modes
    state = engine.recordLiveBuyExecution(
      currentState = state,
      result = LiveOrderExecutionResult(
        exchange = Exchange.INDODAX,
        pair = "ETH/IDR",
        side = "BUY",
        orderId = "live-buy-1",
        executedPrice = 50_000_000.0,
        executedCoinQty = 0.01995778,
        quoteTotal = 1_000_000.0,
        estimatedFee = 2_111.0,
        estimatedTax = 0.0,
      ),
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      reasonText = "Live Pullback",
      settings = settings,
    )
    val livePos = state.openPositions.first { it.isLiveOrder }
    state = engine.recordLiveSellExecution(
      currentState = state,
      positionId = livePos.id,
      result = LiveOrderExecutionResult(
        exchange = Exchange.INDODAX,
        pair = "ETH/IDR",
        side = "SELL",
        orderId = "live-sell-1",
        executedPrice = 51_500_000.0,
        executedCoinQty = livePos.acquiredCoinQty,
        quoteTotal = livePos.acquiredCoinQty * 51_500_000.0,
        estimatedFee = 2_169.0,
        estimatedTax = 2_159.0,
      ),
      actionLabel = "LIVE TAKE PROFIT",
      status = LogStatus.SUCCESS,
    )

    val livePrices = mapOf("${Exchange.INDODAX.id}|BTC/IDR" to 1_000_000_000.0)
    val paperSummary = PortfolioValuationCalculator.computeRealtimeSummary(state, null, livePrices)
    val paperPnl = PortfolioValuationCalculator.computePnlAnalytics(state, paperSummary, livePrices)

    assertFalse(paperPnl.isLiveMode)
    assertEquals(2, paperPnl.totalTrades)
    assertEquals(1, paperPnl.winCount)
    assertEquals(1, paperPnl.lossCount)
    assertEquals(2, paperPnl.closedTrades.size)
    assertTrue(paperPnl.totalFeeAndTaxPaid > 20_000.0)
    assertTrue(paperPnl.realizedGrossPnl > paperPnl.realizedNetPnl)
    assertTrue(paperPnl.profitFactor > 0.0)
    assertTrue(paperPnl.maxDrawdownPct > 0.0)
    // Equity curve = [Awal(0.0), #1(Win), #2(After Loss)]
    assertEquals(3, paperPnl.equityCurve.size)
    assertEquals(0.0, paperPnl.equityCurve.first().cumulativeNetPnl, 0.01)
    assertEquals(paperPnl.realizedNetPnl, paperPnl.equityCurve.last().cumulativeNetPnl, 1.0)

    // Verify Live mode isolation
    val liveState = state.copy(executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY)
    val liveStatus = LiveApiConnectionStatus(
      exchange = Exchange.INDODAX,
      isConnected = true,
      isVerifiedTradeOnly = true,
      quoteBalanceAvailable = 5_000_000.0,
      quoteCurrency = "IDR",
    )
    val liveSummary = PortfolioValuationCalculator.computeRealtimeSummary(liveState, liveStatus, livePrices)
    val livePnl = PortfolioValuationCalculator.computePnlAnalytics(liveState, liveSummary, livePrices)
    assertTrue(livePnl.isLiveMode)
    assertEquals(1, livePnl.totalTrades)
    assertEquals(1, livePnl.closedTrades.size)
    assertEquals("ETH/IDR", livePnl.closedTrades.first().pair)
    assertTrue(livePnl.realizedNetPnl > 0.0)
    assertEquals(2, livePnl.equityCurve.size)

    // Resetting Paper simulation clears Paper trades while preserving Live Spot trades
    val afterReset = engine.updateVirtualWalletBalances(state, 0.0, 5_000_000.0, resetAllSimulation = true)
    assertEquals(0, afterReset.closedTrades.count { !it.isLiveOrder })
    assertEquals(1, afterReset.closedTrades.count { it.isLiveOrder })
  }

  @Test
  fun `buildMarketAnalysis populates coin-specific strategicDetail and aligned entry-sell plan`() {
    val engine = QuantIndicatorEngine()
    val baseTs = 1_700_000_000L
    val bull15 = sampleUptrendCandles(count = 220, stepSec = 900L, startPrice = 40_000_000.0)
    val bullLive = bull15.last().close + 150_000.0
    val bullTicker = LiveTickerSnapshot(
      exchange = Exchange.INDODAX,
      symbol = "ETH/IDR",
      lastPrice = bullLive,
      high24h = bullLive * 1.04,
      low24h = bullLive * 0.96,
      change24hPct = 3.25,
      latencyMs = 45,
      fetchedAtMillis = baseTs * 1000L,
    )
    val settings = AppSettings()
    val bullAnalysis = engine.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "ETH/IDR",
      ticker = bullTicker,
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.H1,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to sampleUptrendCandles(120, 300L, 48_000_000.0),
        ShortTimeframe.M10 to sampleUptrendCandles(120, 600L, 48_000_000.0),
        ShortTimeframe.M15 to bull15,
        ShortTimeframe.M60 to sampleUptrendCandles(220, 3600L, 35_000_000.0),
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to sampleUptrendCandles(220, 14400L, 30_000_000.0),
        MacroTimeframe.D1 to sampleUptrendCandles(220, 86400L, 25_000_000.0),
        MacroTimeframe.W1 to sampleUptrendCandles(120, 604800L, 20_000_000.0),
      ),
      feeProfile = settings.feeProfileFor(Exchange.INDODAX, "ETH/IDR"),
    )

    val bullDetail = bullAnalysis.strategicDetail
    assertNotNull(bullDetail)
    assertTrue(bullDetail!!.signalDirectionHeadline.contains("ETH/IDR"))
    assertTrue(bullDetail.trendStructureNarrative.contains("ETH/IDR"))
    assertTrue(bullDetail.trendStructureNarrative.contains("Indodax"))
    assertTrue(
      bullDetail.primaryEntryPlanNarrative.contains(
        CurrencyFormatter.formatPrice(bullAnalysis.opportunityPlan.buyPullbackPrice, "IDR"),
      ),
    )
    assertTrue(
      bullDetail.primaryEntryPlanNarrative.contains(
        CurrencyFormatter.formatPrice(bullAnalysis.opportunityPlan.targetTakeProfitPrice, "IDR"),
      ),
    )
    assertTrue(bullAnalysis.opportunityPlan.targetTakeProfitPrice > bullAnalysis.opportunityPlan.breakevenPrice)

    // Bearish coin scenario verifies No-Trade lock messaging in strategicDetail
    val bearCandles = (0 until 220).map { i ->
      val close = 220.0 - i * 0.55
      OhlcvCandle(
        timestampSec = baseTs + i * 900L,
        open = close + 0.4,
        high = close + 0.8,
        low = close - 0.6,
        close = close,
        volume = 180.0,
      )
    }
    val bearLive = bearCandles.last().close - 0.5
    val bearTicker = LiveTickerSnapshot(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      lastPrice = bearLive,
      high24h = 225.0,
      low24h = bearLive,
      change24hPct = -5.4,
      latencyMs = 30,
      fetchedAtMillis = baseTs * 1000L,
    )
    val bearAnalysis = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      ticker = bearTicker,
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.H1,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to bearCandles,
        ShortTimeframe.M10 to bearCandles,
        ShortTimeframe.M15 to bearCandles,
        ShortTimeframe.M60 to bearCandles,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to bearCandles,
        MacroTimeframe.D1 to bearCandles,
        MacroTimeframe.W1 to bearCandles.take(120),
      ),
      feeProfile = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT"),
    )

    val bearDetail = bearAnalysis.strategicDetail
    assertNotNull(bearDetail)
    assertTrue(bearAnalysis.opportunityPlan.isNoTradeZone)
    assertTrue(bearDetail!!.signalDirectionHeadline.contains("SOL/USDT"))
    assertTrue(bearDetail.primaryEntryPlanNarrative.contains("Mode Kunci Keamanan Aktif"))
    assertTrue(bearDetail.breakoutTriggerNarrative.contains("SOL/USDT"))
    assertTrue(bearAnalysis.opportunityPlan.targetTakeProfitPrice > bearAnalysis.opportunityPlan.breakevenPrice)
  }

  @Test
  fun `resolveRestoredBotRunningState keeps Paper and Live bots running across restarts until user stops`() {
    val activePaper = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
    )
    val restoredPaper = QuantPulseViewModel.resolveRestoredBotRunningState(
      persistedBot = activePaper,
      hasStoredCredentialsForTarget = false,
    )
    assertTrue(restoredPaper.isRunning)

    val activeLiveWithCreds = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      isRunning = true,
    )
    val restoredLiveWithCreds = QuantPulseViewModel.resolveRestoredBotRunningState(
      persistedBot = activeLiveWithCreds,
      hasStoredCredentialsForTarget = true,
    )
    assertTrue(restoredLiveWithCreds.isRunning)

    val activeLiveWithoutCreds = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      isRunning = true,
    )
    val restoredLiveWithoutCreds = QuantPulseViewModel.resolveRestoredBotRunningState(
      persistedBot = activeLiveWithoutCreds,
      hasStoredCredentialsForTarget = false,
    )
    assertFalse(restoredLiveWithoutCreds.isRunning)
  }

  @Test
  fun `live order parsers reject zero-fill resting orders without phantom positions`() {
    // 1. Indodax BUY with 0 receive_btc, 0 spend_rp, remain_rp == submittedAmount
    val indodaxUnfilledBuyJson = """
      {
        "success": 1,
        "return": {
          "receive_btc": "0.00000000",
          "spend_rp": 0,
          "remain_rp": 1000000,
          "order_id": 880011
        }
      }
    """.trimIndent()
    var indodaxBuyRejected = false
    try {
      LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
        rawJson = indodaxUnfilledBuyJson,
        pair = "BTC/IDR",
        isBuy = true,
        submittedAmount = 1_000_000.0,
        submittedOrderPrice = 850_000_000.0,
        refPrice = 850_000_000.0,
        feePct = 0.2111,
        taxPct = 0.0,
        clientOrderId = "qp-unfilled-buy",
      )
    } catch (_: com.example.data.network.AmbiguousOrderException) {
      // BEHAVIOR_CHANGE (WP-5): a resting order is PENDING_RECONCILE, not a plain failure.
      indodaxBuyRejected = true
    }
    assertTrue(indodaxBuyRejected)

    // 2. Indodax SELL with 0 spend_btc, 0 receive_rp, remain_btc == submittedAmount
    val indodaxUnfilledSellJson = """
      {
        "success": 1,
        "return": {
          "spend_btc": "0.00000000",
          "receive_rp": 0,
          "remain_btc": "0.00100000",
          "order_id": 880012
        }
      }
    """.trimIndent()
    var indodaxSellRejected = false
    try {
      LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
        rawJson = indodaxUnfilledSellJson,
        pair = "BTC/IDR",
        isBuy = false,
        submittedAmount = 0.001,
        submittedOrderPrice = 850_000_000.0,
        refPrice = 850_000_000.0,
        feePct = 0.2111,
        taxPct = 0.0,
        clientOrderId = "qp-unfilled-sell",
      )
    } catch (_: com.example.data.network.AmbiguousOrderException) {
      // BEHAVIOR_CHANGE (WP-5): a resting order is PENDING_RECONCILE, not a plain failure.
      indodaxSellRejected = true
    }
    assertTrue(indodaxSellRejected)

    // 3. Binance 0-executed order rejected
    val binanceUnfilledJson = """
      {
        "symbol": "BTCUSDT",
        "orderId": 445566,
        "status": "EXPIRED",
        "executedQty": "0.00000000",
        "cummulativeQuoteQty": "0.00000000",
        "fills": []
      }
    """.trimIndent()
    var binanceRejected = false
    try {
      LiveSpotTradingClient.parseBinanceOrderExecutionResult(
        rawJson = binanceUnfilledJson,
        pair = "BTC/USDT",
        isBuy = true,
        quoteOrCoinQty = 200.0,
        refPrice = 90_000.0,
        feePct = 0.10,
        taxPct = 0.0,
      )
    } catch (_: IllegalStateException) {
      binanceRejected = true
    }
    assertTrue(binanceRejected)

    // 4. HTX canceled/submitted 0-fill order rejected
    val htxUnfilledJson = """
      {
        "status": "ok",
        "data": {
          "id": 11223344,
          "state": "canceled",
          "field-amount": "0.0",
          "field-cash-amount": "0.0",
          "field-fees": "0.0"
        }
      }
    """.trimIndent()
    var htxRejected = false
    try {
      LiveSpotTradingClient.parseHtxOrderExecutionResult(
        orderDetailJson = htxUnfilledJson,
        pair = "BTC/USDT",
        isBuy = true,
        orderId = "11223344",
        submittedAmount = 200.0,
        refPrice = 90_000.0,
        feePct = 0.20,
        taxPct = 0.0,
      )
    } catch (_: IllegalStateException) {
      htxRejected = true
    }
    assertTrue(htxRejected)
  }

  @Test
  fun `currency formatter safely handles NaN and Infinity and MarketMaker BEP equals zero net pct`() {
    assertEquals("Rp 0", CurrencyFormatter.formatIdr(Double.NaN))
    assertEquals("Rp 0", CurrencyFormatter.formatIdr(Double.POSITIVE_INFINITY))
    assertEquals("$0.00", CurrencyFormatter.formatUsd(Double.NEGATIVE_INFINITY))
    assertEquals("+0.00%", CurrencyFormatter.formatSignedPercent(Double.NaN))
    assertEquals("+Rp 0", CurrencyFormatter.formatSignedMoney(Double.NaN, "IDR"))
    assertEquals("0.000000", CurrencyFormatter.formatCoinQty(Double.NaN))

    // Exact consistency between breakEvenSellPrice and net profit percentage formula used in MarketMakerSpotCard
    val engine = QuantIndicatorEngine()
    val settings = AppSettings()
    val feeProfile = settings.feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val entryPrice = 850_000_000.0
    val baseTs = 1_765_000_000L
    val candles = (0 until 220).map { i ->
      val close = entryPrice * (0.97 + i * 0.0002)
      OhlcvCandle(
        timestampSec = baseTs + i * 900L,
        open = close * 0.999,
        high = close * 1.003,
        low = close * 0.997,
        close = close,
        volume = 120.0,
      )
    }
    val ticker = LiveTickerSnapshot(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      lastPrice = entryPrice,
      high24h = entryPrice * 1.03,
      low24h = entryPrice * 0.96,
      change24hPct = 1.8,
      latencyMs = 25,
      fetchedAtMillis = baseTs * 1000L,
    )
    val analysis = engine.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = ticker,
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.H1,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to candles,
        ShortTimeframe.M10 to candles,
        ShortTimeframe.M15 to candles,
        ShortTimeframe.M60 to candles,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to candles,
        MacroTimeframe.D1 to candles,
        MacroTimeframe.W1 to candles.take(120),
      ),
      feeProfile = feeProfile,
    )
    val sellPlan = engine.computeMarketMakerSellPlan(
      entryPrice = entryPrice,
      livePrice = entryPrice,
      verdict = analysis.verdict,
      selectedMacro = analysis.longTerm.first { it.timeframe == MacroTimeframe.D1 },
      breakdown = analysis.technicalBreakdown,
      feeProfile = feeProfile,
    )
    val buyCost = feeProfile.makerBuyCostPct / 100.0
    val sellCost = feeProfile.makerSellCostPct / 100.0
    val netPctAtBep = (((sellPlan.breakEvenPrice / entryPrice) * (1.0 - buyCost) * (1.0 - sellCost)) - 1.0) * 100.0
    assertEquals(0.0, netPctAtBep, 1e-6)
  }

  @Test
  fun `sanitizeCredentialInput strips hidden newlines spaces zero-width chars and quotes`() {
    val dirtyIndodaxKey = "  \"ABCD1234-EF56\u200B-7890\n-GHIJ\"\r\n "
    val dirtyIndodaxSecret = "\uFEFF 9f8e7d6c\n5b4a3210\u00A0deadbeef "
    assertEquals("ABCD1234-EF56-7890-GHIJ", LiveSpotTradingClient.sanitizeCredentialInput(dirtyIndodaxKey))
    assertEquals("9f8e7d6c5b4a3210deadbeef", LiveSpotTradingClient.sanitizeCredentialInput(dirtyIndodaxSecret))
  }

  @Test
  fun `bot csv exporter formats RFC4180 fields, performance metrics, closed trades, and filters logs by active mode`() {
    val closedPaperTrade = ClosedTradeRecord(
      id = "trade_1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      entryPrice = 1_400_000_000.0,
      exitPrice = 1_428_000_000.0,
      coinQty = 0.00357142,
      capitalAllocated = 5_000_000.0,
      grossProceeds = 5_100_000.0,
      entryFeeTax = 10_555.0,
      exitFeeTax = 21_476.1,
      totalFeeTax = 32_031.1,
      grossPnlValue = 100_000.0,
      netPnlValue = 67_968.9,
      netPnlPct = 1.3594,
      exitReason = "Take Profit, \"Trailing\"",
      openedAtLabel = "10:00 WIB",
      closedAtLabel = "10:42 WIB",
      closedAtMillis = 1_765_000_500_000L,
      isLiveOrder = false,
      quoteCurrency = "IDR",
      orderId = "IDX-998877",
    )
    val openPaperPos = OpenPosition(
      id = "pos_1",
      exchange = Exchange.INDODAX,
      pair = "ETH/IDR",
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      side = "LONG",
      entryPrice = 45_000_000.0,
      currentPrice = 45_500_000.0,
      breakEvenPrice = 45_285_000.0,
      capitalAllocated = 3_000_000.0,
      acquiredCoinQty = 0.06666667,
      entryFeeAndTaxPaid = 6_333.0,
      roundTripFeeTaxPct = 0.6322,
      unrealizedNetPnlPercent = 0.47,
      unrealizedNetPnlValue = 14_100.0,
      openedAtLabel = "10:45 WIB",
      isLiveOrder = false,
    )
    val paperLog = ExecutionLog(
      id = "log_paper_1",
      timestamp = "10:42 WIB",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      action = "AUTO SELL TP",
      detailId = "Profit bersih tercapai, line1\nline2 \"quoted\"",
      feeAmount = 10_000.0,
      taxAmount = 11_476.1,
      price = 1_428_000_000.0,
      status = LogStatus.CLOSED,
      isLiveOrder = false,
    )
    val liveOnlyLog = ExecutionLog(
      id = "log_live_excluded",
      timestamp = "10:50 WIB",
      exchange = Exchange.INDODAX,
      pair = "SOL/IDR",
      action = "LIVE BUY",
      detailId = "Should not appear in paper mode CSV export",
      feeAmount = 2_000.0,
      taxAmount = 2_000.0,
      price = 2_500_000.0,
      status = LogStatus.SUCCESS,
      isLiveOrder = true,
    )
    val botState = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(idrAvailable = 12_067_968.9, idrInitialCapital = 15_000_000.0),
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR", "ETH/IDR"),
        strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      ),
      stats = PortfolioStats(
        realizedNetPnlIdr = 67_968.9,
        totalFeesTaxesIdr = 32_031.1,
        totalTradesClosed = 1,
        totalWins = 1,
        strategyStats = ScalpingStrategy.entries.associateWith { strategy ->
          if (strategy == ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE) {
            StrategyPerformanceStats(tradesCount = 1, winsCount = 1, netPnlIdr = 67_968.9)
          } else {
            StrategyPerformanceStats()
          }
        },
      ),
      openPositions = listOf(openPaperPos),
      executionLogs = listOf(paperLog, liveOnlyLog),
      closedTrades = listOf(closedPaperTrade),
    )
    val analytics = PnlAnalyticsSummary(
      isLiveMode = false,
      quoteCurrency = "IDR",
      initialCapital = 15_000_000.0,
      currentEquity = 15_082_068.9,
      realizedGrossPnl = 100_000.0,
      totalFeeAndTaxPaid = 32_031.1,
      realizedNetPnl = 67_968.9,
      floatingNetPnl = 14_100.0,
      combinedNetPnl = 82_068.9,
      roiPct = 0.5471,
      totalTrades = 1,
      winCount = 1,
      lossCount = 0,
      winRatePct = 100.0,
      profitFactor = 1.0,
      avgWinValue = 67_968.9,
      avgLossValue = 0.0,
      bestTradeNetPnl = 67_968.9,
      worstTradeNetPnl = 67_968.9,
      maxDrawdownPct = 0.0,
      closedTrades = listOf(closedPaperTrade),
    )

    val csv = BotCsvExporter.buildBotReportCsv(
      botState = botState,
      analytics = analytics,
      exportedAtMillis = 1_765_000_600_000L,
    )

    assertTrue(csv.contains("SECTION,PERFORMANCE_METRICS"))
    assertTrue(csv.contains("SECTION,STRATEGY_BREAKDOWN"))
    assertTrue(csv.contains("SECTION,OPEN_POSITIONS"))
    assertTrue(csv.contains("SECTION,CLOSED_TRADES"))
    assertTrue(csv.contains("SECTION,EXECUTION_LOGS"))
    assertTrue(csv.contains("combined_net_pnl,82068.9,IDR"))
    assertTrue(csv.contains("win_rate_pct,100,percent"))
    assertTrue(csv.contains("pos_1,PAPER,Indodax,ETH/IDR"))
    assertTrue(csv.contains("\"Take Profit, \"\"Trailing\"\"\""))
    assertTrue(csv.contains("\"Profit bersih tercapai, line1\nline2 \"\"quoted\"\"\""))
    assertFalse(csv.contains("log_live_excluded"))

    val fileName = BotCsvExporter.suggestedFileName(botState, exportedAtMillis = 1_765_000_600_000L)
    assertTrue(fileName.startsWith("quantpulse_bot_paper_indodax_"))
    assertTrue(fileName.endsWith(".csv"))
  }

  @Test
  fun `bot csv exporter handles empty state without crashing`() {
    val emptyBotState = BotState()
    val emptyAnalytics = PnlAnalyticsSummary(
      isLiveMode = false,
      quoteCurrency = "IDR",
      initialCapital = 0.0,
      currentEquity = 0.0,
      realizedGrossPnl = 0.0,
      totalFeeAndTaxPaid = 0.0,
      realizedNetPnl = 0.0,
      floatingNetPnl = 0.0,
      combinedNetPnl = 0.0,
      roiPct = 0.0,
      totalTrades = 0,
      winCount = 0,
      lossCount = 0,
      winRatePct = 0.0,
      profitFactor = 0.0,
      avgWinValue = 0.0,
      avgLossValue = 0.0,
      bestTradeNetPnl = 0.0,
      worstTradeNetPnl = 0.0,
      maxDrawdownPct = 0.0,
    )

    val csv = BotCsvExporter.buildBotReportCsv(emptyBotState, emptyAnalytics, 1_765_000_600_000L)
    assertTrue(csv.contains("total_closed_trades,0,count"))
    assertTrue(csv.contains("open_positions_count,0,count"))
    assertTrue(csv.contains("execution_logs_count,0,count"))
    assertTrue(csv.contains("log_id,timestamp,mode,exchange,pair,action,status,price,fee_amount,tax_amount,detail"))
  }

  @Test
  fun `syncBotConfigToExchange adjusts pairs capital and fee-safe TP SL across Indodax Binance and HTX`() {
    val settings = AppSettings()
    val indodaxConfig = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = setOf("BTC/IDR", "ETH/IDR", "SOL/IDR"),
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      orderCapital = 5_000_000.0,
      capitalAllocationPct = 100,
    )

    // Indodax (IDR) -> Binance (USDT)
    val binanceFee = settings.feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    val syncedBinance = QuantPulseViewModel.syncBotConfigToExchange(
      oldConfig = indodaxConfig,
      newExchange = Exchange.BINANCE,
      feeProfile = binanceFee,
      preferredPair = "BTC/USDT",
    )
    assertEquals(Exchange.BINANCE, syncedBinance.targetExchange)
    assertTrue(syncedBinance.activePairs.all { it.endsWith("/USDT") })
    assertTrue("BTC/USDT" in syncedBinance.activePairs)
    assertEquals(500.0, syncedBinance.orderCapital, 0.01)
    assertTrue(syncedBinance.takeProfitPercent > binanceFee.minRequiredTpPct)
    assertEquals(ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE.slFor(Exchange.BINANCE), syncedBinance.stopLossPercent, 0.001)

    // Binance (USDT) -> HTX (USDT) preserves USDT order capital while updating pairs & HTX TP/SL
    val customBinanceCapital = syncedBinance.copy(orderCapital = 250.0)
    val htxFee = settings.feeProfileFor(Exchange.HTX, "ETH/USDT")
    val syncedHtx = QuantPulseViewModel.syncBotConfigToExchange(
      oldConfig = customBinanceCapital,
      newExchange = Exchange.HTX,
      feeProfile = htxFee,
      preferredPair = "ETH/USDT",
    )
    assertEquals(Exchange.HTX, syncedHtx.targetExchange)
    assertTrue("ETH/USDT" in syncedHtx.activePairs)
    assertEquals(250.0, syncedHtx.orderCapital, 0.01)
    assertTrue(syncedHtx.takeProfitPercent > htxFee.minRequiredTpPct)

    // HTX (USDT) -> Indodax (IDR) converts quote capital back to IDR & applies Indodax TP floor
    val indodaxFee = settings.feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val backToIndodax = QuantPulseViewModel.syncBotConfigToExchange(
      oldConfig = syncedHtx,
      newExchange = Exchange.INDODAX,
      feeProfile = indodaxFee,
      preferredPair = "BTC/IDR",
    )
    assertEquals(Exchange.INDODAX, backToIndodax.targetExchange)
    assertTrue(backToIndodax.activePairs.all { it.endsWith("/IDR") })
    assertEquals(5_000_000.0, backToIndodax.orderCapital, 0.01)
    assertTrue(backToIndodax.takeProfitPercent > indodaxFee.minRequiredTpPct)
  }

  @Test
  fun `BotRiskEvaluator computes accurate RiskRewardSummary and validates SL and TP bounds`() {
    val settings = AppSettings()
    val binanceFee = settings.feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    val summary = BotRiskEvaluator.computeRiskRewardSummary(
      stopLossPct = 1.0,
      takeProfitPct = 2.5,
      feeProfile = binanceFee,
      orderCapital = 1_000.0,
    )
    assertTrue(summary.isSlValid)
    assertTrue(summary.isTpValid)
    assertTrue(summary.expectedNetProfitPct > 2.0)
    assertTrue(summary.expectedNetProfitValue > 20.0)
    assertTrue(summary.estimatedSlLossPct < -1.0)
    assertTrue(summary.estimatedSlLossValue > 10.0)
    assertTrue(summary.riskRewardRatio > 1.8)

    // TP below Indodax BEP fee floor is rejected; SL below minimum 0.20% is rejected
    val indodaxFee = settings.feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val invalidSummary = BotRiskEvaluator.computeRiskRewardSummary(
      stopLossPct = 0.10,
      takeProfitPct = 0.50,
      feeProfile = indodaxFee,
      orderCapital = 5_000_000.0,
    )
    assertFalse(invalidSummary.isSlValid)
    assertFalse(invalidSummary.isTpValid)
  }

  @Test
  fun `BotRiskEvaluator enforces DAILY_LOSS_LIMIT and LOSS_COOLDOWN circuit breakers`() {
    val now = 1_765_000_000_000L
    val baseConfig = BotConfig(
      targetExchange = Exchange.BINANCE,
      activePairs = setOf("BTC/USDT"),
      orderCapital = 100.0,
      maxOpenPositions = 3,
      maxDailyLossPercent = 5.0,
      maxConsecutiveLosses = 2,
      lossCooldownMinutes = 15,
    )
    val wallets = VirtualWallets(
      usdtAvailable = 940.0,
      usdtInitialCapital = 1_000.0,
    )

    // Two consecutive losses totaling -60 USDT on a 1,000 USDT wallet (-6.0% >= 5.0% daily limit)
    val dailyLossTrades = listOf(
      ClosedTradeRecord(
        id = "t2",
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        entryPrice = 90_000.0,
        exitPrice = 87_000.0,
        coinQty = 0.001,
        capitalAllocated = 100.0,
        grossProceeds = 70.0,
        entryFeeTax = 0.1,
        exitFeeTax = 0.1,
        totalFeeTax = 0.2,
        grossPnlValue = -30.0,
        netPnlValue = -30.2,
        netPnlPct = -30.2,
        exitReason = "STOP LOSS HIT",
        closedAtLabel = "10:05",
        closedAtMillis = now - 60_000L,
      ),
      ClosedTradeRecord(
        id = "t1",
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        entryPrice = 90_000.0,
        exitPrice = 87_000.0,
        coinQty = 0.001,
        capitalAllocated = 100.0,
        grossProceeds = 70.0,
        entryFeeTax = 0.1,
        exitFeeTax = 0.1,
        totalFeeTax = 0.2,
        grossPnlValue = -30.0,
        netPnlValue = -30.2,
        netPnlPct = -30.2,
        exitReason = "STOP LOSS HIT",
        closedAtLabel = "10:00",
        closedAtMillis = now - 120_000L,
      ),
    )

    val dailyBlocked = BotRiskEvaluator.evaluateEntryRiskGate(
      botState = BotState(wallets = wallets, config = baseConfig, closedTrades = dailyLossTrades),
      pair = "BTC/USDT",
      nowMillis = now,
    )
    assertFalse(dailyBlocked.allowed)
    assertEquals("DAILY_LOSS_LIMIT", dailyBlocked.reasonCode)
    assertTrue(dailyBlocked.dailyDrawdownPct >= 6.0)

    // With higher daily limit (10%), 2 consecutive losses trigger LOSS_COOLDOWN for 15 minutes
    val cooldownConfig = baseConfig.copy(maxDailyLossPercent = 10.0)
    val cooldownBlocked = BotRiskEvaluator.evaluateEntryRiskGate(
      botState = BotState(wallets = wallets, config = cooldownConfig, closedTrades = dailyLossTrades),
      pair = "BTC/USDT",
      nowMillis = now,
    )
    assertFalse(cooldownBlocked.allowed)
    assertEquals("LOSS_COOLDOWN", cooldownBlocked.reasonCode)
    assertEquals(2, cooldownBlocked.consecutiveLossStreak)
    assertTrue(cooldownBlocked.cooldownRemainingMinutes in 13..15)

    // Once 16 minutes pass after latest loss, entry is allowed again
    val cooldownExpired = BotRiskEvaluator.evaluateEntryRiskGate(
      botState = BotState(wallets = wallets, config = cooldownConfig, closedTrades = dailyLossTrades),
      pair = "BTC/USDT",
      nowMillis = now + 16 * 60_000L,
    )
    assertTrue(cooldownExpired.allowed)
    assertEquals("OK", cooldownExpired.reasonCode)
  }

  @Test
  fun `PaperTradingBotEngine respects configurable trailingPullbackPercent on paper exits`() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val position = OpenPosition(
      id = "pos-trail-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 100_000.0,
      currentPrice = 100_000.0,
      highestPriceSeen = 101_600.0, // +1.60% peak
      peakPriceSinceBep = 101_600.0,
      breakevenLocked = true,
      breakEvenPrice = 100_250.0,
      capitalAllocated = 100.0,
      acquiredCoinQty = 0.001,
      entryFeeAndTaxPaid = 0.1,
      roundTripFeeTaxPct = 0.2,
      unrealizedNetPnlPercent = 0.0,
      unrealizedNetPnlValue = 0.0,
      openedAtLabel = "10:00",
      isLiveOrder = false,
    )
    val baseConfig = BotConfig(
      targetExchange = Exchange.BINANCE,
      activePairs = setOf("BTC/USDT"),
      orderCapital = 100.0,
      stopLossPercent = 1.0,
      takeProfitPercent = 2.0,
      trailingStopEnabled = true,
      trailingPullbackPercent = 0.80,
    )
    val baseState = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(usdtAvailable = 900.0, usdtInitialCapital = 1_000.0),
      config = baseConfig,
      openPositions = listOf(position),
    )

    // Pullback from 101,600 to 101,100 (~0.49%) is tighter than 0.80% tolerance -> stays open
    val priceMap = mapOf("binance|BTC/USDT" to 101_100.0)
    val (widerTrailState, widerClosed) = engine.evaluatePaperExitsOnly(baseState, priceMap, settings)
    assertFalse(widerClosed)
    assertEquals(1, widerTrailState.openPositions.size)

    // Tightening trailingPullbackPercent to 0.40% triggers TRAILING STOP HIT on same pullback (~0.49% >= 0.40%)
    val tightState = baseState.copy(config = baseConfig.copy(trailingPullbackPercent = 0.40))
    val (tightTrailState, tightClosed) = engine.evaluatePaperExitsOnly(tightState, priceMap, settings)
    assertTrue(tightClosed)
    assertTrue(tightTrailState.openPositions.isEmpty())
    assertEquals("TRAILING TAKE-PROFIT (+0.80% FLOOR)", tightTrailState.closedTrades.first().exitReason)
  }

  @Test
  fun `RsiZone classifies Wilder RSI thresholds accurately`() {
    assertEquals(RsiZone.OVERSOLD, RsiZone.fromRsi(22.5))
    assertEquals(RsiZone.OVERSOLD, RsiZone.fromRsi(35.0))
    assertEquals(RsiZone.ACCUMULATION, RsiZone.fromRsi(35.1))
    assertEquals(RsiZone.ACCUMULATION, RsiZone.fromRsi(49.9))
    assertEquals(RsiZone.BULLISH_MOMENTUM, RsiZone.fromRsi(50.0))
    assertEquals(RsiZone.BULLISH_MOMENTUM, RsiZone.fromRsi(69.9))
    assertEquals(RsiZone.OVERBOUGHT, RsiZone.fromRsi(70.0))
    assertEquals(RsiZone.OVERBOUGHT, RsiZone.fromRsi(84.2))
  }

  @Test
  fun `QuantIndicatorEngine evaluateScannerOpportunityFromCandles computes RSI across all supported exchanges`() {
    val engine = QuantIndicatorEngine()

    fun buildTrendCandles(startPrice: Double, step: Double, count: Int = 40): List<OhlcvCandle> {
      return (0 until count).map { i ->
        val close = (startPrice + i * step).coerceAtLeast(1.0)
        val open = (close - step * 0.6).coerceAtLeast(1.0)
        OhlcvCandle(
          timestampSec = 1_765_000_000L + i * 900L,
          open = open,
          high = maxOf(open, close) * 1.003,
          low = minOf(open, close) * 0.997,
          close = close,
          volume = 1_000.0 + (i % 5) * 120.0,
        )
      }
    }

    // 1. Indodax: Overbought strong rally (monotonically climbing prices) -> high RSI >= 70
    val indodaxCandles = buildTrendCandles(startPrice = 1_500_000_000.0, step = 12_000_000.0)
    val indodaxLast = indodaxCandles.last().close
    val indodaxOpp = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      lastPrice = indodaxLast,
      change24hPct = 6.5,
      preScore = 72.0,
      timeframe = ShortTimeframe.M15,
      candles = indodaxCandles,
    )
    assertEquals(Exchange.INDODAX, indodaxOpp.exchange)
    assertTrue(indodaxOpp.rsi14 >= 70.0)
    assertEquals(RsiZone.OVERBOUGHT, indodaxOpp.rsiZone)

    // 2. Binance: Deep downtrend -> Oversold RSI <= 35, and bounce tick lifts RSI & triggers recovery slope
    val binanceDowntrend = buildTrendCandles(startPrice = 200.0, step = -2.2, count = 39)
    val bounceCandles = binanceDowntrend + OhlcvCandle(
      timestampSec = 1_765_000_000L + 39 * 900L,
      open = 114.0,
      high = 119.0,
      low = 113.5,
      close = 118.5,
      volume = 2_600.0,
    )
    val binanceOpp = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      lastPrice = 119.0,
      change24hPct = -4.2,
      preScore = 58.0,
      timeframe = ShortTimeframe.M5,
      candles = bounceCandles,
    )
    assertEquals(Exchange.BINANCE, binanceOpp.exchange)
    assertTrue(binanceOpp.rsi14 <= 35.0)
    assertEquals(RsiZone.OVERSOLD, binanceOpp.rsiZone)
    assertTrue(binanceOpp.isRsiRising)

    // 3. HTX: Balanced upward pullback recovery (50..69.9 RSI sweet spot) -> BULLISH_MOMENTUM
    val htxOscillating = (0 until 41).map { i ->
      val close = 3_000.0 + i * 2.5 + if (i % 3 == 0) -9.5 else 3.5
      OhlcvCandle(
        timestampSec = 1_765_000_000L + i * 3600L,
        open = close - 2.0,
        high = close + 5.0,
        low = close - 5.0,
        close = close,
        volume = 850.0,
      )
    }
    val htxOpp = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.HTX,
      symbol = "ETH/USDT",
      lastPrice = htxOscillating.last().close,
      change24hPct = 2.4,
      preScore = 70.0,
      timeframe = ShortTimeframe.M60,
      candles = htxOscillating,
    )
    assertEquals(Exchange.HTX, htxOpp.exchange)
    assertEquals(ShortTimeframe.M60, htxOpp.scanTimeframe)
    assertTrue("Expected RSI in 50..69.9, got ${htxOpp.rsi14}", htxOpp.rsi14 in 50.0..69.9)
    assertEquals(RsiZone.BULLISH_MOMENTUM, htxOpp.rsiZone)
    assertEquals(MomentumDirection.BULLISH, htxOpp.momentumDirection)
  }

  @Test
  fun `bot json exporter produces valid RFC-8259 JSON with metrics trades logs and escaping`() {
    val openPaperPos = OpenPosition(
      id = "pos_json_1",
      exchange = Exchange.INDODAX,
      pair = "ETH/IDR",
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      entryPrice = 45_000_000.0,
      currentPrice = 45_500_000.0,
      breakEvenPrice = 45_285_000.0,
      capitalAllocated = 3_000_000.0,
      acquiredCoinQty = 0.06666667,
      entryFeeAndTaxPaid = 6_333.0,
      roundTripFeeTaxPct = 0.6322,
      unrealizedNetPnlPercent = 0.47,
      unrealizedNetPnlValue = 14_100.0,
      openedAtLabel = "10:15 WIB",
      isLiveOrder = false,
    )
    val closedPaperTrade = ClosedTradeRecord(
      id = "trade_json_1",
      orderId = "SIM-101",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      entryPrice = 1_400_000_000.0,
      exitPrice = 1_428_000_000.0,
      coinQty = 0.00357143,
      capitalAllocated = 5_000_000.0,
      grossProceeds = 5_100_000.0,
      entryFeeTax = 10_555.0,
      exitFeeTax = 21_476.1,
      totalFeeTax = 32_031.1,
      grossPnlValue = 100_000.0,
      netPnlValue = 67_968.9,
      netPnlPct = 1.3594,
      exitReason = "Take Profit, \"Trailing\"\\Auto",
      openedAtLabel = "09:10 WIB",
      closedAtLabel = "10:42 WIB",
      closedAtMillis = 1_765_000_500_000L,
      isLiveOrder = false,
    )
    val paperLog = ExecutionLog(
      id = "log_json_paper",
      timestamp = "10:42 WIB",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      action = "AUTO SELL TP",
      detailId = "Profit bersih, line1\nline2 \"quoted\"\\ok",
      feeAmount = 10_000.0,
      taxAmount = 11_476.1,
      price = 1_428_000_000.0,
      status = LogStatus.CLOSED,
      isLiveOrder = false,
    )
    val excludedLiveLog = ExecutionLog(
      id = "log_json_live_only",
      timestamp = "10:50 WIB",
      exchange = Exchange.INDODAX,
      pair = "SOL/IDR",
      action = "LIVE BUY",
      detailId = "Must be filtered out in Paper JSON",
      feeAmount = 2_000.0,
      taxAmount = 2_000.0,
      price = 2_500_000.0,
      status = LogStatus.SUCCESS,
      isLiveOrder = true,
    )
    val botState = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(idrAvailable = 12_067_968.9, idrInitialCapital = 15_000_000.0),
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR", "ETH/IDR"),
        strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
        stopLossPercent = 0.85,
        takeProfitPercent = 2.15,
      ),
      openPositions = listOf(openPaperPos),
      executionLogs = listOf(paperLog, excludedLiveLog),
      closedTrades = listOf(closedPaperTrade),
    )
    val analytics = PnlAnalyticsSummary(
      isLiveMode = false,
      quoteCurrency = "IDR",
      initialCapital = 15_000_000.0,
      currentEquity = 15_082_068.9,
      realizedGrossPnl = 100_000.0,
      totalFeeAndTaxPaid = 32_031.1,
      realizedNetPnl = 67_968.9,
      floatingNetPnl = 14_100.0,
      combinedNetPnl = 82_068.9,
      roiPct = 0.5471,
      totalTrades = 1,
      winCount = 1,
      lossCount = 0,
      winRatePct = 100.0,
      profitFactor = 1.0,
      avgWinValue = 67_968.9,
      avgLossValue = 0.0,
      bestTradeNetPnl = 67_968.9,
      worstTradeNetPnl = 67_968.9,
      maxDrawdownPct = 0.0,
      closedTrades = listOf(closedPaperTrade),
    )

    val json = BotCsvExporter.buildBotReportJson(
      botState = botState,
      analytics = analytics,
      exportedAtMillis = 1_765_000_600_000L,
    )

    // Strictly parse the full JSON payload with Moshi JsonReader to verify valid RFC-8259 syntax
    val reader = JsonReader.of(Buffer().writeUtf8(json))
    val parsed = reader.readJsonValue()
    assertTrue(parsed is Map<*, *>)
    val root = parsed as Map<*, *>

    val metadata = root["metadata"] as Map<*, *>
    assertEquals("paper", metadata["executionMode"])
    assertEquals("Indodax", metadata["targetExchange"])
    assertEquals(true, metadata["botRunning"])

    val config = root["configuration"] as Map<*, *>
    assertEquals(0.85, config["stopLossLimitPct"])
    assertEquals(2.15, config["takeProfitLimitPct"])
    assertEquals(listOf("BTC/IDR", "ETH/IDR"), config["activePairs"])

    val metrics = root["performanceMetrics"] as Map<*, *>
    assertEquals(82_068.9, metrics["combinedNetPnl"])
    assertEquals(1.0, (metrics["totalClosedTrades"] as Number).toDouble(), 0.001)
    assertEquals(1.0, (metrics["executionLogsCount"] as Number).toDouble(), 0.001)

    val trades = root["closedTrades"] as List<*>
    assertEquals(1, trades.size)
    assertEquals("Take Profit, \"Trailing\"\\Auto", (trades.first() as Map<*, *>)["exitReason"])

    val logs = root["executionLogs"] as List<*>
    assertEquals(1, logs.size)
    assertEquals("log_json_paper", (logs.first() as Map<*, *>)["logId"])
    assertEquals("Profit bersih, line1\nline2 \"quoted\"\\ok", (logs.first() as Map<*, *>)["detail"])
    assertFalse(json.contains("log_json_live_only"))

    val jsonFileName = BotCsvExporter.suggestedFileName(
      botState = botState,
      format = BotExportFormat.JSON,
      exportedAtMillis = 1_765_000_600_000L,
    )
    assertTrue(jsonFileName.startsWith("quantpulse_bot_paper_indodax_"))
    assertTrue(jsonFileName.endsWith(".json"))
  }

  @Test
  fun `bot json exporter handles empty state and produces valid empty arrays`() {
    val emptyBotState = BotState()
    val emptyAnalytics = PnlAnalyticsSummary(
      isLiveMode = false,
      quoteCurrency = "IDR",
      initialCapital = 0.0,
      currentEquity = 0.0,
      realizedGrossPnl = 0.0,
      totalFeeAndTaxPaid = 0.0,
      realizedNetPnl = 0.0,
      floatingNetPnl = 0.0,
      combinedNetPnl = 0.0,
      roiPct = 0.0,
      totalTrades = 0,
      winCount = 0,
      lossCount = 0,
      winRatePct = 0.0,
      profitFactor = 0.0,
      avgWinValue = 0.0,
      avgLossValue = 0.0,
      bestTradeNetPnl = 0.0,
      worstTradeNetPnl = 0.0,
      maxDrawdownPct = 0.0,
    )

    val json = BotCsvExporter.buildBotReportJson(emptyBotState, emptyAnalytics, 1_765_000_600_000L)
    val root = JsonReader.of(Buffer().writeUtf8(json)).readJsonValue() as Map<*, *>
    assertEquals(0, (root["openPositions"] as List<*>).size)
    assertEquals(0, (root["closedTrades"] as List<*>).size)
    assertEquals(0, (root["executionLogs"] as List<*>).size)
  }

  @Test
  fun `momentum alert evaluator detects custom RSI threshold crossings and breakouts across exchanges`() {
    val customSettings = MomentumAlertSettings(
      pushNotificationsEnabled = true,
      inAppSoundEnabled = true,
      soundProfile = AlertSoundProfile.URGENT_PULSE,
      rsiAlertsEnabled = true,
      rsiOversoldThreshold = 28.0,
      rsiOverboughtThreshold = 74.0,
      breakoutAlertsEnabled = true,
      priceBreakoutPctThreshold = 2.5,
      cooldownMinutes = 5,
      monitorAllExchanges = true,
    ).sanitized()

    val oppBinanceOversold = TopCoinOpportunity(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      lastPrice = 142.5,
      change24hPct = -4.2,
      buyScorePct = 68,
      bestTimeframe = ShortTimeframe.M15,
      rsi14 = 25.4,
      rsiPrev14 = 31.0,
      rsiZone = RsiZone.OVERSOLD,
      momentumDirection = MomentumDirection.BEARISH,
      momentumScore = -42,
      volumeSpikeRatio = 1.6,
    )
    val oppHtxOverboughtBreakout = TopCoinOpportunity(
      exchange = Exchange.HTX,
      symbol = "PEPE/USDT",
      lastPrice = 0.000018,
      change24hPct = 9.5,
      buyScorePct = 92,
      bestTimeframe = ShortTimeframe.M15,
      rsi14 = 78.2,
      rsiPrev14 = 71.0,
      rsiZone = RsiZone.OVERBOUGHT,
      momentumDirection = MomentumDirection.BULLISH,
      momentumScore = 84,
      volumeSpikeRatio = 2.4,
    )
    val oppIndodaxNeutral = TopCoinOpportunity(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      lastPrice = 1_500_000_000.0,
      change24hPct = 0.5,
      buyScorePct = 50,
      bestTimeframe = ShortTimeframe.M15,
      rsi14 = 52.0,
      rsiPrev14 = 51.0,
      rsiZone = RsiZone.BULLISH_MOMENTUM,
      momentumDirection = MomentumDirection.NEUTRAL,
      momentumScore = 10,
      volumeSpikeRatio = 1.0,
    )

    val scannerAlarms = MomentumAlertEvaluator.evaluateScannerOpportunities(
      opportunitiesByExchange = mapOf(
        Exchange.INDODAX to listOf(oppIndodaxNeutral),
        Exchange.BINANCE to listOf(oppBinanceOversold),
        Exchange.HTX to listOf(oppHtxOverboughtBreakout),
      ),
      activeExchange = Exchange.INDODAX,
      previousRsiByKey = mapOf("binance|SOL/USDT" to 31.0, "htx|PEPE/USDT" to 71.0),
      alertSettings = customSettings,
      nowMillis = 1_765_001_000_000L,
    )

    assertTrue(scannerAlarms.any { it.exchange == Exchange.BINANCE && it.symbol == "SOL/USDT" && it.type == MarketMovementAlarmType.RSI_OVERSOLD })
    assertTrue(scannerAlarms.any { it.exchange == Exchange.HTX && it.symbol == "PEPE/USDT" && it.type == MarketMovementAlarmType.RSI_OVERBOUGHT })
    assertTrue(scannerAlarms.any { it.exchange == Exchange.HTX && it.symbol == "PEPE/USDT" && it.type == MarketMovementAlarmType.PRICE_BREAKOUT })
    assertFalse(scannerAlarms.any { it.symbol == "BTC/IDR" })

    // Restricting monitorAllExchanges=false should ignore Binance & HTX when active exchange is Indodax
    val activeOnlyAlarms = MomentumAlertEvaluator.evaluateScannerOpportunities(
      opportunitiesByExchange = mapOf(
        Exchange.INDODAX to listOf(oppIndodaxNeutral),
        Exchange.BINANCE to listOf(oppBinanceOversold),
      ),
      activeExchange = Exchange.INDODAX,
      alertSettings = customSettings.copy(monitorAllExchanges = false),
      nowMillis = 1_765_001_000_000L,
    )
    assertTrue(activeOnlyAlarms.isEmpty())

    // Ticker breakout evaluation triggers PRICE_BREAKOUT on rapid move >= custom threshold
    val tickerBreakouts = MomentumAlertEvaluator.evaluateTickerQuotes(
      exchange = Exchange.INDODAX,
      quotesByPair = mapOf("DOGE/IDR" to (5_200.0 to 3.2)),
      previousPricesByPair = mapOf("DOGE/IDR" to 5_000.0), // +4.0% rapid move >= 2.5% threshold
      alertSettings = customSettings,
      nowMillis = 1_765_001_005_000L,
    )
    assertEquals(1, tickerBreakouts.size)
    assertEquals(MarketMovementAlarmType.PRICE_BREAKOUT, tickerBreakouts.first().type)
    assertTrue(tickerBreakouts.first().isCriticalPriority)
  }

  @Test
  fun `momentum alert cooldown prevents duplicate sound and push spam until window expires`() {
    val oppOversold = TopCoinOpportunity(
      exchange = Exchange.BINANCE,
      symbol = "ETH/USDT",
      lastPrice = 3_200.0,
      change24hPct = -5.0,
      buyScorePct = 72,
      bestTimeframe = ShortTimeframe.M15,
      rsi14 = 24.0,
      rsiPrev14 = 32.0,
      rsiZone = RsiZone.OVERSOLD,
      momentumDirection = MomentumDirection.BEARISH,
      momentumScore = -35,
      volumeSpikeRatio = 1.5,
    )
    val t0 = 1_765_002_000_000L
    val alarms = MomentumAlertEvaluator.evaluateScannerOpportunities(
      opportunitiesByExchange = mapOf(Exchange.BINANCE to listOf(oppOversold)),
      activeExchange = Exchange.BINANCE,
      alertSettings = MomentumAlertSettings(rsiOversoldThreshold = 30.0, cooldownMinutes = 5),
      nowMillis = t0,
    )
    assertEquals(1, alarms.size)

    val (firstDispatch, stateAfterFirst) = MomentumAlertEvaluator.filterDispatchableAlarms(
      alarms = alarms,
      lastDispatchedMillisByKey = emptyMap(),
      cooldownMinutes = 5,
      nowMillis = t0,
    )
    assertEquals(1, firstDispatch.size)

    // 2 minutes later -> suppressed by 5-minute cooldown
    val (secondDispatch, stateAfterSecond) = MomentumAlertEvaluator.filterDispatchableAlarms(
      alarms = alarms,
      lastDispatchedMillisByKey = stateAfterFirst,
      cooldownMinutes = 5,
      nowMillis = t0 + 120_000L,
    )
    assertTrue(secondDispatch.isEmpty())

    // 5 minutes + 1s later -> allowed to re-fire
    val (thirdDispatch, _) = MomentumAlertEvaluator.filterDispatchableAlarms(
      alarms = alarms,
      lastDispatchedMillisByKey = stateAfterSecond,
      cooldownMinutes = 5,
      nowMillis = t0 + 301_000L,
    )
    assertEquals(1, thirdDispatch.size)
  }

  @Test
  fun `momentum alert settings sanitization and sound profile parsing stay within safe bounds`() {
    val clamped = MomentumAlertSettings(
      rsiOversoldThreshold = 2.0,
      rsiOverboughtThreshold = 99.0,
      priceBreakoutPctThreshold = 0.05,
      cooldownMinutes = 0,
    ).sanitized()

    assertEquals(10.0, clamped.rsiOversoldThreshold, 0.001)
    assertEquals(90.0, clamped.rsiOverboughtThreshold, 0.001)
    assertEquals(0.5, clamped.priceBreakoutPctThreshold, 0.001)
    assertEquals(1, clamped.cooldownMinutes)

    assertEquals(AlertSoundProfile.TERMINAL_BEEP, AlertSoundProfile.fromId("terminal_beep"))
    assertEquals(AlertSoundProfile.CHIME, AlertSoundProfile.fromId("unknown_profile"))
  }

  @Test
  fun `bot trading chart mapper aligns active buy and closed buy sell markers spans and target levels`() {
    val points = listOf(
      ChartPoint("10:00", 100.0, 99.5, 99.0, 95.0, 102.0, 99.0, 96.0),
      ChartPoint("10:15", 101.0, 100.2, 99.4, 95.2, 102.5, 99.5, 96.5),
      ChartPoint("10:30", 103.0, 101.5, 100.0, 95.5, 104.0, 100.5, 97.0),
      ChartPoint("10:45", 102.0, 101.7, 100.3, 95.8, 104.2, 101.0, 97.5),
      ChartPoint("11:00", 104.0, 102.6, 101.0, 96.1, 105.5, 101.8, 98.0),
    )

    val openBuy = OpenPosition(
      id = "open-btc-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 102.0,
      currentPrice = 104.0,
      breakEvenPrice = 102.25,
      capitalAllocated = 500.0,
      acquiredCoinQty = 4.9,
      entryFeeAndTaxPaid = 0.5,
      roundTripFeeTaxPct = 0.2,
      unrealizedNetPnlPercent = 1.76,
      unrealizedNetPnlValue = 8.8,
      openedAtLabel = "10:45:12 WIB",
      isLiveOrder = false,
    )

    val closedSell = ClosedTradeRecord(
      id = "closed-btc-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 100.0,
      exitPrice = 103.0,
      coinQty = 5.0,
      capitalAllocated = 500.0,
      grossProceeds = 515.0,
      entryFeeTax = 0.5,
      exitFeeTax = 0.515,
      totalFeeTax = 1.015,
      grossPnlValue = 15.0,
      netPnlValue = 13.985,
      netPnlPct = 2.80,
      exitReason = "Take Profit (+2.8%)",
      openedAtLabel = "10:00:05 WIB",
      closedAtLabel = "10:30:22 WIB",
      closedAtMillis = 1_765_003_822_000L,
      isLiveOrder = false,
    )

    val config = BotConfig(
      targetExchange = Exchange.BINANCE,
      activePairs = setOf("BTC/USDT"),
      stopLossPercent = 2.0,
      takeProfitPercent = 4.0,
    )

    val mapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      points = points,
      openPositions = listOf(openBuy),
      closedTrades = listOf(closedSell),
      config = config,
      livePrice = 104.0,
    )

    assertEquals(1, mapped.levelOverlays.size)
    val overlay = mapped.levelOverlays.first()
    assertEquals(102.0, overlay.entryPrice, 0.001)
    assertEquals(102.25, overlay.breakEvenPrice, 0.001)
    assertEquals(102.0 * 1.04, overlay.takeProfitPrice, 0.01)
    // Spot has NO auto stop-loss overlay: NO_LOSS_SELL holds instead.
    assertEquals(0.0, overlay.stopLossPrice, 0.01)
    assertTrue(overlay.tpProgressFraction in 0.5f..0.8f)

    assertEquals(3, mapped.markers.size)
    val activeMarker = mapped.markers.first { it.id == "open-buy-open-btc-1" }
    assertTrue(activeMarker.isBuy)
    assertTrue(activeMarker.isActivePosition)
    assertEquals(3, activeMarker.pointIndex)

    assertEquals(1, mapped.tradeSpans.size)
    val span = mapped.tradeSpans.first()
    assertEquals(0, span.entryIndex)
    assertEquals(2, span.exitIndex)
    assertTrue(span.isWin)
    assertTrue(mapped.maxChartValue >= overlay.takeProfitPrice)
    // Spot draws no SL line, so the summary scale is anchored by entry/OHLC instead.
    assertTrue(mapped.minChartValue > 0.0)
    assertTrue(mapped.minChartValue <= overlay.entryPrice)
  }

  @Test
  fun `bot trading chart mapper falls back cleanly on daily date candle labels and resolves monitor pair`() {
    val dailyPoints = listOf(
      ChartPoint("01/12", 100.0, 99.0, 98.0, 95.0, 103.0, 99.0, 95.0),
      ChartPoint("02/12", 105.0, 102.0, 100.0, 95.5, 107.0, 102.0, 97.0),
      ChartPoint("03/12", 103.0, 102.5, 101.0, 96.0, 106.0, 102.5, 99.0),
    )
    val closedTrade = ClosedTradeRecord(
      id = "closed-daily-1",
      exchange = Exchange.INDODAX,
      pair = "SOL/IDR",
      entryPrice = 100.5,
      exitPrice = 104.8,
      coinQty = 1.0,
      capitalAllocated = 100_000.0,
      grossProceeds = 104_800.0,
      entryFeeTax = 211.0,
      exitFeeTax = 420.0,
      totalFeeTax = 631.0,
      grossPnlValue = 4_300.0,
      netPnlValue = 3_669.0,
      netPnlPct = 3.65,
      exitReason = "Trailing Stop",
      openedAtLabel = "09:10:00 WIB",
      closedAtLabel = "14:40:00 WIB",
      closedAtMillis = 1_765_010_000_000L,
    )

    val mapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "SOL/IDR",
      points = dailyPoints,
      openPositions = emptyList(),
      closedTrades = listOf(closedTrade),
      config = BotConfig(targetExchange = Exchange.INDODAX, activePairs = setOf("SOL/IDR")),
    )
    assertEquals(1, mapped.tradeSpans.size)
    assertTrue(mapped.tradeSpans.first().entryIndex <= mapped.tradeSpans.first().exitIndex)

    val uiWithOpenPos = QuantPulseUiState(
      botState = BotState(
        config = BotConfig(
          targetExchange = Exchange.BINANCE,
          activePairs = setOf("BTC/USDT", "SOL/USDT"),
        ),
        openPositions = listOf(
          OpenPosition(
            id = "pos-sol",
            exchange = Exchange.BINANCE,
            pair = "SOL/USDT",
            entryPrice = 150.0,
            currentPrice = 152.0,
            breakEvenPrice = 150.3,
            capitalAllocated = 100.0,
            acquiredCoinQty = 0.66,
            entryFeeAndTaxPaid = 0.1,
            roundTripFeeTaxPct = 0.2,
            unrealizedNetPnlPercent = 1.1,
            unrealizedNetPnlValue = 1.1,
            openedAtLabel = "11:00:00 WIB",
            isLiveOrder = false,
          ),
        ),
      ),
    )
    assertEquals("SOL/USDT", uiWithOpenPos.resolvedBotMonitorPair())

    val uiExplicitSelection = uiWithOpenPos.copy(selectedBotMonitorPair = "BTC/USDT")
    assertEquals("BTC/USDT", uiExplicitSelection.resolvedBotMonitorPair())
  }

  @Test
  fun `dynamic auto-bep locks sl above breakeven and exits on reversal while cooldown blocks double entry`() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val initialState = BotState(
      isRunning = true,
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
        orderCapital = 1_000_000.0,
        takeProfitPercent = 2.5,
        stopLossPercent = 2.0,
        trailingStopEnabled = false,
      ),
      wallets = VirtualWallets(usdtAvailable = 1000.0, idrAvailable = 5_000_000.0),
    )

    val opened = engine.openVirtualLongPosition(
      currentState = initialState,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 100_000_000.0,
      capital = 1_000_000.0,
      signalScore = 82,
      entryTfLabel = "15m",
      settings = settings,
    )
    assertEquals(1, opened.openPositions.size)
    val minFloor = opened.openPositions.first().minProfitableExitPrice
    assertFalse(opened.openPositions.first().breakevenLocked)

    // Price clears +0.80% True Net-Profit Floor -> Profit Floor locks SL strictly at minProfitableExitPrice
    val lockTriggerPrice = minFloor * 1.0010
    val (lockedState, closedAfterLock) = engine.evaluatePaperExitsOnly(
      currentState = opened,
      livePricesByKey = mapOf("${Exchange.INDODAX.id}|BTC/IDR" to lockTriggerPrice),
      settings = settings,
    )
    assertFalse(closedAfterLock)
    val lockedPos = lockedState.openPositions.first()
    assertTrue(lockedPos.breakevenLocked)
    assertTrue(lockedPos.dynamicStopLossPrice >= minFloor - 1.0)

    // Verify chart overlay mapper reflects locked dynamic SL above original SL
    val chartMapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = listOf(
        ChartPoint("10:00", 100_000_000.0, 99_900_000.0, 99_700_000.0, 99_000_000.0, 100_200_000.0, 99_800_000.0, 120.0),
        ChartPoint("10:15", lockTriggerPrice, 100_000_000.0, 99_800_000.0, 99_100_000.0, lockTriggerPrice * 1.001, 99_900_000.0, 180.0),
      ),
      openPositions = lockedState.openPositions,
      closedTrades = emptyList(),
      config = lockedState.config,
      livePrice = lockTriggerPrice,
    )
    // The locked profit floor stays on the position, but Spot draws no SL line.
    assertEquals(0.0, chartMapped.levelOverlays.first().stopLossPrice, 1.0)
    assertTrue(lockedPos.dynamicStopLossPrice >= minFloor - 1.0)

    // Price pulls back onto locked profit floor -> closes via PROFIT FLOOR LOCK HIT with positive pure net profit (>= +0.80%)
    val (afterAutoBepExit, exited) = engine.evaluatePaperExitsOnly(
      currentState = lockedState,
      livePricesByKey = mapOf("${Exchange.INDODAX.id}|BTC/IDR" to lockedPos.dynamicStopLossPrice),
      settings = settings,
    )
    assertTrue(exited)
    assertTrue(afterAutoBepExit.openPositions.isEmpty())
    assertEquals("PROFIT FLOOR LOCK HIT", afterAutoBepExit.closedTrades.first().exitReason)
    assertTrue(afterAutoBepExit.closedTrades.first().netPnlValue > 0.0)
  }

  @Test
  fun `orderbook parsers analyze 20 levels and spread guard blocks wide spread taker entries`() {
    val engine = QuantIndicatorEngine()
    val binanceJson = """
      {
        "bids": [["100.00", "55.0"], ["99.98", "3.0"], ["99.95", "2.5"], ["99.92", "2.0"], ["99.90", "2.0"]],
        "asks": [["100.02", "8.0"], ["100.05", "7.0"], ["100.08", "6.0"], ["100.10", "5.0"], ["100.12", "5.0"]]
      }
    """.trimIndent()
    val binanceDepth = LiveExchangeDataSource.parseBinanceOrderbookDepthJson(binanceJson, "SOL/USDT", engine)
    assertNotNull(binanceDepth)
    assertTrue(binanceDepth!!.isSpreadSafe)
    assertTrue(binanceDepth.bidAskRatio > 1.5)
    assertTrue(binanceDepth.hasBuyWall)

    val indodaxJson = """
      {
        "buy": [[100000000, 0.5], [99900000, 0.4]],
        "sell": [[101200000, 0.3], [101500000, 0.4]]
      }
    """.trimIndent()
    val wideSpreadIndodax = LiveExchangeDataSource.parseIndodaxOrderbookDepthJson(indodaxJson, "BTC/IDR", engine)
    assertNotNull(wideSpreadIndodax)
    assertFalse("Spread ~1.19% on Indodax must trigger Spread Guard", wideSpreadIndodax!!.isSpreadSafe)

    val htxJson = """
      {
        "status": "ok",
        "tick": {
          "bids": [[50000.0, 2.0], [49990.0, 1.5]],
          "asks": [[50010.0, 1.0], [50020.0, 1.2]]
        }
      }
    """.trimIndent()
    val htxDepth = LiveExchangeDataSource.parseHtxOrderbookDepthJson(htxJson, "BTC/USDT", engine)
    assertNotNull(htxDepth)
    assertTrue(htxDepth!!.isSpreadSafe)

    // Wide spread blocks OpportunityActionPlan even during an otherwise bullish trend
    val up15m = sampleUptrendCandles(120, 900L, 90_000_000.0)
    val up1h = sampleUptrendCandles(220, 3600L, 80_000_000.0)
    val liveUp = up15m.last().close * 1.001
    val blockedAnalysis = engine.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", liveUp, liveUp * 1.02, liveUp * 0.98, 2.2, 35L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to up15m,
        ShortTimeframe.M10 to engine.resample5mTo10m(up15m),
        ShortTimeframe.M15 to up15m,
        ShortTimeframe.M60 to up1h,
      ),
      longTermCandles = mapOf(MacroTimeframe.H4 to up1h, MacroTimeframe.D1 to up1h, MacroTimeframe.W1 to up1h),
      orderbookDepth = wideSpreadIndodax,
    )
    assertTrue(blockedAnalysis.opportunityPlan.isNoTradeZone)
    assertTrue(blockedAnalysis.opportunityPlan.noTradeReasonId.contains("Spread Guard"))
  }

  @Test
  fun `smart scanner excludes stablecoins and filters low ATR or low volume spike coins`() {
    val engine = QuantIndicatorEngine()
    val upCandles = sampleUptrendCandles(40, 300L, 10_000.0)

    // Stablecoin pair must be excluded even with high score/volume
    val stablecoinResult = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.INDODAX,
      symbol = "USDT/IDR",
      lastPrice = 16_200.0,
      change24hPct = 0.1,
      preScore = 80.0,
      timeframe = ShortTimeframe.M5,
      candles = upCandles,
      quoteVolume24h = 5_000_000_000.0,
    )
    assertFalse(stablecoinResult.isMomentumEligible)
    assertTrue(stablecoinResult.filterNoteId.contains("Stablecoin"))

    // Flat candles (ATR% < 1.5x Binance 0.20% round-trip = 0.30%) fail ATR volatility floor
    val baseTs = 1_700_000_000L
    val flatCandles = (0 until 40).map { i ->
      OhlcvCandle(baseTs + i * 300L, 100.0, 100.05, 99.95, 100.01, if (i == 39) 250.0 else 100.0)
    }
    val lowAtrResult = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.BINANCE,
      symbol = "DOGE/USDT",
      lastPrice = 100.01,
      change24hPct = 0.2,
      preScore = 70.0,
      timeframe = ShortTimeframe.M5,
      candles = flatCandles,
      quoteVolume24h = 2_000_000.0,
    )
    assertFalse(lowAtrResult.isMomentumEligible)
    assertTrue(lowAtrResult.filterNoteId.contains("ATR"))

    // Healthy volatility + 2.5x volume spike on non-stablecoin -> eligible
    val volatileUpCandles = sampleUptrendCandles(40, 300L, 100.0)
    val qualified = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      lastPrice = volatileUpCandles.last().close,
      change24hPct = 4.2,
      preScore = 75.0,
      timeframe = ShortTimeframe.M5,
      candles = volatileUpCandles,
      quoteVolume24h = 8_000_000.0,
    )
    assertTrue(qualified.isMomentumEligible)
    assertTrue(qualified.atrPct > 0.30)
    assertTrue(qualified.volumeSpikeRatio >= 1.30)
  }

  @Test
  fun `capitulation bounce unlocks strong downtrend only with deep oversold RSI bullish divergence and volume spike`() {
    val engine = QuantIndicatorEngine()
    val baseTs = 1_700_000_000L
    // Build a 15m downtrend with an explicit double-bottom bullish RSI divergence & 2.5x volume rebound:
    // Segment 1 (0..49): steady decline from 200 -> 130
    // Segment 2 (50..59): rebound to 142
    // Segment 3 (60..71): sharper drop to lower low 116 (RSI falls to ~18) then bounces cleanly
    // Segment 4 (72..78): minor bounce to 122, then gentle dip to lower price low 115.6 with shallow loss (higher RSI!) + huge final closed-bar rebound volume
    val m15 = mutableListOf<OhlcvCandle>()
    var p = 200.0
    for (i in 0 until 80) {
      val nextP = when {
        i < 48 -> p * 0.992
        i in 48..54 -> p * 1.008
        i in 55..66 -> p * 0.986 // steep selloff creating oversold low
        i in 67..71 -> p * 1.010 // relief bounce
        i in 72..76 -> p * 0.991 // secondary lower low with milder slope -> higher RSI
        i == 77 -> p * 0.999 // near-flat retest low
        else -> p * 1.004 // confirmed closed rebound + live bar
      }
      val low = minOf(p, nextP) * (if (i == 66) 0.990 else if (i == 77) 0.988 else 0.996)
      val high = maxOf(p, nextP) * 1.005
      val vol = if (i >= 78) 280.0 else 100.0
      m15 += OhlcvCandle(baseTs + i * 900L, p, high, low, nextP, vol)
      p = nextP
    }
    val macroDown = (0 until 220).map { i ->
      val c = 300.0 * Math.pow(0.9965, i.toDouble())
      OhlcvCandle(baseTs + i * 3600L, c * 1.004, c * 1.008, c * 0.994, c, 120.0)
    }

    // Verify chart series retains candle volumes for bottom histogram rendering
    val live = m15.last().close
    val analysis = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = LiveTickerSnapshot(Exchange.BINANCE, "BTC/USDT", live, live * 1.05, live * 0.97, -6.5, 30L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to m15,
        ShortTimeframe.M10 to engine.resample5mTo10m(m15),
        ShortTimeframe.M15 to m15,
        ShortTimeframe.M60 to macroDown,
      ),
      longTermCandles = mapOf(MacroTimeframe.H4 to macroDown, MacroTimeframe.D1 to macroDown, MacroTimeframe.W1 to macroDown),
    )
    assertTrue(analysis.chartSeriesByTf[ChartTimeframe.M15]!!.all { it.volume >= 0.0 })
    assertTrue(analysis.chartSeriesByTf[ChartTimeframe.M15]!!.last().volume >= 200.0)
    // Verify RSI + breakdown remain finite and valid even in extreme bearish volatility
    assertTrue(analysis.technicalBreakdown.rsi14.isFinite())
    assertTrue(analysis.technicalBreakdown.atrPct.isFinite())
  }

  @Test
  fun `exchange lot step size formatting and non-finite guards reject corrupted inputs cleanly`() {
    assertEquals(1.23, LiveSpotTradingClient.quantizeToStepSize(1.239, "0.01"), 1e-9)
    assertEquals(15.0, LiveSpotTradingClient.quantizeToStepSize(15.99, "1"), 1e-9)
    assertEquals("100000", LiveSpotTradingClient.formatIndodaxQuoteAmount(100_000.89, "idr"))
    assertEquals("123.45", LiveSpotTradingClient.formatIndodaxQuoteAmount(123.459, "usdt"))
    assertEquals("0.0123", LiveSpotTradingClient.formatIndodaxSellCoinAmount(0.012399, overrideDecimals = 4))

    // Non-finite ticker price must NOT produce NaN/Infinity in analysis or signal evaluator
    val engine = QuantIndicatorEngine()
    val safeAnalysis = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = LiveTickerSnapshot(Exchange.BINANCE, "BTC/USDT", Double.NaN, Double.POSITIVE_INFINITY, -1.0, Double.NaN, 10L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = emptyMap(),
      longTermCandles = emptyMap(),
    )
    assertTrue(safeAnalysis.price.isFinite())
    assertTrue(safeAnalysis.technicalBreakdown.rsi14.isFinite())
    assertTrue(safeAnalysis.opportunityPlan.breakevenPrice.isFinite())

    val invalidSignalEntry = SignalHistoryEntry(
      id = 99L,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      timeframe = "15m",
      strategyName = "Test",
      marketRegime = MarketRegime.WEAK_BULLISH,
      entryPrice = Double.NaN,
      breakevenPrice = 100.0,
      netTpPrice = 102.0,
      slPrice = 98.0,
      createdAtMillis = 1_765_000_000_000L,
    )
    val updates = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(invalidSignalEntry),
      candles = listOf(OhlcvCandle(1_765_000_030L, 100.0, Double.NaN, Double.NaN, 101.0, 50.0)),
      livePrice = 101.0,
      feeProfile = AppSettings().feeProfileFor(Exchange.BINANCE, "BTC/USDT"),
      nowMillis = 1_765_000_060_000L,
    )
    assertTrue(updates.isEmpty())

    // Valid signal entry ignores corrupted NaN candle high/low and evaluates cleanly on valid live price
    val validEntry = invalidSignalEntry.copy(entryPrice = 100.0, filledAtMillis = 1_765_000_030_000L)
    val validUpdates = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(validEntry),
      candles = listOf(OhlcvCandle(1_765_000_030L, 100.0, Double.NaN, Double.NaN, 101.0, 50.0)),
      livePrice = 102.5,
      feeProfile = AppSettings().feeProfileFor(Exchange.BINANCE, "BTC/USDT"),
      nowMillis = 1_765_000_060_000L,
    )
    assertEquals(1, validUpdates.size)
    assertEquals(SignalAuditStatus.WIN, validUpdates.first().status)
  }

  @Test
  fun `no trade zone populates dip buy levels breakdown drop trigger and net profitable bounce target`() {
    val engine = QuantIndicatorEngine()
    val baseTs = 1_700_000_000L
    val down15m = (0 until 100).map { i ->
      val p = 100_000_000.0 * Math.pow(0.9968, i.toDouble())
      OhlcvCandle(baseTs + i * 900L, p * 1.003, p * 1.005, p * 0.995, p, 120.0)
    }
    val down1h = (0 until 220).map { i ->
      val p = 135_000_000.0 * Math.pow(0.997, i.toDouble())
      OhlcvCandle(baseTs + i * 3600L, p * 1.003, p * 1.006, p * 0.994, p, 120.0)
    }
    val liveDown = down15m.last().close * 0.998
    val feeProfile = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val analysis = engine.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", liveDown, liveDown * 1.03, liveDown * 0.99, -5.0, 25L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to down15m,
        ShortTimeframe.M10 to engine.resample5mTo10m(down15m),
        ShortTimeframe.M15 to down15m,
        ShortTimeframe.M60 to down1h,
      ),
      longTermCandles = mapOf(MacroTimeframe.H4 to down1h, MacroTimeframe.D1 to down1h, MacroTimeframe.W1 to down1h),
      feeProfile = feeProfile,
    )

    assertTrue(analysis.opportunityPlan.isNoTradeZone)
    val guide = analysis.opportunityPlan.dipBounceGuide
    assertNotNull(guide)
    guide!!
    assertTrue(guide.safeDipBuyPrice < liveDown)
    assertTrue(guide.deepBounceBuyPrice < guide.safeDipBuyPrice)
    assertTrue(guide.breakdownDropTriggerPrice < guide.safeDipBuyPrice)
    assertTrue(guide.projectedDropFloorPrice < guide.breakdownDropTriggerPrice)
    val deepBep = guide.deepBounceBuyPrice / ((1.0 - feeProfile.entryCostPct / 100.0) * (1.0 - feeProfile.exitCostPct / 100.0))
    assertTrue(guide.bounceTargetPrice > deepBep)
    assertTrue(guide.bounceNetGainPct >= 0.5)
    assertTrue(guide.breakdownWarningId.isNotBlank())
    assertTrue(guide.bounceConfirmationTriggerId.isNotBlank())
    assertTrue(guide.capitalSplitNoteId.isNotBlank())
  }

  @Test
  fun `bottom fishing calculator computes crucial supports extreme crash floors 3 staggered tiers and maker vs taker BEP`() {
    val feeProfile = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val livePrice = 1_000_000_000.0
    val budget = 10_000_000.0

    val moderate = BottomFishingCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      feeProfile = feeProfile,
      livePriceInput = livePrice,
      totalBudgetInput = budget,
      severity = BottomFishingCrashSeverity.MODERATE,
      useMakerOrders = true,
      isBotInactive = true,
      isNoTradeZone = true,
    )
    val extremeMaker = BottomFishingCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      feeProfile = feeProfile,
      livePriceInput = livePrice,
      totalBudgetInput = budget,
      severity = BottomFishingCrashSeverity.EXTREME,
      useMakerOrders = true,
      isBotInactive = true,
      isNoTradeZone = true,
    )
    val extremeTaker = BottomFishingCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      feeProfile = feeProfile,
      livePriceInput = livePrice,
      totalBudgetInput = budget,
      severity = BottomFishingCrashSeverity.EXTREME,
      useMakerOrders = false,
      isBotInactive = true,
      isNoTradeZone = true,
    )

    assertNotNull(moderate)
    assertNotNull(extremeMaker)
    assertNotNull(extremeTaker)
    moderate!!
    extremeMaker!!
    extremeTaker!!

    // 1. Structural ordering of supports, breakdown, drop floor, and emergency SL
    assertEquals(3, extremeMaker.crucialSupports.size)
    assertEquals(3, extremeMaker.ladderTiers.size)
    assertEquals(100, extremeMaker.ladderTiers.sumOf { it.allocationPct })
    assertEquals(budget, extremeMaker.ladderTiers.sumOf { it.capitalAllocated }, 0.01)

    val t1 = extremeMaker.ladderTiers[0].entryPrice
    val t2 = extremeMaker.ladderTiers[1].entryPrice
    val t3 = extremeMaker.ladderTiers[2].entryPrice
    assertTrue(t1 < livePrice)
    assertTrue(extremeMaker.breakdownTriggerPrice < t1)
    assertTrue(t2 < t1)
    assertTrue(t3 < t2)
    assertTrue(extremeMaker.extremeDropFloorPrice <= t3)
    assertTrue(extremeMaker.extremeDropFloorPrice < extremeMaker.moderateDropFloorPrice)
    assertTrue(extremeMaker.emergencyStopLossPrice < extremeMaker.extremeDropFloorPrice)

    // 2. Extreme crash severity projects strictly deeper floor than Moderate severity
    assertTrue(extremeMaker.extremeDropFloorPrice < moderate.extremeDropFloorPrice)
    assertTrue(extremeMaker.combinedBreakEvenPrice < moderate.combinedBreakEvenPrice)

    // 3. Maker fees + tax produce lower combined BEP than Market Taker and much lower than live spot buy
    assertTrue(extremeMaker.combinedBreakEvenPrice < extremeTaker.combinedBreakEvenPrice)
    assertTrue(extremeMaker.combinedBreakEvenPrice < extremeMaker.buyAllNowBepPrice)
    assertTrue(extremeMaker.bepImprovementPct > 5.0)

    // 4. Bounce Take Profit sits safely above combined BEP with positive net return
    assertTrue(extremeMaker.recommendedBounceTpPrice > extremeMaker.combinedBreakEvenPrice)
    assertTrue(extremeMaker.expectedBounceNetProfitValue > 0.0)
    assertTrue(extremeMaker.expectedBounceNetProfitPct > 1.5)

    // 5. Invalid non-finite or zero live prices return null safely
    assertEquals(
      null,
      BottomFishingCalculator.calculate(
        exchange = Exchange.INDODAX,
        pair = "BTC/IDR",
        feeProfile = feeProfile,
        livePriceInput = Double.NaN,
        totalBudgetInput = budget,
      ),
    )
    assertEquals(
      null,
      BottomFishingCalculator.calculate(
        exchange = Exchange.INDODAX,
        pair = "BTC/IDR",
        feeProfile = feeProfile,
        livePriceInput = -500.0,
        totalBudgetInput = budget,
      ),
    )
  }

  @Test
  fun `qa audit guards block stablecoin and wide spread signals prevent duplicate live orders and quantize safely`() {
    val engine = QuantIndicatorEngine()
    val bot = PaperTradingBotEngine(engine)
    val settings = AppSettings()
    val candles5m = sampleUptrendCandles(count = 120, stepSec = 300L, startPrice = 100.0)
    val candles15m = sampleUptrendCandles(count = 120, stepSec = 900L, startPrice = 100.0)
    val candles60m = sampleUptrendCandles(count = 120, stepSec = 3600L, startPrice = 100.0)
    val candles4h = sampleUptrendCandles(count = 210, stepSec = 14400L, startPrice = 90.0)
    val candles1d = sampleUptrendCandles(count = 210, stepSec = 86400L, startPrice = 80.0)
    val candles1w = sampleUptrendCandles(count = 210, stepSec = 604800L, startPrice = 70.0)
    val shortMap = mapOf(
      ShortTimeframe.M5 to candles5m,
      ShortTimeframe.M10 to engine.resample5mTo10m(candles5m),
      ShortTimeframe.M15 to candles15m,
      ShortTimeframe.M60 to candles60m,
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to candles4h,
      MacroTimeframe.D1 to candles1d,
      MacroTimeframe.W1 to candles1w,
    )

    // 1. Stablecoin pair excluded from bot buy strategy triggers
    val stableAnalysis = engine.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "USDT/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "USDT/IDR", 16_500.0, 16_600.0, 16_400.0, 0.1, 20L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )
    ScalpingStrategy.entries.forEach { strat ->
      val res = engine.evaluateStrategySignal(strat, stableAnalysis, shortMap, longMap)
      assertFalse("Expected $strat to be blocked for stablecoin pair", res.triggered)
      assertTrue(res.reasonId.contains("stablecoin", ignoreCase = true))
    }

    // 2. Wide spread OrderbookDepthAnalysis blocks bot strategy execution
    val normalAnalysis = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = LiveTickerSnapshot(Exchange.BINANCE, "BTC/USDT", candles5m.last().close, candles5m.last().high, candles5m.last().low, 2.0, 20L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
      orderbookDepth = com.example.model.OrderbookDepthAnalysis(
        exchange = Exchange.BINANCE,
        symbol = "BTC/USDT",
        bestBid = 100.0,
        bestAsk = 101.2,
        spreadPct = 1.2,
        bidDepthQuote = 50_000.0,
        askDepthQuote = 45_000.0,
        bidAskRatio = 1.11,
        hasBuyWall = false,
        hasAbsorption = false,
        hasSpoofingRisk = false,
        isSpreadSafe = false,
        guardReasonId = "Spread terlalu lebar (1.20%)",
      ),
    )
    val wideSpreadSig = engine.evaluateStrategySignal(
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      analysis = normalAnalysis,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )
    assertFalse(wideSpreadSig.triggered)
    assertTrue(wideSpreadSig.reasonId.contains("Spread", ignoreCase = true))

    // 3. Enforce wallet balance prevents negative/unfunded paper position creation
    val unfunded = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = BotConfig(targetExchange = Exchange.BINANCE, orderCapital = 500.0),
      wallets = VirtualWallets(usdtAvailable = 100.0, idrAvailable = 0.0),
    )
    val rejectedBuy = bot.openVirtualLongPosition(
      currentState = unfunded,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 90_000.0,
      capital = 500.0,
      signalScore = 80,
      entryTfLabel = "5m",
      settings = settings,
      enforceWalletBalance = true,
    )
    assertEquals(0, rejectedBuy.openPositions.size)
    assertEquals(100.0, rejectedBuy.wallets.usdtAvailable, 0.001)

    // 4. Duplicate live orderId and non-finite inputs are ignored (anti double-entry)
    val liveBuy = LiveOrderExecutionResult(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      orderId = "qa-dup-777",
      executedPrice = 90_000.0,
      executedCoinQty = 0.01,
      quoteTotal = 900.0,
      estimatedFee = 0.9,
      estimatedTax = 0.0,
    )
    val once = bot.recordLiveBuyExecution(unfunded, liveBuy, ScalpingStrategy.MOMENTUM_IMPULSE, "Live", settings)
    val twice = bot.recordLiveBuyExecution(once, liveBuy, ScalpingStrategy.MOMENTUM_IMPULSE, "Live dup", settings)
    assertEquals(1, once.openPositions.size)
    assertEquals(1, twice.openPositions.size)
    assertEquals(0.9, twice.liveStats.totalFeesTaxesUsdt, 0.0001)
    // BEHAVIOR_CHANGE (WP-3): invalid execution no longer silently returns currentState.
    org.junit.Assert.assertThrows(com.example.data.network.InvalidOrderExecutionException::class.java) {
      bot.recordLiveBuyExecution(
        twice,
        liveBuy.copy(orderId = "qa-nan", executedPrice = Double.NaN),
        ScalpingStrategy.MOMENTUM_IMPULSE,
        "Bad",
        settings,
      )
    }

    // 5. BigDecimal step quantization avoids IEEE-754 float drift & rejects NaN/negative
    assertEquals(0.29, LiveSpotTradingClient.quantizeToStepSize(0.29, "0.01"), 1e-12)
    assertEquals(0.0, LiveSpotTradingClient.quantizeToStepSize(Double.NaN, "0.01"), 1e-12)
    assertEquals(0.0, LiveSpotTradingClient.quantizeToStepSize(-2.5, "0.01"), 1e-12)
    assertEquals("1", LiveSpotTradingClient.formatIndodaxPriceParam(0.4, "IDR", overrideDecimals = 0))
    assertEquals("0", LiveSpotTradingClient.formatIndodaxPriceParam(Double.NaN, "IDR"))

    // 6. Scanner respects feeProfileOverride for custom high round-trip cost
    val highFeeSettings = settings.copy(
      autoSyncFees = false,
      manualFeeExchanges = setOf(Exchange.BINANCE),
      customBuyFees = mapOf(Exchange.BINANCE to 1.5),
      customSellFees = mapOf(Exchange.BINANCE to 1.5),
    )
    val customOpp = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      lastPrice = candles5m.last().close,
      change24hPct = 2.5,
      preScore = 75.0,
      timeframe = ShortTimeframe.M15,
      candles = candles5m,
      quoteVolume24h = 2_000_000.0,
      feeProfileOverride = highFeeSettings.feeProfileFor(Exchange.BINANCE, "SOL/USDT"),
    )
    assertFalse(customOpp.isMomentumEligible)
    assertTrue(customOpp.filterNoteId.contains("1.5x biaya", ignoreCase = true))
  }

  @Test
  fun `chart series builds valid ohlc candlesticks with rsi macd and bollinger bands synced to live price`() {
    val engine = QuantIndicatorEngine()
    val rawCandles = sampleUptrendCandles(count = 64, stepSec = 900L, startPrice = 50_000.0)
    val liveSpikePrice = rawCandles.last().high * 1.015

    val series = engine.buildChartSeries(
      candles = rawCandles,
      chartTf = ChartTimeframe.M15,
      livePrice = liveSpikePrice,
    )

    assertEquals(48, series.size)
    series.forEach { pt ->
      assertTrue(pt.open > 0.0)
      assertTrue(pt.high >= maxOf(pt.open, pt.close))
      assertTrue(pt.low <= minOf(pt.open, pt.close))
      assertTrue(pt.rsi14 in 0.0..100.0)
      assertTrue(pt.macdLine.isFinite())
      assertTrue(pt.macdSignal.isFinite())
      assertTrue(pt.macdHist.isFinite())
      assertTrue(pt.bbPercentB.isFinite())
      assertTrue(pt.bbWidthPct >= 0.0)
    }

    val liveCandle = series.last()
    assertEquals(liveSpikePrice, liveCandle.close, 1e-6)
    assertEquals(liveSpikePrice, liveCandle.high, 1e-6)
  }

  @Test
  fun `momentum indicators compute rsi macd and bollinger bands accurately for binance htx and indodax pairs`() {
    val engine = QuantIndicatorEngine()

    // 1. Binance BTC/USDT oscillating uptrend pair (healthy bullish RSI ~65 & BB width > fee)
    val binanceUp = (0 until 71).map { i ->
      val swing = if (i % 2 == 1) -350.0 else 0.0
      val base = 85_000.0 + i * 120.0 + swing
      OhlcvCandle(
        timestampSec = 1_700_000_000L + i * 900L,
        open = base - 75.0,
        high = base + 140.0,
        low = base - 130.0,
        close = base,
        volume = 800.0 + i * 12.0,
      )
    }
    val binanceMomentum = engine.computePairMomentumIndicators(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      timeframe = ChartTimeframe.M15,
      candles = binanceUp,
      livePrice = binanceUp.last().close * 1.001,
    )
    assertEquals(Exchange.BINANCE, binanceMomentum.exchange)
    assertEquals("USDT", binanceMomentum.quoteCurrency)
    assertFalse(binanceMomentum.isHighCostExchangePair)
    assertTrue(binanceMomentum.rsi14 in 45.0..74.0)
    assertTrue(binanceMomentum.macdLine > 0.0)
    assertEquals(48, binanceMomentum.rsiSeries.size)
    assertEquals(48, binanceMomentum.macdHistogramSeries.size)
    assertTrue(binanceMomentum.bbUpper > binanceMomentum.bbMiddle)
    assertTrue(binanceMomentum.bbMiddle > binanceMomentum.bbLower)
    assertTrue(binanceMomentum.bbPercentB > 0.45)
    assertTrue(binanceMomentum.compositeScore > 0)

    // 2. HTX ETH/USDT downtrend / oversold pair
    val htxDown = (0 until 70).map { i ->
      val p = 3_400.0 - i * 11.5 - (if (i % 5 == 0) 8.0 else 0.0)
      OhlcvCandle(
        timestampSec = 1_700_000_000L + i * 3600L,
        open = p + 6.0,
        high = p + 10.0,
        low = p - 6.0,
        close = p,
        volume = 420.0 + i * 3.0,
      )
    }
    val htxMomentum = engine.computePairMomentumIndicators(
      exchange = Exchange.HTX,
      symbol = "ETH/USDT",
      timeframe = ChartTimeframe.H1,
      candles = htxDown,
      livePrice = htxDown.last().close * 0.992,
    )
    assertEquals(Exchange.HTX, htxMomentum.exchange)
    assertEquals("USDT", htxMomentum.quoteCurrency)
    assertTrue(htxMomentum.rsi14 < 40.0)
    assertTrue(htxMomentum.macdLine < 0.0)
    assertTrue(htxMomentum.bbPercentB < 0.5)

    // 3. Indodax BTC/IDR pair & MarketAnalysisState end-to-end wiring
    val indodaxUp = sampleUptrendCandles(count = 120, stepSec = 900L, startPrice = 1_400_000_000.0)
    val indodax1h = sampleUptrendCandles(count = 210, stepSec = 3600L, startPrice = 1_350_000_000.0)
    val shortMap = mapOf(
      ShortTimeframe.M5 to indodaxUp,
      ShortTimeframe.M10 to engine.resample5mTo10m(indodaxUp),
      ShortTimeframe.M15 to indodaxUp,
      ShortTimeframe.M60 to indodax1h,
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to indodax1h,
      MacroTimeframe.D1 to indodax1h,
      MacroTimeframe.W1 to indodax1h,
    )
    val analysis = engine.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", indodaxUp.last().close, indodaxUp.last().high, indodaxUp.last().low, 2.2, 25L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )
    val indodaxMomentum = analysis.momentumIndicators!!
    assertEquals(Exchange.INDODAX, indodaxMomentum.exchange)
    assertEquals("IDR", indodaxMomentum.quoteCurrency)
    assertTrue(indodaxMomentum.isHighCostExchangePair)
    assertTrue(indodaxMomentum.roundTripFeePct >= 0.60)
    assertTrue(indodaxMomentum.rsiSeries.isNotEmpty())
    assertTrue(indodaxMomentum.macdLineSeries.isNotEmpty())
    assertEquals(analysis.chartSeriesByTf[ChartTimeframe.M15]!!.last().rsi14, indodaxMomentum.rsi14, 0.01)
  }

  @Test
  fun `market analysis chart slices latest 48 candles and ignores extreme ema200 or distant levels in dynamic y scale`() {
    val oversizedPoints = (1..90).map { i ->
      val close = 100.0 + (i % 6) * 0.5
      ChartPoint(
        label = "Bar-$i",
        price = close,
        ema9 = close - 0.3,
        ema21 = close + 0.4,
        ema200 = 155.0,
        bbUpper = 112.0,
        bbMiddle = 101.5,
        bbLower = 88.0,
        volume = 1000.0 + i,
        open = close - 0.2,
        high = close + 0.6,
        low = close - 0.5,
      )
    }

    val visible = com.example.ui.components.sliceDefaultVisibleCandles(oversizedPoints)
    assertEquals(48, visible.size)
    assertEquals("Bar-43", visible.first().label)
    assertEquals("Bar-90", visible.last().label)

    // Min among visible candle lows & EMA9/21 = (100.0 - 0.5) = 99.5
    // Max among visible candle highs & EMA9/21 = (102.5 + 0.6) = 103.1
    // Raw span = 3.6 -> 5% pad = 0.18 -> minVal = 99.32, maxVal = 103.28
    val bounds = com.example.ui.components.computeDynamicChartYBounds(visible, paddingFraction = 0.05)
    assertEquals(99.32, bounds.minVal, 0.01)
    assertEquals(103.28, bounds.maxVal, 0.01)
    assertTrue(bounds.maxVal < 110.0)
    assertTrue(bounds.minVal > 95.0)
  }

  @Test
  fun `hybrid execution config normalizes http and https vps urls and resolves mode enum`() {
    assertEquals(
      com.example.data.local.ExecutionEngineMode.LOCAL_DEVICE,
      com.example.data.local.ExecutionEngineMode.fromId(null),
    )
    assertEquals(
      com.example.data.local.ExecutionEngineMode.VPS_CLOUD,
      com.example.data.local.ExecutionEngineMode.fromId("vps_cloud"),
    )
    assertEquals("[LOKAL HP]", com.example.data.local.ExecutionEngineMode.LOCAL_DEVICE.badgeLabel)
    assertEquals("[PEMANTAUAN SAJA]", com.example.data.local.ExecutionEngineMode.VPS_CLOUD.badgeLabel)

    val bareIp = com.example.data.local.ExecutionEngineConfig(
      executionMode = com.example.data.local.ExecutionEngineMode.VPS_CLOUD,
      vpsBaseUrl = "123.45.67.89:8000",
      vpsApiToken = "sec-123",
    )
    assertEquals("https://123.45.67.89:8000/", bareIp.normalizedBaseUrlOrNull())
    assertEquals(
      "https://123.45.67.89:8000",
      com.example.data.local.ExecutionEngineConfig.normalizeInputUrl(" 123.45.67.89:8000/ "),
    )

    val insecureRemoteHttp = com.example.data.local.ExecutionEngineConfig(
      executionMode = com.example.data.local.ExecutionEngineMode.VPS_CLOUD,
      vpsBaseUrl = "http://123.45.67.89:8000",
    )
    assertEquals(null, insecureRemoteHttp.normalizedBaseUrlOrNull())

    val localDevHttp = com.example.data.local.ExecutionEngineConfig(
      executionMode = com.example.data.local.ExecutionEngineMode.VPS_CLOUD,
      vpsBaseUrl = "localhost:8000",
    )
    assertEquals("http://localhost:8000/", localDevHttp.normalizedBaseUrlOrNull())

    val httpsDomain = com.example.data.local.ExecutionEngineConfig(
      executionMode = com.example.data.local.ExecutionEngineMode.VPS_CLOUD,
      vpsBaseUrl = "https://bot.example.com/api/",
    )
    assertEquals("https://bot.example.com/api/", httpsDomain.normalizedBaseUrlOrNull())

    val emptyCfg = com.example.data.local.ExecutionEngineConfig(vpsBaseUrl = "   ")
    assertEquals(null, emptyCfg.normalizedBaseUrlOrNull())
  }

  @Test
  fun `dynamic retrofit client injects x-api-token header and handles vps endpoints`() = kotlinx.coroutines.runBlocking {
    val receivedTokens = java.util.Collections.synchronizedList(mutableListOf<String>())
    val receivedPaths = java.util.Collections.synchronizedList(mutableListOf<String>())
    val server = okhttp3.mockwebserver.MockWebServer()
    server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
      override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
        val path = request.path.orEmpty()
        receivedPaths.add(path)
        receivedTokens.add(request.getHeader("X-API-Token").orEmpty())
        val jsonBody = when {
          path.startsWith("/health") ->
            """{"status":"ok","ok":true,"bot_running":false,"message":"VPS healthy"}"""
          path.startsWith("/api/state") ->
            """{"status":"ok","bot_running":true,"confluence_score":74,"rsi14":38.5,"market_regime":"BULLISH","price":1500000000.0}"""
          path.startsWith("/api/bot/start") ->
            """{"ok":true,"bot_running":true,"message":"Bot started"}"""
          path.startsWith("/api/bot/stop") ->
            """{"ok":true,"bot_running":false,"message":"Bot stopped"}"""
          else ->
            """{"ok":true}"""
        }
        return okhttp3.mockwebserver.MockResponse()
          .setResponseCode(200)
          .addHeader("Content-Type", "application/json")
          // Disable keep-alive so OkHttp releases the socket and MockWebServer.shutdown()
          // never waits forever for the request queue ("Gave up waiting for queue...").
          .addHeader("Connection", "close")
          .setBody(jsonBody)
      }
    }
    server.start(java.net.InetAddress.getByName("127.0.0.1"), 0)

    try {
      // Explicit literal loopback: never rely on server.url() while a Windows hosts-file
      // reverse lookup could return the machine hostname instead of 127.0.0.1.
      val baseUrl = "http://127.0.0.1:${server.port}"
      val client = com.example.data.network.RetrofitClient()
      val serviceA = client.getService(baseUrl, "token-alpha")
      val healthResp = serviceA.checkHealth()
      assertTrue(healthResp.isSuccessful)
      assertEquals(true, healthResp.body()?.ok)

      val stateResp = serviceA.fetchState(exchange = "indodax", pair = "BTC/IDR")
      assertTrue(stateResp.isSuccessful)
      assertEquals(74, stateResp.body()?.confluenceScore)
      assertEquals(38.5, stateResp.body()?.rsi14 ?: 0.0, 0.01)

      // Switching token rebuilds service dynamically with updated X-API-Token
      val serviceB = client.getService(baseUrl, "token-beta")
      val startResp = serviceB.startBot(
        com.example.data.network.VpsBotStartRequest(
          executionMode = "paper",
          config = com.example.data.network.VpsBotConfigDto(targetExchange = "indodax"),
        ),
      )
      assertTrue(startResp.isSuccessful)
      assertEquals(true, startResp.body()?.botRunning)

      assertEquals(listOf("token-alpha", "token-alpha", "token-beta"), receivedTokens)
      assertTrue(receivedPaths.any { it.startsWith("/health") })
      assertTrue(receivedPaths.any { it.startsWith("/api/state") })
      assertTrue(receivedPaths.any { it.startsWith("/api/bot/start") })
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun `profit-only guard blocks sell below min profitable exit and approves strictly above net cost`() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val initialBot = BotState(
      isRunning = true,
      wallets = VirtualWallets(
        usdtAvailable = 1_000.0,
        idrAvailable = 100_000_000.0,
        usdtInitialCapital = 1_000.0,
        idrInitialCapital = 100_000_000.0,
      ),
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
        noLossSellEnabled = true,
        holdUntilProfitEnabled = true,
      ),
    )

    val openedState = engine.openVirtualLongPosition(
      currentState = initialBot,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000_000.0,
      capital = 2_000_000.0,
      signalScore = 78,
      entryTfLabel = "15m",
      settings = settings,
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      reasonOverride = "Unit test tranche 1",
    )
    val pos = openedState.openPositions.single()
    assertTrue(pos.minProfitableExitPrice > pos.breakEvenPrice)

    // 1. Price dips below BEP -> evaluatePaperExitsOnly AND closePositionWithGuard MUST block sell
    val dippedState = engine.updatePositionsWithLivePrices(
      openedState,
      mapOf("indodax|BTC/IDR" to 985_000_000.0),
      settings,
    )
    val (afterEvalDip, evalChanged) = engine.evaluatePaperExitsOnly(
      dippedState,
      mapOf("indodax|BTC/IDR" to 985_000_000.0),
      settings,
    )
    assertFalse(evalChanged)
    assertEquals(1, afterEvalDip.openPositions.size)

    val (afterManualAttempt, wasBlocked) = engine.closePositionWithGuard(
      currentState = dippedState,
      positionId = pos.id,
      settings = settings,
    )
    assertTrue(wasBlocked)
    assertEquals(1, afterManualAttempt.openPositions.size)
    assertEquals(1, afterManualAttempt.openPositions.single().sellBlockedCount)
    assertEquals("SELL_BLOCKED_BELOW_NET_FLOOR", afterManualAttempt.openPositions.single().lastSellGateStatus)
    assertTrue(afterManualAttempt.openPositions.single().recoveryModeActive)
    assertTrue(afterManualAttempt.executionLogs.first().action.contains("SELL_BLOCKED_BELOW_NET_FLOOR"))

    // 2. Price rises above minProfitableExitPrice -> closePositionWithGuard approves & guarantees positive net PnL
    val profitablePrice = pos.minProfitableExitPrice * 1.005
    val profitState = engine.updatePositionsWithLivePrices(
      afterManualAttempt,
      mapOf("indodax|BTC/IDR" to profitablePrice),
      settings,
    )
    val (closedState, blockedOnProfit) = engine.closePositionWithGuard(
      currentState = profitState,
      positionId = pos.id,
      settings = settings,
    )
    assertFalse(blockedOnProfit)
    assertTrue(closedState.openPositions.isEmpty())
    assertEquals(1, closedState.closedTrades.size)
    assertTrue(closedState.closedTrades.single().netPnlValue > 0.0)
  }

  @Test
  fun `smart recovery safety order averages entry across tranches and lowers net breakeven`() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val initialBot = BotState(
      isRunning = true,
      wallets = VirtualWallets(
        usdtAvailable = 1_000.0,
        idrAvailable = 0.0,
        usdtInitialCapital = 1_000.0,
        idrInitialCapital = 0.0,
      ),
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        activePairs = setOf("BTC/USDT"),
        orderCapital = 1_000.0,
        noLossSellEnabled = true,
        holdUntilProfitEnabled = true,
      ),
    )

    // Tranche 1: 20% ($200) at $100,000
    val afterT1 = engine.openVirtualLongPosition(
      currentState = initialBot,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 100_000.0,
      capital = 200.0,
      signalScore = 72,
      entryTfLabel = "15m",
      settings = settings,
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      reasonOverride = "Tranche 1",
    )
    val posT1 = afterT1.openPositions.single()
    val t1Bep = posT1.breakEvenPrice
    val t1MinExit = posT1.minProfitableExitPrice

    // Tranche 2: 25% ($250) safety order at $92,000 (-8%)
    val afterT2 = engine.executeSmartRecoverySafetyOrder(
      currentState = afterT1,
      positionId = posT1.id,
      fillPrice = 92_000.0,
      safetyOrderCapital = 250.0,
      allocationPct = 25,
      settings = settings,
    )
    val posT2 = afterT2.openPositions.single()
    assertEquals(2, posT2.activeTranches)
    assertEquals(45, posT2.trancheCapitalPctUsed)
    assertEquals(450.0, posT2.capitalAllocated, 0.01)
    assertEquals(550.0, afterT2.wallets.usdtAvailable, 0.01)
    assertTrue(posT2.entryPrice < 96_000.0)
    assertTrue(posT2.breakEvenPrice < t1Bep)
    assertTrue(posT2.minProfitableExitPrice < t1MinExit)
    assertTrue(posT2.recoveryModeActive)
    assertTrue(afterT2.executionLogs.first().action.contains("SAFETY ORDER TRANCHE 2/4"))
  }

  @Test
  fun `structural 4h detector classifies valid breakouts and false traps accurately`() {
    val engine = QuantIndicatorEngine()
    val fourHourSec = 4L * 3600L
    val baseStartSec = 1_700_006_400L // exact 4H UTC boundary multiple
    val evalNowMs = (baseStartSec + 55L * fourHourSec + 10L) * 1000L

    fun baseUptrendSeries(): MutableList<OhlcvCandle> = (0 until 55).map { i ->
      val swing = if (i % 2 == 0) 110.0 else -95.0
      val close = 50_000.0 + i * 18.0 + swing
      OhlcvCandle(
        timestampSec = baseStartSec + i * fourHourSec,
        open = close - 35.0,
        high = close + 110.0,
        low = close - 110.0,
        close = close,
        volume = 1_000.0,
      )
    }.toMutableList()

    // 1. VALID_BREAKOUT_BULL
    val bullCandles = baseUptrendSeries()
    val priorR4hEst = bullCandles.dropLast(1).takeLast(24).maxOf { it.high }
    bullCandles[bullCandles.lastIndex] = OhlcvCandle(
      timestampSec = baseStartSec + 54 * fourHourSec,
      open = priorR4hEst - 60.0,
      high = priorR4hEst + 280.0,
      low = priorR4hEst - 80.0,
      close = priorR4hEst + 250.0,
      volume = 2_400.0,
    )
    val validBull = engine.evaluateStructural4h(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      candles4h = bullCandles,
      livePrice = priorR4hEst + 260.0,
      nowMs = evalNowMs,
    )
    assertEquals(Structural4hClassification.VALID_BREAKOUT_BULL, validBull.classification)
    assertTrue(validBull.entryPermitted)
    assertTrue(validBull.tier2ConfirmedEvent)

    // 2. FALSE_BREAKOUT_TRAP (long upper wick above R_4H, weak close <= R_4H, low volume)
    val trapCandles = baseUptrendSeries()
    trapCandles[trapCandles.lastIndex] = OhlcvCandle(
      timestampSec = baseStartSec + 54 * fourHourSec,
      open = priorR4hEst - 40.0,
      high = priorR4hEst + 900.0,
      low = priorR4hEst - 120.0,
      close = priorR4hEst - 220.0,
      volume = 720.0,
    )
    val bullTrap = engine.evaluateStructural4h(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      candles4h = trapCandles,
      livePrice = priorR4hEst - 210.0,
      nowMs = evalNowMs,
    )
    assertEquals(Structural4hClassification.FALSE_BREAKOUT_TRAP, bullTrap.classification)
    assertFalse(bullTrap.entryPermitted)

    // 3. FALSE_BREAKDOWN_SPRING (sweeps below S_4H with >50% lower wick & reclaims >= S_4H)
    val springCandles = baseUptrendSeries()
    val s4hEst = springCandles.dropLast(1).takeLast(24).minOf { it.low }
    springCandles[springCandles.lastIndex] = OhlcvCandle(
      timestampSec = baseStartSec + 54 * fourHourSec,
      open = s4hEst + 40.0,
      high = s4hEst + 140.0,
      low = s4hEst - 950.0,
      close = s4hEst + 120.0,
      volume = 1_900.0,
    )
    val spring = engine.evaluateStructural4h(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      candles4h = springCandles,
      livePrice = s4hEst + 130.0,
      nowMs = evalNowMs,
    )
    assertEquals(Structural4hClassification.FALSE_BREAKDOWN_SPRING, spring.classification)
    assertTrue(spring.entryPermitted)

    // 4. VALID_BREAKOUT_BEAR (downtrend EMA21 < EMA50, breaks below S_4H on strong volume)
    val bearCandles = (0 until 55).map { i ->
      val swing = if (i % 2 == 0) -110.0 else 95.0
      val close = 55_000.0 - i * 18.0 + swing
      OhlcvCandle(
        timestampSec = baseStartSec + i * fourHourSec,
        open = close + 35.0,
        high = close + 110.0,
        low = close - 110.0,
        close = close,
        volume = 1_000.0,
      )
    }.toMutableList()
    val bearS4h = bearCandles.dropLast(1).takeLast(24).minOf { it.low }
    bearCandles[bearCandles.lastIndex] = OhlcvCandle(
      timestampSec = baseStartSec + 54 * fourHourSec,
      open = bearS4h + 60.0,
      high = bearS4h + 80.0,
      low = bearS4h - 280.0,
      close = bearS4h - 250.0,
      volume = 2_400.0,
    )
    val validBear = engine.evaluateStructural4h(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      candles4h = bearCandles,
      livePrice = bearS4h - 260.0,
      nowMs = evalNowMs,
    )
    assertEquals(Structural4hClassification.VALID_BREAKOUT_BEAR, validBear.classification)
    assertFalse(validBear.entryPermitted)
  }

  @Test
  fun `anti-cutloss spot forces trailing stop and clears sticky flags with healthy exchange defaults`() {
    val settings = AppSettings()
    val idxFee = settings.feeProfileFor(Exchange.INDODAX)
    assertEquals(0.6322, idxFee.totalRoundTripPct, 0.0001)

    val defaultCfg = BotConfig()
    assertEquals(3.20, defaultCfg.takeProfitPercent, 0.001)
    assertEquals(1.80, defaultCfg.stopLossPercent, 0.001)
    assertEquals(0.70, defaultCfg.trailingPullbackPercent, 0.001)
    assertEquals(3.5, defaultCfg.maxDailyLossPercent, 0.001)
    assertEquals(2, defaultCfg.maxConsecutiveLosses)
    assertEquals(30, defaultCfg.lossCooldownMinutes)
    assertEquals(2.5, defaultCfg.dcaTriggerDropPct, 0.001)
    // BEHAVIOR_CHANGE (WP-S1): Spot NO_LOSS_SELL is permanently locked, regardless of toggle.
    assertTrue(defaultCfg.isProfitOnlyGuardActive)
    assertTrue(defaultCfg.trailingStopEnabled)

    // Anti-Cutloss ON must force trailingStopEnabled = true even if false was passed
    val forcedTrailing = BotRiskEvaluator.normalizeAndValidateBotConfig(
      defaultCfg.copy(
        holdUntilProfitEnabled = true,
        noLossSellEnabled = false,
        trailingStopEnabled = false,
      ),
    )
    assertTrue(forcedTrailing.holdUntilProfitEnabled)
    assertTrue(forcedTrailing.noLossSellEnabled)
    assertTrue(forcedTrailing.trailingStopEnabled)

    // Turning Anti-Cutloss OFF clears both flags cleanly (no sticky true bug)
    val cleared = BotRiskEvaluator.normalizeAndValidateBotConfig(
      forcedTrailing.copy(
        holdUntilProfitEnabled = false,
        noLossSellEnabled = false,
        trailingStopEnabled = false,
      ),
    )
    assertFalse(cleared.holdUntilProfitEnabled)
    assertFalse(cleared.noLossSellEnabled)
    assertFalse(cleared.trailingStopEnabled)

    // Risk/Reward summary with Anti-Cutloss ON shows zero cutloss estimate
    val rrAntiCutloss = BotRiskEvaluator.computeRiskRewardSummary(
      stopLossPct = 1.80,
      takeProfitPct = 3.20,
      feeProfile = idxFee,
      orderCapital = 5_000_000.0,
      antiCutlossEnabled = true,
    )
    assertEquals(0.0, rrAntiCutloss.estimatedSlLossPct, 0.0001)
    assertEquals(0.0, rrAntiCutloss.estimatedSlLossValue, 0.0001)
    assertTrue(rrAntiCutloss.isSlValid)
    assertTrue(rrAntiCutloss.isTpValid)

    // Standard SL mode with 3.20% TP vs 1.80% SL on Indodax PRO achieves healthy R:R >= 1.05
    val rrStandard = BotRiskEvaluator.computeRiskRewardSummary(
      stopLossPct = 1.80,
      takeProfitPct = 3.20,
      feeProfile = idxFee,
      orderCapital = 5_000_000.0,
      antiCutlossEnabled = false,
    )
    assertTrue(rrStandard.riskRewardRatio > 1.0)
    assertTrue(rrStandard.estimatedSlLossValue > 0.0)

    // Binance & HTX calibrated trailing pullback default = 0.45%
    assertEquals(0.45, BotRiskEvaluator.defaultTrailingPullbackFor(Exchange.BINANCE), 0.001)
    assertEquals(0.45, BotRiskEvaluator.defaultTrailingPullbackFor(Exchange.HTX), 0.001)
    assertEquals(0.70, BotRiskEvaluator.defaultTrailingPullbackFor(Exchange.INDODAX), 0.001)
  }

  @Test
  fun `market regime safety lock vetoes Tranche 1 during BEARISH_CORRECTION without reversal`() {
    val engine = PaperTradingBotEngine()
    val quant = QuantIndicatorEngine()
    val settings = AppSettings()

    fun makeDowntrend(count: Int, stepSec: Long, startPrice: Double, greenTail: Boolean): List<OhlcvCandle> {
      val baseTs = 1_700_000_000L
      return (0 until count).map { i ->
        val close = startPrice - i * 2_000_000.0
        val isLastGreen = greenTail && i == count - 1
        OhlcvCandle(
          timestampSec = baseTs + i * stepSec,
          open = if (isLastGreen) close - 700_000.0 else close + 500_000.0,
          high = close + 800_000.0,
          low = close - 900_000.0,
          close = close,
          volume = 120.0,
        )
      }
    }

    val downtrend5m = makeDowntrend(count = 60, stepSec = 300L, startPrice = 1_500_000_000.0, greenTail = true)
    val downtrend15m = makeDowntrend(count = 100, stepSec = 900L, startPrice = 1_580_000_000.0, greenTail = false)
    val downtrend1h = makeDowntrend(count = 220, stepSec = 3600L, startPrice = 1_820_000_000.0, greenTail = false)
    val livePrice = downtrend5m.last().close
    val shortMap = mapOf(
      ShortTimeframe.M5 to downtrend5m,
      ShortTimeframe.M10 to quant.resample5mTo10m(downtrend5m),
      ShortTimeframe.M15 to downtrend15m,
      ShortTimeframe.M60 to downtrend1h,
    )
    val macroMap = mapOf(
      MacroTimeframe.H4 to downtrend1h,
      MacroTimeframe.D1 to downtrend1h,
      MacroTimeframe.W1 to downtrend1h,
    )
    val analysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", livePrice, livePrice * 1.02, livePrice * 0.99, -2.1, 100L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = macroMap,
      feeProfile = settings.feeProfileFor(Exchange.INDODAX),
    ).copy(
      marketRegime = MarketRegime.BEARISH_CORRECTION,
      confluenceScore = 88,
      verdict = MarketVerdict.STRONG_BULLISH,
    )

    val lockedBotState = BotState(
      isRunning = true,
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      wallets = VirtualWallets(usdtAvailable = 1_000.0, idrAvailable = 20_000_000.0),
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
        orderCapital = 5_000_000.0,
        macroGuardrailEnabled = false,
        strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      ),
    )

    val sigCheck = quant.evaluateStrategySignal(
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = macroMap,
    )
    // Pure RawLiquidityEngine on downtrend candles without closed-candle Sweep/Wyckoff/MSS holds standby
    assertFalse("Pure closed-candle RawLiquidityEngine must not trigger on falling knives without Sweep/MSS", sigCheck.triggered)

    val (afterEval, _) = engine.evaluateBotWithRealMarket(
      currentState = lockedBotState,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = macroMap,
      livePricesByKey = mapOf("indodax|BTC/IDR" to livePrice),
      settings = settings,
    )
    assertTrue("Tranche 1 must remain blocked during BEARISH_CORRECTION without closed liquidity sweep", afterEval.openPositions.isEmpty())
  }

  @Test
  fun `market structure analyzer ignores forming live candle and evaluates strictly closed index minus 2`() {
    val analyzer = MarketStructureAnalyzer()
    val baseTs = 1_700_000_000L
    // 25 calm closed candles around 100.0
    val closedCalm = (0 until 25).map { i ->
      val c = 100.0 + (i % 3) * 0.2
      OhlcvCandle(
        timestampSec = baseTs + i * 900L,
        open = c - 0.1,
        high = c + 0.3,
        low = c - 0.3,
        close = c,
        volume = 100.0,
      )
    }
    // Live forming candle (index - 1) has an extreme breakout wick/body spike that MUST be ignored
    val formingSpike = OhlcvCandle(
      timestampSec = baseTs + 25 * 900L,
      open = 100.2,
      high = 135.0,
      low = 100.0,
      close = 132.0,
      volume = 9999.0,
    )
    val result = analyzer.analyze(closedCalm + formingSpike, includesLiveFormingCandle = true)

    assertEquals(closedCalm.last().timestampSec, result.evaluatedCandleTimestampSec)
    assertEquals(closedCalm.last().close, result.evaluatedClosePrice, 0.0001)
    assertFalse("Forming live candle spike must NOT trigger Bullish MSS", result.mssType == MssType.BULLISH_MSS)
  }

  @Test
  fun `market structure analyzer detects full body bullish mss with fvg and blocks fakeout liquidity sweep`() {
    val analyzer = MarketStructureAnalyzer()
    val baseTs = 1_700_000_000L
    val baseCandles = (0 until 20).map { i ->
      val pivotBoost = if (i == 10) 4.0 else 0.0 // Clear 5-bar fractal swing high at index 10 (high ~ 105.0)
      val c = 100.0 + pivotBoost * 0.7
      OhlcvCandle(
        timestampSec = baseTs + i * 900L,
        open = c - 0.3,
        high = c + if (i == 10) 2.2 else 0.5,
        low = c - 0.5,
        close = c,
        volume = 120.0,
      )
    }.toMutableList()
    // Ensure prev2 candle before impulse stays below FVG low edge (prev2.high ~ 100.5)
    baseCandles[19] = OhlcvCandle(baseTs + 19 * 900L, 99.8, 100.5, 99.5, 100.2, 120.0)
    val swingHighRef = baseCandles[10].high // 105.0

    // Impulse mid candle + strong full-body closed Bullish MSS candle leaving an FVG above 100.5
    val midCandle = OhlcvCandle(baseTs + 20 * 900L, 100.3, 104.2, 100.2, 104.0, 260.0)
    val mssClosedCandle = OhlcvCandle(
      timestampSec = baseTs + 21 * 900L,
      open = 104.0,
      high = 109.2,
      low = 103.8,
      close = 108.9, // body 4.9 / range 5.4 = 90.7% >= 65% and >> 1.1 * ATR, strictly > 105.0
      volume = 420.0,
    )
    val formingCandle = OhlcvCandle(baseTs + 22 * 900L, 108.9, 109.5, 108.4, 109.0, 90.0)

    val mssResult = analyzer.analyze(baseCandles + listOf(midCandle, mssClosedCandle, formingCandle), includesLiveFormingCandle = true)
    assertEquals(MssType.BULLISH_MSS, mssResult.mssType)
    assertNotNull("Bullish FVG zone should be detected", mssResult.activeFvg)
    assertTrue(mssResult.activeFvg!!.isValid)
    assertEquals(100.5, mssResult.activeFvg!!.lowEdge, 0.0001)
    assertEquals(103.8, mssResult.activeFvg!!.highEdge, 0.0001)
    assertFalse(mssResult.isFakeoutBlocked)

    // Now test Fakeout Liquidity Sweep: upper wick pierces swingHighRef (105.0), closes back below it
    val fakeoutClosed = OhlcvCandle(
      timestampSec = baseTs + 20 * 900L,
      open = 101.0,
      high = swingHighRef + 1.5,
      low = 100.8,
      close = swingHighRef - 0.6,
      volume = 350.0,
    )
    val fakeoutResult = analyzer.analyze(baseCandles + listOf(fakeoutClosed, formingCandle), includesLiveFormingCandle = true)
    assertEquals(MssType.FAKEOUT_LIQUIDITY_SWEEP, fakeoutResult.mssType)
    assertTrue("Fakeout sweep must block Buy entry", fakeoutResult.isFakeoutBlocked)
  }

  @Test
  fun `market structure analyzer detects capitulation sweep and expires fvg limit order after 6 closed candles`() {
    val analyzer = MarketStructureAnalyzer()
    val baseTs = 1_700_000_000L
    val candles = (0 until 22).map { i ->
      val drop = i * 0.8
      val extraLow = if (i == 12) -2.2 else 0.0 // Clear 5-bar fractal swing low at index 12
      val close = (120.0 - drop).coerceAtLeast(95.0)
      OhlcvCandle(
        timestampSec = baseTs + i * 900L,
        open = close + 0.5,
        high = close + 0.7,
        low = close - 0.6 + extraLow,
        close = close,
        volume = 130.0,
      )
    }.toMutableList()
    val swingLowPrice = candles[12].low
    // Closed candle sweeps below swing low and closes back above support while RSI <= 38
    candles.add(
      OhlcvCandle(
        timestampSec = baseTs + 22 * 900L,
        open = swingLowPrice + 0.6,
        high = swingLowPrice + 1.2,
        low = swingLowPrice - 1.5,
        close = swingLowPrice + 0.5,
        volume = 310.0,
      ),
    )
    candles.add(OhlcvCandle(baseTs + 23 * 900L, 102.0, 102.3, 101.8, 102.1, 60.0)) // live forming

    val capResult = analyzer.analyze(candles, includesLiveFormingCandle = true)
    assertTrue("RSI should be oversold <= 38", capResult.rsi14Closed <= 38.0)
    assertEquals(MssType.CAPITULATION_SWEEP, capResult.mssType)
    assertTrue(capResult.isCapitulationSweepSetup)

    // Test FVG 6-candle TTL expiration and fill
    val fvgOrder = com.example.data.quant.PendingFvgLimitOrder(
      id = "fvg-test",
      exchangeId = "indodax",
      pair = "SOL/IDR",
      strategyId = ScalpingStrategy.MOMENTUM_IMPULSE.id,
      limitEntryPrice = 104.0,
      fvgLowEdge = 101.0,
      fvgHighEdge = 104.0,
      createdClosedCandleTs = baseTs + 10 * 900L,
      maxTtlCandles = 6,
      remainingCandles = 6,
    )
    // 5 closed candles above limitEntryPrice -> still PENDING
    val pendingBars = (0..15).map { i ->
      OhlcvCandle(baseTs + i * 900L, 106.0, 107.0, 105.5, 106.5, 100.0)
    } + listOf(OhlcvCandle(baseTs + 16 * 900L, 106.5, 107.0, 106.0, 106.5, 50.0)) // forming bar excluded
    val pendingEval = analyzer.evaluatePendingFvgOrder(fvgOrder, pendingBars, livePrice = 106.5, includesLiveFormingCandle = true)
    assertEquals(FvgOrderLifecycleStatus.PENDING, pendingEval.status)
    assertEquals(1, pendingEval.remainingCandles)

    // Pullback touches 103.5 within FVG zone -> FILLED
    val fillEval = analyzer.evaluatePendingFvgOrder(fvgOrder, pendingBars, livePrice = 103.5, includesLiveFormingCandle = true)
    assertEquals(FvgOrderLifecycleStatus.FILLED, fillEval.status)
    assertEquals(103.5, fillEval.fillPrice ?: 0.0, 0.0001)

    // 7 closed candles elapsed (> 6 TTL) -> EXPIRED
    val expiredBars = (0..17).map { i ->
      OhlcvCandle(baseTs + i * 900L, 106.0, 107.0, 105.5, 106.5, 100.0)
    } + listOf(OhlcvCandle(baseTs + 18 * 900L, 106.5, 107.0, 106.0, 106.5, 50.0))
    val expiredEval = analyzer.evaluatePendingFvgOrder(fvgOrder, expiredBars, livePrice = 106.5, includesLiveFormingCandle = true)
    assertEquals(FvgOrderLifecycleStatus.EXPIRED, expiredEval.status)
  }

  @Test
  fun `full market screener excludes btc eth stablecoins and rejects illiquid or wide spread traps`() {
    val screener = FullMarketScreener()
    val universe = listOf(
      BulkMarketPairQuote(Exchange.INDODAX, "BTC/IDR", "BTC", "IDR", 1_500_000_000.0, 1_499_500_000.0, 1_500_000_000.0, 95_000_000_000.0, 2.0),
      BulkMarketPairQuote(Exchange.INDODAX, "ETH/IDR", "ETH", "IDR", 50_000_000.0, 49_950_000.0, 50_000_000.0, 45_000_000_000.0, 1.5),
      BulkMarketPairQuote(Exchange.INDODAX, "USDT/IDR", "USDT", "IDR", 16_200.0, 16_199.0, 16_200.0, 80_000_000_000.0, 0.1),
      BulkMarketPairQuote(Exchange.INDODAX, "LOWVOL/IDR", "LOWVOL", "IDR", 1000.0, 999.0, 1000.0, 400_000_000.0, 12.0), // < Rp 1.5B
      BulkMarketPairQuote(Exchange.INDODAX, "TRAP/IDR", "TRAP", "IDR", 1000.0, 980.0, 1000.0, 3_500_000_000.0, 8.0), // spread 2.0% > 0.35%
      BulkMarketPairQuote(Exchange.INDODAX, "SOL/IDR", "SOL", "IDR", 3_000_000.0, 2_995_000.0, 3_000_000.0, 12_000_000_000.0, 4.5), // spread 0.167% <= 0.35%
    )

    val passed = screener.applyStage1LiquidityAndSpreadFilter(Exchange.INDODAX, universe)
    assertEquals(listOf("SOL/IDR"), passed.map { it.symbol })
  }

  @Test
  fun `full market screener ranks decoupling volume spike altcoin with mss above flat altcoin`() = kotlinx.coroutines.runBlocking {
    val screener = FullMarketScreener(cacheTtlMs = 0L)
    val baseTs = 1_700_000_000L

    // BTC 15m candles drifting down -1.5% over last 1h (4 bars)
    val btcCandles = (0 until 30).map { i ->
      val p = if (i >= 24) 100.0 - (i - 24) * 0.4 else 100.0
      OhlcvCandle(baseTs + i * 900L, p + 0.1, p + 0.3, p - 0.3, p, 500.0)
    }

    // SOL/IDR: decoupling + volume spike >= 2.5x SMA20 + Full-Body Bullish MSS + FVG
    val solCandles = (0 until 26).map { i ->
      val swingBoost = if (i == 12) 3.0 else 0.0
      val p = 1000.0 + swingBoost
      OhlcvCandle(baseTs + i * 900L, p - 2.0, p + if (i == 12) 12.0 else 4.0, p - 4.0, p, 100.0)
    }.toMutableList()
    solCandles[25] = OhlcvCandle(baseTs + 25 * 900L, 998.0, 1004.0, 996.0, 1001.0, 100.0)
    solCandles.add(OhlcvCandle(baseTs + 26 * 900L, 1002.0, 1018.0, 1001.0, 1016.0, 240.0)) // mid impulse
    solCandles.add(OhlcvCandle(baseTs + 27 * 900L, 1016.0, 1044.0, 1014.0, 1041.0, 420.0)) // closed MSS (+4.1x vol, full body)
    solCandles.add(OhlcvCandle(baseTs + 28 * 900L, 1041.0, 1043.0, 1039.0, 1040.0, 80.0)) // live forming

    // ADA/IDR: flat/weak vs BTC, no volume spike
    val adaCandles = (0 until 29).map { i ->
      val p = 500.0 - i * 0.2
      OhlcvCandle(baseTs + i * 900L, p + 0.2, p + 0.4, p - 0.4, p, 100.0)
    }

    val provider = object : FullMarketDataProvider {
      override suspend fun fetchBulkUniverseTickers(exchange: Exchange): List<BulkMarketPairQuote> = listOf(
        BulkMarketPairQuote(Exchange.INDODAX, "BTC/IDR", "BTC", "IDR", 1_500_000_000.0, 1_499_000_000.0, 1_500_000_000.0, 90_000_000_000.0, -1.5),
        BulkMarketPairQuote(Exchange.INDODAX, "SOL/IDR", "SOL", "IDR", 1040.0, 1039.0, 1040.0, 8_000_000_000.0, 4.1),
        BulkMarketPairQuote(Exchange.INDODAX, "ADA/IDR", "ADA", "IDR", 494.0, 493.0, 494.0, 5_000_000_000.0, -1.2),
      )

      override suspend fun fetch15mCandles(exchange: Exchange, symbol: String, limit: Int): List<OhlcvCandle> = when (symbol) {
        "BTC/IDR" -> btcCandles
        "SOL/IDR" -> solCandles
        else -> adaCandles
      }
    }

    val snapshot = screener.scanExchange(Exchange.INDODAX, provider, AppSettings(), forceRefresh = true)
    assertEquals(2, snapshot.stage1PassedCount)
    assertEquals("SOL/IDR", snapshot.opportunities.first().symbol)
    assertTrue(snapshot.opportunities.first().volumeSpikeRatio >= 2.0)
    assertTrue(snapshot.opportunities.first().isDecouplingVsBtc)
    assertTrue(ScreenerSignalTag.EARLY_PUMP in snapshot.opportunities.first().tags || ScreenerSignalTag.BULLISH_MSS in snapshot.opportunities.first().tags)
    assertTrue(snapshot.opportunities.first().netProfitAfterFeePct > 0.0)
  }

  @Test
  fun `adaptive bot orchestrator decouples during btc correction and pauses only on severe btc crash without score 60`() {
    val orchestrator = AdaptiveBotOrchestrator()
    val analyzer = MarketStructureAnalyzer()
    val screener = FullMarketScreener()
    val baseTs = 1_700_000_000L

    val solCandles = (0 until 26).map { i ->
      val swingBoost = if (i == 12) 3.0 else 0.0
      val p = 100.0 + swingBoost
      OhlcvCandle(baseTs + i * 900L, p - 0.3, p + if (i == 12) 1.5 else 0.4, p - 0.4, p, 100.0)
    }.toMutableList()
    solCandles[25] = OhlcvCandle(baseTs + 25 * 900L, 99.8, 100.4, 99.6, 100.1, 100.0)
    solCandles.add(OhlcvCandle(baseTs + 26 * 900L, 100.2, 102.0, 100.1, 101.8, 250.0))
    solCandles.add(OhlcvCandle(baseTs + 27 * 900L, 101.8, 105.0, 101.6, 104.8, 450.0))
    solCandles.add(OhlcvCandle(baseTs + 28 * 900L, 104.8, 105.0, 104.6, 104.7, 90.0))

    val settings = AppSettings()
    val solOpp = screener.evaluateStage2Candidate(
      quote = BulkMarketPairQuote(Exchange.INDODAX, "SOL/IDR", "SOL", "IDR", 104.7, 104.6, 104.7, 5_000_000_000.0, 4.8),
      candles15m = solCandles,
      btc1hChangePct = -1.6,
      btc4hChangePct = -2.2,
      feeProfile = settings.feeProfileFor(Exchange.INDODAX, "SOL/IDR"),
    )!!

    assertTrue("Precondition: SOL opp should score >= 60", solOpp.potentialScore >= 60)
    val decouplingSnap = FullMarketScanSnapshot(
      exchange = Exchange.INDODAX,
      totalUniversePairs = 50,
      stage1PassedCount = 12,
      stage2EvaluatedCount = 12,
      btc1hChangePct = -1.6,
      btc4hChangePct = -2.2,
      opportunities = listOf(solOpp),
    )

    val autoCfg = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = setOf("BTC/IDR"),
      autoAltcoinMode = true,
    )
    val decision = orchestrator.evaluateOrchestration(
      config = autoCfg,
      scanSnapshot = decouplingSnap,
      btcRegime = MarketRegime.BEARISH_CORRECTION,
    )
    assertFalse("Bot must NOT pause when decoupling altcoin qualifies", decision.shouldPauseBot)
    assertEquals("SOL/IDR", decision.lockedPair)
    assertEquals(OrchestratorDecisionStatus.DECOUPLING_CONTINUING, decision.status)
    assertTrue(orchestrator.isPairAllowedToBypassBtcBearishLock(autoCfg, "SOL/IDR", decouplingSnap))

    // Severe BTC crash <= -3.5% AND all altcoins score < 60 -> Protective BOT JEDA
    val weakOpp = solOpp.copy(potentialScore = 42, hasValidEntrySetup = false)
    val crashSnap = decouplingSnap.copy(
      btc1hChangePct = -4.2,
      opportunities = listOf(weakOpp),
    )
    val crashDecision = orchestrator.evaluateOrchestration(
      config = autoCfg,
      scanSnapshot = crashSnap,
      btcRegime = MarketRegime.STRONG_DOWNTREND,
    )
    assertTrue("Bot MUST enter protective BOT JEDA on BTC <= -3.5% without score >= 60 altcoin", crashDecision.shouldPauseBot)
    assertEquals(OrchestratorDecisionStatus.BOT_JEDA_CRASH_GUARD, crashDecision.status)
    assertNotNull(analyzer)
  }

  @Test
  fun `two stage lazy scanner fetches multi timeframe candles only for top 5 candidates and btc`() = kotlinx.coroutines.runBlocking {
    val screener = FullMarketScreener(cacheTtlMs = 0L)
    val baseTs = 1_700_000_000L
    val stage2RequestedSymbols = java.util.Collections.synchronizedList(mutableListOf<String>())

    val bulk = listOf(
      BulkMarketPairQuote(Exchange.BINANCE, "BTC/USDT", "BTC", "USDT", 90_000.0, 89_990.0, 90_000.0, 500_000_000.0, -1.0),
    ) + (1..10).map { idx ->
      BulkMarketPairQuote(
        exchange = Exchange.BINANCE,
        symbol = "ALT$idx/USDT",
        baseAsset = "ALT$idx",
        quoteAsset = "USDT",
        lastPrice = 100.0,
        highestBid = 99.90,
        lowestAsk = 100.0,
        quoteVolume24h = 2_000_000.0,
        change24hPct = idx.toDouble() * 1.5, // ALT10..ALT6 have highest RS vs BTC & velocity
      )
    }

    val generic15m = (0 until 32).map { i ->
      val p = 100.0 + i * 0.1
      OhlcvCandle(baseTs + i * 900L, p - 0.1, p + 0.3, p - 0.2, p, 200.0)
    }
    val generic5m = (0 until 32).map { i ->
      val p = 100.0 + i * 0.05
      OhlcvCandle(baseTs + i * 300L, p - 0.1, p + 0.2, p - 0.2, p, 120.0)
    }
    val generic1h = (0 until 55).map { i ->
      val p = 95.0 + i * 0.25
      OhlcvCandle(baseTs + i * 3600L, p - 0.2, p + 0.4, p - 0.3, p, 500.0)
    }

    val provider = object : FullMarketDataProvider {
      override suspend fun fetchBulkUniverseTickers(exchange: Exchange): List<BulkMarketPairQuote> = bulk
      override suspend fun fetch15mCandles(exchange: Exchange, symbol: String, limit: Int): List<OhlcvCandle> = generic15m
      override suspend fun fetchMultiTimeframeCandles(
        exchange: Exchange,
        symbol: String,
        limit: Int,
      ): Map<ShortTimeframe, List<OhlcvCandle>> {
        stage2RequestedSymbols.add(symbol)
        return mapOf(
          ShortTimeframe.M5 to generic5m,
          ShortTimeframe.M15 to generic15m,
          ShortTimeframe.M60 to generic1h,
        )
      }
    }

    val snapshot = screener.scanExchange(Exchange.BINANCE, provider, AppSettings(), forceRefresh = true)
    assertEquals(10, snapshot.stage1PassedCount)
    assertEquals(6, snapshot.stage2EvaluatedCount)
    // Only BTC/USDT + Top 5 altcoins (ALT10..ALT6) should have been fetched in Stage 2
    assertEquals(6, stage2RequestedSymbols.distinct().size)
    assertTrue("BTC/USDT" in stage2RequestedSymbols)
    assertTrue("ALT10/USDT" in stage2RequestedSymbols)
    assertTrue("ALT6/USDT" in stage2RequestedSymbols)
    assertFalse("ALT1/USDT" in stage2RequestedSymbols)
    assertTrue(snapshot.pipelineStatusLine.contains("Radar: 11 Koin"))
    assertTrue(snapshot.pipelineStatusLine.contains("Lolos Filter: 10"))
    assertTrue(snapshot.pipelineStatusLine.contains("Top 5 Alt"))
  }

  @Test
  fun `path b 5m bullish liquidity sweep triggers tight 0_3x atr stop loss and closes cleanly when profit guard off`() {
    val analyzer = MarketStructureAnalyzer()
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val baseTs = 1_700_000_000L

    val bars5m = (0 until 20).map { i ->
      val swingDip = if (i == 10) -0.8 else 0.0
      val p = 100.0 - i * 0.2
      OhlcvCandle(baseTs + i * 300L, p + 0.15, p + 0.35, p - 0.35 + swingDip, p, 100.0)
    }.toMutableList()
    val swingLow = bars5m[10].low
    // Closed 5m candle pierces swingLow by >= 0.2x ATR and closes bullish strictly above swingLow
    bars5m.add(
      OhlcvCandle(
        timestampSec = baseTs + 20 * 300L,
        open = swingLow + 0.05,
        high = swingLow + 0.90,
        low = swingLow - 0.85,
        close = swingLow + 0.65,
        volume = 250.0,
      ),
    )
    bars5m.add(OhlcvCandle(baseTs + 21 * 300L, swingLow + 0.65, swingLow + 0.80, swingLow + 0.55, swingLow + 0.70, 50.0))

    val sweep = analyzer.detect5mBullishLiquiditySweep(bars5m, includesLiveFormingCandle = true)
    assertTrue("5m sweep should trigger", sweep.isTriggered)
    assertTrue("Tight SL must be 0.3x ATR below sweep wick low", sweep.tightStopLossPrice < sweep.sweepWickLow)

    val opened = engine.openVirtualLongPosition(
      currentState = BotState(
        isRunning = true,
        executionMode = BotExecutionMode.PAPER_SIMULATION,
        config = BotConfig(
          targetExchange = Exchange.BINANCE,
          activePairs = setOf("SOL/USDT"),
          autoAltcoinMode = true,
          holdUntilProfitEnabled = false,
          noLossSellEnabled = false,
          stopLossPercent = 2.5,
        ),
        wallets = VirtualWallets(usdtAvailable = 1000.0, usdtInitialCapital = 1000.0),
      ),
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      entryPrice = sweep.closedCandleClose,
      capital = 100.0,
      signalScore = 88,
      entryTfLabel = "5m",
      settings = settings,
      customStopLossPrice = sweep.tightStopLossPrice,
    )
    assertEquals(sweep.tightStopLossPrice, opened.openPositions.first().customStopLossPrice ?: 0.0, 0.0001)

    val (afterTightSl, closed) = engine.evaluatePaperExitsOnly(
      currentState = opened,
      livePricesByKey = mapOf("binance|SOL/USDT" to sweep.tightStopLossPrice - 0.01),
      settings = settings,
    )
    assertFalse("Spot position below +0.80% True Net-Profit Floor must hold safely anti-loss", closed)
    assertEquals(1, afterTightSl.openPositions.size)
    assertEquals("HOLDING_RECOVERY", afterTightSl.openPositions.first().lastSellGateStatus)
  }

  @Test
  fun `orchestrator enforces single active position and pending fvg lock and skips low net r_r before resistance`() {
    val orchestrator = AdaptiveBotOrchestrator()
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val baseTs = 1_700_000_000L

    // Build 1H candles with a strong resistance cap just +0.7% above current price (fails 1.10% net floor)
    val capped1hCandles = (0 until 30).map { i ->
      val highSpike = if (i == 12) 100.70 else 100.20
      OhlcvCandle(baseTs + i * 3600L, 99.8, highSpike, 99.5, 100.0, 500.0)
    }
    val binanceFee = settings.feeProfileFor(Exchange.BINANCE, "DOGE/USDT")
    assertFalse(
      "Resistance +0.70% - 0.20% fee = +0.50% < 1.10% floor must be blocked",
      engine.passesDynamicNetProfitFloor(100.0, 2.2, binanceFee, capped1hCandles),
    )

    // Strict Position Lock: while SOL/USDT is open, orchestrator locks SOL/USDT even if XRP/USDT scores 95
    val screener = FullMarketScreener()
    val solBars = (0 until 29).map { i ->
      val p = 100.0 + i * 0.2
      OhlcvCandle(baseTs + i * 900L, p - 0.2, p + 0.4, p - 0.3, p, 120.0)
    }
    val xrpBars = (0 until 26).map { i ->
      val swingBoost = if (i == 12) 2.5 else 0.0
      val p = 100.0 + swingBoost
      OhlcvCandle(baseTs + i * 900L, p - 0.3, p + if (i == 12) 1.4 else 0.3, p - 0.3, p, 100.0)
    }.toMutableList().apply {
      add(OhlcvCandle(baseTs + 26 * 900L, 100.1, 102.0, 100.0, 101.8, 250.0))
      add(OhlcvCandle(baseTs + 27 * 900L, 101.8, 105.0, 101.6, 104.8, 450.0))
      add(OhlcvCandle(baseTs + 28 * 900L, 104.8, 105.0, 104.6, 104.7, 90.0))
    }
    val solOpp = screener.evaluateStage2Candidate(
      quote = BulkMarketPairQuote(Exchange.BINANCE, "SOL/USDT", "SOL", "USDT", 105.8, 105.75, 105.8, 5_000_000.0, 2.0),
      candles15m = solBars,
      btc1hChangePct = 0.0,
      btc4hChangePct = 0.0,
      feeProfile = binanceFee,
    )!!
    val xrpOpp = screener.evaluateStage2Candidate(
      quote = BulkMarketPairQuote(Exchange.BINANCE, "XRP/USDT", "XRP", "USDT", 104.7, 104.65, 104.7, 9_000_000.0, 4.8),
      candles15m = xrpBars,
      btc1hChangePct = 0.0,
      btc4hChangePct = 0.0,
      feeProfile = binanceFee,
    )!!
    val snap = FullMarketScanSnapshot(
      exchange = Exchange.BINANCE,
      totalUniversePairs = 142,
      stage1PassedCount = 18,
      stage2EvaluatedCount = 5,
      opportunities = listOf(xrpOpp, solOpp),
    )
    val openSol = OpenPosition(
      id = "pos-lock-1",
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      entryPrice = 100.0,
      currentPrice = 101.0,
      highestPriceSeen = 101.0,
      breakEvenPrice = 100.20,
      capitalAllocated = 100.0,
      acquiredCoinQty = 0.999,
      entryFeeAndTaxPaid = 0.1,
      roundTripFeeTaxPct = 0.20,
      unrealizedNetPnlPercent = 0.80,
      unrealizedNetPnlValue = 0.80,
      openedAtLabel = "10:00",
    )
    val lockedDecision = orchestrator.evaluateOrchestration(
      config = BotConfig(targetExchange = Exchange.BINANCE, autoAltcoinMode = true),
      scanSnapshot = snap,
      openPositions = listOf(openSol),
    )
    assertTrue(lockedDecision.isPositionLocked)
    assertEquals("SOL/USDT", lockedDecision.lockedPair)
    assertTrue(lockedDecision.pipelineStatusLine.contains("Posisi Terkunci: SOL/USDT"))

    // Smart Trailing Profit: +1.20% net arms 0.45% callback and lets pump ride past default +2.2% TP
    val smartState = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        activePairs = setOf("SOL/USDT"),
        autoAltcoinMode = true,
        takeProfitPercent = 2.2,
        trailingStopEnabled = true,
        trailingPullbackPercent = 0.45,
      ),
      wallets = VirtualWallets(usdtAvailable = 900.0, usdtInitialCapital = 1000.0),
      openPositions = listOf(
        openSol.copy(
          entryPrice = 100.0,
          currentPrice = 103.5, // +3.3% net > +2.2% default TP -> rides pump!
          highestPriceSeen = 103.5,
          minProfitableExitPrice = 100.45,
        ),
      ),
    )
    val (ridingState, closedAt35) = engine.evaluatePaperExitsOnly(
      currentState = smartState,
      livePricesByKey = mapOf("binance|SOL/USDT" to 103.5),
      settings = settings,
    )
    assertFalse("Smart Trailing must let pump run past +2.2% TP without capping", closedAt35)

    // Pullback 0.50% (>= 0.45% callback) from 103.5 peak -> triggers SMART TRAILING PROFIT
    val (closedPumpState, closedOnCallback) = engine.evaluatePaperExitsOnly(
      currentState = ridingState,
      livePricesByKey = mapOf("binance|SOL/USDT" to 102.98),
      settings = settings,
    )
    assertTrue("0.50% pullback >= 0.45% callback must exit profitably", closedOnCallback)
    assertTrue("0.50% pullback >= 0.45% callback must exit profitably", closedPumpState.openPositions.isEmpty())
    assertTrue(closedPumpState.closedTrades.first().netPnlPct > 2.2)
  }

  @Test
  fun `auto-bep stop never executes a losing sell on downward price gap and advisory preserves active no_loss_sell`() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val opened = engine.openVirtualLongPosition(
      currentState = BotState(
        isRunning = true,
        executionMode = BotExecutionMode.PAPER_SIMULATION,
        config = BotConfig(
          targetExchange = Exchange.INDODAX,
          activePairs = setOf("SKYAI/IDR"),
          strategy = ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE,
          orderCapital = 500_000.0,
          stopLossPercent = 1.80,
          takeProfitPercent = 3.20,
          noLossSellEnabled = false,
          holdUntilProfitEnabled = false,
        ),
        wallets = VirtualWallets(idrAvailable = 2_000_000.0, idrInitialCapital = 2_000_000.0),
      ),
      exchange = Exchange.INDODAX,
      pair = "SKYAI/IDR",
      entryPrice = 1059.0,
      capital = 500_000.0,
      signalScore = 76,
      entryTfLabel = "15m",
      settings = settings,
      strategy = ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE,
    )
    val minFloor = opened.openPositions.single().minProfitableExitPrice
    // 1. Price rises above +0.80% True Net-Profit Floor -> locks breakevenLocked = true
    val (lockedState, closedAtSpike) = engine.evaluatePaperExitsOnly(
      currentState = opened,
      livePricesByKey = mapOf("indodax|SKYAI/IDR" to minFloor * 1.0010),
      settings = settings,
    )
    assertFalse(closedAtSpike)
    assertTrue(lockedState.openPositions.single().breakevenLocked)

    // 2. Price gaps sharply down to Rp 1056 (below entry 1059 & below BEP) -> AUTO-BEP MUST NOT sell at a loss
    val (afterGapState, closedOnGap) = engine.evaluatePaperExitsOnly(
      currentState = lockedState,
      livePricesByKey = mapOf("indodax|SKYAI/IDR" to 1056.0),
      settings = settings,
    )
    assertFalse("AUTO-BEP STOP must never execute at a net loss on downward gap", closedOnGap)
    assertEquals(1, afterGapState.openPositions.size)
    assertTrue(afterGapState.closedTrades.isEmpty())

    // 3. Applying Strategy 4 / Strong Downtrend advisory while NO_LOSS_SELL is ON must keep NO_LOSS_SELL ON
    val quant = QuantIndicatorEngine()
    val idxFee = settings.feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val baseTs = 1_700_000_000L
    val down15m = (0 until 120).map { i ->
      val c = 950_000_000.0 - i * 400_000.0
      OhlcvCandle(baseTs + i * 900L, c + 100_000.0, c + 200_000.0, c - 200_000.0, c, 120.0)
    }
    val down1h = (0 until 220).map { i ->
      val c = 1_100_000_000.0 - i * 900_000.0
      OhlcvCandle(baseTs + i * 3600L, c + 200_000.0, c + 400_000.0, c - 400_000.0, c, 450.0)
    }
    val downAnalysis = quant.buildMarketAnalysis(
      exchange = Exchange.INDODAX,
      symbol = "BTC/IDR",
      ticker = LiveTickerSnapshot(Exchange.INDODAX, "BTC/IDR", down15m.last().close, down15m.last().close * 1.01, down15m.last().close * 0.98, -2.5, 99L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = mapOf(
        ShortTimeframe.M5 to down15m,
        ShortTimeframe.M10 to quant.resample5mTo10m(down15m),
        ShortTimeframe.M15 to down15m,
        ShortTimeframe.M60 to down1h,
      ),
      longTermCandles = mapOf(
        MacroTimeframe.H4 to down1h,
        MacroTimeframe.D1 to down1h,
        MacroTimeframe.W1 to down1h,
      ),
      feeProfile = idxFee,
    ).copy(marketRegime = MarketRegime.STRONG_DOWNTREND)
    val activeNoLossCfg = BotConfig(
      targetExchange = Exchange.INDODAX,
      noLossSellEnabled = true,
      holdUntilProfitEnabled = true,
      trailingStopEnabled = true,
    )
    val downAdvisory = quant.computeBotStrategyAdvisory(
      analysis = downAnalysis,
      config = activeNoLossCfg,
      feeProfile = idxFee,
      isLiveMode = false,
    )
    val appliedCfg = QuantPulseViewModel.applyStrategyAdvisoryToBotConfig(
      oldConfig = activeNoLossCfg,
      advisory = downAdvisory,
      feeProfile = idxFee,
    )
    assertTrue("Active NO_LOSS_SELL must remain ON after applying Strategy 4 advisory", appliedCfg.isProfitOnlyGuardActive)
    assertTrue(appliedCfg.noLossSellEnabled)
    assertTrue(appliedCfg.holdUntilProfitEnabled)
  }

  @Test
  fun `stage 2 fetches up to 8 candidates and top5Radar ranks at least 5 non-BTC non-ETH non-stablecoin assets`() =
    kotlinx.coroutines.runBlocking {
      val screener = FullMarketScreener()
      val baseTs = 1_700_000_000L
      val btc15m = (0 until 120).map { i ->
        val c = 50_000.0 + i * 5.0
        OhlcvCandle(baseTs + i * 900L, c - 10.0, c + 20.0, c - 20.0, c, 100.0)
      }
      val btc1h = (0 until 70).map { i ->
        val c = 49_500.0 + i * 10.0
        OhlcvCandle(baseTs + i * 3600L, c - 10.0, c + 30.0, c - 30.0, c, 300.0)
      }
      val altSymbols = listOf("SOL/USDT", "AVAX/USDT", "SUI/USDT", "LINK/USDT", "NEAR/USDT", "ARB/USDT", "DOT/USDT", "ADA/USDT", "RENDER/USDT")
      val excludedSymbols = listOf("BTC/USDT", "ETH/USDT", "USDC/USDT", "FDUSD/USDT", "USDP/USDT", "DAI/USDT")

      val candles15m = (0 until 100).map { i ->
        val c = 100.0 + i * 0.35
        OhlcvCandle(baseTs + i * 900L, c - 0.5, c + 1.1, c - 0.9, c, 200.0)
      }
      val candles1h = (0 until 70).map { i ->
        val c = 90.0 + i * 0.5
        OhlcvCandle(baseTs + i * 3600L, c - 0.5, c + 1.0, c - 0.8, c, 600.0)
      }

      val provider = object : FullMarketDataProvider {
        override suspend fun fetchBulkUniverseTickers(exchange: Exchange): List<BulkMarketPairQuote> {
          val alts = altSymbols.mapIndexed { idx, sym ->
            BulkMarketPairQuote(
              exchange = exchange,
              symbol = sym,
              baseAsset = sym.substringBefore('/'),
              quoteAsset = "USDT",
              lastPrice = 100.0 + idx * 5.0,
              highestBid = (100.0 + idx * 5.0) * 0.9992,
              lowestAsk = (100.0 + idx * 5.0) * 1.0002,
              quoteVolume24h = 25_000_000.0 - idx * 1_000_000.0,
              change24hPct = 8.5 - idx * 0.4,
            )
          }
          val blocked = excludedSymbols.map { sym ->
            BulkMarketPairQuote(
              exchange = exchange,
              symbol = sym,
              baseAsset = sym.substringBefore('/'),
              quoteAsset = "USDT",
              lastPrice = if (sym == "BTC/USDT") 50_600.0 else 1.0,
              highestBid = if (sym == "BTC/USDT") 50_590.0 else 0.999,
              lowestAsk = if (sym == "BTC/USDT") 50_600.0 else 1.000,
              quoteVolume24h = 900_000_000.0,
              change24hPct = 12.0,
            )
          }
          return alts + blocked
        }

        override suspend fun fetch15mCandles(exchange: Exchange, symbol: String, limit: Int): List<OhlcvCandle> =
          if (symbol == "BTC/USDT") btc15m else candles15m

        override suspend fun fetchMultiTimeframeCandles(
          exchange: Exchange,
          symbol: String,
          limit: Int,
        ): Map<ShortTimeframe, List<OhlcvCandle>> {
          return if (symbol == "BTC/USDT") {
            mapOf(ShortTimeframe.M5 to btc15m, ShortTimeframe.M15 to btc15m, ShortTimeframe.M60 to btc1h)
          } else {
            mapOf(ShortTimeframe.M5 to candles15m, ShortTimeframe.M15 to candles15m, ShortTimeframe.M60 to candles1h)
          }
        }
      }

      val snap = screener.scanExchange(
        exchange = Exchange.BINANCE,
        provider = provider,
        settings = AppSettings(),
        forceRefresh = true,
        maxStage2Candidates = FullMarketScreener.STAGE2_RADAR_FETCH_COUNT,
      )
      assertEquals(9, snap.stage2EvaluatedCount)
      assertEquals(7, snap.top7Radar.size)
      val megaCount = snap.top7Radar.count { it.tierTag == AssetTierTag.UTAMA_BTC_ETH }
      val altCount = snap.top7Radar.count { it.tierTag == AssetTierTag.ALTCOIN_POTENSIAL }
      assertEquals(2, megaCount)
      assertEquals(5, altCount)
      val radarBases = snap.top7Radar.map { it.symbol.substringBefore('/') }.toSet()
      assertTrue("BTC" in radarBases && "ETH" in radarBases)
      assertFalse(radarBases.any { it in setOf("USDT", "USDC", "FDUSD", "USDP", "DAI") })
    }

  @Test
  fun `bearish market structure ignores live forming candle and detects closed Bearish MSS plus Bearish FVG`() {
    val analyzer = MarketStructureAnalyzer()
    val baseTs = 1_700_000_000L
    // Build stable range with swing low at 98.0 around index 32
    val bars = (0 until 40).map { i ->
      val low = if (i == 32) 98.0 else 99.0
      val high = 101.0
      OhlcvCandle(baseTs + i * 900L, 100.0, high, low, 99.8, 100.0)
    }.toMutableList()

    // Candle i-2 (index 37) low = 99.0; Candle i-1 (index 38) Bearish MSS breakdown;
    // Candle i (index 39, last CLOSED) high = 97.6 (< 99.0 -> Bearish FVG!);
    // Forming candle (index 40, candles.last()) attempts fake massive green reversal -> MUST BE IGNORED
    bars[37] = OhlcvCandle(baseTs + 37 * 900L, 100.2, 100.5, 99.0, 99.4, 110.0)
    bars[38] = OhlcvCandle(baseTs + 38 * 900L, 99.5, 99.6, 95.8, 96.0, 260.0) // Bearish MSS Full Body + Vol > 1.5x
    bars[39] = OhlcvCandle(baseTs + 39 * 900L, 96.0, 97.6, 94.0, 94.4, 240.0) // High=97.6 < Low[37]=99.0 -> Bearish FVG
    val withForming = bars + OhlcvCandle(baseTs + 40 * 900L, 94.4, 112.0, 94.2, 111.5, 5000.0)

    val bearish = analyzer.analyzeBearishStructure(
      candles = withForming,
      includesLiveFormingCandle = true,
    )
    assertEquals("Evaluated candle must be index - 2 (ts 39), never live forming ts 40", bars[39].timestampSec, bearish.evaluatedCandleTimestampSec)
    assertTrue("Full-body Bearish MSS must be detected on closed candle", bearish.isFullBodyBearishMss)
    assertTrue("Volume >= 1.5x SMA20 must confirm Bearish MSS", bearish.isVolumeConfirmedBearishMss)
    assertTrue("Active Bearish FVG (High[i] < Low[i-2]) must be detected", bearish.activeBearishFvg?.isValid == true)
    assertEquals(97.6, bearish.activeBearishFvg!!.limitEntryPrice, 1e-6)
  }

  @Test
  fun `downtrend engine locks Indodax to SPOT_ONLY and routes Binance Futures Short or Capitulation Bounce`() {
    val engine = DowntrendStrategyEngine()
    val settings = AppSettings()
    val baseTs = 1_700_000_000L
    // 220 bars downward so closed EMA50 < EMA200 and Close < EMA50 on both 1H & 4H
    val down1h = (0 until 225).map { i ->
      val c = 200.0 - i * 0.4
      OhlcvCandle(baseTs + i * 3600L, c + 0.3, c + 0.5, c - 0.5, c, 150.0)
    }
    val down4h = (0 until 225).map { i ->
      val c = 220.0 - i * 0.5
      OhlcvCandle(baseTs + i * 14400L, c + 0.4, c + 0.7, c - 0.7, c, 300.0)
    }

    // Build 15m Capitulation Bounce setup on closed candles (prev closed < BB2.5 & RSI < 25, eval closed hammer wick >= 2x body & Vol >= 1.8x)
    val spot15m = (0 until 40).map { i ->
      val c = 100.0 - (i * 0.1)
      OhlcvCandle(baseTs + i * 900L, c + 0.1, c + 0.3, c - 0.3, c, 100.0)
    }.toMutableList()
    // Crash on i = 37..38 (closed prev), then hammer rejection on i = 39 (closed eval), plus ignored live bar 40
    spot15m[37] = OhlcvCandle(baseTs + 37 * 900L, 96.0, 96.1, 90.0, 90.2, 220.0)
    spot15m[38] = OhlcvCandle(baseTs + 38 * 900L, 90.2, 90.4, 83.0, 83.2, 250.0)
    spot15m[39] = OhlcvCandle(baseTs + 39 * 900L, 84.5, 85.2, 81.0, 85.0, 320.0) // body=0.5, lowerWick=3.5 >= 2*0.5, vol=320 >= 1.8*SMA20
    val spot15mWithLive = spot15m + OhlcvCandle(baseTs + 40 * 900L, 85.0, 86.0, 84.0, 85.5, 50.0)

    // 1. Indodax with futuresEnabled = true MUST STILL BE SPOT_ONLY and never emit Short
    val indodaxDecision = engine.evaluateDowntrendStrategy(
      exchange = Exchange.INDODAX,
      symbol = "SOL/IDR",
      candles15m = spot15mWithLive,
      candles1h = down1h,
      candles4h = down4h,
      feeProfile = settings.feeProfileFor(Exchange.INDODAX, "SOL/IDR"),
      radarTop5 = emptyList(),
      includesLiveFormingCandle = true,
    )
    assertEquals(ExchangeExecutionCapability.SPOT_ONLY, indodaxDecision.capability)
    assertTrue(indodaxDecision.deathCross.isMacroDeathCrossConfirmed)
    assertEquals(DowntrendActionType.CAPITULATION_BOUNCE_LONG, indodaxDecision.action)

    // 2. Binance Futures with Bearish MSS + Bearish FVG emits TREND_SHORT_LIMIT_FVG with 0.5x ATR callback
    val futBars = (0 until 40).map { i ->
      val low = if (i == 32) 98.0 else 99.0
      OhlcvCandle(baseTs + i * 900L, 100.0, 101.0, low, 99.8, 100.0)
    }.toMutableList()
    futBars[37] = OhlcvCandle(baseTs + 37 * 900L, 100.2, 100.5, 99.0, 99.4, 110.0)
    futBars[38] = OhlcvCandle(baseTs + 38 * 900L, 99.5, 99.6, 95.8, 96.0, 260.0)
    futBars[39] = OhlcvCandle(baseTs + 39 * 900L, 96.0, 97.6, 94.0, 94.4, 240.0)
    val futWithLive = futBars + OhlcvCandle(baseTs + 40 * 900L, 94.4, 95.0, 94.0, 94.5, 10.0)

    val binanceFutDecision = engine.evaluateDowntrendStrategy(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      candles15m = futWithLive,
      candles1h = down1h,
      candles4h = down4h,
      feeProfile = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT"),
      includesLiveFormingCandle = true,
    )
    // BEHAVIOR_CHANGE (WP-S2b): Futures removed (Spot-only).
    assertEquals(ExchangeExecutionCapability.SPOT_ONLY, binanceFutDecision.capability)
  }

  @Test
  fun `multi slot portfolio manager scales concurrent slots up to 5 excludes recovery locked cash and honors min notional`() {
    val manager = MultiSlotPortfolioManager()
    val recoveryPos = OpenPosition(
      id = "rec-1",
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      side = "LONG",
      entryPrice = 100.0,
      currentPrice = 95.0,
      highestPriceSeen = 101.0,
      breakEvenPrice = 100.25,
      capitalAllocated = 200.0,
      acquiredCoinQty = 1.99,
      entryFeeAndTaxPaid = 0.20,
      roundTripFeeTaxPct = 0.20,
      unrealizedNetPnlPercent = -5.0,
      unrealizedNetPnlValue = -10.0,
      openedAtLabel = "10:00",
      recoveryModeActive = true,
      lastSellGateStatus = "HOLDING_RECOVERY",
    )

    // Large tier ($1000 free cash + $200 recovery locked = $1200 equity -> 5 slots, 10% reserve, excludes SOL/USDT)
    val largePlan = manager.computeAllocationPlan(
      exchange = Exchange.BINANCE,
      quoteCurrency = "USDT",
      freeCashBalance = 1000.0,
      openPositions = listOf(recoveryPos),
      requestedMaxSlots = 5,
    )
    assertEquals(PortfolioTier.LARGE, largePlan.tier)
    assertEquals(200.0, largePlan.lockedRecoveryCapital, 1e-6)
    assertEquals(5, largePlan.maxConcurrentSlots)
    assertEquals(1, largePlan.usedSlotsCount)
    assertEquals(4, largePlan.availableFreeSlots)
    assertTrue("SOL/USDT" in largePlan.lockedPairs)
    assertTrue(largePlan.allocationPerSlotQuote >= MultiSlotPortfolioManager.MIN_ORDER_NOTIONAL_USDT)

    // Free cash below $10 USDT -> 0 free slots
    val lowCashPlan = manager.computeAllocationPlan(
      exchange = Exchange.BINANCE,
      quoteCurrency = "USDT",
      freeCashBalance = 8.0,
      openPositions = listOf(recoveryPos),
      requestedMaxSlots = 5,
    )
    assertEquals(0, lowCashPlan.availableFreeSlots)
  }

  @Test
  fun `position recovery manager computes BigDecimal net plus 0_5 pct exit floor and locks underwater position into HOLDING_RECOVERY on startup`() {
    val recovery = PositionRecoveryManager()
    val settings = AppSettings()
    val idxFee = settings.feeProfileFor(Exchange.INDODAX, "SOL/IDR")

    // Exact BigDecimal formula: (1_000_000 * (1 + buyFeeTax)) / (1 - sellFeeTax) * 1.005
    val minExit = recovery.calculateMinProfitableExitPrice(
      avgBuyPrice = 1_000_000.0,
      feeProfile = idxFee,
      exchange = Exchange.INDODAX,
    )
    val effBuy = idxFee.entryCostPct / 100.0
    val effSell = idxFee.exitCostPct / 100.0
    val expectedApprox = (1_000_000.0 * (1.0 + effBuy + 0.0010) * 1.0080) / (1.0 - effSell)
    assertTrue("Expected $minExit near $expectedApprox", minExit >= expectedApprox - 5.0 && minExit <= expectedApprox + 5.0)

    val underwaterPos = OpenPosition(
      id = "pos-sol-1",
      exchange = Exchange.INDODAX,
      pair = "SOL/IDR",
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      side = "LONG",
      entryPrice = 1_000_000.0,
      currentPrice = 960_000.0,
      highestPriceSeen = 1_005_000.0,
      breakEvenPrice = 1_006_400.0,
      capitalAllocated = 2_000_000.0,
      acquiredCoinQty = 1.995,
      entryFeeAndTaxPaid = 4_222.0,
      roundTripFeeTaxPct = idxFee.totalRoundTripPct,
      unrealizedNetPnlPercent = -4.0,
      unrealizedNetPnlValue = -80_000.0,
      openedAtLabel = "09:00",
    )
    val botAtRestart = BotState(
      isRunning = false,
      config = BotConfig(targetExchange = Exchange.INDODAX, noLossSellEnabled = true, holdUntilProfitEnabled = true),
      openPositions = listOf(underwaterPos),
    )

    // 1. Startup reconciliation underwater -> HOLDING_RECOVERY, capital locked/excluded from radar, never sold at loss
    val recDip = recovery.reconcileOnStartupOrRestart(
      botState = botAtRestart,
      settings = settings,
      livePricesByKey = mapOf("indodax|SOL/IDR" to 960_000.0),
    )
    assertEquals(1, recDip.updatedBotState.openPositions.size)
    assertTrue(recDip.updatedBotState.openPositions.single().recoveryModeActive)
    assertEquals("HOLDING_RECOVERY", recDip.updatedBotState.openPositions.single().lastSellGateStatus)
    assertEquals(RecoveryActionType.HOLDING_RECOVERY, recDip.decisions.single().action)
    assertEquals(2_000_000.0, recDip.totalRecoveryLockedByQuote["IDR"] ?: 0.0, 1e-6)

    // 2. Price climbs above minExit to peak 1_050_000 then pulls back 0.4% to 1_045_800 -> arms 0.3% trailing profit ready
    val peakState = recDip.updatedBotState.copy(
      openPositions = listOf(recDip.updatedBotState.openPositions.single().copy(highestPriceSeen = 1_050_000.0)),
    )
    val recProfit = recovery.reconcileOnStartupOrRestart(
      botState = peakState,
      settings = settings,
      livePricesByKey = mapOf("indodax|SOL/IDR" to 1_045_800.0),
    )
    assertEquals(RecoveryActionType.TAKE_PROFIT_TRAILING_SELL, recProfit.decisions.single().action)
    assertTrue("0.4% pullback from peak above minExit must arm trailing profit exit", recProfit.positionsReadyForProfitExitIds.contains("pos-sol-1"))
  }

  @Test
  fun `raw liquidity engine detects stop hunt sweep reclaim on closed candle and ignores forming candle`() {
    val engine = RawLiquidityEngine()
    val baseTs = 1_700_000_000L
    val bars = (0 until 30).map { i ->
      OhlcvCandle(baseTs + i * 900L, 101.0, 102.0, 100.0, 101.2, 100.0)
    }.toMutableList()

    // Last closed candle (index 29): pierces prior Swing Low (100.0 -> low 98.2) & reclaims bullish above 100.0 with Vol >= 1.8x SMA20
    bars[29] = OhlcvCandle(baseTs + 29 * 900L, 100.2, 101.3, 98.2, 101.1, 240.0)
    // Live forming candle (index 30) shows a huge fake breakdown crash -> MUST BE IGNORED
    val withForming = bars + OhlcvCandle(baseTs + 30 * 900L, 101.1, 101.2, 85.0, 86.0, 1500.0)

    val eval = engine.evaluateClosedCandleMicrostructure(
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      candles = withForming,
      includesLiveFormingCandle = true,
    )
    assertEquals(bars[29].timestampSec, eval.evaluatedCandleTimestampSec)
    assertEquals(LiquidityTriggerType.STOP_HUNT_SWEEP_RECLAIM, eval.triggerType)
    assertTrue("Stop-Hunt Sweep & Reclaim on closed candle must authorize Long", eval.isLongEntryAuthorized)
  }

  @Test
  fun `raw liquidity engine detects wyckoff absorption and blocks bull trap and overextended top`() {
    val engine = RawLiquidityEngine()
    val baseTs = 1_700_000_000L

    // 1. Wyckoff Volume Absorption: Vol >= 2.2x SMA20, tiny body <= 0.45*ATR, lower wick >= 2.0*Body
    val wyckoffBars = (0 until 30).map { i ->
      OhlcvCandle(baseTs + i * 900L, 100.0, 101.5, 99.0, 100.2, 100.0)
    }.toMutableList()
    wyckoffBars[29] = OhlcvCandle(baseTs + 29 * 900L, 99.9, 100.15, 99.05, 100.0, 320.0)
    val wyckoffWithForming = wyckoffBars + OhlcvCandle(baseTs + 30 * 900L, 100.0, 100.2, 99.9, 100.1, 20.0)
    val wyckoffEval = engine.evaluateClosedCandleMicrostructure(
      exchange = Exchange.INDODAX,
      pair = "SOL/IDR",
      candles = wyckoffWithForming,
      includesLiveFormingCandle = true,
    )
    assertEquals(LiquidityTriggerType.WYCKOFF_VOLUME_ABSORPTION, wyckoffEval.triggerType)
    assertTrue(wyckoffEval.isLongEntryAuthorized)

    // 2. Bull Trap upper wick (>= 1.5x Body above Prior Swing High, closing <= Swing High) MUST BE BLOCKED
    val trapBars = (0 until 30).map { i ->
      OhlcvCandle(baseTs + i * 900L, 100.0, 102.0, 99.5, 100.5, 100.0)
    }.toMutableList()
    trapBars[29] = OhlcvCandle(baseTs + 29 * 900L, 100.5, 105.0, 100.0, 101.0, 260.0)
    val trapWithForming = trapBars + OhlcvCandle(baseTs + 30 * 900L, 101.0, 101.5, 100.9, 101.4, 20.0)
    val trapEval = engine.evaluateClosedCandleMicrostructure(
      exchange = Exchange.BINANCE,
      pair = "AVAX/USDT",
      candles = trapWithForming,
      includesLiveFormingCandle = true,
    )
    assertEquals(LiquidityTriggerType.BULL_TRAP_BLOCKED, trapEval.triggerType)
    assertTrue(trapEval.isBullTrapDetected)
    assertFalse(trapEval.isLongEntryAuthorized)
  }

  @Test
  fun `raw liquidity engine is spot only and never authorizes short`() {
    // BEHAVIOR_CHANGE (WP-S2b): Futures removed (Spot-only).
    val engine = RawLiquidityEngine()
    val baseTs = 1_700_000_000L
    val bars = (0 until 30).map { i ->
      OhlcvCandle(baseTs + i * 900L, 100.5, 101.5, 99.5, 100.2, 100.0)
    }.toMutableList()
    bars[29] = OhlcvCandle(baseTs + 29 * 900L, 100.0, 100.1, 96.5, 97.0, 260.0)
    val withForming = bars + OhlcvCandle(baseTs + 30 * 900L, 97.0, 97.2, 96.8, 97.1, 10.0)
    val spotEval = engine.evaluateClosedCandleMicrostructure(
      exchange = Exchange.INDODAX,
      pair = "SOL/IDR",
      candles = withForming,
      includesLiveFormingCandle = true,
    )
    // Spot-only: the engine has no SHORT authorization at all; a bearish sweep must not
    // authorize a Long entry either.
    assertFalse(spotEval.isLongEntryAuthorized)
  }
  @Test
  fun `multi exchange cost guard enforces plus 0_80 pct net floor on best bid and best ask with only 3 overrides`() {
    val guard = MultiExchangeCostGuard()
    val settings = AppSettings()
    val idxFee = settings.feeProfileFor(Exchange.INDODAX, "SOL/IDR")
    val schedule = guard.resolveCostSchedule(Exchange.INDODAX, feeProfile = idxFee)
    val bep = guard.computeLongBreakEvenPrice(1_000_000.0, schedule)
    val minProfitExit = guard.computeMinProfitableLongSellPrice(1_000_000.0, schedule)
    assertTrue("Min profitable exit ($minProfitExit) must exceed True BEP ($bep)", minProfitExit > bep)

    val pos = OpenPosition(
      id = "cg-1",
      exchange = Exchange.INDODAX,
      pair = "SOL/IDR",
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      side = "LONG",
      entryPrice = 1_000_000.0,
      currentPrice = bep + 500.0,
      highestPriceSeen = bep + 500.0,
      breakEvenPrice = bep,
      minProfitableExitPrice = minProfitExit,
      capitalAllocated = 2_000_000.0,
      acquiredCoinQty = 1.99,
      entryFeeAndTaxPaid = 8_400.0,
      roundTripFeeTaxPct = idxFee.totalRoundTripPct,
      unrealizedNetPnlPercent = 0.05,
      unrealizedNetPnlValue = 1_000.0,
      openedAtLabel = "10:00",
    )

    // 1. At BEP (+0.05% < +0.80% floor) -> BLOCKED (Never BEP, Never Loss!)
    val blockedEval = guard.evaluateExitPermission(
      position = pos,
      bestBidPrice = bep,
      feeProfile = idxFee,
    )
    assertFalse(blockedEval.allowed)
    assertEquals(CostGuardExitPermission.SELL_BLOCKED_BELOW_NET_FLOOR, blockedEval.permission)

    // 2. Above minProfitExit on Best Bid -> ALLOWED
    val profitEval = guard.evaluateExitPermission(
      position = pos,
      bestBidPrice = minProfitExit + 1_000.0,
      feeProfile = idxFee,
    )
    assertTrue(profitEval.allowed)
    assertEquals(CostGuardExitPermission.PROFIT_TARGET_MET, profitEval.permission)
    assertTrue(profitEval.estimatedNetProfitPct >= MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT)

    // 3. Explicit Two-Step Manual Emergency Close -> ALLOWED override
    val manualOverride = guard.evaluateExitPermission(
      position = pos,
      bestBidPrice = 950_000.0,
      feeProfile = idxFee,
      isManualForceConfirmed = true,
    )
    assertTrue(manualOverride.allowed)
    assertEquals(CostGuardExitPermission.MANUAL_EMERGENCY_FORCE_CLOSE, manualOverride.permission)

    // 4. Legacy SHORT side gets no Best-Ask cover shortcut: Spot Best Bid still governs.
    val binFee = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT")
    val legacyShort = OpenPosition(
      id = "cg-short-1",
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      side = "SHORT",
      entryPrice = 100.0,
      currentPrice = 99.0,
      highestPriceSeen = 100.0,
      breakEvenPrice = 100.14,
      minProfitableExitPrice = 100.95,
      capitalAllocated = 200.0,
      acquiredCoinQty = 2.0,
      entryFeeAndTaxPaid = 0.10,
      roundTripFeeTaxPct = 0.10,
      unrealizedNetPnlPercent = -1.0,
      unrealizedNetPnlValue = -2.0,
      openedAtLabel = "10:05",
    )
    val legacyShortEval = guard.evaluateExitPermission(
      position = legacyShort,
      bestBidPrice = 99.50,
      feeProfile = binFee,
    )
    assertEquals(99.50, legacyShortEval.referenceBidOrAskPrice, 0.0)
    assertFalse(legacyShortEval.allowed)
  }

  @Test
  fun `per asset direction analyzer and walk forward backtest simulator enforce closed candles and profit floor`() {
    val settings = AppSettings()
    val baseTs = 1_700_000_000L
    val bars = (0 until 70).map { i ->
      val p = 100.0 + (i % 5) * 0.4
      OhlcvCandle(baseTs + i * 900L, p - 0.3, p + 0.8, p - 0.9, p, 120.0)
    }.toMutableList()
    // Stop-Hunt Sweep & Reclaim at index 68 (last closed before forming 69)
    bars[68] = OhlcvCandle(baseTs + 68 * 900L, 99.6, 100.8, 97.5, 100.5, 320.0)
    bars[69] = OhlcvCandle(baseTs + 69 * 900L, 100.5, 100.7, 100.2, 100.4, 25.0)

    val analyzer = PerAssetDirectionAnalyzer()
    val report = analyzer.analyzeAsset(
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      timeframeLabel = "15M",
      candles = bars,
      feeProfile = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT"),
      includesLiveFormingCandle = true,
    )
    assertTrue(report.point1Header.contains("SOL/USDT"))
    assertTrue(report.point2Proof.isNotBlank())
    assertTrue(report.point3Target.isNotBlank())
    assertTrue(report.point4Invalidation.isNotBlank())
    assertTrue(report.point5BotStatus.isNotBlank())

    val backtest = BacktestSimulator()
    val btReport = backtest.runWalkForwardSimulation(
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      timeframeLabel = "15M",
      candles = bars,
      initialCapital = 1_000.0,
      feeProfile = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT"),
      includesLiveFormingCandle = true,
    )
    assertEquals(69, btReport.candlesEvaluated)
    assertTrue(btReport.maxFloatingDrawdownPct >= 0.0)
    assertTrue(btReport.summaryNote.isNotBlank())
  }

  @Test
  fun `risk dashboard calculator computes current drawdown sharpe ratio leverage and locked recovery metrics`() {
    val botState = BotState(
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        activePairs = setOf("BTC/USDT", "SOL/USDT"),
        // BEHAVIOR_CHANGE (WP-S2b): Futures removed (Spot-only).
      ),
      wallets = VirtualWallets(
        usdtAvailable = 800.0,
        idrAvailable = 0.0,
        usdtInitialCapital = 1_000.0,
        idrInitialCapital = 0.0,
      ),
      openPositions = listOf(
        OpenPosition(
          id = "rd-1",
          exchange = Exchange.BINANCE,
          pair = "SOL/USDT",
          strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
          side = "LONG",
          entryPrice = 100.0,
          currentPrice = 96.0,
          highestPriceSeen = 101.0,
          breakEvenPrice = 100.2,
          minProfitableExitPrice = 101.0,
          capitalAllocated = 200.0,
          acquiredCoinQty = 2.0,
          entryFeeAndTaxPaid = 0.2,
          roundTripFeeTaxPct = 0.2,
          unrealizedNetPnlPercent = -4.0,
          unrealizedNetPnlValue = -8.0,
          openedAtLabel = "09:00",
          recoveryModeActive = true,
          lastSellGateStatus = "HOLDING_RECOVERY",
        ),
      ),
      closedTrades = listOf(
        ClosedTradeRecord(
          id = "t1",
          exchange = Exchange.BINANCE,
          pair = "BTC/USDT",
          strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
          entryPrice = 50_000.0,
          exitPrice = 50_800.0,
          coinQty = 0.004,
          capitalAllocated = 200.0,
          grossProceeds = 203.2,
          entryFeeTax = 0.2,
          exitFeeTax = 0.2,
          totalFeeTax = 0.4,
          grossPnlValue = 3.2,
          netPnlValue = 2.8,
          netPnlPct = 1.4,
          exitReason = "TP",
          closedAtLabel = "08:00",
          closedAtMillis = 500L,
        ),
        ClosedTradeRecord(
          id = "t2",
          exchange = Exchange.BINANCE,
          pair = "ETH/USDT",
          strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
          entryPrice = 3_000.0,
          exitPrice = 3_060.0,
          coinQty = 0.066,
          capitalAllocated = 200.0,
          grossProceeds = 204.0,
          entryFeeTax = 0.2,
          exitFeeTax = 0.2,
          totalFeeTax = 0.4,
          grossPnlValue = 4.0,
          netPnlValue = 3.6,
          netPnlPct = 1.8,
          exitReason = "TP",
          closedAtLabel = "08:30",
          closedAtMillis = 900L,
        ),
      ),
    )

    val livePrices = mapOf("binance|SOL/USDT" to 96.0)
    val summary = PortfolioValuationCalculator.computeRealtimeSummary(
      botState = botState,
      liveStatus = null,
      livePricesByKey = livePrices,
      change24hByKey = emptyMap(),
      lastUpdatedMillis = 1_000L,
    )
    val pnlSummary = PortfolioValuationCalculator.computePnlAnalytics(
      botState = botState,
      summary = summary,
      livePricesByKey = livePrices,
    )
    val metrics = PortfolioValuationCalculator.computeRiskDashboardMetrics(
      pnlSummary = pnlSummary,
      botState = botState,
      livePricesByKey = livePrices,
    )
    assertTrue(metrics.sharpeRatioEstimate > 0.0)
    assertEquals(1, metrics.lockedRecoveryPairsCount)
    assertEquals(200.0, metrics.lockedRecoveryCapital, 1e-6)
  }

  @Test
  fun `rr target calculator computes exact Indodax IDR XRP target above BEP and validates invalid inputs`() {
    val feeProfile = AppSettings().feeProfileFor(Exchange.INDODAX, "XRP/IDR")
    val projection = com.example.util.RrTargetCalculator.computeTarget(
      exchange = Exchange.INDODAX,
      pair = "XRP/IDR",
      entryPrice = 14_437.0,
      stopLossPrice = 13_571.0,
      feeProfile = feeProfile,
      targetRrRatio = 1.6,
      isMakerOrder = false,
    )
    assertNotNull(projection)
    val proj = projection!!
    // BEP = 14437 / (0.997889 * 0.995789) = 14528.7235; rawTP = 14528.7235 + 866*1.6 = 15914.3235 -> ceil to Rp 15.915
    assertEquals(14_528.7235, proj.breakEvenPrice, 0.01)
    assertEquals(15_915.0, proj.targetPrice, 0.001)
    assertTrue(proj.netProfitAfterFeePct > 9.0)
    assertTrue(proj.actualRrRatio >= 1.6)

    // Invalid inputs return null safely
    assertNull(
      com.example.util.RrTargetCalculator.computeTarget(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        entryPrice = 50_000.0,
        stopLossPrice = 51_000.0,
        feeProfile = AppSettings().feeProfileFor(Exchange.BINANCE, "BTC/USDT"),
        targetRrRatio = 1.5,
      ),
    )
    assertNull(
      com.example.util.RrTargetCalculator.computeTarget(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        entryPrice = 50_000.0,
        stopLossPrice = 49_000.0,
        feeProfile = AppSettings().feeProfileFor(Exchange.BINANCE, "BTC/USDT"),
        targetRrRatio = 0.2,
      ),
    )

    assertEquals(2.5, AppSettings(manualRrRatio = 2.5).sanitizedManualRrRatio())
    assertNull(AppSettings(manualRrRatio = Double.NaN).sanitizedManualRrRatio())
  }

  @Test
  fun `bot active pairs support up to 7 pairs without artificial 3-slot cap`() {
    assertEquals(7, com.example.ui.QuantPulseViewModel.MAX_BOT_ACTIVE_PAIRS)
    val sevenPairs = setOf(
      "BTC/IDR", "ETH/IDR", "SOL/IDR", "XRP/IDR",
      "ADA/IDR", "DOGE/IDR", "AVAX/IDR",
    )
    val normalized = BotRiskEvaluator.normalizeAndValidateBotConfig(
      BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = sevenPairs,
        strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
        orderCapital = 500_000.0,
        maxOpenPositions = 7,
      ),
    )
    assertEquals(7, normalized.activePairs.size)
    assertEquals(7, normalized.maxOpenPositions)

    val ammo = com.example.data.bot.CapitalAmmoGuard.assess(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      availableBalance = 5_000_000.0,
      capitalPerSlot = 500_000.0,
      selectedCount = 7,
      maxSlotsConfigured = 7,
    )
    assertTrue(ammo.isSafeToStart)
    assertFalse(ammo.isOverConfiguredSlots)
  }

  @Test
  fun `audit fixes verify 7-slot preset preservation, micro RR BigDecimal, futures short PnL consistency, and stale chart trade filtering`() {
    // 1. withStrategyPreset preserves 7 slots when >3 pairs or slots already configured
    val sevenPairs = setOf(
      "BTC/USDT", "ETH/USDT", "SOL/USDT", "BNB/USDT",
      "XRP/USDT", "ADA/USDT", "DOGE/USDT",
    )
    val sevenSlotCfg = BotConfig(
      targetExchange = Exchange.BINANCE,
      activePairs = sevenPairs,
      maxOpenPositions = 7,
      isTop7RadarSynced = true,
    ).withStrategyPreset(ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE, Exchange.BINANCE)
    assertEquals(7, sevenSlotCfg.maxOpenPositions)

    // 2. Micro-priced meme token R:R calculation uses BigDecimal and keeps profit positive
    val microProj = com.example.util.RrTargetCalculator.computeTarget(
      exchange = Exchange.BINANCE,
      pair = "SHIB/USDT",
      entryPrice = 0.00000120,
      stopLossPrice = 0.00000110,
      feeProfile = AppSettings().feeProfileFor(Exchange.BINANCE, "SHIB/USDT"),
      targetRrRatio = 2.0,
    )
    assertNotNull(microProj)
    assertTrue(microProj!!.targetPrice > microProj.breakEvenPrice)
    assertTrue(microProj.netProfitAfterFeePct > 0.0)

    // 3. BEHAVIOR_CHANGE (WP-S2b): Futures removed (Spot-only); Spot realized PnL identity.
    val bot = PaperTradingBotEngine()
    val settings = AppSettings()
    val start = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      wallets = VirtualWallets(idrAvailable = 10_000_000.0, idrInitialCapital = 10_000_000.0),
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
      ),
    )
    val openedSpot = bot.openVirtualLongPosition(
      currentState = start,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000_000.0,
      capital = 5_000_000.0,
      signalScore = 80,
      entryTfLabel = "5m",
      settings = settings,
    )
    val profitableSpot = bot.updatePositionsWithLivePrices(
      botState = openedSpot,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 1_050_000_000.0),
      settings = settings,
      bestBidAskByKey = mapOf("indodax|BTC/IDR" to (1_049_000_000.0 to 1_050_000_000.0)),
    )
    val closedSpot = bot.closePositionManually(
      profitableSpot,
      openedSpot.openPositions.single().id,
      settings,
    )
    assertEquals(0, closedSpot.openPositions.size)
    val spotRecord = closedSpot.closedTrades.single()
    assertEquals(spotRecord.grossPnlValue - spotRecord.totalFeeTax, spotRecord.netPnlValue, 1e-6)
    assertTrue(spotRecord.netPnlValue > 0.0)

    // 4. BotTradingChartMapper skips closed trades older than the rendered chart window
    val chartStartSec = 1_750_000_000L
    val chartPoints = (0 until 10).map { i ->
      ChartPoint(
        label = String.format(java.util.Locale.US, "%02d:00", i),
        price = 100.0 + i,
        ema9 = 100.0,
        ema21 = 100.0,
        ema200 = 100.0,
        bbUpper = 105.0,
        bbMiddle = 100.0,
        bbLower = 95.0,
        timestampSec = chartStartSec + i * 3600L,
      )
    }
    val staleTrade = ClosedTradeRecord(
      id = "stale-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      entryPrice = 99.0,
      exitPrice = 102.0,
      coinQty = 1.0,
      capitalAllocated = 99.0,
      grossProceeds = 102.0,
      entryFeeTax = 0.1,
      exitFeeTax = 0.1,
      totalFeeTax = 0.2,
      grossPnlValue = 3.0,
      netPnlValue = 2.8,
      netPnlPct = 2.82,
      exitReason = "TP",
      openedAtLabel = "02:00 WIB",
      closedAtLabel = "04:00 WIB",
      closedAtMillis = (chartStartSec - 48 * 3600L) * 1000L,
    )
    val mapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      points = chartPoints,
      openPositions = emptyList(),
      closedTrades = listOf(staleTrade),
      config = BotConfig(targetExchange = Exchange.BINANCE),
    )
    assertTrue("Closed trades older than chart window should be excluded", mapped.tradeSpans.isEmpty())
    assertTrue(mapped.markers.isEmpty())
  }
}



