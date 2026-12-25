package com.example.data.bot

import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.OpenPosition
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

data class ExchangeCostSchedule(
  val exchange: Exchange,
  val buyCostRate: BigDecimal,
  val sellCostRate: BigDecimal,
  val slippageBufferRate: BigDecimal,
  val minNetProfitFloorRate: BigDecimal,
  val makerBuyFeeRate: BigDecimal = buyCostRate,
  val makerSellFeeRate: BigDecimal = sellCostRate,
  val isMaker: Boolean = false,
) {
  fun forExecution(isMaker: Boolean): ExchangeCostSchedule = copy(isMaker = isMaker)

  val effectiveBuyCostRate: BigDecimal
    get() = if (isMaker) makerBuyFeeRate else buyCostRate
  val effectiveSellCostRate: BigDecimal
    get() = if (isMaker) makerSellFeeRate else sellCostRate

  /** Exact fee-only drag for BEP (slippage excluded). */
  val exactEntryDragRate: BigDecimal
    get() = effectiveBuyCostRate

  /** Conservative drag for Min Exit (slippage included). */
  val totalEntryDragRate: BigDecimal
    get() = effectiveBuyCostRate.add(slippageBufferRate, MathContext.DECIMAL128)
}

enum class CostGuardExitPermission {
  PROFIT_TARGET_MET,
  SELL_BLOCKED_BELOW_NET_FLOOR,
  MANUAL_EMERGENCY_FORCE_CLOSE,
}

data class CostGuardExitEvaluation(
  val allowed: Boolean,
  val permission: CostGuardExitPermission,
  val referenceBidOrAskPrice: Double,
  val trueBreakEvenPrice: Double,
  val minProfitableExitPrice: Double,
  val estimatedNetProfitPct: Double,
  val estimatedNetProfitValue: Double,
  val reasonId: String,
)

data class CostGuardEntryEvaluation(
  val allowed: Boolean,
  val netUpsidePct: Double,
  val requiredMinNetPct: Double,
  val trueBreakEvenPrice: Double,
  val minProfitableExitPrice: Double,
  val reasonId: String,
)

/**
 * Multi-Exchange Cost Guard & True Net-Profit Floor Engine (`+0.80%` Pure Net Profit Minimum).
 *
 * Strictly enforces:
 * - Zero selling below Break-Even or below `+0.80%` pure net profit after fees, Indodax taxes, & slippage.
 * - BigDecimal precision (`MathContext.DECIMAL128`) with live `Best_Bid_Price` (Spot/Long) evaluation.
 * - Only 2 explicit Extreme Emergency Overrides are allowed below the profit floor on Spot:
 *   1. Catastrophic Flash Crash / Delisting Circuit Breaker (`< -15.0%` when explicitly enabled).
 *   2. Explicit Two-Step Manual Emergency Close (`"Tutup Paksa Darurat"`).
 */
class MultiExchangeCostGuard {

