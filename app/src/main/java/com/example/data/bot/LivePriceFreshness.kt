package com.example.data.bot

/**
 * Per-pair reference-price timestamps for Indodax MARKET guards.
 * A missing or non-positive stamp stays 0 so the guard can fail closed.
 */
object LivePriceFreshness {
  fun pairKey(exchangeId: String, pair: String): String = "$exchangeId|$pair"

  fun timestampMs(
    fetchedAtByKey: Map<String, Long>,
    exchangeId: String,
    pair: String,
  ): Long {
    val stamped = fetchedAtByKey[pairKey(exchangeId, pair)] ?: 0L
    return if (stamped > 0L) stamped else 0L
  }
}
