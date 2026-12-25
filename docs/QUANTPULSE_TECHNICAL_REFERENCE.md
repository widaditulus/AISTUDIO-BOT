# QuantPulse Technical Reference

**Project:** OpenCode-BOTTrading / QuantPulse
**Repository:** `C:\Android\Original`
**Document date:** 22 Desember 2026
**Current branch:** `wp-14-ux-navigation-ticker-pnl`
**Documented baseline:** `b742e70` (`WP-14: slot-to-monitor navigation, ticker priority, PnL chart axes/filters/summary`)
**Latest follow-up:** struktur tab Kontrol/Posisi — `Monitor Trading Bot` di urutan pertama Kontrol, `Slot Pair Aktif` hanya di Posisi, klik slot mereset scroll ke atas.

> Dokumen ini adalah referensi pengembangan. Tidak ada kode produksi, test, konfigurasi build, atau database produksi yang diubah saat dokumen ini dibuat.

---

## 1. Ringkasan Proyek & Status Terkini

### 1.1 Tujuan aplikasi
QuantPulse adalah aplikasi trading kripto Android dengan mesin analisa kuantitatif, bot simulasi (paper trading), bot Spot akun asli (Trade-Only), backtest walk-forward, kalkulator fee/R:R, serta backend FastAPI untuk monitoring/simulasi cloud. Integrasi bursa yang tersedia: **Indodax** (IDR & USDT market), **Binance** (USDT), dan **HTX** (USDT).

Prinsip utama:
- tidak pernah ada withdraw/transfer/deposit dari aplikasi;
- mode simulasi tidak boleh memanggil endpoint order privat;
- order uang asli hanya lewat jalur `live_spot` yang eksplisit;
- semua perhitungan uang memakai `BigDecimal` (`HALF_UP`) di Kotlin dan `Decimal` (`ROUND_HALF_UP`) di Python.

### 1.2 Stack teknologi
| Lapisan | Teknologi |
|---|---|
| Android UI | Kotlin, Jetpack Compose, Material 3 |
| Android data | DataStore Preferences, SQLiteOpenHelper, Moshi, Retrofit, OkHttp |
| Android chart | Compose Canvas (`PriceEmaChart`, `LiveBotExecutionChart`) |
| Backend | Python 3.10, FastAPI, Pydantic, SQLite WAL |
| Test Android | JUnit4, Robolectric, Compose UI Test, MockWebServer |
| Test backend | pytest, unittest subclasses |

### 1.3 Toolchain aktual
| Tool | Nilai aktual | Catatan |
|---|---|---|
| Java di PATH | OpenJDK **21.0.13.1** (Temurin) | Dipakai untuk test/lint Android |
| `JAVA_HOME` mesin ini | JDK **17.0.21.1** | Gradle launcher/daemon default memakai ini; override ke JDK 21 diperlukan untuk Robolectric SDK 36 |
| Gradle | **9.3.1** | `gradle.properties` tidak lagi menyimpan path JDK |
| Kotlin | **2.2.21** | dari `gradlew -v` |
| Python | **3.10.5** | interpreter proyek |
| pytest | **9.2.0** | dari `backend/.venv` |

### 1.4 Status branch & working tree
- Branch aktif: `wp-14-ux-navigation-ticker-pnl`
- Commit aktif: `b742e70`
- Working tree bersih sebelum dokumen ini dibuat.
- Branch `main` di GitHub sudah menerima rangkaian WP-1 s/d WP-13 melalui merge PR; WP-14 ada di branch terpisah dan sudah di-push ke origin.

---

## 2. Arsitektur & Peta Modul Utama

