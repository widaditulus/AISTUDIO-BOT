package com.example.data.bot

import com.example.data.quant.FvgOrderLifecycleStatus
import com.example.data.quant.MarketStructureAnalyzer
import com.example.data.quant.MssType
import com.example.data.quant.PendingFvgLimitOrder
import com.example.model.BotConfig
import com.example.model.MarketRegime
import com.example.model.OhlcvCandle
import com.example.model.OpenPosition
import java.util.Locale

enum class OrchestratorDecisionStatus(val labelId: String) {
  MANUAL_PAIR_MODE("MODE MANUAL PAIR"),
  LOCKED_ALTCOIN("AUTO-ALTCOIN LOCKED"),
  DECOUPLING_CONTINUING("DECOUPLING AKTIF (ANTI-JEDA)"),
  WAITING_SETUP("MEMINDAI SETUP VALID"),
  BOT_JEDA_CRASH_GUARD("BOT JEDA (CRASH BTC ≤ -3.5%)"),
}

data class OrchestrationDecision(
  val status: OrchestratorDecisionStatus = OrchestratorDecisionStatus.MANUAL_PAIR_MODE,
  val shouldPauseBot: Boolean = false,
  val lockedPair: String? = null,
  val lockedOpportunity: AltcoinOpportunity? = null,
  val btc1hChangePct: Double = 0.0,
  val btc4hChangePct: Double = 0.0,
  val btcRegime: MarketRegime? = null,
  val bypassBtcMacroPause: Boolean = false,
  val isPositionLocked: Boolean = false,
  val pendingFvgOrderToQueue: PendingFvgLimitOrder? = null,
  val headlineId: String = "Mode Pair Manual Aktif",
  val detailId: String = "Bot memantau pair terpilih di pengaturan.",
  val pipelineStatusLine: String = "Mode Manual: memantau pasangan terpilih.",
  val slotAllocationPlan: SlotAllocationPlan? = null,
  val downtrendDecision: DowntrendStrategyDecision? = null,
)

data class FvgOrderReconciliationResult(
  val activePendingOrders: List<PendingFvgLimitOrder>,
  val filledOrders: List<Pair<PendingFvgLimitOrder, Double>>,
  val expiredOrInvalidatedNotes: List<String>,
)

/**
 * Adaptive Multi-Asset Auto-Switching & Anti-Pause Engine.
 *
 * - Monitors BTC in the background as a macro benchmark (`btc1hChangePct`, `btc4hChangePct`, `btcRegime`).
 * - When `autoAltcoinMode` is active, enforces strict Position & FVG Pending Lock (Max Active Positions = 1):
 *   once a position is open or an FVG Limit Order is pending, locks that pair without switching or splitting capital.
 * - Otherwise locks onto the #1 highest-scoring altcoin passing Path A / Path B and Net-Profit Floor (>= 1.10% net).
 * - Triggers protective `BOT JEDA` ONLY if `btc1hChangePct <= -3.5%` AND zero altcoins score `>= 60`.
 */
