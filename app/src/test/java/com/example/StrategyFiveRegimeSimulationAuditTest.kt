package com.example

import com.example.data.bot.MultiExchangeCostGuard
import com.example.data.bot.PaperTradingBotEngine
import com.example.data.quant.QuantIndicatorEngine
import com.example.model.AppSettings
import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.ChartTimeframe
import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.LiveTickerSnapshot
import com.example.model.MacroTimeframe
import com.example.model.OhlcvCandle
import com.example.model.ScalpingStrategy
import com.example.model.ShortTimeframe
import com.example.model.VirtualWallets
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP20 audit: five extreme market regimes, Organic vs Seeded, across Indodax / Binance / HTX.
 *
 * Organic = bot starts flat and may only enter via the live strategy path.
 * Seeded  = T1 is opened after warmup so SO / trailing / NO_LOSS_SELL can be observed
 * even when organic entries stay rare.
 *
 * The same dataset is reused before and after tuning so the comparison table is exact.
 */
class StrategyFiveRegimeSimulationAuditTest {

  private val engine = PaperTradingBotEngine()
  private val quant = QuantIndicatorEngine()
  private val settings = AppSettings()

  private enum class Regime(val id: String, val labelId: String) {
    FLASH_DUMP("FLASH_DUMP", "Flash Dump & Dead Cat Bounce"),
    SIDEWAYS("SIDEWAYS", "Sideways / Choppy"),
    STRONG_UPTREND("STRONG_UPTREND", "Strong Uptrend / Reli Cepat"),
    SLOW_BLEED("SLOW_BLEED", "Slow Bleed (Bear Market Panjang)"),
    HIGH_WICK("HIGH_WICK", "High-Wick / Fake Breakout"),
  }

  private enum class Mode { ORGANIC, SEEDED }

  private data class RegimeMetrics(
    val regime: Regime,
    val mode: Mode,
    val exchange: Exchange,
    val entries: Int,
    val soUsed: Int,
    val exitTp: Int,
    val winRatePct: Double,
    val maxUnrealizedDdPct: Double,
    val netProfit: Double,
    val noLossViolations: Int,
    val closedTrades: Int,
    val openAtEnd: Int,
  )

  @Test
  fun fiveRegimeSimulationAudit_printsComparisonTableAndHoldsNoLossSell() {
    val rows = mutableListOf<RegimeMetrics>()
    for (regime in Regime.entries) {
      for (mode in Mode.entries) {
        for (exchange in listOf(Exchange.INDODAX, Exchange.BINANCE, Exchange.HTX)) {
          rows += runRegime(regime, mode, exchange)
        }
      }
    }

    println(renderTable(rows))
    println(renderAggregate(rows))

    val violations = rows.sumOf { it.noLossViolations }
    assertEquals("NO_LOSS_SELL wajib 0 pelanggaran di kelima rezim", 0, violations)

    val sidewaysOrganicEntries = rows
      .filter { it.regime == Regime.SIDEWAYS && it.mode == Mode.ORGANIC }
      .sumOf { it.entries }
    assertEquals(
      "Sideways/choppy tidak boleh overtrade pada jalur Organic",
      0,
      sidewaysOrganicEntries,
    )

    rows.forEach { row ->
      assertTrue("${row.regime.id}/${row.mode}/${row.exchange.id} max DD harus finite", row.maxUnrealizedDdPct.isFinite())
      assertTrue("${row.regime.id}/${row.mode}/${row.exchange.id} profit harus finite", row.netProfit.isFinite())
    }
  }

