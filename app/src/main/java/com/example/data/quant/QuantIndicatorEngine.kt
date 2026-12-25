package com.example.data.quant

import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.RawLiquidityEngine
import com.example.data.bot.resolveSafetyOrderFillPrice
import com.example.data.local.SignalLedgerEvaluator
import com.example.model.AppSettings
import com.example.model.BearishDipBounceGuide
import com.example.model.BotConfig
import com.example.model.BotSignalDiagnostic
import com.example.model.BotStrategyAdvisory
import com.example.model.ChartPoint
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.ExchangeFeeRegistry
import com.example.model.LiveTickerSnapshot
import com.example.model.LongTermTrend
import com.example.model.MacdTrend
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.MarketMakerBuyZone
import com.example.model.MarketMakerSellTarget
import com.example.model.MarketMakerSpotPlan
import com.example.model.MarketRegime
import com.example.model.MarketVerdict
import com.example.model.MomentumDirection
import com.example.model.MomentumSignalBias
import com.example.model.MultiTimeframeSetup
import com.example.model.OhlcvCandle
import com.example.model.OpportunityActionPlan
import com.example.model.OrderbookDepthAnalysis
import com.example.model.PairMomentumIndicators
import com.example.model.ProjectionHorizon
import com.example.model.RsiZone
import com.example.model.ScalpingStrategy
import com.example.model.ShortTermMomentum
import com.example.model.ShortTimeframe
import com.example.model.SignalHistoryEntry
import com.example.model.StrategicCoinSignalDetail
import com.example.model.StrategyAccuracyRow
import com.example.model.StrategyEligibilityStatus
import com.example.model.Structural4hClassification
import com.example.model.Structural4hSnapshot
import com.example.model.TechnicalBreakdown
import com.example.model.TopCoinOpportunity
import com.example.util.CurrencyFormatter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sqrt

data class StrategySignalResult(
  val triggered: Boolean,
  val score: Int,
  val reasonId: String,
  val customStopLossPrice: Double? = null,
)

/** Minimum closed samples required by K3 before a strategy can be eligible ("LAYAK"). */
internal const val MIN_STRATEGY_ACCURACY_SAMPLES = 30

/** WP20: S1 volume gate in a confirmed D1+H4 uptrend. Sideways still requires the full S1 trend filter. */
internal const val S1_MIN_VOLUME_SPIKE = 1.4

/** Small samples must never be labelled "Tervalidasi". */
internal fun isStrategyAccuracyEligible(
  total: Int,
  winRatePct: Double,
  avgNet: Double,
): Boolean = total >= MIN_STRATEGY_ACCURACY_SAMPLES && winRatePct >= 50.0 && avgNet > 0.0

class QuantIndicatorEngine {

  private val rollingBacktestCache = ConcurrentHashMap<String, List<StrategyAccuracyRow>>()
  private val rollingBacktestComputeCount = AtomicInteger(0)

  internal fun rollingBacktestComputeCountForTest(): Int = rollingBacktestComputeCount.get()

  /**
   * Aggregates consecutive pairs of 5m candles into exact 10m OHLCV candles.
   */
  fun resample5mTo10m(candles5m: List<OhlcvCandle>): List<OhlcvCandle> {
    if (candles5m.isEmpty()) return emptyList()
    val sorted = candles5m.sortedBy { it.timestampSec }
    val grouped = sorted.groupBy { it.timestampSec / 600L }
    return grouped.entries.sortedBy { it.key }.map { (bucket, group) ->
      OhlcvCandle(
        timestampSec = bucket * 600L,
        open = group.first().open,
        high = group.maxOf { it.high },
        low = group.minOf { it.low },
        close = group.last().close,
        volume = group.sumOf { it.volume },
      )
    }
  }

  /**
   * Aggregates 1m candles into exact 5m or 10m OHLCV candles (for Indodax).
   */
  fun resample1mToMinutes(candles1m: List<OhlcvCandle>, intervalMinutes: Int): List<OhlcvCandle> {
    if (candles1m.isEmpty()) return emptyList()
    val bucketSec = intervalMinutes * 60L
    val sorted = candles1m.sortedBy { it.timestampSec }
    return sorted.groupBy { it.timestampSec / bucketSec }
      .entries
      .sortedBy { it.key }
      .map { (bucket, group) ->
        OhlcvCandle(
          timestampSec = bucket * bucketSec,
          open = group.first().open,
          high = group.maxOf { it.high },
          low = group.minOf { it.low },
          close = group.last().close,
          volume = group.sumOf { it.volume },
        )
      }
  }

  /** EMA 50 aligned with the candle list, sanitized like EMA 9/21/200 (no warmup zeros). */
  fun calculateEma50Series(values: List<Double>): List<Double> = calculateEmaSeries(values, 50)

  fun calculateEmaSeries(values: List<Double>, period: Int): List<Double> {
    if (values.isEmpty()) return emptyList()
    val clean = ArrayList<Double>(values.size)
    var lastFinite = values.firstOrNull { it.isFinite() } ?: 0.0
    for (v in values) {
      if (v.isFinite()) {
        lastFinite = v
        clean.add(v)
      } else {
        clean.add(lastFinite)
      }
    }
    val k = 2.0 / (period + 1.0)
    val result = MutableList(clean.size) { clean[0] }
    if (clean.size <= period) {
      var runningSum = clean[0]
      for (i in 1 until clean.size) {
        runningSum += clean[i]
        result[i] = runningSum / (i + 1)
      }
      return result
    }

    val initialSma = clean.take(period).average()
    for (i in 0 until period) {
      result[i] = clean.take(i + 1).average()
    }
    result[period - 1] = initialSma
    for (i in period until clean.size) {
      result[i] = clean[i] * k + result[i - 1] * (1.0 - k)
    }
    return result
  }

  /**
   * Wilder's Smoothed RSI(14) series across all closes.
   */
  fun calculateRsiSeries(closes: List<Double>, period: Int = 14): List<Double> {
    if (closes.isEmpty()) return emptyList()
    if (closes.size <= period) return List(closes.size) { 50.0 }
    val safeCloses = ArrayList<Double>(closes.size)
    var lastValid = closes.firstOrNull { it.isFinite() && it > 0.0 } ?: 1.0
    for (c in closes) {
      if (c.isFinite()) {
        lastValid = c
        safeCloses.add(c)
      } else {
        safeCloses.add(lastValid)
      }
    }
    val result = MutableList(safeCloses.size) { 50.0 }

    var gainSum = 0.0
    var lossSum = 0.0
    for (i in 1..period) {
      val diff = safeCloses[i] - safeCloses[i - 1]
      if (diff >= 0) gainSum += diff else lossSum += abs(diff)
    }
    var avgGain = gainSum / period
    var avgLoss = lossSum / period
    result[period] = when {
      avgLoss == 0.0 && avgGain == 0.0 -> 50.0
      avgLoss == 0.0 -> 100.0
      else -> (100.0 - (100.0 / (1.0 + avgGain / avgLoss))).takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 50.0
    }

    for (i in (period + 1) until safeCloses.size) {
      val diff = safeCloses[i] - safeCloses[i - 1]
      val gain = if (diff > 0) diff else 0.0
      val loss = if (diff < 0) abs(diff) else 0.0
      avgGain = (avgGain * (period - 1) + gain) / period
      avgLoss = (avgLoss * (period - 1) + loss) / period
      result[i] = when {
        avgLoss == 0.0 && avgGain == 0.0 -> 50.0
        avgLoss == 0.0 -> 100.0
        else -> (100.0 - (100.0 / (1.0 + avgGain / avgLoss))).takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 50.0
      }
    }
    return result
  }

  /**
   * Wilder's Smoothed RSI(14) latest value.
   */
  fun calculateRsi14(closes: List<Double>, period: Int = 14): Double {
    return calculateRsiSeries(closes, period).lastOrNull() ?: 50.0
  }

  /**
   * Bollinger Bands (period = 20, multiplier = 2.0) returning Triple(upper, middle, lower) for each bar.
   */
  fun calculateBollingerBandsSeries(
    closes: List<Double>,
    period: Int = 20,
    stdDevMultiplier: Double = 2.0,
  ): List<Triple<Double, Double, Double>> {
    if (closes.isEmpty()) return emptyList()
    return closes.indices.map { idx ->
      val start = max(0, idx - period + 1)
      val window = closes.subList(start, idx + 1).filter { it.isFinite() }
      if (window.isEmpty()) {
        Triple(0.0, 0.0, 0.0)
      } else {
        val mean = window.average()
        val variance = if (window.size > 1) {
          (window.sumOf { (it - mean) * (it - mean) } / window.size).coerceAtLeast(0.0)
        } else {
          0.0
        }
        val std = sqrt(variance).takeIf { it.isFinite() } ?: 0.0
        val upper = (mean + stdDevMultiplier * std).takeIf { it.isFinite() } ?: mean
        val lower = (mean - stdDevMultiplier * std).takeIf { it.isFinite() } ?: mean
        Triple(upper, mean, lower)
      }
    }
  }

  /**
   * MACD(12, 26, 9) returning latest histogram value and rising/falling slope.
   */
  fun calculateMacd(closes: List<Double>): Pair<Double, MacdTrend> {
    val details = calculateMacdDetails(closes)
    return details.hist to if (details.hist >= details.prevHist) MacdTrend.RISING else MacdTrend.FALLING
  }

  data class MacdDetails(
    val macdLine: Double,
    val signalLine: Double,
    val hist: Double,
    val prevMacdLine: Double,
    val prevSignalLine: Double,
    val prevHist: Double,
  )

  data class MacdSeries(
    val macdLine: List<Double>,
    val signalLine: List<Double>,
    val histogram: List<Double>,
  )

  fun calculateMacdSeries(closes: List<Double>): MacdSeries {
    if (closes.isEmpty()) return MacdSeries(emptyList(), emptyList(), emptyList())
    val safeCloses = closes.map { c -> c.takeIf { it.isFinite() && it > 0.0 } ?: (closes.firstOrNull { it.isFinite() && it > 0.0 } ?: 1.0) }
    val ema12 = calculateEmaSeries(safeCloses, 12)
    val ema26 = calculateEmaSeries(safeCloses, 26)
    val macdLine = ema12.zip(ema26) { a, b -> (a - b).takeIf { it.isFinite() } ?: 0.0 }
    val signalLine = calculateEmaSeries(macdLine, 9).map { s -> s.takeIf { it.isFinite() } ?: 0.0 }
    val hist = macdLine.zip(signalLine) { m, s -> (m - s).takeIf { it.isFinite() } ?: 0.0 }
    return MacdSeries(
      macdLine = macdLine,
      signalLine = signalLine,
      histogram = hist,
    )
  }

  fun calculateMacdDetails(closes: List<Double>): MacdDetails {
    if (closes.size < 30) {
      val delta = (closes.lastOrNull() ?: 0.0) - (closes.firstOrNull() ?: 0.0)
      return MacdDetails(delta, 0.0, delta, delta, 0.0, delta)
    }
    val series = calculateMacdSeries(closes)
    val lastIdx = series.histogram.lastIndex
    val prevIdx = max(0, lastIdx - 1)
    return MacdDetails(
      macdLine = series.macdLine[lastIdx],
      signalLine = series.signalLine[lastIdx],
      hist = series.histogram[lastIdx],
      prevMacdLine = series.macdLine[prevIdx],
      prevSignalLine = series.signalLine[prevIdx],
      prevHist = series.histogram[prevIdx],
    )
  }

  /**
   * Wilder's ADX(14) trend strength indicator.
   */
  fun calculateAdx14(candles: List<OhlcvCandle>, period: Int = 14): Double {
    if (candles.size <= period * 2) return 0.0
    val trList = mutableListOf<Double>()
    val plusDmList = mutableListOf<Double>()
    val minusDmList = mutableListOf<Double>()

    for (i in 1 until candles.size) {
      val cur = candles[i]
      val prev = candles[i - 1]
      val upMove = cur.high - prev.high
      val downMove = prev.low - cur.low

      val plusDm = if (upMove > downMove && upMove > 0) upMove else 0.0
      val minusDm = if (downMove > upMove && downMove > 0) downMove else 0.0
      val tr = maxOf(
        cur.high - cur.low,
        abs(cur.high - prev.close),
        abs(cur.low - prev.close),
      )

      trList.add(tr)
      plusDmList.add(plusDm)
      minusDmList.add(minusDm)
    }

    if (trList.size < period * 2) return 0.0

    var smoothTr = trList.take(period).sum()
    var smoothPlusDm = plusDmList.take(period).sum()
    var smoothMinusDm = minusDmList.take(period).sum()

    val dxValues = mutableListOf<Double>()
    for (i in period until trList.size) {
      smoothTr = smoothTr - (smoothTr / period) + trList[i]
      smoothPlusDm = smoothPlusDm - (smoothPlusDm / period) + plusDmList[i]
      smoothMinusDm = smoothMinusDm - (smoothMinusDm / period) + minusDmList[i]

      if (smoothTr > 0.0) {
        val plusDi = 100.0 * (smoothPlusDm / smoothTr)
        val minusDi = 100.0 * (smoothMinusDm / smoothTr)
        val sumDi = plusDi + minusDi
        val dx = if (sumDi > 0.0) 100.0 * abs(plusDi - minusDi) / sumDi else 0.0
        dxValues.add(dx)
      }
    }

    if (dxValues.isEmpty()) return 0.0
    if (dxValues.size < period) return dxValues.average().takeIf { it.isFinite() } ?: 0.0
    var adx = dxValues.take(period).average()
    for (i in period until dxValues.size) {
      adx = ((adx * (period - 1)) + dxValues[i]) / period
    }
    return adx.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 0.0
  }

  private data class DirectionalVolumeSpikeResult(
    val ratio: Double,
    val isBullishCandle: Boolean,
    val isBearishCandle: Boolean,
  )

  private fun closedVolumeCandles(
    candles: List<OhlcvCandle>,
    timeframeDurationSec: Long = 0L,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): List<OhlcvCandle> {
    if (candles.size < 2) return candles
    val inferredDurationSec = if (timeframeDurationSec > 0L) {
      timeframeDurationSec
    } else {
      val start = maxOf(1, candles.size - 10)
      var minDiff = Long.MAX_VALUE
      for (i in start until candles.size) {
        val diff = candles[i].timestampSec - candles[i - 1].timestampSec
        if (diff in 1L until minDiff) minDiff = diff
      }
      if (minDiff == Long.MAX_VALUE) 0L else minDiff
    }
    val lastTs = candles.last().timestampSec
    return if (inferredDurationSec > 0L && lastTs > 0L && (lastTs + inferredDurationSec) > nowSec) {
      candles.dropLast(1)
    } else {
      candles
    }
  }

  private fun calculateClosedDirectionalVolumeSpike(
    candles: List<OhlcvCandle>,
    timeframeDurationSec: Long = 0L,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): DirectionalVolumeSpikeResult {
    val closed = closedVolumeCandles(candles, timeframeDurationSec, nowSec)
    if (closed.size < 2) {
      return DirectionalVolumeSpikeResult(
        ratio = 1.0,
        isBullishCandle = false,
        isBearishCandle = false,
      )
    }
    val latestBar = closed.last()
    val latestVol = latestBar.volume.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val prevWindow = closed.dropLast(1).takeLast(20)
    val avgVol = prevWindow.map { it.volume.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0 }.average()
    if (avgVol <= 0.0 || !avgVol.isFinite()) {
      return DirectionalVolumeSpikeResult(
        ratio = 1.0,
        isBullishCandle = latestBar.close > latestBar.open,
        isBearishCandle = latestBar.close < latestBar.open,
      )
    }
    val currentRatio = (latestVol / avgVol).coerceIn(0.05, 10.0)
    var evalBar = latestBar
    var finalRatio = currentRatio
    if (latestVol < avgVol * 0.70 && closed.size >= 4) {
      val prevBar = closed[closed.lastIndex - 1]
      val prevClosedVol = prevBar.volume.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      val priorWindow = closed.dropLast(2).takeLast(20)
      val priorAvg = priorWindow.map { it.volume.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0 }.average()
      if (priorAvg > 0.0 && priorAvg.isFinite()) {
        val prevClosedRatio = (prevClosedVol / priorAvg).coerceIn(0.05, 10.0)
        if (prevClosedRatio > currentRatio) {
          finalRatio = prevClosedRatio
          evalBar = prevBar
        }
      }
    }
    return DirectionalVolumeSpikeResult(
      ratio = finalRatio,
      isBullishCandle = evalBar.close > evalBar.open,
      isBearishCandle = evalBar.close < evalBar.open,
    )
  }

  /**
   * Volume Spike Ratio = closed_candle_volume / SMA_20_volume.
   * Ignores unclosed forming candles (timestamp + duration > now) and falls back to the prior closed bar
   * if the just-closed bar is abnormally thin (< 70% of SMA20).
   */
  fun calculateVolumeSpike(
    candles: List<OhlcvCandle>,
    timeframeDurationSec: Long = 0L,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): Double = calculateClosedDirectionalVolumeSpike(candles, timeframeDurationSec, nowSec).ratio

  /**
   * 30-candle rolling Support & Resistance.
   */
  fun calculateSupportResistance(candles: List<OhlcvCandle>, lookback: Int = 30): Pair<Double, Double> {
    if (candles.isEmpty()) return 0.0 to 0.0
    val window = candles.takeLast(lookback)
    val support = window.minOf { it.low }
    val resistance = window.maxOf { it.high }
    return support to resistance
  }

  /**
   * Wilder's Average True Range ATR(14) for dynamic volatility-aware Stop-Loss, TP & Slippage estimation.
   */
  fun calculateAtr14(candles: List<OhlcvCandle>, period: Int = 14): Double {
    if (candles.size < 2) {
      val single = candles.firstOrNull() ?: return 0.0
      return (single.high - single.low).coerceAtLeast(single.close * 0.004)
    }
    val trList = ArrayList<Double>(candles.size - 1)
    for (i in 1 until candles.size) {
      val cur = candles[i]
      val prev = candles[i - 1]
      val tr = maxOf(
        cur.high - cur.low,
        abs(cur.high - prev.close),
        abs(cur.low - prev.close),
      )
      trList.add(tr.coerceAtLeast(0.0))
    }
    if (trList.isEmpty()) return 0.0
    if (trList.size <= period) {
      return trList.average().takeIf { it.isFinite() } ?: 0.0
    }
    var atr = trList.take(period).average()
    for (i in period until trList.size) {
      atr = ((atr * (period - 1)) + trList[i]) / period
    }
    return atr.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
  }

  /**
   * Synchronizes the active candle's close/high/low to the authoritative Single Source of Truth `livePrice`.
   * Prevents chart vs indicator vs entry/TP calculation desync.
   */
  data class CandleSyncResult(
    val candles: List<OhlcvCandle>,
    val isDataValid: Boolean,
    val invalidReasonId: String? = null,
  )

  fun synchronizeCandlesWithLivePriceValidated(
    candles: List<OhlcvCandle>,
    livePrice: Double,
    timeframeDurationSec: Long = 0L,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): CandleSyncResult {
    if (candles.isEmpty()) return CandleSyncResult(candles, isDataValid = true)
    if (!livePrice.isFinite() || livePrice <= 0.0) {
      return CandleSyncResult(
        candles = candles,
        isDataValid = false,
        invalidReasonId = "Data harga live tidak valid (non-finite / <= 0).",
      )
    }
    val last = candles.last()
    if (!last.close.isFinite() || last.close <= 0.0) {
      return CandleSyncResult(
        candles = candles,
        isDataValid = false,
        invalidReasonId = "Data candle terakhir tidak valid (close non-finite / <= 0).",
      )
    }
    val ratio = livePrice / last.close
    if (ratio < MIN_LIVE_PRICE_SYNC_RATIO || ratio > MAX_LIVE_PRICE_SYNC_RATIO) {
      return CandleSyncResult(
        candles = candles,
        isDataValid = false,
        invalidReasonId = "Data harga tidak valid: rasio harga live terhadap candle terakhir (${formatDecimal(ratio, 2)}x) di luar rentang aman ${MIN_LIVE_PRICE_SYNC_RATIO}x–${MAX_LIVE_PRICE_SYNC_RATIO}x.",
      )
    }
    // Never overwrite a candle that has already closed (timestamp + duration <= now).
    if (timeframeDurationSec > 0L && last.timestampSec > 0L && (last.timestampSec + timeframeDurationSec) <= nowSec) {
      return CandleSyncResult(candles = candles, isDataValid = true)
    }
    if (last.close == livePrice && livePrice <= last.high && livePrice >= last.low) {
      return CandleSyncResult(candles = candles, isDataValid = true)
    }
    val updatedLast = last.copy(
      close = livePrice,
      high = max(last.high, livePrice),
      low = min(last.low, livePrice),
    )
    return CandleSyncResult(candles = candles.dropLast(1) + updatedLast, isDataValid = true)
  }

  fun synchronizeCandlesWithLivePrice(
    candles: List<OhlcvCandle>,
    livePrice: Double,
  ): List<OhlcvCandle> = synchronizeCandlesWithLivePriceValidated(candles, livePrice).candles

  fun computeShortTermMomentum(
    timeframe: ShortTimeframe,
    candles: List<OhlcvCandle>,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): ShortTermMomentum {
    if (candles.isEmpty()) {
      return ShortTermMomentum(
        timeframe = timeframe,
        direction = MomentumDirection.NEUTRAL,
        score = 0,
        rsi14 = 50.0,
        macdHist = 0.0,
        macdTrend = MacdTrend.RISING,
        volumeSpike = 1.0,
      )
    }

    val safeNowSec = if (nowSec > 0L) nowSec else System.currentTimeMillis() / 1000L
    val closes = candles.map { it.close }
    val ema9 = calculateEmaSeries(closes, 9).last()
    val ema21 = calculateEmaSeries(closes, 21).last()
    val latestPrice = closes.last()
    val rsi = calculateRsi14(closes, 14)
    val (macdHist, macdTrend) = calculateMacd(closes)
    val volResult = calculateClosedDirectionalVolumeSpike(
      candles = candles,
      timeframeDurationSec = timeframe.durationSec,
      nowSec = safeNowSec,
    )
    val volSpike = volResult.ratio

    var score = 0.0
    val lastBar = candles.last()
    val prevBar = candles.getOrNull(candles.lastIndex - 1)
    val isStabilizingGreen = lastBar.close >= lastBar.open ||
      (prevBar != null && prevBar.close > prevBar.open && lastBar.close >= prevBar.low)

    // RSI component (-30 to +28): reward healthy momentum (52..68) and oversold stabilization,
    // taper and penalize extreme overbought (> 76) to avoid chasing local tops.
    score += when {
      rsi > 78.0 -> -14.0
      rsi > 70.0 -> 28.0 - ((rsi - 70.0) / 8.0) * 24.0
      rsi >= 50.0 -> ((rsi - 50.0) / 20.0) * 28.0
      rsi <= 36.0 && (isStabilizingGreen || macdTrend == MacdTrend.RISING) ->
        8.0 + ((36.0 - rsi) / 16.0).coerceIn(0.0, 1.0) * 10.0
      else -> ((rsi - 50.0) / 30.0).coerceIn(-1.0, 0.0) * 30.0
    }
    // EMA9 vs EMA21 & Price alignment (-30 to +30)
    if (latestPrice > ema9 && ema9 > ema21) score += 30.0
    else if (latestPrice < ema9 && ema9 < ema21) score -= 30.0
    else if (latestPrice > ema21) score += 14.0
    else score -= 14.0
    // MACD Histogram & slope (-25 to +25)
    score += if (macdHist >= 0) 12.5 else -12.5
    score += if (macdTrend == MacdTrend.RISING) 12.5 else -12.5
    // Directional volume confirmation (-10 to +10): red candle spikes NEVER add buy score.
    if (volSpike >= 1.30) {
      score += when {
        volResult.isBearishCandle -> -10.0
        volResult.isBullishCandle && score >= 0.0 -> 10.0
        !volResult.isBullishCandle && score < 0.0 -> -10.0
        else -> 0.0
      }
    }

    val clampedScore = score.roundToInt().coerceIn(-100, 100)
    val direction = when {
      clampedScore >= 20 -> MomentumDirection.BULLISH
      clampedScore <= -20 -> MomentumDirection.BEARISH
      else -> MomentumDirection.NEUTRAL
    }

    return ShortTermMomentum(
      timeframe = timeframe,
      direction = direction,
      score = clampedScore,
      rsi14 = rsi,
      macdHist = macdHist,
      macdTrend = macdTrend,
      volumeSpike = volSpike,
    )
  }

