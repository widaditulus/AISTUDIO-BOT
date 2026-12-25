package com.example.util

import android.content.ContentResolver
import android.net.Uri
import com.example.model.BotState
import com.example.model.PnlAnalyticsSummary
import com.example.model.ScalpingStrategy
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Supported export formats for automated trading bot history, open positions,
 * closed trade ledger, and performance metrics.
 */
enum class BotExportFormat(
  val extension: String,
  val mimeType: String,
  val label: String,
) {
  CSV("csv", "text/csv", "CSV"),
  JSON("json", "application/json", "JSON"),
}

/**
 * Pure RFC-4180 CSV & RFC-8259 JSON exporter for automated trading bot performance metrics,
 * strategy breakdown, open positions, closed trade ledger, and execution logs.
 */
object BotCsvExporter {

  private const val FILE_TIMESTAMP_PATTERN = "yyyyMMdd_HHmmss"

  fun suggestedFileName(
    botState: BotState,
    exportedAtMillis: Long = System.currentTimeMillis(),
  ): String = suggestedFileName(
    botState = botState,
    format = BotExportFormat.CSV,
    exportedAtMillis = exportedAtMillis,
  )

  fun suggestedFileName(
    botState: BotState,
    format: BotExportFormat,
    exportedAtMillis: Long = System.currentTimeMillis(),
  ): String {
    val formatter = SimpleDateFormat(FILE_TIMESTAMP_PATTERN, Locale.US).apply {
      timeZone = TimeZone.getTimeZone("Asia/Jakarta")
    }
    val stamp = formatter.format(Date(exportedAtMillis))
    val mode = botState.executionMode.id
    val exchange = botState.config.targetExchange.name.lowercase(Locale.US)
    return "quantpulse_bot_${mode}_${exchange}_$stamp.${format.extension}"
  }

