"""Tests for VPS 24/7 execution loop (Paper + fail-closed Live Spot), reconciliation, and adapters."""

from __future__ import annotations

import json
import os
import tempfile
import unittest
from unittest import mock
from typing import Any, Dict, List, Optional, Tuple
from urllib import parse as urllib_parse

from backend.engine.exchange_adapters import (
    ENV_ENABLE_LIVE_VPS,
    MAKER_FIRST_LIVE_GATE_ENABLED,
    build_exchange_adapters,
    redact_secrets,
)
from backend.engine.postgres_state_store import LoadResult
from backend.quantum_quant_api import VpsBotRuntime


class _FakeBinanceTransport:
    """In-memory fake HTTP transport for Binance Spot endpoints."""

    def __init__(self) -> None:
        self.calls: List[Tuple[str, str]] = []
        self.ticker_bid: float = 50_000.0
        self.ticker_ask: float = 50_000.0
        self.usdt_balance: float = 1_000.0
        self.order_post_mode: str = "FILLED"  # "FILLED" | "NEW" | "TIMEOUT" | "REJECTED"
        self.reconcile_status: str = "FILLED"
        self.reconcile_fill_price: float = 50_000.0
        self.order_posts: int = 0
        self.posted_client_ids: List[str] = []

    def __call__(
        self,
        method: str,
        url: str,
        _headers: Dict[str, str],
        _body: Optional[bytes],
        _timeout_sec: float,
    ) -> Tuple[int, str]:
        self.calls.append((method, url))
        parsed = urllib_parse.urlparse(url)
        qs = urllib_parse.parse_qs(parsed.query)

        if parsed.path == "/api/v3/ticker/bookTicker":
            return 200, json.dumps(
                {
                    "symbol": "BTCUSDT",
                    "bidPrice": f"{self.ticker_bid:.2f}",
                    "askPrice": f"{self.ticker_ask:.2f}",
                }
            )

        if parsed.path == "/api/v3/account":
            return 200, json.dumps(
                {
                    "balances": [
                        {"asset": "USDT", "free": f"{self.usdt_balance:.4f}"},
                        {"asset": "BTC", "free": "0.1000"},
                    ]
                }
            )

        if parsed.path == "/api/v3/order" and method.upper() == "POST":
            self.order_posts += 1
            cid = (qs.get("newClientOrderId") or [""])[0]
            self.posted_client_ids.append(cid)
            qty = float((qs.get("quantity") or ["0"])[0])
            if self.order_post_mode == "TIMEOUT":
                raise TimeoutError("simulated upstream socket timeout during POST /api/v3/order")
            if self.order_post_mode == "REJECTED":
                return 400, json.dumps({"code": -1013, "msg": "Filter failure"})
            if self.order_post_mode == "NEW":
                return 200, json.dumps(
                    {
                        "orderId": f"bn-{self.order_posts}",
                        "clientOrderId": cid,
                        "status": "NEW",
                        "executedQty": "0",
                        "cummulativeQuoteQty": "0",
                        "price": f"{self.ticker_ask:.2f}",
                    }
                )
            return 200, json.dumps(
                {
                    "orderId": f"bn-{self.order_posts}",
                    "clientOrderId": cid,
                    "status": "FILLED",
                    "executedQty": f"{qty:.8f}",
                    "cummulativeQuoteQty": f"{qty * self.ticker_ask:.6f}",
                    "price": f"{self.ticker_ask:.2f}",
                }
            )

        if parsed.path == "/api/v3/order" and method.upper() == "GET":
            cid = (qs.get("origClientOrderId") or qs.get("clientOrderId") or [""])[0]
            return 200, json.dumps(
                {
                    "orderId": "bn-reconciled-1",
                    "clientOrderId": cid,
                    "side": "BUY",
                    "type": "MARKET",
                    "status": self.reconcile_status,
                    "executedQty": "0.00400000" if self.reconcile_status == "FILLED" else "0",
                    "cummulativeQuoteQty": f"{0.004 * self.reconcile_fill_price:.4f}"
                    if self.reconcile_status == "FILLED"
                    else "0",
                    "price": f"{self.reconcile_fill_price:.2f}",
                }
            )

        return 404, json.dumps({"msg": f"unhandled {method} {parsed.path}"})


