package com.example.data.quant

import com.example.model.Exchange
import com.example.model.OhlcvCandle
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Bearish-regime decision reinforcement (Spot reversal confirmation).
 * Pure Kotlin, closed candles only, no look-ahead.
 *
 * Spot entries are never turned into loss-taking sells: this guard only decides whether
 * a NEW spot entry is allowed. NO_LOSS_SELL (+0.80% net floor) stays absolute.
 */
data class CandleAnatomy(
  val range: Double,
  val bodyRatio: Double,
  val lowerWickRatio: Double,
  val upperWickRatio: Double,
  val isBullish: Boolean,
)

enum class BearishCandlePattern { NONE, BEARISH_ENGULFING, BEARISH_PIN_BAR }

data class SpotReversalConfirmation(
  val k1MssBodyClose: Boolean,
  val k2Capitulation: Boolean,
  val k3RsiBullishDivergence: Boolean,
  val k4RetestOrFvgWithRr: Boolean,
  val isCounterTrend: Boolean,
  val netProfitPct: Double,
  val riskRewardRatio: Double,
) {
  val score: Int
    get() = listOf(k1MssBodyClose, k2Capitulation, k3RsiBullishDivergence, k4RetestOrFvgWithRr).count { it }

  val isAccepted: Boolean
    get() = k1MssBodyClose &&
      score >= 3 &&
      netProfitPct >= BearishDecisionGuard.MIN_NET_ENTRY_PCT &&
      riskRewardRatio >= BearishDecisionGuard.MIN_SPOT_RR
}

enum class BearishSpotDecision { ACCEPT_REVERSAL, WAIT_AND_SEE, INSUFFICIENT_CONFIRMATION }

data class BearishSpotGateResult(
  val decision: BearishSpotDecision,
  val reasonId: String,
  val confirmation: SpotReversalConfirmation,
)

object BearishDecisionGuard {
  const val MIN_NET_ENTRY_PCT = 1.10
  const val MIN_SPOT_RR = 1.5
  const val MIN_ATR_MULTIPLIER = 1.5
  const val MAX_ATR_MULTIPLIER = 2.0
  const val MIN_VOLUME_SPIKE = 1.3
  private const val EPS = 1e-12

  fun analyzeCandle(candle: OhlcvCandle): CandleAnatomy {
    val range = (candle.high - candle.low).takeIf { it.isFinite() && it > EPS } ?: 0.0
    val isBullish = candle.close >= candle.open
    if (range <= EPS) return CandleAnatomy(0.0, 0.0, 0.0, 0.0, isBullish)
    val body = abs(candle.close - candle.open).coerceAtMost(range)
    val lower = (min(candle.open, candle.close) - candle.low).coerceIn(0.0, range)
    val upper = (candle.high - max(candle.open, candle.close)).coerceIn(0.0, range)
    return CandleAnatomy(range, body / range, lower / range, upper / range, isBullish)
  }

  fun isCapitulationAbsorption(
    candle: OhlcvCandle,
    volumeSpike: Double,
    nearSupportOrSweep: Boolean,
  ): Boolean {
    val anatomy = analyzeCandle(candle)
    val volumeOk = volumeSpike.isFinite() && volumeSpike >= MIN_VOLUME_SPIKE
    val longLowerWick = anatomy.lowerWickRatio >= 0.55 ||
      (anatomy.bodyRatio > 0.0 && anatomy.lowerWickRatio > 2.0 * anatomy.bodyRatio)
    return volumeOk && longLowerWick && nearSupportOrSweep
  }

  fun detectBearishCandlePattern(prev: OhlcvCandle?, curr: OhlcvCandle): BearishCandlePattern {
    val anatomy = analyzeCandle(curr)
    val closeInLowerThird = anatomy.range > EPS &&
      (curr.close - curr.low) / anatomy.range <= 1.0 / 3.0
    if (!anatomy.isBullish && anatomy.upperWickRatio >= 0.55 && closeInLowerThird) {
      return BearishCandlePattern.BEARISH_PIN_BAR
    }
    if (prev != null &&
      prev.close > prev.open &&
      curr.close < curr.open &&
      curr.open >= prev.close &&
      curr.close <= prev.open
    ) {
      return BearishCandlePattern.BEARISH_ENGULFING
    }
    return BearishCandlePattern.NONE
  }

