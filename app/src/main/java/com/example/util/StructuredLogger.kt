package com.example.util

import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Structured event logger with correlation ids and a sanitizer that redacts
 * API keys, secrets, signatures, and long hex strings.
 */
object StructuredLogger {
  enum class Event {
    SIGNAL_EVALUATED,
    ENTRY_BLOCKED,
    ORDER_SUBMIT,
    ORDER_RECONCILE,
    LIVE_GUARD_ALERT,
    POSITION_DECODE,
    TRADE_HISTORY_SYNC,
  }

  fun interface Sink {
    fun emit(line: String)
  }

  private const val TAG = "QuantPulse.StructuredLogger"
  private val captured = CopyOnWriteArrayList<String>()

  private val defaultSink: Sink = Sink { line ->
    emitToPlatformLog(line)
  }

  @Volatile
  var sink: Sink = defaultSink

  fun newCorrelationId(): String = UUID.randomUUID().toString()

  fun sanitize(raw: String?): String {
    if (raw.isNullOrEmpty()) return ""
    var text = raw
    text = SECRET_ASSIGNMENT.replace(text, "$1=***")
    text = LONG_HEX.replace(text, "[HEX_REDACTED]")
    text = LONG_TOKEN.replace(text, "[SECRET_REDACTED]")
    return text
  }

  fun log(
    event: Event,
    correlationId: String,
    fields: Map<String, Any?> = emptyMap(),
  ) {
    val sanitizedFields = fields.entries.joinToString(separator = " ") { (key, value) ->
      val rendered = sanitize(value?.toString().orEmpty())
      "${sanitize(key)}=$rendered"
    }
    val line = "event=${event.name} correlationId=${sanitize(correlationId)} $sanitizedFields".trim()
    captured.add(line)
    sink.emit(line)
  }

  fun snapshot(): List<String> = captured.toList()

  fun resetForTests() {
    captured.clear()
    sink = defaultSink
  }

  private fun emitToPlatformLog(line: String) {
    try {
      android.util.Log.i(TAG, line)
    } catch (_: Throwable) {
      // JVM unit tests: android.util.Log is not mocked; keep a safe fallback.
      java.util.logging.Logger.getLogger(TAG).info(line)
    }
  }

  private val SECRET_ASSIGNMENT = Regex(
    "(?i)\\b(api[_-]?key|api[_-]?secret|secret|signature|sign|token|passphrase)\\b\\s*[:=]\\s*([^\\s,;]+)",
  )
  private val LONG_HEX = Regex("(?i)\\b(?:0x)?[0-9a-f]{32,}\\b")
  private val LONG_TOKEN = Regex("\\b[A-Za-z0-9_\\-]{40,}\\b")
}
