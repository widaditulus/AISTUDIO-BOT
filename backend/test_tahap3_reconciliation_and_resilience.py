"""
TAHAP 3 — Rekonsiliasi & Ketahanan Jaringan (Red -> Green -> Verify).

Covers:
1. Idempotency & replay safety on restart for SUBMITTING and PARTIALLY_FILLED orders (BUY & SELL).
2. Leader lease fencing token enforcement (reject stale worker writes fail-closed).
3. Real fake HTTP transport tests for HTTP 429, TimeoutError, and 5xx (502/503):
   - GET retries with exponential backoff and recovers cleanly.
   - POST never retries and stays fail-closed / AMBIGUOUS (never drops SUBMITTING records).
   - Tick loop survives transient network failures without crashing.
4. Dynamic trading rules resolution with fail-closed static safe fallback.
5. In-memory `_log_decision_reason` observability without mutating SHA-256 digest or Neon writes,
   with secret redaction.
"""

from __future__ import annotations

import contextlib
import io
import json
import logging
import os
import tempfile
import unittest
from decimal import Decimal
from typing import Any, Dict, List, Optional, Tuple
from unittest import mock
from urllib import parse as urllib_parse

from backend.engine.exchange_adapters import (
    ENV_ENABLE_LIVE_VPS,
    MAKER_FIRST_LIVE_GATE_ENABLED,
    BinanceAdapter,
    ExchangeAdapterError,
    ExchangeHttpClient,
    HtxAdapter,
    IndodaxAdapter,
    build_exchange_adapters,
)
from backend.engine.postgres_state_store import LoadResult, PostgresStateStore, compute_state_digest
from backend.engine.profit_guard_executor import ProfitGuardExecutor
from backend.quantum_quant_api import VpsBotRuntime


class _ScriptedHttpTransport:
    """Fake HTTP transport supporting scripted responses, errors, and call recording."""

    def __init__(self, handler) -> None:
        self._handler = handler
        self.calls: List[Tuple[str, str]] = []

    def __call__(
        self,
        method: str,
        url: str,
        headers: Dict[str, str],
        body: Optional[bytes],
        timeout_sec: float,
    ) -> Tuple[int, str]:
        self.calls.append((method.upper(), url))
        return self._handler(method.upper(), url, headers, body, timeout_sec)


class _FencedMockCursor:
    def __init__(self, db: Dict[str, Any]) -> None:
        self._db = db
        self._last_row: Optional[Tuple[Any, ...]] = None

    def __enter__(self) -> "_FencedMockCursor":
        return self

    def __exit__(self, exc_type: Any, exc: Any, tb: Any) -> bool:
        return False

    def execute(self, sql: str, params: Optional[Tuple[Any, ...]] = None) -> None:
        normalized = " ".join(sql.split()).upper()
        if normalized.startswith("CREATE TABLE IF NOT EXISTS"):
            self._last_row = None
        elif normalized.startswith("INSERT INTO LEADER_LEASE"):
            assert params is not None
            lease_key, owner_id = str(params[0]), str(params[1])
            existing = self._db["leases"].get(lease_key)
            if existing is None:
                self._db["leases"][lease_key] = {"owner_id": owner_id, "fencing_token": 1, "expired": False}
                self._last_row = (1, owner_id)
            elif existing["expired"] or existing["owner_id"] == owner_id:
                existing["owner_id"] = owner_id
                existing["fencing_token"] += 1
                existing["expired"] = False
                self._last_row = (existing["fencing_token"], owner_id)
            else:
                self._last_row = (existing["fencing_token"], existing["owner_id"])
        elif normalized.startswith("SELECT OWNER_ID, FENCING_TOKEN") and "FROM LEADER_LEASE" in normalized:
            assert params is not None
            lease_key = str(params[0])
            existing = self._db["leases"].get(lease_key)
            if existing is None:
                self._last_row = None
            else:
                self._last_row = (existing["owner_id"], existing["fencing_token"], existing["expired"])
        elif normalized.startswith("SELECT PAYLOAD FROM BOT_STATE_STORE"):
            assert params is not None
            key = str(params[0])
            val = self._db["rows"].get(key)
            self._last_row = (json.loads(val),) if val is not None else None
        elif normalized.startswith("INSERT INTO BOT_STATE_STORE"):
            assert params is not None
            key, payload_json = str(params[0]), str(params[1])
            self._db["rows"][key] = payload_json
            self._db["upsert_count"] += 1
            self._last_row = None
        elif normalized.startswith("SELECT STOP_REQUESTED FROM BOT_CONTROL"):
            key = str(params[0]) if params else ""
            if key in self._db.setdefault("control", {}):
                self._last_row = (bool(self._db["control"][key]),)
            else:
                self._last_row = None
        elif normalized.startswith("INSERT INTO BOT_CONTROL"):
            assert params is not None and len(params) == 2
            self._db.setdefault("control", {})[str(params[0])] = bool(params[1])
            self._last_row = None
        else:
            raise AssertionError(f"Unexpected SQL in fenced mock: {sql}")

    def fetchone(self) -> Optional[Tuple[Any, ...]]:
        return self._last_row