  fun buildBotReportCsv(
    botState: BotState,
    analytics: PnlAnalyticsSummary,
    exportedAtMillis: Long = System.currentTimeMillis(),
  ): String {
    val isLiveMode = analytics.isLiveMode
    val activeStats = botState.statsForMode()
    val filteredPositions = botState.openPositions.filter { it.isLiveOrder == isLiveMode }
    val filteredLogs = botState.executionLogs.filter { it.isLiveOrder == isLiveMode }
    val activePairsJoined = botState.config.activePairs.sorted().joinToString(" | ")

    val sb = StringBuilder(4096)

    fun appendRow(vararg fields: Any?) {
      fields.forEachIndexed { idx, value ->
        if (idx > 0) sb.append(',')
        sb.append(escapeCsvField(value?.toString().orEmpty()))
      }
      sb.append('\n')
    }

    // 1. Performance Metrics Summary
    appendRow("SECTION", "PERFORMANCE_METRICS")
    appendRow("metric", "value", "unit_or_notes")
    appendRow("exported_at_wib", CurrencyFormatter.formatWibTimestamp(exportedAtMillis), "WIB")
    appendRow("execution_mode", botState.executionMode.id, botState.executionMode.labelId)
    appendRow("bot_running", botState.isRunning.toString(), "boolean")
    appendRow("target_exchange", botState.config.targetExchange.displayName, botState.config.targetExchange.name)
    appendRow("quote_currency", analytics.quoteCurrency, "currency")
    appendRow("active_strategy", botState.config.strategy.titleId, botState.config.strategy.id)
    appendRow("entry_timeframe", botState.config.entryTimeframe.key, botState.config.entryTimeframe.labelId)
    appendRow("active_pairs", activePairsJoined, "pairs")
    appendRow("stop_loss_limit_pct", formatPlainNumber(botState.config.stopLossPercent, 2), "percent")
    appendRow("take_profit_limit_pct", formatPlainNumber(botState.config.takeProfitPercent, 2), "percent")
    appendRow("max_daily_loss_limit_pct", formatPlainNumber(botState.config.maxDailyLossPercent, 2), "percent")
    appendRow("max_consecutive_losses_limit", botState.config.maxConsecutiveLosses.toString(), "count")
    appendRow("loss_cooldown_minutes", botState.config.lossCooldownMinutes.toString(), "minutes")
    appendRow("trailing_pullback_pct", formatPlainNumber(botState.config.trailingPullbackPercent, 2), "percent")
    appendRow("hold_until_profit_enabled", botState.config.holdUntilProfitEnabled.toString(), "boolean")
    appendRow("initial_capital", formatPlainNumber(analytics.initialCapital, 8), analytics.quoteCurrency)
    appendRow("current_equity", formatPlainNumber(analytics.currentEquity, 8), analytics.quoteCurrency)
    appendRow("realized_gross_pnl", formatPlainNumber(analytics.realizedGrossPnl, 8), analytics.quoteCurrency)
    appendRow("total_fee_and_tax_paid", formatPlainNumber(analytics.totalFeeAndTaxPaid, 8), analytics.quoteCurrency)
    appendRow("realized_net_pnl", formatPlainNumber(analytics.realizedNetPnl, 8), analytics.quoteCurrency)
    appendRow("floating_net_pnl", formatPlainNumber(analytics.floatingNetPnl, 8), analytics.quoteCurrency)
    appendRow("combined_net_pnl", formatPlainNumber(analytics.combinedNetPnl, 8), analytics.quoteCurrency)
    appendRow("roi_pct", formatPlainNumber(analytics.roiPct, 4), "percent")
    appendRow("total_closed_trades", analytics.totalTrades.toString(), "count")
    appendRow("win_count", analytics.winCount.toString(), "count")
    appendRow("loss_count", analytics.lossCount.toString(), "count")
    appendRow("win_rate_pct", formatPlainNumber(analytics.winRatePct, 2), "percent")
    appendRow("profit_factor", formatPlainNumber(analytics.profitFactor, 4), "ratio")
    appendRow("max_drawdown_pct", formatPlainNumber(analytics.maxDrawdownPct, 4), "percent")
    appendRow("avg_win_value", formatPlainNumber(analytics.avgWinValue, 8), analytics.quoteCurrency)
    appendRow("avg_loss_value", formatPlainNumber(analytics.avgLossValue, 8), analytics.quoteCurrency)
    appendRow("best_trade_net_pnl", formatPlainNumber(analytics.bestTradeNetPnl, 8), analytics.quoteCurrency)
    appendRow("worst_trade_net_pnl", formatPlainNumber(analytics.worstTradeNetPnl, 8), analytics.quoteCurrency)
    appendRow("open_positions_count", filteredPositions.size.toString(), "count")
    appendRow("execution_logs_count", filteredLogs.size.toString(), "count")
    sb.append('\n')

    // 2. Per-Strategy Performance Breakdown
    appendRow("SECTION", "STRATEGY_BREAKDOWN")
    appendRow(
      "strategy_id",
      "strategy_name",
      "trades_count",
      "wins_count",
      "win_rate_pct",
      "net_pnl_usdt",
      "net_pnl_idr",
    )
    ScalpingStrategy.entries.forEach { strategy ->
      val stats = activeStats.statsFor(strategy)
      appendRow(
        strategy.id,
        strategy.titleId,
        stats.tradesCount,
        stats.winsCount,
        formatPlainNumber(stats.winRatePercent, 2),
        formatPlainNumber(stats.netPnlUsdt, 8),
        formatPlainNumber(stats.netPnlIdr, 4),
      )
    }
    sb.append('\n')

    // 3. Open Positions Snapshot
    appendRow("SECTION", "OPEN_POSITIONS")
    appendRow(
      "position_id",
      "mode",
      "exchange",
      "pair",
      "strategy",
      "side",
      "entry_price",
      "current_price",
      "break_even_price",
      "coin_qty",
      "capital_allocated",
      "entry_fee_tax_paid",
      "round_trip_cost_pct",
      "unrealized_net_pnl_value",
      "unrealized_net_pnl_pct",
      "opened_at",
    )
    filteredPositions.forEach { pos ->
      appendRow(
        pos.id,
        if (pos.isLiveOrder) "LIVE_SPOT" else "PAPER",
        pos.exchange.displayName,
        pos.pair,
        pos.strategy.id,
        pos.side,
        formatPlainNumber(pos.entryPrice, 8),
        formatPlainNumber(pos.currentPrice, 8),
        formatPlainNumber(pos.breakEvenPrice, 8),
        formatPlainNumber(pos.acquiredCoinQty, 10),
        formatPlainNumber(pos.capitalAllocated, 8),
        formatPlainNumber(pos.entryFeeAndTaxPaid, 8),
        formatPlainNumber(pos.roundTripFeeTaxPct, 4),
        formatPlainNumber(pos.unrealizedNetPnlValue, 8),
        formatPlainNumber(pos.unrealizedNetPnlPercent, 4),
        pos.openedAtLabel,
      )
    }
    sb.append('\n')

    // 4. Closed Trades PnL Ledger
    appendRow("SECTION", "CLOSED_TRADES")
    appendRow(
      "trade_id",
      "order_id",
      "mode",
      "exchange",
      "pair",
      "strategy",
      "quote_currency",
      "entry_price",
      "exit_price",
      "coin_qty",
      "capital_allocated",
      "gross_proceeds",
      "entry_fee_tax",
      "exit_fee_tax",
      "total_fee_tax",
      "gross_pnl_value",
      "net_pnl_value",
      "net_pnl_pct",
      "exit_reason",
      "opened_at",
      "closed_at",
    )
    analytics.closedTrades.forEach { trade ->
      appendRow(
        trade.id,
        trade.orderId,
        if (trade.isLiveOrder) "LIVE_SPOT" else "PAPER",
        trade.exchange.displayName,
        trade.pair,
        trade.strategy.id,
        trade.quoteCurrency,
        formatPlainNumber(trade.entryPrice, 8),
        formatPlainNumber(trade.exitPrice, 8),
        formatPlainNumber(trade.coinQty, 10),
        formatPlainNumber(trade.capitalAllocated, 8),
        formatPlainNumber(trade.grossProceeds, 8),
        formatPlainNumber(trade.entryFeeTax, 8),
        formatPlainNumber(trade.exitFeeTax, 8),
        formatPlainNumber(trade.totalFeeTax, 8),
        formatPlainNumber(trade.grossPnlValue, 8),
        formatPlainNumber(trade.netPnlValue, 8),
        formatPlainNumber(trade.netPnlPct, 4),
        trade.exitReason,
        trade.openedAtLabel,
        trade.closedAtLabel,
      )
    }
    sb.append('\n')

    // 5. Automated Bot Execution Logs
    appendRow("SECTION", "EXECUTION_LOGS")
    appendRow(
      "log_id",
      "timestamp",
      "mode",
      "exchange",
      "pair",
      "action",
      "status",
      "price",
      "fee_amount",
      "tax_amount",
      "detail",
    )
    filteredLogs.forEach { log ->
      appendRow(
        log.id,
        log.timestamp,
        if (log.isLiveOrder) "LIVE_SPOT" else "PAPER",
        log.exchange.displayName,
        log.pair,
        log.action,
        log.status.name,
        formatPlainNumber(log.price, 8),
        formatPlainNumber(log.feeAmount, 8),
        formatPlainNumber(log.taxAmount, 8),
        log.detailId,
      )
    }

    return sb.toString()
  }

