package com.example

import com.example.data.quant.BearishEntryGate
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.MarketRegime
import com.example.model.OhlcvCandle
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.ui.liveMacroBlocked
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP11 [P1] — Paritas teks guardrail diagnostik & label UI dengan mesin `BearishEntryGate` (K2).
 */
class Wp11GuardrailTextParityTest {

  private val engine = QuantIndicatorEngine()
  private val settings = AppSettings()

  private fun nowSec(): Long = System.currentTimeMillis() / 1000L

  private fun buildTriggeringS3ShortCandles(nowSec: Long, count: Int = 80): Map<ShortTimeframe, List<OhlcvCandle>> {
    val step15m = ShortTimeframe.M15.durationSec
    val step5m = ShortTimeframe.M5.durationSec
    val step60m = ShortTimeframe.M60.durationSec

    val c15 = (0 until count).map { i ->
      val close = when {
        i < count - 2 -> 120.0 - i * 0.45
        i == count - 2 -> 84.0
        else -> 84.6
      }
      val open = if (i == count - 1) 84.3 else close + 0.35
      val low = if (i == count - 1) 83.0 else close - 0.15
      val high = if (i == count - 1) 84.8 else open + 0.15
      val vol = if (i == count - 1) 2_600.0 else 1_000.0
      OhlcvCandle(nowSec - (count - i) * step15m, open, high, low, close, vol)
    }
    val c5 = c15.mapIndexed { i, c -> c.copy(timestampSec = nowSec - (count - i) * step5m) }
    val c60 = (0 until count).map { i ->
      val p = 110.0 - i * 0.25
      OhlcvCandle(nowSec - (count - i) * step60m, p + 0.2, p + 0.4, p - 0.4, p, 1_000.0)
    }
    return mapOf(
      ShortTimeframe.M5 to c5,
      ShortTimeframe.M15 to c15,
      ShortTimeframe.M60 to c60,
    )
  }

  private fun buildDowntrendMacro(nowSec: Long, count: Int = 80): Map<MacroTimeframe, List<OhlcvCandle>> {
    val c4h = (0 until count).map { i ->
      val p = 130.0 - i * 0.55
      OhlcvCandle(nowSec - (count - i) * MacroTimeframe.H4.durationSec, p + 0.3, p + 0.5, p - 0.5, p, 500.0)
    }
    val c1d = (0 until count).map { i ->
      val p = 75.0 + i * 0.12 // 1D naik
      OhlcvCandle(nowSec - (count - i) * MacroTimeframe.D1.durationSec, p - 0.2, p + 0.4, p - 0.4, p, 700.0)
    }
    return mapOf(MacroTimeframe.H4 to c4h, MacroTimeframe.D1 to c1d)
  }

