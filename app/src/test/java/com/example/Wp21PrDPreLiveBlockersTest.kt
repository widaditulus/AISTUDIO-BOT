package com.example

import com.example.data.bot.AntriBuyPlanner
import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.ExitFailurePolicy
import com.example.data.bot.IndodaxMarketOrderGuard
import com.example.data.bot.LivePriceFreshness
import com.example.data.bot.MakerFirstLiveGate
import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.RawLiquidityEngine
import com.example.data.network.LiveOrderExecutionResult
import com.example.data.BOT_MACRO_TIMEFRAME
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.LogStatus
import com.example.model.MacroTimeframe
import com.example.model.OpenPosition
import com.example.model.VirtualWallets
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP21 PR-D — Pre-Live Blocker Fix: S9 clamp, post-SELL race, applyLiveTicker race, S6 fail-closed.
 */
class Wp21PrDPreLiveBlockersTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  private fun readSource(relativeUnderJava: String): String {
    val candidates = sequenceOf(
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

  private fun mutexBodies(functionBody: String): List<String> {
    val bodies = mutableListOf<String>()
    var searchFrom = 0
    while (true) {
      val lockIdx = functionBody.indexOf("botMutationMutex.withLock", searchFrom)
      if (lockIdx < 0) break
      val brace = functionBody.indexOf('{', lockIdx)
      if (brace < 0) break
      var depth = 0
      var close = -1
      for (i in brace until functionBody.length) {
        when (functionBody[i]) {
          '{' -> depth++
          '}' -> {
            depth--
            if (depth == 0) {
              close = i
              break
            }
          }
        }
      }
      if (close < 0) break
      bodies += functionBody.substring(brace, close + 1)
      searchFrom = close + 1
    }
    return bodies
  }

  private fun livePosition(
    id: String = "live-pos-1",
    pair: String = "BTC/USDT",
    qty: Double = 1.0,
  ) = OpenPosition(
    id = id,
    exchange = Exchange.BINANCE,
    pair = pair,
    entryPrice = 100.0,
    currentPrice = 110.0,
    breakEvenPrice = 100.5,
    capitalAllocated = 100.0,
    acquiredCoinQty = qty,
    entryFeeAndTaxPaid = 1.0,
    roundTripFeeTaxPct = 0.2,
    unrealizedNetPnlPercent = 0.0,
    unrealizedNetPnlValue = 0.0,
    openedAtLabel = "10:00",
    openedAtMillis = 1_000L,
    isLiveOrder = true,
  )

  private fun sellFill(qty: Double, pair: String = "BTC/USDT") = LiveOrderExecutionResult(
    exchange = Exchange.BINANCE,
    pair = pair,
    side = "SELL",
    orderId = "sell-ord-1",
    executedPrice = 110.0,
    executedCoinQty = qty,
    quoteTotal = 110.0 * qty,
    estimatedFee = 0.1,
    estimatedTax = 0.0,
    clientOrderId = "sell-cid-1",
  )

  // --- S9 ---

  @Test
  fun s9_resolveSafeSellQty_clampsWhenFreeBalanceBelowAcquired() {
    val res = ExitFailurePolicy.resolveSafeSellQty(
      acquiredCoinQty = 1.25,
      freeBaseQty = 1.10,
      minQty = 0.0001,
    )
    assertEquals(1.10, res.qty, 0.0)
    assertFalse(res.isQtyMismatch)
    assertTrue(res.reason.contains("clamp"))
  }

  @Test
  fun s9_manualSellForceCloseAndBulkForceSell_clampWithFreshFreeBalance() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val helper = extractFunctionBody(vm, "private suspend fun resolveFreshSafeLiveSellQty")
    assertTrue(
      "Clamp SELL harus memakai saldo bebas segar via verifyAndFetchBalance",
      helper.contains("verifyAndFetchBalance"),
    )
    assertTrue(helper.contains("ExitFailurePolicy.resolveSafeSellQty"))
    assertTrue(helper.contains("freeQty"))
    val helperMutexBodies = mutexBodies(helper)
    helperMutexBodies.forEach { body ->
      assertFalse(
        "I/O saldo clamp tidak boleh di dalam botMutationMutex",
        body.contains("verifyAndFetchBalance"),
      )
    }
    val helperUiIdx = helper.indexOf("_uiState.update")
    val helperIoIdx = helper.indexOf("verifyAndFetchBalance")
    assertTrue(helperIoIdx >= 0)
    if (helperUiIdx >= 0) {
      val uiBrace = helper.indexOf('{', helperUiIdx)
      var depth = 0
      var uiClose = -1
      for (i in uiBrace until helper.length) {
        when (helper[i]) {
          '{' -> depth++
          '}' -> {
            depth--
            if (depth == 0) {
              uiClose = i
              break
            }
          }
        }
      }
      val uiBody = helper.substring(uiBrace, uiClose + 1)
      assertFalse(
        "I/O saldo clamp tidak boleh di dalam _uiState.update",
        uiBody.contains("verifyAndFetchBalance"),
      )
    }

    val manual = extractFunctionBody(vm, "fun closePositionNow")
    val forceClose = extractFunctionBody(vm, "fun confirmEmergencyForceClose")
    val bulk = extractFunctionBody(vm, "private fun emergencySellAllLivePositions")
    listOf(
      "manual sell" to manual,
      "force-close" to forceClose,
      "bulk force-sell" to bulk,
    ).forEach { (label, body) ->
      assertTrue("$label harus clamp qty via resolveFreshSafeLiveSellQty", body.contains("resolveFreshSafeLiveSellQty"))
      val clampIdx = body.indexOf("resolveFreshSafeLiveSellQty")
      val sellIdx = body.indexOf("placeSpotSell")
      assertTrue("$label harus clamp sebelum placeSpotSell", clampIdx >= 0 && sellIdx > clampIdx)
      assertTrue(
        "$label harus mengirim qty hasil clamp, bukan acquiredCoinQty mentah",
        body.contains("coinQuantity = safeSell.qty") || body.contains("coinQuantity = safeSellQty"),
      )
      assertFalse(
        "$label tidak boleh menjual acquiredCoinQty tanpa clamp",
        body.contains("coinQuantity = pos.acquiredCoinQty") ||
          body.contains("coinQuantity = target.acquiredCoinQty"),
      )
    }
  }

