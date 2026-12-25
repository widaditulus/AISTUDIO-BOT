package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.Exchange
import com.example.model.MarketMakerBuyZone
import com.example.model.MarketMakerSellTarget
import com.example.model.MarketMakerSide
import com.example.model.MarketMakerSpotPlan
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
import com.example.util.CurrencyFormatter

@Composable
fun MarketMakerSpotCard(
  exchange: Exchange,
  symbol: String,
  livePrice: Double,
  plan: MarketMakerSpotPlan,
  selectedSide: MarketMakerSide?,
  entryPriceInput: String,
  onSelectSide: (MarketMakerSide) -> Unit,
  onEntryPriceInputChange: (String) -> Unit,
  onUseBuyPriceForSell: (Double) -> Unit,
  modifier: Modifier = Modifier,
  embedded: Boolean = false,
  isLiveMode: Boolean = false,
  makerGateEnabled: Boolean = true,
  pendingBuyByLevel: Map<Int, com.example.model.PendingOrder> = emptyMap(),
  duplicateLevels: Set<Int> = emptySet(),
  onPlaceAntriBuy: (Int, Double, Double) -> Unit = { _, _, _ -> },
  onCancelAntriBuy: (String) -> Unit = {},
) {
  val quote = exchange.quoteCurrencyForPair(symbol)
  val isBuySelected = selectedSide == MarketMakerSide.BUY
  val isSellSelected = selectedSide == MarketMakerSide.SELL

  val containerModifier = if (embedded) {
    modifier.fillMaxWidth()
  } else {
    modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp)
  }

  Column(
    modifier = containerModifier,
    verticalArrangement = Arrangement.spacedBy(9.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          imageVector = Icons.Default.SwapHoriz,
          contentDescription = null,
          tint = Ema21Cyan,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Spot Manual (Market Maker)",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary, softWrap = true,
        )
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(ElevatedSurface)
          .border(1.dp, Ema21Cyan, RoundedCornerShape(6.dp))
          .padding(horizontal = 7.dp, vertical = 3.dp),
      ) {
        Text(
          text = "Maker ${CurrencyFormatter.formatFeePercent(plan.makerRoundTripPct)}%",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Button(
        onClick = { onSelectSide(MarketMakerSide.BUY) },
        colors = ButtonDefaults.buttonColors(
          containerColor = if (isBuySelected) BullishEmerald else BullishEmeraldSoft,
          contentColor = if (isBuySelected) ObsidianBg else BullishEmerald,
        ),
        border = androidx.compose.foundation.BorderStroke(
          width = if (isBuySelected) 1.5.dp else 1.dp,
          color = BullishEmerald,
        ),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .testTag("mm_buy_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.TrendingUp,
          contentDescription = null,
          modifier = Modifier.size(17.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = "Beli (Maker)",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          maxLines = 1,
        )
      }

      Button(
        onClick = { onSelectSide(MarketMakerSide.SELL) },
        colors = ButtonDefaults.buttonColors(
          containerColor = if (isSellSelected) BearishRose else BearishRoseSoft,
          contentColor = if (isSellSelected) ObsidianBg else BearishRose,
        ),
        border = androidx.compose.foundation.BorderStroke(
          width = if (isSellSelected) 1.5.dp else 1.dp,
          color = BearishRose,
        ),
        shape = RoundedCornerShape(10.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .testTag("mm_sell_button"),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.TrendingDown,
          contentDescription = null,
          modifier = Modifier.size(17.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = "Jual (Maker)",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          maxLines = 1,
        )
      }
    }

    if (selectedSide == null) {
      Text(
        text = "Pilih Beli (Maker) untuk angka antri beli limit ideal, atau Jual (Maker) untuk menghitung target harga jual ideal koin yang sudah terbeli.",
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    }

    AnimatedVisibility(
      visible = isBuySelected,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      MarketMakerBuyGuidePanel(
        exchange = exchange,
        symbol = symbol,
        quoteCurrency = quote,
        livePrice = livePrice,
        plan = plan,
        isLiveMode = isLiveMode,
        makerGateEnabled = makerGateEnabled,
        pendingBuyByLevel = pendingBuyByLevel,
        duplicateLevels = duplicateLevels,
        onPlaceAntriBuy = onPlaceAntriBuy,
        onCancelAntriBuy = onCancelAntriBuy,
        onUseBuyPriceForSell = onUseBuyPriceForSell,
      )
    }

    AnimatedVisibility(
      visible = isSellSelected,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      MarketMakerSellGuidePanel(
        exchange = exchange,
        symbol = symbol,
        quoteCurrency = quote,
        livePrice = livePrice,
        plan = plan,
        entryPriceInput = entryPriceInput,
        onEntryPriceInputChange = onEntryPriceInputChange,
      )
    }
  }
}

@Composable
private fun MarketMakerBuyGuidePanel(
  exchange: Exchange,
  symbol: String,
  quoteCurrency: String,
  livePrice: Double,
  plan: MarketMakerSpotPlan,
  isLiveMode: Boolean,
  makerGateEnabled: Boolean,
  pendingBuyByLevel: Map<Int, com.example.model.PendingOrder>,
  duplicateLevels: Set<Int>,
  onPlaceAntriBuy: (Int, Double, Double) -> Unit,
  onCancelAntriBuy: (String) -> Unit,
  onUseBuyPriceForSell: (Double) -> Unit,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("mm_buy_panel"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(BullishEmeraldSoft)
        .border(1.dp, BullishEmerald, RoundedCornerShape(9.dp))
        .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
      Text(
        text = plan.buySummaryNote,
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
        color = TextPrimary,
      )
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(8.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
        .padding(horizontal = 10.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Harga Live $symbol",
        style = MaterialTheme.typography.labelMedium,
        color = TextSecondary,
      )
      Text(
        text = "${CurrencyFormatter.formatPrice(livePrice, quoteCurrency)} · Fee Beli ${CurrencyFormatter.formatFeePercent(plan.makerBuyCostPct)}%",
        style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
        color = Ema21Cyan,
      )
    }

    plan.buyZones.forEachIndexed { idx, zone ->
      BuyZoneRowCard(
        index = idx,
        zone = zone,
        quoteCurrency = quoteCurrency,
        isLiveMode = isLiveMode,
        makerGateEnabled = makerGateEnabled,
        pendingBuy = pendingBuyByLevel[idx],
        isDuplicateLevel = idx in duplicateLevels,
        onPlaceAntriBuy = { onPlaceAntriBuy(idx, zone.price, zone.allocationPct.toDouble()) },
        onCancelAntriBuy = onCancelAntriBuy,
        onUseBuyPriceForSell = { onUseBuyPriceForSell(zone.price) },
      )
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(BearishRoseSoft)
        .border(1.dp, BearishRose, RoundedCornerShape(9.dp))
        .padding(horizontal = 10.dp, vertical = 7.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        Text(
          text = "Batas Pengaman / Cut-Loss Spot",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = BearishRose,
        )
        Text(
          text = "Invalidasi jika candle 1H tutup di bawah support",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
        )
      }
      Text(
        text = CurrencyFormatter.formatPrice(plan.invalidationStopPrice, quoteCurrency),
        style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
    }
  }
}

@Composable
private fun BuyZoneRowCard(
  index: Int,
  zone: MarketMakerBuyZone,
  quoteCurrency: String,
  isLiveMode: Boolean,
  makerGateEnabled: Boolean,
  pendingBuy: com.example.model.PendingOrder?,
  isDuplicateLevel: Boolean,
  onPlaceAntriBuy: () -> Unit,
  onCancelAntriBuy: (String) -> Unit,
  onUseBuyPriceForSell: () -> Unit,
) {
  val accent = when (index) {
    0 -> BullishEmerald
    1 -> Ema21Cyan
    else -> AmberSignal
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedSurface)
      .border(1.dp, accent.copy(alpha = 0.75f), RoundedCornerShape(10.dp))
      .padding(10.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = zone.label,
        style = MaterialTheme.typography.titleSmall,
        color = accent,
        modifier = Modifier.weight(1f).padding(end = 6.dp),
      )
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(5.dp))
          .background(CardSurface)
          .border(1.dp, accent, RoundedCornerShape(5.dp))
          .padding(horizontal = 6.dp, vertical = 2.dp),
      ) {
        Text(
          text = "Modal ${zone.allocationPct}%",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = accent,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = CurrencyFormatter.formatPrice(zone.price, quoteCurrency),
        style = MonoTabularStyle.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      Text(
        text = "-${CurrencyFormatter.formatDecimal(zone.discountFromLivePct, 2)}% dr harga live",
        style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
        color = TextSecondary,
      )
    }

    Text(
      text = "${zone.subtitle} • ${zone.reason}",
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )

    val levelUi = AntriBuyUiMapper.forLevel(index, pendingBuy, isLiveMode, quoteCurrency, makerGateEnabled)
    if (levelUi.isPending && isDuplicateLevel) {
      Text(
        text = "⚠ Ada order lain di level ini; keduanya tetap mereservasi saldo.",
        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
        color = AmberSignal,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (levelUi.isPending) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(7.dp))
          .background(AmberSignalSoft)
          .border(1.dp, AmberSignal.copy(alpha = 0.8f), RoundedCornerShape(7.dp))
          .padding(horizontal = 9.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = levelUi.primaryLabel,
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
          color = AmberSignal,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f).padding(end = 6.dp),
        )
        Box(
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(6.dp))
            .border(1.dp, BearishRose, RoundedCornerShape(6.dp))
            .clickable { levelUi.pendingClientOrderId?.let(onCancelAntriBuy) }
            .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
          Text(
            text = levelUi.cancelLabel ?: "Batalkan",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = BearishRose,
          )
        }
      }
    } else {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(7.dp))
          .background(BullishEmerald.copy(alpha = 0.14f))
          .border(1.dp, BullishEmerald.copy(alpha = 0.9f), RoundedCornerShape(7.dp))
          .clickable(enabled = levelUi.placementEnabled, onClick = onPlaceAntriBuy)
          .padding(horizontal = 9.dp, vertical = 6.dp),
      ) {
        Text(
          text = levelUi.primaryLabel,
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = BullishEmerald,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .clip(RoundedCornerShape(7.dp))
        .background(CardSurface)
        .border(1.dp, BorderHighlight, RoundedCornerShape(7.dp))
        .clickable(onClick = onUseBuyPriceForSell)
        .padding(horizontal = 9.dp, vertical = 6.dp)
        .testTag("mm_use_buy_zone_$index"),
    ) {
      Text(
        text = "Sudah beli di angka ini? Hitung Target Jual →",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = Ema21Cyan,
      )
    }
  }
}

