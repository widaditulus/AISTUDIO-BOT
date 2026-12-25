package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BacktestSimulationReport
import com.example.model.BottomFishingCrashSeverity
import com.example.model.CalculatorAmountMode
import com.example.model.CalculatorOrderType
import com.example.model.CalculatorSubMode
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.TradeProfitCalculation
import com.example.ui.QuantPulseUiState
import com.example.ui.components.BottomFishingCalculatorPanel
import com.example.ui.components.UiPreferences
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.AmberSignalSoft
import com.example.ui.theme.BearishRose
import com.example.ui.theme.BearishRoseSoft
import com.example.ui.theme.BorderHighlight
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.BullishEmerald
import com.example.ui.theme.BullishEmeraldSoft
import com.example.ui.theme.CardSurface
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.Ema21Cyan
import com.example.ui.theme.MonoTabularStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.BottomFishingCalculator
import com.example.util.CurrencyFormatter
import com.example.util.TradeFeeCalculator
import kotlin.math.abs

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeeCalculatorScreen(
  uiState: QuantPulseUiState,
  onSelectExchange: (Exchange) -> Unit,
  onSelectPair: (String) -> Unit,
  onSyncFromLiveMarket: () -> Unit,
  onFillBuyWithLivePrice: () -> Unit,
  onBuyPriceChange: (String) -> Unit,
  onSellPriceChange: (String) -> Unit,
  onApplySellGainPct: (Double) -> Unit,
  onApplyBreakEvenPrice: () -> Unit,
  onSelectAmountMode: (CalculatorAmountMode) -> Unit,
  onAmountChange: (String) -> Unit,
  onApplyAmountPreset: (String) -> Unit,
  onSelectBuyOrderType: (CalculatorOrderType) -> Unit,
  onSelectSellOrderType: (CalculatorOrderType) -> Unit,
  onToggleCustomFees: (Boolean) -> Unit,
  onCustomBuyFeeChange: (String) -> Unit,
  onCustomSellFeeChange: (String) -> Unit,
  onResetInputs: () -> Unit,
  onOpenFeeEditor: (Exchange) -> Unit,
  onSelectSubMode: (CalculatorSubMode) -> Unit = {},
  onSyncBottomFishingFromMarket: () -> Unit = {},
  onBottomFishingLivePriceChange: (String) -> Unit = {},
  onBottomFishingBudgetChange: (String) -> Unit = {},
  onApplyBottomFishingBudgetPreset: (String) -> Unit = {},
  onSelectBottomFishingSeverity: (BottomFishingCrashSeverity) -> Unit = {},
  onToggleBottomFishingUseMaker: (Boolean) -> Unit = {},
  onAuditBottomFishingTier: (Double, Double, Double) -> Unit = { _, _, _ -> },
  onRunHistoricalBacktest: () -> Unit = {},
) {
  val context = LocalContext.current
  var presetHydrated by rememberSaveable { mutableStateOf(false) }

  LaunchedEffect(Unit) {
    if (!presetHydrated) {
      if (uiState.calculatorBuyPriceInput.isBlank() && uiState.calculatorSellPriceInput.isBlank()) {
        val snap = UiPreferences.loadCalculatorPreset(context)
        val savedEx = snap.exchangeId?.let { id -> Exchange.entries.firstOrNull { it.id == id } }
        if (savedEx != null && savedEx != uiState.calculatorExchange) {
          onSelectExchange(savedEx)
        }
        val savedPair = snap.pair
        if (!savedPair.isNullOrBlank() && savedPair != uiState.calculatorPair) {
          onSelectPair(savedPair)
        }
        val savedAmountMode = snap.amountModeName?.let { name ->
          CalculatorAmountMode.entries.firstOrNull { it.name == name }
        }
        if (savedAmountMode != null && savedAmountMode != uiState.calculatorAmountMode) {
          onSelectAmountMode(savedAmountMode)
        }
        val savedAmount = snap.amount
        if (!savedAmount.isNullOrBlank() && savedAmount != uiState.calculatorAmountInput) {
          onAmountChange(savedAmount)
        }
        val savedBuyType = snap.buyOrderTypeName?.let { name ->
          CalculatorOrderType.entries.firstOrNull { it.name == name }
        }
        if (savedBuyType != null && savedBuyType != uiState.calculatorBuyOrderType) {
          onSelectBuyOrderType(savedBuyType)
        }
        val savedSellType = snap.sellOrderTypeName?.let { name ->
          CalculatorOrderType.entries.firstOrNull { it.name == name }
        }
        if (savedSellType != null && savedSellType != uiState.calculatorSellOrderType) {
          onSelectSellOrderType(savedSellType)
        }
        val savedSubMode = snap.subModeName?.let { name ->
          CalculatorSubMode.entries.firstOrNull { it.name == name }
        }
        if (savedSubMode != null && savedSubMode != uiState.calculatorSubMode) {
          onSelectSubMode(savedSubMode)
        }
      }
      presetHydrated = true
    }
  }

  LaunchedEffect(
    presetHydrated,
    uiState.calculatorExchange,
    uiState.calculatorPair,
    uiState.calculatorAmountInput,
    uiState.calculatorAmountMode,
    uiState.calculatorBuyOrderType,
    uiState.calculatorSellOrderType,
    uiState.calculatorSubMode,
  ) {
    if (presetHydrated) {
      UiPreferences.saveCalculatorPreset(
        context = context,
        exchangeId = uiState.calculatorExchange.id,
        pair = uiState.calculatorPair,
        amount = uiState.calculatorAmountInput,
        amountModeName = uiState.calculatorAmountMode.name,
        buyOrderTypeName = uiState.calculatorBuyOrderType.name,
        sellOrderTypeName = uiState.calculatorSellOrderType.name,
        subModeName = uiState.calculatorSubMode.name,
      )
    }
  }

  val exchange = uiState.calculatorExchange
  val pair = uiState.calculatorPair
  val quote = exchange.quoteCurrencyForPair(pair)
  val baseCoin = pair.substringBefore('/').trim().ifBlank { "KOIN" }
  val feeProfile = uiState.settings.feeProfileFor(exchange, pair)

  val buyPrice = CurrencyFormatter.parseFlexiblePrice(uiState.calculatorBuyPriceInput, quote)
  val sellPrice = CurrencyFormatter.parseFlexiblePrice(uiState.calculatorSellPriceInput, quote)
  val amountParseQuote = if (uiState.calculatorAmountMode == CalculatorAmountMode.COIN_QTY) "COIN" else quote
  val inputAmount = CurrencyFormatter.parseFlexiblePrice(uiState.calculatorAmountInput, amountParseQuote)
  val customBuyPct = if (uiState.calculatorUseCustomFees) {
    uiState.calculatorCustomBuyFeeInput.replace(",", ".").toDoubleOrNull()
  } else {
    null
  }
  val customSellPct = if (uiState.calculatorUseCustomFees) {
    uiState.calculatorCustomSellFeeInput.replace(",", ".").toDoubleOrNull()
  } else {
    null
  }

  val result = if (buyPrice != null && sellPrice != null && inputAmount != null) {
    TradeFeeCalculator.calculate(
      exchange = exchange,
      pair = pair,
      feeProfile = feeProfile,
      buyOrderType = uiState.calculatorBuyOrderType,
      sellOrderType = uiState.calculatorSellOrderType,
      buyPrice = buyPrice,
      sellPrice = sellPrice,
      amountMode = uiState.calculatorAmountMode,
      inputAmount = inputAmount,
      customBuyFeePctOverride = customBuyPct,
      customSellFeePctOverride = customSellPct,
    )
  } else {
    null
  }

  val breakEvenPreview = buyPrice?.let { bp ->
    val appliedBuy = customBuyPct ?: if (uiState.calculatorBuyOrderType == CalculatorOrderType.MAKER) feeProfile.makerBuyCostPct else feeProfile.entryCostPct
    val appliedSell = customSellPct ?: if (uiState.calculatorSellOrderType == CalculatorOrderType.MAKER) feeProfile.makerSellCostPct else feeProfile.exitCostPct
    TradeFeeCalculator.computeBreakEvenSellPrice(bp, appliedBuy, appliedSell, uiState.calculatorAmountMode)
  }

  val matchedAnalysis = listOfNotNull(uiState.marketAnalysis, uiState.botAdvisoryAnalysis).firstOrNull {
    it.exchange == exchange && it.symbol.equals(pair, ignoreCase = true)
  }
  val bfParsedLive = CurrencyFormatter.parseFlexiblePrice(uiState.bottomFishingLivePriceInput, quote)
    ?: matchedAnalysis?.price
    ?: uiState.livePricesSnapshot["${exchange.id}|$pair"]
  val bfParsedBudget = CurrencyFormatter.parseFlexiblePrice(uiState.bottomFishingBudgetInput, quote)
    ?: if (quote.equals("IDR", ignoreCase = true)) 5_000_000.0 else 500.0
  val isBotInactive = !uiState.botState.isRunning
  val isNoTradeZone = matchedAnalysis?.opportunityPlan?.isNoTradeZone == true
  val bottomFishingPlan = if (uiState.calculatorSubMode == CalculatorSubMode.BOTTOM_FISHING && bfParsedLive != null) {
    BottomFishingCalculator.calculate(
      exchange = exchange,
      pair = pair,
      feeProfile = feeProfile,
      livePriceInput = bfParsedLive,
      totalBudgetInput = bfParsedBudget,
      severity = uiState.bottomFishingSeverity,
      useMakerOrders = uiState.bottomFishingUseMakerOrders,
      analysis = matchedAnalysis,
      isBotInactive = isBotInactive,
      isNoTradeZone = isNoTradeZone,
    )
  } else {
    null
  }

  LazyColumn(
    modifier = Modifier
      .fillMaxSize()
      .testTag("fee_calculator_screen"),
    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // 1. Header + Exchange / Pair selector
    item {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(14.dp))
          .background(CardSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
          .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
          ) {
            Icon(
              imageVector = Icons.Default.Calculate,
              contentDescription = "Kalkulator Biaya",
              tint = Ema21Cyan,
              modifier = Modifier.size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
              Text(
                text = "Kalkulator Biaya & Profit Bersih",
                style = MaterialTheme.typography.titleMedium,
                color = TextPrimary,
              )
              Text(
                text = "Hitung keuntungan riil (% & nominal) setelah biaya beli, jual, dan pajak.",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
              )
            }
          }
          OutlinedButton(
            onClick = onSyncFromLiveMarket,
            border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.7f)),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("calc_sync_live_button"),
          ) {
            Icon(imageVector = Icons.Default.Sync, contentDescription = null, tint = Ema21Cyan, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Harga Live", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = Ema21Cyan)
          }
        }

        // Exchange selector chips
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Exchange.entries.forEach { ex ->
            val selected = ex == exchange
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(9.dp))
                .background(if (selected) BullishEmeraldSoft else ElevatedSurface)
                .border(1.dp, if (selected) BullishEmerald else BorderSubtle, RoundedCornerShape(9.dp))
                .clickable { onSelectExchange(ex) }
                .padding(vertical = 8.dp)
                .testTag("calc_exchange_${ex.id}"),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = ex.displayName,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = if (selected) BullishEmerald else TextSecondary,
              )
            }
          }
        }

        // Pair / Market selector chips (important especially for Indodax IDR vs USDT Market)
        val quickPairs = buildList {
          addAll(exchange.pairs.take(4))
          if (exchange == Exchange.INDODAX && !contains("BTC/USDT")) add("BTC/USDT")
          if (!contains(pair)) add(pair)
        }
        FlowRow(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          quickPairs.forEach { p ->
            val selected = p == pair
            Box(
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) Ema21Cyan.copy(alpha = 0.16f) else ElevatedSurface)
                .border(1.dp, if (selected) Ema21Cyan else BorderSubtle, RoundedCornerShape(8.dp))
                .clickable { onSelectPair(p) }
                .padding(horizontal = 10.dp, vertical = 7.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = p,
                style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                color = if (selected) Ema21Cyan else TextSecondary,
              )
            }
          }
        }

        // Active Fee Schedule Strip
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
              text = "${exchange.displayName} • ${feeProfile.sourceLabel}",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = TextPrimary, softWrap = true,
            )
            Text(
              text = "Taker: Beli ${CurrencyFormatter.formatFeePercent(feeProfile.entryCostPct)}% / Jual ${CurrencyFormatter.formatFeePercent(feeProfile.exitCostPct)}% • Maker: ${CurrencyFormatter.formatFeePercent(feeProfile.makerBuyCostPct)}% / ${CurrencyFormatter.formatFeePercent(feeProfile.makerSellCostPct)}%",
              style = MonoTabularStyle.copy(fontSize = 11.sp),
              color = TextSecondary,
            )
          }
          OutlinedButton(
            onClick = { onOpenFeeEditor(exchange) },
            border = BorderStroke(1.dp, AmberSignal.copy(alpha = 0.8f)),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            shape = RoundedCornerShape(7.dp),
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("calc_edit_fee_button"),
          ) {
            Icon(imageVector = Icons.Default.Edit, contentDescription = null, tint = AmberSignal, modifier = Modifier.size(14.dp))
            Spacer(modifier = Modifier.width(4.dp))
            Text("Edit Biaya", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = AmberSignal)
          }
        }

        // Sub-Mode Switcher: Profit & Fee vs Bottom-Fishing
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .padding(4.dp),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          CalculatorSubMode.entries.forEach { sub ->
            val selected = uiState.calculatorSubMode == sub
            val accent = if (sub == CalculatorSubMode.BOTTOM_FISHING) AmberSignal else Ema21Cyan
            val badgeSuffix = if (sub == CalculatorSubMode.BOTTOM_FISHING && (isBotInactive || isNoTradeZone)) {
              " • Siaga"
            } else {
              ""
            }
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) accent.copy(alpha = 0.18f) else Color.Transparent)
                .border(1.dp, if (selected) accent else Color.Transparent, RoundedCornerShape(8.dp))
                .clickable { onSelectSubMode(sub) }
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .testTag("calc_submode_${sub.name.lowercase()}"),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = "${sub.labelId}$badgeSuffix",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = if (selected) accent else TextSecondary, softWrap = true,
              )
            }
          }
        }
      }
    }

    if (uiState.calculatorSubMode == CalculatorSubMode.BOTTOM_FISHING) {
      item {
        BottomFishingCalculatorPanel(
          exchange = exchange,
          pair = pair,
          quoteCurrency = quote,
          livePriceInput = uiState.bottomFishingLivePriceInput,
          budgetInput = uiState.bottomFishingBudgetInput,
          severity = uiState.bottomFishingSeverity,
          useMakerOrders = uiState.bottomFishingUseMakerOrders,
          isBotInactive = isBotInactive,
          isNoTradeZone = isNoTradeZone,
          plan = bottomFishingPlan,
          onLivePriceChange = onBottomFishingLivePriceChange,
          onSyncFromMarket = onSyncBottomFishingFromMarket,
          onBudgetChange = onBottomFishingBudgetChange,
          onApplyBudgetPreset = onApplyBottomFishingBudgetPreset,
          onSelectSeverity = onSelectBottomFishingSeverity,
          onToggleUseMaker = onToggleBottomFishingUseMaker,
          onAuditTierInProfitCalc = onAuditBottomFishingTier,
        )
      }
    } else {
    // 2. Price & Capital Inputs Card
    item {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(14.dp))
          .background(CardSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
          .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Input Harga & Modal ($pair)",
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
          )
          Box(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(7.dp))
              .background(ElevatedSurface)
              .border(1.dp, BorderSubtle, RoundedCornerShape(7.dp))
              .clickable(onClick = onResetInputs)
              .padding(horizontal = 9.dp, vertical = 5.dp)
              .testTag("calc_reset_button"),
            contentAlignment = Alignment.Center,
          ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
              Icon(imageVector = Icons.Default.RestartAlt, contentDescription = "Reset input", tint = TextSecondary, modifier = Modifier.size(14.dp))
              Text("Reset", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
            }
          }
        }

        // Harga Beli
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("Harga Beli ($quote)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            CalcMiniChip(
              label = "Ambil Harga Live",
              accent = Ema21Cyan,
              onClick = onFillBuyWithLivePrice,
              testTag = "calc_fill_buy_live_chip",
            )
          }
          CalcDecimalField(
            value = uiState.calculatorBuyPriceInput,
            onValueChange = onBuyPriceChange,
            placeholder = if (quote == "IDR") "Contoh: 1500000000" else "Contoh: 95000",
            suffix = quote,
            testTag = "calc_buy_price_input",
          )
        }

        // Harga Jual + Tukar Harga + Quick Target Chips
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text("Harga Jual ($quote)", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(7.dp))
                .background(ElevatedSurface)
                .border(1.dp, Ema21Cyan.copy(alpha = 0.55f), RoundedCornerShape(7.dp))
                .clickable {
                  val prevBuy = uiState.calculatorBuyPriceInput
                  val prevSell = uiState.calculatorSellPriceInput
                  onBuyPriceChange(prevSell)
                  onSellPriceChange(prevBuy)
                }
                .padding(horizontal = 9.dp, vertical = 5.dp)
                .testTag("calc_swap_prices_button"),
            ) {
              Icon(
                imageVector = Icons.Default.SwapVert,
                contentDescription = "Tukar Harga Beli & Jual",
                tint = Ema21Cyan,
                modifier = Modifier.size(15.dp),
              )
              Text(
                text = "Tukar Harga",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = Ema21Cyan,
              )
            }
          }
          CalcDecimalField(
            value = uiState.calculatorSellPriceInput,
            onValueChange = onSellPriceChange,
            placeholder = if (quote == "IDR") "Contoh: 1575000000" else "Contoh: 99750",
            suffix = quote,
            testTag = "calc_sell_price_input",
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            CalcMiniChip(
              label = "Impas (BEP)",
              accent = AmberSignal,
              onClick = onApplyBreakEvenPrice,
              modifier = Modifier.weight(1.2f),
              testTag = "calc_bep_chip",
            )
            CalcMiniChip(
              label = "+1%",
              accent = BullishEmerald,
              onClick = { onApplySellGainPct(1.0) },
              modifier = Modifier.weight(0.9f),
              testTag = "calc_gain_1_chip",
            )
            CalcMiniChip(
              label = "+2%",
              accent = BullishEmerald,
              onClick = { onApplySellGainPct(2.0) },
              modifier = Modifier.weight(0.9f),
              testTag = "calc_gain_2_chip",
            )
            CalcMiniChip(
              label = "+5%",
              accent = BullishEmerald,
              onClick = { onApplySellGainPct(5.0) },
              modifier = Modifier.weight(0.9f),
              testTag = "calc_gain_5_chip",
            )
          }
        }

        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

        // Modal Beli vs Jumlah Koin toggle + Input
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          CalculatorAmountMode.entries.forEach { mode ->
            val selected = uiState.calculatorAmountMode == mode
            val label = when (mode) {
              CalculatorAmountMode.CAPITAL -> "Modal Beli ($quote)"
              CalculatorAmountMode.COIN_QTY -> "Jumlah Koin ($baseCoin)"
            }
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) Ema21Cyan.copy(alpha = 0.16f) else ElevatedSurface)
                .border(1.dp, if (selected) Ema21Cyan else BorderSubtle, RoundedCornerShape(8.dp))
                .clickable { onSelectAmountMode(mode) }
                .padding(vertical = 7.dp)
                .testTag("calc_mode_${mode.name.lowercase()}"),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = if (selected) Ema21Cyan else TextSecondary,
              )
            }
          }
        }

        val amountSuffix = if (uiState.calculatorAmountMode == CalculatorAmountMode.CAPITAL) quote else baseCoin
        val amountPlaceholder = when {
          uiState.calculatorAmountMode == CalculatorAmountMode.COIN_QTY -> "Contoh: 0.5"
          quote == "IDR" -> "Contoh: 1000000"
          else -> "Contoh: 100"
        }
        CalcDecimalField(
          value = uiState.calculatorAmountInput,
          onValueChange = onAmountChange,
          placeholder = amountPlaceholder,
          suffix = amountSuffix,
          testTag = "calc_amount_input",
        )

        val presets = when {
          uiState.calculatorAmountMode == CalculatorAmountMode.COIN_QTY -> listOf("0.1" to "0.1 $baseCoin", "0.5" to "0.5 $baseCoin", "1" to "1 $baseCoin")
          quote == "IDR" -> listOf("1000000" to "Rp 1 Jt", "5000000" to "Rp 5 Jt", "10000000" to "Rp 10 Jt")
          else -> listOf("100" to "$100", "500" to "$500", "1000" to "$1,000")
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          presets.forEach { (raw, lbl) ->
            CalcMiniChip(
              label = lbl,
              accent = TextPrimary,
              onClick = { onApplyAmountPreset(raw) },
              modifier = Modifier.weight(1f),
            )
          }
        }

        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

        // Order Execution Type for Buy & Sell + Optional Custom Fee Override
        OrderTypeRow(
          title = "Tipe Order Beli",
          selected = uiState.calculatorBuyOrderType,
          takerPct = feeProfile.entryCostPct,
          makerPct = feeProfile.makerBuyCostPct,
          onSelect = onSelectBuyOrderType,
          tagPrefix = "calc_buy_type",
        )
        OrderTypeRow(
          title = "Tipe Order Jual",
          selected = uiState.calculatorSellOrderType,
          takerPct = feeProfile.exitCostPct,
          makerPct = feeProfile.makerSellCostPct,
          onSelect = onSelectSellOrderType,
          tagPrefix = "calc_sell_type",
        )

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "Simulasi Biaya Custom (%)",
            style = MaterialTheme.typography.labelMedium,
            color = TextSecondary,
          )
          Switch(
            checked = uiState.calculatorUseCustomFees,
            onCheckedChange = onToggleCustomFees,
            colors = SwitchDefaults.colors(
              checkedThumbColor = ObsidianBg,
              checkedTrackColor = AmberSignal,
            ),
            modifier = Modifier.testTag("calc_custom_fee_switch"),
          )
        }

        if (uiState.calculatorUseCustomFees) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text("Biaya Beli (%)", style = MaterialTheme.typography.labelSmall, color = TextMuted)
              CalcDecimalField(
                value = uiState.calculatorCustomBuyFeeInput,
                onValueChange = onCustomBuyFeeChange,
                placeholder = "0.2111",
                suffix = "%",
                testTag = "calc_custom_buy_fee_input",
              )
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
              Text("Biaya Jual (%)", style = MaterialTheme.typography.labelSmall, color = TextMuted)
              CalcDecimalField(
                value = uiState.calculatorCustomSellFeeInput,
                onValueChange = onCustomSellFeeChange,
                placeholder = "0.4211",
                suffix = "%",
                testTag = "calc_custom_sell_fee_input",
              )
            }
          }
        }
      }
    }

    // 3. Result Card
    item {
      if (result != null) {
        CalculationResultCard(
          result = result,
          feeProfile = feeProfile,
          buyOrderType = uiState.calculatorBuyOrderType,
          sellOrderType = uiState.calculatorSellOrderType,
          isCustomFee = uiState.calculatorUseCustomFees,
        )
      } else {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(CardSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
            .padding(14.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = "Masukkan Harga Beli & Harga Jual",
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary,
          )
          Text(
            text = "Begitu harga beli dan harga jual terisi, hasil keuntungan bersih (baik dalam % maupun nilai $quote sebenarnya setelah biaya) akan langsung muncul di sini.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          if (breakEvenPreview != null) {
            Text(
              text = "Info Cepat: Dengan harga beli Anda sekarang, harga minimal impas (BEP) agar tidak rugi biaya adalah ${CurrencyFormatter.formatPrice(breakEvenPreview, quote)}.",
              style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
              color = AmberSignal,
            )
          }
        }
      }
    }
    }

    item {
      HistoricalBacktestSimulatorCard(
        exchange = exchange,
        pair = pair,
        report = uiState.backtestSimulationReport,
        isRunning = uiState.isRunningBacktest,
        onRunBacktest = onRunHistoricalBacktest,
      )
    }
  }
}