  /** Pure divergence core: lower price low + higher RSI low, both finite. */
  fun isBullishRsiDivergence(priceLows: List<Double>, rsiValues: List<Double>): Boolean {
    if (priceLows.size < 2 || rsiValues.size < 2) return false
    val priceLow1 = priceLows[priceLows.size - 2]
    val priceLow2 = priceLows.last()
    val rsiLow1 = rsiValues[rsiValues.size - 2]
    val rsiLow2 = rsiValues.last()
    if (!priceLow1.isFinite() || !priceLow2.isFinite() || !rsiLow1.isFinite() || !rsiLow2.isFinite()) return false
    return priceLow2 < priceLow1 && rsiLow2 > rsiLow1
  }

  /**
   * Uses only fractal swing lows that are already confirmed by [swingLowIndices]
   * (callers pass pivots with at least two closed candles to the right).
   */
  fun detectRsiBullishDivergence(
    candles: List<OhlcvCandle>,
    swingLowIndices: List<Int>,
    engine: QuantIndicatorEngine = QuantIndicatorEngine(),
  ): Boolean {
    if (candles.size < 3) return false
    val confirmed = swingLowIndices
      .filter { it in 0..candles.lastIndex && it + 2 <= candles.lastIndex }
      .distinct()
      .sorted()
    if (confirmed.size < 2) return false
    val rsi = engine.calculateRsiSeries(candles.map { it.close }, 14)
    val idx1 = confirmed[confirmed.size - 2]
    val idx2 = confirmed.last()
    return isBullishRsiDivergence(
      priceLows = listOf(candles[idx1].low, candles[idx2].low),
      rsiValues = listOf(rsi.getOrNull(idx1) ?: return false, rsi.getOrNull(idx2) ?: return false),
    )
  }

  /** 5-bar fractal swing lows, requiring two closed candles on the right (no look-ahead). */
  fun fractalSwingLowIndices(candles: List<OhlcvCandle>): List<Int> {
    if (candles.size < 5) return emptyList()
    val out = mutableListOf<Int>()
    for (i in 2 until candles.lastIndex - 1) {
      val c = candles[i]
      val isLow = c.low <= candles[i - 2].low &&
        c.low <= candles[i - 1].low &&
        c.low <= candles[i + 1].low &&
        c.low <= candles[i + 2].low &&
        (c.low < candles[i - 1].low || c.low < candles[i + 1].low)
      if (isLow) out += i
    }
    return out
  }

  /** Hard bearish regimes that require the reinforced reversal gates. */
  fun isBearishHardRegime(marketRegime: String?, structuralClassification: String?): Boolean {
    val regime = marketRegime?.trim()?.uppercase()
    val structural = structuralClassification?.trim()?.uppercase()
    return regime == "STRONG_DOWNTREND" || structural == "VALID_BREAKOUT_BEAR"
  }

  fun latestLowerHigh(swingHighPrices: List<Double>): Double? {
    for (i in swingHighPrices.lastIndex downTo 1) {
      val prev = swingHighPrices[i - 1]
      val cur = swingHighPrices[i]
      if (prev.isFinite() && cur.isFinite() && cur < prev) return cur
    }
    return null
  }

  fun isBodyCloseAbove(level: Double?, candle: OhlcvCandle): Boolean =
    level != null && level.isFinite() && level > 0.0 &&
      candle.close.isFinite() && candle.close > level

  fun computeRiskReward(entryPrice: Double, stopLossPrice: Double, takeProfitPrice: Double): Double {
    if (!entryPrice.isFinite() || !stopLossPrice.isFinite() || !takeProfitPrice.isFinite()) return 0.0
    val risk = entryPrice - stopLossPrice
    val reward = takeProfitPrice - entryPrice
    if (risk <= 0.0 || reward <= 0.0) return 0.0
    return (reward / risk).takeIf { it.isFinite() } ?: 0.0
  }

