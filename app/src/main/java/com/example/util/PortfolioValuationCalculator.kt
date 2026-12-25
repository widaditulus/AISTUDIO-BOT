package com.example.util

import com.example.model.BotExecutionMode
import com.example.model.BotState
import com.example.model.Exchange
import com.example.model.LiveApiConnectionStatus
import com.example.model.PnlAnalyticsSummary
import com.example.model.PnlEquityPoint
import com.example.model.PortfolioAssetLine
import com.example.model.RealtimePortfolioSummary
import com.example.model.RiskDashboardMetrics
import com.example.model.SpotAssetHolding
import com.example.model.feeBreakdown
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

object PortfolioValuationCalculator {

  fun resolveQuoteCurrencyForBot(botState: BotState): String {
    val ex = botState.config.targetExchange
    if (ex != Exchange.INDODAX) return ex.quoteCurrency
    val primaryPair = botState.config.activePairs.firstOrNull() ?: return ex.quoteCurrency
    return ex.quoteCurrencyForPair(primaryPair)
  }

  fun valuateHoldings(
    exchange: Exchange,
    holdings: List<SpotAssetHolding>,
    targetQuoteCurrency: String,
    livePricesByKey: Map<String, Double>,
    change24hByKey: Map<String, Double> = emptyMap(),
  ): List<SpotAssetHolding> {
    if (holdings.isEmpty()) return emptyList()
    val usdtIdrRate = livePricesByKey["${Exchange.INDODAX.id}|USDT/IDR"]?.takeIf { it.isFinite() && it > 0.0 } ?: 16_000.0

    return holdings.map { holding ->
      val assetUpper = holding.asset.trim().uppercase()
      val safeFree = holding.freeQty.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      val safeLocked = holding.lockedQty.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
      val total = (safeFree + safeLocked).coerceAtLeast(0.0)
      val isCash = assetUpper.equals(targetQuoteCurrency, ignoreCase = true)

      var unitPrice = 0.0
      var chg24h = holding.change24hPct

      if (isCash) {
        unitPrice = 1.0
        chg24h = 0.0
      } else if (targetQuoteCurrency.equals("IDR", ignoreCase = true)) {
        val directPair = "$assetUpper/IDR"
        val directKey = "${exchange.id}|$directPair"
        val directPrice = livePricesByKey[directKey]
        if (directPrice != null && directPrice > 0.0) {
          unitPrice = directPrice
          chg24h = change24hByKey[directKey] ?: chg24h
        } else {
          val usdtPair = "$assetUpper/USDT"
          val usdtKey = "${exchange.id}|$usdtPair"
          val fallbackUsdtKey = "${Exchange.BINANCE.id}|$usdtPair"
          val usdtPrice = livePricesByKey[usdtKey] ?: livePricesByKey[fallbackUsdtKey]
          if (usdtPrice != null && usdtPrice > 0.0) {
            unitPrice = usdtPrice * usdtIdrRate
            chg24h = change24hByKey[usdtKey] ?: change24hByKey[fallbackUsdtKey] ?: chg24h
          }
        }
      } else {
        // Valuation in USDT
        if (assetUpper == "IDR") {
          unitPrice = 1.0 / usdtIdrRate
          chg24h = 0.0
        } else {
          val directPair = "$assetUpper/$targetQuoteCurrency"
          val directKey = "${exchange.id}|$directPair"
          val directPrice = livePricesByKey[directKey]
            ?: livePricesByKey["${Exchange.BINANCE.id}|$directPair"]
          if (directPrice != null && directPrice > 0.0) {
            unitPrice = directPrice
            chg24h = change24hByKey[directKey] ?: chg24h
          } else if (exchange == Exchange.INDODAX) {
            val idrPair = "$assetUpper/IDR"
            val idrKey = "${Exchange.INDODAX.id}|$idrPair"
            val idrPrice = livePricesByKey[idrKey]
            if (idrPrice != null && idrPrice > 0.0) {
              unitPrice = idrPrice / usdtIdrRate
              chg24h = change24hByKey[idrKey] ?: chg24h
            }
          }
        }
      }

      holding.copy(
        totalQty = total,
        marketPriceInQuote = unitPrice,
        estimatedMarketValue = total * unitPrice,
        change24hPct = chg24h,
        quoteCurrency = targetQuoteCurrency,
        isCashQuote = isCash,
      )
    }
  }

