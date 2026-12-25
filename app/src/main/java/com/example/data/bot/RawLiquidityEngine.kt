package com.example.data.bot

import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.Exchange
import com.example.model.OhlcvCandle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

enum class LiquidityTriggerType(
  val code: String,
  val labelId: String,
) {
  STANDBY("STANDBY", "STANDBY (BELUM ADA JEJAK LIKUIDITAS)"),
  STOP_HUNT_SWEEP_RECLAIM("STOP_HUNT_SWEEP_RECLAIM", "Stop-Hunt Sweep & Reclaim"),
  WYCKOFF_VOLUME_ABSORPTION("WYCKOFF_VOLUME_ABSORPTION", "Wyckoff Volume Absorption"),
  BULL_TRAP_BLOCKED("BULL_TRAP_BLOCKED", "JEBAKAN BULL TRAP (DIBLOKIR)"),
  ANTI_TOP_FOMO_BLOCKED("ANTI_TOP_FOMO_BLOCKED", "ANTI-TOP FOMO GUARD (DIBLOKIR)"),
}

data class RawLiquidityEvaluation(
  val pair: String,
  val exchange: Exchange,
  val evaluatedCandleTimestampSec: Long = 0L,
  val evaluatedClosePrice: Double = 0.0,
  val atr14Closed: Double = 0.0,
  val sma20Volume: Double = 0.0,
  val volumeRatio: Double = 1.0,
  val priorSwingLow: Double = 0.0,
  val priorSwingHigh: Double = 0.0,
  val extensionAboveSwingLowAtr: Double = 0.0,
  val triggerType: LiquidityTriggerType = LiquidityTriggerType.STANDBY,
  val isLongEntryAuthorized: Boolean = false,
  val isBlockedByAntiTopGuard: Boolean = false,
  val isBullTrapDetected: Boolean = false,
  val isLimitFvgRecommended: Boolean = false,
  val recommendedEntryPrice: Double = 0.0,
  val fvgTtlCandles: Int = MarketStructureAnalyzer.DEFAULT_FVG_TTL_CANDLES,
  val invalidationLevelPrice: Double = 0.0,
  val nearestStructuralTargetPrice: Double = 0.0,
  val confidencePct: Int = 50,
  val statusLabelId: String = "STANDBY (BELUM ADA JEJAK LIKUIDITAS)",
  val detailReasonId: String = "Menunggu Stop-Hunt Sweep & Reclaim atau Wyckoff Volume Absorption pada candle tertutup.",
  val isTargetFallback: Boolean = false,
  val isInvalidationFallback: Boolean = false,
) {
  /** Quality filter only: it must never replace a strategy trigger. */
  val isQualityFilterOk: Boolean
    get() = !isBullTrapDetected && !isBlockedByAntiTopGuard
}

/**
 * Raw Market Microstructure, Liquidity Sweep & Anti-Manipulation Engine.
 *
 * STRICT INVARIANTS:
 * - Zero dependency on lagging EMA/RSI/Bollinger Bands for trade-triggering or trade-blocking.
 * - Evaluates STRICTLY on closed candles (`index - 2`), NEVER on the active forming candle (`candles.last()`).
 * - Implements Pre-Entry Anti-Top / Anti-FOMO Guard (> +1.5x ATR extension or Bull Trap upper wick >= 1.5x Body).
 * - Implements Trigger 1 (Stop-Hunt Sweep & Reclaim) and Trigger 2 (Wyckoff Volume Absorption)
 *   on closed candles.
 */