  /**
   * Computes Wilder's RSI(14), RSI slope, and momentum metrics for a coin in the
   * cross-exchange market momentum scanner.
   */
  fun evaluateScannerOpportunityFromCandles(
    exchange: Exchange,
    symbol: String,
    lastPrice: Double,
    change24hPct: Double,
    preScore: Double,
    timeframe: ShortTimeframe,
    candles: List<OhlcvCandle>,
    quoteVolume24h: Double = 0.0,
    feeProfileOverride: ExchangeFeeProfile? = null,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): TopCoinOpportunity {
    val safeNowSec = if (nowSec > 0L) nowSec else System.currentTimeMillis() / 1000L
    val safePrice = lastPrice.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val safeChange = change24hPct.takeIf { it.isFinite() } ?: 0.0
    val safeQuoteVol = quoteVolume24h.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val baseAsset = symbol.substringBefore('/').trim().uppercase(Locale.US)
    val isStableBase = baseAsset in STABLECOIN_BASES
    val feeProfile = feeProfileOverride ?: AppSettings().feeProfileFor(exchange, symbol)
    val requiredAtrPct = feeProfile.totalRoundTripPct * 1.5
    val minLiquidQuoteVol = if (exchange.quoteCurrencyForPair(symbol).equals("IDR", ignoreCase = true)) {
      50_000_000.0
    } else {
      250_000.0
    }

    if (candles.size < 16 || safePrice <= 0.0) {
      val fallbackTf = if (safeChange >= 3.0) ShortTimeframe.M5 else timeframe
      return TopCoinOpportunity(
        exchange = exchange,
        symbol = symbol,
        lastPrice = safePrice,
        change24hPct = safeChange,
        buyScorePct = preScore.roundToInt().coerceIn(15, 92),
        bestTimeframe = fallbackTf,
        rsi14 = 50.0,
        rsiPrev14 = 50.0,
        rsiZone = RsiZone.BULLISH_MOMENTUM,
        momentumDirection = MomentumDirection.NEUTRAL,
        momentumScore = 0,
        volumeSpikeRatio = 1.0,
        scanTimeframe = timeframe,
        atrPct = 0.0,
        quoteVolume24h = safeQuoteVol,
        isMomentumEligible = false,
        filterNoteId = if (isStableBase) {
          "Stablecoin dikecualikan"
        } else {
          "Candle belum cukup (< 16 bar)"
        },
      )
    }

    val synced = synchronizeCandlesWithLivePriceValidated(
      candles = candles,
      livePrice = safePrice,
      timeframeDurationSec = timeframe.durationSec,
      nowSec = safeNowSec,
    ).candles
    val closes = synced.map { it.close }
    val rsiSeries = calculateRsiSeries(closes, period = 14)
    val rsi14 = rsiSeries.lastOrNull() ?: 50.0
    val rsiPrev14 = rsiSeries.getOrNull(rsiSeries.lastIndex - 1) ?: rsi14
    val rsiZone = RsiZone.fromRsi(rsi14)
    val volResult = calculateClosedDirectionalVolumeSpike(synced, timeframe.durationSec, safeNowSec)
    val momentum = computeShortTermMomentum(timeframe, synced, safeNowSec)
    val atr14 = calculateAtr14(synced, 14)
    val atrPct = ((atr14 / safePrice) * 100.0).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0

    val lowLiquidity = safeQuoteVol > 0.0 && safeQuoteVol < minLiquidQuoteVol
    val lowAtr = atrPct < requiredAtrPct
    val isRedVolumeSpike = volResult.isBearishCandle && momentum.volumeSpike >= 1.30
    val lowVolumeSpike = momentum.volumeSpike < 1.30 || volResult.isBearishCandle
    val eligible = !isStableBase && !lowLiquidity && !lowAtr && !lowVolumeSpike

    val filterNote = when {
      isStableBase -> "Stablecoin dikecualikan"
      lowLiquidity -> "Likuiditas 24j rendah"
      lowAtr -> "ATR ${formatDecimal(atrPct, 2)}% < 1.5x biaya (${formatDecimal(requiredAtrPct, 2)}%)"
      isRedVolumeSpike -> "Vol ${formatDecimal(momentum.volumeSpike, 2)}x candle merah (tekanan jual) — tahan beli"
      lowVolumeSpike -> "Vol ${formatDecimal(momentum.volumeSpike, 2)}x < 1.30x SMA20"
      else -> "ATR ${formatDecimal(atrPct, 2)}% ≥ 1.5x biaya • Vol ${formatDecimal(momentum.volumeSpike, 2)}x"
    }

    val rsiAdjustment = when {
      rsi14 <= 35.0 -> if (rsi14 >= rsiPrev14 - 0.5) 12.0 else 4.0
      rsi14 < 50.0 -> if (rsi14 > rsiPrev14) 6.0 else 0.0
      rsi14 < 68.0 -> 8.0
      rsi14 < 75.0 -> -4.0
      else -> -14.0
    }
    val momentumNormalized = (momentum.score + 100) / 2.0
    val eligibilityPenalty = if (eligible) 0.0 else -18.0
    val buyScorePct = ((momentumNormalized * 0.62) + (preScore * 0.38) + rsiAdjustment + eligibilityPenalty)
      .roundToInt()
      .coerceIn(15, 96)

    val bestTf = if (safeChange >= 3.0 || (rsi14 <= 35.0 && rsi14 > rsiPrev14)) {
      ShortTimeframe.M5
    } else {
      timeframe
    }

    return TopCoinOpportunity(
      exchange = exchange,
      symbol = symbol,
      lastPrice = safePrice,
      change24hPct = safeChange,
      buyScorePct = buyScorePct,
      bestTimeframe = bestTf,
      rsi14 = rsi14,
      rsiPrev14 = rsiPrev14,
      rsiZone = rsiZone,
      momentumDirection = momentum.direction,
      momentumScore = momentum.score,
      volumeSpikeRatio = momentum.volumeSpike,
      scanTimeframe = timeframe,
      atrPct = atrPct,
      quoteVolume24h = safeQuoteVol,
      isMomentumEligible = eligible,
      filterNoteId = filterNote,
    )
  }

  fun computeLongTermTrend(
    timeframe: MacroTimeframe,
    candles: List<OhlcvCandle>,
    currentPrice: Double,
  ): LongTermTrend {
    if (candles.isEmpty()) {
      return LongTermTrend(
        timeframe = timeframe,
        direction = MacroDirection.RANGING,
        ema50 = 0.0,
        ema200 = 0.0,
        isAboveEma200 = false,
        isGoldenCross = false,
        adx14 = 0.0,
        support = 0.0,
        resistance = 0.0,
        isDataAvailable = false,
      )
    }

    val closes = candles.map { it.close }
    val ema50 = calculateEmaSeries(closes, 50).last()
    val ema200 = calculateEmaSeries(closes, 200).last()
    val adx14 = calculateAdx14(candles, 14)
    val (support, resistance) = calculateSupportResistance(candles, 30)

    val isAboveEma200 = currentPrice >= ema200
    val isGoldenCross = ema50 >= ema200
    val ema50SpreadPct = if (ema50 > 0.0) ((currentPrice - ema50) / ema50) * 100.0 else 0.0
    val windowReturnPct = if (closes.size >= 4 && closes.first() > 0.0) {
      ((currentPrice - closes.first()) / closes.first()) * 100.0
    } else {
      0.0
    }
    val shortHistoryDirectional = candles.size <= 28 &&
      (abs(ema50SpreadPct) >= 2.5 || abs(windowReturnPct) >= 4.0)

    val direction = when {
      adx14 < 19.0 && !shortHistoryDirectional -> MacroDirection.RANGING
      isAboveEma200 && currentPrice >= ema50 -> MacroDirection.UPTREND
      !isAboveEma200 && currentPrice <= ema50 -> MacroDirection.DOWNTREND
      isGoldenCross && isAboveEma200 -> MacroDirection.UPTREND
      !isGoldenCross && !isAboveEma200 -> MacroDirection.DOWNTREND
      shortHistoryDirectional && ema50SpreadPct <= -2.5 -> MacroDirection.DOWNTREND
      shortHistoryDirectional && ema50SpreadPct >= 2.5 -> MacroDirection.UPTREND
      else -> MacroDirection.RANGING
    }

    return LongTermTrend(
      timeframe = timeframe,
      direction = direction,
      ema50 = ema50,
      ema200 = ema200,
      isAboveEma200 = isAboveEma200,
      isGoldenCross = isGoldenCross,
      adx14 = adx14,
      support = support,
      resistance = resistance,
    )
  }

  fun computePairMomentumIndicators(
    exchange: Exchange,
    symbol: String,
    timeframe: ChartTimeframe,
    candles: List<OhlcvCandle>,
    livePrice: Double? = null,
    feeProfile: ExchangeFeeProfile = AppSettings().feeProfileFor(exchange, symbol),
  ): PairMomentumIndicators {
    val synced = if (livePrice != null && livePrice.isFinite() && livePrice > 0.0) {
      synchronizeCandlesWithLivePrice(candles, livePrice)
    } else {
      candles
    }
    val quoteCurrency = exchange.quoteCurrencyForPair(symbol)
    val roundTripFeePct = feeProfile.totalRoundTripPct
    val isHighCostPair = exchange == Exchange.INDODAX || roundTripFeePct >= 0.45

    if (synced.isEmpty()) {
      val safePrice = livePrice?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
      return PairMomentumIndicators(
        exchange = exchange,
        symbol = symbol,
        quoteCurrency = quoteCurrency,
        timeframe = timeframe,
        lastPrice = safePrice,
        candleCount = 0,
        rsi14 = 50.0,
        rsiPrev14 = 50.0,
        rsiSlope = 0.0,
        rsiZone = RsiZone.ACCUMULATION,
        rsiSeries = emptyList(),
        macdLine = 0.0,
        macdSignal = 0.0,
        macdHistogram = 0.0,
        macdPrevHistogram = 0.0,
        macdTrend = MacdTrend.RISING,
        macdBullishCrossover = false,
        macdBearishCrossover = false,
        macdLineSeries = emptyList(),
        macdSignalSeries = emptyList(),
        macdHistogramSeries = emptyList(),
        bbUpper = safePrice,
        bbMiddle = safePrice,
        bbLower = safePrice,
        bbPercentB = 0.5,
        bbWidthPct = 0.0,
        isBbSqueeze = false,
        bbBreakoutUpper = false,
        bbBounceLower = false,
        compositeScore = 0,
        signalBias = MomentumSignalBias.NEUTRAL,
        isHighCostExchangePair = isHighCostPair,
        roundTripFeePct = roundTripFeePct,
      )
    }

    val closes = synced.map { it.close }
    val lastClose = closes.last().takeIf { it.isFinite() && it > 0.0 } ?: 1.0

    val fullRsi = calculateRsiSeries(closes, period = 14)
    val rsi14 = fullRsi.lastOrNull() ?: 50.0
    val rsiPrev14 = fullRsi.getOrNull(fullRsi.lastIndex - 1) ?: rsi14
    val rsiSlope = rsi14 - rsiPrev14
    val rsiZone = RsiZone.fromRsi(rsi14)

    val fullMacd = calculateMacdSeries(closes)
    val lastIdx = fullMacd.histogram.lastIndex
    val prevIdx = max(0, lastIdx - 1)
    val macdLine = fullMacd.macdLine.getOrElse(lastIdx) { 0.0 }
    val macdSignal = fullMacd.signalLine.getOrElse(lastIdx) { 0.0 }
    val macdHist = fullMacd.histogram.getOrElse(lastIdx) { 0.0 }
    val prevMacdLine = fullMacd.macdLine.getOrElse(prevIdx) { macdLine }
    val prevMacdSignal = fullMacd.signalLine.getOrElse(prevIdx) { macdSignal }
    val prevHist = fullMacd.histogram.getOrElse(prevIdx) { macdHist }
    val macdTrend = if (macdHist >= prevHist) MacdTrend.RISING else MacdTrend.FALLING
    val bullishCrossover = prevMacdLine <= prevMacdSignal && macdLine > macdSignal
    val bearishCrossover = prevMacdLine >= prevMacdSignal && macdLine < macdSignal

    val bbSeries = calculateBollingerBandsSeries(closes, period = 20, stdDevMultiplier = 2.0)
    val (bbUpper, bbMiddle, bbLower) = bbSeries.lastOrNull() ?: Triple(lastClose, lastClose, lastClose)
    val bbSpan = (bbUpper - bbLower).takeIf { it.isFinite() && it > 0.0 }
    val bbPercentB = if (bbSpan != null) {
      ((lastClose - bbLower) / bbSpan).takeIf { it.isFinite() } ?: 0.5
    } else {
      0.5
    }
    val bbWidthPct = if (bbMiddle > 0.0) {
      (((bbUpper - bbLower) / bbMiddle) * 100.0).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    } else {
      0.0
    }
    val isBbSqueeze = bbWidthPct in 0.01..1.85
    val bbBreakoutUpper = lastClose > bbUpper
    val bbBounceLower = lastClose <= bbLower * 1.003 && rsi14 <= 44.0

    // Composite oscillator score (-100..+100) tuned with exchange round-trip fee clearance
    val rsiComponent = when {
      rsi14 <= 30.0 -> if (rsiSlope >= 0.0) 32 else 18
      rsi14 <= 45.0 -> if (rsiSlope > 0.0) 22 else 6
      rsi14 in 45.0..65.0 -> if (rsiSlope >= 0.0) 24 else 4
      rsi14 in 65.0..74.0 -> -8
      else -> -28
    }
    val macdComponent = when {
      bullishCrossover -> 36
      bearishCrossover -> -36
      macdLine > macdSignal && macdHist >= prevHist -> 26
      macdLine < macdSignal && macdHist <= prevHist -> -26
      macdHist > prevHist -> 12
      else -> -12
    }
    val bbComponent = when {
      bbBounceLower -> 24
      bbBreakoutUpper && rsi14 < 74.0 -> 14
      bbBreakoutUpper && rsi14 >= 74.0 -> -18
      bbPercentB in 0.25..0.65 && macdHist > 0.0 -> 10
      bbPercentB < 0.20 -> 12
      else -> -4
    }
    // High-fee pairs (e.g., Indodax 0.6322%) need wider BB volatility to comfortably clear fees
    val feeVolatilityPenalty = if (bbWidthPct < roundTripFeePct * 1.5) -12 else 0

    val compositeScore = (rsiComponent + macdComponent + bbComponent + feeVolatilityPenalty).coerceIn(-100, 100)
    val signalBias = when {
      compositeScore >= 45 -> MomentumSignalBias.STRONG_BUY
      compositeScore >= 16 -> MomentumSignalBias.BUY_BIAS
      compositeScore <= -45 -> MomentumSignalBias.STRONG_SELL
      compositeScore <= -16 -> MomentumSignalBias.SELL_BIAS
      else -> MomentumSignalBias.NEUTRAL
    }

    val startIdx = max(0, synced.size - 48)
    return PairMomentumIndicators(
      exchange = exchange,
      symbol = symbol,
      quoteCurrency = quoteCurrency,
      timeframe = timeframe,
      lastPrice = lastClose,
      candleCount = synced.size,
      rsi14 = rsi14,
      rsiPrev14 = rsiPrev14,
      rsiSlope = rsiSlope,
      rsiZone = rsiZone,
      rsiSeries = fullRsi.subList(startIdx, fullRsi.size),
      macdLine = macdLine,
      macdSignal = macdSignal,
      macdHistogram = macdHist,
      macdPrevHistogram = prevHist,
      macdTrend = macdTrend,
      macdBullishCrossover = bullishCrossover,
      macdBearishCrossover = bearishCrossover,
      macdLineSeries = fullMacd.macdLine.subList(startIdx, fullMacd.macdLine.size),
      macdSignalSeries = fullMacd.signalLine.subList(startIdx, fullMacd.signalLine.size),
      macdHistogramSeries = fullMacd.histogram.subList(startIdx, fullMacd.histogram.size),
      bbUpper = bbUpper,
      bbMiddle = bbMiddle,
      bbLower = bbLower,
      bbPercentB = bbPercentB,
      bbWidthPct = bbWidthPct,
      isBbSqueeze = isBbSqueeze,
      bbBreakoutUpper = bbBreakoutUpper,
      bbBounceLower = bbBounceLower,
      compositeScore = compositeScore,
      signalBias = signalBias,
      isHighCostExchangePair = isHighCostPair,
      roundTripFeePct = roundTripFeePct,
    )
  }

  fun buildChartSeries(
    candles: List<OhlcvCandle>,
    chartTf: ChartTimeframe,
    livePrice: Double? = null,
  ): List<ChartPoint> {
    val syncedCandles = if (livePrice != null && livePrice > 0.0) {
      synchronizeCandlesWithLivePrice(candles, livePrice)
    } else {
      candles
    }
    if (syncedCandles.isEmpty()) return emptyList()
    val closes = syncedCandles.map { it.close }
    val ema9 = calculateEmaSeries(closes, 9)
    val ema21 = calculateEmaSeries(closes, 21)
    val ema200 = calculateEmaSeries(closes, 200)
    val bbSeries = calculateBollingerBandsSeries(closes, period = 20, stdDevMultiplier = 2.0)
    val rsiSeries = calculateRsiSeries(closes, period = 14)
    val macdSeries = calculateMacdSeries(closes)

    val pattern = when (chartTf) {
      ChartTimeframe.M15, ChartTimeframe.H1 -> "HH:mm"
      ChartTimeframe.H4, ChartTimeframe.D1 -> "dd/MM"
    }
    val sdf = SimpleDateFormat(pattern, Locale.US).apply {
      timeZone = TimeZone.getTimeZone("Asia/Jakarta")
    }

    val startIdx = max(0, syncedCandles.size - 48)
    return (startIdx until syncedCandles.size).map { idx ->
      val candle = syncedCandles[idx]
      val safeClose = candle.close.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
      val safeOpen = candle.open.takeIf { it.isFinite() && it > 0.0 } ?: safeClose
      val safeHigh = maxOf(candle.high.takeIf { it.isFinite() && it > 0.0 } ?: safeClose, safeOpen, safeClose)
      val safeLow = minOf(candle.low.takeIf { it.isFinite() && it > 0.0 } ?: safeClose, safeOpen, safeClose)
      val (rawBbU, rawBbM, rawBbL) = bbSeries[idx]
      val bbM = rawBbM.takeIf { it.isFinite() && it > 0.0 } ?: safeClose
      val bbU = rawBbU.takeIf { it.isFinite() && it > 0.0 } ?: safeClose
      val bbL = rawBbL.takeIf { it.isFinite() } ?: safeClose
      val bbSpan = (bbU - bbL).takeIf { it.isFinite() && it > 0.0 }
      val bbPercentB = if (bbSpan != null) {
        ((safeClose - bbL) / bbSpan).takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: 0.5
      } else {
        0.5
      }
      val bbWidthPct = if (bbM > 0.0) {
        (((bbU - bbL) / bbM) * 100.0).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
      } else {
        0.0
      }
      ChartPoint(
        label = sdf.format(Date(candle.timestampSec * 1000L)),
        price = safeClose,
        ema9 = ema9[idx].takeIf { it.isFinite() } ?: safeClose,
        ema21 = ema21[idx].takeIf { it.isFinite() } ?: safeClose,
        ema200 = ema200[idx].takeIf { it.isFinite() } ?: safeClose,
        bbUpper = bbU,
        bbMiddle = bbM,
        bbLower = bbL,
        volume = candle.volume.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        open = safeOpen,
        high = safeHigh,
        low = safeLow,
        rsi14 = rsiSeries.getOrElse(idx) { 50.0 }.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 50.0,
        macdLine = macdSeries.macdLine.getOrElse(idx) { 0.0 }.takeIf { it.isFinite() } ?: 0.0,
        macdSignal = macdSeries.signalLine.getOrElse(idx) { 0.0 }.takeIf { it.isFinite() } ?: 0.0,
        macdHist = macdSeries.histogram.getOrElse(idx) { 0.0 }.takeIf { it.isFinite() } ?: 0.0,
        bbPercentB = bbPercentB,
        bbWidthPct = bbWidthPct,
        timestampSec = candle.timestampSec,
      )
    }
  }

