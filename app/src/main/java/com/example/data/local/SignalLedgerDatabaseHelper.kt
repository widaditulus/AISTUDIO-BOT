package com.example.data.local

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.example.data.quant.MIN_STRATEGY_ACCURACY_SAMPLES
import com.example.data.quant.isStrategyAccuracyEligible
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.MarketRegime
import com.example.model.OhlcvCandle
import com.example.model.SignalAuditStatus
import com.example.model.SignalHistoryEntry
import com.example.model.StrategyAccuracyRow
import com.example.model.StrategyEligibilityStatus
import com.example.util.CurrencyFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure JVM evaluator & aggregator for Live Signal Audit Ledger (`signal_history`)
 * and Strategy Eligibility Guardrail (`LAYAK` vs `RISIKO TINGGI (TAHAN)`).
 */
object SignalLedgerEvaluator {

  fun computeNetProfitPct(
    entryPrice: Double,
    exitPrice: Double,
    feeProfile: ExchangeFeeProfile,
  ): Double {
    if (!entryPrice.isFinite() || !exitPrice.isFinite() || entryPrice <= 0.0 || exitPrice <= 0.0) {
      return 0.0
    }
    val safeEntry = entryPrice.coerceAtLeast(1e-9)
    val buyCost = (feeProfile.entryCostPct / 100.0).takeIf { it.isFinite() }?.coerceIn(0.0, 0.25) ?: 0.0
    val sellCost = (feeProfile.exitCostPct / 100.0).takeIf { it.isFinite() }?.coerceIn(0.0, 0.25) ?: 0.0
    val netFactor = (exitPrice / safeEntry) * (1.0 - buyCost) * (1.0 - sellCost)
    val pct = (netFactor - 1.0) * 100.0
    return if (pct.isFinite()) pct else 0.0
  }

