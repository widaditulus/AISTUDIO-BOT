package com.example

import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.RawLiquidityEngine
import com.example.data.bot.resolveSafetyOrderFillPrice
import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.ExchangeFeeRegistry
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.OhlcvCandle
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import java.util.Locale
import kotlin.math.max
import kotlin.math.sin
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP13 [P2] — Kajian kuantitatif tabrakan antara syarat Momentum (`vol >= 1.8x`)
 * dan Anti-Top Guard (`extension > 1.5 ATR`) menggunakan engine backtest WP10
 * pada split in-sample (train 1.000 bar) & out-of-sample (test 1.000 bar),
 * TANPA mengubah konstanta produksi K4.
 */
class Wp13MomentumConflictStudyTest {

  private val engine = QuantIndicatorEngine()
  private val settings = AppSettings()

  private fun generateBullMomentumSeries(
    startTsSec: Long,
    count: Int,
    seedPhase: Int,
    basePrice: Double = 100.0,
  ): Triple<List<OhlcvCandle>, List<OhlcvCandle>, List<OhlcvCandle>> {
    val c15 = ArrayList<OhlcvCandle>(count)
    var price = basePrice
    for (i in 0 until count) {
      val cyc = (i + seedPhase) % 24
      val ret = when {
        cyc in 0..4 -> -0.0022 + 0.0004 * sin(i.toDouble())
        cyc in 5..6 -> 0.0018
        cyc == 7 -> 0.0028  // vol ~1.62x, ext ~1.0-1.3 ATR (Opsi B)
        cyc == 8 -> 0.0048  // vol ~2.08x, ext ~1.15-1.42 ATR (Baseline + semua varian)
        cyc == 9 -> -0.0008
        cyc == 10 -> 0.0085 // vol ~2.30x, ext ~1.65-1.95 ATR, RSI <= 65 (Opsi A & C)
        cyc == 11 -> 0.0010
        cyc == 12 -> 0.0135 // vol ~2.60x, ext ~2.05-2.18 ATR, RSI ~67-70 (Opsi A saja sebelum koreksi)
        cyc in 13..16 -> -0.0052
        else -> 0.0012
      }
      val open = price
      val close = (open * (1.0 + ret)).coerceAtLeast(1.0)
      val high = maxOf(open, close) * (1.0 + 0.0068)
      val low = minOf(open, close) * (1.0 - 0.0062)
      val vol = when (cyc) {
        7 -> 1_780.0
        8 -> 2_300.0
        10 -> 2_550.0
        12 -> 2_950.0
        else -> 1_000.0 + (i % 5) * 40.0
      }
      price = close
      c15.add(OhlcvCandle(startTsSec + i * ShortTimeframe.M15.durationSec, open, high, low, close, vol))
    }

    val endTs = c15.last().timestampSec + ShortTimeframe.M15.durationSec
    val c4h = (0 until 260).map { i ->
      val p = 80.0 + i * 0.45
      OhlcvCandle(endTs - (260 - i) * MacroTimeframe.H4.durationSec, p - 0.3, p + 0.6, p - 0.4, p, 500.0)
    }
    val c1d = (0 until 260).map { i ->
      val p = 70.0 + i * 0.55
      OhlcvCandle(endTs - (260 - i) * MacroTimeframe.D1.durationSec, p - 0.4, p + 0.8, p - 0.5, p, 800.0)
    }
    return Triple(c15, c4h, c1d)
  }

  private data class StudyMetrics(
    val label: String,
    val rawMomentumPassCount: Int,
    val antiTopCollisionCount: Int,
    val tradesExecuted: Int,
    val wins: Int,
    val stuckCount: Int,
    val avgNetPct: Double,
    val maxDrawdownPct: Double,
  ) {
    val collisionRatePct: Double
      get() = if (rawMomentumPassCount > 0) (antiTopCollisionCount.toDouble() / rawMomentumPassCount) * 100.0 else 0.0
    val winRatePct: Double
      get() = if (tradesExecuted > 0) (wins.toDouble() / tradesExecuted) * 100.0 else 0.0
  }

