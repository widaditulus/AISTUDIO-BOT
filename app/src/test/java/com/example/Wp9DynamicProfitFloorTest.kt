package com.example

import com.example.data.bot.PaperTradingBotEngine
import com.example.model.AppSettings
import com.example.model.Exchange
import com.example.model.OhlcvCandle
import com.example.model.ShortTimeframe
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP9 [P1] — Filter profit bersih fail-closed (`passesDynamicNetProfitFloor` & semua pemanggilnya):
 * 1. Tidak boleh fallback otomatis ke `entryPrice * (1 + takeProfitPct / 100)` saat candle kosong/tanpa resistance.
 * 2. Harga puncak tertinggi (tanpa resistance di atas entry) wajib fail-closed (proyeksi konservatif ATR tertutup,
 *    ditolak jika ATR tidak valid/0 atau tidak cukup menutup biaya + 1.10% net).
 * 3. Resistance dan ATR murni dari candle tertutup (tidak terpengaruh forming candle).
 * 4. Seluruh jalur maker & gate di ViewModel tidak mengirim `resistanceCandles = emptyList()`.
 */
class Wp9DynamicProfitFloorTest {

  private val engine = PaperTradingBotEngine()
  private val settings = AppSettings()

  private fun nowSec(): Long = System.currentTimeMillis() / 1000L

  @Test
  fun emptyOrInsufficientCandles_mustFailClosedWithoutTakeProfitFallback() {
    val fee = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT")
    assertFalse(
      "Daftar candle kosong TIDAK boleh lolos otomatis via fallback takeProfitPct",
      engine.passesDynamicNetProfitFloor(
        entryPrice = 100.0,
        takeProfitPct = 5.0,
        feeProfile = fee,
        resistanceCandles = emptyList(),
      ),
    )

    val now = nowSec()
    val onlyFiveClosed = (0 until 5).map { i ->
      OhlcvCandle(
        timestampSec = now - (6 - i) * ShortTimeframe.M60.durationSec,
        open = 100.0,
        high = 103.0,
        low = 98.0,
        close = 100.0,
        volume = 1_000.0,
      )
    }
    assertFalse(
      "Candle < 7 bar TIDAK boleh lolos otomatis",
      engine.passesDynamicNetProfitFloor(
        entryPrice = 100.0,
        takeProfitPct = 5.0,
        feeProfile = fee,
        resistanceCandles = onlyFiveClosed,
      ),
    )
  }

  @Test
  fun allTimeHighWithoutResistance_usesConservativeClosedAtrAndRejectsZeroOrLowAtr() {
    val fee = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT") // round-trip 0.20%, butuh gross >= ~1.30%
    val now = nowSec()
    val step = ShortTimeframe.M60.durationSec

    // 1. ATR = 0 (candle datar pada harga entry 100.0, tidak ada resistance di atas 100.0)
    val zeroAtrAth = (0 until 20).map { i ->
      OhlcvCandle(
        timestampSec = now - (20 - i) * step,
        open = 100.0,
        high = 100.0,
        low = 100.0,
        close = 100.0,
        volume = 1_000.0,
      )
    }
    assertFalse(
      "Harga tanpa resistance dengan ATR = 0 wajib DITOLAK (fail-closed) meski takeProfitPct = 5.0%",
      engine.passesDynamicNetProfitFloor(
        entryPrice = 100.0,
        takeProfitPct = 5.0,
        feeProfile = fee,
        resistanceCandles = zeroAtrAth,
      ),
    )

    // 2. Harga ATH tanpa resistance di atas 100.0 tetapi volatilitas ATR tertutup kecil (~0.50%)
    //    Proyeksi konservatif 1.0x ATR = +0.50% -> net +0.30% < +1.10% -> wajib DITOLAK!
    val lowAtrAth = (0 until 20).map { i ->
      val p = 96.0 + i * 0.20
      OhlcvCandle(
        timestampSec = now - (20 - i) * step,
        open = p - 0.15,
        high = minOf(100.05, p + 0.25),
        low = p - 0.25,
        close = minOf(100.0, p),
        volume = 1_000.0,
      )
    }
    assertFalse(
      "ATH dengan ATR tertutup kecil (~0.50%) tidak boleh lolos otomatis via takeProfitPct = 5.0%",
      engine.passesDynamicNetProfitFloor(
        entryPrice = 100.0,
        takeProfitPct = 5.0,
        feeProfile = fee,
        resistanceCandles = lowAtrAth,
      ),
    )

    // 3. Harga ATH valid (>= 14 closed bars) dengan ATR tertutup tinggi (~2.5%) -> lolos secara konservatif
    val strongAtrAth = (0 until 20).map { i ->
      val p = 90.0 + i * 0.50
      OhlcvCandle(
        timestampSec = now - (20 - i) * step,
        open = p - 0.50,
        high = minOf(100.05, p + 1.25),
        low = p - 1.25,
        close = minOf(100.0, p),
        volume = 1_000.0,
      )
    }
    assertTrue(
      "ATH dengan ATR tertutup memadai (~2.5%) tetap dapat lolos melalui proyeksi ATR konservatif",
      engine.passesDynamicNetProfitFloor(
        entryPrice = 100.0,
        takeProfitPct = 2.2,
        feeProfile = fee,
        resistanceCandles = strongAtrAth,
      ),
    )
  }