  /**
   * Evaluates all PENDING signals against subsequent candle highs/lows and current livePrice.
   * Rules (WP1):
   * - WIN/LOSS only after entry price is touched (filled).
   * - Fill status (`filledAtMillis`) is persisted across ticks/restarts.
   * - On the fill candle, TP counts only when certainly hit after fill (open <= entry or close >= TP).
   * - Conservative tie-breaker: if SL and Net_TP trigger on the same candle, LOSS is recorded first.
   * - Unfilled expired orders become EXPIRED with `realizedNetPct = null`.
   */
  fun evaluatePendingEntries(
    pendingEntries: List<SignalHistoryEntry>,
    candles: List<OhlcvCandle>,
    livePrice: Double,
    feeProfile: ExchangeFeeProfile,
    nowMillis: Long,
    expiryMillis: Long = 48L * 3600_000L,
  ): List<SignalHistoryEntry> {
    if (pendingEntries.isEmpty()) return emptyList()
    val sortedCandles = candles.sortedBy { it.timestampSec }
    val resolvedUpdates = mutableListOf<SignalHistoryEntry>()

    for (entry in pendingEntries) {
      if (entry.status != SignalAuditStatus.PENDING || entry.isLegacy) continue
      if (!entry.entryPrice.isFinite() || entry.entryPrice <= 0.0 ||
        !entry.slPrice.isFinite() || !entry.netTpPrice.isFinite()
      ) {
        continue
      }
      val relevantCandles = sortedCandles.filter { (it.timestampSec * 1000L) >= entry.createdAtMillis }

      var filledAt: Long? = entry.filledAtMillis
      var nextStatus: SignalAuditStatus? = null
      var realizedPct: Double? = null
      var resolvedReason: String? = null

      for (bar in relevantCandles) {
        if (!bar.low.isFinite() || !bar.high.isFinite()) continue
        val barTimeMs = bar.timestampSec * 1000L

        if (filledAt == null) {
          if (bar.low <= entry.entryPrice) {
            filledAt = barTimeMs
            // Fill candle: SL always takes priority; TP counts only if certainly after fill.
            if (bar.low <= entry.slPrice) {
              nextStatus = SignalAuditStatus.LOSS
              realizedPct = computeNetProfitPct(entry.entryPrice, entry.slPrice, feeProfile)
              resolvedReason = REASON_SL_HIT
              break
            }
            val tpAfterFillCertain = bar.open <= entry.entryPrice || bar.close >= entry.netTpPrice
            if (bar.high >= entry.netTpPrice && tpAfterFillCertain) {
              nextStatus = SignalAuditStatus.WIN
              realizedPct = computeNetProfitPct(entry.entryPrice, entry.netTpPrice, feeProfile)
              resolvedReason = REASON_TP_HIT
              break
            }
          }
        } else {
          if (barTimeMs < filledAt) continue
          if (bar.low <= entry.slPrice) {
            nextStatus = SignalAuditStatus.LOSS
            realizedPct = computeNetProfitPct(entry.entryPrice, entry.slPrice, feeProfile)
            resolvedReason = REASON_SL_HIT
            break
          }
          if (bar.high >= entry.netTpPrice) {
            nextStatus = SignalAuditStatus.WIN
            realizedPct = computeNetProfitPct(entry.entryPrice, entry.netTpPrice, feeProfile)
            resolvedReason = REASON_TP_HIT
            break
          }
        }
      }

      if (nextStatus == null && livePrice.isFinite() && livePrice > 0.0) {
        if (filledAt == null && livePrice <= entry.entryPrice) {
          filledAt = nowMillis
        }
        if (filledAt != null) {
          when {
            livePrice <= entry.slPrice -> {
              nextStatus = SignalAuditStatus.LOSS
              realizedPct = computeNetProfitPct(entry.entryPrice, entry.slPrice, feeProfile)
              resolvedReason = REASON_SL_HIT_LIVE
            }
            livePrice >= entry.netTpPrice -> {
              nextStatus = SignalAuditStatus.WIN
              realizedPct = computeNetProfitPct(entry.entryPrice, entry.netTpPrice, feeProfile)
              resolvedReason = REASON_TP_HIT_LIVE
            }
            (nowMillis - entry.createdAtMillis) >= expiryMillis -> {
              nextStatus = SignalAuditStatus.EXPIRED
              realizedPct = computeNetProfitPct(entry.entryPrice, livePrice, feeProfile)
              resolvedReason = REASON_FILLED_EXPIRED
            }
          }
        }
      }

      if (nextStatus == null && filledAt == null && (nowMillis - entry.createdAtMillis) >= expiryMillis) {
        nextStatus = SignalAuditStatus.EXPIRED
        realizedPct = null
        resolvedReason = REASON_UNFILLED_EXPIRED
      }

      if (nextStatus != null) {
        resolvedUpdates += entry.copy(
          status = nextStatus,
          filledAtMillis = filledAt,
          resolvedAtMillis = nowMillis,
          realizedNetPct = realizedPct,
          resolvedReason = resolvedReason,
        )
      } else if (filledAt != null && entry.filledAtMillis == null) {
        resolvedUpdates += entry.copy(
          filledAtMillis = filledAt,
          resolvedReason = REASON_FILLED,
        )
      }
    }
    return resolvedUpdates
  }

  private const val REASON_FILLED = "FILLED"
  private const val REASON_TP_HIT = "TP_HIT"
  private const val REASON_SL_HIT = "SL_HIT"
  private const val REASON_TP_HIT_LIVE = "TP_HIT_LIVE"
  private const val REASON_SL_HIT_LIVE = "SL_HIT_LIVE"
  private const val REASON_FILLED_EXPIRED = "FILLED_EXPIRED"
  private const val REASON_UNFILLED_EXPIRED = "UNFILLED_EXPIRED"

