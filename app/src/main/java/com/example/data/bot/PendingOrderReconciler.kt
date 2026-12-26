package com.example.data.bot

import com.example.data.network.LiveOrderExecutionResult
import com.example.data.network.OrderReconcileOutcome
import com.example.data.network.OrderReconcileResult
import com.example.data.network.SpotOrderCancelResult
import com.example.model.AppSettings
import com.example.model.BotState
import com.example.model.ExecutionLog
import com.example.model.ExternalTradeRecord
import com.example.model.LogStatus
import com.example.model.PendingOrder
import com.example.model.PendingOrderStatus
import com.example.util.CurrencyFormatter
import kotlin.math.abs

/**
 * Pure state application for PendingOrder reconciliation.
 * Idempotent: once a pending id is removed, a second call is a no-op.
 */
object PendingOrderReconciler {

  /** [T2] Minimum elapsed time since order creation before NOT_FOUND may unlock entry. */
  const val NOT_FOUND_GRACE_PERIOD_MS = 60_000L

  /** [T2] Consecutive NOT_FOUND reconciliations required before unlocking entry. */
  const val REQUIRED_CONSECUTIVE_NOT_FOUND = 3

  /** Exchange executed qty is cumulative per clientOrderId; same values must be a no-op. */
  fun recordPartialFill(
    state: BotState,
    clientOrderId: String,
    filledCoinQty: Double,
    filledQuoteAmount: Double,
    isMaker: Boolean,
  ): BotState {
    val index = state.pendingOrders.indexOfFirst { it.clientOrderId == clientOrderId }
    if (index < 0) return state
    val current = state.pendingOrders[index]
    // Stale or malformed reports must never regress the recorded cumulative fill.
    val coin = filledCoinQty.takeIf { it.isFinite() && it >= 0.0 }
      ?.coerceAtLeast(current.filledCoinQty) ?: current.filledCoinQty
    val quote = filledQuoteAmount.takeIf { it.isFinite() && it >= 0.0 }
      ?.coerceAtLeast(current.filledQuoteAmount) ?: current.filledQuoteAmount
    if (coin == current.filledCoinQty && quote == current.filledQuoteAmount) return state
    val updated = current.copy(
      filledCoinQty = coin,
      filledQuoteAmount = quote,
      isMaker = isMaker,
    )
    return state.copy(
      pendingOrders = state.pendingOrders.toMutableList().also { it[index] = updated },
    )
  }

  fun pendingSafetyOrder(
    clientOrderId: String,
    exchange: com.example.model.Exchange,
    pair: String,
    positionId: String,
    sentQuoteAmount: Double,
    createdAtMillis: Long = System.currentTimeMillis(),
  ): PendingOrder = PendingOrder(
    clientOrderId = clientOrderId,
    exchange = exchange,
    pair = pair,
    side = "BUY",
    createdAtMillis = createdAtMillis,
    sentQuoteAmount = sentQuoteAmount.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
    positionId = positionId,
    status = PendingOrderStatus.PENDING_RECONCILE,
  )

