package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.quant.PendingFvgLimitOrder
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Atomic simulation reset and force-close queue cleanup regression. */
class SimulationResetAndForceCloseTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  private fun pending(id: String, pair: String): PendingFvgLimitOrder = PendingFvgLimitOrder(
    id = id,
    exchangeId = Exchange.INDODAX.id,
    pair = pair,
    strategyId = "momentum_impulse",
    limitEntryPrice = 900_000.0,
    fvgLowEdge = 890_000.0,
    fvgHighEdge = 910_000.0,
    createdClosedCandleTs = 1_760_000_000L,
    maxTtlCandles = 6,
    remainingCandles = 4,
    mssHeadline = "BULLISH MSS",
    potentialScore = 82,
  )

  private fun paperStateWithPosition(): BotState {
    val base = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(
        idrAvailable = 10_000_000.0,
        idrInitialCapital = 5_000_000.0,
        usdtAvailable = 100.0,
        usdtInitialCapital = 100.0,
      ),
    )
    return engine.openVirtualLongPosition(
      currentState = base,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_500_000_000.0,
      capital = 1_000_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
      enforceWalletBalance = true,
    )
  }

  @Test
  fun `resetAllSimulation clears one position and one pending order and restores initial capital`() {
    val withPosition = paperStateWithPosition()
    assertEquals(1, withPosition.openPositions.size)
    val withPending = withPosition.copy(pendingFvgOrders = listOf(pending("fvg-1", "BTC/IDR")))
    assertEquals(1, withPending.pendingFvgOrders.size)

    val reset = engine.updateVirtualWalletBalances(
      currentState = withPending,
      usdtBalance = 100.0,
      idrBalance = 5_000_000.0,
      resetAllSimulation = true,
    )

    assertTrue(reset.openPositions.isEmpty())
    assertTrue(reset.pendingFvgOrders.isEmpty())
    assertEquals(100.0, reset.wallets.usdtAvailable, 0.0)
    assertEquals(5_000_000.0, reset.wallets.idrAvailable, 0.0)
    assertEquals(5_000_000.0, reset.wallets.idrInitialCapital, 0.0)
    assertFalse(reset.isRunning)
  }

  @Test
  fun `force close removes pending orders for the same pair only`() {
    val withPosition = paperStateWithPosition()
    val posId = withPosition.openPositions.first().id
    val withPending = withPosition.copy(
      pendingFvgOrders = listOf(
        pending("fvg-btc", "BTC/IDR"),
        pending("fvg-eth", "ETH/IDR"),
      ),
    )

    val closed = engine.forceEmergencyClosePosition(
      currentState = withPending,
      positionId = posId,
      settings = settings,
      confirmedByUser = true,
    )

    assertTrue(closed.openPositions.none { it.id == posId })
    assertTrue(closed.pendingFvgOrders.none { it.pair == "BTC/IDR" })
    assertTrue(closed.pendingFvgOrders.any { it.pair == "ETH/IDR" })
  }

  @Test
  fun `live spot reset is blocked and leaves state untouched`() {
    val live = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      isRunning = true,
      wallets = VirtualWallets(usdtAvailable = 1_000.0, idrAvailable = 25_000_000.0),
      pendingFvgOrders = listOf(pending("fvg-live", "BTC/IDR")),
    )

    val result = engine.updateVirtualWalletBalances(
      currentState = live,
      usdtBalance = 0.0,
      idrBalance = 0.0,
      resetAllSimulation = true,
    )

    assertEquals(live, result)
    assertTrue(result.isRunning)
    assertEquals(1, result.pendingFvgOrders.size)
    assertEquals(25_000_000.0, result.wallets.idrAvailable, 0.0)
  }
}
