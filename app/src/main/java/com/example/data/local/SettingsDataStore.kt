package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.data.bot.ClockDriftGuard
import com.example.data.bot.DailyDrawdownBreaker
import com.example.data.quant.PendingFvgLimitOrder
import com.example.model.AlertSoundProfile
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ClosedTradeRecord
import com.example.data.bot.ExternalTradeHistorySync
import com.example.model.Exchange
import com.example.model.ExchangePolicyAlert
import com.example.model.ExchangePolicySnapshot
import com.example.model.ExecutionLog
import com.example.model.ExternalTradeRecord
import com.example.model.LogStatus
import com.example.model.TradeSource
import com.example.model.MomentumAlertSettings
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.PolicyAlertSeverity
import com.example.model.PolicyChangeCategory
import com.example.model.PortfolioStats
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.StrategyPerformanceStats
import com.example.model.SyncedExchangeFeeSchedule
import com.example.model.VirtualWallets
import com.example.util.StructuredLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

private val Context.quantPulseDataStore: DataStore<Preferences> by preferencesDataStore(name = "quantpulse_live_prefs")

data class PersistedAppData(
  val settings: AppSettings,
  val botState: BotState,
  val policySnapshots: Map<Exchange, ExchangePolicySnapshot> = emptyMap(),
  val policyAlerts: List<ExchangePolicyAlert> = emptyList(),
)

data class PendingOrdersDecodeResult(
  val orders: List<PendingOrder>,
  val corruptRawEntries: List<String>,
  val parseFailed: Boolean,
)

data class PositionsDecodeResult(
  val positions: List<OpenPosition>,
  val corruptRawEntries: List<String>,
  val parseFailed: Boolean,
)

/**
 * Applies [mutate] to a copy of [current] and commits it only when something changed.
 * Returns true when [current] was updated, false when the payload was identical.
 */
internal fun applyIfChanged(current: MutablePreferences, mutate: (MutablePreferences) -> Unit): Boolean {
  val candidate = current.toMutablePreferences()
  mutate(candidate)
  if (candidate == current) return false
  current.clear()
  candidate.asMap().forEach { (key, value) ->
    @Suppress("UNCHECKED_CAST")
    current[key as Preferences.Key<Any>] = value
  }
  return true
}

class SettingsDataStore(private val context: Context) {

  private val LOG = java.util.logging.Logger.getLogger("QuantPulse.SettingsDataStore")
  private object Keys {
    val CUSTOM_VPS_URL = stringPreferencesKey("custom_vps_url")
    val API_TOKEN = stringPreferencesKey("api_secret_token")
    val AUTO_SYNC_FEES = booleanPreferencesKey("auto_sync_fees")
    val FEE_BINANCE = doublePreferencesKey("custom_fee_binance")
    val FEE_HTX = doublePreferencesKey("custom_fee_htx")
    val FEE_INDODAX = doublePreferencesKey("custom_fee_indodax")
    val FEE_BUY_BINANCE = doublePreferencesKey("custom_buy_fee_binance")
    val FEE_SELL_BINANCE = doublePreferencesKey("custom_sell_fee_binance")
    val FEE_BUY_HTX = doublePreferencesKey("custom_buy_fee_htx")
    val FEE_SELL_HTX = doublePreferencesKey("custom_sell_fee_htx")
    val FEE_BUY_INDODAX = doublePreferencesKey("custom_buy_fee_indodax")
    val FEE_SELL_INDODAX = doublePreferencesKey("custom_sell_fee_indodax")
    val FEE_MAKER_BUY_BINANCE = doublePreferencesKey("custom_maker_buy_fee_binance")
    val FEE_MAKER_SELL_BINANCE = doublePreferencesKey("custom_maker_sell_fee_binance")
    val FEE_MAKER_BUY_HTX = doublePreferencesKey("custom_maker_buy_fee_htx")
    val FEE_MAKER_SELL_HTX = doublePreferencesKey("custom_maker_sell_fee_htx")
    val FEE_MAKER_BUY_INDODAX = doublePreferencesKey("custom_maker_buy_fee_indodax")
    val FEE_MAKER_SELL_INDODAX = doublePreferencesKey("custom_maker_sell_fee_indodax")
    val MANUAL_FEE_EXCHANGES = stringSetPreferencesKey("manual_fee_exchanges")
    val FEE_SCHEMA_VERSION = intPreferencesKey("fee_schema_version")
    val SYNCED_FEES_JSON = stringPreferencesKey("synced_exchange_fees_json")

    val BOT_EXECUTION_MODE = stringPreferencesKey("bot_execution_mode")
    val BOT_RUNNING = booleanPreferencesKey("bot_running")
    val BOT_EXCHANGE = stringPreferencesKey("bot_exchange")
    val BOT_PAIRS = stringSetPreferencesKey("bot_active_pairs")
    val BOT_STRATEGY = stringPreferencesKey("bot_strategy_id")
    val BOT_ENTRY_TF = stringPreferencesKey("bot_entry_tf")
    val BOT_GUARDRAIL = booleanPreferencesKey("bot_macro_guardrail")
    val BOT_CAPITAL = doublePreferencesKey("bot_order_capital")
    val BOT_CAPITAL_ALLOC_PCT = intPreferencesKey("bot_capital_alloc_pct")
    val BOT_MAX_POS = intPreferencesKey("bot_max_positions")
    val BOT_SL = doublePreferencesKey("bot_stop_loss")
    val BOT_TP = doublePreferencesKey("bot_take_profit")
    val BOT_TRAILING = booleanPreferencesKey("bot_trailing_stop")
    val BOT_HOLD_UNTIL_PROFIT = booleanPreferencesKey("bot_hold_until_profit")
    val BOT_NO_LOSS_SELL = booleanPreferencesKey("bot_no_loss_sell")
    val BOT_GUARD_DEFAULT_MIGRATED = booleanPreferencesKey("bot_guard_default_migrated")
    val BOT_MAX_DAILY_LOSS = doublePreferencesKey("bot_max_daily_loss_pct")
    val BOT_MAX_CONSEC_LOSS = intPreferencesKey("bot_max_consecutive_losses")
    val BOT_LOSS_COOLDOWN_MIN = intPreferencesKey("bot_loss_cooldown_minutes")
    val BOT_TRAILING_PULLBACK = doublePreferencesKey("bot_trailing_pullback_pct")
    val BOT_DCA_TRIGGER_DROP = doublePreferencesKey("bot_dca_trigger_drop_pct")
    val BOT_AUTO_ALTCOIN_MODE = booleanPreferencesKey("bot_auto_altcoin_mode")
    val BOT_TOP7_RADAR_SYNCED = booleanPreferencesKey("bot_top7_radar_synced")

    val WALLET_USDT_AVAIL = doublePreferencesKey("wallet_usdt_avail")
    val WALLET_IDR_AVAIL = doublePreferencesKey("wallet_idr_avail")
    val WALLET_USDT_INIT = doublePreferencesKey("wallet_usdt_init")
    val WALLET_IDR_INIT = doublePreferencesKey("wallet_idr_init")
    val WALLET_USER_CONFIGURED = booleanPreferencesKey("wallet_user_configured")

    val STAT_NET_PNL_USDT = doublePreferencesKey("stat_net_pnl_usdt")
    val STAT_NET_PNL_IDR = doublePreferencesKey("stat_net_pnl_idr")
    val STAT_FEES_USDT = doublePreferencesKey("stat_fees_usdt")
    val STAT_FEES_IDR = doublePreferencesKey("stat_fees_idr")
    val STAT_TRADES_CLOSED = intPreferencesKey("stat_trades_closed")
    val STAT_WINS = intPreferencesKey("stat_wins")
    val STRATEGY_STATS_JSON = stringPreferencesKey("strategy_stats_json")

    val LIVE_STAT_NET_PNL_USDT = doublePreferencesKey("live_stat_net_pnl_usdt")
    val LIVE_STAT_NET_PNL_IDR = doublePreferencesKey("live_stat_net_pnl_idr")
    val LIVE_STAT_FEES_USDT = doublePreferencesKey("live_stat_fees_usdt")
    val LIVE_STAT_FEES_IDR = doublePreferencesKey("live_stat_fees_idr")
    val LIVE_STAT_TRADES_CLOSED = intPreferencesKey("live_stat_trades_closed")
    val LIVE_STAT_WINS = intPreferencesKey("live_stat_wins")
    val LIVE_STRATEGY_STATS_JSON = stringPreferencesKey("live_strategy_stats_json")

    val OPEN_POSITIONS_JSON = stringPreferencesKey("open_positions_json")
    val EXECUTION_LOGS_JSON = stringPreferencesKey("execution_logs_json")
    val CLOSED_TRADES_JSON = stringPreferencesKey("closed_trades_json")
    val PENDING_FVG_ORDERS_JSON = stringPreferencesKey("pending_fvg_orders_json")
    val PENDING_ORDERS_JSON = stringPreferencesKey("pending_orders_json")
    val PENDING_ORDERS_CORRUPT_RAW = stringPreferencesKey("pending_orders_corrupt_raw")
    val OPEN_POSITIONS_CORRUPT_RAW = stringPreferencesKey("open_positions_corrupt_raw")
    val ERROR_LOGS_JSON = stringPreferencesKey("error_logs_json")
    val BOT_EXIT_COOLDOWN_UNTIL_JSON = stringPreferencesKey("bot_exit_cooldown_until_json")
    val BOT_LAST_EXIT_CANDLE_TS_JSON = stringPreferencesKey("bot_last_exit_candle_ts_json")
    val BOT_LAST_SYNCED_TRADE_TIME_JSON = stringPreferencesKey("bot_last_synced_trade_time_json")
    val BOT_ADOPTED_EXTERNAL_TRADE_IDS_JSON = stringPreferencesKey("bot_adopted_external_trade_ids_json")
    val BOT_DETECTED_EXTERNAL_TRADES_JSON = stringPreferencesKey("bot_detected_external_trades_json")
    val POLICY_SNAPSHOTS_JSON = stringPreferencesKey("exchange_policy_snapshots_json")
    val POLICY_ALERTS_JSON = stringPreferencesKey("exchange_policy_alerts_json")

