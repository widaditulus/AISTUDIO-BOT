package com.example

import com.example.data.bot.BulkMarketPairQuote
import com.example.data.bot.FullMarketScreener
import com.example.data.bot.ScreenerSignalTag
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.OhlcvCandle
import com.example.model.ShortTimeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP8 [P1] — Volume berarah & bebas forming candle:
 * 1. Lonjakan volume pada candle merah (`close < open`) TIDAK boleh menambah skor beli
 *    di `computeShortTermMomentum` maupun scanner (`evaluateScannerOpportunityFromCandles` & `FullMarketScreener`).
 * 2. `calculateVolumeSpike` (dan jalur keputusan momentum/scanner) wajib memakai candle tertutup
 *    tanpa terpengaruh forming candle.
 */
class Wp8DirectionalVolumeTest {

  private val engine = QuantIndicatorEngine()
  private val screener = FullMarketScreener(indicatorEngine = engine, cacheTtlMs = 0L)

  private fun nowSec(): Long = System.currentTimeMillis() / 1000L

  private fun buildIdenticalExceptDirectionSeries(
    nowSec: Long,
    stepSec: Long,
    isGreenLastBar: Boolean,
    lastClosedVolume: Double,
  ): List<OhlcvCandle> {
    val lastClosedTs = nowSec - stepSec - 60L
    val bars = (0 until 29).map { i ->
      val close = 100.0 + i * 0.25
      val open = close - 0.10
      OhlcvCandle(
        timestampSec = lastClosedTs - (29 - i) * stepSec,
        open = open,
        high = close + 0.45,
        low = open - 0.45,
        close = close,
        volume = 1_000.0,
      )
    }
    // Close bar terakhir identik (= 107.25) agar RSI, EMA, MACD, dan ATR identik;
    // yang berbeda HANYA arah candle (`open < close` hijau vs `open > close` merah).
    val targetClose = 107.25
    val open = if (isGreenLastBar) targetClose - 0.90 else targetClose + 0.90
    val lastClosed = OhlcvCandle(
      timestampSec = lastClosedTs,
      open = open,
      high = targetClose + 1.10,
      low = targetClose - 1.10,
      close = targetClose,
      volume = lastClosedVolume,
    )
    return bars + lastClosed
  }

