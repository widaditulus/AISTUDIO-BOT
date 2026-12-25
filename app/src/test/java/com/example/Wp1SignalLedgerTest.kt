package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SignalLedgerDatabaseHelper
import com.example.data.local.SignalLedgerEvaluator
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.MarketRegime
import com.example.model.OhlcvCandle
import com.example.model.SignalAuditStatus
import com.example.model.SignalHistoryEntry
import com.example.model.StrategyAccuracyRow
import com.example.model.StrategyEligibilityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WP1 [P0] — Akurasi ledger sinyal:
 * - Fill-first (no WIN/LOSS before entry is touched)
 * - Ambiguous fill candle rules (open <= entry or close >= TP for WIN; SL+TP = LOSS)
 * - Persistent filled_at (including livePrice-only fills)
 * - Expired unfilled = EXPIRED + realized_net_pct NULL; expired filled loss enters avg net
 * - DB v2 -> v3 migration preserves old rows, marks legacy, excludes from accuracy
 * - Accuracy stats are not truncated by UI limit = 40
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Wp1SignalLedgerTest {

  private val feeProfile = AppSettings().feeProfileFor(Exchange.BINANCE, "BTC/USDT")
  private val t0Ms = 1_765_000_000_000L

  private fun pendingEntry(
    id: Long = 1L,
    entryPrice: Double = 100.0,
    breakevenPrice: Double = 100.3,
    netTpPrice: Double = 102.0,
    slPrice: Double = 98.0,
    createdAtMillis: Long = t0Ms,
    filledAtMillis: Long? = null,
    isLegacy: Boolean = false,
  ) = SignalHistoryEntry(
    id = id,
    exchange = Exchange.BINANCE,
    pair = "BTC/USDT",
    timeframe = "15m",
    strategyName = "EMA Pullback Trend",
    marketRegime = MarketRegime.WEAK_BULLISH,
    entryPrice = entryPrice,
    breakevenPrice = breakevenPrice,
    netTpPrice = netTpPrice,
    slPrice = slPrice,
    createdAtMillis = createdAtMillis,
    status = SignalAuditStatus.PENDING,
    filledAtMillis = filledAtMillis,
    isLegacy = isLegacy,
  )

  private fun baseAccuracyRow(
    btWins: Int = 10,
    btLosses: Int = 5,
    avgNet: Double = 1.0,
  ) = StrategyAccuracyRow(
    strategyId = "EMA_PULLBACK_TREND",
    strategyName = "EMA Pullback Trend",
    timeframe = "15m",
    backtestBars = 100,
    regimeMatchedBars = 50,
    backtestWins = btWins,
    backtestLosses = btLosses,
    totalWins = btWins,
    totalLosses = btLosses,
    totalTrades = btWins + btLosses,
    winRatePct = if (btWins + btLosses > 0) btWins * 100.0 / (btWins + btLosses) else 0.0,
    avgNetProfitPct = avgNet,
    eligibilityStatus = StrategyEligibilityStatus.RISIKO_TINGGI,
    eligibilityReasonId = "",
  )

  @Test
  fun `unfilled order never becomes WIN or LOSS even when price passes TP`() {
    val entry = pendingEntry(entryPrice = 100.0, netTpPrice = 102.0, slPrice = 98.0)
    val rallyCandle = OhlcvCandle(
      timestampSec = (t0Ms + 60_000L) / 1000L,
      open = 101.0,
      high = 105.0,
      low = 100.5, // Never touches entry 100.0
      close = 104.0,
      volume = 100.0,
    )
    val updates = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(entry),
      candles = listOf(rallyCandle),
      livePrice = 104.0,
      feeProfile = feeProfile,
      nowMillis = t0Ms + 120_000L,
    )
    assertTrue("Unfilled order must remain untouched (PENDING)", updates.isEmpty())
  }

  @Test
  fun `filled order hitting TP on subsequent candle becomes WIN`() {
    val entry = pendingEntry(entryPrice = 100.0, netTpPrice = 102.0, slPrice = 98.0)
    val fillCandle = OhlcvCandle(
      timestampSec = (t0Ms + 60_000L) / 1000L,
      open = 101.0,
      high = 101.5,
      low = 99.8, // Touches entry 100.0
      close = 100.5,
      volume = 100.0,
    )
    val tpCandle = OhlcvCandle(
      timestampSec = (t0Ms + 120_000L) / 1000L,
      open = 100.5,
      high = 102.5, // Hits TP 102.0
      low = 100.2,
      close = 102.1,
      volume = 100.0,
    )
    val updates = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(entry),
      candles = listOf(fillCandle, tpCandle),
      livePrice = 102.1,
      feeProfile = feeProfile,
      nowMillis = t0Ms + 180_000L,
    )
    assertEquals(1, updates.size)
    assertEquals(SignalAuditStatus.WIN, updates.single().status)
    assertNotNull(updates.single().filledAtMillis)
    assertTrue((updates.single().realizedNetPct ?: 0.0) > 1.0)
  }

  @Test
  fun `fill via livePrice persists filled_at in SQLite and later TP becomes WIN`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.deleteDatabase("quantum_signal_ledger.db")
    val helper = SignalLedgerDatabaseHelper(context)

    val rowId = helper.recordSignalIfValid(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      timeframe = "15m",
      strategyName = "EMA Pullback Trend",
      marketRegime = MarketRegime.WEAK_BULLISH,
      entryPrice = 100.0,
      breakevenPrice = 100.3,
      netTpPrice = 102.0,
      slPrice = 98.0,
      createdAtMillis = t0Ms,
    )
    assertNotNull(rowId)

    // Step 1: livePrice touches entry (no candles yet) -> stays PENDING, filled_at persisted!
    val fillAtMs = t0Ms + 60_000L
    val changed1 = helper.evaluatePendingSignals(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      candles = emptyList(),
      livePrice = 99.9,
      feeProfile = feeProfile,
      nowMillis = fillAtMs,
    )
    assertEquals(1, changed1)

    val afterFill = helper.getHistory(Exchange.BINANCE, "BTC/USDT").single()
    assertEquals(SignalAuditStatus.PENDING, afterFill.status)
    assertEquals(fillAtMs, afterFill.filledAtMillis)
    assertNull(afterFill.realizedNetPct)

    // Step 2: fresh helper simulates app restart; price rallies to TP without re-touching entry -> WIN!
    helper.close()
    val restartedHelper = SignalLedgerDatabaseHelper(context)
    val rallyCandleAfterFill = OhlcvCandle(
      timestampSec = (fillAtMs + 60_000L) / 1000L,
      open = 100.5,
      high = 102.5,
      low = 100.4,
      close = 102.2,
      volume = 100.0,
    )
    val changed2 = restartedHelper.evaluatePendingSignals(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      candles = listOf(rallyCandleAfterFill),
      livePrice = 102.2,
      feeProfile = feeProfile,
      nowMillis = fillAtMs + 120_000L,
    )
    assertEquals(1, changed2)

    val afterTp = restartedHelper.getHistory(Exchange.BINANCE, "BTC/USDT").single()
    assertEquals(SignalAuditStatus.WIN, afterTp.status)
    assertEquals(fillAtMs, afterTp.filledAtMillis)
    assertTrue((afterTp.realizedNetPct ?: 0.0) > 1.0)
    restartedHelper.close()
  }

  @Test
  fun `same candle fill rules handle ambiguous candle certain WIN and SL-TP tie-breaker LOSS`() {
    val entry = pendingEntry(entryPrice = 100.0, netTpPrice = 102.0, slPrice = 98.0)

    // Ambiguous: open > entry, low <= entry, high >= TP, close < TP -> cannot prove TP happened after fill
    val ambiguousCandle = OhlcvCandle(
      timestampSec = (t0Ms + 60_000L) / 1000L,
      open = 101.0,
      high = 103.0,
      low = 99.5,
      close = 100.5,
      volume = 100.0,
    )
    val ambigUpdates = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(entry),
      candles = listOf(ambiguousCandle),
      livePrice = 100.5,
      feeProfile = feeProfile,
      nowMillis = t0Ms + 120_000L,
    )
    assertEquals(1, ambigUpdates.size)
    assertEquals(SignalAuditStatus.PENDING, ambigUpdates.single().status)
    assertEquals(ambiguousCandle.timestampSec * 1000L, ambigUpdates.single().filledAtMillis)
    assertNull(ambigUpdates.single().realizedNetPct)

    // Certain WIN #1: open <= entry && high >= TP
    val openBelowEntryCandle = OhlcvCandle(
      timestampSec = (t0Ms + 60_000L) / 1000L,
      open = 99.8,
      high = 102.5,
      low = 99.5,
      close = 100.5,
      volume = 100.0,
    )
    val win1 = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(entry),
      candles = listOf(openBelowEntryCandle),
      livePrice = 100.5,
      feeProfile = feeProfile,
      nowMillis = t0Ms + 120_000L,
    )
    assertEquals(SignalAuditStatus.WIN, win1.single().status)

    // Certain WIN #2: open > entry, low <= entry, close >= TP
    val closeAboveTpCandle = OhlcvCandle(
      timestampSec = (t0Ms + 60_000L) / 1000L,
      open = 101.0,
      high = 103.0,
      low = 99.5,
      close = 102.2,
      volume = 100.0,
    )
    val win2 = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(entry),
      candles = listOf(closeAboveTpCandle),
      livePrice = 102.2,
      feeProfile = feeProfile,
      nowMillis = t0Ms + 120_000L,
    )
    assertEquals(SignalAuditStatus.WIN, win2.single().status)

    // Both SL and TP on same candle -> LOSS (conservative tie-breaker)
    val slAndTpCandle = OhlcvCandle(
      timestampSec = (t0Ms + 60_000L) / 1000L,
      open = 99.5,
      high = 103.0,
      low = 97.5,
      close = 102.5,
      volume = 100.0,
    )
    val tieLoss = SignalLedgerEvaluator.evaluatePendingEntries(
      pendingEntries = listOf(entry),
      candles = listOf(slAndTpCandle),
      livePrice = 102.5,
      feeProfile = feeProfile,
      nowMillis = t0Ms + 120_000L,
    )
    assertEquals(SignalAuditStatus.LOSS, tieLoss.single().status)
    assertTrue((tieLoss.single().realizedNetPct ?: 0.0) < 0.0)
  }

  @Test
  fun `expired unfilled has NULL realized_net_pct while expired filled loss enters avg net`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.deleteDatabase("quantum_signal_ledger.db")
    val helper = SignalLedgerDatabaseHelper(context)

    val unfilledId = helper.recordSignalIfValid(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      timeframe = "15m",
      strategyName = "EMA Pullback Trend",
      marketRegime = MarketRegime.WEAK_BULLISH,
      entryPrice = 100.0,
      breakevenPrice = 100.3,
      netTpPrice = 102.0,
      slPrice = 98.0,
      createdAtMillis = t0Ms,
    )
    assertNotNull(unfilledId)

    // Unfilled order expires after 49h with price staying above entry -> realized_net_pct must be SQL NULL
    val expiredAt = t0Ms + 49L * 3600_000L
    helper.evaluatePendingSignals(
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      candles = listOf(OhlcvCandle((t0Ms + 60_000L) / 1000L, 101.0, 101.5, 100.5, 101.0, 50.0)),
      livePrice = 101.0,
      feeProfile = feeProfile,
      nowMillis = expiredAt,
    )
    val unfilledAfter = helper.getHistory(Exchange.BINANCE, "BTC/USDT").single()
    assertEquals(SignalAuditStatus.EXPIRED, unfilledAfter.status)
    assertNull("Unfilled expired realized_net_pct must be NULL", unfilledAfter.realizedNetPct)
    assertNull(unfilledAfter.filledAtMillis)

    // Verify SQLite column itself is truly NULL (not 0.0)
    helper.readableDatabase.rawQuery("SELECT realized_net_pct FROM signal_history WHERE id = ?", arrayOf(unfilledId.toString())).use { c ->
      assertTrue(c.moveToFirst())
      assertTrue("SQLite realized_net_pct must be SQL NULL", c.isNull(0))
    }
    helper.close()

    // Filled expired loss enters avgNetProfitPct in mergeAccuracyWithLiveLedger
    val filledExpiredLoss = pendingEntry(
      id = 2L,
      filledAtMillis = t0Ms + 60_000L,
    ).copy(
      status = SignalAuditStatus.EXPIRED,
      realizedNetPct = -2.0,
      resolvedAtMillis = expiredAt,
    )
    val unfilledExpired = unfilledAfter.copy(id = 3L)

    val row = baseAccuracyRow(btWins = 1, btLosses = 1, avgNet = 1.0) // btSum = 2.0
    val merged = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(
      backtestRows = listOf(row),
      history = listOf(filledExpiredLoss, unfilledExpired),
    ).single()
    // avgNet must include filledExpiredLoss (-2.0): (2.0 + (-2.0)) / (2 + 1) = 0.0, NOT 1.0
    assertEquals(0.0, merged.avgNetProfitPct, 1e-6)
    assertEquals(-2.0, merged.avgRealizedNetPct, 1e-6)
  }

  @Test
  fun `db v2 to v3 migration preserves old rows marks them legacy and excludes from accuracy`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.deleteDatabase("migration_v3_test.db")
    val db: SQLiteDatabase = context.openOrCreateDatabase("migration_v3_test.db", Context.MODE_PRIVATE, null)
    db.execSQL(
      """
      CREATE TABLE signal_history (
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
        resolved_reason TEXT
      )
      """.trimIndent(),
    )
    db.execSQL(
      """
      INSERT INTO signal_history
        (exchange, pair, timeframe, strategy_name, market_regime,
         entry_price, breakeven_price, net_tp_price, sl_price, created_at, status, realized_net_pct)
      VALUES ('BINANCE', 'BTC/USDT', '15m', 'EMA Pullback Trend', 'WEAK_BULLISH',
              100.0, 100.3, 102.0, 98.0, 1234, 'WIN', 1.9)
      """.trimIndent(),
    )

    val helper = SignalLedgerDatabaseHelper(context)
    helper.migrate(db, 2, 3)

    // Verify columns exist
    val columns = mutableSetOf<String>()
    db.rawQuery("PRAGMA table_info(signal_history)", null).use { c ->
      val idx = c.getColumnIndex("name")
      while (c.moveToNext()) columns += c.getString(idx)
    }
    assertTrue(columns.contains("filled_at"))
    assertTrue(columns.contains("is_legacy"))

    // Verify old row is NOT deleted and IS marked is_legacy = 1
    db.rawQuery("SELECT COUNT(*), MAX(is_legacy), MAX(realized_net_pct) FROM signal_history", null).use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
      assertEquals(1, c.getInt(1))
      assertEquals(1.9, c.getDouble(2), 0.0)
    }

    // Re-running migrate idempotently keeps v3 rows untouched
    db.execSQL(
      """
      INSERT INTO signal_history
        (exchange, pair, timeframe, strategy_name, market_regime,
         entry_price, breakeven_price, net_tp_price, sl_price, created_at, status, realized_net_pct, is_legacy)
      VALUES ('BINANCE', 'BTC/USDT', '15m', 'EMA Pullback Trend', 'WEAK_BULLISH',
              100.0, 100.3, 102.0, 98.0, 5678, 'LOSS', -2.0, 0)
      """.trimIndent(),
    )
    helper.migrate(db, 2, 3)
    db.rawQuery("SELECT is_legacy FROM signal_history WHERE created_at = 5678", null).use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(0, c.getInt(0))
    }

    // mergeAccuracyWithLiveLedger excludes legacy rows
    val legacyEntry = pendingEntry(id = 1L, isLegacy = true).copy(
      status = SignalAuditStatus.WIN,
      realizedNetPct = 5.0,
    )
    val freshEntry = pendingEntry(id = 2L, isLegacy = false).copy(
      status = SignalAuditStatus.LOSS,
      realizedNetPct = -1.5,
    )
    val row = baseAccuracyRow(btWins = 0, btLosses = 0, avgNet = 0.0)
    val merged = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(
      backtestRows = listOf(row),
      history = listOf(legacyEntry, freshEntry),
    ).single()
    assertEquals(0, merged.liveWins)
    assertEquals(1, merged.liveLosses)
    assertEquals(1, merged.totalResolved)

    db.close()
    helper.close()
    context.deleteDatabase("migration_v3_test.db")
  }

  @Test
  fun `accuracy stats query is not truncated by ui limit 40`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.deleteDatabase("quantum_signal_ledger.db")
    val helper = SignalLedgerDatabaseHelper(context)

    for (i in 0 until 45) {
      val id = helper.recordSignalIfValid(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        timeframe = "15m",
        strategyName = "EMA Pullback Trend",
        marketRegime = MarketRegime.WEAK_BULLISH,
        entryPrice = 100.0 + i,
        breakevenPrice = 100.3 + i,
        netTpPrice = 102.0 + i,
        slPrice = 98.0 + i,
        createdAtMillis = t0Ms + i * 3600_000L,
        dedupWindowMillis = 0L,
      )
      assertNotNull(id)
    }

    val uiHistory = helper.getHistory(Exchange.BINANCE, "BTC/USDT", limit = 40)
    val fullAccuracyHistory = helper.getAllForAccuracy(Exchange.BINANCE, "BTC/USDT")
    assertEquals(40, uiHistory.size)
    assertEquals(45, fullAccuracyHistory.size)
    assertFalse(fullAccuracyHistory.any { it.isLegacy })
    helper.close()
  }
}
