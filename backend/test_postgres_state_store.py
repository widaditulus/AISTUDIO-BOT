"""
Unit tests for PostgreSQL (Neon) state persistence + automatic local SQLite fallback.
Uses mocked psycopg connections (never hits a live PostgreSQL server or production DBs).
"""

from __future__ import annotations

import json
import logging
import os
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from typing import Any, Dict, List, Optional, Tuple
from unittest import mock

from backend.engine.exchange_adapters import ExchangeAdapter, OrderBookSnapshot, OrderExecutionResult, TickerQuote, redact_secrets
from backend.engine.postgres_state_store import PostgresStateStore, canonicalize_state_payload, compute_state_digest, redact_database_error
from backend.quantum_quant_api import VpsBotRuntime


class _MockCursor:
    def __init__(self, db: Dict[str, Any]) -> None:
        self._db = db
        self._last_row: Optional[Tuple[Any, ...]] = None

    def __enter__(self) -> "_MockCursor":
        return self

    def __exit__(self, exc_type: Any, exc: Any, tb: Any) -> bool:
        return False

    def execute(self, sql: str, params: Optional[Tuple[Any, ...]] = None) -> None:
        normalized = " ".join(sql.split()).upper()
        self._db["executed_sql"].append(normalized)
        if normalized.startswith("CREATE TABLE IF NOT EXISTS"):
            self._db["table_created"] = True
            self._last_row = None
        elif normalized.startswith("SELECT PAYLOAD FROM BOT_STATE_STORE"):
            key = params[0] if params else ""
            self._db["select_count"] += 1
            if key in self._db["rows"]:
                self._last_row = (json.loads(self._db["rows"][key]),)
            else:
                self._last_row = None
        elif normalized.startswith("INSERT INTO BOT_STATE_STORE"):
            assert params is not None and len(params) == 2
            key, payload_json = params
            self._db["rows"][str(key)] = str(payload_json)
            self._db["upsert_count"] += 1
            self._last_row = None
        elif normalized.startswith("INSERT INTO LEADER_LEASE"):
            self._last_row = (1, "bot-instance-1")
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
            raise AssertionError(f"Unexpected SQL: {sql}")

    def fetchone(self) -> Optional[Tuple[Any, ...]]:
        return self._last_row


class _MockConnection:
    def __init__(self, db: Dict[str, Any]) -> None:
        self._db = db

    def __enter__(self) -> "_MockConnection":
        return self

    def __exit__(self, exc_type: Any, exc: Any, tb: Any) -> bool:
        return False

    def cursor(self) -> _MockCursor:
        return _MockCursor(self._db)

    def commit(self) -> None:
        self._db["commits"] += 1


class _MockPsycopg:
    def __init__(self) -> None:
        self.db: Dict[str, Any] = {
            "table_created": False,
            "rows": {},
            "select_count": 0,
            "upsert_count": 0,
            "commits": 0,
            "executed_sql": [],
        }
        self.connect_calls: List[Tuple[str, int]] = []

    def connect(self, dsn: str, connect_timeout: int = 10) -> _MockConnection:
        self.connect_calls.append((dsn, connect_timeout))
        return _MockConnection(self.db)


