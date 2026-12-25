import unittest
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from backend.quantum_quant_api import (
    ELIGIBILITY_HIGH_RISK,
    ELIGIBILITY_LAYAK,
    ExchangeFeeRegistry,
    MarketRegime,
    OhlcvCandle,
    SignalAuditLedger,
    analyze_market_snapshot,
    run_rolling_regime_backtest,
)


def make_trend_candles(count: int, start_price: float, step_pct: float, volatility_pct: float = 0.008):
    candles = []
    price = start_price
    ts = 1_700_000_000_000
    for i in range(count):
        open_p = price * 0.9985
        price = price * (1.0 + step_pct)
        high = max(open_p, price) * (1.0 + volatility_pct)
        low = min(open_p, price) * (1.0 - volatility_pct)
        candles.append(OhlcvCandle(ts + i * 900_000, open_p, high, low, price, 100.0 + (i % 7) * 20.0))
    return candles


def make_pullback_uptrend_candles(count: int = 110, start_price: float = 100_000_000.0):
    candles = []
    price = start_price
    ts = 1_700_000_000_000
    for i in range(count):
        phase = i % 10
        if phase in (5, 6, 7):
            step = -0.011
        elif phase == 8:
            step = 0.015
        else:
            step = 0.0065
        open_p = price * (1.001 if step < 0 else 0.996)
        price = price * (1.0 + step)
        high = max(open_p, price) * 1.012
        low = min(open_p, price) * 0.990
        vol = 260.0 if phase == 8 else 110.0
        candles.append(OhlcvCandle(ts + i * 900_000, open_p, high, low, price, vol))
    return candles


