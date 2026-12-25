package com.example.ui.components

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.staticCompositionLocalOf

enum class UiDensityMode(
  val id: String,
  val label: String,
  val description: String,
) {
  COMPACT(
    id = "compact",
    label = "Compact",
    description = "Spasi lebih rapat untuk menampilkan lebih banyak data dalam satu layar.",
  ),
  COMFORTABLE(
    id = "comfortable",
    label = "Comfortable",
    description = "Spasi lebih lega untuk keterbacaan dan kenyamanan sentuhan.",
  );

  companion object {
    fun fromId(id: String?): UiDensityMode =
      entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: COMFORTABLE
  }
}

val LocalUiDensityMode = staticCompositionLocalOf { UiDensityMode.COMFORTABLE }

object UiPreferences {
  private const val PREF_NAME = "quantpulse_ui_prefs"
  private const val KEY_WIZARD_DONE = "first_run_wizard_done"
  private const val KEY_READ_ALARM_IDS = "pemindai_read_alarm_ids"
  private const val KEY_CLEARED_ALARM_IDS = "pemindai_cleared_alarm_ids"
  private const val KEY_CALC_EXCHANGE = "calc_last_exchange"
  private const val KEY_CALC_PAIR = "calc_last_pair"
  private const val KEY_CALC_AMOUNT = "calc_last_amount"
  private const val KEY_CALC_AMOUNT_MODE = "calc_last_amount_mode"
  private const val KEY_CALC_BUY_TYPE = "calc_last_buy_type"
  private const val KEY_CALC_SELL_TYPE = "calc_last_sell_type"
  private const val KEY_CALC_SUB_MODE = "calc_last_sub_mode"
  private const val KEY_UI_DENSITY_MODE = "ui_density_mode"
  private const val KEY_PREFERRED_ALLOCATION_PCT = "preferred_capital_allocation_pct"

  private fun prefs(context: Context): SharedPreferences =
    context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

  fun getUiDensityMode(context: Context): UiDensityMode =
    UiDensityMode.fromId(prefs(context).getString(KEY_UI_DENSITY_MODE, UiDensityMode.COMFORTABLE.id))

  fun setUiDensityMode(context: Context, mode: UiDensityMode) {
    prefs(context).edit().putString(KEY_UI_DENSITY_MODE, mode.id).apply()
  }

  fun getPreferredAllocationPct(context: Context): Int {
    val raw = prefs(context).getInt(KEY_PREFERRED_ALLOCATION_PCT, 90)
    return raw.coerceIn(40, 90)
  }

  fun setPreferredAllocationPct(context: Context, pct: Int) {
    val normalized = pct.coerceIn(40, 90)
    prefs(context).edit().putInt(KEY_PREFERRED_ALLOCATION_PCT, normalized).apply()
  }

  fun isFirstRunWizardDone(context: Context): Boolean =
    prefs(context).getBoolean(KEY_WIZARD_DONE, false)

  fun setFirstRunWizardDone(context: Context, done: Boolean) {
    prefs(context).edit().putBoolean(KEY_WIZARD_DONE, done).apply()
  }

  fun getReadAlarmIds(context: Context): Set<String> =
    prefs(context).getStringSet(KEY_READ_ALARM_IDS, emptySet())?.toSet() ?: emptySet()

  fun setReadAlarmIds(context: Context, ids: Set<String>) {
    prefs(context).edit().putStringSet(KEY_READ_ALARM_IDS, ids).apply()
  }

  fun getClearedAlarmIds(context: Context): Set<String> =
    prefs(context).getStringSet(KEY_CLEARED_ALARM_IDS, emptySet())?.toSet() ?: emptySet()

  fun setClearedAlarmIds(context: Context, ids: Set<String>) {
    prefs(context).edit().putStringSet(KEY_CLEARED_ALARM_IDS, ids).apply()
  }

  data class CalculatorPresetSnapshot(
    val exchangeId: String? = null,
    val pair: String? = null,
    val amount: String? = null,
    val amountModeName: String? = null,
    val buyOrderTypeName: String? = null,
    val sellOrderTypeName: String? = null,
    val subModeName: String? = null,
  )

  fun loadCalculatorPreset(context: Context): CalculatorPresetSnapshot {
    val p = prefs(context)
    return CalculatorPresetSnapshot(
      exchangeId = p.getString(KEY_CALC_EXCHANGE, null),
      pair = p.getString(KEY_CALC_PAIR, null),
      amount = p.getString(KEY_CALC_AMOUNT, null),
      amountModeName = p.getString(KEY_CALC_AMOUNT_MODE, null),
      buyOrderTypeName = p.getString(KEY_CALC_BUY_TYPE, null),
      sellOrderTypeName = p.getString(KEY_CALC_SELL_TYPE, null),
      subModeName = p.getString(KEY_CALC_SUB_MODE, null),
    )
  }

  fun saveCalculatorPreset(
    context: Context,
    exchangeId: String,
    pair: String,
    amount: String,
    amountModeName: String,
    buyOrderTypeName: String,
    sellOrderTypeName: String,
    subModeName: String,
  ) {
    prefs(context).edit()
      .putString(KEY_CALC_EXCHANGE, exchangeId)
      .putString(KEY_CALC_PAIR, pair)
      .putString(KEY_CALC_AMOUNT, amount)
      .putString(KEY_CALC_AMOUNT_MODE, amountModeName)
      .putString(KEY_CALC_BUY_TYPE, buyOrderTypeName)
      .putString(KEY_CALC_SELL_TYPE, sellOrderTypeName)
      .putString(KEY_CALC_SUB_MODE, subModeName)
      .apply()
  }
}
