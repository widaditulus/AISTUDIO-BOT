package com.example.ui.components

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.BotExecutionMode
import com.example.model.Exchange
import com.example.model.LiveApiConnectionStatus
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
fun BotExecutionModeSelector(
  selectedMode: BotExecutionMode,
  onSelectMode: (BotExecutionMode) -> Unit,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(CardSurface)
      .border(1.dp, BorderSubtle, RoundedCornerShape(12.dp))
      .padding(6.dp),
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    BotExecutionMode.entries.forEach { mode ->
      val selected = mode == selectedMode
      val accent = if (mode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) BullishEmerald else AmberSignal
      val bg = if (mode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY) BullishEmeraldSoft else AmberSignalSoft

      Box(
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .clip(RoundedCornerShape(9.dp))
          .background(if (selected) bg else ElevatedSurface)
          .border(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) accent else BorderSubtle,
            shape = RoundedCornerShape(9.dp),
          )
          .clickable { onSelectMode(mode) }
          .padding(horizontal = 8.dp, vertical = 8.dp)
          .testTag("bot_mode_${mode.id}"),
        contentAlignment = Alignment.Center,
      ) {
        RegisteredText(
          text = mode.labelId,
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = if (selected) accent else TextSecondary, softWrap = true,
        )
      }
    }
  }
}

