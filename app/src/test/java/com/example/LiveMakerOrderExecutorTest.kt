package com.example

import com.example.data.bot.LiveMakerOrderExecutor
import com.example.data.bot.MakerExecutionAction
import com.example.data.bot.MakerLimitExecution
import com.example.data.bot.MakerLimitRequest
import com.example.data.bot.MakerOrderSide
import com.example.data.network.LimitOrderPlacementOutcome
import com.example.data.network.LimitOrderPlacementResult
import com.example.model.BotState
import com.example.model.Exchange
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S8e: gate/exchange/floor rules before a live limit order is ever submitted. */
class LiveMakerOrderExecutorTest {

  private fun fundedState() = BotState(
    wallets = com.example.model.VirtualWallets(idrAvailable = 1_000_000.0, usdtAvailable = 1_000_000.0),
  )


  private val executor = LiveMakerOrderExecutor()

  private fun request(
    exchange: Exchange = Exchange.BINANCE,
    side: MakerOrderSide = MakerOrderSide.BUY,
    limitPrice: Double = 100.0,
    bestBid: Double = 100.0,
    bestAsk: Double = 100.2,
    tickSize: Double = 0.1,
    minProfitableExit: Double = 100.5,
    passesNetFloor: Boolean = true,
    clientOrderId: String = "cid-lim-1",
    nextClientOrderId: String = "cid-lim-2",
    isEmergency: Boolean = false,
  ) = MakerLimitRequest(
    exchange = exchange,
    pair = if (exchange == Exchange.INDODAX) "BTC/IDR" else "BTC/USDT",
    side = side,
    coinQty = 0.5,
    limitPrice = limitPrice,
    bestBid = bestBid,
    bestAsk = bestAsk,
    tickSize = tickSize,
    minProfitableExit = minProfitableExit,
    passesNetFloor = passesNetFloor,
    clientOrderId = clientOrderId,
    nextClientOrderId = nextClientOrderId,
    isEmergency = isEmergency,
  )

  private fun accepted(id: String = "cid-lim-1") =
    LimitOrderPlacementResult(LimitOrderPlacementOutcome.ACCEPTED, id)

  @Test
  fun flagOffKeepsMarketAndNeverSubmits() = runBlocking {
    var placed = false
    val res = executor.execute(
      state = fundedState(),
      request = request(),
      persist = { true },
      place = { _, _ ->
        placed = true
        accepted()
      },
      gateEnabled = false,
    )
    assertEquals(MakerLimitExecution.UseMarket, res)
    assertFalse(placed)
  }

  @Test
  fun emergencyAlwaysStaysMarketEvenWhenEnabled() = runBlocking {
    var placed = false
    val res = executor.execute(
      state = fundedState(),
      request = request(isEmergency = true),
      persist = { true },
      place = { _, _ ->
        placed = true
        accepted()
      },
      gateEnabled = true,
    )
    assertEquals(MakerLimitExecution.UseMarket, res)
    assertFalse(placed)
  }

  @Test
  fun binanceBuyUsesMakerPricePostOnlyAndPersistsFirst() = runBlocking {
    var persistedFirst = false
    var seenPostOnly: Boolean? = null
    val res = executor.execute(
      state = fundedState(),
      request = request(bestBid = 100.0, bestAsk = 100.4),
      persist = { candidate ->
        persistedFirst = candidate.pendingOrders.any { it.clientOrderId == "cid-lim-1" && it.isActive }
        true
      },
      place = { pending, postOnly ->
        assertTrue("PendingOrder harus tersimpan sebelum request", persistedFirst)
        assertEquals("cid-lim-1", pending.clientOrderId)
        seenPostOnly = postOnly
        accepted(pending.clientOrderId)
      },
      gateEnabled = true,
    )
    assertTrue(res is MakerLimitExecution.Submitted)
    assertEquals(true, seenPostOnly)
    // spread 0.4 = 4 tick -> bestBid + 1 tick
    assertEquals(100.1, (res as MakerLimitExecution.Submitted).limitPrice, 0.0)
  }

  @Test
  fun buyIsBlockedWhenNetFloorFails() = runBlocking {
    var placed = false
    val res = executor.execute(
      state = fundedState(),
      request = request(passesNetFloor = false),
      persist = { true },
      place = { _, _ ->
        placed = true
        accepted()
      },
      gateEnabled = true,
    )
    assertTrue(res is MakerLimitExecution.Blocked)
    assertFalse(placed)
  }

  @Test
  fun sellUsesAtLeastMinExitAndPostOnly() = runBlocking {
    var seenPostOnly: Boolean? = null
    val res = executor.execute(
      state = fundedState(),
      request = request(
        side = MakerOrderSide.SELL,
        limitPrice = 100.0,
        bestBid = 105.0,
        bestAsk = 106.0,
        tickSize = 1.0,
        minProfitableExit = 104.0,
      ),
      persist = { true },
      place = { _, postOnly ->
        seenPostOnly = postOnly
        accepted()
      },
      gateEnabled = true,
    )
    assertTrue(res is MakerLimitExecution.Submitted)
    assertTrue((res as MakerLimitExecution.Submitted).limitPrice >= 104.0)
    assertEquals(true, seenPostOnly)
  }

  @Test
  fun sellIsBlockedWhenMinExitIsInvalid() = runBlocking {
    var placed = false
    val res = executor.execute(
      state = fundedState(),
      request = request(
        side = MakerOrderSide.SELL,
        minProfitableExit = Double.NaN,
      ),
      persist = { true },
      place = { _, _ ->
        placed = true
        accepted()
      },
      gateEnabled = true,
    )
    assertTrue(res is MakerLimitExecution.Blocked)
    assertFalse(placed)
  }

  @Test
  fun postOnlyRejectIsForwardedToCoordinatorWithoutMarketFallback() = runBlocking {
    var calls = 0
    val res = executor.execute(
      state = fundedState(),
      request = request(bestBid = 100.3, bestAsk = 100.4),
      persist = { true },
      place = { pending, _ ->
        calls += 1
        LimitOrderPlacementResult(
          outcome = LimitOrderPlacementOutcome.POST_ONLY_REJECTED,
          clientOrderId = pending.clientOrderId,
          message = "Order would immediately match",
        )
      },
      gateEnabled = true,
    )
    assertEquals(1, calls)
    assertTrue(res is MakerLimitExecution.Blocked)
    val action = (res as MakerLimitExecution.Blocked).nextAction
    assertTrue(action is MakerExecutionAction.CancelThenRePeg)
    assertEquals("cid-lim-2", (action as MakerExecutionAction.CancelThenRePeg).newClientOrderId)
  }

  @Test
  fun indodaxAndHtxIgnorePostOnlyWhenGateEnabled() = runBlocking {
    val seen = mutableMapOf<Exchange, Boolean>()
    for (exchange in listOf(Exchange.INDODAX, Exchange.HTX)) {
      val res = executor.execute(
        state = fundedState(),
        request = request(exchange = exchange),
        persist = { true },
        place = { _, postOnly ->
          seen[exchange] = postOnly
          accepted()
        },
        gateEnabled = true,
      )
      assertTrue("$exchange harus memakai limit biasa", res is MakerLimitExecution.Submitted)
    }
    assertEquals(mapOf(Exchange.INDODAX to false, Exchange.HTX to false), seen)
  }
}

