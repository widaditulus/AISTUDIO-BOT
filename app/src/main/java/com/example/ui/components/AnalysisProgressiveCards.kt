package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Percent
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BearishDipBounceGuide
import com.example.model.ChartTimeframe
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.ImmutableFeeSpec
import com.example.model.LongTermTrend
import com.example.model.MacdTrend
import com.example.model.MacroDirection
import com.example.model.MacroTimeframe
import com.example.model.MarketAnalysisState
import com.example.model.MarketMakerSide
import com.example.model.MarketMakerSpotPlan
import com.example.model.PendingOrder
import com.example.model.MarketMovementAlarm
import com.example.model.MarketMovementAlarmType
import com.example.model.MarketRegime
import com.example.model.MomentumDirection
import com.example.model.MultiTimeframeSetup
import com.example.model.OpportunityActionPlan
import com.example.model.ProjectionHorizon
import com.example.model.ShortTermMomentum
import com.example.model.ShortTimeframe
import com.example.model.SignalAuditStatus
import com.example.model.SignalHistoryEntry
import com.example.model.StrategicCoinSignalDetail
import com.example.model.StrategyAccuracyRow
import com.example.model.StrategyEligibilityStatus
import com.example.model.TechnicalBreakdown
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
import com.example.ui.theme.Ema21CyanSoft
import com.example.ui.theme.MonoTabularStyle
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.util.CurrencyFormatter
import com.example.util.RrTargetCalculator
import androidx.compose.ui.text.input.KeyboardType
import java.util.Locale

@Composable
fun MassiveMovementAlarmStrip(
  exchange: Exchange,
  alarms: List<MarketMovementAlarm>,
  onSelectAlarm: (MarketMovementAlarm) -> Unit,
  onDismissAlarm: (String) -> Unit,
  onOpenAlertSettings: () -> Unit = {},
  readAlarmIds: Set<String> = emptySet(),
  onMarkAlarmRead: (String) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  if (alarms.isEmpty()) return

  var visibleCount by rememberSaveable(alarms.size) { mutableIntStateOf(50) }
  val visibleAlarms = remember(alarms, visibleCount) { alarms.take(visibleCount) }
  val unreadCount = remember(alarms, readAlarmIds) { alarms.count { it.id !in readAlarmIds } }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(CardSurface)
      .border(1.dp, AmberSignal.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
      .padding(10.dp)
      .testTag("movement_alarm_strip"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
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
          imageVector = Icons.Default.NotificationsActive,
          contentDescription = "Alarm Momentum, RSI & Breakout",
          tint = AmberSignal,
          modifier = Modifier.size(16.dp),
        )
        Column {
          Text(
            text = "Alarm Momentum, RSI & Breakout (${alarms.size})",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary, softWrap = true,
          )
          if (unreadCount > 0) {
            Text(
              text = "$unreadCount belum dibaca • Ketuk kartu untuk detail",
              style = MaterialTheme.typography.labelSmall,
              color = Ema21Cyan,
            )
          }
        }
      }
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(8.dp))
          .background(AmberSignalSoft)
          .border(1.dp, AmberSignal.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
          .clickable(onClick = onOpenAlertSettings)
          .padding(horizontal = 10.dp, vertical = 6.dp)
          .testTag("alarm_strip_settings_button"),
      ) {
        Icon(
          imageVector = Icons.Default.Tune,
          contentDescription = "Atur Ambang Alarm",
          tint = AmberSignal,
          modifier = Modifier.size(14.dp),
        )
        Text(
          text = "Atur",
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = AmberSignal,
        )
      }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      visibleAlarms.forEach { alarm ->
        val isUnread = alarm.id !in readAlarmIds
        var expanded by rememberSaveable(alarm.id) { mutableStateOf(false) }
        val (accent, softBg, isUpwardIcon) = when (alarm.type) {
          MarketMovementAlarmType.SHARP_SURGE -> Triple(BullishEmerald, BullishEmeraldSoft, true)
          MarketMovementAlarmType.RSI_OVERSOLD -> Triple(BullishEmerald, BullishEmeraldSoft, true)
          MarketMovementAlarmType.PRICE_BREAKOUT -> Triple(Ema21Cyan, Ema21CyanSoft, true)
          MarketMovementAlarmType.RSI_OVERBOUGHT -> Triple(AmberSignal, AmberSignalSoft, false)
          MarketMovementAlarmType.SHARP_DROP -> Triple(BearishRose, BearishRoseSoft, false)
        }
        val alarmExchange = alarm.exchange
        val quote = alarmExchange.quoteCurrencyForPair(alarm.symbol).ifBlank { exchange.quoteCurrency }
        val displayPct = if (kotlin.math.abs(alarm.rapidDeltaPct) >= 1.0 && kotlin.math.abs(alarm.change24hPct) < 6.0) {
          alarm.rapidDeltaPct
        } else {
          alarm.change24hPct
        }

        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CardSurface)
            .border(
              width = 1.dp,
              color = if (isUnread) accent.copy(alpha = 0.55f) else BorderSubtle,
              shape = RoundedCornerShape(10.dp),
            )
            .clickable {
              expanded = !expanded
              if (isUnread) onMarkAlarmRead(alarm.id)
            }
            .testTag("movement_alarm_card_${alarm.exchange.id}_${alarm.symbol}"),
        ) {
          // 3.dp crisp left accent stripe instead of solid neon background wash
          Box(
            modifier = Modifier
              .width(3.dp)
              .heightIn(min = 56.dp)
              .background(if (isUnread) accent else accent.copy(alpha = 0.35f)),
          )
          Column(
            modifier = Modifier
              .weight(1f)
              .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
          ) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f),
              ) {
                if (isUnread) {
                  Box(
                    modifier = Modifier
                      .size(6.dp)
                      .clip(CircleShape)
                      .background(accent),
                  )
                }
                Icon(
                  imageVector = if (isUpwardIcon) Icons.AutoMirrored.Filled.TrendingUp else Icons.AutoMirrored.Filled.TrendingDown,
                  contentDescription = alarm.type.labelId,
                  tint = accent,
                  modifier = Modifier.size(16.dp),
                )
              Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                  text = "${alarm.symbol} · ${alarmExchange.displayName}",
                  style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                  color = TextPrimary,
                  softWrap = true,
                )
                Text(
                  text = buildString {
                    append(alarm.type.labelId)
                    if (alarm.rsi14 != null) {
                      append(" · RSI ${String.format(Locale.US, "%.1f", alarm.rsi14)}")
                    }
                  },
                  style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                  color = accent,
                  softWrap = true,
                )
              }
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
              Column(horizontalAlignment = Alignment.End) {
                Text(
                  text = CurrencyFormatter.formatPrice(alarm.livePrice, quote),
                  style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                  color = TextPrimary,
                )
                Text(
                  text = CurrencyFormatter.formatSignedPercent(displayPct),
                  style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                  color = accent,
                )
              }
              IconButton(
                onClick = {
                  expanded = !expanded
                  if (isUnread) onMarkAlarmRead(alarm.id)
                },
                modifier = Modifier.minimumInteractiveComponentSize(),
              ) {
                Icon(
                  imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                  contentDescription = if (expanded) "Ringkas Alarm" else "Detail Alarm",
                  tint = TextSecondary,
                  modifier = Modifier.size(18.dp),
                )
              }
              IconButton(
                onClick = { onDismissAlarm(alarm.id) },
                modifier = Modifier.minimumInteractiveComponentSize(),
              ) {
                Icon(
                  imageVector = Icons.Default.Close,
                  contentDescription = "Tutup Alarm",
                  tint = TextSecondary,
                  modifier = Modifier.size(16.dp),
                )
              }
            }
          }

          AnimatedVisibility(visible = expanded) {
            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp, bottom = 4.dp),
              verticalArrangement = Arrangement.spacedBy(7.dp),
            ) {
              HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
              Text(
                text = alarm.reasonId,
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
              )
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                OutlinedButton(
                  onClick = {
                    if (isUnread) onMarkAlarmRead(alarm.id)
                    onSelectAlarm(alarm)
                  },
                  border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.8f)),
                  contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                  shape = RoundedCornerShape(8.dp),
                  modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .testTag("alarm_load_coin_${alarm.exchange.id}_${alarm.symbol}"),
                ) {
                  Text(
                    text = "Buka pair (${alarm.symbol})",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = accent, softWrap = true,
                  )
                }
                if (isUnread) {
                  OutlinedButton(
                    onClick = { onMarkAlarmRead(alarm.id) },
                    border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Default.CheckCircle,
                      contentDescription = "Tandai dibaca",
                      tint = TextSecondary,
                      modifier = Modifier.size(14.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                      text = "Dibaca",
                      style = MaterialTheme.typography.labelSmall,
                      color = TextSecondary,
                    )
                  }
                }
              }
            }
          }
        }
      }
      }

      if (alarms.size > visibleAlarms.size) {
        OutlinedButton(
          onClick = { visibleCount += 50 },
          shape = RoundedCornerShape(8.dp),
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag("alarm_load_more_button"),
        ) {
          Text(
            text = "Muat lebih banyak (+${minOf(50, alarms.size - visibleAlarms.size)} dari ${alarms.size - visibleAlarms.size} tersisa)",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
        }
      }
    }
  }
}

