package com.example.data.bot

/**
 * Canonical, UI-free resolver for BUY / DCA / SELL execution markers.
 *
 * Rules:
 * - Timestamps are normalized to UTC epoch milliseconds (seconds are multiplied once).
 * - Candles are treated as half-open buckets `[openMs, closeMs)`; lookup is O(log n).
 * - A marker outside the candle window is reported explicitly instead of being
 *   silently snapped to bar 0 or the last bar.
 * - No local (WIB) offset is applied to epoch values. WIB is only used to compare
 *   the human-readable `HH:mm` labels that the trading models already store.
 */
enum class TradeMarkerSide { BUY, DCA, SELL }

data class CandleBucket(
  val openMs: Long,
  val closeMs: Long,
)

sealed interface MarkerPlacement {
  data class InRange(
    val bucketIndex: Int,
    val bucketOpenMs: Long,
    val bucketCloseMs: Long,
    /** True when no exact timestamp existed and a documented positional estimate was used. */
    val isEstimated: Boolean = false,
  ) : MarkerPlacement

  data class OutOfRangeLeft(val timestampMs: Long) : MarkerPlacement

  data class OutOfRangeRight(val timestampMs: Long) : MarkerPlacement

  data class Unresolved(val reason: String) : MarkerPlacement
}

data class TradeMarkerRequest(
  val id: String,
  val side: TradeMarkerSide,
  val price: Double,
  val timestampMs: Long? = null,
  val timeLabel: String? = null,
  /** Preferred bucket when only a time-of-day label is available (e.g. SELL index). */
  val referenceIndexHint: Int? = null,
)

data class ResolvedTradeMarker(
  val id: String,
  val side: TradeMarkerSide,
  val price: Double,
  val timestampMs: Long?,
  val placement: MarkerPlacement,
  val badgeLane: Int = 0,
)

private const val MINUTE_MS = 60_000L
private const val SECONDS_THRESHOLD = 1_000_000_000_000L

/** Converts epoch seconds to milliseconds exactly once; millisecond input is untouched. */
fun normalizeToUtcMillis(raw: Long): Long =
  if (raw in 1 until SECONDS_THRESHOLD) raw * 1000L else raw

/** Resolves labels such as `5m`, `10m`, `15m`, `60m`, `1h`, `4h`, `1d`. */
fun parseTimeframeDurationMs(timeframeLabel: String): Long? {
  val clean = timeframeLabel.trim().lowercase()
  val match = Regex("^(\\d+)\\s*(m|h|d)$").find(clean) ?: return null
  val amount = match.groupValues[1].toLongOrNull() ?: return null
  if (amount <= 0L) return null
  return when (match.groupValues[2]) {
    "m" -> amount * MINUTE_MS
    "h" -> amount * 60L * MINUTE_MS
    "d" -> amount * 24L * 60L * MINUTE_MS
    else -> null
  }
}

/** Infers the candle interval from already-sorted chart points (median delta). */
fun inferCandleDurationMs(openTimesMs: List<Long>): Long? {
  val sorted = openTimesMs.map { normalizeToUtcMillis(it) }.filter { it > 0L }.distinct().sorted()
  if (sorted.size < 2) return null
  val deltas = sorted.zipWithNext { a, b -> b - a }.filter { it > 0L }.sorted()
  return deltas.getOrNull(deltas.size / 2)
}

fun buildCandleBuckets(openTimesMs: List<Long>, timeframeDurationMs: Long): List<CandleBucket> {
  val duration = timeframeDurationMs.coerceAtLeast(1L)
  val sortedOpen = openTimesMs
    .map { normalizeToUtcMillis(it) }
    .filter { it > 0L }
    .distinct()
    .sorted()
  return sortedOpen.mapIndexed { index, open ->
    val close = if (index < sortedOpen.lastIndex) sortedOpen[index + 1] else open + duration
    CandleBucket(openMs = open, closeMs = maxOf(close, open + 1L))
  }
}

/** Binary search over half-open candle buckets. */
fun resolveTradeMarkerPlacement(timestampMs: Long, buckets: List<CandleBucket>): MarkerPlacement {
  if (buckets.isEmpty()) return MarkerPlacement.Unresolved("no-candles")
  val ts = normalizeToUtcMillis(timestampMs)
  if (ts < buckets.first().openMs) return MarkerPlacement.OutOfRangeLeft(ts)
  if (ts >= buckets.last().closeMs) return MarkerPlacement.OutOfRangeRight(ts)

  var lo = 0
  var hi = buckets.lastIndex
  while (lo <= hi) {
    val mid = (lo + hi) ushr 1
    val bucket = buckets[mid]
    when {
      ts < bucket.openMs -> hi = mid - 1
      ts >= bucket.closeMs -> lo = mid + 1
      else -> return MarkerPlacement.InRange(mid, bucket.openMs, bucket.closeMs)
    }
  }
  return MarkerPlacement.OutOfRangeRight(ts)
}

