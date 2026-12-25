package com.example.data.bot

/** One identity rule for BUY adoption and SELL idempotency. */
object OrderIdentity {
  fun matches(
    firstOrderId: String,
    firstClientOrderId: String,
    secondOrderId: String,
    secondClientOrderId: String,
  ): Boolean {
    if (firstOrderId.isNotBlank() && secondOrderId.isNotBlank() && firstOrderId == secondOrderId) {
      return true
    }
    return firstClientOrderId.isNotBlank() &&
      secondClientOrderId.isNotBlank() &&
      firstClientOrderId == secondClientOrderId
  }
}
