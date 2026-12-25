package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.bot.AntriBuyPlanner
import com.example.data.bot.HoldingsFetchState
import com.example.data.bot.MakerFirstLiveGate
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.bot.PendingOrderReconciler
import com.example.data.bot.PositionMismatchDetector
import com.example.data.bot.PositionRecoveryManager
import com.example.data.local.SettingsDataStore
import com.example.data.network.LiveOrderExecutionResult
import com.example.model.AppSettings
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.LogStatus
import com.example.model.OpenPosition
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.model.SpotAssetHolding
import com.example.model.VirtualWallets
import com.example.util.StructuredLogger
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * WP19 PR-B — Integritas State: K2, T4, T8, T10.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Wp19PrBStateIntegrityTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()
  private val recovery = PositionRecoveryManager()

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

  // --- K2 ---

  @Test
  fun k2_refreshHoldings_doesNotOverwriteLatestStateWithPreReconcileSnapshot() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val refresh = extractFunctionBody(vm, "fun refreshLiveSpotHoldings")
    val ioIdx = refresh.indexOf("verifyAndFetchBalance")
    val mutexIdx = refresh.indexOf("botMutationMutex.withLock")
    assertTrue("I/O saldo harus di luar mutex", ioIdx >= 0 && mutexIdx > ioIdx)

    val pendingIdx = refresh.indexOf("reconcilePendingOrdersInternal")
    assertTrue("Rekonsiliasi pending harus tetap dipanggil", pendingIdx >= 0)
    val afterPending = refresh.substring(pendingIdx)
    assertFalse(
      "Setelah rekonsiliasi pending, UI tidak boleh menimpa botState dengan snapshot lama",
      afterPending.contains("botState = reconciledLiveBot"),
    )
    assertFalse(
      "Snapshot botState sebelum jaringan tidak boleh ditulis balik setelah I/O",
      refresh.contains("botState = reconciledLiveBot ?:"),
    )

    val mutexBodyStart = refresh.indexOf("botMutationMutex.withLock")
    val mutexAndAfter = refresh.substring(mutexBodyStart)
    val saveIdx = mutexAndAfter.indexOf("saveBotState")
    val uiIdx = mutexAndAfter.indexOf("_uiState.update")
    assertTrue("Save rekonsiliasi harus ada", saveIdx >= 0)
    assertTrue(
      "Update UI rekonsiliasi harus di dalam mutex tepat setelah save",
      uiIdx > saveIdx,
    )
    val firstMutexCloseHint = mutexAndAfter.indexOf("reconcilePendingOrdersInternal")
    assertTrue(
      "UI botState hasil recovery harus di-update sebelum I/O rekonsiliasi pending berikutnya",
      firstMutexCloseHint < 0 || uiIdx < firstMutexCloseHint,
    )
  }

  @Test
  fun k2_concurrentFillDuringReconcile_isKeptWhenAppliedToLatestState() {
    val original = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(usdtAvailable = 1_000.0),
      openPositions = listOf(livePosition(id = "pos-a", qty = 1.0)),
    )
    val concurrentFill = original.copy(
      openPositions = original.openPositions + livePosition(id = "pos-b", pair = "ETH/USDT", qty = 0.5),
    )
    val recoveredLatest = recovery.reconcileOnStartupOrRestart(
      botState = concurrentFill,
      settings = settings,
      livePricesByKey = mapOf("binance|BTC/USDT" to 110.0, "binance|ETH/USDT" to 200.0),
      liveHoldingsByExchange = mapOf(
        Exchange.BINANCE to listOf(
          SpotAssetHolding(exchange = Exchange.BINANCE, asset = "BTC", freeQty = 1.0),
          SpotAssetHolding(exchange = Exchange.BINANCE, asset = "ETH", freeQty = 0.5),
        ),
      ),
      holdingsFetchState = HoldingsFetchState.SUCCESS,
    )
    assertTrue(recoveredLatest.updatedBotState.openPositions.any { it.id == "pos-b" })

    val recoveredStale = recovery.reconcileOnStartupOrRestart(
      botState = original,
      settings = settings,
      livePricesByKey = mapOf("binance|BTC/USDT" to 110.0),
      liveHoldingsByExchange = mapOf(
        Exchange.BINANCE to listOf(
          SpotAssetHolding(exchange = Exchange.BINANCE, asset = "BTC", freeQty = 1.0),
        ),
      ),
      holdingsFetchState = HoldingsFetchState.SUCCESS,
    )
    assertFalse(
      "Menulis balik snapshot lama akan menghapus fill konkuren pos-b",
      recoveredStale.updatedBotState.openPositions.any { it.id == "pos-b" },
    )
  }

  // --- T4 ---

  @Test
  fun t4_exchangeQtyBelowLocal_detectsMismatchBeforeKeepingQtyAndMarksReconcileRequired() {
    val pos = livePosition(qty = 1.995)
    val holdings = listOf(SpotAssetHolding(exchange = Exchange.BINANCE, asset = "BTC", freeQty = 0.5))
    val mismatches = PositionMismatchDetector.detect(listOf(pos), holdings)
    assertEquals(1, mismatches.size)
    assertEquals(1.995, mismatches.single().localQty, 0.0)
    assertEquals(0.5, mismatches.single().exchangeQty, 0.0)

    val reconciled = recovery.reconcileOnStartupOrRestart(
      botState = BotState(
        executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
        openPositions = listOf(pos),
      ),
      settings = settings,
      livePricesByKey = mapOf("binance|BTC/USDT" to 110.0),
      liveHoldingsByExchange = mapOf(Exchange.BINANCE to holdings),
      holdingsFetchState = HoldingsFetchState.SUCCESS,
    )
    val kept = reconciled.updatedBotState.openPositions.single()
    assertEquals(
      "Qty lokal tidak boleh mengecil permanen hanya karena saldo bursa terlihat lebih kecil",
      1.995,
      kept.acquiredCoinQty,
      0.0,
    )
    assertEquals("RECONCILE_REQUIRED", kept.lastSellGateStatus)
    assertTrue(kept.qtyMismatch)
    assertTrue(reconciled.needsReconciliationIds.contains(pos.id) || reconciled.discrepancyPositionIds.contains(pos.id))

    val after = PositionMismatchDetector.detect(reconciled.updatedBotState.openPositions, holdings)
    assertEquals("Alert POSITION_MISMATCH harus tetap terpicu setelah rekonsiliasi", 1, after.size)
    assertEquals(1.995, after.single().localQty, 0.0)
  }

  @Test
  fun t4_viewModelDetectsMismatchBeforeRecoveryAdjustment() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val refresh = extractFunctionBody(vm, "fun refreshLiveSpotHoldings")
    val detectIdx = refresh.indexOf("PositionMismatchDetector.detect")
    val recoverIdx = refresh.indexOf("reconcileOnStartupOrRestart")
    assertTrue("Deteksi POSITION_MISMATCH harus ada", detectIdx >= 0)
    assertTrue("Recovery holdings harus ada", recoverIdx >= 0)
    assertTrue(
      "POSITION_MISMATCH harus dideteksi sebelum penyesuaian saldo recovery",
      detectIdx < recoverIdx,
    )
    assertTrue(refresh.contains("POSITION_MISMATCH"))
  }

  // --- T8 ---

  @Test
  fun t8_corruptPositionRaw_survivesNextSave_validPositionsRemain_andBlocksNewEntry() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = SettingsDataStore(context)
    StructuredLogger.resetForTests()
    val mixed = """[
      {"id":"pos-ok-1","exchange":"binance","pair":"BTC/USDT","entryPrice":100.0,"currentPrice":100.0,"breakEvenPrice":101.0,"capitalAllocated":100.0,"acquiredCoinQty":1.0,"openedAtLabel":"10:00","isLiveOrder":true},
      "bukan-objek",
      {"id":"pos-bad","exchange":"unknown_ex","pair":"ETH/USDT","entryPrice":100.0,"capitalAllocated":10.0,"acquiredCoinQty":0.1}
    ]"""
    store.replaceOpenPositionsJson(mixed)
    val loaded = store.appDataFlow.first().botState
    assertEquals(listOf("pos-ok-1"), loaded.openPositions.map { it.id })
    assertTrue(loaded.openPositionsCorrupt)
    assertTrue(loaded.openPositionsCorruptRaw.contains("bukan-objek") || loaded.openPositionsCorruptRaw.contains("pos-bad"))
    assertTrue(recovery.isPairBlockedForNewEntry(loaded, Exchange.BINANCE, "SOL/USDT"))
    assertTrue(
      com.example.data.bot.BotEntryGuard.manualBuyBlockReason(
        botState = loaded,
        exchange = Exchange.BINANCE,
        pair = "SOL/USDT",
        isLive = true,
      ) != null,
    )

    store.saveBotState(loaded.copy(isRunning = false))
    val reloaded = store.appDataFlow.first().botState
    assertEquals(listOf("pos-ok-1"), reloaded.openPositions.map { it.id })
    assertTrue("Raw karantina posisi korup harus bertahan setelah save berikutnya", reloaded.openPositionsCorrupt)
    assertTrue(reloaded.openPositionsCorruptRaw.contains("bukan-objek") || reloaded.openPositionsCorruptRaw.contains("pos-bad"))
    assertTrue(recovery.isPairBlockedForNewEntry(reloaded, Exchange.BINANCE, "SOL/USDT"))

    val logs = StructuredLogger.snapshot().joinToString("\n")
    assertTrue(logs.contains("POSITION") || logs.contains("corrupt") || logs.contains("korup"))
    assertFalse(logs.contains("api_secret"))
  }

  @Test
  fun t8_legacyShortStillIgnored_notQuarantinedAsCorrupt() {
    val store = SettingsDataStore(ApplicationProvider.getApplicationContext<Context>())
    val decoded = store.decodePositionsDetailed(
      """[
        {"id":"pos-short","exchange":"indodax","pair":"BTC/IDR","side":"SHORT","entryPrice":100.0,"capitalAllocated":10.0,"acquiredCoinQty":0.1},
        {"id":"pos-long","exchange":"indodax","pair":"BTC/IDR","side":"LONG","entryPrice":100.0,"capitalAllocated":10.0,"acquiredCoinQty":0.1}
      ]""",
    )
    assertEquals(listOf("pos-long"), decoded.positions.map { it.id })
    assertTrue(decoded.corruptRawEntries.isEmpty())
    assertFalse(decoded.parseFailed)
  }

  // --- T10 ---

  @Test
  fun t10_massForceSell_cancelsPendingBuyFirst_andAppliesEachSellToLatestState() {
    val vm = readSource("ui/QuantPulseViewModel.kt")
    val body = extractFunctionBody(vm, "private fun emergencySellAllLivePositions")
    val cancelIdx = listOf(
      body.indexOf("releaseLocalMakerPendingsIfNeeded"),
      body.indexOf("pendingOrdersToCancelForClose"),
      body.indexOf("cancelSpotOrder"),
    ).filter { it >= 0 }.minOrNull() ?: -1
    val sellIdx = body.indexOf("placeSpotSell")
    assertTrue("Jual Paksa massal harus membatalkan pending BUY/Antri lebih dulu", cancelIdx >= 0)
    assertTrue(sellIdx > cancelIdx)
    assertTrue(
      "Pending isMaker saat gate OFF harus dibatalkan lokal (K3)",
      body.contains("releaseLocalMakerPendingsIfNeeded") || body.contains("releaseLocalMakerPendingsWhenGateOff"),
    )
    assertFalse(
      "Jangan pegang satu snapshot botState lalu tulis balik di akhir loop",
      body.contains("var updated = snapshot.botState"),
    )
    val loopSell = body.indexOf("placeSpotSell")
    val afterSell = body.substring(loopSell)
    assertTrue(
      "Hasil jual tiap posisi harus diterapkan ke state terbaru di dalam botMutationMutex",
      afterSell.contains("botMutationMutex.withLock") && afterSell.contains("_uiState.value.botState"),
    )
  }

  @Test
  fun t10_sellAppliedToLatestState_keepsConcurrentBuyFill_andGateOffMakerCancelsLocally() {
    val maker = PendingOrder(
      clientOrderId = "antri-1",
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 40.0,
      isMaker = true,
      makerLevel = 0,
    )
    val marketBuy = PendingOrder(
      clientOrderId = "mkt-buy-1",
      exchange = Exchange.BINANCE,
      pair = "ETH/USDT",
      side = "BUY",
      createdAtMillis = 1L,
      sentQuoteAmount = 50.0,
      isMaker = false,
    )
    val start = BotState(
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      wallets = VirtualWallets(usdtAvailable = 1_000.0),
      pendingOrders = listOf(maker, marketBuy),
      openPositions = listOf(livePosition(id = "pos-a", qty = 1.0)),
    )
    val released = PendingOrderReconciler.releaseLocalMakerPendingsWhenGateOff(
      state = start,
      executionMode = BotExecutionMode.LIVE_SPOT_TRADE_ONLY,
      makerGateEnabled = false,
    )
    assertFalse(released.pendingOrders.first { it.clientOrderId == "antri-1" }.isActive)
    assertTrue(released.pendingOrders.any { it.clientOrderId == "mkt-buy-1" && it.isActive })

    val concurrent = released.copy(
      openPositions = released.openPositions + livePosition(id = "pos-b", pair = "ETH/USDT", qty = 0.4),
    )
    val soldLatest = engine.recordLiveSellExecution(
      currentState = concurrent,
      positionId = "pos-a",
      result = sellFill(1.0),
      actionLabel = "JUAL PAKSA DARURAT (SEMUA)",
      status = LogStatus.WARNING,
    )
    assertTrue(
      "Fill beli konkuren harus tetap ada jika jual diterapkan ke state terbaru",
      soldLatest.openPositions.any { it.id == "pos-b" },
    )
    assertFalse(soldLatest.openPositions.any { it.id == "pos-a" })

    val soldStale = engine.recordLiveSellExecution(
      currentState = released,
      positionId = "pos-a",
      result = sellFill(1.0),
      actionLabel = "JUAL PAKSA DARURAT (SEMUA)",
      status = LogStatus.WARNING,
    )
    assertFalse(
      "Menulis snapshot lama setelah loop akan menghapus fill konkuren",
      soldStale.openPositions.any { it.id == "pos-b" },
    )
  }

  @Test
  fun invariantsRemainUnchanged() {
    assertFalse(MakerFirstLiveGate.ENABLED)
    assertEquals(listOf(40.0, 40.0, 20.0), AntriBuyPlanner.LEVEL_ALLOCATION_PCT)
    assertEquals(
      listOf(20, 20, 30, 30),
      com.example.data.bot.CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT.toList(),
    )
    assertEquals(0.80, com.example.data.bot.MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT, 0.0)
    assertEquals(1.5, com.example.data.bot.RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR, 0.0)
    assertEquals(com.example.model.MacroTimeframe.D1, com.example.data.BOT_MACRO_TIMEFRAME)
    val gate = readSource("data/bot/MakerExecutionCoordinator.kt")
    assertTrue(gate.contains("const val ENABLED: Boolean = false"))
    val client = readSource("data/network/LiveSpotTradingClient.kt")
    assertTrue(client.contains("object TradeOnlySecurityGuard"))
    val futures = readSource("data/bot/MakerExecutionCoordinator.kt")
    assertFalse(futures.contains("FUTURES"))
  }
}
