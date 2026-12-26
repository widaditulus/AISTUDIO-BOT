package com.example.data.network

import com.example.data.local.ExecutionEngineConfig
import com.squareup.moshi.Json
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response as OkHttpResponse
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query
import java.util.concurrent.TimeUnit

data class VpsHealthDto(
  val status: String? = null,
  val service: String? = null,
  val ok: Boolean? = null,
  val version: String? = null,
  @Json(name = "uptime_seconds") val uptimeSeconds: Double? = null,
  @Json(name = "bot_running") val botRunning: Boolean? = null,
  val exchange: String? = null,
  val message: String? = null,
)

data class VpsWalletsDto(
  @Json(name = "usdt_available") val usdtAvailable: Double? = null,
  @Json(name = "idr_available") val idrAvailable: Double? = null,
  @Json(name = "usdt_initial_capital") val usdtInitialCapital: Double? = null,
  @Json(name = "idr_initial_capital") val idrInitialCapital: Double? = null,
)

data class VpsPortfolioStatsDto(
  @Json(name = "realized_net_pnl_usdt") val realizedNetPnlUsdt: Double? = null,
  @Json(name = "realized_net_pnl_idr") val realizedNetPnlIdr: Double? = null,
  @Json(name = "total_fees_taxes_usdt") val totalFeesTaxesUsdt: Double? = null,
  @Json(name = "total_fees_taxes_idr") val totalFeesTaxesIdr: Double? = null,
  @Json(name = "total_trades_closed") val totalTradesClosed: Int? = null,
  @Json(name = "total_wins") val totalWins: Int? = null,
)

data class VpsBotConfigDto(
  @Json(name = "target_exchange") val targetExchange: String? = null,
  @Json(name = "active_pairs") val activePairs: List<String>? = null,
  val strategy: String? = null,
  @Json(name = "entry_timeframe") val entryTimeframe: String? = null,
  @Json(name = "macro_guardrail_enabled") val macroGuardrailEnabled: Boolean? = null,
  @Json(name = "order_capital") val orderCapital: Double? = null,
  @Json(name = "capital_allocation_pct") val capitalAllocationPct: Int? = null,
  @Json(name = "max_open_positions") val maxOpenPositions: Int? = null,
  @Json(name = "stop_loss_percent") val stopLossPercent: Double? = null,
  @Json(name = "take_profit_percent") val takeProfitPercent: Double? = null,
  @Json(name = "trailing_stop_enabled") val trailingStopEnabled: Boolean? = null,
  @Json(name = "hold_until_profit_enabled") val holdUntilProfitEnabled: Boolean? = null,
  @Json(name = "no_loss_sell_enabled") val noLossSellEnabled: Boolean? = null,
  @Json(name = "max_daily_loss_percent") val maxDailyLossPercent: Double? = null,
  @Json(name = "max_consecutive_losses") val maxConsecutiveLosses: Int? = null,
  @Json(name = "loss_cooldown_minutes") val lossCooldownMinutes: Int? = null,
  @Json(name = "trailing_pullback_percent") val trailingPullbackPercent: Double? = null,
  @Json(name = "dca_trigger_drop_pct") val dcaTriggerDropPct: Double? = null,
  @Json(name = "auto_altcoin_mode") val autoAltcoinMode: Boolean? = null,
  @Json(name = "is_top7_radar_synced") val isTop7RadarSynced: Boolean? = null,
  @Json(name = "indodax_fee_mode") val indodaxFeeMode: String? = null,
)

