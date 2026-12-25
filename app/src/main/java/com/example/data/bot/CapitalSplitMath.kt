package com.example.data.bot

import com.example.model.Exchange
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * Single source of truth for equal-split capital math.
 *
 * All divisions use [RoundingMode.HALF_UP] and [BigDecimal]; no Double arithmetic
 * is used for the money values themselves. IDR is rounded to whole rupiah
 * (scale 0), while USDT keeps 8 decimals so small notionals never collapse to 0.
 */
object CapitalSplitMath {
  const val MIN_ALLOCATION_PCT = 40
  const val MAX_ALLOCATION_PCT = 90
  const val DEFAULT_SAFETY_BUFFER_RATIO = 0.90
  const val DEFAULT_MAX_SLOTS = 7
  const val USDT_PRECISION_SCALE = 8
  private val HUNDRED = BigDecimal.valueOf(100L)

  fun clampAllocationPct(pct: Int): Int = pct.coerceIn(MIN_ALLOCATION_PCT, MAX_ALLOCATION_PCT)

  /** Display/settlement scale: whole rupiah for IDR, 8 decimals for USDT-style quotes. */
  fun quoteScale(quoteCurrency: String): Int =
    if (quoteCurrency.trim().equals("IDR", ignoreCase = true)) 0 else USDT_PRECISION_SCALE

  /** wallet balance × allocation% (8-decimal intermediate precision). */
  fun computeDeployableBudget(balance: Double, allocationPct: Int): BigDecimal {
    val safeBalance = balance.takeIf { it.isFinite() && it > 0.0 } ?: return BigDecimal.ZERO
    val pct = clampAllocationPct(allocationPct)
    return BigDecimal.valueOf(safeBalance)
      .multiply(BigDecimal.valueOf(pct.toLong()))
      .divide(HUNDRED, 8, RoundingMode.HALF_UP)
  }

  /** deployable budget ÷ slots, rounded HALF_UP to the quote's display scale. */
  fun computePerSlotCapital(
    balance: Double,
    allocationPct: Int,
    slots: Int,
    scale: Int,
  ): BigDecimal {
    val slotCount = slots.coerceAtLeast(1)
    return computeDeployableBudget(balance, allocationPct)
      .divide(BigDecimal.valueOf(slotCount.toLong()), scale.coerceIn(0, 8), RoundingMode.HALF_UP)
  }

  /**
   * Executor-equivalent per-slot budget: min(orderCapital, balance × buffer / slots).
   * Mirrors ActivePairsRunningCard's `slotBudget` so the UI can show the value the
   * engine actually uses.
   */
  fun effectiveActiveSlotCapital(
    orderCapital: Double,
    balance: Double,
    slots: Int,
    bufferRatio: Double = DEFAULT_SAFETY_BUFFER_RATIO,
    scale: Int = USDT_PRECISION_SCALE,
  ): BigDecimal {
    val safeOrder = orderCapital.takeIf { it.isFinite() && it > 0.0 } ?: return BigDecimal.ZERO
    val safeBalance = balance.takeIf { it.isFinite() && it > 0.0 } ?: return BigDecimal.ZERO
    val slotCount = slots.coerceAtLeast(1)
    val buffer = bufferRatio.takeIf { it.isFinite() && it > 0.0 && it <= 1.0 }
      ?: DEFAULT_SAFETY_BUFFER_RATIO
    val cashLimited = BigDecimal.valueOf(safeBalance)
      .multiply(BigDecimal.valueOf(buffer))
      .divide(BigDecimal.valueOf(slotCount.toLong()), USDT_PRECISION_SCALE, RoundingMode.HALF_UP)
    return BigDecimal.valueOf(safeOrder)
      .min(cashLimited)
      .setScale(scale.coerceIn(0, USDT_PRECISION_SCALE), RoundingMode.HALF_UP)
  }

  /**
   * One slot count for every surface (checklist, slot card, ammo guard, executor):
   * union of active pairs, open positions and pending FVG orders, deduplicated and
   * hard-capped at 7.
   */
  fun resolveSlotCount(
    activePairs: Collection<String>,
    openPairs: Collection<String> = emptyList(),
    pendingPairs: Collection<String> = emptyList(),
    maxSlots: Int = DEFAULT_MAX_SLOTS,
  ): Int {
    val cap = maxSlots.coerceIn(1, DEFAULT_MAX_SLOTS)
    val uniquePairs = (activePairs + openPairs + pendingPairs)
      .map { it.trim().uppercase(Locale.US) }
      .filter { it.isNotBlank() }
      .distinct()
    return uniquePairs.size.coerceIn(1, cap)
  }

