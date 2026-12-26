"""
PostgreSQL (Neon) atomic JSONB state persistence helper with local-fallback support,
LoadResult error distinction, leader lease with fencing token, and structured tables.

Design & Security Rules:
- Reads `DATABASE_URL` from the environment (unless overridden cleanly for tests).
- When `DATABASE_URL` is empty/unset, `is_enabled` is False and all methods are safe
  no-ops so local development and tests continue using local SQLite storage.
- Never prints or logs `DATABASE_URL` or database passwords.
- Uses canonical SHA-256 diffing (ignoring volatile `heartbeat_ms`) so idle 15-second
  background ticks do NOT incur unnecessary database writes on Neon free tier.
"""

from __future__ import annotations

import copy
from dataclasses import dataclass
import hashlib
import importlib
import json
import logging
import os
import threading
import time
from typing import Any, Dict, List, Optional, Tuple
from urllib import parse as urllib_parse

from .exchange_adapters import redact_secrets

try:
    import psycopg  # type: ignore[import-not-found]
except ImportError:  # pragma: no cover - optional in local/test envs without psycopg installed
    psycopg = None

logger = logging.getLogger(__name__)

DEFAULT_STATE_KEY = "vps_runtime_state"


def resolve_state_key_for_mode(execution_mode: str) -> str:
    """Returns isolated PostgreSQL state_key namespace for paper vs live_spot."""
    norm = str(execution_mode or "paper").strip().lower()
    if norm in ("live_spot", "live_spot_trade_only", "live"):
        return f"{DEFAULT_STATE_KEY}:live_spot"
    return f"{DEFAULT_STATE_KEY}:paper"


def _is_payload_allowed_for_state_key(state_key: str, payload: Dict[str, Any]) -> bool:
    """Prevents cross-mode state overwrites when store uses a mode-scoped key."""
    key = str(state_key or "").strip().lower()
    if key.endswith(":paper"):
        expected = "paper"
    elif key.endswith(":live_spot"):
        expected = "live_spot"
    else:
        return True
    raw_mode = str(payload.get("execution_mode") or expected).strip().lower()
    actual = "live_spot" if raw_mode in ("live_spot", "live_spot_trade_only", "live") else "paper"
    return actual == expected

_CREATE_TABLE_SQL = """
CREATE TABLE IF NOT EXISTS bot_state_store (
    key TEXT PRIMARY KEY,
    payload JSONB NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
"""

_CREATE_LEASE_TABLE_SQL = """
CREATE TABLE IF NOT EXISTS leader_lease (
    lease_key TEXT PRIMARY KEY,
    owner_id TEXT NOT NULL,
    fencing_token BIGINT NOT NULL DEFAULT 1,
    expires_at TIMESTAMPTZ NOT NULL
);
"""

_ACQUIRE_LEASE_SQL = """
INSERT INTO leader_lease (lease_key, owner_id, fencing_token, expires_at)
VALUES (%s, %s, 1, NOW() + INTERVAL '30 seconds')
ON CONFLICT (lease_key) DO UPDATE SET
    fencing_token = CASE
        WHEN leader_lease.expires_at < NOW() OR leader_lease.owner_id = EXCLUDED.owner_id THEN leader_lease.fencing_token + 1
        ELSE leader_lease.fencing_token
    END,
    owner_id = CASE
        WHEN leader_lease.expires_at < NOW() OR leader_lease.owner_id = EXCLUDED.owner_id THEN EXCLUDED.owner_id
        ELSE leader_lease.owner_id
    END,
    expires_at = CASE
        WHEN leader_lease.expires_at < NOW() OR leader_lease.owner_id = EXCLUDED.owner_id THEN NOW() + INTERVAL '30 seconds'
        ELSE leader_lease.expires_at
    END
RETURNING fencing_token, owner_id;
"""

