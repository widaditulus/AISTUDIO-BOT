"""Unit and runtime tests for public OHLCV candle sync, Opsi B balanced strategy, and multi-pair monitoring."""

from __future__ import annotations

import json
import os
import tempfile
import unittest
from typing import Any, Dict, List, Optional, Tuple
from unittest.mock import patch

from backend.engine.exchange_adapters import (
    BinanceAdapter,
    ExchangeHttpClient,
    HtxAdapter,
    IndodaxAdapter,
)
from backend.engine.profit_guard_executor import ProfitGuardExecutor
from backend.quantum_quant_api import (
    MarketRegime,
    VpsBotRuntime,
    classify_window_regime,
)


def _make_candles(
    closes: List[float],
    *,
    start_ts_ms: int = 1_700_000_000_000,
    step_ms: int = 900_000,
    spread_pct: float = 0.004,
    volume: float = 100.0,
) -> List[Dict[str, Any]]:
    rows: List[Dict[str, Any]] = []
    for idx, c in enumerate(closes):
        prev_c = closes[idx - 1] if idx > 0 else c * 0.999
        o = prev_c
        h = max(o, c) * (1.0 + spread_pct)
        l = min(o, c) * (1.0 - spread_pct)
        rows.append(
            {
                "timestamp_ms": start_ts_ms + idx * step_ms,
                "open": round(o, 6),
                "high": round(h, 6),
                "low": round(l, 6),
                "close": round(c, 6),
                "volume": volume,
            }
        )
    return rows


def _make_bullish_candles(count: int = 60, start_px: float = 100.0, end_px: float = 106.0, **kw: Any) -> List[Dict[str, Any]]:
    import math as _m

    step = (end_px - start_px) / max(1, count - 1)
    closes = []
    for i in range(count):
        base = start_px + i * step
        wave = base * 0.015 * _m.sin(i * 0.7)
        closes.append(base + wave)
    # Healthy dip & bounce at end so RSI ~56 and extension <= 1.5 ATR
    if count >= 6:
        closes[-4] = end_px * 0.994
        closes[-3] = end_px * 0.988
        closes[-2] = end_px * 0.992
        closes[-1] = end_px
    return _make_candles(closes, spread_pct=0.008, **kw)


def _make_strong_downtrend_candles(count: int = 60, start_px: float = 150.0, end_px: float = 95.0, **kw: Any) -> List[Dict[str, Any]]:
    step = (end_px - start_px) / max(1, count - 1)
    closes = [start_px + i * step for i in range(count)]
    return _make_candles(closes, **kw)


def _make_bearish_correction_reversal_candles(now_ms: int) -> Tuple[List[Dict[str, Any]], List[Dict[str, Any]]]:
    """
    Constructs (candles_15m, candles_1d) where:
    - Macro 1d is clearly below EMA50 & EMA200 (-55), while 15m bottomed and broke above EMA9 + 4-bar high
      with MACD hist > 0 (+15), keeping EMA9 < EMA21 so score=-40 (BEARISH_CORRECTION).
    """
    d_closes = [120.0 - i * 0.09 for i in range(210)]
    d_closes[-1] = 95.6
    candles_1d = _make_candles(d_closes, start_ts_ms=now_ms - 210 * 86_400_000, step_ms=86_400_000)

    c15_closes = [105.0 - i * 0.25 for i in range(40)] + [94.8, 94.6, 94.5, 94.6, 95.0, 95.6]
    rows_15m = _make_candles(c15_closes, start_ts_ms=now_ms - len(c15_closes) * 900_000, step_ms=900_000, spread_pct=0.005)
    rows_15m[-4]["low"] = 92.2
    rows_15m[-3]["low"] = 92.8
    rows_15m[-1]["open"] = 94.7
    rows_15m[-1]["close"] = 95.6
    rows_15m[-1]["high"] = 95.8
    rows_15m[-1]["low"] = 94.5
    rows_15m[-1]["volume"] = 280.0
    return rows_15m, candles_1d