  /**
   * One reallocation rule for every slider (risk modal + dashboard split):
   * with cash available, derive the per-slot budget from balance × pct / slots;
   * without cash, scale the current capital by the ratio change. The result is
   * never negative and never exceeds the available balance.
   */
  fun reallocateSlotCapital(
    currentCapital: BigDecimal,
    currentPct: Int,
    newPct: Int,
    balance: Double,
    slots: Int,
    quoteCurrency: String,
    activeUsedCapital: Double = 0.0,
  ): BigDecimal {
    val targetPct = clampAllocationPct(newPct)
    val scale = quoteScale(quoteCurrency)
    val safeBalance = balance.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val planned = if (safeBalance > 0.0) {
      buildCapitalPlan(
        freeCash = safeBalance,
        activeUsedCapital = activeUsedCapital,
        allocationPct = targetPct,
        activeSlots = slots,
        quoteCurrency = quoteCurrency,
      ).perSlotBudget
    } else {
      val prevPct = clampAllocationPct(currentPct).coerceAtLeast(1)
      currentCapital.max(BigDecimal.ZERO)
        .multiply(BigDecimal.valueOf(targetPct.toLong()))
        .divide(BigDecimal.valueOf(prevPct.toLong()), scale, RoundingMode.HALF_UP)
    }
    val upper = BigDecimal.valueOf(safeBalance).takeIf { it > BigDecimal.ZERO }
    return planned
      .max(BigDecimal.ZERO)
      .let { if (upper != null) it.min(upper) else it }
      .setScale(scale, RoundingMode.HALF_UP)
  }

  /** Exchange-specific minimum notional for the active quote currency. */
  fun minimumOrderNotional(exchange: Exchange, quoteCurrency: String): BigDecimal =
    BigDecimal.valueOf(CapitalAmmoGuard.minimumOrderFor(exchange, quoteCurrency))

  fun meetsMinimum(perSlot: BigDecimal, minimumOrderNotional: BigDecimal): Boolean =
    perSlot > BigDecimal.ZERO &&
      minimumOrderNotional > BigDecimal.ZERO &&
      perSlot >= minimumOrderNotional

  fun meetsMinimum(perSlot: BigDecimal, exchange: Exchange, quoteCurrency: String): Boolean =
    meetsMinimum(perSlot, minimumOrderNotional(exchange, quoteCurrency))

  /** Tranche slice of the resolved slot budget (default first tranche = 20%). */
  fun trancheCapital(activeSlot: BigDecimal, tranchePct: Int = 20): BigDecimal {
    val safePct = tranchePct.coerceIn(1, 100)
    return activeSlot
      .multiply(BigDecimal.valueOf(safePct.toLong()))
      .divide(HUNDRED, USDT_PRECISION_SCALE, RoundingMode.HALF_UP)
  }

  /** Smart-recovery weights for T1/SO2/SO3/SO4: exactly 20/20/30/30 = 100%. */
  val SAFETY_ORDER_WEIGHTS_PCT = intArrayOf(20, 20, 30, 30)

  fun safetyOrderCapital(activeSlot: BigDecimal, trancheIndex: Int): BigDecimal {
    val idx = trancheIndex.coerceIn(0, SAFETY_ORDER_WEIGHTS_PCT.lastIndex)
    return activeSlot
      .multiply(BigDecimal.valueOf(SAFETY_ORDER_WEIGHTS_PCT[idx].toLong()))
      .divide(HUNDRED, USDT_PRECISION_SCALE, RoundingMode.HALF_UP)
  }
}

/** Remaining 4-tranche bullets for one slot at a given tranche count. */
data class SlotBulletState(
  val trancheCount: Int,
  val maxTranches: Int,
  val usedCapital: BigDecimal,
  val remainingSoBudget: BigDecimal,
  val remainingEntriesCount: Int,
  val remainingEntryAmounts: List<BigDecimal>,
)

/**
 * Exact per-slot capital contract shared by UI and executor.
 *
 * totalEquity = freeCash + activeUsedCapital
 * allocatedEquity = totalEquity × allocationPct
 * perSlotBudget = allocatedEquity ÷ activeSlots
 */
