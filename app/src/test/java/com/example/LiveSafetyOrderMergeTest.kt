package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.OrderReconcileOutcome
import com.example.data.network.OrderReconcileResult
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S3: merge only after a proven fill; replay by clientOrderId is a no-op. */
class LiveSafetyOrderMergeTest {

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
  )

  private fun state() = BotState(
    executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
    wallets = VirtualWallets(idrAvailable = 1_000_000.0),
    openPositions = listOf(position()),
  )

  private fun fill(clientId: String = "so-cid-1") = LiveOrderExecutionResult(
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    side = "BUY",
    orderId = "so-order-1",
    executedPrice = 90.0,
    executedCoinQty = 0.5,
    quoteTotal = 50.0,
    estimatedFee = 0.5,
    estimatedTax = 0.0,
    clientOrderId = clientId,
  )

  @Test
  fun safetyOrderFill_mergesTrancheAndLowersAverageEntry() {
    val after = engine.recordLiveSafetyOrderFill(
      currentState = state(),
      positionId = "live-so-pos",
      result = fill(),
      allocationPct = 20,
      settings = settings,
    )
    val pos = after.openPositions.single()
    assertEquals(2, pos.activeTranches)
    assertEquals(1.5, pos.acquiredCoinQty, 1e-9)
    assertEquals(150.0, pos.capitalAllocated, 1e-9)
    assertEquals("so-cid-1", pos.lastSafetyOrderClientOrderId)
    assertTrue(pos.entryPrice < 100.0)
    assertTrue(pos.lastSafetyOrderAtMillis > 0L)
  }

  @Test
  fun reconcileAlreadyBookedBuy_doesNotDoubleMerge() {
    val merged = engine.recordLiveSafetyOrderFill(
      currentState = state(),
      positionId = "live-so-pos",
      result = fill(),
      allocationPct = 20,
      settings = settings,
    )
    val withPending = merged.copy(
      pendingOrders = listOf(
        PendingOrder(
          clientOrderId = "so-cid-1",
          exchange = Exchange.INDODAX,
          pair = "BTC/IDR",
          side = "BUY",
          createdAtMillis = 1L,
          positionId = "live-so-pos",
          alreadyBooked = true,
        ),
      ),
    )
    val after = PendingOrderReconciler.applyResult(
      state = withPending,
      clientOrderId = "so-cid-1",
      result = OrderReconcileResult(OrderReconcileOutcome.FILLED, fill(), "filled"),
      engine = engine,
      settings = settings,
    )
    assertEquals(true, after.pendingOrders.isEmpty())
    assertEquals(merged.openPositions.single().acquiredCoinQty, after.openPositions.single().acquiredCoinQty, 1e-9)
    assertEquals(merged.openPositions.single().capitalAllocated, after.openPositions.single().capitalAllocated, 1e-9)
  }

  @Test
  fun safetyOrderReplay_isNoOp() {
    val once = engine.recordLiveSafetyOrderFill(
      currentState = state(),
      positionId = "live-so-pos",
      result = fill(),
      allocationPct = 20,
      settings = settings,
    )
    val twice = engine.recordLiveSafetyOrderFill(
      currentState = once,
      positionId = "live-so-pos",
      result = fill(),
      allocationPct = 20,
      settings = settings,
    )
    assertEquals(once, twice)
  }
}
