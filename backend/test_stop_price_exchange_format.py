"""
Tests for stop_bot_atomic (bot_control unfenced stop latch), exchange order format
(Indodax/HTX market BUY quote notional, _safe_client_id), fresh ticker requirement,
why_no_entry observability, NO_LOSS_SELL LIMIT IOC live exits (Step 3 + close_position_atomic),
and idempotent single-entry partial SELL booking into closed_trades.

Uses fake HTTP transports and in-memory fake Postgres only (ENABLE_LIVE_VPS_EXECUTION=true
under test env with fake transports; never calls live exchanges or production DBs).
"""

from __future__ import annotations

import copy
import json
import os
import re
import tempfile
import time
import types
import unittest
from decimal import Decimal
from unittest import mock
from urllib import parse as urllib_parse

from backend.engine import postgres_state_store as pg_mod
from backend.engine.exchange_adapters import (
    ENV_ENABLE_LIVE_VPS,
    BinanceAdapter,
    ExchangeAdapterError,
    ExchangeHttpClient,
    HtxAdapter,
    IndodaxAdapter,
    OrderBookSnapshot,
    OrderExecutionResult,
    TickerQuote,
    _safe_client_id,
    build_exchange_adapters,
)
from backend.engine.postgres_state_store import PostgresStateStore
from backend.engine.profit_guard_executor import ProfitGuardExecutor
import backend.quantum_quant_api as api_mod


class _InMemoryFakePg:
    """In-memory fake psycopg supporting bot_state_store, leader_lease, and bot_control."""

    def __init__(self) -> None:
        self.state_rows: dict[str, dict] = {}
        self.leases: dict[str, dict] = {}
        self.control: dict[str, str] = {}
        self.fail_control = False
        self.fail_state = False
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
                if low.startswith("create table"):
                    self._row = None
                elif low.startswith("select stop_requested from bot_control"):
                    if db.fail_control:
                        raise RuntimeError("bot_control unreachable")
                    key = str(params[0])
                    if key in db.control:
                        self._row = (bool(db.control[key]),)
                    else:
                        self._row = None
                elif low.startswith("insert into bot_control"):
                    if db.fail_control:
                        raise RuntimeError("bot_control write failed")
                    db.control[str(params[0])] = bool(params[1])
                    self._row = None
                elif low.startswith("select payload from bot_state_store"):
                    if db.fail_state:
                        raise RuntimeError("bot_state_store unreachable")
                    row = db.state_rows.get(str(params[0]))
                    self._row = (copy.deepcopy(row),) if row is not None else None
                elif low.startswith("insert into leader_lease"):
                    lease_key, owner_id = str(params[0]), str(params[1])
                    now = db.now_fn()
                    cur = db.leases.get(lease_key)
                    if cur is None:
                        cur = {"owner_id": owner_id, "fencing_token": 1, "expires_at": now + 30.0}
                        db.leases[lease_key] = cur
                    elif cur["expires_at"] < now or cur["owner_id"] == owner_id:
                        cur["owner_id"] = owner_id
                        cur["fencing_token"] += 1
                        cur["expires_at"] = now + 30.0
                    self._row = (cur["fencing_token"], cur["owner_id"])
                elif low.startswith("select owner_id, fencing_token"):
                    cur = db.leases.get(str(params[0]))
                    if cur is None:
                        self._row = None
                    else:
                        self._row = (cur["owner_id"], cur["fencing_token"], cur["expires_at"] < db.now_fn())
                elif low.startswith("insert into bot_state_store"):
                    if db.fail_state:
                        raise RuntimeError("bot_state_store write failed")
                    key, raw_json = str(params[0]), params[1]
                    db.state_rows[key] = json.loads(raw_json) if isinstance(raw_json, str) else copy.deepcopy(raw_json)
                    self._row = None
                else:
                    raise AssertionError(f"Unexpected SQL: {sql}")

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

        return types.SimpleNamespace(connect=lambda *_a, **_k: _Conn())


class _TransportRecorder:
    def __init__(self, handler) -> None:
        self._handler = handler
        self.calls: list[tuple[str, str, str]] = []

    def __call__(self, method: str, url: str, headers: dict, body: bytes | None, timeout: float) -> tuple[int, str]:
        body_str = body.decode("utf-8", errors="replace") if body else ""
        self.calls.append((method.upper(), url, body_str))
        return self._handler(method.upper(), url, headers, body, timeout)


