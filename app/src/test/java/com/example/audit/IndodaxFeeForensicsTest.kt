package com.example.audit

import com.example.data.bot.CapitalAmmoGuard
import com.example.data.bot.CostGuardExitPermission
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.PaperTradingBotEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.CalculatorAmountMode
import com.example.model.CalculatorOrderType
import com.example.model.Exchange
import com.example.model.ExchangeFeeRegistry
import com.example.model.ScalpingStrategy
import com.example.model.VirtualWallets
import com.example.util.TradeFeeCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class IndodaxFeeForensicsTest {

  private val defaultSettings = AppSettings()

  @Test
  fun `suite 1 - Indodax official fee registry matches IDR and USDT Maker and Taker tariffs`() {
    val idrSpec = ExchangeFeeRegistry.officialSpecFor(Exchange.INDODAX, "BTC/IDR")
    assertEquals("IDR", idrSpec.marketQuote)
    assertEquals(0.1111, idrSpec.totalMakerBuyPct, 1e-6)
    assertEquals(0.3211, idrSpec.totalMakerSellPct, 1e-6)
    assertEquals(0.2111, idrSpec.totalTakerBuyPct, 1e-6)
    assertEquals(0.4211, idrSpec.totalTakerSellPct, 1e-6)
    assertEquals(0.4322, idrSpec.makerRoundTripPct, 1e-6)
    assertEquals(0.6322, idrSpec.takerRoundTripPct, 1e-6)

    val usdtSpec = ExchangeFeeRegistry.officialSpecFor(Exchange.INDODAX, "BTC/USDT")
    assertEquals("USDT", usdtSpec.marketQuote)
    assertEquals(0.2622, usdtSpec.totalMakerBuyPct, 1e-6)
    assertEquals(0.2622, usdtSpec.totalMakerSellPct, 1e-6)
    assertEquals(0.2922, usdtSpec.totalTakerBuyPct, 1e-6)
    assertEquals(0.2922, usdtSpec.totalTakerSellPct, 1e-6)
    assertEquals(0.5244, usdtSpec.makerRoundTripPct, 1e-6)
    assertEquals(0.5844, usdtSpec.takerRoundTripPct, 1e-6)
  }

  @Test
  fun `suite 2 - 20 Indodax combinations match exact mathematical oracle within 1e-6 and benchmark reference figures`() {
    data class Scenario(
      val pair: String,
      val buyType: CalculatorOrderType,
      val sellType: CalculatorOrderType,
      val amountMode: CalculatorAmountMode,
      val buyPrice: Double,
      val sellPrice: Double,
      val inputAmount: Double,
    )

    val scenarios = listOf(
      // 1-8: IDR Maker/Taker combinations across Profit (140) & Loss (80)
      Scenario("BTC/IDR", CalculatorOrderType.TAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.CAPITAL, 100.0, 140.0, 100_000_000.0),
      Scenario("BTC/IDR", CalculatorOrderType.MAKER, CalculatorOrderType.MAKER, CalculatorAmountMode.CAPITAL, 100.0, 140.0, 100_000_000.0),
      Scenario("BTC/IDR", CalculatorOrderType.MAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.CAPITAL, 100.0, 140.0, 100_000_000.0),
      Scenario("BTC/IDR", CalculatorOrderType.TAKER, CalculatorOrderType.MAKER, CalculatorAmountMode.CAPITAL, 100.0, 140.0, 100_000_000.0),
      Scenario("BTC/IDR", CalculatorOrderType.TAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.CAPITAL, 100.0, 80.0, 100_000_000.0),
      Scenario("BTC/IDR", CalculatorOrderType.MAKER, CalculatorOrderType.MAKER, CalculatorAmountMode.CAPITAL, 100.0, 80.0, 100_000_000.0),
      Scenario("BTC/IDR", CalculatorOrderType.MAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.CAPITAL, 100.0, 80.0, 100_000_000.0),
      Scenario("BTC/IDR", CalculatorOrderType.TAKER, CalculatorOrderType.MAKER, CalculatorAmountMode.CAPITAL, 100.0, 80.0, 100_000_000.0),
      // 9-16: USDT Maker/Taker combinations across Profit (140) & Loss (80)
      Scenario("BTC/USDT", CalculatorOrderType.TAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.CAPITAL, 100.0, 140.0, 10_000.0),
      Scenario("BTC/USDT", CalculatorOrderType.MAKER, CalculatorOrderType.MAKER, CalculatorAmountMode.CAPITAL, 100.0, 140.0, 10_000.0),
      Scenario("BTC/USDT", CalculatorOrderType.MAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.CAPITAL, 100.0, 140.0, 10_000.0),
      Scenario("BTC/USDT", CalculatorOrderType.TAKER, CalculatorOrderType.MAKER, CalculatorAmountMode.CAPITAL, 100.0, 140.0, 10_000.0),
      Scenario("BTC/USDT", CalculatorOrderType.TAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.CAPITAL, 100.0, 80.0, 10_000.0),
      Scenario("BTC/USDT", CalculatorOrderType.MAKER, CalculatorOrderType.MAKER, CalculatorAmountMode.CAPITAL, 100.0, 80.0, 10_000.0),
      Scenario("BTC/USDT", CalculatorOrderType.MAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.CAPITAL, 100.0, 80.0, 10_000.0),
      Scenario("BTC/USDT", CalculatorOrderType.TAKER, CalculatorOrderType.MAKER, CalculatorAmountMode.CAPITAL, 100.0, 80.0, 10_000.0),
      // 17-20: COIN_QTY mode on IDR & USDT across Maker/Taker & Profit/Loss
      Scenario("ETH/IDR", CalculatorOrderType.TAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.COIN_QTY, 100.0, 140.0, 1_000_000.0),
      Scenario("ETH/IDR", CalculatorOrderType.MAKER, CalculatorOrderType.MAKER, CalculatorAmountMode.COIN_QTY, 100.0, 80.0, 1_000_000.0),
      Scenario("ETH/USDT", CalculatorOrderType.TAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.COIN_QTY, 100.0, 140.0, 100.0),
      Scenario("ETH/USDT", CalculatorOrderType.MAKER, CalculatorOrderType.TAKER, CalculatorAmountMode.COIN_QTY, 100.0, 80.0, 100.0),
    )

    assertEquals(20, scenarios.size)

    scenarios.forEachIndexed { idx, s ->
      val profile = defaultSettings.feeProfileFor(Exchange.INDODAX, s.pair)
      val calc = TradeFeeCalculator.calculate(
        exchange = Exchange.INDODAX,
        pair = s.pair,
        feeProfile = profile,
        buyOrderType = s.buyType,
        sellOrderType = s.sellType,
        buyPrice = s.buyPrice,
        sellPrice = s.sellPrice,
        amountMode = s.amountMode,
        inputAmount = s.inputAmount,
      )
      assertNotNull("Scenario ${idx + 1} returned null", calc)
      val res = calc!!

      val buyRate = (if (s.buyType == CalculatorOrderType.MAKER) profile.makerBuyCostPct else profile.entryCostPct) / 100.0
      val sellRate = (if (s.sellType == CalculatorOrderType.MAKER) profile.makerSellCostPct else profile.exitCostPct) / 100.0

      val expectedGrossBuyCapital: Double
      val expectedBuyFee: Double
      val expectedQty: Double
      val expectedBep: Double
      if (s.amountMode == CalculatorAmountMode.CAPITAL) {
        expectedGrossBuyCapital = s.inputAmount
        expectedBuyFee = expectedGrossBuyCapital * buyRate
        expectedQty = (expectedGrossBuyCapital - expectedBuyFee) / s.buyPrice
        expectedBep = s.buyPrice / ((1.0 - buyRate) * (1.0 - sellRate))
      } else {
        expectedQty = s.inputAmount
        val netCoinCost = expectedQty * s.buyPrice
        expectedBuyFee = netCoinCost * buyRate
        expectedGrossBuyCapital = netCoinCost + expectedBuyFee
        expectedBep = (s.buyPrice * (1.0 + buyRate)) / (1.0 - sellRate)
      }
      val expectedGrossSell = expectedQty * s.sellPrice
      val expectedSellFee = expectedGrossSell * sellRate
      val expectedNetProceeds = expectedGrossSell - expectedSellFee
      val expectedNetProfit = expectedNetProceeds - expectedGrossBuyCapital
      val expectedNetPct = (expectedNetProfit / expectedGrossBuyCapital) * 100.0

      val tol = 1e-6 * maxOf(1.0, abs(expectedNetProfit))
      assertEquals("Scenario ${idx + 1} buyFee", expectedBuyFee, res.buyFeeAndTaxAmount, 1e-6)
      assertEquals("Scenario ${idx + 1} sellFee", expectedSellFee, res.sellFeeAndTaxAmount, 1e-6)
      assertEquals("Scenario ${idx + 1} coinQty", expectedQty, res.coinQuantity, 1e-6)
      assertEquals("Scenario ${idx + 1} netProfit", expectedNetProfit, res.netProfitValue, tol)
      assertEquals("Scenario ${idx + 1} netProfitPct", expectedNetPct, res.netProfitPct, 1e-6)
      assertEquals("Scenario ${idx + 1} bep", expectedBep, res.breakEvenSellPrice, 1e-6)
    }

    // Exact benchmark numerical checks from specification:
    val idrTakerProfit = TradeFeeCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      feeProfile = defaultSettings.feeProfileFor(Exchange.INDODAX, "BTC/IDR"),
      buyOrderType = CalculatorOrderType.TAKER,
      sellOrderType = CalculatorOrderType.TAKER,
      buyPrice = 100.0,
      sellPrice = 140.0,
      amountMode = CalculatorAmountMode.CAPITAL,
      inputAmount = 100_000_000.0,
    )!!
    assertEquals(39_116_164.52, idrTakerProfit.netProfitValue, 0.02)

    val idrMakerProfit = TradeFeeCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      feeProfile = defaultSettings.feeProfileFor(Exchange.INDODAX, "BTC/IDR"),
      buyOrderType = CalculatorOrderType.MAKER,
      sellOrderType = CalculatorOrderType.MAKER,
      buyPrice = 100.0,
      sellPrice = 140.0,
      amountMode = CalculatorAmountMode.CAPITAL,
      inputAmount = 100_000_000.0,
    )!!
    assertEquals(39_395_419.44, idrMakerProfit.netProfitValue, 0.02)

    val usdtTakerProfit = TradeFeeCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/USDT",
      feeProfile = defaultSettings.feeProfileFor(Exchange.INDODAX, "BTC/USDT"),
      buyOrderType = CalculatorOrderType.TAKER,
      sellOrderType = CalculatorOrderType.TAKER,
      buyPrice = 100.0,
      sellPrice = 140.0,
      amountMode = CalculatorAmountMode.CAPITAL,
      inputAmount = 10_000.0,
    )!!
    assertEquals(3_918.30, usdtTakerProfit.netProfitValue, 0.01)

    val usdtMakerProfit = TradeFeeCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/USDT",
      feeProfile = defaultSettings.feeProfileFor(Exchange.INDODAX, "BTC/USDT"),
      buyOrderType = CalculatorOrderType.MAKER,
      sellOrderType = CalculatorOrderType.MAKER,
      buyPrice = 100.0,
      sellPrice = 140.0,
      amountMode = CalculatorAmountMode.CAPITAL,
      inputAmount = 10_000.0,
    )!!
    assertEquals(3_926.68, usdtMakerProfit.netProfitValue, 0.01)

    val idrTakerLoss = TradeFeeCalculator.calculate(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      feeProfile = defaultSettings.feeProfileFor(Exchange.INDODAX, "BTC/IDR"),
      buyOrderType = CalculatorOrderType.TAKER,
      sellOrderType = CalculatorOrderType.TAKER,
      buyPrice = 100.0,
      sellPrice = 80.0,
      amountMode = CalculatorAmountMode.CAPITAL,
      inputAmount = 100_000_000.0,
    )!!
    assertEquals(-20_505_048.85, idrTakerLoss.netProfitValue, 0.02)
    val expectedLossSellTaxPph22 = idrTakerLoss.grossSellValue * (ExchangeFeeRegistry.INDODAX_IDR_PPH_SELL_PCT / 100.0)
    assertEquals(167_645.35, expectedLossSellTaxPph22, 0.02)
  }

  @Test
  fun `suite 3 - PaperEngineFeeBookingTest books exact Indodax IDR and USDT fees without 0_42 clamp`() {
    val costGuard = MultiExchangeCostGuard()
    val idrProfile = defaultSettings.feeProfileFor(Exchange.INDODAX, "BTC/IDR")
    val idrSchedule = costGuard.resolveCostSchedule(Exchange.INDODAX, feeProfile = idrProfile)
    // Verify old 0.42% clamp is completely gone
    assertEquals(0.002111, idrSchedule.buyCostRate.toDouble(), 1e-9)
    assertEquals(0.004211, idrSchedule.sellCostRate.toDouble(), 1e-9)

    val usdtProfile = defaultSettings.feeProfileFor(Exchange.INDODAX, "BTC/USDT")
    val usdtSchedule = costGuard.resolveCostSchedule(Exchange.INDODAX, feeProfile = usdtProfile)
    assertEquals(0.002922, usdtSchedule.buyCostRate.toDouble(), 1e-9)
    assertEquals(0.002922, usdtSchedule.sellCostRate.toDouble(), 1e-9)

    // Full PaperTradingBotEngine round-trip on Indodax IDR:
    val bot = PaperTradingBotEngine()
    val initialWalletIdr = 50_000_000.0
    val orderCapital = 10_000_000.0
    val entryPrice = 100_000_000.0
    val exitPrice = 103_000_000.0

    val initialState = BotState(
      isRunning = true,
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      wallets = VirtualWallets(
        usdtAvailable = 1_000.0,
        idrAvailable = initialWalletIdr,
        usdtInitialCapital = 1_000.0,
        idrInitialCapital = initialWalletIdr,
      ),
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
        strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
        orderCapital = orderCapital,
        holdUntilProfitEnabled = true,
        noLossSellEnabled = true,
      ),
    )

    val afterBuy = bot.openVirtualLongPosition(
      currentState = initialState,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = entryPrice,
      capital = orderCapital,
      signalScore = 82,
      entryTfLabel = "15m",
      settings = defaultSettings,
    )
    assertEquals(initialWalletIdr - orderCapital, afterBuy.wallets.idrAvailable, 1e-4)
    val openPos = afterBuy.openPositions.single()

    val expectedBuyFee = orderCapital * (idrProfile.buyFeePct / 100.0)
    val expectedBuyTax = orderCapital * (idrProfile.buyTaxPct / 100.0)
    val expectedEntryFeeTax = expectedBuyFee + expectedBuyTax
    val expectedQty = (orderCapital - expectedEntryFeeTax) / entryPrice

    assertEquals(expectedEntryFeeTax, openPos.entryFeeAndTaxPaid, 1e-4)
    assertEquals(expectedQty, openPos.acquiredCoinQty, 1e-10)
    assertEquals(expectedEntryFeeTax, afterBuy.stats.totalFeesTaxesIdr, 1e-4)

    // Verify NO_LOSS_SELL blocks underwater premature sell
    val dipState = bot.updatePositionsWithLivePrices(
      botState = afterBuy,
      livePricesByKey = mapOf("indodax|BTC/IDR" to 99_500_000.0),
      settings = defaultSettings,
    )
    val blockedSellState = bot.closePositionManually(dipState, openPos.id, defaultSettings)
    assertEquals(1, blockedSellState.openPositions.size)
    assertEquals(CostGuardExitPermission.SELL_BLOCKED_BELOW_NET_FLOOR.name, blockedSellState.openPositions.first().lastSellGateStatus)

    // Rise to 103M (+3.0%) above Min Exit -> manual close succeeds with exact fee/tax accounting
    val profitState = bot.updatePositionsWithLivePrices(
      botState = blockedSellState,
      livePricesByKey = mapOf("indodax|BTC/IDR" to exitPrice),
      settings = defaultSettings,
    )
    val closedState = bot.closePositionManually(profitState, openPos.id, defaultSettings)
    assertEquals(0, closedState.openPositions.size)
    val trade = closedState.closedTrades.single()

    val expectedGrossProceeds = expectedQty * exitPrice
    val expectedSellFee = expectedGrossProceeds * (idrProfile.sellFeePct / 100.0)
    val expectedSellTax = expectedGrossProceeds * (idrProfile.sellTaxPct / 100.0)
    val expectedExitFeeTax = expectedSellFee + expectedSellTax
    val expectedNetProceeds = expectedGrossProceeds - expectedExitFeeTax
    val expectedNetPnl = expectedNetProceeds - orderCapital

    assertEquals(expectedGrossProceeds, trade.grossProceeds, 1e-2)
    assertEquals(expectedEntryFeeTax, trade.entryFeeTax, 1e-4)
    assertEquals(expectedExitFeeTax, trade.exitFeeTax, 1e-2)
    assertEquals(expectedNetPnl, trade.netPnlValue, 1e-2)
    assertEquals(initialWalletIdr + expectedNetPnl, closedState.wallets.idrAvailable, 1e-2)
    assertEquals(expectedEntryFeeTax + expectedExitFeeTax, closedState.stats.totalFeesTaxesIdr, 1e-2)
    assertEquals(expectedNetPnl, closedState.stats.realizedNetPnlIdr, 1e-2)
  }

  @Test
  fun `suite 4 - CapitalAmmoGuard handles exact budget, over-selection, 10 pct buffer, 7 slot cap, min notional, and NaN inputs`() {
    // 1. Exact fit: 1,000,000 IDR balance -> 900,000 deployable -> 3 slots @ 300,000
    val exact = CapitalAmmoGuard.assess(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      availableBalance = 1_000_000.0,
      capitalPerSlot = 300_000.0,
      selectedCount = 3,
      maxSlotsConfigured = 7,
    )
    assertEquals(900_000.0, exact.deployableBudget, 1e-6)
    assertEquals(100_000.0, exact.reservedBuffer, 1e-6)
    assertEquals(3, exact.maxSafeSlots)
    assertEquals(0, exact.shortfallSlots)
    assertTrue(exact.isSafeToStart)
    assertFalse(exact.isOverSelected)

    // 2. Over-selected shortfall: 5 selected vs 3 affordable -> shortfall 2, suggested 180,000
    val over = CapitalAmmoGuard.assess(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      availableBalance = 1_000_000.0,
      capitalPerSlot = 300_000.0,
      selectedCount = 5,
      maxSlotsConfigured = 7,
    )
    assertEquals(3, over.maxSafeSlots)
    assertEquals(2, over.shortfallSlots)
    assertEquals(180_000.0, over.suggestedCapitalPerSlot, 1e-6)
    assertTrue(over.isOverSelected)
    assertFalse(over.isSafeToStart)

    // 3. 10% buffer protection: 1,000,000 modal against 1,000,000 saldo fails because 900,000 < 1,000,000
    val bufferBlocked = CapitalAmmoGuard.assess(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      availableBalance = 1_000_000.0,
      capitalPerSlot = 1_000_000.0,
      selectedCount = 1,
      maxSlotsConfigured = 3,
    )
    assertEquals(0, bufferBlocked.maxSafeSlots)
    assertTrue(bufferBlocked.isOverSelected)
    assertFalse(bufferBlocked.isSafeToStart)

    // 4. Hard cap 7 concurrent slots even with large wallet balance
    val capped = CapitalAmmoGuard.assess(
      exchange = Exchange.BINANCE,
      quoteCurrency = "USDT",
      availableBalance = 100_000.0,
      capitalPerSlot = 100.0,
      selectedCount = 7,
      maxSlotsConfigured = 7,
    )
    assertEquals(7, capped.maxSafeSlots)
    assertTrue(capped.isSafeToStart)

    // 5. NaN / Infinity / negative guards
    val nanCase = CapitalAmmoGuard.assess(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      availableBalance = Double.NaN,
      capitalPerSlot = Double.POSITIVE_INFINITY,
      selectedCount = -2,
      maxSlotsConfigured = 99,
    )
    assertTrue(nanCase.deployableBudget.isFinite())
    assertTrue(nanCase.suggestedCapitalPerSlot.isFinite())
    assertEquals(0, nanCase.maxSafeSlots)
    assertEquals(7, nanCase.maxSlotsConfigured)
    assertFalse(nanCase.isSafeToStart)

    // 6. Minimum notional checks: IDR < 25,000 & USDT < 10
    val idrBelowMin = CapitalAmmoGuard.assess(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      availableBalance = 1_000_000.0,
      capitalPerSlot = 20_000.0,
      selectedCount = 1,
      maxSlotsConfigured = 3,
    )
    assertFalse(idrBelowMin.isPerSlotAboveMinimum)
    assertFalse(idrBelowMin.isSafeToStart)

    val usdtBelowMin = CapitalAmmoGuard.assess(
      exchange = Exchange.HTX,
      quoteCurrency = "USDT",
      availableBalance = 500.0,
      capitalPerSlot = 8.0,
      selectedCount = 1,
      maxSlotsConfigured = 3,
    )
    assertFalse(usdtBelowMin.isPerSlotAboveMinimum)
    assertFalse(usdtBelowMin.isSafeToStart)

    // 7. Zero selection & over configured max slots
    val zeroSel = CapitalAmmoGuard.assess(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      availableBalance = 10_000_000.0,
      capitalPerSlot = 500_000.0,
      selectedCount = 0,
      maxSlotsConfigured = 3,
    )
    assertTrue(zeroSel.isZeroSelection)
    assertFalse(zeroSel.isSafeToStart)

    val overConfigured = CapitalAmmoGuard.assess(
      exchange = Exchange.BINANCE,
      quoteCurrency = "USDT",
      availableBalance = 10_000.0,
      capitalPerSlot = 100.0,
      selectedCount = 4,
      maxSlotsConfigured = 3,
    )
    assertTrue(overConfigured.isOverConfiguredSlots)
    assertFalse(overConfigured.isSafeToStart)
  }
}