data class VpsOpenPositionDto(
  val id: String? = null,
  val exchange: String? = null,
  val pair: String? = null,
  val strategy: String? = null,
  val side: String? = "LONG",
  @Json(name = "entry_price") val entryPrice: Double? = null,
  @Json(name = "avg_entry_price") val avgEntryPrice: Double? = null,
  @Json(name = "current_price") val currentPrice: Double? = null,
  @Json(name = "highest_price_seen") val highestPriceSeen: Double? = null,
  @Json(name = "break_even_price") val breakEvenPrice: Double? = null,
  @Json(name = "min_profitable_exit_price") val minProfitableExitPrice: Double? = null,
  @Json(name = "capital_allocated") val capitalAllocated: Double? = null,
  @Json(name = "acquired_coin_qty") val acquiredCoinQty: Double? = null,
  @Json(name = "entry_fee_and_tax_paid") val entryFeeAndTaxPaid: Double? = null,
  @Json(name = "round_trip_fee_tax_pct") val roundTripFeeTaxPct: Double? = null,
  @Json(name = "unrealized_net_pnl_percent") val unrealizedNetPnlPercent: Double? = null,
  @Json(name = "unrealized_net_pnl_value") val unrealizedNetPnlValue: Double? = null,
  @Json(name = "opened_at_label") val openedAtLabel: String? = null,
  @Json(name = "opened_at_millis") val openedAtMillis: Long? = null,
  @Json(name = "is_live_order") val isLiveOrder: Boolean? = null,
  @Json(name = "breakeven_locked") val breakevenLocked: Boolean? = null,
  @Json(name = "profit_floor_locked") val profitFloorLocked: Boolean? = null,
  @Json(name = "dynamic_stop_loss_price") val dynamicStopLossPrice: Double? = null,
  @Json(name = "peak_price_since_bep") val peakPriceSinceBep: Double? = null,
  @Json(name = "active_tranches") val activeTranches: Int? = null,
  @Json(name = "max_tranches") val maxTranches: Int? = null,
  @Json(name = "tranche_capital_pct_used") val trancheCapitalPctUsed: Int? = null,
  @Json(name = "last_safety_order_at_millis") val lastSafetyOrderAtMillis: Long? = null,
  @Json(name = "recovery_mode") val recoveryMode: Boolean? = null,
  @Json(name = "sell_blocked_count") val sellBlockedCount: Int? = null,
  @Json(name = "last_sell_gate_status") val lastSellGateStatus: String? = null,
  @Json(name = "best_bid_price") val bestBidPrice: Double? = null,
  @Json(name = "best_ask_price") val bestAskPrice: Double? = null,
  @Json(name = "custom_stop_loss_price") val customStopLossPrice: Double? = null,
)

data class VpsStructural4hDto(
  val exchange: String? = null,
  val pair: String? = null,
  val classification: String? = null,
  @Json(name = "r_4h") val r4h: Double? = null,
  @Json(name = "s_4h") val s4h: Double? = null,
  @Json(name = "atr_4h") val atr4h: Double? = null,
  @Json(name = "atr_4h_pct") val atr4hPct: Double? = null,
  @Json(name = "ema21_4h") val ema21_4h: Double? = null,
  @Json(name = "ema50_4h") val ema50_4h: Double? = null,
  @Json(name = "rsi14_4h") val rsi14_4h: Double? = null,
  @Json(name = "volume_ratio_4h") val volumeRatio4h: Double? = null,
  @Json(name = "is_oversold_lower_range") val isOversoldLowerRange: Boolean? = null,
  @Json(name = "entry_permitted") val entryPermitted: Boolean? = null,
  @Json(name = "entry_block_reason") val entryBlockReason: String? = null,
  @Json(name = "cross_exchange_confirmed") val crossExchangeConfirmed: Boolean? = null,
  @Json(name = "cross_exchange_variance_pct") val crossExchangeVariancePct: Double? = null,
  @Json(name = "tier1_triggered") val tier1Triggered: Boolean? = null,
  @Json(name = "tier1_pierced_level_type") val tier1PiercedLevelType: String? = null,
  @Json(name = "tier1_message") val tier1Message: String? = null,
  @Json(name = "tier2_confirmed_event") val tier2ConfirmedEvent: Boolean? = null,
  @Json(name = "countdown_to_wib_close_min") val countdownToWibCloseMin: Int? = null,
  @Json(name = "next_close_wib_label") val nextCloseWibLabel: String? = null,
)