### 2.1 Struktur folder Android
```text
app/src/main/java/com/example/
├── MainActivity.kt              # Shell Compose, header, navigasi tab, dialog global
├── QuantPulseApplication.kt     # Application + shared ViewModel
├── data/
│   ├── bot/                     # Engine, guard, policy, math, backtest, reconciler
│   ├── local/                   # DataStore, SQLite ledger, credential store
│   ├── network/                 # OkHttp/Retrofit client bursa & DTO VPS
│   └── quant/                   # Indikator, struktur pasar, bearish guard
├── model/                       # QuantModels.kt, ExchangeFeeRegistry.kt, glossary
├── service/                     # Foreground service, alert notifier, background policy
├── ui/
│   ├── QuantPulseViewModel.kt    # StateFlow UI + semua aksi bot/order
│   ├── components/              # Chart, kartu PnL, modal, radar, dsb.
│   └── screens/bot/             # Sub-layar Bot Trading (control/positions/modals)
└── util/                        # Currency formatter, portfolio calculator, CSV/JSON export
```

### 2.2 Struktur Backend
```text
backend/
├── quantum_quant_api.py         # FastAPI app, VPS runtime, signal ledger, DTO
├── engine/
│   ├── profit_guard_executor.py # Fee spec, BEP/Min Exit, sell gate, tranche recovery
│   └── structural_4h.py         # Analisa struktur 4H
├── api/
│   └── telemetry_schema.py      # Telemetry dashboard & posisi
└── test_*.py                    # Test backend
conftest.py                      # DB test diarahkan ke folder temp
pytest.ini                       # pythonpath = .
```

### 2.3 Alur data utama
```text
Market data (OkHttp / candle repository)
        ↓
QuantIndicatorEngine + MarketStructureAnalyzer + BearishDecisionGuard
        ↓
Sinyal / OpportunityActionPlan / BotStrategyAdvisory
        ↓
┌─────────────────────────────┬──────────────────────────────────┐
│ PAPER / SIMULASI            │ LIVE SPOT TRADE-ONLY             │
│ PaperTradingBotEngine       │ LiveSpotTradingClient            │
│ - NO_LOSS_SELL gate         │ - TradeOnlySecurityGuard         │
│ - CapitalPlan T1/SO2-4      │ - clientOrderId + PendingOrder   │
│ - Backtest simulator        │ - AmbiguousOrderException        │
└─────────────────────────────┴──────────────────────────────────┘
        ↓
BotState (wallets, positions, pendingOrders, logs, stats)
        ↓
SettingsDataStore (JSON) + SQLite ledger
        ↓
PendingOrderReconciler → read-only status bursa → posisi/penutupan/blokir
        ↓
Compose UI (dashboard, posisi, monitor chart, analisa, kalkulator)
```

### 2.4 Komponen kunci
| Komponen | Peran |
|---|---|
| `data/network/LiveSpotTradingClient.kt` | Eksekusi Spot live Binance/Indodax/HTX, parser order, rekonsiliasi read-only, throttle time sync |
| `data/network/LiveTradingIsolationGuard.kt` | Menolak order privat bila mode bukan `LIVE_SPOT_TRADE_ONLY` |
| `data/network/SecurityViolationPolicy.kt` | Membedakan pelanggaran guard nyata dari error sementara sebelum menghapus kredensial |
| `data/network/LiveSpotTradingClient.kt` → `TradeOnlySecurityGuard` | Allowlist host/path/method; blokir withdraw/transfer/deposit |
| `data/bot/PaperTradingBotEngine.kt` | Mesin simulasi, NO_LOSS_SELL, 4-tranche recovery, live buy/sell bookkeeping |
| `data/bot/CapitalSplitMath.kt` | SSOT `CapitalPlan` 20/20/30/30 dan `PositionSlotMetrics` |
| `data/bot/MultiSlotPortfolioManager.kt` | Alokasi slot multi-aset berbasis `BigDecimal` |
| `data/bot/PendingOrderReconciler.kt` | Menerapkan hasil rekonsiliasi FILLED/NOT_FOUND/UNCERTAIN secara idempoten |
| `data/bot/PositionRecoveryManager.kt` | Rekonsiliasi holdings saat restart, HOLDING_RECOVERY, ORPHAN_HOLDING |
| `data/bot/ExitFailurePolicy.kt` | Clamp qty jual, backoff eksponensial, batas percobaan |
| `data/bot/IndodaxMarketOrderGuard.kt` | Tolak harga basi/slippage berlebih sebelum market order Indodax |
| `data/bot/LiveOrderPersistenceGuard.kt` | Retry simpan state; jika gagal, order sukses masuk `PendingOrder` |
| `data/bot/BacktestSimulator.kt` | Walk-forward backtest mark-to-market + metrik jujur |
| `service/BotTradingForegroundService.kt` | Foreground service `dataSync`, notifikasi, `onTimeout` |
| `service/BackgroundServicePolicy.kt` | Teks jujur keterbatasan Android 15+ dan status setelah timeout |
| `ui/components/SpotFuturesUiPolicy.kt` | Spot menyembunyikan SL/R:R; Futures tetap menampilkan |

