package com.example.service

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.QuantPulseApplication
import com.example.R
import com.example.model.BotExecutionMode
import com.example.ui.QuantPulseUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Persistent Foreground Service (foregroundServiceType="specialUse" on Android 14+).
 * specialUse avoids the dataSync 6-hour cap, but Android Doze, Standby Buckets, or OEM
 * battery savers may still throttle timers or kill the process: the app never claims
 * guaranteed 24/7 execution, and positions can be unprotected until the user reopens it.
 * [T3] A lightweight 60s heartbeat watchdog warns via LiveGuardAlertNotifier when
 * live position-exit evaluation falls behind [LiveGuardAlertPolicy.HEARTBEAT_STALE_THRESHOLD_MS].
 */
class BotTradingForegroundService : Service() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var observerJob: Job? = null
  private var heartbeatWatchdogJob: Job? = null
  private var lastNotificationSignature: String? = null

  override fun onCreate() {
    super.onCreate()
    ensureNotificationChannel()
    LiveGuardAlertNotifier.ensureChannel(this)
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val app = applicationContext as? QuantPulseApplication
    if (app == null) {
      stopSelf()
      return START_NOT_STICKY
    }

    val viewModel = app.sharedViewModel()
    if (intent?.action == ACTION_STOP_BOT) {
      viewModel.stopBotFromUserAction()
      ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
      stopSelf()
      return START_NOT_STICKY
    }

    val snapshot = viewModel.uiState.value
    val initialNotification = buildNotification(snapshot)
    // specialUse avoids the 6-hour dataSync cap on Android 14+; older versions
    // run without a typed FGS (0) rather than requesting an unpermitted type.
    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
      ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
    } else {
      0
    }
    try {
      ServiceCompat.startForeground(this, NOTIFICATION_ID, initialNotification, fgsType)
    } catch (e: SecurityException) {
      Log.e(TAG, "Unable to start foreground service due to missing permission", e)
      stopSelf()
      return START_NOT_STICKY
    } catch (e: Exception) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
        Log.w(TAG, "Foreground service start disallowed from background", e)
        stopSelf()
        return START_NOT_STICKY
      }
      throw e
    }

    if (observerJob == null) {
      observerJob = serviceScope.launch {
        viewModel.uiState.collectLatest { state ->
          val hasLivePositions = state.botState.openPositions.any { it.isLiveOrder }
          if (state.isRuntimeHydrated && !state.botState.isRunning && !hasLivePositions) {
            ServiceCompat.stopForeground(
              this@BotTradingForegroundService,
              ServiceCompat.STOP_FOREGROUND_REMOVE,
            )
            stopSelf()
            return@collectLatest
          }
          val signature = buildNotificationSignature(state)
          if (signature != lastNotificationSignature) {
            lastNotificationSignature = signature
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            nm?.notify(NOTIFICATION_ID, buildNotification(state))
          }
        }
      }
    }
    if (heartbeatWatchdogJob == null) {
      heartbeatWatchdogJob = serviceScope.launch {
        while (true) {
          kotlinx.coroutines.delay(HEARTBEAT_CHECK_INTERVAL_MS)
          val snapshotState = viewModel.uiState.value
          val hasLiveOpen = snapshotState.botState.openPositions.any { it.isLiveOrder }
          if (snapshotState.botState.isRunning && hasLiveOpen) {
            val lastBeat = viewModel.lastPositionEvalHeartbeatMillis
            val now = System.currentTimeMillis()
            if (LiveGuardAlertPolicy.isHeartbeatStale(lastBeat, now)) {
              val lagSec = ((now - lastBeat) / 1000L).coerceAtLeast(1L)
              LiveGuardAlertNotifier.dispatchIfEligible(
                context = this@BotTradingForegroundService,
                executionMode = snapshotState.botState.executionMode,
                reason = LiveGuardAlertPolicy.Reason.HEARTBEAT_STALE,
                detail = "Heartbeat evaluasi posisi terlambat ${lagSec}s (batas ${LiveGuardAlertPolicy.HEARTBEAT_STALE_THRESHOLD_MS / 1000L}s). " +
                  "Periksa koneksi & optimasi baterai Android (Doze).",
              )
            }
          }
        }
      }
    }

    return START_STICKY
  }

  override fun onTaskRemoved(rootIntent: Intent?) {
    // Intentionally do NOT stop service if bot is running; START_STICKY keeps bot active
    // across app swipes/backgrounding until user explicitly taps "Hentikan Bot".
    val app = applicationContext as? QuantPulseApplication
    val isRunning = app?.sharedViewModel()?.uiState?.value?.botState?.isRunning ?: false
    if (!isRunning) {
      ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
      stopSelf()
    }
    super.onTaskRemoved(rootIntent)
  }

  override fun onTimeout(startId: Int, fgsType: Int) {
    Log.w(TAG, "Foreground service dataSync reached system timeout (fgsType=$fgsType); stopping.")
    val app = applicationContext as? QuantPulseApplication
    app?.sharedViewModel()?.onBackgroundServiceTimedOut()
    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
    stopSelf(startId)
  }

  override fun onDestroy() {
    heartbeatWatchdogJob?.cancel()
    observerJob?.cancel()
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  private fun ensureNotificationChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
      val existing = manager.getNotificationChannel(CHANNEL_ID)
      if (existing == null) {
        val channel = NotificationChannel(
          CHANNEL_ID,
          "Quantum Pro Bot Trading Aktif",
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = "Menjaga Bot Simulasi dan Bot Akun Asli tetap berjalan selama ada koneksi internet."
          setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
      }
    }
  }

  private fun buildNotificationSignature(state: QuantPulseUiState): String {
    val bot = state.botState
    val ex = bot.config.targetExchange
    val verified = state.liveApiStatusByExchange[ex]?.isVerifiedTradeOnly == true
    val openCount = bot.openPositions.count {
      it.isLiveOrder == (bot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY)
    }
    return "${bot.isRunning}|${bot.executionMode.name}|${state.isInternetConnected}|$verified|${ex.id}|${bot.config.activePairs.size}|$openCount"
  }

  private fun buildNotification(state: QuantPulseUiState): Notification {
    val bot = state.botState
    val isLive = bot.executionMode == BotExecutionMode.LIVE_SPOT_TRADE_ONLY
    val ex = bot.config.targetExchange
    val verified = state.liveApiStatusByExchange[ex]?.isVerifiedTradeOnly == true
    val modeName = if (isLive) "Bot Akun Asli (${ex.displayName})" else "Bot Simulasi (${ex.displayName})"
    val openCount = bot.openPositions.count { it.isLiveOrder == isLive }
    val pairCount = bot.config.activePairs.size.coerceAtLeast(1)

    val title = when {
      !state.isInternetConnected -> "$modeName · Menunggu Internet"
      isLive && !verified -> "$modeName · Verifikasi API..."
      else -> BackgroundServicePolicy.notificationModeText(modeName, isRunning = true)
    }

    val body = when {
      !state.isInternetConnected ->
        "Koneksi terputus. Bot tetap aktif & akan lanjut otomatis saat internet kembali."
      isLive && !verified ->
        "Menyambungkan izin Trade-Only ${ex.displayName}. Posisi terbuka: $openCount."
      else ->
        "Memantau $pairCount pair · Posisi terbuka: $openCount · ${BackgroundServicePolicy.DATA_SYNC_WARNING}"
    }

    val openAppIntent = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val openAppPending = PendingIntent.getActivity(
      this,
      1001,
      openAppIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    val stopIntent = Intent(this, BotTradingForegroundService::class.java).apply {
      action = ACTION_STOP_BOT
    }
    val stopPending = PendingIntent.getService(
      this,
      1002,
      stopIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    return NotificationCompat.Builder(this, CHANNEL_ID)
      .setSmallIcon(R.drawable.quantpulse_icon_fg_1796485913415)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setContentIntent(openAppPending)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setCategory(NotificationCompat.CATEGORY_SERVICE)
      .setPriority(NotificationCompat.PRIORITY_LOW)
      .addAction(0, "Hentikan Bot", stopPending)
      .build()
  }

  companion object {
    private const val TAG = "BotTradingFgService"
    const val CHANNEL_ID = "quantpulse_bot_runtime"
    const val NOTIFICATION_ID = 4201
    const val HEARTBEAT_CHECK_INTERVAL_MS = 60_000L
    const val ACTION_START_OR_SYNC = "com.example.action.START_OR_SYNC_BOT"
    const val ACTION_STOP_BOT = "com.example.action.STOP_BOT"

    fun startOrSync(context: Context) {
      val intent = Intent(context.applicationContext, BotTradingForegroundService::class.java).apply {
        action = ACTION_START_OR_SYNC
      }
      runCatching {
        ContextCompat.startForegroundService(context.applicationContext, intent)
      }
    }

    fun stop(context: Context) {
      runCatching {
        context.applicationContext.stopService(
          Intent(context.applicationContext, BotTradingForegroundService::class.java),
        )
      }
    }
  }
}
