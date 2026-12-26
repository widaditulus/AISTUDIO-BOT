"""
Quantum Pro — Institutional-Grade Quantitative Trading & Fee Engine (FastAPI Backend)

Implements:
1. Single Source of Truth (`live_price`) candle synchronization across chart, Taker, Maker, Backtester, and Multi-TF.
2. Immutable `ExchangeFeeRegistry` (zero dynamic orderbook spread/slippage contamination on Maker/Taker constants).
3. Exact anti-loss Quote-Capital Breakeven (`BEP = Entry / ((1 - buy_cost) * (1 - sell_cost))`), minimum net profit floors
   (>= +0.50% scalping, >= +1.50% intraday/swing), and strict directional guardrails (`SL < Entry < BEP < TP`, R:R >= 1:1.5).
4. `WAIT & SEE / NO-TRADE ZONE` circuit breaker when invariants or R:R thresholds fail.
5. Multi-Timeframe technical engine (EMA 9/21/50/200, RSI 14, MACD, Bollinger Bands, ATR 14, Support/Resistance)
   covering 1H, 6H, 24H, and 3-7D (2-way Bullish/Bearish macro scenarios).
6. Honest & Measurable Strategy Accuracy Tracking Module:
   - Rolling Historical Walk-Forward Backtest Engine (50-100 bars, Market-Regime-Matched, net of exchange fees).
   - SQLite Live Signal Audit Ledger (`signal_history`) + background evaluator (`PENDING -> WIN/LOSS/EXPIRED`).
   - Strategy Eligibility Guardrail (`LAYAK` vs `RISIKO TINGGI (TAHAN)` when Win-Rate < 50% or Avg Net <= 0%).
"""

from __future__ import annotations

import asyncio
from contextlib import asynccontextmanager
import copy
from dataclasses import asdict, dataclass
from datetime import datetime, timedelta, timezone
from decimal import Decimal, InvalidOperation
from enum import Enum
import hmac
import inspect
import json
import logging
import math
import os
from pathlib import Path
import sqlite3
import sys
import threading
import time
from typing import Any, Dict, List, Optional, Tuple

from backend.engine.structural_4h import (
    AsyncStructural4hDetector,
    Candle4h,
    PairLockRegistry,
    Structural4hEvaluation,
)
from backend.engine.profit_guard_executor import (
    CapitalExposureGovernor,
    DEFAULT_DCA_TRIGGER_DROP_PCT,
    ProfitGuardExecutor,
    SellGateDecision,
    TrancheFill,
    TrancheRecoveryCycle,
    VALID_INDODAX_FEE_MODES,
    _d,
    default_bot_config_for_exchange,
    evaluate_market_regime_entry_gate,
    evaluate_spot_reversal_confirmation,
    validate_and_normalize_bot_config,
)
from backend.api.telemetry_schema import (
    _sanitize_json_tree,
    build_dashboard_telemetry,
    build_position_telemetry,
    build_structural_4h_telemetry,
)
from backend.engine.exchange_adapters import (
    ExchangeAdapter,
    ExchangeAdapterError,
    MAKER_FIRST_LIVE_GATE_ENABLED,
    OrderExecutionResult,
    build_exchange_adapters,
    is_live_vps_execution_enabled,
    redact_secrets,
    resolve_vps_runtime_mode,
)
from backend.engine.postgres_state_store import (
    LoadResult,
    PostgresStateStore,
    canonicalize_state_payload,
    compute_state_digest,
)

try:
    from fastapi import FastAPI, Header, HTTPException, Request
    from fastapi.responses import JSONResponse
    from pydantic import BaseModel, Field
    HAS_FASTAPI = True
except ImportError:
    HAS_FASTAPI = False

    class BaseModel:  # pragma: no cover - lightweight fallback when FastAPI is absent
        def __init__(self, **kwargs: Any) -> None:
            for k, v in kwargs.items():
                setattr(self, k, v)

    def Field(default: Any = ..., **_: Any) -> Any:  # pragma: no cover
        return default

    def Header(default: Any = None, **_: Any) -> Any:  # pragma: no cover
        return default


class _StdoutFlushHandler(logging.StreamHandler):
    """StreamHandler writing directly to current sys.stdout and flushing immediately for Render/Uvicorn logs."""

    def __init__(self) -> None:
        super().__init__(stream=sys.stdout)
        self._qp_decision_handler = True
        self.setLevel(logging.INFO)
        self.setFormatter(logging.Formatter("%(asctime)s %(levelname)s [%(name)s] %(message)s"))

    def emit(self, record: logging.LogRecord) -> None:
        self.stream = sys.stdout
        super().emit(record)
        self.flush()


def _ensure_decision_logger() -> logging.Logger:
    log = logging.getLogger(__name__)
    if log.level == logging.NOTSET or log.level > logging.INFO:
        log.setLevel(logging.INFO)
    if not log.handlers:
        log.addHandler(_StdoutFlushHandler())
    return log


_ensure_decision_logger()


# =============================================================================
# 1. IMMUTABLE EXCHANGE FEE REGISTRY (NO DYNAMIC SPREAD/SLIPPAGE CONTAMINATION)
# =============================================================================

@dataclass(frozen=True)
class ImmutableFeeSpec:
    exchange: str
    market_quote: str
    maker_fee_pct: float
    taker_fee_pct: float
    bourse_fee_pct: float
    ppn_buy_pct: float
    pph_sell_pct: float
    source_badge: str

    @property
    def taker_buy_total_pct(self) -> float:
        return self.taker_fee_pct + self.bourse_fee_pct + self.ppn_buy_pct

    @property
    def taker_sell_total_pct(self) -> float:
        return self.taker_fee_pct + self.bourse_fee_pct + self.pph_sell_pct

    @property
    def maker_buy_total_pct(self) -> float:
        return self.maker_fee_pct + self.bourse_fee_pct + self.ppn_buy_pct

    @property
    def maker_sell_total_pct(self) -> float:
        return self.maker_fee_pct + self.bourse_fee_pct + self.pph_sell_pct

    @property
    def taker_roundtrip_pct(self) -> float:
        return self.taker_buy_total_pct + self.taker_sell_total_pct

    @property
    def maker_roundtrip_pct(self) -> float:
        return self.maker_buy_total_pct + self.maker_sell_total_pct


class ExchangeFeeRegistry:
    INDODAX_IDR = ImmutableFeeSpec(
        exchange="INDODAX",
        market_quote="IDR",
        maker_fee_pct=0.10,
        taker_fee_pct=0.20,
        bourse_fee_pct=0.0111,
        ppn_buy_pct=0.00,
        pph_sell_pct=0.21,
        source_badge="Indodax PRO Mode (IDR · Statis)",
    )
    INDODAX_USDT = ImmutableFeeSpec(
        exchange="INDODAX",
        market_quote="USDT",
        maker_fee_pct=0.03,
        taker_fee_pct=0.06,
        bourse_fee_pct=0.0222,
        ppn_buy_pct=0.21,
        pph_sell_pct=0.21,
        source_badge="Indodax PRO Mode (USDT · Statis)",
    )
    BINANCE_USDT = ImmutableFeeSpec(
        exchange="BINANCE",
        market_quote="USDT",
        maker_fee_pct=0.10,
        taker_fee_pct=0.10,
        bourse_fee_pct=0.00,
        ppn_buy_pct=0.00,
        pph_sell_pct=0.00,
        source_badge="Binance Spot Tier-0 (Statis)",
    )
    HTX_USDT = ImmutableFeeSpec(
        exchange="HTX",
        market_quote="USDT",
        maker_fee_pct=0.20,
        taker_fee_pct=0.20,
        bourse_fee_pct=0.00,
        ppn_buy_pct=0.00,
        pph_sell_pct=0.00,
        source_badge="HTX Spot Global (Statis)",
    )

    @classmethod
    def official_spec_for(cls, exchange: str, pair: str) -> ImmutableFeeSpec:
        ex = exchange.strip().upper()
        quote = pair.split("/")[-1].strip().upper() if "/" in pair else ("IDR" if ex == "INDODAX" else "USDT")
        if ex == "INDODAX":
            return cls.INDODAX_USDT if quote == "USDT" else cls.INDODAX_IDR
        if ex == "HTX":
            return cls.HTX_USDT
        return cls.BINANCE_USDT

    @staticmethod
    def estimate_execution_slippage_pct(atr_pct: float, is_market_order: bool = True) -> float:
        """Slippage is strictly isolated from official Maker/Taker constants."""
        if not is_market_order:
            return 0.0
        return round(min(0.35, max(0.02, atr_pct * 0.06)), 4)


# =============================================================================
# 2. TECHNICAL INDICATORS & SINGLE SOURCE OF TRUTH CANDLE SYNC
# =============================================================================

@dataclass
class OhlcvCandle:
    timestamp_ms: int
    open: float
    high: float
    low: float
    close: float
    volume: float


class MarketRegime(str, Enum):
    STRONG_BULLISH = "STRONG_BULLISH"
    WEAK_BULLISH = "WEAK_BULLISH"
    SIDEWAYS_RANGING = "SIDEWAYS_RANGING"
    BEARISH_CORRECTION = "BEARISH_CORRECTION"
    STRONG_DOWNTREND = "STRONG_DOWNTREND"


REGIME_STYLES: Dict[MarketRegime, Tuple[str, str]] = {
    MarketRegime.STRONG_BULLISH: (
        "Strong Bullish",
        "Momentum Trend-Following / Breakout Continuation (Trailing Profit)",
    ),
    MarketRegime.WEAK_BULLISH: (
        "Weak Bullish",
        "Pullback Support Buying / Buy on Dip EMA 21",
    ),
    MarketRegime.SIDEWAYS_RANGING: (
        "Sideways / Ranging",
        "Range Grid / Scalping Support ke Resistance (Limit Order)",
    ),
    MarketRegime.BEARISH_CORRECTION: (
        "Bearish Correction",
        "Defensive Support Limit Bid (Buy Low Under Live Price) / Tunggu Konfirmasi",
    ),
    MarketRegime.STRONG_DOWNTREND: (
        "Strong Downtrend",
        "WAIT & SEE / NO-TRADE ZONE — Lindungi Modal Tunai",
    ),
}


def synchronize_candles_with_live_price(candles: List[OhlcvCandle], live_price: float, timestamp_ms: int) -> List[OhlcvCandle]:
    if live_price <= 0:
        return list(candles)
    if not candles:
        return [OhlcvCandle(timestamp_ms, live_price, live_price, live_price, live_price, 0.0)]
    synced = list(candles)
    last = synced[-1]
    synced[-1] = OhlcvCandle(
        timestamp_ms=max(last.timestamp_ms, timestamp_ms),
        open=last.open,
        high=max(last.high, live_price),
        low=min(last.low, live_price),
        close=live_price,
        volume=last.volume,
    )
    return synced


def calculate_ema_series(closes: List[float], period: int) -> List[float]:
    if not closes:
        return [0.0]
    k = 2.0 / (period + 1.0)
    out = [closes[0]]
    for price in closes[1:]:
        out.append((price - out[-1]) * k + out[-1])
    return out


def calculate_rsi_14(closes: List[float], period: int = 14) -> float:
    if len(closes) <= period:
        return 50.0
    gains = 0.0
    losses = 0.0
    for i in range(1, period + 1):
        delta = closes[i] - closes[i - 1]
        if delta >= 0:
            gains += delta
        else:
            losses -= delta
    avg_gain = gains / period
    avg_loss = losses / period
    for i in range(period + 1, len(closes)):
        delta = closes[i] - closes[i - 1]
        gain = max(0.0, delta)
        loss = max(0.0, -delta)
        avg_gain = ((avg_gain * (period - 1)) + gain) / period
        avg_loss = ((avg_loss * (period - 1)) + loss) / period
    if avg_loss <= 1e-12:
        return 99.0 if avg_gain > 0 else 50.0
    rs = avg_gain / avg_loss
    return max(0.0, min(100.0, 100.0 - (100.0 / (1.0 + rs))))


def calculate_macd(closes: List[float]) -> Tuple[float, float, float]:
    ema12 = calculate_ema_series(closes, 12)
    ema26 = calculate_ema_series(closes, 26)
    macd_series = [a - b for a, b in zip(ema12, ema26)]
    signal_series = calculate_ema_series(macd_series, 9)
    macd_line = macd_series[-1]
    signal_line = signal_series[-1]
    return macd_line, signal_line, macd_line - signal_line


def calculate_bollinger_bands(closes: List[float], period: int = 20, std_mult: float = 2.0) -> Tuple[float, float, float]:
    window = closes[-period:] if len(closes) >= period else closes
    mean = sum(window) / max(1, len(window))
    var = sum((x - mean) ** 2 for x in window) / max(1, len(window))
    std = math.sqrt(var)
    return mean + std_mult * std, mean, max(1e-9, mean - std_mult * std)


def calculate_atr_14(candles: List[OhlcvCandle], period: int = 14) -> float:
    if len(candles) < 2:
        return (candles[-1].high - candles[-1].low) if candles else 0.0
    trs: List[float] = []
    for i in range(1, len(candles)):
        cur = candles[i]
        prev_close = candles[i - 1].close
        tr = max(cur.high - cur.low, abs(cur.high - prev_close), abs(cur.low - prev_close))
        trs.append(tr)
    window = trs[-period:]
    return sum(window) / max(1, len(window))


def calculate_support_resistance(candles: List[OhlcvCandle], lookback: int = 30) -> Tuple[float, float]:
    window = candles[-lookback:] if len(candles) >= lookback else candles
    if not window:
        return 0.0, 0.0
    return min(c.low for c in window), max(c.high for c in window)


def compute_exact_breakeven(entry_price: float, fee_spec: ImmutableFeeSpec, use_maker: bool = False) -> float:
    safe_entry = max(1e-9, entry_price)
    buy_cost = (fee_spec.maker_buy_total_pct if use_maker else fee_spec.taker_buy_total_pct) / 100.0
    sell_cost = (fee_spec.maker_sell_total_pct if use_maker else fee_spec.taker_sell_total_pct) / 100.0
    denom = max(1e-6, (1.0 - buy_cost) * (1.0 - sell_cost))
    return safe_entry / denom


def compute_net_profit_pct(entry_price: float, sell_price: float, fee_spec: ImmutableFeeSpec, use_maker: bool = False) -> float:
    safe_entry = max(1e-9, entry_price)
    buy_cost = (fee_spec.maker_buy_total_pct if use_maker else fee_spec.taker_buy_total_pct) / 100.0
    sell_cost = (fee_spec.maker_sell_total_pct if use_maker else fee_spec.taker_sell_total_pct) / 100.0
    net_factor = (sell_price / safe_entry) * (1.0 - buy_cost) * (1.0 - sell_cost)
    return (net_factor - 1.0) * 100.0


def classify_window_regime(closes: List[float], macro_closes: List[float]) -> Tuple[MarketRegime, int]:
    if not closes:
        return MarketRegime.SIDEWAYS_RANGING, 0
    price = closes[-1]
    ema9 = calculate_ema_series(closes, 9)[-1]
    ema21 = calculate_ema_series(closes, 21)[-1]
    ema50 = calculate_ema_series(macro_closes or closes, 50)[-1]
    ema200_d1 = calculate_ema_series(macro_closes or closes, 200)[-1]
    rsi14 = calculate_rsi_14(closes, 14)
    _, _, macd_hist = calculate_macd(closes)

    score = 0
    score += 20 if price > ema9 > ema21 else (-20 if price < ema9 < ema21 else 0)
    score += 25 if price > ema50 else -25
    score += 30 if price > ema200_d1 else -30
    score += 15 if macd_hist > 0 else -15
    score += 10 if 42 <= rsi14 <= 66 else (-10 if rsi14 >= 74 else 0)
    score = max(-100, min(100, score))

    if score >= 45 and price >= ema21:
        return MarketRegime.STRONG_BULLISH, score
    if score >= 15:
        return MarketRegime.WEAK_BULLISH, score
    if score <= -45 and price < ema50:
        return MarketRegime.STRONG_DOWNTREND, score
    if score <= -12:
        return MarketRegime.BEARISH_CORRECTION, score
    return MarketRegime.SIDEWAYS_RANGING, score


_VALID_STRATEGY_PROFILES = frozenset({"conservative", "balanced", "aggressive_paper"})
MAX_EXTENSION_FROM_SWING_LOW_ATR = 1.5


def _env_strategy_profile() -> str:
    val = str(os.environ.get("STRATEGY_PROFILE") or "balanced").strip().lower()
    return val if val in _VALID_STRATEGY_PROFILES else "balanced"


def _env_bool(name: str, default: bool) -> bool:
    raw = os.environ.get(name)
    if raw is None or not str(raw).strip():
        return default
    val = str(raw).strip().lower()
    if val in ("1", "true", "yes", "on"):
        return True
    if val in ("0", "false", "no", "off"):
        return False
    return default


def _env_float(name: str, default: float, min_val: float, max_val: float) -> float:
    raw = os.environ.get(name)
    if raw is None or not str(raw).strip():
        return max(min_val, min(max_val, default))
    try:
        v = float(raw)
        if not math.isfinite(v):
            return max(min_val, min(max_val, default))
        return max(min_val, min(max_val, v))
    except (TypeError, ValueError):
        return max(min_val, min(max_val, default))


def _env_int(name: str, default: int, min_val: int, max_val: int) -> int:
    raw = os.environ.get(name)
    if raw is None or not str(raw).strip():
        return max(min_val, min(max_val, default))
    try:
        v = int(float(raw))
        return max(min_val, min(max_val, v))
    except (TypeError, ValueError):
        return max(min_val, min(max_val, default))


MIN_24H_VOLUME_IDR: float = _env_float("MIN_24H_VOLUME_IDR", 0.0, 0.0, 1e15)
MAX_SPREAD_PCT: float = _env_float("MAX_SPREAD_PCT", 1.0, 0.01, 100.0)
MAX_CAPITAL_SHARE_PER_PAIR_LOW_CAP: float = _env_float("MAX_CAPITAL_SHARE_PER_PAIR_LOW_CAP", 0.15, 0.01, 1.0)


def _dicts_to_ohlcv(rows: List[Dict[str, Any]]) -> List[OhlcvCandle]:
    out: List[OhlcvCandle] = []
    for r in rows or []:
        try:
            ts = int(float(r.get("timestamp_ms") or 0))
            o = float(r.get("open") or 0.0)
            h = float(r.get("high") or o)
            l = float(r.get("low") or o)
            c = float(r.get("close") or 0.0)
            v = float(r.get("volume") or 0.0)
            if ts > 0 and o > 0.0 and c > 0.0 and math.isfinite(o) and math.isfinite(c):
                out.append(
                    OhlcvCandle(
                        timestamp_ms=ts,
                        open=o,
                        high=max(h, o, c),
                        low=max(1e-12, min(l, o, c)),
                        close=c,
                        volume=max(0.0, v),
                    )
                )
        except (TypeError, ValueError):
            continue
    return out


