package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DoneAll
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.Exchange
import com.example.model.ExchangeFeeProfile
import com.example.model.ExchangePolicyAlert
import com.example.model.ExchangePolicyAnnouncement
import com.example.model.ExchangePolicySnapshot
import com.example.model.PolicyAlertSeverity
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
fun ExchangePolicyBannerCard(
  exchange: Exchange,
  pair: String,
  snapshot: ExchangePolicySnapshot?,
  feeProfile: ExchangeFeeProfile,
  policyAlerts: List<ExchangePolicyAlert>,
  isCheckingPolicy: Boolean,
  onOpenPolicyMonitor: () -> Unit,
  onCheckPoliciesNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val unreadAlerts = policyAlerts.filter { !it.isRead }
  val exchangeUnread = unreadAlerts.filter { it.exchange == exchange }
  val highlightAlert = exchangeUnread.firstOrNull()
    ?: unreadAlerts.firstOrNull { it.severity != PolicyAlertSeverity.INFO }
    ?: unreadAlerts.firstOrNull()

  val isHalted = snapshot != null &&
    (snapshot.isSuspendedOrMaintenance || !snapshot.isSpotTradingAllowed)

  val borderColor = when {
    isHalted || highlightAlert?.severity == PolicyAlertSeverity.CRITICAL -> BearishRose.copy(alpha = 0.75f)
    unreadAlerts.isNotEmpty() -> AmberSignal.copy(alpha = 0.75f)
    else -> BorderSubtle
  }

  val statusLabel = when {
    isHalted -> "SUSPEND / MAINTENANCE"
    exchangeUnread.isNotEmpty() -> "${exchangeUnread.size} PERUBAHAN BARU"
    unreadAlerts.isNotEmpty() -> "${unreadAlerts.size} INFO BURSA LAIN"
    snapshot != null -> snapshot.pairStatus
    else -> "MEMANTAU..."
  }

  val statusColor = when {
    isHalted -> BearishRose
    unreadAlerts.isNotEmpty() -> AmberSignal
    else -> BullishEmerald
  }

  val statusBg = when {
    isHalted -> BearishRoseSoft
    unreadAlerts.isNotEmpty() -> AmberSignalSoft
    else -> BullishEmeraldSoft
  }

  val quote = exchange.quoteCurrencyForPair(pair)
  val minOrderText = if (snapshot != null && snapshot.minOrderQuote > 0.0) {
    CurrencyFormatter.formatPrice(snapshot.minOrderQuote, quote)
  } else {
    "—"
  }
  val listedPairsText = if (snapshot != null && snapshot.listedPairsCount > 0) {
    "${snapshot.listedPairsCount} pair"
  } else {
    "—"
  }

  Column(
    modifier = modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(14.dp))
      .background(CardSurface)
      .border(1.dp, borderColor, RoundedCornerShape(14.dp))
      .padding(11.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        modifier = Modifier.weight(1f),
      ) {
        Icon(
          imageVector = if (isHalted || highlightAlert?.severity == PolicyAlertSeverity.CRITICAL) {
            Icons.Default.WarningAmber
          } else {
            Icons.Default.Policy
          },
          contentDescription = "Detektor Kebijakan Bursa",
          tint = statusColor,
          modifier = Modifier.size(18.dp),
        )
        Column {
          Text(
            text = "Detektor Kebijakan • ${exchange.displayName}",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary, softWrap = true,
          )
          Text(
            text = if (snapshot != null && snapshot.checkedAtMillis > 0L) {
              "Pair $pair • Cek ${CurrencyFormatter.formatWibTimestamp(snapshot.checkedAtMillis)}"
            } else {
              "Memeriksa aturan & pengumuman resmi $pair..."
            },
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary, softWrap = true,
          )
        }
      }

      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(statusBg)
          .border(1.dp, statusColor.copy(alpha = 0.6f), RoundedCornerShape(6.dp))
          .padding(horizontal = 7.dp, vertical = 3.dp),
      ) {
        Text(
          text = statusLabel,
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = statusColor,
        )
      }
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(10.dp))
        .background(ElevatedSurface)
        .padding(horizontal = 10.dp, vertical = 7.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      PolicyMetricCompact(label = "Min Order", value = minOrderText)
      PolicyMetricCompact(
        label = "Fee Taker",
        value = "${CurrencyFormatter.formatFeePercent(feeProfile.entryCostPct)}% / ${CurrencyFormatter.formatFeePercent(feeProfile.exitCostPct)}%",
      )
      PolicyMetricCompact(label = "Pasar Aktif", value = listedPairsText)
    }

    if (highlightAlert != null) {
      val alertColor = severityColor(highlightAlert.severity)
      val alertBg = severitySoftColor(highlightAlert.severity)
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(10.dp))
          .background(alertBg)
          .border(1.dp, alertColor.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
          .clickable { onOpenPolicyMonitor() }
          .padding(9.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Text(
            text = highlightAlert.titleId,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
            color = alertColor, softWrap = true,
            modifier = Modifier.weight(1f),
          )
          Text(
            text = CurrencyFormatter.formatWibTimestamp(highlightAlert.detectedAtMillis),
            style = MonoTabularStyle.copy(fontSize = 11.sp),
            color = TextSecondary,
          )
        }
        Text(
          text = "${highlightAlert.previousValue}  ->  ${highlightAlert.newValue}",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = highlightAlert.detailId,
          style = MaterialTheme.typography.bodySmall,
          color = TextSecondary, softWrap = true,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      OutlinedButton(
        onClick = onCheckPoliciesNow,
        enabled = !isCheckingPolicy,
        modifier = Modifier
          .weight(1f)
          .minimumInteractiveComponentSize()
          .testTag("quick_check_policy_button"),
        shape = RoundedCornerShape(10.dp),
      ) {
        if (isCheckingPolicy) {
          CircularProgressIndicator(
            modifier = Modifier.size(15.dp),
            strokeWidth = 2.dp,
            color = Ema21Cyan,
          )
        } else {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = null,
            tint = Ema21Cyan,
            modifier = Modifier.size(16.dp),
          )
        }
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = if (isCheckingPolicy) "Memeriksa..." else "Cek Sekarang",
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
      }

      Button(
        onClick = onOpenPolicyMonitor,
        colors = ButtonDefaults.buttonColors(
          containerColor = if (unreadAlerts.isNotEmpty()) AmberSignal else ElevatedSurface,
          contentColor = if (unreadAlerts.isNotEmpty()) ObsidianBg else TextPrimary,
        ),
        modifier = Modifier
          .weight(1.25f)
          .minimumInteractiveComponentSize()
          .testTag("open_policy_monitor_button"),
        shape = RoundedCornerShape(10.dp),
      ) {
        Icon(
          imageVector = Icons.Default.Security,
          contentDescription = null,
          modifier = Modifier.size(16.dp),
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(
          text = if (unreadAlerts.isNotEmpty()) {
            "Monitor Kebijakan (${unreadAlerts.size})"
          } else {
            "Monitor Kebijakan"
          },
          style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold), softWrap = true,
        )
      }
    }
  }
}

