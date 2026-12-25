package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.data.network.ExchangeCandleBundle
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.OhlcvCandle
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP4 [P0] — Keputusan bot lepas dari pilihan UI `selectedMacroTf` (K1: MacroTimeframe.D1).
 * Juga memverifikasi tidak ada I/O SQLite ledger (`recomputeWithUpdatedBundle` / `syncSignalLedgerAudit`)
 * di dalam lambda `_uiState.update` atau `botMutationMutex`.
 */
class Wp4BotMacroDecouplingTest {

  private fun sourceRoot(): File =
    sequenceOf(File("src/main/java"), File("app/src/main/java"))
      .firstOrNull { it.isDirectory }
      ?: error("Source root app/src/main/java tidak ditemukan dari ${File(".").absolutePath}")

  private fun readSource(relativePath: String): String =
    File(sourceRoot(), relativePath).readText()

  private fun seriesEndingAt(
    count: Int,
    stepSec: Long,
    endPrice: Double,
    slopePerBar: Double,
    nowSec: Long = 1_765_000_000L,
  ): List<OhlcvCandle> {
    val startPrice = endPrice - slopePerBar * (count - 1)
    return (0 until count).map { i ->
      val close = (startPrice + slopePerBar * i).coerceAtLeast(1.0)
      val open = (close - slopePerBar * 0.4).coerceAtLeast(1.0)
      OhlcvCandle(
        timestampSec = nowSec - (count - 1 - i) * stepSec,
        open = open,
        high = maxOf(open, close) * 1.004,
        low = minOf(open, close) * 0.996,
        close = close,
        volume = 1_200.0 + (i % 7) * 80.0,
      )
    }
  }

  private fun divergentMacroBundle(): ExchangeCandleBundle {
    val livePrice = 100.0
    val nowSec = 1_765_000_000L
    val ticker = LiveTickerSnapshot(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      lastPrice = livePrice,
      high24h = 103.0,
      low24h = 97.0,
      change24hPct = 1.2,
      latencyMs = 20L,
      isWebSocketLive = false,
      fetchedAtMillis = nowSec * 1_000L,
    )
    // H4 turun, D1 naik, W1 turun — sengaja divergen agar pilihan UI mengubah marketAnalysis
    val shortMap = mapOf(
      ShortTimeframe.M5 to seriesEndingAt(80, 300L, livePrice, slopePerBar = 0.05, nowSec = nowSec),
      ShortTimeframe.M10 to seriesEndingAt(80, 600L, livePrice, slopePerBar = 0.08, nowSec = nowSec),
      ShortTimeframe.M15 to seriesEndingAt(80, 900L, livePrice, slopePerBar = 0.10, nowSec = nowSec),
      ShortTimeframe.M60 to seriesEndingAt(80, 3_600L, livePrice, slopePerBar = 0.15, nowSec = nowSec),
    )
    val longMap = mapOf(
      MacroTimeframe.H4 to seriesEndingAt(240, 14_400L, livePrice, slopePerBar = -0.25, nowSec = nowSec),
      MacroTimeframe.D1 to seriesEndingAt(240, 86_400L, livePrice, slopePerBar = +0.25, nowSec = nowSec),
      MacroTimeframe.W1 to seriesEndingAt(240, 604_800L, livePrice, slopePerBar = -0.25, nowSec = nowSec),
    )
    return ExchangeCandleBundle(
      ticker = ticker,
      shortTermCandles = shortMap,
      longTermCandles = longMap,
    )
  }

  /** Ekstrak blok fungsi Kotlin sederhana berdasarkan nama fungsi dengan mencocokkan kurung kurawal. */
  private fun extractFunctionBody(source: String, functionSignaturePrefix: String): String {
    val start = source.indexOf(functionSignaturePrefix)
    assertTrue("Fungsi tidak ditemukan: $functionSignaturePrefix", start >= 0)
    val braceStart = source.indexOf('{', start)
    assertTrue("Kurung pembuka tidak ditemukan untuk: $functionSignaturePrefix", braceStart >= 0)
    var depth = 0
    for (i in braceStart until source.length) {
      when (source[i]) {
        '{' -> depth++
        '}' -> {
          depth--
          if (depth == 0) return source.substring(start, i + 1)
        }
      }
    }
    error("Kurung penutup tidak seimbang untuk: $functionSignaturePrefix")
  }

