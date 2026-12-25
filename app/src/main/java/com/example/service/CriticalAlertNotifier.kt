package com.example.service

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.model.AlertSoundProfile
import com.example.model.MarketMovementAlarm
import com.example.model.MarketMovementAlarmType
import com.example.model.MomentumAlertSettings
import com.example.util.CurrencyFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

/**
 * Dispatches customizable high-priority Android push notifications (IMPORTANCE_HIGH heads-up)
 * and distinct in-app sound alerts when monitored crypto momentum crosses RSI or price breakout thresholds.
 */
object CriticalAlertNotifier {
  const val CRITICAL_ALERT_CHANNEL_ID = "quantpulse_critical_alerts_v1"
  const val EXTRA_ALERT_EXCHANGE = "extra_alert_exchange"
  const val EXTRA_ALERT_PAIR = "extra_alert_pair"
  private const val BASE_ALERT_NOTIFICATION_ID = 5400

  private const val ALERT_GROUP_KEY = "quantpulse_critical_alert_group"
  private const val SUMMARY_NOTIFICATION_ID = 5399
  private const val SOUND_DEBOUNCE_MILLIS = 1_800L

  private val lastSoundPlayedAtMillis = AtomicLong(0L)
  private val soundExecutor = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "QuantPulseAlertSound").apply { isDaemon = true }
  }

  fun canPostPushNotifications(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(
      context,
      Manifest.permission.POST_NOTIFICATIONS,
    ) == PackageManager.PERMISSION_GRANTED
  }

  fun ensureHighPriorityChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    runCatching {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      if (manager.getNotificationChannel(CRITICAL_ALERT_CHANNEL_ID) != null) return

      val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
      val audioAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

      val channel = NotificationChannel(
        CRITICAL_ALERT_CHANNEL_ID,
        "Alarm Momentum & RSI Kritis",
        NotificationManager.IMPORTANCE_HIGH,
      ).apply {
        description = "Notifikasi prioritas tinggi saat koin menembus batas RSI Oversold/Overbought atau Breakout harga."
        enableVibration(true)
        vibrationPattern = longArrayOf(0L, 180L, 90L, 220L)
        enableLights(true)
        setSound(soundUri, audioAttrs)
        lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
      }
      manager.createNotificationChannel(channel)
    }
  }

  fun dispatchAlerts(
    context: Context,
    alarms: List<MarketMovementAlarm>,
    alertSettings: MomentumAlertSettings,
  ) {
    if (alarms.isEmpty()) return

    if (alertSettings.inAppSoundEnabled) {
      playInAppSound(context, alertSettings.soundProfile)
    }

    if (alertSettings.pushNotificationsEnabled && canPostPushNotifications(context)) {
      ensureHighPriorityChannel(context)
      alarms.forEach { alarm ->
        postSinglePushAlert(context, alarm)
      }
      postSummaryNotificationIfNeeded(context, alarms.size)
    }
  }

  /** Critical, user-visible alert when automatic SELL retries are exhausted. */
  fun dispatchCriticalSellFailure(
    context: Context,
    exchange: com.example.model.Exchange,
    pair: String,
    reason: String,
    manualAction: String,
  ) {
    ensureHighPriorityChannel(context)
    if (!canPostPushNotifications(context)) return
    runCatching {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val launchIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_ALERT_EXCHANGE, exchange.id)
        putExtra(EXTRA_ALERT_PAIR, pair)
      }
      val requestCode = "sell-fail|${exchange.id}|$pair".hashCode()
      val contentIntent = PendingIntent.getActivity(
        context,
        requestCode,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      val title = "SELL GAGAL BERULANG • $pair (${exchange.displayName})"
      val body = "$reason\nTindakan manual: $manualAction"
      val notification = NotificationCompat.Builder(context, CRITICAL_ALERT_CHANNEL_ID)
        .setSmallIcon(R.drawable.quantpulse_icon_fg_1796485913415)
        .setContentTitle(title)
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setDefaults(NotificationCompat.DEFAULT_VIBRATE or NotificationCompat.DEFAULT_LIGHTS)
        .setAutoCancel(true)
        .setContentIntent(contentIntent)
        .build()
      manager.notify("sell-fail|${exchange.id}|$pair", BASE_ALERT_NOTIFICATION_ID + 1, notification)
    }
  }

  /** Visible alert when Android stops the dataSync foreground service. */
  fun dispatchServiceTimeout(context: Context) {
    ensureHighPriorityChannel(context)
    if (!canPostPushNotifications(context)) return
    runCatching {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val launchIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
      val contentIntent = PendingIntent.getActivity(
        context,
        0x8F5,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      val body = "Android menghentikan layanan latar belakang (dataSync). Bot dihentikan dan posisi tidak terlindungi sampai aplikasi dibuka kembali."
      val notification = NotificationCompat.Builder(context, CRITICAL_ALERT_CHANNEL_ID)
        .setSmallIcon(R.drawable.quantpulse_icon_fg_1796485913415)
        .setContentTitle("Layanan Latar Belakang Dihentikan Sistem")
        .setContentText(body)
        .setStyle(NotificationCompat.BigTextStyle().bigText(body))
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setDefaults(NotificationCompat.DEFAULT_VIBRATE or NotificationCompat.DEFAULT_LIGHTS)
        .setAutoCancel(true)
        .setContentIntent(contentIntent)
        .build()
      manager.notify("service-timeout", BASE_ALERT_NOTIFICATION_ID + 2, notification)
    }
  }

  private fun postSinglePushAlert(
    context: Context,
    alarm: MarketMovementAlarm,
  ) {
    runCatching {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val launchIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_ALERT_EXCHANGE, alarm.exchange.id)
        putExtra(EXTRA_ALERT_PAIR, alarm.symbol)
      }
      val alertKey = "${alarm.exchange.id}|${alarm.symbol}|${alarm.type.name}"
      val requestCode = alertKey.hashCode()
      val contentIntent = PendingIntent.getActivity(
        context,
        requestCode,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )

      val quote = alarm.exchange.quoteCurrencyForPair(alarm.symbol)
      val priceStr = CurrencyFormatter.formatPrice(alarm.livePrice, quote)
      val rsiSuffix = alarm.rsi14?.let { String.format(Locale.US, " • RSI %.1f", it) } ?: ""
      val movePct = if (abs(alarm.rapidDeltaPct) >= 1.0 && abs(alarm.change24hPct) < 6.0) {
        alarm.rapidDeltaPct
      } else {
        alarm.change24hPct
      }
      val moveStr = CurrencyFormatter.formatSignedPercent(movePct)

      val titlePrefix = when (alarm.type) {
        MarketMovementAlarmType.RSI_OVERSOLD -> "RSI Oversold"
        MarketMovementAlarmType.RSI_OVERBOUGHT -> "RSI Overbought"
        MarketMovementAlarmType.PRICE_BREAKOUT -> "Breakout Harga"
        MarketMovementAlarmType.SHARP_SURGE -> "Lonjakan Tajam"
        MarketMovementAlarmType.SHARP_DROP -> "Drop Tajam"
      }

      val title = "$titlePrefix • ${alarm.symbol} (${alarm.exchange.displayName})"
      val shortBody = "Harga $priceStr ($moveStr)$rsiSuffix"

      val notification = NotificationCompat.Builder(context, CRITICAL_ALERT_CHANNEL_ID)
        .setSmallIcon(R.drawable.quantpulse_icon_fg_1796485913415)
        .setContentTitle(title)
        .setContentText(shortBody)
        .setStyle(
          NotificationCompat.BigTextStyle()
            .bigText("$shortBody\n${alarm.reasonId}"),
        )
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .setCategory(NotificationCompat.CATEGORY_ALARM)
        .setDefaults(NotificationCompat.DEFAULT_VIBRATE or NotificationCompat.DEFAULT_LIGHTS)
        .setGroup(ALERT_GROUP_KEY)
        .setAutoCancel(true)
        .setContentIntent(contentIntent)
        .build()

      manager.notify(alertKey, BASE_ALERT_NOTIFICATION_ID, notification)
    }
  }

  private fun postSummaryNotificationIfNeeded(
    context: Context,
    count: Int,
  ) {
    if (count < 2) return
    runCatching {
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val launchIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
      val contentIntent = PendingIntent.getActivity(
        context,
        SUMMARY_NOTIFICATION_ID,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
      )
      val summary = NotificationCompat.Builder(context, CRITICAL_ALERT_CHANNEL_ID)
        .setSmallIcon(R.drawable.quantpulse_icon_fg_1796485913415)
        .setContentTitle("$count Alarm Momentum Kritis")
        .setContentText("Ketuk untuk membuka radar pasar QuantPulse.")
        .setGroup(ALERT_GROUP_KEY)
        .setGroupSummary(true)
        .setAutoCancel(true)
        .setContentIntent(contentIntent)
        .build()
      manager.notify(SUMMARY_NOTIFICATION_ID, summary)
    }
  }

  fun playInAppSound(
    context: Context,
    profile: AlertSoundProfile,
    bypassDebounce: Boolean = false,
  ) {
    val now = System.currentTimeMillis()
    if (!bypassDebounce) {
      while (true) {
        val prev = lastSoundPlayedAtMillis.get()
        if ((now - prev) < SOUND_DEBOUNCE_MILLIS) return
        if (lastSoundPlayedAtMillis.compareAndSet(prev, now)) break
      }
    } else {
      lastSoundPlayedAtMillis.set(now)
    }

    if (profile == AlertSoundProfile.SYSTEM_DEFAULT) {
      runCatching {
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        if (uri != null) {
          RingtoneManager.getRingtone(context, uri)?.play()
        }
      }
      return
    }

    soundExecutor.execute {
      var generator: ToneGenerator? = null
      try {
        generator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 88)
        when (profile) {
          AlertSoundProfile.CHIME -> {
            generator.startTone(ToneGenerator.TONE_PROP_ACK, 150)
            Thread.sleep(170L)
            generator.startTone(ToneGenerator.TONE_PROP_BEEP2, 210)
            Thread.sleep(230L)
          }

          AlertSoundProfile.TERMINAL_BEEP -> {
            generator.startTone(ToneGenerator.TONE_CDMA_PIP, 130)
            Thread.sleep(150L)
            generator.startTone(ToneGenerator.TONE_PROP_BEEP, 150)
            Thread.sleep(170L)
          }

          AlertSoundProfile.URGENT_PULSE -> {
            repeat(3) { idx ->
              generator.startTone(ToneGenerator.TONE_PROP_PROMPT, 140)
              Thread.sleep(if (idx < 2) 190L else 160L)
            }
          }

          AlertSoundProfile.SYSTEM_DEFAULT -> Unit
        }
      } catch (_: Throwable) {
        // Audio hardware / emulator mute states must never crash app flow.
      } finally {
        runCatching { generator?.release() }
      }
    }
  }
}
