# DECISIONS

## WP-S7 — Audit 5 temuan baru (Gate 1, read-only)

### 1. Backtest SO diisi di harga `low` — CONFIRMED BUG
- `BacktestSimulator.kt:137-155`: pemicu memakai `bar.low` (`:139`) dan fill/avg/lastEntry memakai `bar.low` (`:149,153`).
- Dampak: hasil optimistis bila gap down; seolah dapat harga terbaik candle.
- Fix minimal: `triggerPrice = lastEntry*(1-drop%)`; jika `bar.low <= triggerPrice`, `fillPrice = min(bar.open, triggerPrice)` lalu pakai `fillPrice` untuk avg/lastEntry.

### 2. Candle cap 120 untuk EMA200 — PARTIAL
- Cap masih ada: `LiveExchangeDataSource.kt:828,851` (`coerceIn(30,120)`).
- Jalur long-term utama sudah meminta 250: `LiveExchangeDataSource.kt:156-161` (Binance), `:196-201` (HTX).
- Jalur yang terdampak: `fetchMultiTimeframeCandles`/backtest (`QuantPulseRepository.kt:63-70`, default `limit=120`).
- Fix minimal: naikkan cap ke 300 di jalur yang membutuhkan EMA200 dan minta `limit=300` untuk backtest; jangan ubah cap untuk pemakaian 60/64 jika tidak perlu.

### 3. Paritas gerbang biaya Live vs Paper — CONFIRMED BUG (single pair)
- Live: `QuantPulseViewModel.kt:5727-5737`; `passesNetFloor = true` bila `!autoAltcoinMode`.
- `validateEntryNetUpside` dipanggil di paper: `PaperTradingBotEngine.kt:645`; Live hanya memanggil `passesDynamicNetProfitFloor` di mode auto (`:5729`).
- Fix minimal: selalu panggil `passesDynamicNetProfitFloor` (yang memanggil `validateEntryNetUpside`) untuk Live, hapus `else true`.

### 4. Guardrail makro simulasi vs live — CONFIRMED BEDA KRITERIA
- Live menambah `counterMacro` berbasis H4/D1 downtrend: `QuantPulseViewModel.kt:5697-5700`, dipakai `:5744`.
- Paper memakai `BearishEntryGate`/regime hard + konfirmasi (`PaperTradingBotEngine.kt:538-600`), tanpa syarat H4/D1 yang sama.
- Fix minimal: jadikan `BearishEntryGate` satu-satunya gerbang; hapus `counterMacro` atau masukkan H4/D1 ke gate agar kedua jalur setara.

### 5. Repaint & tabel akurasi — PARTIAL
- Regresi memakai `currentRegime` hari ini untuk semua bar historis: `QuantIndicatorEngine.kt:2829-2835` (selection bias/repaint).
- Loop berhenti di `n-2` (`:2806`), jadi trigger historis tidak memakai candle terakhir; tetapi `currentRegime` berasal dari analisis live yang bisa memuat forming candle.
- Ambang "Tervalidasi" terlalu lemah: `total >= 2 && winRate >= 50 && avgNet > 0` (`:2914-2924`).
- Fix minimal: hitung regime per bar historis, pakai hanya closed candles, naikkan syarat (mis. ≥20 trade + Wilson lower bound/Expectancy), dan label `Tervalidasi` hanya untuk sampel memadai.

### Blast radius & tes
Backtest simulator, Live candle fetch, Live entry gate, macro gate, accuracy table. Tidak menyentuh `NO_LOSS_SELL`, Futures, guard, atau DB. Tes merah direncanakan untuk tiap fix sebelum implementasi.

### Status
Implemented: SO fill `min(open, trigger)`; candle cap 300; Live cost gate selalu aktif; `BearishEntryGate` satu-satunya gerbang makro; accuracy memakai regime bar tertutup dan ambang ≥30 trade. 5 tes merah → hijau; suite **365 Android / 43 Python / lint 0 error**.

## WP-S8 (in progress)
- `MakerFirstOrderRouter.kt`: harga Buy Maker (`bestBid`, `+1 tick` bila spread ≥ 2 tick), Sell Maker (`bestAsk-1 tick` selama ≥ Min Exit), re-peg drift/timeout maks 2x, fallback Taker hanya bila `bestBid >= minExitTaker`, idempotensi 1 pending.
- `postOnlySupported`: Binance true; Indodax/HTX false (parameter resmi belum terverifikasi).
- `TradeOnlySecurityGuard`: `CANCEL_SPOT_ORDER` + method/path lock; `DELETE` hanya `/api/v3/order`; HTX cancel POST; Indodax `cancelOrder`/`cancelByClientOrderId` hanya untuk aksi cancel.
- Belum: maker/taker fee profile di `MultiExchangeCostGuard`/`profit_guard_executor`, integrasi eksekusi live.

## WP-S8b — Maker/taker SSOT & PendingOrder partial-fill

- **SSOT biaya.** Android: `ExchangeCostSchedule` menyimpan `makerBuyFeeRate`/`makerSellFeeRate` + `forExecution(isMaker)`; semua matematika BEP/Min-Exit memakai `effectiveBuyCostRate`/`effectiveSellCostRate`, jadi satu rumus melayani maker maupun taker. Python: `ExchangeCostSpec.execution_rates(is_maker)` mengembalikan biaya total (fee+pajak) per profil; `exact_long_bep_for(..., is_maker)` dan `compute_exact_bep_and_min_exit_decimal(..., is_maker)` memakai helper yang sama.
- **Angka Indodax PRO IDR.** Maker = 0.1111% beli, 0.3211% jual (termasuk PPh 0.21%); taker = 0.2111% / 0.4211%. Fixture bersama `maker_taker_parity.json` diuji di Android dan Python (BEP maker 1.004.335,922648; taker 1.006.348,734521; Min-Exit maker 1.013.382,980639; taker 1.015.413,923922).
- **Flag `isMaker`.** Hanya Binance yang membuktikan maker dari `fills[].isMaker` (semua fill harus maker). Flag hilang/campuran atau bursa lain (Indodax/HTX) = `false`/taker, konservatif untuk biaya.
- **Partial fill.** `PendingOrderReconciler.recordPartialFill` kumulatif per `clientOrderId`: laporan sama/stale = no-op, qty lebih kecil tidak menurunkan state, id tak dikenal diabaikan (tidak membuat entri kedua). `markPending` tetap mengganti entri dengan id sama. `MakerOrderState.clientOrderId` menjadi identitas yang sama dengan `PendingOrder`.
- **Persistensi.** `isMaker`, `filledCoinQty`, `filledQuoteAmount` ikut di-encode/decode DataStore; field lama tanpa kunci ini default aman.
- **Tidak diaktifkan.** Live post-only tetap mati; `postOnlySupported` Indodax/HTX tetap `false`. Tidak ada perubahan pada `NO_LOSS_SELL`, guard keamanan, atau DB produksi.
- **Verifikasi.** Merah dulu: Android 5/6 gagal, Python 2 gagal. Hijau: Android 383/0, lint 0 error, Python 48 passed (JDK 21 untuk Robolectric SDK 36).

## WP-S2e — Sapu bersih sisa Futures/short

- **Prinsip.** Aplikasi 100% Spot-only: tidak ada eksekusi SHORT, tidak ada teks/glosarium/DTO/flag Futures. Denylist `TradeOnlySecurityGuard`, guard backend `market_type != "SPOT"`/`leverage > 1`, filter `isLeveragedToken`, dan istilah `ShortTimeframe`/`ShortTermMomentum`/`shortTag`/`shortNumberLabel`/`shortfallSlots`/`shortBody`/`futureSetup`/`hasFunding` tidak disentuh.
- **Cost Guard.** `MultiExchangeCostGuard` kini long-only: helper cover/Short BEP dihapus, `validateEntryNetUpside`, `computeNetReturnPct`, dan `evaluateExitPermission` tidak lagi menerima `isShort`/`bestAskPrice`; keputusan keluar selalu memakai Best Bid.
- **Engine/Backtest/Recovery.** `BacktestSimulator` kehilangan `activeFutures`, leverage semu, cabang likuidasi dan short; `PaperTradingBotEngine`/`PositionRecoveryManager`/`PerAssetDirectionAnalyzer` hanya menangani posisi Spot long; `RawLiquidityEvaluation.isShortEntryAuthorized` dan `MakerOrderState`-style flag short dihapus.
- **I-7 (satu titik migrasi).** `SettingsDataStore.decodePositions` mengabaikan record lama `side == "SHORT"` dengan komentar eksplisit; posisi Spot `LONG` tetap utuh dan tidak ada penjualan otomatis.
- **UI/Glosarium.** Label "Spot & Futures", entri OI/Funding dan Hard-SL Futures, cabang teks "Mode Scalping Futures", serta DTO `SpotUiPolicy(isFutures)` dihapus/diubah menjadi Spot-only.
- **Red-first.** Tes regresi baru `SpotOnlyFuturesPurgeTest` (scan sumber + glosarium) gagal 2/2 sebelum pembersihan. Hijau: Android 384/0, lint 0 error, Python 48 passed; grep audit #1 tersisa hanya tes backend yang memverifikasi penghapusan `evaluate_short_sell_on_rally`.

## WP-S8c — Maker-first live wiring (Gate 1–7)

- **Cancel nyata.** `LiveSpotTradingClient.cancelSpotOrder()` memakai `CANCEL_SPOT_ORDER` + method/path lock: Binance `DELETE /api/v3/order` (`origClientOrderId`), HTX `POST /v1/order/orders/{id}/submitcancel` lalu baca detail read-only, Indodax `/tapi` `cancelOrder`/`cancelByClientOrderId`. Tidak ada retry lintas host; error/JSON ambigu = `UNCERTAIN` (fail-closed), bukan `CANCELED`.
- **Satu order aktif.** `PendingOrderReconciler.markPending` menolak entri aktif kedua untuk `exchange+pair+side` yang sama. `applyCancelConfirmed` mencatat fill kumulatif lebih dulu lalu menandai entri terminal; `applyRePeg` = cancel-confirmed + mark id baru secara atomik.
- **Planner murni.** `MakerExecutionCoordinator` mengembalikan `Keep`/`CancelThenRePeg`/`CancelThenTaker`/`Abort`; `CancelThenRePeg` wajib membawa `clientOrderId` baru, taker hanya bila `bestBid >= minExitTaker`, dan re-peg maksimum 2×.
- **Post-only.** `MakerFirstOrderRouter.postOnlyParams` mengirim `timeInForce=GTX` hanya untuk Binance; Indodax/HTX kosong (limit biasa) karena parameternya belum terverifikasi.
- **Feature flag.** `MakerFirstLiveGate.ENABLED = false`; belum ada limit-order placement live, jadi loop maker tetap gelap. Yang aktif: cancel manual dari tombol “Batalkan Order Tertunda”, dengan pending yang belum terkonfirmasi tetap aktif.
- **Verifikasi.** Merah dulu: 20 tes, 12 gagal. Hijau: Android 399/0, lint 0 error, Python 48 passed; hash DB produksi identik.

