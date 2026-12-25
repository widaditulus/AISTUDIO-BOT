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
from decimal import Decimal, InvalidOperation
from enum import Enum
import hmac
import json
import logging
import math
import os
from pathlib import Path
import sqlite3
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
    ProfitGuardExecutor,
    SellGateDecision,
    TrancheFill,
    TrancheRecoveryCycle,
    VALID_INDODAX_FEE_MODES,
    _d,
    default_bot_config_for_exchange,
    evaluate_market_regime_entry_gate,
    validate_and_normalize_bot_config,
)
from backend.api.telemetry_schema import (
    _sanitize_json_tree,
    build_dashboard_telemetry,
    build_position_telemetry,
    build_structural_4h_telemetry,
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

    def commit_atomic(
        self,
        *,
        cycle: Optional[TrancheRecoveryCycle] = None,
        execution_mode: str = "paper",
        idempotency: Optional[Tuple[str, str, str, str, str, int]] = None,
        meta_items: Optional[Dict[str, Any]] = None,
        closed_trade: Optional[Dict[str, Any]] = None,
        execution_log: Optional[Dict[str, Any]] = None,
    ) -> None:
        now_ms = int(time.time() * 1000)
        with self._lock, self._conn:
            if idempotency is not None:
                idk, cid, ex, pr, side, tnum = idempotency
                self._insert_idempotency_cur(idk, cid, ex, pr, side, tnum, execution_mode, now_ms)
            if cycle is not None:
                self._upsert_cycle_cur(cycle, execution_mode, now_ms)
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

    def close(self) -> None:
        with self._lock:
            self._conn.close()


class VpsBotRuntime:
    """
    Thread-safe & crash-recoverable VPS simulation & Profit-Only Guard state container
    with SQLite WAL persistence, Safe_Max_Pairs governor, and Android /api/state parity.
    """

    def __init__(self, db_path: Optional[str] = None) -> None:
        self._lock = threading.RLock()
        self._store = VpsStateStore(db_path=db_path)
        self.started_at = time.time()
        self.bot_running = False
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
        self.closed_trades: List[Dict[str, Any]] = []
        self.execution_logs: List[Dict[str, Any]] = []
        self.pending_fvg_orders: List[Dict[str, Any]] = []
        self.cooldown_until_ms: Dict[str, int] = {}
        self.last_structural_4h: Optional[Dict[str, Any]] = None
        self.last_alarms: List[Dict[str, Any]] = []
        self.last_market_context: Dict[str, Any] = {}
        self.heartbeat_error_count = 0
        self.last_heartbeat_error = ""
        self._restore_from_store()

    def _restore_from_store(self) -> None:
        """[FIX: AUDIT-4] Restores full persisted runtime state atomically on boot/recovery."""
        with self._lock:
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
            self.closed_trades = self._store.load_closed_trades(limit=100)
            self.execution_logs = self._store.load_execution_logs(limit=100)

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
                "detail_id": detail_id,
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
    ) -> Tuple[Optional[TrancheRecoveryCycle], str]:
        """
        [FIX: AUDIT-4] Opens Tranche 1 atomically in SQLite with Safe_Max_Pairs & cooldown governor,
        Market Regime Safety Lock (BEARISH_CORRECTION / 4H Bull Trap guard),
        and idempotent recovery protection (zero duplicate Tranche 1 orders on crash/restart).
        """
        ex = exchange.strip().upper()
        pr = pair.strip().upper()
        idem_key = idempotency_key or f"{cycle_id}:T1"
        with self._lock:
            if cycle_id in self.cycles and not self.cycles[cycle_id].closed:
                return self.cycles[cycle_id], "IDEMPOTENT_EXISTING_CYCLE"
            if self._store.has_idempotency_key(idem_key):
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
            )
            t1 = cycle.tranches[0]
            wallet_key = "idr_available" if cycle.quote_currency == "IDR" else "usdt_available"
            fee_key = "total_fees_taxes_idr" if cycle.quote_currency == "IDR" else "total_fees_taxes_usdt"
            wallet_bal_d = _d(self.wallets.get(wallet_key, 0.0))
            if wallet_bal_d < t1.gross_capital_quote:
                return None, f"Saldo {cycle.quote_currency} tidak cukup untuk Tranche 1."

            cycle_mode = _normalize_execution_mode(self.execution_mode)
            target_stats = self._active_stats_dict(cycle_mode)
            # Stage the mutation, publish only after commit_atomic succeeds.
            prev_wallet = float(wallet_bal_d)
            prev_fee = float(_d(target_stats.get(fee_key, 0.0)))
            prev_cycle = self.cycles.get(cycle.cycle_id)
            prev_cycle_mode = self.cycle_modes.get(cycle.cycle_id)
            self.wallets[wallet_key] = float(wallet_bal_d - t1.gross_capital_quote)
            target_stats[fee_key] = float(
                _d(target_stats.get(fee_key, 0.0)) + t1.entry_fee_quote + t1.entry_tax_quote
            )
            self.cycles[cycle.cycle_id] = cycle
            self.cycle_modes[cycle.cycle_id] = cycle_mode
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
                self.execution_logs = [l for l in self.execution_logs if l is not log_entry]
                raise
            return cycle, "OK"

    def deploy_safety_order_atomic(
        self,
        cycle_id: str,
        fill_price: float,
        reason: str = "Smart Recovery Safety Order",
        now_ms: Optional[int] = None,
        idempotency_key: Optional[str] = None,
    ) -> Tuple[Optional[TrancheFill], str]:
        with self._lock:
            cycle = self.cycles.get(cycle_id)
            if cycle is None or cycle.closed:
                return None, "Siklus tidak ditemukan atau sudah tertutup."
            next_num = cycle.active_tranches + 1
            idem_key = idempotency_key or f"{cycle_id}:T{next_num}"
            if self._store.has_idempotency_key(idem_key) or cycle.has_tranche_or_order(next_num, idem_key):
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
            )
            wallet_key = "idr_available" if staged_cycle.quote_currency == "IDR" else "usdt_available"
            fee_key = "total_fees_taxes_idr" if staged_cycle.quote_currency == "IDR" else "total_fees_taxes_usdt"
            wallet_bal_d = _d(self.wallets.get(wallet_key, 0.0))
            if wallet_bal_d < fill.gross_capital_quote:
                return None, f"Saldo {staged_cycle.quote_currency} tidak cukup untuk Safety Order Tranche {fill.tranche_number}/4."

            cycle_mode = self.cycle_modes.get(cycle_id, self.execution_mode)
            target_stats = self._active_stats_dict(cycle_mode)
            new_wallet_bal = float(wallet_bal_d - fill.gross_capital_quote)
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
            )
            cycle.__dict__.update(staged_cycle.__dict__)
            self.wallets[wallet_key] = new_wallet_bal
            target_stats[fee_key] = new_fee_total
            self.execution_logs = ([log_entry] + self.execution_logs)[:60]
            return fill, "OK"

    def close_position_atomic(
        self,
        cycle_id: str,
        best_bid_price: float,
        trigger_reason: str = "MANUAL_OVERRIDE",
        now_ms: Optional[int] = None,
    ) -> SellGateDecision:
        """
        [K4] Public backend close-position entry point.
        Explicitly refuses `live_spot` cycles until a real exchange adapter exists
        and never trusts client-supplied `best_bid_price` for live funds.
        """
        with self._lock:
            cycle = self.cycles.get(cycle_id)
            if cycle is None:
                raise KeyError(f"Cycle {cycle_id} not found")
            cycle_mode = self.cycle_modes.get(cycle_id, self.execution_mode)
            if cycle_mode == "live_spot":
                raise LiveSpotCloseForbidden(
                    "Penutupan posisi live_spot di backend ditolak: adaptor bursa live belum tersedia. "
                    "Gunakan aplikasi Android lokal untuk menutup posisi live."
                )
        return self.process_tick_or_attempt_sell_atomic(
            cycle_id=cycle_id,
            best_bid_price=best_bid_price,
            force_exit_requested=True,
            trigger_reason=trigger_reason,
            now_ms=now_ms,
        )

    def process_tick_or_attempt_sell_atomic(
        self,
        cycle_id: str,
        best_bid_price: float,
        force_exit_requested: bool = False,
        trigger_reason: str = "PROFIT_FLOOR_EXIT",
        now_ms: Optional[int] = None,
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

            self._store.commit_atomic(
                cycle=staged_cycle,
                execution_mode=cycle_mode,
                meta_items=next_meta,
                closed_trade=closed_record,
                execution_log=log_entry,
            )

            # Publish staged state to memory only after durable commit succeeded.
            cycle.__dict__.update(staged_cycle.__dict__)
            self.wallets = next_wallets
            self.stats = next_stats
            self.live_stats = next_live_stats
            self.cooldown_until_ms = next_cooldown
            self.closed_trades = next_closed_trades
            self.execution_logs = next_execution_logs
            return decision

    def record_heartbeat_error(self, exc: BaseException) -> None:
        with self._lock:
            self.heartbeat_error_count += 1
            self.last_heartbeat_error = f"{type(exc).__name__}: {exc}"
        logging.getLogger(__name__).error("VPS heartbeat tick failed: %s", exc, exc_info=True)

    def run_background_tick(self) -> None:
        """Periodic heartbeat tick executed by FastAPI lifespan while bot_running is True."""
        with self._lock:
            if not self.bot_running:
                return
            now_ms = int(time.time() * 1000)
            self.last_market_context["heartbeat_ms"] = now_ms
            open_ids = [cid for cid, cyc in self.cycles.items() if not cyc.closed]
        for cid in open_ids:
            with self._lock:
                cyc = self.cycles.get(cid)
                if cyc is None or cyc.closed:
                    continue
                bid = cyc.best_bid_price if cyc.best_bid_price > 0 else cyc.current_price
            if bid > 0:
                try:
                    self.process_tick_or_attempt_sell_atomic(cid, bid, force_exit_requested=False, now_ms=now_ms)
                except KeyError:
                    continue

    def start_bot_atomic(self, payload: Dict[str, Any]) -> None:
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

    def stop_bot_atomic(self, reason: str = "Bot stopped") -> None:
        """[FIX: AUDIT-2] Emergency Stop / Stop Bot ONLY halts bot_running; NEVER sells underwater positions."""
        with self._lock:
            self.bot_running = False
            ex = str(self.config.get("target_exchange", "INDODAX")).upper()
            pr = str((self.config.get("active_pairs") or ["BTC/IDR"])[0]).upper()
            log_entry = self._build_log_entry(ex, pr, "BOT_STOPPED", reason, 0.0, "CLOSED")
            self.execution_logs = ([log_entry] + self.execution_logs)[:60]
            self._store.commit_atomic(
                meta_items=self._meta_snapshot_dict(),
                execution_log=log_entry,
            )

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

    def update_config_atomic(self, payload: Dict[str, Any]) -> None:
        with self._lock:
            cfg = dict(payload)
            if "strategy" in cfg:
                cfg["strategy"] = _normalize_strategy_id(cfg["strategy"])
            self.config = validate_and_normalize_bot_config(cfg, existing_config=self.config)
            self._persist_meta_all()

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
                "no_loss_sell_invariant_active": True,
                "safe_max_pairs": _EXPOSURE_GOVERNOR.safe_max_pairs_for(ex),
                "wallets": dict(self.wallets),
                "stats": dict(self.stats),
                "live_stats": dict(self.live_stats),
                "config": cfg_out,
                "open_positions": open_pos_dtos,
                "closed_trades": list(self.closed_trades[:40]),
                "execution_logs": list(self.execution_logs[:60]),
                "pending_fvg_orders": list(self.pending_fvg_orders),
                "live_prices": live_prices,
                "structural_4h": self.last_structural_4h,
                "tier_alarms": list(self.last_alarms[-20:]),
                "heartbeat_error_count": self.heartbeat_error_count,
                "last_heartbeat_error": self.last_heartbeat_error,
                "message": "VPS Profit-Only Guard (NO_LOSS_SELL) aktif",
            }
            if self.last_market_context:
                for mk in ("price", "high_24h", "low_24h", "change_24h", "confluence_score", "rsi14", "market_regime", "summary", "candles"):
                    if mk in self.last_market_context:
                        payload[mk] = self.last_market_context[mk]
            return _sanitize_json_tree(payload)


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
            except LiveSpotCloseForbidden as exc:
                raise HTTPException(status_code=409, detail=str(exc)) from exc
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
            raise HTTPException(status_code=400, detail=str(exc)) from exc

    @app.post("/api/bot/start")
    async def start_vps_bot(
        request: Request,
        payload: Dict[str, Any],
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        try:
            await asyncio.to_thread(_VPS_RUNTIME.start_bot_atomic, payload)
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        return {"ok": True, "status": "RUNNING", "bot_running": True, "is_running": True, "state": state}

    @app.post("/api/bot/stop")
    async def stop_vps_bot(
        request: Request,
        payload: Optional[Dict[str, Any]] = None,
        x_api_token: Optional[str] = Header(default=None),
    ) -> Dict[str, Any]:
        _verify_api_token(x_api_token, request)
        reason = str((payload or {}).get("reason", "Bot stopped"))
        await asyncio.to_thread(_VPS_RUNTIME.stop_bot_atomic, reason)
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        return {
            "ok": True,
            "status": "STOPPED",
            "bot_running": False,
            "is_running": False,
            "message": reason,
            "state": state,
        }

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
            raise HTTPException(status_code=409, detail=str(exc)) from exc
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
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
        except ValueError as exc:
            raise HTTPException(status_code=400, detail=str(exc)) from exc
        state = await asyncio.to_thread(_VPS_RUNTIME.snapshot_state)
        return {"ok": True, "status": "UPDATED", "bot_running": _VPS_RUNTIME.bot_running, "state": state}
else:  # pragma: no cover
    app = None
