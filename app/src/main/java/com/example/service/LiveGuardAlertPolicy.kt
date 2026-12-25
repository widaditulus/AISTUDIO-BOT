package com.example.service

import com.example.model.BotExecutionMode
import com.example.util.StructuredLogger

/**
 * Live Guard alerts fire only in Live Asli (`LIVE_SPOT_TRADE_ONLY`),
 * at most once per reason every 5 minutes, and never include credentials.
 */
object LiveGuardAlertPolicy {
  const val CHANNEL_ID = "quantpulse_live_guard"
  const val CHANNEL_NAME = "QuantPulse Live Guard"
  const val THROTTLE_MS = 5L * 60_000L
  /** [T3] Delay threshold before alerting that position-exit heartbeat is stale. */
  const val HEARTBEAT_STALE_THRESHOLD_MS = 3L * 60_000L

  enum class Reason {
    CLOCK_DRIFT_EXCEEDED,
    DAILY_DRAWDOWN_BREAKER,
    POSITION_MISMATCH,
    ORPHAN_HOLDING,
    UNEXPECTED_STOP,
    HEARTBEAT_STALE,
  }

  data class Decision(
    val shouldNotify: Boolean,
    val reason: Reason,
    val title: String,
    val body: String,
  )

  fun isHeartbeatStale(
    lastHeartbeatAtMillis: Long,
    nowMillis: Long,
    maxDelayMs: Long = HEARTBEAT_STALE_THRESHOLD_MS,
  ): Boolean {
    if (lastHeartbeatAtMillis <= 0L) return false
    return (nowMillis - lastHeartbeatAtMillis) >= maxDelayMs
  }

  fun evaluate(
    executionMode: BotExecutionMode,
    reason: Reason,
    lastNotifiedAtMillis: Long?,
    nowMillis: Long,
    detail: String,
  ): Decision {
    val liveOnly = executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val throttled = lastNotifiedAtMillis != null && nowMillis - lastNotifiedAtMillis < THROTTLE_MS
    val safeDetail = StructuredLogger.sanitize(detail).ifBlank { defaultDetail(reason) }
    return Decision(
      shouldNotify = liveOnly && !throttled,
      reason = reason,
      title = "QuantPulse Live Guard · ${reason.name}",
      body = safeDetail,
    )
  }

  fun defaultDetail(reason: Reason): String = when (reason) {
    Reason.CLOCK_DRIFT_EXCEEDED ->
      "Selisih jam server bursa melebihi batas. Entry BUY baru ditahan; exit tetap berjalan."
    Reason.DAILY_DRAWDOWN_BREAKER ->
      "Drawdown harian mencapai batas. Entry BUY baru dan SO2–SO4 ditahan; exit tetap berjalan."
    Reason.POSITION_MISMATCH ->
      "Posisi lokal tidak cocok dengan saldo bursa. Rekonsiliasi manual diperlukan."
    Reason.ORPHAN_HOLDING ->
      "Ada saldo yatim (ORPHAN_HOLDING) di bursa tanpa posisi lokal. Tidak dijual otomatis."
    Reason.UNEXPECTED_STOP ->
      "Layanan bot berhenti tak terduga. Posisi tidak terlindungi sampai aplikasi dibuka kembali."
    Reason.HEARTBEAT_STALE ->
      "Heartbeat evaluasi posisi terlambat signifikan (kemungkinan Android Doze / optimasi baterai). Buka aplikasi untuk memastikan exit & NO_LOSS_SELL tetap berjalan."
  }
}
