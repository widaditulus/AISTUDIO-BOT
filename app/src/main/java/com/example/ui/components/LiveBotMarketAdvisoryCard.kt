package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.QueryStats
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.example.model.BotStrategyAdvisory
import com.example.model.MarketRegime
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
import com.example.ui.theme.Ema200Violet
import com.example.ui.theme.MonoTabularStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.CurrencyFormatter

@Composable
fun LiveBotMarketAdvisoryCard(
  advisory: BotStrategyAdvisory?,
  isLiveMode: Boolean,
  isRefreshing: Boolean,
  onRefreshAdvisory: () -> Unit,
  onApplyRecommendedStrategy: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var showDeepTechnicals by remember { mutableStateOf(true) }

  val regimeColor = when (advisory?.marketRegime) {
    MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH -> BullishEmerald
    MarketRegime.SIDEWAYS_RANGING -> AmberSignal
    MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND -> BearishRose
    null -> Ema21Cyan
  }
  val regimeBg = when (advisory?.marketRegime) {
    MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH -> BullishEmeraldSoft
    MarketRegime.SIDEWAYS_RANGING -> AmberSignalSoft
    MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND -> BearishRoseSoft
    null -> ElevatedSurface
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(ElevatedSurface)
      .padding(12.dp)
      .testTag("bot_live_market_advisory_card"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Header Row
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
          imageVector = Icons.Default.QueryStats,
          contentDescription = null,
          tint = Ema21Cyan,
          modifier = Modifier.size(18.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
          Text(
            text = "Masukan Pasar & Analisa Mendalam",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(50))
              .background(if (isLiveMode) AmberSignalSoft else CardSurface)
              .padding(horizontal = 8.dp, vertical = 2.dp),
          ) {
            Text(
              text = if (isLiveMode) "Akun Asli · Modal Nyata" else "Mode Simulasi",
              style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = if (isLiveMode) AmberSignal else Ema21Cyan,
            )
          }
        }
      }

      IconButton(
        onClick = onRefreshAdvisory,
        enabled = !isRefreshing,
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .testTag("bot_advisory_refresh_button"),
      ) {
        if (isRefreshing) {
          CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = Ema21Cyan,
          )
        } else {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Perbarui Analisa Pasar Bot",
            tint = Ema21Cyan,
            modifier = Modifier.size(19.dp),
          )
        }
      }
    }

    if (advisory == null) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(9.dp))
          .background(CardSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Text(
          text = if (isRefreshing) {
            "Sedang menarik candle & menghitung EMA/RSI/MACD/Bollinger untuk pair bot..."
          } else {
            "Analisa pasar terkini untuk pair target bot belum dimuat."
          },
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
        if (!isRefreshing) {
          OutlinedButton(
            onClick = onRefreshAdvisory,
            border = BorderStroke(1.dp, Ema21Cyan),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .testTag("bot_advisory_load_button"),
          ) {
            Text(
              text = "Muat Analisa Pasar Sekarang",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = Ema21Cyan,
            )
          }
        }
      }
      return@Column
    }

    // Live Snapshot Strip
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(CardSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
        .padding(horizontal = 10.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "${advisory.symbol} · ${advisory.exchange.displayName}",
          style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = "Harga Live: ${CurrencyFormatter.formatPrice(advisory.livePrice, advisory.quoteCurrency)}",
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
          color = Ema21Cyan, softWrap = true,
        )
      }

      Column(
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = Modifier.weight(0.9f, fill = false),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(regimeBg)
            .border(1.dp, regimeColor.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
          Text(
            text = advisory.marketRegime.labelId,
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = regimeColor, softWrap = true,
          )
        }
        Text(
          text = "Konfluensi: ${if (advisory.confluenceScore >= 0) "+" else ""}${advisory.confluenceScore}/100",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = regimeColor,
          maxLines = 1,
        )
      }
    }

    if (advisory.shouldPauseAggressiveBuy) {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(8.dp))
          .background(BearishRoseSoft)
          .border(1.dp, BearishRose.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
          .padding(9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
      ) {
        Icon(
          imageVector = Icons.Default.WarningAmber,
          contentDescription = null,
          tint = BearishRose,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Peringatan Modal Nyata: Tekanan turun masih dominan. Hindari strategi agresif — batasi porsi 50% dan utamakan konfirmasi support kuat.",
          style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
          color = BearishRose,
        )
      }
    }

    // Market Condition & Forward Outlook
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(CardSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      Text(
        text = "Kondisi Pasar Terkini & Prospek Kedepan",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = Ema21Cyan,
      )
      Text(
        text = advisory.marketConditionSummaryId,
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
      )
      Text(
        text = advisory.forwardOutlookId,
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    }

    // Collapsible Deep Technical Analysis Header
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .clip(RoundedCornerShape(9.dp))
        .background(CardSurface)
        .border(1.dp, BorderHighlight, RoundedCornerShape(9.dp))
        .clickable { showDeepTechnicals = !showDeepTechnicals }
        .padding(horizontal = 10.dp, vertical = 8.dp)
        .testTag("bot_advisory_deep_ta_toggle"),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = "Analisa Teknikal Mendalam & Skenario Harga",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = "EMA 9/21/50/200 · RSI 14 · MACD · Bollinger · ATR · S/R · H4/D1",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
      }
      Icon(
        imageVector = if (showDeepTechnicals) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
        contentDescription = if (showDeepTechnicals) "Sembunyikan Analisa Teknikal" else "Tampilkan Analisa Teknikal",
        tint = Ema21Cyan,
      )
    }

    AnimatedVisibility(visible = showDeepTechnicals) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(9.dp))
          .background(CardSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
      ) {
        DeepTaMetricRow(
          label = "Makro 4H / 1D",
          value = "${advisory.h4DirectionLabel} • ${advisory.d1DirectionLabel}",
          valueColor = Ema200Violet,
        )
        DeepTaMetricRow(
          label = "ADX (14) Kekuatan Tren",
          value = "${CurrencyFormatter.formatDecimal(advisory.adx14, 1)} (${if (advisory.adx14 >= 25.0) "Tren Terarah" else "Moderasi / Range"})",
          valueColor = if (advisory.adx14 >= 25.0) BullishEmerald else AmberSignal,
        )
        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
        DeepTaMetricRow(
          label = "Struktur EMA 9/21/50/200",
          value = advisory.emaStructureLabel,
          valueColor = if (advisory.emaStructureLabel.contains("UP", true) || advisory.emaStructureLabel.contains("BULL", true)) {
            BullishEmerald
          } else if (advisory.emaStructureLabel.contains("DOWN", true) || advisory.emaStructureLabel.contains("BEAR", true)) {
            BearishRose
          } else {
            AmberSignal
          },
        )
        Text(
          text = advisory.emaDetailId,
          style = MaterialTheme.typography.bodySmall,
          color = TextMuted,
        )
        DeepTaMetricRow(
          label = "RSI (14)",
          value = "${CurrencyFormatter.formatDecimal(advisory.rsi14, 1)} · ${advisory.rsiStatusLabel}",
          valueColor = when {
            advisory.rsi14 <= 35.0 -> BullishEmerald
            advisory.rsi14 >= 70.0 -> BearishRose
            else -> Ema21Cyan
          },
        )
        DeepTaMetricRow(
          label = "Momentum MACD",
          value = advisory.macdStatusLabel,
          valueColor = if (advisory.macdStatusLabel.contains("BULL", true)) BullishEmerald else BearishRose,
        )
        Text(
          text = advisory.macdDetailId,
          style = MaterialTheme.typography.bodySmall,
          color = TextMuted,
        )
        DeepTaMetricRow(
          label = "Bollinger Bands & ATR",
          value = "${advisory.bbStatusLabel} (Width ${CurrencyFormatter.formatDecimal(advisory.bbWidthPct, 2)}% · ATR ${CurrencyFormatter.formatDecimal(advisory.atrPct, 2)}%)",
          valueColor = AmberSignal,
        )
        DeepTaMetricRow(
          label = "Volume Spike",
          value = "${CurrencyFormatter.formatDecimal(advisory.volumeSpikeRatio, 2)}x rata-rata",
          valueColor = if (advisory.volumeSpikeRatio >= 1.2) BullishEmerald else TextSecondary,
        )
        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
        DeepTaMetricRow(
          label = "Support Terdekat",
          value = "${CurrencyFormatter.formatPrice(advisory.nearestSupport, advisory.quoteCurrency)} (-${CurrencyFormatter.formatDecimal(advisory.supportDistancePct, 2)}%)",
          valueColor = BullishEmerald,
        )
        DeepTaMetricRow(
          label = "Resistance Terdekat",
          value = "${CurrencyFormatter.formatPrice(advisory.nearestResistance, advisory.quoteCurrency)} (+${CurrencyFormatter.formatDecimal(advisory.resistanceDistancePct, 2)}%)",
          valueColor = BearishRose,
        )
        DeepTaMetricRow(
          label = "Batas Impas Fee (BEP)",
          value = "+${CurrencyFormatter.formatFeePercent(advisory.breakEvenGainPct)}%",
          valueColor = AmberSignal,
        )

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(BullishEmeraldSoft)
            .border(1.dp, BullishEmerald.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(8.dp),
        ) {
          Text(
            text = advisory.bullishScenarioId,
            style = MaterialTheme.typography.bodySmall,
            color = BullishEmerald,
          )
        }

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(BearishRoseSoft)
            .border(1.dp, BearishRose.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(8.dp),
        ) {
          Text(
            text = advisory.bearishScenarioId,
            style = MaterialTheme.typography.bodySmall,
            color = BearishRose,
          )
        }
      }
    }

    // Strategy Recommendation & Risk Advice Box
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(if (advisory.isCurrentStrategyAligned) BullishEmeraldSoft else AmberSignalSoft)
        .border(
          width = 1.dp,
          color = if (advisory.isCurrentStrategyAligned) BullishEmerald.copy(alpha = 0.7f) else AmberSignal.copy(alpha = 0.75f),
          shape = RoundedCornerShape(10.dp),
        )
        .padding(10.dp),
      verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          modifier = Modifier.weight(1f).padding(end = 6.dp),
        ) {
          Icon(
            imageVector = if (advisory.isCurrentStrategyAligned) Icons.Default.CheckCircle else Icons.Default.AutoAwesome,
            contentDescription = null,
            tint = if (advisory.isCurrentStrategyAligned) BullishEmerald else AmberSignal,
            modifier = Modifier.size(18.dp),
          )
          Text(
            text = "Saran Strategi: ${advisory.recommendedStrategy.shortNumberLabel} (${advisory.recommendedStrategy.titleId})",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
        }

        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(CardSurface)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            text = if (advisory.isCurrentStrategyAligned) "SESUAI" else "DISARANKAN",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (advisory.isCurrentStrategyAligned) BullishEmerald else AmberSignal,
          )
        }
      }

      Text(
        text = advisory.recommendationReasonId,
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
      )

      Text(
        text = "Manajemen Risiko Disarankan: ${advisory.riskManagementAdviceId}",
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
        color = TextSecondary,
      )

      Text(
        text = "Preset: TF ${advisory.recommendedEntryTimeframe.key} · TP +${CurrencyFormatter.formatDecimal(advisory.recommendedTakeProfitPct, 2)}% · SL -${CurrencyFormatter.formatDecimal(advisory.recommendedStopLossPct, 2)}% · Modal ${advisory.recommendedCapitalAllocationPct}% · Max ${advisory.recommendedMaxPositions} Pos",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        color = if (advisory.isCurrentStrategyAligned) BullishEmerald else AmberSignal,
      )

      Button(
        onClick = onApplyRecommendedStrategy,
        colors = ButtonDefaults.buttonColors(
          containerColor = if (advisory.isCurrentStrategyAligned) BullishEmerald else AmberSignal,
          contentColor = ObsidianBg,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        shape = RoundedCornerShape(9.dp),
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .testTag("apply_recommended_strategy_button"),
      ) {
        Icon(imageVector = Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = if (advisory.isCurrentStrategyAligned) {
            "Sinkronkan Parameter Risiko & TP/SL Disarankan"
          } else {
            "Terapkan ${advisory.recommendedStrategy.shortNumberLabel} & Manajemen Risiko"
          },
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), softWrap = true,
        )
      }
    }
  }
}

@Composable
private fun DeepTaMetricRow(
  label: String,
  value: String,
  valueColor: Color,
) {
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.Top,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.bodySmall,
      color = TextMuted,
      modifier = Modifier.weight(0.9f).padding(end = 8.dp),
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
      color = valueColor,
      modifier = Modifier.weight(1.1f),
    )
  }
}
