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

/** WP-A4: BUY reconciliation matches order identity, never exchange+pair only. */
class OrderIdentityReconciliationTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  private fun position(
    id: String,
    pair: String,
    orderId: String,
    clientId: String,
  ) = OpenPosition(
    id = id,
    exchange = Exchange.BINANCE,
    pair = pair,
    entryPrice = 100.0,
    currentPrice = 100.0,
    breakEvenPrice = 101.0,
    capitalAllocated = 100.0,
    acquiredCoinQty = 1.0,
    entryFeeAndTaxPaid = 0.1,
    roundTripFeeTaxPct = 0.2,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "10:00",
    isLiveOrder = true,
    sourceOrderId = orderId,
    clientOrderId = clientId,
  )

  private fun pending(clientId: String, pair: String = "BTC/USDT") = PendingOrder(
    clientOrderId = clientId,
    exchange = Exchange.BINANCE,
    pair = pair,
    side = "BUY",
    createdAtMillis = 1L,
    sentQuoteAmount = 100.0,
  )

  private fun execution(orderId: String, clientId: String, pair: String = "BTC/USDT") =
    LiveOrderExecutionResult(
      exchange = Exchange.BINANCE,
      pair = pair,
      side = "BUY",
      orderId = orderId,
      executedPrice = 100.0,
      executedCoinQty = 1.0,
      quoteTotal = 100.0,
      estimatedFee = 0.1,
      estimatedTax = 0.0,
      clientOrderId = clientId,
    )

  private fun state(pos: OpenPosition, pendingOrder: PendingOrder) = BotState(
    executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
    wallets = VirtualWallets(usdtAvailable = 10_000.0),
    openPositions = listOf(pos),
    pendingOrders = listOf(pendingOrder),
  )

  @Test
  fun twoDifferentOrdersSamePair_areBothAdopted() {
    val state = state(
      position("live-order-1", "BTC/USDT", "order-1", "cid-1"),
      pending("cid-2"),
    )
    val after = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "cid-2",
      result = OrderReconcileResult(OrderReconcileOutcome.FILLED, execution("order-2", "cid-2"), "filled"),
      engine = engine,
      settings = settings,
    )
    assertEquals(2, after.openPositions.size)
    assertTrue(after.openPositions.any { it.sourceOrderId == "order-2" })
    assertTrue(after.openPositions.any { it.lastSellGateStatus == "RECONCILED_EXTRA_BUY" })
    assertTrue(after.pendingOrders.isEmpty())
  }

  @Test
  fun sameOrderReconciledTwice_isNoOp() {
    val state = state(
      position("live-order-1", "BTC/USDT", "order-1", "cid-1"),
      pending("cid-1"),
    )
    val result = OrderReconcileResult(OrderReconcileOutcome.FILLED, execution("order-1", "cid-1"), "filled")
    val once = PendingOrderReconciler.applyResult(state, "cid-1", result, engine, settings)
    val twice = PendingOrderReconciler.applyResult(once, "cid-1", result, engine, settings)
    assertEquals(1, once.openPositions.size)
    assertEquals(once, twice)
  }

  @Test
  fun clientOrderIdMatchesWhenOrderIdIsBlank() {
    // Same client id already exists on another pair: identity wins over pair matching.
    val state = state(
      position("live-eth", "ETH/USDT", "", "cid-x"),
      pending("cid-x", pair = "BTC/USDT"),
    )
    val after = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "cid-x",
      result = OrderReconcileResult(OrderReconcileOutcome.FILLED, execution("", "cid-x"), "filled"),
      engine = engine,
      settings = settings,
    )
    assertEquals(1, after.openPositions.size)
    assertTrue(after.pendingOrders.isEmpty())
  }
}
