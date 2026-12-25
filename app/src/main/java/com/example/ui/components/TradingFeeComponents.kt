package com.example.ui.components

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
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

/**
 * Default startup fee overview card displaying up-to-date Buy & Sell trading fees
 * (All-In Taker & Maker, plus Service + Tax + Bourse breakdown for Indodax PRO Mode)
 * and a dedicated per-exchange Edit button.
 */
@Composable
fun TradingFeeOverviewCard(
  exchange: Exchange,
  pair: String,
  feeProfile: ExchangeFeeProfile,
  isSyncingFees: Boolean,
  onOpenFeeEditor: () -> Unit,
  onSyncFeesNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val quote = exchange.quoteCurrencyForPair(pair)
  val marketTag = when (exchange) {
    Exchange.INDODAX -> if (quote == "USDT") "PRO • USDT Market" else "PRO • IDR Market"
    Exchange.BINANCE -> "Spot • USDT"
    Exchange.HTX -> "Spot • USDT"
  }
  val modeBadgeText = when {
    feeProfile.isManualOverride -> "MANUAL"
    feeProfile.isAutoSynced -> "TERKINI"
    else -> "STANDAR"
  }
  val modeColor = if (feeProfile.isManualOverride) AmberSignal else BullishEmerald
  val modeBg = if (feeProfile.isManualOverride) AmberSignalSoft else BullishEmeraldSoft

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("default_trading_fee_card"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier.weight(1f),
      ) {
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(ElevatedSurface)
            .border(1.dp, Ema21Cyan.copy(alpha = 0.6f), RoundedCornerShape(8.dp)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.Percent,
            contentDescription = "Biaya Trading Terkini",
            tint = Ema21Cyan,
            modifier = Modifier.size(16.dp),
          )
        }
        Column {
          Text(
            text = "Biaya Trading Terkini • ${exchange.displayName}",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary, softWrap = true,
          )
          Text(
            text = if (feeProfile.lastUpdatedMillis > 0L && !feeProfile.isManualOverride) {
              "$marketTag • Sync ${CurrencyFormatter.formatWibTimestamp(feeProfile.lastUpdatedMillis)}"
            } else {
              "$marketTag • ${feeProfile.sourceLabel}"
            },
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary, softWrap = true,
          )
        }
      }

      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(modeBg)
          .border(1.dp, modeColor.copy(alpha = 0.65f), RoundedCornerShape(6.dp))
          .padding(horizontal = 7.dp, vertical = 3.dp),
      ) {
        Text(
          text = modeBadgeText,
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = modeColor,
        )
      }
    }

    // Side-by-side BUY & SELL All-In Fee Boxes
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      FeeSideTile(
        title = "BELI (BUY) ALL-IN",
        accent = BullishEmerald,
        bg = BullishEmeraldSoft,
        takerPct = feeProfile.entryCostPct,
        makerPct = feeProfile.makerBuyCostPct,
        breakdownText = if (!feeProfile.isManualOverride && (feeProfile.buyTaxPct > 0.0 || feeProfile.buyBourseFeePct > 0.0)) {
          "Srv ${CurrencyFormatter.formatFeePercent(feeProfile.buyServiceFeePct)}% · Tax ${CurrencyFormatter.formatFeePercent(feeProfile.buyTaxPct)}% · Bursa ${CurrencyFormatter.formatFeePercent(feeProfile.buyBourseFeePct)}%"
        } else if (feeProfile.isManualOverride) {
          "Custom All-In Manual"
        } else {
          "Taker / Maker Spot"
        },
        modifier = Modifier.weight(1f),
      )
      FeeSideTile(
        title = "JUAL (SELL) ALL-IN",
        accent = BearishRose,
        bg = BearishRoseSoft,
        takerPct = feeProfile.exitCostPct,
        makerPct = feeProfile.makerSellCostPct,
        breakdownText = if (!feeProfile.isManualOverride && (feeProfile.sellTaxPct > 0.0 || feeProfile.sellBourseFeePct > 0.0)) {
          "Srv ${CurrencyFormatter.formatFeePercent(feeProfile.sellServiceFeePct)}% · Tax ${CurrencyFormatter.formatFeePercent(feeProfile.sellTaxPct)}% · Bursa ${CurrencyFormatter.formatFeePercent(feeProfile.sellBourseFeePct)}%"
        } else if (feeProfile.isManualOverride) {
          "Custom All-In Manual"
        } else {
          "Taker / Maker Spot"
        },
        modifier = Modifier.weight(1f),
      )
    }

    // Round-trip & quick actions row
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(ElevatedSurface)
        .padding(horizontal = 10.dp, vertical = 7.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        Text(
          text = "Round-Trip: Taker ${CurrencyFormatter.formatFeePercent(feeProfile.totalRoundTripPct)}% · Maker ${CurrencyFormatter.formatFeePercent(feeProfile.makerRoundTripPct)}%",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = AmberSignal, softWrap = true,
        )
        Text(
          text = "Min target profit impas di atas ${CurrencyFormatter.formatFeePercent(feeProfile.totalRoundTripPct)}%",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary, softWrap = true,
        )
      }

      Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(
          onClick = onSyncFeesNow,
          enabled = !isSyncingFees,
          shape = RoundedCornerShape(8.dp),
          border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.65f)),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("quick_sync_fee_button"),
        ) {
          if (isSyncingFees) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Ema21Cyan, strokeWidth = 2.dp)
          } else {
            Icon(imageVector = Icons.Default.Sync, contentDescription = "Sync Biaya", modifier = Modifier.size(14.dp))
          }
          Spacer(modifier = Modifier.width(4.dp))
          Text("Sync", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
        }

        Button(
          onClick = onOpenFeeEditor,
          shape = RoundedCornerShape(8.dp),
          colors = ButtonDefaults.buttonColors(containerColor = Ema21Cyan, contentColor = ObsidianBg),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("open_fee_editor_button"),
        ) {
          Icon(imageVector = Icons.Default.Edit, contentDescription = "Edit Biaya", modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text(
            text = "Edit Biaya",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            maxLines = 1,
          )
        }
      }
    }
  }
}

