"""
Server-side Spot-only Exchange Adapters for Indodax, Binance, and HTX.

Security & Reliability Invariants:
- Spot only (zero Futures/margin/leverage endpoints).
- MakerFirstLiveGate.ENABLED stays False by default unless explicitly instructed.
- API keys & secrets are read strictly from environment variables (never hardcoded,
  never persisted to SQLite/disk, never returned in API payloads, always redacted in logs).
- Exponential backoff applies only to idempotent reads / HTTP 429 / 5xx; order POSTs
  are NEVER blindly retried to prevent duplicate fills (rely on deterministic clientOrderId
  + reconciliation instead).
- Simple per-exchange circuit breaker trips after consecutive upstream failures.
"""

from __future__ import annotations

from abc import ABC, abstractmethod
import base64
from dataclasses import dataclass, field
from decimal import Decimal, ROUND_DOWN
import hashlib
import hmac
import json
import logging
import math
import os
import re
import threading
import time
from typing import Any, Callable, Dict, List, Optional, Tuple
from urllib import error as urllib_error
from urllib import parse as urllib_parse
from urllib import request as urllib_request

logger = logging.getLogger(__name__)

# Compile-time safety mirror of Android MakerFirstLiveGate.ENABLED = false.
MAKER_FIRST_LIVE_GATE_ENABLED: bool = False

ENV_ENABLE_LIVE_VPS = "ENABLE_LIVE_VPS_EXECUTION"

_EXCHANGE_CREDENTIAL_ENV: Dict[str, Tuple[str, str]] = {
    "INDODAX": ("INDODAX_API_KEY", "INDODAX_API_SECRET"),
    "BINANCE": ("BINANCE_API_KEY", "BINANCE_API_SECRET"),
    "HTX": ("HTX_API_KEY", "HTX_API_SECRET"),
}

_SECRET_PATTERN = re.compile(
    r"(?i)(api[_-]?key|api[_-]?secret|secret|signature|sign|x-api-token|x-mbx-apikey|accesskeyid|token|key)"
    r"([\"']?\s*[:=]\s*[\"']?)([^\s,\"'&}]+)"
)
_PG_URL_SECRET_PATTERN = re.compile(
    r"(postgres(?:ql)?(?:\+\w+)?://[^:/@\s]+:)([^@\s]+)(@)",
    re.IGNORECASE,
)


def is_live_vps_execution_enabled() -> bool:
    return os.environ.get(ENV_ENABLE_LIVE_VPS, "").strip().lower() == "true"


def get_exchange_credentials_from_env(exchange: str) -> Tuple[str, str]:
    key_var, secret_var = _EXCHANGE_CREDENTIAL_ENV.get(exchange.strip().upper(), ("", ""))
    if not key_var or not secret_var:
        return "", ""
    return os.environ.get(key_var, "").strip(), os.environ.get(secret_var, "").strip()


def redact_secrets(text: str, extra_secrets: Optional[List[str]] = None) -> str:
    """Scrubs sensitive credentials/tokens/signatures/database URLs from error messages and logs."""
    out = str(text or "")
    candidates: List[str] = []
    if extra_secrets:
        candidates.extend(s for s in extra_secrets if s and len(s) >= 4)
    for ex in _EXCHANGE_CREDENTIAL_ENV:
        k, s = get_exchange_credentials_from_env(ex)
        if k and len(k) >= 4:
            candidates.append(k)
        if s and len(s) >= 4:
            candidates.append(s)
    api_tok = os.environ.get("QUANTUM_API_TOKEN", "").strip()
    if api_tok and len(api_tok) >= 4:
        candidates.append(api_tok)
    db_url = os.environ.get("DATABASE_URL", "").strip()
    if db_url and len(db_url) >= 4:
        candidates.append(db_url)
        try:
            parsed_db = urllib_parse.urlsplit(db_url)
            if parsed_db.password and len(parsed_db.password) >= 4:
                candidates.append(parsed_db.password)
        except Exception:  # noqa: BLE001
            pass
    for secret in sorted(set(candidates), key=len, reverse=True):
        out = out.replace(secret, "[REDACTED]")
    out = _SECRET_PATTERN.sub(r"\1\2[REDACTED]", out)
    out = _PG_URL_SECRET_PATTERN.sub(r"\1[REDACTED]\3", out)
    return out


class ExchangeAdapterError(RuntimeError):
    """Sanitized exchange error with optional HTTP status code."""

    def __init__(self, message: str, status_code: Optional[int] = None, ambiguous: bool = False) -> None:
        super().__init__(redact_secrets(message))
        self.status_code = status_code
        self.ambiguous = ambiguous


class CircuitBreakerOpenError(ExchangeAdapterError):
    """Raised when an exchange circuit breaker is open after repeated failures."""


class LiveCredentialsMissingError(ExchangeAdapterError):
    """Raised fail-closed when live execution is requested without env credentials."""


ALLOWED_EXCHANGE_HOSTS = frozenset(
    {
        "api.binance.com",
        "api1.binance.com",
        "api2.binance.com",
        "api3.binance.com",
        "api.huobi.pro",
        "indodax.com",
    }
)

FORBIDDEN_TRADE_ONLY_TOKENS: Tuple[str, ...] = (
    "withdraw",
    "transfer",
    "sub-account",
    "subaccount",
    "internal",
    "universal",
    "deposit",
    "margin/borrow",
    "futures",
    "loan",
    "giftcard",
    "pay/",
    "convert/send",
)

ALLOWED_INDODAX_METHODS = frozenset(
    {
        "getInfo",
        "trade",
        "getOrder",
        "getOrderByClientOrderId",
        "cancelOrder",
        "cancelByClientOrderId",
    }
)


def assert_trade_only_request(method: str, url: str, body: Optional[bytes] = None) -> None:
    """
    TradeOnlySecurityGuard parity with Android LiveSpotTradingClient.kt.
    Blocks non-allowlisted hosts, forbidden withdraw/transfer/margin/futures tokens,
    and non-allowlisted Indodax private API methods before any HTTP transport runs.
    """
    parsed = urllib_parse.urlsplit(str(url or ""))
    host = (parsed.hostname or "").strip().lower()
    if parsed.scheme.lower() != "https" or host not in ALLOWED_EXCHANGE_HOSTS:
        raise ExchangeAdapterError(
            f"TradeOnlySecurityGuard memblokir host/scheme tidak diizinkan: {parsed.scheme}://{host}"
        )
    body_text = ""
    if body:
        body_text = body.decode("utf-8", errors="ignore")
    path_and_query = f"{parsed.path}?{parsed.query}".lower()
    body_lower = body_text.lower()
    for token in FORBIDDEN_TRADE_ONLY_TOKENS:
        if token in path_and_query or token in body_lower:
            raise ExchangeAdapterError(
                f"TradeOnlySecurityGuard memblokir endpoint/parameter terlarang: {token}"
            )
    if host == "indodax.com" and parsed.path.rstrip("/") == "/tapi" and body_text:
        qs = urllib_parse.parse_qs(body_text, keep_blank_values=False)
        for m in qs.get("method", []):
            if m not in ALLOWED_INDODAX_METHODS:
                raise ExchangeAdapterError(
                    f"TradeOnlySecurityGuard memblokir method Indodax tidak diizinkan: {m}"
                )


@dataclass
class TickerQuote:
    exchange: str
    pair: str
    last: float
    bid: float
    ask: float
    timestamp_ms: int


@dataclass
class OrderBookSnapshot:
    exchange: str
    pair: str
    bids: List[Tuple[float, float]] = field(default_factory=list)
    asks: List[Tuple[float, float]] = field(default_factory=list)
    timestamp_ms: int = 0


