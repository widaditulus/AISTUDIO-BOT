package com.example

import com.example.data.bot.BotRiskEvaluator
import com.example.model.BotConfig
import com.example.model.Exchange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S1: Spot is permanently NO_LOSS_SELL; Futures branch stays untouched until WP-S2. */
class SpotNoLossLockTest {

  @Test
  fun spotConfigToggleOff_isStillLockedToNoLossSell() {
    val cfg = BotConfig(
      targetExchange = Exchange.INDODAX,
      noLossSellEnabled = false,
      holdUntilProfitEnabled = false,
    )
    assertTrue(cfg.isProfitOnlyGuardActive)
  }

  @Test
  fun botRiskEvaluator_spotRemainsEffectivelyLocked() {
    val cfg = BotRiskEvaluator.normalizeAndValidateBotConfig(
      BotConfig(
        targetExchange = Exchange.INDODAX,
        noLossSellEnabled = false,
        holdUntilProfitEnabled = false,
      ),
    )
    assertTrue(cfg.isProfitOnlyGuardActive)
  }

  @Test
  fun marketModeIsSpot() {
    assertEquals(com.example.model.BotMarketMode.SPOT, BotConfig(targetExchange = Exchange.BINANCE).effectiveMarketMode)
  }

  @Test
  fun legacyFuturesFlag_isIgnoredSpotOnly() {
    // BEHAVIOR_CHANGE (WP-S2a): Futures is no longer an effective mode; legacy flag ignored.
    val cfg = BotConfig(
      targetExchange = Exchange.BINANCE,
      noLossSellEnabled = false,
      holdUntilProfitEnabled = false,
    )
    assertTrue(cfg.isProfitOnlyGuardActive)
  }
}
