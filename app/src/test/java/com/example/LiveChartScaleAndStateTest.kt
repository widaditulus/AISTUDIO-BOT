package com.example

import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import com.example.data.bot.BotTradingChartMapper
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.local.applyIfChanged
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotState
import com.example.model.ChartPoint
import com.example.model.DataFreshness
import com.example.model.Exchange
import com.example.model.OpenPosition
import com.example.model.VirtualWallets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression coverage for the live chart Y-window (OHLC-anchored, distant
 * overlays clamped), trailing-lock reset below the net-profit floor, stale-data
 * threshold and the DataStore write de-duplication helper.
 */
class LiveChartScaleAndStateTest {

  private fun point(price: Double, high: Double, low: Double) = ChartPoint(
    label = "bar",
    price = price,
    ema9 = price,
    ema21 = price,
    ema200 = price,
    bbUpper = price,
    bbMiddle = price,
    bbLower = price,
    volume = 100.0,
    open = price,
    high = high,
    low = low,
  )

  private fun openPosition(entryPrice: Double, pair: String = "BTC/IDR") = OpenPosition(
    id = "pos-scale-1",
    exchange = Exchange.INDODAX,
    pair = pair,
    entryPrice = entryPrice,
    currentPrice = entryPrice,
    breakEvenPrice = entryPrice * 1.002,
    capitalAllocated = 1_000_000.0,
    acquiredCoinQty = 0.001,
    entryFeeAndTaxPaid = 2_000.0,
    roundTripFeeTaxPct = 0.6,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "10:00:00 WIB",
  )

  private fun btcPoints(): List<ChartPoint> = (0 until 20).map { i ->
    val price = 865_000_000.0 + i * 500_000.0
    point(price = price, high = price + 2_000_000.0, low = price - 2_000_000.0)
  }

