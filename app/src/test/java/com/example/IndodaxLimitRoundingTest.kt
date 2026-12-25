package com.example

import com.example.data.network.LiveSpotTradingClient
import org.junit.Assert.assertEquals
import org.junit.Test

/** WP-S9a bonus: an Indodax BUY limit must never round UP past the intended maker price. */
class IndodaxLimitRoundingTest {

  @Test
  fun buyLimitFloorsInsteadOfRoundingUp() {
    assertEquals(
      "854741896",
      LiveSpotTradingClient.formatIndodaxPriceParam(854_741_896.7, "IDR", roundDown = true),
    )
    assertEquals(
      "854741897",
      LiveSpotTradingClient.formatIndodaxPriceParam(854_741_896.7, "IDR", roundDown = false),
    )
  }
}
