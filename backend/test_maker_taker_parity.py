"""WP-S8b: Android/Python maker-taker parity on the shared fixture."""
import json
import pathlib
import unittest
from decimal import Decimal

from backend.engine.profit_guard_executor import (
    ProfitGuardExecutor,
    TrancheFill,
    TrancheRecoveryCycle,
)

FIXTURE = (
    pathlib.Path(__file__).resolve().parents[1]
    / "app"
    / "src"
    / "test"
    / "resources"
    / "maker_taker_parity.json"
)


class MakerTakerParityTest(unittest.TestCase):
    def setUp(self) -> None:
        self.f = json.loads(FIXTURE.read_text(encoding="utf-8"))
        self.spec = ProfitGuardExecutor.cost_spec_for("INDODAX", "BTC/IDR", "PRO_IDR")

    def test_maker_rates_are_not_taker(self) -> None:
        self.assertEqual(Decimal("0.001111"), self.spec.maker_entry_fee_dec)
        self.assertEqual(Decimal("0.001111"), self.spec.maker_exit_fee_dec)

    def test_execution_rates_select_profile(self) -> None:
        self.assertEqual(
            (Decimal("0.002111"), Decimal("0.004211")),
            self.spec.execution_rates(is_maker=False),
        )
        self.assertEqual(
            (Decimal("0.001111"), Decimal("0.003211")),
            self.spec.execution_rates(is_maker=True),
        )

    def test_exact_bep_matches_shared_fixture(self) -> None:
        entry = Decimal(str(self.f["entryPrice"]))
        self.assertAlmostEqual(
            self.f["expectedTakerBep"],
            float(self.spec.exact_long_bep_for(entry, is_maker=False)),
            places=2,
        )
        self.assertAlmostEqual(
            self.f["expectedMakerBep"],
            float(self.spec.exact_long_bep_for(entry, is_maker=True)),
            places=2,
        )

    def test_min_profitable_exit_matches_shared_fixture(self) -> None:
        entry = Decimal(str(self.f["entryPrice"]))
        taker_bep = self.spec.exact_long_bep_for(entry, is_maker=False)
        maker_bep = self.spec.exact_long_bep_for(entry, is_maker=True)
        self.assertAlmostEqual(
            self.f["expectedTakerMinExit"],
            float(self.spec.min_profitable_exit_from_bep(taker_bep)),
            places=2,
        )
        self.assertAlmostEqual(
            self.f["expectedMakerMinExit"],
            float(self.spec.min_profitable_exit_from_bep(maker_bep)),
            places=2,
        )

    def test_cycle_min_exit_is_lower_for_maker(self) -> None:
        cycle = TrancheRecoveryCycle(
            cycle_id="c1",
            exchange="INDODAX",
            pair="BTC/IDR",
            quote_currency="IDR",
            total_allocated_pair_capital=1_000_000.0,
            tranches=[
                TrancheFill(
                    tranche_number=1,
                    allocation_pct=100,
                    gross_capital_quote=Decimal("1000000"),
                    entry_fee_quote=Decimal("2111"),
                    entry_tax_quote=Decimal("0"),
                    net_capital_for_coin_quote=Decimal("997889"),
                    fill_price=Decimal("1000000"),
                    coin_qty=Decimal("0.997889"),
                    reason="test",
                    filled_at_ms=1,
                )
            ],
        )
        _, taker_bep, taker_min = ProfitGuardExecutor.compute_exact_bep_and_min_exit_decimal(
            cycle, is_maker=False
        )
        _, maker_bep, maker_min = ProfitGuardExecutor.compute_exact_bep_and_min_exit_decimal(
            cycle, is_maker=True
        )
        self.assertLess(maker_bep, taker_bep)
        self.assertLess(maker_min, taker_min)
        self.assertGreater(taker_min, taker_bep)
        self.assertGreater(maker_min, maker_bep)


if __name__ == "__main__":
    unittest.main()
