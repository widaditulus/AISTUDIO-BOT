package com.example.ui.components

/** Execution mode is the primary header signal; engine/latency info is secondary. */
data class HeaderModeBadge(
  val label: String,
  val isLive: Boolean,
  val isPrimary: Boolean,
)

enum class EngineBadgeTone {
  LOCAL_ACTIVE,
  LOCAL_PAUSED,
  VPS_CONNECTED,
  VPS_DISCONNECTED,
}

data class HeaderEngineBadge(
  val label: String,
  val tone: EngineBadgeTone,
  val isPulsing: Boolean,
)

object HeaderBadgePolicy {
  const val MODE_FONT_SP = 12.5f
  const val SECONDARY_FONT_SP = 9.5f

  fun modeBadge(isLive: Boolean, isRunning: Boolean): HeaderModeBadge = HeaderModeBadge(
    label = when {
      isLive && isRunning -> "LIVE ASLI · AKTIF"
      isLive -> "LIVE ASLI"
      isRunning -> "SIMULASI AKTIF"
      else -> "SIMULASI"
    },
    isLive = isLive,
    isPrimary = true,
  )

  fun engineBadge(
    isVpsCloud: Boolean,
    isBotRunning: Boolean,
    isVpsConnected: Boolean,
    vpsRuntimeMode: String? = null,
  ): HeaderEngineBadge = when {
    isVpsCloud && isVpsConnected -> HeaderEngineBadge(
      label = when (vpsRuntimeMode?.trim()?.lowercase()) {
        "paper_full" -> "VPS · Eksekusi Penuh (Paper)"
        "live_full" -> "VPS · Eksekusi Penuh (Live VPS)"
        "live_blocked_no_credentials" -> "VPS · Pemantauan Saja"
        else -> "VPS · Terhubung (Pantau)"
      },
      tone = EngineBadgeTone.VPS_CONNECTED,
      isPulsing = true,
    )
    isVpsCloud -> HeaderEngineBadge(
      label = "VPS · Terputus",
      tone = EngineBadgeTone.VPS_DISCONNECTED,
      isPulsing = false,
    )
    isBotRunning -> HeaderEngineBadge(
      label = "Lokal HP · Aktif",
      tone = EngineBadgeTone.LOCAL_ACTIVE,
      isPulsing = true,
    )
    else -> HeaderEngineBadge(
      label = "Lokal HP · Jeda",
      tone = EngineBadgeTone.LOCAL_PAUSED,
      isPulsing = false,
    )
  }

  fun engineLabel(
    isVpsCloud: Boolean,
    isBotRunning: Boolean = false,
    isVpsConnected: Boolean = true,
    vpsRuntimeMode: String? = null,
  ): String = engineBadge(
    isVpsCloud = isVpsCloud,
    isBotRunning = isBotRunning,
    isVpsConnected = isVpsConnected,
    vpsRuntimeMode = vpsRuntimeMode,
  ).label

  fun vpsRuntimeModeDisplayLabel(
    vpsRuntimeMode: String?,
    isVpsConnected: Boolean,
  ): String {
    if (!isVpsConnected) return "VPS Terputus"
    return when (vpsRuntimeMode?.trim()?.lowercase()) {
      "paper_full" -> "Eksekusi Penuh (Paper)"
      "live_full" -> "Eksekusi Penuh (Live VPS)"
      "live_blocked_no_credentials" -> "Pemantauan Saja"
      else -> "Pemantauan Saja"
    }
  }

  fun isVpsProvenConnected(
    isInternetConnected: Boolean,
    vpsConnectionError: String?,
    vpsLastSyncedMillis: Long,
    vpsTestStatus: com.example.data.local.VpsConnectionStatus,
  ): Boolean =
    isInternetConnected &&
      vpsConnectionError == null &&
      (vpsLastSyncedMillis > 0L || vpsTestStatus == com.example.data.local.VpsConnectionStatus.CONNECTED)

  fun connectionLabel(isOnline: Boolean, updatedWib: String): String =
    if (isOnline) "• $updatedWib" else "Offline"
}