  fun buildMarketAnalysis(
    exchange: Exchange,
    symbol: String,
    ticker: LiveTickerSnapshot,
    selectedMacroTf: MacroTimeframe,
    selectedChartTf: ChartTimeframe,
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
    longTermCandles: Map<MacroTimeframe, List<OhlcvCandle>>,
    feeProfile: ExchangeFeeProfile = AppSettings().feeProfileFor(exchange, symbol),
    orderbookDepth: OrderbookDepthAnalysis? = null,
  ): MarketAnalysisState {
    val livePrice = ticker.lastPrice.takeIf { it.isFinite() && it > 0.0 }?.coerceAtLeast(1e-9) ?: 1e-9

    val nowSec = (ticker.fetchedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis()) / 1000L
    // Single Source of Truth synchronization with ratio validation & closed-candle protection
    val shortSyncResults = ShortTimeframe.entries.associateWith { tf ->
      synchronizeCandlesWithLivePriceValidated(
        candles = shortTermCandles[tf].orEmpty(),
        livePrice = livePrice,
        timeframeDurationSec = tf.durationSec,
        nowSec = nowSec,
      )
    }
    val longSyncResults = MacroTimeframe.entries.associateWith { tf ->
      synchronizeCandlesWithLivePriceValidated(
        candles = longTermCandles[tf].orEmpty(),
        livePrice = livePrice,
        timeframeDurationSec = tf.durationSec,
        nowSec = nowSec,
      )
    }
    val invalidSyncReason = shortSyncResults.values.firstOrNull { !it.isDataValid }?.invalidReasonId
      ?: longSyncResults.values.firstOrNull { !it.isDataValid }?.invalidReasonId
    val missingPresentShortTf = ShortTimeframe.entries.filter { tf ->
      shortTermCandles.containsKey(tf) && shortTermCandles[tf].orEmpty().isEmpty()
    }
    val d1Unavailable = longTermCandles[MacroTimeframe.D1].orEmpty().isEmpty()
    val missingTfReason = when {
      missingPresentShortTf.isNotEmpty() ->
        "Timeframe ${missingPresentShortTf.joinToString { it.key }} kosong — data tidak valid (fail-closed)."
      d1Unavailable ->
        "Data makro D1 tidak tersedia — entry BUY baru ditahan (fail-closed)."
      else -> null
    }
    val isDataValid = invalidSyncReason == null && missingTfReason == null

    val syncedShortCandles = shortSyncResults.mapValues { it.value.candles }
    val syncedLongCandles = longSyncResults.mapValues { it.value.candles }

    val shortTermMap = ShortTimeframe.entries.associateWith { tf ->
      computeShortTermMomentum(tf, syncedShortCandles[tf].orEmpty(), nowSec)
    }

    val longTermList = MacroTimeframe.entries.map { tf ->
      computeLongTermTrend(tf, syncedLongCandles[tf].orEmpty(), livePrice)
    }

    val selectedMacro = longTermList.firstOrNull { it.timeframe == selectedMacroTf } ?: longTermList.first()
    val avgShortScore = shortTermMap.values.map { it.score }.average()
    val macroScore = if (!selectedMacro.isDataAvailable) {
      0.0
    } else {
      when (selectedMacro.direction) {
        MacroDirection.UPTREND -> min(95.0, 50.0 + selectedMacro.adx14)
        MacroDirection.DOWNTREND -> -min(95.0, 50.0 + selectedMacro.adx14)
        MacroDirection.RANGING -> when {
          selectedMacro.adx14 >= 14.0 && selectedMacro.isAboveEma200 && selectedMacro.isGoldenCross -> 18.0
          selectedMacro.adx14 >= 14.0 && !selectedMacro.isAboveEma200 && !selectedMacro.isGoldenCross -> -18.0
          else -> 0.0
        }
      }
    }

    // 40% short-term momentum + 60% selected long-term trend
    val confluenceScore = (avgShortScore * 0.40 + macroScore * 0.60).roundToInt().coerceIn(-100, 100)

    val verdict = when {
      confluenceScore >= 50 && selectedMacro.direction == MacroDirection.UPTREND -> MarketVerdict.STRONG_BULLISH
      confluenceScore >= 20 -> MarketVerdict.BULLISH_BIAS
      selectedMacro.direction == MacroDirection.DOWNTREND && avgShortScore > 15.0 -> MarketVerdict.RELIEF_RALLY
      confluenceScore <= -25 -> MarketVerdict.BEARISH_TREND
      else -> MarketVerdict.SIDEWAYS
    }

    val m15 = shortTermMap[ShortTimeframe.M15]
    val rsiStr = formatDecimal(m15?.rsi14 ?: 50.0, 1)
    val adxStr = formatDecimal(selectedMacro.adx14, 1)
    val tfLabel = selectedMacro.timeframe.label

    val summaryId = when (verdict) {
      MarketVerdict.STRONG_BULLISH ->
        "Momentum jangka pendek $symbol (${exchange.displayName}) searah penuh dengan tren naik $tfLabel (Konfluensi +$confluenceScore). RSI 15m di $rsiStr dan ADX $adxStr menandakan tekanan beli valid, bukan sekadar noise."
      MarketVerdict.BULLISH_BIAS ->
        "Bias beli intraday pada $symbol mulai menguat (RSI 15m $rsiStr) dengan dukungan struktur $tfLabel. Pantau lonjakan volume >1.3x untuk konfirmasi breakout lanjutan."
      MarketVerdict.RELIEF_RALLY ->
        "Kenaikan jangka pendek pada $symbol berlawanan dengan tren turun makro $tfLabel di bawah EMA 200. Pergerakan ini cenderung relief rally sementara sehingga bot menahan entry."
      MarketVerdict.BEARISH_TREND ->
        "Tekanan jual di kerangka 5m–60m selaras dengan tren turun $tfLabel (ADX $adxStr). Disarankan menunggu harga merebut kembali resistance terdekat sebelum membuka posisi long."
      MarketVerdict.SIDEWAYS ->
        "Pergerakan $symbol berada di fase konsolidasi dengan ADX $tfLabel sebesar $adxStr (tren lemah). Fluktuasi jangka pendek saat ini masih berupa noise rentang datar."
    }

    val chartSeries = mapOf(
      ChartTimeframe.M15 to buildChartSeries(syncedShortCandles[ShortTimeframe.M15].orEmpty(), ChartTimeframe.M15, livePrice),
      ChartTimeframe.H1 to buildChartSeries(syncedShortCandles[ShortTimeframe.M60].orEmpty(), ChartTimeframe.H1, livePrice),
      ChartTimeframe.H4 to buildChartSeries(syncedLongCandles[MacroTimeframe.H4].orEmpty(), ChartTimeframe.H4, livePrice),
      ChartTimeframe.D1 to buildChartSeries(syncedLongCandles[MacroTimeframe.D1].orEmpty(), ChartTimeframe.D1, livePrice),
    )

    val prelimBreakdown = buildTechnicalBreakdown(
      symbol = symbol,
      price = livePrice,
      candles15m = syncedShortCandles[ShortTimeframe.M15].orEmpty(),
      candles1h = syncedShortCandles[ShortTimeframe.M60].orEmpty(),
      quoteCurrency = exchange.quoteCurrencyForPair(symbol),
    )

    val regime = classifyMarketRegime(
      verdict = verdict,
      confluenceScore = confluenceScore,
      selectedMacro = selectedMacro,
      breakdown = prelimBreakdown,
      livePrice = livePrice,
    )

    val opportunityPlan = buildOpportunityActionPlan(
      price = livePrice,
      confluenceScore = confluenceScore,
      regime = regime,
      shortTermMap = shortTermMap,
      selectedMacro = selectedMacro,
      breakdown = prelimBreakdown,
      feeProfile = feeProfile,
      candles15m = syncedShortCandles[ShortTimeframe.M15].orEmpty(),
      orderbookDepth = orderbookDepth,
    )

    val breakdown = prelimBreakdown.copy(
      buyScoreWeightSummary = "Skor Beli ${opportunityPlan.buyOpportunityPct}% (40% Momentum 5m–1H • 60% Tren ${selectedMacro.timeframe.label} • RSI ${rsiStr} • Vol ${formatDecimal(prelimBreakdown.volumeSpikeRatio, 2)}x)",
      sellScoreWeightSummary = "Tekanan Jual ${opportunityPlan.sellOpportunityPct}% (Jarak Res +${formatDecimal(prelimBreakdown.resistanceDistancePct, 2)}% • ATR ${formatDecimal(prelimBreakdown.atrPct, 2)}%)",
    )

    val marketMakerPlan = buildMarketMakerSpotPlan(
      livePrice = livePrice,
      verdict = verdict,
      selectedMacro = selectedMacro,
      breakdown = breakdown,
      feeProfile = feeProfile,
    )

    val multiTimeframeSetups = buildMultiTimeframeSetups(
      livePrice = livePrice,
      regime = regime,
      candles15m = syncedShortCandles[ShortTimeframe.M15].orEmpty(),
      candles1h = syncedShortCandles[ShortTimeframe.M60].orEmpty(),
      candles4h = syncedLongCandles[MacroTimeframe.H4].orEmpty(),
      candles1d = syncedLongCandles[MacroTimeframe.D1].orEmpty(),
      longTermList = longTermList,
      breakdown = breakdown,
      feeProfile = feeProfile,
      quoteCurrency = exchange.quoteCurrencyForPair(symbol),
    )

    val feeSpec = ExchangeFeeRegistry.officialSpecFor(exchange, symbol)
    val estimatedSlippagePct = ExchangeFeeRegistry.estimateExecutionSlippagePct(breakdown.atrPct, isMarketOrder = true)

    val rawBacktestRows = computeRollingStrategyBacktest(
      currentRegime = regime,
      candles15m = syncedShortCandles[ShortTimeframe.M15].orEmpty(),
      candles1h = syncedShortCandles[ShortTimeframe.M60].orEmpty(),
      candles1d = syncedLongCandles[MacroTimeframe.D1].orEmpty(),
      feeProfile = feeProfile,
      evalWindowBars = 1_000,
    )
    val preferredStrategyName = preferredAccuracyStrategyNameForRegime(regime)
    val (accuracyBadge, isHighRisk) = SignalLedgerEvaluator.buildPrimaryAccuracyBadge(
      rows = rawBacktestRows,
      preferredStrategyName = preferredStrategyName,
    )

    val strategicDetail = buildStrategicCoinSignalDetail(
      exchange = exchange,
      symbol = symbol,
      livePrice = livePrice,
      verdict = verdict,
      regime = regime,
      confluenceScore = confluenceScore,
      shortTermMap = shortTermMap,
      selectedMacro = selectedMacro,
      longTermList = longTermList,
      breakdown = breakdown,
      plan = opportunityPlan,
      quoteCurrency = exchange.quoteCurrencyForPair(symbol),
    )

    val selectedChartCandles = when (selectedChartTf) {
      ChartTimeframe.M15 -> syncedShortCandles[ShortTimeframe.M15].orEmpty()
      ChartTimeframe.H1 -> syncedShortCandles[ShortTimeframe.M60].orEmpty()
      ChartTimeframe.H4 -> syncedLongCandles[MacroTimeframe.H4].orEmpty()
      ChartTimeframe.D1 -> syncedLongCandles[MacroTimeframe.D1].orEmpty()
    }.ifEmpty { syncedShortCandles[ShortTimeframe.M15].orEmpty() }

    val momentumIndicators = computePairMomentumIndicators(
      exchange = exchange,
      symbol = symbol,
      timeframe = selectedChartTf,
      candles = selectedChartCandles,
      livePrice = livePrice,
      feeProfile = feeProfile,
    )

    val structural4h = evaluateStructural4h(
      exchange = exchange,
      symbol = symbol,
      candles4h = syncedLongCandles[MacroTimeframe.H4].orEmpty(),
      livePrice = livePrice,
      nowMs = ticker.fetchedAtMillis.takeIf { it > 0L } ?: System.currentTimeMillis(),
    )

    val smcStructure = MarketStructureAnalyzer(this).analyze(
      candles = syncedShortCandles[ShortTimeframe.M15].orEmpty(),
      includesLiveFormingCandle = true,
      timeframeDurationSec = ShortTimeframe.M15.durationSec,
      nowSec = nowSec,
    )

    return MarketAnalysisState(
      exchange = exchange,
      symbol = symbol,
      selectedMacroTf = selectedMacroTf,
      selectedChartTf = selectedChartTf,
      price = livePrice,
      high24h = ticker.high24h,
      low24h = ticker.low24h,
      change24h = ticker.change24hPct,
      latencyMs = ticker.latencyMs,
      isWebSocketLive = ticker.isWebSocketLive,
      verdict = verdict,
      confluenceScore = confluenceScore,
      summaryId = summaryId,
      opportunityPlan = opportunityPlan,
      marketMakerPlan = marketMakerPlan,
      technicalBreakdown = breakdown,
      chartSeriesByTf = chartSeries,
      shortTerm = shortTermMap,
      longTerm = longTermList,
      updatedAtMillis = ticker.fetchedAtMillis,
      marketRegime = regime,
      recommendedTradingStyle = regime.idealStyleId,
      multiTimeframeSetups = multiTimeframeSetups,
      feeSpec = feeSpec,
      estimatedSlippagePct = estimatedSlippagePct,
      strategyAccuracyRows = rawBacktestRows,
      primaryAccuracyBadge = accuracyBadge,
      isPrimaryStrategyHighRisk = isHighRisk,
      strategicDetail = strategicDetail,
      orderbookDepth = orderbookDepth,
      momentumIndicators = momentumIndicators,
      structural4h = structural4h,
      smcStructure = smcStructure,
      isDataValid = isDataValid,
      dataInvalidReasonId = invalidSyncReason ?: missingTfReason,
    )
  }

  fun buildStrategicCoinSignalDetail(
    exchange: Exchange,
    symbol: String,
    livePrice: Double,
    verdict: MarketVerdict,
    regime: MarketRegime,
    confluenceScore: Int,
    shortTermMap: Map<ShortTimeframe, ShortTermMomentum>,
    selectedMacro: LongTermTrend,
    longTermList: List<LongTermTrend>,
    breakdown: TechnicalBreakdown,
    plan: OpportunityActionPlan,
    quoteCurrency: String,
  ): StrategicCoinSignalDetail {
    val bullishShortCount = shortTermMap.values.count { it.direction == MomentumDirection.BULLISH }
    val bearishShortCount = shortTermMap.values.count { it.direction == MomentumDirection.BEARISH }
    val bullishMacroCount = longTermList.count { it.direction == MacroDirection.UPTREND }
    val bearishMacroCount = longTermList.count { it.direction == MacroDirection.DOWNTREND }
    val m15 = shortTermMap[ShortTimeframe.M15]
    val rsiStr = formatDecimal(breakdown.rsi14, 1)
    val adxStr = formatDecimal(selectedMacro.adx14, 1)
    val volStr = formatDecimal(breakdown.volumeSpikeRatio, 2)
    val atrStr = formatDecimal(breakdown.atrPct, 2)

    val signalDirectionHeadline = when (regime) {
      MarketRegime.STRONG_BULLISH ->
        "Arah Sinyal $symbol: NAIK TERKONFIRMASI (Bullish Dominan)"
      MarketRegime.WEAK_BULLISH ->
        "Arah Sinyal $symbol: BIAS NAIK TERKONTROL (Antri Pullback)"
      MarketRegime.SIDEWAYS_RANGING ->
        "Arah Sinyal $symbol: KONSOLIDASI DATAR (Beli Bawah, Jual Atas)"
      MarketRegime.BEARISH_CORRECTION ->
        if (verdict == MarketVerdict.RELIEF_RALLY) {
          "Arah Sinyal $symbol: RELIEF RALLY SEMENTARA (Waspada Counter-Trend)"
        } else {
          "Arah Sinyal $symbol: KOREKSI TURUN (Tunggu Support Kuat)"
        }
      MarketRegime.STRONG_DOWNTREND ->
        "Arah Sinyal $symbol: TEKANAN TURUN KUAT (Wait & See / Tahan Modal)"
    }

    val signalBiasStrength = "Konfluensi ${if (confluenceScore > 0) "+$confluenceScore" else confluenceScore} • Beli ${plan.buyOpportunityPct}% vs Jual ${plan.sellOpportunityPct}% • ADX ${selectedMacro.timeframe.label} $adxStr"

    val macroSummaryTokens = longTermList.joinToString(" · ") {
      val dirTag = when (it.direction) {
        MacroDirection.UPTREND -> "Naik"
        MacroDirection.DOWNTREND -> "Turun"
        MacroDirection.RANGING -> "Datar"
      }
      "${it.timeframe.label}: $dirTag"
    }
    val shortVsMacroAlignment = when {
      bullishShortCount >= 3 && bullishMacroCount >= 2 ->
        "Penyelarasan Kuat: $bullishShortCount/4 TF pendek bullish searah dengan $bullishMacroCount/3 tren makro ($macroSummaryTokens). Peluang kelanjutan tren tinggi."
      bullishShortCount >= 2 && bearishMacroCount >= 2 ->
        "Kontra-Tren Terdeteksi: $bullishShortCount/4 TF pendek memantul naik sementara $bearishMacroCount/3 tren makro masih turun ($macroSummaryTokens). Rawan bull trap jika volume tidak tembus >1.35x."
      bearishShortCount >= 3 && bearishMacroCount >= 2 ->
        "Penyelarasan Bearish: $bearishShortCount/4 TF pendek melemah sejalan tren makro ($macroSummaryTokens). Hindari menangkap pisau jatuh sebelum terbentuk support baru."
      else ->
        "Kombinasi Campuran: TF pendek ($bullishShortCount naik / $bearishShortCount turun) & Makro ($macroSummaryTokens). Fokus pada batas Support–Resistance terdekat."
    }

    val emaPosLabel = when {
      livePrice > breakdown.ema9 && breakdown.ema9 > breakdown.ema21 && livePrice > breakdown.ema50 ->
        "harga berada di atas EMA 9/21/50 (struktur tren sehat)"
      livePrice < breakdown.ema21 && livePrice < breakdown.ema50 ->
        "harga tertekan di bawah EMA 21 & EMA 50 (tekanan jual masih mendominasi)"
      else ->
        "harga bergerak di sekitar EMA 21 (${CurrencyFormatter.formatPrice(breakdown.ema21, quoteCurrency)})"
    }
    val m15DirLabel = when (m15?.direction) {
      MomentumDirection.BULLISH -> "Bullish"
      MomentumDirection.BEARISH -> "Bearish"
      MomentumDirection.NEUTRAL, null -> "Netral"
    }
    val trendStructureNarrative =
      "Pada $symbol (${exchange.displayName}), $emaPosLabel. RSI 15m di $rsiStr ($m15DirLabel), MACD berstatus ${breakdown.macdStatusBadge}, Bollinger Band ${breakdown.bbStatusBadge} (lebar ${formatDecimal(breakdown.bbWidthPct, 2)}%), ATR volatilitas $atrStr%, dan rasio volume ${volStr}x rata-rata."

    val recommendedStrategyTitle = when (regime) {
      MarketRegime.STRONG_BULLISH ->
        "Strategi 1: Momentum Impulse (${plan.recommendedTimeframe.key.uppercase()}) — Ikuti Arus Naik"
      MarketRegime.WEAK_BULLISH ->
        "Strategi 2: EMA Pullback Trend (15m) — Antri Limit di Diskon Support"
      MarketRegime.SIDEWAYS_RANGING ->
        "Strategi 3: Support Bounce / Range Grid — Beli Support, Jual Resistance"
      MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND ->
        "Strategi 4: Defensif Kapitulasi & Wait-and-See (Lindungi Modal)"
    }

    val entryFmt = CurrencyFormatter.formatPrice(plan.buyPullbackPrice, quoteCurrency)
    val tpFmt = CurrencyFormatter.formatPrice(plan.targetTakeProfitPrice, quoteCurrency)
    val bepFmt = CurrencyFormatter.formatPrice(plan.breakevenPrice, quoteCurrency)
    val slFmt = CurrencyFormatter.formatPrice(plan.stopLossPrice, quoteCurrency)
    val entryDiscountPct = if (livePrice > 0.0) ((livePrice - plan.buyPullbackPrice) / livePrice) * 100.0 else 0.0

    val primaryEntryPlanNarrative = if (plan.isNoTradeZone) {
      "Mode Kunci Keamanan Aktif: Bot menahan beli agresif. Jika ingin memantau pembalikan $symbol, area antri aman di Support bawah sekitar $entryFmt (-${formatDecimal(entryDiscountPct, 2)}%), dengan batas impas BEP $bepFmt, target jual minimal $tpFmt (+${formatDecimal(plan.netProfitAfterFeePct, 2)}% Net), dan Cut-Loss ketat di $slFmt."
    } else {
      "Antri Beli (Limit Pullback) di $entryFmt (-${formatDecimal(entryDiscountPct, 2)}% dari harga live) • Harga Impas (BEP) setelah seluruh fee/pajak ${exchange.displayName}: $bepFmt • Target Jual TP: $tpFmt (Laba Bersih +${formatDecimal(plan.netProfitAfterFeePct, 2)}% • R:R 1:${formatDecimal(plan.riskRewardRatio, 2)})."
    }

    val boEntryFmt = CurrencyFormatter.formatPrice(plan.buyBreakoutPrice, quoteCurrency)
    val boTpFmt = CurrencyFormatter.formatPrice(plan.breakoutTpPrice, quoteCurrency)
    val boSlFmt = CurrencyFormatter.formatPrice(plan.breakoutSlPrice, quoteCurrency)
    val resFmt = CurrencyFormatter.formatPrice(breakdown.nearestResistance, quoteCurrency)
    val supFmt = CurrencyFormatter.formatPrice(breakdown.nearestSupport, quoteCurrency)

    val breakoutTriggerNarrative =
      "Skenario Bullish Lanjutan: Baru valid entry momentum jika candle $symbol menembus & bertahan di atas Resistance $resFmt (Area konfirmasi $boEntryFmt) disertai lonjakan volume >= 1.35x, menuju Target Breakout $boTpFmt (Net +${formatDecimal(plan.breakoutNetProfitPct, 2)}%, SL $boSlFmt)."

    val riskInvalidationNarrative =
      "Skenario Risiko & Pembatalan: Sinyal beli batal jika candle tutup di bawah Support terdekat $supFmt (-${formatDecimal(breakdown.supportDistancePct, 2)}%) atau menyentuh Cut-Loss $slFmt (-${formatDecimal(plan.stopLossPct, 2)}%). Disiplin batasi risiko agar modal tidak tersangkut saat penurunan berlanjut."

    return StrategicCoinSignalDetail(
      signalDirectionHeadline = signalDirectionHeadline,
      signalBiasStrength = signalBiasStrength,
      shortVsMacroAlignment = shortVsMacroAlignment,
      trendStructureNarrative = trendStructureNarrative,
      recommendedStrategyTitle = recommendedStrategyTitle,
      primaryEntryPlanNarrative = primaryEntryPlanNarrative,
      breakoutTriggerNarrative = breakoutTriggerNarrative,
      riskInvalidationNarrative = riskInvalidationNarrative,
    )
  }

  fun classifyMarketRegime(
    verdict: MarketVerdict,
    confluenceScore: Int,
    selectedMacro: LongTermTrend,
    breakdown: TechnicalBreakdown,
    livePrice: Double,
  ): MarketRegime {
    return when {
      confluenceScore >= 45 && selectedMacro.direction == MacroDirection.UPTREND && livePrice >= breakdown.ema21 ->
        MarketRegime.STRONG_BULLISH
      confluenceScore >= 15 || (selectedMacro.direction == MacroDirection.UPTREND && confluenceScore > -10) ->
        MarketRegime.WEAK_BULLISH
      confluenceScore <= -45 && selectedMacro.direction == MacroDirection.DOWNTREND && livePrice < breakdown.ema50 ->
        MarketRegime.STRONG_DOWNTREND
      confluenceScore <= -12 || verdict == MarketVerdict.BEARISH_TREND || verdict == MarketVerdict.RELIEF_RALLY ->
        MarketRegime.BEARISH_CORRECTION
      else -> MarketRegime.SIDEWAYS_RANGING
    }
  }