## WP-S8d — Limit placement & post-only gate

- **Payload limit.** `placeLimitSpotOrder()` di `LiveSpotTradingClient`: Binance `type=LIMIT` dengan `timeInForce=GTX` hanya bila `postOnly=true` (selain itu `GTC`) dan `newClientOrderId` eksplisit; Indodax `order_type=limit` + `price`; HTX `buy-limit`/`sell-limit`. Semua lewat `TradeOnlySecurityGuard` dengan method/path lock.
- **Post-only per bursa.** Hanya Binance yang mengirim post-only. Indodax/HTX **UNVERIFIED** (tidak ada referensi parameter resmi di repo), sehingga `postOnlySupported=false` dan `postOnly=true` diabaikan menjadi limit biasa.
- **Reject terstruktur.** Binance `-2010` / “would immediately match” / `ORDER_WOULD_TAKE` saat post-only dikembalikan sebagai `POST_ONLY_REJECTED`; tidak ada fallback market. `MakerExecutionCoordinator.decideAfterPostOnlyReject()` meneruskan quote terbaru ke planner yang sama (re-peg id baru / taker hanya bila `bestBid >= minExitTaker`).
- **Urutan durabel.** `LiveLimitOrderSubmitter.submit()` mengunci `PendingOrder` (`exchange+pair+side`) dan memanggil `persist` sebelum `place`; persist gagal = order tidak dikirim. Reject post-only menandai pending terminal (tidak ada order aktif).
- **Gate & darurat.** `MakerFirstLiveGate.ENABLED=false`; `placementMode()` mengembalikan `MARKET` selama flag mati dan **selalu** `MARKET` untuk jalur darurat. Tidak ada call-site `placeLimitSpotOrder` di `QuantPulseViewModel` saat ini (dijaga tes).
- **Verifikasi.** Merah dulu: 17 tes, 10 gagal. Hijau: Android 411/0, lint 0 error, Python 48 passed; hash DB produksi identik.

## WP-S8e — Wiring limit order ke jalur non-darurat

- **Seam tunggal.** `LiveMakerOrderExecutor.execute(...)` memutuskan `UseMarket` / `Submitted` / `Blocked`; parameter `gateEnabled` default `MakerFirstLiveGate.ENABLED` sehingga tes bisa meng-override tanpa mengubah flag global.
- **Gate & darurat.** Flag `false` = selalu `MARKET`. Jalur darurat (`emergencySellAllLivePositions`, `confirmEmergencyForceClose`) tidak pernah memanggil seam, bahkan bila gate di-override `true`.
- **5 call-site non-darurat** di `QuantPulseViewModel`: BUY entry otomatis, BUY manual, BUY SO 2–4, SELL exit Cost Guard, SELL exit otomatis. Hanya saat gate aktif: BUY memakai `buyMakerPrice` + wajib lolos `passesDynamicNetProfitFloor`; SELL wajib `>= minProfitableExit`.
- **Post-only.** Hanya Binance (`GTX`). Indodax/HTX mengabaikan `postOnly` (limit biasa) karena parameter resmi belum terverifikasi. Reject `POST_ONLY_REJECTED` tidak fallback market; `decideAfterPostOnlyReject` merencanakan re-peg id baru atau taker hanya bila `bestBid >= minExitTaker`.
- **Durabilitas.** `LiveLimitOrderSubmitter` mengunci `exchange+pair+side` dan memanggil `persist` sebelum `place`; reject post-only menandai pending terminal.
- **Verifikasi.** Merah dulu: 8 tes executor, 6 gagal. Hijau: Android 419/0, lint 0 error, Python 48 passed; hash DB produksi identik.

## Hardening audit `main @ c219ae9` (3 temuan teratas)

- **Binance cancel finality.** `PENDING_CANCEL` bukan status final: dikembalikan `UNCERTAIN`, hanya `CANCELED`/`EXPIRED` yang membuka lock `PendingOrder`.
- **HTX cancel finality.** `submitcancel ok` saja tidak cukup; detail order harus terbaca dengan `data.state == canceled`. State lain (`filled`, `partial-canceled`, dll.) atau detail gagal dibaca = `UNCERTAIN`, pending dipertahankan agar fill tidak hilang.
- **Quantisasi limit order.** Binance memakai `LOT_SIZE.stepSize`, `PRICE_FILTER.tickSize` (BUY floor, SELL ceiling), `minQty`, dan `minNotional`; exchangeInfo gagal dibaca = tolak. HTX memakai `amount-precision`/`value-precision`, `min-order-amt`, `min-order-value`; symbol rules gagal dibaca = tolak (caller market tetap memakai fallback default lama).
- **Verifikasi.** Merah dulu: 5 tes gagal. Hijau: Android 424/0, lint 0 error, Python 48 passed; hash DB produksi identik.

## Audit total `main @ 07dc195` (3 temuan berikutnya)

- **Rekonsiliasi partial fill.** `CANCELED`/`EXPIRED`/`REJECTED` hanya `NOT_FOUND` bila executed qty & quote qty terbukti 0. Bila ada fill (atau field tidak terbaca) → adopsi eksekusi atau `UNCERTAIN`, sehingga koin tetap masuk `NO_LOSS_SELL`.
- **Scanner anti-micin.** `BulkMarketPairQuote.metadata` membawa status Spot; `SpotPairEligibility` menolak status selain `TRADING`/`ONLINE`, `isSpotTradingAllowed=false`, dan tag `MONITORING`/`SEED`. Sumber data Binance (`exchangeInfo`), HTX (`/v1/common/symbols`), Indodax (`/api/pairs`) gagal dibaca = universe kosong (fail-closed). Prioritas blue-chip memakai `ESTABLISHED_LARGE_CAPS` (bonus ranking) sementara eksklusi radar tetap `MEGA_CAP_BASES = BTC/ETH`.
- **Mutex & visibilitas.** Konflik `markPending` menulis log `PENDING_ORDER_LOCK`; jalur maker menerima `persist` dari call-site sehingga hanya yang belum memegang lock yang membungkus `botMutationMutex`; `confirmLiveStop` melakukan cancel bursa di luar lock lalu menerapkan hasil via `PendingOrderReconciler.applyCancelResults`.
- **Verifikasi.** Merah dulu: reconcile 2 gagal, lock/cancel-results 2 gagal, scanner 3 gagal. Hijau: Android 431/0, lint 0 error, Python 48 passed; hash DB produksi identik.

## WP-S8f — Vico Live Terminal (RSI, axis, 360dp)

- **Akar RSI berbeda.** Chip ringkasan memakai `momentumIndicators` (sumber/timeframe lain), sedangkan garis Vico memakai `chartPoints`. Satu sumber sekarang: `buildVicoMomentumSummary(visiblePoints)`; RSI, MACD Hist, dan Bollinger %B semuanya dari candle terakhir yang sama.
- **Akar sumbu X berhenti di 04.** `visiblePoints` tidak diurutkan/dibersihkan. `orderedVisiblePoints` memakai `sanitizeChartPoints` (urut naik + de-duplikasi timestamp) lalu `takeLast(48)`, sehingga label terakhir = candle terbaru.
- **Format sumbu.** `formatRsiAxisTick` membulatkan ke bilangan bulat; RSI memakai range tetap 0–100, garis referensi 70/50/30, dan legend OB/OS. Chart mendapat padding kanan; chip pair mendapat spacer 12dp.
- **Verifikasi.** Merah dulu: `VicoTerminalDataTest` 3/3 gagal. Hijau: Android 434/0, lint 0 error, Python 48 passed; hash DB produksi identik. Install APK ke device belum bisa (adb tanpa device).

## WP-S8g — Fee Round-Trip & hierarki badge header

- **Tidak menduplikasi Fee.** Kartu `Fee Round-Trip` dihapus dari Vico; tab Analisa sudah menampilkan round-trip dari `feeProfile` yang sama di `dropdown_fee_card` (`AnalysisProgressiveCards.kt:2191`). Slot ke-4 Vico diisi `Trend MA` (`buildVicoMarketMetric(orderedVisiblePoints)`) agar area grafik murni metrik pasar.
- **Hierarki header.** `HeaderBadgePolicy` memetakan mode (`LIVE ASLI · AKTIF`/`LIVE ASLI`/`SIMULASI AKTIF`/`SIMULASI`) sebagai badge utama dengan border tegas; engine (`Lokal HP`/`Cloud`) dan koneksi/latency menjadi teks sekunder 9,5sp.
- **Verifikasi.** Merah dulu: 4/7 tes gagal (`HeaderBadgePolicyTest` + metrik Vico). Hijau: Android 438/0, lint 0 error, Python 48 passed; hash DB produksi identik.

## Audit grafik total & fix Vico viewport

- **Akar RSI 36.9 vs garis ~48–50.** Kartu ringkasan membaca candle `lastIndex`, tetapi `VicoScrollState` default memulai viewport di indeks 0, sehingga tepi kanan grafik menampilkan candle lama. Bukan cache/API basi.
- **Akar sumbu X 08:45–10:30/13:15.** 48 candle M15 = 12 jam. Bila candle terakhir 20:45 WIB, candle pertama 08:45 WIB; sumbu berhenti lebih awal karena viewport hanya menampilkan bagian awal jendela (scroll di indeks 0), bukan karena data berakhir di sana.
- **Fix.** `vicoViewport().startAtLatest = true` → `initialScroll = Scroll.Absolute.End` untuk Candle/Volume/RSI/MACD; `orderedVisiblePoints` tetap satu sumber untuk seri dan kartu; `formatOscillatorAxisTick` mencetak `0` (bukan `0.0000`) dan meng-compact nilai besar; label sumbu 9sp + padding kanan; spacer chip pair.
- **Audit komponen lain.** `PriceEmaChart` (sanitize + slice), `PnlDetailAndChartCard` (equity curve kronologis + guard ≥2), `LiveBotTradingTerminal` (guard <2). Tidak ada temuan tersisa.
- **Verifikasi.** Merah dulu: 2 tes viewport/format gagal. Hijau: Android 440/0, lint 0 error, Python 48 passed; hash DB produksi identik.