  @Test
  fun computeShortTermMomentum_redVolumeSpikeDoesNotAddBuyScore() {
    val now = nowSec()
    val greenSpike = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = true,
      lastClosedVolume = 3_000.0,
    )
    val redSpike = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = false,
      lastClosedVolume = 3_000.0,
    )
    val redNormal = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = false,
      lastClosedVolume = 1_000.0,
    )

    val momGreen = engine.computeShortTermMomentum(ShortTimeframe.M15, greenSpike)
    val momRedSpike = engine.computeShortTermMomentum(ShortTimeframe.M15, redSpike)
    val momRedNormal = engine.computeShortTermMomentum(ShortTimeframe.M15, redNormal)

    assertTrue(
      "Spike volume candle hijau (${momGreen.score}) harus lebih tinggi dari candle merah (${momRedSpike.score})",
      momGreen.score > momRedSpike.score,
    )
    assertTrue(
      "Spike volume candle merah (${momRedSpike.score}) tidak boleh menambah skor beli di atas volume normal (${momRedNormal.score})",
      momRedSpike.score <= momRedNormal.score,
    )
  }

  @Test
  fun scannerOpportunityFromCandles_redVolumeSpikeDoesNotBoostBuyScoreOrEligibility() {
    val now = nowSec()
    val greenSpike = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = true,
      lastClosedVolume = 3_000.0,
    )
    val redSpike = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = false,
      lastClosedVolume = 3_000.0,
    )
    val redNormal = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = false,
      lastClosedVolume = 1_000.0,
    )

    val oppGreen = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      lastPrice = 107.25,
      change24hPct = 3.0,
      preScore = 70.0,
      timeframe = ShortTimeframe.M15,
      candles = greenSpike,
      quoteVolume24h = 5_000_000.0,
    )
    val oppRedSpike = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      lastPrice = 107.25,
      change24hPct = 3.0,
      preScore = 70.0,
      timeframe = ShortTimeframe.M15,
      candles = redSpike,
      quoteVolume24h = 5_000_000.0,
    )
    val oppRedNormal = engine.evaluateScannerOpportunityFromCandles(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      lastPrice = 107.25,
      change24hPct = 3.0,
      preScore = 70.0,
      timeframe = ShortTimeframe.M15,
      candles = redNormal,
      quoteVolume24h = 5_000_000.0,
    )

    assertTrue("Candle hijau bervolume tinggi harus eligible di scanner", oppGreen.isMomentumEligible)
    assertFalse("Candle merah bervolume tinggi tidak boleh lolos sebagai momentum beli", oppRedSpike.isMomentumEligible)
    assertTrue(
      "buyScorePct candle hijau (${oppGreen.buyScorePct}) harus > candle merah (${oppRedSpike.buyScorePct})",
      oppGreen.buyScorePct > oppRedSpike.buyScorePct,
    )
    assertTrue(
      "Spike volume candle merah (${oppRedSpike.buyScorePct}) tidak boleh menambah buyScorePct vs normal (${oppRedNormal.buyScorePct})",
      oppRedSpike.buyScorePct <= oppRedNormal.buyScorePct,
    )
  }

  @Test
  fun fullMarketScreener_redVolumeSpikeDoesNotBoostPotentialScoreOrEarlyPump() {
    val now = nowSec()
    val greenClosed = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = true,
      lastClosedVolume = 4_000.0,
    )
    val redClosed = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = false,
      lastClosedVolume = 4_000.0,
    )
    val redNormal = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = false,
      lastClosedVolume = 1_000.0,
    )
    val forming = OhlcvCandle(
      timestampSec = now - 60L,
      open = 107.25,
      high = 107.40,
      low = 107.10,
      close = 107.30,
      volume = 500.0,
    )
    val quote = BulkMarketPairQuote(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      baseAsset = "SOL",
      quoteAsset = "USDT",
      lastPrice = 107.30,
      highestBid = 107.25,
      lowestAsk = 107.30,
      quoteVolume24h = 20_000_000.0,
      change24hPct = 4.0,
    )
    val feeProfile = AppSettings().feeProfileFor(Exchange.BINANCE, "SOL/USDT")

    val oppGreen = screener.evaluateStage2Candidate(
      quote = quote,
      candles15m = greenClosed + forming,
      btc1hChangePct = -2.0,
      btc4hChangePct = -2.0,
      feeProfile = feeProfile,
      includesLiveFormingCandle = true,
    )!!
    val oppRedSpike = screener.evaluateStage2Candidate(
      quote = quote,
      candles15m = redClosed + forming,
      btc1hChangePct = -2.0,
      btc4hChangePct = -2.0,
      feeProfile = feeProfile,
      includesLiveFormingCandle = true,
    )!!
    val oppRedNormal = screener.evaluateStage2Candidate(
      quote = quote,
      candles15m = redNormal + forming,
      btc1hChangePct = -2.0,
      btc4hChangePct = -2.0,
      feeProfile = feeProfile,
      includesLiveFormingCandle = true,
    )!!

    assertTrue(
      "Stage2 scanner skor hijau (${oppGreen.potentialScore}) harus > merah (${oppRedSpike.potentialScore})",
      oppGreen.potentialScore > oppRedSpike.potentialScore,
    )
    assertTrue(
      "Stage2 scanner spike volume merah (${oppRedSpike.rawFormulaScore}) tidak boleh menaikkan skor di atas normal (${oppRedNormal.rawFormulaScore})",
      oppRedSpike.rawFormulaScore <= oppRedNormal.rawFormulaScore,
    )
    assertFalse("Candle merah tidak boleh mendapat tag EARLY_PUMP", ScreenerSignalTag.EARLY_PUMP in oppRedSpike.tags)
    assertFalse("Candle merah tidak boleh lolos hasValidEntrySetup hanya karena spike volume", oppRedSpike.hasValidEntrySetup)
  }

  @Test
  fun calculateVolumeSpike_andDecisionMomentum_ignoreLiveFormingCandle() {
    val now = nowSec()
    val closedM15 = buildIdenticalExceptDirectionSeries(
      nowSec = now,
      stepSec = ShortTimeframe.M15.durationSec,
      isGreenLastBar = true,
      lastClosedVolume = 2_000.0, // closed spike = 2.0x
    )
    val formingTiny = OhlcvCandle(
      timestampSec = now - 60L, // belum tutup (ts + 900 > now)
      open = 107.25,
      high = 107.50,
      low = 107.00,
      close = 107.30,
      volume = 50.0,
    )
    val formingHuge = OhlcvCandle(
      timestampSec = now - 60L, // belum tutup (ts + 900 > now)
      open = 107.25,
      high = 112.00,
      low = 107.00,
      close = 111.50,
      volume = 900_000.0,
    )

    val spikeTiny = engine.calculateVolumeSpike(closedM15 + formingTiny)
    val spikeHuge = engine.calculateVolumeSpike(closedM15 + formingHuge)
    assertEquals(
      "calculateVolumeSpike wajib memakai candle tertutup (2.0x), bukan lonjakan candle berjalan",
      2.0,
      spikeTiny,
      0.05,
    )
    assertEquals(
      "Lonjakan volume forming candle tidak boleh mengubah hasil calculateVolumeSpike",
      spikeTiny,
      spikeHuge,
      1e-9,
    )

    val momTiny = engine.computeShortTermMomentum(ShortTimeframe.M15, closedM15 + formingTiny)
    val momHuge = engine.computeShortTermMomentum(ShortTimeframe.M15, closedM15 + formingHuge)
    assertEquals(
      "computeShortTermMomentum.volumeSpike tidak boleh terpengaruh forming candle",
      momTiny.volumeSpike,
      momHuge.volumeSpike,
      1e-9,
    )
  }
}
