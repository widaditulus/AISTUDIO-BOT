package com.example

import com.example.data.bot.BotTradingChartMapper
import com.example.model.BotConfig
import com.example.model.ChartPoint
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.ScalpingStrategy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** BUY/SELL markers must land on the exact candle bucket and never leak to another pair/window. */
class ChartMarkerMappingRegressionTest {

  private val baseSec = 1_765_000_000L
  private val stepSec = 900L

  private fun points(count: Int = 40): List<ChartPoint> = (0 until count).map { i ->
    val price = 1_000_000.0 + i * 1_000.0
    ChartPoint(
      label = "%02d:%02d".format((i * 15) / 60 % 24, (i * 15) % 60),
      price = price,
      ema9 = price,
      ema21 = price,
      ema200 = price,
      bbUpper = price * 1.01,
      bbMiddle = price,
      bbLower = price * 0.99,
      open = price,
      high = price * 1.002,
      low = price * 0.998,
      timestampSec = baseSec + i * stepSec,
    )
  }

  private fun closedTrade(
    pair: String = "btc/idr",
    openedBar: Int = 10,
    closedBar: Int = 12,
  ) = ClosedTradeRecord(
    id = "trade-1",
    exchange = Exchange.INDODAX,
    pair = pair,
    strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
    entryPrice = 1_010_000.0,
    exitPrice = 1_020_000.0,
    coinQty = 1.0,
    capitalAllocated = 1_010_000.0,
    grossProceeds = 1_020_000.0,
    entryFeeTax = 1_000.0,
    exitFeeTax = 1_000.0,
    totalFeeTax = 2_000.0,
    grossPnlValue = 10_000.0,
    netPnlValue = 8_000.0,
    netPnlPct = 0.79,
    exitReason = "TP",
    openedAtLabel = "10:00 WIB",
    openedAtMillis = (baseSec + openedBar * stepSec) * 1000L,
    closedAtLabel = "10:30 WIB",
    closedAtMillis = (baseSec + closedBar * stepSec) * 1000L,
  )

  @Test
  fun chartMarkers_mapsBuyAndSellToExactCandleBucket() {
    val mapped = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = points(),
      openPositions = emptyList(),
      closedTrades = listOf(closedTrade(pair = "btc/idr")),
      config = BotConfig(targetExchange = Exchange.INDODAX),
    )
    assertEquals(2, mapped.markers.size)
    assertEquals(10, mapped.markers.first { it.isBuy }.pointIndex)
    assertEquals(12, mapped.markers.first { !it.isBuy }.pointIndex)
    assertEquals(1, mapped.tradeSpans.size)
  }

  @Test
  fun chartMarkers_doesNotLeakAcrossWrongPairOrTimeframe() {
    val wrongPair = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = points(),
      openPositions = emptyList(),
      closedTrades = listOf(closedTrade(pair = "ETH/IDR")),
      config = BotConfig(targetExchange = Exchange.INDODAX),
    )
    assertTrue(wrongPair.markers.isEmpty())

    val wrongQuote = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = points(),
      openPositions = emptyList(),
      closedTrades = listOf(closedTrade(pair = "BTC/USDT")),
      config = BotConfig(targetExchange = Exchange.INDODAX),
    )
    assertTrue(wrongQuote.markers.isEmpty())

    val outsideWindow = BotTradingChartMapper.mapChartOverlays(
      exchange = Exchange.INDODAX,
      pair = "BTC/IDR",
      points = points(),
      openPositions = emptyList(),
      closedTrades = listOf(
        closedTrade(pair = "BTC/IDR", openedBar = 60, closedBar = 65),
      ),
      config = BotConfig(targetExchange = Exchange.INDODAX),
    )
    assertTrue(outsideWindow.markers.isEmpty())
  }
}
