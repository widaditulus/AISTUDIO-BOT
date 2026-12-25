package com.example

import com.example.model.TradingGlossary
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * WP-S2e regression gate: the Spot-only app must not present a Futures trading surface.
 * The only allowed Futures mention is the TradeOnlySecurityGuard denylist token.
 */
class SpotOnlyFuturesPurgeTest {

  private val allowedFuturesMentions = setOf(
    "app/src/main/java/com/example/data/network/LiveSpotTradingClient.kt" to "\"futures\",",
  )

  private val bannedTokens = listOf(
    "isShortEntryAuthorized",
    "SHORT ISOLATED",
    "activeFutures",
    "openIsShort",
    "isShortDirection",
    "BearishShortGridSpec",
    "TREND_SHORT_",
    "BEARISH_SHORT_GRID",
    "maxMarginRatio",
    "hard_sl_futures",
    "oi_funding",
    "isFutures",
  )

  private fun sourceRoot(): File =
    sequenceOf(File("src/main/java"), File("app/src/main/java"))
      .firstOrNull { it.isDirectory }
      ?: error("Source root app/src/main/java tidak ditemukan dari ${File(".").absolutePath}")

  @Test
  fun glossaryHasNoFuturesOnlyEntriesOrWording() {
    val offenders = TradingGlossary.entries.filter { e ->
      e.aliases.any { it.contains("futures", ignoreCase = true) } ||
        listOf(e.id, e.term, e.shortTag, e.definition, e.analogy, e.appUsage, e.exampleNumber)
          .any { it.contains("futures", ignoreCase = true) }
    }.map { it.id }
    assertTrue("Glosarium masih memuat entri/teks Futures: $offenders", offenders.isEmpty())
  }

  @Test
  fun mainSourcesHaveNoFuturesTradingSurface() {
    val root = sourceRoot()
    val offenders = mutableListOf<String>()
    root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { file ->
      val rel = "app/src/main/java/" + file.relativeTo(root).invariantSeparatorsPath
      file.readLines().forEachIndexed { index, line ->
        val trimmed = line.trim()
        val futuresMention = Regex("\\bfutures\\b", RegexOption.IGNORE_CASE).containsMatchIn(line) &&
          (rel to trimmed) !in allowedFuturesMentions
        val bannedMention = bannedTokens.any { line.contains(it) }
        if (futuresMention || bannedMention) offenders += "$rel:${index + 1}: $trimmed"
      }
    }
    assertTrue(
      "Sisa permukaan Futures/short di app/src/main (${offenders.size}):\n" +
        offenders.joinToString("\n"),
      offenders.isEmpty(),
    )
  }
}
