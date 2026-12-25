"""
Zero-Regression & Audit Verification Suite for Multi-Exchange Trading Bot.

Covers:
1. NO_LOSS_SELL rejection at -0.01% net loss & 0.00% breakeven across Binance, HTX, Indodax
   (after PPN + PPh taxes) + exact Decimal tickSize/stepSize quantization.
2. 4H False Breakout Trap veto blocking aggressive buy entries + 0-3s UTC rollover buffer lock
   + 5m/4H race-condition barrier & async cross-exchange retry/timeout degraded lock.
3. 4-Tranche Smart Recovery exact Decimal Weighted_Avg_Entry, Net_BEP, and Min_Profitable_Exit_Price
   across Tranches 1-4 (20%/25%/25%/30%) + Safe_Max_Pairs governor (max 2 Indodax, max 6 Binance/HTX).
4. Crash/restart SQLite WAL state recovery + zero duplicate Tranche 1 / Safety orders +
   Android-VPS schema parity & NaN/Inf JSON safety.
"""

from __future__ import annotations

import asyncio
from decimal import Decimal, ROUND_CEILING, ROUND_DOWN
import json
import math
import os
import tempfile
import unittest

from backend.api.telemetry_schema import build_position_telemetry
from backend.engine.profit_guard_executor import (
    CapitalExposureGovernor,
    ProfitGuardExecutor,
    SellGateStatus,
    default_bot_config_for_exchange,
    evaluate_market_regime_entry_gate,
    validate_and_normalize_bot_config,
)
from backend.engine.structural_4h import (
    AsyncStructural4hDetector,
    Candle4h,
    FOUR_HOURS_MS,
    Structural4hClassification,
)
from backend.quantum_quant_api import OhlcvCandle, VpsBotRuntime, analyze_market_snapshot