## NoLossHealthMetrics (Analisa)
- SSOT murni: `data/bot/NoLossHealthMetrics.kt`; dihitung sekali di `enrichStateWithRiskAndSlots` dan dibaca UI dari `uiState.noLossHealthMetrics` (tanpa rekalukulasi di Composable).
- Isi: floating drawdown bersih (fee+pajak jual), avg/max holding (+warning >72 jam), cadangan SO2-4 dari `CapitalPlan`, `nextSoAmount`, status `Siap SO`/`Kas Kurang`, progress tranche.
- UI: kartu “Kesehatan NO_LOSS_SELL” tepat di bawah ringkasan PnL, `FlowRow` + `softWrap`.
- Tes: 5 skenario (empty finite, profit, loss termasuk pajak Indodax, holding history/warning, SO reserve/kas kurang). Suite **370 Android**, lint 0 error.

## WP1 [P0] — Akurasi ledger sinyal (`SignalLedgerEvaluator`, `SignalLedgerDatabaseHelper`, `QuantPulseRepository`)
- **Fill-first & candle ambigu.** `evaluatePendingEntries` hanya mengevaluasi `WIN`/`LOSS` setelah `entryPrice` tersentuh (`bar.low <= entryPrice` atau `livePrice <= entryPrice`). Pada candle pengisian: `SL` dan `TP` pada candle yang sama = `LOSS`; `TP` hanya dihitung `WIN` jika pasti terjadi setelah fill (`bar.open <= entryPrice || bar.close >= netTpPrice`), selain itu tetap `PENDING` dengan `filledAtMillis` terisi.
- **Persistensi `filled_at` & migrasi v2→v3.** `DB_VERSION = 3` menambah kolom `filled_at INTEGER` dan `is_legacy INTEGER NOT NULL DEFAULT 0`. Migrasi menjaga seluruh baris lama (tanpa `DROP`/`DELETE`), menandainya `is_legacy = 1` + `resolved_reason = 'LEGACY_PRE_V3'` (idempoten). `evaluatePendingSignals` menyimpan `filled_at` meskipun `status` masih `PENDING`, dan menulis SQL `NULL` untuk `realized_net_pct` saat `null` (sebelumnya `?: 0.0`).
- **Expired & avg net.** Order tak terisi yang kedaluwarsa → `EXPIRED`, `realized_net_pct = NULL` (tidak masuk pembilang/penyebut avg net). Order terisi yang kedaluwarsa (rugi/untung) memiliki `realized_net_pct` non-null dan ikut masuk perhitungan `avgNetProfitPct` di `mergeAccuracyWithLiveLedger`.
- **Anti-potong `limit = 40`.** Ditambahkan `getAllForAccuracy(exchange, pair)` tanpa `LIMIT` dan dengan `is_legacy = 0`. `QuantPulseRepository.syncSignalLedgerAudit` memakai `getHistory(..., limit = 40)` khusus `recentSignalHistory` (UI) dan `getAllForAccuracy(...)` untuk statistik akurasi.
- **Test lama mengunci bug (disetujui & diperbarui di giliran WP2).** `QuantPulseUnitTest.kt:4182` diperbarui menambahkan `filledAtMillis = 1_765_000_030_000L` sehingga tetap menguji pengabaian candle `NaN` secara patuh pada aturan fill-first WP1.
- **Verifikasi.** Merah dulu: `Wp1SignalLedgerTest` 7/7 gagal. Hijau: `Wp1SignalLedgerTest` 7/7 lulus; pasca-perbaikan `:4182` suite penuh **503/503 lulus, 0 gagal**; Lint 0 error / 55 warning.

## WP2 [P0] — Ambang akurasi K3 (`QuantIndicatorEngine`, `SignalLedgerDatabaseHelper`)
- **SSOT ambang K3.** Diekstrak `internal const val MIN_STRATEGY_ACCURACY_SAMPLES = 30` di `QuantIndicatorEngine.kt:65`, dipakai `isStrategyAccuracyEligible` (`>= 30`, win-rate `>= 50%`, avg net `> 0`).
- **Hapus batas lama `totalTrades >= 2`.** `SignalLedgerEvaluator.mergeAccuracyWithLiveLedger` kini memakai `isStrategyAccuracyEligible(totalTrades, winRate, avgNet)` sebagai satu-satunya aturan kelayakan.
- **Badge dibedakan tegas.** `buildPrimaryAccuracyBadge` memakai `isStrategyAccuracyEligible` dan membedakan:
  - `< 30` sampel → `Akurasi: Sampel Kurang (... · n/30 · Avg ...) — RISIKO TINGGI (TAHAN)` (tidak menampilkan `% Win-Rate` yang menyesatkan);
  - `>= 30` sampel tapi gagal K3 → `Akurasi: Performa Buruk (...% Win-Rate | ... | Avg ...) · RISIKO TINGGI (TAHAN)`;
  - `>= 30` sampel lolos K3 → `Akurasi: ...% Win-Rate | ... | Avg ... · LAYAK`.
- **Verifikasi.** Merah dulu: `Wp2AccuracyThresholdTest` 2/3 gagal (2 sampel masih lolos & badge >= 30 gagal belum bertulis `Performa Buruk`). Hijau: `Wp2AccuracyThresholdTest` 3/3 lulus; suite penuh **503/503 lulus, 0 gagal**; Lint **0 error / 55 warning**.

## WP3 [P0] — Data fail-closed K5 (`QuantModels`, `QuantIndicatorEngine`, `MarketStructureAnalyzer`, `LiveExchangeDataSource`)
- **Butir 1 (`computeLongTermTrend`).** `LongTermTrend.isDataAvailable: Boolean = true`. Data kosong mengembalikan `isDataAvailable = false`, `isAboveEma200 = false`, `isGoldenCross = false`, `adx14 = 0.0`, `ema50/ema200/support/resistance = 0.0`; `buildMarketAnalysis` memberi `macroScore = 0.0` saat `!selectedMacro.isDataAvailable`.
- **Butir 2 (`calculateAdx14`).** Semua fallback `18.0` pada data pendek/kosong/non-finite diganti `0.0` (fail-closed).
- **Butir 3 (`LiveExchangeDataSource`).** Fallback `.ifEmpty { c1h }` untuk `H4`/`D1` dihapus di Binance, HTX, dan Indodax via `buildMacroCandlesMap`; `ExchangeCandleBundle.unavailableMacroTimeframes` menandai TF makro yang kosong secara eksplisit.
- **Butir 4 (`synchronizeCandlesWithLivePriceValidated`).** Rasio `livePrice / last.close` di luar `0.35..3.0` (atau harga/close non-finite/`<= 0`) tidak lagi menskala ulang riwayat; mengembalikan `isDataValid = false` + `invalidReasonId`. `MarketAnalysisState.isDataValid`/`dataInvalidReasonId` diteruskan ke `evaluateStrategySignal` yang menahan entry (fail-closed) dengan alasan terbaca (dan juga memeriksa rasio `M5`/`M15` secara langsung).
- **Butir 5 (candle tertutup).** Ditambahkan `durationSec` pada `ShortTimeframe` & `MacroTimeframe`. Jika `last.timestampSec + timeframeDurationSec <= nowSec`, `synchronizeCandlesWithLivePriceValidated` tidak menimpa candle tertutup dan `MarketStructureAnalyzer.closedSlice` tidak membuangnya sebagai "forming".
- **Fixture test lama mengunci rescaling bug (disetujui & diperbarui di giliran WP4).** `QuantPulseUnitTest.kt:1536-1550` diskalakan ke kisaran realistis (~101.0 vs `livePrice = 100.9`, rasio ~1.0x) tanpa melemahkan guard fail-closed WP3; lulus di suite penuh 512/512.
- **Verifikasi.** Merah dulu: `Wp3DataFailClosedTest` 4/5 gagal (`:49`, `:84`, `:115`, `:175`). Hijau: `Wp3DataFailClosedTest` 5/5 lulus; pasca-perbaikan fixture suite penuh **512/512 lulus, 0 gagal**; Lint **0 error / 55 warning**.

## WP4 [P0] — Keputusan bot lepas dari pilihan UI (K1) (`QuantPulseRepository`, `QuantPulseViewModel`)
- **Konstanta K1 tunggal (SSOT).** `val BOT_MACRO_TIMEFRAME: MacroTimeframe = MacroTimeframe.D1` di `QuantPulseRepository.kt:43`.
- **Helper murni tanpa I/O ledger.** Ditambahkan `recomputeAnalysisPure(...)` dan `botAnalysisFor(...)` di `QuantPulseRepository.kt:211-259` (nol panggilan `syncSignalLedgerAudit` / SQLite, mempertahankan field audit ledger untuk pair yang sama agar badge UI tidak berkedip).
- **Ledger selalu K1.** `fetchLiveCandlesAndAnalyze` (`QuantPulseRepository.kt:88-124`) dan `recomputeWithUpdatedBundle` (`:261-297`) selalu menjalankan `syncSignalLedgerAudit` terhadap analisa `BOT_MACRO_TIMEFRAME` (`D1`), sementara hasil tampilan UI tetap membawa `macroTf` pilihan user.
- **Decoupling seluruh jalur bot + hapus SQLite I/O dari `_uiState.update`/`botMutationMutex`.**
  - `ensureBotMacroAnalysis(...)` ditambahkan di `QuantPulseViewModel.kt:7137-7151` dan ditegakkan pada `fetchFullMarketAnalysis` (siklus bot & advisory), `runBotCycleForBundle` (paper & live), `executeLiveSafetyOrderIfEligible` (safety order SO2–4), `buildDiagnosticFor`, dan `buildBotAdvisoryFor`.
  - `evaluateBackgroundBotPairsIfNeeded` (`:5778`) dan `refreshBotAdvisoryAnalysisIfNeeded` (`:3443`) memanggil `macroTf = BOT_MACRO_TIMEFRAME`.
  - `selectMacroTimeframe`, `persistUpdatedSettingsAndRecompute` (dalam `botMutationMutex`), `updateManualRrRatio`, `applySyncedFeeSchedules` (dalam `botMutationMutex`), `selectBotChartTimeframe`, `applyLiveTicker` (dalam `_uiState.update`), dan `applyBotMonitorLiveTicker` (dalam `_uiState.update`) tidak lagi memanggil `recomputeWithUpdatedBundle` maupun membocorkan `selectedMacroTf` UI ke bot.
- **Catatan batas.** `syncVpsStateOnce` (`:1774`) tetap mengirim `selectedMacroTf` ke query tampilan `/api/state` VPS; `computeCustomSellPlan` (`QuantPulseRepository.kt:363`) tetap untuk kalkulator interaktif UI.
- **Verifikasi.** Merah dulu: `Wp4BotMacroDecouplingTest` 3/4 gagal (`:172`, `:280`, `:347`). Hijau: `Wp4BotMacroDecouplingTest` 4/4 lulus; suite penuh **512/512 lulus, 0 gagal** (86 XML); Lint **0 error / 55 warning**.

