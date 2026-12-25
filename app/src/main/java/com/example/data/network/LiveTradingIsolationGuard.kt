package com.example.data.network

import com.example.model.BotExecutionMode

/**
 * Last line of defence for real-money order endpoints. Simulation must fail
 * closed BEFORE any HTTP client, credential, or exchange host is touched.
 */
object LiveTradingIsolationGuard {

  fun isLiveSpot(mode: BotExecutionMode): Boolean =
    mode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY

  fun requireLiveSpot(mode: BotExecutionMode, action: String) {
    if (!isLiveSpot(mode)) {
      throw IllegalStateException(
        "DIBLOKIR ISOLASI: $action hanya diizinkan pada mode Live Spot. " +
          "Mode aktif: ${mode.id} (Simulasi tidak boleh memanggil order privat).",
      )
    }
  }
}
