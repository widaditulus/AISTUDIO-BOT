package com.example.data.network

/** A real Trade-Only breach (forbidden operation/host/path), not a transient error. */
class TradeOnlyViolationException(message: String) : SecurityException(message)

object SecurityViolationPolicy {
  /**
   * Credentials are destroyed only for a proven guard violation. Invalid URL,
   * connection, parse or timeout errors are recoverable and must NOT erase keys.
   */
  fun shouldClearCredentials(error: Throwable): Boolean =
    error is TradeOnlyViolationException
}