@dataclass
class OrderExecutionResult:
    exchange: str
    pair: str
    side: str
    order_type: str
    status: str  # "NEW" | "PARTIALLY_FILLED" | "FILLED" | "CANCELED" | "REJECTED" | "AMBIGUOUS"
    outcome: str  # "ACCEPTED" | "POST_ONLY_REJECTED" | "REJECTED" | "AMBIGUOUS"
    order_id: str = ""
    client_order_id: str = ""
    filled_qty: float = 0.0
    avg_fill_price: float = 0.0
    fee_quote: float = 0.0
    fee_base: float = 0.0
    fee_asset: str = ""
    message: str = ""
    timestamp_ms: int = 0

    @property
    def effective_qty(self) -> float:
        """Effective net coin quantity acquired after deducting base-asset fee on BUY."""
        if self.side.upper() == "BUY" and self.fee_base > 0:
            return max(0.0, self.filled_qty - self.fee_base)
        return self.filled_qty

    def to_dict(self) -> Dict[str, Any]:
        return {
            "exchange": self.exchange,
            "pair": self.pair,
            "side": self.side,
            "order_type": self.order_type,
            "status": self.status,
            "outcome": self.outcome,
            "order_id": self.order_id,
            "client_order_id": self.client_order_id,
            "filled_qty": self.filled_qty,
            "avg_fill_price": self.avg_fill_price,
            "fee_quote": self.fee_quote,
            "fee_base": self.fee_base,
            "fee_asset": self.fee_asset,
            "message": redact_secrets(self.message),
            "timestamp_ms": self.timestamp_ms,
        }


class SimpleCircuitBreaker:
    """Thread-safe consecutive-failure circuit breaker per exchange."""

    def __init__(
        self,
        failure_threshold: int = 5,
        reset_timeout_sec: float = 60.0,
        clock: Callable[[], float] = time.monotonic,
    ) -> None:
        self.failure_threshold = max(1, int(failure_threshold))
        self.reset_timeout_sec = max(1.0, float(reset_timeout_sec))
        self._clock = clock
        self._lock = threading.Lock()
        self._consecutive_failures = 0
        self._opened_at: Optional[float] = None
        self._last_error = ""

    def allow_request(self) -> bool:
        with self._lock:
            if self._opened_at is None:
                return True
            if (self._clock() - self._opened_at) >= self.reset_timeout_sec:
                # Half-open probe
                return True
            return False

    def record_success(self) -> None:
        with self._lock:
            self._consecutive_failures = 0
            self._opened_at = None
            self._last_error = ""

    def record_failure(self, err: str) -> None:
        with self._lock:
            self._consecutive_failures += 1
            self._last_error = redact_secrets(err)[:200]
            if self._consecutive_failures >= self.failure_threshold and self._opened_at is None:
                self._opened_at = self._clock()

    def is_open(self) -> bool:
        with self._lock:
            if self._opened_at is None:
                return False
            return (self._clock() - self._opened_at) < self.reset_timeout_sec

    @property
    def last_error(self) -> str:
        with self._lock:
            return self._last_error

    @property
    def consecutive_failures(self) -> int:
        with self._lock:
            return self._consecutive_failures


# Transport signature: (method, url, headers, body_bytes, timeout_sec) -> (status_code, body_text)
HttpTransport = Callable[[str, str, Dict[str, str], Optional[bytes], float], Tuple[int, str]]


def default_urllib_transport(
    method: str,
    url: str,
    headers: Dict[str, str],
    body: Optional[bytes],
    timeout_sec: float,
) -> Tuple[int, str]:
    req = urllib_request.Request(url=url, data=body, headers=headers, method=method.upper())
    try:
        with urllib_request.urlopen(req, timeout=timeout_sec) as resp:  # nosec B310
            return int(resp.status), resp.read().decode("utf-8", errors="replace")
    except urllib_error.HTTPError as exc:
        raw = exc.read().decode("utf-8", errors="replace") if exc.fp else ""
        return int(exc.code), raw


class ExchangeHttpClient:
    """HTTP client with exponential backoff for idempotent calls and secret redaction."""

    def __init__(
        self,
        exchange_name: str,
        transport: Optional[HttpTransport] = None,
        timeout_sec: float = 12.0,
        max_retries: int = 3,
        base_backoff_sec: float = 0.4,
        sleep_fn: Callable[[float], None] = time.sleep,
        circuit_breaker: Optional[SimpleCircuitBreaker] = None,
    ) -> None:
        self.exchange_name = exchange_name.upper()
        self._transport = transport or default_urllib_transport
        self.timeout_sec = max(1.0, float(timeout_sec))
        self.max_retries = max(0, int(max_retries))
        self.base_backoff_sec = max(0.0, float(base_backoff_sec))
        self._sleep = sleep_fn
        self.breaker = circuit_breaker or SimpleCircuitBreaker()

    def request_json(
        self,
        method: str,
        url: str,
        headers: Optional[Dict[str, str]] = None,
        body: Optional[bytes] = None,
        *,
        retry_on_error: bool = True,
        extra_secrets: Optional[List[str]] = None,
    ) -> Any:
        assert_trade_only_request(method, url, body)
        if not self.breaker.allow_request():
            raise CircuitBreakerOpenError(
                f"{self.exchange_name} circuit breaker aktif sementara setelah error beruntun."
            )
        hdrs = {"Accept": "application/json", "User-Agent": "QuantPulse-VPS/1.0"}
        if headers:
            hdrs.update(headers)
        attempts = (self.max_retries + 1) if retry_on_error else 1
        last_exc: Optional[ExchangeAdapterError] = None
        for attempt in range(attempts):
            try:
                status, raw_text = self._transport(method, url, hdrs, body, self.timeout_sec)
            except (TimeoutError, urllib_error.URLError, OSError) as exc:
                safe_msg = redact_secrets(f"{self.exchange_name} network/timeout error: {type(exc).__name__}: {exc}", extra_secrets)
                last_exc = ExchangeAdapterError(safe_msg, ambiguous=not retry_on_error)
                self.breaker.record_failure(safe_msg)
                if retry_on_error and attempt < attempts - 1:
                    self._sleep(min(8.0, self.base_backoff_sec * (2 ** attempt)))
                    continue
                raise last_exc from exc

            if status == 429 or 500 <= status < 600:
                safe_msg = redact_secrets(f"{self.exchange_name} HTTP {status}: {raw_text[:180]}", extra_secrets)
                last_exc = ExchangeAdapterError(safe_msg, status_code=status, ambiguous=(not retry_on_error and status >= 500))
                self.breaker.record_failure(safe_msg)
                if retry_on_error and attempt < attempts - 1:
                    self._sleep(min(8.0, self.base_backoff_sec * (2 ** attempt)))
                    continue
                raise last_exc

            if status >= 400:
                safe_msg = redact_secrets(f"{self.exchange_name} HTTP {status}: {raw_text[:200]}", extra_secrets)
                # 4xx client/order rejections should not trip the connectivity breaker unless auth/rate-limit
                if status in (401, 403):
                    self.breaker.record_failure(safe_msg)
                raise ExchangeAdapterError(safe_msg, status_code=status, ambiguous=False)

            try:
                parsed = json.loads(raw_text) if raw_text else {}
            except json.JSONDecodeError as exc:
                safe_msg = redact_secrets(f"{self.exchange_name} respons JSON tidak valid.", extra_secrets)
                self.breaker.record_failure(safe_msg)
                raise ExchangeAdapterError(safe_msg, status_code=status, ambiguous=True) from exc

            self.breaker.record_success()
            return parsed

        if last_exc is not None:
            raise last_exc
        raise ExchangeAdapterError(f"{self.exchange_name} gagal tanpa detail error.")


