package com.example

import com.example.model.BotState
import com.example.service.BackgroundServicePolicy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-8/WP-15: no guaranteed-24/7 claim; specialUse timeout stops the bot consistently. */
class BackgroundServicePolicyTest {

  @Test
  fun timeoutStopsBotConsistently() {
    val running = BotState(isRunning = true)
    val stopped = BackgroundServicePolicy.statusAfterTimeout(running)
    assertFalse(stopped.isRunning)
    assertTrue(running.isRunning) // pure, no mutation of the input
  }

  @Test
  fun notificationTextDoesNotClaim24x7() {
    val text = BackgroundServicePolicy.notificationModeText("Bot Simulasi (Indodax)", isRunning = true)
    assertFalse(text.contains("24/7"))
    assertTrue(text.contains("specialUse"))
    assertTrue(text.contains("menghentikan"))
  }

  @Test
  fun specialUseWarningIsExplicit() {
    val text = BackgroundServicePolicy.DATA_SYNC_WARNING
    assertTrue(text.contains("specialUse"))
    assertTrue(text.contains("Tidak Dibatasi"))
    assertTrue(text.contains("tidak dijamin"))
    assertFalse(text.contains("24/7"))
  }
}