@Composable
fun MarketRegimeStyleBanner(
  regime: MarketRegime,
  recommendedStyle: String,
  plan: OpportunityActionPlan,
  quoteCurrency: String,
  livePrice: Double,
  modifier: Modifier = Modifier,
) {
  val accent = when (regime) {
    MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH -> BullishEmerald
    MarketRegime.SIDEWAYS_RANGING -> AmberSignal
    MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND -> BearishRose
  }
  val bg = when (regime) {
    MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH -> BullishEmeraldSoft
    MarketRegime.SIDEWAYS_RANGING -> AmberSignalSoft
    MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND -> BearishRoseSoft
  }
  val entryDiscountPct = if (livePrice > 0.0) {
    (((livePrice - plan.buyPullbackPrice) / livePrice) * 100.0).coerceAtLeast(0.0)
  } else {
    0.0
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(bg)
      .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
      .padding(horizontal = 10.dp, vertical = 8.dp)
      .testTag("market_regime_style_banner"),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Rezim: ${regime.labelId}",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = accent,
        modifier = Modifier.weight(1f).padding(end = 8.dp),
      )
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(5.dp))
          .background(ElevatedSurface.copy(alpha = 0.85f))
          .border(1.dp, accent.copy(alpha = 0.4f), RoundedCornerShape(5.dp))
          .padding(horizontal = 6.dp, vertical = 2.dp),
      ) {
        val rrText = if (plan.isNoTradeZone) {
          "NO-TRADE"
        } else {
          val actual = CurrencyFormatter.formatDecimal(plan.riskRewardRatio, 2)
          "R:R 1:$actual"
        }
        Text(
          text = rrText,
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = if (plan.isNoTradeZone) BearishRose else accent,
          softWrap = false,
          maxLines = 1,
        )
      }
    }
    Text(
      text = recommendedStyle,
      style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
      color = TextPrimary,
    )

    // Compact quick-glance levels (wraps cleanly on narrow screens)
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(7.dp))
        .background(ElevatedSurface.copy(alpha = 0.88f))
        .border(1.dp, accent.copy(alpha = 0.35f), RoundedCornerShape(7.dp))
        .padding(horizontal = 8.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      Text(
        text = "${if (plan.isNoTradeZone) "Pantau Bawah" else "Entry"} ${CurrencyFormatter.formatPrice(plan.buyPullbackPrice, quoteCurrency)} (-${CurrencyFormatter.formatDecimal(entryDiscountPct, 2)}%)",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
        color = Ema21Cyan,
        softWrap = true,
      )
      Text(
        text = "TP ${CurrencyFormatter.formatPrice(plan.targetTakeProfitPrice, quoteCurrency)}",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        color = BullishEmerald,
        softWrap = true,
      )
    }
  }
}

@Composable
fun AnalisaRingkasWithStrategyCard(
  analysis: MarketAnalysisState,
  onSelectChartTf: (ChartTimeframe) -> Unit = {},
  onSelectMacroTf: (MacroTimeframe) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  var strategyExpanded by rememberSaveable(analysis.symbol, analysis.exchange.id) { mutableStateOf(false) }
  val detail = analysis.strategicDetail

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("analisa_ringkas_card"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Icon(
        imageVector = Icons.Default.AutoAwesome,
        contentDescription = "Analisa Ringkas",
        tint = Ema21Cyan,
        modifier = Modifier.size(16.dp),
      )
      Text(
        text = "Analisa Ringkas",
        style = MaterialTheme.typography.titleSmall,
        color = Ema21Cyan,
      )
    }

    Text(
      text = analysis.summaryId,
      style = MaterialTheme.typography.bodyMedium,
      color = TextPrimary,
    )

    if (detail != null) {
      HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(9.dp))
          .background(ElevatedSurface)
          .border(1.dp, Ema21Cyan.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
          .clickable { strategyExpanded = !strategyExpanded }
          .padding(horizontal = 10.dp, vertical = 8.dp)
          .testTag("analisa_ringkas_strategy_dropdown"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Analisa Strategis & Arah Sinyal (${analysis.symbol})",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
            softWrap = true,
          )
          Text(
            text = detail.signalDirectionHeadline,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            softWrap = true,
          )
        }
        Icon(
          imageVector = if (strategyExpanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
          contentDescription = if (strategyExpanded) "Tutup analisa strategis" else "Buka analisa strategis",
          tint = Ema21Cyan,
        )
      }

      AnimatedVisibility(
        visible = strategyExpanded,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
      ) {
        StrategicCoinSignalContent(
          analysis = analysis,
          detail = detail,
          onSelectChartTf = onSelectChartTf,
          onSelectMacroTf = onSelectMacroTf,
        )
      }
    }
  }
}

@Composable
private fun StrategicCoinSignalContent(
  analysis: MarketAnalysisState,
  detail: StrategicCoinSignalDetail,
  onSelectChartTf: (ChartTimeframe) -> Unit,
  onSelectMacroTf: (MacroTimeframe) -> Unit,
) {
  val quote = analysis.quoteCurrency
  val plan = analysis.opportunityPlan
  val dirColor = when (analysis.marketRegime) {
    MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH -> BullishEmerald
    MarketRegime.SIDEWAYS_RANGING -> AmberSignal
    MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND -> BearishRose
  }

  var selectedTfKey by rememberSaveable(analysis.symbol, analysis.exchange.id) {
    mutableStateOf<String?>(null)
  }
  var selectedStance by rememberSaveable(analysis.symbol, analysis.exchange.id) {
    mutableStateOf<MarketMakerSide?>(null)
  }

  val orderedShortTfs = ShortTimeframe.entries.mapNotNull { analysis.shortTerm[it] }
  val selectedShortTf = orderedShortTfs.firstOrNull { it.timeframe.key.equals(selectedTfKey, ignoreCase = true) }
  val selectedMacroTfItem = analysis.longTerm.firstOrNull { it.timeframe.label.equals(selectedTfKey, ignoreCase = true) }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(9.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
      .padding(10.dp)
      .testTag("strategic_coin_detail_content"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // 1. Signal Direction Headline & Bias Strength
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
      Text(
        text = detail.signalDirectionHeadline,
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = dirColor,
      )
      Text(
        text = detail.signalBiasStrength,
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
        color = AmberSignal,
      )
    }

    // Interactive Beli vs Jual Pill Toggle
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      val buySelected = selectedStance == MarketMakerSide.BUY
      val sellSelected = selectedStance == MarketMakerSide.SELL
      Box(
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(7.dp))
          .background(if (buySelected) BullishEmerald.copy(alpha = 0.24f) else BullishEmeraldSoft)
          .border(
            width = if (buySelected) 1.5.dp else 1.dp,
            color = if (buySelected) BullishEmerald else BullishEmerald.copy(alpha = 0.45f),
            shape = RoundedCornerShape(7.dp),
          )
          .clickable {
            selectedStance = if (buySelected) null else MarketMakerSide.BUY
          }
          .padding(horizontal = 8.dp, vertical = 6.dp)
          .testTag("strategic_buy_pill"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Beli ${plan.buyOpportunityPct}% · Rencana Masuk",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = BullishEmerald, softWrap = true,
        )
      }
      Box(
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(7.dp))
          .background(if (sellSelected) BearishRose.copy(alpha = 0.24f) else BearishRoseSoft)
          .border(
            width = if (sellSelected) 1.5.dp else 1.dp,
            color = if (sellSelected) BearishRose else BearishRose.copy(alpha = 0.45f),
            shape = RoundedCornerShape(7.dp),
          )
          .clickable {
            selectedStance = if (sellSelected) null else MarketMakerSide.SELL
          }
          .padding(horizontal = 8.dp, vertical = 6.dp)
          .testTag("strategic_sell_pill"),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = "Jual ${plan.sellOpportunityPct}% · Target TP/SL",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = BearishRose, softWrap = true,
        )
      }
    }

    AnimatedVisibility(
      visible = selectedStance != null,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      selectedStance?.let { stance ->
        StrategicBuySellFocusPanel(
          side = stance,
          symbol = analysis.symbol,
          quoteCurrency = quote,
          plan = plan,
          makerPlan = analysis.marketMakerPlan,
        )
      }
    }

    // 2. Interactive Timeframe Alignment Strip (5m, 10m, 15m, 60m, 4H, 1D, 1W)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
      Text(
        text = "Ketuk Timeframe (5M–1W) untuk detail indikator & aksi:",
        style = MaterialTheme.typography.labelSmall,
        color = TextMuted,
      )
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        orderedShortTfs.forEach { st ->
          val key = st.timeframe.key.uppercase()
          val active = selectedTfKey.equals(key, ignoreCase = true)
          val c = when (st.direction) {
            MomentumDirection.BULLISH -> BullishEmerald
            MomentumDirection.BEARISH -> BearishRose
            MomentumDirection.NEUTRAL -> AmberSignal
          }
          val arrow = when (st.direction) {
            MomentumDirection.BULLISH -> "▲"
            MomentumDirection.BEARISH -> "▼"
            MomentumDirection.NEUTRAL -> "◆"
          }
          Box(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(6.dp))
              .background(if (active) c.copy(alpha = 0.28f) else c.copy(alpha = 0.14f))
              .border(
                width = if (active) 1.5.dp else 1.dp,
                color = if (active) c else c.copy(alpha = 0.5f),
                shape = RoundedCornerShape(6.dp),
              )
              .clickable {
                selectedTfKey = if (active) null else key
              }
              .padding(horizontal = 8.dp, vertical = 6.dp)
              .testTag("strategic_tf_chip_${st.timeframe.key}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "$key $arrow",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = c,
              maxLines = 1,
            )
          }
        }
        analysis.longTerm.forEach { lt ->
          val key = lt.timeframe.label
          val active = selectedTfKey.equals(key, ignoreCase = true)
          val c = when (lt.direction) {
            MacroDirection.UPTREND -> BullishEmerald
            MacroDirection.DOWNTREND -> BearishRose
            MacroDirection.RANGING -> AmberSignal
          }
          val arrow = when (lt.direction) {
            MacroDirection.UPTREND -> "▲"
            MacroDirection.DOWNTREND -> "▼"
            MacroDirection.RANGING -> "◆"
          }
          Box(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(6.dp))
              .background(if (active) c.copy(alpha = 0.28f) else c.copy(alpha = 0.14f))
              .border(
                width = if (active) 1.5.dp else 1.dp,
                color = if (active) c else c.copy(alpha = 0.5f),
                shape = RoundedCornerShape(6.dp),
              )
              .clickable {
                selectedTfKey = if (active) null else key
              }
              .padding(horizontal = 8.dp, vertical = 6.dp)
              .testTag("strategic_tf_chip_${lt.timeframe.apiValue}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "$key $arrow",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = c,
              maxLines = 1,
            )
          }
        }
      }
    }

    AnimatedVisibility(
      visible = selectedShortTf != null || selectedMacroTfItem != null,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      when {
        selectedShortTf != null -> StrategicShortTfDetailPanel(
          momentum = selectedShortTf,
          symbol = analysis.symbol,
          quoteCurrency = quote,
          plan = plan,
          onSwitchChartTf = onSelectChartTf,
        )
        selectedMacroTfItem != null -> StrategicMacroTfDetailPanel(
          trend = selectedMacroTfItem,
          symbol = analysis.symbol,
          quoteCurrency = quote,
          onSelectMacroTf = onSelectMacroTf,
          onSwitchChartTf = onSelectChartTf,
        )
      }
    }

    StrategicSectionBlock(
      title = "Penyelarasan Momentum & Makro (${analysis.symbol})",
      body = detail.shortVsMacroAlignment,
      accent = Ema21Cyan,
    )
    StrategicSectionBlock(
      title = "Struktur Harga & Indikator Utama",
      body = detail.trendStructureNarrative,
      accent = TextPrimary,
    )
    StrategicSectionBlock(
      title = detail.recommendedStrategyTitle,
      body = detail.primaryEntryPlanNarrative,
      accent = BullishEmerald,
    )
    StrategicSectionBlock(
      title = "Skenario Konfirmasi Breakout",
      body = detail.breakoutTriggerNarrative,
      accent = AmberSignal,
    )
    StrategicSectionBlock(
      title = "Skenario Pembatalan Sinyal & Batas Risiko",
      body = detail.riskInvalidationNarrative,
      accent = BearishRose,
    )
  }
}

