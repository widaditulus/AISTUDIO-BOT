package com.example

import com.example.data.bot.LiveSafetyOrderInput
import com.example.data.bot.LiveSafetyOrderPolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S3 adversarial guards before a live SO can be sent. */
class LiveSafetyOrderPolicyTest {

  private fun input(
    pending: Boolean = false,
    corrupt: Boolean = false,
    activeTranches: Int = 1,
    lastSoAt: Long = 0L,
    now: Long = 10_000_000L,
    currentPrice: Double = 97.0,
    gate: Boolean = true,
    freeCash: Double = 1_000.0,
    nextSo: Double = 150.0,
    used: Double = 150.0,
    slot: Double = 750.0,
  ) = LiveSafetyOrderInput(
    hasActivePendingOrder = pending,
    pendingOrdersCorrupt = corrupt,
    activeTranches = activeTranches,
    maxTranches = 4,
    lastSafetyOrderAtMillis = lastSoAt,
    nowMillis = now,
    cooldownMs = 15L * 60_000L,
    lastEntryPrice = 100.0,
    currentPrice = currentPrice,
    requiredDrawdownPct = 2.5,
    bearishGateAllows = gate,
    freeCash = freeCash,
    nextSoCapital = nextSo,
    usedCapital = used,
    perSlotBudget = slot,
  )

  @Test
  fun eligibleWhenAllGuardsPass() {
    assertTrue(LiveSafetyOrderPolicy.evaluate(input()).allowed)
  }

  @Test
  fun blocksOnActivePendingOrder() {
    assertFalse(LiveSafetyOrderPolicy.evaluate(input(pending = true)).allowed)
  }

  @Test
  fun blocksOnCorruptPendingOrders() {
    assertFalse(LiveSafetyOrderPolicy.evaluate(input(corrupt = true)).allowed)
  }

  @Test
  fun blocksDuringCooldown() {
    val res = LiveSafetyOrderPolicy.evaluate(input(lastSoAt = 9_500_000L, now = 10_000_000L))
    assertFalse(res.allowed)
  }

  @Test
  fun blocksWhenDrawdownNotMet() {
    val res = LiveSafetyOrderPolicy.evaluate(input(currentPrice = 99.0))
    assertFalse(res.allowed)
  }

  @Test
  fun blocksWhenBearishGateRejects() {
    assertFalse(LiveSafetyOrderPolicy.evaluate(input(gate = false)).allowed)
  }

  @Test
  fun blocksWhenFreeCashInsufficient() {
    assertFalse(LiveSafetyOrderPolicy.evaluate(input(freeCash = 100.0, nextSo = 150.0)).allowed)
  }

  @Test
  fun blocksWhenSlotBudgetWouldExceed() {
    assertFalse(LiveSafetyOrderPolicy.evaluate(input(used = 700.0, nextSo = 150.0, slot = 750.0)).allowed)
  }

  @Test
  fun blocksWhenMaxTranchesReached() {
    assertFalse(LiveSafetyOrderPolicy.evaluate(input(activeTranches = 4)).allowed)
  }
}