---

## 3. Riwayat Work Package (WP-1 s/d WP-13) & Perubahan Terbaru

| WP | Tujuan | Branch / Commit | File utama | Perilaku baru | Tes terkait |
|---|---|---|---|---|---|
| WP-1 | Rekonsiliasi order ambigu | `wp-01-pending-order-reconciliation` · `e3aa761` | `PendingOrderReconciler.kt`, `QuantModels.kt`, `SettingsDataStore.kt`, `LiveSpotTradingClient.kt` | `PendingOrder` persisten; pair diblokir saat pending; client order ID; ORPHAN_HOLDING | `PendingOrderReconciliationTest`, `PendingOrderDataStoreTest` |
| WP-2 | Akuntansi SELL parsial | `wp-02-partial-sell-accounting` · `e07e123` | `PaperTradingBotEngine.kt`, `BotRiskEvaluator.kt`, `QuantModels.kt` | Potongan parsial mengurangi qty/modal proporsional; sisa posisi tetap terbuka | `PartialLiveSellAccountingTest` |
| WP-3 | Parsing order ketat | `wp-03-strict-order-parsing` · `852eda8` | `LiveSpotTradingClient.kt`, `LiveOrderPersistenceGuard.kt`, `PaperTradingBotEngine.kt` | Tidak ada fallback “anggap terisi penuh”; status parsial eksplisit; save gagal → recovery | `StrictOrderParsingTest` |
| WP-4 | Kejujuran SL Spot + UI/fee | `wp-04-spot-sl-honesty-ui` · `5965246` | `SpotFuturesUiPolicy.kt`, `BotTradingChartMapper.kt`, `PriceEmaChart.kt`, `QuantModels.kt` | Spot tanpa SL/R:R, peringatan NO_LOSS_SELL; rincian fee BUY/SELL/Pajak | `SpotFuturesUiPolicyTest`, `ClosedTradeFeeBreakdownTest` |
| WP-5 | Order Indodax | `wp-05-indodax-market-order` · `15caee3` | `LiveSpotTradingClient.kt`, `IndodaxMarketOrderGuard.kt` | `order_type=market`; guard harga basi/slippage; sisa fill → PendingOrder | `IndodaxMarketOrderTest` |
| WP-6 | Kejujuran verifikasi izin | `wp-06-permission-verification-honesty` · `91024e8` | `QuantModels.kt`, `LiveSpotTradingClient.kt`, `LiveAccountSecurityCard.kt` | `PermissionVerification` API vs atestasi pengguna | `PermissionVerificationHonestyTest` |
| WP-7 | Eskalasi gagal exit | `wp-07-exit-failure-escalation` · `f47a8d4` | `ExitFailurePolicy.kt`, `QuantPulseViewModel.kt`, `CriticalAlertNotifier.kt` | Clamp qty, QTY_MISMATCH, backoff 15s–300s, max 5, alert kritis, error log 200 | `ExitFailureEscalationTest` |
| WP-8 | Service latar belakang | `wp-08-background-service-honesty` · `24880ee` | `BackgroundServicePolicy.kt`, `BotTradingForegroundService.kt` | Klaim 24/7 dihapus; timeout menghentikan bot + alert | `BackgroundServicePolicyTest` |
| WP-9 | Backtest jujur | `wp-09-honest-backtest` · `bbc9a39` | `BacktestSimulator.kt`, `QuantModels.kt`, `FeeCalculatorScreen.kt` | Mark-to-market; posisi gantung, DD, hold; counter dipisah; opsi tranche | `BacktestHonestyTest` |
| WP-10a | Binance hardening | `wp-10-medium-hardening` · `7bdabc0` | `LiveSpotTradingClient.kt` | UUID id, resync waktu, `-1021` retry aman, MARKET_LOT_SIZE, exchangeInfo fail-closed | `BinanceHardeningTest` |
| WP-10b | Guard terstruktur | `f33195f` | `LiveSpotTradingClient.kt`, `SecurityViolationPolicy.kt` | `HttpUrl` host/path exact; hapus kredensial hanya pelanggaran nyata | `GuardStructureAndCredentialPolicyTest` |
| WP-10c | Debu koin | `da9d3fb` | `SellQtyPolicy.kt`, `LiveSpotTradingClient.kt` | Potongan 0,01%/0,1% dihapus | `SellQtyPolicyTest` |
| WP-10d | Konfigurasi | `762ae0b` | `BotRiskEvaluator.kt`, `MultiExchangeCostGuard.kt`, UI | Label gabungan eksplisit, clamp 7 slot, floor dinamis | `ConfigHardeningTest` |
| WP-10e | Paritas fee | `1b43d23` | `indodax_pro_fee_parity.json`, test Kotlin/Python | Fixture bersama IDR/USDT | `IndodaxFeeParityTest`, `backend/test_fee_parity.py` |
| WP-11 | Backend Python | `wp-11-backend-hardening` · `eb64fa1` | `quantum_quant_api.py`, `pytest.ini`, `conftest.py` | Import tunggal, DTO limit, `/health` minimal, rate limit | `test_wp11_backend_hardening.py` |
| WP-12 | Kebersihan build | `wp-12-build-ui-cleanup` · `18b6a0c` | `gradle.properties`, chart/label UI | Lint 0 error; log terstruktur; wrap 360dp | Full suite + lint |
| WP-13 | H-1 & M-2 | `wp-13-h1-m2-state-integrity` · `200765f` | `QuantPulseViewModel.kt`, `SettingsDataStore.kt` | SELL save gagal → PendingOrder SELL; decoder DataStore logging | `PendingOrderReconciliationTest` |