def _configure_live_bn(rt: api_mod.VpsBotRuntime, price: float = 50_000.0, bucket: int = 1234) -> None:
    rt.execution_mode = "live_spot"
    rt.bot_running = True
    rt.config["target_exchange"] = "BINANCE"
    rt.config["active_pairs"] = ["BTC/USDT"]
    rt.config["order_capital"] = 200.0
    rt.config["capital_allocation_pct"] = 90
    rt.wallets["usdt_available"] = 1000.0
    rt.last_market_context = {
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


class StopAlwaysAcceptedTests(unittest.TestCase):
    def setUp(self) -> None:
        self._env_backup = dict(os.environ)
        os.environ[ENV_ENABLE_LIVE_VPS] = "true"
        os.environ["BINANCE_API_KEY"] = "test-bn-key-xyz"
        os.environ["BINANCE_API_SECRET"] = "test-bn-sec-xyz"

    def tearDown(self) -> None:
        os.environ.clear()
        os.environ.update(self._env_backup)

    def test_stop_accepted_on_non_leader_and_forces_leader_stop_latch(self) -> None:
        db = _InMemoryFakePg()
        fake_mod = db.make_module()
        buy_posts = {"n": 0}

        def handler(method: str, url: str, _h, _b, _t):
            parsed = urllib_parse.urlparse(url)
            if parsed.path == "/api/v3/ticker/bookTicker":
                return 200, json.dumps({"symbol": "BTCUSDT", "bidPrice": "50000.0", "askPrice": "50000.0"})
            if parsed.path == "/api/v3/account":
                return 200, json.dumps({"balances": [{"asset": "USDT", "free": "1000.0"}]})
            if parsed.path == "/api/v3/order" and method == "POST":
                buy_posts["n"] += 1
                return 200, json.dumps({"orderId": 11, "status": "FILLED", "executedQty": "0.0008", "cummulativeQuoteQty": "40.0"})
            return 404, "{}"

        adapter = BinanceAdapter(
            http_client=ExchangeHttpClient("BINANCE", transport=_TransportRecorder(handler), sleep_fn=lambda _: None)
        )
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=fake_mod):
                pg_a = PostgresStateStore("postgresql://u:p@localhost/d")
                pg_b = PostgresStateStore("postgresql://u:p@localhost/d")
                rt_a = api_mod.VpsBotRuntime(db_path=os.path.join(tmp, "a.db"), adapters={"BINANCE": adapter}, pg_store=pg_a)
                rt_b = api_mod.VpsBotRuntime(db_path=os.path.join(tmp, "b.db"), adapters={"BINANCE": adapter}, pg_store=pg_b)
                _configure_live_bn(rt_a, bucket=101)
                rt_a._ensure_leader_lease_and_reload()
                rt_a._sync_pg_if_changed()

                # rt_b is non-leader! stop_bot_atomic MUST succeed (no NotLeaderError) and persist stop_flag=True.
                rt_b.execution_mode = "live_spot"
                rt_b.bot_running = True
                persisted = rt_b.stop_bot_atomic("Emergency stop from non-leader")
                self.assertTrue(persisted)
                self.assertFalse(rt_b.bot_running)
                self.assertTrue(rt_b._stop_latch)
                self.assertEqual(db.control.get(pg_mod.DEFAULT_STATE_KEY), True)

                # Leader rt_a ticks -> sees stop_flag in bot_control -> stops immediately without posting BUY!
                rt_a.run_background_tick(now_ms=1_700_000_000_000)
                self.assertFalse(rt_a.bot_running)
                self.assertEqual(buy_posts["n"], 0)
                self.assertEqual(rt_a.snapshot_state()["why_no_entry"]["summary"], "Bot belum berjalan (STOPPED)")

                # Only explicit start_bot_atomic clears the stop flag
                rt_a.start_bot_atomic({"execution_mode": "live_spot"})
                self.assertFalse(rt_a._stop_latch)
                self.assertEqual(db.control.get(pg_mod.DEFAULT_STATE_KEY), False)
                rt_a.run_background_tick(now_ms=1_700_000_015_000)
                self.assertEqual(buy_posts["n"], 1)
                rt_a._store.close()
                rt_b._store.close()

    def test_stop_persisted_false_when_db_fails_retries_and_stays_latched(self) -> None:
        db = _InMemoryFakePg()
        fake_mod = db.make_module()
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=fake_mod):
                pg = PostgresStateStore("postgresql://u:p@localhost/d")
                rt = api_mod.VpsBotRuntime(db_path=os.path.join(tmp, "stop_retry.db"), pg_store=pg)
                rt.bot_running = True
                db.fail_control = True
                persisted = rt.stop_bot_atomic("DB outage stop")
                self.assertFalse(persisted)
                self.assertFalse(rt.bot_running)
                self.assertTrue(rt._stop_latch)
                self.assertTrue(rt._stop_unsaved)

                # DB comes back -> next _refresh_stop_flag flushes bot_control and clears _stop_unsaved
                db.fail_control = False
                self.assertTrue(rt._refresh_stop_flag())
                self.assertFalse(rt._stop_unsaved)
                self.assertEqual(db.control.get(pg_mod.DEFAULT_STATE_KEY), True)
                rt._store.close()

    def test_live_entry_and_sell_blocked_without_fresh_ticker(self) -> None:
        db = _InMemoryFakePg()
        fake_mod = db.make_module()
        posts = {"n": 0}

        def handler(method: str, url: str, _h, _b, _t):
            parsed = urllib_parse.urlparse(url)
            if parsed.path == "/api/v3/ticker/bookTicker":
                return 503, "ticker down"
            if parsed.path == "/api/v3/account":
                return 200, json.dumps({"balances": [{"asset": "USDT", "free": "1000.0"}]})
            if parsed.path == "/api/v3/order" and method == "POST":
                posts["n"] += 1
                raise AssertionError("Must not POST when fresh ticker is missing")
            return 404, "{}"

        adapter = BinanceAdapter(
            http_client=ExchangeHttpClient("BINANCE", transport=_TransportRecorder(handler), max_retries=0, sleep_fn=lambda _: None)
        )
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=fake_mod):
                pg = PostgresStateStore("postgresql://u:p@localhost/d")
                rt = api_mod.VpsBotRuntime(db_path=os.path.join(tmp, "noticker.db"), adapters={"BINANCE": adapter}, pg_store=pg)
                _configure_live_bn(rt, price=50_000.0, bucket=202)
                rt.run_background_tick(now_ms=1_700_000_000_000)
                self.assertEqual(posts["n"], 0)
                codes = [r["code"] for r in rt._decision_reasons]
                self.assertIn("ENTRY_SKIP_NO_FRESH_TICKER", codes)
                snap = rt.snapshot_state()
                self.assertIn("ENTRY_SKIP_NO_FRESH_TICKER", snap["why_no_entry"]["summary"])
                rt._store.close()


