package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.PortfolioAssetLine
import com.example.model.RealtimePortfolioSummary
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
import com.example.ui.theme.QuantCaptionNumberStyle
import com.example.ui.theme.QuantColors
import com.example.ui.theme.QuantDimens
import com.example.ui.theme.QuantHeroNumberStyle
import com.example.ui.theme.QuantMetricNumberStyle
import com.example.ui.theme.QuantRadius
import com.example.ui.theme.QuantSpacing
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.quantCardShape
import com.example.ui.theme.quantInsetShape
import com.example.util.CurrencyFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RealtimePortfolioCard(
  summary: RealtimePortfolioSummary,
  isRefreshingHoldings: Boolean,
  onRefreshLiveHoldings: () -> Unit,
  onApplyWalletPreset: (idrAmount: Double?, usdtAmount: Double?) -> Unit = { _, _ -> },
  onResetSimulation: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val accentColor = if (summary.isLiveMode) BullishEmerald else AmberSignal
  val badgeBg = if (summary.isLiveMode) BullishEmeraldSoft else AmberSignalSoft
  val modeBadgeText = if (summary.isLiveMode) "Akun Asli • Spot" else "Simulasi • Live"

  val floatingIsUp = summary.floatingNetPnlValue >= 0.0
  val floatingColor = if (floatingIsUp) BullishEmerald else BearishRose
  val floatingBg = if (floatingIsUp) BullishEmeraldSoft else BearishRoseSoft
  val usedSlots = summary.assetLines.map { it.pair }.distinct().size.coerceIn(0, 7)

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(quantCardShape())
      .background(QuantColors.surfaceLevel1)
      .border(1.dp, QuantColors.hairline, quantCardShape())
      .padding(QuantDimens.cardPadding())
      .testTag("realtime_portfolio_card"),
    verticalArrangement = Arrangement.spacedBy(QuantDimens.sectionGap()),
  ) {
    // Header: identity, semantic status pills and optional live sync action.
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(QuantSpacing.sm),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = Icons.Default.AccountBalanceWallet,
        contentDescription = "Portofolio Aset Real-Time",
        tint = accentColor,
        modifier = Modifier.size(20.dp),
      )
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Total Portofolio Aset Real-Time",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary,
          softWrap = true,
        )
        Text(
          text = summary.exchange.displayName,
          style = MaterialTheme.typography.labelMedium,
          color = TextSecondary,
        )
      }

      if (summary.isLiveMode && summary.isLiveAccountConnected) {
        OutlinedButton(
          onClick = onRefreshLiveHoldings,
          enabled = !isRefreshingHoldings,
          border = BorderStroke(1.dp, BullishEmerald),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          shape = RoundedCornerShape(QuantRadius.chip),
          modifier = Modifier
            .heightIn(min = QuantDimens.touchTarget())
            .testTag("refresh_spot_holdings_button"),
        ) {
          if (isRefreshingHoldings) {
            CircularProgressIndicator(
              modifier = Modifier.size(14.dp),
              strokeWidth = 2.dp,
              color = BullishEmerald,
            )
          } else {
            Icon(
              imageVector = Icons.Default.Sync,
              contentDescription = "Sinkronkan Saldo Spot",
              tint = BullishEmerald,
              modifier = Modifier.size(15.dp),
            )
          }
          Spacer(modifier = Modifier.width(5.dp))
          Text(
            text = if (isRefreshingHoldings) "Sync..." else "Sync",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = BullishEmerald,
          )
        }
      }
    }

    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(QuantSpacing.xs),
      verticalArrangement = Arrangement.spacedBy(QuantSpacing.xs),
    ) {
      PortfolioStatusPill(
        text = modeBadgeText,
        color = accentColor,
        background = badgeBg,
        withDot = true,
      )
      PortfolioStatusPill(
        text = if (summary.isLiveMode) "Spot • Trade Only" else "Paper Trading",
        color = if (summary.isLiveMode) BullishEmerald else Ema21Cyan,
        background = QuantColors.surfaceLevel2,
      )
      if (summary.lastUpdatedMillis > 0L) {
        PortfolioStatusPill(
          text = CurrencyFormatter.formatWibTimestamp(summary.lastUpdatedMillis),
          color = TextMuted,
          background = QuantColors.surfaceLevel2,
        )
      }
    }

    // Hero Total Equity Box
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(quantInsetShape())
        .background(QuantColors.surfaceLevel2)
        .border(1.dp, QuantColors.hairline, quantInsetShape())
        .padding(QuantDimens.insetPadding()),
      verticalArrangement = Arrangement.spacedBy(QuantSpacing.sm),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Total Ekuitas Berjalan",
          style = MaterialTheme.typography.labelMedium,
          color = TextMuted,
        )
        Text(
          text = summary.quoteCurrency,
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
      }

      Text(
        text = CurrencyFormatter.formatPrice(summary.totalEquityValue, summary.quoteCurrency),
        style = QuantHeroNumberStyle,
        color = TextPrimary,
        softWrap = true,
      )

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(QuantRadius.chip))
          .background(floatingBg)
          .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
      ) {
        Text(
          text = "Floating PnL",
          style = MaterialTheme.typography.labelSmall,
          color = floatingColor.copy(alpha = 0.85f),
        )
        Text(
          text = "${CurrencyFormatter.formatSignedMoney(summary.floatingNetPnlValue, summary.quoteCurrency)} (${CurrencyFormatter.formatSignedPercent(summary.floatingNetPnlPct)})",
          style = QuantMetricNumberStyle,
          color = floatingColor,
          softWrap = true,
        )
      }

      Column(verticalArrangement = Arrangement.spacedBy(QuantSpacing.xs)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text("Kapasitas Slot", style = MaterialTheme.typography.labelSmall, color = TextMuted)
          Text(
            text = "$usedSlots / 7 slot",
            style = QuantCaptionNumberStyle,
            color = if (usedSlots > 0) Ema21Cyan else TextMuted,
          )
        }
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          repeat(7) { index ->
            Box(
              modifier = Modifier
                .weight(1f)
                .height(6.dp)
                .clip(RoundedCornerShape(50))
                .background(
                  when {
                    index < usedSlots -> if (summary.isLiveMode) BullishEmerald else Ema21Cyan
                    else -> QuantColors.hairline
                  },
                ),
            )
          }
        }
        Text(
          text = if (usedSlots >= 7) {
            "Seluruh 7 slot portofolio terpakai."
          } else {
            "${7 - usedSlots} slot tersedia untuk pair baru."
          },
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
          softWrap = true,
        )
      }
    }

    // Secondary nominal metrics stacked vertically for 360dp readability.
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(quantInsetShape())
        .background(QuantColors.surfaceLevel2)
        .border(1.dp, QuantColors.hairline, quantInsetShape())
        .padding(QuantDimens.insetPadding()),
    ) {
      PortfolioMetricRow(
        label = "Kas Tersedia",
        value = CurrencyFormatter.formatCompactPrice(summary.cashBalance, summary.quoteCurrency),
        valueColor = TextPrimary,
      )
      HorizontalDivider(color = QuantColors.hairline.copy(alpha = 0.6f), thickness = 1.dp)
      PortfolioMetricRow(
        label = "Nilai Koin Aktif",
        value = CurrencyFormatter.formatCompactPrice(summary.activeCoinsMarketValue, summary.quoteCurrency),
        valueColor = Ema21Cyan,
      )
      HorizontalDivider(color = QuantColors.hairline.copy(alpha = 0.6f), thickness = 1.dp)
      PortfolioMetricRow(
        label = "Realized PnL",
        value = CurrencyFormatter.formatSignedMoney(summary.realizedNetPnlValue, summary.quoteCurrency),
        valueColor = if (summary.realizedNetPnlValue >= 0.0) BullishEmerald else BearishRose,
      )
    }

    // 4-row BigDecimal portfolio reconciliation summary
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(quantInsetShape())
        .background(QuantColors.surfaceLevel2)
        .border(1.dp, QuantColors.hairline, quantInsetShape())
        .padding(horizontal = QuantDimens.insetPadding(), vertical = 8.dp)
        .testTag("portfolio_reconciliation_box"),
      verticalArrangement = Arrangement.spacedBy(QuantSpacing.xs),
    ) {
      ReconciliationRow("Modal Terpakai (Basis)", CurrencyFormatter.formatPrice(summary.allocatedCapitalValue, summary.quoteCurrency), TextSecondary)
      ReconciliationRow("Basis Kas + Modal", CurrencyFormatter.formatPrice(summary.capitalBasisValue, summary.quoteCurrency), TextSecondary)
      ReconciliationRow("Est. Biaya Keluar", "-${CurrencyFormatter.formatPrice(summary.estimatedExitCostValue, summary.quoteCurrency)}", AmberSignal)
      HorizontalDivider(color = QuantColors.hairline, thickness = 1.dp)
      ReconciliationRow("Ekuitas Bersih Est.", CurrencyFormatter.formatPrice(summary.netEquityValue, summary.quoteCurrency), BullishEmerald, isBold = true)
    }

    summary.secondaryCashLabel?.let { note ->
      Text(
        text = note,
        style = QuantCaptionNumberStyle,
        color = TextSecondary,
        softWrap = true,
      )
    }

    if (!summary.isLiveMode) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(quantInsetShape())
          .background(QuantColors.surfaceLevel2)
          .border(1.dp, QuantColors.hairline, quantInsetShape())
          .padding(QuantDimens.insetPadding())
          .testTag("portfolio_virtual_presets_section"),
        verticalArrangement = Arrangement.spacedBy(QuantDimens.rowGap()),
      ) {
        Text(
          text = "Isi Saldo Virtual Instan (${summary.quoteCurrency})",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = AmberSignal,
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(QuantSpacing.xs),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          val isIdr = summary.quoteCurrency.equals("IDR", ignoreCase = true)
          val presets: List<Triple<String, Double?, Double?>> = if (isIdr) {
            listOf(
              Triple("Rp 1 Juta", 1_000_000.0, null),
              Triple("Rp 10 Juta", 10_000_000.0, null),
              Triple("Rp 50 Juta", 50_000_000.0, null),
            )
          } else {
            listOf(
              Triple("$100", null, 100.0),
              Triple("$1.000", null, 1_000.0),
              Triple("$5.000", null, 5_000.0),
            )
          }
          presets.forEachIndexed { idx, (label, idrVal, usdtVal) ->
            OutlinedButton(
              onClick = { onApplyWalletPreset(idrVal, usdtVal) },
              border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.6f)),
              contentPadding = PaddingValues(horizontal = QuantSpacing.xs, vertical = QuantSpacing.xs),
              shape = RoundedCornerShape(QuantRadius.chip),
              modifier = Modifier
                .weight(1f)
                .heightIn(min = QuantDimens.touchTarget())
                .testTag("portfolio_preset_${idx}"),
            ) {
              Text(
                text = label,
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = Ema21Cyan,
                softWrap = true,
              )
            }
          }
          if (!summary.isLiveMode) {
            OutlinedButton(
              onClick = onResetSimulation,
              colors = ButtonDefaults.outlinedButtonColors(contentColor = BearishRose),
              border = BorderStroke(1.dp, BearishRose.copy(alpha = 0.65f)),
              contentPadding = PaddingValues(horizontal = QuantSpacing.xs, vertical = QuantSpacing.xs),
              shape = RoundedCornerShape(QuantRadius.chip),
              modifier = Modifier
                .weight(1f)
                .heightIn(min = QuantDimens.touchTarget())
                .testTag("portfolio_reset_simulation_button"),
            ) {
              Icon(
                imageVector = Icons.Default.RestartAlt,
                contentDescription = "Reset Simulasi",
                tint = BearishRose,
                modifier = Modifier.size(14.dp),
              )
              Spacer(modifier = Modifier.width(3.dp))
              Text(
                text = "Reset",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = BearishRose,
                softWrap = true,
              )
            }
          }
        }
      }
    }

    HorizontalDivider(color = QuantColors.hairline, thickness = 1.dp)

    // Asset list header & items
    Column(verticalArrangement = Arrangement.spacedBy(QuantSpacing.xs)) {
      Text(
        text = "Rincian Aset Koin (${summary.assetLines.size})",
        style = MaterialTheme.typography.titleSmall,
        color = TextPrimary,
        softWrap = true,
      )
      if (summary.isLiveMode && !summary.isLiveAccountConnected) {
        Text(
          text = "API Key belum terhubung",
          style = MaterialTheme.typography.labelSmall,
          color = AmberSignal,
          softWrap = true,
        )
      }
    }

    if (summary.assetLines.isEmpty()) {
      val emptyMsg = when {
        summary.isLiveMode && !summary.isLiveAccountConnected ->
          "Verifikasi API Key Trade-Only ${summary.exchange.displayName} di atas untuk menarik seluruh saldo koin & kas Spot asli secara real-time."
        summary.isLiveMode ->
          "Belum ada saldo koin non-kas di akun Spot ${summary.exchange.displayName}. Koin hasil order bot maupun beli manual di exchange akan tampil otomatis di sini."
        else ->
          "Belum ada koin aktif di portofolio simulasi. Aktifkan bot atau ketuk Beli Simulasi untuk mulai."
      }
      Text(
        text = emptyMsg,
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        summary.assetLines.forEach { line ->
          PortfolioAssetRow(line = line)
        }
      }
    }
  }
}

