package com.example.data.bot

import com.example.util.CurrencyFormatter

/** Live manual BUY balance gate: saldo 0 / kurang harus snackbar saldo, bukan nominal invalid. */
object LiveManualBuyBalancePolicy {
  fun blockReason(
    exchangeName: String,
    quote: String,
    availableQuote: Double,
    entryCapital: Double,
    apiStatusPresent: Boolean,
  ): String? {
    if (!apiStatusPresent) {
      return "Saldo Spot $exchangeName ($quote) belum terbaca. Tarik saldo live dulu sebelum Buy Spot Asli."
    }
    val avail = availableQuote.takeIf { it.isFinite() } ?: 0.0
    val need = entryCapital.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    if (avail <= 0.0 || need <= 0.0 || avail + 1e-9 < need) {
      return "Saldo Spot $exchangeName ($quote) tidak cukup: butuh ${CurrencyFormatter.formatPrice(need.coerceAtLeast(0.0), quote)}, tersedia ${CurrencyFormatter.formatPrice(avail.coerceAtLeast(0.0), quote)}."
    }
    return null
  }
}