## WP5 [P0] — Cooldown setelah jual (live dan paper) (`QuantModels`, `SettingsDataStore`, `PaperTradingBotEngine`, `QuantPulseViewModel`)
- **Persisten lintas restart (tanpa `ConcurrentHashMap`).** `pairExitCooldownUntilMillis` dihapus dari `PaperTradingBotEngine`. Ditambahkan `exitCooldownUntilByPair` dan `lastExitClosedCandleTsByPair` di `BotState` (`QuantModels.kt:1389-1392`), dipersist ke DataStore via `BOT_EXIT_COOLDOWN_UNTIL_JSON` dan `BOT_LAST_EXIT_CANDLE_TS_JSON` (`SettingsDataStore.kt:153-154`, `:368-369`, `:504-505`, `:1140-1161`).
- **SSOT murni `isPairInExitCooldown` (nol I/O).** `BotState.isPairInExitCooldown(...)` (`QuantModels.kt:1397-1429`) memeriksa (1) `exitCooldownUntilByPair`, (2) `lastExitClosedCandleTsByPair` agar satu closed candle yang sama tidak memicu entry dua kali walau timer 60s profit sudah lewat, dan (3) fallback `closedTrades` (`!isPartialSell`) untuk state lama pra-WP5. Cooldown `LIVE` dan `PAPER` terisolasi per kunci `exchange|PAIR|LIVE/PAPER`.
- **Semua jalur entry baru terproteksi; SO2–SO4 dan exit tidak terblokir.**
  - Paper: `evaluateBotWithRealMarket` memeriksa `isPairInExitCooldown` baik pada entry normal maupun fill FVG tertunda (`PaperTradingBotEngine.kt:523-536`, `:638-650`, `:861-883`).
  - Live: `evaluateLiveSpotBotCycle` memeriksa `isPairInExitCooldown` sebelum entry BUY baru (`QuantPulseViewModel.kt:6352-6367`).
  - Jual penuh (`closePositionInternal` & `recordLiveSellExecution` saat `isFullSell`) mencatat cooldown + `exitClosedCandleTsSec` (fallback bucket candle tertutup bila candle mentah tak tersedia).
  - Jual parsial (`!isFullSell`) tidak mengaktifkan cooldown entry baru; posisi tetap terbuka (`alreadyOpen` mencegah entry ganda) dan SO2–SO4 maupun exit (`NO_LOSS_SELL` / TP trailing / emergency) tetap berjalan bebas.
  - Reset simulasi (`updateVirtualWalletBalances(..., resetAllSimulation = true)`) hanya menghapus cooldown `PAPER` via `clearingPaperExitCooldowns()` dan menjaga cooldown `LIVE`.
- **Verifikasi.** Merah dulu: `Wp5ExitCooldownTest` 3/3 gagal (`:107`, `:219`, `:302`). Hijau: `Wp5ExitCooldownTest` 3/3 lulus; suite penuh **515/515 lulus, 0 gagal** (87 XML); Lint **0 error / 55 warning**.

## WP6 [P1] — Konfirmasi bearish hanya dari candle tertutup (`MarketStructureAnalyzer`, `BearishEntryGate`, `QuantIndicatorEngine`, `PaperTradingBotEngine`, `QuantPulseViewModel`)
- **Keputusan PM disetujui (4/4):**
  1. Pemisahan K2 vs K4 tegas: K2 = `smcClosed.isCapitulationSweepSetup` (tanpa `activeFvg`); K4 = `smcClosed.activeFvg?.isValid == true` + `rr >= 1.5` & `net >= 1.10%`.
  2. K2 murni memakai `smcClosed.isCapitulationSweepSetup` tanpa angka toleransi baru (sesuai K4).
  3. Target `resistancePrice` di K4 memakai candle tertutup di `resolvedTimeframe` yang sama (`lastSwingHigh?.price` bila `> entryPrice`, atau `maxOf { it.high }` window 30 candle tertutup TF tersebut); `entryPrice = smcClosed.evaluatedClosePrice`. Tidak lagi memakai `analysis.price` live maupun `nearestResistance` 1H.
  4. K4 memakai `smcClosed.activeFvg?.isValid == true`.
- **Perubahan utama:**
  - `MarketStructureAnalyzer.analyze(...)`: parameter opsional `timeframeDurationSec` & `nowSec` diteruskan ke `closedSlice(...)` (guard WP3).
  - `QuantIndicatorEngine.kt`: meneruskan `ShortTimeframe.M15.durationSec` & `nowSec` ke `MarketStructureAnalyzer.analyze(...)`; `detectBullishRsiDivergence` memakai `closedSlice` (bukan `dropLast(1)` paksa); `hasBullishReversalConfirmation` menghitung RSI & arah `M15`/`M60` dari candle tertutup (`computeShortTermMomentum` pada `closedM15`/`closedM60`) dan tidak lagi membaca snapshot `analysis.shortTerm`.
  - `BearishEntryGate.kt`: ditambahkan `ResolvedEntryCandles` + `resolveEntryCandlesWithTimeframe(...)`; `evaluate(...)` memotong `evalCandles` via `closedSlice`, menghitung `smcClosed`, `ema50`/`ema200`/`atr14`, K1–K4, `entryPrice`, dan `resistancePrice` strictly dari candle tertutup TF yang sama.
  - 4 call site diperbarui meneruskan `resolvedTimeframe` & `nowSec`: `PaperTradingBotEngine.kt` (`:676`, `:951`) dan `QuantPulseViewModel.kt` (`:4135`, `:6380`).
- **Verifikasi.** Merah dulu: `Wp6BearishClosedCandleTest` 5/5 gagal (`:252`, `:304`, `:351`, `:380`, `:425`). Hijau: `Wp6BearishClosedCandleTest` **6/6 lulus** (+ test guard WP3 pada `analyze()`); suite penuh **521/521 lulus, 0 gagal** (88 XML); Lint **0 error / 55 warning**.

## WP7 [P1] — Indikator entry tanpa repaint (`QuantIndicatorEngine`, `RawLiquidityEngine`, `PaperTradingBotEngine`, `QuantPulseViewModel`)
- **Snapshot khusus candle tertutup.** Ditambahkan `ClosedEntryIndicatorSnapshot` + `buildClosedEntrySnapshot(...)` di `QuantIndicatorEngine.kt`, menghitung `ema9`, `ema21`, `ema50`, `ema200`, `bbLower`, `rsi14`, `nearestSupport`, `atr14`, `volumeSpikeRatio`, arah makro `H4`/`D1`, dan `evaluatedClosePrice` eksklusif dari candle tertutup (`closed5m`, `closed15m`, `closed60m`, `closed4h`, `closed1d`). S1–S4 tidak lagi membaca `analysis.technicalBreakdown`, `analysis.longTerm`, maupun harga live `analysis.price`.
- **Chart UI tetap realtime.** `buildMarketAnalysis`, `chartSeriesByTf`, `technicalBreakdown`, dan live price marker UI tidak diubah.
- **Guard WP3.** Ditambahkan parameter opsional `nowSec: Long = 0L` pada `evaluateStrategySignal`, `computeBotSignalDiagnostic`, dan `RawLiquidityEngine.evaluateClosedCandleMicrostructure` (diteruskan dari `PaperTradingBotEngine.kt:664` dan `QuantPulseViewModel.kt:6377`). Saat `nowSec == 0L`, durasi `0L` menjaga fixture historis tetap membuang candle forming terakhir.
- **Temuan test lama mengunci bug repaint (belum disentuh, menunggu izin PM).** `QuantPulseUnitTest.kt:1588` gagal (`STRATEGI 4 must not trigger on an S3 setup`) karena sebelum WP7, candle berjalan #34 (`volume = 100.0`) menimpa `technicalBreakdown.volumeSpikeRatio` sehingga menutupi spike volume nyata candle tertutup #33 (`volume = 290.0`, rasio ~2.9 >= 2.2) yang secara matematis memenuhi seluruh syarat S3 sekaligus S4 (RSI < 22, wick 1.9 >= 2*body, close 101.2 < EMA200 102.0).
- **Verifikasi.** Merah dulu: `Wp7NoRepaintSignalTest` 3/3 gagal (`:164`, `:164`, `:252`). Hijau: `Wp7NoRepaintSignalTest` **3/3 lulus**. Pasca-izin PM memperbarui volume candle tertutup #33 `QuantPulseUnitTest.kt:1531` (`290.0` → `180.0`, tetap >= 1.2x S3 dan < 2.2x S4): lulus. Lint: **0 error / 55 warning**.

## WP8 [P1] — Volume berarah & bebas forming candle (`QuantIndicatorEngine`, `FullMarketScreener`)
- **Volume candle tertutup tanpa forming candle.** Ditambahkan `DirectionalVolumeSpikeResult`, `closedVolumeCandles(...)`, dan `calculateClosedDirectionalVolumeSpike(...)` di `QuantIndicatorEngine.kt:351-437`. `calculateVolumeSpike` memakai aturan timestamp WP3 (`lastTs + durationSec > nowSec` dibuang sebagai forming candle, sedangkan bar yang sudah tutup tetap utuh termasuk fallback thin-candle `< 0.70` SMA20).
- **Volume berarah di `computeShortTermMomentum`.** Spike volume `>= 1.30x` pada candle merah (`close < open`) memberi `-10.0` (tidak pernah menambah `+10.0` ke skor beli), sementara `+10.0` hanya diberikan bila candle evaluasi hijau (`close > open`) dan skor `>= 0`.
- **Scanner & `FullMarketScreener`.**
  - `evaluateScannerOpportunityFromCandles` menandai candle merah sebagai tidak memenuhi syarat momentum beli (`lowVolumeSpike = momentum.volumeSpike < 1.30 || volResult.isBearishCandle`) dengan `filterNote` `"Vol ...x candle merah (tekanan jual) — tahan beli"`.
  - `FullMarketScreener.evaluateStage2Candidate` membatasi kontribusi `effectiveVolSpike` (15m & 5m) hanya bila candle tertutup evaluasi hijau (`close > open`); candle merah berkontribusi `0.0` pada `rawFormulaScore`, tag `EARLY_PUMP`, strategi `MOMENTUM_IMPULSE`, dan `hasValidEntrySetup`.
- **Verifikasi.** Merah dulu: `Wp8DirectionalVolumeTest` 4/4 gagal (`:90`, `:154`, `:232`, `:278`). Hijau: `Wp8DirectionalVolumeTest` **4/4 lulus**. Suite penuh: **528 passed, 0 failed, 0 errors, 0 skipped** (90 XML). Lint: **0 error / 55 warning**.