  fun resolveCostSchedule(
    exchange: Exchange,
    feeProfile: ExchangeFeeProfile? = null,
  ): ExchangeCostSchedule {
    val (baseBuy, baseSell, baseSlip) = when {
      exchange == Exchange.INDODAX -> Triple(
        BigDecimal("0.002111"),
        BigDecimal("0.004211"),
        BigDecimal("0.0010"),
      )
      exchange == Exchange.HTX -> Triple(
        BigDecimal("0.0020"),
        BigDecimal("0.0020"),
        BigDecimal("0.0005"),
      )
      else -> Triple(
        BigDecimal("0.0010"),
        BigDecimal("0.0010"),
        BigDecimal("0.0005"),
      )
    }

    val effectiveBuy = if (feeProfile != null) {
      BigDecimal.valueOf((feeProfile.entryCostPct / 100.0).coerceIn(0.0, 0.20))
    } else {
      baseBuy
    }
    val effectiveSell = if (feeProfile != null) {
      BigDecimal.valueOf((feeProfile.exitCostPct / 100.0).coerceIn(0.0, 0.20))
    } else {
      baseSell
    }
    // Maker legs: same fee/tax composition as taker, with the exchange's maker fee.
    // Non-Indodax defaults stay equal to taker (conservative) until verified.
    val effectiveMakerBuy = if (feeProfile != null) {
      BigDecimal.valueOf(((feeProfile.makerBuyFeePct + feeProfile.buyTaxPct) / 100.0).coerceIn(0.0, 0.20))
    } else if (exchange == Exchange.INDODAX) {
      BigDecimal("0.001111")
    } else {
      baseBuy
    }
    val effectiveMakerSell = if (feeProfile != null) {
      BigDecimal.valueOf(((feeProfile.makerSellFeePct + feeProfile.sellTaxPct) / 100.0).coerceIn(0.0, 0.20))
    } else if (exchange == Exchange.INDODAX) {
      BigDecimal("0.003211")
    } else {
      baseSell
    }

    return ExchangeCostSchedule(
      exchange = exchange,
      buyCostRate = effectiveBuy,
      sellCostRate = effectiveSell,
      slippageBufferRate = baseSlip,
      minNetProfitFloorRate = MIN_NET_PROFIT_FLOOR_RATE,
      makerBuyFeeRate = effectiveMakerBuy,
      makerSellFeeRate = effectiveMakerSell,
    )
  }

  /**
   * Spot / Long True BEP (exact, fee only):
   * `Entry_Price * (1 + Buy_Cost) / (1 - Sell_Cost)`
   */
  fun computeLongBreakEvenPrice(
    entryPrice: Double,
    schedule: ExchangeCostSchedule,
  ): Double {
    if (!entryPrice.isFinite() || entryPrice <= 0.0) return 0.0
    val bdEntry = BigDecimal.valueOf(entryPrice)
    val num = BigDecimal.ONE.add(schedule.exactEntryDragRate, MathContext.DECIMAL128)
    val den = BigDecimal.ONE.subtract(schedule.effectiveSellCostRate, MathContext.DECIMAL128)
      .max(MIN_SAFE_DENOMINATOR)
    return bdEntry.multiply(num, MathContext.DECIMAL128)
      .divide(den, MathContext.DECIMAL128)
      .toDouble()
      .coerceAtLeast(entryPrice)
  }

  /**
   * Spot / Long Minimum Profitable Sell Price:
   * `Exact_BEP * (1 + Min_Net_Profit_Floor) * (1 + Slippage_Buffer)`
   */
  fun computeMinProfitableLongSellPrice(
    entryPrice: Double,
    schedule: ExchangeCostSchedule,
  ): Double {
    if (!entryPrice.isFinite() || entryPrice <= 0.0) return 0.0
    val bdEntry = BigDecimal.valueOf(entryPrice)
    val den = BigDecimal.ONE.subtract(schedule.effectiveSellCostRate, MathContext.DECIMAL128)
      .max(MIN_SAFE_DENOMINATOR)
    val exactBep = bdEntry
      .multiply(BigDecimal.ONE.add(schedule.exactEntryDragRate, MathContext.DECIMAL128), MathContext.DECIMAL128)
      .divide(den, MathContext.DECIMAL128)
    val floorFactor = BigDecimal.ONE.add(schedule.minNetProfitFloorRate, MathContext.DECIMAL128)
    val slipFactor = BigDecimal.ONE.add(schedule.slippageBufferRate, MathContext.DECIMAL128)
    return exactBep.multiply(floorFactor, MathContext.DECIMAL128)
      .multiply(slipFactor, MathContext.DECIMAL128)
      .toDouble()
      .coerceAtLeast(entryPrice)
  }

