package com.example

import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Test

/** WP-S9a: manual pending BUY limits reserve quote balance until they are terminal. */
class PendingBuyReservationTest {

  private fun pending(
    id: String,
    quote: Double,
    side: String = "BUY",
    status: PendingOrderStatus = PendingOrderStatus.PENDING_RECONCILE,
    exchange: Exchange = Exchange.INDODAX,
    pair: String = "BTC/IDR",
  ) = PendingOrder(
    clientOrderId = id,
    exchange = exchange,
    pair = pair,
    side = side,
    createdAtMillis = 1L,
    sentQuoteAmount = quote,
    status = status,
  )

  @Test
  fun reservationAccumulatesAcrossThreeLevels() {
    val state = BotState(
      wallets = VirtualWallets(idrAvailable = 150.0),
      pendingOrders = listOf(pending("l1", 40.0), pending("l2", 40.0), pending("l3", 20.0)),
    )
    assertEquals(100.0, state.reservedQuoteFor(Exchange.INDODAX, "IDR"), 0.0)
    assertEquals(50.0, state.freeQuoteFor(Exchange.INDODAX, "IDR"), 0.0)
  }

  @Test
  fun terminalStatusesReleaseReservationButUncertainStaysLocked() {
    val state = BotState(
      wallets = VirtualWallets(idrAvailable = 100.0),
      pendingOrders = listOf(
        pending("filled", 10.0, status = PendingOrderStatus.RECONCILED_FILLED),
        pending("canceled", 10.0, status = PendingOrderStatus.RECONCILED_NOT_FOUND),
        pending("uncertain", 30.0, status = PendingOrderStatus.RECONCILE_FAILED),
      ),
    )
    assertEquals(30.0, state.reservedQuoteFor(Exchange.INDODAX, "IDR"), 0.0)
  }

  @Test
  fun sellOrdersAndOtherMarketsDoNotReserve() {
    val state = BotState(
      wallets = VirtualWallets(idrAvailable = 100.0, usdtAvailable = 100.0),
      pendingOrders = listOf(
        pending("sell", 25.0, side = "SELL"),
        pending("other-exchange", 25.0, exchange = Exchange.BINANCE, pair = "BTC/USDT"),
      ),
    )
    assertEquals(0.0, state.reservedQuoteFor(Exchange.INDODAX, "IDR"), 0.0)
    assertEquals(100.0, state.freeQuoteFor(Exchange.INDODAX, "IDR"), 0.0)
  }
}
