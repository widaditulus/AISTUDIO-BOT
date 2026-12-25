package com.example.data.bot

import com.example.data.quant.FairValueGapZone
import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.MssType
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.OhlcvCandle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

enum class ExchangeExecutionCapability {
  SPOT_ONLY,
}

enum class DowntrendActionType {
  NONE,
  DECOUPLING_SPOT_LONG,
  CAPITULATION_BOUNCE_LONG,
  HOLD_CAPITAL_WAIT,
}

data class DeathCrossEvaluation(
  val is1hDeathCross: Boolean,
  val is4hDeathCross: Boolean,
  val isMacroDeathCrossConfirmed: Boolean,
  val ema50_1h: Double,
  val ema200_1h: Double,
  val ema50_4h: Double,
  val ema200_4h: Double,
)

data class DowntrendStrategyDecision(
  val action: DowntrendActionType,
  val capability: ExchangeExecutionCapability,
  val deathCross: DeathCrossEvaluation,
  val selectedSymbol: String,
  val makerLimitPrice: Double? = null,
  val fvgZone: FairValueGapZone? = null,
  val fvgTtlCandles: Int = MarketStructureAnalyzer.DEFAULT_FVG_TTL_CANDLES,
  val atrTrailingCallbackPrice: Double = 0.0,
  val stopLossPrice: Double = 0.0,
  val headlineId: String,
  val detailId: String,
)

/**
 * Spot-only Downtrend Strategy Engine.
 *
 * STRICT INVARIANTS:
 * - Evaluates all indicators (`EMA50/200`, `BB(20, 2.5)`, `RSI(14)`, `ADX(14)`, `ATR(14)`, `MSS`, `FVG`)
 *   exclusively on strictly closed candles (`index - 2`), NEVER on forming live candles (`candles.last()`).
 * - Indodax is strictly `SPOT_ONLY`; only Spot long or hold recommendations are ever emitted.
 */