class _FencedMockConn:
    def __init__(self, db: Dict[str, Any]) -> None:
        self._db = db

    def __enter__(self) -> "_FencedMockConn":
        return self

    def __exit__(self, exc_type: Any, exc: Any, tb: Any) -> bool:
        return False

    def cursor(self) -> _FencedMockCursor:
        return _FencedMockCursor(self._db)

    def commit(self) -> None:
        pass


class _FencedMockPsycopg:
    def __init__(self) -> None:
        self.db: Dict[str, Any] = {"leases": {}, "rows": {}, "upsert_count": 0}

    def connect(self, _dsn: str, connect_timeout: int = 10) -> _FencedMockConn:
        return _FencedMockConn(self.db)


def _make_mock_pg_store() -> mock.MagicMock:
    m = mock.MagicMock()
    m.is_enabled = True
    m.load_state_result.return_value = LoadResult(status="NOT_FOUND")
    m.save_state_if_changed.return_value = False
    m.acquire_leader_lease.return_value = (True, 1)
    m.save_state_with_fencing_token.return_value = True
    return m


class TestTahap3ReconciliationAndResilience(unittest.TestCase):
    def setUp(self) -> None:
        self._env_backup = dict(os.environ)
        os.environ[ENV_ENABLE_LIVE_VPS] = "true"
        os.environ["DATABASE_URL"] = "postgresql://test:test@localhost/test"
        os.environ["BINANCE_API_KEY"] = "test-bn-key-secret-abc"
        os.environ["BINANCE_API_SECRET"] = "test-bn-sec-secret-xyz"

    def tearDown(self) -> None:
        os.environ.clear()
        os.environ.update(self._env_backup)

    # =========================================================================
    # 1. IDEMPOTENCY & REPLAY SAFETY SAAT RESTART (ID 3.1)
    # =========================================================================

    def test_restart_reconciles_submitting_and_partially_filled_without_duplicate_buy(self) -> None:
        state = {
            "order_posts": 0,
            "get_orders": 0,
            "reconcile_status": "PARTIALLY_FILLED",
            "filled_qty": "0.00200000",
        }

        def handler(method: str, url: str, _hdrs: Dict[str, str], _body: Optional[bytes], _t: float) -> Tuple[int, str]:
            parsed = urllib_parse.urlparse(url)
            qs = urllib_parse.parse_qs(parsed.query)
            if parsed.path == "/api/v3/ticker/bookTicker":
                return 200, json.dumps({"symbol": "BTCUSDT", "bidPrice": "50000.00", "askPrice": "50000.00"})
            if parsed.path == "/api/v3/account":
                return 200, json.dumps({"balances": [{"asset": "USDT", "free": "1000.0"}]})
            if parsed.path == "/api/v3/order" and method == "POST":
                state["order_posts"] += 1
                raise AssertionError("Duplicate POST must NEVER fire while order is SUBMITTING or PARTIALLY_FILLED!")
            if parsed.path == "/api/v3/order" and method == "GET":
                state["get_orders"] += 1
                cid = (qs.get("origClientOrderId") or qs.get("clientOrderId") or [""])[0]
                return 200, json.dumps(
                    {
                        "orderId": 778899,
                        "clientOrderId": cid,
                        "side": "BUY",
                        "type": "MARKET",
                        "status": state["reconcile_status"],
                        "executedQty": state["filled_qty"],
                        "cummulativeQuoteQty": str(float(state["filled_qty"]) * 50000.0),
                        "price": "50000.00",
                    }
                )
            return 404, "{}"

        transport = _ScriptedHttpTransport(handler)
        pg_mock = _make_mock_pg_store()

        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "reconcile_t3.db")
            # Boot 1: persist a SUBMITTING live BUY order (simulating crash mid-dispatch)
            rt1 = VpsBotRuntime(db_path=db_path, adapters=build_exchange_adapters(transport=transport), pg_store=pg_mock)
            try:
                rt1.start_bot_atomic(
                    {
                        "execution_mode": "live_spot",
                        "config": {"target_exchange": "BINANCE", "active_pairs": ["BTC/USDT"], "order_capital": 500.0},
                    }
                )
                rt1._record_pending_order_atomic(
                    {
                        "client_order_id": "vps-binance-btcusdt-3001:T1",
                        "cycle_id": "vps-binance-btcusdt-3001",
                        "exchange": "BINANCE",
                        "pair": "BTC/USDT",
                        "side": "BUY",
                        "order_type": "MARKET",
                        "tranche_number": 1,
                        "price": 50000.0,
                        "quantity": 0.002,
                        "allocated_capital_quote": 500.0,
                        "status": "SUBMITTING",
                        "exchange_order_id": "",
                        "execution_mode": "live_spot",
                        "reason": "Crash during submit",
                        "payload": {"market_regime": "STRONG_BULLISH"},
                        "created_at_ms": 1_700_000_000_000,
                    }
                )
            finally:
                rt1._store.close()

            # Boot 2: restart, exchange reports PARTIALLY_FILLED -> must stay pending, NO new POST
            rt2 = VpsBotRuntime(db_path=db_path, adapters=build_exchange_adapters(transport=transport), pg_store=pg_mock)
            try:
                rt2.last_market_context["market_regime"] = "STRONG_BULLISH"
                rt2.last_market_context["entry_signal_ready"] = True
                rt2.last_market_context["signal_bucket"] = 3001
                rt2.run_background_tick(now_ms=1_700_000_015_000)

                self.assertEqual(state["order_posts"], 0)
                self.assertGreaterEqual(state["get_orders"], 1)
                self.assertEqual(len(rt2.pending_exchange_orders), 1)
                p = next(iter(rt2.pending_exchange_orders.values()))
                self.assertEqual(p["status"], "PARTIALLY_FILLED")
                self.assertEqual(p["exchange_order_id"], "778899")
                self.assertAlmostEqual(float(p["filled_qty"]), 0.002, places=8)
                self.assertEqual(len(rt2.cycles), 0)

                # Exchange now reports FILLED -> cycle opened cleanly, pending cleared, still 0 POSTs
                state["reconcile_status"] = "FILLED"
                state["filled_qty"] = "0.00200000"
                rt2.run_background_tick(now_ms=1_700_000_030_000)
                self.assertEqual(state["order_posts"], 0)
                self.assertEqual(len(rt2.pending_exchange_orders), 0)
                self.assertEqual(len(rt2.cycles), 1)
            finally:
                rt2._store.close()

    def test_restart_reconciles_submitting_sell_without_duplicate_sell(self) -> None:
        state = {"sell_posts": 0, "get_orders": 0}

        def handler(method: str, url: str, _hdrs: Dict[str, str], _body: Optional[bytes], _t: float) -> Tuple[int, str]:
            parsed = urllib_parse.urlparse(url)
            qs = urllib_parse.parse_qs(parsed.query)
            if parsed.path == "/api/v3/ticker/bookTicker":
                return 200, json.dumps({"symbol": "BTCUSDT", "bidPrice": "55000.00", "askPrice": "55000.00"})
            if parsed.path == "/api/v3/account":
                return 200, json.dumps({"balances": [{"asset": "USDT", "free": "1000.0"}]})
            if parsed.path == "/api/v3/order" and method == "POST":
                state["sell_posts"] += 1
                raise AssertionError("Duplicate SELL POST must NEVER fire while SELL is pending!")
            if parsed.path == "/api/v3/order" and method == "GET":
                state["get_orders"] += 1
                cid = (qs.get("origClientOrderId") or [""])[0]
                return 200, json.dumps(
                    {
                        "orderId": 991122,
                        "clientOrderId": cid,
                        "side": "SELL",
                        "type": "MARKET",
                        "status": "PARTIALLY_FILLED",
                        "executedQty": "0.00100000",
                        "cummulativeQuoteQty": "55.00",
                        "price": "55000.00",
                    }
                )
            return 404, "{}"

        transport = _ScriptedHttpTransport(handler)
        pg_mock = _make_mock_pg_store()
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "reconcile_sell.db")
            rt = VpsBotRuntime(db_path=db_path, adapters=build_exchange_adapters(transport=transport), pg_store=pg_mock)
            try:
                rt.start_bot_atomic(
                    {
                        "execution_mode": "live_spot",
                        "config": {"target_exchange": "BINANCE", "active_pairs": ["BTC/USDT"], "order_capital": 500.0},
                    }
                )
                cyc, msg = rt.open_cycle_tranche1_atomic(
                    cycle_id="cyc-sell-pending",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=500.0,
                    fill_price=50000.0,
                    market_regime="STRONG_BULLISH",
                )
                self.assertIsNotNone(cyc, msg)
                rt._record_pending_order_atomic(
                    {
                        "client_order_id": "cyc-sell-pending:SELL:1",
                        "cycle_id": "cyc-sell-pending",
                        "exchange": "BINANCE",
                        "pair": "BTC/USDT",
                        "side": "SELL",
                        "order_type": "MARKET",
                        "tranche_number": 1,
                        "price": 55000.0,
                        "quantity": float(cyc.total_coin_qty),
                        "allocated_capital_quote": 0.0,
                        "status": "SUBMITTING",
                        "exchange_order_id": "",
                        "execution_mode": "live_spot",
                        "reason": "Sell mid-flight",
                        "payload": {"trigger_reason": "TRAILING_TAKE_PROFIT"},
                        "created_at_ms": 1_700_000_000_000,
                    }
                )
                rt.run_background_tick(now_ms=1_700_000_015_000)
                self.assertEqual(state["sell_posts"], 0)
                self.assertGreaterEqual(state["get_orders"], 1)
                self.assertEqual(rt.pending_exchange_orders["cyc-sell-pending:SELL:1"]["status"], "PARTIALLY_FILLED")
            finally:
                rt._store.close()

    def test_fencing_token_blocks_stale_worker_and_non_owner_lease_acquisition(self) -> None:
        mock_pg = _FencedMockPsycopg()
        dsn = "postgresql://user:SecretPw123@localhost/db"
        store = PostgresStateStore(database_url=dsn)

        with mock.patch("backend.engine.postgres_state_store._resolve_psycopg", return_value=mock_pg):
            # Worker 1 acquires lease -> token 1
            ok1, tok1 = store.acquire_leader_lease("vps-primary", "worker-1")
            self.assertTrue(ok1)
            self.assertEqual(tok1, 1)

            # Worker 2 tries to acquire active lease -> MUST be rejected (False)
            ok2, tok2 = store.acquire_leader_lease("vps-primary", "worker-2")
            self.assertFalse(ok2)
            self.assertEqual(tok2, 1)

            # Lease expires; Worker 2 acquires lease -> token 2
            mock_pg.db["leases"]["vps-primary"]["expired"] = True
            ok2b, tok2b = store.acquire_leader_lease("vps-primary", "worker-2")
            self.assertTrue(ok2b)
            self.assertEqual(tok2b, 2)

            # Stale Worker 1 tries to save with expired token 1 -> MUST be rejected fail-closed
            saved_stale = store.save_state_with_fencing_token(
                {"bot_running": False, "marker": "stale"},
                lease_key="vps-primary",
                owner_id="worker-1",
                fencing_token=tok1,
            )
            self.assertFalse(saved_stale)
            self.assertEqual(mock_pg.db["upsert_count"], 0)

            # Current leader Worker 2 saves with valid token 2 -> SUCCEEDS
            saved_leader = store.save_state_with_fencing_token(
                {"bot_running": True, "marker": "leader"},
                lease_key="vps-primary",
                owner_id="worker-2",
                fencing_token=tok2b,
            )
            self.assertTrue(saved_leader)
            self.assertEqual(mock_pg.db["upsert_count"], 1)
            stored = json.loads(mock_pg.db["rows"]["vps_runtime_state"])
            self.assertEqual(stored["marker"], "leader")

    # =========================================================================
    # 2. KETAHANAN GANGGUAN JARINGAN 24/7 (ID 3.2) — REAL FAKE HTTP TRANSPORT
    # =========================================================================

    def test_http_client_get_retries_with_backoff_on_429_timeout_and_5xx(self) -> None:
        sleeps: List[float] = []
        seq: List[Any] = [
            (429, '{"msg":"rate limited"}'),
            TimeoutError("read timed out"),
            (503, "Service Unavailable"),
            (200, '{"ok": true}'),
        ]

        def handler(_m: str, _u: str, _h: Dict[str, str], _b: Optional[bytes], _t: float) -> Tuple[int, str]:
            item = seq.pop(0)
            if isinstance(item, Exception):
                raise item
            return item

        transport = _ScriptedHttpTransport(handler)
        client = ExchangeHttpClient(
            "BINANCE",
            transport=transport,
            max_retries=3,
            base_backoff_sec=0.4,
            sleep_fn=sleeps.append,
        )
        result = client.request_json("GET", "https://api.binance.com/api/v3/ping", retry_on_error=True)
        self.assertEqual(result, {"ok": True})
        self.assertEqual(len(transport.calls), 4)
        self.assertEqual(sleeps, [0.4, 0.8, 1.6])

    def test_post_order_never_retries_and_preserves_submitting_on_502_and_timeout(self) -> None:
        for mode in ("502", "TIMEOUT"):
            with self.subTest(mode=mode):
                sleeps: List[float] = []
                posts = {"count": 0}

                def handler(method: str, url: str, _h: Dict[str, str], _b: Optional[bytes], _t: float) -> Tuple[int, str]:
                    parsed = urllib_parse.urlparse(url)
                    if parsed.path == "/api/v3/ticker/bookTicker":
                        return 200, json.dumps({"symbol": "BTCUSDT", "bidPrice": "50000.00", "askPrice": "50000.00"})
                    if parsed.path == "/api/v3/account":
                        return 200, json.dumps({"balances": [{"asset": "USDT", "free": "1000.0"}]})
                    if parsed.path == "/api/v3/order" and method == "POST":
                        posts["count"] += 1
                        if mode == "502":
                            return 502, "<html>Bad Gateway</html>"
                        raise TimeoutError("socket timeout after POST sent")
                    if parsed.path == "/api/v3/order" and method == "GET":
                        return 503, "temporarily unavailable"
                    return 404, "{}"

                transport = _ScriptedHttpTransport(handler)
                client = ExchangeHttpClient(
                    "BINANCE",
                    transport=transport,
                    max_retries=3,
                    base_backoff_sec=0.25,
                    sleep_fn=sleeps.append,
                )
                adapter = BinanceAdapter(http_client=client)
                pg_mock = _make_mock_pg_store()

                with tempfile.TemporaryDirectory() as tmp:
                    db_path = os.path.join(tmp, f"post_{mode}.db")
                    rt = VpsBotRuntime(db_path=db_path, adapters={"BINANCE": adapter}, pg_store=pg_mock)
                    try:
                        rt.start_bot_atomic(
                            {
                                "execution_mode": "live_spot",
                                "config": {"target_exchange": "BINANCE", "active_pairs": ["BTC/USDT"], "order_capital": 200.0},
                            }
                        )
                        rt.last_market_context["market_regime"] = "STRONG_BULLISH"
                        rt.last_market_context["entry_signal_ready"] = True
                        rt.last_market_context["signal_bucket"] = 4001
                        rt.run_background_tick(now_ms=1_700_000_000_000)

                        # POST MUST execute exactly once (no blind retry) and stay AMBIGUOUS in pending_exchange_orders
                        self.assertEqual(posts["count"], 1)
                        self.assertEqual(sleeps, [])
                        self.assertEqual(len(rt.pending_exchange_orders), 1)
                        pending = next(iter(rt.pending_exchange_orders.values()))
                        self.assertEqual(pending["status"], "AMBIGUOUS")

                        # Next tick hits 503 during GET reconcile: backoff runs, pending order is NEVER deleted
                        rt.run_background_tick(now_ms=1_700_000_015_000)
                        self.assertEqual(posts["count"], 1)
                        self.assertEqual(len(rt.pending_exchange_orders), 1)
                        self.assertGreaterEqual(len(sleeps), 1)
                    finally:
                        rt._store.close()

    def test_tick_loop_survives_429_and_5xx_on_ticker_without_crashing(self) -> None:
        def handler(_m: str, url: str, _h: Dict[str, str], _b: Optional[bytes], _t: float) -> Tuple[int, str]:
            if "bookTicker" in url:
                return 429, '{"msg":"too many requests"}'
            return 500, "internal error"

        transport = _ScriptedHttpTransport(handler)
        client = ExchangeHttpClient("BINANCE", transport=transport, max_retries=1, base_backoff_sec=0.0, sleep_fn=lambda _: None)
        adapter = BinanceAdapter(http_client=client)
        pg_mock = _make_mock_pg_store()
        with tempfile.TemporaryDirectory() as tmp:
            rt = VpsBotRuntime(db_path=os.path.join(tmp, "t429.db"), adapters={"BINANCE": adapter}, pg_store=pg_mock)
            try:
                rt.start_bot_atomic(
                    {
                        "execution_mode": "paper",
                        "config": {"target_exchange": "BINANCE", "active_pairs": ["BTC/USDT"]},
                    }
                )
                # Must not raise
                rt.run_background_tick(now_ms=1_700_000_000_000)
                reasons = [r["code"] for r in rt._decision_reasons]
                self.assertIn("TICKER_FETCH_ERROR", reasons)
            finally:
                rt._store.close()

    # =========================================================================
    # 3. FALLBACK ATURAN TRADING BURSA DINAMIS (ID 3.3)
    # =========================================================================

    def test_dynamic_trading_rules_parse_and_fail_closed_fallback(self) -> None:
        static_bn = ProfitGuardExecutor.precision_spec_for("BINANCE", "BTC/USDT")
        static_idx = ProfitGuardExecutor.precision_spec_for("INDODAX", "BTC/IDR")
        static_htx = ProfitGuardExecutor.precision_spec_for("HTX", "BTC/USDT")

        # 1. Valid Binance exchangeInfo response
        bn_ok = BinanceAdapter(
            http_client=ExchangeHttpClient(
                "BINANCE",
                transport=lambda *_: (
                    200,
                    json.dumps(
                        {
                            "symbols": [
                                {
                                    "symbol": "BTCUSDT",
                                    "filters": [
                                        {"filterType": "PRICE_FILTER", "tickSize": "0.10"},
                                        {"filterType": "LOT_SIZE", "stepSize": "0.00001000"},
                                        {"filterType": "NOTIONAL", "minNotional": "10.00"},
                                    ],
                                }
                            ]
                        }
                    ),
                ),
                sleep_fn=lambda _: None,
            )
        )
        rules_bn = bn_ok.fetch_trading_rules("BTC/USDT")
        self.assertEqual(rules_bn.tick_size, Decimal("0.10"))
        self.assertEqual(rules_bn.step_size, Decimal("0.00001"))
        self.assertEqual(rules_bn.min_notional, Decimal("10.00"))

        # 2. Corrupt / 500 responses MUST fall back fail-closed to static safe bounds
        bn_bad = BinanceAdapter(
            http_client=ExchangeHttpClient(
                "BINANCE",
                transport=lambda *_: (500, "<html>error</html>"),
                max_retries=0,
                sleep_fn=lambda _: None,
            )
        )
        self.assertEqual(bn_bad.fetch_trading_rules("BTC/USDT"), static_bn)

        idx_bad = IndodaxAdapter(
            http_client=ExchangeHttpClient(
                "INDODAX",
                transport=lambda *_: (200, "not-json"),
                max_retries=0,
                sleep_fn=lambda _: None,
            )
        )
        self.assertEqual(idx_bad.fetch_trading_rules("BTC/IDR"), static_idx)

        htx_zero = HtxAdapter(
            http_client=ExchangeHttpClient(
                "HTX",
                transport=lambda *_: (
                    200,
                    json.dumps({"status": "ok", "data": [{"symbol": "btcusdt", "price-precision": -1, "amount-precision": -1, "min-order-value": 0}]}),
                ),
                max_retries=0,
                sleep_fn=lambda _: None,
            )
        )
        self.assertEqual(htx_zero.fetch_trading_rules("BTC/USDT"), static_htx)

    # =========================================================================
    # 4. OBSERVABILITAS "BOT DIAM" (_log_decision_reason) TANPA GANGGU DIGEST
    # =========================================================================

    def test_log_decision_reason_is_in_memory_only_redacted_and_does_not_change_digest(self) -> None:
        self.assertFalse(MAKER_FIRST_LIVE_GATE_ENABLED)
        pg_mock = _make_mock_pg_store()
        with tempfile.TemporaryDirectory() as tmp:
            rt = VpsBotRuntime(db_path=os.path.join(tmp, "obs.db"), pg_store=pg_mock)
            try:
                snap_before, _ = rt._build_pg_snapshot_locked()
                digest_before = compute_state_digest(snap_before)

                rt._log_decision_reason(
                    "BINANCE",
                    "BTC/USDT",
                    "TEST_SKIP",
                    "Blocked key=SUPER_SECRET_VALUE_999&token=TOPSECRET_TOK",
                    now_ms=1_700_000_000_000,
                )

                snap_after, _ = rt._build_pg_snapshot_locked()
                digest_after = compute_state_digest(snap_after)
                self.assertEqual(digest_before, digest_after)
                self.assertEqual(pg_mock.save_state_if_changed.call_count, 0)
                self.assertEqual(len(rt._decision_reasons), 1)
                logged_msg = rt._decision_reasons[0]["reason"]
                self.assertNotIn("SUPER_SECRET_VALUE_999", logged_msg)
                self.assertNotIn("TOPSECRET_TOK", logged_msg)
                self.assertIn("[REDACTED]", logged_msg)
            finally:
                rt._store.close()

    def test_log_decision_reason_emits_to_stdout_under_uvicorn_defaults_redacted(self) -> None:
        self.assertFalse(MAKER_FIRST_LIVE_GATE_ENABLED)
        mod_logger = logging.getLogger("backend.quantum_quant_api")
        self.assertLessEqual(mod_logger.level, logging.INFO)
        self.assertNotEqual(mod_logger.level, logging.NOTSET)
        self.assertTrue(any(isinstance(h, logging.StreamHandler) for h in mod_logger.handlers))

        root_logger = logging.getLogger()
        orig_root_level = root_logger.level
        orig_root_handlers = list(root_logger.handlers)
        pg_mock = _make_mock_pg_store()
        buf = io.StringIO()
        try:
            # Simulate Uvicorn default logging: root logger WARNING with no handlers
            root_logger.setLevel(logging.WARNING)
            root_logger.handlers = []
            with tempfile.TemporaryDirectory() as tmp:
                rt = VpsBotRuntime(db_path=os.path.join(tmp, "obs_stdout.db"), pg_store=pg_mock)
                try:
                    snap_before, _ = rt._build_pg_snapshot_locked()
                    digest_before = compute_state_digest(snap_before)

                    with contextlib.redirect_stdout(buf):
                        rt._log_decision_reason(
                            "INDODAX",
                            "BTC/IDR",
                            "ENTRY_SKIP_TEST",
                            "Blocked api_key=MY_SECRET_KEY_12345",
                            now_ms=1_700_000_000_123,
                        )

                    snap_after, _ = rt._build_pg_snapshot_locked()
                    self.assertEqual(digest_before, compute_state_digest(snap_after))
                    self.assertEqual(pg_mock.save_state_if_changed.call_count, 0)
                    self.assertEqual(pg_mock.save_state_with_fencing_token.call_count, 0)
                finally:
                    rt._store.close()
        finally:
            root_logger.setLevel(orig_root_level)
            root_logger.handlers = orig_root_handlers

        stdout_text = buf.getvalue()
        self.assertIn("BOT_DECISION [INDODAX BTC/IDR] ENTRY_SKIP_TEST:", stdout_text)
        self.assertNotIn("MY_SECRET_KEY_12345", stdout_text)
        self.assertIn("[REDACTED]", stdout_text)


if __name__ == "__main__":
    unittest.main()
