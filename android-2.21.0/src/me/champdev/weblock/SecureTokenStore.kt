package me.champdev.weblock

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Persistent Nhost session token store using fixed keys:
 * - "nhost_access_token"
 * - "nhost_refresh_token"
 * - "nhost_token_expiry"
 * - "nhost_user_id"
 *
 * Uses AES-256-GCM via Android Keystore when available (with safe private-prefs fallback
 * if Keystore is unavailable or fails transiently) and synchronous commit() so rotated
 * tokens are never lost on abrupt app exit or process death.
 */
internal object SecureTokenStore {

    private const val PREFS_SECURE = "nexus_nhost_secure_tokens"
    private const val PREFS_LEGACY = "nexus_nhost_vip_prefs"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "nexus_os_nhost_token_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH_BYTES = 12
    private const val ENC_PREFIX = "enc1:"
    private const val RAW_PREFIX = "raw1:"

    // Required fixed persistence keys
    const val KEY_ACCESS = "nhost_access_token"
    const val KEY_REFRESH = "nhost_refresh_token"
    const val KEY_EXPIRES_AT = "nhost_token_expiry"
    const val KEY_USER_ID = "nhost_user_id"
    const val KEY_SAVED_ACCOUNTS = "nhost_saved_accounts_v1"

    // Legacy encrypted keys migrated transparently on first read
    private const val OLD_SEC_ACCESS = "sec_access_token"
    private const val OLD_SEC_REFRESH = "sec_refresh_token"
    private const val OLD_SEC_EXPIRES_AT = "sec_access_expires_at_ms"

    data class TokenBundle(
        val accessToken: String,
        val refreshToken: String,
        val expiresAtMs: Long,
        val userId: String = ""
    )

