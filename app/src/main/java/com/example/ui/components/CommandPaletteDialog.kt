package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ListAlt
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.example.ui.theme.BorderHighlight
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.CardSurface
import com.example.ui.theme.ElevatedSurface
import com.example.ui.theme.Ema21Cyan
import com.example.ui.theme.ObsidianBg
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

data class CommandPaletteAction(
  val id: String,
  val title: String,
  val subtitle: String,
  val icon: ImageVector,
  val keywords: String,
  val onExecute: () -> Unit,
)

@Composable
fun CommandPaletteDialog(
  onGoAnalysis: () -> Unit,
  onGoBot: () -> Unit,
  onGoBotPositions: () -> Unit = {},
  onGoBotLogs: () -> Unit = {},
  onGoBotRiskSettings: () -> Unit = {},
  onGoBotApi: () -> Unit = {},
  onGoCalculator: () -> Unit,
  onOpenCoinPicker: () -> Unit,
  onOpenGlossary: (String) -> Unit,
  onOpenSettings: () -> Unit,
  onDismiss: () -> Unit,
) {
  var query by remember { mutableStateOf("") }
  val actions = remember {
    listOf(
      CommandPaletteAction(
        id = "go_analysis",
        title = "Analisa Pasar",
        subtitle = "Chart candlestick, orderbook, dan analisa arah aset",
        icon = Icons.Default.Analytics,
        keywords = "analisa pasar chart ema rsi bb",
        onExecute = onGoAnalysis,
      ),
      CommandPaletteAction(
        id = "go_bot",
        title = "Bot Trading",
        subtitle = "Kontrol bot, posisi aktif, riwayat, dan laporan",
        icon = Icons.Default.SmartToy,
        keywords = "bot trading kontrol auto laporan",
        onExecute = onGoBot,
      ),
      CommandPaletteAction(
        id = "go_bot_positions",
        title = "Posisi Aktif Bot",
        subtitle = "Buka langsung daftar posisi terbuka & riwayat profit",
        icon = Icons.Default.AccountBalanceWallet,
        keywords = "posisi bot aktif open positions riwayat",
        onExecute = onGoBotPositions,
      ),
      CommandPaletteAction(
        id = "go_bot_logs",
        title = "Log Eksekusi Bot",
        subtitle = "Buka langsung log eksekusi & laporan aktivitas bot",
        icon = Icons.AutoMirrored.Filled.ListAlt,
        keywords = "log eksekusi aktivitas laporan bot",
        onExecute = onGoBotLogs,
      ),
      CommandPaletteAction(
        id = "go_bot_risk",
        title = "Pengaturan Risiko Bot",
        subtitle = "Konfigurasi strategi, batas rugi, dan proteksi anti-rugi",
        icon = Icons.Default.Tune,
        keywords = "pengaturan risiko risk sl tp no loss guard",
        onExecute = onGoBotRiskSettings,
      ),
      CommandPaletteAction(
        id = "go_bot_api",
        title = "API Bursa (Live Key)",
        subtitle = "Koneksi API Key Spot Trade-Only Indodax, Binance & HTX",
        icon = Icons.Default.Security,
        keywords = "api key live exchange indodax binance htx koneksi",
        onExecute = onGoBotApi,
      ),
      CommandPaletteAction(
        id = "go_calc",
        title = "Kalkulasi Biaya & R:R",
        subtitle = "Simulasi fee, pajak IDR, BEP, dan target TP",
        icon = Icons.Default.Calculate,
        keywords = "kalkulasi biaya fee pajak bep rr",
        onExecute = onGoCalculator,
      ),
      CommandPaletteAction(
        id = "coin_picker",
        title = "Pilih Pasangan Koin / Radar",
        subtitle = "Cari pair Indodax, Binance, atau HTX",
        icon = Icons.Default.Search,
        keywords = "pair koin radar btc eth altcoin",
        onExecute = onOpenCoinPicker,
      ),
      CommandPaletteAction(
        id = "glossary",
        title = "Glosarium Trading",
        subtitle = "Arti ATR, R:R, BEP, FVG, Breakout & lainnya",
        icon = Icons.AutoMirrored.Filled.MenuBook,
        keywords = "glosarium kamus arti atr rr fvg bep breakout",
        onExecute = { onOpenGlossary("") },
      ),
      CommandPaletteAction(
        id = "settings",
        title = "Pengaturan",
        subtitle = "Mesin eksekusi, notifikasi, biaya bursa, tampilan",
        icon = Icons.Default.Settings,
        keywords = "pengaturan settings vps biaya tema",
        onExecute = onOpenSettings,
      ),
    )
  }

  val filtered = remember(query, actions) {
    val q = query.trim().lowercase()
    if (q.isEmpty()) actions else actions.filter {
      it.title.lowercase().contains(q) ||
        it.subtitle.lowercase().contains(q) ||
        it.keywords.contains(q)
    }
  }

  Dialog(onDismissRequest = onDismiss) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .background(ObsidianBg)
        .border(1.dp, BorderHighlight, RoundedCornerShape(16.dp))
        .padding(14.dp)
        .testTag("command_palette_dialog"),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = "Pintasan Cepat",
          style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        IconButton(onClick = onDismiss) {
          Icon(imageVector = Icons.Default.Close, contentDescription = "Tutup", tint = TextSecondary)
        }
      }

      OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text("Ketik menu atau istilah...", color = TextMuted) },
        leadingIcon = { Icon(imageVector = Icons.Default.Search, contentDescription = null, tint = Ema21Cyan) },
        singleLine = true,
        shape = RoundedCornerShape(10.dp),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = Ema21Cyan,
          unfocusedBorderColor = BorderSubtle,
          focusedContainerColor = CardSurface,
          unfocusedContainerColor = CardSurface,
          focusedTextColor = TextPrimary,
          unfocusedTextColor = TextPrimary,
        ),
        modifier = Modifier
          .fillMaxWidth()
          .testTag("command_palette_input"),
      )

      LazyColumn(
        modifier = Modifier
          .fillMaxWidth()
          .heightIn(max = 320.dp)
          .testTag("command_palette_list"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        items(filtered, key = { it.id }) { action ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .heightIn(min = 52.dp)
              .clip(RoundedCornerShape(10.dp))
              .background(ElevatedSurface)
              .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
              .clickable {
                onDismiss()
                action.onExecute()
              }
              .padding(horizontal = 12.dp, vertical = 9.dp)
              .testTag("command_action_${action.id}"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Icon(
              imageVector = action.icon,
              contentDescription = action.title,
              tint = Ema21Cyan,
              modifier = Modifier.size(20.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
              Text(
                text = action.title,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                color = TextPrimary,
              )
              Text(
                text = action.subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = TextMuted,
              )
            }
          }
        }
      }
    }
  }
}
