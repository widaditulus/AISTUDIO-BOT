"""Bearish-regime parity tests: fail-closed gate, 0..4 Spot scorer, ATR SO spacing."""
import unittest

from backend.engine.profit_guard_executor import (
    dynamic_safety_order_distance_pct,
    evaluate_market_regime_entry_gate,
    evaluate_spot_reversal_confirmation,
)


class RegimeGateDefaultTest(unittest.TestCase):
    def test_default_stays_fail_closed(self) -> None:
        for regime in ("STRONG_DOWNTREND", "BEARISH_CORRECTION", "MYSTERY_REGIME"):
            allowed, _ = evaluate_market_regime_entry_gate(regime)
            self.assertFalse(allowed, regime)

        allowed, _ = evaluate_market_regime_entry_gate("STRONG_DOWNTREND", "VALID_BREAKOUT_BEAR")
        self.assertFalse(allowed)

        # Existing reversal override is preserved.
        allowed, _ = evaluate_market_regime_entry_gate(
            "STRONG_DOWNTREND", has_15m_60m_bullish_reversal=True
        )
        self.assertTrue(allowed)

        # Opt-in flag alone is fail-closed: missing/invalid scorer result is rejected.
        allowed, _ = evaluate_market_regime_entry_gate(
            "STRONG_DOWNTREND", allow_bearish_spot_reversal_entry=True
        )
        self.assertFalse(allowed)

        allowed, _ = evaluate_market_regime_entry_gate(
            "STRONG_DOWNTREND",
            allow_bearish_spot_reversal_entry=True,
            spot_reversal_confirmation={"accepted": False, "score": 2},
        )
        self.assertFalse(allowed)

        allowed, _ = evaluate_market_regime_entry_gate(
            "STRONG_DOWNTREND",
            allow_bearish_spot_reversal_entry=True,
            spot_reversal_confirmation={"accepted": True, "score": 3},
        )
        self.assertTrue(allowed)


class SpotScoreParityTest(unittest.TestCase):
    def test_k1_is_mandatory_and_floor_is_1_10(self) -> None:
        base = dict(
            k1_mss_body_close=True,
            k2_capitulation=True,
            k3_rsi_bullish_divergence=True,
            k4_retest_or_fvg_with_rr=False,
        )
        accepted = evaluate_spot_reversal_confirmation(
            **base, net_profit_pct=1.10, risk_reward_ratio=1.5
        )
        self.assertEqual(3, accepted["score"])
        self.assertTrue(accepted["accepted"])

        no_k1 = evaluate_spot_reversal_confirmation(
            **{**base, "k1_mss_body_close": False}, net_profit_pct=2.0, risk_reward_ratio=2.0
        )
        self.assertFalse(no_k1["accepted"])

        low_net = evaluate_spot_reversal_confirmation(
            **base, net_profit_pct=1.09, risk_reward_ratio=2.0
        )
        self.assertFalse(low_net["accepted"])

        low_rr = evaluate_spot_reversal_confirmation(
            **base, net_profit_pct=2.0, risk_reward_ratio=1.49
        )
        self.assertFalse(low_rr["accepted"])

        score_two = evaluate_spot_reversal_confirmation(
            k1_mss_body_close=True,
            k2_capitulation=False,
            k3_rsi_bullish_divergence=False,
            k4_retest_or_fvg_with_rr=True,
            net_profit_pct=2.0,
            risk_reward_ratio=2.0,
        )
        self.assertEqual(2, score_two["score"])
        self.assertFalse(score_two["accepted"])


class DynamicSafetyOrderParityTest(unittest.TestCase):
    def test_atr_distance_never_shrinks_below_configured(self) -> None:
        self.assertEqual(2.5, float(dynamic_safety_order_distance_pct(2.5, 0.5)))
        self.assertEqual(4.5, float(dynamic_safety_order_distance_pct(2.5, 3.0)))
        self.assertEqual(6.0, float(dynamic_safety_order_distance_pct(2.5, 3.0, atr_multiplier=9.0)))
        self.assertGreaterEqual(float(dynamic_safety_order_distance_pct(2.5, float("nan"))), 2.5)


# BEHAVIOR_CHANGE (WP-S2c): Futures removed (Spot-only).
class SpotOnlyAfterFuturesRemovalTest(unittest.TestCase):
    def test_short_rally_helper_is_removed(self) -> None:
        import backend.engine.profit_guard_executor as pge
        self.assertFalse(hasattr(pge, "evaluate_short_sell_on_rally"))

    def test_spot_reversal_floor_still_1_10(self) -> None:
        res = evaluate_spot_reversal_confirmation(
            k1_mss_body_close=True,
            k2_capitulation=True,
            k3_rsi_bullish_divergence=True,
            k4_retest_or_fvg_with_rr=False,
            net_profit_pct=1.10,
            risk_reward_ratio=1.5,
        )
        self.assertTrue(res["accepted"])

    def test_spot_reversal_requires_k1(self) -> None:
        res = evaluate_spot_reversal_confirmation(
            k1_mss_body_close=False,
            k2_capitulation=True,
            k3_rsi_bullish_divergence=True,
            k4_retest_or_fvg_with_rr=True,
            net_profit_pct=2.0,
            risk_reward_ratio=2.0,
        )
        self.assertFalse(res["accepted"])

if __name__ == "__main__":
    unittest.main()
