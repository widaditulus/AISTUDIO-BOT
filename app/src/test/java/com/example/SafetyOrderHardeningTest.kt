package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** SO2-4 hardening: reversal confirmation, cooldown and in-executor slot cap. */
class SafetyOrderHardeningTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  private fun baseState(idr: Double = 450_000_000.0): BotState = BotState(
    wallets = VirtualWallets(idrAvailable = idr, idrInitialCapital = idr),
    config = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = setOf("BTC/IDR"),
      maxOpenPositions = 3,
      capitalAllocationPct = 50,
      orderCapital = 75_000_000.0,
      noLossSellEnabled = true,
      holdUntilProfitEnabled = true,
    ),
  )

  @Test
  fun safetyOrder_blocksFallingKnife_withoutConfirmation() {
    // WP20: SO 2-4 tidak lagi mensyaratkan isLongEntryAuthorized penuh.
    // Average-down boleh jalan tanpa trigger entry baru, selama bukan BULL_TRAP
    // dan gerbang bearish tidak memblokir.
    assertTrue(engine.isSafetyOrderConfirmed(false, false, false))
    // bull trap or bearish gate also reject
    assertFalse(engine.isSafetyOrderConfirmed(true, true, false))
    assertFalse(engine.isSafetyOrderConfirmed(true, false, true))
    // clean SO confirmation: no bull trap, bearish gate clear
    assertTrue(engine.isSafetyOrderConfirmed(true, false, false))
  }

  @Test
  fun safetyOrder_respectsCooldown_betweenTranches() {
    var state = engine.openVirtualLongPosition(
      currentState = baseState(),
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000.0,
      capital = 15_000_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
      enforceWalletBalance = true,
    )
    val posId = state.openPositions.single().id
    val t0 = 1_000_000L

    state = engine.executeSmartRecoverySafetyOrder(
      currentState = state,
      positionId = posId,
      fillPrice = 950_000.0,
      safetyOrderCapital = 15_000_000.0,
      allocationPct = 20,
      settings = settings,
      nowMillis = t0,
    )
    assertEquals(2, state.openPositions.single().activeTranches)
    assertEquals(t0, state.openPositions.single().lastSafetyOrderAtMillis)

    val afterSo2 = state
    state = engine.executeSmartRecoverySafetyOrder(
      currentState = state,
      positionId = posId,
      fillPrice = 900_000.0,
      safetyOrderCapital = 22_500_000.0,
      allocationPct = 30,
      settings = settings,
      nowMillis = t0 + 2 * 60_000L,
    )
    assertEquals(afterSo2, state)

    state = engine.executeSmartRecoverySafetyOrder(
      currentState = state,
      positionId = posId,
      fillPrice = 900_000.0,
      safetyOrderCapital = 22_500_000.0,
      allocationPct = 30,
      settings = settings,
      nowMillis = t0 + 15 * 60_000L,
    )
    assertEquals(3, state.openPositions.single().activeTranches)
  }

  @Test
  fun safetyOrder_enforcesSlotBudgetCap_insideExecutor() {
    var state = engine.openVirtualLongPosition(
      currentState = baseState(idr = 10_000_000.0),
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000.0,
      capital = 4_500_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
      enforceWalletBalance = true,
    )
    val posId = state.openPositions.single().id
    val before = state

    // perSlotBudget = 10M × 50% ÷ 1 = 5M; 4.5M + 1M would exceed it.
    state = engine.executeSmartRecoverySafetyOrder(
      currentState = state,
      positionId = posId,
      fillPrice = 950_000.0,
      safetyOrderCapital = 1_000_000.0,
      allocationPct = 20,
      settings = settings,
      nowMillis = 1_000_000L,
    )
    assertEquals(before, state)
    assertEquals(1, state.openPositions.single().activeTranches)
  }
}
