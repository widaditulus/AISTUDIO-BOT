package com.example

import com.example.data.local.ExchangeApiCredentials
import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.SpotOrderCancelStatus
import com.example.model.BotExecutionMode
import com.example.model.Exchange
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WP-S8c: cancelSpotOrder must pass TradeOnlySecurityGuard, parse the exchange response,
 * and fail closed (UNCERTAIN, never a second order) on ambiguity.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveSpotCancelOrderTest {

  private val recorded = mutableListOf<RecordedRequest>()
  private val indodaxBodies = mutableListOf<String>()

  private fun rewriteTo(baseUrl: String) = Interceptor { chain ->
    val req = chain.request()
    val target = baseUrl + req.url.encodedPath +
      (req.url.encodedQuery?.let { "?$it" } ?: "")
    chain.proceed(req.newBuilder().url(target).build())
  }

  private fun startServer(handler: (RecordedRequest) -> MockResponse): Pair<MockWebServer, LiveSpotTradingClient> {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        if (request.path.orEmpty() == "/tapi" && request.method == "POST") {
          indodaxBodies += request.body.readUtf8()
        }
        recorded += request
        return handler(request)
      }
    }
    server.start(InetAddress.getByName("127.0.0.1"), 0)
    val http = OkHttpClient.Builder()
      .addInterceptor(rewriteTo("http://127.0.0.1:${server.port}"))
      .build()
    return server to LiveSpotTradingClient(http)
  }

  private fun json(body: String) = MockResponse()
    .setResponseCode(200)
    .addHeader("Content-Type", "application/json")
    .addHeader("Connection", "close")
    .setBody(body)

  private fun creds(exchange: Exchange) = ExchangeApiCredentials(exchange, "test-key", "test-secret")

  @Test
  fun binanceCancelUsesDeleteWithOrigClientOrderIdAndParsesRemaining() = runBlocking {
    val binanceJson = """
      {"symbol":"BTCUSDT","origClientOrderId":"cid-bn-1","orderId":111,"status":"CANCELED",
       "executedQty":"0.40000000","cummulativeQuoteQty":"40.00000000",
       "fills":[{"price":"100.0","qty":"0.4","commission":"0.0004","commissionAsset":"BTC","isMaker":true}]}
    """.trimIndent()
    val (server, client) = startServer { req ->
      when {
        req.path.orEmpty().startsWith("/api/v3/time") -> json("""{"serverTime":1700000000000}""")
        req.path.orEmpty().startsWith("/api/v3/order") -> json(binanceJson)
        else -> MockResponse().setResponseCode(404)
      }
    }
    try {
      val res = client.cancelSpotOrder(
        credentials = creds(Exchange.BINANCE),
        pair = "BTC/USDT",
        clientOrderId = "cid-bn-1",
        side = "BUY",
        openQuoteAmount = 100.0,
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      assertEquals(SpotOrderCancelStatus.CANCELED, res.status)
      assertEquals(0.4, res.executedCoinQty, 0.0)
      assertEquals(40.0, res.executedQuoteAmount, 0.0)
      assertEquals(60.0, res.remainingOpenQty, 0.0)
      assertTrue(res.isMaker)

      val delete = recorded.first { it.method == "DELETE" }
      assertTrue(delete.path.orEmpty().contains("symbol=BTCUSDT"))
      assertTrue(delete.path.orEmpty().contains("origClientOrderId=cid-bn-1"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun binanceCancelHttpErrorIsUncertainNeverCanceled() = runBlocking {
    val (server, client) = startServer { req ->
      when {
        req.path.orEmpty().startsWith("/api/v3/time") -> json("""{"serverTime":1700000000000}""")
        else -> MockResponse().setResponseCode(500).setBody("""{"code":-1000,"msg":"boom"}""")
      }
    }
    try {
      val res = client.cancelSpotOrder(
        credentials = creds(Exchange.BINANCE),
        pair = "BTC/USDT",
        clientOrderId = "cid-bn-err",
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      assertEquals(SpotOrderCancelStatus.UNCERTAIN, res.status)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun binancePendingCancelIsUncertainNotFinal() = runBlocking {
    val (server, client) = startServer { req ->
      when {
        req.path.orEmpty().startsWith("/api/v3/time") -> json("""{"serverTime":1700000000000}""")
        req.path.orEmpty().startsWith("/api/v3/order") -> json(
          """{"orderId":111,"status":"PENDING_CANCEL","executedQty":"0.4","cummulativeQuoteQty":"40.0"}""",
        )
        else -> MockResponse().setResponseCode(404)
      }
    }
    try {
      val res = client.cancelSpotOrder(
        credentials = creds(Exchange.BINANCE),
        pair = "BTC/USDT",
        clientOrderId = "cid-pc-1",
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      assertEquals(SpotOrderCancelStatus.UNCERTAIN, res.status)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun htxCancelPostsSubmitcancelThenReadsOrderDetail() = runBlocking {
    val detail = """
      {"status":"ok","data":{"id":123,"state":"canceled",
       "field-amount":"0.40000000","field-cash-amount":"40.00000000","field-fees":"0.0004"}}
    """.trimIndent()
    val (server, client) = startServer { req ->
      val path = req.path.orEmpty()
      when {
        path.startsWith("/v1/common/timestamp") -> json("""{"status":"ok","data":1700000000000}""")
        path.startsWith("/v1/order/orders/123/submitcancel") -> json("""{"status":"ok","data":"123"}""")
        path.startsWith("/v1/order/orders/123") -> json(detail)
        else -> MockResponse().setResponseCode(404)
      }
    }
    try {
      val res = client.cancelSpotOrder(
        credentials = creds(Exchange.HTX),
        pair = "ETH/USDT",
        clientOrderId = "cid-htx-1",
        orderId = "123",
        side = "SELL",
        openCoinQty = 1.0,
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      assertEquals(SpotOrderCancelStatus.CANCELED, res.status)
      assertEquals(0.4, res.executedCoinQty, 0.0)
      assertEquals(0.6, res.remainingOpenQty, 0.0)
      val cancelReq = recorded.first { it.path.orEmpty().contains("submitcancel") }
      assertEquals("POST", cancelReq.method)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun htxNonCanceledDetailStateIsUncertain() = runBlocking {
    val detail = """{"status":"ok","data":{"id":123,"state":"filled","field-amount":"1.0","field-cash-amount":"100.0"}}"""
    val (server, client) = startServer { req ->
      val path = req.path.orEmpty()
      when {
        path.startsWith("/v1/common/timestamp") -> json("""{"status":"ok","data":1700000000000}""")
        path.startsWith("/v1/order/orders/123/submitcancel") -> json("""{"status":"ok","data":"123"}""")
        path.startsWith("/v1/order/orders/123") -> json(detail)
        else -> MockResponse().setResponseCode(404)
      }
    }
    try {
      val res = client.cancelSpotOrder(
        credentials = creds(Exchange.HTX),
        pair = "ETH/USDT",
        clientOrderId = "cid-htx-filled",
        orderId = "123",
        side = "SELL",
        openCoinQty = 1.0,
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      assertEquals(SpotOrderCancelStatus.UNCERTAIN, res.status)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun htxUnreadableOrderDetailIsUncertain() = runBlocking {
    val (server, client) = startServer { req ->
      val path = req.path.orEmpty()
      when {
        path.startsWith("/v1/common/timestamp") -> json("""{"status":"ok","data":1700000000000}""")
        path.startsWith("/v1/order/orders/123/submitcancel") -> json("""{"status":"ok","data":"123"}""")
        else -> MockResponse().setResponseCode(404)
      }
    }
    try {
      val res = client.cancelSpotOrder(
        credentials = creds(Exchange.HTX),
        pair = "ETH/USDT",
        clientOrderId = "cid-htx-unknown",
        orderId = "123",
        side = "SELL",
        openCoinQty = 1.0,
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      assertEquals(SpotOrderCancelStatus.UNCERTAIN, res.status)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun indodaxCancelUsesAllowedMethodsAndParsesReturn() = runBlocking {
    val (server, client) = startServer { req ->
      val body = indodaxBodies.lastOrNull().orEmpty()
      when {
        body.contains("method=cancelOrder") -> json(
          """{"success":1,"return":{"order_id":"999","spend_rp":"40","receive_btc":"0.4","remain_rp":"60"}}""",
        )
        body.contains("method=cancelByClientOrderId") -> json(
          """{"success":1,"return":{"order_id":"999"}}""",
        )
        else -> json("""{"success":0,"error":"unknown method"}""")
      }
    }
    try {
      val byOrderId = client.cancelSpotOrder(
        credentials = creds(Exchange.INDODAX),
        pair = "BTC/IDR",
        clientOrderId = "cid-idx-1",
        orderId = "999",
        side = "BUY",
        openQuoteAmount = 100.0,
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      assertEquals(SpotOrderCancelStatus.CANCELED, byOrderId.status)
      assertEquals(40.0, byOrderId.executedQuoteAmount, 0.0)
      assertEquals(60.0, byOrderId.remainingOpenQty, 0.0)
      assertTrue(indodaxBodies.last().contains("method=cancelOrder"))
      assertTrue(indodaxBodies.last().contains("order_id=999"))

      val byClientId = client.cancelSpotOrder(
        credentials = creds(Exchange.INDODAX),
        pair = "BTC/IDR",
        clientOrderId = "cid-idx-2",
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      assertEquals(SpotOrderCancelStatus.CANCELED, byClientId.status)
      assertTrue(indodaxBodies.last().contains("method=cancelByClientOrderId"))
      assertTrue(indodaxBodies.last().contains("client_order_id=cid-idx-2"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun indodaxRejectedCancelIsUncertain() = runBlocking {
    val (server, client) = startServer {
      json("""{"success":0,"error":"Order not found"}""")
    }
    try {
      val res = client.cancelSpotOrder(
        credentials = creds(Exchange.INDODAX),
        pair = "BTC/IDR",
        clientOrderId = "cid-idx-err",
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      )
      assertEquals(SpotOrderCancelStatus.UNCERTAIN, res.status)
    } finally {
      server.shutdown()
    }
  }
}
