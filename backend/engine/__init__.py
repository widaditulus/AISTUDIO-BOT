"""Quantitative Trading Engine modules (4H Structural Gatekeeper & NO_LOSS_SELL Profit Guard)."""

from .structural_4h import (
    AsyncStructural4hDetector,
    Candle4h,
    CrossExchangeAnchorCheck,
    Structural4hClassification,
    Structural4hClockSync,
    Structural4hEvaluation,
    Tier1IntracandleAlert,
    compute_4h_clock_sync,
)
from .profit_guard_executor import (
    ExchangeCostSpec,
    ProfitGuardExecutor,
    SellGateDecision,
    SellGateStatus,
    SniperEntryDecision,
    TrancheFill,
    TrancheRecoveryCycle,
    TrancheRecoveryDecision,
)

__all__ = [
    "AsyncStructural4hDetector",
    "Candle4h",
    "CrossExchangeAnchorCheck",
    "Structural4hClassification",
    "Structural4hClockSync",
    "Structural4hEvaluation",
    "Tier1IntracandleAlert",
    "compute_4h_clock_sync",
    "ExchangeCostSpec",
    "ProfitGuardExecutor",
    "SellGateDecision",
    "SellGateStatus",
    "SniperEntryDecision",
    "TrancheFill",
    "TrancheRecoveryCycle",
    "TrancheRecoveryDecision",
]