_CREATE_STRUCTURED_TABLES_SQL = """
CREATE TABLE IF NOT EXISTS orders (
    client_order_id TEXT PRIMARY KEY,
    exchange_order_id TEXT NOT NULL DEFAULT '',
    cycle_id TEXT NOT NULL,
    tranche_index INTEGER NOT NULL DEFAULT 1,
    pair TEXT NOT NULL,
    side TEXT NOT NULL,
    order_type TEXT NOT NULL,
    status TEXT NOT NULL,
    requested_qty REAL NOT NULL DEFAULT 0.0,
    filled_qty REAL NOT NULL DEFAULT 0.0,
    avg_fill_price REAL NOT NULL DEFAULT 0.0,
    fee_amount REAL NOT NULL DEFAULT 0.0,
    fee_asset TEXT NOT NULL DEFAULT '',
    fencing_token BIGINT NOT NULL DEFAULT 0,
    raw_status TEXT NOT NULL DEFAULT '',
    attempt INTEGER NOT NULL DEFAULT 1,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS positions (
    cycle_id TEXT PRIMARY KEY,
    exchange TEXT NOT NULL,
    pair TEXT NOT NULL,
    status TEXT NOT NULL,
    total_coin_qty REAL NOT NULL DEFAULT 0.0,
    avg_entry_price REAL NOT NULL DEFAULT 0.0,
    net_bep_price REAL NOT NULL DEFAULT 0.0,
    version INTEGER NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS fills (
    exchange_trade_id TEXT PRIMARY KEY,
    client_order_id TEXT NOT NULL,
    qty REAL NOT NULL,
    price REAL NOT NULL,
    fee REAL NOT NULL,
    fee_asset TEXT NOT NULL,
    executed_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE TABLE IF NOT EXISTS bot_state (
    state_key TEXT PRIMARY KEY DEFAULT 'global',
    payload JSONB NOT NULL,
    version INTEGER NOT NULL DEFAULT 1,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);
"""

_SELECT_STATE_SQL = "SELECT payload FROM bot_state_store WHERE key = %s;"

_UPSERT_STATE_SQL = """
INSERT INTO bot_state_store (key, payload, updated_at)
VALUES (%s, %s::jsonb, NOW())
ON CONFLICT (key) DO UPDATE SET
    payload = EXCLUDED.payload,
    updated_at = NOW();
"""


@dataclass
class LoadResult:
    status: str  # "OK" | "NOT_FOUND" | "ERROR"
    payload: Optional[Dict[str, Any]] = None
    error: Optional[str] = None


def get_database_url() -> str:
    return os.getenv("DATABASE_URL", "").strip()


def _resolve_psycopg() -> Any:
    if psycopg is not None:
        return psycopg
    return importlib.import_module("psycopg")


def _extract_db_secrets(database_url: str) -> list[str]:
    secrets: list[str] = []
    clean = (database_url or "").strip()
    if not clean:
        return secrets
    secrets.append(clean)
    try:
        parsed = urllib_parse.urlsplit(clean)
        if parsed.password:
            secrets.append(parsed.password)
    except Exception:  # noqa: BLE001
        pass
    return secrets


def redact_database_error(exc_or_text: Any, database_url: str = "") -> str:
    return redact_secrets(str(exc_or_text), extra_secrets=_extract_db_secrets(database_url))


def canonicalize_state_payload(payload: Dict[str, Any]) -> Dict[str, Any]:
    """
    Produces a deterministic copy of runtime state suitable for both JSONB storage
    and diff comparison. Volatile per-tick `heartbeat_ms` is excluded so idle ticks
    do not trigger unnecessary writes.
    """
    clean = copy.deepcopy(payload)
    market_ctx = clean.get("last_market_context")
    if isinstance(market_ctx, dict) and "heartbeat_ms" in market_ctx:
        market_ctx.pop("heartbeat_ms", None)
    return clean


