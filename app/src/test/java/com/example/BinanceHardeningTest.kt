package com.example

import com.example.data.network.LiveSpotTradingClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-10a: market lot rules, timestamp resync and -1021 classification. */
class BinanceHardeningTest {

  @Test
  fun marketLotSizeOverridesLotSize() {
    val rules = LiveSpotTradingClient.Companion.BinanceSymbolRules(
      stepSize = "0.01000000",
      minQty = 0.1,
      marketStepSize = "0.00100000",
      marketMinQty = 0.002,
    )
    assertEquals("0.00100000", LiveSpotTradingClient.binanceMarketStepSize(rules))
    assertEquals(0.002, LiveSpotTradingClient.binanceMarketMinQty(rules), 0.0)
  }

  @Test
  fun marketLotFallsBackToLotSize() {
    val rules = LiveSpotTradingClient.Companion.BinanceSymbolRules(
      stepSize = "0.01000000",
      minQty = 0.1,
    )
    assertEquals("0.01000000", LiveSpotTradingClient.binanceMarketStepSize(rules))
    assertEquals(0.1, LiveSpotTradingClient.binanceMarketMinQty(rules), 0.0)
  }

  @Test
  fun timestampErrorDetection() {
    assertTrue(LiveSpotTradingClient.isBinanceTimestampError(400, """{"code":-1021,"msg":"Timestamp"}"""))
    assertFalse(LiveSpotTradingClient.isBinanceTimestampError(400, """{"code":-2010,"msg":"rejected"}"""))
    assertFalse(LiveSpotTradingClient.isBinanceTimestampError(500, """{"code":-1021}"""))
  }

  @Test
  fun timeResyncAfterInterval() {
    assertTrue(LiveSpotTradingClient.shouldResyncBinanceTime(false, 0L, 1L))
    assertFalse(LiveSpotTradingClient.shouldResyncBinanceTime(true, 0L, 9 * 60_000L))
    assertTrue(LiveSpotTradingClient.shouldResyncBinanceTime(true, 0L, 10 * 60_000L))
  }
}
