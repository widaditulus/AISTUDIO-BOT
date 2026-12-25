package com.example.model

/**
 * Immutable Single Source of Truth for official exchange fee & tax constants.
 * NEVER mixes live orderbook spread, slippage, or ticker movement into official Maker/Taker tariffs.
 */
data class ImmutableFeeSpec(
  val exchange: Exchange,
  val marketQuote: String,
  val makerFeePct: Double,
  val takerFeePct: Double,
  val ppnBuyPct: Double,
  val pphSellPct: Double,
  val bourseFeePct: Double,
  val sourceLabel: String,
) {
  val totalTakerBuyPct: Double get() = takerFeePct + bourseFeePct + ppnBuyPct
  val totalTakerSellPct: Double get() = takerFeePct + bourseFeePct + pphSellPct
  val totalMakerBuyPct: Double get() = makerFeePct + bourseFeePct + ppnBuyPct
  val totalMakerSellPct: Double get() = makerFeePct + bourseFeePct + pphSellPct

  val takerRoundTripPct: Double get() = totalTakerBuyPct + totalTakerSellPct
  val makerRoundTripPct: Double get() = totalMakerBuyPct + totalMakerSellPct
}

object ExchangeFeeRegistry {
  // Indodax PRO Mode — IDR Market constants
  const val INDODAX_IDR_MAKER_FEE_PCT = 0.10
  const val INDODAX_IDR_TAKER_FEE_PCT = 0.20
  const val INDODAX_IDR_PPN_BUY_PCT = 0.00
  const val INDODAX_IDR_PPH_SELL_PCT = 0.21
  const val INDODAX_IDR_BOURSE_FEE_PCT = 0.0111

  // Indodax PRO Mode — USDT Market constants
  const val INDODAX_USDT_MAKER_FEE_PCT = 0.03
  const val INDODAX_USDT_TAKER_FEE_PCT = 0.06
  const val INDODAX_USDT_PPN_BUY_PCT = 0.21
  const val INDODAX_USDT_PPH_SELL_PCT = 0.21
  const val INDODAX_USDT_BOURSE_FEE_PCT = 0.0222

  // Binance Spot constants
  const val BINANCE_MAKER_FEE_PCT = 0.10
  const val BINANCE_TAKER_FEE_PCT = 0.10
  const val BINANCE_PPN_BUY_PCT = 0.00
  const val BINANCE_PPH_SELL_PCT = 0.00
  const val BINANCE_BOURSE_FEE_PCT = 0.00

  // HTX Spot constants
  const val HTX_MAKER_FEE_PCT = 0.20
  const val HTX_TAKER_FEE_PCT = 0.20
  const val HTX_PPN_BUY_PCT = 0.00
  const val HTX_PPH_SELL_PCT = 0.00
  const val HTX_BOURSE_FEE_PCT = 0.00

  private val INDODAX_IDR_SPEC = ImmutableFeeSpec(
    exchange = Exchange.INDODAX,
    marketQuote = "IDR",
    makerFeePct = INDODAX_IDR_MAKER_FEE_PCT,
    takerFeePct = INDODAX_IDR_TAKER_FEE_PCT,
    ppnBuyPct = INDODAX_IDR_PPN_BUY_PCT,
    pphSellPct = INDODAX_IDR_PPH_SELL_PCT,
    bourseFeePct = INDODAX_IDR_BOURSE_FEE_PCT,
    sourceLabel = "Indodax PRO Mode (IDR Market)",
  )

  private val INDODAX_USDT_SPEC = ImmutableFeeSpec(
    exchange = Exchange.INDODAX,
    marketQuote = "USDT",
    makerFeePct = INDODAX_USDT_MAKER_FEE_PCT,
    takerFeePct = INDODAX_USDT_TAKER_FEE_PCT,
    ppnBuyPct = INDODAX_USDT_PPN_BUY_PCT,
    pphSellPct = INDODAX_USDT_PPH_SELL_PCT,
    bourseFeePct = INDODAX_USDT_BOURSE_FEE_PCT,
    sourceLabel = "Indodax PRO Mode (USDT Market)",
  )

  private val BINANCE_SPEC = ImmutableFeeSpec(
    exchange = Exchange.BINANCE,
    marketQuote = "USDT",
    makerFeePct = BINANCE_MAKER_FEE_PCT,
    takerFeePct = BINANCE_TAKER_FEE_PCT,
    ppnBuyPct = BINANCE_PPN_BUY_PCT,
    pphSellPct = BINANCE_PPH_SELL_PCT,
    bourseFeePct = BINANCE_BOURSE_FEE_PCT,
    sourceLabel = "Standar Resmi Binance Spot",
  )

  private val HTX_SPEC = ImmutableFeeSpec(
    exchange = Exchange.HTX,
    marketQuote = "USDT",
    makerFeePct = HTX_MAKER_FEE_PCT,
    takerFeePct = HTX_TAKER_FEE_PCT,
    ppnBuyPct = HTX_PPN_BUY_PCT,
    pphSellPct = HTX_PPH_SELL_PCT,
    bourseFeePct = HTX_BOURSE_FEE_PCT,
    sourceLabel = "Standar Resmi HTX Spot",
  )

  fun officialSpecFor(exchange: Exchange, pair: String = ""): ImmutableFeeSpec {
    return when (exchange) {
      Exchange.INDODAX -> {
        val quote = exchange.quoteCurrencyForPair(pair)
        if (quote == "USDT") INDODAX_USDT_SPEC else INDODAX_IDR_SPEC
      }
      Exchange.BINANCE -> BINANCE_SPEC
      Exchange.HTX -> HTX_SPEC
    }
  }

  /**
   * Separate execution risk estimate (Market Order slippage), strictly isolated from
   * official static Maker/Taker fee rates.
   */
  fun estimateExecutionSlippagePct(
    spreadOrAtrPct: Double,
    isMarketOrder: Boolean,
  ): Double {
    if (!isMarketOrder) return 0.0
    val safeAtr = spreadOrAtrPct.takeIf { it.isFinite() && it > 0.0 } ?: 0.5
    return (safeAtr * 0.08).coerceIn(0.03, 0.25)
  }
}
