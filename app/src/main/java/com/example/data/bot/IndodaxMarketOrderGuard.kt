package com.example.data.bot

import java.math.BigDecimal
import java.math.RoundingMode

data class MarketOrderGuardResult(
  val allowed: Boolean,
  val reason: String = "",
  val expectedPrice: Double = 0.0,
  val slippagePct: Double = 0.0,
)

/**
 * Read-only pre-trade guard for Indodax MARKET orders.
 * - rejects stale reference prices before any POST,
 * - rejects missing/too-wide best bid/ask slippage,
 * - never changes order size (CapitalPlan stays upstream).
 */
object IndodaxMarketOrderGuard {
  const val DEFAULT_MAX_PRICE_AGE_MS = 120_000L
  const val DEFAULT_MAX_SLIPPAGE_PCT = 0.75

  fun evaluate(
    isBuy: Boolean,
    referencePrice: Double,
    referencePriceTimestampMs: Long,
    nowMillis: Long,
    maxPriceAgeMs: Long = DEFAULT_MAX_PRICE_AGE_MS,
    bestBidPrice: Double,
    bestAskPrice: Double,
    maxSlippagePct: Double = DEFAULT_MAX_SLIPPAGE_PCT,
  ): MarketOrderGuardResult {
    if (!referencePrice.isFinite() || referencePrice <= 0.0) {
      return MarketOrderGuardResult(false, "Harga acuan tidak valid.")
    }
    if (referencePriceTimestampMs <= 0L) {
      return MarketOrderGuardResult(
        allowed = false,
        reason = "Umur harga acuan tidak valid. Refresh harga sebelum order.",
      )
    }
    val ageMs = (nowMillis - referencePriceTimestampMs).coerceAtLeast(0L)
    val safeMaxAge = maxPriceAgeMs.coerceAtLeast(1_000L)
    if (ageMs > safeMaxAge) {
      return MarketOrderGuardResult(
        allowed = false,
        reason = "Harga acuan basi ($ageMs ms > $safeMaxAge ms). Refresh harga sebelum order.",
      )
    }

    val execPrice = if (isBuy) bestAskPrice else bestBidPrice
    if (!execPrice.isFinite() || execPrice <= 0.0) {
      return MarketOrderGuardResult(
        allowed = false,
        reason = if (isBuy) "Best Ask tidak tersedia untuk market BUY." else "Best Bid tidak tersedia untuk market SELL.",
      )
    }
    val rawSlipPct = if (isBuy) {
      ((execPrice - referencePrice) / referencePrice) * 100.0
    } else {
      ((referencePrice - execPrice) / referencePrice) * 100.0
    }
    val slippagePct = BigDecimal.valueOf(rawSlipPct.coerceAtLeast(0.0))
      .setScale(4, RoundingMode.HALF_UP)
      .toDouble()
    val safeMaxSlip = maxSlippagePct.takeIf { it.isFinite() && it > 0.0 } ?: DEFAULT_MAX_SLIPPAGE_PCT
    if (slippagePct > safeMaxSlip) {
      return MarketOrderGuardResult(
        allowed = false,
        reason = "Slippage ${slippagePct}% > batas ${safeMaxSlip}%.",
        expectedPrice = execPrice,
        slippagePct = slippagePct,
      )
    }
    return MarketOrderGuardResult(
      allowed = true,
      expectedPrice = execPrice,
      slippagePct = slippagePct,
    )
  }
}
