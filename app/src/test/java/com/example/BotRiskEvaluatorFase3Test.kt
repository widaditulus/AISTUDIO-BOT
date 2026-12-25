package com.example

import com.example.data.bot.BotRiskEvaluator
import com.example.data.bot.CapitalAmmoGuard
import com.example.data.bot.MultiSlotPortfolioManager
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BotRiskEvaluatorFase3Test {

  @Test
  fun antiCutlossSummary_marksRiskUnboundedWithDisclosure() {
    val summary = BotRiskEvaluator.computeRiskRewardSummary(
      stopLossPct = 2.0,
      takeProfitPct = 3.5,
      feeProfile = AppSettings().defaultOfficialProfileFor(Exchange.INDODAX),
      orderCapital = 1_000_000.0,
      antiCutlossEnabled = true,
    )

    assertTrue(summary.isAntiCutlossRiskUnbounded)
    assertTrue(summary.riskDisclosureNote.contains("tidak terbatas"))
    assertEquals(0.0, summary.riskRewardRatio, 1e-9)
  }

  @Test
  fun evaluateEntryRiskGate_usesEstimatedStartOfDayEquityForDailyDrawdown() {
    val now = 1_765_000_000_000L
    val lossTrade = ClosedTradeRecord(
      id = "t-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 100.0,
      exitPrice = 96.0,
      coinQty = 100.0,
      capitalAllocated = 10_000_000.0,
      grossProceeds = 9_600_000.0,
      entryFeeTax = 20_000.0,
      exitFeeTax = 40_000.0,
      totalFeeTax = 60_000.0,
      grossPnlValue = -400_000.0,
      netPnlValue = -460_000.0,
      netPnlPct = -4.6,
      exitReason = "Manual",
      closedAtLabel = "09:00:00 WIB",
      closedAtMillis = now - 60_000L,
      isLiveOrder = false,
      quoteCurrency = "IDR",
    )
    // Available cash after -460k loss is 9_540_000 -> start-of-day equity estimated = 10_000_000
    val botState = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
        maxDailyLossPercent = 3.5,
      ),
      wallets = VirtualWallets(idrAvailable = 9_540_000.0, idrInitialCapital = 20_000_000.0),
      closedTrades = listOf(lossTrade),
    )

    val gate = BotRiskEvaluator.evaluateEntryRiskGate(
      botState = botState,
      pair = "BTC/IDR",
      nowMillis = now,
    )

    assertFalse(gate.allowed)
    assertEquals("DAILY_LOSS_LIMIT", gate.reasonCode)
    assertEquals(4.6, gate.dailyDrawdownPct, 0.05)
  }

  @Test
  fun recommendedMaxSlots_matchesExchangeProfilesAndHardCap7() {
    assertEquals(2, MultiSlotPortfolioManager.recommendedMaxSlotsForExchange(Exchange.INDODAX))
    assertEquals(5, MultiSlotPortfolioManager.recommendedMaxSlotsForExchange(Exchange.BINANCE))
    assertEquals(5, MultiSlotPortfolioManager.recommendedMaxSlotsForExchange(Exchange.HTX))
    assertEquals(7, MultiSlotPortfolioManager.ABSOLUTE_MAX_SLOTS)
    assertEquals(7, CapitalAmmoGuard.ABSOLUTE_MAX_SLOTS)
    assertEquals(2, CapitalAmmoGuard.recommendedMaxSlotsForExchange(Exchange.INDODAX))
  }
}