def compute_state_digest(payload: Dict[str, Any]) -> str:
    canonical = canonicalize_state_payload(payload)
    serialized = json.dumps(canonical, sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    return hashlib.sha256(serialized.encode("utf-8")).hexdigest()


class PostgresStateStore:
    """
    Thread-safe PostgreSQL JSONB persistence wrapper for QuantPulse VPS runtime state.
    Falls back silently to no-op mode when `DATABASE_URL` is empty/unset.
    """

    def __init__(
        self,
        database_url: Optional[str] = None,
        state_key: str = DEFAULT_STATE_KEY,
        connect_timeout: int = 10,
    ) -> None:
        self._database_url = (get_database_url() if database_url is None else str(database_url)).strip()
        self.state_key = (state_key or DEFAULT_STATE_KEY).strip() or DEFAULT_STATE_KEY
        self.connect_timeout = max(1, int(connect_timeout))
        self._state_lock = threading.Lock()
        self._io_lock = threading.Lock()
        self._schema_initialized = False
        self._last_saved_digest: Optional[str] = None
        self._last_seq_written: int = -1
        self._write_blocked_due_to_error = False
        self._read_error_pending = False

    @property
    def is_write_blocked(self) -> bool:
        return bool(self._write_blocked_due_to_error or self._read_error_pending)

    @property
    def is_enabled(self) -> bool:
        return bool(self._database_url)

    def _connect(self) -> Any:
        pg = _resolve_psycopg()
        return pg.connect(self._database_url, connect_timeout=self.connect_timeout)

    def _ensure_schema_on_conn(self, conn: Any) -> None:
        if self._schema_initialized:
            return
        with conn.cursor() as cur:
            cur.execute(_CREATE_TABLE_SQL)
            cur.execute(_CREATE_LEASE_TABLE_SQL)
            cur.execute(_CREATE_STRUCTURED_TABLES_SQL)
            cur.execute("CREATE TABLE IF NOT EXISTS bot_control (control_key TEXT PRIMARY KEY, stop_requested BOOLEAN NOT NULL);")
        self._schema_initialized = True

    def ensure_schema(self) -> bool:
        if not self.is_enabled:
            return False
        with self._io_lock:
            try:
                with self._connect() as conn:
                    self._ensure_schema_on_conn(conn)
                    conn.commit()
                self._write_blocked_due_to_error = False
                return True
            except Exception as exc:  # noqa: BLE001
                logger.warning(
                    "PostgreSQL ensure_schema failed: %s",
                    redact_database_error(f"{type(exc).__name__}: {exc}", self._database_url),
                )
                return False

    def load_state_result(self, max_retries: int = 3, base_delay: float = 0.5) -> LoadResult:
        """
        Loads persisted runtime state with retry backoff and explicit error distinction.
        Distinguishes between NOT_FOUND, OK, and ERROR (e.g. connection timeout/failure).
        """
        if not self.is_enabled:
            return LoadResult(status="NOT_FOUND", payload=None)

        delay = base_delay
        last_err = ""
        for attempt in range(max(1, max_retries)):
            with self._io_lock:
                try:
                    with self._connect() as conn:
                        self._ensure_schema_on_conn(conn)
                        with conn.cursor() as cur:
                            cur.execute(_SELECT_STATE_SQL, (self.state_key,))
                            row = cur.fetchone()
                        conn.commit()
                    with self._state_lock:
                        self._write_blocked_due_to_error = False
                        self._read_error_pending = False
                    if not row:
                        return LoadResult(status="NOT_FOUND", payload=None)
                    raw_payload = row[0] if isinstance(row, (tuple, list)) else row.get("payload") if isinstance(row, dict) else row
                    parsed = json.loads(raw_payload) if isinstance(raw_payload, str) else (copy.deepcopy(raw_payload) if isinstance(raw_payload, dict) else None)
                    if not isinstance(parsed, dict):
                        return LoadResult(status="ERROR", error="Invalid JSON payload structure")
                    with self._state_lock:
                        self._last_saved_digest = compute_state_digest(parsed)
                    return LoadResult(status="OK", payload=parsed)
                except Exception as exc:  # noqa: BLE001
                    last_err = redact_database_error(f"{type(exc).__name__}: {exc}", self._database_url)
                    logger.warning("PostgreSQL load_state_result attempt %d/%d failed: %s", attempt + 1, max_retries, last_err)
            time.sleep(delay)
            delay *= 2.0

        with self._state_lock:
            self._write_blocked_due_to_error = True
            self._read_error_pending = True
        return LoadResult(status="ERROR", error=last_err or "Unknown connection failure")

    def load_state(self) -> Optional[Dict[str, Any]]:
        res = self.load_state_result()
        if res.status == "OK":
            return res.payload
        return None

    def set_stop_flag(self, value: bool) -> bool:
        """Stop darurat: sengaja TANPA fencing agar instance mana pun bisa menghentikan bot."""
        if not self.is_enabled:
            return True
        with self._io_lock:
            try:
                with self._connect() as conn:
                    self._ensure_schema_on_conn(conn)
                    with conn.cursor() as cur:
                        cur.execute(
                            "INSERT INTO bot_control (control_key, stop_requested) VALUES (%s, %s) "
                            "ON CONFLICT (control_key) DO UPDATE SET stop_requested = EXCLUDED.stop_requested;",
                            (self.state_key, bool(value)),
                        )
                    conn.commit()
                return True
            except Exception as exc:  # noqa: BLE001
                logger.warning("set_stop_flag failed: %s", redact_database_error(exc, self._database_url))
                return False

    def get_stop_flag(self) -> Optional[bool]:
        """True/False, atau None bila tidak bisa dibaca (pemanggil wajib fail-closed)."""
        if not self.is_enabled:
            return False
        with self._io_lock:
            try:
                with self._connect() as conn:
                    self._ensure_schema_on_conn(conn)
                    with conn.cursor() as cur:
                        cur.execute("SELECT stop_requested FROM bot_control WHERE control_key = %s;", (self.state_key,))
                        row = cur.fetchone()
                return bool(row) and isinstance(row, (tuple, list)) and row[0] is True
            except Exception as exc:  # noqa: BLE001
                logger.warning("get_stop_flag failed: %s", redact_database_error(exc, self._database_url))
                return None

    def acquire_leader_lease(self, lease_key: str, owner_id: str) -> Tuple[bool, int]:
        if not self.is_enabled:
            return True, 1
        with self._io_lock:
            try:
                with self._connect() as conn:
                    self._ensure_schema_on_conn(conn)
                    with conn.cursor() as cur:
                        cur.execute(_ACQUIRE_LEASE_SQL, (lease_key, owner_id))
                        row = cur.fetchone()
                    conn.commit()
                if row:
                    if isinstance(row, (tuple, list)):
                        tok = int(row[0])
                        returned_owner = str(row[1]) if len(row) > 1 else owner_id
                    else:
                        tok = int(row.get("fencing_token", 1))
                        returned_owner = str(row.get("owner_id", owner_id))
                    return (returned_owner == owner_id), tok
                return False, 0
            except Exception as exc:  # noqa: BLE001
                logger.warning("Acquire leader lease failed: %s", redact_database_error(exc, self._database_url))
                return False, 0

    def save_state_with_fencing_token(
        self,
        payload: Dict[str, Any],
        lease_key: str,
        owner_id: str,
        fencing_token: int,
        seq: Optional[int] = None,
    ) -> bool:
        """
        Atomically persists `payload` only if `(owner_id, fencing_token)` currently owns
        a non-expired `leader_lease` row. Fails closed on mismatch, expiry, or DB error.
        """
        if not self.is_enabled:
            return False
        if not lease_key or not owner_id or int(fencing_token) <= 0:
            return False
        if not _is_payload_allowed_for_state_key(self.state_key, payload):
            logger.warning(
                "Rejected cross-mode fenced state write for key=%s (payload mode=%s).",
                self.state_key,
                payload.get("execution_mode"),
            )
            return False

        with self._state_lock:
            if self._read_error_pending:
                return False

        canonical = canonicalize_state_payload(payload)
        digest = compute_state_digest(canonical)
        serialized_json = json.dumps(canonical, sort_keys=True, ensure_ascii=False)

        with self._io_lock:
            try:
                with self._connect() as conn:
                    self._ensure_schema_on_conn(conn)
                    with conn.cursor() as cur:
                        cur.execute(
                            "SELECT owner_id, fencing_token, (expires_at < NOW()) AS expired "
                            "FROM leader_lease WHERE lease_key = %s FOR UPDATE;",
                            (lease_key,),
                        )
                        lease_row = cur.fetchone()
                        if not lease_row:
                            conn.rollback() if hasattr(conn, "rollback") else None
                            return False
                        if isinstance(lease_row, (tuple, list)):
                            cur_owner = str(lease_row[0])
                            cur_tok = int(lease_row[1])
                            is_expired = bool(lease_row[2]) if len(lease_row) > 2 else False
                        else:
                            cur_owner = str(lease_row.get("owner_id", ""))
                            cur_tok = int(lease_row.get("fencing_token", 0))
                            is_expired = bool(lease_row.get("expired", False))
                        if is_expired or cur_owner != owner_id or int(fencing_token) != cur_tok:
                            logger.warning(
                                "Rejected fenced state write for lease=%s: stale/invalid owner or token.",
                                lease_key,
                            )
                            return False
                        cur.execute(_UPSERT_STATE_SQL, (self.state_key, serialized_json))
                    conn.commit()
                with self._state_lock:
                    self._write_blocked_due_to_error = False
                    self._last_saved_digest = digest
                    if seq is not None and seq > self._last_seq_written:
                        self._last_seq_written = seq
                return True
            except Exception as exc:  # noqa: BLE001
                logger.warning(
                    "PostgreSQL save_state_with_fencing_token failed: %s",
                    redact_database_error(f"{type(exc).__name__}: {exc}", self._database_url),
                )
                with self._state_lock:
                    self._write_blocked_due_to_error = True
                return False

    def mark_synced(self, payload: Dict[str, Any], seq: Optional[int] = None) -> None:
        digest = compute_state_digest(payload)
        with self._state_lock:
            self._last_saved_digest = digest
            if seq is not None and seq > self._last_seq_written:
                self._last_seq_written = seq

    def save_state_if_changed(self, payload: Dict[str, Any], seq: Optional[int] = None) -> bool:
        """
        Persists `payload` atomically if and only if its canonical state digest changed.
        Refuses writes if read state machine is blocked due to connection errors.
        """
        if not self.is_enabled:
            return False
        if not _is_payload_allowed_for_state_key(self.state_key, payload):
            logger.warning(
                "Rejected cross-mode state write for key=%s (payload mode=%s).",
                self.state_key,
                payload.get("execution_mode"),
            )
            return False

        with self._state_lock:
            if self._read_error_pending:
                return False

        canonical = canonicalize_state_payload(payload)
        digest = compute_state_digest(canonical)

        with self._state_lock:
            if not self._write_blocked_due_to_error:
                if seq is not None and seq < self._last_seq_written:
                    return False
                if self._last_saved_digest == digest:
                    return False

        serialized_json = json.dumps(canonical, sort_keys=True, ensure_ascii=False)

        with self._io_lock:
            with self._state_lock:
                if self._read_error_pending:
                    return False
                if not self._write_blocked_due_to_error:
                    if seq is not None and seq < self._last_seq_written:
                        return False
                    if self._last_saved_digest == digest:
                        return False

            try:
                with self._connect() as conn:
                    self._ensure_schema_on_conn(conn)
                    with conn.cursor() as cur:
                        cur.execute(_UPSERT_STATE_SQL, (self.state_key, serialized_json))
                    conn.commit()
                with self._state_lock:
                    self._write_blocked_due_to_error = False
                    self._last_saved_digest = digest
                    if seq is not None and seq > self._last_seq_written:
                        self._last_seq_written = seq
                return True
            except Exception as exc:  # noqa: BLE001
                logger.warning(
                    "PostgreSQL save_state_if_changed failed: %s",
                    redact_database_error(f"{type(exc).__name__}: {exc}", self._database_url),
                )
                with self._state_lock:
                    self._write_blocked_due_to_error = True
                return False
