package com.example.data.network

import com.example.model.Exchange
import com.example.model.ExchangePolicyAlert
import com.example.model.ExchangePolicyAnnouncement
import com.example.model.ExchangePolicySnapshot
import com.example.model.PolicyAlertSeverity
import com.example.model.PolicyChangeCategory
import com.example.model.SyncedExchangeFeeSchedule
import com.example.util.CurrencyFormatter
import com.squareup.moshi.JsonReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

data class PolicyDetectionBundle(
  val snapshot: ExchangePolicySnapshot,
  val announcements: List<ExchangePolicyAnnouncement>,
)

class ExchangePolicyDetector(
  private val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .build(),
) {
  suspend fun inspectExchangePolicy(
    exchange: Exchange,
    pair: String,
    syncedFee: SyncedExchangeFeeSchedule?,
  ): PolicyDetectionBundle = withContext(Dispatchers.IO) {
    coroutineScope {
      val now = System.currentTimeMillis()
      val announcementsDef = async { runCatching { fetchAnnouncements(exchange) }.getOrElse { emptyList() } }

      val baseSnapshot = when (exchange) {
        Exchange.BINANCE -> fetchBinancePolicySnapshot(pair, syncedFee, now)
        Exchange.HTX -> fetchHtxPolicySnapshot(pair, syncedFee, now)
        Exchange.INDODAX -> fetchIndodaxPolicySnapshot(pair, syncedFee, now)
      }

      val announcements = announcementsDef.await()
      val topPolicyAnn = announcements.firstOrNull { it.isHighImpactPolicy } ?: announcements.firstOrNull()
      val fullSnapshot = if (topPolicyAnn != null) {
        baseSnapshot.copy(
          latestAnnouncementId = topPolicyAnn.id,
          latestAnnouncementTitle = topPolicyAnn.title,
          latestAnnouncementUrl = topPolicyAnn.url,
        )
      } else {
        baseSnapshot
      }
      PolicyDetectionBundle(snapshot = fullSnapshot, announcements = announcements)
    }
  }

  private fun fetchBinancePolicySnapshot(
    pair: String,
    syncedFee: SyncedExchangeFeeSchedule?,
    nowMillis: Long,
  ): ExchangePolicySnapshot {
    val binanceSym = pair.replace("/", "").uppercase(Locale.US)
    val infoRaw = getBinancePublicBody("/api/v3/exchangeInfo?symbol=$binanceSym")
    val pricesCount = runCatching {
      countBinanceUsdtTickers(getBinancePublicBody("/api/v3/ticker/price"))
    }.getOrDefault(0)

    return parseBinanceExchangeInfoPolicy(
      rawJson = infoRaw,
      pair = pair,
      listedPairsCount = pricesCount,
      syncedFee = syncedFee,
      nowMillis = nowMillis,
    ) ?: throw IOException("Gagal membaca aturan kebijakan Binance untuk $pair")
  }

  private fun fetchHtxPolicySnapshot(
    pair: String,
    syncedFee: SyncedExchangeFeeSchedule?,
    nowMillis: Long,
  ): ExchangePolicySnapshot {
    val symbolsRaw = getBody("https://api.huobi.pro/v1/common/symbols")
    val marketStatusRaw = runCatching { getBody("https://api.huobi.pro/v2/market-status") }.getOrNull()
    return parseHtxSymbolsPolicy(
      symbolsRawJson = symbolsRaw,
      marketStatusRawJson = marketStatusRaw,
      pair = pair,
      syncedFee = syncedFee,
      nowMillis = nowMillis,
    ) ?: throw IOException("Gagal membaca aturan kebijakan HTX untuk $pair")
  }

  private fun fetchIndodaxPolicySnapshot(
    pair: String,
    syncedFee: SyncedExchangeFeeSchedule?,
    nowMillis: Long,
  ): ExchangePolicySnapshot {
    val pairsRaw = getBody("https://indodax.com/api/pairs")
    return parseIndodaxPairsPolicy(
      rawJson = pairsRaw,
      pair = pair,
      syncedFee = syncedFee,
      nowMillis = nowMillis,
    ) ?: throw IOException("Gagal membaca aturan kebijakan Indodax untuk $pair")
  }

  private fun fetchAnnouncements(exchange: Exchange): List<ExchangePolicyAnnouncement> {
    return when (exchange) {
      Exchange.BINANCE -> {
        val url = "https://www.binance.com/bapi/composite/v1/public/cms/article/list/query?type=1&pageNo=1&pageSize=12"
        parseBinanceAnnouncementsJson(getBody(url))
      }
      Exchange.HTX -> {
        val url = "https://www.htx.com/-/x/support/public/getList/v2?language=en-us&page=1&limit=10&oneLevelId=360000031902"
        parseHtxAnnouncementsJson(getBody(url))
      }
      Exchange.INDODAX -> {
        val url = "https://blog.indodax.com/wp-json/wp/v2/posts?per_page=8&_fields=id,date,link,title"
        parseIndodaxBlogAnnouncementsJson(getBody(url))
      }
    }
  }

  private fun getBinancePublicBody(path: String): String {
    var lastError: IOException? = null
    for (host in LiveExchangeDataSource.BINANCE_HOSTS) {
      try {
        return getBody("$host$path")
      } catch (e: IOException) {
        lastError = e
      }
    }
    throw lastError ?: IOException("Server Binance tidak dapat dijangkau")
  }

  private fun getBody(url: String): String {
    val req = Request.Builder()
      .url(url)
      .header("User-Agent", "QuantumPro-Android/1.0")
      .header("Accept", "application/json")
      .build()
    var attempt = 0
    var backoffMs = 400L
    var lastException: IOException? = null
    val maxAttempts = 3
    while (attempt < maxAttempts) {
      try {
        client.newCall(req).execute().use { resp ->
          val retryable = resp.code == 429 || resp.code == 418 || resp.code in listOf(502, 503, 504)
          if (retryable && attempt < maxAttempts - 1) {
            val retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull()
            val sleepMs = if (retryAfterSec != null && retryAfterSec > 0L) {
              (retryAfterSec * 1000L).coerceIn(250L, 4000L)
            } else {
              backoffMs
            }
            Thread.sleep(sleepMs)
            backoffMs = (backoffMs * 2L).coerceAtMost(3500L)
          } else {
            if (!resp.isSuccessful) {
              throw IOException("HTTP ${resp.code} dari $url")
            }
            return resp.body?.string()?.takeIf { it.isNotBlank() }
              ?: throw IOException("Respons kosong dari $url")
          }
        }
      } catch (io: IOException) {
        lastException = io
        if (attempt >= maxAttempts - 1) throw io
        Thread.sleep(backoffMs)
        backoffMs = (backoffMs * 2L).coerceAtMost(3500L)
      } catch (ie: InterruptedException) {
        Thread.currentThread().interrupt()
        throw IOException("Request dibatalkan", ie)
      }
      attempt++
    }
    throw lastException ?: IOException("Gagal melakukan request ke $url")
  }

  companion object {
    private val POLICY_KEYWORDS = listOf(
      "fee", "biaya", "commission", "tax", "pajak", "ppn", "pph",
      "delist", "remove", "cease", "suspend", "halt", "maintenance",
      "upgrade", "peraturan", "aturan", "policy", "kebijakan", "api",
      "tick size", "lot size", "min order", "listing", "rebrand", "migration",
    )

    fun isHighImpactPolicyTitle(title: String): Boolean {
      val lower = title.lowercase(Locale.US)
      return POLICY_KEYWORDS.any { lower.contains(it) }
    }

    fun detectPolicyChanges(
      previous: ExchangePolicySnapshot?,
      current: ExchangePolicySnapshot,
      nowMillis: Long = System.currentTimeMillis(),
    ): List<ExchangePolicyAlert> {
      val alerts = mutableListOf<ExchangePolicyAlert>()
      val ex = current.exchange

      // 1. Always alert if active market/pair is currently halted/suspended/disabled
      if (current.isSuspendedOrMaintenance || !current.isSpotTradingAllowed) {
        val shouldEmitImmediate = previous == null ||
          !previous.pair.equals(current.pair, ignoreCase = true) ||
          previous.isSuspendedOrMaintenance != current.isSuspendedOrMaintenance ||
          previous.isSpotTradingAllowed != current.isSpotTradingAllowed ||
          previous.pairStatus != current.pairStatus
        if (shouldEmitImmediate) {
          alerts += ExchangePolicyAlert(
            id = "pol-${ex.id}-status-${current.pair}-$nowMillis",
            exchange = ex,
            pair = current.pair,
            category = PolicyChangeCategory.PAIR_STATUS_OR_MAINTENANCE,
            severity = PolicyAlertSeverity.CRITICAL,
            titleId = "${ex.displayName}: ${current.pair} Suspend / Maintenance",
            detailId = "Status perdagangan Spot untuk ${current.pair} sedang ${current.pairStatus}. Bot otomatis menunda order baru demi keamanan.",
            previousValue = previous?.pairStatus ?: "ONLINE",
            newValue = current.pairStatus,
            detectedAtMillis = nowMillis,
          )
        }
      } else if (previous != null &&
        previous.pair.equals(current.pair, ignoreCase = true) &&
        (previous.isSuspendedOrMaintenance || !previous.isSpotTradingAllowed || previous.pairStatus != current.pairStatus)
      ) {
        alerts += ExchangePolicyAlert(
          id = "pol-${ex.id}-resumed-${current.pair}-$nowMillis",
          exchange = ex,
          pair = current.pair,
          category = PolicyChangeCategory.PAIR_STATUS_OR_MAINTENANCE,
          severity = PolicyAlertSeverity.INFO,
          titleId = "${ex.displayName}: Status ${current.pair} Kembali Aktif",
          detailId = "Perubahan status perdagangan Spot ${current.pair} terdeteksi menjadi ${current.pairStatus}.",
          previousValue = previous.pairStatus,
          newValue = current.pairStatus,
          detectedAtMillis = nowMillis,
        )
      }

      if (previous != null) {
        // 2. Fee Buy / Sell / Maker changes (compare across same exchange even if pair changed, or pair-specific)
        val samePair = previous.pair.equals(current.pair, ignoreCase = true)
        val takerBuyChanged = abs(previous.takerBuyFeePct - current.takerBuyFeePct) >= 0.005
        val takerSellChanged = abs(previous.takerSellFeePct - current.takerSellFeePct) >= 0.005
        val makerChanged = abs(previous.makerBuyFeePct - current.makerBuyFeePct) >= 0.005 ||
          abs(previous.makerSellFeePct - current.makerSellFeePct) >= 0.005
        if (samePair && (takerBuyChanged || takerSellChanged || makerChanged)) {
          val feeIncreased = current.takerBuyFeePct > previous.takerBuyFeePct ||
            current.takerSellFeePct > previous.takerSellFeePct
          alerts += ExchangePolicyAlert(
            id = "pol-${ex.id}-fee-$nowMillis",
            exchange = ex,
            pair = current.pair,
            category = PolicyChangeCategory.FEE_OR_TAX,
            severity = if (feeIncreased) PolicyAlertSeverity.WARNING else PolicyAlertSeverity.INFO,
            titleId = "${ex.displayName}: Perubahan Biaya Buy/Sell Terdeteksi",
            detailId = "Struktur biaya ${current.pair} berubah. Kalkulator Break-Even & Target TP bot otomatis disesuaikan.",
            previousValue = "Beli ${CurrencyFormatter.formatDecimal(previous.takerBuyFeePct, 2)}% / Jual ${CurrencyFormatter.formatDecimal(previous.takerSellFeePct, 2)}%",
            newValue = "Beli ${CurrencyFormatter.formatDecimal(current.takerBuyFeePct, 2)}% / Jual ${CurrencyFormatter.formatDecimal(current.takerSellFeePct, 2)}%",
            detectedAtMillis = nowMillis,
          )
        }

        // 3. Minimum Order Nominal Rule Change (for same pair)
        if (samePair && previous.minOrderQuote > 0.0 && current.minOrderQuote > 0.0 &&
          abs(previous.minOrderQuote - current.minOrderQuote) / previous.minOrderQuote > 0.01
        ) {
          val quote = ex.quoteCurrencyForPair(current.pair)
          alerts += ExchangePolicyAlert(
            id = "pol-${ex.id}-minorder-$nowMillis",
            exchange = ex,
            pair = current.pair,
            category = PolicyChangeCategory.ORDER_LIMIT_OR_PRECISION,
            severity = PolicyAlertSeverity.WARNING,
            titleId = "${ex.displayName}: Batas Minimal Order Berubah",
            detailId = "Batas modal minimal order Spot pada ${current.pair} mengalami pembaruan aturan exchange.",
            previousValue = CurrencyFormatter.formatPrice(previous.minOrderQuote, quote),
            newValue = CurrencyFormatter.formatPrice(current.minOrderQuote, quote),
            detectedAtMillis = nowMillis,
          )
        }

        // 4. Listing / Delisting Count Change across the Exchange
        if (previous.listedPairsCount > 0 && current.listedPairsCount > 0 &&
          previous.listedPairsCount != current.listedPairsCount
        ) {
          val diff = current.listedPairsCount - previous.listedPairsCount
          val isDelist = diff < 0
          alerts += ExchangePolicyAlert(
            id = "pol-${ex.id}-pairs-$nowMillis",
            exchange = ex,
            pair = if (isDelist) "DELISTING (${abs(diff)})" else "LISTING (+$diff)",
            category = PolicyChangeCategory.LISTING_OR_DELISTING,
            severity = if (isDelist) PolicyAlertSeverity.WARNING else PolicyAlertSeverity.INFO,
            titleId = if (isDelist) {
              "${ex.displayName}: ${abs(diff)} Pair Dihapus / Delisting"
            } else {
              "${ex.displayName}: +$diff Pair Baru Terdaftar (Listing)"
            },
            detailId = "Total pair aktif di ${ex.displayName} berubah dari ${previous.listedPairsCount} menjadi ${current.listedPairsCount} pair.",
            previousValue = "${previous.listedPairsCount} pair",
            newValue = "${current.listedPairsCount} pair",
            detectedAtMillis = nowMillis,
          )
        }

        // 5. New Official Exchange Announcement
        if (current.latestAnnouncementId.isNotBlank() &&
          current.latestAnnouncementId != previous.latestAnnouncementId &&
          current.latestAnnouncementTitle.isNotBlank()
        ) {
          val highImpact = isHighImpactPolicyTitle(current.latestAnnouncementTitle)
          alerts += ExchangePolicyAlert(
            id = "pol-${ex.id}-ann-${current.latestAnnouncementId}",
            exchange = ex,
            pair = "KEBIJAKAN RESMI",
            category = PolicyChangeCategory.OFFICIAL_ANNOUNCEMENT,
            severity = if (highImpact) PolicyAlertSeverity.WARNING else PolicyAlertSeverity.INFO,
            titleId = "Pengumuman Baru ${ex.displayName}",
            detailId = current.latestAnnouncementTitle,
            previousValue = previous.latestAnnouncementTitle.take(40).ifBlank { "-" },
            newValue = if (highImpact) "PENTING" else "BARU",
            detectedAtMillis = nowMillis,
            sourceUrl = current.latestAnnouncementUrl,
          )
        }
      }

      return alerts
    }

    fun parseBinanceExchangeInfoPolicy(
      rawJson: String,
      pair: String,
      listedPairsCount: Int,
      syncedFee: SyncedExchangeFeeSchedule?,
      nowMillis: Long = System.currentTimeMillis(),
    ): ExchangePolicySnapshot? {
      return runCatching {
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        var status = "TRADING"
        var spotAllowed = true
        var minNotional = 10.0
        var minQty = 0.0
        var foundSymbol = false

        reader.beginObject()
        while (reader.hasNext()) {
          if (reader.nextName() == "symbols" && reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
            reader.beginArray()
            while (reader.hasNext()) {
              if (!foundSymbol && reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                foundSymbol = true
                reader.beginObject()
                while (reader.hasNext()) {
                  when (reader.nextName()) {
                    "status" -> status = readStringOrSkip(reader) ?: status
                    "isSpotTradingAllowed" -> {
                      if (reader.peek() == JsonReader.Token.BOOLEAN) {
                        spotAllowed = reader.nextBoolean()
                      } else {
                        reader.skipValue()
                      }
                    }
                    "filters" -> {
                      if (reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                        reader.beginArray()
                        while (reader.hasNext()) {
                          if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                            val f = readFlatObject(reader)
                            when (f["filterType"]) {
                              "NOTIONAL", "MIN_NOTIONAL" -> {
                                f["minNotional"]?.toDoubleOrNull()?.let { minNotional = it }
                              }
                              "LOT_SIZE" -> {
                                f["minQty"]?.toDoubleOrNull()?.let { minQty = it }
                              }
                            }
                          } else {
                            reader.skipValue()
                          }
                        }
                        reader.endArray()
                      } else {
                        reader.skipValue()
                      }
                    }
                    else -> reader.skipValue()
                  }
                }
                reader.endObject()
              } else {
                reader.skipValue()
              }
            }
            reader.endArray()
          } else {
            reader.skipValue()
          }
        }
        reader.endObject()

        if (!foundSymbol) return null
        val isHalted = !status.equals("TRADING", ignoreCase = true) || !spotAllowed
        ExchangePolicySnapshot(
          exchange = Exchange.BINANCE,
          pair = pair,
          pairStatus = status.uppercase(Locale.US),
          isSpotTradingAllowed = spotAllowed,
          isSuspendedOrMaintenance = isHalted,
          minOrderQuote = minNotional,
          minOrderCoin = minQty,
          takerBuyFeePct = syncedFee?.takerBuyFeePct ?: Exchange.BINANCE.defaultTakerFeePct,
          takerSellFeePct = syncedFee?.takerSellFeePct ?: Exchange.BINANCE.defaultTakerFeePct,
          makerBuyFeePct = syncedFee?.makerBuyFeePct ?: Exchange.BINANCE.defaultMakerFeePct,
          makerSellFeePct = syncedFee?.makerSellFeePct ?: Exchange.BINANCE.defaultMakerFeePct,
          listedPairsCount = listedPairsCount,
          checkedAtMillis = nowMillis,
        )
      }.getOrNull()
    }

    fun parseHtxSymbolsPolicy(
      symbolsRawJson: String,
      marketStatusRawJson: String?,
      pair: String,
      syncedFee: SyncedExchangeFeeSchedule?,
      nowMillis: Long = System.currentTimeMillis(),
    ): ExchangePolicySnapshot? {
      return runCatching {
        val targetSym = pair.replace("/", "").lowercase(Locale.US)
        var onlineCount = 0
        var matchedRow: Map<String, String>? = null

        val reader = JsonReader.of(Buffer().writeUtf8(symbolsRawJson))
        reader.beginObject()
        while (reader.hasNext()) {
          if (reader.nextName() == "data" && reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
            reader.beginArray()
            while (reader.hasNext()) {
              if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                val row = readFlatObject(reader)
                val sym = row["symbol"]?.lowercase(Locale.US).orEmpty()
                val state = row["state"]?.lowercase(Locale.US).orEmpty()
                val quote = row["quote-currency"]?.lowercase(Locale.US).orEmpty()
                if (state == "online" && quote == "usdt") {
                  onlineCount++
                }
                if (matchedRow == null && sym == targetSym) {
                  matchedRow = row
                }
              } else {
                reader.skipValue()
              }
            }
            reader.endArray()
          } else {
            reader.skipValue()
          }
        }
        reader.endObject()

        val row = matchedRow ?: return null
        val pairState = row["state"]?.uppercase(Locale.US) ?: "ONLINE"
        val apiTrading = row["api-trading"] ?: "enabled"
        val minOrderQuote = row["min-order-value"]?.toDoubleOrNull() ?: 5.0
        val minOrderCoin = row["limit-order-min-order-amt"]?.toDoubleOrNull() ?: 0.0

        val marketHalted = marketStatusRawJson?.let { raw ->
          runCatching {
            val msReader = JsonReader.of(Buffer().writeUtf8(raw))
            var statusInt = 1
            msReader.beginObject()
            while (msReader.hasNext()) {
              if (msReader.nextName() == "data" && msReader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                val d = readFlatObject(msReader)
                statusInt = d["marketStatus"]?.toIntOrNull() ?: 1
              } else {
                msReader.skipValue()
              }
            }
            msReader.endObject()
            statusInt != 1
          }.getOrDefault(false)
        } ?: false

        val apiEnabled = apiTrading.equals("enabled", ignoreCase = true)
        val suspended = marketHalted || !pairState.equals("ONLINE", ignoreCase = true) || !apiEnabled
        val displayStatus = when {
          marketHalted -> "SYSTEM MAINTENANCE"
          !apiEnabled -> "API TRADING DISABLED"
          else -> pairState
        }

        ExchangePolicySnapshot(
          exchange = Exchange.HTX,
          pair = pair,
          pairStatus = displayStatus,
          isSpotTradingAllowed = !suspended,
          isSuspendedOrMaintenance = suspended,
          minOrderQuote = minOrderQuote,
          minOrderCoin = minOrderCoin,
          takerBuyFeePct = syncedFee?.takerBuyFeePct ?: Exchange.HTX.defaultTakerFeePct,
          takerSellFeePct = syncedFee?.takerSellFeePct ?: Exchange.HTX.defaultTakerFeePct,
          makerBuyFeePct = syncedFee?.makerBuyFeePct ?: Exchange.HTX.defaultMakerFeePct,
          makerSellFeePct = syncedFee?.makerSellFeePct ?: Exchange.HTX.defaultMakerFeePct,
          listedPairsCount = onlineCount,
          checkedAtMillis = nowMillis,
        )
      }.getOrNull()
    }

    fun parseIndodaxPairsPolicy(
      rawJson: String,
      pair: String,
      syncedFee: SyncedExchangeFeeSchedule?,
      nowMillis: Long = System.currentTimeMillis(),
    ): ExchangePolicySnapshot? {
      return runCatching {
        val parts = pair.split("/")
        val wantedBase = parts.getOrNull(0)?.trim()?.lowercase(Locale.US).orEmpty()
        val wantedQuote = parts.getOrNull(1)?.trim()?.lowercase(Locale.US).orEmpty().ifBlank { "idr" }
        val compactTarget = "$wantedBase$wantedQuote"

        var totalPairs = 0
        var matchedRow: Map<String, String>? = null
        var fallbackRow: Map<String, String>? = null

        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        reader.beginArray()
        while (reader.hasNext()) {
          if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) {
            reader.skipValue()
            continue
          }
          val row = readFlatObject(reader)
          val traded = row["traded_currency"]?.lowercase(Locale.US).orEmpty()
          val base = row["base_currency"]?.lowercase(Locale.US).orEmpty()
          if (base == "idr" || base == "usdt") {
            totalPairs++
          }
          val id = row["id"]?.lowercase(Locale.US).orEmpty()
          val sym = row["symbol"]?.lowercase(Locale.US).orEmpty()
          if (matchedRow == null &&
            ((traded == wantedBase && base == wantedQuote) || id == compactTarget || sym == compactTarget)
          ) {
            matchedRow = row
          } else if (fallbackRow == null && traded == "btc" && base == "idr") {
            fallbackRow = row
          }
        }
        reader.endArray()

        val target = matchedRow ?: fallbackRow ?: return null
        val isMaint = target["is_maintenance"] == "1" || target["is_maintenance"].equals("true", ignoreCase = true)
        val isSusp = target["is_market_suspended"] == "1" || target["is_market_suspended"].equals("true", ignoreCase = true)
        val minQuote = target["trade_min_base_currency"]?.toDoubleOrNull() ?: 10_000.0
        val minCoin = target["trade_min_traded_currency"]?.toDoubleOrNull() ?: 0.0

        val proDefault = Exchange.defaultIndodaxProSchedule(pair = pair)
        val takerBuy = target["trade_fee_percent_taker_buy"]?.toDoubleOrNull()
          ?: target["trade_fee_percent_taker"]?.toDoubleOrNull()
          ?: syncedFee?.takerBuyFeePct
          ?: proDefault.takerBuyFeePct
        val takerSell = target["trade_fee_percent_taker_sell"]?.toDoubleOrNull()
          ?: target["trade_fee_percent_taker"]?.toDoubleOrNull()
          ?: syncedFee?.takerSellFeePct
          ?: proDefault.takerSellFeePct
        val makerBuy = target["trade_fee_percent_maker_buy"]?.toDoubleOrNull()
          ?: syncedFee?.makerBuyFeePct
          ?: proDefault.makerBuyFeePct
        val makerSell = target["trade_fee_percent_maker_sell"]?.toDoubleOrNull()
          ?: syncedFee?.makerSellFeePct
          ?: proDefault.makerSellFeePct

        val statusLabel = when {
          isSusp -> "SUSPENDED"
          isMaint -> "MAINTENANCE"
          else -> "ONLINE"
        }

        ExchangePolicySnapshot(
          exchange = Exchange.INDODAX,
          pair = pair,
          pairStatus = statusLabel,
          isSpotTradingAllowed = !isSusp && !isMaint,
          isSuspendedOrMaintenance = isSusp || isMaint,
          minOrderQuote = minQuote,
          minOrderCoin = minCoin,
          takerBuyFeePct = takerBuy,
          takerSellFeePct = takerSell,
          makerBuyFeePct = makerBuy,
          makerSellFeePct = makerSell,
          listedPairsCount = totalPairs,
          checkedAtMillis = nowMillis,
        )
      }.getOrNull()
    }

    fun parseBinanceAnnouncementsJson(rawJson: String): List<ExchangePolicyAnnouncement> {
      return runCatching {
        val list = mutableListOf<ExchangePolicyAnnouncement>()
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        reader.beginObject()
        while (reader.hasNext()) {
          if (reader.nextName() == "data" && reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
            reader.beginObject()
            while (reader.hasNext()) {
              if (reader.nextName() == "catalogs" && reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                reader.beginArray()
                while (reader.hasNext()) {
                  if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                    reader.beginObject()
                    while (reader.hasNext()) {
                      if (reader.nextName() == "articles" && reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                        reader.beginArray()
                        while (reader.hasNext()) {
                          if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                            val art = readFlatObject(reader)
                            val id = art["id"] ?: art["code"].orEmpty()
                            val title = art["title"].orEmpty().trim()
                            val code = art["code"].orEmpty()
                            if (id.isNotBlank() && title.isNotBlank()) {
                              list += ExchangePolicyAnnouncement(
                                id = id,
                                exchange = Exchange.BINANCE,
                                title = title,
                                url = if (code.isNotBlank()) "https://www.binance.com/en/support/announcement/$code" else "",
                                isHighImpactPolicy = isHighImpactPolicyTitle(title),
                              )
                            }
                          } else {
                            reader.skipValue()
                          }
                        }
                        reader.endArray()
                      } else {
                        reader.skipValue()
                      }
                    }
                    reader.endObject()
                  } else {
                    reader.skipValue()
                  }
                }
                reader.endArray()
              } else {
                reader.skipValue()
              }
            }
            reader.endObject()
          } else {
            reader.skipValue()
          }
        }
        reader.endObject()
        list.take(8)
      }.getOrElse { emptyList() }
    }

    fun parseHtxAnnouncementsJson(rawJson: String): List<ExchangePolicyAnnouncement> {
      return runCatching {
        val list = mutableListOf<ExchangePolicyAnnouncement>()
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        reader.beginObject()
        while (reader.hasNext()) {
          if (reader.nextName() == "data" && reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
            reader.beginObject()
            while (reader.hasNext()) {
              if (reader.nextName() == "items" && reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                reader.beginArray()
                while (reader.hasNext()) {
                  if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                    val item = readFlatObject(reader)
                    val id = item["id"].orEmpty()
                    val title = item["title"].orEmpty().trim()
                    if (id.isNotBlank() && title.isNotBlank()) {
                      list += ExchangePolicyAnnouncement(
                        id = id,
                        exchange = Exchange.HTX,
                        title = title,
                        url = "https://www.htx.com/support/en-us/detail/$id",
                        isHighImpactPolicy = isHighImpactPolicyTitle(title),
                      )
                    }
                  } else {
                    reader.skipValue()
                  }
                }
                reader.endArray()
              } else {
                reader.skipValue()
              }
            }
            reader.endObject()
          } else {
            reader.skipValue()
          }
        }
        reader.endObject()
        list.take(8)
      }.getOrElse { emptyList() }
    }

    fun parseIndodaxBlogAnnouncementsJson(rawJson: String): List<ExchangePolicyAnnouncement> {
      return runCatching {
        val list = mutableListOf<ExchangePolicyAnnouncement>()
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        reader.beginArray()
        while (reader.hasNext()) {
          if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) {
            reader.skipValue()
            continue
          }
          var id = ""
          var link = ""
          var title = ""
          var date = ""
          reader.beginObject()
          while (reader.hasNext()) {
            when (reader.nextName()) {
              "id" -> id = readStringOrSkip(reader).orEmpty()
              "link" -> link = readStringOrSkip(reader).orEmpty()
              "date" -> date = readStringOrSkip(reader).orEmpty().take(10)
              "title" -> {
                if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                  val tObj = readFlatObject(reader)
                  title = cleanHtmlEntities(tObj["rendered"].orEmpty())
                } else {
                  title = cleanHtmlEntities(readStringOrSkip(reader).orEmpty())
                }
              }
              else -> reader.skipValue()
            }
          }
          reader.endObject()
          if (id.isNotBlank() && title.isNotBlank()) {
            list += ExchangePolicyAnnouncement(
              id = id,
              exchange = Exchange.INDODAX,
              title = title,
              url = link,
              publishedLabel = date,
              isHighImpactPolicy = isHighImpactPolicyTitle(title),
            )
          }
        }
        reader.endArray()
        list.take(8)
      }.getOrElse { emptyList() }
    }

    private fun countBinanceUsdtTickers(rawJson: String): Int {
      var count = 0
      val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
      reader.beginArray()
      while (reader.hasNext()) {
        if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
          val obj = readFlatObject(reader)
          val sym = obj["symbol"].orEmpty()
          if (sym.endsWith("USDT") && sym.length > 4) count++
        } else {
          reader.skipValue()
        }
      }
      reader.endArray()
      return count
    }

    private fun readStringOrSkip(reader: JsonReader): String? {
      return when (reader.peek()) {
        JsonReader.Token.STRING, JsonReader.Token.NUMBER -> reader.nextString()
        JsonReader.Token.BOOLEAN -> reader.nextBoolean().toString()
        else -> {
          reader.skipValue()
          null
        }
      }
    }

    private fun readFlatObject(reader: JsonReader): Map<String, String> {
      val map = LinkedHashMap<String, String>()
      reader.beginObject()
      while (reader.hasNext()) {
        val key = reader.nextName()
        when (reader.peek()) {
          JsonReader.Token.STRING, JsonReader.Token.NUMBER -> map[key] = reader.nextString()
          JsonReader.Token.BOOLEAN -> map[key] = reader.nextBoolean().toString()
          else -> reader.skipValue()
        }
      }
      reader.endObject()
      return map
    }

    private fun cleanHtmlEntities(raw: String): String {
      return raw
        .replace("&amp;", "&")
        .replace("&#8211;", "-")
        .replace("&#8212;", "-")
        .replace("&#8217;", "'")
        .replace("&#8220;", "\"")
        .replace("&#8221;", "\"")
        .replace("&quot;", "\"")
        .replace(Regex("<[^>]+>"), "")
        .trim()
    }
  }
}
