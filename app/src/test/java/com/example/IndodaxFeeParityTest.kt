package com.example

import com.example.model.Exchange
import com.example.model.ExchangeFeeRegistry
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import org.junit.Assert.assertEquals
import org.junit.Test

/** WP-10e: Kotlin side of the shared Indodax PRO fee parity fixture. */
class IndodaxFeeParityTest {

  data class MarketFee(
    val makerBuyPct: Double,
    val makerSellPct: Double,
    val takerBuyPct: Double,
    val takerSellPct: Double,
    val ppnBuyPct: Double,
    val pphSellPct: Double,
    val bourseFeePct: Double,
    val makerRoundTripPct: Double,
    val takerRoundTripPct: Double,
  )

  data class FeeFixture(val IDR: MarketFee, val USDT: MarketFee)

  private fun fixture(): FeeFixture {
    val text = javaClass.getResourceAsStream("/indodax_pro_fee_parity.json")!!
      .bufferedReader()
      .readText()
    return Moshi.Builder()
      .addLast(KotlinJsonAdapterFactory())
      .build()
      .adapter(FeeFixture::class.java)
      .fromJson(text)!!
  }

  @Test
  fun kotlinRegistryMatchesSharedIndodaxProFixture() {
    val f = fixture()
    val idr = ExchangeFeeRegistry.officialSpecFor(Exchange.INDODAX, "BTC/IDR")
    assertEquals(f.IDR.makerBuyPct, idr.totalMakerBuyPct, 1e-9)
    assertEquals(f.IDR.makerSellPct, idr.totalMakerSellPct, 1e-9)
    assertEquals(f.IDR.takerBuyPct, idr.totalTakerBuyPct, 1e-9)
    assertEquals(f.IDR.takerSellPct, idr.totalTakerSellPct, 1e-9)
    assertEquals(f.IDR.ppnBuyPct, idr.ppnBuyPct, 1e-9)
    assertEquals(f.IDR.pphSellPct, idr.pphSellPct, 1e-9)
    assertEquals(f.IDR.bourseFeePct, idr.bourseFeePct, 1e-9)
    assertEquals(f.IDR.makerRoundTripPct, idr.makerRoundTripPct, 1e-9)
    assertEquals(f.IDR.takerRoundTripPct, idr.takerRoundTripPct, 1e-9)

    val usdt = ExchangeFeeRegistry.officialSpecFor(Exchange.INDODAX, "BTC/USDT")
    assertEquals(f.USDT.makerBuyPct, usdt.totalMakerBuyPct, 1e-9)
    assertEquals(f.USDT.makerSellPct, usdt.totalMakerSellPct, 1e-9)
    assertEquals(f.USDT.takerBuyPct, usdt.totalTakerBuyPct, 1e-9)
    assertEquals(f.USDT.takerSellPct, usdt.totalTakerSellPct, 1e-9)
    assertEquals(f.USDT.ppnBuyPct, usdt.ppnBuyPct, 1e-9)
    assertEquals(f.USDT.pphSellPct, usdt.pphSellPct, 1e-9)
    assertEquals(f.USDT.bourseFeePct, usdt.bourseFeePct, 1e-9)
    assertEquals(f.USDT.makerRoundTripPct, usdt.makerRoundTripPct, 1e-9)
    assertEquals(f.USDT.takerRoundTripPct, usdt.takerRoundTripPct, 1e-9)
  }
}
