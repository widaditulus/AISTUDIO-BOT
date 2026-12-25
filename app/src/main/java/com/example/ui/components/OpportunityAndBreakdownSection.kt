package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.Exchange
import com.example.model.MomentumDirection
import com.example.model.OpportunityActionPlan
import com.example.model.RsiZone
import com.example.model.ShortTimeframe
import com.example.model.TechnicalBreakdown
import com.example.model.TopCoinOpportunity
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
import com.example.ui.theme.Ema200Violet
import com.example.ui.theme.Ema21Cyan
import com.example.ui.theme.MonoTabularStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.CurrencyFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TopCoinOpportunitiesStrip(
  selectedExchange: Exchange,
  selectedPair: String,
  selectedScannerTimeframe: ShortTimeframe,
  opportunitiesByExchange: Map<Exchange, List<TopCoinOpportunity>>,
  isLoading: Boolean,
  onSelectScannerTimeframe: (ShortTimeframe) -> Unit,
  onRefreshScanner: () -> Unit,
  onSelectOpportunity: (Exchange, String) -> Unit,
  modifier: Modifier = Modifier,
) {
  var exchangeFilter by remember { mutableStateOf<Exchange?>(null) }
  var rsiZoneFilter by remember { mutableStateOf<RsiZone?>(null) }

  val allScannedOpportunities = remember(opportunitiesByExchange, exchangeFilter) {
    val base = if (exchangeFilter == null) {
      Exchange.entries.flatMap { ex -> opportunitiesByExchange[ex].orEmpty() }
    } else {
      opportunitiesByExchange[exchangeFilter].orEmpty()
    }
    base.sortedByDescending { it.buyScorePct }
  }

  val filteredOpportunities = remember(allScannedOpportunities, rsiZoneFilter) {
    if (rsiZoneFilter == null) {
      allScannedOpportunities
    } else {
      allScannedOpportunities.filter { it.rsiZone == rsiZoneFilter }
    }
  }

  val coveredExchangesCount = Exchange.entries.count { !opportunitiesByExchange[it].isNullOrEmpty() }
  val scannerTfs = listOf(ShortTimeframe.M5, ShortTimeframe.M15, ShortTimeframe.M60)

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
      .padding(10.dp)
      .testTag("rsi_momentum_scanner_card"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.AutoMirrored.Filled.TrendingUp,
          contentDescription = "Pemindai Momentum & RSI",
          tint = BullishEmerald,
          modifier = Modifier.size(17.dp),
        )
        Column {
          Text(
            text = "Pemindai Momentum & RSI (Semua Bursa)",
            style = MaterialTheme.typography.titleSmall,
            color = TextPrimary, softWrap = true,
          )
          Text(
            text = if (isLoading && allScannedOpportunities.isEmpty()) {
              "Menghitung Wilder RSI(14) TF ${selectedScannerTimeframe.key} di Indodax, Binance & HTX..."
            } else {
              "Wilder RSI(14) · TF ${selectedScannerTimeframe.key} · $coveredExchangesCount/3 bursa aktif"
            },
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted, softWrap = true,
          )
        }
      }

      if (isLoading) {
        CircularProgressIndicator(
          color = BullishEmerald,
          strokeWidth = 2.dp,
          modifier = Modifier
            .padding(end = 10.dp)
            .size(18.dp),
        )
      } else {
        IconButton(
          onClick = onRefreshScanner,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("refresh_rsi_scanner_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Pindai Ulang Momentum & RSI",
            tint = Ema21Cyan,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    }

    // Timeframe + Exchange Scope Pills
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      scannerTfs.forEach { tf ->
        val active = tf == selectedScannerTimeframe
        Box(
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Ema21Cyan.copy(alpha = 0.18f) else ElevatedSurface)
            .border(1.dp, if (active) Ema21Cyan else BorderSubtle, RoundedCornerShape(8.dp))
            .clickable { onSelectScannerTimeframe(tf) }
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("scanner_tf_${tf.key}"),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = tf.key.uppercase(),
            style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
            color = if (active) Ema21Cyan else TextSecondary,
          )
        }
      }

      val allExSelected = exchangeFilter == null
      Box(
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(8.dp))
          .background(if (allExSelected) BullishEmeraldSoft else ElevatedSurface)
          .border(1.dp, if (allExSelected) BullishEmerald else BorderSubtle, RoundedCornerShape(8.dp))
          .clickable { exchangeFilter = null }
          .padding(horizontal = 10.dp, vertical = 6.dp)
          .testTag("scanner_exchange_all"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Semua Bursa",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = if (allExSelected) BullishEmerald else TextSecondary,
        )
      }

      Exchange.entries.forEach { ex ->
        val active = exchangeFilter == ex
        Box(
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) BullishEmeraldSoft else ElevatedSurface)
            .border(1.dp, if (active) BullishEmerald else BorderSubtle, RoundedCornerShape(8.dp))
            .clickable { exchangeFilter = ex }
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("scanner_exchange_${ex.id}"),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            text = ex.displayName,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = if (active) BullishEmerald else TextSecondary,
          )
        }
      }
    }

    // RSI Zone Filter Row
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      val allZonesActive = rsiZoneFilter == null
      RsiFilterChip(
        label = "Semua RSI (${allScannedOpportunities.size})",
        accent = Ema21Cyan,
        selected = allZonesActive,
        tag = "scanner_rsi_filter_all",
        onClick = { rsiZoneFilter = null },
      )
      RsiZone.entries.forEach { zone ->
        val count = allScannedOpportunities.count { it.rsiZone == zone }
        val accent = rsiZoneAccentColor(zone)
        RsiFilterChip(
          label = "${zone.shortTag} ($count)",
          accent = accent,
          selected = rsiZoneFilter == zone,
          tag = "scanner_rsi_filter_${zone.id}",
          onClick = { rsiZoneFilter = if (rsiZoneFilter == zone) null else zone },
        )
      }
    }

    if (filteredOpportunities.isEmpty()) {
      Text(
        text = when {
          isLoading -> "Sedang mengambil candle real-time & menghitung RSI(14) di seluruh bursa..."
          allScannedOpportunities.isNotEmpty() -> "Tidak ada koin pada zona RSI ${rsiZoneFilter?.labelId.orEmpty()}. Pilih 'Semua RSI' atau pindai ulang."
          else -> "Tekan ikon refresh untuk memindai momentum & RSI pada Indodax, Binance, dan HTX."
        },
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    } else {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        filteredOpportunities.take(10).forEach { opp ->
          val active = opp.exchange == selectedExchange && opp.symbol == selectedPair
          val quote = opp.exchange.quoteCurrencyForPair(opp.symbol)
          val isUp = opp.change24hPct >= 0.0
          val rsiColor = rsiZoneAccentColor(opp.rsiZone)
          val rsiSoftBg = rsiZoneSoftColor(opp.rsiZone)
          val rsiSlopeArrow = if (opp.isRsiRising) "▲" else "▼"
          val rsiBarFill = (opp.rsi14 / 100.0).toFloat().coerceIn(0.05f, 1f)
          val momColor = when (opp.momentumDirection) {
            MomentumDirection.BULLISH -> BullishEmerald
            MomentumDirection.BEARISH -> BearishRose
            MomentumDirection.NEUTRAL -> AmberSignal
          }

          Column(
            modifier = Modifier
              .width(196.dp)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(10.dp))
              .background(if (active) BullishEmeraldSoft else ElevatedSurface)
              .border(
                width = if (active) 1.5.dp else 1.dp,
                color = if (active) BullishEmerald else BorderSubtle,
                shape = RoundedCornerShape(10.dp),
              )
              .clickable { onSelectOpportunity(opp.exchange, opp.symbol) }
              .padding(10.dp)
              .testTag("top_opportunity_chip_${opp.exchange.id}_${opp.symbol}"),
            verticalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Column(modifier = Modifier.weight(1f)) {
                Text(
                  text = opp.exchange.displayName.uppercase(),
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = Ema21Cyan,
                  maxLines = 1,
                )
                Text(
                  text = opp.symbol,
                  style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
                  color = TextPrimary, softWrap = true,
                )
              }
              Box(
                modifier = Modifier
                  .clip(RoundedCornerShape(5.dp))
                  .background(BullishEmeraldSoft)
                  .border(1.dp, BullishEmerald.copy(alpha = 0.6f), RoundedCornerShape(5.dp))
                  .padding(horizontal = 6.dp, vertical = 2.dp),
              ) {
                Text(
                  text = "Beli ${opp.buyScorePct}%",
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = BullishEmerald,
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = CurrencyFormatter.formatPrice(opp.lastPrice, quote),
                style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                color = TextPrimary, softWrap = true,
              )
              Text(
                text = CurrencyFormatter.formatSignedPercent(opp.change24hPct),
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = if (isUp) BullishEmerald else BearishRose,
                maxLines = 1,
              )
            }

            // RSI(14) Reading + Zone Badge + Mini Gauge
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(7.dp))
                .background(CardSurface)
                .border(1.dp, BorderSubtle, RoundedCornerShape(7.dp))
                .padding(horizontal = 7.dp, vertical = 5.dp),
              verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = "RSI ${CurrencyFormatter.formatDecimal(opp.rsi14, 1)} $rsiSlopeArrow",
                  style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                  color = rsiColor,
                )
                Box(
                  modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(rsiSoftBg)
                    .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                  Text(
                    text = opp.rsiZone.shortTag,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    color = rsiColor,
                  )
                }
              }

              Box(
                modifier = Modifier
                  .fillMaxWidth()
                  .height(4.dp)
                  .clip(RoundedCornerShape(999.dp))
                  .background(ElevatedSurface),
              ) {
                Box(
                  modifier = Modifier
                    .fillMaxWidth(rsiBarFill)
                    .height(4.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(rsiColor),
                )
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              val momPrefix = if (opp.momentumScore > 0) "+" else ""
              Text(
                text = "Mom $momPrefix${opp.momentumScore} · Vol ${CurrencyFormatter.formatDecimal(opp.volumeSpikeRatio, 1)}x",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = momColor, softWrap = true,
              )
              Text(
                text = "TF ${opp.bestTimeframe.key}",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = TextMuted,
              )
            }

            if (opp.atrPct > 0.0 || opp.filterNoteId.isNotBlank()) {
              val filterColor = if (opp.isMomentumEligible) BullishEmerald else AmberSignal
              val filterText = if (opp.isMomentumEligible) {
                "ATR ${CurrencyFormatter.formatDecimal(opp.atrPct, 2)}% · Lolos BEP"
              } else {
                opp.filterNoteId.ifBlank { "ATR ${CurrencyFormatter.formatDecimal(opp.atrPct, 2)}% · Tunggu Vol" }
              }
              Text(
                text = filterText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
                color = filterColor, softWrap = true,
              )
            }

            Button(
              onClick = { onSelectOpportunity(opp.exchange, opp.symbol) },
              colors = ButtonDefaults.buttonColors(
                containerColor = if (active) BullishEmerald else Ema21Cyan.copy(alpha = 0.2f),
                contentColor = if (active) ObsidianBg else Ema21Cyan,
              ),
              contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
              shape = RoundedCornerShape(8.dp),
              modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag("scanner_load_coin_${opp.exchange.id}_${opp.symbol}"),
            ) {
              Text(
                text = if (active) "Sedang Dianalisa" else "Analisa / Muat Koin",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun RsiFilterChip(
  label: String,
  accent: Color,
  selected: Boolean,
  tag: String,
  onClick: () -> Unit,
) {
  Box(
    modifier = Modifier
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(999.dp))
      .background(if (selected) accent.copy(alpha = 0.18f) else ElevatedSurface)
      .border(1.dp, if (selected) accent else BorderSubtle, RoundedCornerShape(999.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 10.dp, vertical = 5.dp)
      .testTag(tag),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
      color = if (selected) accent else TextSecondary,
      maxLines = 1,
    )
  }
}

private fun rsiZoneAccentColor(zone: RsiZone): Color = when (zone) {
  RsiZone.OVERSOLD -> BullishEmerald
  RsiZone.ACCUMULATION -> Ema21Cyan
  RsiZone.BULLISH_MOMENTUM -> BullishEmerald
  RsiZone.OVERBOUGHT -> BearishRose
}

private fun rsiZoneSoftColor(zone: RsiZone): Color = when (zone) {
  RsiZone.OVERSOLD -> BullishEmeraldSoft
  RsiZone.ACCUMULATION -> Ema21Cyan.copy(alpha = 0.15f)
  RsiZone.BULLISH_MOMENTUM -> BullishEmeraldSoft
  RsiZone.OVERBOUGHT -> BearishRoseSoft
}

@Composable
fun OpportunityAndMarketTakerCard(
  exchange: Exchange,
  symbol: String,
  plan: OpportunityActionPlan,
  isLiveBotMode: Boolean,
  onApplyToBotSimulation: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val quote = exchange.quoteCurrencyForPair(symbol)
  val buyFraction = (plan.buyOpportunityPct / 100f).coerceIn(0.05f, 0.95f)
  val isBuyStrong = plan.buyOpportunityPct >= 60

  Column(
    modifier = modifier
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
      Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(imageVector = Icons.Default.Bolt, contentDescription = null, tint = AmberSignal, modifier = Modifier.size(18.dp))
        Text(
          text = "Skor Peluang & Titik Tunggu Market Taker",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
      }
    }

    // Dual Gauge: Peluang Beli (%) vs Peluang Jual (%)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Peluang Beli: ${plan.buyOpportunityPct}%",
          style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
          color = BullishEmerald,
        )
        Text(
          text = "Peluang Jual: ${plan.sellOpportunityPct}%",
          style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
          color = BearishRose,
        )
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(9.dp)
          .clip(RoundedCornerShape(999.dp))
          .background(BearishRose),
      ) {
        Box(
          modifier = Modifier
            .fillMaxWidth(buyFraction)
            .fillMaxHeight()
            .background(BullishEmerald),
        )
      }
    }

    val plainGuidance = when {
      plan.buyOpportunityPct >= 62 ->
        "Area beli sehat. Gunakan Titik Tunggu Beli 1 untuk masuk bertahap & jaga TP di atas total biaya fee + pajak."
      plan.buyOpportunityPct >= 48 ->
        "Harga agak tanggung / mendekati resistance. Lebih aman pasang antrian Beli 1 (Pullback) daripada mengejar harga."
      else ->
        "Risiko koreksi masih tinggi. Tahan pembelian agresif dan tunggu pantulan di area Support."
    }

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(8.dp))
        .background(if (isBuyStrong) BullishEmeraldSoft else AmberSignalSoft)
        .border(
          1.dp,
          if (isBuyStrong) BullishEmerald else AmberSignal,
          RoundedCornerShape(8.dp),
        )
        .padding(horizontal = 10.dp, vertical = 7.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = plan.primaryActionHeadline,
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
        color = if (isBuyStrong) BullishEmerald else AmberSignal,
      )
      Text(
        text = plainGuidance,
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    }

    // 4 Market Taker Levels in 2x2 grid
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        PriceLevelBox(
          title = "Titik Tunggu Beli 1",
          subtitle = "Pullback EMA / Support",
          priceText = CurrencyFormatter.formatPrice(plan.buyPullbackPrice, quote),
          noteText = "Area koreksi ideal",
          accentColor = Ema21Cyan,
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        )
        PriceLevelBox(
          title = "Titik Tunggu Beli 2",
          subtitle = "Breakout Resistance",
          priceText = CurrencyFormatter.formatPrice(plan.buyBreakoutPrice, quote),
          noteText = "Pemicu volume tinggi",
          accentColor = AmberSignal,
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        )
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        PriceLevelBox(
          title = "Titik Tunggu Jual (TP)",
          subtitle = "+${CurrencyFormatter.formatDecimal(plan.takeProfitPct, 2)}% (Net +${CurrencyFormatter.formatDecimal(plan.netProfitAfterFeePct, 2)}%)",
          priceText = CurrencyFormatter.formatPrice(plan.targetTakeProfitPrice, quote),
          noteText = "Net profit stlh fee ${exchange.displayName}",
          accentColor = BullishEmerald,
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        )
        PriceLevelBox(
          title = "Batas Wajib Cut-Loss",
          subtitle = "Stop-Loss (-${CurrencyFormatter.formatDecimal(plan.stopLossPct, 2)}%)",
          priceText = CurrencyFormatter.formatPrice(plan.stopLossPrice, quote),
          noteText = "Invalidasi di bawah support",
          accentColor = BearishRose,
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        )
      }
    }

    Button(
      onClick = onApplyToBotSimulation,
      colors = ButtonDefaults.buttonColors(containerColor = BullishEmerald, contentColor = ObsidianBg),
      contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
      shape = RoundedCornerShape(11.dp),
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .testTag("apply_to_bot_button"),
    ) {
      Icon(imageVector = Icons.Default.SmartToy, contentDescription = null, modifier = Modifier.size(18.dp))
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = if (isLiveBotMode) "Terapkan ke Bot Akun Asli" else "Terapkan ke Bot Simulasi",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
      )
    }
  }
}

