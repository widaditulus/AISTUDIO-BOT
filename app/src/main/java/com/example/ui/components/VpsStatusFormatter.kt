package com.example.ui.components

import java.util.Locale

data class FormattedVpsBannerStatus(
  val title: String,
  val pairSubtitle: String?,
  val statusText: String,
)

/**
 * Formats raw backend VPS runtime modes and `decision_reason` codes into concise,
 * user-friendly Indonesian UI copy without leaking raw `UPPER_SNAKE_CASE` prefixes.
 */
object VpsStatusFormatter {

  private val pairLeadingRegex = Regex("^([A-Z0-9]{2,15}/[A-Z0-9]{2,10})\\s+(.+)$")
  private val upperCodePrefixRegex = Regex("^([A-Z][A-Z0-9_]{2,})(?:\\s*[:\\-]\\s*|\\s+)(.*)$")
  private val standaloneUpperCodeRegex = Regex("^[A-Z][A-Z0-9_]{2,}$")
  private val inlineUpperCodeRegex = Regex("\\b[A-Z][A-Z0-9]*(?:_[A-Z0-9]+)+\\b")

  fun compactRuntimeTitle(vpsRuntimeMode: String?, isVpsConnected: Boolean): String {
    if (!isVpsConnected) return "VPS 24/7 • Terputus"
    return when (vpsRuntimeMode?.trim()?.lowercase(Locale.ROOT)) {
      "paper_full" -> "VPS 24/7 • Paper"
      "live_full" -> "VPS 24/7 • Live"
      "live_blocked_no_credentials" -> "VPS 24/7 • Pantau"
      else -> "VPS 24/7 • Pantau"
    }
  }

  fun formatBanner(
    vpsRuntimeMode: String?,
    isVpsConnected: Boolean,
    isBlocked: Boolean,
    vpsConnectionError: String?,
    vpsRuntimeModeReason: String,
    vpsPendingOrdersCount: Int,
    vpsLastContextMessage: String,
    activePairFallback: String,
    isBotRunning: Boolean,
  ): FormattedVpsBannerStatus {
    val title = compactRuntimeTitle(vpsRuntimeMode, isVpsConnected)
    val rawContext = vpsLastContextMessage.trim()
    val extractedPair = extractLeadingPair(rawContext)
    val pairSubtitle = (extractedPair ?: activePairFallback.trim())
      .takeIf { it.isNotBlank() }

    val rawStatus = when {
      !isVpsConnected ->
        vpsConnectionError?.trim()?.takeIf { it.isNotBlank() }
          ?: "Koneksi VPS terputus. Cek pengaturan"
      isBlocked ->
        vpsRuntimeModeReason.trim().takeIf { it.isNotBlank() }
          ?: "Kredensial bursa di server belum lengkap"
      vpsPendingOrdersCount > 0 ->
        "Menyelaraskan $vpsPendingOrdersCount order tertunda"
      rawContext.isNotBlank() ->
        formatDecisionReason(rawContext)
      isBotRunning ->
        "Memantau sinyal pasar"
      else ->
        "Bot belum berjalan"
    }

    return FormattedVpsBannerStatus(
      title = title,
      pairSubtitle = pairSubtitle,
      statusText = polishGeneralCopy(rawStatus),
    )
  }

  fun extractLeadingPair(rawMessage: String): String? {
    val match = pairLeadingRegex.matchEntire(rawMessage.trim()) ?: return null
    return match.groupValues[1]
  }

  fun formatDecisionReason(rawMessage: String): String {
    val trimmed = rawMessage.trim()
    if (trimmed.isEmpty()) return "Memantau kondisi pasar"

    // 1. Strip optional leading pair token (e.g., "JELLYJELLY/IDR ENTRY_SKIP_SIGNAL_NOT_READY: ...")
    val withoutPair = pairLeadingRegex.matchEntire(trimmed)?.groupValues?.get(2)?.trim() ?: trimmed

    // 2. Split technical UPPER_SNAKE_CASE prefix if present
    val prefixMatch = upperCodePrefixRegex.matchEntire(withoutPair)
    val codeCandidate = when {
      prefixMatch != null -> prefixMatch.groupValues[1]
      standaloneUpperCodeRegex.matches(withoutPair) -> withoutPair
      else -> null
    }
    val trailingDetail = prefixMatch?.groupValues?.get(2)?.trim().orEmpty()

    if (codeCandidate != null) {
      mapKnownCode(codeCandidate)?.let { return it }

      // Unknown UPPER_SNAKE_CASE code: strip prefix and present concise trailing detail if readable.
      val cleanedDetail = stripInlineTechnicalCodes(trailingDetail)
      if (cleanedDetail.isNotBlank()) {
        return polishGeneralCopy(cleanedDetail)
      }
      return humanizeUnknownCode(codeCandidate)
    }

    // Even when message didn't start cleanly with UPPER_SNAKE_CASE, check if a known keyword exists.
    mapKnownCodeByContains(withoutPair)?.let { return it }

    val cleaned = stripInlineTechnicalCodes(withoutPair)
    return if (cleaned.isNotBlank()) polishGeneralCopy(cleaned) else "Memantau kondisi pasar"
  }

