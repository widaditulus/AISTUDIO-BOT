package com.example.model

enum class AppLanguage(val code: String, val label: String) {
  INDONESIAN("ID", "Bahasa Indonesia"),
  ENGLISH("EN", "English"),
}

enum class MainTab {
  ANALYSIS,
  BOT_TRADING,
  FEE_CALCULATOR,
}

private val POPULAR_COIN_BASES = listOf(
  "BTC", "ETH", "SOL", "BNB", "XRP",
  "DOGE", "ADA", "AVAX", "SUI", "LINK",
  "DOT", "NEAR", "APT", "ARB", "OP",
  "TON", "SHIB", "PEPE", "FET", "RENDER",
)

enum class Exchange(
  val id: String,
  val displayName: String,
  val quoteCurrency: String,
  val pairs: List<String>,
  val defaultTakerFeePct: Double,
  val defaultMakerFeePct: Double,
  val buyVatPct: Double, // Pajak Beli (0% IDR Market, 0.21% USDT Market pada Indodax PRO)
  val sellIncomeTaxPct: Double, // Pajak Jual (0.21% pada Indodax PRO)
  val defaultBourseFeePct: Double = 0.0, // Biaya Bursa (0.0111% IDR Market pada Indodax PRO)
) {
  INDODAX(
    id = "indodax",
    displayName = "Indodax",
    quoteCurrency = "IDR",
    pairs = listOf("BTC/IDR", "ETH/IDR", "SOL/IDR", "USDT/IDR") +
      POPULAR_COIN_BASES.filterNot { it in listOf("BTC", "ETH", "SOL") }.map { "$it/IDR" },
    // Indodax PRO Mode IDR Market: Service 0.20% Taker / 0.10% Maker + Bourse 0.0111%
    defaultTakerFeePct = 0.2111,
    defaultMakerFeePct = 0.1111,
    buyVatPct = 0.00,
    sellIncomeTaxPct = 0.21,
    defaultBourseFeePct = 0.0111,
  ),
  BINANCE(
    id = "binance",
    displayName = "Binance",
    quoteCurrency = "USDT",
    pairs = POPULAR_COIN_BASES.map { "$it/USDT" },
    defaultTakerFeePct = 0.10,
    defaultMakerFeePct = 0.10,
    buyVatPct = 0.00,
    sellIncomeTaxPct = 0.00,
    defaultBourseFeePct = 0.00,
  ),
  HTX(
    id = "htx",
    displayName = "HTX",
    quoteCurrency = "USDT",
    pairs = POPULAR_COIN_BASES.map { "$it/USDT" },
    defaultTakerFeePct = 0.20,
    defaultMakerFeePct = 0.20,
    buyVatPct = 0.00,
    sellIncomeTaxPct = 0.00,
    defaultBourseFeePct = 0.00,
  );

  fun quoteCurrencyForPair(pair: String): String =
    pair.substringAfter('/', quoteCurrency).trim().uppercase().ifBlank { quoteCurrency }

  companion object {
    fun fromId(id: String): Exchange =
      entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: INDODAX

    fun defaultIndodaxProSchedule(
      pair: String,
      sourceLabel: String = "Indodax PRO Mode (${if (INDODAX.quoteCurrencyForPair(pair) == "USDT") "USDT Market" else "IDR Market"})",
      isLiveApiSynced: Boolean = false,
      lastUpdatedMillis: Long = 0L,
    ): SyncedExchangeFeeSchedule {
      val spec = ExchangeFeeRegistry.officialSpecFor(INDODAX, pair)
      return SyncedExchangeFeeSchedule(
        exchange = INDODAX,
        takerBuyFeePct = spec.takerFeePct + spec.bourseFeePct,
        takerSellFeePct = spec.takerFeePct + spec.bourseFeePct,
        makerBuyFeePct = spec.makerFeePct + spec.bourseFeePct,
        makerSellFeePct = spec.makerFeePct + spec.bourseFeePct,
        buyTaxPct = spec.ppnBuyPct,
        sellTaxPct = spec.pphSellPct,
        buyBourseFeePct = spec.bourseFeePct,
        sellBourseFeePct = spec.bourseFeePct,
        sourceLabel = sourceLabel,
        syncedPair = pair.ifBlank { if (spec.marketQuote == "USDT") "BTC/USDT" else "BTC/IDR" },
        isLiveApiSynced = isLiveApiSynced,
        lastUpdatedMillis = lastUpdatedMillis,
      )
    }
  }
}

data class SyncedExchangeFeeSchedule(
  val exchange: Exchange,
  val takerBuyFeePct: Double = exchange.defaultTakerFeePct,
  val takerSellFeePct: Double = exchange.defaultTakerFeePct,
  val makerBuyFeePct: Double = exchange.defaultMakerFeePct,
  val makerSellFeePct: Double = exchange.defaultMakerFeePct,
  val buyTaxPct: Double = exchange.buyVatPct,
  val sellTaxPct: Double = exchange.sellIncomeTaxPct,
  val buyBourseFeePct: Double = exchange.defaultBourseFeePct,
  val sellBourseFeePct: Double = exchange.defaultBourseFeePct,
  val sourceLabel: String = "Standar ${exchange.displayName}",
  val syncedPair: String = "",
  val isLiveApiSynced: Boolean = false,
  val lastUpdatedMillis: Long = 0L,
)

data class ExchangeFeeProfile(
  val exchange: Exchange,
  val buyFeePct: Double,
  val buyTaxPct: Double,
  val sellFeePct: Double,
  val sellTaxPct: Double,
  val makerBuyFeePct: Double = exchange.defaultMakerFeePct,
  val makerSellFeePct: Double = exchange.defaultMakerFeePct,
  val buyBourseFeePct: Double = exchange.defaultBourseFeePct,
  val sellBourseFeePct: Double = exchange.defaultBourseFeePct,
  val sourceLabel: String = "Standar ${exchange.displayName}",
  val isAutoSynced: Boolean = false,
  val isManualOverride: Boolean = false,
  val lastUpdatedMillis: Long = 0L,
) {
  val entryCostPct: Double get() = buyFeePct + buyTaxPct
  val exitCostPct: Double get() = sellFeePct + sellTaxPct
  val totalRoundTripPct: Double get() = entryCostPct + exitCostPct
  val minRequiredTpPct: Double get() = totalRoundTripPct + 0.20

  val makerBuyCostPct: Double get() = makerBuyFeePct + buyTaxPct
  val makerSellCostPct: Double get() = makerSellFeePct + sellTaxPct
  val makerRoundTripPct: Double get() = makerBuyCostPct + makerSellCostPct

  val buyServiceFeePct: Double get() = (buyFeePct - buyBourseFeePct).coerceAtLeast(0.0)
  val sellServiceFeePct: Double get() = (sellFeePct - sellBourseFeePct).coerceAtLeast(0.0)
  val makerBuyServiceFeePct: Double get() = (makerBuyFeePct - buyBourseFeePct).coerceAtLeast(0.0)
  val makerSellServiceFeePct: Double get() = (makerSellFeePct - sellBourseFeePct).coerceAtLeast(0.0)
}

enum class MacroTimeframe(val apiValue: String, val label: String, val durationSec: Long) {
  H4("4h", "4H", 14_400L),
  D1("1d", "1D", 86_400L),
  W1("1w", "1W", 604_800L),
}

enum class ChartTimeframe(val apiValue: String, val label: String) {
  M15("15m", "15m"),
  H1("1h", "1H"),
  H4("4h", "4H"),
  D1("1d", "1D"),
}

enum class ChartIndicatorMode(val label: String) {
  EMA("EMA (9, 21, 200)"),
  BOLLINGER_BANDS("Bollinger Bands"),
  BOTH("Keduanya (EMA + BB)"),
}

enum class ShortTimeframe(
  val key: String,
  val labelId: String,
  val subtitleId: String,
  val durationSec: Long,
) {
  M5("5m", "5 Menit (5m)", "Scalping Impulse", 300L),
  M10("10m", "10 Menit (10m Resampled)", "Micro Continuation", 600L),
  M15("15m", "15 Menit (15m)", "Intraday Structure", 900L),
  M60("60m", "60 Menit (1H)", "Hourly Swing", 3_600L),
}

enum class MarketVerdict {
  STRONG_BULLISH,
  BULLISH_BIAS,
  BEARISH_TREND,
  RELIEF_RALLY,
  SIDEWAYS,
}

enum class MarketRegime(
  val labelId: String,
  val idealStyleId: String,
) {
  STRONG_BULLISH(
    labelId = "Strong Bullish",
    idealStyleId = "Trend Following Breakout & Buy on Shallow EMA 9/21 Pullback",
  ),
  WEAK_BULLISH(
    labelId = "Weak Bullish",
    idealStyleId = "Selective Pullback Scalping (Konfirmasi Volume)",
  ),
  SIDEWAYS_RANGING(
    labelId = "Sideways / Ranging",
    idealStyleId = "Range-Bound Mean Reversion (Limit Buy di Support / Lower BB)",
  ),
  BEARISH_CORRECTION(
    labelId = "Bearish Correction",
    idealStyleId = "Buy on Deep Support / Defensive Limit (Jangan Kejar Harga)",
  ),
  STRONG_DOWNTREND(
    labelId = "Strong Downtrend",
    idealStyleId = "Hold Fiat / Hindari Entry Agresif (Tunggu Reversal Valid)",
  ),
}

enum class ProjectionHorizon(
  val key: String,
  val labelId: String,
  val strategyBadge: String,
  val minRequiredNetProfitPct: Double,
) {
  H1("1H", "1 Jam (Scalping)", "Scalping / Micro-Intraday", 0.50),
  H6("6H", "6 Jam (Intraday)", "Intraday Session Structure", 1.50),
  H24("24H", "24 Jam (Daily Swing)", "Daily Swing H4–D1", 1.50),
  FUTURE_3_7D("3-7D", "Masa Depan (3–7 Hari)", "Proyeksi Makro 2 Arah", 1.50),
}

enum class MarketMovementAlarmType(val labelId: String) {
  SHARP_SURGE("NAIK TAJAM"),
  SHARP_DROP("TURUN TAJAM"),
  RSI_OVERSOLD("RSI JENUH JUAL"),
  RSI_OVERBOUGHT("RSI JENUH BELI"),
  PRICE_BREAKOUT("BREAKOUT HARGA"),
}

data class MarketMovementAlarm(
  val id: String,
  val exchange: Exchange,
  val symbol: String,
  val type: MarketMovementAlarmType,
  val livePrice: Double,
  val change24hPct: Double,
  val rapidDeltaPct: Double,
  val reasonId: String,
  val detectedAtMillis: Long,
  val rsi14: Double? = null,
  val isCriticalPriority: Boolean = false,
)

