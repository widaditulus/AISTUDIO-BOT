package com.example

import com.example.data.bot.AntriBuyPlan
import com.example.data.bot.AntriBuyPlanInput
import com.example.data.bot.AntriBuyPlanner
import com.example.data.bot.MakerFirstLiveGate
import com.example.data.bot.MarketSellGate
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
import com.example.data.bot.PositionRecoveryManager
import com.example.data.local.ExchangeApiCredentials
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.OrderReconcileOutcome
import com.example.data.network.OrderReconcileResult
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.LogStatus
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.VirtualWallets
import com.example.ui.components.AntriBuyUiMapper
import java.io.File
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
 * WP19 PR-A — Keamanan Order: K1, K3, T1, T2, T3, T5.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Wp19PrAOrderSafetyTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()
  private val recovery = PositionRecoveryManager()

  private fun readSource(relativeUnderJava: String): String {
    val candidates = sequenceOf(
      File("src/main/java/com/example/$relativeUnderJava"),
      File("app/src/main/java/com/example/$relativeUnderJava"),
    )
    return candidates.first { it.isFile }.readText()
  }

  private fun livePosition(
    id: String = "live-pos-1",
    qty: Double = 1.0,
    clientOrderId: String = "entry-cid-1",
    sourceOrderId: String = "entry-order-1",
  ) = OpenPosition(
    id = id,
    exchange = Exchange.BINANCE,
    pair = "BTC/USDT",
    entryPrice = 100.0,
    currentPrice = 110.0,
    breakEvenPrice = 100.5,
    capitalAllocated = 100.0,
    acquiredCoinQty = qty,
    entryFeeAndTaxPaid = 1.0,
    roundTripFeeTaxPct = 0.2,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "10:00",
    openedAtMillis = 1_000L,
    isLiveOrder = true,
    activeTranches = 1,
    maxTranches = 4,
    clientOrderId = clientOrderId,
    sourceOrderId = sourceOrderId,
  )

  private fun buyFill(
    clientOrderId: String,
    qty: Double,
    quote: Double,
    remaining: Double = 0.0,
    orderId: String = "ord-1",
  ) = LiveOrderExecutionResult(
    exchange = Exchange.BINANCE,
    pair = "BTC/USDT",
    side = "BUY",
    orderId = orderId,
    executedPrice = if (qty > 0.0) quote / qty else 100.0,
    executedCoinQty = qty,
    quoteTotal = quote,
    estimatedFee = 0.1,
    estimatedTax = 0.0,
    clientOrderId = clientOrderId,
    remainingOpenQty = remaining,
    isPartialFill = remaining > 0.0,
  )

  // --- K1 ---

  @Test
  fun k1_pendingReconcileBlocksNewLiveEntry() {
    val pending = PendingOrder(
      clientOrderId = "amb-buy-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 100.0,
      status = PendingOrderStatus.PENDING_RECONCILE,
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      pendingOrders = listOf(pending),
    )
    assertTrue(recovery.isPairBlockedForNewEntry(state, Exchange.BINANCE, "BTC/USDT"))
    assertFalse(recovery.isPairBlockedForNewEntry(state, Exchange.BINANCE, "ETH/USDT"))
  }

  @Test
  fun k1_corruptPendingBlocksEveryPair() {
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      pendingOrdersCorrupt = true,
    )
    assertTrue(recovery.isPairBlockedForNewEntry(state, Exchange.BINANCE, "BTC/USDT"))
  }

  @Test
  fun k1_liveAutoBuyCallsIsPairBlockedForNewEntry() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val liveCycle = vm.substringAfter("private suspend fun evaluateLiveSpotBotCycle")
      .ifBlank { vm }
    assertTrue(
      "Auto-BUY Live wajib memanggil isPairBlockedForNewEntry sebelum entry",
      liveCycle.contains("isPairBlockedForNewEntry"),
    )
    val alreadyOpenIdx = vm.indexOf("val alreadyOpen = liveOpenPositions.any")
    val blockedCallIdx = vm.indexOf("isPairBlockedForNewEntry")
    assertTrue("isPairBlockedForNewEntry harus ada di ViewModel", blockedCallIdx >= 0)
    if (alreadyOpenIdx >= 0) {
      assertTrue(
        "Guard pending/korup harus menggantikan cek alreadyOpen yang hanya melihat posisi terbuka",
        blockedCallIdx < vm.indexOf("LIVE_AUTO_BUY").takeIf { it >= 0 } ?: Int.MAX_VALUE,
      )
    }
  }

  // --- K3 ---

  @Test
  fun k3_liveAntriBuyRejectedWhileMakerGateOff() {
    assertFalse(MakerFirstLiveGate.ENABLED)
    val plan = AntriBuyPlanner.plan(
      AntriBuyPlanInput(
        zoneIndex = 0,
        price = 100.0,
        allocationPct = 40.0,
        freeQuote = 1_000.0,
        tickSize = 0.01,
        stepSize = 0.0001,
        minNotional = 5.0,
        simulation = false,
        makerGateEnabled = false,
        postOnlySupported = true,
        activeBuyLevels = 0,
      ),
    )
    assertTrue(plan is AntriBuyPlan.Rejected)
    val reason = (plan as AntriBuyPlan.Rejected).reason
    assertTrue(reason.contains("Live", ignoreCase = true) || reason.contains("maker", ignoreCase = true))
  }

  @Test
  fun k3_simulationAntriBuyStillAllowedWhenGateOff() {
    val plan = AntriBuyPlanner.plan(
      AntriBuyPlanInput(
        zoneIndex = 0,
        price = 100.0,
        allocationPct = 40.0,
        freeQuote = 1_000.0,
        tickSize = 0.01,
        stepSize = 0.0001,
        minNotional = 5.0,
        simulation = true,
        makerGateEnabled = false,
        postOnlySupported = true,
        activeBuyLevels = 0,
      ),
    )
    assertTrue(plan is AntriBuyPlan.Place)
    assertFalse((plan as AntriBuyPlan.Place).useLiveApi)
  }

  @Test
  fun k3_uiShowsMakerInactiveMessageInLiveWhenGateOff() {
    val ui = AntriBuyUiMapper.forLevel(
      zoneIndex = 0,
      pending = null,
      isLiveMode = true,
      quoteCurrency = "USDT",
      makerGateEnabled = false,
    )
    assertFalse(ui.isPending)
    assertTrue(ui.primaryLabel.contains("belum aktif", ignoreCase = true) || ui.primaryLabel.contains("Live", ignoreCase = true))
    assertTrue(ui.placementEnabled.not())
  }

  @Test
  fun k3_leftoverMakerPendingCancelledLocallyWithoutUncertainLock() {
    val maker = PendingOrder(
      clientOrderId = "maker-left-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 40.0,
      sentCoinQty = 0.4,
      isMaker = true,
      makerLevel = 0,
      status = PendingOrderStatus.PENDING_RECONCILE,
    )
    val marketPending = PendingOrder(
      clientOrderId = "mkt-1",
      exchange = Exchange.BINANCE,
      pair = "ETH/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 50.0,
      isMaker = false,
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(usdtAvailable = 1_000.0),
      pendingOrders = listOf(maker, marketPending),
      openPositions = listOf(livePosition()),
    )
    val released = PendingOrderReconciler.releaseLocalMakerPendingsWhenGateOff(
      state = state,
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      makerGateEnabled = false,
    )
    val leftover = released.pendingOrders.first { it.clientOrderId == "maker-left-1" }
    assertFalse(leftover.isActive)
    assertEquals(PendingOrderStatus.RECONCILED_NOT_FOUND, leftover.status)
    assertTrue(released.pendingOrders.any { it.clientOrderId == "mkt-1" && it.isActive })
    assertFalse(released.hasActivePendingOrder(Exchange.BINANCE, "BTC/USDT", side = "BUY"))
    assertEquals(50.0, released.reservedQuoteFor(Exchange.BINANCE, "USDT"), 0.0)
    val sellGate = MarketSellGate.decide(emptyList())
    assertTrue(sellGate.canSell)
  }

  @Test
  fun k3_viewModelRejectsLiveAntriAndCancelsLocallyWithoutLiveApi() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val place = vm.substringAfter("fun placeAntriBuyOrder(")
      .substringBefore("private suspend fun submitAntriBuyLimit")
    assertTrue(place.contains("MakerFirstLiveGate.ENABLED"))
    assertTrue(
      place.contains("belum aktif") || place.contains("LIVE_SPOT_TRADE_ONLY"),
    )
    val cancel = vm.substringAfter("fun cancelAntriBuyOrder(")
      .substringBefore("private fun formatPlainEditablePrice")
    assertTrue(cancel.contains("isMaker"))
    assertTrue(cancel.contains("MakerFirstLiveGate.ENABLED") || cancel.contains("releaseLocalMaker"))
    val activity = sequenceOf(
      File("src/main/java/com/example/MainActivity.kt"),
      File("app/src/main/java/com/example/MainActivity.kt"),
    ).first { it.isFile }.readText()
    assertTrue(
      "UI Live harus memakai mode eksekusi nyata, bukan hanya gate maker",
      activity.contains("LIVE_SPOT_TRADE_ONLY") && activity.contains("MakerFirstLiveGate.ENABLED"),
    )
  }

  // --- T1 ---

  private fun rewriteTo(baseUrl: String) = Interceptor { chain ->
    val req = chain.request()
    val target = baseUrl + req.url.encodedPath + (req.url.encodedQuery?.let { "?$it" } ?: "")
    chain.proceed(req.newBuilder().url(target).build())
  }

  private fun binanceNotFoundServer(): Pair<MockWebServer, LiveSpotTradingClient> {
    val server = MockWebServer()
    server.dispatcher = object : Dispatcher() {
      override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        return when {
          path.startsWith("/api/v3/time") -> MockResponse().setResponseCode(200)
            .addHeader("Content-Type", "application/json")
            .addHeader("Connection", "close")
            .setBody("""{"serverTime":1700000000000}""")
          path.startsWith("/api/v3/order") -> MockResponse().setResponseCode(400)
            .addHeader("Content-Type", "application/json")
            .addHeader("Connection", "close")
            .setBody("""{"code":-2013,"msg":"Order does not exist."}""")
          else -> MockResponse().setResponseCode(404)
        }
      }
    }
    server.start(InetAddress.getByName("127.0.0.1"), 0)
    val http = OkHttpClient.Builder()
      .addInterceptor(rewriteTo("http://127.0.0.1:${server.port}"))
      .build()
    return server to LiveSpotTradingClient(http)
  }

  private fun reconcileBinance(
    client: LiveSpotTradingClient,
    createdAtMillis: Long,
    nowMillis: Long,
  ) = runBlocking {
    client.reconcileOrderByClientId(
      credentials = ExchangeApiCredentials(Exchange.BINANCE, "test-key", "test-secret"),
      pair = "BTC/USDT",
      side = "BUY",
      clientOrderId = "cid-missing",
      quoteOrCoinQty = 100.0,
      referencePrice = 100.0,
      feePct = 0.1,
      taxPct = 0.0,
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      createdAtMillis = createdAtMillis,
      nowMillis = nowMillis,
    )
  }

  @Test
  fun t1_binanceMinus2013WithinGraceStaysUncertain() {
    val (server, client) = binanceNotFoundServer()
    try {
      val now = 1_000_000L
      val result = reconcileBinance(client, createdAtMillis = now - 2_000L, nowMillis = now)
      assertEquals(OrderReconcileOutcome.UNCERTAIN, result.outcome)
      assertFalse(result.countsAsPrivateApiError)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun t1_binanceMinus2013AfterGraceIsNotFound() {
    val (server, client) = binanceNotFoundServer()
    try {
      val now = 1_000_000L
      val result = reconcileBinance(
        client,
        createdAtMillis = now - LiveSpotTradingClient.BINANCE_ORDER_NOT_FOUND_GRACE_MS - 1L,
        nowMillis = now,
      )
      assertEquals(OrderReconcileOutcome.NOT_FOUND, result.outcome)
      assertFalse(result.countsAsPrivateApiError)
    } finally {
      server.shutdown()
    }
  }

  @Test
  fun t1_notFoundClearsPendingLock() {
    val pending = PendingOrder(
      clientOrderId = "cid-missing",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 100.0,
    )
    val afterGrace = pending.createdAtMillis + PendingOrderReconciler.NOT_FOUND_GRACE_PERIOD_MS + 1_000L
    var state = BotState(pendingOrders = listOf(pending))
    repeat(PendingOrderReconciler.REQUIRED_CONSECUTIVE_NOT_FOUND - 1) {
      state = PendingOrderReconciler.applyResult(
        state = state,
        clientOrderId = "cid-missing",
        result = OrderReconcileResult(OrderReconcileOutcome.NOT_FOUND, message = "Binance -2013"),
        engine = engine,
        settings = settings,
        nowMillis = afterGrace,
        historyConfirmedAbsent = true,
      )
      assertTrue(recovery.isPairBlockedForNewEntry(state, Exchange.BINANCE, "BTC/USDT"))
    }
    val after = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "cid-missing",
      result = OrderReconcileResult(OrderReconcileOutcome.NOT_FOUND, message = "Binance -2013"),
      engine = engine,
      settings = settings,
      nowMillis = afterGrace,
      historyConfirmedAbsent = true,
    )
    assertTrue(after.pendingOrders.none { it.clientOrderId == "cid-missing" && it.isActive })
    assertFalse(recovery.isPairBlockedForNewEntry(after, Exchange.BINANCE, "BTC/USDT"))
  }

  // --- T2 ---

  @Test
  fun t2_everyMarkPendingReconcilePassesSentAmount() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val helper = vm.substringAfter("private fun BotState.markPendingReconcile(")
      .substringBefore("fun onAppForegrounded")
    assertFalse(
      "Default 0.0 membuat reservasi/rekonsiliasi memakai qty 0",
      helper.contains("sentQuoteAmount: Double = 0.0") || helper.contains("sentCoinQty: Double = 0.0"),
    )
    val callRegex = Regex("""markPendingReconcile\((.*?)\)""", RegexOption.DOT_MATCHES_ALL)
    val calls = callRegex.findAll(vm).map { it.groupValues[1] }.filter { it.contains("clientOrderId") }.toList()
    assertTrue("Harus ada pemanggilan markPendingReconcile", calls.size >= 6)
    calls.forEach { args ->
      val isSell = args.contains("side = \"SELL\"")
      if (isSell) {
        assertTrue("SELL wajib sentCoinQty: $args", args.contains("sentCoinQty"))
      } else {
        assertTrue("BUY wajib sentQuoteAmount: $args", args.contains("sentQuoteAmount"))
      }
    }
  }

  @Test
  fun t2_zeroSentAmountWouldDropReservation() {
    val pending = PendingOrder(
      clientOrderId = "buy-0",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 0.0,
    )
    val state = BotState(
      wallets = VirtualWallets(usdtAvailable = 500.0),
      pendingOrders = listOf(pending),
    )
    assertEquals(0.0, state.reservedQuoteFor(Exchange.BINANCE, "USDT"), 0.0)
    val reserved = state.copy(
      pendingOrders = listOf(pending.copy(sentQuoteAmount = 120.0)),
    )
    assertEquals(120.0, reserved.reservedQuoteFor(Exchange.BINANCE, "USDT"), 0.0)
  }

  // --- T3 ---

  @Test
  fun t3_partialRemainderAddsCumulativeDeltaToOriginalPosition() {
    val first = buyFill("buy-partial-1", qty = 0.4, quote = 40.0, remaining = 60.0)
    val booked = engine.recordLiveBuyExecution(
      currentState = BotState(
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
        wallets = VirtualWallets(usdtAvailable = 1_000.0),
      ),
      result = first,
      strategy = com.example.model.ScalpingStrategy.MOMENTUM_IMPULSE,
      reasonText = "partial",
      settings = settings,
    )
    val positionId = booked.openPositions.single().id
    val remainder = PendingOrder(
      clientOrderId = "buy-partial-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 60.0,
      positionId = positionId,
      adoptedQty = 0.4,
      filledCoinQty = 0.4,
      filledQuoteAmount = 40.0,
    )
    val withPending = booked.copy(pendingOrders = listOf(remainder))
    val cumulative = buyFill("buy-partial-1", qty = 1.0, quote = 100.0, remaining = 0.0)
    val after = PendingOrderReconciler.applyResult(
      state = withPending,
      clientOrderId = "buy-partial-1",
      result = OrderReconcileResult(OrderReconcileOutcome.FILLED, cumulative, "filled"),
      engine = engine,
      settings = settings,
    )
    assertEquals(1, after.openPositions.size)
    assertEquals(positionId, after.openPositions.single().id)
    assertEquals(1.0, after.openPositions.single().acquiredCoinQty, 1e-9)
    assertEquals(100.0, after.openPositions.single().capitalAllocated, 1e-9)
    assertTrue(after.pendingOrders.none { it.clientOrderId == "buy-partial-1" && it.isActive })
  }

  @Test
  fun t3_replayOfSameCumulativeFillDoesNotDoubleQty() {
    val pos = livePosition(qty = 1.0, clientOrderId = "buy-partial-1")
    val remainder = PendingOrder(
      clientOrderId = "buy-partial-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 60.0,
      positionId = pos.id,
      adoptedQty = 1.0,
      filledCoinQty = 1.0,
      filledQuoteAmount = 100.0,
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      openPositions = listOf(pos),
      pendingOrders = listOf(remainder),
    )
    val after = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "buy-partial-1",
      result = OrderReconcileResult(
        OrderReconcileOutcome.FILLED,
        buyFill("buy-partial-1", qty = 1.0, quote = 100.0),
        "filled",
      ),
      engine = engine,
      settings = settings,
    )
    assertEquals(1.0, after.openPositions.single().acquiredCoinQty, 1e-9)
  }

  @Test
  fun t3_safetyOrderPartialRemainderAddsDeltaWithoutSecondTranche() {
    val pos = livePosition(id = "live-so-pos", qty = 1.5, clientOrderId = "entry-cid-1").copy(
      activeTranches = 2,
      capitalAllocated = 150.0,
      lastSafetyOrderClientOrderId = "so-partial-1",
    )
    val remainder = PendingOrder(
      clientOrderId = "so-partial-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 25.0,
      positionId = pos.id,
      adoptedQty = 0.5,
      filledCoinQty = 0.5,
      filledQuoteAmount = 50.0,
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      openPositions = listOf(pos),
      pendingOrders = listOf(remainder),
    )
    val after = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "so-partial-1",
      result = OrderReconcileResult(
        OrderReconcileOutcome.FILLED,
        buyFill("so-partial-1", qty = 0.8, quote = 75.0, orderId = "so-order-9"),
        "filled",
      ),
      engine = engine,
      settings = settings,
    )
    assertEquals(1, after.openPositions.size)
    assertEquals(2, after.openPositions.single().activeTranches)
    assertEquals(1.8, after.openPositions.single().acquiredCoinQty, 1e-9)
    assertEquals(175.0, after.openPositions.single().capitalAllocated, 1e-9)
  }

  @Test
  fun t3_viewModelStoresPositionIdAndAdoptedQtyOnPartialRemainder() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    assertTrue(vm.contains("adoptedQty"))
    assertTrue(vm.contains("remainingOpenQty > 0.0"))
  }

  // --- T5 ---

  @Test
  fun t5_remainderBelowStepSizeClosesPositionAsDust() {
    val after = engine.recordLiveSellExecution(
      currentState = BotState(
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
        wallets = VirtualWallets(usdtAvailable = 1_000.0),
        openPositions = listOf(livePosition(qty = 1.0)),
      ),
      positionId = "live-pos-1",
      result = LiveOrderExecutionResult(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        side = "SELL",
        orderId = "sell-dust-1",
        executedPrice = 110.0,
        executedCoinQty = 0.9994,
        quoteTotal = 0.9994 * 110.0,
        estimatedFee = 0.1,
        estimatedTax = 0.0,
        clientOrderId = "sell-dust-cid",
      ),
      actionLabel = "SELL",
      status = LogStatus.SUCCESS,
      stepSize = 0.001,
      minNotional = 5.0,
    )
    assertTrue(after.openPositions.none { it.id == "live-pos-1" })
    assertTrue(after.closedTrades.any { it.parentPositionId == "live-pos-1" && !it.isPartialSell })
  }

  @Test
  fun t5_remainderBelowMinNotionalClosesPositionAsDust() {
    val after = engine.recordLiveSellExecution(
      currentState = BotState(
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
        wallets = VirtualWallets(usdtAvailable = 1_000.0),
        openPositions = listOf(livePosition(qty = 1.0)),
      ),
      positionId = "live-pos-1",
      result = LiveOrderExecutionResult(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        side = "SELL",
        orderId = "sell-dust-2",
        executedPrice = 110.0,
        executedCoinQty = 0.97,
        quoteTotal = 0.97 * 110.0,
        estimatedFee = 0.1,
        estimatedTax = 0.0,
        clientOrderId = "sell-dust-cid-2",
      ),
      actionLabel = "SELL",
      status = LogStatus.SUCCESS,
      stepSize = 0.0001,
      minNotional = 5.0,
    )
    // remaining 0.03 * 110 = 3.3 < minNotional 5
    assertTrue(after.openPositions.none { it.id == "live-pos-1" })
  }

  @Test
  fun t5_sellableRemainderStaysOpenAsPartial() {
    val after = engine.recordLiveSellExecution(
      currentState = BotState(
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
        wallets = VirtualWallets(usdtAvailable = 1_000.0),
        openPositions = listOf(livePosition(qty = 1.0)),
      ),
      positionId = "live-pos-1",
      result = LiveOrderExecutionResult(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        side = "SELL",
        orderId = "sell-partial-1",
        executedPrice = 110.0,
        executedCoinQty = 0.6,
        quoteTotal = 66.0,
        estimatedFee = 0.1,
        estimatedTax = 0.0,
        clientOrderId = "sell-partial-cid",
      ),
      actionLabel = "SELL PARSIAL",
      status = LogStatus.WARNING,
      stepSize = 0.001,
      minNotional = 5.0,
    )
    assertEquals(1, after.openPositions.size)
    assertEquals(0.4, after.openPositions.single().acquiredCoinQty, 1e-9)
    assertEquals("PARTIAL_SELL_REMAINING", after.openPositions.single().lastSellGateStatus)
  }

  @Test
  fun invariantsRemainUnchanged() {
    assertFalse(MakerFirstLiveGate.ENABLED)
    assertEquals(listOf(40.0, 40.0, 20.0), AntriBuyPlanner.LEVEL_ALLOCATION_PCT)
    assertEquals(
      listOf(20, 20, 30, 30),
      com.example.data.bot.CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT.toList(),
    )
    assertEquals(0.80, com.example.data.bot.MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT, 0.0)
    assertEquals(1.5, com.example.data.bot.RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR, 0.0)
    assertEquals(
      com.example.model.MacroTimeframe.D1,
      com.example.data.BOT_MACRO_TIMEFRAME,
    )
  }
}
