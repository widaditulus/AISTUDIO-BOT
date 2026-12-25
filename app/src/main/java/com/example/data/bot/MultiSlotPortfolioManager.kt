package com.example.data.bot

import com.example.data.quant.QuantIndicatorEngine
import com.example.model.Exchange
import com.example.model.OpenPosition
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale

enum class PortfolioTier(
  val labelId: String,
  val minSlots: Int,
  val maxSlots: Int,
  val perSlotPctRange: ClosedFloatingPointRange<Double>,
  val reservePct: Double,
) {
  SMALL(
    labelId = "Modal Kecil (< $150 / < Rp 2.5 Jt)",
    minSlots = 1,
    maxSlots = 2,
    perSlotPctRange = 45.0..90.0,
    reservePct = 10.0,
  ),
  MEDIUM(
    labelId = "Modal Menengah ($150–$500 / Rp 2.5–8 Jt)",
    minSlots = 1,
    maxSlots = 3,
    perSlotPctRange = 25.0..30.0,
    reservePct = 10.0,
  ),
  LARGE(
    labelId = "Modal Besar (> $500 / > Rp 8 Jt)",
    minSlots = 3,
    maxSlots = 5,
    perSlotPctRange = 16.0..18.0,
    reservePct = 10.0,
  ),
}

data class SlotAllocationPlan(
  val exchange: Exchange,
  val quoteCurrency: String,
  val tier: PortfolioTier,
  val totalFreeCapital: Double,
  val lockedRecoveryCapital: Double,
  val cashReserveCapital: Double,
  val deployableFreeCapital: Double,
  val maxConcurrentSlots: Int,
  val usedSlotsCount: Int,
  val availableFreeSlots: Int,
  val allocationPerSlotQuote: Double,
  val minOrderNotionalQuote: Double,
  val lockedPairs: Set<String>,
  val eligibleNewPairs: List<String>,
  val reasonId: String,
)

/**
 * Dynamic Multi-Slot Capital Allocator & Slot Locking Engine.
 *
 * - Dynamically scales concurrent pairs (1-2 slots small, max 3 medium, 3-5 large) with 10% cash reserve.
 * - Excludes capital locked inside active `HOLDING_RECOVERY` positions so only Free Cash is allocated.
 * - Enforces minimum exchange notional (`>= $10 USDT` or `>= Rp 25,000`).
 * - Enforces Slot Locking: existing open positions and pending FVG orders never get cannibalized.
 */
class MultiSlotPortfolioManager {

