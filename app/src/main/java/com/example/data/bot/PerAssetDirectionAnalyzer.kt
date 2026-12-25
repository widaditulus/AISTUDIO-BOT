package com.example.data.bot

import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.OhlcvCandle
import com.example.model.PerAssetDirectionalReport
import com.example.util.CurrencyFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Per-Asset Quantitative Direction & Walk-Forward Micro-Backtest Analyzer.
 *
 * Runs purely on `Dispatchers.IO` against closed candles (`index - 2`) with ZERO look-ahead bias.
 * Produces the 5 concise, unambiguous Indonesian insights displayed beneath the chart without
 * altering chart dimensions, TF bar layout, or using lagging EMA/RSI/BB as trade triggers.
 */
class PerAssetDirectionAnalyzer(
  private val indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
  private val structureAnalyzer: MarketStructureAnalyzer = MarketStructureAnalyzer(indicatorEngine),
  private val rawLiquidityEngine: RawLiquidityEngine = RawLiquidityEngine(indicatorEngine, structureAnalyzer),
  private val costGuard: MultiExchangeCostGuard = MultiExchangeCostGuard(),
) {

  fun analyzeAsset(
    exchange: Exchange,
    pair: String,
    timeframeLabel: String,
    candles: List<OhlcvCandle>,
    feeProfile: ExchangeFeeProfile,
    bestBidAsk: Pair<Double, Double>? = null,
    includesLiveFormingCandle: Boolean = true,
  ): PerAssetDirectionalReport {
    val modeLabel = "SPOT"
    val quote = exchange.quoteCurrencyForPair(pair)

    val liquidityEval = rawLiquidityEngine.evaluateClosedCandleMicrostructure(
      exchange = exchange,
      pair = pair,
      candles = candles,
      includesLiveFormingCandle = includesLiveFormingCandle,
    )

    val closed = structureAnalyzer.closedSlice(
      candles = candles,
      includesLiveFormingCandle = includesLiveFormingCandle,
    )
    val evalPrice = liquidityEval.evaluatedClosePrice
      .takeIf { it.isFinite() && it > 0.0 }
      ?: closed.lastOrNull()?.close
      ?: 0.0

    val walkForward = runCausalWalkForwardMicroCheck(
      exchange = exchange,
      pair = pair,
      closedCandles = closed,
      feeProfile = feeProfile,
    )

    val directionLabel = when {
      liquidityEval.isLongEntryAuthorized -> "LONG"
      liquidityEval.isBullTrapDetected || liquidityEval.isBlockedByAntiTopGuard -> "STANDBY (BLOKIR PUCUK)"
      else -> "STANDBY (NETRAL)"
    }

    val rawTargetPrice = liquidityEval.nearestStructuralTargetPrice.takeIf { it.isFinite() && it > 0.0 }
    val targetIsFallback = liquidityEval.isTargetFallback || rawTargetPrice == null
    val targetPrice = rawTargetPrice ?: evalPrice * 1.02

    val refEntry = liquidityEval.recommendedEntryPrice
      .takeIf { it.isFinite() && it > 0.0 }
      ?: evalPrice

    val costCheck = costGuard.validateEntryNetUpside(
      exchange = exchange,
      entryPrice = refEntry,
      nearestStructuralTargetPrice = targetPrice,
      feeProfile = feeProfile,
    )

    val rawInvalidationPrice = liquidityEval.invalidationLevelPrice.takeIf { it.isFinite() && it > 0.0 }
    val invalidationIsFallback = liquidityEval.isInvalidationFallback || rawInvalidationPrice == null
    val invalidationPrice = rawInvalidationPrice ?: evalPrice * 0.988

    val point1 = "[${exchange.displayName} · $modeLabel] $pair · $timeframeLabel → $directionLabel (Skor ${liquidityEval.confidencePct}/100)"

    val wfSummary = if (walkForward.tradesCount > 0) {
      " · Walk-Forward 150-Candle: ${walkForward.wins}W/${walkForward.losses}L/${walkForward.timeouts}T (Win ${"%.0f".format(Locale.US, walkForward.winRatePct)}%, Net ${formatSignedPct(walkForward.cumulativeNetPct)})"
    } else {
      " · Walk-Forward 150-Candle: Selektif (0 entry paksa)"
    }
    val spreadNote = if (bestBidAsk != null && bestBidAsk.first > 0.0 && bestBidAsk.second >= bestBidAsk.first) {
      val midPrice = (bestBidAsk.second + bestBidAsk.first) / 2.0
      val spreadPct = if (midPrice > 0.0) ((bestBidAsk.second - bestBidAsk.first) / midPrice) * 100.0 else 0.0
      " · Spread ${"%.2f".format(Locale.US, spreadPct)}%"
    } else {
      ""
    }
    val point2 = "Jejak Likuiditas: ${liquidityEval.triggerType.labelId} (Vol ${"%.1f".format(Locale.US, liquidityEval.volumeRatio)}x SMA20, Ext +${"%.2f".format(Locale.US, liquidityEval.extensionAboveSwingLowAtr)}x ATR)$wfSummary$spreadNote"

    val exitFloorPct = MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT
    val entryFloorPct = FullMarketScreener.MIN_ENTRY_EXPECTED_NET_PCT
    val floorStatus = when {
      costCheck.allowed && costCheck.netUpsidePct >= entryFloorPct ->
        "LULUS Exit ≥ +${"%.2f".format(Locale.US, exitFloorPct)}% & Entry ≥ +${"%.2f".format(Locale.US, entryFloorPct)}%"
      costCheck.allowed ->
        "LULUS Exit ≥ +${"%.2f".format(Locale.US, exitFloorPct)}% (< Entry +${"%.2f".format(Locale.US, entryFloorPct)}%)"
      else ->
        "DI BAWAH Exit +${"%.2f".format(Locale.US, exitFloorPct)}% (TAHAN)"
    }
    val targetTag = if (targetIsFallback) " [Estimasi ATR Fallback]" else ""
    val point3 = "Target Likuiditas: ${CurrencyFormatter.formatPrice(targetPrice, quote)}$targetTag · Potensi Net ${formatSignedPct(costCheck.netUpsidePct)} ($floorStatus, Min Exit ${CurrencyFormatter.formatPrice(costCheck.minProfitableExitPrice, quote)})"

    val invalidationSide = "Full-Body Close <"
    val swingRefLabel = "Swing Low"
    val swingRefPrice = liquidityEval.priorSwingLow
    val invTag = if (invalidationIsFallback) " [Estimasi Fallback]" else ""
    val point4 = "Invalidasi Struktur: $invalidationSide ${CurrencyFormatter.formatPrice(invalidationPrice, quote)}$invTag ($swingRefLabel ${CurrencyFormatter.formatPrice(swingRefPrice, quote)})"

    val oiInfo = ""
    val point5 = "Aksi Bot: ${liquidityEval.statusLabelId}$oiInfo · Skor bersifat heuristik (bukan probabilitas menang). Indikator chart (EMA/RSI/BB) hanya referensi visual pasif."

    return PerAssetDirectionalReport(
      exchange = exchange,
      pair = pair,
      timeframeLabel = timeframeLabel,
      marketModeLabel = modeLabel,
      directionLabel = directionLabel,
      confidencePct = liquidityEval.confidencePct,
      point1Header = point1,
      point2Proof = point2,
      point3Target = point3,
      point4Invalidation = point4,
      point5BotStatus = point5,
      walkForwardSampleTrades = walkForward.tradesCount,
      walkForwardNetWinRatePct = walkForward.winRatePct,
      walkForwardNetProfitPct = walkForward.cumulativeNetPct,
      evaluatedAtMillis = System.currentTimeMillis(),
      walkForwardWins = walkForward.wins,
      walkForwardLosses = walkForward.losses,
      walkForwardTimeouts = walkForward.timeouts,
    )
  }

  private data class MicroWalkForwardSummary(
    val tradesCount: Int,
    val wins: Int,
    val losses: Int,
    val timeouts: Int,
    val winRatePct: Double,
    val cumulativeNetPct: Double,
  )

  private fun runCausalWalkForwardMicroCheck(
    exchange: Exchange,
    pair: String,
    closedCandles: List<OhlcvCandle>,
    feeProfile: ExchangeFeeProfile,
  ): MicroWalkForwardSummary {
    if (closedCandles.size < RawLiquidityEngine.MIN_CLOSED_CANDLES + 4) {
      return MicroWalkForwardSummary(0, 0, 0, 0, 0.0, 0.0)
    }
    val evalTail = closedCandles.takeLast(MAX_WALK_FORWARD_CANDLES)
    val schedule = costGuard.resolveCostSchedule(exchange, feeProfile)
    var trades = 0
    var wins = 0
    var losses = 0
    var timeouts = 0
    var cumNet = 0.0
    var idx = RawLiquidityEngine.MIN_CLOSED_CANDLES
    while (idx < evalTail.lastIndex - 1) {
      val window = evalTail.subList(maxOf(0, idx - 48), idx + 1)
      val signal = rawLiquidityEngine.evaluateClosedCandleMicrostructure(
        exchange = exchange,
        pair = pair,
        candles = window,
        includesLiveFormingCandle = false,
      )
      if (signal.isLongEntryAuthorized) {
        val entry = signal.evaluatedClosePrice
        val targetFloor = costGuard.computeMinProfitableLongSellPrice(entry, schedule)
        val slPrice = signal.invalidationLevelPrice.takeIf { it.isFinite() && it > 0.0 }
          ?: entry * 0.985
        val upsideCheck = costGuard.validateEntryNetUpside(
          exchange = exchange,
          entryPrice = entry,
          nearestStructuralTargetPrice = signal.nearestStructuralTargetPrice,
          feeProfile = feeProfile,
        )
        if (upsideCheck.allowed && entry > 0.0) {
          val horizonEnd = minOf(evalTail.lastIndex, idx + WALK_FORWARD_HORIZON_CANDLES)
          var exitBarIdx = horizonEnd
          var exitPrice = evalTail[horizonEnd].close
          var outcome = WalkForwardOutcome.TIMEOUT

          for (f in (idx + 1)..horizonEnd) {
            val bar = evalTail[f]
            // Conservative intra-bar check: SL always evaluated BEFORE TP to avoid look-ahead optimism
            val hitSl = bar.low <= slPrice
            val hitTp = bar.high >= targetFloor
            if (hitSl) {
              exitPrice = slPrice
              exitBarIdx = f
              outcome = WalkForwardOutcome.LOSS
              break
            } else if (hitTp) {
              // Fill at exact targetFloor (never optimistic bar.close)
              exitPrice = targetFloor
              exitBarIdx = f
              outcome = WalkForwardOutcome.WIN
              break
            }
          }

          val netPct = costGuard.computeNetReturnPct(entry, exitPrice, schedule)
          trades += 1
          when (outcome) {
            WalkForwardOutcome.WIN -> if (netPct > 0.0) wins += 1 else losses += 1
            WalkForwardOutcome.LOSS -> losses += 1
            WalkForwardOutcome.TIMEOUT -> {
              timeouts += 1
              if (netPct > 0.0) wins += 1 else losses += 1
            }
          }
          cumNet += netPct
          idx = exitBarIdx + 1
          continue
        }
      }
      idx += 1
    }
    val winRate = if (trades > 0) (wins.toDouble() / trades.toDouble()) * 100.0 else 0.0
    return MicroWalkForwardSummary(
      tradesCount = trades,
      wins = wins,
      losses = losses,
      timeouts = timeouts,
      winRatePct = winRate,
      cumulativeNetPct = cumNet,
    )
  }

  private enum class WalkForwardOutcome {
    WIN,
    LOSS,
    TIMEOUT,
  }

  private fun formatSignedPct(value: Double): String {
    val safe = if (value.isFinite()) value else 0.0
    val sign = if (safe >= 0.0) "+" else "-"
    return "$sign${"%.2f".format(Locale.US, abs(safe))}%"
  }

  companion object {
    const val MAX_WALK_FORWARD_CANDLES = 150
    const val WALK_FORWARD_HORIZON_CANDLES = 16
  }
}
