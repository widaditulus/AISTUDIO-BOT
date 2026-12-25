package com.example

import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.OrderReconcileOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Indodax getOrder / getOrderByClientOrderId nest fields under return.order. */
class IndodaxGetOrderReconcileParserTest {

  private val filledBuyNested = """
    {
      "success": 1,
      "return": {
        "order": {
          "order_id": "59639504",
          "client_order_id": "qp-idx-filled-1",
          "price": "100000000",
          "type": "buy",
          "status": "filled",
          "order_rp": "1000000",
          "remain_rp": "0",
          "spend_rp": "1000000",
          "receive_btc": "0.00997889",
          "fee": "2111"
        }
      }
    }
  """.trimIndent()

  private val cancelledUnfilledNested = """
    {
      "success": 1,
      "return": {
        "order": {
          "order_id": "59639504",
          "price": "100207000",
          "type": "buy",
          "order_rp": "336058",
          "remain_rp": "336058",
          "submit_time": "1578648363",
          "finish_time": "1578649332",
          "status": "cancelled",
          "receive_idr": "336058",
          "client_order_id": "clientx-sj82ks82j"
        }
      }
    }
  """.trimIndent()

  private val openNested = """
    {
      "success": 1,
      "return": {
        "order": {
          "order_id": "59639504",
          "client_order_id": "qp-idx-open-1",
          "price": "100207000",
          "type": "buy",
          "order_rp": "336058",
          "remain_rp": "336058",
          "status": "open"
        }
      }
    }
  """.trimIndent()

  @Test
  fun nestedReturnOrder_filledBuy_mapsStatusAndFillFields() {
    val parsed = LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
      rawJson = filledBuyNested,
      pair = "BTC/IDR",
      isBuy = true,
      submittedAmount = 1_000_000.0,
      submittedOrderPrice = 100_000_000.0,
      refPrice = 100_000_000.0,
      feePct = 0.2111,
      taxPct = 0.0,
      clientOrderId = "qp-idx-filled-1",
    )
    assertEquals("59639504", parsed.orderId)
    assertEquals(0.00997889, parsed.executedCoinQty, 1e-10)
    assertEquals(1_000_000.0, parsed.quoteTotal, 0.1)
    assertEquals(2111.0, parsed.estimatedFee, 0.1)
    assertEquals("qp-idx-filled-1", parsed.clientOrderId)
  }

  @Test
  fun nestedReturnOrder_filledBuy_reconcileAdoptsFill() {
    val result = LiveSpotTradingClient.interpretIndodaxOrderLookup(
      rawJson = filledBuyNested,
      pair = "BTC/IDR",
      isBuy = true,
      quoteOrCoinQty = 1_000_000.0,
      referencePrice = 100_000_000.0,
      feePct = 0.2111,
      taxPct = 0.0,
      clientOrderId = "qp-idx-filled-1",
    )
    assertEquals(OrderReconcileOutcome.FILLED, result.outcome)
    assertEquals("59639504", result.execution!!.orderId)
    assertEquals(0.00997889, result.execution!!.executedCoinQty, 1e-10)
  }

  @Test
  fun nestedReturnOrder_cancelledWithoutFill_isNotFound() {
    val result = LiveSpotTradingClient.interpretIndodaxOrderLookup(
      rawJson = cancelledUnfilledNested,
      pair = "BTC/IDR",
      isBuy = true,
      quoteOrCoinQty = 336_058.0,
      referencePrice = 100_207_000.0,
      feePct = 0.2111,
      taxPct = 0.0,
      clientOrderId = "clientx-sj82ks82j",
    )
    assertEquals(OrderReconcileOutcome.NOT_FOUND, result.outcome)
  }

  @Test
  fun nestedReturnOrder_open_staysUncertain() {
    val result = LiveSpotTradingClient.interpretIndodaxOrderLookup(
      rawJson = openNested,
      pair = "BTC/IDR",
      isBuy = true,
      quoteOrCoinQty = 336_058.0,
      referencePrice = 100_207_000.0,
      feePct = 0.2111,
      taxPct = 0.0,
      clientOrderId = "qp-idx-open-1",
    )
    assertEquals(OrderReconcileOutcome.UNCERTAIN, result.outcome)
    assertTrue(result.message.contains("OPEN") || result.message.contains("open"))
  }

  @Test
  fun flatTradeReturn_stillParsesWithoutNestedOrder() {
    val parsed = LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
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
    assertEquals("123", parsed.orderId)
    assertEquals(0.5, parsed.executedCoinQty, 0.0)
    assertEquals(500_000.0, parsed.quoteTotal, 0.0)
  }
}