@Composable
fun LiveAccountSecurityCard(
  targetExchange: Exchange,
  status: LiveApiConnectionStatus,
  isVerifying: Boolean,
  onVerifyAndConnect: (Exchange, String, String, Boolean) -> Unit,
  onClearCredentials: (Exchange) -> Unit,
  modifier: Modifier = Modifier,
) {
  var apiKeyText by remember(targetExchange) { mutableStateOf("") }
  var apiSecretText by remember(targetExchange) { mutableStateOf("") }
  var showApiSecret by remember(targetExchange) { mutableStateOf(false) }
  var confirmedNoWithdraw by remember(targetExchange, status.isVerifiedTradeOnly) {
    mutableStateOf(status.isVerifiedTradeOnly)
  }

  val statusColor = when {
    status.hasForbiddenWithdrawOrTransferPermission -> BearishRose
    status.isVerifiedTradeOnly -> BullishEmerald
    else -> AmberSignal
  }
  val statusBg = when {
    status.hasForbiddenWithdrawOrTransferPermission -> BearishRoseSoft
    status.isVerifiedTradeOnly -> BullishEmeraldSoft
    else -> AmberSignalSoft
  }
  val statusBadgeText = when {
    status.hasForbiddenWithdrawOrTransferPermission -> "DIBLOKIR (IZIN WITHDRAW AKTIF)"
    status.isVerifiedTradeOnly -> "TRADE-ONLY AKTIF"
    status.maskedApiKey.isNotBlank() -> "PERLU VERIFIKASI ULANG"
    else -> "BELUM TERHUBUNG"
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.5.dp, statusColor, RoundedCornerShape(14.dp))
      .padding(12.dp),
    verticalArrangement = Arrangement.spacedBy(9.dp),
  ) {
    // Header + Status Badge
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
          imageVector = Icons.Default.Shield,
          contentDescription = "Keamanan Akun Asli",
          tint = statusColor,
          modifier = Modifier.size(19.dp),
        )
        Text(
          text = "Akun Asli ${targetExchange.displayName} (Spot)",
          style = MaterialTheme.typography.titleMedium,
          color = TextPrimary, softWrap = true,
        )
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(statusBg)
          .border(1.dp, statusColor, RoundedCornerShape(6.dp))
          .padding(horizontal = 7.dp, vertical = 3.dp),
      ) {
        Text(
          text = statusBadgeText,
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = statusColor,
        )
      }
    }

    // Strict No-Transfer / No-Withdraw Security Guardrail Banner
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ElevatedSurface)
        .border(1.dp, Ema21Cyan, RoundedCornerShape(10.dp))
        .padding(10.dp),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = Icons.Default.Lock,
        contentDescription = null,
        tint = Ema21Cyan,
        modifier = Modifier.size(18.dp),
      )
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
          text = "KEBIJAKAN KEAMANAN: HANYA BUY & SELL SPOT",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
        Text(
          text = "Bot akun asli hanya diizinkan melakukan transaksi BUY & SELL di dalam akun trading Spot Anda. Withdraw, transfer internal, maupun pemindahan dana keluar diblokir permanen di aplikasi dan wajib dinonaktifkan pada API Key.",
          style = MaterialTheme.typography.bodySmall,
          color = TextPrimary,
        )
      }
    }

    // Balance + Verification Status Row
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(9.dp))
        .padding(10.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
        Text(
          text = "Saldo Akun Spot (${status.quoteCurrency})",
          style = MaterialTheme.typography.labelMedium,
          color = TextMuted,
        )
        Text(
          text = CurrencyFormatter.formatPrice(status.quoteBalanceAvailable, status.quoteCurrency),
          style = MonoTabularStyle.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold),
          color = if (status.isVerifiedTradeOnly) BullishEmerald else TextPrimary,
        )
        if (status.maskedApiKey.isNotBlank()) {
          Text(
            text = "Key Terenkripsi: ${status.maskedApiKey}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = TextSecondary,
          )
        }
        Text(
          text = status.permissionVerification.labelId,
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = if (status.permissionVerification == com.example.model.PermissionVerification.VERIFIED_BY_API) {
            BullishEmerald
          } else {
            AmberSignal
          },
          softWrap = true,
        )
        Text(
          text = status.permissionVerification.detailId,
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
          softWrap = true,
        )
      }
      if (status.maskedApiKey.isNotBlank()) {
        OutlinedButton(
          onClick = {
            apiKeyText = ""
            apiSecretText = ""
            confirmedNoWithdraw = false
            onClearCredentials(targetExchange)
          },
          border = androidx.compose.foundation.BorderStroke(1.dp, BearishRose),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
          shape = RoundedCornerShape(8.dp),
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("clear_live_api_button"),
        ) {
          Icon(imageVector = Icons.Default.DeleteOutline, contentDescription = "Hapus API Key", tint = BearishRose, modifier = Modifier.size(15.dp))
          Spacer(modifier = Modifier.width(4.dp))
          Text("Hapus Key", style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = BearishRose)
        }
      }
    }

    val isFailureState = !status.isVerifiedTradeOnly && (
      status.verificationMessage.contains("gagal", ignoreCase = true) ||
        status.verificationMessage.contains("ditolak", ignoreCase = true) ||
        status.verificationMessage.contains("error", ignoreCase = true) ||
        status.verificationMessage.contains("withdraw", ignoreCase = true) ||
        status.verificationMessage.contains("401") ||
        status.verificationMessage.contains("429") ||
        status.verificationMessage.contains("timeout", ignoreCase = true)
      )
    val errorCategory = if (isFailureState) UiErrorClassifier.classify(status.verificationMessage) else null

    Column(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(9.dp))
        .background(statusBg)
        .border(1.dp, statusColor.copy(alpha = 0.65f), RoundedCornerShape(9.dp))
        .padding(horizontal = 10.dp, vertical = 8.dp),
      verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
      if (errorCategory != null) {
        Text(
          text = errorCategory.badgeLabel,
          style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
          color = errorCategory.accentColor,
        )
      }
      Text(
        text = status.verificationMessage,
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
        color = TextPrimary,
      )
      if (errorCategory != null) {
        Text(
          text = "Solusi: ${errorCategory.solutionSummary}",
          style = MaterialTheme.typography.labelSmall,
          color = TextSecondary,
        )
      }
    }

    // API Key / Secret Inputs (only needed if entering new or replacing keys)
    OutlinedTextField(
      value = apiKeyText,
      onValueChange = { apiKeyText = it },
      label = { Text("API Key ${targetExchange.displayName} (Spot Trade-Only)") },
      placeholder = {
        Text(
          text = if (status.maskedApiKey.isNotBlank()) "Tersimpan (${status.maskedApiKey}) — isi untuk ganti" else "Tempel API Key dari bursa",
          style = MaterialTheme.typography.bodySmall,
        )
      },
      singleLine = true,
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Ascii,
        autoCorrectEnabled = false,
      ),
      textStyle = MonoTabularStyle.copy(fontSize = 12.5.sp, color = TextPrimary),
      colors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextPrimary,
        unfocusedTextColor = TextPrimary,
        focusedLabelColor = Ema21Cyan,
        unfocusedLabelColor = TextMuted,
        focusedPlaceholderColor = TextMuted,
        unfocusedPlaceholderColor = TextMuted,
        cursorColor = Ema21Cyan,
        focusedBorderColor = Ema21Cyan,
        unfocusedBorderColor = BorderHighlight,
        focusedContainerColor = ElevatedSurface,
        unfocusedContainerColor = ElevatedSurface,
      ),
      shape = RoundedCornerShape(9.dp),
      modifier = Modifier.fillMaxWidth().testTag("live_api_key_input"),
    )

    OutlinedTextField(
      value = apiSecretText,
      onValueChange = { apiSecretText = it },
      label = { Text("API Secret ${targetExchange.displayName}") },
      placeholder = { Text("Disimpan terenkripsi AES-256 Android Keystore", style = MaterialTheme.typography.bodySmall) },
      singleLine = true,
      visualTransformation = if (showApiSecret) VisualTransformation.None else PasswordVisualTransformation(),
      trailingIcon = {
        IconButton(onClick = { showApiSecret = !showApiSecret }) {
          Icon(
            imageVector = if (showApiSecret) Icons.Default.VisibilityOff else Icons.Default.Visibility,
            contentDescription = if (showApiSecret) "Sembunyikan Secret" else "Lihat Secret",
            tint = TextSecondary,
          )
        }
      },
      keyboardOptions = KeyboardOptions(
        keyboardType = KeyboardType.Ascii,
        autoCorrectEnabled = false,
      ),
      textStyle = MonoTabularStyle.copy(fontSize = 12.5.sp, color = TextPrimary),
      colors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = TextPrimary,
        unfocusedTextColor = TextPrimary,
        focusedLabelColor = Ema21Cyan,
        unfocusedLabelColor = TextMuted,
        focusedPlaceholderColor = TextMuted,
        unfocusedPlaceholderColor = TextMuted,
        cursorColor = Ema21Cyan,
        focusedBorderColor = Ema21Cyan,
        unfocusedBorderColor = BorderHighlight,
        focusedContainerColor = ElevatedSurface,
        unfocusedContainerColor = ElevatedSurface,
      ),
      shape = RoundedCornerShape(9.dp),
      modifier = Modifier.fillMaxWidth().testTag("live_api_secret_input"),
    )

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(8.dp))
        .background(ElevatedSurface)
        .border(1.dp, BorderSubtle, RoundedCornerShape(8.dp))
        .clickable { confirmedNoWithdraw = !confirmedNoWithdraw }
        .padding(horizontal = 6.dp, vertical = 4.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Checkbox(
        checked = confirmedNoWithdraw,
        onCheckedChange = { confirmedNoWithdraw = it },
        colors = CheckboxDefaults.colors(
          checkedColor = BullishEmerald,
          uncheckedColor = TextSecondary,
          checkmarkColor = ObsidianBg,
        ),
        modifier = Modifier.testTag("confirm_no_withdraw_checkbox"),
      )
      Text(
        text = "Saya pastikan izin Withdraw & Transfer dana keluar pada API Key ini sudah DIMATIKAN (hanya izin Spot Buy & Sell).",
        style = MaterialTheme.typography.bodySmall,
        color = TextPrimary,
        modifier = Modifier.padding(end = 6.dp),
      )
    }

    Button(
      onClick = { onVerifyAndConnect(targetExchange, apiKeyText, apiSecretText, confirmedNoWithdraw) },
      enabled = !isVerifying,
      colors = ButtonDefaults.buttonColors(
        containerColor = BullishEmerald,
        contentColor = ObsidianBg,
      ),
      shape = RoundedCornerShape(10.dp),
      modifier = Modifier
        .fillMaxWidth()
        .height(48.dp)
        .testTag("verify_live_api_button"),
    ) {
      if (isVerifying) {
        CircularProgressIndicator(color = ObsidianBg, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text("Memeriksa Izin API...", style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold))
      } else {
        Icon(imageVector = Icons.Default.VerifiedUser, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(8.dp))
        Text(
          text = "Verifikasi Trade-Only & Hubungkan",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
        )
      }
    }
  }
}