class ExchangeAdapter(ABC):
    """Uniform Spot-only adapter contract for Indodax, Binance, and HTX."""

    exchange_name: str = ""

    def __init__(
        self,
        http_client: Optional[ExchangeHttpClient] = None,
        api_key: Optional[str] = None,
        api_secret: Optional[str] = None,
    ) -> None:
        env_key, env_secret = get_exchange_credentials_from_env(self.exchange_name)
        self._api_key = (env_key if api_key is None else api_key).strip()
        self._api_secret = (env_secret if api_secret is None else api_secret).strip()
        self.http = http_client or ExchangeHttpClient(self.exchange_name)

    def _secrets(self) -> List[str]:
        return [s for s in (self._api_key, self._api_secret) if s]

    def is_configured(self) -> bool:
        return bool(self._api_key and self._api_secret)

    def _require_credentials(self) -> None:
        if not self.is_configured():
            key_var, secret_var = _EXCHANGE_CREDENTIAL_ENV.get(self.exchange_name, ("API_KEY", "API_SECRET"))
            raise LiveCredentialsMissingError(
                f"Kredensial {self.exchange_name} belum dikonfigurasi di env VPS ({key_var}/{secret_var})."
            )

    def credentials_status(self) -> Dict[str, Any]:
        return {
            "exchange": self.exchange_name,
            "configured": self.is_configured(),
            "circuit_open": self.http.breaker.is_open(),
            "consecutive_failures": self.http.breaker.consecutive_failures,
            "last_error": redact_secrets(self.http.breaker.last_error, self._secrets()),
        }

    @abstractmethod
    def fetch_ticker(self, pair: str) -> TickerQuote:
        raise NotImplementedError

    @abstractmethod
    def fetch_orderbook(self, pair: str, depth: int = 5) -> OrderBookSnapshot:
        raise NotImplementedError

    @abstractmethod
    def fetch_balances(self) -> Dict[str, float]:
        raise NotImplementedError

    @abstractmethod
    def place_spot_order(
        self,
        pair: str,
        side: str,
        order_type: str,
        quantity: float,
        price: Optional[float],
        client_order_id: str,
        post_only: bool = False,
        time_in_force: Optional[str] = None,
    ) -> OrderExecutionResult:
        raise NotImplementedError

    @abstractmethod
    def get_order_status(
        self,
        pair: str,
        order_id: str = "",
        client_order_id: str = "",
    ) -> OrderExecutionResult:
        raise NotImplementedError

    @abstractmethod
    def cancel_order(
        self,
        pair: str,
        order_id: str = "",
        client_order_id: str = "",
    ) -> OrderExecutionResult:
        raise NotImplementedError

    def fetch_trading_rules(self, pair: str) -> Any:
        """
        Fetches dynamic trading rules (`tick_size`, `step_size`, `min_notional`).
        Fail-closed: defaults to conservative static ExchangePrecisionSpec.
        """
        from .profit_guard_executor import ProfitGuardExecutor

        return ProfitGuardExecutor.precision_spec_for(self.exchange_name, pair)

    def fetch_candles(
        self,
        pair: str,
        interval: str = "15m",
        limit: int = 250,
    ) -> List[Dict[str, Any]]:
        """
        Fetches public read-only OHLCV candles sorted ascending by `timestamp_ms`.
        Safe default returns [] so test/mock adapters without candle overrides remain compatible.
        """
        return []


_INTERVAL_TO_SECONDS: Dict[str, int] = {
    "1m": 60,
    "5m": 300,
    "15m": 900,
    "1h": 3600,
    "4h": 14400,
    "1d": 86400,
}


def _normalize_candle_rows(rows: List[Dict[str, Any]], limit: int) -> List[Dict[str, Any]]:
    by_ts: Dict[int, Dict[str, Any]] = {}
    for row in rows:
        try:
            raw_ts = int(float(row.get("timestamp_ms") or 0))
            if raw_ts <= 0:
                continue
            ts_ms = raw_ts if raw_ts > 10_000_000_000 else raw_ts * 1000
            o = float(row.get("open") or 0.0)
            c = float(row.get("close") or 0.0)
            h = float(row.get("high") or o)
            l = float(row.get("low") or o)
            v = float(row.get("volume") or 0.0)
            if not (math.isfinite(o) and math.isfinite(c) and math.isfinite(h) and math.isfinite(l) and math.isfinite(v)):
                continue
            if o <= 0.0 or c <= 0.0:
                continue
            by_ts[ts_ms] = {
                "timestamp_ms": ts_ms,
                "open": o,
                "high": max(h, o, c),
                "low": max(1e-12, min(l, o, c)),
                "close": c,
                "volume": max(0.0, v),
            }
        except (TypeError, ValueError):
            continue
    ordered = [by_ts[k] for k in sorted(by_ts.keys())]
    if len(ordered) < 30:
        logger.warning("CANDLE_INSUFFICIENT_BARS: jumlah candle valid %d < 30", len(ordered))
    safe_limit = max(1, int(limit))
    return ordered[-safe_limit:]


def _positive_decimal_or_none(value: Any) -> Optional[Decimal]:
    try:
        d = Decimal(str(value))
    except Exception:  # noqa: BLE001
        return None
    if not d.is_finite() or d <= Decimal("0"):
        return None
    return d.normalize() if d == d.to_integral() else d


def _validate_spot_order_args(pair: str, side: str, order_type: str, quantity: float, client_order_id: str) -> Tuple[str, str, str]:
    pr = pair.strip().upper()
    sd = side.strip().upper()
    ot = order_type.strip().upper()
    if "/" not in pr:
        raise ValueError(f"Format pair Spot tidak valid: {pair}")
    if sd not in ("BUY", "SELL"):
        raise ValueError(f"Side order Spot tidak valid: {side}")
    if ot not in ("LIMIT", "MARKET"):
        raise ValueError(f"Tipe order Spot tidak valid (hanya LIMIT/MARKET): {order_type}")
    if quantity <= 0.0:
        raise ValueError("Quantity order harus > 0.")
    if not client_order_id or not client_order_id.strip():
        raise ValueError("client_order_id deterministik wajib diisi.")
    return pr, sd, ot


def _preflight_spot_order(
    exchange_name: str,
    pair: str,
    side: str,
    order_type: str,
    quantity: float,
    price: Optional[float],
    client_order_id: str,
) -> Tuple[Optional[OrderExecutionResult], Decimal, Optional[Decimal]]:
    from .profit_guard_executor import ProfitGuardExecutor

    pr, sd, ot = _validate_spot_order_args(pair, side, order_type, quantity, client_order_id)
    prec = ProfitGuardExecutor.precision_spec_for(exchange_name, pr)
    qty_d = prec.quantize_qty_down(Decimal(str(quantity)))
    if qty_d <= Decimal("0"):
        return (
            OrderExecutionResult(
                exchange=exchange_name,
                pair=pr,
                side=sd,
                order_type=ot,
                status="REJECTED",
                outcome="REJECTED",
                client_order_id=client_order_id,
                message=f"Order quantity {quantity} is zero after step_size ({prec.step_size}) quantization.",
                timestamp_ms=int(time.time() * 1000),
            ),
            qty_d,
            None,
        )

    price_d: Optional[Decimal] = None
    if price is not None and price > 0:
        if sd == "SELL" and ot == "LIMIT":
            price_d = prec.quantize_price_up(Decimal(str(price)))
        else:
            price_d = prec.quantize_price_down(Decimal(str(price)))

    # Fail-closed min_notional verification
    if price_d is not None and price_d > Decimal("0"):
        notional = qty_d * price_d
        if notional < prec.min_notional:
            return (
                OrderExecutionResult(
                    exchange=exchange_name,
                    pair=pr,
                    side=sd,
                    order_type=ot,
                    status="REJECTED",
                    outcome="REJECTED",
                    client_order_id=client_order_id,
                    message=f"Order notional {notional} is below exchange min_notional ({prec.min_notional}).",
                    timestamp_ms=int(time.time() * 1000),
                ),
                qty_d,
                price_d,
            )

    return None, qty_d, price_d


def _safe_client_id(client_order_id: str, limit: int) -> str:
    """ID deterministik yang hanya berisi huruf/angka/_/-."""
    if len(client_order_id) <= limit and re.fullmatch(r"[A-Za-z0-9_-]+", client_order_id):
        return client_order_id
    return "q" + hashlib.sha256(client_order_id.encode()).hexdigest()[: limit - 1]