@Composable
private fun StrategicBuySellFocusPanel(
  side: MarketMakerSide,
  symbol: String,
  quoteCurrency: String,
  plan: OpportunityActionPlan,
  makerPlan: MarketMakerSpotPlan,
) {
  val isBuy = side == MarketMakerSide.BUY
  val accent = if (isBuy) BullishEmerald else BearishRose
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .background(ElevatedSurface)
      .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
      .padding(9.dp)
      .testTag(if (isBuy) "strategic_buy_detail_panel" else "strategic_sell_detail_panel"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Text(
      text = if (isBuy) {
        "Fokus BELI $symbol (${if (plan.isNoTradeZone) "Mode Tahan / Antri Bawah" else "Entry Valid"})"
      } else {
        "Fokus JUAL & Take-Profit $symbol"
      },
      style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
      color = accent,
    )
    if (isBuy) {
      FeeStatRow(
        label = if (plan.isNoTradeZone) "Pantau Beli Bawah" else "Harga Masuk Ideal",
        value = CurrencyFormatter.formatPrice(plan.buyPullbackPrice, quoteCurrency),
        valueColor = Ema21Cyan,
      )
      FeeStatRow(
        label = "Konfirmasi Breakout",
        value = CurrencyFormatter.formatPrice(plan.buyBreakoutPrice, quoteCurrency),
        valueColor = AmberSignal,
      )
      makerPlan.buyZones.take(2).forEach { z ->
        FeeStatRow(
          label = z.label,
          value = "${CurrencyFormatter.formatPrice(z.price, quoteCurrency)} (-${CurrencyFormatter.formatDecimal(z.discountFromLivePct, 2)}%)",
          valueColor = TextPrimary,
        )
      }
      if (plan.isNoTradeZone) {
        Text(
          text = plan.noTradeReasonId.ifBlank {
            "Bot Taker dikunci sementara demi keamanan modal. Gunakan zona Antri Bawah Limit atau tunggu konfirmasi tren naik."
          },
          style = MaterialTheme.typography.labelSmall,
          color = BearishRose,
        )
      }
    } else {
      FeeStatRow(
        label = "Harga Impas (BEP)",
        value = CurrencyFormatter.formatPrice(plan.breakevenPrice, quoteCurrency),
        valueColor = AmberSignal,
      )
      FeeStatRow(
        label = "Target TP Utama (+${CurrencyFormatter.formatDecimal(plan.netProfitAfterFeePct, 2)}% Net)",
        value = CurrencyFormatter.formatPrice(plan.targetTakeProfitPrice, quoteCurrency),
        valueColor = BullishEmerald,
      )
      makerPlan.sellTargets.take(2).forEach { t ->
        FeeStatRow(
          label = t.label,
          value = "${CurrencyFormatter.formatPrice(t.price, quoteCurrency)} (+${CurrencyFormatter.formatDecimal(t.netProfitPct, 2)}%)",
          valueColor = BullishEmerald,
        )
      }
      FeeStatRow(
        label = "Batas Cut-Loss (-${CurrencyFormatter.formatDecimal(plan.stopLossPct, 2)}%)",
        value = CurrencyFormatter.formatPrice(plan.stopLossPrice, quoteCurrency),
        valueColor = BearishRose,
      )
    }
  }
}

@Composable
private fun StrategicShortTfDetailPanel(
  momentum: ShortTermMomentum,
  symbol: String,
  quoteCurrency: String,
  plan: OpportunityActionPlan,
  onSwitchChartTf: (ChartTimeframe) -> Unit,
) {
  val dirColor = when (momentum.direction) {
    MomentumDirection.BULLISH -> BullishEmerald
    MomentumDirection.BEARISH -> BearishRose
    MomentumDirection.NEUTRAL -> AmberSignal
  }
  val dirLabel = when (momentum.direction) {
    MomentumDirection.BULLISH -> "BULLISH (Condong Beli)"
    MomentumDirection.BEARISH -> "BEARISH (Tekanan Jual)"
    MomentumDirection.NEUTRAL -> "NETRAL (Tunggu Konfirmasi)"
  }
  val chartTarget = when (momentum.timeframe) {
    ShortTimeframe.M15 -> ChartTimeframe.M15
    ShortTimeframe.M60 -> ChartTimeframe.H1
    else -> null
  }
  val tacticalNote = when (momentum.direction) {
    MomentumDirection.BULLISH -> if (plan.isNoTradeZone) {
      "TF ${momentum.timeframe.key} memantul naik, namun makro masih menahan (No-Trade). Gunakan hanya untuk pantauan awal; entry aman tetap tunggu di ${CurrencyFormatter.formatPrice(plan.buyPullbackPrice, quoteCurrency)} atau konfirmasi volume."
    } else {
      "TF ${momentum.timeframe.key} mendukung arah BELI menuju TP ${CurrencyFormatter.formatPrice(plan.targetTakeProfitPrice, quoteCurrency)} dengan batas risiko SL ${CurrencyFormatter.formatPrice(plan.stopLossPrice, quoteCurrency)}."
    }
    MomentumDirection.BEARISH ->
      "TF ${momentum.timeframe.key} didominasi tekanan JUAL. Tunda beli agresif; tunggu RSI memantul atau antri sabar di Support bawah ${CurrencyFormatter.formatPrice(plan.buyPullbackPrice, quoteCurrency)}."
    MomentumDirection.NEUTRAL ->
      "TF ${momentum.timeframe.key} masih konsolidasi netral. Tunggu dorongan volume >1.3x untuk menentukan arah beli atau jual berikutnya."
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .background(ElevatedSurface)
      .border(1.dp, dirColor.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
      .padding(9.dp)
      .testTag("strategic_tf_detail_${momentum.timeframe.key}"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "${momentum.timeframe.labelId} · $symbol",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = dirColor,
      )
      Text(
        text = "Skor ${if (momentum.score > 0) "+${momentum.score}" else momentum.score}",
        style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
        color = dirColor,
      )
    }
    FeeStatRow("Status Sinyal", dirLabel, dirColor)
    FeeStatRow(
      "RSI (14)",
      CurrencyFormatter.formatDecimal(momentum.rsi14, 1),
      when {
        momentum.rsi14 >= 65.0 -> BullishEmerald
        momentum.rsi14 <= 35.0 -> BearishRose
        else -> TextPrimary
      },
    )
    FeeStatRow(
      "MACD Histogram",
      if (momentum.macdTrend == MacdTrend.RISING) "▲ Menguat (Rising)" else "▼ Melemah (Falling)",
      if (momentum.macdTrend == MacdTrend.RISING) BullishEmerald else BearishRose,
    )
    FeeStatRow(
      "Lonjakan Volume",
      "${CurrencyFormatter.formatDecimal(momentum.volumeSpike, 2)}x rata-rata",
      if (momentum.volumeSpike >= 1.3) AmberSignal else TextSecondary,
    )
    Text(
      text = tacticalNote,
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )
    if (chartTarget != null) {
      Text(
        text = "Tampilkan TF ${chartTarget.label} di Grafik Harga →",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = Ema21Cyan,
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clickable { onSwitchChartTf(chartTarget) }
          .padding(top = 2.dp),
      )
    }
  }
}

