package com.example

import com.example.data.bot.IndodaxMarketOrderGuard
import com.example.data.network.AmbiguousOrderException
import com.example.data.network.LiveSpotTradingClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-5: Indodax MARKET guard + response classification. */
class IndodaxMarketOrderTest {

  @Test
  fun marketBuyGuard_rejectsStaleReferencePrice() {
    val res = IndodaxMarketOrderGuard.evaluate(
      isBuy = true,
      referencePrice = 1_000_000.0,
      referencePriceTimestampMs = 1_000L,
      nowMillis = 1_000L + 5 * 60_000L,
      maxPriceAgeMs = 2 * 60_000L,
      bestBidPrice = 999_000.0,
      bestAskPrice = 1_001_000.0,
    )
    assertFalse(res.allowed)
    assertTrue(res.reason.contains("basi"))
  }

  @Test
  fun marketBuyGuard_rejectsWideSpreadSlippage() {
    val res = IndodaxMarketOrderGuard.evaluate(
      isBuy = true,
      referencePrice = 100.0,
      referencePriceTimestampMs = 1_000L,
      nowMillis = 2_000L,
      bestBidPrice = 99.0,
      bestAskPrice = 101.0,
      maxSlippagePct = 0.75,
    )
    assertFalse(res.allowed)
    assertTrue(res.reason.contains("Slippage"))
  }

  @Test
  fun marketBuyGuard_acceptsFreshTightSpread_forIdrAndUsdt() {
    listOf("IDR", "USDT").forEach { _ ->
      val res = IndodaxMarketOrderGuard.evaluate(
        isBuy = true,
        referencePrice = 100.0,
        referencePriceTimestampMs = 1_000L,
        nowMillis = 2_000L,
        bestBidPrice = 99.9,
        bestAskPrice = 100.5,
        maxSlippagePct = 0.75,
      )
      assertTrue(res.allowed)
      assertEquals(100.5, res.expectedPrice, 0.0)
      assertEquals(0.5, res.slippagePct, 1e-9)
    }
  }

  @Test
  fun indodaxParser_fullFill_hasNoRemainder() {
    val res = LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
      rawJson = """{"success":1,"return":{"order_id":"123","receive_btc":"0.5","spend_rp":"500000","remain_rp":"0"}}""",
      pair = "BTC/IDR",
      isBuy = true,
      submittedAmount = 500_000.0,
      submittedOrderPrice = 1_000_000.0,
      refPrice = 1_000_000.0,
      feePct = 0.2111,
      taxPct = 0.0,
      clientOrderId = "qp-full-1",
    )
    assertEquals(0.0, res.remainingOpenQty, 0.0)
    assertFalse(res.isPartialFill)
    assertEquals("qp-full-1", res.clientOrderId)
  }

  @Test
  fun indodaxParser_partialFill_keepsRemainderInOrderbook() {
    val res = LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
      rawJson = """{"success":1,"return":{"order_id":"124","receive_btc":"0.25","spend_rp":"250000","remain_rp":"250000"}}""",
      pair = "BTC/IDR",
      isBuy = true,
      submittedAmount = 500_000.0,
      submittedOrderPrice = 1_000_000.0,
      refPrice = 1_000_000.0,
      feePct = 0.2111,
      taxPct = 0.0,
      clientOrderId = "qp-partial-1",
    )
    assertEquals(250_000.0, res.remainingOpenQty, 1e-9)
    assertTrue(res.isPartialFill)
  }

  @Test
  fun indodaxParser_zeroFill_queue_throwsAmbiguous() {
    val err = assertThrows(AmbiguousOrderException::class.java) {
      LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
        rawJson = """{"success":1,"return":{"order_id":"125","remain_rp":"500000"}}""",
        pair = "BTC/IDR",
        isBuy = true,
        submittedAmount = 500_000.0,
        submittedOrderPrice = 1_000_000.0,
        refPrice = 1_000_000.0,
        feePct = 0.2111,
        taxPct = 0.0,
        clientOrderId = "qp-queued-1",
      )
    }
    assertEquals("qp-queued-1", err.clientOrderId)
  }
}
