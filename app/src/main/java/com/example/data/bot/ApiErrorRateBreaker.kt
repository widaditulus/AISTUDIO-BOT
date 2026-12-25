package com.example.data.bot

import java.util.concurrent.atomic.AtomicInteger

/** Consecutive API error breaker. Limit is 5 consecutive failures. */
class ApiErrorRateBreaker(
  private val limit: Int = DEFAULT_LIMIT,
) {
  private val consecutive = AtomicInteger(0)

  fun recordSuccess() {
    consecutive.set(0)
  }

  fun recordFailure() {
    consecutive.incrementAndGet()
  }

  /** Private order / signed API success resets the consecutive private-error count. */
  fun recordPrivateSuccess() = recordSuccess()

  /** Private place/cancel/query/balance failure increments the breaker. */
  fun recordPrivateFailure() = recordFailure()

  /** Public candle/ticker analysis must never reset private-order error counts. */
  fun recordPublicCandleSuccess() {
    // Intentionally isolated from the private consecutive-error counter.
  }

  /** Public market-data failures stay off the private-order breaker. */
  fun recordPublicCandleFailure() {
    // Intentionally isolated from the private consecutive-error counter.
  }

  fun consecutiveErrors(): Int = consecutive.get().coerceAtLeast(0)

  fun restore(count: Int) {
    consecutive.set(count.coerceAtLeast(0))
  }

  fun isTripped(): Boolean = consecutiveErrors() >= limit

  fun evaluate(): Check {
    val count = consecutiveErrors()
    val allowed = count < limit
    return Check(
      allowed = allowed,
      consecutiveErrors = count,
      limit = limit,
      reasonCode = if (allowed) "OK" else REASON_CODE,
      reasonDetail = if (allowed) {
        "Error API beruntun $count/$limit."
      } else {
        "API_ERROR_RATE_BREAKER: $count error beruntun ≥ batas $limit. Entry BUY baru ditahan."
      },
    )
  }

  data class Check(
    val allowed: Boolean,
    val consecutiveErrors: Int,
    val limit: Int,
    val reasonCode: String,
    val reasonDetail: String,
  )

  companion object {
    const val DEFAULT_LIMIT = 5
    const val REASON_CODE = "API_ERROR_RATE_BREAKER"
  }
}
