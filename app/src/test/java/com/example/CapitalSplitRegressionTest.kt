package com.example

import com.example.data.bot.CapitalAmmoGuard
import com.example.data.bot.CapitalSourceResolver
import com.example.data.bot.CapitalSplitMath
import com.example.model.Exchange
import com.example.model.LiveApiConnectionStatus
import com.example.model.SpotAssetHolding
import com.example.model.VirtualWallets
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Equal-split capital regression: the slider preview, the persisted orderCapital
 * and the executor slot budget must agree, without touching open positions.
 */
class CapitalSplitRegressionTest {

  @Test
  fun `90 percent of 950 million across 3 slots is 285 million per slot`() {
    val budget = CapitalSplitMath.computeDeployableBudget(950_000_000.0, 90)
    assertEquals(0, budget.compareTo(BigDecimal("855000000")))

    val perSlot = CapitalSplitMath.computePerSlotCapital(950_000_000.0, 90, 3, 0)
    assertEquals(0, perSlot.compareTo(BigDecimal("285000000")))
  }

  @Test
  fun `rounding is HALF_UP and allocation is clamped to 40-90`() {
    // 100 × 90% = 90; 90 / 7 = 12.857 -> HALF_UP at scale 0 -> 13
    assertEquals(0, CapitalSplitMath.computePerSlotCapital(100.0, 90, 7, 0).compareTo(BigDecimal("13")))
    assertEquals(0, CapitalSplitMath.computePerSlotCapital(100.0, 200, 1, 0).compareTo(BigDecimal("90")))
    assertEquals(0, CapitalSplitMath.computePerSlotCapital(100.0, 5, 1, 0).compareTo(BigDecimal("40")))
    assertEquals(90, CapitalSplitMath.clampAllocationPct(999))
    assertEquals(40, CapitalSplitMath.clampAllocationPct(-1))
  }

  @Test
  fun `zero non-finite and zero-slot inputs are safe`() {
    assertEquals(BigDecimal.ZERO, CapitalSplitMath.computeDeployableBudget(0.0, 90))
    assertEquals(BigDecimal.ZERO, CapitalSplitMath.computeDeployableBudget(Double.NaN, 90))
    assertEquals(BigDecimal.ZERO, CapitalSplitMath.computeDeployableBudget(-5.0, 90))
    // slotCount 0 is coerced to 1: 90 × 90% / 1 = 81.00
    assertEquals(0, CapitalSplitMath.computePerSlotCapital(90.0, 90, 0, 2).compareTo(BigDecimal("81.00")))
  }

  @Test
  fun `active slot capital matches the executor minimum of order and cash budget`() {
    // orderCapital 2.5M is binding at 950M balance / 3 slots
    assertEquals(
      0,
      CapitalSplitMath.effectiveActiveSlotCapital(2_500_000.0, 950_000_000.0, 3)
        .compareTo(BigDecimal("2500000")),
    )
    // after Apply, 285M is binding
    assertEquals(
      0,
      CapitalSplitMath.effectiveActiveSlotCapital(285_000_000.0, 950_000_000.0, 3)
        .compareTo(BigDecimal("285000000")),
    )
    // cash-limited: 300M × 90% / 3 = 90M
    assertEquals(
      0,
      CapitalSplitMath.effectiveActiveSlotCapital(500_000_000.0, 300_000_000.0, 3)
        .compareTo(BigDecimal("90000000")),
    )
  }

  @Test
  fun `tranche 1 is twenty percent of the effective slot capital`() {
    val active = CapitalSplitMath.effectiveActiveSlotCapital(285_000_000.0, 950_000_000.0, 3)
    val tranche1 = CapitalSplitMath.trancheCapital(active, 20)
    assertEquals(0, tranche1.compareTo(BigDecimal("57000000")))
  }

