package com.example.data.bot

import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs

data class RiskGateResult(
  val allowed: Boolean,
  val reasonCode: String,
  val reasonDetail: String,
  val dailyDrawdownPct: Double,
  val consecutiveLossStreak: Int,
  val cooldownRemainingMinutes: Int,
)

data class RiskRewardSummary(
  val stopLossPct: Double,
  val takeProfitPct: Double,
  val expectedNetProfitPct: Double,
  val expectedNetProfitValue: Double,
  val estimatedSlLossPct: Double,
  val estimatedSlLossValue: Double,
  val riskRewardRatio: Double,
  val isTpValid: Boolean,
  val isSlValid: Boolean,
  val isAntiCutlossRiskUnbounded: Boolean = false,
  val riskDisclosureNote: String = "",
)

/**
 * Institutional risk controller enforcing adjustable stop-loss / take-profit limits,
 * daily drawdown circuit-breakers, consecutive-loss cooldowns, and risk-reward checks
 * uniformly across both Paper Simulation and Live Spot Trade-Only modes.
 */
object BotRiskEvaluator {

  const val MIN_STOP_LOSS_PCT = 0.20
  const val MAX_STOP_LOSS_PCT = 25.0
  const val MAX_TAKE_PROFIT_PCT = 50.0
  const val MIN_TRAILING_PULLBACK_PCT = 0.15
  const val MAX_TRAILING_PULLBACK_PCT = 5.0

  const val DEFAULT_INDODAX_TP_PCT = 3.20
  const val DEFAULT_INDODAX_SL_PCT = 1.80
  const val DEFAULT_INDODAX_TRAILING_PULLBACK_PCT = 0.70

  const val DEFAULT_USDT_TP_PCT = 2.20
  const val DEFAULT_USDT_SL_PCT = 1.20
  const val DEFAULT_USDT_TRAILING_PULLBACK_PCT = 0.45

  const val DEFAULT_DAILY_LOSS_PCT = 3.5
  const val DEFAULT_CONSECUTIVE_LOSS_LIMIT = 2
  const val DEFAULT_CONSECUTIVE_LOSS_COOLDOWN_MIN = 30
  const val DEFAULT_DCA_TRIGGER_DROP_PCT = 2.5

  fun defaultTrailingPullbackFor(exchange: Exchange): Double =
    if (exchange == Exchange.INDODAX) DEFAULT_INDODAX_TRAILING_PULLBACK_PCT else DEFAULT_USDT_TRAILING_PULLBACK_PCT

  fun normalizeAndValidateBotConfig(config: BotConfig): BotConfig {
    val antiCutloss = config.holdUntilProfitEnabled || config.noLossSellEnabled
    return config.copy(
      maxOpenPositions = config.maxOpenPositions.coerceIn(1, 7),
      holdUntilProfitEnabled = antiCutloss,
      noLossSellEnabled = antiCutloss,
      trailingStopEnabled = if (antiCutloss) true else config.trailingStopEnabled,
      trailingPullbackPercent = config.trailingPullbackPercent.takeIf { it.isFinite() }
        ?.coerceIn(MIN_TRAILING_PULLBACK_PCT, MAX_TRAILING_PULLBACK_PCT)
        ?: defaultTrailingPullbackFor(config.targetExchange),
      dcaTriggerDropPct = config.dcaTriggerDropPct.takeIf { it.isFinite() }
        ?.coerceIn(0.5, MAX_STOP_LOSS_PCT)
        ?: DEFAULT_DCA_TRIGGER_DROP_PCT,
      maxDailyLossPercent = config.maxDailyLossPercent.takeIf { it.isFinite() }
        ?.coerceIn(0.0, 50.0)
        ?: DEFAULT_DAILY_LOSS_PCT,
      maxConsecutiveLosses = config.maxConsecutiveLosses.coerceIn(0, 10),
      lossCooldownMinutes = config.lossCooldownMinutes.coerceIn(5, 240),
    )
  }

