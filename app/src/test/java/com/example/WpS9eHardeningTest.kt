package com.example

import com.example.data.bot.MarketSellGate
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.network.SpotOrderCancelResult
import com.example.data.network.SpotOrderCancelStatus
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.PendingOrder
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S9e: hardening from the full flow audit (#1 emergency gate, #2 sim guard, #3 CAS save, #4 cash display). */
class WpS9eHardeningTest {

  private fun canceled(id: String, exec: Double = 0.0) = SpotOrderCancelResult(
    Exchange.INDODAX, id, "oid-$id", SpotOrderCancelStatus.CANCELED, executedCoinQty = exec,
  )

  private fun uncertain(id: String) = SpotOrderCancelResult(
    Exchange.INDODAX, id, "oid-$id", SpotOrderCancelStatus.UNCERTAIN,
  )

  @Test
  fun emergencySellDecisionRequiresConfirmationOnUncertainOrPartial() {
    assertEquals(
      MarketSellGate.EmergencySellDecision.Proceed,
      MarketSellGate.decideEmergency(listOf("a" to canceled("a"), "b" to canceled("b"))),
    )
    assertTrue(
      MarketSellGate.decideEmergency(listOf("a" to uncertain("a"))) is MarketSellGate.EmergencySellDecision.ConfirmManually,
    )
    assertTrue(
      MarketSellGate.decideEmergency(listOf("a" to canceled("a", exec = 0.4))) is MarketSellGate.EmergencySellDecision.ConfirmManually,
    )
    assertEquals(MarketSellGate.EmergencySellDecision.Proceed, MarketSellGate.decideEmergency(emptyList()))
  }

  @Test
  fun evaluatePendingLimitBuysIsStrictNoOpOutsidePaperSimulation() {
    val state = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(idrAvailable = 1_000.0),
      pendingOrders = listOf(
        PendingOrder(
          clientOrderId = "l1",
          exchange = Exchange.INDODAX,
          pair = "BTC/IDR",
          side = "BUY",
          createdAtMillis = 1L,
          sentQuoteAmount = 100.0,
          sentCoinQty = 1.0,
          limitPrice = 100.0,
          isMaker = true,
        ),
      ),
    )
    val out = PaperTradingBotEngine().evaluatePendingLimitBuys(
      state = state,
      livePrices = mapOf("${Exchange.INDODAX.id}|BTC/IDR" to 90.0),
      settings = AppSettings(),
    )
    assertEquals(state, out)
  }

  @Test
  fun tickerPersistRunsOutsideStateUpdateLambda() {
    val src = java.io.File("src/main/java/com/example/ui/QuantPulseViewModel.kt").readText()
    val tick = src.substringAfter("private fun applyLiveTicker(")
      .substringBefore("private fun applyBotMonitorLiveTicker")
    val updateStart = tick.indexOf("_uiState.update")
    val save = tick.indexOf("saveBotState")
    assertTrue(updateStart >= 0 && save > updateStart)
    val open = tick.indexOf('{', updateStart)
    var depth = 0
    var close = -1
    for (i in open until tick.length) {
      when (tick[i]) {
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
    assertTrue("saveBotState harus setelah _uiState.update selesai", close in 0 until save)
  }

  @Test
  fun cashDisplayAndValuationUseFreeBalance() {
    fun source(path: String) = java.io.File("src/main/java/com/example/$path").readText()
    val control = source("ui/screens/bot/BotControlSection.kt")
    val valuation = source("util/PortfolioValuationCalculator.kt")
    val wizard = source("ui/components/FirstRunWizardCard.kt")
    assertTrue(control.contains("reservedQuote"))
    assertTrue(valuation.contains("freeQuoteFor("))
    assertTrue(wizard.contains("reservedQuote"))
    assertFalse(valuation.contains("botState.wallets.availableFor(quote)"))
  }
}