@Composable
private fun MarketMakerSellGuidePanel(
  exchange: Exchange,
  symbol: String,
  quoteCurrency: String,
  livePrice: Double,
  plan: MarketMakerSpotPlan,
  entryPriceInput: String,
  onEntryPriceInputChange: (String) -> Unit,
) {
  val entryPrice = plan.defaultSellReferencePrice.coerceAtLeast(1e-9)
  val buyCost = (plan.makerBuyCostPct / 100.0).coerceIn(0.0, 0.25)
  val sellCost = (plan.makerSellCostPct / 100.0).coerceIn(0.0, 0.25)
  val liveNetPct = (((livePrice / entryPrice) * (1.0 - buyCost) * (1.0 - sellCost)) - 1.0) * 100.0
  val isLiveAboveBep = livePrice >= plan.breakEvenSellPrice
  val isLiveAboveEntry = livePrice >= entryPrice
  val statusColor = when {
    isLiveAboveBep -> BullishEmerald
    isLiveAboveEntry -> AmberSignal
    else -> BearishRose
  }
  val statusBg = when {
    isLiveAboveBep -> BullishEmeraldSoft
    isLiveAboveEntry -> AmberSignalSoft
    else -> BearishRoseSoft
  }
  val statusLabel = when {
    isLiveAboveBep -> "SUDAH PROFIT BERSIH ${CurrencyFormatter.formatSignedPercent(liveNetPct)}"
    isLiveAboveEntry -> "BELUM IMPAS FEE (${CurrencyFormatter.formatSignedPercent(liveNetPct)} net)"
    else -> "FLOATING MINUS ${CurrencyFormatter.formatSignedPercent(liveNetPct)}"
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .testTag("mm_sell_panel"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

    // Manual Bought Price Input Section
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderHighlight, RoundedCornerShape(10.dp))
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Harga Beli Koin Anda ($symbol)",
          style = MaterialTheme.typography.titleSmall,
          color = TextPrimary,
        )
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(statusBg)
            .border(1.dp, statusColor, RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            text = statusLabel,
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = statusColor,
          )
        }
      }

      OutlinedTextField(
        value = entryPriceInput,
        onValueChange = onEntryPriceInputChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        textStyle = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold, color = TextPrimary),
        placeholder = {
          Text(
            text = "Harga Live: ${CurrencyFormatter.formatPrice(livePrice, quoteCurrency)}",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
          )
        },
        trailingIcon = {
          if (entryPriceInput.isNotEmpty()) {
            IconButton(onClick = { onEntryPriceInputChange("") }) {
              Icon(imageVector = Icons.Default.Close, contentDescription = "Reset harga beli", tint = TextSecondary)
            }
          }
        },
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = Ema21Cyan,
          unfocusedBorderColor = BorderSubtle,
          focusedContainerColor = CardSurface,
          unfocusedContainerColor = CardSurface,
          cursorColor = Ema21Cyan,
        ),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("mm_entry_price_input"),
      )

      // Quick-fill chips from Live or Buy recommendations
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        QuickPriceChip(
          label = "Harga Live",
          onClick = { onEntryPriceInputChange("") },
          modifier = Modifier.weight(1f).testTag("mm_fill_live_button"),
        )
        plan.buyZones.getOrNull(0)?.let { buy1 ->
          QuickPriceChip(
            label = "Beli Ideal 1",
            onClick = { onEntryPriceInputChange(formatEditablePlain(buy1.price, quoteCurrency)) },
            modifier = Modifier.weight(1f).testTag("mm_fill_buy1_button"),
          )
        }
        plan.buyZones.getOrNull(1)?.let { buy2 ->
          QuickPriceChip(
            label = "Beli Ideal 2",
            onClick = { onEntryPriceInputChange(formatEditablePlain(buy2.price, quoteCurrency)) },
            modifier = Modifier.weight(1f).testTag("mm_fill_buy2_button"),
          )
        }
      }

      Text(
        text = "Acuan Perhitungan: ${CurrencyFormatter.formatPrice(entryPrice, quoteCurrency)} (${if (entryPriceInput.isBlank()) "Harga Pasar Sekarang" else "Harga Beli Manual Anda"})",
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
      )
    }

    // Break-Even Price Banner
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(AmberSignalSoft)
        .border(1.dp, AmberSignal, RoundedCornerShape(9.dp))
        .padding(horizontal = 10.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        Text(
          text = "Harga Minimal Impas (Break-Even)",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = AmberSignal,
        )
        Text(
          text = "Tutup Fee Maker + Pajak ${exchange.displayName} (${CurrencyFormatter.formatFeePercent(plan.makerRoundTripPct)}%)",
          style = MaterialTheme.typography.labelSmall,
          color = TextPrimary,
        )
      }
      Text(
        text = CurrencyFormatter.formatPrice(plan.breakEvenSellPrice, quoteCurrency),
        style = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
    }

    Box(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
        .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
      Text(
        text = plan.sellSummaryNote,
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
      )
    }

    plan.sellTargets.forEachIndexed { idx, target ->
      SellTargetRowCard(
        index = idx,
        target = target,
        quoteCurrency = quoteCurrency,
      )
    }
  }
}

