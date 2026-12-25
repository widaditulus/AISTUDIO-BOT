package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import com.example.model.BottomFishingCrashSeverity
import com.example.model.BottomFishingPlan
import com.example.model.BottomFishingTier
import com.example.model.CrucialSupportLevel
import com.example.model.Exchange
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
fun BottomFishingCalculatorPanel(
  exchange: Exchange,
  pair: String,
  quoteCurrency: String,
  livePriceInput: String,
  budgetInput: String,
  severity: BottomFishingCrashSeverity,
  useMakerOrders: Boolean,
  isBotInactive: Boolean,
  isNoTradeZone: Boolean,
  plan: BottomFishingPlan?,
  onLivePriceChange: (String) -> Unit,
  onSyncFromMarket: () -> Unit,
  onBudgetChange: (String) -> Unit,
  onApplyBudgetPreset: (String) -> Unit,
  onSelectSeverity: (BottomFishingCrashSeverity) -> Unit,
  onToggleUseMaker: (Boolean) -> Unit,
  onAuditTierInProfitCalc: (entryPrice: Double, allocatedCapital: Double, targetSellPrice: Double) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .testTag("bottom_fishing_calculator_panel"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // 1. Context Header + Inputs Card
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .background(CardSurface)
        .border(
          width = 1.dp,
          color = if (isNoTradeZone || isBotInactive) AmberSignal.copy(alpha = 0.7f) else BorderSubtle,
          shape = RoundedCornerShape(14.dp),
        )
        .padding(12.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(7.dp),
          modifier = Modifier.weight(1f).padding(end = 6.dp),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Filled.TrendingDown,
            contentDescription = "Kalkulator Bottom-Fishing",
            tint = AmberSignal,
            modifier = Modifier.size(20.dp),
          )
          Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
              text = "Kalkulator Bottom-Fishing ($pair)",
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
              color = TextPrimary, softWrap = true,
            )
            Text(
              text = when {
                isNoTradeZone -> "NO-TRADE ZONE aktif · Rancang antri beli bawah anti-rugi"
                isBotInactive -> "Bot sedang nonaktif · Deteksi support & dasar jatuh ekstrem"
                else -> "Simulasi serok bawah bertahap (${exchange.displayName})"
              },
              style = MaterialTheme.typography.labelSmall,
              color = if (isNoTradeZone || isBotInactive) AmberSignal else TextSecondary, softWrap = true,
            )
          }
        }
        OutlinedButton(
          onClick = onSyncFromMarket,
          border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.8f)),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          shape = RoundedCornerShape(8.dp),
          modifier = Modifier
            .heightIn(min = 48.dp)
            .testTag("bf_sync_live_button"),
        ) {
          Icon(imageVector = Icons.Default.Sync, contentDescription = null, tint = Ema21Cyan, modifier = Modifier.size(14.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text(
            text = "Muat Live",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
        }
      }

      // Live reference price input
      Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
          text = "Harga Acuan Saat Ini ($quoteCurrency)",
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary,
        )
        BfDecimalTextField(
          value = livePriceInput,
          onValueChange = onLivePriceChange,
          placeholder = if (quoteCurrency == "IDR") "Contoh: 1500000000" else "Contoh: 95000",
          suffix = quoteCurrency,
          testTag = "bf_live_price_input",
        )
      }

      // Total budget input + presets
      Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(
          text = "Total Modal Akumulasi Bertahap ($quoteCurrency)",
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary,
        )
        BfDecimalTextField(
          value = budgetInput,
          onValueChange = onBudgetChange,
          placeholder = if (quoteCurrency == "IDR") "Contoh: 5000000" else "Contoh: 500",
          suffix = quoteCurrency,
          testTag = "bf_budget_input",
        )
        val presets = if (quoteCurrency == "IDR") {
          listOf("1000000" to "Rp 1 Jt", "5000000" to "Rp 5 Jt", "10000000" to "Rp 10 Jt", "50000000" to "Rp 50 Jt")
        } else {
          listOf("100" to "$100", "500" to "$500", "1000" to "$1,000", "5000" to "$5,000")
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          presets.forEach { (raw, label) ->
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(7.dp))
                .background(ElevatedSurface)
                .border(1.dp, BorderSubtle, RoundedCornerShape(7.dp))
                .clickable { onApplyBudgetPreset(raw) }
                .padding(horizontal = 4.dp, vertical = 6.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = Ema21Cyan, softWrap = true,
              )
            }
          }
        }
      }

      HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

      // Crash severity selector
      Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
          text = "Skenario Kedalaman Jatuh (Proyeksi Ekstrem)",
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          BottomFishingCrashSeverity.entries.forEach { level ->
            val selected = level == severity
            val accent = when (level) {
              BottomFishingCrashSeverity.MODERATE -> Ema21Cyan
              BottomFishingCrashSeverity.SHARP -> AmberSignal
              BottomFishingCrashSeverity.EXTREME -> BearishRose
            }
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) accent.copy(alpha = 0.16f) else ElevatedSurface)
                .border(1.dp, if (selected) accent else BorderSubtle, RoundedCornerShape(8.dp))
                .clickable { onSelectSeverity(level) }
                .padding(horizontal = 6.dp, vertical = 8.dp)
                .testTag("bf_severity_${level.name.lowercase()}"),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = level.labelId,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = if (selected) accent else TextSecondary, softWrap = true,
              )
            }
          }
        }
        Text(
          text = severity.subtitleId,
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
            text = "Gunakan Order Limit Maker",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Biaya bursa jauh lebih murah & terhindar dari spread lebar",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }
        Switch(
          checked = useMakerOrders,
          onCheckedChange = onToggleUseMaker,
          colors = SwitchDefaults.colors(
            checkedThumbColor = ObsidianBg,
            checkedTrackColor = BullishEmerald,
          ),
          modifier = Modifier.testTag("bf_maker_switch"),
        )
      }
    }

    if (plan == null) {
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
          text = "Tekan 'Muat Live' atau Isi Harga Acuan",
          style = MaterialTheme.typography.titleSmall,
          color = TextPrimary,
        )
        Text(
          text = "Kalkulator akan otomatis mendeteksi support krusial, batas breakdown lanjut jatuh, proyeksi dasar ekstrem, dan 3 tangga harga akumulasi aman.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
      }
      return
    }

    // 2. Crucial Support & Extreme Crash Projection Card
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .background(CardSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
        .padding(12.dp)
        .testTag("bf_support_projection_card"),
      verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Default.WarningAmber,
          contentDescription = "Support Krusial dan Proyeksi Jatuh",
          tint = BearishRose,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Deteksi Support Krusial & Proyeksi Jatuh",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
      }

      plan.crucialSupports.forEach { level ->
        CrucialSupportRow(level = level, quoteCurrency = quoteCurrency)
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        BfMetricTile(
          title = "Jatuh Moderat (1H–4H)",
          value = CurrencyFormatter.formatPrice(plan.moderateDropFloorPrice, quoteCurrency),
          sub = "Support turun berikutnya",
          accent = AmberSignal,
          modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        BfMetricTile(
          title = "Proyeksi Jatuh Ekstrem",
          value = CurrencyFormatter.formatPrice(plan.extremeDropFloorPrice, quoteCurrency),
          sub = "-${CurrencyFormatter.formatDecimal(plan.extremeDropPct, 2)}% dari live (${plan.severity.labelId})",
          accent = BearishRose,
          modifier = Modifier.weight(1f).fillMaxHeight(),
        )
      }
    }

    // 3. Three-Tier Safe Manual Accumulation Ladder
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .background(CardSurface)
        .border(1.dp, BullishEmerald.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
        .padding(12.dp)
        .testTag("bf_accumulation_ladder_card"),
      verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Analytics,
          contentDescription = "Rekomendasi Tangga Akumulasi Aman",
          tint = BullishEmerald,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Rekomendasi Titik Akumulasi Manual (3 Tangga)",
          style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
      }

      plan.ladderTiers.forEach { tier ->
        AccumulationTierCard(
          tier = tier,
          quoteCurrency = quoteCurrency,
          baseCoin = plan.baseCoin,
          targetSellPrice = plan.recommendedBounceTpPrice,
          onAuditTier = {
            onAuditTierInProfitCalc(
              tier.entryPrice,
              tier.capitalAllocated,
              plan.recommendedBounceTpPrice,
            )
          },
        )
      }
    }

    // 4. Combined BEP, Safety Verdict, & Bounce Target Card
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(14.dp))
        .background(CardSurface)
        .border(1.dp, BorderHighlight, RoundedCornerShape(14.dp))
        .padding(12.dp)
        .testTag("bf_summary_verdict_card"),
      verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Shield,
          contentDescription = "Ringkasan Keamanan Bottom-Fishing",
          tint = BullishEmerald,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = plan.safetyHeadlineId,
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = BullishEmerald,
        )
      }

      Text(
        text = plan.safetyDetailId,
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
      )

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(IntrinsicSize.Max),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        BfMetricTile(
          title = "BEP Gabungan (3 Tangga)",
          value = CurrencyFormatter.formatPrice(plan.combinedBreakEvenPrice, quoteCurrency),
          sub = "Hemat ${CurrencyFormatter.formatDecimal(plan.bepImprovementPct, 2)}% vs beli langsung",
          accent = Ema21Cyan,
          modifier = Modifier.weight(1f).fillMaxHeight(),
        )
        BfMetricTile(
          title = "Target Pantulan Net",
          value = CurrencyFormatter.formatPrice(plan.recommendedBounceTpPrice, quoteCurrency),
          sub = "+${CurrencyFormatter.formatDecimal(plan.expectedBounceNetProfitPct, 2)}% (${CurrencyFormatter.formatSignedMoney(plan.expectedBounceNetProfitValue, quoteCurrency)})",
          accent = BullishEmerald,
          modifier = Modifier.weight(1f).fillMaxHeight(),
        )
      }

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .background(BearishRoseSoft.copy(alpha = 0.65f))
          .border(1.dp, BearishRose.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
          .padding(9.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
            text = "Cut-Loss Darurat Struktural",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = BearishRose,
          )
          Text(
            text = "Hentikan akumulasi jika harga jatuh menembus batas aman ini agar tidak terjebak downtrend panjang.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }
        Text(
          text = CurrencyFormatter.formatPrice(plan.emergencyStopLossPrice, quoteCurrency),
          style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
          color = BearishRose,
        )
      }
    }
  }
}

