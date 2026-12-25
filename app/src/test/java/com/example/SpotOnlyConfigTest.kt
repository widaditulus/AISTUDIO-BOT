package com.example

import com.example.model.BotConfig
import com.example.model.BotMarketMode
import com.example.model.Exchange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spot-only product invariants after the legacy market fields were removed. */
class SpotOnlyConfigTest {

  @Test
  fun spotConfigLocksNoLoss() {
    val cfg = BotConfig(targetExchange = Exchange.BINANCE)
    assertTrue(cfg.isSpotNoLossLocked)
    assertTrue(cfg.isProfitOnlyGuardActive)
  }

  @Test
  fun marketModeIsAlwaysSpot() {
    val cfg = BotConfig(targetExchange = Exchange.BINANCE)
    assertEquals(BotMarketMode.SPOT, cfg.effectiveMarketMode)
  }
}
