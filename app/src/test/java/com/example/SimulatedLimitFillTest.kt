package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S9a: simulated pending LIMIT BUY fills on touch with the SSOT maker fee. */
class SimulatedLimitFillTest {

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

  private fun base() = BotState(
    executionMode = BotExecutionMode.PAPER_SIMULATION,
    wallets = VirtualWallets(idrAvailable = 1_000.0),
    pendingOrders = listOf(pending("l1", 100.0, 100.0), pending("l2", 95.0, 100.0)),
  )

  @Test
  fun fillsOnTouchChargesMakerFeeAndKeepsDeeperLevel() {
    val out = PaperTradingBotEngine().evaluatePendingLimitBuys(
      state = base(),
      livePrices = mapOf(key to 99.0),
      settings = AppSettings(),
    )
    assertEquals(900.0, out.wallets.idrAvailable, 1e-6)
    assertEquals(1, out.openPositions.size)
    val pos = out.openPositions.single()
    val expectedFee = 100.0 * (AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR").makerBuyCostPct / 100.0)
    assertEquals(100.0, pos.capitalAllocated, 1e-6)
    assertEquals(expectedFee, pos.entryFeeAndTaxPaid, 1e-6)
    assertEquals((100.0 - expectedFee) / 100.0, pos.acquiredCoinQty, 1e-6)
    assertEquals(PendingOrderStatus.RECONCILED_FILLED, out.pendingOrders.single { it.clientOrderId == "l1" }.status)
    assertTrue(out.pendingOrders.single { it.clientOrderId == "l2" }.isActive)
  }

  @Test
  fun doesNotFillAboveLimit() {
    val out = PaperTradingBotEngine().evaluatePendingLimitBuys(
      state = base(),
      livePrices = mapOf(key to 101.0),
      settings = AppSettings(),
    )
    assertEquals(1_000.0, out.wallets.idrAvailable, 0.0)
    assertTrue(out.openPositions.isEmpty())
    assertTrue(out.pendingOrders.all { it.isActive })
  }

  @Test
  fun scaleInMergesTwoLevelsIntoOnePosition() {
    val out = PaperTradingBotEngine().evaluatePendingLimitBuys(
      state = base(),
      livePrices = mapOf(key to 94.0),
      settings = AppSettings(),
    )
    assertEquals(800.0, out.wallets.idrAvailable, 1e-6)
    assertEquals(1, out.openPositions.size)
    assertEquals(2, out.openPositions.single().activeTranches)
    assertTrue(out.pendingOrders.none { it.isActive })
  }
}