  /**
   * Merges historical rolling backtest results with resolved SQLite live ledger records.
   * Marks any strategy/horizon with Win-Rate < 50% or Avg Net Profit <= 0% as RISIKO TINGGI (TAHAN).
   */
  fun mergeAccuracyWithLiveLedger(
    backtestRows: List<StrategyAccuracyRow>,
    history: List<SignalHistoryEntry>,
  ): List<StrategyAccuracyRow> {
    if (backtestRows.isEmpty()) return emptyList()
    val byName = history.filterNot { it.isLegacy }.groupBy { it.strategyName }

    return backtestRows.map { row ->
      val liveList = byName[row.strategyName].orEmpty()
      val lWins = liveList.count { it.status == SignalAuditStatus.WIN }
      val lLosses = liveList.count { it.status == SignalAuditStatus.LOSS }
      val lPending = liveList.count { it.status == SignalAuditStatus.PENDING }
      val lExpired = liveList.count { it.status == SignalAuditStatus.EXPIRED }
      val liveReturns = liveList
        .filter { it.status == SignalAuditStatus.WIN || it.status == SignalAuditStatus.LOSS }
        .mapNotNull { it.realizedNetPct }
      val expiredReturns = liveList
        .filter { it.status == SignalAuditStatus.EXPIRED }
        .mapNotNull { it.realizedNetPct }
      val resolvedReturns = liveReturns + expiredReturns
      val avgRealizedNetPct = if (resolvedReturns.isNotEmpty()) resolvedReturns.average() else 0.0
      val totalResolved = lWins + lLosses + lExpired

      val btTrades = row.backtestWins + row.backtestLosses
      val btSum = row.avgNetProfitPct * btTrades
      val totalWins = row.backtestWins + lWins
      val totalLosses = row.backtestLosses + lLosses
      val totalTrades = totalWins + totalLosses

      val winRate = if (totalTrades > 0) (totalWins.toDouble() / totalTrades.toDouble()) * 100.0 else 0.0
      val avgNetCount = totalTrades + expiredReturns.size
      val avgNet = if (avgNetCount > 0) {
        (btSum + liveReturns.sum() + expiredReturns.sum()) / avgNetCount.toDouble()
      } else {
        0.0
      }
      val isEligible = isStrategyAccuracyEligible(totalTrades, winRate, avgNet)

      val reason = when {
        totalTrades == 0 ->
          "Belum ada sampel sinyal yang lolos guardrail pada rezim pasar saat ini."
        totalTrades < MIN_STRATEGY_ACCURACY_SAMPLES ->
          "Sampel kurang ($totalTrades/$MIN_STRATEGY_ACCURACY_SAMPLES): butuh minimal $MIN_STRATEGY_ACCURACY_SAMPLES sampel untuk validasi K3."
        !isEligible ->
          "Performa buruk: Win-Rate ${CurrencyFormatter.formatDecimal(winRate, 1)}% (${totalWins}W/${totalLosses}L) & Avg Net ${CurrencyFormatter.formatSignedPercent(avgNet)} < ambang aman 50% / >0%."
        else ->
          "Tervalidasi ${totalWins}W/${totalLosses}L (${CurrencyFormatter.formatDecimal(winRate, 1)}%, Avg ${CurrencyFormatter.formatSignedPercent(avgNet)})."
      }

      row.copy(
        liveWins = lWins,
        liveLosses = lLosses,
        livePending = lPending,
        liveExpired = lExpired,
        totalWins = totalWins,
        totalLosses = totalLosses,
        totalTrades = totalTrades,
        winRatePct = winRate,
        avgNetProfitPct = avgNet,
        avgRealizedNetPct = avgRealizedNetPct,
        totalResolved = totalResolved,
        eligibilityStatus = if (isEligible) StrategyEligibilityStatus.LAYAK else StrategyEligibilityStatus.RISIKO_TINGGI,
        eligibilityReasonId = reason,
      )
    }
  }

