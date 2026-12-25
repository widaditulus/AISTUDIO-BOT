package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
import com.example.data.bot.persistLiveSellOutcome
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.OrderReconcileOutcome
import com.example.data.network.OrderReconcileResult
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.LogStatus
import com.example.model.OpenPosition
import com.example.model.VirtualWallets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-A2: a booked partial SELL must never be booked twice by reconciliation. */
class SellPersistenceIdempotencyTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()
  private val posId = "live-pos-a2"

  private fun state(): BotState = BotState(
    executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
    isRunning = true,
    wallets = VirtualWallets(idrAvailable = 1_000_000.0),
    openPositions = listOf(
      OpenPosition(
        id = posId,
        exchange = Exchange.INDODAX,
        pair = "BTC/IDR",
        entryPrice = 100.0,
        currentPrice = 110.0,
        breakEvenPrice = 101.0,
        capitalAllocated = 100.0,
        acquiredCoinQty = 1.0,
        entryFeeAndTaxPaid = 1.0,
        roundTripFeeTaxPct = 0.6322,
        unrealizedNetPnlPercent = 0.0,
        unrealizedNetPnlValue = 0.0,
        openedAtLabel = "10:00",
        isLiveOrder = true,
      ),
    ),
  )

  private fun sellResult(qty: Double = 0.6): LiveOrderExecutionResult = LiveOrderExecutionResult(
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    side = "SELL",
    orderId = "sell-order-1",
    executedPrice = 110.0,
    executedCoinQty = qty,
    quoteTotal = qty * 110.0,
    estimatedFee = qty * 1.1,
    estimatedTax = 0.0,
    clientOrderId = "sell-client-1",
  )

  @Test
  fun partialSellSaveFailureThenReconcileFilled_booksExactlyOnce() = runBlocking {
    val result = sellResult()
    val recorded = engine.recordLiveSellExecution(state(), posId, result, "SELL PARSIAL", LogStatus.WARNING)
    val pnlOnce = recorded.liveStats.realizedNetPnlIdr
    assertEquals(1, recorded.closedTrades.size)

    val persisted = persistLiveSellOutcome(
      recordedState = recorded,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      positionId = posId,
      result = result,
      save = { false },
    )
    assertTrue(persisted.state.pendingOrders.single().alreadyBooked)

    val reconciled = PendingOrderReconciler.applyResult(
      state = persisted.state,
      clientOrderId = result.clientOrderId,
      result = OrderReconcileResult(OrderReconcileOutcome.FILLED, result, "filled"),
      engine = engine,
      settings = settings,
    )
    assertEquals(1, reconciled.closedTrades.size)
    assertEquals(pnlOnce, reconciled.liveStats.realizedNetPnlIdr, 1e-9)
  }

  @Test
  fun reconcileTwice_isNoOp() = runBlocking {
    val result = sellResult()
    val recorded = engine.recordLiveSellExecution(state(), posId, result, "SELL PARSIAL", LogStatus.WARNING)
    val persisted = persistLiveSellOutcome(recorded, Exchange.INDODAX, "BTC/IDR", posId, result, save = { false })
    val once = PendingOrderReconciler.applyResult(
      persisted.state,
      result.clientOrderId,
      OrderReconcileResult(OrderReconcileOutcome.FILLED, result, "filled"),
      engine,
      settings,
    )
    val twice = PendingOrderReconciler.applyResult(
      once,
      result.clientOrderId,
      OrderReconcileResult(OrderReconcileOutcome.FILLED, result, "filled"),
      engine,
      settings,
    )
    assertEquals(once, twice)
  }

  @Test
  fun soldGreaterThanHeld_marksQtyMismatchAndKeepsPosition() {
    val result = sellResult(qty = 1.2)
    val after = engine.recordLiveSellExecution(state(), posId, result, "SELL OVER", LogStatus.WARNING)
    val pos = after.openPositions.single()
    assertTrue(pos.qtyMismatch)
    assertTrue(pos.sellRetryExhausted)
    assertEquals("QTY_MISMATCH", pos.lastSellGateStatus)
    assertTrue(after.closedTrades.isEmpty())
    assertTrue(after.errorLogs.isNotEmpty())
  }
}
