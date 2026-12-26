"""
TAHAP 4 — Audit Keamanan Live Gate, State Sinkronisasi, Fail-Closed End-to-End,
dan Pengetatan Validasi Fencing Token (ID 4.0, 4.1, 4.2).

Semua test bersifat offline/mock (ENABLE_LIVE_VPS_EXECUTION tetap False kecuali
di-patch sementara khusus untuk memverifikasi fail-closed boot tanpa DATABASE_URL).
Tidak pernah menyentuh backend/quantum_signals.db atau backend/quantum_runtime_state.db.
"""

from __future__ import annotations

import asyncio
import json
import os
import tempfile
import types
import unittest
from unittest import mock

from backend.engine import exchange_adapters as ex_mod
from backend.engine import postgres_state_store as pg_mod
from backend.engine.exchange_adapters import (
    ExchangeAdapter,
    ExchangeAdapterError,
    ExchangeHttpClient,
    MAKER_FIRST_LIVE_GATE_ENABLED,
    OrderBookSnapshot,
    OrderExecutionResult,
    TickerQuote,
    is_live_vps_execution_enabled,
    resolve_vps_runtime_mode,
)
from backend.engine.postgres_state_store import (
    DEFAULT_STATE_KEY,
    LoadResult,
    PostgresStateStore,
)
import backend.quantum_quant_api as api_mod


class _FakeCursor:
    def __init__(self, state: dict) -> None:
        self._state = state
        self._last_row = None

    def __enter__(self) -> "_FakeCursor":
        return self

    def __exit__(self, exc_type, exc, tb) -> bool:
        return False

    def execute(self, sql: str, params=None) -> None:
        self._state["queries"].append((sql.strip(), params))
        low = sql.strip().lower()
        if low.startswith("select owner_id, fencing_token"):
            self._last_row = self._state.get("lease_row")
        elif "insert into bot_state_store" in low:
            self._state["upserts"] += 1
            self._state["last_upsert"] = params
            self._last_row = None
        else:
            self._last_row = None

    def fetchone(self):
        return self._last_row


class _FakeConn:
    def __init__(self, state: dict) -> None:
        self._state = state

    def __enter__(self) -> "_FakeConn":
        return self

    def __exit__(self, exc_type, exc, tb) -> bool:
        return False

    def cursor(self) -> _FakeCursor:
        return _FakeCursor(self._state)

    def commit(self) -> None:
        self._state["commits"] += 1

    def rollback(self) -> None:
        self._state["rollbacks"] += 1


def _make_fake_pg(state: dict):
    return types.SimpleNamespace(connect=lambda *_args, **_kwargs: _FakeConn(state))