## WP9 [P1] — Filter profit bersih fail-closed (`PaperTradingBotEngine`, `FullMarketScreener`, `QuantPulseViewModel`)
- **Hapus fallback optimistik `takeProfitPct`.** `PaperTradingBotEngine.passesDynamicNetProfitFloor` tidak lagi fallback ke `entryPrice * (1 + takeProfitPct / 100)` ketika `resistanceCandles` kosong atau tidak ditemukan resistance di atas entry.
- **Candle tertutup murni.** `passesDynamicNetProfitFloor` menyaring candle berjalan (`timestampSec + durationSec > nowSec`, durasi dari `timeframeDurationSec` atau selisih timestamp berurutan), menolak jika `< 7` candle tertutup (`emptyList()` ikut ditolak fail-closed), dan meneruskan `includeLastCandle = true` ke `FullMarketScreener.findNearestStructuralResistanceAbove` sehingga seluruh struktur tertutup hingga candle tertutup terakhir ikut dicek sementara spike candle berjalan diabaikan.
- **Keputusan kasus puncak tertinggi (ATH / tanpa resistance di atas entry):**
  - Wajib **fail-closed**: membutuhkan minimal **14 candle tertutup** dan `closedAtr14 > 0.0` (dihitung murni dari candle tertutup; jika tidak memenuhi atau `ATR == 0` / non-finite, **ditolak `false`**).
  - Bila valid (`>= 14` closed bars & `closedAtr14 > 0.0`), target proyeksi konservatif memakai **`entryPrice + (1.0 * closedAtr14)`** untuk divalidasi oleh `MultiExchangeCostGuard.validateEntryNetUpside` (wajib menutup round-trip biaya+pajak dan floor `+1.10%`). ATH bervolatilitas rendah tetap ditolak tanpa pernah memakai `takeProfitPct`.
- **Semua jalur pemanggil ViewModel diperbaiki.** `QuantPulseViewModel` menambahkan `resolveClosedResistanceInput(...)` dan mengisi candle resistance nyata pada seluruh 4 pemanggil `passesDynamicNetProfitFloor` (Auto Live Entry cost gate, Auto Live Entry maker, Live SO maker, dan Manual Live Buy maker — menghapus semua `resistanceCandles = emptyList()`).
- **Verifikasi.** Merah dulu: `Wp9DynamicProfitFloorTest` 4/4 gagal (`:32`, `:81`, `:192`, `:232`). Hijau: `Wp9DynamicProfitFloorTest` **4/4 lulus**. Suite penuh: **532 passed, 0 failed, 0 errors, 0 skipped** (91 XML). Lint: **0 error / 55 warning**.

## WP10 [P1] — Paritas Backtest = Strategi Live (`QuantModels`, `LiveExchangeDataSource`, `QuantPulseRepository`, `QuantIndicatorEngine`)
- **Fungsi pemicu murni tunggal.** Diekstrak `evaluateClosedStrategyTrigger(...)` di `QuantIndicatorEngine.kt`, dipakai identik 1:1 oleh `evaluateStrategySignal(...)` (live/paper) dan `simulateLiveParityStrategyBacktest(...)` di dalam `computeRollingStrategyBacktest(...)` pada candle tertutup yang sama.
- **Data `>= 1.000` candle & paging.** `LiveExchangeDataSource.fetchBacktestClosedCandles` melakukan paging mundur per bursa (`Binance` 1000/page, `HTX` hingga 2000, `Indodax` paged `from..to`) saat `QuantPulseRepository.fetchHistoricalCandlesForBacktest(..., limit >= 1000)` dipanggil. `computeRollingStrategyBacktest` memperluas jendela evaluasi default ke `1.000` bar (coerce `50..2.000`).
- **Bebas *look-ahead bias* & eksekusi riil.** Entry terjadi di `open` candle tertutup berikutnya (`i + 1`) ditambah estimasi slippage market (`ExchangeFeeRegistry.estimateExecutionSlippagePct`); hanya candle makro dengan `timestampSec + barStep <= evalCloseSec` yang visible pada bar `i`. Exit mengikuti aturan bot sebenarnya (`NO_LOSS_SELL` +0,80% pure net floor via `MultiExchangeCostGuard` & SO2–4 bobot `20/20/30/30` via `CapitalSplitMath` & `resolveSafetyOrderFillPrice`), dengan pencatatan `stuckPositionsCount` dan `maxDrawdownPct` pada `StrategyAccuracyRow`.
- **Cache per candle tertutup.** `rollingBacktestCache` di-key berdasarkan bursa, pair, rezim, round-trip fee, `evalWindowBars`, serta ukuran & `timestampSec` terakhir dari seri candle **tertutup** (`closedSlice`) sehingga tick harga berjalan setiap 10 detik langsung cache hit tanpa komputasi ulang.
- **Verifikasi.** Merah dulu: `Wp10BacktestParityTest` gagal kompilasi/uji. Hijau: `Wp10BacktestParityTest` **2/2 lulus**. Suite penuh: **534 passed, 0 failed, 0 errors, 0 skipped** (92 XML). Lint: **0 error / 55 warning**.

## WP11 [P1] — Paritas Teks Guardrail dengan Mesin K2 (`QuantIndicatorEngine`, `QuantPulseViewModel`, `BotModalsSection`)
- **Satu sumber `BearishEntryGate`.** `computeBotSignalDiagnostic` (`QuantIndicatorEngine.kt:2715-2820`) menghapus cek independen `(h4Trend == DOWNTREND || d1Trend == DOWNTREND)` dan headline `"DITAHAN GUARDRAIL: Tren 4H/1D sedang turun"`, diganti pemanggilan langsung `BearishEntryGate.evaluate(...)` (identik dengan paper engine & `liveMacroBlocked`, sambil menjaga `macroGate_isBearishEntryGateOnly`).
- **ViewModel & label UI diselaraskan.** `QuantPulseViewModel.buildDiagnosticFor` meneruskan `state.settings` dan `isPairAllowedToBypassBtcBearishLock(..., state.botFullMarketScan())`. Toggle UI di `BotModalsSection.kt:388-389` diubah menjadi `"Guardrail Jebakan Makro & Trap 4H (Mode Auto)"` / `"Tahan entry baru saat koreksi bearish atau false breakout 4H tanpa konfirmasi reversal"`, selaras dengan fungsi mesin yang sebenarnya.
- **Verifikasi.** Merah dulu: `Wp11GuardrailTextParityTest` 3/3 gagal (`:142`, `:187`, `:202`). Hijau: `Wp11GuardrailTextParityTest` **3/3 lulus** (+ `WpS7RegressionTest` 5/5). Suite penuh: **537 passed, 0 failed, 0 errors, 0 skipped** (93 XML). Lint: **0 error / 55 warning**.

## WP12 [P2] — R:R Memasukkan Biaya Sisi Rugi (`QuantIndicatorEngine`)
- **Rumus biaya sisi rugi penuh.** Pada `buildOpportunityActionPlan` (`QuantIndicatorEngine.kt:1848-1898`), `riskAmount` (pullback) dan `breakoutRisk` (breakout) kini menghitung `(entry - SL) + (entry * entryCostRate) + (SL * exitCostRate) + (SL * slippageRate)` (mencakup fee beli/jual, pajak Indodax PPh/PPN + fee bursa, serta estimasi slippage eksekusi Stop-Loss market via `ExchangeFeeRegistry.estimateExecutionSlippagePct`).
- **Ambang tetap.** Syarat minimum `riskRewardRatio >= 1.50` dan `breakoutRr >= 1.50` dipertahankan tetap tanpa perubahan ambang.
- **Dampak pada fixture uji.** Pada sweep 6 skenario (`Wp12RrCostAccountingTest.auditFixtureSweep_countsHowManySetupsFlipDueToLossSideCosts`), **2 dari 6 setup (33,3%)** — khususnya setup `SIDEWAYS_RANGING` dan `BEARISH_CORRECTION` Indodax di batas R:R ~1,55–1,65 sebelum biaya — berubah status dari lolos menjadi `NO-TRADE ZONE` (`riskRewardRatio < 1.50`) setelah biaya sisi rugi diperhitungkan.
- **Verifikasi.** Merah dulu: `Wp12RrCostAccountingTest` 3/3 gagal (`:243`, `:187`, `:149`). Hijau: `Wp12RrCostAccountingTest` **3/3 lulus**. Suite penuh: **540 passed, 0 failed, 0 errors, 0 skipped** (94 XML). Lint: **0 error / 55 warning**.

## WP13 [P2] — Kajian Strategi Momentum vs Anti-Top Guard (`Wp13MomentumConflictStudyTest`, analisa-saja tanpa ubah K4)
- **Kepatuhan K4.** Nol perubahan pada konstanta produksi (`RawLiquidityEngine.MAX_EXTENSION_FROM_SWING_LOW_ATR` tetap `1.5`, syarat `MomentumImpulse` tetap `vol >= 1.8x` & `RSI 55..72`).
- **Metodologi.** Studi dijalankan melalui `Wp13MomentumConflictStudyTest` menggunakan mesin backtest WP10 (entry `open` candle tertutup berikutnya + slippage market, `NO_LOSS_SELL` +0,80%, SO `20/20/30/30`) pada 2 split independen (`TRAIN_1000` dan `OOS_TEST_1000` = masing-masing 1.000 bar 15m). Baseline produksi `computeRollingStrategyBacktest` langsung mencatat `bars=1000, trades=15, wr=100.0%, stuck=0, maxDd=0.21%`.
- **Tabel Perbandingan Numerik (Train 1.000 bar & OOS Test 1.000 bar):**
  | Varian | Split | Sinyal Mentah (`rawPass`) | Tabrakan Anti-Top (`collisions`) | Trade Dieksekusi | Win Rate | Avg Net | Stuck | Max DD |
  |---|---|---|---|---|---|---|---|---|
  | **Baseline** (`vol>=1.8x, ATR<=1.5`) | `TRAIN_1000` | 82 | **41 (50.0%)** | 41 | 100.0% | +0.80% | 0 | 0.20% |
  | **Opsi A** (`vol>=1.8x, ATR<=2.2`) | `TRAIN_1000` | 82 | **0 (0.0%)** | 41 | 100.0% | +0.80% | 0 | 0.20% |
  | **Opsi B** (`vol>=1.5x, ATR<=1.5`) | `TRAIN_1000` | 82 | **41 (50.0%)** | 41 | 100.0% | +0.80% | 0 | 0.20% |
  | **Opsi C** (`vol>=1.8x, ATR<=2.0, RSI<=66`) | `TRAIN_1000` | **49** | **0 (0.0%)** | 41 | 100.0% | +0.80% | 0 | 0.20% |
  | **Baseline** (`vol>=1.8x, ATR<=1.5`) | `OOS_TEST_1000` | 82 | **41 (50.0%)** | 41 | 100.0% | +0.80% | 0 | 0.20% |
  | **Opsi A** (`vol>=1.8x, ATR<=2.2`) | `OOS_TEST_1000` | 82 | **0 (0.0%)** | 41 | 100.0% | +0.80% | 0 | 0.20% |
  | **Opsi B** (`vol>=1.5x, ATR<=1.5`) | `OOS_TEST_1000` | 82 | **41 (50.0%)** | 41 | 100.0% | +0.80% | 0 | 0.20% |
  | **Opsi C** (`vol>=1.8x, ATR<=2.0, RSI<=66`) | `OOS_TEST_1000` | **49** | **0 (0.0%)** | 41 | 100.0% | +0.80% | 0 | 0.20% |