class AdaptiveBotOrchestrator(
  private val structureAnalyzer: MarketStructureAnalyzer = MarketStructureAnalyzer(),
) {

  fun evaluateOrchestration(
    config: BotConfig,
    scanSnapshot: FullMarketScanSnapshot?,
    btcRegime: MarketRegime? = null,
    existingPendingFvgOrders: List<PendingFvgLimitOrder> = emptyList(),
    openPositions: List<OpenPosition> = emptyList(),
    slotPlan: SlotAllocationPlan? = null,
    downtrendDecision: DowntrendStrategyDecision? = null,
  ): OrchestrationDecision {
    val btc1h = scanSnapshot?.btc1hChangePct ?: 0.0
    val btc4h = scanSnapshot?.btc4hChangePct ?: 0.0
    val opportunities = scanSnapshot?.opportunities.orEmpty()
    val totalUniverse = scanSnapshot?.totalUniversePairs ?: 0
    val stage1Passed = scanSnapshot?.stage1PassedCount ?: 0
    val stage2Count = scanSnapshot?.stage2EvaluatedCount ?: 0

    if (!config.autoAltcoinMode) {
      val manualSummary = "Radar Latar: $totalUniverse Koin → Filter: $stage1Passed → Mode Manual (${config.activePairs.joinToString(", ")})"
      return OrchestrationDecision(
        status = OrchestratorDecisionStatus.MANUAL_PAIR_MODE,
        shouldPauseBot = false,
        lockedPair = config.activePairs.firstOrNull(),
        lockedOpportunity = opportunities.firstOrNull { it.symbol in config.activePairs },
        btc1hChangePct = btc1h,
        btc4hChangePct = btc4h,
        btcRegime = btcRegime,
        bypassBtcMacroPause = false,
        headlineId = "Mode Manual (${config.activePairs.joinToString(", ")})",
        detailId = "Bot menjalankan strategi pada pasangan yang dipilih manual. Aktifkan Auto-Altcoin untuk rotasi otomatis seluruh pasar.",
        pipelineStatusLine = manualSummary,
        slotAllocationPlan = slotPlan,
        downtrendDecision = downtrendDecision,
      )
    }

    val hasFreeMultiSlot = slotPlan != null && slotPlan.availableFreeSlots > 0
    val lockedUpperPairs = slotPlan?.lockedPairs ?: emptySet()

    // Enforce strict Position Lock when multi-slot has zero free capacity (or legacy single-slot mode)
    val activeOpenPos = openPositions.firstOrNull()
    if (activeOpenPos != null && !hasFreeMultiSlot) {
      val matchedOpp = opportunities.firstOrNull { it.symbol.equals(activeOpenPos.pair, ignoreCase = true) }
      val lockLine = "Radar: $totalUniverse Koin → Filter: $stage1Passed → Posisi Terkunci: ${activeOpenPos.pair} (Anti-Split Capital)"
      return OrchestrationDecision(
        status = OrchestratorDecisionStatus.LOCKED_ALTCOIN,
        shouldPauseBot = false,
        lockedPair = activeOpenPos.pair,
        lockedOpportunity = matchedOpp,
        btc1hChangePct = btc1h,
        btc4hChangePct = btc4h,
        btcRegime = btcRegime,
        bypassBtcMacroPause = true,
        isPositionLocked = true,
        pendingFvgOrderToQueue = null,
        headlineId = "Posisi Aktif Terkunci: ${activeOpenPos.pair}",
        detailId = "Max Active Position = 1 aktif. Radar tetap memperbarui watchlist di latar tanpa memindahkan pair sampai posisi ${activeOpenPos.pair} selesai.",
        pipelineStatusLine = lockLine,
        slotAllocationPlan = slotPlan,
        downtrendDecision = downtrendDecision,
      )
    }

    // Strict Pending FVG Limit Order Lock when multi-slot has zero free capacity
    val activePendingFvg = existingPendingFvgOrders.firstOrNull()
    if (activePendingFvg != null && !hasFreeMultiSlot) {
      val matchedOpp = opportunities.firstOrNull { it.symbol.equals(activePendingFvg.pair, ignoreCase = true) }
      val fvgLine = "Radar: $totalUniverse Koin → Filter: $stage1Passed → FVG Lock: ${activePendingFvg.pair} (TTL ${activePendingFvg.remainingCandles}/${activePendingFvg.maxTtlCandles} candle)"
      return OrchestrationDecision(
        status = OrchestratorDecisionStatus.LOCKED_ALTCOIN,
        shouldPauseBot = false,
        lockedPair = activePendingFvg.pair,
        lockedOpportunity = matchedOpp,
        btc1hChangePct = btc1h,
        btc4hChangePct = btc4h,
        btcRegime = btcRegime,
        bypassBtcMacroPause = true,
        isPositionLocked = true,
        pendingFvgOrderToQueue = null,
        headlineId = "Antrean Limit FVG Terkunci: ${activePendingFvg.pair}",
        detailId = "Menunggu pullback ke tepi FVG (sisa ${activePendingFvg.remainingCandles}/${activePendingFvg.maxTtlCandles} candle). Pair tidak berpindah hingga order terisi atau kedaluwarsa.",
        pipelineStatusLine = fvgLine,
        slotAllocationPlan = slotPlan,
        downtrendDecision = downtrendDecision,
      )
    }

    if (scanSnapshot == null || opportunities.isEmpty()) {
      val crashOnlyNoScan = btc1h <= BTC_CRASH_1H_THRESHOLD_PCT
      return if (crashOnlyNoScan) {
        OrchestrationDecision(
          status = OrchestratorDecisionStatus.BOT_JEDA_CRASH_GUARD,
          shouldPauseBot = true,
          btc1hChangePct = btc1h,
          btc4hChangePct = btc4h,
          btcRegime = btcRegime,
          headlineId = "BOT JEDA: BTC Crash ${"%.2f".format(Locale.US, btc1h)}% (1J)",
          detailId = "BTC anjlok ≤ -3.5% dalam 1 jam dan belum ada altcoin dengan Skor Potensi ≥ 60.",
          pipelineStatusLine = "Radar: $totalUniverse Koin → BTC 1J ${"%.2f".format(Locale.US, btc1h)}% → BOT JEDA PROTEKTIF",
        )
      } else {
        OrchestrationDecision(
          status = OrchestratorDecisionStatus.WAITING_SETUP,
          shouldPauseBot = false,
          btc1hChangePct = btc1h,
          btc4hChangePct = btc4h,
          btcRegime = btcRegime,
          headlineId = "Auto-Radar Memindai Pasar...",
          detailId = "Mengumpulkan data Likuiditas, Spread ≤ 0.35%, & Struktur SMC (MSS/FVG/Sweep) seluruh bursa.",
          pipelineStatusLine = "Radar: $totalUniverse Koin → Filter: $stage1Passed → Memindai Top 7 Kandidat...",
        )
      }
    }

    // Check protective BOT JEDA rule: ONLY if BTC 1h <= -3.5% AND zero altcoins achieve PotentialScore >= 60
    val hasHighScoreAltcoin = opportunities.any { it.potentialScore >= MIN_ANTI_PAUSE_ALTCOIN_SCORE }
    if (btc1h <= BTC_CRASH_1H_THRESHOLD_PCT && !hasHighScoreAltcoin) {
      return OrchestrationDecision(
        status = OrchestratorDecisionStatus.BOT_JEDA_CRASH_GUARD,
        shouldPauseBot = true,
        btc1hChangePct = btc1h,
        btc4hChangePct = btc4h,
        btcRegime = btcRegime,
        bypassBtcMacroPause = false,
        headlineId = "BOT JEDA PROTEKTIF: BTC ${"%.2f".format(Locale.US, btc1h)}% (1J)",
        detailId = "BTC turun ekstrem ≤ -3.5% (1J) dan tidak ada altcoin yang mencapai Skor Potensi ≥ 60. Eksekusi ditahan demi keamanan modal.",
        pipelineStatusLine = "Radar: $totalUniverse Koin → Filter: $stage1Passed → BTC 1J ${"%.2f".format(Locale.US, btc1h)}% → BOT JEDA PROTEKTIF",
      )
    }

    // Pick #1 highest-scoring altcoin not already locked that passes Path A/B, Net-Profit Floor, and is NOT fakeout-blocked
    val bestActionable = opportunities
      .filter {
        it.symbol.uppercase(Locale.US) !in lockedUpperPairs &&
          !it.structure.isFakeoutBlocked &&
          it.hasValidEntrySetup &&
          it.passesNetProfitFloor &&
          it.netProfitAtResistancePct >= FullMarketScreener.MIN_ENTRY_EXPECTED_NET_PCT &&
          it.netProfitAfterFeePct > 0.0
      }
      .maxByOrNull { it.potentialScore }

    if (bestActionable == null) {
      val topCandidate = opportunities.firstOrNull { !it.structure.isFakeoutBlocked && it.symbol.uppercase(Locale.US) !in lockedUpperPairs }
      val waitTail = topCandidate?.funnelSkipReasonId ?: "Menunggu Close Badan Penuh MSS / 5m Sweep..."
      val waitLine = if (topCandidate != null) {
        "Radar: $totalUniverse Koin → Lolos Filter: $stage1Passed → Top $stage2Count: ${topCandidate.symbol} (Skor ${topCandidate.potentialScore}) → $waitTail"
      } else {
        "Radar: $totalUniverse Koin → Lolos Filter: $stage1Passed → Belum ada kandidat lolos seleksi SMC"
      }
      return OrchestrationDecision(
        status = OrchestratorDecisionStatus.WAITING_SETUP,
        shouldPauseBot = false,
        lockedPair = topCandidate?.symbol ?: activeOpenPos?.pair,
        lockedOpportunity = topCandidate,
        btc1hChangePct = btc1h,
        btc4hChangePct = btc4h,
        btcRegime = btcRegime,
        bypassBtcMacroPause = false,
        headlineId = topCandidate?.let {
          "Radar Pantau #1: ${it.symbol} (Skor ${it.potentialScore})"
        } ?: "Menunggu Setup SMC / Breakout Valid",
        detailId = topCandidate?.let {
          "${it.symbol} memimpin radar (${it.noteId}). Status: $waitTail."
        } ?: "Belum ada altcoin yang memenuhi syarat Likuiditas & Spread ≤ 0.35%.",
        pipelineStatusLine = waitLine,
        slotAllocationPlan = slotPlan,
        downtrendDecision = downtrendDecision,
      )
    }

    val btcWeakOrSideways = btcRegime == MarketRegime.BEARISH_CORRECTION ||
      btcRegime == MarketRegime.STRONG_DOWNTREND ||
      btcRegime == MarketRegime.SIDEWAYS_RANGING ||
      btc1h < 0.0

    val fvgToQueue = if (bestActionable.structure.mssType == MssType.BULLISH_MSS &&
      bestActionable.structure.activeFvg?.isValid == true
    ) {
      structureAnalyzer.createPendingFvgLimitOrder(
        exchangeId = bestActionable.exchange.id,
        pair = bestActionable.symbol,
        strategyId = bestActionable.recommendedStrategy.id,
        structure = bestActionable.structure,
        potentialScore = bestActionable.potentialScore,
      )
    } else {
      null
    }

    val status = if (btcWeakOrSideways && bestActionable.isDecouplingVsBtc) {
      OrchestratorDecisionStatus.DECOUPLING_CONTINUING
    } else {
      OrchestratorDecisionStatus.LOCKED_ALTCOIN
    }

    val headline = if (status == OrchestratorDecisionStatus.DECOUPLING_CONTINUING) {
      "Decoupling Lock #1: ${bestActionable.symbol} (Skor ${bestActionable.potentialScore})"
    } else {
      "Auto-Altcoin Lock #1: ${bestActionable.symbol} (Skor ${bestActionable.potentialScore})"
    }

    val detail = buildString {
      append("${bestActionable.symbol} (${bestActionable.primaryTag?.badgeText ?: bestActionable.structure.summaryTag}) ")
      append("vs BTC +${"%.2f".format(Locale.US, bestActionable.relativeStrengthVsBtcPct)}% • ")
      append("Vol ${"%.1f".format(Locale.US, bestActionable.volumeSpikeRatio)}x • ")
      append("Est. Net +${"%.2f".format(Locale.US, bestActionable.netProfitAtResistancePct)}%.")
      if (btcWeakOrSideways) {
        append(" Anti-Jeda aktif meski BTC ${"%.2f".format(Locale.US, btc1h)}% (1J).")
      }
    }

    val execTag = if (fvgToQueue != null) {
      "Antre Limit FVG (TTL ${fvgToQueue.maxTtlCandles})"
    } else {
      "Siap Eksekusi (${bestActionable.structure.summaryTag})"
    }
    val readyLine = "Radar: $totalUniverse Koin → Lolos Filter: $stage1Passed → Top: ${bestActionable.symbol} (Skor ${bestActionable.potentialScore}) → $execTag"

    return OrchestrationDecision(
      status = status,
      shouldPauseBot = false,
      lockedPair = bestActionable.symbol,
      lockedOpportunity = bestActionable,
      btc1hChangePct = btc1h,
      btc4hChangePct = btc4h,
      btcRegime = btcRegime,
      bypassBtcMacroPause = true,
      pendingFvgOrderToQueue = fvgToQueue,
      headlineId = headline,
      detailId = detail,
      pipelineStatusLine = readyLine,
      slotAllocationPlan = slotPlan,
      downtrendDecision = downtrendDecision,
    )
  }

  fun reconcilePendingFvgOrders(
    existingOrders: List<PendingFvgLimitOrder>,
    candlesByExchangePair: Map<String, List<OhlcvCandle>>,
    livePricesByKey: Map<String, Double>,
  ): FvgOrderReconciliationResult {
    if (existingOrders.isEmpty()) {
      return FvgOrderReconciliationResult(emptyList(), emptyList(), emptyList())
    }
    val remainingOrders = mutableListOf<PendingFvgLimitOrder>()
    val filled = mutableListOf<Pair<PendingFvgLimitOrder, Double>>()
    val notes = mutableListOf<String>()

    for (order in existingOrders) {
      val key = "${order.exchangeId}|${order.pair}"
      val candles = candlesByExchangePair[key].orEmpty()
      val livePrice = livePricesByKey[key] ?: 0.0
      if (candles.size < 6) {
        remainingOrders.add(order)
        continue
      }
      val eval = structureAnalyzer.evaluatePendingFvgOrder(
        order = order,
        candles = candles,
        livePrice = livePrice,
        includesLiveFormingCandle = true,
      )
      when (eval.status) {
        FvgOrderLifecycleStatus.FILLED -> {
          val fillPrice = eval.fillPrice ?: order.limitEntryPrice
          filled.add(order to fillPrice)
        }
        FvgOrderLifecycleStatus.EXPIRED, FvgOrderLifecycleStatus.INVALIDATED -> {
          notes.add("${order.pair}: ${eval.reasonId}")
        }
        FvgOrderLifecycleStatus.PENDING -> {
          remainingOrders.add(order.copy(remainingCandles = eval.remainingCandles))
        }
      }
    }
    return FvgOrderReconciliationResult(
      activePendingOrders = remainingOrders,
      filledOrders = filled,
      expiredOrInvalidatedNotes = notes,
    )
  }

  fun isPairAllowedToBypassBtcBearishLock(
    config: BotConfig,
    symbol: String,
    scanSnapshot: FullMarketScanSnapshot?,
  ): Boolean {
    if (!config.autoAltcoinMode) return false
    val base = symbol.substringBefore('/').trim().uppercase(Locale.US)
    if (base in FullMarketScreener.MEGA_CAP_BASES) return false
    if (scanSnapshot == null) return false
    val btc1h = scanSnapshot.btc1hChangePct
    val hasHighScore = scanSnapshot.opportunities.any { it.potentialScore >= MIN_ANTI_PAUSE_ALTCOIN_SCORE }
    if (btc1h <= BTC_CRASH_1H_THRESHOLD_PCT && !hasHighScore) return false

    val opp = scanSnapshot.opportunities.firstOrNull { it.symbol.equals(symbol, ignoreCase = true) }
      ?: return false
    return !opp.structure.isFakeoutBlocked &&
      opp.hasValidEntrySetup &&
      (opp.isDecouplingVsBtc || opp.potentialScore >= MIN_ANTI_PAUSE_ALTCOIN_SCORE)
  }

  companion object {
    const val BTC_CRASH_1H_THRESHOLD_PCT = -3.5
    const val MIN_ANTI_PAUSE_ALTCOIN_SCORE = 60
  }
}