data class VpsClosedTradeDto(
  val id: String? = null,
  val exchange: String? = null,
  val pair: String? = null,
  val strategy: String? = null,
  @Json(name = "entry_price") val entryPrice: Double? = null,
  @Json(name = "exit_price") val exitPrice: Double? = null,
  @Json(name = "coin_qty") val coinQty: Double? = null,
  @Json(name = "capital_allocated") val capitalAllocated: Double? = null,
  @Json(name = "gross_proceeds") val grossProceeds: Double? = null,
  @Json(name = "entry_fee_tax") val entryFeeTax: Double? = null,
  @Json(name = "exit_fee_tax") val exitFeeTax: Double? = null,
  @Json(name = "total_fee_tax") val totalFeeTax: Double? = null,
  @Json(name = "gross_pnl_value") val grossPnlValue: Double? = null,
  @Json(name = "net_pnl_value") val netPnlValue: Double? = null,
  @Json(name = "net_pnl_pct") val netPnlPct: Double? = null,
  @Json(name = "exit_reason") val exitReason: String? = null,
  @Json(name = "opened_at_label") val openedAtLabel: String? = null,
  @Json(name = "opened_at_millis") val openedAtMillis: Long? = null,
  @Json(name = "closed_at_label") val closedAtLabel: String? = null,
  @Json(name = "closed_at_millis") val closedAtMillis: Long? = null,
  @Json(name = "is_live_order") val isLiveOrder: Boolean? = null,
  @Json(name = "quote_currency") val quoteCurrency: String? = null,
  @Json(name = "order_id") val orderId: String? = null,
)

data class VpsExecutionLogDto(
  val id: String? = null,
  val timestamp: String? = null,
  val exchange: String? = null,
  val pair: String? = null,
  val action: String? = null,
  @Json(name = "detail_id") val detailId: String? = null,
  @Json(name = "fee_amount") val feeAmount: Double? = null,
  @Json(name = "tax_amount") val taxAmount: Double? = null,
  val price: Double? = null,
  val status: String? = null,
  @Json(name = "is_live_order") val isLiveOrder: Boolean? = null,
)

data class VpsPendingFvgOrderDto(
  val id: String? = null,
  @Json(name = "exchange_id") val exchangeId: String? = null,
  val pair: String? = null,
  @Json(name = "strategy_id") val strategyId: String? = null,
  @Json(name = "limit_entry_price") val limitEntryPrice: Double? = null,
  @Json(name = "fvg_low_edge") val fvgLowEdge: Double? = null,
  @Json(name = "fvg_high_edge") val fvgHighEdge: Double? = null,
  @Json(name = "created_closed_candle_ts") val createdClosedCandleTs: Long? = null,
  @Json(name = "max_ttl_candles") val maxTtlCandles: Int? = null,
  @Json(name = "remaining_candles") val remainingCandles: Int? = null,
  @Json(name = "potential_score") val potentialScore: Int? = null,
  @Json(name = "mss_headline") val mssHeadline: String? = null,
)

data class VpsCandleDto(
  @Json(name = "timestamp_sec") val timestampSec: Long? = null,
  val open: Double? = null,
  val high: Double? = null,
  val low: Double? = null,
  val close: Double? = null,
  val volume: Double? = null,
)

data class VpsExchangeStatusDto(
  val exchange: String? = null,
  val configured: Boolean? = null,
  @Json(name = "circuit_open") val circuitOpen: Boolean? = null,
  @Json(name = "consecutive_failures") val consecutiveFailures: Int? = null,
  @Json(name = "last_error") val lastError: String? = null,
)