  private fun buildTechnicalBreakdown(
    symbol: String,
    price: Double,
    candles15m: List<OhlcvCandle>,
    candles1h: List<OhlcvCandle>,
    quoteCurrency: String,
  ): TechnicalBreakdown {
    val activeCandles = candles15m.ifEmpty { candles1h }
    val closes15 = activeCandles.map { it.close }.ifEmpty { listOf(price) }
    val closes1h = candles1h.map { it.close }.ifEmpty { closes15 }

    val ema9Series = calculateEmaSeries(closes15, 9)
    val ema21Series = calculateEmaSeries(closes15, 21)
    val ema50 = calculateEmaSeries(closes1h, 50).last()
    val ema200 = calculateEmaSeries(closes1h, 200).last()
    val ema9 = ema9Series.last()
    val ema21 = ema21Series.last()

    val emaStatusBadge = when {
      price > ema9 && ema9 > ema21 && price > ema50 -> "BULLISH ALIGNMENT"
      ema50 >= ema200 && ema9 > ema21 && price >= ema21 -> "GOLDEN CROSS"
      price >= ema21 * 0.996 && price <= ema21 * 1.006 -> "PULLBACK EMA 21"
      else -> "BEARISH"
    }
    val emaExplanation = when (emaStatusBadge) {
      "BULLISH ALIGNMENT" ->
        "Harga $symbol berada di atas EMA 9, EMA 21 (15m), dan EMA 50 (1H). Struktur tren naik sehat untuk entry searah momentum."
      "GOLDEN CROSS" ->
        "EMA 50 melintas di atas EMA 200 (1H) dengan dukungan tren pendek yang positif."
      "PULLBACK EMA 21" ->
        "Harga sedang menguji area support dinamis EMA 21 (15m). Ideal menunggu pantulan candle hijau sebagai konfirmasi beli."
      else ->
        "Harga tertahan di bawah rata-rata EMA pendek. Tunggu penutupan di atas EMA 21 sebelum entry agresif."
    }

    val bbSeries = calculateBollingerBandsSeries(closes15, 20, 2.0)
    val (bbUpper, bbMiddle, bbLower) = bbSeries.lastOrNull() ?: Triple(price * 1.02, price, price * 0.98)
    val bbWidthPct = if (bbMiddle > 0.0) ((bbUpper - bbLower) / bbMiddle) * 100.0 else 2.0
    val bbPosRatio = if (bbUpper > bbLower) ((price - bbLower) / (bbUpper - bbLower)).coerceIn(0.0, 1.0) else 0.5
    val bbStatusBadge = when {
      bbWidthPct <= 1.6 -> "BB SQUEEZE - SIAP BREAKOUT"
      bbPosRatio <= 0.22 -> "MANTUL LOWER BAND"
      bbPosRatio >= 0.80 -> "MENDEKATI UPPER BAND"
      else -> "NORMAL"
    }
    val bbExplanation = when (bbStatusBadge) {
      "BB SQUEEZE - SIAP BREAKOUT" ->
        "Lebar pita Bollinger menyempit (${formatDecimal(bbWidthPct, 2)}%), menandakan kompresi volatilitas menjelang pergerakan eksplosif."
      "MANTUL LOWER BAND" ->
        "Harga menyentuh pita bawah (${CurrencyFormatter.formatPrice(bbLower, quoteCurrency)}). Peluang pantulan teknikal menuju Middle Band."
      "MENDEKATI UPPER BAND" ->
        "Harga mendekati batas atas (${CurrencyFormatter.formatPrice(bbUpper, quoteCurrency)}). Waspadai aksi ambil untung jangka pendek."
      else ->
        "Harga bergerak wajar di antara Lower dan Upper Band tanpa kejenuhan ekstrem."
    }

    val rsi14 = calculateRsi14(closes15, 14)
    val rsiStatusBadge = when {
      rsi14 <= 33.0 -> "OVERSOLD - PELUANG PANTULAN"
      rsi14 >= 68.0 -> "OVERBOUGHT - RAWAN JUAL"
      else -> "MOMENTUM SEHAT"
    }
    val rsiExplanation = when (rsiStatusBadge) {
      "OVERSOLD - PELUANG PANTULAN" ->
        "RSI (14) berada di zona jenuh jual (${formatDecimal(rsi14, 1)}). Potensi technical rebound tinggi di area support."
      "OVERBOUGHT - RAWAN JUAL" ->
        "RSI (14) sudah jenuh beli (${formatDecimal(rsi14, 1)}). Hindari mengejar harga di puncak, tunggu koreksi sehat."
      else ->
        "RSI (14) di angka ${formatDecimal(rsi14, 1)} menunjukkan kekuatan beli-jual berimbang dengan ruang kenaikan masih terbuka."
    }

    val macd = calculateMacdDetails(closes15)
    val crossedUp = macd.prevMacdLine <= macd.prevSignalLine && macd.macdLine > macd.signalLine
    val macdStatusBadge = when {
      crossedUp || (macd.macdLine > macd.signalLine && macd.hist > 0 && macd.hist >= macd.prevHist) -> "BULLISH CROSSOVER"
      macd.hist > macd.prevHist -> "HISTOGRAM MENANJAK"
      else -> "BEARISH MOMENTUM"
    }
    val macdExplanation = when (macdStatusBadge) {
      "BULLISH CROSSOVER" ->
        "Garis MACD memotong ke atas garis Signal dengan histogram positif — konfirmasi dorongan beli baru."
      "HISTOGRAM MENANJAK" ->
        "Histogram MACD mulai menguat dari area bawah, menandakan tekanan jual berkurang."
      else ->
        "Histogram MACD masih melemah di bawah garis Signal, menandakan tekanan jual belum mereda."
    }

    val srCandles = candles1h.ifEmpty { activeCandles }
    val (rawSupport, rawResistance) = calculateSupportResistance(srCandles, lookback = 30)
    val safePrice = price.coerceAtLeast(1e-9)
    val atr14 = calculateAtr14(activeCandles, 14).coerceAtLeast(safePrice * 0.003)
    val atrPct = ((atr14 / safePrice) * 100.0).coerceIn(0.25, 12.0)

    val safeSupport = if (rawSupport > 0.0 && rawSupport < safePrice) rawSupport else (safePrice - atr14 * 1.4).coerceAtLeast(1e-9)
    val safeResistance = if (rawResistance > safePrice) rawResistance else (safePrice + atr14 * 1.8)
    val supportDistPct = (((safePrice - safeSupport) / safePrice) * 100.0).coerceAtLeast(0.0)
    val resistanceDistPct = (((safeResistance - safePrice) / safePrice) * 100.0).coerceAtLeast(0.0)

    val volSpike = calculateVolumeSpike(activeCandles)
    val srExplanation = if (volSpike >= 1.35) {
      "Lonjakan volume ${formatDecimal(volSpike, 2)}x rata-rata memperkuat validitas area Support ${CurrencyFormatter.formatPrice(safeSupport, quoteCurrency)} (-${formatDecimal(supportDistPct, 2)}%) & Resistance ${CurrencyFormatter.formatPrice(safeResistance, quoteCurrency)} (+${formatDecimal(resistanceDistPct, 2)}%)."
    } else {
      "Volume ${formatDecimal(volSpike, 2)}x normal (ATR ${formatDecimal(atrPct, 2)}%). Pantau pantulan di Support ${CurrencyFormatter.formatPrice(safeSupport, quoteCurrency)} atau breakout Resistance ${CurrencyFormatter.formatPrice(safeResistance, quoteCurrency)}."
    }

    return TechnicalBreakdown(
      emaStatusBadge = emaStatusBadge,
      ema9 = ema9,
      ema21 = ema21,
      ema50 = ema50,
      ema200 = ema200,
      emaExplanationId = emaExplanation,
      bbStatusBadge = bbStatusBadge,
      bbUpper = bbUpper,
      bbMiddle = bbMiddle,
      bbLower = bbLower,
      bbWidthPct = bbWidthPct,
      bbExplanationId = bbExplanation,
      rsiStatusBadge = rsiStatusBadge,
      rsi14 = rsi14,
      rsiExplanationId = rsiExplanation,
      macdStatusBadge = macdStatusBadge,
      macdLine = macd.macdLine,
      macdSignal = macd.signalLine,
      macdHist = macd.hist,
      macdExplanationId = macdExplanation,
      nearestSupport = safeSupport,
      nearestResistance = safeResistance,
      volumeSpikeRatio = volSpike,
      srVolumeExplanationId = srExplanation,
      atr14 = atr14,
      atrPct = atrPct,
      supportDistancePct = supportDistPct,
      resistanceDistancePct = resistanceDistPct,
    )
  }

  private fun computeExactBreakeven(entryPrice: Double, feeProfile: ExchangeFeeProfile): Double {
    val safeEntry = entryPrice.coerceAtLeast(1e-9)
    val buyCost = (feeProfile.entryCostPct / 100.0).coerceIn(0.0, 0.25)
    val sellCost = (feeProfile.exitCostPct / 100.0).coerceIn(0.0, 0.25)
    val denom = (1.0 - buyCost) * (1.0 - sellCost)
    return if (denom > 0.0) {
      safeEntry / denom
    } else {
      safeEntry * (1.0 + feeProfile.totalRoundTripPct / 100.0)
    }
  }

  private fun computeNetProfitPct(
    entryPrice: Double,
    sellPrice: Double,
    feeProfile: ExchangeFeeProfile,
  ): Double {
    val safeEntry = entryPrice.coerceAtLeast(1e-9)
    val buyCost = (feeProfile.entryCostPct / 100.0).coerceIn(0.0, 0.25)
    val sellCost = (feeProfile.exitCostPct / 100.0).coerceIn(0.0, 0.25)
    val netFactor = (sellPrice / safeEntry) * (1.0 - buyCost) * (1.0 - sellCost)
    return (netFactor - 1.0) * 100.0
  }

  fun analyzeOrderbookDepth(
    bids: List<Pair<Double, Double>>,
    asks: List<Pair<Double, Double>>,
    exchange: Exchange,
    symbol: String,
    feeProfile: ExchangeFeeProfile = AppSettings().feeProfileFor(exchange, symbol),
    fetchedAtMillis: Long = System.currentTimeMillis(),
  ): OrderbookDepthAnalysis? {
    val cleanBids = bids
      .filter { (p, q) -> p.isFinite() && q.isFinite() && p > 0.0 && q > 0.0 }
      .sortedByDescending { it.first }
      .take(20)
    val cleanAsks = asks
      .filter { (p, q) -> p.isFinite() && q.isFinite() && p > 0.0 && q > 0.0 }
      .sortedBy { it.first }
      .take(20)

    if (cleanBids.isEmpty() || cleanAsks.isEmpty()) return null

    val bestBid = cleanBids.first().first
    val bestAsk = cleanAsks.first().first
    val mid = (bestBid + bestAsk) / 2.0
    val spreadPct = if (mid > 0.0 && bestAsk >= bestBid) ((bestAsk - bestBid) / mid) * 100.0 else 0.0

    val bidNotionalLevels = cleanBids.map { (p, q) -> p * q }
    val askNotionalLevels = cleanAsks.map { (p, q) -> p * q }
    val bidDepthQuote = bidNotionalLevels.sum()
    val askDepthQuote = askNotionalLevels.sum()
    val bidAskRatio = if (askDepthQuote > 0.0) {
      (bidDepthQuote / askDepthQuote).coerceIn(0.05, 20.0)
    } else {
      10.0
    }

    val avgBidLevel = bidDepthQuote / cleanBids.size.coerceAtLeast(1)
    val maxSingleBid = bidNotionalLevels.maxOrNull() ?: 0.0
    val top5BidQuote = bidNotionalLevels.take(5).sum()

    val avgAskLevel = askDepthQuote / cleanAsks.size.coerceAtLeast(1)
    val outerAskLevels = askNotionalLevels.drop(5)
    val maxOuterAsk = outerAskLevels.maxOrNull() ?: 0.0

    val hasBuyWall = maxSingleBid >= avgBidLevel * 2.8 && bidAskRatio >= 1.25
    val hasAbsorption = bidAskRatio >= 1.35 && bidDepthQuote > 0.0 && top5BidQuote >= bidDepthQuote * 0.42
    val hasSpoofingRisk = (maxOuterAsk >= avgAskLevel * 4.5 && spreadPct > 0.25) ||
      (askDepthQuote > bidDepthQuote * 3.2 && maxSingleBid >= avgBidLevel * 3.5)

    val maxSafeSpreadPct = maxOf(0.35, feeProfile.totalRoundTripPct * 0.85)
    val isSpreadSafe = spreadPct <= maxSafeSpreadPct

    val guardReason = when {
      !isSpreadSafe ->
        "Spread Guard AKTIF: selisih Bid-Ask ${formatDecimal(spreadPct, 2)}% melebihi ambang aman ${formatDecimal(maxSafeSpreadPct, 2)}%. Order Market Taker diblokir agar margin tidak langsung tergerus."
      hasSpoofingRisk ->
        "Spread ${formatDecimal(spreadPct, 2)}% aman, namun terdeteksi anomali dinding likuiditas luar (waspada spoofing — utamakan Limit Order)."
      hasBuyWall && hasAbsorption ->
        "Spread ketat ${formatDecimal(spreadPct, 2)}% · Tembok beli & penyerapan Bid kuat (${formatDecimal(bidAskRatio, 2)}x Ask)."
      hasBuyWall ->
        "Spread ${formatDecimal(spreadPct, 2)}% aman · Tembok beli aktif (Bid/Ask ${formatDecimal(bidAskRatio, 2)}x)."
      else ->
        "Spread ${formatDecimal(spreadPct, 2)}% aman · Rasio Bid/Ask ${formatDecimal(bidAskRatio, 2)}x (20 level)."
    }

    return OrderbookDepthAnalysis(
      exchange = exchange,
      symbol = symbol,
      bestBid = bestBid,
      bestAsk = bestAsk,
      spreadPct = spreadPct,
      bidDepthQuote = bidDepthQuote,
      askDepthQuote = askDepthQuote,
      bidAskRatio = bidAskRatio,
      hasBuyWall = hasBuyWall,
      hasAbsorption = hasAbsorption,
      hasSpoofingRisk = hasSpoofingRisk,
      isSpreadSafe = isSpreadSafe,
      guardReasonId = guardReason,
      levelsAnalyzed = maxOf(cleanBids.size, cleanAsks.size),
      fetchedAtMillis = fetchedAtMillis,
    )
  }

  fun detectBullishRsiDivergence(
    candles: List<OhlcvCandle>,
    timeframeDurationSec: Long = 0L,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): Boolean {
    val closed = MarketStructureAnalyzer(this).closedSlice(
      candles = candles,
      includesLiveFormingCandle = true,
      timeframeDurationSec = timeframeDurationSec,
      nowSec = nowSec,
    )
    return detectBullishRsiDivergenceClosed(closed)
  }

  private fun detectBullishRsiDivergenceClosed(closed: List<OhlcvCandle>): Boolean {
    if (closed.size < 22) return false
    val closes = closed.map { it.close }
    val rsiSeries = calculateRsiSeries(closes, 14)
    val n = closed.size
    val recentStart = max(14, n - 6)
    val earlierEnd = recentStart - 1
    val earlierStart = max(14, earlierEnd - 12)
    if (earlierStart >= earlierEnd) return false

    var recentLowIdx = recentStart
    for (i in (recentStart + 1) until n) {
      if (closed[i].low < closed[recentLowIdx].low) recentLowIdx = i
    }
    var earlierLowIdx = earlierStart
    for (i in (earlierStart + 1)..earlierEnd) {
      if (closed[i].low < closed[earlierLowIdx].low) earlierLowIdx = i
    }
    val lowerOrEqualLow = closed[recentLowIdx].low <= closed[earlierLowIdx].low * 1.003
    val higherRsi = rsiSeries[recentLowIdx] >= rsiSeries[earlierLowIdx] + 2.5
    return lowerOrEqualLow && higherRsi
  }

  fun hasBullishReversalConfirmation(
    analysis: MarketAnalysisState,
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): Boolean {
    if (analysis.structural4h?.classification == Structural4hClassification.FALSE_BREAKDOWN_SPRING) {
      return true
    }
    val smcAnalyzer = MarketStructureAnalyzer(this)
    val closedM15 = smcAnalyzer.closedSlice(
      candles = shortTermCandles[ShortTimeframe.M15].orEmpty(),
      includesLiveFormingCandle = true,
      timeframeDurationSec = ShortTimeframe.M15.durationSec,
      nowSec = nowSec,
    )
    val closedM60 = smcAnalyzer.closedSlice(
      candles = shortTermCandles[ShortTimeframe.M60].orEmpty(),
      includesLiveFormingCandle = true,
      timeframeDurationSec = ShortTimeframe.M60.durationSec,
      nowSec = nowSec,
    )
    if (detectBullishRsiDivergenceClosed(closedM15) || detectBullishRsiDivergenceClosed(closedM60)) {
      return true
    }
    val m15Closed = computeShortTermMomentum(ShortTimeframe.M15, closedM15, nowSec)
    val m60Closed = computeShortTermMomentum(ShortTimeframe.M60, closedM60, nowSec)
    return closedM15.isNotEmpty() &&
      closedM60.isNotEmpty() &&
      m15Closed.rsi14 <= 38.0 &&
      m15Closed.direction == MomentumDirection.BULLISH &&
      m60Closed.direction == MomentumDirection.BULLISH
  }

  internal fun buildOpportunityActionPlan(
    price: Double,
    confluenceScore: Int,
    regime: MarketRegime,
    shortTermMap: Map<ShortTimeframe, ShortTermMomentum>,
    selectedMacro: LongTermTrend,
    breakdown: TechnicalBreakdown,
    feeProfile: ExchangeFeeProfile,
    candles15m: List<OhlcvCandle> = emptyList(),
    orderbookDepth: OrderbookDepthAnalysis? = null,
  ): OpportunityActionPlan {
    val bestShort = shortTermMap.values.maxByOrNull { it.score }?.timeframe ?: ShortTimeframe.M15
    val safePrice = price.coerceAtLeast(1e-9)
    val isBearishRegime = regime == MarketRegime.BEARISH_CORRECTION || regime == MarketRegime.STRONG_DOWNTREND
    val resistanceDistPct = ((breakdown.nearestResistance - safePrice) / safePrice) * 100.0

    var rawBuyScore = ((confluenceScore + 100) / 2.0)
    if (breakdown.rsi14 in 42.0..66.0) rawBuyScore += 5.0
    else if (breakdown.rsi14 <= 34.0) rawBuyScore += 10.0
    else if (breakdown.rsi14 >= 75.0) rawBuyScore -= 14.0
    if (resistanceDistPct in 0.0..0.45 && breakdown.volumeSpikeRatio < 1.4 && breakdown.rsi14 > 58.0) {
      rawBuyScore -= 10.0
    }
    if (breakdown.macdStatusBadge != "BEARISH MOMENTUM") rawBuyScore += 5.0
    if (breakdown.volumeSpikeRatio >= 1.4 && confluenceScore > 0) rawBuyScore += 5.0

    val buyPct = rawBuyScore.roundToInt().coerceIn(8, 94)
    val sellPct = 100 - buyPct

    // 1. Directional Guardrail: Discount / Pullback Entry MUST ALWAYS be < live_price,
    // anchored strictly to Support / Lower BB / Swing Low (and ONLY EMA21/EMA9 if below live_price).
    val belowMarketAnchors = buildList {
      if (breakdown.nearestSupport < safePrice * 0.998) add(breakdown.nearestSupport * 1.002)
      if (breakdown.bbLower < safePrice * 0.998) add(breakdown.bbLower * 1.001)
      if (breakdown.ema21 < safePrice * 0.997) add(breakdown.ema21 * 0.999)
      if (!isBearishRegime && breakdown.ema9 < safePrice * 0.998) add(breakdown.ema9 * 0.999)
    }
    val atrPullbackFloor = (safePrice - max(breakdown.atr14 * 0.9, safePrice * 0.006)).coerceAtLeast(safePrice * 0.90)
    val rawPullback = if (isBearishRegime) {
      // In bearish/correction regimes never use overhead EMAs; pick deep support/BB lower below livePrice
      val deepCandidates = listOfNotNull(
        breakdown.nearestSupport.takeIf { it < safePrice * 0.995 }?.let { it * 1.002 },
        breakdown.bbLower.takeIf { it < safePrice * 0.995 }?.let { it * 1.001 },
        atrPullbackFloor,
      )
      (deepCandidates.maxOrNull() ?: atrPullbackFloor).coerceIn(safePrice * 0.88, safePrice * 0.994)
    } else {
      val chosen = belowMarketAnchors.maxOrNull() ?: atrPullbackFloor
      chosen.coerceIn(safePrice * 0.93, safePrice * 0.997)
    }
    val buyPullbackPrice = min(rawPullback, safePrice * 0.997)

    // 2. Stop-Loss MUST be strictly below buyPullbackPrice (Cut_Loss < Entry_Price)
    val supportBufferSl = min(breakdown.nearestSupport * 0.992, buyPullbackPrice - max(breakdown.atr14 * 0.95, buyPullbackPrice * 0.008))
    val stopLossPrice = supportBufferSl.coerceIn(buyPullbackPrice * 0.94, buyPullbackPrice * 0.991).coerceAtLeast(1e-9)
    val stopLossPct = (((buyPullbackPrice - stopLossPrice) / buyPullbackPrice) * 100.0).coerceAtLeast(0.50)

    // 3. Breakeven & Anti-Loss Minimum Net Profit (>= +0.50% scalping, >= +1.50% swing)
    val breakevenPrice = computeExactBreakeven(buyPullbackPrice, feeProfile)
    val minNetTargetPct = if (bestShort == ShortTimeframe.M60 || selectedMacro.timeframe != MacroTimeframe.H4) {
      if (bestShort == ShortTimeframe.M5 || bestShort == ShortTimeframe.M10) 0.50 else 0.75
    } else {
      1.50
    }
    val estimatedSlippagePct = ExchangeFeeRegistry.estimateExecutionSlippagePct(breakdown.atrPct, isMarketOrder = true)
    val buyCostRate = (feeProfile.entryCostPct / 100.0).coerceIn(0.0, 0.25)
    val sellCostRate = (feeProfile.exitCostPct / 100.0).coerceIn(0.0, 0.25)
    val slippageRate = (estimatedSlippagePct / 100.0).coerceIn(0.0, 0.05)

    // Loss-side full cost accounting: (Entry - SL) + entry fee/tax + SL exit fee/tax + SL market slippage
    val rawPriceRisk = (buyPullbackPrice - stopLossPrice).coerceAtLeast(buyPullbackPrice * 0.005)
    val lossSideCostAmount =
      (buyPullbackPrice * buyCostRate) +
        (stopLossPrice * sellCostRate) +
        (stopLossPrice * slippageRate)
    val riskAmount = rawPriceRisk + lossSideCostAmount
    val minTpForRr = breakevenPrice + riskAmount * 1.60
    val minTpForNetProfit = breakevenPrice * (1.0 + minNetTargetPct / 100.0)
    // Also ensure TP sits above livePrice so spot buyers never get TP <= livePrice
    val minTpAboveLive = safePrice * (1.0 + (feeProfile.totalRoundTripPct + minNetTargetPct) / 100.0)
    val structuralCeiling = if (regime == MarketRegime.STRONG_BULLISH || regime == MarketRegime.WEAK_BULLISH) {
      maxOf(
        breakdown.nearestResistance * 1.03,
        selectedMacro.resistance * 1.01,
        safePrice + breakdown.atr14 * 3.5,
        minTpAboveLive * 1.005,
        minTpForRr,
      )
    } else {
      // Non-bullish regimes cap realistic upside near overhead resistance/ATR; if R:R < 1.50, gatekeeper locks NO-TRADE ZONE
      maxOf(
        breakdown.nearestResistance * 1.005,
        selectedMacro.resistance * 1.002,
        safePrice + breakdown.atr14 * 1.6,
      )
    }

    val desiredTp = maxOf(minTpForRr, minTpForNetProfit, minTpAboveLive)
    val realisticTp = min(desiredTp, structuralCeiling)
    // Strictly enforce targetTakeProfitPrice > breakevenPrice and > safePrice (never Net_Profit <= 0)
    val targetTakeProfitPrice = maxOf(realisticTp, minTpForNetProfit, safePrice * 1.005)

    val takeProfitPct = (((targetTakeProfitPrice - buyPullbackPrice) / buyPullbackPrice) * 100.0)
    val netProfitAfterFeePct = computeNetProfitPct(buyPullbackPrice, targetTakeProfitPrice, feeProfile)
    val netRewardAmount = (targetTakeProfitPrice - breakevenPrice).coerceAtLeast(0.0)
    val riskRewardRatio = if (riskAmount > 0.0) netRewardAmount / riskAmount else 0.0

    // 4. Breakout Resistance Setup: TP_Breakout & SL_Breakout MUST be relative to buyBreakoutPrice
    val breakoutAnchor = max(breakdown.nearestResistance * 1.0015, safePrice * 1.005)
    val buyBreakoutPrice = breakoutAnchor.coerceAtMost(safePrice * 1.06)
    val breakoutBreakevenPrice = computeExactBreakeven(buyBreakoutPrice, feeProfile)
    val breakoutSlPrice = max(
      buyBreakoutPrice * 0.975,
      min(breakdown.nearestResistance * 0.992, buyBreakoutPrice - max(breakdown.atr14 * 0.85, buyBreakoutPrice * 0.009)),
    ).coerceAtMost(buyBreakoutPrice * 0.992).coerceAtLeast(1e-9)
    val rawBreakoutRisk = (buyBreakoutPrice - breakoutSlPrice).coerceAtLeast(buyBreakoutPrice * 0.008)
    val breakoutLossSideCost =
      (buyBreakoutPrice * buyCostRate) +
        (breakoutSlPrice * sellCostRate) +
        (breakoutSlPrice * slippageRate)
    val breakoutRisk = rawBreakoutRisk + breakoutLossSideCost
    val tacticalCap = buyBreakoutPrice + maxOf(breakoutRisk * 3.5, breakdown.atr14 * 6.0)
    val cappedMacroResistance = min(selectedMacro.resistance * 1.005, tacticalCap)
    val breakoutTpPrice = maxOf(
      breakoutBreakevenPrice * (1.0 + max(0.50, minNetTargetPct) / 100.0),
      breakoutBreakevenPrice + breakoutRisk * 1.65,
      cappedMacroResistance,
    )
    val breakoutNetProfitPct = computeNetProfitPct(buyBreakoutPrice, breakoutTpPrice, feeProfile)
    val breakoutRr = if (breakoutRisk > 0.0) (breakoutTpPrice - breakoutBreakevenPrice) / breakoutRisk else 0.0

    // 5. Hard Anti-Loss, Spread Guard, & Adaptive Capitulation Bounce Unlock
    val invariantsValid = stopLossPrice < buyPullbackPrice &&
      buyPullbackPrice < breakevenPrice &&
      breakevenPrice < targetTakeProfitPrice &&
      netProfitAfterFeePct >= 0.50 &&
      riskRewardRatio >= 1.50 &&
      breakoutSlPrice < buyBreakoutPrice &&
      buyBreakoutPrice < breakoutBreakevenPrice &&
      breakoutBreakevenPrice < breakoutTpPrice &&
      breakoutNetProfitPct >= 0.49 &&
      breakoutRr >= 1.50

    val spreadBlocked = orderbookDepth != null && !orderbookDepth.isSpreadSafe
    val hasBullishDiv = detectBullishRsiDivergence(candles15m)
    val capitulationBounceDetected = isBearishRegime &&
      breakdown.rsi14 <= 25.0 &&
      hasBullishDiv &&
      breakdown.volumeSpikeRatio >= 1.8 &&
      !spreadBlocked &&
      invariantsValid

    val severeDowntrendLock = regime == MarketRegime.STRONG_DOWNTREND && !capitulationBounceDetected
    val isNoTradeZone = !invariantsValid || severeDowntrendLock || spreadBlocked

    val noTradeReason = when {
      spreadBlocked ->
        orderbookDepth.guardReasonId
      severeDowntrendLock ->
        "Rezim Strong Downtrend aktif (${selectedMacro.timeframe.label} turun & MACD negatif). Modal dikunci demi keamanan — tunggu pembalikan tren atau kapitulasi support."
      riskRewardRatio < 1.50 ->
        "Risk/Reward saat ini ${formatDecimal(riskRewardRatio, 2)}x (< minimal 1 : 1.50). Setup tidak efisien setelah fee, pajak, & slippage."
      !invariantsValid ->
        "Struktur harga & biaya belum memenuhi syarat SL < Entry < BEP < TP."
      else -> ""
    }

    val effectiveBuyPct = if (capitulationBounceDetected) buyPct.coerceIn(42, 60) else buyPct
    val effectiveSellPct = 100 - effectiveBuyPct

    val headline = when {
      isNoTradeZone -> "WAIT & SEE / NO-TRADE ZONE"
      capitulationBounceDetected ->
        "CAPITULATION BOUNCE TERKONTROL (${bestShort.key.uppercase()})"
      effectiveBuyPct >= 62 -> "REKOMENDASI UTAMA: BELI PULLBACK (${bestShort.key.uppercase()})"
      effectiveBuyPct >= 48 -> "REKOMENDASI UTAMA: ANTRI LIMIT SUPPORT (${bestShort.key.uppercase()})"
      else -> "REKOMENDASI UTAMA: TUNGGU DISKON DI SUPPORT (${bestShort.key.uppercase()})"
    }

    return OpportunityActionPlan(
      buyOpportunityPct = effectiveBuyPct,
      sellOpportunityPct = effectiveSellPct,
      recommendedTimeframe = bestShort,
      primaryActionHeadline = headline,
      buyPullbackPrice = buyPullbackPrice,
      buyBreakoutPrice = buyBreakoutPrice,
      targetTakeProfitPrice = targetTakeProfitPrice,
      takeProfitPct = takeProfitPct,
      netProfitAfterFeePct = netProfitAfterFeePct,
      stopLossPrice = stopLossPrice,
      stopLossPct = stopLossPct,
      breakevenPrice = breakevenPrice,
      riskRewardRatio = riskRewardRatio,
      isNoTradeZone = isNoTradeZone,
      noTradeReasonId = noTradeReason,
      breakoutBreakevenPrice = breakoutBreakevenPrice,
      breakoutTpPrice = breakoutTpPrice,
      breakoutSlPrice = breakoutSlPrice,
      breakoutNetProfitPct = breakoutNetProfitPct,
      recommendedTradingStyle = if (capitulationBounceDetected) {
        "Capitulation Bounce Terkontrol (Porsi Kecil 25–50% • Divergensi RSI + Vol ≥ 1.8x)"
      } else {
        regime.idealStyleId
      },
      estimatedSlippagePct = estimatedSlippagePct,
      dipBounceGuide = buildBearishDipBounceGuide(
        livePrice = safePrice,
        selectedMacro = selectedMacro,
        breakdown = breakdown,
        feeProfile = feeProfile,
        orderbookDepth = orderbookDepth,
      ),
    )
  }