class IndodaxAdapter(ExchangeAdapter):
    exchange_name = "INDODAX"
    PUBLIC_BASE = "https://indodax.com/api"
    PRIVATE_URL = "https://indodax.com/tapi"

    @staticmethod
    def _symbol(pair: str) -> str:
        base, quote = pair.strip().lower().split("/", 1)
        return f"{base}_{quote}"

    def _private_post(self, method_name: str, params: Dict[str, Any], *, retry_on_error: bool) -> Dict[str, Any]:
        self._require_credentials()
        payload = {"method": method_name, "nonce": str(int(time.time() * 1000))}
        payload.update(params)
        encoded = urllib_parse.urlencode(payload).encode("utf-8")
        sig = hmac.new(self._api_secret.encode("utf-8"), encoded, hashlib.sha512).hexdigest()
        headers = {
            "Key": self._api_key,
            "Sign": sig,
            "Content-Type": "application/x-www-form-urlencoded",
        }
        data = self.http.request_json(
            "POST",
            self.PRIVATE_URL,
            headers=headers,
            body=encoded,
            retry_on_error=retry_on_error,
            extra_secrets=self._secrets(),
        )
        if not isinstance(data, dict) or int(data.get("success", 0)) != 1:
            err_msg = redact_secrets(str((data or {}).get("error") or "Indodax API error"), self._secrets())
            raise ExchangeAdapterError(f"Indodax {method_name} gagal: {err_msg}", ambiguous=False)
        return data.get("return") or {}

    def fetch_ticker(self, pair: str) -> TickerQuote:
        sym = self._symbol(pair)
        data = self.http.request_json("GET", f"{self.PUBLIC_BASE}/ticker/{sym}", retry_on_error=True)
        ticker = (data or {}).get("ticker") or {}
        last = float(ticker.get("last") or 0.0)
        bid = float(ticker.get("buy") or last)
        ask = float(ticker.get("sell") or last)
        return TickerQuote(
            exchange=self.exchange_name,
            pair=pair.upper(),
            last=last,
            bid=bid,
            ask=ask,
            timestamp_ms=int(float(ticker.get("server_time") or time.time()) * 1000),
        )

    def fetch_orderbook(self, pair: str, depth: int = 5) -> OrderBookSnapshot:
        sym = self._symbol(pair)
        data = self.http.request_json("GET", f"{self.PUBLIC_BASE}/depth/{sym}", retry_on_error=True)
        bids = [(float(p), float(q)) for p, q in ((data or {}).get("buy") or [])[:depth]]
        asks = [(float(p), float(q)) for p, q in ((data or {}).get("sell") or [])[:depth]]
        return OrderBookSnapshot(
            exchange=self.exchange_name,
            pair=pair.upper(),
            bids=bids,
            asks=asks,
            timestamp_ms=int(time.time() * 1000),
        )

    def fetch_balances(self) -> Dict[str, float]:
        ret = self._private_post("getInfo", {}, retry_on_error=True)
        raw_bal = ret.get("balance") or {}
        return {str(k).upper(): float(v) for k, v in raw_bal.items() if float(v) >= 0.0}

    def place_spot_order(
        self,
        pair: str,
        side: str,
        order_type: str,
        quantity: float,
        price: Optional[float],
        client_order_id: str,
        post_only: bool = False,
        time_in_force: Optional[str] = None,
    ) -> OrderExecutionResult:
        rejected_res, qty_d, price_d = _preflight_spot_order(
            self.exchange_name, pair, side, order_type, quantity, price, client_order_id
        )
        if rejected_res is not None:
            return rejected_res

        pr, sd, ot = _validate_spot_order_args(pair, side, order_type, quantity, client_order_id)
        tif = (time_in_force or "").strip().upper()
        base, quote = pr.split("/", 1)
        sym = f"{base.lower()}_{quote.lower()}"
        params: Dict[str, Any] = {
            "pair": sym,
            "type": sd.lower(),
            "client_order_id": _safe_client_id(client_order_id, 32),
            "order_type": "market" if (ot == "MARKET" or not MAKER_FIRST_LIVE_GATE_ENABLED and not post_only and ot == "MARKET") else "limit",
        }
        if params["order_type"] == "limit":
            if price_d is None or price_d <= Decimal("0"):
                raise ValueError("Harga LIMIT wajib > 0.")
            params["price"] = str(price_d)
        if sd == "BUY" and params["order_type"] == "market":
            if price_d is None or price_d <= Decimal("0"):
                raise ValueError("Harga acuan wajib untuk beli pasar Indodax.")
            step = Decimal("1") if quote == "IDR" else Decimal("0.01")
            params[quote.lower()] = str((qty_d * price_d).quantize(step, rounding=ROUND_DOWN))
        else:
            params[base.lower()] = str(qty_d)
        try:
            ret = self._private_post("trade", params, retry_on_error=False)
            order_id = str(ret.get("order_id") or "")
            filled = float(ret.get(f"receive_{base.lower()}" if sd == "BUY" else f"sold_{base.lower()}") or 0.0)
            fee_val = float(ret.get("fee") or 0.0)
            ref_px = float(price_d if price_d is not None else (price or 0.0))
            if params["order_type"] == "limit" and tif == "IOC":
                remain_raw = ret.get(f"remain_{base.lower()}")
                if remain_raw is not None and float(remain_raw) <= 0.0 and filled > 0.0:
                    return OrderExecutionResult(
                        exchange=self.exchange_name,
                        pair=pr,
                        side=sd,
                        order_type="LIMIT",
                        status="FILLED",
                        outcome="ACCEPTED",
                        order_id=order_id,
                        client_order_id=client_order_id,
                        filled_qty=filled,
                        avg_fill_price=ref_px,
                        fee_quote=fee_val,
                        timestamp_ms=int(time.time() * 1000),
                    )
                if order_id or client_order_id:
                    try:
                        self.cancel_order(pr, order_id=order_id, client_order_id=client_order_id)
                    except ExchangeAdapterError:
                        pass
                    try:
                        st_res = self.get_order_status(pr, order_id=order_id, client_order_id=client_order_id)
                        return OrderExecutionResult(
                            exchange=self.exchange_name,
                            pair=pr,
                            side=sd,
                            order_type="LIMIT",
                            status=st_res.status,
                            outcome="ACCEPTED",
                            order_id=st_res.order_id or order_id,
                            client_order_id=client_order_id,
                            filled_qty=st_res.filled_qty,
                            avg_fill_price=st_res.avg_fill_price if st_res.avg_fill_price > 0 else ref_px,
                            fee_quote=st_res.fee_quote or fee_val,
                            timestamp_ms=int(time.time() * 1000),
                        )
                    except ExchangeAdapterError as status_exc:
                        return OrderExecutionResult(
                            exchange=self.exchange_name,
                            pair=pr,
                            side=sd,
                            order_type="LIMIT",
                            status="AMBIGUOUS",
                            outcome="AMBIGUOUS",
                            order_id=order_id,
                            client_order_id=client_order_id,
                            filled_qty=filled,
                            avg_fill_price=ref_px,
                            fee_quote=fee_val,
                            message=str(status_exc),
                            timestamp_ms=int(time.time() * 1000),
                        )
            return OrderExecutionResult(
                exchange=self.exchange_name,
                pair=pr,
                side=sd,
                order_type=params["order_type"].upper(),
                status="FILLED" if filled > 0 and params["order_type"] == "market" else "NEW",
                outcome="ACCEPTED",
                order_id=order_id,
                client_order_id=client_order_id,
                filled_qty=filled,
                avg_fill_price=ref_px,
                fee_quote=fee_val,
                timestamp_ms=int(time.time() * 1000),
            )
        except ExchangeAdapterError as exc:
            msg_l = str(exc).lower()
            if post_only and ("post only" in msg_l or "post-only" in msg_l or "maker" in msg_l):
                return OrderExecutionResult(
                    exchange=self.exchange_name,
                    pair=pr,
                    side=sd,
                    order_type="LIMIT",
                    status="REJECTED",
                    outcome="POST_ONLY_REJECTED",
                    client_order_id=client_order_id,
                    message=str(exc),
                    timestamp_ms=int(time.time() * 1000),
                )
            return OrderExecutionResult(
                exchange=self.exchange_name,
                pair=pr,
                side=sd,
                order_type=params["order_type"].upper(),
                status="AMBIGUOUS" if exc.ambiguous else "REJECTED",
                outcome="AMBIGUOUS" if exc.ambiguous else "REJECTED",
                client_order_id=client_order_id,
                message=str(exc),
                timestamp_ms=int(time.time() * 1000),
            )

    def get_order_status(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        pr = pair.strip().upper()
        params: Dict[str, Any] = {"pair": self._symbol(pr)}
        if order_id:
            params["order_id"] = str(order_id)
        elif client_order_id:
            params["client_order_id"] = _safe_client_id(client_order_id, 32)
        else:
            raise ValueError("order_id atau client_order_id wajib diisi.")
        ret = self._private_post("getOrder", params, retry_on_error=True)
        order = ret.get("order") or {}
        raw_status = str(order.get("status") or "").lower()
        status_map = {
            "open": "NEW",
            "filled": "FILLED",
            "cancelled": "CANCELED",
            "canceled": "CANCELED",
            "partial-filled": "PARTIALLY_FILLED",
            "partially-filled": "PARTIALLY_FILLED",
            "partially_filled": "PARTIALLY_FILLED",
            "partial": "PARTIALLY_FILLED",
        }
        base = pr.split("/", 1)[0].lower()
        order_qty = float(order.get(f"order_{base}") or order.get("order_qty") or 0.0)
        remain_qty = float(order.get(f"remain_{base}") or order.get("remain_qty") or 0.0)
        if order_qty > 0 and remain_qty >= 0:
            filled = max(0.0, order_qty - remain_qty)
        else:
            filled = float(order.get("filled") or 0.0)
        if raw_status == "filled" and filled == 0.0 and order_qty > 0:
            filled = order_qty

        norm_status = status_map.get(raw_status, "AMBIGUOUS")
        if norm_status == "NEW" and filled > 0 and order_qty > 0 and filled < order_qty:
            norm_status = "PARTIALLY_FILLED"

        return OrderExecutionResult(
            exchange=self.exchange_name,
            pair=pr,
            side=str(order.get("type") or "").upper(),
            order_type="LIMIT",
            status=norm_status,
            outcome="ACCEPTED",
            order_id=str(order.get("order_id") or order_id),
            client_order_id=str(order.get("client_order_id") or client_order_id),
            filled_qty=filled,
            avg_fill_price=float(order.get("price") or 0.0),
            fee_quote=float(order.get("fee") or 0.0),
            timestamp_ms=int(time.time() * 1000),
        )

    def fetch_trading_rules(self, pair: str) -> Any:
        from .profit_guard_executor import ExchangePrecisionSpec, ProfitGuardExecutor

        pr = pair.strip().upper()
        fallback = ProfitGuardExecutor.precision_spec_for(self.exchange_name, pr)
        target_id = self._symbol(pr).replace("_", "")
        try:
            data = self.http.request_json("GET", f"{self.PUBLIC_BASE}/pairs", retry_on_error=True)
            if not isinstance(data, list):
                return fallback
            row = next((r for r in data if isinstance(r, dict) and str(r.get("id") or "").lower() == target_id), None)
            if not row:
                return fallback
            price_prec = row.get("price_precision")
            tick = _positive_decimal_or_none(Decimal(10) ** (-int(price_prec))) if isinstance(price_prec, int) and price_prec >= 0 else None
            min_notional = _positive_decimal_or_none(row.get("trade_min_traded_currency"))
            if tick is None or min_notional is None:
                return fallback
            return ExchangePrecisionSpec(self.exchange_name, pr, tick, fallback.step_size, max(min_notional, Decimal("0.01")))
        except Exception as exc:  # noqa: BLE001
            logger.warning("Indodax fetch_trading_rules fallback (%s): %s", pr, redact_secrets(str(exc), self._secrets()))
            return fallback

    def fetch_candles(
        self,
        pair: str,
        interval: str = "15m",
        limit: int = 250,
    ) -> List[Dict[str, Any]]:
        iv_map = {
            "1m": "1",
            "5m": "5",
            "15m": "15",
            "1h": "60",
            "4h": "240",
            "1d": "1D",
        }
        iv = str(interval or "15m").strip().lower()
        tf = iv_map.get(iv, "15")
        bar_sec = _INTERVAL_TO_SECONDS.get(iv, 900)
        safe_limit = max(1, min(1000, int(limit)))
        pr = pair.strip().upper()
        sym = pr.replace("/", "")
        to_sec = int(time.time())
        from_sec = max(0, to_sec - safe_limit * bar_sec)
        url = (
            "https://indodax.com/tradingview/history_v2"
            f"?symbol={urllib_parse.quote(sym)}&tf={urllib_parse.quote(tf)}"
            f"&from={from_sec}&to={to_sec}"
        )
        try:
            data = self.http.request_json("GET", url, retry_on_error=True)
            parsed: List[Dict[str, Any]] = []
            if isinstance(data, list):
                for item in data:
                    if not isinstance(item, dict):
                        continue
                    parsed.append(
                        {
                            "timestamp_ms": item.get("time"),
                            "open": item.get("open"),
                            "high": item.get("high"),
                            "low": item.get("low"),
                            "close": item.get("close"),
                            "volume": item.get("volume", 0.0),
                        }
                    )
            elif isinstance(data, dict):
                t_arr = data.get("t") or []
                o_arr = data.get("o") or []
                h_arr = data.get("h") or []
                l_arr = data.get("l") or []
                c_arr = data.get("c") or []
                v_arr = data.get("v") or []
                count = min(len(t_arr), len(o_arr), len(h_arr), len(l_arr), len(c_arr))
                for idx in range(count):
                    parsed.append(
                        {
                            "timestamp_ms": t_arr[idx],
                            "open": o_arr[idx],
                            "high": h_arr[idx],
                            "low": l_arr[idx],
                            "close": c_arr[idx],
                            "volume": v_arr[idx] if idx < len(v_arr) else 0.0,
                        }
                    )
            return _normalize_candle_rows(parsed, safe_limit)
        except Exception as exc:  # noqa: BLE001
            logger.warning("Indodax fetch_candles gagal (%s %s): %s", pr, iv, redact_secrets(str(exc), self._secrets()))
            return []

    def cancel_order(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        pr = pair.strip().upper()
        params: Dict[str, Any] = {"pair": self._symbol(pr), "order_id": order_id}
        if client_order_id and not order_id:
            params["client_order_id"] = _safe_client_id(client_order_id, 32)
        self._private_post("cancelOrder", params, retry_on_error=False)
        return OrderExecutionResult(
            exchange=self.exchange_name,
            pair=pr,
            side="",
            order_type="LIMIT",
            status="CANCELED",
            outcome="ACCEPTED",
            order_id=order_id,
            client_order_id=client_order_id,
            timestamp_ms=int(time.time() * 1000),
        )


class BinanceAdapter(ExchangeAdapter):
    exchange_name = "BINANCE"
    BASE_URL = "https://api.binance.com"

    @staticmethod
    def _symbol(pair: str) -> str:
        return pair.strip().upper().replace("/", "")

    def _signed_request(self, method: str, path: str, params: Dict[str, Any], *, retry_on_error: bool) -> Any:
        self._require_credentials()
        qs_params = dict(params)
        qs_params["timestamp"] = str(int(time.time() * 1000))
        qs_params.setdefault("recvWindow", "5000")
        query = urllib_parse.urlencode(qs_params)
        sig = hmac.new(self._api_secret.encode("utf-8"), query.encode("utf-8"), hashlib.sha256).hexdigest()
        url = f"{self.BASE_URL}{path}?{query}&signature={sig}"
        headers = {"X-MBX-APIKEY": self._api_key}
        return self.http.request_json(
            method,
            url,
            headers=headers,
            retry_on_error=retry_on_error,
            extra_secrets=self._secrets(),
        )

    def fetch_ticker(self, pair: str) -> TickerQuote:
        sym = self._symbol(pair)
        data = self.http.request_json("GET", f"{self.BASE_URL}/api/v3/ticker/bookTicker?symbol={sym}", retry_on_error=True)
        bid = float((data or {}).get("bidPrice") or 0.0)
        ask = float((data or {}).get("askPrice") or bid)
        last = (bid + ask) / 2.0 if (bid > 0 and ask > 0) else max(bid, ask)
        return TickerQuote(
            exchange=self.exchange_name,
            pair=pair.upper(),
            last=last,
            bid=bid,
            ask=ask,
            timestamp_ms=int(time.time() * 1000),
        )

    def fetch_orderbook(self, pair: str, depth: int = 5) -> OrderBookSnapshot:
        sym = self._symbol(pair)
        lim = max(5, min(20, int(depth)))
        data = self.http.request_json("GET", f"{self.BASE_URL}/api/v3/depth?symbol={sym}&limit={lim}", retry_on_error=True)
        bids = [(float(p), float(q)) for p, q in ((data or {}).get("bids") or [])[:depth]]
        asks = [(float(p), float(q)) for p, q in ((data or {}).get("asks") or [])[:depth]]
        return OrderBookSnapshot(
            exchange=self.exchange_name,
            pair=pair.upper(),
            bids=bids,
            asks=asks,
            timestamp_ms=int(time.time() * 1000),
        )

    def fetch_balances(self) -> Dict[str, float]:
        data = self._signed_request("GET", "/api/v3/account", {}, retry_on_error=True)
        out: Dict[str, float] = {}
        for item in (data or {}).get("balances") or []:
            free = float(item.get("free") or 0.0)
            if free > 0.0:
                out[str(item.get("asset") or "").upper()] = free
        return out

    def place_spot_order(
        self,
        pair: str,
        side: str,
        order_type: str,
        quantity: float,
        price: Optional[float],
        client_order_id: str,
        post_only: bool = False,
        time_in_force: Optional[str] = None,
    ) -> OrderExecutionResult:
        rejected_res, qty_d, price_d = _preflight_spot_order(
            self.exchange_name, pair, side, order_type, quantity, price, client_order_id
        )
        if rejected_res is not None:
            return rejected_res

        pr, sd, ot = _validate_spot_order_args(pair, side, order_type, quantity, client_order_id)
        tif = (time_in_force or "GTC").strip().upper()
        base, quote = pr.split("/", 1)
        params: Dict[str, Any] = {
            "symbol": self._symbol(pr),
            "side": sd,
            "type": "LIMIT_MAKER" if (ot == "LIMIT" and post_only) else ot,
            "quantity": str(qty_d),
            "newClientOrderId": client_order_id[:36],
        }
        if ot == "LIMIT":
            if price_d is None or price_d <= Decimal("0"):
                raise ValueError("Harga LIMIT wajib > 0.")
            params["price"] = str(price_d)
            if not post_only:
                params["timeInForce"] = tif
        try:
            data = self._signed_request("POST", "/api/v3/order", params, retry_on_error=False)
            executed = float((data or {}).get("executedQty") or 0.0)
            cumm = float((data or {}).get("cummulativeQuoteQty") or 0.0)
            avg_px = (cumm / executed) if (executed > 0 and cumm > 0) else float((data or {}).get("price") or price or 0.0)

            fee_base = 0.0
            fee_quote = 0.0
            fee_asset_found = ""
            for f in (data or {}).get("fills") or []:
                comm = float(f.get("commission") or 0.0)
                asset = str(f.get("commissionAsset") or "").upper()
                if asset:
                    fee_asset_found = asset
                if asset == base.upper():
                    fee_base += comm
                elif asset == quote.upper():
                    fee_quote += comm

            return OrderExecutionResult(
                exchange=self.exchange_name,
                pair=pr,
                side=sd,
                order_type=ot,
                status=str((data or {}).get("status") or "NEW").upper(),
                outcome="ACCEPTED",
                order_id=str((data or {}).get("orderId") or ""),
                client_order_id=str((data or {}).get("clientOrderId") or client_order_id),
                filled_qty=executed,
                avg_fill_price=avg_px,
                fee_quote=fee_quote,
                fee_base=fee_base,
                fee_asset=fee_asset_found,
                timestamp_ms=int(time.time() * 1000),
            )
        except ExchangeAdapterError as exc:
            msg_l = str(exc).lower()
            # Never convert post-only reject silently to MARKET
            if post_only and ("-2010" in msg_l or "immediately match" in msg_l or "maker" in msg_l):
                return OrderExecutionResult(
                    exchange=self.exchange_name,
                    pair=pr,
                    side=sd,
                    order_type=ot,
                    status="REJECTED",
                    outcome="POST_ONLY_REJECTED",
                    client_order_id=client_order_id,
                    message=str(exc),
                    timestamp_ms=int(time.time() * 1000),
                )
            return OrderExecutionResult(
                exchange=self.exchange_name,
                pair=pr,
                side=sd,
                order_type=ot,
                status="AMBIGUOUS" if exc.ambiguous else "REJECTED",
                outcome="AMBIGUOUS" if exc.ambiguous else "REJECTED",
                client_order_id=client_order_id,
                message=str(exc),
                timestamp_ms=int(time.time() * 1000),
            )

    def get_order_status(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        pr = pair.strip().upper()
        params: Dict[str, Any] = {"symbol": self._symbol(pr)}
        if order_id:
            params["orderId"] = order_id
        elif client_order_id:
            params["origClientOrderId"] = client_order_id[:36]
        else:
            raise ValueError("order_id atau client_order_id wajib diisi.")
        data = self._signed_request("GET", "/api/v3/order", params, retry_on_error=True)
        executed = float((data or {}).get("executedQty") or 0.0)
        cumm = float((data or {}).get("cummulativeQuoteQty") or 0.0)
        avg_px = (cumm / executed) if (executed > 0 and cumm > 0) else float((data or {}).get("price") or 0.0)
        return OrderExecutionResult(
            exchange=self.exchange_name,
            pair=pr,
            side=str((data or {}).get("side") or "").upper(),
            order_type=str((data or {}).get("type") or "LIMIT").upper(),
            status=str((data or {}).get("status") or "AMBIGUOUS").upper(),
            outcome="ACCEPTED",
            order_id=str((data or {}).get("orderId") or order_id),
            client_order_id=str((data or {}).get("clientOrderId") or client_order_id),
            filled_qty=executed,
            avg_fill_price=avg_px,
            timestamp_ms=int(time.time() * 1000),
        )

    def cancel_order(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        pr = pair.strip().upper()
        params: Dict[str, Any] = {"symbol": self._symbol(pr)}
        if order_id:
            params["orderId"] = order_id
        elif client_order_id:
            params["origClientOrderId"] = client_order_id[:36]
        data = self._signed_request("DELETE", "/api/v3/order", params, retry_on_error=False)
        executed = float((data or {}).get("executedQty") or 0.0)
        cumm = float((data or {}).get("cummulativeQuoteQty") or 0.0)
        avg_px = (cumm / executed) if (executed > 0 and cumm > 0) else float((data or {}).get("price") or 0.0)
        return OrderExecutionResult(
            exchange=self.exchange_name,
            pair=pr,
            side=str((data or {}).get("side") or "").upper(),
            order_type=str((data or {}).get("type") or "LIMIT").upper(),
            status=str((data or {}).get("status") or "CANCELED").upper(),
            outcome="ACCEPTED",
            order_id=str((data or {}).get("orderId") or order_id),
            client_order_id=str((data or {}).get("clientOrderId") or client_order_id),
            filled_qty=executed,
            avg_fill_price=avg_px,
            timestamp_ms=int(time.time() * 1000),
        )

    def fetch_trading_rules(self, pair: str) -> Any:
        from .profit_guard_executor import ExchangePrecisionSpec, ProfitGuardExecutor

        pr = pair.strip().upper()
        fallback = ProfitGuardExecutor.precision_spec_for(self.exchange_name, pr)
        sym = self._symbol(pr)
        try:
            data = self.http.request_json("GET", f"{self.BASE_URL}/api/v3/exchangeInfo?symbol={sym}", retry_on_error=True)
            symbols = (data or {}).get("symbols") if isinstance(data, dict) else None
            if not isinstance(symbols, list) or not symbols:
                return fallback
            info = next((s for s in symbols if isinstance(s, dict) and str(s.get("symbol") or "").upper() == sym), symbols[0])
            filters = {str(f.get("filterType") or "").upper(): f for f in (info.get("filters") or []) if isinstance(f, dict)}
            tick = _positive_decimal_or_none((filters.get("PRICE_FILTER") or {}).get("tickSize"))
            step = _positive_decimal_or_none((filters.get("LOT_SIZE") or {}).get("stepSize"))
            notional_f = filters.get("NOTIONAL") or filters.get("MIN_NOTIONAL") or {}
            min_notional = _positive_decimal_or_none(notional_f.get("minNotional"))
            if tick is None or step is None or min_notional is None:
                return fallback
            return ExchangePrecisionSpec(self.exchange_name, pr, tick, step.normalize(), min_notional)
        except Exception as exc:  # noqa: BLE001
            logger.warning("Binance fetch_trading_rules fallback (%s): %s", pr, redact_secrets(str(exc), self._secrets()))
            return fallback

    def fetch_candles(
        self,
        pair: str,
        interval: str = "15m",
        limit: int = 250,
    ) -> List[Dict[str, Any]]:
        iv_map = {"1m": "1m", "5m": "5m", "15m": "15m", "1h": "1h", "4h": "4h", "1d": "1d"}
        iv = iv_map.get(str(interval or "15m").strip().lower(), "15m")
        safe_limit = max(1, min(1000, int(limit)))
        pr = pair.strip().upper()
        sym = self._symbol(pr)
        url = f"{self.BASE_URL}/api/v3/klines?symbol={urllib_parse.quote(sym)}&interval={urllib_parse.quote(iv)}&limit={safe_limit}"
        try:
            data = self.http.request_json("GET", url, retry_on_error=True)
            if not isinstance(data, list):
                return []
            parsed: List[Dict[str, Any]] = []
            for row in data:
                if not isinstance(row, (list, tuple)) or len(row) < 6:
                    continue
                parsed.append(
                    {
                        "timestamp_ms": row[0],
                        "open": row[1],
                        "high": row[2],
                        "low": row[3],
                        "close": row[4],
                        "volume": row[5],
                    }
                )
            return _normalize_candle_rows(parsed, safe_limit)
        except Exception as exc:  # noqa: BLE001
            logger.warning("Binance fetch_candles gagal (%s %s): %s", pr, iv, redact_secrets(str(exc), self._secrets()))
            return []


class HtxAdapter(ExchangeAdapter):
    exchange_name = "HTX"
    HOST = "api.huobi.pro"
    BASE_URL = "https://api.huobi.pro"

    def __init__(
        self,
        http_client: Optional[ExchangeHttpClient] = None,
        api_key: Optional[str] = None,
        api_secret: Optional[str] = None,
        account_id: Optional[str] = None,
    ) -> None:
        super().__init__(http_client=http_client, api_key=api_key, api_secret=api_secret)
        self._account_id = (os.environ.get("HTX_ACCOUNT_ID", "") if account_id is None else account_id).strip()

    @staticmethod
    def _symbol(pair: str) -> str:
        return pair.strip().lower().replace("/", "")

    def _signed_request(
        self,
        method: str,
        path: str,
        query_params: Optional[Dict[str, str]] = None,
        json_body: Optional[Dict[str, Any]] = None,
        *,
        retry_on_error: bool,
    ) -> Any:
        self._require_credentials()
        ts = time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime())
        auth_params = {
            "AccessKeyId": self._api_key,
            "SignatureMethod": "HmacSHA256",
            "SignatureVersion": "2",
            "Timestamp": ts,
        }
        if query_params:
            auth_params.update(query_params)
        sorted_qs = urllib_parse.urlencode(sorted(auth_params.items()))
        payload = f"{method.upper()}\n{self.HOST}\n{path}\n{sorted_qs}"
        digest = hmac.new(self._api_secret.encode("utf-8"), payload.encode("utf-8"), hashlib.sha256).digest()
        sig = base64.b64encode(digest).decode("utf-8")
        url = f"{self.BASE_URL}{path}?{sorted_qs}&Signature={urllib_parse.quote(sig, safe='')}"
        body_bytes = json.dumps(json_body).encode("utf-8") if json_body is not None else None
        headers = {"Content-Type": "application/json"} if body_bytes is not None else {}
        data = self.http.request_json(
            method,
            url,
            headers=headers,
            body=body_bytes,
            retry_on_error=retry_on_error,
            extra_secrets=self._secrets(),
        )
        if isinstance(data, dict) and data.get("status") == "error":
            err_msg = redact_secrets(str(data.get("err-msg") or data.get("err-code") or "HTX API error"), self._secrets())
            raise ExchangeAdapterError(f"HTX {path} gagal: {err_msg}", ambiguous=False)
        return (data or {}).get("data")

    def _resolve_spot_account_id(self) -> str:
        if self._account_id:
            return self._account_id
        accounts = self._signed_request("GET", "/v1/account/accounts", retry_on_error=True) or []
        for acc in accounts:
            if str(acc.get("type") or "").lower() == "spot" and str(acc.get("state") or "").lower() == "working":
                self._account_id = str(acc["id"])
                return self._account_id
        raise ExchangeAdapterError("Akun Spot HTX aktif tidak ditemukan.")

    def fetch_ticker(self, pair: str) -> TickerQuote:
        sym = self._symbol(pair)
        data = self.http.request_json("GET", f"{self.BASE_URL}/market/detail/merged?symbol={sym}", retry_on_error=True)
        tick = (data or {}).get("tick") or {}
        last = float(tick.get("close") or 0.0)
        bid = float((tick.get("bid") or [last])[0])
        ask = float((tick.get("ask") or [last])[0])
        return TickerQuote(
            exchange=self.exchange_name,
            pair=pair.upper(),
            last=last,
            bid=bid,
            ask=ask,
            timestamp_ms=int((data or {}).get("ts") or time.time() * 1000),
        )

    def fetch_orderbook(self, pair: str, depth: int = 5) -> OrderBookSnapshot:
        sym = self._symbol(pair)
        data = self.http.request_json("GET", f"{self.BASE_URL}/market/depth?symbol={sym}&type=step0", retry_on_error=True)
        tick = (data or {}).get("tick") or {}
        bids = [(float(p), float(q)) for p, q in (tick.get("bids") or [])[:depth]]
        asks = [(float(p), float(q)) for p, q in (tick.get("asks") or [])[:depth]]
        return OrderBookSnapshot(
            exchange=self.exchange_name,
            pair=pair.upper(),
            bids=bids,
            asks=asks,
            timestamp_ms=int((data or {}).get("ts") or time.time() * 1000),
        )

    def fetch_balances(self) -> Dict[str, float]:
        acc_id = self._resolve_spot_account_id()
        data = self._signed_request("GET", f"/v1/account/accounts/{acc_id}/balance", retry_on_error=True) or {}
        out: Dict[str, float] = {}
        for row in data.get("list") or []:
            if str(row.get("type") or "").lower() == "trade":
                bal = float(row.get("balance") or 0.0)
                if bal > 0.0:
                    out[str(row.get("currency") or "").upper()] = bal
        return out

    def place_spot_order(
        self,
        pair: str,
        side: str,
        order_type: str,
        quantity: float,
        price: Optional[float],
        client_order_id: str,
        post_only: bool = False,
        time_in_force: Optional[str] = None,
    ) -> OrderExecutionResult:
        rejected_res, qty_d, price_d = _preflight_spot_order(
            self.exchange_name, pair, side, order_type, quantity, price, client_order_id
        )
        if rejected_res is not None:
            return rejected_res

        pr, sd, ot = _validate_spot_order_args(pair, side, order_type, quantity, client_order_id)
        tif = (time_in_force or "").strip().upper()
        acc_id = self._resolve_spot_account_id()
        if ot == "LIMIT" and post_only:
            htx_suffix = "limit-maker"
        elif ot == "LIMIT" and tif == "IOC":
            htx_suffix = "ioc"
        else:
            htx_suffix = ot.lower()
        htx_type = f"{sd.lower()}-{htx_suffix}"
        body: Dict[str, Any] = {
            "account-id": acc_id,
            "symbol": self._symbol(pr),
            "type": htx_type,
            "amount": str(qty_d),
            "client-order-id": _safe_client_id(client_order_id, 64),
            "source": "spot-api",
        }
        if sd == "BUY" and ot == "MARKET":
            if price_d is None or price_d <= Decimal("0"):
                raise ValueError("Harga acuan wajib untuk beli pasar HTX.")
            body["amount"] = str((qty_d * price_d).quantize(Decimal("0.01"), rounding=ROUND_DOWN))
        if ot == "LIMIT":
            if price_d is None or price_d <= Decimal("0"):
                raise ValueError("Harga LIMIT wajib > 0.")
            body["price"] = str(price_d)
        try:
            order_id = str(
                self._signed_request("POST", "/v1/order/orders/place", json_body=body, retry_on_error=False) or ""
            )
            return OrderExecutionResult(
                exchange=self.exchange_name,
                pair=pr,
                side=sd,
                order_type=ot,
                status="NEW",
                outcome="ACCEPTED",
                order_id=order_id,
                client_order_id=client_order_id,
                avg_fill_price=float(price_d if price_d is not None else (price or 0.0)),
                timestamp_ms=int(time.time() * 1000),
            )
        except ExchangeAdapterError as exc:
            msg_l = str(exc).lower()
            if post_only and ("maker" in msg_l or "post" in msg_l):
                return OrderExecutionResult(
                    exchange=self.exchange_name,
                    pair=pr,
                    side=sd,
                    order_type=ot,
                    status="REJECTED",
                    outcome="POST_ONLY_REJECTED",
                    client_order_id=client_order_id,
                    message=str(exc),
                    timestamp_ms=int(time.time() * 1000),
                )
            return OrderExecutionResult(
                exchange=self.exchange_name,
                pair=pr,
                side=sd,
                order_type=ot,
                status="AMBIGUOUS" if exc.ambiguous else "REJECTED",
                outcome="AMBIGUOUS" if exc.ambiguous else "REJECTED",
                client_order_id=client_order_id,
                message=str(exc),
                timestamp_ms=int(time.time() * 1000),
            )

    def get_order_status(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        pr = pair.strip().upper()
        if order_id:
            data = self._signed_request("GET", f"/v1/order/orders/{order_id}", retry_on_error=True) or {}
        elif client_order_id:
            data = self._signed_request(
                "GET",
                "/v1/order/orders/getClientOrder",
                query_params={"clientOrderId": _safe_client_id(client_order_id, 64)},
                retry_on_error=True,
            ) or {}
        else:
            raise ValueError("order_id atau client_order_id wajib diisi.")
        state_l = str(data.get("state") or "").lower()
        status_map = {
            "submitting": "NEW",
            "submitted": "NEW",
            "partial-filled": "PARTIALLY_FILLED",
            "filled": "FILLED",
            "canceled": "CANCELED",
            "partial-canceled": "CANCELED",
        }
        filled = float(data.get("field-amount") or 0.0)
        cash = float(data.get("field-cash-amount") or 0.0)
        avg_px = (cash / filled) if (filled > 0 and cash > 0) else float(data.get("price") or 0.0)
        base, quote = pr.split("/", 1)
        fee_curr = str(data.get("fee-currency") or "").upper()
        fee_val = float(data.get("field-fees") or 0.0)
        fee_base = fee_val if fee_curr == base.upper() else 0.0
        fee_quote = fee_val if fee_curr == quote.upper() else (0.0 if fee_base > 0 else fee_val)
        return OrderExecutionResult(
            exchange=self.exchange_name,
            pair=pr,
            side=str(data.get("type") or "").split("-")[0].upper(),
            order_type="LIMIT",
            status=status_map.get(state_l, "AMBIGUOUS"),
            outcome="ACCEPTED",
            order_id=str(data.get("id") or order_id),
            client_order_id=str(data.get("client-order-id") or client_order_id),
            filled_qty=filled,
            avg_fill_price=avg_px,
            fee_quote=fee_quote,
            fee_base=fee_base,
            fee_asset=fee_curr,
            timestamp_ms=int(time.time() * 1000),
        )

    def cancel_order(self, pair: str, order_id: str = "", client_order_id: str = "") -> OrderExecutionResult:
        pr = pair.strip().upper()
        if not order_id and client_order_id:
            existing = self.get_order_status(pr, client_order_id=client_order_id)
            order_id = existing.order_id
        if not order_id:
            raise ValueError("order_id wajib diisi untuk cancel HTX.")
        self._signed_request("POST", f"/v1/order/orders/{order_id}/submitcancel", retry_on_error=False)
        return OrderExecutionResult(
            exchange=self.exchange_name,
            pair=pr,
            side="",
            order_type="LIMIT",
            status="CANCELED",
            outcome="ACCEPTED",
            order_id=order_id,
            client_order_id=client_order_id,
            timestamp_ms=int(time.time() * 1000),
        )

    def fetch_trading_rules(self, pair: str) -> Any:
        from .profit_guard_executor import ExchangePrecisionSpec, ProfitGuardExecutor

        pr = pair.strip().upper()
        fallback = ProfitGuardExecutor.precision_spec_for(self.exchange_name, pr)
        sym = self._symbol(pr)
        try:
            data = self.http.request_json("GET", f"{self.BASE_URL}/v1/common/symbols", retry_on_error=True)
            rows = (data or {}).get("data") if isinstance(data, dict) else None
            if not isinstance(rows, list):
                return fallback
            row = next((r for r in rows if isinstance(r, dict) and str(r.get("symbol") or "").lower() == sym), None)
            if not row:
                return fallback
            p_prec = row.get("price-precision")
            a_prec = row.get("amount-precision")
            if not (isinstance(p_prec, int) and p_prec >= 0 and isinstance(a_prec, int) and a_prec >= 0):
                return fallback
            tick = _positive_decimal_or_none(Decimal(10) ** (-p_prec))
            step = _positive_decimal_or_none(Decimal(10) ** (-a_prec))
            min_notional = _positive_decimal_or_none(row.get("min-order-value"))
            if tick is None or step is None or min_notional is None:
                return fallback
            return ExchangePrecisionSpec(self.exchange_name, pr, tick, step, min_notional)
        except Exception as exc:  # noqa: BLE001
            logger.warning("HTX fetch_trading_rules fallback (%s): %s", pr, redact_secrets(str(exc), self._secrets()))
            return fallback

    def fetch_candles(
        self,
        pair: str,
        interval: str = "15m",
        limit: int = 250,
    ) -> List[Dict[str, Any]]:
        period_map = {
            "1m": "1min",
            "5m": "5min",
            "15m": "15min",
            "1h": "60min",
            "4h": "4hour",
            "1d": "1day",
        }
        iv = str(interval or "15m").strip().lower()
        period = period_map.get(iv, "15min")
        safe_limit = max(1, min(2000, int(limit)))
        pr = pair.strip().upper()
        sym = self._symbol(pr)
        url = f"{self.BASE_URL}/market/history/kline?symbol={urllib_parse.quote(sym)}&period={urllib_parse.quote(period)}&size={safe_limit}"
        try:
            data = self.http.request_json("GET", url, retry_on_error=True)
            rows = (data or {}).get("data") if isinstance(data, dict) else None
            if not isinstance(rows, list):
                return []
            parsed: List[Dict[str, Any]] = []
            for item in rows:
                if not isinstance(item, dict):
                    continue
                parsed.append(
                    {
                        "timestamp_ms": item.get("id"),
                        "open": item.get("open"),
                        "high": item.get("high"),
                        "low": item.get("low"),
                        "close": item.get("close"),
                        "volume": item.get("vol", item.get("volume", 0.0)),
                    }
                )
            return _normalize_candle_rows(parsed, safe_limit)
        except Exception as exc:  # noqa: BLE001
            logger.warning("HTX fetch_candles gagal (%s %s): %s", pr, iv, redact_secrets(str(exc), self._secrets()))
            return []


def build_exchange_adapters(
    transport: Optional[HttpTransport] = None,
) -> Dict[str, ExchangeAdapter]:
    return {
        "INDODAX": IndodaxAdapter(http_client=ExchangeHttpClient("INDODAX", transport=transport)),
        "BINANCE": BinanceAdapter(http_client=ExchangeHttpClient("BINANCE", transport=transport)),
        "HTX": HtxAdapter(http_client=ExchangeHttpClient("HTX", transport=transport)),
    }


def resolve_vps_runtime_mode(
    execution_mode: str,
    target_exchange: str,
    adapters: Dict[str, ExchangeAdapter],
) -> Tuple[str, str]:
    """
    Returns honest VPS operational mode & human-readable reason:
    - "paper_full": Full 24/7 paper execution cycle active.
    - "live_full": ENABLE_LIVE_VPS_EXECUTION=true AND target exchange credentials configured.
    - "live_blocked_no_credentials": Live requested but env flag off or exchange API credentials missing.
    """
    mode = str(execution_mode or "paper").strip().lower()
    if mode != "live_spot":
        return "paper_full", "Eksekusi penuh Paper 24/7 aktif di VPS."
    ex = str(target_exchange or "INDODAX").strip().upper()
    if not is_live_vps_execution_enabled():
        return (
            "live_blocked_no_credentials",
            f"Mode live VPS diblokir (fail-closed): set {ENV_ENABLE_LIVE_VPS}=true di environment VPS untuk mengaktifkan order live {ex}.",
        )
    adapter = adapters.get(ex)
    if adapter is None or not adapter.is_configured():
        key_var, secret_var = _EXCHANGE_CREDENTIAL_ENV.get(ex, ("API_KEY", "API_SECRET"))
        return (
            "live_blocked_no_credentials",
            f"Mode live VPS diblokir (fail-closed): kredensial {ex} ({key_var}/{secret_var}) belum dikonfigurasi di VPS.",
        )
    return "live_full", f"Eksekusi penuh Live Spot VPS aktif untuk {ex} (Maker-First Gate={MAKER_FIRST_LIVE_GATE_ENABLED})."
