package com.example.util

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

object CurrencyFormatter {
  private val indonesianSymbols = DecimalFormatSymbols(Locale.forLanguageTag("id-ID")).apply {
    groupingSeparator = '.'
    decimalSeparator = ','
  }

  private val usSymbols = DecimalFormatSymbols(Locale.US).apply {
    groupingSeparator = ','
    decimalSeparator = '.'
  }

  private val wibTimeZone: TimeZone = TimeZone.getTimeZone("Asia/Jakarta")

  fun formatPrice(value: Double, quoteCurrency: String): String {
    return if (quoteCurrency.equals("IDR", ignoreCase = true)) {
      formatIdr(value)
    } else {
      formatUsd(value)
    }
  }

  fun formatIdr(value: Double): String {
    if (!value.isFinite()) return "Rp 0"
    val absVal = abs(value)
    if (absVal == 0.0) return "Rp 0"
    val pattern = when {
      absVal < 0.01 -> "#,##0.00000000"
      absVal < 1.0 -> "#,##0.00000"
      absVal < 100.0 -> "#,##0.0000"
      absVal <= 1_000.0 -> "#,##0.00"
      else -> "#,##0"
    }
    val df = DecimalFormat(pattern, indonesianSymbols)
    val prefix = if (value < 0) "-Rp " else "Rp "
    return prefix + df.format(absVal)
  }

  fun formatUsd(value: Double): String {
    if (!value.isFinite()) return "$0.00"
    val absVal = abs(value)
    if (absVal == 0.0) return "$0.00"
    val pattern = when {
      absVal < 0.01 -> "#,##0.00000000"
      absVal < 1.0 -> "#,##0.00000"
      absVal < 100.0 -> "#,##0.0000"
      else -> "#,##0.00"
    }
    val df = DecimalFormat(pattern, usSymbols)
    val prefix = if (value < 0) "-$" else "$"
    return prefix + df.format(absVal)
  }

  fun formatCompactPrice(value: Double, quoteCurrency: String): String {
    if (!value.isFinite() || value == 0.0) {
      return if (quoteCurrency.equals("IDR", ignoreCase = true)) "Rp 0" else "$0.00"
    }
    val absVal = abs(value)
    val sign = if (value < 0) "-" else ""
    return if (quoteCurrency.equals("IDR", ignoreCase = true)) {
      when {
        absVal >= 1_000_000_000_000.0 -> "${sign}Rp ${DecimalFormat("0.#", indonesianSymbols).format(absVal / 1_000_000_000_000.0)} T"
        absVal >= 1_000_000_000.0 -> "${sign}Rp ${DecimalFormat("0.#", indonesianSymbols).format(absVal / 1_000_000_000.0)} M"
        absVal >= 1_000_000.0 -> "${sign}Rp ${DecimalFormat("0.#", indonesianSymbols).format(absVal / 1_000_000.0)} Jt"
        absVal >= 1_000.0 -> formatIdr(value)
        else -> formatIdr(value)
      }
    } else {
      when {
        absVal >= 1_000_000_000.0 -> "${sign}$${String.format(Locale.US, "%.1fB", absVal / 1_000_000_000.0)}"
        absVal >= 1_000_000.0 -> "${sign}$${String.format(Locale.US, "%.1fM", absVal / 1_000_000.0)}"
        absVal >= 10_000.0 -> "${sign}$${String.format(Locale.US, "%.1fK", absVal / 1_000.0)}"
        else -> formatUsd(value)
      }
    }
  }

  fun formatSignedMoney(value: Double, quoteCurrency: String): String {
    val safe = if (value.isFinite()) value else 0.0
    val sign = if (safe >= 0) "+" else "-"
    val absFormatted = if (quoteCurrency.equals("IDR", ignoreCase = true)) {
      formatIdr(abs(safe))
    } else {
      formatUsd(abs(safe))
    }
    return "$sign$absFormatted"
  }

  fun formatSignedPercent(value: Double): String {
    val safe = if (value.isFinite()) value else 0.0
    val sign = if (safe >= 0) "+" else "-"
    return "$sign${String.format(Locale.US, "%.2f", abs(safe))}%"
  }

  fun formatDecimal(value: Double, decimals: Int = 1): String {
    val safe = if (value.isFinite()) value else 0.0
    return String.format(Locale.US, "%.${decimals.coerceIn(0, 8)}f", safe)
  }

  fun formatFeePercent(value: Double): String {
    val safe = if (value.isFinite() && value >= 0.0) value else 0.0
    val raw = String.format(Locale.US, "%.4f", safe)
    val dotIdx = raw.indexOf('.')
    if (dotIdx < 0) return raw
    val intPart = raw.substring(0, dotIdx)
    var fracPart = raw.substring(dotIdx + 1)
    while (fracPart.length > 2 && fracPart.endsWith('0')) {
      fracPart = fracPart.dropLast(1)
    }
    return "$intPart.$fracPart"
  }

  fun formatCoinQty(qty: Double): String {
    val safe = if (qty.isFinite() && qty > 0.0) qty else 0.0
    return when {
      safe >= 100.0 -> String.format(Locale.US, "%.2f", safe)
      safe >= 1.0 -> String.format(Locale.US, "%.4f", safe)
      else -> String.format(Locale.US, "%.6f", safe)
    }
  }

  fun formatWibTimestamp(millis: Long): String {
    val sdf = SimpleDateFormat("HH:mm:ss", Locale.US).apply {
      timeZone = wibTimeZone
    }
    return "${sdf.format(Date(millis))} WIB"
  }

  fun parseFlexiblePrice(raw: String, quoteCurrency: String): Double? {
    val cleaned = raw
      .replace("Rp", "", ignoreCase = true)
      .replace("IDR", "", ignoreCase = true)
      .replace("USDT", "", ignoreCase = true)
      .replace("$", "")
      .replace(" ", "")
      .trim()
    if (cleaned.isBlank()) return null

    val hasDot = cleaned.contains('.')
    val hasComma = cleaned.contains(',')

    val normalized = when {
      hasDot && hasComma -> {
        val lastDot = cleaned.lastIndexOf('.')
        val lastComma = cleaned.lastIndexOf(',')
        if (lastComma > lastDot) {
          // Indonesian format: 1.500.000,50
          cleaned.replace(".", "").replace(",", ".")
        } else {
          // US format: 96,420.50
          cleaned.replace(",", "")
        }
      }
      hasComma -> {
        val parts = cleaned.split(',')
        if (parts.size == 2 && parts[1].length != 3) {
          // Decimal comma: 450,25 or 145,5
          cleaned.replace(",", ".")
        } else if (parts.size > 2 || (parts.size == 2 && parts[1].length == 3 && !quoteCurrency.equals("IDR", ignoreCase = true))) {
          // Thousands commas: 96,420 or 1,500,000
          cleaned.replace(",", "")
        } else {
          cleaned.replace(",", ".")
        }
      }
      hasDot -> {
        val parts = cleaned.split('.')
        if (parts.size > 2) {
          // Multiple dots: 1.500.000.000
          cleaned.replace(".", "")
        } else if (parts.size == 2 && parts[1].length == 3 && quoteCurrency.equals("IDR", ignoreCase = true) && parts[0].length >= 1 && parts[0] != "0") {
          // Likely Indonesian thousands dot like 1.500 -> 1500
          cleaned.replace(".", "")
        } else {
          cleaned
        }
      }
      else -> cleaned
    }
    return normalized.toDoubleOrNull()?.takeIf { it > 0.0 && it.isFinite() }
  }
}
