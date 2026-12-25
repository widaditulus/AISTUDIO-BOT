package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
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
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S9a: up to 3 manual BUY limit levels per pair, merged on fill, never cancelled together. */
class AntriBuyMultiLevelTest {

  private fun pending(id: String, quote: Double, side: String = "BUY", isMaker: Boolean = true) = PendingOrder(
    clientOrderId = id,
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    side = side,
    createdAtMillis = 1L,
    sentQuoteAmount = quote,
    sentCoinQty = quote / 100.0,
    isMaker = isMaker,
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
  fun threeLevelsAcceptedAndFourthRejected() {
    val wallet = BotState(wallets = VirtualWallets(idrAvailable = 1_000.0))
    val one = PendingOrderReconciler.markPending(wallet, pending("l1", 100.0))
    val two = PendingOrderReconciler.markPending(one, pending("l2", 100.0))
    val three = PendingOrderReconciler.markPending(two, pending("l3", 100.0))
    val four = PendingOrderReconciler.markPending(three, pending("l4", 100.0))

    assertEquals(3, three.pendingOrders.count { it.isActive })
    assertEquals(3, four.pendingOrders.count { it.isActive })
    assertTrue(four.executionLogs.any { it.action == "PENDING_ORDER_LOCK" })
  }

  @Test
  fun levelRejectedWhenReservedQuoteExceedsAvailableBalance() {
    val wallet = BotState(wallets = VirtualWallets(idrAvailable = 150.0))
    val one = PendingOrderReconciler.markPending(wallet, pending("l1", 100.0))
    val two = PendingOrderReconciler.markPending(one, pending("l2", 100.0))
    assertEquals(1, two.pendingOrders.count { it.isActive })
  }

  @Test
  fun sellLockStaysStrict() {
    val base = PendingOrderReconciler.markPending(BotState(), pending("s1", 0.0, side = "SELL"))
    val second = PendingOrderReconciler.markPending(base, pending("s2", 0.0, side = "SELL"))
    assertEquals(1, second.pendingOrders.count { it.isActive && it.side == "SELL" })
  }

  @Test
  fun outOfOrderFillsMergeIntoOnePositionAndKeepLevel3Pending() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val base = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(idrAvailable = 1_000.0),
      openPositions = listOf(livePosition()),
      pendingOrders = listOf(pending("l1", 100.0), pending("l2", 100.0), pending("l3", 100.0)),
    )

    val afterLevel2 = PendingOrderReconciler.applyAntriBuyFill(
      state = base,
      clientOrderId = "l2",
      result = fill("l2"),
      allocationPct = 40,
      settings = settings,
      engine = engine,
    )
    val pos = afterLevel2.openPositions.single()
    assertEquals(1, afterLevel2.openPositions.size)
    assertEquals(2.0, pos.acquiredCoinQty, 1e-9)
    assertEquals("l2", pos.lastSafetyOrderClientOrderId)
    assertTrue(afterLevel2.pendingOrders.any { it.clientOrderId == "l3" && it.isActive })
    assertEquals(PendingOrderStatus.RECONCILED_FILLED, afterLevel2.pendingOrders.single { it.clientOrderId == "l2" }.status)

    val afterLevel1 = PendingOrderReconciler.applyAntriBuyFill(
      state = afterLevel2,
      clientOrderId = "l1",
      result = fill("l1"),
      allocationPct = 40,
      settings = settings,
      engine = engine,
    )
    assertEquals(1, afterLevel1.openPositions.size)
    assertEquals(3.0, afterLevel1.openPositions.single().acquiredCoinQty, 1e-9)
  }

  @Test
  fun fillIsIdempotent() {
    val engine = PaperTradingBotEngine()
    val base = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(idrAvailable = 1_000.0),
      openPositions = listOf(livePosition()),
      pendingOrders = listOf(pending("l1", 100.0)),
    )
    val once = PendingOrderReconciler.applyAntriBuyFill(base, "l1", fill("l1"), 40, AppSettings(), engine)
    val twice = PendingOrderReconciler.applyAntriBuyFill(once, "l1", fill("l1"), 40, AppSettings(), engine)
    assertEquals(once, twice)
  }

  @Test
  fun cancellingLevel2KeepsLevel3() {
    val base = PendingOrderReconciler.markPending(
      PendingOrderReconciler.markPending(
        BotState(wallets = VirtualWallets(idrAvailable = 1_000.0)),
        pending("l2", 100.0),
      ),
      pending("l3", 100.0),
    )
    val afterCancel = PendingOrderReconciler.applyCancelConfirmed(base, "l2", 0.0, 0.0, isMaker = true)
    assertTrue(afterCancel.pendingOrders.single { it.clientOrderId == "l3" }.isActive)
  }
}
