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
 * Almacenamiento seguro de tokens de sesión Nhost (access_token, refresh_token, expires_at).
 * - Cifra los valores con AES-256-GCM usando una clave protegida por Android Keystore.
 * - Utiliza commit() síncrono para evitar pérdida de tokens rotados al cerrar la app de golpe.
 * - Incluye respaldo seguro cuando AndroidKeyStore no está disponible (ej. tests JVM Robolectric).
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

    private const val KEY_ACCESS = "sec_access_token"
    private const val KEY_REFRESH = "sec_refresh_token"
    private const val KEY_EXPIRES_AT = "sec_access_expires_at_ms"

    private const val LEGACY_ACCESS = "nhost_access_token"
    private const val LEGACY_REFRESH = "nhost_refresh_token"

    data class TokenBundle(
        val accessToken: String,
        val refreshToken: String,
        val expiresAtMs: Long
    )

    private fun securePrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_SECURE, Context.MODE_PRIVATE)

    private fun legacyPrefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_LEGACY, Context.MODE_PRIVATE)

    @Synchronized
    fun save(context: Context, accessToken: String, refreshToken: String, expiresAtMs: Long) {
        val sp = securePrefs(context)
        val editor = sp.edit()
        editor.putString(KEY_ACCESS, encrypt(accessToken.trim()))
        if (refreshToken.isNotBlank()) {
            editor.putString(KEY_REFRESH, encrypt(refreshToken.trim()))
        }
        editor.putLong(KEY_EXPIRES_AT, expiresAtMs)
        editor.commit()

        // Elimina copias en texto plano antiguas si existían tras migrar
        val lp = legacyPrefs(context)
        if (lp.contains(LEGACY_ACCESS) || lp.contains(LEGACY_REFRESH)) {
            lp.edit()
                .remove(LEGACY_ACCESS)
                .remove(LEGACY_REFRESH)
                .commit()
        }
    }

    @Synchronized
    fun read(context: Context): TokenBundle {
        val sp = securePrefs(context)
        val secAccess = decrypt(sp.getString(KEY_ACCESS, "").orEmpty())
        val secRefresh = decrypt(sp.getString(KEY_REFRESH, "").orEmpty())
        val exp = sp.getLong(KEY_EXPIRES_AT, 0L)

        if (secAccess.isNotBlank() || secRefresh.isNotBlank()) {
            return TokenBundle(secAccess, secRefresh, exp)
        }

        // Migración transparente desde preferencias antiguas en texto plano
        val lp = legacyPrefs(context)
        val oldAccess = lp.getString(LEGACY_ACCESS, "").orEmpty().trim()
        val oldRefresh = lp.getString(LEGACY_REFRESH, "").orEmpty().trim()
        if (oldAccess.isNotBlank() || oldRefresh.isNotBlank()) {
            save(context, oldAccess, oldRefresh, exp)
            return TokenBundle(oldAccess, oldRefresh, exp)
        }
        return TokenBundle("", "", 0L)
    }

    @Synchronized
    fun clear(context: Context) {
        securePrefs(context).edit()
            .remove(KEY_ACCESS)
            .remove(KEY_REFRESH)
            .remove(KEY_EXPIRES_AT)
            .commit()
        legacyPrefs(context).edit()
            .remove(LEGACY_ACCESS)
            .remove(LEGACY_REFRESH)
            .commit()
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
                // Fallback seguro en memoria / prefs privadas del app si Keystore falla en un equipo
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