@Composable
private fun PortfolioMetricRow(
  label: String,
  value: String,
  valueColor: androidx.compose.ui.graphics.Color,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(vertical = 6.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted,
      softWrap = true,
    )
    Text(
      text = value,
      style = QuantMetricNumberStyle,
      color = valueColor,
      softWrap = true,
    )
  }
}

@Composable
private fun ReconciliationRow(
  label: String,
  value: String,
  valueColor: androidx.compose.ui.graphics.Color,
  isBold: Boolean = false,
) {
  Column(
    modifier = Modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(2.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall.copy(
        fontWeight = if (isBold) FontWeight.Bold else FontWeight.Medium,
      ),
      color = if (isBold) TextPrimary else TextMuted,
      softWrap = true,
    )
    Text(
      text = value,
      style = if (isBold) QuantMetricNumberStyle else QuantCaptionNumberStyle,
      color = valueColor,
      softWrap = true,
    )
  }
}

@Composable
private fun PortfolioStatusPill(
  text: String,
  color: androidx.compose.ui.graphics.Color,
  background: androidx.compose.ui.graphics.Color,
  withDot: Boolean = false,
) {
  Row(
    modifier = Modifier
      .clip(RoundedCornerShape(QuantRadius.pill))
      .background(background)
      .padding(horizontal = 8.dp, vertical = 3.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    if (withDot) {
      Box(
        modifier = Modifier
          .size(6.dp)
          .clip(CircleShape)
          .background(color),
      )
    }
    Text(
      text = text,
      style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = color,
      softWrap = true,
    )
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PortfolioAssetRow(line: PortfolioAssetLine) {
  val trendVal = if (line.floatingPnlValue != null && line.floatingPnlPct != null) line.floatingPnlValue else (line.change24hPct ?: 0.0)
  val trendColor = if (trendVal >= 0.0) BullishEmerald else BearishRose

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(quantInsetShape())
      .background(QuantColors.surfaceLevel2)
      .border(1.dp, QuantColors.hairline, quantInsetShape())
      .padding(QuantDimens.insetPadding()),
    verticalArrangement = Arrangement.spacedBy(QuantSpacing.xs),
  ) {
    FlowRow(
      horizontalArrangement = Arrangement.spacedBy(QuantSpacing.xs),
      verticalArrangement = Arrangement.spacedBy(QuantSpacing.xs),
      modifier = Modifier.fillMaxWidth(),
    ) {
      Text(
        text = line.asset,
        style = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(QuantRadius.pill))
          .background(CardSurface)
          .padding(horizontal = 7.dp, vertical = 2.dp),
      ) {
        Text(
          text = line.sourceLabel.replace("®", "Simulasi").trim(),
          style = MaterialTheme.typography.labelSmall,
          color = Ema21Cyan,
          softWrap = true,
        )
      }
      if (line.lockedQty > 0.0) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(2.dp),
          modifier = Modifier
            .clip(RoundedCornerShape(QuantRadius.chip))
            .background(AmberSignalSoft)
            .padding(horizontal = 5.dp, vertical = 2.dp),
        ) {
          Icon(
            imageVector = Icons.Default.Lock,
            contentDescription = "Saldo terkunci di order",
            tint = AmberSignal,
            modifier = Modifier.size(10.dp),
          )
          Text(
            text = "Lock",
            style = MaterialTheme.typography.labelSmall,
            color = AmberSignal,
          )
        }
      }
    }

    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = "Qty: ${CurrencyFormatter.formatCoinQty(line.quantity)} ${line.asset}",
        style = QuantCaptionNumberStyle,
        color = TextSecondary,
        softWrap = true,
      )
      val priceInfo = if (line.livePrice > 0.0) {
        val entryPart = line.entryPrice?.let { "Entry ${CurrencyFormatter.formatPrice(it, line.quoteCurrency)} · " }.orEmpty()
        "${entryPart}Live ${CurrencyFormatter.formatPrice(line.livePrice, line.quoteCurrency)}"
      } else {
        line.pair
      }
      Text(
        text = priceInfo,
        style = QuantCaptionNumberStyle,
        color = TextMuted,
        softWrap = true,
      )
    }

    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text("Nilai Pasar", style = MaterialTheme.typography.labelSmall, color = TextMuted)
      Text(
        text = if (line.livePrice > 0.0) {
          CurrencyFormatter.formatPrice(line.marketValue, line.quoteCurrency)
        } else {
          "Harga belum tersedia"
        },
        style = QuantMetricNumberStyle,
        color = TextPrimary,
        softWrap = true,
      )
      if (line.floatingPnlValue != null && line.floatingPnlPct != null) {
        Text(
          text = "PnL ${CurrencyFormatter.formatSignedMoney(line.floatingPnlValue, line.quoteCurrency)} (${CurrencyFormatter.formatSignedPercent(line.floatingPnlPct)})",
          style = QuantCaptionNumberStyle,
          color = trendColor,
          softWrap = true,
        )
      } else if (line.change24hPct != null) {
        Text(
          text = "24j: ${CurrencyFormatter.formatSignedPercent(line.change24hPct)}",
          style = QuantCaptionNumberStyle,
          color = trendColor,
          softWrap = true,
        )
      }
    }
  }
}