### 3.1 Perbaikan setelah WP-13
| Perubahan | Commit | Ringkasan |
|---|---|---|
| Pajak Indodax PRO legacy | `0d2f3f4` | `feeBreakdown()` memisahkan fee jual vs pajak proporsional (IDR 0,21/0,4211; USDT 0,21/0,2922), label `(est)`, total tetap persis |
| H-1 | `200765f` | Seluruh jalur SELL live memakai `persistLiveOrderState`; kegagalan simpan → `PendingOrder(side=SELL, positionId)` dan retry diblokir |
| M-2 | `200765f` | 9 decoder `SettingsDataStore` mencatat error lewat `java.util.logging`, tidak lagi sunyi |
| UX navigasi | `b742e70` | Klik Slot Pair Aktif → pilih exchange/pair, pindah ke Kontrol, auto-scroll ke Monitor Trading Bot; indikator `→` |
| Prioritas ticker | `b742e70` | Pair aktif bot selalu di depan: BTC → ETH → pair aktif lain (alfabetis) → sisanya |
| Kurva PnL | `b742e70` | Filter Semua/24J/7H/30H, toggle Kurva vs Per Trade, sumbu Y/X, grid 5 baris, tooltip wrap, grid metrik PnL |

---

## 4. Aturan Bisnis, Keamanan & Invarian (SSOT)

