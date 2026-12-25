package com.example.data.bot

import com.example.model.Exchange
import com.example.model.OpenPosition
import com.example.model.SpotAssetHolding
import kotlin.math.abs

data class PositionMismatch(
  val positionId: String,
  val exchange: Exchange,
  val pair: String,
  val localQty: Double,
  val exchangeQty: Double,
)

/** Local live position vs exchange spot balance. Dust below 1e-8 is ignored. */
object PositionMismatchDetector {
  private const val QTY_EPS = 1e-8

  fun detect(
    positions: List<OpenPosition>,
    holdings: List<SpotAssetHolding>,
  ): List<PositionMismatch> {
    return positions.filter { it.isLiveOrder }.mapNotNull { pos ->
      val base = pos.pair.substringBefore('/').trim()
      val holding = holdings.firstOrNull {
        it.exchange == pos.exchange && it.asset.equals(base, ignoreCase = true)
      }
      val exchangeQty = holding?.totalQty?.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      val localQty = pos.acquiredCoinQty.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      if (abs(localQty - exchangeQty) <= QTY_EPS) {
        null
      } else {
        PositionMismatch(
          positionId = pos.id,
          exchange = pos.exchange,
          pair = pos.pair,
          localQty = localQty,
          exchangeQty = exchangeQty,
        )
      }
    }
  }
}