@Composable
private fun QuickPriceChip(
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(7.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(7.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 6.dp, vertical = 6.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
      color = Ema21Cyan, softWrap = true,
    )
  }
}

@Composable
private fun SellTargetRowCard(
  index: Int,
  target: MarketMakerSellTarget,
  quoteCurrency: String,
) {
  val accent: Color = when (index) {
    0 -> Ema21Cyan
    1 -> BullishEmerald
    else -> AmberSignal
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedSurface)
      .border(1.dp, accent.copy(alpha = 0.75f), RoundedCornerShape(10.dp))
      .padding(10.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = target.label,
        style = MaterialTheme.typography.titleSmall,
        color = accent,
        modifier = Modifier.weight(1f).padding(end = 6.dp),
      )
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(5.dp))
          .background(CardSurface)
          .border(1.dp, accent, RoundedCornerShape(5.dp))
          .padding(horizontal = 6.dp, vertical = 2.dp),
      ) {
        Text(
          text = "Jual ${target.allocationPct}% Koin",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = accent,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = CurrencyFormatter.formatPrice(target.price, quoteCurrency),
        style = MonoTabularStyle.copy(fontSize = 15.5.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      Text(
        text = "+${CurrencyFormatter.formatDecimal(target.grossGainPct, 2)}% (Net +${CurrencyFormatter.formatDecimal(target.netProfitPct, 2)}%)",
        style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
        color = BullishEmerald,
      )
    }

    Text(
      text = "${target.subtitle} • ${target.reason}",
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )
  }
}

private fun formatEditablePlain(price: Double, quoteCurrency: String): String {
  val absVal = kotlin.math.abs(price)
  if (quoteCurrency.equals("IDR", ignoreCase = true) && absVal >= 1000.0) {
    return String.format(java.util.Locale.US, "%.0f", price)
  }
  val decimals = when {
    absVal < 0.01 -> 8
    absVal < 1.0 -> 5
    absVal < 100.0 -> 4
    else -> 2
  }
  return String.format(java.util.Locale.US, "%.${decimals}f", price)
}
