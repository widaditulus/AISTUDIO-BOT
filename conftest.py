"""Root pytest config: tests must never open the tracked production DB files."""
import os
import tempfile

_TEST_DB_DIR = tempfile.mkdtemp(prefix="quantpulse_pytest_")
os.environ.setdefault("QUANTUM_RUNTIME_DB_PATH", os.path.join(_TEST_DB_DIR, "runtime_state.db"))
os.environ.setdefault("QUANTUM_SIGNALS_DB_PATH", os.path.join(_TEST_DB_DIR, "signals.db"))