@Composable
private fun StrategicMacroTfDetailPanel(
  trend: LongTermTrend,
  symbol: String,
  quoteCurrency: String,
  onSelectMacroTf: (MacroTimeframe) -> Unit,
  onSwitchChartTf: (ChartTimeframe) -> Unit,
) {
  val dirColor = when (trend.direction) {
    MacroDirection.UPTREND -> BullishEmerald
    MacroDirection.DOWNTREND -> BearishRose
    MacroDirection.RANGING -> AmberSignal
  }
  val chartTarget = when (trend.timeframe) {
    MacroTimeframe.H4 -> ChartTimeframe.H4
    MacroTimeframe.D1 -> ChartTimeframe.D1
    MacroTimeframe.W1 -> null
  }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .background(ElevatedSurface)
      .border(1.dp, dirColor.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
      .padding(9.dp)
      .testTag("strategic_tf_detail_${trend.timeframe.apiValue}"),
    verticalArrangement = Arrangement.spacedBy(4.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Struktur Makro ${trend.timeframe.label} · $symbol",
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        color = dirColor,
      )
      Text(
        text = "ADX ${CurrencyFormatter.formatDecimal(trend.adx14, 1)}",
        style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
        color = AmberSignal,
      )
    }
    FeeStatRow("EMA 50", CurrencyFormatter.formatPrice(trend.ema50, quoteCurrency))
    FeeStatRow("EMA 200", CurrencyFormatter.formatPrice(trend.ema200, quoteCurrency))
    FeeStatRow("Support ${trend.timeframe.label}", CurrencyFormatter.formatPrice(trend.support, quoteCurrency), BullishEmerald)
    FeeStatRow("Resistance ${trend.timeframe.label}", CurrencyFormatter.formatPrice(trend.resistance, quoteCurrency), BearishRose)
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "Jadikan Referensi Makro (${trend.timeframe.label})",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = Ema21Cyan,
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clickable { onSelectMacroTf(trend.timeframe) }
          .padding(vertical = 2.dp),
      )
      if (chartTarget != null) {
        Text(
          text = "Grafik ${chartTarget.label} →",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = BullishEmerald,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .clickable { onSwitchChartTf(chartTarget) }
            .padding(vertical = 2.dp),
        )
      }
    }
  }
}

@Composable
private fun StrategicSectionBlock(
  title: String,
  body: String,
  accent: Color,
) {
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(8.dp))
      .background(ElevatedSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
      .padding(8.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
      color = accent,
    )
    Text(
      text = body,
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )
  }
}

@Composable
fun PrimaryStrategyAccuracyBadge(
  badgeText: String,
  isHighRisk: Boolean,
  modifier: Modifier = Modifier,
) {
  if (badgeText.isBlank()) return
  val accent = if (isHighRisk) BearishRose else BullishEmerald
  val bg = if (isHighRisk) BearishRoseSoft else BullishEmeraldSoft

  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(10.dp))
      .background(bg)
      .border(1.dp, accent.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
      .padding(horizontal = 10.dp, vertical = 7.dp)
      .testTag("primary_strategy_accuracy_badge"),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(7.dp),
  ) {
    Icon(
      imageVector = if (isHighRisk) Icons.Default.Lock else Icons.Default.Verified,
      contentDescription = "Status Akurasi Strategi Utama",
      tint = accent,
      modifier = Modifier.size(16.dp),
    )
    Text(
      text = badgeText,
      style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
      color = accent, softWrap = true,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
fun UnifiedTradingSetupCard(
  analysis: MarketAnalysisState,
  marketMakerPlan: MarketMakerSpotPlan,
  selectedMarketMakerSide: MarketMakerSide?,
  marketMakerEntryPriceInput: String,
  isLiveBotMode: Boolean,
  onSelectMarketMakerSide: (MarketMakerSide) -> Unit,
  onUpdateMarketMakerEntryPrice: (String) -> Unit,
  onUseMarketMakerBuyPriceForSell: (Double) -> Unit,
  isLiveMode: Boolean = false,
  makerGateEnabled: Boolean = true,
  pendingBuyByLevel: Map<Int, PendingOrder> = emptyMap(),
  duplicateLevels: Set<Int> = emptySet(),
  onPlaceAntriBuy: (Int, Double, Double) -> Unit = { _, _, _ -> },
  onCancelAntriBuy: (String) -> Unit = {},
  onApplyOpportunityToBot: () -> Unit,
  onArmDefensiveCapitulationBot: () -> Unit = {},
  onOpenBottomFishingCalculator: () -> Unit = {},
  manualRrRatio: Double? = null,
  onOpenRrCalculator: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  var isMarketMakerMode by rememberSaveable { mutableStateOf(false) }
  val plan = analysis.opportunityPlan
  val quote = analysis.quoteCurrency

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(
        width = 1.dp,
        color = if (plan.isNoTradeZone) BearishRose.copy(alpha = 0.7f) else BorderSubtle,
        shape = RoundedCornerShape(14.dp),
      )
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    // Mode Switcher: Market Taker vs Market Maker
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
          imageVector = Icons.Default.Bolt,
          contentDescription = null,
          tint = if (plan.isNoTradeZone) BearishRose else AmberSignal,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = "Rencana Eksekusi Utama",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary, softWrap = true,
        )
      }
      Row(
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(6.dp))
          .background(
            when {
              plan.isNoTradeZone -> BearishRoseSoft
              manualRrRatio != null -> Ema21Cyan.copy(alpha = 0.16f)
              else -> BullishEmeraldSoft
            },
          )
          .border(
            1.dp,
            when {
              plan.isNoTradeZone -> BearishRose
              manualRrRatio != null -> Ema21Cyan
              else -> BullishEmerald
            },
            RoundedCornerShape(6.dp),
          )
          .clickable { onOpenRrCalculator() }
          .padding(horizontal = 8.dp, vertical = 5.dp)
          .testTag("rr_ratio_badge_button"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        val badgeColor = when {
          plan.isNoTradeZone -> BearishRose
          manualRrRatio != null -> Ema21Cyan
          else -> BullishEmerald
        }
        val rrText = if (plan.isNoTradeZone) {
          "NO-TRADE LOCK"
        } else {
          val suffix = if (manualRrRatio != null) " (Manual)" else ""
          "R:R 1 : ${CurrencyFormatter.formatDecimal(plan.riskRewardRatio, 2)}$suffix"
        }
        Text(
          text = rrText,
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = badgeColor,
        )
        Icon(
          imageVector = Icons.Default.Edit,
          contentDescription = "Ubah target Risk-Reward R:R",
          tint = badgeColor,
          modifier = Modifier.size(12.dp),
        )
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
        .padding(4.dp),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      ModeTabChip(
        label = "Market Taker (Instan / Bot)",
        selected = !isMarketMakerMode,
        onClick = { isMarketMakerMode = false },
        modifier = Modifier
          .weight(1f)
          .testTag("setup_mode_taker"),
      )
      ModeTabChip(
        label = "Market Maker (Limit)",
        selected = isMarketMakerMode,
        onClick = { isMarketMakerMode = true },
        modifier = Modifier
          .weight(1f)
          .testTag("setup_mode_maker"),
      )
    }

    if (plan.isNoTradeZone) {
      var noTradeCollapsed by rememberSaveable(analysis.exchange.id, analysis.symbol) {
        mutableStateOf(false)
      }
      if (noTradeCollapsed) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .background(BearishRoseSoft.copy(alpha = 0.7f))
            .border(1.dp, BearishRose.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
            .clickable { noTradeCollapsed = false }
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("no_trade_collapsed_pill"),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
          ) {
            Icon(
              imageVector = Icons.Default.Lock,
              contentDescription = "Zona Larangan Trading",
              tint = BearishRose,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = "NO-TRADE LOCK aktif • Ketuk untuk lihat alasan",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = BearishRose, softWrap = true,
            )
          }
          Text(
            text = "Detail",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
        }
      } else {
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(BearishRoseSoft)
            .border(1.dp, BearishRose, RoundedCornerShape(10.dp))
            .padding(10.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.Lock,
              contentDescription = "Zona Larangan Trading",
              tint = BearishRose,
              modifier = Modifier.size(18.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
              Text(
                text = "WAIT & SEE / NO-TRADE ZONE",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = BearishRose,
              )
              Text(
                text = plan.noTradeReasonId.ifBlank {
                  "Kondisi tren / Risk-Reward belum memenuhi batas aman anti-rugi minimal 1 : 1.50 setelah fee."
                },
                style = MaterialTheme.typography.bodySmall,
                color = TextPrimary,
              )
            }
          }
          OutlinedButton(
            onClick = { noTradeCollapsed = true },
            border = androidx.compose.foundation.BorderStroke(1.dp, BearishRose.copy(alpha = 0.75f)),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
              .align(Alignment.End)
              .minimumInteractiveComponentSize()
              .testTag("no_trade_acknowledge_button"),
          ) {
            Text(
              text = "Mengerti",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = TextPrimary,
            )
          }
        }
      }
    }

    if (!isMarketMakerMode) {
      MarketTakerSetupBody(
        exchange = analysis.exchange,
        quoteCurrency = quote,
        plan = plan,
        isLiveBotMode = isLiveBotMode,
        onPreviewLimitDipPrice = { dipPrice ->
          onUseMarketMakerBuyPriceForSell(dipPrice)
          isMarketMakerMode = true
        },
        onApplyOpportunityToBot = onApplyOpportunityToBot,
        onArmDefensiveCapitulationBot = onArmDefensiveCapitulationBot,
        onOpenBottomFishingCalculator = onOpenBottomFishingCalculator,
      )
    } else {
      MarketMakerSpotCard(
        exchange = analysis.exchange,
        symbol = analysis.symbol,
        livePrice = analysis.price,
        plan = marketMakerPlan,
        selectedSide = selectedMarketMakerSide,
        entryPriceInput = marketMakerEntryPriceInput,
        onSelectSide = onSelectMarketMakerSide,
        onEntryPriceInputChange = onUpdateMarketMakerEntryPrice,
        onUseBuyPriceForSell = onUseMarketMakerBuyPriceForSell,
        isLiveMode = isLiveMode,
        makerGateEnabled = makerGateEnabled,
        pendingBuyByLevel = pendingBuyByLevel,
        duplicateLevels = duplicateLevels,
        onPlaceAntriBuy = onPlaceAntriBuy,
        onCancelAntriBuy = onCancelAntriBuy,
        embedded = true,
      )
    }
  }
}