class QuantumQuantApiTests(unittest.TestCase):
    def test_immutable_fee_registry_constants_are_static_and_isolated(self):
        idr = ExchangeFeeRegistry.official_spec_for("INDODAX", "BTC/IDR")
        self.assertAlmostEqual(idr.maker_fee_pct, 0.10, places=4)
        self.assertAlmostEqual(idr.taker_fee_pct, 0.20, places=4)
        self.assertAlmostEqual(idr.bourse_fee_pct, 0.0111, places=4)
        self.assertAlmostEqual(idr.ppn_buy_pct, 0.00, places=4)
        self.assertAlmostEqual(idr.pph_sell_pct, 0.21, places=4)
        self.assertAlmostEqual(idr.maker_roundtrip_pct, 0.4322, places=4)
        self.assertAlmostEqual(idr.taker_roundtrip_pct, 0.6322, places=4)

        usdt = ExchangeFeeRegistry.official_spec_for("INDODAX", "BTC/USDT")
        self.assertAlmostEqual(usdt.maker_fee_pct, 0.03, places=4)
        self.assertAlmostEqual(usdt.taker_fee_pct, 0.06, places=4)
        self.assertAlmostEqual(usdt.bourse_fee_pct, 0.0222, places=4)
        self.assertAlmostEqual(usdt.ppn_buy_pct, 0.21, places=4)
        self.assertAlmostEqual(usdt.pph_sell_pct, 0.21, places=4)
        self.assertAlmostEqual(usdt.maker_roundtrip_pct, 0.5244, places=4)
        self.assertAlmostEqual(usdt.taker_roundtrip_pct, 0.5844, places=4)

        slip1 = ExchangeFeeRegistry.estimate_execution_slippage_pct(0.5, is_market_order=True)
        slip2 = ExchangeFeeRegistry.estimate_execution_slippage_pct(4.0, is_market_order=True)
        self.assertNotEqual(slip1, slip2)
        self.assertAlmostEqual(
            ExchangeFeeRegistry.official_spec_for("INDODAX", "BTC/IDR").maker_roundtrip_pct,
            0.4322,
            places=4,
        )

    def test_single_source_of_truth_live_price_sync_and_bullish_invariants(self):
        candles_15m = make_trend_candles(120, 800_000_000.0, 0.0025)
        candles_1h = make_trend_candles(220, 750_000_000.0, 0.002)
        live_price = round(candles_15m[-1].close * 1.002, 2)
        ts = 1_765_000_000_000

        res = analyze_market_snapshot(
            exchange="INDODAX",
            pair="BTC/IDR",
            live_price=live_price,
            timestamp_ms=ts,
            candles_15m=candles_15m,
            candles_1h=candles_1h,
            ledger=SignalAuditLedger(":memory:"),
        )
        self.assertEqual(res["brand"], "Quantum Pro")
        self.assertEqual(res["live_price"], live_price)
        self.assertEqual(res["chart_last_close"], live_price)
        self.assertEqual(res["synced_timestamp_ms"], ts)
        self.assertIn("Akurasi:", res["primary_strategy_accuracy_badge"])
        self.assertGreaterEqual(len(res["strategy_accuracy_summary"]), 4)

        setup = res["primary_setup"]
        self.assertFalse(setup["is_no_trade_zone"])
        self.assertTrue(setup["bot_execution_enabled"])
        self.assertLess(setup["stop_loss_price"], setup["buy_pullback_price"])
        self.assertLess(setup["buy_pullback_price"], setup["breakeven_price"])
        self.assertLess(setup["breakeven_price"], setup["target_take_profit_price"])
        self.assertGreaterEqual(setup["net_profit_after_fee_pct"], 0.50)
        self.assertGreaterEqual(setup["risk_reward_ratio"], 1.50)

        self.assertLess(setup["breakout_sl_price"], setup["buy_breakout_price"])
        self.assertLess(setup["buy_breakout_price"], setup["breakout_breakeven_price"])
        self.assertLess(setup["breakout_breakeven_price"], setup["breakout_tp_price"])

    def test_bearish_correction_keeps_pullback_below_live_price_and_downtrend_locks_no_trade_zone(self):
        candles_15m = make_trend_candles(120, 950_000_000.0, -0.003)
        candles_1h = make_trend_candles(220, 1_100_000_000.0, -0.002)
        live_price = candles_15m[-1].close * 0.998

        res = analyze_market_snapshot(
            exchange="INDODAX",
            pair="BTC/IDR",
            live_price=live_price,
            timestamp_ms=1_765_000_000_000,
            candles_15m=candles_15m,
            candles_1h=candles_1h,
            ledger=SignalAuditLedger(":memory:"),
        )
        setup = res["primary_setup"]
        self.assertLess(setup["buy_pullback_price"], live_price)
        self.assertLess(setup["stop_loss_price"], setup["buy_pullback_price"])
        self.assertLess(setup["breakeven_price"], setup["target_take_profit_price"])
        self.assertGreater(setup["net_profit_after_fee_pct"], 0.0)
        self.assertIn(res["market_regime"], (MarketRegime.BEARISH_CORRECTION.value, MarketRegime.STRONG_DOWNTREND.value))
        self.assertTrue(setup["is_no_trade_zone"])
        self.assertEqual(setup["headline"], "WAIT & SEE / NO-TRADE ZONE")
        self.assertFalse(setup["bot_execution_enabled"])

    def test_multi_timeframe_setups_enforce_min_net_profit_floors(self):
        candles_15m = make_trend_candles(120, 800_000_000.0, 0.002)
        candles_1h = make_trend_candles(220, 750_000_000.0, 0.002)
        res = analyze_market_snapshot(
            exchange="BINANCE",
            pair="BTC/USDT",
            live_price=95_000.0,
            timestamp_ms=1_765_000_000_000,
            candles_15m=candles_15m,
            candles_1h=candles_1h,
            ledger=SignalAuditLedger(":memory:"),
        )
        mtf = {m["horizon"]: m for m in res["multi_timeframe_setups"]}
        self.assertGreaterEqual(mtf["1H"]["net_profit_pct"], 0.50)
        self.assertGreaterEqual(mtf["6H"]["net_profit_pct"], 1.50)
        self.assertGreaterEqual(mtf["24H"]["net_profit_pct"], 1.50)
        self.assertGreaterEqual(mtf["FUTURE_3_7D"]["net_profit_pct"], 1.50)
        self.assertIn("bullish_scenario", mtf["FUTURE_3_7D"])
        self.assertIn("bearish_scenario", mtf["FUTURE_3_7D"])

    def test_rolling_regime_backtest_detects_real_wins_and_high_risk_eligibility(self):
        fee_spec = ExchangeFeeRegistry.official_spec_for("INDODAX", "BTC/IDR")
        uptrend = make_pullback_uptrend_candles(110, 100_000_000.0)
        up_rows = run_rolling_regime_backtest(MarketRegime.STRONG_BULLISH, fee_spec, uptrend, uptrend, uptrend)
        pullback_row = next(r for r in up_rows if r["strategy_id"] == "EMA_PULLBACK_TREND")
        self.assertGreater(pullback_row["total_trades"], 0)
        self.assertGreaterEqual(pullback_row["win_rate_pct"], 50.0)
        self.assertEqual(pullback_row["eligibility_status"], ELIGIBILITY_LAYAK)

        downtrend = make_trend_candles(110, 200_000_000.0, -0.004)
        down_rows = run_rolling_regime_backtest(MarketRegime.STRONG_DOWNTREND, fee_spec, downtrend, downtrend, downtrend)
        mom_down = next(r for r in down_rows if r["strategy_id"] == "MOMENTUM_IMPULSE")
        self.assertEqual(mom_down["eligibility_status"], ELIGIBILITY_HIGH_RISK)

    def test_sqlite_signal_audit_ledger_transitions_win_loss_and_expired(self):
        ledger = SignalAuditLedger(":memory:")
        ts0 = 1_765_000_000_000
        # 1) Signal hitting Net TP -> WIN
        sig_win = ledger.record_signal(
            exchange="BINANCE",
            pair="BTC/USDT",
            timeframe="15m",
            strategy_name="EMA Pullback Trend",
            market_regime="STRONG_BULLISH",
            entry_price=50_000.0,
            breakeven_price=50_100.2,
            net_tp_price=50_800.0,
            sl_price=49_500.0,
            created_at=ts0,
        )
        self.assertIsNotNone(sig_win)

        # 2) Signal hitting SL -> LOSS
        sig_loss = ledger.record_signal(
            exchange="BINANCE",
            pair="ETH/USDT",
            timeframe="15m",
            strategy_name="Momentum Impulse (Breakout)",
            market_regime="WEAK_BULLISH",
            entry_price=3_000.0,
            breakeven_price=3_006.0,
            net_tp_price=3_050.0,
            sl_price=2_970.0,
            created_at=ts0,
        )
        self.assertIsNotNone(sig_loss)

        # 3) Signal timing out -> EXPIRED
        sig_exp = ledger.record_signal(
            exchange="BINANCE",
            pair="SOL/USDT",
            timeframe="15m",
            strategy_name="Beli Rendah · Support Bounce",
            market_regime="SIDEWAYS_RANGING",
            entry_price=150.0,
            breakeven_price=150.35,
            net_tp_price=153.0,
            sl_price=147.0,
            created_at=ts0,
        )
        self.assertIsNotNone(sig_exp)

        ledger.evaluate_pending_signals(
            exchange="BINANCE",
            pair="BTC/USDT",
            candles=[OhlcvCandle(ts0 + 60_000, 50_000.0, 50_900.0, 49_950.0, 50_850.0, 100.0)],
            live_price=50_850.0,
            now_ms=ts0 + 120_000,
        )
        ledger.evaluate_pending_signals(
            exchange="BINANCE",
            pair="ETH/USDT",
            candles=[OhlcvCandle(ts0 + 60_000, 3_000.0, 3_010.0, 2_960.0, 2_965.0, 100.0)],
            live_price=2_965.0,
            now_ms=ts0 + 120_000,
        )
        ledger.evaluate_pending_signals(
            exchange="BINANCE",
            pair="SOL/USDT",
            candles=[OhlcvCandle(ts0 + 60_000, 150.0, 151.0, 149.0, 150.5, 100.0)],
            live_price=150.5,
            now_ms=ts0 + 49 * 3600 * 1000,
        )

        btc_hist = ledger.get_history("BINANCE", "BTC/USDT")
        eth_hist = ledger.get_history("BINANCE", "ETH/USDT")
        sol_hist = ledger.get_history("BINANCE", "SOL/USDT")

        self.assertEqual(btc_hist[0]["status"], "WIN")
        self.assertGreater(btc_hist[0]["realized_net_pct"], 0.0)
        self.assertEqual(eth_hist[0]["status"], "LOSS")
        self.assertLess(eth_hist[0]["realized_net_pct"], 0.0)
        self.assertEqual(sol_hist[0]["status"], "EXPIRED")


