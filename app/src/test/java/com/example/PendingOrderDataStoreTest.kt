package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SettingsDataStore
import com.example.model.BotState
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.ExecutionLog
import com.example.model.LogStatus
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PendingOrderDataStoreTest {

  @Test
  fun pendingOrder_survivesDataStoreRoundTrip_andMissingFieldDefaultsEmpty() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = SettingsDataStore(context)
    val pending = PendingOrder(
      clientOrderId = "qp-persist-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      side = "BUY",
      createdAtMillis = 123L,
      sentQuoteAmount = 10_000_000.0,
      status = PendingOrderStatus.PENDING_RECONCILE,
      lastMessage = "timeout",
      isMaker = true,
      filledCoinQty = 0.25,
      filledQuoteAmount = 2_500_000.0,
      limitPrice = 99_500_000.0,
    )
    store.saveBotState(BotState(pendingOrders = listOf(pending)))

    val loaded = store.appDataFlow.first().botState.pendingOrders
    assertEquals(1, loaded.size)
    assertEquals("qp-persist-1", loaded.single().clientOrderId)
    assertEquals(Exchange.INDODAX, loaded.single().exchange)
    assertEquals(10_000_000.0, loaded.single().sentQuoteAmount, 0.0)
    assertEquals(PendingOrderStatus.PENDING_RECONCILE, loaded.single().status)
    assertEquals(true, loaded.single().isMaker)
    assertEquals(0.25, loaded.single().filledCoinQty, 0.0)
    assertEquals(2_500_000.0, loaded.single().filledQuoteAmount, 0.0)
    assertEquals(99_500_000.0, loaded.single().limitPrice, 0.0)

    // Legacy state without the new JSON key decodes to an empty list, never crashes.
    store.saveBotState(BotState())
    assertTrue(store.appDataFlow.first().botState.pendingOrders.isEmpty())
  }

  @Test
  fun sellFailureFields_surviveDataStoreRoundTrip() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = SettingsDataStore(context)
    val pos = OpenPosition(
      id = "pos-fail-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 100.0,
      currentPrice = 90.0,
      breakEvenPrice = 101.0,
      capitalAllocated = 10_000_000.0,
      acquiredCoinQty = 1.0,
      entryFeeAndTaxPaid = 10.0,
      roundTripFeeTaxPct = 0.6322,
      unrealizedNetPnlPercent = -2.0,
      unrealizedNetPnlValue = -200_000.0,
      openedAtLabel = "10:00",
      isLiveOrder = true,
      sellFailureCount = 3,
      lastSellFailureAtMillis = 111L,
      nextSellRetryAtMillis = 222L,
      sellRetryExhausted = true,
      lastSellError = "timeout",
      qtyMismatch = true,
    )
    store.saveBotState(BotState(openPositions = listOf(pos)))
    val loaded = store.appDataFlow.first().botState.openPositions.single()
    assertEquals(3, loaded.sellFailureCount)
    assertEquals(111L, loaded.lastSellFailureAtMillis)
    assertEquals(222L, loaded.nextSellRetryAtMillis)
    assertTrue(loaded.sellRetryExhausted)
    assertEquals("timeout", loaded.lastSellError)
    assertTrue(loaded.qtyMismatch)
  }

  @Test
  fun errorLogs_areRetainedBeyondGeneralForty() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = SettingsDataStore(context)
    val logs = (1..60).map { i ->
      ExecutionLog(
        id = "err-$i",
        timestamp = "10:00",
        exchange = Exchange.INDODAX,
        pair = "BTC/IDR",
        action = "LIVE SELL ERROR",
        detailId = "failure $i",
        feeAmount = 0.0,
        taxAmount = 0.0,
        price = 0.0,
        status = LogStatus.WARNING,
        isLiveOrder = true,
      )
    }
    store.saveBotState(BotState(errorLogs = logs))
    assertEquals(60, store.appDataFlow.first().botState.errorLogs.size)
  }

  @Test
  fun corruptPendingJson_setsParseFailedAndKeepsRaw() {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    val decoded = store.decodePendingOrders("{not-json")
    assertTrue(decoded.parseFailed)
    assertTrue(decoded.orders.isEmpty())
    assertEquals(listOf("{not-json"), decoded.corruptRawEntries)
  }

  @Test
  fun oneCorruptEntryAmongValid_keepsValidAndRaw() {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    val decoded = store.decodePendingOrders(
      """[
        {"clientOrderId":"ok-1","exchange":"indodax","pair":"BTC/IDR","side":"BUY","createdAtMillis":1},
        {"clientOrderId":"bad-1","exchange":"unknown_ex","pair":"BTC/IDR","side":"BUY"}
      ]""",
    )
    assertEquals(1, decoded.orders.size)
    assertEquals("ok-1", decoded.orders.single().clientOrderId)
    assertEquals(1, decoded.corruptRawEntries.size)
    assertFalse(decoded.parseFailed)
  }

  @Test
  fun unknownExchangeOrPair_isPreservedNotDropped() {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    val decoded = store.decodePendingOrders(
      """[
        {"clientOrderId":"ex-1","exchange":"unknown_ex","pair":"BTC/IDR","side":"BUY"},
        {"clientOrderId":"pair-1","exchange":"indodax","pair":"BADPAIR","side":"SELL"}
      ]""",
    )
    assertTrue(decoded.orders.isEmpty())
    assertEquals(2, decoded.corruptRawEntries.size)
  }

  @Test
  fun corruptPendingRaw_survivesRoundTrip_andBlocksLiveOrders() = runBlocking {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    store.saveBotState(
      BotState(
        pendingOrdersCorrupt = true,
        pendingOrdersCorruptRaw = """[{"clientOrderId":"bad"}]""",
      ),
    )
    val loaded = store.appDataFlow.first().botState
    assertTrue(loaded.pendingOrdersCorrupt)
    assertEquals("""[{"clientOrderId":"bad"}]""", loaded.pendingOrdersCorruptRaw)
    assertTrue(loaded.hasActivePendingOrder(Exchange.INDODAX, "BTC/IDR"))
  }

  @Test
  fun legacyPendingJsonWithoutAlreadyBooked_decodesSafely() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = SettingsDataStore(context)
    val decoded = store.decodePendingOrders(
      """[{"clientOrderId":"legacy-cid","exchange":"indodax","pair":"BTC/IDR","side":"BUY","createdAtMillis":1}]""",
    )
    assertEquals(1, decoded.orders.size)
    assertEquals("legacy-cid", decoded.orders.single().clientOrderId)
    assertFalse(decoded.orders.single().alreadyBooked)
  }

  @Test
  fun legacyPositionJsonWithoutOrderIdentity_decodesSafely() {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    val decoded = store.decodePositions(
      """[{"id":"legacy-pos","exchange":"indodax","pair":"BTC/IDR","entryPrice":100.0,"currentPrice":100.0,"breakEvenPrice":101.0,"capitalAllocated":100.0,"acquiredCoinQty":1.0,"entryFeeAndTaxPaid":0.1,"roundTripFeeTaxPct":0.6,"unrealizedNetPnlPercent":0.0,"unrealizedNetPnlValue":0.0,"openedAtLabel":"10:00"}]""",
    )
    assertEquals(1, decoded.size)
    assertEquals("", decoded.single().sourceOrderId)
    assertEquals("", decoded.single().clientOrderId)
  }

  @Test
  fun legacyClosedTradeJsonWithoutClientOrderId_decodesSafely() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = SettingsDataStore(context)
    val decoded = store.decodeClosedTrades(
      """[{"id":"legacy-t","exchange":"indodax","pair":"BTC/IDR","entryPrice":100.0,"exitPrice":110.0,"coinQty":1.0,"capitalAllocated":100.0}]""",
    )
    assertEquals(1, decoded.size)
    assertEquals("", decoded.single().clientOrderId)
  }

  @Test
  fun closedTradeFeeSplit_survivesDataStoreRoundTrip() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = SettingsDataStore(context)
    val trade = ClosedTradeRecord(
      id = "fee-trade-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 100.0,
      exitPrice = 110.0,
      coinQty = 1.0,
      capitalAllocated = 100.0,
      grossProceeds = 110.0,
      entryFeeTax = 1.0,
      exitFeeTax = 2.0,
      totalFeeTax = 3.0,
      grossPnlValue = 10.0,
      netPnlValue = 8.0,
      netPnlPct = 8.0,
      exitReason = "TP",
      closedAtLabel = "10:00",
      closedAtMillis = 1L,
      buyTradingFee = 1.0,
      sellTradingFee = 1.5,
      taxAmount = 0.5,
    )
    store.saveBotState(BotState(closedTrades = listOf(trade)))
    val loaded = store.appDataFlow.first().botState.closedTrades.single()
    assertEquals(1.0, loaded.buyTradingFee, 0.0)
    assertEquals(1.5, loaded.sellTradingFee, 0.0)
    assertEquals(0.5, loaded.taxAmount, 0.0)
  }

  @Test
  fun legacyShortPosition_isIgnoredAtSingleDecodeBoundary() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = SettingsDataStore(context)
    val raw = """[
      {"id":"pos-short","exchange":"indodax","pair":"BTC/IDR","side":"SHORT","entryPrice":100.0,"capitalAllocated":10.0,"acquiredCoinQty":0.1},
      {"id":"pos-long","exchange":"indodax","pair":"BTC/IDR","side":"LONG","entryPrice":100.0,"capitalAllocated":10.0,"acquiredCoinQty":0.1}
    ]"""

    val decoded = store.decodePositions(raw)

    // A legacy leveraged SHORT is never turned into a sellable Spot position.
    assertEquals(listOf("pos-long"), decoded.map { it.id })
  }
}
