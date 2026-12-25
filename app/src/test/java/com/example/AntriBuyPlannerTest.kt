package com.example

import com.example.data.bot.AntriBuyPlan
import com.example.data.bot.AntriBuyPlanInput
import com.example.data.bot.AntriBuyPlanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S9b: Antri Beli levels are 40/40/20, balance-bound, and never live while the gate is off. */
class AntriBuyPlannerTest {

  private fun input(
    zoneIndex: Int = 0,
    price: Double = 100.0,
    allocationPct: Double = 40.0,
    freeQuote: Double = 1_000.0,
    tickSize: Double = 0.01,
    stepSize: Double = 0.0001,
    minNotional: Double = 5.0,
    simulation: Boolean = true,
    makerGateEnabled: Boolean = false,
    postOnlySupported: Boolean = true,
    activeBuyLevels: Int = 0,
    hasActiveNonMakerBuy: Boolean = false,
  ) = AntriBuyPlanInput(
    zoneIndex = zoneIndex,
    price = price,
    allocationPct = allocationPct,
    freeQuote = freeQuote,
    tickSize = tickSize,
    stepSize = stepSize,
    minNotional = minNotional,
    simulation = simulation,
    makerGateEnabled = makerGateEnabled,
    postOnlySupported = postOnlySupported,
    activeBuyLevels = activeBuyLevels,
    hasActiveNonMakerBuy = hasActiveNonMakerBuy,
  )

  @Test
  fun levelsMapToFortyFortyTwenty() {
    assertEquals(40.0, AntriBuyPlanner.LEVEL_ALLOCATION_PCT[0], 0.0)
    assertEquals(40.0, AntriBuyPlanner.LEVEL_ALLOCATION_PCT[1], 0.0)
    assertEquals(20.0, AntriBuyPlanner.LEVEL_ALLOCATION_PCT[2], 0.0)

    val first = AntriBuyPlanner.plan(input(zoneIndex = 0)) as AntriBuyPlan.Place
    val second = AntriBuyPlanner.plan(input(zoneIndex = 1)) as AntriBuyPlan.Place
    val third = AntriBuyPlanner.plan(input(zoneIndex = 2, allocationPct = 20.0)) as AntriBuyPlan.Place
    assertEquals(400.0, first.quoteAmount, 0.0)
    assertEquals(400.0, second.quoteAmount, 0.0)
    assertEquals(200.0, third.quoteAmount, 0.0)
  }

  @Test
  fun insufficientFreeQuoteIsRejected() {
    assertTrue(AntriBuyPlanner.plan(input(freeQuote = 0.0)) is AntriBuyPlan.Rejected)
    // Minimum notional applies only to the live quantized path; simulation keeps exact math.
    assertTrue(
      AntriBuyPlanner.plan(
        input(freeQuote = 10.0, simulation = false, makerGateEnabled = true),
      ) is AntriBuyPlan.Rejected,
    )
    assertTrue(
      AntriBuyPlanner.plan(input(freeQuote = 10.0)) is AntriBuyPlan.Place,
    )
  }

  @Test
  fun gateOffNeverUsesLiveApi() {
    // WP19 PR-A K3: Live + gate off is rejected outright; simulation remains local-only.
    val liveRejected = AntriBuyPlanner.plan(input(makerGateEnabled = false, simulation = false))
    assertTrue(liveRejected is AntriBuyPlan.Rejected)
    val simulation = AntriBuyPlanner.plan(input(makerGateEnabled = false, simulation = true)) as AntriBuyPlan.Place
    assertFalse(simulation.useLiveApi)
    assertFalse(simulation.postOnly)
  }

  @Test
  fun simulationNeverUsesLiveApiEvenWhenGateOn() {
    val plan = AntriBuyPlanner.plan(input(makerGateEnabled = true, simulation = true)) as AntriBuyPlan.Place
    assertFalse(plan.useLiveApi)
    assertFalse(plan.postOnly)
  }

  @Test
  fun liveGateOnUsesPostOnlyOnlyWhereSupported() {
    val binance = AntriBuyPlanner.plan(
      input(makerGateEnabled = true, simulation = false, postOnlySupported = true),
    ) as AntriBuyPlan.Place
    assertTrue(binance.useLiveApi)
    assertTrue(binance.postOnly)

    val indodax = AntriBuyPlanner.plan(
      input(makerGateEnabled = true, simulation = false, postOnlySupported = false),
    ) as AntriBuyPlan.Place
    assertTrue(indodax.useLiveApi)
    assertFalse(indodax.postOnly)
  }

  @Test
  fun priceAndQtyAreQuantizedDown() {
    val plan = AntriBuyPlanner.plan(
      input(
        price = 100.129, tickSize = 0.01, stepSize = 0.1, freeQuote = 100.0,
        simulation = false, makerGateEnabled = true,
      ),
    ) as AntriBuyPlan.Place
    assertEquals(100.12, plan.limitPrice, 1e-9)
    assertEquals(0.3, plan.coinQty, 1e-9) // floor((40 / 100.12) / 0.1) * 0.1
  }

  @Test
  fun fourthLevelOrUnsettledMarketBuyIsRejected() {
    assertTrue(AntriBuyPlanner.plan(input(activeBuyLevels = 3)) is AntriBuyPlan.Rejected)
    assertTrue(AntriBuyPlanner.plan(input(hasActiveNonMakerBuy = true)) is AntriBuyPlan.Rejected)
  }

  @Test
  fun simulationUsesExactCardPriceAndKeepsBtcPrecision() {
    val price = 857_936_542.0
    val free = 1_000_000.0
    val level2 = AntriBuyPlanner.plan(
      input(
        zoneIndex = 1, price = price, allocationPct = 40.0, freeQuote = free,
        simulation = true, makerGateEnabled = false, tickSize = 1.0, stepSize = 0.1,
        minNotional = 10_000.0,
      ),
    ) as AntriBuyPlan.Place
    assertEquals(price, level2.limitPrice, 0.0)
    assertEquals(400_000.0, level2.quoteAmount, 1e-9)
    assertEquals(400_000.0 / price, level2.coinQty, 1e-15)

    val level3 = AntriBuyPlanner.plan(
      input(
        zoneIndex = 2, price = price, allocationPct = 20.0, freeQuote = free,
        simulation = true, makerGateEnabled = false, tickSize = 1.0, stepSize = 0.1,
        minNotional = 10_000.0,
      ),
    ) as AntriBuyPlan.Place
    assertEquals(200_000.0, level3.quoteAmount, 1e-9)
    assertEquals(600_000.0, level2.quoteAmount + level3.quoteAmount, 1e-9)

    // Small balance still yields a positive BTC quantity.
    val small = AntriBuyPlanner.plan(
      input(
        zoneIndex = 2, price = price, allocationPct = 20.0, freeQuote = 100_000.0,
        simulation = true, makerGateEnabled = false, tickSize = 1.0, stepSize = 0.1,
        minNotional = 10_000.0,
      ),
    ) as AntriBuyPlan.Place
    assertTrue(small.coinQty > 0.0)
  }

  @Test
  fun allocationAcceptsBothPercentAndFractionUnits() {
    val percent = AntriBuyPlanner.plan(
      input(allocationPct = 40.0, simulation = true, makerGateEnabled = false),
    ) as AntriBuyPlan.Place
    val fraction = AntriBuyPlanner.plan(
      input(allocationPct = 0.40, simulation = true, makerGateEnabled = false),
    ) as AntriBuyPlan.Place
    assertEquals(percent.quoteAmount, fraction.quoteAmount, 1e-9)
  }
}