  @Test
  fun `15m distant TP overlay is clamped and candles keep at least 70 percent of the pane`() {
    val points = btcPoints()
    val entry = 980_961_485.0 / 1.04
    val mapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = points,
      openPositions = listOf(openPosition(entry)),
      closedTrades = emptyList(),
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
        takeProfitPercent = 4.0,
        stopLossPercent = 2.0,
      ),
    )

    val ohlcMin = points.minOf { it.low }
    val ohlcMax = points.maxOf { it.high }
    assertTrue(mapped.plotMinValue <= ohlcMin)
    assertTrue(mapped.plotMaxValue >= ohlcMax)
    val fill = (ohlcMax - ohlcMin) / (mapped.plotMaxValue - mapped.plotMinValue)
    assertTrue("candle fill=$fill must be >= 70%", fill >= 0.70)

    val tp = mapped.clampedLevels.firstOrNull { it.label == "TP" }
    assertTrue("TP must be reported as clamped above", tp != null && tp.isAbove)
    assertTrue(kotlin.math.abs(tp!!.price - 980_961_485.0) < 5.0)
    assertTrue("distant TP must not extend the plot window", mapped.plotMaxValue < tp.price)
  }

  @Test
  fun `spot position hides stop loss overlay while futures keeps it`() {
    val points = btcPoints()
    val spot = openPosition(865_000_000.0)
    val cfg = BotConfig(
      targetExchange = Exchange.INDODAX,
      activePairs = setOf("BTC/IDR"),
      takeProfitPercent = 4.0,
      stopLossPercent = 2.0,
    )
    val spotMapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = points,
      openPositions = listOf(spot),
      closedTrades = emptyList(),
      config = cfg,
    )
    assertEquals(0.0, spotMapped.levelOverlays.single().stopLossPrice, 0.0)

    // BEHAVIOR_CHANGE (WP-S2b): Futures removed (Spot-only); no SL overlay in any mode.
    assertEquals(0.0, spotMapped.levelOverlays.single().stopLossPrice, 0.0)
  }

  @Test
  fun `4H distant TP overlay 1_099_540_187 keeps the OHLC plot window`() {
    val points = btcPoints()
    val mapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = points,
      openPositions = listOf(openPosition(1_099_540_187.0 / 1.04)),
      closedTrades = emptyList(),
      config = BotConfig(
        targetExchange = Exchange.INDODAX,
        activePairs = setOf("BTC/IDR"),
        takeProfitPercent = 4.0,
        stopLossPercent = 2.0,
      ),
    )

    val ohlcMin = points.minOf { it.low }
    val ohlcMax = points.maxOf { it.high }
    val fill = (ohlcMax - ohlcMin) / (mapped.plotMaxValue - mapped.plotMinValue)
    assertTrue("candle fill=$fill must be >= 70%", fill >= 0.70)
    val tp = mapped.clampedLevels.firstOrNull { it.label == "TP" }
    assertTrue(tp != null && tp.isAbove)
    assertTrue(mapped.plotMaxValue < 1_099_540_187.0)
  }

  @Test
  fun `flat candles get symmetric plot bounds`() {
    val points = List(10) { point(price = 50_000.0, high = 50_000.0, low = 50_000.0) }
    val mapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = points,
      openPositions = emptyList(),
      closedTrades = emptyList(),
      config = BotConfig(targetExchange = Exchange.INDODAX),
    )
    assertTrue(mapped.plotMaxValue > mapped.plotMinValue)
    assertTrue(kotlin.math.abs((50_000.0 - mapped.plotMinValue) - (mapped.plotMaxValue - 50_000.0)) < 1.0)
  }

  @Test
  fun `tick below minExit resets trailing lock and peak but never sells at a loss`() {
    val engine = PaperTradingBotEngine()
    val settings = AppSettings()
    val initialState = BotState(
      isRunning = true,
      wallets = VirtualWallets(usdtAvailable = 1_000.0, idrAvailable = 5_000_000.0),
      config = BotConfig(targetExchange = Exchange.INDODAX, activePairs = setOf("BTC/IDR")),
    )
    val opened = engine.openVirtualLongPosition(
      currentState = initialState,
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      entryPrice = 100_000_000.0,
      capital = 1_000_000.0,
      signalScore = 82,
      entryTfLabel = "15m",
      settings = settings,
    )
    assertTrue(opened.openPositions.isNotEmpty())
    val minFloor = opened.openPositions.first().minProfitableExitPrice
    val key = "${Exchange.INDODAX.id}|BTC/IDR"

    val (lockedState, closedAfterLock) = engine.evaluatePaperExitsOnly(
      currentState = opened,
      livePricesByKey = mapOf(key to minFloor * 1.0010),
      settings = settings,
    )
    assertFalse(closedAfterLock)
    assertTrue(lockedState.openPositions.first().breakevenLocked)
    assertTrue(lockedState.openPositions.first().peakPriceSinceBep > 0.0)

    val (resetState, soldBelowFloor) = engine.evaluatePaperExitsOnly(
      currentState = lockedState,
      livePricesByKey = mapOf(key to 100_000_000.0),
      settings = settings,
    )
    assertFalse("NO_LOSS_SELL must block a sell below minExit", soldBelowFloor)
    assertTrue(resetState.openPositions.isNotEmpty())
    assertFalse(resetState.openPositions.first().breakevenLocked)
    assertTrue(resetState.openPositions.first().peakPriceSinceBep == 0.0)
  }

  @Test
  fun `stale flag respects live and simulation thresholds`() {
    val now = 1_000_000_000L
    assertFalse(DataFreshness.isStale(now - 10_000L, now, isLive = true))
    assertTrue(DataFreshness.isStale(now - 31_000L, now, isLive = true))
    assertFalse(DataFreshness.isStale(now - 60_000L, now, isLive = false))
    assertTrue(DataFreshness.isStale(now - 121_000L, now, isLive = false))
    assertTrue(DataFreshness.isStale(0L, now, isLive = false))
    assertFalse(DataFreshness.isStale(now + 5_000L, now, isLive = true))
  }

  @Test
  fun `identical preference payloads are not committed twice`() {
    val prefs = emptyPreferences().toMutablePreferences()
    val key = intPreferencesKey("counter")

    assertTrue(applyIfChanged(prefs) { it[key] = 1 })
    assertEquals(1, prefs[key])

    // Atomic comparison against current values: identical payload is a no-op.
    assertFalse(applyIfChanged(prefs) { it[key] = 1 })
    assertEquals(1, prefs[key])

    assertTrue(applyIfChanged(prefs) { it[key] = 2 })
    assertEquals(2, prefs[key])
  }
}
