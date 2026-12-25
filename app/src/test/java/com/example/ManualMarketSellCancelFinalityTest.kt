package com.example

import com.example.data.bot.MarketSellGate
import com.example.data.network.SpotOrderCancelResult
import com.example.data.network.SpotOrderCancelStatus
import com.example.model.Exchange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S9a: MARKET SELL only after every active LIMIT SELL is proven final. */
class ManualMarketSellCancelFinalityTest {

  private fun canceled(id: String, execCoin: Double = 0.0) = SpotOrderCancelResult(
    exchange = Exchange.INDODAX,
    clientOrderId = id,
    orderId = "oid-$id",
    status = SpotOrderCancelStatus.CANCELED,
    executedCoinQty = execCoin,
  )

  private fun uncertain(id: String) = SpotOrderCancelResult(
    exchange = Exchange.INDODAX,
    clientOrderId = id,
    orderId = "oid-$id",
    status = SpotOrderCancelStatus.UNCERTAIN,
  )

  @Test
  fun noOpenSellOrdersAllowsMarketSell() {
    assertTrue(MarketSellGate.decide(emptyList()).canSell)
  }

  @Test
  fun allCancelsFinalAllowsMarketSell() {
    val gate = MarketSellGate.decide(listOf("a" to canceled("a"), "b" to canceled("b")))
    assertTrue(gate.canSell)
    assertEquals(listOf("a", "b"), gate.canceledClientOrderIds)
  }

  @Test
  fun uncertainCancelAbortsMarketSell() {
    val gate = MarketSellGate.decide(listOf("a" to canceled("a"), "b" to uncertain("b")))
    assertFalse(gate.canSell)
    assertEquals(listOf("b"), gate.retainedClientOrderIds)
  }

  @Test
  fun partialFillDuringCancelAbortsForReconciliation() {
    val gate = MarketSellGate.decide(listOf("a" to canceled("a", execCoin = 0.4)))
    assertFalse(gate.canSell)
    assertEquals(0.4, gate.executedCoinQty, 0.0)
  }
}
