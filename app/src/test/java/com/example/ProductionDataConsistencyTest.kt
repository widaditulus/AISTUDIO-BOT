package com.example

import com.example.data.bot.FullMarketScreener
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.local.SignalLedgerEvaluator
import com.example.model.OrderbookDepthAnalysis
import com.example.model.StrategyAccuracyRow
import com.example.model.StrategyEligibilityStatus
import com.example.util.CurrencyFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductionDataConsistencyTest {

  @Test
  fun thresholdConstants_areDistinctAndAccurate() {
    assertEquals(0.80, MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT, 1e-9)
    assertEquals(1.10, FullMarketScreener.MIN_ENTRY_EXPECTED_NET_PCT, 1e-9)
  }

  @Test
  fun orderbookPressureClassification_respects65PctThreshold() {
    assertEquals("Tekanan Beli Dominan", OrderbookDepthAnalysis.classifyPressure(65.0, 35.0))
    assertEquals("Tekanan Beli Dominan", OrderbookDepthAnalysis.classifyPressure(72.5, 27.5))
    assertEquals("Tekanan Jual Dominan", OrderbookDepthAnalysis.classifyPressure(35.0, 65.0))
    assertEquals("Orderbook Seimbang", OrderbookDepthAnalysis.classifyPressure(55.0, 45.0))
    assertEquals("Orderbook Seimbang", OrderbookDepthAnalysis.classifyPressure(64.9, 35.1))
  }

  @Test
  fun signalLedgerBadge_hidesMisleading100PctWhenTradesBelow2() {
    val row = StrategyAccuracyRow(
      strategyId = "sniper",
      strategyName = "Sniper",
      timeframe = "15m",
      backtestBars = 100,
      regimeMatchedBars = 40,
      backtestWins = 1,
      backtestLosses = 0,
      liveWins = 0,
      liveLosses = 0,
      livePending = 0,
      liveExpired = 0,
      totalWins = 1,
      totalLosses = 0,
      totalTrades = 1,
      winRatePct = 100.0,
      avgNetProfitPct = 1.5,
      eligibilityStatus = StrategyEligibilityStatus.LAYAK,
      eligibilityReasonId = "Single sample",
    )
    val (badge, isHighRisk) = SignalLedgerEvaluator.buildPrimaryAccuracyBadge(listOf(row), "Sniper")
    assertTrue(isHighRisk)
    assertTrue(badge.contains("Sampel Kurang"))
    assertFalse(badge.contains("100% Win-Rate"))
    assertFalse(badge.contains("(("))
  }

  @Test
  fun compactPriceFormatter_formatsIdrAndUsdCleanly() {
    assertEquals("Rp 873,3 Jt", CurrencyFormatter.formatCompactPrice(873_300_000.0, "IDR"))
    assertEquals("Rp 1,5 M", CurrencyFormatter.formatCompactPrice(1_500_000_000.0, "IDR"))
    assertEquals("$96.4K", CurrencyFormatter.formatCompactPrice(96_400.0, "USDT"))
  }
}