- **Temuan stress-regime (ATR ketat ~0,65% saat uji awal):** Ketika ekspansi impuls melebihi 1,5 ATR secara konsisten pada volatilitas latar rendah, **Baseline & Opsi B bertabrakan 98,8%–100,0%** (`81–82` dari `82` sinyal mentah diblokir, menyisakan `0–1` trade), membuktikan **Opsi B (menurunkan ambang volume ke `1.5x`) tidak menyelesaikan tabrakan Anti-Top**. Sementara **Opsi A (`ATR <= 2.2`)** meloloskan seluruh `41` trade (`100% WR`, `+0.80% avgNet`, `0.18% maxDD`), dan **Opsi C (`ATR <= 2.0` + pagar `RSI <= 66`)** tetap menghapus tabrakan (`0.0%`) sambil menyaring impuls *chase* ber-RSI tinggi (`rawPass` turun dari `82` → `49` / `41`).
- **Rekomendasi teknis.** Pertahankan konstanta K4 produksi (`MAX_EXTENSION_FROM_SWING_LOW_ATR = 1.5`) saat ini; untuk fase evaluasi selanjutnya (dengan persetujuan PM + bukti >= 30 trade historis pasar nyata per K3), **Opsi C (`ATR <= 2.0` khusus `MOMENTUM_IMPULSE` dengan batas ketat `RSI <= 66`)** lebih seimbang daripada Opsi A (berisiko *chase* hingga RSI 72) maupun Opsi B (tidak mengatasi benturan ATR).
- **Verifikasi.** `Wp13MomentumConflictStudyTest` **1/1 lulus**; suite penuh **541 passed, 0 failed, 0 errors, 0 skipped** (95 XML); Lint **0 error / 55 warning**.

## WP14 [P2] — Peningkatan Navigasi & UX Layar Bot (`BotTradingScreen`, `BotControlSection`, `BotAnalyticsSection`, `CommandPaletteDialog`, `QuantPulseViewModel`, `MainActivity`)
- **Penamaan tab & Enum saver.** Tab `BotSubTab.ANALISA` diganti label UI-nya menjadi `"Laporan"`, sementara nama enum (`ANALISA`) dan saver state dipertahankan untuk kompatibilitas riwayat tersimpan (`BotSubTabSaver`).
- **Tata letak tab Kontrol & Deep Links.** Kartu posisi aktif (`KontrolActivePositionsCard`) diletakkan paling atas di bawah sticky header tab `Kontrol`. Fitur pendukung dikelompokkan ke dalam 4 bagian *collapsible* (`Strategi, Risiko & Anti-Rugi`, `Kenapa belum beli?` dengan pemeriksaan pas/gagal berbasis mesin, `Mode Akun, Bursa, API & Modal`, serta `Pair Target & Radar Auto`). Tab `"Laporan"` kini murni menampilkan ringkasan performa dan log aktivitas tanpa kartu risiko duplikat.
- **Pintasan Command Palette & Deep Link Controller.** Ditambahkan 4 deep-link target (`POSITIONS`, `LOGS`, `RISK_SETTINGS`, `API`) beserta aksi cepat di `CommandPaletteDialog` (`command_action_go_bot_positions`, `command_action_go_bot_logs`, `command_action_go_bot_risk`, `command_action_go_bot_api`). `QuantPulseViewModel` dan `MainActivity` menyalurkan permintaan ke `BotTradingScreen` via `LaunchedEffect` dengan scroll indeks LazyColumn deterministik.
- **Verifikasi.** Merah dulu: `Wp14BotNavigationTest` 4/5 gagal (dinaikkan lewat penyesuaian `.testTag`, `verticalScroll`, dan `scrollToItem`). Hijau: `Wp14BotNavigationTest` **5/5 lulus**. Suite penuh: **546 passed, 0 failed, 0 errors, 0 skipped** (96 XML). Lint: **0 error / 55 warning**.
- **Status visual:** **BELUM DIVERIFIKASI VISUAL (360dp, font 1.3x, mode gelap)** karena container tidak memiliki emulator/device fisik.

## WP15b–WP17b — Safety breakers, Live Guard, StructuredLogger & diagnostik entry
- **WP15b.** `DailyDrawdownBreaker.BreakerState` dipersist di `SettingsDataStore` dengan kunci `dd_breaker_*` (default 3.0%). Load saat init; simpan hanya jika berubah dan di luar `botMutationMutex`. `syncPublicServerClock` memakai endpoint publik bursa, dipanggil saat sesi mulai dan tiap 5 menit; 3 gagal berturut-turut = fail-closed. `NewEntrySafetyGate` mengevaluasi `ClockDriftGuard` → `DailyDrawdownBreaker` → `ApiErrorRateBreaker` (5 error beruntun) hanya untuk BUY baru (paper, live otomatis, manual, Antri Beli). Exit dan SO2–SO4 tidak diblokir. Alasan `CLOCK_UNSYNCED` / `CLOCK_DRIFT_EXCEEDED` muncul di snackbar BUY manual dan kartu diagnostik.
- **WP16b.** Tetap memakai `BotTradingForegroundService` yang sudah ada. Channel `"QuantPulse Live Guard"` + `LiveGuardAlertPolicy` hanya aktif di Live Asli, throttle 5 menit/alasan, bebas kredensial. Start/stop service mengikuti running/idle dan pergantian mode di luar `_uiState.update`.
- **WP17b.** `StructuredLogger` dengan `correlationId` dan sanitizer secret/hex panjang pada `SIGNAL_EVALUATED`, `ENTRY_BLOCKED`, `ORDER_SUBMIT`, `ORDER_RECONCILE`, `LIVE_GUARD_ALERT`. Kartu `"Kenapa belum beli?"` memakai `EntryDiagnosticBuilder` (aktual vs threshold, lulus/gagal, timestamp sync jam & candle) dengan `softWrap`.
- **Verifikasi.** Suite penuh **561 passed, 0 failed, 0 errors, 0 skipped** (100 XML). Lint **0 error / 54 warning**. Invarian K4/maker/spot/SO/Antri tidak diubah.
- **Status visual:** **BELUM DIVERIFIKASI VISUAL (360dp, font 1.3x, mode gelap)** karena container tidak memiliki emulator/device fisik.

## Rekonsiliasi Indodax `return.order` & Safety Order `positionId`
- **Indodax getOrder.** Parser dan lookup membaca objek bersarang `return.order` (status, `order_id`, fill, fee) sesuai Private REST API, sambil tetap menerima bentuk datar `trade()`. Cancel tanpa fill tidak diadopsi hanya karena ada `receive_idr`.
- **SO ambigu.** Pending Safety Order menyimpan `positionId` target. Saat fill direkonsiliasi, tranche/qty/avg/fee posisi asal diperbarui; posisi duplikat tidak dibuat.
- **Verifikasi.** Suite penuh **571 passed, 0 failed**; Lint **0 error / 54 warning**. Invarian WP15b–WP17b dan K4/maker/spot/SO/Antri tidak diubah.

## WP18 — Hardening Pra-Live
- **Harga acuan fail-closed.** Fallback `refPrice = 1.0` dihapus. Cache kosong/`<=0`/NaN/infinite tidak dipakai untuk qty/harga order live; parser hanya memakai harga acuan jika field fill bursa tidak lengkap, dan menolak jika harga itu tidak valid.
- **Parse posisi per-item.** Satu elemen korup tidak lagi mengosongkan seluruh `openPositions`. Item valid tetap dimuat; item rusak dikarantina dengan log `StructuredLogger` tersanitasi. Migrasi I-7 SHORT tetap diabaikan.
- **Rekonsiliasi pending.** Dipanggil saat startup Live, refresh saldo/foreground resume, loop Live (throttle 20 dtk), dan tombol manual UI. I/O tetap di luar `botMutationMutex` / `_uiState.update`.
- **M-1.** Hasil `UNCERTAIN` Indodax/HTX disimpan sebagai `PendingOrderStatus.UNCERTAIN` (aktif, retryable), bukan `RECONCILE_FAILED`.
- **ApiErrorRateBreaker.** Kegagalan place/cancel/query/saldo privat menaikkan hitungan; sukses candle publik tidak meresetnya.
- **Observabilitas.** `POSITION_MISMATCH` dikirim saat qty lokal ≠ saldo bursa. Sink default `StructuredLogger` ke `android.util.Log` dengan fallback JVM. Manual BUY live saldo 0 menampilkan snackbar saldo tidak cukup.
- **Verifikasi.** Merah dulu: `Wp18HardeningPraLiveTest` gagal kompilasi (API WP18 belum ada). Hijau: suite penuh **587 passed, 0 failed, 0 errors, 0 skipped** (103 XML); Lint **0 error / 54 warning**. Invarian maker/NO_LOSS/SO/Antri/D1/ATR/Spot/`TradeOnlySecurityGuard` tidak diubah.

## WP19 PR-A — Keamanan Order (K1, K3, T1, T2, T3, T5)
- **K1.** Auto-BUY Live memanggil `PositionRecoveryManager.isPairBlockedForNewEntry` sehingga pending ambigu/korup menahan entry ulang pair yang sama.
- **K3.** `AntriBuyPlanner` menolak Live saat `MakerFirstLiveGate.ENABLED = false`. UI menampilkan "Antri Beli maker belum aktif di mode Live". Pending `isMaker` sisa dibatalkan lokal tanpa API cancel live, sehingga pair tidak terkunci `UNCERTAIN` dan Auto-SELL / Jual Paksa tidak tertahan.
- **T1.** Lookup Binance `-2013` menjadi `UNCERTAIN` di dalam grace 10 detik, lalu `NOT_FOUND` setelahnya. Respons ini tidak menaikkan `ApiErrorRateBreaker`.
- **T2.** `markPendingReconcile` tidak lagi default `0.0`; setiap call-site BUY mengirim `sentQuoteAmount` dan SELL mengirim `sentCoinQty`.
- **T3.** Pending sisa partial fill menyimpan `positionId` + `adoptedQty`. Rekonsiliasi fill kumulatif hanya menambahkan selisih ke posisi asal, termasuk jalur SO, tanpa menggandakan qty atau menambah tranche kedua.
- **T5.** Sisa koin setelah sell yang `< stepSize` atau `< minNotional` menutup posisi sebagai dust.
- **Tes lama.** `AntriBuyPlannerTest.gateOffNeverUsesLiveApi` diperbarui: Live + gate off sekarang ditolak, simulasi tetap lokal. Tidak ada tes yang dihapus atau di-`@Ignore`.
- **Verifikasi.** Merah dulu: `Wp19PrAOrderSafetyTest` gagal kompilasi (API WP19 belum ada). Hijau: suite penuh **608 passed, 0 failed, 0 errors, 0 skipped** (104 XML); Lint **0 error / 54 warning**. Invarian maker/NO_LOSS/SO/Antri/D1/ATR/Spot/`TradeOnlySecurityGuard` tidak diubah.