  fun markPending(state: BotState, pending: PendingOrder): BotState {
    val others = state.pendingOrders.filterNot { it.clientOrderId == pending.clientOrderId }
    val sameSlot = others.filter { it.isActive && sameSlot(it, pending) }
    val isBuy = pending.side.equals("BUY", ignoreCase = true)
    val conflict = if (isBuy && pending.isMaker) {
      // Up to 3 manual Antri Beli levels, but never beyond the reserved quote balance.
      val quote = pending.exchange.quoteCurrencyForPair(pending.pair)
      val available = state.freeQuoteFor(pending.exchange, quote)
      sameSlot.any { !it.isMaker } ||
        sameSlot.count { it.isMaker } >= MAX_ACTIVE_MANUAL_BUY_LEVELS ||
        (pending.sentQuoteAmount > 0.0 && available + 1e-6 < pending.sentQuoteAmount)
    } else {
      // SELL and in-flight market orders stay strictly single.
      sameSlot.isNotEmpty()
    }
    if (conflict) {
      val log = ExecutionLog(
        id = "log-${System.nanoTime()}",
        timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
        exchange = pending.exchange,
        pair = pending.pair,
        action = "PENDING_ORDER_LOCK",
        detailId = "Order ${pending.clientOrderId} ditolak: batas order aktif untuk ${pending.pair} ${pending.side} tercapai (maks $MAX_ACTIVE_MANUAL_BUY_LEVELS level BUY manual atau saldo terreservasi). Cancel/rekonsiliasi dulu.",
        feeAmount = 0.0,
        taxAmount = 0.0,
        price = 0.0,
        status = LogStatus.WARNING,
        isLiveOrder = true,
      )
      return state.copy(executionLogs = (listOf(log) + state.executionLogs).take(40))
    }
    // Terminal history for the same slot is replaced, never accumulated.
    val kept = others.filterNot { !it.isActive && sameSlot(it, pending) }
    return state.copy(pendingOrders = kept + pending)
  }

  /** Cancel is only trusted after the exchange confirmed it; the fill is recorded first. */
  fun applyCancelConfirmed(
    state: BotState,
    clientOrderId: String,
    executedCoinQty: Double,
    executedQuoteAmount: Double,
    isMaker: Boolean,
    message: String = "Cancel bursa terkonfirmasi.",
  ): BotState {
    val recorded = recordPartialFill(state, clientOrderId, executedCoinQty, executedQuoteAmount, isMaker)
    return recorded.copy(
      pendingOrders = recorded.pendingOrders.map {
        if (it.clientOrderId == clientOrderId) {
          it.copy(status = PendingOrderStatus.RECONCILED_NOT_FOUND, lastMessage = message)
        } else {
          it
        }
      },
    )
  }

  /** Atomic cancel→re-peg: the old id must be terminal before the new id is tracked. */
  fun applyRePeg(
    state: BotState,
    oldClientOrderId: String,
    executedCoinQty: Double,
    executedQuoteAmount: Double,
    isMaker: Boolean,
    newPending: PendingOrder,
  ): BotState = markPending(
    applyCancelConfirmed(
      state = state,
      clientOrderId = oldClientOrderId,
      executedCoinQty = executedCoinQty,
      executedQuoteAmount = executedQuoteAmount,
      isMaker = isMaker,
      message = "Cancel terkonfirmasi untuk re-peg ke ${newPending.clientOrderId}.",
    ),
    newPending,
  )

  private fun sameSlot(a: PendingOrder, b: PendingOrder): Boolean =
    a.exchange == b.exchange &&
      a.pair.equals(b.pair, ignoreCase = true) &&
      a.side.equals(b.side, ignoreCase = true)

  const val MAX_ACTIVE_MANUAL_BUY_LEVELS = 3

  /**
   * Live maker leftovers while [MakerFirstLiveGate] is off never reached the exchange.
   * Cancel them locally so they cannot lock the pair as UNCERTAIN or block Auto-SELL.
   */
  fun releaseLocalMakerPendingsWhenGateOff(
    state: BotState,
    executionMode: com.example.model.BotExecutionMode,
    makerGateEnabled: Boolean,
  ): BotState {
    if (makerGateEnabled) return state
    if (executionMode != com.example.model.BotExecutionMode.LIVE_SPOT_TRADE_ONLY) return state
    var working = state
    val leftovers = working.pendingOrders.filter { it.isActive && it.isMaker }
    for (pending in leftovers) {
      working = if (pending.filledCoinQty > 0.0 || pending.adoptedQty > 0.0) {
        working.copy(
          pendingOrders = working.pendingOrders.map {
            if (it.clientOrderId == pending.clientOrderId) {
              it.copy(
                status = PendingOrderStatus.RECONCILE_FAILED,
                lastMessage = "ORPHAN_HOLDING: Antri Beli maker Live punya fill lokal; rekonsiliasi manual.",
              )
            } else {
              it
            }
          },
        )
      } else {
        applyCancelConfirmed(
          state = working,
          clientOrderId = pending.clientOrderId,
          executedCoinQty = 0.0,
          executedQuoteAmount = 0.0,
          isMaker = true,
          message = "Antri Beli maker dibatalkan lokal: gate Live masih nonaktif.",
        )
      }
    }
    return working
  }

