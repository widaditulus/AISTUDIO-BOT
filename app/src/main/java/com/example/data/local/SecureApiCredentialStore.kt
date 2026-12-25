package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.example.model.Exchange
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class ExchangeApiCredentials(
  val exchange: Exchange,
  val apiKey: String,
  val apiSecret: String,
)

class SecureApiCredentialStore(context: Context) {
  private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

  fun saveCredentials(exchange: Exchange, apiKey: String, apiSecret: String) {
    val cleanKey = com.example.data.network.LiveSpotTradingClient.sanitizeCredentialInput(apiKey)
    val cleanSecret = com.example.data.network.LiveSpotTradingClient.sanitizeCredentialInput(apiSecret)
    if (cleanKey.isBlank() || cleanSecret.isBlank()) return

    val encryptedKey = encryptString(cleanKey)
    val encryptedSecret = encryptString(cleanSecret)
    prefs.edit()
      .putString(keyPrefName(exchange), encryptedKey)
      .putString(secretPrefName(exchange), encryptedSecret)
      .putString(maskedPrefName(exchange), maskApiKey(cleanKey))
      .apply()
  }

  fun getCredentials(exchange: Exchange): ExchangeApiCredentials? {
    val encKey = prefs.getString(keyPrefName(exchange), null) ?: return null
    val encSecret = prefs.getString(secretPrefName(exchange), null) ?: return null
    val decKey = decryptString(encKey)?.let {
      com.example.data.network.LiveSpotTradingClient.sanitizeCredentialInput(it)
    } ?: return null
    val decSecret = decryptString(encSecret)?.let {
      com.example.data.network.LiveSpotTradingClient.sanitizeCredentialInput(it)
    } ?: return null
    if (decKey.isBlank() || decSecret.isBlank()) return null
    return ExchangeApiCredentials(
      exchange = exchange,
      apiKey = decKey,
      apiSecret = decSecret,
    )
  }

  fun hasCredentials(exchange: Exchange): Boolean {
    return !prefs.getString(keyPrefName(exchange), null).isNullOrBlank() &&
      !prefs.getString(secretPrefName(exchange), null).isNullOrBlank()
  }

  fun getMaskedApiKey(exchange: Exchange): String {
    return prefs.getString(maskedPrefName(exchange), "") ?: ""
  }

  fun clearCredentials(exchange: Exchange) {
    prefs.edit()
      .remove(keyPrefName(exchange))
      .remove(secretPrefName(exchange))
      .remove(maskedPrefName(exchange))
      .apply()
  }

  private fun encryptString(plainText: String): String {
    val key = getOrCreateSecretKey()
    val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, key)
    val iv = cipher.iv
    val cipherBytes = cipher.doFinal(plainText.toByteArray(StandardCharsets.UTF_8))
    val ivB64 = Base64.encodeToString(iv, Base64.NO_WRAP)
    val cipherB64 = Base64.encodeToString(cipherBytes, Base64.NO_WRAP)
    return "$ivB64:$cipherB64"
  }

  private fun decryptString(payload: String): String? {
    return try {
      val parts = payload.split(":")
      if (parts.size != 2) return null
      val iv = Base64.decode(parts[0], Base64.NO_WRAP)
      val cipherBytes = Base64.decode(parts[1], Base64.NO_WRAP)
      val key = getOrCreateSecretKey()
      val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
      val plainBytes = cipher.doFinal(cipherBytes)
      String(plainBytes, StandardCharsets.UTF_8)
    } catch (_: Exception) {
      null
    }
  }

  private fun getOrCreateSecretKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    if (existing != null) return existing

    val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec = KeyGenParameterSpec.Builder(
      KEY_ALIAS,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(256)
      .build()
    keyGenerator.init(spec)
    return keyGenerator.generateKey()
  }

  fun saveVpsApiToken(token: String) {
    val cleanToken = token.trim()
    if (cleanToken.isBlank()) {
      clearVpsApiToken()
      return
    }
    val encrypted = encryptString(cleanToken)
    prefs.edit()
      .putString(KEY_VPS_API_TOKEN, encrypted)
      .apply()
  }

  fun getVpsApiToken(): String {
    val enc = prefs.getString(KEY_VPS_API_TOKEN, null) ?: return ""
    return decryptString(enc)?.trim().orEmpty()
  }

  fun clearVpsApiToken() {
    prefs.edit()
      .remove(KEY_VPS_API_TOKEN)
      .apply()
  }

  private fun keyPrefName(exchange: Exchange): String = "enc_key_${exchange.id}"
  private fun secretPrefName(exchange: Exchange): String = "enc_secret_${exchange.id}"
  private fun maskedPrefName(exchange: Exchange): String = "masked_key_${exchange.id}"

  companion object {
    private const val PREFS_NAME = "quantpulse_secure_api_prefs"
    private const val KEY_VPS_API_TOKEN = "enc_vps_api_token"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "quantpulse_exchange_api_aes_key"
    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128

    fun maskApiKey(key: String): String {
      val trimmed = key.trim()
      if (trimmed.length <= 8) return "****"
      return "${trimmed.take(4)}••••${trimmed.takeLast(4)}"
    }
  }
}
