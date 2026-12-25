package com.example

import com.example.data.network.ExchangeOrderStateKind
import com.example.data.network.classifyExchangeOrderState
import org.junit.Assert.assertEquals
import org.junit.Test

/** WP-S9e #8: explicit exchange order states are classified, unknown stays fail-closed. */
class ExchangeOrderStateTest {

  @Test
  fun mapsExplicitExchangeStates() {
    assertEquals(ExchangeOrderStateKind.FILLED, classifyExchangeOrderState("filled"))
    assertEquals(ExchangeOrderStateKind.PARTIAL, classifyExchangeOrderState("partial-filled"))
    assertEquals(ExchangeOrderStateKind.CANCELED, classifyExchangeOrderState("canceled"))
    assertEquals(ExchangeOrderStateKind.CANCELED, classifyExchangeOrderState("partial-canceled"))
    assertEquals(ExchangeOrderStateKind.OPEN, classifyExchangeOrderState("submitted"))
    assertEquals(ExchangeOrderStateKind.OPEN, classifyExchangeOrderState("working"))
    assertEquals(ExchangeOrderStateKind.UNKNOWN, classifyExchangeOrderState(null))
    assertEquals(ExchangeOrderStateKind.UNKNOWN, classifyExchangeOrderState("weird-state"))
  }
}
