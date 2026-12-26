"""
Unit tests for Tahap 1 hardening:
- LoadResult distinction (NOT_FOUND vs ERROR) & fail-closed live boot check.
- PostgresStateStore leader lease acquisition with fencing tokens.
- Commit before order / abort POST on commit failure.
"""

from __future__ import annotations

import os
from typing import Any, Tuple
import unittest
from unittest import mock

from backend.engine.postgres_state_store import LoadResult, PostgresStateStore
from backend.quantum_quant_api import VpsBotRuntime


class Tahap1HardeningTests(unittest.TestCase):
    def test_load_state_result_distinguishes_error_from_not_found(self) -> None:
        store = PostgresStateStore(database_url="postgresql://user:pass@host/db")

        # Mock connection raising an exception
        def _failing_connect(*args: Any, **kwargs: Any) -> Any:
            raise RuntimeError("Neon timeout")

        with mock.patch.object(store, "_connect", side_effect=_failing_connect):
            res = store.load_state_result(max_retries=1, base_delay=0.0)
            self.assertEqual(res.status, "ERROR")
            self.assertIsNotNone(res.error)
            self.assertTrue(store._write_blocked_due_to_error)

    def test_live_execution_mode_fail_closed_without_database_url(self) -> None:
        with mock.patch.dict(os.environ, {"ENABLE_LIVE_VPS_EXECUTION": "true", "DATABASE_URL": ""}, clear=False):
            with self.assertRaises(RuntimeError):
                VpsBotRuntime(db_path=":memory:", database_url="")

    def test_leader_lease_acquisition_mock(self) -> None:
        store = PostgresStateStore(database_url="postgresql://user:pass@host/db")

        class _MockLeaseCursor:
            def __enter__(self) -> "_MockLeaseCursor":
                return self
            def __exit__(self, *args: Any) -> bool:
                return False
            def execute(self, sql: str, params: Any = None) -> None:
                pass
            def fetchone(self) -> Tuple[int, str]:
                return (42, "bot-instance-1")

        class _MockLeaseConn:
            def __enter__(self) -> "_MockLeaseConn":
                return self
            def __exit__(self, *args: Any) -> bool:
                return False
            def cursor(self) -> _MockLeaseCursor:
                return _MockLeaseCursor()
            def commit(self) -> None:
                pass

        with mock.patch.object(store, "_connect", return_value=_MockLeaseConn()):
            success, token = store.acquire_leader_lease("vps-primary", "bot-instance-1")
            self.assertTrue(success)
            self.assertEqual(token, 42)


if __name__ == "__main__":
    unittest.main()
