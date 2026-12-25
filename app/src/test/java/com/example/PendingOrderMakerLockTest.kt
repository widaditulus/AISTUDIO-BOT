package com.example

import com.example.data.bot.PendingOrderReconciler
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S8c: one ACTIVE PendingOrder per exchange + pair + side until cancel is confirmed. */
class PendingOrderMakerLockTest {

  private fun pending(
    clientOrderId: String,
    exchange: Exchange = Exchange.INDODAX,
    pair: String = "BTC/IDR",
    side: String = "BUY",
  ) = PendingOrder(
    clientOrderId = clientOrderId,
    exchange = exchange,
    pair = pair,
    side = side,
    createdAtMillis = 1L,
  )

  @Test
  fun secondActiveSellOrderForSameExchangePairSideIsRejected() {
    // WP-S9a: BUY may hold up to 3 manual levels; the strict single lock now applies to SELL.
    val first = PendingOrderReconciler.markPending(BotState(), pending("cid-1", side = "SELL"))
    val second = PendingOrderReconciler.markPending(first, pending("cid-2", side = "SELL"))

    assertEquals(1, second.pendingOrders.size)
    assertEquals("cid-1", second.pendingOrders.single().clientOrderId)
    // Fail-visible: the conflict is logged, never silently dropped.
    assertTrue(
      second.executionLogs.any {
        it.status == com.example.model.LogStatus.WARNING && it.action == "PENDING_ORDER_LOCK"
      },
    )
  }

  @Test
  fun cancelResultsKeepUncertainPendingAndClearConfirmed() {
    val base = PendingOrderReconciler.markPending(
      PendingOrderReconciler.markPending(BotState(), pending("cid-1")),
      pending("cid-2", pair = "ETH/IDR"),
    )
    val canceled = com.example.data.network.SpotOrderCancelResult(
      exchange = Exchange.INDODAX,
      clientOrderId = "cid-1",
      orderId = "1",
      status = com.example.data.network.SpotOrderCancelStatus.CANCELED,
      executedCoinQty = 0.5,
      executedQuoteAmount = 50.0,
    )
    val uncertain = com.example.data.network.SpotOrderCancelResult(
      exchange = Exchange.INDODAX,
      clientOrderId = "cid-2",
      orderId = "2",
      status = com.example.data.network.SpotOrderCancelStatus.UNCERTAIN,
      remainingOpenQty = 10.0,
    )

    val applied = PendingOrderReconciler.applyCancelResults(
      base,
      listOf("cid-1" to canceled, "cid-2" to uncertain),
    )

    assertEquals(1, applied.canceledCount)
    assertEquals(1, applied.retainedCount)
    assertEquals(1, applied.state.pendingOrders.count { it.isActive })
    assertEquals("cid-2", applied.state.pendingOrders.single { it.isActive }.clientOrderId)
    assertTrue(applied.state.pendingOrders.single { it.isActive }.isActive)
  }

  @Test
  fun differentSideOrPairIsIndependent() {
    val first = PendingOrderReconciler.markPending(BotState(), pending("cid-1", side = "SELL"))
    val otherPair = PendingOrderReconciler.markPending(first, pending("cid-2", pair = "ETH/IDR"))
    assertEquals(2, otherPair.pendingOrders.size)
  }

  @Test
  fun cancelConfirmedRecordsFillAndUnlocksThePair() {
    val base = PendingOrderReconciler.markPending(BotState(), pending("cid-1"))
    val confirmed = PendingOrderReconciler.applyCancelConfirmed(
      state = base,
      clientOrderId = "cid-1",
      executedCoinQty = 0.5,
      executedQuoteAmount = 50.0,
      isMaker = true,
    )
    val old = confirmed.pendingOrders.single()
    assertEquals(PendingOrderStatus.RECONCILED_NOT_FOUND, old.status)
    assertFalse(old.isActive)
    assertEquals(0.5, old.filledCoinQty, 0.0)
    assertEquals(50.0, old.filledQuoteAmount, 0.0)
    assertTrue(old.isMaker)

    val rePegged = PendingOrderReconciler.markPending(confirmed, pending("cid-2"))
    assertEquals(1, rePegged.pendingOrders.size)
    assertEquals("cid-2", rePegged.pendingOrders.single().clientOrderId)
  }

  @Test
  fun applyRePegIsAtomicCancelThenMark() {
    val base = PendingOrderReconciler.markPending(
      BotState(executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY),
      pending("cid-1"),
    )
    val rePegged = PendingOrderReconciler.applyRePeg(
      state = base,
      oldClientOrderId = "cid-1",
      executedCoinQty = 0.25,
      executedQuoteAmount = 25.0,
      isMaker = true,
      newPending = pending("cid-2"),
    )
    assertEquals(1, rePegged.pendingOrders.size)
    assertEquals("cid-2", rePegged.pendingOrders.single().clientOrderId)
  }
}