### 4.1 Invarian I-1 s/d I-12
| Invarian | Implementasi |
|---|---|
| **I-1** Tidak ada withdraw/transfer/deposit | `TradeOnlySecurityGuard` (`LiveSpotTradingClient.kt`); allowlist host/path/method |
| **I-2** Simulasi tidak memanggil order privat | `LiveTradingIsolationGuard.kt`; `SimulationIsolationTest` |
| **I-3** Tidak ada order kedua saat pending | `BotEntryGuard.kt`, `PositionRecoveryManager.kt`, exit guard `PaperTradingBotEngine.kt` |
| **I-4** Order sukses → posisi/penutupan/pending/orphan | `PendingOrderReconciler.kt`, `PositionRecoveryManager.detectOrphanHoldings`, `LiveOrderPersistenceGuard.kt` |
| **I-5** Qty jual ≤ kepemilikan | `PaperTradingBotEngine.kt` (`isFullSellQty`), `ExitFailurePolicy.resolveSafeSellQty` |
| **I-6** Kredensial tidak bocor | `SecureApiCredentialStore`; `/health` minimal; log tanpa key/secret |
| **I-7** Data BotState lama kompatibel | Semua field baru punya default (`pendingOrders`, `errorLogs`, `lastSafetyOrderAtMillis`, dsb.) |
| **I-8** UI tidak salah klaim sukses/gagal | Pesan PENDING_RECONCILE, label parsial, verifikasi API vs atestasi |
| **I-9** Statistik/risk gate tidak salah arah | `BotRiskEvaluator.kt` mengabaikan potongan parsial untuk loss streak; counter hanya naik saat close penuh |
| **I-10** Perilaku paper tidak berubah | Seluruh suite paper lama tetap lulus |
| **I-11** DB produksi tidak tersentuh | Test memakai `:memory:`/`tmp_path`; SHA-256 diverifikasi setiap WP |
| **I-12** CapitalPlan/PositionSlotMetrics/Indodax PRO | `CapitalSplitMath.kt`; fixture `indodax_pro_fee_parity.json` |

### 4.2 CapitalPlan 4-tranche
`app/src/main/java/com/example/data/bot/CapitalSplitMath.kt`:
- `totalEquity = freeCash + activeUsedCapital`
- `allocatedEquity = totalEquity × allocationPct`
- `perSlotBudget = allocatedEquity ÷ activeSlots`
- Proporsi final: **T1 20% / SO2 20% / SO3 30% / SO4 30%**.
- SO4 menyerap sisa pembulatan agar jumlah tepat `perSlotBudget`.
- `PositionSlotMetrics` (`ActiveSlotStatus.toPositionSlotMetrics()`) menjadi satu sumber untuk kartu Slot dan tab Posisi.

### 4.2 Batas slot
- Hard cap **7 slot**: `MAX_BOT_ACTIVE_PAIRS = 7`, `MultiSlotPortfolioManager.ABSOLUTE_MAX_SLOTS`, dan normalisasi `BotRiskEvaluator.normalizeAndValidateBotConfig` (`maxOpenPositions.coerceIn(1,7)`).

### 4.3 NO_LOSS_SELL dan floor profit
- `MultiExchangeCostGuard.MIN_NET_PROFIT_FLOOR_PCT = 0.80`.
- `MIN_ENTRY_NET_UPSIDE_PCT = 1.10` khusus entry; floor exit tetap 0,80%.
- Spot tidak memiliki SL overlay otomatis dan tidak memakai flash-crash breaker; posisi ditahan `HOLDING_RECOVERY` sampai net profit ≥ floor.
- Futures mempertahankan `EMERGENCY_FUTURES_HARD_STOP_LOSS`.

### 4.4 Tarif Indodax PRO Mode resmi
Sumber kode: `ExchangeFeeRegistry.kt` (Kotlin), `profit_guard_executor.py` (Python), fixture `app/src/test/resources/indodax_pro_fee_parity.json`.