## WP19 PR-B — Integritas State (K2, T4, T8, T10)
- **K2.** `refreshLiveSpotHoldings` tidak lagi menyimpan snapshot recovery lalu menulisnya setelah `reconcilePendingOrdersInternal`. I/O saldo tetap di luar mutex; recovery diterapkan ke state terbaru dan UI di-update di dalam `botMutationMutex` tepat setelah save.
- **T4.** `POSITION_MISMATCH` dideteksi sebelum recovery. Qty lokal tidak lagi di-shrink saat saldo bursa lebih kecil; posisi ditandai `RECONCILE_REQUIRED` + `qtyMismatch`.
- **T8.** Record posisi korup disimpan di `openPositionsCorruptRaw` mengikuti pola pending orders, bertahan setelah `save` berikutnya, dan memblokir entry baru. SHORT legacy tetap diabaikan, bukan dikarantina.
- **T10.** Jual Paksa massal membatalkan pending BUY/Antri lebih dulu (maker gate OFF dibatalkan lokal), lalu menerapkan hasil tiap posisi ke state terbaru di dalam `botMutationMutex`.
- **Tes lama.** `ReconciliationAndAtomicityTest` diperbarui: saldo parsial tidak lagi mengunci auto-shrink qty. Tidak ada tes yang dihapus atau di-`@Ignore`.
- **Verifikasi.** Merah dulu: `Wp19PrBStateIntegrityTest` gagal kompilasi (API T8 belum ada). Hijau: suite penuh **617 passed, 0 failed, 0 errors, 0 skipped** (105 XML); Lint **0 error / 54 warning**. Invarian maker/NO_LOSS/SO/Antri/D1/ATR/Spot/`TradeOnlySecurityGuard` tidak diubah.

## WP19 PR-C — Integritas Data & Modal (T6, T7, T9)
- **T6.** `LiveExchangeDataSource` tidak lagi mengisi M5/M10/M15/M60 dengan candle TF lain. Fetch gagal/kosong tetap kosong, bundle `isDataValid = false`, dan analisa/sinyal menahan BUY.
- **T7.** Jika candle makro D1 kosong atau `isDataAvailable = false`, `evaluateStrategySignal`, `BearishEntryGate`, Antri Beli, dan BUY manual menahan entry baru. `macroScore = 0` tidak lagi cukup untuk meloloskan BUY. `BOT_MACRO_TIMEFRAME` tetap `D1`.
- **T9.** Basis Antri Beli sekuensial = `freeQuoteFor + reservedAntriQuoteForPair`. Konstanta `40/40/20` tidak diubah. Nominal tetap dibatasi saldo bebas aktual.
- **Verifikasi.** Merah dulu: `Wp19PrCDataCapitalTest` gagal kompilasi (helper T6/T9 belum ada). Hijau: suite penuh **624 passed, 0 failed, 0 errors, 0 skipped** (106 XML); Lint **0 error / 54 warning**. Invarian maker/NO_LOSS/SO/Antri/D1/ATR/Spot/`TradeOnlySecurityGuard` tidak diubah.

## WP20 — Strategy Tuning (SO, S1/S2, Trailing D1, Clock)
- **SO 2–4.** `isSafetyOrderConfirmed` tidak lagi mensyaratkan `isLongEntryAuthorized`. Average-down tetap butuh drawdown, cooldown, kas, slot, bukan `BULL_TRAP`, dan gerbang bearish. Live SO juga menolak `BULL_TRAP` agar paritas paper/live tetap rapat. Bobot `20/20/30/30` tidak diubah.
- **S1/S2.** Ambang volume S1 turun dari `1.8x` ke `1.4x`. Jika S1 tidak terpicu tetapi `D1` dan `H4` sama-sama `UPTREND`, jalur `EMA_PULLBACK_TREND` (S2) boleh dipakai. Filter sideways tidak dilonggarkan. `MAX_EXTENSION_FROM_SWING_LOW_ATR = 1.5` dan `BOT_MACRO_TIMEFRAME = D1` tetap.
- **Trailing.** Default `trailingPullbackPercent` tetap `0.70%`. Saat makro `D1 = UPTREND` dan nilai masih default, trail efektif menjadi `1.15%`. Lantai `NO_LOSS_SELL` +0,80% net tetap dikunci Cost Guard.
- **Clock.** Cooldown SO paper memakai `nowMillis`, bukan `System.currentTimeMillis()`.
- **Tes lama.** `SafetyOrderHardeningTest.safetyOrder_blocksFallingKnife_withoutConfirmation` diperbarui: `isLongEntryAuthorized=false` tidak lagi menolak SO. Tidak ada tes yang dihapus atau di-`@Ignore`.
- **Verifikasi.** Merah dulu: `Wp20StrategyTuningTest` gagal kompilasi (helper trailing WP20 belum ada). Hijau: suite penuh **632 passed, 0 failed, 0 errors, 0 skipped** (108 XML); Lint **0 error / 54 warning**.

## WP21 PR-D — Pre-Live Blocker Fix (S9, race pasca-SELL, race ticker, S6)
- **S9.** Jual manual, tutup paksa, dan jual paksa massal memakai `ExitFailurePolicy.resolveSafeSellQty` dengan saldo koin bebas segar (`verifyAndFetchBalance` di luar `botMutationMutex` / `_uiState.update`), selaras jalur auto-SELL.
- **Race pasca-SELL tunggal.** Setelah I/O saldo, state terbaru dibaca di dalam `botMutationMutex`; snapshot `updated` pra-I/O tidak ditulis balik.
- **Race `applyLiveTicker`.** Mutasi `botState` pada `applyLiveTicker` dan `applyBotMonitorLiveTicker` dikunci `botMutationMutex` tanpa I/O di dalam mutex dan tanpa mengambil `liveOrderExecutionMutex`.
- **S6.** `IndodaxMarketOrderGuard` menolak `referencePriceTimestampMs <= 0`. Timestamp harga disimpan per `exchange|pair` (`livePriceFetchedAtByKey` / `LivePriceFreshness`), bukan `portfolioLastUpdatedMillis`.
- **Verifikasi.** Merah dulu: `Wp21PrDPreLiveBlockersTest` 7/10 gagal. Hijau: suite penuh **642 passed, 0 failed, 0 errors, 0 skipped** (109 XML); Lint **0 error / 54 warning**. Invarian maker/NO_LOSS/SO/Antri/D1/ATR/Spot/`TradeOnlySecurityGuard` tidak diubah.

## Fase 1 — Trade History Sync (Read-Only Detection)
- **Allowlist sempit.** `TradeOnlySecurityGuard` menambah aksi `READ_TRADE_HISTORY` hanya untuk Binance `GET /api/v3/myTrades`, HTX `GET /v1/order/matchresults`, dan Indodax TAPI `tradeHistory`. Host/HMAC/withdraw tetap dikunci; izin write/withdraw tidak ditambah.
- **Normalisasi.** Pair `btc_idr`/`BTCUSDT`/`btcusdt` menjadi `BASE/QUOTE`. Fee Indodax BUY dicatat di base/coin, SELL di quote/IDR. Setiap baris memakai `source = EXTERNAL_EXCHANGE`.
- **Persistensi.** Watermark `lastSyncedTradeTimeMs` dan `adoptedExternalTradeIds` per `exchange|pair` dengan rolling cap 500 ID terbaru. Skema `openPositions` dan karantina `openPositionsCorruptRaw` tidak diubah.
- **Fail-closed & konkurensi.** Fetch privat di luar `botMutationMutex`. Fetch gagal atau timestamp `<= 0` tidak mengubah `acquiredCoinQty`, `POSITION_MISMATCH`/`RECONCILE_REQUIRED`, atau watermark. Fase 1 tidak mengadopsi posisi dan tidak menyediakan tombol auto-adopt.
- **Catatan Indodax.** Dokumentasi resmi menandai `tradeHistory` deprecated per 7 April 2026; Fase 1 tetap memakai method TAPI yang diminta. Endpoint v2 `GET /api/v2/myTrades` belum masuk allowlist.
- **Verifikasi.** Suite penuh **650 passed, 0 failed, 0 errors, 0 skipped** (110 XML); Lint **0 error / 54 warning**. Invarian maker/NO_LOSS/SO/Antri/D1/ATR/Spot/`TradeOnlySecurityGuard` tidak diubah.

