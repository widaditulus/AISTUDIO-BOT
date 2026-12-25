package com.example.model

enum class GlossaryCategory(val labelId: String) {
  ALL("Semua"),
  ORDER_DAN_BIAYA("Order & Biaya"),
  INDIKATOR("Indikator"),
  STRUKTUR_PASAR("Struktur Pasar"),
  RISIKO_DAN_BOT("Risiko & Bot"),
}

data class GlossaryEntry(
  val id: String,
  val term: String,
  val shortTag: String,
  val category: GlossaryCategory,
  val definition: String,
  val analogy: String,
  val appUsage: String,
  val exampleNumber: String,
  val aliases: List<String> = emptyList(),
)

object TradingGlossary {
  val entries: List<GlossaryEntry> = listOf(
    GlossaryEntry(
      id = "atr",
      term = "ATR (Average True Range)",
      shortTag = "ATR",
      category = GlossaryCategory.INDIKATOR,
      definition = "Ukuran rata-rata rentang naik-turun harga dalam satu candle selama 14 periode terakhir.",
      analogy = "Seperti meteran ombak laut: ATR besar berarti ombak tinggi (harga liar), ATR kecil berarti laut tenang.",
      appUsage = "Dipakai untuk menilai volatilitas wajar, batas anti-kejar pucuk (+1.5x ATR), dan jarak Stop-Loss/TP yang realistis.",
      exampleNumber = "Jika BTC di Rp 1.000.000.000 dan ATR14 = Rp 15.000.000 (1,5%), harga rata-rata bergerak ±Rp 15 Jt per candle.",
      aliases = listOf("atr14", "volatilitas"),
    ),
    GlossaryEntry(
      id = "rr",
      term = "R:R (Risk-to-Reward Ratio)",
      shortTag = "R:R",
      category = GlossaryCategory.RISIKO_DAN_BOT,
      definition = "Perbandingan antara potensi rugi (risiko ke Stop-Loss) dan potensi untung bersih (ke Take-Profit di atas BEP).",
      analogy = "Seperti bertaruh Rp 100 untuk peluang menang Rp 200 (R:R 1:2): walau hanya benar separuh kali, Anda tetap untung.",
      appUsage = "Kalkulator R:R dan filter sinyal mensyaratkan R:R bersih ≥ 1:1.50 agar profit sepadan dengan risiko dan biaya.",
      exampleNumber = "Entry Rp 10.000, SL Rp 9.500 (risiko Rp 500), BEP Rp 10.080 → TP R:R 1:2.0 = Rp 11.080.",
      aliases = listOf("risk reward", "rasio risiko"),
    ),
    GlossaryEntry(
      id = "bep",
      term = "BEP (Break-Even Price)",
      shortTag = "BEP",
      category = GlossaryCategory.ORDER_DAN_BIAYA,
      definition = "Harga jual minimum agar modal Anda kembali pas 100% setelah seluruh fee beli, fee jual, pajak, dan buffer slippage dipotong.",
      analogy = "Seperti balik modal jualan barang: harga jual harus menutup harga kulak ditambah ongkir dan pajak.",
      appUsage = "Indikator utama lantai proteksi bot dan titik nol sebelum menghitung laba bersih.",
      exampleNumber = "Beli Rp 100.000 di Indodax Taker (biaya round-trip ~0,63% + slippage 0,10%) → BEP ≈ Rp 100.736.",
      aliases = listOf("break even", "impas", "balik modal"),
    ),
    GlossaryEntry(
      id = "fvg",
      term = "FVG (Fair Value Gap)",
      shortTag = "FVG",
      category = GlossaryCategory.STRUKTUR_PASAR,
      definition = "Celah harga yang terbentuk saat candle bergerak terlalu cepat sehingga meninggalkan ketidakseimbangan order beli/jual.",
      analogy = "Seperti jejak lompatan di pasir: harga sering kembali sejenak untuk mengisi celah sebelum lanjut melompat.",
      appUsage = "Bot memprioritaskan order Limit Maker di area Bullish FVG agar dapat harga beli lebih murah dan fee lebih kecil.",
      exampleNumber = "Candle 1 high Rp 1.000, Candle 3 low Rp 1.030 → zona FVG berada di Rp 1.000 – Rp 1.030.",
      aliases = listOf("imbalance", "celah harga", "limit fvg"),
    ),
    GlossaryEntry(
      id = "breakout",
      term = "Breakout",
      shortTag = "Breakout",
      category = GlossaryCategory.STRUKTUR_PASAR,
      definition = "Kondisi saat harga berhasil menembus dan menutup badan candle di atas level resistance penting.",
      analogy = "Seperti air yang menjebol bendungan: setelah tembok jebol, arus cenderung mengalir lebih cepat.",
      appUsage = "Rencana Eksekusi menampilkan skenario Beli Breakout terpisah dari Beli Pullback lengkap dengan SL & TP terukur.",
      exampleNumber = "Resistance di Rp 15.000 ditembus dengan close penuh Rp 15.120 disertai lonjakan volume.",
      aliases = listOf("tembus resistance"),
    ),
    GlossaryEntry(
      id = "no_loss_sell",
      term = "NO_LOSS_SELL (+0,80% Net Floor)",
      shortTag = "NO_LOSS_SELL",
      category = GlossaryCategory.RISIKO_DAN_BOT,
      definition = "Aturan proteksi mode Spot yang melarang bot menjual rugi; penjualan normal hanya boleh jika profit bersih ≥ +0,80% pada Best Bid.",
      analogy = "Seperti pedagang emas yang menolak jual barang di bawah modal plus untung minimum 0,8%.",
      appUsage = "Aktif di Spot Indodax, Binance, dan HTX. Hanya 3 kondisi darurat ekstrem yang dapat melewati aturan ini.",
      exampleNumber = "Jika BEP Rp 100.736, maka lantai jual minimum +0,80% net berada di sekitar Rp 101.542.",
      aliases = listOf("profit only", "anti rugi", "anti cutloss", "net floor"),
    ),
    GlossaryEntry(
      id = "maker_taker",
      term = "Maker vs Taker",
      shortTag = "Maker/Taker",
      category = GlossaryCategory.ORDER_DAN_BIAYA,
      definition = "Maker memasang order antri (Limit) yang menambah likuiditas; Taker langsung mengambil order tersedia (Market).",
      analogy = "Maker seperti membuka lapak dan menunggu pembeli; Taker seperti langsung borong barang dari lapak yang ada.",
      appUsage = "Fee Maker biasanya lebih murah dari Taker, sehingga Kalkulator Biaya dan strategi FVG mengutamakan order Maker.",
      exampleNumber = "Indodax IDR: Taker beli ~0,21% / jual ~0,42% (termasuk pajak); Maker lebih hemat.",
      aliases = listOf("limit order", "market order", "fee"),
    ),
    GlossaryEntry(
      id = "spread",
      term = "Spread (Bid-Ask)",
      shortTag = "Spread",
      category = GlossaryCategory.ORDER_DAN_BIAYA,
      definition = "Selisih persentase antara harga tawar beli tertinggi (Best Bid) dan harga jual terendah (Best Ask).",
      analogy = "Seperti selisih harga beli dan harga jual dolar di money changer: semakin tipis, semakin hemat biaya masuk-keluar.",
      appUsage = "Radar altcoin memblokir koin dengan spread > 0,35% (dan Market Buy Path A > 0,20%) agar modal tidak langsung tergerus.",
      exampleNumber = "Bid Rp 9.990, Ask Rp 10.010 → Mid Rp 10.000 → Spread = (20 / 10.000) × 100% = 0,20%.",
      aliases = listOf("bid ask", "selisih harga"),
    ),
    GlossaryEntry(
      id = "slippage",
      term = "Slippage",
      shortTag = "Slippage",
      category = GlossaryCategory.ORDER_DAN_BIAYA,
      definition = "Perbedaan antara harga yang diharapkan saat menekan tombol beli/jual dan harga eksekusi sebenarnya.",
      analogy = "Seperti harga barang di rak yang sudah berubah tipis saat Anda tiba di kasir.",
      appUsage = "Cost Guard menambahkan buffer slippage otomatis (0,10% Indodax, 0,05% Spot USDT) ke dalam BEP.",
      exampleNumber = "Ingin beli di Rp 10.000 namun terisi Rp 10.010 → slippage 0,10%.",
      aliases = listOf("geseran harga"),
    ),
    GlossaryEntry(
      id = "orderbook",
      term = "Orderbook Depth (Kedalaman)",
      shortTag = "Orderbook",
      category = GlossaryCategory.STRUKTUR_PASAR,
      definition = "Daftar antrian order beli (Bid) dan jual (Ask) yang menunjukkan seberapa tebal dukungan likuiditas di suatu pair.",
      analogy = "Seperti ketebalan tembok pertahanan: bid tebal menahan harga turun, ask tebal menahan harga naik.",
      appUsage = "Klasifikasi otomatis: Tekanan Beli/Jual Dominan jika porsi ≥ 65%, selain itu Orderbook Seimbang.",
      exampleNumber = "Bid 68% vs Ask 32% → status: Tekanan Beli Dominan.",
      aliases = listOf("buy wall", "ask wall", "tekanan beli", "tekanan jual"),
    ),
    GlossaryEntry(
      id = "swing_low_high",
      term = "Swing Low & Swing High",
      shortTag = "Swing",
      category = GlossaryCategory.STRUKTUR_PASAR,
      definition = "Titik lembah terendah (Swing Low) dan puncak tertinggi (Swing High) lokal pada candle tertutup sebelumnya.",
      analogy = "Seperti dasar lembah dan puncak bukit yang menjadi patokan arah perjalanan harga.",
      appUsage = "Swing Low dipakai sebagai acuan invalidasi entry LONG; Swing High menjadi batas resistance.",
      exampleNumber = "5 candle terakhir terendah Rp 9.800 dan tertinggi Rp 10.300.",
      aliases = listOf("support", "resistance", "invalidasi"),
    ),
    GlossaryEntry(
      id = "stop_hunt",
      term = "Stop-Hunt Sweep & Reclaim",
      shortTag = "Stop-Hunt",
      category = GlossaryCategory.STRUKTUR_PASAR,
      definition = "Harga sempat turun menusuk di bawah Swing Low untuk menyapu stop-loss ritel, lalu ditutup kembali kuat di atasnya dengan volume besar.",
      analogy = "Seperti pancingan yang sengaja menjatuhkan umpan sebentar lalu langsung ditarik ke atas.",
      appUsage = "Salah satu pemicu utama LONG di RawLiquidityEngine (syarat volume ≥ 1,8× SMA20).",
      exampleNumber = "Swing Low Rp 10.000 disapu wick ke Rp 9.910 lalu close di Rp 10.040 dengan volume 2,3× rata-rata.",
      aliases = listOf("liquidity sweep", "sapu likuiditas"),
    ),
    GlossaryEntry(
      id = "wyckoff_absorption",
      term = "Wyckoff Volume Absorption",
      shortTag = "Absorption",
      category = GlossaryCategory.STRUKTUR_PASAR,
      definition = "Tekanan jual besar diserap oleh pembeli kuat: volume melonjak ≥ 2,2× namun badan candle kecil dan ekor bawah panjang.",
      analogy = "Seperti spons besar yang menyerap tumpahan air tanpa membiarkannya membanjiri lantai.",
      appUsage = "Pemicu entry LONG konservatif ketika tekanan jual mulai habis di area support.",
      exampleNumber = "Volume 2,6× SMA20, body ≤ 0,45× ATR, ekor bawah ≥ 2× body.",
      aliases = listOf("wyckoff", "serapan volume"),
    ),
    GlossaryEntry(
      id = "bull_trap",
      term = "Bull Trap (Jebakan Beli)",
      shortTag = "Bull Trap",
      category = GlossaryCategory.STRUKTUR_PASAR,
      definition = "Harga menembus Swing High dengan ekor atas panjang namun gagal bertahan dan ditutup kembali di bawahnya.",
      analogy = "Seperti jebakan pintu satu arah: banyak pembeli ikut masuk di pucuk lalu harga cepat berbalik turun.",
      appUsage = "Anti-Top Guard memblokir entry LONG ketika ekor atas ≥ 1,5× body di atas Swing High.",
      exampleNumber = "High Rp 10.500 menembus Swing High Rp 10.300, tetapi close kembali di Rp 10.220.",
      aliases = listOf("fakeout", "jebakan pucuk"),
    ),
    GlossaryEntry(
      id = "mss",
      term = "MSS (Market Structure Shift)",
      shortTag = "MSS",
      category = GlossaryCategory.STRUKTUR_PASAR,
      definition = "Pergeseran struktur tren dari turun ke naik (Bullish MSS) atau sebaliknya setelah candle tertutup menembus level kunci.",
      analogy = "Seperti persimpangan jalan tempat arus lalu lintas resmi berganti arah.",
      appUsage = "Sinyal utama di Radar Altcoin untuk membedakan pantulan biasa dari perubahan momentum awal.",
      exampleNumber = "Lower-High terakhir di Rp 1.900 ditembus close penuh di Rp 1.940 → Bullish MSS.",
      aliases = listOf("perubahan struktur", "choch"),
    ),
    GlossaryEntry(
      id = "ema",
      term = "EMA (Exponential Moving Average)",
      shortTag = "EMA",
      category = GlossaryCategory.INDIKATOR,
      definition = "Garis rata-rata harga bergerak yang memberi bobot lebih besar pada harga terbaru.",
      analogy = "Seperti GPS yang meratakan belokan jalan agar Anda melihat arah umum jalur.",
      appUsage = "Garis referensi visual pasif pada chart (EMA 9/21/50/200) — bukan pemicu tunggal order bot.",
      exampleNumber = "Harga di atas EMA20 dan EMA20 > EMA50 menandakan struktur tren naik.",
      aliases = listOf("moving average", "ema21", "ema50", "ema200"),
    ),
    GlossaryEntry(
      id = "rsi",
      term = "RSI (Relative Strength Index)",
      shortTag = "RSI",
      category = GlossaryCategory.INDIKATOR,
      definition = "Osilator momentum skala 0–100 yang mengukur apakah pergerakan naik/turun sudah terlalu ekstrem.",
      analogy = "Seperti speedometer panas mesin: di atas 70 mulai panas (jenuh beli), di bawah 30 mulai dingin (jenuh jual).",
      appUsage = "Dipakai untuk alarm momentum dan filter visual pasif; bukan alasan tunggal membeli koin yang sedang jatuh bebas.",
      exampleNumber = "RSI 24 menandakan kondisi jenuh jual (oversold), RSI 74 jenuh beli (overbought).",
      aliases = listOf("oversold", "overbought", "jenuh jual", "jenuh beli"),
    ),
    GlossaryEntry(
      id = "bb",
      term = "Bollinger Bands (BB)",
      shortTag = "BB",
      category = GlossaryCategory.INDIKATOR,
      definition = "Pita atas dan bawah berbasis deviasi standar di sekitar rata-rata harga untuk melihat ekspansi atau penyempitan volatilitas.",
      analogy = "Seperti karet gelang yang mengembang saat harga bergejolak dan menyempit saat pasar sepi.",
      appUsage = "Overlay visual pasif pada chart Analisa Pasar.",
      exampleNumber = "Pita menyempit (squeeze) sering mendahului pergerakan besar berikutnya.",
      aliases = listOf("bollinger"),
    ),
    GlossaryEntry(
      id = "walk_forward",
      term = "Walk-Forward Micro-Backtest",
      shortTag = "Walk-Forward",
      category = GlossaryCategory.RISIKO_DAN_BOT,
      definition = "Pengujian berurutan pada candle historis tertutup tanpa mengintip data masa depan (kausal).",
      analogy = "Seperti latihan ujian menggunakan soal lama satu per satu tanpa boleh melihat kunci jawaban di halaman belakang.",
      appUsage = "Menghitung Win/Loss/Timeout (W/L/T) dengan asumsi konservatif: SL dicek sebelum TP dan timeout dihitung mark-to-market.",
      exampleNumber = "Hasil 3W/2L/1T (Win 50%, Net +1,4%) jauh lebih jujur dibanding hanya menghitung trade yang kena TP.",
      aliases = listOf("backtest", "bias survivorship"),
    ),
    GlossaryEntry(
      id = "holding_recovery",
      term = "HOLDING_RECOVERY",
      shortTag = "Recovery",
      category = GlossaryCategory.RISIKO_DAN_BOT,
      definition = "Status saat posisi Spot berada di bawah lantai +0,80% bersih sehingga modal dikunci sementara menunggu harga pulih.",
      analogy = "Seperti menahan stok barang di gudang saat harga pasar sedang jatuh agar tidak rugi besar.",
      appUsage = "Modal posisi recovery dikecualikan dari Free Cash agar tidak ikut dibelanjakan ulang oleh Radar Altcoin.",
      exampleNumber = "Beli Rp 100.000, harga kini Rp 96.500 → status HOLDING_RECOVERY hingga Best Bid ≥ lantai profit.",
      aliases = listOf("modal tertahan", "floating loss"),
    ),
    GlossaryEntry(
      id = "drawdown",
      term = "Drawdown & Batas Rugi Harian",
      shortTag = "Drawdown",
      category = GlossaryCategory.RISIKO_DAN_BOT,
      definition = "Penurunan nilai portofolio dari titik puncak atau modal awal hari ini (dalam persen).",
      analogy = "Seperti kedalaman lubang saat berjalan turun dari puncak bukit sebelum naik lagi.",
      appUsage = "BotRiskEvaluator menghentikan entry baru otomatis saat rugi harian mencapai batas (default -3,5%).",
      exampleNumber = "Modal awal hari Rp 10.000.000, rugi gabungan -Rp 360.000 → drawdown 3,6% (entry diblokir).",
      aliases = listOf("rugi harian", "max drawdown", "circuit breaker"),
    ),
    GlossaryEntry(
      id = "slot_budget",
      term = "Slot & Cadangan Kas 10%",
      shortTag = "Slot",
      category = GlossaryCategory.RISIKO_DAN_BOT,
      definition = "Pembagian modal ke beberapa pasangan koin sekaligus dengan menyisakan 10% kas sebagai penyangga fee/slippage.",
      analogy = "Tidak menaruh semua telur dalam satu keranjang dan selalu menyimpan uang bensin cadangan.",
      appUsage = "Batas keras global 7 slot; rekomendasi konservatif: Indodax 2 slot, Binance/HTX 5 slot.",
      exampleNumber = "Kas Rp 10.000.000 → dana pakai 90% = Rp 9.000.000; jika 3 slot, maks Rp 3.000.000/slot.",
      aliases = listOf("alokasi modal", "ammo guard", "multi slot"),
    ),
  )

  fun filter(query: String, category: GlossaryCategory): List<GlossaryEntry> {
    val q = query.trim().lowercase()
    return entries.filter { entry ->
      val catMatch = category == GlossaryCategory.ALL || entry.category == category
      if (!catMatch) return@filter false
      if (q.isEmpty()) return@filter true
      entry.term.lowercase().contains(q) ||
        entry.shortTag.lowercase().contains(q) ||
        entry.definition.lowercase().contains(q) ||
        entry.analogy.lowercase().contains(q) ||
        entry.aliases.any { it.lowercase().contains(q) }
    }
  }

  fun findByShortTag(tag: String): GlossaryEntry? {
    val norm = tag.trim().lowercase()
    return entries.firstOrNull {
      it.id.equals(norm, ignoreCase = true) ||
        it.shortTag.equals(norm, ignoreCase = true) ||
        it.term.lowercase().contains(norm) ||
        it.aliases.any { a -> a.equals(norm, ignoreCase = true) }
    }
  }
}
