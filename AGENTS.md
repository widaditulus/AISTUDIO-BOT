# AGENTS.md — Operational Contract for AI Agents

File ini adalah **Single Source of Truth (SSOT)** dan aturan wajib bagi seluruh agen AI yang bekerja pada repositori **QuantPulse (`OpenCode-BOT-Trading`)**. Setiap agen **WAJIB** membaca dan mematuhi dokumen ini sebelum menganalisis atau mengubah kode.

## 1. Environment & Repository Rules
- **Working Directory:** Root repositori ini (jangan membuat `.git` terpisah di subfolder).
- **Runtime Wajib:** JDK 21 (`temurin-21\jdk-21`), Android SDK (`ANDROID_HOME`), Gradle wrapper (`./gradlew`).
- **Branching:** Dilarang melakukan perubahan langsung di `main`. Gunakan branch fitur yang telah ditentukan untuk setiap tugas.
- **Git Safety:**
  - **DILARANG** melakukan `git push --force` atau `-f`.
  - **DILARANG** me-merge ke `main` tanpa instruksi eksplisit dari pemilik proyek.
  - **DILARANG** men-stage atau meng-commit file sensitif (`.env`, `*.keystore`, `local.properties`, kredensial/API key).

## 2. Architecture & Coding Rules (Non-Negotiable)
1. **8 Invarian Sistem:** DILARANG menyentuh, menghapus, atau melemahkan 8 invarian inti sistem (termasuk proteksi *no-loss sell*, fee/tax accounting, dan batas risiko). Rujuk `docs/fix/STATE.md` untuk daftar aktif sebelum mengedit logika inti.
2. **SSOT Kalkulasi Harga/BEP:** Semua perhitungan *exit price*, *fee*, dan *break-even point* wajib menggunakan helper resmi di engine (seperti `computeMinProfitableExitPrice`). Dilarang menulis ulang formula serupa di layer ViewModel atau UI.
3. **Pola ViewModel & Concurrency:**
   - Gunakan `mutex` untuk setiap mutasi state atau operasi sinkronisasi yang rentan *race condition*.
   - Lakukan operasi persistensi (`save` / DataStore / DB I/O) **di luar** blok `_uiState.update { ... }`.
   - Semua log terkait transaksi, saldo, dan respons API wajib **tersanitasi** (tanpa membocorkan secret/token).
4. **Kompatibilitas UI:** Setiap callback baru pada komponen UI (mis. `BotControlSection`, `BotTradingScreen`) wajib memiliki nilai default `{}` agar tidak memutus *caller* atau preview yang ada.
5. **Scope Discipline:** Kerjakan hanya file yang relevan dengan tugas. Dilarang melakukan refactor kosmetik di luar ruang lingkup.

## 3. Workflow & TDD Discipline
1. **Verify First:** Selalu periksa `git status`, branch aktif, dan `docs/fix/STATE.md` sebelum menulis kode.
2. **Red → Green → Verify:** Untuk fitur atau perbaikan bug, tulis/sesuaikan unit test terlebih dahulu, pastikan gagal karena alasan yang benar (merah), implementasikan solusi minimal hingga lulus (hijau), lalu jalankan verifikasi penuh.
3. **Zero Assumption:** Jangan pernah mengasumsikan kode di percakapan sebelumnya sudah ter-commit atau sesuai dengan disk; selalu verifikasi langsung dari file dan Git.

## 4. Quality Gate (Definition of Done)
Tugas **TIDAK BOLEH** dilaporkan "selesai" sebelum seluruh pemeriksaan di bawah ini lolos dengan bukti output terminal:
- **Targeted Tests:** Test fitur terkait (mis. `TradeHistorySyncPhase2Test.kt`) → **100% PASSED**.
- **Full Test Suite:** `./gradlew testDebugUnitTest` → **0 FAILED**.
- **Static Analysis:** `./gradlew lintDebug` → **0 ERROR baru**.
- **Repository Check:** `git status` bersih dari file sensitif dan tidak ada perubahan liar.

