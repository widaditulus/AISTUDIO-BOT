package com.example

import com.example.data.network.AmbiguousOrderException
import com.example.data.network.DefinitiveNoFillException
import com.example.data.network.InvalidOrderExecutionException
import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.isAmbiguousOrderOutcome
import com.example.data.network.parseAcceptedOrderOrAmbiguous
import com.example.model.Exchange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

/** WP-A1: after the exchange accepts the POST, parse failure is ambiguous. */
class AcceptedOrderParseClassificationTest {

  @Test
  fun acceptedParseFailure_becomesAmbiguous() {
    assertThrows(AmbiguousOrderException::class.java) {
      parseAcceptedOrderOrAmbiguous(Exchange.BINANCE, "BTC/USDT", "cid-1") {
        throw InvalidOrderExecutionException("bad payload")
      }
    }
  }

  @Test
  fun expiredZeroFill_isDefinitiveNoFill_notAmbiguous() {
    assertThrows(DefinitiveNoFillException::class.java) {
      parseAcceptedOrderOrAmbiguous(Exchange.BINANCE, "BTC/USDT", "cid-2") {
        LiveSpotTradingClient.parseBinanceOrderExecutionResult(
          rawJson = """{"orderId":1,"status":"EXPIRED","executedQty":"0.00000000","cummulativeQuoteQty":"0.00000000","fills":[]}""",
          pair = "BTC/USDT",
          isBuy = true,
          quoteOrCoinQty = 100.0,
          refPrice = 100.0,
          feePct = 0.1,
          taxPct = 0.0,
          clientOrderId = "cid-2",
        )
      }
    }
  }

  @Test
  fun newZeroFill_isAmbiguous() {
    assertThrows(AmbiguousOrderException::class.java) {
      parseAcceptedOrderOrAmbiguous(Exchange.BINANCE, "BTC/USDT", "cid-3") {
        LiveSpotTradingClient.parseBinanceOrderExecutionResult(
          rawJson = """{"orderId":2,"status":"NEW","executedQty":"0.00000000","cummulativeQuoteQty":"0.00000000","fills":[]}""",
          pair = "BTC/USDT",
          isBuy = true,
          quoteOrCoinQty = 100.0,
          refPrice = 100.0,
          feePct = 0.1,
          taxPct = 0.0,
          clientOrderId = "cid-3",
        )
      }
    }
  }

  @Test
  fun malformedJson_after200_isAmbiguous() {
    assertThrows(AmbiguousOrderException::class.java) {
      parseAcceptedOrderOrAmbiguous(Exchange.BINANCE, "BTC/USDT", "cid-4") {
        LiveSpotTradingClient.parseBinanceOrderExecutionResult(
          rawJson = "{bad-json",
          pair = "BTC/USDT",
          isBuy = true,
          quoteOrCoinQty = 100.0,
          refPrice = 100.0,
          feePct = 0.1,
          taxPct = 0.0,
          clientOrderId = "cid-4",
        )
      }
    }
  }

  @Test
  fun indodaxSuccessInvalidPayload_isAmbiguous() {
    assertThrows(AmbiguousOrderException::class.java) {
      parseAcceptedOrderOrAmbiguous(Exchange.INDODAX, "BTC/IDR", "cid-5") {
        LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
          rawJson = """{"success":1,"return":{}}""",
          pair = "BTC/IDR",
          isBuy = true,
          submittedAmount = 1_000_000.0,
          submittedOrderPrice = 1_000_000_000.0,
          refPrice = 1_000_000_000.0,
          feePct = 0.2111,
          taxPct = 0.0,
          clientOrderId = "cid-5",
        )
      }
    }
  }

  @Test
  fun htxStatusOkMissingDetail_isAmbiguous() {
    assertThrows(AmbiguousOrderException::class.java) {
      parseAcceptedOrderOrAmbiguous(Exchange.HTX, "BTC/USDT", "cid-6") {
        LiveSpotTradingClient.parseHtxOrderExecutionResult(
          orderDetailJson = null,
          pair = "BTC/USDT",
          isBuy = true,
          orderId = "htx-1",
          submittedAmount = 100.0,
          refPrice = 100.0,
          feePct = 0.1,
          taxPct = 0.0,
        )
      }
    }
  }

  @Test
  fun explicit4xx_isNotAmbiguous() {
    assertFalse(isAmbiguousOrderOutcome(400, isNetworkFailure = false))
    assertFalse(isAmbiguousOrderOutcome(401, isNetworkFailure = false))
    assertFalse(isAmbiguousOrderOutcome(422, isNetworkFailure = false))
  }

  @Test
  fun successfulParse_passesThrough() {
    val value = parseAcceptedOrderOrAmbiguous(Exchange.BINANCE, "BTC/USDT", "cid-7") { 42 }
    assertEquals(42, value)
  }
}
