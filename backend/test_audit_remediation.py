"""Audit Remediation verification suite (K4, T4, T5) — runnable via unittest and pytest."""

from __future__ import annotations

import os
import tempfile
import unittest

from backend.quantum_quant_api import (
    AuthRateLimiter,
    VpsBotRuntime,
    verify_api_token_for_ip,
)


class AuditRemediationBackendTests(unittest.TestCase):
    def test_k4_close_position_rejects_live_spot_without_mutating_cycle(self) -> None:
        from backend.quantum_quant_api import LiveSpotCloseForbidden

        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "k4.db")
            rt = VpsBotRuntime(db_path=db_path)
            try:
                rt.execution_mode = "live_spot"
                cyc, msg = rt.open_cycle_tranche1_atomic(
                    cycle_id="k4-live-1",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    market_regime="BULLISH_TREND",
                    structural_4h_classification="CONFIRMED_4H_BREAKOUT",
                )
                self.assertIsNotNone(cyc, msg)
                with self.assertRaises(LiveSpotCloseForbidden):
                    rt.close_position_atomic(
                        cycle_id="k4-live-1",
                        best_bid_price=999_999.0,
                        trigger_reason="MANUAL_OVERRIDE",
                    )
                self.assertFalse(rt.cycles["k4-live-1"].closed)
                self.assertEqual(rt.live_stats["total_trades_closed"], 0)
            finally:
                rt._store.close()

    def test_k4_close_position_still_allows_paper_cycle(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "k4_paper.db")
            rt = VpsBotRuntime(db_path=db_path)
            try:
                rt.execution_mode = "paper"
                cyc, msg = rt.open_cycle_tranche1_atomic(
                    cycle_id="k4-paper-1",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    market_regime="BULLISH_TREND",
                    structural_4h_classification="CONFIRMED_4H_BREAKOUT",
                )
                self.assertIsNotNone(cyc, msg)
                decision = rt.close_position_atomic(
                    cycle_id="k4-paper-1",
                    best_bid_price=55_000.0,
                    trigger_reason="MANUAL_OVERRIDE",
                )
                self.assertTrue(decision.allowed)
                self.assertTrue(rt.cycles["k4-paper-1"].closed)
            finally:
                rt._store.close()

    def test_t4_process_tick_commit_failure_rolls_back_in_memory_state(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            db_path = os.path.join(tmp, "t4.db")
            rt = VpsBotRuntime(db_path=db_path)
            try:
                rt.execution_mode = "paper"
                cyc, msg = rt.open_cycle_tranche1_atomic(
                    cycle_id="t4-1",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=50_000.0,
                    market_regime="BULLISH_TREND",
                    structural_4h_classification="CONFIRMED_4H_BREAKOUT",
                )
                self.assertIsNotNone(cyc, msg)
                before_wallet = rt.wallets["usdt_available"]
                before_trades = rt.stats["total_trades_closed"]
                before_fees = rt.stats["total_fees_taxes_usdt"]
                before_wins = rt.stats["total_wins"]
                before_closed_len = len(rt.closed_trades)
                before_logs_len = len(rt.execution_logs)
                before_cooldown = dict(rt.cooldown_until_ms)
                before_peak = rt.cycles["t4-1"].peak_price_since_bep

                def _fail_commit(**_kwargs):
                    raise RuntimeError("simulated SQLite disk full")

                orig_commit = rt._store.commit_atomic
                rt._store.commit_atomic = _fail_commit  # type: ignore[method-assign]
                try:
                    with self.assertRaises(RuntimeError):
                        rt.process_tick_or_attempt_sell_atomic(
                            cycle_id="t4-1",
                            best_bid_price=60_000.0,
                            force_exit_requested=True,
                            trigger_reason="MANUAL_OVERRIDE",
                        )
                finally:
                    rt._store.commit_atomic = orig_commit  # type: ignore[method-assign]

                self.assertFalse(rt.cycles["t4-1"].closed)
                self.assertEqual(rt.cycles["t4-1"].peak_price_since_bep, before_peak)
                self.assertEqual(rt.wallets["usdt_available"], before_wallet)
                self.assertEqual(rt.stats["total_trades_closed"], before_trades)
                self.assertEqual(rt.stats["total_fees_taxes_usdt"], before_fees)
                self.assertEqual(rt.stats["total_wins"], before_wins)
                self.assertEqual(len(rt.closed_trades), before_closed_len)
                self.assertEqual(len(rt.execution_logs), before_logs_len)
                self.assertEqual(rt.cooldown_until_ms, before_cooldown)
            finally:
                rt._store.close()

    def test_t5_rate_limiter_tracks_per_ip_and_never_locks_valid_token(self) -> None:
        old_token = os.environ.get("QUANTUM_API_TOKEN")
        os.environ["QUANTUM_API_TOKEN"] = "super-secret-owner-token"
        try:
            limiter = AuthRateLimiter(max_attempts=3, window_sec=60.0)
            # Attacker IP A exhausts failure quota with wrong tokens.
            for t in (0.0, 1.0, 2.0):
                ok, code, _detail, _retry = verify_api_token_for_ip(
                    "wrong-token",
                    client_ip="203.0.113.10",
                    limiter=limiter,
                    now_sec=t,
                )
                self.assertFalse(ok)
                self.assertEqual(code, 401)
            ok4, code4, _detail4, retry4 = verify_api_token_for_ip(
                "wrong-token",
                client_ip="203.0.113.10",
                limiter=limiter,
                now_sec=3.0,
            )
            self.assertFalse(ok4)
            self.assertEqual(code4, 429)
            self.assertGreater(retry4, 0.0)

            # Different IP B is NOT locked by IP A.
            ok_b, code_b, _detail_b, _retry_b = verify_api_token_for_ip(
                "wrong-token",
                client_ip="198.51.100.7",
                limiter=limiter,
                now_sec=3.5,
            )
            self.assertFalse(ok_b)
            self.assertEqual(code_b, 401)

            # Owner with valid token is NEVER locked out (even from the SAME IP A).
            ok_owner, code_owner, _detail_owner, _retry_owner = verify_api_token_for_ip(
                "super-secret-owner-token",
                client_ip="203.0.113.10",
                limiter=limiter,
                now_sec=4.0,
            )
            self.assertTrue(ok_owner)
            self.assertEqual(code_owner, 200)

            # Repeated valid requests do NOT trigger 429.
            for i in range(10):
                ok_rep, code_rep, _detail_rep, _retry_rep = verify_api_token_for_ip(
                    "super-secret-owner-token",
                    client_ip="192.0.2.5",
                    limiter=limiter,
                    now_sec=10.0 + i,
                )
                self.assertTrue(ok_rep)
                self.assertEqual(code_rep, 200)
        finally:
            if old_token is None:
                os.environ.pop("QUANTUM_API_TOKEN", None)
            else:
                os.environ["QUANTUM_API_TOKEN"] = old_token


if __name__ == "__main__":
    unittest.main()
