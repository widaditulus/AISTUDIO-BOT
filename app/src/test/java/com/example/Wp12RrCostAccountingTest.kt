package com.example

import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.ExchangeFeeRegistry
import com.example.model.LongTermTrend
import com.example.model.MacdTrend
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MarketRegime
import com.example.model.MomentumDirection
import com.example.model.OhlcvCandle
import com.example.model.ShortTermMomentum
import com.example.model.ShortTimeframe
import com.example.model.TechnicalBreakdown
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP12 [P2] — Perhitungan Risk/Reward wajib memasukkan biaya sisi rugi
 * (`riskAmount = (entry - SL) + fee + pajak + slippage`) sambil mempertahankan ambang R:R 1.50.
 */
class Wp12RrCostAccountingTest {

  private val engine = QuantIndicatorEngine()

  private fun breakdownFixture(
    regime: MarketRegime,
    nearestSupport: Double,
    nearestResistance: Double,
    atr14: Double = 750.0,
    atrPct: Double = 0.75,
  ) = TechnicalBreakdown(
    emaStatusBadge = regime.labelId,
    ema9 = 100_050.0,
    ema21 = 100_020.0,
    ema50 = 100_000.0,
    ema200 = 99_950.0,
    emaExplanationId = "",
    bbStatusBadge = "NORMAL",
    bbUpper = 101_000.0,
    bbMiddle = 100_000.0,
    bbLower = nearestSupport,
    bbWidthPct = 1.9,
    bbExplanationId = "",
    rsiStatusBadge = "NETRAL",
    rsi14 = 48.0,
    rsiExplanationId = "",
    macdStatusBadge = "NETRAL",
    macdLine = 0.0,
    macdSignal = 0.0,
    macdHist = 0.0,
    macdExplanationId = "",
    nearestSupport = nearestSupport,
    nearestResistance = nearestResistance,
    volumeSpikeRatio = 1.1,
    srVolumeExplanationId = "",
    atr14 = atr14,
    atrPct = atrPct,
    supportDistancePct = ((100_000.0 - nearestSupport) / 100_000.0) * 100.0,
    resistanceDistancePct = ((nearestResistance - 100_000.0) / 100_000.0) * 100.0,
  )

  private fun sampleCandles(): List<OhlcvCandle> {
    val now = 1_765_000_000L
    return (0 until 60).map { i ->
      val close = 100_000.0 + if (i % 2 == 0) 150.0 else -150.0
      OhlcvCandle(now - (60 - i) * 900L, close - 80.0, close + 400.0, close - 400.0, close, 500.0)
    }
  }

  private fun sampleShortMap() = mapOf(
    ShortTimeframe.M15 to ShortTermMomentum(
      timeframe = ShortTimeframe.M15,
      direction = MomentumDirection.NEUTRAL,
      score = 5,
      rsi14 = 48.0,
      macdHist = 0.0,
      macdTrend = MacdTrend.RISING,
      volumeSpike = 1.1,
    ),
  )

  @Test
  fun riskRewardRatio_accountsForLossSideFeeTaxAndSlippage_lowerThanPriceOnlyRisk() {
    val indodaxFee = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val zeroFee = ExchangeFeeProfile(
      exchange = Exchange.BINANCE,
      buyFeePct = 0.0,
      buyTaxPct = 0.0,
      sellFeePct = 0.0,
      sellTaxPct = 0.0,
      makerBuyFeePct = 0.0,
      makerSellFeePct = 0.0,
      buyBourseFeePct = 0.0,
      sellBourseFeePct = 0.0,
      sourceLabel = "Zero Fee",
    )
    val candles = sampleCandles()
    val shortMap = sampleShortMap()
    val bd = breakdownFixture(MarketRegime.SIDEWAYS_RANGING, nearestSupport = 99_100.0, nearestResistance = 102_000.0)
    val macro = LongTermTrend(
      timeframe = MacroTimeframe.D1,
      direction = MacroDirection.RANGING,
      ema50 = 100_000.0,
      ema200 = 99_900.0,
      isAboveEma200 = true,
      isGoldenCross = true,
      adx14 = 17.0,
      support = 99_000.0,
      resistance = 102_200.0,
    )

    val planIndodax = engine.buildOpportunityActionPlan(
      price = 100_000.0,
      confluenceScore = 10,
      regime = MarketRegime.SIDEWAYS_RANGING,
      shortTermMap = shortMap,
      selectedMacro = macro,
      breakdown = bd,
      feeProfile = indodaxFee,
      candles15m = candles,
      orderbookDepth = null,
    )
    val planZero = engine.buildOpportunityActionPlan(
      price = 100_000.0,
      confluenceScore = 10,
      regime = MarketRegime.SIDEWAYS_RANGING,
      shortTermMap = shortMap,
      selectedMacro = macro,
      breakdown = bd,
      feeProfile = zeroFee,
      candles15m = candles,
      orderbookDepth = null,
    )

    val priceOnlyRisk = (planIndodax.buyPullbackPrice - planIndodax.stopLossPrice).coerceAtLeast(planIndodax.buyPullbackPrice * 0.005)
    val slipRate = ExchangeFeeRegistry.estimateExecutionSlippagePct(bd.atrPct, isMarketOrder = true) / 100.0
    val expectedLossSideCost =
      (planIndodax.buyPullbackPrice * (indodaxFee.entryCostPct / 100.0)) +
        (planIndodax.stopLossPrice * (indodaxFee.exitCostPct / 100.0)) +
        (planIndodax.stopLossPrice * slipRate)
    val reward = (planIndodax.targetTakeProfitPrice - planIndodax.breakevenPrice).coerceAtLeast(0.0)
    val expectedRr = reward / (priceOnlyRisk + expectedLossSideCost)
    val priceOnlyRr = reward / priceOnlyRisk

    assertTrue("R:R Indodax wajib lebih kecil dari R:R tanpa biaya sisi rugi ($expectedRr < $priceOnlyRr)", planIndodax.riskRewardRatio < priceOnlyRr - 0.05)
    assertTrue("R:R Indodax (${planIndodax.riskRewardRatio}) harus mendekati $expectedRr", kotlin.math.abs(planIndodax.riskRewardRatio - expectedRr) < 0.01)
    assertTrue("R:R Zero-fee harus lebih besar dari Indodax", planZero.riskRewardRatio > planIndodax.riskRewardRatio)
  }