  fun startOfWibDayMillis(nowMillis: Long): Long {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta")).apply {
      timeInMillis = nowMillis
      set(Calendar.HOUR_OF_DAY, 0)
      set(Calendar.MINUTE, 0)
      set(Calendar.SECOND, 0)
      set(Calendar.MILLISECOND, 0)
    }
    return cal.timeInMillis
  }

  fun computeRiskRewardSummary(
    stopLossPct: Double,
    takeProfitPct: Double,
    feeProfile: ExchangeFeeProfile,
    orderCapital: Double,
    antiCutlossEnabled: Boolean = false,
  ): RiskRewardSummary {
    val validSl = antiCutlossEnabled ||
      (stopLossPct.isFinite() && stopLossPct in MIN_STOP_LOSS_PCT..MAX_STOP_LOSS_PCT)
    val validTp = takeProfitPct.isFinite() &&
      takeProfitPct > feeProfile.minRequiredTpPct &&
      takeProfitPct <= MAX_TAKE_PROFIT_PCT

    val entryRate = (feeProfile.entryCostPct / 100.0).coerceIn(0.0, 0.25)
    val exitRate = (feeProfile.exitCostPct / 100.0).coerceIn(0.0, 0.25)

    val safeTp = if (takeProfitPct.isFinite()) takeProfitPct.coerceAtLeast(0.0) else 0.0
    val safeSl = if (stopLossPct.isFinite()) stopLossPct.coerceAtLeast(0.0) else 0.0
    val safeCap = if (orderCapital.isFinite()) orderCapital.coerceAtLeast(0.0) else 0.0

    val tpNetMult = (1.0 - entryRate) * (1.0 + safeTp / 100.0) * (1.0 - exitRate)
    val expectedNetProfitPct = ((tpNetMult - 1.0) * 100.0).coerceAtLeast(0.0)
    val expectedNetProfitValue = safeCap * (expectedNetProfitPct / 100.0)

    val estimatedSlLossPct = if (antiCutlossEnabled) {
      0.0
    } else {
      val slNetMult = (1.0 - entryRate) * (1.0 - safeSl / 100.0).coerceAtLeast(0.0) * (1.0 - exitRate)
      ((slNetMult - 1.0) * 100.0).coerceAtMost(0.0)
    }
    val estimatedSlLossValue = if (antiCutlossEnabled) 0.0 else safeCap * (abs(estimatedSlLossPct) / 100.0)

    val riskRewardRatio = when {
      antiCutlossEnabled -> 0.0
      abs(estimatedSlLossPct) > 0.0 -> expectedNetProfitPct / abs(estimatedSlLossPct)
      else -> 0.0
    }

    val riskDisclosureNote = if (antiCutlossEnabled) {
      "Mode Anti-Cutloss aktif: tidak ada Stop-Loss otomatis di Spot. Risiko drawdown tidak terbatas jika harga turun dalam — modal bisa tertahan (HOLDING_RECOVERY)."
    } else {
      ""
    }

    return RiskRewardSummary(
      stopLossPct = safeSl,
      takeProfitPct = safeTp,
      expectedNetProfitPct = expectedNetProfitPct,
      expectedNetProfitValue = expectedNetProfitValue,
      estimatedSlLossPct = estimatedSlLossPct,
      estimatedSlLossValue = estimatedSlLossValue,
      riskRewardRatio = riskRewardRatio,
      isTpValid = validTp,
      isSlValid = validSl,
      isAntiCutlossRiskUnbounded = antiCutlossEnabled,
      riskDisclosureNote = riskDisclosureNote,
    )
  }

  fun evaluateEntryRiskGate(
    botState: BotState,
    pair: String,
    liveAvailableQuoteBalance: Double = 0.0,
    nowMillis: Long = System.currentTimeMillis(),
  ): RiskGateResult {
    val cfg = botState.config
    val isLiveMode = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val quote = cfg.targetExchange.quoteCurrencyForPair(pair)

    val modeOpenPositions = botState.openPositions.filter { it.isLiveOrder == isLiveMode }
    val modeClosedTrades = botState.closedTrades
      .filter { it.isLiveOrder == isLiveMode }
      .sortedByDescending { it.closedAtMillis }

    // Count active consecutive loss streak from most recent closed trade backwards.
    // Partial sell chunks belong to one still-open position and must not count twice.
    var lossStreak = 0
    for (trade in modeClosedTrades.filter { !it.isPartialSell }) {
      if (trade.netPnlValue < 0.0) {
        lossStreak++
      } else {
        break
      }
    }

    // Compute WIB today realized + floating PnL for daily loss guardrail
    val dayStart = startOfWibDayMillis(nowMillis)
    val todayRealizedSameQuote = modeClosedTrades
      .filter { it.closedAtMillis >= dayStart && it.quoteCurrency.equals(quote, ignoreCase = true) }
      .sumOf { it.netPnlValue }
    val floatingSameQuote = modeOpenPositions
      .filter { it.exchange.quoteCurrencyForPair(it.pair).equals(quote, ignoreCase = true) }
      .sumOf { it.unrealizedNetPnlValue }
    val todayCombinedPnl = todayRealizedSameQuote + floatingSameQuote

    val openCapitalSameQuote = modeOpenPositions
      .filter { it.exchange.quoteCurrencyForPair(it.pair).equals(quote, ignoreCase = true) }
      .sumOf { it.capitalAllocated }

    val currentEquitySameQuote = if (!isLiveMode) {
      botState.freeQuoteFor(botState.config.targetExchange, quote) + openCapitalSameQuote
    } else {
      liveAvailableQuoteBalance + openCapitalSameQuote
    }
    val estimatedStartOfDayEquity = (currentEquitySameQuote - todayCombinedPnl)
      .takeIf { it.isFinite() && it > 0.0 } ?: 0.0

    val dailyCapitalBase = if (!isLiveMode) {
      val initialWallet = botState.wallets.initialFor(quote)
      listOf(
        estimatedStartOfDayEquity,
        initialWallet,
        currentEquitySameQuote,
        cfg.orderCapital * cfg.maxOpenPositions.coerceAtLeast(1),
      ).firstOrNull { it > 0.0 && it.isFinite() } ?: cfg.orderCapital.coerceAtLeast(1.0)
    } else {
      listOf(
        estimatedStartOfDayEquity,
        currentEquitySameQuote,
        cfg.orderCapital * cfg.maxOpenPositions.coerceAtLeast(1),
      ).firstOrNull { it > 0.0 && it.isFinite() } ?: cfg.orderCapital.coerceAtLeast(1.0)
    }

    val dailyDrawdownPct = if (todayCombinedPnl < 0.0 && dailyCapitalBase > 0.0) {
      (-todayCombinedPnl / dailyCapitalBase) * 100.0
    } else {
      0.0
    }

    if (modeOpenPositions.size >= cfg.maxOpenPositions) {
      return RiskGateResult(
        allowed = false,
        reasonCode = "MAX_OPEN_POSITIONS",
        reasonDetail = "Maksimal ${cfg.maxOpenPositions} posisi terbuka telah tercapai.",
        dailyDrawdownPct = dailyDrawdownPct,
        consecutiveLossStreak = lossStreak,
        cooldownRemainingMinutes = 0,
      )
    }

    if (cfg.maxDailyLossPercent > 0.0 && dailyDrawdownPct >= cfg.maxDailyLossPercent) {
      return RiskGateResult(
        allowed = false,
        reasonCode = "DAILY_LOSS_LIMIT",
        reasonDetail = String.format(
          java.util.Locale.US,
          "Batas rugi harian -%.2f%% tercapai (-%.2f%% hari ini). Entry baru diblokir otomatis.",
          cfg.maxDailyLossPercent,
          dailyDrawdownPct,
        ),
        dailyDrawdownPct = dailyDrawdownPct,
        consecutiveLossStreak = lossStreak,
        cooldownRemainingMinutes = 0,
      )
    }

    if (cfg.maxConsecutiveLosses > 0 && lossStreak >= cfg.maxConsecutiveLosses) {
      val latestLossMillis = modeClosedTrades.firstOrNull()?.closedAtMillis ?: 0L
      val cooldownMs = cfg.lossCooldownMinutes.coerceAtLeast(1) * 60_000L
      val unlockAt = latestLossMillis + cooldownMs
      if (nowMillis < unlockAt) {
        val remainingMin = (((unlockAt - nowMillis) + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        return RiskGateResult(
          allowed = false,
          reasonCode = "LOSS_COOLDOWN",
          reasonDetail = "Jeda risiko aktif setelah $lossStreak loss berturut-turut (lanjut ±$remainingMin menit lagi).",
          dailyDrawdownPct = dailyDrawdownPct,
          consecutiveLossStreak = lossStreak,
          cooldownRemainingMinutes = remainingMin,
        )
      }
    }

    return RiskGateResult(
      allowed = true,
      reasonCode = "OK",
      reasonDetail = "Batas risiko aman",
      dailyDrawdownPct = dailyDrawdownPct,
      consecutiveLossStreak = lossStreak,
      cooldownRemainingMinutes = 0,
    )
  }
}