enum class MomentumDirection {
  BULLISH,
  BEARISH,
  NEUTRAL,
}

enum class MacroDirection {
  UPTREND,
  DOWNTREND,
  RANGING,
}

enum class MacdTrend {
  RISING,
  FALLING,
}

enum class LogStatus {
  SUCCESS,
  SKIPPED,
  WARNING,
  CLOSED,
}

data class OhlcvCandle(
  val timestampSec: Long,
  val open: Double,
  val high: Double,
  val low: Double,
  val close: Double,
  val volume: Double,
)

data class LiveTickerSnapshot(
  val exchange: Exchange,
  val symbol: String,
  val lastPrice: Double,
  val high24h: Double,
  val low24h: Double,
  val change24hPct: Double,
  val latencyMs: Long,
  val isWebSocketLive: Boolean = false,
  val fetchedAtMillis: Long = System.currentTimeMillis(),
)

data class ChartPoint(
  val label: String,
  val price: Double,
  val ema9: Double,
  val ema21: Double,
  val ema200: Double,
  val bbUpper: Double,
  val bbMiddle: Double,
  val bbLower: Double,
  val volume: Double = 0.0,
  val open: Double = price,
  val high: Double = price,
  val low: Double = price,
  val rsi14: Double = 50.0,
  val macdLine: Double = 0.0,
  val macdSignal: Double = 0.0,
  val macdHist: Double = 0.0,
  val bbPercentB: Double = 0.5,
  val bbWidthPct: Double = 0.0,
  val timestampSec: Long = 0L,
) {
  val close: Double
    get() = price

  val isBullishCandle: Boolean
    get() = price >= open
}

enum class MomentumSignalBias {
  STRONG_BUY,
  BUY_BIAS,
  NEUTRAL,
  SELL_BIAS,
  STRONG_SELL,
}

data class PairMomentumIndicators(
  val exchange: Exchange,
  val symbol: String,
  val quoteCurrency: String,
  val timeframe: ChartTimeframe,
  val lastPrice: Double,
  val candleCount: Int,
  val rsi14: Double,
  val rsiPrev14: Double,
  val rsiSlope: Double,
  val rsiZone: RsiZone,
  val rsiSeries: List<Double>,
  val macdLine: Double,
  val macdSignal: Double,
  val macdHistogram: Double,
  val macdPrevHistogram: Double,
  val macdTrend: MacdTrend,
  val macdBullishCrossover: Boolean,
  val macdBearishCrossover: Boolean,
  val macdLineSeries: List<Double>,
  val macdSignalSeries: List<Double>,
  val macdHistogramSeries: List<Double>,
  val bbUpper: Double,
  val bbMiddle: Double,
  val bbLower: Double,
  val bbPercentB: Double,
  val bbWidthPct: Double,
  val isBbSqueeze: Boolean,
  val bbBreakoutUpper: Boolean,
  val bbBounceLower: Boolean,
  val compositeScore: Int,
  val signalBias: MomentumSignalBias,
  val isHighCostExchangePair: Boolean = exchange == Exchange.INDODAX,
  val roundTripFeePct: Double = ExchangeFeeRegistry.officialSpecFor(exchange, symbol).takerRoundTripPct,
)

data class ShortTermMomentum(
  val timeframe: ShortTimeframe,
  val direction: MomentumDirection,
  val score: Int, // -100..+100
  val rsi14: Double,
  val macdHist: Double,
  val macdTrend: MacdTrend,
  val volumeSpike: Double,
)

data class LongTermTrend(
  val timeframe: MacroTimeframe,
  val direction: MacroDirection,
  val ema50: Double,
  val ema200: Double,
  val isAboveEma200: Boolean,
  val isGoldenCross: Boolean,
  val adx14: Double,
  val support: Double,
  val resistance: Double,
  val isDataAvailable: Boolean = true,
)

enum class RsiZone(
  val id: String,
  val labelId: String,
  val shortTag: String,
) {
  OVERSOLD("oversold", "Oversold (≤35)", "Oversold"),
  ACCUMULATION("accumulation", "Pullback (35–50)", "Pullback"),
  BULLISH_MOMENTUM("bullish", "Bullish (50–70)", "Bullish"),
  OVERBOUGHT("overbought", "Overbought (≥70)", "Overbought");

  companion object {
    fun fromRsi(rsi14: Double): RsiZone = when {
      rsi14 <= 35.0 -> OVERSOLD
      rsi14 < 50.0 -> ACCUMULATION
      rsi14 < 70.0 -> BULLISH_MOMENTUM
      else -> OVERBOUGHT
    }
  }
}

data class TopCoinOpportunity(
  val exchange: Exchange,
  val symbol: String,
  val lastPrice: Double,
  val change24hPct: Double,
  val buyScorePct: Int,
  val bestTimeframe: ShortTimeframe,
  val rsi14: Double = 50.0,
  val rsiPrev14: Double = 50.0,
  val rsiZone: RsiZone = RsiZone.fromRsi(rsi14),
  val momentumDirection: MomentumDirection = MomentumDirection.NEUTRAL,
  val momentumScore: Int = 0,
  val volumeSpikeRatio: Double = 1.0,
  val scanTimeframe: ShortTimeframe = ShortTimeframe.M15,
  val atrPct: Double = 0.0,
  val quoteVolume24h: Double = 0.0,
  val isMomentumEligible: Boolean = true,
  val filterNoteId: String = "",
) {
  val isRsiRising: Boolean
    get() = rsi14 >= rsiPrev14
}

data class OrderbookDepthAnalysis(
  val exchange: Exchange,
  val symbol: String,
  val bestBid: Double,
  val bestAsk: Double,
  val spreadPct: Double,
  val bidDepthQuote: Double,
  val askDepthQuote: Double,
  val bidAskRatio: Double,
  val hasBuyWall: Boolean,
  val hasAbsorption: Boolean,
  val hasSpoofingRisk: Boolean,
  val isSpreadSafe: Boolean,
  val guardReasonId: String,
  val levelsAnalyzed: Int = 20,
  val fetchedAtMillis: Long = System.currentTimeMillis(),
) {
  companion object {
    const val DOMINANT_PRESSURE_THRESHOLD_PCT = 65.0

    fun classifyPressure(bidPct: Double, askPct: Double): String = when {
      bidPct.isFinite() && bidPct >= DOMINANT_PRESSURE_THRESHOLD_PCT -> "Tekanan Beli Dominan"
      askPct.isFinite() && askPct >= DOMINANT_PRESSURE_THRESHOLD_PCT -> "Tekanan Jual Dominan"
      else -> "Orderbook Seimbang"
    }
  }
}

data class BearishDipBounceGuide(
  val safeDipBuyPrice: Double,
  val safeDipDiscountPct: Double,
  val deepBounceBuyPrice: Double,
  val deepBounceDiscountPct: Double,
  val breakdownDropTriggerPrice: Double,
  val breakdownDropPctFromLive: Double,
  val projectedDropFloorPrice: Double,
  val projectedDropPctFromLive: Double,
  val bounceTargetPrice: Double,
  val bounceNetGainPct: Double,
  val capitalSplitNoteId: String,
  val breakdownWarningId: String,
  val bounceConfirmationTriggerId: String,
)

data class OpportunityActionPlan(
  val buyOpportunityPct: Int,
  val sellOpportunityPct: Int,
  val recommendedTimeframe: ShortTimeframe,
  val primaryActionHeadline: String,
  val buyPullbackPrice: Double,
  val buyBreakoutPrice: Double,
  val targetTakeProfitPrice: Double,
  val takeProfitPct: Double,
  val netProfitAfterFeePct: Double,
  val stopLossPrice: Double,
  val stopLossPct: Double,
  val breakevenPrice: Double = buyPullbackPrice,
  val riskRewardRatio: Double = 1.5,
  val isNoTradeZone: Boolean = false,
  val noTradeReasonId: String = "",
  val breakoutBreakevenPrice: Double = buyBreakoutPrice,
  val breakoutTpPrice: Double = buyBreakoutPrice * 1.02,
  val breakoutSlPrice: Double = buyBreakoutPrice * 0.99,
  val breakoutNetProfitPct: Double = 1.0,
  val recommendedTradingStyle: String = "",
  val estimatedSlippagePct: Double = 0.05,
  val dipBounceGuide: BearishDipBounceGuide? = null,
)

data class MultiTimeframeSetup(
  val horizon: ProjectionHorizon,
  val entryPrice: Double,
  val breakevenPrice: Double,
  val targetTakeProfitPrice: Double,
  val grossTpPct: Double,
  val netProfitAfterFeePct: Double,
  val stopLossPrice: Double,
  val stopLossPct: Double,
  val riskRewardRatio: Double,
  val tradingStyleLabel: String,
  val isNoTradeZone: Boolean,
  val rationaleId: String,
  val bullishScenarioNote: String = "",
  val bearishScenarioNote: String = "",
)

data class TechnicalBreakdown(
  val emaStatusBadge: String,
  val ema9: Double,
  val ema21: Double,
  val ema50: Double,
  val ema200: Double,
  val emaExplanationId: String,
  val bbStatusBadge: String,
  val bbUpper: Double,
  val bbMiddle: Double,
  val bbLower: Double,
  val bbWidthPct: Double,
  val bbExplanationId: String,
  val rsiStatusBadge: String,
  val rsi14: Double,
  val rsiExplanationId: String,
  val macdStatusBadge: String,
  val macdLine: Double,
  val macdSignal: Double,
  val macdHist: Double,
  val macdExplanationId: String,
  val nearestSupport: Double,
  val nearestResistance: Double,
  val volumeSpikeRatio: Double,
  val srVolumeExplanationId: String,
  val atr14: Double = 0.0,
  val atrPct: Double = 0.5,
  val supportDistancePct: Double = 0.0,
  val resistanceDistancePct: Double = 0.0,
  val buyScoreWeightSummary: String = "",
  val sellScoreWeightSummary: String = "",
)

enum class MarketMakerSide {
  BUY,
  SELL,
}

data class MarketMakerBuyZone(
  val label: String,
  val subtitle: String,
  val price: Double,
  val discountFromLivePct: Double,
  val allocationPct: Int,
  val reason: String,
)

data class MarketMakerSellTarget(
  val label: String,
  val subtitle: String,
  val price: Double,
  val grossGainPct: Double,
  val netProfitPct: Double,
  val allocationPct: Int,
  val reason: String,
)

