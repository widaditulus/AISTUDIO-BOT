"""
Dashboard Telemetry & Dual-Tier Alarm Schemas (Tier 1 Pre-Alert & Tier 2 Confirmed 4H/Exit).

Supports Pydantic BaseModel when installed on the VPS FastAPI runtime, and falls back to
standard dataclasses in lightweight test/sandbox environments.
All numeric outputs are strictly sanitized against NaN/Inf for Android Moshi JSON parity.
"""

from __future__ import annotations

from dataclasses import asdict, dataclass, field
from decimal import Decimal
import math
import time
from typing import Any, Dict, List, Optional

from backend.engine.profit_guard_executor import (
    ProfitGuardExecutor,
    SellGateDecision,
    SellGateStatus,
    TrancheRecoveryCycle,
)
from backend.engine.structural_4h import Structural4hClassification, Structural4hEvaluation


# [FIX: AUDIT-6] Sanitize NaN/Inf values so JSON payloads never break strict Android Moshi deserialization
def _safe_num(val: Any, decimals: Optional[int] = None, default: float = 0.0) -> float:
    try:
        f = float(val)
    except (TypeError, ValueError):
        return default
    if not math.isfinite(f):
        return default
    return round(f, decimals) if decimals is not None else f


def _sanitize_json_tree(obj: Any) -> Any:
    if isinstance(obj, float):
        return obj if math.isfinite(obj) else 0.0
    if isinstance(obj, Decimal):
        return float(obj) if obj.is_finite() else 0.0
    if isinstance(obj, dict):
        return {k: _sanitize_json_tree(v) for k, v in obj.items()}
    if isinstance(obj, list):
        return [_sanitize_json_tree(v) for v in obj]
    return obj


def _dump_model(obj: Any) -> Dict[str, Any]:
    if hasattr(obj, "model_dump"):
        return _sanitize_json_tree(obj.model_dump())
    if hasattr(obj, "dict") and callable(obj.dict) and not isinstance(obj, dict):
        return _sanitize_json_tree(obj.dict())
    return _sanitize_json_tree(asdict(obj))


@dataclass
class Structural4hTelemetry:
    exchange: str
    pair: str
    classification: str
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
    cross_exchange_required: bool
    cross_exchange_confirmed: bool
    cross_exchange_variance_pct: Optional[float]
    cross_exchange_reason: str
    post_close_buffer_satisfied: bool
    seconds_since_4h_close: float
    countdown_to_wib_close_min: int
    next_close_wib_label: str
    last_close_wib_label: str
    tier1_triggered: bool
    tier1_pierced_level_type: str
    tier1_pierced_price: float
    tier1_message: str
    tier2_confirmed_event: bool
    notes: List[str] = field(default_factory=list)

    def to_dict(self) -> Dict[str, Any]:
        return _dump_model(self)


@dataclass
class PositionTelemetryPayload:
    cycle_id: str
    exchange: str
    pair: str
    quote_currency: str
    market_type: str
    avg_entry_price: float
    net_bep_price: float
    min_profitable_exit_price: float
    current_price: float
    best_bid_price: float
    current_net_pnl_pct: float
    current_net_pnl_quote: float
    total_invested_capital_quote: float
    total_coin_qty: float
    total_entry_fees_taxes_quote: float
    round_trip_cost_pct: float
    min_net_profit_buffer_pct: float
    active_tranches: int
    max_tranches: int
    tranche_label: str
    tranche_capital_pct_used: int
    profit_floor_locked: bool
    peak_price_since_bep: float
    recovery_mode: bool
    progress_to_min_exit_pct: float
    sell_blocked_count: int
    last_sell_gate_status: str
    last_sell_block_reason: str
    closed: bool

    def to_dict(self) -> Dict[str, Any]:
        return _dump_model(self)


@dataclass
class TierAlarmPayload:
    tier: int  # 1 = Pre-Alert, 2 = Confirmed Execution / Gatekeeper
    alarm_type: str
    severity: str  # "INFO" | "WARNING" | "ACTIONABLE" | "BLOCKED"
    exchange: str
    pair: str
    signal_state_4h: str
    countdown_to_wib_close_min: int
    wib_close_label: str
    active_tranches: int
    tranche_label: str
    weighted_avg_entry: float
    net_bep_price: float
    min_profitable_exit_price: float
    net_pnl_pct: float
    message: str
    timestamp_ms: int

    def to_dict(self) -> Dict[str, Any]:
        return _dump_model(self)


