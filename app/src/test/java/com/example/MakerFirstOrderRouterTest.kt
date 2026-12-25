package com.example

import com.example.data.bot.MakerDecision
import com.example.data.bot.MakerFirstOrderRouter
import com.example.data.bot.MakerOrderSide
import com.example.data.bot.MakerOrderState
import com.example.data.bot.MakerQuote
import com.example.model.Exchange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S8: pure maker-first routing before any live endpoint is added. */
class MakerFirstOrderRouterTest {

  private fun quote(
    bid: Double = 100.0,
    ask: Double = 101.0,
    tick: Double = 0.1,
    minExitMaker: Double = 100.5,
    minExitTaker: Double = 101.0,
  ) = MakerQuote(bid, ask, tick, minExitMaker, minExitTaker)

  @Test
  fun buyMakerPriceUsesPlusOneTickOnlyWhenSpreadWideEnough() {
    assertEquals(100.0, MakerFirstOrderRouter.buyMakerPrice(quote(bid = 100.0, ask = 100.1, tick = 0.1)), 0.0)
    assertEquals(100.1, MakerFirstOrderRouter.buyMakerPrice(quote(bid = 100.0, ask = 100.3, tick = 0.1)), 0.0)
  }

  @Test
  fun sellMakerPriceStaysAtOrAboveMinExit() {
    assertEquals(105.0, MakerFirstOrderRouter.sellMakerPrice(quote(ask = 106.0, tick = 1.0, minExitMaker = 104.0)), 0.0)
    assertEquals(104.0, MakerFirstOrderRouter.sellMakerPrice(quote(ask = 104.2, tick = 1.0, minExitMaker = 104.0)), 0.0)
  }

  @Test
  fun sellMakerNeverCrossesAboveBestAsk() {
    // minExit above the ask: returning minExit would become a marketable taker SELL.
    assertEquals(0.0, MakerFirstOrderRouter.sellMakerPrice(quote(ask = 103.0, tick = 0.1, minExitMaker = 104.0)), 0.0)
  }

  @Test
  fun rePegOnDriftOrTimeoutAndAbortsAfterTwo() {
    val state = MakerOrderState(MakerOrderSide.BUY, 100.0, submittedAtMillis = 0L)
    val drift = MakerFirstOrderRouter.decide(
      state,
      quote(bid = 100.3, ask = 100.4),
      nowMillis = 1_000L,
    )
    assertTrue(drift is MakerDecision.RePeg)

    val timeout = MakerFirstOrderRouter.decide(
      state.copy(submittedAtMillis = 0L, rePegCount = 0),
      quote(bid = 100.0, ask = 100.2),
      nowMillis = MakerFirstOrderRouter.BUY_TIMEOUT_MS + 1,
    )
    assertTrue(timeout is MakerDecision.RePeg)

    val abort = MakerFirstOrderRouter.decide(
      state.copy(rePegCount = MakerFirstOrderRouter.MAX_REPEG),
      quote(bid = 100.3, ask = 100.4),
      nowMillis = 1_000L,
    )
    assertTrue(abort is MakerDecision.Abort)
  }

  @Test
  fun sellTimeoutFallsBackToTakerOnlyAboveMinExitTaker() {
    val state = MakerOrderState(MakerOrderSide.SELL, 105.0, submittedAtMillis = 0L)
    val canFallback = MakerFirstOrderRouter.decide(
      state,
      quote(ask = 106.0, bid = 102.5, minExitTaker = 102.0),
      nowMillis = MakerFirstOrderRouter.SELL_TIMEOUT_MS + 1,
    )
    assertTrue(canFallback is MakerDecision.FallbackTaker)

    val noFallback = MakerFirstOrderRouter.decide(
      state,
      quote(ask = 106.0, bid = 101.5, minExitTaker = 102.0),
      nowMillis = MakerFirstOrderRouter.SELL_TIMEOUT_MS + 1,
    )
    // Cannot take yet: stay maker by re-pegging (within the 2x limit).
    assertTrue(noFallback is MakerDecision.RePeg)
  }

  @Test
  fun idempotencyAndPostOnlySupport() {
    assertFalse(MakerFirstOrderRouter.canSubmit(activePending = true))
    assertTrue(MakerFirstOrderRouter.canSubmit(activePending = false))
    assertTrue(MakerFirstOrderRouter.supportsPostOnly(Exchange.BINANCE))
    assertFalse(MakerFirstOrderRouter.supportsPostOnly(Exchange.INDODAX))
    assertFalse(MakerFirstOrderRouter.supportsPostOnly(Exchange.HTX))
    // Post-only is only sent where the exchange support is verified.
    assertEquals(mapOf("timeInForce" to "GTX"), MakerFirstOrderRouter.postOnlyParams(Exchange.BINANCE))
    assertTrue(MakerFirstOrderRouter.postOnlyParams(Exchange.INDODAX).isEmpty())
    assertTrue(MakerFirstOrderRouter.postOnlyParams(Exchange.HTX).isEmpty())
  }
}
