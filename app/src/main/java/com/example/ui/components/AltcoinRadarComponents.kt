package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.bot.AltcoinOpportunity
import com.example.data.bot.FullMarketScanSnapshot
import com.example.data.bot.FullMarketScreener
import com.example.data.bot.OrchestrationDecision
import com.example.data.bot.OrchestratorDecisionStatus
import com.example.data.bot.ScreenerSignalTag
import com.example.data.quant.MssType
import com.example.data.quant.PendingFvgLimitOrder
import com.example.model.AssetTierTag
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
import java.util.Locale

/**
 * Active bot pairs always lead: BTC, ETH, then the rest of the active set
 * (alphabetical), then inactive pairs in their original order.
 */
fun prioritizeTickerPairs(
  availablePairs: List<String>,
  activeBotPairs: List<String>,
): List<String> {
  fun base(pair: String) = pair.substringBefore('/').trim().uppercase(Locale.US)
  fun rank(pair: String) = when (base(pair)) {
    "BTC" -> 0
    "ETH" -> 1
    else -> 2
  }
  val active = activeBotPairs
    .map { it.trim().uppercase(Locale.US) }
    .filter { it.isNotBlank() }
    .distinct()
    .sortedWith(compareBy({ rank(it) }, { it }))
  val rest = availablePairs
    .map { it.trim().uppercase(Locale.US) }
    .filter { it.isNotBlank() }
    .distinct()
    .filterNot { it in active }
  return active + rest
}

@Composable
fun LiveTopAltcoinTickerStrip(
  exchange: Exchange,
  selectedPair: String,
  scanSnapshot: FullMarketScanSnapshot?,
  isScanning: Boolean,
  autoAltcoinMode: Boolean,
  orchestratorDecision: OrchestrationDecision,
  onSelectAltcoin: (Exchange, String) -> Unit,
  onOpenAllScanner: () -> Unit,
  activeBotPairs: List<String> = emptyList(),
  modifier: Modifier = Modifier,
) {
  val rawTop = scanSnapshot?.top4Strip.orEmpty()
  val opportunityPool = (rawTop + scanSnapshot?.opportunities.orEmpty())
    .distinctBy { it.symbol.uppercase(Locale.US) }
  val opportunityBySymbol = opportunityPool.associateBy { it.symbol.uppercase(Locale.US) }
  val top4 = prioritizeTickerPairs(opportunityPool.map { it.symbol }, activeBotPairs)
    .mapNotNull { opportunityBySymbol[it] }
    .take(maxOf(4, activeBotPairs.size + 2))
  val btc1h = scanSnapshot?.btc1hChangePct ?: orchestratorDecision.btc1hChangePct
  val btcColor = when {
    btc1h <= -3.5 -> BearishRose
    btc1h < 0.0 -> AmberSignal
    else -> BullishEmerald
  }

  Surface(
    color = CardSurface,
    modifier = modifier
      .fillMaxWidth()
      .testTag("top_altcoin_strip"),
  ) {
    Column {
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        // BTC Macro Benchmark Chip
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(btcColor.copy(alpha = 0.14f))
            .border(1.dp, btcColor.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .clickable(onClick = onOpenAllScanner)
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .testTag("top_strip_btc_benchmark"),
        ) {
          val sign = if (btc1h >= 0.0) "+" else ""
          Text(
            text = "BTC 1J $sign${String.format(Locale.US, "%.2f", btc1h)}%",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = btcColor,
            maxLines = 1,
          )
        }

        if (autoAltcoinMode) {
          val isPaused = orchestratorDecision.status == OrchestratorDecisionStatus.BOT_JEDA_CRASH_GUARD
          val autoColor = if (isPaused) BearishRose else Ema21Cyan
          Box(
            modifier = Modifier
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(50))
              .background(autoColor.copy(alpha = 0.14f))
              .clickable(onClick = onOpenAllScanner)
              .padding(horizontal = 10.dp, vertical = 5.dp)
              .testTag("top_strip_auto_pilot_badge"),
          ) {
            Text(
              text = if (isPaused) "Bot Jeda" else "Auto #1 ${orchestratorDecision.lockedPair ?: "..."}",
              style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = autoColor,
              maxLines = 1,
            )
          }
        }

        if (top4.isEmpty()) {
          Row(
            modifier = Modifier
              .clip(RoundedCornerShape(8.dp))
              .background(ElevatedSurface)
              .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
              .clickable(onClick = onOpenAllScanner)
              .padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            if (isScanning) {
              CircularProgressIndicator(
                color = Ema21Cyan,
                strokeWidth = 2.dp,
                modifier = Modifier.size(12.dp),
              )
            }
            Text(
              text = if (isScanning) {
                "Memindai seluruh altcoin ${exchange.displayName}..."
              } else {
                "Buka Radar Semua Altcoin (${exchange.displayName})"
              },
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
              color = TextSecondary,
              maxLines = 1,
            )
          }
        } else {
          top4.forEachIndexed { idx, opp ->
            val isSelected = opp.symbol.equals(selectedPair, ignoreCase = true)
            val tagIcon = when (opp.primaryTag) {
              ScreenerSignalTag.EARLY_PUMP -> "🔥"
              ScreenerSignalTag.BULLISH_MSS -> "⚡"
              ScreenerSignalTag.DECOUPLING -> "🛡️"
              ScreenerSignalTag.OVERSOLD_BOUNCE -> "🎯"
              null -> ""
            }
            val scoreColor = when {
              opp.potentialScore >= 80 -> BullishEmerald
              opp.potentialScore >= 60 -> Ema21Cyan
              else -> AmberSignal
            }
            Row(
              modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(if (isSelected) BullishEmeraldSoft else ElevatedSurface)
                .border(
                  width = 1.dp,
                  color = if (isSelected) BullishEmerald else scoreColor.copy(alpha = 0.55f),
                  shape = RoundedCornerShape(8.dp),
                )
                .clickable { onSelectAltcoin(opp.exchange, opp.symbol) }
                .padding(horizontal = 8.dp, vertical = 5.dp)
                .testTag("top_altcoin_chip_${opp.symbol}"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
              Text(
                text = "${idx + 1}. ${opp.symbol}",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = if (isSelected) BullishEmerald else TextPrimary,
                maxLines = 1,
              )
              Text(
                text = "${opp.potentialScore}$tagIcon",
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = scoreColor,
                maxLines = 1,
              )
            }
          }
        }

        // Open All-Market Scanner Pill
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Ema21Cyan.copy(alpha = 0.14f))
            .border(1.dp, Ema21Cyan.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
            .clickable(onClick = onOpenAllScanner)
            .padding(horizontal = 8.dp, vertical = 5.dp)
            .testTag("top_strip_all_coins_button"),
        ) {
          Text(
            text = "Semua Koin (${scanSnapshot?.opportunities?.size ?: 0})",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
            maxLines = 1,
          )
        }
      }
      HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
    }
  }
}

