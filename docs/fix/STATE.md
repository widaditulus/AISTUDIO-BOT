# STATE

- Status: `WP1 [P0]`–`WP5 [P0]`, `WP6 [P1]`–`WP14 [P2]`, `WP15b`–`WP17b`, rekonsiliasi Indodax/`positionId` SO, `WP18 — Hardening Pra-Live`, `WP19 PR-A — Keamanan Order`, `WP19 PR-B — Integritas State`, `WP19 PR-C — Integritas Data & Modal`, `WP20 — Strategy Tuning`, `WP21 PR-D — Pre-Live Blocker Fix`, , `Fase 1 — Trade History Sync (Read-Only Detection)`, dan `Fase 2 — Trade History Sync (Adopsi & Abaikan)` SELESAI.
- Baseline Fase 0: Android **546 passed, 0 failed**, Lint **0 error / 55 warning**, Python `pytest` **BLOCKED** (`No module named pytest`).
- Hasil terakhir (Fase 2 Trade History Sync): suite penuh **659 passed, 0 failed, 0 errors, 0 skipped** (111 XML files); Lint **0 error / 54 warning**.
- Branch: `cursor/trade-history-sync-phase2-adopt` (base snapshot Fase 1 di repo subfolder; remote `https://github.com/widaditulus/OpenCode-BOT-Trading.git`).
- Invarian tetap: `MakerFirstLiveGate.ENABLED = false`, NO_LOSS_SELL +0,80%, SO 2–4 20/20/30/30, Antri Beli 40/40/20, `BOT_MACRO_TIMEFRAME = D1`, `MAX_EXTENSION_FROM_SWING_LOW_ATR = 1.5`, `SpotOnlyFuturesPurgeTest`, denylist `TradeOnlySecurityGuard`, DB produksi.
- WP19 PR-C: timeframe yang gagal diunduh tetap kosong dan `isDataValid = false` (tanpa substitusi TF lain); entry BUY baru diblokir bila makro D1 tidak tersedia; Antri Beli 40/40/20 memakai basis `free + reservasi Antri pair yang sama`.
- APK debug terbaru: 25.983.412 byte (24,78 MB), SHA-256 `E8B29C6CF365D1A2F9BCE10FA9D31DF9C2EF0DDCB7C731DF91CE2DF4730A2AF1`; install ke device **BLOCKED** (adb tanpa device).
- **BELUM DIVERIFIKASI VISUAL (360dp, font 1.3x, mode gelap)** karena container tidak memiliki emulator/device fisik.
