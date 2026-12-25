package com.example

import com.example.data.bot.MakerExecutionAction
import com.example.data.bot.MakerExecutionCoordinator
import com.example.data.bot.MakerExecutionSnapshot
import com.example.data.bot.MakerFirstOrderRouter
import com.example.data.bot.MakerOrderSide
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S8c: pure maker-first execution plan (cancel → re-peg / taker). */
class MakerExecutionCoordinatorTest {

  private fun snap(
    clientOrderId: String = "cid-1",
    nextClientOrderId: String = "cid-2",
    side: MakerOrderSide = MakerOrderSide.BUY,
    limitPrice: Double = 100.0,
    submittedAtMillis: Long = 0L,
    rePegCount: Int = 0,
    hasActivePending: Boolean = true,
    cancelConfirmed: Boolean = false,
    bestBid: Double = 100.0,
    bestAsk: Double = 100.2,
    tickSize: Double = 0.1,
    minExitMaker: Double = 100.5,
    minExitTaker: Double = 101.0,
    nowMillis: Long = 1_000L,
  ) = MakerExecutionSnapshot(
    clientOrderId = clientOrderId,
    nextClientOrderId = nextClientOrderId,
    side = side,
    limitPrice = limitPrice,
    submittedAtMillis = submittedAtMillis,
    rePegCount = rePegCount,
    hasActivePending = hasActivePending,
    cancelConfirmed = cancelConfirmed,
    bestBid = bestBid,
    bestAsk = bestAsk,
    tickSize = tickSize,
    minExitMaker = minExitMaker,
    minExitTaker = minExitTaker,
    nowMillis = nowMillis,
  )

  @Test
  fun keepsWhenNoActivePendingOrCancelAlreadyConfirmed() {
    assertEquals(MakerExecutionAction.Keep, MakerExecutionCoordinator.decide(snap(hasActivePending = false)))
    assertEquals(MakerExecutionAction.Keep, MakerExecutionCoordinator.decide(snap(cancelConfirmed = true)))
  }

  @Test
  fun rePegRequiresANewClientOrderId() {
    val drift = snap(bestBid = 100.3, bestAsk = 100.4)
    assertTrue(MakerExecutionCoordinator.decide(drift) is MakerExecutionAction.CancelThenRePeg)

    val missing = MakerExecutionCoordinator.decide(drift.copy(nextClientOrderId = ""))
    assertTrue(missing is MakerExecutionAction.Abort)

    val same = MakerExecutionCoordinator.decide(drift.copy(nextClientOrderId = "cid-1"))
    assertTrue(same is MakerExecutionAction.Abort)
  }

  @Test
  fun buyDriftPlansCancelThenRePegWithFreshId() {
    val action = MakerExecutionCoordinator.decide(snap(bestBid = 100.3, bestAsk = 100.4))
    assertEquals(
      MakerExecutionAction.CancelThenRePeg(
        cancelClientOrderId = "cid-1",
        newClientOrderId = "cid-2",
        newLimitPrice = 100.3,
        reason = "drift",
      ),
      action,
    )
  }

  @Test
  fun abortsAfterTwoRePegs() {
    val action = MakerExecutionCoordinator.decide(
      snap(
        rePegCount = MakerFirstOrderRouter.MAX_REPEG,
        bestBid = 100.3,
        bestAsk = 100.4,
      ),
    )
    assertTrue(action is MakerExecutionAction.Abort)
  }

  @Test
  fun takerFallbackOnlyWhenBestBidClearsMinExit() {
    val sellTimeout = snap(
      side = MakerOrderSide.SELL,
      limitPrice = 105.0,
      nowMillis = MakerFirstOrderRouter.SELL_TIMEOUT_MS + 1,
      bestBid = 102.5,
      bestAsk = 106.0,
      minExitTaker = 102.0,
    )
    assertEquals(
      MakerExecutionAction.CancelThenTaker(cancelClientOrderId = "cid-1", reason = "timeout-net-exit"),
      MakerExecutionCoordinator.decide(sellTimeout),
    )

    val belowFloor = MakerExecutionCoordinator.decide(sellTimeout.copy(bestBid = 101.5))
    assertTrue(belowFloor is MakerExecutionAction.CancelThenRePeg)
  }

