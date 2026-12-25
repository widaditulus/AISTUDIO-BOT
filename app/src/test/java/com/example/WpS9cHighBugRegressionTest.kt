package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
import com.example.data.bot.canAffordSafetyOrder
import com.example.data.network.LiveOrderExecutionResult
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S9c: regression tests for the 3 HIGH bugs found in the WP-S9a/b audit. */
class WpS9cHighBugRegressionTest {

  private val key = "${Exchange.INDODAX.id}|BTC/IDR"

  private fun pending(id: String, limit: Double, quote: Double) = PendingOrder(
    clientOrderId = id,
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    side = "BUY",
    createdAtMillis = 1L,
    sentQuoteAmount = quote,
    sentCoinQty = quote / limit,
    limitPrice = limit,
    isMaker = true,
  )

  private fun livePosition() = OpenPosition(
    id = "pos-live-1",
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    entryPrice = 100.0,
    currentPrice = 100.0,
    breakEvenPrice = 100.2,
    capitalAllocated = 100.0,
    acquiredCoinQty = 1.0,
    entryFeeAndTaxPaid = 0.2,
    roundTripFeeTaxPct = 0.6322,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "10:00",
    isLiveOrder = true,
    activeTranches = 1,
    maxTranches = 4,
    trancheCapitalPctUsed = 20,
  )

  private fun fill(id: String, coin: Double = 1.0, quote: Double = 100.0) = LiveOrderExecutionResult(
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    side = "BUY",
    orderId = "oid-$id",
    executedPrice = quote / coin,
    executedCoinQty = coin,
    quoteTotal = quote,
    estimatedFee = 0.1,
    estimatedTax = 0.0,
    clientOrderId = id,
    isMaker = true,
  )

  @Test
  fun simulatedFill_whenWalletFullyReserved40_40_20_fillsAllThreeLevels() {
    val state = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      wallets = VirtualWallets(idrAvailable = 100.0),
      pendingOrders = listOf(
        pending("l1", 100.0, 40.0),
        pending("l2", 95.0, 40.0),
        pending("l3", 90.0, 20.0),
      ),
    )

    val out = PaperTradingBotEngine().evaluatePendingLimitBuys(
      state = state,
      livePrices = mapOf(key to 89.0),
      settings = AppSettings(),
    )

    assertEquals("Seluruh saldo terpakai oleh 3 level", 0.0, out.wallets.idrAvailable, 1e-6)
    assertEquals(1, out.openPositions.size)
    assertEquals(3, out.openPositions.single().activeTranches)
    assertTrue(out.pendingOrders.none { it.isActive })
  }

  @Test
  fun safetyOrder_blockedByManualAntriBuyReservation() {
    val reserved = BotState(
      wallets = VirtualWallets(idrAvailable = 100.0),
      pendingOrders = listOf(pending("m1", 100.0, 100.0)),
    )
    assertFalse(canAffordSafetyOrder(reserved, Exchange.INDODAX, "IDR", 50.0))
    assertTrue(canAffordSafetyOrder(BotState(wallets = VirtualWallets(idrAvailable = 100.0)), Exchange.INDODAX, "IDR", 50.0))
    assertFalse(canAffordSafetyOrder(reserved, Exchange.INDODAX, "IDR", 0.0))
  }

  @Test
  fun applyAntriBuyFill_whenMaxTranchesReached_doesNotSilentlyDropFill() {
    val engine = PaperTradingBotEngine()
    val maxed = livePosition().copy(activeTranches = 4, maxTranches = 4)
    val base = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(idrAvailable = 1_000.0),
      openPositions = listOf(maxed),
      pendingOrders = listOf(pending("l2", 100.0, 100.0)),
    )

    val after = PendingOrderReconciler.applyAntriBuyFill(
      state = base,
      clientOrderId = "l2",
      result = fill("l2"),
      allocationPct = 40,
      settings = AppSettings(),
      engine = engine,
    )

    val tracked = after.pendingOrders.single { it.clientOrderId == "l2" }
    val standalone = after.openPositions.firstOrNull { it.id != maxed.id }
    assertFalse(
      "Pending tidak boleh FILLED tanpa koin dibukukan",
      tracked.status == PendingOrderStatus.RECONCILED_FILLED && standalone == null,
    )
    assertTrue(
      "Koin/fee fill harus tetap tercatat (posisi baru atau status unresolved)",
      standalone != null || tracked.status == PendingOrderStatus.RECONCILE_FAILED,
    )
    if (standalone != null) {
      assertEquals(1.0, standalone.acquiredCoinQty, 1e-9)
    }
  }
}
