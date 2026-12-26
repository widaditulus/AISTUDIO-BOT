# AGENTS.md — Operational Contract for AI Agents

Dokumen ini adalah **Single Source of Truth (SSOT)** lintas-OS dan lintas-agen untuk repositori **QuantPulse (`OpenCode-BOT-Trading`)**. Seluruh path pada dokumen ini bersifat **relatif dari root repositori**.

Untuk detail arsitektur modul dan status verifikasi terkini, rujuk:
- `docs/QUANTPULSE_TECHNICAL_REFERENCE.md`
- `docs/fix/STATE.md`

---

## 1. Cross-OS Verification Commands

Seluruh perintah dijalankan dari **root repositori**:

- **Backend tests (utama):**
  - `pytest backend/ -v` (`pytest.ini` mengonfigurasi `pythonpath = .` dan `testpaths = backend`)
- **Backend tests (fallback jika `pytest` tidak tersedia):**
  - `python3 -m unittest discover -s backend -p "test_*.py"`
- **Backend lint:**
  - `ruff check backend/`
- **Android tests & lint (Linux / macOS / CI):**
  - `./gradlew :app:testDebugUnitTest --no-configuration-cache --console=plain`
  - `./gradlew :app:lintDebug --no-configuration-cache --console=plain`
- **Android tests & lint (Windows PowerShell / CMD):**
  - `.\gradlew.bat :app:testDebugUnitTest --no-configuration-cache --console=plain`
  - `.\gradlew.bat :app:lintDebug --no-configuration-cache --console=plain`

---

## 2. Environment & Repository Rules

- **Working Directory:** Root repositori ini (jangan membuat `.git` terpisah di subfolder).
- **Toolchain:** JDK 21 (wajib untuk Robolectric SDK 36 & Gradle wrapper `gradle/wrapper/gradle-wrapper.properties`), Android SDK (`ANDROID_HOME` / `ANDROID_SDK_ROOT`), Python 3.11+ untuk backend (`backend/requirements.txt`).
- **Branching & Git Safety:**
  - Dilarang melakukan perubahan langsung di `main` atau merge ke `main` tanpa instruksi eksplisit pemilik proyek.
  - Dilarang menjalankan `git push --force` / `-f` atau menulis ulang riwayat bersama.
  - Dilarang men-stage atau meng-commit file sensitif (`.env`, `*.keystore`, `*.jks`, `local.properties`, kredensial/API key).
  - Commit hanya dilakukan saat diminta secara eksplisit.

---

## 3. Non-Negotiable Architecture & Audit Invariants

### 3.1 8 Invarian Inti Sistem (Dilarang Dilanggar / Dilemahkan)
1. **Spot-Only Architecture:** Bursa resmi hanya `Exchange.INDODAX`, `Exchange.BINANCE`, dan `Exchange.HTX` (`app/src/main/java/com/example/model/QuantModels.kt`). Nol kode Futures, margin, atau leverage (guard: `SpotOnlyFuturesPurgeTest.kt`, `SpotOnlyConfigTest.kt`).
2. **Maker-First Live Gate:** `MakerFirstLiveGate.ENABLED` (`app/src/main/java/com/example/data/bot/MakerExecutionCoordinator.kt`) wajib tetap **`false`** kecuali ada instruksi eksplisit pemilik. Penolakan/ambiguitas limit post-only tidak boleh diam-diam diubah menjadi MARKET BUY (`LiveMakerOrderExecutor.kt`).
3. **No-Loss Sell Floor & Fee/Tax Accounting:** Proteksi `NO_LOSS_SELL +0,80%` wajib dijaga; seluruh kalkulasi *exit price*, *fee*, dan *break-even point* wajib memakai helper SSOT di engine (`computeMinProfitableExitPrice` pada `PaperTradingBotEngine.kt`, tipe desimal presisi `BigDecimal` / `Decimal`).
4. **Safety Order Split `20/20/30/30`:** Pembobotan tranche SO mengikuti `CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT`.
5. **Antri Beli `40/40/20`:** Alokasi 3 level mengikuti `AntriBuyPlanner.LEVEL_ALLOCATION_PCT` (maks. `MAX_ACTIVE_MANUAL_BUY_LEVELS = 3` di `PendingOrderReconciler.kt`), dikunci terhadap `freeQuoteFor(..., excludeClientOrderId)`.
6. **Macro Timeframe `D1`:** `BOT_MACRO_TIMEFRAME = D1` untuk evaluasi tren makro.
7. **Max Extension ATR `1.5`:** `MAX_EXTENSION_FROM_SWING_LOW_ATR = 1.5`.
8. **Trade-Only Security Guard:** `TradeOnlySecurityGuard` melarang endpoint withdraw/transfer/deposit di seluruh jalur klien privat.