  @Test
  fun abortsWhenMaxRePegReachedWithoutTakerFallback() {
    val action = MakerExecutionCoordinator.decide(
      snap(
        side = MakerOrderSide.SELL,
        limitPrice = 105.0,
        rePegCount = MakerFirstOrderRouter.MAX_REPEG,
        nowMillis = MakerFirstOrderRouter.SELL_TIMEOUT_MS + 1,
        bestBid = 101.5,
        bestAsk = 106.0,
        minExitTaker = 102.0,
      ),
    )
    assertTrue(action is MakerExecutionAction.Abort)
  }

  @Test
  fun postOnlyRejectFeedsFreshQuoteIntoTheSamePlanner() {
    val rejected = com.example.data.network.LimitOrderPlacementResult(
      outcome = com.example.data.network.LimitOrderPlacementOutcome.POST_ONLY_REJECTED,
      clientOrderId = "cid-1",
      message = "Order would immediately match",
    )
    val action = MakerExecutionCoordinator.decideAfterPostOnlyReject(
      rejected = rejected,
      snapshot = snap(bestBid = 100.3, bestAsk = 100.4),
    )
    assertTrue(action is MakerExecutionAction.CancelThenRePeg)
    assertEquals("cid-2", (action as MakerExecutionAction.CancelThenRePeg).newClientOrderId)
    assertTrue(action.reason.startsWith("post-only-reject"))

    val wrongOutcome = MakerExecutionCoordinator.decideAfterPostOnlyReject(
      rejected = rejected.copy(outcome = com.example.data.network.LimitOrderPlacementOutcome.REJECTED),
      snapshot = snap(bestBid = 100.3, bestAsk = 100.4),
    )
    assertTrue(wrongOutcome is MakerExecutionAction.Abort)
  }

  @Test
  fun gateKeepsMarketPlacementUntilEnabled() {
    assertFalse(com.example.data.bot.MakerFirstLiveGate.ENABLED)
    assertEquals(
      com.example.data.bot.LiveOrderPlacementMode.MARKET,
      com.example.data.bot.MakerFirstLiveGate.placementMode(hasLimitPrice = true, isEmergency = false),
    )
    // Emergency exits must never become limit/post-only.
    assertEquals(
      com.example.data.bot.LiveOrderPlacementMode.MARKET,
      com.example.data.bot.MakerFirstLiveGate.placementMode(hasLimitPrice = true, isEmergency = true),
    )
  }

  @Test
  fun blockedUserMessageSurfacesNextActionWithoutMarketFallback() {
    val blocked = com.example.data.bot.MakerLimitExecution.Blocked(
      reason = "post-only-rejected",
      nextAction = com.example.data.bot.MakerExecutionAction.CancelThenRePeg(
        cancelClientOrderId = "cid-1",
        newClientOrderId = "cid-2",
        newLimitPrice = 100.5,
        reason = "drift",
      ),
    )
    assertTrue(blocked.userMessage.contains("Re-peg"))
    assertTrue(blocked.userMessage.contains("cid-2".take(8)))
    assertFalse(blocked.userMessage.contains("MARKET BUY", ignoreCase = true))

    val aborted = com.example.data.bot.MakerLimitExecution.Blocked(
      reason = "post-only-rejected",
      nextAction = com.example.data.bot.MakerExecutionAction.Abort("max-repeg"),
    )
    assertTrue(aborted.userMessage.contains("max-repeg"))
  }

  @Test
  fun onlyNonEmergencySitesUseTheMakerGate() {
    val source = java.io.File("src/main/java/com/example/ui/QuantPulseViewModel.kt")
    assertTrue(source.isFile)
    val text = source.readText()
    // 5 non-emergency call sites + 1 helper definition.
    assertEquals(6, Regex("makerLimitOrMarket\\(").findAll(text).count())
    assertTrue(text.contains("gateEnabled = MakerFirstLiveGate.ENABLED"))

    fun bodyAfter(fn: String): String = text.substringAfter("fun $fn")
      .substringBefore("\n  private ")
      .substringBefore("\n  fun ")
    assertFalse(bodyAfter("emergencySellAllLivePositions").contains("makerLimitOrMarket("))
    assertFalse(bodyAfter("confirmEmergencyForceClose").contains("makerLimitOrMarket("))
  }
}
