package com.example.data.bot

/**
 * Fail-closed live reference price. Never substitutes 1.0 when the pair price
 * is missing, non-positive, NaN, or infinite.
 */
object LiveRefPricePolicy {
  const val REJECT_MESSAGE =
    "Harga live pair belum tersedia atau tidak valid; order/kalkulasi ditolak (fail-closed)."

  fun isValid(price: Double?): Boolean =
    price != null && price.isFinite() && price > 0.0

  fun resolve(price: Double?): Result<Double> =
    if (isValid(price)) {
      Result.success(price!!)
    } else {
      Result.failure(IllegalArgumentException(REJECT_MESSAGE))
    }

  fun requireValid(price: Double, context: String = "live"): Double {
    if (!isValid(price)) {
      throw IllegalArgumentException("$REJECT_MESSAGE ($context)")
    }
    return price
  }
}
