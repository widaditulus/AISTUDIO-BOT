package com.example

import com.example.data.bot.ApiErrorRateBreaker
import com.example.data.bot.ClockDriftGuard
import com.example.data.bot.DailyDrawdownBreaker
import com.example.data.bot.NewEntrySafetyGate
import com.example.data.bot.PublicServerClockSync
import com.example.model.BotConfig
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.VirtualWallets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Wp15bSafetyBreakersTest {

  @Test
  fun dailyDrawdownBreaker_defaultsTo3Percent_andTripsAtThreshold() {
    val start = DailyDrawdownBreaker.evaluate(
      previous = DailyDrawdownBreaker.BreakerState(),
      currentEquity = 1_000_000.0,
      nowMillis = 1_735_689_600_000L,
    )
    assertEquals(3.0, start.state.thresholdPct, 0.0)
    assertTrue(start.allowed)

    val tripped = DailyDrawdownBreaker.evaluate(
      previous = start.state,
      currentEquity = 969_000.0,
      nowMillis = 1_735_689_600_000L,
    )
    assertTrue(tripped.state.tripped)
    assertFalse(tripped.allowed)
    assertTrue(tripped.reasonDetail.contains("DAILY_DRAWDOWN_BREAKER"))
  }

  @Test
  fun clockDriftGuard_nullOffsetAndThreeFailuresAreFailClosed() {
    val guard = ClockDriftGuard()
    val unsynced = guard.evaluate(1_000L)
    assertFalse(unsynced.allowed)
    assertEquals(ClockDriftGuard.REASON_UNSYNCED, unsynced.reasonCode)
    assertNull(unsynced.offsetMs)

    guard.applyFailure()
    guard.applyFailure()
    assertFalse(guard.snapshot().failClosed)
    guard.applyFailure()
    assertTrue(guard.snapshot().failClosed)
    val failed = guard.evaluate(2_000L)
    assertFalse(failed.allowed)
    assertEquals(ClockDriftGuard.REASON_SYNC_FAILED, failed.reasonCode)
  }

  @Test
  fun clockDriftGuard_exceededOffsetBlocksNewEntries() {
    val guard = ClockDriftGuard()
    guard.applySuccess(serverTimeMs = 20_000L, localTimeMs = 10_000L, nowMillis = 10_000L)
    val check = guard.evaluate(10_000L)
    assertFalse(check.allowed)
    assertEquals(ClockDriftGuard.REASON_DRIFT, check.reasonCode)
  }

  @Test
  fun syncPublicServerClock_threeFailuresTripFailClosed() = runBlocking {
    val guard = ClockDriftGuard()
    var calls = 0
    val sync = PublicServerClockSync {
      calls += 1
      null
    }
    repeat(3) {
      assertFalse(sync.syncPublicServerClock(Exchange.INDODAX, guard, localTimeMs = 50_000L, nowMillis = 50_000L))
    }
    assertEquals(3, calls)
    assertTrue(guard.snapshot().failClosed)
    assertEquals(ClockDriftGuard.REASON_SYNC_FAILED, guard.evaluate(50_000L).reasonCode)
  }

  @Test
  fun newEntrySafetyGate_ordersClockThenDrawdownThenApi_andExemptsExitAndSafetyOrders() {
    val clock = ClockDriftGuard()
    val api = ApiErrorRateBreaker()
    repeat(5) { api.recordFailure() }
    val trippedDd = DailyDrawdownBreaker.BreakerState(
      dayKey = DailyDrawdownBreaker.wibDayKey(10_000L),
      startEquity = 100.0,
      currentEquity = 90.0,
      drawdownPct = 10.0,
      thresholdPct = 3.0,
      tripped = true,
    )

    val unsynced = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.NEW_BUY,
      clockGuard = clock,
      drawdownState = trippedDd,
      currentEquity = 90.0,
      apiBreaker = api,
      nowMillis = 10_000L,
    )
    assertFalse(unsynced.allowed)
    assertEquals("ClockDriftGuard", unsynced.blockedBy)

    clock.applySuccess(serverTimeMs = 10_100L, localTimeMs = 10_000L, nowMillis = 10_000L)
    val drawdownFirst = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.NEW_BUY,
      clockGuard = clock,
      drawdownState = trippedDd,
      currentEquity = 90.0,
      apiBreaker = api,
      nowMillis = 10_000L,
    )
    assertFalse(drawdownFirst.allowed)
    assertEquals("DailyDrawdownBreaker", drawdownFirst.blockedBy)

    val healthyDd = DailyDrawdownBreaker.BreakerState(
      dayKey = DailyDrawdownBreaker.wibDayKey(10_000L),
      startEquity = 100.0,
      currentEquity = 100.0,
      thresholdPct = 3.0,
    )
    val apiBlocked = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.NEW_BUY,
      clockGuard = clock,
      drawdownState = healthyDd,
      currentEquity = 100.0,
      apiBreaker = api,
      nowMillis = 10_000L,
    )
    assertFalse(apiBlocked.allowed)
    assertEquals("ApiErrorRateBreaker", apiBlocked.blockedBy)

    val exit = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.EXIT,
      clockGuard = ClockDriftGuard(),
      drawdownState = trippedDd,
      currentEquity = 90.0,
      apiBreaker = api,
      nowMillis = 10_000L,
    )
    val so = NewEntrySafetyGate.evaluate(
      intent = NewEntrySafetyGate.Intent.SAFETY_ORDER,
      clockGuard = ClockDriftGuard(),
      drawdownState = trippedDd,
      currentEquity = 90.0,
      apiBreaker = api,
      nowMillis = 10_000L,
    )
    assertTrue(exit.allowed)
    assertTrue(so.allowed)
  }

  @Test
  fun wiring_newBuyPathsUseGate_exitsAndSafetyOrdersDoNot() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val engine = readSource("data/bot/PaperTradingBotEngine.kt")
    assertTrue(vm.contains("evaluateNewBuySafety()"))
    assertTrue(vm.contains("path\" to \"MANUAL_BUY\"") || vm.contains("MANUAL_BUY"))
    assertTrue(vm.contains("LIVE_AUTO_BUY"))
    assertTrue(vm.contains("newEntryBlockReason = paperSafety.blockReasonForUi"))
    assertTrue(engine.contains("newEntryBlockReason"))
    val soFn = extractFunctionBody(vm, "private suspend fun executeLiveSafetyOrderIfEligible")
    val exitFn = extractFunctionBody(vm, "private suspend fun executeLiveExitsInternal")
    assertFalse(soFn.contains("evaluateNewBuySafety"))
    assertFalse(soFn.contains("NewEntrySafetyGate"))
    assertFalse(exitFn.contains("evaluateNewBuySafety"))
    assertFalse(exitFn.contains("NewEntrySafetyGate"))
  }

  @Test
  fun currentEquity_usesPaperWalletAndOpenCapital() {
    val state = BotState(
      wallets = VirtualWallets(idrAvailable = 800_000.0, idrInitialCapital = 1_000_000.0),
      config = BotConfig(targetExchange = Exchange.INDODAX),
    )
    val equity = DailyDrawdownBreaker.currentEquity(state)
    assertTrue(equity >= 800_000.0)
  }

  private fun sourceRoot(): File =
    sequenceOf(File("src/main/java/com/example"), File("app/src/main/java/com/example"))
      .firstOrNull { it.isDirectory }
      ?: error("Source root tidak ditemukan")

  private fun readSource(relativePath: String): String = File(sourceRoot(), relativePath).readText()

  private fun extractFunctionBody(source: String, functionSignaturePrefix: String): String {
    val start = source.indexOf(functionSignaturePrefix)
    assertTrue("Fungsi tidak ditemukan: $functionSignaturePrefix", start >= 0)
    val braceStart = source.indexOf('{', start)
    var depth = 0
    for (i in braceStart until source.length) {
      when (source[i]) {
        '{' -> depth++
        '}' -> {
          depth--
          if (depth == 0) return source.substring(braceStart, i + 1)
        }
      }
    }
    error("Tidak menemukan akhir fungsi $functionSignaturePrefix")
  }
}