  private fun evaluateVariant(
    label: String,
    candles15: List<OhlcvCandle>,
    candles4h: List<OhlcvCandle>,
    candles1d: List<OhlcvCandle>,
    minVolRatio: Double,
    maxAtrExtension: Double,
    maxRsiGate: Double = 72.0,
  ): StudyMetrics {
    val analyzer = MarketStructureAnalyzer(engine)
    val rawEngine = RawLiquidityEngine(engine, analyzer)
    val costGuard = MultiExchangeCostGuard()
    val feeProfile = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT")
    val costSchedule = costGuard.resolveCostSchedule(Exchange.BINANCE, feeProfile)

    var rawMomPass = 0
    var collisions = 0
    var wins = 0
    var losses = 0
    var stuck = 0
    val returns = mutableListOf<Double>()
    var nextAllowed = 25
    var equity = 100.0
    var peakEquity = 100.0
    var maxDd = 0.0

    val n = candles15.size
    for (i in 25 until (n - 1)) {
      val slice15 = candles15.subList(max(0, i + 1 - 240), i + 1)
      val evalBar = candles15[i]
      val raw = rawEngine.evaluateClosedCandleMicrostructure(
        exchange = Exchange.BINANCE,
        pair = "SOL/USDT",
        candles = slice15,
        includesLiveFormingCandle = false,
      )
      val closes = slice15.map { it.close }
      val ema9 = engine.calculateEmaSeries(closes, 9).last()
      val ema21 = engine.calculateEmaSeries(closes, 21).last()
      val rsi = engine.calculateRsi14(closes, 14)
      val vol = engine.calculateVolumeSpike(slice15).takeIf { it.isFinite() && it > 0.0 } ?: raw.volumeRatio
      val macroOk = engine.computeLongTermTrend(MacroTimeframe.H4, candles4h, candles4h.last().close).direction == MacroDirection.UPTREND &&
        engine.computeLongTermTrend(MacroTimeframe.D1, candles1d, candles1d.last().close).direction == MacroDirection.UPTREND

      val momentumCore = !raw.isBullTrapDetected && macroOk && rsi in 55.0..maxRsiGate &&
        ema9 > ema21 && evalBar.close > ema9 && vol >= minVolRatio

      if (momentumCore) {
        rawMomPass++
        if (raw.extensionAboveSwingLowAtr > maxAtrExtension) {
          collisions++
        }
      }

      if (i < nextAllowed) continue
      val triggered = momentumCore && raw.extensionAboveSwingLowAtr <= maxAtrExtension
      if (!triggered) continue

      val slipPct = ExchangeFeeRegistry.estimateExecutionSlippagePct(0.6, isMarketOrder = true)
      val entryPx = candles15[i + 1].open * (1.0 + slipPct / 100.0)
      var deployed = CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT[0].toDouble()
      var trancheCount = 1
      var avgEntry = entryPx
      var lastPx = entryPx
      var minExit = costGuard.computeMinProfitableLongSellPrice(avgEntry, costSchedule)
      var closed = false
      for (j in (i + 1) until n) {
        val fut = candles15[j]
        if (fut.high >= minExit) {
          val exitPx = max(fut.open, minExit)
          val net = costGuard.computeNetReturnPct(avgEntry, exitPx, costSchedule)
          if (net > 0.0) wins++ else losses++
          equity += deployed * (net / 100.0)
          if (equity > peakEquity) peakEquity = equity
          returns += net
          nextAllowed = j + 1
          closed = true
          break
        }
        if (trancheCount in 1..3) {
          val triggerPx = lastPx * (1.0 - 2.5 / 100.0)
          val fillRaw = resolveSafetyOrderFillPrice(fut.open, fut.low, triggerPx)
          if (fillRaw != null) {
            val fillPx = fillRaw * (1.0 + slipPct / 100.0)
            val soPct = CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT[trancheCount].toDouble()
            val newDeployed = deployed + soPct
            avgEntry = ((deployed * avgEntry) + (soPct * fillPx)) / newDeployed
            deployed = newDeployed
            lastPx = fillPx
            trancheCount++
            minExit = costGuard.computeMinProfitableLongSellPrice(avgEntry, costSchedule)
          }
        }
        val flt = costGuard.computeNetReturnPct(avgEntry, fut.low, costSchedule)
        val mark = equity + deployed * (flt / 100.0)
        if (mark < peakEquity) maxDd = max(maxDd, ((peakEquity - mark) / peakEquity) * 100.0)
      }
      if (!closed) {
        stuck++
        nextAllowed = n
      }
    }

    return StudyMetrics(
      label = label,
      rawMomentumPassCount = rawMomPass,
      antiTopCollisionCount = collisions,
      tradesExecuted = wins + losses,
      wins = wins,
      stuckCount = stuck,
      avgNetPct = if (returns.isNotEmpty()) returns.average() else 0.0,
      maxDrawdownPct = maxDd,
    )
  }