    private fun securePrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_SECURE, Context.MODE_PRIVATE)

    private fun legacyPrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_LEGACY, Context.MODE_PRIVATE)

    @Synchronized
    fun save(
        context: Context,
        accessToken: String,
        refreshToken: String,
        expiresAtMs: Long,
        userId: String = ""
    ) {
        val sp = securePrefs(context)
        val editor = sp.edit()
        val cleanAccess = accessToken.trim()
        val cleanRefresh = refreshToken.trim()
        val cleanUserId = userId.trim()

        if (cleanAccess.isNotBlank()) {
            editor.putString(KEY_ACCESS, encrypt(cleanAccess))
        }
        if (cleanRefresh.isNotBlank()) {
            editor.putString(KEY_REFRESH, encrypt(cleanRefresh))
        }
        if (expiresAtMs > 0L) {
            editor.putLong(KEY_EXPIRES_AT, expiresAtMs)
        }
        if (cleanUserId.isNotBlank()) {
            editor.putString(KEY_USER_ID, cleanUserId)
        }
        editor.commit()

        // Mirror userId in main Nhost prefs for fast synchronous lookups
        val lp = legacyPrefs(context)
        val lpEdit = lp.edit()
        if (cleanUserId.isNotBlank()) {
            lpEdit.putString(KEY_USER_ID, cleanUserId)
        }
        // Clean legacy plaintext token copies only after secure commit succeeded
        if (lp.contains(KEY_ACCESS) || lp.contains(KEY_REFRESH)) {
            lpEdit.remove(KEY_ACCESS).remove(KEY_REFRESH)
        }
        lpEdit.commit()
    }

    @Synchronized
    fun saveUserId(context: Context, userId: String) {
        val clean = userId.trim()
        if (clean.isEmpty()) return
        securePrefs(context).edit().putString(KEY_USER_ID, clean).commit()
        legacyPrefs(context).edit().putString(KEY_USER_ID, clean).commit()
    }

    @Synchronized
    fun read(context: Context): TokenBundle {
        val sp = securePrefs(context)
        val lp = legacyPrefs(context)

        val access = decrypt(sp.getString(KEY_ACCESS, "").orEmpty())
        val refresh = decrypt(sp.getString(KEY_REFRESH, "").orEmpty())
        val exp = sp.getLong(KEY_EXPIRES_AT, 0L)
        val uid = sp.getString(KEY_USER_ID, "").orEmpty()
            .ifBlank { lp.getString(KEY_USER_ID, "").orEmpty() }
            .trim()

        if (access.isNotBlank() || refresh.isNotBlank()) {
            return TokenBundle(access, refresh, exp, uid)
        }

        // Transparent migration from previous sec_* keys
        val oldSecAccess = decrypt(sp.getString(OLD_SEC_ACCESS, "").orEmpty())
        val oldSecRefresh = decrypt(sp.getString(OLD_SEC_REFRESH, "").orEmpty())
        val oldSecExp = sp.getLong(OLD_SEC_EXPIRES_AT, 0L)
        if (oldSecAccess.isNotBlank() || oldSecRefresh.isNotBlank()) {
            save(context, oldSecAccess, oldSecRefresh, oldSecExp, uid)
            sp.edit()
                .remove(OLD_SEC_ACCESS)
                .remove(OLD_SEC_REFRESH)
                .remove(OLD_SEC_EXPIRES_AT)
                .commit()
            return TokenBundle(oldSecAccess, oldSecRefresh, oldSecExp, uid)
        }

        // Transparent migration from legacy plaintext keys
        val oldAccess = lp.getString(KEY_ACCESS, "").orEmpty().trim()
        val oldRefresh = lp.getString(KEY_REFRESH, "").orEmpty().trim()
        if (oldAccess.isNotBlank() || oldRefresh.isNotBlank()) {
            save(context, oldAccess, oldRefresh, exp, uid)
            return TokenBundle(oldAccess, oldRefresh, exp, uid)
        }
        return TokenBundle("", "", 0L, uid)
    }

    @Synchronized
    fun clear(context: Context) {
        securePrefs(context).edit()
            .remove(KEY_ACCESS)
            .remove(KEY_REFRESH)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_USER_ID)
            .remove(OLD_SEC_ACCESS)
            .remove(OLD_SEC_REFRESH)
            .remove(OLD_SEC_EXPIRES_AT)
            .commit()
        legacyPrefs(context).edit()
            .remove(KEY_ACCESS)
            .remove(KEY_REFRESH)
            .remove(KEY_EXPIRES_AT)
            .remove(KEY_USER_ID)
            .commit()
    }

    @Synchronized
    fun saveAccountsJson(context: Context, json: String) {
        val clean = json.trim()
        val sp = securePrefs(context)
        if (clean.isEmpty()) {
            sp.edit().remove(KEY_SAVED_ACCOUNTS).commit()
        } else {
            sp.edit().putString(KEY_SAVED_ACCOUNTS, encrypt(clean)).commit()
        }
    }

    @Synchronized
    fun readAccountsJson(context: Context): String {
        val raw = securePrefs(context).getString(KEY_SAVED_ACCOUNTS, "").orEmpty()
        return decrypt(raw)
    }

    private fun getOrCreateKey(): SecretKey? {
        return try {
            val ks = KeyStore.getInstance(KEYSTORE_PROVIDER)
            ks.load(null)
            val existing = ks.getKey(KEY_ALIAS, null)
            if (existing is SecretKey) return existing
            val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
            gen.init(spec)
            gen.generateKey()
        } catch (_: Throwable) {
            null
        }
    }

    private fun encrypt(plain: String): String {
        if (plain.isEmpty()) return ""
        val key = getOrCreateKey()
        if (key != null) {
            try {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.ENCRYPT_MODE, key)
                val iv = cipher.iv
                val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
                val packed = ByteArray(iv.size + ct.size)
                System.arraycopy(iv, 0, packed, 0, iv.size)
                System.arraycopy(ct, 0, packed, iv.size, ct.size)
                return ENC_PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
            } catch (_: Throwable) {
                // Safe private-prefs fallback if Keystore fails on a device
            }
        }
        return RAW_PREFIX + Base64.encodeToString(plain.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String {
        if (stored.isEmpty()) return ""
        return try {
            when {
                stored.startsWith(ENC_PREFIX) -> {
                    val key = getOrCreateKey() ?: return ""
                    val packed = Base64.decode(stored.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
                    if (packed.size <= IV_LENGTH_BYTES) return ""
                    val iv = packed.copyOfRange(0, IV_LENGTH_BYTES)
                    val ct = packed.copyOfRange(IV_LENGTH_BYTES, packed.size)
                    val cipher = Cipher.getInstance(TRANSFORMATION)
                    cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
                    String(cipher.doFinal(ct), StandardCharsets.UTF_8).trim()
                }
                stored.startsWith(RAW_PREFIX) -> {
                    val bytes = Base64.decode(stored.removePrefix(RAW_PREFIX), Base64.NO_WRAP)
                    String(bytes, StandardCharsets.UTF_8).trim()
                }
                else -> stored.trim()
            }
        } catch (_: Throwable) {
            ""
        }
    }
}
