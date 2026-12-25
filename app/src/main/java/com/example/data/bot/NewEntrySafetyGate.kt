package com.example.data.bot

/**
 * NEW BUY safety gate. Evaluation order is strict:
 * ClockDriftGuard -> DailyDrawdownBreaker -> ApiErrorRateBreaker.
 *
 * EXIT and SAFETY_ORDER (SO2–SO4) always pass, even when the gate is tripped.
 */
object NewEntrySafetyGate {
  enum class Intent { NEW_BUY, EXIT, SAFETY_ORDER }

  data class Decision(
    val allowed: Boolean,
    val reasonCode: String,
    val reasonDetail: String,
    val blockedBy: String? = null,
    val clock: ClockDriftGuard.Check,
    val drawdown: DailyDrawdownBreaker.Evaluation,
    val api: ApiErrorRateBreaker.Check,
  ) {
    val blockReasonForUi: String?
      get() = if (allowed) null else "${reasonCode}: $reasonDetail"
  }

  fun evaluate(
    intent: Intent,
    clockGuard: ClockDriftGuard,
    drawdownState: DailyDrawdownBreaker.BreakerState,
    currentEquity: Double,
    apiBreaker: ApiErrorRateBreaker,
    nowMillis: Long,
  ): Decision {
    val clock = clockGuard.evaluate(nowMillis)
    val drawdown = DailyDrawdownBreaker.evaluate(
      previous = drawdownState,
      currentEquity = currentEquity,
      nowMillis = nowMillis,
    )
    val api = apiBreaker.evaluate()

    if (intent == Intent.EXIT) {
      return Decision(
        allowed = true,
        reasonCode = "EXEMPT_${intent.name}",
        reasonDetail = "Exit tidak diblokir NewEntrySafetyGate agar perlindungan posisi tetap berjalan.",
        clock = clock,
        drawdown = drawdown,
        api = api,
      )
    }

    if (!clock.allowed) {
      return Decision(
        allowed = false,
        reasonCode = clock.reasonCode,
        reasonDetail = clock.reasonDetail,
        blockedBy = "ClockDriftGuard",
        clock = clock,
        drawdown = drawdown,
        api = api,
      )
    }
    if (!drawdown.allowed) {
      return Decision(
        allowed = false,
        reasonCode = DailyDrawdownBreaker.REASON_CODE,
        reasonDetail = drawdown.reasonDetail,
        blockedBy = "DailyDrawdownBreaker",
        clock = clock,
        drawdown = drawdown,
        api = api,
      )
    }
    if (!api.allowed) {
      return Decision(
        allowed = false,
        reasonCode = api.reasonCode,
        reasonDetail = api.reasonDetail,
        blockedBy = "ApiErrorRateBreaker",
        clock = clock,
        drawdown = drawdown,
        api = api,
      )
    }
    return Decision(
      allowed = true,
      reasonCode = "OK",
      reasonDetail = "Clock, drawdown harian, dan error API dalam batas aman.",
      clock = clock,
      drawdown = drawdown,
      api = api,
    )
  }
}
