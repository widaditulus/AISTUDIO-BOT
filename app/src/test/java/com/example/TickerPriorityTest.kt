package com.example

import com.example.ui.components.prioritizeTickerPairs
import org.junit.Assert.assertEquals
import org.junit.Test

/** Active bot pairs always lead the ticker strip, BTC then ETH then the rest. */
class TickerPriorityTest {

  @Test
  fun activeBotPairsLeadInBtcEthOrder() {
    val ordered = prioritizeTickerPairs(
      availablePairs = listOf("XRP/IDR", "ETH/IDR", "BTC/IDR", "SOL/IDR"),
      activeBotPairs = listOf("SOL/IDR", "ETH/IDR", "BTC/IDR"),
    )
    assertEquals(listOf("BTC/IDR", "ETH/IDR", "SOL/IDR", "XRP/IDR"), ordered)
  }

  @Test
  fun activePairNotInAvailableStillLeads() {
    val ordered = prioritizeTickerPairs(
      availablePairs = listOf("XRP/IDR", "ADA/IDR"),
      activeBotPairs = listOf("DOGE/IDR"),
    )
    assertEquals(listOf("DOGE/IDR", "XRP/IDR", "ADA/IDR"), ordered)
  }

  @Test
  fun emptyActivePreservesAvailableOrder() {
    val ordered = prioritizeTickerPairs(
      availablePairs = listOf("XRP/IDR", "ADA/IDR"),
      activeBotPairs = emptyList(),
    )
    assertEquals(listOf("XRP/IDR", "ADA/IDR"), ordered)
  }
}