@Composable
private fun CalculationResultCard(
  result: TradeProfitCalculation,
  feeProfile: ExchangeFeeProfile,
  buyOrderType: CalculatorOrderType,
  sellOrderType: CalculatorOrderType,
  isCustomFee: Boolean,
) {
  val quote = result.quoteCurrency
  val isAlmostZero = abs(result.netProfitPct) < 0.005
  val isProfit = result.netProfitValue >= 0.0

  val statusColor = when {
    isAlmostZero -> AmberSignal
    isProfit -> BullishEmerald
    else -> BearishRose
  }
  val statusBg = when {
    isAlmostZero -> AmberSignalSoft
    isProfit -> BullishEmeraldSoft
    else -> BearishRoseSoft
  }
  val statusLabel = when {
    isAlmostZero -> "IMPAS (BREAK-EVEN)"
    isProfit -> "PROFIT BERSIH"
    else -> "RUGI SETELAH BIAYA"
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.5.dp, statusColor, RoundedCornerShape(14.dp))
      .padding(13.dp)
      .testTag("calc_result_card"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Hasil Keuntungan Sebenarnya",
        style = MaterialTheme.typography.titleSmall,
        color = TextPrimary,
      )
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(statusBg)
          .border(1.dp, statusColor, RoundedCornerShape(6.dp))
          .padding(horizontal = 8.dp, vertical = 3.dp),
      ) {
        Text(
          text = statusLabel,
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = statusColor,
        )
      }
    }

    // Hero Net Value + Net Percent
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(statusBg)
        .border(1.dp, statusColor.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
        .padding(12.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Keuntungan Bersih (Setelah Biaya)",
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary,
        )
        Text(
          text = CurrencyFormatter.formatSignedMoney(result.netProfitValue, quote),
          style = MonoTabularStyle.copy(fontSize = 21.sp, fontWeight = FontWeight.ExtraBold),
          color = statusColor, softWrap = true,
          modifier = Modifier.testTag("calc_net_value_text"),
        )
        Text(
          text = "Kotor sblm biaya: ${CurrencyFormatter.formatSignedMoney(result.grossProfitValue, quote)} (${CurrencyFormatter.formatSignedPercent(result.grossProfitPct)})",
          style = MonoTabularStyle.copy(fontSize = 11.sp),
          color = TextSecondary,
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text("Persen Net", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(
          text = CurrencyFormatter.formatSignedPercent(result.netProfitPct),
          style = MonoTabularStyle.copy(fontSize = 20.sp, fontWeight = FontWeight.ExtraBold),
          color = statusColor,
          modifier = Modifier.testTag("calc_net_pct_text"),
        )
      }
    }

    if (result.grossProfitValue > 0.0 && result.netProfitValue < 0.0) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .background(BearishRoseSoft)
          .border(1.dp, BearishRose.copy(alpha = 0.7f), RoundedCornerShape(8.dp))
          .padding(horizontal = 10.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(imageVector = Icons.Default.Bolt, contentDescription = null, tint = BearishRose, modifier = Modifier.size(16.dp))
        Text(
          text = "Waspada: Harga jual lebih tinggi (+${CurrencyFormatter.formatDecimal(result.grossProfitPct, 2)}%), tapi belum cukup menutup total biaya beli + jual (${CurrencyFormatter.formatFeePercent(result.totalFeesAndTaxPct)}%).",
          style = MaterialTheme.typography.labelSmall,
          color = TextPrimary,
        )
      }
    }

    // 3 Key Summary Boxes
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
      SummaryMiniBox(
        label = "Total Biaya",
        value = "-${CurrencyFormatter.formatPrice(result.totalFeesAndTaxAmount, quote)}",
        sub = "${CurrencyFormatter.formatFeePercent(result.totalFeesAndTaxPct)}%",
        accent = BearishRose,
        modifier = Modifier.weight(1f),
      )
      SummaryMiniBox(
        label = "Hasil Jual Net",
        value = CurrencyFormatter.formatPrice(result.netSellProceeds, quote),
        sub = "${CurrencyFormatter.formatCoinQty(result.coinQuantity)} ${result.baseCoin}",
        accent = Ema21Cyan,
        modifier = Modifier.weight(1f),
      )
      SummaryMiniBox(
        label = "Impas (BEP)",
        value = CurrencyFormatter.formatPrice(result.breakEvenSellPrice, quote),
        sub = "+${CurrencyFormatter.formatDecimal(result.breakEvenGainPct, 2)}%",
        accent = AmberSignal,
        modifier = Modifier.weight(1f),
      )
    }

    HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

    // Detailed Breakdown
    Text("Rincian Biaya & Transaksi", style = MaterialTheme.typography.titleSmall, color = TextPrimary)
    CalcBreakdownRow("Modal Beli Awal", CurrencyFormatter.formatPrice(result.grossBuyCapital, quote))
    CalcBreakdownRow(
      "Biaya Beli (${buyOrderType.name} • ${CurrencyFormatter.formatFeePercent(result.buyFeeAndTaxPct)}%)",
      "-${CurrencyFormatter.formatPrice(result.buyFeeAndTaxAmount, quote)}",
      valueColor = AmberSignal,
    )
    CalcBreakdownRow(
      "Dana Bersih Jadi Koin",
      "${CurrencyFormatter.formatPrice(result.netBuyForCoin, quote)} (${CurrencyFormatter.formatCoinQty(result.coinQuantity)} ${result.baseCoin})",
    )
    CalcBreakdownRow("Nilai Jual Kotor (${CurrencyFormatter.formatPrice(result.sellPrice, quote)})", CurrencyFormatter.formatPrice(result.grossSellValue, quote))
    CalcBreakdownRow(
      "Biaya & Pajak Jual (${sellOrderType.name} • ${CurrencyFormatter.formatFeePercent(result.sellFeeAndTaxPct)}%)",
      "-${CurrencyFormatter.formatPrice(result.sellFeeAndTaxAmount, quote)}",
      valueColor = BearishRose,
    )
    CalcBreakdownRow(
      "Total Potongan Biaya & Pajak",
      "-${CurrencyFormatter.formatPrice(result.totalFeesAndTaxAmount, quote)} (${CurrencyFormatter.formatFeePercent(result.totalFeesAndTaxPct)}%)",
      valueColor = BearishRose,
    )
    CalcBreakdownRow(
      "Dana Diterima Bersih",
      CurrencyFormatter.formatPrice(result.netSellProceeds, quote),
      valueColor = Ema21Cyan,
    )

    if (!isCustomFee) {
      val buySvcPct = if (buyOrderType == CalculatorOrderType.MAKER) feeProfile.makerBuyServiceFeePct else feeProfile.buyServiceFeePct
      val sellSvcPct = if (sellOrderType == CalculatorOrderType.MAKER) feeProfile.makerSellServiceFeePct else feeProfile.sellServiceFeePct
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(9.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
          .padding(horizontal = 10.dp, vertical = 8.dp)
          .testTag("calc_fee_component_breakdown"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Text(
          text = "Komponen Tarif (${feeProfile.exchange.displayName})",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        CalcBreakdownRow(
          "Beli: Service ${CurrencyFormatter.formatFeePercent(buySvcPct)}% • Bursa ${CurrencyFormatter.formatFeePercent(feeProfile.buyBourseFeePct)}%",
          "PPN ${CurrencyFormatter.formatFeePercent(feeProfile.buyTaxPct)}%",
        )
        CalcBreakdownRow(
          "Jual: Service ${CurrencyFormatter.formatFeePercent(sellSvcPct)}% • Bursa ${CurrencyFormatter.formatFeePercent(feeProfile.sellBourseFeePct)}%",
          "PPh ${CurrencyFormatter.formatFeePercent(feeProfile.sellTaxPct)}%",
        )
      }
    }

    if (!isCustomFee && result.makerFeeSavings > 0.0001) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(9.dp))
          .background(ElevatedSurface)
          .border(1.dp, Ema21Cyan.copy(alpha = 0.6f), RoundedCornerShape(9.dp))
          .padding(horizontal = 10.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
            text = "Jika Pakai Order Limit (Maker + Maker)",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
          Text(
            text = "Total fee Maker ${CurrencyFormatter.formatFeePercent(feeProfile.makerRoundTripPct)}% · Hemat ${CurrencyFormatter.formatPrice(result.makerFeeSavings, quote)}",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }
        Text(
          text = "${CurrencyFormatter.formatSignedMoney(result.makerComparisonNetProfitValue, quote)} (${CurrencyFormatter.formatSignedPercent(result.makerComparisonNetProfitPct)})",
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
          color = if (result.makerComparisonNetProfitValue >= 0.0) BullishEmerald else BearishRose,
        )
      }
    }

    val shareContext = LocalContext.current
    OutlinedButton(
      onClick = {
        val shareBody = buildString {
          appendLine("QuantPulse • Simulasi Profit ${feeProfile.exchange.displayName} (${result.baseCoin}/$quote)")
          appendLine("Harga Beli: ${CurrencyFormatter.formatPrice(result.buyPrice, quote)} (${buyOrderType.name})")
          appendLine("Harga Jual: ${CurrencyFormatter.formatPrice(result.sellPrice, quote)} (${sellOrderType.name})")
          appendLine("Modal: ${CurrencyFormatter.formatPrice(result.grossBuyCapital, quote)}")
          appendLine("Net Profit: ${CurrencyFormatter.formatSignedMoney(result.netProfitValue, quote)} (${CurrencyFormatter.formatSignedPercent(result.netProfitPct)})")
          appendLine("Total Biaya & Pajak: -${CurrencyFormatter.formatPrice(result.totalFeesAndTaxAmount, quote)} (${CurrencyFormatter.formatFeePercent(result.totalFeesAndTaxPct)}%)")
          append("Impas (BEP): ${CurrencyFormatter.formatPrice(result.breakEvenSellPrice, quote)} (+${CurrencyFormatter.formatDecimal(result.breakEvenGainPct, 2)}%)")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
          type = "text/plain"
          putExtra(Intent.EXTRA_SUBJECT, "Hasil Kalkulasi QuantPulse (${result.baseCoin}/$quote)")
          putExtra(Intent.EXTRA_TEXT, shareBody)
        }
        runCatching {
          shareContext.startActivity(Intent.createChooser(intent, "Bagikan Hasil Kalkulasi"))
        }
      },
      border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.7f)),
      shape = RoundedCornerShape(10.dp),
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("calc_share_result_button"),
    ) {
      Icon(
        imageVector = Icons.Default.Share,
        contentDescription = "Bagikan Hasil Kalkulasi",
        tint = Ema21Cyan,
        modifier = Modifier.size(16.dp),
      )
      Spacer(modifier = Modifier.width(6.dp))
      Text(
        text = "Bagikan Hasil",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = Ema21Cyan,
      )
    }
  }
}