class ExchangeFormatTests(unittest.TestCase):
    def test_safe_client_id_lengths_and_charset(self) -> None:
        raw = "vps-indodax-btcidr-1700000000:SELL:1"
        cid_idx = _safe_client_id(raw, 32)
        cid_htx = _safe_client_id(raw, 64)
        self.assertLessEqual(len(cid_idx), 32)
        self.assertLessEqual(len(cid_htx), 64)
        self.assertRegex(cid_idx, r"^[A-Za-z0-9]+$")
        self.assertRegex(cid_htx, r"^[A-Za-z0-9]+$")
        self.assertNotEqual(_safe_client_id(raw + ":1", 32), _safe_client_id(raw + ":2", 32))

    def test_indodax_market_buy_sends_quote_idr_and_usdt_rounded_down(self) -> None:
        os.environ[ENV_ENABLE_LIVE_VPS] = "true"
        captured_bodies: list[dict] = []

        def handler(method: str, url: str, _h, body: bytes | None, _t):
            if "tapi" in url and method == "POST":
                qs = urllib_parse.parse_qs(body.decode("utf-8"))
                captured_bodies.append({k: v[0] for k, v in qs.items()})
                return 200, json.dumps({"success": 1, "return": {"order_id": "9001"}})
            return 200, "{}"

        try:
            adapter = IndodaxAdapter(
                http_client=ExchangeHttpClient("INDODAX", transport=_TransportRecorder(handler), sleep_fn=lambda _: None),
                api_key="idx-key-test",
                api_secret="idx-sec-test",
            )
            res_idr = adapter.place_spot_order(
                pair="BTC/IDR",
                side="BUY",
                order_type="MARKET",
                quantity=0.00012345,
                price=1_000_000_000.0,
                client_order_id="vps-indodax-btcidr-1:T1",
            )
            self.assertEqual(res_idr.order_id, "9001")
            self.assertEqual(captured_bodies[0]["idr"], "123450")
            self.assertNotIn("btc", captured_bodies[0])
            self.assertLessEqual(len(captured_bodies[0]["client_order_id"]), 32)
            self.assertNotIn(":", captured_bodies[0]["client_order_id"])

            res_usdt = adapter.place_spot_order(
                pair="BTC/USDT",
                side="BUY",
                order_type="MARKET",
                quantity=0.00155555,
                price=50_000.0,
                client_order_id="vps-indodax-btcusdt-1:T1",
            )
            self.assertEqual(res_usdt.order_id, "9001")
            self.assertEqual(captured_bodies[1]["usdt"], "77.77")
        finally:
            os.environ.pop(ENV_ENABLE_LIVE_VPS, None)

    def test_htx_market_buy_sends_quote_amount_and_ioc_limit_sell_and_order_id_reconcile(self) -> None:
        os.environ[ENV_ENABLE_LIVE_VPS] = "true"
        seen_urls: list[str] = []
        posted_json: list[dict] = []

        def handler(method: str, url: str, _h, body: bytes | None, _t):
            seen_urls.append(f"{method} {url}")
            if "/v1/account/accounts" in url:
                return 200, json.dumps({"status": "ok", "data": [{"id": 888, "type": "spot", "state": "working"}]})
            if "/v1/order/orders/place" in url and method == "POST":
                posted_json.append(json.loads(body.decode("utf-8")))
                return 200, json.dumps({"status": "ok", "data": "777666"})
            if "/v1/order/orders/777666" in url and method == "GET":
                return 200, json.dumps({"status": "ok", "data": {"id": 777666, "state": "filled", "field-amount": "0.001", "field-cash-amount": "55.0", "type": "sell-ioc"}})
            return 404, "{}"

        try:
            adapter = HtxAdapter(
                http_client=ExchangeHttpClient("HTX", transport=_TransportRecorder(handler), sleep_fn=lambda _: None),
                api_key="htx-key-test",
                api_secret="htx-sec-test",
            )
            adapter.place_spot_order(
                pair="BTC/USDT",
                side="BUY",
                order_type="MARKET",
                quantity=0.0015555,
                price=50_000.0,
                client_order_id="vps-htx-btcusdt-1:T1",
            )
            self.assertEqual(posted_json[0]["type"], "buy-market")
            self.assertEqual(posted_json[0]["amount"], "77.75")
            self.assertRegex(posted_json[0]["client-order-id"], r"^[A-Za-z0-9]{1,64}$")

            adapter.place_spot_order(
                pair="BTC/USDT",
                side="SELL",
                order_type="LIMIT",
                quantity=0.001,
                price=55_000.0,
                client_order_id="vps-htx-btcusdt-1:SELL:1",
                time_in_force="IOC",
            )
            self.assertEqual(posted_json[1]["type"], "sell-ioc")
            self.assertEqual(posted_json[1]["price"], "55000.00")

            # Legacy order with order_id must still hit /v1/order/orders/{order_id} first (not getClientOrder with hashed ID)
            st = adapter.get_order_status("BTC/USDT", order_id="777666", client_order_id="legacy:colon:cid")
            self.assertEqual(st.status, "FILLED")
            self.assertTrue(any("/v1/order/orders/777666" in u for u in seen_urls))
        finally:
            os.environ.pop(ENV_ENABLE_LIVE_VPS, None)


