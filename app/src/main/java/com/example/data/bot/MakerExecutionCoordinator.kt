package com.example.data.bot

/** Live maker-first stays OFF until limit-order placement is wired and verified end-to-end. */
object MakerFirstLiveGate {
  const val ENABLED: Boolean = false

  /**
   * Default path stays MARKET. Emergency exits are always MARKET, even after the gate opens.
   */
  fun placementMode(hasLimitPrice: Boolean, isEmergency: Boolean): LiveOrderPlacementMode =
    if (ENABLED && hasLimitPrice && !isEmergency) LiveOrderPlacementMode.LIMIT_MAKER else LiveOrderPlacementMode.MARKET
}

enum class LiveOrderPlacementMode { MARKET, LIMIT_MAKER }

/**
 * One decision point for an active maker order. All ids/prices are supplied by the caller so the
 * planner stays pure and testable; it never submits or cancels anything itself.
 */
data class MakerExecutionSnapshot(
  val clientOrderId: String,
  val nextClientOrderId: String,
  val side: MakerOrderSide,
  val limitPrice: Double,
  val submittedAtMillis: Long,
  val rePegCount: Int = 0,
  val hasActivePending: Boolean = false,
  /** A previous cancel was confirmed: the pair is unlocked for the next order. */
  val cancelConfirmed: Boolean = false,
  val bestBid: Double = 0.0,
  val bestAsk: Double = 0.0,
  val tickSize: Double = 0.0,
  val minExitMaker: Double = 0.0,
  val minExitTaker: Double = 0.0,
  val nowMillis: Long = 0L,
)

sealed interface MakerExecutionAction {
  data object Keep : MakerExecutionAction
  data class CancelThenRePeg(
    val cancelClientOrderId: String,
    val newClientOrderId: String,
    val newLimitPrice: Double,
    val reason: String,
  ) : MakerExecutionAction
  data class CancelThenTaker(val cancelClientOrderId: String, val reason: String) : MakerExecutionAction
  data class Abort(val reason: String) : MakerExecutionAction
}

object MakerExecutionCoordinator {
  const val MAX_REPEG: Int = MakerFirstOrderRouter.MAX_REPEG

  fun decide(snapshot: MakerExecutionSnapshot): MakerExecutionAction {
    val s = snapshot
    if (!s.hasActivePending || s.cancelConfirmed) return MakerExecutionAction.Keep
    if (s.nextClientOrderId.isBlank() || s.nextClientOrderId == s.clientOrderId) {
      return MakerExecutionAction.Abort("missing-new-client-order-id")
    }
    val elapsed = (s.nowMillis - s.submittedAtMillis).coerceAtLeast(0L)
    if (s.side == MakerOrderSide.SELL &&
      elapsed >= MakerFirstOrderRouter.SELL_TIMEOUT_MS &&
      s.rePegCount >= MAX_REPEG &&
      (s.minExitTaker <= 0.0 || s.bestBid < s.minExitTaker)
    ) {
      return MakerExecutionAction.Abort("max-repeg-no-taker")
    }

    val state = MakerOrderState(
      side = s.side,
      limitPrice = s.limitPrice,
      submittedAtMillis = s.submittedAtMillis,
      rePegCount = s.rePegCount,
      activePending = s.hasActivePending,
      clientOrderId = s.clientOrderId,
    )
    val quote = MakerQuote(
      bestBid = s.bestBid,
      bestAsk = s.bestAsk,
      tickSize = s.tickSize,
      minExitMaker = s.minExitMaker,
      minExitTaker = s.minExitTaker,
    )
    return when (val decision = MakerFirstOrderRouter.decide(state, quote, s.nowMillis)) {
      MakerDecision.Keep -> MakerExecutionAction.Keep
      is MakerDecision.RePeg -> {
        if (s.rePegCount >= MAX_REPEG) {
          MakerExecutionAction.Abort("max-repeg")
        } else {
          MakerExecutionAction.CancelThenRePeg(
            cancelClientOrderId = s.clientOrderId,
            newClientOrderId = s.nextClientOrderId,
            newLimitPrice = decision.newPrice,
            reason = decision.reason,
          )
        }
      }
      is MakerDecision.FallbackTaker -> {
        if (s.minExitTaker > 0.0 && s.bestBid >= s.minExitTaker) {
          MakerExecutionAction.CancelThenTaker(s.clientOrderId, decision.reason)
        } else {
          MakerExecutionAction.Abort("taker-below-net-exit")
        }
      }
      is MakerDecision.Abort -> MakerExecutionAction.Abort(decision.reason)
    }
  }

  /** After a definitive post-only reject the order never rested: re-plan from the fresh quote. */
  fun decideAfterPostOnlyReject(
    rejected: com.example.data.network.LimitOrderPlacementResult,
    snapshot: MakerExecutionSnapshot,
  ): MakerExecutionAction {
    if (!rejected.postOnlyRejected) return MakerExecutionAction.Abort("bukan-reject-post-only")
    if (snapshot.nextClientOrderId.isBlank() || snapshot.nextClientOrderId == snapshot.clientOrderId) {
      return MakerExecutionAction.Abort("missing-new-client-order-id")
    }
    val planned = decide(
      snapshot.copy(
        clientOrderId = rejected.clientOrderId.ifBlank { snapshot.clientOrderId },
        hasActivePending = true,
        cancelConfirmed = false,
      ),
    )
    return when (planned) {
      is MakerExecutionAction.CancelThenRePeg -> planned.copy(reason = "post-only-reject:${planned.reason}")
      is MakerExecutionAction.CancelThenTaker -> planned.copy(reason = "post-only-reject:${planned.reason}")
      else -> planned
    }
  }
}