@Composable
private fun OrderTypeRow(
  title: String,
  selected: CalculatorOrderType,
  takerPct: Double,
  makerPct: Double,
  onSelect: (CalculatorOrderType) -> Unit,
  tagPrefix: String,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(title, style = MaterialTheme.typography.labelMedium, color = TextSecondary, modifier = Modifier.weight(0.9f))
    Row(modifier = Modifier.weight(1.4f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
      listOf(
        CalculatorOrderType.TAKER to "Taker ${CurrencyFormatter.formatFeePercent(takerPct)}%",
        CalculatorOrderType.MAKER to "Maker ${CurrencyFormatter.formatFeePercent(makerPct)}%",
      ).forEach { (type, lbl) ->
        val active = selected == type
        Box(
          modifier = Modifier
            .weight(1f)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(7.dp))
            .background(if (active) BullishEmeraldSoft else ElevatedSurface)
            .border(1.dp, if (active) BullishEmerald else BorderSubtle, RoundedCornerShape(7.dp))
            .clickable { onSelect(type) }
            .padding(horizontal = 6.dp, vertical = 6.dp)
            .testTag("${tagPrefix}_${type.name.lowercase()}"),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = lbl,
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (active) BullishEmerald else TextSecondary, softWrap = true,
          )
        }
      }
    }
  }
}

