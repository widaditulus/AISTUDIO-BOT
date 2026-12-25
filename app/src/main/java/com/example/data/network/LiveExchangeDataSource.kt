package com.example.data.network

import com.example.data.bot.BulkMarketPairQuote
import com.example.data.bot.FullMarketDataProvider
import com.example.data.bot.SpotPairMetadata
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroTimeframe
import com.example.model.MarketPriceQuote
import com.example.model.OhlcvCandle
import com.example.model.OrderbookDepthAnalysis
import com.example.model.ShortTimeframe
import com.example.model.SyncedExchangeFeeSchedule
import com.example.model.TopCoinOpportunity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import com.squareup.moshi.JsonReader
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

data class ExchangeCandleBundle(
  val ticker: LiveTickerSnapshot,
  val shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
  val longTermCandles: Map<MacroTimeframe, List<OhlcvCandle>>,
  val orderbookDepth: OrderbookDepthAnalysis? = null,
  val unavailableMacroTimeframes: Set<MacroTimeframe> = emptySet(),
  val isDataValid: Boolean = true,
  val dataInvalidReasonId: String? = null,
)

internal data class FailClosedCandleAssembly(
  val candles: Map<ShortTimeframe, List<OhlcvCandle>>,
  val isDataValid: Boolean,
  val invalidReasonId: String? = null,
)

internal data class CandleBundleValidity(
  val isDataValid: Boolean,
  val invalidReasonId: String? = null,
)

/** Keep each short TF on its own series. Never relabel another TF as the requested one. */
internal fun assembleShortTermCandlesFailClosed(
  c5m: List<OhlcvCandle>,
  c15m: List<OhlcvCandle>,
  c1h: List<OhlcvCandle>,
  resample5mTo10m: (List<OhlcvCandle>) -> List<OhlcvCandle>,
): FailClosedCandleAssembly {
  val c10m = if (c5m.isNotEmpty()) resample5mTo10m(c5m) else emptyList()
  val candles = mapOf(
    ShortTimeframe.M5 to c5m,
    ShortTimeframe.M10 to c10m,
    ShortTimeframe.M15 to c15m,
    ShortTimeframe.M60 to c1h,
  )
  val missing = ShortTimeframe.entries.filter { candles[it].orEmpty().isEmpty() }
  return FailClosedCandleAssembly(
    candles = candles,
    isDataValid = missing.isEmpty(),
    invalidReasonId = missing.takeIf { it.isNotEmpty() }?.let {
      "Timeframe ${it.joinToString { tf -> tf.key }} gagal diunduh — data tidak valid (fail-closed)."
    },
  )
}

/** Indodax M5/M10 come only from 1m resample; never fill them with 15m/1h. */
internal fun assembleIndodaxShortTermCandlesFailClosed(
  c1m: List<OhlcvCandle>,
  c15m: List<OhlcvCandle>,
  c1h: List<OhlcvCandle>,
  resample1mToMinutes: (List<OhlcvCandle>, Int) -> List<OhlcvCandle>,
  resample5mTo10m: (List<OhlcvCandle>) -> List<OhlcvCandle>,
): FailClosedCandleAssembly {
  val c5m = resample1mToMinutes(c1m, 5)
  val c10m = resample1mToMinutes(c1m, 10).ifEmpty {
    if (c5m.isNotEmpty()) resample5mTo10m(c5m) else emptyList()
  }
  return assembleShortTermCandlesFailClosed(
    c5m = c5m,
    c15m = c15m,
    c1h = c1h,
    resample5mTo10m = { c10m.ifEmpty { resample5mTo10m(it) } },
  )
}

internal fun candleBundleValidity(
  shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
  longTermCandles: Map<MacroTimeframe, List<OhlcvCandle>>,
): CandleBundleValidity {
  val missingShort = ShortTimeframe.entries.filter { shortTermCandles[it].orEmpty().isEmpty() }
  val d1Missing = longTermCandles[MacroTimeframe.D1].orEmpty().isEmpty()
  if (missingShort.isEmpty() && !d1Missing) {
    return CandleBundleValidity(isDataValid = true)
  }
  val parts = buildList {
    if (missingShort.isNotEmpty()) {
      add("Timeframe ${missingShort.joinToString { it.key }} kosong")
    }
    if (d1Missing) add("Makro D1 tidak tersedia")
  }
  return CandleBundleValidity(
    isDataValid = false,
    invalidReasonId = "${parts.joinToString("; ")} — data tidak valid (fail-closed).",
  )
}

internal fun buildMacroCandlesMap(
  c4h: List<OhlcvCandle>,
  c1d: List<OhlcvCandle>,
  c1w: List<OhlcvCandle>,
): Map<MacroTimeframe, List<OhlcvCandle>> = mapOf(
  MacroTimeframe.H4 to c4h,
  MacroTimeframe.D1 to c1d,
  MacroTimeframe.W1 to c1w,
)

internal fun normalizeCandleFetchLimit(limit: Int): Int = limit.coerceIn(30, 300)