    val ALERT_PUSH_ENABLED = booleanPreferencesKey("alert_push_enabled")
    val ALERT_INAPP_SOUND_ENABLED = booleanPreferencesKey("alert_inapp_sound_enabled")
    val ALERT_SOUND_PROFILE = stringPreferencesKey("alert_sound_profile")
    val ALERT_RSI_ENABLED = booleanPreferencesKey("alert_rsi_enabled")
    val ALERT_RSI_OVERSOLD = doublePreferencesKey("alert_rsi_oversold_threshold")
    val ALERT_RSI_OVERBOUGHT = doublePreferencesKey("alert_rsi_overbought_threshold")
    val ALERT_BREAKOUT_ENABLED = booleanPreferencesKey("alert_breakout_enabled")
    val ALERT_BREAKOUT_PCT = doublePreferencesKey("alert_breakout_pct_threshold")
    val ALERT_COOLDOWN_MINUTES = intPreferencesKey("alert_cooldown_minutes")
    val ALERT_MONITOR_ALL_EXCHANGES = booleanPreferencesKey("alert_monitor_all_exchanges")
    val MANUAL_RR_RATIO = doublePreferencesKey("manual_rr_ratio")

    val DD_BREAKER_DAY_KEY = stringPreferencesKey("dd_breaker_day_key")
    val DD_BREAKER_START_EQUITY = doublePreferencesKey("dd_breaker_start_equity")
    val DD_BREAKER_CURRENT_EQUITY = doublePreferencesKey("dd_breaker_current_equity")
    val DD_BREAKER_DRAWDOWN_PCT = doublePreferencesKey("dd_breaker_drawdown_pct")
    val DD_BREAKER_THRESHOLD_PCT = doublePreferencesKey("dd_breaker_threshold_pct")
    val DD_BREAKER_TRIPPED = booleanPreferencesKey("dd_breaker_tripped")
    val DD_BREAKER_UPDATED_AT = longPreferencesKey("dd_breaker_updated_at")

    val CLOCK_OFFSET_MS = longPreferencesKey("clock_offset_ms")
    val CLOCK_OFFSET_PRESENT = booleanPreferencesKey("clock_offset_present")
    val CLOCK_LAST_SYNC_MS = longPreferencesKey("clock_last_sync_ms")
    val CLOCK_CONSECUTIVE_FAILURES = intPreferencesKey("clock_consecutive_failures")
    val CLOCK_FAIL_CLOSED = booleanPreferencesKey("clock_fail_closed")
  }