class LimitIocSellGuardTests(unittest.TestCase):
    def setUp(self) -> None:
        self._env_backup = dict(os.environ)
        os.environ[ENV_ENABLE_LIVE_VPS] = "true"
        os.environ["BINANCE_API_KEY"] = "test-bn-key-xyz"
        os.environ["BINANCE_API_SECRET"] = "test-bn-sec-xyz"
        os.environ["INDODAX_API_KEY"] = "test-idx-key-xyz"
        os.environ["INDODAX_API_SECRET"] = "test-idx-sec-xyz"

    def tearDown(self) -> None:
        os.environ.clear()
        os.environ.update(self._env_backup)

    def test_auto_exit_and_close_position_dispatch_limit_ioc_at_min_exit_floor(self) -> None:
        posted_params: list[dict[str, str]] = []

        def handler(method: str, url: str, _h, body: bytes | None, _t):
            parsed = urllib_parse.urlparse(url)
            if parsed.path == "/api/v3/ticker/bookTicker":
                return 200, json.dumps({"symbol": "BTCUSDT", "bidPrice": "60000.00", "askPrice": "60000.00"})
            if parsed.path == "/api/v3/account":
                return 200, json.dumps({"balances": [{"asset": "USDT", "free": "1000.0"}]})
            if parsed.path == "/api/v3/order" and method == "POST":
                qs = urllib_parse.parse_qs(parsed.query)
                p = {k: v[0] for k, v in qs.items()}
                posted_params.append(p)
                return 200, json.dumps(
                    {
                        "orderId": 5001,
                        "status": "FILLED",
                        "type": "LIMIT",
                        "executedQty": p["quantity"],
                        "cummulativeQuoteQty": str(float(p["quantity"]) * 60000.0),
                    }
                )
            return 404, "{}"

        adapter = BinanceAdapter(
            http_client=ExchangeHttpClient("BINANCE", transport=_TransportRecorder(handler), sleep_fn=lambda _: None)
        )
        db = _InMemoryFakePg()
        fake_mod = db.make_module()
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=fake_mod):
                pg = PostgresStateStore("postgresql://u:p@localhost/d")
                rt = api_mod.VpsBotRuntime(db_path=os.path.join(tmp, "ioc.db"), adapters={"BINANCE": adapter}, pg_store=pg)
                _configure_live_bn(rt, price=60_000.0, bucket=301)

                # 1. Manual button close_position_atomic
                c1, _ = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-ioc-btn",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    market_regime="STRONG_BULLISH",
                )
                _, _, min_exit_1 = ProfitGuardExecutor.compute_exact_bep_and_min_exit_decimal(c1)
                dec1 = rt.close_position_atomic("cyc-ioc-btn", best_bid_price=60_000.0, now_ms=1_700_000_000_000)
                self.assertTrue(dec1.allowed)
                self.assertEqual(posted_params[0]["type"], "LIMIT")
                self.assertEqual(posted_params[0]["timeInForce"], "IOC")
                self.assertAlmostEqual(float(posted_params[0]["price"]), float(min_exit_1), places=2)

                # 2. Automatic Step 3 exit via run_background_tick (trailing/profit-locked)
                c2, _ = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-ioc-auto",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    market_regime="STRONG_BULLISH",
                )
                c2.profit_floor_locked = True
                c2.peak_price_since_bep = 70_000.0
                rt._store.commit_atomic(cycle=c2, execution_mode="live_spot")
                _, _, min_exit_2 = ProfitGuardExecutor.compute_exact_bep_and_min_exit_decimal(c2)

                rt.run_background_tick(now_ms=1_700_000_015_000)
                self.assertEqual(len(posted_params), 2)
                self.assertEqual(posted_params[1]["type"], "LIMIT")
                self.assertEqual(posted_params[1]["timeInForce"], "IOC")
                self.assertAlmostEqual(float(posted_params[1]["price"]), float(min_exit_2), places=2)
                self.assertTrue(rt.cycles["cyc-ioc-auto"].closed)
                rt._store.close()

    def test_price_drop_between_decision_and_post_expires_zero_fill_never_sells_below_floor(self) -> None:
        # Bid at decision is 55,000 (>= min_exit), then drops before POST matches -> Binance LIMIT IOC returns EXPIRED (filled_qty=0)
        posted = []

        def handler(method: str, url: str, _h, body: bytes | None, _t):
            parsed = urllib_parse.urlparse(url)
            if parsed.path == "/api/v3/ticker/bookTicker":
                return 200, json.dumps({"symbol": "BTCUSDT", "bidPrice": "55000.00", "askPrice": "55000.00"})
            if parsed.path == "/api/v3/account":
                return 200, json.dumps({"balances": [{"asset": "USDT", "free": "1000.0"}]})
            if parsed.path == "/api/v3/order" and method == "POST":
                qs = urllib_parse.parse_qs(parsed.query)
                p = {k: v[0] for k, v in qs.items()}
                posted.append(p)
                return 200, json.dumps(
                    {
                        "orderId": 6001,
                        "status": "EXPIRED",
                        "type": "LIMIT",
                        "executedQty": "0.0",
                        "cummulativeQuoteQty": "0.0",
                    }
                )
            return 404, "{}"

        adapter = BinanceAdapter(
            http_client=ExchangeHttpClient("BINANCE", transport=_TransportRecorder(handler), sleep_fn=lambda _: None)
        )
        db = _InMemoryFakePg()
        fake_mod = db.make_module()
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=fake_mod):
                pg = PostgresStateStore("postgresql://u:p@localhost/d")
                rt = api_mod.VpsBotRuntime(db_path=os.path.join(tmp, "drop.db"), adapters={"BINANCE": adapter}, pg_store=pg)
                _configure_live_bn(rt, price=55_000.0, bucket=302)
                c, _ = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-drop",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    market_regime="STRONG_BULLISH",
                )
                orig_qty = c.total_coin_qty
                rt.close_position_atomic("cyc-drop", best_bid_price=55_000.0, now_ms=1_700_000_000_000)

                self.assertEqual(len(posted), 1)
                self.assertEqual(posted[0]["type"], "LIMIT")
                self.assertEqual(posted[0]["timeInForce"], "IOC")
                self.assertEqual(len(rt.pending_exchange_orders), 0)
                self.assertFalse(rt.cycles["cyc-drop"].closed)
                self.assertAlmostEqual(rt.cycles["cyc-drop"].total_coin_qty, orig_qty, places=8)
                self.assertEqual(len(rt.closed_trades), 0)
                rt._store.close()

    def test_indodax_limit_ioc_emulation_places_limit_then_cancel_and_get_order(self) -> None:
        methods_called: list[str] = []

        def handler(method: str, url: str, _h, body: bytes | None, _t):
            if "/ticker_all" in url or "/ticker" in url:
                return 200, json.dumps({"ticker": {"last": "1200000000", "buy": "1200000000", "sell": "1200000000"}})
            if "tapi" in url and method == "POST":
                qs = urllib_parse.parse_qs(body.decode("utf-8"))
                p = {k: v[0] for k, v in qs.items()}
                tapi_m = p.get("method")
                methods_called.append(tapi_m)
                if tapi_m == "getInfo":
                    return 200, json.dumps({"success": 1, "return": {"balance": {"idr": "10000000"}}})
                if tapi_m == "trade":
                    # Indodax accepts LIMIT order open with remain_btc (partial fill 0.0005 of 0.001)
                    return 200, json.dumps({"success": 1, "return": {"order_id": "889900", "remain_btc": "0.0005", "receive_idr": "600000"}})
                if tapi_m == "cancelOrder":
                    return 200, json.dumps({"success": 1, "return": {"order_id": "889900"}})
                if tapi_m == "getOrder":
                    return 200, json.dumps(
                        {
                            "success": 1,
                            "return": {
                                "order": {
                                    "order_id": "889900",
                                    "status": "cancelled",
                                    "type": "sell",
                                    "price": p.get("price") or "1015000000",
                                    "order_btc": "0.001",
                                    "remain_btc": "0.0005",
                                    "receive_idr": "507500",
                                }
                            },
                        }
                    )
            return 404, "{}"

        adapter = IndodaxAdapter(
            http_client=ExchangeHttpClient("INDODAX", transport=_TransportRecorder(handler), sleep_fn=lambda _: None)
        )
        db = _InMemoryFakePg()
        fake_mod = db.make_module()
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=fake_mod):
                pg = PostgresStateStore("postgresql://u:p@localhost/d")
                rt = api_mod.VpsBotRuntime(db_path=os.path.join(tmp, "idx_ioc.db"), adapters={"INDODAX": adapter}, pg_store=pg)
                rt.execution_mode = "live_spot"
                rt.bot_running = True
                rt.config["target_exchange"] = "INDODAX"
                rt.config["active_pairs"] = ["BTC/IDR"]
                c, _ = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-idx-ioc",
                    exchange="INDODAX",
                    pair="BTC/IDR",
                    total_allocated_pair_capital=5_000_000.0,
                    fill_price=1_000_000_000.0,
                    actual_coin_qty=0.001,
                    market_regime="STRONG_BULLISH",
                )
                rt.close_position_atomic("cyc-idx-ioc", best_bid_price=1_200_000_000.0, now_ms=1_700_000_000_000)

                self.assertEqual(methods_called, ["trade", "cancelOrder", "getOrder"])
                self.assertFalse(rt.cycles["cyc-idx-ioc"].closed)
                self.assertAlmostEqual(rt.cycles["cyc-idx-ioc"].total_coin_qty, 0.0005, places=8)
                self.assertEqual(len(rt.closed_trades), 1)
                self.assertAlmostEqual(rt.closed_trades[0]["coin_qty"], 0.0005, places=8)
                rt._store.close()

    def test_sell_timeout_ambiguous_keeps_pending_and_reconciles_next_tick_without_second_post(self) -> None:
        state = {"posts": 0, "gets": 0}

        def handler(method: str, url: str, _h, body: bytes | None, _t):
            parsed = urllib_parse.urlparse(url)
            qs = urllib_parse.parse_qs(parsed.query)
            if parsed.path == "/api/v3/ticker/bookTicker":
                return 200, json.dumps({"symbol": "BTCUSDT", "bidPrice": "55000.00", "askPrice": "55000.00"})
            if parsed.path == "/api/v3/account":
                return 200, json.dumps({"balances": [{"asset": "USDT", "free": "1000.0"}]})
            if parsed.path == "/api/v3/order" and method == "POST":
                state["posts"] += 1
                raise TimeoutError("POST sell socket timeout")
            if parsed.path == "/api/v3/order" and method == "GET":
                state["gets"] += 1
                cid = (qs.get("origClientOrderId") or [""])[0]
                return 200, json.dumps(
                    {
                        "orderId": 7001,
                        "clientOrderId": cid,
                        "side": "SELL",
                        "type": "LIMIT",
                        "status": "EXPIRED",
                        "executedQty": "0.0003",
                        "cummulativeQuoteQty": "15.9",
                        "price": "53000.0",
                    }
                )
            return 404, "{}"

        adapter = BinanceAdapter(
            http_client=ExchangeHttpClient("BINANCE", transport=_TransportRecorder(handler), max_retries=0, sleep_fn=lambda _: None)
        )
        db = _InMemoryFakePg()
        fake_mod = db.make_module()
        with tempfile.TemporaryDirectory() as tmp:
            with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=fake_mod):
                pg = PostgresStateStore("postgresql://u:p@localhost/d")
                rt = api_mod.VpsBotRuntime(db_path=os.path.join(tmp, "ambig.db"), adapters={"BINANCE": adapter}, pg_store=pg)
                _configure_live_bn(rt, price=55_000.0, bucket=303)
                rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-ambig-sell",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    actual_coin_qty=0.0008,
                    market_regime="STRONG_BULLISH",
                )
                rt.close_position_atomic("cyc-ambig-sell", best_bid_price=55_000.0, now_ms=1_700_000_000_000)
                self.assertEqual(state["posts"], 1)
                self.assertEqual(len(rt.pending_exchange_orders), 1)
                self.assertEqual(next(iter(rt.pending_exchange_orders.values()))["status"], "AMBIGUOUS")

                # Next tick reconciles via GET without sending a duplicate SELL POST
                rt.run_background_tick(now_ms=1_700_000_015_000)
                self.assertEqual(state["posts"], 1)
                self.assertEqual(state["gets"], 1)
                self.assertEqual(len(rt.pending_exchange_orders), 0)
                self.assertAlmostEqual(rt.cycles["cyc-ambig-sell"].total_coin_qty, 0.0005, places=8)
                self.assertEqual(len(rt.closed_trades), 1)
                self.assertAlmostEqual(rt.closed_trades[0]["coin_qty"], 0.0003, places=8)
                rt._store.close()