  fun buildPrimaryAccuracyBadge(
    rows: List<StrategyAccuracyRow>,
    preferredStrategyName: String? = null,
  ): Pair<String, Boolean> {
    if (rows.isEmpty()) {
      return "Akurasi: Menunggu Data Historis" to true
    }
    val chosen = preferredStrategyName?.let { target ->
      rows.firstOrNull { it.strategyName.equals(target, ignoreCase = true) }
    } ?: rows.maxWithOrNull(
      compareBy<StrategyAccuracyRow>(
        { if (it.eligibilityStatus == StrategyEligibilityStatus.LAYAK) 1 else 0 },
        { it.winRatePct },
        { it.avgNetProfitPct },
      ),
    ) ?: rows.first()

    val isEligible = chosen.eligibilityStatus == StrategyEligibilityStatus.LAYAK &&
      isStrategyAccuracyEligible(chosen.totalTrades, chosen.winRatePct, chosen.avgNetProfitPct)
    val isHighRisk = !isEligible
    val avgText = CurrencyFormatter.formatSignedPercent(chosen.avgNetProfitPct)
    val highRiskLabel = StrategyEligibilityStatus.RISIKO_TINGGI.labelId.trim().removePrefix("(").removeSuffix(")")
    val eligibleLabel = StrategyEligibilityStatus.LAYAK.labelId.trim().removePrefix("(").removeSuffix(")")
    val badge = when {
      chosen.totalTrades < MIN_STRATEGY_ACCURACY_SAMPLES ->
        "Akurasi: Sampel Kurang (${chosen.totalWins}W/${chosen.totalLosses}L · ${chosen.totalTrades}/$MIN_STRATEGY_ACCURACY_SAMPLES · Avg $avgText) — $highRiskLabel"
      !isEligible -> {
        val wr = chosen.winRatePct.roundToInt()
        "Akurasi: Performa Buruk ($wr% Win-Rate | ${chosen.totalWins}W / ${chosen.totalLosses}L | Avg $avgText) · $highRiskLabel"
      }
      else -> {
        val wr = chosen.winRatePct.roundToInt()
        "Akurasi: $wr% Win-Rate | ${chosen.totalWins}W / ${chosen.totalLosses}L | Avg $avgText · $eligibleLabel"
      }
    }
    return badge to isHighRisk
  }
}

/**
 * Local SQLite Audit Ledger (`signal_history`) storing issued signals and resolved WIN/LOSS/EXPIRED outcomes.
 */
