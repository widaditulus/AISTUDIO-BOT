package com.example.data.bot

import com.example.model.BotConfig
import com.example.model.ChartPoint
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.OpenPosition
import java.util.Locale
import kotlin.math.roundToInt

data class ChartExecutionMarker(
  val id: String,
  val pointIndex: Int,
  val price: Double,
  val isBuy: Boolean,
  val isActivePosition: Boolean,
  val label: String,
  val timestampLabel: String,
  val netPnlPct: Double? = null,
  /** Collision lane per candle; badge may shift, the anchor price never does. */
  val badgeLane: Int = 0,
  /** True when only a label/ratio was available and the exact timestamp is unknown. */
  val isEstimatedPlacement: Boolean = false,
)

data class ChartTradeSpan(
  val id: String,
  val entryIndex: Int,
  val entryPrice: Double,
  val exitIndex: Int,
  val exitPrice: Double,
  val isWin: Boolean,
  val netPnlPct: Double,
)

data class BotPositionLevelOverlay(
  val positionId: String,
  val pair: String,
  val entryPrice: Double,
  val breakEvenPrice: Double,
  val takeProfitPrice: Double,
  val stopLossPrice: Double,
  val currentPrice: Double,
  val unrealizedNetPnlPct: Double,
  val tpProgressFraction: Float,
)

data class ClampedChartLevel(
  val label: String,
  val price: Double,
  val isAbove: Boolean,
)

data class MappedBotChartData(
  val markers: List<ChartExecutionMarker> = emptyList(),
  val tradeSpans: List<ChartTradeSpan> = emptyList(),
  val levelOverlays: List<BotPositionLevelOverlay> = emptyList(),
  val minChartValue: Double = 0.0,
  val maxChartValue: Double = 0.0,
  /** OHLC-anchored plot window used for drawing candles (never squeezed by distant overlays). */
  val plotMinValue: Double = minChartValue,
  val plotMaxValue: Double = maxChartValue,
  /** Overlays outside the plot tolerance; draw them clamped to the pane edge with a chip. */
  val clampedLevels: List<ClampedChartLevel> = emptyList(),
)

/**
 * Pure Kotlin mapper that aligns real bot BUY/SELL executions, closed trade spans,
 * and active SL / Entry / BEP / TP target lines onto the live OHLCV ChartPoint timeline.
 *
 * Marker placement is delegated to [TradeMarkerResolver]: UTC-millis timestamps are
 * matched against half-open candle buckets with binary search. A deterministic
 * ratio-based estimate is used only when the chart has no timestamps at all
 * (synthetic/daily-date charts), and it is flagged via `isEstimatedPlacement`.
 */
object BotTradingChartMapper {