  fun computeRealtimeSummary(
    botState: BotState,
    liveStatus: LiveApiConnectionStatus?,
    livePricesByKey: Map<String, Double>,
    change24hByKey: Map<String, Double> = emptyMap(),
    lastUpdatedMillis: Long = System.currentTimeMillis(),
  ): RealtimePortfolioSummary {
    val isLiveMode = botState.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val exchange = botState.config.targetExchange
    val quote = resolveQuoteCurrencyForBot(botState)
    val usdtIdrRate = livePricesByKey["${Exchange.INDODAX.id}|USDT/IDR"]?.takeIf { it.isFinite() && it > 0.0 } ?: 16_000.0
    val activeStats = botState.statsForMode()
    val realizedPnl = (if (quote.equals("IDR", ignoreCase = true)) {
      activeStats.realizedNetPnlIdr
    } else {
      activeStats.realizedNetPnlUsdt
    }).finiteOrZero()

    val matchingOpenPositions = botState.openPositions.filter { it.isLiveOrder == isLiveMode }

    if (!isLiveMode) {
      val cash = botState.freeQuoteFor(botState.config.targetExchange, quote).finiteOrZero().coerceAtLeast(0.0)
      val secondaryLabel = if (quote.equals("IDR", ignoreCase = true)) {
        if (botState.wallets.usdtAvailable.isFinite() && botState.wallets.usdtAvailable > 0.0) {
          "Dompet USDT: ${CurrencyFormatter.formatUsd(botState.wallets.usdtAvailable)}"
        } else {
          null
        }
      } else {
        if (botState.wallets.idrAvailable.isFinite() && botState.wallets.idrAvailable > 0.0) {
          "Dompet IDR: ${CurrencyFormatter.formatIdr(botState.wallets.idrAvailable)}"
        } else {
          null
        }
      }

      var coinsMarketValBd = BigDecimal.ZERO
      var floatingPnlBd = BigDecimal.ZERO
      var allocatedCapBd = BigDecimal.ZERO
      var estimatedExitCostBd = BigDecimal.ZERO

      val assetLines = matchingOpenPositions.map { pos ->
        val posQuote = pos.exchange.quoteCurrencyForPair(pos.pair)
        val livePrice = livePricesByKey["${pos.exchange.id}|${pos.pair}"]?.takeIf { it.isFinite() && it > 0.0 }
          ?: pos.currentPrice.takeIf { it.isFinite() && it > 0.0 }
          ?: pos.entryPrice.finiteOrZero()
        val safeQty = pos.acquiredCoinQty.finiteOrZero().coerceAtLeast(0.0)
        val rawMarketValBd = bd(safeQty).multiply(bd(livePrice), MathContext.DECIMAL128)
        val conversionFactorBd = bd(conversionRate(fromQuote = posQuote, toQuote = quote, usdtIdrRate = usdtIdrRate))
        val convertedMarketValBd = rawMarketValBd.multiply(conversionFactorBd, MathContext.DECIMAL128)
        val exitRateBd = when {
          pos.roundTripFeeTaxPct.isFinite() && pos.roundTripFeeTaxPct > 0.0 -> bd(pos.roundTripFeeTaxPct / 200.0)
          pos.exchange == Exchange.INDODAX -> BigDecimal("0.004211")
          pos.exchange == Exchange.HTX -> BigDecimal("0.0020")
          else -> BigDecimal("0.0010")
        }
        coinsMarketValBd = coinsMarketValBd.add(convertedMarketValBd, MathContext.DECIMAL128)
        floatingPnlBd = floatingPnlBd.add(bd(pos.unrealizedNetPnlValue.finiteOrZero()).multiply(conversionFactorBd, MathContext.DECIMAL128), MathContext.DECIMAL128)
        allocatedCapBd = allocatedCapBd.add(bd(pos.capitalAllocated.finiteOrZero().coerceAtLeast(0.0)).multiply(conversionFactorBd, MathContext.DECIMAL128), MathContext.DECIMAL128)
        estimatedExitCostBd = estimatedExitCostBd.add(convertedMarketValBd.multiply(exitRateBd, MathContext.DECIMAL128), MathContext.DECIMAL128)

        PortfolioAssetLine(
          asset = pos.pair.substringBefore('/'),
          pair = pos.pair,
          quantity = safeQty,
          entryPrice = pos.entryPrice.finiteOrZero(),
          livePrice = livePrice,
          marketValue = rawMarketValBd.roundScale(quote),
          floatingPnlValue = pos.unrealizedNetPnlValue.finiteOrZero(),
          floatingPnlPct = pos.unrealizedNetPnlPercent.finiteOrZero(),
          change24hPct = change24hByKey["${pos.exchange.id}|${pos.pair}"]?.takeIf { it.isFinite() },
          quoteCurrency = posQuote,
          sourceLabel = "Bot ®",
        )
      }

      val cashBd = bd(cash)
      val totalEquityBd = cashBd.add(coinsMarketValBd, MathContext.DECIMAL128)
      val netEquityBd = totalEquityBd.subtract(estimatedExitCostBd, MathContext.DECIMAL128)
      val capitalBasisBd = cashBd.add(allocatedCapBd, MathContext.DECIMAL128)
      val floatingPct = if (allocatedCapBd > BigDecimal.ZERO) {
        floatingPnlBd.divide(allocatedCapBd, MathContext.DECIMAL128)
          .multiply(BigDecimal("100"), MathContext.DECIMAL128)
          .setScale(4, RoundingMode.HALF_UP)
          .toDouble()
      } else {
        0.0
      }
      return RealtimePortfolioSummary(
        isLiveMode = false,
        isLiveAccountConnected = false,
        exchange = exchange,
        quoteCurrency = quote,
        cashBalance = cashBd.roundScale(quote),
        activeCoinsMarketValue = coinsMarketValBd.roundScale(quote),
        totalEquityValue = totalEquityBd.roundScale(quote),
        floatingNetPnlValue = floatingPnlBd.roundScale(quote),
        floatingNetPnlPct = floatingPct,
        realizedNetPnlValue = bd(realizedPnl).roundScale(quote),
        secondaryCashLabel = secondaryLabel,
        assetLines = assetLines,
        lastUpdatedMillis = lastUpdatedMillis,
        capitalBasisValue = capitalBasisBd.roundScale(quote),
        allocatedCapitalValue = allocatedCapBd.roundScale(quote),
        estimatedExitCostValue = estimatedExitCostBd.roundScale(quote),
        netEquityValue = netEquityBd.roundScale(quote),
      )
    }

    // LIVE_SPOT_TRADE_ONLY mode
    val isConnected = liveStatus?.isVerifiedTradeOnly == true
    val rawHoldings = liveStatus?.spotHoldings.orEmpty()
    val valuatedHoldings = valuateHoldings(
      exchange = exchange,
      holdings = rawHoldings,
      targetQuoteCurrency = quote,
      livePricesByKey = livePricesByKey,
      change24hByKey = change24hByKey,
    )

    val positionsByBaseAsset = matchingOpenPositions
      .filter { it.exchange == exchange }
      .groupBy { it.pair.substringBefore('/').uppercase() }

    var cashBalance = liveStatus?.quoteBalanceAvailable ?: 0.0
    var coinsMarketVal = 0.0
    var floatingPnl = 0.0
    var allocatedCap = 0.0
    val assetLines = mutableListOf<PortfolioAssetLine>()
    val minDisplayThreshold = if (quote.equals("IDR", ignoreCase = true)) 100.0 else 0.01

    if (valuatedHoldings.isNotEmpty()) {
      val cashHolding = valuatedHoldings.firstOrNull { it.isCashQuote }
      if (cashHolding != null) {
        cashBalance = cashHolding.totalQty
      }

      val nonCashHoldings = valuatedHoldings
        .filter { !it.isCashQuote && it.totalQty > 0.0 }
        .sortedByDescending { it.estimatedMarketValue }

      val matchedBases = mutableSetOf<String>()
      for (h in nonCashHoldings) {
        val base = h.asset.uppercase()
        val botPos = positionsByBaseAsset[base]?.firstOrNull()
        if (botPos != null) {
          matchedBases += base
          val posQuote = botPos.exchange.quoteCurrencyForPair(botPos.pair)
          val factor = conversionRate(posQuote, quote, usdtIdrRate)
          floatingPnl += botPos.unrealizedNetPnlValue * factor
          allocatedCap += botPos.capitalAllocated * factor
        }

        val valInQuote = h.estimatedMarketValue
        coinsMarketVal += valInQuote

        // Include in visible asset list if meaningful value or actively held by bot or unpriced non-dust qty
        if (valInQuote >= minDisplayThreshold || botPos != null || (h.marketPriceInQuote == 0.0 && h.totalQty >= 0.0001)) {
          val pairLabel = botPos?.pair ?: "$base/$quote"
          assetLines += PortfolioAssetLine(
            asset = base,
            pair = pairLabel,
            quantity = h.totalQty,
            lockedQty = h.lockedQty,
            entryPrice = botPos?.entryPrice,
            livePrice = h.marketPriceInQuote,
            marketValue = valInQuote,
            floatingPnlValue = botPos?.unrealizedNetPnlValue,
            floatingPnlPct = botPos?.unrealizedNetPnlPercent,
            change24hPct = h.change24hPct,
            quoteCurrency = quote,
            sourceLabel = if (botPos != null) "Bot + Spot" else "Spot Akun",
          )
        }
      }

      // Include any bot-tracked live positions whose base wasn't returned in spotHoldings yet
      matchingOpenPositions.filter { it.pair.substringBefore('/').uppercase() !in matchedBases || it.exchange != exchange }.forEach { pos ->
        val posQuote = pos.exchange.quoteCurrencyForPair(pos.pair)
        val livePrice = livePricesByKey["${pos.exchange.id}|${pos.pair}"] ?: pos.currentPrice
        val rawMarketVal = pos.acquiredCoinQty * livePrice
        val factor = conversionRate(posQuote, quote, usdtIdrRate)
        coinsMarketVal += rawMarketVal * factor
        floatingPnl += pos.unrealizedNetPnlValue * factor
        allocatedCap += pos.capitalAllocated * factor
        assetLines += PortfolioAssetLine(
          asset = pos.pair.substringBefore('/'),
          pair = pos.pair,
          quantity = pos.acquiredCoinQty,
          entryPrice = pos.entryPrice,
          livePrice = livePrice,
          marketValue = rawMarketVal,
          floatingPnlValue = pos.unrealizedNetPnlValue,
          floatingPnlPct = pos.unrealizedNetPnlPercent,
          change24hPct = change24hByKey["${pos.exchange.id}|${pos.pair}"],
          quoteCurrency = posQuote,
          sourceLabel = "Bot Asli",
        )
      }
    } else {
      // Fallback when holdings haven't been synced yet
      matchingOpenPositions.forEach { pos ->
        val posQuote = pos.exchange.quoteCurrencyForPair(pos.pair)
        val livePrice = livePricesByKey["${pos.exchange.id}|${pos.pair}"] ?: pos.currentPrice
        val rawMarketVal = pos.acquiredCoinQty * livePrice
        val factor = conversionRate(posQuote, quote, usdtIdrRate)
        coinsMarketVal += rawMarketVal * factor
        floatingPnl += pos.unrealizedNetPnlValue * factor
        allocatedCap += pos.capitalAllocated * factor
        assetLines += PortfolioAssetLine(
          asset = pos.pair.substringBefore('/'),
          pair = pos.pair,
          quantity = pos.acquiredCoinQty,
          entryPrice = pos.entryPrice,
          livePrice = livePrice,
          marketValue = rawMarketVal,
          floatingPnlValue = pos.unrealizedNetPnlValue,
          floatingPnlPct = pos.unrealizedNetPnlPercent,
          change24hPct = change24hByKey["${pos.exchange.id}|${pos.pair}"],
          quoteCurrency = posQuote,
          sourceLabel = "Bot Asli",
        )
      }
    }

    val cashBd = bd(cashBalance.finiteOrZero().coerceAtLeast(0.0))
    val coinsMarketValBd = bd(coinsMarketVal.finiteOrZero())
    val floatingPnlBd = bd(floatingPnl.finiteOrZero())
    val allocatedCapBd = bd(allocatedCap.finiteOrZero())
    val liveExitRateBd = when (exchange) {
      Exchange.INDODAX -> BigDecimal("0.004211")
      Exchange.HTX -> BigDecimal("0.0020")
      Exchange.BINANCE -> BigDecimal("0.0010")
    }
    val estimatedExitCostBd = coinsMarketValBd.multiply(liveExitRateBd, MathContext.DECIMAL128)
    val totalEquityBd = cashBd.add(coinsMarketValBd, MathContext.DECIMAL128)
    val netEquityBd = totalEquityBd.subtract(estimatedExitCostBd, MathContext.DECIMAL128)
    val capitalBasisBd = cashBd.add(allocatedCapBd, MathContext.DECIMAL128)
    val floatingPct = if (allocatedCapBd > BigDecimal.ZERO) {
      floatingPnlBd.divide(allocatedCapBd, MathContext.DECIMAL128)
        .multiply(BigDecimal("100"), MathContext.DECIMAL128)
        .setScale(4, RoundingMode.HALF_UP)
        .toDouble()
    } else {
      0.0
    }
    return RealtimePortfolioSummary(
      isLiveMode = true,
      isLiveAccountConnected = isConnected,
      exchange = exchange,
      quoteCurrency = quote,
      cashBalance = cashBd.roundScale(quote),
      activeCoinsMarketValue = coinsMarketValBd.roundScale(quote),
      totalEquityValue = totalEquityBd.roundScale(quote),
      floatingNetPnlValue = floatingPnlBd.roundScale(quote),
      floatingNetPnlPct = floatingPct,
      realizedNetPnlValue = bd(realizedPnl).roundScale(quote),
      assetLines = assetLines,
      lastUpdatedMillis = lastUpdatedMillis,
      capitalBasisValue = capitalBasisBd.roundScale(quote),
      allocatedCapitalValue = allocatedCapBd.roundScale(quote),
      estimatedExitCostValue = estimatedExitCostBd.roundScale(quote),
      netEquityValue = netEquityBd.roundScale(quote),
    )
  }

