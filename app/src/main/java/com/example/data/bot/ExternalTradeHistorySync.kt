package com.example.data.bot

import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.ExternalTradeRecord
import com.example.model.OpenPosition
import com.example.model.TradeSource
import com.example.util.CurrencyFormatter
import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class ExternalTradeParseResult(
  val trades: List<ExternalTradeRecord> = emptyList(),
  val parseFailed: Boolean = false,
  val hasInvalidTimestamp: Boolean = false,
  val errorMessage: String = "",
) {
  val isUsable: Boolean get() = !parseFailed && !hasInvalidTimestamp
}

/** Dust bounds for an adopted external SELL remainder; ZERO disables that bound. */
data class ExternalTradeDustThreshold(
  val stepSize: BigDecimal = BigDecimal.ZERO,
  val minNotional: BigDecimal = BigDecimal.ZERO,
)

/** Before/after snapshot shown in the UI before an adoption is executed. */
data class ExternalAdoptionPreview(
  val positionFound: Boolean,
  val isBuy: Boolean,
  val qtyBefore: BigDecimal,
  val qtyAfter: BigDecimal,
  val avgBefore: BigDecimal,
  val avgAfter: BigDecimal,
  val minProfitableExitBefore: Double,
  val minProfitableExitAfter: Double,
  val positionWillClose: Boolean,
)

data class ExternalTradeHistoryFetchResult(
  val exchange: Exchange,
  val pair: String,
  val success: Boolean,
  val parse: ExternalTradeParseResult = ExternalTradeParseResult(),
  val errorMessage: String = "",
) {
  val isUsable: Boolean get() = success && parse.isUsable
}

/**
 * Phase 1 read-only trade-history helpers: pair/fee normalization, idempotent
 * diff, rolling ID cap, and fail-closed state application. Never mutates
 * [BotState.openPositions], acquired qty, or average entry.
 */
object ExternalTradeHistorySync {
  const val MAX_ADOPTED_EXTERNAL_TRADE_IDS_PER_PAIR = 500

  private val KNOWN_QUOTES = listOf("USDT", "USDC", "BUSD", "IDR", "BTC", "ETH", "BNB", "USD")
  private val ZERO = BigDecimal.ZERO

  fun storageKey(exchange: Exchange, pair: String): String =
    "${exchange.id}|${toCanonicalPair(pair, exchange)}"

  fun toCanonicalPair(raw: String, exchange: Exchange? = null): String {
    val cleaned = raw.trim().uppercase(Locale.US).replace(" ", "")
    if (cleaned.isBlank()) return cleaned
    val separated = when {
      cleaned.contains("/") -> cleaned.split("/", limit = 2)
      cleaned.contains("_") -> cleaned.split("_", limit = 2)
      cleaned.contains("-") -> cleaned.split("-", limit = 2)
      else -> null
    }
    if (separated != null && separated.size == 2 && separated[0].isNotBlank() && separated[1].isNotBlank()) {
      return "${separated[0]}/${separated[1]}"
    }
    val preferredQuote = exchange?.quoteCurrency?.uppercase(Locale.US)
    val quotes = buildList {
      if (!preferredQuote.isNullOrBlank()) add(preferredQuote)
      addAll(KNOWN_QUOTES)
    }.distinct().sortedByDescending { it.length }
    for (quote in quotes) {
      if (cleaned.endsWith(quote) && cleaned.length > quote.length) {
        return "${cleaned.removeSuffix(quote)}/$quote"
      }
    }
    return cleaned
  }

  fun toIndodaxApiPair(canonicalOrRaw: String): String =
    toCanonicalPair(canonicalOrRaw, Exchange.INDODAX).replace("/", "_").lowercase(Locale.US)

  fun toBinanceSymbol(canonicalOrRaw: String): String =
    toCanonicalPair(canonicalOrRaw, Exchange.BINANCE).replace("/", "").uppercase(Locale.US)

  fun toHtxSymbol(canonicalOrRaw: String): String =
    toCanonicalPair(canonicalOrRaw, Exchange.HTX).replace("/", "").lowercase(Locale.US)

  fun capNewestIds(
    ids: Collection<String>,
    cap: Int = MAX_ADOPTED_EXTERNAL_TRADE_IDS_PER_PAIR,
  ): List<String> {
    val newestLast = LinkedHashSet<String>()
    ids.forEach { raw ->
      val id = raw.trim()
      if (id.isNotEmpty()) {
        newestLast.remove(id)
        newestLast.add(id)
      }
    }
    val ordered = newestLast.toList()
    val limit = cap.coerceAtLeast(1)
    return if (ordered.size <= limit) ordered else ordered.takeLast(limit)
  }

