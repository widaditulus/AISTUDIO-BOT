package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

private val Context.executionConfigDataStore: DataStore<Preferences> by preferencesDataStore(
  name = "quantpulse_execution_config",
)

enum class ExecutionEngineMode(
  val id: String,
  val badgeLabel: String,
  val titleId: String,
  val descriptionId: String,
) {
  LOCAL_DEVICE(
    id = "local_device",
    badgeLabel = "[LOKAL HP]",
    titleId = "Mode Lokal (HP)",
    descriptionId = "Bot berjalan mandiri di perangkat ini menggunakan Foreground Service.",
  ),
  VPS_CLOUD(
    id = "vps_cloud",
    badgeLabel = "[PEMANTAUAN SAJA]",
    titleId = "Mode VPS — Pemantauan Saja",
    descriptionId = "Pemantauan Saja: server VPS hanya menjalankan monitor & simulasi cloud; siklus trading pasar penuh belum berjalan di VPS.",
  );

  companion object {
    const val VPS_SWITCH_BLOCKED_LIVE_OPEN_MSG =
      "Tidak dapat beralih ke Mode VPS (Pemantauan Saja) selama masih ada posisi live_spot aktif. Tutup posisi live atau tetap di Mode Lokal HP."

    const val VPS_SWITCH_BLOCKED_PENDING_ORDERS_MSG =
      "Tidak dapat beralih ke Mode VPS (Pemantauan Saja) selama masih ada order tertunda (pending/SUBMITTING) aktif. Rekonsiliasi order dulu atau tetap di Mode Lokal HP."

    fun fromId(raw: String?): ExecutionEngineMode =
      entries.firstOrNull { it.id.equals(raw?.trim(), ignoreCase = true) } ?: LOCAL_DEVICE

    fun canSwitchToVpsCloud(
      hasActiveLiveSpotPositions: Boolean,
      hasActivePendingOrders: Boolean = false,
    ): Boolean = !hasActiveLiveSpotPositions && !hasActivePendingOrders

    fun shouldStopForegroundServiceForVps(
      hasActiveLiveSpotPositions: Boolean,
      hasActivePendingOrders: Boolean = false,
    ): Boolean = !hasActiveLiveSpotPositions && !hasActivePendingOrders

    fun vpsSwitchBlockReason(
      hasActiveLiveSpotPositions: Boolean,
      hasActivePendingOrders: Boolean = false,
    ): String? = when {
      hasActiveLiveSpotPositions -> VPS_SWITCH_BLOCKED_LIVE_OPEN_MSG
      hasActivePendingOrders -> VPS_SWITCH_BLOCKED_PENDING_ORDERS_MSG
      else -> null
    }
  }
}

data class ExecutionEngineConfig(
  val executionMode: ExecutionEngineMode = ExecutionEngineMode.LOCAL_DEVICE,
  val vpsBaseUrl: String = "",
  val vpsApiToken: String = "",
) {
  val isVpsCloud: Boolean
    get() = executionMode == ExecutionEngineMode.VPS_CLOUD

  fun normalizedBaseUrlOrNull(): String? {
    val trimmed = vpsBaseUrl.trim()
    if (trimmed.isEmpty()) return null
    val withScheme = defaultSchemeForInput(trimmed)
    val parsed = withScheme.toHttpUrlOrNull() ?: return null
    if (parsed.scheme.equals("http", ignoreCase = true) && !isLocalVpsHost(parsed.host)) {
      return null
    }
    if (!parsed.scheme.equals("https", ignoreCase = true) && !parsed.scheme.equals("http", ignoreCase = true)) {
      return null
    }
    val baseStr = parsed.newBuilder()
      .query(null)
      .fragment(null)
      .build()
      .toString()
    return if (baseStr.endsWith("/")) baseStr else "$baseStr/"
  }

  companion object {
    fun isLocalVpsHost(host: String): Boolean {
      val clean = host.trim().lowercase().removePrefix("[").removeSuffix("]")
      return clean == "localhost" ||
        clean == "127.0.0.1" ||
        clean == "10.0.2.2" ||
        clean == "::1" ||
        clean == "0:0:0:0:0:0:0:1"
    }

    private fun defaultSchemeForInput(raw: String): String {
      val trimmed = raw.trim()
      if (trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true) ||
        trimmed.contains("://")
      ) {
        return trimmed
      }
      val candidateHost = trimmed.substringBefore('/').let { hostPort ->
        if (hostPort.startsWith("[")) {
          hostPort.substringAfter('[').substringBefore(']')
        } else {
          hostPort.substringBefore(':')
        }
      }
      return if (isLocalVpsHost(candidateHost)) "http://$trimmed" else "https://$trimmed"
    }

    fun normalizeInputUrl(raw: String): String {
      val trimmed = raw.trim()
      if (trimmed.isEmpty()) return ""
      val parsed = trimmed.toHttpUrlOrNull()
        ?: if (!trimmed.contains("://")) defaultSchemeForInput(trimmed).toHttpUrlOrNull() else null
      if (parsed == null) return trimmed
      return parsed.toString().trimEnd('/')
    }
  }
}

enum class VpsConnectionStatus(val labelId: String) {
  IDLE("Siap"),
  TESTING("Menghubungkan"),
  CONNECTED("Terhubung"),
  FAILED("Terputus"),
}

data class VpsConnectionTestResult(
  val status: VpsConnectionStatus = VpsConnectionStatus.IDLE,
  val latencyMs: Long? = null,
  val message: String = "",
  val checkedAtMillis: Long = 0L,
)

class ExecutionConfigStore(private val context: Context) {

  private val secureCredentialStore: SecureApiCredentialStore by lazy {
    SecureApiCredentialStore(context)
  }

  private object Keys {
    val EXECUTION_MODE = stringPreferencesKey("execution_mode")
    val VPS_BASE_URL = stringPreferencesKey("vps_base_url")
    val VPS_API_TOKEN = stringPreferencesKey("vps_api_token")
  }

  val executionConfigFlow: Flow<ExecutionEngineConfig> = context.executionConfigDataStore.data
    .catch { err ->
      if (err is IOException) {
        emit(androidx.datastore.preferences.core.emptyPreferences())
      } else {
        throw err
      }
    }
    .map { prefs ->
      val encryptedToken = secureCredentialStore.getVpsApiToken()
      val effectiveToken = encryptedToken.ifBlank { prefs[Keys.VPS_API_TOKEN].orEmpty() }
      ExecutionEngineConfig(
        executionMode = ExecutionEngineMode.fromId(prefs[Keys.EXECUTION_MODE]),
        vpsBaseUrl = prefs[Keys.VPS_BASE_URL].orEmpty(),
        vpsApiToken = effectiveToken,
      )
    }

  suspend fun saveExecutionConfig(config: ExecutionEngineConfig) {
    secureCredentialStore.saveVpsApiToken(config.vpsApiToken)
    context.executionConfigDataStore.edit { prefs ->
      prefs[Keys.EXECUTION_MODE] = config.executionMode.id
      prefs[Keys.VPS_BASE_URL] = config.vpsBaseUrl.trim().trimEnd('/')
      prefs.remove(Keys.VPS_API_TOKEN)
    }
  }

  suspend fun updateExecutionMode(mode: ExecutionEngineMode) {
    context.executionConfigDataStore.edit { prefs ->
      prefs[Keys.EXECUTION_MODE] = mode.id
    }
  }
}