class ProfitGuardAndStructural4hTests(unittest.TestCase):
    def _build_base_4h_range(
        self,
        count: int = 40,
        base_low: float = 98_000.0,
        base_high: float = 100_000.0,
        trend_bias: float = 0.0,
        bucket_start_ms: int = 1_765_008_000_000,  # divisible by 4h (14_400_000 ms)
    ):
        from engine.structural_4h import Candle4h, FOUR_HOURS_MS

        aligned_bucket = (bucket_start_ms // FOUR_HOURS_MS) * FOUR_HOURS_MS
        candles = []
        mid = (base_low + base_high) / 2.0
        step_u = mid * 0.001
        for i in range(count):
            idx_from_end = count - i
            ts = aligned_bucket - idx_from_end * FOUR_HOURS_MS
            center = mid + (i * trend_bias)
            if i % 4 == 0:
                c_open, c_close = center - 3.0 * step_u, center + 6.0 * step_u
            elif i % 4 == 2:
                c_open, c_close = center + 4.0 * step_u, center - 5.0 * step_u
            else:
                c_open, c_close = center - 1.5 * step_u, center + 2.0 * step_u
            high = max(c_open, c_close, base_high if i % 6 == 0 else center + 7.0 * step_u)
            low = min(c_open, c_close, base_low if i % 6 == 3 else center - 7.0 * step_u)
            candles.append(Candle4h(ts, c_open, high, low, c_close, 100.0))
        return aligned_bucket, candles

    def test_4h_clock_sync_enforces_post_close_buffer_and_wib_countdown(self):
        from engine.structural_4h import FOUR_HOURS_MS, compute_4h_clock_sync

        bucket = (1_765_008_000_000 // FOUR_HOURS_MS) * FOUR_HOURS_MS
        early_sync = compute_4h_clock_sync(bucket + 1_200)  # 1.2s after UTC 4H close
        self.assertFalse(early_sync.post_close_buffer_satisfied)
        self.assertAlmostEqual(early_sync.recommended_wait_seconds, 1.8, places=2)
        self.assertIn("WIB", early_sync.next_close_wib_label)

        ready_sync = compute_4h_clock_sync(bucket + 4_500)  # 4.5s after UTC 4H close
        self.assertTrue(ready_sync.post_close_buffer_satisfied)
        self.assertEqual(ready_sync.recommended_wait_seconds, 0.0)
        self.assertEqual(ready_sync.countdown_to_wib_close_min, 240)

    def test_structural_4h_classifies_bull_breakout_bear_breakout_trap_and_spring(self):
        from engine.structural_4h import AsyncStructural4hDetector, Candle4h, FOUR_HOURS_MS, Structural4hClassification

        detector = AsyncStructural4hDetector()
        bucket, base = self._build_base_4h_range(count=45, base_low=98_000.0, base_high=100_000.0, trend_bias=35.0)
        last_ts = bucket - FOUR_HOURS_MS

        # 1) VALID_BREAKOUT_BULL: strong green body above R_4H, small upper wick, >=1.5x vol
        bull_candles = base[:-1] + [
            Candle4h(last_ts, 99_600.0, 102_200.0, 99_500.0, 102_000.0, 220.0)
        ]
        bull_eval = detector.evaluate_sync("BINANCE", "BTC/USDT", bull_candles, live_price=102_100.0, now_ms=bucket + 5_000)
        self.assertEqual(bull_eval.classification, Structural4hClassification.VALID_BREAKOUT_BULL)
        self.assertTrue(bull_eval.entry_permitted)
        self.assertTrue(bull_eval.tier2_confirmed_event)

        # 2) FALSE_BREAKOUT_TRAP: spikes above R_4H, closes back inside <= R_4H, >=50% upper wick, low vol
        trap_candles = base[:-1] + [
            Candle4h(last_ts, 99_200.0, 102_800.0, 98_900.0, 99_300.0, 75.0)
        ]
        trap_eval = detector.evaluate_sync("BINANCE", "BTC/USDT", trap_candles, live_price=99_300.0, now_ms=bucket + 5_000)
        self.assertEqual(trap_eval.classification, Structural4hClassification.FALSE_BREAKOUT_TRAP)
        self.assertFalse(trap_eval.entry_permitted)

        # 3) FALSE_BREAKDOWN_SPRING: sweeps below S_4H, closes back >= S_4H, >=50% lower wick
        spring_candles = base[:-1] + [
            Candle4h(last_ts, 98_600.0, 98_900.0, 95_200.0, 98_700.0, 180.0)
        ]
        spring_eval = detector.evaluate_sync("BINANCE", "BTC/USDT", spring_candles, live_price=98_750.0, now_ms=bucket + 5_000)
        self.assertEqual(spring_eval.classification, Structural4hClassification.FALSE_BREAKDOWN_SPRING)
        self.assertTrue(spring_eval.entry_permitted)

        # 4) VALID_BREAKOUT_BEAR: downtrend EMA21 < EMA50 and clean breakdown below S_4H
        bear_bucket, bear_base = self._build_base_4h_range(count=45, base_low=98_000.0, base_high=100_000.0, trend_bias=-90.0)
        bear_candles = bear_base[:-1] + [
            Candle4h(bear_bucket - FOUR_HOURS_MS, 97_200.0, 97_400.0, 93_200.0, 93_400.0, 240.0)
        ]
        bear_eval = detector.evaluate_sync("BINANCE", "BTC/USDT", bear_candles, live_price=93_300.0, now_ms=bear_bucket + 5_000)
        self.assertEqual(bear_eval.classification, Structural4hClassification.VALID_BREAKOUT_BEAR)
        self.assertFalse(bear_eval.entry_permitted)

    def test_indodax_cross_exchange_anchor_blocks_isolated_idr_spike(self):
        from engine.structural_4h import AsyncStructural4hDetector, Candle4h, FOUR_HOURS_MS, Structural4hClassification

        detector = AsyncStructural4hDetector()
        bucket, base = self._build_base_4h_range(count=45, base_low=1_480_000_000.0, base_high=1_500_000_000.0, trend_bias=525_000.0)
        bull_candles = base[:-1] + [
            Candle4h(bucket - FOUR_HOURS_MS, 1_504_000_000.0, 1_544_000_000.0, 1_502_000_000.0, 1_540_000_000.0, 220.0)
        ]
        # +0.40% deviation (> +-0.15% threshold) -> must block entry
        blocked = detector.evaluate_sync(
            exchange="INDODAX",
            pair="BTC/IDR",
            candles_4h=bull_candles,
            live_price=1_540_000_000.0,
            now_ms=bucket + 5_000,
            indodax_implied_usdt_price=95_380.0,
            benchmark_usdt_price=95_000.0,
        )
        self.assertEqual(blocked.classification, Structural4hClassification.VALID_BREAKOUT_BULL)
        self.assertTrue(blocked.cross_anchor.required)
        self.assertFalse(blocked.cross_anchor.confirmed)
        self.assertFalse(blocked.entry_permitted)

        # Within +-0.15% -> allowed
        confirmed = detector.evaluate_sync(
            exchange="INDODAX",
            pair="BTC/IDR",
            candles_4h=bull_candles,
            live_price=1_540_000_000.0,
            now_ms=bucket + 5_000,
            indodax_implied_usdt_price=95_050.0,
            benchmark_usdt_price=95_000.0,
        )
        self.assertEqual(confirmed.classification, Structural4hClassification.VALID_BREAKOUT_BULL)
        self.assertTrue(confirmed.cross_anchor.confirmed)
        self.assertTrue(confirmed.entry_permitted)

    def test_profit_guard_exact_bep_min_exit_and_no_loss_sell_gatekeeper(self):
        from backend.engine.profit_guard_executor import ProfitGuardExecutor, SellGateStatus

        executor = ProfitGuardExecutor()

        # BEHAVIOR_CHANGE (WP-S5): Min Exit now includes the conservative slippage buffer.
        # Binance: 0.20% RT + 0.80% floor + 0.05% slip -> ~+1.05%
        b_cycle = executor.create_cycle_with_tranche1("b1", "BINANCE", "BTC/USDT", 1000.0, 100_000.0)
        _, b_bep, b_min_exit = executor.compute_exact_bep_and_min_exit(b_cycle)
        self.assertAlmostEqual((b_min_exit / 100_000.0 - 1.0) * 100.0, 1.05, delta=0.03)
        self.assertGreater(b_min_exit, b_bep)

        # HTX: 0.40% RT + 0.80% floor + 0.05% slip -> ~+1.26%
        h_cycle = executor.create_cycle_with_tranche1("h1", "HTX", "BTC/USDT", 1000.0, 100_000.0)
        _, _, h_min_exit = executor.compute_exact_bep_and_min_exit(h_cycle)
        self.assertAlmostEqual((h_min_exit / 100_000.0 - 1.0) * 100.0, 1.26, delta=0.03)

        # Indodax PRO Mode IDR (0.6322% RT + 0.80% floor + 0.10% slip -> ~+1.55%)
        i_cycle = executor.create_cycle_with_tranche1("i1", "INDODAX", "BTC/IDR", 10_000_000.0, 1_500_000_000.0)
        _, _, i_min_exit = executor.compute_exact_bep_and_min_exit(i_cycle)
        self.assertAlmostEqual(
            (i_min_exit / 1_500_000_000.0 - 1.0) * 100.0,
            1.55,
            delta=0.04,
        )

        # evaluate_sell_gate MUST be pure read-only (zero mutation on cycle)
        readonly_blocked = executor.evaluate_sell_gate(
            i_cycle, best_bid_price=1_470_000_000.0, trigger_reason="4H_BEARISH_REVERSAL"
        )
        self.assertFalse(readonly_blocked.allowed)
        self.assertEqual(readonly_blocked.status, SellGateStatus.SELL_BLOCKED_BELOW_NET_BEP)
        self.assertFalse(i_cycle.recovery_mode)
        self.assertEqual(i_cycle.sell_blocked_count, 0)

        # attempt_forced_exit MUST block below floor AND apply recovery side effects
        blocked = executor.attempt_forced_exit(
            i_cycle, best_bid_price=1_470_000_000.0, trigger_reason="4H_BEARISH_REVERSAL"
        )
        self.assertFalse(blocked.allowed)
        self.assertEqual(blocked.status, SellGateStatus.SELL_BLOCKED_BELOW_NET_BEP)
        self.assertTrue(i_cycle.recovery_mode)
        self.assertEqual(i_cycle.sell_blocked_count, 1)

        # Spot-only invariant blocks leverage > 1x
        i_cycle.leverage = 3.0
        lev_blocked = executor.evaluate_sell_gate(i_cycle, best_bid_price=1_600_000_000.0)
        self.assertFalse(lev_blocked.allowed)
        self.assertEqual(lev_blocked.status, SellGateStatus.SELL_BLOCKED_NON_SPOT)

    def test_4_tranche_smart_recovery_lowers_bep_and_trailing_tp_locks_profit(self):
        from backend.engine.profit_guard_executor import ProfitGuardExecutor, SellGateStatus

        executor = ProfitGuardExecutor()
        cycle = executor.create_cycle_with_tranche1("rec-1", "BINANCE", "BTC/USDT", 1000.0, 100_000.0)
        _, _, min_exit_t1 = executor.compute_exact_bep_and_min_exit(cycle)

        # Check safety order triggers after >= 3.0% drawdown (1.5 * 2.0% ATR_4H) at support + 15m bull div
        so_decision = executor.evaluate_safety_order_trigger(
            cycle=cycle,
            current_price=96_000.0,
            atr_4h_pct=2.0,
            at_verified_support_60m_or_4h=True,
            has_15m_rsi_bullish_divergence=True,
            is_false_breakdown_spring=False,
        )
        self.assertTrue(so_decision.should_deploy_safety_order)
        self.assertEqual(so_decision.next_tranche_number, 2)
        # BEHAVIOR_CHANGE (WP-S5): 4-tranche weights unified to 20/20/30/30.
        self.assertEqual(so_decision.allocation_pct, 20)

        executor.execute_safety_order(cycle, fill_price=96_000.0)
        self.assertEqual(cycle.active_tranches, 2)
        _, _, min_exit_t2 = executor.compute_exact_bep_and_min_exit(cycle)
        self.assertLess(min_exit_t2, min_exit_t1)

        # Price rebounds above min_exit_t2 -> Profit Floor Locked, tracks peak, exits on 0.35% callback
        tick_peak = executor.process_market_tick(cycle, best_bid_price=min_exit_t2 * 1.010)
        self.assertFalse(tick_peak.allowed)
        self.assertEqual(tick_peak.status, SellGateStatus.HOLD_FLOOR_LOCKED_TRACKING_PEAK)
        self.assertTrue(cycle.profit_floor_locked)

        # Pullback 0.45% (>= 0.35% callback) still strictly above min_exit_t2 -> SELL_APPROVED_TRAILING_TP
        exit_bid = cycle.peak_price_since_bep * (1.0 - 0.0045)
        self.assertGreater(exit_bid, min_exit_t2)
        tick_exit = executor.process_market_tick(cycle, best_bid_price=exit_bid)
        self.assertTrue(tick_exit.allowed)
        self.assertEqual(tick_exit.status, SellGateStatus.SELL_APPROVED_TRAILING_TP)
        self.assertGreater(tick_exit.projected_net_pnl_quote, 0.0)
        self.assertTrue(cycle.closed)

    def test_sniper_entry_and_telemetry_schema_payload(self):
        from backend.engine.profit_guard_executor import ProfitGuardExecutor
        from engine.structural_4h import AsyncStructural4hDetector, Candle4h, FOUR_HOURS_MS
        from backend.quantum_quant_api import evaluate_structural_4h_and_profit_guard

        detector = AsyncStructural4hDetector()
        executor = ProfitGuardExecutor()
        bucket, base = self._build_base_4h_range(count=45, base_low=98_000.0, base_high=100_000.0, trend_bias=35.0)
        bull_candles = base[:-1] + [
            Candle4h(bucket - FOUR_HOURS_MS, 99_600.0, 102_200.0, 99_500.0, 102_000.0, 220.0)
        ]
        eval_4h = detector.evaluate_sync("BINANCE", "BTC/USDT", bull_candles, live_price=102_100.0, now_ms=bucket + 5_000)

        # Sufficient top-3 depth -> < 0.08% slippage -> allowed
        sniper_ok = executor.evaluate_sniper_entry(
            exchange="BINANCE",
            pair="BTC/USDT",
            total_pair_capital=1000.0,
            structural_4h=eval_4h,
            close_60m=102_100.0,
            ema21_60m=101_000.0,
            bullish_div_60m=False,
            ema9_15m=102_000.0,
            ema21_15m=101_500.0,
            vol_rising_15m=True,
            ema9_5m=102_050.0,
            ema21_5m=101_900.0,
            vol_rising_5m=True,
            top_asks=[(102_100.0, 0.5), (102_110.0, 0.5), (102_120.0, 0.5)],
            predicted_target_move_pct=1.2,
        )
        self.assertTrue(sniper_ok.allowed)
        self.assertLess(sniper_ok.orderbook_slippage_pct, 0.08)

        # Thin orderbook -> slippage > 0.08% -> rejected
        sniper_thin = executor.evaluate_sniper_entry(
            exchange="BINANCE",
            pair="BTC/USDT",
            total_pair_capital=10_000.0,
            structural_4h=eval_4h,
            close_60m=102_100.0,
            ema21_60m=101_000.0,
            bullish_div_60m=False,
            ema9_15m=102_000.0,
            ema21_15m=101_500.0,
            vol_rising_15m=True,
            ema9_5m=102_050.0,
            ema21_5m=101_900.0,
            vol_rising_5m=True,
            top_asks=[(102_100.0, 0.002), (103_000.0, 0.02), (104_000.0, 0.05)],
            predicted_target_move_pct=1.2,
        )
        self.assertFalse(sniper_thin.allowed)
        self.assertFalse(sniper_thin.layer_orderbook_ok)

        # Orchestrator + Telemetry output check
        cycle = executor.create_cycle_with_tranche1("tel-1", "BINANCE", "BTC/USDT", 1000.0, 102_000.0)
        ohlcv = [OhlcvCandle(c.timestamp_ms, c.open, c.high, c.low, c.close, c.volume) for c in bull_candles]
        payload = evaluate_structural_4h_and_profit_guard(
            exchange="BINANCE",
            pair="BTC/USDT",
            live_price=101_200.0,
            candles_4h=ohlcv,
            now_ms=bucket + 5_000,
            cycle=cycle,
            force_exit_requested=True,
        )
        self.assertTrue(payload["no_loss_sell_invariant_active"])
        self.assertEqual(payload["sell_gate_decision"]["action_code"], "SELL_BLOCKED_BELOW_NET_BEP")
        self.assertEqual(payload["positions"][0]["tranche_label"], "1/4")
        self.assertTrue(any(a["tier"] == 2 for a in payload["tier_alarms"]))


if __name__ == "__main__":
    unittest.main()