class RawLiquidityEngine(
  private val indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
  private val structureAnalyzer: MarketStructureAnalyzer = MarketStructureAnalyzer(indicatorEngine),
) {

  fun evaluateClosedCandleMicrostructure(
    exchange: Exchange,
    pair: String,
    candles: List<OhlcvCandle>,
    includesLiveFormingCandle: Boolean = true,
    timeframeDurationSec: Long = 0L,
    nowSec: Long = 0L,
  ): RawLiquidityEvaluation {
    val closed = structureAnalyzer.closedSlice(
      candles = candles,
      includesLiveFormingCandle = includesLiveFormingCandle,
      timeframeDurationSec = if (nowSec > 0L) timeframeDurationSec else 0L,
      nowSec = if (nowSec > 0L) nowSec else System.currentTimeMillis() / 1000L,
    )
    if (closed.size < MIN_CLOSED_CANDLES) {
      return RawLiquidityEvaluation(
        pair = pair,
        exchange = exchange,
        statusLabelId = LiquidityTriggerType.STANDBY.labelId,
        detailReasonId = "Data candle tertutup (${closed.size}/$MIN_CLOSED_CANDLES) belum cukup.",
        isTargetFallback = true,
        isInvalidationFallback = true,
      )
    }

    val evalCandle = closed.last()
    val prevCandle = closed[closed.lastIndex - 1]
    val evalClose = evalCandle.close.takeIf { it.isFinite() && it > 0.0 } ?: return RawLiquidityEvaluation(
      pair = pair,
      exchange = exchange,
    )

    val atrRaw = indicatorEngine.calculateAtr14(closed, 14)
    val atr14 = atrRaw.takeIf { it.isFinite() && it > 0.0 } ?: maxOf(evalClose * 0.004, 1e-9)

    // Causal lookback window strictly prior to evalCandle
    val priorCandles = closed.dropLast(1)
    val swingLookback = priorCandles.takeLast(SWING_LOOKBACK_CANDLES)
    val rawSwingLow = swingLookback.minOfOrNull { it.low }?.takeIf { it.isFinite() && it > 0.0 }
    val priorSwingLow = rawSwingLow ?: evalCandle.low
    val isInvalidationFallback = rawSwingLow == null
    val priorSwingHigh = swingLookback.maxOfOrNull { it.high }?.takeIf { it.isFinite() && it > 0.0 } ?: evalCandle.high

    val prior20Vols = priorCandles.takeLast(20).map { it.volume.coerceAtLeast(0.0) }
    val sma20Vol = prior20Vols.average().takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val volumeRatio = if (sma20Vol > 0.0) (evalCandle.volume / sma20Vol).coerceIn(0.0, 25.0) else 1.0

    val bodySize = abs(evalCandle.close - evalCandle.open)
    val safeBodyForRatio = maxOf(bodySize, atr14 * 0.05, 1e-12)
    val lowerWick = (min(evalCandle.open, evalCandle.close) - evalCandle.low).coerceAtLeast(0.0)
    val upperWick = (evalCandle.high - maxOf(evalCandle.open, evalCandle.close)).coerceAtLeast(0.0)

    // Nearest structural target above and below from causal prior structure
    val rawResistanceAbove = FullMarketScreener.findNearestStructuralResistanceAbove(
      closedCandles = closed,
      referencePrice = evalClose,
    ).takeIf { it > evalClose }
    val isResistanceFallback = rawResistanceAbove == null
    val nearestResistanceAbove = rawResistanceAbove ?: (evalClose + 2.2 * atr14)

    val rawSupportBelow = priorCandles.takeLast(24).minOfOrNull { it.low }
      ?.takeIf { it.isFinite() && it > 0.0 && it < evalClose }
    val isSupportFallback = rawSupportBelow == null
    val nearestSupportBelow = rawSupportBelow ?: (evalClose - 2.0 * atr14).coerceAtLeast(evalClose * 0.90)

    // Check Bullish FVG zone on causal closed candles (index <= closed.lastIndex)
    val smcStructure = structureAnalyzer.analyze(
      candles = closed,
      includesLiveFormingCandle = false,
    )
    val activeBullishFvg = smcStructure.activeFvg?.takeIf { it.isValid && it.lowEdge > 0.0 }

    // 1. Pre-Entry Anti-Top / Anti-FOMO Guard
    // anchorLow uses the lower of priorSwingLow and active Bullish FVG lowEdge so Anti-Top extension
    // stays conservative when price expands sharply off an unmitigated demand gap.
    val anchorLow = activeBullishFvg?.lowEdge?.let { minOf(priorSwingLow, it) } ?: priorSwingLow
    val extensionAtr = if (atr14 > 0.0 && evalClose > anchorLow) {
      (evalClose - anchorLow) / atr14
    } else {
      0.0
    }
    val isExtendedTop = extensionAtr > MAX_EXTENSION_FROM_SWING_LOW_ATR

    val isBullTrapWick = evalCandle.high > priorSwingHigh &&
      upperWick >= BULL_TRAP_WICK_BODY_RATIO * safeBodyForRatio &&
      evalCandle.close <= priorSwingHigh

    // 3. Trigger 1: Stop-Hunt Sweep & Reclaim (Closed candle low < Prior Swing Low(N=5), Close > Swing Low, Vol >= 1.8x SMA20)
    val isStopHuntSweepReclaim = evalCandle.low < priorSwingLow &&
      evalClose > priorSwingLow &&
      evalCandle.close >= evalCandle.open &&
      sma20Vol > 0.0 &&
      volumeRatio >= STOP_HUNT_MIN_VOL_RATIO

    // 4. Trigger 2: Wyckoff Volume Absorption (Vol >= 2.2x SMA20, Body <= 0.45 * ATR, Lower Wick >= 2.0 * Body)
    val isWyckoffAbsorption = sma20Vol > 0.0 &&
      volumeRatio >= WYCKOFF_MIN_VOL_RATIO &&
      bodySize <= WYCKOFF_MAX_BODY_ATR * atr14 &&
      lowerWick >= WYCKOFF_MIN_LOWER_WICK_BODY_RATIO * safeBodyForRatio

    // Determine final blocked or active long states
    if (isBullTrapWick) {
      return RawLiquidityEvaluation(
        pair = pair,
        exchange = exchange,
        evaluatedCandleTimestampSec = evalCandle.timestampSec,
        evaluatedClosePrice = evalClose,
        atr14Closed = atr14,
        sma20Volume = sma20Vol,
        volumeRatio = volumeRatio,
        priorSwingLow = priorSwingLow,
        priorSwingHigh = priorSwingHigh,
        extensionAboveSwingLowAtr = extensionAtr,
        triggerType = LiquidityTriggerType.BULL_TRAP_BLOCKED,
        isLongEntryAuthorized = false,
        isBlockedByAntiTopGuard = true,
        isBullTrapDetected = true,
        recommendedEntryPrice = activeBullishFvg?.limitEntryPrice ?: priorSwingLow,
        invalidationLevelPrice = evalCandle.low,
        nearestStructuralTargetPrice = nearestResistanceAbove,
        confidencePct = 22,
        statusLabelId = LiquidityTriggerType.BULL_TRAP_BLOCKED.labelId,
        detailReasonId = "Wick atas ≥ 1.5x Body menembus Swing High tanpa close kuat — potensi jebakan likuiditas beli di pucuk.",
        isTargetFallback = isResistanceFallback,
        isInvalidationFallback = isInvalidationFallback,
      )
    }

    if (isStopHuntSweepReclaim && !isExtendedTop) {
      val fvgLimitPrice = activeBullishFvg?.limitEntryPrice
        ?.takeIf { it in (evalCandle.low * 0.99)..evalClose }
        ?: ((priorSwingLow + evalClose) / 2.0)
      val invalidation = (evalCandle.low - 0.2 * atr14).coerceAtLeast(evalCandle.low * 0.95)
      val confidence = (74 + ((volumeRatio - STOP_HUNT_MIN_VOL_RATIO) * 8.0).toInt()).coerceIn(72, 95)
      return RawLiquidityEvaluation(
        pair = pair,
        exchange = exchange,
        evaluatedCandleTimestampSec = evalCandle.timestampSec,
        evaluatedClosePrice = evalClose,
        atr14Closed = atr14,
        sma20Volume = sma20Vol,
        volumeRatio = volumeRatio,
        priorSwingLow = priorSwingLow,
        priorSwingHigh = priorSwingHigh,
        extensionAboveSwingLowAtr = extensionAtr,
        triggerType = LiquidityTriggerType.STOP_HUNT_SWEEP_RECLAIM,
        isLongEntryAuthorized = true,
        isBlockedByAntiTopGuard = false,
        isBullTrapDetected = false,
        isLimitFvgRecommended = true,
        recommendedEntryPrice = fvgLimitPrice,
        fvgTtlCandles = MarketStructureAnalyzer.DEFAULT_FVG_TTL_CANDLES,
        invalidationLevelPrice = invalidation,
        nearestStructuralTargetPrice = nearestResistanceAbove,
        confidencePct = confidence,
        statusLabelId = "SIAP ENTRY · STOP-HUNT RECLAIM",
        detailReasonId = "Wick menyapu Swing Low lalu close kembali di atas Swing Low + Vol ${"%.1f".format(Locale.US, volumeRatio)}x SMA20 → Maker Limit Buy @ FVG/Reclaim.",
        isTargetFallback = isResistanceFallback,
        isInvalidationFallback = false,
      )
    }

    if (isWyckoffAbsorption && !isExtendedTop) {
      val entryPrice = evalClose
      val invalidation = (evalCandle.low - 0.2 * atr14).coerceAtLeast(evalCandle.low * 0.95)
      val confidence = (70 + ((volumeRatio - WYCKOFF_MIN_VOL_RATIO) * 7.0).toInt()).coerceIn(70, 92)
      return RawLiquidityEvaluation(
        pair = pair,
        exchange = exchange,
        evaluatedCandleTimestampSec = evalCandle.timestampSec,
        evaluatedClosePrice = evalClose,
        atr14Closed = atr14,
        sma20Volume = sma20Vol,
        volumeRatio = volumeRatio,
        priorSwingLow = priorSwingLow,
        priorSwingHigh = priorSwingHigh,
        extensionAboveSwingLowAtr = extensionAtr,
        triggerType = LiquidityTriggerType.WYCKOFF_VOLUME_ABSORPTION,
        isLongEntryAuthorized = true,
        isBlockedByAntiTopGuard = false,
        isBullTrapDetected = false,
        isLimitFvgRecommended = activeBullishFvg != null,
        recommendedEntryPrice = activeBullishFvg?.limitEntryPrice ?: entryPrice,
        fvgTtlCandles = MarketStructureAnalyzer.DEFAULT_FVG_TTL_CANDLES,
        invalidationLevelPrice = invalidation,
        nearestStructuralTargetPrice = nearestResistanceAbove,
        confidencePct = confidence,
        statusLabelId = "SIAP ENTRY · WYCKOFF ABSORPTION",
        detailReasonId = "Serapan Volume ${"%.1f".format(Locale.US, volumeRatio)}x + body kecil (≤ 0.45 ATR) & ekor bawah ≥ 2x body.",
        isTargetFallback = isResistanceFallback,
        isInvalidationFallback = false,
      )
    }

    if (isExtendedTop) {
      return RawLiquidityEvaluation(
        pair = pair,
        exchange = exchange,
        evaluatedCandleTimestampSec = evalCandle.timestampSec,
        evaluatedClosePrice = evalClose,
        atr14Closed = atr14,
        sma20Volume = sma20Vol,
        volumeRatio = volumeRatio,
        priorSwingLow = priorSwingLow,
        priorSwingHigh = priorSwingHigh,
        extensionAboveSwingLowAtr = extensionAtr,
        triggerType = LiquidityTriggerType.ANTI_TOP_FOMO_BLOCKED,
        isLongEntryAuthorized = false,
        isBlockedByAntiTopGuard = true,
        isBullTrapDetected = false,
        recommendedEntryPrice = activeBullishFvg?.limitEntryPrice ?: priorSwingLow,
        invalidationLevelPrice = priorSwingLow - 0.25 * atr14,
        nearestStructuralTargetPrice = nearestResistanceAbove,
        confidencePct = 34,
        statusLabelId = "ANTI-FOMO GUARD (TERLALU TINGGI)",
        detailReasonId = "Harga +${"%.2f".format(Locale.US, extensionAtr)}x ATR di atas Swing Low (> 1.5x ATR) — blokir kejar pucuk, tunggu pullback.",
        isTargetFallback = isResistanceFallback,
        isInvalidationFallback = isInvalidationFallback,
      )
    }

    return RawLiquidityEvaluation(
      pair = pair,
      exchange = exchange,
      evaluatedCandleTimestampSec = evalCandle.timestampSec,
      evaluatedClosePrice = evalClose,
      atr14Closed = atr14,
      sma20Volume = sma20Vol,
      volumeRatio = volumeRatio,
      priorSwingLow = priorSwingLow,
      priorSwingHigh = priorSwingHigh,
      extensionAboveSwingLowAtr = extensionAtr,
      triggerType = LiquidityTriggerType.STANDBY,
      isLongEntryAuthorized = false,
      isBlockedByAntiTopGuard = false,
      isBullTrapDetected = false,
      recommendedEntryPrice = activeBullishFvg?.limitEntryPrice ?: priorSwingLow,
      invalidationLevelPrice = priorSwingLow - 0.2 * atr14,
      nearestStructuralTargetPrice = nearestResistanceAbove,
      confidencePct = 50,
      statusLabelId = LiquidityTriggerType.STANDBY.labelId,
      detailReasonId = "Belum ada Stop-Hunt Sweep (Vol ≥ 1.8x) atau Wyckoff Absorption (Vol ≥ 2.2x) pada candle tertutup.",
      isTargetFallback = isResistanceFallback,
      isInvalidationFallback = isInvalidationFallback,
    )
  }

  companion object {
    const val MIN_CLOSED_CANDLES = 22
    const val SWING_LOOKBACK_CANDLES = 5
    const val MAX_EXTENSION_FROM_SWING_LOW_ATR = 1.5
    const val BULL_TRAP_WICK_BODY_RATIO = 1.5
    const val STOP_HUNT_MIN_VOL_RATIO = 1.8
    const val WYCKOFF_MIN_VOL_RATIO = 2.2
    const val WYCKOFF_MAX_BODY_ATR = 0.45
    const val WYCKOFF_MIN_LOWER_WICK_BODY_RATIO = 2.0
  }
}
