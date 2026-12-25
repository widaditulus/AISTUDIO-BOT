package com.example.data.network

import java.util.Locale

/** Normalized exchange order state for reconciliation messaging. */
enum class ExchangeOrderStateKind { OPEN, PARTIAL, FILLED, CANCELED, UNKNOWN }

internal fun classifyExchangeOrderState(raw: String?): ExchangeOrderStateKind =
  when (raw?.trim()?.lowercase(Locale.US)) {
    "filled", "full-filled" -> ExchangeOrderStateKind.FILLED
    "partial-filled", "partial_filled", "partial" -> ExchangeOrderStateKind.PARTIAL
    "canceled", "cancelled", "partial-canceled" -> ExchangeOrderStateKind.CANCELED
    "open", "new", "submitted", "created", "pre-submitted", "working" -> ExchangeOrderStateKind.OPEN
    else -> ExchangeOrderStateKind.UNKNOWN
  }

enum class ReconcileDecisionOutcome { ADOPT_FILL, NOT_FOUND, UNCERTAIN }

data class ExchangeReconcileDecision(
  val outcome: ReconcileDecisionOutcome,
  val message: String,
)

/**
 * Never guesses: only a provable fill is adopted, only a final cancel with no fill is NOT_FOUND.
 */
internal fun decideReconcile(
  kind: ExchangeOrderStateKind,
  hasFillFields: Boolean,
): ExchangeReconcileDecision = when {
  kind == ExchangeOrderStateKind.FILLED && hasFillFields ->
    ExchangeReconcileDecision(ReconcileDecisionOutcome.ADOPT_FILL, "Order FILLED dengan data fill.")
  kind == ExchangeOrderStateKind.FILLED ->
    ExchangeReconcileDecision(ReconcileDecisionOutcome.UNCERTAIN, "FILLED tetapi field fill tidak lengkap.")
  kind == ExchangeOrderStateKind.CANCELED && hasFillFields ->
    ExchangeReconcileDecision(ReconcileDecisionOutcome.ADOPT_FILL, "Order CANCELED dengan fill parsial.")
  kind == ExchangeOrderStateKind.CANCELED ->
    ExchangeReconcileDecision(ReconcileDecisionOutcome.NOT_FOUND, "Order CANCELED tanpa fill.")
  kind == ExchangeOrderStateKind.OPEN ->
    ExchangeReconcileDecision(ReconcileDecisionOutcome.UNCERTAIN, "Order masih OPEN.")
  kind == ExchangeOrderStateKind.PARTIAL ->
    ExchangeReconcileDecision(ReconcileDecisionOutcome.UNCERTAIN, "Order PARTIAL; verifikasi manual.")
  else ->
    ExchangeReconcileDecision(ReconcileDecisionOutcome.UNCERTAIN, "Status order tidak dikenali.")
}
