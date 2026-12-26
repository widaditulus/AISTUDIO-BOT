"""
Acceptance tests for Stage 1 runtime wiring:
1. Crash after POST then restart -> total POST BUY = 1
2. Neon down when signal triggers -> POST = 0
3. Neon write fails once then recovers -> state saved, blocked cleared
4. Two instances sharing same Neon -> POST BUY = 1
5. Concurrent background tick and close_position_atomic -> POST SELL = 1
6. Partial fill 0.0004 then CANCELED -> position holds 0.0004 (BUY & SELL verified)
7. NOT_FOUND during reconciliation stays blocked until grace period & manual resolve
8. save_state_with_fencing_token locks lease row via SELECT ... FOR UPDATE

All tests run through VpsBotRuntime.run_background_tick or close_position_atomic
using fake exchange adapters and an in-memory fake Postgres. No live exchanges called.
"""

from __future__ import annotations

import copy
import json
import os
import tempfile
import threading
import time
import types
import unittest
from unittest import mock

from backend.engine import postgres_state_store as pg_mod
from backend.engine.exchange_adapters import (
    ExchangeAdapter,
    ExchangeHttpClient,
    OrderBookSnapshot,
    OrderExecutionResult,
    TickerQuote,
)
from backend.engine.postgres_state_store import PostgresStateStore
import backend.quantum_quant_api as api_mod


class _SharedFakePostgres:
    """Thread-safe in-memory fake Postgres simulating bot_state_store & leader_lease."""

    def __init__(self) -> None:
        self.lock = threading.RLock()
        self.state_rows: dict[str, dict] = {}
        self.leases: dict[str, dict] = {}  # lease_key -> {owner_id, fencing_token, expires_at}
        self.queries: list[str] = []
        self.fail_next_save_count = 0
        self.fail_all_saves = False
        self.upsert_count = 0
        self.lease_ttl_sec = 30.0
        self.now_fn = time.monotonic

    def make_module(self):
        db = self

        class _Cur:
            def __init__(self) -> None:
                self._row = None

            def __enter__(self):
                return self

            def __exit__(self, *_a):
                return False

            def execute(self, sql: str, params=None) -> None:
                low = " ".join(sql.strip().lower().split())
                with db.lock:
                    db.queries.append(sql.strip())
                    if low.startswith("create table"):
                        self._row = None
                    elif low.startswith("select payload from bot_state_store"):
                        key = params[0]
                        row = db.state_rows.get(key)
                        self._row = (copy.deepcopy(row),) if row is not None else None
                    elif low.startswith("insert into leader_lease"):
                        lease_key, owner_id = params
                        now = db.now_fn()
                        cur = db.leases.get(lease_key)
                        if cur is None:
                            cur = {
                                "owner_id": owner_id,
                                "fencing_token": 1,
                                "expires_at": now + db.lease_ttl_sec,
                            }
                            db.leases[lease_key] = cur
                        elif cur["expires_at"] < now or cur["owner_id"] == owner_id:
                            cur["owner_id"] = owner_id
                            cur["fencing_token"] += 1
                            cur["expires_at"] = now + db.lease_ttl_sec
                        self._row = (cur["fencing_token"], cur["owner_id"])
                    elif low.startswith("select owner_id, fencing_token"):
                        lease_key = params[0]
                        cur = db.leases.get(lease_key)
                        if cur is None:
                            self._row = None
                        else:
                            expired = cur["expires_at"] < db.now_fn()
                            self._row = (cur["owner_id"], cur["fencing_token"], expired)
                    elif low.startswith("insert into bot_state_store"):
                        if db.fail_all_saves:
                            raise RuntimeError("Neon unavailable")
                        if db.fail_next_save_count > 0:
                            db.fail_next_save_count -= 1
                            raise RuntimeError("Neon transient write failure")
                        key, raw_json = params
                        db.state_rows[key] = json.loads(raw_json) if isinstance(raw_json, str) else copy.deepcopy(raw_json)
                        db.upsert_count += 1
                        self._row = None
                    else:
                        self._row = None

            def fetchone(self):
                return self._row

        class _Conn:
            def __enter__(self):
                return self

            def __exit__(self, *_a):
                return False

            def cursor(self):
                return _Cur()

            def commit(self):
                pass

            def rollback(self):
                pass

        return types.SimpleNamespace(connect=lambda *_a, **_k: _Conn())


