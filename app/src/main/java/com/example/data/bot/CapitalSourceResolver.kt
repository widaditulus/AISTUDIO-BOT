package com.example.data.bot

import com.example.model.LiveApiConnectionStatus
import com.example.model.VirtualWallets

/**
 * Single source of truth for the quote cash used by sizing surfaces.
 *
 * Live reads the verified exchange status (spot holdings first, then the
 * quote balance reported by the API); simulation reads the virtual wallet.
 * The quote currency is matched explicitly so IDR and USDT can never be
 * swapped, and non-finite/negative values degrade to zero.
 */
data class QuoteCapitalBreakdown(
  val quoteCurrency: String,
  val free: Double,
  val locked: Double,
  val totalEquity: Double,
)

object CapitalSourceResolver {

  /** Empty entry slots left after open positions, never below zero (hard cap 7). */
  fun remainingEntrySlots(activeOpenPositions: Int, maxSlots: Int = 7): Int =
    (maxSlots.coerceIn(1, 7) - activeOpenPositions.coerceAtLeast(0)).coerceAtLeast(0)

  /**
   * Exchange-derived quote capital for the active mode. Live never relies on
   * local subtraction: free comes from spot holdings/quote balance, locked from
   * the exchange holding plus the market value of open positions, and total
   * equity is free + locked.
   */
  fun quoteCapitalBreakdown(
    isLive: Boolean,
    liveStatus: LiveApiConnectionStatus?,
    wallets: VirtualWallets,
    quoteCurrency: String,
    activeUsedCapital: Double = 0.0,
  ): QuoteCapitalBreakdown {
    val quote = quoteCurrency.trim().uppercase()
    val safePositionValue = activeUsedCapital.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
    if (!isLive) {
      val free = availableQuoteBalance(false, null, wallets, quote)
      return QuoteCapitalBreakdown(
        quoteCurrency = quote,
        free = free,
        locked = safePositionValue,
        totalEquity = free + safePositionValue,
      )
    }
    val status = liveStatus ?: return QuoteCapitalBreakdown(quote, 0.0, safePositionValue, safePositionValue)
    val free = availableQuoteBalance(true, status, wallets, quote)
    val quoteHoldingLocked = status.spotHoldings
      .firstOrNull { it.asset.equals(quote, ignoreCase = true) }
      ?.lockedQty
      ?.takeIf { it.isFinite() && it > 0.0 }
      ?: 0.0
    val locked = quoteHoldingLocked + safePositionValue
    return QuoteCapitalBreakdown(
      quoteCurrency = quote,
      free = free,
      locked = locked,
      totalEquity = free + locked,
    )
  }

  fun availableQuoteBalance(
    isLive: Boolean,
    liveStatus: LiveApiConnectionStatus?,
    wallets: VirtualWallets,
    quoteCurrency: String,
  ): Double {
    val quote = quoteCurrency.trim().uppercase()
    val raw = if (isLive) {
      val status = liveStatus ?: return 0.0
      val holding = status.spotHoldings.firstOrNull { it.asset.equals(quote, ignoreCase = true) }
      holding?.freeQty
        ?: if (status.quoteCurrency.equals(quote, ignoreCase = true)) status.quoteBalanceAvailable else 0.0
    } else {
      when (quote) {
        "IDR" -> wallets.idrAvailable
        "USDT" -> wallets.usdtAvailable
        else -> 0.0
      }
    }
    return raw.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
  }
}
