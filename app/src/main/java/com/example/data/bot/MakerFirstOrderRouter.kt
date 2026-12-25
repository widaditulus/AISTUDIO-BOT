package com.example.data.bot

import com.example.model.Exchange

enum class MakerOrderSide { BUY, SELL }

data class MakerQuote(
  val bestBid: Double,
  val bestAsk: Double,
  val tickSize: Double,
  val minExitMaker: Double,
  val minExitTaker: Double,
)

data class MakerOrderState(
  val side: MakerOrderSide,
  val limitPrice: Double,
  val submittedAtMillis: Long,
  val rePegCount: Int = 0,
  val activePending: Boolean = true,
  /** Same identity as the tracked PendingOrder; one id is never recorded twice. */
  val clientOrderId: String = "",
)

sealed interface MakerDecision {
  data object Keep : MakerDecision
  data class RePeg(val newPrice: Double, val reason: String) : MakerDecision
  data class FallbackTaker(val reason: String) : MakerDecision
  data class Abort(val reason: String) : MakerDecision
}

object MakerFirstOrderRouter {
  const val MAX_REPEG = 2
  const val BUY_DRIFT_MAX_PCT = 0.25
  const val BUY_TIMEOUT_MS = 60_000L
  const val SELL_TIMEOUT_MS = 90_000L

  fun supportsPostOnly(exchange: Exchange): Boolean = exchange == Exchange.BINANCE

  /** Exchange-specific post-only parameters; empty when support is unverified. */
  fun postOnlyParams(exchange: Exchange): Map<String, String> =
    if (supportsPostOnly(exchange)) mapOf("timeInForce" to "GTX") else emptyMap()

  fun canSubmit(activePending: Boolean): Boolean = !activePending

  fun buyMakerPrice(quote: MakerQuote): Double {
    val bid = quote.bestBid.takeIf { it.isFinite() && it > 0.0 } ?: return 0.0
    val tick = quote.tickSize.takeIf { it.isFinite() && it > 0.0 } ?: return bid
    return if ((quote.bestAsk - bid) >= 2.0 * tick) bid + tick else bid
  }

  fun sellMakerPrice(quote: MakerQuote): Double {
    val ask = quote.bestAsk.takeIf { it.isFinite() && it > 0.0 } ?: return 0.0
    val tick = quote.tickSize.takeIf { it.isFinite() && it > 0.0 } ?: return ask
    val minExit = quote.minExitMaker.takeIf { it.isFinite() && it > 0.0 } ?: return ask
    // No safe maker SELL: pricing at minExit here would cross the ask (marketable taker).
    if (ask < minExit) return 0.0
    return (ask - tick).coerceIn(minExit, ask)
  }

  fun decide(
    state: MakerOrderState,
    quote: MakerQuote,
    nowMillis: Long,
  ): MakerDecision {
    val elapsed = (nowMillis - state.submittedAtMillis).coerceAtLeast(0L)
    return when (state.side) {
      MakerOrderSide.BUY -> {
        val limit = state.limitPrice.takeIf { it.isFinite() && it > 0.0 }
          ?: return MakerDecision.Abort("invalid-limit")
        val driftPct = kotlin.math.abs(quote.bestBid - limit) / limit * 100.0
        val timedOut = elapsed >= BUY_TIMEOUT_MS
        if (driftPct > BUY_DRIFT_MAX_PCT || timedOut) {
          if (state.rePegCount >= MAX_REPEG) {
            MakerDecision.Abort("max-repeg")
          } else {
            MakerDecision.RePeg(
              buyMakerPrice(quote),
              if (timedOut) "timeout" else "drift",
            )
          }
        } else {
          MakerDecision.Keep
        }
      }

      MakerOrderSide.SELL -> {
        if (elapsed >= SELL_TIMEOUT_MS) {
          if (quote.bestBid >= quote.minExitTaker && quote.minExitTaker > 0.0) {
            MakerDecision.FallbackTaker("timeout-net-exit")
          } else if (state.rePegCount < MAX_REPEG) {
            MakerDecision.RePeg(sellMakerPrice(quote), "timeout-repeg")
          } else {
            MakerDecision.Keep
          }
        } else {
          MakerDecision.Keep
        }
      }
    }
  }
}