def _derive_pair_signal_from_candles(
    *,
    exchange: str,
    pair: str,
    cur_price: float,
    now_ms: int,
    candles_15m: List[Dict[str, Any]],
    candles_1h: List[Dict[str, Any]],
    candles_4h: List[Dict[str, Any]],
    candles_1d: List[Dict[str, Any]],
    strategy_profile: str,
    allow_bearish_reversal: bool,
    bearish_min_net_pct: float,
    candles_15m_fetched_at_ms: int,
    candle_refresh_15m_sec: int,
) -> Optional[Dict[str, Any]]:
    if cur_price <= 0.0 or not math.isfinite(cur_price):
        return None
    c15 = _dicts_to_ohlcv(candles_15m)
    if len(c15) < 15:
        return None
    synced_15m = synchronize_candles_with_live_price(c15, cur_price, now_ms)
    closes_15m = [c.close for c in synced_15m]
    lows_15m = [c.low for c in synced_15m]
    vols_15m = [c.volume for c in synced_15m]

    ema9_15m = calculate_ema_series(closes_15m, 9)[-1]
    ema21_15m = calculate_ema_series(closes_15m, 21)[-1]
    rsi14_15m = calculate_rsi_14(closes_15m, 14)
    _, _, macd_hist_15m = calculate_macd(closes_15m)
    _, _, bb_lower = calculate_bollinger_bands(closes_15m, 20, 2.0)
    atr_15m = calculate_atr_14(synced_15m, 14)

    c1d = _dicts_to_ohlcv(candles_1d)
    c4h_raw = _dicts_to_ohlcv(candles_4h)
    c1h = _dicts_to_ohlcv(candles_1h)
    if len(c1d) >= 30:
        macro_closes = [c.close for c in synchronize_candles_with_live_price(c1d, cur_price, now_ms)]
    elif len(c4h_raw) >= 30:
        macro_closes = [c.close for c in synchronize_candles_with_live_price(c4h_raw, cur_price, now_ms)]
    else:
        macro_closes = closes_15m

    regime_enum, regime_score = classify_window_regime(closes_15m, macro_closes)
    structural_4h_classification = "NEUTRAL_RANGE"
    atr_4h_pct = 0.0
    s_4h = 0.0
    if len(c4h_raw) >= 15:
        synced_4h = synchronize_candles_with_live_price(c4h_raw, cur_price, now_ms)
        try:
            eval_4h = _STRUCTURAL_DETECTOR.evaluate_sync(
                exchange=exchange,
                pair=pair,
                candles_4h=[Candle4h(c.timestamp_ms, c.open, c.high, c.low, c.close, c.volume) for c in synced_4h],
                live_price=cur_price,
                now_ms=now_ms,
            )
            structural_4h_classification = eval_4h.classification.value
            atr_4h_pct = float(eval_4h.atr_4h_pct or 0.0)
            s_4h = float(eval_4h.s_4h or 0.0)
        except Exception:  # noqa: BLE001
            atr_4h = calculate_atr_14(synced_4h, 14)
            atr_4h_pct = (atr_4h / cur_price) * 100.0 if cur_price > 0 else 0.0
    elif len(c1h) >= 15:
        atr_1h = calculate_atr_14(synchronize_candles_with_live_price(c1h, cur_price, now_ms), 14)
        atr_4h_pct = min(8.0, max(0.5, ((atr_1h / cur_price) * 100.0) * 2.0))
    else:
        atr_4h_pct = min(8.0, max(0.5, ((atr_15m / cur_price) * 100.0) * 4.0))

    sup_15m, res_15m = calculate_support_resistance(synced_15m, 30)
    if len(c1h) >= 10:
        sup_1h, res_1h = calculate_support_resistance(synchronize_candles_with_live_price(c1h, cur_price, now_ms), 24)
    else:
        sup_1h, res_1h = sup_15m, res_15m
    verified_support = min([v for v in (sup_15m, sup_1h, s_4h) if v > 0.0], default=sup_15m)
    near_support = max([v for v in (sup_15m, sup_1h) if v > 0.0], default=sup_15m)
    support_tol = 1.020 if strategy_profile == "aggressive_paper" else 1.015
    at_verified_support = (
        (near_support > 0.0 and cur_price <= near_support * support_tol)
        or (bb_lower > 0.0 and cur_price <= bb_lower * 1.008)
    )

    rsi_prev = calculate_rsi_14(closes_15m[:-5], 14) if len(closes_15m) >= 20 else rsi14_15m
    price_lower_or_eq = (
        min(lows_15m[-5:]) <= min(lows_15m[-20:-5]) * 1.005 if len(lows_15m) >= 20 else True
    )
    rsi_bull_div = (
        (rsi14_15m > rsi_prev + 1.5)
        and (rsi_prev <= 42.0)
        and price_lower_or_eq
        and (closes_15m[-1] >= closes_15m[-2])
    )
    rsi_oversold_turn = (
        (rsi14_15m <= 38.0)
        and (closes_15m[-1] > closes_15m[-2])
        and (synced_15m[-1].close >= synced_15m[-1].open)
    )
    has_15m_rsi_bullish_divergence = bool(rsi_bull_div or rsi_oversold_turn)

    is_false_breakdown_spring = structural_4h_classification == "FALSE_BREAKDOWN_SPRING"
    if (not is_false_breakdown_spring) and len(synced_15m) >= 22:
        prior_low_20 = min(c.low for c in synced_15m[-22:-2])
        sweep_low = min(synced_15m[-2].low, synced_15m[-1].low)
        reclaimed = synced_15m[-1].close > prior_low_20 and synced_15m[-1].close > synced_15m[-1].open
        is_false_breakdown_spring = bool((sweep_low < prior_low_20) and reclaimed)

    prior_swing_low_5 = min(lows_15m[-6:-1]) if len(lows_15m) >= 6 else min(lows_15m)
    ext_atr = ((cur_price - prior_swing_low_5) / atr_15m) if atr_15m > 0.0 else 0.0
    is_extended_top = (ext_atr > MAX_EXTENSION_FROM_SWING_LOW_ATR) and (rsi14_15m >= 70.0)

    eff_allow_bearish = bool(allow_bearish_reversal) and (strategy_profile != "conservative")
    spot_reversal_confirmation: Dict[str, Any] = {
        "score": 0,
        "accepted": False,
        "k1_mss_body_close": False,
        "net_profit_pct": 0.0,
        "risk_reward_ratio": 0.0,
        "is_counter_trend": False,
    }
    if regime_enum == MarketRegime.BEARISH_CORRECTION:
        prev_swing_high_4 = max(max(c.open, c.close) for c in synced_15m[-5:-1])
        k1_mss = (
            (synced_15m[-1].close > synced_15m[-1].open)
            and (synced_15m[-1].close > prev_swing_high_4)
            and (synced_15m[-1].close >= ema9_15m)
        )
        vol_window = vols_15m[-21:-1] if len(vols_15m) >= 2 else vols_15m
        avg_vol_20 = (sum(vol_window) / len(vol_window)) if vol_window else 0.0
        rsi_lookback = [
            calculate_rsi_14(closes_15m[:idx], 14)
            for idx in range(max(15, len(closes_15m) - 6), len(closes_15m) + 1)
        ]
        recent_min_rsi = min(rsi_lookback) if rsi_lookback else rsi14_15m
        has_wick_washout = any(
            (min(c.open, c.close) - c.low) > max(1e-12, abs(c.close - c.open)) * 0.8
            for c in synced_15m[-5:]
        )
        k2_cap = (
            (recent_min_rsi <= 38.0)
            or (avg_vol_20 > 0.0 and synced_15m[-1].volume >= avg_vol_20 * 1.2)
            or has_wick_washout
            or any(c.low <= bb_lower * 1.003 for c in synced_15m[-5:])
        )
        k3_div = has_15m_rsi_bullish_divergence or (recent_min_rsi <= 40.0 and rsi14_15m > recent_min_rsi)
        res_target = max(res_15m, res_1h, cur_price * 1.028)
        stop_ref = min(lows_15m[-6:]) * 0.996
        fee_spec = ExchangeFeeRegistry.official_spec_for(exchange, pair)
        net_target_pct = compute_net_profit_pct(cur_price, res_target, fee_spec, use_maker=False)
        rr_ratio = max(0.0, (res_target - cur_price) / max(1e-9, cur_price - stop_ref))
        k4_retest = (
            (at_verified_support or cur_price <= ema21_15m * 1.015)
            and rr_ratio >= 1.5
            and net_target_pct >= max(1.10, float(bearish_min_net_pct))
        )
        spot_reversal_confirmation = evaluate_spot_reversal_confirmation(
            k1_mss_body_close=k1_mss,
            k2_capitulation=k2_cap,
            k3_rsi_bullish_divergence=k3_div,
            k4_retest_or_fvg_with_rr=k4_retest,
            net_profit_pct=net_target_pct,
            risk_reward_ratio=rr_ratio,
            is_counter_trend=True,
            min_net_entry_pct=max(1.10, float(bearish_min_net_pct)),
        )

    stale_threshold_ms = max(int(candle_refresh_15m_sec) * 1000 * 4, 600_000)
    candles_stale = (
        candles_15m_fetched_at_ms > 0
        and (now_ms - candles_15m_fetched_at_ms) > stale_threshold_ms
    )

    is_no_trade_zone = regime_enum == MarketRegime.STRONG_DOWNTREND
    decision_detail = ""
    if candles_stale:
        entry_signal_ready = False
        decision_detail = "Candle 15m kadaluarsa (stale)"
    elif is_no_trade_zone:
        entry_signal_ready = False
        decision_detail = "STRONG_DOWNTREND (WAIT & SEE / NO-TRADE ZONE)"
    elif is_extended_top:
        entry_signal_ready = False
        decision_detail = f"ATR extension {ext_atr:.2f} > {MAX_EXTENSION_FROM_SWING_LOW_ATR:.1f} & RSI overbought"
    elif regime_enum in (MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH):
        if strategy_profile == "conservative":
            entry_signal_ready = (cur_price >= ema21_15m) and (ema9_15m >= ema21_15m) and (macd_hist_15m >= 0.0) and (rsi14_15m < 72.0)
        else:
            entry_signal_ready = (rsi14_15m < 75.0) and (cur_price >= ema21_15m * 0.99 or ema9_15m >= ema21_15m or at_verified_support)
        if not entry_signal_ready:
            decision_detail = f"Pullback/momentum {regime_enum.value} belum selaras (RSI={rsi14_15m:.1f})"
    elif regime_enum == MarketRegime.SIDEWAYS_RANGING:
        if strategy_profile == "conservative":
            entry_signal_ready = at_verified_support and (rsi14_15m <= 50.0)
        else:
            entry_signal_ready = (rsi14_15m < 70.0) and (at_verified_support or ema9_15m >= ema21_15m or rsi14_15m <= 55.0)
        if not entry_signal_ready:
            decision_detail = f"Sideways menunggu support / pullback (RSI={rsi14_15m:.1f})"
    else:  # BEARISH_CORRECTION
        entry_signal_ready = bool(eff_allow_bearish and spot_reversal_confirmation.get("accepted"))
        if not entry_signal_ready:
            decision_detail = (
                f"Bearish Correction menunggu konfirmasi reversal Spot "
                f"(skor={spot_reversal_confirmation.get('score', 0)}/4, k1={spot_reversal_confirmation.get('k1_mss_body_close')})"
            )

    last_bar_ts = int(synced_15m[-1].timestamp_ms)
    signal_bucket = max(1, last_bar_ts // 900_000)
    return {
        "market_regime": regime_enum.value,
        "regime_score": regime_score,
        "structural_4h_classification": structural_4h_classification,
        "has_15m_60m_bullish_reversal": False,
        "at_verified_support_60m_or_4h": bool(at_verified_support),
        "has_15m_rsi_bullish_divergence": bool(has_15m_rsi_bullish_divergence),
        "is_false_breakdown_spring": bool(is_false_breakdown_spring),
        "atr_4h_pct": round(float(atr_4h_pct), 4),
        "rsi14_15m": round(float(rsi14_15m), 2),
        "ema9_15m": round(float(ema9_15m), 6),
        "ema21_15m": round(float(ema21_15m), 6),
        "entry_signal_ready": bool(entry_signal_ready),
        "is_no_trade_zone": bool(is_no_trade_zone),
        "candles_stale": bool(candles_stale),
        "candles_15m_count": len(c15),
        "candles_updated_at_ms": int(candles_15m_fetched_at_ms),
        "allow_bearish_spot_reversal_entry": bool(eff_allow_bearish and not is_no_trade_zone),
        "spot_reversal_confirmation": spot_reversal_confirmation,
        "decision_detail": decision_detail,
        "signal_bucket": signal_bucket,
    }


# =============================================================================
# 3. HONEST ROLLING HISTORICAL BACKTEST & SQLITE SIGNAL AUDIT LEDGER
# =============================================================================

ELIGIBILITY_LAYAK = "LAYAK"
ELIGIBILITY_HIGH_RISK = "RISIKO TINGGI (TAHAN)"


def _simulate_strategy_backtest_row(
    strategy_id: str,
    strategy_name: str,
    timeframe: str,
    candles: List[OhlcvCandle],
    current_regime: MarketRegime,
    fee_spec: ImmutableFeeSpec,
    min_net_floor_pct: float,
    max_hold_bars: int,
    eval_window_bars: int = 80,
) -> Dict[str, Any]:
    """
    Walk-forward historical simulation over recent 50-100 bars matching regime-aware triggers.
    Zero hardcoded win-rates: every WIN / LOSS is strictly produced by bar-by-bar SL vs Net_TP hits.
    """
    n = len(candles)
    if n < 25:
        return {
            "strategy_id": strategy_id,
            "strategy_name": strategy_name,
            "timeframe": timeframe,
            "market_regime": current_regime.value,
            "backtest_bars": max(0, n),
            "regime_matched_bars": 0,
            "wins": 0,
            "losses": 0,
            "total_trades": 0,
            "win_rate_pct": 0.0,
            "avg_net_profit_pct": 0.0,
            "eligibility_status": ELIGIBILITY_HIGH_RISK,
            "eligibility_reason": "Riwayat candle belum cukup (< 25 bar) untuk validasi statistik.",
        }

    eval_bars = max(50, min(100, eval_window_bars))
    start_idx = max(18, n - eval_bars)
    closes_all = [c.close for c in candles]
    ema9_all = calculate_ema_series(closes_all, 9)
    ema21_all = calculate_ema_series(closes_all, 21)
    ema50_all = calculate_ema_series(closes_all, 50)

    wins = 0
    losses = 0
    regime_matched_bars = 0
    net_returns: List[float] = []
    next_allowed_idx = start_idx

    for i in range(start_idx, n - 2):
        window_closes = closes_all[: i + 1]
        window_candles = candles[: i + 1]
        bar = candles[i]
        prev = candles[i - 1]
        rsi_i = calculate_rsi_14(window_closes, 14)
        _, _, macd_hist = calculate_macd(window_closes)
        bb_upper, _, bb_lower = calculate_bollinger_bands(window_closes, 20, 2.0)
        atr_i = max(bar.close * 0.003, calculate_atr_14(window_candles, 14))
        avg_vol = sum(c.volume for c in candles[max(0, i - 20) : i]) / max(1, min(20, i))
        vol_spike = (bar.volume / avg_vol) if avg_vol > 0 else 1.0

        bar_regime, _ = classify_window_regime(window_closes, window_closes)
        regime_matches = (
            bar_regime == current_regime
            or (
                current_regime in (MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH)
                and bar_regime in (MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH)
            )
            or (
                current_regime in (MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND)
                and bar_regime in (MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND)
            )
        )
        if regime_matches:
            regime_matched_bars += 1

        if i < next_allowed_idx or not regime_matches:
            continue

        triggered = False
        if strategy_id == "MOMENTUM_IMPULSE":
            cross_up = ema9_all[i - 1] <= ema21_all[i - 1] and ema9_all[i] > ema21_all[i]
            momentum_cont = ema9_all[i] > ema21_all[i] and bar.close > bar.open and macd_hist > 0 and vol_spike >= 1.15
            triggered = (cross_up or momentum_cont) and 48.0 <= rsi_i <= 74.0 and bar.close > ema50_all[i]
        elif strategy_id == "EMA_PULLBACK_TREND":
            touched_ema21 = bar.low <= ema21_all[i] * 1.0035 or prev.low <= ema21_all[i - 1] * 1.0035
            triggered = bar.close >= ema50_all[i] * 0.995 and touched_ema21 and bar.close > bar.open and bar.close > ema9_all[i]
        elif strategy_id == "OVERSOLD_SUPPORT_BOUNCE":
            discount = rsi_i <= 44.0 or bar.low <= bb_lower * 1.004
            rebound = bar.close > bar.open or (bar.close - bar.low) >= max(1e-9, bar.high - bar.low) * 0.45
            triggered = discount and rebound
        elif strategy_id == "BEARISH_CAPITULATION_BOUNCE":
            lower_wick = min(bar.open, bar.close) - bar.low
            rng = max(1e-9, bar.high - bar.low)
            triggered = rsi_i <= 34.0 and lower_wick >= rng * 0.35 and bar.close >= bar.open
        else:
            # Horizon setups (1H / 6H / 24H) trigger when price bounces at discount below EMA21/BB or momentum aligns
            triggered = (
                (bar.close > ema9_all[i] > ema21_all[i] and 44.0 <= rsi_i <= 70.0)
                or (rsi_i <= 42.0 and bar.close > bar.open)
            )

        if not triggered:
            continue

        entry = max(1e-9, bar.close)
        bep = compute_exact_breakeven(entry, fee_spec, use_maker=False)
        sl_dist = max(entry * 0.006, min(entry * 0.045, atr_i * 1.10))
        sl_price = entry - sl_dist
        tp_price = max(bep * (1.0 + min_net_floor_pct / 100.0), bep + sl_dist * 1.55)

        outcome_win: Optional[bool] = None
        realized_net_pct = 0.0
        exit_idx = min(n - 1, i + max_hold_bars)
        for j in range(i + 1, exit_idx + 1):
            fut = candles[j]
            # Conservative priority: if a bar touches SL and TP simultaneously, count SL (LOSS) first
            if fut.low <= sl_price:
                outcome_win = False
                realized_net_pct = compute_net_profit_pct(entry, sl_price, fee_spec, use_maker=False)
                exit_idx = j
                break
            if fut.high >= tp_price:
                outcome_win = True
                realized_net_pct = compute_net_profit_pct(entry, tp_price, fee_spec, use_maker=False)
                exit_idx = j
                break

        if outcome_win is None:
            close_exit = candles[exit_idx].close
            realized_net_pct = compute_net_profit_pct(entry, close_exit, fee_spec, use_maker=False)
            outcome_win = realized_net_pct > 0.0 and close_exit >= bep

        if outcome_win:
            wins += 1
        else:
            losses += 1
        net_returns.append(realized_net_pct)
        next_allowed_idx = exit_idx + 1

    total = wins + losses
    win_rate = (wins * 100.0 / total) if total > 0 else 0.0
    avg_net = (sum(net_returns) / len(net_returns)) if net_returns else 0.0
    is_eligible = total >= 2 and win_rate >= 50.0 and avg_net > 0.0

    if total == 0:
        reason = f"Belum ada pemicu setup yang lolos guardrail pada {regime_matched_bars} bar rezim {current_regime.value}."
    elif not is_eligible:
        reason = f"Win-Rate {win_rate:.1f}% ({wins}W/{losses}L) & Avg Net {avg_net:+.2f}% belum melewati ambang aman >= 50% & > 0%."
    else:
        reason = f"Tervalidasi {wins}W/{losses}L ({win_rate:.1f}%) dengan Avg Net {avg_net:+.2f}% setelah fee."

    return {
        "strategy_id": strategy_id,
        "strategy_name": strategy_name,
        "timeframe": timeframe,
        "market_regime": current_regime.value,
        "backtest_bars": min(n, eval_bars),
        "regime_matched_bars": regime_matched_bars,
        "wins": wins,
        "losses": losses,
        "total_trades": total,
        "win_rate_pct": round(win_rate, 2),
        "avg_net_profit_pct": round(avg_net, 4),
        "eligibility_status": ELIGIBILITY_LAYAK if is_eligible else ELIGIBILITY_HIGH_RISK,
        "eligibility_reason": reason,
    }


def run_rolling_regime_backtest(
    current_regime: MarketRegime,
    fee_spec: ImmutableFeeSpec,
    candles_15m: List[OhlcvCandle],
    candles_1h: List[OhlcvCandle],
    candles_1d: List[OhlcvCandle],
) -> List[Dict[str, Any]]:
    specs = [
        ("MOMENTUM_IMPULSE", "Momentum Impulse (Breakout)", "15m", candles_15m, 0.50, 12),
        ("EMA_PULLBACK_TREND", "EMA Pullback Trend", "15m", candles_15m, 0.75, 16),
        ("OVERSOLD_SUPPORT_BOUNCE", "Beli Rendah · Support Bounce", "15m", candles_15m, 0.50, 16),
        ("BEARISH_CAPITULATION_BOUNCE", "Defensif Kapitulasi", "15m", candles_15m, 0.65, 16),
        ("H1_SCALPING", "Proyeksi 1 Jam (Scalping)", "1H", candles_1h if len(candles_1h) >= 25 else candles_15m, 0.50, 6),
        ("H6_INTRADAY", "Proyeksi 6 Jam (Intraday)", "6H", candles_1h if len(candles_1h) >= 25 else candles_15m, 1.50, 12),
        ("H24_SWING", "Proyeksi 24 Jam (Swing)", "24H", candles_1d if len(candles_1d) >= 25 else candles_1h, 1.50, 8),
    ]
    return [
        _simulate_strategy_backtest_row(
            strategy_id=sid,
            strategy_name=sname,
            timeframe=tf,
            candles=series,
            current_regime=current_regime,
            fee_spec=fee_spec,
            min_net_floor_pct=floor_pct,
            max_hold_bars=hold_bars,
            eval_window_bars=80,
        )
        for sid, sname, tf, series, floor_pct, hold_bars in specs
    ]


_BASE_BACKEND_DIR = Path(__file__).resolve().parent
DEFAULT_SIGNALS_DB_PATH = str(_BASE_BACKEND_DIR / "quantum_signals.db")
DEFAULT_RUNTIME_DB_PATH = str(_BASE_BACKEND_DIR / "quantum_runtime_state.db")
_ALLOWED_WALLET_KEYS = frozenset(
    {"usdt_available", "idr_available", "usdt_initial_capital", "idr_initial_capital"}
)
_ALLOWED_MACRO_TFS = frozenset({"4h", "1d", "1w"})
_ALLOWED_CHART_TFS = frozenset({"15m", "1h", "4h", "1d"})


def _resolve_db_path(explicit_path: Optional[str], env_var: str, fallback: str) -> str:
    if explicit_path is not None and str(explicit_path).strip():
        return str(explicit_path).strip()
    env_val = os.environ.get(env_var, "").strip()
    return env_val if env_val else fallback


def _parse_finite_non_negative_decimal(value: Any, field_name: str) -> Decimal:
    if isinstance(value, bool):
        raise ValueError(f"{field_name} harus berupa angka valid (>= 0)")
    try:
        dec = value if isinstance(value, Decimal) else Decimal(str(value))
    except (InvalidOperation, ValueError, TypeError) as exc:
        raise ValueError(f"{field_name} harus berupa angka valid (>= 0)") from exc
    if not dec.is_finite() or dec < Decimal("0"):
        raise ValueError(f"{field_name} harus finite dan >= 0")
    return dec


class SignalAuditLedger:
    """SQLite-backed Live Signal Audit Ledger (`signal_history`) + auto evaluator."""

    def __init__(self, db_path: Optional[str] = None) -> None:
        resolved = _resolve_db_path(db_path, "QUANTUM_SIGNALS_DB_PATH", DEFAULT_SIGNALS_DB_PATH)
        self.db_path = resolved
        self._lock = threading.RLock()  # [FIX: AUDIT-5] Thread-safe guard around shared SQLite connection
        if resolved != ":memory:":
            Path(resolved).parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(resolved, check_same_thread=False, timeout=15.0)
        self._conn.row_factory = sqlite3.Row
        self._init_schema()

    def _init_schema(self) -> None:
        with self._lock, self._conn:
            if self.db_path != ":memory:":
                self._conn.execute("PRAGMA journal_mode=WAL;")
                self._conn.execute("PRAGMA synchronous=NORMAL;")
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS signal_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    exchange TEXT NOT NULL,
                    pair TEXT NOT NULL,
                    timeframe TEXT NOT NULL,
                    strategy_name TEXT NOT NULL,
                    market_regime TEXT NOT NULL,
                    entry_price REAL NOT NULL,
                    breakeven_price REAL NOT NULL,
                    net_tp_price REAL NOT NULL,
                    sl_price REAL NOT NULL,
                    created_at INTEGER NOT NULL,
                    status TEXT NOT NULL DEFAULT 'PENDING',
                    resolved_at INTEGER,
                    realized_net_pct REAL
                )
                """
            )
            self._conn.execute(
                "CREATE INDEX IF NOT EXISTS idx_signal_history_lookup ON signal_history (exchange, pair, status)"
            )

    def record_signal(
        self,
        exchange: str,
        pair: str,
        timeframe: str,
        strategy_name: str,
        market_regime: str,
        entry_price: float,
        breakeven_price: float,
        net_tp_price: float,
        sl_price: float,
        created_at: Optional[int] = None,
        dedup_window_ms: int = 15 * 60 * 1000,
    ) -> Optional[int]:
        if not (
            math.isfinite(sl_price)
            and math.isfinite(entry_price)
            and math.isfinite(breakeven_price)
            and math.isfinite(net_tp_price)
            and (sl_price < entry_price < breakeven_price < net_tp_price)
        ):
            return None
        now_ms = created_at if created_at is not None else int(time.time() * 1000)
        with self._lock:
            cur = self._conn.cursor()
            cur.execute(
                """
                SELECT id, entry_price, created_at FROM signal_history
                WHERE exchange = ? AND pair = ? AND timeframe = ? AND strategy_name = ? AND status = 'PENDING'
                ORDER BY created_at DESC LIMIT 1
                """,
                (exchange.upper(), pair.upper(), timeframe, strategy_name),
            )
            existing = cur.fetchone()
            if existing is not None:
                price_diff_pct = abs(entry_price - existing["entry_price"]) / max(1e-9, existing["entry_price"]) * 100.0
                if (now_ms - existing["created_at"]) < dedup_window_ms or price_diff_pct < 0.30:
                    return None

            with self._conn:
                cur = self._conn.execute(
                    """
                    INSERT INTO signal_history (
                        exchange, pair, timeframe, strategy_name, market_regime,
                        entry_price, breakeven_price, net_tp_price, sl_price, created_at, status
                    ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'PENDING')
                    """,
                    (
                        exchange.upper(),
                        pair.upper(),
                        timeframe,
                        strategy_name,
                        market_regime,
                        float(entry_price),
                        float(breakeven_price),
                        float(net_tp_price),
                        float(sl_price),
                        int(now_ms),
                    ),
                )
                return int(cur.lastrowid)

    def evaluate_pending_signals(
        self,
        exchange: str,
        pair: str,
        candles: List[OhlcvCandle],
        live_price: float,
        now_ms: Optional[int] = None,
        expiry_ms: int = 48 * 3600 * 1000,
    ) -> int:
        eval_ts = now_ms if now_ms is not None else int(time.time() * 1000)
        fee_spec = ExchangeFeeRegistry.official_spec_for(exchange, pair)
        with self._lock:
            cur = self._conn.cursor()
            cur.execute(
                """
                SELECT * FROM signal_history
                WHERE exchange = ? AND pair = ? AND status = 'PENDING'
                """,
                (exchange.upper(), pair.upper()),
            )
            pending = cur.fetchall()
            updated_count = 0

            with self._conn:
                for row in pending:
                    created_at = int(row["created_at"])
                    entry = float(row["entry_price"])
                    tp = float(row["net_tp_price"])
                    sl = float(row["sl_price"])
                    relevant = [c for c in candles if c.timestamp_ms > created_at]

                    new_status: Optional[str] = None
                    realized_pct: Optional[float] = None

                    for c in relevant:
                        if c.low <= sl:
                            new_status = "LOSS"
                            realized_pct = compute_net_profit_pct(entry, sl, fee_spec, use_maker=False)
                            break
                        if c.high >= tp:
                            new_status = "WIN"
                            realized_pct = compute_net_profit_pct(entry, tp, fee_spec, use_maker=False)
                            break

                    if new_status is None and math.isfinite(live_price) and live_price > 0:
                        if live_price <= sl:
                            new_status = "LOSS"
                            realized_pct = compute_net_profit_pct(entry, sl, fee_spec, use_maker=False)
                        elif live_price >= tp:
                            new_status = "WIN"
                            realized_pct = compute_net_profit_pct(entry, tp, fee_spec, use_maker=False)
                        elif (eval_ts - created_at) >= expiry_ms:
                            new_status = "EXPIRED"
                            realized_pct = compute_net_profit_pct(entry, live_price, fee_spec, use_maker=False)

                    if new_status is not None and realized_pct is not None:
                        self._conn.execute(
                            """
                            UPDATE signal_history
                            SET status = ?, resolved_at = ?, realized_net_pct = ?
                            WHERE id = ?
                            """,
                            (new_status, int(eval_ts), round(realized_pct, 4), int(row["id"])),
                        )
                        updated_count += 1
            return updated_count

    def get_history(self, exchange: Optional[str] = None, pair: Optional[str] = None, limit: int = 50) -> List[Dict[str, Any]]:
        clauses = []
        params: List[Any] = []
        if exchange:
            clauses.append("exchange = ?")
            params.append(exchange.upper())
        if pair:
            clauses.append("pair = ?")
            params.append(pair.upper())
        # Bandit B608 note: `clauses` contains only fixed literal column predicates;
        # all user-supplied values (`exchange`, `pair`, `limit`) are bound via `?`.
        where = f"WHERE {' AND '.join(clauses)}" if clauses else ""
        with self._lock:
            cur = self._conn.cursor()
            cur.execute(
                f"SELECT * FROM signal_history {where} ORDER BY created_at DESC LIMIT ?",  # nosec B608
                (*params, limit),
            )
            return [dict(r) for r in cur.fetchall()]

    def aggregate_live_stats_by_strategy(self, exchange: str, pair: str) -> Dict[str, Dict[str, Any]]:
        with self._lock:
            cur = self._conn.cursor()
            cur.execute(
                """
                SELECT timeframe, strategy_name, status, realized_net_pct
                FROM signal_history
                WHERE exchange = ? AND pair = ?
                """,
                (exchange.upper(), pair.upper()),
            )
            stats: Dict[str, Dict[str, Any]] = {}
            for r in cur.fetchall():
                key = r["strategy_name"]
                bucket = stats.setdefault(
                    key,
                    {
                        "live_wins": 0,
                        "live_losses": 0,
                        "live_expired": 0,
                        "live_pending": 0,
                        "live_returns": [],
                        "expired_returns": [],
                    },
                )
                st = r["status"]
                if st == "WIN":
                    bucket["live_wins"] += 1
                    if r["realized_net_pct"] is not None:
                        bucket["live_returns"].append(float(r["realized_net_pct"]))
                elif st == "LOSS":
                    bucket["live_losses"] += 1
                    if r["realized_net_pct"] is not None:
                        bucket["live_returns"].append(float(r["realized_net_pct"]))
                elif st == "EXPIRED":
                    bucket["live_expired"] += 1
                    if r["realized_net_pct"] is not None:
                        bucket["expired_returns"].append(float(r["realized_net_pct"]))
                else:
                    bucket["live_pending"] += 1
            return stats


class _LazySignalLedger:
    """Opens the default ledger only on first real use, never on module import."""

    def __init__(self) -> None:
        self._instance: Optional[SignalAuditLedger] = None

    def get(self) -> SignalAuditLedger:
        if self._instance is None:
            self._instance = SignalAuditLedger()
        return self._instance

    def __getattr__(self, name: str) -> Any:
        return getattr(self.get(), name)


_DEFAULT_LEDGER = _LazySignalLedger()


def get_default_ledger() -> SignalAuditLedger:
    return _DEFAULT_LEDGER.get()


def merge_backtest_with_live_ledger(
    backtest_rows: List[Dict[str, Any]],
    live_stats: Dict[str, Dict[str, Any]],
) -> List[Dict[str, Any]]:
    merged: List[Dict[str, Any]] = []
    for row in backtest_rows:
        sname = row["strategy_name"]
        lv = live_stats.get(sname) or {}
        l_wins = int(lv.get("live_wins", 0))
        l_losses = int(lv.get("live_losses", 0))
        l_expired = int(lv.get("live_expired", 0))
        l_rets: List[float] = list(lv.get("live_returns", []))
        expired_rets: List[float] = list(lv.get("expired_returns", []))
        resolved_rets = l_rets + expired_rets
        avg_realized_net = (sum(resolved_rets) / len(resolved_rets)) if resolved_rets else 0.0
        total_resolved = l_wins + l_losses + l_expired
        bt_wins = int(row["wins"])
        bt_losses = int(row["losses"])
        bt_total = bt_wins + bt_losses
        bt_sum = float(row["avg_net_profit_pct"]) * bt_total

        total_wins = bt_wins + l_wins
        total_losses = bt_losses + l_losses
        total_trades = total_wins + total_losses
        win_rate = (total_wins * 100.0 / total_trades) if total_trades > 0 else 0.0
        avg_net = ((bt_sum + sum(l_rets)) / total_trades) if total_trades > 0 else 0.0
        is_eligible = total_trades >= 2 and win_rate >= 50.0 and avg_net > 0.0
        merged.append(
            row
            | {
                "live_wins": l_wins,
                "live_losses": l_losses,
                "live_pending": int(lv.get("live_pending", 0)),
                "live_expired": int(lv.get("live_expired", 0)),
                "wins": total_wins,
                "losses": total_losses,
                "total_trades": total_trades,
                "win_rate_pct": round(win_rate, 2),
                "avg_net_profit_pct": round(avg_net, 4),
                "avg_realized_net_pct": round(avg_realized_net, 4),
                "total_resolved": total_resolved,
                "eligibility_status": ELIGIBILITY_LAYAK if is_eligible else ELIGIBILITY_HIGH_RISK,
            }
        )
    return merged


# =============================================================================
# 4. ANTI-LOSS QUANT ENGINE & MULTI-TIMEFRAME ANALYZER
# =============================================================================

def analyze_market_snapshot(
    exchange: str,
    pair: str,
    live_price: float,
    timestamp_ms: int,
    candles_15m: List[OhlcvCandle],
    candles_1h: Optional[List[OhlcvCandle]] = None,
    candles_4h: Optional[List[OhlcvCandle]] = None,
    candles_1d: Optional[List[OhlcvCandle]] = None,
    ledger: Optional[SignalAuditLedger] = None,
) -> Dict[str, Any]:
    active_ledger = ledger if ledger is not None else get_default_ledger()
    if not math.isfinite(live_price) or live_price <= 0:
        raise ValueError("live_price must be finite and strictly positive")

    fee_spec = ExchangeFeeRegistry.official_spec_for(exchange, pair)
    synced_15m = synchronize_candles_with_live_price(candles_15m, live_price, timestamp_ms)
    synced_1h = synchronize_candles_with_live_price(candles_1h or synced_15m, live_price, timestamp_ms)
    synced_4h = synchronize_candles_with_live_price(candles_4h or synced_1h, live_price, timestamp_ms)
    synced_1d = synchronize_candles_with_live_price(candles_1d or synced_4h, live_price, timestamp_ms)

    closes_15m = [c.close for c in synced_15m]
    closes_1h = [c.close for c in synced_1h]
    closes_1d = [c.close for c in synced_1d]

    ema9 = calculate_ema_series(closes_15m, 9)[-1]
    ema21 = calculate_ema_series(closes_15m, 21)[-1]
    ema50 = calculate_ema_series(closes_1h, 50)[-1]
    ema200 = calculate_ema_series(closes_1h, 200)[-1]
    ema200_d1 = calculate_ema_series(closes_1d, 200)[-1]

    rsi14 = calculate_rsi_14(closes_15m, 14)
    macd_line, macd_signal, macd_hist = calculate_macd(closes_15m)
    bb_upper, bb_middle, bb_lower = calculate_bollinger_bands(closes_15m, 20, 2.0)
    atr14 = max(live_price * 0.003, calculate_atr_14(synced_15m, 14))
    atr_pct = max(0.25, min(12.0, (atr14 / live_price) * 100.0))

    raw_sup, raw_res = calculate_support_resistance(synced_1h, 30)
    support = raw_sup if 0 < raw_sup < live_price else max(1e-9, live_price - atr14 * 1.4)
    resistance = raw_res if raw_res > live_price else (live_price + atr14 * 1.8)

    # Confluence score (-100..+100)
    score = 0
    score += 20 if live_price > ema9 > ema21 else (-20 if live_price < ema9 < ema21 else 0)
    score += 25 if live_price > ema50 else -25
    score += 30 if live_price > ema200_d1 else -30
    score += 15 if macd_hist > 0 else -15
    score += 10 if 42 <= rsi14 <= 66 else (-10 if rsi14 >= 74 else 0)
    score = max(-100, min(100, score))

    if score >= 45 and live_price >= ema21:
        regime = MarketRegime.STRONG_BULLISH
    elif score >= 15:
        regime = MarketRegime.WEAK_BULLISH
    elif score <= -45 and live_price < ema50:
        regime = MarketRegime.STRONG_DOWNTREND
    elif score <= -12:
        regime = MarketRegime.BEARISH_CORRECTION
    else:
        regime = MarketRegime.SIDEWAYS_RANGING

    regime_label, ideal_style = REGIME_STYLES[regime]
    is_bearish = regime in (MarketRegime.BEARISH_CORRECTION, MarketRegime.STRONG_DOWNTREND)

    # Directional Guardrail: Buy Pullback MUST ALWAYS be < live_price (anchored to Support / BB Lower)
    atr_floor = max(live_price * 0.90, live_price - max(atr14 * 0.9, live_price * 0.006))
    if is_bearish:
        candidates = [
            support * 1.002 if support < live_price * 0.995 else None,
            bb_lower * 1.001 if bb_lower < live_price * 0.995 else None,
            atr_floor,
        ]
        valid = [c for c in candidates if c is not None]
        buy_pullback = min(live_price * 0.994, max(live_price * 0.88, max(valid)))
    else:
        anchors = [
            support * 1.002 if support < live_price * 0.998 else None,
            bb_lower * 1.001 if bb_lower < live_price * 0.998 else None,
            ema21 * 0.999 if ema21 < live_price * 0.997 else None,
            ema9 * 0.999 if ema9 < live_price * 0.998 else None,
        ]
        valid = [c for c in anchors if c is not None]
        buy_pullback = min(live_price * 0.997, max(valid) if valid else atr_floor)

    # Stop-Loss < Entry
    stop_loss = max(
        buy_pullback * 0.94,
        min(buy_pullback * 0.991, min(support * 0.992, buy_pullback - max(atr14 * 0.95, buy_pullback * 0.008))),
    )
    bep_price = compute_exact_breakeven(buy_pullback, fee_spec, use_maker=False)
    risk = max(buy_pullback * 0.005, buy_pullback - stop_loss)

    min_net_pct = 0.75
    tp_min_net = bep_price * (1.0 + min_net_pct / 100.0)
    tp_min_rr = bep_price + risk * 1.60
    tp_above_live = live_price * (1.0 + (fee_spec.taker_roundtrip_pct + min_net_pct) / 100.0)

    if regime in (MarketRegime.STRONG_BULLISH, MarketRegime.WEAK_BULLISH):
        structural_ceiling = max(resistance * 1.03, live_price + atr14 * 3.5, tp_above_live * 1.005, tp_min_rr)
    else:
        structural_ceiling = max(resistance * 1.005, live_price + atr14 * 1.6)

    desired_tp = max(tp_min_rr, tp_min_net, tp_above_live)
    target_tp = max(min(desired_tp, structural_ceiling), tp_min_net, live_price * 1.005)
    net_profit_pct = compute_net_profit_pct(buy_pullback, target_tp, fee_spec, use_maker=False)
    rr_ratio = (target_tp - bep_price) / risk if risk > 0 else 0.0

    # Breakout Setup relative strictly to buy_breakout
    buy_breakout = min(live_price * 1.06, max(resistance * 1.0015, live_price * 1.005))
    breakout_bep = compute_exact_breakeven(buy_breakout, fee_spec, use_maker=False)
    breakout_sl = min(
        buy_breakout * 0.992,
        max(buy_breakout * 0.975, min(resistance * 0.992, buy_breakout - max(atr14 * 0.85, buy_breakout * 0.009))),
    )
    breakout_risk = max(buy_breakout * 0.008, buy_breakout - breakout_sl)
    breakout_tp = max(breakout_bep * (1.0 + min_net_pct / 100.0), breakout_bep + breakout_risk * 1.65)
    breakout_net_pct = compute_net_profit_pct(buy_breakout, breakout_tp, fee_spec, use_maker=False)
    breakout_rr = (breakout_tp - breakout_bep) / breakout_risk if breakout_risk > 0 else 0.0

    invariants_ok = (
        stop_loss < buy_pullback < bep_price < target_tp
        and net_profit_pct >= 0.50
        and rr_ratio >= 1.50
        and breakout_sl < buy_breakout < breakout_bep < breakout_tp
        and breakout_net_pct >= 0.49
        and breakout_rr >= 1.50
    )
    severe_downtrend_lock = regime == MarketRegime.STRONG_DOWNTREND
    is_no_trade_zone = (not invariants_ok) or severe_downtrend_lock

    if severe_downtrend_lock:
        no_trade_reason = "Strong Downtrend aktif — bot & rekomendasi entry dikunci demi keamanan modal."
    elif rr_ratio < 1.50:
        no_trade_reason = f"Risk/Reward {rr_ratio:.2f}x (< 1 : 1.50) setelah biaya & pajak."
    elif not invariants_ok:
        no_trade_reason = "Struktur harga gagal memenuhi invarian SL < Entry < BEP < TP."
    else:
        no_trade_reason = ""

    # Multi-Timeframe Setups (1H, 6H, 24H, 3-7D)
    atr_1h = max(live_price * 0.004, calculate_atr_14(synced_1h, 14))
    atr_4h = max(atr_1h * 1.5, calculate_atr_14(synced_4h, 14))
    atr_1d = max(atr_4h * 1.8, calculate_atr_14(synced_1d, 14))
    d1_sup, d1_res = calculate_support_resistance(synced_1d, 30)
    if d1_sup <= 0 or d1_sup >= live_price:
        d1_sup = live_price - atr_1d * 0.9
    if d1_res <= live_price:
        d1_res = live_price + atr_1d * 1.4

    horizons = [
        ("1H", "Proyeksi 1 Jam (Scalping)", 0.50, max(support * 1.002, live_price - atr_1h * 0.7), atr_1h * 0.9),
        ("6H", "Proyeksi 6 Jam (Intraday)", 1.50, max(support * 1.002, live_price - atr_4h * 0.65), atr_4h * 0.95),
        ("24H", "Proyeksi 24 Jam (Swing)", 1.50, max(d1_sup * 1.003, live_price - atr_1d * 0.60), atr_1d * 0.90),
        ("FUTURE_3_7D", "Masa Depan (3-7 Hari)", 1.50, max(d1_sup * 1.001, live_price - atr_1d * 0.95), atr_1d * 1.25),
    ]
    multi_tf: List[Dict[str, Any]] = []
    for code, label, floor_net_pct, raw_entry, sl_dist in horizons:
        h_entry = min(live_price * 0.997, max(live_price * 0.78, raw_entry))
        h_sl = min(h_entry * 0.990, max(h_entry * 0.85, h_entry - sl_dist))
        h_bep = compute_exact_breakeven(h_entry, fee_spec, use_maker=False)
        h_risk = max(h_entry * 0.006, h_entry - h_sl)
        h_tp = max(
            h_bep * (1.0 + floor_net_pct / 100.0),
            h_bep + h_risk * 1.60,
            live_price * (1.0 + (fee_spec.taker_roundtrip_pct + floor_net_pct) / 100.0),
        )
        h_net = compute_net_profit_pct(h_entry, h_tp, fee_spec, use_maker=False)
        h_rr = (h_tp - h_bep) / h_risk
        h_locked = regime == MarketRegime.STRONG_DOWNTREND or not (h_sl < h_entry < h_bep < h_tp and h_net >= floor_net_pct and h_rr >= 1.50)
        row: Dict[str, Any] = {
            "horizon": code,
            "label": label,
            "entry_price": round(h_entry, 6),
            "breakeven_price": round(h_bep, 6),
            "target_take_profit_price": round(h_tp, 6),
            "stop_loss_price": round(h_sl, 6),
            "net_profit_pct": round(h_net, 4),
            "risk_reward_ratio": round(h_rr, 2),
            "is_no_trade_zone": h_locked,
            "status": "WAIT & SEE / NO-TRADE ZONE" if h_locked else "VALID ANTI-LOSS SETUP",
        }
        if code == "FUTURE_3_7D":
            row["bullish_scenario"] = f"Jika tembus & bertahan di atas {d1_res:,.2f}, lanjut swing target ATR mingguan."
            row["bearish_scenario"] = f"Jika jebol Support {d1_sup:,.2f}, tahan modal / DCA bertahap di area diskon bawah."
        multi_tf.append(row)

    # Section 3: Rolling Historical Backtest + SQLite Signal Audit Ledger
    backtest_rows = run_rolling_regime_backtest(
        current_regime=regime,
        fee_spec=fee_spec,
        candles_15m=synced_15m,
        candles_1h=synced_1h,
        candles_1d=synced_1d,
    )
    if ledger is not None:
        active_ledger.evaluate_pending_signals(
            exchange=exchange,
            pair=pair,
            candles=synced_15m,
            live_price=live_price,
            now_ms=timestamp_ms,
        )
        if not is_no_trade_zone:
            primary_strategy_name = (
                "Momentum Impulse (Breakout)"
                if regime == MarketRegime.STRONG_BULLISH
                else ("EMA Pullback Trend" if regime == MarketRegime.WEAK_BULLISH else "Beli Rendah · Support Bounce")
            )
            active_ledger.record_signal(
                exchange=exchange,
                pair=pair,
                timeframe="15m",
                strategy_name=primary_strategy_name,
                market_regime=regime.value,
                entry_price=buy_pullback,
                breakeven_price=bep_price,
                net_tp_price=target_tp,
                sl_price=stop_loss,
                created_at=timestamp_ms,
            )
        live_stats = active_ledger.aggregate_live_stats_by_strategy(exchange, pair)
    else:
        live_stats = {}

    accuracy_summary = merge_backtest_with_live_ledger(backtest_rows, live_stats)
    primary_row = max(
        accuracy_summary,
        key=lambda r: (1 if r["eligibility_status"] == ELIGIBILITY_LAYAK else 0, r["win_rate_pct"], r["avg_net_profit_pct"]),
    )
    primary_badge = (
        f"Akurasi: {primary_row['win_rate_pct']:.0f}% Win-Rate | "
        f"{primary_row['wins']}W / {primary_row['losses']}L | "
        f"Avg {primary_row['avg_net_profit_pct']:+.2f}% ({primary_row['eligibility_status']})"
    )

    return {
        "brand": "Quantum Pro",
        "exchange": exchange.upper(),
        "pair": pair.upper(),
        "live_price": live_price,
        "synced_timestamp_ms": timestamp_ms,
        "chart_last_close": synced_15m[-1].close,
        "market_regime": regime.value,
        "market_regime_label": regime_label,
        "recommended_trading_style": ideal_style,
        "confluence_score": score,
        "primary_strategy_accuracy_badge": primary_badge,
        "strategy_accuracy_summary": accuracy_summary,
        "fee_registry": asdict(fee_spec) | {
            "taker_roundtrip_pct": round(fee_spec.taker_roundtrip_pct, 4),
            "maker_roundtrip_pct": round(fee_spec.maker_roundtrip_pct, 4),
        },
        "estimated_slippage_pct": ExchangeFeeRegistry.estimate_execution_slippage_pct(atr_pct, is_market_order=True),
        "primary_setup": {
            "headline": "WAIT & SEE / NO-TRADE ZONE" if is_no_trade_zone else "VALID LIMIT PULLBACK SETUP",
            "is_no_trade_zone": is_no_trade_zone,
            "no_trade_reason": no_trade_reason,
            "bot_execution_enabled": not is_no_trade_zone,
            "buy_pullback_price": round(buy_pullback, 6),
            "breakeven_price": round(bep_price, 6),
            "target_take_profit_price": round(target_tp, 6),
            "stop_loss_price": round(stop_loss, 6),
            "net_profit_after_fee_pct": round(net_profit_pct, 4),
            "risk_reward_ratio": round(rr_ratio, 2),
            "buy_breakout_price": round(buy_breakout, 6),
            "breakout_breakeven_price": round(breakout_bep, 6),
            "breakout_tp_price": round(breakout_tp, 6),
            "breakout_sl_price": round(breakout_sl, 6),
            "breakout_net_profit_pct": round(breakout_net_pct, 4),
        },
        "indicators": {
            "ema9": round(ema9, 6),
            "ema21": round(ema21, 6),
            "ema50": round(ema50, 6),
            "ema200": round(ema200, 6),
            "rsi14": round(rsi14, 2),
            "macd_line": round(macd_line, 6),
            "macd_signal": round(macd_signal, 6),
            "macd_hist": round(macd_hist, 6),
            "bb_upper": round(bb_upper, 6),
            "bb_middle": round(bb_middle, 6),
            "bb_lower": round(bb_lower, 6),
            "atr14": round(atr14, 6),
            "atr_pct": round(atr_pct, 4),
            "support": round(support, 6),
            "resistance": round(resistance, 6),
        },
        "multi_timeframe_setups": multi_tf,
        "structural_4h": build_structural_4h_telemetry(
            AsyncStructural4hDetector().evaluate_sync(
                exchange=exchange,
                pair=pair,
                candles_4h=[
                    Candle4h(c.timestamp_ms, c.open, c.high, c.low, c.close, c.volume)
                    for c in synced_4h
                ],
                live_price=live_price,
                now_ms=timestamp_ms,
            )
        ).to_dict(),
        "profit_guard_cost_spec": asdict(
            ProfitGuardExecutor.cost_spec_for(
                exchange,
                pair,
                indodax_fee_mode=(
                    "INDODAX_USDT"
                    if exchange.strip().upper() == "INDODAX" and pair.strip().upper().endswith("/USDT")
                    else "STANDARD_PPN_PPH"
                ),
            )
        ),
    }


# =============================================================================
# 4B. ATOMIC SQLITE STATE STORE, VPS RUNTIME & PROFIT-ONLY GUARD ORCHESTRATOR
# =============================================================================

_PAIR_LOCKS = PairLockRegistry()
_STRUCTURAL_DETECTOR = AsyncStructural4hDetector(lock_registry=_PAIR_LOCKS)
_PROFIT_GUARD = ProfitGuardExecutor()
_EXPOSURE_GOVERNOR = CapitalExposureGovernor()


def _normalize_execution_mode(raw: Optional[str]) -> str:
    """[FIX: AUDIT-6] Maps VPS/Android execution_mode values to canonical Android BotExecutionMode IDs."""
    val = (raw or "paper").strip().lower()
    if val in ("live_spot", "live_spot_trade_only", "live"):
        return "live_spot"
    return "paper"


def _normalize_strategy_id(raw: Optional[str]) -> str:
    """[FIX: AUDIT-6] Maps backend/Android strategy names to canonical ScalpingStrategy IDs."""
    val = (raw or "momentum_impulse").strip().lower()
    mapping = {
        "momentum_scalping": "momentum_impulse",
        "momentum_impulse": "momentum_impulse",
        "ema_pullback_trend": "ema_pullback_trend",
        "oversold_support_bounce": "oversold_support_bounce",
        "bearish_capitulation_bounce": "bearish_capitulation_bounce",
    }
    return mapping.get(val, "momentum_impulse")


def evaluate_structural_4h_and_profit_guard(
    exchange: str,
    pair: str,
    live_price: float,
    candles_4h: List[OhlcvCandle],
    now_ms: Optional[int] = None,
    cycle: Optional[TrancheRecoveryCycle] = None,
    force_exit_requested: bool = False,
    benchmark_candles_4h: Optional[List[OhlcvCandle]] = None,
    indodax_implied_usdt_price: Optional[float] = None,
    benchmark_usdt_price: Optional[float] = None,
) -> Dict[str, Any]:
    if not math.isfinite(live_price) or live_price <= 0:
        raise ValueError("live_price must be finite and strictly positive")
    c4h = [Candle4h(c.timestamp_ms, c.open, c.high, c.low, c.close, c.volume) for c in candles_4h]
    b4h = (
        [Candle4h(c.timestamp_ms, c.open, c.high, c.low, c.close, c.volume) for c in benchmark_candles_4h]
        if benchmark_candles_4h
        else None
    )
    eval_4h: Structural4hEvaluation = _STRUCTURAL_DETECTOR.evaluate_sync(
        exchange=exchange,
        pair=pair,
        candles_4h=c4h,
        live_price=live_price,
        now_ms=now_ms,
        benchmark_candles_4h=b4h,
        indodax_implied_usdt_price=indodax_implied_usdt_price,
        benchmark_usdt_price=benchmark_usdt_price,
    )
    sell_decision: Optional[SellGateDecision] = None
    cycles: List[TrancheRecoveryCycle] = []
    if cycle is not None:
        sell_decision = _PROFIT_GUARD.process_market_tick(
            cycle=cycle,
            best_bid_price=live_price,
            force_exit_requested=force_exit_requested,
        )
        cycles.append(cycle)

    telemetry = build_dashboard_telemetry(
        structural_eval=eval_4h,
        cycles=cycles,
        executor=_PROFIT_GUARD,
        last_sell_decision=sell_decision,
        now_ms=now_ms,
    )
    payload = telemetry.to_dict()
    if sell_decision is not None:
        payload["sell_gate_decision"] = _sanitize_json_tree(
            {
                "allowed": sell_decision.allowed,
                "status": sell_decision.status.value,
                "action_code": sell_decision.action_code,
                "best_bid_price": sell_decision.best_bid_price,
                "avg_entry_price": sell_decision.avg_entry_price,
                "net_bep_price": sell_decision.net_bep_price,
                "min_profitable_exit_price": sell_decision.min_profitable_exit_price,
                "projected_net_pnl_pct": round(sell_decision.projected_net_pnl_pct, 4),
                "projected_net_pnl_quote": round(sell_decision.projected_net_pnl_quote, 6),
                "profit_floor_locked": sell_decision.profit_floor_locked,
                "peak_price_since_bep": sell_decision.peak_price_since_bep,
                "transitioned_to_recovery": sell_decision.transitioned_to_recovery,
                "reason": sell_decision.reason,
            }
        )
    return payload


class LiveSpotResetForbidden(ValueError):
    """Simulation reset is forbidden while execution_mode == live_spot."""


class LiveSpotCloseForbidden(ValueError):
    """[K4] Backend close-position is forbidden for live_spot cycles until a live adapter exists."""


class NotLeaderError(RuntimeError):
    """Raised when a non-leader instance attempts a live state mutation or write (mapped to HTTP 409)."""


class VpsStateStore:
    """
    [FIX: AUDIT-4] ACID SQLite WAL state store persisting open cycles, tranches,
    Weighted_Avg_Entry components, Peak_Price_Since_BEP, profit_floor_locked,
    idempotent order keys, wallets, config, stats, closed_trades, and logs across crashes.
    """

    MAX_SIM_CLOSED_TRADES = 500
    MAX_SIM_EXECUTION_LOGS = 1000

    def __init__(self, db_path: Optional[str] = None) -> None:
        resolved = _resolve_db_path(db_path, "QUANTUM_RUNTIME_DB_PATH", DEFAULT_RUNTIME_DB_PATH)
        self.db_path = resolved
        self._lock = threading.RLock()
        if resolved != ":memory:":
            Path(resolved).parent.mkdir(parents=True, exist_ok=True)
        self._conn = sqlite3.connect(resolved, check_same_thread=False, timeout=15.0)
        self._conn.row_factory = sqlite3.Row
        self._init_schema()

    _ALLOWED_MIGRATION_TABLES = frozenset({"recovery_cycles", "idempotent_orders", "closed_trades", "execution_logs"})
    _ALLOWED_MIGRATION_COLUMNS = frozenset({"execution_mode"})
    _ALLOWED_MIGRATION_TYPES = frozenset({"TEXT NOT NULL DEFAULT 'paper'"})

    def _ensure_column(self, table: str, column: str, ddl_type: str) -> None:
        # Strict allowlist: internal schema migrations never accept external input.
        if (
            table not in self._ALLOWED_MIGRATION_TABLES
            or column not in self._ALLOWED_MIGRATION_COLUMNS
            or ddl_type not in self._ALLOWED_MIGRATION_TYPES
        ):
            raise ValueError(f"Unsupported schema migration target: {table}.{column} ({ddl_type})")
        cols = {str(r["name"]) for r in self._conn.execute(f"PRAGMA table_info({table})").fetchall()}  # nosec B608
        if column not in cols:
            self._conn.execute(f"ALTER TABLE {table} ADD COLUMN {column} {ddl_type}")  # nosec B608

    def _init_schema(self) -> None:
        with self._lock, self._conn:
            if self.db_path != ":memory:":
                self._conn.execute("PRAGMA journal_mode=WAL;")
                self._conn.execute("PRAGMA synchronous=FULL;")
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS runtime_meta (
                    key TEXT PRIMARY KEY,
                    value_json TEXT NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                )
                """
            )
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS recovery_cycles (
                    cycle_id TEXT PRIMARY KEY,
                    exchange TEXT NOT NULL,
                    pair TEXT NOT NULL,
                    closed INTEGER NOT NULL DEFAULT 0,
                    payload_json TEXT NOT NULL,
                    updated_at_ms INTEGER NOT NULL,
                    execution_mode TEXT NOT NULL DEFAULT 'paper'
                )
                """
            )
            self._ensure_column("recovery_cycles", "execution_mode", "TEXT NOT NULL DEFAULT 'paper'")
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS idempotent_orders (
                    idempotency_key TEXT PRIMARY KEY,
                    cycle_id TEXT NOT NULL,
                    exchange TEXT NOT NULL,
                    pair TEXT NOT NULL,
                    side TEXT NOT NULL,
                    tranche_number INTEGER NOT NULL,
                    created_at_ms INTEGER NOT NULL,
                    execution_mode TEXT NOT NULL DEFAULT 'paper'
                )
                """
            )
            self._ensure_column("idempotent_orders", "execution_mode", "TEXT NOT NULL DEFAULT 'paper'")
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS closed_trades (
                    trade_id TEXT PRIMARY KEY,
                    closed_at_millis INTEGER NOT NULL,
                    payload_json TEXT NOT NULL
                )
                """
            )
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS execution_logs (
                    log_id TEXT PRIMARY KEY,
                    created_at_ms INTEGER NOT NULL,
                    payload_json TEXT NOT NULL
                )
                """
            )
            self._conn.execute(
                """
                CREATE TABLE IF NOT EXISTS pending_exchange_orders (
                    client_order_id TEXT PRIMARY KEY,
                    cycle_id TEXT NOT NULL,
                    exchange TEXT NOT NULL,
                    pair TEXT NOT NULL,
                    side TEXT NOT NULL,
                    order_type TEXT NOT NULL,
                    tranche_number INTEGER NOT NULL,
                    price REAL NOT NULL,
                    quantity REAL NOT NULL,
                    allocated_capital_quote REAL NOT NULL DEFAULT 0.0,
                    status TEXT NOT NULL,
                    exchange_order_id TEXT NOT NULL DEFAULT '',
                    execution_mode TEXT NOT NULL DEFAULT 'live_spot',
                    reason TEXT NOT NULL DEFAULT '',
                    payload_json TEXT NOT NULL DEFAULT '{}',
                    created_at_ms INTEGER NOT NULL,
                    updated_at_ms INTEGER NOT NULL
                )
                """
            )

    @staticmethod
    def _serialize_cycle(cycle: TrancheRecoveryCycle) -> str:
        return json.dumps(
            {
                "cycle_id": cycle.cycle_id,
                "exchange": cycle.exchange,
                "pair": cycle.pair,
                "quote_currency": cycle.quote_currency,
                "total_allocated_pair_capital": cycle.total_allocated_pair_capital,
                "market_type": cycle.market_type,
                "leverage": cycle.leverage,
                "indodax_fee_mode": cycle.indodax_fee_mode,
                "current_price": cycle.current_price,
                "best_bid_price": cycle.best_bid_price,
                "profit_floor_locked": cycle.profit_floor_locked,
                "peak_price_since_bep": cycle.peak_price_since_bep,
                "recovery_mode": cycle.recovery_mode,
                "sell_blocked_count": cycle.sell_blocked_count,
                "last_sell_gate_status": cycle.last_sell_gate_status,
                "last_sell_block_reason": cycle.last_sell_block_reason,
                "closed": cycle.closed,
                "realized_net_pnl_quote": cycle.realized_net_pnl_quote,
                "realized_net_pnl_pct": cycle.realized_net_pnl_pct,
                "closed_reason": cycle.closed_reason,
                "tranches": [t.to_dict() for t in cycle.tranches],
            }
        )

    @staticmethod
    def _deserialize_cycle(raw_json: str) -> TrancheRecoveryCycle:
        data = json.loads(raw_json)
        tranches = [
            TrancheFill(
                tranche_number=int(t["tranche_number"]),
                allocation_pct=int(t["allocation_pct"]),
                gross_capital_quote=_d(t["gross_capital_quote"]),
                entry_fee_quote=_d(t["entry_fee_quote"]),
                entry_tax_quote=_d(t["entry_tax_quote"]),
                net_capital_for_coin_quote=_d(t["net_capital_for_coin_quote"]),
                fill_price=_d(t["fill_price"]),
                coin_qty=_d(t["coin_qty"]),
                reason=str(t["reason"]),
                filled_at_ms=int(t["filled_at_ms"]),
                client_order_id=str(t.get("client_order_id", "")),
            )
            for t in data.get("tranches", [])
        ]
        return TrancheRecoveryCycle(
            cycle_id=str(data["cycle_id"]),
            exchange=str(data["exchange"]),
            pair=str(data["pair"]),
            quote_currency=str(data["quote_currency"]),
            total_allocated_pair_capital=float(data["total_allocated_pair_capital"]),
            market_type=str(data.get("market_type", "SPOT")),
            leverage=float(data.get("leverage", 1.0)),
            indodax_fee_mode=str(data.get("indodax_fee_mode", "STANDARD_PPN_PPH")),
            tranches=tranches,
            current_price=float(data.get("current_price", 0.0)),
            best_bid_price=float(data.get("best_bid_price", 0.0)),
            profit_floor_locked=bool(data.get("profit_floor_locked", False)),
            peak_price_since_bep=float(data.get("peak_price_since_bep", 0.0)),
            recovery_mode=bool(data.get("recovery_mode", False)),
            sell_blocked_count=int(data.get("sell_blocked_count", 0)),
            last_sell_gate_status=str(data.get("last_sell_gate_status", "ARMED_NO_LOSS_SELL")),
            last_sell_block_reason=str(data.get("last_sell_block_reason", "")),
            closed=bool(data.get("closed", False)),
            realized_net_pnl_quote=float(data.get("realized_net_pnl_quote", 0.0)),
            realized_net_pnl_pct=float(data.get("realized_net_pnl_pct", 0.0)),
            closed_reason=str(data.get("closed_reason", "")),
        )

    def _upsert_meta_cur(self, key: str, value: Any, now_ms: int) -> None:
        payload = json.dumps(_sanitize_json_tree(value))
        self._conn.execute(
            """
            INSERT INTO runtime_meta (key, value_json, updated_at_ms)
            VALUES (?, ?, ?)
            ON CONFLICT(key) DO UPDATE SET value_json = excluded.value_json, updated_at_ms = excluded.updated_at_ms
            """,
            (key, payload, now_ms),
        )

    def _upsert_cycle_cur(self, cycle: TrancheRecoveryCycle, execution_mode: str, now_ms: int) -> None:
        raw = self._serialize_cycle(cycle)
        self._conn.execute(
            """
            INSERT INTO recovery_cycles (cycle_id, exchange, pair, closed, payload_json, updated_at_ms, execution_mode)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(cycle_id) DO UPDATE SET
                exchange = excluded.exchange,
                pair = excluded.pair,
                closed = excluded.closed,
                payload_json = excluded.payload_json,
                updated_at_ms = excluded.updated_at_ms,
                execution_mode = excluded.execution_mode
            """,
            (
                cycle.cycle_id,
                cycle.exchange.upper(),
                cycle.pair.upper(),
                1 if cycle.closed else 0,
                raw,
                now_ms,
                _normalize_execution_mode(execution_mode),
            ),
        )

    def _insert_idempotency_cur(
        self,
        idempotency_key: str,
        cycle_id: str,
        exchange: str,
        pair: str,
        side: str,
        tranche_number: int,
        execution_mode: str,
        now_ms: int,
    ) -> None:
        self._conn.execute(
            """
            INSERT OR IGNORE INTO idempotent_orders (
                idempotency_key, cycle_id, exchange, pair, side, tranche_number, created_at_ms, execution_mode
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                idempotency_key,
                cycle_id,
                exchange.upper(),
                pair.upper(),
                side.upper(),
                int(tranche_number),
                now_ms,
                _normalize_execution_mode(execution_mode),
            ),
        )

    def _prune_simulation_history_cur(self) -> None:
        # Keep all live_spot records intact; prune only older simulation rows beyond retention cap.
        self._conn.execute(
            """
            DELETE FROM closed_trades
            WHERE COALESCE(json_extract(payload_json, '$.is_live_order'), 0) = 0
              AND trade_id NOT IN (
                  SELECT trade_id FROM closed_trades
                  WHERE COALESCE(json_extract(payload_json, '$.is_live_order'), 0) = 0
                  ORDER BY closed_at_millis DESC
                  LIMIT ?
              )
            """,
            (self.MAX_SIM_CLOSED_TRADES,),
        )
        self._conn.execute(
            """
            DELETE FROM execution_logs
            WHERE COALESCE(json_extract(payload_json, '$.is_live_order'), 0) = 0
              AND log_id NOT IN (
                  SELECT log_id FROM execution_logs
                  WHERE COALESCE(json_extract(payload_json, '$.is_live_order'), 0) = 0
                  ORDER BY created_at_ms DESC
                  LIMIT ?
              )
            """,
            (self.MAX_SIM_EXECUTION_LOGS,),
        )

    def _upsert_pending_order_cur(self, order: Dict[str, Any], now_ms: int) -> None:
        clean_payload = _sanitize_json_tree(order.get("payload") or {})
        self._conn.execute(
            """
            INSERT INTO pending_exchange_orders (
                client_order_id, cycle_id, exchange, pair, side, order_type, tranche_number,
                price, quantity, allocated_capital_quote, status, exchange_order_id,
                execution_mode, reason, payload_json, created_at_ms, updated_at_ms
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(client_order_id) DO UPDATE SET
                status = excluded.status,
                exchange_order_id = CASE
                    WHEN excluded.exchange_order_id != '' THEN excluded.exchange_order_id
                    ELSE pending_exchange_orders.exchange_order_id
                END,
                price = excluded.price,
                quantity = excluded.quantity,
                reason = excluded.reason,
                payload_json = excluded.payload_json,
                updated_at_ms = excluded.updated_at_ms
            """,
            (
                str(order["client_order_id"]),
                str(order.get("cycle_id") or ""),
                str(order.get("exchange") or "").upper(),
                str(order.get("pair") or "").upper(),
                str(order.get("side") or "BUY").upper(),
                str(order.get("order_type") or "MARKET").upper(),
                int(order.get("tranche_number") or 1),
                float(order.get("price") or 0.0),
                float(order.get("quantity") or 0.0),
                float(order.get("allocated_capital_quote") or 0.0),
                str(order.get("status") or "NEW").upper(),
                str(order.get("exchange_order_id") or ""),
                _normalize_execution_mode(order.get("execution_mode")),
                redact_secrets(str(order.get("reason") or "")),
                json.dumps(clean_payload),
                int(order.get("created_at_ms") or now_ms),
                now_ms,
            ),
        )

    def _delete_pending_order_cur(self, client_order_id: str) -> None:
        self._conn.execute(
            "DELETE FROM pending_exchange_orders WHERE client_order_id = ?",
            (str(client_order_id),),
        )

    def upsert_pending_order(self, order: Dict[str, Any]) -> None:
        now_ms = int(time.time() * 1000)
        with self._lock, self._conn:
            self._upsert_pending_order_cur(order, now_ms)

    def delete_pending_order(self, client_order_id: str) -> None:
        with self._lock, self._conn:
            self._delete_pending_order_cur(client_order_id)

    def list_pending_orders(self, execution_mode: Optional[str] = None) -> List[Dict[str, Any]]:
        with self._lock:
            if execution_mode:
                rows = self._conn.execute(
                    "SELECT * FROM pending_exchange_orders WHERE execution_mode = ? ORDER BY created_at_ms ASC",
                    (_normalize_execution_mode(execution_mode),),
                ).fetchall()
            else:
                rows = self._conn.execute(
                    "SELECT * FROM pending_exchange_orders ORDER BY created_at_ms ASC"
                ).fetchall()
            out: List[Dict[str, Any]] = []
            for r in rows:
                item = dict(r)
                try:
                    item["payload"] = json.loads(item.pop("payload_json", "{}") or "{}")
                except Exception:  # noqa: BLE001
                    item["payload"] = {}
                out.append(item)
            return out

    def commit_atomic(
        self,
        *,
        cycle: Optional[TrancheRecoveryCycle] = None,
        execution_mode: str = "paper",
        idempotency: Optional[Tuple[str, str, str, str, str, int]] = None,
        meta_items: Optional[Dict[str, Any]] = None,
        closed_trade: Optional[Dict[str, Any]] = None,
        execution_log: Optional[Dict[str, Any]] = None,
        upsert_pending: Optional[Dict[str, Any]] = None,
        delete_pending_id: Optional[str] = None,
    ) -> None:
        now_ms = int(time.time() * 1000)
        with self._lock, self._conn:
            if idempotency is not None:
                idk, cid, ex, pr, side, tnum = idempotency
                self._insert_idempotency_cur(idk, cid, ex, pr, side, tnum, execution_mode, now_ms)
            if cycle is not None:
                self._upsert_cycle_cur(cycle, execution_mode, now_ms)
            if upsert_pending is not None:
                self._upsert_pending_order_cur(upsert_pending, now_ms)
            if delete_pending_id is not None:
                self._delete_pending_order_cur(delete_pending_id)
            if meta_items:
                for k, v in meta_items.items():
                    self._upsert_meta_cur(k, v, now_ms)
            if closed_trade is not None:
                tid = str(closed_trade.get("id") or f"trade-{time.time_ns()}")
                ts = int(closed_trade.get("closed_at_millis") or now_ms)
                self._conn.execute(
                    "INSERT OR REPLACE INTO closed_trades (trade_id, closed_at_millis, payload_json) VALUES (?, ?, ?)",
                    (tid, ts, json.dumps(_sanitize_json_tree(closed_trade))),
                )
            if execution_log is not None:
                lid = str(execution_log.get("id") or f"log-{time.time_ns()}")
                self._conn.execute(
                    "INSERT OR REPLACE INTO execution_logs (log_id, created_at_ms, payload_json) VALUES (?, ?, ?)",
                    (lid, now_ms, json.dumps(_sanitize_json_tree(execution_log))),
                )
            if closed_trade is not None or execution_log is not None:
                self._prune_simulation_history_cur()

    def save_meta(self, key: str, value: Any) -> None:
        now_ms = int(time.time() * 1000)
        with self._lock, self._conn:
            self._upsert_meta_cur(key, value, now_ms)

    def load_all_meta(self) -> Dict[str, Any]:
        with self._lock:
            rows = self._conn.execute("SELECT key, value_json FROM runtime_meta").fetchall()
            out: Dict[str, Any] = {}
            for r in rows:
                try:
                    out[r["key"]] = json.loads(r["value_json"])
                except Exception:  # noqa: BLE001
                    continue
            return out

    def save_cycle(self, cycle: TrancheRecoveryCycle, execution_mode: str = "paper") -> None:
        now_ms = int(time.time() * 1000)
        with self._lock, self._conn:
            self._upsert_cycle_cur(cycle, execution_mode, now_ms)

    def load_cycles(self, include_closed: bool = False) -> Tuple[Dict[str, TrancheRecoveryCycle], Dict[str, str]]:
        with self._lock:
            sql = "SELECT payload_json, execution_mode FROM recovery_cycles"
            if not include_closed:
                sql += " WHERE closed = 0"
            rows = self._conn.execute(sql).fetchall()
            out: Dict[str, TrancheRecoveryCycle] = {}
            modes: Dict[str, str] = {}
            for r in rows:
                cyc = self._deserialize_cycle(r["payload_json"])
                out[cyc.cycle_id] = cyc
                modes[cyc.cycle_id] = _normalize_execution_mode(r["execution_mode"])
            return out, modes

    def has_idempotency_key(self, idempotency_key: str) -> bool:
        with self._lock:
            row = self._conn.execute(
                "SELECT 1 FROM idempotent_orders WHERE idempotency_key = ? LIMIT 1",
                (idempotency_key,),
            ).fetchone()
            return row is not None

    def record_idempotency_key(
        self,
        idempotency_key: str,
        cycle_id: str,
        exchange: str,
        pair: str,
        side: str,
        tranche_number: int,
        execution_mode: str = "paper",
    ) -> None:
        now_ms = int(time.time() * 1000)
        with self._lock, self._conn:
            self._insert_idempotency_cur(
                idempotency_key, cycle_id, exchange, pair, side, tranche_number, execution_mode, now_ms
            )

    def append_closed_trade(self, trade: Dict[str, Any]) -> None:
        self.commit_atomic(closed_trade=trade)

    def load_closed_trades(self, limit: int = 100) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT payload_json FROM closed_trades ORDER BY closed_at_millis DESC LIMIT ?",
                (limit,),
            ).fetchall()
            return [json.loads(r["payload_json"]) for r in rows]

    def append_execution_log(self, log_entry: Dict[str, Any]) -> None:
        self.commit_atomic(execution_log=log_entry)

    def load_execution_logs(self, limit: int = 100) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT payload_json FROM execution_logs ORDER BY created_at_ms DESC LIMIT ?",
                (limit,),
            ).fetchall()
            return [json.loads(r["payload_json"]) for r in rows]

    def _clear_simulation_records_cur(self) -> None:
        self._conn.execute("DELETE FROM recovery_cycles WHERE execution_mode != 'live_spot'")
        self._conn.execute("DELETE FROM idempotent_orders WHERE execution_mode != 'live_spot'")
        self._conn.execute("DELETE FROM pending_exchange_orders WHERE execution_mode != 'live_spot'")
        self._conn.execute(
            "DELETE FROM closed_trades WHERE COALESCE(json_extract(payload_json, '$.is_live_order'), 0) = 0"
        )
        self._conn.execute(
            "DELETE FROM execution_logs WHERE COALESCE(json_extract(payload_json, '$.is_live_order'), 0) = 0"
        )

    def clear_simulation_records(self) -> None:
        """Clears only paper/simulation records while preserving all live_spot data."""
        with self._lock, self._conn:
            self._clear_simulation_records_cur()

    def reset_simulation_records_atomic(self, meta_items: Dict[str, Any]) -> None:
        """
        Clears paper cycles/orders/history AND persists the post-reset meta
        (wallets, stats, bot_running) in ONE SQLite transaction. A crash can
        never leave the DB with half-reset rows or resurrect old chart overlays.
        """
        now_ms = int(time.time() * 1000)
        with self._lock, self._conn:
            self._clear_simulation_records_cur()
            self._conn.execute(
                "DELETE FROM runtime_meta WHERE key IN ('last_structural_4h', 'last_alarms')"
            )
            for k, v in meta_items.items():
                self._upsert_meta_cur(k, v, now_ms)

    def list_idempotency_records(self, limit: int = 500) -> List[Dict[str, Any]]:
        with self._lock:
            rows = self._conn.execute(
                """
                SELECT idempotency_key, cycle_id, exchange, pair, side, tranche_number, created_at_ms, execution_mode
                FROM idempotent_orders
                ORDER BY created_at_ms DESC
                LIMIT ?
                """,
                (max(1, int(limit)),),
            ).fetchall()
            return [dict(r) for r in rows]

    def hydrate_from_snapshot(
        self,
        *,
        meta_items: Dict[str, Any],
        cycles: List[TrancheRecoveryCycle],
        cycle_modes: Dict[str, str],
        pending_orders: List[Dict[str, Any]],
        closed_trades: List[Dict[str, Any]],
        execution_logs: List[Dict[str, Any]],
        idempotency_records: List[Dict[str, Any]],
    ) -> None:
        now_ms = int(time.time() * 1000)
        with self._lock, self._conn:
            self._conn.execute("DELETE FROM runtime_meta")
            self._conn.execute("DELETE FROM recovery_cycles WHERE closed = 0")
            self._conn.execute("DELETE FROM pending_exchange_orders")
            self._conn.execute("DELETE FROM closed_trades")
            self._conn.execute("DELETE FROM execution_logs")
            for k, v in meta_items.items():
                self._upsert_meta_cur(k, v, now_ms)
            for cyc in cycles:
                mode = _normalize_execution_mode(cycle_modes.get(cyc.cycle_id, "paper"))
                self._upsert_cycle_cur(cyc, mode, now_ms)
            for order in pending_orders:
                if isinstance(order, dict) and order.get("client_order_id"):
                    self._upsert_pending_order_cur(order, now_ms)
            for trade in closed_trades:
                if isinstance(trade, dict):
                    tid = str(trade.get("id") or f"trade-{time.time_ns()}")
                    ts = int(trade.get("closed_at_millis") or now_ms)
                    self._conn.execute(
                        "INSERT OR REPLACE INTO closed_trades (trade_id, closed_at_millis, payload_json) VALUES (?, ?, ?)",
                        (tid, ts, json.dumps(_sanitize_json_tree(trade))),
                    )
            for log_entry in execution_logs:
                if isinstance(log_entry, dict):
                    lid = str(log_entry.get("id") or f"log-{time.time_ns()}")
                    self._conn.execute(
                        "INSERT OR REPLACE INTO execution_logs (log_id, created_at_ms, payload_json) VALUES (?, ?, ?)",
                        (lid, now_ms, json.dumps(_sanitize_json_tree(log_entry))),
                    )
            for rec in idempotency_records:
                if isinstance(rec, dict) and rec.get("idempotency_key"):
                    self._insert_idempotency_cur(
                        str(rec["idempotency_key"]),
                        str(rec.get("cycle_id") or ""),
                        str(rec.get("exchange") or "INDODAX"),
                        str(rec.get("pair") or "BTC/IDR"),
                        str(rec.get("side") or "BUY"),
                        int(rec.get("tranche_number") or 1),
                        _normalize_execution_mode(rec.get("execution_mode")),
                        int(rec.get("created_at_ms") or now_ms),
                    )

    def close(self) -> None:
        with self._lock:
            self._conn.close()


class VpsBotRuntime:
    """
    Thread-safe & crash-recoverable VPS simulation & Profit-Only Guard state container
    with SQLite WAL persistence, Safe_Max_Pairs governor, and Android /api/state parity.
    """

    def __init__(
        self,
        db_path: Optional[str] = None,
        adapters: Optional[Dict[str, ExchangeAdapter]] = None,
        database_url: Optional[str] = None,
        pg_store: Optional[PostgresStateStore] = None,
    ) -> None:
        self._lock = threading.RLock()
        self._order_lock = threading.Lock()
        self._store = VpsStateStore(db_path=db_path)
        self._pg_store = pg_store if pg_store is not None else PostgresStateStore(database_url=database_url)
        self._pg_state_seq = 0
        self._pg_sync_failed = False
        self._lease_key = "vps-primary"
        self._lease_owner_id = f"vps-rt-{os.getpid()}-{id(self)}-{time.time_ns()}"
        self._is_leader = False
        self._last_lease_token: Optional[int] = None
        self._adapters: Dict[str, ExchangeAdapter] = (
            dict(adapters) if adapters is not None else build_exchange_adapters()
        )
        self.started_at = time.time()
        self.bot_running = False
        self._stop_latch = False
        self._stop_unsaved = False
        self.execution_mode = "paper"
        self.wallets: Dict[str, float] = {
            "usdt_available": 1000.0,
            "idr_available": 15_000_000.0,
            "usdt_initial_capital": 1000.0,
            "idr_initial_capital": 15_000_000.0,
        }
        self.stats: Dict[str, Any] = {
            "realized_net_pnl_usdt": 0.0,
            "realized_net_pnl_idr": 0.0,
            "total_fees_taxes_usdt": 0.0,
            "total_fees_taxes_idr": 0.0,
            "total_trades_closed": 0,
            "total_wins": 0,
        }
        self.live_stats: Dict[str, Any] = {
            "realized_net_pnl_usdt": 0.0,
            "realized_net_pnl_idr": 0.0,
            "total_fees_taxes_usdt": 0.0,
            "total_fees_taxes_idr": 0.0,
            "total_trades_closed": 0,
            "total_wins": 0,
        }
        self.config: Dict[str, Any] = default_bot_config_for_exchange("INDODAX")
        self.cycles: Dict[str, TrancheRecoveryCycle] = {}
        self.cycle_modes: Dict[str, str] = {}
        self.pending_exchange_orders: Dict[str, Dict[str, Any]] = {}
        self.closed_trades: List[Dict[str, Any]] = []
        self.execution_logs: List[Dict[str, Any]] = []
        self.pending_fvg_orders: List[Dict[str, Any]] = []
        self.cooldown_until_ms: Dict[str, int] = {}
        self.last_structural_4h: Optional[Dict[str, Any]] = None
        self.last_alarms: List[Dict[str, Any]] = []
        self.last_market_context: Dict[str, Any] = {}
        self.heartbeat_error_count = 0
        self.last_heartbeat_error = ""
        # Strictly in-memory candle cache keyed by (exchange, pair, interval) -> (fetched_at_ms, candle_dicts).
        # NEVER serialized to SQLite or Neon PostgreSQL snapshots.
        self._candle_cache: Dict[Tuple[str, str, str], Tuple[int, List[Dict[str, Any]]]] = {}
        # Strictly in-memory observability ring buffer for skipped/blocked decisions.
        # MUST NOT be persisted to SQLite, last_market_context, or Neon snapshots.
        self._decision_reasons: List[Dict[str, Any]] = []
        self._decision_reasons_by_pair: Dict[str, Dict[str, Any]] = {}
        self._last_shadow_log_state: Dict[str, Tuple[str, float]] = {}
        self._tick_ob_cache: Dict[Tuple[str, str], Tuple[int, Any]] = {}
        self._restore_from_store()

    def _log_decision_reason(
        self,
        exchange: str,
        pair: str,
        code: str,
        reason: str,
        *,
        now_ms: Optional[int] = None,
    ) -> None:
        safe_reason = redact_secrets(str(reason or ""))
        entry = {
            "timestamp_ms": int(now_ms if now_ms is not None else time.time() * 1000),
            "exchange": str(exchange or "").upper(),
            "pair": str(pair or "").upper(),
            "code": str(code or ""),
            "reason": safe_reason,
        }
        pair_upper = str(pair or "").upper()
        with self._lock:
            self._decision_reasons.append(entry)
            if len(self._decision_reasons) > 200:
                del self._decision_reasons[:-200]
            if pair_upper:
                self._decision_reasons_by_pair[pair_upper] = {
                    "reason": f"{code}: {safe_reason}" if code else safe_reason,
                    "code": str(code or ""),
                    "updated_at_ms": entry["timestamp_ms"],
                }
        safe_line = redact_secrets(
            f"BOT_DECISION [{entry['exchange']} {entry['pair']}] {entry['code']}: {safe_reason}"
        )
        _ensure_decision_logger().info("%s", safe_line)

    def _log_shadow_entry(
        self,
        pair: str,
        price: float,
        rvol: float,
        taker_buy_pct: Any,
        bid_ask_ratio: float,
        spread_pct: float,
        decision: str,
        reason: str,
        *,
        now_ms: Optional[int] = None,
    ) -> None:
        now_epoch = (now_ms / 1000.0) if now_ms is not None else time.time()
        decision_key = f"{decision}:{reason}"
        pair_u = str(pair or "").strip().upper()

        with self._lock:
            last = self._last_shadow_log_state.get(pair_u)
            should_log = False
            if last is None:
                should_log = True
            else:
                last_key, last_time = last
                if last_key != decision_key or (now_epoch - last_time) >= 60.0:
                    should_log = True
            if should_log:
                self._last_shadow_log_state[pair_u] = (decision_key, now_epoch)

        if not should_log:
            return

        dt_wib = datetime.fromtimestamp(now_epoch, tz=timezone(timedelta(hours=7)))
        ts_wib = dt_wib.strftime("%Y-%m-%dT%H:%M:%S+07:00")

        if isinstance(taker_buy_pct, (int, float)) and math.isfinite(taker_buy_pct):
            taker_str = f"{taker_buy_pct:.2f}%"
        else:
            taker_str = str(taker_buy_pct or "NA")

        safe_reason = redact_secrets(str(reason or "").replace("\n", " ").replace("|", "/"))
        price_val = float(price or 0.0)
        px_str = f"{price_val:.4f}" if 0 < price_val < 100 else f"{price_val:.2f}"

        line = (
            f"SHADOW_ENTRY | ts={ts_wib} | pair={pair_u} | price={px_str} | "
            f"rvol={float(rvol):.2f} | taker_buy_pct={taker_str} | "
            f"bid_ask_ratio={float(bid_ask_ratio):.2f} | spread_pct={float(spread_pct):.2f}% | "
            f"decision={decision} | reason={safe_reason}"
        )
        _ensure_decision_logger().info("%s", line)
        print(line, flush=True)

    def _restore_from_store(self) -> None:
        """[FIX: AUDIT-4] Restores full persisted runtime state atomically on boot/recovery."""
        res = self._pg_store.load_state_result() if self._pg_store.is_enabled else LoadResult(status="NOT_FOUND")
        if is_live_vps_execution_enabled():
            if not self._pg_store.is_enabled:
                raise RuntimeError("DATABASE_URL wajib dikonfigurasi saat ENABLE_LIVE_VPS_EXECUTION=true (fail-closed).")
            if res.status == "ERROR":
                raise RuntimeError(f"Gagal koneksi Neon PostgreSQL saat boot pada mode live: {res.error} (fail-closed).")
        pg_snapshot = res.payload if res.status == "OK" else None
        with self._lock:
            if isinstance(pg_snapshot, dict) and pg_snapshot:
                self._apply_pg_snapshot_locked(pg_snapshot)
                return

            meta = self._store.load_all_meta()
            if "bot_running" in meta:
                self.bot_running = bool(meta["bot_running"])
            if "execution_mode" in meta:
                self.execution_mode = _normalize_execution_mode(meta["execution_mode"])
            if isinstance(meta.get("wallets"), dict):
                self.wallets.update({k: float(v) for k, v in meta["wallets"].items() if k in _ALLOWED_WALLET_KEYS})
            if isinstance(meta.get("config"), dict):
                cfg = dict(meta["config"])
                cfg["strategy"] = _normalize_strategy_id(cfg.get("strategy"))
                try:
                    self.config = validate_and_normalize_bot_config(cfg, existing_config=self.config)
                except ValueError:
                    self.config.update(cfg)
            if isinstance(meta.get("stats"), dict):
                self.stats.update(meta["stats"])
            if isinstance(meta.get("live_stats"), dict):
                self.live_stats.update(meta["live_stats"])
            if isinstance(meta.get("cooldown_until_ms"), dict):
                self.cooldown_until_ms = {str(k): int(v) for k, v in meta["cooldown_until_ms"].items()}
            if isinstance(meta.get("last_structural_4h"), dict):
                self.last_structural_4h = meta["last_structural_4h"]
            if isinstance(meta.get("last_alarms"), list):
                self.last_alarms = list(meta["last_alarms"])
            if isinstance(meta.get("pending_fvg_orders"), list):
                self.pending_fvg_orders = [o for o in meta["pending_fvg_orders"] if isinstance(o, dict)]

            self.cycles, self.cycle_modes = self._store.load_cycles(include_closed=False)
            self.pending_exchange_orders = {
                str(o["client_order_id"]): o for o in self._store.list_pending_orders()
            }
            self.closed_trades = self._store.load_closed_trades(limit=100)
            self.execution_logs = self._store.load_execution_logs(limit=100)

    def resolve_runtime_mode(self) -> Tuple[str, str]:
        with self._lock:
            target_ex = str(self.config.get("target_exchange") or "INDODAX").upper()
            return resolve_vps_runtime_mode(self.execution_mode, target_ex, self._adapters)

    def exchange_connection_status(self) -> Dict[str, Any]:
        with self._lock:
            return {
                ex: adapter.credentials_status()
                for ex, adapter in self._adapters.items()
            }

    def _meta_snapshot_dict(self) -> Dict[str, Any]:
        meta: Dict[str, Any] = {
            "bot_running": self.bot_running,
            "execution_mode": self.execution_mode,
            "wallets": self.wallets,
            "config": self.config,
            "stats": self.stats,
            "live_stats": self.live_stats,
            "cooldown_until_ms": self.cooldown_until_ms,
            "pending_fvg_orders": self.pending_fvg_orders,
        }
        if self.last_structural_4h is not None:
            meta["last_structural_4h"] = self.last_structural_4h
        if self.last_alarms:
            meta["last_alarms"] = self.last_alarms[-20:]
        return meta

    def _persist_meta_all(self) -> None:
        self._store.commit_atomic(meta_items=self._meta_snapshot_dict())

    def _build_pg_snapshot_locked(self) -> Tuple[Dict[str, Any], int]:
        self._pg_state_seq += 1
        open_cycles: List[Dict[str, Any]] = []
        open_cycle_modes: Dict[str, str] = {}
        for cid, cyc in sorted(self.cycles.items()):
            if cyc.closed:
                continue
            open_cycles.append(json.loads(VpsStateStore._serialize_cycle(cyc)))
            open_cycle_modes[cid] = _normalize_execution_mode(self.cycle_modes.get(cid, self.execution_mode))

        pending_orders = sorted(
            (copy.deepcopy(v) for v in self.pending_exchange_orders.values()),
            key=lambda o: str(o.get("client_order_id") or ""),
        )
        idem_records = sorted(
            self._store.list_idempotency_records(limit=500),
            key=lambda r: (int(r.get("created_at_ms") or 0), str(r.get("idempotency_key") or "")),
        )
        market_ctx_clean = copy.deepcopy(self.last_market_context)
        if isinstance(market_ctx_clean, dict):
            market_ctx_clean.pop("heartbeat_ms", None)
            market_ctx_clean.pop("candles", None)
            if isinstance(market_ctx_clean.get("pair_signals"), dict):
                cleaned_ps: Dict[str, Any] = {}
                for pk, pv in market_ctx_clean["pair_signals"].items():
                    if isinstance(pv, dict):
                        pv_clean = dict(pv)
                        pv_clean.pop("candles", None)
                        cleaned_ps[pk] = pv_clean
                market_ctx_clean["pair_signals"] = cleaned_ps

        snap = _sanitize_json_tree(
            {
                "schema_version": 1,
                "bot_running": bool(self.bot_running),
                "execution_mode": _normalize_execution_mode(self.execution_mode),
                "wallets": copy.deepcopy(self.wallets),
                "config": copy.deepcopy(self.config),
                "stats": copy.deepcopy(self.stats),
                "live_stats": copy.deepcopy(self.live_stats),
                "cooldown_until_ms": dict(self.cooldown_until_ms),
                "last_structural_4h": copy.deepcopy(self.last_structural_4h),
                "last_alarms": list(self.last_alarms[-20:]),
                "pending_fvg_orders": copy.deepcopy(self.pending_fvg_orders),
                "last_market_context": market_ctx_clean,
                "cycles": open_cycles,
                "cycle_modes": open_cycle_modes,
                "pending_exchange_orders": pending_orders,
                "closed_trades": list(self.closed_trades[:100]),
                "execution_logs": list(self.execution_logs[:100]),
                "idempotency_keys": idem_records,
            }
        )
        return canonicalize_state_payload(snap), self._pg_state_seq

    def _apply_pg_snapshot_locked(self, pg_snapshot: Dict[str, Any]) -> None:
        if "bot_running" in pg_snapshot:
            self.bot_running = bool(pg_snapshot["bot_running"])
        if "execution_mode" in pg_snapshot:
            self.execution_mode = _normalize_execution_mode(pg_snapshot["execution_mode"])
        if isinstance(pg_snapshot.get("wallets"), dict):
            self.wallets.update({k: float(v) for k, v in pg_snapshot["wallets"].items() if k in _ALLOWED_WALLET_KEYS})
        if isinstance(pg_snapshot.get("config"), dict):
            cfg = dict(pg_snapshot["config"])
            cfg["strategy"] = _normalize_strategy_id(cfg.get("strategy"))
            try:
                self.config = validate_and_normalize_bot_config(cfg, existing_config=self.config)
            except ValueError:
                self.config.update(cfg)
        if isinstance(pg_snapshot.get("stats"), dict):
            self.stats.update(pg_snapshot["stats"])
        if isinstance(pg_snapshot.get("live_stats"), dict):
            self.live_stats.update(pg_snapshot["live_stats"])
        if isinstance(pg_snapshot.get("cooldown_until_ms"), dict):
            self.cooldown_until_ms = {str(k): int(v) for k, v in pg_snapshot["cooldown_until_ms"].items()}
        if isinstance(pg_snapshot.get("last_structural_4h"), dict):
            self.last_structural_4h = pg_snapshot["last_structural_4h"]
        if isinstance(pg_snapshot.get("last_alarms"), list):
            self.last_alarms = [a for a in pg_snapshot["last_alarms"] if isinstance(a, dict)]
        if isinstance(pg_snapshot.get("pending_fvg_orders"), list):
            self.pending_fvg_orders = [o for o in pg_snapshot["pending_fvg_orders"] if isinstance(o, dict)]
        if isinstance(pg_snapshot.get("last_market_context"), dict):
            self.last_market_context = copy.deepcopy(pg_snapshot["last_market_context"])

        restored_cycles: Dict[str, TrancheRecoveryCycle] = {}
        restored_modes: Dict[str, str] = {}
        raw_modes = pg_snapshot.get("cycle_modes") if isinstance(pg_snapshot.get("cycle_modes"), dict) else {}
        for raw_cyc in pg_snapshot.get("cycles") or []:
            if not isinstance(raw_cyc, dict):
                continue
            try:
                cyc = VpsStateStore._deserialize_cycle(json.dumps(raw_cyc))
                if not cyc.closed:
                    restored_cycles[cyc.cycle_id] = cyc
                    restored_modes[cyc.cycle_id] = _normalize_execution_mode(raw_modes.get(cyc.cycle_id, self.execution_mode))
            except Exception:  # noqa: BLE001
                continue
        self.cycles = restored_cycles
        self.cycle_modes = restored_modes

        raw_pending = pg_snapshot.get("pending_exchange_orders") or []
        self.pending_exchange_orders = {
            str(o["client_order_id"]): dict(o)
            for o in raw_pending
            if isinstance(o, dict) and o.get("client_order_id")
        }
        self.closed_trades = [t for t in (pg_snapshot.get("closed_trades") or []) if isinstance(t, dict)][:100]
        self.execution_logs = [l for l in (pg_snapshot.get("execution_logs") or []) if isinstance(l, dict)][:100]
        idem_records = [r for r in (pg_snapshot.get("idempotency_keys") or []) if isinstance(r, dict)]

        self._store.hydrate_from_snapshot(
            meta_items=self._meta_snapshot_dict(),
            cycles=list(self.cycles.values()),
            cycle_modes=self.cycle_modes,
            pending_orders=list(self.pending_exchange_orders.values()),
            closed_trades=self.closed_trades,
            execution_logs=self.execution_logs,
            idempotency_records=idem_records,
        )
        snap, seq = self._build_pg_snapshot_locked()
        self._pg_store.mark_synced(snap, seq=seq)
        self._pg_sync_failed = False

    def _ensure_leader_lease_and_reload(self) -> Tuple[bool, int, bool]:
        """
        Acquires or renews the 30s leader lease outside `self._lock`.
        If this instance newly became leader (or another leader intervened),
        reloads authoritative state from Neon before acting.
        Returns `(is_leader, fencing_token, pg_failed)`.
        """
        if not self._pg_store.is_enabled:
            self._is_leader = True
            return True, 1, False
        lease_ok, tok = self._pg_store.acquire_leader_lease(self._lease_key, self._lease_owner_id)
        if not lease_ok or int(tok) <= 0:
            self._is_leader = False
            return False, 0, False
        tok_int = int(tok)
        became_leader = (not self._is_leader) or (
            self._last_lease_token is not None and tok_int > self._last_lease_token + 1
        )
        if became_leader:
            res = self._pg_store.load_state_result(max_retries=1, base_delay=0.0)
            if res.status == "ERROR":
                self._pg_sync_failed = True
                return False, 0, True
            if res.status == "OK" and isinstance(res.payload, dict) and res.payload:
                with self._lock:
                    self._apply_pg_snapshot_locked(res.payload)
                    if self._stop_latch:
                        self.bot_running = False
        self._is_leader = True
        self._last_lease_token = tok_int
        return True, tok_int, False

    def _require_live_leader_before_mutation(self, target_mode: Optional[str] = None) -> Optional[int]:
        eff_mode = _normalize_execution_mode(target_mode or self.execution_mode)
        if eff_mode != "live_spot" or not self._pg_store.is_enabled:
            return None
        is_leader, tok, _pg_failed = self._ensure_leader_lease_and_reload()
        if not is_leader or int(tok) <= 0:
            raise NotLeaderError("Instance ini bukan leader aktif pada mode live (HTTP 409).")
        return int(tok)

    def _is_pg_write_blocked(self) -> bool:
        return getattr(self._pg_store, "is_write_blocked", False) is True

    def _sync_pg_if_changed(self) -> bool:
        if not self._pg_store.is_enabled:
            return False
        with self._lock:
            is_live = self.execution_mode == "live_spot"
            snap, seq = self._build_pg_snapshot_locked()
        if not is_live:
            saved = self._pg_store.save_state_if_changed(snap, seq=seq)
            blocked = self._is_pg_write_blocked()
            if not saved and blocked:
                self._pg_sync_failed = True
                logging.getLogger(__name__).warning("PostgreSQL state sync blocked; new orders paused until retry succeeds.")
            elif saved or not blocked:
                self._pg_sync_failed = False
            return saved

        is_leader, tok, pg_failed = self._ensure_leader_lease_and_reload()
        if not is_leader or int(tok) <= 0:
            if pg_failed:
                self._pg_sync_failed = True
            return False
        with self._lock:
            snap, seq = self._build_pg_snapshot_locked()
        blocked_before = self._is_pg_write_blocked() or self._pg_sync_failed
        if not blocked_before:
            digest = compute_state_digest(snap)
            last_digest = getattr(self._pg_store, "_last_saved_digest", None)
            last_seq = getattr(self._pg_store, "_last_seq_written", -1)
            if (
                isinstance(last_digest, str)
                and last_digest == digest
                and (not isinstance(last_seq, int) or seq >= last_seq)
            ):
                return False
        saved = self._pg_store.save_state_with_fencing_token(
            snap,
            self._lease_key,
            self._lease_owner_id,
            int(tok),
            seq=seq,
        )
        blocked = self._is_pg_write_blocked()
        if not saved and blocked:
            self._pg_sync_failed = True
            logging.getLogger(__name__).warning("PostgreSQL fenced live state sync failed; new orders paused until retry succeeds.")
        elif saved or not blocked:
            self._pg_sync_failed = False
        return saved

    def _active_stats_dict(self, cycle_mode: Optional[str] = None) -> Dict[str, Any]:
        mode = _normalize_execution_mode(cycle_mode or self.execution_mode)
        return self.live_stats if mode == "live_spot" else self.stats

    def _build_log_entry(
        self,
        exchange: str,
        pair: str,
        action: str,
        detail_id: str,
        price: float,
        status: str,
        fee_amount: float = 0.0,
        tax_amount: float = 0.0,
        is_live_order: Optional[bool] = None,
    ) -> Dict[str, Any]:
        live_flag = (self.execution_mode == "live_spot") if is_live_order is None else bool(is_live_order)
        return _sanitize_json_tree(
            {
                "id": f"vps-log-{time.time_ns()}",
                "timestamp": time.strftime("%H:%M:%S UTC", time.gmtime()),
                "exchange": exchange.upper(),
                "pair": pair.upper(),
                "action": action,
                "detail_id": redact_secrets(str(detail_id or "")),
                "fee_amount": round(float(fee_amount), 6),
                "tax_amount": round(float(tax_amount), 6),
                "price": round(float(price), 6),
                "status": status,
                "is_live_order": live_flag,
            }
        )

    def _record_log(
        self,
        exchange: str,
        pair: str,
        action: str,
        detail_id: str,
        price: float,
        status: str,
        fee_amount: float = 0.0,
        tax_amount: float = 0.0,
    ) -> None:
        entry = _sanitize_json_tree(
            {
                "id": f"vps-log-{time.time_ns()}",
                "timestamp": time.strftime("%H:%M:%S UTC", time.gmtime()),
                "exchange": exchange.upper(),
                "pair": pair.upper(),
                "action": action,
                "detail_id": detail_id,
                "fee_amount": round(fee_amount, 6),
                "tax_amount": round(tax_amount, 6),
                "price": round(price, 6),
                "status": status,
                "is_live_order": self.execution_mode == "live_spot",
            }
        )
        self.execution_logs = ([entry] + self.execution_logs)[:60]
        self._store.append_execution_log(entry)

    def open_cycle_tranche1_atomic(
        self,
        cycle_id: str,
        exchange: str,
        pair: str,
        total_allocated_pair_capital: float,
        fill_price: float,
        indodax_fee_mode: str = "STANDARD_PPN_PPH",
        reason: str = "Sniper Entry Tranche 1",
        now_ms: Optional[int] = None,
        idempotency_key: Optional[str] = None,
        market_regime: Optional[str] = None,
        structural_4h_classification: Optional[str] = None,
        has_15m_60m_bullish_reversal: bool = False,
        delete_pending_id: Optional[str] = None,
        skip_wallet_check: bool = False,
        actual_coin_qty: Optional[float] = None,
        actual_fee_base: Optional[float] = None,
        actual_fee_quote: Optional[float] = None,
        allow_bearish_spot_reversal_entry: bool = False,
        spot_reversal_confirmation: Optional[Dict[str, Any]] = None,
    ) -> Tuple[Optional[TrancheRecoveryCycle], str]:
        """
        [FIX: AUDIT-4] Opens Tranche 1 atomically in SQLite with Safe_Max_Pairs & cooldown governor,
        Market Regime Safety Lock (BEARISH_CORRECTION / 4H Bull Trap guard),
        and idempotent recovery protection (zero duplicate Tranche 1 orders on crash/restart).
        """
        ex = exchange.strip().upper()
        pr = pair.strip().upper()
        idem_key = idempotency_key or f"{cycle_id}:T1"
        try:
            with self._lock:
                if cycle_id in self.cycles and not self.cycles[cycle_id].closed:
                    if delete_pending_id:
                        self._remove_pending_order_locked(delete_pending_id)
                    return self.cycles[cycle_id], "IDEMPOTENT_EXISTING_CYCLE"
                if self._store.has_idempotency_key(idem_key):
                    if delete_pending_id:
                        self._remove_pending_order_locked(delete_pending_id)
                    existing = next(
                        (c for c in self.cycles.values() if not c.closed and c.exchange == ex and c.pair == pr),
                        None,
                    )
                    return existing, "IDEMPOTENT_ORDER_ALREADY_EXECUTED"

                effective_regime = market_regime or self.last_market_context.get("market_regime")
                effective_4h = structural_4h_classification or (
                    self.last_structural_4h.get("classification") if isinstance(self.last_structural_4h, dict) else None
                )
                regime_allowed, regime_reason = evaluate_market_regime_entry_gate(
                    market_regime=effective_regime,
                    structural_4h_classification=effective_4h,
                    has_15m_60m_bullish_reversal=has_15m_60m_bullish_reversal,
                    allow_bearish_spot_reversal_entry=allow_bearish_spot_reversal_entry,
                    spot_reversal_confirmation=spot_reversal_confirmation,
                )
                if not regime_allowed:
                    self._record_log(ex, pr, "REGIME_SAFETY_LOCK", regime_reason, fill_price, "SKIPPED")
                    return None, regime_reason

                exp_gate = _EXPOSURE_GOVERNOR.evaluate_entry_exposure(
                    exchange=ex,
                    pair=pr,
                    open_cycles=list(self.cycles.values()),
                    cooldown_until_ms_by_pair=self.cooldown_until_ms,
                    now_ms=now_ms,
                )
                if not exp_gate.allowed:
                    self._record_log(ex, pr, "EXPOSURE_GOVERNOR_BLOCK", exp_gate.reason, fill_price, "SKIPPED")
                    return None, exp_gate.reason

                effective_fee_mode = (
                    "INDODAX_USDT"
                    if ex == "INDODAX" and pr.endswith("/USDT")
                    else (indodax_fee_mode if ex == "INDODAX" else "STANDARD_PPN_PPH")
                )
                cycle = _PROFIT_GUARD.create_cycle_with_tranche1(
                    cycle_id=cycle_id,
                    exchange=ex,
                    pair=pr,
                    total_allocated_pair_capital=total_allocated_pair_capital,
                    fill_price=fill_price,
                    indodax_fee_mode=effective_fee_mode,
                    reason=reason,
                    now_ms=now_ms,
                    client_order_id=idem_key,
                    actual_coin_qty=Decimal(str(actual_coin_qty)) if actual_coin_qty is not None else None,
                    actual_fee_base=Decimal(str(actual_fee_base)) if actual_fee_base is not None else None,
                    actual_fee_quote=Decimal(str(actual_fee_quote)) if actual_fee_quote is not None else None,
                )
                t1 = cycle.tranches[0]
                wallet_key = "idr_available" if cycle.quote_currency == "IDR" else "usdt_available"
                fee_key = "total_fees_taxes_idr" if cycle.quote_currency == "IDR" else "total_fees_taxes_usdt"
                wallet_bal_d = _d(self.wallets.get(wallet_key, 0.0))
                if not skip_wallet_check and wallet_bal_d < t1.gross_capital_quote:
                    return None, f"Saldo {cycle.quote_currency} tidak cukup untuk Tranche 1."

                cycle_mode = _normalize_execution_mode(self.execution_mode)
                target_stats = self._active_stats_dict(cycle_mode)
                # Stage the mutation, publish only after commit_atomic succeeds.
                prev_wallet = float(wallet_bal_d)
                prev_fee = float(_d(target_stats.get(fee_key, 0.0)))
                prev_cycle = self.cycles.get(cycle.cycle_id)
                prev_cycle_mode = self.cycle_modes.get(cycle.cycle_id)
                prev_pending = self.pending_exchange_orders.get(delete_pending_id) if delete_pending_id else None
                self.wallets[wallet_key] = float(max(_d("0"), wallet_bal_d - t1.gross_capital_quote))
                target_stats[fee_key] = float(
                    _d(target_stats.get(fee_key, 0.0)) + t1.entry_fee_quote + t1.entry_tax_quote
                )
                self.cycles[cycle.cycle_id] = cycle
                self.cycle_modes[cycle.cycle_id] = cycle_mode
                if delete_pending_id:
                    self.pending_exchange_orders.pop(delete_pending_id, None)
                log_entry = self._build_log_entry(
                    ex,
                    pr,
                    "TRANCHE_1_OPENED",
                    f"Tranche 1/4 dibuka @ {float(fill_price):,.2f} · Qty {float(t1.coin_qty):.8f}",
                    fill_price,
                    "SUCCESS",
                    fee_amount=float(t1.entry_fee_quote),
                    tax_amount=float(t1.entry_tax_quote),
                    is_live_order=(cycle_mode == "live_spot"),
                )
                self.execution_logs = ([log_entry] + self.execution_logs)[:60]
                try:
                    self._store.commit_atomic(
                        cycle=cycle,
                        execution_mode=cycle_mode,
                        idempotency=(idem_key, cycle.cycle_id, ex, pr, "BUY", 1),
                        meta_items=self._meta_snapshot_dict(),
                        execution_log=log_entry,
                        delete_pending_id=delete_pending_id,
                    )
                except BaseException:
                    # SQLite rolled back: restore the in-memory view to match disk.
                    self.wallets[wallet_key] = prev_wallet
                    target_stats[fee_key] = prev_fee
                    if prev_cycle is None:
                        self.cycles.pop(cycle.cycle_id, None)
                    else:
                        self.cycles[cycle.cycle_id] = prev_cycle
                    if prev_cycle_mode is None:
                        self.cycle_modes.pop(cycle.cycle_id, None)
                    else:
                        self.cycle_modes[cycle.cycle_id] = prev_cycle_mode
                    if delete_pending_id and prev_pending is not None:
                        self.pending_exchange_orders[delete_pending_id] = prev_pending
                    self.execution_logs = [l for l in self.execution_logs if l is not log_entry]
                    raise
                return cycle, "OK"
        finally:
            self._sync_pg_if_changed()

    def deploy_safety_order_atomic(
        self,
        cycle_id: str,
        fill_price: float,
        reason: str = "Smart Recovery Safety Order",
        now_ms: Optional[int] = None,
        idempotency_key: Optional[str] = None,
        delete_pending_id: Optional[str] = None,
        skip_wallet_check: bool = False,
        actual_coin_qty: Optional[float] = None,
        actual_fee_base: Optional[float] = None,
        actual_fee_quote: Optional[float] = None,
    ) -> Tuple[Optional[TrancheFill], str]:
        try:
            with self._lock:
                cycle = self.cycles.get(cycle_id)
                if cycle is None or cycle.closed:
                    return None, "Siklus tidak ditemukan atau sudah tertutup."
                next_num = cycle.active_tranches + 1
                idem_key = idempotency_key or f"{cycle_id}:T{next_num}"
                if self._store.has_idempotency_key(idem_key) or cycle.has_tranche_or_order(next_num, idem_key):
                    if delete_pending_id:
                        self._remove_pending_order_locked(delete_pending_id)
                    existing = next((t for t in cycle.tranches if t.tranche_number == next_num), None)
                    return existing, "IDEMPOTENT_SAFETY_ORDER_ALREADY_EXECUTED"

                # Execute on a clone first so wallet failure leaves live cycle completely untouched.
                staged_cycle = copy.deepcopy(cycle)
                fill = _PROFIT_GUARD.execute_safety_order(
                    cycle=staged_cycle,
                    fill_price=fill_price,
                    reason=reason,
                    now_ms=now_ms,
                    client_order_id=idem_key,
                    actual_coin_qty=Decimal(str(actual_coin_qty)) if actual_coin_qty is not None else None,
                    actual_fee_base=Decimal(str(actual_fee_base)) if actual_fee_base is not None else None,
                    actual_fee_quote=Decimal(str(actual_fee_quote)) if actual_fee_quote is not None else None,
                )
                wallet_key = "idr_available" if staged_cycle.quote_currency == "IDR" else "usdt_available"
                fee_key = "total_fees_taxes_idr" if staged_cycle.quote_currency == "IDR" else "total_fees_taxes_usdt"
                wallet_bal_d = _d(self.wallets.get(wallet_key, 0.0))
                if not skip_wallet_check and wallet_bal_d < fill.gross_capital_quote:
                    return None, f"Saldo {staged_cycle.quote_currency} tidak cukup untuk Safety Order Tranche {fill.tranche_number}/4."

                cycle_mode = self.cycle_modes.get(cycle_id, self.execution_mode)
                target_stats = self._active_stats_dict(cycle_mode)
                new_wallet_bal = float(max(_d("0"), wallet_bal_d - fill.gross_capital_quote))
                new_fee_total = float(
                    _d(target_stats.get(fee_key, 0.0)) + fill.entry_fee_quote + fill.entry_tax_quote
                )
                log_entry = self._build_log_entry(
                    staged_cycle.exchange,
                    staged_cycle.pair,
                    f"SAFETY_ORDER_TRANCHE_{fill.tranche_number}_4",
                    f"DCA +{fill.allocation_pct}% @ {float(fill_price):,.2f} · Avg Entry baru {staged_cycle.weighted_avg_entry_price:,.2f}",
                    fill_price,
                    "SUCCESS",
                    fee_amount=float(fill.entry_fee_quote),
                    tax_amount=float(fill.entry_tax_quote),
                    is_live_order=(cycle_mode == "live_spot"),
                )
                next_meta = self._meta_snapshot_dict()
                next_meta["wallets"] = dict(self.wallets, **{wallet_key: new_wallet_bal})
                if cycle_mode == "live_spot":
                    next_meta["live_stats"] = dict(self.live_stats, **{fee_key: new_fee_total})
                else:
                    next_meta["stats"] = dict(self.stats, **{fee_key: new_fee_total})
                self._store.commit_atomic(
                    cycle=staged_cycle,
                    execution_mode=cycle_mode,
                    idempotency=(idem_key, staged_cycle.cycle_id, staged_cycle.exchange, staged_cycle.pair, "BUY", next_num),
                    meta_items=next_meta,
                    execution_log=log_entry,
                    delete_pending_id=delete_pending_id,
                )
                cycle.__dict__.update(staged_cycle.__dict__)
                self.wallets[wallet_key] = new_wallet_bal
                target_stats[fee_key] = new_fee_total
                if delete_pending_id:
                    self.pending_exchange_orders.pop(delete_pending_id, None)
                self.execution_logs = ([log_entry] + self.execution_logs)[:60]
                return fill, "OK"
        finally:
            self._sync_pg_if_changed()

    def close_position_atomic(
        self,
        cycle_id: str,
        best_bid_price: float,
        trigger_reason: str = "MANUAL_OVERRIDE",
        now_ms: Optional[int] = None,
    ) -> SellGateDecision:
        """
        [K4] Public backend close-position entry point.
        Explicitly refuses `live_spot` cycles unless ENABLE_LIVE_VPS_EXECUTION=true and
        exchange credentials are configured; in live_full mode, verifies authoritative ticker
        and dispatches a Spot SELL order outside the lock after NO_LOSS_SELL passes.
        """
        with self._lock:
            cycle = self.cycles.get(cycle_id)
            if cycle is None:
                raise KeyError(f"Cycle {cycle_id} not found")
            cycle_mode = self.cycle_modes.get(cycle_id, self.execution_mode)
            if cycle_mode != "live_spot":
                return self.process_tick_or_attempt_sell_atomic(
                    cycle_id=cycle_id,
                    best_bid_price=best_bid_price,
                    force_exit_requested=True,
                    trigger_reason=trigger_reason,
                    now_ms=now_ms,
                )
            vps_mode, vps_reason = resolve_vps_runtime_mode("live_spot", cycle.exchange, self._adapters)
            if vps_mode != "live_full":
                raise LiveSpotCloseForbidden(
                    f"Penutupan posisi live_spot di backend ditolak: {vps_reason}"
                )
            adapter = self._adapters.get(cycle.exchange.upper())
            if adapter is None:
                raise LiveSpotCloseForbidden(f"Adaptor bursa {cycle.exchange} tidak tersedia.")
            staged_check = copy.deepcopy(cycle)
            pair_name = cycle.pair

        self._require_live_leader_before_mutation("live_spot")

        # Live Spot close: fetch authoritative bid outside lock, enforce NO_LOSS_SELL, dispatch LIMIT IOC at min exit floor.
        eff_bid = float(best_bid_price)
        try:
            ticker = adapter.fetch_ticker(pair_name)
            if ticker.bid > 0:
                eff_bid = ticker.bid
            elif ticker.last > 0:
                eff_bid = ticker.last
            else:
                raise LiveSpotCloseForbidden(f"Harga bid live {pair_name} tidak tersedia (<= 0).")
        except ExchangeAdapterError as exc:
            raise LiveSpotCloseForbidden(f"Gagal verifikasi harga bid live {pair_name}: {redact_secrets(str(exc))}") from exc

        pre_gate = _PROFIT_GUARD.evaluate_sell_gate(staged_check, eff_bid, trigger_reason=trigger_reason)
        if not pre_gate.allowed:
            self._update_cycle_monitoring_atomic(cycle_id, eff_bid, eff_bid, pre_gate)
            return pre_gate

        with self._lock:
            cur_cyc = self.cycles.get(cycle_id)
            if cur_cyc is None or cur_cyc.closed or self._has_pending_order(cur_cyc.exchange, cur_cyc.pair, "SELL"):
                return pre_gate
            staged_check = copy.deepcopy(cur_cyc)
            sell_cid = self._next_sell_client_order_id_locked(cycle_id, staged_check.active_tranches)
            prec = _PROFIT_GUARD.precision_spec_for(staged_check.exchange, staged_check.pair)
            _, _, min_exit_d = _PROFIT_GUARD.compute_exact_bep_and_min_exit_decimal(staged_check, precision_spec=prec)
            min_sell_px = float(min_exit_d)
            sell_qty = float(prec.quantize_qty_down(staged_check.total_coin_qty_dec))
        if sell_qty <= 0.0 or min_sell_px <= 0.0:
            return pre_gate

        sell_submitting = {
            "client_order_id": sell_cid,
            "cycle_id": cycle_id,
            "exchange": staged_check.exchange,
            "pair": pair_name,
            "side": "SELL",
            "order_type": "LIMIT",
            "tranche_number": staged_check.active_tranches,
            "price": min_sell_px,
            "quantity": sell_qty,
            "allocated_capital_quote": 0.0,
            "status": "SUBMITTING",
            "exchange_order_id": "",
            "execution_mode": "live_spot",
            "reason": trigger_reason,
            "payload": {"trigger_reason": trigger_reason, "time_in_force": "IOC"},
            "created_at_ms": int(now_ms if now_ms is not None else time.time() * 1000),
        }
        res, _pg_failed = self.execute_order(
            adapter=adapter,
            pending_order=sell_submitting,
            post_only=False,
            price=min_sell_px,
            time_in_force="IOC",
        )
        if res is None:
            return pre_gate
        filled_sell_qty = float(res.filled_qty or 0.0)
        if res.status == "FILLED":
            fill_px = res.avg_fill_price if res.avg_fill_price > 0 else min_sell_px
            if 0.0 < filled_sell_qty < sell_qty - 1e-12:
                self._book_partial_sell_fill_atomic(
                    cycle_id=cycle_id,
                    filled_qty=filled_sell_qty,
                    fill_price=fill_px,
                    trigger_reason=trigger_reason,
                    now_ms=int(now_ms if now_ms is not None else time.time() * 1000),
                    idempotency=(sell_cid, cycle_id, staged_check.exchange, pair_name, "SELL", staged_check.active_tranches),
                    delete_pending_id=sell_cid,
                    fee_base=float(res.fee_base or 0.0),
                    fee_quote=float(res.fee_quote or 0.0),
                )
                return pre_gate
            return self.process_tick_or_attempt_sell_atomic(
                cycle_id=cycle_id,
                best_bid_price=fill_px,
                force_exit_requested=True,
                trigger_reason=trigger_reason,
                now_ms=now_ms,
                idempotency=(sell_cid, cycle_id, staged_check.exchange, pair_name, "SELL", staged_check.active_tranches),
                delete_pending_id=sell_cid,
            )
        if res.status in ("NEW", "PARTIALLY_FILLED", "AMBIGUOUS"):
            pending_rec = dict(
                sell_submitting,
                order_type=res.order_type,
                status=res.status,
                exchange_order_id=res.order_id,
                time_in_force="IOC",
            )
            if filled_sell_qty > 0.0:
                pending_rec["filled_qty"] = filled_sell_qty
            self._record_pending_order_atomic(pending_rec)
        elif res.status in ("CANCELED", "EXPIRED", "REJECTED") and filled_sell_qty > 0.0:
            fill_px = res.avg_fill_price if res.avg_fill_price > 0 else min_sell_px
            self._book_partial_sell_fill_atomic(
                cycle_id=cycle_id,
                filled_qty=filled_sell_qty,
                fill_price=fill_px,
                trigger_reason=trigger_reason,
                now_ms=int(now_ms if now_ms is not None else time.time() * 1000),
                idempotency=(sell_cid, cycle_id, staged_check.exchange, pair_name, "SELL", staged_check.active_tranches),
                delete_pending_id=sell_cid,
                fee_base=float(res.fee_base or 0.0),
                fee_quote=float(res.fee_quote or 0.0),
            )
        elif filled_sell_qty > 0.0:
            self._record_pending_order_atomic(
                dict(
                    sell_submitting,
                    order_type=res.order_type,
                    status="PARTIALLY_FILLED",
                    exchange_order_id=res.order_id,
                    filled_qty=filled_sell_qty,
                    time_in_force="IOC",
                )
            )
        else:
            with self._lock:
                log_e = self._build_log_entry(
                    staged_check.exchange,
                    pair_name,
                    "LIVE_SELL_REJECTED",
                    redact_secrets(res.message or res.outcome),
                    min_sell_px,
                    "WARNING",
                    is_live_order=True,
                )
                self._remove_pending_order_locked(sell_cid, log_entry=log_e)
            self._sync_pg_if_changed()
        return pre_gate

    def process_tick_or_attempt_sell_atomic(
        self,
        cycle_id: str,
        best_bid_price: float,
        force_exit_requested: bool = False,
        trigger_reason: str = "PROFIT_FLOOR_EXIT",
        now_ms: Optional[int] = None,
        idempotency: Optional[Tuple[str, str, str, str, str, int]] = None,
        delete_pending_id: Optional[str] = None,
    ) -> SellGateDecision:
        """[FIX: AUDIT-2 / AUDIT-4 / T4] Evaluates tick or forced exit on a staged copy and commits before publishing."""
        with self._lock:
            cycle = self.cycles.get(cycle_id)
            if cycle is None:
                raise KeyError(f"Cycle {cycle_id} not found")
            cycle_mode = self.cycle_modes.get(cycle_id, self.execution_mode)
            is_live = cycle_mode == "live_spot"

            # [T4] Mutate a deep copy first; publish to memory only after SQLite commit succeeds.
            staged_cycle = copy.deepcopy(cycle)
            if force_exit_requested:
                decision = _PROFIT_GUARD.attempt_forced_exit(staged_cycle, best_bid_price, trigger_reason=trigger_reason)
            else:
                decision = _PROFIT_GUARD.process_market_tick(
                    staged_cycle,
                    best_bid_price,
                    force_exit_requested=False,
                    trigger_reason=trigger_reason,
                    configured_trailing_pullback_pct=self.config.get("trailing_pullback_percent"),
                )

            next_wallets = dict(self.wallets)
            next_stats = dict(self.stats)
            next_live_stats = dict(self.live_stats)
            staged_target_stats = next_live_stats if is_live else next_stats
            next_cooldown = dict(self.cooldown_until_ms)
            next_closed_trades = list(self.closed_trades)
            next_execution_logs = list(self.execution_logs)

            closed_record: Optional[Dict[str, Any]] = None
            log_entry: Optional[Dict[str, Any]] = None

            if decision.allowed and staged_cycle.closed:
                wallet_key = "idr_available" if staged_cycle.quote_currency == "IDR" else "usdt_available"
                pnl_key = "realized_net_pnl_idr" if staged_cycle.quote_currency == "IDR" else "realized_net_pnl_usdt"
                fee_key = "total_fees_taxes_idr" if staged_cycle.quote_currency == "IDR" else "total_fees_taxes_usdt"
                next_wallets[wallet_key] = float(
                    _d(next_wallets.get(wallet_key, 0.0)) + _d(decision.estimated_net_proceeds_quote)
                )
                staged_target_stats[pnl_key] = float(
                    _d(staged_target_stats.get(pnl_key, 0.0)) + _d(decision.projected_net_pnl_quote)
                )
                staged_target_stats[fee_key] = float(
                    _d(staged_target_stats.get(fee_key, 0.0))
                    + _d(decision.estimated_exit_fee_quote)
                    + _d(decision.estimated_exit_tax_quote)
                )
                staged_target_stats["total_trades_closed"] = int(staged_target_stats.get("total_trades_closed", 0)) + 1
                if decision.projected_net_pnl_quote > 0:
                    staged_target_stats["total_wins"] = int(staged_target_stats.get("total_wins", 0)) + 1

                ts_ms = int(now_ms if now_ms is not None else time.time() * 1000)
                cooldown_sec = (
                    _EXPOSURE_GOVERNOR.post_exit_cooldown_sec
                    if decision.projected_net_pnl_quote >= 0
                    else _EXPOSURE_GOVERNOR.aggressive_cooldown_sec
                )
                next_cooldown[f"{staged_cycle.exchange}|{staged_cycle.pair}"] = ts_ms + int(cooldown_sec * 1000)

                closed_record = _sanitize_json_tree(
                    {
                        "id": f"vps-trade-{staged_cycle.cycle_id}",
                        "exchange": staged_cycle.exchange,
                        "pair": staged_cycle.pair,
                        "strategy": self.config.get("strategy", "momentum_impulse"),
                        "entry_price": decision.avg_entry_price,
                        "exit_price": decision.best_bid_price,
                        "coin_qty": staged_cycle.total_coin_qty,
                        "capital_allocated": decision.total_invested_capital_quote,
                        "gross_proceeds": decision.estimated_gross_proceeds_quote,
                        "entry_fee_tax": staged_cycle.total_entry_fees_taxes_quote,
                        "exit_fee_tax": decision.estimated_exit_fee_quote + decision.estimated_exit_tax_quote,
                        "total_fee_tax": staged_cycle.total_entry_fees_taxes_quote + decision.estimated_exit_fee_quote + decision.estimated_exit_tax_quote,
                        "gross_pnl_value": decision.estimated_gross_proceeds_quote - (decision.total_invested_capital_quote - staged_cycle.total_entry_fees_taxes_quote),
                        "net_pnl_value": decision.projected_net_pnl_quote,
                        "net_pnl_pct": round(decision.projected_net_pnl_pct, 4),
                        "exit_reason": decision.action_code,
                        "opened_at_label": "VPS Spot Cycle",
                        "closed_at_label": time.strftime("%H:%M:%S UTC", time.gmtime(ts_ms / 1000.0)),
                        "closed_at_millis": ts_ms,
                        "is_live_order": is_live,
                        "quote_currency": staged_cycle.quote_currency,
                        "order_id": staged_cycle.cycle_id,
                    }
                )
                next_closed_trades = ([closed_record] + next_closed_trades)[:100]
                log_entry = self._build_log_entry(
                    staged_cycle.exchange,
                    staged_cycle.pair,
                    decision.action_code,
                    decision.reason,
                    decision.best_bid_price,
                    "CLOSED",
                    fee_amount=decision.estimated_exit_fee_quote,
                    tax_amount=decision.estimated_exit_tax_quote,
                    is_live_order=is_live,
                )
                next_execution_logs = ([log_entry] + next_execution_logs)[:60]
            elif decision.action_code == "SELL_BLOCKED_BELOW_NET_BEP":
                log_entry = self._build_log_entry(
                    staged_cycle.exchange,
                    staged_cycle.pair,
                    "SELL_BLOCKED_BELOW_NET_BEP",
                    decision.reason,
                    decision.best_bid_price,
                    "WARNING",
                    is_live_order=is_live,
                )
                next_execution_logs = ([log_entry] + next_execution_logs)[:60]

            next_meta = self._meta_snapshot_dict()
            next_meta["wallets"] = next_wallets
            next_meta["stats"] = next_stats
            next_meta["live_stats"] = next_live_stats
            next_meta["cooldown_until_ms"] = next_cooldown

            prev_pending = self.pending_exchange_orders.get(delete_pending_id) if delete_pending_id else None
            self._store.commit_atomic(
                cycle=staged_cycle,
                execution_mode=cycle_mode,
                idempotency=idempotency,
                meta_items=next_meta,
                closed_trade=closed_record,
                execution_log=log_entry,
                delete_pending_id=delete_pending_id,
            )

            # Publish staged state to memory only after durable commit succeeded.
            cycle.__dict__.update(staged_cycle.__dict__)
            self.wallets = next_wallets
            self.stats = next_stats
            self.live_stats = next_live_stats
            self.cooldown_until_ms = next_cooldown
            self.closed_trades = next_closed_trades
            self.execution_logs = next_execution_logs
            if delete_pending_id:
                self.pending_exchange_orders.pop(delete_pending_id, None)
        self._sync_pg_if_changed()
        return decision

    def record_heartbeat_error(self, exc: BaseException) -> None:
        safe_err = redact_secrets(f"{type(exc).__name__}: {exc}")
        with self._lock:
            self.heartbeat_error_count += 1
            self.last_heartbeat_error = safe_err
        logging.getLogger(__name__).error("VPS heartbeat tick failed: %s", safe_err)

    def _remove_pending_order_locked(self, client_order_id: str, log_entry: Optional[Dict[str, Any]] = None) -> None:
        self._store.commit_atomic(
            execution_log=log_entry,
            delete_pending_id=client_order_id,
        )
        self.pending_exchange_orders.pop(client_order_id, None)
        if log_entry is not None:
            self.execution_logs = ([log_entry] + self.execution_logs)[:60]

    def manually_resolve_pending_order_atomic(
        self,
        client_order_id: str,
        reason: str = "",
        now_ms: Optional[int] = None,
    ) -> Tuple[bool, str]:
        """
        Manually resolves a stuck/AMBIGUOUS/RECONCILE_FAILED pending order after operator confirmation.
        Matches Android PendingOrderReconciler.resolvePendingManually audit log semantics.
        """
        cid = str(client_order_id or "").strip()
        if not cid:
            return False, "client_order_id wajib diisi."
        raw_reason = str(reason or "").strip() or "Diselesaikan manual oleh pengguna setelah verifikasi di bursa."
        safe_reason = redact_secrets(raw_reason)
        self._require_live_leader_before_mutation()
        with self._lock:
            pending = self.pending_exchange_orders.get(cid)
            if pending is None:
                return False, f"Pending order {cid} tidak ditemukan."
            ex = str(pending.get("exchange") or "INDODAX").upper()
            pr = str(pending.get("pair") or "BTC/IDR").upper()
            side = str(pending.get("side") or "").upper()
            status_val = str(pending.get("status") or "PENDING")
            px = float(pending.get("price") or 0.0)
            audit_log = self._build_log_entry(
                ex,
                pr,
                "PENYELESAIAN_PENDING_MANUAL",
                f"{cid} ({side} {pr}, status={status_val}): {safe_reason}",
                px if px > 0 else 0.0,
                "WARNING",
                is_live_order=True,
            )
            self._remove_pending_order_locked(cid, log_entry=audit_log)
        self._sync_pg_if_changed()
        return True, f"Pending order {cid} diselesaikan manual: {safe_reason}"

    def _next_sell_client_order_id_locked(self, cycle_id: str, active_tranches: int) -> str:
        base_cid = f"{cycle_id}:SELL:{active_tranches}"
        if not self._store.has_idempotency_key(base_cid) and base_cid not in self.pending_exchange_orders:
            return base_cid
        attempt = 2
        while attempt < 1000:
            cand = f"{base_cid}:{attempt}"
            if not self._store.has_idempotency_key(cand) and cand not in self.pending_exchange_orders:
                return cand
            attempt += 1
        return f"{base_cid}:{time.time_ns()}"

    def _record_pending_order_atomic(self, order: Dict[str, Any], log_entry: Optional[Dict[str, Any]] = None) -> None:
        with self._lock:
            clean = dict(order)
            clean["reason"] = redact_secrets(str(clean.get("reason") or ""))
            self._store.commit_atomic(
                execution_mode=_normalize_execution_mode(clean.get("execution_mode") or self.execution_mode),
                execution_log=log_entry,
                upsert_pending=clean,
            )
            self.pending_exchange_orders[str(clean["client_order_id"])] = clean
            if log_entry is not None:
                self.execution_logs = ([log_entry] + self.execution_logs)[:60]
        self._sync_pg_if_changed()

    def _book_partial_sell_fill_atomic(
        self,
        cycle_id: str,
        filled_qty: float,
        fill_price: float,
        trigger_reason: str,
        now_ms: int,
        idempotency: Optional[Tuple[str, str, str, str, str, int]] = None,
        delete_pending_id: Optional[str] = None,
        fee_base: float = 0.0,
        fee_quote: float = 0.0,
    ) -> Optional[SellGateDecision]:
        """Books a partial SELL fill idempotently (qty, PnL, fee once) before removing pending order."""
        with self._lock:
            idem_key = idempotency[0] if idempotency is not None else ""
            if idem_key and self._store.has_idempotency_key(idem_key):
                if delete_pending_id and delete_pending_id in self.pending_exchange_orders:
                    self._remove_pending_order_locked(delete_pending_id)
                return None
            cycle = self.cycles.get(cycle_id)
            if cycle is None or cycle.closed:
                if delete_pending_id:
                    self._remove_pending_order_locked(delete_pending_id)
                return None
            cycle_mode = self.cycle_modes.get(cycle_id, self.execution_mode)
            is_live = cycle_mode == "live_spot"
            orig_qty_d = cycle.total_coin_qty_dec
            sold_qty_d = _d(filled_qty)
            if sold_qty_d <= Decimal("0") or orig_qty_d <= Decimal("0"):
                return None
            if sold_qty_d >= orig_qty_d:
                full_dec = self.process_tick_or_attempt_sell_atomic(
                    cycle_id=cycle_id,
                    best_bid_price=fill_price,
                    force_exit_requested=True,
                    trigger_reason=trigger_reason,
                    now_ms=now_ms,
                    idempotency=idempotency,
                    delete_pending_id=delete_pending_id,
                )
                return full_dec

            staged_cycle = copy.deepcopy(cycle)
            ratio_sold = sold_qty_d / orig_qty_d
            rem_qty_d = orig_qty_d - sold_qty_d
            ratio_rem = rem_qty_d / orig_qty_d
            px_d = _d(fill_price)
            gross_sold_d = sold_qty_d * px_d
            ref_dec = _PROFIT_GUARD.evaluate_sell_gate(staged_cycle, fill_price, trigger_reason=trigger_reason)
            if _d(fee_quote) > Decimal("0"):
                exit_fee_d = _d(fee_quote)
                exit_tax_d = Decimal("0")
            elif _d(fee_base) > Decimal("0"):
                exit_fee_d = _d(fee_base) * px_d
                exit_tax_d = Decimal("0")
            else:
                exit_fee_d = _d(ref_dec.estimated_exit_fee_quote) * ratio_sold
                exit_tax_d = _d(ref_dec.estimated_exit_tax_quote) * ratio_sold
            net_proceeds_d = max(Decimal("0"), gross_sold_d - exit_fee_d - exit_tax_d)
            cost_sold_d = staged_cycle.total_gross_capital_dec * ratio_sold
            realized_pnl_d = net_proceeds_d - cost_sold_d

            new_tranches: List[TrancheFill] = []
            allocated_rem = Decimal("0")
            for idx, tr in enumerate(staged_cycle.tranches):
                if idx == len(staged_cycle.tranches) - 1:
                    tr_rem_qty = max(Decimal("0"), rem_qty_d - allocated_rem)
                else:
                    tr_rem_qty = _d(tr.coin_qty) * ratio_rem
                    allocated_rem += tr_rem_qty
                new_tranches.append(
                    TrancheFill(
                        tranche_number=tr.tranche_number,
                        allocation_pct=tr.allocation_pct,
                        gross_capital_quote=float(_d(tr.gross_capital_quote) * ratio_rem),
                        entry_fee_quote=float(_d(tr.entry_fee_quote) * ratio_rem),
                        entry_tax_quote=float(_d(tr.entry_tax_quote) * ratio_rem),
                        net_capital_for_coin_quote=float(_d(tr.net_capital_for_coin_quote) * ratio_rem),
                        fill_price=float(tr.fill_price),
                        coin_qty=float(tr_rem_qty),
                        reason=tr.reason,
                        filled_at_ms=tr.filled_at_ms,
                        client_order_id=tr.client_order_id,
                    )
                )
            staged_cycle.tranches = new_tranches
            staged_cycle.current_price = float(fill_price)
            staged_cycle.best_bid_price = float(fill_price)

            next_wallets = dict(self.wallets)
            next_stats = dict(self.stats)
            next_live_stats = dict(self.live_stats)
            target_stats = next_live_stats if is_live else next_stats
            wallet_key = "idr_available" if staged_cycle.quote_currency == "IDR" else "usdt_available"
            pnl_key = "realized_net_pnl_idr" if staged_cycle.quote_currency == "IDR" else "realized_net_pnl_usdt"
            fee_key = "total_fees_taxes_idr" if staged_cycle.quote_currency == "IDR" else "total_fees_taxes_usdt"
            next_wallets[wallet_key] = float(_d(next_wallets.get(wallet_key, 0.0)) + net_proceeds_d)
            target_stats[pnl_key] = float(_d(target_stats.get(pnl_key, 0.0)) + realized_pnl_d)
            target_stats[fee_key] = float(_d(target_stats.get(fee_key, 0.0)) + exit_fee_d + exit_tax_d)

            log_entry = self._build_log_entry(
                staged_cycle.exchange,
                staged_cycle.pair,
                "LIVE_PARTIAL_SELL_BOOKED",
                f"Partial SELL booked qty={float(sold_qty_d):.8f}, remaining={float(rem_qty_d):.8f} ({trigger_reason})",
                float(fill_price),
                "OPEN",
                fee_amount=float(exit_fee_d),
                tax_amount=float(exit_tax_d),
                is_live_order=is_live,
            )
            entry_fee_sold_d = sum(
                (_d(tr.entry_fee_quote) + _d(tr.entry_tax_quote)) for tr in cycle.tranches
            ) * ratio_sold
            partial_trade_id = (
                f"vps-partial-{idem_key}"
                if idem_key
                else f"vps-partial-{staged_cycle.cycle_id}-{int(now_ms)}"
            )
            already_closed = any(str(t.get("id") or "") == partial_trade_id for t in self.closed_trades)
            partial_closed_record: Optional[Dict[str, Any]] = None
            next_closed_trades = list(self.closed_trades)
            if not already_closed:
                partial_closed_record = _sanitize_json_tree(
                    {
                        "id": partial_trade_id,
                        "exchange": staged_cycle.exchange,
                        "pair": staged_cycle.pair,
                        "strategy": self.config.get("strategy", "momentum_impulse"),
                        "entry_price": float(cycle.weighted_avg_entry_price_dec),
                        "exit_price": float(fill_price),
                        "coin_qty": float(sold_qty_d),
                        "capital_allocated": float(cost_sold_d),
                        "gross_proceeds": float(gross_sold_d),
                        "entry_fee_tax": float(entry_fee_sold_d),
                        "exit_fee_tax": float(exit_fee_d + exit_tax_d),
                        "total_fee_tax": float(entry_fee_sold_d + exit_fee_d + exit_tax_d),
                        "gross_pnl_value": float(gross_sold_d - (cost_sold_d - entry_fee_sold_d)),
                        "net_pnl_value": float(realized_pnl_d),
                        "net_pnl_pct": round(
                            float((realized_pnl_d / cost_sold_d) * Decimal("100"))
                            if cost_sold_d > Decimal("0")
                            else 0.0,
                            4,
                        ),
                        "exit_reason": f"PARTIAL_{trigger_reason}",
                        "opened_at_label": "VPS Spot Cycle",
                        "closed_at_label": time.strftime("%H:%M:%S UTC", time.gmtime(now_ms / 1000.0)),
                        "closed_at_millis": int(now_ms),
                        "is_live_order": is_live,
                        "quote_currency": staged_cycle.quote_currency,
                        "order_id": idem_key or staged_cycle.cycle_id,
                        "cycle_id": staged_cycle.cycle_id,
                        "is_partial_fill": True,
                    }
                )
                next_closed_trades = ([partial_closed_record] + next_closed_trades)[:100]

            next_meta = self._meta_snapshot_dict()
            next_meta["wallets"] = next_wallets
            next_meta["stats"] = next_stats
            next_meta["live_stats"] = next_live_stats
            self._store.commit_atomic(
                cycle=staged_cycle,
                execution_mode=cycle_mode,
                idempotency=idempotency,
                meta_items=next_meta,
                closed_trade=partial_closed_record,
                execution_log=log_entry,
                delete_pending_id=delete_pending_id,
            )
            cycle.__dict__.update(staged_cycle.__dict__)
            self.wallets = next_wallets
            self.stats = next_stats
            self.live_stats = next_live_stats
            self.closed_trades = next_closed_trades
            self.execution_logs = ([log_entry] + self.execution_logs)[:60]
            if delete_pending_id:
                self.pending_exchange_orders.pop(delete_pending_id, None)
        self._sync_pg_if_changed()
        return ref_dec

    def _commit_submitting_pending_or_abort(
        self,
        order: Dict[str, Any],
        *,
        lease_token: Optional[int] = None,
    ) -> Tuple[bool, bool]:
        """
        Commit-Before-Order barrier for live Spot execution.
        Returns `(committed, pg_write_failed)`:
        - Claims the pending slot under `self._lock` (stopping concurrent local threads).
        - Persists `SUBMITTING` to SQLite AND Neon PostgreSQL with leader lease + fencing token.
        - Rolls back local `SUBMITTING` and aborts POST fail-closed if lease or Neon write fails.
        """
        clean = dict(order)
        clean["status"] = "SUBMITTING"
        clean["execution_mode"] = "live_spot"
        clean["reason"] = redact_secrets(str(clean.get("reason") or ""))
        cid = str(clean.get("client_order_id") or "").strip()
        ex = str(clean.get("exchange") or "").upper()
        pr = str(clean.get("pair") or "").upper()
        side = str(clean.get("side") or "").upper()
        if not cid:
            return False, False

        with self._lock:
            cyc_for_sell = self.cycles.get(str(clean.get("cycle_id") or "")) if side == "SELL" else None
            if (
                self._store.has_idempotency_key(cid)
                or cid in self.pending_exchange_orders
                or self._has_pending_order(ex, pr, side)
                or (side == "SELL" and cyc_for_sell is not None and cyc_for_sell.closed)
            ):
                return False, False
            self._store.commit_atomic(
                execution_mode="live_spot",
                upsert_pending=clean,
            )
            self.pending_exchange_orders[cid] = clean
            snap, seq = self._build_pg_snapshot_locked() if self._pg_store.is_enabled else ({}, 0)

        if not self._pg_store.is_enabled:
            return True, False

        if lease_token is not None and int(lease_token) > 0:
            lease_ok, tok = True, int(lease_token)
        else:
            lease_ok, tok = self._pg_store.acquire_leader_lease(self._lease_key, self._lease_owner_id)
        saved = False
        if lease_ok and tok > 0:
            saved = self._pg_store.save_state_with_fencing_token(
                snap,
                self._lease_key,
                self._lease_owner_id,
                tok,
                seq=seq,
            )
        if not saved:
            with self._lock:
                self._remove_pending_order_locked(cid)
            if self._is_pg_write_blocked():
                self._pg_sync_failed = True
            self._log_decision_reason(
                ex,
                pr,
                "LIVE_ORDER_ABORT_PERSIST_FAILED",
                f"Abort POST {cid}: lease_ok={lease_ok}, pg_saved={saved}",
            )
            return False, True
        self._pg_sync_failed = False
        return True, False

    def execute_order(
        self,
        *,
        adapter: ExchangeAdapter,
        pending_order: Dict[str, Any],
        post_only: bool = False,
        price: Optional[float] = None,
        time_in_force: Optional[str] = None,
    ) -> Tuple[Optional[OrderExecutionResult], bool]:
        """
        Single order gateway for all live Spot dispatches (background tick & API).
        Holds `self._order_lock` (NOT `self._lock`) across lease renewal, SUBMITTING commit,
        and the single spot order POST call.
        Returns `(OrderExecutionResult | None, pg_write_failed)`.
        """
        with self._order_lock:
            if str(pending_order.get("side") or "").upper() == "BUY" and self._refresh_stop_flag():
                return None, False

            if self._pg_store.is_enabled and (self._is_pg_write_blocked() or self._pg_sync_failed):
                self._sync_pg_if_changed()
                if self._is_pg_write_blocked() or self._pg_sync_failed:
                    return None, True

            is_leader, tok, pg_failed = self._ensure_leader_lease_and_reload()
            if not is_leader or tok <= 0:
                return None, pg_failed

            committed, commit_failed = self._commit_submitting_pending_or_abort(
                pending_order,
                lease_token=tok,
            )
            if not committed:
                return None, commit_failed

            ex_u = str(pending_order.get("exchange") or "").upper()
            side_u = str(pending_order.get("side") or "").upper()
            ord_t = str(pending_order.get("order_type") or "MARKET").upper()
            eff_price = (
                float(pending_order["price"])
                if price is None and side_u == "BUY" and ord_t == "MARKET" and ex_u in ("INDODAX", "HTX")
                else price
            )
            place_kwargs: Dict[str, Any] = {
                "pair": str(pending_order["pair"]),
                "side": side_u,
                "order_type": ord_t,
                "quantity": float(pending_order["quantity"]),
                "price": eff_price,
                "client_order_id": str(pending_order["client_order_id"]),
                "post_only": post_only,
            }
            if time_in_force is not None:
                try:
                    sig = inspect.signature(adapter.place_spot_order)
                    if "time_in_force" in sig.parameters or any(
                        p.kind == inspect.Parameter.VAR_KEYWORD for p in sig.parameters.values()
                    ):
                        place_kwargs["time_in_force"] = time_in_force
                except (TypeError, ValueError):
                    place_kwargs["time_in_force"] = time_in_force
            res = adapter.place_spot_order(**place_kwargs)
            return res, False

    def _update_cycle_monitoring_atomic(
        self,
        cycle_id: str,
        current_price: float,
        best_bid_price: float,
        decision: Optional[SellGateDecision] = None,
    ) -> None:
        updated = False
        with self._lock:
            cycle = self.cycles.get(cycle_id)
            if cycle is None or cycle.closed:
                return
            cycle_mode = self.cycle_modes.get(cycle_id, self.execution_mode)
            staged = copy.deepcopy(cycle)
            if current_price > 0:
                staged.current_price = float(current_price)
            if best_bid_price > 0:
                staged.best_bid_price = float(best_bid_price)
            if decision is not None:
                staged.profit_floor_locked = bool(decision.profit_floor_locked)
                staged.peak_price_since_bep = float(decision.peak_price_since_bep)
                staged.recovery_mode = bool(decision.transitioned_to_recovery)
                staged.last_sell_gate_status = decision.status.value
                staged.last_sell_block_reason = "" if decision.allowed else decision.reason
            self._store.commit_atomic(cycle=staged, execution_mode=cycle_mode)
            cycle.__dict__.update(staged.__dict__)
            updated = True
        if updated:
            self._sync_pg_if_changed()

    def _has_pending_order(self, exchange: str, pair: str, side: str) -> bool:
        ex_u = exchange.upper()
        pr_u = pair.upper()
        sd_u = side.upper()
        return any(
            str(o.get("exchange") or "").upper() == ex_u
            and str(o.get("pair") or "").upper() == pr_u
            and str(o.get("side") or "").upper() == sd_u
            for o in self.pending_exchange_orders.values()
        )

    def _compute_daily_loss_breached(self, exchange: str, quote: str, now_ms: int) -> Tuple[bool, str]:
        max_daily_pct = float(self.config.get("max_daily_loss_percent") or 0.0)
        if max_daily_pct <= 0.0:
            return False, ""
        day_start_sec = (now_ms // 1000) - ((now_ms // 1000) % 86400)
        day_start_ms = day_start_sec * 1000
        q_u = quote.upper()
        is_live = _normalize_execution_mode(self.execution_mode) == "live_spot"
        day_pnl = sum(
            float(t.get("net_pnl_value") or 0.0)
            for t in self.closed_trades
            if int(t.get("closed_at_millis") or 0) >= day_start_ms
            and str(t.get("quote_currency") or "").upper() == q_u
            and bool(t.get("is_live_order")) == is_live
        )
        init_key = "idr_initial_capital" if q_u == "IDR" else "usdt_initial_capital"
        avail_key = "idr_available" if q_u == "IDR" else "usdt_available"
        base_cap = float(self.wallets.get(init_key) or 0.0) or float(self.wallets.get(avail_key) or 0.0)
        if base_cap <= 0.0:
            return False, ""
        loss_pct = (-day_pnl / base_cap) * 100.0 if day_pnl < 0 else 0.0
        if loss_pct >= max_daily_pct:
            return True, f"Daily drawdown breaker aktif ({exchange} {q_u}: -{loss_pct:.2f}% >= batas {max_daily_pct:.2f}%)."
        return False, ""

    def _extract_signal_context_for_pair(
        self,
        exchange: str,
        pair: str,
        market_ctx: Dict[str, Any],
        struct_4h_snap: Optional[Dict[str, Any]],
        cur_price: float,
    ) -> Dict[str, Any]:
        pair_key = f"{exchange.upper()}|{pair.upper()}"
        pair_map = market_ctx.get("pair_signals") if isinstance(market_ctx.get("pair_signals"), dict) else {}
        sig = dict(pair_map.get(pair_key) or {})
        eff_regime = sig.get("market_regime") or market_ctx.get("market_regime")
        eff_4h = sig.get("structural_4h_classification") or (
            struct_4h_snap.get("classification") if isinstance(struct_4h_snap, dict) else None
        )
        candles_raw = sig.get("candles") or market_ctx.get("candles")
        if eff_regime is None and isinstance(candles_raw, list) and len(candles_raw) >= 20:
            closes = [float(c.get("close") or 0.0) for c in candles_raw if float(c.get("close") or 0.0) > 0]
            if len(closes) >= 20:
                reg_enum, _ = classify_window_regime(closes, closes)
                eff_regime = reg_enum.value

        atr_4h_pct = float(
            sig.get("atr_4h_pct")
            or (struct_4h_snap.get("atr_4h_pct") if isinstance(struct_4h_snap, dict) else 0.0)
            or 0.0
        )
        at_support = sig.get("at_verified_support_60m_or_4h")
        if at_support is None:
            at_support = market_ctx.get("at_verified_support_60m_or_4h")
        rsi_div = sig.get("has_15m_rsi_bullish_divergence")
        if rsi_div is None:
            rsi_div = market_ctx.get("has_15m_rsi_bullish_divergence")
        spring = sig.get("is_false_breakdown_spring")
        if spring is None:
            spring = market_ctx.get("is_false_breakdown_spring")

        # Fallback technical derivation from synced candles if booleans were not explicitly overridden.
        if (at_support is None or rsi_div is None) and isinstance(candles_raw, list) and len(candles_raw) >= 15:
            closes = [float(c.get("close") or 0.0) for c in candles_raw if float(c.get("close") or 0.0) > 0]
            lows = [float(c.get("low") or 0.0) for c in candles_raw if float(c.get("low") or 0.0) > 0]
            if len(closes) >= 15 and cur_price > 0:
                rsi_val = calculate_rsi_14(closes, 14)
                sup_low = min(lows[-30:]) if lows else cur_price
                if at_support is None:
                    at_support = cur_price <= sup_low * 1.015
                if rsi_div is None:
                    rsi_div = rsi_val <= 36.0 and closes[-1] >= closes[-2]
        if spring is None and isinstance(struct_4h_snap, dict):
            spring = str(struct_4h_snap.get("classification") or "").upper() == "FALSE_BREAKDOWN_SPRING"

        has_rev = bool(sig.get("has_15m_60m_bullish_reversal") or market_ctx.get("has_15m_60m_bullish_reversal", False))
        no_trade = bool(sig.get("is_no_trade_zone") or market_ctx.get("is_no_trade_zone", False))
        candles_stale = bool(sig.get("candles_stale") or market_ctx.get("stale_candles") or market_ctx.get("candles_stale", False))
        entry_ready_flag = sig.get("entry_signal_ready", market_ctx.get("entry_signal_ready"))
        entry_ready = (not no_trade) and (not candles_stale) and (
            bool(entry_ready_flag) if entry_ready_flag is not None else (eff_regime is not None)
        )
        allow_bearish = bool(
            sig.get("allow_bearish_spot_reversal_entry", market_ctx.get("allow_bearish_spot_reversal_entry", False))
        )
        rvol = 0.0
        rvol_bonus = 0
        if isinstance(candles_raw, list) and len(candles_raw) >= 21:
            vols = [float(c.get("volume") or 0.0) for c in candles_raw]
            last_vol = vols[-1]
            prev_20 = vols[-21:-1]
            avg_vol = sum(prev_20) / len(prev_20) if prev_20 else 0.0
            if avg_vol > 0:
                rvol = last_vol / avg_vol
            last_c = float(candles_raw[-1].get("close") or 0.0)
            last_o = float(candles_raw[-1].get("open") or 0.0)
            is_accum = last_c >= last_o
            if rvol > 2.0 and is_accum:
                rvol_bonus = 15

        ob_bonus = 0
        ob_imb = 1.0
        spread_pct = 0.0
        try:
            adapter = self._adapters.get(exchange.upper())
            if adapter is not None:
                key = (exchange.upper(), pair.upper())
                now_ts = int(time.time() * 1000)
                cached_ob = self._tick_ob_cache.get(key)
                if cached_ob is not None and (now_ts - cached_ob[0]) < 10_000:
                    ob = cached_ob[1]
                else:
                    ob = adapter.fetch_orderbook(pair, depth=20)
                    self._tick_ob_cache[key] = (now_ts, ob)
                sum_bids = sum(q for p, q in (ob.bids or []))
                sum_asks = sum(q for p, q in (ob.asks or []))
                ob_imb = (sum_bids / sum_asks) if sum_asks > 0 else 1.0
                if ob_imb > 1.3:
                    ob_bonus = 10
                best_bid = float(ob.bids[0][0]) if ob.bids else 0.0
                best_ask = float(ob.asks[0][0]) if ob.asks else 0.0
                if best_ask > 0 and best_bid > 0:
                    spread_pct = ((best_ask - best_bid) / best_ask) * 100.0
        except Exception as exc:
            self._log_decision_reason(exchange, pair, "ORDERBOOK_FETCH_FAIL", str(exc), now_ms=int(time.time()*1000))
            ob_bonus = 0
            ob_imb = 1.0
            spread_pct = 0.0

        smart_money_score_bonus = rvol_bonus + ob_bonus

        if not is_live_vps_execution_enabled():
            rsi_val_check = 50.0
            if isinstance(candles_raw, list) and len(candles_raw) >= 15:
                closes_check = [float(c.get("close") or 0.0) for c in candles_raw if float(c.get("close") or 0.0) > 0]
                if len(closes_check) >= 15:
                    rsi_val_check = calculate_rsi_14(closes_check, 14)
            if rvol >= 1.5 and rsi_val_check <= 40.0:
                entry_ready = True

        vol_24h_idr = float(sig.get("vol_24h") or market_ctx.get("vol_24h") or 0.0)
        if vol_24h_idr <= 0.0 and isinstance(candles_raw, list) and len(candles_raw) > 0:
            window = candles_raw[-96:] if len(candles_raw) >= 96 else candles_raw
            vol_24h_idr = sum(float(c.get("volume") or 0.0) * float(c.get("close") or 0.0) for c in window)

        spot_rev_conf = sig.get("spot_reversal_confirmation") or market_ctx.get("spot_reversal_confirmation")
        return {
            "market_regime": eff_regime,
            "structural_4h_classification": eff_4h,
            "has_15m_60m_bullish_reversal": has_rev,
            "at_verified_support_60m_or_4h": bool(at_support) if at_support is not None else False,
            "has_15m_rsi_bullish_divergence": bool(rsi_div) if rsi_div is not None else False,
            "is_false_breakdown_spring": bool(spring) if spring is not None else False,
            "atr_4h_pct": atr_4h_pct,
            "entry_signal_ready": entry_ready,
            "candles_stale": candles_stale,
            "allow_bearish_spot_reversal_entry": allow_bearish,
            "spot_reversal_confirmation": spot_rev_conf if isinstance(spot_rev_conf, dict) else None,
            "decision_detail": str(sig.get("decision_detail") or ""),
            "signal_bucket": sig.get("signal_bucket") or market_ctx.get("signal_bucket"),
            "smart_money_score_bonus": smart_money_score_bonus,
            "rvol": rvol,
            "bid_ask_ratio": ob_imb,
            "spread_pct": spread_pct,
            "taker_buy_pct": "NA",
            "vol_24h_idr": vol_24h_idr,
        }

    def _refresh_pair_candles_outside_lock(
        self,
        adapter: ExchangeAdapter,
        exchange: str,
        pair: str,
        ts_ms: int,
        refresh_15m_sec: int,
    ) -> Dict[str, Tuple[int, List[Dict[str, Any]]]]:
        """Refreshes stale/missing in-memory candles outside self._lock and returns the pair's cached intervals."""
        ex_u = exchange.upper()
        pr_u = pair.upper()
        ttl_15m_ms = max(15, int(refresh_15m_sec)) * 1000
        interval_specs = (
            ("15m", 120, ttl_15m_ms),
            ("1h", 80, max(120_000, ttl_15m_ms * 3)),
            ("4h", 60, max(300_000, ttl_15m_ms * 5)),
            ("1d", 220, max(600_000, ttl_15m_ms * 10)),
        )
        with self._lock:
            existing = {iv: self._candle_cache.get((ex_u, pr_u, iv)) for iv, _, _ in interval_specs}

        out: Dict[str, Tuple[int, List[Dict[str, Any]]]] = {}
        for iv, limit, ttl_ms in interval_specs:
            cached = existing.get(iv)
            need_fetch = cached is None or not cached[1] or (ts_ms - int(cached[0])) >= ttl_ms
            if need_fetch:
                try:
                    fetched = adapter.fetch_candles(pr_u, interval=iv, limit=limit)
                except Exception as exc:  # noqa: BLE001
                    self._log_decision_reason(ex_u, pr_u, "CANDLE_FETCH_ERROR", f"{iv}: {exc}", now_ms=ts_ms)
                    fetched = []
                if isinstance(fetched, list) and fetched:
                    with self._lock:
                        self._candle_cache[(ex_u, pr_u, iv)] = (ts_ms, fetched)
                    out[iv] = (ts_ms, fetched)
                    continue
            if cached is not None and cached[1]:
                out[iv] = cached
            else:
                out[iv] = (0, [])
        return out

    def _reconcile_pending_orders_step(self, now_ms: int) -> None:
        with self._lock:
            pending_list = [copy.deepcopy(v) for v in self.pending_exchange_orders.values()]
        for p_order in pending_list:
            if _normalize_execution_mode(p_order.get("execution_mode")) != "live_spot":
                continue
            ex = str(p_order.get("exchange") or "").upper()
            pr = str(p_order.get("pair") or "").upper()
            cid_order = str(p_order.get("client_order_id") or "")
            ex_oid = str(p_order.get("exchange_order_id") or "")
            adapter = self._adapters.get(ex)
            if adapter is None or not adapter.is_configured():
                continue
            try:
                status_res = adapter.get_order_status(pr, order_id=ex_oid, client_order_id=cid_order)
            except ExchangeAdapterError as exc:
                safe_err = redact_secrets(str(exc))
                self._log_decision_reason(ex, pr, "PENDING_RECONCILE_RETRY", safe_err, now_ms=now_ms)
                with self._lock:
                    self._record_log(ex, pr, "PENDING_RECONCILE_RETRY", safe_err, float(p_order.get("price") or 0.0), "WARNING")
                continue

            st = str(status_res.status or "").upper()
            side_u = str(p_order.get("side") or "").upper()
            payload_d = p_order.get("payload") if isinstance(p_order.get("payload"), dict) else {}
            tif_u = str(p_order.get("time_in_force") or payload_d.get("time_in_force") or "").upper()
            if ex == "INDODAX" and side_u == "SELL" and tif_u == "IOC" and st in ("NEW", "PARTIALLY_FILLED"):
                try:
                    adapter.cancel_order(pr, order_id=ex_oid, client_order_id=cid_order)
                    status_res = adapter.get_order_status(pr, order_id=ex_oid, client_order_id=cid_order)
                    st = str(status_res.status or "").upper()
                except ExchangeAdapterError as exc:
                    safe_err = redact_secrets(str(exc))
                    self._log_decision_reason(ex, pr, "PENDING_IOC_CANCEL_RETRY", safe_err, now_ms=now_ms)
                    continue
            filled_qty_val = float(status_res.filled_qty or 0.0)
            is_partial_canceled = st in ("CANCELED", "EXPIRED", "REJECTED") and filled_qty_val > 0.0
            if st == "FILLED" or is_partial_canceled:
                side = str(p_order.get("side") or "BUY").upper()
                t_num = int(p_order.get("tranche_number") or 1)
                cyc_id = str(p_order.get("cycle_id") or "")
                fill_px = float(status_res.avg_fill_price or p_order.get("price") or 0.0)
                if fill_px <= 0.0:
                    self._log_decision_reason(ex, pr, "RECONCILE_ZERO_FILL_PRICE", f"Order {cid_order} {st} dengan fill_px<=0", now_ms=now_ms)
                    continue
                payload = payload_d
                if side == "BUY" and t_num == 1:
                    self.open_cycle_tranche1_atomic(
                        cycle_id=cyc_id,
                        exchange=ex,
                        pair=pr,
                        total_allocated_pair_capital=float(p_order.get("allocated_capital_quote") or 0.0),
                        fill_price=fill_px,
                        indodax_fee_mode=str(self.config.get("indodax_fee_mode") or "STANDARD_PPN_PPH"),
                        reason=str(p_order.get("reason") or ("Live VPS Tranche 1 Partial Fill" if is_partial_canceled else "Live VPS Tranche 1 Reconciled")),
                        now_ms=now_ms,
                        idempotency_key=cid_order,
                        market_regime=payload.get("market_regime"),
                        structural_4h_classification=payload.get("structural_4h_classification"),
                        has_15m_60m_bullish_reversal=bool(payload.get("has_15m_60m_bullish_reversal", False)),
                        delete_pending_id=cid_order,
                        skip_wallet_check=True,
                        actual_coin_qty=filled_qty_val if filled_qty_val > 0 else None,
                        actual_fee_base=status_res.fee_base if status_res.fee_base > 0 else None,
                        actual_fee_quote=status_res.fee_quote if status_res.fee_quote > 0 else None,
                    )
                elif side == "BUY" and t_num >= 2:
                    self.deploy_safety_order_atomic(
                        cycle_id=cyc_id,
                        fill_price=fill_px,
                        reason=str(p_order.get("reason") or f"Live VPS Safety Order T{t_num} Reconciled"),
                        now_ms=now_ms,
                        idempotency_key=cid_order,
                        delete_pending_id=cid_order,
                        skip_wallet_check=True,
                        actual_coin_qty=filled_qty_val if filled_qty_val > 0 else None,
                        actual_fee_base=status_res.fee_base if status_res.fee_base > 0 else None,
                        actual_fee_quote=status_res.fee_quote if status_res.fee_quote > 0 else None,
                    )
                elif side == "SELL":
                    orig_sell_qty = float(p_order.get("quantity") or 0.0)
                    if is_partial_canceled or (st == "FILLED" and orig_sell_qty > 0.0 and 0.0 < filled_qty_val < orig_sell_qty - 1e-12):
                        self._book_partial_sell_fill_atomic(
                            cycle_id=cyc_id,
                            filled_qty=filled_qty_val,
                            fill_price=fill_px,
                            trigger_reason=str(payload.get("trigger_reason") or p_order.get("reason") or "LIVE_SELL_PARTIAL_RECONCILED"),
                            now_ms=now_ms,
                            idempotency=(cid_order, cyc_id, ex, pr, "SELL", t_num),
                            delete_pending_id=cid_order,
                            fee_base=float(status_res.fee_base or 0.0),
                            fee_quote=float(status_res.fee_quote or 0.0),
                        )
                        continue
                    try:
                        self.process_tick_or_attempt_sell_atomic(
                            cycle_id=cyc_id,
                            best_bid_price=fill_px,
                            force_exit_requested=True,
                            trigger_reason=str(payload.get("trigger_reason") or p_order.get("reason") or "LIVE_SELL_RECONCILED"),
                            now_ms=now_ms,
                            idempotency=(cid_order, cyc_id, ex, pr, "SELL", t_num),
                            delete_pending_id=cid_order,
                        )
                    except KeyError:
                        with self._lock:
                            self._remove_pending_order_locked(cid_order)
            elif st in ("CANCELED", "EXPIRED", "REJECTED"):
                with self._lock:
                    log_e = self._build_log_entry(
                        ex,
                        pr,
                        f"PENDING_ORDER_{st}",
                        redact_secrets(f"Order {cid_order} berstatus {st} di bursa."),
                        float(p_order.get("price") or 0.0),
                        "WARNING",
                        is_live_order=True,
                    )
                    self._remove_pending_order_locked(cid_order, log_entry=log_e)
                self._sync_pg_if_changed()
            else:
                updated = dict(p_order)
                updated["status"] = st or updated.get("status", "AMBIGUOUS")
                if status_res.order_id:
                    updated["exchange_order_id"] = status_res.order_id
                if status_res.filled_qty > 0:
                    updated["filled_qty"] = float(status_res.filled_qty)
                if status_res.avg_fill_price > 0:
                    updated["avg_fill_price"] = float(status_res.avg_fill_price)
                self._record_pending_order_atomic(updated)
                self._log_decision_reason(
                    ex,
                    pr,
                    f"PENDING_ORDER_{updated['status']}",
                    f"Order {cid_order} masih {updated['status']} (filled={updated.get('filled_qty', 0.0)})",
                    now_ms=now_ms,
                )

    def run_background_tick(self, now_ms: Optional[int] = None) -> None:
        """
        24/7 execution loop executed periodically by FastAPI lifespan (and directly in unit tests).
        Supports full Paper Simulation AND fail-closed Live Spot execution:
        0. Updates vps_runtime_mode & exchange connection status.
        1. Reconciles any in-flight pending exchange orders BEFORE opening new entries/SOs.
        2. Fetches fresh public market quotes (and live balances in live_full) outside the mutex.
        3. Evaluates NO_LOSS_SELL / trailing exit & Smart Recovery Safety Orders on open cycles.
        4. Evaluates new Tranche 1 Sniper entries across active_pairs respecting regime/exposure/daily-loss gates.
        """
        skip_trailing_sync = False
        try:
            skip_trailing_sync = bool(self._run_background_tick_impl(now_ms=now_ms))
        finally:
            if not skip_trailing_sync:
                self._sync_pg_if_changed()

    def _run_background_tick_impl(self, now_ms: Optional[int] = None) -> bool:
        ts_ms = int(now_ms if now_ms is not None else time.time() * 1000)
        self._refresh_stop_flag()
        with self._lock:
            target_ex = str(self.config.get("target_exchange") or "INDODAX").upper()
            vps_mode, vps_mode_msg = resolve_vps_runtime_mode(self.execution_mode, target_ex, self._adapters)
            ex_status = {ex: adapter.credentials_status() for ex, adapter in self._adapters.items()}
            self.last_market_context["vps_runtime_mode"] = vps_mode
            self.last_market_context["vps_runtime_mode_reason"] = vps_mode_msg
            self.last_market_context["exchange_connection_status"] = ex_status
            self.last_market_context["heartbeat_ms"] = ts_ms
            if vps_mode == "live_blocked_no_credentials":
                self.last_market_context["message"] = vps_mode_msg
            is_live_mode = _normalize_execution_mode(self.execution_mode) == "live_spot"
            if not is_live_mode and not self.bot_running:
                return False

        # Step 0b: Retry unsaved Neon state before any live orders; halt trading until saved
        if self._pg_store.is_enabled and (self._is_pg_write_blocked() or self._pg_sync_failed):
            self._sync_pg_if_changed()
            if self._is_pg_write_blocked() or self._pg_sync_failed:
                return True

        # Step 0c: Check & renew leader lease on EVERY live tick (even idle / bot_running=False) & reload state on takeover
        if is_live_mode and self._pg_store.is_enabled:
            is_leader, _tok, _pg_failed = self._ensure_leader_lease_and_reload()
            if not is_leader:
                return True

        with self._lock:
            target_ex = str(self.config.get("target_exchange") or "INDODAX").upper()
            vps_mode, vps_mode_msg = resolve_vps_runtime_mode(self.execution_mode, target_ex, self._adapters)
            if not self.bot_running:
                return False
            cfg = copy.deepcopy(self.config)
            active_pairs = [str(p).strip().upper() for p in (cfg.get("active_pairs") or []) if str(p).strip()]
            open_snapshot = [(c.cycle_id, c.exchange.upper(), c.pair.upper()) for c in self.cycles.values() if not c.closed]

        # Step 1: Reconcile pending exchange orders BEFORE any new entry or SO
        self._reconcile_pending_orders_step(ts_ms)

        # Step 2: Fetch public tickers, OHLCV candles, & optional live balances OUTSIDE mutex
        pairs_to_poll = {(ex, pr) for _, ex, pr in open_snapshot}
        for pr in active_pairs:
            pairs_to_poll.add((target_ex, pr))

        strategy_profile = _env_strategy_profile()
        candle_sync_enabled = _env_bool("VPS_CANDLE_SYNC_ENABLED", True)
        allow_bearish_reversal = _env_bool("ALLOW_BEARISH_CORRECTION_REVERSAL_ENTRY", True)
        bearish_min_net_pct = _env_float("BEARISH_MIN_NET_ENTRY_PCT", 1.10, 1.10, 10.0)
        default_so_mult = 1.5 if strategy_profile == "conservative" else (1.1 if strategy_profile == "aggressive_paper" else 1.2)
        so_atr_mult = _env_float("SO_ATR_MULTIPLIER", default_so_mult, 1.0, 2.0)
        refresh_15m_sec = _env_int("CANDLE_REFRESH_15M_SEC", 60, 15, 3600)

        quotes: Dict[Tuple[str, str], Tuple[float, float, float]] = {}
        derived_pair_signals: Dict[str, Dict[str, Any]] = {}
        for ex, pr in sorted(pairs_to_poll):
            adapter = self._adapters.get(ex)
            if adapter is None:
                continue
            cur_px_for_candles = 0.0
            try:
                tk = adapter.fetch_ticker(pr)
                if tk.last > 0 or tk.bid > 0:
                    bid = tk.bid if tk.bid > 0 else tk.last
                    ask = tk.ask if tk.ask > 0 else tk.last
                    last = tk.last if tk.last > 0 else bid
                    quotes[(ex, pr)] = (last, bid, ask)
                    cur_px_for_candles = last
            except ExchangeAdapterError as exc:
                self._log_decision_reason(ex, pr, "TICKER_FETCH_ERROR", str(exc), now_ms=ts_ms)
                continue

            if candle_sync_enabled and cur_px_for_candles > 0.0:
                cached_by_iv = self._refresh_pair_candles_outside_lock(
                    adapter=adapter,
                    exchange=ex,
                    pair=pr,
                    ts_ms=ts_ms,
                    refresh_15m_sec=refresh_15m_sec,
                )
                c15_ts, c15_rows = cached_by_iv.get("15m", (0, []))
                derived_sig = _derive_pair_signal_from_candles(
                    exchange=ex,
                    pair=pr,
                    cur_price=cur_px_for_candles,
                    now_ms=ts_ms,
                    candles_15m=c15_rows,
                    candles_1h=cached_by_iv.get("1h", (0, []))[1],
                    candles_4h=cached_by_iv.get("4h", (0, []))[1],
                    candles_1d=cached_by_iv.get("1d", (0, []))[1],
                    strategy_profile=strategy_profile,
                    allow_bearish_reversal=allow_bearish_reversal,
                    bearish_min_net_pct=bearish_min_net_pct,
                    candles_15m_fetched_at_ms=c15_ts,
                    candle_refresh_15m_sec=refresh_15m_sec,
                )
                if derived_sig is not None:
                    derived_pair_signals[f"{ex}|{pr}"] = derived_sig

        live_balance_sync_ok = vps_mode != "live_full"
        if vps_mode == "live_full":
            target_adapter = self._adapters.get(target_ex)
            if target_adapter is not None and target_adapter.is_configured():
                try:
                    live_bals = target_adapter.fetch_balances()
                    if not isinstance(live_bals, dict):
                        raise ExchangeAdapterError(f"Saldo {target_ex} tidak valid ({type(live_bals).__name__}).")
                    with self._lock:
                        reserved_usdt = sum(
                            float(o.get("allocated_capital_quote") or 0.0) * 0.20
                            if int(o.get("tranche_number") or 1) == 1
                            else float(o.get("allocated_capital_quote") or 0.0)
                            for o in self.pending_exchange_orders.values()
                            if str(o.get("side") or "").upper() == "BUY"
                            and str(o.get("pair") or "").upper().endswith("/USDT")
                        )
                        reserved_idr = sum(
                            float(o.get("allocated_capital_quote") or 0.0) * 0.20
                            if int(o.get("tranche_number") or 1) == 1
                            else float(o.get("allocated_capital_quote") or 0.0)
                            for o in self.pending_exchange_orders.values()
                            if str(o.get("side") or "").upper() == "BUY"
                            and str(o.get("pair") or "").upper().endswith("/IDR")
                        )
                        if "USDT" in live_bals:
                            self.wallets["usdt_available"] = max(0.0, float(live_bals["USDT"]) - reserved_usdt)
                        if "IDR" in live_bals:
                            self.wallets["idr_available"] = max(0.0, float(live_bals["IDR"]) - reserved_idr)
                    live_balance_sync_ok = True
                except Exception as exc:  # noqa: BLE001
                    live_balance_sync_ok = False
                    safe_bal_err = redact_secrets(f"Gagal sinkron saldo {target_ex}: {exc}")
                    with self._lock:
                        self.last_market_context["message"] = safe_bal_err
                    self._log_decision_reason(
                        target_ex,
                        active_pairs[0] if active_pairs else "",
                        "LIVE_BUY_BLOCKED_BALANCE_ERROR",
                        safe_bal_err,
                        now_ms=ts_ms,
                    )

        with self._lock:
            if quotes:
                pair_prices = dict(self.last_market_context.get("pair_prices") or {})
                for (ex, pr), (last, _bid, _ask) in quotes.items():
                    pair_prices[f"{ex}|{pr}"] = last
                self.last_market_context["pair_prices"] = pair_prices
                if active_pairs and (target_ex, active_pairs[0]) in quotes:
                    self.last_market_context["price"] = quotes[(target_ex, active_pairs[0])][0]
            if derived_pair_signals:
                pair_sigs = dict(self.last_market_context.get("pair_signals") or {})
                pair_sigs.update(derived_pair_signals)
                self.last_market_context["pair_signals"] = pair_sigs
                self.last_market_context["strategy_profile"] = strategy_profile
                primary_key = f"{target_ex}|{active_pairs[0]}" if active_pairs else ""
                if primary_key and primary_key in derived_pair_signals:
                    p_sig = derived_pair_signals[primary_key]
                    self.last_market_context["market_regime"] = p_sig["market_regime"]
                    self.last_market_context["entry_signal_ready"] = p_sig["entry_signal_ready"]
                    self.last_market_context["stale_candles"] = p_sig["candles_stale"]
            open_ids = [cid for cid, cyc in self.cycles.items() if not cyc.closed]
            market_ctx = copy.deepcopy(self.last_market_context)
            struct_4h_snap = copy.deepcopy(self.last_structural_4h)

        pg_write_failed = False
        # Step 3: Evaluate open cycles (Sell Gate + Recovery Safety Orders)
        for cid in open_ids:
            with self._lock:
                if not self.bot_running:
                    return pg_write_failed
                cyc = self.cycles.get(cid)
                if cyc is None or cyc.closed:
                    continue
                cyc_mode = self.cycle_modes.get(cid, self.execution_mode)
                q_tuple = quotes.get((cyc.exchange.upper(), cyc.pair.upper()))
                pair_key = f"{cyc.exchange.upper()}|{cyc.pair.upper()}"
                ctx_pair_price = float((market_ctx.get("pair_prices") or {}).get(pair_key) or 0.0)
                if q_tuple is not None:
                    cur_px, bid, ask = q_tuple
                elif ctx_pair_price > 0:
                    cur_px, bid, ask = ctx_pair_price, ctx_pair_price, ctx_pair_price
                else:
                    fallback_px = cyc.best_bid_price if cyc.best_bid_price > 0 else cyc.current_price
                    cur_px, bid, ask = fallback_px, fallback_px, fallback_px
                staged_cyc = copy.deepcopy(cyc)
                has_pending_sell = self._has_pending_order(cyc.exchange, cyc.pair, "SELL")
                has_pending_buy = self._has_pending_order(cyc.exchange, cyc.pair, "BUY")

            if q_tuple is None and cyc_mode == "live_spot":
                self._log_decision_reason(staged_cyc.exchange, staged_cyc.pair, "SKIP_NO_FRESH_TICKER", "Tidak ada ticker segar dari bursa", now_ms=ts_ms)
                continue

            if bid <= 0:
                self._log_decision_reason(staged_cyc.exchange, staged_cyc.pair, "INVALID_BID", "Best bid <= 0", now_ms=ts_ms)
                continue

            if cyc_mode != "live_spot":
                try:
                    self.process_tick_or_attempt_sell_atomic(cid, bid, force_exit_requested=False, now_ms=ts_ms)
                except KeyError:
                    continue
            elif vps_mode != "live_full":
                # Fail-closed monitoring only: update prices/telemetry without dispatching live orders or closing.
                mon_dec = _PROFIT_GUARD.evaluate_sell_gate(staged_cyc, bid, trigger_reason="VPS_MONITOR_ONLY")
                self._update_cycle_monitoring_atomic(cid, cur_px, bid, mon_dec)
                continue
            else:
                # Live Spot full execution: dry-run tick first, dispatch Spot LIMIT IOC SELL at NO_LOSS_SELL floor
                dry_dec = _PROFIT_GUARD.process_market_tick(
                    staged_cyc,
                    bid,
                    force_exit_requested=False,
                    trigger_reason="TRAILING_TAKE_PROFIT",
                    configured_trailing_pullback_pct=cfg.get("trailing_pullback_percent"),
                )
                if dry_dec.allowed and not has_pending_sell:
                    adapter = self._adapters.get(staged_cyc.exchange.upper())
                    prec = _PROFIT_GUARD.precision_spec_for(staged_cyc.exchange, staged_cyc.pair)
                    _, _, min_exit_d = _PROFIT_GUARD.compute_exact_bep_and_min_exit_decimal(staged_cyc, precision_spec=prec)
                    min_sell_px = float(min_exit_d)
                    sell_qty = float(prec.quantize_qty_down(staged_cyc.total_coin_qty_dec))
                    with self._lock:
                        sell_cid = self._next_sell_client_order_id_locked(cid, staged_cyc.active_tranches)
                        already_sent = self._store.has_idempotency_key(sell_cid) or (sell_cid in self.pending_exchange_orders)
                    if adapter is not None and sell_qty > 0 and min_sell_px > 0.0 and not already_sent:
                        sell_submitting = {
                            "client_order_id": sell_cid,
                            "cycle_id": cid,
                            "exchange": staged_cyc.exchange,
                            "pair": staged_cyc.pair,
                            "side": "SELL",
                            "order_type": "LIMIT",
                            "tranche_number": staged_cyc.active_tranches,
                            "price": min_sell_px,
                            "quantity": sell_qty,
                            "allocated_capital_quote": 0.0,
                            "status": "SUBMITTING",
                            "exchange_order_id": "",
                            "execution_mode": "live_spot",
                            "reason": dry_dec.action_code,
                            "payload": {"trigger_reason": dry_dec.action_code, "time_in_force": "IOC"},
                            "created_at_ms": ts_ms,
                        }
                        res, failed = self.execute_order(
                            adapter=adapter,
                            pending_order=sell_submitting,
                            post_only=False,
                            price=min_sell_px,
                            time_in_force="IOC",
                        )
                        if res is None:
                            if failed:
                                pg_write_failed = True
                            continue
                        filled_sell_qty = float(res.filled_qty or 0.0)
                        if res.status == "FILLED":
                            fill_px = res.avg_fill_price if res.avg_fill_price > 0 else min_sell_px
                            if 0.0 < filled_sell_qty < sell_qty - 1e-12:
                                self._book_partial_sell_fill_atomic(
                                    cycle_id=cid,
                                    filled_qty=filled_sell_qty,
                                    fill_price=fill_px,
                                    trigger_reason=dry_dec.action_code,
                                    now_ms=ts_ms,
                                    idempotency=(sell_cid, cid, staged_cyc.exchange, staged_cyc.pair, "SELL", staged_cyc.active_tranches),
                                    delete_pending_id=sell_cid,
                                    fee_base=float(res.fee_base or 0.0),
                                    fee_quote=float(res.fee_quote or 0.0),
                                )
                            else:
                                self.process_tick_or_attempt_sell_atomic(
                                    cycle_id=cid,
                                    best_bid_price=fill_px,
                                    force_exit_requested=True,
                                    trigger_reason=dry_dec.action_code,
                                    now_ms=ts_ms,
                                    idempotency=(sell_cid, cid, staged_cyc.exchange, staged_cyc.pair, "SELL", staged_cyc.active_tranches),
                                    delete_pending_id=sell_cid,
                                )
                            continue
                        if res.status in ("NEW", "PARTIALLY_FILLED", "AMBIGUOUS"):
                            pending_rec = dict(
                                sell_submitting,
                                order_type=res.order_type,
                                status=res.status,
                                exchange_order_id=res.order_id,
                                time_in_force="IOC",
                            )
                            if filled_sell_qty > 0.0:
                                pending_rec["filled_qty"] = filled_sell_qty
                            self._record_pending_order_atomic(pending_rec)
                            continue
                        if res.status in ("CANCELED", "EXPIRED", "REJECTED") and filled_sell_qty > 0.0:
                            fill_px = res.avg_fill_price if res.avg_fill_price > 0 else min_sell_px
                            self._book_partial_sell_fill_atomic(
                                cycle_id=cid,
                                filled_qty=filled_sell_qty,
                                fill_price=fill_px,
                                trigger_reason=dry_dec.action_code,
                                now_ms=ts_ms,
                                idempotency=(sell_cid, cid, staged_cyc.exchange, staged_cyc.pair, "SELL", staged_cyc.active_tranches),
                                delete_pending_id=sell_cid,
                                fee_base=float(res.fee_base or 0.0),
                                fee_quote=float(res.fee_quote or 0.0),
                            )
                            continue
                        if filled_sell_qty > 0.0:
                            self._record_pending_order_atomic(
                                dict(
                                    sell_submitting,
                                    order_type=res.order_type,
                                    status="PARTIALLY_FILLED",
                                    exchange_order_id=res.order_id,
                                    filled_qty=filled_sell_qty,
                                    time_in_force="IOC",
                                )
                            )
                            continue
                        with self._lock:
                            log_e = self._build_log_entry(
                                staged_cyc.exchange,
                                staged_cyc.pair,
                                "LIVE_SELL_REJECTED",
                                redact_secrets(res.message or res.outcome),
                                min_sell_px,
                                "WARNING",
                                is_live_order=True,
                            )
                            self._remove_pending_order_locked(sell_cid, log_entry=log_e)
                        continue
                else:
                    self._update_cycle_monitoring_atomic(cid, cur_px, bid, dry_dec)

            # Evaluate Safety Order if cycle still open & < 4 tranches
            with self._lock:
                if not self.bot_running:
                    return pg_write_failed
                cyc_after = self.cycles.get(cid)
                if cyc_after is None or cyc_after.closed or cyc_after.active_tranches >= 4:
                    continue
                if self._has_pending_order(cyc_after.exchange, cyc_after.pair, "BUY"):
                    self._log_decision_reason(cyc_after.exchange, cyc_after.pair, "SO_SKIP_PENDING_BUY", "Pending BUY order masih aktif", now_ms=ts_ms)
                    continue
                if _normalize_execution_mode(self.cycle_modes.get(cid, self.execution_mode)) == "live_spot" and vps_mode != "live_full":
                    self._log_decision_reason(cyc_after.exchange, cyc_after.pair, "SO_SKIP_LIVE_MONITOR_ONLY", vps_mode_msg, now_ms=ts_ms)
                    continue
                cyc_snap = copy.deepcopy(cyc_after)
                sig_ctx = self._extract_signal_context_for_pair(
                    cyc_snap.exchange,
                    cyc_snap.pair,
                    market_ctx,
                    struct_4h_snap,
                    cur_px,
                )

            so_dec = _PROFIT_GUARD.evaluate_safety_order_trigger(
                cycle=cyc_snap,
                current_price=cur_px,
                atr_4h_pct=sig_ctx["atr_4h_pct"],
                at_verified_support_60m_or_4h=sig_ctx["at_verified_support_60m_or_4h"],
                has_15m_rsi_bullish_divergence=sig_ctx["has_15m_rsi_bullish_divergence"],
                is_false_breakdown_spring=sig_ctx["is_false_breakdown_spring"],
                min_drawdown_pct=float(cfg.get("dca_trigger_drop_pct", DEFAULT_DCA_TRIGGER_DROP_PCT)),
                atr_multiplier=so_atr_mult,
            )
            if not so_dec.should_deploy_safety_order:
                self._log_decision_reason(cyc_snap.exchange, cyc_snap.pair, "SO_NOT_TRIGGERED", so_dec.reason, now_ms=ts_ms)
                continue

            so_cid = f"{cid}:T{so_dec.next_tranche_number}"
            if _normalize_execution_mode(self.cycle_modes.get(cid, self.execution_mode)) != "live_spot":
                self.deploy_safety_order_atomic(
                    cycle_id=cid,
                    fill_price=ask if ask > 0 else cur_px,
                    reason=so_dec.reason,
                    now_ms=ts_ms,
                    idempotency_key=so_cid,
                )
            elif vps_mode == "live_full":
                if not live_balance_sync_ok:
                    self._log_decision_reason(
                        cyc_snap.exchange,
                        cyc_snap.pair,
                        "SO_SKIP_BALANCE_SYNC_FAILED",
                        "Gagal membaca saldo bursa saat live (fail-closed)",
                        now_ms=ts_ms,
                    )
                    continue
                adapter = self._adapters.get(cyc_snap.exchange.upper())
                if adapter is None:
                    continue
                buy_px = ask if ask > 0 else cur_px
                prec = _PROFIT_GUARD.precision_spec_for(cyc_snap.exchange, cyc_snap.pair)
                qty_d = prec.quantize_qty_down(_d(so_dec.safety_order_capital_quote) / _d(buy_px))
                qty_f = float(qty_d)
                order_notional = qty_f * buy_px
                min_notional_f = float(prec.min_notional)
                if order_notional < min_notional_f:
                    self._log_decision_reason(
                        cyc_snap.exchange,
                        cyc_snap.pair,
                        "MIN_NOTIONAL_GUARD",
                        f"notional={order_notional}, min_notional={min_notional_f}, pair={cyc_snap.pair}",
                        now_ms=ts_ms,
                    )
                    continue
                with self._lock:
                    already_so = self._store.has_idempotency_key(so_cid) or (so_cid in self.pending_exchange_orders)
                if qty_f <= 0 or already_so:
                    self._log_decision_reason(
                        cyc_snap.exchange,
                        cyc_snap.pair,
                        "SO_QTY_ZERO_OR_DUPLICATE",
                        f"qty_f={qty_f}, already_so={already_so}",
                        now_ms=ts_ms,
                    )
                    continue
                so_submitting = {
                    "client_order_id": so_cid,
                    "cycle_id": cid,
                    "exchange": cyc_snap.exchange,
                    "pair": cyc_snap.pair,
                    "side": "BUY",
                    "order_type": "MARKET",
                    "tranche_number": so_dec.next_tranche_number,
                    "price": buy_px,
                    "quantity": qty_f,
                    "allocated_capital_quote": so_dec.safety_order_capital_quote,
                    "status": "SUBMITTING",
                    "exchange_order_id": "",
                    "execution_mode": "live_spot",
                    "reason": so_dec.reason,
                    "payload": {},
                    "created_at_ms": ts_ms,
                }
                res, failed = self.execute_order(
                    adapter=adapter,
                    pending_order=so_submitting,
                    post_only=False,
                    price=None,
                )
                if res is None:
                    if failed:
                        pg_write_failed = True
                    continue
                filled_so_qty = float(res.filled_qty or 0.0)
                if res.status == "FILLED" or (res.status in ("CANCELED", "EXPIRED", "REJECTED") and filled_so_qty > 0.0):
                    fill_px = res.avg_fill_price if res.avg_fill_price > 0 else buy_px
                    self.deploy_safety_order_atomic(
                        cycle_id=cid,
                        fill_price=fill_px,
                        reason=so_dec.reason,
                        now_ms=ts_ms,
                        idempotency_key=so_cid,
                        delete_pending_id=so_cid,
                        skip_wallet_check=(res.status in ("CANCELED", "EXPIRED", "REJECTED")),
                        actual_coin_qty=filled_so_qty if filled_so_qty > 0 else None,
                        actual_fee_base=res.fee_base if res.fee_base > 0 else None,
                        actual_fee_quote=res.fee_quote if res.fee_quote > 0 else None,
                    )
                elif res.status in ("NEW", "PARTIALLY_FILLED", "AMBIGUOUS"):
                    self._record_pending_order_atomic(
                        dict(
                            so_submitting,
                            order_type=res.order_type,
                            status=res.status,
                            exchange_order_id=res.order_id,
                        )
                    )
                else:
                    with self._lock:
                        log_e = self._build_log_entry(
                            cyc_snap.exchange,
                            cyc_snap.pair,
                            "LIVE_SO_REJECTED",
                            redact_secrets(res.message or res.outcome),
                            buy_px,
                            "WARNING",
                            is_live_order=True,
                        )
                        self._remove_pending_order_locked(so_cid, log_entry=log_e)

        # Step 4: Evaluate new Sniper Entry (Tranche 1 ~20% slot budget) across active_pairs
        if vps_mode not in ("paper_full", "live_full"):
            return pg_write_failed
        if vps_mode == "live_full" and not live_balance_sync_ok:
            return pg_write_failed

        for pair in active_pairs:
            with self._lock:
                if not self.bot_running:
                    return pg_write_failed

                entry_px = 0.0
                q_tuple = quotes.get((target_ex, pair))
                if q_tuple is not None:
                    entry_px = q_tuple[2] if q_tuple[2] > 0 else q_tuple[0]
                elif f"{target_ex}|{pair}" in (market_ctx.get("pair_prices") or {}):
                    entry_px = float((market_ctx.get("pair_prices") or {}).get(f"{target_ex}|{pair}") or 0.0)
                elif pair == active_pairs[0]:
                    entry_px = float(market_ctx.get("price") or 0.0)

                rvol = 0.0
                bid_ask_ratio = 1.0
                spread_pct = 0.0
                taker_buy_pct = "NA"
                sig_ctx = None

                if self._has_pending_order(target_ex, pair, "BUY"):
                    reason = "Pending BUY order masih aktif"
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_PENDING_BUY", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue

                open_on_ex = [c for c in self.cycles.values() if not c.closed and c.exchange.upper() == target_ex]
                if len(open_on_ex) >= int(cfg.get("max_open_positions", 2)):
                    reason = f"{len(open_on_ex)}/{int(cfg.get('max_open_positions', 2))} posisi terbuka"
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_MAX_OPEN_POSITIONS", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue

                exp_gate = _EXPOSURE_GOVERNOR.evaluate_entry_exposure(
                    exchange=target_ex,
                    pair=pair,
                    open_cycles=list(self.cycles.values()),
                    cooldown_until_ms_by_pair=self.cooldown_until_ms,
                    now_ms=ts_ms,
                )
                if not exp_gate.allowed:
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_EXPOSURE_GOVERNOR", exp_gate.reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", exp_gate.reason, now_ms=ts_ms)
                    continue

                quote_ccy = "IDR" if pair.endswith("/IDR") else "USDT"
                breached, breach_msg = self._compute_daily_loss_breached(target_ex, quote_ccy, ts_ms)
                if breached:
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_DAILY_LOSS_BREAKER", breach_msg, now_ms=ts_ms)
                    self._record_log(target_ex, pair, "DAILY_LOSS_BREAKER", breach_msg, 0.0, "WARNING")
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", breach_msg, now_ms=ts_ms)
                    continue

                if q_tuple is None and vps_mode == "live_full":
                    reason = "Tidak ada ticker segar dari bursa"
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_NO_FRESH_TICKER", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue

                if entry_px <= 0.0:
                    reason = "Harga entry <= 0"
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_MISSING_PRICE", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue

                sig_ctx = self._extract_signal_context_for_pair(target_ex, pair, market_ctx, struct_4h_snap, entry_px)
                rvol = float(sig_ctx.get("rvol", 0.0))
                bid_ask_ratio = float(sig_ctx.get("bid_ask_ratio", 1.0))
                spread_pct = float(sig_ctx.get("spread_pct", 0.0))
                taker_buy_pct = sig_ctx.get("taker_buy_pct", "NA")
                vol_24h_idr = float(sig_ctx.get("vol_24h_idr", 0.0))

                # Liquidity & Spread Guards
                min_24h_vol = _env_float("MIN_24H_VOLUME_IDR", MIN_24H_VOLUME_IDR, 0.0, 1e15)
                max_spread_pct = _env_float("MAX_SPREAD_PCT", MAX_SPREAD_PCT, 0.01, 100.0)
                if min_24h_vol > 0.0 and vol_24h_idr < min_24h_vol:
                    reason = f"Volume 24j {vol_24h_idr:.0f} < min {min_24h_vol:.0f}"
                    self._log_decision_reason(target_ex, pair, "LIQUIDITY_GUARD", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue

                if spread_pct > max_spread_pct:
                    reason = f"Spread {spread_pct:.2f}% > max {max_spread_pct:.2f}%"
                    self._log_decision_reason(target_ex, pair, "SPREAD_GUARD", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue

                if not sig_ctx["entry_signal_ready"]:
                    sig_code = "ENTRY_SKIP_STALE_CANDLES" if sig_ctx.get("candles_stale") else "ENTRY_SKIP_SIGNAL_NOT_READY"
                    sig_detail = sig_ctx.get("decision_detail") or "Sinyal entry belum siap / stale candles"
                    self._log_decision_reason(target_ex, pair, sig_code, sig_detail, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", sig_detail, now_ms=ts_ms)
                    continue

                regime_ok, _regime_reason = evaluate_market_regime_entry_gate(
                    market_regime=sig_ctx["market_regime"],
                    structural_4h_classification=sig_ctx["structural_4h_classification"],
                    has_15m_60m_bullish_reversal=sig_ctx["has_15m_60m_bullish_reversal"],
                    allow_bearish_spot_reversal_entry=sig_ctx["allow_bearish_spot_reversal_entry"],
                    spot_reversal_confirmation=sig_ctx["spot_reversal_confirmation"],
                )
                if not regime_ok:
                    reg_code = "ENTRY_SKIP_ATR_EXTENSION" if "atr" in str(_regime_reason).lower() else "ENTRY_SKIP_REGIME_GATE"
                    self._log_decision_reason(target_ex, pair, reg_code, _regime_reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", _regime_reason, now_ms=ts_ms)
                    continue

                wallet_key = "idr_available" if quote_ccy == "IDR" else "usdt_available"
                avail_quote = float(self.wallets.get(wallet_key, 0.0))
                cap_alloc_pct = float(cfg.get("capital_allocation_pct") or 90.0) / 100.0
                max_usable = avail_quote * cap_alloc_pct
                configured_cap = float(cfg.get("order_capital") or 0.0)
                total_pair_cap = min(configured_cap, max_usable) if configured_cap > 0 else avail_quote
                if total_pair_cap <= 0.0:
                    reason = "total_pair_cap <= 0"
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_ZERO_CAPITAL", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue

                prec = _PROFIT_GUARD.precision_spec_for(target_ex, pair)
                t1_cap_d = _d(total_pair_cap) * Decimal("0.20")

                base_coin = pair.split("/")[0].upper()
                if base_coin not in ("BTC", "ETH", "SOL"):
                    max_cap_share_low_cap = _env_float("MAX_CAPITAL_SHARE_PER_PAIR_LOW_CAP", MAX_CAPITAL_SHARE_PER_PAIR_LOW_CAP, 0.01, 1.0)
                    total_paper_capital = float(self.wallets.get(wallet_key, 0.0))
                    max_t1_low_cap = _d(total_paper_capital) * _d(max_cap_share_low_cap)
                    if t1_cap_d > max_t1_low_cap:
                        t1_cap_d = max_t1_low_cap
                        total_pair_cap = float(t1_cap_d / Decimal("0.20"))

                if t1_cap_d < prec.min_notional or _d(avail_quote) < t1_cap_d:
                    reason = f"t1_cap={float(t1_cap_d):.4f}, min_notional={float(prec.min_notional):.4f}, avail={avail_quote:.4f}"
                    self._log_decision_reason(
                        target_ex,
                        pair,
                        "ENTRY_SKIP_BELOW_MIN_NOTIONAL",
                        reason,
                        now_ms=ts_ms,
                    )
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue

                bucket = sig_ctx["signal_bucket"] if sig_ctx["signal_bucket"] is not None else (ts_ms // 60_000)
                clean_pair = pair.replace("/", "").lower()
                cycle_id = f"vps-{target_ex.lower()}-{clean_pair}-{bucket}"
                t1_cid = f"{cycle_id}:T1"
                if self._store.has_idempotency_key(t1_cid) or cycle_id in self.cycles:
                    reason = f"Idempotency key {t1_cid} sudah ada"
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_IDEMPOTENT", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue

            if vps_mode == "paper_full":
                self.open_cycle_tranche1_atomic(
                    cycle_id=cycle_id,
                    exchange=target_ex,
                    pair=pair,
                    total_allocated_pair_capital=total_pair_cap,
                    fill_price=entry_px,
                    indodax_fee_mode=str(cfg.get("indodax_fee_mode") or "STANDARD_PPN_PPH"),
                    reason="Auto VPS Paper Entry Tranche 1",
                    now_ms=ts_ms,
                    idempotency_key=t1_cid,
                    market_regime=sig_ctx["market_regime"],
                    structural_4h_classification=sig_ctx["structural_4h_classification"],
                    has_15m_60m_bullish_reversal=sig_ctx["has_15m_60m_bullish_reversal"],
                    allow_bearish_spot_reversal_entry=sig_ctx["allow_bearish_spot_reversal_entry"],
                    spot_reversal_confirmation=sig_ctx["spot_reversal_confirmation"],
                )
                self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "BUY", "Auto VPS Paper Entry Tranche 1", now_ms=ts_ms)
            elif vps_mode == "live_full":
                adapter = self._adapters.get(target_ex)
                if adapter is None:
                    reason = f"Adapter {target_ex} tidak tersedia"
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_NO_ADAPTER", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue
                qty_d = prec.quantize_qty_down(t1_cap_d / _d(entry_px))
                qty_f = float(qty_d)
                order_notional = qty_f * entry_px
                min_notional_f = float(prec.min_notional)
                if order_notional < min_notional_f:
                    reason = f"notional={order_notional}, min_notional={min_notional_f}, pair={pair}"
                    self._log_decision_reason(
                        target_ex,
                        pair,
                        "MIN_NOTIONAL_GUARD",
                        reason,
                        now_ms=ts_ms,
                    )
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue
                if qty_f <= 0.0:
                    reason = f"qty <= 0 setelah step_size {prec.step_size}"
                    self._log_decision_reason(target_ex, pair, "ENTRY_SKIP_QTY_ZERO", reason, now_ms=ts_ms)
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "SKIP", reason, now_ms=ts_ms)
                    continue
                t1_submitting = {
                    "client_order_id": t1_cid,
                    "cycle_id": cycle_id,
                    "exchange": target_ex,
                    "pair": pair,
                    "side": "BUY",
                    "order_type": "MARKET",
                    "tranche_number": 1,
                    "price": entry_px,
                    "quantity": qty_f,
                    "allocated_capital_quote": total_pair_cap,
                    "status": "SUBMITTING",
                    "exchange_order_id": "",
                    "execution_mode": "live_spot",
                    "reason": "Auto VPS Live Entry Tranche 1",
                    "payload": {
                        "market_regime": sig_ctx["market_regime"],
                        "structural_4h_classification": sig_ctx["structural_4h_classification"],
                        "has_15m_60m_bullish_reversal": sig_ctx["has_15m_60m_bullish_reversal"],
                    },
                    "created_at_ms": ts_ms,
                }
                res, failed = self.execute_order(
                    adapter=adapter,
                    pending_order=t1_submitting,
                    post_only=False,
                    price=None,
                )
                if res is None:
                    if failed:
                        pg_write_failed = True
                    continue
                filled_t1_qty = float(res.filled_qty or 0.0)
                if res.status == "FILLED" or (res.status in ("CANCELED", "EXPIRED", "REJECTED") and filled_t1_qty > 0.0):
                    fill_px = res.avg_fill_price if res.avg_fill_price > 0 else entry_px
                    self.open_cycle_tranche1_atomic(
                        cycle_id=cycle_id,
                        exchange=target_ex,
                        pair=pair,
                        total_allocated_pair_capital=total_pair_cap,
                        fill_price=fill_px,
                        indodax_fee_mode=str(cfg.get("indodax_fee_mode") or "STANDARD_PPN_PPH"),
                        reason="Auto VPS Live Entry Tranche 1 Partial Fill" if res.status in ("CANCELED", "EXPIRED", "REJECTED") else "Auto VPS Live Entry Tranche 1",
                        now_ms=ts_ms,
                        idempotency_key=t1_cid,
                        market_regime=sig_ctx["market_regime"],
                        structural_4h_classification=sig_ctx["structural_4h_classification"],
                        has_15m_60m_bullish_reversal=sig_ctx["has_15m_60m_bullish_reversal"],
                        delete_pending_id=t1_cid,
                        skip_wallet_check=(res.status in ("CANCELED", "EXPIRED", "REJECTED")),
                        actual_coin_qty=filled_t1_qty if filled_t1_qty > 0 else None,
                        actual_fee_base=res.fee_base if res.fee_base > 0 else None,
                        actual_fee_quote=res.fee_quote if res.fee_quote > 0 else None,
                    )
                    self._log_shadow_entry(pair, entry_px, rvol, taker_buy_pct, bid_ask_ratio, spread_pct, "BUY", "Auto VPS Live Entry Tranche 1", now_ms=ts_ms)
                elif res.status in ("NEW", "PARTIALLY_FILLED", "AMBIGUOUS"):
                    self._record_pending_order_atomic(
                        dict(
                            t1_submitting,
                            order_type=res.order_type,
                            status=res.status,
                            exchange_order_id=res.order_id,
                        )
                    )
                else:
                    with self._lock:
                        log_e = self._build_log_entry(
                            target_ex,
                            pair,
                            "LIVE_ENTRY_REJECTED",
                            redact_secrets(res.message or res.outcome),
                            entry_px,
                            "WARNING",
                            is_live_order=True,
                        )
                        self._remove_pending_order_locked(t1_cid, log_entry=log_e)
        return pg_write_failed

    def start_bot_atomic(self, payload: Dict[str, Any]) -> None:
        target_mode = (
            _normalize_execution_mode(payload["execution_mode"])
            if isinstance(payload.get("execution_mode"), str)
            else self.execution_mode
        )
        self._require_live_leader_before_mutation(target_mode)
        if self._pg_store.is_enabled and not self._pg_store.set_stop_flag(False):
            raise ValueError("Gagal menghapus flag stop di database; coba lagi.")
        self._stop_latch = False
        self._stop_unsaved = False
        with self._lock:
            if isinstance(payload.get("execution_mode"), str):
                self.execution_mode = _normalize_execution_mode(payload["execution_mode"])
            if isinstance(payload.get("config"), dict):
                cfg = dict(payload["config"])
                if "strategy" in cfg:
                    cfg["strategy"] = _normalize_strategy_id(cfg["strategy"])
                self.config = validate_and_normalize_bot_config(cfg, existing_config=self.config)
            if payload.get("wallets") is not None:
                if self.execution_mode == "live_spot":
                    raise ValueError("Override saldo wallet tidak diizinkan pada mode live_spot.")
                raw_wallets = payload.get("wallets")
                if not isinstance(raw_wallets, dict):
                    raise ValueError("wallets harus berupa objek JSON.")
                unknown = set(raw_wallets.keys()) - _ALLOWED_WALLET_KEYS
                if unknown:
                    raise ValueError(f"Key wallet tidak dikenal: {sorted(unknown)}")
                validated: Dict[str, float] = {}
                for k, v in raw_wallets.items():
                    validated[k] = float(_parse_finite_non_negative_decimal(v, f"wallets.{k}"))
                self.wallets.update(validated)
            self.bot_running = True
            self._persist_meta_all()
        self._sync_pg_if_changed()

    def _refresh_stop_flag(self) -> bool:
        if self._stop_latch:
            if self._stop_unsaved and self._pg_store.is_enabled:
                if self._pg_store.set_stop_flag(True):
                    self._stop_unsaved = False
            with self._lock:
                self.bot_running = False
            return True
        if not self._pg_store.is_enabled:
            return False
        flag = self._pg_store.get_stop_flag()
        if flag is True:
            with self._lock:
                self._stop_latch = True
                self.bot_running = False
            return True
        if flag is None and _normalize_execution_mode(self.execution_mode) == "live_spot":
            with self._lock:
                self.bot_running = False
            return True
        return False

    def stop_bot_atomic(self, reason: str = "Bot stopped") -> bool:
        """[FIX: AUDIT-2] Emergency Stop / Stop Bot ONLY halts bot_running; NEVER sells underwater positions."""
        persisted = True
        if self._pg_store.is_enabled:
            persisted = bool(self._pg_store.set_stop_flag(True))
        with self._lock:
            self._stop_latch = True
            self._stop_unsaved = not persisted
            self.bot_running = False
            ex = str(self.config.get("target_exchange", "INDODAX")).upper()
            pr = str((self.config.get("active_pairs") or ["BTC/IDR"])[0]).upper()
            log_entry = self._build_log_entry(ex, pr, "BOT_STOPPED", reason, 0.0, "CLOSED")
            self.execution_logs = ([log_entry] + self.execution_logs)[:60]
            self._store.commit_atomic(
                meta_items=self._meta_snapshot_dict(),
                execution_log=log_entry,
            )
        self._sync_pg_if_changed()
        return persisted

    def reset_simulation_atomic(self, body: Dict[str, Any]) -> None:
        with self._lock:
            # Live Spot owns real exchange balances: never reset wallets,
            # positions, stats or history from a simulation reset request.
            if self.execution_mode == "live_spot":
                raise LiveSpotResetForbidden("Reset simulasi tidak diizinkan pada mode live_spot.")

            restore_usdt = (
                float(_parse_finite_non_negative_decimal(body["restore_usdt"], "restore_usdt"))
                if body.get("restore_usdt") is not None
                else float(_d(self.wallets["usdt_initial_capital"]))
            )
            restore_idr = (
                float(_parse_finite_non_negative_decimal(body["restore_idr"], "restore_idr"))
                if body.get("restore_idr") is not None
                else float(_d(self.wallets["idr_initial_capital"]))
            )

            self.bot_running = False

            live_cycle_ids = {
                cid for cid, mode in self.cycle_modes.items() if mode == "live_spot"
            }
            self.cycles = {cid: c for cid, c in self.cycles.items() if cid in live_cycle_ids}
            self.cycle_modes = {cid: m for cid, m in self.cycle_modes.items() if cid in live_cycle_ids}
            self.pending_exchange_orders = {
                k: v for k, v in self.pending_exchange_orders.items() if _normalize_execution_mode(v.get("execution_mode")) == "live_spot"
            }
            self.closed_trades = [t for t in self.closed_trades if bool(t.get("is_live_order"))]
            self.execution_logs = [l for l in self.execution_logs if bool(l.get("is_live_order"))]
            self.cooldown_until_ms.clear()
            self.last_market_context.clear()
            self.last_structural_4h = None
            self.last_alarms = []
            self.pending_fvg_orders = []

            self.wallets["usdt_available"] = restore_usdt
            self.wallets["idr_available"] = restore_idr
            self.wallets["usdt_initial_capital"] = restore_usdt
            self.wallets["idr_initial_capital"] = restore_idr
            self.stats = {
                "realized_net_pnl_usdt": 0.0,
                "realized_net_pnl_idr": 0.0,
                "total_fees_taxes_usdt": 0.0,
                "total_fees_taxes_idr": 0.0,
                "total_trades_closed": 0,
                "total_wins": 0,
            }
            self._store.reset_simulation_records_atomic(self._meta_snapshot_dict())
        self._sync_pg_if_changed()

    def update_config_atomic(self, payload: Dict[str, Any]) -> None:
        self._require_live_leader_before_mutation()
        with self._lock:
            cfg = dict(payload)
            if "strategy" in cfg:
                cfg["strategy"] = _normalize_strategy_id(cfg["strategy"])
            self.config = validate_and_normalize_bot_config(cfg, existing_config=self.config)
            self._persist_meta_all()
        self._sync_pg_if_changed()

    def update_paper_balance_atomic(self, payload: Dict[str, Any]) -> Dict[str, float]:
        """Updates PAPER virtual wallets atomically in SQLite & Neon bot_state_store; never touches LIVE state."""
        if not isinstance(payload, dict):
            raise ValueError("Payload harus berupa objek JSON dengan field 'usdt' dan 'idr'.")
        if "usdt" not in payload or "idr" not in payload:
            raise ValueError("Field 'usdt' dan 'idr' wajib diisi.")
        raw_usdt = payload.get("usdt")
        raw_idr = payload.get("idr")
        if (
            raw_usdt is None
            or raw_idr is None
            or isinstance(raw_usdt, (dict, list))
            or isinstance(raw_idr, (dict, list))
            or (isinstance(raw_usdt, str) and not raw_usdt.strip())
            or (isinstance(raw_idr, str) and not raw_idr.strip())
        ):
            raise ValueError("Field 'usdt' dan 'idr' harus berupa angka valid (>= 0).")
        usdt_val = float(_parse_finite_non_negative_decimal(raw_usdt, "usdt"))
        idr_val = float(_parse_finite_non_negative_decimal(raw_idr, "idr"))
        if not math.isfinite(usdt_val) or not math.isfinite(idr_val):
            raise ValueError("Nilai 'usdt' dan 'idr' harus finite.")

        with self._lock:
            if self.execution_mode == "live_spot":
                raise LiveSpotResetForbidden("Perubahan saldo virtual paper tidak diizinkan pada mode live_spot.")
            self.wallets["usdt_available"] = usdt_val
            self.wallets["idr_available"] = idr_val
            self.wallets["usdt_initial_capital"] = usdt_val
            self.wallets["idr_initial_capital"] = idr_val
            self._persist_meta_all()
            wallets_out = dict(self.wallets)
        self._sync_pg_if_changed()
        return wallets_out

    def snapshot_state(
        self,
        exchange: Optional[str] = None,
        pair: Optional[str] = None,
        macro_tf: Optional[str] = None,
        chart_tf: Optional[str] = None,
    ) -> Dict[str, Any]:
        clean_macro_tf = str(macro_tf).strip().lower() if macro_tf else None
        clean_chart_tf = str(chart_tf).strip().lower() if chart_tf else None
        if clean_macro_tf and clean_macro_tf not in _ALLOWED_MACRO_TFS:
            raise ValueError(f"macro_tf '{macro_tf}' tidak valid; diizinkan: {sorted(_ALLOWED_MACRO_TFS)}")
        if clean_chart_tf and clean_chart_tf not in _ALLOWED_CHART_TFS:
            raise ValueError(f"chart_tf '{chart_tf}' tidak valid; diizinkan: {sorted(_ALLOWED_CHART_TFS)}")

        with self._lock:
            ex = (exchange or self.config.get("target_exchange") or "INDODAX").upper()
            pairs = self.config.get("active_pairs") or ["BTC/IDR"]
            pr = (pair or pairs[0]).upper()
            strategy_id = _normalize_strategy_id(self.config.get("strategy"))
            open_pos_dtos: List[Dict[str, Any]] = []
            live_prices: Dict[str, float] = {}
            for cyc in self.cycles.values():
                if cyc.closed:
                    continue
                pt = build_position_telemetry(cyc, _PROFIT_GUARD)
                if pt.current_price > 0:
                    live_prices[f"{pt.exchange.lower()}|{pt.pair}"] = pt.current_price
                cyc_is_live = self.cycle_modes.get(cyc.cycle_id, self.execution_mode) == "live_spot"
                open_pos_dtos.append(
                    {
                        "id": pt.cycle_id,
                        "exchange": pt.exchange,
                        "pair": pt.pair,
                        "strategy": strategy_id,
                        "side": "LONG",
                        "entry_price": pt.avg_entry_price,
                        "avg_entry_price": pt.avg_entry_price,
                        "current_price": pt.current_price,
                        "highest_price_seen": max(pt.current_price, pt.peak_price_since_bep),
                        "peak_price_since_bep": pt.peak_price_since_bep,
                        "break_even_price": pt.net_bep_price,
                        "min_profitable_exit_price": pt.min_profitable_exit_price,
                        "capital_allocated": pt.total_invested_capital_quote,
                        "acquired_coin_qty": pt.total_coin_qty,
                        "entry_fee_and_tax_paid": pt.total_entry_fees_taxes_quote,
                        "round_trip_fee_tax_pct": pt.round_trip_cost_pct,
                        "unrealized_net_pnl_percent": pt.current_net_pnl_pct,
                        "unrealized_net_pnl_value": pt.current_net_pnl_quote,
                        "opened_at_label": "VPS Spot Cycle",
                        "is_live_order": cyc_is_live,
                        "breakeven_locked": pt.profit_floor_locked,
                        "profit_floor_locked": pt.profit_floor_locked,
                        "dynamic_stop_loss_price": pt.min_profitable_exit_price if pt.profit_floor_locked else 0.0,
                        "active_tranches": pt.active_tranches,
                        "max_tranches": pt.max_tranches,
                        "tranche_capital_pct_used": pt.tranche_capital_pct_used,
                        "recovery_mode": pt.recovery_mode,
                        "sell_blocked_count": pt.sell_blocked_count,
                        "last_sell_gate_status": pt.last_sell_gate_status,
                        "best_bid_price": pt.best_bid_price,
                        "best_ask_price": pt.current_price,
                    }
                )
            cfg_out = dict(self.config)
            cfg_out["strategy"] = strategy_id
            target_ex = str(cfg_out.get("target_exchange") or ex).upper()
            vps_mode, vps_mode_reason = resolve_vps_runtime_mode(self.execution_mode, target_ex, self._adapters)
            ex_conn_status = {
                ex_name: adapter.credentials_status()
                for ex_name, adapter in self._adapters.items()
            }
            ctx_msg = str(self.last_market_context.get("message") or "").strip()
            if vps_mode == "live_blocked_no_credentials" and not ctx_msg:
                ctx_msg = vps_mode_reason
            why_no = self._why_no_entry()
            payload = {
                "status": "ok",
                "timestamp_ms": int(time.time() * 1000),
                "exchange": ex,
                "pair": pr,
                "macro_tf": clean_macro_tf or "4h",
                "chart_tf": clean_chart_tf or str(cfg_out.get("entry_timeframe", "15m")),
                "bot_running": self.bot_running,
                "is_running": self.bot_running,
                "execution_mode": _normalize_execution_mode(self.execution_mode),
                "vps_runtime_mode": vps_mode,
                "vps_runtime_mode_reason": vps_mode_reason,
                "exchange_connection_status": ex_conn_status,
                "pending_orders_count": len(self.pending_exchange_orders),
                "pending_exchange_orders": [
                    {
                        "client_order_id": str(o.get("client_order_id") or ""),
                        "cycle_id": str(o.get("cycle_id") or ""),
                        "exchange": str(o.get("exchange") or ""),
                        "pair": str(o.get("pair") or ""),
                        "side": str(o.get("side") or ""),
                        "order_type": str(o.get("order_type") or ""),
                        "tranche_number": int(o.get("tranche_number") or 1),
                        "price": float(o.get("price") or 0.0),
                        "quantity": float(o.get("quantity") or 0.0),
                        "status": str(o.get("status") or ""),
                        "reason": redact_secrets(str(o.get("reason") or "")),
                    }
                    for o in self.pending_exchange_orders.values()
                ],
                "why_no_entry": why_no,
                "last_market_context_message": redact_secrets(ctx_msg) if ctx_msg else why_no["summary"],
                "no_loss_sell_invariant_active": True,
                "safe_max_pairs": _EXPOSURE_GOVERNOR.safe_max_pairs_for(ex),
                "wallets": dict(self.wallets),
                "stats": dict(self.stats),
                "live_stats": dict(self.live_stats),
                "config": cfg_out,
                "open_positions": open_pos_dtos,
                "closed_trades": list(self.closed_trades[:40]),
                "execution_logs": [
                    (
                        dict(log_item, detail_id=redact_secrets(str(log_item.get("detail_id") or "")))
                        if isinstance(log_item, dict)
                        else log_item
                    )
                    for log_item in self.execution_logs[:60]
                ],
                "pending_fvg_orders": list(self.pending_fvg_orders),
                "live_prices": live_prices,
                "structural_4h": self.last_structural_4h,
                "tier_alarms": list(self.last_alarms[-20:]),
                "heartbeat_error_count": self.heartbeat_error_count,
                "last_heartbeat_error": redact_secrets(self.last_heartbeat_error),
                "decision_reasons_by_pair": {k: dict(v) for k, v in self._decision_reasons_by_pair.items()},
                "message": vps_mode_reason if vps_mode == "live_blocked_no_credentials" else "VPS Profit-Only Guard (NO_LOSS_SELL) aktif",
            }
            if self.last_market_context:
                for mk in ("price", "high_24h", "low_24h", "change_24h", "confluence_score", "rsi14", "market_regime", "summary", "candles"):
                    if mk in self.last_market_context:
                        payload[mk] = self.last_market_context[mk]
            return _sanitize_json_tree(payload)

    def _why_no_entry(self) -> Dict[str, Any]:
        recent = [dict(r) for r in self._decision_reasons[-5:]]
        target_ex = str(self.config.get("target_exchange") or "INDODAX").upper()
        vps_mode, _ = resolve_vps_runtime_mode(self.execution_mode, target_ex, self._adapters)
        if self._stop_latch or not self.bot_running:
            summary = "Bot belum berjalan (STOPPED)"
        elif self._pg_store.is_enabled and _normalize_execution_mode(self.execution_mode) == "live_spot" and not self._is_leader:
            summary = "Instance ini bukan leader aktif"
        elif recent:
            last_r = recent[-1]
            summary = f"{last_r.get('pair', '')} {last_r.get('code', '')}: {last_r.get('reason', '')}".strip()
        else:
            summary = f"Menunggu sinyal atau tick berikutnya ({vps_mode})"
        return {"summary": redact_secrets(summary), "recent": recent}


class _LazyVpsRuntime:
    """Defers SQLite runtime-state opening until a route actually needs it."""

    def __init__(self) -> None:
        object.__setattr__(self, "_instance", None)

    def get(self) -> VpsBotRuntime:
        inst = object.__getattribute__(self, "_instance")
        if inst is None:
            inst = VpsBotRuntime()
            object.__setattr__(self, "_instance", inst)
        return inst

    def __getattr__(self, name: str) -> Any:
        return getattr(self.get(), name)

    def __setattr__(self, name: str, value: Any) -> None:
        if name == "_instance":
            object.__setattr__(self, name, value)
        else:
            setattr(self.get(), name, value)


_VPS_RUNTIME = _LazyVpsRuntime()


MAX_CANDLES_PER_REQUEST = 1000
MAX_REQUEST_BODY_BYTES = 2_000_000


class AuthRateLimiter:
    """Small thread-safe sliding-window limiter for failed token authentication attempts per IP."""

    def __init__(self, max_attempts: int = 30, window_sec: float = 60.0) -> None:
        self.max_attempts = max(1, int(max_attempts))
        self.window_sec = max(1.0, float(window_sec))
        self._events: Dict[str, List[float]] = {}
        self._lock = threading.Lock()

    def is_blocked(self, key: str, now_sec: float) -> Tuple[bool, float]:
        with self._lock:
            stamps = [t for t in self._events.get(key, []) if now_sec - t < self.window_sec]
            self._events[key] = stamps
            if len(stamps) >= self.max_attempts:
                retry_after = max(0.0, self.window_sec - (now_sec - stamps[0]))
                return True, retry_after
            return False, 0.0

    def record_failure(self, key: str, now_sec: float) -> Tuple[bool, float]:
        return self.check_and_record(key, now_sec)

    def check_and_record(self, key: str, now_sec: float) -> Tuple[bool, float]:
        with self._lock:
            stamps = [t for t in self._events.get(key, []) if now_sec - t < self.window_sec]
            if len(stamps) >= self.max_attempts:
                self._events[key] = stamps
                retry_after = max(0.0, self.window_sec - (now_sec - stamps[0]))
                return False, retry_after
            stamps.append(now_sec)
            self._events[key] = stamps
            return True, 0.0


_AUTH_RATE_LIMITER = AuthRateLimiter()


def check_api_token_status(x_api_token: Optional[str]) -> Tuple[bool, int, str]:
    expected = os.environ.get("QUANTUM_API_TOKEN", "").strip()
    if not expected:
        return False, 503, "QUANTUM_API_TOKEN belum dikonfigurasi pada server (fail-closed)."
    provided = (x_api_token or "").strip()
    if not provided or not hmac.compare_digest(provided.encode("utf-8"), expected.encode("utf-8")):
        return False, 401, "Invalid X-API-Token"
    return True, 200, "OK"


def verify_api_token_for_ip(
    x_api_token: Optional[str],
    client_ip: str = "unknown",
    limiter: Optional[AuthRateLimiter] = None,
    now_sec: Optional[float] = None,
) -> Tuple[bool, int, str, float]:
    """
    [T5] Tracks only FAILED auth attempts per client IP.
    A valid owner token checked via constant-time compare is never locked out with HTTP 429.
    """
    ok, status_code, detail = check_api_token_status(x_api_token)
    if ok:
        return True, 200, "OK", 0.0
    if status_code == 503:
        return False, 503, detail, 0.0
    active_limiter = limiter or _AUTH_RATE_LIMITER
    ts = time.monotonic() if now_sec is None else now_sec
    key = (client_ip or "unknown").strip() or "unknown"
    allowed, retry_after = active_limiter.record_failure(key, ts)
    if not allowed:
        return (
            False,
            429,
            f"Terlalu banyak percobaan autentikasi gagal. Coba lagi {retry_after:.0f} detik.",
            retry_after,
        )
    return False, 401, detail, 0.0


# =============================================================================
# 5. FASTAPI ASYNC HTTP ROUTER
# =============================================================================

if HAS_FASTAPI:
    class CandleDto(BaseModel):
        timestamp_ms: int
        open: float
        high: float
        low: float
        close: float
        volume: float

    class AnalyzeRequestDto(BaseModel):
        exchange: str = Field(default="INDODAX")
        pair: str = Field(default="BTC/IDR")
        live_price: float = Field(gt=0)
        timestamp_ms: int
        candles_15m: List[CandleDto] = Field(min_length=1, max_length=MAX_CANDLES_PER_REQUEST)
        candles_1h: Optional[List[CandleDto]] = Field(default=None, max_length=MAX_CANDLES_PER_REQUEST)
        candles_4h: Optional[List[CandleDto]] = Field(default=None, max_length=MAX_CANDLES_PER_REQUEST)
        candles_1d: Optional[List[CandleDto]] = Field(default=None, max_length=MAX_CANDLES_PER_REQUEST)

    async def _runtime_heartbeat_loop(interval_sec: float = 15.0) -> None:
        while True:
            try:
                await asyncio.to_thread(_VPS_RUNTIME.run_background_tick)
            except asyncio.CancelledError:
                raise
            except Exception as exc:  # noqa: BLE001
                _VPS_RUNTIME.record_heartbeat_error(exc)
            await asyncio.sleep(interval_sec)

    @asynccontextmanager
    async def _app_lifespan(_app: FastAPI):
        await asyncio.to_thread(_VPS_RUNTIME.get)
        bg_task = asyncio.create_task(_runtime_heartbeat_loop(15.0))
        try:
            yield
        finally:
            bg_task.cancel()
            try:
                await bg_task
            except asyncio.CancelledError:
                pass

    app = FastAPI(title="Quantum Pro Quantitative API", version="3.1.0", lifespan=_app_lifespan)

    @app.middleware("http")
    async def _limit_request_body(request: Request, call_next):
        raw_len = request.headers.get("content-length")
        if raw_len:
            try:
                body_len = int(raw_len)
            except ValueError:
                body_len = 0
            if body_len > MAX_REQUEST_BODY_BYTES:
                return JSONResponse(
                    status_code=413,
                    content={"detail": f"Request body terlalu besar (> {MAX_REQUEST_BODY_BYTES} bytes)."},
                )
        return await call_next(request)

    def _client_ip_from_request(request: Request) -> str:
        return request.client.host if request.client and request.client.host else "unknown"

    def _verify_api_token(x_api_token: Optional[str], request: Request) -> None:
        ok, status_code, detail, retry_after = verify_api_token_for_ip(
            x_api_token,
            client_ip=_client_ip_from_request(request),
            limiter=_AUTH_RATE_LIMITER,
        )
        if not ok:
            headers = {"Retry-After": str(int(retry_after) + 1)} if status_code == 429 else None
            raise HTTPException(status_code=status_code, detail=detail, headers=headers)

    @app.get("/health")
    async def health() -> Dict[str, Any]:
        # Unauthenticated: never expose bot/exchange/runtime status.
        return {"status": "ok", "service": "quantpulse-backend"}

    @app.get("/api/v1/fees/{exchange}/{base}/{quote}")
    async def get_static_fees(exchange: str, base: str, quote: str) -> Dict[str, Any]:
        spec = ExchangeFeeRegistry.official_spec_for(exchange, f"{base}/{quote}")
        return _sanitize_json_tree(
            asdict(spec)
            | {
                "taker_roundtrip_pct": round(spec.taker_roundtrip_pct, 4),
                "maker_roundtrip_pct": round(spec.maker_roundtrip_pct, 4),
            }
        )

    @app.get("/api/v1/signals/history")
    async def get_signal_history(
        request: Request,
        exchange: Optional[str] = None,
        pair: Optional[str] = None,
        limit: int = 50,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        safe_limit = max(1, min(500, int(limit)))
        rows = await asyncio.to_thread(_DEFAULT_LEDGER.get_history, exchange=exchange, pair=pair, limit=safe_limit)
        return _sanitize_json_tree({"count": len(rows), "signals": rows})

    @app.post("/api/v1/analyze")
    async def analyze_endpoint(
        request: Request,
        req: AnalyzeRequestDto,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        try:
            to_c = lambda lst: [OhlcvCandle(c.timestamp_ms, c.open, c.high, c.low, c.close, c.volume) for c in lst]
            async with _PAIR_LOCKS.async_lock(req.exchange, req.pair):
                result = await asyncio.to_thread(
                    analyze_market_snapshot,
                    exchange=req.exchange,
                    pair=req.pair,
                    live_price=req.live_price,
                    timestamp_ms=req.timestamp_ms,
                    candles_15m=to_c(req.candles_15m),
                    candles_1h=to_c(req.candles_1h) if req.candles_1h else None,
                    candles_4h=to_c(req.candles_4h) if req.candles_4h else None,
                    candles_1d=to_c(req.candles_1d) if req.candles_1d else None,
                )
            return _sanitize_json_tree(result)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc

    class Structural4hRequestDto(BaseModel):
        exchange: str = Field(default="INDODAX")
        pair: str = Field(default="BTC/IDR")
        live_price: float = Field(gt=0)
        timestamp_ms: Optional[int] = None
        candles_4h: List[CandleDto] = Field(min_length=1, max_length=MAX_CANDLES_PER_REQUEST)
        benchmark_candles_4h: Optional[List[CandleDto]] = Field(default=None, max_length=MAX_CANDLES_PER_REQUEST)
        indodax_implied_usdt_price: Optional[float] = None
        benchmark_usdt_price: Optional[float] = None

    class ProfitGuardEvalRequestDto(BaseModel):
        cycle_id: str = Field(default="cycle-1")
        exchange: str = Field(default="INDODAX")
        pair: str = Field(default="BTC/IDR")
        total_allocated_pair_capital: float = Field(gt=0)
        fill_price: float = Field(gt=0)
        best_bid_price: float = Field(gt=0)
        indodax_fee_mode: str = Field(default="STANDARD_PPN_PPH")
        force_exit_requested: bool = False
        candles_4h: List[CandleDto] = Field(min_length=1, max_length=MAX_CANDLES_PER_REQUEST)
        timestamp_ms: Optional[int] = None

    class ClosePositionRequestDto(BaseModel):
        cycle_id: str
        best_bid_price: float = Field(gt=0)
        trigger_reason: str = Field(default="MANUAL_OVERRIDE")

    @app.post("/api/v1/structural-4h")
    async def evaluate_structural_4h_endpoint(
        request: Request,
        req: Structural4hRequestDto,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        try:
            to_c = lambda lst: [OhlcvCandle(c.timestamp_ms, c.open, c.high, c.low, c.close, c.volume) for c in lst]
            async with _PAIR_LOCKS.async_lock(req.exchange, req.pair):
                return await asyncio.to_thread(
                    evaluate_structural_4h_and_profit_guard,
                    exchange=req.exchange,
                    pair=req.pair,
                    live_price=req.live_price,
                    candles_4h=to_c(req.candles_4h),
                    now_ms=req.timestamp_ms,
                    benchmark_candles_4h=to_c(req.benchmark_candles_4h) if req.benchmark_candles_4h else None,
                    indodax_implied_usdt_price=req.indodax_implied_usdt_price,
                    benchmark_usdt_price=req.benchmark_usdt_price,
                )
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc

    @app.post("/api/v1/profit-guard/evaluate")
    async def evaluate_profit_guard_endpoint(
        request: Request,
        req: ProfitGuardEvalRequestDto,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        try:
            ex_u = req.exchange.strip().upper()
            pr_u = req.pair.strip().upper()
            fee_mode_u = req.indodax_fee_mode.strip().upper()
            if ex_u == "INDODAX" and fee_mode_u not in VALID_INDODAX_FEE_MODES:
                raise ValueError(f"indodax_fee_mode '{fee_mode_u}' tidak valid.")
            to_c = lambda lst: [OhlcvCandle(c.timestamp_ms, c.open, c.high, c.low, c.close, c.volume) for c in lst]
            async with _PAIR_LOCKS.async_lock(ex_u, pr_u):
                # Pure dry-run: read under _VPS_RUNTIME._lock and clone via deepcopy
                # so live in-memory cycle state is never mutated by an evaluate request.
                with _VPS_RUNTIME._lock:
                    live_cycle = _VPS_RUNTIME.cycles.get(req.cycle_id)
                    staged = copy.deepcopy(live_cycle) if live_cycle is not None else None
                if staged is None:
                    staged = _PROFIT_GUARD.create_cycle_with_tranche1(
                        cycle_id=req.cycle_id,
                        exchange=ex_u,
                        pair=pr_u,
                        total_allocated_pair_capital=req.total_allocated_pair_capital,
                        fill_price=req.fill_price,
                        indodax_fee_mode=(
                            "INDODAX_USDT" if ex_u == "INDODAX" and pr_u.endswith("/USDT") else fee_mode_u
                        ),
                        now_ms=req.timestamp_ms,
                    )
                res = await asyncio.to_thread(
                    evaluate_structural_4h_and_profit_guard,
                    exchange=ex_u,
                    pair=pr_u,
                    live_price=req.best_bid_price,
                    candles_4h=to_c(req.candles_4h),
                    now_ms=req.timestamp_ms,
                    cycle=staged,
                    force_exit_requested=req.force_exit_requested,
                )
                res["dry_run"] = True
                return res
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc

    @app.post("/api/bot/close-position")
    async def close_position_with_guard_endpoint(
        request: Request,
        req: ClosePositionRequestDto,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        with _VPS_RUNTIME._lock:
            cyc = _VPS_RUNTIME.cycles.get(req.cycle_id)
            if cyc is None:
                raise HTTPException(status_code=404, detail=f"Cycle {req.cycle_id} not found")
            cyc_exchange = cyc.exchange
            cyc_pair = cyc.pair
        async with _PAIR_LOCKS.async_lock(cyc_exchange, cyc_pair):
            try:
                decision = await asyncio.to_thread(
                    _VPS_RUNTIME.close_position_atomic,
                    req.cycle_id,
                    req.best_bid_price,
                    req.trigger_reason,
                )
            except (LiveSpotCloseForbidden, NotLeaderError) as exc:
                raise HTTPException(status_code=409, detail=redact_secrets(str(exc))) from exc
            except KeyError as exc:
                raise HTTPException(status_code=404, detail=f"Cycle {req.cycle_id} not found") from exc
            state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        return _sanitize_json_tree(
            {
                "ok": decision.allowed,
                "status": decision.status.value,
                "action_code": decision.action_code,
                "message": decision.reason,
                "state": state,
            }
        )

    @app.get("/api/state")
    async def get_vps_state(
        request: Request,
        exchange: Optional[str] = None,
        pair: Optional[str] = None,
        macro_tf: Optional[str] = None,
        chart_tf: Optional[str] = None,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        try:
            return await asyncio.to_thread(
                _VPS_RUNTIME.snapshot_state,
                exchange=exchange,
                pair=pair,
                macro_tf=macro_tf,
                chart_tf=chart_tf,
            )
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=redact_secrets(str(exc))) from exc

    @app.post("/api/bot/start")
    async def start_vps_bot(
        request: Request,
        payload: Dict[str, Any],
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        try:
            await asyncio.to_thread(_VPS_RUNTIME.start_bot_atomic, payload)
        except NotLeaderError as exc:
            raise HTTPException(status_code=409, detail=redact_secrets(str(exc))) from exc
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=redact_secrets(str(exc))) from exc
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        return {"ok": True, "status": "RUNNING", "bot_running": True, "is_running": True, "state": state}

    @app.post("/api/bot/stop")
    async def stop_vps_bot(
        request: Request,
        payload: Optional[Dict[str, Any]] = None,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Any:
        _verify_api_token(x_api_token, request)
        reason = str((payload or {}).get("reason", "Bot stopped"))
        persisted = await asyncio.to_thread(_VPS_RUNTIME.stop_bot_atomic, reason)
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        resp_body = {
            "ok": True,
            "status": "STOPPED",
            "bot_running": False,
            "is_running": False,
            "stop_persisted": persisted,
            "message": redact_secrets(reason),
            "state": state,
        }
        if not persisted:
            return JSONResponse(status_code=202, content=_sanitize_json_tree(resp_body))
        return resp_body

    @app.post("/api/bot/emergency-stop")
    async def emergency_stop_vps_bot(
        request: Request,
        payload: Optional[Dict[str, Any]] = None,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Any:
        _verify_api_token(x_api_token, request)
        reason = str((payload or {}).get("reason", "Emergency Stop VPS aktif: entry & Safety Order dihentikan"))
        persisted = await asyncio.to_thread(_VPS_RUNTIME.stop_bot_atomic, reason)
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        resp_body = {
            "ok": True,
            "status": "STOPPED",
            "bot_running": False,
            "is_running": False,
            "stop_persisted": persisted,
            "message": redact_secrets(reason),
            "state": state,
        }
        if not persisted:
            return JSONResponse(status_code=202, content=_sanitize_json_tree(resp_body))
        return resp_body

    @app.post("/api/simulation/reset")
    async def reset_vps_simulation(
        request: Request,
        payload: Optional[Dict[str, Any]] = None,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        try:
            await asyncio.to_thread(_VPS_RUNTIME.reset_simulation_atomic, payload or {})
        except LiveSpotResetForbidden as exc:
            raise HTTPException(status_code=409, detail=redact_secrets(str(exc))) from exc
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=redact_secrets(str(exc))) from exc
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        return {"ok": True, "status": "RESET", "bot_running": _VPS_RUNTIME.bot_running, "state": state}

    @app.post("/api/bot/config")
    async def update_vps_config(
        request: Request,
        payload: Dict[str, Any],
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        try:
            await asyncio.to_thread(_VPS_RUNTIME.update_config_atomic, payload)
        except NotLeaderError as exc:
            raise HTTPException(status_code=409, detail=redact_secrets(str(exc))) from exc
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=redact_secrets(str(exc))) from exc
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        return {"ok": True, "status": "UPDATED", "bot_running": _VPS_RUNTIME.bot_running, "state": state}

    @app.post("/api/paper/balance")
    async def update_paper_balance(
        request: Request,
        payload: Dict[str, Any],
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        try:
            await asyncio.to_thread(_VPS_RUNTIME.update_paper_balance_atomic, payload)
        except LiveSpotResetForbidden as exc:
            raise HTTPException(status_code=409, detail=redact_secrets(str(exc))) from exc
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=redact_secrets(str(exc))) from exc
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        return _sanitize_json_tree(
            {
                "ok": True,
                "status": "UPDATED",
                "bot_running": state["bot_running"],
                "wallets": state["wallets"],
                "state": state,
            }
        )

    @app.post("/api/bot/pending/resolve-manual")
    async def resolve_pending_manual_endpoint(
        request: Request,
        payload: Dict[str, Any],
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        cid = str((payload or {}).get("client_order_id") or "").strip()
        reason = str((payload or {}).get("reason") or "")
        try:
            ok, message = await asyncio.to_thread(
                _VPS_RUNTIME.manually_resolve_pending_order_atomic,
                cid,
                reason,
            )
        except NotLeaderError as exc:
            raise HTTPException(status_code=409, detail=redact_secrets(str(exc))) from exc
        if not ok:
            raise HTTPException(status_code=404, detail=redact_secrets(message))
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        return {"ok": True, "status": "RESOLVED_MANUAL", "message": redact_secrets(message), "state": state}
else:  # pragma: no cover
    app = None
