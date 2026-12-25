package com.example

import com.example.data.bot.MAX_ACTIVE_HOLDING_WARNING_MS
import com.example.data.bot.computeNoLossHealthMetrics
import com.example.model.AppSettings
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.OpenPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S7 analytics: pure NO_LOSS_SELL health metrics. */
class NoLossHealthMetricsTest {

  private val settings = AppSettings()
  private val now = 1_000_000_000L

  private fun pos(
    mark: Double = 100.0,
    capital: Double = 100.0,
    tranches: Int = 1,
    openedAgoMs: Long = 3_600_000L,
  ) = OpenPosition(
    id = "p-$mark-$tranches",
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    entryPrice = 100.0,
    currentPrice = mark,
    breakEvenPrice = 101.0,
    capitalAllocated = capital,
    acquiredCoinQty = 1.0,
    entryFeeAndTaxPaid = 1.0,
    roundTripFeeTaxPct = 0.6322,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "10:00",
    openedAtMillis = now - openedAgoMs,
    isLiveOrder = false,
    activeTranches = tranches,
    maxTranches = 4,
    trancheCapitalPctUsed = tranches * 20,
  )

  @Test
  fun emptyStateIsFiniteAndHasNoAverageHolding() {
    val m = computeNoLossHealthMetrics(
      openPositions = emptyList(),
      closedTrades = emptyList(),
      freeCashBalance = 0.0,
      allocationPct = 50,
      activeSlots = 3,
      quoteCurrency = "IDR",
      settings = settings,
      nowMillis = now,
    )
    assertEquals(0, m.activePositionsCount)
    assertEquals(0.0, m.floatingDrawdownPct, 0.0)
    assertEquals(0.0, m.floatingPnl, 0.0)
    assertNull(m.avgHoldingMillis)
    assertFalse(m.floatingDrawdownPct.isNaN())
  }

  @Test
  fun profitablePositionHasZeroDrawdown() {
    val m = computeNoLossHealthMetrics(
      openPositions = listOf(pos(mark = 110.0)),
      closedTrades = emptyList(),
      freeCashBalance = 1_000_000.0,
      allocationPct = 50,
      activeSlots = 3,
      quoteCurrency = "IDR",
      settings = settings,
      nowMillis = now,
    )
    assertEquals(0.0, m.floatingDrawdownPct, 0.0)
    assertTrue(m.floatingPnl > 0.0)
  }

  @Test
  fun floatingLossIncludesIndodaxSellFeeAndTax() {
    val m = computeNoLossHealthMetrics(
      openPositions = listOf(pos(mark = 90.0)),
      closedTrades = emptyList(),
      freeCashBalance = 1_000_000.0,
      allocationPct = 50,
      activeSlots = 3,
      quoteCurrency = "IDR",
      settings = settings,
      nowMillis = now,
    )
    // 90 * (1 - 0.004211) = 89.62 net; drawdown > 10% and includes tax.
    assertTrue(m.floatingDrawdownPct > 10.0)
    assertTrue(m.estimatedNetExitValue < 90.0)
  }

  @Test
  fun holdingMetricsUseHistoryAndWarnAfter72Hours() {
    val closed = ClosedTradeRecord(
      id = "t1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 100.0,
      exitPrice = 101.0,
      coinQty = 1.0,
      capitalAllocated = 100.0,
      grossProceeds = 101.0,
      entryFeeTax = 1.0,
      exitFeeTax = 1.0,
      totalFeeTax = 2.0,
      grossPnlValue = 1.0,
      netPnlValue = -1.0,
      netPnlPct = -1.0,
      exitReason = "TP",
      openedAtMillis = now - 3_600_000L,
      closedAtLabel = "11:00",
      closedAtMillis = now,
    )
    val m = computeNoLossHealthMetrics(
      openPositions = listOf(pos(openedAgoMs = MAX_ACTIVE_HOLDING_WARNING_MS + 1_000L)),
      closedTrades = listOf(closed),
      freeCashBalance = 1_000_000.0,
      allocationPct = 50,
      activeSlots = 3,
      quoteCurrency = "IDR",
      settings = settings,
      nowMillis = now,
    )
    assertEquals(3_600_000L, m.avgHoldingMillis)
    assertTrue(m.maxActiveHoldingMillis > MAX_ACTIVE_HOLDING_WARNING_MS)
    assertTrue(m.isMaxHoldingWarning)
  }

  @Test
  fun safetyOrderReserveComesFromCapitalPlanAndFlagsShortCash() {
    val rich = computeNoLossHealthMetrics(
      openPositions = listOf(pos(capital = 150_000_000.0, tranches = 1)),
      closedTrades = emptyList(),
      freeCashBalance = 300_000_000.0,
      allocationPct = 50,
      activeSlots = 3,
      quoteCurrency = "IDR",
      settings = settings,
      nowMillis = now,
    )
    // perSlot 75M: remaining SO2-4 = 20+30+30 = 80% = 60M.
    assertEquals(60_000_000.0, rich.remainingSoReserve, 1.0)
    assertEquals(15_000_000.0, rich.nextSoAmount, 1.0)
    assertTrue(rich.isCashSufficientForNextSo)

    val poor = computeNoLossHealthMetrics(
      openPositions = listOf(pos(capital = 440_000_000.0, tranches = 1)),
      closedTrades = emptyList(),
      freeCashBalance = 10_000_000.0,
      allocationPct = 50,
      activeSlots = 3,
      quoteCurrency = "IDR",
      settings = settings,
      nowMillis = now,
    )
    assertFalse(poor.isCashSufficientForNextSo)
  }
}
