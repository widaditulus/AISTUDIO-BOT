package com.example

import com.example.data.bot.CapitalSplitMath
import com.example.data.bot.ExchangeCostSchedule
import com.example.data.bot.MultiExchangeCostGuard
import com.example.model.Exchange
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S5: exact BEP excludes slippage; Min Exit keeps a conservative slippage buffer. */
class BepSlippageParityTest {

  data class Fixture(
    val entryPrice: Double,
    val buyCostPct: Double,
    val sellCostPct: Double,
    val slippagePct: Double,
    val profitFloorPct: Double,
    val weightsPct: List<Int>,
    val expectedBepExact: Double,
    val expectedMinExitNoSlip: Double,
    val expectedMinExitWithSlip: Double,
  )

  private fun fixture(): Fixture {
    val text = javaClass.getResourceAsStream("/bep_slippage_parity.json")!!
      .bufferedReader()
      .readText()
    return Moshi.Builder()
      .addLast(KotlinJsonAdapterFactory())
      .build()
      .adapter(Fixture::class.java)
      .fromJson(text)!!
  }

  private fun schedule(f: Fixture, slippagePct: Double) = ExchangeCostSchedule(
    exchange = Exchange.INDODAX,
    buyCostRate = BigDecimal.valueOf(f.buyCostPct).divide(BigDecimal.valueOf(100)),
    sellCostRate = BigDecimal.valueOf(f.sellCostPct).divide(BigDecimal.valueOf(100)),
    slippageBufferRate = BigDecimal.valueOf(slippagePct).divide(BigDecimal.valueOf(100)),
    minNetProfitFloorRate = BigDecimal.valueOf(f.profitFloorPct).divide(BigDecimal.valueOf(100)),
  )

  @Test
  fun trancheWeightsMatchSharedFixture() {
    val f = fixture()
    assertEquals(f.weightsPct, CapitalSplitMath.SAFETY_ORDER_WEIGHTS_PCT.toList())
  }

  @Test
  fun exactBepDoesNotChangeWhenSlippageIncreases() {
    val f = fixture()
    val guard = MultiExchangeCostGuard()
    val low = guard.computeLongBreakEvenPrice(f.entryPrice, schedule(f, f.slippagePct))
    val high = guard.computeLongBreakEvenPrice(f.entryPrice, schedule(f, f.slippagePct * 2.0))
    assertEquals(low, high, 1e-9)
    assertEquals(f.expectedBepExact, low, 0.01)
  }

  @Test
  fun minProfitableExitKeepsConservativeSlippageBuffer() {
    val f = fixture()
    val guard = MultiExchangeCostGuard()
    val noSlip = guard.computeMinProfitableLongSellPrice(f.entryPrice, schedule(f, 0.0))
    val withSlip = guard.computeMinProfitableLongSellPrice(f.entryPrice, schedule(f, f.slippagePct))
    assertTrue(withSlip > noSlip)
    assertEquals(f.expectedMinExitNoSlip, noSlip, 0.01)
    assertEquals(f.expectedMinExitWithSlip, withSlip, 0.01)
  }
}