data class CapitalPlan(
  val totalEquity: BigDecimal,
  val allocationPct: Int,
  val activeSlots: Int,
  val allocatedEquity: BigDecimal,
  val reserveCash: BigDecimal,
  val perSlotBudget: BigDecimal,
  val tranche1Capital: BigDecimal,
  val safetyOrder2Capital: BigDecimal,
  val safetyOrder3Capital: BigDecimal,
  val safetyOrder4Capital: BigDecimal,
  val totalSafetyOrderBudget: BigDecimal,
) {
  val safetyOrderAmounts: List<BigDecimal>
    get() = listOf(safetyOrder2Capital, safetyOrder3Capital, safetyOrder4Capital)

  fun slotState(trancheCount: Int): SlotBulletState {
    val maxTranches = 4
    val count = trancheCount.coerceIn(0, maxTranches)
    val amounts = listOf(tranche1Capital, safetyOrder2Capital, safetyOrder3Capital, safetyOrder4Capital)
    val used = amounts.take(count).fold(BigDecimal.ZERO) { acc, v -> acc.add(v) }
    return SlotBulletState(
      trancheCount = count,
      maxTranches = maxTranches,
      usedCapital = used,
      remainingSoBudget = perSlotBudget.subtract(used).max(BigDecimal.ZERO),
      remainingEntriesCount = (maxTranches - count).coerceAtLeast(0),
      remainingEntryAmounts = amounts.drop(count),
    )
  }
}

fun buildCapitalPlan(
  freeCash: Double,
  activeUsedCapital: Double,
  allocationPct: Int,
  activeSlots: Int,
  quoteCurrency: String,
): CapitalPlan {
  val scale = CapitalSplitMath.quoteScale(quoteCurrency)
  val freeBd = BigDecimal.valueOf(freeCash.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
  val usedBd = BigDecimal.valueOf(activeUsedCapital.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
  val totalEquity = freeBd.add(usedBd, java.math.MathContext.DECIMAL128)
    .max(BigDecimal.ZERO)
    .setScale(scale, RoundingMode.HALF_UP)
  val pct = CapitalSplitMath.clampAllocationPct(allocationPct)
  val slots = activeSlots.coerceIn(1, CapitalSplitMath.DEFAULT_MAX_SLOTS)
  val allocatedEquity = totalEquity
    .multiply(BigDecimal.valueOf(pct.toLong()), java.math.MathContext.DECIMAL128)
    .divide(BigDecimal.valueOf(100L), scale, RoundingMode.HALF_UP)
  val reserveCash = totalEquity.subtract(allocatedEquity).max(BigDecimal.ZERO)
  val perSlotBudget = allocatedEquity
    .divide(BigDecimal.valueOf(slots.toLong()), scale, RoundingMode.HALF_UP)
  val tranche1 = perSlotBudget
    .multiply(BigDecimal.valueOf(20L), java.math.MathContext.DECIMAL128)
    .divide(BigDecimal.valueOf(100L), scale, RoundingMode.HALF_UP)
  val so2 = perSlotBudget
    .multiply(BigDecimal.valueOf(20L), java.math.MathContext.DECIMAL128)
    .divide(BigDecimal.valueOf(100L), scale, RoundingMode.HALF_UP)
  val so3 = perSlotBudget
    .multiply(BigDecimal.valueOf(30L), java.math.MathContext.DECIMAL128)
    .divide(BigDecimal.valueOf(100L), scale, RoundingMode.HALF_UP)
  // Last tranche absorbs any rounding remainder so T1+SO2+SO3+SO4 == perSlotBudget exactly.
  val so4 = perSlotBudget.subtract(tranche1).subtract(so2).subtract(so3).max(BigDecimal.ZERO)
  return CapitalPlan(
    totalEquity = totalEquity,
    allocationPct = pct,
    activeSlots = slots,
    allocatedEquity = allocatedEquity,
    reserveCash = reserveCash,
    perSlotBudget = perSlotBudget,
    tranche1Capital = tranche1,
    safetyOrder2Capital = so2,
    safetyOrder3Capital = so3,
    safetyOrder4Capital = so4,
    totalSafetyOrderBudget = perSlotBudget.subtract(tranche1).max(BigDecimal.ZERO),
  )
}
