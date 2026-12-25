package com.example.data.bot

import com.example.model.BotExecutionMode
import com.example.model.BotState
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.max

/**
 * Daily equity drawdown breaker for NEW entries only.
 * Default threshold is 3.0%. Persistence lives in SettingsDataStore (`dd_breaker_*`).
 */
object DailyDrawdownBreaker {
  const val DEFAULT_THRESHOLD_PCT = 3.0
  const val REASON_CODE = "DAILY_DRAWDOWN_BREAKER"

  data class BreakerState(
    val dayKey: String = "",
    val startEquity: Double = 0.0,
    val currentEquity: Double = 0.0,
    val drawdownPct: Double = 0.0,
    val thresholdPct: Double = DEFAULT_THRESHOLD_PCT,
    val tripped: Boolean = false,
    val updatedAtMillis: Long = 0L,
  ) {
    fun sanitized(): BreakerState {
      val threshold = thresholdPct.takeIf { it.isFinite() && it > 0.0 } ?: DEFAULT_THRESHOLD_PCT
      return copy(
        startEquity = startEquity.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        currentEquity = currentEquity.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        drawdownPct = drawdownPct.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        thresholdPct = threshold,
      )
    }
  }

  data class Evaluation(
    val state: BreakerState,
    val allowed: Boolean,
    val reasonDetail: String,
  )

  fun wibDayKey(nowMillis: Long): String {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta")).apply {
      timeInMillis = nowMillis
    }
    val year = cal.get(Calendar.YEAR)
    val month = cal.get(Calendar.MONTH) + 1
    val day = cal.get(Calendar.DAY_OF_MONTH)
    return "%04d-%02d-%02d".format(year, month, day)
  }

  fun currentEquity(
    botState: BotState,
    liveAvailableQuoteBalance: Double = 0.0,
  ): Double {
    val isLive = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val quote = botState.config.targetExchange.quoteCurrency
    val openCapital = botState.openPositions
      .filter { it.isLiveOrder == isLive }
      .filter { it.exchange.quoteCurrencyForPair(it.pair).equals(quote, ignoreCase = true) }
      .sumOf { it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0 }
    val free = if (isLive) {
      liveAvailableQuoteBalance.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    } else {
      botState.freeQuoteFor(botState.config.targetExchange, quote)
    }
    return (free + openCapital).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
  }

  fun evaluate(
    previous: BreakerState,
    currentEquity: Double,
    nowMillis: Long,
    thresholdPct: Double = previous.thresholdPct,
  ): Evaluation {
    val safeThreshold = thresholdPct.takeIf { it.isFinite() && it > 0.0 } ?: DEFAULT_THRESHOLD_PCT
    val equity = currentEquity.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val dayKey = wibDayKey(nowMillis)
    val rolled = previous.sanitized().let { prev ->
      if (prev.dayKey != dayKey) {
        BreakerState(
          dayKey = dayKey,
          startEquity = equity,
          currentEquity = equity,
          drawdownPct = 0.0,
          thresholdPct = safeThreshold,
          tripped = false,
          updatedAtMillis = nowMillis,
        )
      } else {
        prev.copy(thresholdPct = safeThreshold)
      }
    }
    val start = when {
      rolled.startEquity > 0.0 -> rolled.startEquity
      equity > 0.0 -> equity
      else -> 0.0
    }
    val drawdownPct = if (start > 0.0 && equity < start) {
      ((start - equity) / start) * 100.0
    } else {
      0.0
    }
    val tripped = rolled.tripped || (start > 0.0 && drawdownPct + 1e-9 >= safeThreshold)
    val next = rolled.copy(
      dayKey = dayKey,
      startEquity = start,
      currentEquity = equity,
      drawdownPct = drawdownPct,
      thresholdPct = safeThreshold,
      tripped = tripped,
      updatedAtMillis = nowMillis,
    )
    val allowed = !next.tripped
    val detail = if (allowed) {
      "Drawdown harian ${"%.2f".format(java.util.Locale.US, next.drawdownPct)}% < batas ${"%.2f".format(java.util.Locale.US, next.thresholdPct)}%."
    } else {
      "DAILY_DRAWDOWN_BREAKER: drawdown ${"%.2f".format(java.util.Locale.US, next.drawdownPct)}% ≥ batas ${"%.2f".format(java.util.Locale.US, next.thresholdPct)}%. Entry BUY baru ditahan; exit dan SO2–SO4 tetap jalan."
    }
    return Evaluation(state = next, allowed = allowed, reasonDetail = detail)
  }

  fun hasChanged(before: BreakerState, after: BreakerState): Boolean {
    val a = before.sanitized()
    val b = after.sanitized()
    return a.dayKey != b.dayKey ||
      a.tripped != b.tripped ||
      a.thresholdPct != b.thresholdPct ||
      absDiff(a.startEquity, b.startEquity) > 1e-8 ||
      absDiff(a.currentEquity, b.currentEquity) > 1e-8 ||
      absDiff(a.drawdownPct, b.drawdownPct) > 1e-6
  }

  private fun absDiff(a: Double, b: Double): Double = max(a, b) - minOf(a, b)
}
