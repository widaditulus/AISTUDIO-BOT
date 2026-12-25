package com.example

import com.example.ui.components.HeaderBadgePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S8g: the execution MODE badge is the primary signal; technical info is secondary. */
class HeaderBadgePolicyTest {

  @Test
  fun liveModeIsPrimaryAndExplicit() {
    val live = HeaderBadgePolicy.modeBadge(isLive = true, isRunning = true)
    assertTrue(live.isLive)
    assertTrue(live.isPrimary)
    assertEquals("LIVE ASLI · AKTIF", live.label)

    assertEquals("LIVE ASLI", HeaderBadgePolicy.modeBadge(isLive = true, isRunning = false).label)
  }

  @Test
  fun simulationModeIsLabelledAsSimulation() {
    val sim = HeaderBadgePolicy.modeBadge(isLive = false, isRunning = true)
    assertFalse(sim.isLive)
    assertEquals("SIMULASI AKTIF", sim.label)
    assertEquals("SIMULASI", HeaderBadgePolicy.modeBadge(isLive = false, isRunning = false).label)
  }

  @Test
  fun engineAndConnectionInfoStaySecondary() {
    assertEquals("Lokal HP", HeaderBadgePolicy.engineLabel(isVpsCloud = false))
    assertEquals("VPS · Pantau", HeaderBadgePolicy.engineLabel(isVpsCloud = true))
    assertEquals("• 18:52 WIB", HeaderBadgePolicy.connectionLabel(isOnline = true, updatedWib = "18:52 WIB"))
    assertEquals("Offline", HeaderBadgePolicy.connectionLabel(isOnline = false, updatedWib = "18:52 WIB"))
    assertTrue(HeaderBadgePolicy.MODE_FONT_SP > HeaderBadgePolicy.SECONDARY_FONT_SP)
  }
}