@Composable
private fun CalcDecimalField(
  value: String,
  onValueChange: (String) -> Unit,
  placeholder: String,
  suffix: String,
  testTag: String,
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    textStyle = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary),
    placeholder = { Text(placeholder, style = MaterialTheme.typography.bodySmall, color = TextMuted) },
    suffix = { Text(suffix, style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold), color = TextMuted) },
    trailingIcon = {
      if (value.isNotEmpty()) {
        IconButton(onClick = { onValueChange("") }) {
          Icon(imageVector = Icons.Default.Close, contentDescription = "Hapus", tint = TextSecondary)
        }
      }
    },
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = Ema21Cyan,
      unfocusedBorderColor = BorderSubtle,
      focusedContainerColor = ElevatedSurface,
      unfocusedContainerColor = ElevatedSurface,
      cursorColor = Ema21Cyan,
    ),
    modifier = Modifier
      .fillMaxWidth()
      .testTag(testTag),
  )
}

@Composable
private fun CalcMiniChip(
  label: String,
  accent: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  testTag: String? = null,
) {
  Box(
    modifier = modifier
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(7.dp))
      .background(ElevatedSurface)
      .border(1.dp, accent.copy(alpha = 0.55f), RoundedCornerShape(7.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 6.dp)
      .let { if (testTag != null) it.testTag(testTag) else it },
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = accent, softWrap = true,
    )
  }
}

