package com.example.data

import com.example.data.local.ExecutionEngineConfig
import com.example.data.local.ExecutionEngineMode
import com.example.data.local.VpsConnectionStatus
import com.example.data.local.VpsConnectionTestResult
import com.example.data.network.RetrofitClient
import com.example.data.network.VpsBotConfigDto
import com.example.data.network.VpsBotStartRequest
import com.example.data.network.VpsBotStopRequest
import com.example.data.network.VpsExchangeStatusDto
import com.example.data.network.VpsPaperBalanceRequest
import com.example.data.network.VpsResetSimulationRequest
import com.example.data.network.VpsStateDto
import com.example.data.network.VpsWalletsDto
import com.example.data.quant.PendingFvgLimitOrder
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.ExecutionLog
import com.example.model.LogStatus
import com.example.model.MacroTimeframe
import com.example.model.MarketRegime
import com.example.model.OhlcvCandle
import com.example.model.OpenPosition
import com.example.model.PortfolioStats
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.Structural4hClassification
import com.example.model.Structural4hSnapshot
import com.example.model.VirtualWallets
import retrofit2.Response
import com.example.util.CurrencyFormatter
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

data class TradingBotSyncSnapshot(
  val sourceMode: ExecutionEngineMode,
  val botState: BotState,
  val latencyMs: Long = 0L,
  val marketPrice: Double? = null,
  val high24h: Double? = null,
  val low24h: Double? = null,
  val change24h: Double? = null,
  val confluenceScore: Int? = null,
  val rsi14: Double? = null,
  val marketRegime: MarketRegime? = null,
  val summaryId: String? = null,
  val livePricesByKey: Map<String, Double> = emptyMap(),
  val candles: List<OhlcvCandle> = emptyList(),
  val structural4h: Structural4hSnapshot? = null,
  val syncedAtMillis: Long = System.currentTimeMillis(),
  val vpsRuntimeMode: String? = null,
  val vpsRuntimeModeReason: String? = null,
  val exchangeConnectionStatus: Map<String, VpsExchangeStatusDto> = emptyMap(),
  val pendingOrdersCount: Int = 0,
  val lastContextMessage: String? = null,
  val decisionReasonsByPair: Map<String, Map<String, Any>> = emptyMap(),
)

data class VpsRuntimeMetadata(
  val runtimeMode: String? = null,
  val runtimeModeReason: String? = null,
  val exchangeConnectionStatus: Map<String, VpsExchangeStatusDto> = emptyMap(),
  val pendingOrdersCount: Int = 0,
  val lastContextMessage: String? = null,
)

interface TradingBotRepository {
  val mode: ExecutionEngineMode

  suspend fun testVpsConnection(config: ExecutionEngineConfig): VpsConnectionTestResult

  suspend fun syncBotAndMarketState(
    currentBotState: BotState,
    selectedExchange: Exchange,
    selectedPair: String,
    macroTf: MacroTimeframe,
    chartTf: ChartTimeframe,
    settings: AppSettings,
    config: ExecutionEngineConfig,
  ): Result<TradingBotSyncSnapshot>

  suspend fun startBot(
    currentState: BotState,
    settings: AppSettings,
    config: ExecutionEngineConfig,
  ): Result<BotState>

  suspend fun stopBot(
    currentState: BotState,
    reason: String,
    config: ExecutionEngineConfig,
  ): Result<BotState>

  suspend fun resetSimulation(
    currentState: BotState,
    config: ExecutionEngineConfig,
  ): Result<BotState>

  suspend fun saveBotConfig(
    updatedBotState: BotState,
    config: ExecutionEngineConfig,
  ): Result<BotState>

  suspend fun updatePaperBalance(
    currentState: BotState,
    usdtBalance: Double,
    idrBalance: Double,
    config: ExecutionEngineConfig,
  ): Result<BotState>
}

class LocalBotRepository(
  private val quantPulseRepository: QuantPulseRepository,
  private val vpsTester: suspend (ExecutionEngineConfig) -> VpsConnectionTestResult,
) : TradingBotRepository {
  override val mode: ExecutionEngineMode = ExecutionEngineMode.LOCAL_DEVICE

  override suspend fun testVpsConnection(config: ExecutionEngineConfig): VpsConnectionTestResult =
    vpsTester(config)

  override suspend fun syncBotAndMarketState(
    currentBotState: BotState,
    selectedExchange: Exchange,
    selectedPair: String,
    macroTf: MacroTimeframe,
    chartTf: ChartTimeframe,
    settings: AppSettings,
    config: ExecutionEngineConfig,
  ): Result<TradingBotSyncSnapshot> {
    return Result.success(
      TradingBotSyncSnapshot(
        sourceMode = ExecutionEngineMode.LOCAL_DEVICE,
        botState = currentBotState,
      ),
    )
  }

  override suspend fun startBot(
    currentState: BotState,
    settings: AppSettings,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    val updated = currentState.copy(isRunning = true)
    quantPulseRepository.saveBotState(updated)
    return Result.success(updated)
  }

  override suspend fun stopBot(
    currentState: BotState,
    reason: String,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    val updated = currentState.copy(isRunning = false)
    quantPulseRepository.saveBotState(updated)
    return Result.success(updated)
  }

  override suspend fun resetSimulation(
    currentState: BotState,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    if (currentState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
      return Result.failure(IllegalStateException("Reset simulasi tidak diizinkan pada mode Live Spot."))
    }
    val restoreUsdt = currentState.wallets.usdtInitialCapital.takeIf { it.isFinite() && it > 0.0 }
      ?: currentState.wallets.usdtAvailable.takeIf { it.isFinite() && it >= 0.0 }
      ?: 0.0
    val restoreIdr = currentState.wallets.idrInitialCapital.takeIf { it.isFinite() && it > 0.0 }
      ?: currentState.wallets.idrAvailable.takeIf { it.isFinite() && it >= 0.0 }
      ?: 0.0
    val updatedBot = quantPulseRepository.paperBotEngine.updateVirtualWalletBalances(
      currentState = currentState,
      usdtBalance = restoreUsdt,
      idrBalance = restoreIdr,
      resetAllSimulation = true,
    )
    quantPulseRepository.saveBotState(updatedBot, markWalletConfigured = true)
    return Result.success(updatedBot)
  }

  override suspend fun saveBotConfig(
    updatedBotState: BotState,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    quantPulseRepository.saveBotState(updatedBotState)
    return Result.success(updatedBotState)
  }

  override suspend fun updatePaperBalance(
    currentState: BotState,
    usdtBalance: Double,
    idrBalance: Double,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    val updated = quantPulseRepository.paperBotEngine.updateVirtualWalletBalances(
      currentState = currentState,
      usdtBalance = usdtBalance,
      idrBalance = idrBalance,
      resetAllSimulation = false,
    )
    quantPulseRepository.saveBotState(updated, markWalletConfigured = true)
    return Result.success(updated)
  }
}

