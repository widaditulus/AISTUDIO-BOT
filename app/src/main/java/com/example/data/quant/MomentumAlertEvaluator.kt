package com.example.data.quant

import com.example.model.Exchange
import com.example.model.MarketAnalysisState
import com.example.model.MarketMovementAlarm
import com.example.model.MarketMovementAlarmType
import com.example.model.MomentumAlertSettings
import com.example.model.TopCoinOpportunity
import com.example.util.CurrencyFormatter
import java.util.Locale
import kotlin.math.abs

/**
 * Pure Kotlin evaluator for critical crypto momentum alerts:
 * - Custom RSI oversold/overbought threshold crossings across exchanges
 * - Price breakout surges, drops, and resistance breakouts using user thresholds
 * - Per-key cooldown deduplication for push notification & in-app sound dispatch
 */
object MomentumAlertEvaluator {

  fun alarmKey(alarm: MarketMovementAlarm): String =
    "${alarm.exchange.id}|${alarm.symbol}|${alarm.type.name}"

  fun evaluateTickerQuotes(
    exchange: Exchange,
    quotesByPair: Map<String, Pair<Double, Double>>,
    previousPricesByPair: Map<String, Double> = emptyMap(),
    alertSettings: MomentumAlertSettings = MomentumAlertSettings(),
    dismissedAlarmKeys: Set<String> = emptySet(),
    nowMillis: Long = System.currentTimeMillis(),
    useBreakoutTypeForRapidSurge: Boolean = true,
  ): List<MarketMovementAlarm> {
    val clean = alertSettings.sanitized()
    if (!clean.breakoutAlertsEnabled) return emptyList()

    val breakoutPct = clean.priceBreakoutPctThreshold
    val surge24hThreshold = maxOf(6.0, breakoutPct * 2.0)

    return quotesByPair.entries.mapNotNull { (pair, quote) ->
      val (lastPrice, change24hPct) = quote
      if (lastPrice <= 0.0) return@mapNotNull null
      val prevPrice = previousPricesByPair[pair]
      val rapidDeltaPct = if (prevPrice != null && prevPrice > 0.0) {
        ((lastPrice - prevPrice) / prevPrice) * 100.0
      } else {
        0.0
      }

      val alarmType = when {
        rapidDeltaPct >= breakoutPct ->
          if (useBreakoutTypeForRapidSurge) MarketMovementAlarmType.PRICE_BREAKOUT else MarketMovementAlarmType.SHARP_SURGE
        change24hPct >= surge24hThreshold -> MarketMovementAlarmType.SHARP_SURGE
        change24hPct <= -surge24hThreshold || rapidDeltaPct <= -breakoutPct -> MarketMovementAlarmType.SHARP_DROP
        else -> null
      } ?: return@mapNotNull null

      val dismissKey = "${exchange.id}|$pair|${alarmType.name}"
      if (dismissKey in dismissedAlarmKeys) return@mapNotNull null

      val effectiveMovePct = if (abs(rapidDeltaPct) >= breakoutPct && abs(change24hPct) < surge24hThreshold) {
        rapidDeltaPct
      } else {
        change24hPct
      }
      val thresholdLabel = String.format(Locale.US, "%.1f%%", breakoutPct)
      val signalMessage = when (alarmType) {
        MarketMovementAlarmType.PRICE_BREAKOUT ->
          "Breakout harga cepat ${CurrencyFormatter.formatSignedPercent(effectiveMovePct)} melewati ambang +$thresholdLabel. Pantau volume konfirmasi!"
        MarketMovementAlarmType.SHARP_SURGE ->
          "Lonjakan 24j masif ${CurrencyFormatter.formatSignedPercent(effectiveMovePct)}. Waspada FOMO — pantau breakout / profit taking."
        MarketMovementAlarmType.SHARP_DROP ->
          "Penurunan tajam ${CurrencyFormatter.formatSignedPercent(effectiveMovePct)} (ambang -$thresholdLabel). Pantau Support diskon."
        MarketMovementAlarmType.RSI_OVERSOLD,
        MarketMovementAlarmType.RSI_OVERBOUGHT -> ""
      }

      MarketMovementAlarm(
        id = "${exchange.id}-$pair-${alarmType.name}",
        exchange = exchange,
        symbol = pair,
        type = alarmType,
        livePrice = lastPrice,
        change24hPct = change24hPct,
        rapidDeltaPct = rapidDeltaPct,
        reasonId = signalMessage,
        detectedAtMillis = nowMillis,
        isCriticalPriority = alarmType == MarketMovementAlarmType.PRICE_BREAKOUT ||
          abs(effectiveMovePct) >= surge24hThreshold,
      )
    }
      .sortedByDescending { maxOf(abs(it.change24hPct), abs(it.rapidDeltaPct)) }
      .take(6)
  }

