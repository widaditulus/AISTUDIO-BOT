package com.example.data.bot

import com.example.model.Exchange

/**
 * Public (credential-free) exchange server clock sync.
 * Three consecutive failures mark [ClockDriftGuard] fail-closed.
 */
class PublicServerClockSync(
  private val fetchServerTimeMs: suspend (Exchange) -> Long?,
) {
  suspend fun syncPublicServerClock(
    exchange: Exchange,
    guard: ClockDriftGuard,
    localTimeMs: Long = System.currentTimeMillis(),
    nowMillis: Long = localTimeMs,
  ): Boolean {
    val serverTime = runCatching { fetchServerTimeMs(exchange) }.getOrNull()
    return if (serverTime != null && serverTime > 0L) {
      guard.applySuccess(serverTimeMs = serverTime, localTimeMs = localTimeMs, nowMillis = nowMillis)
      true
    } else {
      guard.applyFailure()
      false
    }
  }
}
