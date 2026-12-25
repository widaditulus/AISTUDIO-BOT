package com.example

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SignalLedgerDatabaseHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SignalLedgerMigrationTest {

  @Test
  fun `schema migration keeps old signal rows and adds the v2 column`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    context.deleteDatabase("migration_test.db")
    val db: SQLiteDatabase = context.openOrCreateDatabase("migration_test.db", Context.MODE_PRIVATE, null)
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
        realized_net_pct REAL
      )
      """.trimIndent(),
    )
    db.execSQL(
      """
      INSERT INTO signal_history
        (exchange, pair, timeframe, strategy_name, market_regime,
         entry_price, breakeven_price, net_tp_price, sl_price, created_at, status, realized_net_pct)
      VALUES ('INDODAX', 'BTC/IDR', '15m', 'Sniper', 'SIDEWAYS_RANGING',
              100.0, 101.0, 102.0, 99.0, 1234, 'WIN', 1.5)
      """.trimIndent(),
    )

    val helper = SignalLedgerDatabaseHelper(context)
    helper.migrate(db, 1, 2)

    db.rawQuery("SELECT COUNT(*), MAX(entry_price), MAX(realized_net_pct) FROM signal_history", null).use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
      assertEquals(100.0, c.getDouble(1), 0.0)
      assertEquals(1.5, c.getDouble(2), 0.0)
    }
    val columns = mutableSetOf<String>()
    db.rawQuery("PRAGMA table_info(signal_history)", null).use { c ->
      val idx = c.getColumnIndex("name")
      while (c.moveToNext()) columns += c.getString(idx)
    }
    assertTrue(columns.contains("resolved_reason"))
    db.rawQuery(
      "SELECT COUNT(*) FROM sqlite_master WHERE type='index' AND name='idx_signal_history_resolved'",
      null,
    ).use { c ->
      assertTrue(c.moveToFirst())
      assertEquals(1, c.getInt(0))
    }

    db.close()
    context.deleteDatabase("migration_test.db")
  }
}
