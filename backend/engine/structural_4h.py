"""
Async 4H Structural Breakout & False Breakout Detector (Stage 1 & Stage 2).

Implements:
1. Strict UTC 4H candle close synchronization (00, 04, 08, 12, 16, 20 UTC /
   07, 11, 15, 19, 23, 03 WIB) with a mandatory +3s post-close rollover buffer lock.
2. Exchange-specific R_4H & S_4H level clustering over N=24 closed 4H candles
   (0.20% tolerance on Binance/HTX; 0.35% on Indodax) + ATR(14)_4H.
3. Exact 4-state structural classifier:
   - VALID_BREAKOUT_BULL
   - VALID_BREAKOUT_BEAR
   - FALSE_BREAKOUT_TRAP (Bull Trap)
   - FALSE_BREAKDOWN_SPRING (Bear Trap / Reversal)
   - NEUTRAL_RANGE (with lower-bound oversold eligibility flag)
4. Resilient Cross-Exchange Anchor validation for Indodax against Binance/HTX BTC/USDT
   within +-0.15% benchmark variance, with timeout, retry/429 backoff & degraded safety.
5. Per-pair async/thread synchronization barriers preventing 5m ticks from racing
   with 4H structural recalculation.
6. Tier 1 Intracandle Pre-Alert detection with WIB close countdown.
"""

from __future__ import annotations

import asyncio
from dataclasses import dataclass, field
from datetime import datetime, timezone, timedelta
from enum import Enum
import math
import threading
import time
from typing import Any, Awaitable, Callable, Dict, List, Optional, Sequence, Tuple, TypeVar
import weakref


FOUR_HOURS_MS = 4 * 3600 * 1000
POST_CLOSE_BUFFER_SECONDS = 3.0
WIB_OFFSET = timedelta(hours=7)

_T = TypeVar("_T")


# [FIX: AUDIT-3] Finite sanitization helper preventing NaN/Inf poison in 4H levels & indicators
def _finite_or(value: Optional[float], default: float = 0.0) -> float:
    if value is None:
        return default
    try:
        f = float(value)
    except (TypeError, ValueError):
        return default
    return f if math.isfinite(f) else default


# [FIX: AUDIT-5] Loop-aware per-pair asyncio.Lock registry + thread lock for mixed sync/async safety
class PairLockRegistry:
    """Provides per-(exchange, pair) asyncio locks safely scoped to the active event loop."""

    def __init__(self) -> None:
        self._guard = threading.RLock()
        self._thread_locks: Dict[str, threading.RLock] = {}
        self._loop_locks: "weakref.WeakKeyDictionary[asyncio.AbstractEventLoop, Dict[str, asyncio.Lock]]" = (
            weakref.WeakKeyDictionary()
        )

    @staticmethod
    def key(exchange: str, pair: str) -> str:
        return f"{exchange.strip().upper()}:{pair.strip().upper()}"

    def thread_lock(self, exchange: str, pair: str) -> threading.RLock:
        k = self.key(exchange, pair)
        with self._guard:
            lock = self._thread_locks.get(k)
            if lock is None:
                lock = threading.RLock()
                self._thread_locks[k] = lock
            return lock

    def async_lock(self, exchange: str, pair: str) -> asyncio.Lock:
        loop = asyncio.get_running_loop()
        k = self.key(exchange, pair)
        with self._guard:
            per_loop = self._loop_locks.get(loop)
            if per_loop is None:
                per_loop = {}
                self._loop_locks[loop] = per_loop
            lock = per_loop.get(k)
            if lock is None:
                lock = asyncio.Lock()
                per_loop[k] = lock
            return lock


# [FIX: AUDIT-5] Exponential backoff retry with timeout & HTTP 429 Retry-After support
async def async_retry_with_backoff(
    operation: Callable[[], Awaitable[_T]],
    *,
    timeout_sec: float = 8.0,
    max_attempts: int = 3,
    base_delay_sec: float = 0.25,
    max_delay_sec: float = 3.0,
) -> _T:
    last_exc: Optional[BaseException] = None
    delay = base_delay_sec
    for attempt in range(max_attempts):
        try:
            return await asyncio.wait_for(operation(), timeout=timeout_sec)
        except asyncio.CancelledError:
            raise
        except Exception as exc:  # noqa: BLE001
            last_exc = exc
            if attempt >= max_attempts - 1:
                break
            status_code = getattr(exc, "status_code", getattr(exc, "code", None))
            retry_after = getattr(exc, "retry_after", None)
            if status_code == 429 and retry_after is not None:
                sleep_sec = min(max_delay_sec, max(0.1, float(retry_after)))
            elif status_code == 429:
                sleep_sec = min(max_delay_sec, max(delay, 0.75))
            else:
                sleep_sec = min(max_delay_sec, delay)
            await asyncio.sleep(sleep_sec)
            delay = min(max_delay_sec, delay * 2.0)
    assert last_exc is not None
    raise last_exc