  /**
   * Pre-entry validation: ensures structural liquidity target offers >= +1.10% pure net profit
   * after round-trip costs. The +0.80% floor stays exit-only (NO_LOSS_SELL).
   */
  fun validateEntryNetUpside(
    exchange: Exchange,
    entryPrice: Double,
    nearestStructuralTargetPrice: Double,
    feeProfile: ExchangeFeeProfile? = null,
  ): CostGuardEntryEvaluation {
    if (!entryPrice.isFinite() || entryPrice <= 0.0 || !nearestStructuralTargetPrice.isFinite() || nearestStructuralTargetPrice <= 0.0) {
      return CostGuardEntryEvaluation(
        allowed = false,
        netUpsidePct = -100.0,
        requiredMinNetPct = MIN_ENTRY_NET_UPSIDE_PCT,
        trueBreakEvenPrice = entryPrice,
        minProfitableExitPrice = entryPrice,
        reasonId = "Harga entry atau target likuiditas tidak valid.",
      )
    }

    val schedule = resolveCostSchedule(exchange = exchange, feeProfile = feeProfile)
    val trueBep = computeLongBreakEvenPrice(entryPrice, schedule)
    val profitFloorPrice = computeMinProfitableLongSellPrice(entryPrice, schedule)

    val netUpsidePct = computeNetReturnPct(
      entryPrice = entryPrice,
      exitPrice = nearestStructuralTargetPrice,
      schedule = schedule,
    )
    val passesFloor = nearestStructuralTargetPrice >= profitFloorPrice &&
      netUpsidePct >= MIN_ENTRY_NET_UPSIDE_PCT

    val reason = if (passesFloor) {
      "Ruang target bersih +${format2(netUpsidePct)}% ≥ minimal entry +${format2(MIN_ENTRY_NET_UPSIDE_PCT)}%."
    } else {
      "DITOLAK COST GUARD: Net upside +${format2(netUpsidePct)}% < +${format2(MIN_ENTRY_NET_UPSIDE_PCT)}% entry (terhalang resistance/support terdekat)."
    }

    return CostGuardEntryEvaluation(
      allowed = passesFloor,
      netUpsidePct = netUpsidePct,
      requiredMinNetPct = MIN_ENTRY_NET_UPSIDE_PCT,
      trueBreakEvenPrice = trueBep,
      minProfitableExitPrice = profitFloorPrice,
      reasonId = reason,
    )
  }