  fun computeNetProfitPct(entryPrice: Double, targetPrice: Double, costPct: Double): Double {
    if (!entryPrice.isFinite() || entryPrice <= 0.0 || !targetPrice.isFinite()) return 0.0
    val gross = (targetPrice - entryPrice) / entryPrice * 100.0
    return (gross - costPct.coerceAtLeast(0.0)).takeIf { it.isFinite() } ?: 0.0
  }

  fun evaluateSpotReversalConfirmation(
    candles: List<OhlcvCandle>,
    mssBodyClose: Boolean,
    volumeSpike: Double,
    nearSupportOrSweep: Boolean,
    swingLowIndices: List<Int>,
    fvgValid: Boolean,
    entryPrice: Double,
    resistancePrice: Double,
    atr14: Double,
    costPct: Double,
    ema50: Double,
    ema200: Double,
  ): SpotReversalConfirmation {
    val last = candles.lastOrNull()
    val k2 = last != null && isCapitulationAbsorption(last, volumeSpike, nearSupportOrSweep)
    val k3 = detectRsiBullishDivergence(candles, swingLowIndices)
    val lowestWick = candles.takeLast(12).minOfOrNull { it.low } ?: entryPrice
    val riskLevel = (lowestWick - MIN_ATR_MULTIPLIER * atr14.coerceAtLeast(0.0))
      .coerceAtLeast(entryPrice * 0.5)
    val rr = computeRiskReward(entryPrice, riskLevel, resistancePrice)
    val net = computeNetProfitPct(entryPrice, resistancePrice, costPct)
    val k4 = fvgValid && rr >= MIN_SPOT_RR && net >= MIN_NET_ENTRY_PCT
    val close = last?.close ?: entryPrice
    return SpotReversalConfirmation(
      k1MssBodyClose = mssBodyClose,
      k2Capitulation = k2,
      k3RsiBullishDivergence = k3,
      k4RetestOrFvgWithRr = k4,
      isCounterTrend = (ema50 > 0.0 && close < ema50) || (ema200 > 0.0 && close < ema200),
      netProfitPct = net,
      riskRewardRatio = rr,
    )
  }

  fun evaluateBearishSpotGate(
    isBearishRegime: Boolean,
    allowBearishSpotReversalEntry: Boolean,
    isSpotContext: Boolean,
    confirmation: SpotReversalConfirmation,
  ): BearishSpotGateResult {
    if (!isBearishRegime || !isSpotContext) {
      return BearishSpotGateResult(BearishSpotDecision.ACCEPT_REVERSAL, "BEARISH_GATE_NOT_APPLICABLE", confirmation)
    }
    if (!allowBearishSpotReversalEntry) {
      return BearishSpotGateResult(BearishSpotDecision.WAIT_AND_SEE, "BEARISH_REGIME_SPOT_WAIT_AND_SEE", confirmation)
    }
    return if (confirmation.isAccepted) {
      BearishSpotGateResult(BearishSpotDecision.ACCEPT_REVERSAL, "BEARISH_SPOT_REVERSAL_CONFIRMED", confirmation)
    } else {
      BearishSpotGateResult(BearishSpotDecision.INSUFFICIENT_CONFIRMATION, "BEARISH_REVERSAL_INSUFFICIENT_CONFIRMATION", confirmation)
    }
  }

  fun isDecouplingBypassAllowed(
    autoAltcoinMode: Boolean,
    pairAllowedByOrchestrator: Boolean,
    confirmation: SpotReversalConfirmation,
  ): Boolean = autoAltcoinMode && pairAllowedByOrchestrator &&
    confirmation.k1MssBodyClose && confirmation.score >= 3

  fun dynamicSafetyOrderDistancePct(
    configuredDropPct: Double,
    atrPct: Double,
    atrMultiplier: Double = MIN_ATR_MULTIPLIER,
  ): Double {
    val multiplier = atrMultiplier.coerceIn(MIN_ATR_MULTIPLIER, MAX_ATR_MULTIPLIER)
    val configured = configuredDropPct.takeIf { it.isFinite() && it > 0.0 } ?: 0.5
    val atrDistance = (atrPct.takeIf { it.isFinite() && it > 0.0 } ?: 0.0) * multiplier
    return max(configured, atrDistance)
  }

}