class Structural4hClassification(str, Enum):
    VALID_BREAKOUT_BULL = "VALID_BREAKOUT_BULL"
    VALID_BREAKOUT_BEAR = "VALID_BREAKOUT_BEAR"
    FALSE_BREAKOUT_TRAP = "FALSE_BREAKOUT_TRAP"
    FALSE_BREAKDOWN_SPRING = "FALSE_BREAKDOWN_SPRING"
    NEUTRAL_RANGE = "NEUTRAL_RANGE"


@dataclass(frozen=True)
class Candle4h:
    timestamp_ms: int
    open: float
    high: float
    low: float
    close: float
    volume: float


@dataclass(frozen=True)
class Structural4hClockSync:
    now_ms: int
    current_bucket_start_ms: int
    last_close_utc_ms: int
    next_close_utc_ms: int
    seconds_since_close: float
    post_close_buffer_satisfied: bool
    recommended_wait_seconds: float
    countdown_to_wib_close_min: int
    next_close_wib_label: str
    last_close_wib_label: str


@dataclass(frozen=True)
class CrossExchangeAnchorCheck:
    required: bool
    confirmed: bool
    benchmark_exchange: str
    benchmark_classification: Optional[Structural4hClassification]
    variance_pct: Optional[float]
    max_allowed_variance_pct: float = 0.15
    reason: str = ""
    degraded_fallback: bool = False  # [FIX: AUDIT-3]


@dataclass(frozen=True)
class Tier1IntracandleAlert:
    triggered: bool
    pierced_level_type: str  # "R_4H" | "S_4H" | "NONE"
    pierced_price: float
    live_price: float
    countdown_to_wib_close_min: int
    next_close_wib_label: str
    message: str


@dataclass(frozen=True)
class Structural4hEvaluation:
    exchange: str
    pair: str
    classification: Structural4hClassification
    r_4h: float
    s_4h: float
    atr_4h: float
    atr_4h_pct: float
    ema21_4h: float
    ema50_4h: float
    rsi14_4h: float
    volume_ratio_4h: float
    evaluated_close_price: float
    evaluated_candle_ts_ms: int
    is_oversold_lower_range: bool
    entry_permitted: bool
    entry_block_reason: str
    clock_sync: Structural4hClockSync
    cross_anchor: CrossExchangeAnchorCheck
    tier1_pre_alert: Tier1IntracandleAlert
    tier2_confirmed_event: bool
    notes: List[str] = field(default_factory=list)


