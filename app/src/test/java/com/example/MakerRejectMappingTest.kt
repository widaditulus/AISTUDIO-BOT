package com.example

import com.example.data.bot.LiveMakerOrderExecutor
import com.example.data.bot.MakerLimitExecution
import com.example.data.bot.MakerLimitRequest
import com.example.data.bot.MakerOrderSide
import com.example.data.network.LimitOrderPlacementOutcome
import com.example.data.network.LimitOrderPlacementResult
import com.example.model.BotState
import com.example.model.Exchange
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S9a: only ACCEPTED is Submitted; reject/ambiguous never look like a resting order. */
class MakerRejectMappingTest {

  private fun fundedState() = BotState(
    wallets = com.example.model.VirtualWallets(idrAvailable = 1_000_000.0, usdtAvailable = 1_000_000.0),
  )


  private val executor = LiveMakerOrderExecutor()

  private fun request() = MakerLimitRequest(
    exchange = Exchange.BINANCE,
    pair = "BTC/USDT",
    side = MakerOrderSide.BUY,
    coinQty = 0.5,
    limitPrice = 100.0,
    bestBid = 100.0,
    bestAsk = 100.2,
    tickSize = 0.1,
    minProfitableExit = 0.0,
    passesNetFloor = true,
    clientOrderId = "cid-1",
  )

  private fun run(outcome: LimitOrderPlacementOutcome): MakerLimitExecution = runBlocking {
    executor.execute(
      state = fundedState(),
      request = request(),
      persist = { true },
      place = { _, _ -> LimitOrderPlacementResult(outcome, "cid-1") },
      gateEnabled = true,
    )
  }

  @Test
  fun acceptedIsSubmitted() {
    assertTrue(run(LimitOrderPlacementOutcome.ACCEPTED) is MakerLimitExecution.Submitted)
  }

  @Test
  fun rejectedIsBlockedNotSubmitted() {
    val result = run(LimitOrderPlacementOutcome.REJECTED)
    assertTrue(result is MakerLimitExecution.Blocked)
    assertEquals("exchange-rejected", (result as MakerLimitExecution.Blocked).reason)
  }

  @Test
  fun ambiguousIsBlockedNotSubmitted() {
    val result = run(LimitOrderPlacementOutcome.AMBIGUOUS)
    assertTrue(result is MakerLimitExecution.Blocked)
    assertEquals("exchange-ambiguous", (result as MakerLimitExecution.Blocked).reason)
  }
}