  fun remainderPendingAfterPartialBuy(
    clientOrderId: String,
    exchange: com.example.model.Exchange,
    pair: String,
    remainingQuote: Double,
    positionId: String,
    adoptedQty: Double,
    filledQuoteAmount: Double,
    isMaker: Boolean,
    createdAtMillis: Long = System.currentTimeMillis(),
  ): PendingOrder = PendingOrder(
    clientOrderId = clientOrderId,
    exchange = exchange,
    pair = pair,
    side = "BUY",
    createdAtMillis = createdAtMillis,
    sentQuoteAmount = remainingQuote.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
    positionId = positionId,
    isMaker = isMaker,
    filledCoinQty = adoptedQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
    filledQuoteAmount = filledQuoteAmount.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
    adoptedQty = adoptedQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
  )

  /** Every active BUY/SELL level on this pair must be cancelled before the position is sold. */
  fun pendingOrdersToCancelForClose(
    pendings: List<PendingOrder>,
    exchange: com.example.model.Exchange,
    pair: String,
  ): List<PendingOrder> = pendings.filter {
    it.isActive && it.exchange == exchange && it.pair.equals(pair, ignoreCase = true)
  }

  data class PendingCancelApplyResult(
    val state: BotState,
    val canceledCount: Int,
    val retainedCount: Int,
  )

  /** Applies exchange cancel results: only a proven cancel releases the PendingOrder. */
  fun applyCancelResults(
    state: BotState,
    results: List<Pair<String, SpotOrderCancelResult?>>,
  ): PendingCancelApplyResult {
    var working = state
    var canceledCount = 0
    var retainedCount = 0
    for ((clientOrderId, result) in results) {
      if (result != null && result.isCanceled) {
        canceledCount += 1
        working = applyCancelConfirmed(
          state = working,
          clientOrderId = clientOrderId,
          executedCoinQty = result.executedCoinQty,
          executedQuoteAmount = result.executedQuoteAmount,
          isMaker = result.isMaker,
          message = result.message.ifBlank { "Cancel bursa terkonfirmasi." },
        )
      } else {
        retainedCount += 1
      }
    }
    return PendingCancelApplyResult(working, canceledCount, retainedCount)
  }

