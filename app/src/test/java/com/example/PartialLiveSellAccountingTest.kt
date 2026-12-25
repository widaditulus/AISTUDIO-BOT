package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.network.LiveOrderExecutionResult
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.OpenPosition
import com.example.model.PortfolioStats
import com.example.model.VirtualWallets
import java.math.BigDecimal
import java.math.RoundingMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-2: partial live SELL must reduce the position, never delete it. */
class PartialLiveSellAccountingTest {

  private val engine = PaperTradingBotEngine()

  private fun livePosition(): OpenPosition = OpenPosition(
    id = "live-pos-1",
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    entryPrice = 100.0,
    currentPrice = 110.0,
    breakEvenPrice = 100.5,
    capitalAllocated = 100.0,
    acquiredCoinQty = 1.0,
    entryFeeAndTaxPaid = 1.0,
    roundTripFeeTaxPct = 0.6322,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "10:00",
    openedAtMillis = 1_000L,
    isLiveOrder = true,
    activeTranches = 1,
    maxTranches = 4,
  )

  private fun state(): BotState = BotState(
    executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
    wallets = VirtualWallets(idrAvailable = 1_000_000.0, idrInitialCapital = 1_000_000.0),
    openPositions = listOf(livePosition()),
    liveStats = PortfolioStats(),
  )

  private fun sellResult(soldQty: Double, price: Double, fee: Double): LiveOrderExecutionResult =
    LiveOrderExecutionResult(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      side = "SELL",
      orderId = "sell-${soldQty}",
      executedPrice = price,
      executedCoinQty = soldQty,
      quoteTotal = soldQty * price,
      estimatedFee = fee,
      estimatedTax = 0.0,
    )

  @Test
  fun partialSell_sixtyPercent_keepsRemainingPositionAndProportionalCapital() {
    val after = engine.recordLiveSellExecution(
      currentState = state(),
      positionId = "live-pos-1",
      result = sellResult(0.6, 110.0, 0.66),
      actionLabel = "SELL PARSIAL",
      status = com.example.model.LogStatus.WARNING,
    )
    assertEquals(1, after.openPositions.size)
    assertEquals(0.4, after.openPositions.single().acquiredCoinQty, 1e-9)
    assertEquals(40.0, after.openPositions.single().capitalAllocated, 1e-9)
    assertEquals("PARTIAL_SELL_REMAINING", after.openPositions.single().lastSellGateStatus)
    assertEquals(5.34, after.liveStats.realizedNetPnlIdr, 1e-9)
    // One position = one trade; partial chunks must not inflate the loss streak.
    assertEquals(0, after.liveStats.totalTradesClosed)
  }

  @Test
  fun partialSell_fullHundredPercent_closesPosition() {
    val after = engine.recordLiveSellExecution(
      currentState = state(),
      positionId = "live-pos-1",
      result = sellResult(1.0, 110.0, 1.10),
      actionLabel = "SELL PENUH",
      status = com.example.model.LogStatus.CLOSED,
    )
    assertTrue(after.openPositions.isEmpty())
    assertEquals(1, after.liveStats.totalTradesClosed)
    assertEquals(8.90, after.liveStats.realizedNetPnlIdr, 1e-9)
  }

  @Test
  fun partialSell_zeroPointOnePercent_keepsAlmostAllPosition() {
    val after = engine.recordLiveSellExecution(
      currentState = state(),
      positionId = "live-pos-1",
      result = sellResult(0.001, 110.0, 0.0011),
      actionLabel = "SELL 0.1%",
      status = com.example.model.LogStatus.WARNING,
    )
    assertEquals(1, after.openPositions.size)
    assertEquals(0.999, after.openPositions.single().acquiredCoinQty, 1e-9)
    assertEquals(99.9, after.openPositions.single().capitalAllocated, 1e-9)
  }

  @Test
  fun partialSell_zeroPercent_doesNotMutateState() {
    val before = state()
    val after = engine.recordLiveSellExecution(
      currentState = before,
      positionId = "live-pos-1",
      result = sellResult(0.0, 110.0, 0.0),
      actionLabel = "SELL 0%",
      status = com.example.model.LogStatus.WARNING,
    )
    assertEquals(before, after)
  }

  @Test
  fun partialSells_addUpExactlyToFullClose_withoutRoundingDrift() {
    val first = engine.recordLiveSellExecution(
      currentState = state(),
      positionId = "live-pos-1",
      result = sellResult(0.6, 110.0, 0.66),
      actionLabel = "SELL 60%",
      status = com.example.model.LogStatus.WARNING,
    )
    val second = engine.recordLiveSellExecution(
      currentState = first,
      positionId = "live-pos-1",
      result = sellResult(0.4, 110.0, 0.44),
      actionLabel = "SELL 40%",
      status = com.example.model.LogStatus.CLOSED,
    )
    assertTrue(second.openPositions.isEmpty())

    val full = engine.recordLiveSellExecution(
      currentState = state(),
      positionId = "live-pos-1",
      result = sellResult(1.0, 110.0, 1.10),
      actionLabel = "SELL 100%",
      status = com.example.model.LogStatus.CLOSED,
    )

    val splitPnl = BigDecimal.valueOf(second.liveStats.realizedNetPnlIdr)
      .setScale(8, RoundingMode.HALF_UP)
    val fullPnl = BigDecimal.valueOf(full.liveStats.realizedNetPnlIdr)
      .setScale(8, RoundingMode.HALF_UP)
    assertEquals(0, splitPnl.compareTo(fullPnl))
  }

  @Test
  fun partialSell_recordsBuyFeePortionAndSellFeeSeparately() {
    val after = engine.recordLiveSellExecution(
      currentState = state(),
      positionId = "live-pos-1",
      result = sellResult(0.6, 110.0, 0.66),
      actionLabel = "SELL PARSIAL",
      status = com.example.model.LogStatus.WARNING,
    )
    val rec = after.closedTrades.single()
    assertEquals(0.6, rec.buyTradingFee, 1e-9)
    assertEquals(0.66, rec.sellTradingFee, 1e-9)
    assertEquals(0.0, rec.taxAmount, 1e-9)
    assertTrue(rec.isPartialSell)
    assertEquals("live-pos-1", rec.parentPositionId)
  }

  @Test
  fun fullSell_feeBreakdownTotalsMatchLegacyTotalFeeTax() {
    val after = engine.recordLiveSellExecution(
      currentState = state(),
      positionId = "live-pos-1",
      result = sellResult(1.0, 110.0, 1.10),
      actionLabel = "SELL PENUH",
      status = com.example.model.LogStatus.CLOSED,
    )
    val rec = after.closedTrades.single()
    assertEquals(
      rec.totalFeeTax,
      rec.buyTradingFee + rec.sellTradingFee + rec.taxAmount,
      1e-9,
    )
  }

  @Test
  fun remainingPosition_canStillBeSold() {
    val first = engine.recordLiveSellExecution(
      currentState = state(),
      positionId = "live-pos-1",
      result = sellResult(0.6, 110.0, 0.66),
      actionLabel = "SELL 60%",
      status = com.example.model.LogStatus.WARNING,
    )
    val second = engine.recordLiveSellExecution(
      currentState = first,
      positionId = "live-pos-1",
      result = sellResult(0.4, 110.0, 0.44),
      actionLabel = "SELL 40%",
      status = com.example.model.LogStatus.CLOSED,
    )
    assertTrue(second.openPositions.isEmpty())
  }
}
