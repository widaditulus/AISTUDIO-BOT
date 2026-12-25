package com.example

import com.example.data.bot.BotEntryGuard
import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.quant.BearishDecisionGuard
import com.example.data.quant.BearishSpotDecision
import com.example.data.quant.PendingFvgLimitOrder
import com.example.data.quant.SpotReversalConfirmation
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.OpenPosition
import com.example.model.VirtualWallets
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pack 1-3 invariants: Spot never auto-sells at a loss, futures SL, slots, safety orders, entry net. */
class InvariantPackRegressionTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  @Test
  fun spotPosition_neverAutoSellsOnMinus20PctFlashCrash() {
    val base = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(idrAvailable = 10_000_000.0, idrInitialCapital = 10_000_000.0),
    )
    val withPos = engine.openVirtualLongPosition(
      currentState = base,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 1_500_000_000.0,
      capital = 1_000_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
      enforceWalletBalance = true,
    )
    assertFalse(withPos.openPositions.single().emergencyCrashBreakerEnabled)

    val key = "indodax|BTC/IDR"
    val crashed = 1_500_000_000.0 * 0.80
    val (after, _) = engine.evaluatePaperExitsOnly(
      currentState = withPos,
      livePricesByKey = mapOf(key to crashed),
      settings = settings,
      catastrophicBreakerPairs = setOf(key),
    )
    assertEquals(1, after.openPositions.size)
    assertTrue(after.closedTrades.isEmpty())
    assertTrue(after.openPositions.single().recoveryModeActive || after.openPositions.single().currentPrice < after.openPositions.single().entryPrice)
  }

  @Test
  fun legacyFuturesPosition_noLongerAutoHardStops() {
    val base = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      config = BotConfig(targetExchange = Exchange.BINANCE),
      wallets = VirtualWallets(usdtAvailable = 10_000.0, usdtInitialCapital = 10_000.0),
    )
    val withPos = engine.openVirtualLongPosition(
      currentState = base,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 100.0,
      capital = 1_000.0,
      signalScore = 70,
      entryTfLabel = "5m",
      settings = settings,
      enforceWalletBalance = true,
      customStopLossPrice = 95.0,
    )
    assertEquals(1, withPos.openPositions.size)

    val (after, _) = engine.evaluatePaperExitsOnly(
      currentState = withPos,
      livePricesByKey = mapOf("binance|BTC/USDT" to 94.0),
      settings = settings,
    )
    // BEHAVIOR_CHANGE (WP-S2b): Futures removed (Spot-only); no automatic hard SL branch.
    assertEquals(1, after.openPositions.size)
    assertTrue(after.closedTrades.isEmpty())
  }

  @Test
  fun resetSimulation_rejectedInLiveSpotMode_localAndBackend() {
    val live = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      isRunning = true,
      wallets = VirtualWallets(usdtAvailable = 1_000.0, idrAvailable = 25_000_000.0),
      pendingFvgOrders = listOf(pending("fvg-live", "BTC/IDR")),
    )
    val result = engine.updateVirtualWalletBalances(live, 0.0, 0.0, resetAllSimulation = true)
    assertEquals(live, result)
    assertTrue(result.isRunning)
    // Backend parity: reset_simulation_atomic raises LiveSpotResetForbidden -> HTTP 409
    // in backend/test_p0_hardening_extra.py.
  }

  @Test
  fun manualBuy_blocksDuplicatePairAndSlot8() {
    val exchange = Exchange.INDODAX
    val onePair = BotState(
      config = BotConfig(targetExchange = exchange, maxOpenPositions = 7),
      openPositions = listOf(position("p1", "BTC/IDR", isLive = true)),
    )
    assertNotNull(
      BotEntryGuard.manualBuyBlockReason(onePair, exchange, "BTC/IDR", isLive = true),
    )
    assertNull(
      BotEntryGuard.manualBuyBlockReason(onePair, exchange, "ETH/IDR", isLive = true),
    )

    val sevenPairs = BotState(
      config = BotConfig(targetExchange = exchange, maxOpenPositions = 7),
      openPositions = (1..7).map { position("p$it", "COIN$it/IDR", isLive = true) },
    )
    val slot8Reason = BotEntryGuard.manualBuyBlockReason(sevenPairs, exchange, "COIN8/IDR", isLive = true)
    assertNotNull(slot8Reason)
    assertTrue(slot8Reason!!.contains("Slot penuh"))
  }

  @Test
  fun safetyOrders_respectSlotBudget_andUseBigDecimalHalfUp() {
    // Cash-limited slot: 3M × 90% / 3 = 900k (not raw orderCapital 2.5M).
    val slot = CapitalSplitMath.effectiveActiveSlotCapital(2_500_000.0, 3_000_000.0, 3, scale = 0)
    assertEquals(0, slot.compareTo(BigDecimal("900000")))
    assertEquals(0, CapitalSplitMath.safetyOrderCapital(slot, 1).compareTo(BigDecimal("180000")))

    // HALF_UP at 8 decimals: 100.00000003 × 20% = 20.000000006 -> 20.00000001
    assertEquals(
      0,
      CapitalSplitMath.safetyOrderCapital(BigDecimal("100.00000003"), 1)
        .compareTo(BigDecimal("20.00000001")),
    )
    // 285M slot, SO-2 weight 20% -> 57M exact.
    assertEquals(
      0,
      CapitalSplitMath.safetyOrderCapital(BigDecimal("285000000"), 1)
        .compareTo(BigDecimal("57000000")),
    )
  }

  @Test
  fun entryNetGuard_rejects095Pct_accepts110Pct() {
    val guard = MultiExchangeCostGuard()
    val fee = ExchangeFeeProfile(
      exchange = Exchange.BINANCE,
      buyFeePct = 0.0,
      buyTaxPct = 0.0,
      sellFeePct = 0.0,
      sellTaxPct = 0.0,
      buyBourseFeePct = 0.0,
      sellBourseFeePct = 0.0,
    )
    val entry = 1_000.0
    val schedule = guard.resolveCostSchedule(Exchange.BINANCE, feeProfile = fee)
    fun priceForNet(targetPct: Double): Double {
      var lo = entry
      var hi = entry * 2.0
      repeat(120) {
        val mid = (lo + hi) / 2.0
        if (guard.computeNetReturnPct(entry, mid, schedule = schedule) < targetPct) lo = mid else hi = mid
      }
      return hi
    }

    val reject = guard.validateEntryNetUpside(
      exchange = Exchange.BINANCE,
      entryPrice = entry,
      nearestStructuralTargetPrice = priceForNet(0.95),
      feeProfile = fee,
    )
    assertFalse(reject.allowed)
    assertEquals(MultiExchangeCostGuard.MIN_ENTRY_NET_UPSIDE_PCT, reject.requiredMinNetPct, 1e-9)

    val accept = guard.validateEntryNetUpside(
      exchange = Exchange.BINANCE,
      entryPrice = entry,
      nearestStructuralTargetPrice = priceForNet(MultiExchangeCostGuard.MIN_ENTRY_NET_UPSIDE_PCT),
      feeProfile = fee,
    )
    assertTrue(accept.allowed)
    assertEquals(MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT, 0.80, 1e-9)
  }

  @Test
  fun liveSpotBearishGate_matchesPaperEngineStrongDowntrendLock() {
    val confirmed = SpotReversalConfirmation(
      k1MssBodyClose = true,
      k2Capitulation = true,
      k3RsiBullishDivergence = true,
      k4RetestOrFvgWithRr = true,
      isCounterTrend = true,
      netProfitPct = 1.25,
      riskRewardRatio = 1.8,
    )
    assertTrue(BearishDecisionGuard.isBearishHardRegime("STRONG_DOWNTREND", null))
    assertTrue(BearishDecisionGuard.isBearishHardRegime(null, "VALID_BREAKOUT_BEAR"))

    val locked = BearishDecisionGuard.evaluateBearishSpotGate(
      isBearishRegime = true,
      allowBearishSpotReversalEntry = false,
      isSpotContext = true,
      confirmation = confirmed,
    )
    assertEquals(BearishSpotDecision.WAIT_AND_SEE, locked.decision)

    val noK1 = BearishDecisionGuard.evaluateBearishSpotGate(
      isBearishRegime = true,
      allowBearishSpotReversalEntry = true,
      isSpotContext = true,
      confirmation = confirmed.copy(k1MssBodyClose = false),
    )
    assertEquals(BearishSpotDecision.INSUFFICIENT_CONFIRMATION, noK1.decision)

    val accepted = BearishDecisionGuard.evaluateBearishSpotGate(
      isBearishRegime = true,
      allowBearishSpotReversalEntry = true,
      isSpotContext = true,
      confirmation = confirmed,
    )
    assertEquals(BearishSpotDecision.ACCEPT_REVERSAL, accepted.decision)

    // Decoupling bypass still requires K1 + score >= 3.
    assertTrue(BearishDecisionGuard.isDecouplingBypassAllowed(true, true, confirmed))
    assertFalse(BearishDecisionGuard.isDecouplingBypassAllowed(true, true, confirmed.copy(k1MssBodyClose = false)))
    assertFalse(
      BearishDecisionGuard.isDecouplingBypassAllowed(
        true,
        true,
        confirmed.copy(k2Capitulation = false, k3RsiBullishDivergence = false, k4RetestOrFvgWithRr = false),
      ),
    )
  }

  private fun pending(id: String, pair: String) = PendingFvgLimitOrder(
    id = id,
    exchangeId = Exchange.INDODAX.id,
    pair = pair,
    strategyId = "momentum_impulse",
    limitEntryPrice = 900_000.0,
    fvgLowEdge = 890_000.0,
    fvgHighEdge = 910_000.0,
    createdClosedCandleTs = 1_760_000_000L,
  )

  private fun position(id: String, pair: String, isLive: Boolean) = OpenPosition(
    id = id,
    exchange = Exchange.INDODAX,
    pair = pair,
    entryPrice = 1_000_000.0,
    currentPrice = 1_000_000.0,
    breakEvenPrice = 1_002_000.0,
    capitalAllocated = 1_000_000.0,
    acquiredCoinQty = 1.0,
    entryFeeAndTaxPaid = 2_000.0,
    roundTripFeeTaxPct = 0.6,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "10:00",
    isLiveOrder = isLive,
  )
}