@Composable
private fun CrucialSupportRow(
  level: CrucialSupportLevel,
  quoteCurrency: String,
) {
  val accent = if (level.isBreakdownWarning) BearishRose else Ema21Cyan
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(9.dp))
      .background(if (level.isBreakdownWarning) BearishRoseSoft.copy(alpha = 0.45f) else ElevatedSurface)
      .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
      .padding(horizontal = 10.dp, vertical = 8.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(
      modifier = Modifier.weight(1f).padding(end = 8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = level.label,
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = accent,
      )
      Text(
        text = level.strengthNote,
        style = MaterialTheme.typography.labelSmall,
        color = TextSecondary,
      )
    }
    Column(horizontalAlignment = Alignment.End) {
      Text(
        text = CurrencyFormatter.formatPrice(level.price, quoteCurrency),
        style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      Text(
        text = "-${CurrencyFormatter.formatDecimal(level.discountFromLivePct, 2)}% dari live",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        color = accent,
      )
    }
  }
}

@Composable
private fun AccumulationTierCard(
  tier: BottomFishingTier,
  quoteCurrency: String,
  baseCoin: String,
  targetSellPrice: Double,
  onAuditTier: () -> Unit,
) {
  val accent = when (tier.layerNumber) {
    1 -> Ema21Cyan
    2 -> AmberSignal
    else -> BullishEmerald
  }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedSurface)
      .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
      .padding(10.dp),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
        Text(
          text = tier.label,
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = accent,
        )
        Text(
          text = tier.rationale,
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
        )
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(accent.copy(alpha = 0.16f))
          .padding(horizontal = 8.dp, vertical = 4.dp),
      ) {
        Text(
          text = "${tier.allocationPct}% Modal",
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
          color = accent,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      Column {
        Text("Harga Limit Beli", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(
          text = "${CurrencyFormatter.formatPrice(tier.entryPrice, quoteCurrency)} (-${CurrencyFormatter.formatDecimal(tier.discountFromLivePct, 2)}%)",
          style = MonoTabularStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
      }
      Column(horizontalAlignment = Alignment.End) {
        Text("Alokasi & Est. Koin Net", style = MaterialTheme.typography.labelSmall, color = TextMuted)
        Text(
          text = "${CurrencyFormatter.formatPrice(tier.capitalAllocated, quoteCurrency)} • ${CurrencyFormatter.formatCoinQty(tier.estimatedNetCoinQty)} $baseCoin",
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
          color = Ema21Cyan,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "BEP Lapisan: ${CurrencyFormatter.formatPrice(tier.individualBreakEvenPrice, quoteCurrency)}",
        style = MonoTabularStyle.copy(fontSize = 11.sp),
        color = AmberSignal,
      )
      Button(
        onClick = onAuditTier,
        colors = ButtonDefaults.buttonColors(
          containerColor = accent.copy(alpha = 0.2f),
          contentColor = accent,
        ),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        shape = RoundedCornerShape(7.dp),
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("bf_audit_tier_${tier.layerNumber}"),
      ) {
        Text(
          text = "Audit ke TP ${CurrencyFormatter.formatPrice(targetSellPrice, quoteCurrency)}",
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), softWrap = true,
        )
      }
    }
  }
}

@Composable
private fun BfMetricTile(
  title: String,
  value: String,
  sub: String,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(9.dp))
      .background(ElevatedSurface)
      .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
      .padding(9.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelSmall,
      color = TextSecondary, softWrap = true,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
      color = accent,
    )
    Text(
      text = sub,
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted,
    )
  }
}

@Composable
private fun BfDecimalTextField(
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
    placeholder = {
      Text(
        text = placeholder,
        style = MaterialTheme.typography.bodySmall,
        color = TextMuted,
      )
    },
    suffix = {
      Text(
        text = suffix,
        style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
        color = Ema21Cyan,
      )
    },
    trailingIcon = {
      if (value.isNotEmpty()) {
        IconButton(onClick = { onValueChange("") }) {
          Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Hapus angka",
            tint = TextMuted,
            modifier = Modifier.size(18.dp),
          )
        }
      }
    },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    textStyle = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary),
    colors = OutlinedTextFieldDefaults.colors(
      focusedBorderColor = Ema21Cyan,
      unfocusedBorderColor = BorderSubtle,
      focusedContainerColor = ElevatedSurface,
      unfocusedContainerColor = ElevatedSurface,
      cursorColor = Ema21Cyan,
    ),
    shape = RoundedCornerShape(10.dp),
    modifier = Modifier
      .fillMaxWidth()
      .testTag(testTag),
  )
}