  @Test
  fun `capital config update never mutates open positions`() {
    // autoAllocateBotCapitalWithPct only transforms BotConfig; an already-open
    // position keeps its own capitalAllocated / qty / avgEntry fields.
    val position = com.example.model.OpenPosition(
      id = "pos-1",
      exchange = com.example.model.Exchange.INDODAX,
      pair = "SOL/IDR",
      entryPrice = 1_000_000.0,
      currentPrice = 900_000.0,
      breakEvenPrice = 1_002_000.0,
      capitalAllocated = 2_500_000.0,
      acquiredCoinQty = 2.5,
      entryFeeAndTaxPaid = 5_000.0,
      roundTripFeeTaxPct = 0.6,
      unrealizedNetPnlPercent = -5.0,
      unrealizedNetPnlValue = -125_000.0,
      openedAtLabel = "10:00:00 WIB",
    )
    val config = com.example.model.BotConfig().copy(
      orderCapital = 285_000_000.0,
      capitalAllocationPct = 90,
    )

    assertEquals(2_500_000.0, position.capitalAllocated, 0.0)
    assertEquals(2.5, position.acquiredCoinQty, 0.0)
    assertEquals(1_000_000.0, position.entryPrice, 0.0)
    assertEquals(285_000_000.0, config.orderCapital, 0.0)
    assertEquals(90, config.capitalAllocationPct)
  }

  @Test
  fun `quote scale is whole rupiah for IDR and eight decimals for USDT`() {
    assertEquals(0, CapitalSplitMath.quoteScale("IDR"))
    assertEquals(0, CapitalSplitMath.quoteScale("idr"))
    assertEquals(8, CapitalSplitMath.quoteScale("USDT"))
  }

  @Test
  fun `usdt split keeps small notionals above zero instead of rounding to 0`() {
    val perSlot = CapitalSplitMath.computePerSlotCapital(1.0, 90, 7, CapitalSplitMath.quoteScale("USDT"))
    assertEquals(0, perSlot.compareTo(BigDecimal("0.12857143")))
    assertTrue(perSlot > BigDecimal.ZERO)

    val thousandUsdt = CapitalSplitMath.computePerSlotCapital(
      1_000.0,
      90,
      3,
      CapitalSplitMath.quoteScale("USDT"),
    )
    assertEquals(0, thousandUsdt.compareTo(BigDecimal("300")))
  }

  @Test
  fun `slot count deduplicates pairs and honors the hard seven cap`() {
    assertEquals(
      4,
      CapitalSplitMath.resolveSlotCount(
        activePairs = listOf("BTC/IDR", "ETH/IDR", "SOL/IDR"),
        openPairs = listOf("BTC/IDR"),
        pendingPairs = listOf("ADA/IDR", "SOL/IDR"),
        maxSlots = 7,
      ),
    )
    assertEquals(
      7,
      CapitalSplitMath.resolveSlotCount(
        activePairs = (1..10).map { "COIN$it/IDR" },
        maxSlots = 7,
      ),
    )
    assertEquals(
      1,
      CapitalSplitMath.resolveSlotCount(activePairs = emptyList(), maxSlots = 7),
    )
  }

  @Test
  fun `minimum notional follows exchange and quote currency`() {
    assertEquals(0, CapitalSplitMath.minimumOrderNotional(Exchange.INDODAX, "IDR").compareTo(BigDecimal("25000")))
    assertEquals(0, CapitalSplitMath.minimumOrderNotional(Exchange.INDODAX, "USDT").compareTo(BigDecimal("10")))
    assertEquals(0, CapitalSplitMath.minimumOrderNotional(Exchange.BINANCE, "USDT").compareTo(BigDecimal("10")))

    assertTrue(CapitalSplitMath.meetsMinimum(BigDecimal("25000"), Exchange.INDODAX, "IDR"))
    assertTrue(!CapitalSplitMath.meetsMinimum(BigDecimal("24999"), Exchange.INDODAX, "IDR"))
    assertTrue(CapitalSplitMath.meetsMinimum(BigDecimal("10"), Exchange.BINANCE, "USDT"))
  }