@Composable
private fun FeeSideTile(
  title: String,
  accent: androidx.compose.ui.graphics.Color,
  bg: androidx.compose.ui.graphics.Color,
  takerPct: Double,
  makerPct: Double,
  breakdownText: String,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(bg)
      .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
      .padding(horizontal = 10.dp, vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
      color = accent, softWrap = true,
    )
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Bottom,
    ) {
      Column {
        Text(text = "Taker", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(
          text = "${CurrencyFormatter.formatFeePercent(takerPct)}%",
          style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text(text = "Maker", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Text(
          text = "${CurrencyFormatter.formatFeePercent(makerPct)}%",
          style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
      }
    }
    Text(
      text = breakdownText,
      style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
      color = TextSecondary, softWrap = true,
    )
  }
}

/**
 * Dedicated per-exchange Buy & Sell Fee Editor modal supporting 4-decimal precision,
 * individual Auto-Latest vs Custom Manual mode per exchange, and Indodax PRO presets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExchangeFeeEditorModalSheet(
  initialExchange: Exchange,
  currentSettings: AppSettings,
  activePairForExchange: (Exchange) -> String,
  isSyncingFees: Boolean,
  onSyncNow: () -> Unit,
  onSaveExchangeFees: (
    exchange: Exchange,
    useAutoLatest: Boolean,
    takerBuyPct: Double,
    takerSellPct: Double,
    makerBuyPct: Double,
    makerSellPct: Double,
  ) -> Unit,
  onResetExchangeToLatest: (Exchange) -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var selectedExchange by remember(initialExchange) { mutableStateOf(initialExchange) }
  val activePair = activePairForExchange(selectedExchange)

  var useAutoLatest by remember(selectedExchange, currentSettings) {
    mutableStateOf(!currentSettings.isManualModeFor(selectedExchange))
  }
  val activeProfile = remember(selectedExchange, activePair, currentSettings) {
    currentSettings.feeProfileFor(selectedExchange, activePair)
  }

  var takerBuyInput by remember(selectedExchange, currentSettings) {
    mutableStateOf(CurrencyFormatter.formatFeePercent(activeProfile.entryCostPct))
  }
  var takerSellInput by remember(selectedExchange, currentSettings) {
    mutableStateOf(CurrencyFormatter.formatFeePercent(activeProfile.exitCostPct))
  }
  var makerBuyInput by remember(selectedExchange, currentSettings) {
    mutableStateOf(CurrencyFormatter.formatFeePercent(activeProfile.makerBuyCostPct))
  }
  var makerSellInput by remember(selectedExchange, currentSettings) {
    mutableStateOf(CurrencyFormatter.formatFeePercent(activeProfile.makerSellCostPct))
  }

  LaunchedEffect(selectedExchange, useAutoLatest, currentSettings.syncedFeesByExchange) {
    if (useAutoLatest) {
      val latest = currentSettings.defaultOfficialProfileFor(selectedExchange, activePair).let { fallback ->
        val synced = currentSettings.syncedFeesByExchange[selectedExchange]
        if (synced != null && (selectedExchange != Exchange.INDODAX ||
            activePair.isBlank() ||
            synced.syncedPair.isBlank() ||
            selectedExchange.quoteCurrencyForPair(activePair) == selectedExchange.quoteCurrencyForPair(synced.syncedPair))
        ) {
          ExchangeFeeProfile(
            exchange = selectedExchange,
            buyFeePct = synced.takerBuyFeePct,
            buyTaxPct = synced.buyTaxPct,
            sellFeePct = synced.takerSellFeePct,
            sellTaxPct = synced.sellTaxPct,
            makerBuyFeePct = synced.makerBuyFeePct,
            makerSellFeePct = synced.makerSellFeePct,
            buyBourseFeePct = synced.buyBourseFeePct,
            sellBourseFeePct = synced.sellBourseFeePct,
            sourceLabel = synced.sourceLabel,
            isAutoSynced = synced.isLiveApiSynced,
            lastUpdatedMillis = synced.lastUpdatedMillis,
          )
        } else {
          fallback
        }
      }
      takerBuyInput = CurrencyFormatter.formatFeePercent(latest.entryCostPct)
      takerSellInput = CurrencyFormatter.formatFeePercent(latest.exitCostPct)
      makerBuyInput = CurrencyFormatter.formatFeePercent(latest.makerBuyCostPct)
      makerSellInput = CurrencyFormatter.formatFeePercent(latest.makerSellCostPct)
    }
  }

  val parsedTakerBuy = takerBuyInput.replace(",", ".").toDoubleOrNull()?.coerceIn(0.0, 5.0)
    ?: activeProfile.entryCostPct
  val parsedTakerSell = takerSellInput.replace(",", ".").toDoubleOrNull()?.coerceIn(0.0, 5.0)
    ?: activeProfile.exitCostPct
  val parsedMakerBuy = makerBuyInput.replace(",", ".").toDoubleOrNull()?.coerceIn(0.0, 5.0)
    ?: activeProfile.makerBuyCostPct
  val parsedMakerSell = makerSellInput.replace(",", ".").toDoubleOrNull()?.coerceIn(0.0, 5.0)
    ?: activeProfile.makerSellCostPct

  val previewTakerRoundTrip = parsedTakerBuy + parsedTakerSell
  val previewMakerRoundTrip = parsedMakerBuy + parsedMakerSell

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = CardSurface,
    contentColor = TextPrimary,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp)
        .padding(bottom = 28.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Editor Biaya Beli & Jual",
            style = MaterialTheme.typography.headlineSmall,
            color = TextPrimary,
          )
          Text(
            text = "Atur khusus per exchange • mendukung 4 angka desimal",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("close_fee_editor_button"),
        ) {
          Icon(imageVector = Icons.Default.Close, contentDescription = "Tutup Editor Biaya", tint = TextMuted)
        }
      }

      // Per-Exchange Tabs
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Exchange.entries.forEach { ex ->
          val isSelected = ex == selectedExchange
          val isExManual = currentSettings.isManualModeFor(ex)
          Column(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(10.dp))
              .background(if (isSelected) Ema21Cyan.copy(alpha = 0.18f) else ElevatedSurface)
              .border(1.dp, if (isSelected) Ema21Cyan else BorderSubtle, RoundedCornerShape(10.dp))
              .clickable { selectedExchange = ex }
              .padding(horizontal = 8.dp, vertical = 8.dp)
              .testTag("fee_editor_tab_${ex.id}"),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Text(
              text = ex.displayName,
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
              color = if (isSelected) Ema21Cyan else TextPrimary,
            )
            Text(
              text = if (isExManual) "Custom" else "Auto",
              style = MaterialTheme.typography.labelSmall,
              color = if (isExManual) AmberSignal else BullishEmerald,
            )
          }
        }
      }

      // Mode Toggle Card for Selected Exchange Only
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
          .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
            text = if (useAutoLatest) "Biaya Terkini Otomatis (${selectedExchange.displayName})"
            else "Edit Manual Khusus ${selectedExchange.displayName}",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = if (useAutoLatest) BullishEmerald else AmberSignal,
          )
          Text(
            text = if (useAutoLatest) {
              "Mengikuti tarif resmi terbaru tanpa mengubah pengaturan exchange lain."
            } else {
              "Angka di bawah dipakai sebagai biaya All-In khusus ${selectedExchange.displayName}."
            },
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
        }
        Switch(
          checked = !useAutoLatest,
          onCheckedChange = { enableManual -> useAutoLatest = !enableManual },
          colors = SwitchDefaults.colors(
            checkedThumbColor = ObsidianBg,
            checkedTrackColor = AmberSignal,
            uncheckedThumbColor = ObsidianBg,
            uncheckedTrackColor = BullishEmerald,
          ),
          modifier = Modifier.testTag("fee_editor_manual_switch"),
        )
      }

      // Indodax PRO Official Reference Strip & 1-Tap Presets
      if (selectedExchange == Exchange.INDODAX) {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(BullishEmeraldSoft)
            .border(1.dp, BullishEmerald.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
            .padding(10.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = "Tarif Resmi Indodax PRO Mode (All-In)",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = BullishEmerald,
          )
          Text(
            text = "• IDR Market: Beli Maker 0.1111% / Taker 0.2111% (Service 0.10/0.20% + Tax 0% + Bursa 0.0111%)\n" +
              "• IDR Market: Jual Maker 0.3211% / Taker 0.4211% (Service 0.10/0.20% + Tax 0.21% + Bursa 0.0111%)\n" +
              "• USDT Market: Beli & Jual Maker 0.2622% / Taker 0.2922% (Service 0.03/0.06% + Tax 0.21% + Bursa 0.0222%)",
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            OutlinedButton(
              onClick = {
                useAutoLatest = false
                takerBuyInput = "0.2111"
                takerSellInput = "0.4211"
                makerBuyInput = "0.1111"
                makerSellInput = "0.3211"
              },
              shape = RoundedCornerShape(8.dp),
              border = BorderStroke(1.dp, BullishEmerald),
              colors = ButtonDefaults.outlinedButtonColors(contentColor = BullishEmerald),
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
              modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("preset_indodax_pro_idr"),
            ) {
              Text("Isi PRO IDR", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
            }
            OutlinedButton(
              onClick = {
                useAutoLatest = false
                takerBuyInput = "0.2922"
                takerSellInput = "0.2922"
                makerBuyInput = "0.2622"
                makerSellInput = "0.2622"
              },
              shape = RoundedCornerShape(8.dp),
              border = BorderStroke(1.dp, Ema21Cyan),
              colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
              contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
              modifier = Modifier.weight(1f).minimumInteractiveComponentSize().testTag("preset_indodax_pro_usdt"),
            ) {
              Text("Isi PRO USDT", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold))
            }
          }
        }
      }

      // 4 Editable Fee Fields (auto-enable manual mode when edited or edit directly)
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorFeeField(
          label = "Taker Beli All-In (%)",
          value = takerBuyInput,
          onValueChange = {
            useAutoLatest = false
            takerBuyInput = it
          },
          modifier = Modifier.weight(1f).testTag("fee_editor_taker_buy"),
        )
        EditorFeeField(
          label = "Taker Jual All-In (%)",
          value = takerSellInput,
          onValueChange = {
            useAutoLatest = false
            takerSellInput = it
          },
          modifier = Modifier.weight(1f).testTag("fee_editor_taker_sell"),
        )
      }

      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        EditorFeeField(
          label = "Maker Beli All-In (%)",
          value = makerBuyInput,
          onValueChange = {
            useAutoLatest = false
            makerBuyInput = it
          },
          modifier = Modifier.weight(1f).testTag("fee_editor_maker_buy"),
        )
        EditorFeeField(
          label = "Maker Jual All-In (%)",
          value = makerSellInput,
          onValueChange = {
            useAutoLatest = false
            makerSellInput = it
          },
          modifier = Modifier.weight(1f).testTag("fee_editor_maker_sell"),
        )
      }

      // Live Preview Box
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("Round-Trip Taker (Beli + Jual)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
          Text(
            text = "${CurrencyFormatter.formatFeePercent(previewTakerRoundTrip)}%",
            style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
            color = AmberSignal,
          )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("Round-Trip Maker (Beli + Jual)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
          Text(
            text = "${CurrencyFormatter.formatFeePercent(previewMakerRoundTrip)}%",
            style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
          Text("Min Target TP Aman (Taker + 0.20%)", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
          Text(
            text = "${CurrencyFormatter.formatFeePercent(previewTakerRoundTrip + 0.20)}%",
            style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
            color = BullishEmerald,
          )
        }
      }

      HorizontalDivider(color = BorderSubtle)

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = {
            useAutoLatest = true
            onResetExchangeToLatest(selectedExchange)
            onSyncNow()
          },
          enabled = !isSyncingFees,
          shape = RoundedCornerShape(10.dp),
          border = BorderStroke(1.dp, BorderHighlight),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
          modifier = Modifier
            .weight(1f)
            .height(48.dp)
            .testTag("fee_editor_reset_button"),
        ) {
          if (isSyncingFees) {
            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = Ema21Cyan, strokeWidth = 2.dp)
          } else {
            Icon(imageVector = Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
          }
          Spacer(modifier = Modifier.width(6.dp))
          Text("Reset Terkini", style = MaterialTheme.typography.labelLarge)
        }

        Button(
          onClick = {
            onSaveExchangeFees(
              selectedExchange,
              useAutoLatest,
              parsedTakerBuy,
              parsedTakerSell,
              parsedMakerBuy,
              parsedMakerSell,
            )
            onDismiss()
          },
          colors = ButtonDefaults.buttonColors(containerColor = BullishEmerald, contentColor = ObsidianBg),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier
            .weight(1.3f)
            .height(48.dp)
            .testTag("fee_editor_save_button"),
        ) {
          Text(
            text = "Simpan ${selectedExchange.displayName}",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          )
        }
      }
    }
  }
}

@Composable
private fun EditorFeeField(
  label: String,
  value: String,
  onValueChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  OutlinedTextField(
    value = value,
    onValueChange = onValueChange,
    label = { Text(label, style = MaterialTheme.typography.labelSmall) },
    singleLine = true,
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    textStyle = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = TextPrimary),
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = Ema21Cyan,
      unfocusedBorderColor = BorderHighlight,
      focusedContainerColor = ElevatedSurface,
      unfocusedContainerColor = ElevatedSurface,
    ),
    shape = RoundedCornerShape(9.dp),
    modifier = modifier,
  )
}