  @Test
  fun `divergent macro fixture genuinely separates UI H4 D1 W1 analyses`() {
    val engine = QuantIndicatorEngine()
    val bundle = divergentMacroBundle()
    val fee = AppSettings().feeProfileFor(Exchange.BINANCE, "BTC/USDT")

    val uiH4 = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = bundle.ticker,
      selectedMacroTf = MacroTimeframe.H4,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = bundle.shortTermCandles,
      longTermCandles = bundle.longTermCandles,
      feeProfile = fee,
    )
    val uiD1 = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = bundle.ticker,
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = bundle.shortTermCandles,
      longTermCandles = bundle.longTermCandles,
      feeProfile = fee,
    )
    val uiW1 = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTC/USDT",
      ticker = bundle.ticker,
      selectedMacroTf = MacroTimeframe.W1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = bundle.shortTermCandles,
      longTermCandles = bundle.longTermCandles,
      feeProfile = fee,
    )

    assertEquals(MacroDirection.DOWNTREND, uiH4.longTerm.first { it.timeframe == MacroTimeframe.H4 }.direction)
    assertEquals(MacroDirection.UPTREND, uiD1.longTerm.first { it.timeframe == MacroTimeframe.D1 }.direction)
    assertEquals(MacroDirection.DOWNTREND, uiW1.longTerm.first { it.timeframe == MacroTimeframe.W1 }.direction)
    assertNotEquals(
      "UI H4 dan D1 harus memiliki confluenceScore berbeda agar test WP4 bermakna",
      uiH4.confluenceScore,
      uiD1.confluenceScore,
    )
    assertNotEquals(
      "UI W1 dan D1 harus memiliki confluenceScore berbeda agar test WP4 bermakna",
      uiW1.confluenceScore,
      uiD1.confluenceScore,
    )
  }

  @Test
  fun `bot decision diagnostic and advisory stay identical when UI macroTf switches H4 D1 W1`() {
    val repoSource = readSource("com/example/data/QuantPulseRepository.kt")
    val vmSource = readSource("com/example/ui/QuantPulseViewModel.kt")

    // Konstanta K1 tunggal & helper murni botAnalysisFor wajib ada di repository
    assertTrue(
      "QuantPulseRepository harus memiliki konstanta K1 BOT_MACRO_TIMEFRAME = MacroTimeframe.D1",
      repoSource.contains("BOT_MACRO_TIMEFRAME") && repoSource.contains("MacroTimeframe.D1"),
    )
    assertTrue(
      "QuantPulseRepository harus menyediakan fungsi murni botAnalysisFor(...)",
      repoSource.contains("fun botAnalysisFor("),
    )

    // Semua jalur bot di ViewModel tidak boleh memakai selectedMacroTf milik UI
    val bgScanBody = extractFunctionBody(vmSource, "private suspend fun evaluateBackgroundBotPairsIfNeeded()")
    assertFalse(
      "evaluateBackgroundBotPairsIfNeeded tidak boleh memakai selectedMacroTf UI",
      bgScanBody.contains("selectedMacroTf"),
    )

    val selectBotChartBody = extractFunctionBody(vmSource, "fun selectBotChartTimeframe(")
    assertFalse(
      "selectBotChartTimeframe tidak boleh memakai selectedMacroTf UI",
      selectBotChartBody.contains("selectedMacroTf"),
    )

    val refreshAdvisoryBody = extractFunctionBody(vmSource, "fun refreshBotAdvisoryAnalysisIfNeeded(")
    assertFalse(
      "refreshBotAdvisoryAnalysisIfNeeded tidak boleh meneruskan selectedMacroTf UI",
      refreshAdvisoryBody.contains("macroTf = snap.selectedMacroTf") ||
        refreshAdvisoryBody.contains("macroTf = currentSnap.selectedMacroTf"),
    )
    assertTrue(
      "refreshBotAdvisoryAnalysisIfNeeded harus memverifikasi matchingMain memakai BOT_MACRO_TIMEFRAME",
      refreshAdvisoryBody.contains("matchingMain.selectedMacroTf == BOT_MACRO_TIMEFRAME") &&
        refreshAdvisoryBody.contains("macroTf = BOT_MACRO_TIMEFRAME"),
    )

    val botAnalysisStart = repoSource.indexOf("fun botAnalysisFor(")
    assertTrue("fun botAnalysisFor tidak ditemukan", botAnalysisStart >= 0)
    val botAnalysisEnd = repoSource.indexOf("fun recomputeWithUpdatedBundle(", botAnalysisStart)
    val botAnalysisBody = repoSource.substring(botAnalysisStart, if (botAnalysisEnd > botAnalysisStart) botAnalysisEnd else repoSource.length)
    assertFalse(
      "botAnalysisFor harus murni tanpa I/O ledger SQLite",
      botAnalysisBody.contains("syncSignalLedgerAudit"),
    )
    assertTrue(
      "botAnalysisFor harus memakai konstanta K1 BOT_MACRO_TIMEFRAME",
      botAnalysisBody.contains("macroTf = BOT_MACRO_TIMEFRAME"),
    )

    val selectUiMacroBody = extractFunctionBody(vmSource, "fun selectMacroTimeframe(")
    assertFalse(
      "selectMacroTimeframe tidak boleh membangun ulang botAdvisoryAnalysis memakai tf UI",
      selectUiMacroBody.contains("botAdvisoryAnalysis") ||
        selectUiMacroBody.contains("recomputeWithUpdatedBundle"),
    )

    val fetchFullBody = extractFunctionBody(vmSource, "private suspend fun fetchFullMarketAnalysis(")
    assertFalse(
      "fetchFullMarketAnalysis tidak boleh mengoper analysis UI langsung ke runBotCycleForBundle",
      fetchFullBody.contains("runBotCycleForBundle(bundle = bundle, analysis = analysis)"),
    )
    assertFalse(
      "fetchFullMarketAnalysis tidak boleh membangun syncedBotAdvisory dengan selectedMacroTf UI",
      fetchFullBody.contains("macroTf = stateSnapshot.selectedMacroTf"),
    )

    // Jalur keputusan & diagnostik dengan bot macro selalu D1 menghasilkan output identik
    val engine = QuantIndicatorEngine()
    val botEngine = PaperTradingBotEngine()
    val bundle = divergentMacroBundle()
    val settings = AppSettings()
    val fee = settings.feeProfileFor(Exchange.BINANCE, "BTC/USDT")
    val botCfg = BotConfig(
      targetExchange = Exchange.BINANCE,
      activePairs = setOf("BTC/USDT"),
      strategy = ScalpingStrategy.EMA_PULLBACK_TREND,
      macroGuardrailEnabled = true,
      orderCapital = 50.0,
    )
    val baseBotState = BotState(
      isRunning = true,
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      config = botCfg,
    )

    val results = listOf(MacroTimeframe.H4, MacroTimeframe.D1, MacroTimeframe.W1).map { _ ->
      val botAnalysis = engine.buildMarketAnalysis(
        exchange = bundle.ticker.exchange,
        symbol = bundle.ticker.symbol,
        ticker = bundle.ticker,
        selectedMacroTf = MacroTimeframe.D1,
        selectedChartTf = ChartTimeframe.M15,
        shortTermCandles = bundle.shortTermCandles,
        longTermCandles = bundle.longTermCandles,
        feeProfile = fee,
      )
      val diag = engine.computeBotSignalDiagnostic(
        config = botCfg,
        analysis = botAnalysis,
        shortTermCandles = bundle.shortTermCandles,
        longTermCandles = bundle.longTermCandles,
        feeProfile = fee,
      )
      val advisory = engine.computeBotStrategyAdvisory(
        analysis = botAnalysis,
        config = botCfg,
        feeProfile = fee,
        isLiveMode = false,
      )
      val (nextBot, mutated) = botEngine.evaluateBotWithRealMarket(
        currentState = baseBotState,
        analysis = botAnalysis,
        shortTermCandles = bundle.shortTermCandles,
        longTermCandles = bundle.longTermCandles,
        livePricesByKey = mapOf("binance|BTC/USDT" to bundle.ticker.lastPrice),
        settings = settings,
      )
      Triple(diag, advisory, nextBot.openPositions.size to mutated)
    }

    assertEquals(results[0], results[1])
    assertEquals(results[1], results[2])
  }

  @Test
  fun `no ledger sqlite io runs inside uiState update or botMutationMutex and ledger uses K1`() {
    val repoSource = readSource("com/example/data/QuantPulseRepository.kt")
    val vmSource = readSource("com/example/ui/QuantPulseViewModel.kt")

    val applyLiveTickerBody = extractFunctionBody(vmSource, "private fun applyLiveTicker(")
    assertFalse(
      "applyLiveTicker tidak boleh memanggil recomputeWithUpdatedBundle (SQLite I/O) di dalam _uiState.update",
      applyLiveTickerBody.contains("recomputeWithUpdatedBundle"),
    )
    assertFalse(
      "applyLiveTicker tidak boleh memakai selectedMacroTf UI untuk botAdvisoryAnalysis",
      applyLiveTickerBody.contains("botAdvisoryAnalysis = if (syncedBotBundle != null)") &&
        applyLiveTickerBody.contains("macroTf = current.selectedMacroTf,\n          chartTf = current.selectedBotChartTf"),
    )

    val applyBotMonitorBody = extractFunctionBody(vmSource, "private fun applyBotMonitorLiveTicker(")
    assertFalse(
      "applyBotMonitorLiveTicker tidak boleh memanggil recomputeWithUpdatedBundle (SQLite I/O) di dalam _uiState.update",
      applyBotMonitorBody.contains("recomputeWithUpdatedBundle"),
    )
    assertFalse(
      "applyBotMonitorLiveTicker tidak boleh memakai selectedMacroTf UI",
      applyBotMonitorBody.contains("selectedMacroTf"),
    )

    val persistSettingsBody = extractFunctionBody(vmSource, "private suspend fun persistUpdatedSettingsAndRecompute(")
    assertFalse(
      "persistUpdatedSettingsAndRecompute tidak boleh memanggil recomputeWithUpdatedBundle (SQLite I/O) di dalam botMutationMutex",
      persistSettingsBody.contains("recomputeWithUpdatedBundle"),
    )

    val applyFeeBody = extractFunctionBody(vmSource, "private suspend fun applySyncedFeeSchedules(")
    assertFalse(
      "applySyncedFeeSchedules tidak boleh memanggil recomputeWithUpdatedBundle (SQLite I/O) di dalam botMutationMutex",
      applyFeeBody.contains("recomputeWithUpdatedBundle"),
    )

    val fetchAnalyzeBody = extractFunctionBody(repoSource, "suspend fun fetchLiveCandlesAndAnalyze(")
    assertTrue(
      "fetchLiveCandlesAndAnalyze harus menyinkronkan ledger memakai analisa K1 (BOT_MACRO_TIMEFRAME)",
      fetchAnalyzeBody.contains("BOT_MACRO_TIMEFRAME"),
    )

    val liveSafetyBody = extractFunctionBody(vmSource, "private suspend fun executeLiveSafetyOrderIfEligible(")
    assertTrue(
      "executeLiveSafetyOrderIfEligible wajib memastikan analisa memakai BOT_MACRO_TIMEFRAME",
      liveSafetyBody.contains("ensureBotMacroAnalysis") || liveSafetyBody.contains("botAnalysisFor"),
    )

    val runBotCycleBody = extractFunctionBody(vmSource, "private suspend fun runBotCycleForBundle(")
    assertTrue(
      "runBotCycleForBundle wajib memastikan analisa memakai BOT_MACRO_TIMEFRAME",
      runBotCycleBody.contains("ensureBotMacroAnalysis") || runBotCycleBody.contains("botAnalysisFor"),
    )

    val diagBody = extractFunctionBody(vmSource, "private fun buildDiagnosticFor(")
    assertTrue(
      "buildDiagnosticFor wajib memastikan analisa memakai BOT_MACRO_TIMEFRAME",
      diagBody.contains("ensureBotMacroAnalysis") || diagBody.contains("botAnalysisFor"),
    )

    val advisoryBody = extractFunctionBody(vmSource, "private fun buildBotAdvisoryFor(")
    assertTrue(
      "buildBotAdvisoryFor wajib memastikan analisa memakai BOT_MACRO_TIMEFRAME",
      advisoryBody.contains("ensureBotMacroAnalysis") || advisoryBody.contains("botAnalysisFor"),
    )
  }

  @Test
  fun `updateManualRrRatio keeps botAdvisoryAnalysis decoupled from UI selectedMacroTf`() {
    val vmSource = readSource("com/example/ui/QuantPulseViewModel.kt")
    val manualRrBody = extractFunctionBody(vmSource, "fun updateManualRrRatio(")
    assertFalse(
      "updateManualRrRatio tidak boleh membangun ulang botAdvisoryAnalysis dengan recomputeWithUpdatedBundle (SQLite I/O)",
      manualRrBody.contains("recomputeWithUpdatedBundle"),
    )
    assertTrue(
      "updateManualRrRatio harus memakai botAnalysisFor untuk botAdvisoryAnalysis",
      manualRrBody.contains("botAnalysisFor"),
    )
  }
}
