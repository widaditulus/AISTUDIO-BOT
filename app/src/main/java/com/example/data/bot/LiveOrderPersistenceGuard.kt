package com.example.data.bot

import com.example.data.network.LiveOrderExecutionResult
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus

data class LiveOrderPersistResult(
  val state: BotState,
  val saved: Boolean,
  val recoveryQueued: Boolean,
)

/**
 * Separates "order succeeded" from "state save failed". It retries the save,
 * then keeps the successful order in the durable PendingOrder recovery queue so
 * a restart can reconcile it instead of losing the position.
 */
suspend fun persistLiveOrderState(
  state: BotState,
  pendingOrder: PendingOrder,
  maxAttempts: Int = 2,
  save: suspend (BotState) -> Boolean,
): LiveOrderPersistResult {
  repeat(maxAttempts.coerceAtLeast(1)) {
    if (save(state)) {
      return LiveOrderPersistResult(state = state, saved = true, recoveryQueued = false)
    }
  }
  val queued = PendingOrderReconciler.markPending(
    state = state,
    pending = pendingOrder.copy(
      status = PendingOrderStatus.RECONCILE_FAILED,
      lastMessage = "Order sukses tetapi penyimpanan state gagal; menunggu rekonsiliasi/persist ulang.",
    ),
  )
  // Best effort: if this also fails, the queue still lives in memory until the next save.
  save(queued)
  return LiveOrderPersistResult(state = queued, saved = false, recoveryQueued = true)
}

/** SSOT for the 4 live SELL paths: book once, then persist with a SELL recovery marker. */
suspend fun persistLiveSellOutcome(
  recordedState: BotState,
  exchange: Exchange,
  pair: String,
  positionId: String,
  result: LiveOrderExecutionResult,
  maxAttempts: Int = 2,
  save: suspend (BotState) -> Boolean,
): LiveOrderPersistResult {
  val pending = PendingOrder(
    clientOrderId = result.clientOrderId.ifBlank { "order-${result.orderId}" },
    exchange = exchange,
    pair = pair,
    side = "SELL",
    createdAtMillis = System.currentTimeMillis(),
    sentCoinQty = result.executedCoinQty,
    positionId = positionId,
    // The fill was already applied to BotState; reconciliation must only clear it.
    alreadyBooked = true,
    isMaker = result.isMaker,
    filledCoinQty = result.executedCoinQty,
    filledQuoteAmount = result.quoteTotal,
  )
  return persistLiveOrderState(
    state = recordedState,
    pendingOrder = pending,
    maxAttempts = maxAttempts,
    save = save,
  )
}

/** [K1] Result of durably recording order intent (`SUBMITTING`) BEFORE sending HTTP POST. */
data class OrderIntentPersistResult(
  val allowedToPost: Boolean,
  val state: BotState,
  val pendingOrder: PendingOrder,
  val rejectReason: String? = null,
)

/**
 * [K1] Fail-closed pre-POST persistence: marks `PendingOrder(status = SUBMITTING)` and
 * writes it synchronously via [save]. If the slot is locked OR local persistence fails,
 * returns `allowedToPost = false` so the caller MUST abort without sending the HTTP POST.
 */
suspend fun persistOrderIntentBeforePost(
  state: BotState,
  pendingOrder: PendingOrder,
  save: suspend (BotState) -> Boolean,
): OrderIntentPersistResult {
  val intentPending = pendingOrder.copy(
    status = PendingOrderStatus.SUBMITTING,
    lastMessage = "Niat order disimpan sebelum POST dikirim ke bursa.",
  )
  val marked = PendingOrderReconciler.markPending(state = state, pending = intentPending)
  val lockedIn = marked.pendingOrders.any {
    it.clientOrderId == intentPending.clientOrderId && it.status == PendingOrderStatus.SUBMITTING
  }
  if (!lockedIn) {
    return OrderIntentPersistResult(
      allowedToPost = false,
      state = state,
      pendingOrder = intentPending,
      rejectReason = "Slot order ${intentPending.pair} ${intentPending.side} sedang terkunci oleh order tertunda lain.",
    )
  }
  val persisted = try {
    save(marked)
  } catch (_: Exception) {
    false
  }
  if (!persisted) {
    return OrderIntentPersistResult(
      allowedToPost = false,
      state = state,
      pendingOrder = intentPending,
      rejectReason = "Gagal menyimpan niat order SUBMITTING secara lokal; POST dibatalkan demi keamanan.",
    )
  }
  return OrderIntentPersistResult(
    allowedToPost = true,
    state = marked,
    pendingOrder = intentPending,
  )
}

/**
 * [K1] Clears a `SUBMITTING` marker ONLY when the exchange explicitly rejected the order
 * (never for network drops, timeouts, or ambiguous responses).
 */
fun clearSubmittingOrder(
  state: BotState,
  clientOrderId: String,
): BotState = state.copy(
  pendingOrders = state.pendingOrders.filterNot { it.clientOrderId == clientOrderId },
)
