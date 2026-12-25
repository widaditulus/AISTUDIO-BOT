package com.example.ui.components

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import com.example.model.ScalpingStrategy
import com.example.model.StrategyPerformanceStats
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.AmberSignalSoft
import com.example.ui.theme.BearishRose
import com.example.ui.theme.BearishRoseSoft
import com.example.ui.theme.BorderHighlight
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.BullishEmerald
import com.example.ui.theme.BullishEmeraldSoft
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.Ema21Cyan
import com.example.ui.theme.MonoTabularStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.CurrencyFormatter

@Composable
fun SmartMarketRegimeAlertBanner(
  activeSymbol: String,
  currentStrategy: ScalpingStrategy,
  onSwitchToStrategy4: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(AmberSignalSoft)
      .border(1.dp, AmberSignal.copy(alpha = 0.75f), RoundedCornerShape(12.dp))
      .padding(10.dp)
      .testTag("smart_market_regime_alert"),
    verticalArrangement = Arrangement.spacedBy(7.dp),
  ) {
    Row(
      verticalAlignment = Alignment.Top,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Icon(
        imageVector = Icons.Default.WarningAmber,
        contentDescription = "Peringatan Rezim Pasar",
        tint = AmberSignal,
        modifier = Modifier.size(20.dp),
      )
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "Peringatan Rezim Pasar 1D: BEARISH / DOWNTREND",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = AmberSignal,
        )
        Text(
          text = "Pair aktif $activeSymbol sedang Bearish di timeframe 1D. ${currentStrategy.shortNumberLabel} (${currentStrategy.titleId}) berisiko false breakout.",
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      }
    }

    Button(
      onClick = onSwitchToStrategy4,
      colors = ButtonDefaults.buttonColors(
        containerColor = AmberSignal,
        contentColor = ObsidianBg,
      ),
      contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
      shape = RoundedCornerShape(9.dp),
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .testTag("switch_to_strategy_4_button"),
    ) {
      Icon(
        imageVector = Icons.Default.Bolt,
        contentDescription = null,
        modifier = Modifier.size(16.dp),
      )
      Spacer(modifier = Modifier.width(6.dp))
      Text(
        text = "Beralih ke Strategi 4 (Bearish Defensif)",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
      )
    }
  }
}

@Composable
fun ScalpingStrategyGrid2x2(
  selectedStrategy: ScalpingStrategy,
  targetExchange: Exchange,
  strategyStats: Map<ScalpingStrategy, StrategyPerformanceStats>,
  onSelectStrategy: (ScalpingStrategy) -> Unit,
  primaryPair: String = targetExchange.pairs.first(),
  recommendedStrategy: ScalpingStrategy? = null,
  modifier: Modifier = Modifier,
) {
  val strategies = ScalpingStrategy.entries
  val quote = targetExchange.quoteCurrencyForPair(primaryPair)

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(7.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Pilih Strategi Scalping (Auto-Preset)",
        style = MaterialTheme.typography.labelMedium,
        color = TextMuted,
      )
      Text(
        text = "${targetExchange.displayName} · ${selectedStrategy.capitalAllocationPct}% Modal",
        style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
        color = Ema21Cyan,
      )
    }

    // Row 1: Strategy 1 & Strategy 2
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Max),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      strategies.take(2).forEach { strategy ->
        StrategyPresetCard(
          strategy = strategy,
          selected = strategy == selectedStrategy,
          isRecommended = strategy == recommendedStrategy,
          targetExchange = targetExchange,
          quoteCurrency = quote,
          perf = strategyStats[strategy] ?: StrategyPerformanceStats(),
          onClick = { onSelectStrategy(strategy) },
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        )
      }
    }

    // Row 2: Strategy 3 & Strategy 4
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Max),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      strategies.drop(2).take(2).forEach { strategy ->
        StrategyPresetCard(
          strategy = strategy,
          selected = strategy == selectedStrategy,
          isRecommended = strategy == recommendedStrategy,
          targetExchange = targetExchange,
          quoteCurrency = quote,
          perf = strategyStats[strategy] ?: StrategyPerformanceStats(),
          onClick = { onSelectStrategy(strategy) },
          modifier = Modifier
            .weight(1f)
            .fillMaxHeight(),
        )
      }
    }

    // Active strategy rule summary strip
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderHighlight, RoundedCornerShape(9.dp))
        .padding(9.dp),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Logika ${selectedStrategy.shortNumberLabel}",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = strategyAccentColor(selectedStrategy),
        )
        Text(
          text = "TF ${selectedStrategy.entryTimeframe.key} · TP ${selectedStrategy.tpFor(targetExchange)}% / SL ${selectedStrategy.slFor(targetExchange)}%",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
      }
      Text(
        text = selectedStrategy.logicSummaryId,
        style = MaterialTheme.typography.bodySmall,
        color = TextSecondary,
      )
    }
  }
}

