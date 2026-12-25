package com.example.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.model.BotExecutionMode
import com.example.util.StructuredLogger
import java.util.concurrent.ConcurrentHashMap

/** Posts credential-free Live Guard notifications on the dedicated channel. */
object LiveGuardAlertNotifier {
  private const val BASE_NOTIFICATION_ID = 4300
  private val lastNotifiedAtByReason = ConcurrentHashMap<LiveGuardAlertPolicy.Reason, Long>()

  fun ensureChannel(context: Context) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
    if (manager.getNotificationChannel(LiveGuardAlertPolicy.CHANNEL_ID) != null) return
    val channel = NotificationChannel(
      LiveGuardAlertPolicy.CHANNEL_ID,
      LiveGuardAlertPolicy.CHANNEL_NAME,
      NotificationManager.IMPORTANCE_HIGH,
    ).apply {
      description = "Peringatan Live Guard: drift jam, drawdown harian, mismatch posisi, atau bot berhenti tak terduga."
      setShowBadge(true)
    }
    manager.createNotificationChannel(channel)
  }

  fun dispatchIfEligible(
    context: Context,
    executionMode: BotExecutionMode,
    reason: LiveGuardAlertPolicy.Reason,
    detail: String,
    correlationId: String = StructuredLogger.newCorrelationId(),
    nowMillis: Long = System.currentTimeMillis(),
  ): Boolean {
    val decision = LiveGuardAlertPolicy.evaluate(
      executionMode = executionMode,
      reason = reason,
      lastNotifiedAtMillis = lastNotifiedAtByReason[reason],
      nowMillis = nowMillis,
      detail = detail,
    )
    StructuredLogger.log(
      event = StructuredLogger.Event.LIVE_GUARD_ALERT,
      correlationId = correlationId,
      fields = mapOf(
        "reason" to reason.name,
        "notify" to decision.shouldNotify,
        "mode" to executionMode.name,
        "detail" to decision.body,
      ),
    )
    if (!decision.shouldNotify) return false
    lastNotifiedAtByReason[reason] = nowMillis
    if (!CriticalAlertNotifier.canPostPushNotifications(context)) return false
    ensureChannel(context)
    val openAppIntent = Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val pending = PendingIntent.getActivity(
      context,
      4301,
      openAppIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
    val notification = NotificationCompat.Builder(context, LiveGuardAlertPolicy.CHANNEL_ID)
      .setSmallIcon(R.drawable.quantpulse_icon_fg_1796485913415)
      .setContentTitle(decision.title)
      .setContentText(decision.body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(decision.body))
      .setContentIntent(pending)
      .setAutoCancel(true)
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .build()
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    manager?.notify(BASE_NOTIFICATION_ID + reason.ordinal, notification)
    return true
  }

  fun resetThrottleForTests() {
    lastNotifiedAtByReason.clear()
  }
}