  /**
   * Builds a formatted RFC-8259 JSON document containing bot metadata, risk configuration,
   * performance metrics, strategy breakdown, open positions, closed trade ledger, and execution logs.
   */
  fun buildBotReportJson(
    botState: BotState,
    analytics: PnlAnalyticsSummary,
    exportedAtMillis: Long = System.currentTimeMillis(),
  ): String {
    val isLiveMode = analytics.isLiveMode
    val activeStats = botState.statsForMode()
    val filteredPositions = botState.openPositions.filter { it.isLiveOrder == isLiveMode }
    val filteredLogs = botState.executionLogs.filter { it.isLiveOrder == isLiveMode }
    val sortedPairs = botState.config.activePairs.sorted()

    val sb = StringBuilder(4096)

    fun indent(level: Int) {
      repeat(level * 2) { sb.append(' ') }
    }

    fun appendStrProp(level: Int, key: String, value: String, comma: Boolean = true) {
      indent(level)
      sb.append(escapeJsonString(key)).append(": ").append(escapeJsonString(value))
      if (comma) sb.append(',')
      sb.append('\n')
    }

    fun appendNumProp(level: Int, key: String, value: Double, maxScale: Int = 8, comma: Boolean = true) {
      indent(level)
      sb.append(escapeJsonString(key)).append(": ").append(formatPlainNumber(value, maxScale))
      if (comma) sb.append(',')
      sb.append('\n')
    }

    fun appendIntProp(level: Int, key: String, value: Number, comma: Boolean = true) {
      indent(level)
      sb.append(escapeJsonString(key)).append(": ").append(value.toString())
      if (comma) sb.append(',')
      sb.append('\n')
    }

    fun appendBoolProp(level: Int, key: String, value: Boolean, comma: Boolean = true) {
      indent(level)
      sb.append(escapeJsonString(key)).append(": ").append(if (value) "true" else "false")
      if (comma) sb.append(',')
      sb.append('\n')
    }

    sb.append("{\n")

    // 1. Metadata
    indent(1); sb.append("\"metadata\": {\n")
    appendStrProp(2, "exportedAtWib", CurrencyFormatter.formatWibTimestamp(exportedAtMillis))
    appendIntProp(2, "exportedAtMillis", exportedAtMillis)
    appendStrProp(2, "executionMode", botState.executionMode.id)
    appendStrProp(2, "executionModeLabel", botState.executionMode.labelId)
    appendBoolProp(2, "botRunning", botState.isRunning)
    appendStrProp(2, "targetExchange", botState.config.targetExchange.displayName)
    appendStrProp(2, "targetExchangeCode", botState.config.targetExchange.name)
    appendStrProp(2, "quoteCurrency", analytics.quoteCurrency, comma = false)
    indent(1); sb.append("},\n")

    // 2. Configuration & Risk Controls
    indent(1); sb.append("\"configuration\": {\n")
    appendStrProp(2, "activeStrategyId", botState.config.strategy.id)
    appendStrProp(2, "activeStrategyTitle", botState.config.strategy.titleId)
    appendStrProp(2, "entryTimeframe", botState.config.entryTimeframe.key)
    appendStrProp(2, "entryTimeframeLabel", botState.config.entryTimeframe.labelId)
    indent(2); sb.append("\"activePairs\": [")
    sortedPairs.forEachIndexed { idx, pair ->
      if (idx > 0) sb.append(", ")
      sb.append(escapeJsonString(pair))
    }
    sb.append("],\n")
    appendNumProp(2, "orderCapital", botState.config.orderCapital, 8)
    appendIntProp(2, "capitalAllocationPct", botState.config.capitalAllocationPct)
    appendIntProp(2, "maxOpenPositions", botState.config.maxOpenPositions)
    appendNumProp(2, "stopLossLimitPct", botState.config.stopLossPercent, 2)
    appendNumProp(2, "takeProfitLimitPct", botState.config.takeProfitPercent, 2)
    appendNumProp(2, "maxDailyLossLimitPct", botState.config.maxDailyLossPercent, 2)
    appendIntProp(2, "maxConsecutiveLossesLimit", botState.config.maxConsecutiveLosses)
    appendIntProp(2, "lossCooldownMinutes", botState.config.lossCooldownMinutes)
    appendBoolProp(2, "trailingStopEnabled", botState.config.trailingStopEnabled)
    appendNumProp(2, "trailingPullbackPct", botState.config.trailingPullbackPercent, 2)
    appendBoolProp(2, "holdUntilProfitEnabled", botState.config.holdUntilProfitEnabled, comma = false)
    indent(1); sb.append("},\n")

    // 3. Performance Metrics Summary
    indent(1); sb.append("\"performanceMetrics\": {\n")
    appendStrProp(2, "quoteCurrency", analytics.quoteCurrency)
    appendNumProp(2, "initialCapital", analytics.initialCapital, 8)
    appendNumProp(2, "currentEquity", analytics.currentEquity, 8)
    appendNumProp(2, "realizedGrossPnl", analytics.realizedGrossPnl, 8)
    appendNumProp(2, "totalFeeAndTaxPaid", analytics.totalFeeAndTaxPaid, 8)
    appendNumProp(2, "realizedNetPnl", analytics.realizedNetPnl, 8)
    appendNumProp(2, "floatingNetPnl", analytics.floatingNetPnl, 8)
    appendNumProp(2, "combinedNetPnl", analytics.combinedNetPnl, 8)
    appendNumProp(2, "roiPct", analytics.roiPct, 4)
    appendIntProp(2, "totalClosedTrades", analytics.totalTrades)
    appendIntProp(2, "winCount", analytics.winCount)
    appendIntProp(2, "lossCount", analytics.lossCount)
    appendNumProp(2, "winRatePct", analytics.winRatePct, 2)
    appendNumProp(2, "profitFactor", analytics.profitFactor, 4)
    appendNumProp(2, "maxDrawdownPct", analytics.maxDrawdownPct, 4)
    appendNumProp(2, "avgWinValue", analytics.avgWinValue, 8)
    appendNumProp(2, "avgLossValue", analytics.avgLossValue, 8)
    appendNumProp(2, "bestTradeNetPnl", analytics.bestTradeNetPnl, 8)
    appendNumProp(2, "worstTradeNetPnl", analytics.worstTradeNetPnl, 8)
    appendIntProp(2, "openPositionsCount", filteredPositions.size)
    appendIntProp(2, "executionLogsCount", filteredLogs.size, comma = false)
    indent(1); sb.append("},\n")

    // 4. Strategy Breakdown
    indent(1); sb.append("\"strategyBreakdown\": [\n")
    val strategies = ScalpingStrategy.entries
    strategies.forEachIndexed { idx, strategy ->
      val stats = activeStats.statsFor(strategy)
      indent(2); sb.append("{\n")
      appendStrProp(3, "strategyId", strategy.id)
      appendStrProp(3, "strategyName", strategy.titleId)
      appendIntProp(3, "tradesCount", stats.tradesCount)
      appendIntProp(3, "winsCount", stats.winsCount)
      appendNumProp(3, "winRatePct", stats.winRatePercent, 2)
      appendNumProp(3, "netPnlUsdt", stats.netPnlUsdt, 8)
      appendNumProp(3, "netPnlIdr", stats.netPnlIdr, 4, comma = false)
      indent(2); sb.append(if (idx < strategies.lastIndex) "},\n" else "}\n")
    }
    indent(1); sb.append("],\n")

    // 5. Open Positions
    indent(1); sb.append("\"openPositions\": [\n")
    filteredPositions.forEachIndexed { idx, pos ->
      indent(2); sb.append("{\n")
      appendStrProp(3, "positionId", pos.id)
      appendStrProp(3, "mode", if (pos.isLiveOrder) "LIVE_SPOT" else "PAPER")
      appendStrProp(3, "exchange", pos.exchange.displayName)
      appendStrProp(3, "pair", pos.pair)
      appendStrProp(3, "strategy", pos.strategy.id)
      appendStrProp(3, "side", pos.side)
      appendNumProp(3, "entryPrice", pos.entryPrice, 8)
      appendNumProp(3, "currentPrice", pos.currentPrice, 8)
      appendNumProp(3, "breakEvenPrice", pos.breakEvenPrice, 8)
      appendNumProp(3, "coinQty", pos.acquiredCoinQty, 10)
      appendNumProp(3, "capitalAllocated", pos.capitalAllocated, 8)
      appendNumProp(3, "entryFeeTaxPaid", pos.entryFeeAndTaxPaid, 8)
      appendNumProp(3, "roundTripCostPct", pos.roundTripFeeTaxPct, 4)
      appendNumProp(3, "unrealizedNetPnlValue", pos.unrealizedNetPnlValue, 8)
      appendNumProp(3, "unrealizedNetPnlPct", pos.unrealizedNetPnlPercent, 4)
      appendStrProp(3, "openedAt", pos.openedAtLabel, comma = false)
      indent(2); sb.append(if (idx < filteredPositions.lastIndex) "},\n" else "}\n")
    }
    indent(1); sb.append("],\n")

    // 6. Closed Trades History
    indent(1); sb.append("\"closedTrades\": [\n")
    analytics.closedTrades.forEachIndexed { idx, trade ->
      indent(2); sb.append("{\n")
      appendStrProp(3, "tradeId", trade.id)
      appendStrProp(3, "orderId", trade.orderId)
      appendStrProp(3, "mode", if (trade.isLiveOrder) "LIVE_SPOT" else "PAPER")
      appendStrProp(3, "exchange", trade.exchange.displayName)
      appendStrProp(3, "pair", trade.pair)
      appendStrProp(3, "strategy", trade.strategy.id)
      appendStrProp(3, "quoteCurrency", trade.quoteCurrency)
      appendNumProp(3, "entryPrice", trade.entryPrice, 8)
      appendNumProp(3, "exitPrice", trade.exitPrice, 8)
      appendNumProp(3, "coinQty", trade.coinQty, 10)
      appendNumProp(3, "capitalAllocated", trade.capitalAllocated, 8)
      appendNumProp(3, "grossProceeds", trade.grossProceeds, 8)
      appendNumProp(3, "entryFeeTax", trade.entryFeeTax, 8)
      appendNumProp(3, "exitFeeTax", trade.exitFeeTax, 8)
      appendNumProp(3, "totalFeeTax", trade.totalFeeTax, 8)
      appendNumProp(3, "grossPnlValue", trade.grossPnlValue, 8)
      appendNumProp(3, "netPnlValue", trade.netPnlValue, 8)
      appendNumProp(3, "netPnlPct", trade.netPnlPct, 4)
      appendStrProp(3, "exitReason", trade.exitReason)
      appendStrProp(3, "openedAt", trade.openedAtLabel)
      appendStrProp(3, "closedAt", trade.closedAtLabel)
      appendIntProp(3, "closedAtMillis", trade.closedAtMillis, comma = false)
      indent(2); sb.append(if (idx < analytics.closedTrades.lastIndex) "},\n" else "}\n")
    }
    indent(1); sb.append("],\n")

    // 7. Execution Logs
    indent(1); sb.append("\"executionLogs\": [\n")
    filteredLogs.forEachIndexed { idx, log ->
      indent(2); sb.append("{\n")
      appendStrProp(3, "logId", log.id)
      appendStrProp(3, "timestamp", log.timestamp)
      appendStrProp(3, "mode", if (log.isLiveOrder) "LIVE_SPOT" else "PAPER")
      appendStrProp(3, "exchange", log.exchange.displayName)
      appendStrProp(3, "pair", log.pair)
      appendStrProp(3, "action", log.action)
      appendStrProp(3, "status", log.status.name)
      appendNumProp(3, "price", log.price, 8)
      appendNumProp(3, "feeAmount", log.feeAmount, 8)
      appendNumProp(3, "taxAmount", log.taxAmount, 8)
      appendStrProp(3, "detail", log.detailId, comma = false)
      indent(2); sb.append(if (idx < filteredLogs.lastIndex) "},\n" else "}\n")
    }
    indent(1); sb.append("]\n")

    sb.append("}\n")
    return sb.toString()
  }

