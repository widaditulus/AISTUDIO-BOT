package com.example.data.network

import android.util.Base64
import com.example.data.local.ExchangeApiCredentials
import com.example.data.bot.ExternalTradeHistoryFetchResult
import com.example.data.bot.ExternalTradeHistorySync
import com.example.data.bot.IndodaxMarketOrderGuard
import com.example.data.bot.LiveRefPricePolicy
import com.example.data.bot.MakerFirstOrderRouter
import com.example.data.bot.SellQtyPolicy
import com.example.model.BotExecutionMode
import com.example.model.Exchange
import com.example.model.PermissionVerification
import com.example.model.LiveApiConnectionStatus
import com.example.model.SpotAssetHolding
import com.example.model.SyncedExchangeFeeSchedule
import com.squareup.moshi.JsonReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.Buffer
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow
import kotlin.math.roundToInt

enum class AllowedTradeOnlyAction {
  CHECK_API_PERMISSIONS,
  READ_SPOT_BALANCE,
  READ_TRADE_HISTORY,
  PLACE_SPOT_BUY_ORDER,
  PLACE_SPOT_SELL_ORDER,
  CANCEL_SPOT_ORDER,
}

data class LiveOrderExecutionResult(
  val exchange: Exchange,
  val pair: String,
  val side: String, // BUY or SELL
  val orderId: String,
  val executedPrice: Double,
  val executedCoinQty: Double,
  val quoteTotal: Double,
  val estimatedFee: Double,
  val estimatedTax: Double,
  val orderStatus: String = "FILLED",
  val isPartialFill: Boolean = false,
  val clientOrderId: String = "",
  /** Qty/quote still resting in the orderbook after a partial fill. */
  val remainingOpenQty: Double = 0.0,
  /** Actual exchange flag; conservative false (taker) when unavailable. */
  val isMaker: Boolean = false,
)

/** The exchange response cannot prove a valid fill; never fall back to "assume filled". */
class InvalidOrderExecutionException(
  message: String,
  cause: Throwable? = null,
) : Exception(message, cause)

/** Exchange explicitly confirmed no fill (e.g. EXPIRED/CANCELED with executedQty=0). */
class DefinitiveNoFillException(message: String) : IllegalStateException(message)

/**
 * SSOT classification AFTER the exchange accepted the request
 * (HTTP 2xx / success=1 / status=ok): unreadable or unproven fill is ambiguous,
 * never a plain rejection. A definitive no-fill stays definitive.
 */
internal inline fun <T> parseAcceptedOrderOrAmbiguous(
  exchange: Exchange,
  pair: String,
  clientOrderId: String,
  block: () -> T,
): T = try {
  block()
} catch (noFill: DefinitiveNoFillException) {
  // Exchange explicitly proved no fill: this is NOT ambiguous.
  throw noFill
} catch (parseErr: InvalidOrderExecutionException) {
  throw AmbiguousOrderException(exchange, pair, clientOrderId, parseErr)
}

/**
 * The order POST had an ambiguous outcome (network drop / HTTP 5xx). It may have
 * reached the exchange: NEVER retry automatically before reconciling by
 * [clientOrderId].
 */
class AmbiguousOrderException(
  val exchange: Exchange,
  val pair: String,
  val clientOrderId: String,
  cause: Throwable? = null,
) : java.io.IOException(
  "Status order $clientOrderId di ${exchange.displayName} ambigu; rekonsiliasi ke bursa sebelum retry.",
  cause,
)

/**
 * A POST order is ambiguous on network failure, 451, 5xx or unknown status.
 * The caller must reconcile by clientOrderId; it must never blindly retry.
 */
fun isAmbiguousOrderOutcome(httpCode: Int?, isNetworkFailure: Boolean): Boolean =
  isNetworkFailure || httpCode == null || httpCode == 451 || httpCode in 500..599

enum class OrderReconcileOutcome { FILLED, NOT_FOUND, UNCERTAIN }

data class OrderReconcileResult(
  val outcome: OrderReconcileOutcome,
  val execution: LiveOrderExecutionResult? = null,
  val message: String = "",
  /** UNCERTAIN lookup/network failures increment the private-API breaker; definitive -2013 does not. */
  val countsAsPrivateApiError: Boolean = outcome == OrderReconcileOutcome.UNCERTAIN,
)

enum class SpotOrderCancelStatus { CANCELED, UNCERTAIN }

/**
 * Result of a private Spot cancel. [UNCERTAIN] is fail-closed: the caller must keep the
 * PendingOrder active and must never submit a replacement order.
 */
data class SpotOrderCancelResult(
  val exchange: Exchange,
  val clientOrderId: String,
  val orderId: String,
  val status: SpotOrderCancelStatus,
  val executedCoinQty: Double = 0.0,
  val executedQuoteAmount: Double = 0.0,
  val remainingOpenQty: Double = 0.0,
  val isMaker: Boolean = false,
  val message: String = "",
) {
  val isCanceled: Boolean get() = status == SpotOrderCancelStatus.CANCELED
}

enum class LimitOrderPlacementOutcome { ACCEPTED, POST_ONLY_REJECTED, REJECTED, AMBIGUOUS }

/** One quantization truth shared by reservation planning and final order submission. */
data class SpotQuantizationRules(
  val tickSize: Double,
  val stepSize: Double,
  val minNotional: Double,
) {
  companion object {
    fun forBinance(tickSize: String?, stepSize: String?, minNotional: Double) = SpotQuantizationRules(
      tickSize = tickSize?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 1e-8,
      stepSize = stepSize?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: 1e-8,
      minNotional = minNotional.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
    )

    fun forIndodax(pricePrecision: Int, volumePrecision: Int, minQuoteAmount: Double) = SpotQuantizationRules(
      tickSize = 10.0.pow(-pricePrecision.coerceIn(0, 8)),
      stepSize = 10.0.pow(-volumePrecision.coerceIn(0, 8)),
      minNotional = minQuoteAmount.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
    )

    fun forHtx(valuePrecision: Int, amountPrecision: Int, minOrderValue: Double) = SpotQuantizationRules(
      tickSize = 10.0.pow(-valuePrecision.coerceIn(0, 8)),
      stepSize = 10.0.pow(-amountPrecision.coerceIn(0, 8)),
      minNotional = minOrderValue.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
    )
  }
}

/** Structured limit result: a post-only reject never falls back to a market order. */
data class LimitOrderPlacementResult(
  val outcome: LimitOrderPlacementOutcome,
  val clientOrderId: String,
  val orderId: String = "",
  val executedCoinQty: Double = 0.0,
  val executedQuoteAmount: Double = 0.0,
  val isMaker: Boolean = false,
  val message: String = "",
) {
  val isAccepted: Boolean get() = outcome == LimitOrderPlacementOutcome.ACCEPTED
  val postOnlyRejected: Boolean get() = outcome == LimitOrderPlacementOutcome.POST_ONLY_REJECTED
}

/**
 * Architectural security barrier ensuring the Live Trading Bot can ONLY execute
 * Spot BUY & SELL transactions and read Spot account balances/API restrictions.
 * Any withdrawal, external transfer, internal wallet transfer, or sub-account
 * transfer endpoint/method is permanently blocked.
 */
object TradeOnlySecurityGuard {
  private val FORBIDDEN_PATH_OR_METHOD_TOKENS = listOf(
    "withdraw",
    "transfer",
    "sub-account",
    "subaccount",
    "internal",
    "universal",
    "deposit",
    "margin/borrow",
    "futures",
    "loan",
    "giftcard",
    "pay/",
    "convert/send",
  )

  private val ALLOWED_EXCHANGE_HOSTS = setOf(
    "api.binance.com",
    "api1.binance.com",
    "api2.binance.com",
    "api3.binance.com",
    "api.huobi.pro",
    "indodax.com",
  )

  private val ALLOWED_INDODAX_METHODS = setOf(
    "getInfo", "trade", "getOrder", "getOrderByClientOrderId",
    "cancelOrder", "cancelByClientOrderId",
  )
  private val HTX_ORDER_READ_PATH_REGEX = Regex(
    "^/v1/order/orders/(\\d+|getClientOrder)$",
    RegexOption.IGNORE_CASE,
  )

  private val HTX_ACCOUNT_ID_PATH_REGEX = Regex("^/v1/account/accounts/\\d+$")

  private val HTX_ORDER_CANCEL_PATH_REGEX = Regex(
    "^/v1/order/orders/\\d+/submitcancel$",
    RegexOption.IGNORE_CASE,
  )

  fun assertEndpointAllowed(
    url: String,
    action: AllowedTradeOnlyAction,
    indodaxMethod: String? = null,
    httpMethod: String = "GET",
  ) {
    val httpUrl = try {
      url.toHttpUrl()
    } catch (_: Exception) {
      throw SecurityException("DIBLOKIR KEAMANAN: Format URL endpoint bursa tidak valid.")
    }
    if (!httpUrl.isHttps) {
      throw SecurityException("DIBLOKIR KEAMANAN: Hanya koneksi HTTPS terenkripsi yang diizinkan.")
    }

    val parsedHost = httpUrl.host.lowercase(Locale.US)
    val parsedPath = httpUrl.encodedPath.lowercase(Locale.US)
    val cleanMethod = indodaxMethod?.trim()

    // Structured check: path + the explicit Indodax method only. Never raw URL/query.
    val structuredOperations = buildList {
      add(parsedPath)
      if (cleanMethod != null) add(cleanMethod.lowercase(Locale.US))
    }
    FORBIDDEN_PATH_OR_METHOD_TOKENS.forEach { forbidden ->
      if (structuredOperations.any { it.contains(forbidden) }) {
        throw TradeOnlyViolationException(
          "DIBLOKIR KEAMANAN: Operasi '$forbidden' dilarang keras. Bot akun asli hanya boleh melakukan transaksi Buy & Sell Spot.",
        )
      }
    }

    if (cleanMethod != null && cleanMethod !in ALLOWED_INDODAX_METHODS) {
      throw TradeOnlyViolationException(
        "DIBLOKIR KEAMANAN: Method Indodax '$cleanMethod' tidak diizinkan.",
      )
    }
    val indodaxActionOk = when (cleanMethod) {
      "cancelOrder", "cancelByClientOrderId" -> action == AllowedTradeOnlyAction.CANCEL_SPOT_ORDER
      "trade" ->
        action == AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER ||
          action == AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER
      "getInfo" ->
        action == AllowedTradeOnlyAction.CHECK_API_PERMISSIONS ||
          action == AllowedTradeOnlyAction.READ_SPOT_BALANCE
      "getOrder", "getOrderByClientOrderId" -> action == AllowedTradeOnlyAction.READ_SPOT_BALANCE
      else -> true
    }
    if (!indodaxActionOk) {
      throw TradeOnlyViolationException(
        "DIBLOKIR KEAMANAN: Method Indodax '$cleanMethod' tidak cocok dengan aksi $action.",
      )
    }

    if (parsedHost !in ALLOWED_EXCHANGE_HOSTS) {
      throw TradeOnlyViolationException(
        "DIBLOKIR KEAMANAN: Host '$parsedHost' bukan endpoint resmi Spot bursa yang diizinkan.",
      )
    }

    // Indodax /tapi is multiplexed: never allow it without an explicit allowed method.
    if (parsedHost == "indodax.com" &&
      parsedPath == "/tapi" &&
      cleanMethod !in ALLOWED_INDODAX_METHODS
    ) {
      throw TradeOnlyViolationException(
        "DIBLOKIR KEAMANAN: Request Indodax /tapi tanpa method yang diizinkan.",
      )
    }

    val verb = httpMethod.trim().uppercase(Locale.US)
    if (verb == "DELETE" && action != AllowedTradeOnlyAction.CANCEL_SPOT_ORDER) {
      throw TradeOnlyViolationException(
        "DIBLOKIR KEAMANAN: DELETE hanya diizinkan untuk cancel order Spot.",
      )
    }
    val allowed = when (action) {
      AllowedTradeOnlyAction.CANCEL_SPOT_ORDER ->
        (parsedHost.startsWith("api") && parsedHost.endsWith("binance.com") &&
          verb == "DELETE" && parsedPath == "/api/v3/order") ||
          (parsedHost == "api.huobi.pro" && verb == "POST" &&
            parsedPath.matches(HTX_ORDER_CANCEL_PATH_REGEX)) ||
          (parsedHost == "indodax.com" && verb == "POST" && parsedPath == "/tapi" &&
            cleanMethod in setOf("cancelOrder", "cancelByClientOrderId"))
      AllowedTradeOnlyAction.CHECK_API_PERMISSIONS ->
        parsedPath == "/sapi/v1/account/apirestrictions" ||
          parsedPath == "/v1/account/accounts" ||
          parsedPath == "/tapi"
      AllowedTradeOnlyAction.READ_SPOT_BALANCE ->
        parsedPath == "/api/v3/account" ||
          parsedPath == "/sapi/v1/asset/tradefee" ||
          parsedPath.matches(HTX_ACCOUNT_ID_PATH_REGEX) ||
          parsedPath == "/v1/account/accounts" ||
          parsedPath.matches(HTX_ORDER_READ_PATH_REGEX) ||
          parsedPath == "/v2/reference/transact-fee-rate" ||
          parsedPath == "/tapi"
      AllowedTradeOnlyAction.READ_TRADE_HISTORY ->
        (parsedHost.startsWith("api") && parsedHost.endsWith("binance.com") &&
          verb == "GET" && parsedPath == "/api/v3/mytrades") ||
          (parsedHost == "api.huobi.pro" && verb == "GET" &&
            parsedPath == "/v1/order/matchresults") ||
          (parsedHost == "indodax.com" && verb == "GET" && parsedPath == "/api/v2/mytrades")
      AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
      AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER,
      ->
        parsedPath == "/api/v3/order" ||
          parsedPath == "/v1/order/orders/place" ||
          parsedPath == "/tapi"
    }

    if (!allowed) {
      throw TradeOnlyViolationException(
        "DIBLOKIR KEAMANAN: Endpoint '$parsedPath' berada di luar izin Spot Buy/Sell.",
      )
    }
  }

  fun assertTradeOnlyApiPermissions(
    hasSpotTrade: Boolean,
    hasWithdraw: Boolean,
    hasTransfer: Boolean,
  ) {
    if (hasWithdraw || hasTransfer) {
      throw TradeOnlyViolationException(
        "DIBLOKIR KEAMANAN: API Key memiliki izin Withdraw atau Transfer dana ke luar! Nonaktifkan izin tersebut di pengaturan API bursa Anda terlebih dahulu.",
      )
    }
    if (!hasSpotTrade) {
      throw SecurityException(
        "Izin Spot Trading belum aktif pada API Key ini. Aktifkan hanya 'Enable Spot Trading' (tanpa Withdraw/Transfer).",
      )
    }
  }
}

