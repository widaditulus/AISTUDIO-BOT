"""
PostgreSQL (Neon) atomic JSONB state persistence helper with local-fallback support.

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
import hashlib
import importlib
import json
import logging
import os
import threading
from typing import Any, Dict, Optional
from urllib import parse as urllib_parse

from .exchange_adapters import redact_secrets

try:
    import psycopg  # type: ignore[import-not-found]
except ImportError:  # pragma: no cover - optional in local/test envs without psycopg installed
    psycopg = None

logger = logging.getLogger(__name__)

DEFAULT_STATE_KEY = "vps_runtime_state"

_CREATE_TABLE_SQL = """
CREATE TABLE IF NOT EXISTS bot_state_store (
    key TEXT PRIMARY KEY,
    payload JSONB NOT NULL,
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
        self._schema_initialized = True

    def ensure_schema(self) -> bool:
        if not self.is_enabled:
            return False
        with self._io_lock:
            try:
                with self._connect() as conn:
                    self._ensure_schema_on_conn(conn)
                    conn.commit()
                return True
            except Exception as exc:  # noqa: BLE001
                logger.warning(
                    "PostgreSQL ensure_schema failed; continuing with local fallback: %s",
                    redact_database_error(f"{type(exc).__name__}: {exc}", self._database_url),
                )
                return False

    def load_state(self) -> Optional[Dict[str, Any]]:
        """
        Ensures table exists and loads the persisted runtime snapshot if present.
        Returns None if DATABASE_URL is unset, row is absent, or DB is temporarily unreachable.
        """
        if not self.is_enabled:
            return None
        with self._io_lock:
            try:
                with self._connect() as conn:
                    self._ensure_schema_on_conn(conn)
                    with conn.cursor() as cur:
                        cur.execute(_SELECT_STATE_SQL, (self.state_key,))
                        row = cur.fetchone()
                    conn.commit()
                if not row:
                    return None
                raw_payload = row[0] if isinstance(row, (tuple, list)) else row.get("payload") if isinstance(row, dict) else row
                if isinstance(raw_payload, str):
                    parsed = json.loads(raw_payload)
                elif isinstance(raw_payload, dict):
                    parsed = copy.deepcopy(raw_payload)
                else:
                    return None
                if not isinstance(parsed, dict):
                    return None
                with self._state_lock:
                    self._last_saved_digest = compute_state_digest(parsed)
                return parsed
            except Exception as exc:  # noqa: BLE001
                logger.warning(
                    "PostgreSQL load_state failed; falling back to local SQLite state: %s",
                    redact_database_error(f"{type(exc).__name__}: {exc}", self._database_url),
                )
                return None

    def mark_synced(self, payload: Dict[str, Any], seq: Optional[int] = None) -> None:
        digest = compute_state_digest(payload)
        with self._state_lock:
            self._last_saved_digest = digest
            if seq is not None and seq > self._last_seq_written:
                self._last_seq_written = seq

    def save_state_if_changed(self, payload: Dict[str, Any], seq: Optional[int] = None) -> bool:
        """
        Persists `payload` atomically if and only if its canonical state digest changed.
        Returns True if a DB write occurred, False if skipped (disabled, unchanged, stale, or failed).
        """
        if not self.is_enabled:
            return False

        canonical = canonicalize_state_payload(payload)
        digest = compute_state_digest(canonical)

        with self._state_lock:
            if seq is not None and seq < self._last_seq_written:
                return False
            if self._last_saved_digest == digest:
                return False

        serialized_json = json.dumps(canonical, sort_keys=True, ensure_ascii=False)

        with self._io_lock:
            with self._state_lock:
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
                    self._last_saved_digest = digest
                    if seq is not None and seq > self._last_seq_written:
                        self._last_seq_written = seq
                return True
            except Exception as exc:  # noqa: BLE001
                logger.warning(
                    "PostgreSQL save_state_if_changed failed; local state preserved: %s",
                    redact_database_error(f"{type(exc).__name__}: {exc}", self._database_url),
                )
                return False