  fun escapeCsvField(raw: String): String {
    val sanitized = raw
      .replace("\r\n", "\n")
      .replace('\r', '\n')
    val needsQuotes = sanitized.indexOfAny(charArrayOf(',', '"', '\n', '\r')) >= 0
    return if (!needsQuotes) {
      sanitized
    } else {
      buildString(sanitized.length + 4) {
        append('"')
        sanitized.forEach { ch ->
          if (ch == '"') append("\"\"") else append(ch)
        }
        append('"')
      }
    }
  }

  fun escapeJsonString(raw: String): String = buildString(raw.length + 4) {
    append('"')
    raw.forEach { ch ->
      when (ch) {
        '"' -> append("\\\"")
        '\\' -> append("\\\\")
        '\b' -> append("\\b")
        '\u000C' -> append("\\f")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (ch.code < 0x20) {
          append(String.format(Locale.US, "\\u%04x", ch.code))
        } else {
          append(ch)
        }
      }
    }
    append('"')
  }

  fun formatPlainNumber(value: Double, maxScale: Int = 8): String {
    if (!value.isFinite() || value == 0.0) return "0"
    val bd = BigDecimal.valueOf(value)
      .setScale(maxScale, RoundingMode.HALF_UP)
      .stripTrailingZeros()
    val plain = bd.toPlainString()
    return if (plain == "-0") "0" else plain
  }