  private fun mapKnownCode(code: String): String? {
    val upper = code.uppercase(Locale.ROOT)
    return when {
      upper == "ENTRY_SKIP_SIGNAL_NOT_READY" || upper.contains("SIGNAL_NOT_READY") ->
        "Menunggu sinyal siap"
      upper == "ENTRY_SKIP_STALE_CANDLES" || upper.contains("STALE_CANDLE") ->
        "Menunggu data candle terbaru"
      upper == "HOLD" ||
        upper == "REGIME_BLOCKED" ||
        upper == "ENTRY_SKIP_REGIME_GATE" ||
        upper == "ENTRY_SKIP_ATR_EXTENSION" ->
        "Menahan posisi (tren belum mendukung)"
      upper.contains("MIN_NOTIONAL") ->
        "Menunggu saldo/ukuran order sesuai minimum"
      upper == "ENTRY_SKIP_ZERO_CAPITAL" || upper == "ENTRY_SKIP_QTY_ZERO" ->
        "Menunggu saldo cukup untuk entry"
      upper == "ENTRY_SKIP_MAX_OPEN_POSITIONS" ->
        "Menunggu slot posisi terbuka"
      upper == "ENTRY_SKIP_PENDING_BUY" || upper == "SO_SKIP_PENDING_BUY" ->
        "Menunggu order beli selesai"
      upper == "ENTRY_SKIP_EXPOSURE_GOVERNOR" ->
        "Menahan entry sesuai batas risiko"
      upper == "ENTRY_SKIP_DAILY_LOSS_BREAKER" ->
        "Entry dijeda (batas rugi harian)"
      upper == "ENTRY_SKIP_NO_FRESH_TICKER" ||
        upper == "SKIP_NO_FRESH_TICKER" ||
        upper == "TICKER_FETCH_ERROR" ->
        "Menunggu pembaruan harga bursa"
      upper == "ENTRY_SKIP_MISSING_PRICE" || upper == "INVALID_BID" ->
        "Menunggu harga pasar valid"
      upper == "ENTRY_SKIP_IDEMPOTENT" ->
        "Posisi pada pair ini sudah aktif"
      upper == "SO_NOT_TRIGGERED" ->
        "Memantau posisi aktif"
      upper == "SO_SKIP_LIVE_MONITOR_ONLY" ->
        "Pemantauan saja (order otomatis nonaktif)"
      upper == "SO_SKIP_BALANCE_SYNC_FAILED" || upper == "LIVE_BUY_BLOCKED_BALANCE_ERROR" ->
        "Menunggu sinkronisasi saldo bursa"
      upper == "LIVE_ORDER_ABORT_PERSIST_FAILED" ->
        "Menunda order hingga sinkronisasi pulih"
      upper == "PENDING_RECONCILE_RETRY" ||
        upper == "PENDING_IOC_CANCEL_RETRY" ||
        upper.startsWith("PENDING_ORDER_") ->
        "Menyelaraskan status order bursa"
      else -> null
    }
  }

  private fun mapKnownCodeByContains(text: String): String? {
    val upper = text.uppercase(Locale.ROOT)
    return when {
      upper.contains("ENTRY_SKIP_SIGNAL_NOT_READY") -> "Menunggu sinyal siap"
      upper.contains("MIN_NOTIONAL") -> "Menunggu saldo/ukuran order sesuai minimum"
      upper.contains("REGIME_BLOCKED") -> "Menahan posisi (tren belum mendukung)"
      upper.contains("NO_LOSS_SELL") && upper.contains("AKTIF") -> "Menjaga batas jual untung aktif"
      else -> null
    }
  }

  private fun stripInlineTechnicalCodes(text: String): String {
    var result = text.replace(inlineUpperCodeRegex, "")
      .replace("(paper_full)", "", ignoreCase = true)
      .replace("(live_full)", "", ignoreCase = true)
      .replace("(live_blocked_no_credentials)", "", ignoreCase = true)
      .replace("(STOPPED)", "", ignoreCase = true)
      .replace(Regex("\\s{2,}"), " ")
      .trim()
      .trimStart(':', '-', '·', ' ')
      .trim()
    if (result.endsWith("()")) {
      result = result.removeSuffix("()").trim()
    }
    return result
  }

  private fun humanizeUnknownCode(code: String): String {
    val stripped = code
      .removePrefix("ENTRY_SKIP_")
      .removePrefix("SO_SKIP_")
      .removePrefix("LIVE_")
      .replace('_', ' ')
      .trim()
      .lowercase(Locale.ROOT)
    if (stripped.isBlank()) return "Memantau kondisi pasar"
    return stripped.replaceFirstChar { ch ->
      if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
    }
  }

  private fun polishGeneralCopy(text: String): String {
    val cleaned = stripInlineTechnicalCodes(text)
    if (cleaned.isBlank()) return "Memantau kondisi pasar"
    val normalized = when {
      cleaned.equals("Menunggu sinyal atau tick berikutnya", ignoreCase = true) ->
        "Menunggu sinyal berikutnya"
      cleaned.equals("Bot belum berjalan", ignoreCase = true) ->
        "Bot belum berjalan"
      else -> cleaned
    }
    return normalized.replaceFirstChar { ch ->
      if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
    }
  }
}