@Composable
private fun SummaryMiniBox(
  label: String,
  value: String,
  sub: String,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
      .padding(8.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(text = label, style = MaterialTheme.typography.labelSmall, color = TextMuted, softWrap = true)
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
      color = accent, softWrap = true,
    )
    Text(
      text = sub,
      style = MonoTabularStyle.copy(fontSize = 11.sp),
      color = TextSecondary, softWrap = true,
    )
  }
}

@Composable
private fun CalcBreakdownRow(
  label: String,
  value: String,
  valueColor: Color = TextPrimary,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
      modifier = Modifier.weight(1f).padding(end = 8.dp),
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
      color = valueColor,
    )
  }
}

@Composable
private fun HistoricalBacktestSimulatorCard(
  exchange: Exchange,
  pair: String,
  report: BacktestSimulationReport?,
  isRunning: Boolean,
  onRunBacktest: () -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, Ema21Cyan.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("historical_backtest_simulator_card"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ShowChart,
          contentDescription = "Simulator Backtest Walk-Forward",
          tint = Ema21Cyan,
          modifier = Modifier.size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Simulator Backtest Historis (Walk-Forward)",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Uji ${exchange.displayName} • $pair memakai candle tertutup tanpa look-ahead + Floor Net Profit +0.80%",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }
      }
    }

    Button(
      onClick = onRunBacktest,
      enabled = !isRunning,
      colors = ButtonDefaults.buttonColors(
        containerColor = Ema21Cyan,
        contentColor = ObsidianBg,
      ),
      shape = RoundedCornerShape(10.dp),
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("run_backtest_button"),
    ) {
      if (isRunning) {
        CircularProgressIndicator(
          color = ObsidianBg,
          strokeWidth = 2.dp,
          modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = "Menjalankan Walk-Forward Backtest...",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        )
      } else {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.ShowChart,
          contentDescription = null,
          modifier = Modifier.size(17.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = "Jalankan Simulasi Backtest ($pair)",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        )
      }
    }

    if (report != null) {
      val quote = report.quoteCurrency
      val profitColor = if (report.totalNetProfitValue >= 0.0) BullishEmerald else BearishRose
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(10.dp)
          .testTag("backtest_report_results"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = "${report.pair} (${report.timeframeLabel} • ${report.candlesEvaluated} Closed Candles)",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(5.dp))
              .background(if (report.usedLiveExchangeData) BullishEmeraldSoft else AmberSignalSoft)
              .padding(horizontal = 6.dp, vertical = 2.dp),
          ) {
            Text(
              text = if (report.usedLiveExchangeData) "LIVE OHLCV" else "CACHED OHLCV",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = if (report.usedLiveExchangeData) BullishEmerald else AmberSignal,
            )
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
          SummaryMiniBox(
            label = "Net Profit",
            value = CurrencyFormatter.formatSignedMoney(report.totalNetProfitValue, quote),
            sub = CurrencyFormatter.formatSignedPercent(report.totalNetProfitPct),
            accent = profitColor,
            modifier = Modifier.weight(1f),
          )
          SummaryMiniBox(
            label = "Win Rate Exit",
            value = "${CurrencyFormatter.formatDecimal(report.winRateRiilPct, 1)}%",
            sub = "${report.winningTrades}/${report.totalTradesExecuted} Trade",
            accent = if (report.winRateRiilPct >= 60.0) BullishEmerald else Ema21Cyan,
            modifier = Modifier.weight(1f),
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
          SummaryMiniBox(
            label = "Max Floating DD",
            value = "-${CurrencyFormatter.formatDecimal(report.maxFloatingDrawdownPct, 2)}%",
            sub = "Selama hold",
            accent = BearishRose,
            modifier = Modifier.weight(1f),
          )
          SummaryMiniBox(
            label = "Max Recovery Hold",
            value = report.maxRecoveryHoldDurationLabel,
            sub = "${report.maxRecoveryHoldCandles} candle",
            accent = Ema21Cyan,
            modifier = Modifier.weight(1f),
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
          SummaryMiniBox(
            label = "Traps Avoided",
            value = "${report.trapsAvoidedCount}x",
            sub = "Anti-Top/Trap",
            accent = AmberSignal,
            modifier = Modifier.weight(1f),
          )
          SummaryMiniBox(
            label = "Cost Rejected",
            value = "${report.costRejectedCount}x",
            sub = "Net < 1,10%",
            accent = BearishRose,
            modifier = Modifier.weight(1f),
          )
          SummaryMiniBox(
            label = "Posisi Gantung",
            value = "${report.danglingPositionsCount}x",
            sub = "Mark-to-market",
            accent = Ema21Cyan,
            modifier = Modifier.weight(1f),
          )
        }

        Text(
          text = report.summaryNote,
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        Text(
          text = "Bias win-rate: hanya trade yang ditutup yang dihitung. NO_LOSS_SELL menahan posisi rugi, jadi angka win-rate cenderung tinggi.",
          style = MaterialTheme.typography.labelSmall,
          color = AmberSignal,
          softWrap = true,
        )
      }
    }
  }
}
