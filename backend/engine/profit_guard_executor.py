"""
Profit-Only Execution Guard (NO_LOSS_SELL), 4-Layer Sniper Entry,
4-Tranche Smart Recovery State Machine, Capital Exposure Governor,
and Trailing Take-Profit Controller.

Non-negotiable invariants:
- Spot-Only (Zero Leverage) execution.
- Exact Python Decimal financial arithmetic + exchange tickSize / stepSize quantization
  (zero floating-point drift).
- NEVER dispatch any SELL order (TP, Trailing, 4H Bearish Reversal, Strategy Switch,
  Manual Override, or Emergency Stop) where net proceeds <= total invested capital
  inclusive of all exchange taker fees and Indonesian crypto taxes (PPN + PPh),
  nor where Best_Bid_Price < Min_Profitable_Exit_Price.
- Safe_Max_Pairs capital governor: max 2 pairs on Indodax, max 6 on Binance/HTX.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from decimal import Decimal, InvalidOperation, ROUND_CEILING, ROUND_DOWN, ROUND_HALF_UP, getcontext
from enum import Enum
import math
import time
from typing import Any, Dict, List, Optional, Sequence, Tuple

from .structural_4h import Structural4hClassification, Structural4hEvaluation

# [FIX: AUDIT-1] High-precision decimal arithmetic context for all financial math
getcontext().prec = 28

_ZERO = Decimal("0")
_ONE = Decimal("1")
_HUNDRED = Decimal("100")

TRANCHE_WEIGHTS_DEC: Tuple[Decimal, Decimal, Decimal, Decimal] = (
    Decimal("0.20"),
    Decimal("0.20"),
    Decimal("0.30"),
    Decimal("0.30"),
)
TRANCHE_WEIGHTS: Tuple[float, float, float, float] = (0.20, 0.20, 0.30, 0.30)

SAFE_MAX_PAIRS_BY_EXCHANGE: Dict[str, int] = {
    "INDODAX": 2,
    "BINANCE": 6,
    "HTX": 6,
}

DEFAULT_INDODAX_TP_PCT = 3.20
DEFAULT_INDODAX_SL_PCT = 1.80
DEFAULT_INDODAX_TRAILING_PULLBACK_PCT = 0.70

DEFAULT_USDT_TP_PCT = 2.20
DEFAULT_USDT_SL_PCT = 1.20
DEFAULT_USDT_TRAILING_PULLBACK_PCT = 0.45

DEFAULT_DAILY_LOSS_PCT = 3.5
DEFAULT_CONSECUTIVE_LOSS_LIMIT = 2
DEFAULT_LOSS_COOLDOWN_MINUTES = 30
DEFAULT_DCA_TRIGGER_DROP_PCT = 2.5
MIN_NET_PROFIT_FLOOR_RATE = Decimal("0.0080")
DEFAULT_CAPITAL_ALLOCATION_PCT = 90
VALID_INDODAX_FEE_MODES = ("PRO_IDR", "STANDARD_PPN_PPH", "INDODAX_USDT")
MAX_OPEN_POSITIONS_HARD_CAP = 7
MAX_CONSECUTIVE_LOSSES_CAP = 10
MIN_LOSS_COOLDOWN_MINUTES = 5
MAX_LOSS_COOLDOWN_MINUTES = 240
MIN_CAPITAL_ALLOCATION_PCT = 40
MAX_CAPITAL_ALLOCATION_PCT = 90
MIN_TRAILING_PULLBACK_PCT = 0.15
MAX_TRAILING_PULLBACK_PCT = 5.0


def default_bot_config_for_exchange(exchange: str) -> Dict[str, Any]:
    ex = str(exchange or "INDODAX").strip().upper()
    if ex not in ("INDODAX", "BINANCE", "HTX"):
        ex = "INDODAX"
    is_indodax = ex == "INDODAX"
    return {
        "target_exchange": ex,
        "active_pairs": ["BTC/IDR"] if is_indodax else ["BTC/USDT"],
        "strategy": "momentum_impulse",
        "entry_timeframe": "15m",
        "macro_guardrail_enabled": True,
        "order_capital": 3_000_000.0 if is_indodax else 100.0,
        "capital_allocation_pct": DEFAULT_CAPITAL_ALLOCATION_PCT,
        "max_open_positions": 2 if is_indodax else 3,
        "stop_loss_percent": DEFAULT_INDODAX_SL_PCT if is_indodax else DEFAULT_USDT_SL_PCT,
        "take_profit_percent": DEFAULT_INDODAX_TP_PCT if is_indodax else DEFAULT_USDT_TP_PCT,
        "trailing_stop_enabled": True,
        "hold_until_profit_enabled": True,
        "no_loss_sell_enabled": True,
        "max_daily_loss_percent": DEFAULT_DAILY_LOSS_PCT,
        "max_consecutive_losses": DEFAULT_CONSECUTIVE_LOSS_LIMIT,
        "loss_cooldown_minutes": DEFAULT_LOSS_COOLDOWN_MINUTES,
        "trailing_pullback_percent": (
            DEFAULT_INDODAX_TRAILING_PULLBACK_PCT if is_indodax else DEFAULT_USDT_TRAILING_PULLBACK_PCT
        ),
        "dca_trigger_drop_pct": DEFAULT_DCA_TRIGGER_DROP_PCT,
        "indodax_fee_mode": "STANDARD_PPN_PPH",
    }


def validate_and_normalize_bot_config(
    raw_config: Dict[str, Any],
    existing_config: Optional[Dict[str, Any]] = None,
    indodax_fee_mode: str = "STANDARD_PPN_PPH",
) -> Dict[str, Any]:
    """
    Validates & normalizes bot configuration:
    - Enforces exchange-calibrated TP/SL/Trailing/Circuit-Breaker defaults.
    - Enforces Anti-Cutloss invariant: when hold_until_profit_enabled or no_loss_sell_enabled is True,
      both flags are True AND trailing_stop_enabled is forced True.
    - Rejects thin Take-Profit targets <= total roundtrip fee/tax + min net profit buffer.
    - Clamps dca_trigger_drop_pct within [0.5%, 25.0%].
    """
    raw = dict(raw_config or {})
    ex = str(
        raw.get("target_exchange")
        or (existing_config or {}).get("target_exchange")
        or "INDODAX"
    ).strip().upper()
    if ex not in ("INDODAX", "BINANCE", "HTX"):
        ex = "INDODAX"

    merged = default_bot_config_for_exchange(ex)
    if existing_config:
        merged.update(existing_config)
    merged.update(raw)
    merged["target_exchange"] = ex

    # Fee mode resolution & whitelist validation for Indodax vs Binance/HTX
    raw_fee_mode = merged.get("indodax_fee_mode") or indodax_fee_mode or "STANDARD_PPN_PPH"
    fee_mode = str(raw_fee_mode).strip().upper()
    if ex != "INDODAX":
        fee_mode = "STANDARD_PPN_PPH"
    elif fee_mode not in VALID_INDODAX_FEE_MODES:
        raise ValueError(
            f"indodax_fee_mode '{fee_mode}' tidak valid; harus salah satu dari {VALID_INDODAX_FEE_MODES}"
        )
    merged["indodax_fee_mode"] = fee_mode

    # Synchronize Anti-Cutloss toggles cleanly (supporting partial updates without sticky True bugs)
    has_hold = "hold_until_profit_enabled" in raw
    has_nls = "no_loss_sell_enabled" in raw
    if has_hold and has_nls:
        anti_cutloss = bool(raw["hold_until_profit_enabled"]) or bool(raw["no_loss_sell_enabled"])
    elif has_hold:
        anti_cutloss = bool(raw["hold_until_profit_enabled"])
    elif has_nls:
        anti_cutloss = bool(raw["no_loss_sell_enabled"])
    else:
        anti_cutloss = bool(merged.get("hold_until_profit_enabled")) or bool(merged.get("no_loss_sell_enabled"))

    merged["hold_until_profit_enabled"] = anti_cutloss
    merged["no_loss_sell_enabled"] = anti_cutloss
    if anti_cutloss:
        merged["trailing_stop_enabled"] = True
    else:
        merged["trailing_stop_enabled"] = bool(merged.get("trailing_stop_enabled", False))

    # Numeric validation
    tp_pct = _finite_float(merged.get("take_profit_percent"), -1.0)
    sl_pct = _finite_float(merged.get("stop_loss_percent"), -1.0)
    trail_pct = _finite_float(
        merged.get("trailing_pullback_percent"),
        DEFAULT_INDODAX_TRAILING_PULLBACK_PCT if ex == "INDODAX" else DEFAULT_USDT_TRAILING_PULLBACK_PCT,
    )
    dca_pct = _finite_float(merged.get("dca_trigger_drop_pct"), DEFAULT_DCA_TRIGGER_DROP_PCT)
    daily_loss_pct = _finite_float(merged.get("max_daily_loss_percent"), DEFAULT_DAILY_LOSS_PCT)
    max_losses = int(_finite_float(merged.get("max_consecutive_losses"), float(DEFAULT_CONSECUTIVE_LOSS_LIMIT)))
    cooldown_min = int(_finite_float(merged.get("loss_cooldown_minutes"), float(DEFAULT_LOSS_COOLDOWN_MINUTES)))
    max_open = int(_finite_float(merged.get("max_open_positions"), 2.0))
    cap_alloc = int(_finite_float(merged.get("capital_allocation_pct"), float(DEFAULT_CAPITAL_ALLOCATION_PCT)))
    order_cap = _finite_float(merged.get("order_capital"), 3_000_000.0 if ex == "INDODAX" else 100.0)

    if sl_pct <= 0.0:
        raise ValueError("stop_loss_percent must be > 0")
    if dca_pct < 0.5 or dca_pct > 25.0:
        raise ValueError("dca_trigger_drop_pct must be between 0.5 and 25.0")
    if trail_pct <= 0.0:
        raise ValueError("trailing_pullback_percent must be > 0")

    pairs = merged.get("active_pairs")
    if pairs is None:
        pairs = ["BTC/IDR"] if ex == "INDODAX" else ["BTC/USDT"]
    elif isinstance(pairs, str):
        pairs = [pairs]
    cleaned_pairs = [str(p).strip().upper() for p in pairs if str(p).strip()]
    if not cleaned_pairs:
        raise ValueError("active_pairs must contain at least one non-empty trading pair")
    sample_pair = cleaned_pairs[0]
    effective_fee_mode = fee_mode
    if ex == "INDODAX" and sample_pair.endswith("/USDT"):
        effective_fee_mode = "INDODAX_USDT"
    cost_spec = ProfitGuardExecutor.cost_spec_for(ex, sample_pair, indodax_fee_mode=effective_fee_mode)
    min_required_tp = round(cost_spec.total_roundtrip_cost_pct + cost_spec.min_net_profit_buffer_pct, 4)
    if tp_pct <= min_required_tp:
        raise ValueError(
            f"take_profit_percent ({tp_pct:.4f}%) must exceed {ex} roundtrip fee/tax + buffer ({min_required_tp:.4f}%)"
        )

    if ex == "INDODAX":
        merged["indodax_fee_mode"] = effective_fee_mode
    merged["active_pairs"] = cleaned_pairs
    merged["take_profit_percent"] = round(tp_pct, 4)
    merged["stop_loss_percent"] = round(sl_pct, 4)
    merged["trailing_pullback_percent"] = round(max(MIN_TRAILING_PULLBACK_PCT, min(MAX_TRAILING_PULLBACK_PCT, trail_pct)), 4)
    merged["dca_trigger_drop_pct"] = round(dca_pct, 4)
    merged["max_daily_loss_percent"] = round(max(0.0, min(50.0, daily_loss_pct)), 4)
    merged["max_consecutive_losses"] = max(0, min(MAX_CONSECUTIVE_LOSSES_CAP, max_losses))
    merged["loss_cooldown_minutes"] = max(MIN_LOSS_COOLDOWN_MINUTES, min(MAX_LOSS_COOLDOWN_MINUTES, cooldown_min))
    merged["max_open_positions"] = max(1, min(MAX_OPEN_POSITIONS_HARD_CAP, max_open))
    merged["capital_allocation_pct"] = max(MIN_CAPITAL_ALLOCATION_PCT, min(MAX_CAPITAL_ALLOCATION_PCT, cap_alloc))
    merged["order_capital"] = max(0.0, order_cap)
    return merged


_SAFE_ENTRY_REGIMES = frozenset(
    {
        "STRONG_BULLISH",
        "WEAK_BULLISH",
        "BULLISH_TREND",
        "BULLISH",
        "SIDEWAYS_RANGING",
        "SIDEWAYS",
    }
)
_BLOCKED_ENTRY_REGIMES = frozenset({"BEARISH_CORRECTION", "STRONG_DOWNTREND"})
_BLOCKED_STRUCTURAL_4H = frozenset({"FALSE_BREAKOUT_TRAP", "VALID_BREAKOUT_BEAR"})


def evaluate_market_regime_entry_gate(
    market_regime: Optional[str],
    structural_4h_classification: Optional[str] = None,
    has_15m_60m_bullish_reversal: bool = False,
    allow_bearish_spot_reversal_entry: bool = False,
    spot_reversal_confirmation: Optional[Dict[str, Any]] = None,
) -> Tuple[bool, str]:
    """
    Market Regime Safety Lock (fail-closed):
    Blocks new Tranche 1 buy orders when:
    - MarketRegime is BEARISH_CORRECTION, STRONG_DOWNTREND, or an unknown non-bullish regime
    - 4H structural classification is FALSE_BREAKOUT_TRAP or VALID_BREAKOUT_BEAR
    unless 15m/60m explicitly confirms a bullish reversal.
    """
    regime_u = str(market_regime or "").strip().upper()
    struct_u = str(structural_4h_classification or "").strip().upper()

    is_blocked_struct = struct_u in _BLOCKED_STRUCTURAL_4H
    is_blocked_regime = regime_u in _BLOCKED_ENTRY_REGIMES
    is_unknown_regime = bool(regime_u) and (regime_u not in _SAFE_ENTRY_REGIMES) and (not is_blocked_regime)

    if (is_blocked_regime or is_blocked_struct or is_unknown_regime) and not bool(has_15m_60m_bullish_reversal):
        if allow_bearish_spot_reversal_entry:
            # Fail-closed: the flag alone is never enough. The caller must supply a
            # scorer result from evaluate_spot_reversal_confirmation (K1 mandatory,
            # score >= 3/4, net >= 1.10%, RR >= 1:1.5).
            confirmation = spot_reversal_confirmation or {}
            if bool(confirmation.get("accepted")):
                return (
                    True,
                    "Bearish reversal Spot terkonfirmasi (K1 wajib, skor >= 3/4, net >= 1.10%, RR >= 1:1.5).",
                )
            return (
                False,
                "Market Regime Safety Lock: reversal Spot belum terkonfirmasi (fail-closed K1 + >=3/4 + net 1.10% + RR 1:1.5).",
            )
        if is_blocked_struct:
            trigger = f"4H {struct_u}"
        elif is_blocked_regime:
            trigger = regime_u
        else:
            trigger = f"UNKNOWN_REGIME:{regime_u}"
        return (
            False,
            f"Market Regime Safety Lock ({trigger}): Tranche 1 BUY ditahan sampai ada konfirmasi reversal 15m/60m.",
        )
    return True, "Market Regime aman untuk evaluasi Tranche 1."


MIN_NET_ENTRY_PCT = Decimal("1.10")
MIN_SPOT_RR = Decimal("1.5")


def evaluate_spot_reversal_confirmation(
    k1_mss_body_close: bool,
    k2_capitulation: bool,
    k3_rsi_bullish_divergence: bool,
    k4_retest_or_fvg_with_rr: bool,
    net_profit_pct: Any,
    risk_reward_ratio: Any,
    is_counter_trend: bool = False,
    min_net_entry_pct: Any = MIN_NET_ENTRY_PCT,
    min_rr: Any = MIN_SPOT_RR,
    min_score: int = 3,
) -> Dict[str, Any]:
    """Spot reversal score 0..4 with K1 mandatory and >= 1.10% net floor."""
    net = _d(net_profit_pct)
    rr = _d(risk_reward_ratio)
    eff_min_net = max(MIN_NET_ENTRY_PCT, _d(min_net_entry_pct, str(MIN_NET_ENTRY_PCT)))
    eff_min_rr = max(MIN_SPOT_RR, _d(min_rr, str(MIN_SPOT_RR)))
    eff_min_score = max(3, min(4, int(min_score)))
    flags = (k1_mss_body_close, k2_capitulation, k3_rsi_bullish_divergence, k4_retest_or_fvg_with_rr)
    score = sum(1 for flag in flags if flag)
    accepted = bool(k1_mss_body_close) and score >= eff_min_score and net >= eff_min_net and rr >= eff_min_rr
    return {
        "score": score,
        "accepted": accepted,
        "k1_mss_body_close": bool(k1_mss_body_close),
        "net_profit_pct": float(net),
        "risk_reward_ratio": float(rr),
        "is_counter_trend": bool(is_counter_trend),
        "min_net_entry_pct": float(eff_min_net),
    }


def dynamic_safety_order_distance_pct(
    configured_drop_pct: Any,
    atr_pct: Any,
    atr_multiplier: float = 1.5,
) -> Decimal:
    """max(configured DCA drop, ATR-based distance) with a clamped 1.5..2.0 multiplier."""
    mult = Decimal(str(max(1.5, min(2.0, float(atr_multiplier)))))
    configured = _d(configured_drop_pct)
    if configured <= 0:
        configured = Decimal("0.5")
    atr_distance = max(Decimal("0"), _d(atr_pct)) * mult
    return max(configured, atr_distance).quantize(Decimal("0.0001"), rounding=ROUND_HALF_UP)


def _d(value: Any, default: str = "0") -> Decimal:
    """[FIX: AUDIT-1] Converts float/int/str/Decimal safely to finite Decimal."""
    if isinstance(value, Decimal):
        return value if value.is_finite() else Decimal(default)
    if value is None:
        return Decimal(default)
    if isinstance(value, float) and not math.isfinite(value):
        return Decimal(default)
    try:
        dec = Decimal(str(value))
        return dec if dec.is_finite() else Decimal(default)
    except (InvalidOperation, ValueError, TypeError):
        return Decimal(default)


def _finite_float(value: Any, default: float = 0.0) -> float:
    try:
        f = float(value)
    except (TypeError, ValueError):
        return default
    return f if math.isfinite(f) else default


@dataclass(frozen=True)
class ExchangePrecisionSpec:
    """[FIX: AUDIT-1] Exchange tick_size / step_size / min_notional rules."""
    exchange: str
    pair: str
    tick_size: Decimal
    step_size: Decimal
    min_notional: Decimal

    def quantize_qty_down(self, qty: Decimal) -> Decimal:
        if qty <= _ZERO:
            return _ZERO
        return qty.quantize(self.step_size, rounding=ROUND_DOWN)

    def quantize_price_up(self, price: Decimal) -> Decimal:
        if price <= _ZERO:
            return _ZERO
        return price.quantize(self.tick_size, rounding=ROUND_CEILING)

    def quantize_price_down(self, price: Decimal) -> Decimal:
        if price <= _ZERO:
            return _ZERO
        return price.quantize(self.tick_size, rounding=ROUND_DOWN)

    def quantize_price_half_up(self, price: Decimal) -> Decimal:
        if price <= _ZERO:
            return _ZERO
        return price.quantize(self.tick_size, rounding=ROUND_HALF_UP)

    def quantize_price_half_even(self, price: Decimal) -> Decimal:
        return self.quantize_price_half_up(price)


class SellGateStatus(str, Enum):
    SELL_APPROVED_PROFIT_LOCKED = "SELL_APPROVED_PROFIT_LOCKED"
    SELL_APPROVED_TRAILING_TP = "SELL_APPROVED_TRAILING_TP"
    SELL_BLOCKED_BELOW_NET_BEP = "SELL_BLOCKED_BELOW_NET_BEP"
    SELL_BLOCKED_NON_SPOT = "SELL_BLOCKED_NON_SPOT"
    SELL_BLOCKED_INVALID_INPUT = "SELL_BLOCKED_INVALID_INPUT"
    HOLD_FLOOR_LOCKED_TRACKING_PEAK = "HOLD_FLOOR_LOCKED_TRACKING_PEAK"
    HOLD_SMART_RECOVERY_ACTIVE = "HOLD_SMART_RECOVERY_ACTIVE"


@dataclass(frozen=True)
class ExchangeCostSpec:
    exchange: str
    pair: str
    quote_currency: str
    entry_taker_fee_rate: float
    exit_taker_fee_rate: float
    entry_tax_rate: float  # PPN + buy tax
    exit_tax_rate: float   # PPh (+ PPN on sell fee if applicable)
    min_net_profit_buffer_rate: float
    trailing_callback_pct: float
    label: str
    slippage_buffer_rate: float = 0.0
    maker_entry_fee_rate: float = -1.0
    maker_exit_fee_rate: float = -1.0

    @property
    def maker_entry_fee_dec(self) -> Decimal:
        if self.maker_entry_fee_rate < 0:
            return self.entry_taker_fee_dec
        return _d(self.maker_entry_fee_rate)

    @property
    def maker_exit_fee_dec(self) -> Decimal:
        if self.maker_exit_fee_rate < 0:
            return self.exit_taker_fee_dec
        return _d(self.maker_exit_fee_rate)

    def execution_rates(self, is_maker: bool) -> Tuple[Decimal, Decimal]:
        """Total entry/exit cost (fee + tax) for the selected execution profile."""
        if is_maker:
            return self.maker_entry_fee_dec + self.entry_tax_dec, self.maker_exit_fee_dec + self.exit_tax_dec
        return self.entry_taker_fee_dec + self.entry_tax_dec, self.exit_taker_fee_dec + self.exit_tax_dec

    @property
    def entry_taker_fee_dec(self) -> Decimal:
        return _d(self.entry_taker_fee_rate)

    @property
    def exit_taker_fee_dec(self) -> Decimal:
        return _d(self.exit_taker_fee_rate)

    @property
    def entry_tax_dec(self) -> Decimal:
        return _d(self.entry_tax_rate)

    @property
    def exit_tax_dec(self) -> Decimal:
        return _d(self.exit_tax_rate)

    @property
    def min_net_profit_buffer_dec(self) -> Decimal:
        return _d(self.min_net_profit_buffer_rate)

    @property
    def entry_total_cost_dec(self) -> Decimal:
        return self.entry_taker_fee_dec + self.entry_tax_dec

    @property
    def exit_total_cost_dec(self) -> Decimal:
        return self.exit_taker_fee_dec + self.exit_tax_dec

    @property
    def total_roundtrip_cost_dec(self) -> Decimal:
        return self.entry_total_cost_dec + self.exit_total_cost_dec

    def exact_long_bep_for(self, entry_price: Decimal, is_maker: bool = False) -> Decimal:
        """Fee/tax-exact BEP per execution profile; slippage is deliberately excluded."""
        entry_cost, exit_cost = self.execution_rates(is_maker)
        den = (_ONE - exit_cost).max(Decimal("0.000001"))
        return entry_price * (_ONE + entry_cost) / den

    def exact_long_bep(self, entry_price: Decimal) -> Decimal:
        """Fee/tax-exact BEP; slippage is deliberately excluded."""
        return self.exact_long_bep_for(entry_price, is_maker=False)

    def min_profitable_exit_from_bep(self, bep: Decimal) -> Decimal:
        """Floor plus the conservative slippage buffer."""
        slip = _d(self.slippage_buffer_rate)
        return bep * (_ONE + self.min_net_profit_buffer_dec) * (_ONE + slip)

    @property
    def entry_total_cost_rate(self) -> float:
        return float(self.entry_total_cost_dec)

    @property
    def exit_total_cost_rate(self) -> float:
        return float(self.exit_total_cost_dec)

    @property
    def total_roundtrip_cost_rate(self) -> float:
        return float(self.total_roundtrip_cost_dec)

    @property
    def total_roundtrip_cost_pct(self) -> float:
        return float((self.total_roundtrip_cost_dec * _HUNDRED).quantize(Decimal("0.0001"), rounding=ROUND_HALF_UP))

    @property
    def min_net_profit_buffer_pct(self) -> float:
        return float((self.min_net_profit_buffer_dec * _HUNDRED).quantize(Decimal("0.0001"), rounding=ROUND_HALF_UP))


@dataclass(frozen=True)
class TrancheFill:
    tranche_number: int
    allocation_pct: int
    gross_capital_quote: Decimal
    entry_fee_quote: Decimal
    entry_tax_quote: Decimal
    net_capital_for_coin_quote: Decimal
    fill_price: Decimal
    coin_qty: Decimal
    reason: str
    filled_at_ms: int
    client_order_id: str = ""  # [FIX: AUDIT-4] Idempotency order key

    def __post_init__(self) -> None:
        object.__setattr__(self, "gross_capital_quote", _d(self.gross_capital_quote))
        object.__setattr__(self, "entry_fee_quote", _d(self.entry_fee_quote))
        object.__setattr__(self, "entry_tax_quote", _d(self.entry_tax_quote))
        object.__setattr__(self, "net_capital_for_coin_quote", _d(self.net_capital_for_coin_quote))
        object.__setattr__(self, "fill_price", _d(self.fill_price))
        object.__setattr__(self, "coin_qty", _d(self.coin_qty))

    def to_dict(self) -> Dict[str, Any]:
        return {
            "tranche_number": int(self.tranche_number),
            "allocation_pct": int(self.allocation_pct),
            "gross_capital_quote": float(self.gross_capital_quote),
            "entry_fee_quote": float(self.entry_fee_quote),
            "entry_tax_quote": float(self.entry_tax_quote),
            "net_capital_for_coin_quote": float(self.net_capital_for_coin_quote),
            "fill_price": float(self.fill_price),
            "coin_qty": float(self.coin_qty),
            "reason": str(self.reason),
            "filled_at_ms": int(self.filled_at_ms),
            "client_order_id": str(self.client_order_id),
        }


@dataclass
class TrancheRecoveryCycle:
    cycle_id: str
    exchange: str
    pair: str
    quote_currency: str
    total_allocated_pair_capital: float
    market_type: str = "SPOT"
    leverage: float = 1.0
    indodax_fee_mode: str = "STANDARD_PPN_PPH"
    tranches: List[TrancheFill] = field(default_factory=list)
    current_price: float = 0.0
    best_bid_price: float = 0.0
    profit_floor_locked: bool = False
    peak_price_since_bep: float = 0.0
    recovery_mode: bool = False
    sell_blocked_count: int = 0
    last_sell_gate_status: str = "ARMED_NO_LOSS_SELL"
    last_sell_block_reason: str = ""
    closed: bool = False
    realized_net_pnl_quote: float = 0.0
    realized_net_pnl_pct: float = 0.0
    closed_reason: str = ""

    @property
    def active_tranches(self) -> int:
        return len(self.tranches)

    @property
    def max_tranches(self) -> int:
        return 4

    @property
    def total_gross_capital_dec(self) -> Decimal:
        return sum((_d(t.gross_capital_quote) for t in self.tranches), _ZERO)

    @property
    def total_gross_capital_quote(self) -> float:
        return float(self.total_gross_capital_dec)

    @property
    def total_entry_fees_taxes_dec(self) -> Decimal:
        return sum((_d(t.entry_fee_quote) + _d(t.entry_tax_quote) for t in self.tranches), _ZERO)

    @property
    def total_entry_fees_taxes_quote(self) -> float:
        return float(self.total_entry_fees_taxes_dec)

    @property
    def total_coin_qty_dec(self) -> Decimal:
        return sum((_d(t.coin_qty) for t in self.tranches), _ZERO)

    @property
    def total_coin_qty(self) -> float:
        return float(self.total_coin_qty_dec)

    @property
    def weighted_avg_entry_price_dec(self) -> Decimal:
        qty = self.total_coin_qty_dec
        if qty <= _ZERO:
            return _ZERO
        net_cost_basis = sum((_d(t.net_capital_for_coin_quote) for t in self.tranches), _ZERO)
        return net_cost_basis / qty

    @property
    def weighted_avg_entry_price(self) -> float:
        return float(self.weighted_avg_entry_price_dec)

    @property
    def last_entry_price(self) -> float:
        return float(self.tranches[-1].fill_price) if self.tranches else 0.0

    @property
    def remaining_reserve_capital(self) -> float:
        rem = _d(self.total_allocated_pair_capital) - self.total_gross_capital_dec
        return float(max(_ZERO, rem))

    def has_tranche_or_order(self, tranche_number: int, client_order_id: str = "") -> bool:
        """[FIX: AUDIT-4] Idempotency guard against duplicate tranche fills on crash/retry."""
        for t in self.tranches:
            if t.tranche_number == tranche_number:
                return True
            if client_order_id and t.client_order_id == client_order_id:
                return True
        return False


@dataclass(frozen=True)
class SniperEntryDecision:
    allowed: bool
    layer_4h_ok: bool
    layer_mtf_ok: bool
    layer_orderbook_ok: bool
    layer_fee_hurdle_ok: bool
    orderbook_slippage_pct: float
    base_order_capital_quote: float
    tranche_allocation_pct: int
    reason: str


@dataclass(frozen=True)
class ExposureGateDecision:
    """[FIX: AUDIT-4] Safe_Max_Pairs & cooldown enforcement result."""
    allowed: bool
    exchange: str
    pair: str
    open_pair_count: int
    safe_max_pairs: int
    cooldown_remaining_sec: float
    reason: str


@dataclass(frozen=True)
class TrancheRecoveryDecision:
    should_deploy_safety_order: bool
    next_tranche_number: int
    allocation_pct: int
    safety_order_capital_quote: float
    drawdown_from_last_entry_pct: float
    required_drawdown_pct: float
    reason: str


@dataclass(frozen=True)
class SellGateDecision:
    allowed: bool
    status: SellGateStatus
    action_code: str
    best_bid_price: float
    avg_entry_price: float
    net_bep_price: float
    min_profitable_exit_price: float
    total_invested_capital_quote: float
    estimated_gross_proceeds_quote: float
    estimated_exit_fee_quote: float
    estimated_exit_tax_quote: float
    estimated_net_proceeds_quote: float
    projected_net_pnl_quote: float
    projected_net_pnl_pct: float
    profit_floor_locked: bool
    peak_price_since_bep: float
    transitioned_to_recovery: bool
    reason: str


class CapitalExposureGovernor:
    """
    [FIX: AUDIT-4] Enforces exchange-aware Safe_Max_Pairs caps (2 Indodax, 6 Binance/HTX),
    prevents duplicate open cycles on the same pair, and manages aggressive-mode cooldowns.
    """

    def __init__(self, post_exit_cooldown_sec: float = 60.0, aggressive_cooldown_sec: float = 300.0) -> None:
        self.post_exit_cooldown_sec = post_exit_cooldown_sec
        self.aggressive_cooldown_sec = aggressive_cooldown_sec

    @staticmethod
    def safe_max_pairs_for(exchange: str) -> int:
        return SAFE_MAX_PAIRS_BY_EXCHANGE.get(exchange.strip().upper(), 2)

    def evaluate_entry_exposure(
        self,
        exchange: str,
        pair: str,
        open_cycles: Sequence[TrancheRecoveryCycle],
        cooldown_until_ms_by_pair: Optional[Dict[str, int]] = None,
        now_ms: Optional[int] = None,
    ) -> ExposureGateDecision:
        ex = exchange.strip().upper()
        pr = pair.strip().upper()
        ts_ms = int(now_ms if now_ms is not None else time.time() * 1000)
        safe_max = self.safe_max_pairs_for(ex)
        active_on_ex = [c for c in open_cycles if not c.closed and c.exchange.upper() == ex]
        active_pair_names = {c.pair.upper() for c in active_on_ex}

        if pr in active_pair_names:
            return ExposureGateDecision(
                allowed=False,
                exchange=ex,
                pair=pr,
                open_pair_count=len(active_pair_names),
                safe_max_pairs=safe_max,
                cooldown_remaining_sec=0.0,
                reason=f"Siklus {pr} di {ex} masih aktif — cegah duplicate Tranche 1.",
            )

        if len(active_pair_names) >= safe_max:
            return ExposureGateDecision(
                allowed=False,
                exchange=ex,
                pair=pr,
                open_pair_count=len(active_pair_names),
                safe_max_pairs=safe_max,
                cooldown_remaining_sec=0.0,
                reason=(
                    f"Safe_Max_Pairs tercapai untuk {ex}: {len(active_pair_names)}/{safe_max} pair terbuka."
                ),
            )

        if cooldown_until_ms_by_pair:
            key = f"{ex}|{pr}"
            until_ms = int(cooldown_until_ms_by_pair.get(key, 0))
            if ts_ms < until_ms:
                rem = round((until_ms - ts_ms) / 1000.0, 1)
                return ExposureGateDecision(
                    allowed=False,
                    exchange=ex,
                    pair=pr,
                    open_pair_count=len(active_pair_names),
                    safe_max_pairs=safe_max,
                    cooldown_remaining_sec=rem,
                    reason=f"Aggressive-mode cooldown aktif untuk {ex} {pr} (sisa {rem:.1f}s).",
                )

        return ExposureGateDecision(
            allowed=True,
            exchange=ex,
            pair=pr,
            open_pair_count=len(active_pair_names),
            safe_max_pairs=safe_max,
            cooldown_remaining_sec=0.0,
            reason=f"Eksposur aman ({len(active_pair_names)}/{safe_max} pair aktif di {ex}).",
        )


class ProfitGuardExecutor:
    """
    Non-overridable Spot-Only NO_LOSS_SELL Execution Gatekeeper & Smart Recovery State Machine.
    All monetary values, weighted average entries, fees/taxes, BEP, and minimum profitable exits
    use Decimal arithmetic + exchange tick_size / step_size precision rules.
    """

    MAX_TOP3_SLIPPAGE_PCT = 0.08
    MIN_FEE_HURDLE_MULTIPLIER = 1.8

    @staticmethod
    def precision_spec_for(exchange: str, pair: str) -> ExchangePrecisionSpec:
        """[FIX: AUDIT-1] Exchange-accurate tickSize & stepSize rules."""
        ex = exchange.strip().upper()
        pr = pair.strip().upper()
        base = pr.split("/")[0].strip() if "/" in pr else "BTC"
        quote = pr.split("/")[-1].strip() if "/" in pr else ("IDR" if ex == "INDODAX" else "USDT")

        if ex == "INDODAX":
            tick = Decimal("1") if quote == "IDR" else Decimal("0.01")
            step = Decimal("0.00000001") if base in ("BTC", "ETH") else Decimal("0.0001")
            min_notional = Decimal("10000") if quote == "IDR" else Decimal("5")
            return ExchangePrecisionSpec(ex, pr, tick, step, min_notional)

        if ex == "HTX":
            tick = Decimal("0.01") if base in ("BTC", "ETH") else Decimal("0.0001")
            step = Decimal("0.000001") if base in ("BTC", "ETH") else Decimal("0.001")
            return ExchangePrecisionSpec(ex, pr, tick, step, Decimal("5"))

        # BINANCE
        tick = Decimal("0.01") if base in ("BTC", "ETH", "SOL", "BNB") else Decimal("0.0001")
        step = Decimal("0.000001") if base in ("BTC", "ETH") else Decimal("0.001")
        return ExchangePrecisionSpec(ex, pr, tick, step, Decimal("5"))

    @staticmethod
    def resolve_trailing_callback_pct(
        exchange: str,
        configured_trailing_pullback_pct: Optional[float] = None,
    ) -> float:
        ex = exchange.strip().upper()
        min_floor = 0.50 if ex == "INDODAX" else 0.35
        if configured_trailing_pullback_pct is None:
            return min_floor
        cfg = _finite_float(configured_trailing_pullback_pct, min_floor)
        return max(min_floor, min(MAX_TRAILING_PULLBACK_PCT, cfg))

    @staticmethod
    def cost_spec_for(
        exchange: str,
        pair: str,
        indodax_fee_mode: str = "STANDARD_PPN_PPH",
    ) -> ExchangeCostSpec:
        ex = exchange.strip().upper()
        quote = pair.split("/")[-1].strip().upper() if "/" in pair else ("IDR" if ex == "INDODAX" else "USDT")
        floor_rate = float(MIN_NET_PROFIT_FLOOR_RATE)
        if ex == "BINANCE":
            return ExchangeCostSpec(
                exchange="BINANCE",
                pair=pair.upper(),
                quote_currency=quote,
                entry_taker_fee_rate=0.0010,
                exit_taker_fee_rate=0.0010,
                entry_tax_rate=0.0,
                exit_tax_rate=0.0,
                min_net_profit_buffer_rate=floor_rate,
                trailing_callback_pct=0.35,
                label="Binance Spot Taker (0.10% + 0.10%, +0.80% floor)",
                slippage_buffer_rate=0.0005,
                maker_entry_fee_rate=0.0010,
                maker_exit_fee_rate=0.0010,
            )
        if ex == "HTX":
            return ExchangeCostSpec(
                exchange="HTX",
                pair=pair.upper(),
                quote_currency=quote,
                entry_taker_fee_rate=0.0020,
                exit_taker_fee_rate=0.0020,
                entry_tax_rate=0.0,
                exit_tax_rate=0.0,
                min_net_profit_buffer_rate=floor_rate,
                trailing_callback_pct=0.35,
                label="HTX Spot Taker (0.20% + 0.20%, +0.80% floor)",
                slippage_buffer_rate=0.0005,
                maker_entry_fee_rate=0.0020,
                maker_exit_fee_rate=0.0020,
            )
        # INDODAX USDT Market (0.5844% RT: 0.06% taker + 0.0222% bourse + 0.21% PPN buy + 0.21% PPh sell)
        fee_mode_u = str(indodax_fee_mode or "STANDARD_PPN_PPH").strip().upper()
        if quote == "USDT" or fee_mode_u == "INDODAX_USDT":
            return ExchangeCostSpec(
                exchange="INDODAX",
                pair=pair.upper(),
                quote_currency="USDT",
                entry_taker_fee_rate=0.000822,  # 0.06% taker + 0.0222% bourse
                exit_taker_fee_rate=0.000822,   # 0.06% taker + 0.0222% bourse
                entry_tax_rate=0.0021,          # 0.21% PPN buy
                exit_tax_rate=0.0021,           # 0.21% PPh sell
                min_net_profit_buffer_rate=floor_rate,
                trailing_callback_pct=0.50,
                label="Indodax PRO USDT (0.5844% RT + 0.80% floor)",
                slippage_buffer_rate=0.0010,
                maker_entry_fee_rate=0.000522,
                maker_exit_fee_rate=0.000522,
            )
        # INDODAX IDR PRO Mode
        if fee_mode_u == "PRO_IDR" and quote == "IDR":
            return ExchangeCostSpec(
                exchange="INDODAX",
                pair=pair.upper(),
                quote_currency="IDR",
                entry_taker_fee_rate=0.002111,  # 0.20% service + 0.0111% bourse
                exit_taker_fee_rate=0.002111,
                entry_tax_rate=0.0,
                exit_tax_rate=0.0021,  # 0.21% final PPh
                min_net_profit_buffer_rate=floor_rate,
                trailing_callback_pct=0.50,
                label="Indodax PRO IDR (0.6322% RT + 0.80% floor)",
                slippage_buffer_rate=0.0010,
                maker_entry_fee_rate=0.001111,
                maker_exit_fee_rate=0.001111,
            )
        # Indodax PRO Mode IDR (STANDARD_PPN_PPH is the active default):
        # BUY 0.20% service + 0.0111% bourse + 0% PPN
        # SELL 0.20% service + 0.0111% bourse + 0.21% PPh
        # Round-trip taker = 0.6322%
        return ExchangeCostSpec(
            exchange="INDODAX",
            pair=pair.upper(),
            quote_currency=quote,
            entry_taker_fee_rate=0.002111,
            exit_taker_fee_rate=0.002111,
            entry_tax_rate=0.0,
            exit_tax_rate=0.0021,
            min_net_profit_buffer_rate=floor_rate,
            trailing_callback_pct=0.50,
            label="Indodax PRO IDR (0.6322% RT + 0.80% floor)",
            slippage_buffer_rate=0.0010,
            maker_entry_fee_rate=0.001111,
            maker_exit_fee_rate=0.001111,
        )

    @classmethod
    def compute_exact_bep_and_min_exit_decimal(
        cls,
        cycle: TrancheRecoveryCycle,
        cost_spec: Optional[ExchangeCostSpec] = None,
        precision_spec: Optional[ExchangePrecisionSpec] = None,
        is_maker: bool = False,
    ) -> Tuple[Decimal, Decimal, Decimal]:
        """
        [FIX: AUDIT-1] Computes exact Decimal (avg_entry, net_bep, min_profitable_exit)
        with tick_size ceiling rounding on min_profitable_exit_price.
        """
        spec = cost_spec or cls.cost_spec_for(cycle.exchange, cycle.pair, cycle.indodax_fee_mode)
        prec = precision_spec or cls.precision_spec_for(cycle.exchange, cycle.pair)
        qty = cycle.total_coin_qty_dec
        total_invested = cycle.total_gross_capital_dec
        avg_entry = cycle.weighted_avg_entry_price_dec
        if qty <= _ZERO or total_invested <= _ZERO or avg_entry <= _ZERO:
            return _ZERO, _ZERO, _ZERO

        exit_cost = spec.execution_rates(is_maker)[1]
        exit_denom = max(Decimal("0.000001"), _ONE - exit_cost)
        net_bep_raw = total_invested / (qty * exit_denom)

        # Exact BEP × floor × conservative slippage buffer (same SSOT as Android).
        raw_min_exit = spec.min_profitable_exit_from_bep(net_bep_raw)

        # Round minimum profitable exit price UP to exchange tickSize so sell never undercuts BEP
        min_profitable_exit = prec.quantize_price_up(raw_min_exit)
        # Ensure quantized min_exit strictly produces positive net proceeds
        while (qty * min_profitable_exit * exit_denom) <= total_invested:
            min_profitable_exit += prec.tick_size

        return avg_entry, net_bep_raw, min_profitable_exit

    @classmethod
    def compute_exact_bep_and_min_exit(
        cls,
        cycle: TrancheRecoveryCycle,
        cost_spec: Optional[ExchangeCostSpec] = None,
        is_maker: bool = False,
    ) -> Tuple[float, float, float]:
        """Returns (avg_entry_price, net_bep_price, min_profitable_exit_price)."""
        avg_d, bep_d, min_d = cls.compute_exact_bep_and_min_exit_decimal(
            cycle, cost_spec=cost_spec, is_maker=is_maker
        )
        return float(avg_d), float(bep_d), float(min_d)

    @classmethod
    def compute_top3_orderbook_slippage_pct(
        cls,
        levels: Sequence[Tuple[float, float]],
        order_quote_size: float,
    ) -> float:
        """
        Simulates a Market Taker fill across the top-3 orderbook levels [(price, base_qty), ...].
        Returns percentage slippage vs level-1 price. Returns 999.0 if liquidity is insufficient.
        """
        top3: List[Tuple[Decimal, Decimal]] = []
        for p, q in list(levels)[:3]:
            dp, dq = _d(p), _d(q)
            if dp > _ZERO and dq > _ZERO:
                top3.append((dp, dq))
        order_quote = _d(order_quote_size)
        if not top3 or order_quote <= _ZERO:
            return 999.0

        best_price = top3[0][0]
        remaining_quote = order_quote
        acquired_base = _ZERO
        for level_price, level_qty in top3:
            level_quote_cap = level_price * level_qty
            take_quote = min(remaining_quote, level_quote_cap)
            acquired_base += take_quote / level_price
            remaining_quote -= take_quote
            if remaining_quote <= Decimal("0.000001"):
                break
        if remaining_quote > order_quote * Decimal("0.01") or acquired_base <= _ZERO:
            return 999.0
        avg_fill = order_quote / acquired_base
        slippage = (abs(avg_fill - best_price) / best_price) * _HUNDRED
        return float(slippage.quantize(Decimal("0.00001"), rounding=ROUND_HALF_UP))

    def evaluate_sniper_entry(
        self,
        exchange: str,
        pair: str,
        total_pair_capital: float,
        structural_4h: Structural4hEvaluation,
        close_60m: float,
        ema21_60m: float,
        bullish_div_60m: bool,
        ema9_15m: float,
        ema21_15m: float,
        vol_rising_15m: bool,
        ema9_5m: float,
        ema21_5m: float,
        vol_rising_5m: bool,
        top_asks: Sequence[Tuple[float, float]],
        predicted_target_move_pct: float,
        market_type: str = "SPOT",
        leverage: float = 1.0,
        indodax_fee_mode: str = "STANDARD_PPN_PPH",
    ) -> SniperEntryDecision:
        if market_type.upper() != "SPOT" or _finite_float(leverage, 99.0) > 1.0:
            return SniperEntryDecision(
                allowed=False,
                layer_4h_ok=False,
                layer_mtf_ok=False,
                layer_orderbook_ok=False,
                layer_fee_hurdle_ok=False,
                orderbook_slippage_pct=0.0,
                base_order_capital_quote=0.0,
                tranche_allocation_pct=0,
                reason="Spot-Only Mandate: Leverage > 1x atau pasar non-Spot diblokir.",
            )

        spec = self.cost_spec_for(exchange, pair, indodax_fee_mode)
        base_order_cap_dec = max(_ZERO, _d(total_pair_capital) * TRANCHE_WEIGHTS_DEC[0])
        base_order_cap = float(base_order_cap_dec)

        layer_4h_ok = structural_4h.entry_permitted and structural_4h.classification not in (
            Structural4hClassification.FALSE_BREAKOUT_TRAP,
            Structural4hClassification.VALID_BREAKOUT_BEAR,
        )
        m60_ok = (_finite_float(close_60m) > _finite_float(ema21_60m)) or bool(bullish_div_60m)
        m15_ok = (_finite_float(ema9_15m) > _finite_float(ema21_15m)) and bool(vol_rising_15m)
        m5_ok = (_finite_float(ema9_5m) > _finite_float(ema21_5m)) and bool(vol_rising_5m)
        layer_mtf_ok = m60_ok and m15_ok and m5_ok

        slippage_pct = self.compute_top3_orderbook_slippage_pct(top_asks, base_order_cap)
        layer_orderbook_ok = slippage_pct < self.MAX_TOP3_SLIPPAGE_PCT

        required_move_pct = spec.total_roundtrip_cost_pct * self.MIN_FEE_HURDLE_MULTIPLIER
        safe_pred = _finite_float(predicted_target_move_pct, 0.0)
        layer_fee_hurdle_ok = safe_pred >= required_move_pct

        if not layer_4h_ok:
            reason = structural_4h.entry_block_reason or f"Filter 4H menolak ({structural_4h.classification.value})."
        elif not layer_mtf_ok:
            reason = "Multi-TF 60m/15m/5m belum selaras (butuh 60m > EMA21 atau bull div + cross EMA9>EMA21 & volume naik)."
        elif not layer_orderbook_ok:
            reason = f"Slippage Top-3 Orderbook terlalu tinggi ({slippage_pct:.4f}% >= {self.MAX_TOP3_SLIPPAGE_PCT:.2f}%)."
        elif not layer_fee_hurdle_ok:
            reason = f"Target gerak {safe_pred:.2f}% < 1.8x biaya round-trip ({required_move_pct:.2f}%)."
        else:
            reason = (
                f"4-Layer Sniper Entry LOLOS ({structural_4h.classification.value}, "
                f"slippage {slippage_pct:.4f}%, Tranche 1 = 20%)."
            )

        return SniperEntryDecision(
            allowed=layer_4h_ok and layer_mtf_ok and layer_orderbook_ok and layer_fee_hurdle_ok,
            layer_4h_ok=layer_4h_ok,
            layer_mtf_ok=layer_mtf_ok,
            layer_orderbook_ok=layer_orderbook_ok,
            layer_fee_hurdle_ok=layer_fee_hurdle_ok,
            orderbook_slippage_pct=slippage_pct,
            base_order_capital_quote=base_order_cap,
            tranche_allocation_pct=20,
            reason=reason,
        )

    def create_cycle_with_tranche1(
        self,
        cycle_id: str,
        exchange: str,
        pair: str,
        total_allocated_pair_capital: float,
        fill_price: float,
        indodax_fee_mode: str = "STANDARD_PPN_PPH",
        reason: str = "Sniper Entry Tranche 1",
        now_ms: Optional[int] = None,
        client_order_id: str = "",
        actual_coin_qty: Optional[Decimal] = None,
        actual_fee_base: Optional[Decimal] = None,
        actual_fee_quote: Optional[Decimal] = None,
    ) -> TrancheRecoveryCycle:
        fill_d = _d(fill_price)
        alloc_d = _d(total_allocated_pair_capital)
        if fill_d <= _ZERO or alloc_d <= _ZERO:
            raise ValueError("fill_price and total_allocated_pair_capital must be strictly positive")
        spec = self.cost_spec_for(exchange, pair, indodax_fee_mode)
        prec = self.precision_spec_for(exchange, pair)
        q_price = prec.quantize_price_half_even(fill_d)
        if q_price <= _ZERO:
            q_price = fill_d

        cycle = TrancheRecoveryCycle(
            cycle_id=cycle_id,
            exchange=exchange.strip().upper(),
            pair=pair.strip().upper(),
            quote_currency=spec.quote_currency,
            total_allocated_pair_capital=float(alloc_d),
            market_type="SPOT",
            leverage=1.0,
            indodax_fee_mode=indodax_fee_mode,
            current_price=float(q_price),
            best_bid_price=float(q_price),
        )
        self._append_tranche_fill(
            cycle,
            tranche_index=0,
            fill_price=float(q_price),
            reason=reason,
            now_ms=now_ms,
            client_order_id=client_order_id or f"{cycle_id}:T1",
            actual_coin_qty=actual_coin_qty,
            actual_fee_base=actual_fee_base,
            actual_fee_quote=actual_fee_quote,
        )
        return cycle

    def _append_tranche_fill(
        self,
        cycle: TrancheRecoveryCycle,
        tranche_index: int,
        fill_price: float,
        reason: str,
        now_ms: Optional[int] = None,
        client_order_id: str = "",
        actual_coin_qty: Optional[Decimal] = None,
        actual_fee_base: Optional[Decimal] = None,
        actual_fee_quote: Optional[Decimal] = None,
    ) -> TrancheFill:
        tranche_num = tranche_index + 1
        oid = client_order_id or f"{cycle.cycle_id}:T{tranche_num}"
        if cycle.has_tranche_or_order(tranche_num, oid):
            # [FIX: AUDIT-4] Idempotent return of existing tranche fill instead of duplicate order
            return next(
                (t for t in cycle.tranches if t.tranche_number == tranche_num or t.client_order_id == oid),
                cycle.tranches[-1],
            )

        spec = self.cost_spec_for(cycle.exchange, cycle.pair, cycle.indodax_fee_mode)
        prec = self.precision_spec_for(cycle.exchange, cycle.pair)
        weight = TRANCHE_WEIGHTS_DEC[tranche_index]
        gross_target = _d(cycle.total_allocated_pair_capital) * weight
        fill_d = prec.quantize_price_half_even(_d(fill_price))
        if fill_d <= _ZERO:
            fill_d = _d(fill_price)
        if fill_d <= _ZERO:
            raise ValueError("fill_price must be strictly positive")

        if actual_coin_qty is not None:
            raw_actual_qty = _d(actual_coin_qty)
            fee_base_d = _d(actual_fee_base) if actual_fee_base is not None else _ZERO
            net_coin_d = max(_ZERO, raw_actual_qty - fee_base_d)
            coin_qty_d = prec.quantize_qty_down(net_coin_d)
            if coin_qty_d <= _ZERO:
                raise ValueError(
                    f"Kuantitas order terlalu kecil setelah fee dan stepSize {prec.step_size} untuk {cycle.exchange} {cycle.pair}"
                )
            if actual_fee_quote is not None:
                entry_fee_d = _d(actual_fee_quote)
                entry_tax_d = _ZERO
                actual_gross_cap = (raw_actual_qty * fill_d) + entry_fee_d
                actual_net_for_coin = actual_gross_cap
            else:
                actual_net_for_coin = coin_qty_d * fill_d
                entry_fee_d = actual_net_for_coin * spec.entry_taker_fee_dec
                entry_tax_d = actual_net_for_coin * spec.entry_tax_dec
                actual_gross_cap = actual_net_for_coin + entry_fee_d + entry_tax_d
        else:
            # [FIX: AUDIT-1] Compute exact coin qty quantized DOWN to exchange stepSize,
            # enforce min_notional, and store exact Decimal components in TrancheFill.
            entry_cost_rate = spec.entry_total_cost_dec
            raw_net_for_coin = gross_target * (_ONE - entry_cost_rate)
            raw_qty = raw_net_for_coin / fill_d
            coin_qty_d = prec.quantize_qty_down(raw_qty)
            if coin_qty_d <= _ZERO:
                raise ValueError(
                    f"Kuantitas order terlalu kecil setelah stepSize {prec.step_size} untuk {cycle.exchange} {cycle.pair}"
                )

            actual_net_for_coin = coin_qty_d * fill_d
            actual_gross_cap = min(
                gross_target,
                actual_net_for_coin / max(Decimal("0.000001"), _ONE - entry_cost_rate),
            )
            if actual_gross_cap < prec.min_notional:
                raise ValueError(
                    f"Nilai order {float(actual_gross_cap):,.4f} < min_notional {float(prec.min_notional):,.4f} "
                    f"untuk {cycle.exchange} {cycle.pair}"
                )
            entry_fee_d = actual_gross_cap * spec.entry_taker_fee_dec
            entry_tax_d = actual_gross_cap * spec.entry_tax_dec
            actual_net_for_coin = max(_ZERO, actual_gross_cap - entry_fee_d - entry_tax_d)

        fill = TrancheFill(
            tranche_number=tranche_num,
            allocation_pct=int((weight * _HUNDRED).quantize(Decimal("1"), rounding=ROUND_HALF_UP)),
            gross_capital_quote=actual_gross_cap,
            entry_fee_quote=entry_fee_d,
            entry_tax_quote=entry_tax_d,
            net_capital_for_coin_quote=actual_net_for_coin,
            fill_price=fill_d,
            coin_qty=coin_qty_d,
            reason=reason,
            filled_at_ms=int(now_ms if now_ms is not None else time.time() * 1000),
            client_order_id=oid,
        )
        cycle.tranches.append(fill)
        cycle.current_price = float(fill_d)
        cycle.best_bid_price = float(fill_d)
        return fill

    def evaluate_safety_order_trigger(
        self,
        cycle: TrancheRecoveryCycle,
        current_price: float,
        atr_4h_pct: float,
        at_verified_support_60m_or_4h: bool,
        has_15m_rsi_bullish_divergence: bool,
        is_false_breakdown_spring: bool,
        min_drawdown_pct: float = DEFAULT_DCA_TRIGGER_DROP_PCT,
        atr_multiplier: float = 1.5,
    ) -> TrancheRecoveryDecision:
        next_idx = cycle.active_tranches
        configured_min_dd = max(0.5, min(25.0, _finite_float(min_drawdown_pct, DEFAULT_DCA_TRIGGER_DROP_PCT)))
        if cycle.closed or next_idx >= 4 or cycle.last_entry_price <= 0 or _finite_float(current_price) <= 0.0:
            return TrancheRecoveryDecision(
                should_deploy_safety_order=False,
                next_tranche_number=min(4, next_idx + 1),
                allocation_pct=0,
                safety_order_capital_quote=0.0,
                drawdown_from_last_entry_pct=0.0,
                required_drawdown_pct=round(configured_min_dd, 4),
                reason="Seluruh 4 tranche telah terpakai atau siklus sudah tertutup.",
            )

        last_d = _d(cycle.last_entry_price)
        cur_d = _d(current_price)
        drawdown_pct = float(((last_d - cur_d) / last_d) * _HUNDRED)
        safe_atr_mult = max(1.0, min(2.0, _finite_float(atr_multiplier, 1.5)))
        required_dd_pct = max(safe_atr_mult * max(0.0, _finite_float(atr_4h_pct, 0.0)), configured_min_dd)
        next_weight = TRANCHE_WEIGHTS_DEC[next_idx]
        safety_cap_d = _d(cycle.total_allocated_pair_capital) * next_weight
        safety_cap = float(safety_cap_d)
        exhaustion_confirmed = bool(has_15m_rsi_bullish_divergence) or bool(is_false_breakdown_spring)

        allowed = (
            drawdown_pct >= required_dd_pct
            and bool(at_verified_support_60m_or_4h)
            and exhaustion_confirmed
            and (_d(cycle.remaining_reserve_capital) + Decimal("0.000001")) >= safety_cap_d
        )
        if not allowed:
            reasons = []
            if drawdown_pct < required_dd_pct:
                reasons.append(f"Drawdown {drawdown_pct:.2f}% < syarat {required_dd_pct:.2f}%")
            if not at_verified_support_60m_or_4h:
                reasons.append("Belum menyentuh support 60m/4H terverifikasi")
            if not exhaustion_confirmed:
                reasons.append("Menunggu Bullish Divergence RSI 15m atau Spring")
            if (_d(cycle.remaining_reserve_capital) + Decimal("0.000001")) < safety_cap_d:
                reasons.append("Cadangan modal tranche tidak cukup")
            reason = " · ".join(reasons)
        else:
            reason = (
                f"Safety Order Tranche {next_idx + 1}/4 ({int(float(next_weight) * 100)}%) terpicu di support "
                f"pada drawdown -{drawdown_pct:.2f}%."
            )

        return TrancheRecoveryDecision(
            should_deploy_safety_order=allowed,
            next_tranche_number=next_idx + 1,
            allocation_pct=int(round(float(next_weight) * 100)),
            safety_order_capital_quote=safety_cap,
            drawdown_from_last_entry_pct=round(drawdown_pct, 4),
            required_drawdown_pct=round(required_dd_pct, 4),
            reason=reason,
        )

    def execute_safety_order(
        self,
        cycle: TrancheRecoveryCycle,
        fill_price: float,
        reason: str = "Smart Recovery Safety Order",
        now_ms: Optional[int] = None,
        client_order_id: str = "",
        actual_coin_qty: Optional[Decimal] = None,
        actual_fee_base: Optional[Decimal] = None,
        actual_fee_quote: Optional[Decimal] = None,
    ) -> TrancheFill:
        if cycle.closed:
            raise ValueError("Cannot deploy safety order on closed cycle")
        if cycle.active_tranches >= 4:
            raise ValueError("All 4 recovery tranches are already deployed")
        if _d(fill_price) <= _ZERO:
            raise ValueError("fill_price must be positive")
        fill = self._append_tranche_fill(
            cycle=cycle,
            tranche_index=cycle.active_tranches,
            fill_price=fill_price,
            reason=reason,
            now_ms=now_ms,
            client_order_id=client_order_id,
            actual_coin_qty=actual_coin_qty,
            actual_fee_base=actual_fee_base,
            actual_fee_quote=actual_fee_quote,
        )
        # Recompute floor lock & peak since BEP relative to the new lower Min_Profitable_Exit_Price
        _, _, min_exit_d = self.compute_exact_bep_and_min_exit_decimal(cycle)
        cycle.profit_floor_locked = _d(cycle.best_bid_price) >= min_exit_d
        if not cycle.profit_floor_locked:
            cycle.peak_price_since_bep = 0.0
        return fill

    def evaluate_sell_gate(
        self,
        cycle: TrancheRecoveryCycle,
        best_bid_price: float,
        trigger_reason: str = "STRATEGY_EXIT",
    ) -> SellGateDecision:
        """
        Hard NO_LOSS_SELL Execution Gatekeeper.
        Cannot be overridden by Take Profit, Trailing Stop, 4H Bearish Reversal,
        Strategy Switch, Manual Override, or Emergency Stop.
        """
        bid_d = _d(best_bid_price)
        if cycle.closed:
            avg_d, net_bep_d, min_exit_d = self.compute_exact_bep_and_min_exit_decimal(cycle)
            return SellGateDecision(
                allowed=False,
                status=SellGateStatus.SELL_BLOCKED_INVALID_INPUT,
                action_code="CYCLE_ALREADY_CLOSED",
                best_bid_price=_finite_float(best_bid_price),
                avg_entry_price=float(avg_d),
                net_bep_price=float(net_bep_d),
                min_profitable_exit_price=float(min_exit_d),
                total_invested_capital_quote=cycle.total_gross_capital_quote,
                estimated_gross_proceeds_quote=0.0,
                estimated_exit_fee_quote=0.0,
                estimated_exit_tax_quote=0.0,
                estimated_net_proceeds_quote=0.0,
                projected_net_pnl_quote=cycle.realized_net_pnl_quote,
                projected_net_pnl_pct=cycle.realized_net_pnl_pct,
                profit_floor_locked=cycle.profit_floor_locked,
                peak_price_since_bep=cycle.peak_price_since_bep,
                transitioned_to_recovery=False,
                reason="Siklus posisi sudah ditutup sebelumnya (cegah duplicate sell).",
            )

        if bid_d <= _ZERO:
            avg_d, net_bep_d, min_exit_d = self.compute_exact_bep_and_min_exit_decimal(cycle)
            return SellGateDecision(
                allowed=False,
                status=SellGateStatus.SELL_BLOCKED_INVALID_INPUT,
                action_code="SELL_BLOCKED_INVALID_INPUT",
                best_bid_price=0.0,
                avg_entry_price=float(avg_d),
                net_bep_price=float(net_bep_d),
                min_profitable_exit_price=float(min_exit_d),
                total_invested_capital_quote=cycle.total_gross_capital_quote,
                estimated_gross_proceeds_quote=0.0,
                estimated_exit_fee_quote=0.0,
                estimated_exit_tax_quote=0.0,
                estimated_net_proceeds_quote=0.0,
                projected_net_pnl_quote=0.0,
                projected_net_pnl_pct=0.0,
                profit_floor_locked=cycle.profit_floor_locked,
                peak_price_since_bep=cycle.peak_price_since_bep,
                transitioned_to_recovery=False,
                reason="Best Bid Price tidak valid / non-finite.",
            )

        if cycle.market_type.upper() != "SPOT" or _finite_float(cycle.leverage, 99.0) > 1.0:
            return SellGateDecision(
                allowed=False,
                status=SellGateStatus.SELL_BLOCKED_NON_SPOT,
                action_code="SELL_BLOCKED_NON_SPOT",
                best_bid_price=float(bid_d),
                avg_entry_price=cycle.weighted_avg_entry_price,
                net_bep_price=0.0,
                min_profitable_exit_price=0.0,
                total_invested_capital_quote=cycle.total_gross_capital_quote,
                estimated_gross_proceeds_quote=0.0,
                estimated_exit_fee_quote=0.0,
                estimated_exit_tax_quote=0.0,
                estimated_net_proceeds_quote=0.0,
                projected_net_pnl_quote=0.0,
                projected_net_pnl_pct=0.0,
                profit_floor_locked=cycle.profit_floor_locked,
                peak_price_since_bep=cycle.peak_price_since_bep,
                transitioned_to_recovery=False,
                reason="Spot-Only Mandate dilanggar.",
            )

        spec = self.cost_spec_for(cycle.exchange, cycle.pair, cycle.indodax_fee_mode)
        avg_d, net_bep_d, min_exit_d = self.compute_exact_bep_and_min_exit_decimal(cycle, spec)
        total_invested_d = cycle.total_gross_capital_dec
        gross_proceeds_d = cycle.total_coin_qty_dec * bid_d
        exit_fee_d = gross_proceeds_d * spec.exit_taker_fee_dec
        exit_tax_d = gross_proceeds_d * spec.exit_tax_dec
        net_proceeds_d = max(_ZERO, gross_proceeds_d - exit_fee_d - exit_tax_d)
        net_pnl_d = net_proceeds_d - total_invested_d
        net_pnl_pct_d = (net_pnl_d / total_invested_d * _HUNDRED) if total_invested_d > _ZERO else _ZERO

        # Pure read-only evaluation (zero mutations on cycle state)
        is_profitable_exit = (
            bid_d > _ZERO
            and bid_d >= min_exit_d
            and net_proceeds_d > total_invested_d
            and net_pnl_d > _ZERO
        )

        if not is_profitable_exit:
            block_reason = (
                f"SELL diblokir ({trigger_reason}): Best Bid {float(bid_d):,.4f} < Min Exit {float(min_exit_d):,.4f} "
                f"(Est. Net PnL {float(net_pnl_pct_d):+.2f}%). Posisi masuk mode Smart Recovery."
            )
            return SellGateDecision(
                allowed=False,
                status=SellGateStatus.SELL_BLOCKED_BELOW_NET_BEP,
                action_code="SELL_BLOCKED_BELOW_NET_BEP",
                best_bid_price=float(bid_d),
                avg_entry_price=float(avg_d),
                net_bep_price=float(net_bep_d),
                min_profitable_exit_price=float(min_exit_d),
                total_invested_capital_quote=float(total_invested_d),
                estimated_gross_proceeds_quote=float(gross_proceeds_d),
                estimated_exit_fee_quote=float(exit_fee_d),
                estimated_exit_tax_quote=float(exit_tax_d),
                estimated_net_proceeds_quote=float(net_proceeds_d),
                projected_net_pnl_quote=float(net_pnl_d),
                projected_net_pnl_pct=float(net_pnl_pct_d),
                profit_floor_locked=False,
                peak_price_since_bep=cycle.peak_price_since_bep,
                transitioned_to_recovery=True,
                reason=block_reason,
            )

        status = (
            SellGateStatus.SELL_APPROVED_TRAILING_TP
            if trigger_reason == "TRAILING_TAKE_PROFIT"
            else SellGateStatus.SELL_APPROVED_PROFIT_LOCKED
        )
        peak = max(_d(cycle.peak_price_since_bep), bid_d)
        return SellGateDecision(
            allowed=True,
            status=status,
            action_code=status.value,
            best_bid_price=float(bid_d),
            avg_entry_price=float(avg_d),
            net_bep_price=float(net_bep_d),
            min_profitable_exit_price=float(min_exit_d),
            total_invested_capital_quote=float(total_invested_d),
            estimated_gross_proceeds_quote=float(gross_proceeds_d),
            estimated_exit_fee_quote=float(exit_fee_d),
            estimated_exit_tax_quote=float(exit_tax_d),
            estimated_net_proceeds_quote=float(net_proceeds_d),
            projected_net_pnl_quote=float(net_pnl_d),
            projected_net_pnl_pct=float(net_pnl_pct_d),
            profit_floor_locked=True,
            peak_price_since_bep=float(peak),
            transitioned_to_recovery=False,
            reason=(
                f"NO_LOSS_SELL Lolos: Bid {float(bid_d):,.4f} >= Min Exit {float(min_exit_d):,.4f} "
                f"(Net Profit {float(net_pnl_pct_d):+.2f}% setelah fee & pajak)."
            ),
        )

    def _apply_sell_gate_side_effects(
        self,
        cycle: TrancheRecoveryCycle,
        decision: SellGateDecision,
        close_if_allowed: bool,
        trigger_reason: str,
    ) -> None:
        if decision.best_bid_price > 0.0 and not cycle.closed:
            cycle.current_price = decision.best_bid_price
            cycle.best_bid_price = decision.best_bid_price
        if decision.status == SellGateStatus.SELL_BLOCKED_BELOW_NET_BEP:
            cycle.sell_blocked_count += 1
            cycle.recovery_mode = True
            cycle.profit_floor_locked = False
            cycle.peak_price_since_bep = 0.0
            cycle.last_sell_gate_status = decision.status.value
            cycle.last_sell_block_reason = decision.reason
        elif decision.allowed:
            cycle.profit_floor_locked = True
            cycle.recovery_mode = False
            cycle.last_sell_gate_status = decision.status.value
            cycle.last_sell_block_reason = ""
            if close_if_allowed:
                cycle.closed = True
                cycle.realized_net_pnl_quote = decision.projected_net_pnl_quote
                cycle.realized_net_pnl_pct = decision.projected_net_pnl_pct
                cycle.closed_reason = f"{decision.action_code}:{trigger_reason}"

    def attempt_forced_exit(
        self,
        cycle: TrancheRecoveryCycle,
        best_bid_price: float,
        trigger_reason: str = "EMERGENCY_STOP",
    ) -> SellGateDecision:
        """
        [FIX: AUDIT-2] Unified gatekeeper entrypoint for 4H Bearish Reversal, Strategy Switch,
        Manual Override, or Emergency Stop. Marks cycle closed ONLY if evaluate_sell_gate approves.
        """
        decision = self.evaluate_sell_gate(cycle, best_bid_price, trigger_reason=trigger_reason)
        if not cycle.closed and decision.status != SellGateStatus.SELL_BLOCKED_INVALID_INPUT:
            self._apply_sell_gate_side_effects(cycle, decision, close_if_allowed=True, trigger_reason=trigger_reason)
        return decision

    def process_market_tick(
        self,
        cycle: TrancheRecoveryCycle,
        best_bid_price: float,
        force_exit_requested: bool = False,
        trigger_reason: str = "FORCED_OR_4H_BEARISH_EXIT",
        configured_trailing_pullback_pct: Optional[float] = None,
    ) -> SellGateDecision:
        """
        Evaluates live Best_Bid against Profit Floor Lock & Dynamic Trailing Take-Profit.
        - Short-circuits immediately if cycle is already closed (zero double-sell).
        - Below Min_Profitable_Exit_Price: resets floor lock/peak, blocks any sell, maintains Smart Recovery.
        - Above Min_Profitable_Exit_Price: locks floor and tracks Peak_Price_Since_BEP,
          firing Market Taker SELL on max(configured, exchange_min) pullback (strictly >= Min_Exit).
        """
        if cycle.closed:
            return self.evaluate_sell_gate(cycle, best_bid_price, trigger_reason=trigger_reason)

        bid_d = _d(best_bid_price)
        if bid_d <= _ZERO:
            return self.evaluate_sell_gate(cycle, best_bid_price, trigger_reason=trigger_reason)

        spec = self.cost_spec_for(cycle.exchange, cycle.pair, cycle.indodax_fee_mode)
        effective_callback_pct = self.resolve_trailing_callback_pct(
            cycle.exchange,
            configured_trailing_pullback_pct=configured_trailing_pullback_pct,
        )
        avg_d, net_bep_d, min_exit_d = self.compute_exact_bep_and_min_exit_decimal(cycle, spec)
        cycle.current_price = float(bid_d)
        cycle.best_bid_price = float(bid_d)

        total_invested_d = cycle.total_gross_capital_dec
        gross_proceeds_d = cycle.total_coin_qty_dec * bid_d
        exit_fee_d = gross_proceeds_d * spec.exit_taker_fee_dec
        exit_tax_d = gross_proceeds_d * spec.exit_tax_dec
        net_proceeds_d = max(_ZERO, gross_proceeds_d - exit_fee_d - exit_tax_d)
        net_pnl_d = net_proceeds_d - total_invested_d
        net_pnl_pct_d = (net_pnl_d / total_invested_d * _HUNDRED) if total_invested_d > _ZERO else _ZERO

        if bid_d < min_exit_d or net_proceeds_d <= total_invested_d:
            # Reset stale floor lock & peak since price dropped below Min_Profitable_Exit_Price
            cycle.profit_floor_locked = False
            cycle.peak_price_since_bep = 0.0
            cycle.recovery_mode = True
            if force_exit_requested:
                decision = self.evaluate_sell_gate(cycle, float(bid_d), trigger_reason=trigger_reason)
                self._apply_sell_gate_side_effects(cycle, decision, close_if_allowed=False, trigger_reason=trigger_reason)
                return decision
            cycle.last_sell_gate_status = SellGateStatus.HOLD_SMART_RECOVERY_ACTIVE.value
            return SellGateDecision(
                allowed=False,
                status=SellGateStatus.HOLD_SMART_RECOVERY_ACTIVE,
                action_code=SellGateStatus.HOLD_SMART_RECOVERY_ACTIVE.value,
                best_bid_price=float(bid_d),
                avg_entry_price=float(avg_d),
                net_bep_price=float(net_bep_d),
                min_profitable_exit_price=float(min_exit_d),
                total_invested_capital_quote=float(total_invested_d),
                estimated_gross_proceeds_quote=float(gross_proceeds_d),
                estimated_exit_fee_quote=float(exit_fee_d),
                estimated_exit_tax_quote=float(exit_tax_d),
                estimated_net_proceeds_quote=float(net_proceeds_d),
                projected_net_pnl_quote=float(net_pnl_d),
                projected_net_pnl_pct=float(net_pnl_pct_d),
                profit_floor_locked=False,
                peak_price_since_bep=0.0,
                transitioned_to_recovery=True,
                reason="Harga di bawah Min Profitable Exit; NO_LOSS_SELL menjaga posisi & memantau Safety Order.",
            )

        # Price cleared Min_Profitable_Exit_Price: activate Hard Profit Floor Lock
        cycle.profit_floor_locked = True
        cycle.recovery_mode = False
        prev_peak_d = _d(cycle.peak_price_since_bep)
        peak_d = max(prev_peak_d if prev_peak_d > _ZERO else bid_d, bid_d)
        cycle.peak_price_since_bep = float(peak_d)
        retrace_pct = float(((peak_d - bid_d) / peak_d) * _HUNDRED) if peak_d > _ZERO else 0.0

        if force_exit_requested or retrace_pct >= effective_callback_pct:
            reason_tag = "TRAILING_TAKE_PROFIT" if not force_exit_requested else trigger_reason
            gate = self.evaluate_sell_gate(
                cycle,
                float(bid_d),
                trigger_reason=reason_tag,
            )
            self._apply_sell_gate_side_effects(cycle, gate, close_if_allowed=True, trigger_reason=reason_tag)
            return gate

        cycle.last_sell_gate_status = SellGateStatus.HOLD_FLOOR_LOCKED_TRACKING_PEAK.value
        return SellGateDecision(
            allowed=False,
            status=SellGateStatus.HOLD_FLOOR_LOCKED_TRACKING_PEAK,
            action_code=SellGateStatus.HOLD_FLOOR_LOCKED_TRACKING_PEAK.value,
            best_bid_price=float(bid_d),
            avg_entry_price=float(avg_d),
            net_bep_price=float(net_bep_d),
            min_profitable_exit_price=float(min_exit_d),
            total_invested_capital_quote=float(total_invested_d),
            estimated_gross_proceeds_quote=float(gross_proceeds_d),
            estimated_exit_fee_quote=float(exit_fee_d),
            estimated_exit_tax_quote=float(exit_tax_d),
            estimated_net_proceeds_quote=float(net_proceeds_d),
            projected_net_pnl_quote=float(net_pnl_d),
            projected_net_pnl_pct=float(net_pnl_pct_d),
            profit_floor_locked=True,
            peak_price_since_bep=cycle.peak_price_since_bep,
            transitioned_to_recovery=False,
            reason=(
                f"Profit Floor terkunci >= {float(min_exit_d):,.4f}. Trailing TP memantau puncak "
                f"{cycle.peak_price_since_bep:,.4f} (retrace {retrace_pct:.2f}% / {effective_callback_pct:.2f}%)."
            ),
        )
