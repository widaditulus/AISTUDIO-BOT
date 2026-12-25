package com.example

import com.example.data.bot.BulkMarketPairQuote
import com.example.data.bot.FullMarketScreener
import com.example.data.bot.SpotPairMetadata
import com.example.model.Exchange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Anti-micin / anti-delisting metadata gate is fail-closed and stays Spot-only. */
class FullMarketScreenerMetadataTest {

  private fun quote(
    base: String,
    metadata: SpotPairMetadata,
    volume: Double = 1_000_000.0,
    bid: Double = 99.9,
    ask: Double = 100.0,
  ) = BulkMarketPairQuote(
    exchange = Exchange.BINANCE,
    symbol = "$base/USDT",
    baseAsset = base,
    quoteAsset = "USDT",
    lastPrice = 100.0,
    highestBid = bid,
    lowestAsk = ask,
    quoteVolume24h = volume,
    change24hPct = 1.0,
    metadata = metadata,
  )

  @Test
  fun onlyActiveSpotPairsAreEligible() {
    assertTrue(FullMarketScreener.isSpotPairEligible(SpotPairMetadata("TRADING", true)))
    assertTrue(FullMarketScreener.isSpotPairEligible(SpotPairMetadata("ONLINE", true)))
    assertFalse(FullMarketScreener.isSpotPairEligible(SpotPairMetadata("BREAK", true)))
    assertFalse(FullMarketScreener.isSpotPairEligible(SpotPairMetadata("TRADING", false)))
    assertFalse(FullMarketScreener.isSpotPairEligible(SpotPairMetadata("TRADING", true, setOf("MONITORING"))))
    assertFalse(FullMarketScreener.isSpotPairEligible(SpotPairMetadata("TRADING", true, setOf("SEED"))))
    assertFalse(FullMarketScreener.isSpotPairEligible(SpotPairMetadata(null, null)))
  }

  @Test
  fun stage1ExcludesDelistedAndTaggedPairs() {
    val passed = FullMarketScreener().applyStage1LiquidityAndSpreadFilter(
      exchange = Exchange.BINANCE,
      universe = listOf(
        quote("BTC", SpotPairMetadata("TRADING", true)),
        quote("XYZ", SpotPairMetadata("BREAK", true)),
        quote("ABC", SpotPairMetadata("TRADING", true, setOf("MONITORING"))),
        quote("DEF", SpotPairMetadata("TRADING", true, setOf("SEED"))),
      ),
      excludeMegaCaps = false,
    )
    assertEquals(listOf("BTC/USDT"), passed.map { it.symbol })
  }

  @Test
  fun establishedAssetPriorityCoversBlueChips() {
    assertTrue(FullMarketScreener.ESTABLISHED_LARGE_CAPS.containsAll(setOf("BTC", "ETH", "BNB", "SOL", "XRP")))
    // Mega-cap exclusion semantics stay BTC/ETH so the alt radar is not shrunk.
    assertEquals(setOf("BTC", "ETH"), FullMarketScreener.MEGA_CAP_BASES)
  }
}