class _SpyAdapter(ExchangeAdapter):
    exchange_name = "BINANCE"

    def __init__(self, configured: bool = True) -> None:
        super().__init__(
            http_client=ExchangeHttpClient("BINANCE", transport=lambda *a, **k: (200, "{}")),
            api_key="TEST_KEY_ABCDEF1234" if configured else "",
            api_secret="TEST_SEC_XYZ9876543" if configured else "",
        )
        self.place_calls = 0

    def fetch_ticker(self, pair: str) -> TickerQuote:
        return TickerQuote("BINANCE", pair, 100_000.0, 99_990.0, 100_010.0, 1_700_000_000_000)

    def fetch_orderbook(self, pair: str, depth: int = 5) -> OrderBookSnapshot:
        return OrderBookSnapshot("BINANCE", pair, [(99_990.0, 1.0)], [(100_010.0, 1.0)], 1_700_000_000_000)

    def fetch_balances(self):
        return {"USDT": 1000.0}

    def place_spot_order(
        self,
        pair: str,
        side: str,
        order_type: str,
        quantity: float,
        price,
        client_order_id: str,
        post_only: bool = False,
    ) -> OrderExecutionResult:
        self.place_calls += 1
        raise AssertionError("place_spot_order must NEVER be called when live gate is disabled")

    def get_order_status(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        return OrderExecutionResult("BINANCE", pair, "BUY", "LIMIT", "CANCELED", "ACCEPTED", order_id, client_order_id)

    def cancel_order(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        return OrderExecutionResult("BINANCE", pair, "BUY", "LIMIT", "CANCELED", "ACCEPTED", order_id, client_order_id)


class TestTahap4SecurityAndStateAudit(unittest.TestCase):
    # ------------------------------------------------------------------
    # ID 4.0 — Pengetatan Fencing Token (must be exact match == cur_tok)
    # ------------------------------------------------------------------
    def test_fencing_token_rejects_stale_and_future_mismatched_tokens(self) -> None:
        state = {
            "queries": [],
            "upserts": 0,
            "commits": 0,
            "rollbacks": 0,
            "lease_row": ("worker-a", 5, False),
        }
        store = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
        with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=_make_fake_pg(state)):
            # Stale token (< cur_tok) MUST fail closed
            self.assertFalse(
                store.save_state_with_fencing_token({"execution_mode": "paper"}, "vps_bot", "worker-a", 4)
            )
            # Fabricated/future token (> cur_tok) MUST also fail closed
            self.assertFalse(
                store.save_state_with_fencing_token({"execution_mode": "paper"}, "vps_bot", "worker-a", 6)
            )
            self.assertEqual(state["upserts"], 0)
            # Exact active token (== cur_tok) MUST succeed
            self.assertTrue(
                store.save_state_with_fencing_token({"execution_mode": "paper"}, "vps_bot", "worker-a", 5)
            )
            self.assertEqual(state["upserts"], 1)

    def test_fencing_token_rejects_expired_wrong_owner_and_non_positive(self) -> None:
        expired_state = {
            "queries": [],
            "upserts": 0,
            "commits": 0,
            "rollbacks": 0,
            "lease_row": ("worker-a", 5, True),
        }
        wrong_owner_state = {
            "queries": [],
            "upserts": 0,
            "commits": 0,
            "rollbacks": 0,
            "lease_row": ("worker-b", 5, False),
        }
        store = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
        with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=_make_fake_pg(expired_state)):
            self.assertFalse(
                store.save_state_with_fencing_token({"execution_mode": "paper"}, "vps_bot", "worker-a", 5)
            )
            self.assertEqual(expired_state["upserts"], 0)
        with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=_make_fake_pg(wrong_owner_state)):
            self.assertFalse(
                store.save_state_with_fencing_token({"execution_mode": "paper"}, "vps_bot", "worker-a", 5)
            )
            self.assertEqual(wrong_owner_state["upserts"], 0)
        self.assertFalse(
            store.save_state_with_fencing_token({"execution_mode": "paper"}, "vps_bot", "worker-a", 0)
        )
        self.assertFalse(
            store.save_state_with_fencing_token({"execution_mode": "paper"}, "vps_bot", "worker-a", -3)
        )

    # ------------------------------------------------------------------
    # ID 4.1 — Live Gate, Invariants & Backend TradeOnlySecurityGuard
    # ------------------------------------------------------------------
    def test_invariants_and_live_gate_flag_values(self) -> None:
        self.assertFalse(MAKER_FIRST_LIVE_GATE_ENABLED)
        spy = _SpyAdapter(configured=True)
        adapters = {"BINANCE": spy, "INDODAX": spy, "HTX": spy}
        for val in ("", "false", "0", "1", "yes", "FALSE"):
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": val}, clear=False):
                self.assertFalse(is_live_vps_execution_enabled())
                mode, reason = resolve_vps_runtime_mode("live_spot", "BINANCE", adapters)
                self.assertEqual(mode, "live_blocked_no_credentials")
                self.assertIn("ENABLE_LIVE_VPS_EXECUTION=true", reason)

    def test_live_boot_fails_closed_without_db_or_on_load_error(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "rt.db")
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true", "DATABASE_URL": ""}, clear=False):
                with self.assertRaises(RuntimeError) as ctx:
                    api_mod.VpsBotRuntime(db_path=db_path, database_url="")
                self.assertIn("DATABASE_URL", str(ctx.exception))

            failing_pg = mock.MagicMock()
            failing_pg.is_enabled = True
            failing_pg.load_state_result.return_value = LoadResult(status="ERROR", error="connection refused")
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true"}, clear=False):
                with self.assertRaises(RuntimeError) as ctx2:
                    api_mod.VpsBotRuntime(db_path=db_path, pg_store=failing_pg)
                self.assertIn("fail-closed", str(ctx2.exception).lower())

    def test_close_position_and_tick_block_live_orders_when_gate_disabled(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "rt.db")
            spy = _SpyAdapter(configured=True)
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "false", "DATABASE_URL": ""}, clear=False):
                rt = api_mod.VpsBotRuntime(
                    db_path=db_path,
                    adapters={"BINANCE": spy, "INDODAX": spy, "HTX": spy},
                    database_url="",
                )
                rt.execution_mode = "live_spot"
                rt.config["target_exchange"] = "BINANCE"
                rt.config["active_pairs"] = ["BTC/USDT"]
                rt.bot_running = True
                cycle, status = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-live-gate-test",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    reason="test live cycle",
                    market_regime="STRONG_BULLISH",
                    structural_4h_classification="STRONG_BULLISH",
                    has_15m_60m_bullish_reversal=True,
                )
                self.assertIsNotNone(cycle, msg=f"Expected live cycle created, got status={status}")
                with self.assertRaises(api_mod.LiveSpotCloseForbidden):
                    rt.close_position_atomic(cycle.cycle_id, best_bid_price=55_000.0)
                self.assertEqual(spy.place_calls, 0)

                rt.last_market_context = {
                    "exchange": "BINANCE",
                    "pair": "BTC/USDT",
                    "price": 55_000.0,
                    "pair_prices": {"BINANCE|BTC/USDT": 55_000.0},
                    "market_regime": "STRONG_BULLISH",
                    "structural_4h_classification": "STRONG_BULLISH",
                    "has_15m_60m_bullish_reversal": True,
                }
                rt.run_background_tick(now_ms=1_700_000_010_000)
                self.assertEqual(spy.place_calls, 0)

    def test_trade_only_security_guard_blocks_forbidden_requests_and_allows_spot(self) -> None:
        calls = []

        def spy_transport(method, url, headers, body, timeout):
            calls.append((method, url, body))
            return 200, '{"ok": true}'

        client = ExchangeHttpClient("BINANCE", transport=spy_transport)

        blocked_cases = [
            ("POST", "https://evil.example.com/api/v3/order", None),
            ("POST", "https://api.binance.com/sapi/v1/capital/withdraw/apply", None),
            ("POST", "https://api.binance.com/sapi/v1/asset/transfer", None),
            ("POST", "https://fapi.binance.com/fapi/v1/order", None),
            ("POST", "https://api.binance.com/sapi/v1/margin/borrow", None),
            ("GET", "https://api.binance.com/sapi/v1/sub-account/list", None),
            ("POST", "https://api.huobi.pro/v1/dw/withdraw/api/create", None),
            ("POST", "https://indodax.com/tapi", b"method=withdrawCoin&coin=btc&timestamp=1"),
            ("POST", "https://indodax.com/tapi", b"method=transfer&coin=btc&timestamp=1"),
        ]
        for method, url, body in blocked_cases:
            with self.assertRaises(ExchangeAdapterError, msg=f"Should block {method} {url} {body}"):
                client.request_json(method, url, body=body, retry_on_error=False)
        self.assertEqual(len(calls), 0, "Transport must never be called for forbidden requests")

        # Valid spot requests must still pass through
        res1 = client.request_json("GET", "https://api.binance.com/api/v3/ticker/price?symbol=BTCUSDT", retry_on_error=False)
        res2 = client.request_json("POST", "https://indodax.com/tapi", body=b"method=trade&pair=btc_idr", retry_on_error=False)
        self.assertEqual(res1, {"ok": True})
        self.assertEqual(res2, {"ok": True})
        self.assertEqual(len(calls), 2)

    # ------------------------------------------------------------------
    # ID 4.2 — Redaction, PENYELESAIAN_PENDING_MANUAL & Namespace Separation
    # ------------------------------------------------------------------
    def test_snapshot_state_and_decision_logs_redact_secrets(self) -> None:
        fake_key = "BN_KEY_SUPERSECRET_987654"
        fake_sec = "BN_SEC_ULTRASECRET_123456"
        fake_tok = "QT_API_TOK_SECRET_555666"
        fake_db_pw = "NeonPwSecret_778899"
        fake_db_url = f"postgresql://neondb_owner:{fake_db_pw}@ep-host.neon.tech/neondb?sslmode=require"

        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "rt.db")
            env = {
                "ENABLE_LIVE_VPS_EXECUTION": "false",
                "DATABASE_URL": fake_db_url,
                "BINANCE_API_KEY": fake_key,
                "BINANCE_API_SECRET": fake_sec,
                "QUANTUM_API_TOKEN": fake_tok,
            }
            with mock.patch.dict(os.environ, env, clear=False):
                rt = api_mod.VpsBotRuntime(db_path=db_path, database_url="")
                rt.last_market_context = {
                    "message": f"upstream fail key={fake_key} db={fake_db_url}",
                }
                rt.record_heartbeat_error(
                    RuntimeError(f"boom secret={fake_sec} token={fake_tok} url={fake_db_url}")
                )
                rt._record_pending_order_atomic(
                    {
                        "client_order_id": "cid-redact-1",
                        "cycle_id": "cyc-1",
                        "exchange": "BINANCE",
                        "pair": "BTC/USDT",
                        "side": "BUY",
                        "order_type": "LIMIT",
                        "tranche_number": 1,
                        "price": 50_000.0,
                        "quantity": 0.01,
                        "status": "AMBIGUOUS",
                        "reason": f"timeout api_key={fake_key} api_secret={fake_sec}",
                    }
                )
                rt._log_decision_reason(
                    "BINANCE",
                    "BTC/USDT",
                    "TEST_ERR",
                    f"leak check {fake_key} {fake_sec} {fake_tok} {fake_db_url}",
                )
                rt.execution_logs.insert(
                    0,
                    rt._build_log_entry("BINANCE", "BTC/USDT", "ERR", f"raw {fake_sec} {fake_db_pw}", 1.0, "WARNING"),
                )
                snap_text = json.dumps(rt.snapshot_state())
                decisions_text = json.dumps(rt._decision_reasons)
                for secret in (fake_key, fake_sec, fake_tok, fake_db_pw, fake_db_url):
                    self.assertNotIn(secret, snap_text)
                    self.assertNotIn(secret, rt.last_heartbeat_error)
                    self.assertNotIn(secret, decisions_text)

    def test_manually_resolve_pending_order_records_audit_log_and_syncs_pg(self) -> None:
        fake_sec = "MANUAL_RESOLVE_SECRET_9911"
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "rt.db")
            fake_pg = mock.MagicMock()
            fake_pg.is_enabled = True
            fake_pg.load_state_result.return_value = LoadResult(status="NOT_FOUND")
            fake_pg.save_state_if_changed.return_value = True

            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "false", "BINANCE_API_SECRET": fake_sec}, clear=False):
                rt = api_mod.VpsBotRuntime(db_path=db_path, pg_store=fake_pg)
                rt._record_pending_order_atomic(
                    {
                        "client_order_id": "cid-stuck-1",
                        "cycle_id": "cyc-stuck",
                        "exchange": "BINANCE",
                        "pair": "BTC/USDT",
                        "side": "BUY",
                        "order_type": "LIMIT",
                        "tranche_number": 1,
                        "price": 51_000.0,
                        "quantity": 0.005,
                        "status": "AMBIGUOUS",
                        "reason": "timeout",
                    }
                )
                fake_pg.save_state_if_changed.reset_mock()

                ok, msg = rt.manually_resolve_pending_order_atomic(
                    "cid-stuck-1",
                    reason=f"Verified cancelled on exchange secret={fake_sec}",
                )
                self.assertTrue(ok)
                self.assertNotIn(fake_sec, msg)
                self.assertNotIn("cid-stuck-1", rt.pending_exchange_orders)
                self.assertEqual(len(rt._store.list_pending_orders()), 0)
                self.assertTrue(fake_pg.save_state_if_changed.called)

                top_log = rt.execution_logs[0]
                self.assertEqual(top_log["action"], "PENYELESAIAN_PENDING_MANUAL")
                self.assertEqual(top_log["status"], "WARNING")
                self.assertTrue(top_log["is_live_order"])
                self.assertIn("cid-stuck-1", top_log["detail_id"])
                self.assertNotIn(fake_sec, top_log["detail_id"])

                ok2, _ = rt.manually_resolve_pending_order_atomic("cid-does-not-exist", reason="x")
                self.assertFalse(ok2)

    def test_paper_and_live_namespace_separation_and_cross_mode_guard(self) -> None:
        self.assertEqual(DEFAULT_STATE_KEY, "vps_runtime_state")
        self.assertEqual(pg_mod.resolve_state_key_for_mode("paper"), "vps_runtime_state:paper")
        self.assertEqual(pg_mod.resolve_state_key_for_mode("live_spot"), "vps_runtime_state:live_spot")
        self.assertEqual(pg_mod.resolve_state_key_for_mode("live_spot_trade_only"), "vps_runtime_state:live_spot")
        self.assertNotEqual(
            pg_mod.resolve_state_key_for_mode("paper"),
            pg_mod.resolve_state_key_for_mode("live_spot"),
        )

        state = {
            "queries": [],
            "upserts": 0,
            "commits": 0,
            "rollbacks": 0,
            "lease_row": ("worker-a", 3, False),
        }
        paper_store = PostgresStateStore(
            database_url="postgresql://user:pass@localhost/db",
            state_key=pg_mod.resolve_state_key_for_mode("paper"),
        )
        live_store = PostgresStateStore(
            database_url="postgresql://user:pass@localhost/db",
            state_key=pg_mod.resolve_state_key_for_mode("live_spot"),
        )
        with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=_make_fake_pg(state)):
            # Cross-mode writes MUST be rejected in both save methods
            self.assertFalse(paper_store.save_state_if_changed({"execution_mode": "live_spot"}))
            self.assertFalse(live_store.save_state_if_changed({"execution_mode": "paper"}))
            self.assertFalse(
                paper_store.save_state_with_fencing_token({"execution_mode": "live_spot"}, "vps_bot", "worker-a", 3)
            )
            self.assertFalse(
                live_store.save_state_with_fencing_token({"execution_mode": "paper"}, "vps_bot", "worker-a", 3)
            )
            self.assertEqual(state["upserts"], 0)

            # Matching-mode writes succeed
            self.assertTrue(paper_store.save_state_if_changed({"execution_mode": "paper"}))
            self.assertTrue(live_store.save_state_if_changed({"execution_mode": "live_spot"}))
            self.assertEqual(state["upserts"], 2)

    def test_http_routes_redact_secrets_on_error_and_require_auth_for_manual_resolve(self) -> None:
        if api_mod.app is None:
            self.skipTest("FastAPI not installed")
        fake_sec = "ROUTE_ERR_SECRET_112233"
        fake_db_pw = "RouteDbPw_445566"
        route_map = {r.path: r.endpoint for r in api_mod.app.routes if hasattr(r, "path")}
        self.assertIn("/api/bot/pending/resolve-manual", route_map)

        fake_req = types.SimpleNamespace(client=types.SimpleNamespace(host="127.0.0.1"))
        with mock.patch.dict(
            os.environ,
            {
                "QUANTUM_API_TOKEN": "valid-tok-1234",
                "BINANCE_API_SECRET": fake_sec,
                "DATABASE_URL": f"postgresql://u:{fake_db_pw}@h/db",
            },
            clear=False,
        ):
            # Missing/invalid token must return 401
            with self.assertRaises(api_mod.HTTPException) as unauth_ctx:
                asyncio.run(
                    route_map["/api/bot/pending/resolve-manual"](
                        fake_req,
                        {"client_order_id": "cid-1", "reason": "ok"},
                        x_api_token="wrong-token",
                    )
                )
            self.assertEqual(unauth_ctx.exception.status_code, 401)

            # Error detail from /api/state must redact secrets without touching DB/DNS or _LazyVpsRuntime internals
            fake_runtime = types.SimpleNamespace(
                snapshot_state=mock.MagicMock(
                    side_effect=ValueError(f"bad state secret={fake_sec} pw={fake_db_pw}")
                )
            )
            with mock.patch.object(api_mod, "_VPS_RUNTIME", fake_runtime):
                with self.assertRaises(api_mod.HTTPException) as err_ctx:
                    asyncio.run(
                        route_map["/api/state"](
                            fake_req,
                            x_api_token="valid-tok-1234",
                        )
                    )
                self.assertEqual(err_ctx.exception.status_code, 400)
                self.assertNotIn(fake_sec, str(err_ctx.exception.detail))
                self.assertNotIn(fake_db_pw, str(err_ctx.exception.detail))


if __name__ == "__main__":
    unittest.main()
