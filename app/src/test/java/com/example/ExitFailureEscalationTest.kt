package com.example

import com.example.data.bot.ExitFailurePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-7: bounded SELL retries with safe quantity clamp. */
class ExitFailureEscalationTest {

  @Test
  fun safeSell_clampsToFreeBalance() {
    val res = ExitFailurePolicy.resolveSafeSellQty(
      acquiredCoinQty = 10.0,
      freeBaseQty = 6.0,
      minQty = 0.1,
    )
    assertEquals(6.0, res.qty, 0.0)
    assertFalse(res.isQtyMismatch)
    assertTrue(res.reason.contains("clamp"))
  }

  @Test
  fun safeSell_belowMinMarksQtyMismatch() {
    val res = ExitFailurePolicy.resolveSafeSellQty(
      acquiredCoinQty = 10.0,
      freeBaseQty = 0.05,
      minQty = 0.1,
    )
    assertEquals(0.0, res.qty, 0.0)
    assertTrue(res.isQtyMismatch)
    assertTrue(res.reason.contains("minimum"))
  }

  @Test
  fun safeSell_zeroFreeIsMismatch() {
    val res = ExitFailurePolicy.resolveSafeSellQty(10.0, 0.0, 0.1)
    assertTrue(res.isQtyMismatch)
    assertEquals(0.0, res.qty, 0.0)
  }

  @Test
  fun backoff_isExponentialAndCapped() {
    assertEquals(15_000L, ExitFailurePolicy.backoffMs(1))
    assertEquals(30_000L, ExitFailurePolicy.backoffMs(2))
    assertEquals(60_000L, ExitFailurePolicy.backoffMs(3))
    assertEquals(120_000L, ExitFailurePolicy.backoffMs(4))
    assertEquals(300_000L, ExitFailurePolicy.backoffMs(20))
  }

  @Test
  fun exhausted_afterMaxAttempts() {
    assertFalse(ExitFailurePolicy.isExhausted(4))
    assertTrue(ExitFailurePolicy.isExhausted(5))
    assertTrue(ExitFailurePolicy.isExhausted(9))
  }
}