  fun evaluateAnalysisThresholds(
    analysis: MarketAnalysisState,
    previousRsi: Double? = null,
    alertSettings: MomentumAlertSettings = MomentumAlertSettings(),
    dismissedAlarmKeys: Set<String> = emptySet(),
    nowMillis: Long = System.currentTimeMillis(),
  ): List<MarketMovementAlarm> {
    val clean = alertSettings.sanitized()
    val results = mutableListOf<MarketMovementAlarm>()
    val rsi = analysis.technicalBreakdown.rsi14

    if (clean.rsiAlertsEnabled && rsi.isFinite()) {
      when {
        rsi <= clean.rsiOversoldThreshold -> {
          val crossed = previousRsi == null || previousRsi > clean.rsiOversoldThreshold
          val type = MarketMovementAlarmType.RSI_OVERSOLD
          val key = "${analysis.exchange.id}|${analysis.symbol}|${type.name}"
          if (key !in dismissedAlarmKeys) {
            val crossTag = if (crossed) "Menembus ke bawah" else "Bertahan di bawah"
            results += MarketMovementAlarm(
              id = "${analysis.exchange.id}-${analysis.symbol}-${type.name}",
              exchange = analysis.exchange,
              symbol = analysis.symbol,
              type = type,
              livePrice = analysis.price,
              change24hPct = analysis.change24h,
              rapidDeltaPct = analysis.change24h,
              reasonId = "RSI(14) ${String.format(Locale.US, "%.1f", rsi)} — $crossTag batas jenuh jual ${String.format(Locale.US, "%.0f", clean.rsiOversoldThreshold)}. Potensi pantulan beli.",
              detectedAtMillis = nowMillis,
              rsi14 = rsi,
              isCriticalPriority = true,
            )
          }
        }

        rsi >= clean.rsiOverboughtThreshold -> {
          val crossed = previousRsi == null || previousRsi < clean.rsiOverboughtThreshold
          val type = MarketMovementAlarmType.RSI_OVERBOUGHT
          val key = "${analysis.exchange.id}|${analysis.symbol}|${type.name}"
          if (key !in dismissedAlarmKeys) {
            val crossTag = if (crossed) "Menembus ke atas" else "Bertahan di atas"
            results += MarketMovementAlarm(
              id = "${analysis.exchange.id}-${analysis.symbol}-${type.name}",
              exchange = analysis.exchange,
              symbol = analysis.symbol,
              type = type,
              livePrice = analysis.price,
              change24hPct = analysis.change24h,
              rapidDeltaPct = analysis.change24h,
              reasonId = "RSI(14) ${String.format(Locale.US, "%.1f", rsi)} — $crossTag batas jenuh beli ${String.format(Locale.US, "%.0f", clean.rsiOverboughtThreshold)}. Waspada koreksi / Take Profit.",
              detectedAtMillis = nowMillis,
              rsi14 = rsi,
              isCriticalPriority = true,
            )
          }
        }
      }
    }

    if (clean.breakoutAlertsEnabled && analysis.price > 0.0) {
      val resistance = analysis.technicalBreakdown.nearestResistance
      val brokeResistance = resistance > 0.0 &&
        analysis.price >= resistance * 1.001 &&
        analysis.change24h >= (clean.priceBreakoutPctThreshold * 0.5)
      val momentumBreakout = analysis.change24h >= clean.priceBreakoutPctThreshold
      if (brokeResistance || momentumBreakout) {
        val type = MarketMovementAlarmType.PRICE_BREAKOUT
        val key = "${analysis.exchange.id}|${analysis.symbol}|${type.name}"
        if (key !in dismissedAlarmKeys) {
          val reason = if (brokeResistance) {
            "Harga menembus Resistance (${CurrencyFormatter.formatSignedPercent(analysis.change24h)}). Konfirmasi breakout naik!"
          } else {
            "Breakout momentum ${CurrencyFormatter.formatSignedPercent(analysis.change24h)} >= +${String.format(Locale.US, "%.1f%%", clean.priceBreakoutPctThreshold)}."
          }
          results += MarketMovementAlarm(
            id = "${analysis.exchange.id}-${analysis.symbol}-${type.name}",
            exchange = analysis.exchange,
            symbol = analysis.symbol,
            type = type,
            livePrice = analysis.price,
            change24hPct = analysis.change24h,
            rapidDeltaPct = analysis.change24h,
            reasonId = reason,
            detectedAtMillis = nowMillis,
            rsi14 = rsi,
            isCriticalPriority = true,
          )
        }
      }
    }

    return results
  }

