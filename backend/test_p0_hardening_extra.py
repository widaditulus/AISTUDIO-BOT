"""Extra P0 regression coverage: live_spot reset protection and fail-closed regime gate."""
import unittest
from decimal import Decimal

from backend.engine.profit_guard_executor import ProfitGuardExecutor, evaluate_market_regime_entry_gate
from backend.quantum_quant_api import VpsBotRuntime, merge_backtest_with_live_ledger


class LiveSpotResetProtectionTest(unittest.TestCase):
    def test_reset_in_live_spot_keeps_wallets_and_stats(self) -> None:
        rt = VpsBotRuntime(db_path=":memory:")
        try:
            rt.execution_mode = "live_spot"
            rt.bot_running = True
            rt.wallets["usdt_available"] = 123.45
            rt.wallets["idr_available"] = 6_700_000.0
            rt.stats["total_trades_closed"] = 2

            with self.assertRaises(ValueError):
                rt.reset_simulation_atomic({"restore_usdt": -1.0})

            with self.assertRaises(ValueError):
                rt.reset_simulation_atomic({"restore_usdt": 1.0, "restore_idr": 2.0})
            self.assertTrue(rt.bot_running)
            self.assertEqual(123.45, rt.wallets["usdt_available"])
            self.assertEqual(6_700_000.0, rt.wallets["idr_available"])
            self.assertEqual(2, rt.stats["total_trades_closed"])
        finally:
            rt._store.close()


class RuntimeAtomicityTest(unittest.TestCase):
    def test_commit_failure_rolls_back_in_memory_wallet_cycle_and_stats(self) -> None:
        rt = VpsBotRuntime(db_path=":memory:")
        try:
            rt.execution_mode = "paper"
            rt.wallets["idr_available"] = 10_000_000.0
            rt.wallets["idr_initial_capital"] = 10_000_000.0

            def boom(*args, **kwargs):
                raise RuntimeError("disk full")

            rt._store.commit_atomic = boom
            with self.assertRaises(RuntimeError):
                rt.open_cycle_tranche1_atomic(
                    cycle_id="rollback-1",
                    exchange="INDODAX",
                    pair="BTC/IDR",
                    total_allocated_pair_capital=1_000_000.0,
                    fill_price=1_000_000.0,
                    market_regime="STRONG_BULLISH",
                )
            self.assertEqual(10_000_000.0, rt.wallets["idr_available"])
            self.assertNotIn("rollback-1", rt.cycles)
            self.assertEqual(0, rt.stats["total_fees_taxes_idr"])
        finally:
            rt._store.close()

    def test_expired_metrics_are_separate_from_win_rate(self) -> None:
        merged = merge_backtest_with_live_ledger(
            backtest_rows=[
                {"strategy_name": "Sniper", "wins": 1, "losses": 1, "avg_net_profit_pct": 1.0}
            ],
            live_stats={
                "Sniper": {
                    "live_wins": 1,
                    "live_losses": 1,
                    "live_expired": 1,
                    "live_pending": 0,
                    "live_returns": [2.0, -1.0],
                    "expired_returns": [0.5],
                }
            },
        )[0]
        self.assertEqual(50.0, merged["win_rate_pct"])
        self.assertEqual(0.5, merged["avg_realized_net_pct"])
        self.assertEqual(3, merged["total_resolved"])


class IndodaxProFeeParityTest(unittest.TestCase):
    def test_standard_mode_matches_official_pro_table(self) -> None:
        ex = ProfitGuardExecutor()
        idr = ex.cost_spec_for("INDODAX", "BTC/IDR", "STANDARD_PPN_PPH")
        self.assertEqual(Decimal("0.002111"), idr.entry_total_cost_dec)
        self.assertEqual(Decimal("0.004211"), idr.exit_total_cost_dec)
        self.assertEqual(Decimal("0.006322"), idr.entry_total_cost_dec + idr.exit_total_cost_dec)

        usdt = ex.cost_spec_for("INDODAX", "BTC/USDT", "INDODAX_USDT")
        self.assertEqual(Decimal("0.002922"), usdt.entry_total_cost_dec)
        self.assertEqual(Decimal("0.002922"), usdt.exit_total_cost_dec)


class MarketRegimeGateFailClosedTest(unittest.TestCase):
    def test_blocked_and_unknown_regimes_are_rejected(self) -> None:
        for regime in ("BEARISH_CORRECTION", "STRONG_DOWNTREND", "MYSTERY_REGIME", " bearish_correction "):
            allowed, reason = evaluate_market_regime_entry_gate(regime)
            self.assertFalse(allowed, f"{regime} should be blocked: {reason}")

        for structural in ("FALSE_BREAKOUT_TRAP", "VALID_BREAKOUT_BEAR"):
            allowed, reason = evaluate_market_regime_entry_gate("SIDEWAYS_RANGING", structural)
            self.assertFalse(allowed, f"{structural} should be blocked: {reason}")

        allowed, _ = evaluate_market_regime_entry_gate("STRONG_BULLISH")
        self.assertTrue(allowed)
        allowed, _ = evaluate_market_regime_entry_gate(
            "BEARISH_CORRECTION",
            has_15m_60m_bullish_reversal=True,
        )
        self.assertTrue(allowed)


if __name__ == "__main__":
    unittest.main()
