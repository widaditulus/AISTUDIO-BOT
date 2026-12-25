package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.network.InvalidOrderExecutionException
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.LiveSpotTradingClient
import com.example.model.AppSettings
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.ScalpingStrategy
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-3: parsers must never turn unreadable/partial order JSON into a full fill. */
class StrictOrderParsingTest {

  @Test
  fun binanceParser_malformedJson_throws() {
    assertThrows(InvalidOrderExecutionException::class.java) {
      LiveSpotTradingClient.parseBinanceOrderExecutionResult(
        rawJson = "{not-json",
        pair = "BTC/USDT",
        isBuy = true,
        quoteOrCoinQty = 100.0,
        refPrice = 100.0,
        feePct = 0.1,
        taxPct = 0.0,
      )
    }
  }

  @Test
  fun binanceParser_missingRequiredFields_throws() {
    assertThrows(InvalidOrderExecutionException::class.java) {
      LiveSpotTradingClient.parseBinanceOrderExecutionResult(
        rawJson = """{"symbol":"BTCUSDT","status":"FILLED"}""",
        pair = "BTC/USDT",
        isBuy = true,
        quoteOrCoinQty = 100.0,
        refPrice = 100.0,
        feePct = 0.1,
        taxPct = 0.0,
      )
    }
  }

  @Test
  fun binanceParser_fullWithoutFills_usesExecutedQty() {
    val res = LiveSpotTradingClient.parseBinanceOrderExecutionResult(
      rawJson = """{"orderId":123,"status":"FILLED","executedQty":"1.00000000","cummulativeQuoteQty":"100.00000000","fills":[]}""",
      pair = "BTC/USDT",
      isBuy = true,
      quoteOrCoinQty = 100.0,
      refPrice = 100.0,
      feePct = 0.1,
      taxPct = 0.0,
    )
    assertEquals(1.0, res.executedCoinQty, 1e-9)
    assertEquals(100.0, res.quoteTotal, 1e-9)
    assertEquals("FILLED", res.orderStatus)
    assertFalse(res.isPartialFill)
  }

  @Test
  fun binanceParser_expiredPartial_isAcceptedAsPartialFill() {
    val res = LiveSpotTradingClient.parseBinanceOrderExecutionResult(
      rawJson = """{"orderId":124,"status":"EXPIRED","executedQty":"0.60000000","cummulativeQuoteQty":"66.00000000"}""",
      pair = "BTC/USDT",
      isBuy = true,
      quoteOrCoinQty = 100.0,
      refPrice = 110.0,
      feePct = 0.1,
      taxPct = 0.0,
    )
    assertEquals(0.6, res.executedCoinQty, 1e-9)
    assertEquals(66.0, res.quoteTotal, 1e-9)
    assertEquals("EXPIRED", res.orderStatus)
    assertTrue(res.isPartialFill)
  }

  @Test
  fun binanceParser_feeInBnb_doesNotReduceBaseQty() {
    val res = LiveSpotTradingClient.parseBinanceOrderExecutionResult(
      rawJson = """{"orderId":125,"status":"FILLED","executedQty":"1.00000000","cummulativeQuoteQty":"100.00000000","fills":[{"price":"100","qty":"1.0","commission":"0.01","commissionAsset":"BNB"}]}""",
      pair = "BTC/USDT",
      isBuy = true,
      quoteOrCoinQty = 100.0,
      refPrice = 100.0,
      feePct = 0.1,
      taxPct = 0.0,
    )
    assertEquals(1.0, res.executedCoinQty, 1e-9)
    assertTrue(res.estimatedFee > 0.0)
  }

  @Test
  fun binanceParser_feeInBaseAsset_reducesBaseQty() {
    val res = LiveSpotTradingClient.parseBinanceOrderExecutionResult(
      rawJson = """{"orderId":126,"status":"FILLED","executedQty":"1.00000000","cummulativeQuoteQty":"100.00000000","fills":[{"price":"100","qty":"1.0","commission":"0.01","commissionAsset":"BTC"}]}""",
      pair = "BTC/USDT",
      isBuy = true,
      quoteOrCoinQty = 100.0,
      refPrice = 100.0,
      feePct = 0.1,
      taxPct = 0.0,
    )
    assertEquals(0.99, res.executedCoinQty, 1e-9)
  }

  @Test
  fun indodaxParser_malformedJson_throws() {
    assertThrows(InvalidOrderExecutionException::class.java) {
      LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
        rawJson = "{not-json",
        pair = "BTC/IDR",
        isBuy = true,
        submittedAmount = 1_000_000.0,
        submittedOrderPrice = 1_000_000_000.0,
        refPrice = 1_000_000_000.0,
        feePct = 0.2111,
        taxPct = 0.0,
      )
    }
  }

  @Test
  fun htxParser_missingOrderDetail_throws() {
    assertThrows(InvalidOrderExecutionException::class.java) {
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

  @Test
  fun recordLiveBuyExecution_invalidResult_throwsInsteadOfSilentNoOp() {
    val engine = PaperTradingBotEngine()
    val state = BotState(wallets = VirtualWallets(usdtAvailable = 1_000.0))
    val invalid = LiveOrderExecutionResult(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      orderId = "bad-1",
      executedPrice = 100.0,
      executedCoinQty = 0.0,
      quoteTotal = 100.0,
      estimatedFee = 0.1,
      estimatedTax = 0.0,
    )
    assertThrows(InvalidOrderExecutionException::class.java) {
      engine.recordLiveBuyExecution(
        currentState = state,
        result = invalid,
        strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
        reasonText = "test",
        settings = AppSettings(),
      )
    }
  }
}