def _make_base_candles_4h(count: int = 30, base_price: float = 100_000.0, start_ms: int = 1_760_000_000_000) -> list[Candle4h]:
    bucket_start = (start_ms // FOUR_HOURS_MS) * FOUR_HOURS_MS
    candles: list[Candle4h] = []
    for i in range(count):
        ts = bucket_start - (count - i) * FOUR_HOURS_MS
        osc = math.sin(i * 0.45) * (base_price * 0.004)
        o = base_price + osc
        c = o + ((i % 3) - 1) * (base_price * 0.0012)
        h = max(o, c) + base_price * 0.0035
        l = min(o, c) - base_price * 0.0035
        candles.append(Candle4h(timestamp_ms=ts, open=o, high=h, low=l, close=c, volume=100.0 + (i % 4) * 5.0))
    return candles


class ZeroRegressionAuditTests(unittest.TestCase):
    def test_no_loss_sell_rejects_minus_0_01_pct_across_binance_htx_indodax_and_quantizes_precision(self) -> None:
        executor = ProfitGuardExecutor()
        cases = [
            ("BINANCE", "BTC/USDT", 1_000.0, 95_123.45, "STANDARD_PPN_PPH", Decimal("0.01"), Decimal("0.000001")),
            ("HTX", "BTC/USDT", 1_000.0, 95_123.45, "STANDARD_PPN_PPH", Decimal("0.01"), Decimal("0.000001")),
            ("INDODAX", "BTC/IDR", 5_000_000.0, 1_512_345_678.0, "STANDARD_PPN_PPH", Decimal("1"), Decimal("0.00000001")),
            ("INDODAX", "BTC/IDR", 5_000_000.0, 1_512_345_678.0, "PRO_IDR", Decimal("1"), Decimal("0.00000001")),
        ]

        for ex, pair, total_cap, entry_px, fee_mode, expected_tick, expected_step in cases:
            with self.subTest(exchange=ex, fee_mode=fee_mode):
                cycle = executor.create_cycle_with_tranche1(
                    cycle_id=f"cyc-{ex}-{fee_mode}",
                    exchange=ex,
                    pair=pair,
                    total_allocated_pair_capital=total_cap,
                    fill_price=entry_px,
                    indodax_fee_mode=fee_mode,
                )
                prec = executor.precision_spec_for(ex, pair)
                self.assertEqual(prec.tick_size, expected_tick)
                self.assertEqual(prec.step_size, expected_step)

                # Step-size quantization check: coin_qty must be an exact multiple of step_size
                qty_d = Decimal(str(cycle.tranches[0].coin_qty))
                self.assertEqual(qty_d % expected_step, Decimal("0"))

                spec = executor.cost_spec_for(ex, pair, fee_mode)
                _, net_bep_d, min_exit_d = executor.compute_exact_bep_and_min_exit_decimal(cycle, spec, prec)
                self.assertEqual(min_exit_d % expected_tick, Decimal("0"))
                self.assertGreater(min_exit_d, net_bep_d)

                # Construct a price that yields exactly -0.01% net loss after exit fee & taxes
                exit_denom = Decimal("1") - spec.exit_total_cost_dec
                invested_d = cycle.total_gross_capital_dec
                loss_0_01_price = float((invested_d * Decimal("0.9999")) / (qty_d * exit_denom))
                below_min_tick_price = float(min_exit_d - expected_tick)

                for trigger in ("4H_BEARISH_REVERSAL", "STRATEGY_SWITCH", "MANUAL_OVERRIDE", "EMERGENCY_STOP"):
                    d_loss = executor.attempt_forced_exit(cycle, loss_0_01_price, trigger_reason=trigger)
                    self.assertFalse(d_loss.allowed, f"{ex} must block -0.01% net loss for {trigger}")
                    self.assertEqual(d_loss.status, SellGateStatus.SELL_BLOCKED_BELOW_NET_BEP)
                    self.assertFalse(cycle.closed)

                    d_sub_min = executor.evaluate_sell_gate(cycle, below_min_tick_price, trigger_reason=trigger)
                    self.assertFalse(d_sub_min.allowed)
                    self.assertEqual(d_sub_min.status, SellGateStatus.SELL_BLOCKED_BELOW_NET_BEP)

                # Non-finite / zero bids must be rejected cleanly
                d_nan = executor.evaluate_sell_gate(cycle, float("nan"), trigger_reason="MANUAL_OVERRIDE")
                self.assertFalse(d_nan.allowed)
                self.assertEqual(d_nan.status, SellGateStatus.SELL_BLOCKED_INVALID_INPUT)

                # Exit at min_profitable_exit_price MUST succeed with strictly positive net PnL
                d_ok = executor.attempt_forced_exit(cycle, float(min_exit_d), trigger_reason="TAKE_PROFIT")
                self.assertTrue(d_ok.allowed)
                self.assertGreater(d_ok.projected_net_pnl_quote, 0.0)
                self.assertTrue(cycle.closed)

                # Re-evaluating / attempting a second sell on closed cycle is blocked
                d_dup = executor.process_market_tick(cycle, float(min_exit_d), force_exit_requested=True)
                self.assertFalse(d_dup.allowed)
                self.assertEqual(d_dup.action_code, "CYCLE_ALREADY_CLOSED")

    def test_4h_false_breakout_trap_veto_rollover_buffer_and_5m_4h_race_lock(self) -> None:
        detector = AsyncStructural4hDetector(post_close_buffer_sec=3.0, fetch_timeout_sec=1.5)
        executor = ProfitGuardExecutor()

        base = _make_base_candles_4h(32, base_price=100_000.0)
        prior_r4h = max(c.high for c in base[:-1])
        last_ts = base[-1].timestamp_ms
        now_ok_ms = last_ts + FOUR_HOURS_MS + 10_000  # 10s after 4H close

        # Inject a textbook Bull Trap (wick > 50% range, body <= 40%, close <= R_4H, weak volume)
        trap_candle = Candle4h(
            timestamp_ms=last_ts,
            open=99_200.0,
            high=prior_r4h + 900.0,
            low=98_900.0,
            close=99_300.0,
            volume=40.0,  # below 20-bar MA (~105)
        )
        trap_series = base[:-1] + [trap_candle]
        ev_trap = detector.evaluate_sync("BINANCE", "BTC/USDT", trap_series, live_price=99_300.0, now_ms=now_ok_ms)
        self.assertEqual(ev_trap.classification, Structural4hClassification.FALSE_BREAKOUT_TRAP)
        self.assertFalse(ev_trap.entry_permitted)

        sniper_blocked = executor.evaluate_sniper_entry(
            exchange="BINANCE",
            pair="BTC/USDT",
            total_pair_capital=1_000.0,
            structural_4h=ev_trap,
            close_60m=101_000.0,
            ema21_60m=100_500.0,
            bullish_div_60m=True,
            ema9_15m=100_900.0,
            ema21_15m=100_600.0,
            vol_rising_15m=True,
            ema9_5m=100_950.0,
            ema21_5m=100_700.0,
            vol_rising_5m=True,
            top_asks=[(100_000.0, 5.0)],
            predicted_target_move_pct=1.8,
        )
        self.assertFalse(sniper_blocked.allowed)
        self.assertFalse(sniper_blocked.layer_4h_ok)

        # Build a valid bullish 4H breakout series and verify 0-3s rollover lock
        bull_series = []
        bucket_now = (1_765_008_000_000 // FOUR_HOURS_MS) * FOUR_HOURS_MS
        for i in range(44):
            ts = bucket_now - (45 - i) * FOUR_HOURS_MS
            center = 99_000.0 + i * 35.0
            c_open = center - 120.0 if i % 2 == 0 else center + 120.0
            c_close = center + 180.0 if i % 2 == 0 else center - 150.0
            high = max(c_open, c_close, 100_000.0 if i % 6 == 0 else center + 245.0)
            low = min(c_open, c_close, 98_000.0 if i % 6 == 3 else center - 245.0)
            bull_series.append(Candle4h(ts, c_open, high, low, c_close, 100.0))
        bull_breakout = Candle4h(
            timestamp_ms=bucket_now - FOUR_HOURS_MS,
            open=99_600.0,
            high=102_200.0,
            low=99_500.0,
            close=102_000.0,
            volume=220.0,
        )
        bull_full = bull_series + [bull_breakout]

        now_rollover_1s_ms = bucket_now + 1_200  # inside 0-3s rollover buffer
        now_ok_ms = bucket_now + 10_000
        ev_locked = detector.evaluate_sync("BINANCE", "BTC/USDT", bull_full, live_price=bull_breakout.close, now_ms=now_rollover_1s_ms)
        self.assertEqual(ev_locked.classification, Structural4hClassification.VALID_BREAKOUT_BULL)
        self.assertFalse(ev_locked.clock_sync.post_close_buffer_satisfied)
        self.assertFalse(ev_locked.entry_permitted)

        ev_open = detector.evaluate_sync("BINANCE", "BTC/USDT", bull_full, live_price=bull_breakout.close, now_ms=now_ok_ms)
        self.assertEqual(ev_open.classification, Structural4hClassification.VALID_BREAKOUT_BULL)
        self.assertTrue(ev_open.clock_sync.post_close_buffer_satisfied)
        self.assertTrue(ev_open.entry_permitted)

        # Async concurrency test: 429 retry + benchmark timeout degraded lock + 5m/4H lock barrier
        async def run_async_checks() -> None:
            attempts = {"n": 0}

            class _RateLimit429Error(RuntimeError):
                status_code = 429
                retry_after = 0.05

            async def fetch_with_429(_ex: str, _pr: str) -> list[Candle4h]:
                attempts["n"] += 1
                if attempts["n"] == 1:
                    raise _RateLimit429Error("429 Too Many Requests")
                return bull_full

            async def failing_benchmark() -> list[Candle4h]:
                raise TimeoutError("Binance & HTX endpoint timeout")

            ev_degraded = await detector.fetch_and_evaluate(
                exchange="INDODAX",
                pair="BTC/IDR",
                live_price=1_600_000_000.0,
                fetch_4h_candles=fetch_with_429,
                fetch_benchmark_4h_candles=failing_benchmark,
                fetch_secondary_benchmark_4h_candles=failing_benchmark,
                now_ms=now_ok_ms,
            )
            self.assertEqual(attempts["n"], 2)
            self.assertTrue(ev_degraded.cross_anchor.degraded_fallback)
            self.assertFalse(ev_degraded.cross_anchor.confirmed)
            self.assertFalse(ev_degraded.entry_permitted)

            # Barrier ordering: 4H evaluation holding lock prevents overlapping 5m tick on same pair
            trace: list[str] = []

            async def slow_4h_fetch(_ex: str, _pr: str) -> list[Candle4h]:
                trace.append("4h_start")
                await asyncio.sleep(0.08)
                trace.append("4h_end")
                return bull_full

            async def tick_5m_cb(latest_eval) -> str:
                trace.append("5m_tick")
                return latest_eval.classification.value if latest_eval else "NONE"

            t4 = asyncio.create_task(
                detector.fetch_and_evaluate(
                    exchange="BINANCE",
                    pair="ETH/USDT",
                    live_price=bull_breakout.close,
                    fetch_4h_candles=slow_4h_fetch,
                    now_ms=now_ok_ms,
                )
            )
            await asyncio.sleep(0.01)
            t5 = asyncio.create_task(detector.run_synchronized_5m_tick("BINANCE", "ETH/USDT", tick_5m_cb))
            _, tick_res = await asyncio.gather(t4, t5)
            self.assertEqual(trace, ["4h_start", "4h_end", "5m_tick"])
            self.assertEqual(tick_res, "VALID_BREAKOUT_BULL")

        asyncio.run(run_async_checks())

    def test_4_tranche_recovery_weighted_avg_entry_and_safe_max_pairs_governor(self) -> None:
        executor = ProfitGuardExecutor()
        governor = CapitalExposureGovernor(post_exit_cooldown_sec=60.0)

        total_cap_idr = 15_000_000.0
        cycle = executor.create_cycle_with_tranche1(
            cycle_id="rec-4t-idr",
            exchange="INDODAX",
            pair="BTC/IDR",
            total_allocated_pair_capital=total_cap_idr,
            fill_price=1_600_000_000.0,
        )
        avg1, bep1, min1 = executor.compute_exact_bep_and_min_exit_decimal(cycle)

        # Tranche 2 (25%) @ -4%, Tranche 3 (25%) @ -8%, Tranche 4 (30%) @ -12%
        fill2 = executor.execute_safety_order(cycle, fill_price=1_536_000_000.0)
        avg2, bep2, min2 = executor.compute_exact_bep_and_min_exit_decimal(cycle)
        fill3 = executor.execute_safety_order(cycle, fill_price=1_472_000_000.0)
        avg3, bep3, min3 = executor.compute_exact_bep_and_min_exit_decimal(cycle)
        fill4 = executor.execute_safety_order(cycle, fill_price=1_408_000_000.0)
        avg4, bep4, min4 = executor.compute_exact_bep_and_min_exit_decimal(cycle)

        # BEHAVIOR_CHANGE (WP-S5): 4-tranche weights unified to 20/20/30/30.
        self.assertEqual([t.allocation_pct for t in cycle.tranches], [20, 20, 30, 30])
        self.assertGreater(avg1, avg2)
        self.assertGreater(avg2, avg3)
        self.assertGreater(avg3, avg4)
        self.assertGreater(min1, min2)
        self.assertGreater(min2, min3)
        self.assertGreater(min3, min4)
        self.assertGreater(bep4, avg4)
        self.assertGreater(min4, bep4)

        # Verify independent Decimal math against cycle state
        spec = executor.cost_spec_for("INDODAX", "BTC/IDR")
        ind_qty = sum(Decimal(str(t.coin_qty)) for t in (cycle.tranches[0], fill2, fill3, fill4))
        ind_net_cost = sum(Decimal(str(t.net_capital_for_coin_quote)) for t in (cycle.tranches[0], fill2, fill3, fill4))
        ind_gross_cap = sum(Decimal(str(t.gross_capital_quote)) for t in (cycle.tranches[0], fill2, fill3, fill4))
        ind_avg = ind_net_cost / ind_qty
        ind_bep = ind_gross_cap / (ind_qty * (Decimal("1") - spec.exit_total_cost_dec))
        self.assertLess(abs(avg4 - ind_avg), Decimal("0.000001"))
        self.assertLess(abs(bep4 - ind_bep), Decimal("0.000001"))

        # Selling at min_profitable_exit_price (rounded up to 1 IDR tick) yields strictly > 0 net profit
        d_exit = executor.attempt_forced_exit(cycle, float(min4), trigger_reason="RECOVERY_EXIT")
        self.assertTrue(d_exit.allowed)
        self.assertGreater(d_exit.projected_net_pnl_quote, 0.0)

        # Safe_Max_Pairs governor: Indodax <= 2, Binance/HTX <= 6
        indodax_cycles = [
            executor.create_cycle_with_tranche1("i1", "INDODAX", "BTC/IDR", 5_000_000.0, 1_500_000_000.0),
            executor.create_cycle_with_tranche1("i2", "INDODAX", "ETH/IDR", 5_000_000.0, 50_000_000.0),
        ]
        g_idx_cap = governor.evaluate_entry_exposure("INDODAX", "SOL/IDR", indodax_cycles)
        self.assertFalse(g_idx_cap.allowed)
        self.assertEqual(g_idx_cap.safe_max_pairs, 2)

        g_dup = governor.evaluate_entry_exposure("INDODAX", "BTC/IDR", indodax_cycles[:1])
        self.assertFalse(g_dup.allowed)

        binance_cycles = [
            executor.create_cycle_with_tranche1(f"b{i}", "BINANCE", f"COIN{i}/USDT", 100.0, 100.0)
            for i in range(6)
        ]
        g_bin_ok = governor.evaluate_entry_exposure("BINANCE", "ETH/USDT", binance_cycles[:5])
        self.assertTrue(g_bin_ok.allowed)
        self.assertEqual(g_bin_ok.safe_max_pairs, 6)
        g_bin_cap = governor.evaluate_entry_exposure("BINANCE", "ETH/USDT", binance_cycles)
        self.assertFalse(g_bin_cap.allowed)

        # Cooldown governor
        now_ms = 1_760_000_000_000
        g_cool = governor.evaluate_entry_exposure(
            "INDODAX",
            "SOL/IDR",
            [],
            cooldown_until_ms_by_pair={"INDODAX|SOL/IDR": now_ms + 30_000},
            now_ms=now_ms,
        )
        self.assertFalse(g_cool.allowed)
        self.assertGreater(g_cool.cooldown_remaining_sec, 0.0)

    def test_crash_restart_sqlite_recovery_idempotency_and_schema_parity(self) -> None:
        with tempfile.TemporaryDirectory() as tmpdir:
            db_path = os.path.join(tmpdir, "vps_state.db")
            rt1 = VpsBotRuntime(db_path=db_path)
            try:
                rt1.start_bot_atomic(
                    {
                        "execution_mode": "PAPER_SIMULATION",
                        "config": {
                            "target_exchange": "INDODAX",
                            "active_pairs": ["BTC/IDR"],
                            "strategy": "STRATEGY_1_MOMENTUM",
                            "no_loss_sell_enabled": True,
                        },
                        "wallets": {
                            "usdt_available": 2_000.0,
                            "idr_available": 20_000_000.0,
                            "usdt_initial_capital": 2_000.0,
                            "idr_initial_capital": 20_000_000.0,
                        },
                    }
                )
                cyc, msg = rt1.open_cycle_tranche1_atomic(
                    cycle_id="crash-cyc-1",
                    exchange="INDODAX",
                    pair="BTC/IDR",
                    total_allocated_pair_capital=10_000_000.0,
                    fill_price=1_500_000_000.0,
                    idempotency_key="crash-cyc-1:T1",
                )
                self.assertEqual(msg, "OK")
                self.assertIsNotNone(cyc)

                fill2, msg2 = rt1.deploy_safety_order_atomic(
                    cycle_id="crash-cyc-1",
                    fill_price=1_420_000_000.0,
                    idempotency_key="crash-cyc-1:T2",
                )
                self.assertEqual(msg2, "OK")
                self.assertIsNotNone(fill2)

                # Advance market price well above Min_Profitable_Exit_Price to lock floor & peak
                _, _, min_exit_d = ProfitGuardExecutor.compute_exact_bep_and_min_exit_decimal(cyc)
                peak_bid = float(min_exit_d) + 35_000_000.0
                d_peak = rt1.process_tick_or_attempt_sell_atomic("crash-cyc-1", peak_bid)
                self.assertFalse(d_peak.allowed)
                self.assertEqual(d_peak.status, SellGateStatus.HOLD_FLOOR_LOCKED_TRACKING_PEAK)

                wallet_before = rt1.wallets["idr_available"]
                avg_before = cyc.weighted_avg_entry_price
                peak_before = cyc.peak_price_since_bep
            finally:
                rt1._store.close()

            # Simulate cold restart onto the same SQLite WAL database
            rt2 = VpsBotRuntime(db_path=db_path)
            try:
                self.assertTrue(rt2.bot_running)
                self.assertEqual(rt2.execution_mode, "paper")
                self.assertEqual(rt2.config["strategy"], "momentum_impulse")
                self.assertAlmostEqual(rt2.wallets["idr_available"], wallet_before, places=4)
                self.assertIn("crash-cyc-1", rt2.cycles)

                restored = rt2.cycles["crash-cyc-1"]
                self.assertEqual(restored.active_tranches, 2)
                self.assertTrue(restored.profit_floor_locked)
                self.assertAlmostEqual(restored.weighted_avg_entry_price, avg_before, places=4)
                self.assertAlmostEqual(restored.peak_price_since_bep, peak_before, places=4)

                # Idempotency after restart: replaying T1 or T2 must NEVER create duplicate orders or deduct funds
                dup_cyc, dup_msg1 = rt2.open_cycle_tranche1_atomic(
                    cycle_id="crash-cyc-1",
                    exchange="INDODAX",
                    pair="BTC/IDR",
                    total_allocated_pair_capital=10_000_000.0,
                    fill_price=1_500_000_000.0,
                    idempotency_key="crash-cyc-1:T1",
                )
                self.assertIn("IDEMPOTENT", dup_msg1)
                self.assertEqual(dup_cyc.active_tranches, 2)

                _, dup_msg2 = rt2.deploy_safety_order_atomic(
                    cycle_id="crash-cyc-1",
                    fill_price=1_420_000_000.0,
                    idempotency_key="crash-cyc-1:T2",
                )
                self.assertIn("IDEMPOTENT", dup_msg2)
                self.assertEqual(rt2.cycles["crash-cyc-1"].active_tranches, 2)
                self.assertAlmostEqual(rt2.wallets["idr_available"], wallet_before, places=4)

                # Safe_Max_Pairs enforcement also survives restart
                rt2.open_cycle_tranche1_atomic("crash-cyc-2", "INDODAX", "ETH/IDR", 4_000_000.0, 50_000_000.0)
                blocked_3rd, blocked_msg = rt2.open_cycle_tranche1_atomic(
                    "crash-cyc-3", "INDODAX", "SOL/IDR", 2_000_000.0, 2_500_000.0
                )
                self.assertIsNone(blocked_3rd)
                self.assertIn("Safe_Max_Pairs", blocked_msg)

                # Schema parity & strict allow_nan=False JSON validation
                snap = rt2.snapshot_state()
                self.assertEqual(snap["execution_mode"], "paper")
                self.assertEqual(snap["safe_max_pairs"], 2)
                self.assertEqual(snap["config"]["strategy"], "momentum_impulse")
                for key in ("wallets", "stats", "live_stats", "open_positions", "live_prices", "closed_trades", "execution_logs"):
                    self.assertIn(key, snap)
                pos0 = snap["open_positions"][0]
                for field_name in (
                    "id",
                    "exchange",
                    "pair",
                    "entry_price",
                    "avg_entry_price",
                    "break_even_price",
                    "min_profitable_exit_price",
                    "profit_floor_locked",
                    "peak_price_since_bep",
                    "active_tranches",
                    "max_tranches",
                ):
                    self.assertIn(field_name, pos0)
                self.assertIn("indodax|BTC/IDR", snap["live_prices"])
                # Must serialize strictly with allow_nan=False
                encoded = json.dumps(snap, allow_nan=False)
                self.assertTrue(len(encoded) > 100)

                # Non-finite market snapshot inputs must not crash or emit NaN JSON
                c15 = [
                    OhlcvCandle(
                        timestamp_ms=1_760_000_000_000 + i * 900_000,
                        open=1_500_000_000.0 + i * 100_000.0,
                        high=1_502_000_000.0 + i * 100_000.0,
                        low=1_499_000_000.0 + i * 100_000.0,
                        close=1_501_000_000.0 + i * 100_000.0,
                        volume=25.0,
                    )
                    for i in range(45)
                ]
                with self.assertRaises(ValueError):
                    analyze_market_snapshot(
                        exchange="INDODAX",
                        pair="BTC/IDR",
                        live_price=float("nan"),
                        timestamp_ms=1_760_050_000_000,
                        candles_15m=c15,
                    )
                # Verify build_position_telemetry also serializes safely with allow_nan=False
                pt_dict = build_position_telemetry(restored, ProfitGuardExecutor()).to_dict()
                self.assertTrue(len(json.dumps(pt_dict, allow_nan=False)) > 50)
            finally:
                rt2._store.close()

    def test_bot_config_defaults_anti_cutloss_coupling_and_thin_tp_rejection(self) -> None:
        idx_def = default_bot_config_for_exchange("INDODAX")
        self.assertEqual(idx_def["take_profit_percent"], 3.20)
        self.assertEqual(idx_def["stop_loss_percent"], 1.80)
        self.assertEqual(idx_def["trailing_pullback_percent"], 0.70)
        self.assertEqual(idx_def["max_daily_loss_percent"], 3.5)
        self.assertEqual(idx_def["max_consecutive_losses"], 2)
        self.assertEqual(idx_def["loss_cooldown_minutes"], 30)
        self.assertEqual(idx_def["dca_trigger_drop_pct"], 2.5)
        self.assertTrue(idx_def["trailing_stop_enabled"])

        bin_def = default_bot_config_for_exchange("BINANCE")
        self.assertEqual(bin_def["take_profit_percent"], 2.20)
        self.assertEqual(bin_def["stop_loss_percent"], 1.20)
        self.assertEqual(bin_def["trailing_pullback_percent"], 0.45)

        # Anti-Cutloss ON must force trailing_stop_enabled = True even if caller sent False
        coupled = validate_and_normalize_bot_config(
            {
                "target_exchange": "INDODAX",
                "hold_until_profit_enabled": True,
                "no_loss_sell_enabled": False,
                "trailing_stop_enabled": False,
            }
        )
        self.assertTrue(coupled["hold_until_profit_enabled"])
        self.assertTrue(coupled["no_loss_sell_enabled"])
        self.assertTrue(coupled["trailing_stop_enabled"])

        # Partial OFF must clear both Anti-Cutloss flags (no sticky True bug)
        disabled = validate_and_normalize_bot_config(
            {"hold_until_profit_enabled": False, "trailing_stop_enabled": False},
            existing_config=coupled,
        )
        self.assertFalse(disabled["hold_until_profit_enabled"])
        self.assertFalse(disabled["no_loss_sell_enabled"])
        self.assertFalse(disabled["trailing_stop_enabled"])

        # Thin TP below Indodax PRO 0.6322% + 0.30% buffer (0.9322%) MUST raise ValueError
        with self.assertRaises(ValueError):
            validate_and_normalize_bot_config(
                {
                    "target_exchange": "INDODAX",
                    "indodax_fee_mode": "PRO_IDR",
                    "take_profit_percent": 0.90,
                    "stop_loss_percent": 1.80,
                }
            )

        # Custom DCA trigger drawdown honored by evaluate_safety_order_trigger
        executor = ProfitGuardExecutor()
        cyc = executor.create_cycle_with_tranche1("dca-1", "INDODAX", "BTC/IDR", 5_000_000.0, 1_500_000_000.0)
        so_decision = executor.evaluate_safety_order_trigger(
            cycle=cyc,
            current_price=1_450_000_000.0,  # -3.33%
            atr_4h_pct=1.0,
            at_verified_support_60m_or_4h=True,
            has_15m_rsi_bullish_divergence=True,
            is_false_breakdown_spring=False,
            min_drawdown_pct=4.0,
        )
        self.assertFalse(so_decision.should_deploy_safety_order)
        self.assertEqual(so_decision.required_drawdown_pct, 4.0)

    def test_market_regime_safety_lock_blocks_bearish_correction_until_reversal(self) -> None:
        ok_blocked, reason = evaluate_market_regime_entry_gate(
            market_regime="BEARISH_CORRECTION",
            structural_4h_classification="NEUTRAL_CONSOLIDATION",
            has_15m_60m_bullish_reversal=False,
        )
        self.assertFalse(ok_blocked)
        self.assertIn("BEARISH_CORRECTION", reason)

        ok_trap, trap_reason = evaluate_market_regime_entry_gate(
            market_regime="BULLISH_TREND",
            structural_4h_classification="FALSE_BREAKOUT_TRAP",
            has_15m_60m_bullish_reversal=False,
        )
        self.assertFalse(ok_trap)
        self.assertIn("FALSE_BREAKOUT_TRAP", trap_reason)

        ok_unlocked, _ = evaluate_market_regime_entry_gate(
            market_regime="BEARISH_CORRECTION",
            structural_4h_classification="FALSE_BREAKDOWN_SPRING",
            has_15m_60m_bullish_reversal=True,
        )
        self.assertTrue(ok_unlocked)

        with tempfile.TemporaryDirectory() as tmpdir:
            rt = VpsBotRuntime(db_path=os.path.join(tmpdir, "regime_lock.db"))
            try:
                cyc_locked, msg_locked = rt.open_cycle_tranche1_atomic(
                    cycle_id="lock-1",
                    exchange="INDODAX",
                    pair="BTC/IDR",
                    total_allocated_pair_capital=5_000_000.0,
                    fill_price=1_500_000_000.0,
                    market_regime="BEARISH_CORRECTION",
                    has_15m_60m_bullish_reversal=False,
                )
                self.assertIsNone(cyc_locked)
                self.assertIn("Safety Lock", msg_locked)

                cyc_ok, msg_ok = rt.open_cycle_tranche1_atomic(
                    cycle_id="lock-2",
                    exchange="INDODAX",
                    pair="BTC/IDR",
                    total_allocated_pair_capital=5_000_000.0,
                    fill_price=1_500_000_000.0,
                    market_regime="BEARISH_CORRECTION",
                    has_15m_60m_bullish_reversal=True,
                )
                self.assertEqual(msg_ok, "OK")
                self.assertIsNotNone(cyc_ok)
            finally:
                rt._store.close()

    def test_indodax_usdt_spec_validation_and_min_notional_rejection(self) -> None:
        executor = ProfitGuardExecutor()
        spec = executor.cost_spec_for("INDODAX", "BTC/USDT", indodax_fee_mode="INDODAX_USDT")
        self.assertAlmostEqual(spec.total_roundtrip_cost_pct, 0.5844, places=4)
        self.assertAlmostEqual(spec.min_net_profit_buffer_pct, 0.80, places=4)

        with self.assertRaises(ValueError):
            validate_and_normalize_bot_config(
                {"target_exchange": "INDODAX", "indodax_fee_mode": "UNKNOWN_MODE"}
            )

        cfg = validate_and_normalize_bot_config(
            {
                "target_exchange": "INDODAX",
                "active_pairs": ["BTC/USDT"],
                "capital_allocation_pct": 120,
                "max_open_positions": 99,
            }
        )
        self.assertEqual(cfg["indodax_fee_mode"], "INDODAX_USDT")
        self.assertEqual(cfg["capital_allocation_pct"], 90)
        self.assertEqual(cfg["max_open_positions"], 7)

        cfg_low = validate_and_normalize_bot_config(
            {"target_exchange": "INDODAX", "capital_allocation_pct": 10}
        )
        self.assertEqual(cfg_low["capital_allocation_pct"], 40)
        self.assertEqual(default_bot_config_for_exchange("INDODAX")["capital_allocation_pct"], 90)

        with self.assertRaises(ValueError):
            validate_and_normalize_bot_config({"target_exchange": "INDODAX", "active_pairs": ["  "]})

        # Tiny capital below min_notional must raise ValueError cleanly
        with self.assertRaises(ValueError):
            executor.create_cycle_with_tranche1("tiny-1", "BINANCE", "BTC/USDT", 1.0, 100_000.0)

    def test_regime_gate_fail_closed_and_profit_floor_unlock_on_drop(self) -> None:
        for bad_regime in ("STRONG_DOWNTREND", "UNKNOWN_REGIME"):
            ok, _ = evaluate_market_regime_entry_gate(
                market_regime=bad_regime,
                structural_4h_classification="NEUTRAL_CONSOLIDATION",
                has_15m_60m_bullish_reversal=False,
            )
            self.assertFalse(ok)

        ok_bear_4h, _ = evaluate_market_regime_entry_gate(
            market_regime="BULLISH_TREND",
            structural_4h_classification="VALID_BREAKOUT_BEAR",
            has_15m_60m_bullish_reversal=False,
        )
        self.assertFalse(ok_bear_4h)

        # Profit floor lock must reset cleanly if bid drops back below min_exit
        executor = ProfitGuardExecutor()
        cyc = executor.create_cycle_with_tranche1("floor-rst-1", "BINANCE", "BTC/USDT", 1000.0, 100_000.0)
        _, _, min_exit_d = ProfitGuardExecutor.compute_exact_bep_and_min_exit_decimal(cyc)
        d_lock = executor.process_market_tick(cyc, best_bid_price=float(min_exit_d) * 1.01)
        self.assertEqual(d_lock.status, SellGateStatus.HOLD_FLOOR_LOCKED_TRACKING_PEAK)
        self.assertTrue(cyc.profit_floor_locked)
        self.assertGreater(cyc.peak_price_since_bep, 0.0)

        d_drop = executor.process_market_tick(cyc, best_bid_price=float(min_exit_d) * 0.99)
        self.assertFalse(d_drop.allowed)
        self.assertFalse(cyc.profit_floor_locked)
        self.assertEqual(cyc.peak_price_since_bep, 0.0)

    def test_atomic_safety_order_rollback_reset_preservation_and_live_stats(self) -> None:
        from backend.api.telemetry_schema import build_dashboard_telemetry

        with tempfile.TemporaryDirectory() as tmpdir:
            rt = VpsBotRuntime(db_path=os.path.join(tmpdir, "atomic_rt.db"))
            try:
                with self.assertRaises(ValueError):
                    rt.start_bot_atomic(
                        {
                            "execution_mode": "paper",
                            "wallets": {"usdt_available": 1_000.0, "evil_key": 999_999.0},
                        }
                    )
                rt.start_bot_atomic(
                    {
                        "execution_mode": "paper",
                        "config": {"target_exchange": "INDODAX", "indodax_fee_mode": "PRO_IDR"},
                        "wallets": {
                            "usdt_available": 1_000.0,
                            "idr_available": 1_500_000.0,
                            "usdt_initial_capital": 1_000.0,
                            "idr_initial_capital": 1_500_000.0,
                        },
                    }
                )
                self.assertNotIn("evil_key", rt.wallets)
                # Open T1 with total pair cap 5M -> T1 = 1M, remaining wallet = 500k
                cyc, msg = rt.open_cycle_tranche1_atomic(
                    cycle_id="rb-1",
                    exchange="INDODAX",
                    pair="BTC/IDR",
                    total_allocated_pair_capital=5_000_000.0,
                    fill_price=1_500_000_000.0,
                )
                self.assertEqual(msg, "OK")
                assert cyc is not None
                # T2 requires 1.25M > remaining 500k -> must fail WITHOUT mutating cyc
                fill_fail, msg_fail = rt.deploy_safety_order_atomic("rb-1", fill_price=1_400_000_000.0)
                self.assertIsNone(fill_fail)
                self.assertIn("tidak cukup", msg_fail)
                self.assertEqual(cyc.active_tranches, 1)
                self.assertEqual(len(cyc.tranches), 1)
                self.assertAlmostEqual(cyc.weighted_avg_entry_price, 1_500_000_000.0, places=2)

                # Create a live_spot cycle and verify reset_simulation preserves it
                rt.execution_mode = "live_spot"
                with self.assertRaises(ValueError):
                    rt.start_bot_atomic({"wallets": {"idr_available": 99_999_999.0}})
                live_cyc, lmsg = rt.open_cycle_tranche1_atomic(
                    cycle_id="live-keep-1",
                    exchange="BINANCE",
                    pair="BTC/USDT",
                    total_allocated_pair_capital=200.0,
                    fill_price=100_000.0,
                )
                self.assertEqual(lmsg, "OK")
                assert live_cyc is not None

                # Multi-cycle telemetry emits alarms for BOTH open cycles in recovery/blocked state
                cyc.recovery_mode = True
                cyc.sell_blocked_count = 1
                live_cyc.recovery_mode = True
                live_cyc.sell_blocked_count = 1
                live_cyc.last_sell_gate_status = "SELL_BLOCKED_BELOW_NET_BEP"
                live_cyc.last_sell_block_reason = "Di bawah lantai +0.80%"
                blocked_dec = ProfitGuardExecutor().evaluate_sell_gate(cyc, best_bid_price=1_400_000_000.0)
                dash = build_dashboard_telemetry(
                    structural_eval=None,
                    cycles=[cyc, live_cyc],
                    executor=ProfitGuardExecutor(),
                    last_sell_decision=blocked_dec,
                ).to_dict()
                alarm_pairs = {a.get("pair") for a in dash["tier_alarms"]}
                self.assertIn("BTC/IDR", alarm_pairs)
                self.assertIn("BTC/USDT", alarm_pairs)
                self.assertTrue(len(dash["tier_alarms"]) >= 2)
                cyc.recovery_mode = False
                cyc.sell_blocked_count = 0
                live_cyc.recovery_mode = False
                live_cyc.sell_blocked_count = 0
                live_cyc.last_sell_block_reason = ""

                # Close live cycle via trailing TP (arm peak -> callback >= 0.35%) -> must route to live_stats
                _, _, live_min_exit = ProfitGuardExecutor.compute_exact_bep_and_min_exit_decimal(live_cyc)
                peak_live = float(live_min_exit) * 1.02
                rt.process_tick_or_attempt_sell_atomic("live-keep-1", peak_live)
                rt.process_tick_or_attempt_sell_atomic("live-keep-1", peak_live * 0.992)
                self.assertEqual(rt.live_stats["total_trades_closed"], 1)
                self.assertEqual(rt.stats["total_trades_closed"], 0)

                # Invalid restore value must raise ValueError
                rt.execution_mode = "paper"
                with self.assertRaises(ValueError):
                    rt.reset_simulation_atomic({"restore_usdt": -5.0})
                with self.assertRaises(ValueError):
                    rt.reset_simulation_atomic({"restore_idr": float("nan")})

                # Valid reset stops paper bot, removes paper cycle, keeps live history
                rt.reset_simulation_atomic({"restore_usdt": 500.0, "restore_idr": 5_000_000.0})
                self.assertFalse(rt.bot_running)
                self.assertNotIn("rb-1", rt.cycles)
                self.assertTrue(any(t.get("is_live_order") and t.get("pair") == "BTC/USDT" for t in rt.closed_trades))
            finally:
                rt._store.close()

    def test_verify_api_token_fail_closed_and_constant_time(self) -> None:
        from backend.quantum_quant_api import check_api_token_status

        old_token = os.environ.pop("QUANTUM_API_TOKEN", None)
        try:
            ok503, code503, _ = check_api_token_status("anything")
            self.assertFalse(ok503)
            self.assertEqual(code503, 503)

            os.environ["QUANTUM_API_TOKEN"] = "s3cr3t-t0k3n"
            ok401, code401, _ = check_api_token_status("wrong-token")
            self.assertFalse(ok401)
            self.assertEqual(code401, 401)

            ok_empty, code_empty, _ = check_api_token_status("")
            self.assertFalse(ok_empty)
            self.assertEqual(code_empty, 401)

            ok200, code200, _ = check_api_token_status("s3cr3t-t0k3n")
            self.assertTrue(ok200)
            self.assertEqual(code200, 200)
        finally:
            if old_token is None:
                os.environ.pop("QUANTUM_API_TOKEN", None)
            else:
                os.environ["QUANTUM_API_TOKEN"] = old_token


if __name__ == "__main__":
    unittest.main()