@Composable
private fun PriceLevelBox(
  title: String,
  subtitle: String,
  priceText: String,
  noteText: String,
  accentColor: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedSurface)
      .border(1.dp, accentColor.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
      .padding(9.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
      color = accentColor, softWrap = true,
    )
    Text(
      text = priceText,
      style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
      color = TextPrimary, softWrap = true,
    )
    Text(
      text = subtitle,
      style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = TextSecondary, softWrap = true,
    )
    Text(
      text = noteText,
      style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
      color = TextMuted, softWrap = true,
    )
  }
}

@Composable
fun TechnicalBreakdownSection(
  symbol: String,
  quoteCurrency: String,
  breakdown: TechnicalBreakdown,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(imageVector = Icons.Default.Analytics, contentDescription = null, tint = Ema21Cyan, modifier = Modifier.size(18.dp))
      Column {
        Text(
          text = "Bedah Teknik Analisa Koin Ini",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
        )
        Text(
          text = "5 metode teknikal real-time untuk $symbol",
          style = MaterialTheme.typography.bodySmall,
          color = TextMuted,
        )
      }
    }

    // 1. Moving Average (EMA 9 / 21 / 50 / 200)
    BreakdownMethodCard(
      methodTitle = "1. Moving Average (EMA 9 / 21 / 50 / 200)",
      statusBadge = breakdown.emaStatusBadge,
      statusColor = when (breakdown.emaStatusBadge) {
        "BULLISH ALIGNMENT", "GOLDEN CROSS" -> BullishEmerald
        "PULLBACK EMA 21" -> Ema21Cyan
        else -> BearishRose
      },
      metrics = listOf(
        "EMA 9 (15m)" to CurrencyFormatter.formatPrice(breakdown.ema9, quoteCurrency),
        "EMA 21 (15m)" to CurrencyFormatter.formatPrice(breakdown.ema21, quoteCurrency),
        "EMA 50 (1H)" to CurrencyFormatter.formatPrice(breakdown.ema50, quoteCurrency),
        "EMA 200 (1H)" to CurrencyFormatter.formatPrice(breakdown.ema200, quoteCurrency),
      ),
      explanation = breakdown.emaExplanationId,
    )

    // 2. Bollinger Bands (20, 2)
    BreakdownMethodCard(
      methodTitle = "2. Bollinger Bands (20, 2)",
      statusBadge = breakdown.bbStatusBadge,
      statusColor = when (breakdown.bbStatusBadge) {
        "BB SQUEEZE - SIAP BREAKOUT", "MENDEKATI UPPER BAND" -> AmberSignal
        "MANTUL LOWER BAND" -> BullishEmerald
        else -> Ema21Cyan
      },
      metrics = listOf(
        "Upper Band" to CurrencyFormatter.formatPrice(breakdown.bbUpper, quoteCurrency),
        "Middle (SMA 20)" to CurrencyFormatter.formatPrice(breakdown.bbMiddle, quoteCurrency),
        "Lower Band" to CurrencyFormatter.formatPrice(breakdown.bbLower, quoteCurrency),
        "Lebar Pita" to "${CurrencyFormatter.formatDecimal(breakdown.bbWidthPct, 2)}%",
      ),
      explanation = breakdown.bbExplanationId,
    )

    // 3. RSI (14) Momentum
    BreakdownMethodCard(
      methodTitle = "3. RSI (14) Momentum",
      statusBadge = breakdown.rsiStatusBadge,
      statusColor = when (breakdown.rsiStatusBadge) {
        "OVERSOLD - PELUANG PANTULAN" -> BullishEmerald
        "OVERBOUGHT - RAWAN JUAL" -> BearishRose
        else -> Ema21Cyan
      },
      metrics = listOf(
        "RSI (14) 15m" to CurrencyFormatter.formatDecimal(breakdown.rsi14, 1),
        "Zona" to when {
          breakdown.rsi14 <= 33.0 -> "Jenuh Jual (< 33)"
          breakdown.rsi14 >= 68.0 -> "Jenuh Beli (> 68)"
          else -> "Netral / Sehat"
        },
      ),
      explanation = breakdown.rsiExplanationId,
    )

    // 4. MACD (12, 26, 9)
    BreakdownMethodCard(
      methodTitle = "4. MACD (12, 26, 9)",
      statusBadge = breakdown.macdStatusBadge,
      statusColor = when (breakdown.macdStatusBadge) {
        "BULLISH CROSSOVER" -> BullishEmerald
        "HISTOGRAM MENANJAK" -> AmberSignal
        else -> BearishRose
      },
      metrics = listOf(
        "MACD Line" to formatSignedIndicator(breakdown.macdLine),
        "Signal Line" to formatSignedIndicator(breakdown.macdSignal),
        "Histogram" to formatSignedIndicator(breakdown.macdHist),
      ),
      explanation = breakdown.macdExplanationId,
    )

    // 5. Support, Resistance & Volume Spike
    BreakdownMethodCard(
      methodTitle = "5. Support, Resistance & Volume Spike",
      statusBadge = if (breakdown.volumeSpikeRatio >= 1.35) "VOLUME SPIKE AKTIF" else "VOLUME NORMAL",
      statusColor = if (breakdown.volumeSpikeRatio >= 1.35) AmberSignal else Ema200Violet,
      metrics = listOf(
        "Support Terdekat" to CurrencyFormatter.formatPrice(breakdown.nearestSupport, quoteCurrency),
        "Resistance Terdekat" to CurrencyFormatter.formatPrice(breakdown.nearestResistance, quoteCurrency),
        "Volume Spike" to "${CurrencyFormatter.formatDecimal(breakdown.volumeSpikeRatio, 2)}x rata-rata",
      ),
      explanation = breakdown.srVolumeExplanationId,
    )
  }
}

