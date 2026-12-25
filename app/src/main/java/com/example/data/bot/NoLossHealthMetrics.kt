package com.example.data.bot

import com.example.model.AppSettings
import com.example.model.ClosedTradeRecord
import com.example.model.OpenPosition
import kotlin.math.max

data class NoLossHealthMetrics(
  val activePositionsCount: Int,
  val totalInvestedCapital: Double,
  val estimatedNetExitValue: Double,
  val floatingPnl: Double,
  val floatingDrawdownPct: Double,
  val avgHoldingMillis: Long?,
  val maxActiveHoldingMillis: Long,
  val isMaxHoldingWarning: Boolean,
  val remainingSoReserve: Double,
  val nextSoAmount: Double,
  val isCashSufficientForNextSo: Boolean,
  val trancheProgressLabel: String,
  val trancheProgressFraction: Double,
  val quoteCurrency: String,
)

const val MAX_ACTIVE_HOLDING_WARNING_MS = 72L * 3_600_000L

/**
 * Pure SSOT for the NO_LOSS_SELL health card.
 * Sell-side fee+tax is deducted from the mark value before comparing to invested capital.
 */
fun computeNoLossHealthMetrics(
  openPositions: List<OpenPosition>,
  closedTrades: List<ClosedTradeRecord>,
  freeCashBalance: Double,
  allocationPct: Int,
  activeSlots: Int,
  quoteCurrency: String,
  settings: AppSettings,
  nowMillis: Long = System.currentTimeMillis(),
): NoLossHealthMetrics {
  val activeUsed = openPositions.sumOf {
    it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0
  }
  val plan = buildCapitalPlan(
    freeCash = freeCashBalance,
    activeUsedCapital = activeUsed,
    allocationPct = allocationPct,
    activeSlots = activeSlots.coerceAtLeast(1),
    quoteCurrency = quoteCurrency,
  )

  var invested = 0.0
  var netExit = 0.0
  var remainingSo = 0.0
  var nextSo = 0.0
  var maxActiveHold = 0L
  openPositions.forEach { pos ->
    val mark = pos.currentPrice.takeIf { it.isFinite() && it > 0.0 }
      ?: pos.entryPrice.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val qty = pos.acquiredCoinQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val fee = settings.feeProfileFor(pos.exchange, pos.pair)
    val sellCostRate = ((fee.sellFeePct + fee.sellTaxPct) / 100.0).coerceIn(0.0, 0.25)
    invested += pos.capitalAllocated.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    netExit += qty * mark * (1.0 - sellCostRate)
    val bullet = plan.slotState(pos.activeTranches)
    remainingSo += bullet.remainingEntryAmounts.sumOf { it.toDouble() }
    nextSo += bullet.remainingEntryAmounts.firstOrNull()?.toDouble() ?: 0.0
    if (pos.openedAtMillis > 0L) {
      maxActiveHold = max(maxActiveHold, (nowMillis - pos.openedAtMillis).coerceAtLeast(0L))
    }
  }

  val floatingPnl = netExit - invested
  val drawdownPct = if (invested > 0.0) {
    max(0.0, ((invested - netExit) / invested) * 100.0)
  } else {
    0.0
  }
  val holdingDiffs = closedTrades.mapNotNull { trade ->
    val opened = trade.openedAtMillis
    val closed = trade.closedAtMillis
    if (opened > 0L && closed > opened) closed - opened else null
  }
  val firstPos = openPositions.firstOrNull()
  return NoLossHealthMetrics(
    activePositionsCount = openPositions.size,
    totalInvestedCapital = invested,
    estimatedNetExitValue = netExit,
    floatingPnl = floatingPnl,
    floatingDrawdownPct = drawdownPct,
    avgHoldingMillis = holdingDiffs.takeIf { it.isNotEmpty() }?.average()?.toLong(),
    maxActiveHoldingMillis = maxActiveHold,
    isMaxHoldingWarning = maxActiveHold > MAX_ACTIVE_HOLDING_WARNING_MS,
    remainingSoReserve = remainingSo,
    nextSoAmount = nextSo,
    isCashSufficientForNextSo = nextSo <= 0.0 || freeCashBalance + 1e-9 >= nextSo,
    trancheProgressLabel = firstPos?.let {
      "T${it.activeTranches}/${it.maxTranches}" + if (openPositions.size > 1) " · ${openPositions.size} posisi" else ""
    } ?: "T0/4",
    trancheProgressFraction = firstPos?.let {
      (it.activeTranches.toDouble() / it.maxTranches.coerceAtLeast(1).toDouble()).coerceIn(0.0, 1.0)
    } ?: 0.0,
    quoteCurrency = quoteCurrency,
  )
}
