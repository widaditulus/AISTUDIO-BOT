"""WP-S5: shared BEP/Min-Exit/tranche fixture parity with Android."""
import json
import pathlib
import unittest
from dataclasses import replace
from decimal import Decimal

from backend.engine.profit_guard_executor import TRANCHE_WEIGHTS_DEC, ProfitGuardExecutor

FIXTURE = (
    pathlib.Path(__file__).resolve().parents[1]
    / "app"
    / "src"
    / "test"
    / "resources"
    / "bep_slippage_parity.json"
)


class BepSlippageParityTest(unittest.TestCase):
    def setUp(self) -> None:
        self.f = json.loads(FIXTURE.read_text(encoding="utf-8"))
        self.spec = ProfitGuardExecutor.cost_spec_for("INDODAX", "BTC/IDR", "PRO_IDR")

    def test_tranche_weights_match_android(self) -> None:
        self.assertEqual(
            (Decimal("0.20"), Decimal("0.20"), Decimal("0.30"), Decimal("0.30")),
            TRANCHE_WEIGHTS_DEC,
        )

    def test_exact_bep_matches_shared_fixture(self) -> None:
        bep = self.spec.exact_long_bep(Decimal(str(self.f["entryPrice"])))
        self.assertAlmostEqual(float(self.f["expectedBepExact"]), float(bep), places=2)

    def test_min_exit_without_slippage_matches_fixture(self) -> None:
        no_slip = replace(self.spec, slippage_buffer_rate=0.0)
        bep = no_slip.exact_long_bep(Decimal(str(self.f["entryPrice"])))
        self.assertAlmostEqual(
            float(self.f["expectedMinExitNoSlip"]),
            float(no_slip.min_profitable_exit_from_bep(bep)),
            places=2,
        )

    def test_min_exit_keeps_conservative_slippage_buffer(self) -> None:
        bep = self.spec.exact_long_bep(Decimal(str(self.f["entryPrice"])))
        no_slip = replace(self.spec, slippage_buffer_rate=0.0)
        self.assertGreater(
            self.spec.min_profitable_exit_from_bep(bep),
            no_slip.min_profitable_exit_from_bep(bep),
        )
        self.assertAlmostEqual(
            float(self.f["expectedMinExitWithSlip"]),
            float(self.spec.min_profitable_exit_from_bep(bep)),
            places=2,
        )


if __name__ == "__main__":
    unittest.main()
