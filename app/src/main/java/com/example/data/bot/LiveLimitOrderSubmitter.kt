package com.example.data.bot

import com.example.data.network.LimitOrderPlacementResult
import com.example.model.BotState
import com.example.model.PendingOrder

data class LimitOrderSubmitOutcome(
  val state: BotState,
  val placement: LimitOrderPlacementResult?,
  val blockedByPendingLock: Boolean = false,
  val persistFailed: Boolean = false,
)

/**
 * Durable hand-off for limit orders: the PendingOrder is locked and persisted with the same
 * clientOrderId BEFORE the exchange request, so a crash can never lose a live order.
 */
object LiveLimitOrderSubmitter {
  suspend fun submit(
    state: BotState,
    pending: PendingOrder,
    persist: suspend (BotState) -> Boolean,
    place: suspend (PendingOrder) -> LimitOrderPlacementResult,
  ): LimitOrderSubmitOutcome {
    val locked = PendingOrderReconciler.markPending(state, pending)
    val tracked = locked.pendingOrders.firstOrNull {
      it.clientOrderId == pending.clientOrderId && it.isActive
    } ?: return LimitOrderSubmitOutcome(state = state, placement = null, blockedByPendingLock = true)
    if (!persist(locked)) {
      return LimitOrderSubmitOutcome(state = state, placement = null, persistFailed = true)
    }
    val placement = place(tracked)
    val nextState = if (placement.postOnlyRejected) {
      // Definitive reject: the order never rested, so there is nothing to cancel. It is
      // terminal, and the caller must re-plan via MakerExecutionCoordinator with a fresh quote.
      PendingOrderReconciler.applyCancelConfirmed(
        state = locked,
        clientOrderId = tracked.clientOrderId,
        executedCoinQty = placement.executedCoinQty,
        executedQuoteAmount = placement.executedQuoteAmount,
        isMaker = placement.isMaker,
        message = "Post-only ditolak bursa; tidak ada order aktif.",
      )
    } else {
      locked
    }
    return LimitOrderSubmitOutcome(state = nextState, placement = placement)
  }
}
