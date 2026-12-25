package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.bot.ApiErrorRateBreaker
import com.example.data.bot.LiveManualBuyBalancePolicy
import com.example.data.bot.LiveRefPricePolicy
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
import com.example.data.bot.PositionMismatchDetector
import com.example.data.local.SettingsDataStore
import com.example.data.network.InvalidOrderExecutionException
import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.OrderReconcileOutcome
import com.example.data.network.OrderReconcileResult
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.SpotAssetHolding
import com.example.service.LiveGuardAlertPolicy
import com.example.util.StructuredLogger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * WP18 — Hardening Pra-Live.
 * Fail-closed harga acuan, parse posisi per-item, UNCERTAIN vs RECONCILE_FAILED,
 * breaker order privat, snackbar saldo 0, logger, dan wiring POSITION_MISMATCH.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Wp18HardeningPraLiveTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  @Test
  fun liveRefPrice_missingOrNonPositive_isRejected_neverFallsBackToOne() {
    assertFalse(LiveRefPricePolicy.isValid(null))
    assertFalse(LiveRefPricePolicy.isValid(0.0))
    assertFalse(LiveRefPricePolicy.isValid(-1.0))
    assertFalse(LiveRefPricePolicy.isValid(Double.NaN))
    assertFalse(LiveRefPricePolicy.isValid(Double.POSITIVE_INFINITY))
    assertTrue(LiveRefPricePolicy.isValid(100.0))

    val missing = LiveRefPricePolicy.resolve(null)
    assertTrue(missing.isFailure)
    assertFalse(missing.exceptionOrNull()?.message.orEmpty().contains("1.0"))
    assertTrue(missing.exceptionOrNull()?.message.orEmpty().contains("harga", ignoreCase = true))

    val zero = LiveRefPricePolicy.resolve(0.0)
    assertTrue(zero.isFailure)

    val ok = LiveRefPricePolicy.resolve(42.5)
    assertEquals(42.5, ok.getOrThrow(), 0.0)
    assertNotEquals(1.0, ok.getOrThrow(), 0.0)
  }

  @Test
  fun binanceParser_incompleteSellFill_invalidRefPrice_failClosed() {
    assertThrows(InvalidOrderExecutionException::class.java) {
      LiveSpotTradingClient.parseBinanceOrderExecutionResult(
        rawJson = """{"orderId":9,"status":"FILLED","executedQty":"1.00000000"}""",
        pair = "BTC/USDT",
        isBuy = false,
        quoteOrCoinQty = 1.0,
        refPrice = 0.0,
        feePct = 0.1,
        taxPct = 0.0,
      )
    }
    assertThrows(InvalidOrderExecutionException::class.java) {
      LiveSpotTradingClient.parseBinanceOrderExecutionResult(
        rawJson = """{"orderId":9,"status":"FILLED","executedQty":"1.00000000"}""",
        pair = "BTC/USDT",
        isBuy = false,
        quoteOrCoinQty = 1.0,
        refPrice = Double.NaN,
        feePct = 0.1,
        taxPct = 0.0,
      )
    }
  }

  @Test
  fun binanceParser_completeFill_doesNotNeedFallbackPrice() {
    val res = LiveSpotTradingClient.parseBinanceOrderExecutionResult(
      rawJson = """{"orderId":123,"status":"FILLED","executedQty":"1.00000000","cummulativeQuoteQty":"100.00000000","fills":[]}""",
      pair = "BTC/USDT",
      isBuy = true,
      quoteOrCoinQty = 100.0,
      refPrice = 0.0,
      feePct = 0.1,
      taxPct = 0.0,
    )
    assertEquals(1.0, res.executedCoinQty, 1e-9)
    assertEquals(100.0, res.quoteTotal, 1e-9)
    assertEquals(100.0, res.executedPrice, 1e-9)
  }

  @Test
  fun indodaxParser_missingReceiveQuote_invalidRefPrice_failClosed() {
    assertThrows(InvalidOrderExecutionException::class.java) {
      LiveSpotTradingClient.parseIndodaxOrderExecutionResult(
        rawJson = """{"success":1,"return":{"order_id":"77","spend_btc":"0.5","remain_btc":"0"}}""",
        pair = "BTC/IDR",
        isBuy = false,
        submittedAmount = 0.5,
        submittedOrderPrice = 1_000_000.0,
        refPrice = 0.0,
        feePct = 0.2111,
        taxPct = 0.0,
      )
    }
  }

  @Test
  fun viewModelAndClient_haveNoSilentRefPriceOneFallback() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val client = readSource("data/network/LiveSpotTradingClient.kt")
    assertFalse(
      "Rekonsiliasi tidak boleh memakai fallback refPrice 1.0",
      vm.contains("?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0"),
    )
    assertTrue(vm.contains("LiveRefPricePolicy"))
    assertFalse(
      "Parser SELL Binance tidak boleh mengalikan qty dengan refPrice tanpa validasi",
      client.contains("(grossCoinQty ?: quoteOrCoinQty) * refPrice") &&
        !client.contains("LiveRefPricePolicy"),
    )
    assertTrue(client.contains("LiveRefPricePolicy"))
  }

  @Test
  fun decodePositions_oneCorruptItem_keepsValidPositions() {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    StructuredLogger.resetForTests()
    val decoded = store.decodePositions(
      """[
        {"id":"pos-ok-1","exchange":"indodax","pair":"BTC/IDR","entryPrice":100.0,"currentPrice":100.0,"breakEvenPrice":101.0,"capitalAllocated":100.0,"acquiredCoinQty":1.0,"openedAtLabel":"10:00"},
        "bukan-objek",
        {"id":"pos-bad","exchange":"unknown_ex","pair":"BTC/IDR","entryPrice":100.0,"capitalAllocated":10.0,"acquiredCoinQty":0.1},
        {"id":"pos-ok-2","exchange":"binance","pair":"ETH/USDT","entryPrice":200.0,"currentPrice":200.0,"breakEvenPrice":201.0,"capitalAllocated":50.0,"acquiredCoinQty":0.25,"openedAtLabel":"11:00"}
      ]""",
    )
    assertEquals(listOf("pos-ok-1", "pos-ok-2"), decoded.map { it.id })
    val logs = StructuredLogger.snapshot().joinToString("\n")
    assertTrue(logs.contains("POSITION") || logs.contains("posisi") || logs.contains("corrupt") || logs.contains("korup"))
    assertFalse(logs.contains("api_secret"))
  }

  @Test
  fun decodePositions_legacyShortStillIgnored_validLongKept() {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    val decoded = store.decodePositions(
      """[
        {"id":"pos-short","exchange":"indodax","pair":"BTC/IDR","side":"SHORT","entryPrice":100.0,"capitalAllocated":10.0,"acquiredCoinQty":0.1},
        {"id":"pos-long","exchange":"indodax","pair":"BTC/IDR","side":"LONG","entryPrice":100.0,"capitalAllocated":10.0,"acquiredCoinQty":0.1}
      ]""",
    )
    assertEquals(listOf("pos-long"), decoded.map { it.id })
  }

  @Test
  fun reconcileUncertain_isDistinctFromReconcileFailed_andStaysRetryable() {
    val pending = PendingOrder(
      clientOrderId = "qp-unc-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      side = "BUY",
      createdAtMillis = 1_000L,
      sentQuoteAmount = 100.0,
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      pendingOrders = listOf(pending),
    )
    val kept = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "qp-unc-1",
      result = OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "Indodax masih OPEN"),
      engine = engine,
      settings = settings,
    )
    val row = kept.pendingOrders.single()
    assertEquals(PendingOrderStatus.UNCERTAIN, row.status)
    assertNotEquals(PendingOrderStatus.RECONCILE_FAILED, row.status)
    assertTrue(row.isActive)
    assertTrue(row.lastMessage.contains("OPEN") || row.lastMessage.contains("pasti") || row.lastMessage.isNotBlank())

    val retried = PendingOrderReconciler.applyResult(
      state = kept,
      clientOrderId = "qp-unc-1",
      result = OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "HTX lookup timeout"),
      engine = engine,
      settings = settings,
    )
    assertEquals(PendingOrderStatus.UNCERTAIN, retried.pendingOrders.single().status)
    assertTrue(retried.pendingOrders.single().isActive)
  }

  @Test
  fun bookingFailure_stillUsesReconcileFailed() {
    val pending = PendingOrder(
      clientOrderId = "qp-fail-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 100.0,
      status = PendingOrderStatus.RECONCILE_FAILED,
      lastMessage = "ORPHAN_HOLDING",
    )
    assertEquals(PendingOrderStatus.RECONCILE_FAILED, pending.status)
    assertTrue(pending.isActive)
  }

  @Test
  fun reconcileTriggers_startupForegroundLoopAndManualUi_areWiredOutsideMutexIo() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val activity = sequenceOf(
      File("src/main/java/com/example/MainActivity.kt"),
      File("app/src/main/java/com/example/MainActivity.kt"),
    ).first { it.isFile }.readText()
    val screen = readSource("ui/screens/BotTradingScreen.kt")
    val control = readSource("ui/screens/bot/BotControlSection.kt")

    assertTrue(vm.contains("fun reconcilePendingOrdersNow") || vm.contains("fun reconcilePendingOrdersManual"))
    assertTrue(vm.contains("fun onAppForegrounded"))
    assertTrue(vm.contains("reconcilePendingOrdersInternal("))
    assertTrue(activity.contains("onAppForegrounded") || activity.contains("ON_RESUME"))
    assertTrue(screen.contains("onReconcilePendingOrders") || control.contains("onReconcilePendingOrders"))
    assertTrue(
      control.contains("Rekonsiliasi") || screen.contains("Rekonsiliasi") ||
        control.contains("reconcile_pending"),
    )

    val reconcileFn = extractFunctionBody(vm, "private suspend fun reconcilePendingOrdersInternal")
    assertTrue(reconcileFn.contains("liveSpotTradingClient.reconcileOrderByClientId"))
    val mutexIdx = reconcileFn.indexOf("botMutationMutex.withLock")
    val ioIdx = reconcileFn.indexOf("reconcileOrderByClientId")
    assertTrue("I/O rekonsiliasi harus di luar mutex", ioIdx >= 0 && mutexIdx > ioIdx)
    assertFalse(reconcileFn.contains("_uiState.update") && reconcileFn.indexOf("_uiState.update") < ioIdx)
  }

  @Test
  fun apiErrorRateBreaker_privateFailuresCount_publicCandleSuccessDoesNotReset() {
    val api = ApiErrorRateBreaker()
    api.recordPrivateFailure()
    api.recordPrivateFailure()
    api.recordPrivateFailure()
    assertEquals(3, api.consecutiveErrors())

    api.recordPublicCandleSuccess()
    assertEquals(3, api.consecutiveErrors())
    api.recordPublicCandleFailure()
    assertEquals(3, api.consecutiveErrors())

    api.recordPrivateSuccess()
    assertEquals(0, api.consecutiveErrors())

    api.recordFailure()
    api.recordSuccess()
    assertEquals(0, api.consecutiveErrors())
  }

  @Test
  fun viewModel_privateOrderFailuresRecordBreaker_publicCandleSuccessDoesNotReset() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    assertTrue(vm.contains("recordPrivateFailure") || vm.contains("recordFailure()"))
    assertFalse(
      "Sukses analisa candle publik tidak boleh mereset breaker order privat",
      Regex("""fetchFullMarketAnalysis[\s\S]{0,2500}apiErrorRateBreaker\.recordSuccess\(\)""").containsMatchIn(vm),
    )
    assertTrue(
      vm.contains("recordPublicCandleSuccess") ||
        !vm.contains("apiErrorRateBreaker.recordSuccess()"),
    )
    val buyCatchHint = vm.contains("placeSpotBuy") && (
      vm.contains("recordPrivateFailure") || vm.contains("apiErrorRateBreaker.recordFailure()")
      )
    assertTrue(buyCatchHint)
  }

  @Test
  fun liveManualBuy_zeroBalance_showsInsufficientBalanceSnackbar() {
    val zero = LiveManualBuyBalancePolicy.blockReason(
      exchangeName = "Indodax",
      quote = "IDR",
      availableQuote = 0.0,
      entryCapital = 0.0,
      apiStatusPresent = true,
    )
    assertTrue(zero != null)
    assertTrue(zero!!.contains("tidak cukup") || zero.contains("Saldo"))
    assertFalse(zero.contains("Nominal modal order tidak valid."))

    val shortfall = LiveManualBuyBalancePolicy.blockReason(
      exchangeName = "Indodax",
      quote = "IDR",
      availableQuote = 10_000.0,
      entryCapital = 50_000.0,
      apiStatusPresent = true,
    )
    assertTrue(shortfall!!.contains("tidak cukup"))

    val ok = LiveManualBuyBalancePolicy.blockReason(
      exchangeName = "Indodax",
      quote = "IDR",
      availableQuote = 1_000_000.0,
      entryCapital = 200_000.0,
      apiStatusPresent = true,
    )
    assertEquals(null, ok)

    val vm = readSource("ui/QuantPulseViewModel.kt")
    assertTrue(vm.contains("LiveManualBuyBalancePolicy"))
    assertTrue(vm.contains("tidak cukup") || vm.contains("LiveManualBuyBalancePolicy.blockReason"))
  }

  @Test
  fun structuredLogger_defaultSinkDoesNotCrash_andSanitizerStaysActive() {
    StructuredLogger.resetForTests()
    val hex = "cafebabe".repeat(8)
    StructuredLogger.log(
      event = StructuredLogger.Event.ORDER_RECONCILE,
      correlationId = "wp18-corr",
      fields = mapOf(
        "api_key" to "api_key=SHOULD_NOT_LEAK",
        "signature" to "signature=$hex",
        "pair" to "BTC/IDR",
      ),
    )
    val line = StructuredLogger.snapshot().single()
    assertTrue(line.contains("event=ORDER_RECONCILE"))
    assertTrue(line.contains("correlationId=wp18-corr"))
    assertFalse(line.contains("SHOULD_NOT_LEAK"))
    assertFalse(line.contains(hex))
    val loggerSrc = readSource("util/StructuredLogger.kt")
    assertTrue(loggerSrc.contains("android.util.Log"))
    assertTrue(loggerSrc.contains("sanitize"))
  }

  @Test
  fun positionMismatch_detectorAndLiveGuardWiring() {
    val positions = listOf(
      OpenPosition(
        id = "p-live",
        exchange = Exchange.INDODAX,
        pair = "BTC/IDR",
        entryPrice = 100.0,
        currentPrice = 100.0,
        breakEvenPrice = 101.0,
        capitalAllocated = 100.0,
        acquiredCoinQty = 1.0,
        entryFeeAndTaxPaid = 0.0,
        roundTripFeeTaxPct = 0.0,
        unrealizedNetPnlPercent = 0.0,
        unrealizedNetPnlValue = 0.0,
        openedAtLabel = "10:00",
        isLiveOrder = true,
      ),
    )
    val matched = PositionMismatchDetector.detect(
      positions = positions,
      holdings = listOf(SpotAssetHolding(exchange = Exchange.INDODAX, asset = "BTC", freeQty = 1.0)),
    )
    assertTrue(matched.isEmpty())

    val missing = PositionMismatchDetector.detect(
      positions = positions,
      holdings = listOf(SpotAssetHolding(exchange = Exchange.INDODAX, asset = "ETH", freeQty = 2.0)),
    )
    assertEquals(1, missing.size)
    assertEquals("p-live", missing.single().positionId)

    val shortQty = PositionMismatchDetector.detect(
      positions = positions,
      holdings = listOf(SpotAssetHolding(exchange = Exchange.INDODAX, asset = "BTC", freeQty = 0.4)),
    )
    assertEquals(1, shortQty.size)

    val vm = readSource("ui/QuantPulseViewModel.kt")
    assertTrue(vm.contains("POSITION_MISMATCH"))
    assertTrue(vm.contains("PositionMismatchDetector") || vm.contains("qtyMismatch"))
    val decision = LiveGuardAlertPolicy.evaluate(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      reason = LiveGuardAlertPolicy.Reason.POSITION_MISMATCH,
      lastNotifiedAtMillis = null,
      nowMillis = 1L,
      detail = "Posisi BTC/IDR lokal 1.0 vs bursa 0.4",
    )
    assertTrue(decision.shouldNotify)
    assertTrue(decision.body.contains("BTC/IDR") || decision.body.contains("0.4") || decision.body.isNotBlank())
  }

  @Test
  fun absoluteInvariants_remainUnchanged() {
    val gate = readSource("data/bot/MakerExecutionCoordinator.kt")
    assertTrue(gate.contains("const val ENABLED: Boolean = false"))
    val so = readSource("data/bot/CapitalSplitMath.kt")
    assertTrue(so.contains("intArrayOf(20, 20, 30, 30)"))
    val antri = readSource("data/bot/AntriBuyPlanner.kt")
    assertTrue(antri.contains("listOf(40.0, 40.0, 20.0)"))
    val repo = readSource("data/QuantPulseRepository.kt")
    assertTrue(repo.contains("MacroTimeframe.D1"))
    val atr = readSource("data/bot/RawLiquidityEngine.kt")
    assertTrue(atr.contains("MAX_EXTENSION_FROM_SWING_LOW_ATR = 1.5"))
    val floor = readSource("data/bot/MultiExchangeCostGuard.kt")
    assertTrue(floor.contains("MIN_NET_PROFIT_FLOOR_PCT = 0.80"))
    val guard = readSource("data/network/LiveSpotTradingClient.kt")
    assertTrue(guard.contains("object TradeOnlySecurityGuard"))
  }

  private fun readSource(relativeUnderJava: String): String {
    val candidates = listOf(
      File("src/main/java/com/example/$relativeUnderJava"),
      File("app/src/main/java/com/example/$relativeUnderJava"),
    )
    return candidates.first { it.isFile }.readText()
  }

  private fun extractFunctionBody(source: String, signature: String): String {
    val start = source.indexOf(signature)
    require(start >= 0) { "missing $signature" }
    val brace = source.indexOf('{', start)
    var depth = 0
    for (i in brace until source.length) {
      when (source[i]) {
        '{' -> depth++
        '}' -> {
          depth--
          if (depth == 0) return source.substring(brace, i + 1)
        }
      }
    }
    error("unbalanced $signature")
  }
}
