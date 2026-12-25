package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.BOT_MACRO_TIMEFRAME
import com.example.data.bot.AntriBuyPlanner
import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.ExternalTradeHistoryFetchResult
import com.example.data.bot.ExternalTradeHistorySync
import com.example.data.bot.MakerFirstLiveGate
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.RawLiquidityEngine
import com.example.data.local.SettingsDataStore
import com.example.data.network.AllowedTradeOnlyAction
import com.example.data.network.TradeOnlySecurityGuard
import com.example.model.BotState
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.ExternalTradeRecord
import com.example.model.MacroTimeframe
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.TradeSource
import java.io.File
import java.math.BigDecimal
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Fase 1 — Trade History Sync (read-only detection).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TradeHistorySyncPhase1Test {

  @Test
  fun allowlist_acceptsReadOnlyTradeHistoryEndpoints_andRejectsWriteOrWithdraw() {
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.binance.com/api/v3/myTrades?symbol=BTCUSDT&startTime=1",
      AllowedTradeOnlyAction.READ_TRADE_HISTORY,
      httpMethod = "GET",
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.huobi.pro/v1/order/matchresults?symbol=btcusdt&start-time=1",
      AllowedTradeOnlyAction.READ_TRADE_HISTORY,
      httpMethod = "GET",
    )
    // Fase 2: Indodax migrated from the deprecated tapi method to GET /api/v2/myTrades.
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://indodax.com/api/v2/myTrades?pair=btc_idr&limit=1000",
      AllowedTradeOnlyAction.READ_TRADE_HISTORY,
      httpMethod = "GET",
    )
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://indodax.com/tapi",
        AllowedTradeOnlyAction.READ_TRADE_HISTORY,
        indodaxMethod = "tradeHistory",
        httpMethod = "POST",
      )
    }

    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.binance.com/api/v3/myTrades?symbol=BTCUSDT",
        AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
        httpMethod = "GET",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.binance.com/sapi/v1/capital/withdraw/apply",
        AllowedTradeOnlyAction.READ_TRADE_HISTORY,
        httpMethod = "GET",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://indodax.com/tapi",
        AllowedTradeOnlyAction.READ_TRADE_HISTORY,
        indodaxMethod = "withdrawCoin",
        httpMethod = "POST",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.huobi.pro/v1/dw/withdraw/api/create",
        AllowedTradeOnlyAction.READ_TRADE_HISTORY,
        httpMethod = "POST",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.binance.com.evil.test/api/v3/myTrades",
        AllowedTradeOnlyAction.READ_TRADE_HISTORY,
        httpMethod = "GET",
      )
    }
  }

  @Test
  fun parser_normalizesIndodaxPairAndFeeUnits_andMarksExternalSource() {
    assertEquals("BTC/IDR", ExternalTradeHistorySync.toCanonicalPair("btc_idr", Exchange.INDODAX))
    assertEquals("BTC/IDR", ExternalTradeHistorySync.toCanonicalPair("BTC/IDR", Exchange.INDODAX))
    assertEquals("btc_idr", ExternalTradeHistorySync.toIndodaxApiPair("BTC/IDR"))
    assertEquals("BTC/USDT", ExternalTradeHistorySync.toCanonicalPair("BTCUSDT", Exchange.BINANCE))
    assertEquals("BTC/USDT", ExternalTradeHistorySync.toCanonicalPair("btcusdt", Exchange.HTX))

    val buyJson = """
      {"success":1,"return":{"trades":[{
        "trade_id":"t-buy-1","order_id":"o-buy-1","type":"buy",
        "btc":"0.01000000","price":"1000000000","fee":"0.00003000","trade_time":"1700000000"
      }]}}
    """.trimIndent()
    val buy = ExternalTradeHistorySync.parseIndodaxTradeHistory(buyJson, "btc_idr")
    assertTrue(buy.isUsable)
    val buyTrade = buy.trades.single()
    assertEquals(TradeSource.EXTERNAL_EXCHANGE, buyTrade.source)
    assertEquals("BTC/IDR", buyTrade.pair)
    assertEquals("BUY", buyTrade.side)
    assertEquals(0, BigDecimal("0.01000000").compareTo(buyTrade.grossBaseQty))
    assertEquals(0, BigDecimal("0.00003000").compareTo(buyTrade.feeBase))
    assertEquals(0, BigDecimal.ZERO.compareTo(buyTrade.feeQuote))
    assertEquals("BTC", buyTrade.feeCurrency)
    assertEquals(0, BigDecimal("0.00997000").compareTo(buyTrade.netBaseQty))
    assertEquals(1_700_000_000_000L, buyTrade.timestampMs)

    val sellJson = """
      {"success":1,"return":{"trades":[{
        "trade_id":"t-sell-1","order_id":"o-sell-1","type":"sell",
        "btc":"0.01000000","price":"1000000000","fee":"25000","trade_time":"1700000100"
      }]}}
    """.trimIndent()
    val sell = ExternalTradeHistorySync.parseIndodaxTradeHistory(sellJson, "BTC/IDR")
    assertTrue(sell.isUsable)
    val sellTrade = sell.trades.single()
    assertEquals(TradeSource.EXTERNAL_EXCHANGE, sellTrade.source)
    assertEquals("SELL", sellTrade.side)
    assertEquals(0, BigDecimal.ZERO.compareTo(sellTrade.feeBase))
    assertEquals(0, BigDecimal("25000").compareTo(sellTrade.feeQuote))
    assertEquals("IDR", sellTrade.feeCurrency)
    assertEquals(0, BigDecimal("0.01000000").compareTo(sellTrade.netBaseQty))
  }

  @Test
  fun rollingCap_keepsNewestIdsAndEvictsOldest() {
    val ids = (1..1200).map { "id-$it" }
    val capped = ExternalTradeHistorySync.capNewestIds(ids)
    assertEquals(ExternalTradeHistorySync.MAX_ADOPTED_EXTERNAL_TRADE_IDS_PER_PAIR, capped.size)
    assertEquals("id-701", capped.first())
    assertEquals("id-1200", capped.last())
    assertFalse(capped.contains("id-1"))
    assertFalse(capped.contains("id-700"))
    assertTrue(capped.contains("id-701"))
  }

  @Test
  fun rollingCap_persistsThroughDataStore() = runBlocking {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    val key = ExternalTradeHistorySync.storageKey(Exchange.INDODAX, "BTC/IDR")
    val ids = (1..1200).map { "persist-$it" }
    store.saveBotState(
      BotState(
        adoptedExternalTradeIdsByKey = mapOf(key to ids),
        lastSyncedTradeTimeMsByKey = mapOf(key to 1_700_000_000_000L),
        openPositionsCorruptRaw = "quarantine-keep",
      ),
    )
    val loaded = store.appDataFlow.first().botState
    val persisted = loaded.adoptedExternalTradeIdsByKey[key].orEmpty()
    assertEquals(ExternalTradeHistorySync.MAX_ADOPTED_EXTERNAL_TRADE_IDS_PER_PAIR, persisted.size)
    assertEquals("persist-701", persisted.first())
    assertEquals("persist-1200", persisted.last())
    assertEquals(1_700_000_000_000L, loaded.lastSyncedTradeTimeMsByKey[key])
    assertEquals("quarantine-keep", loaded.openPositionsCorruptRaw)
  }

  @Test
  fun filter_excludesTradesAlreadyKnownToBotOrAdopted() {
    val knownPending = sampleTrade(orderId = "bot-order-1", tradeId = "ext-1")
    val knownClosed = sampleTrade(orderId = "closed-order-9", tradeId = "ext-2")
    val adopted = sampleTrade(orderId = "manual-3", tradeId = "adopted-3")
    val fresh = sampleTrade(orderId = "manual-4", tradeId = "fresh-4")
    val key = ExternalTradeHistorySync.storageKey(Exchange.INDODAX, "BTC/IDR")
    val state = BotState(
      pendingOrders = listOf(
        PendingOrder(
          clientOrderId = "bot-order-1",
          exchange = Exchange.INDODAX,
          pair = "BTC/IDR",
          side = "BUY",
          createdAtMillis = 1L,
        ),
      ),
      closedTrades = listOf(
        ClosedTradeRecord(
          id = "c1",
          exchange = Exchange.INDODAX,
          pair = "BTC/IDR",
          entryPrice = 1.0,
          exitPrice = 2.0,
          coinQty = 0.1,
          capitalAllocated = 1.0,
          grossProceeds = 2.0,
          entryFeeTax = 0.0,
          exitFeeTax = 0.0,
          totalFeeTax = 0.0,
          grossPnlValue = 1.0,
          netPnlValue = 1.0,
          netPnlPct = 1.0,
          exitReason = "TP",
          closedAtLabel = "x",
          closedAtMillis = 2L,
          orderId = "closed-order-9",
        ),
      ),
      adoptedExternalTradeIdsByKey = mapOf(key to listOf("adopted-3")),
    )
    val filtered = ExternalTradeHistorySync.filterUnknownExternalTrades(
      listOf(knownPending, knownClosed, adopted, fresh),
      state,
    )
    assertEquals(listOf("fresh-4"), filtered.map { it.tradeId })
    val again = ExternalTradeHistorySync.filterUnknownExternalTrades(filtered, state)
    assertEquals(filtered, again)
  }

  @Test
  fun failClosed_fetchFailureOrInvalidTimestamp_leavesPositionsAndWatermarkUntouched() {
    val pos = livePosition(qty = 1.25, gate = "RECONCILE_REQUIRED")
    val key = ExternalTradeHistorySync.storageKey(Exchange.BINANCE, "BTC/USDT")
    val previousDetected = listOf(sampleTrade(exchange = Exchange.BINANCE, pair = "BTC/USDT", tradeId = "old-1"))
    val state = BotState(
      openPositions = listOf(pos),
      lastSyncedTradeTimeMsByKey = mapOf(key to 1_700_000_000_000L),
      detectedExternalTrades = previousDetected,
    )

    val failed = ExternalTradeHistorySync.applyPairSyncResult(
      state = state,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      fetch = ExternalTradeHistoryFetchResult(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        success = false,
        errorMessage = "timeout",
      ),
    )
    assertEquals(state, failed)
    assertEquals(1.25, failed.openPositions.single().acquiredCoinQty, 0.0)
    assertEquals("RECONCILE_REQUIRED", failed.openPositions.single().lastSellGateStatus)
    assertTrue(failed.openPositions.single().qtyMismatch)
    assertEquals(1_700_000_000_000L, failed.lastSyncedTradeTimeMsByKey[key])
    assertEquals(previousDetected, failed.detectedExternalTrades)

    val invalidTsJson = """
      [{"symbol":"BTCUSDT","id":11,"orderId":22,"price":"100.0","qty":"0.1",
        "commission":"0.0001","commissionAsset":"BTC","time":0,"isBuyer":true}]
    """.trimIndent()
    val parsed = ExternalTradeHistorySync.parseBinanceMyTrades(invalidTsJson, "BTC/USDT")
    assertTrue(parsed.hasInvalidTimestamp)
    val afterInvalid = ExternalTradeHistorySync.applyPairSyncResult(
      state = state,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      fetch = ExternalTradeHistoryFetchResult(
        exchange = Exchange.BINANCE,
        pair = "BTC/USDT",
        success = parsed.isUsable,
        parse = parsed,
      ),
    )
    assertEquals(state, afterInvalid)
    assertEquals(1.25, afterInvalid.openPositions.single().acquiredCoinQty, 0.0)
    assertEquals("RECONCILE_REQUIRED", afterInvalid.openPositions.single().lastSellGateStatus)
    assertEquals(1_700_000_000_000L, afterInvalid.lastSyncedTradeTimeMsByKey[key])
  }

  @Test
  fun viewModel_fetchesTradeHistoryOutsideMutex_andUiHasNoAdoptButton() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val sync = extractFunctionBody(vm, "private suspend fun syncExternalTradeHistoryInternal")
    val fetchIdx = sync.indexOf("fetchSpotTradeHistory")
    val mutexIdx = sync.indexOf("botMutationMutex.withLock")
    assertTrue("Fetch riwayat harus ada", fetchIdx >= 0)
    assertTrue("Mutex harus ada", mutexIdx >= 0)
    assertTrue("I/O tradeHistory harus di luar botMutationMutex", fetchIdx < mutexIdx)
    assertTrue(sync.contains("_uiState.value.botState"))
    assertFalse(sync.contains("acquiredCoinQty"))
    assertFalse(sync.contains("averageEntryPrice"))
    val ui = readSource("ui/screens/bot/BotControlSection.kt")
    assertTrue(ui.contains("Terdeteksi"))
    assertTrue(ui.contains("transaksi manual di bursa"))
    assertFalse(ui.contains("auto-adopt") || ui.contains("Auto-Adopt"))
    // Fase 2 supersedes the Fase 1 no-adopt UI: explicit one-click adopt/ignore with confirmation.
    assertTrue(ui.contains("Adopsi ke Posisi Bot"))
    assertTrue(ui.contains("Konfirmasi Adopsi"))
    assertTrue(ui.contains("Abaikan"))
  }

  @Test
  fun absoluteInvariantsRemainIntact() {
    assertFalse(MakerFirstLiveGate.ENABLED)
    assertEquals(0.80, MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT, 0.0)
    assertEquals(listOf(20, 20, 30, 30), CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT.toList())
    assertEquals(listOf(40.0, 40.0, 20.0), AntriBuyPlanner.LEVEL_ALLOCATION_PCT)
    assertEquals(MacroTimeframe.D1, BOT_MACRO_TIMEFRAME)
    assertEquals(1.5, RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR, 0.0)
    val vm = readSource("ui/QuantPulseViewModel.kt")
    assertFalse(vm.contains("FuturesOrder"))
    val guard = readSource("data/network/LiveSpotTradingClient.kt")
    assertTrue(guard.contains("object TradeOnlySecurityGuard"))
    assertTrue(guard.contains("READ_TRADE_HISTORY"))
    assertTrue(guard.contains("/api/v3/myTrades"))
    assertTrue(guard.contains("/v1/order/matchresults"))
    // Fase 2: legacy Indodax method removed from the allowlist; v2 endpoint required.
    assertTrue(guard.contains("/api/v2/myTrades"))
    assertFalse(guard.contains("\"tradeHistory\""))
  }

  private fun sampleTrade(
    exchange: Exchange = Exchange.INDODAX,
    pair: String = "BTC/IDR",
    orderId: String = "o1",
    tradeId: String = "t1",
  ): ExternalTradeRecord = ExternalTradeRecord(
    exchange = exchange,
    pair = pair,
    side = "BUY",
    price = BigDecimal("100"),
    grossBaseQty = BigDecimal("0.1"),
    netBaseQty = BigDecimal("0.1"),
    feeBase = BigDecimal.ZERO,
    feeQuote = BigDecimal.ZERO,
    feeCurrency = "",
    timestampMs = 1_700_000_000_000L,
    orderId = orderId,
    tradeId = tradeId,
    source = TradeSource.EXTERNAL_EXCHANGE,
  )

  private fun livePosition(qty: Double, gate: String): OpenPosition = OpenPosition(
    id = "pos-live-1",
    exchange = Exchange.BINANCE,
    pair = "BTC/USDT",
    entryPrice = 100.0,
    currentPrice = 100.0,
    breakEvenPrice = 101.0,
    capitalAllocated = 125.0,
    acquiredCoinQty = qty,
    entryFeeAndTaxPaid = 0.1,
    roundTripFeeTaxPct = 0.2,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "now",
    isLiveOrder = true,
    lastSellGateStatus = gate,
    qtyMismatch = true,
  )

  private fun readSource(relativeUnderJava: String): String {
    val candidates = listOf(
      File("src/main/java/com/example/$relativeUnderJava"),
      File("app/src/main/java/com/example/$relativeUnderJava"),
    )
    return candidates.first { it.isFile }.readText()
  }

  private fun extractFunctionBody(source: String, signature: String): String {
    val start = source.indexOf(signature)
    require(start >= 0) { "missing $signature" }
    val brace = source.indexOf('{', start)
    var depth = 0
    for (i in brace until source.length) {
      when (source[i]) {
        '{' -> depth++
        '}' -> {
          depth--
          if (depth == 0) return source.substring(brace, i + 1)
        }
      }
    }
    error("unbalanced $signature")
  }
}