@Composable
private fun PolicyMetricCompact(label: String, value: String) {
  Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
    Text(
      text = label,
      style = MaterialTheme.typography.labelSmall,
      color = TextMuted,
    )
    Text(
      text = value,
      style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
      color = TextPrimary,
    )
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExchangePolicyMonitorModalSheet(
  snapshotsByExchange: Map<Exchange, ExchangePolicySnapshot>,
  announcementsByExchange: Map<Exchange, List<ExchangePolicyAnnouncement>>,
  alerts: List<ExchangePolicyAlert>,
  feeProfileFor: (Exchange) -> ExchangeFeeProfile,
  isCheckingPolicy: Boolean,
  onCheckAllNow: () -> Unit,
  onMarkAllRead: () -> Unit,
  onClearAlerts: () -> Unit,
  onDismiss: () -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val uriHandler = LocalUriHandler.current
  val unreadCount = alerts.count { !it.isRead }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = CardSurface,
    contentColor = TextPrimary,
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp, vertical = 6.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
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
            imageVector = Icons.Default.Policy,
            contentDescription = null,
            tint = Ema21Cyan,
            modifier = Modifier.size(22.dp),
          )
          Column {
            Text(
              text = "Detektor Kebijakan Bursa",
              style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
              color = TextPrimary,
            )
            Text(
              text = "Pantau biaya, pajak, batas order, status trading, delisting & pengumuman resmi",
              style = MaterialTheme.typography.bodySmall,
              color = TextSecondary,
            )
          }
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier
            .minimumInteractiveComponentSize()
            .testTag("close_policy_monitor_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Tutup Monitor Kebijakan",
            tint = TextPrimary,
          )
        }
      }

      Button(
        onClick = onCheckAllNow,
        enabled = !isCheckingPolicy,
        colors = ButtonDefaults.buttonColors(
          containerColor = BullishEmerald,
          contentColor = ObsidianBg,
        ),
        modifier = Modifier
          .fillMaxWidth()
          .minimumInteractiveComponentSize()
          .testTag("check_exchange_policy_button"),
        shape = RoundedCornerShape(12.dp),
      ) {
        if (isCheckingPolicy) {
          CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            strokeWidth = 2.dp,
            color = ObsidianBg,
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = "Memeriksa Indodax, Binance & HTX...",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          )
        } else {
          Icon(
            imageVector = Icons.Default.Refresh,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = "Periksa Semua Bursa Sekarang",
            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          )
        }
      }

      Text(
        text = "Baseline Aturan Aktif Tiap Exchange",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )

      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Exchange.entries.forEach { ex ->
          val snap = snapshotsByExchange[ex]
          val fee = feeProfileFor(ex)
          ExchangeBaselineCard(
            exchange = ex,
            snapshot = snap,
            feeProfile = fee,
          )
        }
      }

      HorizontalDivider(color = BorderSubtle)

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Riwayat Perubahan Terdeteksi (${alerts.size})",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
            color = TextPrimary,
          )
          Text(
            text = if (unreadCount > 0) "$unreadCount perubahan belum ditandai terbaca" else "Semua notifikasi sudah terbaca",
            style = MaterialTheme.typography.labelSmall,
            color = if (unreadCount > 0) AmberSignal else TextSecondary,
          )
        }
        if (alerts.isNotEmpty()) {
          Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (unreadCount > 0) {
              TextButton(
                onClick = onMarkAllRead,
                modifier = Modifier.testTag("mark_policy_read_button"),
              ) {
                Icon(
                  imageVector = Icons.Default.DoneAll,
                  contentDescription = null,
                  tint = BullishEmerald,
                  modifier = Modifier.size(16.dp),
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Terbaca", color = BullishEmerald, style = MaterialTheme.typography.labelMedium)
              }
            }
            TextButton(
              onClick = onClearAlerts,
              modifier = Modifier.testTag("clear_policy_alerts_button"),
            ) {
              Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = null,
                tint = BearishRose,
                modifier = Modifier.size(16.dp),
              )
              Spacer(modifier = Modifier.width(4.dp))
              Text("Hapus", color = BearishRose, style = MaterialTheme.typography.labelMedium)
            }
          }
        }
      }

      if (alerts.isEmpty()) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(ElevatedSurface)
            .border(1.dp, BullishEmerald.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
            .padding(12.dp),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            imageVector = Icons.Default.CheckCircle,
            contentDescription = null,
            tint = BullishEmerald,
            modifier = Modifier.size(20.dp),
          )
          Text(
            text = "Belum ada perubahan kebijakan sejak baseline terakhir. Sistem memeriksa otomatis setiap 5 menit & saat muat ulang.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary,
          )
        }
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          alerts.forEach { alert ->
            PolicyAlertHistoryCard(
              alert = alert,
              onOpenSourceUrl = { url ->
                runCatching { uriHandler.openUri(url) }
              },
            )
          }
        }
      }

      HorizontalDivider(color = BorderSubtle)

      Text(
        text = "Pengumuman Resmi Bursa Terbaru",
        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
        color = TextPrimary,
      )

      val flatAnnouncements = Exchange.entries.flatMap { ex ->
        announcementsByExchange[ex].orEmpty().take(3)
      }

      if (flatAnnouncements.isEmpty()) {
        Text(
          text = "Belum ada pengumuman termuat. Tekan \"Periksa Semua Bursa Sekarang\" untuk menarik feed resmi Indodax, Binance, & HTX.",
          style = MaterialTheme.typography.bodySmall,
          color = TextMuted,
        )
      } else {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          flatAnnouncements.forEach { item ->
            OfficialAnnouncementCard(
              announcement = item,
              onOpenUrl = { url ->
                runCatching { uriHandler.openUri(url) }
              },
            )
          }
        }
      }

      Spacer(modifier = Modifier.height(18.dp))
    }
  }
}