  private fun buildBearishDipBounceGuide(
    livePrice: Double,
    selectedMacro: LongTermTrend,
    breakdown: TechnicalBreakdown,
    feeProfile: ExchangeFeeProfile,
    orderbookDepth: OrderbookDepthAnalysis? = null,
  ): BearishDipBounceGuide {
    val safePrice = livePrice.coerceAtLeast(1e-9)
    val quote = feeProfile.exchange.quoteCurrency
    val atr = max(breakdown.atr14.takeIf { it.isFinite() && it > 0.0 } ?: (safePrice * 0.008), safePrice * 0.005)
    val support15m = breakdown.nearestSupport.takeIf { it.isFinite() && it > 0.0 } ?: (safePrice * 0.985)
    val bbLow = breakdown.bbLower.takeIf { it.isFinite() && it > 0.0 } ?: (safePrice * 0.98)

    // 1. Safe Dip Buy #1: nearest support / lower BB discount below live price
    val rawSafeDip = min(safePrice * 0.992, max(support15m * 0.999, bbLow * 0.998))
    val safeDipBuyPrice = rawSafeDip.coerceIn(safePrice * 0.88, safePrice * 0.992)
    val safeDipDiscountPct = (((safePrice - safeDipBuyPrice) / safePrice) * 100.0).coerceAtLeast(0.1)

    // 2. Breakdown Trigger: support breach threshold where selling pressure continues downward
    val rawBreakdownTrigger = min(support15m, safeDipBuyPrice) - max(atr * 0.45, safePrice * 0.005)
    val breakdownDropTriggerPrice = rawBreakdownTrigger.coerceIn(safePrice * 0.80, safeDipBuyPrice * 0.994)
    val breakdownDropPctFromLive = (((safePrice - breakdownDropTriggerPrice) / safePrice) * 100.0).coerceAtLeast(0.2)

    // 3. Projected Drop Floor: next structural macro support or ATR cascade floor if breakdown hits
    val macroFloor = selectedMacro.support.takeIf {
      it.isFinite() && it > 0.0 && it in (safePrice * 0.60)..(breakdownDropTriggerPrice * 0.992)
    }
    val atrDropFloor = breakdownDropTriggerPrice - max(atr * 1.85, safePrice * 0.022)
    val projectedDropFloorPrice = (macroFloor ?: atrDropFloor)
      .coerceIn(safePrice * 0.65, breakdownDropTriggerPrice * 0.985)
    val projectedDropPctFromLive = (((safePrice - projectedDropFloorPrice) / safePrice) * 100.0).coerceAtLeast(0.5)

    // 4. Deep Bounce Floor Buy #2: front-run institutional bounce zone slightly above projected drop floor (or best bid wall)
    val bestBidFloor = orderbookDepth?.bestBid?.takeIf {
      it.isFinite() && it in (projectedDropFloorPrice * 1.001)..(breakdownDropTriggerPrice * 0.997) && orderbookDepth.hasBuyWall
    }
    val deepFloorAnchor = bestBidFloor ?: (projectedDropFloorPrice * 1.004)
    val deepBounceMax = min(safeDipBuyPrice * 0.985, breakdownDropTriggerPrice * 0.996).coerceAtLeast(safePrice * 0.68)
    val deepBounceBuyPrice = deepFloorAnchor.coerceIn(safePrice * 0.68, deepBounceMax)
    val deepBounceDiscountPct = (((safePrice - deepBounceBuyPrice) / safePrice) * 100.0).coerceAtLeast(0.3)

    // 5. Bounce Target & Net Profit after exchange fees & taxes
    val bounceBep = computeExactBreakeven(deepBounceBuyPrice, feeProfile)
    val technicalBounceCeiling = min(
      safePrice * 1.01,
      maxOf(breakdown.ema21, breakdown.bbMiddle, safeDipBuyPrice * 1.018),
    )
    val bounceTargetPrice = maxOf(
      technicalBounceCeiling,
      bounceBep * 1.012,
    )
    val bounceNetGainPct = computeNetProfitPct(deepBounceBuyPrice, bounceTargetPrice, feeProfile).coerceAtLeast(0.5)

    val dip1Str = CurrencyFormatter.formatPrice(safeDipBuyPrice, quote)
    val dip2Str = CurrencyFormatter.formatPrice(deepBounceBuyPrice, quote)
    val brkStr = CurrencyFormatter.formatPrice(breakdownDropTriggerPrice, quote)
    val floorStr = CurrencyFormatter.formatPrice(projectedDropFloorPrice, quote)

    return BearishDipBounceGuide(
      safeDipBuyPrice = safeDipBuyPrice,
      safeDipDiscountPct = safeDipDiscountPct,
      deepBounceBuyPrice = deepBounceBuyPrice,
      deepBounceDiscountPct = deepBounceDiscountPct,
      breakdownDropTriggerPrice = breakdownDropTriggerPrice,
      breakdownDropPctFromLive = breakdownDropPctFromLive,
      projectedDropFloorPrice = projectedDropFloorPrice,
      projectedDropPctFromLive = projectedDropPctFromLive,
      bounceTargetPrice = bounceTargetPrice,
      bounceNetGainPct = bounceNetGainPct,
      capitalSplitNoteId = "Cicil pakai Limit Buy (Maker) bertahap: 30% di Titik Bawah #1 ($dip1Str) & 45% di Jaring Pantulan ($dip2Str); sisakan 25% kas cadangan.",
      breakdownWarningId = "Jika candle 15m/1H tutup jebol di bawah $brkStr (-${formatDecimal(breakdownDropPctFromLive, 2)}%), tekanan jual berpotensi lanjut turun menguji dasar $floorStr (-${formatDecimal(projectedDropPctFromLive, 2)}%).",
      bounceConfirmationTriggerId = "Peluang pantulan terkuat muncul di area $dip2Str – $floorStr bila RSI 15m ≤ 30, terbentuk sumbu ekor bawah / candle hijau dengan volume ≥ 1.5x.",
    )
  }

  fun buildMultiTimeframeSetups(
    livePrice: Double,
    regime: MarketRegime,
    candles15m: List<OhlcvCandle>,
    candles1h: List<OhlcvCandle>,
    candles4h: List<OhlcvCandle>,
    candles1d: List<OhlcvCandle>,
    longTermList: List<LongTermTrend>,
    breakdown: TechnicalBreakdown,
    feeProfile: ExchangeFeeProfile,
    quoteCurrency: String = feeProfile.exchange.quoteCurrency,
  ): List<MultiTimeframeSetup> {
    val safePrice = livePrice.coerceAtLeast(1e-9)
    val atr1h = calculateAtr14(candles1h.ifEmpty { candles15m }, 14).coerceAtLeast(safePrice * 0.004)
    val atr4h = calculateAtr14(candles4h.ifEmpty { candles1h }, 14).coerceAtLeast(atr1h * 1.5)
    val atr1d = calculateAtr14(candles1d.ifEmpty { candles4h }, 14).coerceAtLeast(atr4h * 1.8)
    val h4Trend = longTermList.firstOrNull { it.timeframe == MacroTimeframe.H4 }
    val d1Trend = longTermList.firstOrNull { it.timeframe == MacroTimeframe.D1 }

    fun makeSetup(
      horizon: ProjectionHorizon,
      rawEntry: Double,
      rawSl: Double,
      styleLabel: String,
      rationale: String,
      bullishNote: String = "",
      bearishNote: String = "",
    ): MultiTimeframeSetup {
      val entry = min(rawEntry, safePrice * 0.997).coerceAtLeast(safePrice * 0.78)
      val sl = rawSl.coerceIn(entry * 0.85, entry * 0.990).coerceAtLeast(1e-9)
      val bep = computeExactBreakeven(entry, feeProfile)
      val risk = (entry - sl).coerceAtLeast(entry * 0.006)
      val minNet = horizon.minRequiredNetProfitPct
      val tpMinNet = bep * (1.0 + minNet / 100.0)
      val tpMinRr = bep + risk * 1.60
      val tpAboveLive = safePrice * (1.0 + (feeProfile.totalRoundTripPct + minNet) / 100.0)
      val tp = maxOf(tpMinNet, tpMinRr, tpAboveLive)
      val grossTpPct = ((tp - entry) / entry) * 100.0
      val netPct = computeNetProfitPct(entry, tp, feeProfile)
      val slPct = ((entry - sl) / entry) * 100.0
      val rr = if (risk > 0.0) (tp - bep) / risk else 0.0
      val locked = regime == MarketRegime.STRONG_DOWNTREND ||
        !(sl < entry && entry < bep && bep < tp && netPct >= minNet && rr >= 1.50)

      return MultiTimeframeSetup(
        horizon = horizon,
        entryPrice = entry,
        breakevenPrice = bep,
        targetTakeProfitPrice = tp,
        grossTpPct = grossTpPct,
        netProfitAfterFeePct = netPct,
        stopLossPrice = sl,
        stopLossPct = slPct,
        riskRewardRatio = rr,
        tradingStyleLabel = if (locked) "WAIT & SEE / NO-TRADE ZONE" else styleLabel,
        isNoTradeZone = locked,
        rationaleId = if (locked) {
          "Setup ${horizon.labelId} ditahan karena tren turun kuat / R:R belum aman setelah fee."
        } else {
          rationale
        },
        bullishScenarioNote = bullishNote,
        bearishScenarioNote = bearishNote,
      )
    }

    val entry1h = max(breakdown.nearestSupport * 1.002, min(breakdown.bbLower * 1.001, safePrice - atr1h * 0.7))
    val sl1h = min(entry1h - atr1h * 0.9, breakdown.nearestSupport * 0.993)

    val h4Sup = h4Trend?.support ?: breakdown.nearestSupport
    val entry6h = max(h4Sup * 1.002, safePrice - atr4h * 0.65)
    val sl6h = min(entry6h - atr4h * 0.95, h4Sup * 0.990)

    val d1Sup = d1Trend?.support ?: h4Sup
    val entry24h = max(d1Sup * 1.003, safePrice - atr1d * 0.60)
    val sl24h = min(entry24h - atr1d * 0.90, d1Sup * 0.988)

    val entryFuture = max(d1Sup * 1.001, safePrice - atr1d * 0.95)
    val slFuture = min(entryFuture - atr1d * 1.25, d1Sup * 0.980)
    val d1Res = d1Trend?.resistance ?: breakdown.nearestResistance

    return listOf(
      makeSetup(
        horizon = ProjectionHorizon.H1,
        rawEntry = entry1h,
        rawSl = sl1h,
        styleLabel = "Scalping / Micro-Intraday (Min Net +0.50%)",
        rationale = "Entry Limit di area Support 15m/1H dengan Stop-Loss di bawah ATR (${formatDecimal(breakdown.atrPct, 2)}%).",
      ),
      makeSetup(
        horizon = ProjectionHorizon.H6,
        rawEntry = entry6h,
        rawSl = sl6h,
        styleLabel = "Intraday Swing 6 Jam (Min Net +1.50%)",
        rationale = "Memanfaatkan ayunan sesi 1H–4H di atas BEP + target laba bersih ≥ 1.50%.",
      ),
      makeSetup(
        horizon = ProjectionHorizon.H24,
        rawEntry = entry24h,
        rawSl = sl24h,
        styleLabel = "Daily Swing 24 Jam (Min Net +1.50%)",
        rationale = "Mengikuti struktur Support/Resistance 4H–1D dengan R:R ≥ 1 : 1.5.",
      ),
      makeSetup(
        horizon = ProjectionHorizon.FUTURE_3_7D,
        rawEntry = entryFuture,
        rawSl = slFuture,
        styleLabel = "Proyeksi 3–7 Hari (2 Arah)",
        rationale = "Rencana jangka pendek–menengah berbasis D1/W1 EMA 50/200 & ATR harian.",
        bullishNote = "Skenario Bullish: Jika tembus & bertahan di atas ${CurrencyFormatter.formatPrice(d1Res, quoteCurrency)}, lanjut swing menuju ekspansi +ATR mingguan.",
        bearishNote = "Skenario Bearish / DCA: Jika gagal tahan Support ${CurrencyFormatter.formatPrice(d1Sup, quoteCurrency)}, tahan dana & pantau akumulasi bertahap di area diskon bawah.",
      ),
    )
  }

  fun buildMarketMakerSpotPlan(
    livePrice: Double,
    verdict: MarketVerdict,
    selectedMacro: LongTermTrend,
    breakdown: TechnicalBreakdown,
    feeProfile: ExchangeFeeProfile,
  ): MarketMakerSpotPlan {
    val safePrice = livePrice.coerceAtLeast(1e-9)

    // Limit Buy 1: Aggressive bid slightly below live price / EMA 9
    val rawBuy1 = min(safePrice * 0.9965, max(breakdown.ema9 * 0.999, safePrice * 0.988))
    val buy1Price = rawBuy1.coerceIn(safePrice * 0.985, safePrice * 0.9975)

    // Limit Buy 2: Core pullback support (EMA 21 / 1H Support)
    val supportPullbackAnchor = max(breakdown.nearestSupport * 1.002, min(breakdown.ema21, breakdown.bbMiddle) * 0.998)
    val buy2Max = (buy1Price * 0.993).coerceAtLeast(safePrice * 0.93)
    val buy2Price = min(buy2Max, supportPullbackAnchor).coerceIn(safePrice * 0.93, buy2Max)

    // Limit Buy 3: Deep safety bid near Lower Bollinger Band / Support
    val deepSupportAnchor = min(breakdown.nearestSupport * 0.997, breakdown.bbLower * 1.001)
    val buy3Max = (buy2Price * 0.990).coerceAtLeast(safePrice * 0.86)
    val buy3Price = min(buy3Max, deepSupportAnchor).coerceIn(safePrice * 0.86, buy3Max)

    val invalidationStopPrice = (min(buy3Price, breakdown.nearestSupport) * 0.988).coerceAtLeast(1e-9)

    val buyZones = listOf(
      MarketMakerBuyZone(
        label = "Antri Beli 1 (Bid Terdekat)",
        subtitle = "Limit Buy di area EMA 9 / Bid tipis",
        price = buy1Price,
        discountFromLivePct = ((safePrice - buy1Price) / safePrice) * 100.0,
        allocationPct = 40,
        reason = "Cocok jika ingin cepat terisi tanpa kena biaya Taker & slippage.",
      ),
      MarketMakerBuyZone(
        label = "Antri Beli 2 (Pullback Ideal)",
        subtitle = "Limit Buy di Support / EMA 21",
        price = buy2Price,
        discountFromLivePct = ((safePrice - buy2Price) / safePrice) * 100.0,
        allocationPct = 40,
        reason = "Area koreksi sehat terkuat dengan rasio risk-reward terbaik.",
      ),
      MarketMakerBuyZone(
        label = "Antri Beli 3 (Jaring Bawah)",
        subtitle = "Limit Buy di Lower Bollinger Band",
        price = buy3Price,
        discountFromLivePct = ((safePrice - buy3Price) / safePrice) * 100.0,
        allocationPct = 20,
        reason = "Antisipasi ekor koreksi mendadak (flash wick) di area jenuh jual.",
      ),
    )

    val buySummaryNote = when (verdict) {
      MarketVerdict.STRONG_BULLISH, MarketVerdict.BULLISH_BIAS ->
        "Tren mendukung kenaikan. Pasang Limit Buy bertahap (40% / 40% / 20%) di buku Bid agar dapat fee Maker lebih hemat."
      MarketVerdict.BEARISH_TREND ->
        "Tren makro sedang melemah. Hindari beli agresif di atas, fokus pasang jaring Limit Buy di Antri Beli 2 & 3 saja."
      MarketVerdict.RELIEF_RALLY, MarketVerdict.SIDEWAYS ->
        "Pasar konsolidasi/pantulan sementara. Antri beli sabar di area Support (Beli 2 & 3) memberi margin aman lebih lebar."
    }

    val sellPlan = computeMarketMakerSellPlan(
      entryPrice = safePrice,
      livePrice = safePrice,
      verdict = verdict,
      selectedMacro = selectedMacro,
      breakdown = breakdown,
      feeProfile = feeProfile,
    )

    return MarketMakerSpotPlan(
      livePrice = safePrice,
      makerRoundTripPct = feeProfile.makerRoundTripPct,
      makerBuyCostPct = feeProfile.makerBuyCostPct,
      makerSellCostPct = feeProfile.makerSellCostPct,
      buyZones = buyZones,
      invalidationStopPrice = invalidationStopPrice,
      buySummaryNote = buySummaryNote,
      defaultSellReferencePrice = safePrice,
      breakEvenSellPrice = sellPlan.breakEvenPrice,
      sellTargets = sellPlan.targets,
      sellSummaryNote = sellPlan.note,
    )
  }

  data class ComputedSellPlan(
    val breakEvenPrice: Double,
    val targets: List<MarketMakerSellTarget>,
    val note: String,
  )

