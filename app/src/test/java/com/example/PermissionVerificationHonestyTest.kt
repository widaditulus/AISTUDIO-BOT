package com.example

import com.example.model.Exchange
import com.example.model.LiveApiConnectionStatus
import com.example.model.PermissionVerification
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** WP-6: honest verification source without loosening the existing trade gate. */
class PermissionVerificationHonestyTest {

  @Test
  fun binanceIsVerifiedByApi() {
    val status = LiveApiConnectionStatus(
      exchange = Exchange.BINANCE,
      isVerifiedTradeOnly = true,
      permissionVerification = PermissionVerification.VERIFIED_BY_API,
    )
    assertEquals(PermissionVerification.VERIFIED_BY_API, status.permissionVerification)
    assertTrue(status.permissionVerification.labelId.contains("Terverifikasi API"))
  }

  @Test
  fun htxIsUserAttestedOnly() {
    val status = LiveApiConnectionStatus(
      exchange = Exchange.HTX,
      isVerifiedTradeOnly = true,
      permissionVerification = PermissionVerification.USER_ATTESTED_ONLY,
    )
    assertEquals(PermissionVerification.USER_ATTESTED_ONLY, status.permissionVerification)
    assertTrue(status.permissionVerification.detailId.contains("tidak dapat diverifikasi otomatis"))
    assertTrue(status.permissionVerification.detailId.contains("IP whitelist"))
  }

  @Test
  fun indodaxIsUserAttestedOnly() {
    val status = LiveApiConnectionStatus(
      exchange = Exchange.INDODAX,
      isVerifiedTradeOnly = true,
      permissionVerification = PermissionVerification.USER_ATTESTED_ONLY,
    )
    assertEquals(PermissionVerification.USER_ATTESTED_ONLY, status.permissionVerification)
  }

  @Test
  fun isVerifiedTradeOnlyGateCompatibilityIsUnchanged() {
    val verified = LiveApiConnectionStatus(
      exchange = Exchange.INDODAX,
      isVerifiedTradeOnly = true,
      permissionVerification = PermissionVerification.USER_ATTESTED_ONLY,
    )
    assertTrue(verified.isVerifiedTradeOnly)

    val rejected = LiveApiConnectionStatus(
      exchange = Exchange.INDODAX,
      isVerifiedTradeOnly = false,
      permissionVerification = PermissionVerification.USER_ATTESTED_ONLY,
    )
    assertFalse(rejected.isVerifiedTradeOnly)
  }

  @Test
  fun defaultVerificationIsConservativeUserAttested() {
    val status = LiveApiConnectionStatus(exchange = Exchange.HTX)
    assertEquals(PermissionVerification.USER_ATTESTED_ONLY, status.permissionVerification)
  }
}
