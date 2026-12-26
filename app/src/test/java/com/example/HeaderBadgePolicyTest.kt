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
    assertEquals("Lokal HP · Jeda", HeaderBadgePolicy.engineLabel(isVpsCloud = false))
    assertEquals("Lokal HP · Aktif", HeaderBadgePolicy.engineLabel(isVpsCloud = false, isBotRunning = true))
    assertEquals("VPS · Terhubung (Pantau)", HeaderBadgePolicy.engineLabel(isVpsCloud = true, isVpsConnected = true))
    assertEquals("VPS · Terputus", HeaderBadgePolicy.engineLabel(isVpsCloud = true, isVpsConnected = false))
    assertEquals("• 18:52 WIB", HeaderBadgePolicy.connectionLabel(isOnline = true, updatedWib = "18:52 WIB"))
    assertEquals("Offline", HeaderBadgePolicy.connectionLabel(isOnline = false, updatedWib = "18:52 WIB"))
    assertTrue(HeaderBadgePolicy.MODE_FONT_SP > HeaderBadgePolicy.SECONDARY_FONT_SP)
  }

  @Test
  fun engineBadgeExposesAccurateToneAndPulseState() {
    val localActive = HeaderBadgePolicy.engineBadge(isVpsCloud = false, isBotRunning = true, isVpsConnected = true)
    assertEquals(com.example.ui.components.EngineBadgeTone.LOCAL_ACTIVE, localActive.tone)
    assertEquals("Lokal HP · Aktif", localActive.label)
    assertTrue(localActive.isPulsing)

    val localPaused = HeaderBadgePolicy.engineBadge(isVpsCloud = false, isBotRunning = false, isVpsConnected = true)
    assertEquals(com.example.ui.components.EngineBadgeTone.LOCAL_PAUSED, localPaused.tone)
    assertEquals("Lokal HP · Jeda", localPaused.label)
    assertFalse(localPaused.isPulsing)

    val vpsConnected = HeaderBadgePolicy.engineBadge(isVpsCloud = true, isBotRunning = true, isVpsConnected = true)
    assertEquals(com.example.ui.components.EngineBadgeTone.VPS_CONNECTED, vpsConnected.tone)
    assertEquals("VPS · Terhubung (Pantau)", vpsConnected.label)
    assertTrue(vpsConnected.isPulsing)

    val vpsDisconnected = HeaderBadgePolicy.engineBadge(isVpsCloud = true, isBotRunning = true, isVpsConnected = false)
    assertEquals(com.example.ui.components.EngineBadgeTone.VPS_DISCONNECTED, vpsDisconnected.tone)
    assertEquals("VPS · Terputus", vpsDisconnected.label)
    assertFalse(vpsDisconnected.isPulsing)
  }

  @Test
  fun isVpsProvenConnectedRequiresRealSuccessAndNoError() {
    // Must stay false initially before any successful ping or sync even when error is null
    assertFalse(
      HeaderBadgePolicy.isVpsProvenConnected(
        isInternetConnected = true,
        vpsConnectionError = null,
        vpsLastSyncedMillis = 0L,
        vpsTestStatus = com.example.data.local.VpsConnectionStatus.IDLE,
      ),
    )
    // True once sync succeeded with no error and internet online
    assertTrue(
      HeaderBadgePolicy.isVpsProvenConnected(
        isInternetConnected = true,
        vpsConnectionError = null,
        vpsLastSyncedMillis = 1_700_000_000_000L,
        vpsTestStatus = com.example.data.local.VpsConnectionStatus.IDLE,
      ),
    )
    // True when health-check test succeeded with no error and internet online
    assertTrue(
      HeaderBadgePolicy.isVpsProvenConnected(
        isInternetConnected = true,
        vpsConnectionError = null,
        vpsLastSyncedMillis = 0L,
        vpsTestStatus = com.example.data.local.VpsConnectionStatus.CONNECTED,
      ),
    )
    // False when error exists even with past sync timestamp
    assertFalse(
      HeaderBadgePolicy.isVpsProvenConnected(
        isInternetConnected = true,
        vpsConnectionError = "HTTP 502 Server Sleep",
        vpsLastSyncedMillis = 1_700_000_000_000L,
        vpsTestStatus = com.example.data.local.VpsConnectionStatus.CONNECTED,
      ),
    )
    // False when offline
    assertFalse(
      HeaderBadgePolicy.isVpsProvenConnected(
        isInternetConnected = false,
        vpsConnectionError = null,
        vpsLastSyncedMillis = 1_700_000_000_000L,
        vpsTestStatus = com.example.data.local.VpsConnectionStatus.CONNECTED,
      ),
    )
  }

  @Test
  fun vpsRuntimeModesDisplayAccurateBadgeAndStatusLabels() {
    val paperBadge = HeaderBadgePolicy.engineBadge(
      isVpsCloud = true,
      isBotRunning = true,
      isVpsConnected = true,
      vpsRuntimeMode = "paper_full",
    )
    assertEquals("VPS · Eksekusi Penuh (Paper)", paperBadge.label)
    assertEquals(com.example.ui.components.EngineBadgeTone.VPS_CONNECTED, paperBadge.tone)
    assertTrue(paperBadge.isPulsing)
    assertEquals(
      "Eksekusi Penuh (Paper)",
      HeaderBadgePolicy.vpsRuntimeModeDisplayLabel("paper_full", isVpsConnected = true),
    )

    val liveBadge = HeaderBadgePolicy.engineBadge(
      isVpsCloud = true,
      isBotRunning = true,
      isVpsConnected = true,
      vpsRuntimeMode = "live_full",
    )
    assertEquals("VPS · Eksekusi Penuh (Live VPS)", liveBadge.label)
    assertEquals(com.example.ui.components.EngineBadgeTone.VPS_CONNECTED, liveBadge.tone)
    assertTrue(liveBadge.isPulsing)
    assertEquals(
      "Eksekusi Penuh (Live VPS)",
      HeaderBadgePolicy.vpsRuntimeModeDisplayLabel("live_full", isVpsConnected = true),
    )

    val blockedBadge = HeaderBadgePolicy.engineBadge(
      isVpsCloud = true,
      isBotRunning = false,
      isVpsConnected = true,
      vpsRuntimeMode = "live_blocked_no_credentials",
    )
    assertEquals("VPS · Pemantauan Saja", blockedBadge.label)
    assertEquals(com.example.ui.components.EngineBadgeTone.VPS_CONNECTED, blockedBadge.tone)
    assertEquals(
      "Pemantauan Saja",
      HeaderBadgePolicy.vpsRuntimeModeDisplayLabel("live_blocked_no_credentials", isVpsConnected = true),
    )

    val disconnectedBadge = HeaderBadgePolicy.engineBadge(
      isVpsCloud = true,
      isBotRunning = true,
      isVpsConnected = false,
      vpsRuntimeMode = "live_full",
    )
    assertEquals("VPS · Terputus", disconnectedBadge.label)
    assertEquals(com.example.ui.components.EngineBadgeTone.VPS_DISCONNECTED, disconnectedBadge.tone)
    assertFalse(disconnectedBadge.isPulsing)
    assertEquals(
      "VPS Terputus",
      HeaderBadgePolicy.vpsRuntimeModeDisplayLabel("live_full", isVpsConnected = false),
    )
  }
}
