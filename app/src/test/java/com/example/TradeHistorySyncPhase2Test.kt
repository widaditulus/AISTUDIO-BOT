package com.example

import com.example.data.BOT_MACRO_TIMEFRAME
import com.example.data.bot.AntriBuyPlanner
import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.ExternalTradeDustThreshold
import com.example.data.bot.ExternalTradeHistorySync
import com.example.data.bot.MakerFirstLiveGate
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.RawLiquidityEngine
import com.example.data.network.AllowedTradeOnlyAction
import com.example.data.network.TradeOnlySecurityGuard
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.ExternalTradeRecord
import com.example.model.MacroTimeframe
import com.example.model.OpenPosition
import com.example.model.TradeSource
import java.io.File
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Fase 2 — Trade History Sync: adopsi/abaikan trade eksternal (1-klik).
 * Pure-function adoption uses BigDecimal; fail-closed on invalid/duplicate trades.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class TradeHistorySyncPhase2Test {

  // Skenario 1: allowlist menolak tradeHistory lama, mengizinkan GET /api/v2/myTrades.
  @Test
  fun allowlist_rejectsLegacyTradeHistory_andAllowsIndodaxMyTradesV2Get() {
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
        "https://indodax.com/api/v2/myTrades?pair=btc_idr",
        AllowedTradeOnlyAction.READ_TRADE_HISTORY,
        httpMethod = "POST",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "http://indodax.com/api/v2/myTrades?pair=btc_idr",
        AllowedTradeOnlyAction.READ_TRADE_HISTORY,
        httpMethod = "GET",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://indodax.com.evil.test/api/v2/myTrades?pair=btc_idr",
        AllowedTradeOnlyAction.READ_TRADE_HISTORY,
        httpMethod = "GET",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://indodax.com/api/v2/myTrades?pair=btc_idr",
        AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
        httpMethod = "GET",
      )
    }
    val client = readSource("data/network/LiveSpotTradingClient.kt")
    assertTrue(client.contains("/api/v2/myTrades"))
    assertFalse(client.contains("\"tradeHistory\""))
  }

  // Skenario 2: parser v2 menormalkan pair btc_idr <-> BTC/IDR serta fee BUY (base) & SELL (quote).
  @Test
  fun parserV2_normalizesPairAndBuySellFeeUnits() {
    val arrayJson = """
      [
        {"trade_id":"v2-buy-1","order_id":"o-buy-1","pair":"btc_idr","type":"buy",
         "amount":"0.01000000","price":"1000000000","fee":"0.00003000","timestamp":"1700000000"},
        {"trade_id":"v2-sell-1","order_id":"o-sell-1","pair":"BTC/IDR","type":"sell",
         "amount":"0.01000000","price":"1000000000","fee":"25000","trade_time":"1700000100"}
      ]
    """.trimIndent()
    val parsed = ExternalTradeHistorySync.parseIndodaxMyTradesV2(arrayJson, "btc_idr")
    assertTrue(parsed.isUsable)
    assertEquals(2, parsed.trades.size)
    val buy = parsed.trades[0]
    assertEquals("BTC/IDR", buy.pair)
    assertEquals("BUY", buy.side)
    assertEquals(0, BigDecimal("0.00003000").compareTo(buy.feeBase))
    assertEquals(0, BigDecimal.ZERO.compareTo(buy.feeQuote))
    assertEquals("BTC", buy.feeCurrency)
    assertEquals(0, BigDecimal("0.00997000").compareTo(buy.netBaseQty))
    assertEquals(1_700_000_000_000L, buy.timestampMs)
    val sell = parsed.trades[1]
    assertEquals("BTC/IDR", sell.pair)
    assertEquals("SELL", sell.side)
    assertEquals(0, BigDecimal.ZERO.compareTo(sell.feeBase))
    assertEquals(0, BigDecimal("25000").compareTo(sell.feeQuote))
    assertEquals("IDR", sell.feeCurrency)

    // Envelope lama tetap terbaca lewat parser v2 (kompatibilitas Fase 1).
    val envelopeJson = """
      {"success":1,"return":{"trades":[{
        "trade_id":"env-buy-1","order_id":"o-env-1","type":"buy",
        "btc":"0.01000000","price":"1000000000","fee":"0.00003000","trade_time":"1700000000"
      }]}}
    """.trimIndent()
    val env = ExternalTradeHistorySync.parseIndodaxMyTradesV2(envelopeJson, "BTC/IDR")
    assertTrue(env.isUsable)
    assertEquals("env-buy-1", env.trades.single().tradeId)
    assertEquals("BTC/IDR", env.trades.single().pair)
  }

  // Skenario 3: adopsi BUY eksternal pada posisi aktif (weighted avg BigDecimal, fee, lantai NO_LOSS).
  @Test
  fun adoptBuy_existingPosition_weightedAverageFeeAccumulationAndNoLossFloorShift() {
    val existing = livePosition(
      qty = 2.0,
      entryPrice = 100.0,
      capitalAllocated = 200.0,
      entryFee = 0.4,
      breakEven = 101.0,
      minExit = 102.0,
    )
    val trade = externalTrade(
      side = "BUY",
      price = "120",
      grossQty = "1.0",
      netQty = "0.998",
      feeBase = BigDecimal("0.002"),
      feeQuote = BigDecimal.ZERO,
      feeCurrency = "BTC",
      tradeId = "ext-buy-merge-1",
    )
    val key = ExternalTradeHistorySync.storageKey(Exchange.INDODAX, "BTC/IDR")
    val state = BotState(
      openPositions = listOf(existing),
      detectedExternalTrades = listOf(trade),
      openPositionsCorruptRaw = "quarantine-keep",
    )

    val preview = ExternalTradeHistorySync.previewExternalAdoption(state, trade)
    assertEquals(0, BigDecimal("2.0").compareTo(preview!!.qtyBefore))
    assertEquals(0, BigDecimal("2.998").compareTo(preview.qtyAfter))
    assertEquals(0, BigDecimal("100.0").compareTo(preview.avgBefore))
    assertEquals(106.6577, preview.avgAfter.toDouble(), 0.001)
    assertEquals(108.7909, preview.minProfitableExitAfter, 0.001)

    val adopted = ExternalTradeHistorySync.adoptExternalTrade(state, trade)
    val pos = adopted.openPositions.single()
    assertEquals(2.998, pos.acquiredCoinQty, 1e-9)
    assertEquals(106.6577, pos.entryPrice, 0.001)
    // Fee riil BUY (base) dinormalkan ke quote: 0.002 BTC * 120 = 0.24 IDR-quote -> 0.4 + 0.24.
    assertEquals(0.64, pos.entryFeeAndTaxPaid, 1e-9)
    // Kapital bertambah sebesar belanja kotor: 1.0 * 120.
    assertEquals(320.0, pos.capitalAllocated, 1e-9)
    // Lantai NO_LOSS_SELL (+0,80% net) bergeser proporsional mengikuti avgEntryBaru.
    assertEquals(108.7909, pos.minProfitableExitPrice, 0.001)
    assertTrue(pos.minProfitableExitPrice > existing.minProfitableExitPrice)
    assertEquals(listOf("ext-buy-merge-1"), adopted.adoptedExternalTradeIdsByKey[key])
    assertTrue(adopted.detectedExternalTrades.isEmpty())
    assertEquals(trade.timestampMs, adopted.lastSyncedTradeTimeMsByKey[key])
    assertEquals("quarantine-keep", adopted.openPositionsCorruptRaw)
  }

  // Skenario 4: adopsi BUY pada pair kosong -> posisi tracking baru EXTERNAL_EXCHANGE.
  @Test
  fun adoptBuy_emptyPair_createsTrackingPositionMarkedExternal() {
    val trade = externalTrade(
      side = "BUY",
      price = "100",
      grossQty = "0.5",
      netQty = "0.499",
      feeBase = BigDecimal("0.001"),
      feeQuote = BigDecimal.ZERO,
      feeCurrency = "BTC",
      tradeId = "ext-buy-new-1",
    )
    val adopted = ExternalTradeHistorySync.adoptExternalTrade(
      BotState(detectedExternalTrades = listOf(trade)),
      trade,
    )
    val pos = adopted.openPositions.single()
    assertEquals(TradeSource.EXTERNAL_EXCHANGE, pos.source)
    assertTrue(pos.isLiveOrder)
    assertEquals(Exchange.INDODAX, pos.exchange)
    assertEquals("BTC/IDR", pos.pair)
    assertEquals(100.0, pos.entryPrice, 0.0)
    assertEquals(0.499, pos.acquiredCoinQty, 1e-12)
    assertEquals(50.0, pos.capitalAllocated, 1e-9)
    assertEquals(0.1, pos.entryFeeAndTaxPaid, 1e-9)
    assertEquals("ext-buy-new-1", pos.clientOrderId)
    assertTrue(pos.breakEvenPrice > pos.entryPrice)
    assertTrue(pos.minProfitableExitPrice > pos.breakEvenPrice)
    assertTrue(adopted.detectedExternalTrades.isEmpty())
  }

  // Skenario 5: adopsi SELL eksternal -> pengurangan proporsional & penutupan dust.
  @Test
  fun adoptSell_reducesProportionally_andClosesDustBelowMinNotional() {
    val existing = livePosition(
      qty = 2.0,
      entryPrice = 100.0,
      capitalAllocated = 200.0,
      entryFee = 0.4,
      breakEven = 101.0,
      minExit = 102.0,
    )
    val state = BotState(openPositions = listOf(existing))

    val partial = externalTrade(
      side = "SELL",
      price = "110",
      grossQty = "0.5",
      netQty = "0.5",
      feeBase = BigDecimal.ZERO,
      feeQuote = BigDecimal("2.0"),
      feeCurrency = "IDR",
      tradeId = "ext-sell-partial-1",
    )
    val afterPartial = ExternalTradeHistorySync.adoptExternalTrade(state, partial)
    val pos = afterPartial.openPositions.single()
    assertEquals(1.5, pos.acquiredCoinQty, 1e-12)
    assertEquals(100.0, pos.entryPrice, 0.0)
    assertEquals(150.0, pos.capitalAllocated, 1e-9)
    // Fee entry diskalakan proporsional ke sisa qty (0.4 * 1.5/2.0).
    assertEquals(0.3, pos.entryFeeAndTaxPaid, 1e-9)
    assertEquals(102.0, pos.minProfitableExitPrice, 0.0)

    val dustSell = externalTrade(
      side = "SELL",
      price = "110",
      grossQty = "1.999",
      netQty = "1.999",
      feeBase = BigDecimal.ZERO,
      feeQuote = BigDecimal("2.0"),
      feeCurrency = "IDR",
      tradeId = "ext-sell-dust-1",
    )
    val afterDust = ExternalTradeHistorySync.adoptExternalTrade(
      state,
      dustSell,
      dustThreshold = ExternalTradeDustThreshold(minNotional = BigDecimal("10")),
    )
    assertTrue(afterDust.openPositions.isEmpty())
    assertTrue(
      afterDust.adoptedExternalTradeIdsByKey.values.flatten().contains("ext-sell-dust-1"),
    )
  }

  // Skenario 6: idempotensi & fail-closed (klik ganda, qty/price <= 0) -> no-op aman.
  @Test
  fun adopt_failClosed_duplicateInvalidQtyOrPrice_isNoOpAndKeepsMismatch() {
    val existing = livePosition(qty = 2.0, entryPrice = 100.0, capitalAllocated = 200.0, entryFee = 0.4, breakEven = 101.0, minExit = 102.0)
      .copy(lastSellGateStatus = "POSITION_MISMATCH", qtyMismatch = true)
    val key = ExternalTradeHistorySync.storageKey(Exchange.INDODAX, "BTC/IDR")
    val trade = externalTrade(
      side = "BUY",
      price = "120",
      grossQty = "1.0",
      netQty = "0.998",
      feeBase = BigDecimal("0.002"),
      feeQuote = BigDecimal.ZERO,
      feeCurrency = "BTC",
      tradeId = "ext-buy-once-1",
    )
    val state = BotState(
      openPositions = listOf(existing),
      detectedExternalTrades = listOf(trade),
      openPositionsCorruptRaw = "quarantine-keep",
    )

    val adopted = ExternalTradeHistorySync.adoptExternalTrade(state, trade)
    assertEquals(2.998, adopted.openPositions.single().acquiredCoinQty, 1e-9)

    // Klik ganda / tradeId duplikat: no-op persis (state tidak berubah sama sekali).
    val twice = ExternalTradeHistorySync.adoptExternalTrade(adopted, trade)
    assertEquals(adopted, twice)
    assertEquals("POSITION_MISMATCH", twice.openPositions.single().lastSellGateStatus)
    assertTrue(twice.openPositions.single().qtyMismatch)
    assertEquals("quarantine-keep", twice.openPositionsCorruptRaw)

    // qty <= 0 dan price <= 0: no-op, status mismatch & karantina tidak disentuh.
    val zeroQty = ExternalTradeHistorySync.adoptExternalTrade(
      state,
      trade.copy(tradeId = "ext-zero-qty", grossBaseQty = BigDecimal.ZERO, netBaseQty = BigDecimal.ZERO),
    )
    assertEquals(state, zeroQty)
    val zeroPrice = ExternalTradeHistorySync.adoptExternalTrade(
      state,
      trade.copy(tradeId = "ext-zero-price", price = BigDecimal.ZERO),
    )
    assertEquals(state, zeroPrice)
    assertEquals("POSITION_MISMATCH", zeroQty.openPositions.single().lastSellGateStatus)
    assertEquals(mapOf(key to 0L), zeroQty.lastSyncedTradeTimeMsByKey.ifEmpty { mapOf(key to 0L) })
    assertNull(zeroQty.lastSyncedTradeTimeMsByKey[key])

    // Preview untuk trade invalid = null (UI tidak menampilkan janji perubahan).
    assertNull(
      ExternalTradeHistorySync.previewExternalAdoption(
        state,
        trade.copy(tradeId = "ext-neg", price = BigDecimal("-1")),
      ),
    )
  }

  // Skenario 7: ignoreExternalTrade membatasi adopted IDs tepat 500 terbaru per pair.
  @Test
  fun ignoreExternalTrade_rollingCap500PerPair_withoutTouchingPositions() {
    val existingIds = (1..600).map { "id-$it" }
    val capped = ExternalTradeHistorySync.ignoreExternalTrade("id-new", existingIds)
    assertEquals(500, capped.size)
    assertEquals("id-102", capped.first())
    assertEquals("id-new", capped.last())
    assertFalse(capped.contains("id-1"))
    assertFalse(capped.contains("id-101"))
    assertTrue(capped.contains("id-102"))

    val existing = livePosition(qty = 2.0, entryPrice = 100.0, capitalAllocated = 200.0, entryFee = 0.4, breakEven = 101.0, minExit = 102.0)
    val ignored = externalTrade(
      side = "BUY",
      price = "120",
      grossQty = "1.0",
      netQty = "0.998",
      feeBase = BigDecimal("0.002"),
      feeQuote = BigDecimal.ZERO,
      feeCurrency = "BTC",
      tradeId = "id-new",
    )
    val key = ExternalTradeHistorySync.storageKey(Exchange.INDODAX, "BTC/IDR")
    val state = BotState(
      openPositions = listOf(existing),
      detectedExternalTrades = listOf(ignored),
      adoptedExternalTradeIdsByKey = mapOf(key to existingIds),
      openPositionsCorruptRaw = "quarantine-keep",
    )
    val after = ExternalTradeHistorySync.applyIgnoreExternalTrade(state, ignored)
    assertEquals(listOf(existing), after.openPositions)
    assertTrue(after.detectedExternalTrades.isEmpty())
    val ids = after.adoptedExternalTradeIdsByKey[key].orEmpty()
    assertEquals(500, ids.size)
    assertEquals("id-new", ids.last())
    assertEquals(ignored.timestampMs, after.lastSyncedTradeTimeMsByKey[key])
    assertEquals("quarantine-keep", after.openPositionsCorruptRaw)
  }

  @Test
  fun wiring_viewModelAdoptIgnoreUnderBotMutexAndUiButtonsExist() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val adoptBody = extractFunctionBody(vm, "fun adoptExternalTrade(trade: ExternalTradeRecord)")
    assertTrue(adoptBody.contains("botMutationMutex.withLock"))
    assertTrue(adoptBody.contains("_uiState.value.botState"))
    assertTrue(adoptBody.contains("saveBotState"))
    assertFalse(adoptBody.contains("liveOrderExecutionMutex"))
    assertTrue(adoptBody.contains("StructuredLogger"))
    val ignoreBody = extractFunctionBody(vm, "fun ignoreExternalTrade(trade: ExternalTradeRecord)")
    assertTrue(ignoreBody.contains("botMutationMutex.withLock"))
    assertTrue(ignoreBody.contains("_uiState.value.botState"))
    assertFalse(ignoreBody.contains("liveOrderExecutionMutex"))

    val ui = readSource("ui/screens/bot/BotControlSection.kt")
    assertTrue(ui.contains("Adopsi ke Posisi Bot"))
    assertTrue(ui.contains("Abaikan"))
    assertTrue(ui.contains("Konfirmasi Adopsi"))
    assertTrue(ui.contains("Lantai NO_LOSS_SELL"))
    assertTrue(ui.contains("external_trade_adopt_confirm_button"))
  }

  @Test
  fun absoluteInvariantsRemainIntact() {
    assertFalse(MakerFirstLiveGate.ENABLED)
    assertEquals(0.80, MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT, 0.0)
    assertEquals(listOf(20, 20, 30, 30), CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT.toList())
    assertEquals(listOf(40.0, 40.0, 20.0), AntriBuyPlanner.LEVEL_ALLOCATION_PCT)
    assertEquals(MacroTimeframe.D1, BOT_MACRO_TIMEFRAME)
    assertEquals(1.5, RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR, 0.0)
    val guard = readSource("data/network/LiveSpotTradingClient.kt")
    assertTrue(guard.contains("object TradeOnlySecurityGuard"))
    assertTrue(guard.contains("/api/v2/myTrades"))
    assertTrue(guard.contains("/api/v3/myTrades"))
    assertTrue(guard.contains("/v1/order/matchresults"))
  }

  private fun externalTrade(
    side: String,
    price: String,
    grossQty: String,
    netQty: String,
    feeBase: BigDecimal,
    feeQuote: BigDecimal,
    feeCurrency: String,
    tradeId: String,
  ): ExternalTradeRecord = ExternalTradeRecord(
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    side = side,
    price = BigDecimal(price),
    grossBaseQty = BigDecimal(grossQty),
    netBaseQty = BigDecimal(netQty),
    feeBase = feeBase,
    feeQuote = feeQuote,
    feeCurrency = feeCurrency,
    timestampMs = 1_700_000_100_000L,
    orderId = "order-$tradeId",
    tradeId = tradeId,
    source = TradeSource.EXTERNAL_EXCHANGE,
  )

  private fun livePosition(
    qty: Double,
    entryPrice: Double,
    capitalAllocated: Double,
    entryFee: Double,
    breakEven: Double,
    minExit: Double,
  ): OpenPosition = OpenPosition(
    id = "pos-ext-1",
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    entryPrice = entryPrice,
    currentPrice = entryPrice,
    breakEvenPrice = breakEven,
    capitalAllocated = capitalAllocated,
    acquiredCoinQty = qty,
    entryFeeAndTaxPaid = entryFee,
    roundTripFeeTaxPct = 0.6,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "now",
    isLiveOrder = true,
    minProfitableExitPrice = minExit,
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
