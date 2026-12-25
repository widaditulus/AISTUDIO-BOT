package com.example

import com.example.data.bot.MakerFirstOrderRouter
import com.example.data.bot.MakerOrderSide
import com.example.data.bot.MakerOrderState
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.PendingOrderReconciler
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.LiveSpotTradingClient
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S8b: maker/taker SSOT + idempotent PendingOrder partial-fill wiring. */
class MakerTakerSsotTest {

  data class FeeFixture(
    val entryPrice: Double,
    val makerBuyPct: Double,
    val makerSellPct: Double,
    val takerBuyPct: Double,
    val takerSellPct: Double,
    val profitFloorPct: Double,
    val slippagePct: Double,
    val expectedMakerBep: Double,
    val expectedTakerBep: Double,
    val expectedMakerMinExit: Double,
    val expectedTakerMinExit: Double,
  )

  private fun fixture(): FeeFixture {
    val text = javaClass.getResourceAsStream("/maker_taker_parity.json")!!.bufferedReader().readText()
    return Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
      .adapter(FeeFixture::class.java).fromJson(text)!!
  }

  @Test
  fun indodaxScheduleSeparatesMakerAndTakerRates() {
    val f = fixture()
    val schedule = MultiExchangeCostGuard().resolveCostSchedule(Exchange.INDODAX)
    val maker = schedule.forExecution(isMaker = true)
    val taker = schedule.forExecution(isMaker = false)

    assertEquals(f.makerBuyPct, maker.effectiveBuyCostRate.movePointRight(2).toDouble(), 1e-9)
    assertEquals(f.makerSellPct, maker.effectiveSellCostRate.movePointRight(2).toDouble(), 1e-9)
    assertEquals(f.takerBuyPct, taker.effectiveBuyCostRate.movePointRight(2).toDouble(), 1e-9)
    assertEquals(f.takerSellPct, taker.effectiveSellCostRate.movePointRight(2).toDouble(), 1e-9)
  }

  @Test
  fun makerAndTakerBepAndMinExitMatchSharedFixture() {
    val f = fixture()
    val guard = MultiExchangeCostGuard()
    val schedule = guard.resolveCostSchedule(Exchange.INDODAX)

    val makerBep = guard.computeLongBreakEvenPrice(f.entryPrice, schedule.forExecution(isMaker = true))
    val takerBep = guard.computeLongBreakEvenPrice(f.entryPrice, schedule.forExecution(isMaker = false))
    val makerMinExit = guard.computeMinProfitableLongSellPrice(f.entryPrice, schedule.forExecution(isMaker = true))
    val takerMinExit = guard.computeMinProfitableLongSellPrice(f.entryPrice, schedule.forExecution(isMaker = false))

    assertEquals(f.expectedMakerBep, makerBep, 0.01)
    assertEquals(f.expectedTakerBep, takerBep, 0.01)
    assertEquals(f.expectedMakerMinExit, makerMinExit, 0.01)
    assertEquals(f.expectedTakerMinExit, takerMinExit, 0.01)
    assertTrue("Profil maker harus lebih murah dari taker", makerMinExit < takerMinExit)
  }

  @Test
  fun missingExchangeMakerFlagDefaultsToTaker() {
    val result = LiveOrderExecutionResult(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      side = "BUY",
      orderId = "o1",
      executedPrice = 100.0,
      executedCoinQty = 1.0,
      quoteTotal = 100.0,
      estimatedFee = 0.1,
      estimatedTax = 0.0,
    )
    assertFalse(result.isMaker)
  }