  /** Merge a manual Antri Beli fill into the pair position without touching other levels. */
  fun applyAntriBuyFill(
    state: BotState,
    clientOrderId: String,
    result: LiveOrderExecutionResult,
    allocationPct: Int,
    settings: AppSettings,
    engine: PaperTradingBotEngine,
  ): BotState {
    val recorded = recordPartialFill(
      state = state,
      clientOrderId = clientOrderId,
      filledCoinQty = result.executedCoinQty,
      filledQuoteAmount = result.quoteTotal,
      isMaker = result.isMaker,
    )
    val target = recorded.openPositions.firstOrNull {
      it.isLiveOrder &&
        it.exchange == result.exchange &&
        it.pair.equals(result.pair, ignoreCase = true)
    }
    val merged = if (target != null) {
      engine.recordLiveSafetyOrderFill(
        currentState = recorded,
        positionId = target.id,
        result = result,
        allocationPct = allocationPct,
        settings = settings,
      )
    } else {
      engine.recordLiveBuyExecution(
        currentState = recorded,
        result = result,
        strategy = recorded.config.strategy,
        reasonText = "Antri Beli manual",
        settings = settings,
      )
    }
    val mergedIntoExisting = target != null &&
      merged.openPositions.firstOrNull { it.id == target.id }?.lastSafetyOrderClientOrderId == result.clientOrderId
    val standaloneBooked = merged.openPositions.any {
      OrderIdentity.matches(it.sourceOrderId, it.clientOrderId, result.orderId, result.clientOrderId)
    }
    // Convention: a refused merge (e.g. max tranches) falls back to a standalone live
    // position via recordLiveBuyExecution; if even that fails the pending stays
    // RECONCILE_FAILED with an ORPHAN_HOLDING marker. Coins/fees are never dropped.
    val booked = if (mergedIntoExisting || standaloneBooked) {
      merged
    } else {
      try {
        engine.recordLiveBuyExecution(
          currentState = recorded,
          result = result,
          strategy = recorded.config.strategy,
          reasonText = "Antri Beli fallback (merge ditolak)",
          settings = settings,
        )
      } catch (_: Exception) {
        merged
      }
    }
    val fallbackBooked = booked.openPositions.any {
      OrderIdentity.matches(it.sourceOrderId, it.clientOrderId, result.orderId, result.clientOrderId)
    }
    val resolved = mergedIntoExisting || standaloneBooked || fallbackBooked
    return booked.copy(
      pendingOrders = booked.pendingOrders.map {
        if (it.clientOrderId == clientOrderId) {
          if (resolved) {
            it.copy(status = PendingOrderStatus.RECONCILED_FILLED, lastMessage = "Antri Beli fill.")
          } else {
            it.copy(
              status = PendingOrderStatus.RECONCILE_FAILED,
              lastMessage = "ORPHAN_HOLDING: fill Antri Beli tidak bisa dibukukan otomatis; rekonsiliasi manual.",
            )
          }
        } else {
          it
        }
      },
    )
  }

