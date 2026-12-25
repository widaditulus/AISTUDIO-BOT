package com.example.data.bot

import com.example.model.AppSettings
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.ExecutionLog
import com.example.model.LogStatus
import com.example.model.OpenPosition
import com.example.model.OrphanHolding
import com.example.model.SpotAssetHolding
import com.example.util.CurrencyFormatter
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale

enum class RecoveryActionType {
  TAKE_PROFIT_TRAILING_SELL,
  HOLDING_RECOVERY,
}

data class PositionRecoveryDecision(
  val positionId: String,
  val pair: String,
  val action: RecoveryActionType,
  val minProfitableExitPrice: Double,
  val currentPrice: Double,
  val lockedCapitalExcludedFromRadar: Double,
  val trailingFloorPrice: Double,
  val reasonId: String,
)

data class StartupRecoveryReconciliationResult(
  val updatedBotState: BotState,
  val decisions: List<PositionRecoveryDecision>,
  val totalRecoveryLockedByQuote: Map<String, Double>,
  val positionsReadyForProfitExitIds: Set<String>,
  val mutated: Boolean,
  /** Holdings fetch failed: qty kept, must reconcile again before any exit. */
  val needsReconciliationIds: Set<String> = emptySet(),
  /** Holdings fetched successfully but the coin is missing/zero on the exchange. */
  val discrepancyPositionIds: Set<String> = emptySet(),
)

enum class HoldingsFetchState { NOT_PROVIDED, SUCCESS, FAILED }

/**
 * Position Recovery & State Reconciliation Manager.
 *
 * Guarantees that:
 * 1. `Min_Profitable_Exit_Price` computed via `MultiExchangeCostGuard` (`+0.80%` pure net profit floor
 *    after buy fee, slippage buffer, sell fee & PPN/PPh on Indodax) using exact `BigDecimal` arithmetic.
 * 2. Persisted BUY positions are reconciled against live exchange spot balances and market prices on app startup/restart.
 * 3. Underwater positions are locked into `HOLDING_RECOVERY`, excluding their capital from Free Cash
 *    used by `AUTO-RADAR TOP 5`, and are NEVER sold at a loss on pause, stop, or app restart.
 * 4. Once `Current_Price >= Min_Profitable_Exit_Price`, arms `0.3%` trailing profit callback to secure net profit.
 */
