package com.example

import com.example.ui.components.SpotUiPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-4 Option A / WP-S2e: Spot-only UI never implies an automatic stop-loss. */
class SpotUiPolicyTest {

  @Test
  fun spotHidesStopLoss() {
    assertFalse(SpotUiPolicy.showsStopLoss())
  }

  @Test
  fun spotHidesRiskReward() {
    assertFalse(SpotUiPolicy.showsRiskReward())
  }

  @Test
  fun spotWarningIsExplicitNoLossSell() {
    val text = SpotUiPolicy.SPOT_NO_SL_WARNING
    assertTrue(text.contains("Tanpa stop-loss otomatis"))
    assertTrue(text.contains("NO_LOSS_SELL"))
    assertTrue(text.contains("rugi tidak dibatasi"))
  }
}