class _DummyMarketAdapter(ExchangeAdapter):
    exchange_name = "INDODAX"

    def __init__(self, price: float = 1_000_000_000.0) -> None:
        super().__init__(api_key="", api_secret="")
        self.price = price

    def fetch_ticker(self, pair: str) -> TickerQuote:
        return TickerQuote(
            exchange="INDODAX",
            pair=pair,
            last=self.price,
            bid=self.price,
            ask=self.price,
            timestamp_ms=1_700_000_000_000,
        )

    def fetch_orderbook(self, pair: str, depth: int = 5) -> OrderBookSnapshot:
        return OrderBookSnapshot(
            exchange="INDODAX",
            pair=pair,
            bids=[(self.price, 1.0)],
            asks=[(self.price, 1.0)],
            timestamp_ms=1_700_000_000_000,
        )

    def fetch_balances(self) -> Dict[str, float]:
        return {}

    def place_spot_order(
        self,
        pair: str,
        side: str,
        order_type: str,
        quantity: float,
        price: Optional[float] = None,
        client_order_id: str = "",
        post_only: bool = False,
    ) -> OrderExecutionResult:
        raise NotImplementedError

    def get_order_status(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        raise NotImplementedError

    def cancel_order(self, pair: str, order_id: str = "", client_order_id: str = "") -> bool:
        return False


class PostgresStateStoreTests(unittest.TestCase):
    def test_empty_database_url_falls_back_to_local_sqlite(self) -> None:
        mock_pg = _MockPsycopg()
        with tempfile.TemporaryDirectory() as tmpdir:
            db_file = str(Path(tmpdir) / "local_runtime.db")
            with mock.patch.dict(os.environ, {"DATABASE_URL": ""}, clear=False):
                with mock.patch("backend.engine.postgres_state_store._resolve_psycopg", return_value=mock_pg):
                    rt1 = VpsBotRuntime(db_path=db_file, adapters={"INDODAX": _DummyMarketAdapter()})
                    self.assertFalse(rt1._pg_store.is_enabled)
                    rt1.update_config_atomic({"order_capital": 500_000.0})
                    rt1.start_bot_atomic({})
                    rt1.run_background_tick(now_ms=1_700_000_000_000)

                    # No psycopg connection attempts should ever happen when DATABASE_URL is empty.
                    self.assertEqual(len(mock_pg.connect_calls), 0)
                    self.assertEqual(mock_pg.db["upsert_count"], 0)

                    # Restarting from the same local SQLite file preserves state.
                    rt1._store.close()
                    rt2 = VpsBotRuntime(db_path=db_file, adapters={"INDODAX": _DummyMarketAdapter()})
                    self.assertTrue(rt2.bot_running)
                    self.assertEqual(rt2.config["order_capital"], 500_000.0)
                    rt2._store.close()

    def test_startup_loads_state_from_postgres_before_tick_and_skips_redundant_write(self) -> None:
        mock_pg = _MockPsycopg()
        dsn = "postgresql://neon_user:TopSecretPass99@ep-cool-rain.aws.neon.tech/quantpulse?sslmode=require"

        with mock.patch("backend.engine.postgres_state_store._resolve_psycopg", return_value=mock_pg):
            # Boot runtime 1, make state changes, persist to mocked Neon.
            rt1 = VpsBotRuntime(
                db_path=":memory:",
                adapters={"INDODAX": _DummyMarketAdapter(1_000_000_000.0)},
                database_url=dsn,
            )
            self.assertTrue(rt1._pg_store.is_enabled)
            self.assertTrue(mock_pg.db["table_created"])
            self.assertEqual(mock_pg.db["select_count"], 1)
            self.assertEqual(mock_pg.db["upsert_count"], 0)

            rt1.update_config_atomic({"order_capital": 2_000_000.0, "trailing_pullback_percent": 0.4})
            rt1.last_market_context["market_regime"] = "STRONG_BULLISH"
            rt1.start_bot_atomic({})
            cyc, msg = rt1.open_cycle_tranche1_atomic(
                cycle_id="pg-cycle-1",
                exchange="INDODAX",
                pair="BTC/IDR",
                total_allocated_pair_capital=2_000_000.0,
                fill_price=1_000_000_000.0,
                now_ms=1_700_000_000_000,
                market_regime="STRONG_BULLISH",
            )
            self.assertIsNotNone(cyc)
            self.assertEqual(msg, "OK")
            self.assertGreater(mock_pg.db["upsert_count"], 0)
            upserts_before_restart = mock_pg.db["upsert_count"]
            rt1._store.close()

            # Boot runtime 2 with fresh :memory: SQLite (simulating Render restart / ephemeral disk wipe).
            rt2 = VpsBotRuntime(
                db_path=":memory:",
                adapters={"INDODAX": _DummyMarketAdapter(1_000_000_000.0)},
                database_url=dsn,
            )
            self.assertEqual(mock_pg.db["upsert_count"], upserts_before_restart)
            self.assertTrue(rt2.bot_running)
            self.assertEqual(rt2.config["order_capital"], 2_000_000.0)
            self.assertIn("pg-cycle-1", rt2.cycles)
            self.assertEqual(rt2.last_market_context.get("market_regime"), "STRONG_BULLISH")
            self.assertTrue(rt2._store.has_idempotency_key("pg-cycle-1:T1"))

            # Idempotency survives Render restart!
            dup_cyc, dup_msg = rt2.open_cycle_tranche1_atomic(
                cycle_id="pg-cycle-1",
                exchange="INDODAX",
                pair="BTC/IDR",
                total_allocated_pair_capital=2_000_000.0,
                fill_price=1_000_000_000.0,
                now_ms=1_700_000_005_000,
                market_regime="STRONG_BULLISH",
            )
            self.assertIsNotNone(dup_cyc)
            self.assertEqual(dup_msg, "IDEMPOTENT_EXISTING_CYCLE")
            self.assertEqual(mock_pg.db["upsert_count"], upserts_before_restart)
            rt2._store.close()

    def test_diff_only_writes_skip_idle_15s_ticks_and_write_on_mutations(self) -> None:
        mock_pg = _MockPsycopg()
        dsn = "postgresql://neon_user:TopSecretPass99@ep-cool-rain.aws.neon.tech/quantpulse?sslmode=require"
        adapter = _DummyMarketAdapter(1_000_000_000.0)

        with mock.patch("backend.engine.postgres_state_store._resolve_psycopg", return_value=mock_pg):
            rt = VpsBotRuntime(
                db_path=":memory:",
                adapters={"INDODAX": adapter},
                database_url=dsn,
            )

            # Tick 1 (idle): populates initial vps_runtime_mode / exchange_connection_status in last_market_context -> 1 write.
            rt.run_background_tick(now_ms=1_700_000_000_000)
            writes_after_t1 = mock_pg.db["upsert_count"]
            self.assertEqual(writes_after_t1, 1)

            # Ticks 2, 3, 4 (idle 15s ticks where only heartbeat_ms changes) -> 0 writes!
            rt.run_background_tick(now_ms=1_700_000_015_000)
            rt.run_background_tick(now_ms=1_700_000_030_000)
            rt.run_background_tick(now_ms=1_700_000_045_000)
            self.assertEqual(mock_pg.db["upsert_count"], writes_after_t1)

            # 1. Start bot -> writes
            rt.start_bot_atomic({})
            self.assertEqual(mock_pg.db["upsert_count"], writes_after_t1 + 1)

            # 2. Config update -> writes
            rt.update_config_atomic({"order_capital": 4_500_000.0})
            self.assertEqual(mock_pg.db["upsert_count"], writes_after_t1 + 2)

            # 3. Entry Tranche 1 -> writes
            rt.last_market_context["market_regime"] = "STRONG_BULLISH"
            rt.open_cycle_tranche1_atomic(
                cycle_id="diff-cyc-1",
                exchange="INDODAX",
                pair="BTC/IDR",
                total_allocated_pair_capital=3_000_000.0,
                fill_price=1_000_000_000.0,
                now_ms=1_700_000_060_000,
                market_regime="STRONG_BULLISH",
            )
            writes_after_entry = mock_pg.db["upsert_count"]
            self.assertGreater(writes_after_entry, writes_after_t1 + 2)

            # 4. Safety order -> writes
            fill, so_msg = rt.deploy_safety_order_atomic(
                cycle_id="diff-cyc-1",
                fill_price=950_000_000.0,
                now_ms=1_700_000_075_000,
            )
            self.assertIsNotNone(fill)
            self.assertEqual(so_msg, "OK")
            writes_after_so = mock_pg.db["upsert_count"]
            self.assertEqual(writes_after_so, writes_after_entry + 1)

            # 5. Sell / close -> writes
            decision = rt.process_tick_or_attempt_sell_atomic(
                cycle_id="diff-cyc-1",
                best_bid_price=1_100_000_000.0,
                force_exit_requested=True,
                trigger_reason="MANUAL_TAKE_PROFIT",
                now_ms=1_700_000_090_000,
            )
            self.assertTrue(decision.allowed)
            writes_after_sell = mock_pg.db["upsert_count"]
            self.assertEqual(writes_after_sell, writes_after_so + 1)

            # 6. Stop bot -> writes
            rt.stop_bot_atomic("User stopped bot")
            writes_after_stop = mock_pg.db["upsert_count"]
            self.assertEqual(writes_after_stop, writes_after_sell + 1)

            # 7. Subsequent idle ticks with no state or context change -> 0 writes!
            rt.run_background_tick(now_ms=1_700_000_105_000)
            rt.run_background_tick(now_ms=1_700_000_120_000)
            self.assertEqual(mock_pg.db["upsert_count"], writes_after_stop)

            # 8. last_market_context change -> writes once, then idle ticks skip again!
            rt.last_market_context["price"] = 1_050_000_000.0
            rt.run_background_tick(now_ms=1_700_000_135_000)
            self.assertEqual(mock_pg.db["upsert_count"], writes_after_stop + 1)
            rt.run_background_tick(now_ms=1_700_000_150_000)
            self.assertEqual(mock_pg.db["upsert_count"], writes_after_stop + 1)

            rt._store.close()

    def test_database_url_and_password_never_logged_or_leaked(self) -> None:
        secret_pw = "NeonSuperSecret_Pass123!"
        dsn = f"postgresql://quant_user:{secret_pw}@ep-hidden-host.aws.neon.tech/quantpulse?sslmode=require"

        def _failing_connect(*_args: Any, **_kwargs: Any) -> Any:
            raise RuntimeError(f"Connection failed for {dsn}")

        store = PostgresStateStore(database_url=dsn)
        fake_pg = SimpleNamespace(connect=_failing_connect)
        with mock.patch("backend.engine.postgres_state_store._resolve_psycopg", return_value=fake_pg):
            with self.assertLogs("backend.engine.postgres_state_store", level=logging.WARNING) as cm:
                loaded = store.load_state()
                saved = store.save_state_if_changed({"bot_running": True})
            self.assertIsNone(loaded)
            self.assertFalse(saved)
            joined_logs = "\n".join(cm.output)
            self.assertNotIn(secret_pw, joined_logs)
            self.assertNotIn(dsn, joined_logs)
            self.assertIn("[REDACTED]", joined_logs)

        with mock.patch.dict(os.environ, {"DATABASE_URL": dsn}, clear=False):
            self.assertNotIn(secret_pw, redact_secrets(f"Error connecting to {dsn}"))
            self.assertNotIn(secret_pw, redact_database_error(f"URI={dsn}", dsn))

    def test_canonical_digest_ignores_volatile_heartbeat_ms(self) -> None:
        p1 = {"bot_running": False, "last_market_context": {"market_regime": "SIDEWAYS", "heartbeat_ms": 1000}}
        p2 = {"bot_running": False, "last_market_context": {"market_regime": "SIDEWAYS", "heartbeat_ms": 16000}}
        self.assertEqual(compute_state_digest(p1), compute_state_digest(p2))
        self.assertNotIn("heartbeat_ms", canonicalize_state_payload(p1)["last_market_context"])


if __name__ == "__main__":
    unittest.main()