  fun applyResult(
    state: BotState,
    clientOrderId: String,
    result: OrderReconcileResult,
    engine: PaperTradingBotEngine,
    settings: com.example.model.AppSettings,
    nowMillis: Long = System.currentTimeMillis(),
    historyConfirmedAbsent: Boolean = false,
  ): BotState {
    val pending = state.pendingOrders.firstOrNull { it.clientOrderId == clientOrderId } ?: return state
    return when (result.outcome) {
      OrderReconcileOutcome.FILLED -> {
        val execution = result.execution ?: return state
        val cleared = state.copy(
          pendingOrders = state.pendingOrders.filterNot { it.clientOrderId == clientOrderId },
        )
        if (pending.side.equals("BUY", ignoreCase = true)) {
          if (pending.alreadyBooked) {
            return cleared.withLog(
              pending,
              "Fill sudah dibukukan sebelum kegagalan simpan; pending dibersihkan tanpa adopsi ulang.",
              LogStatus.CLOSED,
            )
          }
          val adoptedQty = pending.adoptedQty.takeIf { it.isFinite() && it > 0.0 }
            ?: pending.filledCoinQty.takeIf {
              !pending.positionId.isNullOrBlank() && it.isFinite() && it > 0.0
            } ?: 0.0
          if (!pending.positionId.isNullOrBlank() && adoptedQty > 0.0) {
            applyPartialFillDelta(
              state = cleared,
              pending = pending,
              execution = execution,
              adoptedQty = adoptedQty,
              engine = engine,
              settings = settings,
            )
          } else {
          // Identity, never exchange+pair: a second order on the same pair is real.
          val alreadyAdopted = cleared.openPositions.any { pos ->
            pos.isLiveOrder && (
              OrderIdentity.matches(
                pos.sourceOrderId,
                pos.clientOrderId,
                execution.orderId,
                execution.clientOrderId,
              ) ||
                (execution.clientOrderId.isNotBlank() &&
                  pos.lastSafetyOrderClientOrderId == execution.clientOrderId)
              )
          }
          if (alreadyAdopted) {
            cleared
          } else if (!pending.positionId.isNullOrBlank()) {
            val targetId = pending.positionId
            val target = cleared.openPositions.firstOrNull { it.id == targetId && it.isLiveOrder }
            if (target == null) {
              cleared.copy(
                pendingOrders = cleared.pendingOrders + pending.copy(
                  status = PendingOrderStatus.RECONCILE_FAILED,
                  lastMessage = "ORPHAN_HOLDING: SO ${pending.clientOrderId} tidak menemukan posisi $targetId; rekonsiliasi manual.",
                ),
              ).withLog(
                pending,
                "ORPHAN_HOLDING SO ${pending.clientOrderId}; posisi $targetId tidak ditemukan.",
                LogStatus.WARNING,
              )
            } else {
              val allocationPct = CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT[
                target.activeTranches.coerceIn(0, CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT.lastIndex),
              ]
              val merged = try {
                engine.recordLiveSafetyOrderFill(
                  currentState = cleared,
                  positionId = target.id,
                  result = execution,
                  allocationPct = allocationPct,
                  settings = settings,
                )
              } catch (_: Exception) {
                cleared
              }
              val updated = merged.openPositions.firstOrNull { it.id == target.id }
              val booked = updated != null && (
                updated.lastSafetyOrderClientOrderId == execution.clientOrderId ||
                  updated.activeTranches > target.activeTranches
                )
              if (booked && merged.openPositions.size == cleared.openPositions.size) {
                merged
              } else {
                merged.copy(
                  pendingOrders = merged.pendingOrders + pending.copy(
                    status = PendingOrderStatus.RECONCILE_FAILED,
                    lastMessage = "ORPHAN_HOLDING: SO ${pending.clientOrderId}/${execution.orderId} tidak dapat digabung ke posisi $targetId.",
                  ),
                ).withLog(
                  pending,
                  "ORPHAN_HOLDING SO ${pending.clientOrderId}; merge tranche gagal, posisi baru tidak dibuat.",
                  LogStatus.WARNING,
                )
              }
            }
          } else {
            val beforeIds = cleared.openPositions.map { it.id }.toSet()
            val adopted = engine.recordLiveBuyExecution(
              currentState = cleared,
              result = execution,
              strategy = state.config.strategy,
              reasonText = "Rekonsiliasi order ${pending.clientOrderId}",
              settings = settings,
            )
            val newIds = adopted.openPositions.map { it.id }.toSet() - beforeIds
            if (newIds.isEmpty()) {
              // Never discard: keep a durable ORPHAN_HOLDING marker with order identity.
              adopted.copy(
                pendingOrders = adopted.pendingOrders + pending.copy(
                  status = PendingOrderStatus.RECONCILE_FAILED,
                  lastMessage = "ORPHAN_HOLDING: order ${pending.clientOrderId}/${execution.orderId} tidak dapat diadopsi; rekonsiliasi manual.",
                ),
              ).withLog(
                pending,
                "ORPHAN_HOLDING order ${pending.clientOrderId}/${execution.orderId}; tidak dibuang.",
                LogStatus.WARNING,
              )
            } else {
              adopted.copy(
                openPositions = adopted.openPositions.map { pos ->
                  if (pos.id in newIds) pos.copy(lastSellGateStatus = "RECONCILED_EXTRA_BUY") else pos
                },
              )
            }
          }
          }
        } else if (pending.alreadyBooked) {
          // The fill was applied before saveBotState failed: only clear the marker.
          cleared.withLog(
            pending,
            "Fill sudah dibukukan sebelum kegagalan simpan; pending dibersihkan tanpa booking ulang.",
            LogStatus.CLOSED,
          )
        } else {
          val positionId = pending.positionId ?: return cleared.withLog(
            pending,
            "Order SELL terisi tetapi positionId tidak tercatat; adopi manual diperlukan.",
            LogStatus.WARNING,
          )
          val alreadyInHistory = cleared.closedTrades.any { rec ->
            OrderIdentity.matches(rec.orderId, rec.clientOrderId, execution.orderId, execution.clientOrderId)
          }
          if (alreadyInHistory) {
            cleared.withLog(
              pending,
              "Fill sudah ada di riwayat; tidak dibukukan ulang.",
              LogStatus.CLOSED,
            )
          } else {
            engine.recordLiveSellExecution(
              currentState = cleared,
              positionId = positionId,
              result = execution,
              actionLabel = "REKONSILIASI SELL",
              status = LogStatus.WARNING,
            )
          }
        }
      }

      OrderReconcileOutcome.NOT_FOUND -> {
        val nextCount = pending.notFoundConfirmations + 1
        val effectiveNow = if (nowMillis > 0L) nowMillis else System.currentTimeMillis()
        val elapsedMs = (effectiveNow - pending.createdAtMillis).coerceAtLeast(0L)
        val graceMet = elapsedMs >= NOT_FOUND_GRACE_PERIOD_MS
        val countMet = nextCount >= REQUIRED_CONSECUTIVE_NOT_FOUND
        if (graceMet && countMet && historyConfirmedAbsent) {
          state.copy(
            pendingOrders = state.pendingOrders.filterNot { it.clientOrderId == clientOrderId },
          ).withLog(
            pending,
            result.message.ifBlank { "Order terkonfirmasi NOT_FOUND ($nextCount/$REQUIRED_CONSECUTIVE_NOT_FOUND) setelah masa tenggang & cek riwayat; blokir dibuka." },
            LogStatus.CLOSED,
          )
        } else {
          val reason = buildString {
            append("NOT_FOUND $nextCount/$REQUIRED_CONSECUTIVE_NOT_FOUND")
            if (!graceMet) {
              val remainSec = ((NOT_FOUND_GRACE_PERIOD_MS - elapsedMs) / 1000L).coerceAtLeast(1L)
              append(" · masa tenggang sisa ${remainSec}s")
            }
            if (!historyConfirmedAbsent) {
              append(" · menunggu kecocokan riwayat trade/saldo bursa")
            }
            if (result.message.isNotBlank()) {
              append(" (${result.message})")
            }
          }
          state.copy(
            pendingOrders = state.pendingOrders.map {
              if (it.clientOrderId == clientOrderId) {
                it.copy(
                  status = PendingOrderStatus.UNCERTAIN,
                  notFoundConfirmations = nextCount,
                  lastNotFoundAtMillis = effectiveNow,
                  lastMessage = reason,
                )
              } else {
                it
              }
            },
          ).withLog(pending, "$reason; blokir tetap aktif.", LogStatus.WARNING)
        }
      }

      OrderReconcileOutcome.UNCERTAIN -> state.copy(
        pendingOrders = state.pendingOrders.map {
          if (it.clientOrderId == clientOrderId) {
            // UNCERTAIN is retryable and must not be collapsed into permanent RECONCILE_FAILED.
            // Reset consecutive NOT_FOUND streak because the latest check was not NOT_FOUND.
            it.copy(
              status = PendingOrderStatus.UNCERTAIN,
              notFoundConfirmations = 0,
              lastMessage = result.message.ifBlank { "Status order belum pasti; rekonsiliasi ulang aman." },
            )
          } else {
            it
          }
        },
      ).withLog(pending, result.message.ifBlank { "Status order belum pasti; tetap diblokir." }, LogStatus.WARNING)
    }
  }