  private fun runRegime(regime: Regime, mode: Mode, exchange: Exchange): RegimeMetrics {
    val pair = pairFor(exchange)
    val startPrice = startPriceFor(exchange)
    val series = buildRegimeSeries(regime, startPrice)
    val warmup = WARMUP_M15
    val capital = if (exchange == Exchange.INDODAX) 50_000_000.0 else 5_000.0
    var state = BotState(
      executionMode = BotExecutionMode.PAPER_SIMULATION,
      isRunning = true,
      wallets = walletsFor(exchange, capital),
      config = BotConfig(
        targetExchange = exchange,
        activePairs = setOf(pair),
        strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
        entryTimeframe = ShortTimeframe.M5,
        maxOpenPositions = 1,
        capitalAllocationPct = 100,
        orderCapital = capital,
        trailingStopEnabled = true,
        trailingPullbackPercent = 0.70,
        holdUntilProfitEnabled = true,
        noLossSellEnabled = true,
        dcaTriggerDropPct = 2.5,
      ),
    )

    var entries = 0
    var soUsed = 0
    var maxUnrealizedDdPct = 0.0
    var seededOpened = false
    var lastTranches = 0

    for (i in warmup until series.m15.size) {
      val nowSec = series.m15[i].timestampSec + ShortTimeframe.M15.durationSec
      val nowMillis = nowSec * 1000L
      val price = series.m15[i].close
      val shortMap = sliceShort(series, i, nowSec)
      val longMap = sliceLong(series, nowSec, price)
      val analysis = quant.buildMarketAnalysis(
        exchange = exchange,
        symbol = pair,
        ticker = LiveTickerSnapshot(
          exchange = exchange,
          symbol = pair,
          lastPrice = price,
          high24h = price * 1.02,
          low24h = price * 0.98,
          change24hPct = 0.0,
          latencyMs = 12L,
          fetchedAtMillis = nowMillis,
        ),
        selectedMacroTf = MacroTimeframe.D1,
        selectedChartTf = ChartTimeframe.M15,
        shortTermCandles = shortMap,
        longTermCandles = longMap,
        feeProfile = settings.feeProfileFor(exchange, pair),
      )

      if (mode == Mode.SEEDED && !seededOpened && state.openPositions.none { !it.isLiveOrder }) {
        val slotBudget = capital
        val t1 = slotBudget * 0.20
        val before = state.openPositions.size
        state = engine.openVirtualLongPosition(
          currentState = state,
          exchange = exchange,
          pair = pair,
          entryPrice = price,
          capital = t1,
          signalScore = 80,
          entryTfLabel = "5m",
          settings = settings,
          strategy = ScalpingStrategy.MOMENTUM_IMPULSE,
          reasonOverride = "WP20 seeded T1",
          enforceWalletBalance = true,
        )
        if (state.openPositions.size > before) {
          entries += 1
          seededOpened = true
          lastTranches = 1
        }
      }

      val beforeOpen = state.openPositions.filter { !it.isLiveOrder }
      val beforeClosed = state.closedTrades.count { !it.isLiveOrder }
      val (next, _) = engine.evaluateBotWithRealMarket(
        currentState = state,
        analysis = analysis,
        shortTermCandles = shortMap,
        longTermCandles = longMap,
        livePricesByKey = mapOf("${exchange.id}|$pair" to price),
        settings = settings,
        nowMillis = nowMillis,
      )
      state = next

      val afterOpen = state.openPositions.filter { !it.isLiveOrder }
      if (afterOpen.size > beforeOpen.size) {
        entries += afterOpen.size - beforeOpen.size
      }
      afterOpen.forEach { pos ->
        if (pos.activeTranches > lastTranches && lastTranches > 0) {
          soUsed += pos.activeTranches - lastTranches
        }
        lastTranches = pos.activeTranches
        val dd = unrealizedDrawdownPct(pos.entryPrice, pos.currentPrice)
        if (dd > maxUnrealizedDdPct) maxUnrealizedDdPct = dd
      }
      if (afterOpen.isEmpty()) lastTranches = 0

      val newClosed = state.closedTrades.filter { !it.isLiveOrder }.drop(beforeClosed)
      newClosed.forEach { trade ->
        val dd = unrealizedDrawdownPct(trade.entryPrice, min(trade.entryPrice, trade.exitPrice))
        if (dd > maxUnrealizedDdPct) maxUnrealizedDdPct = dd
      }
    }

    val closed = state.closedTrades.filter { !it.isLiveOrder }
    val wins = closed.count { it.netPnlValue > 0.0 }
    val winRate = if (closed.isNotEmpty()) wins.toDouble() / closed.size * 100.0 else 0.0
    val exitTp = closed.count { isTakeProfitExit(it) }
    val netProfit = closed.sumOf { it.netPnlValue } +
      state.openPositions.filter { !it.isLiveOrder }.sumOf { it.unrealizedNetPnlValue }
    val violations = closed.count { violatesNoLossSell(it) }

    return RegimeMetrics(
      regime = regime,
      mode = mode,
      exchange = exchange,
      entries = entries,
      soUsed = soUsed,
      exitTp = exitTp,
      winRatePct = winRate,
      maxUnrealizedDdPct = maxUnrealizedDdPct,
      netProfit = netProfit,
      noLossViolations = violations,
      closedTrades = closed.size,
      openAtEnd = state.openPositions.count { !it.isLiveOrder },
    )
  }