data class MarketMakerSpotPlan(
  val livePrice: Double,
  val makerRoundTripPct: Double,
  val makerBuyCostPct: Double,
  val makerSellCostPct: Double,
  val buyZones: List<MarketMakerBuyZone>,
  val invalidationStopPrice: Double,
  val buySummaryNote: String,
  val defaultSellReferencePrice: Double,
  val breakEvenSellPrice: Double,
  val sellTargets: List<MarketMakerSellTarget>,
  val sellSummaryNote: String,
)

enum class SignalAuditStatus(val labelId: String) {
  PENDING("PENDING"),
  WIN("WIN"),
  LOSS("LOSS"),
  EXPIRED("EXPIRED"),
}

enum class StrategyEligibilityStatus(val labelId: String) {
  LAYAK("LAYAK"),
  RISIKO_TINGGI("RISIKO TINGGI (TAHAN)"),
}

data class SignalHistoryEntry(
  val id: Long = 0L,
  val exchange: Exchange,
  val pair: String,
  val timeframe: String,
  val strategyName: String,
  val marketRegime: MarketRegime,
  val entryPrice: Double,
  val breakevenPrice: Double,
  val netTpPrice: Double,
  val slPrice: Double,
  val createdAtMillis: Long,
  val status: SignalAuditStatus = SignalAuditStatus.PENDING,
  val resolvedAtMillis: Long? = null,
  val realizedNetPct: Double? = null,
  val filledAtMillis: Long? = null,
  val resolvedReason: String? = null,
  val isLegacy: Boolean = false,
)

data class StrategyAccuracyRow(
  val strategyId: String,
  val strategyName: String,
  val timeframe: String,
  val backtestBars: Int,
  val regimeMatchedBars: Int,
  val backtestWins: Int,
  val backtestLosses: Int,
  val liveWins: Int = 0,
  val liveLosses: Int = 0,
  val livePending: Int = 0,
  val liveExpired: Int = 0,
  val totalWins: Int,
  val totalLosses: Int,
  val totalTrades: Int,
  val winRatePct: Double,
  val avgNetProfitPct: Double,
  /** Average realized net % across WIN + LOSS + EXPIRED. */
  val avgRealizedNetPct: Double = 0.0,
  /** Resolved live entries including EXPIRED (win-rate itself stays WIN+LOSS only). */
  val totalResolved: Int = 0,
  val eligibilityStatus: StrategyEligibilityStatus,
  val eligibilityReasonId: String,
  val stuckPositionsCount: Int = 0,
  val maxDrawdownPct: Double = 0.0,
)

data class StrategicCoinSignalDetail(
  val signalDirectionHeadline: String,
  val signalBiasStrength: String,
  val shortVsMacroAlignment: String,
  val trendStructureNarrative: String,
  val recommendedStrategyTitle: String,
  val primaryEntryPlanNarrative: String,
  val breakoutTriggerNarrative: String,
  val riskInvalidationNarrative: String,
)

enum class Structural4hClassification(
  val code: String,
  val labelId: String,
) {
  VALID_BREAKOUT_BULL("VALID_BREAKOUT_BULL", "Breakout Bullish 4H Valid"),
  VALID_BREAKOUT_BEAR("VALID_BREAKOUT_BEAR", "Breakdown Bearish 4H Valid"),
  FALSE_BREAKOUT_TRAP("FALSE_BREAKOUT_TRAP", "False Breakout (Bull Trap)"),
  FALSE_BREAKDOWN_SPRING("FALSE_BREAKDOWN_SPRING", "False Breakdown (Spring)"),
  NEUTRAL_RANGE("NEUTRAL_RANGE", "Rentang Netral 4H");

  companion object {
    fun fromCode(raw: String?): Structural4hClassification =
      entries.firstOrNull { it.code.equals(raw?.trim(), ignoreCase = true) } ?: NEUTRAL_RANGE
  }
}

data class Structural4hSnapshot(
  val exchange: Exchange,
  val pair: String,
  val classification: Structural4hClassification = Structural4hClassification.NEUTRAL_RANGE,
  val r4h: Double = 0.0,
  val s4h: Double = 0.0,
  val atr4h: Double = 0.0,
  val atr4hPct: Double = 0.0,
  val ema21_4h: Double = 0.0,
  val ema50_4h: Double = 0.0,
  val rsi14_4h: Double = 50.0,
  val volumeRatio4h: Double = 1.0,
  val isOversoldLowerRange: Boolean = false,
  val entryPermitted: Boolean = false,
  val entryBlockReason: String = "",
  val crossExchangeConfirmed: Boolean = true,
  val crossExchangeVariancePct: Double? = null,
  val tier1Triggered: Boolean = false,
  val tier1PiercedLevelType: String = "NONE",
  val tier1Message: String = "",
  val tier2ConfirmedEvent: Boolean = false,
  val countdownToWibCloseMin: Int = 0,
  val nextCloseWibLabel: String = "",
)

/** Freshness thresholds for market-data HUD indicators. */
object DataFreshness {
  const val LIVE_STALE_THRESHOLD_MS: Long = 30_000L
  const val PAPER_STALE_THRESHOLD_MS: Long = 120_000L

  fun isStale(lastUpdatedMillis: Long, nowMillis: Long, isLive: Boolean): Boolean {
    if (lastUpdatedMillis <= 0L) return true
    if (nowMillis < lastUpdatedMillis) return false
    val threshold = if (isLive) LIVE_STALE_THRESHOLD_MS else PAPER_STALE_THRESHOLD_MS
    return (nowMillis - lastUpdatedMillis) > threshold
  }
}

data class MarketAnalysisState(
  val exchange: Exchange,
  val symbol: String,
  val selectedMacroTf: MacroTimeframe,
  val selectedChartTf: ChartTimeframe,
  val price: Double,
  val high24h: Double,
  val low24h: Double,
  val change24h: Double,
  val latencyMs: Long,
  val isWebSocketLive: Boolean,
  val verdict: MarketVerdict,
  val confluenceScore: Int, // -100..+100 (40% short + 60% macro)
  val summaryId: String,
  val opportunityPlan: OpportunityActionPlan,
  val marketMakerPlan: MarketMakerSpotPlan,
  val technicalBreakdown: TechnicalBreakdown,
  val chartSeriesByTf: Map<ChartTimeframe, List<ChartPoint>>,
  val shortTerm: Map<ShortTimeframe, ShortTermMomentum>,
  val longTerm: List<LongTermTrend>,
  val updatedAtMillis: Long,
  val marketRegime: MarketRegime = MarketRegime.SIDEWAYS_RANGING,
  val recommendedTradingStyle: String = MarketRegime.SIDEWAYS_RANGING.idealStyleId,
  val multiTimeframeSetups: List<MultiTimeframeSetup> = emptyList(),
  val feeSpec: ImmutableFeeSpec = ExchangeFeeRegistry.officialSpecFor(exchange, symbol),
  val estimatedSlippagePct: Double = 0.05,
  val strategyAccuracyRows: List<StrategyAccuracyRow> = emptyList(),
  val primaryAccuracyBadge: String = "",
  val recentSignalHistory: List<SignalHistoryEntry> = emptyList(),
  val isPrimaryStrategyHighRisk: Boolean = false,
  val strategicDetail: StrategicCoinSignalDetail? = null,
  val orderbookDepth: OrderbookDepthAnalysis? = null,
  val momentumIndicators: PairMomentumIndicators? = null,
  val structural4h: Structural4hSnapshot? = null,
  val smcStructure: com.example.data.quant.MarketStructureAnalysis? = null,
  val isDataValid: Boolean = true,
  val dataInvalidReasonId: String? = null,
) {
  val quoteCurrency: String
    get() = exchange.quoteCurrencyForPair(symbol)

  fun isStale(nowMillis: Long = System.currentTimeMillis()): Boolean =
    DataFreshness.isStale(updatedAtMillis, nowMillis, isLive = true)
}

enum class ScalpingStrategy(
  val id: String,
  val shortNumberLabel: String,
  val titleId: String,
  val badge: String,
  val logicSummaryId: String,
  val entryTimeframe: ShortTimeframe,
  val macroGuardrailEnabled: Boolean,
  val trailingStopEnabled: Boolean,
  val maxOpenPositions: Int,
  val capitalAllocationPct: Int,
  val usdtTpPct: Double,
  val usdtSlPct: Double,
  val idrTpPct: Double,
  val idrSlPct: Double,
) {
  MOMENTUM_IMPULSE(
    id = "momentum_impulse",
    shortNumberLabel = "STRATEGI 1",
    titleId = "Momentum Impulse (5m/10m)",
    badge = "BULLISH BREAKOUT",
    logicSummaryId = "EMA 9 cross up EMA 21 (5m & 10m), RSI 55–72, Vol ≥ 1.4x, tren D1+H4 Bullish.",
    entryTimeframe = ShortTimeframe.M5,
    macroGuardrailEnabled = true,
    trailingStopEnabled = true,
    maxOpenPositions = 3,
    capitalAllocationPct = 100,
    usdtTpPct = 2.2,
    usdtSlPct = 1.2,
    idrTpPct = 3.2,
    idrSlPct = 1.8,
  ),
  EMA_PULLBACK_TREND(
    id = "ema_pullback_trend",
    shortNumberLabel = "STRATEGI 2",
    titleId = "EMA Pullback Trend (15m/60m)",
    badge = "UPTREND STABIL",
    logicSummaryId = "1H & 4H > EMA 200, ADX > 22, koreksi 15m sentuh EMA 21 lalu tutup hijau > EMA 9.",
    entryTimeframe = ShortTimeframe.M15,
    macroGuardrailEnabled = true,
    trailingStopEnabled = false,
    maxOpenPositions = 3,
    capitalAllocationPct = 100,
    usdtTpPct = 2.4,
    usdtSlPct = 1.3,
    idrTpPct = 3.4,
    idrSlPct = 1.8,
  ),
  OVERSOLD_SUPPORT_BOUNCE(
    id = "oversold_support_bounce",
    shortNumberLabel = "STRATEGI 3",
    titleId = "Beli Rendah · Jual Tinggi (Spot)",
    badge = "BELI RENDAH · SPOT",
    logicSummaryId = "Cocok untuk Spot Indodax: beli saat harga turun ke area diskon (RSI ≤ 38 / Support 1H / Lower BB) + pantulan hijau, lalu jual di atas Break-Even + TP.",
    entryTimeframe = ShortTimeframe.M5,
    macroGuardrailEnabled = false,
    trailingStopEnabled = false,
    maxOpenPositions = 2,
    capitalAllocationPct = 100,
    usdtTpPct = 2.2,
    usdtSlPct = 1.2,
    idrTpPct = 3.2,
    idrSlPct = 1.8,
  ),
  BEARISH_CAPITULATION_BOUNCE(
    id = "bearish_capitulation_bounce",
    shortNumberLabel = "STRATEGI 4",
    titleId = "Bearish Capitulation Bounce (Defensif)",
    badge = "BEARISH MARKET",
    logicSummaryId = "1D < EMA 200, RSI 15m < 22, Vol ≥ 2.2x, ekor bawah panjang + konfirmasi hijau 5m.",
    entryTimeframe = ShortTimeframe.M5,
    macroGuardrailEnabled = false,
    trailingStopEnabled = true,
    maxOpenPositions = 1,
    capitalAllocationPct = 50,
    usdtTpPct = 2.6,
    usdtSlPct = 1.4,
    idrTpPct = 3.6,
    idrSlPct = 1.8,
  );

  fun tpFor(exchange: Exchange): Double =
    if (exchange == Exchange.INDODAX) idrTpPct else usdtTpPct

  fun slFor(exchange: Exchange): Double =
    if (exchange == Exchange.INDODAX) idrSlPct else usdtSlPct

  companion object {
    fun fromId(id: String?): ScalpingStrategy =
      entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: MOMENTUM_IMPULSE
  }
}

