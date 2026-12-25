package com.example

import com.example.data.local.ExchangeApiCredentials
import com.example.data.network.LimitOrderPlacementOutcome
import com.example.data.network.LiveSpotTradingClient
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WP-S8d: limit placement is Spot-only, guard-locked, and carries an explicit clientOrderId.
 * Post-only is only sent on Binance; Indodax/HTX stay plain limit.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveLimitOrderTest {

  private val recorded = mutableListOf<RecordedRequest>()
  private val bodies = mutableListOf<String>()

  private fun rewriteTo(baseUrl: String) = Interceptor { chain ->
    val req = chain.request()
    val target = baseUrl + req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
    chain.proceed(req.newBuilder().url(target).build())
  }

  private fun startServer(handler: (RecordedRequest, String) -> MockResponse): Pair<MockWebServer, LiveSpotTradingClient> {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val body = request.body.readUtf8()
        recorded += request
        bodies += body
        return handler(request, body)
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

  private fun placeBinance(
    client: LiveSpotTradingClient,
    postOnly: Boolean,
  ) = runBlocking {
    client.placeLimitSpotOrder(
      credentials = creds(Exchange.BINANCE),
      pair = "BTC/USDT",
      isBuy = true,
      coinQty = 0.5,
      limitPrice = 100.0,
      feePct = 0.1,
      taxPct = 0.0,
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      clientOrderId = "cid-lim-1",
      postOnly = postOnly,
    )
  }

  private fun binanceServer(
    orderResponse: MockResponse,
    minNotional: String = "5.00000000",
  ): Pair<MockWebServer, LiveSpotTradingClient> =
    startServer { req, _ ->
      when {
        req.path.orEmpty().startsWith("/api/v3/time") -> json("""{"serverTime":1700000000000}""")
        req.path.orEmpty().startsWith("/api/v3/exchangeInfo") -> json(
          """{"symbols":[{"quoteAssetPrecision":2,"filters":[
             {"filterType":"LOT_SIZE","stepSize":"0.10000000","minQty":"0.10000000"},
             {"filterType":"PRICE_FILTER","tickSize":"0.01000000"},
             {"filterType":"MIN_NOTIONAL","minNotional":"$minNotional"}]}]}""",
        )
        req.path.orEmpty().startsWith("/api/v3/order") -> orderResponse
        else -> MockResponse().setResponseCode(404)
      }
    }

  @Test
  fun binanceLimitUsesGtxWhenPostOnly() {
    val (server, client) = binanceServer(
      json("""{"orderId":1,"status":"NEW","executedQty":"0.00000000","cummulativeQuoteQty":"0.00000000"}"""),
    )
    try {
      val res = placeBinance(client, postOnly = true)
      assertEquals(LimitOrderPlacementOutcome.ACCEPTED, res.outcome)
      val post = recorded.first { it.method == "POST" }
      assertTrue(post.path.orEmpty().contains("type=LIMIT"))
      assertTrue(post.path.orEmpty().contains("timeInForce=GTX"))
      assertTrue(post.path.orEmpty().contains("newClientOrderId=cid-lim-1"))
      assertTrue(post.path.orEmpty().contains("quantity=0.5"))
      assertTrue(post.path.orEmpty().contains("price=100"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun binanceLimitUsesGtcWhenNotPostOnly() {
    val (server, client) = binanceServer(
      json("""{"orderId":2,"status":"NEW","executedQty":"0.00000000","cummulativeQuoteQty":"0.00000000"}"""),
    )
    try {
      val res = placeBinance(client, postOnly = false)
      assertEquals(LimitOrderPlacementOutcome.ACCEPTED, res.outcome)
      val post = recorded.first { it.method == "POST" }
      assertTrue(post.path.orEmpty().contains("timeInForce=GTC"))
      assertFalse(post.path.orEmpty().contains("timeInForce=GTX"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun binancePostOnlyRejectIsStructuredAndNeverMarketFallback() {
    val (server, client) = binanceServer(
      MockResponse().setResponseCode(400)
        .addHeader("Content-Type", "application/json")
        .addHeader("Connection", "close")
        .setBody("""{"code":-2010,"msg":"Order would immediately match and take."}"""),
    )
    try {
      val res = placeBinance(client, postOnly = true)
      assertEquals(LimitOrderPlacementOutcome.POST_ONLY_REJECTED, res.outcome)
      assertFalse(res.isAccepted)
      assertTrue(res.message.contains("would immediately match", ignoreCase = true))
      // Exactly one order POST: no automatic market retry.
      assertEquals(1, recorded.count { it.method == "POST" && it.path.orEmpty().startsWith("/api/v3/order") })
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun binanceLimitQuantizesQuantityAndPrice() {
    val (server, client) = binanceServer(
      json("""{"orderId":3,"status":"NEW","executedQty":"0.00000000","cummulativeQuoteQty":"0.00000000"}"""),
    )
    try {
      val res = runBlocking {
        client.placeLimitSpotOrder(
          credentials = creds(Exchange.BINANCE),
          pair = "BTC/USDT",
          isBuy = true,
          coinQty = 0.55,
          limitPrice = 100.129,
          feePct = 0.1,
          taxPct = 0.0,
          executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
          clientOrderId = "cid-lim-q",
        )
      }
      assertEquals(LimitOrderPlacementOutcome.ACCEPTED, res.outcome)
      val post = recorded.first { it.method == "POST" }
      val params = post.path.orEmpty().substringAfter('?', "")
        .split('&')
        .filter { it.contains('=') }
        .associate { it.substringBefore('=') to it.substringAfter('=') }
      assertEquals("0.5", params["quantity"])
      assertEquals("100.12", params["price"])
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun binanceLimitBelowMinNotionalIsRejectedWithoutOrderRequest() {
    val (server, client) = binanceServer(
      json("""{"orderId":4,"status":"NEW","executedQty":"0.00000000","cummulativeQuoteQty":"0.00000000"}"""),
      minNotional = "1000.00000000",
    )
    try {
      val res = placeBinance(client, postOnly = false)
      assertEquals(LimitOrderPlacementOutcome.REJECTED, res.outcome)
      assertEquals(0, recorded.count { it.method == "POST" })
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun indodaxLimitIgnoresPostOnlyAndUsesLimitParams() {
    val (server, client) = startServer { _, _ ->
      json("""{"success":1,"return":{"order_id":"77"}}""")
    }
    try {
      val res = runBlocking {
        client.placeLimitSpotOrder(
          credentials = creds(Exchange.INDODAX),
          pair = "BTC/IDR",
          isBuy = true,
          coinQty = 0.5,
          limitPrice = 100.0,
          feePct = 0.2111,
          taxPct = 0.0,
          executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
          clientOrderId = "cid-idx-lim",
          postOnly = true,
        )
      }
      assertEquals(LimitOrderPlacementOutcome.ACCEPTED, res.outcome)
      val body = bodies.last()
      assertTrue(body.contains("order_type=limit"))
      assertTrue(body.contains("price=100"))
      assertTrue(body.contains("idr=50"))
      assertTrue(body.contains("client_order_id=cid-idx-lim"))
      assertFalse(body.contains("GTX"))
      assertFalse(body.contains("post", ignoreCase = true))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun htxLimitUsesLimitTypeAndIgnoresPostOnly() {
    val (server, client) = startServer { req, _ ->
      val path = req.path.orEmpty()
      when {
        path.startsWith("/v1/common/timestamp") -> json("""{"status":"ok","data":1700000000000}""")
        path.startsWith("/v1/common/symbols") -> json(
          """{"status":"ok","data":[{"symbol":"ethusdt","amount-precision":4,"value-precision":2,"min-order-amt":0.1,"min-order-value":10}]}""",
        )
        path.startsWith("/v1/account/accounts") ->
          json("""{"status":"ok","data":[{"id":123,"type":"spot","state":"working"}]}""")
        path.startsWith("/v1/order/orders/place") -> json("""{"status":"ok","data":"456"}""")
        else -> MockResponse().setResponseCode(404)
      }
    }
    try {
      val res = runBlocking {
        client.placeLimitSpotOrder(
          credentials = creds(Exchange.HTX),
          pair = "ETH/USDT",
          isBuy = true,
          coinQty = 1.23456,
          limitPrice = 2_000.129,
          feePct = 0.2,
          taxPct = 0.0,
          executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
          clientOrderId = "cid-htx-lim",
          postOnly = true,
        )
      }
      assertEquals(LimitOrderPlacementOutcome.ACCEPTED, res.outcome)
      val placeBody = bodies.first { it.contains("\"type\"") }
      assertTrue(placeBody.contains("\"type\":\"buy-limit\""))
      assertFalse(placeBody.contains("maker", ignoreCase = true))
      val placed = org.json.JSONObject(placeBody)
      assertEquals(1.2345, placed.getDouble("amount"), 0.0)
      assertEquals(2000.12, placed.getDouble("price"), 0.0)
    } finally {
      server.shutdown()
    }
  }
}
