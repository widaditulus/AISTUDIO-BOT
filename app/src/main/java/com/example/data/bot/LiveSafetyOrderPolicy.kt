package com.example.data.bot

import java.math.BigDecimal
import java.math.MathContext

data class LiveSafetyOrderInput(
  val hasActivePendingOrder: Boolean,
  val pendingOrdersCorrupt: Boolean,
  val activeTranches: Int,
  val maxTranches: Int,
  val lastSafetyOrderAtMillis: Long,
  val nowMillis: Long,
  val cooldownMs: Long,
  val lastEntryPrice: Double,
  val currentPrice: Double,
  val requiredDrawdownPct: Double,
  val bearishGateAllows: Boolean,
  val freeCash: Double,
  val nextSoCapital: Double,
  val usedCapital: Double,
  val perSlotBudget: Double,
)

data class LiveSafetyOrderDecision(val allowed: Boolean, val reason: String)

/** Pure fail-closed guard for live Spot SO 2-4. */
object LiveSafetyOrderPolicy {
  private val EPS = BigDecimal("0.00000001")

  fun evaluate(input: LiveSafetyOrderInput): LiveSafetyOrderDecision {
    if (input.pendingOrdersCorrupt) return deny("PENDING_ORDERS_CORRUPT")
    if (input.hasActivePendingOrder) return deny("PENDING_RECONCILE")
    if (input.activeTranches >= input.maxTranches) return deny("MAX_TRANCHES")
    if (input.lastSafetyOrderAtMillis > 0L &&
      input.nowMillis - input.lastSafetyOrderAtMillis < input.cooldownMs
    ) {
      return deny("COOLDOWN")
    }
    val ref = input.lastEntryPrice.takeIf { it.isFinite() && it > 0.0 } ?: return deny("INVALID_REFERENCE")
    if (!input.currentPrice.isFinite() || input.currentPrice <= 0.0) return deny("INVALID_PRICE")
    val drawdownPct = ((ref - input.currentPrice) / ref) * 100.0
    if (drawdownPct < input.requiredDrawdownPct) return deny("DRAWDOWN_NOT_MET")
    if (!input.bearishGateAllows) return deny("BEARISH_GATE_BLOCKED")
    val next = input.nextSoCapital.takeIf { it.isFinite() && it > 0.0 } ?: return deny("NO_NEXT_SO")
    if (!input.freeCash.isFinite() || input.freeCash < next) return deny("INSUFFICIENT_CASH")
    val usedAfter = BigDecimal.valueOf(input.usedCapital.coerceAtLeast(0.0))
      .add(BigDecimal.valueOf(next), MathContext.DECIMAL128)
    val slot = BigDecimal.valueOf(input.perSlotBudget.coerceAtLeast(0.0))
    if (usedAfter > slot.add(EPS, MathContext.DECIMAL128)) return deny("SLOT_BUDGET_EXCEEDED")
    return LiveSafetyOrderDecision(true, "ELIGIBLE")
  }

  private fun deny(reason: String) = LiveSafetyOrderDecision(false, reason)
}
