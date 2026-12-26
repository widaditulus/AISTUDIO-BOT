package com.example

import com.example.data.bot.BotEntryGuard
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
import com.example.data.bot.PositionRecoveryManager
import com.example.data.bot.persistLiveOrderState
import com.example.data.network.AllowedTradeOnlyAction
import com.example.data.network.AmbiguousOrderException
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.OrderReconcileOutcome
import com.example.data.network.OrderReconcileResult
import com.example.data.network.TradeOnlySecurityGuard
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.ExternalTradeRecord
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.SpotAssetHolding
import com.example.model.VirtualWallets
import java.math.BigDecimal
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-1: durable PENDING_RECONCILE, pair blocking, idempotent adoption and orphan detection. */
class PendingOrderReconciliationTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  private fun pendingBuy() = PendingOrder(
    clientOrderId = "qp-pending-1",
    exchange = Exchange.BINANCE,
    pair = "BTC/USDT",
    side = "BUY",
    createdAtMillis = 1_000L,
    sentQuoteAmount = 100.0,
  )

  @Test
  fun pendingOrder_blocksEntryUntilReconciled() {
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(usdtAvailable = 1_000.0),
      pendingOrders = listOf(pendingBuy()),
    )
    val reason = BotEntryGuard.manualBuyBlockReason(state, Exchange.BINANCE, "BTC/USDT", isLive = true)
    assertNotNull(reason)
    assertTrue(reason!!.contains("PENDING_RECONCILE"))
  }

  @Test
  fun pendingSell_blocksExitEvaluation() {
    val base = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(idrAvailable = 10_000_000.0, idrInitialCapital = 10_000_000.0),
    )
    val opened = engine.openVirtualLongPosition(
      currentState = base,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000.0,
      capital = 1_000_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
      enforceWalletBalance = true,
    )
    val pos = opened.openPositions.single()
    val blocked = opened.copy(
      pendingOrders = listOf(
        PendingOrder(
          clientOrderId = "qp-sell-1",
          exchange = Exchange.INDODAX,
          pair = "BTC/IDR",
          side = "SELL",
          createdAtMillis = 1L,
          positionId = pos.id,
        ),
      ),
    )
    val (after, _) = engine.evaluatePaperExitsOnly(
      currentState = blocked,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 2_000_000.0),
      settings = settings,
    )
    assertEquals(1, after.openPositions.size)
    assertTrue(after.closedTrades.isEmpty())
  }

  @Test
  fun reconcileFilled_createsExactlyOnePosition_idempotent() {
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(usdtAvailable = 10_000.0, usdtInitialCapital = 10_000.0),
      pendingOrders = listOf(pendingBuy()),
    )
    val execution = LiveOrderExecutionResult(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      orderId = "ord-1",
      executedPrice = 100.0,
      executedCoinQty = 1.0,
      quoteTotal = 100.0,
      estimatedFee = 0.1,
      estimatedTax = 0.0,
    )
    val outcome = OrderReconcileResult(OrderReconcileOutcome.FILLED, execution, "filled")
    val once = PendingOrderReconciler.applyResult(state, "qp-pending-1", outcome, engine, settings)
    val twice = PendingOrderReconciler.applyResult(once, "qp-pending-1", outcome, engine, settings)

    assertEquals(1, once.openPositions.size)
    assertTrue(once.pendingOrders.isEmpty())
    assertEquals(once, twice)
  }

  @Test
  fun reconcileNotFound_unblocksPair() {
    val pending = pendingBuy()
    val afterGraceMs = pending.createdAtMillis + PendingOrderReconciler.NOT_FOUND_GRACE_PERIOD_MS + 1_000L
    var state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      pendingOrders = listOf(pending),
    )
    // First two NOT_FOUND responses must keep the pair blocked (T2).
    repeat(PendingOrderReconciler.REQUIRED_CONSECUTIVE_NOT_FOUND - 1) {
      state = PendingOrderReconciler.applyResult(
        state = state,
        clientOrderId = "qp-pending-1",
        result = OrderReconcileResult(OrderReconcileOutcome.NOT_FOUND, message = "not found"),
        engine = engine,
        settings = settings,
        nowMillis = afterGraceMs,
        historyConfirmedAbsent = true,
      )
      assertTrue(state.pendingOrders.any { it.isActive })
    }
    val cleared = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "qp-pending-1",
      result = OrderReconcileResult(OrderReconcileOutcome.NOT_FOUND, message = "not found"),
      engine = engine,
      settings = settings,
      nowMillis = afterGraceMs,
      historyConfirmedAbsent = true,
    )
    assertTrue(cleared.pendingOrders.isEmpty())
    assertEquals(
      null,
      BotEntryGuard.manualBuyBlockReason(cleared, Exchange.BINANCE, "BTC/USDT", isLive = true),
    )
  }

  @Test
  fun reconcileUncertain_keepsPairBlocked() {
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      pendingOrders = listOf(pendingBuy()),
    )
    val kept = PendingOrderReconciler.applyResult(
      state = state,
      clientOrderId = "qp-pending-1",
      result = OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "network"),
      engine = engine,
      settings = settings,
    )
    assertEquals(1, kept.pendingOrders.size)
    assertNotNull(BotEntryGuard.manualBuyBlockReason(kept, Exchange.BINANCE, "BTC/USDT", isLive = true))
  }

  @Test
  fun guard_allowsApprovedReadOnlyOrderLookups_andRejectsOtherPaths() {
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.huobi.pro/v1/order/orders/getClientOrder",
      AllowedTradeOnlyAction.READ_SPOT_BALANCE,
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://indodax.com/tapi",
      AllowedTradeOnlyAction.READ_SPOT_BALANCE,
      indodaxMethod = "getOrderByClientOrderId",
    )
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.huobi.pro/v1/order/orders/submitcancel",
        AllowedTradeOnlyAction.READ_SPOT_BALANCE,
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://indodax.com/tapi",
        AllowedTradeOnlyAction.READ_SPOT_BALANCE,
        indodaxMethod = "cancelOrder",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.huobi.pro.evil.example/v1/order/orders/getClientOrder",
        AllowedTradeOnlyAction.READ_SPOT_BALANCE,
      )
    }
  }

  @Test
  fun orphanHolding_isDetectedAndNeverAutoSold() {
    val recovery = PositionRecoveryManager()
    val holdings = listOf(
      SpotAssetHolding(exchange = Exchange.INDODAX, asset = "SOL", freeQty = 2.0),
    )
    val orphans = recovery.detectOrphanHoldings(holdings, positions = emptyList())
    assertEquals(1, orphans.size)
    assertEquals("SOL", orphans.single().asset)
    assertEquals(2.0, orphans.single().quantity, 0.0)

    val withPosition = recovery.detectOrphanHoldings(
      holdings,
      positions = listOf(
        com.example.model.OpenPosition(
          id = "p1",
          exchange = Exchange.INDODAX,
          pair = "SOL/IDR",
          entryPrice = 1.0,
          currentPrice = 1.0,
          breakEvenPrice = 1.0,
          capitalAllocated = 1.0,
          acquiredCoinQty = 1.0,
          entryFeeAndTaxPaid = 0.0,
          roundTripFeeTaxPct = 0.0,
          unrealizedNetPnlPercent = 0.0,
          unrealizedNetPnlValue = 0.0,
          openedAtLabel = "10:00",
        ),
      ),
    )
    assertTrue(withPosition.isEmpty())
  }

  @Test
  fun successfulOrderWithSaveFailure_isQueuedForRecovery() = runBlocking {
    val state = BotState(executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY)
    var attempts = 0
    val res = persistLiveOrderState(
      state = state,
      pendingOrder = pendingBuy().copy(clientOrderId = "qp-save-fail"),
      maxAttempts = 2,
      save = {
        attempts += 1
        false
      },
    )
    // Two save attempts for the order state + one best-effort attempt for the recovery queue.
    assertEquals(3, attempts)
    assertFalse(res.saved)
    assertTrue(res.recoveryQueued)
    assertEquals(1, res.state.pendingOrders.size)
    assertEquals(
      com.example.model.PendingOrderStatus.RECONCILE_FAILED,
      res.state.pendingOrders.single().status,
    )
  }

  @Test
  fun successfulSave_doesNotQueueRecovery() = runBlocking {
    val res = persistLiveOrderState(
      state = BotState(executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY),
      pendingOrder = pendingBuy(),
      save = { true },
    )
    assertTrue(res.saved)
    assertFalse(res.recoveryQueued)
    assertTrue(res.state.pendingOrders.isEmpty())
  }

  @Test
  fun sellSuccessWithSaveFailure_queuesSellPending_andBlocksSecondSell() = runBlocking {
    val livePos = com.example.model.OpenPosition(
      id = "live-pos-sell",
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
      minProfitableExitPrice = 101.0,
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      isRunning = true,
      wallets = VirtualWallets(idrAvailable = 1_000_000.0),
      openPositions = listOf(livePos),
    )
    val sellResult = LiveOrderExecutionResult(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      side = "SELL",
      orderId = "sell-1",
      executedPrice = 110.0,
      executedCoinQty = 0.6,
      quoteTotal = 66.0,
      estimatedFee = 0.66,
      estimatedTax = 0.0,
      clientOrderId = "qp-sell-persist",
    )
    val recorded = engine.recordLiveSellExecution(
      currentState = state,
      positionId = livePos.id,
      result = sellResult,
      actionLabel = "SELL PARSIAL",
      status = com.example.model.LogStatus.WARNING,
    )
    val persisted = persistLiveOrderState(
      state = recorded,
      pendingOrder = PendingOrder(
        clientOrderId = sellResult.clientOrderId,
        exchange = Exchange.INDODAX,
        pair = "BTC/IDR",
        side = "SELL",
        createdAtMillis = 1L,
        sentCoinQty = 0.6,
        positionId = livePos.id,
      ),
      maxAttempts = 1,
      save = { false },
    )

    assertFalse(persisted.saved)
    assertEquals("SELL", persisted.state.pendingOrders.single().side)
    assertEquals(livePos.id, persisted.state.pendingOrders.single().positionId)
    assertTrue(persisted.state.hasActivePendingOrder(Exchange.INDODAX, "BTC/IDR", "SELL"))

    val exits = engine.findLiveExitCandidates(
      botState = persisted.state,
      settings = settings,
      bestBidAskByKey = mapOf("indodax|BTC/IDR" to (120.0 to 121.0)),
    )
    assertTrue("pending SELL must block the next sell", exits.isEmpty())
  }

  @Test
  fun ambiguousExceptionsCarryClientOrderIdForAllExchanges() {
    listOf(Exchange.BINANCE, Exchange.INDODAX, Exchange.HTX).forEach { ex ->
      val err = AmbiguousOrderException(ex, "BTC/USDT", "qp-client-123")
      assertEquals("qp-client-123", err.clientOrderId)
      assertEquals(ex, err.exchange)
      assertEquals("BTC/USDT", err.pair)
    }
  }

  @Test
  fun reconcileSubmittingOrder_buyAndSell_idempotentWithoutDuplicates() {
    val submittingBuy = PendingOrder(
      clientOrderId = "qp-sub-buy-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1_000L,
      sentQuoteAmount = 100.0,
      status = PendingOrderStatus.SUBMITTING,
    )
    val buyExec = LiveOrderExecutionResult(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      orderId = "ex-buy-1",
      executedPrice = 100.0,
      executedCoinQty = 1.0,
      quoteTotal = 100.0,
      estimatedFee = 0.1,
      estimatedTax = 0.0,
      clientOrderId = "qp-sub-buy-1",
    )
    val buyStart = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(usdtAvailable = 1_000.0, usdtInitialCapital = 1_000.0),
      pendingOrders = listOf(submittingBuy),
    )
    val buyResult = OrderReconcileResult(OrderReconcileOutcome.FILLED, buyExec, "filled")
    val afterBuyOnce = PendingOrderReconciler.applyResult(buyStart, "qp-sub-buy-1", buyResult, engine, settings)
    val afterBuyTwice = PendingOrderReconciler.applyResult(afterBuyOnce, "qp-sub-buy-1", buyResult, engine, settings)

    assertEquals(1, afterBuyOnce.openPositions.size)
    assertTrue(afterBuyOnce.pendingOrders.isEmpty())
    assertEquals(afterBuyOnce, afterBuyTwice)

    val livePos = afterBuyOnce.openPositions.single()
    val submittingSell = PendingOrder(
      clientOrderId = "qp-sub-sell-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "SELL",
      createdAtMillis = 2_000L,
      sentCoinQty = 1.0,
      positionId = livePos.id,
      status = PendingOrderStatus.SUBMITTING,
    )
    val sellExec = LiveOrderExecutionResult(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "SELL",
      orderId = "ex-sell-1",
      executedPrice = 110.0,
      executedCoinQty = 1.0,
      quoteTotal = 110.0,
      estimatedFee = 0.11,
      estimatedTax = 0.0,
      clientOrderId = "qp-sub-sell-1",
    )
    val sellStart = afterBuyOnce.copy(pendingOrders = listOf(submittingSell))
    val sellResult = OrderReconcileResult(OrderReconcileOutcome.FILLED, sellExec, "filled")
    val afterSellOnce = PendingOrderReconciler.applyResult(sellStart, "qp-sub-sell-1", sellResult, engine, settings)
    val afterSellTwice = PendingOrderReconciler.applyResult(afterSellOnce, "qp-sub-sell-1", sellResult, engine, settings)

    assertTrue(afterSellOnce.openPositions.isEmpty())
    assertEquals(1, afterSellOnce.closedTrades.size)
    assertTrue(afterSellOnce.pendingOrders.isEmpty())
    assertEquals(afterSellOnce, afterSellTwice)
  }

  @Test
  fun notFoundTradeHistoryMatch_ignoresUnrelatedManualSameDirectionTrade() {
    val pending = PendingOrder(
      clientOrderId = "qp-pending-buy-99",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      side = "BUY",
      createdAtMillis = 100_000L,
      sentQuoteAmount = 500_000.0,
      status = PendingOrderStatus.UNCERTAIN,
    )
    // Case 1: Manual same-direction trade on same pair within time window, different exchange orderId.
    val manualTradeWithOrderId = ExternalTradeRecord(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      side = "BUY",
      price = BigDecimal("1000000000"),
      grossBaseQty = BigDecimal("0.0005"),
      netBaseQty = BigDecimal("0.0005"),
      feeBase = BigDecimal.ZERO,
      feeQuote = BigDecimal.ZERO,
      feeCurrency = "IDR",
      timestampMs = 105_000L,
      orderId = "manual-idx-order-777",
      tradeId = "t-1",
    )
    assertFalse(
      PendingOrderReconciler.matchesTradeHistoryForNotFoundCheck(
        pending = pending,
        trade = manualTradeWithOrderId,
        exchangeOrderId = "",
      ),
    )

    // Case 2: Exchange omitted orderId, but manual trade has different quote amount (250k vs 500k).
    val manualTradeBlankIdWrongAmount = manualTradeWithOrderId.copy(
      orderId = "",
      grossBaseQty = BigDecimal("0.00025"),
      netBaseQty = BigDecimal("0.00025"),
    )
    assertFalse(
      PendingOrderReconciler.matchesTradeHistoryForNotFoundCheck(
        pending = pending,
        trade = manualTradeBlankIdWrongAmount,
        exchangeOrderId = "",
      ),
    )

    // Case 3: Blank orderId with exact matching side + window + quote amount within tolerance -> matches.
    val matchingBlankIdTrade = manualTradeWithOrderId.copy(orderId = "")
    assertTrue(
      PendingOrderReconciler.matchesTradeHistoryForNotFoundCheck(
        pending = pending,
        trade = matchingBlankIdTrade,
        exchangeOrderId = "",
      ),
    )

    // Case 4: Matching client/exchange orderId -> matches regardless.
    val matchingIdTrade = manualTradeWithOrderId.copy(orderId = "qp-pending-buy-99")
    assertTrue(
      PendingOrderReconciler.matchesTradeHistoryForNotFoundCheck(
        pending = pending,
        trade = matchingIdTrade,
        exchangeOrderId = "",
      ),
    )
  }

  @Test
  fun manualResolvePendingOrder_clearsPendingAndWritesAuditLog() {
    val stuck = PendingOrder(
      clientOrderId = "qp-stuck-1",
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      side = "BUY",
      createdAtMillis = 10_000L,
      sentQuoteAmount = 50.0,
      status = PendingOrderStatus.UNCERTAIN,
      lastMessage = "NOT_FOUND 3/3 · menunggu kecocokan riwayat",
    )
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      pendingOrders = listOf(stuck),
    )
    val resolved = PendingOrderReconciler.resolvePendingManually(
      state = state,
      clientOrderId = "qp-stuck-1",
      reason = "Diverifikasi di Binance: order tidak ada",
      nowMillis = 50_000L,
    )
    assertTrue(resolved.pendingOrders.isEmpty())
    val log = resolved.executionLogs.first()
    assertEquals("PENYELESAIAN_PENDING_MANUAL", log.action)
    assertTrue(log.detailId.contains("qp-stuck-1"))
    assertTrue(log.detailId.contains("Diverifikasi di Binance: order tidak ada"))
  }
}
