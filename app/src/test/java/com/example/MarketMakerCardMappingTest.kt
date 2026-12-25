package com.example

import com.example.model.Exchange
import com.example.model.PendingOrder
import com.example.ui.components.AntriBuyUiMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-S9b: per-level button labels and pending→cancel mapping on the Antri Beli cards. */
class MarketMakerCardMappingTest {

  private fun pending(id: String, limit: Double) = PendingOrder(
    clientOrderId = id,
    exchange = Exchange.INDODAX,
    pair = "BTC/IDR",
    side = "BUY",
    createdAtMillis = 1L,
    sentQuoteAmount = 100.0,
    sentCoinQty = 100.0 / limit,
    limitPrice = limit,
    isMaker = true,
  )

  @Test
  fun levelsMapToFortyFortyTwenty() {
    assertEquals(40, AntriBuyUiMapper.allocationPctForLevel(0))
    assertEquals(40, AntriBuyUiMapper.allocationPctForLevel(1))
    assertEquals(20, AntriBuyUiMapper.allocationPctForLevel(2))
    assertEquals(0, AntriBuyUiMapper.allocationPctForLevel(9))
  }

  @Test
  fun simulationLabelDiffersFromLiveLabel() {
    val sim = AntriBuyUiMapper.forLevel(0, null, isLiveMode = false, quoteCurrency = "IDR")
    assertFalse(sim.isPending)
    assertTrue(sim.primaryLabel.contains("Simulasi Antri Beli"))
    assertTrue(sim.primaryLabel.contains("40%"))

    val live = AntriBuyUiMapper.forLevel(1, null, isLiveMode = true, quoteCurrency = "IDR")
    assertTrue(live.primaryLabel.contains("Pasang Limit Buy"))
    assertTrue(live.primaryLabel.contains("40%"))
  }

  @Test
  fun duplicateLevelWarningAppearsOnlyWhenNeeded() {
    org.junit.Assert.assertNull(AntriBuyUiMapper.duplicateWarning(emptySet()))
    val warning = AntriBuyUiMapper.duplicateWarning(setOf(2, 0))!!
    org.junit.Assert.assertTrue(warning.contains("Level 1"))
    org.junit.Assert.assertTrue(warning.contains("Level 3"))
  }

  @Test
  fun pendingLevelShowsPriceAndCancel() {
    val ui = AntriBuyUiMapper.forLevel(2, pending("cid-2", 95_000_000.0), isLiveMode = true, quoteCurrency = "IDR")
    assertTrue(ui.isPending)
    assertEquals("cid-2", ui.pendingClientOrderId)
    assertEquals("Batalkan", ui.cancelLabel)
    assertTrue(ui.primaryLabel.contains("Antre di"))
    assertNull(ui.cancelLabel?.takeIf { !ui.isPending })
  }
}