  /**
   * Writes UTF-8 CSV (with UTF-8 BOM for spreadsheet compatibility) via Android's
   * Storage Access Framework URI, requiring zero storage permissions.
   */
  fun writeCsvToUri(
    contentResolver: ContentResolver,
    uri: Uri,
    csvContent: String,
  ): Result<Int> = writeReportToUri(
    contentResolver = contentResolver,
    uri = uri,
    content = csvContent,
    format = BotExportFormat.CSV,
  )

  /**
   * Writes UTF-8 CSV (with BOM for spreadsheets) or UTF-8 JSON (strict RFC-8259 without BOM)
   * via Android's Storage Access Framework URI, requiring zero storage permissions.
   */
  fun writeReportToUri(
    contentResolver: ContentResolver,
    uri: Uri,
    content: String,
    format: BotExportFormat,
  ): Result<Int> = runCatching {
    val output = contentResolver.openOutputStream(uri)
      ?: throw IllegalStateException("Tidak dapat membuka file tujuan penyimpanan.")
    val payloadBytes = content.toByteArray(Charsets.UTF_8)
    val prefix = if (format == BotExportFormat.CSV) {
      byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
    } else {
      ByteArray(0)
    }
    output.use { stream ->
      if (prefix.isNotEmpty()) stream.write(prefix)
      stream.write(payloadBytes)
      stream.flush()
    }
    prefix.size + payloadBytes.size
  }
}