internal fun parseTimeOfDayMinutes(label: String): Int? {
  val match = Regex("""(\d{1,2}):(\d{2})""").find(label) ?: return null
  val hour = match.groupValues[1].toIntOrNull() ?: return null
  val minute = match.groupValues[2].toIntOrNull() ?: return null
  if (hour !in 0..23 || minute !in 0..59) return null
  return hour * 60 + minute
}

/**
 * Deterministic fallback for models that only persist an `HH:mm` label (entry
 * markers). Labels are already WIB wall-clock strings, so they are compared
 * directly with the chart point labels (no second WIB offset).
 *
 * On 4H/1D charts the same `HH:mm` repeats every day. The clock difference is
 * ranked first; when it ties (the same wall-clock bar on several days), the
 * nearest anchor index (e.g. the resolved SELL timestamp of the same trade)
 * wins so a marker can never jump to another date. Candidates must match
 * within 90 minutes.
 */
fun resolveByTimeLabel(
  label: String,
  bucketLabels: List<String>,
  buckets: List<CandleBucket>,
  referenceIndexHint: Int? = null,
): MarkerPlacement {
  if (bucketLabels.isEmpty()) return MarkerPlacement.Unresolved("no-candles")
  val target = parseTimeOfDayMinutes(label) ?: return MarkerPlacement.Unresolved("invalid-label")
  val hint = referenceIndexHint?.coerceIn(0, bucketLabels.lastIndex)

  var bestIndex = -1
  var bestDiff = Int.MAX_VALUE
  var bestHintDistance = Int.MAX_VALUE
  bucketLabels.forEachIndexed { index, barLabel ->
    val barMinutes = parseTimeOfDayMinutes(barLabel) ?: return@forEachIndexed
    var diff = kotlin.math.abs(target - barMinutes)
    if (diff > 720) diff = 1440 - diff
    if (diff <= 90) {
      val hintDistance = if (hint == null) 0 else kotlin.math.abs(index - hint)
      val better = diff < bestDiff ||
        (diff == bestDiff && hintDistance < bestHintDistance) ||
        (diff == bestDiff && hintDistance == bestHintDistance && index < bestIndex)
      if (better) {
        bestIndex = index
        bestDiff = diff
        bestHintDistance = hintDistance
      }
    }
  }
  if (bestIndex < 0) return MarkerPlacement.Unresolved("label-outside-window")
  val bucket = buckets.getOrNull(bestIndex)
  return MarkerPlacement.InRange(
    bucketIndex = bestIndex,
    bucketOpenMs = bucket?.openMs ?: 0L,
    bucketCloseMs = bucket?.closeMs ?: 0L,
  )
}

private fun sideOrder(side: TradeMarkerSide): Int = when (side) {
  TradeMarkerSide.BUY -> 0
  TradeMarkerSide.DCA -> 1
  TradeMarkerSide.SELL -> 2
}

/** Stable order: timestamp, side, price, id. Never depends on map iteration order. */
fun sortTradeMarkersDeterministically(markers: List<ResolvedTradeMarker>): List<ResolvedTradeMarker> =
  markers.sortedWith(
    compareBy(
      { it.timestampMs ?: Long.MAX_VALUE },
      { sideOrder(it.side) },
      { it.price },
      { it.id },
    ),
  )

/** Assigns collision lanes per candle so overlapping pins never swap on recomposition. */
fun assignBadgeLanes(markers: List<ResolvedTradeMarker>): List<ResolvedTradeMarker> {
  val sorted = sortTradeMarkersDeterministically(markers)
  val laneByBucket = mutableMapOf<Int, Int>()
  return sorted.map { marker ->
    val placement = marker.placement
    if (placement is MarkerPlacement.InRange) {
      val lane = laneByBucket.getOrDefault(placement.bucketIndex, 0)
      laneByBucket[placement.bucketIndex] = lane + 1
      marker.copy(badgeLane = lane)
    } else {
      marker.copy(badgeLane = 0)
    }
  }
}

fun resolveTradeMarkers(
  requests: List<TradeMarkerRequest>,
  buckets: List<CandleBucket>,
  bucketLabels: List<String> = emptyList(),
): List<ResolvedTradeMarker> {
  val resolved = requests.map { request ->
    val placement = when {
      request.timestampMs != null -> resolveTradeMarkerPlacement(request.timestampMs, buckets)
      request.timeLabel != null -> resolveByTimeLabel(request.timeLabel, bucketLabels, buckets, request.referenceIndexHint)
      else -> MarkerPlacement.Unresolved("no-timestamp-or-label")
    }
    ResolvedTradeMarker(
      id = request.id,
      side = request.side,
      price = request.price,
      timestampMs = request.timestampMs?.let { normalizeToUtcMillis(it) },
      placement = placement,
    )
  }
  return assignBadgeLanes(resolved)
}