  @Test
  fun borderlineSidewaysSetup_flipsToNoTradeZone_whenLossSideCostsPushRrBelow1_50() {
    val fee = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val candles = sampleCandles()
    val shortMap = sampleShortMap()
    val bd = breakdownFixture(MarketRegime.SIDEWAYS_RANGING, nearestSupport = 99_100.0, nearestResistance = 101_500.0)
    val macro = LongTermTrend(
      timeframe = MacroTimeframe.D1,
      direction = MacroDirection.RANGING,
      ema50 = 100_000.0,
      ema200 = 99_900.0,
      isAboveEma200 = true,
      isGoldenCross = true,
      adx14 = 17.0,
      support = 99_000.0,
      resistance = 101_600.0,
    )

    val plan = engine.buildOpportunityActionPlan(
      price = 100_000.0,
      confluenceScore = 10,
      regime = MarketRegime.SIDEWAYS_RANGING,
      shortTermMap = shortMap,
      selectedMacro = macro,
      breakdown = bd,
      feeProfile = fee,
      candles15m = candles,
      orderbookDepth = null,
    )

    val oldRawRisk = (plan.buyPullbackPrice - plan.stopLossPrice).coerceAtLeast(plan.buyPullbackPrice * 0.005)
    val oldRr = (plan.targetTakeProfitPrice - plan.breakevenPrice).coerceAtLeast(0.0) / oldRawRisk
    assertTrue("Prasyarat: R:R lama tanpa biaya sisi rugi lolos >= 1.50 (got $oldRr)", oldRr >= 1.50)
    assertTrue(
      "R:R baru wajib turun di bawah 1.50 setelah biaya sisi rugi dimasukkan (got ${plan.riskRewardRatio})",
      plan.riskRewardRatio < 1.50,
    )
    assertTrue("Setup borderline wajib berubah menjadi NO-TRADE ZONE", plan.isNoTradeZone)
  }

  @Test
  fun auditFixtureSweep_countsHowManySetupsFlipDueToLossSideCosts() {
    val feeIndodax = AppSettings().feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val feeBinance = AppSettings().feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    val candles = sampleCandles()
    val shortMap = sampleShortMap()

    val scenarios = listOf(
      Triple(Exchange.INDODAX, MarketRegime.SIDEWAYS_RANGING, 101_500.0),
      Triple(Exchange.INDODAX, MarketRegime.BEARISH_CORRECTION, 101_800.0),
      Triple(Exchange.INDODAX, MarketRegime.SIDEWAYS_RANGING, 105_000.0),
      Triple(Exchange.BINANCE, MarketRegime.SIDEWAYS_RANGING, 101_400.0),
      Triple(Exchange.INDODAX, MarketRegime.STRONG_BULLISH, 104_000.0),
      Triple(Exchange.BINANCE, MarketRegime.WEAK_BULLISH, 104_000.0),
    )

    var changedCount = 0
    for ((ex, regime, resPrice) in scenarios) {
      val fee = if (ex == Exchange.INDODAX) feeIndodax else feeBinance
      val bd = breakdownFixture(regime, nearestSupport = 99_100.0, nearestResistance = resPrice)
      val macro = LongTermTrend(
        timeframe = MacroTimeframe.D1,
        direction = MacroDirection.RANGING,
        ema50 = 100_000.0,
        ema200 = 99_900.0,
        isAboveEma200 = true,
        isGoldenCross = true,
        adx14 = 18.0,
        support = 99_000.0,
        resistance = resPrice + 200.0,
      )
      val plan = engine.buildOpportunityActionPlan(
        price = 100_000.0,
        confluenceScore = 15,
        regime = regime,
        shortTermMap = shortMap,
        selectedMacro = macro,
        breakdown = bd,
        feeProfile = fee,
        candles15m = candles,
        orderbookDepth = null,
      )
      val oldRawRisk = (plan.buyPullbackPrice - plan.stopLossPrice).coerceAtLeast(plan.buyPullbackPrice * 0.005)
      val oldRr = (plan.targetTakeProfitPrice - plan.breakevenPrice).coerceAtLeast(0.0) / oldRawRisk
      val oldAllowed = oldRr >= 1.50
      val newAllowed = plan.riskRewardRatio >= 1.50
      if (oldAllowed != newAllowed) changedCount++
    }
    println("WP12_SWEEP_CHANGED_STATUS_COUNT=$changedCount/${scenarios.size}")
    assertTrue("Minimal 1 setup uji harus berubah status saat biaya sisi rugi diperhitungkan", changedCount >= 1)
  }
}
