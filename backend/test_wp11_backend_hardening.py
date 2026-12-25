"""WP-11: backend import, DTO, health and auth rate-limit hardening."""
import asyncio
import sys

import pytest
from pydantic import ValidationError

from backend.quantum_quant_api import (
    MAX_CANDLES_PER_REQUEST,
    AnalyzeRequestDto,
    AuthRateLimiter,
    CandleDto,
    health,
)


def _candle(i: int = 0) -> CandleDto:
    return CandleDto(
        timestamp_ms=1_700_000_000_000 + i * 900_000,
        open=100.0,
        high=101.0,
        low=99.0,
        close=100.5,
        volume=10.0,
    )


def test_analyze_dto_rejects_more_than_max_candles() -> None:
    with pytest.raises(ValidationError):
        AnalyzeRequestDto(
            exchange="INDODAX",
            pair="BTC/IDR",
            live_price=100.0,
            timestamp_ms=1,
            candles_15m=[_candle(i) for i in range(MAX_CANDLES_PER_REQUEST + 1)],
        )


def test_analyze_dto_accepts_boundary_length() -> None:
    dto = AnalyzeRequestDto(
        exchange="INDODAX",
        pair="BTC/IDR",
        live_price=100.0,
        timestamp_ms=1,
        candles_15m=[_candle(i) for i in range(MAX_CANDLES_PER_REQUEST)],
    )
    assert len(dto.candles_15m) == MAX_CANDLES_PER_REQUEST


def test_health_is_minimal_without_bot_or_exchange_leak() -> None:
    payload = asyncio.run(health())
    assert set(payload.keys()) == {"status", "service"}
    assert payload["status"] == "ok"
    assert "bot_running" not in payload
    assert "exchange" not in payload
    assert "uptime_seconds" not in payload


def test_auth_rate_limiter_blocks_then_recovers() -> None:
    limiter = AuthRateLimiter(max_attempts=3, window_sec=60.0)
    assert limiter.check_and_record("k", 0.0)[0]
    assert limiter.check_and_record("k", 1.0)[0]
    assert limiter.check_and_record("k", 2.0)[0]
    allowed, retry_after = limiter.check_and_record("k", 3.0)
    assert not allowed
    assert retry_after > 0
    assert limiter.check_and_record("k", 61.0)[0]


def test_no_duplicate_top_level_module() -> None:
    import backend.quantum_quant_api  # noqa: F401

    assert "backend.quantum_quant_api" in sys.modules
    assert "quantum_quant_api" not in sys.modules
