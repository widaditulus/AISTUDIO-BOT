package com.example.data.bot

import java.math.BigDecimal
import java.math.RoundingMode

data class SafeSellQuantity(
  val qty: Double,
  val isQtyMismatch: Boolean,
  val reason: String,
)

/**
 * Bounded, persistent retry policy for live SELL failures plus a safe quantity
 * clamp against the exchange's freshest free balance.
 */
object ExitFailurePolicy {
  const val MAX_ATTEMPTS = 5
  const val BASE_BACKOFF_MS = 15_000L
  const val MAX_BACKOFF_MS = 5L * 60_000L
  private val QTY_TOLERANCE = BigDecimal("0.00000001")

  fun backoffMs(failureCount: Int): Long {
    val count = failureCount.coerceAtLeast(1)
    val exp = BASE_BACKOFF_MS * (1L shl (count - 1).coerceAtMost(10))
    return exp.coerceIn(BASE_BACKOFF_MS, MAX_BACKOFF_MS)
  }

  fun nextRetryAtMillis(nowMillis: Long, failureCount: Int): Long =
    nowMillis + backoffMs(failureCount)

  fun isExhausted(failureCount: Int): Boolean = failureCount >= MAX_ATTEMPTS

  /**
   * qty = min(acquiredCoinQty, freeBalance). Below the exchange min lot/notional
   * quantity => QTY_MISMATCH (no retry loop).
   */
  fun resolveSafeSellQty(
    acquiredCoinQty: Double,
    freeBaseQty: Double,
    minQty: Double,
  ): SafeSellQuantity {
    val acquired = BigDecimal.valueOf(acquiredCoinQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
    val free = BigDecimal.valueOf(freeBaseQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
    val minLot = BigDecimal.valueOf(minQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
    if (acquired <= BigDecimal.ZERO) {
      return SafeSellQuantity(0.0, isQtyMismatch = true, reason = "Qty posisi tidak valid.")
    }
    if (free <= BigDecimal.ZERO) {
      return SafeSellQuantity(0.0, isQtyMismatch = true, reason = "Saldo bebas koin di bursa = 0.")
    }
    if (minLot > BigDecimal.ZERO && free < minLot) {
      return SafeSellQuantity(
        0.0,
        isQtyMismatch = true,
        reason = "Saldo bebas ${free.toPlainString()} < minimum jual ${minLot.toPlainString()}.",
      )
    }
    val qty = free.min(acquired).max(BigDecimal.ZERO).setScale(8, RoundingMode.DOWN)
    val isBelowAcquired = qty.add(QTY_TOLERANCE) < acquired
    return SafeSellQuantity(
      qty = qty.toDouble(),
      isQtyMismatch = qty <= BigDecimal.ZERO,
      reason = if (isBelowAcquired) {
        "Qty dijual di-clamp ke saldo bebas bursa ${qty.toPlainString()}."
      } else {
        ""
      },
    )
  }
}
