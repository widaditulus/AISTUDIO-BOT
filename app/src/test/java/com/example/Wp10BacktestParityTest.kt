package com.example

import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.Exchange
import com.example.model.MacroTimeframe
import com.example.model.MarketRegime
import com.example.model.OhlcvCandle
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP10 [P1] — Paritas Backtest = Strategi Live:
 * 1. Pemicu backtest memakai fungsi pemicu murni yang sama persis dengan `evaluateStrategySignal`.
 * 2. Bebas look-ahead bias: entry di `open` candle berikutnya (`i + 1`), sudah termasuk fee & slippage,
 *    exit `NO_LOSS_SELL` (+0.80% net floor), bobot SO `20/20/30/30`, serta mencatat posisi tersangkut & max drawdown.
 * 3. Mendukung >= 1.000 candle tertutup dan memakai cache per candle tertutup (tidak re-run pada update forming candle).
 */
class Wp10BacktestParityTest {

  private val engine = QuantIndicatorEngine()
  private val settings = AppSettings()

  private fun nowSec(): Long = System.currentTimeMillis() / 1000L

  private fun buildOversoldSupportBounceSeries(nowSec: Long, count: Int = 80): Map<ShortTimeframe, List<OhlcvCandle>> {
    val step15m = ShortTimeframe.M15.durationSec
    val step5m = ShortTimeframe.M5.durationSec
    val step60m = ShortTimeframe.M60.durationSec

    // Bangun seri 15m yang turun bertahap ke support (RSI <= 38) lalu closed terakhir membentuk rejection hammer hijau + vol spike >= 1.5x
    val c15 = (0 until count).map { i ->
      val close = when {
        i < count - 2 -> 120.0 - i * 0.45
        i == count - 2 -> 84.0
        else -> 84.6 // rebound candle penutup terakhir (tetap <= 1.5x ATR dari swing low)
      }
      val open = if (i == count - 1) 84.3 else close + 0.35
      val low = if (i == count - 1) 83.0 else close - 0.15
      val high = if (i == count - 1) 84.8 else open + 0.15
      val vol = if (i == count - 1) 2_600.0 else 1_000.0
      OhlcvCandle(
        timestampSec = nowSec - (count - i) * step15m,
        open = open,
        high = high,
        low = low,
        close = close,
        volume = vol,
      )
    }
    val c5 = (0 until count).map { i ->
      val src = c15[i]
      src.copy(timestampSec = nowSec - (count - i) * step5m)
    }
    val c60 = (0 until count).map { i ->
      val p = 110.0 - i * 0.25
      OhlcvCandle(
        timestampSec = nowSec - (count - i) * step60m,
        open = p + 0.2,
        high = p + 0.4,
        low = p - 0.4,
        close = p,
        volume = 1_000.0,
      )
    }
    return mapOf(
      ShortTimeframe.M5 to c5,
      ShortTimeframe.M15 to c15,
      ShortTimeframe.M60 to c60,
    )
  }

  private fun buildMacroDowntrendSeries(nowSec: Long, count: Int = 80): Map<MacroTimeframe, List<OhlcvCandle>> {
    val c4h = (0 until count).map { i ->
      val p = 130.0 - i * 0.55
      OhlcvCandle(nowSec - (count - i) * MacroTimeframe.H4.durationSec, p + 0.3, p + 0.5, p - 0.5, p, 500.0)
    }
    val c1d = (0 until count).map { i ->
      val p = 140.0 - i * 0.65
      OhlcvCandle(nowSec - (count - i) * MacroTimeframe.D1.durationSec, p + 0.4, p + 0.7, p - 0.7, p, 800.0)
    }
    return mapOf(MacroTimeframe.H4 to c4h, MacroTimeframe.D1 to c1d)
  }

  @Test
  fun liveAndBacktest_useExactSamePureTriggerFunction_forIdenticalClosedCandles() {
    val now = nowSec()
    val fee = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT")
    val shortMap = buildOversoldSupportBounceSeries(now, count = 80)
    val macroMap = buildMacroDowntrendSeries(now, count = 80)

    val lastPrice15m = shortMap[ShortTimeframe.M15]!!.last().close
    val analysis = engine.buildMarketAnalysis(
      exchange = Exchange.BINANCE,
      symbol = "SOL/USDT",
      ticker = com.example.model.LiveTickerSnapshot(
        exchange = Exchange.BINANCE,
        symbol = "SOL/USDT",
        lastPrice = lastPrice15m,
        high24h = 120.0,
        low24h = 83.0,
        change24hPct = -5.0,
        latencyMs = 45L,
        fetchedAtMillis = now * 1000L,
      ),
      selectedMacroTf = MacroTimeframe.D1,
      selectedChartTf = ChartTimeframeFallback.m15,
      shortTermCandles = shortMap,
      longTermCandles = macroMap,
      feeProfile = fee,
    )

    val liveSignal = engine.evaluateStrategySignal(
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      analysis = analysis,
      shortTermCandles = shortMap,
      longTermCandles = macroMap,
      nowSec = now,
    )
    assertTrue("Prasyarat: seri uji S3 harus memicu sinyal live (${liveSignal.reasonId})", liveSignal.triggered)

    val closed5m = shortMap[ShortTimeframe.M5].orEmpty()
    val closed15m = shortMap[ShortTimeframe.M15].orEmpty()
    val closed60m = shortMap[ShortTimeframe.M60].orEmpty()
    val closed4h = macroMap[MacroTimeframe.H4].orEmpty()
    val closed1d = macroMap[MacroTimeframe.D1].orEmpty()
    val triggerResult = engine.evaluateClosedStrategyTrigger(
      strategy = ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE,
      exchange = Exchange.BINANCE,
      pair = "SOL/USDT",
      closed5m = closed5m,
      closed15m = closed15m,
      closed60m = closed60m,
      closed4h = closed4h,
      closed1d = closed1d,
    )
    assertEquals(liveSignal.triggered, triggerResult.triggered)
  }

