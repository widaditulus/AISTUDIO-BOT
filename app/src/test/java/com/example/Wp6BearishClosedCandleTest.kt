package com.example

import com.example.data.quant.BearishEntryGate
import com.example.data.quant.FairValueGapZone
import com.example.data.quant.MarketStructureAnalysis
import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.MssType
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacdTrend
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.MarketRegime
import com.example.model.MomentumDirection
import com.example.model.OhlcvCandle
import com.example.model.ShortTermMomentum
import com.example.model.ShortTimeframe
import com.example.model.Structural4hClassification
import com.example.model.Structural4hSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP6 [P1] — Konfirmasi bearish (`BearishEntryGate`) wajib memakai candle tertutup
 * pada timeframe yang sama, memisahkan K2 (`isCapitulationSweepSetup`) vs K4 (`activeFvg?.isValid`),
 * tidak memakai harga live / `nearestResistance` 1H, serta menjaga `hasBullishReversalConfirmation`
 * bebas dari candle berjalan.
 */
class Wp6BearishClosedCandleTest {

  private val engine = QuantIndicatorEngine()

  private fun nowSec(): Long = System.currentTimeMillis() / 1000L

  private fun flatClosedCandles(
    count: Int,
    stepSec: Long,
    nowSec: Long,
    basePrice: Double = 100.0,
    volume: Double = 1_000.0,
  ): List<OhlcvCandle> {
    // Pastikan candle terakhir SUDAH TUTUP: lastTs + stepSec <= nowSec
    val lastClosedTs = nowSec - stepSec - 60L
    return (0 until count).map { idx ->
      val ts = lastClosedTs - (count - 1 - idx) * stepSec
      OhlcvCandle(
        timestampSec = ts,
        open = basePrice,
        high = basePrice + 0.3,
        low = basePrice - 0.3,
        close = basePrice + 0.05,
        volume = volume,
      )
    }
  }

  private fun candlesWithActiveFvgAndLongLowerWickNoSweep(
    stepSec: Long,
    nowSec: Long,
  ): List<OhlcvCandle> {
    val lastClosedTs = nowSec - stepSec - 60L
    val bars = mutableListOf<OhlcvCandle>()
    // 25 candle stabil dengan harga naik perlahan supaya RSI > 38 & ada swing low jauh di bawah (90.0)
    for (i in 0 until 25) {
      val base = 97.0 + i * 0.12
      val low = if (i == 5) 90.0 else base - 0.25
      bars += OhlcvCandle(
        timestampSec = lastClosedTs - (29 - i) * stepSec,
        open = base - 0.05,
        high = base + 0.30,
        low = low,
        close = base + 0.10,
        volume = 1_000.0,
      )
    }
    // 3 candle pembentuk FVG bullish (curr.low > prev2.high & mid hijau)
    val p2 = bars.last()
    bars += OhlcvCandle(
      timestampSec = lastClosedTs - 4 * stepSec,
      open = p2.close,
      high = 100.5,
      low = 99.8,
      close = 100.4,
      volume = 1_000.0,
    )
    bars += OhlcvCandle(
      timestampSec = lastClosedTs - 3 * stepSec,
      open = 100.4,
      high = 103.2,
      low = 100.3,
      close = 103.0,
      volume = 2_000.0,
    )
    bars += OhlcvCandle(
      timestampSec = lastClosedTs - 2 * stepSec,
      open = 103.0,
      high = 104.0,
      low = 102.0, // > 100.5 => FVG bullish valid [100.5..102.0]
      close = 103.8,
      volume = 1_200.0,
    )
    // Candle tertutup sebelum terakhir: tetap di atas FVG
    bars += OhlcvCandle(
      timestampSec = lastClosedTs - stepSec,
      open = 103.8,
      high = 104.2,
      low = 102.6,
      close = 103.6,
      volume = 1_000.0,
    )
    // Candle tertutup terakhir: long lower wick >= 55% + volume spike 5x,
    // tetapi TIDAK menyapu swing low 90.0 (low = 101.2 > 90.0) & RSI > 38 => BUKAN capitulation sweep
    bars += OhlcvCandle(
      timestampSec = lastClosedTs,
      open = 103.6,
      high = 103.9,
      low = 101.2,
      close = 103.7,
      volume = 5_000.0,
    )
    return bars
  }

