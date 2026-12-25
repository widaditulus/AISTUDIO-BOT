package com.example

import com.example.data.bot.CapitalAmmoGuard
import com.example.data.bot.CapitalSourceResolver
import com.example.data.bot.CapitalSplitMath
import com.example.model.Exchange
import com.example.model.LiveApiConnectionStatus
import com.example.model.VirtualWallets
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cross-surface parity for capital sizing: split preview == persisted slot ==
 * executor slot == tranche 1, for simulation and live, IDR and USDT.
 */
class BotCapitalSingleSourceOfTruthTest {

  private data class QuoteCase(
    val quote: String,
    val balance: Double,
    val slots: Int,
    val exchange: Exchange,
  )

  private val cases = listOf(
    QuoteCase(quote = "IDR", balance = 950_000_000.0, slots = 3, exchange = Exchange.INDODAX),
    QuoteCase(quote = "USDT", balance = 1_000.0, slots = 3, exchange = Exchange.BINANCE),
  )

  @Test
  fun `preview persisted slot executor slot and tranche agree in simulation and live`() {
    cases.forEach { case ->
      val scale = CapitalSplitMath.quoteScale(case.quote)
      val wallets = if (case.quote == "IDR") {
        VirtualWallets(idrAvailable = case.balance)
      } else {
        VirtualWallets(usdtAvailable = case.balance)
      }
      val liveStatus = LiveApiConnectionStatus(
        exchange = case.exchange,
        quoteCurrency = case.quote,
        quoteBalanceAvailable = case.balance,
      )

      val simulationCash = CapitalSourceResolver.availableQuoteBalance(
        isLive = false,
        liveStatus = null,
        wallets = wallets,
        quoteCurrency = case.quote,
      )
      val liveCash = CapitalSourceResolver.availableQuoteBalance(
        isLive = true,
        liveStatus = liveStatus,
        wallets = wallets,
        quoteCurrency = case.quote,
      )
      assertEquals("saldo $ ${case.quote}", simulationCash, liveCash, 0.0)

      val preview = CapitalSplitMath.computePerSlotCapital(simulationCash, 90, case.slots, scale)
      val executorSlot = CapitalSplitMath.effectiveActiveSlotCapital(
        orderCapital = preview.toDouble(),
        balance = liveCash,
        slots = case.slots,
        scale = scale,
      )
      val tranche = CapitalSplitMath.trancheCapital(executorSlot, 20)

      assertEquals("preview vs executor ${case.quote}", 0, preview.compareTo(executorSlot))
      assertEquals(
        "tranche ${case.quote}",
        0,
        tranche.compareTo(executorSlot.multiply(BigDecimal("0.20")).setScale(8, java.math.RoundingMode.HALF_UP)),
      )
      assertTrue("per slot ${case.quote} > 0", executorSlot > BigDecimal.ZERO)
      assertTrue(
        "min order ${case.quote}",
        CapitalSplitMath.meetsMinimum(executorSlot, case.exchange, case.quote),
      )
    }
  }

  @Test
  fun `idr example is exactly 285 million and 57 million tranche`() {
    val slot = CapitalSplitMath.computePerSlotCapital(950_000_000.0, 90, 3, CapitalSplitMath.quoteScale("IDR"))
    assertEquals(0, slot.compareTo(BigDecimal("285000000")))
    assertEquals(0, CapitalSplitMath.trancheCapital(slot, 20).compareTo(BigDecimal("57000000")))
    assertEquals(0, slot.scale())
  }

  @Test
  fun `usdt example is exactly 300 and 60 tranche`() {
    val slot = CapitalSplitMath.computePerSlotCapital(1_000.0, 90, 3, CapitalSplitMath.quoteScale("USDT"))
    assertEquals(0, slot.compareTo(BigDecimal("300")))
    assertEquals(0, CapitalSplitMath.trancheCapital(slot, 20).compareTo(BigDecimal("60")))
  }

  @Test
  fun `ammo guard and executor share the same slot source in both modes`() {
    cases.forEach { case ->
      val scale = CapitalSplitMath.quoteScale(case.quote)
      val wallets = if (case.quote == "IDR") {
        VirtualWallets(idrAvailable = case.balance)
      } else {
        VirtualWallets(usdtAvailable = case.balance)
      }
      val slots = CapitalSplitMath.resolveSlotCount(
        activePairs = listOf("AAA/${case.quote}", "BBB/${case.quote}", "CCC/${case.quote}"),
      )
      val perSlot = CapitalSplitMath.effectiveActiveSlotCapital(
        orderCapital = CapitalSplitMath.computePerSlotCapital(case.balance, 90, slots, scale).toDouble(),
        balance = CapitalSourceResolver.availableQuoteBalance(false, null, wallets, case.quote),
        slots = slots,
        scale = scale,
      ).toDouble()
      val ammo = CapitalAmmoGuard.assess(
        exchange = case.exchange,
        quoteCurrency = case.quote,
        availableBalance = case.balance,
        capitalPerSlot = perSlot,
        selectedCount = slots,
        maxSlotsConfigured = 7,
      )
      assertEquals("ammo max slots ${case.quote}", slots, ammo.maxSafeSlots)
      assertTrue("ammo safe ${case.quote}", ammo.isSafeToStart)
    }
  }
}
