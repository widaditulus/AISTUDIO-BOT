package com.example

import com.example.data.network.AllowedTradeOnlyAction
import com.example.data.network.SecurityViolationPolicy
import com.example.data.network.TradeOnlySecurityGuard
import com.example.data.network.TradeOnlyViolationException
import java.io.IOException
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-10b: structured host/path matching and credential-clearing policy. */
class GuardStructureAndCredentialPolicyTest {

  @Test
  fun similarHostSubstringIsRejected() {
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.binance.com.evil.test/api/v3/order",
        AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
      )
    }
  }

  @Test
  fun forbiddenPathIsRejectedEvenOnAllowedHost() {
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.binance.com/sapi/v1/withdraw",
        AllowedTradeOnlyAction.READ_SPOT_BALANCE,
      )
    }
  }

  @Test
  fun structuredPathMatchIgnoresInnocentQuerySubstring() {
    // Old raw-URL substring check would reject "WITHDRAW" in a symbol query.
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.binance.com/api/v3/order?symbol=WITHDRAWUSDT",
      AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
    )
  }

  @Test
  fun indodaxTapiRequiresExplicitAllowedMethod() {
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://indodax.com/tapi",
        AllowedTradeOnlyAction.READ_SPOT_BALANCE,
      )
    }
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://indodax.com/tapi",
      AllowedTradeOnlyAction.READ_SPOT_BALANCE,
      indodaxMethod = "getOrderByClientOrderId",
    )
  }

  @Test
  fun cancelEndpointsAreMethodAndPathLocked() {
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.binance.com/api/v3/order",
      AllowedTradeOnlyAction.CANCEL_SPOT_ORDER,
      httpMethod = "DELETE",
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://api.huobi.pro/v1/order/orders/123/submitcancel",
      AllowedTradeOnlyAction.CANCEL_SPOT_ORDER,
      httpMethod = "POST",
    )
    TradeOnlySecurityGuard.assertEndpointAllowed(
      "https://indodax.com/tapi",
      AllowedTradeOnlyAction.CANCEL_SPOT_ORDER,
      indodaxMethod = "cancelOrder",
      httpMethod = "POST",
    )
  }

  @Test
  fun deleteOnOtherPathsOrActionsIsRejected() {
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.binance.com/api/v3/account",
        AllowedTradeOnlyAction.CANCEL_SPOT_ORDER,
        httpMethod = "DELETE",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://api.binance.com/api/v3/order",
        AllowedTradeOnlyAction.PLACE_SPOT_BUY_ORDER,
        httpMethod = "DELETE",
      )
    }
    assertThrows(SecurityException::class.java) {
      TradeOnlySecurityGuard.assertEndpointAllowed(
        "https://indodax.com/tapi",
        AllowedTradeOnlyAction.CANCEL_SPOT_ORDER,
        indodaxMethod = "withdrawCoin",
        httpMethod = "POST",
      )
    }
  }

  @Test
  fun credentialsClearedOnlyForProvenViolation() {
    assertTrue(
      SecurityViolationPolicy.shouldClearCredentials(
        TradeOnlyViolationException("withdraw path"),
      ),
    )
    assertFalse(SecurityViolationPolicy.shouldClearCredentials(SecurityException("Format URL tidak valid")))
    assertFalse(SecurityViolationPolicy.shouldClearCredentials(IOException("timeout")))
    assertFalse(SecurityViolationPolicy.shouldClearCredentials(IllegalArgumentException("parse error")))
  }
}
