package com.example.ui.components

/**
 * One UI truth for Spot-only risk presentation.
 * Spot never shows an automatic stop-loss line/R:R because NO_LOSS_SELL holds instead.
 */
object SpotUiPolicy {
  const val SPOT_NO_SL_WARNING =
    "Tanpa stop-loss otomatis (NO_LOSS_SELL) — rugi tidak dibatasi otomatis saat harga turun."

  fun showsStopLoss(): Boolean = false

  fun showsRiskReward(): Boolean = false
}
