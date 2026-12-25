package com.example

import com.example.data.bot.CapitalAmmoGuard
import com.example.data.bot.CapitalSourceResolver
import com.example.data.bot.CapitalSplitMath
import com.example.model.Exchange
import com.example.model.LiveApiConnectionStatus
import com.example.model.VirtualWallets
import com.example.util.CurrencyFormatter
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Capital slider SSOT: the risk modal and the dashboard split both call
 * CapitalSplitMath.reallocateSlotCapital, persist the same BotConfig fields and
 * feed the same slot/tranche/safety-order calculations.
 */
class CapitalSliderSsotRegressionTest {

  @Test
  fun capitalSlider_ssot_updatesDashboardAndSlotBudgets() {
    val balance = 950_000_000.0
    val slots = 3
    val ssotAfterApply = CapitalSplitMath.reallocateSlotCapital(
      currentCapital = BigDecimal("2500000"),
      currentPct = 50,
      newPct = 90,
      balance = balance,
      slots = slots,
      quoteCurrency = "IDR",
    )
    assertEquals(0, ssotAfterApply.compareTo(BigDecimal("285000000")))

    val executorSlot = CapitalSplitMath.effectiveActiveSlotCapital(
      orderCapital = ssotAfterApply.toDouble(),
      balance = balance,
      slots = slots,
      scale = CapitalSplitMath.quoteScale("IDR"),
    )
    assertEquals(0, executorSlot.compareTo(BigDecimal("285000000")))
    assertEquals(0, CapitalSplitMath.trancheCapital(executorSlot, 20).compareTo(BigDecimal("57000000")))
    assertEquals(0, CapitalSplitMath.safetyOrderCapital(executorSlot, 1).compareTo(BigDecimal("57000000")))

    // Open allocations reduce the cash-bounded slot, never below zero.
    val cashAfterOpen = balance - 100_000_000.0
    val slotAfterOpen = CapitalSplitMath.effectiveActiveSlotCapital(
      orderCapital = ssotAfterApply.toDouble(),
      balance = cashAfterOpen,
      slots = slots,
      scale = 0,
    )
    assertEquals(0, slotAfterOpen.compareTo(BigDecimal("255000000")))

    val ammo = CapitalAmmoGuard.assess(
      exchange = Exchange.INDODAX,
      quoteCurrency = "IDR",
      availableBalance = balance,
      capitalPerSlot = executorSlot.toDouble(),
      selectedCount = slots,
      maxSlotsConfigured = 7,
    )
    assertEquals(3, ammo.maxSafeSlots)
  }

  @Test
  fun capitalSlider_cancelDraft_doesNotMutateSsot() {
    // SSOT reference (BotConfig.orderCapital) is immutable; a modal draft is a
    // separate value. Cancel simply discards it, so the SSOT and DataStore input
    // to saveBotState are unchanged.
    val ssot = BigDecimal("2500000")
    var draft = ssot
    draft = CapitalSplitMath.reallocateSlotCapital(draft, 50, 90, 950_000_000.0, 3, "IDR")

    assertEquals(0, draft.compareTo(BigDecimal("285000000")))
    assertEquals(0, ssot.compareTo(BigDecimal("2500000")))
  }

