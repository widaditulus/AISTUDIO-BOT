package com.example.data.bot

data class AntriBuyPlanInput(
  val zoneIndex: Int,
  val price: Double,
  val allocationPct: Double,
  val freeQuote: Double,
  val tickSize: Double,
  val stepSize: Double,
  val minNotional: Double,
  val simulation: Boolean,
  val makerGateEnabled: Boolean,
  val postOnlySupported: Boolean,
  val activeBuyLevels: Int,
  val hasActiveNonMakerBuy: Boolean = false,
  /** Sequential 40/40/20 base: free quote + same-pair Antri reservation. Defaults to [freeQuote]. */
  val allocationBaseQuote: Double = 0.0,
)

sealed interface AntriBuyPlan {
  data class Place(
    val zoneIndex: Int,
    val limitPrice: Double,
    val quoteAmount: Double,
    val coinQty: Double,
    val postOnly: Boolean,
    val useLiveApi: Boolean,
  ) : AntriBuyPlan

  data class Rejected(val reason: String) : AntriBuyPlan
}

object AntriBuyPlanner {
  val LEVEL_ALLOCATION_PCT = listOf(40.0, 40.0, 20.0)

  fun plan(input: AntriBuyPlanInput): AntriBuyPlan {
    if (input.zoneIndex !in LEVEL_ALLOCATION_PCT.indices) return AntriBuyPlan.Rejected("Level Antri Beli tidak valid.")
    if (!input.price.isFinite() || input.price <= 0.0) return AntriBuyPlan.Rejected("Harga limit tidak valid.")
    if (!input.freeQuote.isFinite() || input.freeQuote <= 0.0) {
      return AntriBuyPlan.Rejected("Saldo bebas tidak cukup: free=${input.freeQuote}")
    }
    if (input.activeBuyLevels >= PendingOrderReconciler.MAX_ACTIVE_MANUAL_BUY_LEVELS) {
      return AntriBuyPlan.Rejected("Maksimal 3 level Antri Beli aktif.")
    }
    if (input.hasActiveNonMakerBuy) return AntriBuyPlan.Rejected("Ada order BUY lain yang belum final.")
    if (!input.simulation && !input.makerGateEnabled) {
      return AntriBuyPlan.Rejected("Antri Beli maker belum aktif di mode Live.")
    }

    // Accept both 40.0 (%) and 0.40 (fraction) without double-dividing.
    val fraction = when {
      !input.allocationPct.isFinite() || input.allocationPct <= 0.0 ->
        LEVEL_ALLOCATION_PCT[input.zoneIndex] / 100.0
      input.allocationPct > 1.0 -> input.allocationPct / 100.0
      else -> input.allocationPct
    }
    val allocationBase = input.allocationBaseQuote.takeIf { it.isFinite() && it > 0.0 } ?: input.freeQuote
    val quoteAmount = allocationBase * fraction
    if (!quoteAmount.isFinite() || quoteAmount <= 0.0 || quoteAmount > input.freeQuote + 1e-9) {
      return AntriBuyPlan.Rejected("Nominal modal tidak valid: quote=$quoteAmount, free=${input.freeQuote}")
    }

    // Exchange quantization belongs to the LIVE maker path only.
    val liveQuantize = !input.simulation && input.makerGateEnabled
    val limitPrice: Double
    val coinQty: Double
    if (!liveQuantize) {
      limitPrice = input.price
      coinQty = quoteAmount / limitPrice
    } else {
      if (!input.tickSize.isFinite() || input.tickSize <= 0.0) {
        return AntriBuyPlan.Rejected("Tick size bursa tidak valid.")
      }
      if (!input.stepSize.isFinite() || input.stepSize <= 0.0) {
        return AntriBuyPlan.Rejected("Step size bursa tidak valid.")
      }
      limitPrice = floorToStep(input.price, input.tickSize)
      if (limitPrice <= 0.0) return AntriBuyPlan.Rejected("Harga limit di bawah tick bursa.")
      if (input.minNotional > 0.0 && quoteAmount < input.minNotional) {
        return AntriBuyPlan.Rejected("Modal level di bawah minimum order bursa.")
      }
      coinQty = floorToStep(quoteAmount / limitPrice, input.stepSize)
      if (input.minNotional > 0.0 && coinQty * limitPrice < input.minNotional) {
        return AntriBuyPlan.Rejected("Nilai order di bawah minimum notional bursa.")
      }
    }
    if (!coinQty.isFinite() || coinQty <= 0.0) {
      return AntriBuyPlan.Rejected(
        "Jumlah koin limit tidak valid: qty=$coinQty, quote=$quoteAmount, price=$limitPrice, free=${input.freeQuote}",
      )
    }
    val useLiveApi = !input.simulation && input.makerGateEnabled
    return AntriBuyPlan.Place(
      zoneIndex = input.zoneIndex,
      limitPrice = limitPrice,
      quoteAmount = quoteAmount,
      coinQty = coinQty,
      postOnly = useLiveApi && input.postOnlySupported,
      useLiveApi = useLiveApi,
    )
  }

  private fun floorToStep(value: Double, step: Double): Double {
    if (!value.isFinite() || value <= 0.0 || !step.isFinite() || step <= 0.0) return 0.0
    val v = java.math.BigDecimal.valueOf(value)
    val s = java.math.BigDecimal.valueOf(step)
    return v.divide(s, 0, java.math.RoundingMode.FLOOR).multiply(s).toDouble()
  }
}
