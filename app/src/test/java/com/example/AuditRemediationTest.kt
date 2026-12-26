package com.example

import com.example.data.bot.ApiErrorRateBreaker
import com.example.data.bot.ClockDriftGuard
import com.example.data.bot.DailyDrawdownBreaker
import com.example.data.bot.NewEntrySafetyGate
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
import com.example.data.bot.clearSubmittingOrder
import com.example.data.bot.handleSubmittingOrderException
import com.example.data.bot.isExplicitPrePostOrExchangeRejection
import com.example.data.bot.persistOrderIntentBeforePost
import com.example.data.local.ExchangeApiCredentials
import com.example.data.local.ExecutionEngineMode
import com.example.data.network.AmbiguousOrderException
import com.example.data.network.InvalidOrderExecutionException
import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.OrderReconcileOutcome
import com.example.data.network.OrderReconcileResult
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.service.LiveGuardAlertPolicy
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Audit Remediation unit tests covering K1, K2, K3, T1, T2, and T3.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AuditRemediationTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  private fun rewriteToServer(baseUrl: String): Interceptor = Interceptor { chain ->
    val target = baseUrl.toHttpUrl()
    val original = chain.request()
    val rewritten = original.url.newBuilder()
      .scheme(target.scheme)
      .host(target.host)
      .port(target.port)
      .build()
    chain.proceed(original.newBuilder().url(rewritten).build())
  }

  // --- K1: Pre-POST SUBMITTING intent persistence ---

  @Test
  fun k1_persistOrderIntentBeforePost_abortsOnSaveFailure() = runBlocking {
    val state = BotState(executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY)
    val intent = PendingOrder(
      clientOrderId = "cid-k1-fail",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1_000L,
      sentQuoteAmount = 50.0,
    )
    val result = persistOrderIntentBeforePost(state, intent) { false }
    assertFalse(result.allowedToPost)
    assertTrue(result.state.pendingOrders.isEmpty())
  }

  @Test
  fun k1_persistOrderIntentBeforePost_locksSlotAndPersistsSubmitting() = runBlocking {
    var savedState: BotState? = null
    val state = BotState(executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY)
    val intent = PendingOrder(
      clientOrderId = "cid-k1-ok",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1_000L,
      sentQuoteAmount = 50.0,
    )
    val result = persistOrderIntentBeforePost(state, intent) { candidate ->
      savedState = candidate
      true
    }
    assertTrue(result.allowedToPost)
    val saved = savedState!!.pendingOrders.single()
    assertEquals(PendingOrderStatus.SUBMITTING, saved.status)
    assertTrue(saved.isActive)
    assertTrue(result.state.hasActivePendingOrder(Exchange.BINANCE, "BTC/USDT"))

    val cleared = clearSubmittingOrder(result.state, "cid-k1-ok")
    assertTrue(cleared.pendingOrders.isEmpty())
  }

  @Test
  fun k1_persistOrderIntentBeforePost_abortsWhenSellSlotAlreadyLocked() = runBlocking {
    val existing = PendingOrder(
      clientOrderId = "cid-existing-sell",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "SELL",
      createdAtMillis = 500L,
      sentCoinQty = 0.5,
      status = PendingOrderStatus.SUBMITTING,
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      pendingOrders = listOf(existing),
    )
    val duplicate = existing.copy(clientOrderId = "cid-second-sell")
    var saveCalled = false
    val result = persistOrderIntentBeforePost(state, duplicate) {
      saveCalled = true
      true
    }
    assertFalse(result.allowedToPost)
    assertFalse(saveCalled)
  }

  // --- K2: Truncated/disconnected response body becomes AmbiguousOrderException ---

  @Test
  fun k2_indodaxTruncatedResponseBody_throwsAmbiguousOrderException() = runBlocking {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        return when {
          path.contains("/api/pairs") -> MockResponse()
            .setResponseCode(200)
            .setBody("""[{"id":"btcidr","price_precision":1,"volume_precision":8,"trade_min_base_currency":10000,"trade_min_traded_currency":0.0001}]""")
          path.contains("/tapi") -> MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Length", "200")
            .setBody("""{"success":1,"ret""")
            .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
          else -> MockResponse().setResponseCode(200).setBody("{}")
        }
      }
    }
    server.start()
    try {
      val http = OkHttpClient.Builder()
        .addInterceptor(rewriteToServer("http://127.0.0.1:${server.port}"))
        .build()
      val client = LiveSpotTradingClient(http)
      val creds = ExchangeApiCredentials(Exchange.INDODAX, "idx-key", "idx-secret")
      try {
        client.placeSpotBuy(
          credentials = creds,
          pair = "BTC/IDR",
          quoteAmount = 50_000.0,
          referencePrice = 1_000_000_000.0,
          feePct = 0.3,
          taxPct = 0.1,
          executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
          referenceTimestampMs = System.currentTimeMillis(),
          bestBidPrice = 999_000_000.0,
          bestAskPrice = 1_000_000_000.0,
          clientOrderIdOverride = "qpindodaxk2test",
        )
        fail("Expected AmbiguousOrderException on truncated Indodax POST body")
      } catch (amb: AmbiguousOrderException) {
        assertEquals(Exchange.INDODAX, amb.exchange)
        assertEquals("qpindodaxk2test", amb.clientOrderId)
      }
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun k2_htxTruncatedResponseBody_throwsAmbiguousOrderException() = runBlocking {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        return when {
          path.contains("/v1/account/accounts") -> MockResponse()
            .setResponseCode(200)
            .setBody("""{"status":"ok","data":[{"id":12345,"type":"spot","state":"working"}]}""")
          path.contains("/v1/common/symbols") -> MockResponse()
            .setResponseCode(200)
            .setBody("""{"status":"ok","data":[{"symbol":"btcusdt","state":"online","price-precision":2,"amount-precision":6,"value-precision":2,"min-order-amt":0.0001,"min-order-value":5}]}""")
          path.contains("/v1/order/orders/place") -> MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Length", "200")
            .setBody("""{"status":"ok","da""")
            .setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
          else -> MockResponse().setResponseCode(200).setBody("""{"status":"ok","data":{}}""")
        }
      }
    }
    server.start()
    try {
      val http = OkHttpClient.Builder()
        .addInterceptor(rewriteToServer("http://127.0.0.1:${server.port}"))
        .build()
      val client = LiveSpotTradingClient(http)
      val creds = ExchangeApiCredentials(Exchange.HTX, "htx-key", "htx-secret")
      try {
        client.placeSpotBuy(
          credentials = creds,
          pair = "BTC/USDT",
          quoteAmount = 25.0,
          referencePrice = 50_000.0,
          feePct = 0.2,
          taxPct = 0.0,
          executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
          clientOrderIdOverride = "qphtxk2test",
        )
        fail("Expected AmbiguousOrderException on truncated HTX POST body")
      } catch (amb: AmbiguousOrderException) {
        assertEquals(Exchange.HTX, amb.exchange)
        assertEquals("qphtxk2test", amb.clientOrderId)
      }
    } finally {
      server.shutdown()
    }
  }

  // --- K3: VPS mode Pemantauan Saja guards ---

  @Test
  fun k3_vpsModeBlocksSwitchAndProtectsFgsWhenLivePositionsActive() {
    assertFalse(ExecutionEngineMode.canSwitchToVpsCloud(hasActiveLiveSpotPositions = true))
    assertTrue(ExecutionEngineMode.canSwitchToVpsCloud(hasActiveLiveSpotPositions = false))
    assertFalse(ExecutionEngineMode.shouldStopForegroundServiceForVps(hasActiveLiveSpotPositions = true))
    assertTrue(ExecutionEngineMode.shouldStopForegroundServiceForVps(hasActiveLiveSpotPositions = false))
    assertTrue(ExecutionEngineMode.VPS_CLOUD.titleId.contains("Pemantauan Saja"))
    assertTrue(ExecutionEngineMode.VPS_CLOUD.descriptionId.contains("Pemantauan Saja"))
    assertTrue(ExecutionEngineMode.VPS_CLOUD.badgeLabel.contains("PEMANTAUAN SAJA"))
  }

  // --- T1: Safety Orders (SO2-SO4) must pass risk breakers ---

  @Test
  fun t1_safetyOrderBlockedByClockDriftDrawdownAndApiBreaker_exitAllowed() {
    val unsyncedClock = ClockDriftGuard()
    val apiOk = ApiErrorRateBreaker()
    val ddOk = DailyDrawdownBreaker.BreakerState()

    val soClockBlocked = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.SAFETY_ORDER,
      clockGuard = unsyncedClock,
      drawdownState = ddOk,
      currentEquity = 100.0,
      apiBreaker = apiOk,
      nowMillis = 10_000L,
    )
    assertFalse(soClockBlocked.allowed)

    val syncedClock = ClockDriftGuard()
    syncedClock.applySuccess(serverTimeMs = 10_000L, localTimeMs = 10_000L, nowMillis = 10_000L)
    val ddTripped = DailyDrawdownBreaker.BreakerState(
      dayKey = DailyDrawdownBreaker.wibDayKey(10_000L),
      startEquity = 100.0,
      currentEquity = 90.0,
      tripped = true,
    )
    val soDrawdownBlocked = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.SAFETY_ORDER,
      clockGuard = syncedClock,
      drawdownState = ddTripped,
      currentEquity = 90.0,
      apiBreaker = apiOk,
      nowMillis = 10_000L,
    )
    assertFalse(soDrawdownBlocked.allowed)
    assertEquals("DailyDrawdownBreaker", soDrawdownBlocked.blockedBy)

    val trippedApi = ApiErrorRateBreaker()
    repeat(10) { trippedApi.recordPrivateFailure() }
    val ddHealthy = DailyDrawdownBreaker.BreakerState(
      dayKey = DailyDrawdownBreaker.wibDayKey(10_000L),
      startEquity = 100.0,
      currentEquity = 100.0,
    )
    val soApiBlocked = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.SAFETY_ORDER,
      clockGuard = syncedClock,
      drawdownState = ddHealthy,
      currentEquity = 100.0,
      apiBreaker = trippedApi,
      nowMillis = 10_000L,
    )
    assertFalse(soApiBlocked.allowed)
    assertEquals("ApiErrorRateBreaker", soApiBlocked.blockedBy)

    val exitAllowed = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.EXIT,
      clockGuard = unsyncedClock,
      drawdownState = ddTripped,
      currentEquity = 90.0,
      apiBreaker = trippedApi,
      nowMillis = 10_000L,
    )
    assertTrue(exitAllowed.allowed)
  }

  // --- T2: Staged NOT_FOUND reconciliation ---

  @Test
  fun t2_notFoundRequiresGracePeriodConsecutiveHitsAndHistoryAbsence() {
    val created = 10_000L
    val pending = PendingOrder(
      clientOrderId = "cid-t2",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = created,
      sentQuoteAmount = 100.0,
    )
    var state = BotState(pendingOrders = listOf(pending))
    val notFound = OrderReconcileResult(OrderReconcileOutcome.NOT_FOUND, message = "not found")

    // Inside grace period: even 3 hits must NOT unlock.
    repeat(3) {
      state = PendingOrderReconciler.applyResult(
        state = state,
        clientOrderId = "cid-t2",
        result = notFound,
        engine = engine,
        settings = settings,
        nowMillis = created + PendingOrderReconciler.NOT_FOUND_GRACE_PERIOD_MS - 1_000L,
        historyConfirmedAbsent = true,
      )
    }
    assertTrue(state.pendingOrders.any { it.isActive })

    // After grace period, without history confirmation: must NOT unlock.
    val afterGrace = created + PendingOrderReconciler.NOT_FOUND_GRACE_PERIOD_MS + 1_000L
    state = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "cid-t2",
      result = notFound,
      engine = engine,
      settings = settings,
      nowMillis = afterGrace,
      historyConfirmedAbsent = false,
    )
    assertTrue(state.pendingOrders.any { it.isActive })

    // UNCERTAIN resets the consecutive NOT_FOUND streak.
    state = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "cid-t2",
      result = OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "timeout"),
      engine = engine,
      settings = settings,
      nowMillis = afterGrace,
    )
    assertEquals(0, state.pendingOrders.single().notFoundConfirmations)

    // Now 2 consecutive NOT_FOUNDs keep it locked; 3rd with historyConfirmedAbsent unlocks.
    repeat(2) {
      state = PendingOrderReconciler.applyResult(
        state = state,
        clientOrderId = "cid-t2",
        result = notFound,
        engine = engine,
        settings = settings,
        nowMillis = afterGrace,
        historyConfirmedAbsent = true,
      )
      assertTrue(state.pendingOrders.any { it.isActive })
    }
    state = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "cid-t2",
      result = notFound,
      engine = engine,
      settings = settings,
      nowMillis = afterGrace,
      historyConfirmedAbsent = true,
    )
    assertTrue(state.pendingOrders.isEmpty())
  }

  // --- T3: Heartbeat staleness alert policy ---

  @Test
  fun t3_heartbeatStaleDetectionAndLiveOnlyAlertPolicy() {
    val now = 10 * 60_000L
    assertFalse(LiveGuardAlertPolicy.isHeartbeatStale(lastHeartbeatAtMillis = 0L, nowMillis = now))
    assertFalse(
      LiveGuardAlertPolicy.isHeartbeatStale(
        lastHeartbeatAtMillis = now - LiveGuardAlertPolicy.HEARTBEAT_STALE_THRESHOLD_MS + 1_000L,
        nowMillis = now,
      ),
    )
    assertTrue(
      LiveGuardAlertPolicy.isHeartbeatStale(
        lastHeartbeatAtMillis = now - LiveGuardAlertPolicy.HEARTBEAT_STALE_THRESHOLD_MS,
        nowMillis = now,
      ),
    )
    val paperDecision = LiveGuardAlertPolicy.evaluate(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      reason = LiveGuardAlertPolicy.Reason.HEARTBEAT_STALE,
      lastNotifiedAtMillis = null,
      nowMillis = now,
      detail = "",
    )
    assertFalse(paperDecision.shouldNotify)

    val liveDecision = LiveGuardAlertPolicy.evaluate(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      reason = LiveGuardAlertPolicy.Reason.HEARTBEAT_STALE,
      lastNotifiedAtMillis = null,
      nowMillis = now,
      detail = "",
    )
    assertTrue(liveDecision.shouldNotify)
    assertTrue(liveDecision.body.contains("Doze"))

    val throttled = LiveGuardAlertPolicy.evaluate(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      reason = LiveGuardAlertPolicy.Reason.HEARTBEAT_STALE,
      lastNotifiedAtMillis = now - LiveGuardAlertPolicy.THROTTLE_MS + 1_000L,
      nowMillis = now,
      detail = "",
    )
    assertFalse(throttled.shouldNotify)
  }

  @Test
  fun k3_vpsModeAndForegroundServiceBlockedWhenActiveOrSubmittingPendingOrdersExist() {
    assertFalse(
      ExecutionEngineMode.canSwitchToVpsCloud(
        hasActiveLiveSpotPositions = false,
        hasActivePendingOrders = true,
      ),
    )
    assertFalse(
      ExecutionEngineMode.shouldStopForegroundServiceForVps(
        hasActiveLiveSpotPositions = false,
        hasActivePendingOrders = true,
      ),
    )
    assertTrue(
      ExecutionEngineMode.canSwitchToVpsCloud(
        hasActiveLiveSpotPositions = false,
        hasActivePendingOrders = false,
      ),
    )
    assertTrue(
      ExecutionEngineMode.shouldStopForegroundServiceForVps(
        hasActiveLiveSpotPositions = false,
        hasActivePendingOrders = false,
      ),
    )
    assertEquals(
      ExecutionEngineMode.VPS_SWITCH_BLOCKED_PENDING_ORDERS_MSG,
      ExecutionEngineMode.vpsSwitchBlockReason(
        hasActiveLiveSpotPositions = false,
        hasActivePendingOrders = true,
      ),
    )
  }

  @Test
  fun k1_invalidOrderExecutionException_notTreatedAsRejection_andPromotesSubmittingToPendingReconcile() {
    val invalidErr = InvalidOrderExecutionException("Hasil order BUY tidak valid; jangan bersihkan SUBMITTING")
    val asThrowable: Throwable = invalidErr
    assertFalse(asThrowable is IllegalStateException)
    assertFalse(isExplicitPrePostOrExchangeRejection(invalidErr))
    assertTrue(isExplicitPrePostOrExchangeRejection(IllegalStateException("Insufficient balance")))

    val submitting = PendingOrder(
      clientOrderId = "cid-sub-invalid-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 12_345L,
      sentQuoteAmount = 100.0,
      status = PendingOrderStatus.SUBMITTING,
    )
    val initialState = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      pendingOrders = listOf(submitting),
    )

    val promoted = handleSubmittingOrderException(
      state = initialState,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      clientOrderId = "cid-sub-invalid-1",
      side = "BUY",
      markPosition = false,
      sentQuoteAmount = 100.0,
      sentCoinQty = 0.0,
      err = invalidErr,
    )

    assertEquals(1, promoted.pendingOrders.size)
    val updatedPending = promoted.pendingOrders.single()
    assertEquals("cid-sub-invalid-1", updatedPending.clientOrderId)
    assertEquals(PendingOrderStatus.PENDING_RECONCILE, updatedPending.status)
    assertEquals(12_345L, updatedPending.createdAtMillis)
  }
}
