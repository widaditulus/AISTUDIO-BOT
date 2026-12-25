package com.example

import com.example.data.bot.PerAssetDirectionAnalyzer
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.OhlcvCandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PerAssetDirectionAnalyzerTest {

  private val analyzer = PerAssetDirectionAnalyzer()

  @Test
  fun report_usesHeuristicScoreAndMidPriceSpread() {
    val candles = (1..60).map { i ->
      val base = 100.0 + i * 0.2
      OhlcvCandle(
        timestampSec = i * 900L,
        open = base,
        high = base + 0.8,
        low = base - 0.6,
        close = base + 0.1,
        volume = 1_000.0,
      )
    }
    val report = analyzer.analyzeAsset(
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      timeframeLabel = "15m",
      candles = candles,
      feeProfile = AppSettings().defaultOfficialProfileFor(Exchange.BINANCE),
      bestBidAsk = 100.0 to 100.4,
      includesLiveFormingCandle = true,
    )

    // Mid = 100.2, Spread = 0.4 / 100.2 = 0.3992% -> rounds to 0.40%
    assertTrue("Expected Skor X/100 label in header: ${report.point1Header}", report.point1Header.contains("Skor "))
    assertTrue("Expected mid-price spread 0.40%: ${report.point2Proof}", report.point2Proof.contains("Spread 0.40%"))
    assertTrue("Expected heuristic disclaimer: ${report.point5BotStatus}", report.point5BotStatus.contains("heuristik"))
    assertFalse("Must not contain '+ +' typo", report.point5BotStatus.contains("+ +"))
    assertEquals(
      report.walkForwardSampleTrades,
      report.walkForwardWins + report.walkForwardLosses,
    )
    assertTrue(report.walkForwardTimeouts <= report.walkForwardSampleTrades)
  }

  @Test
  fun insufficientCandles_disclosesFallback() {
    val shortCandles = (1..10).map { i ->
      OhlcvCandle(
        timestampSec = i * 900L,
        open = 10_000.0,
        high = 10_100.0,
        low = 9_900.0,
        close = 10_050.0,
        volume = 500.0,
      )
    }
    val report = analyzer.analyzeAsset(
      exchange = Exchange.INDODAX,
      pair = "XRP/IDR",
      timeframeLabel = "15m",
      candles = shortCandles,
      feeProfile = AppSettings().defaultOfficialProfileFor(Exchange.INDODAX),
    )

    assertTrue(report.point3Target.contains("Fallback"))
    assertTrue(report.point4Invalidation.contains("Fallback"))
    assertEquals(0, report.walkForwardSampleTrades)
  }
}