class SignalLedgerDatabaseHelper(
  context: Context,
) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

  override fun onCreate(db: SQLiteDatabase) {
    db.execSQL(
      """
      CREATE TABLE IF NOT EXISTS $TABLE_NAME (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        exchange TEXT NOT NULL,
        pair TEXT NOT NULL,
        timeframe TEXT NOT NULL,
        strategy_name TEXT NOT NULL,
        market_regime TEXT NOT NULL,
        entry_price REAL NOT NULL,
        breakeven_price REAL NOT NULL,
        net_tp_price REAL NOT NULL,
        sl_price REAL NOT NULL,
        created_at INTEGER NOT NULL,
        status TEXT NOT NULL DEFAULT 'PENDING',
        resolved_at INTEGER,
        realized_net_pct REAL,
        resolved_reason TEXT,
        filled_at INTEGER,
        is_legacy INTEGER NOT NULL DEFAULT 0
      )
      """.trimIndent(),
    )
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS idx_signal_history_lookup ON $TABLE_NAME (exchange, pair, status)",
    )
    db.execSQL(
      "CREATE INDEX IF NOT EXISTS idx_signal_history_resolved ON $TABLE_NAME (status, resolved_at)",
    )
  }

  override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    migrate(db, oldVersion, newVersion)
  }

  /** Incremental, history-preserving migrations. Never DROP the ledger table. */
  internal fun migrate(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
    val columns = readTableColumns(db)
    if (oldVersion < 2 && newVersion >= 2) {
      if ("resolved_reason" !in columns) {
        db.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN resolved_reason TEXT")
        columns += "resolved_reason"
      }
      db.execSQL(
        "CREATE INDEX IF NOT EXISTS idx_signal_history_resolved ON $TABLE_NAME (status, resolved_at)",
      )
    }
    if (oldVersion < 3 && newVersion >= 3) {
      if ("resolved_reason" !in columns) {
        db.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN resolved_reason TEXT")
      }
      if ("filled_at" !in columns) {
        db.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN filled_at INTEGER")
      }
      if ("is_legacy" !in columns) {
        db.execSQL("ALTER TABLE $TABLE_NAME ADD COLUMN is_legacy INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
          "UPDATE $TABLE_NAME SET is_legacy = 1, resolved_reason = COALESCE(resolved_reason, 'LEGACY_PRE_V3') WHERE is_legacy = 0",
        )
      }
      db.execSQL(
        "CREATE INDEX IF NOT EXISTS idx_signal_history_resolved ON $TABLE_NAME (status, resolved_at)",
      )
    }
  }

  private fun readTableColumns(db: SQLiteDatabase): MutableSet<String> {
    val columns = mutableSetOf<String>()
    db.rawQuery("PRAGMA table_info($TABLE_NAME)", null).use { cursor ->
      val nameIdx = cursor.getColumnIndex("name")
      while (cursor.moveToNext()) {
        if (nameIdx >= 0) columns += cursor.getString(nameIdx)
      }
    }
    return columns
  }

  @Synchronized
  fun recordSignalIfValid(
    exchange: Exchange,
    pair: String,
    timeframe: String,
    strategyName: String,
    marketRegime: MarketRegime,
    entryPrice: Double,
    breakevenPrice: Double,
    netTpPrice: Double,
    slPrice: Double,
    createdAtMillis: Long = System.currentTimeMillis(),
    dedupWindowMillis: Long = 15L * 60_000L,
  ): Long? {
    val allValid = listOf(entryPrice, breakevenPrice, netTpPrice, slPrice).all { it.isFinite() && it > 0.0 }
    if (!allValid || !(slPrice < entryPrice && entryPrice < breakevenPrice && breakevenPrice < netTpPrice)) {
      return null
    }
    val db = writableDatabase
    db.rawQuery(
      """
      SELECT entry_price, created_at FROM $TABLE_NAME
      WHERE exchange = ? AND pair = ? AND timeframe = ? AND strategy_name = ? AND status = ?
      ORDER BY created_at DESC LIMIT 1
      """.trimIndent(),
      arrayOf(exchange.name, pair.uppercase(), timeframe, strategyName, SignalAuditStatus.PENDING.name),
    ).use { cursor ->
      if (cursor.moveToFirst()) {
        val lastEntry = cursor.getDouble(0)
        val lastCreated = cursor.getLong(1)
        val diffPct = (abs(entryPrice - lastEntry) / lastEntry.coerceAtLeast(1e-9)) * 100.0
        if ((createdAtMillis - lastCreated) < dedupWindowMillis || diffPct < 0.30) {
          return null
        }
      }
    }

    val cv = ContentValues().apply {
      put("exchange", exchange.name)
      put("pair", pair.uppercase())
      put("timeframe", timeframe)
      put("strategy_name", strategyName)
      put("market_regime", marketRegime.name)
      put("entry_price", entryPrice)
      put("breakeven_price", breakevenPrice)
      put("net_tp_price", netTpPrice)
      put("sl_price", slPrice)
      put("created_at", createdAtMillis)
      put("status", SignalAuditStatus.PENDING.name)
    }
    val inserted = db.insert(TABLE_NAME, null, cv)
    return if (inserted >= 0L) inserted else null
  }

  @Synchronized
  fun evaluatePendingSignals(
    exchange: Exchange,
    pair: String,
    candles: List<OhlcvCandle>,
    livePrice: Double,
    feeProfile: ExchangeFeeProfile,
    nowMillis: Long = System.currentTimeMillis(),
  ): Int {
    val pending = getEntriesByQuery(
      where = "exchange = ? AND pair = ? AND status = ? AND is_legacy = 0",
      args = arrayOf(exchange.name, pair.uppercase(), SignalAuditStatus.PENDING.name),
      limit = 100,
    )
    if (pending.isEmpty()) return 0

    val updates = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = pending,
      candles = candles,
      livePrice = livePrice,
      feeProfile = feeProfile,
      nowMillis = nowMillis,
    )
    if (updates.isEmpty()) return 0

    val db = writableDatabase
    db.beginTransaction()
    try {
      for (item in updates) {
        val cv = ContentValues().apply {
          put("status", item.status.name)
          if (item.filledAtMillis != null) {
            put("filled_at", item.filledAtMillis)
          } else {
            putNull("filled_at")
          }
          if (item.resolvedReason != null) {
            put("resolved_reason", item.resolvedReason)
          }
          if (item.status != SignalAuditStatus.PENDING) {
            put("resolved_at", item.resolvedAtMillis ?: nowMillis)
            if (item.realizedNetPct != null) {
              put("realized_net_pct", item.realizedNetPct)
            } else {
              putNull("realized_net_pct")
            }
          }
        }
        db.update(TABLE_NAME, cv, "id = ?", arrayOf(item.id.toString()))
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    return updates.size
  }

  @Synchronized
  fun getHistory(
    exchange: Exchange,
    pair: String,
    limit: Int = 50,
  ): List<SignalHistoryEntry> =
    getEntriesByQuery(
      where = "exchange = ? AND pair = ?",
      args = arrayOf(exchange.name, pair.uppercase()),
      limit = limit,
    )

  /** Full non-legacy history for accuracy statistics (never truncated by UI limit). */
  @Synchronized
  fun getAllForAccuracy(
    exchange: Exchange,
    pair: String,
  ): List<SignalHistoryEntry> =
    getEntriesByQuery(
      where = "exchange = ? AND pair = ? AND is_legacy = 0",
      args = arrayOf(exchange.name, pair.uppercase()),
      limit = null,
    )

  private fun getEntriesByQuery(
    where: String,
    args: Array<String>,
    limit: Int?,
  ): List<SignalHistoryEntry> {
    val result = mutableListOf<SignalHistoryEntry>()
    val db = readableDatabase
    val limitClause = if (limit != null) "LIMIT ?" else ""
    val queryArgs = if (limit != null) args + limit.toString() else args
    db.rawQuery(
      """
      SELECT id, exchange, pair, timeframe, strategy_name, market_regime,
             entry_price, breakeven_price, net_tp_price, sl_price,
             created_at, status, resolved_at, realized_net_pct,
             filled_at, resolved_reason, is_legacy
      FROM $TABLE_NAME
      WHERE $where
      ORDER BY created_at DESC
      $limitClause
      """.trimIndent(),
      queryArgs,
    ).use { cursor ->
      while (cursor.moveToNext()) {
        val exName = cursor.getString(1)
        val regName = cursor.getString(5)
        val statusName = cursor.getString(11)
        val resolvedIdx = 12
        val realizedIdx = 13
        val filledIdx = 14
        val reasonIdx = 15
        val legacyIdx = 16
        result += SignalHistoryEntry(
          id = cursor.getLong(0),
          exchange = Exchange.entries.firstOrNull { it.name == exName } ?: Exchange.INDODAX,
          pair = cursor.getString(2),
          timeframe = cursor.getString(3),
          strategyName = cursor.getString(4),
          marketRegime = MarketRegime.entries.firstOrNull { it.name == regName } ?: MarketRegime.SIDEWAYS_RANGING,
          entryPrice = cursor.getDouble(6),
          breakevenPrice = cursor.getDouble(7),
          netTpPrice = cursor.getDouble(8),
          slPrice = cursor.getDouble(9),
          createdAtMillis = cursor.getLong(10),
          status = SignalAuditStatus.entries.firstOrNull { it.name == statusName } ?: SignalAuditStatus.PENDING,
          resolvedAtMillis = if (cursor.isNull(resolvedIdx)) null else cursor.getLong(resolvedIdx),
          realizedNetPct = if (cursor.isNull(realizedIdx)) null else cursor.getDouble(realizedIdx),
          filledAtMillis = if (cursor.isNull(filledIdx)) null else cursor.getLong(filledIdx),
          resolvedReason = if (cursor.isNull(reasonIdx)) null else cursor.getString(reasonIdx),
          isLegacy = !cursor.isNull(legacyIdx) && cursor.getInt(legacyIdx) != 0,
        )
      }
    }
    return result
  }

  companion object {
    private const val DB_NAME = "quantum_signal_ledger.db"
    private const val DB_VERSION = 3
    private const val TABLE_NAME = "signal_history"
  }
}