  private fun buildAnalysis(
    nowSec: Long,
    price: Double,
    nearestResistance: Double,
    shortTermCandles: Map<ShortTimeframe, List<OhlcvCandle>>,
    smcStructure: MarketStructureAnalysis? = null,
    m15Momentum: ShortTermMomentum? = null,
    m60Momentum: ShortTermMomentum? = null,
    regime: MarketRegime = MarketRegime.STRONG_DOWNTREND,
  ): MarketAnalysisState {
    val ticker = LiveTickerSnapshot(
      exchange = Exchange.BINANCE,
      symbol = "BTCUSDT",
      lastPrice = price,
      high24h = price * 1.03,
      low24h = price * 0.97,
      change24hPct = -2.0,
      latencyMs = 15,
      isWebSocketLive = true,
      fetchedAtMillis = nowSec * 1000L,
    )
    val base = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "BTCUSDT",
      ticker = ticker,
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframe.M15,
      shortTermCandles = shortTermCandles,
      longTermCandles = mapOf(
        MacroTimeframe.D1 to flatClosedCandles(30, MacroTimeframe.D1.durationSec, nowSec, basePrice = price),
      ),
    )
    val updatedShortTerm = base.shortTerm.toMutableMap().apply {
      if (m15Momentum != null) put(ShortTimeframe.M15, m15Momentum)
      if (m60Momentum != null) put(ShortTimeframe.M60, m60Momentum)
    }
    return base.copy(
      price = price,
      marketRegime = regime,
      technicalBreakdown = base.technicalBreakdown.copy(nearestResistance = nearestResistance),
      structural4h = Structural4hSnapshot(
        exchange = Exchange.BINANCE,
        pair = "BTCUSDT",
        classification = Structural4hClassification.VALID_BREAKOUT_BEAR,
      ),
      smcStructure = smcStructure,
      shortTerm = updatedShortTerm,
    )
  }

  @Test
  fun formingCandleChanges_doNotChangeBearishEntryGateResult() {
    val now = nowSec()
    val closedM5 = candlesWithActiveFvgAndLongLowerWickNoSweep(ShortTimeframe.M5.durationSec, now)
    val formingA = OhlcvCandle(
      timestampSec = now - 60L, // masih forming (ts + 300 > now)
      open = 103.7,
      high = 104.0,
      low = 103.5,
      close = 103.9,
      volume = 500.0,
    )
    val formingB = OhlcvCandle(
      timestampSec = now - 60L, // masih forming (ts + 300 > now)
      open = 103.7,
      high = 155.0,
      low = 65.0,
      close = 70.0,
      volume = 500_000.0,
    )
    val cfg = BotConfig(
      targetExchange = Exchange.BINANCE,
      entryTimeframe = ShortTimeframe.M5,
      allowBearishSpotReversalEntry = true,
    )
    val settings = AppSettings()
    val closedM15 = flatClosedCandles(30, ShortTimeframe.M15.durationSec, now, basePrice = 103.0)
    val closedM60 = flatClosedCandles(30, ShortTimeframe.M60.durationSec, now, basePrice = 103.0)

    val mapA = mapOf(
      ShortTimeframe.M5 to (closedM5 + formingA),
      ShortTimeframe.M15 to closedM15,
      ShortTimeframe.M60 to closedM60,
    )
    val mapB = mapOf(
      ShortTimeframe.M5 to (closedM5 + formingB),
      ShortTimeframe.M15 to closedM15,
      ShortTimeframe.M60 to closedM60,
    )

    val resultA = BearishEntryGate.evaluate(
      analysis = buildAnalysis(
        nowSec = now,
        price = 103.9,
        nearestResistance = 140.0,
        shortTermCandles = mapA,
        m15Momentum = ShortTermMomentum(ShortTimeframe.M15, MomentumDirection.NEUTRAL, 0, 50.0, 0.0, MacdTrend.RISING, 1.0),
        m60Momentum = ShortTermMomentum(ShortTimeframe.M60, MomentumDirection.NEUTRAL, 0, 50.0, 0.0, MacdTrend.RISING, 1.0),
      ),
      evalCandles = closedM5 + formingA,
      shortTermCandles = mapA,
      config = cfg,
      settings = settings,
      indicatorEngine = engine,
      pairAllowedByOrchestrator = false,
    )
    val resultB = BearishEntryGate.evaluate(
      analysis = buildAnalysis(
        nowSec = now,
        price = 70.0,
        nearestResistance = 71.0,
        shortTermCandles = mapB,
        m15Momentum = ShortTermMomentum(ShortTimeframe.M15, MomentumDirection.BULLISH, 50, 28.0, 1.0, MacdTrend.RISING, 2.0),
        m60Momentum = ShortTermMomentum(ShortTimeframe.M60, MomentumDirection.BULLISH, 50, 35.0, 1.0, MacdTrend.RISING, 2.0),
      ),
      evalCandles = closedM5 + formingB,
      shortTermCandles = mapB,
      config = cfg,
      settings = settings,
      indicatorEngine = engine,
      pairAllowedByOrchestrator = false,
    )

    assertEquals("Perubahan forming candle tidak boleh mengubah hasil gate", resultA, resultB)
  }

  @Test
  fun activeFvg_doesNotDoubleCountAsK2Capitulation() {
    val now = nowSec()
    val closedM5 = candlesWithActiveFvgAndLongLowerWickNoSweep(ShortTimeframe.M5.durationSec, now)
    val forming = OhlcvCandle(
      timestampSec = now - 60L,
      open = 103.7,
      high = 104.0,
      low = 103.5,
      close = 103.8,
      volume = 200.0,
    )
    val fakeM15Fvg = MarketStructureAnalysis(
      evaluatedCandleTimestampSec = now - 960L,
      evaluatedClosePrice = 103.7,
      volumeSpikeRatioClosed = 5.0,
      mssType = MssType.BULLISH_MSS,
      activeFvg = FairValueGapZone(
        lowEdge = 100.5,
        highEdge = 102.0,
        limitEntryPrice = 102.0,
        impulseCandleTimestampSec = now - 1_800L,
        candlesElapsed = 1,
        candlesRemainingTtl = 4,
        isValid = true,
      ),
      isCapitulationSweepSetup = false,
    )
    val map = mapOf(ShortTimeframe.M5 to (closedM5 + forming))
    val result = BearishEntryGate.evaluate(
      analysis = buildAnalysis(
        nowSec = now,
        price = 103.8,
        nearestResistance = 130.0,
        shortTermCandles = map,
        smcStructure = fakeM15Fvg,
      ),
      evalCandles = closedM5 + forming,
      shortTermCandles = map,
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        entryTimeframe = ShortTimeframe.M5,
        allowBearishSpotReversalEntry = true,
      ),
      settings = AppSettings(),
      indicatorEngine = engine,
      pairAllowedByOrchestrator = false,
    )

    assertFalse(
      "activeFvg valid tanpa capitulation sweep tidak boleh memicu K2 (double-count)",
      result.confirmation.k2Capitulation,
    )
  }

  @Test
  fun entryTimeframeM5_doesNotLeakM15SmcStructure() {
    val now = nowSec()
    val flatM5 = flatClosedCandles(30, ShortTimeframe.M5.durationSec, now, basePrice = 100.0)
    val m15BullishSmc = MarketStructureAnalysis(
      evaluatedCandleTimestampSec = now - 960L,
      evaluatedClosePrice = 100.05,
      volumeSpikeRatioClosed = 4.0,
      mssType = MssType.BULLISH_MSS,
      activeFvg = FairValueGapZone(
        lowEdge = 98.0,
        highEdge = 99.0,
        limitEntryPrice = 99.0,
        impulseCandleTimestampSec = now - 1_800L,
        candlesElapsed = 1,
        candlesRemainingTtl = 4,
        isValid = true,
      ),
      isCapitulationSweepSetup = false,
    )
    val map = mapOf(ShortTimeframe.M5 to flatM5)
    val result = BearishEntryGate.evaluate(
      analysis = buildAnalysis(
        nowSec = now,
        price = 100.05,
        nearestResistance = 125.0,
        shortTermCandles = map,
        smcStructure = m15BullishSmc,
      ),
      evalCandles = flatM5,
      shortTermCandles = map,
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        entryTimeframe = ShortTimeframe.M5,
        allowBearishSpotReversalEntry = true,
      ),
      settings = AppSettings(),
      indicatorEngine = engine,
      pairAllowedByOrchestrator = false,
    )

    assertFalse("K1 M5 tidak boleh bocor dari SMC M15", result.confirmation.k1MssBodyClose)
    assertFalse("K4 M5 tidak boleh bocor dari SMC M15", result.confirmation.k4RetestOrFvgWithRr)
  }

  @Test
  fun k4ResistanceAndEntry_useClosedResolvedTimeframeNotLiveOr1hResistance() {
    val now = nowSec()
    // FVG valid di M5 tertutup, close ~103.7, high window tertutup 104.2 (upside hanya ~0.48% < 1.10%)
    val closedM5 = candlesWithActiveFvgAndLongLowerWickNoSweep(ShortTimeframe.M5.durationSec, now)
    val map = mapOf(ShortTimeframe.M5 to closedM5)
    val result = BearishEntryGate.evaluate(
      analysis = buildAnalysis(
        nowSec = now,
        price = 103.7,
        nearestResistance = 140.0, // +35% dari 1H / eksternal — TIDAK boleh dipakai
        shortTermCandles = map,
      ),
      evalCandles = closedM5,
      shortTermCandles = map,
      config = BotConfig(
        targetExchange = Exchange.BINANCE,
        entryTimeframe = ShortTimeframe.M5,
        allowBearishSpotReversalEntry = true,
      ),
      settings = AppSettings(),
      indicatorEngine = engine,
      pairAllowedByOrchestrator = false,
    )

    assertTrue(
      "netProfitPct (${result.confirmation.netProfitPct}) tidak boleh memakai nearestResistance 140.0",
      result.confirmation.netProfitPct < 1.10,
    )
    assertFalse("K4 harus false bila upside candle tertutup TF entry < 1.10%", result.confirmation.k4RetestOrFvgWithRr)
  }

  @Test
  fun hasBullishReversalConfirmation_ignoresLiveFormingShortTermSnapshot() {
    val now = nowSec()
    val flatM15 = flatClosedCandles(30, ShortTimeframe.M15.durationSec, now, basePrice = 100.0)
    val flatM60 = flatClosedCandles(30, ShortTimeframe.M60.durationSec, now, basePrice = 100.0)
    val map = mapOf(
      ShortTimeframe.M15 to flatM15,
      ShortTimeframe.M60 to flatM60,
    )
    val analysis = buildAnalysis(
      nowSec = now,
      price = 100.05,
      nearestResistance = 105.0,
      shortTermCandles = map,
      m15Momentum = ShortTermMomentum(
        timeframe = ShortTimeframe.M15,
        direction = MomentumDirection.BULLISH,
        score = 45,
        rsi14 = 30.0, // seolah candle berjalan memicu oversold + bullish
        macdHist = 1.0,
        macdTrend = MacdTrend.RISING,
        volumeSpike = 2.0,
      ),
      m60Momentum = ShortTermMomentum(
        timeframe = ShortTimeframe.M60,
        direction = MomentumDirection.BULLISH,
        score = 40,
        rsi14 = 45.0,
        macdHist = 1.0,
        macdTrend = MacdTrend.RISING,
        volumeSpike = 1.5,
      ),
    )

    val confirmed = engine.hasBullishReversalConfirmation(
      analysis = analysis,
      shortTermCandles = map,
    )
    assertFalse(
      "hasBullishReversalConfirmation tidak boleh memakai snapshot shortTerm yang memuat candle berjalan",
      confirmed,
    )
  }

  @Test
  fun marketStructureAnalyzer_analyze_keepsAlreadyClosedLastCandleWhenDurationAndNowProvided() {
    val now = nowSec()
    val closedM15 = flatClosedCandles(20, ShortTimeframe.M15.durationSec, now, basePrice = 100.0)
    val expectedLastClosedTs = closedM15.last().timestampSec

    val result = MarketStructureAnalyzer(engine).analyze(
      candles = closedM15,
      includesLiveFormingCandle = true,
      timeframeDurationSec = ShortTimeframe.M15.durationSec,
      nowSec = now,
    )

    assertEquals(
      "WP3 guard: candle terakhir yang sudah tutup tidak boleh dibuang oleh analyze()",
      expectedLastClosedTs,
      result.evaluatedCandleTimestampSec,
    )
  }
}
