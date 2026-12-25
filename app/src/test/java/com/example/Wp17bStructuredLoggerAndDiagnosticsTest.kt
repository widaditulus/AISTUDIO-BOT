package com.example

import com.example.data.bot.ApiErrorRateBreaker
import com.example.data.bot.ClockDriftGuard
import com.example.data.bot.DailyDrawdownBreaker
import com.example.data.bot.EntryDiagnosticBuilder
import com.example.data.bot.NewEntrySafetyGate
import com.example.model.BotSignalDiagnostic
import com.example.util.StructuredLogger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Wp17bStructuredLoggerAndDiagnosticsTest {

  @Test
  fun structuredLogger_redactsSecretsAndLongHex_andKeepsCorrelationId() {
    StructuredLogger.resetForTests()
    val lines = mutableListOf<String>()
    StructuredLogger.sink = StructuredLogger.Sink { lines.add(it) }
    val hex = "deadbeef".repeat(8)
    StructuredLogger.log(
      event = StructuredLogger.Event.ORDER_SUBMIT,
      correlationId = "corr-123",
      fields = mapOf(
        "api_key" to "api_key=LIVEKEYVALUE",
        "signature" to "signature=$hex",
        "pair" to "BTC/IDR",
      ),
    )
    val line = lines.single()
    assertTrue(line.contains("event=ORDER_SUBMIT"))
    assertTrue(line.contains("correlationId=corr-123"))
    assertFalse(line.contains("LIVEKEYVALUE"))
    assertFalse(line.contains(hex))
    assertTrue(StructuredLogger.sanitize("secret=abcd").contains("***") || StructuredLogger.sanitize("secret=abcd").contains("REDACTED"))
  }

  @Test
  fun entryDiagnosticBuilder_showsActualVsThresholdAndSyncTimes() {
    val clock = ClockDriftGuard()
    val api = ApiErrorRateBreaker()
    val decision = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.NEW_BUY,
      clockGuard = clock,
      drawdownState = DailyDrawdownBreaker.BreakerState(thresholdPct = 3.0),
      currentEquity = 100.0,
      apiBreaker = api,
      nowMillis = 10_000L,
    )
    val enriched = EntryDiagnosticBuilder.enrich(
      base = BotSignalDiagnostic(headline = "MENUNGGU", detail = "generic", isReadyToBuy = true),
      decision = decision,
      lastCandleSyncMillis = 9_000L,
    )
    assertFalse(enriched.isReadyToBuy)
    assertTrue(enriched.headline.contains("CLOCK_UNSYNCED") || enriched.headline.contains("SAFETY GATE"))
    val clockCheck = enriched.checks.first { it.id == "clock_drift_guard" }
    assertTrue(clockCheck.detail.contains("threshold"))
    assertTrue(clockCheck.detail.contains("null/unsynced") || clockCheck.detail.contains("Aktual"))
    assertTrue(enriched.checks.any { it.id == "daily_drawdown_breaker" && it.detail.contains("3.00%") })
    assertTrue(enriched.checks.any { it.id == "api_error_rate_breaker" && it.detail.contains("threshold 5") })
    assertTrue(enriched.checks.any { it.id == "last_clock_sync" })
    assertTrue(enriched.checks.any { it.id == "last_candle_sync" })
    assertEqualsSafe(9_000L, enriched.lastCandleSyncMillis)
  }

  @Test
  fun diagnosticCard_usesSoftWrapForNarrowDarkLargeFont() {
    val ui = sequenceOf(
      File("src/main/java/com/example/ui/screens/bot/BotAnalyticsSection.kt"),
      File("app/src/main/java/com/example/ui/screens/bot/BotAnalyticsSection.kt"),
    ).first { it.isFile }.readText()
    assertTrue(ui.contains("softWrap = true"))
    assertTrue(ui.contains("Sync jam server"))
    assertTrue(ui.contains("Sync candle"))
    val vm = sequenceOf(
      File("src/main/java/com/example/ui/QuantPulseViewModel.kt"),
      File("app/src/main/java/com/example/ui/QuantPulseViewModel.kt"),
    ).first { it.isFile }.readText()
    assertTrue(vm.contains("EntryDiagnosticBuilder.enrich"))
    assertTrue(vm.contains("SIGNAL_EVALUATED"))
    assertTrue(vm.contains("ENTRY_BLOCKED"))
    assertTrue(vm.contains("ORDER_SUBMIT"))
    assertTrue(vm.contains("ORDER_RECONCILE"))
  }

  private fun assertEqualsSafe(expected: Long, actual: Long) {
    org.junit.Assert.assertEquals(expected, actual)
  }
}
