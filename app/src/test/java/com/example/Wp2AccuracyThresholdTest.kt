package com.example

import com.example.data.local.SignalLedgerEvaluator
import com.example.model.Exchange
import com.example.model.MarketRegime
import com.example.model.SignalAuditStatus
import com.example.model.SignalHistoryEntry
import com.example.model.StrategyAccuracyRow
import com.example.model.StrategyEligibilityStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP2 [P0] — Ambang akurasi K3:
 * - Satu-satunya aturan kelayakan: isStrategyAccuracyEligible (min 30 sampel, win-rate >= 50%, avg net > 0)
 * - Badge membedakan "Sampel Kurang" (< 30 sampel) vs "Performa Buruk" (>= 30 sampel tapi gagal syarat)
 */
class Wp2AccuracyThresholdTest {

  private fun baseRow(btWins: Int, btLosses: Int, avgNet: Double) = StrategyAccuracyRow(
    strategyId = "EMA_PULLBACK_TREND",
    strategyName = "EMA Pullback Trend",
    timeframe = "15m",
    backtestBars = 120,
    regimeMatchedBars = 60,
    backtestWins = btWins,
    backtestLosses = btLosses,
    totalWins = btWins,
    totalLosses = btLosses,
    totalTrades = btWins + btLosses,
    winRatePct = if (btWins + btLosses > 0) btWins * 100.0 / (btWins + btLosses) else 0.0,
    avgNetProfitPct = avgNet,
    eligibilityStatus = StrategyEligibilityStatus.RISIKO_TINGGI,
    eligibilityReasonId = "",
  )

  private fun ledgerEntry(id: Long, status: SignalAuditStatus, realizedPct: Double) = SignalHistoryEntry(
    id = id,
    exchange = Exchange.BINANCE,
    pair = "BTC/USDT",
    timeframe = "15m",
    strategyName = "EMA Pullback Trend",
    marketRegime = MarketRegime.WEAK_BULLISH,
    entryPrice = 100.0,
    breakevenPrice = 100.3,
    netTpPrice = 102.0,
    slPrice = 98.0,
    createdAtMillis = 1_765_000_000_000L + id * 60_000L,
    status = status,
    realizedNetPct = realizedPct,
    filledAtMillis = 1_765_000_000_000L + id * 60_000L,
  )

  @Test
  fun `2 samples and 29 samples are never eligible even with high win rate and positive net`() {
    // 2 samples (old threshold bug)
    val twoMerged = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(
      backtestRows = listOf(baseRow(btWins = 0, btLosses = 0, avgNet = 0.0)),
      history = listOf(
        ledgerEntry(1L, SignalAuditStatus.WIN, 1.8),
        ledgerEntry(2L, SignalAuditStatus.WIN, 1.6),
      ),
    ).single()
    assertEquals(2, twoMerged.totalTrades)
    assertEquals(StrategyEligibilityStatus.RISIKO_TINGGI, twoMerged.eligibilityStatus)
    val (twoBadge, twoRisk) = SignalLedgerEvaluator.buildPrimaryAccuracyBadge(listOf(twoMerged))
    assertTrue(twoRisk)
    assertTrue("Expected Sampel Kurang badge, got: $twoBadge", twoBadge.contains("Sampel Kurang"))
    assertFalse("Must not label small sample as Performa Buruk: $twoBadge", twoBadge.contains("Performa Buruk"))

    // 29 samples: 20W / 9L (68.9% win rate, positive avg net) -> STILL NOT eligible
    val history29 = (1L..20L).map { ledgerEntry(it, SignalAuditStatus.WIN, 1.5) } +
      (21L..29L).map { ledgerEntry(it, SignalAuditStatus.LOSS, -1.0) }
    val merged29 = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(
      backtestRows = listOf(baseRow(btWins = 0, btLosses = 0, avgNet = 0.0)),
      history = history29,
    ).single()
    assertEquals(29, merged29.totalTrades)
    assertEquals(StrategyEligibilityStatus.RISIKO_TINGGI, merged29.eligibilityStatus)
    assertTrue(merged29.eligibilityReasonId.contains("Sampel kurang", ignoreCase = true))
    val (badge29, highRisk29) = SignalLedgerEvaluator.buildPrimaryAccuracyBadge(listOf(merged29))
    assertTrue(highRisk29)
    assertTrue("Expected Sampel Kurang for 29 samples, got: $badge29", badge29.contains("Sampel Kurang"))
    assertTrue("Expected 29/30 progress hint, got: $badge29", badge29.contains("29/30"))
    assertFalse(badge29.contains("Performa Buruk"))
    assertFalse(badge29.contains("% Win-Rate"))
  }

