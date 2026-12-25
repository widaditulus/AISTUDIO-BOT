package com.example.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.TravelExplore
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.bot.AltcoinOpportunity
import com.example.data.bot.FullMarketScanSnapshot
import com.example.data.bot.OrchestrationDecision
import com.example.data.bot.OrchestratorDecisionStatus
import com.example.data.quant.MssType
import com.example.model.AssetTierTag
import com.example.model.Exchange
import com.example.ui.theme.AmberSignal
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

private enum class ScannerModalViewMode {
  RADAR_OPPORTUNITIES,
  ALL_EXCHANGE_PAIRS,
}

@Composable
fun UniversalCoinPickerDialog(
  exchange: Exchange,
  selectedPair: String,
  availablePairs: List<String>,
  onSelectPair: (String) -> Unit,
  onDismiss: () -> Unit,
  fullMarketScan: FullMarketScanSnapshot? = null,
  isScanningFullMarket: Boolean = false,
  autoAltcoinMode: Boolean = false,
  orchestratorDecision: OrchestrationDecision = OrchestrationDecision(),
  onToggleAutoAltcoinMode: (Boolean) -> Unit = {},
  onSelectAltcoinFromRadar: (Exchange, String, Boolean) -> Unit = { _, pair, _ -> onSelectPair(pair) },
  onRefreshFullMarketScanner: () -> Unit = {},
) {
  var searchQuery by remember { mutableStateOf("") }
  val opportunities = fullMarketScan?.opportunities.orEmpty()
  var viewMode by remember(fullMarketScan != null) {
    mutableStateOf(
      if (opportunities.isNotEmpty() || isScanningFullMarket) {
        ScannerModalViewMode.RADAR_OPPORTUNITIES
      } else {
        ScannerModalViewMode.ALL_EXCHANGE_PAIRS
      },
    )
  }

  val mergedPairs = remember(exchange, availablePairs) {
    (exchange.pairs + availablePairs).distinct()
  }

  val filteredOpportunities = remember(opportunities, searchQuery) {
    val q = searchQuery.trim().uppercase()
    if (q.isBlank()) {
      opportunities
    } else {
      val cleanQ = q.replace("/", "")
      opportunities.filter { opp ->
        opp.symbol.uppercase().contains(q) || opp.symbol.replace("/", "").uppercase().contains(cleanQ)
      }
    }
  }

  val filteredPairs = remember(mergedPairs, searchQuery) {
    val q = searchQuery.trim().uppercase()
    if (q.isBlank()) {
      mergedPairs
    } else {
      val cleanQ = q.replace("/", "")
      mergedPairs.filter { pair ->
        pair.uppercase().contains(q) || pair.replace("/", "").uppercase().contains(cleanQ)
      }
    }
  }

  val customNormalizedPair = remember(searchQuery, exchange) {
    normalizeCustomPairInput(searchQuery, exchange)
  }

  Dialog(
    onDismissRequest = onDismiss,
    properties = DialogProperties(usePlatformDefaultWidth = false),
  ) {
    Surface(
      modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 20.dp),
      shape = RoundedCornerShape(20.dp),
      color = CardSurface,
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .border(1.dp, BorderHighlight, RoundedCornerShape(20.dp))
          .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            val pulseAlpha = if (isScanningFullMarket) {
              val modalPulse = rememberInfiniteTransition(label = "scanner_modal_pulse")
              val animated by modalPulse.animateFloat(
                initialValue = 0.4f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(tween(1150), RepeatMode.Reverse),
                label = "scanner_modal_pulse_alpha",
              )
              animated
            } else {
              0.85f
            }
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(7.dp)
                  .alpha(pulseAlpha)
                  .clip(CircleShape)
                  .background(BullishEmerald),
              )
              Text(
                text = "Scanner Top 7 Radar • ${exchange.displayName}",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = TextPrimary,
              )
            }
            val subText = if (fullMarketScan != null) {
              "${fullMarketScan.stage1PassedCount}/${fullMarketScan.totalUniversePairs} lolos likuiditas & spread ≤ 0.35% · ${mergedPairs.size} total pair"
            } else {
              "${mergedPairs.size} pair tersedia (atau ketik simbol bebas)"
            }
            Text(
              text = subText,
              style = MaterialTheme.typography.bodySmall,
              color = TextMuted, softWrap = true,
            )
          }
          Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
              onClick = onRefreshFullMarketScanner,
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("scanner_modal_refresh_button"),
            ) {
              if (isScanningFullMarket) {
                CircularProgressIndicator(color = Ema21Cyan, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
              } else {
                Icon(
                  imageVector = Icons.Default.Refresh,
                  contentDescription = "Pindai Ulang Semua Koin",
                  tint = Ema21Cyan,
                )
              }
            }
            IconButton(
              onClick = onDismiss,
              modifier = Modifier
                .minimumInteractiveComponentSize()
                .testTag("close_coin_picker_button"),
            ) {
              Icon(
                imageVector = Icons.Default.Close,
                contentDescription = "Tutup Scanner Koin",
                tint = TextPrimary,
              )
            }
          }
        }

        // 1-Click Auto-Pilot (AUTO-ALTCOIN) Toggle Card
        val autoColor = when (orchestratorDecision.status) {
          OrchestratorDecisionStatus.BOT_JEDA_CRASH_GUARD -> BearishRose
          OrchestratorDecisionStatus.DECOUPLING_CONTINUING -> Ema21Cyan
          else -> BullishEmerald
        }
        val autoBg = if (orchestratorDecision.status == OrchestratorDecisionStatus.BOT_JEDA_CRASH_GUARD) {
          BearishRoseSoft
        } else if (autoAltcoinMode) {
          BullishEmeraldSoft
        } else {
          ElevatedSurface
        }
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(autoBg)
            .border(1.dp, if (autoAltcoinMode) autoColor else BorderSubtle, RoundedCornerShape(12.dp))
            .padding(horizontal = 11.dp, vertical = 8.dp)
            .testTag("scanner_auto_altcoin_card"),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f).padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
              Icon(imageVector = Icons.Default.Radar, contentDescription = null, tint = autoColor, modifier = Modifier.size(15.dp))
              Text(
                text = "AUTO-ALTCOIN Pilot (1-Klik)",
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = if (autoAltcoinMode) autoColor else TextPrimary,
              )
            }
            Text(
              text = if (autoAltcoinMode) orchestratorDecision.headlineId else "Otomatis kunci altcoin #1 dengan MSS/FVG & Vol Spike tertinggi.",
              style = MaterialTheme.typography.labelSmall,
              color = TextSecondary, softWrap = true,
            )
          }
          Switch(
            checked = autoAltcoinMode,
            onCheckedChange = onToggleAutoAltcoinMode,
            colors = SwitchDefaults.colors(
              checkedThumbColor = ObsidianBg,
              checkedTrackColor = autoColor,
            ),
            modifier = Modifier.testTag("scanner_auto_altcoin_switch"),
          )
        }

        // Mode Tabs: Radar Peluang vs Semua Pair
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          val isRadar = viewMode == ScannerModalViewMode.RADAR_OPPORTUNITIES
          Box(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(9.dp))
              .background(if (isRadar) Ema21Cyan.copy(alpha = 0.18f) else ElevatedSurface)
              .border(1.dp, if (isRadar) Ema21Cyan else BorderSubtle, RoundedCornerShape(9.dp))
              .clickable { viewMode = ScannerModalViewMode.RADAR_OPPORTUNITIES }
              .padding(vertical = 8.dp, horizontal = 6.dp)
              .testTag("scanner_tab_radar"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "Top 7 & Radar (${filteredOpportunities.size})",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = if (isRadar) Ema21Cyan else TextSecondary,
              softWrap = true,
            )
          }
          Box(
            modifier = Modifier
              .weight(1f)
              .minimumInteractiveComponentSize()
              .clip(RoundedCornerShape(9.dp))
              .background(if (!isRadar) BullishEmeraldSoft else ElevatedSurface)
              .border(1.dp, if (!isRadar) BullishEmerald else BorderSubtle, RoundedCornerShape(9.dp))
              .clickable { viewMode = ScannerModalViewMode.ALL_EXCHANGE_PAIRS }
              .padding(vertical = 8.dp, horizontal = 6.dp)
              .testTag("scanner_tab_all_pairs"),
            contentAlignment = Alignment.Center,
          ) {
            Text(
              text = "Semua Pair (${filteredPairs.size})",
              style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
              color = if (!isRadar) BullishEmerald else TextSecondary,
              softWrap = true,
            )
          }
        }

        OutlinedTextField(
          value = searchQuery,
          onValueChange = { searchQuery = it },
          placeholder = {
            Text(
              text = "Cari koin (cth: SOL, SUI, PEPE, RENDER)...",
              style = MaterialTheme.typography.bodySmall,
              color = TextMuted,
            )
          },
          leadingIcon = {
            Icon(imageVector = Icons.Default.Search, contentDescription = null, tint = Ema21Cyan)
          },
          trailingIcon = {
            if (searchQuery.isNotEmpty()) {
              IconButton(onClick = { searchQuery = "" }) {
                Icon(imageVector = Icons.Default.Close, contentDescription = "Hapus Pencarian", tint = TextMuted)
              }
            }
          },
          singleLine = true,
          textStyle = MonoTabularStyle.copy(fontSize = 14.sp, color = TextPrimary),
          colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Ema21Cyan,
            unfocusedBorderColor = BorderHighlight,
            focusedContainerColor = ElevatedSurface,
            unfocusedContainerColor = ElevatedSurface,
          ),
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier
            .fillMaxWidth()
            .testTag("coin_search_input"),
        )

        if (customNormalizedPair != null && customNormalizedPair !in filteredPairs) {
          Button(
            onClick = { onSelectPair(customNormalizedPair) },
            colors = ButtonDefaults.buttonColors(containerColor = BullishEmerald, contentColor = ObsidianBg),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
              .fillMaxWidth()
              .minimumInteractiveComponentSize()
              .testTag("custom_coin_submit_button"),
          ) {
            Icon(imageVector = Icons.Default.TravelExplore, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(8.dp))
            Text(
              text = "Analisa Koin Kustom: $customNormalizedPair",
              style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
            )
          }
        }

        var visibleOppLimit by rememberSaveable(exchange.id, searchQuery) { mutableStateOf(50) }
        var visiblePairLimit by rememberSaveable(exchange.id, searchQuery) { mutableStateOf(50) }

        LazyColumn(
          modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 360.dp),
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          if (viewMode == ScannerModalViewMode.RADAR_OPPORTUNITIES) {
            val pagedOpps = filteredOpportunities.take(visibleOppLimit)
            items(pagedOpps, key = { "${it.exchange.id}|${it.symbol}" }) { opp ->
              ScannerOpportunityRow(
                opp = opp,
                isSelected = opp.symbol.equals(selectedPair, ignoreCase = true),
                onInspect = { onSelectAltcoinFromRadar(opp.exchange, opp.symbol, false) },
                onTargetBot = { onSelectAltcoinFromRadar(opp.exchange, opp.symbol, true) },
              )
            }
            if (filteredOpportunities.size > pagedOpps.size) {
              item(key = "load_more_opps") {
                OutlinedButton(
                  onClick = { visibleOppLimit += 50 },
                  modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("coin_picker_load_more_opps"),
                ) {
                  Text(
                    text = "Muat lebih banyak (${filteredOpportunities.size - pagedOpps.size} tersisa)",
                    color = Ema21Cyan,
                  )
                }
              }
            }
            if (filteredOpportunities.isEmpty()) {
              item {
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = if (isScanningFullMarket) {
                      "Sedang memindai peluang seluruh altcoin ${exchange.displayName}..."
                    } else {
                      "Belum ada altcoin radar cocok dengan pencarian/filter."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                  )
                  OutlinedButton(
                    onClick = { viewMode = ScannerModalViewMode.ALL_EXCHANGE_PAIRS },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                  ) {
                    Text("Lihat Semua ${mergedPairs.size} Pair", color = Ema21Cyan)
                  }
                }
              }
            }
          } else {
            val pagedPairs = filteredPairs.take(visiblePairLimit)
            items(pagedPairs, key = { it }) { pair ->
              val isSelected = pair == selectedPair
              val isPopular = pair in exchange.pairs
              Row(
                modifier = Modifier
                  .fillMaxWidth()
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(10.dp))
                  .background(if (isSelected) BullishEmeraldSoft else ElevatedSurface)
                  .border(
                    width = 1.dp,
                    color = if (isSelected) BullishEmerald else BorderSubtle,
                    shape = RoundedCornerShape(10.dp),
                  )
                  .clickable { onSelectPair(pair) }
                  .padding(horizontal = 12.dp, vertical = 10.dp)
                  .testTag("coin_picker_item_$pair"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
              ) {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(
                    text = pair,
                    style = MonoTabularStyle.copy(fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    color = if (isSelected) BullishEmerald else TextPrimary,
                  )
                  if (isPopular) {
                    Box(
                      modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(Ema21Cyan.copy(alpha = 0.2f))
                        .border(1.dp, Ema21Cyan.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                      Text(
                        text = "POPULER",
                        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                        color = Ema21Cyan,
                      )
                    }
                  }
                }

                if (isSelected) {
                  Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = "Terpilih",
                    tint = BullishEmerald,
                    modifier = Modifier.size(18.dp),
                  )
                } else {
                  Text(
                    text = exchange.quoteCurrencyForPair(pair),
                    style = MonoTabularStyle.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Bold),
                    color = TextMuted,
                  )
                }
              }
            }

            if (filteredPairs.size > visiblePairLimit) {
              item(key = "load_more_pairs") {
                OutlinedButton(
                  onClick = { visiblePairLimit += 50 },
                  modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("coin_picker_load_more_pairs"),
                ) {
                  Text(
                    text = "Muat +50 pair (${filteredPairs.size - visiblePairLimit} tersisa)",
                    color = Ema21Cyan,
                  )
                }
              }
            }
            if (filteredPairs.isEmpty()) {
              item {
                Column(
                  modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 18.dp),
                  horizontalAlignment = Alignment.CenterHorizontally,
                  verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                  Text(
                    text = "Pair tidak ditemukan di daftar.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                  )
                  Text(
                    text = "Ketik simbol koin (misal: WIF atau WIF/USDT) untuk memuat langsung.",
                    style = MaterialTheme.typography.bodySmall,
                    color = TextMuted,
                  )
                }
              }
            }
          }
        }

        HorizontalDivider(color = BorderSubtle, thickness = 1.dp)
        Text(
          text = "Top 7 Radar (BTC, ETH + 5 Altcoin) • Filter Anti-Trap Spread ≤ 0.35% • Closed-Candle Liquidity & SMC.",
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScannerOpportunityRow(
  opp: AltcoinOpportunity,
  isSelected: Boolean,
  onInspect: () -> Unit,
  onTargetBot: () -> Unit,
) {
  val quote = opp.exchange.quoteCurrencyForPair(opp.symbol)
  val scoreColor = when {
    opp.potentialScore >= 80 -> BullishEmerald
    opp.potentialScore >= 60 -> Ema21Cyan
    else -> AmberSignal
  }
  val mssShort = when (opp.structure.mssType) {
    MssType.BULLISH_MSS -> "MSS+"
    MssType.CAPITULATION_SWEEP -> "SWEEP"
    MssType.FAKEOUT_LIQUIDITY_SWEEP -> "FAKEOUT"
    MssType.NONE -> "NEUTRAL"
  }
  val volShort = if (quote.equals("IDR", ignoreCase = true)) {
    "Rp ${String.format(Locale.US, "%.1f", opp.quoteVolume24h / 1_000_000_000.0)}M"
  } else {
    "$${String.format(Locale.US, "%.0f", opp.quoteVolume24h / 1_000.0)}K"
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .minimumInteractiveComponentSize()
      .clip(RoundedCornerShape(10.dp))
      .background(if (isSelected) BullishEmeraldSoft else ElevatedSurface)
      .border(
        width = 1.dp,
        color = if (isSelected) BullishEmerald else BorderSubtle,
        shape = RoundedCornerShape(10.dp),
      )
      .clickable(onClick = onInspect)
      .padding(horizontal = 10.dp, vertical = 8.dp)
      .testTag("scanner_opp_row_${opp.symbol}"),
    verticalArrangement = Arrangement.spacedBy(5.dp),
  ) {
    // Baris 1 (Header): pair + badge skor + tombol Bot. Pair mengambil sisa lebar.
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = opp.symbol,
        modifier = Modifier.weight(1f).padding(end = 6.dp),
        style = MonoTabularStyle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.Bold),
        color = if (isSelected) BullishEmerald else TextPrimary,
        maxLines = 1,
        softWrap = false,
      )
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(scoreColor.copy(alpha = 0.16f))
            .border(1.dp, scoreColor.copy(alpha = 0.7f), RoundedCornerShape(5.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            text = "${opp.potentialScore}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = scoreColor,
            maxLines = 1,
            softWrap = false,
          )
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(BullishEmerald)
            .clickable(onClick = onTargetBot)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag("scanner_opp_bot_${opp.symbol}"),
        ) {
          Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            Icon(imageVector = Icons.Default.Bolt, contentDescription = "Target ke Bot", tint = ObsidianBg, modifier = Modifier.size(12.dp))
            Text(
              text = "Bot",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = ObsidianBg,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }
    }

    // Baris 2 (Badges): FlowRow menjaga tiap badge tetap satu baris utuh.
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      val tierColor = if (opp.tierTag == AssetTierTag.UTAMA_BTC_ETH) AmberSignal else Ema21Cyan
      Text(
        text = opp.tierTag.badgeText,
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        color = tierColor,
        maxLines = 1,
        softWrap = false,
      )
      opp.primaryTag?.let { tag ->
        Text(
          text = tag.badgeText,
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = scoreColor,
          maxLines = 1,
          softWrap = false,
        )
      }
    }

    // Baris 3 (Harga & Metrik): dua sub-baris, tiap metrik atomik agar tidak terpotong.
    val rsSign = if (opp.relativeStrengthVsBtcPct >= 0.0) "+" else ""
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      ScannerMetricText("${CurrencyFormatter.formatPrice(opp.lastPrice, quote)}", TextSecondary)
      ScannerMetricText("· Vol $volShort", TextSecondary)
      ScannerMetricText("· Spr ${String.format(Locale.US, "%.2f", opp.spreadPct)}%", TextSecondary)
      ScannerMetricText("· ATR ${String.format(Locale.US, "%.2f", opp.atr15mPct)}%", TextSecondary)
    }
    FlowRow(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
      ScannerMetricText(
        "vsBTC $rsSign${String.format(Locale.US, "%.1f", opp.relativeStrengthVsBtcPct)}%",
        if (opp.isDecouplingVsBtc) Ema21Cyan else TextMuted,
      )
      ScannerMetricText("· $mssShort", TextMuted)
    }
  }
}

@Composable
private fun ScannerMetricText(text: String, color: Color) {
  Text(
    text = text,
    style = MonoTabularStyle.copy(fontSize = 11.sp),
    color = color,
    maxLines = 1,
    softWrap = false,
  )
}

fun normalizeCustomPairInput(input: String, exchange: Exchange): String? {
  val cleaned = input.trim().uppercase().replace(" ", "")
  if (cleaned.length < 2) return null
  if (cleaned.contains("/")) {
    val parts = cleaned.split("/")
    if (parts.size != 2 || parts[0].isBlank() || parts[1].isBlank()) return null
    return "${parts[0]}/${parts[1]}"
  }
  val defaultQuote = exchange.quoteCurrency
  if (cleaned.endsWith("USDT") && cleaned.length > 4) {
    return "${cleaned.removeSuffix("USDT")}/USDT"
  }
  if (cleaned.endsWith("IDR") && cleaned.length > 3 && exchange == Exchange.INDODAX) {
    return "${cleaned.removeSuffix("IDR")}/IDR"
  }
  return "$cleaned/$defaultQuote"
}
