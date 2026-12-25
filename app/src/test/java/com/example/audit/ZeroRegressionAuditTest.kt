package com.example.audit

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.VpsBotConfigDto
import com.example.data.network.VpsOpenPositionDto
import com.example.data.quant.PendingFvgLimitOrder
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.LogStatus
import com.example.model.ScalpingStrategy
import com.example.model.VirtualWallets
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.RoundingMode

class ZeroRegressionAuditTest {

  private val settings = AppSettings()
  private val engine = PaperTradingBotEngine()

  @Test
  fun `computeMinProfitableExitPrice uses 0_01 tick for Indodax USDT and 1 for Indodax IDR`() {
    val idrExit = engine.computeMinProfitableExitPrice(
      exchange = Exchange.INDODAX,
      avgEntryPrice = 1_500_000_000.0,
      breakEvenPrice = 1_500_000_000.0,
      roundTripPct = 0.6322,
      pair = "BTC/IDR",
      feeProfile = settings.feeProfileFor(Exchange.INDODAX, "BTC/IDR"),
    )
    assertEquals(0.0, idrExit % 1.0, 1e-9)

    val usdtExit = engine.computeMinProfitableExitPrice(
      exchange = Exchange.INDODAX,
      avgEntryPrice = 100_000.12,
      breakEvenPrice = 100_000.12,
      roundTripPct = 0.5844,
      pair = "BTC/USDT",
      feeProfile = settings.feeProfileFor(Exchange.INDODAX, "BTC/USDT"),
    )
    val scaled = BigDecimal.valueOf(usdtExit).scale()
    assertTrue("Expected Indodax USDT exit tick scale <= 2 but was $scaled ($usdtExit)", scaled <= 2)
    assertTrue(usdtExit > 100_000.12)
  }

