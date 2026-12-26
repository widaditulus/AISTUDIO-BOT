package com.example

import androidx.test.core.app.ApplicationProvider
import com.example.data.QuantPulseRepository
import com.example.data.VpsBotRepository
import com.example.data.local.ExecutionEngineConfig
import com.example.data.local.ExecutionEngineMode
import com.example.data.local.SettingsDataStore
import com.example.data.local.VpsConnectionStatus
import com.example.data.network.RetrofitClient
import com.example.model.AppSettings
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.MacroTimeframe
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VpsHealthCheckTest {

  private fun createRepo(okHttpClient: OkHttpClient = RetrofitClient.defaultOkHttpClient()): VpsBotRepository {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val qpRepo = QuantPulseRepository(SettingsDataStore(context))
    return VpsBotRepository(qpRepo, RetrofitClient(okHttpClient))
  }

  @Test
  fun defaultClientUsesRenderColdStartFriendlyTimeouts() {
    val client = RetrofitClient.defaultOkHttpClient()
    assertTrue("connectTimeout must be >= 30s", client.connectTimeoutMillis >= 30_000)
    assertTrue("readTimeout must be >= 60s", client.readTimeoutMillis >= 60_000)
    assertTrue("callTimeout must be >= 60s", client.callTimeoutMillis >= 60_000)
  }

  @Test
  fun vpsConnectionStatusLabelsMatchDiagnosticCopy() {
    assertEquals("Terhubung", VpsConnectionStatus.CONNECTED.labelId)
    assertEquals("Terputus", VpsConnectionStatus.FAILED.labelId)
    assertEquals("Menghubungkan", VpsConnectionStatus.TESTING.labelId)
  }

  @Test
  fun blankUrlReportsUrlKosong() = runBlocking {
    val repo = createRepo()
    val result = repo.testVpsConnection(
      ExecutionEngineConfig(
        executionMode = ExecutionEngineMode.VPS_CLOUD,
        vpsBaseUrl = "   ",
        vpsApiToken = "",
      ),
    )
    assertEquals(VpsConnectionStatus.FAILED, result.status)
    assertTrue("Expected 'URL kosong', got: ${result.message}", result.message.contains("URL kosong"))
  }

  @Test
  fun publicHttpUrlIsRejected() = runBlocking {
    val repo = createRepo()
    val result = repo.testVpsConnection(
      ExecutionEngineConfig(
        executionMode = ExecutionEngineMode.VPS_CLOUD,
        vpsBaseUrl = "http://my-vps.onrender.com",
        vpsApiToken = "",
      ),
    )
    assertEquals(VpsConnectionStatus.FAILED, result.status)
    assertTrue("Expected HTTPS validation error, got: ${result.message}", result.message.contains("HTTPS"))
  }

  @Test
  fun health200WithoutTokenSucceedsAndMatchesBackendJson() = runBlocking {
    val server = MockWebServer()
    server.enqueue(
      MockResponse()
        .setResponseCode(200)
        .setBody("""{"status":"ok","service":"quantpulse-backend"}"""),
    )
    server.start()
    try {
      val repo = createRepo()
      val result = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "",
        ),
      )
      assertEquals(VpsConnectionStatus.CONNECTED, result.status)
      assertNotNull(result.latencyMs)
      val req = server.takeRequest()
      assertEquals("/health", req.path)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun health200WithValidTokenVerifiesApiStateAndSendsHeader() = runBlocking {
    val seenTokens = mutableListOf<String?>()
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        seenTokens.add(request.getHeader("X-API-Token"))
        return when (request.path) {
          "/health" -> MockResponse()
            .setResponseCode(200)
            .setBody("""{"status":"ok","service":"quantpulse-backend"}""")
          "/api/state" -> MockResponse()
            .setResponseCode(200)
            .setBody("""{"status":"ok","bot_running":false}""")
          else -> MockResponse().setResponseCode(404)
        }
      }
    }
    server.start()
    try {
      val repo = createRepo()
      val result = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "secret-token-123",
        ),
      )
      assertEquals(VpsConnectionStatus.CONNECTED, result.status)
      assertEquals(listOf("secret-token-123", "secret-token-123"), seenTokens)
      assertTrue(result.message.contains("terverifikasi OK"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun health200WithWrongTokenFailsWithHttp401TokenSalah() = runBlocking {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
        "/health" -> MockResponse()
          .setResponseCode(200)
          .setBody("""{"status":"ok","service":"quantpulse-backend"}""")
        "/api/state" -> MockResponse()
          .setResponseCode(401)
          .setBody("""{"detail":"Invalid API token"}""")
        else -> MockResponse().setResponseCode(404)
      }
    }
    server.start()
    try {
      val repo = createRepo()
      val result = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "wrong-token",
        ),
      )
      assertEquals(VpsConnectionStatus.FAILED, result.status)
      assertTrue("Expected 'HTTP 401 Token salah', got: ${result.message}", result.message.contains("HTTP 401 Token salah"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun health404FallsBackToApiState() = runBlocking {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
        "/health" -> MockResponse().setResponseCode(404)
        "/api/state" -> MockResponse()
          .setResponseCode(200)
          .setBody("""{"status":"ok","bot_running":false}""")
        else -> MockResponse().setResponseCode(404)
      }
    }
    server.start()
    try {
      val repo = createRepo()
      val result = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "abc",
        ),
      )
      assertEquals(VpsConnectionStatus.CONNECTED, result.status)
      assertTrue(result.message.contains("/api/state"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun health404AndApiState404FailsWithHttp404() = runBlocking {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(404)
    }
    server.start()
    try {
      val repo = createRepo()
      val result = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "",
        ),
      )
      assertEquals(VpsConnectionStatus.FAILED, result.status)
      assertTrue("Expected 'HTTP 404', got: ${result.message}", result.message.contains("HTTP 404"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun health502And503ReportServerSleep() = runBlocking {
    val server = MockWebServer()
    server.enqueue(MockResponse().setResponseCode(502))
    server.enqueue(MockResponse().setResponseCode(503))
    server.start()
    try {
      val repo = createRepo()
      val r502 = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "",
        ),
      )
      val r503 = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "",
        ),
      )
      assertEquals(VpsConnectionStatus.FAILED, r502.status)
      assertTrue("Expected 'Server Sleep', got: ${r502.message}", r502.message.contains("Server Sleep"))
      assertEquals(VpsConnectionStatus.FAILED, r503.status)
      assertTrue("Expected 'Server Sleep', got: ${r503.message}", r503.message.contains("Server Sleep"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun slowResponseTimeoutReportsTimeout() = runBlocking {
    val fastTimeoutClient = OkHttpClient.Builder()
      .connectTimeout(500, TimeUnit.MILLISECONDS)
      .readTimeout(200, TimeUnit.MILLISECONDS)
      .callTimeout(500, TimeUnit.MILLISECONDS)
      .build()
    val server = MockWebServer()
    server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
    server.start()
    try {
      val repo = createRepo(fastTimeoutClient)
      val result = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "",
        ),
      )
      assertEquals(VpsConnectionStatus.FAILED, result.status)
      assertTrue("Expected 'Timeout', got: ${result.message}", result.message.contains("Timeout"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun renderBaseUrlNormalizesWithTrailingSlash() {
    val cfg = ExecutionEngineConfig(
      executionMode = ExecutionEngineMode.VPS_CLOUD,
      vpsBaseUrl = "https://aistudio-bot.onrender.com",
      vpsApiToken = "tok",
    )
    assertEquals("https://aistudio-bot.onrender.com/", cfg.normalizedBaseUrlOrNull())
  }

  @Test
  fun health200WithMissingServerToken503SurfacesQuantumApiTokenDetail() = runBlocking {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
        "/health" -> MockResponse()
          .setResponseCode(200)
          .setBody("""{"status":"ok","service":"quantpulse-backend"}""")
        "/api/state" -> MockResponse()
          .setResponseCode(503)
          .setBody("""{"detail":"QUANTUM_API_TOKEN belum dikonfigurasi pada server (fail-closed)."}""")
        else -> MockResponse().setResponseCode(404)
      }
    }
    server.start()
    try {
      val repo = createRepo()
      val result = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "some-token",
        ),
      )
      assertEquals(VpsConnectionStatus.FAILED, result.status)
      assertTrue("Expected QUANTUM_API_TOKEN detail, got: ${result.message}", result.message.contains("QUANTUM_API_TOKEN"))
      assertTrue("Must not mislabel missing token as Server Sleep: ${result.message}", !result.message.contains("Server Sleep"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun apiState429SurfacesRateLimitDetail() = runBlocking {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
        "/health" -> MockResponse()
          .setResponseCode(200)
          .setBody("""{"status":"ok","service":"quantpulse-backend"}""")
        "/api/state" -> MockResponse()
          .setResponseCode(429)
          .setBody("""{"detail":"Terlalu banyak percobaan autentikasi gagal. Coba lagi 30 detik."}""")
        else -> MockResponse().setResponseCode(404)
      }
    }
    server.start()
    try {
      val repo = createRepo()
      val result = repo.testVpsConnection(
        ExecutionEngineConfig(
          executionMode = ExecutionEngineMode.VPS_CLOUD,
          vpsBaseUrl = server.url("/").toString(),
          vpsApiToken = "bad-token",
        ),
      )
      assertEquals(VpsConnectionStatus.FAILED, result.status)
      assertTrue("Expected HTTP 429 rate-limit detail, got: ${result.message}", result.message.contains("Terlalu banyak percobaan"))
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun syncBotAndMarketStateParsesVpsRuntimeModeAndExchangeStatus() = runBlocking {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse = when {
        request.path?.startsWith("/api/state") == true -> MockResponse()
          .setResponseCode(200)
          .setBody(
            """
            {
              "status": "ok",
              "bot_running": true,
              "execution_mode": "LIVE_SPOT_TRADE_ONLY",
              "vps_runtime_mode": "live_blocked_no_credentials",
              "vps_runtime_mode_reason": "Kredensial API bursa di env VPS belum lengkap",
              "pending_orders_count": 2,
              "last_market_context_message": "Menunggu konfirmasi D1",
              "exchange_connection_status": {
                "indodax": {"exchange": "indodax", "configured": false, "circuit_open": false, "consecutive_failures": 0, "last_error": null},
                "binance": {"exchange": "binance", "configured": true, "circuit_open": true, "consecutive_failures": 3, "last_error": "HTTP 429"}
              }
            }
            """.trimIndent(),
          )
        request.path?.startsWith("/api/market-analysis") == true -> MockResponse()
          .setResponseCode(200)
          .setBody("""{"status":"ok","pair":"BTC/IDR","exchange":"indodax","last_price":1500000000.0}""")
        else -> MockResponse().setResponseCode(404)
      }
    }
    server.start()
    try {
      val repo = createRepo()
      val cfg = ExecutionEngineConfig(
        executionMode = ExecutionEngineMode.VPS_CLOUD,
        vpsBaseUrl = server.url("/").toString(),
        vpsApiToken = "tok-123",
      )
      val res = repo.syncBotAndMarketState(
        currentBotState = BotState(),
        selectedExchange = Exchange.INDODAX,
        selectedPair = "BTC/IDR",
        macroTf = MacroTimeframe.D1,
        chartTf = ChartTimeframe.H1,
        settings = AppSettings(),
        config = cfg,
      )
      assertTrue(res.isSuccess)
      val snapshot = res.getOrThrow()
      assertEquals("live_blocked_no_credentials", snapshot.vpsRuntimeMode)
      assertEquals("Kredensial API bursa di env VPS belum lengkap", snapshot.vpsRuntimeModeReason)
      assertEquals(2, snapshot.pendingOrdersCount)
      assertEquals("Menunggu konfirmasi D1", snapshot.lastContextMessage)
      assertEquals(false, snapshot.exchangeConnectionStatus["indodax"]?.configured)
      assertEquals(true, snapshot.exchangeConnectionStatus["binance"]?.circuitOpen)
      assertEquals(3, snapshot.exchangeConnectionStatus["binance"]?.consecutiveFailures)
      assertEquals("live_blocked_no_credentials", repo.lastRuntimeMetadata.runtimeMode)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun emergencyStopBotCallsEmergencyEndpointAndFallsBackToStopOn404() = runBlocking {
    val recordedPaths = mutableListOf<String?>()
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        recordedPaths.add(request.path)
        return when (request.path) {
          "/api/bot/emergency-stop" -> if (recordedPaths.count { it == "/api/bot/emergency-stop" } == 1) {
            MockResponse()
              .setResponseCode(200)
              .setBody(
                """
                {
                  "status": "ok",
                  "bot_running": false,
                  "state": {
                    "status": "ok",
                    "bot_running": false,
                    "vps_runtime_mode": "paper_full",
                    "pending_orders_count": 0
                  }
                }
                """.trimIndent(),
              )
          } else {
            MockResponse().setResponseCode(404)
          }
          "/api/bot/stop" -> MockResponse()
            .setResponseCode(200)
            .setBody("""{"status":"ok","bot_running":false,"state":{"status":"ok","bot_running":false,"vps_runtime_mode":"paper_full"}}""")
          else -> MockResponse().setResponseCode(404)
        }
      }
    }
    server.start()
    try {
      val repo = createRepo()
      val cfg = ExecutionEngineConfig(
        executionMode = ExecutionEngineMode.VPS_CLOUD,
        vpsBaseUrl = server.url("/").toString(),
        vpsApiToken = "tok-123",
      )
      val runningState = BotState(isRunning = true)
      val firstRes = repo.emergencyStopBot(runningState, "Emergency stop test", cfg)
      assertTrue(firstRes.isSuccess)
      assertEquals(false, firstRes.getOrThrow().isRunning)
      assertEquals(listOf("/api/bot/emergency-stop"), recordedPaths)

      val secondRes = repo.emergencyStopBot(runningState, "Legacy fallback test", cfg)
      assertTrue(secondRes.isSuccess)
      assertEquals(false, secondRes.getOrThrow().isRunning)
      assertEquals(listOf("/api/bot/emergency-stop", "/api/bot/emergency-stop", "/api/bot/stop"), recordedPaths)
    } finally {
      server.shutdown()
    }
  }
}