@dataclass
class DashboardTelemetryResponse:
    no_loss_sell_invariant_active: bool
    spot_only_enforced: bool
    structural_4h: Optional[Structural4hTelemetry]
    positions: List[PositionTelemetryPayload]
    tier_alarms: List[TierAlarmPayload]
    generated_at_ms: int
    vps_runtime_mode: str = "paper_full"
    exchange_connection_status: Dict[str, Any] = field(default_factory=dict)
    last_market_context_message: str = ""

    def to_dict(self) -> Dict[str, Any]:
        return _sanitize_json_tree(
            {
                "no_loss_sell_invariant_active": self.no_loss_sell_invariant_active,
                "spot_only_enforced": self.spot_only_enforced,
                "structural_4h": self.structural_4h.to_dict() if self.structural_4h else None,
                "positions": [p.to_dict() for p in self.positions],
                "tier_alarms": [a.to_dict() for a in self.tier_alarms],
                "generated_at_ms": self.generated_at_ms,
                "vps_runtime_mode": self.vps_runtime_mode,
                "exchange_connection_status": self.exchange_connection_status,
                "last_market_context_message": self.last_market_context_message,
            }
        )


def build_structural_4h_telemetry(eval_4h: Structural4hEvaluation) -> Structural4hTelemetry:
    var_pct = eval_4h.cross_anchor.variance_pct
    safe_var = _safe_num(var_pct, 4) if var_pct is not None and math.isfinite(var_pct) else None
    return Structural4hTelemetry(
        exchange=eval_4h.exchange,
        pair=eval_4h.pair,
        classification=eval_4h.classification.value,
        r_4h=_safe_num(eval_4h.r_4h, 6),
        s_4h=_safe_num(eval_4h.s_4h, 6),
        atr_4h=_safe_num(eval_4h.atr_4h, 6),
        atr_4h_pct=_safe_num(eval_4h.atr_4h_pct, 4),
        ema21_4h=_safe_num(eval_4h.ema21_4h, 6),
        ema50_4h=_safe_num(eval_4h.ema50_4h, 6),
        rsi14_4h=_safe_num(eval_4h.rsi14_4h, 2, default=50.0),
        volume_ratio_4h=_safe_num(eval_4h.volume_ratio_4h, 3, default=1.0),
        evaluated_close_price=_safe_num(eval_4h.evaluated_close_price, 6),
        evaluated_candle_ts_ms=int(eval_4h.evaluated_candle_ts_ms),
        is_oversold_lower_range=bool(eval_4h.is_oversold_lower_range),
        entry_permitted=bool(eval_4h.entry_permitted),
        entry_block_reason=eval_4h.entry_block_reason,
        cross_exchange_required=bool(eval_4h.cross_anchor.required),
        cross_exchange_confirmed=bool(eval_4h.cross_anchor.confirmed),
        cross_exchange_variance_pct=safe_var,
        cross_exchange_reason=eval_4h.cross_anchor.reason,
        post_close_buffer_satisfied=bool(eval_4h.clock_sync.post_close_buffer_satisfied),
        seconds_since_4h_close=_safe_num(eval_4h.clock_sync.seconds_since_close, 3),
        countdown_to_wib_close_min=int(eval_4h.clock_sync.countdown_to_wib_close_min),
        next_close_wib_label=eval_4h.clock_sync.next_close_wib_label,
        last_close_wib_label=eval_4h.clock_sync.last_close_wib_label,
        tier1_triggered=bool(eval_4h.tier1_pre_alert.triggered),
        tier1_pierced_level_type=eval_4h.tier1_pre_alert.pierced_level_type,
        tier1_pierced_price=_safe_num(eval_4h.tier1_pre_alert.pierced_price, 6),
        tier1_message=eval_4h.tier1_pre_alert.message,
        tier2_confirmed_event=bool(eval_4h.tier2_confirmed_event),
        notes=list(eval_4h.notes),
    )