  private data class RegimeSeries(
    val m5: List<OhlcvCandle>,
    val m10: List<OhlcvCandle>,
    val m15: List<OhlcvCandle>,
    val m60: List<OhlcvCandle>,
    val h4: List<OhlcvCandle>,
    val d1: List<OhlcvCandle>,
    val w1: List<OhlcvCandle>,
  )

  private fun buildRegimeSeries(regime: Regime, startPrice: Double): RegimeSeries {
    val startTs = 1_704_067_200L // 2024-01-01 00:00:00 UTC, deterministic
    val m15Count = when (regime) {
      Regime.FLASH_DUMP -> 192
      Regime.SIDEWAYS -> 288
      Regime.STRONG_UPTREND -> 192
      Regime.SLOW_BLEED -> 360
      Regime.HIGH_WICK -> 192
    }
    val m15 = ArrayList<OhlcvCandle>(m15Count)
    var price = startPrice
    for (i in 0 until m15Count) {
      val spec = candleSpec(regime, i, m15Count, price, startPrice)
      val open = price
      val close = (open * (1.0 + spec.ret)).coerceAtLeast(startPrice * 0.05)
      val high = max(open, close) * (1.0 + spec.wickUp)
      val low = min(open, close) * (1.0 - spec.wickDn)
      m15 += OhlcvCandle(
        timestampSec = startTs + i * ShortTimeframe.M15.durationSec,
        open = open,
        high = high,
        low = low,
        close = close,
        volume = spec.volume,
      )
      price = close
    }

    val m5 = resampleDown(m15, ShortTimeframe.M5.durationSec, 3)
    val m10 = aggregate(m5, ShortTimeframe.M10.durationSec, 2)
    val m60 = aggregate(m15, ShortTimeframe.M60.durationSec, 4)
    val regimeH4 = aggregate(m60, MacroTimeframe.H4.durationSec, 4)
    val regimeD1 = aggregate(regimeH4, MacroTimeframe.D1.durationSec, 6)

    val endTs = m15.last().timestampSec + ShortTimeframe.M15.durationSec
    val h4 = prependMacroHistory(
      existing = regimeH4,
      durationSec = MacroTimeframe.H4.durationSec,
      count = 240,
      endPrice = regimeH4.first().open,
      endTs = regimeH4.first().timestampSec,
      drift = macroDrift(regime),
    )
    val d1 = prependMacroHistory(
      existing = regimeD1,
      durationSec = MacroTimeframe.D1.durationSec,
      count = 240,
      endPrice = regimeD1.first().open,
      endTs = regimeD1.first().timestampSec,
      drift = macroDrift(regime),
    )
    val w1 = prependMacroHistory(
      existing = emptyList(),
      durationSec = MacroTimeframe.W1.durationSec,
      count = 80,
      endPrice = d1.last().close,
      endTs = endTs,
      drift = macroDrift(regime),
    )
    return RegimeSeries(m5, m10, m15, m60, h4, d1, w1)
  }

  private data class CandleSpec(
    val ret: Double,
    val wickUp: Double,
    val wickDn: Double,
    val volume: Double,
  )

  private fun candleSpec(
    regime: Regime,
    i: Int,
    n: Int,
    price: Double,
    startPrice: Double,
  ): CandleSpec {
    val warmup = WARMUP_M15
    val t = i - warmup
    return when (regime) {
      Regime.FLASH_DUMP -> when {
        i < warmup -> CandleSpec(0.0012, 0.0020, 0.0018, 1_100.0 + (i % 5) * 30.0)
        t < 16 -> CandleSpec(-0.0125, 0.0030, 0.0080, 2_400.0) // ~-18% dump
        t < 24 -> CandleSpec(0.0050, 0.0040, 0.0020, 1_800.0) // ~+4% dead-cat
        else -> CandleSpec(-0.0045, 0.0025, 0.0060, 1_600.0)
      }
      Regime.SIDEWAYS -> {
        val mid = startPrice
        val target = mid * (1.0 + 0.008 * sin(i / 3.0))
        val ret = ((target - price) / price).coerceIn(-0.006, 0.006)
        CandleSpec(ret, 0.0025, 0.0025, 1_000.0 + (i % 4) * 20.0)
      }
      Regime.STRONG_UPTREND -> when {
        i < warmup -> CandleSpec(0.0014, 0.0022, 0.0016, 1_150.0)
        t % 11 == 7 -> CandleSpec(-0.0040, 0.0020, 0.0035, 1_300.0)
        t % 11 == 8 -> CandleSpec(0.0065, 0.0030, 0.0015, 2_200.0)
        else -> CandleSpec(0.0032, 0.0024, 0.0014, 1_400.0 + (t % 3) * 80.0)
      }
      Regime.SLOW_BLEED -> when {
        i < warmup -> CandleSpec(0.0004, 0.0018, 0.0018, 1_050.0)
        else -> CandleSpec(-0.00115, 0.0016, 0.0024, 1_080.0 + (i % 6) * 15.0)
      }
      Regime.HIGH_WICK -> when {
        i < warmup -> CandleSpec(0.0003, 0.0020, 0.0020, 1_020.0)
        t % 8 == 3 -> CandleSpec(-0.0040, 0.0280, 0.0030, 2_600.0) // tall upper wick, red close
        t % 8 == 6 -> CandleSpec(0.0035, 0.0030, 0.0260, 2_400.0) // deep lower wick, green close
        else -> CandleSpec(0.0004 * sin(i.toDouble()), 0.0030, 0.0030, 1_100.0)
      }
    }
  }