class DowntrendStrategyEngine(
  private val indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
  private val structureAnalyzer: MarketStructureAnalyzer = MarketStructureAnalyzer(indicatorEngine),
) {

  fun resolveCapability(exchange: Exchange): ExchangeExecutionCapability =
    ExchangeExecutionCapability.SPOT_ONLY

  /**
   * Checks closed-candle Death Cross on 1H & 4H:
   * `EMA(50) < EMA(200) && Close < EMA(50)`.
   */
  fun evaluateDeathCross(
    candles1h: List<OhlcvCandle>,
    candles4h: List<OhlcvCandle>,
    includesLiveFormingCandle: Boolean = true,
  ): DeathCrossEvaluation {
    val closed1h = structureAnalyzer.closedSlice(candles1h, includesLiveFormingCandle)
    val closed4h = structureAnalyzer.closedSlice(candles4h, includesLiveFormingCandle)

    val (dc1h, ema50_1h, ema200_1h) = checkTimeframeDeathCross(closed1h)
    val (dc4h, ema50_4h, ema200_4h) = checkTimeframeDeathCross(closed4h)

    return DeathCrossEvaluation(
      is1hDeathCross = dc1h,
      is4hDeathCross = dc4h,
      isMacroDeathCrossConfirmed = dc1h && dc4h,
      ema50_1h = ema50_1h,
      ema200_1h = ema200_1h,
      ema50_4h = ema50_4h,
      ema200_4h = ema200_4h,
    )
  }

  private fun checkTimeframeDeathCross(closedCandles: List<OhlcvCandle>): Triple<Boolean, Double, Double> {
    if (closedCandles.size < 55) return Triple(false, 0.0, 0.0)
    val closes = closedCandles.map { it.close }
    val evalClose = closes.lastOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: return Triple(false, 0.0, 0.0)
    val ema50 = indicatorEngine.calculateEmaSeries(closes, 50).lastOrNull()?.takeIf { it.isFinite() && it > 0.0 }
      ?: return Triple(false, 0.0, 0.0)
    val ema200 = indicatorEngine.calculateEmaSeries(closes, 200).lastOrNull()?.takeIf { it.isFinite() && it > 0.0 }
      ?: return Triple(false, ema50, 0.0)
    val isDc = ema50 < ema200 && evalClose < ema50
    return Triple(isDc, ema50, ema200)
  }

  fun evaluateDowntrendStrategy(
    exchange: Exchange,
    symbol: String,
    candles15m: List<OhlcvCandle>,
    candles1h: List<OhlcvCandle>,
    candles4h: List<OhlcvCandle>,
    feeProfile: ExchangeFeeProfile,
    radarTop5: List<AltcoinOpportunity> = emptyList(),
    includesLiveFormingCandle: Boolean = true,
  ): DowntrendStrategyDecision {
    val capability = resolveCapability(exchange)
    val deathCross = evaluateDeathCross(candles1h, candles4h, includesLiveFormingCandle)
    val closed15m = structureAnalyzer.closedSlice(candles15m, includesLiveFormingCandle)

    if (!deathCross.isMacroDeathCrossConfirmed) {
      return DowntrendStrategyDecision(
        action = DowntrendActionType.NONE,
        capability = capability,
        deathCross = deathCross,
        selectedSymbol = symbol,
        headlineId = "Makro Bukan Death Cross Penuh",
        detailId = "EMA(50) & EMA(200) 1H/4H belum membentuk Death Cross bersamaan.",
      )
    }

    return evaluateSpotOnlyDowntrend(
      exchange = exchange,
      symbol = symbol,
      deathCross = deathCross,
      closed15m = closed15m,
      radarTop5 = radarTop5,
      includesLiveFormingCandle = includesLiveFormingCandle,
      candles15mRaw = candles15m,
    )
  }

  private fun evaluateSpotOnlyDowntrend(
    exchange: Exchange,
    symbol: String,
    deathCross: DeathCrossEvaluation,
    closed15m: List<OhlcvCandle>,
    radarTop5: List<AltcoinOpportunity>,
    includesLiveFormingCandle: Boolean,
    candles15mRaw: List<OhlcvCandle>,
  ): DowntrendStrategyDecision {
    // Path 1: Decoupling Altcoins from AUTO-RADAR TOP 7 with Bullish MSS + FVG
    val decouplingOpp = radarTop5.firstOrNull { opp ->
      val base = opp.symbol.substringBefore('/').trim().uppercase(Locale.US)
      base !in FullMarketScreener.MEGA_CAP_BASES &&
        base !in QuantIndicatorEngine.STABLECOIN_BASES &&
        !opp.structure.isFakeoutBlocked &&
        opp.hasValidEntrySetup &&
        opp.isDecouplingVsBtc &&
        opp.structure.mssType == MssType.BULLISH_MSS &&
        opp.structure.activeFvg?.isValid == true
    }
    if (decouplingOpp != null) {
      val fvg = decouplingOpp.structure.activeFvg
      return DowntrendStrategyDecision(
        action = DowntrendActionType.DECOUPLING_SPOT_LONG,
        capability = ExchangeExecutionCapability.SPOT_ONLY,
        deathCross = deathCross,
        selectedSymbol = decouplingOpp.symbol,
        makerLimitPrice = fvg?.limitEntryPrice,
        fvgZone = fvg,
        headlineId = "Spot Decoupling Altcoin (${decouplingOpp.symbol})",
        detailId = "${exchange.displayName} SPOT ONLY: Memilih ${decouplingOpp.symbol} (Bullish MSS + FVG, Skor ${decouplingOpp.potentialScore}) dari AUTO-RADAR TOP 7.",
      )
    }

    // Path 2: Capitulation Bounce Setup strictly on closed 15m candles
    // Prior closed candle: Close < Lower_BB(20, 2.5) && RSI(14) < 25.0
    // Followed by current closed rejection candle: Lower_Wick >= 2.0 * Body_Size && Volume >= 1.8 * SMA(Volume, 20)
    if (closed15m.size >= 25) {
      val closes = closed15m.map { it.close }
      val bb25 = indicatorEngine.calculateBollingerBandsSeries(closes, period = 20, stdDevMultiplier = 2.5)
      val rsiSeries = indicatorEngine.calculateRsiSeries(closes, period = 14)

      val evalIdx = closed15m.lastIndex
      val prevIdx = evalIdx - 1
      val prevCandle = closed15m[prevIdx]
      val evalCandle = closed15m[evalIdx]

      val prevLowerBb = bb25.getOrNull(prevIdx)?.third ?: 0.0
      val prevRsi = rsiSeries.getOrNull(prevIdx) ?: 50.0
      val wasCapitulating = prevLowerBb > 0.0 && prevCandle.close < prevLowerBb && prevRsi < 25.0

      val bodySize = abs(evalCandle.close - evalCandle.open).coerceAtLeast(1e-12)
      val lowerWick = (min(evalCandle.open, evalCandle.close) - evalCandle.low).coerceAtLeast(0.0)
      val prior20Vols = closed15m.subList(maxOf(0, evalIdx - 20), evalIdx).map { it.volume }
      val sma20Vol = prior20Vols.average().takeIf { it.isFinite() && it > 0.0 } ?: 0.0
      val volRatio = if (sma20Vol > 0.0) evalCandle.volume / sma20Vol else 0.0

      val hasRejectionWick = lowerWick >= 2.0 * bodySize && evalCandle.close > prevCandle.low
      val hasVolumeConfirm = sma20Vol > 0.0 && volRatio >= 1.8

      if (wasCapitulating && hasRejectionWick && hasVolumeConfirm) {
        val atr14 = indicatorEngine.calculateAtr14(closed15m, 14).coerceAtLeast(evalCandle.close * 0.002)
        val slPrice = (evalCandle.low - 0.3 * atr14).coerceAtLeast(evalCandle.low * 0.92)
        return DowntrendStrategyDecision(
          action = DowntrendActionType.CAPITULATION_BOUNCE_LONG,
          capability = ExchangeExecutionCapability.SPOT_ONLY,
          deathCross = deathCross,
          selectedSymbol = symbol,
          stopLossPrice = slPrice,
          headlineId = "Capitulation Bounce Spot ($symbol)",
          detailId = "Close 15m sebelumnya < Lower BB(20,2.5) & RSI ${"%.1f".format(Locale.US, prevRsi)} < 25, diikuti wick bawah ≥ 2x body & Vol ${"%.2f".format(Locale.US, volRatio)}x.",
        )
      }
    }

    // Fallback check: if live candle had includesLiveFormingCandle false, check latest structure
    val structure = structureAnalyzer.analyze(candles15mRaw, includesLiveFormingCandle = includesLiveFormingCandle)
    return DowntrendStrategyDecision(
      action = DowntrendActionType.HOLD_CAPITAL_WAIT,
      capability = ExchangeExecutionCapability.SPOT_ONLY,
      deathCross = deathCross,
      selectedSymbol = symbol,
      headlineId = "HOLD / Pertahankan Modal Spot (${exchange.displayName})",
      detailId = "Death Cross 1H & 4H aktif pada Spot Only (${structure.summaryTag}). Menunggu Decoupling Radar Top 7 atau Capitulation Bounce RSI < 25.",
    )
  }

}
