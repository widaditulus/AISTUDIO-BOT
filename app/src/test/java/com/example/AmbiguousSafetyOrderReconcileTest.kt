package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
import com.example.data.local.SettingsDataStore
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.OrderReconcileOutcome
import com.example.data.network.OrderReconcileResult
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.VirtualWallets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AmbiguousSafetyOrderReconcileTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  private fun position() = OpenPosition(
    id = "live-so-pos",
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    entryPrice = 100.0,
    currentPrice = 95.0,
    breakEvenPrice = 101.0,
    capitalAllocated = 100.0,
    acquiredCoinQty = 1.0,
    entryFeeAndTaxPaid = 1.0,
    roundTripFeeTaxPct = 0.6322,
    unrealizedNetPnlPercent = -1.0,
    unrealizedNetPnlValue = -1.0,
    openedAtLabel = "10:00",
    isLiveOrder = true,
    activeTranches = 1,
    maxTranches = 4,
    trancheCapitalPctUsed = 20,
    clientOrderId = "entry-cid-1",
    sourceOrderId = "entry-order-1",
  )

  private fun soFill() = LiveOrderExecutionResult(
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    side = "BUY",
    orderId = "so-order-9",
    executedPrice = 90.0,
    executedCoinQty = 0.5,
    quoteTotal = 50.0,
    estimatedFee = 0.4,
    estimatedTax = 0.1,
    clientOrderId = "so-amb-1",
  )

  @Test
  fun ambiguousSafetyOrder_recordsTargetPositionId() {
    val pending = PendingOrderReconciler.pendingSafetyOrder(
      clientOrderId = "so-amb-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      positionId = "live-so-pos",
      sentQuoteAmount = 50.0,
      createdAtMillis = 10L,
    )
    assertEquals("live-so-pos", pending.positionId)
    assertEquals("BUY", pending.side)
    assertEquals(PendingOrderStatus.PENDING_RECONCILE, pending.status)
    assertEquals(50.0, pending.sentQuoteAmount, 0.0)
  }

  @Test
  fun filledSafetyOrderReconcile_updatesOriginalPositionWithoutDuplicate() {
    val pending = PendingOrderReconciler.pendingSafetyOrder(
      clientOrderId = "so-amb-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      positionId = "live-so-pos",
      sentQuoteAmount = 50.0,
      createdAtMillis = 10L,
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(idrAvailable = 1_000_000.0),
      openPositions = listOf(position()),
      pendingOrders = listOf(pending),
    )
    val after = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "so-amb-1",
      result = OrderReconcileResult(OrderReconcileOutcome.FILLED, soFill(), "filled"),
      engine = engine,
      settings = settings,
    )
    assertEquals(1, after.openPositions.size)
    val pos = after.openPositions.single()
    assertEquals("live-so-pos", pos.id)
    assertEquals(2, pos.activeTranches)
    assertEquals(1.5, pos.acquiredCoinQty, 1e-9)
    assertEquals(150.0, pos.capitalAllocated, 1e-9)
    assertEquals(1.5, pos.entryFeeAndTaxPaid, 1e-9)
    assertEquals("so-amb-1", pos.lastSafetyOrderClientOrderId)
    assertTrue(pos.entryPrice < 100.0)
    assertTrue(after.pendingOrders.none { it.clientOrderId == "so-amb-1" && it.isActive })
  }

  @Test
  fun filledSafetyOrderReconcile_replayDoesNotIncrementTwice() {
    val pending = PendingOrderReconciler.pendingSafetyOrder(
      clientOrderId = "so-amb-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      positionId = "live-so-pos",
      sentQuoteAmount = 50.0,
      createdAtMillis = 10L,
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      openPositions = listOf(position()),
      pendingOrders = listOf(pending),
    )
    val once = PendingOrderReconciler.applyResult(
      state,
      "so-amb-1",
      OrderReconcileResult(OrderReconcileOutcome.FILLED, soFill(), "filled"),
      engine,
      settings,
    )
    val replayPending = once.copy(pendingOrders = listOf(pending))
    val twice = PendingOrderReconciler.applyResult(
      replayPending,
      "so-amb-1",
      OrderReconcileResult(OrderReconcileOutcome.FILLED, soFill(), "filled"),
      engine,
      settings,
    )
    assertEquals(1, twice.openPositions.size)
    assertEquals(2, twice.openPositions.single().activeTranches)
    assertEquals(1.5, twice.openPositions.single().acquiredCoinQty, 1e-9)
  }

  @Test
  fun safetyOrderPending_survivesDataStoreRoundTrip() = runBlocking {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    val pending = PendingOrderReconciler.pendingSafetyOrder(
      clientOrderId = "so-amb-persist",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      positionId = "live-so-pos",
      sentQuoteAmount = 75_000.0,
      createdAtMillis = 99L,
    )
    store.saveBotState(
      BotState(
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
        openPositions = listOf(position()),
        pendingOrders = listOf(pending),
      ),
    )
    val loaded = store.appDataFlow.first().botState.pendingOrders.single()
    assertEquals("so-amb-persist", loaded.clientOrderId)
    assertEquals("live-so-pos", loaded.positionId)
    assertEquals(75_000.0, loaded.sentQuoteAmount, 0.0)
    Unit
  }

  @Test
  fun viewModel_ambiguousSafetyOrderPassesPositionId() {
    val source = sequenceOf(
      File("src/main/java/com/example/ui/QuantPulseViewModel.kt"),
      File("app/src/main/java/com/example/ui/QuantPulseViewModel.kt"),
    ).first { it.isFile }.readText()
    val soFnStart = source.indexOf("private suspend fun executeLiveSafetyOrderIfEligible")
    assertTrue(soFnStart >= 0)
    val soFn = source.substring(soFnStart, source.indexOf("fun triggerManualPaperBuyOnLivePrice", soFnStart))
    assertTrue(soFn.contains("pendingSafetyOrder") || soFn.contains("positionId = pos.id"))
    assertTrue(soFn.contains("AmbiguousOrderException"))
  }
}