  fun evaluateScannerOpportunities(
    opportunitiesByExchange: Map<Exchange, List<TopCoinOpportunity>>,
    activeExchange: Exchange,
    previousRsiByKey: Map<String, Double> = emptyMap(),
    alertSettings: MomentumAlertSettings = MomentumAlertSettings(),
    dismissedAlarmKeys: Set<String> = emptySet(),
    nowMillis: Long = System.currentTimeMillis(),
  ): List<MarketMovementAlarm> {
    val clean = alertSettings.sanitized()
    val alarms = mutableListOf<MarketMovementAlarm>()

    val targetMap = if (clean.monitorAllExchanges) {
      opportunitiesByExchange
    } else {
      mapOf(activeExchange to opportunitiesByExchange[activeExchange].orEmpty())
    }

    targetMap.forEach { (exchange, list) ->
      list.forEach { opp ->
        if (opp.lastPrice <= 0.0) return@forEach
        val rsiKey = "${exchange.id}|${opp.symbol}"
        val prevRsi = previousRsiByKey[rsiKey] ?: opp.rsiPrev14

        if (clean.rsiAlertsEnabled && opp.rsi14.isFinite()) {
          when {
            opp.rsi14 <= clean.rsiOversoldThreshold -> {
              val crossed = prevRsi > clean.rsiOversoldThreshold
              val type = MarketMovementAlarmType.RSI_OVERSOLD
              val dismissKey = "${exchange.id}|${opp.symbol}|${type.name}"
              if (dismissKey !in dismissedAlarmKeys) {
                alarms += MarketMovementAlarm(
                  id = "${exchange.id}-${opp.symbol}-${type.name}",
                  exchange = exchange,
                  symbol = opp.symbol,
                  type = type,
                  livePrice = opp.lastPrice,
                  change24hPct = opp.change24hPct,
                  rapidDeltaPct = opp.change24hPct,
                  reasonId = "Scanner RSI(14) ${String.format(Locale.US, "%.1f", opp.rsi14)} (${if (crossed) "cross <=" else "<="} ${String.format(Locale.US, "%.0f", clean.rsiOversoldThreshold)}) di ${exchange.displayName}.",
                  detectedAtMillis = nowMillis,
                  rsi14 = opp.rsi14,
                  isCriticalPriority = true,
                )
              }
            }

            opp.rsi14 >= clean.rsiOverboughtThreshold -> {
              val crossed = prevRsi < clean.rsiOverboughtThreshold
              val type = MarketMovementAlarmType.RSI_OVERBOUGHT
              val dismissKey = "${exchange.id}|${opp.symbol}|${type.name}"
              if (dismissKey !in dismissedAlarmKeys) {
                alarms += MarketMovementAlarm(
                  id = "${exchange.id}-${opp.symbol}-${type.name}",
                  exchange = exchange,
                  symbol = opp.symbol,
                  type = type,
                  livePrice = opp.lastPrice,
                  change24hPct = opp.change24hPct,
                  rapidDeltaPct = opp.change24hPct,
                  reasonId = "Scanner RSI(14) ${String.format(Locale.US, "%.1f", opp.rsi14)} (${if (crossed) "cross >=" else ">="} ${String.format(Locale.US, "%.0f", clean.rsiOverboughtThreshold)}) di ${exchange.displayName}.",
                  detectedAtMillis = nowMillis,
                  rsi14 = opp.rsi14,
                  isCriticalPriority = true,
                )
              }
            }
          }
        }

        if (clean.breakoutAlertsEnabled && opp.change24hPct >= clean.priceBreakoutPctThreshold) {
          val type = MarketMovementAlarmType.PRICE_BREAKOUT
          val dismissKey = "${exchange.id}|${opp.symbol}|${type.name}"
          if (dismissKey !in dismissedAlarmKeys) {
            alarms += MarketMovementAlarm(
              id = "${exchange.id}-${opp.symbol}-${type.name}",
              exchange = exchange,
              symbol = opp.symbol,
              type = type,
              livePrice = opp.lastPrice,
              change24hPct = opp.change24hPct,
              rapidDeltaPct = opp.change24hPct,
              reasonId = "Breakout scanner ${CurrencyFormatter.formatSignedPercent(opp.change24hPct)} (>= +${String.format(Locale.US, "%.1f%%", clean.priceBreakoutPctThreshold)}) di ${exchange.displayName}.",
              detectedAtMillis = nowMillis,
              rsi14 = opp.rsi14,
              isCriticalPriority = true,
            )
          }
        }
      }
    }

    return alarms
      .sortedWith(
        compareByDescending<MarketMovementAlarm> { it.isCriticalPriority }
          .thenByDescending { maxOf(abs(it.rapidDeltaPct), abs(it.change24hPct)) },
      )
      .take(10)
  }