class PartialSellClosedTradesTests(unittest.TestCase):
    def setUp(self) -> None:
        self._env_backup = dict(os.environ)
        os.environ[ENV_ENABLE_LIVE_VPS] = "true"
        os.environ["BINANCE_API_KEY"] = "test-bn-key-xyz"
        os.environ["BINANCE_API_SECRET"] = "test-bn-sec-xyz"

    def tearDown(self) -> None:
        os.environ.clear()
        os.environ.update(self._env_backup)

    def test_partial_sell_enters_closed_trades_once_survives_restart_and_remaining_closes_separately(self) -> None:
        sell_mode = {"step": "PARTIAL"}

        def handler(method: str, url: str, _h, body: bytes | None, _t):
            parsed = urllib_parse.urlparse(url)
            if parsed.path == "/api/v3/ticker/bookTicker":
                return 200, json.dumps({"symbol": "BTCUSDT", "bidPrice": "55000.00", "askPrice": "55000.00"})
            if parsed.path == "/api/v3/account":
                return 200, json.dumps({"balances": [{"asset": "USDT", "free": "1000.0"}]})
            if parsed.path == "/api/v3/order" and method == "POST":
                qs = urllib_parse.parse_qs(parsed.query)
                p = {k: v[0] for k, v in qs.items()}
                if sell_mode["step"] == "PARTIAL":
                    return 200, json.dumps(
                        {
                            "orderId": 8101,
                            "status": "EXPIRED",
                            "type": "LIMIT",
                            "executedQty": "0.0004",
                            "cummulativeQuoteQty": str(0.0004 * float(p["price"])),
                        }
                    )
                return 200, json.dumps(
                    {
                        "orderId": 8102,
                        "status": "FILLED",
                        "type": "LIMIT",
                        "executedQty": p["quantity"],
                        "cummulativeQuoteQty": str(float(p["quantity"]) * float(p["price"])),
                    }
                )
            return 404, "{}"

        adapter = BinanceAdapter(
            http_client=ExchangeHttpClient("BINANCE", transport=_TransportRecorder(handler), sleep_fn=lambda _: None)
        )
        clock = {"now": 100.0}
        db = _InMemoryFakePg()
        db.now_fn = lambda: clock["now"]
        fake_mod = db.make_module()
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "partial_ct.db")
            with mock.patch.object(pg_mod, "_resolve_psycopg", return_value=fake_mod):
                pg = PostgresStateStore("postgresql://u:p@localhost/d")
                rt1 = api_mod.VpsBotRuntime(db_path=db_path, adapters={"BINANCE": adapter}, pg_store=pg)
                _configure_live_bn(rt1, price=55_000.0, bucket=401)
                c, _ = rt1.open_cycle_tranche1_atomic(
                    cycle_id="cyc-ct-once",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    actual_coin_qty=0.0008,
                    market_regime="STRONG_BULLISH",
                )
                _, _, min_exit = ProfitGuardExecutor.compute_exact_bep_and_min_exit_decimal(c)

                rt1.close_position_atomic("cyc-ct-once", best_bid_price=55_000.0, now_ms=1_700_000_000_000)
                self.assertEqual(len(rt1.closed_trades), 1)
                ct1 = rt1.closed_trades[0]
                self.assertAlmostEqual(ct1["coin_qty"], 0.0004, places=8)
                self.assertGreater(ct1["net_pnl_value"], 0.0)
                self.assertGreater(ct1["exit_fee_tax"], 0.0)
                self.assertGreater(ct1["total_fee_tax"], 0.0)
                self.assertTrue(ct1["is_live_order"])
                self.assertTrue(ct1["is_partial_fill"])
                self.assertEqual(len(rt1._store.load_closed_trades()), 1)

                # Re-running partial booking with same idempotency key MUST NOT duplicate closed_trades
                idem_cid = ct1["order_id"]
                rt1._book_partial_sell_fill_atomic(
                    cycle_id="cyc-ct-once",
                    filled_qty=0.0004,
                    fill_price=float(min_exit),
                    trigger_reason="DUP_RECONCILE",
                    now_ms=1_700_000_005_000,
                    idempotency=(idem_cid, "cyc-ct-once", "BINANCE", "BTC/USDT", "SELL", 1),
                    delete_pending_id=idem_cid,
                    fee_quote=0.02,
                )
                self.assertEqual(len(rt1.closed_trades), 1)
                rt1._store.close()

                # Advance lease clock past TTL so restarted instance acquires leader lease cleanly
                clock["now"] += 31.0
                pg2 = PostgresStateStore("postgresql://u:p@localhost/d")
                rt2 = api_mod.VpsBotRuntime(db_path=db_path, adapters={"BINANCE": adapter}, pg_store=pg2)
                self.assertEqual(len(rt2.closed_trades), 1)
                rt2._book_partial_sell_fill_atomic(
                    cycle_id="cyc-ct-once",
                    filled_qty=0.0004,
                    fill_price=float(min_exit),
                    trigger_reason="POST_RESTART_DUP",
                    now_ms=1_700_000_010_000,
                    idempotency=(idem_cid, "cyc-ct-once", "BINANCE", "BTC/USDT", "SELL", 1),
                    delete_pending_id=idem_cid,
                    fee_quote=0.02,
                )
                self.assertEqual(len(rt2.closed_trades), 1)

                # Sell remaining 0.0004 -> creates separate second trade record without overwriting partial record
                sell_mode["step"] = "FULL"
                rt2.close_position_atomic("cyc-ct-once", best_bid_price=55_000.0, now_ms=1_700_000_020_000)
                self.assertTrue(rt2.cycles["cyc-ct-once"].closed)
                self.assertEqual(len(rt2.closed_trades), 2)
                self.assertEqual(len(rt2._store.load_closed_trades()), 2)
                qtys = sorted(round(t["coin_qty"], 8) for t in rt2.closed_trades)
                self.assertEqual(qtys, [0.0004, 0.0004])
                rt2._store.close()


if __name__ == "__main__":
    unittest.main()