  val appDataFlow: Flow<PersistedAppData> = context.quantPulseDataStore.data.map { prefs ->
    val savedSchemaVersion = prefs[Keys.FEE_SCHEMA_VERSION] ?: 1
    val isLegacyFeeSchema = savedSchemaVersion < CURRENT_FEE_SCHEMA_VERSION

    val manualFeeExchanges = prefs[Keys.MANUAL_FEE_EXCHANGES]
      ?.mapNotNull { id -> Exchange.entries.firstOrNull { it.id.equals(id, ignoreCase = true) } }
      ?.toSet()
      ?: emptySet()

    val indodaxIsManual = Exchange.INDODAX in manualFeeExchanges
    val defaultIndodaxProIdr = Exchange.defaultIndodaxProSchedule("BTC/IDR")
    val rawIndBuy = prefs[Keys.FEE_BUY_INDODAX] ?: prefs[Keys.FEE_INDODAX]
    val rawIndSell = prefs[Keys.FEE_SELL_INDODAX] ?: prefs[Keys.FEE_INDODAX]
    val migrateLegacyIndodax = isLegacyFeeSchema && (!indodaxIsManual || rawIndBuy == 0.30 || rawIndSell == 0.30)

    val customFees = mapOf(
      Exchange.BINANCE to (prefs[Keys.FEE_BINANCE] ?: Exchange.BINANCE.defaultTakerFeePct),
      Exchange.HTX to (prefs[Keys.FEE_HTX] ?: Exchange.HTX.defaultTakerFeePct),
      Exchange.INDODAX to if (migrateLegacyIndodax) defaultIndodaxProIdr.takerSellFeePct + defaultIndodaxProIdr.sellTaxPct
      else (prefs[Keys.FEE_INDODAX] ?: 0.4211),
    )
    val customBuyFees = mapOf(
      Exchange.BINANCE to (prefs[Keys.FEE_BUY_BINANCE] ?: customFees.getValue(Exchange.BINANCE)),
      Exchange.HTX to (prefs[Keys.FEE_BUY_HTX] ?: customFees.getValue(Exchange.HTX)),
      Exchange.INDODAX to if (migrateLegacyIndodax) defaultIndodaxProIdr.takerBuyFeePct
      else (prefs[Keys.FEE_BUY_INDODAX] ?: 0.2111),
    )
    val customSellFees = mapOf(
      Exchange.BINANCE to (prefs[Keys.FEE_SELL_BINANCE] ?: customFees.getValue(Exchange.BINANCE)),
      Exchange.HTX to (prefs[Keys.FEE_SELL_HTX] ?: customFees.getValue(Exchange.HTX)),
      Exchange.INDODAX to if (migrateLegacyIndodax) (defaultIndodaxProIdr.takerSellFeePct + defaultIndodaxProIdr.sellTaxPct)
      else (prefs[Keys.FEE_SELL_INDODAX] ?: 0.4211),
    )
    val customMakerBuyFees = mapOf(
      Exchange.BINANCE to (prefs[Keys.FEE_MAKER_BUY_BINANCE] ?: Exchange.BINANCE.defaultMakerFeePct),
      Exchange.HTX to (prefs[Keys.FEE_MAKER_BUY_HTX] ?: Exchange.HTX.defaultMakerFeePct),
      Exchange.INDODAX to if (migrateLegacyIndodax) defaultIndodaxProIdr.makerBuyFeePct
      else (prefs[Keys.FEE_MAKER_BUY_INDODAX] ?: 0.1111),
    )
    val customMakerSellFees = mapOf(
      Exchange.BINANCE to (prefs[Keys.FEE_MAKER_SELL_BINANCE] ?: Exchange.BINANCE.defaultMakerFeePct),
      Exchange.HTX to (prefs[Keys.FEE_MAKER_SELL_HTX] ?: Exchange.HTX.defaultMakerFeePct),
      Exchange.INDODAX to if (migrateLegacyIndodax) (defaultIndodaxProIdr.makerSellFeePct + defaultIndodaxProIdr.sellTaxPct)
      else (prefs[Keys.FEE_MAKER_SELL_INDODAX] ?: 0.3211),
    )

    val decodedSyncedFees = decodeSyncedFees(prefs[Keys.SYNCED_FEES_JSON])
    val syncedFees = if (isLegacyFeeSchema) {
      // Discard stale pre-PRO-Mode Indodax cache (0.30% + 0.11%/0.10%) so latest PRO schedule shows immediately.
      decodedSyncedFees - Exchange.INDODAX
    } else {
      decodedSyncedFees
    }

    val targetExchange = prefs[Keys.BOT_EXCHANGE]?.let { Exchange.fromId(it) } ?: Exchange.INDODAX
    val defaultPairs = targetExchange.pairs.take(3).toSet()
    val savedPairs = prefs[Keys.BOT_PAIRS]?.filter { it.contains("/") }?.toSet()
      ?.takeIf { it.isNotEmpty() } ?: defaultPairs

    val strategy = ScalpingStrategy.fromId(prefs[Keys.BOT_STRATEGY])

    val entryTf = prefs[Keys.BOT_ENTRY_TF]?.let { key ->
      ShortTimeframe.entries.firstOrNull { it.key == key }
    } ?: strategy.entryTimeframe

    val stats = PortfolioStats(
      realizedNetPnlUsdt = prefs[Keys.STAT_NET_PNL_USDT] ?: 0.0,
      realizedNetPnlIdr = prefs[Keys.STAT_NET_PNL_IDR] ?: 0.0,
      totalFeesTaxesUsdt = prefs[Keys.STAT_FEES_USDT] ?: 0.0,
      totalFeesTaxesIdr = prefs[Keys.STAT_FEES_IDR] ?: 0.0,
      totalTradesClosed = prefs[Keys.STAT_TRADES_CLOSED] ?: 0,
      totalWins = prefs[Keys.STAT_WINS] ?: 0,
      strategyStats = decodeStrategyStats(prefs[Keys.STRATEGY_STATS_JSON]),
    )

    val liveStats = PortfolioStats(
      realizedNetPnlUsdt = prefs[Keys.LIVE_STAT_NET_PNL_USDT] ?: 0.0,
      realizedNetPnlIdr = prefs[Keys.LIVE_STAT_NET_PNL_IDR] ?: 0.0,
      totalFeesTaxesUsdt = prefs[Keys.LIVE_STAT_FEES_USDT] ?: 0.0,
      totalFeesTaxesIdr = prefs[Keys.LIVE_STAT_FEES_IDR] ?: 0.0,
      totalTradesClosed = prefs[Keys.LIVE_STAT_TRADES_CLOSED] ?: 0,
      totalWins = prefs[Keys.LIVE_STAT_WINS] ?: 0,
      strategyStats = decodeStrategyStats(prefs[Keys.LIVE_STRATEGY_STATS_JSON]),
    )

    val positionDecode = decodePositionsDetailed(prefs[Keys.OPEN_POSITIONS_JSON])
    val storedPositionCorruptRaw = prefs[Keys.OPEN_POSITIONS_CORRUPT_RAW].orEmpty()
    val positionCorruptRaw = if (positionDecode.corruptRawEntries.isNotEmpty()) {
      JSONArray(positionDecode.corruptRawEntries).toString()
    } else {
      storedPositionCorruptRaw
    }
    val positionsCorrupt = positionDecode.parseFailed || positionCorruptRaw.isNotBlank()
    val positions = positionDecode.positions
    val logs = decodeLogs(prefs[Keys.EXECUTION_LOGS_JSON])
    val closedTrades = decodeClosedTrades(prefs[Keys.CLOSED_TRADES_JSON])

    val rawUsdtAvail = prefs[Keys.WALLET_USDT_AVAIL] ?: 0.0
    val rawIdrAvail = prefs[Keys.WALLET_IDR_AVAIL] ?: 0.0
    val rawUsdtInit = prefs[Keys.WALLET_USDT_INIT] ?: 0.0
    val rawIdrInit = prefs[Keys.WALLET_IDR_INIT] ?: 0.0
    val walletUserConfigured = prefs[Keys.WALLET_USER_CONFIGURED] ?: false
    val hasPaperTradingActivity = positions.any { !it.isLiveOrder } || stats.totalTradesClosed > 0
    val isUntouchedLegacyDefaultWallet = !walletUserConfigured &&
      !hasPaperTradingActivity &&
      rawUsdtAvail == 10_000.0 &&
      rawIdrAvail == 100_000_000.0 &&
      rawUsdtInit == 10_000.0 &&
      rawIdrInit == 100_000_000.0

    val wallets = if (isUntouchedLegacyDefaultWallet) {
      VirtualWallets(
        usdtAvailable = 0.0,
        idrAvailable = 0.0,
        usdtInitialCapital = 0.0,
        idrInitialCapital = 0.0,
      )
    } else {
      VirtualWallets(
        usdtAvailable = rawUsdtAvail,
        idrAvailable = rawIdrAvail,
        usdtInitialCapital = rawUsdtInit,
        idrInitialCapital = rawIdrInit,
      )
    }

    val alertSettings = MomentumAlertSettings(
      pushNotificationsEnabled = prefs[Keys.ALERT_PUSH_ENABLED] ?: true,
      inAppSoundEnabled = prefs[Keys.ALERT_INAPP_SOUND_ENABLED] ?: true,
      soundProfile = AlertSoundProfile.fromId(prefs[Keys.ALERT_SOUND_PROFILE]),
      rsiAlertsEnabled = prefs[Keys.ALERT_RSI_ENABLED] ?: true,
      rsiOversoldThreshold = prefs[Keys.ALERT_RSI_OVERSOLD] ?: 30.0,
      rsiOverboughtThreshold = prefs[Keys.ALERT_RSI_OVERBOUGHT] ?: 70.0,
      breakoutAlertsEnabled = prefs[Keys.ALERT_BREAKOUT_ENABLED] ?: true,
      priceBreakoutPctThreshold = prefs[Keys.ALERT_BREAKOUT_PCT] ?: 3.0,
      cooldownMinutes = prefs[Keys.ALERT_COOLDOWN_MINUTES] ?: 5,
      monitorAllExchanges = prefs[Keys.ALERT_MONITOR_ALL_EXCHANGES] ?: true,
    ).sanitized()

    val pendingDecode = decodePendingOrders(prefs[Keys.PENDING_ORDERS_JSON])
    val storedCorruptRaw = prefs[Keys.PENDING_ORDERS_CORRUPT_RAW].orEmpty()
    val corruptRaw = if (pendingDecode.corruptRawEntries.isNotEmpty()) {
      JSONArray(pendingDecode.corruptRawEntries).toString()
    } else {
      storedCorruptRaw
    }
    val pendingCorrupt = pendingDecode.parseFailed || corruptRaw.isNotBlank()

    PersistedAppData(
      settings = AppSettings(
        customVpsUrl = prefs[Keys.CUSTOM_VPS_URL] ?: "",
        apiToken = prefs[Keys.API_TOKEN] ?: "",
        autoSyncFees = prefs[Keys.AUTO_SYNC_FEES] ?: true,
        manualFeeExchanges = manualFeeExchanges,
        customTakerFees = customFees,
        customBuyFees = customBuyFees,
        customSellFees = customSellFees,
        customMakerBuyFees = customMakerBuyFees,
        customMakerSellFees = customMakerSellFees,
        syncedFeesByExchange = syncedFees,
        alertSettings = alertSettings,
        manualRrRatio = prefs[Keys.MANUAL_RR_RATIO]?.takeIf { it.isFinite() && it in 0.8..10.0 },
      ),
      botState = BotState(
        executionMode = BotExecutionMode.fromId(prefs[Keys.BOT_EXECUTION_MODE]),
        pendingOrdersCorrupt = pendingCorrupt,
        pendingOrdersCorruptRaw = corruptRaw,
        openPositionsCorrupt = positionsCorrupt,
        openPositionsCorruptRaw = positionCorruptRaw,
        isRunning = prefs[Keys.BOT_RUNNING] ?: false,
        wallets = wallets,
        config = run {
          val guardDefaultMigrated = prefs[Keys.BOT_GUARD_DEFAULT_MIGRATED] ?: false
          val antiCutloss = if (!guardDefaultMigrated) {
            true
          } else {
            (prefs[Keys.BOT_NO_LOSS_SELL] ?: true) || (prefs[Keys.BOT_HOLD_UNTIL_PROFIT] ?: false)
          }
          val defaultTrail = if (targetExchange == Exchange.INDODAX) 0.70 else 0.45
          BotConfig(
            targetExchange = targetExchange,
            activePairs = savedPairs,
            strategy = strategy,
            entryTimeframe = entryTf,
            macroGuardrailEnabled = prefs[Keys.BOT_GUARDRAIL] ?: strategy.macroGuardrailEnabled,
            orderCapital = prefs[Keys.BOT_CAPITAL] ?: if (targetExchange == Exchange.INDODAX) 5_000_000.0 else 500.0,
            capitalAllocationPct = prefs[Keys.BOT_CAPITAL_ALLOC_PCT] ?: strategy.capitalAllocationPct,
            maxOpenPositions = (prefs[Keys.BOT_MAX_POS] ?: strategy.maxOpenPositions).coerceIn(1, 7),
            stopLossPercent = prefs[Keys.BOT_SL] ?: strategy.slFor(targetExchange),
            takeProfitPercent = prefs[Keys.BOT_TP] ?: strategy.tpFor(targetExchange),
            trailingStopEnabled = if (antiCutloss) true else (prefs[Keys.BOT_TRAILING] ?: strategy.trailingStopEnabled),
            holdUntilProfitEnabled = antiCutloss,
            noLossSellEnabled = antiCutloss,
            maxDailyLossPercent = prefs[Keys.BOT_MAX_DAILY_LOSS] ?: 3.5,
            maxConsecutiveLosses = prefs[Keys.BOT_MAX_CONSEC_LOSS] ?: 2,
            lossCooldownMinutes = prefs[Keys.BOT_LOSS_COOLDOWN_MIN] ?: 30,
            trailingPullbackPercent = prefs[Keys.BOT_TRAILING_PULLBACK] ?: defaultTrail,
            dcaTriggerDropPct = prefs[Keys.BOT_DCA_TRIGGER_DROP] ?: 2.5,
            autoAltcoinMode = prefs[Keys.BOT_AUTO_ALTCOIN_MODE] ?: false,
            isTop7RadarSynced = prefs[Keys.BOT_TOP7_RADAR_SYNCED] ?: false,
          )
        },
        stats = stats,
        liveStats = liveStats,
        openPositions = positions,
        executionLogs = logs,
        closedTrades = closedTrades,
        pendingFvgOrders = decodePendingFvgOrders(prefs[Keys.PENDING_FVG_ORDERS_JSON]),
        pendingOrders = pendingDecode.orders,
        errorLogs = decodeLogs(prefs[Keys.ERROR_LOGS_JSON]),
        exitCooldownUntilByPair = decodeLongMap(prefs[Keys.BOT_EXIT_COOLDOWN_UNTIL_JSON]),
        lastExitClosedCandleTsByPair = decodeLongMap(prefs[Keys.BOT_LAST_EXIT_CANDLE_TS_JSON]),
        lastSyncedTradeTimeMsByKey = decodeLongMap(prefs[Keys.BOT_LAST_SYNCED_TRADE_TIME_JSON]),
        adoptedExternalTradeIdsByKey = decodeAdoptedExternalTradeIds(prefs[Keys.BOT_ADOPTED_EXTERNAL_TRADE_IDS_JSON]),
        detectedExternalTrades = decodeDetectedExternalTrades(prefs[Keys.BOT_DETECTED_EXTERNAL_TRADES_JSON]),
      ),
      policySnapshots = decodePolicySnapshots(prefs[Keys.POLICY_SNAPSHOTS_JSON]),
      policyAlerts = decodePolicyAlerts(prefs[Keys.POLICY_ALERTS_JSON]),
    )
  }