@Composable
private fun ExchangeBaselineCard(
  exchange: Exchange,
  snapshot: ExchangePolicySnapshot?,
  feeProfile: ExchangeFeeProfile,
) {
  val isHalted = snapshot != null &&
    (snapshot.isSuspendedOrMaintenance || !snapshot.isSpotTradingAllowed)
  val statusColor = if (isHalted) BearishRose else BullishEmerald
  val statusBg = if (isHalted) BearishRoseSoft else BullishEmeraldSoft
  val pair = snapshot?.pair ?: exchange.pairs.first()
  val quote = exchange.quoteCurrencyForPair(pair)

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(ElevatedSurface)
      .border(1.dp, if (isHalted) BearishRose.copy(alpha = 0.6f) else BorderSubtle, RoundedCornerShape(12.dp))
      .padding(11.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column {
        Text(
          text = "${exchange.displayName} • $pair",
          style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
          color = TextPrimary,
        )
        Text(
          text = if (snapshot != null && snapshot.checkedAtMillis > 0L) {
            "Terakhir diperiksa ${CurrencyFormatter.formatWibTimestamp(snapshot.checkedAtMillis)}"
          } else {
            "Menunggu sinkronisasi perdana"
          },
          style = MaterialTheme.typography.labelSmall,
          color = TextMuted,
        )
      }
      Box(
        modifier = Modifier
          .clip(RoundedCornerShape(6.dp))
          .background(statusBg)
          .padding(horizontal = 8.dp, vertical = 3.dp),
      ) {
        Text(
          text = snapshot?.pairStatus ?: "STANDAR",
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = statusColor,
        )
      }
    }

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
    ) {
      PolicyMetricCompact(
        label = "Taker Beli/Jual",
        value = "${CurrencyFormatter.formatFeePercent(feeProfile.entryCostPct)}% / ${CurrencyFormatter.formatFeePercent(feeProfile.exitCostPct)}%",
      )
      PolicyMetricCompact(
        label = "Min Order",
        value = if (snapshot != null && snapshot.minOrderQuote > 0.0) {
          CurrencyFormatter.formatPrice(snapshot.minOrderQuote, quote)
        } else {
          "—"
        },
      )
      PolicyMetricCompact(
        label = "Total Pair",
        value = if (snapshot != null && snapshot.listedPairsCount > 0) "${snapshot.listedPairsCount}" else "—",
      )
    }
  }
}

