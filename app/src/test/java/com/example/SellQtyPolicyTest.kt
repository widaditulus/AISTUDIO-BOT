package com.example

import com.example.data.bot.SellQtyPolicy
import com.example.model.Exchange
import org.junit.Assert.assertEquals
import org.junit.Test

/** WP-10c: no 0.01%/0.1% dust cut before selling. */
class SellQtyPolicyTest {

  @Test
  fun indodaxKeepsFullSellQty() {
    assertEquals(1.23456789, SellQtyPolicy.forExchange(1.23456789, Exchange.INDODAX), 0.0)
  }

  @Test
  fun htxKeepsFullSellQty() {
    assertEquals(1.23456789, SellQtyPolicy.forExchange(1.23456789, Exchange.HTX), 0.0)
  }

  @Test
  fun invalidQtyBecomesZero() {
    assertEquals(0.0, SellQtyPolicy.forExchange(Double.NaN, Exchange.INDODAX), 0.0)
    assertEquals(0.0, SellQtyPolicy.forExchange(-1.0, Exchange.HTX), 0.0)
    assertEquals(0.0, SellQtyPolicy.forExchange(0.0, Exchange.BINANCE), 0.0)
  }
}
