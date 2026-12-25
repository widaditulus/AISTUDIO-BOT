package com.example

import com.example.data.bot.resolveSafetyOrderFillPrice
import com.example.data.network.normalizeCandleFetchLimit
import com.example.data.quant.isStrategyAccuracyEligible
import com.example.ui.liveMacroBlocked
import com.example.ui.requiresLiveCostGate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S7: 5 regression proofs (red first, then green). */
class WpS7RegressionTest {

  @Test
  fun safetyOrderFill_usesTriggerOrOpen_neverCandleLow() {
    // Gap down: open is below trigger -> fill at open.
    assertEquals(90.0, resolveSafetyOrderFillPrice(barOpen = 90.0, barLow = 80.0, triggerPrice = 95.0)!!, 0.0)
    // Normal intrabar touch: fill exactly at trigger, not the best low.
    assertEquals(95.0, resolveSafetyOrderFillPrice(barOpen = 100.0, barLow = 90.0, triggerPrice = 95.0)!!, 0.0)
    assertNull(resolveSafetyOrderFillPrice(barOpen = 100.0, barLow = 96.0, triggerPrice = 95.0))
  }

  @Test
  fun ema200Path_requestsAtLeast200Candles() {
    assertEquals(300, normalizeCandleFetchLimit(300))
    assertTrue(normalizeCandleFetchLimit(220) >= 200)
  }

  @Test
  fun singlePairLive_requiresCostGate() {
    assertTrue(requiresLiveCostGate(autoAltcoinMode = false))
    assertTrue(requiresLiveCostGate(autoAltcoinMode = true))
  }

  @Test
  fun macroGate_isBearishEntryGateOnly() {
    // H4 downtrend alone must not double-block beyond BearishEntryGate.
    assertFalse(
      liveMacroBlocked(
        bearishGateBlocked = false,
        h4Down = true,
        d1Down = false,
        macroGuardrailEnabled = true,
      ),
    )
    assertTrue(
      liveMacroBlocked(
        bearishGateBlocked = true,
        h4Down = false,
        d1Down = false,
        macroGuardrailEnabled = true,
      ),
    )
  }

  @Test
  fun smallSample_isNeverValidated() {
    assertFalse(isStrategyAccuracyEligible(total = 2, winRatePct = 50.0, avgNet = 0.1))
    assertFalse(isStrategyAccuracyEligible(total = 29, winRatePct = 60.0, avgNet = 0.2))
    assertTrue(isStrategyAccuracyEligible(total = 30, winRatePct = 55.0, avgNet = 0.2))
  }
}