  private fun applyPartialFillDelta(
    state: BotState,
    pending: PendingOrder,
    execution: LiveOrderExecutionResult,
    adoptedQty: Double,
    engine: PaperTradingBotEngine,
    settings: com.example.model.AppSettings,
  ): BotState {
    val targetId = pending.positionId
    val target = state.openPositions.firstOrNull { it.id == targetId && it.isLiveOrder }
    if (target == null) {
      return state.copy(
        pendingOrders = state.pendingOrders + pending.copy(
          status = PendingOrderStatus.RECONCILE_FAILED,
          lastMessage = "ORPHAN_HOLDING: sisa fill ${pending.clientOrderId} tidak menemukan posisi $targetId; rekonsiliasi manual.",
        ),
      ).withLog(
        pending,
        "ORPHAN_HOLDING sisa fill ${pending.clientOrderId}; posisi $targetId tidak ditemukan.",
        LogStatus.WARNING,
      )
    }
    val cumulativeQty = execution.executedCoinQty.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val deltaQty = (cumulativeQty - adoptedQty).takeIf { it.isFinite() } ?: 0.0
    if (deltaQty <= 1e-12) {
      return state.withLog(
        pending,
        "Sisa fill ${pending.clientOrderId} sudah teradopsi ($adoptedQty); tidak digandakan.",
        LogStatus.CLOSED,
      )
    }
    val priorQuote = pending.filledQuoteAmount.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val cumulativeQuote = execution.quoteTotal.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val deltaQuote = (cumulativeQuote - priorQuote).takeIf { it.isFinite() && it > 0.0 }
      ?: (deltaQty * (execution.executedPrice.takeIf { it.isFinite() && it > 0.0 } ?: target.entryPrice))
    val cumulativeFee = (execution.estimatedFee + execution.estimatedTax).takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    val deltaFee = when {
      cumulativeQuote > 0.0 && priorQuote > 0.0 && cumulativeQuote > priorQuote ->
        cumulativeFee * ((cumulativeQuote - priorQuote) / cumulativeQuote)
      cumulativeQty > 0.0 -> cumulativeFee * (deltaQty / cumulativeQty)
      else -> 0.0
    }.coerceAtLeast(0.0)
    val merged = try {
      engine.recordLiveBuyFillDelta(
        currentState = state,
        positionId = target.id,
        deltaCoinQty = deltaQty,
        deltaQuoteAmount = deltaQuote,
        deltaFeeTax = deltaFee,
        fillPrice = execution.executedPrice,
        settings = settings,
        clientOrderId = pending.clientOrderId,
      )
    } catch (_: Exception) {
      state
    }
    val updated = merged.openPositions.firstOrNull { it.id == target.id }
    val booked = updated != null && updated.acquiredCoinQty + 1e-12 >= target.acquiredCoinQty + deltaQty
    return if (booked) {
      merged.withLog(
        pending,
        "Sisa fill ${pending.clientOrderId} +$deltaQty ditambahkan ke posisi $targetId.",
        LogStatus.CLOSED,
      )
    } else {
      merged.copy(
        pendingOrders = merged.pendingOrders + pending.copy(
          status = PendingOrderStatus.RECONCILE_FAILED,
          lastMessage = "ORPHAN_HOLDING: sisa fill ${pending.clientOrderId} tidak dapat ditambahkan ke $targetId.",
        ),
      ).withLog(
        pending,
        "ORPHAN_HOLDING sisa fill ${pending.clientOrderId}; posisi tidak diubah.",
        LogStatus.WARNING,
      )
    }
  }