  suspend fun saveAppSettings(settings: AppSettings) {
    context.quantPulseDataStore.edit { prefs ->
      prefs[Keys.CUSTOM_VPS_URL] = settings.customVpsUrl.trim()
      prefs.remove(Keys.API_TOKEN)
      prefs[Keys.AUTO_SYNC_FEES] = settings.autoSyncFees
      prefs[Keys.MANUAL_FEE_EXCHANGES] = settings.manualFeeExchanges.map { it.id }.toSet()
      prefs[Keys.FEE_SCHEMA_VERSION] = CURRENT_FEE_SCHEMA_VERSION

      val binBuy = settings.customBuyFees[Exchange.BINANCE] ?: settings.customTakerFees[Exchange.BINANCE] ?: Exchange.BINANCE.defaultTakerFeePct
      val binSell = settings.customSellFees[Exchange.BINANCE] ?: settings.customTakerFees[Exchange.BINANCE] ?: Exchange.BINANCE.defaultTakerFeePct
      val htxBuy = settings.customBuyFees[Exchange.HTX] ?: settings.customTakerFees[Exchange.HTX] ?: Exchange.HTX.defaultTakerFeePct
      val htxSell = settings.customSellFees[Exchange.HTX] ?: settings.customTakerFees[Exchange.HTX] ?: Exchange.HTX.defaultTakerFeePct
      val indBuy = settings.customBuyFees[Exchange.INDODAX] ?: settings.customTakerFees[Exchange.INDODAX] ?: 0.2111
      val indSell = settings.customSellFees[Exchange.INDODAX] ?: settings.customTakerFees[Exchange.INDODAX] ?: 0.4211

      prefs[Keys.FEE_BINANCE] = maxOf(binBuy, binSell)
      prefs[Keys.FEE_HTX] = maxOf(htxBuy, htxSell)
      prefs[Keys.FEE_INDODAX] = maxOf(indBuy, indSell)
      prefs[Keys.FEE_BUY_BINANCE] = binBuy
      prefs[Keys.FEE_SELL_BINANCE] = binSell
      prefs[Keys.FEE_BUY_HTX] = htxBuy
      prefs[Keys.FEE_SELL_HTX] = htxSell
      prefs[Keys.FEE_BUY_INDODAX] = indBuy
      prefs[Keys.FEE_SELL_INDODAX] = indSell

      prefs[Keys.FEE_MAKER_BUY_BINANCE] = settings.customMakerBuyFees[Exchange.BINANCE] ?: Exchange.BINANCE.defaultMakerFeePct
      prefs[Keys.FEE_MAKER_SELL_BINANCE] = settings.customMakerSellFees[Exchange.BINANCE] ?: Exchange.BINANCE.defaultMakerFeePct
      prefs[Keys.FEE_MAKER_BUY_HTX] = settings.customMakerBuyFees[Exchange.HTX] ?: Exchange.HTX.defaultMakerFeePct
      prefs[Keys.FEE_MAKER_SELL_HTX] = settings.customMakerSellFees[Exchange.HTX] ?: Exchange.HTX.defaultMakerFeePct
      prefs[Keys.FEE_MAKER_BUY_INDODAX] = settings.customMakerBuyFees[Exchange.INDODAX] ?: 0.1111
      prefs[Keys.FEE_MAKER_SELL_INDODAX] = settings.customMakerSellFees[Exchange.INDODAX] ?: 0.3211

      prefs[Keys.SYNCED_FEES_JSON] = encodeSyncedFees(settings.syncedFeesByExchange)

      val cleanAlert = settings.alertSettings.sanitized()
      prefs[Keys.ALERT_PUSH_ENABLED] = cleanAlert.pushNotificationsEnabled
      prefs[Keys.ALERT_INAPP_SOUND_ENABLED] = cleanAlert.inAppSoundEnabled
      prefs[Keys.ALERT_SOUND_PROFILE] = cleanAlert.soundProfile.id
      prefs[Keys.ALERT_RSI_ENABLED] = cleanAlert.rsiAlertsEnabled
      prefs[Keys.ALERT_RSI_OVERSOLD] = cleanAlert.rsiOversoldThreshold
      prefs[Keys.ALERT_RSI_OVERBOUGHT] = cleanAlert.rsiOverboughtThreshold
      prefs[Keys.ALERT_BREAKOUT_ENABLED] = cleanAlert.breakoutAlertsEnabled
      prefs[Keys.ALERT_BREAKOUT_PCT] = cleanAlert.priceBreakoutPctThreshold
      prefs[Keys.ALERT_COOLDOWN_MINUTES] = cleanAlert.cooldownMinutes
      prefs[Keys.ALERT_MONITOR_ALL_EXCHANGES] = cleanAlert.monitorAllExchanges
      val cleanRr = settings.sanitizedManualRrRatio()
      if (cleanRr != null) {
        prefs[Keys.MANUAL_RR_RATIO] = cleanRr
      } else {
        prefs.remove(Keys.MANUAL_RR_RATIO)
      }
    }
  }

  suspend fun saveManualRrRatio(ratio: Double?) {
    val cleanRr = ratio?.takeIf { it.isFinite() && it in 0.8..10.0 }
    context.quantPulseDataStore.edit { prefs ->
      if (cleanRr != null) {
        prefs[Keys.MANUAL_RR_RATIO] = cleanRr
      } else {
        prefs.remove(Keys.MANUAL_RR_RATIO)
      }
    }
  }

  suspend fun saveBotState(botState: BotState, markWalletConfigured: Boolean = false) {
    context.quantPulseDataStore.edit { prefs ->
      // The comparison runs atomically against the freshest on-disk values inside
      // edit{}: an identical payload leaves prefs untouched and DataStore skips the
      // disk write entirely (no stale in-memory cache involved).
      applyIfChanged(prefs) { candidate ->
        candidate[Keys.BOT_EXECUTION_MODE] = botState.executionMode.id
        candidate[Keys.BOT_RUNNING] = botState.isRunning
        candidate[Keys.BOT_EXCHANGE] = botState.config.targetExchange.id
        candidate[Keys.BOT_PAIRS] = botState.config.activePairs
        candidate[Keys.BOT_STRATEGY] = botState.config.strategy.id
        candidate[Keys.BOT_ENTRY_TF] = botState.config.entryTimeframe.key
        candidate[Keys.BOT_GUARDRAIL] = botState.config.macroGuardrailEnabled
        candidate[Keys.BOT_CAPITAL] = botState.config.orderCapital
        candidate[Keys.BOT_CAPITAL_ALLOC_PCT] = botState.config.capitalAllocationPct
        candidate[Keys.BOT_MAX_POS] = botState.config.maxOpenPositions
        val antiCutloss = botState.config.isProfitOnlyGuardActive
        candidate[Keys.BOT_SL] = botState.config.stopLossPercent
        candidate[Keys.BOT_TP] = botState.config.takeProfitPercent
        candidate[Keys.BOT_TRAILING] = if (antiCutloss) true else botState.config.trailingStopEnabled
        candidate[Keys.BOT_HOLD_UNTIL_PROFIT] = antiCutloss
        candidate[Keys.BOT_NO_LOSS_SELL] = antiCutloss
        candidate[Keys.BOT_GUARD_DEFAULT_MIGRATED] = true
        candidate[Keys.BOT_MAX_DAILY_LOSS] = botState.config.maxDailyLossPercent
        candidate[Keys.BOT_MAX_CONSEC_LOSS] = botState.config.maxConsecutiveLosses
        candidate[Keys.BOT_LOSS_COOLDOWN_MIN] = botState.config.lossCooldownMinutes
        candidate[Keys.BOT_TRAILING_PULLBACK] = botState.config.trailingPullbackPercent
        candidate[Keys.BOT_DCA_TRIGGER_DROP] = botState.config.dcaTriggerDropPct
        candidate[Keys.BOT_AUTO_ALTCOIN_MODE] = botState.config.autoAltcoinMode
        candidate[Keys.BOT_TOP7_RADAR_SYNCED] = botState.config.isTop7RadarSynced

        candidate[Keys.WALLET_USDT_AVAIL] = botState.wallets.usdtAvailable
        candidate[Keys.WALLET_IDR_AVAIL] = botState.wallets.idrAvailable
        candidate[Keys.WALLET_USDT_INIT] = botState.wallets.usdtInitialCapital
        candidate[Keys.WALLET_IDR_INIT] = botState.wallets.idrInitialCapital
        if (markWalletConfigured) {
          candidate[Keys.WALLET_USER_CONFIGURED] = true
        }

        candidate[Keys.STAT_NET_PNL_USDT] = botState.stats.realizedNetPnlUsdt
        candidate[Keys.STAT_NET_PNL_IDR] = botState.stats.realizedNetPnlIdr
        candidate[Keys.STAT_FEES_USDT] = botState.stats.totalFeesTaxesUsdt
        candidate[Keys.STAT_FEES_IDR] = botState.stats.totalFeesTaxesIdr
        candidate[Keys.STAT_TRADES_CLOSED] = botState.stats.totalTradesClosed
        candidate[Keys.STAT_WINS] = botState.stats.totalWins
        candidate[Keys.STRATEGY_STATS_JSON] = encodeStrategyStats(botState.stats.strategyStats)

        candidate[Keys.LIVE_STAT_NET_PNL_USDT] = botState.liveStats.realizedNetPnlUsdt
        candidate[Keys.LIVE_STAT_NET_PNL_IDR] = botState.liveStats.realizedNetPnlIdr
        candidate[Keys.LIVE_STAT_FEES_USDT] = botState.liveStats.totalFeesTaxesUsdt
        candidate[Keys.LIVE_STAT_FEES_IDR] = botState.liveStats.totalFeesTaxesIdr
        candidate[Keys.LIVE_STAT_TRADES_CLOSED] = botState.liveStats.totalTradesClosed
        candidate[Keys.LIVE_STAT_WINS] = botState.liveStats.totalWins
        candidate[Keys.LIVE_STRATEGY_STATS_JSON] = encodeStrategyStats(botState.liveStats.strategyStats)

        candidate[Keys.OPEN_POSITIONS_JSON] = encodePositions(botState.openPositions)
        if (botState.openPositionsCorruptRaw.isBlank()) {
          candidate.remove(Keys.OPEN_POSITIONS_CORRUPT_RAW)
        } else {
          candidate[Keys.OPEN_POSITIONS_CORRUPT_RAW] = botState.openPositionsCorruptRaw
        }
        candidate[Keys.EXECUTION_LOGS_JSON] = encodeLogs(botState.executionLogs)
        candidate[Keys.CLOSED_TRADES_JSON] = encodeClosedTrades(botState.closedTrades)
        candidate[Keys.PENDING_FVG_ORDERS_JSON] = encodePendingFvgOrders(botState.pendingFvgOrders)
        candidate[Keys.PENDING_ORDERS_JSON] = encodePendingOrders(botState.pendingOrders)
        if (botState.pendingOrdersCorruptRaw.isBlank()) {
          candidate.remove(Keys.PENDING_ORDERS_CORRUPT_RAW)
        } else {
          candidate[Keys.PENDING_ORDERS_CORRUPT_RAW] = botState.pendingOrdersCorruptRaw
        }
        candidate[Keys.ERROR_LOGS_JSON] = encodeLogs(botState.errorLogs, maxItems = 200)
        candidate[Keys.BOT_EXIT_COOLDOWN_UNTIL_JSON] = encodeLongMap(botState.exitCooldownUntilByPair)
        candidate[Keys.BOT_LAST_EXIT_CANDLE_TS_JSON] = encodeLongMap(botState.lastExitClosedCandleTsByPair)
        candidate[Keys.BOT_LAST_SYNCED_TRADE_TIME_JSON] = encodeLongMap(botState.lastSyncedTradeTimeMsByKey)
        candidate[Keys.BOT_ADOPTED_EXTERNAL_TRADE_IDS_JSON] =
          encodeAdoptedExternalTradeIds(botState.adoptedExternalTradeIdsByKey)
        candidate[Keys.BOT_DETECTED_EXTERNAL_TRADES_JSON] =
          encodeDetectedExternalTrades(botState.detectedExternalTrades)
      }
    }
  }

