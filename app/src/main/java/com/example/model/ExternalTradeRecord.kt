package com.example.model

import java.math.BigDecimal

/** Origin of a booked or detected fill. Phase 1 detections are always [EXTERNAL_EXCHANGE]. */
enum class TradeSource {
  BOT_AUTO,
  APP_MANUAL,
  EXTERNAL_EXCHANGE,
}

/**
 * Standardized read-only trade history row. Fees are split into explicit base
 * and quote amounts so Indodax BUY (coin fee) and SELL (IDR fee) share one shape.
 */
data class ExternalTradeRecord(
  val exchange: Exchange,
  val pair: String,
  val side: String,
  val price: BigDecimal,
  val grossBaseQty: BigDecimal,
  val netBaseQty: BigDecimal,
  val feeBase: BigDecimal,
  val feeQuote: BigDecimal,
  val feeCurrency: String,
  val timestampMs: Long,
  val orderId: String,
  val tradeId: String,
  val source: TradeSource = TradeSource.EXTERNAL_EXCHANGE,
) {
  val isBuy: Boolean get() = side.equals("BUY", ignoreCase = true)
  val isSell: Boolean get() = side.equals("SELL", ignoreCase = true)
}
