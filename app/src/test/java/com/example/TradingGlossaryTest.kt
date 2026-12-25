package com.example

import com.example.model.GlossaryCategory
import com.example.model.TradingGlossary
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TradingGlossaryTest {

  @Test
  fun glossary_containsAtLeast22CompleteIndonesianEntries() {
    assertTrue("Expected >= 22 glossary entries, found ${TradingGlossary.entries.size}", TradingGlossary.entries.size >= 22)
    TradingGlossary.entries.forEach { entry ->
      assertTrue("Missing term for ${entry.id}", entry.term.isNotBlank())
      assertTrue("Missing definition for ${entry.id}", entry.definition.isNotBlank())
      assertTrue("Missing analogy for ${entry.id}", entry.analogy.isNotBlank())
      assertTrue("Missing appUsage for ${entry.id}", entry.appUsage.isNotBlank())
      assertTrue("Missing exampleNumber for ${entry.id}", entry.exampleNumber.isNotBlank())
    }
  }

  @Test
  fun glossary_filtersByQueryAndCategory() {
    val atrResults = TradingGlossary.filter("ATR", GlossaryCategory.ALL)
    assertTrue(atrResults.any { it.id == "atr" })

    val feeResults = TradingGlossary.filter("", GlossaryCategory.ORDER_DAN_BIAYA)
    assertTrue(feeResults.isNotEmpty())
    assertTrue(feeResults.all { it.category == GlossaryCategory.ORDER_DAN_BIAYA })

    assertNotNull(TradingGlossary.findByShortTag("R:R"))
    assertNotNull(TradingGlossary.findByShortTag("FVG"))
    assertNotNull(TradingGlossary.findByShortTag("BEP"))
    assertFalse(TradingGlossary.filter("zzzz_tidak_ada", GlossaryCategory.ALL).isNotEmpty())
  }
}