  private fun buildAnalysis(
    now: Long,
    shortMap: Map<ShortTimeframe, List<OhlcvCandle>>,
    macroMap: Map<MacroTimeframe, List<OhlcvCandle>>,
    forcedRegime: MarketRegime,
  ): MarketAnalysisState {
    val fee = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT")
    val lastPrice = shortMap[ShortTimeframe.M15]!!.last().close
    val base = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      ticker = LiveTickerSnapshot(Exchange.BINANCE, "SOL/USDT", lastPrice, 120.0, 82.0, -2.0, 40L, fetchedAtMillis = now * 1000L),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortMap,
      longTermCandles = macroMap,
      feeProfile = fee,
    )
    return base.copy(marketRegime = forcedRegime)
  }

  @Test
  fun diagnostic_neverBlocksSolelyOnH4D1Downtrend_whenBearishEntryGateAllows() {
    val now = nowSec()
    val shortMap = buildTriggeringS3ShortCandles(now)
    val macroMap = buildDowntrendMacro(now)
    val analysis = buildAnalysis(now, shortMap, macroMap, MarketRegime.WEAK_BULLISH)
    val fee = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT")
    val cfg = BotConfig(
      targetExchange = Exchange.BINANCE,
      activePairs = setOf("SOL/USDT"),
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      macroGuardrailEnabled = true,
      autoAltcoinMode = false,
      allowBearishSpotReversalEntry = false,
    )

    // Pastikan H4 downtrend di analysis.longTerm agar skenario WP11 teruji persis
    val h4Trend = analysis.longTerm.firstOrNull { it.timeframe == MacroTimeframe.H4 }
    assertEquals(MacroDirection.DOWNTREND, h4Trend?.direction)

    val resolved = BearishEntryGate.resolveEntryCandlesWithTimeframe(cfg.entryTimeframe, shortMap)
    val gate = BearishEntryGate.evaluate(
      analysis = analysis,
      evalCandles = resolved.candles,
      shortTermCandles = shortMap,
      config = cfg,
      settings = settings,
      indicatorEngine = engine,
      pairAllowedByOrchestrator = false,
      resolvedTimeframe = resolved.timeframe,
      nowSec = now,
    )
    assertFalse("Prasyarat: BearishEntryGate tidak memblokir pada WEAK_BULLISH", gate.isBlocked)
    assertFalse(
      "liveMacroBlocked tetap identik dengan BearishEntryGate (K2)",
      liveMacroBlocked(gate.isBlocked, h4Down = true, d1Down = false, macroGuardrailEnabled = true),
    )

    val diag = engine.computeBotSignalDiagnostic(
      config = cfg,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = macroMap,
      feeProfile = fee,
      nowSec = now,
    )
    assertFalse(
      "Diagnostik tidak boleh memblokir hanya karena H4/1D turun bila BearishEntryGate mengizinkan (${diag.headline})",
      diag.isBlockedByMacro,
    )
    assertTrue("Diagnostik harus SIAP BELI saat sinyal memicu dan gate mengizinkan", diag.isReadyToBuy)
    assertFalse(
      "Headline lama 'Tren 4H/1D sedang turun' tidak boleh muncul lagi",
      diag.headline.contains("Tren 4H/1D sedang turun", ignoreCase = true),
    )
  }

  @Test
  fun diagnostic_reportsBlocked_whenBearishEntryGateBlocksOnStrongDowntrend() {
    val now = nowSec()
    val shortMap = buildTriggeringS3ShortCandles(now)
    // Macro 4H & 1D naik, tetapi marketRegime STRONG_DOWNTREND memicu BearishEntryGate
    val bullMacro = mapOf(
      MacroTimeframe.H4 to (0 until 80).map { i ->
        val p = 75.0 + i * 0.25
        OhlcvCandle(now - (80 - i) * MacroTimeframe.H4.durationSec, p - 0.2, p + 0.4, p - 0.4, p, 500.0)
      },
      MacroTimeframe.D1 to (0 until 80).map { i ->
        val p = 75.0 + i * 0.30
        OhlcvCandle(now - (80 - i) * MacroTimeframe.D1.durationSec, p - 0.2, p + 0.4, p - 0.4, p, 700.0)
      },
    )
    val analysis = buildAnalysis(now, shortMap, bullMacro, MarketRegime.STRONG_DOWNTREND)
    val fee = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT")
    val cfg = BotConfig(
      targetExchange = Exchange.BINANCE,
      activePairs = setOf("SOL/USDT"),
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      macroGuardrailEnabled = false,
      autoAltcoinMode = false,
      allowBearishSpotReversalEntry = false,
    )

    val diag = engine.computeBotSignalDiagnostic(
      config = cfg,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = bullMacro,
      feeProfile = fee,
      nowSec = now,
    )
    assertTrue("Saat BearishEntryGate memblokir STRONG_DOWNTREND, diagnostik wajib isBlockedByMacro=true", diag.isBlockedByMacro)
    assertFalse("Saat BearishEntryGate memblokir, isReadyToBuy wajib false", diag.isReadyToBuy)
    assertTrue(
      "Headline harus mencerminkan penahanan dari BearishEntryGate (got: ${diag.headline})",
      diag.headline.contains("DITAHAN", ignoreCase = true),
    )
  }

  @Test
  fun uiToggleLabel_accuratelyReflectsMacroTrapGuardrailFunction() {
    val modalsPath = listOf(
      "app/src/main/java/com/example/ui/screens/bot/BotModalsSection.kt",
      "src/main/java/com/example/ui/screens/bot/BotModalsSection.kt",
    ).map(::File).first { it.exists() }
    val source = modalsPath.readText()
    assertFalse(
      "Label toggle usang 'Wajib searah tren jangka panjang (4H & 1D)' harus diperbarui sesuai BearishEntryGate",
      source.contains("Wajib searah tren jangka panjang (4H & 1D)"),
    )
    assertFalse(
      "Subjudul usang 'Blokir entry saat tren makro 4H atau 1D turun' harus diperbarui sesuai BearishEntryGate",
      source.contains("Blokir entry saat tren makro 4H atau 1D turun"),
    )
  }
}
