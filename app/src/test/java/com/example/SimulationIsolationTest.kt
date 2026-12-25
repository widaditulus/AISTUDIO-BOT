package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.local.ExchangeApiCredentials
import com.example.data.network.LiveSpotTradingClient
import com.example.data.network.LiveTradingIsolationGuard
import com.example.data.network.VpsBotApiService
import com.example.model.BotExecutionMode
import com.example.model.Exchange
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Fail-closed isolation: simulation may never reach a private live order path. */
class SimulationIsolationTest {

  private val credentials = ExchangeApiCredentials(
    exchange = Exchange.INDODAX,
    apiKey = "test-key",
    apiSecret = "test-secret",
  )

  @Test
  fun simulationMode_blocksAllPrivateLiveOrderCalls() = runBlocking {
    val client = LiveSpotTradingClient()
    val buy = runCatching {
      client.placeSpotBuy(
        credentials = credentials,
        pair = "BTC/IDR",
        quoteAmount = 100_000.0,
        referencePrice = 1_000_000.0,
        feePct = 0.1,
        taxPct = 0.1,
        executionMode = BotExecutionMode.PAPER_SIMULATION,
      )
    }
    assertTrue(buy.exceptionOrNull() is IllegalStateException)
    assertTrue(buy.exceptionOrNull()?.message.orEmpty().contains("DIBLOKIR ISOLASI"))

    val sell = runCatching {
      client.placeSpotSell(
        credentials = credentials,
        pair = "BTC/IDR",
        coinQuantity = 1.0,
        referencePrice = 1_000_000.0,
        feePct = 0.1,
        taxPct = 0.1,
        executionMode = BotExecutionMode.PAPER_SIMULATION,
      )
    }
    assertTrue(sell.exceptionOrNull() is IllegalStateException)
    assertTrue(sell.exceptionOrNull()?.message.orEmpty().contains("DIBLOKIR ISOLASI"))
  }

  @Test
  fun simulationMode_neverTriggersLiveCycleOrVpsExecution() {
    assertFalse(LiveTradingIsolationGuard.isLiveSpot(BotExecutionMode.PAPER_SIMULATION))
    assertTrue(LiveTradingIsolationGuard.isLiveSpot(BotExecutionMode.LIVE_SPOT_TRADE_ONLY))
    try {
      LiveTradingIsolationGuard.requireLiveSpot(BotExecutionMode.PAPER_SIMULATION, "test order")
      fail("Simulation must be rejected before any order call")
    } catch (_: IllegalStateException) {
      // expected fail-closed
    }

    // VPS client is monitor/config only: it has no order/cancel/buy/sell mutation method.
    val forbidden = listOf("order", "buy", "sell", "cancel", "trade")
    VpsBotApiService::class.java.methods.forEach { method ->
      val name = method.name.lowercase()
      assertTrue(
        "VPS endpoint ${method.name} must not be an order mutation",
        forbidden.none { name.contains(it) },
      )
    }
  }

  @Test
  fun paperEngine_hasNoLiveCredentialDependency() {
    val credentialTypes = (
      PaperTradingBotEngine::class.java.declaredFields.map { it.type.name } +
        PaperTradingBotEngine::class.java.declaredConstructors.flatMap { c -> c.parameterTypes.map { it.name } }
      ).distinct()
    assertTrue(credentialTypes.none { it.contains("Credential", ignoreCase = true) })
    assertTrue(credentialTypes.none { it.contains("LiveSpotTradingClient", ignoreCase = true) })
    assertTrue(credentialTypes.none { it.contains("SecureApiCredentialStore", ignoreCase = true) })
  }
}