class VpsBotRepository(
  private val quantPulseRepository: QuantPulseRepository,
  private val retrofitClient: RetrofitClient = RetrofitClient(),
) : TradingBotRepository {
  override val mode: ExecutionEngineMode = ExecutionEngineMode.VPS_CLOUD

  @Volatile
  var lastRuntimeMetadata: VpsRuntimeMetadata = VpsRuntimeMetadata()
    private set

  private fun recordRuntimeMetadata(dto: VpsStateDto?) {
    if (dto == null) return
    lastRuntimeMetadata = VpsRuntimeMetadata(
      runtimeMode = dto.vpsRuntimeMode?.takeIf { it.isNotBlank() } ?: lastRuntimeMetadata.runtimeMode,
      runtimeModeReason = dto.vpsRuntimeModeReason?.takeIf { it.isNotBlank() } ?: lastRuntimeMetadata.runtimeModeReason,
      exchangeConnectionStatus = dto.exchangeConnectionStatus ?: lastRuntimeMetadata.exchangeConnectionStatus,
      pendingOrdersCount = dto.pendingOrdersCount ?: lastRuntimeMetadata.pendingOrdersCount,
      lastContextMessage = dto.lastMarketContextMessage?.takeIf { it.isNotBlank() } ?: lastRuntimeMetadata.lastContextMessage,
    )
  }

  override suspend fun testVpsConnection(config: ExecutionEngineConfig): VpsConnectionTestResult {
    val rawUrl = config.vpsBaseUrl.trim()
    if (rawUrl.isEmpty()) {
      return VpsConnectionTestResult(
        status = VpsConnectionStatus.FAILED,
        latencyMs = null,
        message = "URL kosong — masukkan URL server VPS/Render (contoh: https://nama-app.onrender.com).",
        checkedAtMillis = System.currentTimeMillis(),
      )
    }
    val normalizedUrl = config.normalizedBaseUrlOrNull()
      ?: return VpsConnectionTestResult(
        status = VpsConnectionStatus.FAILED,
        latencyMs = null,
        message = "Format URL Server VPS tidak valid atau bukan HTTPS (HTTP hanya diizinkan untuk localhost/127.0.0.1/::1).",
        checkedAtMillis = System.currentTimeMillis(),
      )
    val startNs = System.nanoTime()
    return try {
      val api = retrofitClient.getService(normalizedUrl, config.vpsApiToken)
      val healthResp = api.checkHealth()
      if (healthResp.isSuccessful) {
        val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        // /health on the backend is unauthenticated; verify X-API-Token against /api/state when provided.
        if (config.vpsApiToken.isNotBlank()) {
          val stateResp = api.fetchState()
          val totalLatencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
          if (stateResp.isSuccessful) {
            VpsConnectionTestResult(
              status = VpsConnectionStatus.CONNECTED,
              latencyMs = totalLatencyMs,
              message = "Endpoint /health & token /api/state terverifikasi OK (${totalLatencyMs} ms).",
              checkedAtMillis = System.currentTimeMillis(),
            )
          } else {
            val detail = extractServerDetail(stateResp.errorBody()?.string())
            VpsConnectionTestResult(
              status = VpsConnectionStatus.FAILED,
              latencyMs = totalLatencyMs,
              message = formatHttpFailureMessage(stateResp.code(), stateResp.message(), detail),
              checkedAtMillis = System.currentTimeMillis(),
            )
          }
        } else {
          val body = healthResp.body()
          val detail = body?.message?.takeIf { it.isNotBlank() }
            ?: "Endpoint /health merespons OK (${latencyMs} ms). Isi X-API-Token bila server memerlukan autentikasi /api/state."
          VpsConnectionTestResult(
            status = VpsConnectionStatus.CONNECTED,
            latencyMs = latencyMs,
            message = detail,
            checkedAtMillis = System.currentTimeMillis(),
          )
        }
      } else if (healthResp.code() == 404) {
        // Some VPS FastAPI deployments only expose /api/state
        val stateStartNs = System.nanoTime()
        val stateResp = api.fetchState()
        val latencyMs = ((System.nanoTime() - stateStartNs) / 1_000_000L).coerceAtLeast(1L)
        if (stateResp.isSuccessful) {
          VpsConnectionTestResult(
            status = VpsConnectionStatus.CONNECTED,
            latencyMs = latencyMs,
            message = "Sinkronisasi /api/state sukses (${latencyMs} ms).",
            checkedAtMillis = System.currentTimeMillis(),
          )
        } else {
          val detail = extractServerDetail(stateResp.errorBody()?.string())
          VpsConnectionTestResult(
            status = VpsConnectionStatus.FAILED,
            latencyMs = latencyMs,
            message = formatHttpFailureMessage(stateResp.code(), stateResp.message(), detail),
            checkedAtMillis = System.currentTimeMillis(),
          )
        }
      } else {
        val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        val detail = extractServerDetail(healthResp.errorBody()?.string())
        VpsConnectionTestResult(
          status = VpsConnectionStatus.FAILED,
          latencyMs = latencyMs,
          message = formatHttpFailureMessage(healthResp.code(), healthResp.message(), detail),
          checkedAtMillis = System.currentTimeMillis(),
        )
      }
    } catch (err: CancellationException) {
      throw err
    } catch (err: Exception) {
      VpsConnectionTestResult(
        status = VpsConnectionStatus.FAILED,
        latencyMs = null,
        message = formatExceptionMessage(err),
        checkedAtMillis = System.currentTimeMillis(),
      )
    }
  }

  override suspend fun syncBotAndMarketState(
    currentBotState: BotState,
    selectedExchange: Exchange,
    selectedPair: String,
    macroTf: MacroTimeframe,
    chartTf: ChartTimeframe,
    settings: AppSettings,
    config: ExecutionEngineConfig,
  ): Result<TradingBotSyncSnapshot> {
    val normalizedUrl = config.normalizedBaseUrlOrNull()
      ?: return Result.failure(IllegalStateException("URL Server VPS belum dikonfigurasi di Settings."))
    return try {
      val startNs = System.nanoTime()
      val api = retrofitClient.getService(normalizedUrl, config.vpsApiToken)
      val response = withVpsBackoff {
        api.fetchState(
          exchange = selectedExchange.id,
          pair = selectedPair,
          macroTf = macroTf.label,
          chartTf = chartTf.label,
        )
      }
      val latencyMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
      if (!response.isSuccessful) {
        val detail = extractServerDetail(response.errorBody()?.string())
        return Result.failure(IOException(formatHttpFailureMessage(response.code(), response.message(), detail)))
      }
      val dto = response.body()
        ?: return Result.failure(IOException("Server VPS mengembalikan payload /api/state kosong."))

      val mappedBot = mapDtoToBotState(dto, currentBotState)
      if (mappedBot != currentBotState) {
        quantPulseRepository.saveBotState(mappedBot)
      }

      val candles = dto.candles.orEmpty().mapNotNull { c ->
        val ts = c.timestampSec ?: return@mapNotNull null
        val close = c.close?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
        val open = c.open?.takeIf { it.isFinite() && it > 0.0 } ?: close
        val high = maxOf(c.high?.takeIf { it.isFinite() && it > 0.0 } ?: close, open, close)
        val low = minOf(c.low?.takeIf { it.isFinite() && it > 0.0 } ?: close, open, close)
        OhlcvCandle(
          timestampSec = ts,
          open = open,
          high = high,
          low = low,
          close = close,
          volume = c.volume?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        )
      }

      val regime = dto.marketRegime?.let { raw ->
        MarketRegime.entries.firstOrNull {
          it.name.equals(raw.trim(), ignoreCase = true) ||
            it.labelId.equals(raw.trim(), ignoreCase = true)
        }
      }

      val mappedStructural4h = dto.structural4h?.let { s4 ->
        Structural4hSnapshot(
          exchange = s4.exchange?.let { Exchange.fromId(it) } ?: selectedExchange,
          pair = s4.pair ?: selectedPair,
          classification = Structural4hClassification.fromCode(s4.classification),
          r4h = s4.r4h?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
          s4h = s4.s4h?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
          atr4h = s4.atr4h?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
          atr4hPct = s4.atr4hPct?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
          ema21_4h = s4.ema21_4h?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
          ema50_4h = s4.ema50_4h?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
          rsi14_4h = s4.rsi14_4h?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0) ?: 50.0,
          volumeRatio4h = s4.volumeRatio4h?.takeIf { it.isFinite() && it >= 0.0 } ?: 1.0,
          isOversoldLowerRange = s4.isOversoldLowerRange ?: false,
          entryPermitted = s4.entryPermitted ?: false,
          entryBlockReason = s4.entryBlockReason.orEmpty(),
          crossExchangeConfirmed = s4.crossExchangeConfirmed ?: true,
          crossExchangeVariancePct = s4.crossExchangeVariancePct?.takeIf { it.isFinite() },
          tier1Triggered = s4.tier1Triggered ?: false,
          tier1PiercedLevelType = s4.tier1PiercedLevelType ?: "NONE",
          tier1Message = s4.tier1Message.orEmpty(),
          tier2ConfirmedEvent = s4.tier2ConfirmedEvent ?: false,
          countdownToWibCloseMin = s4.countdownToWibCloseMin ?: 0,
          nextCloseWibLabel = s4.nextCloseWibLabel.orEmpty(),
        )
      }

      recordRuntimeMetadata(dto)
      val snapshot = TradingBotSyncSnapshot(
        sourceMode = ExecutionEngineMode.VPS_CLOUD,
        botState = mappedBot,
        latencyMs = latencyMs,
        marketPrice = dto.price?.takeIf { it.isFinite() && it > 0.0 },
        high24h = dto.high24h?.takeIf { it.isFinite() && it > 0.0 },
        low24h = dto.low24h?.takeIf { it.isFinite() && it > 0.0 },
        change24h = dto.change24h?.takeIf { it.isFinite() },
        confluenceScore = dto.confluenceScore?.coerceIn(-100, 100),
        rsi14 = (dto.rsi14 ?: dto.rsi)?.takeIf { it.isFinite() }?.coerceIn(0.0, 100.0),
        marketRegime = regime,
        summaryId = dto.summary?.takeIf { it.isNotBlank() },
        livePricesByKey = dto.livePrices.orEmpty().filterValues { it.isFinite() && it > 0.0 },
        candles = candles,
        structural4h = mappedStructural4h,
        syncedAtMillis = dto.timestampMs ?: System.currentTimeMillis(),
        vpsRuntimeMode = dto.vpsRuntimeMode,
        vpsRuntimeModeReason = dto.vpsRuntimeModeReason,
        exchangeConnectionStatus = dto.exchangeConnectionStatus.orEmpty(),
        pendingOrdersCount = (dto.pendingOrdersCount ?: 0).coerceAtLeast(0),
        lastContextMessage = dto.lastMarketContextMessage,
        decisionReasonsByPair = dto.decisionReasonsByPair.orEmpty(),
      )
      Result.success(snapshot)
    } catch (err: CancellationException) {
      throw err
    } catch (err: Exception) {
      Result.failure(IOException(formatExceptionMessage(err), err))
    }
  }

  override suspend fun startBot(
    currentState: BotState,
    settings: AppSettings,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    val normalizedUrl = config.normalizedBaseUrlOrNull()
      ?: return Result.failure(IllegalStateException("Isi URL Server VPS di Settings sebelum mengaktifkan Bot VPS."))
    return try {
      val api = retrofitClient.getService(normalizedUrl, config.vpsApiToken)
      // Omit wallets on normal start so VPS preserves authoritative stored balances.
      val payload = VpsBotStartRequest(
        executionMode = currentState.executionMode.id,
        config = currentState.config.toDto(),
        wallets = null,
      )
      val resp = withVpsBackoff { api.startBot(payload) }
      if (!resp.isSuccessful) {
        return Result.failure(IOException(formatHttpFailureMessage(resp.code(), resp.message())))
      }
      val body = resp.body()
      recordRuntimeMetadata(body?.state)
      val remoteState = body?.state?.let { mapDtoToBotState(it, currentState) }
      val nextState = (remoteState ?: currentState).copy(
        isRunning = body?.botRunning ?: body?.isRunning ?: true,
      )
      quantPulseRepository.saveBotState(nextState)
      Result.success(nextState)
    } catch (err: CancellationException) {
      throw err
    } catch (err: Exception) {
      Result.failure(IOException(formatExceptionMessage(err), err))
    }
  }

  override suspend fun stopBot(
    currentState: BotState,
    reason: String,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    val normalizedUrl = config.normalizedBaseUrlOrNull()
      ?: return Result.failure(IllegalStateException("URL Server VPS belum dikonfigurasi."))
    return try {
      val api = retrofitClient.getService(normalizedUrl, config.vpsApiToken)
      val resp = withVpsBackoff { api.stopBot(VpsBotStopRequest(reason = reason)) }
      if (!resp.isSuccessful) {
        return Result.failure(IOException(formatHttpFailureMessage(resp.code(), resp.message())))
      }
      val body = resp.body()
      recordRuntimeMetadata(body?.state)
      val remoteState = body?.state?.let { mapDtoToBotState(it, currentState) }
      val nextState = (remoteState ?: currentState).copy(
        isRunning = body?.botRunning ?: body?.isRunning ?: false,
      )
      quantPulseRepository.saveBotState(nextState)
      Result.success(nextState)
    } catch (err: CancellationException) {
      throw err
    } catch (err: Exception) {
      Result.failure(IOException(formatExceptionMessage(err), err))
    }
  }

  suspend fun emergencyStopBot(
    currentState: BotState,
    reason: String,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    val normalizedUrl = config.normalizedBaseUrlOrNull()
      ?: return Result.failure(IllegalStateException("URL Server VPS belum dikonfigurasi."))
    return try {
      val api = retrofitClient.getService(normalizedUrl, config.vpsApiToken)
      val primaryResp = withVpsBackoff { api.emergencyStopBot(VpsBotStopRequest(reason = reason)) }
      val resp = if (primaryResp.code() == 404) {
        withVpsBackoff { api.stopBot(VpsBotStopRequest(reason = reason)) }
      } else {
        primaryResp
      }
      if (!resp.isSuccessful) {
        return Result.failure(IOException(formatHttpFailureMessage(resp.code(), resp.message())))
      }
      val body = resp.body()
      recordRuntimeMetadata(body?.state)
      val remoteState = body?.state?.let { mapDtoToBotState(it, currentState) }
      val nextState = (remoteState ?: currentState).copy(
        isRunning = body?.botRunning ?: body?.isRunning ?: false,
      )
      quantPulseRepository.saveBotState(nextState)
      Result.success(nextState)
    } catch (err: CancellationException) {
      throw err
    } catch (err: Exception) {
      Result.failure(IOException(formatExceptionMessage(err), err))
    }
  }

  override suspend fun resetSimulation(
    currentState: BotState,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    if (currentState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
      return Result.failure(IllegalStateException("Reset simulasi tidak diizinkan pada mode Live Spot."))
    }
    val normalizedUrl = config.normalizedBaseUrlOrNull()
      ?: return Result.failure(IllegalStateException("URL Server VPS belum dikonfigurasi."))
    return try {
      val api = retrofitClient.getService(normalizedUrl, config.vpsApiToken)
      val restoreUsdt = currentState.wallets.usdtInitialCapital.takeIf { it.isFinite() && it > 0.0 }
      val restoreIdr = currentState.wallets.idrInitialCapital.takeIf { it.isFinite() && it > 0.0 }
      val resp = withVpsBackoff {
        api.resetSimulation(
          VpsResetSimulationRequest(restoreUsdt = restoreUsdt, restoreIdr = restoreIdr),
        )
      }
      if (!resp.isSuccessful) {
        return Result.failure(IOException(formatHttpFailureMessage(resp.code(), resp.message())))
      }
      val body = resp.body()
      val mappedState = if (body?.state != null) {
        mapDtoToBotState(body.state, currentState, clearLocalPendingOrders = true)
      } else {
        quantPulseRepository.paperBotEngine.updateVirtualWalletBalances(
          currentState = currentState,
          usdtBalance = restoreUsdt ?: currentState.wallets.usdtAvailable,
          idrBalance = restoreIdr ?: currentState.wallets.idrAvailable,
          resetAllSimulation = true,
        )
      }
      // Reset is atomic from the client's point of view: stopped, paper positions
      // gone, pending-FVG queue gone, live positions/history preserved.
      val nextState = mappedState.copy(
        isRunning = false,
        openPositions = mappedState.openPositions.filter { it.isLiveOrder },
        pendingFvgOrders = emptyList(),
      )
      quantPulseRepository.saveBotState(nextState, markWalletConfigured = true)
      Result.success(nextState)
    } catch (err: CancellationException) {
      throw err
    } catch (err: Exception) {
      Result.failure(IOException(formatExceptionMessage(err), err))
    }
  }

  override suspend fun saveBotConfig(
    updatedBotState: BotState,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    val normalizedUrl = config.normalizedBaseUrlOrNull()
      ?: return Result.failure(IllegalStateException("URL Server VPS belum dikonfigurasi."))
    return try {
      val api = retrofitClient.getService(normalizedUrl, config.vpsApiToken)
      val resp = withVpsBackoff { api.updateConfig(updatedBotState.config.toDto()) }
      if (!resp.isSuccessful) {
        return Result.failure(IOException(formatHttpFailureMessage(resp.code(), resp.message())))
      }
      val remoteState = resp.body()?.state?.let { mapDtoToBotState(it, updatedBotState) } ?: updatedBotState
      quantPulseRepository.saveBotState(remoteState)
      Result.success(remoteState)
    } catch (err: CancellationException) {
      throw err
    } catch (err: Exception) {
      Result.failure(IOException(formatExceptionMessage(err), err))
    }
  }

  override suspend fun updatePaperBalance(
    currentState: BotState,
    usdtBalance: Double,
    idrBalance: Double,
    config: ExecutionEngineConfig,
  ): Result<BotState> {
    if (currentState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) {
      return Result.failure(IllegalStateException("Perubahan saldo virtual paper tidak diizinkan pada mode Live Spot."))
    }
    if (!usdtBalance.isFinite() || usdtBalance < 0.0 || !idrBalance.isFinite() || idrBalance < 0.0) {
      return Result.failure(IllegalArgumentException("Nominal saldo virtual tidak valid (harus angka >= 0)."))
    }
    val normalizedUrl = config.normalizedBaseUrlOrNull()
      ?: return Result.failure(IllegalStateException("URL Server VPS belum dikonfigurasi."))
    return try {
      val api = retrofitClient.getService(normalizedUrl, config.vpsApiToken)
      val resp = withVpsBackoff {
        api.updatePaperBalance(VpsPaperBalanceRequest(usdt = usdtBalance, idr = idrBalance))
      }
      if (!resp.isSuccessful) {
        val detail = extractServerDetail(resp.errorBody()?.string())
        return Result.failure(IOException(formatHttpFailureMessage(resp.code(), resp.message(), detail)))
      }
      val body = resp.body()
      if (body == null || body.ok == false) {
        return Result.failure(IOException(body?.message ?: "Server VPS gagal memperbarui saldo paper."))
      }
      val nextState = when {
        body.state != null -> mapDtoToBotState(body.state, currentState)
        body.wallets != null -> currentState.copy(
          wallets = VirtualWallets(
            usdtAvailable = body.wallets.usdtAvailable?.takeIf { it.isFinite() && it >= 0.0 } ?: usdtBalance,
            idrAvailable = body.wallets.idrAvailable?.takeIf { it.isFinite() && it >= 0.0 } ?: idrBalance,
            usdtInitialCapital = body.wallets.usdtInitialCapital?.takeIf { it.isFinite() && it >= 0.0 } ?: usdtBalance,
            idrInitialCapital = body.wallets.idrInitialCapital?.takeIf { it.isFinite() && it >= 0.0 } ?: idrBalance,
          ),
        )
        else -> return Result.failure(IOException("Server VPS mengembalikan respons saldo paper kosong."))
      }
      quantPulseRepository.saveBotState(nextState, markWalletConfigured = true)
      Result.success(nextState)
    } catch (err: CancellationException) {
      throw err
    } catch (err: Exception) {
      Result.failure(IOException(formatExceptionMessage(err), err))
    }
  }

  private fun BotConfig.toDto(): VpsBotConfigDto = VpsBotConfigDto(
    targetExchange = targetExchange.id,
    activePairs = activePairs.toList(),
    strategy = strategy.id,
    entryTimeframe = entryTimeframe.key,
    macroGuardrailEnabled = macroGuardrailEnabled,
    orderCapital = orderCapital,
    capitalAllocationPct = capitalAllocationPct,
    maxOpenPositions = maxOpenPositions,
    stopLossPercent = stopLossPercent,
    takeProfitPercent = takeProfitPercent,
    trailingStopEnabled = trailingStopEnabled,
    holdUntilProfitEnabled = holdUntilProfitEnabled,
    noLossSellEnabled = noLossSellEnabled,
    maxDailyLossPercent = maxDailyLossPercent,
    maxConsecutiveLosses = maxConsecutiveLosses,
    lossCooldownMinutes = lossCooldownMinutes,
    trailingPullbackPercent = trailingPullbackPercent,
    dcaTriggerDropPct = dcaTriggerDropPct,
    autoAltcoinMode = autoAltcoinMode,
    isTop7RadarSynced = isTop7RadarSynced,
    indodaxFeeMode = resolveIndodaxFeeModeForDto(),
  )

  private fun BotConfig.resolveIndodaxFeeModeForDto(): String {
    if (targetExchange == Exchange.INDODAX &&
      activePairs.isNotEmpty() &&
      activePairs.all { it.trim().endsWith("/USDT", ignoreCase = true) }
    ) {
      return "INDODAX_USDT"
    }
    // STANDARD_PPN_PPH is the conservative default (matches ProfitGuardExecutor.cost_spec_for).
    val normalized = indodaxFeeMode.trim().uppercase()
    return if (normalized in VALID_INDODAX_FEE_MODES) normalized else "STANDARD_PPN_PPH"
  }

  private fun mapDtoToBotState(
    dto: VpsStateDto,
    fallback: BotState,
    clearLocalPendingOrders: Boolean = false,
  ): BotState {
    val mappedExchange = dto.config?.targetExchange?.let { Exchange.fromId(it) }
      ?: dto.exchange?.let { Exchange.fromId(it) }
      ?: fallback.config.targetExchange
    val mappedConfig = dto.config?.let { cfg ->
      val strategy = ScalpingStrategy.fromId(cfg.strategy ?: fallback.config.strategy.id)
      val tf = cfg.entryTimeframe?.let { key ->
        ShortTimeframe.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
      } ?: fallback.config.entryTimeframe
      val pairs = cfg.activePairs?.filter { it.contains("/") }?.toSet()?.takeIf { it.isNotEmpty() }
        ?: fallback.config.activePairs
      val holdProfit = cfg.holdUntilProfitEnabled ?: fallback.config.holdUntilProfitEnabled
      val noLoss = cfg.noLossSellEnabled ?: dto.noLossSellInvariantActive ?: fallback.config.noLossSellEnabled
      val feeMode = cfg.indodaxFeeMode?.trim()?.uppercase()?.takeIf { it in VALID_INDODAX_FEE_MODES }
        ?: fallback.config.indodaxFeeMode
      fallback.config.copy(
        targetExchange = mappedExchange,
        activePairs = pairs,
        strategy = strategy,
        entryTimeframe = tf,
        macroGuardrailEnabled = cfg.macroGuardrailEnabled ?: fallback.config.macroGuardrailEnabled,
        orderCapital = cfg.orderCapital?.takeIf { it.isFinite() && it > 0.0 } ?: fallback.config.orderCapital,
        capitalAllocationPct = cfg.capitalAllocationPct?.coerceIn(40, 90)
          ?: fallback.config.capitalAllocationPct.coerceIn(40, 90),
        maxOpenPositions = cfg.maxOpenPositions?.coerceIn(1, 7) ?: fallback.config.maxOpenPositions.coerceIn(1, 7),
        stopLossPercent = cfg.stopLossPercent?.takeIf { it.isFinite() && it > 0.0 } ?: fallback.config.stopLossPercent,
        takeProfitPercent = cfg.takeProfitPercent?.takeIf { it.isFinite() && it > 0.0 } ?: fallback.config.takeProfitPercent,
        trailingStopEnabled = if (holdProfit || noLoss) true else (cfg.trailingStopEnabled ?: fallback.config.trailingStopEnabled),
        holdUntilProfitEnabled = holdProfit,
        noLossSellEnabled = noLoss,
        maxDailyLossPercent = cfg.maxDailyLossPercent?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback.config.maxDailyLossPercent,
        maxConsecutiveLosses = cfg.maxConsecutiveLosses?.coerceIn(0, 10) ?: fallback.config.maxConsecutiveLosses,
        lossCooldownMinutes = cfg.lossCooldownMinutes?.coerceIn(5, 240) ?: fallback.config.lossCooldownMinutes,
        trailingPullbackPercent = cfg.trailingPullbackPercent?.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(0.15, 5.0)
          ?: fallback.config.trailingPullbackPercent,
        dcaTriggerDropPct = cfg.dcaTriggerDropPct?.takeIf { it.isFinite() }?.coerceIn(0.5, 25.0)
          ?: fallback.config.dcaTriggerDropPct,
        autoAltcoinMode = cfg.autoAltcoinMode ?: fallback.config.autoAltcoinMode,
        isTop7RadarSynced = cfg.isTop7RadarSynced ?: fallback.config.isTop7RadarSynced,
        indodaxFeeMode = feeMode,
      )
    } ?: fallback.config

    val mappedWallets = dto.wallets?.let { w ->
      VirtualWallets(
        usdtAvailable = w.usdtAvailable?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback.wallets.usdtAvailable,
        idrAvailable = w.idrAvailable?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback.wallets.idrAvailable,
        usdtInitialCapital = w.usdtInitialCapital?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback.wallets.usdtInitialCapital,
        idrInitialCapital = w.idrInitialCapital?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback.wallets.idrInitialCapital,
      )
    } ?: fallback.wallets

    val mappedStats = dto.stats?.let { st ->
      PortfolioStats(
        realizedNetPnlUsdt = st.realizedNetPnlUsdt?.takeIf { it.isFinite() } ?: fallback.stats.realizedNetPnlUsdt,
        realizedNetPnlIdr = st.realizedNetPnlIdr?.takeIf { it.isFinite() } ?: fallback.stats.realizedNetPnlIdr,
        totalFeesTaxesUsdt = st.totalFeesTaxesUsdt?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback.stats.totalFeesTaxesUsdt,
        totalFeesTaxesIdr = st.totalFeesTaxesIdr?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback.stats.totalFeesTaxesIdr,
        totalTradesClosed = st.totalTradesClosed?.coerceAtLeast(0) ?: fallback.stats.totalTradesClosed,
        totalWins = st.totalWins?.coerceAtLeast(0) ?: fallback.stats.totalWins,
        strategyStats = fallback.stats.strategyStats,
      )
    } ?: fallback.stats

    val mappedLiveStats = dto.liveStats?.let { st ->
      PortfolioStats(
        realizedNetPnlUsdt = st.realizedNetPnlUsdt?.takeIf { it.isFinite() } ?: fallback.liveStats.realizedNetPnlUsdt,
        realizedNetPnlIdr = st.realizedNetPnlIdr?.takeIf { it.isFinite() } ?: fallback.liveStats.realizedNetPnlIdr,
        totalFeesTaxesUsdt = st.totalFeesTaxesUsdt?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback.liveStats.totalFeesTaxesUsdt,
        totalFeesTaxesIdr = st.totalFeesTaxesIdr?.takeIf { it.isFinite() && it >= 0.0 } ?: fallback.liveStats.totalFeesTaxesIdr,
        totalTradesClosed = st.totalTradesClosed?.coerceAtLeast(0) ?: fallback.liveStats.totalTradesClosed,
        totalWins = st.totalWins?.coerceAtLeast(0) ?: fallback.liveStats.totalWins,
        strategyStats = fallback.liveStats.strategyStats,
      )
    } ?: fallback.liveStats

    val mappedPositions = dto.openPositions?.mapNotNull { p ->
      val entry = (p.avgEntryPrice ?: p.entryPrice)?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
      val capital = p.capitalAllocated?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
      val qty = p.acquiredCoinQty?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
      val cur = p.currentPrice?.takeIf { it.isFinite() && it > 0.0 } ?: entry
      val bep = p.breakEvenPrice?.takeIf { it.isFinite() && it > 0.0 } ?: entry
      val minExit = p.minProfitableExitPrice?.takeIf { it.isFinite() && it > 0.0 } ?: bep
      OpenPosition(
        id = p.id ?: "vps-pos-${System.nanoTime()}",
        exchange = p.exchange?.let { Exchange.fromId(it) } ?: mappedExchange,
        pair = p.pair ?: mappedConfig.activePairs.firstOrNull() ?: mappedExchange.pairs.first(),
        strategy = ScalpingStrategy.fromId(p.strategy),
        side = p.side ?: "LONG",
        entryPrice = entry,
        currentPrice = cur,
        highestPriceSeen = p.highestPriceSeen?.takeIf { it.isFinite() && it > 0.0 } ?: maxOf(entry, cur),
        breakEvenPrice = bep,
        capitalAllocated = capital,
        acquiredCoinQty = qty,
        entryFeeAndTaxPaid = p.entryFeeAndTaxPaid?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        roundTripFeeTaxPct = p.roundTripFeeTaxPct?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        unrealizedNetPnlPercent = p.unrealizedNetPnlPercent?.takeIf { it.isFinite() } ?: 0.0,
        unrealizedNetPnlValue = p.unrealizedNetPnlValue?.takeIf { it.isFinite() } ?: 0.0,
        openedAtLabel = p.openedAtLabel ?: CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
        openedAtMillis = p.openedAtMillis?.coerceAtLeast(0L) ?: 0L,
        isLiveOrder = p.isLiveOrder ?: false,
        breakevenLocked = p.profitFloorLocked ?: p.breakevenLocked ?: false,
        dynamicStopLossPrice = p.dynamicStopLossPrice?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        peakPriceSinceBep = p.peakPriceSinceBep?.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
        minProfitableExitPrice = minExit,
        activeTranches = (p.activeTranches ?: 1).coerceIn(1, 4),
        maxTranches = (p.maxTranches ?: 4).coerceAtLeast(1),
        trancheCapitalPctUsed = (p.trancheCapitalPctUsed ?: 20).coerceIn(20, 100),
        lastSafetyOrderAtMillis = p.lastSafetyOrderAtMillis?.coerceAtLeast(0L) ?: 0L,
        recoveryModeActive = p.recoveryMode ?: false,
        sellBlockedCount = (p.sellBlockedCount ?: 0).coerceAtLeast(0),
        lastSellGateStatus = p.lastSellGateStatus ?: "ARMED",
        bestBidPrice = p.bestBidPrice?.takeIf { it.isFinite() && it > 0.0 } ?: cur,
        bestAskPrice = p.bestAskPrice?.takeIf { it.isFinite() && it > 0.0 } ?: cur,
        customStopLossPrice = p.customStopLossPrice?.takeIf { it.isFinite() && it > 0.0 },
        lastEntryPrice = entry,
      )
    } ?: fallback.openPositions

    val mappedTrades = dto.closedTrades?.mapNotNull { t ->
      val entry = t.entryPrice?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
      val exit = t.exitPrice?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
      val ex = t.exchange?.let { Exchange.fromId(it) } ?: mappedExchange
      val pair = t.pair ?: mappedConfig.activePairs.firstOrNull() ?: ex.pairs.first()
      ClosedTradeRecord(
        id = t.id ?: "vps-trade-${System.nanoTime()}",
        exchange = ex,
        pair = pair,
        strategy = ScalpingStrategy.fromId(t.strategy),
        entryPrice = entry,
        exitPrice = exit,
        coinQty = t.coinQty?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        capitalAllocated = t.capitalAllocated?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        grossProceeds = t.grossProceeds?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        entryFeeTax = t.entryFeeTax?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        exitFeeTax = t.exitFeeTax?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        totalFeeTax = t.totalFeeTax?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        grossPnlValue = t.grossPnlValue?.takeIf { it.isFinite() } ?: 0.0,
        netPnlValue = t.netPnlValue?.takeIf { it.isFinite() } ?: 0.0,
        netPnlPct = t.netPnlPct?.takeIf { it.isFinite() } ?: 0.0,
        exitReason = t.exitReason ?: "VPS CLOSED",
        openedAtLabel = t.openedAtLabel ?: "",
        openedAtMillis = t.openedAtMillis?.coerceAtLeast(0L) ?: 0L,
        buyTradingFee = t.entryFeeTax?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        sellTradingFee = t.exitFeeTax?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        closedAtLabel = t.closedAtLabel ?: CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
        closedAtMillis = t.closedAtMillis ?: System.currentTimeMillis(),
        isLiveOrder = t.isLiveOrder ?: false,
        quoteCurrency = t.quoteCurrency ?: ex.quoteCurrencyForPair(pair),
        orderId = t.orderId ?: "",
      )
    } ?: fallback.closedTrades

    val mappedLogs = dto.executionLogs?.map { l ->
      ExecutionLog(
        id = l.id ?: "vps-log-${System.nanoTime()}",
        timestamp = l.timestamp ?: CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
        exchange = l.exchange?.let { Exchange.fromId(it) } ?: mappedExchange,
        pair = l.pair ?: mappedConfig.activePairs.firstOrNull() ?: mappedExchange.pairs.first(),
        action = l.action ?: "VPS SYNC",
        detailId = l.detailId ?: "",
        feeAmount = l.feeAmount?.takeIf { it.isFinite() } ?: 0.0,
        taxAmount = l.taxAmount?.takeIf { it.isFinite() } ?: 0.0,
        price = l.price?.takeIf { it.isFinite() } ?: 0.0,
        status = LogStatus.entries.firstOrNull { it.name.equals(l.status, ignoreCase = true) }
          ?: LogStatus.SKIPPED,
        isLiveOrder = l.isLiveOrder ?: false,
      )
    } ?: fallback.executionLogs

    val mappedPending = dto.pendingFvgOrders?.mapNotNull { p ->
      val id = p.id?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val pair = p.pair?.takeIf { it.contains("/") } ?: return@mapNotNull null
      PendingFvgLimitOrder(
        id = id,
        exchangeId = p.exchangeId?.takeIf { it.isNotBlank() } ?: mappedExchange.id,
        pair = pair,
        strategyId = p.strategyId ?: mappedConfig.strategy.id,
        limitEntryPrice = p.limitEntryPrice?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null,
        fvgLowEdge = p.fvgLowEdge?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        fvgHighEdge = p.fvgHighEdge?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        createdClosedCandleTs = p.createdClosedCandleTs?.coerceAtLeast(0L) ?: 0L,
        maxTtlCandles = (p.maxTtlCandles ?: 6).coerceAtLeast(1),
        remainingCandles = (p.remainingCandles ?: 6).coerceAtLeast(0),
        potentialScore = (p.potentialScore ?: 0).coerceIn(0, 100),
        mssHeadline = p.mssHeadline.orEmpty(),
      )
    } ?: fallback.pendingFvgOrders

    return fallback.copy(
      executionMode = dto.executionMode?.let { BotExecutionMode.fromId(it) } ?: fallback.executionMode,
      isRunning = dto.botRunning ?: dto.isRunning ?: fallback.isRunning,
      wallets = mappedWallets,
      config = mappedConfig,
      stats = mappedStats,
      liveStats = mappedLiveStats,
      openPositions = mappedPositions,
      closedTrades = mappedTrades,
      executionLogs = mappedLogs,
      pendingFvgOrders = if (clearLocalPendingOrders) emptyList() else mappedPending,
    )
  }

  private fun extractServerDetail(errorBody: String?): String? {
    if (errorBody.isNullOrBlank()) return null
    val match = Regex("\"detail\"\\s*:\\s*\"([^\"]{1,160})\"").find(errorBody)
    return match?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
  }

  private fun formatHttpFailureMessage(
    code: Int,
    rawMessage: String,
    errorDetail: String? = null,
  ): String {
    val detailSuffix = if (!errorDetail.isNullOrBlank()) " ($errorDetail)" else ""
    return when {
      code == 401 || code == 403 ->
        "HTTP $code Token salah — API Secret Token (X-API-Token) ditolak VPS$detailSuffix."
      code == 404 ->
        "HTTP 404 — endpoint tidak ditemukan. Pastikan URL dasar benar (cth: https://aistudio-bot.onrender.com tanpa /health) dan server FastAPI aktif."
      code == 429 ->
        "HTTP 429 — ${errorDetail ?: "Terlalu banyak percobaan autentikasi gagal. Tunggu sebentar lalu coba lagi."}."
      code == 503 && errorDetail?.contains("QUANTUM_API_TOKEN", ignoreCase = true) == true ->
        "HTTP 503 — $errorDetail"
      code == 502 || code == 503 || code == 504 ->
        "HTTP $code Server Sleep / Sedang Bangun — tunggu 30–60 detik lalu coba lagi$detailSuffix."
      else ->
        "HTTP $code — ${errorDetail ?: rawMessage.ifBlank { "Server VPS error" }}."
    }
  }

  private fun formatExceptionMessage(err: Exception): String = when (err) {
    is SocketTimeoutException ->
      "Timeout (>${RetrofitClient.VPS_READ_TIMEOUT_SECONDS} detik) — server VPS/Render kemungkinan masih bangun dari sleep."
    is IOException ->
      "Tidak dapat dijangkau (${err::class.java.simpleName}: ${err.localizedMessage ?: err.message ?: "jaringan terputus"})."
    else ->
      "${err::class.java.simpleName}: ${err.localizedMessage ?: err.message ?: "Gagal terhubung ke server VPS."}"
  }

  /**
   * VPS overload backoff: retries HTTP 429/503, honouring Retry-After seconds
   * when present, with capped exponential delay otherwise.
   */
  private suspend fun <T> withVpsBackoff(call: suspend () -> Response<T>): Response<T> {
    var attempt = 0
    while (true) {
      val response = call()
      val code = response.code()
      if (code != 429 && code != 503) return response
      if (attempt >= MAX_RETRY_ATTEMPTS) return response
      val retryAfterMs = response.headers()["Retry-After"]
        ?.trim()
        ?.toLongOrNull()
        ?.times(1000L)
      val backoffMs = retryAfterMs ?: (BASE_RETRY_DELAY_MS * (1L shl attempt))
      delay(backoffMs.coerceIn(0L, MAX_RETRY_DELAY_MS))
      attempt += 1
    }
  }

  companion object {
    val VALID_INDODAX_FEE_MODES = setOf("PRO_IDR", "STANDARD_PPN_PPH", "INDODAX_USDT")
    private const val MAX_RETRY_ATTEMPTS = 3
    private const val BASE_RETRY_DELAY_MS = 500L
    private const val MAX_RETRY_DELAY_MS = 8_000L
  }
}

class HybridBotRepositoryRouter(
  val quantPulseRepository: QuantPulseRepository,
  retrofitClient: RetrofitClient = RetrofitClient(),
) {
  val vpsRepository: VpsBotRepository = VpsBotRepository(
    quantPulseRepository = quantPulseRepository,
    retrofitClient = retrofitClient,
  )

  val localRepository: LocalBotRepository = LocalBotRepository(
    quantPulseRepository = quantPulseRepository,
    vpsTester = vpsRepository::testVpsConnection,
  )

  fun forMode(mode: ExecutionEngineMode): TradingBotRepository = when (mode) {
    ExecutionEngineMode.LOCAL_DEVICE -> localRepository
    ExecutionEngineMode.VPS_CLOUD -> vpsRepository
  }
}