  /**
   * Filters alarms eligible to fire push/sound notifications based on per-key cooldown window.
   * Returns (alarmsToDispatch, updatedLastDispatchedTimestampMap).
   */
  fun filterDispatchableAlarms(
    alarms: List<MarketMovementAlarm>,
    lastDispatchedMillisByKey: Map<String, Long>,
    cooldownMinutes: Int,
    nowMillis: Long = System.currentTimeMillis(),
    maxPerBurst: Int = 3,
  ): Pair<List<MarketMovementAlarm>, Map<String, Long>> {
    if (alarms.isEmpty()) return emptyList<MarketMovementAlarm>() to lastDispatchedMillisByKey

    val cooldownMs = cooldownMinutes.coerceIn(1, 60) * 60_000L
    val nextMap = lastDispatchedMillisByKey.toMutableMap()
    val toDispatch = mutableListOf<MarketMovementAlarm>()

    val sorted = alarms.sortedWith(
      compareByDescending<MarketMovementAlarm> { it.isCriticalPriority }
        .thenByDescending { it.type == MarketMovementAlarmType.RSI_OVERSOLD || it.type == MarketMovementAlarmType.RSI_OVERBOUGHT || it.type == MarketMovementAlarmType.PRICE_BREAKOUT }
        .thenByDescending { maxOf(abs(it.rapidDeltaPct), abs(it.change24hPct)) },
    )

    for (alarm in sorted) {
      if (toDispatch.size >= maxPerBurst) break
      val key = alarmKey(alarm)
      val lastFired = nextMap[key]
      if (lastFired == null || (nowMillis - lastFired) >= cooldownMs) {
        toDispatch += alarm
        nextMap[key] = nowMillis
      }
    }

    return toDispatch to nextMap
  }
}