## 5. Standard Handoff Report
Setiap kali menyelesaikan tugas atau menyerahkan pekerjaan ke agen lain, laporkan dalam format ringkas berikut:
- **Branch & Commit Hash:** (`git branch --show-current` & `git log -1 --oneline`)
- **File Diubah:** Daftar path file yang disentuh.
- **Test Summary:** Total Passed / Failed / Skipped.
- **Lint Summary:** Total Errors / Warnings.
- **Catatan Jujur / Blocker:** Sisa pekerjaan atau kendala teknis yang belum selesai (jika ada).

*Jika ada kendala lingkungan yang memblokir build/test, hentikan eksekusi dan laporkan akar masalahnya.*

---

## Appendix — Project Profile & Universal Standards (preserved)

Aturan proyek sebelumnya yang masih relevan dipertahankan di bawah ini dan tetap wajib dipatuhi. Snapshot HEAD pada Section 2 adalah catatan waktu penulisan awal, bukan HEAD aktif; selalu verifikasi dengan git status/git log (Zero Assumption). Jika layer baru dan appendix bertentangan, aturan yang lebih ketat yang menang.

## Section 1: Universal Software Engineering Standards (Cross-Project)

### 1. Verify Before Edit (Zero Assumption Policy)

- Never edit from memory or assumption. Open the actual file and cite `file:line`
  before changing behavior.
- Reuse the existing single source of truth (SSOT): helpers, models, constants,
  and test fixtures already in the repo. Do not clone logic into a second place.
- If a symbol cannot be located, stop and report `MANIFEST_MISSING` instead of
  guessing a path or inventing an API.
- Read the surrounding code, tests, and call sites before deciding the change is
  local.

### 2. Scope Control & Minimal Diff Discipline

- One work package = one purpose. Do not mix a logic fix with cosmetic refactors.
- For high-risk areas (money, order execution, persistence, concurrency), do a
  read-only audit first: map entry points, state transitions, side effects, and
  failure paths.
- Touch only files required by the task. Report any file touched outside scope.
- Commits are atomic and happen only when explicitly instructed. Never
  `git commit` / `git push` on your own initiative.
- Never rewrite shared history, delete user work, or "clean up" unfamiliar files.

### 3. Fail-Closed Design & Data Integrity

- On ambiguity, halt with a clear reason. Never silently continue.
- Never silently drop records, fees, fills, or balances. If an automatic path
  cannot book an event, keep a durable marker and require manual reconciliation.
- Money math uses exact decimal types where available; round explicitly and
  document the rounding direction.
- Treat production databases, credentials, and secrets as read-only/untouchable.
  Tests use `:memory:` or temporary paths, never production data.
- Never print API keys, tokens, signatures, or signed URLs to output or logs.

### 4. Concurrency, State & I/O Safety

- No blocking network/file I/O while holding a mutex or lock; release before I/O.
- No side effects inside compare-and-set or retry lambdas (`update {}`, CAS loops):
  they may run multiple times.
- Mutations are idempotent by default: replaying the same event must not double
  count a fill, fee, or reservation.
- Persist state outside UI-state update lambdas; the lambda may be re-executed.
- Prefer a single owner for mutable state; document which mutex guards what.

### 5. Strict TDD & Objective Verification

- Red -> Green -> Verify: write the failing test first, run it, capture the red
  output, implement, run to green, then run the relevant regression suite.
- Never weaken, delete, or `@Ignore` a test to make a suite pass. If a test is
  wrong, fix it with justification; if behavior is wrong, fix the code.
- Claim success only with real command output as proof. Report `FAILED`,
  `BLOCKED`, or `SKIPPED` honestly.
- Run the narrowest meaningful suite for the change, then the broader suite
  before declaring the work package complete.

### 6. Standard Report Format

Every work package report contains:

1. **Git snapshot** — branch, `HEAD`, `git status`.
2. **Findings/changes table** — `file:line`, what was found, what changed, why.
3. **Verification** — exact commands and their exact outcomes (test counts,
   lint result, build status).
4. **Remaining risks** — open questions, blocked items, anything not verified.

---

## Section 2: Project Profile — QuantPulse (Verified From Repo)