@Composable
private fun BreakdownMethodCard(
  methodTitle: String,
  statusBadge: String,
  statusColor: Color,
  metrics: List<Pair<String, String>>,
  explanation: String,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = methodTitle,
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
        modifier = Modifier.weight(1f).padding(end = 8.dp),
      )
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(ElevatedSurface)
          .border(1.dp, statusColor, RoundedCornerShape(6.dp))
          .padding(horizontal = 7.dp, vertical = 3.dp),
      ) {
        Text(
          text = statusBadge,
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = statusColor,
        )
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      metrics.chunked(2).forEach { pairRow ->
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          pairRow.forEach { (label, value) ->
            Column(
              modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .clip(RoundedCornerShape(9.dp))
                .background(ElevatedSurface)
                .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
                .padding(horizontal = 9.dp, vertical = 7.dp),
              verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
              Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted, softWrap = true,
              )
              Text(
                text = value,
                style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
                color = TextPrimary, softWrap = true,
              )
            }
          }
          if (pairRow.size == 1) {
            Spacer(modifier = Modifier.weight(1f))
          }
        }
      }
    }

    Text(
      text = explanation,
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )
  }
}

private fun formatSignedIndicator(value: Double): String {
  val absV = kotlin.math.abs(value)
  val decimals = when {
    absV < 0.001 -> 6
    absV < 1.0 -> 4
    else -> 2
  }
  val sign = if (value >= 0.0) "+" else "-"
  return "$sign${CurrencyFormatter.formatDecimal(absV, decimals)}"
}