data class StrategyPerformanceStats(
  val tradesCount: Int = 0,
  val winsCount: Int = 0,
  val netPnlUsdt: Double = 0.0,
  val netPnlIdr: Double = 0.0,
) {
  val winRatePercent: Double
    get() = if (tradesCount == 0) 0.0 else (winsCount.toDouble() / tradesCount.toDouble()) * 100.0
}

data class VirtualWallets(
  val usdtAvailable: Double = 0.0,
  val idrAvailable: Double = 0.0,
  val usdtInitialCapital: Double = 0.0,
  val idrInitialCapital: Double = 0.0,
) {
  fun availableFor(quoteCurrency: String): Double =
    if (quoteCurrency.equals("IDR", ignoreCase = true)) idrAvailable else usdtAvailable

  fun initialFor(quoteCurrency: String): Double =
    if (quoteCurrency.equals("IDR", ignoreCase = true)) idrInitialCapital else usdtInitialCapital
}

data class BotConfig(
  val targetExchange: Exchange = Exchange.INDODAX,
  val activePairs: Set<String> = setOf("BTC/IDR", "ETH/IDR", "SOL/IDR"),
  val strategy: ScalpingStrategy = ScalpingStrategy.MOMENTUM_IMPULSE,
  val entryTimeframe: ShortTimeframe = ScalpingStrategy.MOMENTUM_IMPULSE.entryTimeframe,
  val macroGuardrailEnabled: Boolean = ScalpingStrategy.MOMENTUM_IMPULSE.macroGuardrailEnabled,
  val orderCapital: Double = 5_000_000.0,
  val capitalAllocationPct: Int = ScalpingStrategy.MOMENTUM_IMPULSE.capitalAllocationPct,
  val maxOpenPositions: Int = ScalpingStrategy.MOMENTUM_IMPULSE.maxOpenPositions,
  val stopLossPercent: Double = ScalpingStrategy.MOMENTUM_IMPULSE.idrSlPct,
  val takeProfitPercent: Double = ScalpingStrategy.MOMENTUM_IMPULSE.idrTpPct,
  val trailingStopEnabled: Boolean = ScalpingStrategy.MOMENTUM_IMPULSE.trailingStopEnabled,
  val holdUntilProfitEnabled: Boolean = false,
  val noLossSellEnabled: Boolean = false,
  val maxDailyLossPercent: Double = 3.5,
  val maxConsecutiveLosses: Int = 2,
  val lossCooldownMinutes: Int = 30,
  val trailingPullbackPercent: Double = 0.70,
  val dcaTriggerDropPct: Double = 2.5,
  val autoAltcoinMode: Boolean = false,
  val isTop7RadarSynced: Boolean = false,
  val indodaxFeeMode: String = "STANDARD_PPN_PPH",
  /** Opt-in counter-trend spot entries; false keeps full Wait-and-See in bearish regimes. */
  val allowBearishSpotReversalEntry: Boolean = false,
) {
  /** Spot is permanently NO_LOSS_SELL; the toggle cannot unlock a real Spot SL. */
  val isSpotNoLossLocked: Boolean
    get() = true

  val isProfitOnlyGuardActive: Boolean
    get() = isSpotNoLossLocked || noLossSellEnabled || holdUntilProfitEnabled

  val effectiveMarketMode: BotMarketMode
    get() = BotMarketMode.SPOT

  val effectiveMarketModeLabel: String
    get() = effectiveMarketMode.labelId

  fun withStrategyPreset(
    newStrategy: ScalpingStrategy,
    exchange: Exchange = targetExchange,
    baseNormalCapital: Double? = null,
  ): BotConfig {
    val normalCap = baseNormalCapital ?: if (capitalAllocationPct > 0) {
      orderCapital / (capitalAllocationPct / 100.0)
    } else {
      if (exchange == Exchange.INDODAX) 5_000_000.0 else 500.0
    }
    val adjustedCapital = normalCap * (newStrategy.capitalAllocationPct / 100.0)
    val resolvedMaxPositions = if (maxOpenPositions > 3 || activePairs.size > 3 || isTop7RadarSynced) {
      maxOf(maxOpenPositions, newStrategy.maxOpenPositions, activePairs.size).coerceIn(1, 7)
    } else {
      newStrategy.maxOpenPositions
    }
    return copy(
      targetExchange = exchange,
      strategy = newStrategy,
      entryTimeframe = newStrategy.entryTimeframe,
      macroGuardrailEnabled = newStrategy.macroGuardrailEnabled,
      orderCapital = adjustedCapital,
      capitalAllocationPct = newStrategy.capitalAllocationPct,
      maxOpenPositions = resolvedMaxPositions,
      stopLossPercent = newStrategy.slFor(exchange),
      takeProfitPercent = newStrategy.tpFor(exchange),
      trailingStopEnabled = if (holdUntilProfitEnabled || noLossSellEnabled) true else newStrategy.trailingStopEnabled,
    )
  }
}

data class BotDiagnosticCheck(
  val id: String,
  val label: String,
  val passed: Boolean,
  val detail: String,
)

data class BotSignalDiagnostic(
  val pair: String = "",
  val timeframeLabel: String = "5m",
  val livePrice: Double = 0.0,
  val quoteCurrency: String = "IDR",
  val rsi14: Double = 50.0,
  val supportPrice: Double = 0.0,
  val resistancePrice: Double = 0.0,
  val isReadyToBuy: Boolean = false,
  val isBlockedByMacro: Boolean = false,
  val headline: String = "",
  val detail: String = "",
  val feeRoundTripPct: Double = 0.0,
  val breakEvenGainPct: Double = 0.0,
  val expectedNetProfitPct: Double = 0.0,
  val expectedNetProfitValue: Double = 0.0,
  val checks: List<BotDiagnosticCheck> = emptyList(),
  val lastClockSyncMillis: Long = 0L,
  val lastCandleSyncMillis: Long = 0L,
)

data class BotStrategyAdvisory(
  val exchange: Exchange,
  val symbol: String,
  val quoteCurrency: String,
  val livePrice: Double,
  val marketRegime: MarketRegime,
  val confluenceScore: Int,
  val marketConditionSummaryId: String,
  val forwardOutlookId: String,
  val bullishScenarioId: String,
  val bearishScenarioId: String,
  val emaStructureLabel: String,
  val emaDetailId: String,
  val rsi14: Double,
  val rsiStatusLabel: String,
  val macdStatusLabel: String,
  val macdDetailId: String,
  val bbStatusLabel: String,
  val bbWidthPct: Double,
  val atrPct: Double,
  val volumeSpikeRatio: Double,
  val nearestSupport: Double,
  val supportDistancePct: Double,
  val nearestResistance: Double,
  val resistanceDistancePct: Double,
  val h4DirectionLabel: String,
  val d1DirectionLabel: String,
  val adx14: Double,
  val breakEvenGainPct: Double,
  val recommendedStrategy: ScalpingStrategy,
  val recommendationReasonId: String,
  val riskManagementAdviceId: String,
  val recommendedEntryTimeframe: ShortTimeframe,
  val recommendedMacroGuardrail: Boolean,
  val recommendedHoldUntilProfit: Boolean,
  val recommendedTrailingStop: Boolean,
  val recommendedTakeProfitPct: Double,
  val recommendedStopLossPct: Double,
  val recommendedMaxPositions: Int,
  val recommendedCapitalAllocationPct: Int,
  val shouldPauseAggressiveBuy: Boolean,
  val isCurrentStrategyAligned: Boolean,
  val updatedAtMillis: Long,
)

data class PortfolioStats(
  val realizedNetPnlUsdt: Double = 0.0,
  val realizedNetPnlIdr: Double = 0.0,
  val totalFeesTaxesUsdt: Double = 0.0,
  val totalFeesTaxesIdr: Double = 0.0,
  val totalTradesClosed: Int = 0,
  val totalWins: Int = 0,
  val strategyStats: Map<ScalpingStrategy, StrategyPerformanceStats> = ScalpingStrategy.entries.associateWith {
    StrategyPerformanceStats()
  },
) {
  val winRatePercent: Double
    get() = if (totalTradesClosed == 0) 0.0 else (totalWins.toDouble() / totalTradesClosed.toDouble()) * 100.0

  fun statsFor(strategy: ScalpingStrategy): StrategyPerformanceStats =
    strategyStats[strategy] ?: StrategyPerformanceStats()
}

enum class BotExecutionMode(val id: String, val labelId: String) {
  PAPER_SIMULATION("paper", "Simulasi (Paper)"),
  LIVE_SPOT_TRADE_ONLY("live_spot", "Akun Asli (Spot)");

  companion object {
    fun fromId(id: String?): BotExecutionMode =
      entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: PAPER_SIMULATION
  }
}

/** Explicit user choice when stopping a live_spot bot that still has exposure. */
enum class LiveStopChoice {
  /** Stop new entries; keep positions and exchange orders untouched. */
  PAUSE_HOLD,
  /** Stop and clear the pending buy/DCA queue tracked by the app. */
  CANCEL_PENDING,
  /** Two-step manual emergency market sell of every open live position. */
  EMERGENCY_SELL,
}

data class SpotAssetHolding(
  val exchange: Exchange,
  val asset: String,
  val freeQty: Double,
  val lockedQty: Double = 0.0,
  val totalQty: Double = freeQty + lockedQty,
  val marketPriceInQuote: Double = 0.0,
  val estimatedMarketValue: Double = 0.0,
  val change24hPct: Double = 0.0,
  val quoteCurrency: String = exchange.quoteCurrency,
  val isCashQuote: Boolean = false,
)

data class MarketPriceQuote(
  val lastPrice: Double,
  val change24hPct: Double = 0.0,
)

