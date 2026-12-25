package com.example

import com.example.model.BotExecutionMode
import com.example.service.LiveGuardAlertPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Wp16bLiveGuardAlertPolicyTest {

  @Test
  fun alertsAreLiveOnly_andThrottledFiveMinutesPerReason() {
    val live = LiveGuardAlertPolicy.evaluate(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      reason = LiveGuardAlertPolicy.Reason.CLOCK_DRIFT_EXCEEDED,
      lastNotifiedAtMillis = null,
      nowMillis = 1_000L,
      detail = "drift",
    )
    assertTrue(live.shouldNotify)

    val paper = LiveGuardAlertPolicy.evaluate(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      reason = LiveGuardAlertPolicy.Reason.CLOCK_DRIFT_EXCEEDED,
      lastNotifiedAtMillis = null,
      nowMillis = 1_000L,
      detail = "drift",
    )
    assertFalse(paper.shouldNotify)

    val throttled = LiveGuardAlertPolicy.evaluate(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      reason = LiveGuardAlertPolicy.Reason.DAILY_DRAWDOWN_BREAKER,
      lastNotifiedAtMillis = 1_000L,
      nowMillis = 1_000L + LiveGuardAlertPolicy.THROTTLE_MS - 1L,
      detail = "dd",
    )
    assertFalse(throttled.shouldNotify)

    val afterWindow = LiveGuardAlertPolicy.evaluate(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      reason = LiveGuardAlertPolicy.Reason.UNEXPECTED_STOP,
      lastNotifiedAtMillis = 1_000L,
      nowMillis = 1_000L + LiveGuardAlertPolicy.THROTTLE_MS,
      detail = "stop",
    )
    assertTrue(afterWindow.shouldNotify)
  }

  @Test
  fun notificationBody_redactsSecretsAndLongHex() {
    val secret = "api_secret=supersecretvalue signature=${"ab".repeat(24)}"
    val decision = LiveGuardAlertPolicy.evaluate(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      reason = LiveGuardAlertPolicy.Reason.POSITION_MISMATCH,
      lastNotifiedAtMillis = null,
      nowMillis = 5_000L,
      detail = secret,
    )
    assertFalse(decision.body.contains("supersecretvalue"))
    assertFalse(decision.body.contains("ab".repeat(24)))
    assertEquals("QuantPulse Live Guard", LiveGuardAlertPolicy.CHANNEL_NAME)
  }

  @Test
  fun existingForegroundServiceIsReused_noDuplicateService() {
    val manifest = sequenceOf(File("src/main/AndroidManifest.xml"), File("app/src/main/AndroidManifest.xml"))
      .first { it.isFile }
      .readText()
    assertEquals(1, Regex("BotTradingForegroundService").findAll(manifest).count())
    assertTrue(manifest.contains("android:foregroundServiceType=\"specialUse\""))
    assertTrue(manifest.contains("PROPERTY_SPECIAL_USE_FGS_SUBTYPE"))
    val service = sequenceOf(
      File("src/main/java/com/example/service/BotTradingForegroundService.kt"),
      File("app/src/main/java/com/example/service/BotTradingForegroundService.kt"),
    ).first { it.isFile }.readText()
    assertTrue(service.contains("LiveGuardAlertNotifier.ensureChannel"))
    val vm = sequenceOf(
      File("src/main/java/com/example/ui/QuantPulseViewModel.kt"),
      File("app/src/main/java/com/example/ui/QuantPulseViewModel.kt"),
    ).first { it.isFile }.readText()
    assertTrue(vm.contains("syncForegroundServiceForCurrentBot()"))
  }
}