  // --- Post-single-SELL race ---

  @Test
  fun postSellRace_staleSnapshotWouldResurrectSoldPosition() {
    val start = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(usdtAvailable = 1_000.0),
      openPositions = listOf(livePosition()),
    )
    val sold = engine.recordLiveSellExecution(
      currentState = start,
      positionId = "live-pos-1",
      result = sellFill(1.0),
      actionLabel = "TUTUP POSISI SPOT (+0.80% FLOOR)",
      status = LogStatus.CLOSED,
    )
    assertTrue(sold.openPositions.none { it.id == "live-pos-1" })

    val concurrentBuy = sold.copy(
      openPositions = sold.openPositions + livePosition(id = "live-pos-2", pair = "ETH/USDT", qty = 2.0),
    )
    val staleOverwrite = start
    assertTrue(
      "Menulis balik snapshot pra-SELL menghidupkan posisi yang sudah terjual",
      staleOverwrite.openPositions.any { it.id == "live-pos-1" },
    )
    assertTrue(
      "Menulis balik snapshot pra-SELL menghapus fill BUY konkuren",
      concurrentBuy.openPositions.any { it.id == "live-pos-2" } &&
        staleOverwrite.openPositions.none { it.id == "live-pos-2" },
    )
    val preserved = concurrentBuy
    assertTrue(preserved.openPositions.none { it.id == "live-pos-1" })
    assertTrue(preserved.openPositions.any { it.id == "live-pos-2" })
  }

  @Test
  fun postSellRace_afterBalanceIo_readsLatestBotStateInsideMutex() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    listOf(
      "fun confirmEmergencyForceClose" to extractFunctionBody(vm, "fun confirmEmergencyForceClose"),
      "fun closePositionNow" to extractFunctionBody(vm, "fun closePositionNow"),
    ).forEach { (label, body) ->
      val sellIdx = body.indexOf("placeSpotSell")
      assertTrue("$label harus menempatkan SELL", sellIdx >= 0)
      val afterSell = body.substring(sellIdx)
      val balanceIdx = afterSell.indexOf("verifyAndFetchBalance")
      assertTrue("$label harus refresh saldo setelah SELL", balanceIdx >= 0)
      val afterBalance = afterSell.substring(balanceIdx)
      val mutexIdx = afterBalance.indexOf("botMutationMutex.withLock")
      assertTrue(
        "$label harus mengambil botMutationMutex setelah I/O saldo",
        mutexIdx >= 0,
      )
      val mutexBodiesAfterBalance = mutexBodies(afterBalance)
      assertTrue("$label harus punya mutex setelah I/O saldo", mutexBodiesAfterBalance.isNotEmpty())
      val firstMutexAfterBalance = mutexBodiesAfterBalance.first()
      assertTrue(
        "$label harus membaca botState terbaru di dalam mutex setelah I/O saldo",
        firstMutexAfterBalance.contains("_uiState.value.botState"),
      )
      assertFalse(
        "$label tidak boleh menulis balik snapshot updated yang diambil sebelum verifyAndFetchBalance",
        firstMutexAfterBalance.contains("botState = updated"),
      )
      mutexBodiesAfterBalance.forEach { mutexBody ->
        assertFalse(
          "$label tidak boleh I/O saldo di dalam mutex",
          mutexBody.contains("verifyAndFetchBalance"),
        )
      }
    }
  }

  // --- applyLiveTicker race ---

  @Test
  fun applyLiveTickerRace_staleTickerWriteWouldDropConcurrentSellFill() {
    val open = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(usdtAvailable = 1_000.0),
      openPositions = listOf(livePosition()),
    )
    val sold = engine.recordLiveSellExecution(
      currentState = open,
      positionId = "live-pos-1",
      result = sellFill(1.0),
      actionLabel = "AUTO SELL",
      status = LogStatus.CLOSED,
    )
    val prices = mapOf("binance|BTC/USDT" to 111.0)
    val staleTicker = engine.updatePositionsWithLivePrices(open, prices, settings)
    val latestTicker = engine.updatePositionsWithLivePrices(sold, prices, settings)
    assertTrue(
      "Ticker dari snapshot lama menghidupkan posisi yang sudah di-SELL",
      staleTicker.openPositions.any { it.id == "live-pos-1" },
    )
    assertTrue(
      "Ticker dari state terbaru mempertahankan fill SELL",
      latestTicker.openPositions.none { it.id == "live-pos-1" },
    )

    val afterBuy = sold.copy(
      openPositions = sold.openPositions + livePosition(id = "live-pos-buy", pair = "ETH/USDT"),
    )
    val tickerOnLatest = engine.updatePositionsWithLivePrices(
      afterBuy,
      prices + ("binance|ETH/USDT" to 50.0),
      settings,
    )
    assertTrue(tickerOnLatest.openPositions.any { it.id == "live-pos-buy" })
    assertTrue(tickerOnLatest.openPositions.none { it.id == "live-pos-1" })
  }

  @Test
  fun applyLiveTickerRace_botStateMutationRunsInsideBotMutationMutex() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val ticker = extractFunctionBody(vm, "fun applyLiveTicker(")
    val monitor = extractFunctionBody(vm, "fun applyBotMonitorLiveTicker(")
    listOf("applyLiveTicker" to ticker, "applyBotMonitorLiveTicker" to monitor).forEach { (label, body) ->
      assertTrue("$label harus mengunci botMutationMutex", body.contains("botMutationMutex.withLock"))
      val mutexBodies = mutexBodies(body)
      assertTrue("$label harus punya body mutex", mutexBodies.isNotEmpty())
      val locked = mutexBodies.joinToString("\n")
      assertTrue(
        "$label harus memutasi botState di dalam mutex",
        locked.contains("updatePositionsWithLivePrices") && locked.contains("botState"),
      )
      mutexBodies.forEach { mutexBody ->
        assertFalse("$label tidak boleh fetch ticker di dalam mutex", mutexBody.contains("fetchLiveTicker"))
        assertFalse("$label tidak boleh verifyAndFetchBalance di dalam mutex", mutexBody.contains("verifyAndFetchBalance"))
        assertFalse("$label tidak boleh saveBotState di dalam mutex", mutexBody.contains("saveBotState"))
        assertFalse("$label tidak boleh recomputeWithUpdatedBundle di dalam mutex", mutexBody.contains("recomputeWithUpdatedBundle"))
      }
      assertFalse(
        "$label tidak boleh mengambil liveOrderExecutionMutex (hindari deadlock urutan lock)",
        body.contains("liveOrderExecutionMutex"),
      )
    }
    val tickerOutsideMutex = ticker.replace(mutexBodies(ticker).joinToString("\n"), "")
    assertFalse(
      "applyLiveTicker tidak boleh updatePositionsWithLivePrices di luar mutex",
      tickerOutsideMutex.contains("updatePositionsWithLivePrices"),
    )
  }

  // --- S6 ---

  @Test
  fun s6_guardFailsClosedWhenReferenceTimestampMissingOrInvalid() {
    listOf(0L, -1L).forEach { invalidTs ->
      val res = IndodaxMarketOrderGuard.evaluate(
        isBuy = true,
        referencePrice = 100.0,
        referencePriceTimestampMs = invalidTs,
        nowMillis = 2_000L,
        bestBidPrice = 99.9,
        bestAskPrice = 100.5,
        maxSlippagePct = 0.75,
      )
      assertFalse("timestamp $invalidTs harus fail-closed", res.allowed)
      assertTrue(res.reason.contains("tidak valid") || res.reason.contains("umur") || res.reason.contains("Umur"))
    }
  }

  @Test
  fun s6_perPairTimestampIsolation_freshPairBDoesNotFreshenStalePairA() {
    val now = 1_000_000L
    val staleA = now - (IndodaxMarketOrderGuard.DEFAULT_MAX_PRICE_AGE_MS + 5_000L)
    val freshB = now - 1_000L
    val fetchedAtByKey = mapOf(
      LivePriceFreshness.pairKey("indodax", "BTC/IDR") to staleA,
      LivePriceFreshness.pairKey("indodax", "ETH/IDR") to freshB,
    )
    val tsA = LivePriceFreshness.timestampMs(fetchedAtByKey, "indodax", "BTC/IDR")
    val tsB = LivePriceFreshness.timestampMs(fetchedAtByKey, "indodax", "ETH/IDR")
    assertEquals(staleA, tsA)
    assertEquals(freshB, tsB)

    val guardA = IndodaxMarketOrderGuard.evaluate(
      isBuy = false,
      referencePrice = 1_000_000.0,
      referencePriceTimestampMs = tsA,
      nowMillis = now,
      bestBidPrice = 999_000.0,
      bestAskPrice = 1_001_000.0,
    )
    val guardB = IndodaxMarketOrderGuard.evaluate(
      isBuy = false,
      referencePrice = 50_000_000.0,
      referencePriceTimestampMs = tsB,
      nowMillis = now,
      bestBidPrice = 49_950_000.0,
      bestAskPrice = 50_050_000.0,
    )
    assertFalse("Pair A yang basi harus ditolak meski Pair B baru saja di-refresh", guardA.allowed)
    assertTrue(guardA.reason.contains("basi"))
    assertTrue(guardB.allowed)

    val missing = LivePriceFreshness.timestampMs(fetchedAtByKey, "indodax", "SOL/IDR")
    assertEquals(0L, missing)
    val missingGuard = IndodaxMarketOrderGuard.evaluate(
      isBuy = true,
      referencePrice = 100.0,
      referencePriceTimestampMs = missing,
      nowMillis = now,
      bestBidPrice = 99.9,
      bestAskPrice = 100.5,
    )
    assertFalse(missingGuard.allowed)
  }

  @Test
  fun s6_viewModelOrderCallSitesUsePerPairTimestamps() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    assertTrue(vm.contains("livePriceFetchedAtByKey"))
    assertTrue(vm.contains("LivePriceFreshness.timestampMs") || vm.contains("referenceTimestampMsFor"))
    val orderFns = listOf(
      "private fun emergencySellAllLivePositions",
      "fun confirmEmergencyForceClose",
      "fun closePositionNow",
    )
    orderFns.forEach { signature ->
      val body = extractFunctionBody(vm, signature)
      if (body.contains("placeSpotSell")) {
        assertFalse(
          "$signature tidak boleh memakai portfolioLastUpdatedMillis sebagai umur harga order",
          body.contains("referenceTimestampMs = _uiState.value.portfolioLastUpdatedMillis") ||
            body.contains("referenceTimestampMs = s.portfolioLastUpdatedMillis") ||
            body.contains("referenceTimestampMs = snap.portfolioLastUpdatedMillis"),
        )
      }
    }
    val buySellTimestampUsages = Regex("""referenceTimestampMs\s*=\s*([^\n]+)""")
      .findAll(vm)
      .map { it.groupValues[1].trim().trimEnd(',') }
      .toList()
    assertTrue("Harus ada call-site referenceTimestampMs", buySellTimestampUsages.isNotEmpty())
    buySellTimestampUsages.forEach { expr ->
      assertFalse(
        "Call-site order tidak boleh memakai timestamp global: $expr",
        expr.contains("portfolioLastUpdatedMillis"),
      )
    }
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
  }
}
