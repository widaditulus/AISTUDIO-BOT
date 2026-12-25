package com.example

import com.example.data.network.ExchangeOrderStateKind
import com.example.data.network.ReconcileDecisionOutcome
import com.example.data.network.decideReconcile
import org.junit.Assert.assertEquals
import org.junit.Test

/** WP-S9f: explicit exchange states map cleanly; ambiguous/missing fill fields stay UNCERTAIN. */
class ExchangeReconcileDecisionTest {

  @Test
  fun explicitStatesMapCleanly() {
    assertEquals(
      ReconcileDecisionOutcome.ADOPT_FILL,
      decideReconcile(ExchangeOrderStateKind.FILLED, hasFillFields = true).outcome,
    )
    assertEquals(
      ReconcileDecisionOutcome.UNCERTAIN,
      decideReconcile(ExchangeOrderStateKind.FILLED, hasFillFields = false).outcome,
    )
    assertEquals(
      ReconcileDecisionOutcome.NOT_FOUND,
      decideReconcile(ExchangeOrderStateKind.CANCELED, hasFillFields = false).outcome,
    )
    assertEquals(
      ReconcileDecisionOutcome.ADOPT_FILL,
      decideReconcile(ExchangeOrderStateKind.CANCELED, hasFillFields = true).outcome,
    )
    assertEquals(
      ReconcileDecisionOutcome.UNCERTAIN,
      decideReconcile(ExchangeOrderStateKind.OPEN, hasFillFields = true).outcome,
    )
    assertEquals(
      ReconcileDecisionOutcome.UNCERTAIN,
      decideReconcile(ExchangeOrderStateKind.PARTIAL, hasFillFields = true).outcome,
    )
    assertEquals(
      ReconcileDecisionOutcome.UNCERTAIN,
      decideReconcile(ExchangeOrderStateKind.UNKNOWN, hasFillFields = true).outcome,
    )
  }
}
