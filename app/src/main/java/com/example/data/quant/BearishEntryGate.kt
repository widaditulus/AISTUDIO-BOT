package com.example.data.quant

import com.example.data.bot.RawLiquidityEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.MarketRegime
import com.example.model.OhlcvCandle
import com.example.model.ShortTimeframe
import com.example.model.Structural4hClassification

/**
 * One bearish-regime entry gate shared by the paper engine and the live_spot path.
 * Spot never auto-sells on this decision; it only blocks NEW entries.
 */
object BearishEntryGate {

  data class Result(
    val confirmation: SpotReversalConfirmation,
    val reversalConfirmed: Boolean,
    val isBearishHardRegime: Boolean,
    val bypassMacroForDecouplingAltcoin: Boolean,
    val bearishSpotDecision: BearishSpotDecision,
    val macroTrapBlocked: Boolean,
    val skipReasonId: String?,
  ) {
    val isBlocked: Boolean
      get() = macroTrapBlocked || skipReasonId != null
  }

  data class ResolvedEntryCandles(
    val timeframe: ShortTimeframe,
    val candles: List<OhlcvCandle>,
  )

  fun resolveEntryCandlesWithTimeframe(
    entryTimeframe: ShortTimeframe,
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
  ): ResolvedEntryCandles {
    val m5 = shortTermCandles[ShortTimeframe.M5].orEmpty()
    val m15 = shortTermCandles[ShortTimeframe.M15].orEmpty()
    return when (entryTimeframe) {
      ShortTimeframe.M15 ->
        if (m15.size >= RawLiquidityEngine.MIN_CLOSED_CANDLES) {
          ResolvedEntryCandles(ShortTimeframe.M15, m15)
        } else if (m5.isNotEmpty()) {
          ResolvedEntryCandles(ShortTimeframe.M5, m5)
        } else {
          ResolvedEntryCandles(ShortTimeframe.M15, m15)
        }
      else ->
        if (m5.size >= RawLiquidityEngine.MIN_CLOSED_CANDLES) {
          ResolvedEntryCandles(ShortTimeframe.M5, m5)
        } else if (m15.isNotEmpty()) {
          ResolvedEntryCandles(ShortTimeframe.M15, m15)
        } else {
          ResolvedEntryCandles(ShortTimeframe.M5, m5)
        }
    }
  }

  fun resolveEntryCandles(
    entryTimeframe: ShortTimeframe,
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
  ): List<OhlcvCandle> = resolveEntryCandlesWithTimeframe(entryTimeframe, shortTermCandles).candles