@Composable
private fun ModeTabChip(
  label: String,
  selected: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier = modifier
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(8.dp))
      .background(if (selected) Ema21Cyan.copy(alpha = 0.22f) else Color.Transparent)
      .border(1.dp, if (selected) Ema21Cyan else Color.Transparent, RoundedCornerShape(8.dp))
      .clickable(onClick = onClick)
      .padding(horizontal = 8.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
      color = if (selected) Ema21Cyan else TextSecondary, softWrap = true,
    )
  }
}

@Composable
private fun MarketTakerSetupBody(
  exchange: Exchange,
  quoteCurrency: String,
  plan: OpportunityActionPlan,
  isLiveBotMode: Boolean,
  onPreviewLimitDipPrice: (Double) -> Unit,
  onApplyOpportunityToBot: () -> Unit,
  onArmDefensiveCapitulationBot: () -> Unit,
  onOpenBottomFishingCalculator: () -> Unit,
) {
  val buyFraction = (plan.buyOpportunityPct / 100f).coerceIn(0.05f, 0.95f)
  val isBuyStrong = !plan.isNoTradeZone && plan.buyOpportunityPct >= 60

  Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
    // Peluang Beli vs Jual Gauge
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Text(
          text = "Skor Beli: ${plan.buyOpportunityPct}%",
          style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
          color = BullishEmerald,
        )
        Text(
          text = "Tekanan Jual: ${plan.sellOpportunityPct}%",
          style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
          color = BearishRose,
        )
      }
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .height(8.dp)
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

    // Pullback Limit Setup + BEP + Net TP + Stop Loss
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Max),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      SetupPriceCard(
        title = "Titik Beli Diskon (< Live)",
        value = CurrencyFormatter.formatPrice(plan.buyPullbackPrice, quoteCurrency),
        sub = "BEP: ${CurrencyFormatter.formatPrice(plan.breakevenPrice, quoteCurrency)}",
        accent = Ema21Cyan,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight(),
      )
      SetupPriceCard(
        title = "Target Jual TP (Net +${CurrencyFormatter.formatDecimal(plan.netProfitAfterFeePct, 2)}%)",
        value = CurrencyFormatter.formatPrice(plan.targetTakeProfitPrice, quoteCurrency),
        sub = "Gross +${CurrencyFormatter.formatDecimal(plan.takeProfitPct, 2)}% · ${exchange.displayName}",
        accent = BullishEmerald,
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
      SetupPriceCard(
        title = "Batas Wajib Cut-Loss",
        value = CurrencyFormatter.formatPrice(plan.stopLossPrice, quoteCurrency),
        sub = "Risiko -${CurrencyFormatter.formatDecimal(plan.stopLossPct, 2)}% dari Entry",
        accent = BearishRose,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight(),
      )
      SetupPriceCard(
        title = "Skenario Breakout",
        value = CurrencyFormatter.formatPrice(plan.buyBreakoutPrice, quoteCurrency),
        sub = "TP: ${CurrencyFormatter.formatPrice(plan.breakoutTpPrice, quoteCurrency)}\nSL: ${CurrencyFormatter.formatPrice(plan.breakoutSlPrice, quoteCurrency)}",
        accent = AmberSignal,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight(),
      )
    }

    if (plan.isNoTradeZone && plan.dipBounceGuide != null) {
      NoTradeDipBounceCard(
        guide = plan.dipBounceGuide,
        quoteCurrency = quoteCurrency,
        onPreviewLimitDipPrice = onPreviewLimitDipPrice,
        onArmDefensiveCapitulationBot = onArmDefensiveCapitulationBot,
        onOpenBottomFishingCalculator = onOpenBottomFishingCalculator,
      )
    }

    Text(
      text = if (isBuyStrong) {
        "${plan.primaryActionHeadline} · Invarian anti-rugi terpenuhi (SL < Entry < BEP < TP)."
      } else {
        plan.primaryActionHeadline
      },
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )

    Button(
      onClick = onApplyOpportunityToBot,
      enabled = !plan.isNoTradeZone,
      colors = ButtonDefaults.buttonColors(
        containerColor = BullishEmerald,
        contentColor = ObsidianBg,
        disabledContainerColor = ElevatedSurface,
        disabledContentColor = TextMuted,
      ),
      contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
      shape = RoundedCornerShape(11.dp),
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .testTag("apply_to_bot_button"),
    ) {
      Icon(
        imageVector = if (plan.isNoTradeZone) Icons.Default.Lock else Icons.Default.SmartToy,
        contentDescription = null,
        modifier = Modifier.size(18.dp),
      )
      Spacer(modifier = Modifier.width(8.dp))
      Text(
        text = when {
          plan.isNoTradeZone -> "Bot Dinonaktifkan (Zona Tunggu)"
          isLiveBotMode -> "Terapkan ke Bot Akun Asli"
          else -> "Terapkan ke Bot Simulasi"
        },
        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
      )
    }
  }
}

@Composable
private fun NoTradeDipBounceCard(
  guide: BearishDipBounceGuide,
  quoteCurrency: String,
  onPreviewLimitDipPrice: (Double) -> Unit,
  onArmDefensiveCapitulationBot: () -> Unit,
  onOpenBottomFishingCalculator: () -> Unit,
) {
  var expanded by rememberSaveable { mutableStateOf(true) }
  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(ElevatedSurface)
      .border(1.dp, AmberSignal.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
      .padding(11.dp)
      .testTag("no_trade_dip_bounce_card"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clickable { expanded = !expanded },
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          imageVector = Icons.Default.Analytics,
          contentDescription = "Peta Harga Bawah dan Peluang Pantulan",
          tint = AmberSignal,
          modifier = Modifier.size(16.dp),
        )
        Text(
          text = "Opsi Tambahan: Peta Beli Bawah & Pantulan",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = AmberSignal, softWrap = true,
        )
      }
      Icon(
        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
        contentDescription = if (expanded) "Tutup Peta Beli Bawah" else "Buka Peta Beli Bawah",
        tint = TextSecondary,
      )
    }

    AnimatedVisibility(
      visible = expanded,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // 1. Harga yang bisa dibeli bertahap (Limit #1 & Jaring Pantulan #2)
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          SetupPriceCard(
            title = "Beli Bawah #1 (Antri Limit)",
            value = CurrencyFormatter.formatPrice(guide.safeDipBuyPrice, quoteCurrency),
            sub = "Diskon -${CurrencyFormatter.formatDecimal(guide.safeDipDiscountPct, 2)}% (30% modal)",
            accent = Ema21Cyan,
            modifier = Modifier
              .weight(1f)
              .fillMaxHeight(),
          )
          SetupPriceCard(
            title = "Jaring Pantulan #2 (Dasar)",
            value = CurrencyFormatter.formatPrice(guide.deepBounceBuyPrice, quoteCurrency),
            sub = "Diskon -${CurrencyFormatter.formatDecimal(guide.deepBounceDiscountPct, 2)}% (45% modal)",
            accent = BullishEmerald,
            modifier = Modifier
              .weight(1f)
              .fillMaxHeight(),
          )
        }

        // 2. Titik jebol lanjut jatuh vs target dasar lanjutan
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .height(IntrinsicSize.Max),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          SetupPriceCard(
            title = "Titik Lanjut Jatuh (Jebol)",
            value = CurrencyFormatter.formatPrice(guide.breakdownDropTriggerPrice, quoteCurrency),
            sub = "-${CurrencyFormatter.formatDecimal(guide.breakdownDropPctFromLive, 2)}% • Jika tembus, lanjut turun",
            accent = BearishRose,
            modifier = Modifier
              .weight(1f)
              .fillMaxHeight(),
          )
          SetupPriceCard(
            title = "Proyeksi Dasar Berikutnya",
            value = CurrencyFormatter.formatPrice(guide.projectedDropFloorPrice, quoteCurrency),
            sub = "-${CurrencyFormatter.formatDecimal(guide.projectedDropPctFromLive, 2)}% • Area pantulan ekstrem",
            accent = AmberSignal,
            modifier = Modifier
              .weight(1f)
              .fillMaxHeight(),
          )
        }

        // 3. Target pantulan & syarat konfirmasi
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(BullishEmeraldSoft.copy(alpha = 0.55f))
            .border(1.dp, BullishEmerald.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
            .padding(9.dp),
          verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
          Text(
            text = "Target Pantulan: ${CurrencyFormatter.formatPrice(guide.bounceTargetPrice, quoteCurrency)} (+${CurrencyFormatter.formatDecimal(guide.bounceNetGainPct, 2)}% Net dari Dasar #2)",
            style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
            color = BullishEmerald,
          )
          Text(
            text = guide.bounceConfirmationTriggerId,
            style = MaterialTheme.typography.bodySmall,
            color = TextPrimary,
          )
          Text(
            text = guide.breakdownWarningId,
            style = MaterialTheme.typography.labelSmall,
            color = BearishRose,
          )
          Text(
            text = guide.capitalSplitNoteId,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }

        // 4. Tombol opsi aksi cepat
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          OutlinedButton(
            onClick = { onPreviewLimitDipPrice(guide.deepBounceBuyPrice) },
            border = androidx.compose.foundation.BorderStroke(1.dp, Ema21Cyan),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .testTag("no_trade_preview_limit_button"),
          ) {
            Text(
              text = "Hitung Limit #2",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), softWrap = true,
            )
          }
          Button(
            onClick = onArmDefensiveCapitulationBot,
            colors = ButtonDefaults.buttonColors(
              containerColor = AmberSignal,
              contentColor = ObsidianBg,
            ),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .testTag("no_trade_arm_defensive_bot_button"),
          ) {
            Text(
              text = "Bot Defensif 50%",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), softWrap = true,
            )
          }
        }

        OutlinedButton(
          onClick = onOpenBottomFishingCalculator,
          border = androidx.compose.foundation.BorderStroke(1.dp, BullishEmerald.copy(alpha = 0.85f)),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = BullishEmerald),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .testTag("no_trade_open_bottom_fishing_button"),
        ) {
          Text(
            text = "Buka Kalkulator Bottom-Fishing (3 Tangga Serok)",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), softWrap = true,
          )
        }
      }
    }
  }
}