data class PortfolioAssetLine(
  val asset: String,
  val pair: String,
  val quantity: Double,
  val lockedQty: Double = 0.0,
  val entryPrice: Double? = null,
  val livePrice: Double,
  val marketValue: Double,
  val floatingPnlValue: Double? = null,
  val floatingPnlPct: Double? = null,
  val change24hPct: Double? = null,
  val quoteCurrency: String,
  val sourceLabel: String,
)

data class RealtimePortfolioSummary(
  val isLiveMode: Boolean,
  val isLiveAccountConnected: Boolean,
  val exchange: Exchange,
  val quoteCurrency: String,
  val cashBalance: Double,
  val activeCoinsMarketValue: Double,
  val totalEquityValue: Double,
  val floatingNetPnlValue: Double,
  val floatingNetPnlPct: Double,
  val realizedNetPnlValue: Double,
  val secondaryCashLabel: String? = null,
  val assetLines: List<PortfolioAssetLine> = emptyList(),
  val lastUpdatedMillis: Long = 0L,
  val capitalBasisValue: Double = 0.0,
  val allocatedCapitalValue: Double = 0.0,
  val estimatedExitCostValue: Double = 0.0,
  val netEquityValue: Double = totalEquityValue,
) {
  fun isStale(nowMillis: Long = System.currentTimeMillis()): Boolean =
    DataFreshness.isStale(lastUpdatedMillis, nowMillis, isLive = isLiveMode)
}

data class ClosedTradeRecord(
  val id: String,
  val exchange: Exchange,
  val pair: String,
  val strategy: ScalpingStrategy = ScalpingStrategy.MOMENTUM_IMPULSE,
  val entryPrice: Double,
  val exitPrice: Double,
  val coinQty: Double,
  val capitalAllocated: Double,
  val grossProceeds: Double,
  val entryFeeTax: Double,
  val exitFeeTax: Double,
  val totalFeeTax: Double,
  val grossPnlValue: Double,
  val netPnlValue: Double,
  val netPnlPct: Double,
  val exitReason: String,
  val openedAtLabel: String = "",
  val openedAtMillis: Long = 0L,
  val closedAtLabel: String,
  val closedAtMillis: Long,
  val isLiveOrder: Boolean = false,
  val quoteCurrency: String = exchange.quoteCurrencyForPair(pair),
  val orderId: String = "",
  val clientOrderId: String = "",
  /** True for a chunk of a position that is still open; excluded from loss-streak/win counters. */
  val isPartialSell: Boolean = false,
  val parentPositionId: String = "",
  val buyTradingFee: Double = 0.0,
  val sellTradingFee: Double = 0.0,
  val taxAmount: Double = 0.0,
)

data class ClosedTradeFeeBreakdown(
  val buyFee: java.math.BigDecimal,
  val sellFee: java.math.BigDecimal,
  val tax: java.math.BigDecimal,
  /** True when legacy aggregates were split proportionally. */
  val isEstimated: Boolean = false,
) {
  val total: java.math.BigDecimal get() = buyFee.add(sellFee).add(tax)
}

/**
 * Backward compatible fee split.
 * Legacy Indodax records only stored entry/exit aggregates, so the exit part is
 * split using the official PRO sell taker composition:
 * - IDR 0.4211% = fee+bourse 0.2111% + tax 0.21%
 * - USDT 0.2922% = fee+bourse 0.0822% + tax 0.21%
 * The sell fee absorbs the rounding remainder so buy + sell + tax == total exactly.
 */
fun ClosedTradeRecord.feeBreakdown(): ClosedTradeFeeBreakdown {
  val scale = if (quoteCurrency.equals("IDR", ignoreCase = true)) 0 else 8
  val zero = java.math.BigDecimal.ZERO.setScale(scale)
  fun bd(v: Double) = java.math.BigDecimal.valueOf(v.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0)
    .setScale(scale, java.math.RoundingMode.HALF_UP)

  val hasDetail = buyTradingFee > 0.0 || sellTradingFee > 0.0 || taxAmount > 0.0
  if (hasDetail) {
    return ClosedTradeFeeBreakdown(bd(buyTradingFee), bd(sellTradingFee), bd(taxAmount))
  }

  // Legacy total: prefer totalFeeTax; if absent, use entry+exit so old rows still show fees.
  val effectiveTotal = totalFeeTax.takeIf { it.isFinite() && it > 0.0 }
    ?: ((entryFeeTax.takeIf { it.isFinite() && it > 0.0 } ?: 0.0) +
      (exitFeeTax.takeIf { it.isFinite() && it > 0.0 } ?: 0.0))
  val totalBd = bd(effectiveTotal)
  val buyBd = bd(entryFeeTax).min(totalBd)
  val remaining = totalBd.subtract(buyBd).max(zero)
  if (remaining <= zero) {
    return ClosedTradeFeeBreakdown(buyBd, zero, zero)
  }

  val quote = quoteCurrency.trim().uppercase()
  val taxRatio = if (exchange == Exchange.INDODAX) {
    when (quote) {
      "IDR" -> java.math.BigDecimal("0.21")
        .divide(java.math.BigDecimal("0.4211"), 16, java.math.RoundingMode.HALF_UP)
      "USDT" -> java.math.BigDecimal("0.21")
        .divide(java.math.BigDecimal("0.2922"), 16, java.math.RoundingMode.HALF_UP)
      else -> null
    }
  } else {
    null
  }

  if (taxRatio == null) {
    return ClosedTradeFeeBreakdown(buyBd, remaining, zero)
  }
  val taxBd = remaining
    .multiply(taxRatio)
    .setScale(scale, java.math.RoundingMode.HALF_UP)
    .min(remaining)
    .max(zero)
  return ClosedTradeFeeBreakdown(
    buyFee = buyBd,
    sellFee = remaining.subtract(taxBd),
    tax = taxBd,
    isEstimated = true,
  )
}

data class PnlEquityPoint(
  val index: Int,
  val label: String,
  val cumulativeNetPnl: Double,
  val tradeNetPnl: Double,
  val tradeNetPnlPct: Double,
  val pair: String,
  val exitReason: String,
  val isWin: Boolean,
  val isFloatingTerminal: Boolean = false,
  /** Epoch millis of the trade (0 for the initial baseline point). */
  val atMillis: Long = 0L,
)

data class PnlAnalyticsSummary(
  val isLiveMode: Boolean,
  val quoteCurrency: String,
  val initialCapital: Double,
  val currentEquity: Double,
  val realizedGrossPnl: Double,
  val totalFeeAndTaxPaid: Double,
  val realizedNetPnl: Double,
  val floatingNetPnl: Double,
  val combinedNetPnl: Double,
  val roiPct: Double,
  val totalTrades: Int,
  val winCount: Int,
  val lossCount: Int,
  val winRatePct: Double,
  val profitFactor: Double,
  val avgWinValue: Double,
  val avgLossValue: Double,
  val bestTradeNetPnl: Double,
  val worstTradeNetPnl: Double,
  val maxDrawdownPct: Double,
  val equityCurve: List<PnlEquityPoint> = emptyList(),
  val closedTrades: List<ClosedTradeRecord> = emptyList(),
  val todayNetPnl: Double = 0.0,
  val todayNetPnlPct: Double = 0.0,
  val avgProfitPerTrade: Double = 0.0,
  val tradingFeePaid: Double = 0.0,
  val taxPaid: Double = 0.0,
)

enum class PermissionVerification(
  val labelId: String,
  val detailId: String,
) {
  VERIFIED_BY_API(
    labelId = "Trade-Only Terverifikasi API",
    detailId = "Izin Buy/Sell diverifikasi langsung dari API bursa.",
  ),
  USER_ATTESTED_ONLY(
    labelId = "Atestasi Pengguna (tidak diverifikasi API)",
    detailId = "Izin Trade-Only tidak dapat diverifikasi otomatis di bursa ini. Pastikan API hanya Buy/Sell tanpa Withdraw/Transfer dan gunakan IP whitelist.",
  ),
}

data class LiveApiConnectionStatus(
  val exchange: Exchange,
  val isConnected: Boolean = false,
  val isVerifiedTradeOnly: Boolean = false,
  /** Honest source of the Trade-Only claim; does NOT change the existing trading gate. */
  val permissionVerification: PermissionVerification = PermissionVerification.USER_ATTESTED_ONLY,
  val hasForbiddenWithdrawOrTransferPermission: Boolean = false,
  val maskedApiKey: String = "",
  val quoteBalanceAvailable: Double = 0.0,
  val quoteCurrency: String = exchange.quoteCurrency,
  val spotHoldings: List<SpotAssetHolding> = emptyList(),
  val verificationMessage: String = "Belum terhubung. Masukkan API Key Spot (Izin Buy & Sell saja).",
  val verifiedAtMillis: Long = 0L,
)

data class OpenPosition(
  val id: String,
  val exchange: Exchange,
  val pair: String,
  val strategy: ScalpingStrategy = ScalpingStrategy.MOMENTUM_IMPULSE,
  val side: String = "LONG",
  val entryPrice: Double,
  val currentPrice: Double,
  val highestPriceSeen: Double = entryPrice,
  val breakEvenPrice: Double,
  val capitalAllocated: Double,
  val acquiredCoinQty: Double,
  val entryFeeAndTaxPaid: Double,
  val roundTripFeeTaxPct: Double,
  val unrealizedNetPnlPercent: Double,
  val unrealizedNetPnlValue: Double,
  val openedAtLabel: String,
  val openedAtMillis: Long = 0L,
  val isLiveOrder: Boolean = false,
  val breakevenLocked: Boolean = false,
  val dynamicStopLossPrice: Double = 0.0,
  val minProfitableExitPrice: Double = breakEvenPrice,
  val activeTranches: Int = 1,
  val maxTranches: Int = 4,
  val trancheCapitalPctUsed: Int = 20,
  /** Wall-clock of the last filled Safety Order; 0 = legacy/no SO yet. */
  val lastSafetyOrderAtMillis: Long = 0L,
  /** Client order id of the last booked SO; replay of the same id is a no-op. */
  val lastSafetyOrderClientOrderId: String = "",
  val recoveryModeActive: Boolean = false,
  val sellBlockedCount: Int = 0,
  val lastSellGateStatus: String = "ARMED",
  val peakPriceSinceBep: Double = 0.0,
  val customStopLossPrice: Double? = null,
  val bestBidPrice: Double = currentPrice,
  val bestAskPrice: Double = currentPrice,
  val emergencyCrashBreakerEnabled: Boolean = false,
  val lastEntryPrice: Double = entryPrice,
  val sellFailureCount: Int = 0,
  val lastSellFailureAtMillis: Long = 0L,
  val nextSellRetryAtMillis: Long = 0L,
  val sellRetryExhausted: Boolean = false,
  val lastSellError: String = "",
  val qtyMismatch: Boolean = false,
  /** Exchange order identity for reconciliation (never match by pair alone). */
  val sourceOrderId: String = "",
  val clientOrderId: String = "",
  /** Origin of this holding; adopted external trades are marked [TradeSource.EXTERNAL_EXCHANGE]. */
  val source: TradeSource = TradeSource.BOT_AUTO,
)

