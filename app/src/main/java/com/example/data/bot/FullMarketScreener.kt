package com.example.data.bot

import com.example.data.quant.Bullish5mLiquiditySweepResult
import com.example.data.quant.MarketStructureAnalysis
import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.MssType
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.AssetTierTag
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.OhlcvCandle
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

enum class ScreenerSignalTag(
  val labelId: String,
  val badgeText: String,
) {
  EARLY_PUMP("Early Pump", "🔥 EARLY PUMP"),
  BULLISH_MSS("Bullish MSS", "⚡ BULLISH MSS"),
  DECOUPLING("Decoupling", "🛡️ DECOUPLING"),
  OVERSOLD_BOUNCE("Oversold Bounce", "🎯 OVERSOLD BOUNCE"),
}

data class BulkMarketPairQuote(
  val exchange: Exchange,
  val symbol: String,
  val baseAsset: String,
  val quoteAsset: String,
  val lastPrice: Double,
  val highestBid: Double,
  val lowestAsk: Double,
  val quoteVolume24h: Double,
  val change24hPct: Double,
  val metadata: SpotPairMetadata = SpotPairMetadata(),
) {
  val spreadPct: Double
    get() = if (lowestAsk > 0.0 && highestBid > 0.0 && lowestAsk >= highestBid) {
      ((lowestAsk - highestBid) / lowestAsk) * 100.0
    } else {
      99.0
    }
}

data class SpotPairMetadata(
  val status: String? = "TRADING",
  val isSpotTradingAllowed: Boolean? = true,
  val riskTags: Set<String> = emptySet(),
)

data class AltcoinOpportunity(
  val exchange: Exchange,
  val symbol: String,
  val lastPrice: Double,
  val change24hPct: Double,
  val change1hPct: Double,
  val change4hPct: Double,
  val relativeStrength1hVsBtcPct: Double,
  val relativeStrength4hVsBtcPct: Double,
  val relativeStrengthVsBtcPct: Double,
  val quoteVolume24h: Double,
  val spreadPct: Double,
  val volumeSpikeRatio: Double,
  val atr15mPct: Double,
  val rsi14Closed: Double,
  val rawFormulaScore: Double,
  val potentialScore: Int,
  val tags: List<ScreenerSignalTag>,
  val primaryTag: ScreenerSignalTag?,
  val structure: MarketStructureAnalysis,
  val netProfitAfterFeePct: Double,
  val roundTripFeeTaxPct: Double,
  val hasValidEntrySetup: Boolean,
  val recommendedStrategy: ScalpingStrategy,
  val noteId: String,
  val nearestStructuralResistance: Double = 0.0,
  val resistanceDistancePct: Double = 0.0,
  val netProfitAtResistancePct: Double = netProfitAfterFeePct,
  val passesNetProfitFloor: Boolean = true,
  val isPathAMarketSpreadValid: Boolean = spreadPct <= FullMarketScreener.MAX_PATH_A_MARKET_SPREAD_PCT,
  val has1hMacroUp: Boolean = false,
  val sweep5mResult: Bullish5mLiquiditySweepResult? = null,
  val funnelSkipReasonId: String? = null,
  val tierTag: AssetTierTag = FullMarketScreener.tierTagForSymbol(symbol),
  val bestBidPrice: Double = lastPrice,
  val bestAskPrice: Double = lastPrice,
) {
  val isOptimalAtrBand: Boolean
    get() = atr15mPct in FullMarketScreener.OPTIMAL_ATR_MIN_PCT..FullMarketScreener.OPTIMAL_ATR_MAX_PCT

  val hasVolumeSpikeAnomaly: Boolean
    get() = volumeSpikeRatio >= FullMarketScreener.VOLUME_SPIKE_THRESHOLD

  val isDecouplingVsBtc: Boolean
    get() = relativeStrength1hVsBtcPct > FullMarketScreener.DECOUPLING_THRESHOLD_PCT ||
      relativeStrength4hVsBtcPct > FullMarketScreener.DECOUPLING_THRESHOLD_PCT
}

data class FullMarketScanSnapshot(
  val exchange: Exchange,
  val scannedAtMillis: Long = System.currentTimeMillis(),
  val totalUniversePairs: Int = 0,
  val stage1PassedCount: Int = 0,
  val stage2EvaluatedCount: Int = 0,
  val btcSymbol: String = if (exchange == Exchange.INDODAX) "BTC/IDR" else "BTC/USDT",
  val btcPrice: Double = 0.0,
  val btc1hChangePct: Double = 0.0,
  val btc4hChangePct: Double = 0.0,
  val btc24hChangePct: Double = 0.0,
  val opportunities: List<AltcoinOpportunity> = emptyList(),
  val pipelineStatusLine: String = "",
) {
  val top4Strip: List<AltcoinOpportunity>
    get() = top7Radar.take(4)

  val top7Radar: List<AltcoinOpportunity>
    get() {
      val mega = opportunities.filter { it.tierTag == AssetTierTag.UTAMA_BTC_ETH }.take(2)
      val alts = opportunities.filter { it.tierTag == AssetTierTag.ALTCOIN_POTENSIAL }.take(5)
      val combined = mega + alts
      return if (combined.size < 7) {
        (combined + opportunities.filter { it !in combined }).take(7)
      } else {
        combined
      }
    }

  val top5Radar: List<AltcoinOpportunity>
    get() = top7Radar
}