class LiveSpotTradingClient(
  private val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .writeTimeout(15, TimeUnit.SECONDS)
    .build(),
) {
  private val lastIndodaxNonce = java.util.concurrent.atomic.AtomicLong(0L)
  private val binanceTimeOffsetMs = java.util.concurrent.atomic.AtomicLong(0L)
  @Volatile private var binanceTimeSynced = false
  @Volatile private var binanceTimeSyncAtMillis = 0L
  private val htxTimeOffsetMs = java.util.concurrent.atomic.AtomicLong(0L)
  @Volatile private var htxTimeSynced = false
  private val indodaxTimeOffsetMs = java.util.concurrent.atomic.AtomicLong(0L)
  @Volatile private var indodaxTimeSynced = false
  private val binanceRuleCache = ConcurrentHashMap<String, BinanceSymbolRules>()
  private val indodaxRuleCache = ConcurrentHashMap<String, IndodaxPairRules>()
  private val htxRuleCache = ConcurrentHashMap<String, HtxSymbolRules>()

  private fun executeIdempotentGetWithBackoff(request: Request, maxAttempts: Int = 3): okhttp3.Response {
    var attempt = 0
    var delayMs = 350L
    while (true) {
      val resp = client.newCall(request).execute()
      val isRetryable = resp.code == 429 || resp.code == 418 || resp.code in listOf(502, 503, 504)
      if (!isRetryable || attempt >= maxAttempts - 1) {
        return resp
      }
      val retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull()
      resp.close()
      val sleepMs = if (retryAfterSec != null && retryAfterSec > 0L) {
        (retryAfterSec * 1000L).coerceIn(250L, 4000L)
      } else {
        delayMs
      }
      try {
        Thread.sleep(sleepMs)
      } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
      }
      delayMs = (delayMs * 2L).coerceAtMost(3500L)
      attempt++
    }
  }

  private fun nextIndodaxNonce(): Long {
    val serverNow = System.currentTimeMillis() + indodaxTimeOffsetMs.get()
    while (true) {
      val now = maxOf(System.currentTimeMillis(), serverNow)
      val prev = lastIndodaxNonce.get()
      val next = maxOf(now, prev + 1L)
      if (lastIndodaxNonce.compareAndSet(prev, next)) return next
    }
  }

  /**
   * Public, credential-free server clock. Returns exchange epoch millis or null.
   * Callers must invoke this outside botMutationMutex.
   */
  suspend fun syncPublicServerClock(exchange: Exchange): Long? = withContext(Dispatchers.IO) {
    when (exchange) {
      Exchange.BINANCE -> fetchBinancePublicServerTime()
      Exchange.HTX -> fetchHtxPublicServerTime()
      Exchange.INDODAX -> fetchIndodaxPublicServerTime()
    }
  }

  private fun fetchBinancePublicServerTime(): Long? {
    for (host in BINANCE_SIGNED_HOSTS) {
      val serverTime = runCatching {
        val req = Request.Builder().url("$host/api/v3/time").get().build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) return@use 0L
          JSONObject(resp.body?.string().orEmpty()).optLong("serverTime", 0L)
        }
      }.getOrDefault(0L)
      if (serverTime > 0L) {
        binanceTimeOffsetMs.set(serverTime - System.currentTimeMillis())
        binanceTimeSynced = true
        binanceTimeSyncAtMillis = System.currentTimeMillis()
        return serverTime
      }
    }
    return null
  }

  private fun fetchHtxPublicServerTime(): Long? {
    return runCatching {
      val req = Request.Builder().url("$HTX_HOST/v1/common/timestamp").get().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        val serverTime = JSONObject(resp.body?.string().orEmpty()).optLong("data", 0L)
        if (serverTime > 0L) {
          htxTimeOffsetMs.set(serverTime - System.currentTimeMillis())
          htxTimeSynced = true
          serverTime
        } else {
          null
        }
      }
    }.getOrNull()
  }

  private fun fetchIndodaxPublicServerTime(): Long? {
    return runCatching {
      val req = Request.Builder().url("https://indodax.com/api/server_time").get().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use null
        val serverTime = JSONObject(resp.body?.string().orEmpty()).optLong("server_time", 0L)
        if (serverTime > 0L) {
          indodaxTimeOffsetMs.set(serverTime - System.currentTimeMillis())
          indodaxTimeSynced = true
          serverTime
        } else {
          null
        }
      }
    }.getOrNull()
  }

  private fun currentBinanceTimestampMs(): Long {
    val now = System.currentTimeMillis()
    if (shouldResyncBinanceTime(binanceTimeSynced, binanceTimeSyncAtMillis, now)) {
      syncBinanceServerTimeOffset()
    }
    return System.currentTimeMillis() + binanceTimeOffsetMs.get()
  }

  private fun syncBinanceServerTimeOffset(preferredHost: String? = null) {
    val hosts = if (preferredHost != null) listOf(preferredHost) + BINANCE_SIGNED_HOSTS else BINANCE_SIGNED_HOSTS
    for (host in hosts.distinct()) {
      val ok = runCatching {
        val req = Request.Builder().url("$host/api/v3/time").get().build()
        client.newCall(req).execute().use { resp ->
          if (!resp.isSuccessful) return@use false
          val serverTime = JSONObject(resp.body?.string().orEmpty()).optLong("serverTime", 0L)
          if (serverTime > 0L) {
            binanceTimeOffsetMs.set(serverTime - System.currentTimeMillis())
            binanceTimeSynced = true
            binanceTimeSyncAtMillis = System.currentTimeMillis()
            true
          } else {
            false
          }
        }
      }.getOrDefault(false)
      if (ok) return
    }
  }

  private fun currentHtxTimestampString(): String {
    if (!htxTimeSynced) {
      syncHtxServerTimeOffset()
    }
    val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply {
      timeZone = TimeZone.getTimeZone("UTC")
    }
    return sdf.format(Date(System.currentTimeMillis() + htxTimeOffsetMs.get()))
  }

  private fun syncHtxServerTimeOffset() {
    runCatching {
      val req = Request.Builder().url("$HTX_HOST/v1/common/timestamp").get().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use
        val json = JSONObject(resp.body?.string().orEmpty())
        val serverTime = json.optLong("data", 0L)
        if (serverTime > 0L) {
          htxTimeOffsetMs.set(serverTime - System.currentTimeMillis())
          htxTimeSynced = true
        }
      }
    }
  }

  private fun syncIndodaxServerTimeOffset() {
    runCatching {
      val req = Request.Builder().url("https://indodax.com/api/server_time").get().build()
      client.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use
        val json = JSONObject(resp.body?.string().orEmpty())
        val serverTime = json.optLong("server_time", 0L)
        if (serverTime > 0L) {
          indodaxTimeOffsetMs.set(serverTime - System.currentTimeMillis())
          indodaxTimeSynced = true
        }
      }
    }
  }

  private fun cleanCreds(credentials: ExchangeApiCredentials): ExchangeApiCredentials {
    return credentials.copy(
      apiKey = sanitizeCredentialInput(credentials.apiKey),
      apiSecret = sanitizeCredentialInput(credentials.apiSecret),
    )
  }

  suspend fun verifyAndFetchBalance(
    credentials: ExchangeApiCredentials,
    confirmedNoWithdrawScope: Boolean,
    quoteCurrency: String = credentials.exchange.quoteCurrency,
  ): LiveApiConnectionStatus = withContext(Dispatchers.IO) {
    if (!confirmedNoWithdrawScope) {
      throw SecurityException(
        "Harap centang konfirmasi bahwa izin Withdraw & Transfer pada API Key sudah dimatikan (Trade-Only).",
      )
    }

    val sanitized = cleanCreds(credentials)
    if (sanitized.apiKey.isBlank() || sanitized.apiSecret.isBlank()) {
      throw IllegalArgumentException("API Key atau API Secret ${credentials.exchange.displayName} kosong atau tidak valid.")
    }

    when (sanitized.exchange) {
      Exchange.BINANCE -> verifyBinanceTradeOnly(sanitized)
      Exchange.HTX -> verifyHtxSpotAccount(sanitized)
      Exchange.INDODAX -> verifyIndodaxSpotAccount(sanitized, quoteCurrency)
    }
  }

  suspend fun placeSpotBuy(
    credentials: ExchangeApiCredentials,
    pair: String,
    quoteAmount: Double,
    referencePrice: Double,
    feePct: Double,
    taxPct: Double,
    executionMode: BotExecutionMode,
    referenceTimestampMs: Long = 0L,
    bestBidPrice: Double = 0.0,
    bestAskPrice: Double = 0.0,
    maxPriceAgeMs: Long = IndodaxMarketOrderGuard.DEFAULT_MAX_PRICE_AGE_MS,
    maxSlippagePct: Double = IndodaxMarketOrderGuard.DEFAULT_MAX_SLIPPAGE_PCT,
    clientOrderIdOverride: String? = null,
  ): LiveOrderExecutionResult = withContext(Dispatchers.IO) {
    LiveTradingIsolationGuard.requireLiveSpot(executionMode, "POST order BUY privat")
    if (quoteAmount <= 0.0 || !quoteAmount.isFinite()) {
      throw IllegalArgumentException("Nominal modal order tidak valid.")
    }
    if (referencePrice <= 0.0 || !referencePrice.isFinite()) {
      throw IllegalArgumentException("Harga acuan live tidak valid untuk eksekusi BUY.")
    }
    val sanitized = cleanCreds(credentials)
    when (sanitized.exchange) {
      Exchange.BINANCE -> executeBinanceMarketOrder(sanitized, pair, isBuy = true, quoteOrCoinQty = quoteAmount, refPrice = referencePrice, feePct = feePct, taxPct = taxPct, executionMode = executionMode, clientOrderIdOverride = clientOrderIdOverride)
      Exchange.HTX -> executeHtxMarketOrder(sanitized, pair, isBuy = true, quoteOrCoinQty = quoteAmount, refPrice = referencePrice, feePct = feePct, taxPct = taxPct, executionMode = executionMode, clientOrderIdOverride = clientOrderIdOverride)
      Exchange.INDODAX -> executeIndodaxTradeOrder(
        sanitized, pair, isBuy = true, quoteOrCoinQty = quoteAmount, refPrice = referencePrice,
        feePct = feePct, taxPct = taxPct, executionMode = executionMode,
        referenceTimestampMs = referenceTimestampMs, bestBidPrice = bestBidPrice,
        bestAskPrice = bestAskPrice, maxPriceAgeMs = maxPriceAgeMs, maxSlippagePct = maxSlippagePct,
        clientOrderIdOverride = clientOrderIdOverride,
      )
    }
  }

  suspend fun placeSpotSell(
    credentials: ExchangeApiCredentials,
    pair: String,
    coinQuantity: Double,
    referencePrice: Double,
    feePct: Double,
    taxPct: Double,
    executionMode: BotExecutionMode,
    referenceTimestampMs: Long = 0L,
    bestBidPrice: Double = 0.0,
    bestAskPrice: Double = 0.0,
    maxPriceAgeMs: Long = IndodaxMarketOrderGuard.DEFAULT_MAX_PRICE_AGE_MS,
    maxSlippagePct: Double = IndodaxMarketOrderGuard.DEFAULT_MAX_SLIPPAGE_PCT,
    clientOrderIdOverride: String? = null,
  ): LiveOrderExecutionResult = withContext(Dispatchers.IO) {
    LiveTradingIsolationGuard.requireLiveSpot(executionMode, "POST order SELL privat")
    if (coinQuantity <= 0.0 || !coinQuantity.isFinite()) {
      throw IllegalArgumentException("Jumlah koin jual tidak valid.")
    }
    if (referencePrice <= 0.0 || !referencePrice.isFinite()) {
      throw IllegalArgumentException("Harga acuan live tidak valid untuk eksekusi SELL.")
    }
    val sanitized = cleanCreds(credentials)
    when (sanitized.exchange) {
      Exchange.BINANCE -> executeBinanceMarketOrder(sanitized, pair, isBuy = false, quoteOrCoinQty = coinQuantity, refPrice = referencePrice, feePct = feePct, taxPct = taxPct, executionMode = executionMode, clientOrderIdOverride = clientOrderIdOverride)
      Exchange.HTX -> executeHtxMarketOrder(sanitized, pair, isBuy = false, quoteOrCoinQty = coinQuantity, refPrice = referencePrice, feePct = feePct, taxPct = taxPct, executionMode = executionMode, clientOrderIdOverride = clientOrderIdOverride)
      Exchange.INDODAX -> executeIndodaxTradeOrder(
        sanitized, pair, isBuy = false, quoteOrCoinQty = coinQuantity, refPrice = referencePrice,
        feePct = feePct, taxPct = taxPct, executionMode = executionMode,
        referenceTimestampMs = referenceTimestampMs, bestBidPrice = bestBidPrice,
        bestAskPrice = bestAskPrice, maxPriceAgeMs = maxPriceAgeMs, maxSlippagePct = maxSlippagePct,
        clientOrderIdOverride = clientOrderIdOverride,
      )
    }
  }

  /**
   * Read-only reconciliation by client order id. It NEVER posts an order.
   * Defensive default: an order that exists but whose fill cannot be proven is
   * reported UNCERTAIN so the caller keeps PENDING_RECONCILE.
   */
  suspend fun reconcileOrderByClientId(
    credentials: ExchangeApiCredentials,
    pair: String,
    side: String,
    clientOrderId: String,
    quoteOrCoinQty: Double,
    referencePrice: Double,
    feePct: Double,
    taxPct: Double,
    executionMode: BotExecutionMode,
    createdAtMillis: Long = 0L,
    nowMillis: Long = System.currentTimeMillis(),
  ): OrderReconcileResult = withContext(Dispatchers.IO) {
    LiveTradingIsolationGuard.requireLiveSpot(executionMode, "Rekonsiliasi order privat")
    val clean = cleanCreds(credentials)
    val isBuy = side.equals("BUY", ignoreCase = true)
    when (clean.exchange) {
      Exchange.BINANCE -> reconcileBinanceOrder(
        credentials = clean,
        pair = pair,
        isBuy = isBuy,
        clientOrderId = clientOrderId,
        quoteOrCoinQty = quoteOrCoinQty,
        referencePrice = referencePrice,
        feePct = feePct,
        taxPct = taxPct,
        createdAtMillis = createdAtMillis,
        nowMillis = nowMillis,
      )
      Exchange.INDODAX -> reconcileIndodaxOrder(
        clean, clientOrderId, pair, isBuy, quoteOrCoinQty, referencePrice, feePct, taxPct,
      )
      Exchange.HTX -> reconcileHtxOrder(
        clean, clientOrderId, pair, isBuy, quoteOrCoinQty, referencePrice, feePct, taxPct,
      )
    }
  }

  /**
   * Read-only private trade history. Never places, cancels, or withdraws.
   * Callers must invoke this outside botMutationMutex.
   */
  suspend fun fetchSpotTradeHistory(
    credentials: ExchangeApiCredentials,
    pair: String,
    startTimeMs: Long,
    executionMode: BotExecutionMode,
  ): ExternalTradeHistoryFetchResult = withContext(Dispatchers.IO) {
    LiveTradingIsolationGuard.requireLiveSpot(executionMode, "Sinkron riwayat trade privat")
    val clean = cleanCreds(credentials)
    val canonicalPair = ExternalTradeHistorySync.toCanonicalPair(pair, clean.exchange)
    try {
      when (clean.exchange) {
        Exchange.BINANCE -> fetchBinanceMyTrades(clean, canonicalPair, startTimeMs)
        Exchange.HTX -> fetchHtxMatchResults(clean, canonicalPair, startTimeMs)
        Exchange.INDODAX -> fetchIndodaxMyTradesV2(clean, canonicalPair, startTimeMs)
      }
    } catch (sec: SecurityException) {
      throw sec
    } catch (err: Exception) {
      ExternalTradeHistoryFetchResult(
        exchange = clean.exchange,
        pair = canonicalPair,
        success = false,
        errorMessage = err.message ?: "Gagal membaca riwayat trade.",
      )
    }
  }

  private fun fetchBinanceMyTrades(
    credentials: ExchangeApiCredentials,
    pair: String,
    startTimeMs: Long,
  ): ExternalTradeHistoryFetchResult {
    val symbol = ExternalTradeHistorySync.toBinanceSymbol(pair)
    var lastError = "Gagal membaca myTrades Binance."
    for (host in BINANCE_SIGNED_HOSTS) {
      try {
        val timestamp = currentBinanceTimestampMs()
        val startParam = if (startTimeMs > 0L) "&startTime=$startTimeMs" else ""
        val query = "symbol=$symbol$startParam&limit=1000&recvWindow=10000&timestamp=$timestamp"
        val sig = hmacSha256Hex(credentials.apiSecret, query)
        val url = "$host/api/v3/myTrades?$query&signature=$sig"
        TradeOnlySecurityGuard.assertEndpointAllowed(
          url,
          AllowedTradeOnlyAction.READ_TRADE_HISTORY,
          httpMethod = "GET",
        )
        val req = Request.Builder()
          .url(url)
          .header("X-MBX-APIKEY", credentials.apiKey)
          .get()
          .build()
        val parsed = client.newCall(req).execute().use { resp ->
          val body = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            lastError = "Binance myTrades HTTP ${resp.code}"
            return@use null
          }
          ExternalTradeHistorySync.parseBinanceMyTrades(body, pair)
        }
        if (parsed != null) {
          return ExternalTradeHistoryFetchResult(
            exchange = Exchange.BINANCE,
            pair = pair,
            success = parsed.isUsable,
            parse = parsed,
            errorMessage = if (parsed.isUsable) "" else parsed.errorMessage.ifBlank { "Riwayat Binance tidak valid." },
          )
        }
      } catch (sec: SecurityException) {
        throw sec
      } catch (err: Exception) {
        lastError = err.message ?: lastError
      }
    }
    return ExternalTradeHistoryFetchResult(
      exchange = Exchange.BINANCE,
      pair = pair,
      success = false,
      errorMessage = lastError,
    )
  }

  private fun fetchHtxMatchResults(
    credentials: ExchangeApiCredentials,
    pair: String,
    startTimeMs: Long,
  ): ExternalTradeHistoryFetchResult {
    val symbol = ExternalTradeHistorySync.toHtxSymbol(pair)
    val extra = mutableMapOf("symbol" to symbol, "size" to "500")
    if (startTimeMs > 0L) extra["start-time"] = startTimeMs.toString()
    val signedUrl = buildHtxSignedUrl(
      method = "GET",
      host = HTX_HOST,
      path = "/v1/order/matchresults",
      credentials = credentials,
      extraParams = extra,
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(
      signedUrl,
      AllowedTradeOnlyAction.READ_TRADE_HISTORY,
      httpMethod = "GET",
    )
    return client.newCall(Request.Builder().url(signedUrl).get().build()).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        return@use ExternalTradeHistoryFetchResult(
          exchange = Exchange.HTX,
          pair = pair,
          success = false,
          errorMessage = "HTX matchresults HTTP ${resp.code}",
        )
      }
      val parsed = ExternalTradeHistorySync.parseHtxMatchResults(body, pair)
      ExternalTradeHistoryFetchResult(
        exchange = Exchange.HTX,
        pair = pair,
        success = parsed.isUsable,
        parse = parsed,
        errorMessage = if (parsed.isUsable) "" else parsed.errorMessage.ifBlank { "Riwayat HTX tidak valid." },
      )
    }
  }

  /**
   * Indodax private trade history via `GET /api/v2/myTrades` (the legacy
   * `/tapi` trade-history method was deprecated on 7 Apr 2026 and is no
   * longer allowlisted). Signed with the same HMAC-SHA512 Key/Sign headers
   * as the other Indodax private reads; host/HTTPS are re-validated by
   * [TradeOnlySecurityGuard] before the request is sent.
   */
  private fun fetchIndodaxMyTradesV2(
    credentials: ExchangeApiCredentials,
    pair: String,
    startTimeMs: Long,
  ): ExternalTradeHistoryFetchResult {
    val apiPair = ExternalTradeHistorySync.toIndodaxApiPair(pair)
    val query = buildList {
      add("pair=$apiPair")
      add("limit=1000")
      if (startTimeMs > 0L) add("from=${startTimeMs / 1000L}")
      add("timestamp=${System.currentTimeMillis()}")
    }.joinToString("&")
    val sig = hmacSha512Hex(credentials.apiSecret, query)
    val url = "https://indodax.com/api/v2/myTrades?$query"
    TradeOnlySecurityGuard.assertEndpointAllowed(
      url,
      AllowedTradeOnlyAction.READ_TRADE_HISTORY,
      httpMethod = "GET",
    )
    val req = Request.Builder()
      .url(url)
      .header("Key", credentials.apiKey)
      .header("Sign", sig)
      .get()
      .build()
    return client.newCall(req).execute().use { resp ->
      val body = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        return@use ExternalTradeHistoryFetchResult(
          exchange = Exchange.INDODAX,
          pair = pair,
          success = false,
          errorMessage = "Indodax myTrades v2 HTTP ${resp.code}",
        )
      }
      val parsed = ExternalTradeHistorySync.parseIndodaxMyTradesV2(body, pair)
      ExternalTradeHistoryFetchResult(
        exchange = Exchange.INDODAX,
        pair = pair,
        success = parsed.isUsable,
        parse = parsed,
        errorMessage = if (parsed.isUsable) "" else parsed.errorMessage.ifBlank { "Riwayat Indodax tidak valid." },
      )
    }
  }

  private fun reconcileBinanceOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    isBuy: Boolean,
    clientOrderId: String,
    quoteOrCoinQty: Double,
    referencePrice: Double,
    feePct: Double,
    taxPct: Double,
    createdAtMillis: Long = 0L,
    nowMillis: Long = System.currentTimeMillis(),
  ): OrderReconcileResult {
    val symbol = pair.replace("/", "").uppercase(Locale.US)
    val raw = queryBinanceOrderByClientOrderId(credentials, symbol, clientOrderId, null)
      ?: return OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "Lookup Binance gagal/jaringan.")
    val json = runCatching { JSONObject(raw) }.getOrNull()
      ?: return OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "JSON order Binance rusak.")
    val binanceCode = json.optInt("code", 0)
    val binanceMsg = json.optString("msg")
    if (binanceCode == -2013 || binanceMsg.contains("Order does not exist", ignoreCase = true)) {
      val ageMs = if (createdAtMillis > 0L) (nowMillis - createdAtMillis).coerceAtLeast(0L) else Long.MAX_VALUE
      return if (ageMs < BINANCE_ORDER_NOT_FOUND_GRACE_MS) {
        OrderReconcileResult(
          outcome = OrderReconcileOutcome.UNCERTAIN,
          message = "Binance -2013 dalam grace window; order mungkin belum terindeks.",
          countsAsPrivateApiError = false,
        )
      } else {
        OrderReconcileResult(
          outcome = OrderReconcileOutcome.NOT_FOUND,
          message = "Binance -2013 Order does not exist setelah grace window.",
          countsAsPrivateApiError = false,
        )
      }
    }
    val status = json.optString("status").trim().uppercase(Locale.US)
    if (status == "FILLED") {
      val exec = runCatching {
        parseBinanceOrderExecutionResult(
          rawJson = raw,
          pair = pair,
          isBuy = isBuy,
          quoteOrCoinQty = quoteOrCoinQty,
          refPrice = referencePrice,
          feePct = feePct,
          taxPct = taxPct,
          fallbackOrderId = clientOrderId,
          clientOrderId = clientOrderId,
        )
      }.getOrNull()
      return if (exec != null) {
        OrderReconcileResult(OrderReconcileOutcome.FILLED, exec, "Binance FILLED.")
      } else {
        OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "Binance FILLED tetapi field eksekusi tidak lengkap.")
      }
    }
    if (status in setOf("CANCELED", "REJECTED", "EXPIRED")) {
      val rawExec = json.optString("executedQty")
      val rawQuote = json.optString("cummulativeQuoteQty")
      val execQty = rawExec.toDoubleOrNull()
      val quoteQty = rawQuote.toDoubleOrNull()
      val hasAnyFill = (execQty ?: 0.0) > 0.0 || (quoteQty ?: 0.0) > 0.0
      val unreadableQty = (rawExec.isNotBlank() && execQty == null) ||
        (rawQuote.isNotBlank() && quoteQty == null)
      if (hasAnyFill || unreadableQty) {
        // Never drop a canceled/expired order that may already hold coins: adopt the fill
        // when provable, otherwise keep the PendingOrder (UNCERTAIN).
        val exec = runCatching {
          parseBinanceOrderExecutionResult(
            rawJson = raw,
            pair = pair,
            isBuy = isBuy,
            quoteOrCoinQty = quoteOrCoinQty,
            refPrice = referencePrice,
            feePct = feePct,
            taxPct = taxPct,
            fallbackOrderId = clientOrderId,
            clientOrderId = clientOrderId,
          )
        }.getOrNull()
        return if (exec != null) {
          OrderReconcileResult(
            OrderReconcileOutcome.FILLED,
            exec,
            "Binance $status dengan fill parsial; posisi diadopsi.",
          )
        } else {
          OrderReconcileResult(
            OrderReconcileOutcome.UNCERTAIN,
            message = "Binance $status dengan executedQty=$rawExec/quote=$rawQuote tetapi detail tidak lengkap; pending dipertahankan.",
          )
        }
      }
      return OrderReconcileResult(OrderReconcileOutcome.NOT_FOUND, message = "Binance status $status tanpa fill.")
    }
    return OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "Binance status ${status.ifBlank { "UNKNOWN" }}.")
  }

  private fun reconcileIndodaxOrder(
    credentials: ExchangeApiCredentials,
    clientOrderId: String,
    pair: String,
    isBuy: Boolean,
    quoteOrCoinQty: Double,
    referencePrice: Double,
    feePct: Double,
    taxPct: Double,
  ): OrderReconcileResult {
    val nonce = nextIndodaxNonce()
    val params = "method=getOrderByClientOrderId&nonce=$nonce&client_order_id=$clientOrderId"
    val sig = hmacSha512Hex(credentials.apiSecret, params)
    val url = "https://indodax.com/tapi"
    TradeOnlySecurityGuard.assertEndpointAllowed(
      url,
      AllowedTradeOnlyAction.READ_SPOT_BALANCE,
      indodaxMethod = "getOrderByClientOrderId",
    )
    val req = Request.Builder()
      .url(url)
      .header("Key", credentials.apiKey)
      .header("Sign", sig)
      .post(params.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
      .build()
    val resp = try {
      client.newCall(req).execute()
    } catch (io: Exception) {
      return OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "Lookup Indodax I/O: ${io.message}.")
    }
    return resp.use { r ->
      val body = r.body?.string().orEmpty()
      if (!r.isSuccessful) {
        return@use OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "Lookup Indodax HTTP ${r.code}.")
      }
      val json = runCatching { JSONObject(body) }.getOrNull()
        ?: return@use OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "JSON order Indodax rusak.")
      if (json.optInt("success", 0) != 1) {
        val err = json.optString("error")
        val notFound = err.contains("not found", true) || err.contains("tidak ditemukan", true)
        return@use OrderReconcileResult(
          if (notFound) OrderReconcileOutcome.NOT_FOUND else OrderReconcileOutcome.UNCERTAIN,
          message = "Indodax: $err",
        )
      }
      interpretIndodaxOrderLookup(
        rawJson = body,
        pair = pair,
        isBuy = isBuy,
        quoteOrCoinQty = quoteOrCoinQty,
        referencePrice = referencePrice,
        feePct = feePct,
        taxPct = taxPct,
        clientOrderId = clientOrderId,
      )
    }
  }

  private fun reconcileHtxOrder(
    credentials: ExchangeApiCredentials,
    clientOrderId: String,
    pair: String,
    isBuy: Boolean,
    quoteOrCoinQty: Double,
    referencePrice: Double,
    feePct: Double,
    taxPct: Double,
  ): OrderReconcileResult {
    val path = "/v1/order/orders/getClientOrder"
    val url = buildHtxSignedUrl(
      method = "GET",
      host = HTX_HOST,
      path = path,
      credentials = credentials,
      extraParams = mapOf("clientOrderId" to clientOrderId),
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(url, AllowedTradeOnlyAction.READ_SPOT_BALANCE)
    val req = Request.Builder().url(url).get().build()
    val resp = try {
      client.newCall(req).execute()
    } catch (io: Exception) {
      return OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "Lookup HTX I/O: ${io.message}.")
    }
    return resp.use { r ->
      val body = r.body?.string().orEmpty()
      if (!r.isSuccessful) {
        return@use OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "Lookup HTX HTTP ${r.code}.")
      }
      val json = runCatching { JSONObject(body) }.getOrNull()
        ?: return@use OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "JSON order HTX rusak.")
      if (!json.optString("status").equals("ok", ignoreCase = true)) {
        val err = json.optString("err-msg")
        val notFound = err.contains("not exist", true) || err.contains("not found", true)
        return@use OrderReconcileResult(
          if (notFound) OrderReconcileOutcome.NOT_FOUND else OrderReconcileOutcome.UNCERTAIN,
          message = "HTX: $err",
        )
      }
      val data = json.optJSONObject("data")
      val state = data?.optString("state")
      val kind = classifyExchangeOrderState(state)
      val fillAmt = data?.optString("field-amount")?.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
      val fillCash = data?.optString("field-cash-amount")?.toDoubleOrNull()
        ?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
      val decision = decideReconcile(kind, hasFillFields = fillAmt > 0.0 && fillCash > 0.0)
      when (decision.outcome) {
        ReconcileDecisionOutcome.ADOPT_FILL -> {
          val exec = runCatching {
            parseHtxOrderExecutionResult(
              orderDetailJson = body,
              pair = pair,
              isBuy = isBuy,
              orderId = data?.optString("id").orEmpty().ifBlank { clientOrderId },
              submittedAmount = quoteOrCoinQty,
              refPrice = referencePrice,
              feePct = feePct,
              taxPct = taxPct,
            )
          }.getOrNull()
          if (exec != null) {
            OrderReconcileResult(OrderReconcileOutcome.FILLED, exec.copy(clientOrderId = clientOrderId), decision.message)
          } else {
            OrderReconcileResult(
              OrderReconcileOutcome.UNCERTAIN,
              message = "${decision.message} Data fill HTX tidak dapat diadopsi; verifikasi manual.",
            )
          }
        }
        ReconcileDecisionOutcome.NOT_FOUND ->
          OrderReconcileResult(OrderReconcileOutcome.NOT_FOUND, message = decision.message)
        ReconcileDecisionOutcome.UNCERTAIN ->
          OrderReconcileResult(
            OrderReconcileOutcome.UNCERTAIN,
            message = "${decision.message} (state: ${state.orEmpty().ifBlank { "UNKNOWN" }})",
          )
      }
    }
  }

  suspend fun fetchAuthenticatedExchangeFees(
    credentials: ExchangeApiCredentials,
    pair: String,
    publicFallbackFetcher: suspend (Exchange, String) -> SyncedExchangeFeeSchedule,
  ): SyncedExchangeFeeSchedule = withContext(Dispatchers.IO) {
    val sanitized = cleanCreds(credentials)
    when (sanitized.exchange) {
      Exchange.BINANCE -> {
        runCatching { fetchBinanceAccountTradeFee(sanitized, pair) }
          .getOrElse { publicFallbackFetcher(Exchange.BINANCE, pair) }
      }
      Exchange.HTX -> {
        runCatching { fetchHtxAccountTradeFee(sanitized, pair) }
          .getOrElse { publicFallbackFetcher(Exchange.HTX, pair) }
      }
      Exchange.INDODAX -> {
        val publicSchedule = publicFallbackFetcher(Exchange.INDODAX, pair)
        publicSchedule.copy(
          sourceLabel = "API Live & Pairs Indodax ($pair)",
          isLiveApiSynced = true,
        )
      }
    }
  }

  private fun fetchBinanceAccountTradeFee(
    credentials: ExchangeApiCredentials,
    pair: String,
  ): SyncedExchangeFeeSchedule {
    val binanceSymbol = pair.replace("/", "").uppercase(Locale.US)
    var lastError: Exception? = null
    for (host in BINANCE_SIGNED_HOSTS) {
      try {
        // 1. Prefer symbol-specific VIP/promo tradeFee endpoint
        val ts = currentBinanceTimestampMs()
        val feeQuery = "symbol=$binanceSymbol&recvWindow=10000&timestamp=$ts"
        val feeSig = hmacSha256Hex(credentials.apiSecret, feeQuery)
        val feeUrl = "$host/sapi/v1/asset/tradeFee?$feeQuery&signature=$feeSig"
        TradeOnlySecurityGuard.assertEndpointAllowed(feeUrl, AllowedTradeOnlyAction.READ_SPOT_BALANCE)

        val feeReq = Request.Builder()
          .url(feeUrl)
          .header("X-MBX-APIKEY", credentials.apiKey)
          .get()
          .build()

        client.newCall(feeReq).execute().use { resp ->
          val bodyStr = resp.body?.string().orEmpty()
          if (resp.code == 451 || resp.code in 500..599) {
            throw java.io.IOException("Binance HTTP ${resp.code} pada $host")
          }
          if (resp.isSuccessful && bodyStr.isNotBlank()) {
            parseBinanceTradeFeeResponse(bodyStr, pair)?.let { return it }
          }
        }

        // 2. Fallback to /api/v3/account commissionRates (read-only spot account)
        val accTs = currentBinanceTimestampMs()
        val accQuery = "recvWindow=10000&timestamp=$accTs"
        val accSig = hmacSha256Hex(credentials.apiSecret, accQuery)
        val accUrl = "$host/api/v3/account?$accQuery&signature=$accSig"
        TradeOnlySecurityGuard.assertEndpointAllowed(accUrl, AllowedTradeOnlyAction.READ_SPOT_BALANCE)

        val accReq = Request.Builder()
          .url(accUrl)
          .header("X-MBX-APIKEY", credentials.apiKey)
          .get()
          .build()

        client.newCall(accReq).execute().use { resp ->
          val bodyStr = resp.body?.string().orEmpty()
          if (resp.code == 451 || resp.code in 500..599) {
            throw java.io.IOException("Binance HTTP ${resp.code} pada $host")
          }
          if (!resp.isSuccessful) {
            throw IllegalStateException(formatBinanceApiError(bodyStr, resp.code, "Gagal membaca biaya akun Binance"))
          }
          parseBinanceAccountCommissionRates(bodyStr, pair)?.let { return it }
          throw IllegalStateException("Data commissionRates Binance kosong")
        }
      } catch (sec: SecurityException) {
        throw sec
      } catch (err: Exception) {
        lastError = err
      }
    }
    throw lastError ?: IllegalStateException("Gagal sinkronisasi biaya akun Binance.")
  }

  private fun fetchHtxAccountTradeFee(
    credentials: ExchangeApiCredentials,
    pair: String,
  ): SyncedExchangeFeeSchedule {
    val symbol = pair.replace("/", "").lowercase(Locale.US)
    val path = "/v2/reference/transact-fee-rate"
    val signedUrl = buildHtxSignedUrl(
      method = "GET",
      host = HTX_HOST,
      path = path,
      credentials = credentials,
      extraParams = mapOf("symbols" to symbol),
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(signedUrl, AllowedTradeOnlyAction.READ_SPOT_BALANCE)

    client.newCall(Request.Builder().url(signedUrl).get().build()).execute().use { resp ->
      val bodyStr = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        throw IllegalStateException(formatHtxApiError(bodyStr, resp.code, "Gagal membaca biaya transaksi HTX"))
      }
      return parseHtxTransactFeeJson(bodyStr, pair)
        ?: throw IllegalStateException("Format respons biaya transaksi HTX tidak valid")
    }
  }

  private fun verifyBinanceTradeOnly(credentials: ExchangeApiCredentials): LiveApiConnectionStatus {
    var lastError: Exception? = null
    for (host in BINANCE_SIGNED_HOSTS) {
      try {
        var timestamp = currentBinanceTimestampMs()
        var restrictQuery = "timestamp=$timestamp&recvWindow=10000"
        var restrictSig = hmacSha256Hex(credentials.apiSecret, restrictQuery)
        var restrictUrl = "$host/sapi/v1/account/apiRestrictions?$restrictQuery&signature=$restrictSig"

        TradeOnlySecurityGuard.assertEndpointAllowed(restrictUrl, AllowedTradeOnlyAction.CHECK_API_PERMISSIONS)
        var restrictReq = Request.Builder()
          .url(restrictUrl)
          .header("X-MBX-APIKEY", credentials.apiKey)
          .get()
          .build()

        var resyncedOnClockDrift = false
        while (true) {
          val retryNeeded = client.newCall(restrictReq).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (resp.code == 451 || resp.code in 500..599) {
              throw java.io.IOException("Binance HTTP ${resp.code} pada $host")
            }
            if (!resp.isSuccessful) {
              val errCode = runCatching { JSONObject(bodyStr).optInt("code", 0) }.getOrDefault(0)
              if (errCode == -1021 && !resyncedOnClockDrift) {
                syncBinanceServerTimeOffset(host)
                return@use true
              }
              throw IllegalStateException(formatBinanceApiError(bodyStr, resp.code, "Gagal verifikasi izin API Binance"))
            }
            val json = JSONObject(bodyStr)
            val enableSpot = json.optBoolean("enableSpotAndMarginTrading", false)
            val enableWithdraw = json.optBoolean("enableWithdrawals", false)
            val enableInternalTransfer = json.optBoolean("enableInternalTransfer", false)
            val enableUniversalTransfer = json.optBoolean("permitsUniversalTransfer", false)

            TradeOnlySecurityGuard.assertTradeOnlyApiPermissions(
              hasSpotTrade = enableSpot,
              hasWithdraw = enableWithdraw,
              hasTransfer = enableInternalTransfer || enableUniversalTransfer,
            )
            false
          }
          if (!retryNeeded) break
          resyncedOnClockDrift = true
          timestamp = currentBinanceTimestampMs()
          restrictQuery = "timestamp=$timestamp&recvWindow=10000"
          restrictSig = hmacSha256Hex(credentials.apiSecret, restrictQuery)
          restrictUrl = "$host/sapi/v1/account/apiRestrictions?$restrictQuery&signature=$restrictSig"
          TradeOnlySecurityGuard.assertEndpointAllowed(restrictUrl, AllowedTradeOnlyAction.CHECK_API_PERMISSIONS)
          restrictReq = Request.Builder()
            .url(restrictUrl)
            .header("X-MBX-APIKEY", credentials.apiKey)
            .get()
            .build()
        }

        // Fetch live Spot USDT balance from same working host
        val accTimestamp = currentBinanceTimestampMs()
        val accQuery = "timestamp=$accTimestamp&recvWindow=10000"
        val accSig = hmacSha256Hex(credentials.apiSecret, accQuery)
        val accUrl = "$host/api/v3/account?$accQuery&signature=$accSig"

        TradeOnlySecurityGuard.assertEndpointAllowed(accUrl, AllowedTradeOnlyAction.READ_SPOT_BALANCE)
        val accReq = Request.Builder()
          .url(accUrl)
          .header("X-MBX-APIKEY", credentials.apiKey)
          .get()
          .build()

        val spotHoldings = client.newCall(accReq).execute().use { resp ->
          val bodyStr = resp.body?.string().orEmpty()
          if (!resp.isSuccessful) {
            throw IllegalStateException(formatBinanceApiError(bodyStr, resp.code, "Gagal membaca saldo Spot Binance"))
          }
          parseBinanceSpotHoldings(bodyStr)
        }
        val usdtFree = spotHoldings.firstOrNull { it.asset.equals("USDT", ignoreCase = true) }?.freeQty ?: 0.0

        return LiveApiConnectionStatus(
          exchange = Exchange.BINANCE,
          isConnected = true,
          isVerifiedTradeOnly = true,
          permissionVerification = PermissionVerification.VERIFIED_BY_API,
          hasForbiddenWithdrawOrTransferPermission = false,
          maskedApiKey = com.example.data.local.SecureApiCredentialStore.maskApiKey(credentials.apiKey),
          quoteBalanceAvailable = usdtFree,
          quoteCurrency = "USDT",
          spotHoldings = spotHoldings,
          verificationMessage = "TERVERIFIKASI TRADE-ONLY: Spot Buy & Sell aktif, izin Withdraw & Transfer nonaktif.",
          verifiedAtMillis = System.currentTimeMillis(),
        )
      } catch (sec: SecurityException) {
        throw sec
      } catch (stateErr: IllegalStateException) {
        throw stateErr
      } catch (ioErr: Exception) {
        lastError = ioErr
      }
    }
    throw lastError ?: IllegalStateException("Tidak dapat terhubung ke Trade API Binance.")
  }

  private fun verifyBinanceTradeRestrictionsOnly(credentials: ExchangeApiCredentials): String? {
    var lastError: Exception? = null
    for (host in BINANCE_SIGNED_HOSTS) {
      try {
        val timestamp = currentBinanceTimestampMs()
        val restrictQuery = "timestamp=$timestamp&recvWindow=10000"
        val restrictSig = hmacSha256Hex(credentials.apiSecret, restrictQuery)
        val restrictUrl = "$host/sapi/v1/account/apiRestrictions?$restrictQuery&signature=$restrictSig"

        TradeOnlySecurityGuard.assertEndpointAllowed(restrictUrl, AllowedTradeOnlyAction.CHECK_API_PERMISSIONS)
        val restrictReq = Request.Builder()
          .url(restrictUrl)
          .header("X-MBX-APIKEY", credentials.apiKey)
          .get()
          .build()

        client.newCall(restrictReq).execute().use { resp ->
          val bodyStr = resp.body?.string().orEmpty()
          if (resp.code == 451 || resp.code in 500..599) {
            throw java.io.IOException("Binance HTTP ${resp.code} pada $host")
          }
          if (!resp.isSuccessful) {
            throw IllegalStateException(formatBinanceApiError(bodyStr, resp.code, "Gagal verifikasi izin API Binance"))
          }
          val json = JSONObject(bodyStr)
          val enableSpot = json.optBoolean("enableSpotAndMarginTrading", false)
          val enableWithdraw = json.optBoolean("enableWithdrawals", false)
          val enableInternalTransfer = json.optBoolean("enableInternalTransfer", false)
          val enableUniversalTransfer = json.optBoolean("permitsUniversalTransfer", false)

          TradeOnlySecurityGuard.assertTradeOnlyApiPermissions(
            hasSpotTrade = enableSpot,
            hasWithdraw = enableWithdraw,
            hasTransfer = enableInternalTransfer || enableUniversalTransfer,
          )
          return host
        }
      } catch (sec: SecurityException) {
        throw sec
      } catch (stateErr: IllegalStateException) {
        throw stateErr
      } catch (ioErr: Exception) {
        lastError = ioErr
      }
    }
    throw lastError ?: IllegalStateException("Tidak dapat memverifikasi izin Trade-Only Binance.")
  }

  private fun executeBinanceMarketOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    isBuy: Boolean,
    quoteOrCoinQty: Double,
    refPrice: Double,
    feePct: Double,
    taxPct: Double,
    executionMode: BotExecutionMode,
    clientOrderIdOverride: String? = null,
  ): LiveOrderExecutionResult {
    LiveTradingIsolationGuard.requireLiveSpot(executionMode, "Binance order privat")
    // Re-check API restrictions right before live order placement (single lightweight call)
    val preferredHost = verifyBinanceTradeRestrictionsOnly(credentials)

    val binanceSymbol = pair.replace("/", "").uppercase(Locale.US)
    val symRules = fetchBinanceSymbolRules(binanceSymbol)
      ?: throw IllegalStateException(
        "exchangeInfo Binance gagal dibaca untuk $binanceSymbol; order ditolak (fail-closed, tanpa default).",
      )
    val formattedQty = if (isBuy) {
      val qPrec = symRules.quotePrecision
      val quantizedQuote = quantizeDownToDecimals(quoteOrCoinQty, qPrec)
      if (symRules.minNotional > 0.0 && quantizedQuote < symRules.minNotional) {
        throw IllegalArgumentException(
          "Modal order ${formatDecimalPlain(quantizedQuote, qPrec)} di bawah batas minimum notional Binance (${formatDecimalPlain(symRules.minNotional, qPrec)}) untuk $binanceSymbol.",
        )
      }
      if (quantizedQuote <= 0.0) {
        throw IllegalArgumentException("Modal order Binance tidak valid untuk $binanceSymbol.")
      }
      "quoteOrderQty=${formatDecimalPlain(quantizedQuote, qPrec)}"
    } else {
      // MARKET orders must use MARKET_LOT_SIZE when the exchange publishes it.
      val sellStepSize = binanceMarketStepSize(symRules)
      val sellMinQty = binanceMarketMinQty(symRules)
      val quantized = quantizeToStepSize(quoteOrCoinQty, sellStepSize)
      if (sellMinQty > 0.0 && quantized < sellMinQty) {
        throw IllegalArgumentException(
          "Jumlah koin jual ($quantized) di bawah minimum lot Binance ($sellMinQty) untuk $binanceSymbol.",
        )
      }
      val estNotional = quantized * refPrice
      if (symRules.minNotional > 0.0 && estNotional < symRules.minNotional * 0.98) {
        throw IllegalArgumentException(
          "Nilai jual estimasi (~${formatDecimalPlain(estNotional, 2)}) di bawah batas minimum notional Binance (${symRules.minNotional}) untuk $binanceSymbol.",
        )
      }
      if (quantized <= 0.0) {
        throw IllegalArgumentException("Jumlah koin terlalu kecil untuk lot size $binanceSymbol.")
      }
      "quantity=${formatStepSizePlain(quantized, sellStepSize)}"
    }

    val hostsOrdered = if (preferredHost != null && preferredHost in BINANCE_SIGNED_HOSTS) {
      listOf(preferredHost) + BINANCE_SIGNED_HOSTS.filterNot { it == preferredHost }
    } else {
      BINANCE_SIGNED_HOSTS
    }
    // Binance allows max 36 chars: a UUID is exactly 36 and idempotency-safe.
    val clientOrderId = clientOrderIdOverride?.takeIf { it.isNotBlank() }
      ?: java.util.UUID.randomUUID().toString()

    class TimestampRetry(val original: IllegalStateException) : Exception()

    fun postOrder(host: String): LiveOrderExecutionResult {
      val timestamp = currentBinanceTimestampMs()
      val side = if (isBuy) "BUY" else "SELL"
      val query = "symbol=$binanceSymbol&side=$side&type=MARKET&$formattedQty&newClientOrderId=$clientOrderId&newOrderRespType=FULL&recvWindow=10000&timestamp=$timestamp"
      val sig = hmacSha256Hex(credentials.apiSecret, query)
      val url = "$host/api/v3/order"
      val action = if (isBuy) AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER else AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER
      TradeOnlySecurityGuard.assertEndpointAllowed(url, action)
      val req = Request.Builder()
        .url(url)
        .header("X-MBX-APIKEY", credentials.apiKey)
        .post("$query&signature=$sig".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
        .build()
      return client.newCall(req).execute().use { resp ->
        val bodyStr = resp.body?.string().orEmpty()
        if (isAmbiguousOrderOutcome(resp.code, isNetworkFailure = false)) {
          throw java.io.IOException("Binance HTTP ${resp.code} pada $host (status order ambigu)")
        }
        if (!resp.isSuccessful) {
          val stateErr = IllegalStateException(formatBinanceApiError(bodyStr, resp.code, "Order $side Binance gagal"))
          // -1021 = timestamp outside recvWindow: exchange rejected it before matching.
          if (isBinanceTimestampError(resp.code, bodyStr)) throw TimestampRetry(stateErr)
          throw stateErr
        }
        parseAcceptedOrderOrAmbiguous(Exchange.BINANCE, pair, clientOrderId) {
          parseBinanceOrderExecutionResult(
            rawJson = bodyStr,
            pair = pair,
            isBuy = isBuy,
            quoteOrCoinQty = quoteOrCoinQty,
            refPrice = refPrice,
            feePct = feePct,
            taxPct = taxPct,
            fallbackOrderId = clientOrderId,
            clientOrderId = clientOrderId,
          )
        }
      }
    }

    var lastNetworkErr: Exception? = null
    var timestampRetried = false
    for (host in hostsOrdered) {
      try {
        return postOrder(host)
      } catch (ts: TimestampRetry) {
        if (!timestampRetried) {
          timestampRetried = true
          syncBinanceServerTimeOffset(host)
          try {
            return postOrder(host)
          } catch (second: TimestampRetry) {
            throw second.original
          }
        }
        throw ts.original
      } catch (sec: SecurityException) {
        throw sec
      } catch (inv: InvalidOrderExecutionException) {
        throw AmbiguousOrderException(Exchange.BINANCE, pair, clientOrderId, inv)
      } catch (stateErr: IllegalStateException) {
        throw stateErr
      } catch (ioErr: Exception) {
        lastNetworkErr = ioErr
        // AMBIGUOUS POST: it may already be live on the exchange. Reconcile by
        // clientOrderId, then STOP. Never retry the order on another host.
        val reconciledJson = queryBinanceOrderByClientOrderId(
          credentials = credentials,
          binanceSymbol = binanceSymbol,
          clientOrderId = clientOrderId,
          preferredHost = host,
        )
        if (reconciledJson != null) {
          try {
            return parseBinanceOrderExecutionResult(
              rawJson = reconciledJson,
              pair = pair,
              isBuy = isBuy,
              quoteOrCoinQty = quoteOrCoinQty,
              refPrice = refPrice,
              feePct = feePct,
              taxPct = taxPct,
              fallbackOrderId = clientOrderId,
              clientOrderId = clientOrderId,
            )
          } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Exchange read/parse fallback", err)
            // Order exists but is not fully filled: needs manual/explicit reconcile.
          }
        }
        throw AmbiguousOrderException(Exchange.BINANCE, pair, clientOrderId, ioErr)
      }
    }
    throw lastNetworkErr ?: IllegalStateException("Gagal mengirim order Binance Spot.")
  }

  /**
   * Read-only GET /api/v3/order by origClientOrderId. GET is idempotent, so it
   * may try the fallback hosts; the order POST itself may not.
   */
  private fun queryBinanceOrderByClientOrderId(
    credentials: ExchangeApiCredentials,
    binanceSymbol: String,
    clientOrderId: String,
    preferredHost: String?,
  ): String? {
    val hosts = if (preferredHost != null) {
      listOf(preferredHost) + BINANCE_SIGNED_HOSTS.filterNot { it == preferredHost }
    } else {
      BINANCE_SIGNED_HOSTS
    }
    for (host in hosts.distinct()) {
      val timestamp = currentBinanceTimestampMs()
      val query = "symbol=$binanceSymbol&origClientOrderId=$clientOrderId&recvWindow=10000&timestamp=$timestamp"
      val sig = hmacSha256Hex(credentials.apiSecret, query)
      val url = "$host/api/v3/order?$query&signature=$sig"
      try {
        TradeOnlySecurityGuard.assertEndpointAllowed(url, AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER)
        val req = Request.Builder()
          .url(url)
          .header("X-MBX-APIKEY", credentials.apiKey)
          .get()
          .build()
        client.newCall(req).execute().use { resp ->
          val bodyStr = resp.body?.string().orEmpty()
          if (resp.isSuccessful) return bodyStr
          // -2013 is a definitive lookup payload, not a transport failure.
          if (bodyStr.contains("-2013") || bodyStr.contains("Order does not exist", ignoreCase = true)) {
            return bodyStr
          }
          // 429/5xx are retryable for this idempotent read; other codes are definitive.
          if (resp.code != 429 && resp.code !in 500..599) return null
        }
      } catch (sec: SecurityException) {
        throw sec
      } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Exchange read/parse fallback", err)
        // Try the next host for the read-only status query.
      }
    }
    return null
  }

  private fun fetchBinanceSymbolRules(binanceSymbol: String): BinanceSymbolRules? {
    binanceRuleCache[binanceSymbol]?.let { return it }
    return try {
      val req = Request.Builder()
        .url("https://data-api.binance.vision/api/v3/exchangeInfo?symbol=$binanceSymbol")
        .get()
        .build()
      executeIdempotentGetWithBackoff(req).use { resp ->
        if (!resp.isSuccessful) return null
        val symbols = JSONObject(resp.body?.string().orEmpty()).optJSONArray("symbols") ?: return null
        if (symbols.length() == 0) return null
        val symObj = symbols.getJSONObject(0)
        val quotePrec = symObj.optInt("quoteAssetPrecision", 2).coerceIn(0, 8)
        val filters = symObj.optJSONArray("filters") ?: return null
        var stepSize: String? = null
        var minQty = 0.0
        var minNotional = 0.0
        var marketStepSize: String? = null
        var marketMinQty = 0.0
        var tickSize: String? = null
        for (i in 0 until filters.length()) {
          val f = filters.getJSONObject(i)
          when (f.optString("filterType")) {
            "LOT_SIZE" -> {
              stepSize = f.optString("stepSize").takeIf { it.isNotBlank() }
              minQty = f.optString("minQty").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            }
            "MARKET_LOT_SIZE" -> {
              marketStepSize = f.optString("stepSize").takeIf { it.isNotBlank() }
              marketMinQty = f.optString("minQty").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            }
            "PRICE_FILTER" -> {
              tickSize = f.optString("tickSize").takeIf { it.isNotBlank() && it.toDoubleOrNull()?.let { t -> t > 0.0 } == true }
            }
            "NOTIONAL", "MIN_NOTIONAL" -> {
              minNotional = f.optString("minNotional").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: minNotional
            }
          }
        }
        BinanceSymbolRules(
          stepSize = stepSize,
          minQty = minQty,
          minNotional = minNotional,
          quotePrecision = quotePrec,
          marketStepSize = marketStepSize,
          marketMinQty = marketMinQty,
          tickSize = tickSize,
        ).also { binanceRuleCache[binanceSymbol] = it }
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Exchange read/parse fallback", err)
      null
    }
  }

  private fun verifyIndodaxSpotAccount(
    credentials: ExchangeApiCredentials,
    quoteCurrency: String,
  ): LiveApiConnectionStatus {
    val url = "https://indodax.com/tapi"
    val quoteKey = quoteCurrency.trim().lowercase(Locale.US).ifBlank { "idr" }
    val quoteUpper = quoteKey.uppercase(Locale.US)

    var retriedTimeSync = false
    while (true) {
      val nonce = nextIndodaxNonce()
      val params = "method=getInfo&nonce=$nonce"
      val sig = hmacSha512Hex(credentials.apiSecret, params)

      TradeOnlySecurityGuard.assertEndpointAllowed(url, AllowedTradeOnlyAction.CHECK_API_PERMISSIONS, indodaxMethod = "getInfo")
      val req = Request.Builder()
        .url(url)
        .header("Key", credentials.apiKey)
        .header("Sign", sig)
        .post(params.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
        .build()

      var shouldRetry = false
      val spotHoldings = client.newCall(req).execute().use { resp ->
        val bodyStr = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          throw IllegalStateException("Gagal terhubung ke Indodax Trade API (HTTP ${resp.code})")
        }
        val json = JSONObject(bodyStr)
        if (json.optInt("success", 0) != 1) {
          val rawErr = json.optString("error", "API Key/Secret Indodax ditolak")
          if (!retriedTimeSync && rawErr.contains("nonce", ignoreCase = true)) {
            syncIndodaxServerTimeOffset()
            shouldRetry = true
            return@use emptyList()
          }
          throw IllegalStateException(formatIndodaxApiError(rawErr))
        }
        parseIndodaxSpotHoldings(bodyStr, quoteUpper)
      }
      if (shouldRetry) {
        retriedTimeSync = true
        continue
      }

      val quoteBalance = spotHoldings.firstOrNull { it.asset.equals(quoteUpper, ignoreCase = true) }?.freeQty ?: 0.0
      return LiveApiConnectionStatus(
        exchange = Exchange.INDODAX,
        isConnected = true,
        isVerifiedTradeOnly = true,
        permissionVerification = PermissionVerification.USER_ATTESTED_ONLY,
        hasForbiddenWithdrawOrTransferPermission = false,
        maskedApiKey = com.example.data.local.SecureApiCredentialStore.maskApiKey(credentials.apiKey),
        quoteBalanceAvailable = quoteBalance,
        quoteCurrency = quoteUpper,
        spotHoldings = spotHoldings,
        verificationMessage = "TERHUBUNG: Izin Trade-Only Indodax diatesti pengguna (tidak diverifikasi otomatis). Pastikan API hanya Buy/Sell tanpa Withdraw/Transfer dan gunakan IP whitelist.",
        verifiedAtMillis = System.currentTimeMillis(),
      )
    }
  }

  private fun executeIndodaxTradeOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    isBuy: Boolean,
    quoteOrCoinQty: Double,
    refPrice: Double,
    feePct: Double,
    taxPct: Double,
    executionMode: BotExecutionMode,
    referenceTimestampMs: Long,
    bestBidPrice: Double,
    bestAskPrice: Double,
    maxPriceAgeMs: Long,
    maxSlippagePct: Double,
    clientOrderIdOverride: String? = null,
  ): LiveOrderExecutionResult {
    LiveTradingIsolationGuard.requireLiveSpot(executionMode, "Indodax order privat")
    val marketGuard = IndodaxMarketOrderGuard.evaluate(
      isBuy = isBuy,
      referencePrice = refPrice,
      referencePriceTimestampMs = referenceTimestampMs,
      nowMillis = System.currentTimeMillis(),
      maxPriceAgeMs = maxPriceAgeMs,
      bestBidPrice = bestBidPrice,
      bestAskPrice = bestAskPrice,
      maxSlippagePct = maxSlippagePct,
    )
    if (!marketGuard.allowed) {
      throw IllegalStateException(marketGuard.reason)
    }
    val url = "https://indodax.com/tapi"
    val base = pair.substringBefore('/').trim().lowercase(Locale.US)
    val quote = pair.substringAfter('/', "idr").trim().lowercase(Locale.US)
    val indodaxPair = "${base}_$quote"
    val indodaxCompact = "${base}$quote"
    val pairRules = fetchIndodaxPairRules(indodaxCompact)
    val nonce = nextIndodaxNonce()
    val type = if (isBuy) "buy" else "sell"
    val orderPrice = marketGuard.expectedPrice
    val priceParam = formatIndodaxPriceParam(orderPrice, quote, pairRules?.pricePrecision)
    val effectivePriceVal = priceParam.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 }
      ?: throw IllegalArgumentException("Harga order Indodax terlalu kecil atau tidak valid.")
    val amountField = if (isBuy) quote else base
    val amountVal = if (isBuy) {
      val formattedQuote = formatIndodaxQuoteAmount(quoteOrCoinQty, quote, pairRules?.quotePrecision)
      val numericQuote = formattedQuote.toDoubleOrNull() ?: 0.0
      if (pairRules != null && pairRules.minQuoteAmount > 0.0 && numericQuote < pairRules.minQuoteAmount) {
        throw IllegalArgumentException(
          "Modal beli ($formattedQuote ${quote.uppercase(Locale.US)}) di bawah batas minimum Indodax (${pairRules.minQuoteAmount} ${quote.uppercase(Locale.US)}) untuk $pair.",
        )
      }
      formattedQuote
    } else {
      val formattedCoin = formatIndodaxSellCoinAmount(
        SellQtyPolicy.forExchange(quoteOrCoinQty, Exchange.INDODAX),
        pairRules?.volumePrecision,
      )
      val numericCoin = formattedCoin.toDoubleOrNull() ?: 0.0
      if (pairRules != null && pairRules.minCoinAmount > 0.0 && numericCoin < pairRules.minCoinAmount) {
        throw IllegalArgumentException(
          "Jumlah koin jual ($formattedCoin ${base.uppercase(Locale.US)}) di bawah batas minimum Indodax (${pairRules.minCoinAmount} ${base.uppercase(Locale.US)}) untuk $pair.",
        )
      }
      formattedCoin
    }

    // Official Indodax private API: client_order_id max 36, alphanumeric/_/-.
    val clientOrderId = clientOrderIdOverride?.takeIf { it.isNotBlank() }
      ?: ("qp" + java.util.UUID.randomUUID().toString().replace("-", ""))
    val params = "method=trade&nonce=$nonce&pair=$indodaxPair&type=$type&order_type=market&price=$priceParam&$amountField=$amountVal&client_order_id=$clientOrderId"
    val sig = hmacSha512Hex(credentials.apiSecret, params)

    val action = if (isBuy) AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER else AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER
    TradeOnlySecurityGuard.assertEndpointAllowed(url, action, indodaxMethod = "trade")

    val req = Request.Builder()
      .url(url)
      .header("Key", credentials.apiKey)
      .header("Sign", sig)
      .post(params.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
      .build()

    // [K2] After POST is dispatched, ANY exception other than an explicit exchange
    // rejection MUST become AmbiguousOrderException so callers never double-buy.
    return try {
      client.newCall(req).execute().use { resp ->
        val bodyStr = try {
          resp.body?.string().orEmpty()
        } catch (io: Exception) {
          throw AmbiguousOrderException(Exchange.INDODAX, pair, clientOrderId, io)
        }
        if (isAmbiguousOrderOutcome(resp.code, isNetworkFailure = false)) {
          throw AmbiguousOrderException(
            Exchange.INDODAX,
            pair,
            clientOrderId,
            java.io.IOException("HTTP ${resp.code} pada POST order Indodax"),
          )
        }
        if (!resp.isSuccessful) {
          throw IllegalStateException("Order Indodax gagal (HTTP ${resp.code})")
        }
        val json = try {
          JSONObject(bodyStr)
        } catch (parseErr: Exception) {
          throw AmbiguousOrderException(Exchange.INDODAX, pair, clientOrderId, parseErr)
        }
        if (json.optInt("success", 0) != 1) {
          throw IllegalStateException(formatIndodaxApiError(json.optString("error", "Order Spot Indodax ditolak")))
        }
        parseAcceptedOrderOrAmbiguous(Exchange.INDODAX, pair, clientOrderId) {
          parseIndodaxOrderExecutionResult(
            rawJson = bodyStr,
            pair = pair,
            isBuy = isBuy,
            submittedAmount = amountVal.toDoubleOrNull() ?: quoteOrCoinQty,
            submittedOrderPrice = effectivePriceVal,
            refPrice = refPrice,
            feePct = feePct,
            taxPct = taxPct,
            fallbackOrderId = "idx-$nonce",
            clientOrderId = clientOrderId,
          )
        }
      }
    } catch (amb: AmbiguousOrderException) {
      throw amb
    } catch (inv: InvalidOrderExecutionException) {
      throw AmbiguousOrderException(Exchange.INDODAX, pair, clientOrderId, inv)
    } catch (rejected: IllegalStateException) {
      throw rejected
    } catch (other: Exception) {
      throw AmbiguousOrderException(Exchange.INDODAX, pair, clientOrderId, other)
    }
  }

  private fun fetchIndodaxPairRules(compactPairLower: String): IndodaxPairRules? {
    indodaxRuleCache[compactPairLower]?.let { return it }
    return try {
      val req = Request.Builder().url("https://indodax.com/api/pairs").get().build()
      executeIdempotentGetWithBackoff(req).use { resp ->
        if (!resp.isSuccessful) return null
        val arr = org.json.JSONArray(resp.body?.string().orEmpty())
        for (i in 0 until arr.length()) {
          val obj = arr.optJSONObject(i) ?: continue
          val id = obj.optString("id").lowercase(Locale.US)
          val sym = obj.optString("symbol").lowercase(Locale.US)
          val traded = obj.optString("traded_currency").lowercase(Locale.US)
          val base = obj.optString("base_currency").lowercase(Locale.US)
          val key = id.ifBlank { sym.ifBlank { "$traded$base" } }
          if (key.isNotBlank()) {
            val rules = IndodaxPairRules(
              pricePrecision = obj.optInt("price_precision", if (base == "idr") 0 else 4).coerceIn(0, 8),
              volumePrecision = obj.optInt("volume_precision", 8).coerceIn(0, 8),
              quotePrecision = if (base == "idr") 0 else 4,
              minQuoteAmount = obj.optDouble("trade_min_base_currency", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
              minCoinAmount = obj.optDouble("trade_min_traded_currency", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            )
            indodaxRuleCache[key] = rules
          }
        }
        indodaxRuleCache[compactPairLower]
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Exchange read/parse fallback", err)
      null
    }
  }

  private fun verifyHtxSpotAccount(credentials: ExchangeApiCredentials): LiveApiConnectionStatus {
    val spotAccountId = fetchHtxSpotAccountId(credentials, AllowedTradeOnlyAction.CHECK_API_PERMISSIONS)

    val balPath = "/v1/account/accounts/$spotAccountId/balance"
    val signedBalUrl = buildHtxSignedUrl("GET", HTX_HOST, balPath, credentials)
    TradeOnlySecurityGuard.assertEndpointAllowed(signedBalUrl, AllowedTradeOnlyAction.READ_SPOT_BALANCE)

    val spotHoldings = client.newCall(Request.Builder().url(signedBalUrl).get().build()).execute().use { resp ->
      val bodyStr = resp.body?.string().orEmpty()
      if (!resp.isSuccessful) {
        throw IllegalStateException(formatHtxApiError(bodyStr, resp.code, "Gagal membaca saldo Spot HTX"))
      }
      val json = JSONObject(bodyStr)
      if (!json.optString("status").equals("ok", ignoreCase = true)) {
        throw IllegalStateException(formatHtxApiError(bodyStr, resp.code, "Gagal membaca saldo Spot HTX"))
      }
      parseHtxSpotHoldings(bodyStr)
    }
    val usdtAvail = spotHoldings.firstOrNull { it.asset.equals("USDT", ignoreCase = true) }?.freeQty ?: 0.0

    return LiveApiConnectionStatus(
      exchange = Exchange.HTX,
      isConnected = true,
      isVerifiedTradeOnly = true,
      permissionVerification = PermissionVerification.USER_ATTESTED_ONLY,
      hasForbiddenWithdrawOrTransferPermission = false,
      maskedApiKey = com.example.data.local.SecureApiCredentialStore.maskApiKey(credentials.apiKey),
      quoteBalanceAvailable = usdtAvail,
      quoteCurrency = "USDT",
      spotHoldings = spotHoldings,
      verificationMessage = "TERHUBUNG: Izin Trade-Only HTX #$spotAccountId diatesti pengguna (tidak diverifikasi otomatis). Pastikan API hanya Buy/Sell tanpa Withdraw/Transfer dan gunakan IP whitelist.",
      verifiedAtMillis = System.currentTimeMillis(),
    )
  }

  private fun fetchHtxSpotAccountId(
    credentials: ExchangeApiCredentials,
    action: AllowedTradeOnlyAction,
  ): String {
    var retriedTimeSync = false
    while (true) {
      val accountsPath = "/v1/account/accounts"
      val signedAccountsUrl = buildHtxSignedUrl("GET", HTX_HOST, accountsPath, credentials)
      TradeOnlySecurityGuard.assertEndpointAllowed(signedAccountsUrl, action)

      var shouldRetry = false
      val accountId = client.newCall(Request.Builder().url(signedAccountsUrl).get().build()).execute().use { resp ->
        val bodyStr = resp.body?.string().orEmpty()
        if (!resp.isSuccessful) {
          val errCode = runCatching { JSONObject(bodyStr).optString("err-code") }.getOrDefault("")
          if (!retriedTimeSync && errCode.contains("signature", ignoreCase = true)) {
            syncHtxServerTimeOffset()
            shouldRetry = true
            return@use null
          }
          throw IllegalStateException(formatHtxApiError(bodyStr, resp.code, "Gagal terhubung ke akun Spot HTX"))
        }
        val json = JSONObject(bodyStr)
        if (!json.optString("status").equals("ok", ignoreCase = true)) {
          val errCode = json.optString("err-code")
          if (!retriedTimeSync && errCode.contains("signature", ignoreCase = true)) {
            syncHtxServerTimeOffset()
            shouldRetry = true
            return@use null
          }
          throw IllegalStateException(formatHtxApiError(bodyStr, resp.code, "API Key HTX ditolak"))
        }
        val arr = json.optJSONArray("data")
        var foundId: String? = null
        if (arr != null) {
          for (i in 0 until arr.length()) {
            val acc = arr.getJSONObject(i)
            if (acc.optString("type").equals("spot", ignoreCase = true)) {
              foundId = acc.optLong("id").toString()
              break
            }
          }
        }
        foundId ?: throw IllegalStateException("Akun Spot HTX tidak ditemukan pada API Key ini.")
      }
      if (shouldRetry) {
        retriedTimeSync = true
        continue
      }
      if (accountId != null) return accountId
    }
  }

  private fun executeHtxMarketOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    isBuy: Boolean,
    quoteOrCoinQty: Double,
    refPrice: Double,
    feePct: Double,
    taxPct: Double,
    executionMode: BotExecutionMode,
    clientOrderIdOverride: String? = null,
  ): LiveOrderExecutionResult {
    LiveTradingIsolationGuard.requireLiveSpot(executionMode, "HTX order privat")
    val spotAccountId = fetchHtxSpotAccountId(credentials, AllowedTradeOnlyAction.READ_SPOT_BALANCE)

    val orderPath = "/v1/order/orders/place"
    val signedOrderUrl = buildHtxSignedUrl("POST", HTX_HOST, orderPath, credentials)
    val action = if (isBuy) AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER else AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER
    TradeOnlySecurityGuard.assertEndpointAllowed(signedOrderUrl, action)

    val symbol = pair.replace("/", "").lowercase(Locale.US)
    val rules = fetchHtxSymbolRules(symbol) ?: HtxSymbolRules()
    val safeSellQty = SellQtyPolicy.forExchange(quoteOrCoinQty, Exchange.HTX)
    val formattedOrderAmount = if (isBuy) {
      val buyAmount = quantizeDownToDecimals(quoteOrCoinQty, rules.valuePrecision)
      if (rules.minOrderValue > 0.0 && buyAmount < rules.minOrderValue) {
        throw IllegalArgumentException(
          "Nominal modal ($buyAmount USDT) di bawah minimum order HTX (${rules.minOrderValue} USDT) untuk $symbol.",
        )
      }
      if (buyAmount <= 0.0) {
        throw IllegalArgumentException("Nominal modal terlalu kecil untuk minimum presisi HTX ($symbol).")
      }
      formatDecimalPlain(buyAmount, rules.valuePrecision)
    } else {
      val sellAmount = quantizeDownToDecimals(safeSellQty, rules.amountPrecision)
      if (rules.minOrderAmt > 0.0 && sellAmount < rules.minOrderAmt) {
        throw IllegalArgumentException(
          "Jumlah koin jual ($sellAmount) di bawah minimum order HTX (${rules.minOrderAmt}) untuk $symbol.",
        )
      }
      if (rules.minOrderValue > 0.0 && (sellAmount * refPrice) < rules.minOrderValue * 0.98) {
        throw IllegalArgumentException(
          "Nilai jual estimasi di bawah minimum order HTX (${rules.minOrderValue} USDT) untuk $symbol.",
        )
      }
      if (sellAmount <= 0.0) {
        throw IllegalArgumentException("Jumlah koin terlalu kecil untuk presisi jual HTX ($symbol).")
      }
      formatDecimalPlain(sellAmount, rules.amountPrecision)
    }

    // Official HTX Spot API supports client-order-id on place order.
    val clientOrderId = clientOrderIdOverride?.takeIf { it.isNotBlank() }
      ?: ("qp" + java.util.UUID.randomUUID().toString().replace("-", ""))
    val payload = JSONObject().apply {
      put("account-id", spotAccountId)
      put("symbol", symbol)
      put("type", if (isBuy) "buy-market" else "sell-market")
      put("amount", formattedOrderAmount)
      put("client-order-id", clientOrderId)
    }

    val req = Request.Builder()
      .url(signedOrderUrl)
      .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
      .build()

    // [K2] After POST is dispatched, ANY exception other than an explicit exchange
    // rejection MUST become AmbiguousOrderException so callers never double-buy.
    val orderId = try {
      client.newCall(req).execute().use { resp ->
        val bodyStr = try {
          resp.body?.string().orEmpty()
        } catch (io: Exception) {
          throw AmbiguousOrderException(Exchange.HTX, pair, clientOrderId, io)
        }
        if (isAmbiguousOrderOutcome(resp.code, isNetworkFailure = false)) {
          throw AmbiguousOrderException(
            Exchange.HTX,
            pair,
            clientOrderId,
            java.io.IOException("HTTP ${resp.code} pada POST order HTX"),
          )
        }
        if (!resp.isSuccessful) {
          throw IllegalStateException(formatHtxApiError(bodyStr, resp.code, "Order HTX gagal"))
        }
        val json = try {
          JSONObject(bodyStr)
        } catch (parseErr: Exception) {
          throw AmbiguousOrderException(Exchange.HTX, pair, clientOrderId, parseErr)
        }
        if (!json.optString("status").equals("ok", ignoreCase = true)) {
          throw IllegalStateException(formatHtxApiError(bodyStr, resp.code, "Order Spot HTX ditolak"))
        }
        json.optString("data", clientOrderId)
      }
    } catch (amb: AmbiguousOrderException) {
      throw amb
    } catch (inv: InvalidOrderExecutionException) {
      throw AmbiguousOrderException(Exchange.HTX, pair, clientOrderId, inv)
    } catch (rejected: IllegalStateException) {
      throw rejected
    } catch (other: Exception) {
      throw AmbiguousOrderException(Exchange.HTX, pair, clientOrderId, other)
    }

    // Read actual filled amounts via read-only order status endpoint (with ambiguous guard after POST)
    return try {
      val fillJson = fetchHtxOrderDetailsJson(credentials, orderId)
      val submittedNumeric = formattedOrderAmount.toDoubleOrNull() ?: if (isBuy) quoteOrCoinQty else safeSellQty
      parseAcceptedOrderOrAmbiguous(Exchange.HTX, pair, clientOrderId) {
        parseHtxOrderExecutionResult(
          orderDetailJson = fillJson,
          pair = pair,
          isBuy = isBuy,
          orderId = orderId,
          submittedAmount = submittedNumeric,
          refPrice = refPrice,
          feePct = feePct,
          taxPct = taxPct,
        ).copy(clientOrderId = clientOrderId)
      }
    } catch (amb: AmbiguousOrderException) {
      throw amb
    } catch (other: Exception) {
      throw AmbiguousOrderException(Exchange.HTX, pair, clientOrderId, other)
    }
  }

  private fun fetchHtxSymbolRules(symbolLower: String): HtxSymbolRules? {
    htxRuleCache[symbolLower]?.let { return it }
    return try {
      val req = Request.Builder()
        .url("$HTX_HOST/v1/common/symbols")
        .get()
        .build()
      executeIdempotentGetWithBackoff(req).use { resp ->
        if (!resp.isSuccessful) return null
        val data = JSONObject(resp.body?.string().orEmpty()).optJSONArray("data") ?: return null
        for (i in 0 until data.length()) {
          val obj = data.optJSONObject(i) ?: continue
          val sym = obj.optString("symbol").lowercase(Locale.US)
          if (sym.isNotBlank()) {
            val rules = HtxSymbolRules(
              amountPrecision = obj.optInt("amount-precision", 4).coerceIn(0, 8),
              valuePrecision = obj.optInt("value-precision", 2).coerceIn(0, 8),
              minOrderAmt = obj.optDouble("min-order-amt", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
              minOrderValue = obj.optDouble("min-order-value", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            )
            htxRuleCache[sym] = rules
          }
        }
        htxRuleCache[symbolLower]
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Exchange read/parse fallback", err)
      null
    }
  }

  private fun fetchHtxOrderDetailsJson(
    credentials: ExchangeApiCredentials,
    orderId: String,
  ): String? {
    val cleanId = orderId.trim()
    if (!cleanId.all { it.isDigit() }) return null
    val path = "/v1/order/orders/$cleanId"
    return runCatching {
      repeat(2) { attempt ->
        if (attempt > 0) Thread.sleep(220L)
        val signedUrl = buildHtxSignedUrl("GET", HTX_HOST, path, credentials)
        TradeOnlySecurityGuard.assertEndpointAllowed(signedUrl, AllowedTradeOnlyAction.READ_SPOT_BALANCE)
        client.newCall(Request.Builder().url(signedUrl).get().build()).execute().use { resp ->
          val body = resp.body?.string().orEmpty()
          if (resp.isSuccessful && body.isNotBlank()) {
            val data = JSONObject(body).optJSONObject("data")
            val fieldAmt = data?.optString("field-amount")?.toDoubleOrNull() ?: 0.0
            if (fieldAmt > 0.0 || attempt == 1) {
              return@runCatching body
            }
          }
        }
      }
      null
    }.getOrNull()
  }

  private fun buildHtxSignedUrl(
    method: String,
    host: String,
    path: String,
    credentials: ExchangeApiCredentials,
    extraParams: Map<String, String> = emptyMap(),
  ): String {
    val timestamp = currentHtxTimestampString()
    val params = sortedMapOf(
      "AccessKeyId" to credentials.apiKey,
      "SignatureMethod" to "HmacSHA256",
      "SignatureVersion" to "2",
      "Timestamp" to timestamp,
    )
    extraParams.forEach { (k, v) -> params[k] = v }
    val canonicalQuery = params.entries.joinToString("&") { (k, v) ->
      "${urlEncode(k)}=${urlEncode(v)}"
    }
    val hostOnly = host.removePrefix("https://").removePrefix("http://")
    val payloadToSign = "$method\n$hostOnly\n$path\n$canonicalQuery"
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(credentials.apiSecret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
    val sigBytes = mac.doFinal(payloadToSign.toByteArray(StandardCharsets.UTF_8))
    val sigB64 = Base64.encodeToString(sigBytes, Base64.NO_WRAP)
    return "$host$path?$canonicalQuery&Signature=${urlEncode(sigB64)}"
  }

  private fun urlEncode(value: String): String =
    URLEncoder.encode(value, "UTF-8")
      .replace("+", "%20")
      .replace("*", "%2A")
      .replace("%7E", "~")

  private fun hmacSha256Hex(secret: String, data: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
    return mac.doFinal(data.toByteArray(StandardCharsets.UTF_8)).joinToString("") {
      String.format(Locale.US, "%02x", it)
    }
  }

  private fun hmacSha512Hex(secret: String, data: String): String {
    val mac = Mac.getInstance("HmacSHA512")
    mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA512"))
    return mac.doFinal(data.toByteArray(StandardCharsets.UTF_8)).joinToString("") {
      String.format(Locale.US, "%02x", it)
    }
  }

  private fun formatDecimalPlain(value: Double, decimals: Int): String =
    String.format(Locale.US, "%.${decimals}f", value)

  private fun parseJsonMsg(body: String, fallback: String): String {
    return try {
      val obj = JSONObject(body)
      obj.optString("msg").takeIf { it.isNotBlank() } ?: fallback
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Exchange read/parse fallback", err)
      fallback
    }
  }

  private fun formatIndodaxApiError(rawError: String): String {
    val clean = rawError.trim().ifBlank { "API Key/Secret Indodax ditolak" }
    return when {
      clean.contains("bad sign", ignoreCase = true) ->
        "Tanda tangan Indodax ditolak (bad sign). Periksa kembali API Key & Secret Key (jangan tertukar, pastikan tanpa spasi/baris baru tersembunyi, dan aktifkan izin View + Trade di Indodax)."
      clean.contains("invalid_key", ignoreCase = true) || clean.contains("invalid key", ignoreCase = true) ->
        "API Key Indodax tidak dikenal. Pastikan Key dari menu Trade API Indodax sudah benar & aktif."
      clean.contains("nonce", ignoreCase = true) ->
        "Nonce Indodax tidak sinkron. Ketuk ulang Verifikasi atau buat API Key khusus untuk aplikasi ini."
      else -> clean
    }
  }

  private fun formatBinanceApiError(body: String, httpCode: Int, fallback: String): String {
    val obj = runCatching { JSONObject(body) }.getOrNull()
    val code = obj?.optInt("code", 0) ?: 0
    val msg = obj?.optString("msg")?.takeIf { it.isNotBlank() } ?: "$fallback (HTTP $httpCode)"
    return when (code) {
      -1022 -> "Tanda tangan Binance ditolak (Signature invalid). Periksa Secret Key Anda — pastikan tidak tertukar atau terpotong."
      -1021 -> "Jam perangkat tidak sinkron dengan server Binance (-1021). Aktifkan waktu otomatis pada HP lalu coba lagi."
      -2015 -> "API Key Binance ditolak / izin kurang / terblokir IP (-2015). Pastikan izin Read + Spot Trading aktif (tanpa Withdraw)."
      else -> msg
    }
  }

  private fun formatHtxApiError(body: String, httpCode: Int, fallback: String): String {
    val obj = runCatching { JSONObject(body) }.getOrNull()
    val errCode = obj?.optString("err-code").orEmpty()
    val errMsg = obj?.optString("err-msg").orEmpty()
    return when {
      errCode.contains("signature", ignoreCase = true) ->
        "Tanda tangan HTX ditolak ($errCode). Periksa Access Key & Secret Key serta pastikan jam HP sinkron otomatis."
      errMsg.isNotBlank() -> errMsg
      else -> "$fallback (HTTP $httpCode)"
    }
  }

  /**
   * Private Spot cancel by clientOrderId/orderId. Never retries across hosts on ambiguity
   * (a cancel may already have reached the exchange). Fail-closed: [SpotOrderCancelStatus.UNCERTAIN]
   * means the caller keeps the PendingOrder active.
   */
  suspend fun cancelSpotOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    clientOrderId: String,
    orderId: String = "",
    side: String = "",
    openCoinQty: Double = 0.0,
    openQuoteAmount: Double = 0.0,
    executionMode: BotExecutionMode,
  ): SpotOrderCancelResult = withContext(Dispatchers.IO) {
    LiveTradingIsolationGuard.requireLiveSpot(executionMode, "CANCEL order privat")
    val clean = cleanCreds(credentials)
    if (clientOrderId.isBlank() && orderId.isBlank()) {
      return@withContext uncertainCancel(
        clean.exchange, clientOrderId, orderId, openCoinQty, openQuoteAmount,
        "Identitas order kosong; tidak ada yang dibatalkan.",
      )
    }
    when (clean.exchange) {
      Exchange.BINANCE -> cancelBinanceOrder(clean, pair, clientOrderId, orderId, side, openCoinQty, openQuoteAmount)
      Exchange.HTX -> cancelHtxOrder(clean, clientOrderId, orderId, side, openCoinQty, openQuoteAmount)
      Exchange.INDODAX -> cancelIndodaxOrder(clean, pair, clientOrderId, orderId, side, openCoinQty, openQuoteAmount)
    }
  }

  private fun uncertainCancel(
    exchange: Exchange,
    clientOrderId: String,
    orderId: String,
    openCoinQty: Double,
    openQuoteAmount: Double,
    message: String,
  ): SpotOrderCancelResult = SpotOrderCancelResult(
    exchange = exchange,
    clientOrderId = clientOrderId,
    orderId = orderId,
    status = SpotOrderCancelStatus.UNCERTAIN,
    remainingOpenQty = when {
      openCoinQty.isFinite() && openCoinQty > 0.0 -> openCoinQty
      openQuoteAmount.isFinite() && openQuoteAmount > 0.0 -> openQuoteAmount
      else -> 0.0
    },
    message = message,
  )

  private fun remainingOpenQty(
    side: String,
    openCoinQty: Double,
    openQuoteAmount: Double,
    executedCoinQty: Double,
    executedQuoteAmount: Double,
  ): Double {
    val coinRemaining = (openCoinQty - executedCoinQty).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    val quoteRemaining = (openQuoteAmount - executedQuoteAmount).takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0
    return when {
      side.equals("SELL", ignoreCase = true) -> coinRemaining
      side.equals("BUY", ignoreCase = true) -> quoteRemaining
      openCoinQty > 0.0 -> coinRemaining
      else -> quoteRemaining
    }
  }

  private fun cancelBinanceOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    clientOrderId: String,
    orderId: String,
    side: String,
    openCoinQty: Double,
    openQuoteAmount: Double,
  ): SpotOrderCancelResult {
    val symbol = pair.replace("/", "").uppercase(Locale.US)
    val idParam = when {
      clientOrderId.isNotBlank() -> "origClientOrderId=$clientOrderId"
      orderId.isNotBlank() -> "orderId=$orderId"
      else -> return uncertainCancel(Exchange.BINANCE, clientOrderId, orderId, openCoinQty, openQuoteAmount, "Binance butuh clientOrderId/orderId.")
    }
    val host = BINANCE_SIGNED_HOSTS.first()
    val timestamp = currentBinanceTimestampMs()
    val query = "symbol=$symbol&$idParam&recvWindow=10000&timestamp=$timestamp"
    val signature = hmacSha256Hex(credentials.apiSecret, query)
    val url = "$host/api/v3/order?$query&signature=$signature"
    TradeOnlySecurityGuard.assertEndpointAllowed(
      url,
      AllowedTradeOnlyAction.CANCEL_SPOT_ORDER,
      httpMethod = "DELETE",
    )
    val request = Request.Builder()
      .url(url)
      .header("X-MBX-APIKEY", credentials.apiKey)
      .delete()
      .build()
    return try {
      client.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
          uncertainCancel(
            Exchange.BINANCE, clientOrderId, orderId, openCoinQty, openQuoteAmount,
            "Binance cancel HTTP ${response.code}: ${formatBinanceApiError(body, response.code, "Cancel ditolak")}",
          )
        } else {
          val json = runCatching { JSONObject(body) }.getOrNull()
          if (json == null) {
            uncertainCancel(Exchange.BINANCE, clientOrderId, orderId, openCoinQty, openQuoteAmount, "JSON cancel Binance rusak.")
          } else {
            val status = json.optString("status").trim().uppercase(Locale.US)
            when {
              status == "FILLED" -> uncertainCancel(
                Exchange.BINANCE, clientOrderId, orderId, openCoinQty, openQuoteAmount,
                "Order sudah FILLED; rekonsiliasi sebagai fill, bukan cancel.",
              )
              status == "PENDING_CANCEL" -> uncertainCancel(
                Exchange.BINANCE, clientOrderId, orderId, openCoinQty, openQuoteAmount,
                "Cancel Binance belum final (PENDING_CANCEL); order bisa masih aktif.",
              )
              status !in setOf("CANCELED", "EXPIRED") -> uncertainCancel(
                Exchange.BINANCE, clientOrderId, orderId, openCoinQty, openQuoteAmount,
                "Status cancel Binance ${status.ifBlank { "UNKNOWN" }} belum pasti.",
              )
              else -> {
                val execCoin = json.optString("executedQty").toDoubleOrNull()
                  ?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                val execQuote = json.optString("cummulativeQuoteQty").toDoubleOrNull()
                  ?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                var makerFills = 0
                var takerFills = 0
                val fills = json.optJSONArray("fills")
                if (fills != null) {
                  for (i in 0 until fills.length()) {
                    val fill = fills.optJSONObject(i) ?: continue
                    if (!fill.has("isMaker")) continue
                    if (fill.optBoolean("isMaker")) makerFills++ else takerFills++
                  }
                }
                SpotOrderCancelResult(
                  exchange = Exchange.BINANCE,
                  clientOrderId = clientOrderId,
                  orderId = json.optString("orderId").ifBlank { orderId },
                  status = SpotOrderCancelStatus.CANCELED,
                  executedCoinQty = execCoin,
                  executedQuoteAmount = execQuote,
                  remainingOpenQty = remainingOpenQty(side, openCoinQty, openQuoteAmount, execCoin, execQuote),
                  isMaker = makerFills > 0 && takerFills == 0,
                  message = "Binance cancel $status.",
                )
              }
            }
          }
        }
      }
    } catch (security: SecurityException) {
      throw security
    } catch (err: Exception) {
      uncertainCancel(
        Exchange.BINANCE, clientOrderId, orderId, openCoinQty, openQuoteAmount,
        "Cancel Binance ambigu: ${err.message}",
      )
    }
  }

  private fun cancelHtxOrder(
    credentials: ExchangeApiCredentials,
    clientOrderId: String,
    orderId: String,
    side: String,
    openCoinQty: Double,
    openQuoteAmount: Double,
  ): SpotOrderCancelResult {
    val id = orderId.takeIf { it.isNotBlank() }
      ?: return uncertainCancel(Exchange.HTX, clientOrderId, orderId, openCoinQty, openQuoteAmount, "HTX butuh orderId untuk cancel.")
    val path = "/v1/order/orders/$id/submitcancel"
    val url = buildHtxSignedUrl("POST", HTX_HOST, path, credentials)
    TradeOnlySecurityGuard.assertEndpointAllowed(
      url,
      AllowedTradeOnlyAction.CANCEL_SPOT_ORDER,
      httpMethod = "POST",
    )
    val request = Request.Builder()
      .url(url)
      .post("".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
      .build()
    return try {
      client.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (!response.isSuccessful || json == null || !json.optString("status").equals("ok", ignoreCase = true)) {
          uncertainCancel(
            Exchange.HTX, clientOrderId, id, openCoinQty, openQuoteAmount,
            "Cancel HTX gagal/ambigu: ${formatHtxApiError(body, response.code, "Cancel ditolak")}",
          )
        } else {
          val detail = runCatching { fetchHtxOrderDetailsJson(credentials, id) }.getOrNull()
          val data = runCatching { JSONObject(detail.orEmpty()).optJSONObject("data") }.getOrNull()
          val orderState = data?.optString("state")?.trim()?.lowercase(Locale.US).orEmpty()
          if (data == null || orderState != "canceled") {
            uncertainCancel(
              Exchange.HTX, clientOrderId, id, openCoinQty, openQuoteAmount,
              "Cancel HTX belum final (state: ${orderState.ifBlank { "UNKNOWN" }}); pending dipertahankan.",
            )
          } else {
            val execCoin = data.optString("field-amount").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val execQuote = data.optString("field-cash-amount").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            SpotOrderCancelResult(
              exchange = Exchange.HTX,
              clientOrderId = clientOrderId,
              orderId = id,
              status = SpotOrderCancelStatus.CANCELED,
              executedCoinQty = execCoin,
              executedQuoteAmount = execQuote,
              remainingOpenQty = remainingOpenQty(side, openCoinQty, openQuoteAmount, execCoin, execQuote),
              isMaker = false,
              message = "HTX cancel ok.",
            )
          }
        }
      }
    } catch (security: SecurityException) {
      throw security
    } catch (err: Exception) {
      uncertainCancel(Exchange.HTX, clientOrderId, id, openCoinQty, openQuoteAmount, "Cancel HTX ambigu: ${err.message}")
    }
  }

  private fun cancelIndodaxOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    clientOrderId: String,
    orderId: String,
    side: String,
    openCoinQty: Double,
    openQuoteAmount: Double,
  ): SpotOrderCancelResult {
    val method = if (orderId.isNotBlank()) "cancelOrder" else "cancelByClientOrderId"
    if (method == "cancelByClientOrderId" && clientOrderId.isBlank()) {
      return uncertainCancel(Exchange.INDODAX, clientOrderId, orderId, openCoinQty, openQuoteAmount, "Indodax butuh orderId/clientOrderId.")
    }
    val nonce = nextIndodaxNonce()
    val idParam = if (method == "cancelOrder") "order_id=$orderId" else "client_order_id=$clientOrderId"
    val params = "method=$method&nonce=$nonce&$idParam"
    val signature = hmacSha512Hex(credentials.apiSecret, params)
    val url = "https://indodax.com/tapi"
    TradeOnlySecurityGuard.assertEndpointAllowed(
      url,
      AllowedTradeOnlyAction.CANCEL_SPOT_ORDER,
      indodaxMethod = method,
      httpMethod = "POST",
    )
    val request = Request.Builder()
      .url(url)
      .header("Key", credentials.apiKey)
      .header("Sign", signature)
      .post(params.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
      .build()
    return try {
      client.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (!response.isSuccessful || json == null || json.optInt("success", 0) != 1) {
          val err = json?.optString("error")?.ifBlank { null } ?: "HTTP ${response.code}"
          uncertainCancel(
            Exchange.INDODAX, clientOrderId, orderId, openCoinQty, openQuoteAmount,
            "Cancel Indodax gagal/ambigu: ${formatIndodaxApiError(err)}",
          )
        } else {
          val ret = json.optJSONObject("return")
          val base = pair.substringBefore('/').trim().lowercase(Locale.US)
          val quote = pair.substringAfter('/', "idr").trim().lowercase(Locale.US)
          val quoteAliases = if (quote == "idr") listOf("rp", "idr") else listOf(quote)
          fun retNum(vararg keys: String): Double? = keys.firstNotNullOfOrNull {
            ret?.optString(it)?.toDoubleOrNull()
          }?.takeIf { it.isFinite() && it >= 0.0 }
          val isSell = side.equals("SELL", ignoreCase = true)
          val execCoin = (if (isSell) retNum("spend_$base") else retNum("receive_$base")) ?: 0.0
          val execQuote = (if (isSell) {
            retNum(*quoteAliases.map { "receive_$it" }.toTypedArray())
          } else {
            retNum(*quoteAliases.map { "spend_$it" }.toTypedArray())
          }) ?: 0.0
          val exchangeRemaining = if (isSell) {
            retNum("remain_$base")
          } else if (side.equals("BUY", ignoreCase = true)) {
            retNum(*quoteAliases.map { "remain_$it" }.toTypedArray())
          } else {
            null
          }
          SpotOrderCancelResult(
            exchange = Exchange.INDODAX,
            clientOrderId = clientOrderId,
            orderId = ret?.optString("order_id")?.takeIf { it.isNotBlank() } ?: orderId,
            status = SpotOrderCancelStatus.CANCELED,
            executedCoinQty = execCoin,
            executedQuoteAmount = execQuote,
            remainingOpenQty = exchangeRemaining
              ?: remainingOpenQty(side, openCoinQty, openQuoteAmount, execCoin, execQuote),
            isMaker = false,
            message = "Indodax cancel $method ok.",
          )
        }
      }
    } catch (security: SecurityException) {
      throw security
    } catch (err: Exception) {
      uncertainCancel(Exchange.INDODAX, clientOrderId, orderId, openCoinQty, openQuoteAmount, "Cancel Indodax ambigu: ${err.message}")
    }
  }

  /**
   * Spot-only LIMIT placement. Post-only is applied only where verified (Binance GTX);
   * Indodax/HTX stay plain limit. A structured post-only reject is returned, never retried
   * as a market order here.
   */
  suspend fun placeLimitSpotOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    isBuy: Boolean,
    coinQty: Double,
    limitPrice: Double,
    feePct: Double,
    taxPct: Double,
    executionMode: BotExecutionMode,
    clientOrderId: String,
    postOnly: Boolean = false,
  ): LimitOrderPlacementResult = withContext(Dispatchers.IO) {
    LiveTradingIsolationGuard.requireLiveSpot(executionMode, "POST limit order privat")
    require(clientOrderId.isNotBlank()) { "clientOrderId eksplisit wajib untuk limit order." }
    require(coinQty.isFinite() && coinQty > 0.0) { "Jumlah koin limit order tidak valid." }
    require(limitPrice.isFinite() && limitPrice > 0.0) { "Harga limit order tidak valid." }
    val clean = cleanCreds(credentials)
    // Post-only is only sent where the exchange parameter is verified (Binance GTX).
    val effectivePostOnly = postOnly && MakerFirstOrderRouter.supportsPostOnly(clean.exchange)
    when (clean.exchange) {
      Exchange.BINANCE -> placeBinanceLimitOrder(clean, pair, isBuy, coinQty, limitPrice, clientOrderId, effectivePostOnly)
      Exchange.HTX -> placeHtxLimitOrder(clean, pair, isBuy, coinQty, limitPrice, clientOrderId)
      Exchange.INDODAX -> placeIndodaxLimitOrder(clean, pair, isBuy, coinQty, limitPrice, clientOrderId)
    }
  }

  /** Cached-or-fetched exchange precision used by both the planner and the order client. */
  suspend fun quantizationRules(exchange: Exchange, pair: String): SpotQuantizationRules = withContext(Dispatchers.IO) {
    when (exchange) {
      Exchange.BINANCE -> {
        val symbol = pair.replace("/", "").uppercase(Locale.US)
        fetchBinanceSymbolRules(symbol)?.let {
          SpotQuantizationRules.forBinance(it.tickSize, it.stepSize, it.minNotional)
        }
      }
      Exchange.INDODAX -> fetchIndodaxPairRules(pair.replace("/", "").lowercase(Locale.US))?.let {
        SpotQuantizationRules.forIndodax(it.pricePrecision, it.volumePrecision, it.minQuoteAmount)
      }
      Exchange.HTX -> fetchHtxSymbolRules(pair.replace("/", "").lowercase(Locale.US))?.let {
        SpotQuantizationRules.forHtx(it.valuePrecision, it.amountPrecision, it.minOrderValue)
      }
    } ?: when (exchange) {
      Exchange.INDODAX -> SpotQuantizationRules.forIndodax(
        pricePrecision = if (pair.substringAfter('/', "IDR").equals("IDR", ignoreCase = true)) 0 else 2,
        volumePrecision = 8,
        minQuoteAmount = 0.0,
      )
      else -> SpotQuantizationRules.forBinance(null, null, 0.0)
    }
  }

  private fun plainAmount(value: Double): String =
    java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

  private fun placeBinanceLimitOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    isBuy: Boolean,
    coinQty: Double,
    limitPrice: Double,
    clientOrderId: String,
    postOnly: Boolean,
  ): LimitOrderPlacementResult {
    val symbol = pair.replace("/", "").uppercase(Locale.US)
    val rules = fetchBinanceSymbolRules(symbol)
      ?: return LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.REJECTED,
        clientOrderId,
        message = "exchangeInfo Binance gagal dibaca; limit ditolak fail-closed.",
      )
    val qty = quantizeToStepSize(coinQty, rules.stepSize)
    // BUY rounds the limit down, SELL rounds up so the price is always a valid tick.
    val price = quantizeToTickSize(limitPrice, rules.tickSize, roundUp = !isBuy)
    if (qty <= 0.0 || price <= 0.0 || (rules.minQty > 0.0 && qty < rules.minQty)) {
      return LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.REJECTED,
        clientOrderId,
        message = "Qty/harga limit Binance tidak valid atau di bawah minimum.",
      )
    }
    if (rules.minNotional > 0.0 && qty * price < rules.minNotional) {
      return LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.REJECTED,
        clientOrderId,
        message = "Nilai limit Binance di bawah minNotional (${rules.minNotional}).",
      )
    }
    val side = if (isBuy) "BUY" else "SELL"
    val timeInForce = if (postOnly) "GTX" else "GTC"
    val timestamp = currentBinanceTimestampMs()
    val query = "symbol=$symbol&side=$side&type=LIMIT&timeInForce=$timeInForce" +
      "&quantity=${plainAmount(qty)}&price=${plainAmount(price)}" +
      "&newClientOrderId=$clientOrderId&newOrderRespType=FULL&recvWindow=10000&timestamp=$timestamp"
    val signature = hmacSha256Hex(credentials.apiSecret, query)
    val url = "${BINANCE_SIGNED_HOSTS.first()}/api/v3/order?$query&signature=$signature"
    val action = if (isBuy) AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER else AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER
    TradeOnlySecurityGuard.assertEndpointAllowed(url, action, httpMethod = "POST")
    val request = Request.Builder()
      .url(url)
      .header("X-MBX-APIKEY", credentials.apiKey)
      .post("".toRequestBody(null))
      .build()
    return try {
      client.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        if (!response.isSuccessful) {
          if (isAmbiguousOrderOutcome(response.code, isNetworkFailure = false)) {
            LimitOrderPlacementResult(
              LimitOrderPlacementOutcome.AMBIGUOUS,
              clientOrderId,
              message = "Binance limit HTTP ${response.code} ambigu.",
            )
          } else {
            val json = runCatching { JSONObject(body) }.getOrNull()
            val code = json?.optInt("code", 0) ?: 0
            val msg = json?.optString("msg").orEmpty().ifBlank { body }
            val postOnlyReject = postOnly && (
              code == -2010 ||
                msg.contains("would immediately match", ignoreCase = true) ||
                msg.contains("ORDER_WOULD_TAKE", ignoreCase = true)
              )
            LimitOrderPlacementResult(
              outcome = if (postOnlyReject) {
                LimitOrderPlacementOutcome.POST_ONLY_REJECTED
              } else {
                LimitOrderPlacementOutcome.REJECTED
              },
              clientOrderId = clientOrderId,
              message = "Binance limit ditolak: $msg",
            )
          }
        } else {
          val json = runCatching { JSONObject(body) }.getOrNull()
          if (json == null) {
            LimitOrderPlacementResult(LimitOrderPlacementOutcome.AMBIGUOUS, clientOrderId, message = "JSON limit Binance rusak.")
          } else {
            val status = json.optString("status").trim().uppercase(Locale.US)
            val execCoin = json.optString("executedQty").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val execQuote = json.optString("cummulativeQuoteQty").toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            var makerFills = 0
            var takerFills = 0
            val fills = json.optJSONArray("fills")
            if (fills != null) {
              for (i in 0 until fills.length()) {
                val fill = fills.optJSONObject(i) ?: continue
                if (!fill.has("isMaker")) continue
                if (fill.optBoolean("isMaker")) makerFills++ else takerFills++
              }
            }
            when (status) {
              "NEW", "PARTIALLY_FILLED", "FILLED" -> LimitOrderPlacementResult(
                outcome = LimitOrderPlacementOutcome.ACCEPTED,
                clientOrderId = clientOrderId,
                orderId = json.optString("orderId"),
                executedCoinQty = execCoin,
                executedQuoteAmount = execQuote,
                isMaker = makerFills > 0 && takerFills == 0,
                message = "Binance limit $status.",
              )
              "CANCELED", "EXPIRED", "REJECTED" -> LimitOrderPlacementResult(
                LimitOrderPlacementOutcome.REJECTED,
                clientOrderId,
                message = "Binance limit $status.",
              )
              else -> LimitOrderPlacementResult(
                LimitOrderPlacementOutcome.AMBIGUOUS,
                clientOrderId,
                message = "Status limit Binance ${status.ifBlank { "UNKNOWN" }}.",
              )
            }
          }
        }
      }
    } catch (security: SecurityException) {
      throw security
    } catch (err: Exception) {
      LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.AMBIGUOUS,
        clientOrderId,
        message = "Limit Binance ambigu: ${err.message}",
      )
    }
  }

  private fun placeHtxLimitOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    isBuy: Boolean,
    coinQty: Double,
    limitPrice: Double,
    clientOrderId: String,
  ): LimitOrderPlacementResult {
    val spotAccountId = try {
      fetchHtxSpotAccountId(credentials, AllowedTradeOnlyAction.READ_SPOT_BALANCE)
    } catch (security: SecurityException) {
      throw security
    } catch (err: Exception) {
      return LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.REJECTED,
        clientOrderId,
        message = "Akun Spot HTX tidak terbaca: ${err.message}",
      )
    }
    val path = "/v1/order/orders/place"
    val url = buildHtxSignedUrl("POST", HTX_HOST, path, credentials)
    val action = if (isBuy) AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER else AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER
    TradeOnlySecurityGuard.assertEndpointAllowed(url, action, httpMethod = "POST")
    val symbol = pair.replace("/", "").lowercase(Locale.US)
    val rules = fetchHtxSymbolRules(symbol)
      ?: return LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.REJECTED,
        clientOrderId,
        message = "Symbol rules HTX gagal dibaca; limit ditolak fail-closed.",
      )
    val amount = quantizeDownToDecimals(coinQty, rules.amountPrecision)
    val price = quantizeDownToDecimals(limitPrice, rules.valuePrecision)
    if (amount <= 0.0 || price <= 0.0 || (rules.minOrderAmt > 0.0 && amount < rules.minOrderAmt)) {
      return LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.REJECTED,
        clientOrderId,
        message = "Jumlah/harga limit HTX tidak valid atau di bawah minimum.",
      )
    }
    if (rules.minOrderValue > 0.0 && amount * price < rules.minOrderValue) {
      return LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.REJECTED,
        clientOrderId,
        message = "Nilai limit HTX di bawah minimum order (${rules.minOrderValue} USDT).",
      )
    }
    val payload = JSONObject().apply {
      put("account-id", spotAccountId)
      put("symbol", symbol)
      put("type", if (isBuy) "buy-limit" else "sell-limit")
      put("amount", plainAmount(amount))
      put("price", plainAmount(price))
      put("client-order-id", clientOrderId)
    }
    val request = Request.Builder()
      .url(url)
      .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
      .build()
    return try {
      client.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        val json = runCatching { JSONObject(body) }.getOrNull()
        when {
          isAmbiguousOrderOutcome(response.code, isNetworkFailure = false) -> LimitOrderPlacementResult(
            LimitOrderPlacementOutcome.AMBIGUOUS, clientOrderId, message = "HTX limit HTTP ${response.code} ambigu.",
          )
          !response.isSuccessful || json == null -> LimitOrderPlacementResult(
            LimitOrderPlacementOutcome.REJECTED, clientOrderId,
            message = "HTX limit ditolak: ${formatHtxApiError(body, response.code, "place limit")}",
          )
          json.optString("status").equals("ok", ignoreCase = true) -> LimitOrderPlacementResult(
            LimitOrderPlacementOutcome.ACCEPTED, clientOrderId,
            orderId = json.optString("data"), message = "HTX limit diterima.",
          )
          else -> LimitOrderPlacementResult(
            LimitOrderPlacementOutcome.REJECTED, clientOrderId,
            message = "HTX limit ditolak: ${formatHtxApiError(body, response.code, "place limit")}",
          )
        }
      }
    } catch (security: SecurityException) {
      throw security
    } catch (err: Exception) {
      LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.AMBIGUOUS, clientOrderId,
        message = "Limit HTX ambigu: ${err.message}",
      )
    }
  }

  private fun placeIndodaxLimitOrder(
    credentials: ExchangeApiCredentials,
    pair: String,
    isBuy: Boolean,
    coinQty: Double,
    limitPrice: Double,
    clientOrderId: String,
  ): LimitOrderPlacementResult {
    val url = "https://indodax.com/tapi"
    val base = pair.substringBefore('/').trim().lowercase(Locale.US)
    val quote = pair.substringAfter('/', "idr").trim().lowercase(Locale.US)
    val nonce = nextIndodaxNonce()
    val type = if (isBuy) "buy" else "sell"
    val priceParam = formatIndodaxPriceParam(limitPrice, quote, roundDown = isBuy)
    val amountField = if (isBuy) quote else base
    val amountVal = if (isBuy) {
      formatIndodaxQuoteAmount(coinQty * limitPrice, quote)
    } else {
      formatIndodaxSellCoinAmount(coinQty)
    }
    val params = "method=trade&nonce=$nonce&pair=${base}_$quote&type=$type&order_type=limit" +
      "&price=$priceParam&$amountField=$amountVal&client_order_id=$clientOrderId"
    val signature = hmacSha512Hex(credentials.apiSecret, params)
    val action = if (isBuy) AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER else AllowedTradeOnlyAction.PLACE_SPOT_SELL_ORDER
    TradeOnlySecurityGuard.assertEndpointAllowed(
      url,
      action,
      indodaxMethod = "trade",
      httpMethod = "POST",
    )
    val request = Request.Builder()
      .url(url)
      .header("Key", credentials.apiKey)
      .header("Sign", signature)
      .post(params.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
      .build()
    return try {
      client.newCall(request).execute().use { response ->
        val body = response.body?.string().orEmpty()
        if (isAmbiguousOrderOutcome(response.code, isNetworkFailure = false)) {
          return@use LimitOrderPlacementResult(
            LimitOrderPlacementOutcome.AMBIGUOUS, clientOrderId,
            message = "Indodax limit HTTP ${response.code} ambigu.",
          )
        }
        val json = runCatching { JSONObject(body) }.getOrNull()
        if (!response.isSuccessful || json == null) {
          return@use LimitOrderPlacementResult(
            LimitOrderPlacementOutcome.REJECTED, clientOrderId,
            message = "Indodax limit ditolak (HTTP ${response.code}).",
          )
        }
        if (json.optInt("success", 0) != 1) {
          return@use LimitOrderPlacementResult(
            LimitOrderPlacementOutcome.REJECTED, clientOrderId,
            message = formatIndodaxApiError(json.optString("error", "Order limit Indodax ditolak")),
          )
        }
        val ret = json.optJSONObject("return")
        LimitOrderPlacementResult(
          outcome = LimitOrderPlacementOutcome.ACCEPTED,
          clientOrderId = clientOrderId,
          orderId = ret?.optString("order_id").orEmpty(),
          message = "Indodax limit diterima.",
        )
      }
    } catch (security: SecurityException) {
      throw security
    } catch (err: Exception) {
      LimitOrderPlacementResult(
        LimitOrderPlacementOutcome.AMBIGUOUS, clientOrderId,
        message = "Limit Indodax ambigu: ${err.message}",
      )
    }
  }

  companion object {
    fun sanitizeCredentialInput(raw: String): String {
      return raw
        .replace(Regex("[\\s\\u00A0\\u00AD\\u200B-\\u200D\\uFEFF]+"), "")
        .trim('"', '\'', '`')
    }
    private val LOG = java.util.logging.Logger.getLogger("QuantPulse.LiveSpotTradingClient")
    private const val HTX_HOST = "https://api.huobi.pro"
    private const val BINANCE_TIME_RESYNC_INTERVAL_MS = 10L * 60_000L
    const val BINANCE_ORDER_NOT_FOUND_GRACE_MS = 10_000L

    fun shouldResyncBinanceTime(isSynced: Boolean, lastSyncAtMillis: Long, nowMillis: Long): Boolean =
      !isSynced || nowMillis - lastSyncAtMillis >= BINANCE_TIME_RESYNC_INTERVAL_MS

    fun isBinanceTimestampError(httpCode: Int, body: String): Boolean =
      httpCode == 400 && body.contains("-1021")

    fun binanceMarketStepSize(rules: BinanceSymbolRules): String? =
      rules.marketStepSize ?: rules.stepSize

    fun binanceMarketMinQty(rules: BinanceSymbolRules): Double =
      if (rules.marketStepSize != null) rules.marketMinQty else rules.minQty
    private val HTX_ORDER_READ_PATH_REGEX = Regex(
      "^/v1/order/orders/(\\d+|getClientOrder)$",
      RegexOption.IGNORE_CASE,
    )
    private val BINANCE_SIGNED_HOSTS = listOf(
      "https://api.binance.com",
      "https://api1.binance.com",
      "https://api2.binance.com",
      "https://api3.binance.com",
    )

    fun quantizeToStepSize(quantity: Double, stepSizeStr: String?): Double {
      if (!quantity.isFinite() || quantity <= 0.0) return 0.0
      val stepBd = stepSizeStr?.trim()?.toBigDecimalOrNull()
      if (stepBd == null || stepBd <= java.math.BigDecimal.ZERO) return quantity
      val qtyBd = java.math.BigDecimal.valueOf(quantity)
      val steps = qtyBd.divideToIntegralValue(stepBd)
      return steps.multiply(stepBd).toDouble().coerceAtLeast(0.0)
    }

    fun quantizeToTickSize(price: Double, tickSizeStr: String?, roundUp: Boolean): Double {
      if (!price.isFinite() || price <= 0.0) return 0.0
      val tickBd = tickSizeStr?.trim()?.toBigDecimalOrNull()
      if (tickBd == null || tickBd <= java.math.BigDecimal.ZERO) return price
      val priceBd = java.math.BigDecimal.valueOf(price)
      val rounding = if (roundUp) java.math.RoundingMode.CEILING else java.math.RoundingMode.FLOOR
      return priceBd.divide(tickBd, 0, rounding).multiply(tickBd).toDouble()
    }

    fun quantizeDownToDecimals(value: Double, decimals: Int): Double {
      if (!value.isFinite() || value <= 0.0) return 0.0
      val clamped = decimals.coerceIn(0, 8)
      if (clamped == 0) return kotlin.math.floor(value + 1e-9)
      val factor = 10.0.pow(clamped.toDouble())
      return kotlin.math.floor((value * factor) + 1e-9) / factor
    }

    fun formatStepSizePlain(quantized: Double, stepSizeStr: String?): String {
      val decimals = stepSizeStr
        ?.trimEnd('0')
        ?.substringAfter('.', "")
        ?.length
        ?: 5
      return String.format(Locale.US, "%.${decimals.coerceIn(0, 8)}f", quantized)
    }

    data class BinanceSymbolRules(
      val stepSize: String? = null,
      val minQty: Double = 0.0,
      val minNotional: Double = 0.0,
      val quotePrecision: Int = 2,
      /** MARKET_LOT_SIZE override; market orders must use it when present. */
      val marketStepSize: String? = null,
      val marketMinQty: Double = 0.0,
      /** PRICE_FILTER tickSize for LIMIT orders. */
      val tickSize: String? = null,
    )

    data class IndodaxPairRules(
      val pricePrecision: Int = 0,
      val volumePrecision: Int = 8,
      val quotePrecision: Int = 0,
      val minQuoteAmount: Double = 0.0,
      val minCoinAmount: Double = 0.0,
    )

    data class HtxSymbolRules(
      val amountPrecision: Int = 4,
      val valuePrecision: Int = 2,
      val minOrderAmt: Double = 0.0,
      val minOrderValue: Double = 0.0,
    )

    fun formatIndodaxPriceParam(price: Double, quoteCurrency: String, overrideDecimals: Int? = null, roundDown: Boolean = false): String {
      if (!price.isFinite() || price <= 0.0) return "0"
      val q = quoteCurrency.trim().lowercase(Locale.US)
      val decimals = overrideDecimals?.coerceIn(0, 8) ?: when {
        q == "idr" && price >= 100.0 -> 0
        q == "idr" && price >= 1.0 -> 0
        price >= 100.0 -> 2
        price >= 1.0 -> 4
        price >= 0.01 -> 5
        else -> 8
      }
      val quantized = if (decimals == 0) {
        (if (roundDown) kotlin.math.floor(price) else kotlin.math.round(price)).coerceAtLeast(1.0)
      } else {
        quantizeDownToDecimals(price, decimals).coerceAtLeast(10.0.pow(-decimals.toDouble()))
      }
      val raw = String.format(Locale.US, "%.${decimals}f", quantized)
      return if (decimals > 0) raw.trimEnd('0').trimEnd('.').ifBlank { "0" } else raw
    }

    fun formatIndodaxQuoteAmount(quoteAmount: Double, quoteCurrency: String, overrideDecimals: Int? = null): String {
      val q = quoteCurrency.trim().lowercase(Locale.US)
      return if (q == "idr") {
        String.format(Locale.US, "%.0f", kotlin.math.floor(quoteAmount + 1e-9))
      } else {
        val decimals = overrideDecimals?.coerceIn(0, 8) ?: if (quoteAmount >= 10.0) 2 else 4
        String.format(Locale.US, "%.${decimals}f", quantizeDownToDecimals(quoteAmount, decimals))
      }
    }

    fun formatIndodaxSellCoinAmount(coinQty: Double, overrideDecimals: Int? = null): String {
      val decimals = overrideDecimals?.coerceIn(0, 8) ?: when {
        coinQty >= 1000.0 -> 2
        coinQty >= 10.0 -> 4
        coinQty >= 0.01 -> 6
        else -> 8
      }
      val quantized = quantizeDownToDecimals(coinQty, decimals)
      val raw = String.format(Locale.US, "%.${decimals}f", quantized)
      return raw.trimEnd('0').trimEnd('.').ifBlank { "0" }
    }

    private fun requireParserRefPrice(refPrice: Double, context: String): Double {
      if (!LiveRefPricePolicy.isValid(refPrice)) {
        throw InvalidOrderExecutionException(
          "${LiveRefPricePolicy.REJECT_MESSAGE} ($context)",
        )
      }
      return refPrice
    }

    fun parseBinanceOrderExecutionResult(
      rawJson: String,
      pair: String,
      isBuy: Boolean,
      quoteOrCoinQty: Double,
      refPrice: Double,
      feePct: Double,
      taxPct: Double,
      fallbackOrderId: String = "bn-0",
      clientOrderId: String = "",
    ): LiveOrderExecutionResult {
      var orderId = fallbackOrderId
      var orderStatus = ""
      var rawExecQtyStr: String? = null
      var rawExecQty: Double? = null
      var rawQuoteTotal: Double? = null
      val fillsList = mutableListOf<Map<String, String>>()

      try {
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        reader.beginObject()
        while (reader.hasNext()) {
          val key = reader.nextName()
          when {
            key == "fills" && reader.peek() == JsonReader.Token.BEGIN_ARRAY -> {
              reader.beginArray()
              while (reader.hasNext()) {
                if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                  fillsList.add(readFlatObject(reader))
                } else {
                  reader.skipValue()
                }
              }
              reader.endArray()
            }
            reader.peek() == JsonReader.Token.STRING || reader.peek() == JsonReader.Token.NUMBER -> {
              val valStr = reader.nextString()
              when (key) {
                "orderId" -> if (valStr.isNotBlank()) orderId = valStr
                "status" -> orderStatus = valStr.trim().uppercase(Locale.US)
                "executedQty" -> {
                  rawExecQtyStr = valStr
                  rawExecQty = valStr.toDoubleOrNull()?.takeIf { it > 0.0 }
                }
                "cummulativeQuoteQty" -> rawQuoteTotal = valStr.toDoubleOrNull()?.takeIf { it > 0.0 }
              }
            }
            else -> reader.skipValue()
          }
        }
        reader.endObject()
      } catch (parseErr: Exception) {
        throw InvalidOrderExecutionException("JSON order Binance rusak/tidak valid: ${parseErr.message}", parseErr)
      }

      val hasAnyFill = rawExecQty != null || fillsList.isNotEmpty()
      if (!hasAnyFill) {
        val statusLabel = orderStatus.ifBlank { "UNKNOWN" }
        // EXPIRED/CANCELED/REJECTED with executedQty=0 is a definitive no-fill.
        // NEW/PARTIALLY_FILLED without a parsed fill remains ambiguous.
        if (orderStatus in setOf("EXPIRED", "CANCELED", "REJECTED")) {
          throw DefinitiveNoFillException("Order Spot Binance #$orderId $statusLabel tanpa fill.")
        }
        throw InvalidOrderExecutionException(
          "Order Spot Binance #$orderId tidak memiliki executedQty/fills (status: $statusLabel).",
        )
      }

      val baseAsset = pair.substringBefore('/').trim().uppercase(Locale.US)
      val quoteAsset = pair.substringAfter('/', "USDT").trim().uppercase(Locale.US)

      var fillsQtySum = 0.0
      var fillsQuoteSum = 0.0
      var baseAssetCommissionSum = 0.0
      var quoteAssetCommissionSum = 0.0
      var makerFillCount = 0
      var takerFillCount = 0
      for (fill in fillsList) {
        val fillPrice = fill["price"]?.toDoubleOrNull() ?: 0.0
        val fillQty = fill["qty"]?.toDoubleOrNull() ?: 0.0
        val comm = fill["commission"]?.toDoubleOrNull() ?: 0.0
        val commAsset = fill["commissionAsset"]?.trim()?.uppercase(Locale.US).orEmpty()
        when (fill["isMaker"]?.trim()?.lowercase(Locale.US)) {
          "true" -> makerFillCount++
          "false" -> takerFillCount++
        }
        if (fillQty > 0.0) fillsQtySum += fillQty
        if (fillPrice > 0.0 && fillQty > 0.0) fillsQuoteSum += fillPrice * fillQty
        if (comm > 0.0) {
          when (commAsset) {
            baseAsset -> baseAssetCommissionSum += comm
            quoteAsset -> quoteAssetCommissionSum += comm
          }
        }
      }
      // Only prove maker when every reported fill is maker; missing/mixed flags are taker.
      val isMakerFill = makerFillCount > 0 && takerFillCount == 0

      val grossCoinQty = rawExecQty ?: fillsQtySum.takeIf { it > 0.0 }
      val quoteFromExchange = rawQuoteTotal ?: fillsQuoteSum.takeIf { it > 0.0 }
      val quoteTotal = quoteFromExchange ?: if (isBuy) {
        quoteOrCoinQty
      } else {
        val px = requireParserRefPrice(refPrice, "Binance SELL quote fallback")
        (grossCoinQty ?: quoteOrCoinQty) * px
      }

      val avgPrice = if (grossCoinQty != null && grossCoinQty > 0.0 && quoteTotal > 0.0) {
        quoteTotal / grossCoinQty
      } else {
        requireParserRefPrice(refPrice, "Binance avgPrice fallback")
      }

      // On Spot BUY, Binance commonly deducts fee from purchased base coin; deduct baseCommission
      // so stored acquiredCoinQty matches actual free sellable balance.
      val finalCoinQty = if (isBuy) {
        when {
          grossCoinQty != null && grossCoinQty > 0.0 && baseAssetCommissionSum > 0.0 ->
            (grossCoinQty - baseAssetCommissionSum).coerceAtLeast(0.0)
          grossCoinQty != null && grossCoinQty > 0.0 -> grossCoinQty
          else -> {
            val px = requireParserRefPrice(refPrice, "Binance BUY qty fallback")
            (quoteOrCoinQty / px) * (1.0 - (feePct + taxPct) / 100.0).coerceIn(0.95, 1.0)
          }
        }
      } else {
        grossCoinQty ?: quoteOrCoinQty
      }

      val resolvedFee = when {
        quoteAssetCommissionSum > 0.0 -> quoteAssetCommissionSum
        baseAssetCommissionSum > 0.0 -> baseAssetCommissionSum * avgPrice
        else -> quoteTotal * (feePct / 100.0)
      }

      return LiveOrderExecutionResult(
        exchange = Exchange.BINANCE,
        pair = pair,
        side = if (isBuy) "BUY" else "SELL",
        orderId = orderId,
        executedPrice = avgPrice,
        executedCoinQty = finalCoinQty,
        quoteTotal = quoteTotal,
        estimatedFee = resolvedFee,
        estimatedTax = quoteTotal * (taxPct / 100.0),
        orderStatus = orderStatus.ifBlank { "FILLED" },
        isPartialFill = orderStatus.isNotBlank() && orderStatus != "FILLED",
        clientOrderId = clientOrderId,
        isMaker = isMakerFill,
      )
    }

    private data class IndodaxLookupEnvelope(val success: Int, val error: String)

    private fun readIndodaxLookupEnvelope(rawJson: String): IndodaxLookupEnvelope {
      val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
      var success = 0
      var error = ""
      reader.beginObject()
      while (reader.hasNext()) {
        when (reader.nextName()) {
          "success" -> success = reader.nextString().toIntOrNull() ?: 0
          "error" -> error = if (reader.peek() == JsonReader.Token.NULL) {
            reader.skipValue()
            ""
          } else {
            reader.nextString()
          }
          else -> reader.skipValue()
        }
      }
      reader.endObject()
      return IndodaxLookupEnvelope(success, error)
    }

    fun flattenIndodaxOrderFields(rawJson: String): Map<String, String> {
      val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
      var retMap: Map<String, String> = emptyMap()
      var nestedOrder: Map<String, String>? = null
      reader.beginObject()
      while (reader.hasNext()) {
        val key = reader.nextName()
        if (key == "return" && reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
          val parsedReturn = LinkedHashMap<String, String>()
          reader.beginObject()
          while (reader.hasNext()) {
            val retKey = reader.nextName()
            when (reader.peek()) {
              JsonReader.Token.STRING, JsonReader.Token.NUMBER -> parsedReturn[retKey] = reader.nextString()
              JsonReader.Token.BOOLEAN -> parsedReturn[retKey] = reader.nextBoolean().toString()
              JsonReader.Token.BEGIN_OBJECT -> {
                if (retKey == "order") {
                  nestedOrder = readFlatObject(reader)
                } else {
                  reader.skipValue()
                }
              }
              else -> reader.skipValue()
            }
          }
          reader.endObject()
          retMap = parsedReturn
        } else {
          reader.skipValue()
        }
      }
      reader.endObject()
      return nestedOrder ?: retMap
    }

    fun indodaxLookupHasFill(
      fields: Map<String, String>,
      pair: String,
      isBuy: Boolean,
    ): Boolean {
      val base = pair.substringBefore('/').trim().lowercase(Locale.US)
      val quote = pair.substringAfter('/', "idr").trim().lowercase(Locale.US)
      val quoteAliases = if (quote == "idr") listOf("rp", "idr") else listOf(quote)
      fun num(vararg keys: String): Double {
        for (k in keys) {
          val parsed = fields[k]?.toDoubleOrNull()
          if (parsed != null && parsed.isFinite()) return parsed
        }
        return 0.0
      }
      if (isBuy) {
        if (num("receive_$base") > 0.0) return true
        if (quoteAliases.any { num("spend_$it") > 0.0 }) return true
        val ordered = quoteAliases.maxOf { alias -> num("order_$alias") }
        val remain = quoteAliases.maxOf { alias -> num("remain_$alias") }
        if (ordered > 0.0 && remain + 1e-9 < ordered) return true
        val orderedCoin = num("order_$base")
        val remainCoin = num("remain_$base")
        return orderedCoin > 0.0 && remainCoin + 1e-12 < orderedCoin
      }
      if (num("spend_$base") > 0.0) return true
      if (quoteAliases.any { num("receive_$it") > 0.0 }) return true
      val orderedCoin = num("order_$base")
      val remainCoin = num("remain_$base")
      return orderedCoin > 0.0 && remainCoin + 1e-12 < orderedCoin
    }

    fun interpretIndodaxOrderLookup(
      rawJson: String,
      pair: String,
      isBuy: Boolean,
      quoteOrCoinQty: Double,
      referencePrice: Double,
      feePct: Double,
      taxPct: Double,
      clientOrderId: String,
    ): OrderReconcileResult {
      val envelope = runCatching { readIndodaxLookupEnvelope(rawJson) }.getOrNull()
        ?: return OrderReconcileResult(OrderReconcileOutcome.UNCERTAIN, message = "JSON order Indodax rusak.")
      if (envelope.success != 1) {
        val err = envelope.error
        val notFound = err.contains("not found", true) || err.contains("tidak ditemukan", true)
        return OrderReconcileResult(
          if (notFound) OrderReconcileOutcome.NOT_FOUND else OrderReconcileOutcome.UNCERTAIN,
          message = "Indodax: $err",
        )
      }
      val fields = flattenIndodaxOrderFields(rawJson)
      val status = fields["status"]
      val kind = classifyExchangeOrderState(status)
      val hasFill = indodaxLookupHasFill(fields, pair, isBuy)
      val decision = decideReconcile(kind, hasFillFields = hasFill)
      return when (decision.outcome) {
        ReconcileDecisionOutcome.ADOPT_FILL -> {
          val exec = runCatching {
            parseIndodaxOrderExecutionResult(
              rawJson = rawJson,
              pair = pair,
              isBuy = isBuy,
              submittedAmount = quoteOrCoinQty,
              submittedOrderPrice = referencePrice,
              refPrice = referencePrice,
              feePct = feePct,
              taxPct = taxPct,
              fallbackOrderId = clientOrderId,
              clientOrderId = clientOrderId,
            )
          }.getOrNull()
          if (exec != null) {
            OrderReconcileResult(OrderReconcileOutcome.FILLED, exec, decision.message)
          } else {
            OrderReconcileResult(
              OrderReconcileOutcome.UNCERTAIN,
              message = "${decision.message} Data fill Indodax tidak dapat diadopsi; verifikasi manual.",
            )
          }
        }
        ReconcileDecisionOutcome.NOT_FOUND ->
          OrderReconcileResult(OrderReconcileOutcome.NOT_FOUND, message = decision.message)
        ReconcileDecisionOutcome.UNCERTAIN ->
          OrderReconcileResult(
            OrderReconcileOutcome.UNCERTAIN,
            message = "${decision.message} (status: ${status.orEmpty().ifBlank { "UNKNOWN" }})",
          )
      }
    }

    fun parseIndodaxOrderExecutionResult(
      rawJson: String,
      pair: String,
      isBuy: Boolean,
      submittedAmount: Double,
      submittedOrderPrice: Double,
      refPrice: Double,
      feePct: Double,
      taxPct: Double,
      fallbackOrderId: String = "idx-0",
      clientOrderId: String = "",
    ): LiveOrderExecutionResult {
      val retMap = try {
        flattenIndodaxOrderFields(rawJson)
      } catch (parseErr: Exception) {
        throw InvalidOrderExecutionException("JSON order Indodax rusak/tidak valid: ${parseErr.message}", parseErr)
      }
      if (retMap.isEmpty()) {
        throw InvalidOrderExecutionException("Respons order Indodax tidak memuat objek 'return'.")
      }

      val orderId = retMap["order_id"]?.takeIf { it.isNotBlank() } ?: fallbackOrderId
      val base = pair.substringBefore('/').trim().lowercase(Locale.US)
      val quote = pair.substringAfter('/', "idr").trim().lowercase(Locale.US)
      val quoteAliases = if (quote == "idr") listOf("rp", "idr") else listOf(quote)

      fun readRetDouble(vararg keys: String): Double? {
        for (k in keys) {
          val parsed = retMap[k]?.toDoubleOrNull()
          if (parsed != null && parsed.isFinite() && parsed >= 0.0) return parsed
        }
        return null
      }

      val netCoinRatio = (1.0 - (feePct + taxPct) / 100.0).coerceIn(0.95, 1.0)
      val actualFeeTotal = readRetDouble("fee")?.takeIf { it > 0.0 }
      val totalCostPct = (feePct + taxPct).coerceAtLeast(1e-6)

      return if (isBuy) {
        val remainQuoteRaw = quoteAliases.firstNotNullOfOrNull { q -> readRetDouble("remain_$q") }
        val remainQuote = remainQuoteRaw ?: 0.0
        val orderedQuote = quoteAliases.firstNotNullOfOrNull { q -> readRetDouble("order_$q")?.takeIf { it > 0.0 } }
        val receiveCoin = readRetDouble("receive_$base")?.takeIf { it > 0.0 }
          ?: readRetDouble("order_$base")?.takeIf { qty ->
            qty > 0.0 && (remainQuoteRaw == null || remainQuoteRaw <= 1e-12 ||
              retMap["status"].equals("filled", ignoreCase = true))
          }
        val spendQuote = quoteAliases.firstNotNullOfOrNull { q -> readRetDouble("spend_$q")?.takeIf { it > 0.0 } }
          ?: if (orderedQuote != null && remainQuoteRaw != null && orderedQuote > remainQuote) {
            (orderedQuote - remainQuote).takeIf { it > 0.0 }
          } else {
            null
          }

        if (receiveCoin == null &&
          spendQuote == null &&
          remainQuoteRaw != null &&
          submittedAmount > 0.0 &&
          remainQuoteRaw >= submittedAmount * 0.999
        ) {
          throw AmbiguousOrderException(
            Exchange.INDODAX,
            pair,
            clientOrderId.ifBlank { orderId },
            IllegalStateException("Order Buy Indodax #$orderId masuk antrean orderbook (0% terisi instan)."),
          )
        }

        val effectiveQuoteTotal = spendQuote
          ?: (submittedAmount - remainQuote).takeIf { it > 0.0 }
          ?: throw InvalidOrderExecutionException("Order Buy Indodax #$orderId tanpa spend/receive/remain yang bisa dipakai.")
        val coinQty = receiveCoin
          ?: ((effectiveQuoteTotal / submittedOrderPrice.coerceAtLeast(1e-9)) * netCoinRatio)
        val effectivePrice = if (receiveCoin != null && receiveCoin > 0.0 && effectiveQuoteTotal > 0.0) {
          val grossForCoins = (effectiveQuoteTotal - (actualFeeTotal ?: (effectiveQuoteTotal * (feePct + taxPct) / 100.0))).coerceAtLeast(effectiveQuoteTotal * 0.90)
          grossForCoins / receiveCoin
        } else {
          requireParserRefPrice(refPrice, "Indodax BUY price fallback")
        }
        val feeAmt = actualFeeTotal?.let { it * (feePct / totalCostPct) } ?: (effectiveQuoteTotal * (feePct / 100.0))
        val taxAmt = actualFeeTotal?.let { it * (taxPct / totalCostPct) } ?: (effectiveQuoteTotal * (taxPct / 100.0))

        LiveOrderExecutionResult(
          exchange = Exchange.INDODAX,
          pair = pair,
          side = "BUY",
          orderId = orderId,
          executedPrice = effectivePrice,
          executedCoinQty = coinQty,
          quoteTotal = effectiveQuoteTotal,
          estimatedFee = feeAmt,
          estimatedTax = taxAmt,
          isPartialFill = (submittedAmount - effectiveQuoteTotal) > 1e-6,
          clientOrderId = clientOrderId,
          remainingOpenQty = (submittedAmount - effectiveQuoteTotal).coerceAtLeast(0.0),
        )
      } else {
        val remainCoinRaw = readRetDouble("remain_$base")
        val remainCoin = remainCoinRaw ?: 0.0
        val orderedCoin = readRetDouble("order_$base")?.takeIf { it > 0.0 }
        val spendCoin = readRetDouble("spend_$base")?.takeIf { it > 0.0 }
          ?: orderedCoin?.takeIf {
            remainCoinRaw == null || remainCoinRaw <= 1e-12 ||
              retMap["status"].equals("filled", ignoreCase = true)
          }?.let { ordered ->
            if (remainCoinRaw != null) (ordered - remainCoin).takeIf { it > 0.0 } ?: ordered else ordered
          }
        val receiveQuote = quoteAliases.firstNotNullOfOrNull { q -> readRetDouble("receive_$q")?.takeIf { it > 0.0 } }

        if (spendCoin == null &&
          receiveQuote == null &&
          remainCoinRaw != null &&
          submittedAmount > 0.0 &&
          remainCoinRaw >= submittedAmount * 0.999
        ) {
          throw AmbiguousOrderException(
            Exchange.INDODAX,
            pair,
            clientOrderId.ifBlank { orderId },
            IllegalStateException("Order Sell Indodax #$orderId masuk antrean orderbook (0% terisi instan)."),
          )
        }

        val coinQty = spendCoin
          ?: (submittedAmount - remainCoin).takeIf { it > 0.0 }
          ?: throw InvalidOrderExecutionException("Order Sell Indodax #$orderId tanpa spend/receive/remain yang bisa dipakai.")
        val quoteTotal = receiveQuote ?: (coinQty * requireParserRefPrice(refPrice, "Indodax SELL quote fallback"))
        val effectivePrice = if (coinQty > 0.0 && quoteTotal > 0.0) {
          quoteTotal / coinQty
        } else {
          requireParserRefPrice(refPrice, "Indodax SELL price fallback")
        }
        val feeAmt = actualFeeTotal?.let { it * (feePct / totalCostPct) } ?: (quoteTotal * (feePct / 100.0))
        val taxAmt = actualFeeTotal?.let { it * (taxPct / totalCostPct) } ?: (quoteTotal * (taxPct / 100.0))

        LiveOrderExecutionResult(
          exchange = Exchange.INDODAX,
          pair = pair,
          side = "SELL",
          orderId = orderId,
          executedPrice = effectivePrice,
          executedCoinQty = coinQty,
          quoteTotal = quoteTotal,
          estimatedFee = feeAmt,
          estimatedTax = taxAmt,
          isPartialFill = (submittedAmount - coinQty) > 1e-9,
          clientOrderId = clientOrderId,
          remainingOpenQty = (submittedAmount - coinQty).coerceAtLeast(0.0),
        )
      }
    }

    fun parseHtxOrderExecutionResult(
      orderDetailJson: String?,
      pair: String,
      isBuy: Boolean,
      orderId: String,
      submittedAmount: Double,
      refPrice: Double,
      feePct: Double,
      taxPct: Double,
    ): LiveOrderExecutionResult {
      var dataMap: Map<String, String> = emptyMap()
      if (orderDetailJson.isNullOrBlank()) {
        throw InvalidOrderExecutionException("Detail order HTX #$orderId tidak tersedia; status tidak bisa dipastikan.")
      }
      try {
        val reader = JsonReader.of(Buffer().writeUtf8(orderDetailJson))
        reader.beginObject()
        while (reader.hasNext()) {
          val key = reader.nextName()
          if (key == "data" && reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
            dataMap = readFlatObject(reader)
          } else {
            reader.skipValue()
          }
        }
        reader.endObject()
      } catch (parseErr: Exception) {
        throw InvalidOrderExecutionException("JSON detail order HTX rusak: ${parseErr.message}", parseErr)
      }
      if (dataMap.isEmpty()) {
        throw InvalidOrderExecutionException("Detail order HTX #$orderId kosong.")
      }

      val filledAmt = dataMap["field-amount"]?.toDoubleOrNull()?.takeIf { it > 0.0 }
      val filledCash = dataMap["field-cash-amount"]?.toDoubleOrNull()?.takeIf { it > 0.0 }
      val filledFees = dataMap["field-fees"]?.toDoubleOrNull()?.takeIf { it > 0.0 }
      val orderState = dataMap["state"]?.trim()?.lowercase(Locale.US).orEmpty()

      if (filledAmt == null || filledCash == null) {
        when (orderState) {
          "canceled" -> throw DefinitiveNoFillException("Order Spot HTX #$orderId canceled tanpa fill.")
          "submitted", "partial-canceled" -> throw InvalidOrderExecutionException(
            "Order Spot HTX #$orderId belum terbukti terisi (state: $orderState).",
          )
          else -> throw InvalidOrderExecutionException(
            "Order Spot HTX #$orderId tanpa field-amount/field-cash-amount (state: ${orderState.ifBlank { "UNKNOWN" }}).",
          )
        }
      }

      if (filledAmt != null && filledCash != null) {
        val avgPrice = filledCash / filledAmt
        val feeVal = filledFees ?: (filledCash * (feePct / 100.0))
        // On HTX BUY, field-fees is deducted from purchased base asset (field-amount includes gross fill;
        // net sellable coin qty deducts coin fees if fees < filledAmt * 0.05)
        val netCoinQty = if (isBuy && filledFees != null && filledFees > 0.0 && filledFees < filledAmt * 0.05) {
          (filledAmt - filledFees).coerceAtLeast(0.0)
        } else {
          filledAmt
        }
        val quoteFeeAmt = if (isBuy && filledFees != null && filledFees < filledAmt * 0.05) {
          feeVal * avgPrice
        } else {
          feeVal
        }
        return LiveOrderExecutionResult(
          exchange = Exchange.HTX,
          pair = pair,
          side = if (isBuy) "BUY" else "SELL",
          orderId = orderId,
          executedPrice = avgPrice,
          executedCoinQty = netCoinQty,
          quoteTotal = filledCash,
          estimatedFee = quoteFeeAmt,
          estimatedTax = filledCash * (taxPct / 100.0),
          orderStatus = orderState.uppercase(java.util.Locale.US).ifBlank { "FILLED" },
          isPartialFill = orderState.isNotBlank() && orderState != "filled",
        )
      }

      throw InvalidOrderExecutionException("Order Spot HTX #$orderId tidak menghasilkan fill yang valid.")
    }

    fun decimalFeeToPercent(rawDecimal: String?): Double? {
      val value = rawDecimal?.trim()?.toDoubleOrNull() ?: return null
      if (!value.isFinite() || value < 0.0 || value > 0.1) return null
      return (value * 100.0 * 10_000.0).roundToInt() / 10_000.0
    }

    fun parseBinanceTradeFeeResponse(rawJson: String, pair: String): SyncedExchangeFeeSchedule? {
      return runCatching {
        val trimmed = rawJson.trim()
        val objects = when {
          trimmed.startsWith("[") -> readFlatObjectList(trimmed)
          trimmed.startsWith("{") -> listOf(readFlatObject(JsonReader.of(Buffer().writeUtf8(trimmed))))
          else -> return null
        }
        if (objects.isEmpty()) return null
        val targetSym = pair.replace("/", "").uppercase(Locale.US)
        val obj = objects.firstOrNull { it["symbol"].equals(targetSym, ignoreCase = true) } ?: objects.first()
        val takerPct = decimalFeeToPercent(obj["takerCommission"]) ?: return null
        val makerPct = decimalFeeToPercent(obj["makerCommission"]) ?: takerPct
        SyncedExchangeFeeSchedule(
          exchange = Exchange.BINANCE,
          takerBuyFeePct = takerPct,
          takerSellFeePct = takerPct,
          makerBuyFeePct = makerPct,
          makerSellFeePct = makerPct,
          buyTaxPct = 0.0,
          sellTaxPct = 0.0,
          sourceLabel = "API Akun Binance ($pair)",
          syncedPair = pair,
          isLiveApiSynced = true,
          lastUpdatedMillis = System.currentTimeMillis(),
        )
      }.getOrNull()
    }

    fun parseBinanceAccountCommissionRates(rawJson: String, pair: String): SyncedExchangeFeeSchedule? {
      return runCatching {
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        var ratesMap: Map<String, String>? = null
        var legacyTakerBps: Double? = null
        var legacyMakerBps: Double? = null

        reader.beginObject()
        while (reader.hasNext()) {
          when (reader.nextName()) {
            "commissionRates" -> {
              if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                ratesMap = readFlatObject(reader)
              } else {
                reader.skipValue()
              }
            }
            "takerCommission" -> {
              if (reader.peek() == JsonReader.Token.NUMBER || reader.peek() == JsonReader.Token.STRING) {
                legacyTakerBps = reader.nextString().toDoubleOrNull()
              } else {
                reader.skipValue()
              }
            }
            "makerCommission" -> {
              if (reader.peek() == JsonReader.Token.NUMBER || reader.peek() == JsonReader.Token.STRING) {
                legacyMakerBps = reader.nextString().toDoubleOrNull()
              } else {
                reader.skipValue()
              }
            }
            else -> reader.skipValue()
          }
        }
        reader.endObject()

        val rawTakerPct = if (ratesMap != null) {
          decimalFeeToPercent(ratesMap["taker"])
        } else {
          legacyTakerBps?.takeIf { it >= 0.0 }?.let { (it / 100.0 * 10_000.0).roundToInt() / 10_000.0 }
        }
        val takerPct: Double = rawTakerPct ?: return null

        val makerPct: Double = if (ratesMap != null) {
          decimalFeeToPercent(ratesMap["maker"]) ?: takerPct
        } else {
          legacyMakerBps?.takeIf { it >= 0.0 }?.let { (it / 100.0 * 10_000.0).roundToInt() / 10_000.0 } ?: takerPct
        }

        SyncedExchangeFeeSchedule(
          exchange = Exchange.BINANCE,
          takerBuyFeePct = takerPct,
          takerSellFeePct = takerPct,
          makerBuyFeePct = makerPct,
          makerSellFeePct = makerPct,
          buyTaxPct = 0.0,
          sellTaxPct = 0.0,
          sourceLabel = "API Akun Binance ($pair)",
          syncedPair = pair,
          isLiveApiSynced = true,
          lastUpdatedMillis = System.currentTimeMillis(),
        )
      }.getOrNull()
    }

    fun parseHtxTransactFeeJson(rawJson: String, pair: String): SyncedExchangeFeeSchedule? {
      return runCatching {
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        var code = 200
        var dataList: List<Map<String, String>> = emptyList()

        reader.beginObject()
        while (reader.hasNext()) {
          when (reader.nextName()) {
            "code" -> {
              if (reader.peek() == JsonReader.Token.NUMBER || reader.peek() == JsonReader.Token.STRING) {
                code = reader.nextString().toIntOrNull() ?: 200
              } else {
                reader.skipValue()
              }
            }
            "data" -> {
              if (reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                val list = mutableListOf<Map<String, String>>()
                reader.beginArray()
                while (reader.hasNext()) {
                  if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                    list.add(readFlatObject(reader))
                  } else {
                    reader.skipValue()
                  }
                }
                reader.endArray()
                dataList = list
              } else {
                reader.skipValue()
              }
            }
            else -> reader.skipValue()
          }
        }
        reader.endObject()

        if (code != 200 || dataList.isEmpty()) return null
        val targetSym = pair.replace("/", "").lowercase(Locale.US)
        val obj = dataList.firstOrNull { it["symbol"].equals(targetSym, ignoreCase = true) } ?: dataList.first()

        val takerPct = decimalFeeToPercent(obj["actualTakerRate"])
          ?: decimalFeeToPercent(obj["takerFeeRate"])
          ?: return null
        val makerPct = decimalFeeToPercent(obj["actualMakerRate"])
          ?: decimalFeeToPercent(obj["makerFeeRate"])
          ?: takerPct

        SyncedExchangeFeeSchedule(
          exchange = Exchange.HTX,
          takerBuyFeePct = takerPct,
          takerSellFeePct = takerPct,
          makerBuyFeePct = makerPct,
          makerSellFeePct = makerPct,
          buyTaxPct = 0.0,
          sellTaxPct = 0.0,
          sourceLabel = "API Akun HTX ($pair)",
          syncedPair = pair,
          isLiveApiSynced = true,
          lastUpdatedMillis = System.currentTimeMillis(),
        )
      }.getOrNull()
    }

    fun parseBinanceSpotHoldings(rawJson: String): List<SpotAssetHolding> {
      return runCatching {
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        val holdings = mutableListOf<SpotAssetHolding>()
        reader.beginObject()
        while (reader.hasNext()) {
          if (reader.nextName() == "balances" && reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
            reader.beginArray()
            while (reader.hasNext()) {
              if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                val item = readFlatObject(reader)
                val asset = item["asset"]?.trim()?.uppercase(Locale.US).orEmpty()
                val free = item["free"]?.toDoubleOrNull() ?: 0.0
                val locked = item["locked"]?.toDoubleOrNull() ?: 0.0
                val total = free + locked
                if (asset.isNotBlank() && total > 1e-12) {
                  holdings += SpotAssetHolding(
                    exchange = Exchange.BINANCE,
                    asset = asset,
                    freeQty = free,
                    lockedQty = locked,
                    totalQty = total,
                    quoteCurrency = "USDT",
                    isCashQuote = asset == "USDT",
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
        holdings
      }.getOrElse { emptyList() }
    }

    fun parseHtxSpotHoldings(rawJson: String): List<SpotAssetHolding> {
      return runCatching {
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        val freeMap = LinkedHashMap<String, Double>()
        val lockedMap = LinkedHashMap<String, Double>()
        reader.beginObject()
        while (reader.hasNext()) {
          if (reader.nextName() == "data" && reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
            reader.beginObject()
            while (reader.hasNext()) {
              if (reader.nextName() == "list" && reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
                reader.beginArray()
                while (reader.hasNext()) {
                  if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                    val item = readFlatObject(reader)
                    val currency = item["currency"]?.trim()?.uppercase(Locale.US).orEmpty()
                    val type = item["type"]?.trim()?.lowercase(Locale.US).orEmpty()
                    val bal = item["balance"]?.toDoubleOrNull() ?: 0.0
                    if (currency.isNotBlank() && bal > 0.0) {
                      when (type) {
                        "trade" -> freeMap[currency] = (freeMap[currency] ?: 0.0) + bal
                        "frozen" -> lockedMap[currency] = (lockedMap[currency] ?: 0.0) + bal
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
            reader.endObject()
          } else {
            reader.skipValue()
          }
        }
        reader.endObject()
        val allAssets = (freeMap.keys + lockedMap.keys).distinct()
        allAssets.mapNotNull { asset ->
          val free = freeMap[asset] ?: 0.0
          val locked = lockedMap[asset] ?: 0.0
          val total = free + locked
          if (total <= 1e-12) null
          else {
            SpotAssetHolding(
              exchange = Exchange.HTX,
              asset = asset,
              freeQty = free,
              lockedQty = locked,
              totalQty = total,
              quoteCurrency = "USDT",
              isCashQuote = asset == "USDT",
            )
          }
        }
      }.getOrElse { emptyList() }
    }

    fun parseIndodaxSpotHoldings(
      rawJson: String,
      primaryQuoteCurrency: String = "IDR",
    ): List<SpotAssetHolding> {
      return runCatching {
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        var freeRaw: Map<String, String> = emptyMap()
        var holdRaw: Map<String, String> = emptyMap()
        reader.beginObject()
        while (reader.hasNext()) {
          if (reader.nextName() == "return" && reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
            reader.beginObject()
            while (reader.hasNext()) {
              when (reader.nextName()) {
                "balance" -> {
                  if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                    freeRaw = readFlatObject(reader)
                  } else {
                    reader.skipValue()
                  }
                }
                "balance_hold" -> {
                  if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
                    holdRaw = readFlatObject(reader)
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
        reader.endObject()

        val allAssets = (freeRaw.keys + holdRaw.keys).map { it.trim().uppercase(Locale.US) }.filter { it.isNotBlank() }.distinct()
        val quoteUpper = primaryQuoteCurrency.trim().uppercase(Locale.US).ifBlank { "IDR" }
        allAssets.mapNotNull { assetUpper ->
          val keyLower = assetUpper.lowercase(Locale.US)
          val free = (freeRaw[keyLower] ?: freeRaw[assetUpper])?.toDoubleOrNull() ?: 0.0
          val locked = (holdRaw[keyLower] ?: holdRaw[assetUpper])?.toDoubleOrNull() ?: 0.0
          val total = free + locked
          if (total <= 1e-12) null
          else {
            SpotAssetHolding(
              exchange = Exchange.INDODAX,
              asset = assetUpper,
              freeQty = free,
              lockedQty = locked,
              totalQty = total,
              quoteCurrency = quoteUpper,
              isCashQuote = assetUpper == quoteUpper,
            )
          }
        }
      }.getOrElse { emptyList() }
    }

    private fun readFlatObjectList(rawJson: String): List<Map<String, String>> {
      val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
      val result = mutableListOf<Map<String, String>>()
      reader.beginArray()
      while (reader.hasNext()) {
        if (reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
          result.add(readFlatObject(reader))
        } else {
          reader.skipValue()
        }
      }
      reader.endArray()
      return result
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
  }
}