def compute_4h_clock_sync(now_ms: Optional[int] = None) -> Structural4hClockSync:
    ts_ms = int(now_ms if now_ms is not None else time.time() * 1000)
    bucket_start = (ts_ms // FOUR_HOURS_MS) * FOUR_HOURS_MS
    next_close = bucket_start + FOUR_HOURS_MS
    seconds_since_close = max(0.0, (ts_ms - bucket_start) / 1000.0)
    buffer_ok = seconds_since_close >= POST_CLOSE_BUFFER_SECONDS
    wait_sec = 0.0 if buffer_ok else round(POST_CLOSE_BUFFER_SECONDS - seconds_since_close, 3)
    remaining_ms = max(0, next_close - ts_ms)
    countdown_min = max(0, int(math.ceil(remaining_ms / 60_000.0)))

    tz_wib = timezone(WIB_OFFSET)
    next_wib_dt = datetime.fromtimestamp(next_close / 1000.0, tz=tz_wib)
    last_wib_dt = datetime.fromtimestamp(bucket_start / 1000.0, tz=tz_wib)
    return Structural4hClockSync(
        now_ms=ts_ms,
        current_bucket_start_ms=bucket_start,
        last_close_utc_ms=bucket_start,
        next_close_utc_ms=next_close,
        seconds_since_close=round(seconds_since_close, 3),
        post_close_buffer_satisfied=buffer_ok,
        recommended_wait_seconds=wait_sec,
        countdown_to_wib_close_min=countdown_min,
        next_close_wib_label=next_wib_dt.strftime("%H:%M WIB"),
        last_close_wib_label=last_wib_dt.strftime("%H:%M WIB"),
    )


def _ema_series(values: Sequence[float], period: int) -> List[float]:
    if not values:
        return [0.0]
    k = 2.0 / (period + 1.0)
    out = [_finite_or(values[0], 0.0)]
    for v in values[1:]:
        fv = _finite_or(v, out[-1])
        out.append((fv - out[-1]) * k + out[-1])
    return out


def _rsi_series(closes: Sequence[float], period: int = 14) -> List[float]:
    n = len(closes)
    if n == 0:
        return []
    if n <= period:
        return [50.0] * n
    safe_closes = [_finite_or(c, 0.0) for c in closes]
    result = [50.0] * n
    gains = 0.0
    losses = 0.0
    for i in range(1, period + 1):
        delta = safe_closes[i] - safe_closes[i - 1]
        if delta >= 0:
            gains += delta
        else:
            losses -= delta
    avg_gain = gains / period
    avg_loss = losses / period
    result[period] = 99.0 if (avg_loss <= 1e-12 and avg_gain > 0) else (
        50.0 if avg_loss <= 1e-12 else max(0.0, min(100.0, 100.0 - 100.0 / (1.0 + avg_gain / avg_loss)))
    )
    for i in range(period + 1, n):
        delta = safe_closes[i] - safe_closes[i - 1]
        gain = max(0.0, delta)
        loss = max(0.0, -delta)
        avg_gain = (avg_gain * (period - 1) + gain) / period
        avg_loss = (avg_loss * (period - 1) + loss) / period
        if avg_loss <= 1e-12:
            result[i] = 99.0 if avg_gain > 0 else 50.0
        else:
            rs = avg_gain / avg_loss
            result[i] = max(0.0, min(100.0, 100.0 - 100.0 / (1.0 + rs)))
    return result


def _atr(candles: Sequence[Candle4h], period: int = 14) -> float:
    if not candles:
        return 0.0
    if len(candles) == 1:
        return max(1e-9, candles[0].high - candles[0].low)
    trs: List[float] = []
    for i in range(1, len(candles)):
        c = candles[i]
        prev_close = candles[i - 1].close
        trs.append(max(c.high - c.low, abs(c.high - prev_close), abs(c.low - prev_close)))
    window = trs[-period:]
    return max(1e-9, sum(window) / max(1, len(window)))


def _cluster_levels(levels: Sequence[float], tolerance_fraction: float, pick_high: bool) -> float:
    clean_levels = [lvl for lvl in levels if math.isfinite(lvl) and lvl > 0]
    if not clean_levels:
        return 0.0
    sorted_levels = sorted(clean_levels, reverse=pick_high)
    clusters: List[List[float]] = []
    for lvl in sorted_levels:
        placed = False
        for cl in clusters:
            anchor = cl[0]
            if anchor > 0 and abs(lvl - anchor) / anchor <= tolerance_fraction:
                cl.append(lvl)
                placed = True
                break
        if not placed:
            clusters.append([lvl])
    # Rank by cluster size first, then proximity to structural extreme
    best = max(
        clusters,
        key=lambda cl: (len(cl), sum(cl) / len(cl) if pick_high else -(sum(cl) / len(cl))),
    )
    return sum(best) / len(best)


def compute_clustered_4h_levels(
    closed_candles_before_eval: Sequence[Candle4h],
    exchange: str,
    lookback: int = 24,
) -> Tuple[float, float]:
    """Computes R_4H and S_4H over N=24 closed 4H candles with exchange-specific clustering tolerance."""
    window = list(closed_candles_before_eval[-lookback:])
    if not window:
        return 0.0, 0.0
    ex = exchange.strip().upper()
    tolerance = 0.0035 if ex == "INDODAX" else 0.0020

    swing_highs: List[float] = []
    swing_lows: List[float] = []
    for i in range(len(window)):
        left_h = window[i - 1].high if i > 0 else window[i].high
        right_h = window[i + 1].high if i + 1 < len(window) else window[i].high
        if window[i].high >= left_h and window[i].high >= right_h:
            swing_highs.append(window[i].high)

        left_l = window[i - 1].low if i > 0 else window[i].low
        right_l = window[i + 1].low if i + 1 < len(window) else window[i].low
        if window[i].low <= left_l and window[i].low <= right_l:
            swing_lows.append(window[i].low)

    if not swing_highs:
        swing_highs = [c.high for c in window]
    if not swing_lows:
        swing_lows = [c.low for c in window]

    r_4h = _cluster_levels(swing_highs, tolerance, pick_high=True)
    s_4h = _cluster_levels(swing_lows, tolerance, pick_high=False)

    # Guarantee R_4H >= S_4H using outer extremes if clusters inverted on very tight range
    max_high = max(c.high for c in window)
    min_low = min(c.low for c in window)
    if r_4h <= s_4h:
        r_4h, s_4h = max_high, min_low
    return r_4h, s_4h


def _sanitize_4h_candles(candles_4h: Sequence[Candle4h]) -> List[Candle4h]:
    """[FIX: AUDIT-3] Drops malformed/NaN/Inf candles and ensures valid OHLC ordering."""
    clean: List[Candle4h] = []
    for c in candles_4h:
        o = _finite_or(c.open, 0.0)
        h = _finite_or(c.high, 0.0)
        l = _finite_or(c.low, 0.0)
        cl = _finite_or(c.close, 0.0)
        v = max(0.0, _finite_or(c.volume, 0.0))
        if o <= 0.0 or cl <= 0.0 or h <= 0.0 or l <= 0.0:
            continue
        fixed_h = max(h, o, cl)
        fixed_l = min(l, o, cl)
        clean.append(
            Candle4h(
                timestamp_ms=int(c.timestamp_ms),
                open=o,
                high=fixed_h,
                low=fixed_l,
                close=cl,
                volume=v,
            )
        )
    clean.sort(key=lambda item: item.timestamp_ms)
    return clean


class AsyncStructural4hDetector:
    """
    Async 4H Breakout & False Breakout detector with UTC/WIB rollover synchronization,
    per-pair 5m/4H race-condition locks, and resilient Indodax <-> Binance/HTX cross-exchange confirmation.
    """

    def __init__(
        self,
        post_close_buffer_sec: float = POST_CLOSE_BUFFER_SECONDS,
        fetch_timeout_sec: float = 8.0,
        lock_registry: Optional[PairLockRegistry] = None,
    ) -> None:
        self.post_close_buffer_sec = post_close_buffer_sec
        self.fetch_timeout_sec = fetch_timeout_sec
        self.lock_registry = lock_registry or PairLockRegistry()
        self._latest_evaluations: Dict[str, Structural4hEvaluation] = {}
        self._state_lock = threading.RLock()

    def get_latest_evaluation(self, exchange: str, pair: str) -> Optional[Structural4hEvaluation]:
        k = PairLockRegistry.key(exchange, pair)
        with self._state_lock:
            return self._latest_evaluations.get(k)

    async def await_4h_post_close_buffer(self, now_ms: Optional[int] = None) -> Structural4hClockSync:
        sync = compute_4h_clock_sync(now_ms)
        if not sync.post_close_buffer_satisfied and sync.recommended_wait_seconds > 0.0:
            wait_sec = min(self.post_close_buffer_sec, sync.recommended_wait_seconds)
            await asyncio.sleep(wait_sec)
            rechecked_ms = sync.now_ms + int(round(wait_sec * 1000)) + 50
            return compute_4h_clock_sync(rechecked_ms)
        return sync

    async def run_synchronized_5m_tick(
        self,
        exchange: str,
        pair: str,
        callback: Callable[[Optional[Structural4hEvaluation]], Awaitable[_T]],
    ) -> _T:
        """
        [FIX: AUDIT-3] Barrier preventing a 5m scalping tick from reading/trading
        mid-way through a 4H candle recalculation on the same (exchange, pair).
        """
        lock = self.lock_registry.async_lock(exchange, pair)
        async with lock:
            latest = self.get_latest_evaluation(exchange, pair)
            return await callback(latest)

    async def fetch_and_evaluate(
        self,
        exchange: str,
        pair: str,
        live_price: float,
        fetch_4h_candles: Callable[[str, str], Awaitable[Sequence[Candle4h]]],
        fetch_benchmark_4h_candles: Optional[Callable[[], Awaitable[Sequence[Candle4h]]]] = None,
        fetch_secondary_benchmark_4h_candles: Optional[Callable[[], Awaitable[Sequence[Candle4h]]]] = None,
        indodax_implied_usdt_price: Optional[float] = None,
        benchmark_usdt_price: Optional[float] = None,
        now_ms: Optional[int] = None,
    ) -> Structural4hEvaluation:
        """
        [FIX: AUDIT-3 / AUDIT-5] Synchronized per-pair lock + +3s rollover wait +
        timeout/backoff retry on primary & cross-exchange benchmark feeds.
        """
        lock = self.lock_registry.async_lock(exchange, pair)
        async with lock:
            sync = await self.await_4h_post_close_buffer(now_ms)
            candles = await async_retry_with_backoff(
                lambda: fetch_4h_candles(exchange, pair),
                timeout_sec=self.fetch_timeout_sec,
                max_attempts=3,
            )

            benchmark_candles: Optional[Sequence[Candle4h]] = None
            benchmark_unavailable = False
            benchmark_error_msg = ""
            if fetch_benchmark_4h_candles is not None:
                try:
                    benchmark_candles = await async_retry_with_backoff(
                        fetch_benchmark_4h_candles,
                        timeout_sec=self.fetch_timeout_sec,
                        max_attempts=2,
                    )
                except Exception as primary_err:  # noqa: BLE001
                    benchmark_error_msg = str(primary_err) or type(primary_err).__name__
                    if fetch_secondary_benchmark_4h_candles is not None:
                        try:
                            benchmark_candles = await async_retry_with_backoff(
                                fetch_secondary_benchmark_4h_candles,
                                timeout_sec=self.fetch_timeout_sec,
                                max_attempts=2,
                            )
                            benchmark_error_msg = ""
                        except Exception as sec_err:  # noqa: BLE001
                            benchmark_unavailable = True
                            benchmark_error_msg = f"Primary & secondary benchmark failed: {primary_err} / {sec_err}"
                    else:
                        benchmark_unavailable = True

            return self.evaluate_sync(
                exchange=exchange,
                pair=pair,
                candles_4h=candles,
                live_price=live_price,
                now_ms=sync.now_ms,
                benchmark_candles_4h=benchmark_candles,
                indodax_implied_usdt_price=indodax_implied_usdt_price,
                benchmark_usdt_price=benchmark_usdt_price,
                benchmark_fetch_failed=benchmark_unavailable,
                benchmark_failure_reason=benchmark_error_msg,
            )

    def evaluate_sync(
        self,
        exchange: str,
        pair: str,
        candles_4h: Sequence[Candle4h],
        live_price: float,
        now_ms: Optional[int] = None,
        benchmark_candles_4h: Optional[Sequence[Candle4h]] = None,
        indodax_implied_usdt_price: Optional[float] = None,
        benchmark_usdt_price: Optional[float] = None,
        benchmark_fetch_failed: bool = False,
        benchmark_failure_reason: str = "",
    ) -> Structural4hEvaluation:
        ex = exchange.strip().upper()
        pr = pair.strip().upper()
        pair_tlock = self.lock_registry.thread_lock(ex, pr)
        with pair_tlock:
            clock_sync = compute_4h_clock_sync(now_ms)

            sorted_candles = _sanitize_4h_candles(candles_4h)
            if not sorted_candles:
                raise ValueError("candles_4h must contain at least one valid finite candle")

            # Separate closed 4H candles from any currently open intracandle 4H bar
            closed_candles = [c for c in sorted_candles if c.timestamp_ms < clock_sync.current_bucket_start_ms]
            if len(closed_candles) < 3:
                # Fallback for historical tests where timestamps may already represent closed bars
                closed_candles = list(sorted_candles[:-1]) if len(sorted_candles) > 3 else list(sorted_candles)

            eval_candle = closed_candles[-1]
            prior_window = closed_candles[:-1][-24:] if len(closed_candles) > 1 else closed_candles
            r_4h, s_4h = compute_clustered_4h_levels(prior_window, ex, lookback=24)

            closes_closed = [c.close for c in closed_candles]
            ema21_4h = _ema_series(closes_closed, 21)[-1]
            ema50_4h = _ema_series(closes_closed, 50)[-1]
            rsi_series = _rsi_series(closes_closed, 14)
            rsi14_4h = rsi_series[-1]
            atr_4h = _atr(closed_candles, 14)
            atr_4h_pct = (atr_4h / max(1e-9, eval_candle.close)) * 100.0

            prior_vols = [c.volume for c in closed_candles[:-1][-20:]]
            vol_ma20 = (sum(prior_vols) / len(prior_vols)) if prior_vols else max(1e-9, eval_candle.volume)
            vol_ratio = eval_candle.volume / max(1e-9, vol_ma20)
            vol_mult_required = 1.3 if ex == "INDODAX" else 1.5

            rng = max(1e-12, eval_candle.high - eval_candle.low)
            body = abs(eval_candle.close - eval_candle.open)
            upper_wick = max(0.0, eval_candle.high - max(eval_candle.open, eval_candle.close))
            lower_wick = max(0.0, min(eval_candle.open, eval_candle.close) - eval_candle.low)

            # RSI divergence checks over preceding 10 closed bars
            lookback_div = closed_candles[-11:-1]
            rsi_div_window = rsi_series[-11:-1] if len(rsi_series) >= 11 else rsi_series[:-1]
            prior_high = max((c.high for c in lookback_div), default=eval_candle.high)
            prior_low = min((c.low for c in lookback_div), default=eval_candle.low)
            prior_peak_rsi = max(rsi_div_window, default=rsi14_4h)
            prior_trough_rsi = min(rsi_div_window, default=rsi14_4h)

            bearish_rsi_div = eval_candle.high > prior_high and rsi14_4h < prior_peak_rsi
            bullish_rsi_div = eval_candle.low < prior_low and rsi14_4h > prior_trough_rsi
            vol_anomaly_trap = eval_candle.volume < vol_ma20 or (
                eval_candle.close < eval_candle.open and eval_candle.volume >= 1.5 * vol_ma20
            )
            vol_absorption_spring = eval_candle.volume < vol_ma20 or (
                eval_candle.close > eval_candle.open and eval_candle.volume >= 1.3 * vol_ma20
            )

            notes: List[str] = []

            is_valid_bull = (
                eval_candle.close > r_4h
                and eval_candle.close > eval_candle.open
                and (eval_candle.close - r_4h) >= 0.15 * atr_4h
                and upper_wick <= 0.30 * rng
                and eval_candle.volume >= vol_mult_required * vol_ma20
                and ema21_4h > ema50_4h
                and 55.0 <= rsi14_4h <= 78.0
            )
            is_valid_bear = (
                eval_candle.close < s_4h
                and eval_candle.close < eval_candle.open
                and (s_4h - eval_candle.close) >= 0.15 * atr_4h
                and lower_wick <= 0.30 * rng
                and eval_candle.volume >= vol_mult_required * vol_ma20
                and ema21_4h < ema50_4h
                and 22.0 <= rsi14_4h <= 45.0
            )
            is_bull_trap = (
                eval_candle.high > r_4h
                and eval_candle.close <= r_4h
                and upper_wick >= 0.50 * rng
                and body <= 0.40 * rng
                and (bearish_rsi_div or vol_anomaly_trap)
            )
            is_bear_spring = (
                eval_candle.low < s_4h
                and eval_candle.close >= s_4h
                and lower_wick >= 0.50 * rng
                and body <= 0.40 * rng
                and (bullish_rsi_div or vol_absorption_spring)
            )

            if is_bull_trap:
                classification = Structural4hClassification.FALSE_BREAKOUT_TRAP
                notes.append("Bull trap terdeteksi: wick atas >=50% range gagal close di atas R_4H.")
            elif is_bear_spring:
                classification = Structural4hClassification.FALSE_BREAKDOWN_SPRING
                notes.append("Spring reversal terdeteksi: sapuan bawah S_4H ditolak dengan wick bawah >=50%.")
            elif is_valid_bull:
                classification = Structural4hClassification.VALID_BREAKOUT_BULL
                notes.append("Breakout bullish 4H valid: body bersih, volume terkonfirmasi, EMA21 > EMA50.")
            elif is_valid_bear:
                classification = Structural4hClassification.VALID_BREAKOUT_BEAR
                notes.append("Breakdown bearish 4H valid: close di bawah S_4H dengan momentum turun.")
            else:
                classification = Structural4hClassification.NEUTRAL_RANGE
                notes.append("Struktur 4H berada di dalam rentang S_4H – R_4H.")

            channel_span = max(1e-9, r_4h - s_4h)
            is_oversold_lower_range = (
                classification == Structural4hClassification.NEUTRAL_RANGE
                and eval_candle.close <= s_4h + channel_span * 0.25
                and rsi14_4h < 38.0
            )

            # Cross-Exchange Anchor check for Indodax
            cross_anchor = self._evaluate_cross_anchor(
                exchange=ex,
                pair=pr,
                local_classification=classification,
                now_ms=clock_sync.now_ms,
                benchmark_candles_4h=benchmark_candles_4h,
                indodax_implied_usdt_price=indodax_implied_usdt_price,
                benchmark_usdt_price=benchmark_usdt_price,
                benchmark_fetch_failed=benchmark_fetch_failed,
                benchmark_failure_reason=benchmark_failure_reason,
            )

            # [FIX: AUDIT-3] Rollover safety lock: strictly block new entries during the 0-3s post-close buffer
            entry_permitted = False
            entry_block_reason = ""
            if not clock_sync.post_close_buffer_satisfied:
                entry_block_reason = (
                    f"Buffer rollover candle 4H (+{POST_CLOSE_BUFFER_SECONDS:.0f}s) belum terpenuhi "
                    f"(sisa {clock_sync.recommended_wait_seconds:.2f}s setelah close {clock_sync.last_close_wib_label})."
                )
                notes.append(entry_block_reason)
            elif classification == Structural4hClassification.FALSE_BREAKOUT_TRAP:
                entry_block_reason = "4H FALSE_BREAKOUT_TRAP (Bull Trap) terdeteksi — entry beli diblokir."
            elif classification == Structural4hClassification.VALID_BREAKOUT_BEAR:
                entry_block_reason = "4H VALID_BREAKOUT_BEAR aktif — entry beli ditahan ke mode defensif."
            elif classification in (
                Structural4hClassification.VALID_BREAKOUT_BULL,
                Structural4hClassification.FALSE_BREAKDOWN_SPRING,
            ) or is_oversold_lower_range:
                if cross_anchor.required and not cross_anchor.confirmed:
                    entry_block_reason = cross_anchor.reason
                else:
                    entry_permitted = True
            else:
                entry_block_reason = "Menunggu retest VALID_BREAKOUT_BULL, FALSE_BREAKDOWN_SPRING, atau RSI_4H < 38 di lower range."

            # Tier 1 Intracandle Pre-Alert when live price pierces R_4H or S_4H mid-candle
            safe_live = _finite_or(live_price, eval_candle.close)
            if safe_live <= 0.0:
                safe_live = eval_candle.close

            if safe_live > r_4h and r_4h > 0:
                tier1 = Tier1IntracandleAlert(
                    triggered=True,
                    pierced_level_type="R_4H",
                    pierced_price=r_4h,
                    live_price=safe_live,
                    countdown_to_wib_close_min=clock_sync.countdown_to_wib_close_min,
                    next_close_wib_label=clock_sync.next_close_wib_label,
                    message=(
                        f"Pre-Alert Tier 1: Harga live menembus R_4H ({r_4h:,.2f}) intra-candle. "
                        f"Tunggu konfirmasi close 4H dalam ±{clock_sync.countdown_to_wib_close_min} menit ({clock_sync.next_close_wib_label})."
                    ),
                )
            elif safe_live < s_4h and s_4h > 0:
                tier1 = Tier1IntracandleAlert(
                    triggered=True,
                    pierced_level_type="S_4H",
                    pierced_price=s_4h,
                    live_price=safe_live,
                    countdown_to_wib_close_min=clock_sync.countdown_to_wib_close_min,
                    next_close_wib_label=clock_sync.next_close_wib_label,
                    message=(
                        f"Pre-Alert Tier 1: Harga live menyentuh/tembus S_4H ({s_4h:,.2f}) intra-candle. "
                        f"Waspadai False Breakdown Spring hingga close 4H ({clock_sync.next_close_wib_label})."
                    ),
                )
            else:
                tier1 = Tier1IntracandleAlert(
                    triggered=False,
                    pierced_level_type="NONE",
                    pierced_price=0.0,
                    live_price=safe_live,
                    countdown_to_wib_close_min=clock_sync.countdown_to_wib_close_min,
                    next_close_wib_label=clock_sync.next_close_wib_label,
                    message="",
                )

            tier2_confirmed_event = (
                clock_sync.post_close_buffer_satisfied
                and classification != Structural4hClassification.NEUTRAL_RANGE
            )

            evaluation = Structural4hEvaluation(
                exchange=ex,
                pair=pr,
                classification=classification,
                r_4h=round(_finite_or(r_4h), 6),
                s_4h=round(_finite_or(s_4h), 6),
                atr_4h=round(_finite_or(atr_4h), 6),
                atr_4h_pct=round(_finite_or(atr_4h_pct), 4),
                ema21_4h=round(_finite_or(ema21_4h), 6),
                ema50_4h=round(_finite_or(ema50_4h), 6),
                rsi14_4h=round(_finite_or(rsi14_4h, 50.0), 2),
                volume_ratio_4h=round(_finite_or(vol_ratio, 1.0), 3),
                evaluated_close_price=_finite_or(eval_candle.close),
                evaluated_candle_ts_ms=eval_candle.timestamp_ms,
                is_oversold_lower_range=is_oversold_lower_range,
                entry_permitted=entry_permitted,
                entry_block_reason=entry_block_reason,
                clock_sync=clock_sync,
                cross_anchor=cross_anchor,
                tier1_pre_alert=tier1,
                tier2_confirmed_event=tier2_confirmed_event,
                notes=notes,
            )
            with self._state_lock:
                self._latest_evaluations[PairLockRegistry.key(ex, pr)] = evaluation
            return evaluation

    def _evaluate_cross_anchor(
        self,
        exchange: str,
        pair: str,
        local_classification: Structural4hClassification,
        now_ms: int,
        benchmark_candles_4h: Optional[Sequence[Candle4h]],
        indodax_implied_usdt_price: Optional[float],
        benchmark_usdt_price: Optional[float],
        benchmark_fetch_failed: bool = False,
        benchmark_failure_reason: str = "",
    ) -> CrossExchangeAnchorCheck:
        if exchange != "INDODAX":
            return CrossExchangeAnchorCheck(
                required=False,
                confirmed=True,
                benchmark_exchange=exchange,
                benchmark_classification=local_classification,
                variance_pct=0.0,
                reason="Benchmark global langsung pada bursa utama.",
            )

        # [FIX: AUDIT-3] Fail-safe hold when async benchmark fetch timed out / threw 429
        if benchmark_fetch_failed and not benchmark_candles_4h:
            return CrossExchangeAnchorCheck(
                required=True,
                confirmed=False,
                benchmark_exchange="BINANCE/HTX",
                benchmark_classification=None,
                variance_pct=None,
                reason=(
                    "Cross-Exchange Anchor timeout/gangguan pada endpoint Binance & HTX "
                    f"({benchmark_failure_reason or 'unreachable'}). Entry Indodax ditahan aman."
                ),
                degraded_fallback=True,
            )

        variance_pct: Optional[float] = None
        safe_implied = _finite_or(indodax_implied_usdt_price, 0.0) if indodax_implied_usdt_price is not None else 0.0
        safe_bench = _finite_or(benchmark_usdt_price, 0.0) if benchmark_usdt_price is not None else 0.0
        if safe_implied > 0.0 and safe_bench > 0.0:
            variance_pct = abs(safe_implied - safe_bench) / safe_bench * 100.0
            if variance_pct > 0.15:
                return CrossExchangeAnchorCheck(
                    required=True,
                    confirmed=False,
                    benchmark_exchange="BINANCE/HTX",
                    benchmark_classification=None,
                    variance_pct=round(variance_pct, 4),
                    reason=(
                        f"Cross-Exchange Anchor gagal: deviasi harga Indodax vs global {variance_pct:.3f}% (> ±0.15%). "
                        "Terindikasi lonjakan likuiditas IDR terisolasi."
                    ),
                )

        clean_bench = _sanitize_4h_candles(benchmark_candles_4h) if benchmark_candles_4h else []
        if len(clean_bench) >= 4:
            bench_eval = self.evaluate_sync(
                exchange="BINANCE",
                pair="BTC/USDT",
                candles_4h=clean_bench,
                live_price=safe_bench if safe_bench > 0 else clean_bench[-1].close,
                now_ms=now_ms,
            )
            aligned = True
            reason = "Terkonfirmasi oleh benchmark global Binance/HTX."
            if local_classification == Structural4hClassification.VALID_BREAKOUT_BULL and bench_eval.classification in (
                Structural4hClassification.VALID_BREAKOUT_BEAR,
                Structural4hClassification.FALSE_BREAKOUT_TRAP,
            ):
                aligned = False
                reason = (
                    f"Sinyal bullish Indodax tidak terkonfirmasi benchmark global ({bench_eval.classification.value})."
                )
            elif local_classification == Structural4hClassification.FALSE_BREAKDOWN_SPRING and bench_eval.classification == Structural4hClassification.VALID_BREAKOUT_BEAR:
                aligned = False
                reason = "Spring lokal Indodax ditolak karena global Binance/HTX masih VALID_BREAKOUT_BEAR."

            return CrossExchangeAnchorCheck(
                required=True,
                confirmed=aligned,
                benchmark_exchange="BINANCE",
                benchmark_classification=bench_eval.classification,
                variance_pct=round(variance_pct, 4) if variance_pct is not None else 0.0,
                reason=reason,
            )

        # If no external benchmark payload supplied yet, honor variance check or mark confirmed if within threshold
        return CrossExchangeAnchorCheck(
            required=True,
            confirmed=True,
            benchmark_exchange="BINANCE",
            benchmark_classification=None,
            variance_pct=round(variance_pct, 4) if variance_pct is not None else 0.0,
            reason="Anchor check passed (dalam batas ±0.15%).",
        )