| Market | Sisi | Maker | Taker | Komposisi |
|---|---|---|---|---|
| IDR | BUY | 0,1111% | 0,2111% | Service 0,10/0,20% + Tax 0% + Bourse 0,0111% |
| IDR | SELL | 0,3211% | 0,4211% | Service 0,10/0,20% + Tax 0,21% + Bourse 0,0111% |
| IDR | Round-trip | 0,4322% | **0,6322%** | Maker→Maker / Taker→Taker |
| USDT | BUY/SELL | 0,2622% | 0,2922% | Service 0,03/0,06% + Tax 0,21% + Bourse 0,0222% |
| USDT | Round-trip | 0,5244% | **0,5844%** | Maker→Maker / Taker→Taker |

PPh SELL Indodax = **0,21%**; PPN BUY IDR = 0%.

### 4.5 Allowlist dan larangan mutlak
`TradeOnlySecurityGuard` (`LiveSpotTradingClient.kt`):
- Host diizinkan: `api.binance.com`, `api1.binance.com`, `api2.binance.com`, `api3.binance.com`, `api.huobi.pro`, `indodax.com`.
- Indodax method read-only/trade: `getInfo`, `trade`, `getOrder`, `getOrderByClientOrderId`.
- HTX order read: `GET /v1/order/orders/{order-id}` dan `GET /v1/order/orders/getClientOrder`.
- Binance: `/api/v3/order`, `/api/v3/account`, `/sapi/v1/asset/tradefee`, `/sapi/v1/account/apirestrictions`.
- Dilarang permanen: withdraw, transfer, deposit, sub-account, margin/borrow, futures, loan, giftcard, convert/send.

### 4.6 Mekanisme pemulihan dan batas sistem
| Mekanisme | Perilaku |
|---|---|
| `PendingOrder` | Order POST ambigu disimpan; pair diblokir untuk entry/exit baru sampai rekonsiliasi |
| `ORPHAN_HOLDING` | Koin ada di bursa tanpa posisi lokal; hanya ditampilkan, tidak dijual otomatis |
| `QTY_MISMATCH` | Qty jual di-clamp ke saldo bebas; jika di bawah minimum, retry otomatis dihentikan |
| Backoff | 15s → 30s → 60s → 120s → maks 300s; berhenti setelah 5 percobaan |
| `dataSync` Android 15+ | Sistem dapat menghentikan foreground service; `onTimeout` menghentikan bot dan mengirim alert kritis |

---

## 5. Panduan Menjalankan, Menguji & Rilis

### 5.1 Android (Windows PowerShell)
```powershell
$env:JAVA_HOME='C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot'
.\gradlew.bat compileDebugKotlin
.\gradlew.bat testDebugUnitTest
.\gradlew.bat lintDebug
.\gradlew.bat assembleDebug
```
APK: `app/build/outputs/apk/debug/app-debug.apk`.

Catatan:
- `JAVA_HOME` default mesin bisa JDK 17; Robolectric SDK 36 membutuhkan JDK 21.
- `gradle.properties` tidak menyimpan path JDK.
- Lint saat ini 0 error, 53–54 warning.

### 5.2 Backend Python
Dari root repo, tanpa `PYTHONPATH` manual:
```powershell
backend\.venv\Scripts\python.exe -m pytest backend -q
```
`pytest.ini` menetapkan `pythonpath = .`; `conftest.py` mengarahkan DB test ke folder sementara.

### 5.3 Menjalankan FastAPI
```powershell
uvicorn backend.quantum_quant_api:app --host 127.0.0.1 --port 8000
```
Environment wajib:
- `QUANTUM_API_TOKEN` — token autentikasi; tanpa nilai ini endpoint privat fail-closed.
- Opsional: `QUANTUM_RUNTIME_DB_PATH`, `QUANTUM_SIGNALS_DB_PATH` untuk lokasi DB.

Jangan pernah menuliskan nilai token/secret ke dokumen, log, atau commit.