data class VpsStateDto(
  val status: String? = null,
  @Json(name = "timestamp_ms") val timestampMs: Long? = null,
  val exchange: String? = null,
  val pair: String? = null,
  val price: Double? = null,
  @Json(name = "high_24h") val high24h: Double? = null,
  @Json(name = "low_24h") val low24h: Double? = null,
  @Json(name = "change_24h") val change24h: Double? = null,
  @Json(name = "confluence_score") val confluenceScore: Int? = null,
  val rsi: Double? = null,
  val rsi14: Double? = null,
  @Json(name = "market_regime") val marketRegime: String? = null,
  val verdict: String? = null,
  val summary: String? = null,
  @Json(name = "bot_running") val botRunning: Boolean? = null,
  @Json(name = "is_running") val isRunning: Boolean? = null,
  @Json(name = "execution_mode") val executionMode: String? = null,
  @Json(name = "vps_runtime_mode") val vpsRuntimeMode: String? = null,
  @Json(name = "vps_runtime_mode_reason") val vpsRuntimeModeReason: String? = null,
  @Json(name = "exchange_connection_status") val exchangeConnectionStatus: Map<String, VpsExchangeStatusDto>? = null,
  @Json(name = "pending_orders_count") val pendingOrdersCount: Int? = null,
  @Json(name = "last_market_context_message") val lastMarketContextMessage: String? = null,
  val wallets: VpsWalletsDto? = null,
  val stats: VpsPortfolioStatsDto? = null,
  @Json(name = "live_stats") val liveStats: VpsPortfolioStatsDto? = null,
  val config: VpsBotConfigDto? = null,
  @Json(name = "open_positions") val openPositions: List<VpsOpenPositionDto>? = null,
  @Json(name = "closed_trades") val closedTrades: List<VpsClosedTradeDto>? = null,
  @Json(name = "execution_logs") val executionLogs: List<VpsExecutionLogDto>? = null,
  @Json(name = "pending_fvg_orders") val pendingFvgOrders: List<VpsPendingFvgOrderDto>? = null,
  @Json(name = "live_prices") val livePrices: Map<String, Double>? = null,
  val candles: List<VpsCandleDto>? = null,
  @Json(name = "structural_4h") val structural4h: VpsStructural4hDto? = null,
  @Json(name = "no_loss_sell_invariant_active") val noLossSellInvariantActive: Boolean? = null,
  @Json(name = "decision_reasons_by_pair") val decisionReasonsByPair: Map<String, Map<String, Any>>? = null,
  val message: String? = null,
)

data class VpsBotStartRequest(
  @Json(name = "execution_mode") val executionMode: String,
  val config: VpsBotConfigDto,
  val wallets: VpsWalletsDto? = null,
)

data class VpsBotStopRequest(
  val reason: String = "Bot dihentikan oleh pengguna dari aplikasi Android",
)

data class VpsResetSimulationRequest(
  @Json(name = "restore_usdt") val restoreUsdt: Double? = null,
  @Json(name = "restore_idr") val restoreIdr: Double? = null,
)

data class VpsPaperBalanceRequest(
  val usdt: Double,
  val idr: Double,
)

data class VpsCommandResponseDto(
  val ok: Boolean? = null,
  val status: String? = null,
  @Json(name = "bot_running") val botRunning: Boolean? = null,
  @Json(name = "is_running") val isRunning: Boolean? = null,
  val message: String? = null,
  val wallets: VpsWalletsDto? = null,
  val state: VpsStateDto? = null,
)

interface VpsBotApiService {
  @GET("health")
  suspend fun checkHealth(): Response<VpsHealthDto>

  @GET("api/state")
  suspend fun fetchState(
    @Query("exchange") exchange: String? = null,
    @Query("pair") pair: String? = null,
    @Query("macro_tf") macroTf: String? = null,
    @Query("chart_tf") chartTf: String? = null,
  ): Response<VpsStateDto>

  @POST("api/bot/start")
  suspend fun startBot(@Body request: VpsBotStartRequest): Response<VpsCommandResponseDto>

  @POST("api/bot/stop")
  suspend fun stopBot(@Body request: VpsBotStopRequest = VpsBotStopRequest()): Response<VpsCommandResponseDto>

  @POST("api/bot/emergency-stop")
  suspend fun emergencyStopBot(@Body request: VpsBotStopRequest = VpsBotStopRequest()): Response<VpsCommandResponseDto>

  @POST("api/simulation/reset")
  suspend fun resetSimulation(
    @Body request: VpsResetSimulationRequest = VpsResetSimulationRequest(),
  ): Response<VpsCommandResponseDto>