@Composable
fun AltcoinRadarSectionCard(
  exchange: Exchange,
  selectedPair: String,
  scanSnapshot: FullMarketScanSnapshot?,
  isScanning: Boolean,
  maxItems: Int = 8,
  onRefreshScan: () -> Unit,
  onInspectAltcoin: (Exchange, String) -> Unit,
  onTargetAltcoinInBot: (Exchange, String) -> Unit,
  onOpenAllScanner: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val opportunities = (scanSnapshot?.top7Radar?.takeIf { it.isNotEmpty() } ?: scanSnapshot?.opportunities.orEmpty()).take(maxItems.coerceAtLeast(7))
  val totalCount = scanSnapshot?.opportunities?.size ?: 0
  val isRadarActive = opportunities.isNotEmpty() || isScanning
  val (headerPulseAlpha, headerPulseScale) = if (isRadarActive) {
    val radarPulseTransition = rememberInfiniteTransition(label = "radar_card_pulse")
    val alpha by radarPulseTransition.animateFloat(
      initialValue = 0.45f,
      targetValue = 1.0f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 1200),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "radar_header_alpha",
    )
    val scale by radarPulseTransition.animateFloat(
      initialValue = 0.97f,
      targetValue = 1.03f,
      animationSpec = infiniteRepeatable(
        animation = tween(durationMillis = 1200),
        repeatMode = RepeatMode.Reverse,
      ),
      label = "radar_header_scale",
    )
    alpha to scale
  } else {
    0.7f to 1.0f
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, Ema21Cyan.copy(alpha = 0.24f + 0.18f * headerPulseAlpha), RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("altcoin_radar_section"),
    verticalArrangement = Arrangement.spacedBy(10.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        modifier = Modifier.weight(1f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Box(
          modifier = Modifier
            .size(28.dp)
            .clip(CircleShape)
            .background(Ema21Cyan.copy(alpha = 0.09f * headerPulseAlpha)),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Default.Radar,
            contentDescription = "Radar Peluang Top 7 Crypto",
            tint = Ema21Cyan,
            modifier = Modifier
              .size(20.dp)
              .graphicsLayer {
                scaleX = headerPulseScale
                scaleY = headerPulseScale
              },
          )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Box(
              modifier = Modifier
                .size(7.dp)
                .alpha(headerPulseAlpha)
                .clip(CircleShape)
                .background(BullishEmerald),
            )
            Text(
              text = "Radar Top 7 Crypto (BTC, ETH + 5 Altcoin)",
              style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
              color = TextPrimary,
              softWrap = true,
            )
          }
          val telemetry = if (scanSnapshot != null) {
            "${exchange.displayName}: ${scanSnapshot.stage1PassedCount}/${scanSnapshot.totalUniversePairs} lolos likuiditas & spread ≤ 0.35% · ${scanSnapshot.stage2EvaluatedCount} dianalisa SMC"
          } else {
            "Memindai Top 7 Radar ${exchange.displayName} (closed-candle Liquidity + SMC)"
          }
          Text(
            text = telemetry,
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
            softWrap = true,
          )
        }
      }

      IconButton(
        onClick = onRefreshScan,
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .testTag("altcoin_radar_refresh_button"),
      ) {
        if (isScanning) {
          CircularProgressIndicator(
            color = Ema21Cyan,
            strokeWidth = 2.dp,
            modifier = Modifier.size(18.dp),
          )
        } else {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = "Pindai Ulang Altcoin Radar",
            tint = Ema21Cyan,
          )
        }
      }
    }

    if (scanSnapshot != null) {
      val btc1h = scanSnapshot.btc1hChangePct
      val btc4h = scanSnapshot.btc4hChangePct
      val btcColor = when {
        btc1h <= -3.5 -> BearishRose
        btc1h < 0.0 -> AmberSignal
        else -> BullishEmerald
      }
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
        Text(
          text = "Benchmark Makro ${scanSnapshot.btcSymbol}",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
        )
        Text(
          text = "1J ${formatSignedPct(btc1h)} • 4J ${formatSignedPct(btc4h)}",
          style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
          color = btcColor,
        )
      }
    }

    if (opportunities.isEmpty()) {
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .padding(14.dp),
        contentAlignment = Alignment.Center,
      ) {
        Text(
          text = if (isScanning) {
            "Sedang menyaring likuiditas, spread, & Smart Money Structure seluruh bursa..."
          } else {
            "Belum ada altcoin yang memenuhi syarat Stage 1 (Likuiditas & Spread ≤ 0.35%). Ketuk Pindai Ulang."
          },
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary,
        )
      }
    } else {
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        opportunities.forEach { opp ->
          AltcoinOpportunityDetailRow(
            opp = opp,
            isSelected = opp.symbol.equals(selectedPair, ignoreCase = true),
            onInspect = { onInspectAltcoin(opp.exchange, opp.symbol) },
            onTargetInBot = { onTargetAltcoinInBot(opp.exchange, opp.symbol) },
          )
        }
      }
    }

    if (totalCount > opportunities.size || totalCount > 0) {
      OutlinedButton(
        onClick = onOpenAllScanner,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(min = 48.dp)
          .testTag("altcoin_radar_open_all_button"),
      ) {
        Icon(imageVector = Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = "Lihat Semua $totalCount Altcoin & Auto-Pilot",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AltcoinOpportunityDetailRow(
  opp: AltcoinOpportunity,
  isSelected: Boolean,
  onInspect: () -> Unit,
  onTargetInBot: () -> Unit,
) {
  val quote = opp.exchange.quoteCurrencyForPair(opp.symbol)
  val scoreColor = when {
    opp.potentialScore >= 80 -> BullishEmerald
    opp.potentialScore >= 60 -> Ema21Cyan
    else -> AmberSignal
  }
  val mssLabel = when (opp.structure.mssType) {
    MssType.BULLISH_MSS -> "BULLISH MSS"
    MssType.CAPITULATION_SWEEP -> "CAPITULATION SWEEP"
    MssType.FAKEOUT_LIQUIDITY_SWEEP -> "FAKEOUT BLOCKED"
    MssType.NONE -> "NETRAL"
  }
  val mssColor = when (opp.structure.mssType) {
    MssType.BULLISH_MSS -> BullishEmerald
    MssType.CAPITULATION_SWEEP -> Ema21Cyan
    MssType.FAKEOUT_LIQUIDITY_SWEEP -> BearishRose
    MssType.NONE -> TextMuted
  }
  val fvgText = opp.structure.activeFvg?.takeIf { it.isValid }?.let { fvg ->
    "${CurrencyFormatter.formatPrice(fvg.lowEdge, quote)}–${CurrencyFormatter.formatPrice(fvg.highEdge, quote)}"
  } ?: "Belum ada FVG"

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(11.dp))
      .background(if (isSelected) BullishEmeraldSoft else ElevatedSurface)
      .border(
        width = 1.dp,
        color = if (isSelected) BullishEmerald else BorderSubtle,
        shape = RoundedCornerShape(11.dp),
      )
      .padding(10.dp)
      .testTag("altcoin_radar_card_${opp.symbol}"),
    verticalArrangement = Arrangement.spacedBy(7.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.Top,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(5.dp),
          verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
          Text(
            text = opp.symbol,
            style = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          val tierColor = if (opp.tierTag == AssetTierTag.UTAMA_BTC_ETH) AmberSignal else Ema21Cyan
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(5.dp))
              .background(tierColor.copy(alpha = 0.14f))
              .border(1.dp, tierColor.copy(alpha = 0.55f), RoundedCornerShape(5.dp))
              .padding(horizontal = 5.dp, vertical = 2.dp),
          ) {
            Text(
              text = opp.tierTag.badgeText,
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = tierColor,
              softWrap = true,
            )
          }
          opp.primaryTag?.let { tag ->
            Box(
              modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(scoreColor.copy(alpha = 0.16f))
                .border(1.dp, scoreColor.copy(alpha = 0.6f), RoundedCornerShape(5.dp))
                .padding(horizontal = 5.dp, vertical = 2.dp),
            ) {
              Text(
                text = tag.badgeText,
                style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                color = scoreColor,
                softWrap = true,
              )
            }
          }
        }
        // Baris 1: Harga & Perubahan 1J
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(6.dp),
          verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
          Text(
            text = CurrencyFormatter.formatPrice(opp.lastPrice, quote),
            style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold),
            color = TextPrimary,
          )
          Text(
            text = "1J ${formatSignedPct(opp.change1hPct)}",
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = TextSecondary,
          )
        }
        // Baris 2: Volume 24j penuh
        Text(
          text = "Vol24h: ${formatCompactQuote(opp.quoteVolume24h, quote)}",
          style = MonoTabularStyle.copy(fontSize = 11.sp),
          color = TextSecondary,
          softWrap = true,
        )
      }

      Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(scoreColor.copy(alpha = 0.18f))
            .border(1.dp, scoreColor, RoundedCornerShape(7.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        ) {
          Text(
            text = "SKOR ${opp.potentialScore}",
            style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
            color = scoreColor,
          )
        }
        val resNet = opp.netProfitAtResistancePct
        val resColor = when {
          resNet >= FullMarketScreener.MIN_ENTRY_EXPECTED_NET_PCT -> BullishEmerald
          resNet >= 0.0 -> AmberSignal
          else -> BearishRose
        }
        val resSign = if (resNet >= 0.0) "+" else ""
        Text(
          text = "Ruang Res $resSign${String.format(Locale.US, "%.2f", resNet)}%",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = resColor,
          softWrap = true,
        )
      }
    }

    // 4-Metric Quant & SMC Grid (2x2 on narrow screens via FlowRow / Row)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        RadarMiniMetric(
          label = "MSS",
          value = mssLabel,
          valueColor = mssColor,
          modifier = Modifier.weight(1f),
        )
        RadarMiniMetric(
          label = "Vol Spike",
          value = "${String.format(Locale.US, "%.1f", opp.volumeSpikeRatio)}x",
          valueColor = if (opp.hasVolumeSpikeAnomaly) BullishEmerald else TextPrimary,
          modifier = Modifier.weight(1f),
        )
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        RadarMiniMetric(
          label = "vs BTC",
          value = formatSignedPct(opp.relativeStrengthVsBtcPct),
          valueColor = if (opp.isDecouplingVsBtc) Ema21Cyan else TextSecondary,
          modifier = Modifier.weight(1f),
        )
        RadarMiniMetric(
          label = "Spread / ATR",
          value = "${String.format(Locale.US, "%.2f", opp.spreadPct)}% / ${String.format(Locale.US, "%.2f", opp.atr15mPct)}%",
          valueColor = if (opp.isOptimalAtrBand) BullishEmerald else TextSecondary,
          modifier = Modifier.weight(1f),
        )
      }
    }

    // Baris 3: Zona FVG penuh
    Text(
      text = "Zona FVG: $fvgText",
      style = MonoTabularStyle.copy(fontSize = 11.sp),
      color = TextMuted,
      softWrap = true,
    )
    // Baris 4: Strategi penuh
    Text(
      text = "Strategi: ${opp.recommendedStrategy.titleId}",
      style = MaterialTheme.typography.labelSmall,
      color = TextSecondary,
      softWrap = true,
    )

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      OutlinedButton(
        onClick = onInspect,
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .testTag("radar_inspect_${opp.symbol}"),
      ) {
        Icon(imageVector = Icons.AutoMirrored.Filled.ShowChart, contentDescription = null, modifier = Modifier.size(15.dp))
        Spacer(modifier = Modifier.width(5.dp))
        Text("Analisa", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
      }
      Button(
        onClick = onTargetInBot,
        colors = ButtonDefaults.buttonColors(containerColor = BullishEmerald, contentColor = ObsidianBg),
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
        modifier = Modifier
          .weight(1f)
          .heightIn(min = 48.dp)
          .testTag("radar_target_bot_${opp.symbol}"),
      ) {
        Icon(imageVector = Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(15.dp))
        Spacer(modifier = Modifier.width(5.dp))
        Text("+ Target Bot", style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold))
      }
    }
  }
}

