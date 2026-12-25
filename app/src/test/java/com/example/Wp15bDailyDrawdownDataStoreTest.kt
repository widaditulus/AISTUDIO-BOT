package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.bot.DailyDrawdownBreaker
import com.example.data.local.SettingsDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Wp15bDailyDrawdownDataStoreTest {

  @Test
  fun missingKeys_defaultThresholdIs3Percent() {
    assertEquals(3.0, DailyDrawdownBreaker.DEFAULT_THRESHOLD_PCT, 0.0)
    assertEquals(3.0, DailyDrawdownBreaker.BreakerState().thresholdPct, 0.0)
    assertFalse(DailyDrawdownBreaker.BreakerState().tripped)
  }

  @Test
  fun breakerState_survivesRoundTrip_andUnchangedSaveIsIdempotent() = runBlocking {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    val state = DailyDrawdownBreaker.BreakerState(
      dayKey = "2026-12-24",
      startEquity = 1_000_000.0,
      currentEquity = 960_000.0,
      drawdownPct = 4.0,
      thresholdPct = 3.0,
      tripped = true,
      updatedAtMillis = 1234L,
    )
    store.saveDailyDrawdownBreaker(state)
    val loaded = store.loadDailyDrawdownBreaker()
    assertEquals("2026-12-24", loaded.dayKey)
    assertEquals(1_000_000.0, loaded.startEquity, 0.0)
    assertEquals(960_000.0, loaded.currentEquity, 0.0)
    assertEquals(4.0, loaded.drawdownPct, 0.0)
    assertEquals(3.0, loaded.thresholdPct, 0.0)
    assertTrue(loaded.tripped)
    store.saveDailyDrawdownBreaker(loaded)
    val again = store.loadDailyDrawdownBreaker()
    assertEquals(loaded, again)
    // Existing bot prefs remain readable after breaker writes.
    store.appDataFlow.first()
    Unit
  }
}