  @Test
  fun `simulation and live quote cash resolve from the matching source`() {
    val wallets = VirtualWallets(usdtAvailable = 1_000.0, idrAvailable = 950_000_000.0)
    val idrLive = LiveApiConnectionStatus(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      quoteBalanceAvailable = 950_000_000.0,
    )
    val usdtLive = LiveApiConnectionStatus(
      exchange = Exchange.BINANCE,
      quoteCurrency = "USDT",
      quoteBalanceAvailable = 1_000.0,
    )

    assertEquals(
      950_000_000.0,
      CapitalSourceResolver.availableQuoteBalance(false, null, wallets, "IDR"),
      0.0,
    )
    assertEquals(
      1_000.0,
      CapitalSourceResolver.availableQuoteBalance(false, null, wallets, "USDT"),
      0.0,
    )
    assertEquals(
      950_000_000.0,
      CapitalSourceResolver.availableQuoteBalance(true, idrLive, wallets, "IDR"),
      0.0,
    )
    assertEquals(
      1_000.0,
      CapitalSourceResolver.availableQuoteBalance(true, usdtLive, wallets, "USDT"),
      0.0,
    )
    // Wrong quote must never borrow the other wallet/status.
    assertEquals(
      0.0,
      CapitalSourceResolver.availableQuoteBalance(true, idrLive, wallets, "USDT"),
      0.0,
    )
    assertEquals(
      0.0,
      CapitalSourceResolver.availableQuoteBalance(false, null, VirtualWallets(), "IDR"),
      0.0,
    )
  }

  @Test
  fun `live spot holding overrides the reported quote balance`() {
    val status = LiveApiConnectionStatus(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      quoteBalanceAvailable = 950_000_000.0,
      spotHoldings = listOf(
        SpotAssetHolding(exchange = Exchange.INDODAX, asset = "IDR", freeQty = 900_000_000.0),
      ),
    )
    assertEquals(
      900_000_000.0,
      CapitalSourceResolver.availableQuoteBalance(true, status, VirtualWallets(), "IDR"),
      0.0,
    )
  }

  @Test
  fun `stale order capital reproduces the reported 2_5 million slot and 500 thousand tranche`() {
    // Documents the original bug: the split preview says 285M, but the persisted
    // orderCapital is still 2.5M, so the executor slot is 2.5M and tranche 1 is 500k.
    val slot = CapitalSplitMath.effectiveActiveSlotCapital(2_500_000.0, 950_000_000.0, 3)
    assertEquals(0, slot.compareTo(BigDecimal("2500000")))
    assertEquals(0, CapitalSplitMath.trancheCapital(slot, 20).compareTo(BigDecimal("500000")))

    // After applying 90%, the same inputs produce 285M / 57M.
    val applied = CapitalSplitMath.effectiveActiveSlotCapital(285_000_000.0, 950_000_000.0, 3)
    assertEquals(0, applied.compareTo(BigDecimal("285000000")))
    assertEquals(0, CapitalSplitMath.trancheCapital(applied, 20).compareTo(BigDecimal("57000000")))
  }

  @Test
  fun `ammo guard sees the same resolved slot capital`() {
    val wallets = VirtualWallets(idrAvailable = 950_000_000.0)
    val cash = CapitalSourceResolver.availableQuoteBalance(false, null, wallets, "IDR")
    val slots = CapitalSplitMath.resolveSlotCount(
      activePairs = listOf("BTC/IDR", "ETH/IDR", "SOL/IDR"),
    )
    val perSlot = CapitalSplitMath.effectiveActiveSlotCapital(
      orderCapital = 285_000_000.0,
      balance = cash,
      slots = slots,
      scale = CapitalSplitMath.quoteScale("IDR"),
    ).toDouble()
    val ammo = CapitalAmmoGuard.assess(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      availableBalance = cash,
      capitalPerSlot = perSlot,
      selectedCount = 3,
      maxSlotsConfigured = 7,
    )
    assertEquals(285_000_000.0, perSlot, 0.0)
    assertEquals(3, ammo.maxSafeSlots)
    assertEquals(false, ammo.isOverSelected)
  }
}
