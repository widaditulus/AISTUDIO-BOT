"""WP-10e: Python side of the shared Indodax PRO fee parity fixture."""
import json
import pathlib
import unittest
from decimal import Decimal

from backend.engine.profit_guard_executor import ProfitGuardExecutor

FIXTURE = (
    pathlib.Path(__file__).resolve().parents[1]
    / "app"
    / "src"
    / "test"
    / "resources"
    / "indodax_pro_fee_parity.json"
)


class IndodaxFeeParityTest(unittest.TestCase):
    def test_python_cost_spec_matches_shared_fixture(self) -> None:
        data = json.loads(FIXTURE.read_text(encoding="utf-8"))
        ex = ProfitGuardExecutor()

        idr = ex.cost_spec_for("INDODAX", "BTC/IDR", "PRO_IDR")
        self.assertEqual(Decimal(str(data["IDR"]["takerBuyPct"])) / 100, idr.entry_total_cost_dec)
        self.assertEqual(Decimal(str(data["IDR"]["takerSellPct"])) / 100, idr.exit_total_cost_dec)
        self.assertEqual(
            Decimal(str(data["IDR"]["takerRoundTripPct"])) / 100,
            idr.entry_total_cost_dec + idr.exit_total_cost_dec,
        )

        usdt = ex.cost_spec_for("INDODAX", "BTC/USDT", "INDODAX_USDT")
        self.assertEqual(Decimal(str(data["USDT"]["takerBuyPct"])) / 100, usdt.entry_total_cost_dec)
        self.assertEqual(Decimal(str(data["USDT"]["takerSellPct"])) / 100, usdt.exit_total_cost_dec)
        self.assertEqual(
            Decimal(str(data["USDT"]["takerRoundTripPct"])) / 100,
            usdt.entry_total_cost_dec + usdt.exit_total_cost_dec,
        )


if __name__ == "__main__":
    unittest.main()