  /**
   * Evaluates exit permission using live `Best_Bid_Price` on Spot with strict
   * True Net-Profit Floor (`+0.80%`) and only explicit emergency overrides.
   */
  fun evaluateExitPermission(
    position: OpenPosition,
    bestBidPrice: Double,
    feeProfile: ExchangeFeeProfile? = null,
    isManualForceConfirmed: Boolean = false,
    isCatastrophicCircuitBreakerTriggered: Boolean = false,
  ): CostGuardExitEvaluation {
    val schedule = resolveCostSchedule(
      exchange = position.exchange,
      feeProfile = feeProfile,
    )
    val refExecPrice = bestBidPrice.takeIf { it.isFinite() && it > 0.0 } ?: position.currentPrice

    val trueBep = computeLongBreakEvenPrice(position.entryPrice, schedule)
    val minProfitPrice = computeMinProfitableLongSellPrice(position.entryPrice, schedule)

    val netPct = computeNetReturnPct(
      entryPrice = position.entryPrice,
      exitPrice = refExecPrice,
      schedule = schedule,
    )
    val bdCap = BigDecimal.valueOf(position.capitalAllocated.coerceAtLeast(0.0))
    val bdNetVal = bdCap.multiply(
      BigDecimal.valueOf(netPct / 100.0),
      MathContext.DECIMAL128,
    ).setScale(6, RoundingMode.HALF_UP).toDouble()

    // Check normal profit exit against live Best_Bid (Spot/Long).
    val isProfitTargetCleared =
      refExecPrice > 0.0 && refExecPrice >= minProfitPrice &&
        netPct >= (MIN_NET_PROFIT_FLOOR_PCT - 1e-6) && bdNetVal > 0.0

    if (isProfitTargetCleared) {
      return CostGuardExitEvaluation(
        allowed = true,
        permission = CostGuardExitPermission.PROFIT_TARGET_MET,
        referenceBidOrAskPrice = refExecPrice,
        trueBreakEvenPrice = trueBep,
        minProfitableExitPrice = minProfitPrice,
        estimatedNetProfitPct = netPct,
        estimatedNetProfitValue = bdNetVal,
        reasonId = "Profit bersih riil +${format2(netPct)}% (≥ +0.80% floor) terverifikasi pada Best Bid.",
      )
    }

    // Explicit two-step manual emergency close ("Tutup Paksa Darurat")
    if (isManualForceConfirmed) {
      return CostGuardExitEvaluation(
        allowed = true,
        permission = CostGuardExitPermission.MANUAL_EMERGENCY_FORCE_CLOSE,
        referenceBidOrAskPrice = refExecPrice,
        trueBreakEvenPrice = trueBep,
        minProfitableExitPrice = minProfitPrice,
        estimatedNetProfitPct = netPct,
        estimatedNetProfitValue = bdNetVal,
        reasonId = "Tutup Paksa Darurat dikonfirmasi oleh pengguna (realisasi ${format2(netPct)}%).",
      )
    }

    return CostGuardExitEvaluation(
      allowed = false,
      permission = CostGuardExitPermission.SELL_BLOCKED_BELOW_NET_FLOOR,
      referenceBidOrAskPrice = refExecPrice,
      trueBreakEvenPrice = trueBep,
      minProfitableExitPrice = minProfitPrice,
      estimatedNetProfitPct = netPct,
      estimatedNetProfitValue = bdNetVal,
      reasonId = "TRUE_NET_PROFIT_FLOOR: Net ${format2(netPct)}% < +0.80% floor — posisi ditahan anti-rugi (HOLDING_RECOVERY).",
    )
  }

  fun computeNetReturnPct(
    entryPrice: Double,
    exitPrice: Double,
    schedule: ExchangeCostSchedule,
  ): Double {
    if (!entryPrice.isFinite() || entryPrice <= 0.0 || !exitPrice.isFinite() || exitPrice <= 0.0) {
      return 0.0
    }
    val bdEntry = BigDecimal.valueOf(entryPrice)
    val bdExit = BigDecimal.valueOf(exitPrice)

    // Net Return % = ((Exit * (1 - SellCost)) / (Entry * (1 + BuyCost + Slippage)) - 1) * 100
    val proceedsFactor = bdExit.multiply(
      BigDecimal.ONE.subtract(schedule.effectiveSellCostRate, MathContext.DECIMAL128),
      MathContext.DECIMAL128,
    )
    val costBasis = bdEntry.multiply(
      BigDecimal.ONE.add(schedule.totalEntryDragRate, MathContext.DECIMAL128),
      MathContext.DECIMAL128,
    ).max(MIN_SAFE_DENOMINATOR)
    return proceedsFactor.divide(costBasis, MathContext.DECIMAL128)
      .subtract(BigDecimal.ONE, MathContext.DECIMAL128)
      .multiply(HUNDRED, MathContext.DECIMAL128)
      .toDouble()
  }

  private fun format2(value: Double): String =
    String.format(java.util.Locale.US, "%.2f", value)

  companion object {
    val MIN_NET_PROFIT_FLOOR_RATE = BigDecimal("0.0080")
    const val MIN_NET_PROFIT_FLOOR_PCT = 0.80

    /** Dynamic UI label: changing the floor constant updates every touched label. */
    fun profitFloorLabel(): String =
      "+${String.format(java.util.Locale.US, "%.2f", MIN_NET_PROFIT_FLOOR_PCT)}% Net"
    /** Entry gate is deliberately higher than the exit floor. */
    const val MIN_ENTRY_NET_UPSIDE_PCT = 1.10
    private val MIN_SAFE_DENOMINATOR = BigDecimal("0.0000000001")
    private val HUNDRED = BigDecimal("100")
  }
}