  fun knownLocalTradeIds(state: BotState): Set<String> {
    val ids = LinkedHashSet<String>()
    state.pendingOrders.forEach { pending ->
      pending.clientOrderId.trim().takeIf { it.isNotEmpty() }?.let(ids::add)
    }
    state.openPositions.forEach { pos ->
      pos.sourceOrderId.trim().takeIf { it.isNotEmpty() }?.let(ids::add)
      pos.clientOrderId.trim().takeIf { it.isNotEmpty() }?.let(ids::add)
    }
    state.closedTrades.forEach { trade ->
      trade.orderId.trim().takeIf { it.isNotEmpty() }?.let(ids::add)
      trade.clientOrderId.trim().takeIf { it.isNotEmpty() }?.let(ids::add)
    }
    return ids
  }

  fun filterUnknownExternalTrades(
    fetched: List<ExternalTradeRecord>,
    state: BotState,
  ): List<ExternalTradeRecord> {
    val known = knownLocalTradeIds(state)
    return fetched.filter { trade ->
      if (trade.source != TradeSource.EXTERNAL_EXCHANGE) return@filter false
      val key = storageKey(trade.exchange, trade.pair)
      val adopted = state.adoptedExternalTradeIdsByKey[key].orEmpty().map { it.trim() }.filter { it.isNotEmpty() }.toSet()
      val orderId = trade.orderId.trim()
      val tradeId = trade.tradeId.trim()
      val orderKnown = orderId.isNotEmpty() && (orderId in known || orderId in adopted)
      val tradeKnown = tradeId.isNotEmpty() && (tradeId in known || tradeId in adopted)
      !orderKnown && !tradeKnown
    }.distinctBy { "${it.exchange.id}|${it.tradeId.ifBlank { it.orderId }}|${it.timestampMs}" }
  }

  /**
   * Fail-closed: a failed fetch or invalid timestamp leaves positions, mismatch
   * flags, detected trades, and the time watermark unchanged.
   */
  fun applyPairSyncResult(
    state: BotState,
    exchange: Exchange,
    pair: String,
    fetch: ExternalTradeHistoryFetchResult,
  ): BotState {
    if (!fetch.isUsable) return state
    val canonicalPair = toCanonicalPair(pair, exchange)
    val key = storageKey(exchange, canonicalPair)
    val incoming = fetch.parse.trades.map { trade ->
      trade.copy(
        exchange = exchange,
        pair = canonicalPair,
        source = TradeSource.EXTERNAL_EXCHANGE,
      )
    }
    if (incoming.any { it.timestampMs <= 0L }) return state

    val newlyDetected = filterUnknownExternalTrades(incoming, state)
    val previousForPair = state.detectedExternalTrades.filter {
      storageKey(it.exchange, it.pair) == key
    }
    val mergedForPair = filterUnknownExternalTrades(previousForPair + newlyDetected, state)
    val otherPairs = state.detectedExternalTrades.filter {
      storageKey(it.exchange, it.pair) != key
    }
    val maxTs = incoming.maxOfOrNull { it.timestampMs } ?: 0L
    val previousTs = state.lastSyncedTradeTimeMsByKey[key] ?: 0L
    val nextWatermarks = if (maxTs > 0L) {
      state.lastSyncedTradeTimeMsByKey + (key to maxOf(previousTs, maxTs))
    } else {
      state.lastSyncedTradeTimeMsByKey
    }
    return state.copy(
      lastSyncedTradeTimeMsByKey = nextWatermarks,
      detectedExternalTrades = otherPairs + mergedForPair,
    )
  }