  fun computePnlAnalytics(
    botState: BotState,
    summary: RealtimePortfolioSummary,
    livePricesByKey: Map<String, Double>,
  ): PnlAnalyticsSummary {
    val isLiveMode = summary.isLiveMode
    val targetQuote = summary.quoteCurrency
    val usdtIdrRate = livePricesByKey["${Exchange.INDODAX.id}|USDT/IDR"]?.takeIf { it > 0.0 } ?: 16_000.0
    val activeStats = botState.statsForMode()

    val chronoTrades = botState.closedTrades
      .filter { it.isLiveOrder == isLiveMode }
      .sortedBy { it.closedAtMillis }

    var closedGrossSum = 0.0
    var closedFeeTaxSum = 0.0
    var closedNetSum = 0.0
    var winCount = 0
    var lossCount = 0
    var grossWinsSum = 0.0
    var grossLossesAbsSum = 0.0
    var bestTrade = 0.0
    var worstTrade = 0.0

    val matchingOpenPositions = botState.openPositions.filter { it.isLiveOrder == isLiveMode }
    val openEntryFeeTax = matchingOpenPositions.sumOf { pos ->
      val factor = conversionRate(pos.exchange.quoteCurrencyForPair(pos.pair), targetQuote, usdtIdrRate)
      pos.entryFeeAndTaxPaid * factor
    }

    val convertedEntries = chronoTrades.map { trade ->
      val factor = conversionRate(trade.quoteCurrency, targetQuote, usdtIdrRate)
      val netVal = trade.netPnlValue * factor
      val grossVal = trade.grossPnlValue * factor
      val feeVal = trade.totalFeeTax * factor
      val capVal = trade.capitalAllocated * factor
      closedGrossSum += grossVal
      closedFeeTaxSum += feeVal
      closedNetSum += netVal
      if (netVal > 0.0) {
        winCount += 1
        grossWinsSum += netVal
      } else {
        lossCount += 1
        grossLossesAbsSum += abs(netVal)
      }
      if (winCount + lossCount == 1 || netVal > bestTrade) bestTrade = netVal
      if (winCount + lossCount == 1 || netVal < worstTrade) worstTrade = netVal
      Triple(trade, netVal, capVal)
    }

    val coversAllStats = chronoTrades.size >= activeStats.totalTradesClosed
    val statsFees = if (targetQuote.equals("IDR", ignoreCase = true)) {
      activeStats.totalFeesTaxesIdr
    } else {
      activeStats.totalFeesTaxesUsdt
    }
    val realizedNetPnl = if (coversAllStats && chronoTrades.isNotEmpty()) closedNetSum else summary.realizedNetPnlValue
    val totalFeeAndTaxPaid = if (coversAllStats) {
      closedFeeTaxSum + openEntryFeeTax
    } else {
      max(statsFees, closedFeeTaxSum + openEntryFeeTax)
    }
    val realizedGrossPnl = if (coversAllStats && chronoTrades.isNotEmpty()) {
      closedGrossSum
    } else {
      realizedNetPnl + closedFeeTaxSum.coerceAtLeast(statsFees)
    }

    val floatingNetPnl = summary.floatingNetPnlValue
    val combinedNetPnl = realizedNetPnl + floatingNetPnl

    val initialCapital = if (!isLiveMode) {
      val savedInit = if (targetQuote.equals("IDR", ignoreCase = true)) {
        botState.wallets.idrInitialCapital
      } else {
        botState.wallets.usdtInitialCapital
      }
      if (savedInit > 0.0) savedInit else (summary.totalEquityValue - combinedNetPnl).coerceAtLeast(0.0)
    } else {
      (summary.totalEquityValue - combinedNetPnl).coerceAtLeast(0.0)
    }

    val roiPct = if (initialCapital > 0.0) (combinedNetPnl / initialCapital) * 100.0 else 0.0

    val equityCurve = mutableListOf<PnlEquityPoint>()
    var runningCumulative = 0.0
    var runningPeak = 0.0
    var maxDrawdownPct = 0.0

    if (convertedEntries.isNotEmpty() || matchingOpenPositions.isNotEmpty()) {
      equityCurve += PnlEquityPoint(
        index = 0,
        label = "Awal",
        cumulativeNetPnl = 0.0,
        tradeNetPnl = 0.0,
        tradeNetPnlPct = 0.0,
        pair = "",
        exitReason = "Modal Awal",
        isWin = true,
        atMillis = convertedEntries.firstOrNull()?.first?.closedAtMillis ?: System.currentTimeMillis(),
      )
    }

    convertedEntries.forEachIndexed { idx, (trade, netVal, capVal) ->
      runningCumulative += netVal
      if (runningCumulative > runningPeak) runningPeak = runningCumulative
      val drawdownBasis = (initialCapital + runningPeak).coerceAtLeast(max(capVal, 1.0))
      val ddPct = if (runningPeak > runningCumulative) {
        ((runningPeak - runningCumulative) / drawdownBasis) * 100.0
      } else {
        0.0
      }
      if (ddPct > maxDrawdownPct) maxDrawdownPct = ddPct

      equityCurve += PnlEquityPoint(
        index = idx + 1,
        label = "#${idx + 1}",
        cumulativeNetPnl = runningCumulative,
        tradeNetPnl = netVal,
        tradeNetPnlPct = trade.netPnlPct,
        pair = trade.pair,
        exitReason = trade.exitReason,
        isWin = netVal > 0.0,
        atMillis = trade.closedAtMillis,
      )
    }

    if (matchingOpenPositions.isNotEmpty()) {
      equityCurve += PnlEquityPoint(
        index = equityCurve.size,
        label = "Live",
        cumulativeNetPnl = runningCumulative + floatingNetPnl,
        tradeNetPnl = floatingNetPnl,
        tradeNetPnlPct = summary.floatingNetPnlPct,
        pair = "${matchingOpenPositions.size} Posisi",
        exitReason = "Floating Posisi Aktif",
        isWin = floatingNetPnl >= 0.0,
        isFloatingTerminal = true,
        atMillis = System.currentTimeMillis(),
      )
    }

    val totalTrades = max(chronoTrades.size, activeStats.totalTradesClosed)
    val effectiveWinCount = if (coversAllStats) winCount else activeStats.totalWins
    val effectiveLossCount = (totalTrades - effectiveWinCount).coerceAtLeast(0)
    val winRatePct = if (totalTrades > 0) (effectiveWinCount.toDouble() / totalTrades.toDouble()) * 100.0 else 0.0
    val profitFactor = when {
      grossLossesAbsSum > 0.0 -> grossWinsSum / grossLossesAbsSum
      grossWinsSum > 0.0 -> 99.9
      else -> 0.0
    }
    val avgWin = if (winCount > 0) grossWinsSum / winCount else 0.0
    val avgLoss = if (lossCount > 0) -(grossLossesAbsSum / lossCount) else 0.0

    val todayStartMillis = java.util.Calendar.getInstance(
      java.util.TimeZone.getTimeZone("Asia/Jakarta"),
    ).apply {
      set(java.util.Calendar.HOUR_OF_DAY, 0)
      set(java.util.Calendar.MINUTE, 0)
      set(java.util.Calendar.SECOND, 0)
      set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    val todayNet = convertedEntries
      .filter { it.first.closedAtMillis >= todayStartMillis }
      .sumOf { it.second }
    val todayPct = if (initialCapital > 0.0) (todayNet / initialCapital) * 100.0 else 0.0
    val avgProfitPerTrade = if (totalTrades > 0) realizedNetPnl / totalTrades else 0.0
    val tradingFeePaid = chronoTrades.sumOf { t ->
      val f = t.feeBreakdown()
      (f.buyFee + f.sellFee).toDouble()
    }
    val taxPaid = chronoTrades.sumOf { it.feeBreakdown().tax.toDouble() }

    return PnlAnalyticsSummary(
      isLiveMode = isLiveMode,
      quoteCurrency = targetQuote,
      initialCapital = initialCapital,
      currentEquity = summary.totalEquityValue,
      realizedGrossPnl = realizedGrossPnl,
      totalFeeAndTaxPaid = totalFeeAndTaxPaid,
      realizedNetPnl = realizedNetPnl,
      floatingNetPnl = floatingNetPnl,
      combinedNetPnl = combinedNetPnl,
      roiPct = roiPct,
      totalTrades = totalTrades,
      winCount = effectiveWinCount,
      lossCount = effectiveLossCount,
      winRatePct = winRatePct,
      profitFactor = profitFactor,
      avgWinValue = avgWin,
      avgLossValue = avgLoss,
      bestTradeNetPnl = bestTrade,
      worstTradeNetPnl = worstTrade,
      maxDrawdownPct = maxDrawdownPct,
      equityCurve = equityCurve,
      closedTrades = chronoTrades.sortedByDescending { it.closedAtMillis },
      todayNetPnl = todayNet,
      todayNetPnlPct = todayPct,
      avgProfitPerTrade = avgProfitPerTrade,
      tradingFeePaid = tradingFeePaid,
      taxPaid = taxPaid,
    )
  }

  fun computeRiskDashboardMetrics(
    pnlSummary: PnlAnalyticsSummary,
    botState: BotState,
    livePricesByKey: Map<String, Double>,
  ): RiskDashboardMetrics {
    val isLiveMode = pnlSummary.isLiveMode
    val targetQuote = pnlSummary.quoteCurrency
    val usdtIdrRate = livePricesByKey["${Exchange.INDODAX.id}|USDT/IDR"]?.takeIf { it.isFinite() && it > 0.0 } ?: 16_000.0
    val matchingOpen = botState.openPositions.filter { it.isLiveOrder == isLiveMode }
    val matchingClosed = botState.closedTrades.filter { it.isLiveOrder == isLiveMode }

    // Peak equity from curve + initial capital
    var peakEquity = pnlSummary.initialCapital
    pnlSummary.equityCurve.forEach { pt ->
      val eqAtPt = pnlSummary.initialCapital + pt.cumulativeNetPnl
      if (eqAtPt.isFinite() && eqAtPt > peakEquity) {
        peakEquity = eqAtPt
      }
    }
    val currentEquity = pnlSummary.currentEquity.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
    val currentDrawdownPct = if (peakEquity > 0.0 && currentEquity < peakEquity) {
      ((peakEquity - currentEquity) / peakEquity) * 100.0
    } else {
      0.0
    }

    // Trade-based Sharpe Ratio Estimate with strict >= 2 trades & stdDev > 1e-6 guards
    val returns = matchingClosed.mapNotNull { trade ->
      trade.netPnlPct.takeIf { it.isFinite() }?.div(100.0)
    }
    val (sharpeValue, sharpeStatus) = if (returns.size >= 2) {
      val mean = returns.average()
      val variance = returns.sumOf { r -> (r - mean) * (r - mean) } / (returns.size - 1).toDouble()
      val stdDev = sqrt(variance.coerceAtLeast(0.0))
      if (stdDev > 1e-6) {
        val rawSharpe = (mean / stdDev) * sqrt(returns.size.toDouble())
        val clamped = rawSharpe.takeIf { it.isFinite() }?.coerceIn(-10.0, 10.0) ?: 0.0
        val label = when {
          clamped >= 1.5 -> "Optimal (${returns.size} trade)"
          clamped >= 0.5 -> "Sehat (${returns.size} trade)"
          clamped >= 0.0 -> "Moderat (${returns.size} trade)"
          else -> "Negatif (${returns.size} trade)"
        }
        clamped to label
      } else {
        val label = if (mean > 0.0) "Konsisten Profit (${returns.size} trade)" else "Menunggu Variasi Return"
        0.0 to label
      }
    } else {
      0.0 to "Menunggu Data (≥ 2 Trade)"
    }

    var allocatedMarginSum = 0.0
    var effectiveNotionalExposure = 0.0
    var lockedRecoverySum = 0.0
    var lockedRecoveryPairs = 0

    matchingOpen.forEach { pos ->
      val factor = conversionRate(pos.exchange.quoteCurrencyForPair(pos.pair), targetQuote, usdtIdrRate)
      val cap = (pos.capitalAllocated.takeIf { it.isFinite() && it > 0.0 } ?: 0.0) * factor
      val lev = 1
      allocatedMarginSum += cap
      effectiveNotionalExposure += cap * lev
      if (pos.recoveryModeActive || pos.lastSellGateStatus.contains("RECOVERY", ignoreCase = true)) {
        lockedRecoverySum += cap
        lockedRecoveryPairs += 1
      }
    }

    val equityDenom = max(currentEquity, pnlSummary.initialCapital).coerceAtLeast(1.0)
    val utilizationPct = ((allocatedMarginSum / equityDenom) * 100.0).coerceIn(0.0, 100.0)

    return RiskDashboardMetrics(
      currentDrawdownPct = currentDrawdownPct,
      maxDrawdownPct = max(pnlSummary.maxDrawdownPct, currentDrawdownPct),
      sharpeRatioEstimate = sharpeValue,
      sharpeStatusLabel = sharpeStatus,
      effectiveExposureValue = effectiveNotionalExposure,
      totalEquityValue = currentEquity,
      capitalUtilizationPct = utilizationPct,
      lockedRecoveryCapital = lockedRecoverySum,
      lockedRecoveryPairsCount = lockedRecoveryPairs,
      quoteCurrency = targetQuote,
    )
  }

  private fun conversionRate(fromQuote: String, toQuote: String, usdtIdrRate: Double): Double {
    val safeRate = usdtIdrRate.takeIf { it.isFinite() && it > 0.0 } ?: 16_000.0
    if (fromQuote.equals(toQuote, ignoreCase = true)) return 1.0
    return if (fromQuote.equals("USDT", ignoreCase = true) && toQuote.equals("IDR", ignoreCase = true)) {
      safeRate
    } else if (fromQuote.equals("IDR", ignoreCase = true) && toQuote.equals("USDT", ignoreCase = true)) {
      1.0 / safeRate
    } else {
      1.0
    }
  }

  private fun bd(value: Double): BigDecimal =
    if (value.isFinite()) BigDecimal.valueOf(value) else BigDecimal.ZERO

  private fun BigDecimal.roundScale(quoteCurrency: String): Double {
    val scale = if (quoteCurrency.equals("IDR", ignoreCase = true)) 2 else 6
    return setScale(scale, RoundingMode.HALF_UP).toDouble()
  }

  private fun Double.finiteOrZero(): Double = if (isFinite()) this else 0.0
}
