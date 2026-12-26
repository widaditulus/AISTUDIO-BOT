# STATE

- Status: **SIMULATION-ONLY / Audit Remediation Complete — Pending Device Verification** (`K1`–`K4`, `T1`–`T5`, pembersihan impor Python, tinjauan SQL B608, dan dokumentasi batas Doze/FGS SELESAI).
- Baseline Fase 0: Android **546 passed, 0 failed**, Lint **0 error / 55 warning**, Python `pytest` **BLOCKED** (`No module named pytest`).
- Hasil Fase 2 Trade History Sync: suite penuh **659 passed, 0 failed, 0 errors, 0 skipped** (111 XML); Lint **0 error / 54 warning**.
- Hasil terakhir (Audit Remediation K1–K4 & T1–T5):
  - Android: `./gradlew :app:testDebugUnitTest` → **668 passed, 0 failed, 0 errors, 0 skipped** (`AuditRemediationTest` 9/9 passed); `./gradlew :app:lintDebug` → **0 error / 55 warning**.
  - Python: `python3 -m unittest` (8 suite) → **47 ran, OK (1.698s)**; AST unused-import check → **0 unused imports**; `python3 -m py_compile backend/test_wp11_backend_hardening.py` → OK. `pytest`/`ruff`/`bandit` **BLOCKED** (modul tidak terpasang di container).
- Branch: **BLOCKED** — workspace snapshot tidak memiliki direktori `.git` (`fatal: not a git repository`), sehingga branch `fix/audit-full-remediation`, commit, dan push ke `origin` tidak dapat dijalankan di container ini.
- Invarian tetap (8/8 utuh): Spot-only, `MakerFirstLiveGate.ENABLED = false`, `NO_LOSS_SELL +0,80%`, `SO 20/20/30/30`, `Antri 40/40/20`, `BOT_MACRO_TIMEFRAME = D1`, `MAX_EXTENSION_FROM_SWING_LOW_ATR = 1.5`, `TradeOnlySecurityGuard` penuh.
- Batasan Android Doze / Foreground Service: didokumentasikan pada `BotTradingForegroundService.kt`; watchdog heartbeat 60s memicu notifikasi `LiveGuardAlertPolicy.Reason.HEARTBEAT_STALE` bila evaluasi posisi tertunda ≥ 3 menit di mode `LIVE_SPOT_TRADE_ONLY` (throttle 5 menit).
- **BELUM DIVERIFIKASI DI PERANGKAT FISIK (`32dbda36`)** — uji UI 360dp/font 1.3x/mode gelap, perilaku Doze/optimasi baterai OEM, dan uji smoke live kecil wajib dilakukan langsung pada perangkat fisik.

## Stage 1 Runtime Wiring (`backend/`) — VERIFIED (2026-12-26)
- `backend/quantum_quant_api.py`:
  - `self._order_lock` (`:1953`), `_is_leader`/`_last_lease_token`/`_pg_sync_failed` (`:1960-1964`).
  - `NotLeaderError` (`:1345`) — dipetakan ke HTTP `409` pada route mutasi (`/api/bot/close-position`, `/api/bot/start`, `/api/bot/stop`, `/api/bot/emergency-stop`, `/api/bot/config`, `/api/bot/pending/resolve-manual` pada `:4753`, `:4798`, `:4815`, `:4837`, `:4874`, `:4920`).
  - `_apply_pg_snapshot_locked` (`:2163`), `_ensure_leader_lease_and_reload` (`:2231`), `_require_live_leader_before_mutation` (`:2261`) — memperpanjang lease 30s dan reload state dari Neon saat instance baru menjadi leader / setelah leader lain menyela; mutasi state live di non-leader ditolak dengan `NotLeaderError` (HTTP 409).
  - `_is_pg_write_blocked` (`:2270`) & `_sync_pg_if_changed` (`:2273`) — mode `live_spot` **selalu** menulis lewat `save_state_with_fencing_token` (tidak pernah `save_state_if_changed`), menolak tulis non-leader, dan menandai `_pg_sync_failed` saat gagal.
  - `_next_sell_client_order_id_locked` (`:2973`) & `_book_partial_sell_fill_atomic` (`:2999`) — partial SELL (`CANCELED`/`EXPIRED`/`REJECTED` dengan `filled_qty > 0`) mengurangi qty posisi, membukukan PnL & fee **sekali saja** (idempoten via `has_idempotency_key`), menghapus pending, dan memakai suffix attempt baru (`:2`, dst.) agar sisa qty tetap dapat dijual.
  - `execute_order` (`:3203`) — **satu-satunya** pemanggilan `place_spot_order` di file ini (`:3234`), memakai `self._order_lock` tanpa menahan `self._lock` selama I/O jaringan; urutan: cek blok tulis → perbarui lease & reload jika baru menjadi leader → simpan `SUBMITTING` ke SQLite & Neon via `save_state_with_fencing_token` → baru POST.
  - Step 0b/0c & guard saldo live di `_run_background_tick_impl` (`:3520`, Step 0c `:3542`, `live_balance_sync_ok` `:3581-3622`, `:3826`, `:3921`) — lease diperiksa/diperpanjang di **setiap** tick live (termasuk idle `bot_running=False`) dengan reload state saat takeover; gagal `fetch_balances()` (`Exception` atau non-`dict`) memblokir semua order BUY (`LIVE_BUY_BLOCKED_BALANCE_ERROR`, fail-closed tanpa crash).
- `backend/engine/postgres_state_store.py`: `SELECT owner_id, fencing_token, (expires_at < NOW()) AS expired FROM leader_lease WHERE lease_key = %s FOR UPDATE;` (`:387`), validasi ketat `int(fencing_token) != cur_tok` (`:402`), `_write_blocked_due_to_error` dibersihkan saat upsert sukses (`:411`, `:480`).
- Verifikasi:
  - `python3 -m unittest backend/test_stage1_runtime_wiring.py -v`:
    - **RED (sebelum perbaikan):** `Ran 18 tests in 0.261s — FAILED (failures=4)` (`test_item1_lease_renewed_every_tick_even_without_orders_and_old_leader_reloads`, `test_item2_live_writes_always_fenced_and_non_leader_config_rejected_without_wiping_positions`, `test_item3_partial_sell_books_pnl_fee_once_and_remaining_qty_can_be_sold`, `test_item4_balance_fetch_failure_blocks_live_buy_orders`).
    - **GREEN (sesudah perbaikan):** `Ran 18 tests in 0.335s — OK`.
  - Full 16-file backend unittest suite → **Ran 110 tests in 5.361s — OK (skipped=2)** (`fastapi` tidak terpasang).
  - `grep -n "place_spot_order" backend/quantum_quant_api.py` → `3234:            res = adapter.place_spot_order(` (tepat 1 baris).
  - `sha256sum backend/quantum_signals.db` → `3cd8e14cb2aec0606158a1bee812872694bb6118293d86dbf29e1974a0273cb7` (utuh).
  - Catatan: `ENABLE_LIVE_VPS_EXECUTION` tetap `False` di kode sumber (`is_live_vps_execution_enabled()` membandingkan env); `pytest`/`ruff`/`fastapi` tidak terpasang di container ini.