def build_position_telemetry(
    cycle: TrancheRecoveryCycle,
    executor: ProfitGuardExecutor,
) -> PositionTelemetryPayload:
    spec = executor.cost_spec_for(cycle.exchange, cycle.pair, cycle.indodax_fee_mode)
    avg_d, net_bep_d, min_exit_d = executor.compute_exact_bep_and_min_exit_decimal(cycle, spec)
    avg_entry = float(avg_d)
    net_bep = float(net_bep_d)
    min_exit = float(min_exit_d)

    bid = _safe_num(cycle.best_bid_price, default=0.0)
    if bid <= 0.0:
        bid = _safe_num(cycle.current_price, default=0.0)
    if bid <= 0.0:
        bid = avg_entry

    # [FIX: AUDIT-1] Exact Decimal net PnL calculation for telemetry parity
    bid_d = Decimal(str(bid))
    total_invested_d = cycle.total_gross_capital_dec
    gross_proceeds_d = cycle.total_coin_qty_dec * bid_d
    exit_fee_d = gross_proceeds_d * spec.exit_taker_fee_dec
    exit_tax_d = gross_proceeds_d * spec.exit_tax_dec
    net_proceeds_d = max(Decimal("0"), gross_proceeds_d - exit_fee_d - exit_tax_d)
    net_pnl_quote = float(net_proceeds_d - total_invested_d)
    net_pnl_pct = float((net_proceeds_d - total_invested_d) / total_invested_d * Decimal("100")) if total_invested_d > 0 else 0.0

    # Progress from avg_entry (0%) toward min_profitable_exit_price (100%)
    if min_exit > avg_entry > 0:
        progress = ((bid - avg_entry) / (min_exit - avg_entry)) * 100.0
    elif bid >= min_exit > 0:
        progress = 100.0
    else:
        progress = 0.0

    pct_used = sum(t.allocation_pct for t in cycle.tranches)
    return PositionTelemetryPayload(
        cycle_id=cycle.cycle_id,
        exchange=cycle.exchange,
        pair=cycle.pair,
        quote_currency=cycle.quote_currency,
        market_type=cycle.market_type,
        avg_entry_price=_safe_num(avg_entry, 6),
        net_bep_price=_safe_num(net_bep, 6),
        min_profitable_exit_price=_safe_num(min_exit, 6),
        current_price=_safe_num(cycle.current_price or bid, 6),
        best_bid_price=_safe_num(bid, 6),
        current_net_pnl_pct=_safe_num(net_pnl_pct, 4),
        current_net_pnl_quote=_safe_num(net_pnl_quote, 6),
        total_invested_capital_quote=_safe_num(float(total_invested_d), 6),
        total_coin_qty=_safe_num(cycle.total_coin_qty, 10),
        total_entry_fees_taxes_quote=_safe_num(cycle.total_entry_fees_taxes_quote, 6),
        round_trip_cost_pct=_safe_num(spec.total_roundtrip_cost_pct, 4),
        min_net_profit_buffer_pct=_safe_num(spec.min_net_profit_buffer_pct, 4),
        active_tranches=int(cycle.active_tranches),
        max_tranches=int(cycle.max_tranches),
        tranche_label=f"{cycle.active_tranches}/{cycle.max_tranches}",
        tranche_capital_pct_used=int(pct_used),
        profit_floor_locked=bool(cycle.profit_floor_locked),
        peak_price_since_bep=_safe_num(cycle.peak_price_since_bep, 6),
        recovery_mode=bool(cycle.recovery_mode),
        progress_to_min_exit_pct=_safe_num(max(0.0, min(100.0, progress)), 2),
        sell_blocked_count=int(cycle.sell_blocked_count),
        last_sell_gate_status=cycle.last_sell_gate_status,
        last_sell_block_reason=cycle.last_sell_block_reason,
        closed=bool(cycle.closed),
    )


