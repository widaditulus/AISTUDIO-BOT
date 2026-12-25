package com.example.data.bot

import com.example.model.BotDiagnosticCheck
import com.example.model.BotSignalDiagnostic
import com.example.util.CurrencyFormatter
import java.util.Locale

/**
 * Builds pass/fail diagnostic rows with actual vs threshold values for the
 * "Kenapa belum beli?" card, including NewEntrySafetyGate checks and sync times.
 */
object EntryDiagnosticBuilder {
  fun enrich(
    base: BotSignalDiagnostic,
    decision: NewEntrySafetyGate.Decision,
    lastCandleSyncMillis: Long,
  ): BotSignalDiagnostic {
    val safetyChecks = buildSafetyChecks(decision, lastCandleSyncMillis)
    val merged = safetyChecks + base.checks.filter { check ->
      safetyChecks.none { it.id == check.id }
    }
    val blocked = !decision.allowed
    val headline = if (blocked) {
      "DITAHAN SAFETY GATE: ${decision.reasonCode}"
    } else {
      base.headline
    }
    val detail = if (blocked) {
      decision.reasonDetail
    } else {
      base.detail
    }
    return base.copy(
      isReadyToBuy = base.isReadyToBuy && decision.allowed,
      headline = headline.ifBlank { base.headline },
      detail = detail.ifBlank { base.detail },
      checks = merged,
      lastClockSyncMillis = decision.clock.lastSuccessfulSyncMillis,
      lastCandleSyncMillis = lastCandleSyncMillis,
    )
  }

  fun buildSafetyChecks(
    decision: NewEntrySafetyGate.Decision,
    lastCandleSyncMillis: Long,
  ): List<BotDiagnosticCheck> {
    val clock = decision.clock
    val dd = decision.drawdown.state
    val api = decision.api
    return listOf(
      BotDiagnosticCheck(
        id = "clock_drift_guard",
        label = "Jam Server Bursa",
        passed = clock.allowed,
        detail = buildString {
          append("Aktual |offset|=")
          append(clock.absOffsetMs?.let { "$it ms" } ?: "null/unsynced")
          append(" vs threshold ${ClockDriftGuard.MAX_ABS_OFFSET_MS} ms · ")
          append(if (clock.allowed) "LULUS" else "GAGAL")
          append(". ")
          append(clock.reasonDetail)
        },
      ),
      BotDiagnosticCheck(
        id = "daily_drawdown_breaker",
        label = "Daily Drawdown Breaker",
        passed = decision.drawdown.allowed,
        detail = String.format(
          Locale.US,
          "Aktual %.2f%% vs threshold %.2f%% · %s. %s",
          dd.drawdownPct,
          dd.thresholdPct,
          if (decision.drawdown.allowed) "LULUS" else "GAGAL",
          decision.drawdown.reasonDetail,
        ),
      ),
      BotDiagnosticCheck(
        id = "api_error_rate_breaker",
        label = "API Error Rate Breaker",
        passed = api.allowed,
        detail = "Aktual ${api.consecutiveErrors} error beruntun vs threshold ${api.limit} · ${if (api.allowed) "LULUS" else "GAGAL"}. ${api.reasonDetail}",
      ),
      BotDiagnosticCheck(
        id = "last_clock_sync",
        label = "Sync Jam Server Terakhir",
        passed = clock.lastSuccessfulSyncMillis > 0L && clock.allowed,
        detail = if (clock.lastSuccessfulSyncMillis > 0L) {
          "Terakhir sukses: ${CurrencyFormatter.formatWibTimestamp(clock.lastSuccessfulSyncMillis)}"
        } else {
          "Belum ada sync jam server yang berhasil."
        },
      ),
      BotDiagnosticCheck(
        id = "last_candle_sync",
        label = "Sync Candle Terakhir",
        passed = lastCandleSyncMillis > 0L,
        detail = if (lastCandleSyncMillis > 0L) {
          "Terakhir sukses: ${CurrencyFormatter.formatWibTimestamp(lastCandleSyncMillis)}"
        } else {
          "Belum ada sync candle yang berhasil."
        },
      ),
    )
  }
}