  fun parseBinanceMyTrades(rawJson: String, pair: String): ExternalTradeParseResult {
    val canonical = toCanonicalPair(pair, Exchange.BINANCE)
    val arr = try {
      JSONArray(rawJson)
    } catch (_: Exception) {
      val obj = runCatching { JSONObject(rawJson) }.getOrNull()
      if (obj != null && (obj.has("code") || obj.has("msg"))) {
        return ExternalTradeParseResult(parseFailed = true, errorMessage = "Binance myTrades error payload")
      }
      return ExternalTradeParseResult(parseFailed = true, errorMessage = "JSON myTrades Binance rusak")
    }
    val trades = mutableListOf<ExternalTradeRecord>()
    var invalidTs = false
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val ts = o.optLong("time", 0L)
      if (ts <= 0L) {
        invalidTs = true
        continue
      }
      val qty = decimalOf(o, "qty") ?: continue
      val price = decimalOf(o, "price") ?: continue
      if (qty <= ZERO || price <= ZERO) continue
      val commission = decimalOf(o, "commission") ?: ZERO
      val commissionAsset = o.optString("commissionAsset").trim().uppercase(Locale.US)
      val side = if (o.optBoolean("isBuyer", false)) "BUY" else "SELL"
      trades += normalizeFill(
        exchange = Exchange.BINANCE,
        pair = canonical,
        side = side,
        price = price,
        grossBaseQty = qty,
        feeAmount = commission,
        feeAsset = commissionAsset,
        timestampMs = ts,
        orderId = o.opt("orderId")?.toString().orEmpty(),
        tradeId = o.opt("id")?.toString().orEmpty(),
      )
    }
    return ExternalTradeParseResult(trades = trades, hasInvalidTimestamp = invalidTs)
  }

  fun parseHtxMatchResults(rawJson: String, pair: String): ExternalTradeParseResult {
    val json = runCatching { JSONObject(rawJson) }.getOrNull()
      ?: return ExternalTradeParseResult(parseFailed = true, errorMessage = "JSON matchresults HTX rusak")
    val status = json.optString("status")
    if (status.isNotBlank() && !status.equals("ok", ignoreCase = true)) {
      return ExternalTradeParseResult(parseFailed = true, errorMessage = "HTX matchresults status $status")
    }
    val arr = json.optJSONArray("data")
      ?: return ExternalTradeParseResult(parseFailed = true, errorMessage = "HTX matchresults tanpa data")
    val canonical = toCanonicalPair(pair, Exchange.HTX)
    val trades = mutableListOf<ExternalTradeRecord>()
    var invalidTs = false
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val ts = normalizeEpochMs(o.opt("created-at") ?: o.opt("createdAt"))
      if (ts <= 0L) {
        invalidTs = true
        continue
      }
      val qty = decimalOf(o, "filled-amount") ?: decimalOf(o, "filledAmount") ?: continue
      val price = decimalOf(o, "price") ?: continue
      if (qty <= ZERO || price <= ZERO) continue
      val fee = decimalOf(o, "filled-fees") ?: decimalOf(o, "filledFees") ?: ZERO
      val feeAsset = (o.optString("fee-currency").ifBlank { o.optString("feeCurrency") })
        .trim().uppercase(Locale.US)
      val type = o.optString("type").lowercase(Locale.US)
      val side = when {
        type.startsWith("buy") -> "BUY"
        type.startsWith("sell") -> "SELL"
        else -> continue
      }
      val orderId = (o.opt("order-id") ?: o.opt("orderId"))?.toString().orEmpty()
      val tradeId = (o.opt("trade-id") ?: o.opt("match-id") ?: o.opt("id"))?.toString().orEmpty()
      trades += normalizeFill(
        exchange = Exchange.HTX,
        pair = canonical,
        side = side,
        price = price,
        grossBaseQty = qty,
        feeAmount = fee.abs(),
        feeAsset = feeAsset,
        timestampMs = ts,
        orderId = orderId,
        tradeId = tradeId,
      )
    }
    return ExternalTradeParseResult(trades = trades, hasInvalidTimestamp = invalidTs)
  }

  /**
   * Fase 1 name retained for source compatibility; the legacy Indodax
   * method was deprecated (7 Apr 2026), so parsing now targets the
   * `GET /api/v2/myTrades` shape (top-level array, or `data`/`trades`
   * envelope). The old `{success,return:{trades}}` envelope is still
   * read so stored Fase 1 fixtures keep working.
   */
  fun parseIndodaxTradeHistory(rawJson: String, pair: String): ExternalTradeParseResult =
    parseIndodaxMyTradesV2(rawJson, pair)

  fun parseIndodaxMyTradesV2(rawJson: String, pair: String): ExternalTradeParseResult {
    val canonical = toCanonicalPair(pair, Exchange.INDODAX)
    val trimmed = rawJson.trim()
    val arr: JSONArray = try {
      if (trimmed.startsWith("[")) {
        JSONArray(trimmed)
      } else {
        val obj = JSONObject(trimmed)
        val candidate = obj.optJSONObject("return")?.optJSONArray("trades")
          ?: obj.optJSONArray("data")
          ?: obj.optJSONArray("trades")
          ?: obj.optJSONArray("myTrades")
          ?: obj.optJSONArray("my_trades")
        if (candidate != null) {
          candidate
        } else if (obj.optInt("success", -1) == 0 || obj.has("error") || obj.has("code")) {
          return ExternalTradeParseResult(
            parseFailed = true,
            errorMessage = obj.optString("error").ifBlank { "Indodax myTrades v2 gagal" },
          )
        } else {
          return ExternalTradeParseResult(
            parseFailed = true,
            errorMessage = "Indodax myTrades v2 tanpa array trades",
          )
        }
      }
    } catch (_: Exception) {
      return ExternalTradeParseResult(parseFailed = true, errorMessage = "JSON myTrades Indodax v2 rusak")
    }
    val base = canonical.substringBefore("/").lowercase(Locale.US)
    val quote = canonical.substringAfter("/", "IDR").uppercase(Locale.US)
    val trades = mutableListOf<ExternalTradeRecord>()
    var invalidTs = false
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val itemPair = o.optString("pair").ifBlank { o.optString("symbol") }
      if (itemPair.isNotBlank() && toCanonicalPair(itemPair, Exchange.INDODAX) != canonical) continue
      val tsRaw = o.opt("trade_time") ?: o.opt("tradeTime") ?: o.opt("timestamp")
        ?: o.opt("time") ?: o.opt("created_at") ?: o.opt("createdAt") ?: o.opt("date")
      val ts = normalizeEpochMs(tsRaw)
      if (ts <= 0L) {
        invalidTs = true
        continue
      }
      val typeRaw = o.optString("type").ifBlank { o.optString("side") }
        .ifBlank { o.optString("direction") }.trim().lowercase(Locale.US)
      val side = when {
        typeRaw.startsWith("buy") -> "BUY"
        typeRaw.startsWith("sell") -> "SELL"
        else -> continue
      }
      val qty = decimalOf(o, "amount") ?: decimalOf(o, "qty") ?: decimalOf(o, "quantity")
        ?: decimalOf(o, base) ?: decimalOf(o, base.uppercase(Locale.US))
        ?: decimalOf(o, "coin_amount") ?: decimalOf(o, "base_amount") ?: continue
      val price = decimalOf(o, "price") ?: decimalOf(o, "trade_price") ?: decimalOf(o, "exec_price")
        ?: continue
      if (qty <= ZERO || price <= ZERO) continue
      val fee = decimalOf(o, "fee") ?: decimalOf(o, "fee_amount") ?: decimalOf(o, "commission") ?: ZERO
      // Indodax: BUY fee is coin/base; SELL fee is IDR/quote (explicit fee currency wins).
      val feeAssetRaw = o.optString("fee_currency").ifBlank { o.optString("feeCurrency") }
        .ifBlank { o.optString("fee_asset") }.trim().uppercase(Locale.US)
      val feeAsset = feeAssetRaw.ifBlank {
        if (side == "BUY") base.uppercase(Locale.US) else quote
      }
      trades += normalizeFill(
        exchange = Exchange.INDODAX,
        pair = canonical,
        side = side,
        price = price,
        grossBaseQty = qty,
        feeAmount = fee,
        feeAsset = feeAsset,
        timestampMs = ts,
        orderId = firstNonBlank(o, "order_id", "orderId", "orderID"),
        tradeId = firstNonBlank(o, "trade_id", "tradeId", "tradeID", "id"),
      )
    }
    return ExternalTradeParseResult(trades = trades, hasInvalidTimestamp = invalidTs)
  }

  private fun firstNonBlank(obj: JSONObject, vararg keys: String): String {
    for (key in keys) {
      val value = obj.optString(key).trim()
      if (value.isNotEmpty()) return value
    }
    return ""
  }

  // ---------------------------------------------------------------------------
  // Fase 2: one-click adoption / ignore (pure functions, no Android context).
  // Fail-closed: invalid or already-adopted trades return the input unchanged,
  // including POSITION_MISMATCH / RECONCILE_REQUIRED flags and the corrupt
  // position quarantine (openPositionsCorruptRaw is never touched here).
  // ---------------------------------------------------------------------------

  private fun isAdoptable(trade: ExternalTradeRecord): Boolean {
    if (!trade.isBuy && !trade.isSell) return false
    if (trade.tradeId.isBlank()) return false
    if (trade.price <= ZERO) return false
    val qty = if (trade.isBuy) trade.netBaseQty.takeIf { it > ZERO } ?: trade.grossBaseQty else trade.grossBaseQty
    return qty > ZERO
  }

  private fun buyQtyOf(trade: ExternalTradeRecord): BigDecimal =
    trade.netBaseQty.takeIf { it > ZERO } ?: trade.grossBaseQty

  /** Real fee of a BUY expressed in quote currency: base fee valued at the trade price + quote fee. */
  private fun realFeeQuoteOf(trade: ExternalTradeRecord): BigDecimal =
    trade.feeBase.max(ZERO).multiply(trade.price, MathContext.DECIMAL128)
      .add(trade.feeQuote.max(ZERO), MathContext.DECIMAL128)

  private fun activeLivePositionFor(
    positions: List<OpenPosition>,
    exchange: Exchange,
    canonicalPair: String,
  ): OpenPosition? = positions.firstOrNull { pos ->
    pos.isLiveOrder &&
      pos.exchange == exchange &&
      toCanonicalPair(pos.pair, exchange) == canonicalPair &&
      pos.entryPrice.isFinite() && pos.entryPrice > 0.0 &&
      pos.acquiredCoinQty.isFinite() && pos.acquiredCoinQty > 0.0
  }

  fun adoptIntoPositions(
    currentPositions: List<OpenPosition>,
    trade: ExternalTradeRecord,
    dustThreshold: ExternalTradeDustThreshold = ExternalTradeDustThreshold(),
  ): List<OpenPosition> {
    if (!isAdoptable(trade)) return currentPositions
    val canonical = toCanonicalPair(trade.pair, trade.exchange)
    val normalizedTrade = trade.copy(pair = canonical)
    val existing = activeLivePositionFor(currentPositions, trade.exchange, canonical)
    return if (normalizedTrade.isBuy) {
      adoptBuyIntoPositions(currentPositions, existing, normalizedTrade)
    } else {
      adoptSellIntoPositions(currentPositions, existing, normalizedTrade, dustThreshold)
    }
  }

  private fun adoptBuyIntoPositions(
    currentPositions: List<OpenPosition>,
    existing: OpenPosition?,
    trade: ExternalTradeRecord,
  ): List<OpenPosition> {
    val priceBd = trade.price
    val qtyNew = buyQtyOf(trade)
    if (existing == null) {
      val guard = MultiExchangeCostGuard()
      val schedule = guard.resolveCostSchedule(trade.exchange, null)
      val breakEven = guard.computeLongBreakEvenPrice(priceBd.toDouble(), schedule)
      val roundTripPct = schedule.effectiveBuyCostRate
        .add(schedule.effectiveSellCostRate, MathContext.DECIMAL128)
        .multiply(BigDecimal("100"), MathContext.DECIMAL128).toDouble()
      // SSOT: the engine helper owns the NO_LOSS_SELL (+0,80% net) floor incl. tick ceiling.
      val minExit = PaperTradingBotEngine().computeMinProfitableExitPrice(
        exchange = trade.exchange,
        avgEntryPrice = priceBd.toDouble(),
        breakEvenPrice = breakEven,
        roundTripPct = roundTripPct,
        feeProfile = null,
        pair = trade.pair,
      )
      val tracking = OpenPosition(
        id = "adopted-ext-${trade.tradeId.trim()}",
        exchange = trade.exchange,
        pair = trade.pair,
        side = "LONG (LIVE)",
        entryPrice = priceBd.toDouble(),
        currentPrice = priceBd.toDouble(),
        highestPriceSeen = priceBd.toDouble(),
        breakEvenPrice = breakEven,
        capitalAllocated = trade.grossBaseQty.multiply(priceBd, MathContext.DECIMAL128)
          .add(trade.feeQuote.max(ZERO), MathContext.DECIMAL128).toDouble(),
        acquiredCoinQty = qtyNew.toDouble(),
        entryFeeAndTaxPaid = realFeeQuoteOf(trade).toDouble(),
        roundTripFeeTaxPct = roundTripPct,
        unrealizedNetPnlPercent = 0.0,
        unrealizedNetPnlValue = 0.0,
        openedAtLabel = CurrencyFormatter.formatWibTimestamp(trade.timestampMs),
        openedAtMillis = trade.timestampMs,
        isLiveOrder = true,
        minProfitableExitPrice = minExit,
        lastEntryPrice = priceBd.toDouble(),
        sourceOrderId = trade.orderId.trim().ifBlank { trade.tradeId.trim() },
        clientOrderId = trade.tradeId.trim(),
        source = TradeSource.EXTERNAL_EXCHANGE,
      )
      return currentPositions + tracking
    }
    val qtyOld = BigDecimal.valueOf(existing.acquiredCoinQty)
    val avgOld = BigDecimal.valueOf(existing.entryPrice)
    val totalQty = qtyOld.add(qtyNew, MathContext.DECIMAL128)
    val avgNew = qtyOld.multiply(avgOld, MathContext.DECIMAL128)
      .add(qtyNew.multiply(priceBd, MathContext.DECIMAL128), MathContext.DECIMAL128)
      .divide(totalQty, MathContext.DECIMAL128)
    // Shift the NO_LOSS_SELL (+0,80% net) floor and BEP proportionally to the new average,
    // preserving the fee schedule the position was originally booked with.
    fun shifted(oldPrice: Double): Double {
      if (!oldPrice.isFinite() || oldPrice <= 0.0 || avgOld <= ZERO) return avgNew.toDouble()
      return BigDecimal.valueOf(oldPrice).multiply(avgNew, MathContext.DECIMAL128)
        .divide(avgOld, MathContext.DECIMAL128).toDouble()
    }
    val updated = existing.copy(
      entryPrice = avgNew.toDouble(),
      highestPriceSeen = maxOf(existing.highestPriceSeen, avgNew.toDouble()),
      breakEvenPrice = shifted(existing.breakEvenPrice),
      minProfitableExitPrice = shifted(existing.minProfitableExitPrice),
      capitalAllocated = BigDecimal.valueOf(existing.capitalAllocated.coerceAtLeast(0.0))
        .add(trade.grossBaseQty.multiply(priceBd, MathContext.DECIMAL128), MathContext.DECIMAL128)
        .add(trade.feeQuote.max(ZERO), MathContext.DECIMAL128).toDouble(),
      acquiredCoinQty = totalQty.toDouble(),
      entryFeeAndTaxPaid = BigDecimal.valueOf(existing.entryFeeAndTaxPaid.coerceAtLeast(0.0))
        .add(realFeeQuoteOf(trade), MathContext.DECIMAL128).toDouble(),
      lastEntryPrice = priceBd.toDouble(),
    )
    return currentPositions.map { if (it.id == existing.id) updated else it }
  }

  private fun adoptSellIntoPositions(
    currentPositions: List<OpenPosition>,
    existing: OpenPosition?,
    trade: ExternalTradeRecord,
    dustThreshold: ExternalTradeDustThreshold,
  ): List<OpenPosition> {
    if (existing == null) return currentPositions
    val qtyOld = BigDecimal.valueOf(existing.acquiredCoinQty)
    val avgOld = BigDecimal.valueOf(existing.entryPrice)
    val sold = trade.grossBaseQty.max(ZERO)
    val remaining = qtyOld.subtract(sold, MathContext.DECIMAL128).max(ZERO)
    val remainingNotional = remaining.multiply(avgOld, MathContext.DECIMAL128)
    val isDust = remaining > ZERO && (
      (dustThreshold.stepSize > ZERO && remaining < dustThreshold.stepSize) ||
        (dustThreshold.minNotional > ZERO && remainingNotional < dustThreshold.minNotional)
      )
    if (remaining <= ZERO || isDust) {
      return currentPositions.filterNot { it.id == existing.id }
    }
    val ratio = remaining.divide(qtyOld, MathContext.DECIMAL128)
    val updated = existing.copy(
      acquiredCoinQty = remaining.toDouble(),
      capitalAllocated = BigDecimal.valueOf(existing.capitalAllocated.coerceAtLeast(0.0))
        .multiply(ratio, MathContext.DECIMAL128).toDouble(),
      entryFeeAndTaxPaid = BigDecimal.valueOf(existing.entryFeeAndTaxPaid.coerceAtLeast(0.0))
        .multiply(ratio, MathContext.DECIMAL128).toDouble(),
    )
    return currentPositions.map { if (it.id == existing.id) updated else it }
  }

  fun previewExternalAdoption(
    currentState: BotState,
    trade: ExternalTradeRecord,
    dustThreshold: ExternalTradeDustThreshold = ExternalTradeDustThreshold(),
  ): ExternalAdoptionPreview? {
    if (!isAdoptable(trade)) return null
    val canonical = toCanonicalPair(trade.pair, trade.exchange)
    val existing = activeLivePositionFor(currentState.openPositions, trade.exchange, canonical)
    val afterPositions = adoptIntoPositions(currentState.openPositions, trade, dustThreshold)
    val after = existing?.let { before ->
      afterPositions.firstOrNull { it.id == before.id }
    } ?: afterPositions.firstOrNull { pos ->
      pos.exchange == trade.exchange &&
        toCanonicalPair(pos.pair, trade.exchange) == canonical &&
        pos.clientOrderId == trade.tradeId.trim()
    }
    return ExternalAdoptionPreview(
      positionFound = existing != null,
      isBuy = trade.isBuy,
      qtyBefore = existing?.let { BigDecimal.valueOf(it.acquiredCoinQty) } ?: ZERO,
      qtyAfter = after?.let { BigDecimal.valueOf(it.acquiredCoinQty) } ?: ZERO,
      avgBefore = existing?.let { BigDecimal.valueOf(it.entryPrice) } ?: ZERO,
      avgAfter = after?.let { BigDecimal.valueOf(it.entryPrice) } ?: ZERO,
      minProfitableExitBefore = existing?.minProfitableExitPrice ?: 0.0,
      minProfitableExitAfter = after?.minProfitableExitPrice ?: 0.0,
      positionWillClose = existing != null && after == null,
    )
  }

  /**
   * Adopt [trade] into [currentState]: merge/create/reduce the live position,
   * consume the trade id (rolling cap 500/pair), drop it from detections, and
   * advance the sync watermark. Invalid/duplicate trades are a strict no-op.
   */
  fun adoptExternalTrade(
    currentState: BotState,
    trade: ExternalTradeRecord,
    dustThreshold: ExternalTradeDustThreshold = ExternalTradeDustThreshold(),
  ): BotState {
    if (!isAdoptable(trade)) return currentState
    val canonical = toCanonicalPair(trade.pair, trade.exchange)
    val key = storageKey(trade.exchange, canonical)
    val adoptedIds = currentState.adoptedExternalTradeIdsByKey[key].orEmpty()
    if (trade.tradeId.trim() in adoptedIds) return currentState
    val newPositions = adoptIntoPositions(currentState.openPositions, trade, dustThreshold)
    return consumeDetectedTrade(currentState, trade, canonical, key, ignoreExternalTrade(trade.tradeId, adoptedIds))
      .copy(openPositions = newPositions)
  }

  /** Pure rolling-cap append: newest [MAX_ADOPTED_EXTERNAL_TRADE_IDS_PER_PAIR] ids win. */
  fun ignoreExternalTrade(tradeId: String, currentAdoptedIds: List<String>): List<String> {
    val id = tradeId.trim()
    if (id.isEmpty()) return capNewestIds(currentAdoptedIds)
    return capNewestIds(currentAdoptedIds + id)
  }

  /** Ignore [trade] at state level: cap-append its id, drop the detection, advance the watermark. Positions untouched. */
  fun applyIgnoreExternalTrade(currentState: BotState, trade: ExternalTradeRecord): BotState {
    if (trade.tradeId.isBlank()) return currentState
    val canonical = toCanonicalPair(trade.pair, trade.exchange)
    val key = storageKey(trade.exchange, canonical)
    val adoptedIds = currentState.adoptedExternalTradeIdsByKey[key].orEmpty()
    return consumeDetectedTrade(currentState, trade, canonical, key, ignoreExternalTrade(trade.tradeId, adoptedIds))
  }

  private fun consumeDetectedTrade(
    state: BotState,
    trade: ExternalTradeRecord,
    canonical: String,
    key: String,
    newAdoptedIds: List<String>,
  ): BotState {
    val remainingDetected = state.detectedExternalTrades.filterNot { detected ->
      detected.exchange == trade.exchange &&
        toCanonicalPair(detected.pair, detected.exchange) == canonical &&
        detected.tradeId.trim() == trade.tradeId.trim()
    }
    val previousTs = state.lastSyncedTradeTimeMsByKey[key] ?: 0L
    val watermarks = if (trade.timestampMs > previousTs) {
      state.lastSyncedTradeTimeMsByKey + (key to trade.timestampMs)
    } else {
      state.lastSyncedTradeTimeMsByKey
    }
    return state.copy(
      adoptedExternalTradeIdsByKey = state.adoptedExternalTradeIdsByKey + (key to newAdoptedIds),
      detectedExternalTrades = remainingDetected,
      lastSyncedTradeTimeMsByKey = watermarks,
    )
  }

  internal fun normalizeFill(
    exchange: Exchange,
    pair: String,
    side: String,
    price: BigDecimal,
    grossBaseQty: BigDecimal,
    feeAmount: BigDecimal,
    feeAsset: String,
    timestampMs: Long,
    orderId: String,
    tradeId: String,
  ): ExternalTradeRecord {
    val canonical = toCanonicalPair(pair, exchange)
    val base = canonical.substringBefore("/").uppercase(Locale.US)
    val quote = canonical.substringAfter("/", exchange.quoteCurrency).uppercase(Locale.US)
    val asset = feeAsset.trim().uppercase(Locale.US)
    val fee = feeAmount.max(ZERO)
    val feeInBase = asset == base
    val feeInQuote = asset == quote || (asset.isBlank() && side.equals("SELL", ignoreCase = true) && exchange == Exchange.INDODAX)
    val feeBase = if (feeInBase) fee else ZERO
    val feeQuote = when {
      feeInQuote -> fee
      feeInBase -> ZERO
      asset.isNotBlank() -> fee
      else -> ZERO
    }
    val netBase = if (side.equals("BUY", ignoreCase = true) && feeInBase) {
      grossBaseQty.subtract(feeBase).max(ZERO)
    } else {
      grossBaseQty
    }
    val feeCurrency = when {
      asset.isNotBlank() -> asset
      feeInBase -> base
      feeInQuote -> quote
      else -> ""
    }
    return ExternalTradeRecord(
      exchange = exchange,
      pair = canonical,
      side = if (side.equals("SELL", ignoreCase = true)) "SELL" else "BUY",
      price = price,
      grossBaseQty = grossBaseQty,
      netBaseQty = netBase,
      feeBase = feeBase,
      feeQuote = feeQuote,
      feeCurrency = feeCurrency,
      timestampMs = timestampMs,
      orderId = orderId.trim(),
      tradeId = tradeId.trim(),
      source = TradeSource.EXTERNAL_EXCHANGE,
    )
  }

  private fun decimalOf(obj: JSONObject, key: String): BigDecimal? {
    if (!obj.has(key) || obj.isNull(key)) return null
    val raw = obj.opt(key)?.toString()?.trim().orEmpty()
    if (raw.isEmpty()) return null
    return raw.toBigDecimalOrNull()?.takeIf { it >= ZERO }
  }

  /** ISO-8601 timestamps (e.g. `2023-11-14T22:13:20Z`) without java.time (minSdk 24). */
  private fun parseIso8601ToEpochMs(text: String): Long {
    if (!text.contains('T')) return 0L
    val normalized = when {
      text.endsWith("Z") -> text.dropLast(1) + "+0000"
      else -> {
        val offset = Regex("([+-]\\d{2}):(\\d{2})$").find(text)
        if (offset != null) {
          text.substring(0, offset.range.first) + offset.groupValues[1] + offset.groupValues[2]
        } else {
          text
        }
      }
    }
    for (pattern in listOf("yyyy-MM-dd'T'HH:mm:ss.SSSZ", "yyyy-MM-dd'T'HH:mm:ssZ")) {
      val parsed = runCatching {
        java.text.SimpleDateFormat(pattern, Locale.US).apply {
          timeZone = java.util.TimeZone.getTimeZone("UTC")
          isLenient = false
        }.parse(normalized)
      }.getOrNull()
      if (parsed != null) return parsed.time
    }
    return 0L
  }

  private fun normalizeEpochMs(raw: Any?): Long {
    val value = when (raw) {
      null, JSONObject.NULL -> return 0L
      is Number -> raw.toLong()
      else -> {
        val text = raw.toString().trim()
        text.toLongOrNull() ?: parseIso8601ToEpochMs(text)
      }
    }
    if (value <= 0L) return 0L
    // Seconds vs millis: Indodax trade_time is unix seconds.
    return if (value < 1_000_000_000_000L) value * 1000L else value
  }
}
