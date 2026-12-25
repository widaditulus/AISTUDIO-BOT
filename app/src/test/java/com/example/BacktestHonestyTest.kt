package com.example

import com.example.data.bot.BacktestSimulator
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.OhlcvCandle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-9: open positions must be marked to market, never valued at cost. */
class BacktestHonestyTest {

  private val settings = AppSettings()
  private val baseTs = 1_700_000_000L

  private fun entryPatternBars(): MutableList<OhlcvCandle> {
    val bars = (0 until 70).map { i ->
      val p = 100.0 + (i % 5) * 0.4
      OhlcvCandle(baseTs + i * 900L, p - 0.3, p + 0.8, p - 0.9, p, 120.0)
    }.toMutableList()
    // Stop-hunt sweep & reclaim (same deterministic pattern as the existing backtest test).
    bars[68] = OhlcvCandle(baseTs + 68 * 900L, 99.6, 100.8, 97.5, 100.5, 320.0)
    bars[69] = OhlcvCandle(baseTs + 69 * 900L, 100.5, 100.7, 100.2, 100.4, 25.0)
    return bars
  }

  @Test
  fun decliningOpenPosition_isMarkedToMarketNegative_notZero() {
    val bars = entryPatternBars()
    while (bars.size <= 84) bars.add(bars.last())
    // After the entry bar, price keeps falling: the open position must be marked down.
    (70..84).forEach { i ->
      val p = 100.4 - (i - 69) * 1.2
      bars[i] = OhlcvCandle(baseTs + i * 900L, p + 0.3, p + 0.5, p - 0.8, p, 150.0)
    }
    val report = BacktestSimulator().runWalkForwardSimulation(
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      timeframeLabel = "15M",
      candles = bars,
      initialCapital = 1_000.0,
      feeProfile = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT"),
      includesLiveFormingCandle = true,
      useCapitalPlanTranches = true,
      safetyOrderDropPct = 1.0,
    )
    assertTrue("open position must be marked to market", report.danglingPositionsCount == 1)
    assertTrue("falling open position must be negative, was ${report.totalNetProfitValue}", report.totalNetProfitValue < 0.0)
    assertTrue(report.maxFloatingDrawdownPct > 0.0)
  }

  @Test
  fun targetReached_closesWinningTrade() {
    val bars = entryPatternBars()
    while (bars.size <= 85) bars.add(bars.last())
    (70..85).forEach { i ->
      val p = 101.5 + (i - 70) * 1.5
      bars[i] = OhlcvCandle(baseTs + i * 900L, p - 0.4, p + 1.0, p - 0.8, p, 180.0)
    }
    val report = BacktestSimulator().runWalkForwardSimulation(
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      timeframeLabel = "15M",
      candles = bars,
      initialCapital = 1_000.0,
      feeProfile = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT"),
      includesLiveFormingCandle = true,
    )
    assertTrue("expected at least one closed trade", report.totalTradesExecuted >= 1)
    assertTrue("expected a winning target exit", report.winningTrades >= 1)
    assertTrue("all-target scenario must be profitable, was ${report.totalNetProfitValue}", report.totalNetProfitValue > 0.0)
    assertEquals(0, report.danglingPositionsCount)
  }
}