  @Test
  fun `30 samples meeting K3 criteria pass as LAYAK`() {
    // Exactly 30 samples: 15W / 15L (50.0% win rate), avgNet > 0
    val history30 = (1L..15L).map { ledgerEntry(it, SignalAuditStatus.WIN, 2.0) } +
      (16L..30L).map { ledgerEntry(it, SignalAuditStatus.LOSS, -1.0) }
    val merged30 = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(
      backtestRows = listOf(baseRow(btWins = 0, btLosses = 0, avgNet = 0.0)),
      history = history30,
    ).single()
    assertEquals(30, merged30.totalTrades)
    assertEquals(50.0, merged30.winRatePct, 1e-6)
    assertTrue(merged30.avgNetProfitPct > 0.0)
    assertEquals(StrategyEligibilityStatus.LAYAK, merged30.eligibilityStatus)

    val (badge30, highRisk30) = SignalLedgerEvaluator.buildPrimaryAccuracyBadge(listOf(merged30))
    assertFalse(highRisk30)
    assertTrue("Expected LAYAK in badge, got: $badge30", badge30.contains("LAYAK"))
    assertFalse(badge30.contains("Sampel Kurang"))
    assertFalse(badge30.contains("Performa Buruk"))
  }

  @Test
  fun `30 samples with poor win rate or non-positive avg net show Performa Buruk badge`() {
    // Case A: 30 samples, win rate < 50% (14W / 16L)
    val lowWrHistory = (1L..14L).map { ledgerEntry(it, SignalAuditStatus.WIN, 2.0) } +
      (15L..30L).map { ledgerEntry(it, SignalAuditStatus.LOSS, -1.0) }
    val lowWrMerged = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(
      backtestRows = listOf(baseRow(btWins = 0, btLosses = 0, avgNet = 0.0)),
      history = lowWrHistory,
    ).single()
    assertEquals(30, lowWrMerged.totalTrades)
    assertEquals(StrategyEligibilityStatus.RISIKO_TINGGI, lowWrMerged.eligibilityStatus)
    val (lowWrBadge, lowWrRisk) = SignalLedgerEvaluator.buildPrimaryAccuracyBadge(listOf(lowWrMerged))
    assertTrue(lowWrRisk)
    assertTrue("Expected Performa Buruk badge, got: $lowWrBadge", lowWrBadge.contains("Performa Buruk"))
    assertFalse("Must not say Sampel Kurang for >= 30 samples: $lowWrBadge", lowWrBadge.contains("Sampel Kurang"))

    // Case B: 30 samples, win rate >= 50% (18W / 12L) but avgNet <= 0
    val negNetHistory = (1L..18L).map { ledgerEntry(it, SignalAuditStatus.WIN, 0.5) } +
      (19L..30L).map { ledgerEntry(it, SignalAuditStatus.LOSS, -1.0) }
    val negNetMerged = SignalLedgerEvaluator.mergeAccuracyWithLiveLedger(
      backtestRows = listOf(baseRow(btWins = 0, btLosses = 0, avgNet = 0.0)),
      history = negNetHistory,
    ).single()
    assertEquals(30, negNetMerged.totalTrades)
    assertEquals(StrategyEligibilityStatus.RISIKO_TINGGI, negNetMerged.eligibilityStatus)
    val (negNetBadge, negNetRisk) = SignalLedgerEvaluator.buildPrimaryAccuracyBadge(listOf(negNetMerged))
    assertTrue(negNetRisk)
    assertTrue("Expected Performa Buruk badge, got: $negNetBadge", negNetBadge.contains("Performa Buruk"))
    assertFalse(negNetBadge.contains("Sampel Kurang"))
  }
}
