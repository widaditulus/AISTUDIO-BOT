package com.example.data.bot

import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.BacktestSimulationReport
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.OhlcvCandle
import java.util.Locale
import kotlin.math.max

/**
 * Historical Walk-Forward Quant Backtest Simulator.
 *
 * STRICT RULES:
 * - Evaluates strictly sequentially on closed candles (`candles.dropLast(1)`), with ZERO look-ahead leakage.
 * - Uses `RawLiquidityEngine` + `MultiExchangeCostGuard` (+0.80% pure net profit floor after fees, taxes & slippage).
 * - Never sells Spot / Long at BEP or loss during temporary drawdowns; holds in Recovery until
 *   `minProfitableExitPrice` clears, accurately tracking `Max Floating Drawdown %` and longest Recovery Hold time.
 */
/**
 * SO fill must be the exchange-triggered price, never the candle's best low:
 * gap down fills at open; otherwise at the trigger price.
 */
internal fun resolveSafetyOrderFillPrice(
  barOpen: Double,
  barLow: Double,
  triggerPrice: Double,
): Double? {
  if (barLow > triggerPrice) return null
  return minOf(barOpen, triggerPrice)
}

class BacktestSimulator(
  private val indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
  private val structureAnalyzer: MarketStructureAnalyzer = MarketStructureAnalyzer(indicatorEngine),
  private val rawLiquidityEngine: RawLiquidityEngine = RawLiquidityEngine(indicatorEngine, structureAnalyzer),
  private val costGuard: MultiExchangeCostGuard = MultiExchangeCostGuard(),
) {

  fun runWalkForwardSimulation(
    exchange: Exchange,
    pair: String,
    timeframeLabel: String,
    candles: List<OhlcvCandle>,
    initialCapital: Double,
    feeProfile: ExchangeFeeProfile,
    usedLiveExchangeData: Boolean = true,
    includesLiveFormingCandle: Boolean = true,
    useCapitalPlanTranches: Boolean = false,
    safetyOrderDropPct: Double = 2.5,
  ): BacktestSimulationReport {
    val quote = exchange.quoteCurrencyForPair(pair)
    val safeCapital = initialCapital.takeIf { it.isFinite() && it > 0.0 }
      ?: if (quote.equals("IDR", ignoreCase = true)) 1_000_000.0 else 100.0

    val closed = structureAnalyzer.closedSlice(
      candles = candles,
      includesLiveFormingCandle = includesLiveFormingCandle,
    )
    if (closed.size < RawLiquidityEngine.MIN_CLOSED_CANDLES + 2) {
      return BacktestSimulationReport(
        exchange = exchange,
        pair = pair,
        timeframeLabel = timeframeLabel,
        quoteCurrency = quote,
        candlesEvaluated = closed.size,
        initialCapital = safeCapital,
        totalNetProfitValue = 0.0,
        totalNetProfitPct = 0.0,
        totalTradesExecuted = 0,
        winningTrades = 0,
        winRateRiilPct = 0.0,
        trapsAvoidedCount = 0,
        maxFloatingDrawdownPct = 0.0,
        maxRecoveryHoldCandles = 0,
        maxRecoveryHoldDurationLabel = "0 candle",
        usedLiveExchangeData = usedLiveExchangeData,
        summaryNote = "Data candle tertutup belum cukup (${closed.size} candle) untuk backtest walk-forward.",
      )
    }

    val schedule = costGuard.resolveCostSchedule(exchange, feeProfile)
    val simWindow = closed.takeLast(MAX_BACKTEST_CANDLES)
    var cashBalance = safeCapital
    var peakEquity = safeCapital
    var maxFloatingDrawdownPct = 0.0

    var openEntryPrice = 0.0
    var openTargetExitPrice = 0.0
    var openMarginCapital = 0.0
    var openEntryBarIdx = -1
    var isPositionOpen = false
    var openSlotBudget = 0.0
    var openTrancheCount = 0
    var openLastEntryPrice = 0.0

    var tradesExecuted = 0
    var winningTrades = 0
    var trapsAvoided = 0
    var costRejected = 0
    var maxHoldCandles = 0
    var maxTrancheReached = 0

    for (idx in RawLiquidityEngine.MIN_CLOSED_CANDLES until simWindow.size) {
      val bar = simWindow[idx]

      if (isPositionOpen) {
        val holdCandles = (idx - openEntryBarIdx).coerceAtLeast(1)
        if (holdCandles > maxHoldCandles) {
          maxHoldCandles = holdCandles
        }

        val targetHit = bar.high >= openTargetExitPrice

        if (targetHit) {
          val exitPx = openTargetExitPrice
          val netReturnPct = costGuard.computeNetReturnPct(
            entryPrice = openEntryPrice,
            exitPrice = exitPx,
            schedule = schedule,
          )
          val netVal = openMarginCapital * (netReturnPct / 100.0)
          cashBalance = (cashBalance + openMarginCapital + netVal).coerceAtLeast(0.0)
          tradesExecuted += 1
          if (netVal > 0.0) winningTrades += 1
          isPositionOpen = false
        } else {
          // Optional live-like 4-tranche recovery: T1 20%, then SO2 20%, SO3 30%, SO4 30%.
          if (useCapitalPlanTranches && openTrancheCount in 1..3) {
            val triggerPrice = if (openLastEntryPrice > 0.0) {
              openLastEntryPrice * (1.0 - safetyOrderDropPct / 100.0)
            } else {
              0.0
            }
            val fillPx = resolveSafetyOrderFillPrice(bar.open, bar.low, triggerPrice)
            if (fillPx != null && triggerPrice > 0.0) {
              val nextPct = CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT[openTrancheCount]
              val soCap = minOf(openSlotBudget * nextPct / 100.0, cashBalance)
              if (soCap > 0.0) {
                val newTotal = openMarginCapital + soCap
                openEntryPrice = (
                  (openMarginCapital * openEntryPrice) + (soCap * fillPx)
                  ) / newTotal
                openMarginCapital = newTotal
                cashBalance -= soCap
                openLastEntryPrice = fillPx
                openTrancheCount += 1
                maxTrancheReached = max(maxTrancheReached, openTrancheCount)
                openTargetExitPrice = costGuard.computeMinProfitableLongSellPrice(openEntryPrice, schedule)
              }
            }
          }
          val worstMarkPrice = bar.low
          val floatingPct = costGuard.computeNetReturnPct(
            entryPrice = openEntryPrice,
            exitPrice = worstMarkPrice,
            schedule = schedule,
          )
          val markEquity = cashBalance + openMarginCapital * (1.0 + floatingPct / 100.0)
          if (markEquity < peakEquity && peakEquity > 0.0) {
            val dd = ((peakEquity - markEquity) / peakEquity) * 100.0
            maxFloatingDrawdownPct = max(maxFloatingDrawdownPct, dd)
          }
        }

        if (cashBalance > peakEquity && !isPositionOpen) {
          peakEquity = cashBalance
        }
        continue
      }

      // No open position: run causal closed-candle RawLiquidityEngine on bars [0..idx]
      val causalWindow = simWindow.subList(maxOf(0, idx - 56), idx + 1)
      val eval = rawLiquidityEngine.evaluateClosedCandleMicrostructure(
        exchange = exchange,
        pair = pair,
        candles = causalWindow,
        includesLiveFormingCandle = false,
      )

      if (eval.isBullTrapDetected || eval.isBlockedByAntiTopGuard) {
        trapsAvoided += 1
        continue
      }

      if (eval.isLongEntryAuthorized) {
        val entryPx = eval.evaluatedClosePrice
        if (!entryPx.isFinite() || entryPx <= 0.0) continue

        val costCheck = costGuard.validateEntryNetUpside(
          exchange = exchange,
          entryPrice = entryPx,
          nearestStructuralTargetPrice = eval.nearestStructuralTargetPrice,
          feeProfile = feeProfile,
        )
        if (!costCheck.allowed) {
          costRejected += 1
          continue
        }

        val targetExit = costGuard.computeMinProfitableLongSellPrice(entryPx, schedule)
        val allocation = cashBalance
        if (allocation > 0.0) {
          val firstCap = if (useCapitalPlanTranches) {
            allocation * 0.20
          } else {
            allocation
          }
          openSlotBudget = allocation
          openTrancheCount = 1
          openLastEntryPrice = entryPx
          maxTrancheReached = max(maxTrancheReached, 1)
          openMarginCapital = firstCap
          cashBalance -= firstCap
          openEntryPrice = entryPx
          openTargetExitPrice = targetExit
          openEntryBarIdx = idx
          isPositionOpen = true
        }
      }
    }

    val unrealizedMarkNetVal = if (isPositionOpen) {
      val lastClose = simWindow.last().close
      val netPct = costGuard.computeNetReturnPct(
        entryPrice = openEntryPrice,
        exitPrice = lastClose,
        schedule = schedule,
      )
      val markEquity = cashBalance + openMarginCapital * (1.0 + netPct / 100.0)
      if (markEquity < peakEquity && peakEquity > 0.0) {
        maxFloatingDrawdownPct = max(maxFloatingDrawdownPct, ((peakEquity - markEquity) / peakEquity) * 100.0)
      }
      openMarginCapital + (openMarginCapital * (netPct / 100.0))
    } else {
      0.0
    }

    // Mark-to-market: an open position counts at its current net value, not at cost.
    val totalEquityValue = cashBalance + unrealizedMarkNetVal
    val realizedNetValue = totalEquityValue - safeCapital
    val totalNetPct = if (safeCapital > 0.0) (realizedNetValue / safeCapital) * 100.0 else 0.0
    val winRate = if (tradesExecuted > 0) (winningTrades.toDouble() / tradesExecuted.toDouble()) * 100.0 else 0.0
    val durationLabel = formatRecoveryDuration(maxHoldCandles, timeframeLabel)

    val summaryNote = buildString {
      append("Simulasi kausal ${simWindow.size} candle tertutup ($timeframeLabel) • ")
      append("Fee + Pajak + Slippage ${exchange.displayName} & lantai +0.80% net diterapkan")
      if (isPositionOpen) {
        val floatingOnlyVal = unrealizedMarkNetVal - openMarginCapital
        val floatingPct = if (openMarginCapital > 0.0) (floatingOnlyVal / openMarginCapital) * 100.0 else 0.0
        append(" • 1 posisi masih HOLDING_RECOVERY (${String.format(Locale.US, "%.2f", floatingPct)}% floating, tidak dijual rugi)")
      }
    }

    return BacktestSimulationReport(
      exchange = exchange,
      pair = pair,
      timeframeLabel = timeframeLabel,
      quoteCurrency = quote,
      candlesEvaluated = simWindow.size,
      initialCapital = safeCapital,
      totalNetProfitValue = realizedNetValue,
      totalNetProfitPct = totalNetPct,
      totalTradesExecuted = tradesExecuted,
      winningTrades = winningTrades,
      winRateRiilPct = winRate,
      trapsAvoidedCount = trapsAvoided,
      maxFloatingDrawdownPct = maxFloatingDrawdownPct,
      maxRecoveryHoldCandles = maxHoldCandles,
      maxRecoveryHoldDurationLabel = durationLabel,
      usedLiveExchangeData = usedLiveExchangeData,
      summaryNote = summaryNote,
      danglingPositionsCount = if (isPositionOpen) 1 else 0,
      costRejectedCount = costRejected,
      maxTrancheCountReached = maxTrancheReached,
    )
  }

  private fun formatRecoveryDuration(candles: Int, timeframeLabel: String): String {
    if (candles <= 0) return "0 candle"
    val minutesPerCandle = when (timeframeLabel.trim().lowercase(Locale.US)) {
      "5m" -> 5
      "10m" -> 10
      "15m" -> 15
      "1h", "60m" -> 60
      "4h" -> 240
      "1d" -> 1440
      else -> 15
    }
    val totalMinutes = candles * minutesPerCandle
    val hours = totalMinutes / 60
    val mins = totalMinutes % 60
    return if (hours >= 24) {
      val days = hours / 24
      val remH = hours % 24
      "$candles candle (~${days}h ${remH}j)"
    } else if (hours > 0) {
      "$candles candle (~${hours}j ${mins}m)"
    } else {
      "$candles candle (~${mins}m)"
    }
  }

  companion object {
    const val MAX_BACKTEST_CANDLES = 300
  }
}
