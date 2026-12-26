"""
Unit tests for TAHAP 2 — Kebenaran Pembukuan & Format API Bursa.
Covers:
1. Net fill accounting, fee deduction (base vs. quote), and NO_LOSS_SELL floor basis.
2. Order precision quantization (ROUND_DOWN / floor) and fail-closed min_notional checks.
3. Response normalization for INDODAX, BINANCE, and HTX (order_id string, PARTIALLY_FILLED, fees, ambiguous error handling).
"""

import json
import unittest
from decimal import Decimal
from typing import Any, Dict, Optional, Tuple

from backend.engine.exchange_adapters import (
    BinanceAdapter,
    ExchangeAdapterError,
    ExchangeHttpClient,
    HtxAdapter,
    IndodaxAdapter,
    OrderExecutionResult,
)
from backend.engine.profit_guard_executor import (
    ProfitGuardExecutor,
    SellGateStatus,
    TrancheFill,
    TrancheRecoveryCycle,
)


class MockTransport:
    """Mock HTTP transport for testing exchange API requests and responses."""

    def __init__(self, handler=None) -> None:
        self.handler = handler
        self.calls = []

    def __call__(
        self,
        method: str,
        url: str,
        headers: Dict[str, str],
        body: Optional[bytes],
        timeout_sec: float,
    ) -> Tuple[int, str]:
        self.calls.append({
            "method": method,
            "url": url,
            "headers": headers,
            "body": body,
            "timeout_sec": timeout_sec,
        })
        if self.handler:
            return self.handler(method, url, headers, body, timeout_sec)
        return 200, "{}"