  private fun BotState.withLog(
    pending: PendingOrder,
    message: String,
    status: LogStatus,
  ): BotState {
    val log = ExecutionLog(
      id = "log-${System.nanoTime()}",
      timestamp = CurrencyFormatter.formatWibTimestamp(System.currentTimeMillis()),
      exchange = pending.exchange,
      pair = pending.pair,
      action = "PENDING_RECONCILE ${pending.side}",
      detailId = "${pending.clientOrderId}: $message",
      feeAmount = 0.0,
      taxAmount = 0.0,
      price = 0.0,
      status = status,
      isLiveOrder = true,
    )
    return copy(executionLogs = (listOf(log) + executionLogs).take(40))
  }

  /**
   * Specific trade history matcher for NOT_FOUND confirmation:
   * - Never blocks merely because another manual same-direction trade occurred in the time window.
   * - Matches by explicit exchange orderId/clientOrderId identity first.
   * - Only when exchange trade history omits orderId ([ExternalTradeRecord.orderId] is blank),
   *   requires strict side + bounded time window + tight quote/qty precision tolerance (<= 2%).
   */
  fun matchesTradeHistoryForNotFoundCheck(
    pending: PendingOrder,
    trade: ExternalTradeRecord,
    exchangeOrderId: String = "",
    toleranceRatio: Double = 0.02,
  ): Boolean {
    if (trade.exchange != pending.exchange) return false
    if (!trade.pair.equals(pending.pair, ignoreCase = true)) return false
    if (!trade.side.equals(pending.side, ignoreCase = true)) return false

    val idMatch = OrderIdentity.matches(trade.orderId, "", exchangeOrderId, pending.clientOrderId) ||
      (trade.orderId.isNotBlank() && trade.orderId == pending.clientOrderId)
    if (idMatch) {
      return true
    }

    // Only fall back to strict amount+window matching when exchange did not supply an orderId.
    if (trade.orderId.isNotBlank()) return false

    val minTs = (pending.createdAtMillis - NOT_FOUND_GRACE_PERIOD_MS).coerceAtLeast(0L)
    val maxTs = pending.createdAtMillis + 300_000L
    if (trade.timestampMs !in minTs..maxTs) return false

    val tradeQty = trade.grossBaseQty.toDouble()
    val tradePrice = trade.price.toDouble()
    val tradeQuote = if (tradeQty.isFinite() && tradePrice.isFinite() && tradeQty > 0.0 && tradePrice > 0.0) {
      tradeQty * tradePrice
    } else {
      0.0
    }
    val safeTol = toleranceRatio.coerceIn(0.001, 0.1)

    return if (pending.side.equals("BUY", ignoreCase = true)) {
      when {
        pending.sentQuoteAmount > 0.0 && tradeQuote > 0.0 -> {
          val allowedDelta = maxOf(pending.sentQuoteAmount * safeTol, 1e-8)
          abs(tradeQuote - pending.sentQuoteAmount) <= allowedDelta
        }
        pending.sentCoinQty > 0.0 && tradeQty > 0.0 -> {
          val allowedDelta = maxOf(pending.sentCoinQty * safeTol, 1e-10)
          abs(tradeQty - pending.sentCoinQty) <= allowedDelta
        }
        else -> false
      }
    } else {
      when {
        pending.sentCoinQty > 0.0 && tradeQty > 0.0 -> {
          val allowedDelta = maxOf(pending.sentCoinQty * safeTol, 1e-10)
          abs(tradeQty - pending.sentCoinQty) <= allowedDelta
        }
        pending.sentQuoteAmount > 0.0 && tradeQuote > 0.0 -> {
          val allowedDelta = maxOf(pending.sentQuoteAmount * safeTol, 1e-8)
          abs(tradeQuote - pending.sentQuoteAmount) <= allowedDelta
        }
        else -> false
      }
    }
  }