Android (Kotlin/Compose) spot-trading app with a Python FastAPI backend.
Verified snapshot at authoring time: branch `main`,
`HEAD 8e46da9f17ac492271c1458f6f904ae7f7829561`. Re-check `git status` before work;
the tree may carry in-progress changes.

### 2.1 Spot-only architecture

- Exchanges are exactly `Exchange.INDODAX`, `Exchange.BINANCE`, `Exchange.HTX`
  (`app/src/main/java/com/example/model/QuantModels.kt:21`, entries at `:32`,
  `:45`, `:56`).
- There is zero Futures/derivatives code. Regression guards:
  `app/src/test/java/com/example/SpotOnlyFuturesPurgeTest.kt` and
  `SpotOnlyConfigTest.kt`. Do not introduce Futures endpoints, margin fields, or
  leverage semantics anywhere.

### 2.2 Maker-first live gate (compile-time safety)

- `MakerFirstLiveGate` lives at
  `app/src/main/java/com/example/data/bot/MakerExecutionCoordinator.kt:4`.
- `MakerFirstLiveGate.ENABLED` (`:5`) is **`false`** and must stay `false` unless
  the owner explicitly instructs otherwise. `placementMode()` (`:10`) falls back
  to `MARKET` whenever the gate is off, no limit price exists, or the exit is an
  emergency.
- Do not flip this constant to test behavior; use the pure coordinator/planner
  functions and unit tests instead.

### 2.3 Emergency exits and cancel finality

- `MarketSellGate` (`app/src/main/java/com/example/data/bot/MarketSellGate.kt:17`)
  is the only authority for proceeding with a MARKET SELL.
- `MarketSellGate.decideEmergency()` (`:24`) wraps `decide()` (`:29`): an
  emergency exit stays `MARKET`, but only after every active LIMIT SELL is
  proven final (`CANCELED`, zero executed qty). On `UNCERTAIN` cancel status or a
  partial fill it returns `ConfirmManually` and the operator must confirm.
- Regression: `WpS9eHardeningTest.kt`, `ManualMarketSellCancelFinalityTest.kt`.

### 2.4 No silent MARKET fallback for post-only rejects

- Limit placement outcomes are explicit:
  `LimitOrderPlacementOutcome.ACCEPTED | POST_ONLY_REJECTED | REJECTED | AMBIGUOUS`
  (`app/src/main/java/com/example/data/network/LiveSpotTradingClient.kt:143`).
- `LiveMakerOrderExecutor.kt:36` documents that UI status must never suggest a
  silent MARKET fallback; `MakerExecutionCoordinator.kt:113` only treats a real
  post-only reject as re-peg/abort input. A rejected or ambiguous post-only
  LIMIT BUY must never be auto-converted into a MARKET BUY.

### 2.5 Balance reservation and order-slot limits

- `BotState.reservedQuoteFor()` (`app/src/main/java/com/example/model/QuantModels.kt:1402`)
  sums active manual BUY reservations; `freeQuoteFor()` (`:1415`) = available
  wallet minus reservations, floored at 0.
- Both accept `excludeClientOrderId` (`:1405`, `:1418`) so an order being
  evaluated does not reserve against itself. Always pass the pending's own
  `clientOrderId` when checking affordability (see
  `PaperTradingBotEngine.evaluatePendingLimitBuys` at
  `PaperTradingBotEngine.kt:229-233`).
- Limits enforced in `PendingOrderReconciler.markPending()`
  (`app/src/main/java/com/example/data/bot/PendingOrderReconciler.kt:48`):
  - max **3** active manual BUY maker levels per slot,
    `MAX_ACTIVE_MANUAL_BUY_LEVELS = 3` (`:130`);
  - SELL and in-flight market orders stay strictly single (`:60-61`);
  - slot identity = `exchange + pair + side` (`sameSlot`, `:125-128`);
  - reservation is checked against `freeQuoteFor()` before accepting (`:55-58`).
- Antri Beli level weights are `40/40/20`:
  `AntriBuyPlanner.LEVEL_ALLOCATION_PCT` (`AntriBuyPlanner.kt:32`), mirrored in
  `AntriBuyUiMapper.kt:15`.

### 2.6 No dropped fills

