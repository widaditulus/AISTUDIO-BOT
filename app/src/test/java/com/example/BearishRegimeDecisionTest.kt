package com.example

import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.quant.BearishCandlePattern
import com.example.data.quant.BearishDecisionGuard
import com.example.data.quant.BearishSpotDecision
import com.example.data.quant.QuantIndicatorEngine
import com.example.data.quant.SpotReversalConfirmation
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.OhlcvCandle
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bearish-regime reinforcement: EMA50 safety, RSI divergence (closed pivots only),
 * MSS body-close K1, Spot 0..4 scorer, decoupling bypass, ATR Safety-Order spacing
 * and Futures Short "sell on rally".
 */
class BearishRegimeDecisionTest {
  private val engine = QuantIndicatorEngine()

  private fun candle(
    open: Double,
    high: Double,
    low: Double,
    close: Double,
    volume: Double = 100.0,
    ts: Long = 0L,
  ) = OhlcvCandle(ts, open, high, low, close, volume)

  private fun acceptedConfirmation() = SpotReversalConfirmation(
    k1MssBodyClose = true,
    k2Capitulation = true,
    k3RsiBullishDivergence = true,
    k4RetestOrFvgWithRr = true,
    isCounterTrend = true,
    netProfitPct = 2.0,
    riskRewardRatio = 2.0,
  )

  @Test
  fun `ema50 is safe for empty single flat and non-finite input without warmup zeros`() {
    assertTrue(engine.calculateEma50Series(emptyList()).isEmpty())

    val single = engine.calculateEma50Series(listOf(120.0))
    assertEquals(1, single.size)
    assertEquals(120.0, single[0], 1e-9)

    val flat = engine.calculateEma50Series(List(60) { 100.0 })
    assertEquals(60, flat.size)
    assertTrue(flat.all { it == 100.0 })

    val noisy = engine.calculateEma50Series(
      (1..80).map { i -> if (i % 7 == 0) Double.NaN else i.toDouble() },
    )
    assertEquals(80, noisy.size)
    assertTrue(noisy.all { it.isFinite() && it > 0.0 })
  }

  @Test
  fun `rsi oversold alone never accepts a spot reversal`() {
    val confirmation = SpotReversalConfirmation(
      k1MssBodyClose = false,
      k2Capitulation = false,
      k3RsiBullishDivergence = true,
      k4RetestOrFvgWithRr = false,
      isCounterTrend = true,
      netProfitPct = 2.0,
      riskRewardRatio = 2.0,
    )
    assertFalse(confirmation.isAccepted)
    val gate = BearishDecisionGuard.evaluateBearishSpotGate(
      isBearishRegime = true,
      allowBearishSpotReversalEntry = true,
      isSpotContext = true,
      confirmation = confirmation,
    )
    assertEquals(BearishSpotDecision.INSUFFICIENT_CONFIRMATION, gate.decision)
  }

  @Test
  fun `rsi bullish divergence needs a lower price low with a higher rsi low`() {
    assertTrue(BearishDecisionGuard.isBullishRsiDivergence(listOf(100.0, 90.0), listOf(30.0, 40.0)))
    assertFalse(BearishDecisionGuard.isBullishRsiDivergence(listOf(100.0, 110.0), listOf(30.0, 40.0)))
    assertFalse(BearishDecisionGuard.isBullishRsiDivergence(listOf(100.0, 90.0), listOf(40.0, 30.0)))
    assertFalse(BearishDecisionGuard.isBullishRsiDivergence(listOf(Double.NaN, 90.0), listOf(30.0, 40.0)))
    assertFalse(BearishDecisionGuard.isBullishRsiDivergence(listOf(100.0), listOf(30.0)))
  }

  @Test
  fun `wick breakout above lower high does not set K1 but body close does`() {
    val lowerHigh = 105.0
    val wickOnly = candle(open = 100.0, high = 110.0, low = 99.0, close = 103.0)
    assertFalse(BearishDecisionGuard.isBodyCloseAbove(lowerHigh, wickOnly))

    val bodyClose = wickOnly.copy(close = 106.0)
    assertTrue(BearishDecisionGuard.isBodyCloseAbove(lowerHigh, bodyClose))
    assertFalse(BearishDecisionGuard.isBodyCloseAbove(null, bodyClose))
    assertFalse(BearishDecisionGuard.isBodyCloseAbove(Double.NaN, bodyClose))
  }

  @Test
  fun `strong downtrend waits and sees unless the opt-in flag is enabled`() {
    val confirmation = acceptedConfirmation()
    val wait = BearishDecisionGuard.evaluateBearishSpotGate(
      isBearishRegime = true,
      allowBearishSpotReversalEntry = false,
      isSpotContext = true,
      confirmation = confirmation,
    )
    assertEquals(BearishSpotDecision.WAIT_AND_SEE, wait.decision)
    assertEquals("BEARISH_REGIME_SPOT_WAIT_AND_SEE", wait.reasonId)

    val accepted = BearishDecisionGuard.evaluateBearishSpotGate(
      isBearishRegime = true,
      allowBearishSpotReversalEntry = true,
      isSpotContext = true,
      confirmation = confirmation,
    )
    assertEquals(BearishSpotDecision.ACCEPT_REVERSAL, accepted.decision)
  }