  fun computeAllocationPlan(
    exchange: Exchange,
    quoteCurrency: String,
    freeCashBalance: Double,
    openPositions: List<OpenPosition>,
    pendingFvgPairs: Set<String> = emptySet(),
    radarCandidates: List<AltcoinOpportunity> = emptyList(),
    requestedMaxSlots: Int = 5,
    recoveryLockedOverride: Double = 0.0,
  ): SlotAllocationPlan {
    val safeFreeCash = freeCashBalance.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val isIdr = quoteCurrency.equals("IDR", ignoreCase = true)
    val minNotional = if (isIdr) MIN_ORDER_NOTIONAL_IDR else MIN_ORDER_NOTIONAL_USDT

    val recoveryLocked = openPositions
      .filter { it.recoveryModeActive || it.lastSellGateStatus.contains("RECOVERY", ignoreCase = true) }
      .sumOf { it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0 } +
      (recoveryLockedOverride.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)

    val activeAllocated = openPositions
      .sumOf { it.capitalAllocated.takeIf { c -> c.isFinite() && c > 0.0 } ?: 0.0 }

    val safeFreeCashBd = BigDecimal.valueOf(safeFreeCash)
    val activeAllocatedBd = BigDecimal.valueOf(activeAllocated)
    val effectiveEquityBd = safeFreeCashBd.add(activeAllocatedBd, MathContext.DECIMAL128)
    val effectiveEquityForTier = effectiveEquityBd.toDouble()
    val tier = classifyTier(isIdr = isIdr, totalCapital = effectiveEquityForTier)

    // Maintain 10% cash reserve on total equity (bounded cleanly by free cash)
    val targetReserveBd = if (tier == PortfolioTier.SMALL) {
      BigDecimal.ZERO
    } else {
      effectiveEquityBd
        .multiply(BigDecimal.valueOf(tier.reservePct.toLong()), MathContext.DECIMAL128)
        .divide(HUNDRED, 8, RoundingMode.HALF_UP)
    }
    val reserveInFreeCashBd = safeFreeCashBd.min(targetReserveBd)
    val deployableFreeCashBd = safeFreeCashBd
      .subtract(reserveInFreeCashBd, MathContext.DECIMAL128)
      .max(BigDecimal.ZERO)
    val deployableFreeCash = deployableFreeCashBd.toDouble()

    val lockedPairs = (openPositions.map { it.pair.uppercase(Locale.US) } +
      pendingFvgPairs.map { it.uppercase(Locale.US) }).toSet()
    val usedSlots = lockedPairs.size

    // Determine target total concurrent slots by tier & minimum exchange notional
    val perSlotFraction = when (tier) {
      PortfolioTier.SMALL -> if (effectiveEquityForTier >= minNotional * 2.2) 0.45 else 0.90
      PortfolioTier.MEDIUM -> 0.30
      PortfolioTier.LARGE -> 0.18
    }

    val tierSlotLimit = when (tier) {
      PortfolioTier.SMALL -> if (perSlotFraction <= 0.50) 2 else 1
      PortfolioTier.MEDIUM -> 3
      PortfolioTier.LARGE -> requestedMaxSlots.coerceIn(1, ABSOLUTE_MAX_SLOTS)
    }

    val rawPerSlotFromEquityBd = effectiveEquityBd
      .multiply(BigDecimal.valueOf(perSlotFraction), MathContext.DECIMAL128)
    val affordableSlotsFromFree = if (minNotional > 0.0 && deployableFreeCash > 0.0) {
      deployableFreeCashBd
        .divide(BigDecimal.valueOf(minNotional), 0, RoundingMode.FLOOR)
        .toInt()
    } else {
      0
    }
    val remainingCapacitySlots = (tierSlotLimit - usedSlots).coerceAtLeast(0)
    val freeSlots = minOf(remainingCapacitySlots, affordableSlotsFromFree).coerceAtLeast(0)

    val perSlotQuote = if (freeSlots > 0) {
      val cashLimitedBd = deployableFreeCashBd
        .divide(BigDecimal.valueOf(freeSlots.toLong()), 8, RoundingMode.HALF_UP)
      rawPerSlotFromEquityBd
        .min(cashLimitedBd)
        .setScale(8, RoundingMode.HALF_UP)
        .toDouble()
        .takeIf { it.isFinite() && it >= minNotional }
        ?: 0.0
    } else {
      0.0
    }

    val eligiblePairs = if (freeSlots > 0 && perSlotQuote >= minNotional) {
      radarCandidates
        .asSequence()
        .filter { opp ->
          val base = opp.symbol.substringBefore('/').trim().uppercase(Locale.US)
          val upperSym = opp.symbol.uppercase(Locale.US)
          base !in QuantIndicatorEngine.STABLECOIN_BASES &&
            upperSym !in lockedPairs &&
            !opp.structure.isFakeoutBlocked &&
            opp.hasValidEntrySetup
        }
        .map { it.symbol }
        .distinct()
        .take(freeSlots)
        .toList()
    } else {
      emptyList()
    }

    val reason = when {
      safeFreeCash < minNotional ->
        "Free Cash di bawah minimal order (${if (isIdr) "Rp 25.000" else "$10 USDT"})."
      remainingCapacitySlots == 0 ->
        "Semua $tierSlotLimit slot portofolio ($usedSlots/$tierSlotLimit) terkunci pada posisi/FVG aktif."
      perSlotQuote < minNotional ->
        "Ukuran per slot (${"%.2f".format(Locale.US, perSlotQuote)}) di bawah minimal notional."
      else ->
        "${tier.name}: $usedSlots terpakai, $freeSlots slot kosong (alokasi ${"%.0f".format(Locale.US, perSlotFraction * 100)}%/slot, cadangan ${"%.0f".format(Locale.US, tier.reservePct)}%)."
    }

    return SlotAllocationPlan(
      exchange = exchange,
      quoteCurrency = quoteCurrency,
      tier = tier,
      totalFreeCapital = safeFreeCash,
      lockedRecoveryCapital = recoveryLocked,
      cashReserveCapital = reserveInFreeCashBd.toDouble(),
      deployableFreeCapital = deployableFreeCash,
      maxConcurrentSlots = tierSlotLimit,
      usedSlotsCount = usedSlots,
      availableFreeSlots = if (perSlotQuote >= minNotional) freeSlots else 0,
      allocationPerSlotQuote = perSlotQuote,
      minOrderNotionalQuote = minNotional,
      lockedPairs = lockedPairs,
      eligibleNewPairs = eligiblePairs,
      reasonId = reason,
    )
  }

  fun classifyTier(isIdr: Boolean, totalCapital: Double): PortfolioTier {
    val smallMax = if (isIdr) SMALL_TIER_MAX_IDR else SMALL_TIER_MAX_USDT
    val mediumMax = if (isIdr) MEDIUM_TIER_MAX_IDR else MEDIUM_TIER_MAX_USDT
    return when {
      totalCapital < smallMax -> PortfolioTier.SMALL
      totalCapital <= mediumMax -> PortfolioTier.MEDIUM
      else -> PortfolioTier.LARGE
    }
  }

  companion object {
    private val HUNDRED = BigDecimal.valueOf(100L)
    const val ABSOLUTE_MAX_SLOTS = 7
    const val RECOMMENDED_MAX_SLOTS_INDODAX = 2
    const val RECOMMENDED_MAX_SLOTS_USDT_EXCHANGE = 5
    const val MIN_ORDER_NOTIONAL_USDT = 10.0
    const val MIN_ORDER_NOTIONAL_IDR = 25_000.0
    const val SMALL_TIER_MAX_USDT = 150.0
    const val MEDIUM_TIER_MAX_USDT = 500.0
    const val SMALL_TIER_MAX_IDR = 2_500_000.0
    const val MEDIUM_TIER_MAX_IDR = 8_000_000.0

    /**
     * Rekomendasi batas slot konservatif per bursa:
     * - Indodax: 2 slot (selaras batas konservatif backend Python `2/6` untuk likuiditas & pajak IDR).
     * - Binance/HTX: 5 slot (selaras profil diversifikasi USDT; batas keras global tetap `ABSOLUTE_MAX_SLOTS = 7`).
     */
    fun recommendedMaxSlotsForExchange(exchange: Exchange): Int = when (exchange) {
      Exchange.INDODAX -> RECOMMENDED_MAX_SLOTS_INDODAX
      Exchange.BINANCE, Exchange.HTX -> RECOMMENDED_MAX_SLOTS_USDT_EXCHANGE
    }
  }
}