@Composable
private fun PolicyAlertHistoryCard(
  alert: ExchangePolicyAlert,
  onOpenSourceUrl: (String) -> Unit,
) {
  val color = severityColor(alert.severity)
  val bg = severitySoftColor(alert.severity)
  val severityTag = when (alert.severity) {
    PolicyAlertSeverity.CRITICAL -> "KRITIS"
    PolicyAlertSeverity.WARNING -> "PERINGATAN"
    PolicyAlertSeverity.INFO -> "INFO"
  }

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(12.dp))
      .background(ElevatedSurface)
      .border(1.dp, if (!alert.isRead) color.copy(alpha = 0.7f) else BorderSubtle, RoundedCornerShape(12.dp))
      .padding(11.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        if (!alert.isRead) {
          Box(
            modifier = Modifier
              .size(7.dp)
              .clip(CircleShape)
              .background(color),
          )
        }
        Box(
          modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        ) {
          Text(
            text = "$severityTag • ${alert.category.labelId}",
            style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
            color = color,
          )
        }
      }
      Text(
        text = CurrencyFormatter.formatWibTimestamp(alert.detectedAtMillis),
        style = MonoTabularStyle.copy(fontSize = 11.sp),
        color = TextMuted,
      )
    }

    Text(
      text = alert.titleId,
      style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
      color = TextPrimary,
    )
    Text(
      text = alert.detailId,
      style = MaterialTheme.typography.bodySmall,
      color = TextSecondary,
    )

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(8.dp))
        .background(ObsidianBg.copy(alpha = 0.7f))
        .padding(horizontal = 9.dp, vertical = 6.dp),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = "${alert.previousValue}  ->  ${alert.newValue}",
        style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
        color = color,
        modifier = Modifier.weight(1f),
      )
      if (alert.sourceUrl.isNotBlank()) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .clickable { onOpenSourceUrl(alert.sourceUrl) }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        ) {
          Text(
            text = "Sumber",
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
            color = Ema21Cyan,
          )
          Spacer(modifier = Modifier.width(3.dp))
          Icon(
            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
            contentDescription = "Buka sumber pengumuman",
            tint = Ema21Cyan,
            modifier = Modifier.size(13.dp),
          )
        }
      }
    }
  }
}

