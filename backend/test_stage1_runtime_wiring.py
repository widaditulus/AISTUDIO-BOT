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
        time_in_force: str | None = None,
    ) -> OrderExecutionResult:
        rec = {
            "pair": pair,
            "side": side.upper(),
            "order_type": order_type,
            "quantity": quantity,
            "price": price,
            "client_order_id": client_order_id,
            "time_in_force": time_in_force,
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
        clock = {"now": 100.0}
        db = _SharedFakePostgres()
        db.now_fn = lambda: clock["now"]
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

                # Simulate fresh process restart after crashed leader's 30s lease expires
                clock["now"] += 31.0
                adapter.on_place = None
                pg2 = PostgresStateStore(database_url="postgresql://user:pass@localhost/db")
                rt2 = api_mod.VpsBotRuntime(
                    db_path=os.path.join(tmp, "rt2.db"),
                    adapters={"BINANCE": adapter},
                    pg_store=pg2,
                )
                rt2.run_background_tick(now_ms=1_700_000_035_000)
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

    def test_single_execute_order_gateway_only_one_place_spot_order_call(self) -> None:
        api_path = os.path.join(os.path.dirname(__file__), "quantum_quant_api.py")
        with open(api_path, "r", encoding="utf-8") as fh:
            lines = fh.readlines()
        hits = [(idx + 1, line.strip()) for idx, line in enumerate(lines) if "place_spot_order(" in line]
        self.assertEqual(len(hits), 1, f"Expected exactly 1 place_spot_order call in quantum_quant_api.py, found: {hits}")
        self.assertTrue(hasattr(api_mod.VpsBotRuntime, "execute_order"), "VpsBotRuntime must define execute_order()")

    def test_self_lock_not_held_during_network_io_in_execute_order(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()
        in_post = threading.Event()
        release_post = threading.Event()
        lock_acquired_during_post = {"ok": False}

        def _blocking_sell(rec):
            if rec["side"] == "SELL":
                in_post.set()
                release_post.wait(timeout=3.0)
            return OrderExecutionResult(
                exchange="BINANCE",
                pair=rec["pair"],
                side=rec["side"],
                order_type="MARKET",
                status="FILLED",
                outcome="ACCEPTED",
                order_id="EX-SELL-LOCK",
                client_order_id=rec["client_order_id"],
                filled_qty=rec["quantity"],
                avg_fill_price=55_000.0,
            )

        adapter = _FakeLiveAdapter(price=55_000.0, bid=55_000.0, ask=55_000.0, on_place=_blocking_sell)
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
                _configure_live_runtime(rt, price=55_000.0, bucket=8008)
                cycle, status = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-lock-check",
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

                def _close():
                    rt.close_position_atomic("cyc-lock-check", best_bid_price=55_000.0, now_ms=1_700_000_000_000)

                t = threading.Thread(target=_close)
                t.start()
                self.assertTrue(in_post.wait(timeout=3.0))
                # Verify another thread can acquire rt._lock while network POST is in flight
                def _probe_lock():
                    acquired = rt._lock.acquire(timeout=0.5)
                    if acquired:
                        lock_acquired_during_post["ok"] = True
                        rt._lock.release()

                probe = threading.Thread(target=_probe_lock)
                probe.start()
                probe.join(timeout=1.5)
                release_post.set()
                t.join(timeout=5.0)

                self.assertTrue(lock_acquired_during_post["ok"], "self._lock must NOT be held during network POST")
                self.assertTrue(hasattr(rt, "_order_lock"), "VpsBotRuntime must share _order_lock across tick and close")
                rt._store.close()

    def test_new_leader_reloads_state_from_neon_after_lease_expiry(self) -> None:
        clock = {"now": 100.0}
        db = _SharedFakePostgres()
        db.now_fn = lambda: clock["now"]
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
                _configure_live_runtime(rt_a, price=50_000.0, bucket=9009)
                _configure_live_runtime(rt_b, price=50_000.0, bucket=9009)

                # rt_a acquires lease and opens a BUY cycle (saved to Neon)
                rt_a.run_background_tick(now_ms=1_700_000_000_000)
                self.assertEqual(adapter.buy_posts(), 1)
                self.assertEqual(len(rt_b.cycles), 0, "rt_b starts stale before becoming leader")

                # While rt_a lease is active, rt_b must NOT send orders
                rt_b.run_background_tick(now_ms=1_700_000_010_000)
                self.assertEqual(adapter.buy_posts(), 1)

                # Advance clock past 30s lease TTL so rt_b becomes the new leader
                clock["now"] += 31.0
                rt_b.run_background_tick(now_ms=1_700_000_035_000)
                self.assertEqual(adapter.buy_posts(), 1, "New leader must reload Neon state before acting")
                self.assertEqual(len(rt_b.cycles), 1, "New leader must have reloaded rt_a's open cycle from Neon")
                rt_a._store.close()
                rt_b._store.close()

    def test_blocked_write_halts_new_orders_until_retry_save_succeeds(self) -> None:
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
                _configure_live_runtime(rt, price=50_000.0, bucket=9100)

                # Simulate an earlier Neon write failure leaving store blocked
                db.fail_all_saves = True
                self.assertFalse(rt._sync_pg_if_changed())
                self.assertTrue(pg._write_blocked_due_to_error)

                # While still blocked and Neon down -> zero POSTs
                rt.run_background_tick(now_ms=1_700_000_000_000)
                self.assertEqual(adapter.buy_posts(), 0)
                self.assertTrue(pg._write_blocked_due_to_error)

                # Neon recovers -> tick retries save, clears block, and resumes trading
                db.fail_all_saves = False
                rt.run_background_tick(now_ms=1_700_000_015_000)
                self.assertFalse(pg._write_blocked_due_to_error)
                self.assertEqual(adapter.buy_posts(), 1)
                rt._store.close()

    def test_partial_buy_0004_then_expired_books_0004_and_removes_pending(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()

        def _partial_expired(rec):
            return OrderExecutionResult(
                exchange="BINANCE",
                pair=rec["pair"],
                side="BUY",
                order_type="MARKET",
                status="EXPIRED",
                outcome="REJECTED",
                order_id="EX-BUY-EXP-1",
                client_order_id=rec["client_order_id"],
                filled_qty=0.0004,
                avg_fill_price=50_000.0,
            )

        adapter = _FakeLiveAdapter(price=50_000.0, bid=50_000.0, ask=50_000.0, on_place=_partial_expired)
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
                _configure_live_runtime(rt, price=50_000.0, bucket=9200)
                rt.run_background_tick(now_ms=1_700_000_000_000)

                self.assertEqual(len(rt.pending_exchange_orders), 0)
                self.assertEqual(len(rt.cycles), 1)
                cyc = next(iter(rt.cycles.values()))
                self.assertAlmostEqual(cyc.total_coin_qty, 0.0004, places=8)
                rt._store.close()

    def test_partial_sell_0004_then_canceled_books_0004_and_removes_pending(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()

        def _partial_sell_canceled(rec):
            return OrderExecutionResult(
                exchange="BINANCE",
                pair=rec["pair"],
                side="SELL",
                order_type="MARKET",
                status="CANCELED",
                outcome="REJECTED",
                order_id="EX-SELL-PART-1",
                client_order_id=rec["client_order_id"],
                filled_qty=0.0004,
                avg_fill_price=55_000.0,
            )

        adapter = _FakeLiveAdapter(price=55_000.0, bid=55_000.0, ask=55_000.0, on_place=_partial_sell_canceled)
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
                _configure_live_runtime(rt, price=55_000.0, bucket=9300)
                cycle, status = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-partial-sell",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    reason="seed live cycle",
                    market_regime="STRONG_BULLISH",
                    structural_4h_classification="STRONG_BULLISH",
                    has_15m_60m_bullish_reversal=True,
                    actual_coin_qty=0.0008,
                )
                self.assertIsNotNone(cycle, msg=status)
                self.assertAlmostEqual(cycle.total_coin_qty, 0.0008, places=8)
                wallet_before = rt.wallets["usdt_available"]

                rt.close_position_atomic("cyc-partial-sell", best_bid_price=55_000.0, now_ms=1_700_000_000_000)

                self.assertEqual(len(rt.pending_exchange_orders), 0, "Pending SELL must be removed after booking partial fill")
                cyc_after = rt.cycles.get("cyc-partial-sell")
                self.assertIsNotNone(cyc_after)
                self.assertFalse(cyc_after.closed)
                self.assertAlmostEqual(cyc_after.total_coin_qty, 0.0004, places=8)
                self.assertGreater(rt.wallets["usdt_available"], wallet_before)
                rt._store.close()

    def test_item1_lease_renewed_every_tick_even_without_orders_and_old_leader_reloads(self) -> None:
        clock = {"now": 100.0}
        db = _SharedFakePostgres()
        db.now_fn = lambda: clock["now"]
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
                _configure_live_runtime(rt_a, price=50_000.0, bucket=9401)
                _configure_live_runtime(rt_b, price=50_000.0, bucket=9401)
                # No entry signal yet -> verify lease is STILL renewed on every tick (even idle)
                rt_a.last_market_context["entry_signal_ready"] = False
                rt_a.bot_running = False
                rt_a.run_background_tick(now_ms=1_700_000_000_000)
                self.assertIn("vps-primary", db.leases, "Lease must be acquired/renewed on every live tick even when bot_running=False")
                tok1 = db.leases["vps-primary"]["fencing_token"]
                rt_a.run_background_tick(now_ms=1_700_000_010_000)
                self.assertGreater(db.leases["vps-primary"]["fencing_token"], tok1, "Lease must renew on idle tick without orders")

                # Now rt_a is running and trades; then rt_a lease expires, rt_b takes over & trades bucket 9402
                rt_a.bot_running = True
                rt_a.last_market_context["entry_signal_ready"] = True
                rt_a.run_background_tick(now_ms=1_700_000_015_000)
                self.assertEqual(adapter.buy_posts(), 1)
                # Lease expires -> rt_b takes over with stale memory and MUST reload rt_a's cycle (no 2nd BUY)
                clock["now"] += 31.0
                rt_b.run_background_tick(now_ms=1_700_000_050_000)
                self.assertEqual(adapter.buy_posts(), 1)
                self.assertEqual(len(rt_b.cycles), 1)
                rt_a._store.close()
                rt_b._store.close()

    def test_item2_live_writes_always_fenced_and_non_leader_config_rejected_without_wiping_positions(self) -> None:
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
                _configure_live_runtime(rt_a, price=50_000.0, bucket=9501)
                # rt_a becomes leader and saves 1 open live position to Neon
                rt_a.run_background_tick(now_ms=1_700_000_000_000)
                saved_before = db.state_rows[pg_mod.DEFAULT_STATE_KEY]
                self.assertEqual(len(saved_before.get("cycles") or []), 1)

                # Track fenced writes on pg_a vs any unfenced save_state_if_changed call
                unfenced_calls = []
                orig_unfenced = pg_a.save_state_if_changed
                pg_a.save_state_if_changed = lambda *a, **k: (unfenced_calls.append(1) or orig_unfenced(*a, **k))
                rt_a.update_config_atomic({"order_capital": 250.0})
                self.assertEqual(unfenced_calls, [], "Live state writes MUST use save_state_with_fencing_token, never save_state_if_changed")

                # rt_b is non-leader with stale empty cycles; attempting update_config_atomic MUST raise NotLeaderError (HTTP 409)
                rt_b.execution_mode = "live_spot"
                self.assertTrue(hasattr(api_mod, "NotLeaderError"), "NotLeaderError must exist for HTTP 409 mapping")
                with self.assertRaises(api_mod.NotLeaderError):
                    rt_b.update_config_atomic({"order_capital": 300.0})
                saved_after = db.state_rows[pg_mod.DEFAULT_STATE_KEY]
                self.assertEqual(len(saved_after.get("cycles") or []), 1, "Non-leader config write must NEVER wipe Neon positions")
                rt_a._store.close()
                rt_b._store.close()

    def test_item3_partial_sell_books_pnl_fee_once_and_remaining_qty_can_be_sold(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()
        sell_mode = {"mode": "PARTIAL_EXPIRED"}

        def _on_place(rec):
            if sell_mode["mode"] == "PARTIAL_EXPIRED":
                return OrderExecutionResult(
                    exchange="BINANCE",
                    pair=rec["pair"],
                    side="SELL",
                    order_type="MARKET",
                    status="EXPIRED",
                    outcome="REJECTED",
                    order_id="EX-SELL-PART-EXP",
                    client_order_id=rec["client_order_id"],
                    filled_qty=0.0004,
                    avg_fill_price=55_000.0,
                    fee_quote=0.022,
                )
            return OrderExecutionResult(
                exchange="BINANCE",
                pair=rec["pair"],
                side="SELL",
                order_type="MARKET",
                status="FILLED",
                outcome="ACCEPTED",
                order_id="EX-SELL-REM-FULL",
                client_order_id=rec["client_order_id"],
                filled_qty=rec["quantity"],
                avg_fill_price=55_000.0,
                fee_quote=0.022,
            )

        adapter = _FakeLiveAdapter(price=55_000.0, bid=55_000.0, ask=55_000.0, on_place=_on_place)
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
                _configure_live_runtime(rt, price=55_000.0, bucket=9601)
                cycle, status = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-partial-sell-rem",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    reason="seed live cycle",
                    market_regime="STRONG_BULLISH",
                    structural_4h_classification="STRONG_BULLISH",
                    has_15m_60m_bullish_reversal=True,
                    actual_coin_qty=0.0008,
                )
                self.assertIsNotNone(cycle, msg=status)
                # 1st close attempt -> partial 0.0004 EXPIRED
                rt.close_position_atomic("cyc-partial-sell-rem", best_bid_price=55_000.0, now_ms=1_700_000_000_000)
                self.assertEqual(len(rt.pending_exchange_orders), 0)
                cyc_mid = rt.cycles.get("cyc-partial-sell-rem")
                self.assertIsNotNone(cyc_mid)
                self.assertFalse(cyc_mid.closed)
                self.assertAlmostEqual(cyc_mid.total_coin_qty, 0.0004, places=8)
                pnl_after_first = rt.live_stats["realized_net_pnl_usdt"]
                fee_after_first = rt.live_stats["total_fees_taxes_usdt"]
                self.assertGreater(fee_after_first, 0.0)

                # Re-booking same partial fill idempotency key must NOT double-book PnL/fee
                first_sell_cid = adapter.post_calls[0]["client_order_id"]
                rt._book_partial_sell_fill_atomic(
                    cycle_id="cyc-partial-sell-rem",
                    filled_qty=0.0004,
                    fill_price=55_000.0,
                    trigger_reason="DUP_RETRY",
                    now_ms=1_700_000_005_000,
                    idempotency=(first_sell_cid, "cyc-partial-sell-rem", "BINANCE", "BTC/USDT", "SELL", 1),
                    delete_pending_id=first_sell_cid,
                    fee_quote=0.022,
                )
                self.assertAlmostEqual(rt.live_stats["realized_net_pnl_usdt"], pnl_after_first, places=8)
                self.assertAlmostEqual(rt.live_stats["total_fees_taxes_usdt"], fee_after_first, places=8)

                # Remaining 0.0004 MUST still be sellable!
                sell_mode["mode"] = "FULL_REMAINING"
                rt.close_position_atomic("cyc-partial-sell-rem", best_bid_price=55_000.0, now_ms=1_700_000_010_000)
                self.assertEqual(adapter.sell_posts(), 2, "Remaining 0.0004 must be sellable after partial SELL")
                self.assertTrue(rt.cycles["cyc-partial-sell-rem"].closed)
                self.assertEqual(len(rt.pending_exchange_orders), 0)
                rt._store.close()

    def test_item4_balance_fetch_failure_blocks_live_buy_orders(self) -> None:
        db = _SharedFakePostgres()
        fake_mod = db.make_module()
        adapter = _FakeLiveAdapter(price=50_000.0, bid=50_000.0, ask=50_000.0)
        adapter.fetch_balances = mock.MagicMock(side_effect=api_mod.ExchangeAdapterError("balance API 503"))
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
                _configure_live_runtime(rt, price=50_000.0, bucket=9701)
                rt.run_background_tick(now_ms=1_700_000_000_000)
                self.assertEqual(adapter.buy_posts(), 0, "Failed fetch_balances() in live mode MUST block all BUY orders")
                rt._store.close()


if __name__ == "__main__":
    unittest.main()
