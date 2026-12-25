package com.example.ui.components

/** Execution mode is the primary header signal; engine/latency info is secondary. */
data class HeaderModeBadge(
  val label: String,
  val isLive: Boolean,
  val isPrimary: Boolean,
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

  fun engineLabel(isVpsCloud: Boolean): String = if (isVpsCloud) "VPS · Pantau" else "Lokal HP"

  fun connectionLabel(isOnline: Boolean, updatedWib: String): String =
    if (isOnline) "• $updatedWib" else "Offline"
}