class LiveExchangeDataSource(
  private val indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
) : FullMarketDataProvider {
  private val client: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(12, TimeUnit.SECONDS)
    .readTimeout(15, TimeUnit.SECONDS)
    .writeTimeout(15, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .build()

  @Volatile
  private var activeBinanceHost: String = BINANCE_HOSTS.first()

  private val indodax24hRefCache = ConcurrentHashMap<String, Double>()

  private data class CachedCandlesEntry(
    val fetchedAtMillis: Long,
    val candles: List<OhlcvCandle>,
  )

  private val stage2CandleCache = ConcurrentHashMap<String, CachedCandlesEntry>()
  private val bestBidAskCache = ConcurrentHashMap<String, Pair<Double, Double>>()

  fun getCachedBestBidAsk(exchange: Exchange, symbol: String): Pair<Double, Double>? =
    bestBidAskCache["${exchange.id}|${symbol.uppercase()}"]

  private fun recordBestBidAsk(exchange: Exchange, symbol: String, bid: Double, ask: Double) {
    if (bid.isFinite() && ask.isFinite() && bid > 0.0 && ask > 0.0 && ask >= bid) {
      bestBidAskCache["${exchange.id}|${symbol.uppercase()}"] = bid to ask
    }
  }

  suspend fun fetchLiveTicker(exchange: Exchange, symbol: String): LiveTickerSnapshot =
    withContext(Dispatchers.IO) {
      val started = System.currentTimeMillis()
      when (exchange) {
        Exchange.BINANCE -> {
          val binanceSym = symbol.replace("/", "").uppercase()
          val json = JSONObject(getBinanceBody("/api/v3/ticker/24hr?symbol=$binanceSym"))
          val last = json.optDoubleOrString("lastPrice")
          val bid = json.optDoubleOrNull("bidPrice") ?: last
          val ask = json.optDoubleOrNull("askPrice") ?: last
          recordBestBidAsk(exchange, symbol, bid, ask)
          LiveTickerSnapshot(
            exchange = exchange,
            symbol = symbol,
            lastPrice = last,
            high24h = json.optDoubleOrString("highPrice"),
            low24h = json.optDoubleOrString("lowPrice"),
            change24hPct = json.optDoubleOrString("priceChangePercent"),
            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
            isWebSocketLive = false,
          )
        }
        Exchange.HTX -> {
          val htxSym = symbol.replace("/", "").lowercase()
          val root = JSONObject(getBody("https://api.huobi.pro/market/detail/merged?symbol=$htxSym"))
          val tick = root.getJSONObject("tick")
          val close = tick.getDouble("close")
          val open = tick.optDouble("open", close).takeIf { it > 0.0 } ?: close
          val bid = tick.optJSONArray("bid")?.optDouble(0, close) ?: close
          val ask = tick.optJSONArray("ask")?.optDouble(0, close) ?: close
          recordBestBidAsk(exchange, symbol, bid, ask)
          val pct = ((close - open) / open) * 100.0
          LiveTickerSnapshot(
            exchange = exchange,
            symbol = symbol,
            lastPrice = close,
            high24h = tick.getDouble("high"),
            low24h = tick.getDouble("low"),
            change24hPct = pct,
            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
          )
        }
        Exchange.INDODAX -> {
          val indodaxPair = symbol.replace("/", "").lowercase()
          val root = JSONObject(getBody("https://indodax.com/api/ticker/$indodaxPair"))
          val ticker = root.getJSONObject("ticker")
          val last = ticker.optDoubleOrString("last")
          val high = ticker.optDoubleOrString("high")
          val low = ticker.optDoubleOrString("low")
          val bid = ticker.optDoubleOrNull("buy") ?: last
          val ask = ticker.optDoubleOrNull("sell") ?: last
          recordBestBidAsk(exchange, symbol, bid, ask)
          val apiRef24h = ticker.optDoubleOrNull("open") ?: ticker.optDoubleOrNull("price_24h")
          if (apiRef24h != null && apiRef24h > 0.0 && apiRef24h.isFinite()) {
            indodax24hRefCache[symbol.uppercase()] = apiRef24h
          }
          val open24h = apiRef24h ?: indodax24hRefCache[symbol.uppercase()]
          val pct = computeIndodaxChange24hPct(last, high, low, open24h)
          LiveTickerSnapshot(
            exchange = exchange,
            symbol = symbol,
            lastPrice = last,
            high24h = high,
            low24h = low,
            change24hPct = pct,
            latencyMs = (System.currentTimeMillis() - started).coerceAtLeast(1L),
          )
        }
      }
    }

  suspend fun fetchAllCandlesAndTicker(exchange: Exchange, symbol: String): ExchangeCandleBundle =
    withContext(Dispatchers.IO) {
      coroutineScope {
        when (exchange) {
          Exchange.BINANCE -> {
            val tickerDef = async { fetchLiveTicker(exchange, symbol) }
            val c5mDef = async { runCatching { fetchBinanceKlines(symbol, "5m", 250) }.getOrElse { emptyList() } }
            val c15mDef = async { runCatching { fetchBinanceKlines(symbol, "15m", 250) }.getOrElse { emptyList() } }
            val c1hDef = async { runCatching { fetchBinanceKlines(symbol, "1h", 250) }.getOrElse { emptyList() } }
            val c4hDef = async { runCatching { fetchBinanceKlines(symbol, "4h", 250) }.getOrElse { emptyList() } }
            val c1dDef = async { runCatching { fetchBinanceKlines(symbol, "1d", 250) }.getOrElse { emptyList() } }
            val c1wDef = async { runCatching { fetchBinanceKlines(symbol, "1w", 220) }.getOrElse { emptyList() } }
            val depthDef = async { runCatching { fetchOrderbookDepth(exchange, symbol) }.getOrNull() }

            val ticker = tickerDef.await()
            val c5m = c5mDef.await()
            val c15m = c15mDef.await()
            val c1h = c1hDef.await()
            if (c5m.isEmpty() && c15m.isEmpty() && c1h.isEmpty()) {
              throw IOException("Candle OHLCV Binance tidak tersedia untuk $symbol")
            }
            val assembled = assembleShortTermCandlesFailClosed(
              c5m = c5m,
              c15m = c15m,
              c1h = c1h,
              resample5mTo10m = indicatorEngine::resample5mTo10m,
            )
            val macroMap = buildMacroCandlesMap(
              c4h = c4hDef.await(),
              c1d = c1dDef.await(),
              c1w = c1wDef.await(),
            )
            val validity = candleBundleValidity(assembled.candles, macroMap)
            ExchangeCandleBundle(
              ticker = ticker,
              shortTermCandles = assembled.candles,
              longTermCandles = macroMap,
              orderbookDepth = depthDef.await(),
              unavailableMacroTimeframes = macroMap.filterValues { it.isEmpty() }.keys,
              isDataValid = assembled.isDataValid && validity.isDataValid,
              dataInvalidReasonId = assembled.invalidReasonId ?: validity.invalidReasonId,
            )
          }

          Exchange.HTX -> {
            val tickerDef = async { fetchLiveTicker(exchange, symbol) }
            val c5mDef = async { runCatching { fetchHtxKlines(symbol, "5min", 220) }.getOrElse { emptyList() } }
            val c15mDef = async { runCatching { fetchHtxKlines(symbol, "15min", 220) }.getOrElse { emptyList() } }
            val c1hDef = async { runCatching { fetchHtxKlines(symbol, "60min", 220) }.getOrElse { emptyList() } }
            val c4hDef = async { runCatching { fetchHtxKlines(symbol, "4hour", 220) }.getOrElse { emptyList() } }
            val c1dDef = async { runCatching { fetchHtxKlines(symbol, "1day", 220) }.getOrElse { emptyList() } }
            val c1wDef = async { runCatching { fetchHtxKlines(symbol, "1week", 200) }.getOrElse { emptyList() } }
            val depthDef = async { runCatching { fetchOrderbookDepth(exchange, symbol) }.getOrNull() }

            val ticker = tickerDef.await()
            val c5m = c5mDef.await()
            val c15m = c15mDef.await()
            val c1h = c1hDef.await()
            if (c5m.isEmpty() && c15m.isEmpty() && c1h.isEmpty()) {
              throw IOException("Candle OHLCV HTX tidak tersedia untuk $symbol")
            }
            val assembled = assembleShortTermCandlesFailClosed(
              c5m = c5m,
              c15m = c15m,
              c1h = c1h,
              resample5mTo10m = indicatorEngine::resample5mTo10m,
            )
            val macroMap = buildMacroCandlesMap(
              c4h = c4hDef.await(),
              c1d = c1dDef.await(),
              c1w = c1wDef.await(),
            )
            val validity = candleBundleValidity(assembled.candles, macroMap)
            ExchangeCandleBundle(
              ticker = ticker,
              shortTermCandles = assembled.candles,
              longTermCandles = macroMap,
              orderbookDepth = depthDef.await(),
              unavailableMacroTimeframes = macroMap.filterValues { it.isEmpty() }.keys,
              isDataValid = assembled.isDataValid && validity.isDataValid,
              dataInvalidReasonId = assembled.invalidReasonId ?: validity.invalidReasonId,
            )
          }

          Exchange.INDODAX -> {
            val tickerDef = async { fetchLiveTicker(exchange, symbol) }
            val nowSec = System.currentTimeMillis() / 1000L
            // 1m candles over last 42 hours (~2,500 1m bars -> ~250 10m bars, ~500 5m bars)
            val c1mDef = async { runCatching { fetchIndodaxKlines(symbol, "1", nowSec - 42L * 3600L, nowSec) }.getOrElse { emptyList() } }
            val c15mDef = async { runCatching { fetchIndodaxKlines(symbol, "15", nowSec - 250L * 15L * 60L, nowSec) }.getOrElse { emptyList() } }
            val c1hDef = async { runCatching { fetchIndodaxKlines(symbol, "60", nowSec - 250L * 3600L, nowSec) }.getOrElse { emptyList() } }
            val c4hDef = async { runCatching { fetchIndodaxKlines(symbol, "240", nowSec - 250L * 4L * 3600L, nowSec) }.getOrElse { emptyList() } }
            val c1dDef = async { runCatching { fetchIndodaxKlines(symbol, "1D", nowSec - 250L * 86400L, nowSec) }.getOrElse { emptyList() } }
            val c1wDef = async { runCatching { fetchIndodaxKlines(symbol, "1W", nowSec - 200L * 7L * 86400L, nowSec) }.getOrElse { emptyList() } }
            val depthDef = async { runCatching { fetchOrderbookDepth(exchange, symbol) }.getOrNull() }

            val baseTicker = tickerDef.await()
            val c1m = c1mDef.await()
            val c15m = c15mDef.await()
            val c1h = c1hDef.await()
            val assembled = assembleIndodaxShortTermCandlesFailClosed(
              c1m = c1m,
              c15m = c15m,
              c1h = c1h,
              resample1mToMinutes = indicatorEngine::resample1mToMinutes,
              resample5mTo10m = indicatorEngine::resample5mTo10m,
            )
            val c1d = c1dDef.await()

            val accurate24hPct = if (c1d.size >= 2) {
              val prevClose = c1d[c1d.lastIndex - 1].close
              if (prevClose > 0.0) {
                indodax24hRefCache[symbol.uppercase()] = prevClose
                ((baseTicker.lastPrice - prevClose) / prevClose) * 100.0
              } else {
                baseTicker.change24hPct
              }
            } else {
              baseTicker.change24hPct
            }

            val macroMap = buildMacroCandlesMap(
              c4h = c4hDef.await(),
              c1d = c1d,
              c1w = c1wDef.await(),
            )
            val validity = candleBundleValidity(assembled.candles, macroMap)
            ExchangeCandleBundle(
              ticker = baseTicker.copy(change24hPct = accurate24hPct),
              shortTermCandles = assembled.candles,
              longTermCandles = macroMap,
              orderbookDepth = depthDef.await(),
              unavailableMacroTimeframes = macroMap.filterValues { it.isEmpty() }.keys,
              isDataValid = assembled.isDataValid && validity.isDataValid,
              dataInvalidReasonId = assembled.invalidReasonId ?: validity.invalidReasonId,
            )
          }
        }
      }
    }

  suspend fun fetchOrderbookDepth(exchange: Exchange, symbol: String): OrderbookDepthAnalysis? =
    withContext(Dispatchers.IO) {
      when (exchange) {
        Exchange.BINANCE -> {
          val sym = symbol.replace("/", "").uppercase()
          val raw = getBinanceBody("/api/v3/depth?symbol=$sym&limit=20")
          parseBinanceOrderbookDepthJson(raw, symbol, indicatorEngine)
        }
        Exchange.HTX -> {
          val sym = symbol.replace("/", "").lowercase()
          val raw = getBody("https://api.huobi.pro/market/depth?symbol=$sym&depth=20&type=step0")
          parseHtxOrderbookDepthJson(raw, symbol, indicatorEngine)
        }
        Exchange.INDODAX -> {
          val pairId = symbol.replace("/", "").lowercase()
          val raw = getBody("https://indodax.com/api/depth/$pairId")
          parseIndodaxOrderbookDepthJson(raw, symbol, indicatorEngine)
        }
      }
    }

  /**
   * Real-time sub-second WebSocket miniTicker stream for Binance active pair.
   * Starts on data-stream.binance.vision (no geo-block), falls back to stream.binance.com on failure.
   */
  fun observeBinanceMiniTicker(symbol: String): Flow<LiveTickerSnapshot> = callbackFlow {
    val streamSym = symbol.replace("/", "").lowercase()
    val streamUrls = listOf(
      "wss://data-stream.binance.vision/ws/${streamSym}@miniTicker",
      "wss://stream.binance.com:9443/ws/${streamSym}@miniTicker",
    )
    val reconnectExecutor = Executors.newSingleThreadScheduledExecutor()
    val scheduledRetry = java.util.concurrent.atomic.AtomicReference<ScheduledFuture<*>?>(null)
    val currentWs = java.util.concurrent.atomic.AtomicReference<WebSocket?>(null)
    val closedByFlow = java.util.concurrent.atomic.AtomicBoolean(false)
    val reconnectAttempt = java.util.concurrent.atomic.AtomicInteger(0)

    var connectRef: ((Int) -> Unit)? = null

    fun connectWithAutoReconnect(index: Int) {
      if (closedByFlow.get()) return
      val safeIdx = index % streamUrls.size
      val request = Request.Builder().url(streamUrls[safeIdx]).build()
      val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
          reconnectAttempt.set(0)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
          try {
            val obj = JSONObject(text)
            val close = obj.optDoubleOrString("c")
            val open = obj.optDoubleOrString("o")
            val high = obj.optDoubleOrString("h")
            val low = obj.optDoubleOrString("l")
            if (!close.isFinite() || close <= 0.0) return
            val pct = if (open > 0.0) ((close - open) / open) * 100.0 else 0.0
            trySend(
              LiveTickerSnapshot(
                exchange = Exchange.BINANCE,
                symbol = symbol,
                lastPrice = close,
                high24h = high,
                low24h = low,
                change24hPct = pct,
                latencyMs = 1L,
                isWebSocketLive = true,
                fetchedAtMillis = System.currentTimeMillis(),
              ),
            )
          } catch (_: Exception) {
            // Ignore malformed frame
          }
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
          if (!closedByFlow.get() && !reconnectExecutor.isShutdown) {
            val attempt = reconnectAttempt.getAndIncrement()
            val backoffMs = (1000L * (1L shl attempt.coerceAtMost(4))).coerceAtMost(15_000L)
            val next = reconnectExecutor.schedule({ connectRef?.invoke(safeIdx) }, backoffMs, TimeUnit.MILLISECONDS)
            scheduledRetry.getAndSet(next)?.cancel(false)
          }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
          if (!closedByFlow.get() && !reconnectExecutor.isShutdown) {
            val attempt = reconnectAttempt.getAndIncrement()
            val backoffMs = (1000L * (1L shl attempt.coerceAtMost(4))).coerceAtMost(15_000L)
            val next = reconnectExecutor.schedule({ connectRef?.invoke(safeIdx + 1) }, backoffMs, TimeUnit.MILLISECONDS)
            scheduledRetry.getAndSet(next)?.cancel(false)
          }
        }
      }
      val newWs = client.newWebSocket(request, listener)
      currentWs.getAndSet(newWs)?.close(1000, "Replacing stream")
    }
    connectRef = ::connectWithAutoReconnect

    connectWithAutoReconnect(0)
    awaitClose {
      closedByFlow.set(true)
      scheduledRetry.getAndSet(null)?.cancel(true)
      currentWs.getAndSet(null)?.close(1000, "Closing active stream")
      reconnectExecutor.shutdownNow()
    }
  }

  /**
   * Fetches all live registered spot trading pairs for the given exchange,
   * prioritizing the 20+ popular coins first followed by all remaining symbols.
   */
  suspend fun fetchExchangeSupportedPairs(exchange: Exchange): List<String> = withContext(Dispatchers.IO) {
    val dynamicPairs = try {
      when (exchange) {
        Exchange.BINANCE -> {
          val arr = JSONArray(getBinanceBody("/api/v3/ticker/price"))
          buildList {
            for (i in 0 until arr.length()) {
              val sym = arr.getJSONObject(i).optString("symbol", "")
              if (sym.endsWith("USDT") && sym.length > 4) {
                add("${sym.removeSuffix("USDT")}/USDT")
              }
            }
          }
        }
        Exchange.HTX -> {
          val root = JSONObject(getBody("https://api.huobi.pro/v1/common/symbols"))
          val data = root.optJSONArray("data") ?: JSONArray()
          buildList {
            for (i in 0 until data.length()) {
              val obj = data.getJSONObject(i)
              if (obj.optString("state") == "online" &&
                obj.optString("quote-currency").equals("usdt", ignoreCase = true)
              ) {
                val base = obj.optString("base-currency").uppercase()
                if (base.isNotBlank()) add("$base/USDT")
              }
            }
          }
        }
        Exchange.INDODAX -> {
          val arr = JSONArray(getBody("https://indodax.com/api/pairs"))
          buildList {
            for (i in 0 until arr.length()) {
              val obj = arr.getJSONObject(i)
              val traded = obj.optString("traded_currency").uppercase()
              val base = obj.optString("base_currency").uppercase()
              if (traded.isNotBlank() && (base == "IDR" || base == "USDT")) {
                add("$traded/$base")
              }
            }
          }
        }
      }
    } catch (_: Exception) {
      emptyList()
    }

    val popularSet = exchange.pairs.toSet()
    val extra = dynamicPairs.distinct().filter { it !in popularSet }.sorted()
    (exchange.pairs + extra).distinct()
  }

  /**
   * Fetches up-to-date public Buy & Sell fees (Taker + Maker) plus statutory tax for the given exchange and pair.
   */
  suspend fun fetchPublicExchangeFeeSchedule(
    exchange: Exchange,
    pair: String,
  ): SyncedExchangeFeeSchedule = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    when (exchange) {
      Exchange.INDODAX -> {
        val rawPairsJson = getBody("https://indodax.com/api/pairs")
        parseIndodaxPublicFeeFromPairsJson(rawPairsJson, pair, now)
          ?: throw IOException("Struktur biaya Indodax untuk $pair tidak ditemukan")
      }
      Exchange.BINANCE -> {
        val binanceSym = pair.replace("/", "").uppercase()
        val infoRaw = getBinanceBody("/api/v3/exchangeInfo?symbol=$binanceSym")
        val symbols = JSONObject(infoRaw).optJSONArray("symbols")
        if (symbols == null || symbols.length() == 0) {
          throw IOException("Pair $pair tidak aktif di Binance Spot")
        }
        SyncedExchangeFeeSchedule(
          exchange = Exchange.BINANCE,
          takerBuyFeePct = Exchange.BINANCE.defaultTakerFeePct,
          takerSellFeePct = Exchange.BINANCE.defaultTakerFeePct,
          makerBuyFeePct = Exchange.BINANCE.defaultMakerFeePct,
          makerSellFeePct = Exchange.BINANCE.defaultMakerFeePct,
          buyTaxPct = Exchange.BINANCE.buyVatPct,
          sellTaxPct = Exchange.BINANCE.sellIncomeTaxPct,
          sourceLabel = "API Publik Binance ($pair)",
          syncedPair = pair,
          isLiveApiSynced = true,
          lastUpdatedMillis = now,
        )
      }
      Exchange.HTX -> {
        val htxSym = pair.replace("/", "").lowercase()
        val root = JSONObject(getBody("https://api.huobi.pro/v1/common/symbols"))
        val data = root.optJSONArray("data")
        var found = false
        if (data != null) {
          for (i in 0 until data.length()) {
            val obj = data.getJSONObject(i)
            if (obj.optString("symbol").equals(htxSym, ignoreCase = true) &&
              obj.optString("state") == "online"
            ) {
              found = true
              break
            }
          }
        }
        if (!found) {
          throw IOException("Pair $pair tidak berstatus online di HTX")
        }
        SyncedExchangeFeeSchedule(
          exchange = Exchange.HTX,
          takerBuyFeePct = Exchange.HTX.defaultTakerFeePct,
          takerSellFeePct = Exchange.HTX.defaultTakerFeePct,
          makerBuyFeePct = Exchange.HTX.defaultMakerFeePct,
          makerSellFeePct = Exchange.HTX.defaultMakerFeePct,
          buyTaxPct = Exchange.HTX.buyVatPct,
          sellTaxPct = Exchange.HTX.sellIncomeTaxPct,
          sourceLabel = "API Publik HTX ($pair)",
          syncedPair = pair,
          isLiveApiSynced = true,
          lastUpdatedMillis = now,
        )
      }
    }
  }

  /**
   * Scans real-time 24h market summaries + OHLCV candles to compute Wilder RSI(14) and momentum
   * scores across all supported exchanges (Indodax, Binance, HTX).
   */
  suspend fun fetchTopCoinOpportunities(
    exchange: Exchange,
    timeframe: ShortTimeframe = ShortTimeframe.M15,
    settings: AppSettings = AppSettings(),
  ): List<TopCoinOpportunity> =
    withContext(Dispatchers.IO) {
      val candidates = fetchBulkTickerCandidates(exchange)
      if (candidates.isEmpty()) return@withContext emptyList()

      val topMomentum = candidates.sortedByDescending { it.preScore }.take(6)
      val dipWatch = candidates
        .filter { it.change24hPct <= -1.0 }
        .sortedBy { it.change24hPct }
        .take(3)
      val shortlisted = (topMomentum + dipWatch)
        .distinctBy { it.symbol }
        .take(8)

      val evaluated = coroutineScope {
        shortlisted.map { cand ->
          async {
            val candles = runCatching {
              fetchScannerCandles(exchange = exchange, symbol = cand.symbol, timeframe = timeframe)
            }.getOrElse { emptyList() }

            indicatorEngine.evaluateScannerOpportunityFromCandles(
              exchange = exchange,
              symbol = cand.symbol,
              lastPrice = cand.lastPrice,
              change24hPct = cand.change24hPct,
              preScore = cand.preScore,
              timeframe = timeframe,
              candles = candles,
              quoteVolume24h = cand.quoteVolume24h,
              feeProfileOverride = settings.feeProfileFor(exchange, cand.symbol),
            )
          }
        }.awaitAll()
      }

      val eligible = evaluated.filter { it.isMomentumEligible }.sortedByDescending { it.buyScorePct }
      val fallback = evaluated.filterNot { it.isMomentumEligible }.sortedByDescending { it.buyScorePct }
      if (eligible.size >= 3) {
        eligible.take(6)
      } else {
        (eligible + fallback).take(6)
      }
    }

  /**
   * Runs the RSI(14) + momentum scanner concurrently across all supported exchanges.
   */
  suspend fun fetchAllExchangesMomentumScanner(
    timeframe: ShortTimeframe = ShortTimeframe.M15,
    settings: AppSettings = AppSettings(),
  ): Map<Exchange, List<TopCoinOpportunity>> =
    withContext(Dispatchers.IO) {
      coroutineScope {
        Exchange.entries.map { exchange ->
          async {
            exchange to runCatching {
              fetchTopCoinOpportunities(exchange = exchange, timeframe = timeframe, settings = settings)
            }.getOrElse { emptyList() }
          }
        }.awaitAll().toMap()
      }
    }

  private fun fetchScannerCandles(
    exchange: Exchange,
    symbol: String,
    timeframe: ShortTimeframe,
  ): List<OhlcvCandle> {
    return when (exchange) {
      Exchange.BINANCE -> when (timeframe) {
        ShortTimeframe.M5 -> fetchBinanceKlines(symbol, "5m", 60)
        ShortTimeframe.M10 -> indicatorEngine.resample5mTo10m(fetchBinanceKlines(symbol, "5m", 120))
        ShortTimeframe.M15 -> fetchBinanceKlines(symbol, "15m", 60)
        ShortTimeframe.M60 -> fetchBinanceKlines(symbol, "1h", 60)
      }
      Exchange.HTX -> when (timeframe) {
        ShortTimeframe.M5 -> fetchHtxKlines(symbol, "5min", 60)
        ShortTimeframe.M10 -> indicatorEngine.resample5mTo10m(fetchHtxKlines(symbol, "5min", 120))
        ShortTimeframe.M15 -> fetchHtxKlines(symbol, "15min", 60)
        ShortTimeframe.M60 -> fetchHtxKlines(symbol, "60min", 60)
      }
      Exchange.INDODAX -> {
        val nowSec = System.currentTimeMillis() / 1000L
        when (timeframe) {
          ShortTimeframe.M5 -> {
            val c1m = fetchIndodaxKlines(symbol, "1", nowSec - 12L * 3600L, nowSec)
            indicatorEngine.resample1mToMinutes(c1m, 5)
          }
          ShortTimeframe.M10 -> {
            val c1m = fetchIndodaxKlines(symbol, "1", nowSec - 20L * 3600L, nowSec)
            indicatorEngine.resample1mToMinutes(c1m, 10)
          }
          ShortTimeframe.M15 -> fetchIndodaxKlines(symbol, "15", nowSec - 65L * 15L * 60L, nowSec)
          ShortTimeframe.M60 -> fetchIndodaxKlines(symbol, "60", nowSec - 65L * 3600L, nowSec)
        }
      }
    }
  }

  private data class TickerCandidate(
    val symbol: String,
    val lastPrice: Double,
    val change24hPct: Double,
    val preScore: Double,
    val quoteVolume24h: Double = 0.0,
  )

  suspend fun fetchAllMarketPrices(exchange: Exchange): Map<String, MarketPriceQuote> =
    withContext(Dispatchers.IO) {
      when (exchange) {
        Exchange.BINANCE -> {
          val arr = JSONArray(getBinanceBody("/api/v3/ticker/24hr"))
          val map = LinkedHashMap<String, MarketPriceQuote>(arr.length())
          for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val rawSym = o.optString("symbol").uppercase()
            val quoteSuffix = when {
              rawSym.endsWith("USDT") && rawSym.length > 4 -> "USDT"
              rawSym.endsWith("USDC") && rawSym.length > 4 -> "USDC"
              rawSym.endsWith("FDUSD") && rawSym.length > 5 -> "FDUSD"
              else -> continue
            }
            val base = rawSym.removeSuffix(quoteSuffix)
            val last = o.optDoubleOrNull("lastPrice")?.takeIf { it > 0.0 } ?: continue
            val pct = o.optDoubleOrNull("priceChangePercent") ?: 0.0
            map["$base/$quoteSuffix"] = MarketPriceQuote(lastPrice = last, change24hPct = pct)
          }
          map
        }
        Exchange.HTX -> {
          val root = JSONObject(getBody("https://api.huobi.pro/market/tickers"))
          val data = root.optJSONArray("data") ?: return@withContext emptyMap()
          val map = LinkedHashMap<String, MarketPriceQuote>(data.length())
          for (i in 0 until data.length()) {
            val o = data.getJSONObject(i)
            val rawSym = o.optString("symbol").lowercase()
            if (!rawSym.endsWith("usdt") || rawSym.length <= 4) continue
            val base = rawSym.removeSuffix("usdt").uppercase()
            val close = o.optDouble("close", 0.0)
            if (close <= 0.0 || !close.isFinite()) continue
            val open = o.optDouble("open", close).takeIf { it > 0.0 } ?: close
            val pct = ((close - open) / open) * 100.0
            map["$base/USDT"] = MarketPriceQuote(lastPrice = close, change24hPct = pct)
          }
          map
        }
        Exchange.INDODAX -> {
          val root = JSONObject(getBody("https://indodax.com/api/summaries"))
          val tickers = root.optJSONObject("tickers") ?: return@withContext emptyMap()
          val prices24h = root.optJSONObject("prices_24h")
          val map = LinkedHashMap<String, MarketPriceQuote>()
          val keys = tickers.keys()
          while (keys.hasNext()) {
            val key = keys.next()
            val parts = key.split('_')
            if (parts.size != 2) continue
            val base = parts[0].uppercase()
            val quote = parts[1].uppercase()
            if (quote != "IDR" && quote != "USDT") continue
            val o = tickers.getJSONObject(key)
            val last = o.optDoubleOrNull("last")?.takeIf { it > 0.0 } ?: continue
            val high = o.optDoubleOrNull("high") ?: last
            val low = o.optDoubleOrNull("low") ?: last
            val compactKey = "${base.lowercase()}${quote.lowercase()}"
            val ref24h = prices24h?.optDoubleOrNull(compactKey)
              ?: prices24h?.optDoubleOrNull(key.lowercase())
            if (ref24h != null && ref24h > 0.0 && ref24h.isFinite()) {
              indodax24hRefCache["$base/$quote"] = ref24h
            }
            val pct = computeIndodaxChange24hPct(last, high, low, ref24h)
            map["$base/$quote"] = MarketPriceQuote(lastPrice = last, change24hPct = pct)
          }
          map
        }
      }
    }

  override suspend fun fetchBulkUniverseTickers(exchange: Exchange): List<BulkMarketPairQuote> =
    withContext(Dispatchers.IO) {
      when (exchange) {
        Exchange.BINANCE -> {
          val arr = JSONArray(getBinanceBody("/api/v3/ticker/24hr"))
          val metadata = parseBinanceSpotMetadata(getBinanceBody("/api/v3/exchangeInfo"))
          if (metadata.isEmpty()) return@withContext emptyList()
          buildList(arr.length()) {
            for (i in 0 until arr.length()) {
              val o = arr.getJSONObject(i)
              val rawSym = o.optString("symbol").uppercase()
              if (!rawSym.endsWith("USDT") || rawSym.length <= 4) continue
              val meta = metadata[rawSym] ?: continue
              val base = rawSym.removeSuffix("USDT")
              val last = o.optDoubleOrNull("lastPrice")?.takeIf { it.isFinite() && it > 0.0 } ?: continue
              val bid = o.optDoubleOrNull("bidPrice")?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
              val ask = o.optDoubleOrNull("askPrice")?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
              val quoteVol = o.optDoubleOrNull("quoteVolume")?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
              val pct = o.optDoubleOrNull("priceChangePercent")?.takeIf { it.isFinite() } ?: 0.0
              add(
                BulkMarketPairQuote(
                  exchange = Exchange.BINANCE,
                  symbol = "$base/USDT",
                  baseAsset = base,
                  quoteAsset = "USDT",
                  lastPrice = last,
                  highestBid = bid,
                  lowestAsk = ask,
                  quoteVolume24h = quoteVol,
                  change24hPct = pct,
                  metadata = meta,
                ),
              )
            }
          }
        }
        Exchange.HTX -> {
          val root = JSONObject(getBody("https://api.huobi.pro/market/tickers"))
          val data = root.optJSONArray("data") ?: return@withContext emptyList()
          val metadata = parseHtxSpotMetadata(getBody("https://api.huobi.pro/v1/common/symbols"))
          if (metadata.isEmpty()) return@withContext emptyList()
          buildList(data.length()) {
            for (i in 0 until data.length()) {
              val o = data.getJSONObject(i)
              val rawSym = o.optString("symbol").lowercase()
              if (!rawSym.endsWith("usdt") || rawSym.length <= 4) continue
              val meta = metadata[rawSym] ?: continue
              val base = rawSym.removeSuffix("usdt").uppercase()
              val close = o.optDoubleOrNull("close")?.takeIf { it.isFinite() && it > 0.0 } ?: continue
              val open = o.optDoubleOrNull("open")?.takeIf { it.isFinite() && it > 0.0 } ?: close
              val bid = o.optDoubleOrNull("bid")?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
              val ask = o.optDoubleOrNull("ask")?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
              val quoteVol = o.optDoubleOrNull("vol")?.takeIf { it.isFinite() && it >= 0.0 }
                ?: ((o.optDoubleOrNull("amount") ?: 0.0) * close)
              val pct = if (open > 0.0) ((close - open) / open) * 100.0 else 0.0
              add(
                BulkMarketPairQuote(
                  exchange = Exchange.HTX,
                  symbol = "$base/USDT",
                  baseAsset = base,
                  quoteAsset = "USDT",
                  lastPrice = close,
                  highestBid = bid,
                  lowestAsk = ask,
                  quoteVolume24h = quoteVol,
                  change24hPct = pct,
                  metadata = meta,
                ),
              )
            }
          }
        }
        Exchange.INDODAX -> {
          val root = JSONObject(getBody("https://indodax.com/api/summaries"))
          val tickers = root.optJSONObject("tickers") ?: return@withContext emptyList()
          val prices24h = root.optJSONObject("prices_24h")
          val activePairs = parseIndodaxActivePairs(getBody("https://indodax.com/api/pairs"))
          if (activePairs.isEmpty()) return@withContext emptyList()
          buildList {
            val keys = tickers.keys()
            while (keys.hasNext()) {
              val key = keys.next()
              val parts = key.split('_')
              if (parts.size != 2) continue
              val base = parts[0].uppercase()
              val quote = parts[1].uppercase()
              if (quote != "IDR" && quote != "USDT") continue
              if ("$base/$quote" !in activePairs) continue
              val o = tickers.getJSONObject(key)
              val last = o.optDoubleOrNull("last")?.takeIf { it.isFinite() && it > 0.0 } ?: continue
              val high = o.optDoubleOrNull("high") ?: last
              val low = o.optDoubleOrNull("low") ?: last
              val bid = o.optDoubleOrNull("buy")?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
              val ask = o.optDoubleOrNull("sell")?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
              val quoteVol = o.optDoubleOrNull("vol_${quote.lowercase()}")?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
              val compactKey = "${base.lowercase()}${quote.lowercase()}"
              val ref24h = prices24h?.optDoubleOrNull(compactKey)
                ?: prices24h?.optDoubleOrNull(key.lowercase())
              if (ref24h != null && ref24h > 0.0 && ref24h.isFinite()) {
                indodax24hRefCache["$base/$quote"] = ref24h
              }
              val pct = computeIndodaxChange24hPct(last, high, low, ref24h)
              add(
                BulkMarketPairQuote(
                  exchange = Exchange.INDODAX,
                  symbol = "$base/$quote",
                  baseAsset = base,
                  quoteAsset = quote,
                  lastPrice = last,
                  highestBid = bid,
                  lowestAsk = ask,
                  quoteVolume24h = quoteVol,
                  change24hPct = pct,
                  metadata = SpotPairMetadata(status = "TRADING", isSpotTradingAllowed = true),
                ),
              )
            }
          }
        }
      }
    }

  /** Binance exchangeInfo â†’ status/permissions/tags per symbol. Empty map must fail closed. */
  private fun parseBinanceSpotMetadata(raw: String): Map<String, SpotPairMetadata> {
    val symbols = runCatching { JSONObject(raw).optJSONArray("symbols") }.getOrNull() ?: return emptyMap()
    val out = LinkedHashMap<String, SpotPairMetadata>()
    for (i in 0 until symbols.length()) {
      val o = symbols.optJSONObject(i) ?: continue
      val symbol = o.optString("symbol").uppercase()
      if (symbol.isBlank()) continue
      val tags = linkedSetOf<String>()
      o.optJSONArray("permissions")?.let { arr ->
        for (j in 0 until arr.length()) tags += arr.optString(j)
      }
      o.optJSONArray("tags")?.let { arr ->
        for (j in 0 until arr.length()) tags += arr.optString(j)
      }
      out[symbol] = SpotPairMetadata(
        status = o.optString("status").takeIf { it.isNotBlank() },
        isSpotTradingAllowed = if (o.has("isSpotTradingAllowed")) o.optBoolean("isSpotTradingAllowed") else null,
        riskTags = tags,
      )
    }
    return out
  }

  /** HTX symbols â†’ state per symbol; only `online` is tradable. */
  private fun parseHtxSpotMetadata(raw: String): Map<String, SpotPairMetadata> {
    val data = runCatching { JSONObject(raw).optJSONArray("data") }.getOrNull() ?: return emptyMap()
    val out = LinkedHashMap<String, SpotPairMetadata>()
    for (i in 0 until data.length()) {
      val o = data.optJSONObject(i) ?: continue
      val symbol = o.optString("symbol").lowercase()
      if (symbol.isBlank()) continue
      val state = o.optString("state")
      out[symbol] = SpotPairMetadata(
        status = state.takeIf { it.isNotBlank() },
        isSpotTradingAllowed = state.equals("online", ignoreCase = true),
      )
    }
    return out
  }

  /** Indodax /api/pairs is the active-pair authority; a failed read must fail closed. */
  private fun parseIndodaxActivePairs(raw: String): Set<String> {
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptySet()
    val out = linkedSetOf<String>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i) ?: continue
      val traded = o.optString("traded_currency").uppercase()
      val base = o.optString("base_currency").uppercase()
      if (traded.isNotBlank() && base.isNotBlank()) out += "$traded/$base"
    }
    return out
  }

  override suspend fun fetch15mCandles(exchange: Exchange, symbol: String, limit: Int): List<OhlcvCandle> =
    fetchCachedCandleTimeframe(exchange = exchange, symbol = symbol, timeframe = ShortTimeframe.M15, limit = limit)

  override suspend fun fetchMultiTimeframeCandles(
    exchange: Exchange,
    symbol: String,
    limit: Int,
  ): Map<ShortTimeframe, List<OhlcvCandle>> = coroutineScope {
    val safeLimit = normalizeCandleFetchLimit(limit)
    val c5mDef = async {
      runCatching { fetchCachedCandleTimeframe(exchange, symbol, ShortTimeframe.M5, safeLimit) }.getOrElse { emptyList() }
    }
    val c15mDef = async {
      runCatching { fetchCachedCandleTimeframe(exchange, symbol, ShortTimeframe.M15, safeLimit) }.getOrElse { emptyList() }
    }
    val c1hDef = async {
      runCatching { fetchCachedCandleTimeframe(exchange, symbol, ShortTimeframe.M60, safeLimit) }.getOrElse { emptyList() }
    }
    mapOf(
      ShortTimeframe.M5 to c5mDef.await(),
      ShortTimeframe.M15 to c15mDef.await(),
      ShortTimeframe.M60 to c1hDef.await(),
    )
  }

  private suspend fun fetchCachedCandleTimeframe(
    exchange: Exchange,
    symbol: String,
    timeframe: ShortTimeframe,
    limit: Int,
  ): List<OhlcvCandle> = withContext(Dispatchers.IO) {
    val safeLimit = normalizeCandleFetchLimit(limit)
    val cacheKey = "${exchange.id}|${symbol.uppercase()}|${timeframe.key}|$safeLimit"
    val nowMs = System.currentTimeMillis()
    val cached = stage2CandleCache[cacheKey]
    if (cached != null && (nowMs - cached.fetchedAtMillis) < 30_000L && cached.candles.isNotEmpty()) {
      return@withContext cached.candles
    }

    val fresh = when (exchange) {
      Exchange.BINANCE -> when (timeframe) {
        ShortTimeframe.M5 -> fetchBinanceKlines(symbol, "5m", safeLimit)
        ShortTimeframe.M10 -> indicatorEngine.resample5mTo10m(fetchBinanceKlines(symbol, "5m", (safeLimit * 2).coerceAtMost(240)))
        ShortTimeframe.M15 -> fetchBinanceKlines(symbol, "15m", safeLimit)
        ShortTimeframe.M60 -> fetchBinanceKlines(symbol, "1h", safeLimit)
      }
      Exchange.HTX -> when (timeframe) {
        ShortTimeframe.M5 -> fetchHtxKlines(symbol, "5min", safeLimit)
        ShortTimeframe.M10 -> indicatorEngine.resample5mTo10m(fetchHtxKlines(symbol, "5min", (safeLimit * 2).coerceAtMost(240)))
        ShortTimeframe.M15 -> fetchHtxKlines(symbol, "15min", safeLimit)
        ShortTimeframe.M60 -> fetchHtxKlines(symbol, "60min", safeLimit)
      }
      Exchange.INDODAX -> {
        val nowSec = nowMs / 1000L
        when (timeframe) {
          ShortTimeframe.M5 -> {
            val c1m = fetchIndodaxKlines(symbol, "1", nowSec - safeLimit.toLong() * 5L * 60L, nowSec)
            indicatorEngine.resample1mToMinutes(c1m, 5)
          }
          ShortTimeframe.M10 -> {
            val c1m = fetchIndodaxKlines(symbol, "1", nowSec - safeLimit.toLong() * 10L * 60L, nowSec)
            indicatorEngine.resample1mToMinutes(c1m, 10)
          }
          ShortTimeframe.M15 -> fetchIndodaxKlines(symbol, "15", nowSec - safeLimit.toLong() * 15L * 60L, nowSec)
          ShortTimeframe.M60 -> fetchIndodaxKlines(symbol, "60", nowSec - safeLimit.toLong() * 3600L, nowSec)
        }
      }
    }
    if (fresh.isNotEmpty()) {
      stage2CandleCache[cacheKey] = CachedCandlesEntry(fetchedAtMillis = nowMs, candles = fresh)
    }
    fresh
  }

  private fun fetchBulkTickerCandidates(exchange: Exchange): List<TickerCandidate> {
    val nonStablePairs = exchange.pairs.filter {
      it.substringBefore('/').trim().uppercase() !in QuantIndicatorEngine.STABLECOIN_BASES
    }
    val popularByRaw = nonStablePairs.associateBy { it.replace("/", "").uppercase() }
    return when (exchange) {
      Exchange.BINANCE -> {
        val arr = JSONArray(getBinanceBody("/api/v3/ticker/24hr"))
        buildList {
          for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val rawSym = o.optString("symbol").uppercase()
            val formatted = popularByRaw[rawSym] ?: continue
            val last = o.optDoubleOrNull("lastPrice") ?: continue
            val high = o.optDoubleOrNull("highPrice") ?: last
            val low = o.optDoubleOrNull("lowPrice") ?: last
            val pct = o.optDoubleOrNull("priceChangePercent") ?: 0.0
            val quoteVol = o.optDoubleOrNull("quoteVolume")?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            if (last > 0.0) {
              add(TickerCandidate(formatted, last, pct, scoreTickerCandidate(last, high, low, pct), quoteVol))
            }
          }
        }
      }
      Exchange.HTX -> {
        val popularLower = nonStablePairs.associateBy { it.replace("/", "").lowercase() }
        val root = JSONObject(getBody("https://api.huobi.pro/market/tickers"))
        val data = root.optJSONArray("data") ?: return emptyList()
        buildList {
          for (i in 0 until data.length()) {
            val o = data.getJSONObject(i)
            val rawSym = o.optString("symbol").lowercase()
            val formatted = popularLower[rawSym] ?: continue
            val close = o.optDouble("close", 0.0)
            val open = o.optDouble("open", close).takeIf { it > 0.0 } ?: close
            val high = o.optDouble("high", close)
            val low = o.optDouble("low", close)
            val volQuote = o.optDoubleOrNull("vol")?.takeIf { it.isFinite() && it >= 0.0 }
              ?: ((o.optDoubleOrNull("amount") ?: 0.0) * close)
            val pct = if (open > 0.0) ((close - open) / open) * 100.0 else 0.0
            if (close > 0.0) {
              add(TickerCandidate(formatted, close, pct, scoreTickerCandidate(close, high, low, pct), volQuote))
            }
          }
        }
      }
      Exchange.INDODAX -> {
        val popularUnderscore = nonStablePairs.associateBy { it.replace("/", "_").lowercase() }
        val root = JSONObject(getBody("https://indodax.com/api/summaries"))
        val tickers = root.optJSONObject("tickers") ?: return emptyList()
        val prices24h = root.optJSONObject("prices_24h")
        buildList {
          val keys = tickers.keys()
          while (keys.hasNext()) {
            val key = keys.next()
            val formatted = popularUnderscore[key.lowercase()] ?: continue
            val o = tickers.getJSONObject(key)
            val last = o.optDoubleOrNull("last") ?: continue
            val high = o.optDoubleOrNull("high") ?: last
            val low = o.optDoubleOrNull("low") ?: last
            val quoteLower = formatted.substringAfter('/', "IDR").lowercase()
            val quoteVol = o.optDoubleOrNull("vol_$quoteLower")?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val compactKey = key.replace("_", "").lowercase()
            val ref24h = prices24h?.optDoubleOrNull(compactKey)
              ?: prices24h?.optDoubleOrNull(key.lowercase())
            if (ref24h != null && ref24h > 0.0 && ref24h.isFinite()) {
              indodax24hRefCache[formatted.uppercase()] = ref24h
            }
            val pct = computeIndodaxChange24hPct(last, high, low, ref24h)
            if (last > 0.0) {
              add(TickerCandidate(formatted, last, pct, scoreTickerCandidate(last, high, low, pct), quoteVol))
            }
          }
        }
      }
    }
  }

  private fun scoreTickerCandidate(last: Double, high: Double, low: Double, pct24h: Double): Double {
    val rangePos = if (high > low) ((last - low) / (high - low)).coerceIn(0.0, 1.0) else 0.5
    val changeScore = when {
      pct24h in 0.8..9.5 -> 68.0 + pct24h * 2.2
      pct24h in -1.5..0.8 -> 55.0 + rangePos * 15.0
      pct24h > 9.5 -> 62.0 // slightly extended
      pct24h <= -6.0 -> 58.0 // oversold bounce watch
      else -> 44.0
    }
    return (changeScore * 0.75 + rangePos * 25.0).coerceIn(15.0, 92.0)
  }

  private fun fetchBinanceKlines(
    symbol: String,
    interval: String,
    limit: Int,
    endTimeMs: Long? = null,
  ): List<OhlcvCandle> {
    val sym = symbol.replace("/", "").uppercase()
    val safeLimit = limit.coerceIn(1, 1000)
    val endQuery = if (endTimeMs != null && endTimeMs > 0L) "&endTime=$endTimeMs" else ""
    val path = "/api/v3/klines?symbol=$sym&interval=$interval&limit=$safeLimit$endQuery"
    val arr = JSONArray(getBinanceBody(path))
    val list = ArrayList<OhlcvCandle>(arr.length())
    for (i in 0 until arr.length()) {
      val row = arr.optJSONArray(i) ?: continue
      val tsMs = row.optLong(0, 0L)
      val open = row.opt(1)?.toString()?.toDoubleOrNull() ?: continue
      val high = row.opt(2)?.toString()?.toDoubleOrNull() ?: continue
      val low = row.opt(3)?.toString()?.toDoubleOrNull() ?: continue
      val close = row.opt(4)?.toString()?.toDoubleOrNull() ?: continue
      val volume = row.opt(5)?.toString()?.toDoubleOrNull() ?: 0.0
      if (tsMs > 0L && close > 0.0 && close.isFinite()) {
        list.add(
          OhlcvCandle(
            timestampSec = tsMs / 1000L,
            open = open,
            high = high,
            low = low,
            close = close,
            volume = volume.coerceAtLeast(0.0),
          ),
        )
      }
    }
    return list
  }

  private fun fetchHtxKlines(symbol: String, period: String, size: Int): List<OhlcvCandle> {
    val sym = symbol.replace("/", "").lowercase()
    val safeSize = size.coerceIn(1, 2000)
    val url = "https://api.huobi.pro/market/history/kline?symbol=$sym&period=$period&size=$safeSize"
    val root = JSONObject(getBody(url))
    val data = root.optJSONArray("data") ?: return emptyList()
    val list = ArrayList<OhlcvCandle>(data.length())
    for (i in 0 until data.length()) {
      val obj = data.optJSONObject(i) ?: continue
      val ts = obj.optLong("id", 0L)
      val open = obj.optDoubleOrNull("open") ?: continue
      val high = obj.optDoubleOrNull("high") ?: continue
      val low = obj.optDoubleOrNull("low") ?: continue
      val close = obj.optDoubleOrNull("close") ?: continue
      val vol = obj.optDoubleOrNull("vol") ?: 0.0
      if (ts > 0L && close > 0.0 && close.isFinite()) {
        list.add(
          OhlcvCandle(
            timestampSec = ts,
            open = open,
            high = high,
            low = low,
            close = close,
            volume = vol.coerceAtLeast(0.0),
          ),
        )
      }
    }
    return list.sortedBy { it.timestampSec }
  }

  private fun fetchIndodaxKlines(symbol: String, tf: String, fromSec: Long, toSec: Long): List<OhlcvCandle> {
    val sym = symbol.replace("/", "").uppercase()
    val url = "https://indodax.com/tradingview/history_v2?symbol=$sym&tf=$tf&from=$fromSec&to=$toSec"
    val raw = getBody(url).trim()
    return parseIndodaxKlinesJson(raw)
  }

  /**
   * Fetches >= [minClosedCount] closed candles for backtest parity by paging backwards
   * across exchange API limits (Binance 1000/page, HTX up to 2000, Indodax time-window paging)
   * and caches per closed candle timestamp so the 10-second bot loop never re-downloads history.
   */
  suspend fun fetchBacktestClosedCandles(
    exchange: Exchange,
    symbol: String,
    timeframe: ShortTimeframe = ShortTimeframe.M15,
    minClosedCount: Int = 1000,
  ): List<OhlcvCandle> = withContext(Dispatchers.IO) {
    val target = minClosedCount.coerceIn(250, 2000)
    val cacheKey = "${exchange.id}|${symbol.uppercase()}|BT|${timeframe.key}|$target"
    val nowMs = System.currentTimeMillis()
    val nowSec = nowMs / 1000L
    val durationSec = timeframe.durationSec
    val cached = stage2CandleCache[cacheKey]
    if (cached != null && cached.candles.isNotEmpty()) {
      val lastClosedTs = cached.candles.last().timestampSec
      // Reuse cache while current candle interval hasn't closed yet (or within 60s minimum)
      if ((lastClosedTs + 2L * durationSec) > nowSec || (nowMs - cached.fetchedAtMillis) < 60_000L) {
        return@withContext cached.candles
      }
    }

    val raw = when (exchange) {
      Exchange.BINANCE -> {
        val interval = when (timeframe) {
          ShortTimeframe.M5, ShortTimeframe.M10 -> "5m"
          ShortTimeframe.M15 -> "15m"
          ShortTimeframe.M60 -> "1h"
        }
        val needRaw = if (timeframe == ShortTimeframe.M10) target * 2 else target
        val merged = LinkedHashMap<Long, OhlcvCandle>()
        var endMs: Long? = null
        repeat(4) {
          if (merged.size >= needRaw + 2) return@repeat
          val batch = runCatching { fetchBinanceKlines(symbol, interval, 1000, endMs) }.getOrElse { emptyList() }
          if (batch.isEmpty()) return@repeat
          for (c in batch) merged[c.timestampSec] = c
          val earliestSec = batch.minOf { it.timestampSec }
          endMs = earliestSec * 1000L - 1L
        }
        val sorted = merged.values.sortedBy { it.timestampSec }
        if (timeframe == ShortTimeframe.M10) indicatorEngine.resample5mTo10m(sorted) else sorted
      }
      Exchange.HTX -> {
        val period = when (timeframe) {
          ShortTimeframe.M5, ShortTimeframe.M10 -> "5min"
          ShortTimeframe.M15 -> "15min"
          ShortTimeframe.M60 -> "60min"
        }
        val needRaw = if (timeframe == ShortTimeframe.M10) target * 2 else target
        val batch = runCatching { fetchHtxKlines(symbol, period, needRaw + 2) }.getOrElse { emptyList() }
        if (timeframe == ShortTimeframe.M10) indicatorEngine.resample5mTo10m(batch) else batch
      }
      Exchange.INDODAX -> {
        val tf = when (timeframe) {
          ShortTimeframe.M5, ShortTimeframe.M10 -> "1"
          ShortTimeframe.M15 -> "15"
          ShortTimeframe.M60 -> "60"
        }
        val rawStep = if (tf == "1") 60L else durationSec
        val needRaw = when (timeframe) {
          ShortTimeframe.M5 -> target * 5
          ShortTimeframe.M10 -> target * 10
          else -> target
        }
        val pageBars = 600L
        val merged = LinkedHashMap<Long, OhlcvCandle>()
        var cursorTo = nowSec
        val maxPages = ((needRaw / pageBars).toInt() + 2).coerceIn(2, 6)
        repeat(maxPages) {
          if (merged.size >= needRaw + 10) return@repeat
          val cursorFrom = cursorTo - pageBars * rawStep
          val batch = runCatching { fetchIndodaxKlines(symbol, tf, cursorFrom, cursorTo) }.getOrElse { emptyList() }
          if (batch.isNotEmpty()) {
            for (c in batch) merged[c.timestampSec] = c
          }
          cursorTo = cursorFrom - rawStep
        }
        val sorted = merged.values.sortedBy { it.timestampSec }
        when (timeframe) {
          ShortTimeframe.M5 -> indicatorEngine.resample1mToMinutes(sorted, 5)
          ShortTimeframe.M10 -> indicatorEngine.resample1mToMinutes(sorted, 10)
          else -> sorted
        }
      }
    }

    val closed = com.example.data.quant.MarketStructureAnalyzer(indicatorEngine).closedSlice(
      candles = raw,
      includesLiveFormingCandle = true,
      timeframeDurationSec = durationSec,
      nowSec = nowSec,
    )
    if (closed.isNotEmpty()) {
      stage2CandleCache[cacheKey] = CachedCandlesEntry(fetchedAtMillis = nowMs, candles = closed)
    }
    closed
  }

  /**
   * Executes a Binance public market-data GET request with automatic multi-host fallback.
   * Prioritizes Binance's official geo-unrestricted data endpoint (data-api.binance.vision),
   * then rotates across api.binance.com / api1..4 / binance.us on HTTP 451/403/5xx or network failure.
   */
  private fun getBinanceBody(path: String): String {
    val hostsToTry = orderedBinanceHosts(activeBinanceHost)
    var lastError: IOException? = null
    for (host in hostsToTry) {
      val url = "$host$path"
      try {
        val req = Request.Builder()
          .url(url)
          .header("User-Agent", "QuantumPro-Android/1.0")
          .header("Accept", "application/json")
          .build()
        executeGetWithBackoff(req, maxAttempts = 2).use { resp ->
          val bodyText = resp.body?.string().orEmpty()
          if (resp.isSuccessful && bodyText.isNotBlank()) {
            activeBinanceHost = host
            return bodyText
          }
          // Invalid symbol error (-1121) on global hosts means the pair genuinely isn't listed on Binance
          if (resp.code == 400 && bodyText.contains("-1121") && host != "https://api.binance.us") {
            throw InvalidBinanceSymbolException("Simbol tidak ditemukan di Binance Spot")
          }
          if (resp.code == 429 || resp.code == 418) {
            Thread.sleep(650L)
          }
          lastError = IOException("HTTP ${resp.code} ($host)")
        }
      } catch (e: InvalidBinanceSymbolException) {
        throw e
      } catch (e: Exception) {
        lastError = if (e is IOException) e else IOException(e.message ?: "Network error ($host)", e)
      }
    }
    throw lastError ?: IOException("Semua server market data Binance tidak dapat dijangkau")
  }

  private fun getBody(url: String): String {
    val req = Request.Builder()
      .url(url)
      .header("User-Agent", "QuantumPro-Android/1.0")
      .header("Accept", "application/json")
      .build()
    executeGetWithBackoff(req, maxAttempts = 3).use { resp ->
      if (!resp.isSuccessful) {
        throw IOException("HTTP ${resp.code} dari $url")
      }
      return resp.body?.string() ?: throw IOException("Respons kosong dari $url")
    }
  }

  private fun executeGetWithBackoff(req: Request, maxAttempts: Int = 3): Response {
    var attempt = 0
    var backoffMs = 400L
    var lastException: IOException? = null
    while (attempt < maxAttempts) {
      try {
        val resp = client.newCall(req).execute()
        val retryableCode = resp.code == 429 || resp.code == 418 || resp.code in listOf(502, 503, 504)
        if (!retryableCode || attempt >= maxAttempts - 1) {
          return resp
        }
        val retryAfterSec = resp.header("Retry-After")?.trim()?.toLongOrNull()
        resp.close()
        val sleepMs = if (retryAfterSec != null && retryAfterSec > 0L) {
          (retryAfterSec * 1000L).coerceIn(250L, 4000L)
        } else {
          backoffMs
        }
        Thread.sleep(sleepMs)
        backoffMs = (backoffMs * 2L).coerceAtMost(3500L)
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
    throw lastException ?: IOException("Gagal melakukan request ke ${req.url}")
  }

  private fun JSONObject.optDoubleOrNull(key: String): Double? {
    if (!has(key) || isNull(key)) return null
    val raw = opt(key) ?: return null
    return when (raw) {
      is Number -> raw.toDouble()
      is String -> raw.toDoubleOrNull()
      else -> raw.toString().toDoubleOrNull()
    }
  }

  private fun JSONObject.optDoubleOrString(key: String): Double =
    optDoubleOrNull(key) ?: throw IOException("Field '$key' tidak valid pada respons bursa")

  private class InvalidBinanceSymbolException(message: String) : IOException(message)

  companion object {
    val BINANCE_HOSTS: List<String> = listOf(
      "https://data-api.binance.vision",
      "https://api.binance.com",
      "https://api1.binance.com",
      "https://api2.binance.com",
      "https://api3.binance.com",
      "https://api4.binance.com",
      "https://api.binance.us",
    )

    fun parseIndodaxKlinesJson(rawInput: String): List<OhlcvCandle> {
      val raw = rawInput.trim()
      val byTs = LinkedHashMap<Long, OhlcvCandle>()
      if (raw.startsWith("[")) {
        runCatching {
          val reader = JsonReader.of(Buffer().writeUtf8(raw))
          reader.beginArray()
          while (reader.hasNext()) {
            if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) {
              reader.skipValue()
              continue
            }
            val row = LinkedHashMap<String, String>()
            reader.beginObject()
            while (reader.hasNext()) {
              val key = reader.nextName().lowercase()
              when (reader.peek()) {
                JsonReader.Token.STRING, JsonReader.Token.NUMBER -> row[key] = reader.nextString()
                JsonReader.Token.BOOLEAN -> row[key] = reader.nextBoolean().toString()
                else -> reader.skipValue()
              }
            }
            reader.endObject()

            val ts = row["time"]?.toDoubleOrNull()?.toLong() ?: 0L
            val open = row["open"]?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: continue
            val high = row["high"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: open
            val low = row["low"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: open
            val close = row["close"]?.toDoubleOrNull()?.takeIf { it.isFinite() && it > 0.0 } ?: continue
            val vol = row["volume"]?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0
            if (ts > 0L) {
              val normalizedTs = if (ts > 10_000_000_000L) ts / 1000L else ts
              byTs[normalizedTs] = OhlcvCandle(
                timestampSec = normalizedTs,
                open = open,
                high = maxOf(high, open, close),
                low = minOf(low, open, close),
                close = close,
                volume = vol.coerceAtLeast(0.0),
              )
            }
          }
          reader.endArray()
        }
      } else if (raw.startsWith("{")) {
        runCatching {
          val reader = JsonReader.of(Buffer().writeUtf8(raw))
          var t = emptyList<Long>()
          var o = emptyList<Double>()
          var h = emptyList<Double>()
          var l = emptyList<Double>()
          var c = emptyList<Double>()
          var v = emptyList<Double>()

          fun readLongList(): List<Long> {
            val list = mutableListOf<Long>()
            reader.beginArray()
            while (reader.hasNext()) {
              when (reader.peek()) {
                JsonReader.Token.NUMBER, JsonReader.Token.STRING ->
                  list.add(reader.nextString().toDoubleOrNull()?.toLong() ?: 0L)
                else -> {
                  reader.skipValue()
                  list.add(0L)
                }
              }
            }
            reader.endArray()
            return list
          }

          fun readDoubleList(): List<Double> {
            val list = mutableListOf<Double>()
            reader.beginArray()
            while (reader.hasNext()) {
              when (reader.peek()) {
                JsonReader.Token.NUMBER, JsonReader.Token.STRING ->
                  list.add(reader.nextString().toDoubleOrNull() ?: Double.NaN)
                else -> {
                  reader.skipValue()
                  list.add(Double.NaN)
                }
              }
            }
            reader.endArray()
            return list
          }

          reader.beginObject()
          while (reader.hasNext()) {
            val key = reader.nextName()
            if (reader.peek() == JsonReader.Token.BEGIN_ARRAY) {
              when (key) {
                "t" -> t = readLongList()
                "o" -> o = readDoubleList()
                "h" -> h = readDoubleList()
                "l" -> l = readDoubleList()
                "c" -> c = readDoubleList()
                "v" -> v = readDoubleList()
                else -> reader.skipValue()
              }
            } else {
              reader.skipValue()
            }
          }
          reader.endObject()

          val count = minOf(t.size, o.size, h.size, l.size, c.size)
          for (i in 0 until count) {
            val ts = t[i]
            val open = o[i]
            val high = h[i]
            val low = l[i]
            val close = c[i]
            val vol = v.getOrNull(i)?.takeIf { it.isFinite() } ?: 0.0
            if (ts > 0L && close.isFinite() && close > 0.0 && open.isFinite() && high.isFinite() && low.isFinite()) {
              val normalizedTs = if (ts > 10_000_000_000L) ts / 1000L else ts
              byTs[normalizedTs] = OhlcvCandle(
                timestampSec = normalizedTs,
                open = open,
                high = maxOf(high, open, close),
                low = minOf(low, open, close),
                close = close,
                volume = vol.coerceAtLeast(0.0),
              )
            }
          }
        }
      }
      return byTs.values.sortedBy { it.timestampSec }
    }

    fun computeIndodaxChange24hPct(
      lastPrice: Double,
      high24h: Double,
      low24h: Double,
      price24hAgo: Double?,
    ): Double {
      if (price24hAgo != null && price24hAgo.isFinite() && price24hAgo > 0.0) {
        return ((lastPrice - price24hAgo) / price24hAgo) * 100.0
      }
      val mid = (high24h + low24h) / 2.0
      return if (mid > 0.0) ((lastPrice - mid) / mid) * 100.0 else 0.0
    }

    fun orderedBinanceHosts(preferredHost: String): List<String> {
      return if (preferredHost in BINANCE_HOSTS) {
        listOf(preferredHost) + BINANCE_HOSTS.filterNot { it == preferredHost }
      } else {
        BINANCE_HOSTS
      }
    }

    fun parseIndodaxPublicFeeFromPairsJson(
      rawJson: String,
      pair: String,
      nowMillis: Long = System.currentTimeMillis(),
    ): SyncedExchangeFeeSchedule? {
      return runCatching {
        val reader = JsonReader.of(Buffer().writeUtf8(rawJson))
        val parts = pair.split("/")
        val wantedBase = parts.getOrNull(0)?.trim()?.lowercase().orEmpty()
        val wantedQuote = parts.getOrNull(1)?.trim()?.lowercase().orEmpty().ifBlank { "idr" }
        val compactTarget = "$wantedBase$wantedQuote"

        var matchedMap: Map<String, String>? = null
        var fallbackMap: Map<String, String>? = null

        reader.beginArray()
        while (reader.hasNext()) {
          if (reader.peek() != JsonReader.Token.BEGIN_OBJECT) {
            reader.skipValue()
            continue
          }
          val row = LinkedHashMap<String, String>()
          reader.beginObject()
          while (reader.hasNext()) {
            val key = reader.nextName()
            when (reader.peek()) {
              JsonReader.Token.STRING, JsonReader.Token.NUMBER -> row[key] = reader.nextString()
              JsonReader.Token.BOOLEAN -> row[key] = reader.nextBoolean().toString()
              else -> reader.skipValue()
            }
          }
          reader.endObject()

          val traded = row["traded_currency"]?.lowercase().orEmpty()
          val base = row["base_currency"]?.lowercase().orEmpty()
          val id = row["id"]?.lowercase().orEmpty()
          val symbol = row["symbol"]?.lowercase().orEmpty()
          if (matchedMap == null &&
            ((traded == wantedBase && base == wantedQuote) || id == compactTarget || symbol == compactTarget)
          ) {
            matchedMap = row
          } else if (fallbackMap == null && traded == "btc" && base == "idr") {
            fallbackMap = row
          }
        }
        reader.endArray()

        val target = matchedMap ?: fallbackMap ?: return null
        val proBase = Exchange.defaultIndodaxProSchedule(
          pair = pair,
          sourceLabel = "Indodax PRO Live ($pair)",
          isLiveApiSynced = true,
          lastUpdatedMillis = nowMillis,
        )

        val apiMakerFee = extractFeePercent(target, "trade_fee_percent_maker_buy")
          ?: extractFeePercent(target, "trade_fee_percent_maker")
        val apiTakerFee = extractFeePercent(target, "trade_fee_percent_taker_buy")
          ?: extractFeePercent(target, "trade_fee_percent_taker")
        val apiGenericFee = extractFeePercent(target, "trade_fee_percent")

        // Indodax public /api/pairs still advertises legacy 0.30% generic tier and omits Bourse/PMK tax;
        // preserve PRO Mode Service + Bourse + Tax schedule unless the pair has an explicit 0% promo service fee.
        val takerBuy = if (apiTakerFee == 0.0 || apiGenericFee == 0.0) proBase.buyBourseFeePct else proBase.takerBuyFeePct
        val takerSell = if (apiTakerFee == 0.0 || apiGenericFee == 0.0) proBase.sellBourseFeePct else proBase.takerSellFeePct
        val makerBuy = if (apiMakerFee == 0.0) proBase.buyBourseFeePct else proBase.makerBuyFeePct
        val makerSell = if (apiMakerFee == 0.0) proBase.sellBourseFeePct else proBase.makerSellFeePct

        proBase.copy(
          takerBuyFeePct = takerBuy,
          takerSellFeePct = takerSell,
          makerBuyFeePct = makerBuy,
          makerSellFeePct = makerSell,
        )
      }.getOrNull()
    }

    private fun extractFeePercent(row: Map<String, String>, key: String): Double? {
      val parsed = row[key]?.trim()?.toDoubleOrNull() ?: return null
      return parsed.takeIf { it.isFinite() && it in 0.0..5.0 }
    }

    private fun readOrderbookLevels(reader: JsonReader): List<Pair<Double, Double>> {
      if (reader.peek() != JsonReader.Token.BEGIN_ARRAY) {
        reader.skipValue()
        return emptyList()
      }
      val list = ArrayList<Pair<Double, Double>>(20)
      reader.beginArray()
      while (reader.hasNext()) {
        if (list.size >= 20 || reader.peek() != JsonReader.Token.BEGIN_ARRAY) {
          reader.skipValue()
          continue
        }
        reader.beginArray()
        var price = Double.NaN
        var qty = Double.NaN
        if (reader.hasNext()) {
          price = when (reader.peek()) {
            JsonReader.Token.STRING -> reader.nextString().toDoubleOrNull() ?: Double.NaN
            JsonReader.Token.NUMBER -> reader.nextDouble()
            else -> {
              reader.skipValue()
              Double.NaN
            }
          }
        }
        if (reader.hasNext()) {
          qty = when (reader.peek()) {
            JsonReader.Token.STRING -> reader.nextString().toDoubleOrNull() ?: Double.NaN
            JsonReader.Token.NUMBER -> reader.nextDouble()
            else -> {
              reader.skipValue()
              Double.NaN
            }
          }
        }
        while (reader.hasNext()) reader.skipValue()
        reader.endArray()
        if (price.isFinite() && qty.isFinite() && price > 0.0 && qty > 0.0) {
          list.add(price to qty)
        }
      }
      reader.endArray()
      return list
    }

    private fun parseOrderbookJsonByKeys(
      rawJson: String,
      bidKey: String,
      askKey: String,
      nestedObjectKey: String? = null,
    ): Pair<List<Pair<Double, Double>>, List<Pair<Double, Double>>>? = runCatching {
      val reader = JsonReader.of(Buffer().writeUtf8(rawJson.trim()))
      var bids: List<Pair<Double, Double>> = emptyList()
      var asks: List<Pair<Double, Double>> = emptyList()
      reader.beginObject()
      while (reader.hasNext()) {
        val name = reader.nextName()
        if (nestedObjectKey != null && name == nestedObjectKey && reader.peek() == JsonReader.Token.BEGIN_OBJECT) {
          reader.beginObject()
          while (reader.hasNext()) {
            when (reader.nextName()) {
              bidKey -> bids = readOrderbookLevels(reader)
              askKey -> asks = readOrderbookLevels(reader)
              else -> reader.skipValue()
            }
          }
          reader.endObject()
        } else if (nestedObjectKey == null && name == bidKey) {
          bids = readOrderbookLevels(reader)
        } else if (nestedObjectKey == null && name == askKey) {
          asks = readOrderbookLevels(reader)
        } else {
          reader.skipValue()
        }
      }
      reader.endObject()
      bids to asks
    }.getOrNull()

    fun parseBinanceOrderbookDepthJson(
      rawJson: String,
      symbol: String,
      indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
    ): OrderbookDepthAnalysis? {
      val (bids, asks) = parseOrderbookJsonByKeys(rawJson, bidKey = "bids", askKey = "asks") ?: return null
      return indicatorEngine.analyzeOrderbookDepth(bids, asks, Exchange.BINANCE, symbol)
    }

    fun parseHtxOrderbookDepthJson(
      rawJson: String,
      symbol: String,
      indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
    ): OrderbookDepthAnalysis? {
      val (bids, asks) = parseOrderbookJsonByKeys(
        rawJson,
        bidKey = "bids",
        askKey = "asks",
        nestedObjectKey = "tick",
      ) ?: return null
      return indicatorEngine.analyzeOrderbookDepth(bids, asks, Exchange.HTX, symbol)
    }

    fun parseIndodaxOrderbookDepthJson(
      rawJson: String,
      symbol: String,
      indicatorEngine: QuantIndicatorEngine = QuantIndicatorEngine(),
    ): OrderbookDepthAnalysis? {
      val (bids, asks) = parseOrderbookJsonByKeys(rawJson, bidKey = "buy", askKey = "sell") ?: return null
      return indicatorEngine.analyzeOrderbookDepth(bids, asks, Exchange.INDODAX, symbol)
    }
  }
}