def build_tier_alarms(
    structural_eval: Optional[Structural4hEvaluation],
    cycle: Optional[TrancheRecoveryCycle] = None,
    executor: Optional[ProfitGuardExecutor] = None,
    sell_decision: Optional[SellGateDecision] = None,
    now_ms: Optional[int] = None,
) -> List[TierAlarmPayload]:
    ts = int(now_ms if now_ms is not None else time.time() * 1000)
    alarms: List[TierAlarmPayload] = []

    exec_inst = executor or ProfitGuardExecutor()
    if cycle is not None:
        pos_tel = build_position_telemetry(cycle, exec_inst)
        active_tranches = pos_tel.active_tranches
        tranche_label = pos_tel.tranche_label
        avg_entry = pos_tel.avg_entry_price
        net_bep = pos_tel.net_bep_price
        min_exit = pos_tel.min_profitable_exit_price
        net_pnl_pct = pos_tel.current_net_pnl_pct
        ex = pos_tel.exchange
        pr = pos_tel.pair
    else:
        active_tranches = 0
        tranche_label = "0/4"
        avg_entry = 0.0
        net_bep = 0.0
        min_exit = 0.0
        net_pnl_pct = 0.0
        ex = structural_eval.exchange if structural_eval else "INDODAX"
        pr = structural_eval.pair if structural_eval else "BTC/IDR"

    signal_state = structural_eval.classification.value if structural_eval else "NEUTRAL_RANGE"
    countdown_min = structural_eval.clock_sync.countdown_to_wib_close_min if structural_eval else 0
    wib_label = structural_eval.clock_sync.next_close_wib_label if structural_eval else "WIB"

    # Tier 1: Intracandle Pre-Alert
    if structural_eval and structural_eval.tier1_pre_alert.triggered:
        alarms.append(
            TierAlarmPayload(
                tier=1,
                alarm_type=f"TIER1_INTRACANDLE_{structural_eval.tier1_pre_alert.pierced_level_type}_PIERCE",
                severity="WARNING",
                exchange=ex,
                pair=pr,
                signal_state_4h=signal_state,
                countdown_to_wib_close_min=countdown_min,
                wib_close_label=wib_label,
                active_tranches=active_tranches,
                tranche_label=tranche_label,
                weighted_avg_entry=_safe_num(avg_entry, 6),
                net_bep_price=_safe_num(net_bep, 6),
                min_profitable_exit_price=_safe_num(min_exit, 6),
                net_pnl_pct=_safe_num(net_pnl_pct, 4),
                message=structural_eval.tier1_pre_alert.message,
                timestamp_ms=ts,
            )
        )

    # Tier 2A: Confirmed 4H Candle Event (False Trap / Spring / Breakout)
    if structural_eval and structural_eval.tier2_confirmed_event:
        severity = "ACTIONABLE" if structural_eval.classification in (
            Structural4hClassification.VALID_BREAKOUT_BULL,
            Structural4hClassification.FALSE_BREAKDOWN_SPRING,
        ) else "WARNING"
        alarms.append(
            TierAlarmPayload(
                tier=2,
                alarm_type=f"TIER2_4H_{structural_eval.classification.value}",
                severity=severity,
                exchange=ex,
                pair=pr,
                signal_state_4h=signal_state,
                countdown_to_wib_close_min=countdown_min,
                wib_close_label=wib_label,
                active_tranches=active_tranches,
                tranche_label=tranche_label,
                weighted_avg_entry=_safe_num(avg_entry, 6),
                net_bep_price=_safe_num(net_bep, 6),
                min_profitable_exit_price=_safe_num(min_exit, 6),
                net_pnl_pct=_safe_num(net_pnl_pct, 4),
                message=(
                    f"Tier 2 Terkonfirmasi ({structural_eval.clock_sync.last_close_wib_label}): "
                    f"{structural_eval.classification.value}. "
                    f"Entry={avg_entry:,.2f} | Min Exit={min_exit:,.2f} | Net PnL={net_pnl_pct:+.2f}%"
                ),
                timestamp_ms=ts,
            )
        )

    # Tier 2B: NO_LOSS_SELL Execution Gate / Profit Floor Lock Event
    if sell_decision is not None:
        if sell_decision.status == SellGateStatus.SELL_BLOCKED_BELOW_NET_BEP:
            sev = "BLOCKED"
        elif sell_decision.allowed:
            sev = "ACTIONABLE"
        else:
            sev = "INFO"
        alarms.append(
            TierAlarmPayload(
                tier=2,
                alarm_type=f"TIER2_{sell_decision.action_code}",
                severity=sev,
                exchange=ex,
                pair=pr,
                signal_state_4h=signal_state,
                countdown_to_wib_close_min=countdown_min,
                wib_close_label=wib_label,
                active_tranches=active_tranches,
                tranche_label=tranche_label,
                weighted_avg_entry=_safe_num(sell_decision.avg_entry_price, 6),
                net_bep_price=_safe_num(sell_decision.net_bep_price, 6),
                min_profitable_exit_price=_safe_num(sell_decision.min_profitable_exit_price, 6),
                net_pnl_pct=_safe_num(sell_decision.projected_net_pnl_pct, 4),
                message=sell_decision.reason,
                timestamp_ms=ts,
            )
        )

    return alarms