class _FakeCandleTransport:
    def __init__(self) -> None:
        self.calls: List[str] = []
        self.routes: Dict[str, Any] = {}
        self.errors: Dict[str, Exception] = {}

    def __call__(self, method: str, url: str, headers: Dict[str, str], body: Optional[bytes], timeout: float) -> Tuple[int, bytes]:
        self.calls.append(url)
        for prefix, exc in self.errors.items():
            if prefix in url:
                raise exc
        for prefix, payload in self.routes.items():
            if prefix in url:
                if isinstance(payload, tuple):
                    return payload
                return 200, json.dumps(payload).encode("utf-8")
        return 404, b"{}"


class _MockCandleAdapter(BinanceAdapter):
    """Test adapter mimicking public ticker & multi-interval candles without hitting the network."""

    def __init__(
        self,
        exchange_name: str,
        tickers: Dict[str, float],
        candles_by_pair: Dict[str, Dict[str, List[Dict[str, Any]]]],
        *,
        failing_ticker_pairs: Optional[set] = None,
        failing_candle_pairs: Optional[set] = None,
    ) -> None:
        super().__init__(http_client=ExchangeHttpClient(exchange_name, transport=lambda *a, **k: (200, b"{}")))
        self.exchange_name = exchange_name
        self._tickers = tickers
        self._candles_by_pair = candles_by_pair
        self._failing_ticker_pairs = failing_ticker_pairs or set()
        self._failing_candle_pairs = failing_candle_pairs or set()
        self.fetch_candle_calls: List[Tuple[str, str]] = []

    def fetch_ticker(self, pair: str):  # type: ignore[override]
        from backend.engine.exchange_adapters import ExchangeAdapterError, TickerQuote

        pr = pair.upper()
        if pr in self._failing_ticker_pairs:
            raise ExchangeAdapterError(f"{self.exchange_name} ticker timeout untuk {pr}")
        px = float(self._tickers.get(pr, 0.0))
        if px <= 0:
            raise ExchangeAdapterError(f"Ticker tidak tersedia untuk {pr}")
        return TickerQuote(
            exchange=self.exchange_name,
            pair=pr,
            last=px,
            bid=px * 0.999,
            ask=px * 1.001,
            timestamp_ms=1_700_000_000_000,
        )

    def fetch_candles(self, pair: str, interval: str = "15m", limit: int = 250) -> List[Dict[str, Any]]:
        pr = pair.upper()
        self.fetch_candle_calls.append((pr, interval))
        if pr in self._failing_candle_pairs:
            return []
        rows = (self._candles_by_pair.get(pr) or {}).get(interval) or []
        return list(rows[-limit:])


class AdapterCandleParsingTests(unittest.TestCase):
    def test_indodax_binance_htx_candle_endpoints_and_error_resilience(self) -> None:
        tr = _FakeCandleTransport()
        # Indodax array format + UDF columnar format
        tr.routes["indodax.com/tradingview/history_v2?symbol=BTCIDR"] = [
            {"time": 1700000900, "open": "900000000", "high": "910000000", "low": "895000000", "close": "905000000", "volume": "12.5"},
            {"time": 1700000000, "open": "890000000", "high": "905000000", "low": "885000000", "close": "900000000", "volume": "8.0"},
        ]
        tr.routes["indodax.com/tradingview/history_v2?symbol=ETHIDR"] = {
            "t": [1700000000, 1700000900],
            "o": [30000000, 30500000],
            "h": [30800000, 31000000],
            "l": [29800000, 30400000],
            "c": [30500000, 30900000],
            "v": [5.0, 6.0],
        }
        tr.routes["api.binance.com/api/v3/klines?symbol=BTCUSDT"] = [
            [1700000900000, "50100", "50400", "50000", "50300", "11.0"],
            [1700000000000, "50000", "50200", "49900", "50100", "10.0"],
        ]
        tr.routes["api.huobi.pro/market/history/kline?symbol=solusdt"] = {
            "status": "ok",
            "data": [
                {"id": 1700000900, "open": 102.0, "high": 104.0, "low": 101.0, "close": 103.5, "vol": 200.0},
                {"id": 1700000000, "open": 100.0, "high": 103.0, "low": 99.5, "close": 102.0, "vol": 150.0},
            ],
        }
        tr.routes["symbol=ERRUSDT"] = (429, b'{"msg": "rate limit"}')

        idx = IndodaxAdapter(http_client=ExchangeHttpClient("INDODAX", transport=tr))
        bnc = BinanceAdapter(http_client=ExchangeHttpClient("BINANCE", transport=tr))
        htx = HtxAdapter(http_client=ExchangeHttpClient("HTX", transport=tr))

        c_idx = idx.fetch_candles("BTC/IDR", "15m", 50)
        self.assertEqual(2, len(c_idx))
        self.assertLess(c_idx[0]["timestamp_ms"], c_idx[1]["timestamp_ms"])
        self.assertEqual(905_000_000.0, c_idx[1]["close"])

        c_idx_udf = idx.fetch_candles("ETH/IDR", "1h", 50)
        self.assertEqual(2, len(c_idx_udf))
        self.assertEqual(30_900_000.0, c_idx_udf[1]["close"])

        c_bnc = bnc.fetch_candles("BTC/USDT", "15m", 50)
        self.assertEqual(2, len(c_bnc))
        self.assertEqual(50_300.0, c_bnc[1]["close"])

        c_htx = htx.fetch_candles("SOL/USDT", "15m", 50)
        self.assertEqual(2, len(c_htx))
        self.assertEqual(103.5, c_htx[1]["close"])

        # HTTP 429 or timeout degrades safely to []
        self.assertEqual([], bnc.fetch_candles("ERR/USDT", "15m", 50))