  @Test
  fun closedResistanceAndAtr_areImmuneToFormingCandleSpikes() {
    val fee = settings.feeProfileFor(Exchange.BINANCE, "SOL/USDT")
    val now = nowSec()
    val step = ShortTimeframe.M60.durationSec

    // 29 candle tertutup dengan atap resistance +0.70% pada candle tertutup terakhir (index 28),
    // cukup jauh dari net floor +1.10% (net ~+0.50% -> harus DITOLAK).
    val closedCapped = (0 until 29).map { i ->
      val high = if (i == 28) 100.70 else 100.10
      OhlcvCandle(
        timestampSec = now - (29 - i) * step,
        open = 99.8,
        high = high,
        low = 99.5,
        close = 100.0,
        volume = 1_000.0,
      )
    }
    val formingNormal = OhlcvCandle(
      timestampSec = now - 60L, // masih berjalan (ts + 3600 > now)
      open = 100.0,
      high = 100.15,
      low = 99.85,
      close = 100.05,
      volume = 200.0,
    )
    val formingExtreme = OhlcvCandle(
      timestampSec = now - 60L, // masih berjalan (ts + 3600 > now)
      open = 100.0,
      high = 120.0,
      low = 75.0,
      close = 115.0,
      volume = 50_000.0,
    )

    val resultClosedOnly = engine.passesDynamicNetProfitFloor(
      entryPrice = 100.0,
      takeProfitPct = 2.2,
      feeProfile = fee,
      resistanceCandles = closedCapped,
    )
    val resultWithNormalForming = engine.passesDynamicNetProfitFloor(
      entryPrice = 100.0,
      takeProfitPct = 2.2,
      feeProfile = fee,
      resistanceCandles = closedCapped + formingNormal,
    )
    val resultWithExtremeForming = engine.passesDynamicNetProfitFloor(
      entryPrice = 100.0,
      takeProfitPct = 2.2,
      feeProfile = fee,
      resistanceCandles = closedCapped + formingExtreme,
    )

    assertFalse("Resistance +0.70% pada candle tertutup terakhir harus ditolak", resultClosedOnly)
    assertEquals(resultClosedOnly, resultWithNormalForming)
    assertEquals(
      "Candle berjalan ekstrem tidak boleh mengubah hasil passesDynamicNetProfitFloor",
      resultClosedOnly,
      resultWithExtremeForming,
    )
  }

  @Test
  fun viewModel_allPassesDynamicNetProfitFloorCallers_neverPassEmptyResistanceCandles() {
    val vmFile = listOf(
      File("app/src/main/java/com/example/ui/QuantPulseViewModel.kt"),
      File("src/main/java/com/example/ui/QuantPulseViewModel.kt"),
    ).first { it.exists() }
    val source = vmFile.readText()
    val marker = "passesDynamicNetProfitFloor("
    val calls = mutableListOf<String>()
    var searchFrom = 0
    while (true) {
      val idx = source.indexOf(marker, searchFrom)
      if (idx < 0) break
      var depth = 0
      var pos = idx + marker.length - 1
      while (pos < source.length) {
        when (source[pos]) {
          '(' -> depth++
          ')' -> {
            depth--
            if (depth == 0) break
          }
        }
        pos++
      }
      calls += source.substring(idx, minOf(pos + 1, source.length))
      searchFrom = pos + 1
    }

    assertTrue("Harus ada pemanggil passesDynamicNetProfitFloor di QuantPulseViewModel", calls.size >= 4)
    for (call in calls) {
      assertFalse(
        "Pemanggil passesDynamicNetProfitFloor tidak boleh mengirim resistanceCandles = emptyList():\n$call",
        call.contains("emptyList()"),
      )
    }
  }
}