@Composable
private fun SetupPriceCard(
  title: String,
  value: String,
  sub: String,
  accent: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(10.dp))
      .background(ElevatedSurface)
      .border(1.dp, accent.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
      .padding(9.dp),
    verticalArrangement = Arrangement.spacedBy(3.dp),
  ) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
      color = accent,
      softWrap = true,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 13.sp, fontWeight = FontWeight.Bold),
      color = TextPrimary,
      softWrap = true,
    )
    Text(
      text = sub,
      style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
      color = TextSecondary,
      softWrap = true,
    )
  }
}

@Composable
fun StrategyAccuracyAccordionCard(
  exchange: Exchange,
  pair: String,
  marketRegime: MarketRegime,
  accuracyRows: List<StrategyAccuracyRow>,
  recentHistory: List<SignalHistoryEntry>,
  modifier: Modifier = Modifier,
) {
  var expanded by rememberSaveable { mutableStateOf(false) }
  val layakCount = accuracyRows.count { it.eligibilityStatus == StrategyEligibilityStatus.LAYAK }
  val quote = exchange.quoteCurrencyForPair(pair)
  val totalBarsSampled = accuracyRows.maxOfOrNull { it.backtestBars } ?: 0

  AccordionContainer(
    title = "Ringkasan Akurasi & Ketepatan Analisa Strategi",
    subtitle = if (accuracyRows.isEmpty()) {
      "Menunggu riwayat candle untuk simulasi walk-forward"
    } else {
      "$layakCount/${accuracyRows.size} Strategi LAYAK · Backtest $totalBarsSampled Bar · ${recentHistory.size} Log SQLite"
    },
    icon = Icons.Default.Verified,
    accentColor = if (layakCount > 0) BullishEmerald else BearishRose,
    expanded = expanded,
    onToggle = { expanded = !expanded },
    modifier = modifier.testTag("dropdown_accuracy_card"),
  ) {
    if (accuracyRows.isEmpty()) {
      Text(
        text = "Menunggu candle selesai dimuat untuk backtest rolling 50–100 bar...",
        style = MaterialTheme.typography.bodySmall,
        color = TextMuted,
      )
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
          text = "Audit Realistis (Zero-Fake-Data): Simulasi walk-forward 50–100 bar sesuai Rezim ${marketRegime.labelId} + riwayat SQLite Signal Ledger setelah dipotong seluruh fee & pajak ${exchange.displayName}.",
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )

        // Header Row for Comparison Table
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .padding(8.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "Strategi / TF",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = TextMuted,
              modifier = Modifier.weight(1.9f),
            )
            Text(
              text = "Win%",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = TextMuted,
              textAlign = TextAlign.End,
              modifier = Modifier.weight(0.75f),
            )
            Text(
              text = "W / L",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = TextMuted,
              textAlign = TextAlign.End,
              modifier = Modifier.weight(0.75f),
            )
            Text(
              text = "Avg Net",
              style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
              color = TextMuted,
              textAlign = TextAlign.End,
              modifier = Modifier.weight(0.95f),
            )
          }

          HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

          accuracyRows.forEachIndexed { idx, row ->
            val isLayak = row.eligibilityStatus == StrategyEligibilityStatus.LAYAK
            val statusColor = if (isLayak) BullishEmerald else BearishRose
            val statusBg = if (isLayak) BullishEmeraldSoft else BearishRoseSoft

            Column(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 3.dp)
                .testTag("accuracy_row_${row.strategyId}"),
              verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1.9f)) {
                  Text(
                    text = row.strategyName,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = TextPrimary, softWrap = true,
                  )
                  Text(
                    text = "TF ${row.timeframe} · ${row.regimeMatchedBars} bar cocok",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = TextMuted,
                    maxLines = 1,
                  )
                }
                Text(
                  text = if (row.totalTrades > 0) "${CurrencyFormatter.formatDecimal(row.winRatePct, 0)}%" else "—",
                  style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                  color = if (row.winRatePct >= 50.0 && row.totalTrades > 0) BullishEmerald else BearishRose,
                  textAlign = TextAlign.End,
                  modifier = Modifier.weight(0.75f),
                )
                Text(
                  text = "${row.totalWins}/${row.totalLosses}",
                  style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                  color = TextPrimary,
                  textAlign = TextAlign.End,
                  modifier = Modifier.weight(0.75f),
                )
                Text(
                  text = if (row.totalTrades > 0) CurrencyFormatter.formatSignedPercent(row.avgNetProfitPct) else "—",
                  style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                  color = if (row.avgNetProfitPct > 0.0) BullishEmerald else BearishRose,
                  textAlign = TextAlign.End,
                  modifier = Modifier.weight(0.95f),
                )
              }

              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Text(
                  text = row.eligibilityReasonId,
                  style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                  color = TextSecondary, softWrap = true,
                  modifier = Modifier.weight(1f).padding(end = 6.dp),
                )
                Box(
                  modifier = Modifier
                    .clip(RoundedCornerShape(5.dp))
                    .background(statusBg)
                    .border(1.dp, statusColor.copy(alpha = 0.65f), RoundedCornerShape(5.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                  Text(
                    text = row.eligibilityStatus.labelId,
                    style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    color = statusColor,
                    maxLines = 1,
                  )
                }
              }
            }
            if (idx < accuracyRows.lastIndex) {
              HorizontalDivider(color = BorderSubtle.copy(alpha = 0.6f), thickness = 1.dp)
            }
          }
        }

        // Live Signal Audit Ledger (SQLite) section
        val pendingCnt = recentHistory.count { it.status == SignalAuditStatus.PENDING }
        val winCnt = recentHistory.count { it.status == SignalAuditStatus.WIN }
        val lossCnt = recentHistory.count { it.status == SignalAuditStatus.LOSS }

        Column(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(ElevatedSurface)
            .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
            .padding(9.dp),
          verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "Live Signal Audit Ledger (SQLite · $pair)",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = Ema21Cyan,
            )
            Text(
              text = "${winCnt}W · ${lossCnt}L · ${pendingCnt} Pending",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = TextSecondary,
            )
          }

          if (recentHistory.isEmpty()) {
            Text(
              text = "Belum ada sinyal aktif tercatat di SQLite untuk $pair (sinyal NO-TRADE ZONE tidak dicatat).",
              style = MaterialTheme.typography.bodySmall,
              color = TextMuted,
            )
          } else {
            recentHistory.take(4).forEach { sig ->
              val sigColor = when (sig.status) {
                SignalAuditStatus.WIN -> BullishEmerald
                SignalAuditStatus.LOSS -> BearishRose
                SignalAuditStatus.PENDING -> AmberSignal
                SignalAuditStatus.EXPIRED -> TextMuted
              }
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Column(modifier = Modifier.weight(1f).padding(end = 6.dp)) {
                  Text(
                    text = "${sig.strategyName} (${sig.timeframe})",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = TextPrimary, softWrap = true,
                  )
                  Text(
                    text = "Entry ${CurrencyFormatter.formatPrice(sig.entryPrice, quote)} -> TP ${CurrencyFormatter.formatPrice(sig.netTpPrice, quote)}",
                    style = MonoTabularStyle.copy(fontSize = 11.sp),
                    color = TextMuted, softWrap = true,
                  )
                }
                val resText = sig.realizedNetPct?.let {
                  "${sig.status.labelId} (${CurrencyFormatter.formatSignedPercent(it)})"
                } ?: sig.status.labelId
                Text(
                  text = resText,
                  style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                  color = sigColor,
                  maxLines = 1,
                )
              }
            }
          }
        }
      }
    }
  }
}