  fun computeMarketMakerSellPlan(
    entryPrice: Double,
    livePrice: Double,
    verdict: MarketVerdict,
    selectedMacro: LongTermTrend,
    breakdown: TechnicalBreakdown,
    feeProfile: ExchangeFeeProfile,
  ): ComputedSellPlan {
    val safeEntry = entryPrice.coerceAtLeast(1e-9)
    val buyCost = (feeProfile.makerBuyCostPct / 100.0).coerceIn(0.0, 0.25)
    val sellCost = (feeProfile.makerSellCostPct / 100.0).coerceIn(0.0, 0.25)

    // Exact break-even sell price covering Maker Buy Fee+PPN and Maker Sell Fee+PPh (Quote-Capital Spot exact)
    val makerDenom = ((1.0 - buyCost) * (1.0 - sellCost)).coerceAtLeast(1e-6)
    val breakEvenPrice = safeEntry / makerDenom
    val minTp1 = breakEvenPrice * 1.0065

    // TP 1: Fast / Conservative Limit Sell (40% position)
    val tp1Fallback = safeEntry * (1.0 + (feeProfile.makerRoundTripPct + 1.15) / 100.0)
    val tp1 = if (breakdown.nearestResistance > minTp1 && breakdown.nearestResistance <= safeEntry * 1.045) {
      max(minTp1, breakdown.nearestResistance * 0.997)
    } else {
      max(minTp1, tp1Fallback)
    }

    // TP 2: Ideal Resistance / Upper Bollinger Band (40% position)
    val resMainAnchor = max(breakdown.nearestResistance * 1.002, breakdown.bbUpper * 0.999)
    val tp2Fallback = safeEntry * (1.0 + (feeProfile.makerRoundTripPct + 2.45) / 100.0)
    val tp2 = if (resMainAnchor > tp1 * 1.010) {
      min(resMainAnchor, max(tp1 * 1.015, safeEntry * 1.10))
    } else {
      max(tp1 * 1.012, tp2Fallback)
    }

    // TP 3: Extended Swing / Macro Resistance (20% position)
    val macroResAnchor = selectedMacro.resistance * 0.996
    val tp3Fallback = safeEntry * (1.0 + (feeProfile.makerRoundTripPct + 4.20) / 100.0)
    val tp3 = if (macroResAnchor > tp2 * 1.015) {
      min(macroResAnchor, max(tp2 * 1.018, safeEntry * 1.18))
    } else {
      max(tp2 * 1.015, tp3Fallback)
    }

    fun buildTarget(
      label: String,
      subtitle: String,
      targetPrice: Double,
      allocationPct: Int,
      reason: String,
    ): MarketMakerSellTarget {
      val grossGainPct = ((targetPrice - safeEntry) / safeEntry) * 100.0
      val netFactor = (targetPrice / safeEntry) * (1.0 - buyCost) * (1.0 - sellCost)
      val netProfitPct = (netFactor - 1.0) * 100.0
      return MarketMakerSellTarget(
        label = label,
        subtitle = subtitle,
        price = targetPrice,
        grossGainPct = grossGainPct,
        netProfitPct = netProfitPct,
        allocationPct = allocationPct,
        reason = reason,
      )
    }

    val targets = listOf(
      buildTarget(
        label = "Target Jual 1 (TP Aman)",
        subtitle = "Amankan modal + profit cepat",
        targetPrice = tp1,
        allocationPct = 40,
        reason = "Pasang Limit Sell tepat di bawah tekanan jual pendek agar cepat terjual.",
      ),
      buildTarget(
        label = "Target Jual 2 (TP Ideal)",
        subtitle = "Area Resistance 1H / Upper BB",
        targetPrice = tp2,
        allocationPct = 40,
        reason = "Zona resistensi utama tempat trader spot sering melakukan take-profit.",
      ),
      buildTarget(
        label = "Target Jual 3 (TP Swing)",
        subtitle = "Resistance Makro ${selectedMacro.timeframe.label}",
        targetPrice = tp3,
        allocationPct = 20,
        reason = "Sisakan 20% koin jika momentum menembus resistance atas.",
      ),
    )

    val liveNetFactor = (livePrice / safeEntry) * (1.0 - buyCost) * (1.0 - sellCost)
    val liveNetPct = (liveNetFactor - 1.0) * 100.0

    val note = when {
      livePrice >= tp1 ->
        "Harga pasar sudah melewati Target Jual 1 (Net ${CurrencyFormatter.formatSignedPercent(liveNetPct)}). Anda dapat memasang Limit Sell di TP 2 / TP 3 atau langsung jual sebagian."
      livePrice >= breakEvenPrice ->
        "Posisi Anda sudah di atas Break-Even (${CurrencyFormatter.formatSignedPercent(liveNetPct)} net). Pasang Limit Sell bertahap di TP 1, TP 2, dan TP 3."
      verdict == MarketVerdict.BEARISH_TREND ->
        "Posisi saat ini masih di bawah harga impas (${CurrencyFormatter.formatSignedPercent(liveNetPct)} net) dan tren melemah. Antri Limit Sell di Break-Even atau TP 1 saat ada pantulan."
      else ->
        "Posisi masih di bawah titik impas (${CurrencyFormatter.formatSignedPercent(liveNetPct)} net). Pertahankan posisi di atas Support dan antri Limit Sell di TP 1 & TP 2."
    }

    return ComputedSellPlan(
      breakEvenPrice = breakEvenPrice,
      targets = targets,
      note = note,
    )
  }

  private data class ClosedEntryIndicatorSnapshot(
    val ema9: Double,
    val ema21: Double,
    val ema50: Double,
    val ema200: Double,
    val bbLower: Double,
    val rsi14: Double,
    val nearestSupport: Double,
    val atr14: Double,
    val volumeSpikeRatio: Double,
    val h4Direction: MacroDirection,
    val d1Direction: MacroDirection,
    val evaluatedClosePrice: Double,
  )

  private fun buildClosedEntrySnapshot(
    closed5m: List<OhlcvCandle>,
    closed15m: List<OhlcvCandle>,
    closed60m: List<OhlcvCandle>,
    closed4h: List<OhlcvCandle>,
    closed1d: List<OhlcvCandle>,
  ): ClosedEntryIndicatorSnapshot {
    val activeCandles = closed15m.ifEmpty { closed60m }
    val closes15 = activeCandles.map { it.close }
    val closes1h = closed60m.map { it.close }.ifEmpty { closes15 }
    val ema9 = if (closes15.isNotEmpty()) calculateEmaSeries(closes15, 9).lastOrNull() ?: 0.0 else 0.0
    val ema21 = if (closes15.isNotEmpty()) calculateEmaSeries(closes15, 21).lastOrNull() ?: 0.0 else 0.0
    val ema50 = if (closes1h.isNotEmpty()) calculateEmaSeries(closes1h, 50).lastOrNull() ?: 0.0 else 0.0
    val ema200 = if (closes1h.isNotEmpty()) calculateEmaSeries(closes1h, 200).lastOrNull() ?: 0.0 else 0.0
    val bbLower = if (closes15.isNotEmpty()) {
      calculateBollingerBandsSeries(closes15, 20, 2.0).lastOrNull()?.third ?: 0.0
    } else {
      0.0
    }
    val rsi14 = if (closes15.isNotEmpty()) calculateRsi14(closes15, 14) else 50.0
    val atr14 = if (activeCandles.isNotEmpty()) calculateAtr14(activeCandles, 14) else 0.0
    val srCandles = closed60m.ifEmpty { activeCandles }
    val rawSupport = calculateSupportResistance(srCandles, lookback = 30).first
    val refClose = activeCandles.lastOrNull()?.close ?: closed5m.lastOrNull()?.close ?: 0.0
    val nearestSupport = when {
      rawSupport > 0.0 && (refClose <= 0.0 || rawSupport < refClose) -> rawSupport
      refClose > 0.0 -> (refClose - atr14 * 1.4).coerceAtLeast(0.0)
      else -> 0.0
    }
    val volSpike = if (activeCandles.size >= 2) calculateVolumeSpike(activeCandles) else 0.0
    val h4Dir = if (closed4h.isNotEmpty()) {
      computeLongTermTrend(MacroTimeframe.H4, closed4h, closed4h.last().close).direction
    } else {
      MacroDirection.RANGING
    }
    val d1Dir = if (closed1d.isNotEmpty()) {
      computeLongTermTrend(MacroTimeframe.D1, closed1d, closed1d.last().close).direction
    } else {
      MacroDirection.RANGING
    }
    val evaluatedClose = closed5m.lastOrNull()?.close ?: closed15m.lastOrNull()?.close ?: 0.0
    return ClosedEntryIndicatorSnapshot(
      ema9 = ema9,
      ema21 = ema21,
      ema50 = ema50,
      ema200 = ema200,
      bbLower = bbLower,
      rsi14 = rsi14,
      nearestSupport = nearestSupport,
      atr14 = atr14,
      volumeSpikeRatio = volSpike,
      h4Direction = h4Dir,
      d1Direction = d1Dir,
      evaluatedClosePrice = evaluatedClose,
    )
  }

  /**
   * Evaluates exact candle conditions for the 4 scalping strategy presets.
   * Zero repaint: all trigger indicators come exclusively from closed candles.
   */
  fun evaluateStrategySignal(
    strategy: ScalpingStrategy,
    analysis: MarketAnalysisState,
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
    longTermCandles: Map<MacroTimeframe, List<OhlcvCandle>>,
    nowSec: Long = 0L,
  ): StrategySignalResult {
    val baseAsset = analysis.symbol.substringBefore('/').trim().uppercase(Locale.US)
    if (baseAsset in STABLECOIN_BASES) {
      return StrategySignalResult(
        triggered = false,
        score = 0,
        reasonId = "Pair stablecoin ($baseAsset) dikecualikan dari eksekusi beli bot.",
      )
    }
    if (!analysis.isDataValid) {
      return StrategySignalResult(
        triggered = false,
        score = 0,
        reasonId = analysis.dataInvalidReasonId ?: "Data harga tidak valid — entry ditahan (fail-closed).",
      )
    }
    val d1Trend = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.D1 }
    val d1CandlesMissing = longTermCandles.containsKey(MacroTimeframe.D1) &&
      longTermCandles[MacroTimeframe.D1].orEmpty().isEmpty()
    if (d1Trend == null || !d1Trend.isDataAvailable || d1CandlesMissing) {
      return StrategySignalResult(
        triggered = false,
        score = 0,
        reasonId = "Data makro D1 tidak tersedia — entry BUY baru ditahan (fail-closed).",
      )
    }
    if (analysis.orderbookDepth != null && !analysis.orderbookDepth.isSpreadSafe) {
      return StrategySignalResult(
        triggered = false,
        score = 0,
        reasonId = analysis.orderbookDepth.guardReasonId.ifBlank {
          "Spread orderbook terlalu lebar — eksekusi beli ditahan Spread Guard."
        },
      )
    }

    val candles5m = shortTermCandles[ShortTimeframe.M5].orEmpty()
    val candles15m = shortTermCandles[ShortTimeframe.M15].orEmpty()
    val candles60m = shortTermCandles[ShortTimeframe.M60].orEmpty()
    val candles4h = longTermCandles[MacroTimeframe.H4].orEmpty()
    val candles1d = longTermCandles[MacroTimeframe.D1].orEmpty()
    val syncNowSec = if (nowSec > 0L) nowSec else System.currentTimeMillis() / 1000L

    val ratioCheck5m = synchronizeCandlesWithLivePriceValidated(candles5m, analysis.price, ShortTimeframe.M5.durationSec, syncNowSec)
    val ratioCheck15m = synchronizeCandlesWithLivePriceValidated(candles15m, analysis.price, ShortTimeframe.M15.durationSec, syncNowSec)
    if (!ratioCheck5m.isDataValid || !ratioCheck15m.isDataValid) {
      return StrategySignalResult(
        triggered = false,
        score = 0,
        reasonId = ratioCheck5m.invalidReasonId ?: ratioCheck15m.invalidReasonId
          ?: "Data harga tidak valid — entry ditahan (fail-closed).",
      )
    }

    val structureAnalyzer = MarketStructureAnalyzer(this)
    val rawLiquidityEngine = com.example.data.bot.RawLiquidityEngine(this, structureAnalyzer)
    // When caller supplies wall-clock nowSec (> 0L), enforce WP3 closed-candle protection;
    // otherwise pass duration=0L so legacy historical fixtures still drop their last forming bar.
    fun closedOnly(candles: List<OhlcvCandle>, durationSec: Long): List<OhlcvCandle> =
      structureAnalyzer.closedSlice(
        candles = candles,
        includesLiveFormingCandle = true,
        timeframeDurationSec = if (nowSec > 0L) durationSec else 0L,
        nowSec = syncNowSec,
      )

    val closed5m = closedOnly(candles5m, ShortTimeframe.M5.durationSec)
    val closed15m = closedOnly(candles15m, ShortTimeframe.M15.durationSec)
    val closed60m = closedOnly(candles60m, ShortTimeframe.M60.durationSec)
    val closed4h = closedOnly(candles4h, MacroTimeframe.H4.durationSec)
    val closed1d = closedOnly(candles1d, MacroTimeframe.D1.durationSec)

