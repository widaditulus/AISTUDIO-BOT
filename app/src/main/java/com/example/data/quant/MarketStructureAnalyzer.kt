package com.example.data.quant

import com.example.model.OhlcvCandle
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class SwingType {
  HIGH,
  LOW,
}

data class FractalSwing(
  val index: Int,
  val timestampSec: Long,
  val price: Double,
  val type: SwingType,
  val isFractalConfirmed: Boolean = true,
)

enum class MssType(val labelId: String) {
  BULLISH_MSS("BULLISH MSS"),
  FAKEOUT_LIQUIDITY_SWEEP("FAKEOUT SWEEP"),
  CAPITULATION_SWEEP("CAPITULATION SWEEP"),
  NONE("NETRAL"),
}

data class FairValueGapZone(
  val lowEdge: Double,
  val highEdge: Double,
  val limitEntryPrice: Double,
  val impulseCandleTimestampSec: Long,
  val candlesElapsed: Int,
  val candlesRemainingTtl: Int,
  val isValid: Boolean,
) {
  val midpointPrice: Double
    get() = (lowEdge + highEdge) / 2.0
}

enum class FvgOrderLifecycleStatus {
  PENDING,
  FILLED,
  EXPIRED,
  INVALIDATED,
}

data class PendingFvgLimitOrder(
  val id: String,
  val exchangeId: String,
  val pair: String,
  val strategyId: String,
  val limitEntryPrice: Double,
  val fvgLowEdge: Double,
  val fvgHighEdge: Double,
  val createdClosedCandleTs: Long,
  val maxTtlCandles: Int = 6,
  val remainingCandles: Int = 6,
  val potentialScore: Int = 0,
  val mssHeadline: String = "",
)

data class FvgOrderEvaluationResult(
  val status: FvgOrderLifecycleStatus,
  val remainingCandles: Int,
  val fillPrice: Double? = null,
  val reasonId: String = "",
)

data class Bullish5mLiquiditySweepResult(
  val isTriggered: Boolean = false,
  val swingLowPrice: Double = 0.0,
  val sweepWickLow: Double = 0.0,
  val closedCandleClose: Double = 0.0,
  val atr14Closed: Double = 0.0,
  val tightStopLossPrice: Double = 0.0,
  val reasonId: String = "",
)

data class MarketStructureAnalysis(
  val evaluatedCandleTimestampSec: Long = 0L,
  val evaluatedClosePrice: Double = 0.0,
  val atr14Closed: Double = 0.0,
  val rsi14Closed: Double = 50.0,
  val volumeSpikeRatioClosed: Double = 1.0,
  val lastSwingHigh: FractalSwing? = null,
  val lastSwingLow: FractalSwing? = null,
  val mssType: MssType = MssType.NONE,
  val activeFvg: FairValueGapZone? = null,
  val isBreakoutReady: Boolean = false,
  val isFakeoutBlocked: Boolean = false,
  val isCapitulationSweepSetup: Boolean = false,
  val isPathABullishMssQualified: Boolean = false,
  val sweepStopLossPrice: Double? = null,
  val distanceToSwingHighPct: Double = 0.0,
  val summaryTag: String = "STRUKTUR NETRAL",
  val detailId: String = "Menunggu struktur SMC pada candle tertutup.",
) {
  val hasActionableSmcSetup: Boolean
    get() = !isFakeoutBlocked && (
      mssType == MssType.BULLISH_MSS ||
        mssType == MssType.CAPITULATION_SWEEP ||
        (activeFvg?.isValid == true)
      )
}

data class BearishStructureAnalysis(
  val evaluatedCandleTimestampSec: Long = 0L,
  val evaluatedClosePrice: Double = 0.0,
  val atr14Closed: Double = 0.0,
  val volumeSpikeRatioClosed: Double = 1.0,
  val lastConfirmedSwingLow: FractalSwing? = null,
  val isFullBodyBearishMss: Boolean = false,
  val isVolumeConfirmedBearishMss: Boolean = false,
  val activeBearishFvg: FairValueGapZone? = null,
  val nearestBearishResistance: Double = 0.0,
  val summaryTag: String = "STRUKTUR NETRAL",
  val detailId: String = "Menunggu Bearish MSS pada candle tertutup.",
)