@Composable
fun FeeAndSimulationAccordionCard(
  exchange: Exchange,
  pair: String,
  feeSpec: ImmutableFeeSpec,
  feeProfile: ExchangeFeeProfile,
  estimatedSlippagePct: Double,
  plan: OpportunityActionPlan,
  isSyncingFees: Boolean,
  onOpenFeeEditor: () -> Unit,
  onSyncFeesNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by rememberSaveable { mutableStateOf(false) }
  val quote = exchange.quoteCurrencyForPair(pair)
  val simCapital = if (quote == "IDR") 1_000_000.0 else 100.0
  val entry = plan.buyPullbackPrice.coerceAtLeast(1e-9)
  val tp = plan.targetTakeProfitPrice.coerceAtLeast(entry)
  val buyCostRatio = feeProfile.entryCostPct / 100.0
  val sellCostRatio = feeProfile.exitCostPct / 100.0
  val coinQty = (simCapital * (1.0 - buyCostRatio)) / entry
  val grossProceeds = coinQty * tp
  val netProceeds = grossProceeds * (1.0 - sellCostRatio)
  val netProfitQuote = netProceeds - simCapital
  val netProfitPct = (netProfitQuote / simCapital) * 100.0

  AccordionContainer(
    title = "Rincian Biaya Trading & Simulasi Laba Bersih",
    subtitle = "Tarif Statis ${exchange.displayName} (${feeSpec.marketQuote}) · Round-Trip ${CurrencyFormatter.formatFeePercent(feeProfile.totalRoundTripPct)}%",
    icon = Icons.Default.Percent,
    accentColor = Ema21Cyan,
    expanded = expanded,
    onToggle = { expanded = !expanded },
    modifier = modifier.testTag("dropdown_fee_card"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
      if (feeProfile.isManualOverride) {
        Text(
          text = "Tarif Manual Aktif (${exchange.displayName} · ${feeSpec.marketQuote})",
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = AmberSignal,
        )
        FeeStatRow("Biaya Beli Taker (Manual)", "${CurrencyFormatter.formatFeePercent(feeProfile.entryCostPct)}%")
        FeeStatRow("Biaya Jual Taker (Manual)", "${CurrencyFormatter.formatFeePercent(feeProfile.exitCostPct)}%")
        FeeStatRow("Maker Beli / Jual (Manual)", "${CurrencyFormatter.formatFeePercent(feeProfile.makerBuyCostPct)}% / ${CurrencyFormatter.formatFeePercent(feeProfile.makerSellCostPct)}%")
      } else {
        Text(
          text = "Konstanta Biaya Resmi ExchangeFeeRegistry (${feeSpec.sourceLabel})",
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
        FeeStatRow("Maker Fee (Statis)", "${CurrencyFormatter.formatFeePercent(feeSpec.makerFeePct)}%")
        FeeStatRow("Taker Fee (Statis)", "${CurrencyFormatter.formatFeePercent(feeSpec.takerFeePct)}%")
        FeeStatRow("Bourse / Levy (Statis)", "${CurrencyFormatter.formatFeePercent(feeSpec.bourseFeePct)}%")
        FeeStatRow("PPN Beli (Statis)", "${CurrencyFormatter.formatFeePercent(feeSpec.ppnBuyPct)}%")
        FeeStatRow("PPh Jual (Statis)", "${CurrencyFormatter.formatFeePercent(feeSpec.pphSellPct)}%")
      }
      FeeStatRow(
        "Total Biaya Pulang-Pergi Taker",
        "${CurrencyFormatter.formatFeePercent(feeProfile.totalRoundTripPct)}%",
        valueColor = AmberSignal,
      )
      FeeStatRow(
        "Estimasi Slippage Market Order (Terpisah)",
        "~${CurrencyFormatter.formatFeePercent(estimatedSlippagePct)}%",
        valueColor = TextSecondary,
      )

      HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

      Text(
        text = "Simulasi Otomatis Modal ${CurrencyFormatter.formatPrice(simCapital, quote)}",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
        color = BullishEmerald,
      )
      FeeStatRow("Beli @ Entry Pullback", CurrencyFormatter.formatPrice(entry, quote))
      FeeStatRow("Harga Impas (BEP)", CurrencyFormatter.formatPrice(plan.breakevenPrice, quote))
      FeeStatRow("Jual @ Target TP", CurrencyFormatter.formatPrice(tp, quote))
      FeeStatRow(
        "Hasil Bersih Akhir",
        "${CurrencyFormatter.formatPrice(netProceeds, quote)} (${CurrencyFormatter.formatSignedPercent(netProfitPct)} / ${if (netProfitQuote >= 0) "+" else ""}${CurrencyFormatter.formatPrice(netProfitQuote, quote)})",
        valueColor = if (netProfitQuote > 0.0) BullishEmerald else BearishRose,
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = onOpenFeeEditor,
          modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
        ) {
          Icon(imageVector = Icons.Default.Tune, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text("Edit Biaya", maxLines = 1)
        }
        OutlinedButton(
          onClick = onSyncFeesNow,
          enabled = !isSyncingFees,
          modifier = Modifier.weight(1f).minimumInteractiveComponentSize(),
        ) {
          Icon(imageVector = Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
          Spacer(modifier = Modifier.width(6.dp))
          Text(if (isSyncingFees) "Menyinkronkan..." else "Sync Tarif", maxLines = 1)
        }
      }
    }
  }
}

@Composable
fun MultiTimeframeHorizonAccordionCard(
  quoteCurrency: String,
  setups: List<MultiTimeframeSetup>,
  modifier: Modifier = Modifier,
) {
  var expanded by rememberSaveable { mutableStateOf(false) }
  var selectedHorizon by remember(setups) { mutableStateOf(ProjectionHorizon.H1) }
  val activeSetup = setups.firstOrNull { it.horizon == selectedHorizon } ?: setups.firstOrNull()

  AccordionContainer(
    title = "Analisa & Strategi 1 Jam, 6 Jam, 24 Jam & Masa Depan",
    subtitle = "Proyeksi terstruktur anti-rugi (Min Net +0.50% scalping, +1.50% swing)",
    icon = Icons.Default.Schedule,
    accentColor = BullishEmerald,
    expanded = expanded,
    onToggle = { expanded = !expanded },
    modifier = modifier.testTag("dropdown_multi_tf_card"),
  ) {
    if (setups.isEmpty()) {
      Text(
        text = "Menunggu candle multi-timeframe selesai dimuat...",
        style = MaterialTheme.typography.bodySmall,
        color = TextMuted,
      )
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          setups.forEach { item ->
            val selected = item.horizon == activeSetup?.horizon
            Box(
              modifier = Modifier
                .weight(1f)
                .minimumInteractiveComponentSize()
                .clip(RoundedCornerShape(8.dp))
                .background(if (selected) BullishEmeraldSoft else ElevatedSurface)
                .border(1.dp, if (selected) BullishEmerald else BorderSubtle, RoundedCornerShape(8.dp))
                .clickable { selectedHorizon = item.horizon }
                .padding(vertical = 8.dp, horizontal = 4.dp),
              contentAlignment = Alignment.Center,
            ) {
              Text(
                text = item.horizon.key,
                style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                color = if (selected) BullishEmerald else TextSecondary,
                maxLines = 1,
              )
            }
          }
        }

        if (activeSetup != null) {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(10.dp))
              .background(ElevatedSurface)
              .border(
                1.dp,
                if (activeSetup.isNoTradeZone) BearishRose.copy(alpha = 0.7f) else BorderHighlight,
                RoundedCornerShape(10.dp),
              )
              .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween,
              verticalAlignment = Alignment.CenterVertically,
            ) {
              Text(
                text = activeSetup.horizon.labelId,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary,
              )
              Text(
                text = activeSetup.tradingStyleLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                color = if (activeSetup.isNoTradeZone) BearishRose else BullishEmerald,
              )
            }
            HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
            FeeStatRow("Entry Limit", CurrencyFormatter.formatPrice(activeSetup.entryPrice, quoteCurrency), Ema21Cyan)
            FeeStatRow("Harga Impas (BEP)", CurrencyFormatter.formatPrice(activeSetup.breakevenPrice, quoteCurrency), TextPrimary)
            FeeStatRow(
              "Target TP (+${CurrencyFormatter.formatDecimal(activeSetup.netProfitAfterFeePct, 2)}% Net)",
              CurrencyFormatter.formatPrice(activeSetup.targetTakeProfitPrice, quoteCurrency),
              BullishEmerald,
            )
            FeeStatRow(
              "Cut-Loss (-${CurrencyFormatter.formatDecimal(activeSetup.stopLossPct, 2)}%)",
              CurrencyFormatter.formatPrice(activeSetup.stopLossPrice, quoteCurrency),
              BearishRose,
            )
            FeeStatRow(
              "Risk / Reward (Net)",
              "1 : ${CurrencyFormatter.formatDecimal(activeSetup.riskRewardRatio, 2)}",
              if (activeSetup.riskRewardRatio >= 1.5) BullishEmerald else BearishRose,
            )
            Text(
              text = activeSetup.rationaleId,
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
            if (activeSetup.bullishScenarioNote.isNotBlank()) {
              Text(
                text = activeSetup.bullishScenarioNote,
                style = MaterialTheme.typography.bodySmall,
                color = BullishEmerald,
              )
            }
            if (activeSetup.bearishScenarioNote.isNotBlank()) {
              Text(
                text = activeSetup.bearishScenarioNote,
                style = MaterialTheme.typography.bodySmall,
                color = AmberSignal,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
fun TechnicalAlgorithmAccordionCard(
  symbol: String,
  quoteCurrency: String,
  breakdown: TechnicalBreakdown,
  content: @Composable () -> Unit,
  modifier: Modifier = Modifier,
) {
  var expanded by rememberSaveable { mutableStateOf(false) }

  AccordionContainer(
    title = "Data Indikator Teknikal & Alasan Keputusan Algoritma",
    subtitle = "RSI ${CurrencyFormatter.formatDecimal(breakdown.rsi14, 1)} · ATR ${CurrencyFormatter.formatDecimal(breakdown.atrPct, 2)}% · EMA 9/21/50/200 & S/R",
    icon = Icons.Default.Analytics,
    accentColor = Ema200Violet,
    expanded = expanded,
    onToggle = { expanded = !expanded },
    modifier = modifier.testTag("dropdown_technical_card"),
  ) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
          .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
      ) {
        Text(
          text = "Ringkasan Kuantitatif $symbol",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
        FeeStatRow("RSI (14)", CurrencyFormatter.formatDecimal(breakdown.rsi14, 1))
        FeeStatRow("ATR (14)", "${CurrencyFormatter.formatPrice(breakdown.atr14, quoteCurrency)} (${CurrencyFormatter.formatDecimal(breakdown.atrPct, 2)}%)")
        FeeStatRow("Jarak ke Support", "-${CurrencyFormatter.formatDecimal(breakdown.supportDistancePct, 2)}%", BullishEmerald)
        FeeStatRow("Jarak ke Resistance", "+${CurrencyFormatter.formatDecimal(breakdown.resistanceDistancePct, 2)}%", BearishRose)
        if (breakdown.buyScoreWeightSummary.isNotBlank()) {
          Text(text = breakdown.buyScoreWeightSummary, style = MaterialTheme.typography.bodySmall, color = BullishEmerald)
        }
        if (breakdown.sellScoreWeightSummary.isNotBlank()) {
          Text(text = breakdown.sellScoreWeightSummary, style = MaterialTheme.typography.bodySmall, color = AmberSignal)
        }
      }
      content()
    }
  }
}

@Composable
private fun AccordionContainer(
  title: String,
  subtitle: String,
  icon: ImageVector,
  accentColor: Color,
  expanded: Boolean,
  onToggle: () -> Unit,
  modifier: Modifier = Modifier,
  body: @Composable () -> Unit,
) {
  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, if (expanded) accentColor.copy(alpha = 0.7f) else BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .minimumInteractiveComponentSize()
        .clickable(onClick = onToggle),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f).padding(end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(imageVector = icon, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp))
        Column {
          Text(
            text = title,
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted, softWrap = true,
          )
        }
      }
      Icon(
        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
        contentDescription = if (expanded) "Tutup" else "Buka",
        tint = accentColor,
      )
    }

    AnimatedVisibility(
      visible = expanded,
      enter = expandVertically() + fadeIn(),
      exit = shrinkVertically() + fadeOut(),
    ) {
      Column {
        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
        Spacer(modifier = Modifier.height(10.dp))
        body()
      }
    }
  }
}