  suspend fun savePolicyState(
    snapshots: Map<Exchange, ExchangePolicySnapshot>,
    alerts: List<ExchangePolicyAlert>,
  ) {
    context.quantPulseDataStore.edit { prefs ->
      prefs[Keys.POLICY_SNAPSHOTS_JSON] = encodePolicySnapshots(snapshots)
      prefs[Keys.POLICY_ALERTS_JSON] = encodePolicyAlerts(alerts)
    }
  }

  private fun encodeStrategyStats(map: Map<ScalpingStrategy, StrategyPerformanceStats>): String {
    val obj = JSONObject()
    ScalpingStrategy.entries.forEach { strategy ->
      val s = map[strategy] ?: StrategyPerformanceStats()
      obj.put(
        strategy.id,
        JSONObject().apply {
          put("tradesCount", s.tradesCount)
          put("winsCount", s.winsCount)
          put("netPnlUsdt", s.netPnlUsdt)
          put("netPnlIdr", s.netPnlIdr)
        },
      )
    }
    return obj.toString()
  }

  private fun decodeStrategyStats(raw: String?): Map<ScalpingStrategy, StrategyPerformanceStats> {
    val base = ScalpingStrategy.entries.associateWith { StrategyPerformanceStats() }.toMutableMap()
    if (raw.isNullOrBlank()) return base
    return try {
      val obj = JSONObject(raw)
      ScalpingStrategy.entries.forEach { strategy ->
        val sObj = obj.optJSONObject(strategy.id)
        if (sObj != null) {
          base[strategy] = StrategyPerformanceStats(
            tradesCount = sObj.optInt("tradesCount", 0),
            winsCount = sObj.optInt("winsCount", 0),
            netPnlUsdt = sObj.optDouble("netPnlUsdt", 0.0),
            netPnlIdr = sObj.optDouble("netPnlIdr", 0.0),
          )
        }
      }
      base
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      base
    }
  }

  private fun encodePendingOrders(list: List<PendingOrder>): String {
    val arr = JSONArray()
    list.forEach { o ->
      arr.put(
        JSONObject().apply {
          put("clientOrderId", o.clientOrderId)
          put("exchange", o.exchange.id)
          put("pair", o.pair)
          put("side", o.side)
          put("createdAtMillis", o.createdAtMillis)
          put("sentQuoteAmount", o.sentQuoteAmount)
          put("sentCoinQty", o.sentCoinQty)
          put("limitPrice", o.limitPrice)
          put("makerLevel", o.makerLevel)
          put("positionId", o.positionId ?: JSONObject.NULL)
          put("status", o.status.name)
          put("lastMessage", o.lastMessage)
          put("alreadyBooked", o.alreadyBooked)
          put("isMaker", o.isMaker)
          put("filledCoinQty", o.filledCoinQty)
          put("filledQuoteAmount", o.filledQuoteAmount)
          put("adoptedQty", o.adoptedQty)
          put("notFoundConfirmations", o.notFoundConfirmations)
          put("lastNotFoundAtMillis", o.lastNotFoundAtMillis)
        },
      )
    }
    return arr.toString()
  }