  fun evaluate(
    analysis: MarketAnalysisState,
    evalCandles: List<OhlcvCandle>,
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
    config: BotConfig,
    settings: AppSettings,
    indicatorEngine: QuantIndicatorEngine,
    pairAllowedByOrchestrator: Boolean,
    resolvedTimeframe: ShortTimeframe? = null,
    nowSec: Long = System.currentTimeMillis() / 1000L,
  ): Result {
    val effectiveTf = resolvedTimeframe
      ?: resolveEntryCandlesWithTimeframe(config.entryTimeframe, shortTermCandles).timeframe
    val smcAnalyzer = MarketStructureAnalyzer(indicatorEngine)
    val closedCandles = smcAnalyzer.closedSlice(
      candles = evalCandles,
      includesLiveFormingCandle = true,
      timeframeDurationSec = effectiveTf.durationSec,
      nowSec = nowSec,
    )
    val smcClosed = smcAnalyzer.analyze(
      candles = closedCandles,
      includesLiveFormingCandle = false,
      timeframeDurationSec = effectiveTf.durationSec,
      nowSec = nowSec,
    )
    val closedCloses = closedCandles.map { it.close }
    val ema50 = if (closedCloses.isNotEmpty()) {
      indicatorEngine.calculateEma50Series(closedCloses).lastOrNull() ?: 0.0
    } else {
      0.0
    }
    val ema200 = if (closedCloses.isNotEmpty()) {
      indicatorEngine.calculateEmaSeries(closedCloses, 200).lastOrNull() ?: 0.0
    } else {
      0.0
    }
    val atr14 = if (closedCandles.isNotEmpty()) indicatorEngine.calculateAtr14(closedCandles) else 0.0
    val entryPrice = smcClosed.evaluatedClosePrice.takeIf { it.isFinite() && it > 0.0 }
      ?: closedCandles.lastOrNull()?.close?.takeIf { it.isFinite() && it > 0.0 }
      ?: 0.0
    val closedWindowHigh = closedCandles.takeLast(30).maxOfOrNull { it.high } ?: 0.0
    val closedSwingHigh = smcClosed.lastSwingHigh?.price ?: 0.0
    val resistancePrice = when {
      entryPrice <= 0.0 -> 0.0
      closedSwingHigh.isFinite() && closedSwingHigh > entryPrice -> closedSwingHigh
      closedWindowHigh.isFinite() && closedWindowHigh > entryPrice -> closedWindowHigh
      else -> entryPrice
    }
    val confirmation = BearishDecisionGuard.evaluateSpotReversalConfirmation(
      candles = closedCandles,
      mssBodyClose = smcClosed.mssType == MssType.BULLISH_MSS,
      volumeSpike = smcClosed.volumeSpikeRatioClosed,
      nearSupportOrSweep = smcClosed.isCapitulationSweepSetup,
      swingLowIndices = BearishDecisionGuard.fractalSwingLowIndices(closedCandles),
      fvgValid = smcClosed.activeFvg?.isValid == true,
      entryPrice = entryPrice,
      resistancePrice = resistancePrice,
      atr14 = atr14,
      costPct = settings.feeProfileFor(analysis.exchange, analysis.symbol).totalRoundTripPct,
      ema50 = ema50,
      ema200 = ema200,
    )
    val reversalConfirmed = indicatorEngine.hasBullishReversalConfirmation(
      analysis = analysis,
      shortTermCandles = shortTermCandles,
      nowSec = nowSec,
    )
    val bypass = BearishDecisionGuard.isDecouplingBypassAllowed(
      autoAltcoinMode = config.autoAltcoinMode,
      pairAllowedByOrchestrator = pairAllowedByOrchestrator,
      confirmation = confirmation,
    )
    val d1Available = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.D1 }
      ?.isDataAvailable == true
    val isBearishMacroTrap = analysis.marketRegime == MarketRegime.BEARISH_CORRECTION ||
      analysis.structural4h?.classification == Structural4hClassification.FALSE_BREAKOUT_TRAP
    val hardRegime = BearishDecisionGuard.isBearishHardRegime(
      analysis.marketRegime.name,
      analysis.structural4h?.classification?.name,
    )
    val spotGate = BearishDecisionGuard.evaluateBearishSpotGate(
      isBearishRegime = hardRegime,
      allowBearishSpotReversalEntry = config.allowBearishSpotReversalEntry,
      isSpotContext = true,
      confirmation = confirmation,
    )
    val macroTrapBlocked = config.autoAltcoinMode &&
      config.macroGuardrailEnabled &&
      isBearishMacroTrap &&
      !reversalConfirmed &&
      !bypass
    return Result(
      confirmation = confirmation,
      reversalConfirmed = reversalConfirmed,
      isBearishHardRegime = hardRegime,
      bypassMacroForDecouplingAltcoin = bypass,
      bearishSpotDecision = spotGate.decision,
      macroTrapBlocked = macroTrapBlocked,
      skipReasonId = when {
        !d1Available -> "Data makro D1 tidak tersedia — entry BUY baru ditahan (fail-closed)."
        spotGate.decision != BearishSpotDecision.ACCEPT_REVERSAL -> spotGate.reasonId
        else -> null
      },
    )
  }
}