  @Test
  fun `smart recovery safety order updates lastEntryPrice and resets peak below floor`() {
    val baseState = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(usdtAvailable = 2_000.0, idrAvailable = 20_000_000.0, usdtInitialCapital = 2_000.0, idrInitialCapital = 20_000_000.0),
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        activePairs = setOf("BTC/USDT"),
        orderCapital = 500.0,
        holdUntilProfitEnabled = true,
        noLossSellEnabled = true,
        trailingStopEnabled = true,
      ),
    )

    val withSpot = engine.openVirtualLongPosition(
      currentState = baseState,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 100_000.0,
      capital = 100.0,
      signalScore = 80,
      entryTfLabel = "5m",
      settings = settings,
    )
    val spotPos = withSpot.openPositions.first().copy(
      breakevenLocked = true,
      peakPriceSinceBep = 102_500.0,
      dynamicStopLossPrice = 101_000.0,
    )
    val preDcaState = withSpot.copy(openPositions = listOf(spotPos))

    val afterDca = engine.executeSmartRecoverySafetyOrder(
      currentState = preDcaState,
      positionId = spotPos.id,
      fillPrice = 95_000.0,
      safetyOrderCapital = 125.0,
      allocationPct = 25,
      settings = settings,
    )
    val dcaPos = afterDca.openPositions.first()
    assertEquals(2, dcaPos.activeTranches)
    assertEquals(95_000.0, dcaPos.lastEntryPrice, 1e-8)
    assertFalse("breakevenLocked must reset when fillPrice < newMinExit", dcaPos.breakevenLocked)
    assertEquals(0.0, dcaPos.peakPriceSinceBep, 1e-8)
    assertEquals(0.0, dcaPos.dynamicStopLossPrice, 1e-8)
    assertTrue(dcaPos.recoveryModeActive)

  }

  @Test
  fun `spot long deducts entry fee once and acquires net coin qty`() {
    val baseState = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(usdtAvailable = 1_000.0, idrAvailable = 0.0, usdtInitialCapital = 1_000.0, idrInitialCapital = 0.0),
      config = BotConfig(targetExchange = Exchange.BINANCE),
    )
    val opened = engine.openVirtualLongPosition(
      currentState = baseState,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      entryPrice = 100_000.0,
      capital = 200.0,
      signalScore = 85,
      entryTfLabel = "5m",
      settings = settings,
    )
    val pos = opened.openPositions.first()
    val fee = settings.feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    val expectedQty = (200.0 * (1.0 - (fee.buyFeePct + fee.buyTaxPct) / 100.0)) / 100_000.0
    assertEquals(expectedQty, pos.acquiredCoinQty, 1e-7)
  }

  @Test
  fun `resetAllSimulation clears pendingFvgOrders and uses non-symbol reset log`() {
    val pending = PendingFvgLimitOrder(
      id = "fvg-1",
      exchangeId = Exchange.INDODAX.id,
      pair = "BTC/IDR",
      strategyId = ScalpingStrategy.MOMENTUM_IMPULSE.id,
      limitEntryPrice = 1_400_000_000.0,
      fvgHighEdge = 1_410_000_000.0,
      fvgLowEdge = 1_390_000_000.0,
      createdClosedCandleTs = 1_760_000_000L,
      maxTtlCandles = 6,
      remainingCandles = 4,
      mssHeadline = "BULLISH MSS",
      potentialScore = 82,
    )
    val state = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = VirtualWallets(usdtAvailable = 500.0, idrAvailable = 5_000_000.0),
      pendingFvgOrders = listOf(pending),
    )
    val reset = engine.updateVirtualWalletBalances(state, 1_000.0, 10_000_000.0, resetAllSimulation = true)
    assertFalse(reset.isRunning)
    assertTrue(reset.pendingFvgOrders.isEmpty())
    assertEquals("RESET DANA SIMULASI", reset.executionLogs.first().action)
  }

  @Test
  fun `vps DTOs serialize and parse indodax_fee_mode and extended position fields`() {
    val moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build()
    val cfgAdapter = moshi.adapter(VpsBotConfigDto::class.java)
    val posAdapter = moshi.adapter(VpsOpenPositionDto::class.java)

    val cfgJson = """{"target_exchange":"indodax","indodax_fee_mode":"INDODAX_USDT","capital_allocation_pct":85,"max_open_positions":7}"""
    val cfg = cfgAdapter.fromJson(cfgJson)!!
    assertEquals("INDODAX_USDT", cfg.indodaxFeeMode)
    assertEquals(85, cfg.capitalAllocationPct)
    assertEquals(7, cfg.maxOpenPositions)

    val posJson = """{"id":"p1","best_bid_price":101.2,"best_ask_price":101.4,"custom_stop_loss_price":98.5,"is_futures_position":true,"leverage":3,"isolated_liquidation_price":70.0,"margin_ratio_pct":4.2}"""
    val pos = posAdapter.fromJson(posJson)!!
    assertEquals(101.2, pos.bestBidPrice!!, 1e-6)
    assertEquals(101.4, pos.bestAskPrice!!, 1e-6)
    assertEquals(98.5, pos.customStopLossPrice!!, 1e-6)
  }

  @Test
  fun `recordLiveSellExecution completes cleanly and updates liveStats without polluting paper stats`() {
    val base = BotState(executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY, isRunning = true)
    val bought = engine.recordLiveBuyExecution(
      currentState = base,
      result = LiveOrderExecutionResult(
        orderId = "ord-1",
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        side = "BUY",
        executedPrice = 100_000.0,
        executedCoinQty = 0.001,
        quoteTotal = 100.0,
        estimatedFee = 0.1,
        estimatedTax = 0.0,
      ),
      strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
      reasonText = "Test buy",
      settings = settings,
    )
    val livePos = bought.openPositions.first()
    val sold = engine.recordLiveSellExecution(
      currentState = bought,
      positionId = livePos.id,
      result = LiveOrderExecutionResult(
        orderId = "ord-2",
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        side = "SELL",
        executedPrice = 102_000.0,
        executedCoinQty = 0.001,
        quoteTotal = 102.0,
        estimatedFee = 0.102,
        estimatedTax = 0.0,
      ),
      actionLabel = "LIVE TP",
      status = LogStatus.SUCCESS,
    )
    assertTrue(sold.openPositions.isEmpty())
    assertEquals(1, sold.liveStats.totalTradesClosed)
    assertEquals(0, sold.stats.totalTradesClosed)
    assertTrue(sold.liveStats.realizedNetPnlUsdt > 0.0)
  }
}