### 3.2 Eksekusi 24/7 VPS & Fail-Closed
- Mode live di server VPS (`ENABLE_LIVE_VPS_EXECUTION` pada `backend/engine/exchange_adapters.py` dan `backend/quantum_quant_api.py`) wajib **fail-closed** ke mode pemantauan saja jika kredensial bursa di environment server belum lengkap.
- API Key dan Secret bursa hanya boleh dibaca dari environment variables VPS; **dilarang keras** menyimpan atau mencetak kredensial di kode, respons API, maupun log (terapkan redaction pada seluruh pesan error/log).

### 3.3 Rekonsiliasi `NOT_FOUND` Ketat
- Pencocokan riwayat transaksi untuk konfirmasi `NOT_FOUND` wajib melalui `PendingOrderReconciler.matchesTradeHistoryForNotFoundCheck` (`app/src/main/java/com/example/data/bot/PendingOrderReconciler.kt`):
  - Cocokkan spesifik berdasarkan `idMatch` (`orderId` / `clientOrderId`), **ATAU** jika `orderId` dari bursa kosong, wajib memenuhi kombinasi ketat `side` + jendela waktu + toleransi `qty`/`quote` 2%.
  - **Dilarang** mengembalikan logika *any same-direction trade* di `timeWindowMatch` yang menahan order secara permanen akibat transaksi manual lain pada pair yang sama.

### 3.4 Penyelesaian Manual Pending Order
- Pertahankan daftar `pendingOrders` aktif (`SUBMITTING`, `PENDING_RECONCILE`, `UNCERTAIN`, `RECONCILE_FAILED`) di `app/src/main/java/com/example/ui/screens/bot/BotControlSection.kt`.
- Pertahankan tombol aksi **Selesaikan Manual** (touch target minimal `48.dp`), dialog konfirmasi eksplisit `ManualPendingResolveConfirmationDialog` di `app/src/main/java/com/example/ui/screens/bot/BotModalsSection.kt`, serta pencatatan audit log `PENYELESAIAN_PENDING_MANUAL` via `PendingOrderReconciler.resolvePendingManually` dan `QuantPulseViewModel.manuallyResolvePendingOrder`.

### 3.5 Pengaman Mode VPS & Foreground Service
- `ExecutionEngineMode.canSwitchToVpsCloud` dan `ExecutionEngineMode.shouldStopForegroundServiceForVps` (`app/src/main/java/com/example/data/local/ExecutionConfigStore.kt`) wajib memblokir selama masih ada posisi live terbuka **MAUPUN** `pendingOrders` aktif (`SUBMITTING`, `PENDING_RECONCILE`, `UNCERTAIN`, `RECONCILE_FAILED`).
- Seluruh jalur penghentian service dan perpindahan mode di `QuantPulseViewModel.kt`, `MainActivity.kt`, dan `SettingsModal.kt` wajib memeriksa kedua kondisi tersebut dan menampilkan pesan peringatan yang jelas jika diblokir.