data class ExecutionLog(
  val id: String,
  val timestamp: String,
  val exchange: Exchange,
  val pair: String,
  val action: String,
  val detailId: String,
  val feeAmount: Double,
  val taxAmount: Double,
  val price: Double,
  val status: LogStatus,
  val isLiveOrder: Boolean = false,
)

enum class PendingOrderStatus {
  SUBMITTING,
  PENDING_RECONCILE,
  UNCERTAIN,
  RECONCILED_FILLED,
  RECONCILED_NOT_FOUND,
  RECONCILE_FAILED,
}

/**
 * Durable record of a live POST whose outcome is unknown (or persisted intent
 * before POST is sent). It must survive a restart and block any second order
 * on the same pair until reconciled.
 */
data class PendingOrder(
  val clientOrderId: String,
  val exchange: Exchange,
  val pair: String,
  val side: String, // BUY or SELL
  val createdAtMillis: Long,
  val sentQuoteAmount: Double = 0.0,
  val sentCoinQty: Double = 0.0,
  /** Resting LIMIT price; 0 for market-origin pendings. */
  val limitPrice: Double = 0.0,
  /** Antri Beli level (0..2); -1 for orders that did not come from the level cards. */
  val makerLevel: Int = -1,
  val positionId: String? = null,
  val status: PendingOrderStatus = PendingOrderStatus.PENDING_RECONCILE,
  val lastMessage: String = "",
  /** True when the fill was already booked before the state save failed. */
  val alreadyBooked: Boolean = false,
  /** Actual exchange flag; conservative false (taker) when unavailable. */
  val isMaker: Boolean = false,
  val filledCoinQty: Double = 0.0,
  val filledQuoteAmount: Double = 0.0,
  /** Cumulative coin qty already booked into [positionId] from this clientOrderId. */
  val adoptedQty: Double = 0.0,
  /** [T2] Consecutive NOT_FOUND responses observed during reconciliation. */
  val notFoundConfirmations: Int = 0,
  /** [T2] Timestamp (epoch ms) of the last NOT_FOUND confirmation. */
  val lastNotFoundAtMillis: Long = 0L,
) {
  val id: String get() = clientOrderId
  val isActive: Boolean get() = status == PendingOrderStatus.SUBMITTING ||
    status == PendingOrderStatus.PENDING_RECONCILE ||
    status == PendingOrderStatus.UNCERTAIN ||
    status == PendingOrderStatus.RECONCILE_FAILED
}

data class BotState(
  val executionMode: BotExecutionMode = BotExecutionMode.PAPER_SIMULATION,
  val isRunning: Boolean = false,
  val wallets: VirtualWallets = VirtualWallets(),
  val config: BotConfig = BotConfig(),
  val stats: PortfolioStats = PortfolioStats(),
  val liveStats: PortfolioStats = PortfolioStats(),
  val openPositions: List<OpenPosition> = emptyList(),
  val executionLogs: List<ExecutionLog> = emptyList(),
  val closedTrades: List<ClosedTradeRecord> = emptyList(),
  val pendingFvgOrders: List<com.example.data.quant.PendingFvgLimitOrder> = emptyList(),
  val pendingOrders: List<PendingOrder> = emptyList(),
  /** True when pending-order JSON could not be fully trusted: block live orders. */
  val pendingOrdersCorrupt: Boolean = false,
  /** Raw corrupt entries preserved for recovery, never silently discarded. */
  val pendingOrdersCorruptRaw: String = "",
  /** True when open-position JSON could not be fully trusted: block new entries. */
  val openPositionsCorrupt: Boolean = false,
  /** Raw corrupt position records preserved across save, never silently discarded. */
  val openPositionsCorruptRaw: String = "",
  /** Separate from the 40-line general log so exit-failure evidence is retained. */
  val errorLogs: List<ExecutionLog> = emptyList(),
  /** Persistent post-exit cooldown expiry epoch millis keyed by `exchange|PAIR|LIVE|PAPER`. */
  val exitCooldownUntilByPair: Map<String, Long> = emptyMap(),
  /** Persistent latest closed entry-TF candle timestamp (epoch sec) at full exit to prevent same-candle re-entry. */
  val lastExitClosedCandleTsByPair: Map<String, Long> = emptyMap(),
  /** Per `exchange|pair` watermark of the newest successfully synced external trade (epoch ms). */
  val lastSyncedTradeTimeMsByKey: Map<String, Long> = emptyMap(),
  /** Newest adopted/seen external trade IDs per `exchange|pair`, rolling-capped. */
  val adoptedExternalTradeIdsByKey: Map<String, List<String>> = emptyMap(),
  /** Phase 1 read-only detections; never mutates positions by itself. */
  val detectedExternalTrades: List<ExternalTradeRecord> = emptyList(),
) {
  fun statsForMode(): PortfolioStats =
    if (executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) liveStats else stats

  fun isPairInExitCooldown(
    exchange: Exchange,
    pair: String,
    isLive: Boolean,
    nowMillis: Long,
    latestClosedCandleTsSec: Long? = null,
  ): Boolean {
    val key = exitCooldownKey(exchange, pair, isLive)
    val explicitUntil = exitCooldownUntilByPair[key] ?: 0L
    if (explicitUntil > 0L && nowMillis < explicitUntil) return true

    val lastExitCandleTs = lastExitClosedCandleTsByPair[key] ?: 0L
    if (latestClosedCandleTsSec != null && latestClosedCandleTsSec > 0L &&
      lastExitCandleTs > 0L && latestClosedCandleTsSec <= lastExitCandleTs
    ) {
      return true
    }

    // Backwards-compatible fallback for pre-WP5 persisted state that only recorded closedTrades.
    val latestFullSell = closedTrades.firstOrNull { rec ->
      rec.isLiveOrder == isLive &&
        !rec.isPartialSell &&
        rec.exchange == exchange &&
        rec.pair.equals(pair, ignoreCase = true) &&
        rec.closedAtMillis > 0L
    }
    if (latestFullSell != null) {
      val fallbackUntil = latestFullSell.closedAtMillis +
        exitCooldownDurationMs(latestFullSell.netPnlValue, config.lossCooldownMinutes)
      if (nowMillis < fallbackUntil) return true
    }
    return false
  }

  fun withRecordedFullExitCooldown(
    exchange: Exchange,
    pair: String,
    isLive: Boolean,
    closedAtMillis: Long,
    realizedNetPnl: Double,
    exitClosedCandleTsSec: Long? = null,
  ): BotState {
    val key = exitCooldownKey(exchange, pair, isLive)
    val cooldownMs = exitCooldownDurationMs(realizedNetPnl, config.lossCooldownMinutes)
    val nextUntil = maxOf(exitCooldownUntilByPair[key] ?: 0L, closedAtMillis + cooldownMs)
    val retentionFloor = closedAtMillis - EXIT_COOLDOWN_RETENTION_MS
    val updatedUntil = (exitCooldownUntilByPair + (key to nextUntil))
      .filterValues { it > retentionFloor }
    val updatedCandleTs = if (exitClosedCandleTsSec != null && exitClosedCandleTsSec > 0L) {
      val prevTs = lastExitClosedCandleTsByPair[key] ?: 0L
      lastExitClosedCandleTsByPair + (key to maxOf(prevTs, exitClosedCandleTsSec))
    } else {
      lastExitClosedCandleTsByPair
    }
    return copy(
      exitCooldownUntilByPair = updatedUntil,
      lastExitClosedCandleTsByPair = updatedCandleTs,
    )
  }

  fun clearingPaperExitCooldowns(): BotState = copy(
    exitCooldownUntilByPair = exitCooldownUntilByPair.filterKeys { it.endsWith("|LIVE") },
    lastExitClosedCandleTsByPair = lastExitClosedCandleTsByPair.filterKeys { it.endsWith("|LIVE") },
  )

  fun hasActivePendingOrder(
    exchange: Exchange,
    pair: String,
    side: String? = null,
  ): Boolean {
    // Fail-closed: corrupt pending data blocks every live pair until recovered.
    if (pendingOrdersCorrupt) return true
    return pendingOrders.any {
      it.isActive &&
        it.exchange == exchange &&
        it.pair.equals(pair, ignoreCase = true) &&
        (side == null || it.side.equals(side, ignoreCase = true))
    }
  }

  /** Quote locked by active manual BUY limit orders (never spendable twice). */
  fun reservedQuoteFor(
    exchange: Exchange,
    quoteCurrency: String,
    excludeClientOrderId: String? = null,
  ): Double =
    pendingOrders.filter {
      it.isActive &&
        it.side.equals("BUY", ignoreCase = true) &&
        it.clientOrderId != excludeClientOrderId &&
        it.exchange == exchange &&
        exchange.quoteCurrencyForPair(it.pair).equals(quoteCurrency, ignoreCase = true)
    }.sumOf { it.sentQuoteAmount.takeIf { v -> v.isFinite() && v > 0.0 } ?: 0.0 }

  fun freeQuoteFor(
    exchange: Exchange,
    quoteCurrency: String,
    excludeClientOrderId: String? = null,
  ): Double = (
    wallets.availableFor(quoteCurrency) -
      reservedQuoteFor(exchange, quoteCurrency, excludeClientOrderId)
    ).coerceAtLeast(0.0)

  /** Active Antri Beli maker BUY reservation on the same exchange+pair. */
  fun reservedAntriQuoteForPair(
    exchange: Exchange,
    pair: String,
  ): Double =
    pendingOrders.filter {
      it.isActive &&
        it.isMaker &&
        it.side.equals("BUY", ignoreCase = true) &&
        it.exchange == exchange &&
        it.pair.equals(pair, ignoreCase = true)
    }.sumOf { it.sentQuoteAmount.takeIf { v -> v.isFinite() && v > 0.0 } ?: 0.0 }

  /** Sequential Antri 40/40/20 base: remaining free quote plus this pair's Antri reservation. */
  fun antriBuyAllocationBase(
    exchange: Exchange,
    quoteCurrency: String,
    pair: String,
  ): Double = freeQuoteFor(exchange, quoteCurrency) + reservedAntriQuoteForPair(exchange, pair)

  companion object {
    private const val EXIT_COOLDOWN_RETENTION_MS = 7L * 24L * 3_600_000L

    fun exitCooldownKey(exchange: Exchange, pair: String, isLive: Boolean): String =
      "${exchange.id}|${pair.uppercase()}|${if (isLive) "LIVE" else "PAPER"}"

    fun exitCooldownDurationMs(realizedNetPnl: Double, lossCooldownMinutes: Int): Long =
      if (realizedNetPnl < 0.0) {
        maxOf(2, lossCooldownMinutes.coerceAtLeast(1)) * 60_000L
      } else {
        60_000L
      }
  }
}

