package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.model.Exchange
import com.example.model.MarketMakerBuyZone
import com.example.model.MarketMakerSide
import com.example.model.MarketMakerSpotPlan
import com.example.model.PendingOrder
import com.example.ui.components.MarketMakerSpotCard
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * WP-S9b deterministic UI check: Antri Beli levels place exact card prices and cancel
 * individually while the other levels stay queued.
 */
@RunWith(AndroidJUnit4::class)
class MarketMakerSpotCardComposeTest {

  @get:Rule
  val compose = createComposeRule()

  private val cardPrices = listOf(857_936_542.0, 826_582_790.0, 795_000_000.0)
  private val allocationPcts = listOf(40, 40, 20)

  private fun plan() = MarketMakerSpotPlan(
    livePrice = 866_000_000.0,
    makerRoundTripPct = 0.4322,
    makerBuyCostPct = 0.1111,
    makerSellCostPct = 0.3211,
    buyZones = cardPrices.mapIndexed { i, price ->
      MarketMakerBuyZone(
        label = "Antri Beli ${i + 1}",
        subtitle = "Limit Buy sintetis",
        price = price,
        discountFromLivePct = 1.0,
        allocationPct = allocationPcts[i],
        reason = "Synthetic Indodax BTC/IDR",
      )
    },
    invalidationStopPrice = 780_000_000.0,
    buySummaryNote = "Ringkasan sintetis",
    defaultSellReferencePrice = cardPrices.first(),
    breakEvenSellPrice = 860_000_000.0,
    sellTargets = emptyList(),
    sellSummaryNote = "Sell note",
  )

  @Test
  fun antriBuyLevelsRenderPlaceAndCancelDeterministically() {
    val placed = mutableListOf<Pair<Int, Double>>()
    val canceled = mutableListOf<String>()
    val pending = mutableStateMapOf<Int, PendingOrder>()

    compose.setContent {
      Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
        MarketMakerSpotCard(
          exchange = Exchange.INDODAX,
          symbol = "BTC/IDR",
          livePrice = 866_000_000.0,
          plan = plan(),
          selectedSide = MarketMakerSide.BUY,
          entryPriceInput = "",
          onSelectSide = {},
          onEntryPriceInputChange = {},
          onUseBuyPriceForSell = {},
          isLiveMode = false,
          pendingBuyByLevel = pending,
          onPlaceAntriBuy = { level, price, _ ->
            placed += level to price
            pending[level] = PendingOrder(
              clientOrderId = "cid-$level",
              exchange = Exchange.INDODAX,
              pair = "BTC/IDR",
              side = "BUY",
              createdAtMillis = level.toLong() + 1L,
              sentQuoteAmount = 1_000_000.0,
              sentCoinQty = 1_000_000.0 / price,
              limitPrice = price,
              makerLevel = level,
              isMaker = true,
            )
          },
          onCancelAntriBuy = { id ->
            canceled += id
            pending.entries.firstOrNull { it.value.clientOrderId == id }?.let { pending.remove(it.key) }
          },
        )
      }
    }

    // 1. All three cards render with the simulation labels.
    compose.onAllNodesWithText("Simulasi Antri Beli (Maker) • Modal 40%", substring = true)
      .assertCountEquals(2)
    compose.onAllNodesWithText("Simulasi Antri Beli (Maker) • Modal 20%", substring = true)
      .assertCountEquals(1)

    // 2. Tap Level 1, 2, 3 -> exact card prices, each becomes pending.
    for (level in 0..2) {
      val label = "Simulasi Antri Beli (Maker) • Modal ${allocationPcts[level]}%"
      compose.onAllNodesWithText(label, substring = true)[0].performScrollTo().performClick()
    }
    assertEquals(
      listOf(0 to cardPrices[0], 1 to cardPrices[1], 2 to cardPrices[2]),
      placed,
    )
    compose.onAllNodesWithText("Antre di", substring = true).assertCountEquals(3)

    // 3. Cancel Level 2 only: Level 1 and 3 stay queued.
    compose.onAllNodesWithText("Batalkan")[1].performScrollTo().performClick()
    assertEquals(listOf("cid-1"), canceled)
    compose.onAllNodesWithText("Antre di", substring = true).assertCountEquals(2)
    compose.onAllNodesWithText("Simulasi Antri Beli (Maker) • Modal 40%", substring = true)
      .assertCountEquals(1)
    compose.onAllNodesWithText("Batalkan").assertCountEquals(2)
    compose.onAllNodesWithText("Batalkan")[0].assertIsDisplayed()
  }
}