### 3.6 Pemisahan `InvalidOrderExecutionException` & Proteksi `SUBMITTING`
- `InvalidOrderExecutionException` (`app/src/main/java/com/example/data/network/LiveSpotTradingClient.kt`) wajib tetap mewarisi `Exception` langsung (terpisah dari `IllegalStateException`), dibungkus menjadi `AmbiguousOrderException` oleh exchange client, dan **dikecualikan** dari `isExplicitPrePostOrExchangeRejection` (`app/src/main/java/com/example/data/bot/LiveOrderPersistenceGuard.kt`).
- Pada seluruh jalur booking live (BUY manual/auto, Safety Order, dan SELL), `clearSubmittingOrder` **dilarang** dipanggil sebelum booking fill (`recordLiveSafetyOrderFill` / `recordLiveBuyExecution` / `recordLiveSellExecution`) berhasil. Kegagalan validasi harus mempertahankan/mempromosikan `SUBMITTING` ke `PENDING_RECONCILE`.

### 3.7 Concurrency, State, Cancel Finality & No Dropped Fills
- **Exit Darurat & Cancel Finality:** `MarketSellGate.decideEmergency()` wajib memverifikasi seluruh LIMIT SELL final (`CANCELED`, zero executed qty) sebelum MARKET SELL; status `UNCERTAIN` atau partial fill wajib `ConfirmManually`.
- **No Dropped Fills & Quantization:** Fill yang gagal digabung tidak boleh dibuang (pertahankan `RECONCILE_FAILED` + `ORPHAN_HOLDING`). Kuantisasi BUY di-floor (`floorToStep`), hanya SELL yang boleh `roundUp`. `PaperTradingBotEngine.evaluatePendingLimitBuys()` wajib menjaga guard `BotExecutionMode.PAPER_SIMULATION` di baris pertama.
- **Mutex & Persistensi:** `QuantPulseViewModel` memakai `botMutationMutex` untuk mutasi `BotState` dan `liveOrderExecutionMutex` untuk eksekusi live. Jangan menahan mutex saat melakukan network/file I/O. Simpan state (`repository.saveBotState`) **di luar** lambda `_uiState.update { ... }`. Mutasi harus idempoten.
- **Kompatibilitas UI:** Callback baru pada komponen UI wajib memiliki nilai default (`= {}`).
- **Sanitasi Log:** Seluruh log transaksi, saldo, dan respons API wajib bebas token/secret/signature.

---

## 4. Production Databases (Read-Only)

- Database produksi: `backend/quantum_signals.db` dan `backend/quantum_runtime_state.db`.
- **Dilarang** menulis, menghapus, memigrasikan, atau menjalankan kode persistensi test terhadap kedua file ini. Test wajib memakai `:memory:` atau direktori sementara.
- Baseline SHA-256 (wajib identik sebelum dan sesudah pekerjaan backend):
  - `backend/quantum_signals.db`: `ABEC0C5E1995EE8B1C9FBB1BF9C6E905479B78F7DBC079A430D9A1A982C92358`
  - `backend/quantum_runtime_state.db`: `11126BB47511A3B5DDFA033369CC5CCF970C1F3E930697E66148F6DD376873CD`
- Verifikasi hash lintas-OS:
  - Linux/macOS: `sha256sum backend/quantum_signals.db backend/quantum_runtime_state.db`
  - Windows PowerShell: `Get-FileHash backend/quantum_signals.db, backend/quantum_runtime_state.db -Algorithm SHA256`

---

## 5. Workflow, Quality Gate & Handoff

1. **Verify First & Zero Assumption:** Periksa `git status`, `docs/fix/STATE.md`, dan baca file aktual (`file:line`) sebelum menyunting kode. Jangan menyentuh kode di luar ruang lingkup tugas.
2. **Red → Green → Verify:** Tulis/sesuaikan unit test yang gagal terlebih dahulu, terapkan perbaikan minimal, lalu jalankan suite penuh. Dilarang melemahkan atau men-`@Ignore` test.
3. **Quality Gate (Definition of Done):** Tidak boleh mengklaim selesai sebelum perintah verifikasi pada Bagian 1 lulus dengan bukti output nyata (0 failed test, 0 lint error baru, `git status` bersih dari file sensitif).
4. **Standard Handoff Report:** Laporkan branch & commit hash (atau status VCS), daftar path relatif file yang diubah, ringkasan hasil test & lint aktual, serta blocker/risiko tersisa secara jujur.
