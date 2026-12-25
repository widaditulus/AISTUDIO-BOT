package com.example.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.example.ui.theme.AmberSignal
import com.example.ui.theme.BearishRose
import com.example.ui.theme.Ema21Cyan

enum class UiErrorCategory(
  val badgeLabel: String,
  val title: String,
  val causeSummary: String,
  val solutionSummary: String,
  val icon: ImageVector,
  val accentColor: Color,
) {
  NETWORK_OFFLINE(
    badgeLabel = "OFFLINE JARINGAN",
    title = "Koneksi Jaringan Terputus / Timeout",
    causeSummary = "Perangkat tidak tersambung ke internet atau server bursa tidak merespons tepat waktu.",
    solutionSummary = "Periksa Wi-Fi / data seluler atau URL VPS Anda, lalu ketuk Coba Lagi.",
    icon = Icons.Default.CloudOff,
    accentColor = BearishRose,
  ),
  API_AUTH(
    badgeLabel = "API / TOKEN DITOLAK",
    title = "Autentikasi API Key atau Token Gagal",
    causeSummary = "API Key/Secret bursa atau X-API-Token VPS tidak valid, kedaluwarsa, atau belum memiliki izin Trade-Only.",
    solutionSummary = "Periksa API Key (aktifkan Read & Spot Trade saja, nonaktifkan Withdraw) atau perbarui Token di Pengaturan.",
    icon = Icons.Default.Lock,
    accentColor = BearishRose,
  ),
  RATE_LIMIT(
    badgeLabel = "RATE LIMIT BURSA",
    title = "Batas Permintaan API Bursa Tercapai",
    causeSummary = "Terlalu banyak permintaan dalam waktu singkat ke endpoint bursa (HTTP 429 / Rate Limit).",
    solutionSummary = "Tunggu 15–30 detik hingga kuota API bursa pulih sebelum memindai atau menyinkronkan ulang.",
    icon = Icons.Default.Speed,
    accentColor = AmberSignal,
  ),
  PAIR_UNAVAILABLE(
    badgeLabel = "PAIR TIDAK TERSEDIA",
    title = "Pasangan Koin Tidak Aktif / Maintenance",
    causeSummary = "Pair ini mungkin sedang maintenance, suspended, atau tidak tersedia di bursa yang dipilih.",
    solutionSummary = "Pilih pasangan koin lain yang aktif & likuid dari daftar Radar atau Pencarian Koin.",
    icon = Icons.Default.WarningAmber,
    accentColor = AmberSignal,
  ),
  GENERAL(
    badgeLabel = "GANGGUAN DATA",
    title = "Terjadi Gangguan Sinkronisasi",
    causeSummary = "Respons bursa atau layanan latar belakang mengalami gangguan sementara.",
    solutionSummary = "Ketuk Muat Ulang atau periksa status jaringan Anda beberapa saat lagi.",
    icon = Icons.Default.ErrorOutline,
    accentColor = Ema21Cyan,
  ),
}

object UiErrorClassifier {
  fun classify(rawMessage: String?, isInternetConnected: Boolean = true): UiErrorCategory {
    if (!isInternetConnected) return UiErrorCategory.NETWORK_OFFLINE
    val msg = rawMessage.orEmpty().lowercase()
    return when {
      msg.contains("429") ||
        msg.contains("rate limit") ||
        msg.contains("too many request") ||
        msg.contains("terlalu banyak") -> UiErrorCategory.RATE_LIMIT

      msg.contains("401") ||
        msg.contains("403") ||
        msg.contains("invalid api") ||
        msg.contains("api key") ||
        msg.contains("signature") ||
        msg.contains("token") ||
        msg.contains("unauthoriz") ||
        msg.contains("permission") ||
        msg.contains("ditolak") ||
        msg.contains("withdraw") -> UiErrorCategory.API_AUTH

      msg.contains("delist") ||
        msg.contains("suspend") ||
        msg.contains("maintenance") ||
        msg.contains("not found") ||
        msg.contains("invalid symbol") ||
        msg.contains("pair tidak") ||
        msg.contains("tidak tersedia") ||
        msg.contains("tidak aktif") -> UiErrorCategory.PAIR_UNAVAILABLE

      msg.contains("timeout") ||
        msg.contains("offline") ||
        msg.contains("internet") ||
        msg.contains("jaringan") ||
        msg.contains("connect") ||
        msg.contains("unknownhost") ||
        msg.contains("socket") ||
        msg.contains("eof") ||
        msg.contains("terputus") -> UiErrorCategory.NETWORK_OFFLINE

      else -> UiErrorCategory.GENERAL
    }
  }
}