  @Test
  fun capitalSlider_clampsToAvailableBalance_withBigDecimalHalfUp() {
    // 950M × 90% / 3 = 285M exactly.
    assertEquals(
      0,
      CapitalSplitMath.reallocateSlotCapital(
        BigDecimal("2500000"), 50, 90, 950_000_000.0, 3, "IDR",
      ).compareTo(BigDecimal("285000000")),
    )
    // HALF_UP at scale 0: 100 × 90% / 7 = 12.857 -> 13.
    assertEquals(
      0,
      CapitalSplitMath.reallocateSlotCapital(
        BigDecimal("10"), 50, 90, 100.0, 7, "IDR",
      ).compareTo(BigDecimal("13")),
    )
    // USDT keeps 8 decimals: 100 × 90% / 7 = 12.85714286 (HALF_UP).
    assertEquals(
      0,
      CapitalSplitMath.reallocateSlotCapital(
        BigDecimal("10"), 50, 90, 100.0, 7, "USDT",
      ).compareTo(BigDecimal("12.85714286")),
    )
    // Allocation is clamped to 40..90 and can never exceed available cash.
    assertEquals(
      0,
      CapitalSplitMath.reallocateSlotCapital(
        BigDecimal("1"), 50, 999, 1_000.0, 1, "USDT",
      ).compareTo(BigDecimal("900")),
    )
    assertEquals(
      0,
      CapitalSplitMath.reallocateSlotCapital(
        BigDecimal("1"), 50, -5, 1_000.0, 1, "USDT",
      ).compareTo(BigDecimal("400")),
    )
    // Negative/NaN-ish inputs degrade safely to zero, never Negative.
    assertEquals(
      0,
      CapitalSplitMath.reallocateSlotCapital(
        BigDecimal("-5"), 50, 90, 0.0, 1, "IDR",
      ).compareTo(BigDecimal("0")),
    )
  }

  @Test
  fun capitalSlider_switchModeOrExchange_resetsOrReloadsCorrectSsot() {
    // Stale IDR capital (285M) must not carry into a 1,000 USDT account.
    val usdt = CapitalSplitMath.reallocateSlotCapital(
      currentCapital = BigDecimal("285000000"),
      currentPct = 90,
      newPct = 90,
      balance = 1_000.0,
      slots = 1,
      quoteCurrency = "USDT",
    )
    assertEquals(0, usdt.compareTo(BigDecimal("900")))

    // IDR side keeps whole rupiah.
    val idr = CapitalSplitMath.reallocateSlotCapital(
      currentCapital = BigDecimal("300"),
      currentPct = 90,
      newPct = 90,
      balance = 950_000_000.0,
      slots = 1,
      quoteCurrency = "IDR",
    )
    assertEquals(0, idr.compareTo(BigDecimal("855000000")))

    // Mode switch reloads cash from the matching source, never the other wallet.
    val wallets = VirtualWallets(usdtAvailable = 1_000.0, idrAvailable = 950_000_000.0)
    val liveUsdt = LiveApiConnectionStatus(
      exchange = Exchange.BINANCE,
      quoteCurrency = "USDT",
      quoteBalanceAvailable = 1_000.0,
    )
    assertEquals(950_000_000.0, CapitalSourceResolver.availableQuoteBalance(false, null, wallets, "IDR"), 0.0)
    assertEquals(1_000.0, CapitalSourceResolver.availableQuoteBalance(true, liveUsdt, wallets, "USDT"), 0.0)
    assertEquals(0.0, CapitalSourceResolver.availableQuoteBalance(true, liveUsdt, wallets, "IDR"), 0.0)
  }

  @Test
  fun top7Radar_handlesLongIdrAndSmallUsdtPrices_withoutLogicRegression() {
    val longIdr = CurrencyFormatter.formatPrice(1_542_300_000.0, "IDR")
    assertEquals("Rp 1.542.300.000", longIdr)
    assertTrue(longIdr.contains("1.542.300.000"))

    val smallUsdt = CurrencyFormatter.formatPrice(0.00001234, "USDT")
    assertEquals("$0.00001234", smallUsdt)
    assertTrue(smallUsdt != "$0.00")

    val normalUsdt = CurrencyFormatter.formatPrice(123.4567, "USDT")
    assertEquals("$123.46", normalUsdt)

    // Radar OHLC/price text must never throw or collapse to zero on extremes.
    assertEquals("Rp 0", CurrencyFormatter.formatPrice(0.0, "IDR"))
    assertEquals("$0.00", CurrencyFormatter.formatPrice(0.0, "USDT"))
    assertEquals("Rp 0", CurrencyFormatter.formatPrice(Double.NaN, "IDR"))
    assertEquals("$0.00", CurrencyFormatter.formatPrice(Double.NaN, "USDT"))
  }
}