- `PendingOrderReconciler.applyAntriBuyFill()` (`PendingOrderReconciler.kt:174`)
  books a fill through the engine; if the primary path fails it falls back to
  `PaperTradingBotEngine.recordLiveBuyExecution()`
  (`PaperTradingBotEngine.kt:1718`, called at `PendingOrderReconciler.kt:203`
  and `:223`).
- If even that fails, the pending is kept as `RECONCILE_FAILED` with an
  `ORPHAN_HOLDING` marker (`:245-246`, `:307-308`) for manual reconciliation.
  Coins and fees are never discarded. Do not "clean up" such rows.

### 2.7 Exchange quantization

- Prices/quantities are floored to exchange filters for BUY orders:
  `AntriBuyPlanner.kt:45` (price) and `:54` (coin qty) via `floorToStep`;
  `LiveSpotTradingClient.kt:2272` `quantizeToTickSize(..., roundUp = !isBuy)`
  rounds up only for SELL. `SpotQuantizationRules` (`LiveSpotTradingClient.kt:147`)
  carries `tickSize`/`stepSize`. Never round a BUY up past the limit price or past
  the affordable quantity.

### 2.8 Paper simulation isolation

- `PaperTradingBotEngine.evaluatePendingLimitBuys()`
  (`PaperTradingBotEngine.kt:211`) starts with a hard guard:
  `if (state.executionMode != BotExecutionMode.PAPER_SIMULATION) return state`
  (`:216`). Simulated fills must never mutate live state; keep that guard first.

### 2.9 Concurrency rules

- `QuantPulseViewModel` owns two mutexes:
  `botMutationMutex` (`app/src/main/java/com/example/ui/QuantPulseViewModel.kt:286`)
  for all `BotState` mutations, and
  `liveOrderExecutionMutex` (`:288`) for live order execution.
- No blocking network I/O while holding a mutex (HEAD `8e46da9` is exactly such a
  fix). Mutate under the lock, release, then do I/O.
- Persist `BotState` via `repository.saveBotState(...)` **outside** the
  `_uiState.update { ... }` lambda (pattern at `:1087-1088`, `:1156-1157`); the
  update lambda may be re-executed and must stay side-effect free.

### 2.10 Production databases (read-only)

- Production DBs: `backend/quantum_signals.db` and
  `backend/quantum_runtime_state.db`.
- Never write, delete, migrate, or run the app's persistence code against them
  during tests or analysis. Tests use in-memory or temp DBs; inspection is
  read-only (`file:...?mode=ro`).
- SHA-256 baseline at authoring time (recompute and compare before/after any
  backend work; hashes must be identical):
  - `backend/quantum_signals.db`:
    `ABEC0C5E1995EE8B1C9FBB1BF9C6E905479B78F7DBC079A430D9A1A982C92358`
  - `backend/quantum_runtime_state.db`:
    `11126BB47511A3B5DDFA033369CC5CCF970C1F3E930697E66148F6DD376873CD`
- Check with:
  `Get-FileHash backend\quantum_signals.db, backend\quantum_runtime_state.db -Algorithm SHA256`

### 2.11 Verified build & test commands

- Environment: JDK 21 (`java -version` verified), Gradle wrapper 9.3.1
  (`gradle/wrapper/gradle-wrapper.properties`), `compileSdk 36`, `minSdk 24`,
  `targetSdk 36` (`app/build.gradle.kts`).
- Android unit tests:
  `.\gradlew.bat testDebugUnitTest`
- Android lint:
  `.\gradlew.bat lintDebug`
- Python backend tests (run from repo root; `pytest.ini` sets
  `pythonpath = .` and `testpaths = backend`):
  `python -m pytest`
  (e.g. `python -m pytest backend/test_fee_parity.py` for one file)

---

## Section 3: Reuse Guide for Other Projects

Copy this file into the target repository root, keep Section 1 intact as the universal standard, and replace Section 2 with that project's verified domain invariants (`file:line` evidence) and build/test commands.
Re-verify every path, symbol, hash, and command against the new repo before writing; never carry QuantPulse-specific constants into another project.
Where the project adds `docs/fix/STATE.md` and `docs/fix/DECISIONS.md`, read both before resuming work and update them after every work package.