class TestTahap2AccountingAndApi(unittest.TestCase):
    def setUp(self) -> None:
        self.profit_guard = ProfitGuardExecutor()

    # =========================================================================
    # 1. PEMBUKUAN BIAYA & NET FILL (ID 2.1)
    # =========================================================================

    def test_order_execution_result_fee_fields_and_effective_qty(self) -> None:
        """Verify OrderExecutionResult includes fee_base, fee_asset, and effective_qty calculation."""
        # When buying BTC, fee deducted in BTC (base asset)
        res_base_fee = OrderExecutionResult(
            exchange="BINANCE",
            pair="BTC/USDT",
            side="BUY",
            order_type="LIMIT",
            status="FILLED",
            outcome="ACCEPTED",
            order_id="12345",
            client_order_id="cid-1",
            filled_qty=0.010,
            avg_fill_price=50000.0,
            fee_quote=0.0,
            fee_base=0.00001,
            fee_asset="BTC",
        )
        self.assertEqual(res_base_fee.fee_base, 0.00001)
        self.assertEqual(res_base_fee.fee_asset, "BTC")
        self.assertAlmostEqual(res_base_fee.effective_qty, 0.00999, places=8)

        # When buying BTC, fee deducted in USDT (quote asset)
        res_quote_fee = OrderExecutionResult(
            exchange="BINANCE",
            pair="BTC/USDT",
            side="BUY",
            order_type="LIMIT",
            status="FILLED",
            outcome="ACCEPTED",
            order_id="12346",
            client_order_id="cid-2",
            filled_qty=0.010,
            avg_fill_price=50000.0,
            fee_quote=0.5,
            fee_base=0.0,
            fee_asset="USDT",
        )
        self.assertEqual(res_quote_fee.fee_quote, 0.5)
        self.assertEqual(res_quote_fee.effective_qty, 0.010)

        # In to_dict(): fee_base and fee_asset must be preserved
        d = res_base_fee.to_dict()
        self.assertIn("fee_base", d)
        self.assertIn("fee_asset", d)
        self.assertEqual(d["fee_base"], 0.00001)
        self.assertEqual(d["fee_asset"], "BTC")

    def test_net_fill_accounting_base_fee_deduction_and_no_loss_floor(self) -> None:
        """
        Verify that when exchange charges fee in the base asset (e.g. BTC):
        1. Effective coin qty is gross_qty - fee_base.
        2. Average entry price reflects the higher effective cost basis per net coin.
        3. NO_LOSS_SELL +0.80% target floor is calculated against net coin quantity so profit is not eroded.
        """
        # User invests 100 USDT into BTC at price 50,000 USDT.
        # Gross coin = 0.002 BTC.
        # Exchange charges 0.1% fee in BTC = 0.000002 BTC.
        # Net coin acquired = 0.001998 BTC.
        cycle = self.profit_guard.create_cycle_with_tranche1(
            cycle_id="cyc-test-base-fee",
            exchange="BINANCE",
            pair="BTC/USDT",
            total_allocated_pair_capital=100.0,
            fill_price=50000.0,
            actual_coin_qty=Decimal("0.00200000"),
            actual_fee_base=Decimal("0.00000200"),
            actual_fee_quote=Decimal("0.0"),
        )
        # Verify net coin quantity in cycle matches 0.001998 BTC
        self.assertEqual(cycle.total_coin_qty_dec, Decimal("0.00199800"))
        # Total invested is 20 USDT (Tranche 1 = 20%)
        self.assertGreater(cycle.total_gross_capital_dec, Decimal("0"))

        # Compute BEP and min profitable exit
        avg_entry, net_bep, min_exit = self.profit_guard.compute_exact_bep_and_min_exit_decimal(cycle)
        # Average entry price per net coin should be >= 50,000 / (1 - 0.001) = ~50,050.05
        self.assertGreater(avg_entry, Decimal("50000.0"))

        # Evaluate sell gate at min_exit price
        gate_at_min_exit = self.profit_guard.evaluate_sell_gate(
            cycle,
            best_bid_price=float(min_exit),
            trigger_reason="TEST_MIN_EXIT",
        )
        self.assertTrue(gate_at_min_exit.allowed)
        self.assertEqual(gate_at_min_exit.status, SellGateStatus.SELL_APPROVED_PROFIT_LOCKED)
        self.assertGreater(gate_at_min_exit.projected_net_pnl_quote, 0.0)
        # Net profit % must meet or exceed +0.80% net floor
        self.assertGreaterEqual(gate_at_min_exit.projected_net_pnl_pct, 0.80)

        # Selling below BEP must be strictly blocked
        gate_below_bep = self.profit_guard.evaluate_sell_gate(
            cycle,
            best_bid_price=float(net_bep * Decimal("0.99")),
            trigger_reason="TEST_BELOW_BEP",
        )
        self.assertFalse(gate_below_bep.allowed)
        self.assertEqual(gate_below_bep.status, SellGateStatus.SELL_BLOCKED_BELOW_NET_BEP)

    def test_net_fill_accounting_quote_fee_deduction(self) -> None:
        """
        Verify that when exchange charges fee in quote asset (e.g. USDT/IDR):
        1. Coin quantity is gross_qty.
        2. Total invested capital includes the quote fee, shifting BEP upward accordingly.
        """
        cycle = self.profit_guard.create_cycle_with_tranche1(
            cycle_id="cyc-test-quote-fee",
            exchange="INDODAX",
            pair="BTC/IDR",
            total_allocated_pair_capital=3_000_000.0,
            fill_price=1_000_000_000.0,
            indodax_fee_mode="STANDARD_PPN_PPH",
        )
        avg_entry, net_bep, min_exit = self.profit_guard.compute_exact_bep_and_min_exit_decimal(cycle)
        # Net BEP must strictly exceed entry price to cover entry tax/fees and exit tax/fees
        self.assertGreater(net_bep, avg_entry)
        self.assertGreater(min_exit, net_bep)

    # =========================================================================
    # 2. PRESISI HARGA & UKURAN ORDER (ID 2.2)
    # =========================================================================

    def test_precision_quantization_truncation_down(self) -> None:
        """Quantity must be strictly truncated down (ROUND_DOWN / floor), never rounded up."""
        binance_prec = self.profit_guard.precision_spec_for("BINANCE", "BTC/USDT")
        # Step size for BTC is 0.000001
        self.assertEqual(binance_prec.step_size, Decimal("0.000001"))
        raw_qty = Decimal("0.001999999")
        quantized = binance_prec.quantize_qty_down(raw_qty)
        self.assertEqual(quantized, Decimal("0.001999"))
        self.assertLess(quantized, raw_qty)

        # HTX ALT/USDT with step 0.001
        htx_prec = self.profit_guard.precision_spec_for("HTX", "XRP/USDT")
        self.assertEqual(htx_prec.step_size, Decimal("0.001"))
        raw_xrp = Decimal("123.456789")
        quantized_xrp = htx_prec.quantize_qty_down(raw_xrp)
        self.assertEqual(quantized_xrp, Decimal("123.456"))

        # INDODAX BTC/IDR step size
        indodax_prec = self.profit_guard.precision_spec_for("INDODAX", "BTC/IDR")
        self.assertEqual(indodax_prec.step_size, Decimal("0.00000001"))

    def test_adapter_preflight_rejection_below_min_notional_fail_closed(self) -> None:
        """
        Adapters must reject orders with notional below min_notional fail-closed
        before sending any HTTP request.
        """
        mock_transport = MockTransport()
        client = ExchangeHttpClient("BINANCE", transport=mock_transport)
        adapter = BinanceAdapter(http_client=client, api_key="k", api_secret="s")

        # Binance min_notional is 5 USDT. An order of 0.00005 BTC @ 50,000 USDT = 2.5 USDT.
        res = adapter.place_spot_order(
            pair="BTC/USDT",
            side="BUY",
            order_type="LIMIT",
            quantity=0.00005,
            price=50000.0,
            client_order_id="cid-below-min-notional",
        )
        self.assertEqual(res.status, "REJECTED")
        self.assertEqual(res.outcome, "REJECTED")
        self.assertIn("min_notional", res.message.lower())
        # Transport must NOT have been called
        self.assertEqual(len(mock_transport.calls), 0)

    def test_adapter_preflight_rejection_zero_or_negative_quantity(self) -> None:
        """Adapters must reject quantity <= 0 or truncating to 0 before HTTP transport."""
        mock_transport = MockTransport()
        client = ExchangeHttpClient("INDODAX", transport=mock_transport)
        adapter = IndodaxAdapter(http_client=client, api_key="k", api_secret="s")

        with self.assertRaises(ValueError):
            adapter.place_spot_order(
                pair="BTC/IDR",
                side="BUY",
                order_type="LIMIT",
                quantity=0.0,
                price=1000000000.0,
                client_order_id="cid-zero-qty",
            )
        self.assertEqual(len(mock_transport.calls), 0)

    # =========================================================================
    # 3. NORMALISASI RESPONS & PENANGANAN ANOMALI BURSA (ID 2.3)
    # =========================================================================

    def test_indodax_response_normalization_order_id_and_partial_fill(self) -> None:
        """
        Indodax adapter must:
        - Normalize integer order_id to string.
        - Normalize partial fills and calculate filled_qty accurately.
        """
        def indodax_handler(method, url, headers, body, timeout):
            # Simulated response for getOrder with partial fill
            return 200, json.dumps({
                "success": 1,
                "return": {
                    "order": {
                        "order_id": 987654,  # integer in raw JSON
                        "client_order_id": "indodax-cid-1",
                        "price": "1000000000",
                        "type": "buy",
                        "order_rp": "10000000",
                        "remain_rp": "5000000",
                        "order_btc": "0.01000000",
                        "remain_btc": "0.00500000",
                        "status": "partial-filled",
                        "fee": "15000",
                    }
                }
            })

        transport = MockTransport(indodax_handler)
        client = ExchangeHttpClient("INDODAX", transport=transport)
        adapter = IndodaxAdapter(http_client=client, api_key="k", api_secret="s")

        status_res = adapter.get_order_status("BTC/IDR", order_id="987654")
        self.assertEqual(status_res.order_id, "987654")
        self.assertIsInstance(status_res.order_id, str)
        self.assertEqual(status_res.status, "PARTIALLY_FILLED")
        self.assertEqual(status_res.filled_qty, 0.005)
        self.assertEqual(status_res.avg_fill_price, 1000000000.0)

    def test_binance_response_normalization_fills_fees(self) -> None:
        """
        Binance adapter must:
        - Normalize orderId to string.
        - Parse commission from fills array into fee_base and fee_quote depending on commissionAsset.
        - Preserve PARTIALLY_FILLED status.
        """
        def binance_order_handler(method, url, headers, body, timeout):
            return 200, json.dumps({
                "symbol": "BTCUSDT",
                "orderId": 11223344,
                "clientOrderId": "binance-cid-1",
                "transactTime": 1609459200000,
                "price": "50000.00000000",
                "origQty": "0.01000000",
                "executedQty": "0.00600000",
                "cummulativeQuoteQty": "300.00000000",
                "status": "PARTIALLY_FILLED",
                "type": "LIMIT",
                "side": "BUY",
                "fills": [
                    {
                        "price": "50000.00000000",
                        "qty": "0.00600000",
                        "commission": "0.00000600",
                        "commissionAsset": "BTC",
                        "tradeId": 101,
                    }
                ]
            })

        transport = MockTransport(binance_order_handler)
        client = ExchangeHttpClient("BINANCE", transport=transport)
        adapter = BinanceAdapter(http_client=client, api_key="k", api_secret="s")

        res = adapter.place_spot_order(
            pair="BTC/USDT",
            side="BUY",
            order_type="LIMIT",
            quantity=0.01,
            price=50000.0,
            client_order_id="binance-cid-1",
        )
        self.assertEqual(res.order_id, "11223344")
        self.assertIsInstance(res.order_id, str)
        self.assertEqual(res.status, "PARTIALLY_FILLED")
        self.assertEqual(res.filled_qty, 0.006)
        self.assertEqual(res.avg_fill_price, 50000.0)
        self.assertEqual(res.fee_base, 0.000006)
        self.assertEqual(res.fee_asset, "BTC")
        self.assertAlmostEqual(res.effective_qty, 0.005994, places=8)

    def test_htx_response_normalization_fees_and_partial_canceled(self) -> None:
        """
        HTX adapter must:
        - Normalize order id to string.
        - Handle partial-canceled by marking status as CANCELED while retaining filled_qty.
        - Extract field-fees properly.
        """
        def htx_handler(method, url, headers, body, timeout):
            return 200, json.dumps({
                "status": "ok",
                "data": {
                    "id": 99887766,
                    "symbol": "btcusdt",
                    "type": "buy-limit",
                    "client-order-id": "htx-cid-1",
                    "amount": "0.01000000",
                    "price": "50000.00000000",
                    "state": "partial-canceled",
                    "field-amount": "0.00400000",
                    "field-cash-amount": "200.00000000",
                    "field-fees": "0.00000800",
                    "fee-currency": "btc",
                }
            })

        transport = MockTransport(htx_handler)
        client = ExchangeHttpClient("HTX", transport=transport)
        adapter = HtxAdapter(http_client=client, api_key="k", api_secret="s", account_id="acc-1")

        status_res = adapter.get_order_status("BTC/USDT", order_id="99887766")
        self.assertEqual(status_res.order_id, "99887766")
        self.assertIsInstance(status_res.order_id, str)
        self.assertEqual(status_res.status, "CANCELED")
        self.assertEqual(status_res.filled_qty, 0.004)
        self.assertEqual(status_res.avg_fill_price, 50000.0)
        self.assertEqual(status_res.fee_base, 0.000008)
        self.assertEqual(status_res.fee_asset, "BTC")

    def test_malformed_exchange_response_raises_ambiguous_error(self) -> None:
        """
        Malformed or corrupted JSON responses from exchanges must raise
        ExchangeAdapterError with ambiguous=True so SUBMITTING state is preserved
        and orders are not prematurely dropped or marked NOT_FOUND.
        """
        def bad_json_handler(method, url, headers, body, timeout):
            return 200, "<html>Bad Gateway</html>"

        transport = MockTransport(bad_json_handler)
        client = ExchangeHttpClient("BINANCE", transport=transport)
        adapter = BinanceAdapter(http_client=client, api_key="k", api_secret="s")

        # 1. On place_spot_order: returns status="AMBIGUOUS" and outcome="AMBIGUOUS" so SUBMITTING is preserved
        res = adapter.place_spot_order(
            pair="BTC/USDT",
            side="BUY",
            order_type="LIMIT",
            quantity=0.01,
            price=50000.0,
            client_order_id="cid-bad-json",
        )
        self.assertEqual(res.status, "AMBIGUOUS")
        self.assertEqual(res.outcome, "AMBIGUOUS")

        # 2. On get_order_status: raises ExchangeAdapterError with ambiguous=True for reconciliation retry
        with self.assertRaises(ExchangeAdapterError) as ctx:
            adapter.get_order_status("BTC/USDT", order_id="12345")
        self.assertTrue(ctx.exception.ambiguous)


if __name__ == "__main__":
    unittest.main()