/** Returns the latest completed candle timestamp (epoch seconds) at or before [nowMillis]. */
fun latestClosedCandleTimestampSec(
  candles: List<OhlcvCandle>,
  timeframeDurationSec: Long,
  nowMillis: Long,
): Long? {
  val nowSec = nowMillis / 1_000L
  return candles
    .filter { it.timestampSec > 0L && (timeframeDurationSec <= 0L || it.timestampSec + timeframeDurationSec <= nowSec) }
    .maxOfOrNull { it.timestampSec }
}

/** Fallback completed candle bucket (epoch seconds) when raw candles are unavailable at exit time. */
fun fallbackClosedCandleTimestampSec(
  closedAtMillis: Long,
  timeframeDurationSec: Long,
): Long? {
  if (closedAtMillis <= 0L || timeframeDurationSec <= 0L) return null
  val closedSec = closedAtMillis / 1_000L
  val bucket = (closedSec / timeframeDurationSec) * timeframeDurationSec
  return (bucket - timeframeDurationSec).takeIf { it > 0L }
}

enum class AlertSoundProfile(
  val id: String,
  val labelId: String,
  val descriptionId: String,
) {
  CHIME(
    id = "chime",
    labelId = "Chime Halus",
    descriptionId = "Nada ganda bersih untuk sinyal breakout/RSI",
  ),
  TERMINAL_BEEP(
    id = "terminal_beep",
    labelId = "Beep Terminal",
    descriptionId = "Beep quant singkat & responsif",
  ),
  URGENT_PULSE(
    id = "urgent_pulse",
    labelId = "Alarm Kritis (Triple)",
    descriptionId = "3x pulsa cepat untuk lonjakan/RSI ekstrem",
  ),
  SYSTEM_DEFAULT(
    id = "system_default",
    labelId = "Nada Sistem HP",
    descriptionId = "Menggunakan nada notifikasi bawaan perangkat",
  ),
  ;

  companion object {
    fun fromId(raw: String?): AlertSoundProfile =
      entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: CHIME
  }
}

data class MomentumAlertSettings(
  val pushNotificationsEnabled: Boolean = true,
  val inAppSoundEnabled: Boolean = true,
  val soundProfile: AlertSoundProfile = AlertSoundProfile.CHIME,
  val rsiAlertsEnabled: Boolean = true,
  val rsiOversoldThreshold: Double = 30.0,
  val rsiOverboughtThreshold: Double = 70.0,
  val breakoutAlertsEnabled: Boolean = true,
  val priceBreakoutPctThreshold: Double = 3.0,
  val cooldownMinutes: Int = 5,
  val monitorAllExchanges: Boolean = true,
) {
  fun sanitized(): MomentumAlertSettings {
    val safeOversold = rsiOversoldThreshold.coerceIn(10.0, 45.0)
    val safeOverbought = rsiOverboughtThreshold.coerceIn(maxOf(55.0, safeOversold + 10.0), 90.0)
    return copy(
      rsiOversoldThreshold = safeOversold,
      rsiOverboughtThreshold = safeOverbought,
      priceBreakoutPctThreshold = priceBreakoutPctThreshold.coerceIn(0.5, 25.0),
      cooldownMinutes = cooldownMinutes.coerceIn(1, 60),
    )
  }
}

data class AppSettings(
  val customVpsUrl: String = "",
  val apiToken: String = "",
  val autoSyncFees: Boolean = true,
  val manualFeeExchanges: Set<Exchange> = emptySet(),
  val customTakerFees: Map<Exchange, Double> = mapOf(
    Exchange.BINANCE to Exchange.BINANCE.defaultTakerFeePct,
    Exchange.HTX to Exchange.HTX.defaultTakerFeePct,
    Exchange.INDODAX to 0.4211,
  ),
  val customBuyFees: Map<Exchange, Double> = mapOf(
    Exchange.BINANCE to Exchange.BINANCE.defaultTakerFeePct,
    Exchange.HTX to Exchange.HTX.defaultTakerFeePct,
    Exchange.INDODAX to 0.2111,
  ),
  val customSellFees: Map<Exchange, Double> = mapOf(
    Exchange.BINANCE to Exchange.BINANCE.defaultTakerFeePct,
    Exchange.HTX to Exchange.HTX.defaultTakerFeePct,
    Exchange.INDODAX to 0.4211,
  ),
  val customMakerBuyFees: Map<Exchange, Double> = mapOf(
    Exchange.BINANCE to Exchange.BINANCE.defaultMakerFeePct,
    Exchange.HTX to Exchange.HTX.defaultMakerFeePct,
    Exchange.INDODAX to 0.1111,
  ),
  val customMakerSellFees: Map<Exchange, Double> = mapOf(
    Exchange.BINANCE to Exchange.BINANCE.defaultMakerFeePct,
    Exchange.HTX to Exchange.HTX.defaultMakerFeePct,
    Exchange.INDODAX to 0.3211,
  ),
  val syncedFeesByExchange: Map<Exchange, SyncedExchangeFeeSchedule> = emptyMap(),
  val alertSettings: MomentumAlertSettings = MomentumAlertSettings(),
  val manualRrRatio: Double? = null,
) {
  fun sanitizedManualRrRatio(): Double? =
    manualRrRatio?.takeIf { it.isFinite() && it in 0.8..10.0 }

  fun isManualModeFor(exchange: Exchange): Boolean =
    !autoSyncFees || (exchange in manualFeeExchanges)

  fun buyFeeFor(exchange: Exchange, pair: String = ""): Double =
    feeProfileFor(exchange, pair).entryCostPct

  fun sellFeeFor(exchange: Exchange, pair: String = ""): Double =
    feeProfileFor(exchange, pair).exitCostPct

  fun makerBuyFeeFor(exchange: Exchange, pair: String = ""): Double =
    feeProfileFor(exchange, pair).makerBuyCostPct

  fun makerSellFeeFor(exchange: Exchange, pair: String = ""): Double =
    feeProfileFor(exchange, pair).makerSellCostPct

  fun feeProfileFor(exchange: Exchange, pair: String = ""): ExchangeFeeProfile {
    if (isManualModeFor(exchange)) {
      val defaultProfile = defaultOfficialProfileFor(exchange, pair)
      val buyAllIn = (customBuyFees[exchange] ?: customTakerFees[exchange] ?: defaultProfile.entryCostPct).coerceAtLeast(0.0)
      val sellAllIn = (customSellFees[exchange] ?: customTakerFees[exchange] ?: defaultProfile.exitCostPct).coerceAtLeast(0.0)
      val makerBuyAllIn = (customMakerBuyFees[exchange] ?: defaultProfile.makerBuyCostPct).coerceAtLeast(0.0)
      val makerSellAllIn = (customMakerSellFees[exchange] ?: defaultProfile.makerSellCostPct).coerceAtLeast(0.0)
      return ExchangeFeeProfile(
        exchange = exchange,
        buyFeePct = buyAllIn,
        buyTaxPct = 0.0,
        sellFeePct = sellAllIn,
        sellTaxPct = 0.0,
        makerBuyFeePct = makerBuyAllIn,
        makerSellFeePct = makerSellAllIn,
        buyBourseFeePct = 0.0,
        sellBourseFeePct = 0.0,
        sourceLabel = "Custom Manual ${exchange.displayName}",
        isAutoSynced = false,
        isManualOverride = true,
        lastUpdatedMillis = 0L,
      )
    }

    val synced = syncedFeesByExchange[exchange]
    if (synced != null) {
      val quoteMatches = exchange != Exchange.INDODAX ||
        pair.isBlank() ||
        synced.syncedPair.isBlank() ||
        exchange.quoteCurrencyForPair(pair) == exchange.quoteCurrencyForPair(synced.syncedPair)

      if (quoteMatches) {
        return ExchangeFeeProfile(
          exchange = exchange,
          buyFeePct = synced.takerBuyFeePct.coerceAtLeast(0.0),
          buyTaxPct = synced.buyTaxPct.coerceAtLeast(0.0),
          sellFeePct = synced.takerSellFeePct.coerceAtLeast(0.0),
          sellTaxPct = synced.sellTaxPct.coerceAtLeast(0.0),
          makerBuyFeePct = synced.makerBuyFeePct.coerceAtLeast(0.0),
          makerSellFeePct = synced.makerSellFeePct.coerceAtLeast(0.0),
          buyBourseFeePct = synced.buyBourseFeePct.coerceAtLeast(0.0),
          sellBourseFeePct = synced.sellBourseFeePct.coerceAtLeast(0.0),
          sourceLabel = synced.sourceLabel,
          isAutoSynced = synced.isLiveApiSynced,
          isManualOverride = false,
          lastUpdatedMillis = synced.lastUpdatedMillis,
        )
      }
    }

    return defaultOfficialProfileFor(exchange, pair)
  }

  fun defaultOfficialProfileFor(exchange: Exchange, pair: String = ""): ExchangeFeeProfile {
    val spec = ExchangeFeeRegistry.officialSpecFor(exchange, pair)
    return ExchangeFeeProfile(
      exchange = exchange,
      buyFeePct = spec.takerFeePct + spec.bourseFeePct,
      buyTaxPct = spec.ppnBuyPct,
      sellFeePct = spec.takerFeePct + spec.bourseFeePct,
      sellTaxPct = spec.pphSellPct,
      makerBuyFeePct = spec.makerFeePct + spec.bourseFeePct,
      makerSellFeePct = spec.makerFeePct + spec.bourseFeePct,
      buyBourseFeePct = spec.bourseFeePct,
      sellBourseFeePct = spec.bourseFeePct,
      sourceLabel = spec.sourceLabel,
      isAutoSynced = true,
      isManualOverride = false,
      lastUpdatedMillis = 0L,
    )
  }
}

enum class PolicyChangeCategory(val labelId: String) {
  FEE_OR_TAX("Biaya & Pajak"),
  PAIR_STATUS_OR_MAINTENANCE("Status Pair / Maintenance"),
  ORDER_LIMIT_OR_PRECISION("Aturan Minimal Order & Presisi"),
  LISTING_OR_DELISTING("Listing / Delisting Koin"),
  OFFICIAL_ANNOUNCEMENT("Pengumuman Resmi Bursa"),
  API_SECURITY_POLICY("Kebijakan Keamanan API"),
}