  /**
   * Manually resolves a stuck/UNCERTAIN/RECONCILE_FAILED pending order after operator confirmation,
   * recording an explicit audit log entry before removing the local pending block.
   */
  fun resolvePendingManually(
    state: BotState,
    clientOrderId: String,
    reason: String,
    nowMillis: Long = System.currentTimeMillis(),
  ): BotState {
    val pending = state.pendingOrders.firstOrNull { it.clientOrderId == clientOrderId } ?: return state
    val cleanReason = reason.trim().ifBlank {
      "Diselesaikan manual oleh pengguna setelah verifikasi di bursa."
    }
    val auditLog = ExecutionLog(
      id = "log-${System.nanoTime()}",
      timestamp = CurrencyFormatter.formatWibTimestamp(nowMillis),
      exchange = pending.exchange,
      pair = pending.pair,
      action = "PENYELESAIAN_PENDING_MANUAL",
      detailId = "${pending.clientOrderId} (${pending.side} ${pending.pair}, status=${pending.status.name}): $cleanReason",
      feeAmount = 0.0,
      taxAmount = 0.0,
      price = pending.limitPrice.takeIf { it.isFinite() && it > 0.0 } ?: 0.0,
      status = LogStatus.WARNING,
      isLiveOrder = true,
    )
    return state.copy(
      pendingOrders = state.pendingOrders.filterNot { it.clientOrderId == clientOrderId },
      executionLogs = (listOf(auditLog) + state.executionLogs).take(40),
    )
  }
}