### 5.4 Baseline integritas DB produksi
| File | Ukuran | SHA-256 |
|---|---|---|
| `backend/quantum_signals.db` | 16.384 bytes | `ABEC0C5E1995EE8B1C9FBB1BF9C6E905479B78F7DBC079A430D9A1A982C92358` |
| `backend/quantum_runtime_state.db` | 45.056 bytes | `11126BB47511A3B5DDFA033369CC5CCF970C1F3E930697E66148F6DD376873CD` |

Verifikasi:
```powershell
Get-FileHash 'backend\quantum_signals.db','backend\quantum_runtime_state.db' -Algorithm SHA256
```

### 5.5 Checklist uji bertahap sebelum live permanen
1. **Paper 1–2 hari:** periksa marker chart, riwayat transaksi, SO2–4, reset simulasi, banner, dan PendingOrder.
2. **Live modal minimum:** satu pair likuid; verifikasi order, partial sell, rekonsiliasi, alert kritis.
3. **Naik bertahap:** hanya jika tidak ada `PENDING_RECONCILE` menggantung, saldo bursa cocok, dan PnL konsisten.
4. Sebelum live permanen: API Trade-Only + IP whitelist, notifikasi aktif, battery optimization “Tidak Dibatasi”, pahami batas `dataSync`.

---

## 6. Daftar Risiko Tersisa & Roadmap Pengembangan

### 6.1 Risiko teknis terbuka
| Kode | Risiko | Status |
|---|---|---|
| M-1 | Rekonsiliasi Indodax/HTX yang menemukan order masih `UNCERTAIN`; pair tetap diblokir sampai verifikasi manual | Terbuka (aman, konservatif) |
| L-1 | Anti-collision vertikal label chart masih mengandalkan spacing `Column`, belum algoritma terukur | Terbuka |
| L-2 | `isMinifyEnabled = false`; `proguard-rules.pro` belum berisi aturan Moshi/Retrofit/OkHttp | Terbuka |
| R-1 | `MARKET_LOT_SIZE`, retry `-1021`, dan `order_type=market` Indodax belum diverifikasi di bursa nyata | Butuh uji perangkat/live kecil |
| R-2 | Beberapa OEM menghentikan proses tanpa memanggil `onTimeout` | Terbuka; mitigasi manual |
| R-3 | Tampilan 360dp belum diverifikasi visual menyeluruh di perangkat | Terbuka |
| R-4 | Reconciler HTX/Indodax belum mengadopsi fill otomatis | Terbuka |

### 6.2 Status QuantPulse Windows
**Belum ada target Windows/desktop di repository ini.** Pencarian `compose.desktop`, `jvmMain`, `desktopMain`, atau `windows` hanya menemukan komentar hosts-file dan `decorFitsSystemWindows` (properti Android). Yang tersedia saat ini adalah aplikasi Android + backend FastAPI yang dapat berjalan di Windows.

**Target parity Windows (belum diimplementasikan):**
- tambah modul JVM/Compose Desktop untuk UI;
- ekstrak logika domain (`model`, `data/bot`, `CapitalSplitMath`) yang bebas Android;
- paketkan backend FastAPI untuk Windows service;
- paket distribusi EXE/MSIX + update mechanism;
- jalankan parity test yang sama dengan Android.

Status: **PLANNED / NOT IMPLEMENTED**, bukan klaim fitur yang sudah ada.

### 6.3 Roadmap singkat
1. Tutup M-1 dan L-1.
2. Lengkapi ProGuard lalu aktifkan minify rilis setelah `assembleRelease` terverifikasi.
3. Uji live kecil untuk MARKET_LOT_SIZE, `-1021`, dan market order Indodax.
4. Uji visual 360dp pada seluruh layar yang disentuh WP-4/WP-6/WP-8/WP-9/WP-14.
5. Rancang modul Windows jika parity desktop menjadi prioritas.

---

*Dokumen ini dibuat dari kondisi repository pada commit `b742e70`. Perbarui dokumen setiap WP baru disetujui.*
