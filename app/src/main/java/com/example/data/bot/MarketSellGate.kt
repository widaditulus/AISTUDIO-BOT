package com.example.data.bot

import com.example.data.network.SpotOrderCancelResult

data class MarketSellGateDecision(
  val canSell: Boolean,
  val reason: String,
  val canceledClientOrderIds: List<String>,
  val retainedClientOrderIds: List<String>,
  val executedCoinQty: Double,
)

/**
 * MARKET SELL may only proceed when every active LIMIT SELL was proven final
 * (`CANCELED`) with zero executed qty; a partial fill needs reconciliation first.
 */
object MarketSellGate {
  sealed interface EmergencySellDecision {
    data object Proceed : EmergencySellDecision
    data class ConfirmManually(val reason: String) : EmergencySellDecision
  }

  /** Emergency exit stays MARKET, but only after cancel finality (or explicit confirm). */
  fun decideEmergency(cancelResults: List<Pair<String, SpotOrderCancelResult?>>): EmergencySellDecision {
    val gate = decide(cancelResults)
    return if (gate.canSell) EmergencySellDecision.Proceed else EmergencySellDecision.ConfirmManually(gate.reason)
  }

  fun decide(cancelResults: List<Pair<String, SpotOrderCancelResult?>>): MarketSellGateDecision {
    val canceled = cancelResults.filter { it.second?.isCanceled == true }.map { it.first }
    val retained = cancelResults.filter { it.second?.isCanceled != true }.map { it.first }
    val executed = cancelResults.sumOf {
      it.second?.executedCoinQty?.takeIf { q -> q.isFinite() && q > 0.0 } ?: 0.0
    }
    return when {
      retained.isNotEmpty() -> MarketSellGateDecision(
        canSell = false,
        reason = "Cancel belum final untuk ${retained.joinToString()}.",
        canceledClientOrderIds = canceled,
        retainedClientOrderIds = retained,
        executedCoinQty = executed,
      )
      executed > 0.0 -> MarketSellGateDecision(
        canSell = false,
        reason = "Partial fill terdeteksi saat cancel ($executed); rekonsiliasi posisi dulu.",
        canceledClientOrderIds = canceled,
        retainedClientOrderIds = emptyList(),
        executedCoinQty = executed,
      )
      else -> MarketSellGateDecision(
        canSell = true,
        reason = "Semua LIMIT SELL aktif sudah final.",
        canceledClientOrderIds = canceled,
        retainedClientOrderIds = emptyList(),
        executedCoinQty = 0.0,
      )
    }
  }
}
