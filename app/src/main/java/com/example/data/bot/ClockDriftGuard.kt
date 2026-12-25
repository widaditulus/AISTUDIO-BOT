package com.example.data.bot

import kotlin.math.abs

/**
 * Fail-closed exchange clock guard.
 * Unsynced (null offset), |offset| above [MAX_ABS_OFFSET_MS], stale sync, or
 * [MAX_CONSECUTIVE_FAILURES] failed public clock syncs all block NEW BUY entries.
 */
class ClockDriftGuard(
  initial: Snapshot = Snapshot(),
) {
  data class Snapshot(
    val offsetMs: Long? = null,
    val lastSuccessfulSyncMillis: Long = 0L,
    val consecutiveFailures: Int = 0,
    val failClosed: Boolean = false,
  )

  data class Check(
    val allowed: Boolean,
    val reasonCode: String,
    val reasonDetail: String,
    val offsetMs: Long?,
    val absOffsetMs: Long?,
    val lastSuccessfulSyncMillis: Long,
    val consecutiveFailures: Int,
  )

  @Volatile
  private var snapshot: Snapshot = initial

  fun snapshot(): Snapshot = snapshot

  fun restore(saved: Snapshot) {
    snapshot = saved.copy(
      consecutiveFailures = saved.consecutiveFailures.coerceAtLeast(0),
      failClosed = saved.failClosed || saved.consecutiveFailures >= MAX_CONSECUTIVE_FAILURES,
    )
  }

  fun applySuccess(serverTimeMs: Long, localTimeMs: Long, nowMillis: Long = localTimeMs) {
    val offset = serverTimeMs - localTimeMs
    snapshot = Snapshot(
      offsetMs = offset,
      lastSuccessfulSyncMillis = nowMillis,
      consecutiveFailures = 0,
      failClosed = false,
    )
  }

  fun applyFailure() {
    val prev = snapshot
    val failures = prev.consecutiveFailures + 1
    snapshot = prev.copy(
      consecutiveFailures = failures,
      failClosed = failures >= MAX_CONSECUTIVE_FAILURES,
    )
  }

  fun evaluate(nowMillis: Long): Check {
    val snap = snapshot
    val offset = snap.offsetMs
    if (snap.failClosed || snap.consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
      return Check(
        allowed = false,
        reasonCode = REASON_SYNC_FAILED,
        reasonDetail = "Sinkron jam server gagal ${snap.consecutiveFailures} kali berturut-turut (fail-closed). Entry BUY baru ditahan.",
        offsetMs = offset,
        absOffsetMs = offset?.let { abs(it) },
        lastSuccessfulSyncMillis = snap.lastSuccessfulSyncMillis,
        consecutiveFailures = snap.consecutiveFailures,
      )
    }
    if (offset == null) {
      return Check(
        allowed = false,
        reasonCode = REASON_UNSYNCED,
        reasonDetail = "Jam server bursa belum tersinkron (offset masih null). Entry BUY baru ditahan sampai sync publik berhasil.",
        offsetMs = null,
        absOffsetMs = null,
        lastSuccessfulSyncMillis = snap.lastSuccessfulSyncMillis,
        consecutiveFailures = snap.consecutiveFailures,
      )
    }
    val absOffset = abs(offset)
    if (absOffset > MAX_ABS_OFFSET_MS) {
      return Check(
        allowed = false,
        reasonCode = REASON_DRIFT,
        reasonDetail = "CLOCK_DRIFT_EXCEEDED: |offset| ${absOffset} ms > batas ${MAX_ABS_OFFSET_MS} ms. Entry BUY baru ditahan.",
        offsetMs = offset,
        absOffsetMs = absOffset,
        lastSuccessfulSyncMillis = snap.lastSuccessfulSyncMillis,
        consecutiveFailures = snap.consecutiveFailures,
      )
    }
    if (snap.lastSuccessfulSyncMillis > 0L && nowMillis - snap.lastSuccessfulSyncMillis > STALE_AFTER_MS) {
      return Check(
        allowed = false,
        reasonCode = REASON_STALE,
        reasonDetail = "Sinkron jam server terakhir sudah kedaluwarsa. Entry BUY baru ditahan sampai sync publik berikutnya.",
        offsetMs = offset,
        absOffsetMs = absOffset,
        lastSuccessfulSyncMillis = snap.lastSuccessfulSyncMillis,
        consecutiveFailures = snap.consecutiveFailures,
      )
    }
    return Check(
      allowed = true,
      reasonCode = "OK",
      reasonDetail = "Jam server sinkron: offset ${offset} ms (batas ${MAX_ABS_OFFSET_MS} ms).",
      offsetMs = offset,
      absOffsetMs = absOffset,
      lastSuccessfulSyncMillis = snap.lastSuccessfulSyncMillis,
      consecutiveFailures = snap.consecutiveFailures,
    )
  }

  companion object {
    const val MAX_ABS_OFFSET_MS = 5_000L
    const val SYNC_INTERVAL_MS = 5L * 60_000L
    const val STALE_AFTER_MS = 10L * 60_000L
    const val MAX_CONSECUTIVE_FAILURES = 3
    const val REASON_UNSYNCED = "CLOCK_UNSYNCED"
    const val REASON_DRIFT = "CLOCK_DRIFT_EXCEEDED"
    const val REASON_SYNC_FAILED = "CLOCK_SYNC_FAILED"
    const val REASON_STALE = "CLOCK_SYNC_STALE"
  }
}
