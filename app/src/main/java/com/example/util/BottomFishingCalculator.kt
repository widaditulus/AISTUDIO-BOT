package com.example.util

import com.example.model.BottomFishingCrashSeverity
import com.example.model.BottomFishingPlan
import com.example.model.BottomFishingTier
import com.example.model.CrucialSupportLevel
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.MarketAnalysisState
import kotlin.math.max
import kotlin.math.min

/**
 * Quantitative Bottom-Fishing calculator designed for market conditions where automated
 * bots are paused or locked in NO-TRADE ZONE. Detects crucial support floors, projects
 * extreme breakdown crash zones, and builds a capital-weighted staggered Limit accumulation plan.
 */
object BottomFishingCalculator {

  fun calculate(
    exchange: Exchange,
    pair: String,
    feeProfile: ExchangeFeeProfile,
    livePriceInput: Double,
    totalBudgetInput: Double,
    severity: BottomFishingCrashSeverity = BottomFishingCrashSeverity.SHARP,
    useMakerOrders: Boolean = true,
    analysis: MarketAnalysisState? = null,
    isBotInactive: Boolean = true,
    isNoTradeZone: Boolean = false,
  ): BottomFishingPlan? {
    if (!livePriceInput.isFinite() || livePriceInput <= 0.0) return null
    val livePrice = livePriceInput
    val quote = exchange.quoteCurrencyForPair(pair)
    val baseCoin = pair.substringBefore('/').trim().ifBlank { "KOIN" }
    val safeBudget = totalBudgetInput.takeIf { it.isFinite() && it > 0.0 }
      ?: if (quote.equals("IDR", ignoreCase = true)) 5_000_000.0 else 500.0

    val matchedAnalysis = analysis?.takeIf {
      it.exchange == exchange && it.symbol.equals(pair, ignoreCase = true)
    }

    val breakdown = matchedAnalysis?.technicalBreakdown
    val rsi14 = breakdown?.rsi14?.takeIf { it.isFinite() } ?: 45.0
    val rawAtr = breakdown?.atr14?.takeIf { it.isFinite() && it > 0.0 } ?: (livePrice * 0.014)
    val atr14 = max(rawAtr, livePrice * 0.006)
    val atrPct = ((atr14 / livePrice) * 100.0).coerceIn(0.4, 20.0)

    val orderbook = matchedAnalysis?.orderbookDepth
    val hasOrderbookBuyWall = orderbook?.hasBuyWall == true
    val buyWallBid = orderbook?.bestBid?.takeIf {
      it.isFinite() && it > 0.0 && it < livePrice && hasOrderbookBuyWall
    }

    val support15m = breakdown?.nearestSupport?.takeIf {
      it.isFinite() && it in (livePrice * 0.65)..(livePrice * 0.996)
    } ?: (livePrice * 0.978)
    val bbLower = breakdown?.bbLower?.takeIf {
      it.isFinite() && it in (livePrice * 0.65)..(livePrice * 0.996)
    } ?: (livePrice * 0.972)
    val macroSupport = matchedAnalysis?.longTerm
      ?.mapNotNull { trend ->
        trend.support.takeIf { it.isFinite() && it in (livePrice * 0.55)..(support15m * 0.992) }
      }
      ?.minOrNull()

    // 1. Crucial Support #1 (nearest 15m/1H floor + BB lower confluence)
    val crucialSupport1 = max(support15m, bbLower).coerceIn(livePrice * 0.72, livePrice * 0.992)
    val support1DiscountPct = (((livePrice - crucialSupport1) / livePrice) * 100.0).coerceAtLeast(0.1)

    // 2. Breakdown Confirmation Trigger (price breach point where selling accelerates downward)
    val rawBreakdownTrigger = min(support15m, crucialSupport1) - max(atr14 * 0.45, livePrice * 0.005)
    val breakdownTriggerPrice = rawBreakdownTrigger.coerceIn(livePrice * 0.65, crucialSupport1 * 0.994)
    val breakdownTriggerPct = (((livePrice - breakdownTriggerPrice) / livePrice) * 100.0).coerceAtLeast(0.2)

    // 3. Crucial Support #2 (4H/1D macro support or orderbook buy-wall floor)
    val fallbackSupport2 = breakdownTriggerPrice - max(atr14 * 1.15, livePrice * 0.015)
    val rawSupport2 = listOfNotNull(macroSupport, buyWallBid).filter {
      it in (livePrice * 0.55)..(breakdownTriggerPrice * 0.995)
    }.maxOrNull() ?: fallbackSupport2
    val crucialSupport2 = rawSupport2.coerceIn(livePrice * 0.55, breakdownTriggerPrice * 0.992)
    val support2DiscountPct = (((livePrice - crucialSupport2) / livePrice) * 100.0).coerceAtLeast(0.4)

    // 4. Moderate & Extreme Drop Floor Projections
    val moderateDropFloorPrice = min(
      crucialSupport2 * 0.995,
      breakdownTriggerPrice - max(atr14 * 1.4, livePrice * 0.025),
    ).coerceIn(livePrice * 0.50, breakdownTriggerPrice * 0.988)

    val atrBasedExtremeDrop = breakdownTriggerPrice - max(
      atr14 * severity.atrMultiplier * 1.35,
      livePrice * (severity.minFloorDropPct / 100.0),
    )
    val macroDeepFloor = macroSupport?.let { min(it * 0.96, atrBasedExtremeDrop) } ?: atrBasedExtremeDrop
    val extremeDropFloorPrice = min(moderateDropFloorPrice * 0.975, macroDeepFloor)
      .coerceIn(livePrice * 0.40, moderateDropFloorPrice * 0.985)
    val extremeDropPct = (((livePrice - extremeDropFloorPrice) / livePrice) * 100.0).coerceAtLeast(1.0)

    // 5. Three Staggered Safe Manual Accumulation Tiers (20% / 35% / 45% weighted lower!)
    val tier1Price = crucialSupport1.coerceIn(livePrice * 0.72, livePrice * 0.992)
    val tier2Price = min(
      tier1Price * 0.985,
      (crucialSupport2 * 0.65 + moderateDropFloorPrice * 0.35),
    ).coerceIn(extremeDropFloorPrice * 1.02, tier1Price * 0.988)
    val tier3Price = max(
      extremeDropFloorPrice * 1.004,
      extremeDropFloorPrice + (tier2Price - extremeDropFloorPrice) * 0.12,
    ).coerceIn(extremeDropFloorPrice, tier2Price * 0.985)

    val buyCostRate = ((if (useMakerOrders) feeProfile.makerBuyCostPct else feeProfile.entryCostPct) / 100.0)
      .coerceIn(0.0, 0.25)
    val sellCostRate = ((if (useMakerOrders) feeProfile.makerSellCostPct else feeProfile.exitCostPct) / 100.0)
      .coerceIn(0.0, 0.25)
    val roundTripDenom = ((1.0 - buyCostRate) * (1.0 - sellCostRate)).coerceAtLeast(1e-6)

    val tierSpecs = listOf(
      Triple(1, "Lapis 1 · Support Terdekat", 20) to Pair(
        tier1Price,
        "Cicilan awal di Support 15m/BB Lower bila koreksi ringan langsung memantul.",
      ),
      Triple(2, "Lapis 2 · Area Shakeout", 35) to Pair(
        tier2Price,
        if (hasOrderbookBuyWall) "Zona support 4H/Buy Wall setelah breakdown palsu." else "Zona serok pasca-jebol support pertama saat kepanikan mulai mereda.",
      ),
      Triple(3, "Lapis 3 · Jaring Ekstrem", 45) to Pair(
        tier3Price,
        "Porsi terbesar tepat di atas proyeksi dasar ekstrem (${severity.labelId}) untuk menekan BEP jauh ke bawah.",
      ),
    )

    val ladderTiers = tierSpecs.map { (meta, detail) ->
      val (layerNum, lbl, allocPct) = meta
      val (price, rationale) = detail
      val allocCap = safeBudget * (allocPct / 100.0)
      val netCapForCoin = allocCap * (1.0 - buyCostRate)
      val coinQty = if (price > 0.0) netCapForCoin / price else 0.0
      val indBep = price / roundTripDenom
      BottomFishingTier(
        layerNumber = layerNum,
        label = lbl,
        rationale = rationale,
        entryPrice = price,
        discountFromLivePct = (((livePrice - price) / livePrice) * 100.0).coerceAtLeast(0.1),
        allocationPct = allocPct,
        capitalAllocated = allocCap,
        estimatedNetCoinQty = coinQty,
        individualBreakEvenPrice = indBep,
      )
    }

    val totalNetCoins = ladderTiers.sumOf { it.estimatedNetCoinQty }.coerceAtLeast(1e-12)
    val weightedAvgEntryPrice = ladderTiers.sumOf { it.entryPrice * it.allocationPct } / 100.0
    val combinedBreakEvenPrice = (safeBudget / (totalNetCoins * (1.0 - sellCostRate).coerceAtLeast(1e-6)))
      .coerceAtLeast(weightedAvgEntryPrice * 1.0001)

    val buyAllNowBepPrice = livePrice / roundTripDenom
    val bepImprovementPct = (((buyAllNowBepPrice - combinedBreakEvenPrice) / buyAllNowBepPrice) * 100.0)
      .coerceAtLeast(0.1)

    // 6. Bounce Take-Profit & Emergency Stop-Loss Guard
    val ema21Anchor = breakdown?.ema21?.takeIf { it.isFinite() && it > combinedBreakEvenPrice * 1.015 }
    val rawBounceTp = maxOf(
      combinedBreakEvenPrice * 1.032,
      tier1Price * 1.012,
      ema21Anchor ?: 0.0,
    )
    val recommendedBounceTpPrice = rawBounceTp.coerceAtLeast(combinedBreakEvenPrice * 1.02)
    val netProceedsAtTp = (totalNetCoins * recommendedBounceTpPrice) * (1.0 - sellCostRate)
    val expectedBounceNetProfitValue = netProceedsAtTp - safeBudget
    val expectedBounceNetProfitPct = if (safeBudget > 0.0) (expectedBounceNetProfitValue / safeBudget) * 100.0 else 0.0

    val emergencyStopLossPrice = (extremeDropFloorPrice * 0.972).coerceAtLeast(1e-9)

    val crucialSupports = listOf(
      CrucialSupportLevel(
        label = "Support Krusial #1 (15m/BB)",
        price = crucialSupport1,
        discountFromLivePct = support1DiscountPct,
        strengthNote = "Pertahanan awal; pantulan jangka pendek diuji di sini.",
      ),
      CrucialSupportLevel(
        label = "Titik Jebol (Breakdown Trigger)",
        price = breakdownTriggerPrice,
        discountFromLivePct = breakdownTriggerPct,
        strengthNote = "Waspada! Jika candle 15m/1H tutup di bawah titik ini, harga berpotensi terus jatuh.",
        isBreakdownWarning = true,
      ),
      CrucialSupportLevel(
        label = if (hasOrderbookBuyWall) "Support Makro / Buy Wall Bid" else "Support Krusial #2 (4H/1D)",
        price = crucialSupport2,
        discountFromLivePct = support2DiscountPct,
        strengthNote = "Area akumulasi institusional sebelum masuk zona kapitulasi ekstrem.",
      ),
    )

    val safetyHeadline = when {
      rsi14 <= 30.0 -> "Mendekati Area Kapitulasi (RSI ${CurrencyFormatter.formatDecimal(rsi14, 1)}) — Siapkan Limit Bertahap"
      isNoTradeZone || isBotInactive -> "Bot Nonaktif · Hindari Market Buy, Gunakan 3 Tangga Limit Bawah"
      else -> "Simulasi Akumulasi Diskon (${CurrencyFormatter.formatDecimal(bepImprovementPct, 2)}% Lebih Murah)"
    }
    val orderLabel = if (useMakerOrders) "Limit Maker" else "Market Taker"
    val safetyDetail = "Dengan membagi modal ke 3 order $orderLabel, harga impas gabungan (BEP) turun ke ${CurrencyFormatter.formatPrice(combinedBreakEvenPrice, quote)} — ${CurrencyFormatter.formatDecimal(bepImprovementPct, 2)}% lebih rendah dibanding beli langsung di harga sekarang (${CurrencyFormatter.formatPrice(livePrice, quote)})."

    return BottomFishingPlan(
      exchange = exchange,
      pair = pair,
      quoteCurrency = quote,
      baseCoin = baseCoin,
      livePrice = livePrice,
      totalBudget = safeBudget,
      severity = severity,
      useMakerOrders = useMakerOrders,
      isBotInactive = isBotInactive,
      isNoTradeZone = isNoTradeZone,
      rsi14 = rsi14,
      atrPct = atrPct,
      hasOrderbookBuyWall = hasOrderbookBuyWall,
      crucialSupports = crucialSupports,
      breakdownTriggerPrice = breakdownTriggerPrice,
      breakdownTriggerPct = breakdownTriggerPct,
      moderateDropFloorPrice = moderateDropFloorPrice,
      extremeDropFloorPrice = extremeDropFloorPrice,
      extremeDropPct = extremeDropPct,
      ladderTiers = ladderTiers,
      weightedAvgEntryPrice = weightedAvgEntryPrice,
      combinedBreakEvenPrice = combinedBreakEvenPrice,
      recommendedBounceTpPrice = recommendedBounceTpPrice,
      expectedBounceNetProfitPct = expectedBounceNetProfitPct,
      expectedBounceNetProfitValue = expectedBounceNetProfitValue,
      emergencyStopLossPrice = emergencyStopLossPrice,
      buyAllNowBepPrice = buyAllNowBepPrice,
      bepImprovementPct = bepImprovementPct,
      safetyHeadlineId = safetyHeadline,
      safetyDetailId = safetyDetail,
    )
  }
}
