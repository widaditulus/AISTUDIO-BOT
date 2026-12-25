package com.example

import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.OpenPosition
import com.example.model.VirtualWallets
import com.example.util.PortfolioValuationCalculator
import org.junit.Assert.assertEquals
import org.junit.Test

class PortfolioReconciliationTest {

  @Test
  fun paperPortfolio_reconcilesEquityExitCostAndCapitalBasisWithBigDecimal() {
    val openPos = OpenPosition(
      id = "pos-1",
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_000_000_000.0,
      currentPrice = 1_050_000_000.0,
      breakEvenPrice = 1_007_000_000.0,
      capitalAllocated = 10_000_000.0,
      acquiredCoinQty = 0.01,
      entryFeeAndTaxPaid = 21_110.0,
      roundTripFeeTaxPct = 0.6322,
      unrealizedNetPnlPercent = 4.3,
      unrealizedNetPnlValue = 430_000.0,
      openedAtLabel = "10:00:00 WIB",
      isLiveOrder = false,
    )
    val state = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = BotConfig(targetExchange = Exchange.INDODAX, activePairs = setOf("BTC/IDR")),
      wallets = VirtualWallets(idrAvailable = 40_000_000.0, idrInitialCapital = 50_000_000.0),
      openPositions = listOf(openPos),
    )

    val summary = PortfolioValuationCalculator.computeRealtimeSummary(
      botState = state,
      liveStatus = null,
      livePricesByKey = mapOf("${Exchange.INDODAX.id}|BTC/IDR" to 1_050_000_000.0),
      lastUpdatedMillis = 1234L,
    )

    assertEquals(40_000_000.0, summary.cashBalance, 0.01)
    assertEquals(10_500_000.0, summary.activeCoinsMarketValue, 0.01)
    assertEquals(50_500_000.0, summary.totalEquityValue, 0.01)
    assertEquals(50_000_000.0, summary.capitalBasisValue, 0.01)
    assertEquals(10_000_000.0, summary.allocatedCapitalValue, 0.01)
    val expectedExitCost = 10_500_000.0 * (0.6322 / 200.0)
    assertEquals(expectedExitCost, summary.estimatedExitCostValue, 0.5)
    assertEquals(summary.totalEquityValue - summary.estimatedExitCostValue, summary.netEquityValue, 0.01)
  }

  @Test
  fun emptyPaperPortfolio_hasZeroExitCostAndEqualGrossNetEquity() {
    val state = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = BotConfig(targetExchange = Exchange.BINANCE, activePairs = setOf("BTC/USDT")),
      wallets = VirtualWallets(usdtAvailable = 1_500.0, usdtInitialCapital = 1_500.0),
      openPositions = emptyList(),
    )

    val summary = PortfolioValuationCalculator.computeRealtimeSummary(
      botState = state,
      liveStatus = null,
      livePricesByKey = emptyMap(),
    )

    assertEquals(1_500.0, summary.totalEquityValue, 1e-6)
    assertEquals(1_500.0, summary.netEquityValue, 1e-6)
    assertEquals(1_500.0, summary.capitalBasisValue, 1e-6)
    assertEquals(0.0, summary.estimatedExitCostValue, 1e-6)
    assertEquals(0.0, summary.allocatedCapitalValue, 1e-6)
  }
}
