package com.example

import com.example.data.bot.BotEntryGuard
import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.buildCapitalPlan
import com.example.model.ActiveSlotStatus
import com.example.model.AppSettings
import com.example.model.AssetTierTag
import com.example.model.BotConfig
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.VirtualWallets
import com.example.model.toPositionSlotMetrics
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exact 4-tranche capital contract: 20 / 20 / 30 / 30 = 100% per slot. */
class MasterCapitalTrancheSpecTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()
  private val pairs = setOf("SOL/IDR", "ETH/IDR", "BTC/IDR")

  private fun baseState(): BotState = BotState(
    wallets = VirtualWallets(idrAvailable = 450_000_000.0, idrInitialCapital = 450_000_000.0),
    config = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = pairs,
      maxOpenPositions = 3,
      capitalAllocationPct = 50,
      orderCapital = 75_000_000.0,
      noLossSellEnabled = true,
      holdUntilProfitEnabled = true,
    ),
  )

  @Test
  fun master_firstEntryUsesExactlyTwentyPercent() {
    val plan = buildCapitalPlan(450_000_000.0, 0.0, 50, 3, "IDR")
    assertEquals(0, plan.totalEquity.compareTo(BigDecimal("450000000")))
    assertEquals(0, plan.allocatedEquity.compareTo(BigDecimal("225000000")))
    assertEquals(0, plan.reserveCash.compareTo(BigDecimal("225000000")))
    assertEquals(0, plan.perSlotBudget.compareTo(BigDecimal("75000000")))
    assertEquals(0, plan.tranche1Capital.compareTo(BigDecimal("15000000")))
    assertEquals(0, plan.totalSafetyOrderBudget.compareTo(BigDecimal("60000000")))

    var state = baseState()
    pairs.forEachIndexed { idx, pair ->
      val executorPlan = engine.resolveCapitalPlan(
        cfg = state.config,
        state = state,
        freeCash = state.wallets.idrAvailable,
        quote = "IDR",
        isLive = false,
      )
      assertEquals(0, executorPlan.perSlotBudget.compareTo(BigDecimal("75000000")))
      state = engine.openVirtualLongPosition(
        currentState = state,
        exchange = Exchange.INDODAX,
        pair = pair,
        entryPrice = 1_000_000.0 + idx,
        capital = executorPlan.tranche1Capital.toDouble(),
        signalScore = 70,
        entryTfLabel = "5m",
        settings = settings,
        enforceWalletBalance = true,
      )
    }

    assertEquals(3, state.openPositions.size)
    assertEquals(45_000_000.0, state.openPositions.sumOf { it.capitalAllocated }, 0.0)
    assertEquals(405_000_000.0, state.wallets.idrAvailable, 0.0)
    assertTrue(state.openPositions.all { it.activeTranches == 1 && it.maxTranches == 4 })
    assertTrue(state.openPositions.all { it.trancheCapitalPctUsed == 20 })
  }

  @Test
  fun master_slotRemainingEntries_exactCountsAndAmounts() {
    val plan = buildCapitalPlan(450_000_000.0, 0.0, 50, 3, "IDR")

    val t1 = plan.slotState(1)
    assertEquals(0, t1.usedCapital.compareTo(BigDecimal("15000000")))
    assertEquals(0, t1.remainingSoBudget.compareTo(BigDecimal("60000000")))
    assertEquals(3, t1.remainingEntriesCount)
    assertEquals(
      listOf("15000000", "22500000", "22500000"),
      t1.remainingEntryAmounts.map { it.toPlainString() },
    )

    val so2 = plan.slotState(2)
    assertEquals(0, so2.usedCapital.compareTo(BigDecimal("30000000")))
    assertEquals(0, so2.remainingSoBudget.compareTo(BigDecimal("45000000")))
    assertEquals(2, so2.remainingEntriesCount)
    assertEquals(listOf("22500000", "22500000"), so2.remainingEntryAmounts.map { it.toPlainString() })

    val so3 = plan.slotState(3)
    assertEquals(0, so3.usedCapital.compareTo(BigDecimal("52500000")))
    assertEquals(0, so3.remainingSoBudget.compareTo(BigDecimal("22500000")))
    assertEquals(1, so3.remainingEntriesCount)
    assertEquals(listOf("22500000"), so3.remainingEntryAmounts.map { it.toPlainString() })

    val so4 = plan.slotState(4)
    assertEquals(0, so4.usedCapital.compareTo(BigDecimal("75000000")))
    assertEquals(0, so4.remainingSoBudget.compareTo(BigDecimal.ZERO))
    assertEquals(0, so4.remainingEntriesCount)
    assertTrue(so4.remainingEntryAmounts.isEmpty())

    // A 5th tranche is coerced back to 4/4: no extra bullet.
    val fifth = plan.slotState(5)
    assertEquals(4, fifth.trancheCount)
    assertEquals(0, fifth.remainingSoBudget.compareTo(BigDecimal.ZERO))
    assertTrue(fifth.remainingEntryAmounts.isEmpty())
  }

  @Test
  fun master_safetyOrders_lowerAverageEntryAndNeverExceedSlotBudget() {
    var state = baseState()
    val pair = "BTC/IDR"
    state = engine.openVirtualLongPosition(
      currentState = state,
      exchange = Exchange.INDODAX,
      pair = pair,
      entryPrice = 1_000_000.0,
      capital = 15_000_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
      enforceWalletBalance = true,
    )
    val posId = state.openPositions.single().id
    var previousAvg = state.openPositions.single().entryPrice

    val soCaps = listOf(15_000_000.0, 22_500_000.0, 22_500_000.0)
    val fills = listOf(950_000.0, 900_000.0, 850_000.0)
    soCaps.forEachIndexed { idx, cap ->
      state = engine.executeSmartRecoverySafetyOrder(
        currentState = state,
        positionId = posId,
        fillPrice = fills[idx],
        safetyOrderCapital = cap,
        allocationPct = CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT[idx + 1],
        settings = settings,
        nowMillis = 2_000_000L + idx * 15L * 60_000L,
      )
      val pos = state.openPositions.single()
      assertTrue("avg entry must fall after SO${idx + 2}", pos.entryPrice < previousAvg)
      previousAvg = pos.entryPrice
      assertTrue(pos.capitalAllocated <= 75_000_000.0 + 1e-6)
    }
    val finalPos = state.openPositions.single()
    assertEquals(4, finalPos.activeTranches)
    assertEquals(75_000_000.0, finalPos.capitalAllocated, 1e-6)

    val beforeFifth = state
    state = engine.executeSmartRecoverySafetyOrder(
      currentState = state,
      positionId = posId,
      fillPrice = 800_000.0,
      safetyOrderCapital = 22_500_000.0,
      allocationPct = 30,
      settings = settings,
      nowMillis = 2_000_000L + 4 * 15L * 60_000L,
    )
    assertEquals(beforeFifth, state)
  }

  @Test
  fun master_executorLabel_matchesEnginePerSlotBudget() {
    val state = baseState()
    val plan = buildCapitalPlan(
      freeCash = state.wallets.idrAvailable,
      activeUsedCapital = 0.0,
      allocationPct = state.config.capitalAllocationPct,
      activeSlots = state.config.activePairs.size,
      quoteCurrency = "IDR",
    )
    val executor = engine.resolveCapitalPlan(
      cfg = state.config,
      state = state,
      freeCash = state.wallets.idrAvailable,
      quote = "IDR",
      isLive = false,
    )
    assertEquals(0, executor.perSlotBudget.compareTo(plan.perSlotBudget))
    assertEquals(0, executor.perSlotBudget.compareTo(BigDecimal("75000000")))
    assertTrue(executor.perSlotBudget.compareTo(BigDecimal("67500000")) != 0)
  }

  @Test
  fun ssot_t0_usedCapitalIsZero_andEqualsRemainingSoBudget() {
    val t0 = ActiveSlotStatus(
      slotIndex = 3,
      pair = "RIVER/IDR",
      tierTag = AssetTierTag.ALTCOIN_POTENSIAL,
      allocatedCapital = 52_500_000.0,
      quoteCurrency = "IDR",
      executionStatus = "MENUNGGU JEJAK LIKUIDITAS",
      trancheCount = 0,
      maxTranches = 4,
      remainingSoBudget = 52_500_000.0,
      remainingEntriesCount = 4,
      nextSoAmount = 10_500_000.0,
    )
    val m0 = t0.toPositionSlotMetrics()
    assertEquals(0.0, m0.usedCapital, 0.0)
    assertEquals(52_500_000.0, m0.remainingSoBudget, 0.0)
    assertEquals(4, m0.remainingEntriesCount)
    assertEquals(10_500_000.0, m0.nextSoAmount, 0.0)
    assertTrue(m0.isConsistent)

    val t1 = t0.copy(
      trancheCount = 1,
      allocatedCapital = 10_500_000.0,
      remainingSoBudget = 42_000_000.0,
      remainingEntriesCount = 3,
      nextSoAmount = 10_500_000.0,
    )
    val m1 = t1.toPositionSlotMetrics()
    assertEquals(10_500_000.0, m1.usedCapital, 0.0)
    assertEquals(42_000_000.0, m1.remainingSoBudget, 0.0)
    assertTrue(m1.isConsistent)
  }

  @Test
  fun ssot_openPosition_matchesSlotCardAndPositionTab() {
    val t1Slot = ActiveSlotStatus(
      slotIndex = 1,
      pair = "BTC/IDR",
      tierTag = AssetTierTag.UTAMA_BTC_ETH,
      allocatedCapital = 10_500_000.0,
      quoteCurrency = "IDR",
      executionStatus = "HOLDING PROFIT TARGET",
      trancheCount = 1,
      maxTranches = 4,
      slotBudget = 52_500_000.0,
      remainingSoBudget = 42_000_000.0,
      remainingEntriesCount = 3,
      nextSoAmount = 10_500_000.0,
      positionId = "pos-1",
    )
    val slotCard = t1Slot.toPositionSlotMetrics()
    // The Posisi tab looks the slot up by positionId and converts the SAME object.
    val positionTab = listOf(t1Slot)
      .first { it.positionId == "pos-1" }
      .toPositionSlotMetrics()

    assertEquals(slotCard, positionTab)
    assertEquals(52_500_000.0, slotCard.usedCapital + slotCard.remainingSoBudget, 0.0)
    assertEquals(3, slotCard.remainingEntriesCount)
    assertEquals(10_500_000.0, slotCard.nextSoAmount, 0.0)
    assertTrue(slotCard.isConsistent)
  }

  @Test
  fun manualBuyButton_displaysExactPairSentToExecutor() {
    val cfg = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = setOf("BTC/IDR", "SKYAI/IDR"),
    )
    val pair = BotEntryGuard.resolveManualBuyPair(Exchange.INDODAX, "SKYAI/IDR", cfg)
    assertEquals("SKYAI/IDR", pair)
    assertEquals(
      "Beli Simulasi (SKYAI/IDR)",
      BotEntryGuard.manualBuyButtonLabel(pair, isLive = false, exchange = Exchange.INDODAX),
    )
    // Different exchange selection falls back to the first active pair, same as executor.
    assertEquals(
      "BTC/IDR",
      BotEntryGuard.resolveManualBuyPair(Exchange.BINANCE, "ETH/USDT", cfg),
    )
  }

  @Test
  fun master_usedPlusFreeCash_equalsTotalEquity() {
    var state = baseState()
    pairs.forEach { pair ->
      state = engine.openVirtualLongPosition(
        currentState = state,
        exchange = Exchange.INDODAX,
        pair = pair,
        entryPrice = 1_000_000.0,
        capital = 15_000_000.0,
        signalScore = 70,
        entryTfLabel = "5m",
        settings = settings,
        enforceWalletBalance = true,
      )
    }
    val posId = state.openPositions.first().id
    state = engine.executeSmartRecoverySafetyOrder(
      currentState = state,
      positionId = posId,
      fillPrice = 950_000.0,
      safetyOrderCapital = 15_000_000.0,
      allocationPct = 20,
      settings = settings,
    )

    val activeUsed = state.openPositions.sumOf { it.capitalAllocated }
    val plan = buildCapitalPlan(
      freeCash = state.wallets.idrAvailable,
      activeUsedCapital = activeUsed,
      allocationPct = 50,
      activeSlots = 3,
      quoteCurrency = "IDR",
    )
    assertEquals(0, plan.totalEquity.compareTo(BigDecimal("450000000")))
    assertEquals(450_000_000.0, activeUsed + state.wallets.idrAvailable, 1e-6)
  }
}