  @Test
  fun `opt-in reversal still requires K1 score 3 net 1_10 and rr 1_5`() {
    val confirmation = acceptedConfirmation()
    assertTrue(confirmation.isAccepted)
    assertEquals(4, confirmation.score)

    assertFalse(confirmation.copy(k1MssBodyClose = false).isAccepted)
    assertFalse(confirmation.copy(k2Capitulation = false, k3RsiBullishDivergence = false).isAccepted)
    assertFalse(confirmation.copy(netProfitPct = 1.09).isAccepted)
    assertFalse(confirmation.copy(riskRewardRatio = 1.49).isAccepted)

    val rejected = BearishDecisionGuard.evaluateBearishSpotGate(
      isBearishRegime = true,
      allowBearishSpotReversalEntry = true,
      isSpotContext = true,
      confirmation = confirmation.copy(k2Capitulation = false, k3RsiBullishDivergence = false),
    )
    assertEquals(BearishSpotDecision.INSUFFICIENT_CONFIRMATION, rejected.decision)
    assertEquals("BEARISH_REVERSAL_INSUFFICIENT_CONFIRMATION", rejected.reasonId)
  }

  @Test
  fun `decoupling bypass requires K1 and at least three of four confirmations`() {
    val confirmation = acceptedConfirmation()
    assertTrue(BearishDecisionGuard.isDecouplingBypassAllowed(true, true, confirmation))
    assertFalse(BearishDecisionGuard.isDecouplingBypassAllowed(false, true, confirmation))
    assertFalse(BearishDecisionGuard.isDecouplingBypassAllowed(true, false, confirmation))
    assertFalse(BearishDecisionGuard.isDecouplingBypassAllowed(true, true, confirmation.copy(k1MssBodyClose = false)))
    assertFalse(
      BearishDecisionGuard.isDecouplingBypassAllowed(
        true,
        true,
        confirmation.copy(k2Capitulation = false, k3RsiBullishDivergence = false),
      ),
    )
  }

  @Test
  fun `dynamic safety order distance is at least configured and grows with ATR`() {
    assertEquals(2.5, BearishDecisionGuard.dynamicSafetyOrderDistancePct(2.5, 0.5), 1e-9)
    assertEquals(4.5, BearishDecisionGuard.dynamicSafetyOrderDistancePct(2.5, 3.0), 1e-9)
    // Multiplier is clamped to 2.0.
    assertEquals(6.0, BearishDecisionGuard.dynamicSafetyOrderDistancePct(2.5, 3.0, atrMultiplier = 9.0), 1e-9)
    assertTrue(BearishDecisionGuard.dynamicSafetyOrderDistancePct(2.5, Double.NaN) >= 2.5)
  }

  // BEHAVIOR_CHANGE (WP-S2d): Futures removed (Spot-only).
  @Test
  fun `spot bearish gate stays wait and see without confirmed reversal`() {
    val confirmation = com.example.data.quant.SpotReversalConfirmation(
      k1MssBodyClose = true,
      k2Capitulation = true,
      k3RsiBullishDivergence = true,
      k4RetestOrFvgWithRr = true,
      isCounterTrend = true,
      netProfitPct = 1.25,
      riskRewardRatio = 1.8,
    )
    val gate = BearishDecisionGuard.evaluateBearishSpotGate(
      isBearishRegime = true,
      allowBearishSpotReversalEntry = false,
      isSpotContext = true,
      confirmation = confirmation,
    )
    assertEquals(com.example.data.quant.BearishSpotDecision.WAIT_AND_SEE, gate.decision)
  }
  @Test
  fun `candle anatomy is NaN-free on flat candles and detects bearish patterns`() {
    val flat = candle(open = 100.0, high = 100.0, low = 100.0, close = 100.0)
    val flatAnatomy = BearishDecisionGuard.analyzeCandle(flat)
    assertEquals(0.0, flatAnatomy.range, 0.0)
    assertEquals(0.0, flatAnatomy.lowerWickRatio, 0.0)
    assertEquals(0.0, flatAnatomy.upperWickRatio, 0.0)
    assertFalse(BearishDecisionGuard.isCapitulationAbsorption(flat, volumeSpike = 2.0, nearSupportOrSweep = true))

    val green = candle(open = 100.0, high = 105.0, low = 99.0, close = 104.0)
    val engulfing = candle(open = 105.0, high = 106.0, low = 99.0, close = 100.0)
    assertEquals(BearishCandlePattern.BEARISH_ENGULFING, BearishDecisionGuard.detectBearishCandlePattern(green, engulfing))

    val pinBar = candle(open = 100.0, high = 110.0, low = 99.0, close = 99.8)
    assertEquals(BearishCandlePattern.BEARISH_PIN_BAR, BearishDecisionGuard.detectBearishCandlePattern(green, pinBar))

    val lowerHighs = listOf(100.0, 95.0, 90.0)
    assertEquals(90.0, BearishDecisionGuard.latestLowerHigh(lowerHighs) ?: 0.0, 0.0)
    assertNull(BearishDecisionGuard.latestLowerHigh(listOf(90.0, 95.0, 100.0)))
  }

  @Test
  fun `hard bearish regime detection drives the reinforced short gate`() {
    assertTrue(BearishDecisionGuard.isBearishHardRegime("STRONG_DOWNTREND", null))
    assertTrue(BearishDecisionGuard.isBearishHardRegime("SIDEWAYS_RANGING", "VALID_BREAKOUT_BEAR"))
    assertTrue(BearishDecisionGuard.isBearishHardRegime(" strong_downtrend ", null))
    assertFalse(BearishDecisionGuard.isBearishHardRegime("BEARISH_CORRECTION", "FALSE_BREAKOUT_TRAP"))
    assertFalse(BearishDecisionGuard.isBearishHardRegime(null, null))
  }

  @Test
  fun `futures removed engine stays spot only`() {
    // BEHAVIOR_CHANGE (WP-S2b): Futures removed (Spot-only).
    val cfg = BotConfig(targetExchange = Exchange.BINANCE)
    assertTrue(cfg.isSpotNoLossLocked)
  }

  @Test
  fun `spot no-loss-sell floor is still at least 0_80 percent`() {
    assertTrue(MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT >= 0.80)
  }
}
