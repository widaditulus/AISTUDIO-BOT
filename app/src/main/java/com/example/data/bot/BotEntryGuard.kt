package com.example.data.bot

import com.example.model.BotConfig
import com.example.model.BotState
import com.example.model.Exchange

/**
 * Shared pre-entry guards for manual and automatic Spot buys.
 * Keeps the 7-slot hard cap and one-position-per-pair rule in one place.
 */
object BotEntryGuard {
  const val ABSOLUTE_MAX_SLOTS = 7

  /** The pair actually sent to the manual buy executor (UI and ViewModel share this). */
  fun resolveManualBuyPair(
    selectedExchange: Exchange,
    selectedPair: String,
    config: BotConfig,
  ): String = if (selectedExchange == config.targetExchange) {
    selectedPair
  } else {
    config.activePairs.firstOrNull() ?: config.targetExchange.pairs.first()
  }

  fun manualBuyButtonLabel(pair: String, isLive: Boolean, exchange: Exchange): String =
    if (isLive) "Beli Spot (${exchange.displayName})" else "Beli Simulasi ($pair)"

  fun manualBuyBlockReason(
    botState: BotState,
    exchange: Exchange,
    pair: String,
    isLive: Boolean,
  ): String? {
    val modePositions = botState.openPositions.filter {
      it.exchange == exchange && it.isLiveOrder == isLive
    }
    if (modePositions.any { it.pair.equals(pair, ignoreCase = true) }) {
      return "Pair $pair sudah memiliki posisi terbuka. Tutup posisi dulu sebelum beli lagi."
    }
    if (botState.hasActivePendingOrder(exchange, pair)) {
      return "Pair $pair punya order PENDING_RECONCILE. Rekonsiliasi ke bursa sebelum order baru."
    }
    if (botState.openPositionsCorrupt) {
      return "Data posisi terbuka rusak. Entry baru diblokir sampai record korup dipulihkan."
    }
    val maxSlots = minOf(botState.config.maxOpenPositions, ABSOLUTE_MAX_SLOTS).coerceAtLeast(1)
    if (modePositions.size >= maxSlots) {
      return "Slot penuh ($maxSlots/$maxSlots). Tutup posisi atau naikkan batas slot (maks 7)."
    }
    return null
  }
}