  internal fun decodePendingOrders(raw: String?): PendingOrdersDecodeResult {
    if (raw.isNullOrBlank()) return PendingOrdersDecodeResult(emptyList(), emptyList(), false)
    val arr = try {
      JSONArray(raw)
    } catch (err: Exception) {
      LOG.log(java.util.logging.Level.WARNING, "Pending orders JSON is corrupt", err)
      return PendingOrdersDecodeResult(emptyList(), listOf(raw), parseFailed = true)
    }
    val orders = mutableListOf<PendingOrder>()
    val corrupt = mutableListOf<String>()
    for (i in 0 until arr.length()) {
      val o = arr.optJSONObject(i)
      if (o == null) {
        corrupt += arr.optString(i)
        continue
      }
      val clientOrderId = o.optString("clientOrderId").takeIf { it.isNotBlank() }
      val exchange = Exchange.entries.firstOrNull {
        it.id.equals(o.optString("exchange"), ignoreCase = true)
      }
      val pair = o.optString("pair").takeIf { it.contains("/") }
      if (clientOrderId == null || exchange == null || pair == null) {
        // Preserve unknown/broken entries instead of dropping them.
        corrupt += o.toString()
        continue
      }
      orders += PendingOrder(
        clientOrderId = clientOrderId,
        exchange = exchange,
        pair = pair,
        side = o.optString("side", "BUY").uppercase(),
        createdAtMillis = o.optLong("createdAtMillis", 0L).coerceAtLeast(0L),
        sentQuoteAmount = o.optDouble("sentQuoteAmount", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        sentCoinQty = o.optDouble("sentCoinQty", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        limitPrice = o.optDouble("limitPrice", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        makerLevel = o.optInt("makerLevel", -1),
        positionId = o.optString("positionId").takeIf { it.isNotBlank() && it != "null" },
        status = PendingOrderStatus.entries.firstOrNull {
          it.name.equals(o.optString("status"), ignoreCase = true)
        } ?: PendingOrderStatus.PENDING_RECONCILE,
        lastMessage = o.optString("lastMessage"),
        alreadyBooked = o.optBoolean("alreadyBooked", false),
        isMaker = o.optBoolean("isMaker", false),
        filledCoinQty = o.optDouble("filledCoinQty", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        filledQuoteAmount = o.optDouble("filledQuoteAmount", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        adoptedQty = o.optDouble("adoptedQty", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
        notFoundConfirmations = o.optInt("notFoundConfirmations", 0).coerceAtLeast(0),
        lastNotFoundAtMillis = o.optLong("lastNotFoundAtMillis", 0L).coerceAtLeast(0L),
      )
    }
    return PendingOrdersDecodeResult(orders, corrupt, parseFailed = false)
  }

  private fun encodePendingFvgOrders(list: List<PendingFvgLimitOrder>): String {
    val arr = JSONArray()
    list.forEach { o ->
      arr.put(
        JSONObject().apply {
          put("id", o.id)
          put("exchangeId", o.exchangeId)
          put("pair", o.pair)
          put("strategyId", o.strategyId)
          put("limitEntryPrice", o.limitEntryPrice)
          put("fvgLowEdge", o.fvgLowEdge)
          put("fvgHighEdge", o.fvgHighEdge)
          put("createdClosedCandleTs", o.createdClosedCandleTs)
          put("maxTtlCandles", o.maxTtlCandles)
          put("remainingCandles", o.remainingCandles)
          put("potentialScore", o.potentialScore)
          put("mssHeadline", o.mssHeadline)
        },
      )
    }
    return arr.toString()
  }

  private fun decodePendingFvgOrders(raw: String?): List<PendingFvgLimitOrder> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
          val exchangeId = o.optString("exchangeId").takeIf { it.isNotBlank() } ?: continue
          val pair = o.optString("pair").takeIf { it.contains("/") } ?: continue
          add(
            PendingFvgLimitOrder(
              id = id,
              exchangeId = exchangeId,
              pair = pair,
              strategyId = o.optString("strategyId"),
              limitEntryPrice = o.optDouble("limitEntryPrice", 0.0),
              fvgLowEdge = o.optDouble("fvgLowEdge", 0.0),
              fvgHighEdge = o.optDouble("fvgHighEdge", 0.0),
              createdClosedCandleTs = o.optLong("createdClosedCandleTs", 0L),
              maxTtlCandles = o.optInt("maxTtlCandles", 6),
              remainingCandles = o.optInt("remainingCandles", 6),
              potentialScore = o.optInt("potentialScore", 0),
              mssHeadline = o.optString("mssHeadline"),
            ),
          )
        }
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      emptyList()
    }
  }

  private fun encodePositions(list: List<OpenPosition>): String {
    val arr = JSONArray()
    list.forEach { p ->
      arr.put(
        JSONObject().apply {
          put("id", p.id)
          put("exchange", p.exchange.id)
          put("pair", p.pair)
          put("strategy", p.strategy.id)
          put("side", p.side)
          put("entryPrice", p.entryPrice)
          put("currentPrice", p.currentPrice)
          put("highestPriceSeen", p.highestPriceSeen)
          put("breakEvenPrice", p.breakEvenPrice)
          put("capitalAllocated", p.capitalAllocated)
          put("acquiredCoinQty", p.acquiredCoinQty)
          put("entryFeeAndTaxPaid", p.entryFeeAndTaxPaid)
          put("roundTripFeeTaxPct", p.roundTripFeeTaxPct)
          put("unrealizedNetPnlPercent", p.unrealizedNetPnlPercent)
          put("unrealizedNetPnlValue", p.unrealizedNetPnlValue)
          put("openedAtLabel", p.openedAtLabel)
          put("openedAtMillis", p.openedAtMillis)
          put("isLiveOrder", p.isLiveOrder)
          put("breakevenLocked", p.breakevenLocked)
          put("dynamicStopLossPrice", p.dynamicStopLossPrice)
          put("minProfitableExitPrice", p.minProfitableExitPrice)
          put("activeTranches", p.activeTranches)
          put("maxTranches", p.maxTranches)
          put("trancheCapitalPctUsed", p.trancheCapitalPctUsed)
          put("lastSafetyOrderAtMillis", p.lastSafetyOrderAtMillis)
          put("lastSafetyOrderClientOrderId", p.lastSafetyOrderClientOrderId)
          put("recoveryModeActive", p.recoveryModeActive)
          put("sellBlockedCount", p.sellBlockedCount)
          put("lastSellGateStatus", p.lastSellGateStatus)
          put("peakPriceSinceBep", p.peakPriceSinceBep)
          put("bestBidPrice", p.bestBidPrice)
          put("bestAskPrice", p.bestAskPrice)
          put("emergencyCrashBreakerEnabled", p.emergencyCrashBreakerEnabled)
          put("lastEntryPrice", p.lastEntryPrice)
          put("sellFailureCount", p.sellFailureCount)
          put("lastSellFailureAtMillis", p.lastSellFailureAtMillis)
          put("nextSellRetryAtMillis", p.nextSellRetryAtMillis)
          put("sellRetryExhausted", p.sellRetryExhausted)
          put("lastSellError", p.lastSellError)
          put("qtyMismatch", p.qtyMismatch)
          put("sourceOrderId", p.sourceOrderId)
          put("clientOrderId", p.clientOrderId)
          put("tradeSource", p.source.name)
        },
      )
    }
    return arr.toString()
  }

  internal fun decodePositions(raw: String?): List<OpenPosition> =
    decodePositionsDetailed(raw).positions

  internal fun decodePositionsDetailed(raw: String?): PositionsDecodeResult {
    if (raw.isNullOrBlank()) return PositionsDecodeResult(emptyList(), emptyList(), false)
    val arr = try {
      JSONArray(raw)
    } catch (err: Exception) {
      StructuredLogger.log(
        StructuredLogger.Event.POSITION_DECODE,
        StructuredLogger.newCorrelationId(),
        mapOf("reason" to "positions_json_corrupt", "detail" to (err.message ?: "parse")),
      )
      LOG.log(java.util.logging.Level.WARNING, "Positions JSON is corrupt", err)
      return PositionsDecodeResult(emptyList(), listOf(raw), parseFailed = true)
    }
    val positions = mutableListOf<OpenPosition>()
    val corrupt = mutableListOf<String>()
    for (i in 0 until arr.length()) {
      val obj = arr.optJSONObject(i)
      val side = obj?.optString("side", "LONG").orEmpty()
      // I-7: legacy SHORT is ignored, not treated as a corrupt Spot record.
      if (obj != null && side.equals("SHORT", ignoreCase = true)) continue
      val decoded = try {
        decodeOnePosition(obj, i)
      } catch (err: Exception) {
        StructuredLogger.log(
          StructuredLogger.Event.POSITION_DECODE,
          StructuredLogger.newCorrelationId(),
          mapOf(
            "reason" to "positions_item_corrupt",
            "index" to i,
            "detail" to (err.message ?: "parse"),
          ),
        )
        LOG.log(java.util.logging.Level.WARNING, "Corrupt position item quarantined at index $i", err)
        null
      }
      if (decoded != null) {
        positions += decoded
      } else {
        val rawItem = obj?.toString() ?: arr.opt(i)?.toString() ?: "null"
        corrupt += rawItem
        StructuredLogger.log(
          StructuredLogger.Event.POSITION_DECODE,
          StructuredLogger.newCorrelationId(),
          mapOf(
            "reason" to "positions_item_quarantined",
            "index" to i,
            "detail" to "raw_preserved",
          ),
        )
      }
    }
    return PositionsDecodeResult(positions, corrupt, parseFailed = false)
  }

  /** Test/recovery seam: persist raw positions JSON so quarantine decode can run on load. */
  internal suspend fun replaceOpenPositionsJson(raw: String) {
    context.quantPulseDataStore.edit { prefs ->
      prefs[Keys.OPEN_POSITIONS_JSON] = raw
    }
  }

  private fun decodeOnePosition(o: JSONObject?, index: Int): OpenPosition? {
    if (o == null) {
      StructuredLogger.log(
        StructuredLogger.Event.POSITION_DECODE,
        StructuredLogger.newCorrelationId(),
        mapOf("reason" to "positions_item_corrupt", "index" to index, "detail" to "not_an_object"),
      )
      return null
    }
    val side = o.optString("side", "LONG")
    // I-7 migration (single decode boundary): a legacy leveraged SHORT record from the
    // pre-Spot-only era is not a Spot holding. Ignore it here so it can never trigger an
    // automatic real Spot sell.
    if (side.equals("SHORT", ignoreCase = true)) return null
    val id = o.optString("id").takeIf { it.isNotBlank() }
    val exchange = Exchange.entries.firstOrNull {
      it.id.equals(o.optString("exchange"), ignoreCase = true)
    }
    val pair = o.optString("pair").takeIf { it.contains("/") }
    val entryPrice = o.optDouble("entryPrice", 0.0).takeIf { it.isFinite() && it > 0.0 }
    val capitalAllocated = o.optDouble("capitalAllocated", 0.0).takeIf { it.isFinite() && it > 0.0 }
    val acquiredCoinQty = o.optDouble("acquiredCoinQty", 0.0).takeIf { it.isFinite() && it > 0.0 }
    if (id == null || exchange == null || pair == null || entryPrice == null ||
      capitalAllocated == null || acquiredCoinQty == null
    ) {
      StructuredLogger.log(
        StructuredLogger.Event.POSITION_DECODE,
        StructuredLogger.newCorrelationId(),
        mapOf("reason" to "positions_item_corrupt", "index" to index, "detail" to "missing_required_fields"),
      )
      return null
    }
    val currentPrice = o.optDouble("currentPrice", entryPrice).takeIf { it.isFinite() && it > 0.0 } ?: entryPrice
    val breakEvenPrice = o.optDouble("breakEvenPrice", entryPrice).takeIf { it.isFinite() && it > 0.0 } ?: entryPrice
    val rawHighest = o.optDouble("highestPriceSeen", entryPrice).takeIf { it.isFinite() && it > 0.0 } ?: entryPrice
    val highestSeen = rawHighest.coerceAtLeast(entryPrice)
    val dynSl = o.optDouble("dynamicStopLossPrice", 0.0)
      .takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val minExit = o.optDouble("minProfitableExitPrice", breakEvenPrice)
      .takeIf { it.isFinite() && it > 0.0 } ?: breakEvenPrice
    return OpenPosition(
      id = id,
      exchange = exchange,
      pair = pair,
      strategy = ScalpingStrategy.fromId(o.optString("strategy")),
      side = side,
      entryPrice = entryPrice,
      currentPrice = currentPrice,
      highestPriceSeen = highestSeen,
      breakEvenPrice = breakEvenPrice,
      capitalAllocated = capitalAllocated,
      acquiredCoinQty = acquiredCoinQty,
      entryFeeAndTaxPaid = o.optDouble("entryFeeAndTaxPaid", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
      roundTripFeeTaxPct = o.optDouble("roundTripFeeTaxPct", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
      unrealizedNetPnlPercent = o.optDouble("unrealizedNetPnlPercent", 0.0).takeIf { it.isFinite() } ?: 0.0,
      unrealizedNetPnlValue = o.optDouble("unrealizedNetPnlValue", 0.0).takeIf { it.isFinite() } ?: 0.0,
      openedAtLabel = o.optString("openedAtLabel", ""),
      openedAtMillis = o.optLong("openedAtMillis", 0L).coerceAtLeast(0L),
      isLiveOrder = o.optBoolean("isLiveOrder", false),
      breakevenLocked = o.optBoolean("breakevenLocked", false),
      dynamicStopLossPrice = dynSl,
      minProfitableExitPrice = minExit,
      activeTranches = o.optInt("activeTranches", 1).coerceIn(1, 4),
      maxTranches = o.optInt("maxTranches", 4).coerceAtLeast(1),
      trancheCapitalPctUsed = o.optInt("trancheCapitalPctUsed", 20).coerceIn(20, 100),
      lastSafetyOrderAtMillis = o.optLong("lastSafetyOrderAtMillis", 0L).coerceAtLeast(0L),
      lastSafetyOrderClientOrderId = o.optString("lastSafetyOrderClientOrderId", ""),
      recoveryModeActive = o.optBoolean("recoveryModeActive", false),
      sellBlockedCount = o.optInt("sellBlockedCount", 0).coerceAtLeast(0),
      lastSellGateStatus = o.optString("lastSellGateStatus", "ARMED"),
      peakPriceSinceBep = o.optDouble("peakPriceSinceBep", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
      bestBidPrice = o.optDouble("bestBidPrice", currentPrice).takeIf { it.isFinite() && it > 0.0 } ?: currentPrice,
      bestAskPrice = o.optDouble("bestAskPrice", currentPrice).takeIf { it.isFinite() && it > 0.0 } ?: currentPrice,
      lastEntryPrice = o.optDouble("lastEntryPrice", entryPrice).takeIf { it.isFinite() && it > 0.0 } ?: entryPrice,
      sellFailureCount = o.optInt("sellFailureCount", 0).coerceAtLeast(0),
      lastSellFailureAtMillis = o.optLong("lastSellFailureAtMillis", 0L).coerceAtLeast(0L),
      nextSellRetryAtMillis = o.optLong("nextSellRetryAtMillis", 0L).coerceAtLeast(0L),
      sellRetryExhausted = o.optBoolean("sellRetryExhausted", false),
      lastSellError = o.optString("lastSellError", ""),
      qtyMismatch = o.optBoolean("qtyMismatch", false),
      sourceOrderId = o.optString("sourceOrderId", ""),
      clientOrderId = o.optString("clientOrderId", ""),
      source = runCatching { TradeSource.valueOf(o.optString("tradeSource", "")) }
        .getOrDefault(TradeSource.BOT_AUTO),
    )
  }

  private fun encodeLogs(list: List<ExecutionLog>, maxItems: Int = 40): String {
    val arr = JSONArray()
    list.take(maxItems.coerceAtLeast(0)).forEach { l ->
      arr.put(
        JSONObject().apply {
          put("id", l.id)
          put("timestamp", l.timestamp)
          put("exchange", l.exchange.id)
          put("pair", l.pair)
          put("action", l.action)
          put("detailId", l.detailId)
          put("feeAmount", l.feeAmount)
          put("taxAmount", l.taxAmount)
          put("price", l.price)
          put("status", l.status.name)
          put("isLiveOrder", l.isLiveOrder)
        },
      )
    }
    return arr.toString()
  }

  private fun decodeLogs(raw: String?): List<ExecutionLog> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.getJSONObject(i)
          add(
            ExecutionLog(
              id = o.getString("id"),
              timestamp = o.getString("timestamp"),
              exchange = Exchange.fromId(o.getString("exchange")),
              pair = o.getString("pair"),
              action = o.getString("action"),
              detailId = o.getString("detailId"),
              feeAmount = o.optDouble("feeAmount", 0.0),
              taxAmount = o.optDouble("taxAmount", 0.0),
              price = o.optDouble("price", 0.0),
              status = LogStatus.entries.firstOrNull { it.name == o.optString("status") } ?: LogStatus.SUCCESS,
              isLiveOrder = o.optBoolean("isLiveOrder", false),
            ),
          )
        }
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      emptyList()
    }
  }

  private fun encodeClosedTrades(list: List<ClosedTradeRecord>): String {
    val arr = JSONArray()
    list.take(150).forEach { t ->
      arr.put(
        JSONObject().apply {
          put("id", t.id)
          put("exchange", t.exchange.id)
          put("pair", t.pair)
          put("strategy", t.strategy.id)
          put("entryPrice", t.entryPrice)
          put("exitPrice", t.exitPrice)
          put("coinQty", t.coinQty)
          put("capitalAllocated", t.capitalAllocated)
          put("grossProceeds", t.grossProceeds)
          put("entryFeeTax", t.entryFeeTax)
          put("exitFeeTax", t.exitFeeTax)
          put("totalFeeTax", t.totalFeeTax)
          put("grossPnlValue", t.grossPnlValue)
          put("netPnlValue", t.netPnlValue)
          put("netPnlPct", t.netPnlPct)
          put("exitReason", t.exitReason)
          put("openedAtLabel", t.openedAtLabel)
          put("openedAtMillis", t.openedAtMillis)
          put("closedAtLabel", t.closedAtLabel)
          put("closedAtMillis", t.closedAtMillis)
          put("isLiveOrder", t.isLiveOrder)
          put("quoteCurrency", t.quoteCurrency)
          put("orderId", t.orderId)
          put("clientOrderId", t.clientOrderId)
          put("isPartialSell", t.isPartialSell)
          put("parentPositionId", t.parentPositionId)
          put("buyTradingFee", t.buyTradingFee)
          put("sellTradingFee", t.sellTradingFee)
          put("taxAmount", t.taxAmount)
        },
      )
    }
    return arr.toString()
  }

  internal fun decodeClosedTrades(raw: String?): List<ClosedTradeRecord> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.getJSONObject(i)
          val ex = Exchange.fromId(o.getString("exchange"))
          val pair = o.getString("pair")
          val entryPrice = o.optDouble("entryPrice", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: continue
          val exitPrice = o.optDouble("exitPrice", 0.0).takeIf { it.isFinite() && it > 0.0 } ?: continue
          val coinQty = o.optDouble("coinQty", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: continue
          val capitalAllocated = o.optDouble("capitalAllocated", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: continue
          val grossProceeds = o.optDouble("grossProceeds", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
          val netPnlValue = o.optDouble("netPnlValue", 0.0).takeIf { it.isFinite() } ?: 0.0
          add(
            ClosedTradeRecord(
              id = o.getString("id"),
              exchange = ex,
              pair = pair,
              strategy = ScalpingStrategy.fromId(o.optString("strategy")),
              entryPrice = entryPrice,
              exitPrice = exitPrice,
              coinQty = coinQty,
              capitalAllocated = capitalAllocated,
              grossProceeds = grossProceeds,
              entryFeeTax = o.optDouble("entryFeeTax", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
              exitFeeTax = o.optDouble("exitFeeTax", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
              totalFeeTax = o.optDouble("totalFeeTax", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
              grossPnlValue = o.optDouble("grossPnlValue", 0.0).takeIf { it.isFinite() } ?: 0.0,
              netPnlValue = netPnlValue,
              netPnlPct = o.optDouble("netPnlPct", 0.0).takeIf { it.isFinite() } ?: 0.0,
              exitReason = o.optString("exitReason", "CLOSED"),
              openedAtLabel = o.optString("openedAtLabel", ""),
              openedAtMillis = o.optLong("openedAtMillis", 0L).coerceAtLeast(0L),
              closedAtLabel = o.optString("closedAtLabel", ""),
              closedAtMillis = o.optLong("closedAtMillis", 0L),
              isLiveOrder = o.optBoolean("isLiveOrder", false),
              quoteCurrency = o.optString("quoteCurrency", ex.quoteCurrencyForPair(pair)),
              orderId = o.optString("orderId", ""),
              clientOrderId = o.optString("clientOrderId", ""),
              isPartialSell = o.optBoolean("isPartialSell", false),
              parentPositionId = o.optString("parentPositionId", ""),
              buyTradingFee = o.optDouble("buyTradingFee", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
              sellTradingFee = o.optDouble("sellTradingFee", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
              taxAmount = o.optDouble("taxAmount", 0.0).takeIf { it.isFinite() && it >= 0.0 } ?: 0.0,
            ),
          )
        }
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      emptyList()
    }
  }

  private fun encodeSyncedFees(map: Map<Exchange, SyncedExchangeFeeSchedule>): String {
    val obj = JSONObject()
    map.forEach { (exchange, s) ->
      obj.put(
        exchange.id,
        JSONObject().apply {
          put("takerBuyFeePct", s.takerBuyFeePct)
          put("takerSellFeePct", s.takerSellFeePct)
          put("makerBuyFeePct", s.makerBuyFeePct)
          put("makerSellFeePct", s.makerSellFeePct)
          put("buyTaxPct", s.buyTaxPct)
          put("sellTaxPct", s.sellTaxPct)
          put("buyBourseFeePct", s.buyBourseFeePct)
          put("sellBourseFeePct", s.sellBourseFeePct)
          put("sourceLabel", s.sourceLabel)
          put("syncedPair", s.syncedPair)
          put("isLiveApiSynced", s.isLiveApiSynced)
          put("lastUpdatedMillis", s.lastUpdatedMillis)
        },
      )
    }
    return obj.toString()
  }

  private fun decodeSyncedFees(raw: String?): Map<Exchange, SyncedExchangeFeeSchedule> {
    if (raw.isNullOrBlank()) return emptyMap()
    return try {
      val obj = JSONObject(raw)
      buildMap {
        Exchange.entries.forEach { ex ->
          val item = obj.optJSONObject(ex.id)
          if (item != null) {
            put(
              ex,
              SyncedExchangeFeeSchedule(
                exchange = ex,
                takerBuyFeePct = item.optDouble("takerBuyFeePct", ex.defaultTakerFeePct),
                takerSellFeePct = item.optDouble("takerSellFeePct", ex.defaultTakerFeePct),
                makerBuyFeePct = item.optDouble("makerBuyFeePct", ex.defaultMakerFeePct),
                makerSellFeePct = item.optDouble("makerSellFeePct", ex.defaultMakerFeePct),
                buyTaxPct = item.optDouble("buyTaxPct", ex.buyVatPct),
                sellTaxPct = item.optDouble("sellTaxPct", ex.sellIncomeTaxPct),
                buyBourseFeePct = item.optDouble("buyBourseFeePct", ex.defaultBourseFeePct),
                sellBourseFeePct = item.optDouble("sellBourseFeePct", ex.defaultBourseFeePct),
                sourceLabel = item.optString("sourceLabel", "Standar ${ex.displayName}"),
                syncedPair = item.optString("syncedPair", ""),
                isLiveApiSynced = item.optBoolean("isLiveApiSynced", false),
                lastUpdatedMillis = item.optLong("lastUpdatedMillis", 0L),
              ),
            )
          }
        }
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      emptyMap()
    }
  }

  private fun encodePolicySnapshots(map: Map<Exchange, ExchangePolicySnapshot>): String {
    val obj = JSONObject()
    map.forEach { (ex, s) ->
      obj.put(
        ex.id,
        JSONObject().apply {
          put("pair", s.pair)
          put("pairStatus", s.pairStatus)
          put("isSpotTradingAllowed", s.isSpotTradingAllowed)
          put("isSuspendedOrMaintenance", s.isSuspendedOrMaintenance)
          put("minOrderQuote", s.minOrderQuote)
          put("minOrderCoin", s.minOrderCoin)
          put("takerBuyFeePct", s.takerBuyFeePct)
          put("takerSellFeePct", s.takerSellFeePct)
          put("makerBuyFeePct", s.makerBuyFeePct)
          put("makerSellFeePct", s.makerSellFeePct)
          put("listedPairsCount", s.listedPairsCount)
          put("latestAnnouncementId", s.latestAnnouncementId)
          put("latestAnnouncementTitle", s.latestAnnouncementTitle)
          put("latestAnnouncementUrl", s.latestAnnouncementUrl)
          put("checkedAtMillis", s.checkedAtMillis)
        },
      )
    }
    return obj.toString()
  }

  private fun decodePolicySnapshots(raw: String?): Map<Exchange, ExchangePolicySnapshot> {
    if (raw.isNullOrBlank()) return emptyMap()
    return try {
      val obj = JSONObject(raw)
      buildMap {
        Exchange.entries.forEach { ex ->
          val item = obj.optJSONObject(ex.id)
          if (item != null) {
            put(
              ex,
              ExchangePolicySnapshot(
                exchange = ex,
                pair = item.optString("pair", ex.pairs.first()),
                pairStatus = item.optString("pairStatus", "ONLINE"),
                isSpotTradingAllowed = item.optBoolean("isSpotTradingAllowed", true),
                isSuspendedOrMaintenance = item.optBoolean("isSuspendedOrMaintenance", false),
                minOrderQuote = item.optDouble("minOrderQuote", 0.0),
                minOrderCoin = item.optDouble("minOrderCoin", 0.0),
                takerBuyFeePct = item.optDouble("takerBuyFeePct", ex.defaultTakerFeePct),
                takerSellFeePct = item.optDouble("takerSellFeePct", ex.defaultTakerFeePct),
                makerBuyFeePct = item.optDouble("makerBuyFeePct", ex.defaultMakerFeePct),
                makerSellFeePct = item.optDouble("makerSellFeePct", ex.defaultMakerFeePct),
                listedPairsCount = item.optInt("listedPairsCount", 0),
                latestAnnouncementId = item.optString("latestAnnouncementId", ""),
                latestAnnouncementTitle = item.optString("latestAnnouncementTitle", ""),
                latestAnnouncementUrl = item.optString("latestAnnouncementUrl", ""),
                checkedAtMillis = item.optLong("checkedAtMillis", 0L),
              ),
            )
          }
        }
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      emptyMap()
    }
  }

  private fun encodePolicyAlerts(alerts: List<ExchangePolicyAlert>): String {
    val arr = JSONArray()
    alerts.take(30).forEach { a ->
      arr.put(
        JSONObject().apply {
          put("id", a.id)
          put("exchange", a.exchange.id)
          put("pair", a.pair)
          put("category", a.category.name)
          put("severity", a.severity.name)
          put("titleId", a.titleId)
          put("detailId", a.detailId)
          put("previousValue", a.previousValue)
          put("newValue", a.newValue)
          put("detectedAtMillis", a.detectedAtMillis)
          put("sourceUrl", a.sourceUrl)
          put("isRead", a.isRead)
        },
      )
    }
    return arr.toString()
  }

  private fun decodePolicyAlerts(raw: String?): List<ExchangePolicyAlert> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.getJSONObject(i)
          add(
            ExchangePolicyAlert(
              id = o.getString("id"),
              exchange = Exchange.fromId(o.getString("exchange")),
              pair = o.optString("pair", ""),
              category = PolicyChangeCategory.entries.firstOrNull { it.name == o.optString("category") }
                ?: PolicyChangeCategory.OFFICIAL_ANNOUNCEMENT,
              severity = PolicyAlertSeverity.entries.firstOrNull { it.name == o.optString("severity") }
                ?: PolicyAlertSeverity.INFO,
              titleId = o.getString("titleId"),
              detailId = o.getString("detailId"),
              previousValue = o.optString("previousValue", ""),
              newValue = o.optString("newValue", ""),
              detectedAtMillis = o.optLong("detectedAtMillis", 0L),
              sourceUrl = o.optString("sourceUrl", ""),
              isRead = o.optBoolean("isRead", false),
            ),
          )
        }
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      emptyList()
    }
  }

  private fun encodeAdoptedExternalTradeIds(map: Map<String, List<String>>): String {
    val obj = JSONObject()
    map.forEach { (key, ids) ->
      if (key.isBlank()) return@forEach
      val capped = ExternalTradeHistorySync.capNewestIds(ids)
      val arr = JSONArray()
      capped.forEach { arr.put(it) }
      obj.put(key, arr)
    }
    return obj.toString()
  }

  private fun decodeAdoptedExternalTradeIds(raw: String?): Map<String, List<String>> {
    if (raw.isNullOrBlank()) return emptyMap()
    return try {
      val obj = JSONObject(raw)
      buildMap {
        val keys = obj.keys()
        while (keys.hasNext()) {
          val key = keys.next()
          val arr = obj.optJSONArray(key) ?: continue
          val ids = buildList {
            for (i in 0 until arr.length()) {
              val id = arr.optString(i).trim()
              if (id.isNotEmpty()) add(id)
            }
          }
          if (key.isNotBlank()) put(key, ExternalTradeHistorySync.capNewestIds(ids))
        }
      }
    } catch (err: Exception) {
      LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      emptyMap()
    }
  }

  private fun encodeDetectedExternalTrades(list: List<ExternalTradeRecord>): String {
    val arr = JSONArray()
    list.take(500).forEach { trade ->
      arr.put(
        JSONObject().apply {
          put("exchange", trade.exchange.id)
          put("pair", trade.pair)
          put("side", trade.side)
          put("price", trade.price.toPlainString())
          put("grossBaseQty", trade.grossBaseQty.toPlainString())
          put("netBaseQty", trade.netBaseQty.toPlainString())
          put("feeBase", trade.feeBase.toPlainString())
          put("feeQuote", trade.feeQuote.toPlainString())
          put("feeCurrency", trade.feeCurrency)
          put("timestampMs", trade.timestampMs)
          put("orderId", trade.orderId)
          put("tradeId", trade.tradeId)
          put("source", trade.source.name)
        },
      )
    }
    return arr.toString()
  }

  private fun decodeDetectedExternalTrades(raw: String?): List<ExternalTradeRecord> {
    if (raw.isNullOrBlank()) return emptyList()
    return try {
      val arr = JSONArray(raw)
      buildList {
        for (i in 0 until arr.length()) {
          val o = arr.optJSONObject(i) ?: continue
          val ts = o.optLong("timestampMs", 0L)
          if (ts <= 0L) continue
          val price = o.optString("price").toBigDecimalOrNull() ?: continue
          val gross = o.optString("grossBaseQty").toBigDecimalOrNull() ?: continue
          val net = o.optString("netBaseQty").toBigDecimalOrNull() ?: gross
          add(
            ExternalTradeRecord(
              exchange = Exchange.fromId(o.optString("exchange")),
              pair = o.optString("pair"),
              side = o.optString("side").ifBlank { "BUY" },
              price = price,
              grossBaseQty = gross,
              netBaseQty = net,
              feeBase = o.optString("feeBase").toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO,
              feeQuote = o.optString("feeQuote").toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO,
              feeCurrency = o.optString("feeCurrency"),
              timestampMs = ts,
              orderId = o.optString("orderId"),
              tradeId = o.optString("tradeId"),
              source = runCatching { TradeSource.valueOf(o.optString("source")) }
                .getOrDefault(TradeSource.EXTERNAL_EXCHANGE),
            ),
          )
        }
      }
    } catch (err: Exception) {
      LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      emptyList()
    }
  }

  private fun encodeLongMap(map: Map<String, Long>): String {
    val obj = JSONObject()
    map.forEach { (k, v) -> if (k.isNotBlank() && v > 0L) obj.put(k, v) }
    return obj.toString()
  }

  private fun decodeLongMap(raw: String?): Map<String, Long> {
    if (raw.isNullOrBlank()) return emptyMap()
    return try {
      val obj = JSONObject(raw)
      buildMap {
        val keys = obj.keys()
        while (keys.hasNext()) {
          val k = keys.next()
          val v = obj.optLong(k, 0L)
          if (k.isNotBlank() && v > 0L) put(k, v)
        }
      }
    } catch (err: Exception) { LOG.log(java.util.logging.Level.WARNING, "Settings decode fallback", err)
      emptyMap()
    }
  }

  suspend fun loadDailyDrawdownBreaker(): DailyDrawdownBreaker.BreakerState {
    val prefs = context.quantPulseDataStore.data.first()
    return DailyDrawdownBreaker.BreakerState(
      dayKey = prefs[Keys.DD_BREAKER_DAY_KEY].orEmpty(),
      startEquity = prefs[Keys.DD_BREAKER_START_EQUITY] ?: 0.0,
      currentEquity = prefs[Keys.DD_BREAKER_CURRENT_EQUITY] ?: 0.0,
      drawdownPct = prefs[Keys.DD_BREAKER_DRAWDOWN_PCT] ?: 0.0,
      thresholdPct = prefs[Keys.DD_BREAKER_THRESHOLD_PCT] ?: DailyDrawdownBreaker.DEFAULT_THRESHOLD_PCT,
      tripped = prefs[Keys.DD_BREAKER_TRIPPED] ?: false,
      updatedAtMillis = prefs[Keys.DD_BREAKER_UPDATED_AT] ?: 0L,
    ).sanitized()
  }

  suspend fun saveDailyDrawdownBreaker(state: DailyDrawdownBreaker.BreakerState) {
    val clean = state.sanitized()
    context.quantPulseDataStore.edit { prefs ->
      applyIfChanged(prefs) { candidate ->
        candidate[Keys.DD_BREAKER_DAY_KEY] = clean.dayKey
        candidate[Keys.DD_BREAKER_START_EQUITY] = clean.startEquity
        candidate[Keys.DD_BREAKER_CURRENT_EQUITY] = clean.currentEquity
        candidate[Keys.DD_BREAKER_DRAWDOWN_PCT] = clean.drawdownPct
        candidate[Keys.DD_BREAKER_THRESHOLD_PCT] = clean.thresholdPct
        candidate[Keys.DD_BREAKER_TRIPPED] = clean.tripped
        candidate[Keys.DD_BREAKER_UPDATED_AT] = clean.updatedAtMillis
      }
    }
  }

  suspend fun loadClockSyncSnapshot(): ClockDriftGuard.Snapshot {
    val prefs = context.quantPulseDataStore.data.first()
    val present = prefs[Keys.CLOCK_OFFSET_PRESENT] ?: false
    return ClockDriftGuard.Snapshot(
      offsetMs = if (present) prefs[Keys.CLOCK_OFFSET_MS] else null,
      lastSuccessfulSyncMillis = prefs[Keys.CLOCK_LAST_SYNC_MS] ?: 0L,
      consecutiveFailures = prefs[Keys.CLOCK_CONSECUTIVE_FAILURES] ?: 0,
      failClosed = prefs[Keys.CLOCK_FAIL_CLOSED] ?: false,
    )
  }

  suspend fun saveClockSyncSnapshot(snapshot: ClockDriftGuard.Snapshot) {
    context.quantPulseDataStore.edit { prefs ->
      applyIfChanged(prefs) { candidate ->
        candidate[Keys.CLOCK_OFFSET_PRESENT] = snapshot.offsetMs != null
        if (snapshot.offsetMs != null) {
          candidate[Keys.CLOCK_OFFSET_MS] = snapshot.offsetMs
        } else {
          candidate.remove(Keys.CLOCK_OFFSET_MS)
        }
        candidate[Keys.CLOCK_LAST_SYNC_MS] = snapshot.lastSuccessfulSyncMillis
        candidate[Keys.CLOCK_CONSECUTIVE_FAILURES] = snapshot.consecutiveFailures
        candidate[Keys.CLOCK_FAIL_CLOSED] = snapshot.failClosed
      }
    }
  }

  companion object {
    const val CURRENT_FEE_SCHEMA_VERSION = 2
  }
}