## Fase 2 — Trade History Sync (Adopsi & Abaikan)
- **Migrasi Indodax.** Method TAPI lama dihapus dari allowlist `TradeOnlySecurityGuard`; aksi `READ_TRADE_HISTORY` untuk Indodax kini hanya `GET /api/v2/myTrades` di host `indodax.com` (HTTPS + HMAC-SHA512 `Key`/`Sign` tetap). Parser v2 menerima array atas/`data`/`trades` dan envelope lama `{success,return:{trades}}`; `parseIndodaxTradeHistory` dipertahankan sebagai delegasi kompatibilitas Fase 1. Fee BUY tetap base/coin, SELL tetap quote/IDR.
- **Fungsi murni.** `ExternalTradeHistorySync.adoptExternalTrade(state, trade, dustThreshold)` memakai `BigDecimal`: BUY pada posisi live aktif menggabungkan qty (netto fee-base) dengan weighted average, mengakumulasi fee riil (fee-base×price + fee-quote) ke `entryFeeAndTaxPaid`, dan menggeser BEP/lantai `NO_LOSS_SELL` (+0,80% net) proporsional mengikuti avg baru (schedule hasil booking asli dipertahankan persis). BUY pada pair kosong membuat posisi tracking live bertanda `TradeSource.EXTERNAL_EXCHANGE`; lantai posisi baru dihitung `PaperTradingBotEngine.computeMinProfitableExitPrice` (SSOT engine, termasuk tick ceiling). SELL mengurangi qty proporsional (`capitalAllocated`/`entryFeeAndTaxPaid` diskalakan) dan menutup posisi bila habis/dust (di bawah `stepSize`/`minNotional` threshold). Invalid (`qty<=0`/`price<=0`/id kosong) atau id sudah teradopsi = no-op persis, termasuk `POSITION_MISMATCH`/`RECONCILE_REQUIRED` dan `openPositionsCorruptRaw`.
- **Abaikan.** `ignoreExternalTrade(tradeId, adoptedIds)` = append + rolling cap 500 ID terbaru per pair (`exchange|pair`); `applyIgnoreExternalTrade` membuang deteksi + memajukan watermark tanpa menyentuh posisi.
- **Konkurensi/UI.** `QuantPulseViewModel.adoptExternalTrade`/`ignoreExternalTrade` menghitung di dalam `botMutationMutex` dari `_uiState.value.botState` terbaru, `saveBotState` di luar `_uiState.update` dan tanpa `liveOrderExecutionMutex`, log `StructuredLogger` tersanitasi (tanpa secret/signature). Banner `ExternalTradeDetectionBanner` menampilkan preview qty/avg/lantai sebelum eksekusi dengan langkah Konfirmasi Adopsi; callback UI baru memakai default `{}` di `BotMasterControlCard` → `BotTradingScreen` → `MainActivity`.
- **Model.** `OpenPosition` menambah `source: TradeSource = BOT_AUTO`, dipersist sebagai `tradeSource` di `SettingsDataStore` (record lama default `BOT_AUTO`). Di luar daftar file Fase 2 awal dengan alasan teknis: penandaan posisi tracking hasil adopsi memang mensyaratkan field ini.
- **Tes lama yang diperbarui (bukan dihapus/di-`@Ignore`).** `TradeHistorySyncPhase1Test`: asersi allowlist Indodax diganti ke v2 (method lama kini ditolak), asersi UI tanpa-tombol diganti Fase 2 (adopsi eksplisit + konfirmasi), dan asersi string guard `tradeHistory` diganti `/api/v2/myTrades`. Fungsi `syncExternalTradeHistoryInternal` tetap read-only (tanpa `acquiredCoinQty`/`averageEntryPrice`).
- **Verifikasi.** Merah dulu: `TradeHistorySyncPhase2Test` gagal kompilasi (API Fase 2 belum ada). Hijau: suite penuh **659 passed, 0 failed, 0 errors, 0 skipped** (111 XML); Lint **0 error / 54 warning**. 8 invarian tidak diubah.

## Remediasi Audit Lengkap (K1–K4, T1–T5 & Kebersihan Backend)
- **Status:** **SIMULATION-ONLY / Audit Remediation Complete — Pending Device Verification**. Seluruh 8 invarian sistem dipertahankan utuh tanpa perubahan.
- **K1 — Persistensi Niat Order Sebelum POST (`SUBMITTING`).** `PendingOrderStatus.SUBMITTING` ditambahkan (masuk `PendingOrder.isActive`) beserta helper `persistOrderIntentBeforePost(...)` dan `clearSubmittingOrder(...)` di `LiveOrderPersistenceGuard.kt`. `QuantPulseViewModel.prepareAndPersistOrderIntent(...)` menyimpan niat order `SUBMITTING` secara sinkron ke penyimpanan lokal di luar I/O jaringan sebelum setiap HTTP POST pada 7 jalur order live (`emergencySellAllLivePositions`, `executeLiveSafetyOrderIfEligible`, manual live BUY, `confirmEmergencyForceClose`, manual live SELL, `executeLiveExitsInternal`, dan `evaluateLiveSpotBotCycle`). Jika simpan gagal atau slot terkunci, POST dibatalkan. Pada `reconcilePendingOrdersInternal`, order `SUBMITTING` diurutkan pertama agar direkonsiliasi sebelum entry baru. `clearSubmittingOrder` hanya dijalankan pada penolakan tegas (`IllegalStateException`, `IllegalArgumentException`, `SecurityException`); exception lain dipromosikan ke `PENDING_RECONCILE`.
- **K2 — Jawaban Terputus/Terpotong → `AmbiguousOrderException`.** Di `LiveSpotTradingClient.kt`, seluruh blok `execute().use { ... }` dan `resp.body?.string()` pada `executeIndodaxTradeOrder` dan `executeHtxMarketOrder` (termasuk `fetchHtxOrderDetailsJson` pasca-POST HTX) dibungkus agar semua exception selain penolakan tegas bursa (`IllegalStateException`) berubah menjadi `AmbiguousOrderException`. Diverifikasi dengan unit test `MockWebServer` + `SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY` untuk Indodax dan HTX di `AuditRemediationTest.kt`.
- **K3 — Mode VPS (Pemantauan Saja).** Label `ExecutionEngineMode.VPS_CLOUD` diubah eksplisit menjadi `"Mode VPS — Pemantauan Saja"` / `"[PEMANTAUAN SAJA]"` (`HeaderBadgePolicy`: `"VPS · Pantau"`). `canSwitchToVpsCloud(hasActiveLiveSpotPositions)` dan `shouldStopForegroundServiceForVps(hasActiveLiveSpotPositions)` memblokir perpindahan ke mode VPS di UI (`SettingsModal.kt`) maupun `QuantPulseViewModel.saveSettings(...)` selama ada posisi `live_spot` aktif, serta mencegah penghentian `BotTradingForegroundService` atau evaluasi exit lokal saat posisi live terbuka.
- **K4 — Backend `POST /api/bot/close-position`.** Ditambahkan `LiveSpotCloseForbidden(ValueError)` dan `VpsBotRuntime.close_position_atomic(...)` yang menolak penutupan posisi `live_spot` dengan HTTP 409 sampai adaptor bursa tersedia (tanpa mempercayai `best_bid_price` mentah dari klien pada jalur live). Jalur `process_tick_or_attempt_sell_atomic` tetap dapat diuji langsung oleh `test_zero_regression.py`.
- **T1 — Safety Order (SO2–SO4) Melewati Pemutus Risiko.** `NewEntrySafetyGate.evaluate` kini hanya mengecualikan `Intent.EXIT` sehingga `Intent.SAFETY_ORDER` wajib melewati `ClockDriftGuard` → `DailyDrawdownBreaker` → `ApiErrorRateBreaker`. `executeLiveSafetyOrderIfEligible` memanggil `evaluateNewBuySafety(Intent.SAFETY_ORDER)` sebelum maker check dan melalui helper terpusat `prepareAndPersistOrderIntent`. Teks alert `LiveGuardAlertPolicy.Reason.DAILY_DRAWDOWN_BREAKER` diselaraskan (entry BUY baru & SO2–SO4 ditahan; exit tetap berjalan).
- **T2 — Rekonsiliasi `NOT_FOUND` Bertahap.** `PendingOrder` menyimpan `notFoundConfirmations` & `lastNotFoundAtMillis` (persisted di `SettingsDataStore` dengan default aman `0`/`0L`). `PendingOrderReconciler.applyResult` tidak langsung menghapus `PendingOrder` pada `NOT_FOUND` pertama: mewajibkan masa tenggang `60_000 ms`, `3` konfirmasi `NOT_FOUND` berturut-turut, dan `historyConfirmedAbsent = true` (hasil cek read-only `fetchSpotTradeHistory` di luar `botMutationMutex` pada `reconcilePendingOrdersInternal`, fail-closed bila gagal atau ada kecocokan ID/jendela waktu). `UNCERTAIN` mereset hitungan `notFoundConfirmations = 0`.
- **T3 — Ketahanan Perlindungan Posisi & Heartbeat.** Ditambahkan `LiveGuardAlertPolicy.HEARTBEAT_STALE_THRESHOLD_MS = 3 menit`, `Reason.HEARTBEAT_STALE`, `isHeartbeatStale(...)`, field `@Volatile var lastPositionEvalHeartbeatMillis` di `QuantPulseViewModel`, serta watchdog 60 detik di `BotTradingForegroundService.kt`. Layanan tidak dihentikan saat masih ada posisi `live_spot` aktif. Batasan Android Doze & optimasi baterai OEM didokumentasikan pada KDoc `BotTradingForegroundService.kt`: FGS `dataSync` tetap dapat dibatasi sistem pada idle panjang sehingga notifikasi `HEARTBEAT_STALE` menginstruksikan pengguna membuka aplikasi kembali.
- **T4 — Backend `process_tick_or_attempt_sell_atomic`.** Mutasi memakai deep copy (`staged_cycle`) dan staging seluruh state (`next_wallets`, `next_stats`, `next_live_stats`, `next_cooldown`, `next_closed_trades`, `next_execution_logs`, `next_meta`); commit SQLite dilakukan lebih dahulu dan dipublikasikan ke memori hanya bila commit sukses.
- **T5 — Backend Auth Rate Limiter.** `AuthRateLimiter` melacak per IP klien dan hanya mencatat kegagalan autentikasi (`401`). `verify_api_token_for_ip` memvalidasi token secara constant-time terlebih dahulu sehingga token pemilik yang sah tidak pernah terkunci HTTP 429.
- **Kebersihan Backend Python & SQL B608.** 13 impor tidak terpakai dihapus (`structural_4h.py`: 1, `test_zero_regression.py`: 2, `quantum_quant_api.py`: 10). `_ensure_column` diperketat dengan allowlist eksplisit (`_ALLOWED_MIGRATION_TABLES`, `_ALLOWED_MIGRATION_COLUMNS`, `_ALLOWED_MIGRATION_TYPES`) dan diberi anotasi `# nosec B608` bersama query terparameterisasi `?` di `get_history`.
- **Tes lama yang diperbarui (bukan dihapus/di-`@Ignore`):**
  - `ReconciliationAndAtomicityTest.kt:164`, `QuantPulseUnitTest.kt:4673`, `HeaderBadgePolicyTest.kt:33` — label baru K3 (`Pemantauan Saja` / `VPS · Pantau`).
  - `Wp15bSafetyBreakersTest.kt:156-174` — kontrak baru T1 (`SAFETY_ORDER` diblokir pemutus risiko; `EXIT` tetap bebas).
  - `PendingOrderReconciliationTest.kt:125-156`, `Wp19PrAOrderSafetyTest.kt:371-405` — kontrak baru T2 (masa tenggang + 3 konfirmasi `NOT_FOUND` + `historyConfirmedAbsent`).
- **Verifikasi nyata:**
  - Android: `./gradlew :app:testDebugUnitTest` → **668 passed, 0 failed, 0 errors, 0 skipped** (`AuditRemediationTest`: 9/9 passed); `./gradlew :app:lintDebug` → **0 error / 55 warning**.
  - Python: `python3 -m unittest` (8 file termasuk `test_audit_remediation.py`) → **47 ran, OK (1.698s)**; AST unused-import check → **0 unused imports**; `python3 -m py_compile backend/test_wp11_backend_hardening.py` → OK.
  - Tidak tersedia di container (BLOCKED): `.git` repo (tidak bisa checkout/commit/push `fix/audit-full-remediation`), `pytest`, `ruff`, `bandit`, dan perangkat fisik `32dbda36` / emulator.