interface FullMarketDataProvider {
  suspend fun fetchBulkUniverseTickers(exchange: Exchange): List<BulkMarketPairQuote>
  suspend fun fetch15mCandles(exchange: Exchange, symbol: String, limit: Int = 64): List<OhlcvCandle>
  suspend fun fetchMultiTimeframeCandles(
    exchange: Exchange,
    symbol: String,
    limit: Int = 64,
  ): Map<ShortTimeframe, List<OhlcvCandle>> = mapOf(
    ShortTimeframe.M15 to fetch15mCandles(exchange, symbol, limit),
  )
}

class FullMarketScreener(
  private val indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
  private val structureAnalyzer: MarketStructureAnalyzer = MarketStructureAnalyzer(indicatorEngine),
  private val cacheTtlMs: Long = DEFAULT_CACHE_TTL_MS,
) {
  private val snapshotCache = ConcurrentHashMap<Exchange, FullMarketScanSnapshot>()

  fun getCachedSnapshot(exchange: Exchange): FullMarketScanSnapshot? = snapshotCache[exchange]

  fun invalidateCache(exchange: Exchange? = null) {
    if (exchange == null) snapshotCache.clear() else snapshotCache.remove(exchange)
  }

  suspend fun scanExchange(
    exchange: Exchange,
    provider: FullMarketDataProvider,
    settings: AppSettings = AppSettings(),
    forceRefresh: Boolean = false,
    maxStage2Candidates: Int = MAX_STAGE2_CANDIDATES,
    nowMillis: Long = System.currentTimeMillis(),
  ): FullMarketScanSnapshot = withContext(Dispatchers.IO) {
    val cached = snapshotCache[exchange]
    if (!forceRefresh && cached != null && (nowMillis - cached.scannedAtMillis) < cacheTtlMs) {
      return@withContext cached
    }

    // Stage 1: Bulk Lightweight Scan (45s cache TTL)
    val universe = provider.fetchBulkUniverseTickers(exchange)
    val btcSymbol = if (exchange == Exchange.INDODAX) "BTC/IDR" else "BTC/USDT"
    val btcBulk = universe.firstOrNull { it.symbol.equals(btcSymbol, ignoreCase = true) }
    val btc24hPct = btcBulk?.change24hPct?.takeIf { it.isFinite() } ?: 0.0

    val stage1Passed = applyStage1LiquidityAndSpreadFilter(
      exchange = exchange,
      universe = universe,
      excludeMegaCaps = false,
    )
    val cappedLimit = maxStage2Candidates.coerceIn(1, STAGE2_RADAR_FETCH_COUNT)
    val shortlisted = shortlistForStage2(
      stage1 = stage1Passed,
      btc24hPct = btc24hPct,
      limit = cappedLimit,
    )

    // Stage 2: Deep Multi-Timeframe OHLCV Analysis (5m, 15m, 1H) ONLY for Top 7 Candidates (BTC, ETH + 5 Altcoins)
    val semaphore = Semaphore(MAX_CONCURRENT_STAGE2_REQUESTS)
    val btcCandlesDeferred = async {
      semaphore.withPermit {
        runCatching { provider.fetchMultiTimeframeCandles(exchange, btcSymbol, limit = 64) }
          .getOrElse { emptyMap() }
      }
    }
    val nonBtcShortlisted = shortlisted.filterNot { it.symbol.equals(btcSymbol, ignoreCase = true) }
    val candidateCandlesDeferred = nonBtcShortlisted.mapIndexed { idx, quote ->
      async {
        if (idx > 0) delay((idx % MAX_CONCURRENT_STAGE2_REQUESTS) * REQUEST_PACING_MS)
        semaphore.withPermit {
          val multiTf = runCatching {
            provider.fetchMultiTimeframeCandles(exchange, quote.symbol, limit = 64)
          }.getOrElse { emptyMap() }
          quote to multiTf
        }
      }
    }

    val btcMultiTf = btcCandlesDeferred.await()
    val btcCandles15m = btcMultiTf[ShortTimeframe.M15].orEmpty()
    val (btc1hChange, btc4hChange) = computeClosed1hAnd4hChanges(
      candles15m = btcCandles15m,
      fallback24hPct = btc24hPct,
    )
    val btcClosedPrice = structureAnalyzer.closedSlice(btcCandles15m).lastOrNull()?.close
      ?: btcBulk?.lastPrice
      ?: 0.0

    val btcShortlistEntry = shortlisted.firstOrNull { it.symbol.equals(btcSymbol, ignoreCase = true) }
    val pairCandles = buildList {
      if (btcShortlistEntry != null) {
        add(btcShortlistEntry to btcMultiTf)
      }
      addAll(candidateCandlesDeferred.awaitAll())
    }
    val rawEvaluated = pairCandles.mapNotNull { (quote, multiTf) ->
      val c15m = multiTf[ShortTimeframe.M15].orEmpty()
      val c5m = multiTf[ShortTimeframe.M5].orEmpty()
      val c1h = multiTf[ShortTimeframe.M60].orEmpty()
      evaluateStage2Candidate(
        quote = quote,
        candles15m = c15m,
        btc1hChangePct = btc1hChange,
        btc4hChangePct = btc4hChange,
        feeProfile = settings.feeProfileFor(exchange, quote.symbol),
        candles5m = c5m,
        candles1h = c1h,
      )
    }
    val stage1Altcoins = stage1Passed.filterNot { it.baseAsset.uppercase(Locale.US) in MEGA_CAP_BASES }
    val evaluated = rawEvaluated.sortedWith(
      compareByDescending<AltcoinOpportunity> { it.isOptimalAtrBand }
        .thenByDescending { it.potentialScore }
        .thenByDescending { it.rawFormulaScore },
    )
    val evaluatedAlts = evaluated.filter { it.tierTag == AssetTierTag.ALTCOIN_POTENSIAL }

    val topAltOpp = evaluatedAlts.firstOrNull() ?: evaluated.firstOrNull()
    val pipelineLine = buildString {
      append("Radar: ${universe.size} Koin → Lolos Filter: ${stage1Altcoins.size} → Top ${minOf(7, evaluated.size)} Radar (Top 5 Alt)")
      if (topAltOpp != null) {
        append(" → ${topAltOpp.symbol} (Skor ${topAltOpp.potentialScore})")
        val tail = topAltOpp.funnelSkipReasonId ?: if (topAltOpp.hasValidEntrySetup) {
          topAltOpp.structure.summaryTag
        } else {
          "Menunggu Jejak Likuiditas Closed-Candle"
        }
        append(" → $tail")
      } else {
        append(" → Menunggu kandidat likuid...")
      }
    }

    val snapshot = FullMarketScanSnapshot(
      exchange = exchange,
      scannedAtMillis = nowMillis,
      totalUniversePairs = universe.size,
      stage1PassedCount = stage1Altcoins.size,
      stage2EvaluatedCount = evaluated.size,
      btcSymbol = btcSymbol,
      btcPrice = btcClosedPrice,
      btc1hChangePct = btc1hChange,
      btc4hChangePct = btc4hChange,
      btc24hChangePct = btc24hPct,
      opportunities = evaluated,
      pipelineStatusLine = pipelineLine,
    )
    snapshotCache[exchange] = snapshot
    snapshot
  }

  /**
   * Fail-closed metadata gate: unknown/blank status, disabled Spot trading, or a
   * Monitoring/Seed tag excludes the pair from the scanner.
   */
  /**
   * Stage 1 Liquidity & Anti-Trap Filter:
   * - Includes BTC & ETH ([UTAMA · BTC/ETH]) + all liquid Altcoins ([ALTCOIN POTENSIAL]).
   * - Excludes ONLY stablecoins and leveraged derivatives.
   * - Enforces minimum 24h quote volume (Rp 1.5B on Indodax, $150k on Binance/HTX).
   * - Enforces tight bid/ask spread <= 0.35% to reject illiquid/pump-trap orderbooks.
   */
  fun applyStage1LiquidityAndSpreadFilter(
    exchange: Exchange,
    universe: List<BulkMarketPairQuote>,
    excludeMegaCaps: Boolean = true,
  ): List<BulkMarketPairQuote> {
    val targetQuote = exchange.quoteCurrency
    val minQuoteVol = minVolumeThresholdFor(exchange)

    return universe.filter { q ->
      if (!isSpotPairEligible(q.metadata)) return@filter false
      if (!q.quoteAsset.equals(targetQuote, ignoreCase = true)) return@filter false
      val base = q.baseAsset.trim().uppercase(Locale.US)
      if (base.isBlank() || base in QuantIndicatorEngine.STABLECOIN_BASES) return@filter false
      if (excludeMegaCaps && base in MEGA_CAP_BASES) return@filter false
      if (isLeveragedToken(base)) return@filter false
      if (!q.lastPrice.isFinite() || q.lastPrice <= 0.0) return@filter false
      if (!q.highestBid.isFinite() || !q.lowestAsk.isFinite() || q.highestBid <= 0.0 || q.lowestAsk <= 0.0) {
        return@filter false
      }
      if (!q.quoteVolume24h.isFinite() || q.quoteVolume24h < minQuoteVol) return@filter false
      q.spreadPct <= MAX_ALLOWED_SPREAD_PCT
    }
  }

  /**
   * Shortlists BTC & ETH (in UTAMA slot) + Top ranked Altcoins by Relative Strength vs BTC and 24h Velocity
   * for Stage 2 OHLCV evaluation (AUTO-RADAR TOP 7: BTC, ETH + 5 Altcoins).
   */
  fun shortlistForStage2(
    stage1: List<BulkMarketPairQuote>,
    btc24hPct: Double = 0.0,
    limit: Int = MAX_STAGE2_CANDIDATES,
  ): List<BulkMarketPairQuote> {
    if (stage1.size <= limit) {
      val mega = stage1.filter { it.baseAsset.uppercase(Locale.US) in MEGA_CAP_BASES }
        .sortedBy { if (it.baseAsset.equals("BTC", ignoreCase = true)) 0 else 1 }
      val alts = stage1.filterNot { it.baseAsset.uppercase(Locale.US) in MEGA_CAP_BASES }
      return mega + alts
    }
    val mega = stage1
      .filter { it.baseAsset.uppercase(Locale.US) in MEGA_CAP_BASES }
      .sortedBy { if (it.baseAsset.equals("BTC", ignoreCase = true)) 0 else 1 }
      .take(MEGA_CAP_BASES.size)
    val altLimit = (limit - MEGA_CAP_BASES.size).coerceAtLeast(1)
    val rankedAlts = stage1
      .filterNot { it.baseAsset.uppercase(Locale.US) in MEGA_CAP_BASES }
      .sortedByDescending { q ->
        val relStrengthVsBtc = (q.change24hPct - btc24hPct).coerceIn(-25.0, 40.0)
        val velocity24h = abs(q.change24hPct).coerceAtMost(30.0)
        val spreadScore = (MAX_ALLOWED_SPREAD_PCT - q.spreadPct).coerceAtLeast(0.0) * 20.0
        val establishedBonus = if (q.baseAsset.uppercase(Locale.US) in ESTABLISHED_LARGE_CAPS) 10.0 else 0.0
        (relStrengthVsBtc * 2.4) + (velocity24h * 1.5) + spreadScore + establishedBonus
      }
      .take(altLimit)
    return mega + rankedAlts
  }

  /**
   * Stage 2 Multi-Timeframe High-Potential Detection (Closed-Candle Only):
   * - Path A (Trend Continuation & Breakout): 1H EMA20 > EMA50 + 15m/5m Full-Body Bullish MSS (Vol > 1.3x SMA20).
   * - Path B (Oversold Reversal & Capitulation Bounce): 1H Support / RSI <= 38 / Lower BB + 5m Bullish Liquidity Sweep.
   * - Enforces Net-Profit Floor >= 1.10% above Round-Trip Fee+Tax vs Nearest Structural Resistance.
   */
  fun evaluateStage2Candidate(
    quote: BulkMarketPairQuote,
    candles15m: List<OhlcvCandle>,
    btc1hChangePct: Double,
    btc4hChangePct: Double,
    feeProfile: ExchangeFeeProfile,
    includesLiveFormingCandle: Boolean = true,
    candles5m: List<OhlcvCandle> = emptyList(),
    candles1h: List<OhlcvCandle> = emptyList(),
  ): AltcoinOpportunity? {
    val closed15m = structureAnalyzer.closedSlice(
      candles = candles15m,
      includesLiveFormingCandle = includesLiveFormingCandle,
    )
    if (closed15m.size < 22) return null

    val evalCandle = closed15m.last()
    val closedPrice = evalCandle.close.takeIf { it.isFinite() && it > 0.0 } ?: quote.lastPrice
    if (closedPrice <= 0.0) return null

    // 1. Volume Spike Anomaly strictly on closed candle vs SMA(20) of prior 20 closed candles
    val prior20Vols = closed15m.dropLast(1).takeLast(20).map { it.volume }
    val sma20Vol = prior20Vols.average().takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val volumeSpikeRatio = if (sma20Vol > 0.0) {
      (evalCandle.volume / sma20Vol).coerceIn(0.05, 12.0)
    } else {
      1.0
    }

    // 2. Relative Strength / Decoupling vs BTC over 1h & 4h on closed candles
    val (alt1hChange, alt4hChange) = computeClosed1hAnd4hChanges(
      candles15m = candles15m,
      fallback24hPct = quote.change24hPct,
      includesLiveFormingCandle = includesLiveFormingCandle,
    )
    val rel1h = alt1hChange - btc1hChangePct
    val rel4h = alt4hChange - btc4hChangePct
    val relCombined = maxOf(rel1h, (rel1h * 0.65 + rel4h * 0.35))

    // 3. Optimal 15m Scalping Volatility (0.65% .. 3.20%) on closed candles
    val atr14 = indicatorEngine.calculateAtr14(closed15m, 14)
    val atr15mPct = ((atr14 / closedPrice) * 100.0).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0

    // 4. Smart Money Concept Structure (15m + optional 5m/1H)
    val structure15m = structureAnalyzer.analyze(
      candles = candles15m,
      includesLiveFormingCandle = includesLiveFormingCandle,
    )
    val structure5m = if (candles5m.size >= 12) {
      structureAnalyzer.analyze(
        candles = candles5m,
        includesLiveFormingCandle = includesLiveFormingCandle,
      )
    } else {
      null
    }
    val sweep5m = if (candles5m.size >= 12) {
      structureAnalyzer.detect5mBullishLiquiditySweep(
        candles5m = candles5m,
        includesLiveFormingCandle = includesLiveFormingCandle,
      )
    } else {
      null
    }
    val closed1h = if (candles1h.size >= 12) {
      structureAnalyzer.closedSlice(candles1h, includesLiveFormingCandle = includesLiveFormingCandle)
    } else {
      emptyList()
    }
    val has1hMacroUp = if (closed1h.size >= 25) {
      structureAnalyzer.is1hMacroEma20Above50(candles1h, includesLiveFormingCandle = includesLiveFormingCandle)
    } else {
      // Fallback when caller only provided 15m candles (e.g., compact single-TF feed)
      val closes15 = closed15m.map { it.close }
      val ema20 = indicatorEngine.calculateEmaSeries(closes15, 20).lastOrNull() ?: 0.0
      val ema50 = indicatorEngine.calculateEmaSeries(closes15, 50).lastOrNull() ?: ema20
      ema20 >= ema50
    }

    val closed5m = if (candles5m.size >= 12) {
      structureAnalyzer.closedSlice(candles5m, includesLiveFormingCandle = includesLiveFormingCandle)
    } else {
      emptyList()
    }
    val eval5m = closed5m.lastOrNull()
    val is15mBullishVol = evalCandle.close > evalCandle.open
    val is5mBullishVol = eval5m != null && eval5m.close > eval5m.open
    val bullishVol15m = if (is15mBullishVol) volumeSpikeRatio else 0.0
    val bullishVol5m = if (is5mBullishVol) (structure5m?.volumeSpikeRatioClosed ?: 0.0) else 0.0
    val effectiveVolSpike = maxOf(bullishVol15m, bullishVol5m)
    val pathAMssTriggered = has1hMacroUp &&
      (structure15m.isPathABullishMssQualified ||
        structure5m?.isPathABullishMssQualified == true ||
        structure15m.mssType == MssType.BULLISH_MSS)

    val closes15 = closed15m.map { it.close }
    val bbLower15 = indicatorEngine.calculateBollingerBandsSeries(closes15, 20, 2.0).lastOrNull()?.third ?: 0.0
    val support1hRef = if (closed1h.size >= 10) {
      closed1h.dropLast(1).takeLast(24).minOfOrNull { it.low } ?: 0.0
    } else {
      structure15m.lastSwingLow?.price ?: 0.0
    }
    val near1hSupport = support1hRef > 0.0 && ((closedPrice - support1hRef) / support1hRef) * 100.0 in -0.5..1.8
    val oversoldZone = structure15m.rsi14Closed <= 38.0 ||
      near1hSupport ||
      (bbLower15 > 0.0 && closedPrice <= bbLower15 * 1.004)
    val pathBTriggered = oversoldZone && (
      sweep5m?.isTriggered == true ||
        (candles5m.isEmpty() && structure15m.mssType == MssType.CAPITULATION_SWEEP)
      )

    // Merge effective structure so downstream orchestrator sees FVG/MSS from either 15m or 5m, and Path B tight SL
    val effectiveStructure = when {
      pathBTriggered && sweep5m?.isTriggered == true -> structure15m.copy(
        mssType = MssType.CAPITULATION_SWEEP,
        isCapitulationSweepSetup = true,
        sweepStopLossPrice = sweep5m.tightStopLossPrice,
        summaryTag = "5M SWEEP BOUNCE",
      )
      structure15m.mssType == MssType.NONE && structure5m?.isPathABullishMssQualified == true -> structure15m.copy(
        mssType = MssType.BULLISH_MSS,
        activeFvg = structure5m.activeFvg ?: structure15m.activeFvg,
        isPathABullishMssQualified = true,
        isBreakoutReady = true,
        summaryTag = "5M BULLISH MSS",
      )
      else -> structure15m
    }

    // 5. Dynamic Opportunity Score Formula:
    val spreadPct = quote.spreadPct
    val rawFormulaScore = (relCombined * 35.0) +
      (effectiveVolSpike * 25.0) +
      (atr15mPct * 25.0) -
      (spreadPct * 50.0)

    val atrFitBonus = when {
      atr15mPct in OPTIMAL_ATR_MIN_PCT..OPTIMAL_ATR_MAX_PCT -> 6.0
      atr15mPct < OPTIMAL_ATR_MIN_PCT -> -10.0
      else -> -5.0
    }
    val structureBonus = when {
      effectiveStructure.isFakeoutBlocked -> -28.0
      pathAMssTriggered && effectiveStructure.activeFvg?.isValid == true -> 15.0
      pathAMssTriggered -> 12.0
      pathBTriggered -> 11.0
      effectiveStructure.mssType == MssType.BULLISH_MSS && effectiveStructure.activeFvg?.isValid == true -> 14.0
      effectiveStructure.mssType == MssType.BULLISH_MSS -> 11.0
      effectiveStructure.mssType == MssType.CAPITULATION_SWEEP -> 10.0
      effectiveStructure.activeFvg?.isValid == true -> 8.0
      effectiveStructure.isBreakoutReady -> 5.0
      else -> 0.0
    }
    val potentialScore = ((rawFormulaScore * 0.45) + atrFitBonus + structureBonus)
      .roundToInt()
      .coerceIn(0, 100)

    // 6. Dynamic R:R vs Nearest Structural Resistance & Net Profit Floor (>= 1.10% net after fees & taxes)
    val roundTripCostPct = feeProfile.totalRoundTripPct
    val projectedGrossTpPct = maxOf(
      if (atr15mPct > 0.0) atr15mPct * 1.6 else 0.0,
      feeProfile.minRequiredTpPct + MIN_ENTRY_EXPECTED_NET_PCT,
      if (quote.exchange == Exchange.INDODAX) 3.2 else 2.2,
    ).coerceIn(roundTripCostPct + MIN_ENTRY_EXPECTED_NET_PCT, 8.5)
    val netProfitAfterFeePct = (projectedGrossTpPct - roundTripCostPct).coerceAtLeast(0.0)

    val resistanceCandles = if (closed1h.size >= 10) closed1h else closed15m
    val nearestResistance = findNearestStructuralResistanceAbove(
      closedCandles = resistanceCandles,
      referencePrice = closedPrice,
    )
    val resistanceDistPct = if (nearestResistance > closedPrice) {
      ((nearestResistance - closedPrice) / closedPrice) * 100.0
    } else {
      projectedGrossTpPct
    }
    val effectiveUpsidePct = min(projectedGrossTpPct, resistanceDistPct)
    val netAtResistancePct = (effectiveUpsidePct - roundTripCostPct).coerceAtLeast(-roundTripCostPct)
    val passesNetFloor = netAtResistancePct >= MIN_ENTRY_EXPECTED_NET_PCT

    // Path A spread cap when entering via Market Buy without FVG
    val hasValidFvg = effectiveStructure.activeFvg?.isValid == true
    val pathAMarketSpreadOk = spreadPct <= MAX_PATH_A_MARKET_SPREAD_PCT
    val pathACanEnter = pathAMssTriggered && (hasValidFvg || pathAMarketSpreadOk)

    // 7. Actionable Tags
    val tags = buildList {
      if (effectiveVolSpike >= VOLUME_SPIKE_THRESHOLD && relCombined > DECOUPLING_THRESHOLD_PCT && !effectiveStructure.isFakeoutBlocked) {
        add(ScreenerSignalTag.EARLY_PUMP)
      }
      if (effectiveStructure.mssType == MssType.BULLISH_MSS || pathAMssTriggered) {
        add(ScreenerSignalTag.BULLISH_MSS)
      }
      if (rel1h > DECOUPLING_THRESHOLD_PCT || rel4h > DECOUPLING_THRESHOLD_PCT) {
        add(ScreenerSignalTag.DECOUPLING)
      }
      if (pathBTriggered ||
        effectiveStructure.mssType == MssType.CAPITULATION_SWEEP ||
        (effectiveStructure.rsi14Closed <= 38.0 && alt1hChange > -1.0 && !effectiveStructure.isFakeoutBlocked)
      ) {
        add(ScreenerSignalTag.OVERSOLD_BOUNCE)
      }
    }

    val recommendedStrategy = when {
      pathBTriggered && effectiveStructure.rsi14Closed <= 35.0 -> ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE
      pathBTriggered || effectiveStructure.mssType == MssType.CAPITULATION_SWEEP -> ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE
      pathAMssTriggered || effectiveStructure.mssType == MssType.BULLISH_MSS || effectiveVolSpike >= VOLUME_SPIKE_THRESHOLD -> ScalpingStrategy.MOMENTUM_IMPULSE
      else -> ScalpingStrategy.EMA_PULLBACK_TREND
    }

    val funnelSkipReason = when {
      effectiveStructure.isFakeoutBlocked -> "Fakeout Sweep (Tahan)"
      !passesNetFloor -> "R:R Net ${"%.2f".format(Locale.US, netAtResistancePct)}% < 1.10% (Dekat Resistance)"
      pathAMssTriggered && !hasValidFvg && !pathAMarketSpreadOk ->
        "Spread ${"%.2f".format(Locale.US, spreadPct)}% > 0.20% (Tunggu FVG)"
      !pathACanEnter && !pathBTriggered && !effectiveStructure.hasActionableSmcSetup ->
        if (!has1hMacroUp && !oversoldZone) "1H EMA20 < EMA50 (Menunggu Setup Path A/B)"
        else "Menunggu Close Badan Penuh MSS / 5m Sweep"
      else -> null
    }

    val hasValidEntrySetup = !effectiveStructure.isFakeoutBlocked &&
      passesNetFloor &&
      netProfitAfterFeePct >= MIN_ENTRY_EXPECTED_NET_PCT &&
      (pathACanEnter ||
        pathBTriggered ||
        (effectiveVolSpike >= VOLUME_SPIKE_THRESHOLD && relCombined > DECOUPLING_THRESHOLD_PCT && pathAMarketSpreadOk) ||
        (effectiveStructure.rsi14Closed <= 38.0 && rel1h > 0.0 && pathAMarketSpreadOk))

    val note = buildString {
      append("Vol ${"%.1f".format(Locale.US, effectiveVolSpike)}x · ")
      append("vs BTC ${if (relCombined >= 0) "+" else ""}${"%.2f".format(Locale.US, relCombined)}% · ")
      append("ATR ${"%.2f".format(Locale.US, atr15mPct)}% · ")
      append(effectiveStructure.summaryTag)
    }

    return AltcoinOpportunity(
      exchange = quote.exchange,
      symbol = quote.symbol,
      lastPrice = quote.lastPrice,
      change24hPct = quote.change24hPct,
      change1hPct = alt1hChange,
      change4hPct = alt4hChange,
      relativeStrength1hVsBtcPct = rel1h,
      relativeStrength4hVsBtcPct = rel4h,
      relativeStrengthVsBtcPct = relCombined,
      quoteVolume24h = quote.quoteVolume24h,
      spreadPct = spreadPct,
      volumeSpikeRatio = effectiveVolSpike,
      atr15mPct = atr15mPct,
      rsi14Closed = effectiveStructure.rsi14Closed,
      rawFormulaScore = rawFormulaScore,
      potentialScore = potentialScore,
      tags = tags,
      primaryTag = tags.firstOrNull(),
      structure = effectiveStructure,
      netProfitAfterFeePct = netProfitAfterFeePct,
      roundTripFeeTaxPct = roundTripCostPct,
      hasValidEntrySetup = hasValidEntrySetup,
      recommendedStrategy = recommendedStrategy,
      noteId = note,
      nearestStructuralResistance = nearestResistance,
      resistanceDistancePct = resistanceDistPct,
      netProfitAtResistancePct = netAtResistancePct,
      passesNetProfitFloor = passesNetFloor,
      isPathAMarketSpreadValid = pathAMarketSpreadOk,
      has1hMacroUp = has1hMacroUp,
      sweep5mResult = sweep5m,
      funnelSkipReasonId = funnelSkipReason,
      tierTag = tierTagForSymbol(quote.symbol),
      bestBidPrice = quote.highestBid.takeIf { it.isFinite() && it > 0.0 } ?: quote.lastPrice,
      bestAskPrice = quote.lowestAsk.takeIf { it.isFinite() && it > 0.0 } ?: quote.lastPrice,
    )
  }

  fun computeClosed1hAnd4hChanges(
    candles15m: List<OhlcvCandle>,
    fallback24hPct: Double = 0.0,
    includesLiveFormingCandle: Boolean = true,
  ): Pair<Double, Double> {
    val closed = structureAnalyzer.closedSlice(candles15m, includesLiveFormingCandle = includesLiveFormingCandle)
    if (closed.size < 2) {
      return (fallback24hPct * 0.08) to (fallback24hPct * 0.25)
    }
    val latestClose = closed.last().close
    val ref1h = closed.getOrNull(closed.lastIndex - 4)?.close ?: closed.first().close
    val ref4h = closed.getOrNull(closed.lastIndex - 16)?.close ?: closed.first().close
    val chg1h = if (ref1h > 0.0) ((latestClose - ref1h) / ref1h) * 100.0 else 0.0
    val chg4h = if (ref4h > 0.0) ((latestClose - ref4h) / ref4h) * 100.0 else 0.0
    return chg1h to chg4h
  }

  private fun isLeveragedToken(base: String): Boolean {
    val suffixes = listOf("UP", "DOWN", "BULL", "BEAR", "3L", "3S", "2L", "2S", "5L", "5S")
    return suffixes.any { suffix ->
      base.length > suffix.length + 1 && base.endsWith(suffix)
    }
  }

  companion object {
    const val DEFAULT_CACHE_TTL_MS = 45_000L
    const val MAX_STAGE2_CANDIDATES = 7
    const val STAGE2_RADAR_FETCH_COUNT = 9
    const val MAX_CONCURRENT_STAGE2_REQUESTS = 2
    const val REQUEST_PACING_MS = 85L

    const val MIN_VOLUME_INDODAX_IDR = 1_500_000_000.0
    const val MIN_VOLUME_USD = 150_000.0
    const val MAX_ALLOWED_SPREAD_PCT = 0.35
    const val MAX_PATH_A_MARKET_SPREAD_PCT = 0.20
    const val MIN_ENTRY_EXPECTED_NET_PCT = 1.10

    const val VOLUME_SPIKE_THRESHOLD = 2.0
    const val DECOUPLING_THRESHOLD_PCT = 1.0
    const val OPTIMAL_ATR_MIN_PCT = 0.65
    const val OPTIMAL_ATR_MAX_PCT = 3.20

    val MEGA_CAP_BASES = setOf("BTC", "ETH")
    /** Established large caps get priority in alt ranking, without shrinking the alt radar. */
    val ESTABLISHED_LARGE_CAPS = MEGA_CAP_BASES + setOf(
      "BNB", "SOL", "XRP", "ADA", "AVAX", "DOT", "LINK", "LTC", "BCH", "TRX",
    )
    val EXCLUDED_MEGA_CAPS = MEGA_CAP_BASES

    fun tierTagForSymbol(symbol: String): AssetTierTag {
      val base = symbol.substringBefore('/').trim().uppercase(Locale.US)
      return if (base in MEGA_CAP_BASES) AssetTierTag.UTAMA_BTC_ETH else AssetTierTag.ALTCOIN_POTENSIAL
    }

    fun minVolumeThresholdFor(exchange: Exchange): Double =
      if (exchange == Exchange.INDODAX) MIN_VOLUME_INDODAX_IDR else MIN_VOLUME_USD

    /**
     * Fail-closed metadata gate: unknown/blank status, disabled Spot trading, or a
     * Monitoring/Seed tag excludes the pair from the scanner.
     */
    fun isSpotPairEligible(metadata: SpotPairMetadata): Boolean {
      val status = metadata.status?.trim()?.uppercase(Locale.US).orEmpty()
      if (status != "TRADING" && status != "ONLINE") return false
      if (metadata.isSpotTradingAllowed == false) return false
      val tags = metadata.riskTags.map { it.trim().uppercase(Locale.US) }
      return tags.none { it == "MONITORING" || it == "SEED" }
    }

    /**
     * Finds the nearest closed-candle fractal swing high (or 24-bar peak) strictly above [referencePrice]
     * so the Net-Profit Gatekeeper can reject trades capped below `Total_Fee_Tax_Pct + 1.10%`.
     * Returns `0.0` when price has broken out above all prior closed structure (no overhead cap).
     */
    fun findNearestStructuralResistanceAbove(
      closedCandles: List<OhlcvCandle>,
      referencePrice: Double,
      includeLastCandle: Boolean = false,
    ): Double {
      if (closedCandles.size < 7 || !referencePrice.isFinite() || referencePrice <= 0.0) return 0.0
      val source = if (includeLastCandle) closedCandles else closedCandles.dropLast(1)
      val window = source.takeLast(48)
      if (window.size < 5) return 0.0
      val fractalHighs = mutableListOf<Double>()
      for (i in 2..window.lastIndex - 2) {
        val c = window[i]
        if (c.high >= window[i - 2].high && c.high >= window[i - 1].high &&
          c.high >= window[i + 1].high && c.high >= window[i + 2].high &&
          c.high > referencePrice * 1.0015
        ) {
          fractalHighs.add(c.high)
        }
      }
      if (fractalHighs.isNotEmpty()) {
        return fractalHighs.min()
      }
      val recentPeak = window.maxOfOrNull { it.high } ?: 0.0
      return if (recentPeak > referencePrice * 1.0015) recentPeak else 0.0
    }
  }
}