class PositionRecoveryManager(
  private val costGuard: MultiExchangeCostGuard = MultiExchangeCostGuard(),
) {

  fun calculateMinProfitableExitPrice(
    avgBuyPrice: Double,
    feeProfile: ExchangeFeeProfile,
    exchange: Exchange = feeProfile.exchange,
  ): Double {
    if (!avgBuyPrice.isFinite() || avgBuyPrice <= 0.0) return 0.0
    val schedule = costGuard.resolveCostSchedule(
      exchange = exchange,
      feeProfile = feeProfile,
    )
    val rawMinExit = costGuard.computeMinProfitableLongSellPrice(avgBuyPrice, schedule)
    val bdRaw = BigDecimal.valueOf(rawMinExit)
    val tick = if (exchange == Exchange.INDODAX) BigDecimal.ONE else BigDecimal("0.00000001")
    val ceilingUnits = bdRaw.divide(tick, 0, RoundingMode.CEILING)
    return ceilingUnits.multiply(tick, MathContext.DECIMAL128).toDouble().coerceAtLeast(avgBuyPrice)
  }

  /**
   * Anti-double-buy guard: a pair with an open position (including HOLDING_RECOVERY)
   * or an active pending FVG/DCA order must never receive another entry.
   */
  fun isPairBlockedForNewEntry(
    botState: BotState,
    exchange: Exchange,
    pair: String,
  ): Boolean {
    val openExposure = botState.openPositions.any {
      it.exchange == exchange && it.pair.equals(pair, ignoreCase = true)
    }
    val pendingExposure = botState.pendingFvgOrders.any {
      it.exchangeId.equals(exchange.id, ignoreCase = true) && it.pair.equals(pair, ignoreCase = true)
    }
    val ambiguousOrder = botState.hasActivePendingOrder(exchange, pair)
    // Fail-closed: a corrupt position record may hide live exposure on any pair.
    val corruptPositions = botState.openPositionsCorrupt
    return openExposure || pendingExposure || ambiguousOrder || corruptPositions
  }

  fun reconcileOnStartupOrRestart(
    botState: BotState,
    settings: AppSettings,
    livePricesByKey: Map<String, Double>,
    liveHoldingsByExchange: Map<Exchange, List<SpotAssetHolding>> = emptyMap(),
    bestBidAskByKey: Map<String, Pair<Double, Double>> = emptyMap(),
    holdingsFetchState: HoldingsFetchState =
      if (liveHoldingsByExchange.isEmpty()) HoldingsFetchState.NOT_PROVIDED else HoldingsFetchState.SUCCESS,
  ): StartupRecoveryReconciliationResult {
    if (botState.openPositions.isEmpty()) {
      return StartupRecoveryReconciliationResult(
        updatedBotState = botState,
        decisions = emptyList(),
        totalRecoveryLockedByQuote = emptyMap(),
        positionsReadyForProfitExitIds = emptySet(),
        mutated = false,
      )
    }

    var mutated = false
    val decisions = mutableListOf<PositionRecoveryDecision>()
    val lockedByQuote = mutableMapOf<String, Double>()
    val readyExitIds = mutableSetOf<String>()
    val needsReconciliationIds = mutableSetOf<String>()
    val discrepancyPositionIds = mutableSetOf<String>()
    val newLogs = mutableListOf<ExecutionLog>()

    val reconciledPositions = botState.openPositions.map { pos ->
      val key = "${pos.exchange.id}|${pos.pair}"
      val quote = pos.exchange.quoteCurrencyForPair(pos.pair)
      val baseCoin = pos.pair.substringBefore('/').trim().uppercase(Locale.US)
      val feeProfile = settings.feeProfileFor(pos.exchange, pos.pair)

      val holdingsForEx = liveHoldingsByExchange[pos.exchange]
      val matchedHolding = holdingsForEx?.firstOrNull { it.asset.equals(baseCoin, ignoreCase = true) }
      val isLiveSpotPosition = pos.isLiveOrder
      val needsReconcile = isLiveSpotPosition && holdingsFetchState == HoldingsFetchState.FAILED
      val exchangeQty = matchedHolding?.totalQty?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      val localQty = pos.acquiredCoinQty.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      val discrepancy = isLiveSpotPosition && holdingsFetchState == HoldingsFetchState.SUCCESS &&
        (matchedHolding == null || matchedHolding.totalQty <= 0.0)
      val qtyMismatchLive = isLiveSpotPosition && holdingsFetchState == HoldingsFetchState.SUCCESS &&
        kotlin.math.abs(localQty - exchangeQty) > 1e-8
      if (needsReconcile || qtyMismatchLive) needsReconciliationIds += pos.id
      if (discrepancy) discrepancyPositionIds += pos.id
      // Never auto-shrink or auto-grow local qty from a possibly lagged exchange balance
      // (open orders, unsettled fills). Keep the local qty and require reconciliation.
      val reconciledQty = pos.acquiredCoinQty
      fun applyBalanceState(base: OpenPosition): OpenPosition = when {
        needsReconcile || qtyMismatchLive -> base.copy(
          recoveryModeActive = true,
          lastSellGateStatus = "RECONCILE_REQUIRED",
          qtyMismatch = true,
        )
        else -> base
      }

      val livePrice = livePricesByKey[key]?.takeIf { it.isFinite() && it > 0.0 }
        ?: matchedHolding?.marketPriceInQuote?.takeIf { it.isFinite() && it > 0.0 }
        ?: pos.currentPrice.takeIf { it.isFinite() && it > 0.0 }
        ?: pos.entryPrice
      val bidAsk = bestBidAskByKey[key]
      val liveBestBid = bidAsk?.first?.takeIf { it.isFinite() && it > 0.0 } ?: livePrice
      val liveBestAsk = bidAsk?.second?.takeIf { it.isFinite() && it > 0.0 } ?: livePrice

      val updatedTemp = pos.copy(
        currentPrice = livePrice,
        acquiredCoinQty = reconciledQty,
        bestBidPrice = liveBestBid,
        bestAskPrice = liveBestAsk,
      )
      val exitEval = costGuard.evaluateExitPermission(
        position = updatedTemp,
        bestBidPrice = liveBestBid,
        feeProfile = feeProfile,
      )

      val minExit = exitEval.minProfitableExitPrice
      val trueBep = exitEval.trueBreakEvenPrice
      val peakPrice = maxOf(
        pos.highestPriceSeen.takeIf { it.isFinite() && it > 0.0 } ?: livePrice,
        livePrice,
      )
      val trailingFloor = minExit
      val callbackFloor = peakPrice * (1.0 - TRAILING_PROFIT_CALLBACK_RATE)
      val netPnlVal = exitEval.estimatedNetProfitValue
      val netPnlPct = exitEval.estimatedNetProfitPct

      val isProfitableAboveMin = exitEval.permission == CostGuardExitPermission.PROFIT_TARGET_MET
      if (isProfitableAboveMin) {
        val armedFloor = maxOf(minExit, callbackFloor)
        val callbackHit = peakPrice >= minExit && liveBestBid <= callbackFloor && callbackFloor >= minExit
        if (callbackHit) {
          readyExitIds += pos.id
        }
        decisions += PositionRecoveryDecision(
          positionId = pos.id,
          pair = pos.pair,
          action = RecoveryActionType.TAKE_PROFIT_TRAILING_SELL,
          minProfitableExitPrice = minExit,
          currentPrice = exitEval.referenceBidOrAskPrice,
          lockedCapitalExcludedFromRadar = pos.capitalAllocated,
          trailingFloorPrice = armedFloor,
          reasonId = "Harga ${CurrencyFormatter.formatPrice(exitEval.referenceBidOrAskPrice, quote)} menembus lantai +0.80% Net (${CurrencyFormatter.formatPrice(minExit, quote)}).",
        )
        val updated = applyBalanceState(
          updatedTemp.copy(
            highestPriceSeen = peakPrice,
            breakEvenPrice = trueBep,
            minProfitableExitPrice = minExit,
            breakevenLocked = true,
            peakPriceSinceBep = maxOf(pos.peakPriceSinceBep, peakPrice),
            dynamicStopLossPrice = minExit,
            recoveryModeActive = false,
            lastSellGateStatus = if (callbackHit) "RECOVERY_TRAILING_EXIT_READY" else "RECOVERY_PROFIT_ARMED",
            unrealizedNetPnlValue = netPnlVal,
            unrealizedNetPnlPercent = netPnlPct,
          ),
        )
        if (updated != pos) mutated = true
        updated
      } else {
        // Holding Recovery Mode: Lock capital and exclude from Top 7 Radar allocation; NEVER cut loss
        lockedByQuote[quote] = (lockedByQuote[quote] ?: 0.0) + pos.capitalAllocated
        decisions += PositionRecoveryDecision(
          positionId = pos.id,
          pair = pos.pair,
          action = RecoveryActionType.HOLDING_RECOVERY,
          minProfitableExitPrice = minExit,
          currentPrice = exitEval.referenceBidOrAskPrice,
          lockedCapitalExcludedFromRadar = pos.capitalAllocated,
          trailingFloorPrice = trailingFloor,
          reasonId = "HOLDING_RECOVERY: ${exitEval.reasonId}",
        )
        val updated = applyBalanceState(
          updatedTemp.copy(
            highestPriceSeen = peakPrice,
            breakEvenPrice = trueBep,
            minProfitableExitPrice = minExit,
            recoveryModeActive = true,
            lastSellGateStatus = "HOLDING_RECOVERY",
            unrealizedNetPnlValue = netPnlVal,
            unrealizedNetPnlPercent = netPnlPct,
          ),
        )
        if (!pos.recoveryModeActive || pos.lastSellGateStatus != "HOLDING_RECOVERY") {
          newLogs += ExecutionLog(
            id = "log-rec-${System.nanoTime()}",
            timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
            exchange = pos.exchange,
            pair = pos.pair,
            action = "HOLDING_RECOVERY AKTIF",
            detailId = "Rekonsiliasi startup/restart: Tahan ${pos.pair} (Anti-Rugi) hingga Best Bid ≥ ${CurrencyFormatter.formatPrice(minExit, quote)} (termasuk fee/pajak/slippage +0.80% net).",
            feeAmount = 0.0,
            taxAmount = 0.0,
            price = livePrice,
            status = LogStatus.WARNING,
            isLiveOrder = pos.isLiveOrder,
          )
        }
        if (updated != pos) mutated = true
        updated
      }
    }

    val updatedState = if (mutated || newLogs.isNotEmpty()) {
      botState.copy(
        openPositions = reconciledPositions,
        executionLogs = (newLogs + botState.executionLogs).take(40),
      )
    } else {
      botState
    }

    return StartupRecoveryReconciliationResult(
      updatedBotState = updatedState,
      decisions = decisions,
      totalRecoveryLockedByQuote = lockedByQuote,
      positionsReadyForProfitExitIds = readyExitIds,
      mutated = mutated || newLogs.isNotEmpty(),
      needsReconciliationIds = needsReconciliationIds,
      discrepancyPositionIds = discrepancyPositionIds,
    )
  }

  /**
   * Exchange coins with no local position are ORPHAN_HOLDING. They are shown,
   * never sold automatically.
   */
  fun detectOrphanHoldings(
    holdings: List<SpotAssetHolding>,
    positions: List<OpenPosition>,
  ): List<OrphanHolding> = holdings.mapNotNull { holding ->
    if (holding.isCashQuote || holding.totalQty <= 0.0) return@mapNotNull null
    val base = holding.asset.trim().uppercase(Locale.US)
    val hasPosition = positions.any {
      it.exchange == holding.exchange &&
        it.pair.substringBefore('/').trim().uppercase(Locale.US) == base
    }
    if (hasPosition) {
      null
    } else {
      OrphanHolding(
        exchange = holding.exchange,
        asset = base,
        quantity = holding.totalQty,
        estimatedValueQuote = holding.estimatedMarketValue.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
        quoteCurrency = holding.quoteCurrency,
      )
    }
  }

  companion object {
    const val PROFIT_BUFFER_MULTIPLIER = "1.008"
    const val TRAILING_PROFIT_CALLBACK_RATE = 0.003
  }
}
