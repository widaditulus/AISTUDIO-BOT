package com.example

import com.example.data.bot.CostGuardExitPermission
import com.example.data.bot.MultiExchangeCostGuard
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.OpenPosition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class MultiExchangeCostGuardTest {

  private val guard = MultiExchangeCostGuard()

  @Test
  fun spotPosition_blocksHardStopLossEvenBelowCustomSl() {
    val spotPos = OpenPosition(
      id = "spot-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      side = "LONG",
      entryPrice = 100_000_000.0,
      currentPrice = 94_000_000.0,
      breakEvenPrice = 100_736_000.0,
      capitalAllocated = 1_000_000.0,
      acquiredCoinQty = 0.01,
      entryFeeAndTaxPaid = 2_111.0,
      roundTripFeeTaxPct = 0.6322,
      unrealizedNetPnlPercent = -6.0,
      unrealizedNetPnlValue = -60_000.0,
      openedAtLabel = "10:00:00 WIB",
      customStopLossPrice = 96_000_000.0,
      dynamicStopLossPrice = 96_000_000.0,
    )

    val eval = guard.evaluateExitPermission(
      position = spotPos,
      bestBidPrice = 94_000_000.0,
      feeProfile = AppSettings().defaultOfficialProfileFor(Exchange.INDODAX),
    )

    assertFalse(eval.allowed)
    assertEquals(CostGuardExitPermission.SELL_BLOCKED_BELOW_NET_FLOOR, eval.permission)
  }

  @Test
  fun legacyFuturesLongPosition_getsNoHardStopLossOverride() {
    val futuresPos = OpenPosition(
      id = "fut-1",
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      side = "LONG",
      entryPrice = 100.0,
      currentPrice = 94.0,
      breakEvenPrice = 100.14,
      capitalAllocated = 100.0,
      acquiredCoinQty = 1.0,
      entryFeeAndTaxPaid = 0.05,
      roundTripFeeTaxPct = 0.10,
      unrealizedNetPnlPercent = -6.0,
      unrealizedNetPnlValue = -6.0,
      openedAtLabel = "10:00:00 WIB",
      customStopLossPrice = 95.0,
      dynamicStopLossPrice = 96.0,
    )

    val eval = guard.evaluateExitPermission(
      position = futuresPos,
      bestBidPrice = 94.0,
    )

    // Spot-only: no Futures hard-SL override; the net-profit floor blocks the sell.
    assertFalse(eval.allowed)
    assertEquals(CostGuardExitPermission.SELL_BLOCKED_BELOW_NET_FLOOR, eval.permission)
  }

  @Test
  fun legacyShortPosition_usesSpotBestBidAndStaysBlocked() {
    val legacyShort = OpenPosition(
      id = "fut-short-1",
      exchange = Exchange.HTX,
      pair = "ETH/USDT",
      side = "SHORT",
      entryPrice = 2_000.0,
      currentPrice = 2_120.0,
      breakEvenPrice = 1_997.0,
      capitalAllocated = 200.0,
      acquiredCoinQty = 0.1,
      entryFeeAndTaxPaid = 0.10,
      roundTripFeeTaxPct = 0.10,
      unrealizedNetPnlPercent = -6.0,
      unrealizedNetPnlValue = -12.0,
      openedAtLabel = "10:00:00 WIB",
      customStopLossPrice = 2_100.0,
    )

    val eval = guard.evaluateExitPermission(
      position = legacyShort,
      bestBidPrice = 1_900.0,
    )

    // No Best-Ask cover shortcut for a legacy SHORT: Spot Best Bid drives the decision.
    assertEquals(1_900.0, eval.referenceBidOrAskPrice, 0.0)
    assertFalse(eval.allowed)
    assertEquals(CostGuardExitPermission.SELL_BLOCKED_BELOW_NET_FLOOR, eval.permission)
  }
}