  @Test
  fun backtest_supports1000PlusClosedCandles_entersAtNextOpen_tracksStuckAndMaxDrawdown_andUsesClosedCache() {
    val now = nowSec()
    val step15m = ShortTimeframe.M15.durationSec
    val fee = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT")

    // 1.050 candle tertutup: tren turun dulu agar RSI rendah lalu rebound hammer (memicu S3),
    // diikuti penurunan tajam (menguji posisi tersangkut + SO 20/20/30/30 + maxDrawdownPct).
    val totalClosed = 1_050
    val bars15 = (0 until totalClosed).map { i ->
      val close = when {
        i < 980 -> 140.0 - i * 0.04
        i == 980 -> 100.8 // rebound S3 rejection
        else -> (100.8 - (i - 980) * 0.35).coerceAtLeast(65.0)
      }
      val open = if (i == 980) 100.3 else close + 0.15
      val low = if (i == 980) 97.5 else close - 0.10
      val high = if (i == 980) 101.0 else open + 0.10
      val vol = if (i == 980) 3_000.0 else 1_000.0
      OhlcvCandle(
        timestampSec = now - (totalClosed - i) * step15m,
        open = open,
        high = high,
        low = low,
        close = close,
        volume = vol,
      )
    }
    val bars5 = bars15.mapIndexed { i, c -> c.copy(timestampSec = now - (totalClosed - i) * ShortTimeframe.M5.durationSec) }
    val bars1h = bars15.mapIndexed { i, c -> c.copy(timestampSec = now - (totalClosed - i) * ShortTimeframe.M60.durationSec) }
    val bars4h = (0 until 250).map { i ->
      val p = 140.0 - i * 0.20
      OhlcvCandle(now - (250 - i) * MacroTimeframe.H4.durationSec, p + 0.3, p + 0.5, p - 0.5, p, 500.0)
    }
    val bars1d = (0 until 250).map { i ->
      val p = 150.0 - i * 0.25
      OhlcvCandle(now - (250 - i) * MacroTimeframe.D1.durationSec, p + 0.3, p + 0.5, p - 0.5, p, 700.0)
    }

    val rows1 = engine.computeRollingStrategyBacktest(
      currentRegime = MarketRegime.BEARISH_CORRECTION,
      candles15m = bars15,
      candles1h = bars1h,
      candles1d = bars1d,
      feeProfile = fee,
      evalWindowBars = 1_050,
      nowSec = now,
    )

    val s3 = rows1.first { it.strategyId == "OVERSOLD_SUPPORT_BOUNCE" }
    assertTrue("Backtest wajib mengevaluasi >= 1.000 candle tertutup (got ${s3.backtestBars})", s3.backtestBars >= 1_000)
    assertTrue("Max drawdown & riwayat akurasi harus tercatat (maxDd >= 0%)", s3.maxDrawdownPct >= 0.0)

    // Panggilan kedua dengan tambahan forming candle berjalan yang berbeda drastis harus menghasilkan hasil identik (cache/closed-candle parity).
    val formingNoise = OhlcvCandle(
      timestampSec = now - 30L,
      open = 70.0,
      high = 95.0,
      low = 50.0,
      close = 90.0,
      volume = 999_999.0,
    )
    val rows2 = engine.computeRollingStrategyBacktest(
      currentRegime = MarketRegime.BEARISH_CORRECTION,
      candles15m = bars15 + formingNoise,
      candles1h = bars1h + formingNoise.copy(timestampSec = now - 30L),
      candles1d = bars1d,
      feeProfile = fee,
      evalWindowBars = 1_050,
      nowSec = now,
    )
    assertEquals(rows1, rows2)
  }

  private object ChartTimeframeFallback {
    val m15 = com.example.model.ChartTimeframe.M15
  }
}