/**
 * Smart Money Concept (SMC) Structure & Fair Value Gap Engine.
 *
 * STRICT CLOSED-CANDLE INVARIANT:
 * All swing points, MSS breakouts, Liquidity Sweeps, and Fair Value Gaps are computed
 * exclusively on closed candles (`candles.dropLast(1)`, i.e. latest evaluated bar = `index - 2`),
 * NEVER on the currently forming live candle (`index - 1`).
 */
class MarketStructureAnalyzer(
  private val indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
) {

  fun closedSlice(
    candles: List<OhlcvCandle>,
    includesLiveFormingCandle: Boolean = true,
    timeframeDurationSec: Long = 0L,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): List<OhlcvCandle> {
    val sanitized = candles
      .filter {
        it.timestampSec > 0L &&
          it.open.isFinite() && it.open > 0.0 &&
          it.high.isFinite() && it.high > 0.0 &&
          it.low.isFinite() && it.low > 0.0 &&
          it.close.isFinite() && it.close > 0.0 &&
          it.high >= it.low &&
          it.volume.isFinite() && it.volume >= 0.0
      }
      .sortedBy { it.timestampSec }
    if (!includesLiveFormingCandle) return sanitized
    if (timeframeDurationSec > 0L && sanitized.isNotEmpty()) {
      val lastTs = sanitized.last().timestampSec
      if (lastTs > 0L && (lastTs + timeframeDurationSec) <= nowSec) {
        return sanitized
      }
    }
    return if (sanitized.size >= 2) sanitized.dropLast(1) else emptyList()
  }

  /**
   * Detects 5-bar fractal swing highs and swing lows (`N = 5` closed candles: 2 left, pivot, 2 right)
   * strictly up to `maxCenterIndex` (`<= evalIdx - 3`) so zero look-ahead bias is ever introduced.
   */
  fun detectFractalSwings(
    closedCandles: List<OhlcvCandle>,
    maxCenterIndex: Int = closedCandles.lastIndex - 3,
  ): Pair<List<FractalSwing>, List<FractalSwing>> {
    if (closedCandles.size < 7) return emptyList<FractalSwing>() to emptyList()
    val upperBound = min(closedCandles.lastIndex - 2, maxCenterIndex)
    if (upperBound < 2) return emptyList<FractalSwing>() to emptyList()

    val highs = mutableListOf<FractalSwing>()
    val lows = mutableListOf<FractalSwing>()

    for (i in 2..upperBound) {
      val c = closedCandles[i]
      val l2 = closedCandles[i - 2]
      val l1 = closedCandles[i - 1]
      val r1 = closedCandles[i + 1]
      val r2 = closedCandles[i + 2]

      val isSwingHigh = c.high >= l2.high && c.high >= l1.high &&
        c.high >= r1.high && c.high >= r2.high &&
        (c.high > l1.high || c.high > r1.high || c.high > l2.high || c.high > r2.high)

      if (isSwingHigh) {
        highs.add(
          FractalSwing(
            index = i,
            timestampSec = c.timestampSec,
            price = c.high,
            type = SwingType.HIGH,
            isFractalConfirmed = true,
          ),
        )
      }

      val isSwingLow = c.low <= l2.low && c.low <= l1.low &&
        c.low <= r1.low && c.low <= r2.low &&
        (c.low < l1.low || c.low < r1.low || c.low < l2.low || c.low < r2.low)

      if (isSwingLow) {
        lows.add(
          FractalSwing(
            index = i,
            timestampSec = c.timestampSec,
            price = c.low,
            type = SwingType.LOW,
            isFractalConfirmed = true,
          ),
        )
      }
    }
    return highs to lows
  }

  fun analyze(
    candles: List<OhlcvCandle>,
    includesLiveFormingCandle: Boolean = true,
    fvgTtlCandles: Int = DEFAULT_FVG_TTL_CANDLES,
    timeframeDurationSec: Long = 0L,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): MarketStructureAnalysis {
    val closed = closedSlice(
      candles = candles,
      includesLiveFormingCandle = includesLiveFormingCandle,
      timeframeDurationSec = timeframeDurationSec,
      nowSec = nowSec,
    )
    if (closed.size < 10) {
      val fallbackCandle = closed.lastOrNull()
      return MarketStructureAnalysis(
        evaluatedCandleTimestampSec = fallbackCandle?.timestampSec ?: 0L,
        evaluatedClosePrice = fallbackCandle?.close ?: 0.0,
        detailId = "Menunggu minimal 10 candle tertutup untuk analisa SMC (MSS & FVG).",
      )
    }

    val evalIdx = closed.lastIndex
    val eval = closed[evalIdx]
    val (fractalHighs, fractalLows) = detectFractalSwings(
      closedCandles = closed,
      maxCenterIndex = evalIdx - 3,
    )

    val fallbackWindow = closed.dropLast(1).takeLast(16)
    val lastSwingHigh = fractalHighs.lastOrNull() ?: fallbackWindow.maxByOrNull { it.high }?.let { bar ->
      FractalSwing(
        index = closed.indexOf(bar),
        timestampSec = bar.timestampSec,
        price = bar.high,
        type = SwingType.HIGH,
        isFractalConfirmed = false,
      )
    }
    val lastSwingLow = fractalLows.lastOrNull() ?: fallbackWindow.minByOrNull { it.low }?.let { bar ->
      FractalSwing(
        index = closed.indexOf(bar),
        timestampSec = bar.timestampSec,
        price = bar.low,
        type = SwingType.LOW,
        isFractalConfirmed = false,
      )
    }

    val atr14 = indicatorEngine.calculateAtr14(closed, 14).coerceAtLeast(1e-12)
    val rsi14 = indicatorEngine.calculateRsi14(closed.map { it.close }, 14)
    val prior20Vols = closed.dropLast(1).takeLast(20).map { it.volume }
    val sma20Vol = prior20Vols.average().takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val volumeSpikeClosed = if (sma20Vol > 0.0) {
      (eval.volume / sma20Vol).coerceIn(0.05, 15.0)
    } else {
      1.0
    }

    val range = (eval.high - eval.low).coerceAtLeast(1e-12)
    val bodySize = abs(eval.close - eval.open)
    val lowerWick = (min(eval.open, eval.close) - eval.low).coerceAtLeast(0.0)
    val upperWick = (eval.high - max(eval.open, eval.close)).coerceAtLeast(0.0)

    val swingHighPrice = lastSwingHigh?.price ?: 0.0
    val swingLowPrice = lastSwingLow?.price ?: 0.0
    val majorSupport = min(
      swingLowPrice.takeIf { it > 0.0 } ?: Double.MAX_VALUE,
      closed.dropLast(1).takeLast(24).minOf { it.low },
    ).takeIf { it < Double.MAX_VALUE } ?: 0.0

    // 1. Fakeout / Liquidity Sweep Rejection: upper wick pierces swing high, body closes below/at swing high
    val isFakeoutSweep = swingHighPrice > 0.0 &&
      eval.high > swingHighPrice &&
      eval.close <= swingHighPrice &&
      upperWick > 0.0

    // 2. Full-Body Close Bullish MSS: green closed candle closes strictly above last swing high with displacement body
    val isFullBodyBullishMss = swingHighPrice > 0.0 &&
      eval.close > eval.open &&
      eval.close > swingHighPrice &&
      bodySize >= 0.65 * range &&
      bodySize >= 1.1 * atr14
    val isPathABullishMss = isFullBodyBullishMss && volumeSpikeClosed >= MIN_PATH_A_VOLUME_RATIO

    // Also inspect up to 3 prior closed bars if Bullish MSS happened recently and FVG retest is still live
    var recentBullishMssIdx: Int? = if (isFullBodyBullishMss) evalIdx else null
    if (recentBullishMssIdx == null && !isFakeoutSweep) {
      val searchStart = max(3, evalIdx - 4)
      for (k in evalIdx - 1 downTo searchStart) {
        val bar = closed[k]
        val barRange = (bar.high - bar.low).coerceAtLeast(1e-12)
        val barBody = abs(bar.close - bar.open)
        val refSwingH = fractalHighs.lastOrNull { it.index <= k - 3 }?.price ?: swingHighPrice
        if (refSwingH > 0.0 &&
          bar.close > bar.open &&
          bar.close > refSwingH &&
          barBody >= 0.65 * barRange &&
          barBody >= 1.1 * atr14
        ) {
          recentBullishMssIdx = k
          break
        }
      }
    }

    // 3. Bullish Capitulation Sweep (Strategy 4 setup): lower wick pierces major support / swing low in RSI <= 38 & closes back above
    val sweepReferenceLow = if (swingLowPrice > 0.0) swingLowPrice else majorSupport
    val isCapitulationSweep = !isFakeoutSweep &&
      sweepReferenceLow > 0.0 &&
      rsi14 <= 38.0 &&
      eval.low < sweepReferenceLow &&
      eval.close > sweepReferenceLow &&
      (eval.close <= eval.open || lowerWick >= 0.35 * range)

    // 4. Fair Value Gap (FVG) zone detection across closed impulse candles within TTL window
    val activeFvg = detectActiveBullishFvg(
      closedCandles = closed,
      anchorMssIdx = recentBullishMssIdx,
      fvgTtlCandles = fvgTtlCandles,
    )

    val mssType = when {
      isFakeoutSweep -> MssType.FAKEOUT_LIQUIDITY_SWEEP
      isFullBodyBullishMss -> MssType.BULLISH_MSS
      isCapitulationSweep -> MssType.CAPITULATION_SWEEP
      recentBullishMssIdx != null && activeFvg?.isValid == true -> MssType.BULLISH_MSS
      else -> MssType.NONE
    }

    val distToSwingHighPct = if (swingHighPrice > 0.0 && eval.close > 0.0) {
      ((swingHighPrice - eval.close) / eval.close) * 100.0
    } else {
      99.0
    }
    val nearBreakout = swingHighPrice > 0.0 && distToSwingHighPct in -2.0..1.25
    val isBreakoutReady = !isFakeoutSweep &&
      (mssType == MssType.BULLISH_MSS || (nearBreakout && eval.close > eval.open))

    val summaryTag = when {
      isFakeoutSweep -> "FAKEOUT SWEEP (TAHAN)"
      mssType == MssType.BULLISH_MSS && activeFvg?.isValid == true -> "BULLISH MSS + FVG"
      mssType == MssType.BULLISH_MSS -> "BULLISH MSS"
      mssType == MssType.CAPITULATION_SWEEP -> "CAPITULATION SWEEP"
      activeFvg?.isValid == true -> "FVG RETEST ZONE"
      nearBreakout -> "DEKAT BREAKOUT MSS"
      else -> "STRUKTUR NETRAL"
    }

    val detail = when {
      isFakeoutSweep ->
        "Liquidity Sweep / Fakeout di Swing High ${swingHighPrice}: ekor atas menembus namun close kembali di bawah resistance (entry ditahan)."
      mssType == MssType.BULLISH_MSS && activeFvg?.isValid == true ->
        "Full-Body Bullish MSS terkonfirmasi pada candle tertutup (body ≥ 65% range & ≥ 1.1x ATR) + FVG aktif (TTL ${activeFvg.candlesRemainingTtl} candle)."
      mssType == MssType.BULLISH_MSS ->
        "Full-Body Bullish MSS terkonfirmasi menembus Swing High pada candle tertutup."
      mssType == MssType.CAPITULATION_SWEEP ->
        "Bullish Capitulation Sweep: ekor bawah menyapu Swing Low ${sweepReferenceLow} di zona RSI ${"%.1f".format(rsi14)} & tutup kembali di atas support."
      activeFvg?.isValid == true ->
        "Area Fair Value Gap aktif (TTL ${activeFvg.candlesRemainingTtl}/$fvgTtlCandles candle) siap untuk Limit Buy retest."
      nearBreakout ->
        "Harga tertutup ${"%.2f".format(abs(distToSwingHighPct))}% di dekat Swing High fractal."
      else ->
        "Belum ada Bullish MSS / Capitulation Sweep baru pada candle tertutup."
    }

    val sweepTightSl = if (isCapitulationSweep) {
      (eval.low - 0.3 * atr14).coerceAtLeast(eval.low * 0.92)
    } else {
      null
    }

    return MarketStructureAnalysis(
      evaluatedCandleTimestampSec = eval.timestampSec,
      evaluatedClosePrice = eval.close,
      atr14Closed = atr14,
      rsi14Closed = rsi14,
      volumeSpikeRatioClosed = volumeSpikeClosed,
      lastSwingHigh = lastSwingHigh,
      lastSwingLow = lastSwingLow,
      mssType = mssType,
      activeFvg = activeFvg,
      isBreakoutReady = isBreakoutReady,
      isFakeoutBlocked = isFakeoutSweep,
      isCapitulationSweepSetup = mssType == MssType.CAPITULATION_SWEEP,
      isPathABullishMssQualified = isPathABullishMss || (recentBullishMssIdx != null && activeFvg?.isValid == true),
      sweepStopLossPrice = sweepTightSl,
      distanceToSwingHighPct = distToSwingHighPct,
      summaryTag = summaryTag,
      detailId = detail,
    )
  }

  /**
   * Path A Macro Compass: `1H EMA20 > EMA50` strictly on closed 1H candles.
   */
  fun is1hMacroEma20Above50(
    candles1h: List<OhlcvCandle>,
    includesLiveFormingCandle: Boolean = true,
  ): Boolean {
    val closed1h = closedSlice(candles1h, includesLiveFormingCandle = includesLiveFormingCandle)
    if (closed1h.size < 25) return false
    val closes = closed1h.map { it.close }
    val ema20 = indicatorEngine.calculateEmaSeries(closes, 20).lastOrNull() ?: return false
    val ema50 = indicatorEngine.calculateEmaSeries(closes, 50).lastOrNull() ?: return false
    return ema20 > ema50
  }

  /**
   * Path B Bullish Liquidity Sweep on 5m closed candles:
   * - Lower wick pierces `last_swing_low` by `>= 0.2 * ATR(14)`
   * - Closed candle closes back strictly ABOVE `last_swing_low` with a bullish body (`close > open`)
   * - Tight SL placed at `sweep_wick_low - 0.3 * ATR(14)`
   */
  fun detect5mBullishLiquiditySweep(
    candles5m: List<OhlcvCandle>,
    includesLiveFormingCandle: Boolean = true,
  ): Bullish5mLiquiditySweepResult {
    val closed = closedSlice(candles5m, includesLiveFormingCandle = includesLiveFormingCandle)
    if (closed.size < 12) {
      return Bullish5mLiquiditySweepResult(
        isTriggered = false,
        reasonId = "Data candle 5m tertutup belum cukup untuk deteksi Liquidity Sweep.",
      )
    }
    val evalIdx = closed.lastIndex
    val eval = closed[evalIdx]
    val (_, fractalLows) = detectFractalSwings(closed, maxCenterIndex = evalIdx - 3)
    val swingLow = fractalLows.lastOrNull()?.price
      ?: closed.dropLast(1).takeLast(18).minOfOrNull { it.low }
      ?: 0.0
    if (swingLow <= 0.0) {
      return Bullish5mLiquiditySweepResult(isTriggered = false, reasonId = "Swing Low 5m belum terbentuk.")
    }

    val atr14 = indicatorEngine.calculateAtr14(closed, 14).coerceAtLeast(1e-12)
    val pierceDepth = swingLow - eval.low
    val isBullishBody = eval.close > eval.open
    val piercedEnough = pierceDepth >= 0.2 * atr14
    val closedAboveSwingLow = eval.close > swingLow
    val tightSl = (eval.low - 0.3 * atr14).coerceAtLeast(eval.low * 0.90)

    val triggered = piercedEnough && closedAboveSwingLow && isBullishBody
    return Bullish5mLiquiditySweepResult(
      isTriggered = triggered,
      swingLowPrice = swingLow,
      sweepWickLow = eval.low,
      closedCandleClose = eval.close,
      atr14Closed = atr14,
      tightStopLossPrice = tightSl,
      reasonId = if (triggered) {
        "Bullish Liquidity Sweep 5m: wick tembus Swing Low >= 0.2x ATR & tutup hijau di atas support (SL 0.3x ATR)"
      } else {
        "Menunggu 5m Liquidity Sweep (wick < Swing Low - 0.2x ATR lalu close hijau > Swing Low)"
      },
    )
  }

  private fun detectActiveBullishFvg(
    closedCandles: List<OhlcvCandle>,
    anchorMssIdx: Int?,
    fvgTtlCandles: Int,
  ): FairValueGapZone? {
    if (closedCandles.size < 4) return null
    val evalIdx = closedCandles.lastIndex
    val minSearchIdx = max(2, evalIdx - fvgTtlCandles + 1)

    val candidateIndices = buildList {
      if (anchorMssIdx != null) {
        add(anchorMssIdx)
        if (anchorMssIdx - 1 >= 2) add(anchorMssIdx - 1)
      }
      for (idx in evalIdx downTo minSearchIdx) {
        if (idx !in this) add(idx)
      }
    }.filter { it in 2..evalIdx }

    for (k in candidateIndices) {
      val prev2 = closedCandles[k - 2]
      val mid = closedCandles[k - 1]
      val curr = closedCandles[k]
      val hasGap = curr.low > prev2.high && mid.close > mid.open
      if (!hasGap) continue

      val lowEdge = prev2.high
      val highEdge = curr.low
      val elapsed = evalIdx - k
      val remaining = (fvgTtlCandles - elapsed).coerceAtLeast(0)
      val invalidated = (k + 1..evalIdx).any { j ->
        closedCandles[j].close < lowEdge * 0.998
      }
      if (remaining > 0 && !invalidated) {
        return FairValueGapZone(
          lowEdge = lowEdge,
          highEdge = highEdge,
          limitEntryPrice = highEdge,
          impulseCandleTimestampSec = curr.timestampSec,
          candlesElapsed = elapsed,
          candlesRemainingTtl = remaining,
          isValid = true,
        )
      }
    }
    return null
  }

  fun createPendingFvgLimitOrder(
    exchangeId: String,
    pair: String,
    strategyId: String,
    structure: MarketStructureAnalysis,
    potentialScore: Int = 0,
    maxTtlCandles: Int = DEFAULT_FVG_TTL_CANDLES,
  ): PendingFvgLimitOrder? {
    val fvg = structure.activeFvg?.takeIf { it.isValid && it.limitEntryPrice > 0.0 } ?: return null
    if (structure.isFakeoutBlocked) return null
    return PendingFvgLimitOrder(
      id = "fvg-$exchangeId-$pair-${structure.evaluatedCandleTimestampSec}",
      exchangeId = exchangeId,
      pair = pair,
      strategyId = strategyId,
      limitEntryPrice = fvg.limitEntryPrice,
      fvgLowEdge = fvg.lowEdge,
      fvgHighEdge = fvg.highEdge,
      createdClosedCandleTs = structure.evaluatedCandleTimestampSec,
      maxTtlCandles = maxTtlCandles,
      remainingCandles = fvg.candlesRemainingTtl.coerceIn(1, maxTtlCandles),
      potentialScore = potentialScore,
      mssHeadline = structure.summaryTag,
    )
  }

  fun evaluatePendingFvgOrder(
    order: PendingFvgLimitOrder,
    candles: List<OhlcvCandle>,
    livePrice: Double,
    includesLiveFormingCandle: Boolean = true,
  ): FvgOrderEvaluationResult {
    val closed = closedSlice(candles, includesLiveFormingCandle = includesLiveFormingCandle)
    val candlesSinceCreated = closed.count { it.timestampSec > order.createdClosedCandleTs }
    val remaining = (order.maxTtlCandles - candlesSinceCreated).coerceAtLeast(0)

    if (candlesSinceCreated > order.maxTtlCandles) {
      return FvgOrderEvaluationResult(
        status = FvgOrderLifecycleStatus.EXPIRED,
        remainingCandles = 0,
        reasonId = "Limit Buy FVG kedaluwarsa setelah melewati ${order.maxTtlCandles} candle tertutup.",
      )
    }

    val latestClosed = closed.lastOrNull()
    if (latestClosed != null && latestClosed.close < order.fvgLowEdge * 0.995) {
      return FvgOrderEvaluationResult(
        status = FvgOrderLifecycleStatus.INVALIDATED,
        remainingCandles = remaining,
        reasonId = "Struktur FVG ditembus ke bawah batas bawah FVG (${order.fvgLowEdge}); order dibatalkan.",
      )
    }

    val safeLive = livePrice.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val liveTouchedFvg = safeLive > 0.0 &&
      safeLive <= order.limitEntryPrice &&
      safeLive >= order.fvgLowEdge * 0.995

    val closedTouchedFvg = latestClosed != null &&
      latestClosed.timestampSec > order.createdClosedCandleTs &&
      latestClosed.low <= order.limitEntryPrice &&
      latestClosed.close >= order.fvgLowEdge * 0.995

    if (liveTouchedFvg || closedTouchedFvg) {
      val fillPrice = if (liveTouchedFvg) min(safeLive, order.limitEntryPrice) else order.limitEntryPrice
      return FvgOrderEvaluationResult(
        status = FvgOrderLifecycleStatus.FILLED,
        remainingCandles = remaining,
        fillPrice = fillPrice,
        reasonId = "Limit Buy FVG tereksekusi pada retest zona Fair Value Gap ($fillPrice).",
      )
    }

    return FvgOrderEvaluationResult(
      status = FvgOrderLifecycleStatus.PENDING,
      remainingCandles = remaining,
      reasonId = "Menunggu pullback ke tepi atas FVG (${order.limitEntryPrice}), sisa TTL $remaining candle.",
    )
  }

  /**
   * Closed-candle Bearish MSS + Bearish Fair Value Gap (`High[i] < Low[i-2]`) detector
   * for bearish structure context on Spot entries.
   */
  fun analyzeBearishStructure(
    candles: List<OhlcvCandle>,
    includesLiveFormingCandle: Boolean = true,
    fvgTtlCandles: Int = DEFAULT_FVG_TTL_CANDLES,
  ): BearishStructureAnalysis {
    val closed = closedSlice(candles, includesLiveFormingCandle = includesLiveFormingCandle)
    if (closed.size < 10) {
      val fallback = closed.lastOrNull()
      return BearishStructureAnalysis(
        evaluatedCandleTimestampSec = fallback?.timestampSec ?: 0L,
        evaluatedClosePrice = fallback?.close ?: 0.0,
        detailId = "Data candle tertutup belum cukup (< 10 bar) untuk Bearish MSS.",
      )
    }

    val evalIdx = closed.lastIndex
    val eval = closed[evalIdx]
    val (fractalHighs, fractalLows) = detectFractalSwings(
      closedCandles = closed,
      maxCenterIndex = evalIdx - 3,
    )
    val lastSwingLow = fractalLows.lastOrNull() ?: closed.dropLast(1).takeLast(16).minByOrNull { it.low }?.let { bar ->
      FractalSwing(
        index = closed.indexOf(bar),
        timestampSec = bar.timestampSec,
        price = bar.low,
        type = SwingType.LOW,
        isFractalConfirmed = false,
      )
    }
    val swingLowPrice = lastSwingLow?.price ?: 0.0
    val atr14 = indicatorEngine.calculateAtr14(closed, 14).coerceAtLeast(1e-12)
    val prior20Vols = closed.dropLast(1).takeLast(20).map { it.volume }
    val sma20Vol = prior20Vols.average().takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val volumeSpikeClosed = if (sma20Vol > 0.0) (eval.volume / sma20Vol).coerceIn(0.05, 15.0) else 1.0

    val range = (eval.high - eval.low).coerceAtLeast(1e-12)
    val bodySize = abs(eval.close - eval.open)
    val isEvalFullBodyBearishMss = swingLowPrice > 0.0 &&
      eval.close < eval.open &&
      eval.close < swingLowPrice &&
      bodySize >= 0.65 * range &&
      bodySize >= 1.1 * atr14
    val isEvalVolConfirmedBearishMss = isEvalFullBodyBearishMss && volumeSpikeClosed >= MIN_BEARISH_MSS_VOLUME_RATIO

    var recentBearishMssIdx: Int? = if (isEvalFullBodyBearishMss) evalIdx else null
    var recentBearishMssVolConfirmed = isEvalVolConfirmedBearishMss
    if (recentBearishMssIdx == null) {
      val searchStart = max(3, evalIdx - 4)
      for (k in evalIdx - 1 downTo searchStart) {
        val bar = closed[k]
        val barRange = (bar.high - bar.low).coerceAtLeast(1e-12)
        val barBody = abs(bar.close - bar.open)
        val refSwingL = fractalLows.lastOrNull { it.index <= k - 3 }?.price ?: swingLowPrice
        if (refSwingL > 0.0 &&
          bar.close < bar.open &&
          bar.close < refSwingL &&
          barBody >= 0.65 * barRange &&
          barBody >= 1.1 * atr14
        ) {
          recentBearishMssIdx = k
          val kPriorVols = closed.subList(max(0, k - 20), k).map { it.volume }
          val kSma20 = kPriorVols.average().takeIf { it.isFinite() && it > 0.0 } ?: 0.0
          val kVolRatio = if (kSma20 > 0.0) bar.volume / kSma20 else 1.0
          recentBearishMssVolConfirmed = kVolRatio >= MIN_BEARISH_MSS_VOLUME_RATIO
          break
        }
      }
    }

    val activeBearishFvg = detectActiveBearishFvg(
      closedCandles = closed,
      anchorMssIdx = recentBearishMssIdx,
      fvgTtlCandles = fvgTtlCandles,
    )
    val heldBelowSwingLow = swingLowPrice > 0.0 && eval.close < swingLowPrice
    val isFullBodyBearishMss = isEvalFullBodyBearishMss ||
      (recentBearishMssIdx != null && heldBelowSwingLow && activeBearishFvg?.isValid == true)
    val isVolConfirmedBearishMss = isEvalVolConfirmedBearishMss ||
      (recentBearishMssVolConfirmed && heldBelowSwingLow && activeBearishFvg?.isValid == true)
    val nearestRes = fractalHighs.lastOrNull()?.price
      ?: closed.dropLast(1).takeLast(24).maxOfOrNull { it.high }
      ?: eval.high

    val summary = when {
      isVolConfirmedBearishMss && activeBearishFvg?.isValid == true -> "BEARISH MSS + FVG"
      isVolConfirmedBearishMss -> "BEARISH MSS"
      activeBearishFvg?.isValid == true -> "BEARISH FVG RETEST"
      else -> "STRUKTUR NETRAL"
    }
    val detail = when {
      isVolConfirmedBearishMss && activeBearishFvg?.isValid == true ->
        "Bearish MSS terkonfirmasi (Close < Swing Low, Vol ${"%.2f".format(volumeSpikeClosed)}x SMA20) + Bearish FVG (TTL ${activeBearishFvg.candlesRemainingTtl} candle)."
      isVolConfirmedBearishMss ->
        "Full-Body Bearish MSS menembus Swing Low dengan volume >= 1.5x SMA20."
      activeBearishFvg?.isValid == true ->
        "Bearish FVG aktif di ${activeBearishFvg.limitEntryPrice} (zona resistance)."
      else -> "Menunggu penutupan candle penuh di bawah Swing Low."
    }

    return BearishStructureAnalysis(
      evaluatedCandleTimestampSec = eval.timestampSec,
      evaluatedClosePrice = eval.close,
      atr14Closed = atr14,
      volumeSpikeRatioClosed = volumeSpikeClosed,
      lastConfirmedSwingLow = lastSwingLow,
      isFullBodyBearishMss = isFullBodyBearishMss,
      isVolumeConfirmedBearishMss = isVolConfirmedBearishMss,
      activeBearishFvg = activeBearishFvg,
      nearestBearishResistance = nearestRes,
      summaryTag = summary,
      detailId = detail,
    )
  }

  private fun detectActiveBearishFvg(
    closedCandles: List<OhlcvCandle>,
    anchorMssIdx: Int?,
    fvgTtlCandles: Int,
  ): FairValueGapZone? {
    if (closedCandles.size < 4) return null
    val evalIdx = closedCandles.lastIndex
    val minSearchIdx = max(2, evalIdx - fvgTtlCandles + 1)

    val candidateIndices = buildList {
      if (anchorMssIdx != null) {
        add(anchorMssIdx)
        if (anchorMssIdx - 1 >= 2) add(anchorMssIdx - 1)
      }
      for (idx in evalIdx downTo minSearchIdx) {
        if (idx !in this) add(idx)
      }
    }.filter { it in 2..evalIdx }

    for (k in candidateIndices) {
      val prev2 = closedCandles[k - 2]
      val mid = closedCandles[k - 1]
      val curr = closedCandles[k]
      // Bearish FVG: High[i] < Low[i-2] with bearish displacement middle candle
      val hasBearishGap = curr.high < prev2.low && mid.close < mid.open
      if (!hasBearishGap) continue

      val lowEdge = curr.high // Bottom edge of Bearish FVG (potential entry zone)
      val highEdge = prev2.low // Top edge invalidation bound
      val elapsed = evalIdx - k
      val remaining = (fvgTtlCandles - elapsed).coerceAtLeast(0)
      val invalidated = (k + 1..evalIdx).any { j ->
        closedCandles[j].close > highEdge * 1.002
      }
      if (remaining > 0 && !invalidated) {
        return FairValueGapZone(
          lowEdge = lowEdge,
          highEdge = highEdge,
          limitEntryPrice = lowEdge,
          impulseCandleTimestampSec = curr.timestampSec,
          candlesElapsed = elapsed,
          candlesRemainingTtl = remaining,
          isValid = true,
        )
      }
    }
    return null
  }

  companion object {
    const val DEFAULT_FVG_TTL_CANDLES = 5
    const val MIN_PATH_A_VOLUME_RATIO = 1.3
    const val MIN_BEARISH_MSS_VOLUME_RATIO = 1.5
  }
}
