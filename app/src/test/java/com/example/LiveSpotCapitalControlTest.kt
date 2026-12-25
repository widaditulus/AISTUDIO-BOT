package com.example

import com.example.data.bot.CapitalSourceResolver
import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.PositionRecoveryManager
import com.example.data.bot.RecoveryActionType
import com.example.data.quant.PendingFvgLimitOrder
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.LiveApiConnectionStatus
import com.example.model.OpenPosition
import com.example.model.ScalpingStrategy
import com.example.model.SpotAssetHolding
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** live_spot capital separation and resume anti-double-buy regression. */
class LiveSpotCapitalControlTest {

  @Test
  fun `remaining entry slots subtract open positions from the configured cap`() {
    assertEquals(5, CapitalSourceResolver.remainingEntrySlots(2, 7))
    assertEquals(0, CapitalSourceResolver.remainingEntrySlots(7, 7))
    assertEquals(0, CapitalSourceResolver.remainingEntrySlots(9, 7))
    assertEquals(1, CapitalSourceResolver.remainingEntrySlots(2, 3))
    assertEquals(0, CapitalSourceResolver.remainingEntrySlots(2, 1))
    assertEquals(7, CapitalSourceResolver.remainingEntrySlots(-3, 7))
  }

  @Test
  fun `live breakdown separates free locked and total equity`() {
    val status = LiveApiConnectionStatus(
      exchange = Exchange.BINANCE,
      quoteCurrency = "USDT",
      quoteBalanceAvailable = 1_000.0,
      spotHoldings = listOf(
        SpotAssetHolding(
          exchange = Exchange.BINANCE,
          asset = "USDT",
          freeQty = 900.0,
          lockedQty = 100.0,
        ),
      ),
    )
    val breakdown = CapitalSourceResolver.quoteCapitalBreakdown(
      isLive = true,
      liveStatus = status,
      wallets = VirtualWallets(),
      quoteCurrency = "USDT",
      activeUsedCapital = 500.0,
    )
    assertEquals(900.0, breakdown.free, 0.0)
    assertEquals(600.0, breakdown.locked, 0.0)
    assertEquals(1_500.0, breakdown.totalEquity, 0.0)
  }

  @Test
  fun `live idr breakdown never borrows usdt wallet`() {
    val status = LiveApiConnectionStatus(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      quoteBalanceAvailable = 25_000_000.0,
    )
    val breakdown = CapitalSourceResolver.quoteCapitalBreakdown(
      isLive = true,
      liveStatus = status,
      wallets = VirtualWallets(usdtAvailable = 1_000.0, idrAvailable = 0.0),
      quoteCurrency = "IDR",
      activeUsedCapital = 5_000_000.0,
    )
    assertEquals(25_000_000.0, breakdown.free, 0.0)
    assertEquals(5_000_000.0, breakdown.locked, 0.0)
    assertEquals(30_000_000.0, breakdown.totalEquity, 0.0)
  }

  @Test
  fun `live split divides free cash by remaining slots not total equity`() {
    val free = 1_000.0
    val totalEquity = 1_500.0
    val remainingSlots = CapitalSourceResolver.remainingEntrySlots(activeOpenPositions = 5, maxSlots = 7)
    assertEquals(2, remainingSlots)

    val perSlot = CapitalSplitMath.effectiveActiveSlotCapital(
      orderCapital = 10_000.0,
      balance = free,
      slots = remainingSlots,
      scale = CapitalSplitMath.quoteScale("USDT"),
    )
    assertEquals(0, perSlot.compareTo(java.math.BigDecimal("450")))
    assertFalse(perSlot.compareTo(java.math.BigDecimal.valueOf(totalEquity)) >= 0)
  }

  @Test
  fun `resume reconciliation keeps holding position and blocks the same pair`() {
    val settings = AppSettings()
    val pair = "SOL/IDR"
    val fee = settings.feeProfileFor(Exchange.INDODAX, pair)
    val holding = OpenPosition(
      id = "pos-sol-holding",
      exchange = Exchange.INDODAX,
      pair = pair,
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      side = "LONG",
      entryPrice = 1_000_000.0,
      currentPrice = 960_000.0,
      highestPriceSeen = 1_005_000.0,
      breakEvenPrice = 1_006_400.0,
      capitalAllocated = 2_000_000.0,
      acquiredCoinQty = 1.995,
      entryFeeAndTaxPaid = 4_222.0,
      roundTripFeeTaxPct = fee.totalRoundTripPct,
      unrealizedNetPnlPercent = -4.0,
      unrealizedNetPnlValue = -80_000.0,
      openedAtLabel = "09:00",
      isLiveOrder = true,
    )
    val pendingEth = PendingFvgLimitOrder(
      id = "fvg-eth",
      exchangeId = Exchange.INDODAX.id,
      pair = "ETH/IDR",
      strategyId = ScalpingStrategy.EMA_PULLBACK_TREND.id,
      limitEntryPrice = 30_000_000.0,
      fvgLowEdge = 29_900_000.0,
      fvgHighEdge = 30_100_000.0,
      createdClosedCandleTs = 1_760_000_000L,
    )
    val state = BotState(
      executionMode = com.example.model.BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      isRunning = false,
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        noLossSellEnabled = true,
        holdUntilProfitEnabled = true,
      ),
      openPositions = listOf(holding),
      pendingFvgOrders = listOf(pendingEth),
    )
    val recovery = PositionRecoveryManager()
    val reconciled = recovery.reconcileOnStartupOrRestart(
      botState = state,
      settings = settings,
      livePricesByKey = mapOf("indodax|$pair" to 960_000.0),
    )

    val pos = reconciled.updatedBotState.openPositions.single()
    assertTrue(pos.recoveryModeActive)
    assertEquals("HOLDING_RECOVERY", pos.lastSellGateStatus)
    assertEquals(RecoveryActionType.HOLDING_RECOVERY, reconciled.decisions.single().action)

    assertTrue(recovery.isPairBlockedForNewEntry(reconciled.updatedBotState, Exchange.INDODAX, pair))
    assertTrue(recovery.isPairBlockedForNewEntry(reconciled.updatedBotState, Exchange.INDODAX, "ETH/IDR"))
    assertFalse(recovery.isPairBlockedForNewEntry(reconciled.updatedBotState, Exchange.INDODAX, "BTC/IDR"))
    assertFalse(recovery.isPairBlockedForNewEntry(reconciled.updatedBotState, Exchange.BINANCE, pair))
  }
}