    return evaluateClosedStrategyTrigger(
      strategy = strategy,
      exchange = analysis.exchange,
      pair = analysis.symbol,
      closed5m = closed5m,
      closed15m = closed15m,
      closed60m = closed60m,
      closed4h = closed4h,
      closed1d = closed1d,
      structureAnalyzer = structureAnalyzer,
      rawLiquidityEngine = rawLiquidityEngine,
    )
  }

  /**
   * Pure closed-candle entry trigger shared 1:1 between live `evaluateStrategySignal` and
   * `computeRollingStrategyBacktest` so backtest accuracy matches live execution with zero look-ahead.
   */
  internal fun evaluateClosedStrategyTrigger(
    strategy: ScalpingStrategy,
    exchange: Exchange,
    pair: String,
    closed5m: List<OhlcvCandle>,
    closed15m: List<OhlcvCandle>,
    closed60m: List<OhlcvCandle>,
    closed4h: List<OhlcvCandle>,
    closed1d: List<OhlcvCandle>,
    structureAnalyzer: MarketStructureAnalyzer = MarketStructureAnalyzer(this),
    rawLiquidityEngine: RawLiquidityEngine = RawLiquidityEngine(this, structureAnalyzer),
  ): StrategySignalResult {
    // Strict Invariant: Classic chart indicators (EMA, RSI, Bollinger Bands) are passive visual
    // references only. Trade triggers & blocks execute exclusively on closed candles.
    val targetTf = when (strategy) {
      ScalpingStrategy.EMA_PULLBACK_TREND -> if (closed15m.size >= 22) ShortTimeframe.M15 else ShortTimeframe.M5
      else -> if (closed5m.size >= 22) ShortTimeframe.M5 else ShortTimeframe.M15
    }
    val targetCandles = if (targetTf == ShortTimeframe.M15) closed15m else closed5m
    val rawEval = rawLiquidityEngine.evaluateClosedCandleMicrostructure(
      exchange = exchange,
      pair = pair,
      candles = targetCandles,
      includesLiveFormingCandle = false,
    )
    if (rawEval.isBullTrapDetected || rawEval.isBlockedByAntiTopGuard) {
      return StrategySignalResult(
        triggered = false,
        score = 0,
        reasonId = "${rawEval.statusLabelId}: ${rawEval.detailReasonId}",
      )
    }

    val smc15m = structureAnalyzer.analyze(
      candles = closed15m,
      includesLiveFormingCandle = false,
    )
    val smc5m = structureAnalyzer.analyze(
      candles = closed5m,
      includesLiveFormingCandle = false,
    )
    if (smc15m.isFakeoutBlocked || smc5m.isFakeoutBlocked) {
      return StrategySignalResult(
        triggered = false,
        score = 0,
        reasonId = "SMC Liquidity Sweep / Fakeout pada candle tertutup (${smc15m.summaryTag}) — entry beli ditahan.",
      )
    }

    val closedSnapshot = buildClosedEntrySnapshot(
      closed5m = closed5m,
      closed15m = closed15m,
      closed60m = closed60m,
      closed4h = closed4h,
      closed1d = closed1d,
    )

    return when (strategy) {
      ScalpingStrategy.MOMENTUM_IMPULSE -> {
        val s1 = evaluateMomentumImpulse(closedSnapshot, closed5m, closed15m, rawEval, smc5m)
        if (s1.triggered) {
          s1
        } else if (
          closedSnapshot.d1Direction == MacroDirection.UPTREND &&
          closedSnapshot.h4Direction == MacroDirection.UPTREND
        ) {
          // WP20: tren kuat D1+H4 boleh memakai jalur S2 tanpa melonggarkan sideways.
          val s2 = evaluateEmaPullbackTrend(closedSnapshot, closed5m, closed15m, rawEval, smc15m)
          if (s2.triggered) s2 else s1
        } else {
          s1
        }
      }
      ScalpingStrategy.EMA_PULLBACK_TREND ->
        evaluateEmaPullbackTrend(closedSnapshot, closed5m, closed15m, rawEval, smc15m)
      ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE ->
        evaluateOversoldSupportBounce(closedSnapshot, closed5m, closed15m, rawEval)
      ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE ->
        evaluateBearishCapitulationBounce(closedSnapshot, closed5m, closed15m, rawEval)
    }
  }

  private fun strategyResult(
    triggered: Boolean,
    score: Int,
    reason: String,
    stopLossPrice: Double? = null,
  ) = StrategySignalResult(
    triggered = triggered,
    score = score.coerceIn(0, 100),
    reasonId = reason,
    customStopLossPrice = stopLossPrice?.takeIf { it.isFinite() && it > 0.0 },
  )

  private fun rejectionMetrics(candle: OhlcvCandle): Pair<Double, Double> {
    val body = kotlin.math.abs(candle.close - candle.open)
    val lowerWick = kotlin.math.min(candle.open, candle.close) - candle.low
    return body to lowerWick.coerceAtLeast(0.0)
  }

  /** S1: breakout momentum with trend, RSI, and volume all required (closed candles only). */
  private fun evaluateMomentumImpulse(
    snap: ClosedEntryIndicatorSnapshot,
    candles5m: List<OhlcvCandle>,
    candles15m: List<OhlcvCandle>,
    rawEval: com.example.data.bot.RawLiquidityEvaluation,
    smc5m: MarketStructureAnalysis,
  ): StrategySignalResult {
    val vol = snap.volumeSpikeRatio.takeIf { it.isFinite() && it > 0.0 } ?: rawEval.volumeRatio
    val trendOk = snap.h4Direction == MacroDirection.UPTREND && snap.d1Direction == MacroDirection.UPTREND
    val rsiOk = snap.rsi14 in 55.0..72.0
    val emaOk = snap.ema9 > snap.ema21 && candles5m.lastOrNull()?.close?.let { it > snap.ema9 } == true
    val triggered = rawEval.isQualityFilterOk && trendOk && rsiOk && emaOk && vol >= S1_MIN_VOLUME_SPIKE
    return strategyResult(
      triggered,
      if (triggered) 82 else 0,
      "S1 Momentum: trend=${trendOk}, RSI=${snap.rsi14}, vol=${vol}, EMA9>21=${emaOk}, rawQuality=${rawEval.isQualityFilterOk}",
      rawEval.invalidationLevelPrice,
    )
  }

  /** S2: pullback to EMA21 in an established uptrend with ADX strength (closed candles only). */
  private fun evaluateEmaPullbackTrend(
    snap: ClosedEntryIndicatorSnapshot,
    candles5m: List<OhlcvCandle>,
    candles15m: List<OhlcvCandle>,
    rawEval: com.example.data.bot.RawLiquidityEvaluation,
    smc15m: MarketStructureAnalysis,
  ): StrategySignalResult {
    val adx = calculateAdx14(candles15m)
    val last = candles15m.lastOrNull() ?: candles5m.lastOrNull()
    val touchedEma21 = last != null && snap.ema21 > 0.0 && last.low <= snap.ema21 * 1.002
    val closedAboveEma9 = last != null && last.close > snap.ema9
    val uptrend = snap.h4Direction == MacroDirection.UPTREND && snap.ema200 > 0.0 && last != null && last.close > snap.ema200
    val triggered = rawEval.isQualityFilterOk && uptrend && adx > 22.0 && touchedEma21 && closedAboveEma9
    return strategyResult(
      triggered,
      if (triggered) 80 else 0,
      "S2 EMA Pullback: ADX=${adx}, touchEMA21=${touchedEma21}, close>EMA9=${closedAboveEma9}, uptrend=${uptrend}",
      rawEval.invalidationLevelPrice,
    )
  }

  /** S3: oversold/support bounce with a real rejection candle (closed candles only). */
  private fun evaluateOversoldSupportBounce(
    snap: ClosedEntryIndicatorSnapshot,
    candles5m: List<OhlcvCandle>,
    candles15m: List<OhlcvCandle>,
    rawEval: com.example.data.bot.RawLiquidityEvaluation,
  ): StrategySignalResult {
    val last = candles15m.lastOrNull() ?: candles5m.lastOrNull()
    val (body, lowerWick) = last?.let { rejectionMetrics(it) } ?: (0.0 to 0.0)
    val oversold = snap.rsi14 <= 38.0 ||
      (snap.nearestSupport > 0.0 && last != null && last.close <= snap.nearestSupport * 1.01) ||
      (snap.bbLower > 0.0 && last != null && last.close <= snap.bbLower * 1.01)
    val rejection = last != null && last.close > last.open && lowerWick >= body * 1.5
    val vol = maxOf(snap.volumeSpikeRatio, rawEval.volumeRatio).takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val volOk = vol >= 1.2
    val triggered = rawEval.isQualityFilterOk && oversold && rejection && volOk
    return strategyResult(
      triggered,
      if (triggered) 84 else 0,
      "S3 Oversold Bounce: oversold=${oversold}, rejection=${rejection}, vol=${vol}",
      rawEval.invalidationLevelPrice,
    )
  }

  /** S4: capitulation after a macro downtrend, requiring volume and a long lower wick (closed candles only). */
  private fun evaluateBearishCapitulationBounce(
    snap: ClosedEntryIndicatorSnapshot,
    candles5m: List<OhlcvCandle>,
    candles15m: List<OhlcvCandle>,
    rawEval: com.example.data.bot.RawLiquidityEvaluation,
  ): StrategySignalResult {
    val last = candles5m.lastOrNull() ?: candles15m.lastOrNull()
    val (body, lowerWick) = last?.let { rejectionMetrics(it) } ?: (0.0 to 0.0)
    val macroDown = snap.d1Direction == MacroDirection.DOWNTREND ||
      (snap.ema200 > 0.0 && snap.evaluatedClosePrice > 0.0 && snap.evaluatedClosePrice < snap.ema200)
    val rsiLow = snap.rsi14 < 22.0
    val volSpike = snap.volumeSpikeRatio >= 2.2
    val capitulationWick = last != null && lowerWick >= kotlin.math.max(body * 2.0, snap.atr14 * 0.15)
    val greenConfirm = last != null && last.close > last.open
    val triggered = rawEval.isQualityFilterOk && macroDown && rsiLow && volSpike && capitulationWick && greenConfirm
    return strategyResult(
      triggered,
      if (triggered) 88 else 0,
      "S4 Capitulation: macroDown=${macroDown}, RSI=${snap.rsi14}, vol=${snap.volumeSpikeRatio}, wick=${capitulationWick}",
      rawEval.invalidationLevelPrice,
    )
  }

  fun computeBotSignalDiagnostic(
    config: BotConfig,
    analysis: MarketAnalysisState?,
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
    longTermCandles: Map<MacroTimeframe, List<OhlcvCandle>>,
    feeProfile: ExchangeFeeProfile,
    nowSec: Long = 0L,
    settings: AppSettings = AppSettings(),
    pairAllowedByOrchestrator: Boolean = false,
    bearishGateResultOverride: BearishEntryGate.Result? = null,
  ): BotSignalDiagnostic {
    val pair = analysis?.symbol ?: config.activePairs.firstOrNull() ?: config.targetExchange.pairs.first()
    val quote = config.targetExchange.quoteCurrencyForPair(pair)
    val entryRate = (feeProfile.entryCostPct / 100.0).coerceIn(0.0, 0.25)
    val exitRate = (feeProfile.exitCostPct / 100.0).coerceIn(0.0, 0.25)
    val breakEvenMultiplier = if ((1.0 - entryRate) * (1.0 - exitRate) > 0.0) {
      1.0 / ((1.0 - entryRate) * (1.0 - exitRate))
    } else {
      1.0 + feeProfile.totalRoundTripPct / 100.0
    }
    val breakEvenGainPct = (breakEvenMultiplier - 1.0) * 100.0
    val effectiveTpPct = maxOf(config.takeProfitPercent, feeProfile.minRequiredTpPct)
    val netTpFactor = (1.0 - entryRate) * (1.0 + effectiveTpPct / 100.0) * (1.0 - exitRate)
    val expectedNetProfitPct = (netTpFactor - 1.0) * 100.0
    val expectedNetProfitValue = config.orderCapital * (expectedNetProfitPct / 100.0)

    if (analysis == null) {
      return BotSignalDiagnostic(
        pair = pair,
        timeframeLabel = config.entryTimeframe.key,
        livePrice = 0.0,
        quoteCurrency = quote,
        rsi14 = 50.0,
        supportPrice = 0.0,
        resistancePrice = 0.0,
        isReadyToBuy = false,
        isBlockedByMacro = false,
        headline = "Menunggu Sinkronisasi Data Pasar $pair...",
        detail = "Sistem sedang membaca candle ${config.entryTimeframe.key} & 1H untuk mengecek peluang beli.",
        feeRoundTripPct = feeProfile.totalRoundTripPct,
        breakEvenGainPct = breakEvenGainPct,
        expectedNetProfitPct = expectedNetProfitPct,
        expectedNetProfitValue = expectedNetProfitValue,
      )
    }

    val effectiveNowSec = if (nowSec > 0L) nowSec else System.currentTimeMillis() / 1000L
    val signal = evaluateStrategySignal(
      strategy = config.strategy,
      analysis = analysis,
      shortTermCandles = shortTermCandles,
      longTermCandles = longTermCandles,
      nowSec = nowSec,
    )
    val resolvedEntry = BearishEntryGate.resolveEntryCandlesWithTimeframe(
      entryTimeframe = config.entryTimeframe,
      shortTermCandles = shortTermCandles,
    )
    val bearishGate = bearishGateResultOverride ?: BearishEntryGate.evaluate(
      analysis = analysis,
      evalCandles = resolvedEntry.candles,
      shortTermCandles = shortTermCandles,
      config = config,
      settings = settings,
      indicatorEngine = this,
      pairAllowedByOrchestrator = pairAllowedByOrchestrator,
      resolvedTimeframe = resolvedEntry.timeframe,
      nowSec = effectiveNowSec,
    )
    val rawEval = com.example.data.bot.RawLiquidityEngine(this).evaluateClosedCandleMicrostructure(
      exchange = analysis.exchange,
      pair = pair,
      candles = resolvedEntry.candles,
      includesLiveFormingCandle = true,
      timeframeDurationSec = resolvedEntry.timeframe.durationSec,
      nowSec = effectiveNowSec,
    )
    val blockedMacro = bearishGate.isBlocked

    val checks = buildList {
      add(
        com.example.model.BotDiagnosticCheck(
          id = "data_valid",
          label = "Data Pasar Tertutup (K5)",
          passed = analysis.isDataValid,
          detail = if (analysis.isDataValid) {
            "Candle tertutup sinkron & valid (${resolvedEntry.timeframe.key})."
          } else {
            analysis.dataInvalidReasonId ?: "Data pasar belum valid."
          },
        ),
      )
      add(
        com.example.model.BotDiagnosticCheck(
          id = "liquidity_quality",
          label = "Guard Anti-Top & Bull Trap (K4)",
          passed = rawEval.isQualityFilterOk,
          detail = if (rawEval.isQualityFilterOk) {
            String.format(
              Locale.US,
              "Ekstensi %.2fx ATR (<= %.1fx ATR), bebas Bull Trap.",
              rawEval.extensionAboveSwingLowAtr,
              com.example.data.bot.RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR,
            )
          } else {
            "${rawEval.statusLabelId}: ${rawEval.detailReasonId}"
          },
        ),
      )
      add(
        com.example.model.BotDiagnosticCheck(
          id = "strategy_signal",
          label = "Sinyal ${config.strategy.titleId}",
          passed = signal.triggered,
          detail = signal.reasonId,
        ),
      )
      add(
        com.example.model.BotDiagnosticCheck(
          id = "bearish_macro_gate",
          label = "Gerbang Bearish & Makro (K2)",
          passed = !blockedMacro,
          detail = when {
            bearishGate.skipReasonId != null -> bearishGate.skipReasonId
            bearishGate.macroTrapBlocked -> "Guardrail Makro 4H menahan entry Auto (tanpa konfirmasi reversal)."
            bearishGate.isBearishHardRegime ->
              "Rezim bearish lolos K1–K4 (${bearishGate.confirmation.score}/4, R:R ${String.format(Locale.US, "%.2f", bearishGate.confirmation.riskRewardRatio)})."
            else -> "Tidak ditahan Bearish / Macro Gate."
          },
        ),
      )
      if (bearishGate.isBearishHardRegime) {
        val c = bearishGate.confirmation
        add(
          com.example.model.BotDiagnosticCheck(
            id = "bearish_k1",
            label = "K1 MSS Body Close",
            passed = c.k1MssBodyClose,
            detail = if (c.k1MssBodyClose) "Bullish MSS body close terkonfirmasi" else "Belum ada Bullish MSS body close",
          ),
        )
        add(
          com.example.model.BotDiagnosticCheck(
            id = "bearish_k2",
            label = "K2 Kapitulasi / Sweep",
            passed = c.k2Capitulation,
            detail = if (c.k2Capitulation) "Setup sapuan likuiditas / kapitulasi aktif" else "Belum ada setup sapuan kapitulasi",
          ),
        )
        add(
          com.example.model.BotDiagnosticCheck(
            id = "bearish_k3",
            label = "K3 Divergensi RSI Bullish",
            passed = c.k3RsiBullishDivergence,
            detail = if (c.k3RsiBullishDivergence) "Divergensi RSI bullish terdeteksi" else "Belum ada divergensi RSI bullish",
          ),
        )
        add(
          com.example.model.BotDiagnosticCheck(
            id = "bearish_k4",
            label = "K4 FVG + R:R >= 1:1.5 + Net >= 1.10%",
            passed = c.k4RetestOrFvgWithRr &&
              c.netProfitPct >= BearishDecisionGuard.MIN_NET_ENTRY_PCT &&
              c.riskRewardRatio >= BearishDecisionGuard.MIN_SPOT_RR,
            detail = String.format(
              Locale.US,
              "Net %.2f%% | R:R 1:%.2f",
              c.netProfitPct,
              c.riskRewardRatio,
            ),
          ),
        )
      }
    }

    val headline = when {
      bearishGate.skipReasonId != null ->
        "DITAHAN BEARISH GATE ($pair): ${bearishGate.skipReasonId}"
      bearishGate.macroTrapBlocked ->
        "DITAHAN GUARDRAIL MAKRO ($pair): Koreksi/Trap 4H tanpa konfirmasi reversal"
      signal.triggered ->
        "SIAP BELI ($pair): Syarat ${config.strategy.titleId} terpenuhi"
      else ->
        "MENUNGGU HARGA DISKON / KONFIRMASI ($pair)"
    }
    val detail = when {
      bearishGate.skipReasonId != null ->
        "Rezim bearish menahan entry (${bearishGate.skipReasonId}): butuh K1 MSS body close + >= 3/4 konfirmasi + net >= 1.10% + R:R >= 1:1.5."
      bearishGate.macroTrapBlocked ->
        "Guardrail Makro menahan entry mode Auto saat koreksi bearish / false breakout 4H tanpa konfirmasi reversal atau decoupling."
      else -> signal.reasonId
    }
    val rsiEntry = analysis.shortTerm[config.entryTimeframe]?.rsi14 ?: analysis.technicalBreakdown.rsi14

    return BotSignalDiagnostic(
      pair = pair,
      timeframeLabel = config.entryTimeframe.key,
      livePrice = analysis.price,
      quoteCurrency = quote,
      rsi14 = rsiEntry,
      supportPrice = analysis.technicalBreakdown.nearestSupport,
      resistancePrice = analysis.technicalBreakdown.nearestResistance,
      isReadyToBuy = signal.triggered && !blockedMacro,
      isBlockedByMacro = blockedMacro,
      headline = headline,
      detail = detail,
      feeRoundTripPct = feeProfile.totalRoundTripPct,
      breakEvenGainPct = breakEvenGainPct,
      expectedNetProfitPct = expectedNetProfitPct,
      expectedNetProfitValue = expectedNetProfitValue,
      checks = checks,
    )
  }

  fun computeBotStrategyAdvisory(
    analysis: MarketAnalysisState,
    config: BotConfig,
    feeProfile: ExchangeFeeProfile,
    isLiveMode: Boolean,
  ): BotStrategyAdvisory {
    val tb = analysis.technicalBreakdown
    val quote = analysis.quoteCurrency
    val h4Trend = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.H4 }
    val d1Trend = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.D1 }
    val futureSetup = analysis.multiTimeframeSetups.firstOrNull { it.horizon == ProjectionHorizon.FUTURE_3_7D }

    val entryRate = (feeProfile.entryCostPct / 100.0).coerceIn(0.0, 0.25)
    val exitRate = (feeProfile.exitCostPct / 100.0).coerceIn(0.0, 0.25)
    val bepMultiplier = if ((1.0 - entryRate) * (1.0 - exitRate) > 0.0) {
      1.0 / ((1.0 - entryRate) * (1.0 - exitRate))
    } else {
      1.0 + feeProfile.totalRoundTripPct / 100.0
    }
    val breakEvenGainPct = (bepMultiplier - 1.0) * 100.0

    fun dirLabel(trend: LongTermTrend?): String = when (trend?.direction) {
      MacroDirection.UPTREND -> "Uptrend (>${if (trend.isAboveEma200) "EMA200" else "EMA50"})"
      MacroDirection.DOWNTREND -> "Downtrend (<EMA200)"
      MacroDirection.RANGING, null -> "Ranging / Konsolidasi"
    }

    val h4Label = dirLabel(h4Trend)
    val d1Label = dirLabel(d1Trend)
    val adxVal = d1Trend?.adx14 ?: h4Trend?.adx14 ?: 18.0
    val isSpotIndodax = analysis.exchange == Exchange.INDODAX

    val recStrategy: ScalpingStrategy
    val recMacroGuardrail: Boolean
    val recHoldUntilProfit: Boolean
    val recTrailingStop: Boolean
    val recMaxPositions: Int
    val recAllocPct: Int
    val pauseAggressiveBuy: Boolean
    val reason: String

    when (analysis.marketRegime) {
      MarketRegime.STRONG_DOWNTREND -> {
        recStrategy = ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE
        recMacroGuardrail = false
        recHoldUntilProfit = false
        recTrailingStop = true
        recMaxPositions = 1
        recAllocPct = 50
        pauseAggressiveBuy = true
        reason = "Struktur 1D & 4H berada di bawah EMA 200 dengan MACD negatif (Skor ${analysis.confluenceScore}). Strategi momentum rawan false breakout; gunakan Strategi 4 (Defensif) porsi 50% hanya jika muncul kapitulasi volume >= 2.2x, atau tahan dana tunai hingga terbentuk Higher Low."
      }

      MarketRegime.BEARISH_CORRECTION -> {
        val nearSupportOrOversold = (tb.rsi14 <= 38.0 || tb.supportDistancePct <= 1.8) &&
          tb.macdStatusBadge != "BEARISH MOMENTUM"
        if (nearSupportOrOversold) {
          recStrategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE
          recMacroGuardrail = false
          recHoldUntilProfit = isSpotIndodax
          recTrailingStop = if (isSpotIndodax) true else false
          recMaxPositions = 2
          recAllocPct = 50
          pauseAggressiveBuy = true
          reason = "${analysis.symbol} terkoreksi mendekati Support ${CurrencyFormatter.formatPrice(tb.nearestSupport, quote)} (RSI ${formatDecimal(tb.rsi14, 1)}). Rezim Koreksi Bearish menahan entry agresif Tranche 1 hingga 15m/60m mengonfirmasi pembalikan bullish atau 4H Spring."
        } else {
          recStrategy = ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE
          recMacroGuardrail = false
          recHoldUntilProfit = false
          recTrailingStop = true
          recMaxPositions = 1
          recAllocPct = 50
          pauseAggressiveBuy = true
          reason = "Pasar masih dalam fase koreksi bearish (RSI ${formatDecimal(tb.rsi14, 1)}, ${tb.macdStatusBadge}). Hindari kejar harga tengah; aktifkan Strategi 4 (Defensif) 50% modal agar bot hanya entry saat kapitulasi ekstrem di dekat support kuat."
        }
      }

      MarketRegime.SIDEWAYS_RANGING -> {
        recStrategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE
        recMacroGuardrail = false
        recHoldUntilProfit = isSpotIndodax
        recTrailingStop = if (isSpotIndodax) true else false
        recMaxPositions = 2
        recAllocPct = 100
        pauseAggressiveBuy = false
        reason = "Pasar bergerak mendatar di rentang Support ${CurrencyFormatter.formatPrice(tb.nearestSupport, quote)} – Resistance ${CurrencyFormatter.formatPrice(tb.nearestResistance, quote)} (BB Width ${formatDecimal(tb.bbWidthPct, 2)}%). Strategi 3 (Beli Rendah · Jual Tinggi) memanen pantulan area diskon tanpa terjebak breakout palsu."
      }

      MarketRegime.WEAK_BULLISH -> {
        val macroHealthy = d1Trend?.isAboveEma200 != false && h4Trend?.direction != MacroDirection.DOWNTREND
        if (macroHealthy && tb.rsi14 >= 42.0) {
          recStrategy = ScalpingStrategy.EMA_PULLBACK_TREND
          recMacroGuardrail = true
          recHoldUntilProfit = isSpotIndodax
          recTrailingStop = if (isSpotIndodax) true else false
          recMaxPositions = 3
          recAllocPct = 100
          pauseAggressiveBuy = false
          reason = "Tren makro mulai condong naik (Skor +${analysis.confluenceScore}, ADX ${formatDecimal(adxVal, 1)}), namun momentum belum sekuat fase impulsif. Strategi 2 (EMA Pullback 15m/60m) lebih presisi menunggu koreksi sehat ke EMA 21 ketimbang mengejar resistance."
        } else {
          recStrategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE
          recMacroGuardrail = false
          recHoldUntilProfit = isSpotIndodax
          recTrailingStop = if (isSpotIndodax) true else false
          recMaxPositions = 2
          recAllocPct = 100
          pauseAggressiveBuy = false
          reason = "Bias bullish awal masih mencari pijakan Support. Strategi 3 (Beli Rendah · Jual Tinggi) mengamankan entry dekat Support ${CurrencyFormatter.formatPrice(tb.nearestSupport, quote)} dengan margin aman di atas biaya round-trip ${formatDecimal(feeProfile.totalRoundTripPct, 2)}%."
        }
      }

      MarketRegime.STRONG_BULLISH -> {
        val momentumReady = tb.rsi14 in 48.0..70.0 &&
          (tb.volumeSpikeRatio >= 1.15 || tb.bbWidthPct <= 1.8 || tb.macdStatusBadge == "BULLISH CROSSOVER")
        if (momentumReady) {
          recStrategy = ScalpingStrategy.MOMENTUM_IMPULSE
          recMacroGuardrail = true
          recHoldUntilProfit = false
          recTrailingStop = true
          recMaxPositions = 3
          recAllocPct = 100
          pauseAggressiveBuy = false
          reason = "Konfluensi Bullish Kuat (+${analysis.confluenceScore}) dengan dukungan volume ${formatDecimal(tb.volumeSpikeRatio, 2)}x & ${tb.macdStatusBadge}. Strategi 1 (Momentum Impulse 5m/10m) + Trailing Stop ideal untuk menunggangi kelanjutan tren ke atas."
        } else {
          recStrategy = ScalpingStrategy.EMA_PULLBACK_TREND
          recMacroGuardrail = true
          recHoldUntilProfit = isSpotIndodax
          recTrailingStop = if (isSpotIndodax) true else false
          recMaxPositions = 3
          recAllocPct = 100
          pauseAggressiveBuy = false
          reason = "Tren utama Strong Bullish, namun RSI saat ini ${formatDecimal(tb.rsi14, 1)} (${tb.rsiStatusBadge}). Untuk modal Akun Asli, Strategi 2 (EMA Pullback Trend) mencegah beli di puncak sementara menunggu pullback ke EMA 21."
        }
      }
    }

    val minSafeTp = feeProfile.minRequiredTpPct + 0.35
    val rawTp = maxOf(recStrategy.tpFor(analysis.exchange), tb.atrPct * 1.15, minSafeTp)
    val recTpPct = round(rawTp.coerceIn(minSafeTp, 6.0) * 100.0) / 100.0
    val rawSl = maxOf(recStrategy.slFor(analysis.exchange), (tb.atrPct * 0.65).coerceAtLeast(0.55))
    val recSlPct = round(rawSl.coerceIn(0.50, 3.50) * 100.0) / 100.0

    val marketConditionSummary = buildString {
      append("Rezim ${analysis.marketRegime.labelId} (Skor ${if (analysis.confluenceScore >= 0) "+" else ""}${analysis.confluenceScore}/100). ")
      append("Struktur ${tb.emaStatusBadge} dengan RSI ${formatDecimal(tb.rsi14, 1)} & volatilitas ATR ${formatDecimal(tb.atrPct, 2)}%. ")
      if (isLiveMode) {
        append("Mode Akun Asli wajib menjaga TP > BEP +${formatDecimal(breakEvenGainPct, 2)}% (fee ${analysis.exchange.displayName}).")
      } else {
        append("Target TP wajib melampaui BEP +${formatDecimal(breakEvenGainPct, 2)}% agar net profit tetap positif.")
      }
    }

    val bullishScenario = futureSetup?.bullishScenarioNote?.takeIf { it.isNotBlank() }
      ?: "Skenario Bullish: Tembus & tutup candle 1H/4H di atas Resistance ${CurrencyFormatter.formatPrice(tb.nearestResistance, quote)} (+${formatDecimal(tb.resistanceDistancePct, 2)}%) membuka ruang reli lanjutan."
    val bearishScenario = futureSetup?.bearishScenarioNote?.takeIf { it.isNotBlank() }
      ?: "Waspada Bearish: Jika Support ${CurrencyFormatter.formatPrice(tb.nearestSupport, quote)} (-${formatDecimal(tb.supportDistancePct, 2)}%) jebol dengan volume tinggi, hentikan entry baru & prioritaskan proteksi kas."

    val forwardOutlook = if (analysis.opportunityPlan.isNoTradeZone) {
      "Prospek Jangka Pendek: ${analysis.opportunityPlan.noTradeReasonId.ifBlank { "Rasio Risk/Reward belum optimal; bersikap selektif & tunggu harga masuk zona support/breakout valid." }}"
    } else {
      "Prospek Kedepan: Peluang beli ${analysis.opportunityPlan.buyOpportunityPct}% vs jual ${analysis.opportunityPlan.sellOpportunityPct}% (R:R 1:${formatDecimal(analysis.opportunityPlan.riskRewardRatio, 2)}). Ideal fokus pada ${recStrategy.shortNumberLabel}."
    }

    val riskAdvice = buildString {
      append("Porsi modal disarankan ${recAllocPct}%/order (Max $recMaxPositions posisi), ")
      append("TP +${formatDecimal(recTpPct, 2)}% (di atas BEP +${formatDecimal(breakEvenGainPct, 2)}%), ")
      if (recHoldUntilProfit) {
        append("Anti-Cutloss Spot AKTIF (pantau batas tarik -${formatDecimal(recSlPct, 2)}% tanpa jual rugi otomatis), ")
      } else {
        append("Stop-Loss disiplin -${formatDecimal(recSlPct, 2)}% (ATR ${formatDecimal(tb.atrPct, 2)}%), ")
      }
      append(if (recMacroGuardrail) "dan Guardrail Jebakan Makro 4H AKTIF." else "dan Guardrail Jebakan Makro NONAKTIF agar sinyal pantulan Support/Range tetap bisa dieksekusi.")
    }

    return BotStrategyAdvisory(
      exchange = analysis.exchange,
      symbol = analysis.symbol,
      quoteCurrency = quote,
      livePrice = analysis.price,
      marketRegime = analysis.marketRegime,
      confluenceScore = analysis.confluenceScore,
      marketConditionSummaryId = marketConditionSummary,
      forwardOutlookId = forwardOutlook,
      bullishScenarioId = bullishScenario,
      bearishScenarioId = bearishScenario,
      emaStructureLabel = tb.emaStatusBadge,
      emaDetailId = tb.emaExplanationId,
      rsi14 = tb.rsi14,
      rsiStatusLabel = tb.rsiStatusBadge,
      macdStatusLabel = tb.macdStatusBadge,
      macdDetailId = tb.macdExplanationId,
      bbStatusLabel = tb.bbStatusBadge,
      bbWidthPct = tb.bbWidthPct,
      atrPct = tb.atrPct,
      volumeSpikeRatio = tb.volumeSpikeRatio,
      nearestSupport = tb.nearestSupport,
      supportDistancePct = tb.supportDistancePct,
      nearestResistance = tb.nearestResistance,
      resistanceDistancePct = tb.resistanceDistancePct,
      h4DirectionLabel = h4Label,
      d1DirectionLabel = d1Label,
      adx14 = adxVal,
      breakEvenGainPct = breakEvenGainPct,
      recommendedStrategy = recStrategy,
      recommendationReasonId = reason,
      riskManagementAdviceId = riskAdvice,
      recommendedEntryTimeframe = recStrategy.entryTimeframe,
      recommendedMacroGuardrail = recMacroGuardrail,
      recommendedHoldUntilProfit = recHoldUntilProfit,
      recommendedTrailingStop = recTrailingStop,
      recommendedTakeProfitPct = recTpPct,
      recommendedStopLossPct = recSlPct,
      recommendedMaxPositions = recMaxPositions,
      recommendedCapitalAllocationPct = recAllocPct,
      shouldPauseAggressiveBuy = pauseAggressiveBuy,
      isCurrentStrategyAligned = config.strategy == recStrategy,
      updatedAtMillis = analysis.updatedAtMillis,
    )
  }

  fun preferredAccuracyStrategyNameForRegime(regime: MarketRegime): String = when (regime) {
    MarketRegime.STRONG_BULLISH -> "Momentum Impulse (Breakout)"
    MarketRegime.WEAK_BULLISH -> "EMA Pullback Trend"
    MarketRegime.SIDEWAYS_RANGING -> "Beli Rendah · Support Bounce"
    MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND -> "Defensif Kapitulasi"
  }

  /**
   * Rolling walk-forward backtester across recent 50-100 candles matching the active MarketRegime.
   * Zero hardcoded win-rates: outcomes strictly measure real hits of SL vs Net_TP after exchange fees.
   */
  fun computeRollingStrategyBacktest(
    currentRegime: MarketRegime,
    candles15m: List<OhlcvCandle>,
    candles1h: List<OhlcvCandle>,
    candles1d: List<OhlcvCandle>,
    feeProfile: ExchangeFeeProfile,
    evalWindowBars: Int = 80,
    nowSec: Long = 0L,
  ): List<StrategyAccuracyRow> {
    rollingBacktestComputeCount.incrementAndGet()
    val structureAnalyzer = MarketStructureAnalyzer(this)
    val effectiveNow = if (nowSec > 0L) nowSec else (candles15m.lastOrNull()?.timestampSec ?: (System.currentTimeMillis() / 1000L)) + 3600L
    val sanitized15 = structureAnalyzer.closedSlice(candles15m, includesLiveFormingCandle = true, timeframeDurationSec = ShortTimeframe.M15.durationSec, nowSec = effectiveNow)
    val sanitized1h = structureAnalyzer.closedSlice(candles1h, includesLiveFormingCandle = true, timeframeDurationSec = ShortTimeframe.M60.durationSec, nowSec = effectiveNow)
    val sanitized1d = structureAnalyzer.closedSlice(candles1d, includesLiveFormingCandle = true, timeframeDurationSec = MacroTimeframe.D1.durationSec, nowSec = effectiveNow)

    val c15 = sanitized15.ifEmpty { candles15m.ifEmpty { candles1h } }
    val c1h = sanitized1h.ifEmpty { candles1h.ifEmpty { c15 } }
    val c1d = sanitized1d.ifEmpty { candles1d.ifEmpty { c1h } }

    data class BacktestSpec(
      val id: String,
      val name: String,
      val tf: String,
      val series: List<OhlcvCandle>,
      val minNetFloorPct: Double,
      val maxHoldBars: Int,
    )

    val specs = listOf(
      BacktestSpec("MOMENTUM_IMPULSE", "Momentum Impulse (Breakout)", "15m", c15, 0.50, 12),
      BacktestSpec("EMA_PULLBACK_TREND", "EMA Pullback Trend", "15m", c15, 0.75, 16),
      BacktestSpec("OVERSOLD_SUPPORT_BOUNCE", "Beli Rendah · Support Bounce", "15m", c15, 0.50, 16),
      BacktestSpec("BEARISH_CAPITULATION_BOUNCE", "Defensif Kapitulasi", "15m", c15, 0.65, 16),
      BacktestSpec("H1_SCALPING", "Proyeksi 1 Jam (Scalping)", "1H", if (c1h.size >= 25) c1h else c15, 0.50, 6),
      BacktestSpec("H6_INTRADAY", "Proyeksi 6 Jam (Intraday)", "6H", if (c1h.size >= 25) c1h else c15, 1.50, 12),
      BacktestSpec("H24_SWING", "Proyeksi 24 Jam (Swing)", "24H", if (c1d.size >= 25) c1d else c1h, 1.50, 8),
    )

    return specs.map { spec ->
      simulateSingleStrategyBacktest(
        strategyId = spec.id,
        strategyName = spec.name,
        timeframe = spec.tf,
        candles = spec.series,
        currentRegime = currentRegime,
        feeProfile = feeProfile,
        minNetFloorPct = spec.minNetFloorPct,
        maxHoldBars = spec.maxHoldBars,
        evalWindowBars = evalWindowBars,
      )
    }
  }

  private fun simulateSingleStrategyBacktest(
    strategyId: String,
    strategyName: String,
    timeframe: String,
    candles: List<OhlcvCandle>,
    currentRegime: MarketRegime,
    feeProfile: ExchangeFeeProfile,
    minNetFloorPct: Double,
    maxHoldBars: Int,
    evalWindowBars: Int,
  ): StrategyAccuracyRow {
    val n = candles.size
    if (n < 25) {
      return StrategyAccuracyRow(
        strategyId = strategyId,
        strategyName = strategyName,
        timeframe = timeframe,
        backtestBars = n,
        regimeMatchedBars = 0,
        backtestWins = 0,
        backtestLosses = 0,
        totalWins = 0,
        totalLosses = 0,
        totalTrades = 0,
        winRatePct = 0.0,
        avgNetProfitPct = 0.0,
        eligibilityStatus = StrategyEligibilityStatus.RISIKO_TINGGI,
        eligibilityReasonId = "Riwayat candle belum cukup (< 25 bar) untuk validasi statistik.",
      )
    }

    val clampedWindow = evalWindowBars.coerceIn(50, 2000)
    val startIdx = max(18, n - clampedWindow)
    val closes = candles.map { it.close }
    val ema9 = calculateEmaSeries(closes, 9)
    val ema21 = calculateEmaSeries(closes, 21)
    val ema50 = calculateEmaSeries(closes, 50)
    val ema200 = calculateEmaSeries(closes, 200)
    val rsiSeries = calculateRsiSeries(closes, 14)
    val bbSeries = calculateBollingerBandsSeries(closes, 20, 2.0)

    // Precompute MACD histogram O(N) series for walk-forward efficiency
    val ema12 = calculateEmaSeries(closes, 12)
    val ema26 = calculateEmaSeries(closes, 26)
    val macdLine = ema12.zip(ema26) { a, b -> a - b }
    val macdSignal = calculateEmaSeries(macdLine, 9)
    val macdHist = macdLine.zip(macdSignal) { m, s -> m - s }

    // Precompute True Range prefix for fast ATR-14 slice
    val trs = DoubleArray(n)
    for (i in 1 until n) {
      val c = candles[i]
      val prevC = candles[i - 1].close
      trs[i] = maxOf(c.high - c.low, abs(c.high - prevC), abs(c.low - prevC)).coerceAtLeast(0.0)
    }

    fun regimeAt(i: Int): MarketRegime {
      val px = candles[i].close.coerceAtLeast(1e-9)
      val r = rsiSeries[i]
      val h = macdHist[i]
      var score = 0
      score += if (px > ema9[i] && ema9[i] > ema21[i]) 20 else if (px < ema9[i] && ema9[i] < ema21[i]) -20 else 0
      score += if (px > ema50[i]) 25 else -25
      score += if (px > ema200[i]) 30 else -30
      score += if (h > 0.0) 15 else -15
      score += if (r in 42.0..66.0) 10 else if (r >= 74.0) -10 else 0
      return when {
        score >= 45 && px >= ema21[i] -> MarketRegime.STRONG_BULLISH
        score >= 15 -> MarketRegime.WEAK_BULLISH
        score <= -45 && px < ema50[i] -> MarketRegime.STRONG_DOWNTREND
        score <= -12 -> MarketRegime.BEARISH_CORRECTION
        else -> MarketRegime.SIDEWAYS_RANGING
      }
    }

    // Reference regime from the last CLOSED evaluated bar, not today's live regime (no repaint).
    val referenceRegime = if (n - 3 >= startIdx) regimeAt(n - 3) else currentRegime
    var wins = 0
    var losses = 0
    var regimeMatchedBars = 0
    val netReturns = mutableListOf<Double>()
    var nextAllowedIdx = startIdx

    for (i in startIdx until (n - 2)) {
      val bar = candles[i]
      val prev = candles[i - 1]
      val price = bar.close.coerceAtLeast(1e-9)
      val rsi = rsiSeries[i]
      val hist = macdHist[i]
      val bbLower = bbSeries[i].third

      val barRegime = regimeAt(i)
      val regimeMatches = barRegime == referenceRegime ||
        (referenceRegime in setOf(MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH) &&
          barRegime in setOf(MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH)) ||
        (referenceRegime in setOf(MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND) &&
          barRegime in setOf(MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND))

      if (regimeMatches) regimeMatchedBars++
      if (i < nextAllowedIdx || !regimeMatches) continue

      val volStart = max(0, i - 20)
      var volSum = 0.0
      for (k in volStart until i) volSum += candles[k].volume
      val avgVol = volSum / max(1, i - volStart)
      val volSpike = if (avgVol > 0.0) bar.volume / avgVol else 1.0

      val atrStart = max(1, i - 13)
      var atrSum = 0.0
      for (k in atrStart..i) atrSum += trs[k]
      val atrI = max(price * 0.003, atrSum / max(1, i - atrStart + 1))

      val triggered = when (strategyId) {
        "MOMENTUM_IMPULSE" -> {
          val crossUp = ema9[i - 1] <= ema21[i - 1] && ema9[i] > ema21[i]
          val momentumCont = ema9[i] > ema21[i] && bar.close > bar.open && hist > 0.0 && volSpike >= 1.15
          (crossUp || momentumCont) && rsi in 48.0..74.0 && bar.close > ema50[i]
        }
        "EMA_PULLBACK_TREND" -> {
          val touchedEma21 = bar.low <= ema21[i] * 1.0035 || prev.low <= ema21[i - 1] * 1.0035
          bar.close >= ema50[i] * 0.995 && touchedEma21 && bar.close > bar.open && bar.close > ema9[i]
        }
        "OVERSOLD_SUPPORT_BOUNCE" -> {
          val discount = rsi <= 44.0 || bar.low <= bbLower * 1.004
          val rebound = bar.close > bar.open || (bar.close - bar.low) >= max(1e-9, bar.high - bar.low) * 0.45
          discount && rebound
        }
        "BEARISH_CAPITULATION_BOUNCE" -> {
          val lowerWick = min(bar.open, bar.close) - bar.low
          val rng = max(1e-9, bar.high - bar.low)
          rsi <= 34.0 && lowerWick >= rng * 0.35 && bar.close >= bar.open
        }
        else -> {
          (bar.close > ema9[i] && ema9[i] > ema21[i] && rsi in 44.0..70.0) ||
            (rsi <= 42.0 && bar.close > bar.open)
        }
      }

      if (!triggered) continue

      val entry = price
      val bep = computeExactBreakeven(entry, feeProfile)
      val slDist = (atrI * 1.10).coerceIn(entry * 0.006, entry * 0.045)
      val slPrice = entry - slDist
      val tpPrice = maxOf(bep * (1.0 + minNetFloorPct / 100.0), bep + slDist * 1.55)

      var outcomeWin: Boolean? = null
      var realizedNetPct = 0.0
      var exitIdx = min(n - 1, i + maxHoldBars)

      for (j in (i + 1)..exitIdx) {
        val fut = candles[j]
        if (fut.low <= slPrice) {
          outcomeWin = false
          realizedNetPct = computeNetProfitPct(entry, slPrice, feeProfile)
          exitIdx = j
          break
        }
        if (fut.high >= tpPrice) {
          outcomeWin = true
          realizedNetPct = computeNetProfitPct(entry, tpPrice, feeProfile)
          exitIdx = j
          break
        }
      }

      if (outcomeWin == null) {
        val closeExit = candles[exitIdx].close
        realizedNetPct = computeNetProfitPct(entry, closeExit, feeProfile)
        outcomeWin = realizedNetPct > 0.0 && closeExit >= bep
      }

      if (outcomeWin) wins++ else losses++
      netReturns += realizedNetPct
      nextAllowedIdx = exitIdx + 1
    }

    val total = wins + losses
    val winRate = if (total > 0) (wins.toDouble() / total.toDouble()) * 100.0 else 0.0
    val avgNet = if (netReturns.isNotEmpty()) netReturns.average() else 0.0
    val isEligible = isStrategyAccuracyEligible(total, winRate, avgNet)
    val reason = when {
      total == 0 ->
        "Belum ada pemicu lolos guardrail pada $regimeMatchedBars bar rezim ${currentRegime.labelId}."
      !isEligible ->
        "Win-Rate ${formatDecimal(winRate, 1)}% (${wins}W/${losses}L) & Avg Net ${CurrencyFormatter.formatSignedPercent(avgNet)} di bawah ambang aman."
      else ->
        "Tervalidasi ${wins}W/${losses}L (${formatDecimal(winRate, 1)}%, Avg ${CurrencyFormatter.formatSignedPercent(avgNet)}) pada ${min(n, clampedWindow)} bar."
    }

    return StrategyAccuracyRow(
      strategyId = strategyId,
      strategyName = strategyName,
      timeframe = timeframe,
      backtestBars = min(n, clampedWindow),
      regimeMatchedBars = regimeMatchedBars,
      backtestWins = wins,
      backtestLosses = losses,
      totalWins = wins,
      totalLosses = losses,
      totalTrades = total,
      winRatePct = winRate,
      avgNetProfitPct = avgNet,
      eligibilityStatus = if (isEligible) StrategyEligibilityStatus.LAYAK else StrategyEligibilityStatus.RISIKO_TINGGI,
      eligibilityReasonId = reason,
    )
  }

  private fun hasRecentBullishCross(fast: List<Double>, slow: List<Double>, lookback: Int): Boolean {
    if (fast.size < 2 || slow.size < 2 || fast.last() <= slow.last()) return false
    val start = max(1, fast.size - lookback)
    for (i in start until fast.size) {
      if (fast[i - 1] <= slow[i - 1] && fast[i] > slow[i]) {
        return true
      }
    }
    return false
  }

  private fun formatDecimal(value: Double, decimals: Int): String =
    CurrencyFormatter.formatDecimal(value, decimals)

  fun evaluateStructural4h(
    exchange: Exchange,
    symbol: String,
    candles4h: List<OhlcvCandle>,
    livePrice: Double,
    nowMs: Long = System.currentTimeMillis(),
  ): Structural4hSnapshot {
    val fourHoursMs = 4L * 3600L * 1000L
    val bucketStartMs = (nowMs / fourHoursMs) * fourHoursMs
    val nextCloseMs = bucketStartMs + fourHoursMs
    val secondsSinceClose = ((nowMs - bucketStartMs).coerceAtLeast(0L)) / 1000.0
    val bufferSatisfied = secondsSinceClose >= 3.0
    val remainingMin = kotlin.math.ceil((nextCloseMs - nowMs).coerceAtLeast(0L) / 60_000.0).toInt().coerceAtLeast(0)
    val wibFmt = SimpleDateFormat("HH:mm 'WIB'", Locale.US).apply {
      timeZone = TimeZone.getTimeZone("Asia/Jakarta")
    }
    val nextCloseWibLabel = wibFmt.format(Date(nextCloseMs))

    // [FIX: AUDIT-3] Sanitize malformed/NaN/Inf candles before structural 4H clustering
    val sorted = candles4h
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
    if (sorted.isEmpty()) {
      return Structural4hSnapshot(
        exchange = exchange,
        pair = symbol,
        entryBlockReason = "Menunggu candle 4H valid (kosong/NaN).",
        countdownToWibCloseMin = remainingMin,
        nextCloseWibLabel = nextCloseWibLabel,
      )
    }

    val bucketStartSec = bucketStartMs / 1000L
    val closed = sorted.filter { it.timestampSec < bucketStartSec }.ifEmpty {
      if (sorted.size > 3) sorted.dropLast(1) else sorted
    }
    val evalCandle = closed.last()
    val priorWindow = (if (closed.size > 1) closed.dropLast(1) else closed).takeLast(24)
    val tolerance = if (exchange == Exchange.INDODAX) 0.0035 else 0.0020

    val swingHighs = mutableListOf<Double>()
    val swingLows = mutableListOf<Double>()
    for (i in priorWindow.indices) {
      val leftH = if (i > 0) priorWindow[i - 1].high else priorWindow[i].high
      val rightH = if (i + 1 < priorWindow.size) priorWindow[i + 1].high else priorWindow[i].high
      if (priorWindow[i].high >= leftH && priorWindow[i].high >= rightH) swingHighs += priorWindow[i].high

      val leftL = if (i > 0) priorWindow[i - 1].low else priorWindow[i].low
      val rightL = if (i + 1 < priorWindow.size) priorWindow[i + 1].low else priorWindow[i].low
      if (priorWindow[i].low <= leftL && priorWindow[i].low <= rightL) swingLows += priorWindow[i].low
    }
    val rawR4h = cluster4hLevels(swingHighs.ifEmpty { priorWindow.map { it.high } }, tolerance, pickHigh = true)
    val rawS4h = cluster4hLevels(swingLows.ifEmpty { priorWindow.map { it.low } }, tolerance, pickHigh = false)
    val (r4h, s4h) = if (rawR4h <= rawS4h) {
      priorWindow.maxOf { it.high } to priorWindow.minOf { it.low }
    } else {
      rawR4h to rawS4h
    }

    val closes = closed.map { it.close }
    val ema21 = calculateEmaSeries(closes, 21).last()
    val ema50 = calculateEmaSeries(closes, 50).last()
    val rsi14 = calculateRsi14(closes, 14)
    val atr4h = max(1e-9, calculateAtr14(closed, 14))
    val atr4hPct = (atr4h / max(1e-9, evalCandle.close)) * 100.0
    val priorVols = closed.dropLast(1).takeLast(20).map { it.volume }
    val volMa20 = if (priorVols.isNotEmpty()) priorVols.average().coerceAtLeast(1e-9) else evalCandle.volume.coerceAtLeast(1e-9)
    val volRatio = evalCandle.volume / volMa20
    val volMultReq = if (exchange == Exchange.INDODAX) 1.3 else 1.5

    val range = max(1e-12, evalCandle.high - evalCandle.low)
    val body = abs(evalCandle.close - evalCandle.open)
    val upperWick = max(0.0, evalCandle.high - max(evalCandle.open, evalCandle.close))
    val lowerWick = max(0.0, min(evalCandle.open, evalCandle.close) - evalCandle.low)

    val lookbackDiv = closed.dropLast(1).takeLast(10)
    val priorHigh = lookbackDiv.maxOfOrNull { it.high } ?: evalCandle.high
    val priorLow = lookbackDiv.minOfOrNull { it.low } ?: evalCandle.low
    val prevClosesRsi = if (closes.size > 2) calculateRsi14(closes.dropLast(1), 14) else rsi14
    val bearDiv = evalCandle.high > priorHigh && rsi14 < prevClosesRsi
    val bullDiv = evalCandle.low < priorLow && rsi14 > prevClosesRsi

    val isBullTrap = evalCandle.high > r4h &&
      evalCandle.close <= r4h &&
      upperWick >= 0.50 * range &&
      body <= 0.40 * range &&
      (bearDiv || evalCandle.volume < volMa20 || (evalCandle.close < evalCandle.open && evalCandle.volume >= 1.5 * volMa20))

    val isBearSpring = evalCandle.low < s4h &&
      evalCandle.close >= s4h &&
      lowerWick >= 0.50 * range &&
      body <= 0.40 * range &&
      (bullDiv || evalCandle.volume < volMa20 || (evalCandle.close > evalCandle.open && evalCandle.volume >= 1.3 * volMa20))

    val isValidBull = evalCandle.close > r4h &&
      evalCandle.close > evalCandle.open &&
      (evalCandle.close - r4h) >= 0.15 * atr4h &&
      upperWick <= 0.30 * range &&
      evalCandle.volume >= volMultReq * volMa20 &&
      ema21 > ema50 &&
      rsi14 in 55.0..78.0

    val isValidBear = evalCandle.close < s4h &&
      evalCandle.close < evalCandle.open &&
      (s4h - evalCandle.close) >= 0.15 * atr4h &&
      lowerWick <= 0.30 * range &&
      evalCandle.volume >= volMultReq * volMa20 &&
      ema21 < ema50 &&
      rsi14 in 22.0..45.0

    val classification = when {
      isBullTrap -> Structural4hClassification.FALSE_BREAKOUT_TRAP
      isBearSpring -> Structural4hClassification.FALSE_BREAKDOWN_SPRING
      isValidBull -> Structural4hClassification.VALID_BREAKOUT_BULL
      isValidBear -> Structural4hClassification.VALID_BREAKOUT_BEAR
      else -> Structural4hClassification.NEUTRAL_RANGE
    }

    val channelSpan = max(1e-9, r4h - s4h)
    val isOversoldLower = classification == Structural4hClassification.NEUTRAL_RANGE &&
      evalCandle.close <= s4h + channelSpan * 0.25 &&
      rsi14 < 38.0

    val rawEntryPermitted = classification == Structural4hClassification.VALID_BREAKOUT_BULL ||
      classification == Structural4hClassification.FALSE_BREAKDOWN_SPRING ||
      isOversoldLower
    // [FIX: AUDIT-3] Block entries during 0-3s UTC 4H close rollover sync window
    val entryPermitted = rawEntryPermitted && bufferSatisfied

    val blockReason = when {
      !bufferSatisfied ->
        "Buffer rollover close 4H (0-3 detik) aktif — sinkronisasi data sebelum entry."
      entryPermitted -> ""
      classification == Structural4hClassification.FALSE_BREAKOUT_TRAP ->
        "Bull Trap 4H (FALSE_BREAKOUT_TRAP) terdeteksi — entry beli diblokir."
      classification == Structural4hClassification.VALID_BREAKOUT_BEAR ->
        "Breakdown Bearish 4H aktif — posisi beli ditahan ke mode defensif."
      else ->
        "Menunggu konfirmasi VALID_BREAKOUT_BULL, FALSE_BREAKDOWN_SPRING, atau RSI 4H < 38 di S_4H."
    }

    val safeLive = if (livePrice.isFinite() && livePrice > 0.0) livePrice else evalCandle.close
    val quote = exchange.quoteCurrencyForPair(symbol)
    val (t1Triggered, t1Type, t1Msg) = when {
      r4h > 0.0 && safeLive > r4h -> Triple(
        true,
        "R_4H",
        "Tier 1 Pre-Alert: Harga menembus R_4H (${CurrencyFormatter.formatPrice(r4h, quote)}) intra-candle. Tunggu close 4H ±${remainingMin}m ($nextCloseWibLabel).",
      )
      s4h > 0.0 && safeLive < s4h -> Triple(
        true,
        "S_4H",
        "Tier 1 Pre-Alert: Harga menyentuh S_4H (${CurrencyFormatter.formatPrice(s4h, quote)}) intra-candle. Pantau Spring hingga $nextCloseWibLabel.",
      )
      else -> Triple(false, "NONE", "")
    }

    return Structural4hSnapshot(
      exchange = exchange,
      pair = symbol,
      classification = classification,
      r4h = r4h.takeIf { it.isFinite() } ?: evalCandle.high,
      s4h = s4h.takeIf { it.isFinite() } ?: evalCandle.low,
      atr4h = atr4h.takeIf { it.isFinite() } ?: 0.0,
      atr4hPct = atr4hPct.takeIf { it.isFinite() } ?: 0.0,
      ema21_4h = ema21.takeIf { it.isFinite() } ?: evalCandle.close,
      ema50_4h = ema50.takeIf { it.isFinite() } ?: evalCandle.close,
      rsi14_4h = rsi14.takeIf { it.isFinite() } ?: 50.0,
      volumeRatio4h = volRatio.takeIf { it.isFinite() } ?: 1.0,
      isOversoldLowerRange = isOversoldLower,
      entryPermitted = entryPermitted,
      entryBlockReason = blockReason,
      crossExchangeConfirmed = true,
      tier1Triggered = t1Triggered,
      tier1PiercedLevelType = t1Type,
      tier1Message = t1Msg,
      tier2ConfirmedEvent = bufferSatisfied && classification != Structural4hClassification.NEUTRAL_RANGE,
      countdownToWibCloseMin = remainingMin,
      nextCloseWibLabel = nextCloseWibLabel,
    )
  }

  private fun cluster4hLevels(levels: List<Double>, toleranceFraction: Double, pickHigh: Boolean): Double {
    if (levels.isEmpty()) return 0.0
    val sorted = if (pickHigh) levels.sortedDescending() else levels.sorted()
    val clusters = mutableListOf<MutableList<Double>>()
    for (lvl in sorted) {
      val match = clusters.firstOrNull { cl ->
        val anchor = cl.first()
        anchor > 0.0 && abs(lvl - anchor) / anchor <= toleranceFraction
      }
      if (match != null) match += lvl else clusters += mutableListOf(lvl)
    }
    val best = clusters.maxWithOrNull(
      compareBy<MutableList<Double>> { it.size }.thenBy {
        val avg = it.average()
        if (pickHigh) avg else -avg
      },
    ) ?: return levels.average()
    return best.average()
  }

  companion object {
    const val MIN_LIVE_PRICE_SYNC_RATIO = 0.35
    const val MAX_LIVE_PRICE_SYNC_RATIO = 3.0

    val STABLECOIN_BASES: Set<String> = setOf(
      "USDT", "USDC", "BUSD", "TUSD", "DAI", "FDUSD", "USDE", "USDP",
      "IDRT", "EURT", "PAXG", "PYUSD", "GUSD", "FRAX", "LUSD", "SUSD",
    )
  }
}
