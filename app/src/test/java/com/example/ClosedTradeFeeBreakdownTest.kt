package com.example

import com.example.model.ClosedTradeRecord
import com.example.model.Exchange
import com.example.model.feeBreakdown
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fee split must add up exactly and stay backward compatible with legacy records. */
class ClosedTradeFeeBreakdownTest {

  private fun record(
    buy: Double = 0.0,
    sell: Double = 0.0,
    tax: Double = 0.0,
    entryFeeTax: Double = 0.0,
    exitFeeTax: Double = 0.0,
    totalFeeTax: Double = 0.0,
    exchange: Exchange = Exchange.INDODAX,
    pair: String = "BTC/IDR",
  ) = ClosedTradeRecord(
    id = "t1",
    exchange = exchange,
    pair = pair,
    entryPrice = 100.0,
    exitPrice = 110.0,
    coinQty = 1.0,
    capitalAllocated = 100.0,
    grossProceeds = 110.0,
    entryFeeTax = entryFeeTax,
    exitFeeTax = exitFeeTax,
    totalFeeTax = totalFeeTax,
    grossPnlValue = 10.0,
    netPnlValue = 8.0,
    netPnlPct = 8.0,
    exitReason = "TP",
    closedAtLabel = "10:00",
    closedAtMillis = 1L,
    buyTradingFee = buy,
    sellTradingFee = sell,
    taxAmount = tax,
  )

  @Test
  fun newRecordTotalsEachComponent() {
    val f = record(buy = 1_000.0, sell = 2_000.0, tax = 500.0).feeBreakdown()
    assertEquals(0, f.buyFee.compareTo(BigDecimal("1000")))
    assertEquals(0, f.sellFee.compareTo(BigDecimal("2000")))
    assertEquals(0, f.tax.compareTo(BigDecimal("500")))
    assertEquals(0, f.total.compareTo(BigDecimal("3500")))
  }

  @Test
  fun legacyIndodaxIdrWithoutDetail_estimatesTaxSplit() {
    val f = record(entryFeeTax = 1_500.0, exitFeeTax = 2_500.0).feeBreakdown()
    assertEquals(0, f.buyFee.compareTo(BigDecimal("1500")))
    assertEquals(0, f.tax.compareTo(BigDecimal("1247")))
    assertEquals(0, f.sellFee.compareTo(BigDecimal("1253")))
    assertEquals(0, f.total.compareTo(BigDecimal("4000")))
    assertTrue(f.isEstimated)
  }

  @Test
  fun legacyIndodaxUsdtWithoutDetail_estimatesTaxSplit() {
    val f = record(
      entryFeeTax = 1_000.0,
      exitFeeTax = 2_922.0,
      totalFeeTax = 3_922.0,
      pair = "BTC/USDT",
    ).feeBreakdown()
    assertEquals(0, f.buyFee.compareTo(BigDecimal("1000")))
    assertEquals(0, f.tax.compareTo(BigDecimal("2100")))
    assertEquals(0, f.sellFee.compareTo(BigDecimal("822")))
    assertEquals(0, f.total.compareTo(BigDecimal("3922")))
  }

  @Test
  fun legacyNonIndodaxWithoutDetail_keepsExitAsSellFee() {
    val f = record(
      entryFeeTax = 1_500.0,
      exitFeeTax = 2_500.0,
      exchange = Exchange.BINANCE,
      pair = "BTC/USDT",
    ).feeBreakdown()
    assertEquals(0, f.buyFee.compareTo(BigDecimal("1500.00000000")))
    assertEquals(0, f.sellFee.compareTo(BigDecimal("2500.00000000")))
    assertEquals(0, f.tax.compareTo(BigDecimal.ZERO))
  }

  @Test
  fun zeroRecordIsConsistent() {
    val f = record().feeBreakdown()
    assertTrue(f.total.compareTo(BigDecimal.ZERO) == 0)
  }

  @Test
  fun partialChunksSumToFullBreakdown() {
    val first = record(buy = 600.0, sell = 660.0, tax = 30.0).feeBreakdown()
    val second = record(buy = 400.0, sell = 440.0, tax = 20.0).feeBreakdown()
    val full = record(buy = 1_000.0, sell = 1_100.0, tax = 50.0).feeBreakdown()
    assertEquals(0, first.buyFee.add(second.buyFee).compareTo(full.buyFee))
    assertEquals(0, first.sellFee.add(second.sellFee).compareTo(full.sellFee))
    assertEquals(0, first.tax.add(second.tax).compareTo(full.tax))
    assertEquals(0, first.total.add(second.total).compareTo(full.total))
  }
}
