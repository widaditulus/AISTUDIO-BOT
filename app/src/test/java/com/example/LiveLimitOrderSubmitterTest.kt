package com.example

import com.example.data.bot.LiveLimitOrderSubmitter
import com.example.data.network.LimitOrderPlacementOutcome
import com.example.data.network.LimitOrderPlacementResult
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S8d: the PendingOrder is durably tracked before any limit request is sent. */
class LiveLimitOrderSubmitterTest {

  private fun pending(id: String = "cid-new") = PendingOrder(
    clientOrderId = id,
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    side = "BUY",
    createdAtMillis = 1L,
    sentQuoteAmount = 100.0,
  )

  @Test
  fun persistsPendingBeforePlacingAndReusesTheSameClientOrderId() = runBlocking {
    var persistedFirst = false
    var placedId = ""
    val outcome = LiveLimitOrderSubmitter.submit(
      state = BotState(),
      pending = pending(),
      persist = { candidate ->
        persistedFirst = candidate.pendingOrders.any { it.clientOrderId == "cid-new" && it.isActive }
        true
      },
      place = { tracked ->
        assertTrue("PendingOrder harus tersimpan sebelum request", persistedFirst)
        placedId = tracked.clientOrderId
        LimitOrderPlacementResult(LimitOrderPlacementOutcome.ACCEPTED, tracked.clientOrderId)
      },
    )
    assertEquals("cid-new", placedId)
    assertTrue(outcome.state.pendingOrders.any { it.clientOrderId == "cid-new" })
    assertFalse(outcome.blockedByPendingLock)
  }

  @Test
  fun persistFailureNeverSendsTheOrder() = runBlocking {
    var placed = false
    val outcome = LiveLimitOrderSubmitter.submit(
      state = BotState(),
      pending = pending(),
      persist = { false },
      place = {
        placed = true
        LimitOrderPlacementResult(LimitOrderPlacementOutcome.ACCEPTED, it.clientOrderId)
      },
    )
    assertFalse(placed)
    assertTrue(outcome.persistFailed)
    assertNull(outcome.placement)
  }

  @Test
  fun activePendingForSamePairAndSideBlocksASecondRequest() = runBlocking {
    val first = LiveLimitOrderSubmitter.submit(
      state = BotState(),
      pending = pending("cid-1"),
      persist = { true },
      place = { LimitOrderPlacementResult(LimitOrderPlacementOutcome.ACCEPTED, it.clientOrderId) },
    ).state
    var secondPlaced = false
    val second = LiveLimitOrderSubmitter.submit(
      state = first,
      pending = pending("cid-2"),
      persist = { true },
      place = {
        secondPlaced = true
        LimitOrderPlacementResult(LimitOrderPlacementOutcome.ACCEPTED, it.clientOrderId)
      },
    )
    assertFalse(secondPlaced)
    assertTrue(second.blockedByPendingLock)
    assertEquals(1, second.state.pendingOrders.size)
  }

  @Test
  fun postOnlyRejectMarksPendingTerminalWithoutMarketFallback() = runBlocking {
    val outcome = LiveLimitOrderSubmitter.submit(
      state = BotState(),
      pending = pending(),
      persist = { true },
      place = {
        LimitOrderPlacementResult(
          outcome = LimitOrderPlacementOutcome.POST_ONLY_REJECTED,
          clientOrderId = it.clientOrderId,
          message = "would immediately match",
        )
      },
    )
    val tracked = outcome.state.pendingOrders.single()
    assertFalse(tracked.isActive)
    assertEquals(LimitOrderPlacementOutcome.POST_ONLY_REJECTED, outcome.placement?.outcome)
  }
}