  @Test
  fun binanceParserRecordsMakerOnlyWhenEveryFillProvesIt() {
    fun parse(fills: String) = LiveSpotTradingClient.parseBinanceOrderExecutionResult(
      rawJson = """{"orderId":11,"status":"FILLED","executedQty":"1.0","cummulativeQuoteQty":"100.0","fills":$fills}""",
      pair = "BTC/USDT",
      isBuy = true,
      quoteOrCoinQty = 100.0,
      refPrice = 100.0,
      feePct = 0.1,
      taxPct = 0.0,
    )

    val allMaker = parse(
      """[{"price":"100.0","qty":"0.4","commission":"0.0004","commissionAsset":"BTC","isMaker":true},""" +
        """{"price":"100.0","qty":"0.6","commission":"0.0006","commissionAsset":"BTC","isMaker":true}]""",
    )
    assertTrue(allMaker.isMaker)

    val mixed = parse(
      """[{"price":"100.0","qty":"0.4","commission":"0.0004","commissionAsset":"BTC","isMaker":true},""" +
        """{"price":"100.0","qty":"0.6","commission":"0.0006","commissionAsset":"BTC","isMaker":false}]""",
    )
    assertFalse("Campuran maker+taker harus konservatif taker", mixed.isMaker)

    val missingFlag = parse(
      """[{"price":"100.0","qty":"1.0","commission":"0.001","commissionAsset":"BTC"}]""",
    )
    assertFalse("Tanpa flag bursa harus fallback taker", missingFlag.isMaker)
  }

  @Test
  fun partialFillIsIdempotentPerClientOrderId() {
    val base = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      pendingOrders = listOf(
        PendingOrder(
          clientOrderId = "cid-1",
          exchange = Exchange.INDODAX,
          pair = "BTC/IDR",
          side = "BUY",
          createdAtMillis = 1L,
        ),
      ),
    )
    val once = PendingOrderReconciler.recordPartialFill(base, "cid-1", 0.5, 50.0, isMaker = true)
    val twice = PendingOrderReconciler.recordPartialFill(once, "cid-1", 0.5, 50.0, isMaker = true)
    assertEquals(1, once.pendingOrders.size)
    assertEquals(0.5, once.pendingOrders.single().filledCoinQty, 0.0)
    assertEquals(50.0, once.pendingOrders.single().filledQuoteAmount, 0.0)
    assertTrue(once.pendingOrders.single().isMaker)
    assertEquals(once, twice)

    val more = PendingOrderReconciler.recordPartialFill(twice, "cid-1", 0.6, 60.0, isMaker = false)
    assertEquals(0.6, more.pendingOrders.single().filledCoinQty, 0.0)
    assertFalse(more.pendingOrders.single().isMaker)

    // Exchange quantities are cumulative: a stale smaller report never regresses state.
    val stale = PendingOrderReconciler.recordPartialFill(more, "cid-1", 0.4, 40.0, isMaker = true)
    assertEquals(more, stale)

    // Unknown clientOrderId is ignored, never creates a second pending entry.
    val unknown = PendingOrderReconciler.recordPartialFill(base, "cid-unknown", 0.5, 50.0, isMaker = true)
    assertEquals(1, unknown.pendingOrders.size)
    assertEquals(base, unknown)
  }

  @Test
  fun makerRouterClientOrderIdMapsToOnePendingOrder() {
    val makerState = MakerOrderState(
      side = MakerOrderSide.BUY,
      limitPrice = 100.0,
      submittedAtMillis = 0L,
      clientOrderId = "cid-maker-1",
    )
    val pending = PendingOrder(
      clientOrderId = makerState.clientOrderId,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      side = "BUY",
      createdAtMillis = 1L,
    )
    val once = PendingOrderReconciler.markPending(BotState(), pending)
    val rePegged = PendingOrderReconciler.markPending(once, pending.copy(lastMessage = "re-peg"))
    assertEquals(1, rePegged.pendingOrders.size)

    val filled = PendingOrderReconciler.recordPartialFill(
      rePegged,
      makerState.clientOrderId,
      0.25,
      25.0,
      isMaker = true,
    )
    assertEquals(1, filled.pendingOrders.size)
    assertEquals(0.25, filled.pendingOrders.single().filledCoinQty, 0.0)
  }
}
