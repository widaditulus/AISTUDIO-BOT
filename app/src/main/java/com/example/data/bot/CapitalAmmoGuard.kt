package com.example.data.bot

import com.example.model.Exchange
import kotlin.math.floor

data class CapitalAmmoAssessment(
  val exchange: Exchange,
  val quoteCurrency: String,
  val availableBalance: Double,
  val capitalPerSlot: Double,
  val selectedCount: Int,
  val maxSlotsConfigured: Int,
  val minimumOrderNotional: Double,
  val reservedBuffer: Double,
  val deployableBudget: Double,
  val maxSafeSlots: Int,
  val shortfallSlots: Int,
  val suggestedCapitalPerSlot: Double,
  val isZeroSelection: Boolean,
  val isBalanceEmpty: Boolean,
  val isPerSlotAboveMinimum: Boolean,
  val isOverSelected: Boolean,
  val isOverConfiguredSlots: Boolean,
  val isSafeToStart: Boolean,
)

/**
 * Capital Ammo Guard: enforces safe slot sizing against available quote cash
 * with a mandatory 10% fee/slippage reserve buffer (`90%` deployable budget),
 * capped at 7 concurrent slots, with zero NaN/Infinity/divide-by-zero risk.
 */
object CapitalAmmoGuard {
  const val SAFETY_BUFFER_RATIO = 0.90
  const val RESERVED_BUFFER_RATIO = 0.10
  const val MAX_SAFE_SLOTS_CAP = 7
  const val ABSOLUTE_MAX_SLOTS = MAX_SAFE_SLOTS_CAP
  const val INDODAX_MIN_ORDER_IDR = 25_000.0
  const val USDT_MIN_ORDER = 10.0

  /**
   * Rekomendasi batas slot konservatif per bursa (Indodax=2, Binance/HTX=5),
   * selaras referensi profil risiko backend Python (`2/6`) dengan batas keras `ABSOLUTE_MAX_SLOTS = 7`.
   */
  fun recommendedMaxSlotsForExchange(exchange: Exchange): Int =
    MultiSlotPortfolioManager.recommendedMaxSlotsForExchange(exchange)

  fun minimumOrderFor(exchange: Exchange, quoteCurrency: String): Double {
    val normalizedQuote = quoteCurrency.trim().uppercase()
    return if (normalizedQuote == "IDR" || (exchange == Exchange.INDODAX && normalizedQuote != "USDT")) {
      INDODAX_MIN_ORDER_IDR
    } else {
      USDT_MIN_ORDER
    }
  }

  fun assess(
    exchange: Exchange,
    quoteCurrency: String,
    availableBalance: Double,
    capitalPerSlot: Double,
    selectedCount: Int,
    maxSlotsConfigured: Int = MAX_SAFE_SLOTS_CAP,
  ): CapitalAmmoAssessment {
    val safeBalance = if (availableBalance.isFinite() && availableBalance > 0.0) availableBalance else 0.0
    val safeCapital = if (capitalPerSlot.isFinite() && capitalPerSlot > 0.0) capitalPerSlot else 0.0
    val safeSelected = selectedCount.coerceAtLeast(0)
    val safeConfigured = maxSlotsConfigured.coerceIn(1, MAX_SAFE_SLOTS_CAP)
    val minOrder = minimumOrderFor(exchange, quoteCurrency)

    val reservedBuffer = safeBalance * RESERVED_BUFFER_RATIO
    val deployableBudget = safeBalance * SAFETY_BUFFER_RATIO
    val maxSafeSlots = if (safeCapital > 0.0 && deployableBudget > 0.0) {
      floor(deployableBudget / safeCapital)
        .toLong()
        .coerceIn(0L, MAX_SAFE_SLOTS_CAP.toLong())
        .toInt()
    } else {
      0
    }
    val shortfallSlots = (safeSelected - maxSafeSlots).coerceAtLeast(0)
    val suggestedCapitalPerSlot = if (safeSelected > 0 && deployableBudget > 0.0) {
      deployableBudget / safeSelected.toDouble()
    } else {
      0.0
    }

    val isZeroSelection = safeSelected == 0
    val isBalanceEmpty = safeBalance <= 0.0
    val isPerSlotAboveMinimum = safeCapital > 0.0 && (safeCapital + 1e-9) >= minOrder
    val isOverSelected = !isZeroSelection && !isBalanceEmpty && safeSelected > maxSafeSlots
    val isOverConfiguredSlots = safeSelected > safeConfigured
    val isSafeToStart = !isZeroSelection &&
      !isBalanceEmpty &&
      isPerSlotAboveMinimum &&
      !isOverSelected &&
      !isOverConfiguredSlots

    return CapitalAmmoAssessment(
      exchange = exchange,
      quoteCurrency = quoteCurrency,
      availableBalance = safeBalance,
      capitalPerSlot = safeCapital,
      selectedCount = safeSelected,
      maxSlotsConfigured = safeConfigured,
      minimumOrderNotional = minOrder,
      reservedBuffer = reservedBuffer,
      deployableBudget = deployableBudget,
      maxSafeSlots = maxSafeSlots,
      shortfallSlots = shortfallSlots,
      suggestedCapitalPerSlot = suggestedCapitalPerSlot,
      isZeroSelection = isZeroSelection,
      isBalanceEmpty = isBalanceEmpty,
      isPerSlotAboveMinimum = isPerSlotAboveMinimum,
      isOverSelected = isOverSelected,
      isOverConfiguredSlots = isOverConfiguredSlots,
      isSafeToStart = isSafeToStart,
    )
  }
}
