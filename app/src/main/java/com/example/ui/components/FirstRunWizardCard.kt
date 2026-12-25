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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.Exchange
import com.example.model.ScalpingStrategy
import com.example.model.VirtualWallets
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.AmberSignalSoft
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

@Composable
fun FirstRunWizardCard(
  targetExchange: Exchange,
  wallets: VirtualWallets,
  reservedQuote: Double = 0.0,
  selectedStrategy: ScalpingStrategy,
  activePairsCount: Int,
  autoAltcoinMode: Boolean,
  onSelectExchange: (Exchange) -> Unit,
  onApplyWalletPreset: (idrAmount: Double?, usdtAmount: Double?) -> Unit,
  onOpenWalletModal: () -> Unit,
  onPickTop7Radar: () -> Unit,
  onOpenAssetSelector: () -> Unit,
  onSelectStrategy: (ScalpingStrategy) -> Unit,
  onStartSimulation: () -> Unit,
  onSkipWizard: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var currentStep by rememberSaveable { mutableIntStateOf(0) }
  val quote = targetExchange.quoteCurrency
  val hasFunding = (wallets.availableFor(quote) - reservedQuote) > 0.0

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(16.dp))
      .background(CardSurface)
      .border(1.dp, Ema21Cyan.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
      .padding(14.dp)
      .testTag("first_run_wizard_card"),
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
        Icon(
          imageVector = Icons.Default.RocketLaunch,
          contentDescription = "Panduan Cepat Simulasi",
          tint = Ema21Cyan,
          modifier = Modifier.size(20.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text(
            text = "Mulai Cepat 3 Langkah",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Siapkan bursa, dana virtual, & strategi sebelum menjalankan bot.",
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
      }
      TextButton(
        onClick = onSkipWizard,
        modifier = Modifier
          .minimumInteractiveComponentSize()
          .testTag("wizard_skip_button"),
      ) {
        Text(
          text = "Lewati",
          style = MaterialTheme.typography.labelLarge,
          color = TextMuted,
        )
      }
    }

    // Stepper indicator pills
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      listOf("1. Bursa", "2. Saldo", "3. Strategi").forEachIndexed { idx, label ->
        val active = currentStep == idx
        val completed = when (idx) {
          0 -> currentStep > 0
          1 -> hasFunding || currentStep > 1
          else -> false
        }
        val color = when {
          active -> Ema21Cyan
          completed -> BullishEmerald
          else -> TextMuted
        }
        Row(
          modifier = Modifier
            .weight(1f)
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Ema21Cyan.copy(alpha = 0.16f) else ElevatedSurface)
            .border(1.dp, if (active) Ema21Cyan else BorderSubtle, RoundedCornerShape(8.dp))
            .clickable { currentStep = idx }
            .padding(horizontal = 8.dp, vertical = 6.dp)
            .testTag("wizard_step_tab_$idx"),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.Center,
        ) {
          if (completed && !active) {
            Icon(
              imageVector = Icons.Default.CheckCircle,
              contentDescription = null,
              tint = BullishEmerald,
              modifier = Modifier.size(13.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
          } else {
            Box(
              modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color),
            )
            Spacer(modifier = Modifier.width(5.dp))
          }
          Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = color, softWrap = true,
          )
        }
      }
    }

    HorizontalDivider(color = BorderSubtle, thickness = 1.dp)

    when (currentStep) {
      0 -> {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Langkah 1: Pilih Bursa Target Trading",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Indodax menggunakan Rupiah (IDR), sedangkan Binance & HTX menggunakan USDT.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Exchange.entries.forEach { ex ->
              val selected = ex == targetExchange
              Box(
                modifier = Modifier
                  .weight(1f)
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(9.dp))
                  .background(if (selected) Ema21Cyan.copy(alpha = 0.18f) else ElevatedSurface)
                  .border(1.dp, if (selected) Ema21Cyan else BorderSubtle, RoundedCornerShape(9.dp))
                  .clickable { onSelectExchange(ex) }
                  .padding(vertical = 8.dp, horizontal = 4.dp)
                  .testTag("wizard_exchange_${ex.id}"),
                contentAlignment = Alignment.Center,
              ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                  Text(
                    text = ex.displayName,
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = if (selected) Ema21Cyan else TextSecondary,
                  )
                  Text(
                    text = ex.quoteCurrency,
                    style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
                    color = if (selected) Ema21Cyan else TextMuted,
                  )
                }
              }
            }
          }
          Button(
            onClick = { currentStep = 1 },
            colors = ButtonDefaults.buttonColors(containerColor = Ema21Cyan, contentColor = ObsidianBg),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .testTag("wizard_next_1_button"),
          ) {
            Text("Lanjut ke Isi Dana", fontWeight = FontWeight.Bold)
          }
        }
      }

      1 -> {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Langkah 2: Isi Saldo Simulasi ($quote)",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Pilih nominal cepat saldo simulasi untuk ${targetExchange.displayName} (tanpa uang asli) atau masukkan manual.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          val presets = if (quote.equals("IDR", ignoreCase = true)) {
            listOf(
              Triple("Rp 1 Jt", 1_000_000.0, null),
              Triple("Rp 5 Jt", 5_000_000.0, null),
              Triple("Rp 10 Jt", 10_000_000.0, null),
            )
          } else {
            listOf(
              Triple("$250", null, 250.0),
              Triple("$1.000", null, 1_000.0),
              Triple("$5.000", null, 5_000.0),
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            presets.forEachIndexed { idx, (label, idrVal, usdtVal) ->
              OutlinedButton(
                onClick = {
                  onApplyWalletPreset(idrVal, usdtVal)
                  currentStep = 2
                },
                border = BorderStroke(1.dp, AmberSignal.copy(alpha = 0.8f)),
                shape = RoundedCornerShape(9.dp),
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                modifier = Modifier
                  .weight(1f)
                  .heightIn(min = 48.dp)
                  .testTag("wizard_wallet_preset_$idx"),
              ) {
                Text(
                  text = label,
                  style = MonoTabularStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
                  color = AmberSignal,
                  maxLines = 1,
                )
              }
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = onOpenWalletModal,
              border = BorderStroke(1.dp, BorderHighlight),
              shape = RoundedCornerShape(10.dp),
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("wizard_wallet_custom_button"),
            ) {
              Icon(imageVector = Icons.Default.AccountBalanceWallet, contentDescription = null, tint = TextSecondary, modifier = Modifier.size(16.dp))
              Spacer(modifier = Modifier.width(6.dp))
              Text("Nominal Lain", color = TextPrimary, style = MaterialTheme.typography.labelLarge)
            }
            Button(
              onClick = { currentStep = 2 },
              colors = ButtonDefaults.buttonColors(containerColor = Ema21Cyan, contentColor = ObsidianBg),
              shape = RoundedCornerShape(10.dp),
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("wizard_next_2_button"),
            ) {
              Text("Lanjut", fontWeight = FontWeight.Bold)
            }
          }
        }
      }

      else -> {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text(
            text = "Langkah 3: Pilih Aset & Strategi",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = "Gunakan Top 7 Radar likuiditas tinggi atau pilih pair & strategi manual Anda.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            OutlinedButton(
              onClick = onPickTop7Radar,
              border = BorderStroke(1.dp, BullishEmerald.copy(alpha = 0.75f)),
              shape = RoundedCornerShape(9.dp),
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("wizard_pick_top7_button"),
            ) {
              Icon(imageVector = Icons.Default.AutoAwesome, contentDescription = null, tint = BullishEmerald, modifier = Modifier.size(15.dp))
              Spacer(modifier = Modifier.width(5.dp))
              Text(
                text = "Auto Top 7",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = BullishEmerald,
                maxLines = 1,
              )
            }
            OutlinedButton(
              onClick = onOpenAssetSelector,
              border = BorderStroke(1.dp, Ema21Cyan.copy(alpha = 0.75f)),
              shape = RoundedCornerShape(9.dp),
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("wizard_open_assets_button"),
            ) {
              Text(
                text = if (autoAltcoinMode) "Checklist (Auto)" else "Pilih Pair ($activePairsCount)",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = Ema21Cyan, softWrap = true,
              )
            }
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            ScalpingStrategy.entries.take(4).forEach { strat ->
              val selected = strat == selectedStrategy
              Box(
                modifier = Modifier
                  .weight(1f)
                  .minimumInteractiveComponentSize()
                  .clip(RoundedCornerShape(8.dp))
                  .background(if (selected) AmberSignalSoft else ElevatedSurface)
                  .border(1.dp, if (selected) AmberSignal else BorderSubtle, RoundedCornerShape(8.dp))
                  .clickable { onSelectStrategy(strat) }
                  .padding(horizontal = 4.dp, vertical = 6.dp)
                  .testTag("wizard_strategy_${strat.name.lowercase()}"),
                contentAlignment = Alignment.Center,
              ) {
                Text(
                  text = strat.shortNumberLabel,
                  style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                  color = if (selected) AmberSignal else TextSecondary, softWrap = true,
                )
              }
            }
          }
          Button(
            onClick = onStartSimulation,
            colors = ButtonDefaults.buttonColors(containerColor = BullishEmerald, contentColor = ObsidianBg),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 48.dp)
              .testTag("wizard_start_simulation_button"),
          ) {
            Icon(imageVector = Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Mulai Simulasi", fontWeight = FontWeight.ExtraBold)
          }
        }
      }
    }
  }
}
