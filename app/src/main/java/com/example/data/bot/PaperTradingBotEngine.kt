package com.example.data.bot

import com.example.data.network.InvalidOrderExecutionException
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.quant.BearishCandlePattern
import com.example.data.quant.BearishDecisionGuard
import com.example.data.quant.BearishEntryGate
import com.example.data.quant.BearishSpotDecision
import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.MssType
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.ExecutionLog
import com.example.model.LogStatus
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.OhlcvCandle
import com.example.model.OpenPosition
import com.example.model.PendingOrderStatus
import com.example.model.PortfolioStats
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.StrategyPerformanceStats
import com.example.model.VirtualWallets
import com.example.model.fallbackClosedCandleTimestampSec
import com.example.model.latestClosedCandleTimestampSec
import com.example.util.CurrencyFormatter
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs

/** One place for the Safety Order affordability check: manual BUY reservations count. */
internal fun canAffordSafetyOrder(
  state: BotState,
  exchange: Exchange,
  quoteCurrency: String,
  safetyCap: Double,
): Boolean =
  safetyCap.isFinite() && safetyCap > 0.0 &&
    state.freeQuoteFor(exchange, quoteCurrency) + 1e-6 >= safetyCap

class PaperTradingBotEngine(
  private val indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
  private val orchestrator: AdaptiveBotOrchestrator = AdaptiveBotOrchestrator(),
  private val recoveryManager: PositionRecoveryManager = PositionRecoveryManager(),
  private val multiSlotManager: MultiSlotPortfolioManager = MultiSlotPortfolioManager(),
  val costGuard: MultiExchangeCostGuard = MultiExchangeCostGuard(),
  val liquidityEngine: RawLiquidityEngine = RawLiquidityEngine(indicatorEngine),
) {

  fun clearCooldownForPair(exchange: Exchange, pair: String) = Unit

  /**
   * SO 2-4 average-down is independent of a fresh long-entry trigger.
   * [isLongEntryAuthorized] is retained for call-site compatibility and is ignored.
   * BULL_TRAP and the bearish gate still block.
   */
  internal fun isSafetyOrderConfirmed(
    isLongEntryAuthorized: Boolean,
    isBullTrapDetected: Boolean,
    bearishGateBlocked: Boolean,
  ): Boolean {
    // Parameter kept so existing call sites stay source-compatible after WP20 decoupling.
    @Suppress("UNUSED_PARAMETER")
    val ignoredLongEntry = isLongEntryAuthorized
    return !isBullTrapDetected && !bearishGateBlocked
  }

  /**
   * Default trail stays 0.70%. When macro D1 is UPTREND and the configured value is
   * still the 0.70% default, widen to 1.15% so a healthy trend is not shaken out.
   * Custom user values are left unchanged. NO_LOSS_SELL +0.80% net floor is enforced
   * separately by Cost Guard before any trailing exit.
   */
  internal fun effectiveTrailingPullbackPercent(
    configured: Double,
    d1Direction: MacroDirection?,
  ): Double {
    val base = configured.coerceIn(
      BotRiskEvaluator.MIN_TRAILING_PULLBACK_PCT,
      BotRiskEvaluator.MAX_TRAILING_PULLBACK_PCT,
    )
    return if (d1Direction == MacroDirection.UPTREND && kotlin.math.abs(base - 0.70) < 0.001) {
      1.15
    } else {
      base
    }
  }

  /**
   * Executor-side SSOT: totalEquity = freeCash + activeUsedCapital, then
   * allocatedEquity × pct ÷ activeSlots. No 0.9 buffer here; that buffer belongs
   * only to the Ammo Guard, not to the 4-tranche slot budget.
   */
  internal fun resolveCapitalPlan(
    cfg: BotConfig,
    state: BotState,
    freeCash: Double,
    quote: String,
    isLive: Boolean = false,
  ): CapitalPlan {
    val activeUsed = state.openPositions
      .filter { it.exchange == cfg.targetExchange && it.isLiveOrder == isLive }
      .sumOf { it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0 }
    val slots = if (cfg.autoAltcoinMode) {
      1
    } else {
      cfg.activePairs.size.coerceIn(1, CapitalSplitMath.DEFAULT_MAX_SLOTS)
    }
    return buildCapitalPlan(
      freeCash = freeCash,
      activeUsedCapital = activeUsed,
      allocationPct = cfg.capitalAllocationPct,
      activeSlots = slots,
      quoteCurrency = quote,
    )
  }

  fun updatePositionsWithLivePrices(
    botState: BotState,
    livePricesByKey: Map<String, Double>,
    settings: AppSettings,
    bestBidAskByKey: Map<String, Pair<Double, Double>> = emptyMap(),
  ): BotState {
    if (botState.openPositions.isEmpty()) return botState

    val updated = botState.openPositions.map { pos ->
      val key = "${pos.exchange.id}|${pos.pair}"
      val rawLive = livePricesByKey[key]
      val livePrice = rawLive?.takeIf { it.isFinite() && it > 0.0 }
        ?: pos.currentPrice.takeIf { it.isFinite() && it > 0.0 }
        ?: pos.entryPrice.coerceAtLeast(1e-9)
      val bidAsk = bestBidAskByKey[key]
      val liveBestBid = bidAsk?.first?.takeIf { it.isFinite() && it > 0.0 } ?: livePrice
      val liveBestAsk = bidAsk?.second?.takeIf { it.isFinite() && it > 0.0 } ?: livePrice

      val highestSeen = maxOf(
        pos.highestPriceSeen.takeIf { it.isFinite() && it > 0.0 } ?: livePrice,
        livePrice,
      )
      val feeProfile = settings.feeProfileFor(pos.exchange, pos.pair)
      val tempPos = pos.copy(
        currentPrice = livePrice,
        bestBidPrice = liveBestBid,
        bestAskPrice = liveBestAsk,
      )
      val exitEval = costGuard.evaluateExitPermission(
        position = tempPos,
        bestBidPrice = liveBestBid,
        feeProfile = feeProfile,
      )

      val netPnlPct = exitEval.estimatedNetProfitPct.takeIf { it.isFinite() } ?: 0.0
      val netPnlValue = (pos.capitalAllocated * (netPnlPct / 100.0)).takeIf { it.isFinite() } ?: 0.0
      val breakEven = exitEval.trueBreakEvenPrice.takeIf { it.isFinite() && it > 0.0 } ?: pos.breakEvenPrice
      val minExit = exitEval.minProfitableExitPrice.takeIf { it.isFinite() && it > 0.0 } ?: breakEven

      // Once price falls back under the net-profit floor the trailing lock is released
      // and the peak restarts from zero (parity with Python process_market_tick).
      // Spot NO_LOSS_SELL still hard-blocks every sell below minExit.
      val isBelowMinExit = liveBestBid < minExit
      val bepLocked = !isBelowMinExit &&
        (pos.breakevenLocked || exitEval.permission == CostGuardExitPermission.PROFIT_TARGET_MET)
      val nextPeakSinceBep = if (bepLocked) {
        maxOf(pos.peakPriceSinceBep.takeIf { it.isFinite() && it > 0.0 } ?: liveBestBid, liveBestBid)
      } else {
        0.0
      }
      val dynamicSl = if (bepLocked) {
        maxOf(
          pos.dynamicStopLossPrice.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
          minExit,
        )
      } else {
        pos.dynamicStopLossPrice.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      }

      val isTargetCleared = exitEval.permission == CostGuardExitPermission.PROFIT_TARGET_MET
      val inRecovery = !isTargetCleared
      tempPos.copy(
        highestPriceSeen = highestSeen,
        breakEvenPrice = breakEven,
        minProfitableExitPrice = minExit,
        roundTripFeeTaxPct = feeProfile.totalRoundTripPct,
        unrealizedNetPnlPercent = netPnlPct,
        unrealizedNetPnlValue = netPnlValue,
        breakevenLocked = bepLocked,
        dynamicStopLossPrice = dynamicSl,
        peakPriceSinceBep = nextPeakSinceBep,
        recoveryModeActive = inRecovery,
        lastSellGateStatus = if (isTargetCleared) "PROFIT_FLOOR_CLEARED" else "HOLDING_RECOVERY",
      )
    }

    return botState.copy(openPositions = updated)
  }

  fun computeMinProfitableExitPrice(
    exchange: Exchange,
    avgEntryPrice: Double,
    breakEvenPrice: Double,
    roundTripPct: Double,
    feeProfile: com.example.model.ExchangeFeeProfile? = null,
    pair: String = "",
  ): Double {
    if (!avgEntryPrice.isFinite() || avgEntryPrice <= 0.0) {
      return breakEvenPrice.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    }
    val schedule = costGuard.resolveCostSchedule(
      exchange = exchange,
      feeProfile = feeProfile,
    )
    val raw = costGuard.computeMinProfitableLongSellPrice(avgEntryPrice, schedule)
    val quote = if (pair.isNotBlank()) {
      exchange.quoteCurrencyForPair(pair)
    } else if (exchange == Exchange.INDODAX) {
      "IDR"
    } else {
      "USDT"
    }
    val tick = when {
      exchange == Exchange.INDODAX && quote.equals("IDR", ignoreCase = true) -> BigDecimal.ONE
      exchange == Exchange.INDODAX && quote.equals("USDT", ignoreCase = true) -> BigDecimal("0.01")
      else -> BigDecimal("0.00000001")
    }
    val bdRaw = BigDecimal.valueOf(raw)
    return bdRaw.divide(tick, 0, RoundingMode.CEILING)
      .multiply(tick, MathContext.DECIMAL128)
      .toDouble()
      .coerceAtLeast(avgEntryPrice)
  }

  fun evaluatePendingLimitBuys(
    state: BotState,
    livePrices: Map<String, Double>,
    settings: AppSettings,
    newEntryBlocked: Boolean = false,
  ): BotState {
    if (state.executionMode != BotExecutionMode.PAPER_SIMULATION) return state
    if (newEntryBlocked) return state
    var working = state
    val candidates = state.pendingOrders.filter {
      it.isActive && it.side.equals("BUY", ignoreCase = true) &&
        it.limitPrice.isFinite() && it.limitPrice > 0.0 &&
        it.sentQuoteAmount.isFinite() && it.sentQuoteAmount > 0.0
    }
    for (pending in candidates) {
      val live = livePrices["${pending.exchange.id}|${pending.pair}"]
        ?.takeIf { it.isFinite() && it > 0.0 } ?: continue
      if (live > pending.limitPrice) continue
      val quote = pending.exchange.quoteCurrencyForPair(pending.pair)
      val spend = pending.sentQuoteAmount
      if (working.freeQuoteFor(
          pending.exchange,
          quote,
          excludeClientOrderId = pending.clientOrderId,
        ) + 1e-6 < spend
      ) continue

      val feeProfile = settings.feeProfileFor(pending.exchange, pending.pair)
      val makerFeeRate = BigDecimal.valueOf(feeProfile.makerBuyCostPct)
        .divide(HUNDRED, MathContext.DECIMAL128)
        .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
      val fee = BigDecimal.valueOf(spend)
        .multiply(makerFeeRate, MathContext.DECIMAL128)
        .setScale(8, RoundingMode.HALF_UP)
        .toDouble()
      val netCoinBudget = (spend - fee).coerceAtLeast(0.0)
      val coinQty = netCoinBudget / pending.limitPrice
      if (!coinQty.isFinite() || coinQty <= 0.0) continue

      val existing = working.openPositions.firstOrNull {
        !it.isLiveOrder &&
          it.exchange == pending.exchange &&
          it.pair.equals(pending.pair, ignoreCase = true)
      }
      val positions = if (existing == null) {
        val bep = pending.limitPrice * (1.0 + feeProfile.totalRoundTripPct / 100.0)
        val minExit = computeMinProfitableExitPrice(
          exchange = pending.exchange,
          avgEntryPrice = pending.limitPrice,
          breakEvenPrice = bep,
          roundTripPct = feeProfile.totalRoundTripPct,
          feeProfile = feeProfile,
          pair = pending.pair,
        )
        listOf(
          OpenPosition(
            id = "pos-sim-${System.nanoTime()}",
            exchange = pending.exchange,
            pair = pending.pair,
            strategy = working.config.strategy,
            side = "LONG",
            entryPrice = pending.limitPrice,
            currentPrice = pending.limitPrice,
            highestPriceSeen = pending.limitPrice,
            breakEvenPrice = bep,
            capitalAllocated = spend,
            acquiredCoinQty = coinQty,
            entryFeeAndTaxPaid = fee,
            roundTripFeeTaxPct = feeProfile.totalRoundTripPct,
            unrealizedNetPnlPercent = 0.0,
            unrealizedNetPnlValue = -fee,
            openedAtLabel = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
            minProfitableExitPrice = minExit,
            activeTranches = 1,
            maxTranches = 4,
            trancheCapitalPctUsed = 20,
            lastEntryPrice = pending.limitPrice,
          ),
        ) + working.openPositions
      } else {
        val totalQty = existing.acquiredCoinQty + coinQty
        val totalCap = existing.capitalAllocated + spend
        val totalFee = existing.entryFeeAndTaxPaid + fee
        val newAvg = ((existing.entryPrice * existing.acquiredCoinQty) + (pending.limitPrice * coinQty)) /
          totalQty.coerceAtLeast(1e-12)
        val exitCost = BigDecimal.valueOf(feeProfile.exitCostPct)
          .divide(HUNDRED, MathContext.DECIMAL128)
          .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
        val denom = BigDecimal.ONE.subtract(exitCost, MathContext.DECIMAL128).max(MIN_DENOM_FACTOR)
        val newBep = BigDecimal.valueOf(totalCap)
          .divide(BigDecimal.valueOf(totalQty).multiply(denom, MathContext.DECIMAL128), 8, RoundingMode.HALF_UP)
          .toDouble()
        val newMinExit = computeMinProfitableExitPrice(
          exchange = pending.exchange,
          avgEntryPrice = newAvg,
          breakEvenPrice = newBep,
          roundTripPct = feeProfile.totalRoundTripPct,
          feeProfile = feeProfile,
          pair = pending.pair,
        )
        working.openPositions.map {
          if (it.id == existing.id) {
            it.copy(
              entryPrice = newAvg,
              lastEntryPrice = pending.limitPrice,
              currentPrice = pending.limitPrice,
              breakEvenPrice = newBep,
              minProfitableExitPrice = newMinExit,
              capitalAllocated = totalCap,
              acquiredCoinQty = totalQty,
              entryFeeAndTaxPaid = totalFee,
              activeTranches = (it.activeTranches + 1).coerceAtMost(it.maxTranches),
              trancheCapitalPctUsed = (it.trancheCapitalPctUsed + 20).coerceAtMost(100),
              lastSafetyOrderClientOrderId = pending.clientOrderId,
            )
          } else {
            it
          }
        }
      }

      val debited = if (quote.equals("IDR", ignoreCase = true)) {
        working.wallets.copy(idrAvailable = (working.wallets.idrAvailable - spend).coerceAtLeast(0.0))
      } else {
        working.wallets.copy(usdtAvailable = (working.wallets.usdtAvailable - spend).coerceAtLeast(0.0))
      }
      working = working.copy(
        wallets = debited,
        openPositions = positions,
        pendingOrders = working.pendingOrders.map {
          if (it.clientOrderId == pending.clientOrderId) {
            it.copy(
              status = PendingOrderStatus.RECONCILED_FILLED,
              filledCoinQty = coinQty,
              filledQuoteAmount = spend,
              lastMessage = "Simulasi limit BUY fill.",
            )
          } else {
            it
          }
        },
      )
    }
    return working
  }

  fun evaluatePaperExitsOnly(
    currentState: BotState,
    livePricesByKey: Map<String, Double>,
    settings: AppSettings,
    atrPctByKey: Map<String, Double> = emptyMap(),
    bestBidAskByKey: Map<String, Pair<Double, Double>> = emptyMap(),
    catastrophicBreakerPairs: Set<String> = emptySet(),
    d1DirectionByKey: Map<String, MacroDirection> = emptyMap(),
  ): Pair<BotState, Boolean> {
    var state = updatePositionsWithLivePrices(currentState, livePricesByKey, settings, bestBidAskByKey)
    var changed = false

    if (!state.isRunning || state.executionMode != BotExecutionMode.PAPER_SIMULATION) {
      return state to changed
    }

    val toClose = mutableListOf<Triple<OpenPosition, String, LogStatus>>()
    state.openPositions.filter { !it.isLiveOrder }.forEach { pos ->
      if (state.hasActivePendingOrder(pos.exchange, pos.pair, side = "SELL")) return@forEach
      val key = "${pos.exchange.id}|${pos.pair}"
      val feeProfile = settings.feeProfileFor(pos.exchange, pos.pair)
      val exitEval = costGuard.evaluateExitPermission(
        position = pos,
        bestBidPrice = pos.bestBidPrice.takeIf { it > 0.0 } ?: pos.currentPrice,
        feeProfile = feeProfile,
        isCatastrophicCircuitBreakerTriggered = key in catastrophicBreakerPairs,
      )

      // TRUE_NET_PROFIT_FLOOR: Never sell below BEP or below +0.80% pure net profit on TP, Trailing, SL, or Pause
      if (exitEval.permission != CostGuardExitPermission.PROFIT_TARGET_MET) {
        return@forEach
      }

      val effectiveTpPct = maxOf(state.config.takeProfitPercent, MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT + pos.roundTripFeeTaxPct)
      val baseTrail = state.config.trailingPullbackPercent.coerceIn(
        BotRiskEvaluator.MIN_TRAILING_PULLBACK_PCT,
        BotRiskEvaluator.MAX_TRAILING_PULLBACK_PCT,
      )
      val grossMovePct = if (pos.entryPrice > 0.0) {
        ((exitEval.referenceBidOrAskPrice - pos.entryPrice) / pos.entryPrice) * 100.0
      } else {
        0.0
      }
      val defaultCallbackPct = if (pos.exchange == Exchange.INDODAX) 0.50 else 0.35
      val d1Trail = effectiveTrailingPullbackPercent(baseTrail, d1DirectionByKey[key])
      val trailingPullbackLimit = maxOf(d1Trail, defaultCallbackPct)
      val minExit = exitEval.minProfitableExitPrice

      val peakRef = if (pos.breakevenLocked && pos.peakPriceSinceBep > 0.0) {
        pos.peakPriceSinceBep
      } else {
        pos.peakPriceSinceBep.takeIf { it.isFinite() && it > 0.0 }
          ?: pos.highestPriceSeen.takeIf { it.isFinite() && it > 0.0 }
          ?: exitEval.referenceBidOrAskPrice
      }
      val retraceFromPeakPct = if (peakRef > 0.0) {
        ((peakRef - exitEval.referenceBidOrAskPrice) / peakRef) * 100.0
      } else {
        0.0
      }

      when {
        state.config.trailingStopEnabled &&
          (pos.breakevenLocked || exitEval.estimatedNetProfitPct >= SMART_TRAILING_ARM_NET_PCT) &&
          retraceFromPeakPct >= trailingPullbackLimit -> {
          toClose += Triple(pos, "TRAILING TAKE-PROFIT (+0.80% FLOOR)", LogStatus.SUCCESS)
        }
        !state.config.trailingStopEnabled && grossMovePct >= effectiveTpPct -> {
          toClose += Triple(pos, "TAKE PROFIT NET (+0.80% FLOOR)", LogStatus.SUCCESS)
        }
        pos.breakevenLocked && pos.dynamicStopLossPrice > 0.0 &&
          exitEval.referenceBidOrAskPrice <= maxOf(minExit, pos.dynamicStopLossPrice) -> {
          toClose += Triple(pos, "PROFIT FLOOR LOCK HIT", LogStatus.SUCCESS)
        }
      }
    }

    toClose.forEach { (pos, action, status) ->
      state = closePositionInternal(
        currentState = state,
        positionId = pos.id,
        actionLabel = action,
        status = status,
        settings = settings,
        isCatastrophicCircuitBreakerTriggered = "${pos.exchange.id}|${pos.pair}" in catastrophicBreakerPairs,
      )
      changed = true
    }
    return state to changed
  }

  fun evaluateBotWithRealMarket(
    currentState: BotState,
    analysis: MarketAnalysisState,
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
    longTermCandles: Map<MacroTimeframe, List<OhlcvCandle>>,
    livePricesByKey: Map<String, Double>,
    settings: AppSettings,
    atrPctByKey: Map<String, Double> = emptyMap(),
    scanSnapshot: FullMarketScanSnapshot? = null,
    bestBidAskByKey: Map<String, Pair<Double, Double>> = emptyMap(),
    catastrophicBreakerPairs: Set<String> = emptySet(),
    nowMillis: Long = System.currentTimeMillis(),
    newEntryBlockReason: String? = null,
  ): Pair<BotState, Boolean> {
    // 1. Check TP / Auto-BEP / SL / Trailing Stop exits ONLY on Paper open positions
    val mergedAtrMap = atrPctByKey + mapOf("${analysis.exchange.id}|${analysis.symbol}" to analysis.technicalBreakdown.atrPct)
    val d1Direction = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.D1 }?.direction
    val d1DirectionByKey = if (d1Direction != null) {
      mapOf("${analysis.exchange.id}|${analysis.symbol}" to d1Direction)
    } else {
      emptyMap()
    }
    var (state, changed) = evaluatePaperExitsOnly(
      currentState = currentState,
      livePricesByKey = livePricesByKey,
      settings = settings,
      atrPctByKey = mergedAtrMap,
      bestBidAskByKey = bestBidAskByKey,
      catastrophicBreakerPairs = catastrophicBreakerPairs,
      d1DirectionByKey = d1DirectionByKey,
    )

    if (!state.isRunning || state.executionMode != BotExecutionMode.PAPER_SIMULATION) {
      return state to changed
    }

    if (!analysis.price.isFinite() || analysis.price <= 0.0) {
      return state to changed
    }

    // 1b. Reconcile any pending Smart Money FVG Limit Orders (6-candle TTL)
    val pairKey = "${analysis.exchange.id}|${analysis.symbol}"
    val m15Candles = shortTermCandles[ShortTimeframe.M15].orEmpty()
    if (state.pendingFvgOrders.any { "${it.exchangeId}|${it.pair}" == pairKey } && m15Candles.size >= 6) {
      val recon = orchestrator.reconcilePendingFvgOrders(
        existingOrders = state.pendingFvgOrders,
        candlesByExchangePair = mapOf(pairKey to m15Candles),
        livePricesByKey = livePricesByKey + (pairKey to analysis.price),
      )
      if (recon.activePendingOrders != state.pendingFvgOrders || recon.filledOrders.isNotEmpty() || recon.expiredOrInvalidatedNotes.isNotEmpty()) {
        state = state.copy(pendingFvgOrders = recon.activePendingOrders)
        changed = true
      }
      recon.expiredOrInvalidatedNotes.forEach { note ->
        val expLog = ExecutionLog(
          id = "log-${System.nanoTime()}",
          timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
          exchange = analysis.exchange,
          pair = analysis.symbol,
          action = "FVG LIMIT BATAL / TTL",
          detailId = note,
          feeAmount = 0.0,
          taxAmount = 0.0,
          price = analysis.price,
          status = LogStatus.SKIPPED,
          isLiveOrder = false,
        )
        state = state.copy(executionLogs = (listOf(expLog) + state.executionLogs).take(40))
      }
      recon.filledOrders.forEach { (fvgOrder, fillPrice) ->
        val paperPosNow = state.openPositions.filter { !it.isLiveOrder }
        val quote = state.config.targetExchange.quoteCurrencyForPair(analysis.symbol)
        val fillSlotPlan = if (state.config.autoAltcoinMode) {
          multiSlotManager.computeAllocationPlan(
            exchange = state.config.targetExchange,
            quoteCurrency = quote,
            freeCashBalance = state.freeQuoteFor(state.config.targetExchange, quote),
            openPositions = paperPosNow,
            pendingFvgPairs = state.pendingFvgOrders.map { it.pair }.toSet(),
            radarCandidates = scanSnapshot?.top7Radar.orEmpty(),
            requestedMaxSlots = state.config.maxOpenPositions.coerceIn(1, 7),
          )
        } else {
          null
        }
        val effectiveMaxOnFill = if (state.config.autoAltcoinMode) {
          (fillSlotPlan?.maxConcurrentSlots ?: state.config.maxOpenPositions).coerceIn(1, 7)
        } else {
          state.config.maxOpenPositions.coerceIn(1, 7)
        }
        val alreadyOpenFvg = paperPosNow.any { it.exchange == analysis.exchange && it.pair == analysis.symbol }
        val fvgClosedCandleTs = latestClosedCandleTimestampSec(
          candles = m15Candles,
          timeframeDurationSec = ShortTimeframe.M15.durationSec,
          nowMillis = nowMillis,
        )
        val fvgInCooldown = state.isPairInExitCooldown(
          exchange = analysis.exchange,
          pair = analysis.symbol,
          isLive = false,
          nowMillis = nowMillis,
          latestClosedCandleTsSec = fvgClosedCandleTs,
        )
        if (!alreadyOpenFvg && !fvgInCooldown && paperPosNow.size < effectiveMaxOnFill && newEntryBlockReason == null) {
          val riskGate = BotRiskEvaluator.evaluateEntryRiskGate(botState = state, pair = analysis.symbol)
          val available = CapitalSourceResolver.availableQuoteBalance(
            isLive = false,
            liveStatus = null,
            wallets = state.wallets,
            quoteCurrency = quote,
          )
          val capitalPlan = resolveCapitalPlan(state.config, state, available, quote, isLive = false)
          val slotBudgetBd = if (fillSlotPlan != null && fillSlotPlan.allocationPerSlotQuote > 0.0) {
            BigDecimal.valueOf(minOf(capitalPlan.perSlotBudget.toDouble(), fillSlotPlan.allocationPerSlotQuote))
          } else {
            capitalPlan.perSlotBudget
          }
          // Spot FVG entries are also T1 = 20% so SO 2-4 stay funded.
          val trancheCap = CapitalSplitMath.trancheCapital(slotBudgetBd, 20).toDouble()
          if (riskGate.allowed && available >= trancheCap && trancheCap > 0.0) {
            state = openVirtualLongPosition(
              currentState = state,
              exchange = analysis.exchange,
              pair = analysis.symbol,
              entryPrice = fillPrice,
              capital = trancheCap,
              signalScore = fvgOrder.potentialScore.coerceAtLeast(72),
              entryTfLabel = "15m FVG",
              settings = settings,
              strategy = ScalpingStrategy.fromId(fvgOrder.strategyId),
              reasonOverride = "SMC Limit Buy FVG terisi (${fvgOrder.mssHeadline}, sisa TTL ${fvgOrder.remainingCandles})",
              enforceWalletBalance = true,
            )
            changed = true
          }
        }
      }
    }

    // 2. Evaluate new BUY signal using selected ScalpingStrategy + MultiSlotPortfolioManager + Adaptive Orchestrator
    val cfg = state.config
    val paperOpenPositions = state.openPositions.filter { !it.isLiveOrder }
    val slotQuote = cfg.targetExchange.quoteCurrencyForPair(analysis.symbol)
    val slotPlan = if (cfg.autoAltcoinMode) {
      multiSlotManager.computeAllocationPlan(
        exchange = cfg.targetExchange,
        quoteCurrency = slotQuote,
        freeCashBalance = state.freeQuoteFor(cfg.targetExchange, slotQuote),
        openPositions = paperOpenPositions,
        pendingFvgPairs = state.pendingFvgOrders.map { it.pair }.toSet(),
        radarCandidates = scanSnapshot?.top7Radar.orEmpty(),
        requestedMaxSlots = cfg.maxOpenPositions.coerceIn(1, 7),
      )
    } else {
      null
    }
    val effectiveMaxPositions = if (cfg.autoAltcoinMode) {
      (slotPlan?.maxConcurrentSlots ?: 1).coerceAtLeast(1)
    } else {
      cfg.maxOpenPositions
    }
    val orchestration = if (cfg.autoAltcoinMode) {
      orchestrator.evaluateOrchestration(
        config = cfg,
        scanSnapshot = scanSnapshot,
        btcRegime = analysis.marketRegime,
        existingPendingFvgOrders = state.pendingFvgOrders,
        openPositions = paperOpenPositions,
        slotPlan = slotPlan,
      )
    } else {
      null
    }

    if (orchestration?.shouldPauseBot == true) {
      val pauseAction = "BOT JEDA (BTC CRASH)"
      val alreadyLogged = state.executionLogs.firstOrNull { !it.isLiveOrder }?.action == pauseAction
      if (!alreadyLogged) {
        val pauseLog = ExecutionLog(
          id = "log-${System.nanoTime()}",
          timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
          exchange = analysis.exchange,
          pair = analysis.symbol,
          action = pauseAction,
          detailId = orchestration.detailId,
          feeAmount = 0.0,
          taxAmount = 0.0,
          price = analysis.price,
          status = LogStatus.WARNING,
          isLiveOrder = false,
        )
        state = state.copy(executionLogs = (listOf(pauseLog) + state.executionLogs).take(40))
        changed = true
      }
      return state to changed
    }

    val isTargetedPair = analysis.symbol in cfg.activePairs ||
      (cfg.autoAltcoinMode && analysis.symbol.equals(orchestration?.lockedPair, ignoreCase = true))
    if (analysis.exchange == cfg.targetExchange && isTargetedPair) {
      val alreadyOpen = recoveryManager.isPairBlockedForNewEntry(
        botState = state,
        exchange = analysis.exchange,
        pair = analysis.symbol,
      )
      val lockedByPendingFvgOtherPair = cfg.autoAltcoinMode &&
        state.pendingFvgOrders.isNotEmpty() &&
        state.pendingFvgOrders.none { it.pair.equals(analysis.symbol, ignoreCase = true) }
      // Stage 2: Raw Market Microstructure (Closed Candles ONLY, zero EMA/RSI/BB blocking)
      val resolvedEntry = BearishEntryGate.resolveEntryCandlesWithTimeframe(cfg.entryTimeframe, shortTermCandles)
      val evalCandles = resolvedEntry.candles
      val latestClosedCandleTsSec = latestClosedCandleTimestampSec(
        candles = evalCandles,
        timeframeDurationSec = resolvedEntry.timeframe.durationSec,
        nowMillis = nowMillis,
      )
      val inPostExitCooldown = state.isPairInExitCooldown(
        exchange = analysis.exchange,
        pair = analysis.symbol,
        isLive = false,
        nowMillis = nowMillis,
        latestClosedCandleTsSec = latestClosedCandleTsSec,
      )
      val rawEval = liquidityEngine.evaluateClosedCandleMicrostructure(
        exchange = analysis.exchange,
        pair = analysis.symbol,
        candles = evalCandles,
        includesLiveFormingCandle = true,
      )

      val signal = indicatorEngine.evaluateStrategySignal(
        strategy = cfg.strategy,
        analysis = analysis,
        shortTermCandles = shortTermCandles,
        longTermCandles = longTermCandles,
        nowSec = nowMillis / 1000L,
      )

      val ema50Series = indicatorEngine.calculateEma50Series(evalCandles.map { it.close })
      val atr14ForDecision = indicatorEngine.calculateAtr14(evalCandles)
      val bearishEntryGate = BearishEntryGate.evaluate(
        analysis = analysis,
        evalCandles = evalCandles,
        shortTermCandles = shortTermCandles,
        config = cfg,
        settings = settings,
        indicatorEngine = indicatorEngine,
        pairAllowedByOrchestrator = orchestrator.isPairAllowedToBypassBtcBearishLock(
          cfg,
          analysis.symbol,
          scanSnapshot,
        ),
        resolvedTimeframe = resolvedEntry.timeframe,
        nowSec = nowMillis / 1000L,
      )
      val bearishHardRegime = bearishEntryGate.isBearishHardRegime

      if (!alreadyOpen && !lockedByPendingFvgOtherPair && !inPostExitCooldown) {
        if (newEntryBlockReason != null) {
          val skipAction = "SKIPPED (NEW_ENTRY_SAFETY_GATE)"
          val alreadyLogged = state.executionLogs.firstOrNull { !it.isLiveOrder }?.let {
            it.pair == analysis.symbol && it.action == skipAction
          } == true
          if (!alreadyLogged) {
            val skipLog = ExecutionLog(
              id = "log-${System.nanoTime()}",
              timestamp = CurrencyFormatter.formatWibTimestamp(nowMillis),
              exchange = analysis.exchange,
              pair = analysis.symbol,
              action = skipAction,
              detailId = newEntryBlockReason,
              feeAmount = 0.0,
              taxAmount = 0.0,
              price = analysis.price,
              status = LogStatus.SKIPPED,
              isLiveOrder = false,
            )
            state = state.copy(executionLogs = (listOf(skipLog) + state.executionLogs).take(40))
            changed = true
          }
        } else {
        val bearishGateSkipReason = bearishEntryGate.skipReasonId
        val macroTrapBlocked = bearishEntryGate.macroTrapBlocked
        if (macroTrapBlocked || bearishGateSkipReason != null) {
          val skipReasonId = bearishGateSkipReason ?: "MACRO_BEARISH_LOCK"
          val macroSkipAction = "SKIPPED ($skipReasonId)"
          val alreadyLogged = state.executionLogs.firstOrNull { !it.isLiveOrder }?.let {
            it.pair == analysis.symbol && it.action == macroSkipAction
          } == true
          if (!alreadyLogged) {
            val macroLog = ExecutionLog(
              id = "log-${System.nanoTime()}",
              timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
              exchange = analysis.exchange,
              pair = analysis.symbol,
              action = macroSkipAction,
              detailId = if (bearishGateSkipReason != null) {
                "Rezim bearish: butuh K1 MSS body close + minimal 3/4 konfirmasi + net >= 1.10% + RR >= 1:1.5 sebelum entry Spot."
              } else {
                "Koreksi/trap makro aktif tanpa konfirmasi reversal atau decoupling altcoin."
              },
              feeAmount = 0.0,
              taxAmount = 0.0,
              price = analysis.price,
              status = LogStatus.SKIPPED,
              isLiveOrder = false,
            )
            state = state.copy(executionLogs = (listOf(macroLog) + state.executionLogs).take(40))
            changed = true
          }
          return state to changed
        }

        if (rawEval.isBullTrapDetected || rawEval.isBlockedByAntiTopGuard) {
          val blockAction = "SKIPPED (${rawEval.triggerType.code})"
          val alreadyLogged = state.executionLogs.firstOrNull { !it.isLiveOrder }?.let {
            it.pair == analysis.symbol && it.action == blockAction
          } == true
          if (!alreadyLogged) {
            val blockLog = ExecutionLog(
              id = "log-${System.nanoTime()}",
              timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
              exchange = analysis.exchange,
              pair = analysis.symbol,
              action = blockAction,
              detailId = rawEval.detailReasonId,
              feeAmount = 0.0,
              taxAmount = 0.0,
              price = analysis.price,
              status = LogStatus.SKIPPED,
              isLiveOrder = false,
            )
            state = state.copy(executionLogs = (listOf(blockLog) + state.executionLogs).take(40))
            changed = true
          }
          return state to changed
        }

        // Strategy is the trigger; RawLiquidityEngine is only a quality filter.
        val entryAuthorized = signal.triggered && rawEval.isQualityFilterOk

        if (entryAuthorized && paperOpenPositions.size < effectiveMaxPositions) {
          val feeProfile = settings.feeProfileFor(analysis.exchange, analysis.symbol)
          val costUpside = costGuard.validateEntryNetUpside(
            exchange = analysis.exchange,
            entryPrice = analysis.price,
            nearestStructuralTargetPrice = rawEval.nearestStructuralTargetPrice.takeIf { it > 0.0 } ?: analysis.technicalBreakdown.nearestResistance,
            feeProfile = feeProfile,
          )
          if (!costUpside.allowed) {
            val skipAction = "SKIPPED (NET PROFIT < +0.80%)"
            val alreadyLogged = state.executionLogs.firstOrNull { !it.isLiveOrder }?.let {
              it.pair == analysis.symbol && it.action == skipAction
            } == true
            if (!alreadyLogged) {
              val skipLog = ExecutionLog(
                id = "log-${System.nanoTime()}",
                timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
                exchange = analysis.exchange,
                pair = analysis.symbol,
                action = skipAction,
                detailId = costUpside.reasonId,
                feeAmount = 0.0,
                taxAmount = 0.0,
                price = analysis.price,
                status = LogStatus.SKIPPED,
                isLiveOrder = false,
              )
              state = state.copy(executionLogs = (listOf(skipLog) + state.executionLogs).take(40))
              changed = true
            }
            return state to changed
          }

          val activeFvg = analysis.smcStructure?.activeFvg
          if ((rawEval.isLimitFvgRecommended || (activeFvg != null && activeFvg.isValid)) &&
            activeFvg != null &&
            activeFvg.isValid &&
            analysis.price > activeFvg.limitEntryPrice * 1.0015 &&
            state.pendingFvgOrders.isEmpty()
          ) {
            val pendingFvg = MarketStructureAnalyzer(indicatorEngine).createPendingFvgLimitOrder(
              exchangeId = analysis.exchange.id,
              pair = analysis.symbol,
              strategyId = cfg.strategy.id,
              structure = analysis.smcStructure,
              potentialScore = orchestration?.lockedOpportunity?.potentialScore ?: rawEval.confidencePct,
            )
            if (pendingFvg != null) {
              val fvgLog = ExecutionLog(
                id = "log-${System.nanoTime()}",
                timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
                exchange = analysis.exchange,
                pair = analysis.symbol,
                action = "LIMIT BUY FVG ANTRI",
                detailId = "Stop-Hunt / MSS terkonfirmasi! Order Limit Buy FVG di ${CurrencyFormatter.formatPrice(pendingFvg.limitEntryPrice, analysis.quoteCurrency)} (TTL ${pendingFvg.maxTtlCandles} candle).",
                feeAmount = 0.0,
                taxAmount = 0.0,
                price = pendingFvg.limitEntryPrice,
                status = LogStatus.SUCCESS,
                isLiveOrder = false,
              )
              state = state.copy(
                pendingFvgOrders = listOf(pendingFvg),
                executionLogs = (listOf(fvgLog) + state.executionLogs).take(40),
              )
              changed = true
              return state to changed
            }
          }

          val riskGate = BotRiskEvaluator.evaluateEntryRiskGate(
            botState = state,
            pair = analysis.symbol,
          )
          if (!riskGate.allowed) {
            val actionTag = "RISK GUARD (${riskGate.reasonCode})"
            val alreadyLogged = state.executionLogs.firstOrNull { !it.isLiveOrder }?.let {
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
                isLiveOrder = false,
              )
              state = state.copy(executionLogs = (listOf(guardLog) + state.executionLogs).take(40))
              changed = true
            }
          } else {
            val quote = cfg.targetExchange.quoteCurrencyForPair(analysis.symbol)
            val available = CapitalSourceResolver.availableQuoteBalance(
              isLive = false,
              liveStatus = null,
              wallets = state.wallets,
              quoteCurrency = quote,
            )
            val capitalPlan = resolveCapitalPlan(cfg, state, available, quote, isLive = false)
            val slotBudgetBd = if (cfg.autoAltcoinMode && slotPlan != null && slotPlan.allocationPerSlotQuote > 0.0) {
              BigDecimal.valueOf(minOf(capitalPlan.perSlotBudget.toDouble(), slotPlan.allocationPerSlotQuote))
            } else {
              capitalPlan.perSlotBudget
            }
            val slotBudget = slotBudgetBd.toDouble()
            // Spot ALWAYS enters with T1 = 20% of the slot; SO 2-4 keep the other 80%.
            val tranche1Cap = CapitalSplitMath.trancheCapital(slotBudgetBd, 20).toDouble()
            if (available >= tranche1Cap && tranche1Cap > 0.0 && tranche1Cap.isFinite()) {

                state = openVirtualLongPosition(
                  currentState = state,
                  exchange = analysis.exchange,
                  pair = analysis.symbol,
                  entryPrice = analysis.price,
                  capital = tranche1Cap,
                  signalScore = orchestration?.lockedOpportunity?.potentialScore ?: rawEval.confidencePct,
                  entryTfLabel = cfg.entryTimeframe.key,
                  settings = settings,
                  strategy = cfg.strategy,
                  reasonOverride = rawEval.detailReasonId,
                  enforceWalletBalance = true,
                  customStopLossPrice = rawEval.invalidationLevelPrice.takeIf { it > 0.0 && it < analysis.price },
                )
                changed = true
              }
            }
          }
        }
      } else if (!alreadyOpen && !lockedByPendingFvgOtherPair && inPostExitCooldown) {
        val cooldownAction = "SKIPPED (POST_EXIT_COOLDOWN)"
        val alreadyLogged = state.executionLogs.firstOrNull { !it.isLiveOrder }?.let {
          it.pair == analysis.symbol && it.action == cooldownAction
        } == true
        if (!alreadyLogged) {
          val cooldownLog = ExecutionLog(
            id = "log-${System.nanoTime()}",
            timestamp = CurrencyFormatter.formatWibTimestamp(nowMillis),
            exchange = analysis.exchange,
            pair = analysis.symbol,
            action = cooldownAction,
            detailId = "Cooldown pasca-jual / closed candle sama masih aktif untuk ${analysis.symbol}. Entry baru ditahan.",
            feeAmount = 0.0,
            taxAmount = 0.0,
            price = analysis.price,
            status = LogStatus.SKIPPED,
            isLiveOrder = false,
          )
          state = state.copy(executionLogs = (listOf(cooldownLog) + state.executionLogs).take(40))
          changed = true
        }
      } else if (alreadyOpen && cfg.isProfitOnlyGuardActive) {
        // 3. 4-Tranche Smart Recovery Safety Order evaluation on underwater Long/Spot positions
        val openPos = paperOpenPositions.firstOrNull {
          it.exchange == analysis.exchange &&
            it.pair == analysis.symbol
        }
        if (openPos != null && openPos.activeTranches < openPos.maxTranches) {
          val atr4hPct = analysis.structural4h?.atr4hPct?.takeIf { it > 0.0 } ?: analysis.technicalBreakdown.atrPct
          val lastRefPrice = openPos.lastEntryPrice.takeIf { it.isFinite() && it > 0.0 } ?: openPos.entryPrice
          val drawdownPct = ((lastRefPrice - analysis.price) / lastRefPrice.coerceAtLeast(1e-9)) * 100.0
          // Bearish regimes widen the DCA distance with ATR so a falling knife
          // cannot exhaust the equal-split 40%-90% allocation too quickly.
          val requiredDd = BearishDecisionGuard
            .dynamicSafetyOrderDistancePct(cfg.dcaTriggerDropPct, atr4hPct, atrMultiplier = 1.5)
            .coerceIn(0.5, 25.0)
          val weightsPct = CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT
          val nextIdx = openPos.activeTranches
          val quote = analysis.exchange.quoteCurrencyForPair(analysis.symbol)
          val capitalPlan = resolveCapitalPlan(
            cfg = cfg,
            state = state,
            freeCash = state.freeQuoteFor(analysis.exchange, quote),
            quote = quote,
            isLive = false,
          )
          // SO 2-4 must respect the same per-slot budget as Tranche 1, never raw orderCapital.
          val safetySlotBudget = if (cfg.autoAltcoinMode && slotPlan != null && slotPlan.allocationPerSlotQuote > 0.0) {
            minOf(capitalPlan.perSlotBudget.toDouble(), slotPlan.allocationPerSlotQuote)
          } else {
            capitalPlan.perSlotBudget.toDouble()
          }
          val safetyCapBd = CapitalSplitMath
            .safetyOrderCapital(BigDecimal.valueOf(safetySlotBudget), nextIdx)
          val safetyCap = safetyCapBd.toDouble()
          val usedAfterSo = BigDecimal.valueOf(openPos.capitalAllocated)
            .add(safetyCapBd, MathContext.DECIMAL128)
          val withinSlotBudget = usedAfterSo <=
            BigDecimal.valueOf(safetySlotBudget).add(BigDecimal("0.00000001"), MathContext.DECIMAL128)
          val nowMs = nowMillis
          val entryTfMs = parseTimeframeDurationMs(cfg.entryTimeframe.key) ?: 0L
          val soCooldownMs = maxOf(15L * 60_000L, entryTfMs)
          val cooldownOk = openPos.lastSafetyOrderAtMillis <= 0L ||
            (nowMs - openPos.lastSafetyOrderAtMillis) >= soCooldownMs
          val bearishGateBlocked = if (drawdownPct >= requiredDd) {
            BearishEntryGate.evaluate(
              analysis = analysis,
              evalCandles = evalCandles,
              shortTermCandles = shortTermCandles,
              config = cfg,
              settings = settings,
              indicatorEngine = indicatorEngine,
              pairAllowedByOrchestrator = orchestrator.isPairAllowedToBypassBtcBearishLock(
                cfg,
                analysis.symbol,
                scanSnapshot,
              ),
              resolvedTimeframe = resolvedEntry.timeframe,
              nowSec = nowMillis / 1000L,
            ).isBlocked
          } else {
            false
          }
          val soConfirmed = isSafetyOrderConfirmed(
            isLongEntryAuthorized = rawEval.isLongEntryAuthorized,
            isBullTrapDetected = rawEval.isBullTrapDetected,
            bearishGateBlocked = bearishGateBlocked,
          )
          if (drawdownPct >= requiredDd && soConfirmed && cooldownOk &&
            canAffordSafetyOrder(state, openPos.exchange, quote, safetyCap) && withinSlotBudget
          ) {
            state = executeSmartRecoverySafetyOrder(
              currentState = state,
              positionId = openPos.id,
              fillPrice = analysis.price,
              safetyOrderCapital = safetyCap,
              allocationPct = weightsPct[nextIdx],
              settings = settings,
            )
            changed = true
          }
        }
      }
    }

    return state to changed
  }

  fun openVirtualLongPosition(
    currentState: BotState,
    exchange: Exchange,
    pair: String,
    entryPrice: Double,
    capital: Double,
    signalScore: Int,
    entryTfLabel: String,
    settings: AppSettings,
    strategy: ScalpingStrategy = currentState.config.strategy,
    reasonOverride: String? = null,
    enforceWalletBalance: Boolean = false,
    customStopLossPrice: Double? = null,
  ): BotState {
    if (!entryPrice.isFinite() || entryPrice <= 0.0 || !capital.isFinite() || capital <= 0.0) {
      return currentState
    }
    val feeProfile = settings.feeProfileFor(exchange, pair)
    val quote = exchange.quoteCurrencyForPair(pair)
    if (enforceWalletBalance && currentState.freeQuoteFor(exchange, quote) + 1e-6 < capital) {
      return currentState
    }
    val schedule = costGuard.resolveCostSchedule(exchange, feeProfile)
    val bdCap = BigDecimal.valueOf(capital)
    val bdPrice = BigDecimal.valueOf(entryPrice)
    val feeRate = BigDecimal.valueOf(feeProfile.buyFeePct)
      .divide(HUNDRED, MathContext.DECIMAL128)
      .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
    val taxRate = BigDecimal.valueOf(feeProfile.buyTaxPct)
      .divide(HUNDRED, MathContext.DECIMAL128)
      .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
    val bdBuyFee = bdCap.multiply(feeRate, MathContext.DECIMAL128).setScale(8, RoundingMode.HALF_UP)
    val bdBuyTax = bdCap.multiply(taxRate, MathContext.DECIMAL128).setScale(8, RoundingMode.HALF_UP)
    val bdTotalEntryFeeAndTax = bdBuyFee.add(bdBuyTax, MathContext.DECIMAL128)
    val bdQtyBaseCapital = bdCap.subtract(bdTotalEntryFeeAndTax, MathContext.DECIMAL128).max(BigDecimal.ZERO)
    val bdAcquiredQty = bdQtyBaseCapital.divide(bdPrice, 8, RoundingMode.HALF_UP)
    val buyFee = bdBuyFee.toDouble()
    val buyTax = bdBuyTax.toDouble()
    val totalEntryFeeAndTax = bdTotalEntryFeeAndTax.toDouble()
    val acquiredCoinQty = bdAcquiredQty.toDouble()
    if (!acquiredCoinQty.isFinite() || acquiredCoinQty <= 0.0) {
      return currentState
    }
    val breakEvenPrice = costGuard.computeLongBreakEvenPrice(entryPrice, schedule)
    val minExitPrice = computeMinProfitableExitPrice(
      exchange = exchange,
      avgEntryPrice = entryPrice,
      breakEvenPrice = breakEvenPrice,
      roundTripPct = feeProfile.totalRoundTripPct,
      feeProfile = feeProfile,
      pair = pair,
    )
    val immediateNetPct = costGuard.computeNetReturnPct(entryPrice, entryPrice, schedule = schedule)
    val immediateNetVal = capital * (immediateNetPct / 100.0)
    val nowWib = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis())

    val newPosition = OpenPosition(
      id = "pos-${System.nanoTime()}",
      exchange = exchange,
      pair = pair,
      strategy = strategy,
      side = "LONG",
      entryPrice = entryPrice,
      currentPrice = entryPrice,
      highestPriceSeen = entryPrice,
      breakEvenPrice = breakEvenPrice,
      capitalAllocated = capital,
      acquiredCoinQty = acquiredCoinQty,
      entryFeeAndTaxPaid = totalEntryFeeAndTax,
      roundTripFeeTaxPct = feeProfile.totalRoundTripPct,
      unrealizedNetPnlPercent = immediateNetPct,
      unrealizedNetPnlValue = immediateNetVal,
      openedAtLabel = nowWib,
      openedAtMillis = System.currentTimeMillis(),
      isLiveOrder = false,
      minProfitableExitPrice = minExitPrice,
      customStopLossPrice = customStopLossPrice?.takeIf { it.isFinite() && it > 0.0 && it < entryPrice },
      activeTranches = 1,
      maxTranches = 4,
      // Spot always opens T1 = 20% so SO 2-4 remain funded.
      trancheCapitalPctUsed = 20,
      lastSellGateStatus = "TRUE_NET_PROFIT_FLOOR",
      bestBidPrice = entryPrice,
      bestAskPrice = entryPrice,
      lastEntryPrice = entryPrice,
    )

    val updatedWallets = if (quote.equals("IDR", ignoreCase = true)) {
      currentState.wallets.copy(idrAvailable = subtractQuote(currentState.wallets.idrAvailable, capital))
    } else {
      currentState.wallets.copy(usdtAvailable = subtractQuote(currentState.wallets.usdtAvailable, capital))
    }

    val updatedStats = if (quote.equals("IDR", ignoreCase = true)) {
      currentState.stats.copy(totalFeesTaxesIdr = currentState.stats.totalFeesTaxesIdr + totalEntryFeeAndTax)
    } else {
      currentState.stats.copy(totalFeesTaxesUsdt = currentState.stats.totalFeesTaxesUsdt + totalEntryFeeAndTax)
    }

    val reasonText = reasonOverride ?: "Entry $entryTfLabel (Skor +$signalScore)"
    val modeTag = "SPOT"
    val log = ExecutionLog(
      id = "log-${System.nanoTime()}",
      timestamp = nowWib,
      exchange = exchange,
      pair = pair,
      action = "BUY $modeTag (${strategy.shortNumberLabel})",
      detailId = "$reasonText • Min Exit (+0.80% Net): ${CurrencyFormatter.formatPrice(minExitPrice, quote)}",
      feeAmount = buyFee,
      taxAmount = buyTax,
      price = entryPrice,
      status = LogStatus.SUCCESS,
      isLiveOrder = false,
    )

    return currentState.copy(
      wallets = updatedWallets,
      stats = updatedStats,
      openPositions = listOf(newPosition) + currentState.openPositions,
      executionLogs = (listOf(log) + currentState.executionLogs).take(40),
    )
  }

  fun executeSmartRecoverySafetyOrder(
    currentState: BotState,
    positionId: String,
    fillPrice: Double,
    safetyOrderCapital: Double,
    allocationPct: Int,
    settings: AppSettings,
    nowMillis: Long = System.currentTimeMillis(),
  ): BotState {
    val target = currentState.openPositions.firstOrNull { it.id == positionId && !it.isLiveOrder } ?: return currentState
    if (target.activeTranches >= target.maxTranches || !fillPrice.isFinite() || fillPrice <= 0.0 || safetyOrderCapital <= 0.0
    ) {
      return currentState
    }
    val entryTfMs = parseTimeframeDurationMs(currentState.config.entryTimeframe.key) ?: 0L
    val soCooldownMs = maxOf(15L * 60_000L, entryTfMs)
    if (target.lastSafetyOrderAtMillis > 0L &&
      nowMillis - target.lastSafetyOrderAtMillis < soCooldownMs
    ) {
      return currentState
    }
    val quote = target.exchange.quoteCurrencyForPair(target.pair)
    if (currentState.freeQuoteFor(target.exchange, quote) + 1e-6 < safetyOrderCapital) return currentState

    val feeProfile = settings.feeProfileFor(target.exchange, target.pair)
    val bdSafetyCap = BigDecimal.valueOf(safetyOrderCapital)
    // Defense in depth: no caller can exceed the slot budget.
    val slotPlan = resolveCapitalPlan(
      cfg = currentState.config,
      state = currentState,
      freeCash = currentState.freeQuoteFor(target.exchange, quote),
      quote = quote,
      isLive = false,
    )
    val usedAfterSo = BigDecimal.valueOf(target.capitalAllocated)
      .add(bdSafetyCap, MathContext.DECIMAL128)
    if (usedAfterSo > slotPlan.perSlotBudget.add(BigDecimal("0.00000001"), MathContext.DECIMAL128)) {
      return currentState
    }
    val bdFillPrice = BigDecimal.valueOf(fillPrice)
    val buyFeeRate = BigDecimal.valueOf(feeProfile.buyFeePct)
      .divide(HUNDRED, MathContext.DECIMAL128)
      .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
    val buyTaxRate = BigDecimal.valueOf(feeProfile.buyTaxPct)
      .divide(HUNDRED, MathContext.DECIMAL128)
      .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
    val bdAddFee = bdSafetyCap.multiply(buyFeeRate, MathContext.DECIMAL128).setScale(8, RoundingMode.HALF_UP)
    val bdAddTax = bdSafetyCap.multiply(buyTaxRate, MathContext.DECIMAL128).setScale(8, RoundingMode.HALF_UP)
    val bdNetForCoin = bdSafetyCap.subtract(bdAddFee, MathContext.DECIMAL128)
      .subtract(bdAddTax, MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
    val bdAddedQty = bdNetForCoin.divide(bdFillPrice, 8, RoundingMode.HALF_UP)
    if (bdAddedQty.compareTo(BigDecimal.ZERO) <= 0) return currentState

    val bdTotalCapital = BigDecimal.valueOf(target.capitalAllocated).add(bdSafetyCap, MathContext.DECIMAL128)
    val bdTotalQty = BigDecimal.valueOf(target.acquiredCoinQty).add(bdAddedQty, MathContext.DECIMAL128)
    val bdTotalEntryFeeTax = BigDecimal.valueOf(target.entryFeeAndTaxPaid)
      .add(bdAddFee, MathContext.DECIMAL128)
      .add(bdAddTax, MathContext.DECIMAL128)
    val bdNewAvgEntry = bdTotalCapital.subtract(bdTotalEntryFeeTax, MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
      .divide(bdTotalQty, 8, RoundingMode.HALF_UP)

    val exitRate = BigDecimal.valueOf(feeProfile.exitCostPct)
      .divide(HUNDRED, MathContext.DECIMAL128)
      .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
    val bdDenomFactor = BigDecimal.ONE.subtract(exitRate, MathContext.DECIMAL128).max(MIN_DENOM_FACTOR)
    val bdNewBep = bdTotalCapital.divide(bdTotalQty.multiply(bdDenomFactor, MathContext.DECIMAL128), 8, RoundingMode.HALF_UP)

    val addFee = bdAddFee.toDouble()
    val addTax = bdAddTax.toDouble()
    val totalCapital = bdTotalCapital.toDouble()
    val totalQty = bdTotalQty.toDouble()
    val totalEntryFeeTax = bdTotalEntryFeeTax.toDouble()
    val newAvgEntry = bdNewAvgEntry.toDouble()
    val newBep = bdNewBep.toDouble().takeIf { it.isFinite() && it > 0.0 } ?: newAvgEntry
    val newMinExit = computeMinProfitableExitPrice(
      exchange = target.exchange,
      avgEntryPrice = newAvgEntry,
      breakEvenPrice = newBep,
      roundTripPct = feeProfile.totalRoundTripPct,
      feeProfile = feeProfile,
      pair = target.pair,
    )

    val bdGrossNow = bdTotalQty.multiply(bdFillPrice, MathContext.DECIMAL128)
    val bdNetExitNow = bdGrossNow.multiply(bdDenomFactor, MathContext.DECIMAL128)
    val bdNetPnlVal = bdNetExitNow.subtract(bdTotalCapital, MathContext.DECIMAL128)
    val netPnlVal = bdNetPnlVal.setScale(8, RoundingMode.HALF_UP).toDouble()
    val netPnlPct = bdNetPnlVal.divide(bdTotalCapital, 6, RoundingMode.HALF_UP)
      .multiply(HUNDRED, MathContext.DECIMAL128)
      .toDouble()
    val aboveMinExit = fillPrice >= newMinExit

    val updatedPos = target.copy(
      entryPrice = newAvgEntry,
      lastEntryPrice = fillPrice,
      currentPrice = fillPrice,
      breakEvenPrice = newBep,
      minProfitableExitPrice = newMinExit,
      capitalAllocated = totalCapital,
      acquiredCoinQty = totalQty,
      entryFeeAndTaxPaid = totalEntryFeeTax,
      unrealizedNetPnlValue = netPnlVal,
      unrealizedNetPnlPercent = netPnlPct,
      activeTranches = target.activeTranches + 1,
      trancheCapitalPctUsed = (target.trancheCapitalPctUsed + allocationPct).coerceAtMost(100),
      recoveryModeActive = !aboveMinExit,
      breakevenLocked = aboveMinExit,
      dynamicStopLossPrice = if (aboveMinExit) newMinExit else 0.0,
      peakPriceSinceBep = if (aboveMinExit) fillPrice else 0.0,
      lastSellGateStatus = "RECOVERY_TRANCHE_${target.activeTranches + 1}_4",
      lastSafetyOrderAtMillis = nowMillis,
    )

    val updatedWallets = if (quote.equals("IDR", ignoreCase = true)) {
      currentState.wallets.copy(idrAvailable = subtractQuote(currentState.wallets.idrAvailable, safetyOrderCapital))
    } else {
      currentState.wallets.copy(usdtAvailable = subtractQuote(currentState.wallets.usdtAvailable, safetyOrderCapital))
    }
    val updatedStats = if (quote.equals("IDR", ignoreCase = true)) {
      currentState.stats.copy(totalFeesTaxesIdr = currentState.stats.totalFeesTaxesIdr + addFee + addTax)
    } else {
      currentState.stats.copy(totalFeesTaxesUsdt = currentState.stats.totalFeesTaxesUsdt + addFee + addTax)
    }
    val log = ExecutionLog(
      id = "log-${System.nanoTime()}",
      timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
      exchange = target.exchange,
      pair = target.pair,
      action = "SAFETY ORDER TRANCHE ${updatedPos.activeTranches}/${updatedPos.maxTranches}",
      detailId = "DCA Smart Recovery +$allocationPct% → Avg Entry ${CurrencyFormatter.formatPrice(newAvgEntry, quote)} · Min Exit ${CurrencyFormatter.formatPrice(newMinExit, quote)}",
      feeAmount = addFee,
      taxAmount = addTax,
      price = fillPrice,
      status = LogStatus.SUCCESS,
      isLiveOrder = false,
    )
    return currentState.copy(
      wallets = updatedWallets,
      stats = updatedStats,
      openPositions = currentState.openPositions.map { if (it.id == positionId) updatedPos else it },
      executionLogs = (listOf(log) + currentState.executionLogs).take(40),
    )
  }

  /**
   * Returns (updatedState, wasBlockedByCostGuard).
   */
  fun closePositionWithGuard(
    currentState: BotState,
    positionId: String,
    settings: AppSettings,
    exitClosedCandleTsSec: Long? = null,
    closedNowMillis: Long = System.currentTimeMillis(),
  ): Pair<BotState, Boolean> {
    val target = currentState.openPositions.firstOrNull { it.id == positionId && !it.isLiveOrder }
      ?: return currentState to false
    val feeProfile = settings.feeProfileFor(target.exchange, target.pair)
    val bestBid = target.bestBidPrice.takeIf { it.isFinite() && it > 0.0 } ?: target.currentPrice
    val exitEval = costGuard.evaluateExitPermission(
      position = target,
      bestBidPrice = bestBid,
      feeProfile = feeProfile,
    )
    if (!exitEval.allowed) {
      val blockedPos = target.copy(
        minProfitableExitPrice = exitEval.minProfitableExitPrice,
        recoveryModeActive = true,
        sellBlockedCount = target.sellBlockedCount + 1,
        lastSellGateStatus = "SELL_BLOCKED_BELOW_NET_FLOOR",
      )
      val blockLog = ExecutionLog(
        id = "log-${System.nanoTime()}",
        timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
        exchange = target.exchange,
        pair = target.pair,
        action = "SELL_BLOCKED_BELOW_NET_FLOOR",
        detailId = exitEval.reasonId,
        feeAmount = 0.0,
        taxAmount = 0.0,
        price = exitEval.referenceBidOrAskPrice,
        status = LogStatus.WARNING,
        isLiveOrder = false,
      )
      return currentState.copy(
        openPositions = currentState.openPositions.map { if (it.id == positionId) blockedPos else it },
        executionLogs = (listOf(blockLog) + currentState.executionLogs).take(40),
      ) to true
    }
    return closePositionInternal(
      currentState = currentState,
      positionId = positionId,
      actionLabel = "TUTUP POSISI (+0.80% NET)",
      status = LogStatus.CLOSED,
      settings = settings,
      exitClosedCandleTsSec = exitClosedCandleTsSec,
      closedNowMillis = closedNowMillis,
    ) to false
  }

  fun closePositionManually(
    currentState: BotState,
    positionId: String,
    settings: AppSettings,
  ): BotState = closePositionWithGuard(currentState, positionId, settings).first

  /**
   * Emergency Override 3: Explicit Two-Step Manual Emergency Close ("Tutup Paksa Darurat").
   */
  fun forceEmergencyClosePosition(
    currentState: BotState,
    positionId: String,
    settings: AppSettings,
    confirmedByUser: Boolean,
  ): BotState {
    if (!confirmedByUser) return closePositionWithGuard(currentState, positionId, settings).first
    return closePositionInternal(
      currentState = currentState,
      positionId = positionId,
      actionLabel = "TUTUP PAKSA DARURAT",
      status = LogStatus.WARNING,
      settings = settings,
      isManualForceConfirmed = true,
    )
  }

  private fun closePositionInternal(
    currentState: BotState,
    positionId: String,
    actionLabel: String,
    status: LogStatus,
    settings: AppSettings,
    isManualForceConfirmed: Boolean = false,
    isCatastrophicCircuitBreakerTriggered: Boolean = false,
    exitClosedCandleTsSec: Long? = null,
    closedNowMillis: Long = System.currentTimeMillis(),
  ): BotState {
    val target = currentState.openPositions.firstOrNull { it.id == positionId && !it.isLiveOrder } ?: return currentState
    if (currentState.hasActivePendingOrder(target.exchange, target.pair, side = "SELL")) return currentState
    val feeProfile = settings.feeProfileFor(target.exchange, target.pair)
    val quote = target.exchange.quoteCurrencyForPair(target.pair)
    val bestBid = target.bestBidPrice.takeIf { it.isFinite() && it > 0.0 } ?: target.currentPrice
    val bestAsk = target.bestAskPrice.takeIf { it.isFinite() && it > 0.0 } ?: target.currentPrice

    val exitEval = costGuard.evaluateExitPermission(
      position = target,
      bestBidPrice = bestBid,
      feeProfile = feeProfile,
      isManualForceConfirmed = isManualForceConfirmed,
      isCatastrophicCircuitBreakerTriggered = isCatastrophicCircuitBreakerTriggered,
    )

    if (!exitEval.allowed) {
      val blockedPos = target.copy(
        minProfitableExitPrice = exitEval.minProfitableExitPrice,
        recoveryModeActive = true,
        sellBlockedCount = target.sellBlockedCount + 1,
        lastSellGateStatus = "SELL_BLOCKED_BELOW_NET_FLOOR",
      )
      val blockLog = ExecutionLog(
        id = "log-${System.nanoTime()}",
        timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
        exchange = target.exchange,
        pair = target.pair,
        action = "SELL_BLOCKED_BELOW_NET_FLOOR",
        detailId = "Gateway +0.80% memblokir $actionLabel di ${CurrencyFormatter.formatPrice(exitEval.referenceBidOrAskPrice, quote)} (< ${CurrencyFormatter.formatPrice(exitEval.minProfitableExitPrice, quote)}).",
        feeAmount = 0.0,
        taxAmount = 0.0,
        price = exitEval.referenceBidOrAskPrice,
        status = LogStatus.WARNING,
        isLiveOrder = false,
      )
      return currentState.copy(
        openPositions = currentState.openPositions.map { if (it.id == positionId) blockedPos else it },
        executionLogs = (listOf(blockLog) + currentState.executionLogs).take(40),
      )
    }

    val remaining = currentState.openPositions.filterNot { it.id == positionId }
    val execPrice = exitEval.referenceBidOrAskPrice.takeIf { it.isFinite() && it > 0.0 } ?: target.currentPrice
    val bdQty = BigDecimal.valueOf(target.acquiredCoinQty)
    val bdExecPrice = BigDecimal.valueOf(execPrice)
    val bdCap = BigDecimal.valueOf(target.capitalAllocated)
    val bdGrossProceeds = bdQty.multiply(bdExecPrice, MathContext.DECIMAL128)
    val grossProceeds = bdGrossProceeds.setScale(8, RoundingMode.HALF_UP).toDouble()
    val sellFee: Double
    val sellTax: Double
    val netProceeds: Double
    val realizedNetPnl: Double
    val realizedNetPct: Double
    val sellFeeRate = BigDecimal.valueOf(feeProfile.sellFeePct)
      .divide(HUNDRED, MathContext.DECIMAL128)
      .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
    val sellTaxRate = BigDecimal.valueOf(feeProfile.sellTaxPct)
      .divide(HUNDRED, MathContext.DECIMAL128)
      .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
    val bdSellFee = bdGrossProceeds.multiply(sellFeeRate, MathContext.DECIMAL128).setScale(8, RoundingMode.HALF_UP)
    val bdSellTax = bdGrossProceeds.multiply(sellTaxRate, MathContext.DECIMAL128).setScale(8, RoundingMode.HALF_UP)
    val bdNetProceeds = bdGrossProceeds.subtract(bdSellFee, MathContext.DECIMAL128)
      .subtract(bdSellTax, MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
    val bdNetPnl = bdNetProceeds.subtract(bdCap, MathContext.DECIMAL128)
    sellFee = bdSellFee.toDouble()
    sellTax = bdSellTax.toDouble()
    netProceeds = bdNetProceeds.setScale(8, RoundingMode.HALF_UP).toDouble()
    realizedNetPnl = bdNetPnl.setScale(8, RoundingMode.HALF_UP).toDouble()
    realizedNetPct = if (bdCap.compareTo(BigDecimal.ZERO) > 0) {
      bdNetPnl.divide(bdCap, 6, RoundingMode.HALF_UP).multiply(HUNDRED, MathContext.DECIMAL128).toDouble()
    } else {
      0.0
    }

    val updatedWallets = if (quote.equals("IDR", ignoreCase = true)) {
      currentState.wallets.copy(idrAvailable = addQuote(currentState.wallets.idrAvailable, netProceeds))
    } else {
      currentState.wallets.copy(usdtAvailable = addQuote(currentState.wallets.usdtAvailable, netProceeds))
    }

    val prevStratStats = currentState.stats.statsFor(target.strategy)
    val updatedStratStats = prevStratStats.copy(
      tradesCount = prevStratStats.tradesCount + 1,
      winsCount = prevStratStats.winsCount + if (realizedNetPnl > 0.0) 1 else 0,
      netPnlIdr = if (quote.equals("IDR", ignoreCase = true)) prevStratStats.netPnlIdr + realizedNetPnl else prevStratStats.netPnlIdr,
      netPnlUsdt = if (!quote.equals("IDR", ignoreCase = true)) prevStratStats.netPnlUsdt + realizedNetPnl else prevStratStats.netPnlUsdt,
    )
    val newStrategyMap = currentState.stats.strategyStats.toMutableMap().apply {
      put(target.strategy, updatedStratStats)
    }

    val updatedStats = currentState.stats.copy(
      realizedNetPnlIdr = if (quote.equals("IDR", ignoreCase = true)) currentState.stats.realizedNetPnlIdr + realizedNetPnl else currentState.stats.realizedNetPnlIdr,
      realizedNetPnlUsdt = if (!quote.equals("IDR", ignoreCase = true)) currentState.stats.realizedNetPnlUsdt + realizedNetPnl else currentState.stats.realizedNetPnlUsdt,
      totalFeesTaxesIdr = if (quote.equals("IDR", ignoreCase = true)) currentState.stats.totalFeesTaxesIdr + sellFee + sellTax else currentState.stats.totalFeesTaxesIdr,
      totalFeesTaxesUsdt = if (!quote.equals("IDR", ignoreCase = true)) currentState.stats.totalFeesTaxesUsdt + sellFee + sellTax else currentState.stats.totalFeesTaxesUsdt,
      totalTradesClosed = currentState.stats.totalTradesClosed + 1,
      totalWins = currentState.stats.totalWins + if (realizedNetPnl > 0.0) 1 else 0,
      strategyStats = newStrategyMap,
    )

    val closedNowMs = closedNowMillis
    val resolvedExitCandleTs = exitClosedCandleTsSec
      ?: fallbackClosedCandleTimestampSec(closedNowMs, currentState.config.entryTimeframe.durationSec)
    val stateWithCooldown = currentState.withRecordedFullExitCooldown(
      exchange = target.exchange,
      pair = target.pair,
      isLive = false,
      closedAtMillis = closedNowMs,
      realizedNetPnl = realizedNetPnl,
      exitClosedCandleTsSec = resolvedExitCandleTs,
    )
    val closedNowWib = CurrencyFormatter.formatWibTimestamp(closedNowMs)
    val totalRoundTripFeeTax = target.entryFeeAndTaxPaid + sellFee + sellTax
    val grossPnlVal = realizedNetPnl + totalRoundTripFeeTax
    val closedRecord = ClosedTradeRecord(
      id = "trade-${System.nanoTime()}",
      exchange = target.exchange,
      pair = target.pair,
      strategy = target.strategy,
      entryPrice = target.entryPrice,
      exitPrice = execPrice,
      coinQty = target.acquiredCoinQty,
      capitalAllocated = target.capitalAllocated,
      grossProceeds = grossProceeds,
      entryFeeTax = target.entryFeeAndTaxPaid,
      exitFeeTax = sellFee + sellTax,
      totalFeeTax = totalRoundTripFeeTax,
      grossPnlValue = grossPnlVal,
      netPnlValue = realizedNetPnl,
      netPnlPct = realizedNetPct,
      exitReason = actionLabel,
      openedAtLabel = target.openedAtLabel,
      openedAtMillis = target.openedAtMillis,
      closedAtLabel = closedNowWib,
      closedAtMillis = closedNowMs,
      isLiveOrder = false,
      quoteCurrency = quote,
      parentPositionId = target.id,
      buyTradingFee = target.entryFeeAndTaxPaid,
      sellTradingFee = sellFee,
      taxAmount = sellTax,
    )

    val log = ExecutionLog(
      id = "log-${System.nanoTime()}",
      timestamp = closedNowWib,
      exchange = target.exchange,
      pair = target.pair,
      action = "$actionLabel • ${target.strategy.shortNumberLabel}",
      detailId = "Net ${CurrencyFormatter.formatSignedMoney(realizedNetPnl, quote)} (${CurrencyFormatter.formatSignedPercent(realizedNetPct)}) dikreditkan ke saldo virtual (Best Bid ${CurrencyFormatter.formatPrice(execPrice, quote)})",
      feeAmount = sellFee,
      taxAmount = sellTax,
      price = execPrice,
      status = status,
      isLiveOrder = false,
    )

    return stateWithCooldown.copy(
      wallets = updatedWallets,
      stats = updatedStats,
      openPositions = remaining,
      // Pending FVG/DCA queue is keyed by exchange+pair, so close every queue item
      // that belongs to the position being force-closed.
      pendingFvgOrders = currentState.pendingFvgOrders.filterNot {
        it.exchangeId.equals(target.exchange.id, ignoreCase = true) &&
          it.pair.equals(target.pair, ignoreCase = true)
      },
      executionLogs = (listOf(log) + currentState.executionLogs).take(40),
      closedTrades = (listOf(closedRecord) + currentState.closedTrades).take(150),
    )
  }

  fun updateVirtualWalletBalances(
    currentState: BotState,
    usdtBalance: Double,
    idrBalance: Double,
    resetAllSimulation: Boolean,
  ): BotState {
    // Live Spot balances/positions are owned by the exchange account: a simulation
    // reset must never wipe them (the UI also hides the action in this mode).
    if (resetAllSimulation && currentState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
      return currentState
    }
    val safeUsdt = usdtBalance.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    val safeIdr = idrBalance.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    val newWallets = VirtualWallets(
      usdtAvailable = safeUsdt,
      idrAvailable = safeIdr,
      usdtInitialCapital = safeUsdt,
      idrInitialCapital = safeIdr,
    )
    return if (resetAllSimulation) {
      val preservedLivePositions = currentState.openPositions.filter { it.isLiveOrder }
      val preservedLiveLogs = currentState.executionLogs.filter { it.isLiveOrder }
      val preservedLiveTrades = currentState.closedTrades.filter { it.isLiveOrder }
      currentState.clearingPaperExitCooldowns().copy(
        isRunning = if (currentState.executionMode == BotExecutionMode.PAPER_SIMULATION) false else currentState.isRunning,
        wallets = newWallets,
        stats = PortfolioStats(),
        openPositions = preservedLivePositions,
        pendingFvgOrders = emptyList(),
        executionLogs = (listOf(
          ExecutionLog(
            id = "log-${System.nanoTime()}",
            timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
            exchange = currentState.config.targetExchange,
            pair = currentState.config.targetExchange.pairs.first(),
            action = "RESET DANA SIMULASI",
            detailId = "Saldo virtual di-reset ke ${CurrencyFormatter.formatUsd(safeUsdt)} & ${CurrencyFormatter.formatIdr(safeIdr)}",
            feeAmount = 0.0,
            taxAmount = 0.0,
            price = 0.0,
            status = LogStatus.CLOSED,
            isLiveOrder = false,
          ),
        ) + preservedLiveLogs).take(40),
        closedTrades = preservedLiveTrades,
      )
    } else {
      currentState.copy(wallets = newWallets)
    }
  }

  fun findLiveExitCandidates(
    botState: BotState,
    atrPctByKey: Map<String, Double> = emptyMap(),
    settings: AppSettings = AppSettings(),
    bestBidAskByKey: Map<String, Pair<Double, Double>> = emptyMap(),
    catastrophicBreakerPairs: Set<String> = emptySet(),
    d1DirectionByKey: Map<String, MacroDirection> = emptyMap(),
  ): List<Triple<OpenPosition, String, LogStatus>> {
    if (!botState.isRunning || botState.executionMode != BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
      return emptyList()
    }
    val toClose = mutableListOf<Triple<OpenPosition, String, LogStatus>>()
    botState.openPositions.filter { it.isLiveOrder }.forEach { pos ->
      if (botState.hasActivePendingOrder(pos.exchange, pos.pair, side = "SELL")) return@forEach
      val key = "${pos.exchange.id}|${pos.pair}"
      val bidAsk = bestBidAskByKey[key]
      val bestBid = bidAsk?.first?.takeIf { it.isFinite() && it > 0.0 } ?: pos.bestBidPrice.takeIf { it > 0.0 } ?: pos.currentPrice
      val bestAsk = bidAsk?.second?.takeIf { it.isFinite() && it > 0.0 } ?: pos.bestAskPrice.takeIf { it > 0.0 } ?: pos.currentPrice
      val feeProfile = settings.feeProfileFor(pos.exchange, pos.pair)
      val exitEval = costGuard.evaluateExitPermission(
        position = pos,
        bestBidPrice = bestBid,
        feeProfile = feeProfile,
        isCatastrophicCircuitBreakerTriggered = key in catastrophicBreakerPairs,
      )

      if (exitEval.permission != CostGuardExitPermission.PROFIT_TARGET_MET) {
        return@forEach
      }

      val grossPct = if (pos.entryPrice > 0.0) {
        ((exitEval.referenceBidOrAskPrice - pos.entryPrice) / pos.entryPrice) * 100.0
      } else {
        0.0
      }
      val effectiveTpPct = maxOf(botState.config.takeProfitPercent, MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT + pos.roundTripFeeTaxPct)
      val baseTrail = botState.config.trailingPullbackPercent.coerceIn(
        BotRiskEvaluator.MIN_TRAILING_PULLBACK_PCT,
        BotRiskEvaluator.MAX_TRAILING_PULLBACK_PCT,
      )
      val defaultCallbackPct = if (pos.exchange == Exchange.INDODAX) 0.50 else 0.35
      val d1Trail = effectiveTrailingPullbackPercent(baseTrail, d1DirectionByKey[key])
      val exchangeCallbackPct = maxOf(d1Trail, defaultCallbackPct)
      val minExit = exitEval.minProfitableExitPrice
      val peakRef = if (pos.breakevenLocked && pos.peakPriceSinceBep > 0.0) {
        pos.peakPriceSinceBep
      } else {
        pos.peakPriceSinceBep.takeIf { it.isFinite() && it > 0.0 }
          ?: pos.highestPriceSeen.takeIf { it.isFinite() && it > 0.0 }
          ?: exitEval.referenceBidOrAskPrice
      }
      val retraceFromPeak = if (peakRef > 0.0) {
        ((peakRef - exitEval.referenceBidOrAskPrice) / peakRef) * 100.0
      } else {
        0.0
      }

      when {
        botState.config.trailingStopEnabled &&
          (pos.breakevenLocked || exitEval.estimatedNetProfitPct >= SMART_TRAILING_ARM_NET_PCT) &&
          retraceFromPeak >= exchangeCallbackPct ->
          toClose += Triple(pos, "LIVE TRAILING PROFIT (+0.80% FLOOR)", LogStatus.SUCCESS)
        !botState.config.trailingStopEnabled && grossPct >= effectiveTpPct ->
          toClose += Triple(pos, "LIVE TAKE PROFIT NET (+0.80% FLOOR)", LogStatus.SUCCESS)
        pos.breakevenLocked && pos.dynamicStopLossPrice > 0.0 &&
          exitEval.referenceBidOrAskPrice <= maxOf(minExit, pos.dynamicStopLossPrice) ->
          toClose += Triple(pos, "LIVE PROFIT FLOOR LOCK", LogStatus.SUCCESS)
      }
    }
    return toClose
  }

  fun passesDynamicNetProfitFloor(
    entryPrice: Double,
    takeProfitPct: Double,
    feeProfile: com.example.model.ExchangeFeeProfile,
    resistanceCandles: List<OhlcvCandle>,
    timeframeDurationSec: Long = 0L,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): Boolean {
    if (!entryPrice.isFinite() || entryPrice <= 0.0) return false
    val sanitized = resistanceCandles.filter {
      it.open.isFinite() && it.open > 0.0 &&
        it.high.isFinite() && it.high > 0.0 &&
        it.low.isFinite() && it.low > 0.0 &&
        it.close.isFinite() && it.close > 0.0 &&
        it.high >= it.low
    }
    if (sanitized.size < 7) return false

    val safeNowSec = if (nowSec > 0L) nowSec else System.currentTimeMillis() / 1000L
    val inferredDurationSec = if (timeframeDurationSec > 0L) {
      timeframeDurationSec
    } else {
      val start = maxOf(1, sanitized.size - 10)
      var minDiff = Long.MAX_VALUE
      for (i in start until sanitized.size) {
        val diff = sanitized[i].timestampSec - sanitized[i - 1].timestampSec
        if (diff in 1L until minDiff) minDiff = diff
      }
      if (minDiff == Long.MAX_VALUE) 0L else minDiff
    }
    val closedCandles = if (inferredDurationSec > 0L) {
      sanitized.filter { it.timestampSec <= 0L || (it.timestampSec + inferredDurationSec) <= safeNowSec }
    } else {
      sanitized
    }
    if (closedCandles.size < 7) return false

    val nearestRes = FullMarketScreener.findNearestStructuralResistanceAbove(
      closedCandles = closedCandles,
      referencePrice = entryPrice,
      includeLastCandle = true,
    )
    val structuralOrConservativeTarget = if (nearestRes > entryPrice) {
      nearestRes
    } else {
      // Fail-closed ATH / breakout policy: never fall back to entryPrice * (1 + takeProfitPct / 100).
      // Require >= 14 closed candles and strictly positive closed ATR(14) for a conservative 1.0x ATR target.
      if (closedCandles.size < 14) return false
      val closedAtr14 = indicatorEngine.calculateAtr14(closedCandles, 14)
      if (!closedAtr14.isFinite() || closedAtr14 <= 0.0) return false
      entryPrice + closedAtr14
    }
    val eval = costGuard.validateEntryNetUpside(
      exchange = feeProfile.exchange,
      entryPrice = entryPrice,
      nearestStructuralTargetPrice = structuralOrConservativeTarget,
      feeProfile = feeProfile,
    )
    return eval.allowed
  }

  /**
   * Merges an executed live Safety Order into its position. Idempotent by
   * clientOrderId: replaying the same exchange fill is a no-op.
   */
  fun recordLiveSafetyOrderFill(
    currentState: BotState,
    positionId: String,
    result: LiveOrderExecutionResult,
    allocationPct: Int,
    settings: AppSettings,
    nowMillis: Long = System.currentTimeMillis(),
  ): BotState {
    val target = currentState.openPositions.firstOrNull { it.id == positionId && it.isLiveOrder }
      ?: return currentState
    if (!result.executedPrice.isFinite() || result.executedPrice <= 0.0 ||
      !result.executedCoinQty.isFinite() || result.executedCoinQty <= 0.0 ||
      !result.quoteTotal.isFinite() || result.quoteTotal <= 0.0
    ) {
      throw InvalidOrderExecutionException("Hasil Safety Order tidak valid; jangan merge tranche.")
    }
    if (result.clientOrderId.isNotBlank() &&
      target.lastSafetyOrderClientOrderId == result.clientOrderId
    ) {
      return currentState // replay: qty/capital/fee must not double
    }
    if (target.activeTranches >= target.maxTranches) return currentState

    val quote = target.exchange.quoteCurrencyForPair(target.pair)
    val feeProfile = settings.feeProfileFor(target.exchange, target.pair)
    val addedFeeTax = BigDecimal.valueOf(result.estimatedFee)
      .add(BigDecimal.valueOf(result.estimatedTax), MathContext.DECIMAL128)
      .setScale(8, RoundingMode.HALF_UP)
    val bdAddedQty = BigDecimal.valueOf(result.executedCoinQty)
    val bdAddedCap = BigDecimal.valueOf(result.quoteTotal)
    val bdTotalQty = BigDecimal.valueOf(target.acquiredCoinQty).add(bdAddedQty, MathContext.DECIMAL128)
    val bdTotalCap = BigDecimal.valueOf(target.capitalAllocated).add(bdAddedCap, MathContext.DECIMAL128)
    val bdTotalFee = BigDecimal.valueOf(target.entryFeeAndTaxPaid).add(addedFeeTax, MathContext.DECIMAL128)
    val bdNewAvg = bdTotalCap.subtract(bdTotalFee, MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
      .divide(bdTotalQty, 8, RoundingMode.HALF_UP)
    val exitRate = BigDecimal.valueOf(feeProfile.exitCostPct)
      .divide(HUNDRED, MathContext.DECIMAL128)
      .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
    val bdDenom = BigDecimal.ONE.subtract(exitRate, MathContext.DECIMAL128).max(MIN_DENOM_FACTOR)
    val bdNewBep = bdTotalCap.divide(bdTotalQty.multiply(bdDenom, MathContext.DECIMAL128), 8, RoundingMode.HALF_UP)
    val newAvg = bdNewAvg.toDouble()
    val newBep = bdNewBep.toDouble().takeIf { it.isFinite() && it > 0.0 } ?: newAvg
    val newMinExit = computeMinProfitableExitPrice(
      exchange = target.exchange,
      avgEntryPrice = newAvg,
      breakEvenPrice = newBep,
      roundTripPct = feeProfile.totalRoundTripPct,
      feeProfile = feeProfile,
      pair = target.pair,
    )
    val newCount = (target.activeTranches + 1).coerceAtMost(target.maxTranches)
    val updatedPos = target.copy(
      entryPrice = newAvg,
      lastEntryPrice = result.executedPrice,
      currentPrice = result.executedPrice,
      breakEvenPrice = newBep,
      minProfitableExitPrice = newMinExit,
      capitalAllocated = bdTotalCap.toDouble(),
      acquiredCoinQty = bdTotalQty.toDouble(),
      entryFeeAndTaxPaid = bdTotalFee.toDouble(),
      activeTranches = newCount,
      trancheCapitalPctUsed = (target.trancheCapitalPctUsed + allocationPct).coerceAtMost(100),
      lastSafetyOrderAtMillis = nowMillis,
      lastSafetyOrderClientOrderId = result.clientOrderId,
      lastSellGateStatus = "RECOVERY_TRANCHE_${newCount}_4",
      recoveryModeActive = result.executedPrice < newMinExit,
      breakevenLocked = result.executedPrice >= newMinExit,
      peakPriceSinceBep = if (result.executedPrice >= newMinExit) result.executedPrice else 0.0,
    )
    val log = ExecutionLog(
      id = "log-${System.nanoTime()}",
      timestamp = CurrencyFormatter.formatWibTimestamp(nowMillis),
      exchange = target.exchange,
      pair = target.pair,
      action = "LIVE SAFETY ORDER ${newCount}/${target.maxTranches}",
      detailId = "SO #${result.orderId} (${result.clientOrderId}) +$allocationPct% → Avg ${CurrencyFormatter.formatPrice(newAvg, quote)} · Min Exit ${CurrencyFormatter.formatPrice(newMinExit, quote)}",
      feeAmount = result.estimatedFee,
      taxAmount = result.estimatedTax,
      price = result.executedPrice,
      status = LogStatus.SUCCESS,
      isLiveOrder = true,
    )
    val updatedLiveStats = if (quote.equals("IDR", ignoreCase = true)) {
      currentState.liveStats.copy(totalFeesTaxesIdr = currentState.liveStats.totalFeesTaxesIdr + result.estimatedFee + result.estimatedTax)
    } else {
      currentState.liveStats.copy(totalFeesTaxesUsdt = currentState.liveStats.totalFeesTaxesUsdt + result.estimatedFee + result.estimatedTax)
    }
    return currentState.copy(
      liveStats = updatedLiveStats,
      openPositions = currentState.openPositions.map { if (it.id == positionId) updatedPos else it },
      executionLogs = (listOf(log) + currentState.executionLogs).take(40),
    )
  }

  fun recordLiveBuyExecution(
    currentState: BotState,
    result: LiveOrderExecutionResult,
    strategy: ScalpingStrategy,
    reasonText: String,
    settings: AppSettings,
    customStopLossPrice: Double? = null,
  ): BotState {
    if (!result.executedPrice.isFinite() || result.executedPrice <= 0.0 ||
      !result.quoteTotal.isFinite() || result.quoteTotal <= 0.0 ||
      !result.executedCoinQty.isFinite() || result.executedCoinQty <= 0.0
    ) {
      throw InvalidOrderExecutionException(
        "Hasil order BUY tidak valid (price=${result.executedPrice}, qty=${result.executedCoinQty}, quote=${result.quoteTotal}); " +
          "pemanggil wajib menandai PendingOrder, bukan menampilkan berhasil.",
      )
    }
    val identityKey = result.orderId.ifBlank { result.clientOrderId }
    val liveId = if (identityKey.isNotBlank()) "live-$identityKey" else "live-unknown-${System.nanoTime()}"
    if (currentState.openPositions.any {
        it.isLiveOrder &&
          OrderIdentity.matches(it.sourceOrderId, it.clientOrderId, result.orderId, result.clientOrderId)
      }
    ) {
      return currentState
    }
    val feeProfile = settings.feeProfileFor(result.exchange, result.pair)
    val quote = result.exchange.quoteCurrencyForPair(result.pair)
    val exitRate = (feeProfile.exitCostPct / 100.0).takeIf { it.isFinite() }?.coerceIn(0.0, 0.25) ?: 0.0
    val denomFactor = (1.0 - exitRate).coerceAtLeast(1e-6)
    val breakEven = (result.quoteTotal / (result.executedCoinQty * denomFactor)).takeIf { it.isFinite() && it > 0.0 }
      ?: (result.executedPrice * (1.0 + feeProfile.totalRoundTripPct / 100.0))
    val immediateNetExit = (result.executedCoinQty * result.executedPrice) * denomFactor
    val immediateNetVal = (immediateNetExit - result.quoteTotal).takeIf { it.isFinite() } ?: 0.0
    val immediateNetPct = if (result.quoteTotal > 0.0 && immediateNetVal.isFinite()) {
      (immediateNetVal / result.quoteTotal) * 100.0
    } else {
      -feeProfile.totalRoundTripPct
    }
    val nowWib = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis())

    val minExitPrice = computeMinProfitableExitPrice(
      exchange = result.exchange,
      avgEntryPrice = result.executedPrice,
      breakEvenPrice = breakEven,
      roundTripPct = feeProfile.totalRoundTripPct,
      feeProfile = feeProfile,
      pair = result.pair,
    )

    val livePos = OpenPosition(
      id = liveId,
      exchange = result.exchange,
      pair = result.pair,
      strategy = strategy,
      side = "LONG (LIVE)",
      entryPrice = result.executedPrice,
      currentPrice = result.executedPrice,
      highestPriceSeen = result.executedPrice,
      breakEvenPrice = breakEven,
      capitalAllocated = result.quoteTotal,
      acquiredCoinQty = result.executedCoinQty,
      entryFeeAndTaxPaid = result.estimatedFee + result.estimatedTax,
      roundTripFeeTaxPct = feeProfile.totalRoundTripPct,
      unrealizedNetPnlPercent = immediateNetPct,
      unrealizedNetPnlValue = immediateNetVal,
      openedAtLabel = nowWib,
      openedAtMillis = System.currentTimeMillis(),
      isLiveOrder = true,
      minProfitableExitPrice = minExitPrice,
      sourceOrderId = result.orderId,
      clientOrderId = result.clientOrderId,
      customStopLossPrice = customStopLossPrice?.takeIf { it.isFinite() && it > 0.0 && it < result.executedPrice },
      activeTranches = 1,
      maxTranches = 4,
      trancheCapitalPctUsed = 20,
      lastSellGateStatus = if (currentState.config.isProfitOnlyGuardActive) "ARMED_NO_LOSS_SELL" else "STANDARD",
      lastEntryPrice = result.executedPrice,
    )

    val log = ExecutionLog(
      id = "log-${System.nanoTime()}",
      timestamp = nowWib,
      exchange = result.exchange,
      pair = result.pair,
      action = "LIVE BUY SPOT (${strategy.shortNumberLabel})",
      detailId = "Order #${result.orderId} • $reasonText • Beli ${CurrencyFormatter.formatCoinQty(result.executedCoinQty)} koin (Akun Trading Spot)",
      feeAmount = result.estimatedFee,
      taxAmount = result.estimatedTax,
      price = result.executedPrice,
      status = LogStatus.SUCCESS,
      isLiveOrder = true,
    )

    val updatedLiveStats = if (quote.equals("IDR", ignoreCase = true)) {
      currentState.liveStats.copy(totalFeesTaxesIdr = currentState.liveStats.totalFeesTaxesIdr + result.estimatedFee + result.estimatedTax)
    } else {
      currentState.liveStats.copy(totalFeesTaxesUsdt = currentState.liveStats.totalFeesTaxesUsdt + result.estimatedFee + result.estimatedTax)
    }

    return currentState.copy(
      liveStats = updatedLiveStats,
      openPositions = listOf(livePos) + currentState.openPositions,
      executionLogs = (listOf(log) + currentState.executionLogs).take(40),
    )
  }

  /** Add only the unbooked remainder of a cumulative partial fill. Never opens a second position. */
  fun recordLiveBuyFillDelta(
    currentState: BotState,
    positionId: String,
    deltaCoinQty: Double,
    deltaQuoteAmount: Double,
    deltaFeeTax: Double,
    fillPrice: Double,
    settings: AppSettings,
    clientOrderId: String,
  ): BotState {
    val target = currentState.openPositions.firstOrNull { it.id == positionId && it.isLiveOrder }
      ?: return currentState
    if (!deltaCoinQty.isFinite() || deltaCoinQty <= 0.0 ||
      !deltaQuoteAmount.isFinite() || deltaQuoteAmount <= 0.0
    ) {
      return currentState
    }
    val quote = target.exchange.quoteCurrencyForPair(target.pair)
    val feeProfile = settings.feeProfileFor(target.exchange, target.pair)
    val addedFeeTax = BigDecimal.valueOf(deltaFeeTax.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
      .setScale(8, RoundingMode.HALF_UP)
    val bdAddedQty = BigDecimal.valueOf(deltaCoinQty)
    val bdAddedCap = BigDecimal.valueOf(deltaQuoteAmount)
    val bdTotalQty = BigDecimal.valueOf(target.acquiredCoinQty).add(bdAddedQty, MathContext.DECIMAL128)
    val bdTotalCap = BigDecimal.valueOf(target.capitalAllocated).add(bdAddedCap, MathContext.DECIMAL128)
    val bdTotalFee = BigDecimal.valueOf(target.entryFeeAndTaxPaid).add(addedFeeTax, MathContext.DECIMAL128)
    val bdNewAvg = bdTotalCap.subtract(bdTotalFee, MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
      .divide(bdTotalQty, 8, RoundingMode.HALF_UP)
    val exitRate = BigDecimal.valueOf(feeProfile.exitCostPct)
      .divide(HUNDRED, MathContext.DECIMAL128)
      .coerceIn(BigDecimal.ZERO, MAX_SAFE_FEE_RATE)
    val bdDenom = BigDecimal.ONE.subtract(exitRate, MathContext.DECIMAL128).max(MIN_DENOM_FACTOR)
    val bdNewBep = bdTotalCap.divide(bdTotalQty.multiply(bdDenom, MathContext.DECIMAL128), 8, RoundingMode.HALF_UP)
    val newAvg = bdNewAvg.toDouble()
    val newBep = bdNewBep.toDouble().takeIf { it.isFinite() && it > 0.0 } ?: newAvg
    val newMinExit = computeMinProfitableExitPrice(
      exchange = target.exchange,
      avgEntryPrice = newAvg,
      breakEvenPrice = newBep,
      roundTripPct = feeProfile.totalRoundTripPct,
      feeProfile = feeProfile,
      pair = target.pair,
    )
    val px = fillPrice.takeIf { it.isFinite() && it > 0.0 } ?: target.currentPrice
    val updatedPos = target.copy(
      entryPrice = newAvg,
      lastEntryPrice = px,
      currentPrice = px,
      breakEvenPrice = newBep,
      minProfitableExitPrice = newMinExit,
      capitalAllocated = bdTotalCap.toDouble(),
      acquiredCoinQty = bdTotalQty.toDouble(),
      entryFeeAndTaxPaid = bdTotalFee.toDouble(),
    )
    val log = ExecutionLog(
      id = "log-${System.nanoTime()}",
      timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
      exchange = target.exchange,
      pair = target.pair,
      action = "LIVE BUY PARTIAL FILL DELTA",
      detailId = "Sisa fill $clientOrderId +${CurrencyFormatter.formatCoinQty(deltaCoinQty)} koin ke posisi ${target.id}",
      feeAmount = addedFeeTax.toDouble(),
      taxAmount = 0.0,
      price = px,
      status = LogStatus.SUCCESS,
      isLiveOrder = true,
    )
    return currentState.copy(
      openPositions = currentState.openPositions.map { if (it.id == positionId) updatedPos else it },
      executionLogs = (listOf(log) + currentState.executionLogs).take(40),
    )
  }

  fun recordLiveSellExecution(
    currentState: BotState,
    positionId: String,
    result: LiveOrderExecutionResult,
    actionLabel: String,
    status: LogStatus,
    exitClosedCandleTsSec: Long? = null,
    closedNowMillis: Long = System.currentTimeMillis(),
    stepSize: Double = 0.0,
    minNotional: Double = 0.0,
  ): BotState {
    val target = currentState.openPositions.firstOrNull { it.id == positionId && it.isLiveOrder } ?: return currentState
    val quote = target.exchange.quoteCurrencyForPair(target.pair)
    val soldRawBd = BigDecimal.valueOf(result.executedCoinQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
    val heldBd = BigDecimal.valueOf(target.acquiredCoinQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
    // 0% sold (or unknown qty) must never close the position or book PnL.
    if (soldRawBd <= BigDecimal.ZERO || heldBd <= BigDecimal.ZERO) return currentState

    // Idempotency: the same exchange order must never be booked twice.
    val alreadyBooked = currentState.closedTrades.any { rec ->
      OrderIdentity.matches(rec.orderId, rec.clientOrderId, result.orderId, result.clientOrderId)
    }
    if (alreadyBooked) return currentState

    val qtyTolerance = heldBd
      .multiply(BigDecimal("0.00000001"))
      .max(BigDecimal("0.00000001"))
    if (soldRawBd > heldBd.add(qtyTolerance)) {
      // Local qty is stale: never delete the position silently.
      val nowMs = System.currentTimeMillis()
      val msg = "QTY_MISMATCH: sold ${soldRawBd.toPlainString()} > held ${heldBd.toPlainString()}; posisi tidak ditutup."
      val errLog = ExecutionLog(
        id = "log-${System.nanoTime()}",
        timestamp = CurrencyFormatter.formatWibTimestamp(nowMs),
        exchange = target.exchange,
        pair = target.pair,
        action = "QTY_MISMATCH",
        detailId = msg,
        feeAmount = 0.0,
        taxAmount = 0.0,
        price = result.executedPrice,
        status = LogStatus.WARNING,
        isLiveOrder = true,
      )
      return currentState.copy(
        openPositions = currentState.openPositions.map { p ->
          if (p.id == positionId) {
            p.copy(
              qtyMismatch = true,
              sellRetryExhausted = true,
              lastSellGateStatus = "QTY_MISMATCH",
              lastSellError = msg,
            )
          } else {
            p
          }
        },
        errorLogs = (listOf(errLog) + currentState.errorLogs).take(200),
      )
    }

    val soldBd = soldRawBd.min(heldBd)
    val remainingAfterSell = heldBd.subtract(soldBd).max(BigDecimal.ZERO)
    val remainingNotional = remainingAfterSell.toDouble() *
      (result.executedPrice.takeIf { it.isFinite() && it > 0.0 } ?: target.currentPrice)
    val dustRemainder = remainingAfterSell > BigDecimal.ZERO && (
      (stepSize.isFinite() && stepSize > 0.0 && remainingAfterSell.toDouble() + 1e-12 < stepSize) ||
        (minNotional.isFinite() && minNotional > 0.0 && remainingNotional + 1e-9 < minNotional)
      )
    val isFullSell = isFullSellQty(soldBd, heldBd) || dustRemainder
    val fractionBd = if (isFullSell) {
      BigDecimal.ONE
    } else {
      soldBd.divide(heldBd, 16, RoundingMode.HALF_UP)
    }
    val capitalTotalBd = BigDecimal.valueOf(target.capitalAllocated)
    val capitalPortionBd = if (isFullSell) {
      capitalTotalBd
    } else {
      capitalTotalBd.multiply(fractionBd, MathContext.DECIMAL128).setScale(8, RoundingMode.HALF_UP)
    }.min(capitalTotalBd).max(BigDecimal.ZERO)
    val entryFeeTotalBd = BigDecimal.valueOf(target.entryFeeAndTaxPaid)
    val entryFeePortionBd = entryFeeTotalBd
      .multiply(fractionBd, MathContext.DECIMAL128)
      .setScale(8, RoundingMode.HALF_UP)
      .min(entryFeeTotalBd)
      .max(BigDecimal.ZERO)
    val netProceedsBd = BigDecimal.valueOf(result.quoteTotal)
      .subtract(BigDecimal.valueOf(result.estimatedFee), MathContext.DECIMAL128)
      .subtract(BigDecimal.valueOf(result.estimatedTax), MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
      .setScale(8, RoundingMode.HALF_UP)
    val realizedNetPnlBd = netProceedsBd
      .subtract(capitalPortionBd, MathContext.DECIMAL128)
      .setScale(8, RoundingMode.HALF_UP)
    val realizedNetPctBd = if (capitalPortionBd > BigDecimal.ZERO) {
      realizedNetPnlBd
        .divide(capitalPortionBd, 6, RoundingMode.HALF_UP)
        .multiply(BigDecimal.valueOf(100L), MathContext.DECIMAL128)
    } else {
      BigDecimal.ZERO
    }
    val netProceeds = netProceedsBd.toDouble()
    val realizedNetPnl = realizedNetPnlBd.toDouble()
    val realizedNetPct = realizedNetPctBd.toDouble()

    // A position is ONE closed trade: partial chunks accumulate PnL/fees but only the
    // final chunk increments trade/win counters. Win/loss uses cumulative position PnL.
    val priorRealizedBd = currentState.closedTrades
      .filter { it.parentPositionId == target.id }
      .fold(BigDecimal.ZERO) { acc, t -> acc.add(BigDecimal.valueOf(t.netPnlValue)) }
    val cumulativeRealizedBd = priorRealizedBd.add(realizedNetPnlBd, MathContext.DECIMAL128)
    val isWin = cumulativeRealizedBd > BigDecimal.ZERO
    val closedIncrement = if (isFullSell) 1 else 0
    val winIncrement = if (isFullSell && isWin) 1 else 0

    val prevStratStats = currentState.liveStats.statsFor(target.strategy)
    val updatedStratStats = prevStratStats.copy(
      tradesCount = prevStratStats.tradesCount + closedIncrement,
      winsCount = prevStratStats.winsCount + winIncrement,
      netPnlIdr = if (quote.equals("IDR", ignoreCase = true)) prevStratStats.netPnlIdr + realizedNetPnl else prevStratStats.netPnlIdr,
      netPnlUsdt = if (!quote.equals("IDR", ignoreCase = true)) prevStratStats.netPnlUsdt + realizedNetPnl else prevStratStats.netPnlUsdt,
    )
    val newStrategyMap = currentState.liveStats.strategyStats.toMutableMap().apply {
      put(target.strategy, updatedStratStats)
    }

    val updatedLiveStats = currentState.liveStats.copy(
      realizedNetPnlIdr = if (quote.equals("IDR", ignoreCase = true)) currentState.liveStats.realizedNetPnlIdr + realizedNetPnl else currentState.liveStats.realizedNetPnlIdr,
      realizedNetPnlUsdt = if (!quote.equals("IDR", ignoreCase = true)) currentState.liveStats.realizedNetPnlUsdt + realizedNetPnl else currentState.liveStats.realizedNetPnlUsdt,
      totalFeesTaxesIdr = if (quote.equals("IDR", ignoreCase = true)) currentState.liveStats.totalFeesTaxesIdr + result.estimatedFee + result.estimatedTax else currentState.liveStats.totalFeesTaxesIdr,
      totalFeesTaxesUsdt = if (!quote.equals("IDR", ignoreCase = true)) currentState.liveStats.totalFeesTaxesUsdt + result.estimatedFee + result.estimatedTax else currentState.liveStats.totalFeesTaxesUsdt,
      totalTradesClosed = currentState.liveStats.totalTradesClosed + closedIncrement,
      totalWins = currentState.liveStats.totalWins + winIncrement,
      strategyStats = newStrategyMap,
    )

    val closedNowMs = closedNowMillis
    val stateWithCooldown = if (isFullSell) {
      val resolvedExitCandleTs = exitClosedCandleTsSec
        ?: fallbackClosedCandleTimestampSec(closedNowMs, currentState.config.entryTimeframe.durationSec)
      currentState.withRecordedFullExitCooldown(
        exchange = target.exchange,
        pair = target.pair,
        isLive = true,
        closedAtMillis = closedNowMs,
        realizedNetPnl = realizedNetPnl,
        exitClosedCandleTsSec = resolvedExitCandleTs,
      )
    } else {
      currentState
    }
    val closedNowWib = CurrencyFormatter.formatWibTimestamp(closedNowMs)
    val grossCostBeforeEntryFee = capitalPortionBd
      .subtract(entryFeePortionBd, MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
    val grossPnlVal = BigDecimal.valueOf(result.quoteTotal)
      .subtract(grossCostBeforeEntryFee, MathContext.DECIMAL128)
      .setScale(8, RoundingMode.HALF_UP)
      .toDouble()
    val exitFeeTaxTotal = result.estimatedFee + result.estimatedTax
    val closedRecord = ClosedTradeRecord(
      id = "live-trade-${System.nanoTime()}",
      exchange = target.exchange,
      pair = target.pair,
      strategy = target.strategy,
      entryPrice = target.entryPrice,
      exitPrice = result.executedPrice,
      coinQty = soldBd.toDouble(),
      capitalAllocated = capitalPortionBd.toDouble(),
      grossProceeds = result.quoteTotal,
      entryFeeTax = entryFeePortionBd.toDouble(),
      exitFeeTax = exitFeeTaxTotal,
      totalFeeTax = entryFeePortionBd.toDouble() + exitFeeTaxTotal,
      grossPnlValue = grossPnlVal,
      netPnlValue = realizedNetPnl,
      netPnlPct = realizedNetPct,
      exitReason = if (isFullSell) actionLabel else "$actionLabel (PARSIAL)",
      openedAtLabel = target.openedAtLabel,
      openedAtMillis = target.openedAtMillis,
      closedAtLabel = closedNowWib,
      closedAtMillis = closedNowMs,
      isLiveOrder = true,
      quoteCurrency = quote,
      orderId = result.orderId,
      clientOrderId = result.clientOrderId,
      isPartialSell = !isFullSell,
      parentPositionId = target.id,
      buyTradingFee = entryFeePortionBd.toDouble(),
      sellTradingFee = result.estimatedFee,
      taxAmount = result.estimatedTax,
    )

    val remainingQtyBd = heldBd.subtract(soldBd).max(BigDecimal.ZERO)
    val remainingCapitalBd = capitalTotalBd.subtract(capitalPortionBd).max(BigDecimal.ZERO)
    val remainingEntryFeeBd = entryFeeTotalBd.subtract(entryFeePortionBd).max(BigDecimal.ZERO)
    val updatedPositions = if (isFullSell) {
      currentState.openPositions.filterNot { it.id == positionId }
    } else {
      currentState.openPositions.map { pos ->
        if (pos.id == positionId) {
          pos.copy(
            acquiredCoinQty = remainingQtyBd.toDouble(),
            capitalAllocated = remainingCapitalBd.toDouble(),
            entryFeeAndTaxPaid = remainingEntryFeeBd.toDouble(),
            currentPrice = result.executedPrice.takeIf { it.isFinite() && it > 0.0 } ?: pos.currentPrice,
            lastSellGateStatus = "PARTIAL_SELL_REMAINING",
          )
        } else {
          pos
        }
      }
    }

    val log = ExecutionLog(
      id = "log-${System.nanoTime()}",
      timestamp = closedNowWib,
      exchange = target.exchange,
      pair = target.pair,
      action = if (isFullSell) "$actionLabel (LIVE)" else "$actionLabel (LIVE PARSIAL)",
      detailId = "Order #${result.orderId} • " +
        (if (!isFullSell) "Terjual ${soldBd.toPlainString()} dari ${heldBd.toPlainString()} koin • " else "") +
        "Net ${CurrencyFormatter.formatSignedMoney(realizedNetPnl, quote)} (${CurrencyFormatter.formatSignedPercent(realizedNetPct)}) • " +
        if (isFullSell) "posisi ditutup" else "sisa ${remainingQtyBd.toPlainString()} koin tetap terbuka",
      feeAmount = result.estimatedFee,
      taxAmount = result.estimatedTax,
      price = result.executedPrice,
      status = status,
      isLiveOrder = true,
    )

    return stateWithCooldown.copy(
      liveStats = updatedLiveStats,
      openPositions = updatedPositions,
      pendingFvgOrders = if (isFullSell) {
        currentState.pendingFvgOrders.filterNot {
          it.exchangeId.equals(target.exchange.id, ignoreCase = true) &&
            it.pair.equals(target.pair, ignoreCase = true)
        }
      } else {
        currentState.pendingFvgOrders
      },
      executionLogs = (listOf(log) + currentState.executionLogs).take(40),
      closedTrades = (listOf(closedRecord) + currentState.closedTrades).take(150),
    )
  }

  /** Full close when sold qty is within 1e-8 relative of held qty (never Double ==). */
  private fun isFullSellQty(sold: BigDecimal, held: BigDecimal): Boolean {
    if (sold <= BigDecimal.ZERO || held <= BigDecimal.ZERO) return false
    val tolerance = held
      .multiply(BigDecimal("0.00000001"))
      .max(BigDecimal("0.00000001"))
    // sold > held is an anomaly, never a normal full close.
    if (sold > held.add(tolerance)) return false
    return sold >= held.subtract(tolerance)
  }

  private fun subtractQuote(balance: Double, amount: Double): Double =
    BigDecimal.valueOf(balance)
      .subtract(BigDecimal.valueOf(amount), MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
      .setScale(8, RoundingMode.HALF_UP)
      .toDouble()

  private fun addQuote(balance: Double, amount: Double): Double =
    BigDecimal.valueOf(balance)
      .add(BigDecimal.valueOf(amount), MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
      .setScale(8, RoundingMode.HALF_UP)
      .toDouble()

  companion object {
    const val SMART_TRAILING_ARM_NET_PCT = 1.20
    const val SMART_TRAILING_CALLBACK_PCT = 0.45
    private val HUNDRED = BigDecimal("100")
    private val MAX_SAFE_FEE_RATE = BigDecimal("0.25")
    private val MIN_DENOM_FACTOR = BigDecimal("0.000001")
  }
}
