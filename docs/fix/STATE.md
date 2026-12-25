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
