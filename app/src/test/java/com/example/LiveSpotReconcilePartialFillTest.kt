package com.example

import com.example.data.local.ExchangeApiCredentials
import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.OrderReconcileOutcome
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
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A canceled/expired Binance order with executed qty must never be reported as NOT_FOUND. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveSpotReconcilePartialFillTest {

  private fun rewriteTo(baseUrl: String) = Interceptor { chain ->
    val req = chain.request()
    val target = baseUrl + req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
    chain.proceed(req.newBuilder().url(target).build())
  }

  private fun serverFor(orderJson: String): Pair<MockWebServer, LiveSpotTradingClient> {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        val body = when {
          path.startsWith("/api/v3/time") -> """{"serverTime":1700000000000}"""
          path.startsWith("/api/v3/order") -> orderJson
          else -> return MockResponse().setResponseCode(404)
        }
        return MockResponse().setResponseCode(200)
          .addHeader("Content-Type", "application/json")
          .addHeader("Connection", "close")
          .setBody(body)
      }
    }
    server.start(InetAddress.getByName("127.0.0.1"), 0)
    val http = OkHttpClient.Builder()
      .addInterceptor(rewriteTo("http://127.0.0.1:${server.port}"))
      .build()
    return server to LiveSpotTradingClient(http)
  }

  private fun reconcile(client: LiveSpotTradingClient) = runBlocking {
    client.reconcileOrderByClientId(
      credentials = ExchangeApiCredentials(Exchange.BINANCE, "test-key", "test-secret"),
      pair = "BTC/USDT",
      side = "BUY",
      clientOrderId = "cid-1",
      quoteOrCoinQty = 100.0,
      referencePrice = 100.0,
      feePct = 0.1,
      taxPct = 0.0,
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
    )
  }

  @Test
  fun canceledOrderWithExecutedQtyIsAdoptedNeverNotFound() {
    val (server, client) = serverFor(
      """{"symbol":"BTCUSDT","orderId":7,"status":"CANCELED","executedQty":"0.40000000",
         "cummulativeQuoteQty":"40.00000000","fills":[]}""",
    )
    try {
      val res = reconcile(client)
      assertEquals(OrderReconcileOutcome.FILLED, res.outcome)
      assertNotNull(res.execution)
      assertEquals(0.4, res.execution!!.executedCoinQty, 0.0)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun canceledOrderWithoutAnyFillIsNotFound() {
    val (server, client) = serverFor(
      """{"symbol":"BTCUSDT","orderId":8,"status":"CANCELED","executedQty":"0.00000000",
         "cummulativeQuoteQty":"0.00000000","fills":[]}""",
    )
    try {
      assertEquals(OrderReconcileOutcome.NOT_FOUND, reconcile(client).outcome)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun expiredOrderWithUnreadableQtyIsUncertain() {
    val (server, client) = serverFor(
      """{"symbol":"BTCUSDT","orderId":9,"status":"EXPIRED","executedQty":"abc",
         "cummulativeQuoteQty":"xyz","fills":[]}""",
    )
    try {
      assertEquals(OrderReconcileOutcome.UNCERTAIN, reconcile(client).outcome)
    } finally {
      server.shutdown()
    }
  }
}
