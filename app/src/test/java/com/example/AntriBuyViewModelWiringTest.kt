package com.example

import com.example.data.bot.PendingOrderReconciler
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.VirtualWallets
import com.example.ui.components.AntriBuyUiMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S9b: Antri Beli handlers use reservations, never market-buy, and the ticker fills simulation. */
class AntriBuyViewModelWiringTest {

  private fun vmSource(): String =
    java.io.File("src/main/java/com/example/ui/QuantPulseViewModel.kt").readText()

  @Test
  fun placeHandlerUsesReservationAndNeverMarketBuys() {
    val src = vmSource()
    assertTrue(src.contains("fun placeAntriBuyOrder("))
    assertTrue(src.contains("freeQuoteFor(ex, quote)"))
    assertTrue(src.contains("makerGateEnabled = MakerFirstLiveGate.ENABLED"))
    val body = src.substringAfter("fun placeAntriBuyOrder(")
      .substringBefore("private suspend fun submitAntriBuyLimit")
    assertFalse(body.contains("placeSpotBuy("))
    assertFalse(body.contains("placeSpotMarket("))
  }

  @Test
  fun tickerLoopEvaluatesPendingLimitBuysInSimulation() {
    val src = vmSource()
    val tick = src.substringAfter("private fun applyLiveTicker(")
      .substringBefore("private fun applyBotMonitorLiveTicker")
    assertTrue(tick.contains("evaluatePendingLimitBuys("))
    assertTrue(tick.contains("BotExecutionMode.LIVE_SPOT_TRADE_ONLY"))
  }

  @Test
  fun networkSubmissionRunsOutsideBotMutationMutex() {
    val body = vmSource().substringAfter("fun placeAntriBuyOrder(")
      .substringBefore("private suspend fun submitAntriBuyLimit")
    val lockStart = body.indexOf("botMutationMutex.withLock")
    assertTrue(lockStart >= 0)
    val submit = body.indexOf("submitAntriBuyLimit(")
    assertTrue(submit > lockStart)
    val open = body.indexOf('{', lockStart)
    var depth = 0
    var close = -1
    for (i in open until body.length) {
      when (body[i]) {
        '{' -> depth++
        '}' -> {
          depth--
          if (depth == 0) {
            close = i
            break
          }
        }
      }
    }
    assertTrue("submit jaringan harus setelah lock ditutup", close in 0 until submit)
  }

  @Test
  fun duplicateMakerLevelSelectionIsDeterministic() {
    val older = PendingOrder(
      "a", Exchange.INDODAX, "BTC/IDR", "BUY", 1L,
      limitPrice = 100.0, makerLevel = 0, isMaker = true,
    )
    val newer = older.copy(clientOrderId = "b", createdAtMillis = 2L, limitPrice = 99.0)
    val view1 = AntriBuyUiMapper.pendingByLevel(listOf(older, newer), Exchange.INDODAX, "BTC/IDR")
    val view2 = AntriBuyUiMapper.pendingByLevel(listOf(newer, older), Exchange.INDODAX, "BTC/IDR")
    assertEquals("b", view1.byLevel[0]?.clientOrderId)
    assertEquals(view1.byLevel, view2.byLevel)
    assertEquals(setOf(0), view1.duplicateLevels)
  }

  @Test
  fun closeCancelsBothBuyAndSellLevelsOnTheSamePairOnly() {
    val activeBuy = PendingOrder("b1", Exchange.INDODAX, "BTC/IDR", "BUY", 1L, isMaker = true)
    val activeSell = PendingOrder("s1", Exchange.INDODAX, "BTC/IDR", "SELL", 1L)
    val otherPair = PendingOrder("b2", Exchange.INDODAX, "ETH/IDR", "BUY", 1L, isMaker = true)
    val terminal = PendingOrder(
      "b3", Exchange.INDODAX, "BTC/IDR", "BUY", 1L,
      status = PendingOrderStatus.RECONCILED_FILLED, isMaker = true,
    )
    val toCancel = PendingOrderReconciler.pendingOrdersToCancelForClose(
      listOf(activeBuy, activeSell, otherPair, terminal),
      Exchange.INDODAX,
      "BTC/IDR",
    )
    assertEquals(setOf("b1", "s1"), toCancel.map { it.clientOrderId }.toSet())
  }

  @Test
  fun cancelInSimulationReleasesReservation() {
    val base = PendingOrderReconciler.markPending(
      BotState(wallets = VirtualWallets(idrAvailable = 500.0)),
      PendingOrder(
        clientOrderId = "cid-1",
        exchange = Exchange.INDODAX,
        pair = "BTC/IDR",
        side = "BUY",
        createdAtMillis = 1L,
        sentQuoteAmount = 100.0,
        isMaker = true,
      ),
    )
    assertEquals(100.0, base.reservedQuoteFor(Exchange.INDODAX, "IDR"), 0.0)
    val canceled = PendingOrderReconciler.applyCancelConfirmed(
      base, "cid-1", 0.0, 0.0, isMaker = true, message = "sim",
    )
    assertEquals(0.0, canceled.reservedQuoteFor(Exchange.INDODAX, "IDR"), 0.0)
  }
}
