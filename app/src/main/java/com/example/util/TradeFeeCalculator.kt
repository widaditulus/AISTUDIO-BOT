package com.example.util

import com.example.model.CalculatorAmountMode
import com.example.model.CalculatorOrderType
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.TradeProfitCalculation

object TradeFeeCalculator {
  fun calculate(
    exchange: Exchange,
    pair: String,
    feeProfile: ExchangeFeeProfile,
    buyOrderType: CalculatorOrderType,
    sellOrderType: CalculatorOrderType,
    buyPrice: Double,
    sellPrice: Double,
    amountMode: CalculatorAmountMode,
    inputAmount: Double,
    customBuyFeePctOverride: Double? = null,
    customSellFeePctOverride: Double? = null,
  ): TradeProfitCalculation? {
    if (!buyPrice.isFinite() || !sellPrice.isFinite() || !inputAmount.isFinite()) return null
    if (buyPrice <= 0.0 || sellPrice <= 0.0 || inputAmount <= 0.0) return null

    val quote = exchange.quoteCurrencyForPair(pair)
    val baseCoin = pair.substringBefore('/').trim().ifBlank { "KOIN" }

    val profileBuyPct = when (buyOrderType) {
      CalculatorOrderType.MAKER -> feeProfile.makerBuyCostPct
      CalculatorOrderType.TAKER -> feeProfile.entryCostPct
    }
    val profileSellPct = when (sellOrderType) {
      CalculatorOrderType.MAKER -> feeProfile.makerSellCostPct
      CalculatorOrderType.TAKER -> feeProfile.exitCostPct
    }

    val appliedBuyPct = (customBuyFeePctOverride ?: profileBuyPct).coerceIn(0.0, 25.0)
    val appliedSellPct = (customSellFeePctOverride ?: profileSellPct).coerceIn(0.0, 25.0)
    val buyRate = appliedBuyPct / 100.0
    val sellRate = appliedSellPct / 100.0

    val grossBuyCapital: Double
    val netBuyForCoin: Double
    val coinQuantity: Double
    val buyFeeAndTaxAmount: Double
    val grossSellValue: Double
    val sellFeeAndTaxAmount: Double
    val netSellProceeds: Double
    val grossProfitValue: Double
    val breakEvenSellPrice: Double

    when (amountMode) {
      CalculatorAmountMode.CAPITAL -> {
        grossBuyCapital = inputAmount
        buyFeeAndTaxAmount = grossBuyCapital * buyRate
        netBuyForCoin = (grossBuyCapital - buyFeeAndTaxAmount).coerceAtLeast(0.0)
        coinQuantity = netBuyForCoin / buyPrice
        grossSellValue = coinQuantity * sellPrice
        sellFeeAndTaxAmount = grossSellValue * sellRate
        netSellProceeds = (grossSellValue - sellFeeAndTaxAmount).coerceAtLeast(0.0)
        grossProfitValue = (grossBuyCapital * (sellPrice / buyPrice)) - grossBuyCapital
        val denom = (1.0 - buyRate) * (1.0 - sellRate)
        breakEvenSellPrice = if (denom > 0.0) buyPrice / denom else buyPrice
      }
      CalculatorAmountMode.COIN_QTY -> {
        coinQuantity = inputAmount
        netBuyForCoin = coinQuantity * buyPrice
        buyFeeAndTaxAmount = netBuyForCoin * buyRate
        grossBuyCapital = netBuyForCoin + buyFeeAndTaxAmount
        grossSellValue = coinQuantity * sellPrice
        sellFeeAndTaxAmount = grossSellValue * sellRate
        netSellProceeds = (grossSellValue - sellFeeAndTaxAmount).coerceAtLeast(0.0)
        grossProfitValue = (sellPrice - buyPrice) * coinQuantity
        val denom = 1.0 - sellRate
        breakEvenSellPrice = if (denom > 0.0) (buyPrice * (1.0 + buyRate)) / denom else buyPrice
      }
    }

    val totalFeesAndTaxAmount = buyFeeAndTaxAmount + sellFeeAndTaxAmount
    val totalFeesAndTaxPct = appliedBuyPct + appliedSellPct
    val grossProfitPct = ((sellPrice - buyPrice) / buyPrice) * 100.0
    val netProfitValue = netSellProceeds - grossBuyCapital
    val netProfitPct = if (grossBuyCapital > 0.0) (netProfitValue / grossBuyCapital) * 100.0 else 0.0
    val breakEvenGainPct = ((breakEvenSellPrice - buyPrice) / buyPrice) * 100.0

    // Maker + Maker comparison using same capital / coin quantity for transparent savings view
    val makerBuyRate = feeProfile.makerBuyCostPct.coerceIn(0.0, 25.0) / 100.0
    val makerSellRate = feeProfile.makerSellCostPct.coerceIn(0.0, 25.0) / 100.0
    val makerCapital: Double
    val makerBuyFee: Double
    val makerCoinQty: Double
    if (amountMode == CalculatorAmountMode.CAPITAL) {
      makerCapital = inputAmount
      makerBuyFee = makerCapital * makerBuyRate
      makerCoinQty = (makerCapital - makerBuyFee).coerceAtLeast(0.0) / buyPrice
    } else {
      makerCoinQty = inputAmount
      val sub = makerCoinQty * buyPrice
      makerBuyFee = sub * makerBuyRate
      makerCapital = sub + makerBuyFee
    }
    val makerGrossSell = makerCoinQty * sellPrice
    val makerSellFee = makerGrossSell * makerSellRate
    val makerNetProceeds = (makerGrossSell - makerSellFee).coerceAtLeast(0.0)
    val makerNetProfitValue = makerNetProceeds - makerCapital
    val makerNetProfitPct = if (makerCapital > 0.0) (makerNetProfitValue / makerCapital) * 100.0 else 0.0
    val makerTotalFees = makerBuyFee + makerSellFee
    val makerFeeSavings = totalFeesAndTaxAmount - makerTotalFees

    return TradeProfitCalculation(
      exchange = exchange,
      pair = pair,
      quoteCurrency = quote,
      baseCoin = baseCoin,
      buyPrice = buyPrice,
      sellPrice = sellPrice,
      grossBuyCapital = grossBuyCapital,
      netBuyForCoin = netBuyForCoin,
      coinQuantity = coinQuantity,
      buyFeeAndTaxPct = appliedBuyPct,
      buyFeeAndTaxAmount = buyFeeAndTaxAmount,
      sellFeeAndTaxPct = appliedSellPct,
      sellFeeAndTaxAmount = sellFeeAndTaxAmount,
      totalFeesAndTaxPct = totalFeesAndTaxPct,
      totalFeesAndTaxAmount = totalFeesAndTaxAmount,
      grossSellValue = grossSellValue,
      netSellProceeds = netSellProceeds,
      grossProfitValue = grossProfitValue,
      grossProfitPct = grossProfitPct,
      netProfitValue = netProfitValue,
      netProfitPct = netProfitPct,
      breakEvenSellPrice = breakEvenSellPrice,
      breakEvenGainPct = breakEvenGainPct,
      makerComparisonNetProfitValue = makerNetProfitValue,
      makerComparisonNetProfitPct = makerNetProfitPct,
      makerFeeSavings = makerFeeSavings,
    )
  }

  fun computeBreakEvenSellPrice(
    buyPrice: Double,
    buyFeeAndTaxPct: Double,
    sellFeeAndTaxPct: Double,
    amountMode: CalculatorAmountMode,
  ): Double? {
    if (!buyPrice.isFinite() || buyPrice <= 0.0) return null
    val buyRate = buyFeeAndTaxPct.coerceIn(0.0, 25.0) / 100.0
    val sellRate = sellFeeAndTaxPct.coerceIn(0.0, 25.0) / 100.0
    return when (amountMode) {
      CalculatorAmountMode.CAPITAL -> {
        val denom = (1.0 - buyRate) * (1.0 - sellRate)
        if (denom > 0.0) buyPrice / denom else null
      }
      CalculatorAmountMode.COIN_QTY -> {
        val denom = 1.0 - sellRate
        if (denom > 0.0) (buyPrice * (1.0 + buyRate)) / denom else null
      }
    }
  }
}
