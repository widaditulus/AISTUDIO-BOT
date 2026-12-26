"""
Regression tests for PAPER virtual balance persistence endpoint (`POST /api/paper/balance`
and `VpsBotRuntime.update_paper_balance_atomic`).

Verifies:
a) Updating PAPER virtual balances (including reset to 0, 0) persists to SQLite + Neon
   `bot_state_store` (`save_state_if_changed`) and reflects immediately in `snapshot_state()` / `/api/state`.
b) Invalid inputs (negative, NaN, Infinity, -Infinity, bool, None, missing keys, non-numeric)
   are rejected with ValueError / HTTP 400.
c) LIVE / `live_spot` state is strictly isolated and rejected with LiveSpotResetForbidden / HTTP 409.
d) Repeating identical values respects diff-only writes (no redundant Neon upsert).
"""

from __future__ import annotations

import asyncio
import math
import os
import tempfile
import types
import unittest
from unittest import mock

from backend.engine import postgres_state_store as pg_mod
from backend.engine.postgres_state_store import LoadResult, PostgresStateStore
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
        low = sql.strip().lower()
        if "insert into bot_state_store" in low:
            self._state["upserts"] += 1
            self._state["last_upsert"] = params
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


class TestPaperBalanceEndpoint(unittest.TestCase):
    def _make_runtime(self, tmp_dir: str, pg_state: dict):
        db_path = os.path.join(tmp_dir, "runtime.db")
        pg_store = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
        fake_pg = types.SimpleNamespace(connect=lambda *_args, **_kwargs: _FakeConn(pg_state))
        return db_path, pg_store, fake_pg

    def test_update_and_reset_paper_balance_persists_and_respects_diff_only(self) -> None:
        pg_state = {"upserts": 0, "commits": 0, "last_upsert": None}
        with tempfile.TemporaryDirectory() as tmp:
            db_path, pg_store, fake_pg = self._make_runtime(tmp, pg_state)
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "false"}, clear=False), mock.patch.object(
                pg_mod, "_resolve_psycopg", return_value=fake_pg
            ):
                rt = api_mod.VpsBotRuntime(db_path=db_path, pg_store=pg_store)
                out = rt.update_paper_balance_atomic({"usdt": 2500.5, "idr": 25_000_000})
                self.assertEqual(out["usdt_available"], 2500.5)
                self.assertEqual(out["idr_available"], 25_000_000.0)
                self.assertEqual(out["usdt_initial_capital"], 2500.5)
                self.assertEqual(out["idr_initial_capital"], 25_000_000.0)
                self.assertEqual(pg_state["upserts"], 1)

                snap = rt.snapshot_state()
                self.assertEqual(snap["wallets"]["usdt_available"], 2500.5)
                self.assertEqual(snap["wallets"]["idr_available"], 25_000_000.0)

                # Identical payload must NOT trigger a redundant DB write (diff-only)
                rt.update_paper_balance_atomic({"usdt": 2500.5, "idr": 25_000_000})
                self.assertEqual(pg_state["upserts"], 1)

                # Reset to 0 persists and reflects immediately in /api/state snapshot
                out_zero = rt.update_paper_balance_atomic({"usdt": 0, "idr": 0})
                self.assertEqual(out_zero["usdt_available"], 0.0)
                self.assertEqual(out_zero["idr_available"], 0.0)
                self.assertEqual(pg_state["upserts"], 2)

                snap_zero = rt.snapshot_state()
                self.assertEqual(snap_zero["wallets"]["usdt_available"], 0.0)
                self.assertEqual(snap_zero["wallets"]["idr_available"], 0.0)

                # Verify SQLite persistence survives restart (no PG snapshot loaded)
                rt_reloaded = api_mod.VpsBotRuntime(db_path=db_path, database_url="")
                snap_reloaded = rt_reloaded.snapshot_state()
                self.assertEqual(snap_reloaded["wallets"]["usdt_available"], 0.0)
                self.assertEqual(snap_reloaded["wallets"]["idr_available"], 0.0)

    def test_invalid_paper_balance_payloads_rejected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "runtime.db")
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "false"}, clear=False):
                rt = api_mod.VpsBotRuntime(db_path=db_path, database_url="")
                initial = dict(rt.wallets)

                invalid_payloads = [
                    {"usdt": -1, "idr": 0},
                    {"usdt": 100, "idr": -50},
                    {"usdt": float("nan"), "idr": 0},
                    {"usdt": float("inf"), "idr": 0},
                    {"usdt": 0, "idr": float("-inf")},
                    {"usdt": "NaN", "idr": 0},
                    {"usdt": "Infinity", "idr": 0},
                    {"usdt": True, "idr": 0},
                    {"usdt": 0, "idr": False},
                    {"usdt": None, "idr": 0},
                    {"usdt": "abc", "idr": 0},
                    {"usdt": "", "idr": 0},
                    {"usdt": 100},
                    {"idr": 100},
                    {"usdt": {"v": 1}, "idr": 0},
                    {"usdt": [1], "idr": 0},
                ]
                for bad in invalid_payloads:
                    with self.assertRaises(ValueError, msg=f"Should reject payload: {bad}"):
                        rt.update_paper_balance_atomic(bad)

                self.assertEqual(rt.wallets, initial)

    def test_live_spot_state_is_strictly_isolated(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "runtime.db")
            pg_mock = mock.MagicMock()
            pg_mock.is_enabled = True
            pg_mock.load_state_result.return_value = LoadResult(status="NOT_FOUND")
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "false"}, clear=False):
                rt = api_mod.VpsBotRuntime(db_path=db_path, pg_store=pg_mock)
                rt.execution_mode = "live_spot"
                rt.wallets["usdt_available"] = 777.0
                rt.wallets["idr_available"] = 9_999_999.0
                rt.live_stats["realized_net_pnl_usdt"] = 12.34
                before_wallets = dict(rt.wallets)
                before_live_stats = dict(rt.live_stats)

                with self.assertRaises(api_mod.LiveSpotResetForbidden):
                    rt.update_paper_balance_atomic({"usdt": 0, "idr": 0})

                self.assertEqual(rt.wallets, before_wallets)
                self.assertEqual(rt.live_stats, before_live_stats)
                pg_mock.save_state_if_changed.assert_not_called()

    def test_http_endpoint_paper_balance_and_error_codes(self) -> None:
        if api_mod.app is None:
            self.skipTest("FastAPI not installed")
        route_map = {r.path: r.endpoint for r in api_mod.app.routes if hasattr(r, "path")}
        self.assertIn("/api/paper/balance", route_map)

        fake_req = types.SimpleNamespace(client=types.SimpleNamespace(host="127.0.0.1"))
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "http_rt.db")
            with mock.patch.dict(
                os.environ,
                {"ENABLE_LIVE_VPS_EXECUTION": "false", "QUANTUM_API_TOKEN": "tok-paper-1234", "DATABASE_URL": ""},
                clear=False,
            ):
                rt = api_mod.VpsBotRuntime(db_path=db_path, database_url="")
                with mock.patch.object(api_mod, "_VPS_RUNTIME", rt):
                    res = asyncio.run(
                        route_map["/api/paper/balance"](
                            fake_req,
                            {"usdt": 1234.5, "idr": 5_000_000},
                            x_api_token="tok-paper-1234",
                        )
                    )
                    self.assertTrue(res["ok"])
                    self.assertEqual(res["wallets"]["usdt_available"], 1234.5)
                    self.assertEqual(res["state"]["wallets"]["idr_available"], 5_000_000.0)

                    # Negative value returns HTTP 400
                    with self.assertRaises(api_mod.HTTPException) as bad_ctx:
                        asyncio.run(
                            route_map["/api/paper/balance"](
                                fake_req,
                                {"usdt": -5, "idr": 0},
                                x_api_token="tok-paper-1234",
                            )
                        )
                    self.assertEqual(bad_ctx.exception.status_code, 400)

                    # Non-finite value returns HTTP 400
                    with self.assertRaises(api_mod.HTTPException) as nan_ctx:
                        asyncio.run(
                            route_map["/api/paper/balance"](
                                fake_req,
                                {"usdt": math.nan, "idr": 0},
                                x_api_token="tok-paper-1234",
                            )
                        )
                    self.assertEqual(nan_ctx.exception.status_code, 400)

                    # live_spot mode returns HTTP 409 without modifying LIVE wallets
                    rt.execution_mode = "live_spot"
                    before_live = dict(rt.wallets)
                    with self.assertRaises(api_mod.HTTPException) as live_ctx:
                        asyncio.run(
                            route_map["/api/paper/balance"](
                                fake_req,
                                {"usdt": 0, "idr": 0},
                                x_api_token="tok-paper-1234",
                            )
                        )
                    self.assertEqual(live_ctx.exception.status_code, 409)
                    self.assertEqual(rt.wallets, before_live)


if __name__ == "__main__":
    unittest.main()