  fun mapChartOverlays(
    exchange: Exchange,
    pair: String,
    points: List<ChartPoint>,
    openPositions: List<OpenPosition>,
    closedTrades: List<ClosedTradeRecord>,
    config: BotConfig,
    livePrice: Double? = null,
  ): MappedBotChartData {
    val pairOpen = openPositions.filter { it.exchange == exchange && pairsMatch(it.pair, pair) }
    val pairClosed = closedTrades
      .filter { it.exchange == exchange && pairsMatch(it.pair, pair) }
      .take(12)

    val tpFactor = 1.0 + (config.takeProfitPercent.coerceAtLeast(0.1) / 100.0)
    val slFactor = (1.0 - (config.stopLossPercent.coerceAtLeast(0.1) / 100.0)).coerceAtLeast(0.01)

    val levelOverlays = pairOpen.map { pos ->
      val effPrice = livePrice?.takeIf { it.isFinite() && it > 0.0 }
        ?: pos.currentPrice.takeIf { it.isFinite() && it > 0.0 }
        ?: pos.entryPrice
      val tpPrice = pos.entryPrice * tpFactor
      val configuredSl = pos.entryPrice * slFactor
      val slPrice = if (pos.breakevenLocked && pos.dynamicStopLossPrice.isFinite() && pos.dynamicStopLossPrice > 0.0) {
        maxOf(configuredSl, pos.dynamicStopLossPrice)
      } else {
        configuredSl
      }
      val totalBand = (tpPrice - slPrice).takeIf { it > 0.0 } ?: 1.0
      val progress = ((effPrice - slPrice) / totalBand).toFloat().coerceIn(0f, 1f)
      BotPositionLevelOverlay(
        positionId = pos.id,
        pair = pos.pair,
        entryPrice = pos.entryPrice,
        breakEvenPrice = pos.breakEvenPrice,
        takeProfitPrice = tpPrice,
        // Spot has no automatic stop-loss: NO_LOSS_SELL holds instead, so no SL overlay.
        stopLossPrice = 0.0,
        currentPrice = effPrice,
        unrealizedNetPnlPct = pos.unrealizedNetPnlPercent,
        tpProgressFraction = progress,
      )
    }

    if (points.size < 2) {
      return MappedBotChartData(levelOverlays = levelOverlays)
    }

    val lastIndex = points.lastIndex
    // Some producers already store millis in timestampSec: normalize exactly once.
    val openTimesMs = points.map { normalizeToUtcMillis(it.timestampSec) }
    val inferredDuration = inferCandleDurationMs(openTimesMs)
    val buckets = if (inferredDuration != null) buildCandleBuckets(openTimesMs, inferredDuration) else emptyList()
    val bucketLabels = points.map { it.label }

    // SELL / exit markers first: they carry the authoritative closedAtMillis timestamp.
    val visibleClosed = pairClosed.filter { trade ->
      val oldestBarMillis = openTimesMs.firstOrNull { it > 0L }
      val closedMs = normalizeToUtcMillis(trade.closedAtMillis)
      if (oldestBarMillis == null || closedMs <= 0L) true
      else closedMs >= (oldestBarMillis - (inferredDuration ?: 0L))
    }
    val orderedClosed = visibleClosed.sortedByDescending { it.closedAtMillis }
    val sellSeeds = orderedClosed.mapIndexed { revIdx, trade ->
      MarkerSeed(
        id = "closed-sell-${trade.id}",
        side = TradeMarkerSide.SELL,
        price = trade.exitPrice,
        timestampMs = trade.closedAtMillis.takeIf { it > 0L },
        timeLabel = trade.closedAtLabel,
        referenceIndexHint = lastIndex,
        fallbackRatio = ((revIdx + 1).toDouble() / (orderedClosed.size + 1).toDouble()),
        isBuy = false,
        isActivePosition = false,
        label = "SELL " + String.format(Locale.US, "%+.2f%%", trade.netPnlPct),
        timestampLabel = trade.closedAtLabel,
        netPnlPct = trade.netPnlPct,
      )
    }
    val sellResolved = assignBadgeLanes(
      resolveTradeMarkers(sellSeeds.map { it.toRequest() }, buckets, bucketLabels),
    )
    val sellIndexById = sellResolved.associate { resolved ->
      resolved.id to (resolved.placement as? MarkerPlacement.InRange)?.bucketIndex
    }

    val buySeeds = mutableListOf<MarkerSeed>()
    pairOpen.forEach { pos ->
      buySeeds += MarkerSeed(
        id = "open-buy-${pos.id}",
        side = TradeMarkerSide.BUY,
        price = pos.entryPrice,
        timestampMs = pos.openedAtMillis.takeIf { it > 0L },
        timeLabel = pos.openedAtLabel,
        // No authoritative timestamp for an open entry: do not anchor it to the last bar.
        referenceIndexHint = null,
        fallbackRatio = 0.75,
        isBuy = true,
        isActivePosition = true,
        label = "BUY AKTIF",
        timestampLabel = pos.openedAtLabel,
        netPnlPct = pos.unrealizedNetPnlPercent,
      )
    }
    orderedClosed.forEachIndexed { revIdx, trade ->
      val sellIdx = sellIndexById["closed-sell-${trade.id}"]
      buySeeds += MarkerSeed(
        id = "closed-buy-${trade.id}",
        side = TradeMarkerSide.BUY,
        price = trade.entryPrice,
        timestampMs = trade.openedAtMillis.takeIf { it > 0L },
        timeLabel = trade.openedAtLabel,
        referenceIndexHint = sellIdx ?: lastIndex,
        fallbackRatio = (revIdx.toDouble() / (orderedClosed.size + 1).toDouble()),
        isBuy = true,
        isActivePosition = false,
        label = "BUY",
        timestampLabel = trade.openedAtLabel,
        netPnlPct = null,
      )
    }
    val buyResolved = resolveTradeMarkers(buySeeds.map { it.toRequest() }, buckets, bucketLabels)

    val seedById = (sellSeeds + buySeeds).associateBy { it.id }
    val allResolved = assignBadgeLanes(sellResolved + buyResolved)

    val markers = mutableListOf<ChartExecutionMarker>()
    allResolved.forEach { resolved ->
      val seed = seedById[resolved.id] ?: return@forEach
      val inRange = resolved.placement as? MarkerPlacement.InRange
        ?: if (buckets.isEmpty()) {
          // No timestamps in this chart at all: deterministic positional estimate.
          MarkerPlacement.InRange(
            bucketIndex = (seed.fallbackRatio * lastIndex).roundToInt().coerceIn(0, lastIndex),
            bucketOpenMs = 0L,
            bucketCloseMs = 0L,
            isEstimated = true,
          )
        } else {
          null
        }
        ?: return@forEach

      markers += ChartExecutionMarker(
        id = resolved.id,
        pointIndex = inRange.bucketIndex,
        price = seed.price,
        isBuy = seed.isBuy,
        isActivePosition = seed.isActivePosition,
        label = seed.label,
        timestampLabel = seed.timestampLabel,
        netPnlPct = seed.netPnlPct,
        badgeLane = resolved.badgeLane,
        isEstimatedPlacement = inRange.isEstimated,
      )
    }

    val spans = orderedClosed.mapNotNull { trade ->
      val buy = markers.firstOrNull { it.id == "closed-buy-${trade.id}" } ?: return@mapNotNull null
      val sell = markers.firstOrNull { it.id == "closed-sell-${trade.id}" } ?: return@mapNotNull null
      ChartTradeSpan(
        id = "span-${trade.id}",
        entryIndex = minOf(buy.pointIndex, sell.pointIndex),
        entryPrice = trade.entryPrice,
        exitIndex = maxOf(buy.pointIndex, sell.pointIndex),
        exitPrice = trade.exitPrice,
        isWin = trade.netPnlValue >= 0.0,
        netPnlPct = trade.netPnlPct,
      )
    }

    // Legacy summary scale (kept for existing callers/tests): finite-positive values only;
    // warmup zeros and NaN indicator values can never flatten the chart.
    val scaleCandidates = buildList {
      points.forEach { pt ->
        addAll(listOf(pt.low, pt.high, pt.price, pt.ema9, pt.ema21, pt.ema200, pt.bbUpper, pt.bbLower))
      }
      levelOverlays.forEach { lvl ->
        addAll(
          listOf(
            lvl.stopLossPrice,
            lvl.entryPrice,
            lvl.takeProfitPrice,
            lvl.breakEvenPrice,
            lvl.currentPrice,
          ),
        )
      }
      markers.forEach { m -> add(m.price) }
    }.filter { it.isFinite() && it > 0.0 }

    val minVal = scaleCandidates.minOrNull() ?: 0.0
    val maxVal = scaleCandidates.maxOrNull()?.takeIf { it > minVal } ?: (minVal + 1.0)

    // Plot window: strictly the OHLC of the active viewport, padded 11% top/bottom.
    // Overlays may expand it only within 8% of the OHLC span; farther levels are
    // reported as clamped so the chart can pin them to the pane edge instead of
    // squeezing the candles into a thin strip.
    val ohlcValues = points.flatMap { pt ->
      listOf(pt.low, pt.high, pt.open, pt.close)
    }.filter { it.isFinite() && it > 0.0 }
    val ohlcMin = ohlcValues.minOrNull() ?: 0.0
    val ohlcMax = ohlcValues.maxOrNull() ?: (ohlcMin + 1.0)
    val ohlcSpan = (ohlcMax - ohlcMin).takeIf { it > 0.0 && it.isFinite() }
    val pad = if (ohlcSpan != null) ohlcSpan * 0.11 else (ohlcMax * 0.005).coerceAtLeast(1e-9)
    var plotMin = (ohlcMin - pad).coerceAtLeast(0.0)
    var plotMax = ohlcMax + pad
    val overlayTolerance = (ohlcSpan ?: (ohlcMax * 0.01)).coerceAtLeast(1e-9) * 0.08
    val allowedMin = (ohlcMin - overlayTolerance).coerceAtLeast(0.0)
    val allowedMax = ohlcMax + overlayTolerance
    val clamped = mutableListOf<ClampedChartLevel>()

    fun considerLevel(label: String, price: Double) {
      if (!price.isFinite() || price <= 0.0) return
      when {
        price < allowedMin -> clamped += ClampedChartLevel(label, price, isAbove = false)
        price > allowedMax -> clamped += ClampedChartLevel(label, price, isAbove = true)
        price < plotMin -> plotMin = price
        price > plotMax -> plotMax = price
      }
    }

    levelOverlays.forEach { lvl ->
      considerLevel("TP", lvl.takeProfitPrice)
      considerLevel("BEP", lvl.breakEvenPrice)
      considerLevel("Entry", lvl.entryPrice)
      considerLevel("SL", lvl.stopLossPrice)
      considerLevel("Live", lvl.currentPrice)
    }

    return MappedBotChartData(
      markers = markers,
      tradeSpans = spans,
      levelOverlays = levelOverlays,
      minChartValue = minVal,
      maxChartValue = maxVal,
      plotMinValue = plotMin,
      plotMaxValue = plotMax.takeIf { it > plotMin } ?: (plotMin + 1.0),
      clampedLevels = clamped
        .distinctBy { it.label to it.isAbove }
        .sortedWith(compareBy({ it.isAbove }, { it.price })),
    )
  }

  /** `BTC/IDR`, `btc/idr`, and `BTCIDR` are the same instrument. */
  internal fun normalizePairSymbol(raw: String): String =
    raw.trim().uppercase(Locale.US).replace(" ", "")

  internal fun pairsMatch(a: String, b: String): Boolean {
    val na = normalizePairSymbol(a)
    val nb = normalizePairSymbol(b)
    return na == nb || na.replace("/", "") == nb.replace("/", "")
  }

  private data class MarkerSeed(
    val id: String,
    val side: TradeMarkerSide,
    val price: Double,
    val timestampMs: Long?,
    val timeLabel: String?,
    val referenceIndexHint: Int?,
    val fallbackRatio: Double,
    val isBuy: Boolean,
    val isActivePosition: Boolean,
    val label: String,
    val timestampLabel: String,
    val netPnlPct: Double?,
  ) {
    fun toRequest(): TradeMarkerRequest = TradeMarkerRequest(
      id = id,
      side = side,
      price = price,
      timestampMs = timestampMs,
      timeLabel = timeLabel,
      referenceIndexHint = referenceIndexHint,
    )
  }
}