class Vps247ExecutionTests(unittest.TestCase):
    def setUp(self) -> None:
        self._env_backup = dict(os.environ)

    def tearDown(self) -> None:
        os.environ.clear()
        os.environ.update(self._env_backup)

    def test_maker_first_live_gate_invariant_preserved(self) -> None:
        self.assertFalse(MAKER_FIRST_LIVE_GATE_ENABLED)

    def test_fail_closed_live_mode_when_flag_off_or_keys_empty(self) -> None:
        os.environ[ENV_ENABLE_LIVE_VPS] = "false"
        os.environ["BINANCE_API_KEY"] = "key-should-not-execute"
        os.environ["BINANCE_API_SECRET"] = "secret-should-not-execute"
        transport = _FakeBinanceTransport()

        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "fail_closed_flag.db")
            rt = VpsBotRuntime(db_path=db_path, adapters=build_exchange_adapters(transport=transport))
            try:
                rt.start_bot_atomic(
                    {
                        "execution_mode": "live_spot",
                        "config": {
                            "target_exchange": "BINANCE",
                            "active_pairs": ["BTC/USDT"],
                            "order_capital": 200.0,
                        },
                    }
                )
                rt.last_market_context["market_regime"] = "STRONG_BULLISH"
                rt.last_market_context["entry_signal_ready"] = True
                rt.run_background_tick(now_ms=1_700_000_000_000)

                self.assertEqual(transport.order_posts, 0)
                self.assertEqual(len(rt.cycles), 0)
                snap = rt.snapshot_state()
                self.assertEqual(snap["vps_runtime_mode"], "live_blocked_no_credentials")
                self.assertIn("ENABLE_LIVE_VPS_EXECUTION", snap["last_market_context_message"])
            finally:
                rt._store.close()

        # Also fail-closed when flag is true but DATABASE_URL is empty
        os.environ[ENV_ENABLE_LIVE_VPS] = "true"
        os.environ["DATABASE_URL"] = ""
        os.environ["BINANCE_API_KEY"] = "key"
        os.environ["BINANCE_API_SECRET"] = "secret"
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "fail_closed_db.db")
            with self.assertRaises(RuntimeError):
                VpsBotRuntime(db_path=db_path, database_url="")

        # Fail-closed when flag is true and DATABASE_URL is set but exchange API credentials are empty
        os.environ[ENV_ENABLE_LIVE_VPS] = "true"
        os.environ["DATABASE_URL"] = "postgresql://test:test@localhost/test"
        os.environ["BINANCE_API_KEY"] = ""
        os.environ["BINANCE_API_SECRET"] = ""
        transport2 = _FakeBinanceTransport()
        mock_pg_disabled = mock.MagicMock()
        mock_pg_disabled.is_enabled = True
        mock_pg_disabled.load_state_result.return_value = LoadResult(status="NOT_FOUND")
        mock_pg_disabled.acquire_leader_lease.return_value = (True, 1)
        mock_pg_disabled.save_state_with_fencing_token.return_value = True
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "fail_closed_keys.db")
            rt = VpsBotRuntime(db_path=db_path, adapters=build_exchange_adapters(transport=transport2), pg_store=mock_pg_disabled)
            try:
                rt.start_bot_atomic(
                    {
                        "execution_mode": "live_spot",
                        "config": {
                            "target_exchange": "BINANCE",
                            "active_pairs": ["BTC/USDT"],
                            "order_capital": 200.0,
                        },
                    }
                )
                rt.last_market_context["market_regime"] = "STRONG_BULLISH"
                rt.last_market_context["entry_signal_ready"] = True
                rt.run_background_tick(now_ms=1_700_000_000_000)

                self.assertEqual(transport2.order_posts, 0)
                snap = rt.snapshot_state()
                self.assertEqual(snap["vps_runtime_mode"], "live_blocked_no_credentials")
                self.assertFalse(snap["exchange_connection_status"]["BINANCE"]["configured"])
            finally:
                rt._store.close()

    def test_live_order_idempotency_and_reconciliation_after_timeout_and_restart(self) -> None:
        os.environ[ENV_ENABLE_LIVE_VPS] = "true"
        os.environ["DATABASE_URL"] = "postgresql://test:test@localhost/test"
        os.environ["BINANCE_API_KEY"] = "test-bn-api-key-9988"
        os.environ["BINANCE_API_SECRET"] = "test-bn-api-secret-7766"
        transport = _FakeBinanceTransport()
        transport.order_post_mode = "TIMEOUT"
        mock_pg_disabled = mock.MagicMock()
        mock_pg_disabled.is_enabled = True
        mock_pg_disabled.load_state_result.return_value = LoadResult(status="NOT_FOUND")
        mock_pg_disabled.acquire_leader_lease.return_value = (True, 1)
        mock_pg_disabled.save_state_with_fencing_token.return_value = True

        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "live_reconcile.db")
            rt = VpsBotRuntime(db_path=db_path, adapters=build_exchange_adapters(transport=transport), pg_store=mock_pg_disabled)
            try:
                rt.start_bot_atomic(
                    {
                        "execution_mode": "live_spot",
                        "config": {
                            "target_exchange": "BINANCE",
                            "active_pairs": ["BTC/USDT"],
                            "order_capital": 200.0,
                        },
                    }
                )
                rt.last_market_context["market_regime"] = "STRONG_BULLISH"
                rt.last_market_context["entry_signal_ready"] = True
                rt.last_market_context["signal_bucket"] = 1001
                rt.run_background_tick(now_ms=1_700_000_000_000)

                self.assertEqual(transport.order_posts, 1)
                self.assertEqual(len(rt.cycles), 0)
                self.assertEqual(len(rt.pending_exchange_orders), 1)
                pending_cid = next(iter(rt.pending_exchange_orders.keys()))
                self.assertEqual(rt.pending_exchange_orders[pending_cid]["status"], "AMBIGUOUS")
            finally:
                rt._store.close()

            # Simulated VPS restart: re-open from SQLite WAL with same db_path
            transport.reconcile_status = "FILLED"
            transport.reconcile_fill_price = 50_000.0
            rt2 = VpsBotRuntime(db_path=db_path, adapters=build_exchange_adapters(transport=transport), pg_store=mock_pg_disabled)
            try:
                self.assertEqual(len(rt2.pending_exchange_orders), 1)
                rt2.last_market_context["market_regime"] = "STRONG_BULLISH"
                rt2.last_market_context["entry_signal_ready"] = True
                rt2.last_market_context["signal_bucket"] = 1001
                rt2.run_background_tick(now_ms=1_700_000_015_000)

                # Must reconcile existing pending order without firing a second entry POST
                self.assertEqual(transport.order_posts, 1)
                self.assertEqual(len(rt2.pending_exchange_orders), 0)
                self.assertEqual(len(rt2.cycles), 1)
                cyc = next(iter(rt2.cycles.values()))
                self.assertEqual(cyc.active_tranches, 1)

                # Additional tick in same bucket must not send duplicate T1 order
                rt2.run_background_tick(now_ms=1_700_000_030_000)
                self.assertEqual(transport.order_posts, 1)

                snap = rt2.snapshot_state()
                self.assertEqual(snap["vps_runtime_mode"], "live_full")
                serialized = json.dumps(snap)
                self.assertNotIn("test-bn-api-key-9988", serialized)
                self.assertNotIn("test-bn-api-secret-7766", serialized)
            finally:
                rt2._store.close()

    def test_paper_full_24_7_cycle_entry_safety_order_trailing_exit_and_gates(self) -> None:
        transport = _FakeBinanceTransport()
        transport.ticker_bid = 50_000.0
        transport.ticker_ask = 50_000.0

        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "paper_cycle.db")
            rt = VpsBotRuntime(db_path=db_path, adapters=build_exchange_adapters(transport=transport))
            try:
                rt.start_bot_atomic(
                    {
                        "execution_mode": "paper",
                        "wallets": {
                            "usdt_available": 1_000.0,
                            "usdt_initial_capital": 1_000.0,
                        },
                        "config": {
                            "target_exchange": "BINANCE",
                            "active_pairs": ["BTC/USDT", "ETH/USDT"],
                            "order_capital": 500.0,
                            "dca_trigger_drop_pct": 1.8,
                            "trailing_pullback_percent": 0.45,
                            "max_open_positions": 1,
                        },
                    }
                )
                # 1. Regime Lock: BEARISH_CORRECTION must block new Tranche 1
                rt.last_market_context["market_regime"] = "BEARISH_CORRECTION"
                rt.last_market_context["entry_signal_ready"] = True
                rt.run_background_tick(now_ms=1_700_000_000_000)
                self.assertEqual(len(rt.cycles), 0)

                # 2. Bullish regime opens Tranche 1 (~20% of 500 = 100 USDT) for 1st pair,
                #    while max_open_positions=1 blocks ETH/USDT second pair.
                rt.last_market_context["market_regime"] = "STRONG_BULLISH"
                rt.last_market_context["signal_bucket"] = 2001
                rt.run_background_tick(now_ms=1_700_000_060_000)
                self.assertEqual(len(rt.cycles), 1)
                cid = next(iter(rt.cycles.keys()))
                cyc = rt.cycles[cid]
                self.assertEqual(cyc.pair, "BTC/USDT")
                self.assertEqual(cyc.active_tranches, 1)
                self.assertAlmostEqual(cyc.total_gross_capital_quote, 100.0, delta=0.5)

                # 3. Price drops >= 1.8% (to 48,800) with support + bullish divergence -> deploys Safety Order T2
                transport.ticker_bid = 48_800.0
                transport.ticker_ask = 48_800.0
                rt.last_market_context["at_verified_support_60m_or_4h"] = True
                rt.last_market_context["has_15m_rsi_bullish_divergence"] = True
                rt.run_background_tick(now_ms=1_700_000_120_000)
                self.assertEqual(rt.cycles[cid].active_tranches, 2)
                self.assertLess(rt.cycles[cid].weighted_avg_entry_price, 50_000.0)

                # 4. Price rallies past BEP + 0.80% floor (e.g. 52,000), locking Profit Floor
                transport.ticker_bid = 52_000.0
                transport.ticker_ask = 52_000.0
                rt.run_background_tick(now_ms=1_700_000_180_000)
                self.assertFalse(rt.cycles[cid].closed)
                self.assertTrue(rt.cycles[cid].profit_floor_locked)

                # 5. Trailing pullback >= 0.45% (e.g. 51,600) while still >= min_profitable_exit -> closes profitably!
                transport.ticker_bid = 51_600.0
                transport.ticker_ask = 51_600.0
                rt.run_background_tick(now_ms=1_700_000_240_000)
                self.assertTrue(rt.cycles[cid].closed)
                self.assertGreater(rt.stats["realized_net_pnl_usdt"], 0.0)
                self.assertEqual(rt.stats["total_trades_closed"], 1)
                self.assertEqual(rt.stats["total_wins"], 1)
            finally:
                rt._store.close()

    def test_emergency_stop_halts_entries_and_secret_redaction_works(self) -> None:
        os.environ["INDODAX_API_KEY"] = "IDX_KEY_SUPER_SECRET_123"
        os.environ["INDODAX_API_SECRET"] = "IDX_SECRET_TOKEN_XYZ_987"
        masked = redact_secrets("Error calling https://indodax.com key=IDX_KEY_SUPER_SECRET_123&sign=IDX_SECRET_TOKEN_XYZ_987")
        self.assertNotIn("IDX_KEY_SUPER_SECRET_123", masked)
        self.assertNotIn("IDX_SECRET_TOKEN_XYZ_987", masked)
        self.assertIn("[REDACTED]", masked)

        transport = _FakeBinanceTransport()
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "stop_test.db")
            rt = VpsBotRuntime(db_path=db_path, adapters=build_exchange_adapters(transport=transport))
            try:
                rt.start_bot_atomic({"execution_mode": "paper", "config": {"target_exchange": "BINANCE"}})
                rt.last_market_context["market_regime"] = "STRONG_BULLISH"
                rt.last_market_context["entry_signal_ready"] = True
                rt.stop_bot_atomic("Emergency Stop test")
                rt.run_background_tick(now_ms=1_700_000_000_000)
                self.assertFalse(rt.bot_running)
                self.assertEqual(len(rt.cycles), 0)
            finally:
                rt._store.close()


if __name__ == "__main__":
    unittest.main()