def build_dashboard_telemetry(
    structural_eval: Optional[Structural4hEvaluation],
    cycles: List[TrancheRecoveryCycle],
    executor: Optional[ProfitGuardExecutor] = None,
    last_sell_decision: Optional[SellGateDecision] = None,
    now_ms: Optional[int] = None,
    vps_runtime_mode: str = "paper_full",
    exchange_connection_status: Optional[Dict[str, Any]] = None,
    last_market_context_message: str = "",
) -> DashboardTelemetryResponse:
    exec_inst = executor or ProfitGuardExecutor()
    ts = int(now_ms if now_ms is not None else time.time() * 1000)
    active_cycles = [c for c in cycles if not c.closed]
    pos_payloads = [build_position_telemetry(c, exec_inst) for c in active_cycles]

    alarms: List[TierAlarmPayload] = []
    if not active_cycles:
        alarms.extend(
            build_tier_alarms(
                structural_eval=structural_eval,
                cycle=None,
                executor=exec_inst,
                sell_decision=last_sell_decision,
                now_ms=ts,
            )
        )
    else:
        for idx, active_cycle in enumerate(active_cycles):
            # Include shared structural 4H alarms once on the first active cycle,
            # and emit per-cycle gate/status alarms for every open cycle.
            cycle_decision = last_sell_decision if idx == 0 else None
            cycle_struct = structural_eval if idx == 0 else None
            cycle_alarms = build_tier_alarms(
                structural_eval=cycle_struct,
                cycle=active_cycle,
                executor=exec_inst,
                sell_decision=cycle_decision,
                now_ms=ts,
            )
            alarms.extend(cycle_alarms)
            if idx > 0 and active_cycle.last_sell_block_reason:
                pos_tel = pos_payloads[idx]
                alarms.append(
                    TierAlarmPayload(
                        tier=2,
                        alarm_type=f"TIER2_{active_cycle.last_sell_gate_status}",
                        severity="BLOCKED" if "BLOCKED" in active_cycle.last_sell_gate_status else "INFO",
                        exchange=pos_tel.exchange,
                        pair=pos_tel.pair,
                        signal_state_4h=structural_eval.classification.value if structural_eval else "NEUTRAL_RANGE",
                        countdown_to_wib_close_min=structural_eval.clock_sync.countdown_to_wib_close_min if structural_eval else 0,
                        wib_close_label=structural_eval.clock_sync.next_close_wib_label if structural_eval else "WIB",
                        active_tranches=pos_tel.active_tranches,
                        tranche_label=pos_tel.tranche_label,
                        weighted_avg_entry=_safe_num(pos_tel.avg_entry_price, 6),
                        net_bep_price=_safe_num(pos_tel.net_bep_price, 6),
                        min_profitable_exit_price=_safe_num(pos_tel.min_profitable_exit_price, 6),
                        net_pnl_pct=_safe_num(pos_tel.current_net_pnl_pct, 4),
                        message=active_cycle.last_sell_block_reason,
                        timestamp_ms=ts,
                    )
                )

    return DashboardTelemetryResponse(
        no_loss_sell_invariant_active=True,
        spot_only_enforced=True,
        structural_4h=build_structural_4h_telemetry(structural_eval) if structural_eval else None,
        positions=pos_payloads,
        tier_alarms=alarms,
        generated_at_ms=ts,
        vps_runtime_mode=vps_runtime_mode,
        exchange_connection_status=dict(exchange_connection_status or {}),
        last_market_context_message=last_market_context_message,
    )
