package com.example

import com.example.ui.components.VpsStatusFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class VpsStatusFormatterTest {

  @Test
  fun `maps known technical codes to concise Indonesian phrases`() {
    assertEquals(
      "Menunggu sinyal siap",
      VpsStatusFormatter.formatDecisionReason("JELLYJELLY/IDR ENTRY_SKIP_SIGNAL_NOT_READY: Menunggu sinyal"),
    )
    assertEquals(
      "Menahan posisi (tren belum mendukung)",
      VpsStatusFormatter.formatDecisionReason("BTC/IDR HOLD"),
    )
    assertEquals(
      "Menahan posisi (tren belum mendukung)",
      VpsStatusFormatter.formatDecisionReason("ETH/USDT REGIME_BLOCKED: tren D1 bearish"),
    )
    assertEquals(
      "Menunggu saldo/ukuran order sesuai minimum",
      VpsStatusFormatter.formatDecisionReason("SOL/IDR ENTRY_SKIP_BELOW_MIN_NOTIONAL: order terlalu kecil"),
    )
    assertEquals(
      "Menunggu saldo/ukuran order sesuai minimum",
      VpsStatusFormatter.formatDecisionReason("MIN_NOTIONAL"),
    )
  }

  @Test
  fun `strips unknown UPPER_SNAKE_CASE prefix and formats readable text`() {
    val withDetail = VpsStatusFormatter.formatDecisionReason(
      "PEPE/IDR CUSTOM_GUARD_TRIGGERED: volatilitas sementara tinggi",
    )
    assertEquals("Volatilitas sementara tinggi", withDetail)
    assertFalse(withDetail.contains("CUSTOM_GUARD_TRIGGERED"))

    val codeOnly = VpsStatusFormatter.formatDecisionReason("ENTRY_SKIP_VOLUME_TERLALU_RENDAH")
    assertEquals("Volume terlalu rendah", codeOnly)
    assertFalse(codeOnly.contains("_"))
  }

  @Test
  fun `formats compact banner titles and extracts pair subtitle`() {
    val paperBanner = VpsStatusFormatter.formatBanner(
      vpsRuntimeMode = "paper_full",
      isVpsConnected = true,
      isBlocked = false,
      vpsConnectionError = null,
      vpsRuntimeModeReason = "",
      vpsPendingOrdersCount = 0,
      vpsLastContextMessage = "JELLYJELLY/IDR ENTRY_SKIP_SIGNAL_NOT_READY: menunggu konfirmasi",
      activePairFallback = "BTC/IDR",
      isBotRunning = true,
    )
    assertEquals("VPS 24/7 • Paper", paperBanner.title)
    assertEquals("JELLYJELLY/IDR", paperBanner.pairSubtitle)
    assertEquals("Menunggu sinyal siap", paperBanner.statusText)

    val liveBanner = VpsStatusFormatter.formatBanner(
      vpsRuntimeMode = "live_full",
      isVpsConnected = true,
      isBlocked = false,
      vpsConnectionError = null,
      vpsRuntimeModeReason = "",
      vpsPendingOrdersCount = 0,
      vpsLastContextMessage = "",
      activePairFallback = "ETH/IDR",
      isBotRunning = true,
    )
    assertEquals("VPS 24/7 • Live", liveBanner.title)
    assertEquals("ETH/IDR", liveBanner.pairSubtitle)
    assertEquals("Memantau sinyal pasar", liveBanner.statusText)

    val disconnectedBanner = VpsStatusFormatter.formatBanner(
      vpsRuntimeMode = "paper_full",
      isVpsConnected = false,
      isBlocked = false,
      vpsConnectionError = null,
      vpsRuntimeModeReason = "",
      vpsPendingOrdersCount = 0,
      vpsLastContextMessage = "",
      activePairFallback = "BTC/IDR",
      isBotRunning = false,
    )
    assertEquals("VPS 24/7 • Terputus", disconnectedBanner.title)
    assertEquals("BTC/IDR", disconnectedBanner.pairSubtitle)
    assertEquals("Koneksi VPS terputus. Cek pengaturan", disconnectedBanner.statusText)
  }

  @Test
  fun `strips inline mode tags from general context messages`() {
    val pendingBanner = VpsStatusFormatter.formatBanner(
      vpsRuntimeMode = "paper_full",
      isVpsConnected = true,
      isBlocked = false,
      vpsConnectionError = null,
      vpsRuntimeModeReason = "",
      vpsPendingOrdersCount = 2,
      vpsLastContextMessage = "",
      activePairFallback = "SOL/IDR",
      isBotRunning = true,
    )
    assertEquals("Menyelaraskan 2 order tertunda", pendingBanner.statusText)

    val stoppedBanner = VpsStatusFormatter.formatBanner(
      vpsRuntimeMode = "paper_full",
      isVpsConnected = true,
      isBlocked = false,
      vpsConnectionError = null,
      vpsRuntimeModeReason = "",
      vpsPendingOrdersCount = 0,
      vpsLastContextMessage = "Bot belum berjalan (STOPPED)",
      activePairFallback = "SOL/IDR",
      isBotRunning = false,
    )
    assertEquals("Bot belum berjalan", stoppedBanner.statusText)
  }
}
