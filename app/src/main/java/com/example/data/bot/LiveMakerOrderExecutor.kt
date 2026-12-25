package com.example.data.bot

import com.example.data.network.LimitOrderPlacementResult
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder

data class MakerLimitRequest(
  val exchange: Exchange,
  val pair: String,
  val side: MakerOrderSide,
  val coinQty: Double,
  val limitPrice: Double,
  val bestBid: Double,
  val bestAsk: Double,
  val tickSize: Double,
  val minProfitableExit: Double,
  val passesNetFloor: Boolean,
  val clientOrderId: String,
  val nextClientOrderId: String = "",
  val isEmergency: Boolean = false,
)

sealed interface MakerLimitExecution {
  data object UseMarket : MakerLimitExecution
  data class Submitted(
    val state: BotState,
    val placement: LimitOrderPlacementResult,
    val limitPrice: Double,
    val postOnly: Boolean,
  ) : MakerLimitExecution
  data class Blocked(
    val reason: String,
    val nextAction: MakerExecutionAction? = null,
  ) : MakerLimitExecution {
    /** Actionable status for the UI; never suggests a silent MARKET fallback. */
    val userMessage: String
      get() {
        val hint = when (val action = nextAction) {
          is MakerExecutionAction.CancelThenRePeg ->
            " Re-peg disarankan: id baru ${action.newClientOrderId.take(8)} di harga ${action.newLimitPrice}."
          is MakerExecutionAction.CancelThenTaker ->
            " Fallback taker hanya setelah cancel final dan min exit tercapai."
          is MakerExecutionAction.Abort -> " Order dihentikan: ${action.reason}."
          else -> ""
        }
        return "$reason.$hint"
      }
  }
}

/**
 * Gate for live limit orders: emergency paths always stay MARKET, the global flag keeps
 * MARKET by default, and post-only is only sent where the exchange supports it.
 */
class LiveMakerOrderExecutor {
  suspend fun execute(
    state: BotState,
    request: MakerLimitRequest,
    persist: suspend (BotState) -> Boolean,
    place: suspend (PendingOrder, Boolean) -> LimitOrderPlacementResult,
    gateEnabled: Boolean = MakerFirstLiveGate.ENABLED,
  ): MakerLimitExecution {
    if (request.isEmergency) return MakerLimitExecution.UseMarket
    if (!gateEnabled) return MakerLimitExecution.UseMarket
    if (request.clientOrderId.isBlank()) return MakerLimitExecution.Blocked("client-order-id-kosong")

    val quote = MakerQuote(
      bestBid = request.bestBid,
      bestAsk = request.bestAsk,
      tickSize = request.tickSize,
      minExitMaker = request.minProfitableExit,
      minExitTaker = request.minProfitableExit,
    )
    val price = when (request.side) {
      MakerOrderSide.BUY -> MakerFirstOrderRouter.buyMakerPrice(quote)
      MakerOrderSide.SELL -> MakerFirstOrderRouter.sellMakerPrice(quote)
    }
    if (!price.isFinite() || price <= 0.0) return MakerLimitExecution.Blocked("harga-maker-tidak-valid")
    if (request.side == MakerOrderSide.BUY && !request.passesNetFloor) {
      return MakerLimitExecution.Blocked("net-floor")
    }
    if (request.side == MakerOrderSide.SELL) {
      if (!request.minProfitableExit.isFinite() || request.minProfitableExit <= 0.0) {
        return MakerLimitExecution.Blocked("min-exit-tidak-valid")
      }
      if (price < request.minProfitableExit) {
        return MakerLimitExecution.Blocked("no-loss-sell-floor")
      }
    }

    val postOnly = MakerFirstOrderRouter.supportsPostOnly(request.exchange)
    val pending = PendingOrder(
      clientOrderId = request.clientOrderId,
      exchange = request.exchange,
      pair = request.pair,
      side = request.side.name,
      createdAtMillis = System.currentTimeMillis(),
      sentCoinQty = request.coinQty,
      sentQuoteAmount = request.coinQty * price,
      isMaker = true,
    )
    val outcome = LiveLimitOrderSubmitter.submit(state, pending, persist) { tracked ->
      place(tracked, postOnly)
    }
    val placement = outcome.placement
      ?: return MakerLimitExecution.Blocked(
        if (outcome.persistFailed) "persist-gagal" else "pending-lock",
      )
    if (placement.postOnlyRejected) {
      val next = MakerExecutionCoordinator.decideAfterPostOnlyReject(
        rejected = placement,
        snapshot = MakerExecutionSnapshot(
          clientOrderId = pending.clientOrderId,
          nextClientOrderId = request.nextClientOrderId,
          side = request.side,
          limitPrice = request.limitPrice,
          submittedAtMillis = 0L,
          rePegCount = 0,
          hasActivePending = true,
          bestBid = request.bestBid,
          bestAsk = request.bestAsk,
          tickSize = request.tickSize,
          minExitMaker = request.minProfitableExit,
          minExitTaker = request.minProfitableExit,
          nowMillis = System.currentTimeMillis(),
        ),
      )
      return MakerLimitExecution.Blocked("post-only-rejected", next)
    }
    return when (placement.outcome) {
      com.example.data.network.LimitOrderPlacementOutcome.ACCEPTED ->
        MakerLimitExecution.Submitted(outcome.state, placement, price, postOnly)
      com.example.data.network.LimitOrderPlacementOutcome.REJECTED ->
        MakerLimitExecution.Blocked("exchange-rejected")
      com.example.data.network.LimitOrderPlacementOutcome.AMBIGUOUS ->
        MakerLimitExecution.Blocked("exchange-ambiguous")
      com.example.data.network.LimitOrderPlacementOutcome.POST_ONLY_REJECTED ->
        MakerLimitExecution.Blocked("post-only-rejected")
    }
  }
}