enum class PolicyAlertSeverity {
  INFO,
  WARNING,
  CRITICAL,
}

data class ExchangePolicySnapshot(
  val exchange: Exchange,
  val pair: String,
  val pairStatus: String = "ONLINE", // e.g., TRADING, BREAK, ONLINE, SUSPENDED, MAINTENANCE
  val isSpotTradingAllowed: Boolean = true,
  val isSuspendedOrMaintenance: Boolean = false,
  val minOrderQuote: Double = 0.0,
  val minOrderCoin: Double = 0.0,
  val takerBuyFeePct: Double = exchange.defaultTakerFeePct,
  val takerSellFeePct: Double = exchange.defaultTakerFeePct,
  val makerBuyFeePct: Double = exchange.defaultMakerFeePct,
  val makerSellFeePct: Double = exchange.defaultMakerFeePct,
  val listedPairsCount: Int = 0,
  val latestAnnouncementId: String = "",
  val latestAnnouncementTitle: String = "",
  val latestAnnouncementUrl: String = "",
  val checkedAtMillis: Long = 0L,
)

data class ExchangePolicyAnnouncement(
  val id: String,
  val exchange: Exchange,
  val title: String,
  val url: String = "",
  val publishedLabel: String = "",
  val isHighImpactPolicy: Boolean = false,
)

data class ExchangePolicyAlert(
  val id: String,
  val exchange: Exchange,
  val pair: String,
  val category: PolicyChangeCategory,
  val severity: PolicyAlertSeverity,
  val titleId: String,
  val detailId: String,
  val previousValue: String,
  val newValue: String,
  val detectedAtMillis: Long,
  val sourceUrl: String = "",
  val isRead: Boolean = false,
)

enum class CalculatorOrderType(val labelId: String) {
  TAKER("Taker (Market)"),
  MAKER("Maker (Limit)"),
}

enum class CalculatorAmountMode(val labelId: String) {
  CAPITAL("Modal Beli"),
  COIN_QTY("Jumlah Koin"),
}

data class TradeProfitCalculation(
  val exchange: Exchange,
  val pair: String,
  val quoteCurrency: String,
  val baseCoin: String,
  val buyPrice: Double,
  val sellPrice: Double,
  val grossBuyCapital: Double,
  val netBuyForCoin: Double,
  val coinQuantity: Double,
  val buyFeeAndTaxPct: Double,
  val buyFeeAndTaxAmount: Double,
  val sellFeeAndTaxPct: Double,
  val sellFeeAndTaxAmount: Double,
  val totalFeesAndTaxPct: Double,
  val totalFeesAndTaxAmount: Double,
  val grossSellValue: Double,
  val netSellProceeds: Double,
  val grossProfitValue: Double,
  val grossProfitPct: Double,
  val netProfitValue: Double,
  val netProfitPct: Double,
  val breakEvenSellPrice: Double,
  val breakEvenGainPct: Double,
  val makerComparisonNetProfitValue: Double,
  val makerComparisonNetProfitPct: Double,
  val makerFeeSavings: Double,
)

enum class CalculatorSubMode(val labelId: String) {
  PROFIT_FEE("Profit & Fee"),
  BOTTOM_FISHING("Bottom-Fishing"),
}

enum class BottomFishingCrashSeverity(
  val labelId: String,
  val subtitleId: String,
  val atrMultiplier: Double,
  val minFloorDropPct: Double,
) {
  MODERATE("Koreksi Wajar", "Pullback sehat ke support 4H", 1.2, 3.5),
  SHARP("Breakdown Tajam", "Support jebol & panic sell 1H–4H", 2.0, 6.5),
  EXTREME("Kapitulasi Ekstrem", "Flash crash / wick panik likuidasi", 3.2, 11.0),
}

data class CrucialSupportLevel(
  val label: String,
  val price: Double,
  val discountFromLivePct: Double,
  val strengthNote: String,
  val isBreakdownWarning: Boolean = false,
)

data class BottomFishingTier(
  val layerNumber: Int,
  val label: String,
  val rationale: String,
  val entryPrice: Double,
  val discountFromLivePct: Double,
  val allocationPct: Int,
  val capitalAllocated: Double,
  val estimatedNetCoinQty: Double,
  val individualBreakEvenPrice: Double,
)

data class BottomFishingPlan(
  val exchange: Exchange,
  val pair: String,
  val quoteCurrency: String,
  val baseCoin: String,
  val livePrice: Double,
  val totalBudget: Double,
  val severity: BottomFishingCrashSeverity,
  val useMakerOrders: Boolean,
  val isBotInactive: Boolean,
  val isNoTradeZone: Boolean,
  val rsi14: Double,
  val atrPct: Double,
  val hasOrderbookBuyWall: Boolean,
  val crucialSupports: List<CrucialSupportLevel>,
  val breakdownTriggerPrice: Double,
  val breakdownTriggerPct: Double,
  val moderateDropFloorPrice: Double,
  val extremeDropFloorPrice: Double,
  val extremeDropPct: Double,
  val ladderTiers: List<BottomFishingTier>,
  val weightedAvgEntryPrice: Double,
  val combinedBreakEvenPrice: Double,
  val recommendedBounceTpPrice: Double,
  val expectedBounceNetProfitPct: Double,
  val expectedBounceNetProfitValue: Double,
  val emergencyStopLossPrice: Double,
  val buyAllNowBepPrice: Double,
  val bepImprovementPct: Double,
  val safetyHeadlineId: String,
  val safetyDetailId: String,
)

enum class AssetTierTag(
  val badgeText: String,
  val labelId: String,
) {
  UTAMA_BTC_ETH("[UTAMA · BTC/ETH]", "Aset Utama"),
  ALTCOIN_POTENSIAL("[ALTCOIN POTENSIAL]", "Altcoin Potensial"),
}

enum class BotMarketMode(
  val id: String,
  val labelId: String,
) {
  SPOT("spot", "SPOT");

  companion object {
    fun fromId(id: String?): BotMarketMode =
      entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: SPOT
  }
}

data class RiskDashboardMetrics(
  val currentDrawdownPct: Double = 0.0,
  val maxDrawdownPct: Double = 0.0,
  val sharpeRatioEstimate: Double = 0.0,
  val sharpeStatusLabel: String = "Menunggu Data (≥ 2 Trade)",
  val effectiveExposureValue: Double = 0.0,
  val totalEquityValue: Double = 0.0,
  val capitalUtilizationPct: Double = 0.0,
  val lockedRecoveryCapital: Double = 0.0,
  val lockedRecoveryPairsCount: Int = 0,
  val quoteCurrency: String = "IDR",
)

data class OrphanHolding(
  val exchange: Exchange,
  val asset: String,
  val quantity: Double,
  val estimatedValueQuote: Double = 0.0,
  val quoteCurrency: String = exchange.quoteCurrency,
)

data class ActiveSlotStatus(
  val slotIndex: Int,
  val pair: String,
  val tierTag: AssetTierTag,
  val allocatedCapital: Double,
  val quoteCurrency: String,
  val executionStatus: String,
  val isActivePosition: Boolean = false,
  val isRecoveryHolding: Boolean = false,
  val isTrapBlocked: Boolean = false,
  val targetExitPrice: Double? = null,
  val unrealizedNetPnlPct: Double? = null,
  val marketSide: String = "LONG",
  val slotBudget: Double = allocatedCapital,
  val trancheCount: Int = 0,
  val maxTranches: Int = 4,
  val remainingSoBudget: Double = 0.0,
  val remainingEntriesCount: Int = 0,
  val nextSoAmount: Double = 0.0,
  val positionId: String? = null,
)

/**
 * T0 means no position has been opened yet: "Terpakai" must be zero even though
 * the slot still reserves its full budget for the first tranche.
 */
val ActiveSlotStatus.usedCapitalForDisplay: Double
  get() = if (trancheCount <= 0) 0.0 else allocatedCapital

/** One view-model for Slot Pair Aktif AND the Posisi tab, so both can never disagree. */
data class PositionSlotMetrics(
  val slotBudget: Double,
  val usedCapital: Double,
  val remainingSoBudget: Double,
  val trancheCount: Int,
  val maxTranches: Int,
  val remainingEntriesCount: Int,
  val nextSoAmount: Double,
) {
  val isConsistent: Boolean
    get() = usedCapital >= 0.0 &&
      remainingSoBudget >= 0.0 &&
      usedCapital <= slotBudget + 1e-6 &&
      kotlin.math.abs(usedCapital + remainingSoBudget - slotBudget) < 0.01
}

fun ActiveSlotStatus.toPositionSlotMetrics(): PositionSlotMetrics = PositionSlotMetrics(
  slotBudget = slotBudget,
  usedCapital = usedCapitalForDisplay,
  remainingSoBudget = remainingSoBudget,
  trancheCount = trancheCount,
  maxTranches = maxTranches,
  remainingEntriesCount = remainingEntriesCount,
  nextSoAmount = nextSoAmount,
)

data class PerAssetDirectionalReport(
  val exchange: Exchange,
  val pair: String,
  val timeframeLabel: String,
  val marketModeLabel: String,
  val directionLabel: String,
  val confidencePct: Int,
  val point1Header: String,
  val point2Proof: String,
  val point3Target: String,
  val point4Invalidation: String,
  val point5BotStatus: String,
  val walkForwardSampleTrades: Int = 0,
  val walkForwardNetWinRatePct: Double = 0.0,
  val walkForwardNetProfitPct: Double = 0.0,
  val evaluatedAtMillis: Long = 0L,
  val walkForwardWins: Int = 0,
  val walkForwardLosses: Int = 0,
  val walkForwardTimeouts: Int = 0,
)

data class BacktestSimulationReport(
  val exchange: Exchange,
  val pair: String,
  val timeframeLabel: String,
  val quoteCurrency: String,
  val candlesEvaluated: Int,
  val initialCapital: Double,
  val totalNetProfitValue: Double,
  val totalNetProfitPct: Double,
  val totalTradesExecuted: Int,
  val winningTrades: Int,
  val winRateRiilPct: Double,
  val trapsAvoidedCount: Int,
  val maxFloatingDrawdownPct: Double,
  val maxRecoveryHoldCandles: Int,
  val maxRecoveryHoldDurationLabel: String,
  val usedLiveExchangeData: Boolean,
  val summaryNote: String,
  /** Open positions still held at the end, marked to market in total PnL. */
  val danglingPositionsCount: Int = 0,
  /** Entries rejected by the net-upside/cost guard (separate from traps avoided). */
  val costRejectedCount: Int = 0,
  val maxTrancheCountReached: Int = 0,
)