@Composable
private fun OfficialAnnouncementCard(
  announcement: ExchangePolicyAnnouncement,
  onOpenUrl: (String) -> Unit,
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clip(RoundedCornerShape(11.dp))
      .background(ElevatedSurface)
      .border(
        width = 1.dp,
        color = if (announcement.isHighImpactPolicy) AmberSignal.copy(alpha = 0.55f) else BorderSubtle,
        shape = RoundedCornerShape(11.dp),
      )
      .clickable(enabled = announcement.url.isNotBlank()) { onOpenUrl(announcement.url) }
      .padding(10.dp),
    horizontalArrangement = Arrangement.spacedBy(9.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = Icons.Default.Campaign,
      contentDescription = null,
      tint = if (announcement.isHighImpactPolicy) AmberSignal else Ema21Cyan,
      modifier = Modifier.size(18.dp),
    )
    Column(
      modifier = Modifier.weight(1f),
      verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Text(
          text = announcement.exchange.displayName.uppercase(),
          style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
          color = Ema21Cyan,
        )
        if (announcement.isHighImpactPolicy) {
          Box(
            modifier = Modifier
              .clip(RoundedCornerShape(4.dp))
              .background(AmberSignalSoft)
              .padding(horizontal = 5.dp, vertical = 1.dp),
          ) {
            Text(
              text = "KEBIJAKAN PENTING",
              style = MonoTabularStyle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold),
              color = AmberSignal,
            )
          }
        }
        if (announcement.publishedLabel.isNotBlank()) {
          Text(
            text = announcement.publishedLabel,
            style = MaterialTheme.typography.labelSmall,
            color = TextMuted,
          )
        }
      }
      Text(
        text = announcement.title,
        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
        color = TextPrimary, softWrap = true,
      )
    }
    if (announcement.url.isNotBlank()) {
      Icon(
        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
        contentDescription = "Buka Pengumuman Resmi",
        tint = Ema21Cyan,
        modifier = Modifier.size(16.dp),
      )
    }
  }
}

private fun severityColor(severity: PolicyAlertSeverity): Color = when (severity) {
  PolicyAlertSeverity.CRITICAL -> BearishRose
  PolicyAlertSeverity.WARNING -> AmberSignal
  PolicyAlertSeverity.INFO -> Ema21Cyan
}

private fun severitySoftColor(severity: PolicyAlertSeverity): Color = when (severity) {
  PolicyAlertSeverity.CRITICAL -> BearishRoseSoft
  PolicyAlertSeverity.WARNING -> AmberSignalSoft
  PolicyAlertSeverity.INFO -> BorderHighlight.copy(alpha = 0.25f)
}