  private fun macroDrift(regime: Regime): Double = when (regime) {
    Regime.FLASH_DUMP -> 0.0010
    Regime.SIDEWAYS -> 0.0
    Regime.STRONG_UPTREND -> 0.0045
    Regime.SLOW_BLEED -> -0.0022
    Regime.HIGH_WICK -> 0.0002
  }

  private fun prependMacroHistory(
    existing: List<OhlcvCandle>,
    durationSec: Long,
    count: Int,
    endPrice: Double,
    endTs: Long,
    drift: Double,
  ): List<OhlcvCandle> {
    val history = ArrayList<OhlcvCandle>(count + existing.size)
    var price = endPrice / (1.0 + drift).powSafe(count)
    for (i in 0 until count) {
      val open = price
      val close = (open * (1.0 + drift + 0.0004 * sin(i / 5.0))).coerceAtLeast(endPrice * 0.05)
      history += OhlcvCandle(
        timestampSec = endTs - (count - i) * durationSec,
        open = open,
        high = max(open, close) * 1.004,
        low = min(open, close) * 0.996,
        close = close,
        volume = 800.0 + (i % 7) * 25.0,
      )
      price = close
    }
    history += existing
    return history
  }

  private fun Double.powSafe(exp: Int): Double {
    var out = 1.0
    repeat(exp) { out *= this }
    return out
  }

  private fun resampleDown(src: List<OhlcvCandle>, childDuration: Long, childrenPerParent: Int): List<OhlcvCandle> {
    val out = ArrayList<OhlcvCandle>(src.size * childrenPerParent)
    src.forEach { parent ->
      val step = (parent.close - parent.open) / childrenPerParent
      var open = parent.open
      for (k in 0 until childrenPerParent) {
        val close = if (k == childrenPerParent - 1) parent.close else open + step
        out += OhlcvCandle(
          timestampSec = parent.timestampSec + k * childDuration,
          open = open,
          high = max(parent.high, max(open, close)),
          low = min(parent.low, min(open, close)),
          close = close,
          volume = parent.volume / childrenPerParent,
        )
        open = close
      }
    }
    return out
  }

  private fun aggregate(src: List<OhlcvCandle>, durationSec: Long, group: Int): List<OhlcvCandle> {
    if (src.isEmpty()) return emptyList()
    val out = ArrayList<OhlcvCandle>()
    var i = 0
    while (i < src.size) {
      val slice = src.subList(i, min(src.size, i + group))
      out += OhlcvCandle(
        timestampSec = slice.first().timestampSec,
        open = slice.first().open,
        high = slice.maxOf { it.high },
        low = slice.minOf { it.low },
        close = slice.last().close,
        volume = slice.sumOf { it.volume },
      )
      i += group
    }
    return out
  }

  private fun sliceShort(series: RegimeSeries, m15Index: Int, nowSec: Long): Map<ShortTimeframe, List<OhlcvCandle>> {
    val m15 = series.m15.take(m15Index + 1)
    val lastM15Ts = m15.last().timestampSec
    fun upTo(candles: List<OhlcvCandle>, duration: Long) =
      candles.filter { it.timestampSec + duration <= nowSec || it.timestampSec <= lastM15Ts }.takeLast(240)
    return mapOf(
      ShortTimeframe.M5 to upTo(series.m5, ShortTimeframe.M5.durationSec),
      ShortTimeframe.M10 to upTo(series.m10, ShortTimeframe.M10.durationSec),
      ShortTimeframe.M15 to m15.takeLast(240),
      ShortTimeframe.M60 to upTo(series.m60, ShortTimeframe.M60.durationSec),
    )
  }