  @Test
  fun study_momentumVolumeVsAntiTopCollision_onSplitTrainAndOutOfSampleSets() {
    val (train15, train4h, train1d) = generateBullMomentumSeries(1_700_000_000L, count = 1_000, seedPhase = 0, basePrice = 100.0)
    val (test15, test4h, test1d) = generateBullMomentumSeries(1_702_000_000L, count = 1_000, seedPhase = 5, basePrice = 135.0)

    // Konfirmasi paritas panggilan WP10 langsung pada baseline produksi (tanpa ubah konstanta K4)
    val prodBacktest = engine.computeRollingStrategyBacktest(
      currentRegime = com.example.model.MarketRegime.STRONG_BULLISH,
      candles15m = train15,
      candles1h = train15,
      candles1d = train1d,
      feeProfile = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT"),
      evalWindowBars = 1_000,
    )
    val prodMomRow = prodBacktest.first { it.strategyId == ScalpingStrategy.MOMENTUM_IMPULSE.name }

    val splits = listOf(
      "TRAIN_1000" to Triple(train15, train4h, train1d),
      "OOS_TEST_1000" to Triple(test15, test4h, test1d),
    )

    val reportLines = mutableListOf<String>()
    reportLines += "PROD_WP10_BASELINE_MOMENTUM_ROW: bars=${prodMomRow.backtestBars} trades=${prodMomRow.totalTrades} wr=${String.format(Locale.US, "%.1f", prodMomRow.winRatePct)}% stuck=${prodMomRow.stuckPositionsCount} maxDd=${String.format(Locale.US, "%.2f", prodMomRow.maxDrawdownPct)}%"

    var baselineCollisionsTotal = 0
    for ((splitName, data) in splits) {
      val (c15, c4h, c1d) = data
      val variants = listOf(
        evaluateVariant("Baseline (vol>=1.8x, ATR<=1.5)", c15, c4h, c1d, 1.8, RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR, 72.0),
        evaluateVariant("Opsi A (vol>=1.8x, ATR<=2.2)", c15, c4h, c1d, 1.8, 2.2, 72.0),
        evaluateVariant("Opsi B (vol>=1.5x, ATR<=1.5)", c15, c4h, c1d, 1.5, 1.5, 72.0),
        evaluateVariant("Opsi C (vol>=1.8x, ATR<=2.0, RSI<=66)", c15, c4h, c1d, 1.8, 2.0, 66.0),
      )
      baselineCollisionsTotal += variants.first().antiTopCollisionCount
      for (v in variants) {
        reportLines += "$splitName | ${v.label} | rawPass=${v.rawMomentumPassCount} | collisions=${v.antiTopCollisionCount} (${String.format(Locale.US, "%.1f", v.collisionRatePct)}%) | trades=${v.tradesExecuted} | wr=${String.format(Locale.US, "%.1f", v.winRatePct)}% | avgNet=${String.format(Locale.US, "%.2f", v.avgNetPct)}% | stuck=${v.stuckCount} | maxDD=${String.format(Locale.US, "%.2f", v.maxDrawdownPct)}%"
      }
    }

    reportLines.forEach { println("WP13_STUDY: $it") }
    assertTrue("Konstanta produksi K4 tetap utuh (MAX_EXTENSION_FROM_SWING_LOW_ATR == 1.5)", RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR == 1.5)
    assertTrue("Studi wajib menguji >= 1.000 bar pada WP10 backtest", prodMomRow.backtestBars >= 1_000)
    assertTrue("Studi harus mengukur tabrakan nyata (> 0)", baselineCollisionsTotal > 0)
  }
}