class VpsCandleSyncAndStrategyTests(unittest.TestCase):
    def _new_runtime(self, exchange: str, pairs: List[str], adapter: _MockCandleAdapter) -> Tuple[VpsBotRuntime, tempfile.TemporaryDirectory]:
        tmp = tempfile.TemporaryDirectory()
        db_path = os.path.join(tmp.name, "rt.db")
        rt = VpsBotRuntime(db_path=db_path, adapters={exchange: adapter})
        rt.start_bot_atomic(
            {
                "execution_mode": "paper",
                "config": {
                    "target_exchange": exchange,
                    "active_pairs": pairs,
                    "order_capital": 5_000_000.0 if exchange == "INDODAX" else 200.0,
                    "max_open_positions": 2 if exchange == "INDODAX" else 4,
                    "dca_trigger_drop_pct": 2.0,
                },
            }
        )
        return rt, tmp

    def test_scenario_1_paper_auto_fetches_candles_opens_tranche1_and_keeps_candles_out_of_neon(self) -> None:
        now_ms = 1_700_050_000_000
        bull_15m = _make_bullish_candles(60, start_px=100.0, end_px=106.0, start_ts_ms=now_ms - 60 * 900_000)
        bull_1d = _make_bullish_candles(210, start_px=90.0, end_px=106.0, start_ts_ms=now_ms - 210 * 86_400_000, step_ms=86_400_000)
        adapter = _MockCandleAdapter(
            "BINANCE",
            tickers={"BTC/USDT": 106.0},
            candles_by_pair={"BTC/USDT": {"15m": bull_15m, "1d": bull_1d}},
        )
        rt, tmp = self._new_runtime("BINANCE", ["BTC/USDT"], adapter)
        try:
            # Never manually set last_market_context!
            self.assertEqual({}, rt.last_market_context)
            with patch.dict(os.environ, {"STRATEGY_PROFILE": "balanced", "VPS_CANDLE_SYNC_ENABLED": "true"}):
                rt.run_background_tick(now_ms=now_ms)

            self.assertIn(rt.last_market_context.get("market_regime"), ("STRONG_BULLISH", "WEAK_BULLISH"))
            self.assertTrue(rt.last_market_context.get("entry_signal_ready"))
            self.assertEqual(1, len(rt.cycles))
            cyc = next(iter(rt.cycles.values()))
            self.assertEqual("BTC/USDT", cyc.pair)
            self.assertEqual(1, cyc.active_tranches)

            # Verify raw candles are NEVER persisted in PG snapshot
            with rt._lock:
                pg_snap, _ = rt._build_pg_snapshot_locked()
            ctx_snap = pg_snap.get("last_market_context") or {}
            self.assertNotIn("candles", ctx_snap)
            for ps in (ctx_snap.get("pair_signals") or {}).values():
                self.assertNotIn("candles", ps)
        finally:
            rt._store.close()
            tmp.cleanup()

    def test_scenario_2_strong_downtrend_100pct_blocked(self) -> None:
        now_ms = 1_700_050_000_000
        down_15m = _make_strong_downtrend_candles(60, start_px=150.0, end_px=90.0, start_ts_ms=now_ms - 60 * 900_000)
        down_1d = _make_strong_downtrend_candles(210, start_px=200.0, end_px=90.0, start_ts_ms=now_ms - 210 * 86_400_000, step_ms=86_400_000)
        adapter = _MockCandleAdapter(
            "BINANCE",
            tickers={"BTC/USDT": 90.0},
            candles_by_pair={"BTC/USDT": {"15m": down_15m, "1d": down_1d}},
        )
        rt, tmp = self._new_runtime("BINANCE", ["BTC/USDT"], adapter)
        try:
            with patch.dict(
                os.environ,
                {
                    "STRATEGY_PROFILE": "balanced",
                    "ALLOW_BEARISH_CORRECTION_REVERSAL_ENTRY": "true",
                },
            ):
                rt.run_background_tick(now_ms=now_ms)
            self.assertEqual("STRONG_DOWNTREND", rt.last_market_context.get("market_regime"))
            self.assertFalse(rt.last_market_context.get("entry_signal_ready"))
            self.assertEqual(0, len(rt.cycles))
        finally:
            rt._store.close()
            tmp.cleanup()

    def test_scenario_3_bearish_correction_reversal_and_no_loss_sell_locked(self) -> None:
        now_ms = 1_700_050_000_000
        c15_rev, c1d = _make_bearish_correction_reversal_candles(now_ms)
        # First test: BEARISH_CORRECTION WITHOUT K1 MSS bullish body close -> must reject!
        c15_no_mss = list(c15_rev[:-1]) + [
            {
                "timestamp_ms": c15_rev[-1]["timestamp_ms"],
                "open": 95.7,
                "high": 95.8,
                "low": 94.8,
                "close": 95.6,
                "volume": 90.0,
            }
        ]
        # Verify synthetic candles indeed classify as BEARISH_CORRECTION
        reg_check, _ = classify_window_regime(
            [r["close"] for r in c15_rev],
            [r["close"] for r in c1d],
        )
        self.assertEqual(MarketRegime.BEARISH_CORRECTION, reg_check)

        adapter_no = _MockCandleAdapter(
            "BINANCE",
            tickers={"BTC/USDT": 95.6},
            candles_by_pair={"BTC/USDT": {"15m": c15_no_mss, "1d": c1d}},
        )
        rt_no, tmp_no = self._new_runtime("BINANCE", ["BTC/USDT"], adapter_no)
        try:
            with patch.dict(os.environ, {"ALLOW_BEARISH_CORRECTION_REVERSAL_ENTRY": "true"}):
                rt_no.run_background_tick(now_ms=now_ms)
            self.assertEqual("BEARISH_CORRECTION", rt_no.last_market_context.get("market_regime"))
            self.assertEqual(0, len(rt_no.cycles))
        finally:
            rt_no._store.close()
            tmp_no.cleanup()

        # Second test: WITH confirmed K1 MSS + capitulation + RSI reversal + R:R >= 1.5 + net >= 1.10%
        adapter_ok = _MockCandleAdapter(
            "BINANCE",
            tickers={"BTC/USDT": 95.6},
            candles_by_pair={"BTC/USDT": {"15m": c15_rev, "1d": c1d}},
        )
        rt_ok, tmp_ok = self._new_runtime("BINANCE", ["BTC/USDT"], adapter_ok)
        try:
            with patch.dict(
                os.environ,
                {
                    "STRATEGY_PROFILE": "balanced",
                    "ALLOW_BEARISH_CORRECTION_REVERSAL_ENTRY": "true",
                    "BEARISH_MIN_NET_ENTRY_PCT": "1.10",
                },
            ):
                rt_ok.run_background_tick(now_ms=now_ms)
            self.assertEqual("BEARISH_CORRECTION", rt_ok.last_market_context.get("market_regime"))
            self.assertEqual(1, len(rt_ok.cycles))
            cyc = next(iter(rt_ok.cycles.values()))
            # Verify NO_LOSS_SELL +0.80% invariant remains strictly enforced
            _, bep, min_exit = ProfitGuardExecutor.compute_exact_bep_and_min_exit(cyc)
            self.assertGreater(min_exit, bep * 1.008)
            sell_blk = rt_ok.process_tick_or_attempt_sell_atomic(cyc.cycle_id, best_bid_price=bep * 1.003, now_ms=now_ms + 5000)
            self.assertFalse(sell_blk.allowed)
            self.assertFalse(cyc.closed)
        finally:
            rt_ok._store.close()
            tmp_ok.cleanup()

    def test_scenario_4_safety_order_triggered_from_fetched_candles(self) -> None:
        now_ms = 1_700_050_000_000
        # Open cycle first at 100.0
        adapter_init = _MockCandleAdapter(
            "BINANCE",
            tickers={"BTC/USDT": 100.0},
            candles_by_pair={"BTC/USDT": {"15m": _make_bullish_candles(60, 88.0, 100.0, start_ts_ms=now_ms - 60 * 900_000)}},
        )
        rt, tmp = self._new_runtime("BINANCE", ["BTC/USDT"], adapter_init)
        try:
            rt.open_cycle_tranche1_atomic(
                cycle_id="so-candle-1",
                exchange="BINANCE",
                pair="BTC/USDT",
                total_allocated_pair_capital=200.0,
                fill_price=100.0,
                now_ms=now_ms,
                market_regime="STRONG_BULLISH",
            )
            # Now feed candles where price dropped 4.0% from 100.0 to 96.0 (support low ~95.6) with RSI <= 38 & green bounce
            drop_closes = [100.0 - i * 0.10 for i in range(40)] + [95.9, 95.7, 95.6, 96.0]
            drop_15m = _make_candles(drop_closes, start_ts_ms=now_ms - len(drop_closes) * 900_000, spread_pct=0.002)
            drop_15m[-2]["low"] = 95.4
            drop_15m[-1]["open"] = 95.7
            drop_15m[-1]["close"] = 96.0
            rt._adapters["BINANCE"] = _MockCandleAdapter(
                "BINANCE",
                tickers={"BTC/USDT": 96.0},
                candles_by_pair={"BTC/USDT": {"15m": drop_15m}},
            )
            with patch.dict(os.environ, {"STRATEGY_PROFILE": "balanced", "SO_ATR_MULTIPLIER": "1.2"}):
                rt.run_background_tick(now_ms=now_ms + 90_000)

            cyc = rt.cycles["so-candle-1"]
            self.assertEqual(2, cyc.active_tranches)
            self.assertEqual(20, cyc.tranches[1].allocation_pct)  # 20/20/30/30 invariant preserved
        finally:
            rt._store.close()
            tmp.cleanup()

    def test_scenario_5_candle_fetch_failure_resilience_and_stale_guard(self) -> None:
        now_ms = 1_700_050_000_000
        # 5a: Exchange returns [] / fails on initial tick -> no crash, no blind entry
        adapter_fail = _MockCandleAdapter(
            "INDODAX",
            tickers={"BTC/IDR": 900_000_000.0},
            candles_by_pair={},
            failing_candle_pairs={"BTC/IDR"},
        )
        rt, tmp = self._new_runtime("INDODAX", ["BTC/IDR"], adapter_fail)
        try:
            with patch.dict(os.environ, {"CANDLE_REFRESH_15M_SEC": "60"}):
                rt.run_background_tick(now_ms=now_ms)
            self.assertEqual(0, len(rt.cycles))

            # 5b: Cache populated at T0, then exchange fails at T0 + 15 minutes -> stale guard blocks entry safely
            bull_15m = _make_bullish_candles(60, 880_000_000.0, 900_000_000.0, start_ts_ms=now_ms - 60 * 900_000)
            rt._candle_cache[("INDODAX", "BTC/IDR", "15m")] = (now_ms, bull_15m)
            with patch.dict(os.environ, {"CANDLE_REFRESH_15M_SEC": "60"}):
                rt.run_background_tick(now_ms=now_ms + 700_000)
            self.assertEqual(0, len(rt.cycles))
            ps = (rt.last_market_context.get("pair_signals") or {}).get("INDODAX|BTC/IDR") or {}
            self.assertTrue(ps.get("candles_stale"))
            self.assertTrue(any(d.get("code") == "ENTRY_SKIP_STALE_CANDLES" for d in rt._decision_reasons))
        finally:
            rt._store.close()
            tmp.cleanup()

    def test_scenario_6_multi_pair_simultaneous_evaluation_without_early_break(self) -> None:
        now_ms = 1_700_050_000_000
        pairs = ["BTC/IDR", "JELLYJELLY/IDR", "ETH/IDR", "SOL/IDR"]
        # Pair 1 (BTC/IDR) fails ticker fetch; Pair 2 (JELLYJELLY/IDR) is STRONG_DOWNTREND;
        # Pair 3 (ETH/IDR) & Pair 4 (SOL/IDR) are bullish -> both open up to max_open_positions=2,
        # and all 4 pairs are independently evaluated/logged.
        adapter = _MockCandleAdapter(
            "INDODAX",
            tickers={
                "JELLYJELLY/IDR": 500.0,
                "ETH/IDR": 42_400_000.0,
                "SOL/IDR": 2_120_000.0,
            },
            candles_by_pair={
                "JELLYJELLY/IDR": {
                    "15m": _make_strong_downtrend_candles(60, 800.0, 500.0, start_ts_ms=now_ms - 60 * 900_000),
                    "1d": _make_strong_downtrend_candles(210, 1000.0, 500.0, start_ts_ms=now_ms - 210 * 86_400_000, step_ms=86_400_000),
                },
                "ETH/IDR": {
                    "15m": _make_bullish_candles(60, 40_000_000.0, 42_400_000.0, start_ts_ms=now_ms - 60 * 900_000),
                    "1d": _make_bullish_candles(210, 36_000_000.0, 42_400_000.0, start_ts_ms=now_ms - 210 * 86_400_000, step_ms=86_400_000),
                },
                "SOL/IDR": {
                    "15m": _make_bullish_candles(60, 2_000_000.0, 2_120_000.0, start_ts_ms=now_ms - 60 * 900_000),
                    "1d": _make_bullish_candles(210, 1_800_000.0, 2_120_000.0, start_ts_ms=now_ms - 210 * 86_400_000, step_ms=86_400_000),
                },
            },
            failing_ticker_pairs={"BTC/IDR"},
        )
        rt, tmp = self._new_runtime("INDODAX", pairs, adapter)
        try:
            rt.run_background_tick(now_ms=now_ms)
            opened_pairs = {c.pair for c in rt.cycles.values() if not c.closed}
            self.assertEqual({"ETH/IDR", "SOL/IDR"}, opened_pairs)
            pair_sigs = rt.last_market_context.get("pair_signals") or {}
            self.assertIn("INDODAX|JELLYJELLY/IDR", pair_sigs)
            self.assertIn("INDODAX|ETH/IDR", pair_sigs)
            self.assertIn("INDODAX|SOL/IDR", pair_sigs)
            self.assertEqual("STRONG_DOWNTREND", pair_sigs["INDODAX|JELLYJELLY/IDR"]["market_regime"])
            # Now add a 5th pair after max_open_positions=2 reached -> verify JELLYJELLY & BTC still logged, not skipped silently
            rt._decision_reasons.clear()
            rt.run_background_tick(now_ms=now_ms + 90_000)
            reason_pairs = {d["pair"] for d in rt._decision_reasons}
            self.assertTrue({"BTC/IDR", "JELLYJELLY/IDR", "ETH/IDR", "SOL/IDR"}.issubset(reason_pairs))
        finally:
            rt._store.close()
            tmp.cleanup()


if __name__ == "__main__":
    unittest.main()
