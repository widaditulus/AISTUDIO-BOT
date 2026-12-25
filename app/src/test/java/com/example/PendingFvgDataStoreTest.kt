package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.local.SettingsDataStore
import com.example.data.quant.PendingFvgLimitOrder
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.VirtualWallets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PendingFvgDataStoreTest {

  @Test
  fun pendingFvgOrders_survivesDataStoreRoundTripAndClearOnPaperReset() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = SettingsDataStore(context)
    val pending = PendingFvgLimitOrder(
      id = "fvg-roundtrip",
      exchangeId = Exchange.INDODAX.id,
      pair = "BTC/IDR",
      strategyId = "momentum_impulse",
      limitEntryPrice = 900_000.0,
      fvgLowEdge = 890_000.0,
      fvgHighEdge = 910_000.0,
      createdClosedCandleTs = 1_760_000_000L,
      maxTtlCandles = 6,
      remainingCandles = 4,
      potentialScore = 82,
      mssHeadline = "BULLISH MSS",
    )
    val bot = BotState(
      wallets = VirtualWallets(idrAvailable = 5_000_000.0, idrInitialCapital = 5_000_000.0),
      pendingFvgOrders = listOf(pending),
    )
    store.saveBotState(bot)

    val loaded = store.appDataFlow.first().botState.pendingFvgOrders
    assertEquals(1, loaded.size)
    assertEquals("fvg-roundtrip", loaded.single().id)
    assertEquals("BTC/IDR", loaded.single().pair)
    assertEquals(82, loaded.single().potentialScore)

    val reset = PaperTradingBotEngine().updateVirtualWalletBalances(
      currentState = store.appDataFlow.first().botState,
      usdtBalance = 0.0,
      idrBalance = 5_000_000.0,
      resetAllSimulation = true,
    )
    store.saveBotState(reset)
    assertTrue(store.appDataFlow.first().botState.pendingFvgOrders.isEmpty())
  }
}