  private fun sliceLong(series: RegimeSeries, nowSec: Long, price: Double): Map<MacroTimeframe, List<OhlcvCandle>> {
    fun closed(candles: List<OhlcvCandle>, duration: Long) =
      candles.filter { it.timestampSec + duration <= nowSec }.ifEmpty {
        candles.filter { it.timestampSec <= nowSec }
      }.takeLast(260)
    return mapOf(
      MacroTimeframe.H4 to closed(series.h4, MacroTimeframe.H4.durationSec),
      MacroTimeframe.D1 to closed(series.d1, MacroTimeframe.D1.durationSec),
      MacroTimeframe.W1 to closed(series.w1, MacroTimeframe.W1.durationSec),
    )
  }

  private fun pairFor(exchange: Exchange): String =
    if (exchange == Exchange.INDODAX) "BTC/IDR" else "BTC/USDT"

  private fun startPriceFor(exchange: Exchange): Double =
    if (exchange == Exchange.INDODAX) 1_000_000_000.0 else 100_000.0

  private fun walletsFor(exchange: Exchange, capital: Double): VirtualWallets =
    if (exchange == Exchange.INDODAX) {
      VirtualWallets(idrAvailable = capital, idrInitialCapital = capital)
    } else {
      VirtualWallets(usdtAvailable = capital, usdtInitialCapital = capital)
    }

  private fun unrealizedDrawdownPct(entry: Double, price: Double): Double {
    if (entry <= 0.0 || !entry.isFinite() || !price.isFinite()) return 0.0
    return max(0.0, ((entry - price) / entry) * 100.0)
  }

  private fun isTakeProfitExit(trade: ClosedTradeRecord): Boolean {
    val reason = trade.exitReason.uppercase(Locale.US)
    return reason.contains("TAKE PROFIT") || reason.contains("TRAILING") || reason.contains("PROFIT FLOOR")
  }

  private fun violatesNoLossSell(trade: ClosedTradeRecord): Boolean {
    if (trade.netPnlValue < -1e-9) return true
    return trade.netPnlPct + 1e-6 < MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT
  }

  private fun renderTable(rows: List<RegimeMetrics>): String {
    val sb = StringBuilder()
    sb.appendLine("=== WP20 StrategyFiveRegimeSimulationAudit ===")
    sb.appendLine(
      "| Rezim | Mode | Bursa | Entry | SO Terpakai | Exit TP | Win Rate | Max Unrealized DD | Profit Bersih | Pelanggaran NO_LOSS_SELL | Closed | Open |",
    )
    sb.appendLine("|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|")
    rows.forEach { r ->
      sb.appendLine(
        "| ${r.regime.labelId} | ${r.mode} | ${r.exchange.displayName} | ${r.entries} | ${r.soUsed} | ${r.exitTp} | " +
          "${fmt(r.winRatePct)}% | ${fmt(r.maxUnrealizedDdPct)}% | ${fmt(r.netProfit)} | ${r.noLossViolations} | ${r.closedTrades} | ${r.openAtEnd} |",
      )
    }
    return sb.toString()
  }

  private fun renderAggregate(rows: List<RegimeMetrics>): String {
    val sb = StringBuilder()
    sb.appendLine("=== WP20 agregat per rezim+mode (jumlah 3 bursa) ===")
    sb.appendLine("| Rezim | Mode | Entry | SO Terpakai | Exit TP | Win Rate | Max Unrealized DD | Profit Bersih | Pelanggaran NO_LOSS_SELL |")
    sb.appendLine("|---|---|---:|---:|---:|---:|---:|---:|---:|")
    for (regime in Regime.entries) {
      for (mode in Mode.entries) {
        val slice = rows.filter { it.regime == regime && it.mode == mode }
        val closed = slice.sumOf { it.closedTrades }
        val winsApprox = slice.sumOf { (it.winRatePct / 100.0) * it.closedTrades }
        val wr = if (closed > 0) winsApprox / closed * 100.0 else 0.0
        sb.appendLine(
          "| ${regime.labelId} | $mode | ${slice.sumOf { it.entries }} | ${slice.sumOf { it.soUsed }} | " +
            "${slice.sumOf { it.exitTp }} | ${fmt(wr)}% | ${fmt(slice.maxOf { it.maxUnrealizedDdPct })}% | " +
            "${fmt(slice.sumOf { it.netProfit })} | ${slice.sumOf { it.noLossViolations }} |",
        )
      }
    }
    return sb.toString()
  }

  private fun fmt(v: Double): String = String.format(Locale.US, "%.4f", v)

  companion object {
    private const val WARMUP_M15 = 80
  }
}