@Composable
private fun StrategyPresetCard(
  strategy: ScalpingStrategy,
  selected: Boolean,
  isRecommended: Boolean,
  targetExchange: Exchange,
  quoteCurrency: String,
  perf: StrategyPerformanceStats,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val accentColor = strategyAccentColor(strategy)
  val badgeSoftColor = strategySoftColor(strategy)
  val netPnl = if (quoteCurrency == "IDR") perf.netPnlIdr else perf.netPnlUsdt
  val pnlColor = if (netPnl >= 0.0) BullishEmerald else BearishRose

  Column(
    modifier = modifier
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(10.dp))
      .background(if (selected) badgeSoftColor else ElevatedSurface)
      .border(
        width = if (selected) 1.5.dp else 1.dp,
        color = if (selected) accentColor else if (isRecommended) AmberSignal.copy(alpha = 0.65f) else BorderSubtle,
        shape = RoundedCornerShape(10.dp),
      )
      .clickable(onClick = onClick)
      .padding(9.dp)
      .testTag("strategy_card_${strategy.id}"),
    verticalArrangement = Arrangement.SpaceBetween,
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = strategy.shortNumberLabel,
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = if (selected) accentColor else TextSecondary,
            softWrap = true,
          )
          if (isRecommended) {
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .background(AmberSignalSoft)
                .border(1.dp, AmberSignal.copy(alpha = 0.7f), RoundedCornerShape(4.dp))
                .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
              Text(
                text = "SARAN",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = AmberSignal,
                softWrap = false,
              )
            }
          }
        }
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(badgeSoftColor)
            .padding(horizontal = 7.dp, vertical = 3.dp),
        ) {
          Text(
            text = strategy.badge,
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = accentColor,
            softWrap = true,
            maxLines = 2,
          )
        }
      }

      Text(
        text = strategy.titleId,
        style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
        color = TextPrimary, softWrap = true,
      )

      Text(
        text = "TP ${strategy.tpFor(targetExchange)}% · SL ${strategy.slFor(targetExchange)}% · ${strategy.capitalAllocationPct}%",
        style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
        color = TextSecondary, softWrap = true,
      )
    }

    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
      Spacer(modifier = Modifier.height(3.dp))
      HorizontalDivider(color = BorderHighlight, thickness = 1.dp)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "${perf.tradesCount} Trade · WR ${CurrencyFormatter.formatDecimal(perf.winRatePercent, 0)}%",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
          color = TextSecondary, softWrap = true,
        )
      }
      Text(
        text = "Net: ${CurrencyFormatter.formatSignedMoney(netPnl, quoteCurrency)}",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        color = if (perf.tradesCount == 0) TextSecondary else pnlColor, softWrap = true,
      )
    }
  }
}

private fun strategyAccentColor(strategy: ScalpingStrategy): Color = when (strategy) {
  ScalpingStrategy.MOMENTUM_IMPULSE -> BullishEmerald
  ScalpingStrategy.EMA_PULLBACK_TREND -> Ema21Cyan
  ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE -> AmberSignal
  ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE -> BearishRose
}

private fun strategySoftColor(strategy: ScalpingStrategy): Color = when (strategy) {
  ScalpingStrategy.MOMENTUM_IMPULSE -> BullishEmeraldSoft
  ScalpingStrategy.EMA_PULLBACK_TREND -> Color(0xFF102A38)
  ScalpingStrategy.OVERSOLD_SUPPORT_BOUNCE -> AmberSignalSoft
  ScalpingStrategy.BEARISH_CAPITULATION_BOUNCE -> BearishRoseSoft
}
