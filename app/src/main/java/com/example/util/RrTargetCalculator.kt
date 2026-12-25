package com.example.util

import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

data class RrTargetProjection(
  val exchange: Exchange,
  val pair: String,
  val quoteCurrency: String,
  val entryPrice: Double,
  val stopLossPrice: Double,
  val breakEvenPrice: Double,
  val riskPerUnit: Double,
  val targetRrRatio: Double,
  val actualRrRatio: Double,
  val targetPrice: Double,
  val grossGainPct: Double,
  val netProfitAfterFeePct: Double,
  val roundTripFeeTaxPct: Double,
)

/**
 * Computes exact fee-aware take-profit targets given Entry, Stop-Loss, exchange fee profile,
 * and desired Risk-Reward (R:R) multiplier above net Break-Even Price (BEP).
 */
object RrTargetCalculator {
  const val MIN_RR_RATIO = 0.80
  const val MAX_RR_RATIO = 10.0
  private val HUNDRED = BigDecimal("100")
  private val MIN_RISK_FLOOR = BigDecimal("1e-12")

  fun computeTarget(
    exchange: Exchange,
    pair: String,
    entryPrice: Double,
    stopLossPrice: Double,
    feeProfile: ExchangeFeeProfile,
    targetRrRatio: Double,
    isMakerOrder: Boolean = false,
  ): RrTargetProjection? {
    if (!entryPrice.isFinite() || !stopLossPrice.isFinite() || !targetRrRatio.isFinite()) return null
    if (entryPrice <= 0.0 || stopLossPrice <= 0.0 || stopLossPrice >= entryPrice) return null
    if (targetRrRatio < MIN_RR_RATIO || targetRrRatio > MAX_RR_RATIO) return null

    val quote = exchange.quoteCurrencyForPair(pair)
    val buyPct = (if (isMakerOrder) feeProfile.makerBuyCostPct else feeProfile.entryCostPct).coerceIn(0.0, 25.0)
    val sellPct = (if (isMakerOrder) feeProfile.makerSellCostPct else feeProfile.exitCostPct).coerceIn(0.0, 25.0)

    val bdEntry = BigDecimal.valueOf(entryPrice)
    val bdStop = BigDecimal.valueOf(stopLossPrice)
    val bdRr = BigDecimal.valueOf(targetRrRatio)
    val bdBuyRate = BigDecimal.valueOf(buyPct).divide(HUNDRED, MathContext.DECIMAL128)
    val bdSellRate = BigDecimal.valueOf(sellPct).divide(HUNDRED, MathContext.DECIMAL128)
    val bdDenom = BigDecimal.ONE.subtract(bdBuyRate, MathContext.DECIMAL128)
      .multiply(BigDecimal.ONE.subtract(bdSellRate, MathContext.DECIMAL128), MathContext.DECIMAL128)
    if (bdDenom <= BigDecimal.ZERO) return null

    val bdBreakEven = bdEntry.divide(bdDenom, MathContext.DECIMAL128)
    val bdRiskPerUnit = bdEntry.subtract(bdStop, MathContext.DECIMAL128).max(MIN_RISK_FLOOR)
    val bdRawTarget = bdBreakEven.add(bdRiskPerUnit.multiply(bdRr, MathContext.DECIMAL128), MathContext.DECIMAL128)

    val rawTargetDouble = bdRawTarget.toDouble()
    val breakEvenDouble = bdBreakEven.toDouble()
    if (!rawTargetDouble.isFinite() || !breakEvenDouble.isFinite() || rawTargetDouble <= breakEvenDouble) return null

    val targetPrice = ceilToExchangeTick(
      rawPrice = rawTargetDouble,
      exchange = exchange,
      quoteCurrency = quote,
    )
    val bdTarget = BigDecimal.valueOf(targetPrice)
    val grossGainPct = bdTarget.subtract(bdEntry, MathContext.DECIMAL128)
      .divide(bdEntry, MathContext.DECIMAL128)
      .multiply(HUNDRED, MathContext.DECIMAL128)
      .toDouble()
    val netProfitAfterFeePct = bdTarget.multiply(bdDenom, MathContext.DECIMAL128)
      .divide(bdEntry, MathContext.DECIMAL128)
      .subtract(BigDecimal.ONE, MathContext.DECIMAL128)
      .multiply(HUNDRED, MathContext.DECIMAL128)
      .toDouble()
    val actualRrRatio = bdTarget.subtract(bdBreakEven, MathContext.DECIMAL128)
      .divide(bdRiskPerUnit, MathContext.DECIMAL128)
      .toDouble()

    return RrTargetProjection(
      exchange = exchange,
      pair = pair,
      quoteCurrency = quote,
      entryPrice = entryPrice,
      stopLossPrice = stopLossPrice,
      breakEvenPrice = breakEvenDouble,
      riskPerUnit = bdRiskPerUnit.toDouble(),
      targetRrRatio = targetRrRatio,
      actualRrRatio = actualRrRatio,
      targetPrice = targetPrice,
      grossGainPct = grossGainPct,
      netProfitAfterFeePct = netProfitAfterFeePct,
      roundTripFeeTaxPct = buyPct + sellPct,
    )
  }

  fun ceilToExchangeTick(
    rawPrice: Double,
    exchange: Exchange,
    quoteCurrency: String,
  ): Double {
    if (!rawPrice.isFinite() || rawPrice <= 0.0) return rawPrice
    val scale = if (exchange == Exchange.INDODAX && quoteCurrency.equals("IDR", ignoreCase = true)) {
      0
    } else {
      when {
        rawPrice >= 1000.0 -> 2
        rawPrice >= 10.0 -> 3
        rawPrice >= 1.0 -> 4
        rawPrice >= 0.01 -> 5
        rawPrice >= 1e-6 -> 8
        rawPrice >= 1e-8 -> 10
        else -> 12
      }
    }
    return BigDecimal.valueOf(rawPrice)
      .setScale(scale, RoundingMode.CEILING)
      .toDouble()
  }
}