@Composable
private fun RadarMiniMetric(
  label: String,
  value: String,
  valueColor: Color,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier
      .clip(RoundedCornerShape(7.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(7.dp))
      .padding(horizontal = 6.dp, vertical = 4.dp),
  ) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
      color = TextMuted,
      softWrap = true,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
      color = valueColor,
      softWrap = true,
    )
  }
}

@Composable
fun AutoAltcoinOrchestratorBotCard(
  autoAltcoinMode: Boolean,
  decision: OrchestrationDecision,
  pendingFvgOrders: List<PendingFvgLimitOrder>,
  targetExchange: Exchange,
  onToggleAutoAltcoin: (Boolean) -> Unit,
  onOpenAllScanner: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val statusColor = when (decision.status) {
    OrchestratorDecisionStatus.BOT_JEDA_CRASH_GUARD -> BearishRose
    OrchestratorDecisionStatus.DECOUPLING_CONTINUING -> Ema21Cyan
    OrchestratorDecisionStatus.LOCKED_ALTCOIN -> BullishEmerald
    OrchestratorDecisionStatus.WAITING_SETUP -> AmberSignal
    OrchestratorDecisionStatus.MANUAL_PAIR_MODE -> TextSecondary
  }
  val statusBg = when (decision.status) {
    OrchestratorDecisionStatus.BOT_JEDA_CRASH_GUARD -> BearishRoseSoft
    OrchestratorDecisionStatus.DECOUPLING_CONTINUING -> Ema21Cyan.copy(alpha = 0.14f)
    OrchestratorDecisionStatus.LOCKED_ALTCOIN -> BullishEmeraldSoft
    OrchestratorDecisionStatus.WAITING_SETUP -> AmberSignalSoft
    OrchestratorDecisionStatus.MANUAL_PAIR_MODE -> ElevatedSurface
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, if (autoAltcoinMode) statusColor.copy(alpha = 0.7f) else BorderSubtle, RoundedCornerShape(14.dp))
      .padding(12.dp)
      .testTag("bot_auto_altcoin_card"),
    verticalArrangement = Arrangement.spacedBy(8.dp),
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
          imageVector = Icons.Default.Shield,
          contentDescription = "Auto-Altcoin Pilot",
          tint = if (autoAltcoinMode) statusColor else TextMuted,
          modifier = Modifier.size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Auto-Altcoin Pilot (SMC + Anti-Pause)",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Pindai semua altcoin ${targetExchange.displayName}, kunci koin #1 terkuat, & lanjut saat BTC koreksi non-crash.",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(if (autoAltcoinMode) statusColor.copy(alpha = 0.16f) else ElevatedSurface)
          .border(1.dp, if (autoAltcoinMode) statusColor.copy(alpha = 0.65f) else BorderSubtle, RoundedCornerShape(6.dp))
          .padding(horizontal = 8.dp, vertical = 4.dp)
          .testTag("bot_auto_altcoin_mode_pill"),
      ) {
        Text(
          text = if (autoAltcoinMode) "AUTO-RADAR TOP 7" else "CHECKLIST MANUAL",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = if (autoAltcoinMode) statusColor else TextSecondary,
          maxLines = 1,
        )
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(statusBg)
        .border(1.dp, statusColor.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
        .padding(horizontal = 10.dp, vertical = 8.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = decision.headlineId,
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = statusColor,
        )
        Text(
          text = decision.detailId,
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      }
      Box(
        modifier = Modifier
          .padding(start = 8.dp)
          .clip(RoundedCornerShape(6.dp))
          .background(CardSurface)
          .border(1.dp, BorderHighlight, RoundedCornerShape(6.dp))
          .padding(horizontal = 7.dp, vertical = 4.dp),
      ) {
        Text(
          text = "BTC ${formatSignedPct(decision.btc1hChangePct)}",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = if (decision.btc1hChangePct <= -3.5) BearishRose else if (decision.btc1hChangePct < 0.0) AmberSignal else BullishEmerald,
        )
      }
    }

    // Unified Diagnostic HUD: Real-time 4-Layer Pipeline Status Micro-Log
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(ObsidianBg.copy(alpha = 0.72f))
        .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
        .padding(horizontal = 9.dp, vertical = 7.dp)
        .testTag("bot_pipeline_status_hud"),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "PIPELINE STATUS",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
        if (decision.isPositionLocked) {
          Text(
            text = "LOCKED (MAX 1 POS)",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = BullishEmerald,
          )
        }
      }
      Text(
        text = decision.pipelineStatusLine.ifBlank { decision.headlineId },
        style = MonoTabularStyle.copy(fontSize = 11.sp, lineHeight = 14.5.sp),
        color = TextSecondary,
        softWrap = true,
      )
    }

    if (pendingFvgOrders.isNotEmpty()) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(ElevatedSurface)
          .border(1.dp, Ema21Cyan.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
          .padding(9.dp)
          .testTag("pending_fvg_orders_box"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Text(
          text = "Antrean Limit Buy FVG (${pendingFvgOrders.size} Aktif · TTL 5 Candle)",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
        pendingFvgOrders.forEach { fvgOrder ->
          val quote = targetExchange.quoteCurrencyForPair(fvgOrder.pair)
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = "${fvgOrder.pair} @ ${CurrencyFormatter.formatPrice(fvgOrder.limitEntryPrice, quote)}",
              style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
              color = TextPrimary,
            )
            Text(
              text = "Sisa ${fvgOrder.remainingCandles}/${fvgOrder.maxTtlCandles} candle",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
              color = AmberSignal,
            )
          }
        }
      }
    }

    OutlinedButton(
      onClick = onOpenAllScanner,
      shape = RoundedCornerShape(9.dp),
      colors = ButtonDefaults.outlinedButtonColors(contentColor = Ema21Cyan),
      modifier = Modifier
        .fillMaxWidth()
        .heightIn(min = 48.dp)
        .testTag("bot_open_altcoin_scanner_button"),
    ) {
      Icon(imageVector = Icons.Default.Radar, contentDescription = null, modifier = Modifier.size(16.dp))
      Spacer(modifier = Modifier.width(6.dp))
      Text(
        text = "Buka Radar Semua Altcoin (${targetExchange.displayName})",
        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
      )
    }
  }
}

private fun formatSignedPct(value: Double): String {
  val sign = if (value >= 0.0) "+" else ""
  return "$sign${String.format(Locale.US, "%.2f", value)}%"
}

private fun formatCompactQuote(amount: Double, quote: String): String {
  return if (quote.equals("IDR", ignoreCase = true)) {
    when {
      amount >= 1_000_000_000.0 -> "Rp ${String.format(Locale.US, "%.1f", amount / 1_000_000_000.0)}M"
      amount >= 1_000_000.0 -> "Rp ${String.format(Locale.US, "%.0f", amount / 1_000_000.0)}Jt"
      else -> CurrencyFormatter.formatIdr(amount)
    }
  } else {
    when {
      amount >= 1_000_000.0 -> "$${String.format(Locale.US, "%.1f", amount / 1_000_000.0)}M"
      amount >= 1_000.0 -> "$${String.format(Locale.US, "%.0f", amount / 1_000.0)}K"
      else -> CurrencyFormatter.formatUsd(amount)
    }
  }
}
