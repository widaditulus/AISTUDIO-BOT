package com.example

import com.example.data.bot.BotRiskEvaluator
import com.example.data.bot.MultiExchangeCostGuard
import com.example.model.BotConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/** WP-10d: hard 7-slot clamp and a dynamic profit-floor label. */
class ConfigHardeningTest {

  @Test
  fun maxOpenPositions_clampedToAbsoluteSeven() {
    assertEquals(7, BotRiskEvaluator.normalizeAndValidateBotConfig(BotConfig(maxOpenPositions = 99)).maxOpenPositions)
    assertEquals(1, BotRiskEvaluator.normalizeAndValidateBotConfig(BotConfig(maxOpenPositions = 0)).maxOpenPositions)
    assertEquals(3, BotRiskEvaluator.normalizeAndValidateBotConfig(BotConfig(maxOpenPositions = 3)).maxOpenPositions)
  }

  @Test
  fun profitFloorLabel_isDynamicFromConstant() {
    assertEquals("+0.80% Net", MultiExchangeCostGuard.profitFloorLabel())
  }
}
