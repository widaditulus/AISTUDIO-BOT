package com.example.ui.components

import com.example.model.PendingOrder

data class AntriBuyLevelUi(
  val zoneIndex: Int,
  val allocationPct: Int,
  val primaryLabel: String,
  val isPending: Boolean,
  val pendingClientOrderId: String? = null,
  val cancelLabel: String? = null,
  val placementEnabled: Boolean = true,
)

object AntriBuyUiMapper {
  private val ALLOCATION_PCT = listOf(40, 40, 20)

  /** Concise, non-wrapping warning when two orders collide on one level. */
  fun duplicateWarning(duplicateLevels: Set<Int>): String? =
    if (duplicateLevels.isEmpty()) {
      null
    } else {
      "⚠ ${duplicateLevels.sorted().joinToString(", ") { "Level ${it + 1}" }} punya >1 order aktif"
    }

  data class PendingView(
    val byLevel: Map<Int, PendingOrder>,
    val duplicateLevels: Set<Int> = emptySet(),
  )

  /** Deterministic per level (newest wins); a duplicate level is surfaced, never order-dependent. */
  fun pendingByLevel(
    pendings: List<PendingOrder>,
    exchange: com.example.model.Exchange,
    pair: String,
  ): PendingView {
    val grouped = pendings.filter {
      it.isActive && it.isMaker && it.side.equals("BUY", ignoreCase = true) &&
        it.exchange == exchange && it.pair.equals(pair, ignoreCase = true) &&
        it.makerLevel in 0..2
    }.groupBy { it.makerLevel }
    return PendingView(
      // Deterministic: newest order wins when two orders collide on one level.
      byLevel = grouped.mapValues { (_, list) -> list.sortedBy { it.createdAtMillis }.last() },
      duplicateLevels = grouped.filterValues { it.size > 1 }.keys,
    )
  }

  fun allocationPctForLevel(zoneIndex: Int): Int = ALLOCATION_PCT.getOrElse(zoneIndex) { 0 }

  fun forLevel(
    zoneIndex: Int,
    pending: PendingOrder?,
    isLiveMode: Boolean,
    quoteCurrency: String,
    makerGateEnabled: Boolean = true,
  ): AntriBuyLevelUi {
    val pct = allocationPctForLevel(zoneIndex)
    if (pending != null) {
      val implied = if (pending.sentCoinQty > 0.0) pending.sentQuoteAmount / pending.sentCoinQty else 0.0
      val limit = pending.limitPrice.takeIf { it.isFinite() && it > 0.0 }
        ?: implied.takeIf { it.isFinite() && it > 0.0 }
        ?: 0.0
      return AntriBuyLevelUi(
        zoneIndex = zoneIndex,
        allocationPct = pct,
        primaryLabel = "Antre di ${com.example.util.CurrencyFormatter.formatPrice(limit, quoteCurrency)}",
        isPending = true,
        pendingClientOrderId = pending.clientOrderId,
        cancelLabel = "Batalkan",
        placementEnabled = false,
      )
    }
    if (isLiveMode && !makerGateEnabled) {
      return AntriBuyLevelUi(
        zoneIndex = zoneIndex,
        allocationPct = pct,
        primaryLabel = "Antri Beli maker belum aktif di mode Live",
        isPending = false,
        placementEnabled = false,
      )
    }
    val label = if (isLiveMode) {
      "Pasang Limit Buy (Maker) • Modal $pct%"
    } else {
      "Simulasi Antri Beli (Maker) • Modal $pct%"
    }
    return AntriBuyLevelUi(zoneIndex, pct, label, isPending = false, placementEnabled = true)
  }
}
