package com.example.data.bot

import com.example.model.Exchange

/**
 * Sell quantity is the owned quantity; exchange fees are deducted from the
 * proceeds (Indodax `fee`/HTX `field-fees`), so no pre-emptive dust cut is needed.
 * Exchange-specific lot/step quantization still happens in the client.
 */
object SellQtyPolicy {
  fun forExchange(rawQty: Double, exchange: Exchange): Double {
    val safe = rawQty.takeIf { it.isFinite() && it > 0.0 } ?: return 0.0
    return when (exchange) {
      Exchange.INDODAX, Exchange.HTX, Exchange.BINANCE -> safe
    }
  }
}
