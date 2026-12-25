package com.example.util

import com.example.model.BotConfig
import com.example.model.BotExecutionMode
import org.json.JSONArray
import org.json.JSONObject

/**
 * Exports sanitized bot configuration to JSON for backup/sharing.
 * STRICT SECURITY INVARIANT: Never includes API keys, secrets, VPS tokens, or credentials.
 */
object BotConfigExporter {
  fun exportSanitizedConfigJson(
    config: BotConfig,
    executionMode: BotExecutionMode,
    exportedAtMillis: Long = System.currentTimeMillis(),
  ): String {
    val root = JSONObject().apply {
      put("schemaVersion", 1)
      put("app", "QuantPulse")
      put("exportedAtMillis", exportedAtMillis)
      put("executionMode", executionMode.name)
      put("targetExchange", config.targetExchange.id)
      put("activePairs", JSONArray(config.activePairs.sorted()))
      put("strategy", config.strategy.name)
      put("entryTimeframe", config.entryTimeframe.name)
      put("macroGuardrailEnabled", config.macroGuardrailEnabled)
      put("orderCapital", config.orderCapital)
      put("capitalAllocationPct", config.capitalAllocationPct)
      put("maxOpenPositions", config.maxOpenPositions)
      put("stopLossPercent", config.stopLossPercent)
      put("takeProfitPercent", config.takeProfitPercent)
      put("trailingStopEnabled", config.trailingStopEnabled)
      put("trailingPullbackPercent", config.trailingPullbackPercent)
      put("holdUntilProfitEnabled", config.holdUntilProfitEnabled)
      put("noLossSellEnabled", config.noLossSellEnabled)
      put("maxDailyLossPercent", config.maxDailyLossPercent)
      put("maxConsecutiveLosses", config.maxConsecutiveLosses)
      put("lossCooldownMinutes", config.lossCooldownMinutes)
      put("dcaTriggerDropPct", config.dcaTriggerDropPct)
      put("autoAltcoinMode", config.autoAltcoinMode)
    }
    return root.toString(2)
  }
}