  @POST("api/bot/config")
  suspend fun updateConfig(@Body request: VpsBotConfigDto): Response<VpsCommandResponseDto>

  @POST("api/paper/balance")
  suspend fun updatePaperBalance(
    @Body request: VpsPaperBalanceRequest,
  ): Response<VpsCommandResponseDto>
}

class RetrofitClient(
  private val baseClient: OkHttpClient = defaultOkHttpClient(),
) {
  private val moshi: Moshi = Moshi.Builder()
    .addLast(KotlinJsonAdapterFactory())
    .build()

  @Volatile
  private var cachedKey: Pair<String, String>? = null

  @Volatile
  private var cachedService: VpsBotApiService? = null

  @Synchronized
  fun getService(baseUrl: String, apiToken: String): VpsBotApiService {
    val cleanBaseUrl = ensureTrailingSlash(baseUrl)
    val cleanToken = apiToken.trim()
    val key = cleanBaseUrl to cleanToken
    val existing = cachedService
    if (cachedKey == key && existing != null) {
      return existing
    }

    val clientWithAuth = baseClient.newBuilder()
      .addInterceptor(ApiTokenInterceptor(cleanToken))
      .build()

    val retrofit = Retrofit.Builder()
      .baseUrl(cleanBaseUrl)
      .client(clientWithAuth)
      .addConverterFactory(MoshiConverterFactory.create(moshi).asLenient())
      .build()

    val service = retrofit.create(VpsBotApiService::class.java)
    cachedKey = key
    cachedService = service
    return service
  }

  private class ApiTokenInterceptor(
    private val apiToken: String,
  ) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): OkHttpResponse {
      val builder = chain.request().newBuilder()
        .header("Accept", "application/json")
      if (apiToken.isNotBlank()) {
        builder.header("X-API-Token", apiToken)
      }
      return chain.proceed(builder.build())
    }
  }

  companion object {
    const val VPS_CONNECT_TIMEOUT_SECONDS = 30L
    const val VPS_READ_TIMEOUT_SECONDS = 60L
    const val VPS_WRITE_TIMEOUT_SECONDS = 30L
    const val VPS_CALL_TIMEOUT_SECONDS = 65L

    private val LOOPBACK_HTTP_HOSTS = setOf(
      "127.0.0.1",
      "localhost",
      "::1",
      "0:0:0:0:0:0:0:1",
    )

    /** Literal loopback only - no DNS resolution is performed. */
    internal fun isLocalOnlyHost(host: String): Boolean {
      val clean = host.trim().lowercase().removePrefix("[").removeSuffix("]")
      return clean in LOOPBACK_HTTP_HOSTS
    }

    fun ensureTrailingSlash(rawUrl: String): String {
      val trimmed = rawUrl.trim()
      require(trimmed.isNotEmpty()) { "URL Server VPS tidak boleh kosong" }
      val withScheme = ExecutionEngineConfig.normalizeInputUrl(trimmed)
      val parsed = withScheme.toHttpUrlOrNull()
        ?: throw IllegalArgumentException("Format URL Server VPS tidak valid.")
      val isHttps = parsed.scheme.equals("https", ignoreCase = true)
      val isLocalHttp = parsed.scheme.equals("http", ignoreCase = true) &&
        ExecutionEngineConfig.isLocalVpsHost(parsed.host)
      require(isHttps || isLocalHttp) {
        "Gunakan HTTPS untuk server VPS publik (HTTP hanya diizinkan untuk 127.0.0.1/localhost/::1)."
      }
      val base = parsed.newBuilder()
        .query(null)
        .fragment(null)
        .build()
        .toString()
      return if (base.endsWith("/")) base else "$base/"
    }

    fun defaultOkHttpClient(): OkHttpClient {
      val logging = HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BASIC
      }
      return OkHttpClient.Builder()
        .connectTimeout(VPS_CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(VPS_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(VPS_WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(VPS_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .addInterceptor(logging)
        .build()
    }
  }
}