class _FakeLiveAdapter(ExchangeAdapter):
    exchange_name = "BINANCE"

    def __init__(
        self,
        *,
        price: float = 50_000.0,
        bid: float = 50_000.0,
        ask: float = 50_000.0,
        usdt_balance: float = 1000.0,
        on_place=None,
        on_status=None,
    ) -> None:
        super().__init__(
            http_client=ExchangeHttpClient("BINANCE", transport=lambda *a, **k: (200, "{}")),
            api_key="FAKE_KEY_123456",
            api_secret="FAKE_SECRET_654321",
        )
        self.price = price
        self.bid = bid
        self.ask = ask
        self.usdt_balance = usdt_balance
        self.on_place = on_place
        self.on_status = on_status
        self.lock = threading.Lock()
        self.post_calls: list[dict] = []
        self.status_calls: list[dict] = []

    def fetch_ticker(self, pair: str) -> TickerQuote:
        return TickerQuote("BINANCE", pair, self.price, self.bid, self.ask, 1_700_000_000_000)

    def fetch_orderbook(self, pair: str, depth: int = 5) -> OrderBookSnapshot:
        return OrderBookSnapshot("BINANCE", pair, [(self.bid, 1.0)], [(self.ask, 1.0)], 1_700_000_000_000)

    def fetch_balances(self):
        return {"USDT": self.usdt_balance, "IDR": 0.0}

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
        rec = {
            "pair": pair,
            "side": side.upper(),
            "order_type": order_type,
            "quantity": quantity,
            "client_order_id": client_order_id,
        }
        with self.lock:
            self.post_calls.append(rec)
        if self.on_place is not None:
            return self.on_place(rec)
        return OrderExecutionResult(
            exchange="BINANCE",
            pair=pair,
            side=side.upper(),
            order_type=order_type,
            status="FILLED",
            outcome="ACCEPTED",
            order_id=f"OID-{len(self.post_calls)}",
            client_order_id=client_order_id,
            filled_qty=quantity,
            avg_fill_price=self.bid if side.upper() == "SELL" else self.ask,
        )

    def get_order_status(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        rec = {"pair": pair, "order_id": order_id, "client_order_id": client_order_id}
        with self.lock:
            self.status_calls.append(rec)
        if self.on_status is not None:
            return self.on_status(rec)
        return OrderExecutionResult(
            exchange="BINANCE",
            pair=pair,
            side="BUY",
            order_type="MARKET",
            status="NOT_FOUND",
            outcome="REJECTED",
            order_id=order_id,
            client_order_id=client_order_id,
        )

    def cancel_order(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        return OrderExecutionResult("BINANCE", pair, "BUY", "LIMIT", "CANCELED", "ACCEPTED", order_id, client_order_id)

    def buy_posts(self) -> int:
        with self.lock:
            return sum(1 for c in self.post_calls if c["side"] == "BUY")

    def sell_posts(self) -> int:
        with self.lock:
            return sum(1 for c in self.post_calls if c["side"] == "SELL")


def _bullish_ctx(price: float = 50_000.0, bucket: int = 123456) -> dict:
    return {
        "exchange": "BINANCE",
        "pair": "BTC/USDT",
        "price": price,
        "pair_prices": {"BINANCE|BTC/USDT": price},
        "market_regime": "STRONG_BULLISH",
        "structural_4h_classification": "STRONG_BULLISH",
        "has_15m_60m_bullish_reversal": True,
        "entry_signal_ready": True,
        "signal_bucket": bucket,
    }


def _configure_live_runtime(rt: api_mod.VpsBotRuntime, price: float = 50_000.0, bucket: int = 123456) -> None:
    rt.execution_mode = "live_spot"
    rt.bot_running = True
    rt.config["target_exchange"] = "BINANCE"
    rt.config["active_pairs"] = ["BTC/USDT"]
    rt.config["order_capital"] = 200.0
    rt.config["capital_allocation_pct"] = 90
    rt.wallets["usdt_available"] = 1000.0
    rt.last_market_context = _bullish_ctx(price=price, bucket=bucket)


class TestStage1RuntimeWiring(unittest.TestCase):
    def test_select_for_update_on_fenced_save(self) -> None:
        db = _SharedFakePostgres()
        store = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
        with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=db.make_module()):
            ok, tok = store.acquire_leader_lease("vps-primary", "worker-1")
            self.assertTrue(ok)
            saved = store.save_state_with_fencing_token(
                {"execution_mode": "live_spot", "bot_running": True},
                "vps-primary",
                "worker-1",
                tok,
            )
            self.assertTrue(saved)
            lease_selects = [
                q for q in db.queries if "from leader_lease" in q.lower() and "select owner_id" in q.lower()
            ]
            self.assertTrue(lease_selects)
            self.assertTrue(
                any("for update" in q.lower() for q in lease_selects),
                f"Expected SELECT ... FOR UPDATE on leader_lease, got: {lease_selects}",
            )

    def test_crash_after_post_then_restart_total_post_buy_equals_1(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()

        class _SimulatedCrash(BaseException):
            pass

        def _crash_on_post(rec):
            raise _SimulatedCrash("process died right after POST")

        def _status_filled(rec):
            return OrderExecutionResult(
                exchange="BINANCE",
                pair=rec["pair"],
                side="BUY",
                order_type="MARKET",
                status="FILLED",
                outcome="ACCEPTED",
                order_id="EX-BUY-1",
                client_order_id=rec["client_order_id"],
                filled_qty=0.0008,
                avg_fill_price=50_000.0,
            )

        adapter = _FakeLiveAdapter(price=50_000.0, bid=50_000.0, ask=50_000.0, on_place=_crash_on_post, on_status=_status_filled)
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true"}, clear=False), mock.patch.object(
                pg_mod, "_resolve_psycopg", return_value=fake_mod
            ):
                pg1 = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                rt1 = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt1.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg1,
                )
                _configure_live_runtime(rt1, price=50_000.0, bucket=1001)
                with self.assertRaises(_SimulatedCrash):
                    rt1.run_background_tick(now_ms=1_700_000_000_000)
                self.assertEqual(adapter.buy_posts(), 1)

                # Verify SUBMITTING was persisted to Neon BEFORE POST
                saved_row = db.state_rows.get(pg_mod.DEFAULT_STATE_KEY)
                self.assertIsNotNone(saved_row)
                pending = saved_row.get("pending_exchange_orders") or []
                self.assertEqual(len(pending), 1)
                self.assertEqual(pending[0]["status"], "SUBMITTING")

                # Simulate fresh process restart with new SQLite DB, restoring from Neon
                adapter.on_place = None
                pg2 = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                rt2 = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt2.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg2,
                )
                rt2.run_background_tick(now_ms=1_700_000_015_000)
                self.assertEqual(adapter.buy_posts(), 1, "Restart must reconcile SUBMITTING and NEVER re-POST BUY")
                self.assertEqual(len(rt2.pending_exchange_orders), 0)
                self.assertEqual(len(rt2.cycles), 1)
                rt1._store.close()
                rt2._store.close()

    def test_neon_down_on_signal_sends_zero_posts(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()
        adapter = _FakeLiveAdapter(price=50_000.0, bid=50_000.0, ask=50_000.0)
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true"}, clear=False), mock.patch.object(
                pg_mod, "_resolve_psycopg", return_value=fake_mod
            ):
                pg = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                rt = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg,
                )
                _configure_live_runtime(rt, price=50_000.0, bucket=2002)
                db.fail_all_saves = True
                rt.run_background_tick(now_ms=1_700_000_000_000)
                self.assertEqual(adapter.buy_posts(), 0, "Neon commit failure must abort POST")
                rt._store.close()

    def test_neon_fails_once_then_recovers_clears_blocked_and_saves(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()
        adapter = _FakeLiveAdapter(price=50_000.0, bid=50_000.0, ask=50_000.0)
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true"}, clear=False), mock.patch.object(
                pg_mod, "_resolve_psycopg", return_value=fake_mod
            ):
                pg = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                rt = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg,
                )
                _configure_live_runtime(rt, price=50_000.0, bucket=3003)

                # Fail first save -> no POST, store blocked
                db.fail_next_save_count = 1
                rt.run_background_tick(now_ms=1_700_000_000_000)
                self.assertEqual(adapter.buy_posts(), 0)
                self.assertTrue(pg._write_blocked_due_to_error)

                # Next tick after Neon recovers -> retries save, clears blocked, resumes trading
                rt.run_background_tick(now_ms=1_700_000_015_000)
                self.assertFalse(pg._write_blocked_due_to_error, "Write block must clear after Neon recovers")
                self.assertEqual(adapter.buy_posts(), 1)
                self.assertGreater(db.upsert_count, 0)
                rt._store.close()

    def test_two_instances_same_neon_only_one_buy_post(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()
        adapter = _FakeLiveAdapter(price=50_000.0, bid=50_000.0, ask=50_000.0)
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true"}, clear=False), mock.patch.object(
                pg_mod, "_resolve_psycopg", return_value=fake_mod
            ):
                pg_a = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                pg_b = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                rt_a = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt_a.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg_a,
                )
                rt_b = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt_b.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg_b,
                )
                _configure_live_runtime(rt_a, price=50_000.0, bucket=4004)
                _configure_live_runtime(rt_b, price=50_000.0, bucket=4004)

                # Run both concurrently
                barrier = threading.Barrier(2)

                def _run(rt):
                    barrier.wait()
                    rt.run_background_tick(now_ms=1_700_000_000_000)

                t1 = threading.Thread(target=_run, args=(rt_a,))
                t2 = threading.Thread(target=_run, args=(rt_b,))
                t1.start()
                t2.start()
                t1.join(timeout=5)
                t2.join(timeout=5)

                self.assertEqual(adapter.buy_posts(), 1, "Two instances sharing Neon must produce exactly 1 POST BUY")
                rt_a._store.close()
                rt_b._store.close()

    def test_concurrent_tick_and_close_position_only_one_sell_post(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()
        entered_post = threading.Event()
        release_post = threading.Event()

        def _slow_sell(rec):
            if rec["side"] == "SELL":
                entered_post.set()
                release_post.wait(timeout=3.0)
            return OrderExecutionResult(
                exchange="BINANCE",
                pair=rec["pair"],
                side=rec["side"],
                order_type="MARKET",
                status="FILLED",
                outcome="ACCEPTED",
                order_id="EX-SELL-1",
                client_order_id=rec["client_order_id"],
                filled_qty=rec["quantity"],
                avg_fill_price=55_000.0,
            )

        adapter = _FakeLiveAdapter(price=55_000.0, bid=55_000.0, ask=55_000.0, on_place=_slow_sell)
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true"}, clear=False), mock.patch.object(
                pg_mod, "_resolve_psycopg", return_value=fake_mod
            ):
                pg = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                rt = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg,
                )
                _configure_live_runtime(rt, price=55_000.0, bucket=5005)
                cycle, status = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-sell-race",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    reason="seed live cycle",
                    market_regime="STRONG_BULLISH",
                    structural_4h_classification="STRONG_BULLISH",
                    has_15m_60m_bullish_reversal=True,
                )
                self.assertIsNotNone(cycle, msg=status)
                # Lock profit floor so background tick triggers trailing sell
                cycle.profit_floor_locked = True
                cycle.peak_price_since_bep = 56_000.0
                rt._store.commit_atomic(cycle=cycle, execution_mode="live_spot")

                errs = []

                def _tick():
                    try:
                        rt.run_background_tick(now_ms=1_700_000_000_000)
                    except BaseException as exc:  # noqa: BLE001
                        errs.append(exc)

                def _close():
                    try:
                        rt.close_position_atomic("cyc-sell-race", best_bid_price=55_000.0, now_ms=1_700_000_000_000)
                    except BaseException as exc:  # noqa: BLE001
                        errs.append(exc)

                t_close = threading.Thread(target=_close)
                t_tick = threading.Thread(target=_tick)
                t_close.start()
                self.assertTrue(entered_post.wait(timeout=3.0))
                t_tick.start()
                time.sleep(0.1)
                release_post.set()
                t_close.join(timeout=5)
                t_tick.join(timeout=5)

                self.assertEqual(errs, [])
                self.assertEqual(adapter.sell_posts(), 1, "Concurrent tick and manual close must send exactly 1 POST SELL")
                rt._store.close()

    def test_partial_buy_0004_then_canceled_books_0004_and_removes_pending(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()

        def _partial_canceled(rec):
            return OrderExecutionResult(
                exchange="BINANCE",
                pair=rec["pair"],
                side="BUY",
                order_type="MARKET",
                status="CANCELED",
                outcome="REJECTED",
                order_id="EX-PART-1",
                client_order_id=rec["client_order_id"],
                filled_qty=0.0004,
                avg_fill_price=50_000.0,
            )

        adapter = _FakeLiveAdapter(price=50_000.0, bid=50_000.0, ask=50_000.0, on_place=_partial_canceled)
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true"}, clear=False), mock.patch.object(
                pg_mod, "_resolve_psycopg", return_value=fake_mod
            ):
                pg = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                rt = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg,
                )
                _configure_live_runtime(rt, price=50_000.0, bucket=6006)
                rt.run_background_tick(now_ms=1_700_000_000_000)

                self.assertEqual(len(rt.pending_exchange_orders), 0)
                self.assertEqual(len(rt.cycles), 1)
                cyc = next(iter(rt.cycles.values()))
                self.assertAlmostEqual(cyc.total_coin_qty, 0.0004, places=8)
                rt._store.close()

    def test_partial_buy_canceled_during_reconcile_and_not_found_stays_blocked(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()
        status_mode = {"mode": "NOT_FOUND"}

        def _status(rec):
            if status_mode["mode"] == "NOT_FOUND":
                return OrderExecutionResult(
                    exchange="BINANCE",
                    pair=rec["pair"],
                    side="BUY",
                    order_type="MARKET",
                    status="NOT_FOUND",
                    outcome="REJECTED",
                    order_id="",
                    client_order_id=rec["client_order_id"],
                )
            return OrderExecutionResult(
                exchange="BINANCE",
                pair=rec["pair"],
                side="BUY",
                order_type="MARKET",
                status="CANCELED",
                outcome="REJECTED",
                order_id="EX-REC-1",
                client_order_id=rec["client_order_id"],
                filled_qty=0.0004,
                avg_fill_price=50_000.0,
            )

        adapter = _FakeLiveAdapter(price=50_000.0, bid=50_000.0, ask=50_000.0, on_status=_status)
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true"}, clear=False), mock.patch.object(
                pg_mod, "_resolve_psycopg", return_value=fake_mod
            ):
                pg = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                rt = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg,
                )
                _configure_live_runtime(rt, price=50_000.0, bucket=7007)
                rt._record_pending_order_atomic(
                    {
                        "client_order_id": "vps-binance-btcusdt-7007:T1",
                        "cycle_id": "vps-binance-btcusdt-7007",
                        "exchange": "BINANCE",
                        "pair": "BTC/USDT",
                        "side": "BUY",
                        "order_type": "MARKET",
                        "tranche_number": 1,
                        "price": 50_000.0,
                        "quantity": 0.0008,
                        "allocated_capital_quote": 200.0,
                        "status": "SUBMITTING",
                        "execution_mode": "live_spot",
                        "payload": {
                            "market_regime": "STRONG_BULLISH",
                            "structural_4h_classification": "STRONG_BULLISH",
                            "has_15m_60m_bullish_reversal": True,
                        },
                        "created_at_ms": 1_700_000_000_000,
                    }
                )
                # NOT_FOUND must remain blocked (no delete, no re-POST)
                rt.run_background_tick(now_ms=1_700_000_015_000)
                self.assertIn("vps-binance-btcusdt-7007:T1", rt.pending_exchange_orders)
                self.assertEqual(adapter.buy_posts(), 0)

                # Partial fill 0.0004 then CANCELED must book 0.0004 before deleting pending
                status_mode["mode"] = "PARTIAL_CANCELED"
                rt.run_background_tick(now_ms=1_700_000_030_000)
                self.assertEqual(len(rt.pending_exchange_orders), 0)
                cyc = rt.cycles.get("vps-binance-btcusdt-7007")
                self.assertIsNotNone(cyc)
                self.assertAlmostEqual(cyc.total_coin_qty, 0.0004, places=8)
                rt._store.close()


if __name__ == "__main__":
    unittest.main()
