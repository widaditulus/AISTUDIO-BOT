package com.example

import com.example.data.bot.HoldingsFetchState
import com.example.data.bot.PositionRecoveryManager
import com.example.data.local.ExecutionEngineMode
import com.example.data.local.SignalLedgerEvaluator
import com.example.data.network.AmbiguousOrderException
import com.example.data.network.isAmbiguousOrderOutcome
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.MarketRegime
import com.example.model.OpenPosition
import com.example.model.ScalpingStrategy
import com.example.model.SignalAuditStatus
import com.example.model.SignalHistoryEntry
import com.example.model.SpotAssetHolding
import com.example.model.StrategyAccuracyRow
import com.example.model.StrategyEligibilityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Wave 1-2 regression: ambiguous orders, fetch-failed recovery, EXPIRED metrics, VPS label. */
class ReconciliationAndAtomicityTest {

  @Test
  fun `ambiguous order outcomes are 5xx network and unknown statuses only`() {
    assertTrue(isAmbiguousOrderOutcome(500, isNetworkFailure = false))
    assertTrue(isAmbiguousOrderOutcome(503, isNetworkFailure = false))
    assertTrue(isAmbiguousOrderOutcome(451, isNetworkFailure = false))
    assertTrue(isAmbiguousOrderOutcome(null, isNetworkFailure = false))
    assertTrue(isAmbiguousOrderOutcome(200, isNetworkFailure = true))
    assertFalse(isAmbiguousOrderOutcome(400, isNetworkFailure = false))
    assertFalse(isAmbiguousOrderOutcome(401, isNetworkFailure = false))

    val ex = AmbiguousOrderException(Exchange.BINANCE, "BTC/USDT", "qp-b-123")
    assertEquals("qp-b-123", ex.clientOrderId)
    assertEquals(Exchange.BINANCE, ex.exchange)
    assertEquals("BTC/USDT", ex.pair)
  }

  @Test
  fun `recovery fetch failure keeps qty while successful zero holding is a discrepancy`() {
    val settings = AppSettings()
    val pair = "SOL/IDR"
    val fee = settings.feeProfileFor(Exchange.INDODAX, pair)
    val pos = OpenPosition(
      id = "pos-recovery-1",
      exchange = Exchange.INDODAX,
      pair = pair,
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      side = "LONG",
      entryPrice = 1_000_000.0,
      currentPrice = 960_000.0,
      highestPriceSeen = 1_005_000.0,
      breakEvenPrice = 1_006_400.0,
      capitalAllocated = 2_000_000.0,
      acquiredCoinQty = 1.995,
      entryFeeAndTaxPaid = 4_222.0,
      roundTripFeeTaxPct = fee.totalRoundTripPct,
      unrealizedNetPnlPercent = -4.0,
      unrealizedNetPnlValue = -80_000.0,
      openedAtLabel = "09:00",
      isLiveOrder = true,
    )
    val state = BotState(
      config = BotConfig(targetExchange = Exchange.INDODAX),
      openPositions = listOf(pos),
    )
    val recovery = PositionRecoveryManager()
    val prices = mapOf("indodax|$pair" to 960_000.0)

    val failed = recovery.reconcileOnStartupOrRestart(
      botState = state,
      settings = settings,
      livePricesByKey = prices,
      liveHoldingsByExchange = emptyMap(),
      holdingsFetchState = HoldingsFetchState.FAILED,
    )
    assertEquals(1.995, failed.updatedBotState.openPositions.single().acquiredCoinQty, 0.0)
    assertTrue(failed.needsReconciliationIds.contains("pos-recovery-1"))
    assertEquals("RECONCILE_REQUIRED", failed.updatedBotState.openPositions.single().lastSellGateStatus)

    val missing = recovery.reconcileOnStartupOrRestart(
      botState = state,
      settings = settings,
      livePricesByKey = prices,
      liveHoldingsByExchange = mapOf(Exchange.INDODAX to emptyList()),
      holdingsFetchState = HoldingsFetchState.SUCCESS,
    )
    assertTrue(missing.discrepancyPositionIds.contains("pos-recovery-1"))
    assertEquals(1.995, missing.updatedBotState.openPositions.single().acquiredCoinQty, 0.0)
    assertEquals("RECONCILE_REQUIRED", missing.updatedBotState.openPositions.single().lastSellGateStatus)

    val partial = recovery.reconcileOnStartupOrRestart(
      botState = state,
      settings = settings,
      livePricesByKey = prices,
      liveHoldingsByExchange = mapOf(
        Exchange.INDODAX to listOf(
          SpotAssetHolding(exchange = Exchange.INDODAX, asset = "SOL", freeQty = 0.5),
        ),
      ),
      holdingsFetchState = HoldingsFetchState.SUCCESS,
    )
    // T4: lagged/short exchange balance must not permanently shrink local qty.
    assertEquals(1.995, partial.updatedBotState.openPositions.single().acquiredCoinQty, 0.0)
    assertEquals("RECONCILE_REQUIRED", partial.updatedBotState.openPositions.single().lastSellGateStatus)
    assertTrue(partial.needsReconciliationIds.contains("pos-recovery-1"))
  }

  @Test
  fun `merged accuracy keeps WIN plus LOSS win rate and adds EXPIRED resolved metrics`() {
    val row = StrategyAccuracyRow(
      strategyId = "s1",
      strategyName = "Sniper",
      timeframe = "15m",
      backtestBars = 100,
      regimeMatchedBars = 40,
      backtestWins = 1,
      backtestLosses = 1,
      totalWins = 1,
      totalLosses = 1,
      totalTrades = 2,
      winRatePct = 50.0,
      avgNetProfitPct = 1.0,
      eligibilityStatus = StrategyEligibilityStatus.LAYAK,
      eligibilityReasonId = "",
    )
    fun entry(id: Long, status: SignalAuditStatus, pct: Double?) = SignalHistoryEntry(
      id = id,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      timeframe = "15m",
      strategyName = "Sniper",
      marketRegime = MarketRegime.SIDEWAYS_RANGING,
      entryPrice = 100.0,
      breakevenPrice = 101.0,
      netTpPrice = 102.0,
      slPrice = 99.0,
      createdAtMillis = 1L,
      status = status,
      realizedNetPct = pct,
    )
    val history = listOf(
      entry(1, SignalAuditStatus.WIN, 2.0),
      entry(2, SignalAuditStatus.LOSS, -1.0),
      entry(3, SignalAuditStatus.EXPIRED, 0.5),
      entry(4, SignalAuditStatus.PENDING, null),
    )

    val merged = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(listOf(row), history).single()
    assertEquals(50.0, merged.winRatePct, 1e-9)
    assertEquals(0.5, merged.avgRealizedNetPct, 1e-9)
    assertEquals(3, merged.totalResolved)
    assertEquals(1, merged.liveExpired)
  }

  @Test
  fun `VPS mode is labelled monitor simulation cloud`() {
    assertEquals("Mode Monitor / Simulasi Cloud", ExecutionEngineMode.VPS_CLOUD.titleId)
    assertTrue(ExecutionEngineMode.VPS_CLOUD.descriptionId.contains("belum berjalan di VPS"))
  }
}