@Composable
private fun FeeStatRow(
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
      color = TextMuted,
      modifier = Modifier.weight(1f).padding(end = 8.dp),
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
      color = valueColor,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RrCalculatorModalBottomSheet(
  analysis: MarketAnalysisState,
  feeProfile: ExchangeFeeProfile,
  currentManualRr: Double?,
  onApplyRr: (Double) -> Unit,
  onResetAuto: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val plan = analysis.opportunityPlan
  val quote = analysis.quoteCurrency
  val initialRr = (currentManualRr ?: plan.riskRewardRatio)
    .coerceIn(RrTargetCalculator.MIN_RR_RATIO, RrTargetCalculator.MAX_RR_RATIO)
  var rrInput by rememberSaveable(analysis.symbol, analysis.exchange.id, currentManualRr) {
    mutableStateOf(String.format(Locale.US, "%.2f", initialRr))
  }
  val parsedRr = rrInput.replace(",", ".").toDoubleOrNull()
  val validRr = parsedRr?.takeIf {
    it.isFinite() && it in RrTargetCalculator.MIN_RR_RATIO..RrTargetCalculator.MAX_RR_RATIO
  }
  val previewProjection = remember(
    analysis.exchange,
    analysis.symbol,
    plan.buyPullbackPrice,
    plan.stopLossPrice,
    feeProfile,
    validRr,
  ) {
    validRr?.let { ratio ->
      RrTargetCalculator.computeTarget(
        exchange = analysis.exchange,
        pair = analysis.symbol,
        entryPrice = plan.buyPullbackPrice,
        stopLossPrice = plan.stopLossPrice,
        feeProfile = feeProfile,
        targetRrRatio = ratio,
        isMakerOrder = false,
      )
    }
  }
  val presets = listOf(1.2, 1.5, 1.6, 2.0, 2.5, 3.0)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = CardSurface,
    contentColor = TextPrimary,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 16.dp)
        .padding(bottom = 24.dp)
        .testTag("rr_calculator_bottom_sheet"),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
          Text(
            text = "Kalkulator Target R:R · ${analysis.symbol}",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Hitung Target Take-Profit di atas Net BEP ${analysis.exchange.displayName} (setelah fee & pajak).",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
        IconButton(onClick = onDismiss) {
          Icon(imageVector = Icons.Default.Close, contentDescription = "Tutup kalkulator R:R", tint = TextSecondary)
        }
      }

      if (analysis.opportunityPlan.isNoTradeZone) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(BearishRoseSoft)
            .border(1.dp, BearishRose.copy(alpha = 0.45f), RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
            .testTag("rr_modal_no_trade_notice"),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = Icons.Default.Lock,
            contentDescription = "NO-TRADE LOCK Aktif",
            tint = BearishRose,
            modifier = Modifier.size(16.dp),
          )
          val lockDetail = analysis.opportunityPlan.noTradeReasonId.ifBlank { analysis.marketRegime.labelId }
          Text(
            text = "NO-TRADE LOCK aktif ($lockDetail). Simulasi target R:R tetap dapat dihitung, namun eksekusi otomatis ke bot tetap dikunci sampai struktur pasar membaik.",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
          )
        }
      }

      FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        presets.forEach { preset ->
          val selected = validRr != null && kotlin.math.abs(validRr - preset) < 0.01
          Box(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(8.dp))
              .background(if (selected) Ema21Cyan.copy(alpha = 0.2f) else ElevatedSurface)
              .border(1.dp, if (selected) Ema21Cyan else BorderSubtle, RoundedCornerShape(8.dp))
              .clickable { rrInput = String.format(Locale.US, "%.2f", preset) }
              .padding(horizontal = 12.dp, vertical = 10.dp)
              .testTag("rr_preset_${String.format(Locale.US, "%.1f", preset)}"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "1 : ${String.format(Locale.US, "%.1f", preset)}",
              style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
              color = if (selected) Ema21Cyan else TextPrimary,
            )
          }
        }
      }

      OutlinedTextField(
        value = rrInput,
        onValueChange = { raw ->
          if (raw.length <= 6 && raw.all { it.isDigit() || it == '.' || it == ',' }) {
            rrInput = raw
          }
        },
        label = { Text("Rasio Risk-Reward (1 : X)") },
        placeholder = { Text("Contoh: 1.60") },
        prefix = { Text("1 : ", style = MonoTabularStyle, color = Ema21Cyan) },
        singleLine = true,
        isError = rrInput.isNotBlank() && validRr == null,
        supportingText = {
          val msg = if (rrInput.isNotBlank() && validRr == null) {
            "Masukkan angka antara 0.80 hingga 10.00"
          } else {
            "Risiko = Entry - Stop Loss; Target = Net BEP + (Risiko x R:R)"
          }
          Text(text = msg, color = if (rrInput.isNotBlank() && validRr == null) BearishRose else TextMuted)
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = Ema21Cyan,
          unfocusedBorderColor = BorderSubtle,
          focusedContainerColor = ElevatedSurface,
          unfocusedContainerColor = ElevatedSurface,
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("rr_calculator_input"),
      )

      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(12.dp))
          .background(ElevatedSurface)
          .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
          .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        FeeStatRow(
          label = "Harga Entry Pullback",
          value = CurrencyFormatter.formatPrice(plan.buyPullbackPrice, quote),
          valueColor = TextPrimary,
        )
        FeeStatRow(
          label = "Batas Stop-Loss (Risiko)",
          value = CurrencyFormatter.formatPrice(plan.stopLossPrice, quote),
          valueColor = BearishRose,
        )
        val bepToDisplay = previewProjection?.breakEvenPrice ?: plan.breakevenPrice
        FeeStatRow(
          label = "Harga Impas Net BEP (Fee ${CurrencyFormatter.formatFeePercent(feeProfile.totalRoundTripPct)}%)",
          value = CurrencyFormatter.formatPrice(bepToDisplay, quote),
          valueColor = AmberSignal,
        )
        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
        if (previewProjection != null) {
          FeeStatRow(
            label = "Target Jual Take-Profit",
            value = CurrencyFormatter.formatPrice(previewProjection.targetPrice, quote),
            valueColor = BullishEmerald,
          )
          FeeStatRow(
            label = "Estimasi Net Profit Bersih",
            value = "${CurrencyFormatter.formatSignedPercent(previewProjection.netProfitAfterFeePct)} (Gross ${CurrencyFormatter.formatSignedPercent(previewProjection.grossGainPct)})",
            valueColor = if (previewProjection.netProfitAfterFeePct > 0.0) BullishEmerald else BearishRose,
          )
        } else {
          Text(
            text = "Masukkan rasio R:R valid (0.80 – 10.00) untuk menghitung target Take-Profit.",
            style = MaterialTheme.typography.bodySmall,
            color = TextMuted,
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        OutlinedButton(
          onClick = {
            onResetAuto()
            onDismiss()
          },
          shape = RoundedCornerShape(10.dp),
          border = androidx.compose.foundation.BorderStroke(1.dp, BorderHighlight),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary),
          modifier = Modifier
            .weight(0.9f)
            .heightIn(min = 48.dp)
            .testTag("rr_calculator_reset_button"),
        ) {
          Text("Reset Auto", fontWeight = FontWeight.Bold)
        }
        Button(
          onClick = {
            val chosen = validRr ?: return@Button
            onApplyRr(chosen)
            onDismiss()
          },
          enabled = validRr != null,
          colors = ButtonDefaults.buttonColors(containerColor = Ema21Cyan, contentColor = ObsidianBg),
          shape = RoundedCornerShape(10.dp),
          modifier = Modifier
            .weight(1.3f)
            .heightIn(min = 48.dp)
            .testTag("rr_calculator_apply_button"),
        ) {
          Text("Terapkan R:R", fontWeight = FontWeight.Bold)
        }
      }
    }
  }
}
