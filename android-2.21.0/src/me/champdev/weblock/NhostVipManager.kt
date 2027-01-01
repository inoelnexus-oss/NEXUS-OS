package me.champdev.weblock

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.util.Log
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import android.os.Handler
import android.os.Looper

/**
 * Cliente nativo Nhost + Pagos Directos USDT BEP-20 (BSC) para Nexus VIP.
 * - Auth REST (/v1): registro, login y renovacion JWT sin bloquear el uso libre.
 * - GraphQL (/v1): lectura estricta de "esVIP" en public_profile para el usuario autenticado.
 * - Functions (/v1): verify-payment (BSC JSON-RPC + anti-replay) y admin-manage-vip (Modo Dios).
 * - La app Android NUNCA escribe "esVIP" directamente ni contiene secretos administrativos.
 */
object NhostVipManager {

    private const val TAG = "NhostVipManager"

    const val DEFAULT_SUBDOMAIN = "ttygwjniacijmdcrfgig"
    const val DEFAULT_REGION = "eu-central-1"
    const val DEFAULT_AUTH_URL = "https://ttygwjniacijmdcrfgig.auth.eu-central-1.nhost.run/v1"
    const val DEFAULT_GRAPHQL_URL = "https://ttygwjniacijmdcrfgig.graphql.eu-central-1.nhost.run/v1"
    const val DEFAULT_GRAPHQL_WS_URL = "wss://ttygwjniacijmdcrfgig.graphql.eu-central-1.nhost.run/v1/graphql"
    const val DEFAULT_FUNCTIONS_URL = "https://ttygwjniacijmdcrfgig.functions.eu-central-1.nhost.run/v1"

    private const val PREFS_NHOST = "nexus_nhost_vip_prefs"
    private const val PREFS_CACHE = "nexus_vip_prefs"

    private const val KEY_AUTH_URL = "nhost_auth_url"
    private const val KEY_GRAPHQL_URL = "nhost_graphql_url"
    private const val KEY_FUNCTIONS_URL = "nhost_functions_url"
    private const val KEY_ACCESS_TOKEN = "nhost_access_token"
    private const val KEY_REFRESH_TOKEN = "nhost_refresh_token"
    private const val KEY_LAUNCH_COUNTER = "nhost_login_prompt_launches"
    private const val KEY_USER_ID = "nhost_user_id"
    private const val KEY_USER_NAME = "nhost_user_name"
    private const val KEY_USER_EMAIL = "nhost_user_email"
    private const val KEY_PREFERRED_LANGUAGE = "nhost_preferred_language"
    private const val KEY_AVATAR_URL = "nhost_avatar_url"
    private const val KEY_USERNAME = "nhost_username"
    private const val KEY_DISPLAY_NAME = "nhost_display_name"
    private const val KEY_NICKNAME = "nhost_nickname"
    private const val KEY_AGE = "nhost_age"
    private const val KEY_DESCRIPTION = "nhost_description"
    private const val KEY_PROFILE_ID = "nhost_profile_id"
    private const val KEY_PROFILE_MISSING = "nhost_profile_missing"

    const val DUPLICATE_USERNAME_MESSAGE = "Ese @usuario ya está en uso, elige otro"
    private val USERNAME_REGEX = Regex("^[a-z0-9_]{3,20}$")

    private const val KEY_VIP_CACHED = "es_vip_cached"
    private const val KEY_GOD_MODE_CACHED = "god_mode_cached"
    private const val KEY_VIP_EXPIRES = "vip_expires_at"
    private const val KEY_LAST_ORDER = "last_order_id"

    private const val KEY_TOKEN_EXPIRY = "nhost_token_expiry"
    private const val DEFAULT_EXPIRES_IN_SEC = 900L
    private const val REFRESH_LEAD_TIME_MS = 60_000L
    private const val MIN_REFRESH_DELAY_MS = 10_000L
    private const val RETRY_AFTER_NET_ERROR_MS = 30_000L

    const val FREE_MAX_ACCOUNTS = NexusVipEntitlements.FREE_MAX_ACCOUNTS
    const val VIP_MAX_ACCOUNTS = NexusVipEntitlements.VIP_MAX_ACCOUNTS

    data class SavedAccount(
        val userId: String,
        val email: String,
        val name: String,
        val avatarUrl: String,
        val esVip: Boolean,
        val isGodMode: Boolean,
        val accessToken: String,
        val refreshToken: String,
        val expiresAtMs: Long,
        val needsReauth: Boolean = false
    )

    private val TX_HASH_REGEX = Regex("^0x[a-fA-F0-9]{64}$")

    private val refreshLock = Any()
    private val refreshScheduler = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "NhostAuthRefresh").apply { isDaemon = true }
    }
    @Volatile
    private var scheduledRefreshTask: ScheduledFuture<*>? = null
    @Volatile
    private var appContextRef: Context? = null

    fun interface SessionListener {
        fun onSessionExpired()
    }

    private val sessionListeners = CopyOnWriteArraySet<SessionListener>()

    @JvmStatic
    fun addSessionListener(listener: SessionListener) {
        sessionListeners.add(listener)
    }

    @JvmStatic
    fun removeSessionListener(listener: SessionListener) {
        sessionListeners.remove(listener)
    }

    private fun notifySessionExpired() {
        val main = Handler(Looper.getMainLooper())
        main.post {
            for (l in sessionListeners) {
                runCatching { l.onSessionExpired() }
            }
        }
    }

    sealed class RefreshOutcome {
        data class Refreshed(val accessToken: String, val expiresAtMs: Long) : RefreshOutcome()
        data object InvalidToken : RefreshOutcome()
        data object NoRefreshToken : RefreshOutcome()
        data class TransientError(val message: String) : RefreshOutcome()
    }

    @JvmStatic
    fun getConfig(context: Context): NhostServerConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        val auth = prefs.getString(KEY_AUTH_URL, DEFAULT_AUTH_URL)
            ?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http") } ?: DEFAULT_AUTH_URL
        val gql = prefs.getString(KEY_GRAPHQL_URL, DEFAULT_GRAPHQL_URL)
            ?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http") } ?: DEFAULT_GRAPHQL_URL
        val fn = prefs.getString(KEY_FUNCTIONS_URL, DEFAULT_FUNCTIONS_URL)
            ?.trim()?.trimEnd('/')?.takeIf { it.startsWith("http") } ?: DEFAULT_FUNCTIONS_URL
        return NhostServerConfig(authUrl = auth, graphqlUrl = gql, functionsUrl = fn)
    }

    @JvmStatic
    fun saveServerConfig(context: Context, authUrl: String, graphqlUrl: String, functionsUrl: String) {
        val cleanAuth = authUrl.trim().trimEnd('/').ifEmpty { DEFAULT_AUTH_URL }
        val cleanGql = graphqlUrl.trim().trimEnd('/').ifEmpty { DEFAULT_GRAPHQL_URL }
        val cleanFn = functionsUrl.trim().trimEnd('/').ifEmpty { DEFAULT_FUNCTIONS_URL }
        context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_AUTH_URL, cleanAuth)
            .putString(KEY_GRAPHQL_URL, cleanGql)
            .putString(KEY_FUNCTIONS_URL, cleanFn)
            .apply()
    }

    @JvmStatic
    fun hasSession(context: Context): Boolean {
        val bundle = SecureTokenStore.read(context)
        return bundle.accessToken.isNotBlank() || bundle.refreshToken.isNotBlank()
    }

    @JvmStatic
    fun isLoginRequired(context: Context): Boolean = !hasSession(context)

    @JvmStatic
    fun accessToken(context: Context): String {
        return SecureTokenStore.read(context).accessToken
    }

    @JvmStatic
    fun refreshToken(context: Context): String {
        return SecureTokenStore.read(context).refreshToken
    }

    @JvmStatic
    fun accessTokenExpiresAtMs(context: Context): Long {
        return SecureTokenStore.read(context).expiresAtMs
    }

    @JvmStatic
    fun bootstrapSessionOnLaunch(context: Context) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        val bundle = SecureTokenStore.read(appCtx)
        if (bundle.refreshToken.isBlank()) {
            if (bundle.accessToken.isBlank()) cancelScheduledRefresh()
            return
        }
        val now = System.currentTimeMillis()
        val needsImmediateRefresh = bundle.accessToken.isBlank() ||
            bundle.expiresAtMs <= 0L ||
            (bundle.expiresAtMs - now) <= REFRESH_LEAD_TIME_MS
        if (needsImmediateRefresh) {
            scheduleRefreshIn(appCtx, 0L)
        } else {
            val delay = (bundle.expiresAtMs - now) - REFRESH_LEAD_TIME_MS
            scheduleRefreshIn(appCtx, delay.coerceAtLeast(MIN_REFRESH_DELAY_MS))
        }
    }

    @JvmStatic
    fun ensureAutoRefreshActive(context: Context) {
        bootstrapSessionOnLaunch(context)
    }

    @Synchronized
    private fun scheduleRefreshIn(context: Context, delayMs: Long) {
        val appCtx = context.applicationContext
        appContextRef = appCtx
        scheduledRefreshTask?.cancel(false)
        scheduledRefreshTask = refreshScheduler.schedule({
            val outcome = refreshSessionBlocking(appCtx)
            when (outcome) {
                is RefreshOutcome.Refreshed -> {
                    val wait = (outcome.expiresAtMs - System.currentTimeMillis()) - REFRESH_LEAD_TIME_MS
                    scheduleRefreshIn(appCtx, wait.coerceAtLeast(MIN_REFRESH_DELAY_MS))
                }
                is RefreshOutcome.TransientError -> {
                    // Mantener sesión intacta ante fallos de red/servidor y reintentar luego
                    scheduleRefreshIn(appCtx, RETRY_AFTER_NET_ERROR_MS)
                }
                RefreshOutcome.InvalidToken, RefreshOutcome.NoRefreshToken -> {
                    cancelScheduledRefresh()
                }
            }
        }, delayMs.coerceAtLeast(0L), TimeUnit.MILLISECONDS)
    }

    @Synchronized
    private fun cancelScheduledRefresh() {
        scheduledRefreshTask?.cancel(false)
        scheduledRefreshTask = null
    }

    @JvmStatic
    fun isVipCached(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_VIP_CACHED, false)
    }

    @JvmStatic
    fun isGodModeCached(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
        return prefs.getBoolean(KEY_GOD_MODE_CACHED, false)
    }

    /**
     * Incrementa contador de aperturas y retorna true exactamente cada 3 aperturas
     * si el usuario aún no ha iniciado sesión (sin bloquear la app).
     */
    @JvmStatic
    fun recordAppLaunchAndShouldPromptLogin(context: Context): Boolean {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        val count = prefs.getInt(KEY_LAUNCH_COUNTER, 0) + 1
        prefs.edit().putInt(KEY_LAUNCH_COUNTER, count).apply()
        return !hasSession(appCtx) && (count % 3 == 0)
    }

    @JvmStatic
    fun currentUserId(context: Context): String {
        val fromPrefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .getString(KEY_USER_ID, "").orEmpty().trim()
        if (fromPrefs.isNotBlank()) return fromPrefs
        return SecureTokenStore.read(context).userId
    }

    @JvmStatic
    fun listSavedAccounts(context: Context): List<SavedAccount> {
        val raw = SecureTokenStore.readAccountsJson(context)
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<SavedAccount>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val uid = o.optString("userId", "").trim()
                if (uid.isEmpty()) continue
                out.add(
                    SavedAccount(
                        userId = uid,
                        email = o.optString("email", ""),
                        name = o.optString("name", "Usuario Nexus"),
                        avatarUrl = o.optString("avatarUrl", ""),
                        esVip = o.optBoolean("esVip", false),
                        isGodMode = o.optBoolean("isGodMode", false),
                        accessToken = o.optString("accessToken", ""),
                        refreshToken = o.optString("refreshToken", ""),
                        expiresAtMs = o.optLong("expiresAtMs", 0L),
                        needsReauth = o.optBoolean("needsReauth", false)
                    )
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    @Synchronized
    private fun persistSavedAccounts(context: Context, list: List<SavedAccount>) {
        val arr = JSONArray()
        for (a in list) {
            arr.put(
                JSONObject()
                    .put("userId", a.userId)
                    .put("email", a.email)
                    .put("name", a.name)
                    .put("avatarUrl", a.avatarUrl)
                    .put("esVip", a.esVip)
                    .put("isGodMode", a.isGodMode)
                    .put("accessToken", a.accessToken)
                    .put("refreshToken", a.refreshToken)
                    .put("expiresAtMs", a.expiresAtMs)
                    .put("needsReauth", a.needsReauth)
            )
        }
        SecureTokenStore.saveAccountsJson(context, arr.toString())
    }

    @Synchronized
    private fun upsertSavedAccount(context: Context, account: SavedAccount) {
        if (account.userId.isBlank()) return
        val current = listSavedAccounts(context).toMutableList()
        val idx = current.indexOfFirst { it.userId == account.userId }
        if (idx >= 0) {
            current[idx] = account
        } else {
            current.add(account)
        }
        persistSavedAccounts(context, current)
    }

    @Synchronized
    private fun markAccountNeedsReauth(context: Context, userId: String) {
        if (userId.isBlank()) return
        val current = listSavedAccounts(context).toMutableList()
        val idx = current.indexOfFirst { it.userId == userId }
        if (idx >= 0) {
            val prev = current[idx]
            current[idx] = prev.copy(
                accessToken = "",
                refreshToken = "",
                expiresAtMs = 0L,
                needsReauth = true
            )
            persistSavedAccounts(context, current)
        }
    }

    @JvmStatic
    fun maxAccountsAllowed(context: Context): Int {
        val hasAnyVip = isVipCached(context) ||
            isGodModeCached(context) ||
            listSavedAccounts(context).any { it.esVip || it.isGodMode }
        return if (hasAnyVip) VIP_MAX_ACCOUNTS else FREE_MAX_ACCOUNTS
    }

    @JvmStatic
    fun canAddAnotherAccount(context: Context): Boolean {
        return listSavedAccounts(context).size < maxAccountsAllowed(context)
    }

    @JvmStatic
    fun cachedAccountForOffline(context: Context): VipStatusState.Loaded? {
        val activeUid = currentUserId(context)
        if (activeUid.isBlank()) return null
        val saved = listSavedAccounts(context)
        val pick = saved.firstOrNull { it.userId == activeUid } ?: return null
        if (pick.needsReauth && !hasSession(context)) return null
        return VipStatusState.Loaded(
            VipAccountInfo(
                userId = pick.userId,
                name = pick.name.ifBlank { pick.email.substringBefore('@').ifBlank { "Usuario Nexus" } },
                email = pick.email,
                esVip = pick.esVip,
                isGodMode = pick.isGodMode,
                vipPlan = NexusVipEntitlements.PLAN_NAME,
                avatarUrl = pick.avatarUrl,
                preferredLanguage = preferredLanguage(context),
                username = cachedUsername(context),
                displayName = cachedDisplayName(context).ifBlank { pick.name },
                nickname = cachedNickname(context)
            )
        )
    }

    fun switchToAccount(context: Context, userId: String): Result<VipStatusState> = runCatching {
        val target = listSavedAccounts(context).firstOrNull { it.userId == userId }
            ?: throw IllegalStateException("No se encontró esa cuenta guardada en este dispositivo.")
        if (target.needsReauth || (target.accessToken.isBlank() && target.refreshToken.isBlank())) {
            throw IllegalStateException("Esta sesión requiere volver a escribir tu contraseña (${target.email}).")
        }
        val remSec = ((target.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(DEFAULT_EXPIRES_IN_SEC)
        saveTokens(context, target.accessToken, target.refreshToken, remSec, target.userId)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_USER_ID, target.userId)
            .putString(KEY_USER_NAME, target.name)
            .putString(KEY_DISPLAY_NAME, target.name)
            .putString(KEY_USER_EMAIL, target.email)
            .putString(KEY_AVATAR_URL, target.avatarUrl)
            .commit()
        saveCachedState(context, esVip = target.esVip || target.isGodMode, isGodMode = target.isGodMode, lastTx = "")
        readVipStatus(context).getOrElse {
            cachedAccountForOffline(context) ?: throw it
        }
    }

    fun removeSavedAccount(context: Context, userId: String): Result<VipStatusState> = runCatching {
        val cleanUid = userId.trim()
        val currentActive = currentUserId(context)
        val existing = listSavedAccounts(context)
        val target = existing.firstOrNull { it.userId == cleanUid }
        if (target != null && target.refreshToken.isNotBlank()) {
            val cfg = getConfig(context)
            runCatching {
                httpJson(
                    url = "${cfg.authUrl}/signout",
                    method = "POST",
                    token = target.accessToken.ifBlank { null },
                    bodyJson = JSONObject().put("refreshToken", target.refreshToken).put("all", false).toString()
                )
            }
        }
        val remaining = existing.filterNot { it.userId == cleanUid }
        persistSavedAccounts(context, remaining)
        if (currentActive == cleanUid) {
            clearTokens(context)
            val next = remaining.firstOrNull { !it.needsReauth && (it.accessToken.isNotBlank() || it.refreshToken.isNotBlank()) }
            if (next != null) {
                return@runCatching switchToAccount(context, next.userId).getOrElse { VipStatusState.SignedOut }
            }
            return@runCatching VipStatusState.SignedOut
        }
        readVipStatus(context).getOrElse {
            cachedAccountForOffline(context) ?: VipStatusState.SignedOut
        }
    }

    @JvmStatic
    fun currentUserDisplayName(context: Context): String {
        val cached = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .getString(KEY_USER_NAME, "").orEmpty()
        if (cached.isNotBlank()) return cached
        return runCatching { Profiles.current()?.name.orEmpty() }.getOrDefault("").ifBlank { "Usuario Nexus" }
    }

    @JvmStatic
    fun preferredLanguageRaw(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .getString(KEY_PREFERRED_LANGUAGE, "").orEmpty().trim()
    }

    @JvmStatic
    fun preferredLanguage(context: Context): String {
        val saved = preferredLanguageRaw(context)
        return saved.ifBlank { "es" }
    }

    @JvmStatic
    fun avatarUrl(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .getString(KEY_AVATAR_URL, "").orEmpty().trim()
    }

    @JvmStatic
    fun cachedUsername(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .getString(KEY_USERNAME, "").orEmpty().trim()
    }

    @JvmStatic
    fun cachedDisplayName(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .getString(KEY_DISPLAY_NAME, "").orEmpty().trim()
    }

    @JvmStatic
    fun cachedNickname(context: Context): String {
        return context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .getString(KEY_NICKNAME, "").orEmpty().trim()
    }

    /** Normalizes @usuario (strips leading @, trims, lowercases) and validates [a-z0-9_]{3,20}. */
    @JvmStatic
    fun normalizeAndValidateUsername(raw: String): Result<String> {
        val cleaned = raw.trim().removePrefix("@").lowercase(java.util.Locale.ROOT)
        if (cleaned.isEmpty()) return Result.success("")
        if (!USERNAME_REGEX.matches(cleaned)) {
            return Result.failure(
                IllegalArgumentException("El @usuario debe tener entre 3 y 20 caracteres (solo letras minúsculas, números o guion bajo).")
            )
        }
        return Result.success(cleaned)
    }

    /** Validates optional integer age (1..120). */
    @JvmStatic
    fun parseAndValidateAge(raw: String): Result<Int?> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Result.success(null)
        val parsed = trimmed.toIntOrNull()
            ?: return Result.failure(IllegalArgumentException("La edad debe ser un número entero válido."))
        if (parsed < 1 || parsed > 120) {
            return Result.failure(IllegalArgumentException("La edad debe estar entre 1 y 120 años."))
        }
        return Result.success(parsed)
    }

    /** Validates optional avatar URL (must start with http:// or https://). */
    @JvmStatic
    fun validateAvatarUrl(raw: String): Result<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return Result.success("")
        val lower = trimmed.lowercase(java.util.Locale.ROOT)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
            return Result.failure(IllegalArgumentException("El enlace de foto debe empezar con http:// o https://"))
        }
        return Result.success(trimmed)
    }

    /** Maps Hasura/Postgres unique constraint errors to a clear Spanish message. */
    @JvmStatic
    fun mapProfileUpdateError(rawMessage: String): String {
        val lower = rawMessage.lowercase(java.util.Locale.ROOT)
        return if (
            lower.contains("uniqueness violation") ||
            lower.contains("duplicate key") ||
            lower.contains("23505") ||
            (lower.contains("unique") && lower.contains("username"))
        ) {
            DUPLICATE_USERNAME_MESSAGE
        } else {
            rawMessage.ifBlank { "No se pudo guardar tu perfil en Nexus OS." }
        }
    }

    /** Builds the strict GraphQL mutation payload containing ONLY role-allowed columns. */
    internal fun buildProfileUpdatePayload(
        userId: String,
        username: String,
        displayName: String,
        nickname: String,
        age: Int?,
        description: String,
        avatarUrl: String,
        preferredLanguage: String
    ): String {
        val setObj = JSONObject()
            .put("username", if (username.isEmpty()) JSONObject.NULL else username)
            .put("display_name", if (displayName.isEmpty()) JSONObject.NULL else displayName)
            .put("nickname", if (nickname.isEmpty()) JSONObject.NULL else nickname)
            .put("age", age ?: JSONObject.NULL)
            .put("description", if (description.isEmpty()) JSONObject.NULL else description)
            .put("avatar_url", if (avatarUrl.isEmpty()) JSONObject.NULL else avatarUrl)
            .put("preferred_language", preferredLanguage)

        val vars = JSONObject()
            .put("userId", userId)
            .put("set", setObj)

        val mutation = """
            mutation UpdateMyPublicProfile(${'$'}userId: uuid!, ${'$'}set: public_profile_set_input!) {
              update_public_profile(
                where: { user_id: { _eq: ${'$'}userId } }
                _set: ${'$'}set
              ) {
                affected_rows
                returning {
                  id
                  user_id
                  esVIP
                  username
                  display_name
                  nickname
                  age
                  description
                  avatar_url
                  preferred_language
                }
              }
            }
        """.trimIndent()
        return JSONObject()
            .put("query", mutation)
            .put("variables", vars)
            .toString()
    }

    @JvmStatic
    fun graphqlWsUrl(context: Context): String {
        val gql = getConfig(context).graphqlUrl
        if (gql == DEFAULT_GRAPHQL_URL) return DEFAULT_GRAPHQL_WS_URL
        val wsBase = when {
            gql.startsWith("https://") -> "wss://" + gql.removePrefix("https://")
            gql.startsWith("http://") -> "ws://" + gql.removePrefix("http://")
            else -> gql
        }.trimEnd('/')
        return if (wsBase.endsWith("/graphql")) wsBase else "$wsBase/graphql"
    }

    private fun saveTokens(
        context: Context,
        accessToken: String,
        refreshToken: String,
        expiresInSec: Long = DEFAULT_EXPIRES_IN_SEC,
        userId: String = ""
    ): Long {
        val safeExpSec = if (expiresInSec > 60L) expiresInSec else DEFAULT_EXPIRES_IN_SEC
        val expiresAtMs = System.currentTimeMillis() + (safeExpSec * 1000L)
        SecureTokenStore.save(context, accessToken, refreshToken, expiresAtMs, userId)
        val waitMs = (safeExpSec * 1000L) - REFRESH_LEAD_TIME_MS
        scheduleRefreshIn(context, waitMs.coerceAtLeast(MIN_REFRESH_DELAY_MS))
        return expiresAtMs
    }

    private fun clearLocalProfileCache(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_USER_ID)
            .remove(KEY_USER_NAME)
            .remove(KEY_USER_EMAIL)
            .remove(KEY_USERNAME)
            .remove(KEY_DISPLAY_NAME)
            .remove(KEY_NICKNAME)
            .remove(KEY_AGE)
            .remove(KEY_DESCRIPTION)
            .remove(KEY_PROFILE_ID)
            .remove(KEY_PROFILE_MISSING)
            .remove(KEY_AVATAR_URL)
            .remove(KEY_PREFERRED_LANGUAGE)
            .commit()
    }

    private fun clearTokens(context: Context) {
        cancelScheduledRefresh()
        SecureTokenStore.clear(context)
        context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .remove(KEY_TOKEN_EXPIRY)
            .remove(KEY_USER_ID)
            .commit()
        clearLocalProfileCache(context)
        saveCachedState(context, esVip = false, isGodMode = false, lastTx = "")
    }

    private fun saveCachedState(context: Context, esVip: Boolean, isGodMode: Boolean, lastTx: String) {
        context.applicationContext.getSharedPreferences(PREFS_CACHE, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VIP_CACHED, esVip)
            .putBoolean(KEY_GOD_MODE_CACHED, isGodMode)
            .putString(KEY_LAST_ORDER, lastTx)
            .remove(KEY_VIP_EXPIRES)
            .apply()
        runCatching { NexusVipEntitlements.applyThemeToHomeConstants(context) }
    }

    @JvmStatic
    fun generateWalletQrBitmap(walletAddress: String, sizePx: Int = 512): Bitmap? {
        val clean = walletAddress.trim()
        if (clean.isEmpty()) return null
        return try {
            val hints = mapOf(
                EncodeHintType.MARGIN to 1,
                EncodeHintType.CHARACTER_SET to "UTF-8"
            )
            val matrix = QRCodeWriter().encode(clean, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val width = matrix.width
            val height = matrix.height
            val pixels = IntArray(width * height)
            for (y in 0 until height) {
                val offset = y * width
                for (x in 0 until width) {
                    pixels[offset + x] = if (matrix.get(x, y)) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply {
                setPixels(pixels, 0, width, 0, 0, width, height)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Error generando QR ZXing: ${t.message}")
            null
        }
    }

    fun readVipStatus(context: Context): Result<VipStatusState> = runCatching {
        val cfg = getConfig(context)
        if (!cfg.isConfigured) return@runCatching VipStatusState.Unconfigured

        var token = accessToken(context)
        if (token.isBlank()) {
            when (val refreshRes = refreshSessionBlocking(context)) {
                is RefreshOutcome.Refreshed -> token = refreshRes.accessToken
                RefreshOutcome.InvalidToken, RefreshOutcome.NoRefreshToken -> {
                    saveCachedState(context, esVip = false, isGodMode = false, lastTx = "")
                    return@runCatching VipStatusState.SignedOut
                }
                is RefreshOutcome.TransientError -> {
                    throw IOException(refreshRes.message)
                }
            }
        }

        var userResp = httpJson(
            url = "${cfg.authUrl}/user",
            method = "GET",
            token = token,
            bodyJson = null
        )
        if (userResp.code == 401 || userResp.code == 403) {
            when (val refreshRes = refreshSessionBlocking(context)) {
                is RefreshOutcome.Refreshed -> {
                    token = refreshRes.accessToken
                    userResp = httpJson(
                        url = "${cfg.authUrl}/user",
                        method = "GET",
                        token = token,
                        bodyJson = null
                    )
                }
                RefreshOutcome.InvalidToken, RefreshOutcome.NoRefreshToken -> {
                    return@runCatching VipStatusState.SignedOut
                }
                is RefreshOutcome.TransientError -> {
                    throw IOException(refreshRes.message)
                }
            }
        }

        if (userResp.code == 401 || userResp.code == 403) {
            val uid = currentUserId(context)
            if (uid.isNotBlank()) markAccountNeedsReauth(context, uid)
            clearTokens(context)
            notifySessionExpired()
            return@runCatching VipStatusState.SignedOut
        }
        if (!userResp.isSuccess) {
            throw IOException(extractErrorMessage(userResp.body, "Error consultando sesión Nexus OS (${userResp.code})"))
        }

        val userObj = JSONObject(userResp.body)
        val userId = userObj.optString("id", "").trim()
        val email = userObj.optString("email", "").trim()
        val authDisplayName = userObj.optString("displayName", "")
            .ifBlank { userObj.optJSONObject("metadata")?.optString("displayName", "").orEmpty() }
            .ifBlank { email.substringBefore('@').ifBlank { "Usuario Nexus" } }

        // Si cambió de cuenta (distinto user_id), limpiar caché local del perfil anterior
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        val previousUserId = prefs.getString(KEY_USER_ID, "").orEmpty().trim()
        if (previousUserId.isNotEmpty() && previousUserId != userId) {
            clearLocalProfileCache(context)
        }

        // Lectura estricta por GraphQL de la fila única de public_profile (NUNCA insertar/borrar)
        var esVip = false
        var profileId = ""
        var remoteUsername = ""
        var remoteDisplayName = ""
        var remoteNickname = ""
        var remoteAge: Int? = null
        var remoteDescription = ""
        var remoteAvatarUrl = ""
        var remotePreferredLang = ""
        var profileMissing = true

        val vars = JSONObject().put("userId", userId)
        val fullQuery = JSONObject()
            .put(
                "query",
                "query GetMyProfile(\$userId: uuid!) { public_profile(where: { user_id: { _eq: \$userId } }) { id user_id esVIP username display_name nickname age description avatar_url preferred_language } }"
            )
            .put("variables", vars)
            .toString()
        var gqlResp = authorizedHttpJson(context, cfg.graphqlUrl, "POST", fullQuery)
        if (gqlResp.code == 401 || gqlResp.code == 403) {
            val uid = currentUserId(context)
            if (uid.isNotBlank()) markAccountNeedsReauth(context, uid)
            clearTokens(context)
            notifySessionExpired()
            return@runCatching VipStatusState.SignedOut
        }
        var gqlRoot = if (gqlResp.isSuccess) JSONObject(gqlResp.body) else JSONObject()
        if (!gqlResp.isSuccess || gqlRoot.optJSONArray("errors") != null) {
            val basicQuery = JSONObject()
                .put("query", "query GetMyProfile(\$userId: uuid!) { public_profile(where: { user_id: { _eq: \$userId } }) { id user_id esVIP avatar_url preferred_language } }")
                .put("variables", vars)
                .toString()
            gqlResp = authorizedHttpJson(context, cfg.graphqlUrl, "POST", basicQuery)
            gqlRoot = if (gqlResp.isSuccess) JSONObject(gqlResp.body) else JSONObject()
        }
        val rows = gqlRoot.optJSONObject("data")?.optJSONArray("public_profile")
        if (rows != null && rows.length() > 0) {
            val row = rows.optJSONObject(0)
            if (row != null) {
                profileMissing = false
                profileId = row.optString("id", "")
                esVip = row.optBoolean("esVIP", false)
                remoteUsername = if (row.isNull("username")) "" else row.optString("username", "").trim().removePrefix("@")
                remoteDisplayName = if (row.isNull("display_name")) "" else row.optString("display_name", "").trim()
                remoteNickname = if (row.isNull("nickname")) "" else row.optString("nickname", "").trim()
                remoteAge = if (row.isNull("age")) null else row.optInt("age", -1).takeIf { it in 1..120 }
                remoteDescription = if (row.isNull("description")) "" else row.optString("description", "").trim()
                remoteAvatarUrl = if (row.isNull("avatar_url")) "" else Profiles.normalizePhotoUrl(row.optString("avatar_url", ""))
                remotePreferredLang = if (row.isNull("preferred_language")) "" else row.optString("preferred_language", "").trim()
            }
        }

        val effDisplayName = remoteDisplayName.ifBlank { authDisplayName }
        val effAvatar = remoteAvatarUrl.ifBlank { avatarUrl(context) }
        val effLang = remotePreferredLang.ifBlank { preferredLanguage(context) }
        if (userId.isNotBlank()) SecureTokenStore.saveUserId(context, userId)
        prefs.edit()
            .putString(KEY_USER_ID, userId)
            .putString(KEY_USER_NAME, effDisplayName)
            .putString(KEY_DISPLAY_NAME, remoteDisplayName)
            .putString(KEY_USERNAME, remoteUsername)
            .putString(KEY_NICKNAME, remoteNickname)
            .putString(KEY_DESCRIPTION, remoteDescription)
            .putString(KEY_PROFILE_ID, profileId)
            .putBoolean(KEY_PROFILE_MISSING, profileMissing)
            .putString(KEY_USER_EMAIL, email)
            .putString(KEY_AVATAR_URL, effAvatar)
            .apply {
                if (remoteAge != null) putInt(KEY_AGE, remoteAge) else remove(KEY_AGE)
                if (remotePreferredLang.isNotBlank()) putString(KEY_PREFERRED_LANGUAGE, remotePreferredLang)
            }
            .commit()

        if (effAvatar.isNotBlank()) {
            runCatching {
                val cur = Profiles.current()
                if (cur.photoPath != effAvatar) {
                    Profiles.updatePhotoUrl(cur.id, effAvatar)
                }
            }
        }

        // Confirmacion del backend para Panel Modo Dios (solo si ADMIN_EMAILS lo autoriza)
        val backendAdminAuthorized = checkAdminAuthorizationWithBackend(cfg, token)
        val effectiveVip = esVip || backendAdminAuthorized
        saveCachedState(context, esVip = effectiveVip, isGodMode = backendAdminAuthorized, lastTx = "")

        val tokenBundle = SecureTokenStore.read(context)
        if (userId.isNotBlank()) {
            upsertSavedAccount(
                context,
                SavedAccount(
                    userId = userId,
                    email = email,
                    name = effDisplayName,
                    avatarUrl = effAvatar,
                    esVip = esVip,
                    isGodMode = backendAdminAuthorized,
                    accessToken = tokenBundle.accessToken.ifBlank { token },
                    refreshToken = tokenBundle.refreshToken,
                    expiresAtMs = tokenBundle.expiresAtMs,
                    needsReauth = false
                )
            )
        }

        val profileCode = runCatching { Profiles.current()?.userId.orEmpty() }.getOrDefault("")
        VipStatusState.Loaded(
            VipAccountInfo(
                userId = userId,
                name = effDisplayName,
                email = email,
                esVip = esVip,
                profileId = profileId,
                profileCode = profileCode,
                isGodMode = backendAdminAuthorized,
                vipPlan = NexusVipEntitlements.PLAN_NAME,
                avatarUrl = effAvatar,
                preferredLanguage = effLang,
                username = remoteUsername,
                displayName = remoteDisplayName,
                nickname = remoteNickname,
                age = remoteAge,
                description = remoteDescription,
                profileMissing = profileMissing
            )
        )
    }

    fun updatePublicProfile(
        context: Context,
        input: ProfileEditInput
    ): Result<VipAccountInfo> = runCatching {
        val cfg = getConfig(context)
        var token = accessToken(context)
        if (token.isBlank()) {
            when (val r = refreshSessionBlocking(context)) {
                is RefreshOutcome.Refreshed -> token = r.accessToken
                else -> throw IllegalStateException("Inicia sesión para actualizar tu perfil.")
            }
        }

        val uid = currentUserId(context)
        if (uid.isBlank()) throw IllegalStateException("No se encontró tu usuario autenticado. Recarga tu cuenta.")

        val cleanUsername = normalizeAndValidateUsername(input.username).getOrThrow()
        val cleanDisplayName = input.displayName.trim().take(80)
        val cleanNickname = input.nickname.trim().take(50)
        val cleanAge = parseAndValidateAge(input.ageText).getOrThrow()
        val cleanDescription = input.description.trim().take(500)
        val cleanAvatar = validateAvatarUrl(input.avatarUrl).getOrThrow()
        val cleanLang = input.preferredLanguage.trim().lowercase(java.util.Locale.ROOT).take(10).ifEmpty { "es" }

        val payload = buildProfileUpdatePayload(
            userId = uid,
            username = cleanUsername,
            displayName = cleanDisplayName,
            nickname = cleanNickname,
            age = cleanAge,
            description = cleanDescription,
            avatarUrl = cleanAvatar,
            preferredLanguage = cleanLang
        )

        var resp = httpJson(url = cfg.graphqlUrl, method = "POST", token = token, bodyJson = payload)
        if (resp.code == 401 || resp.code == 403) {
            when (val r = refreshSessionBlocking(context)) {
                is RefreshOutcome.Refreshed -> {
                    token = r.accessToken
                    resp = httpJson(url = cfg.graphqlUrl, method = "POST", token = token, bodyJson = payload)
                }
                else -> throw IOException("Tu sesión expiró. Inicia sesión de nuevo.")
            }
        }
        if (!resp.isSuccess) {
            val rawErr = extractErrorMessage(resp.body, "No se pudo guardar en Nexus OS (${resp.code}).")
            throw IOException(mapProfileUpdateError(rawErr))
        }
        val root = JSONObject(resp.body.ifBlank { "{}" })
        val errs = root.optJSONArray("errors")
        if (errs != null && errs.length() > 0) {
            val msg = errs.optJSONObject(0)?.optString("message", "Error actualizando perfil")
                ?: "Error actualizando perfil"
            throw IOException(mapProfileUpdateError(msg))
        }

        val upd = root.optJSONObject("data")?.optJSONObject("update_public_profile")
        val affected = upd?.optInt("affected_rows", 0) ?: 0
        if (affected == 0) {
            throw IOException("No se encontró tu fila de perfil en el servidor. Pulsa Actualizar para reintentar.")
        }

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_USERNAME, cleanUsername)
            .putString(KEY_DISPLAY_NAME, cleanDisplayName)
            .putString(KEY_USER_NAME, cleanDisplayName.ifBlank { currentUserDisplayName(context) })
            .putString(KEY_NICKNAME, cleanNickname)
            .putString(KEY_DESCRIPTION, cleanDescription)
            .putString(KEY_PREFERRED_LANGUAGE, cleanLang)
            .putString(KEY_AVATAR_URL, cleanAvatar)
            .putBoolean(KEY_PROFILE_MISSING, false)
            .apply {
                if (cleanAge != null) putInt(KEY_AGE, cleanAge) else remove(KEY_AGE)
            }
            .apply()

        runCatching {
            val cur = Profiles.current()
            Profiles.updatePhotoUrl(cur.id, cleanAvatar)
        }

        when (val st = readVipStatus(context).getOrNull()) {
            is VipStatusState.Loaded -> st.account
            else -> VipAccountInfo(
                userId = uid,
                name = cleanDisplayName.ifBlank { currentUserDisplayName(context) },
                email = prefs.getString(KEY_USER_EMAIL, "").orEmpty(),
                esVip = isVipCached(context),
                isGodMode = isGodModeCached(context),
                profileId = prefs.getString(KEY_PROFILE_ID, "").orEmpty(),
                avatarUrl = cleanAvatar,
                preferredLanguage = cleanLang,
                username = cleanUsername,
                displayName = cleanDisplayName,
                nickname = cleanNickname,
                age = cleanAge,
                description = cleanDescription,
                profileMissing = false
            )
        }
    }

    fun updateProfilePreferences(
        context: Context,
        preferredLanguage: String,
        avatarUrl: String
    ): Result<VipAccountInfo> {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        val existingAge = if (prefs.contains(KEY_AGE)) prefs.getInt(KEY_AGE, 0).takeIf { it > 0 }?.toString().orEmpty() else ""
        return updatePublicProfile(
            context,
            ProfileEditInput(
                username = prefs.getString(KEY_USERNAME, "").orEmpty(),
                displayName = prefs.getString(KEY_DISPLAY_NAME, "").orEmpty(),
                nickname = prefs.getString(KEY_NICKNAME, "").orEmpty(),
                ageText = existingAge,
                description = prefs.getString(KEY_DESCRIPTION, "").orEmpty(),
                avatarUrl = avatarUrl,
                preferredLanguage = preferredLanguage
            )
        )
    }

    private fun checkAdminAuthorizationWithBackend(cfg: NhostServerConfig, token: String): Boolean {
        return try {
            val resp = httpJson(
                url = "${cfg.functionsUrl}/admin-manage-vip",
                method = "POST",
                token = token,
                bodyJson = JSONObject().put("action", "check").toString()
            )
            if (!resp.isSuccess) return false
            val json = JSONObject(resp.body)
            json.optBoolean("success", false) && json.optBoolean("authorized", false)
        } catch (_: Throwable) {
            false
        }
    }

    fun signIn(context: Context, email: String, password: String): Result<VipStatusState> = runCatching {
        val cfg = getConfig(context)
        val cleanEmail = email.trim()
        if (cleanEmail.isEmpty() || password.length < 6) {
            throw IllegalArgumentException("Ingresa correo y contraseña válidos.")
        }
        val prevBundle = SecureTokenStore.read(context)
        val prevVip = isVipCached(context)
        val prevGod = isGodModeCached(context)
        val existing = listSavedAccounts(context)
        val payload = JSONObject()
            .put("email", cleanEmail)
            .put("password", password)
            .toString()
        val resp = httpJson(
            url = "${cfg.authUrl}/signin/email-password",
            method = "POST",
            token = null,
            bodyJson = payload
        )
        if (!resp.isSuccess) {
            throw IOException(extractErrorMessage(resp.body, "Correo o contraseña incorrectos (${resp.code})."))
        }
        val parsedNew = extractTokenInfo(resp.body)
            ?: throw IOException("El servidor Nexus OS no devolvió un token de sesión válido.")
        val newUid = parsedNew.userId
        val alreadySaved = newUid.isNotBlank() && existing.any { it.userId == newUid }

        val safeExpSec = if (parsedNew.expiresInSec > 60L) parsedNew.expiresInSec else DEFAULT_EXPIRES_IN_SEC
        saveTokens(context, parsedNew.accessToken, parsedNew.refreshToken, safeExpSec, newUid)
        val loaded = readVipStatus(context).getOrThrow()

        if (!alreadySaved && loaded is VipStatusState.Loaded) {
            val acc = loaded.account
            val hasAnyVip = prevVip || prevGod || acc.esVip || acc.isGodMode ||
                existing.any { it.esVip || it.isGodMode }
            val limit = if (hasAnyVip) VIP_MAX_ACCOUNTS else FREE_MAX_ACCOUNTS
            if (existing.size >= limit) {
                // Revert newly added account and restore previous active session intact
                val withoutNew = listSavedAccounts(context).filterNot { it.userId == acc.userId }
                persistSavedAccounts(context, withoutNew)
                restorePreviousSession(context, prevBundle, prevVip, prevGod)
                throw IllegalStateException(
                    if (hasAnyVip) {
                        "Has alcanzado el límite de 5 cuentas en este dispositivo. Quita una cuenta antes de añadir otra."
                    } else {
                        "El Plan Gratis permite 1 cuenta en este dispositivo. Activa Nexus VIP para guardar hasta 5 cuentas."
                    }
                )
            }
        }
        loaded
    }

    fun signUp(context: Context, name: String, email: String, password: String): Result<VipStatusState> = runCatching {
        val cfg = getConfig(context)
        val cleanEmail = email.trim()
        val cleanName = name.trim().ifEmpty { cleanEmail.substringBefore('@') }
        if (cleanEmail.isEmpty() || !cleanEmail.contains('@')) {
            throw IllegalArgumentException("Ingresa un correo electrónico válido.")
        }
        if (password.length < 8) {
            throw IllegalArgumentException("La contraseña debe tener al menos 8 caracteres.")
        }
        val existing = listSavedAccounts(context)
        val limit = maxAccountsAllowed(context)
        if (existing.size >= limit) {
            throw IllegalStateException(
                if (limit >= VIP_MAX_ACCOUNTS) {
                    "Has alcanzado el límite de 5 cuentas en este dispositivo. Quita una cuenta antes de crear otra."
                } else {
                    "El Plan Gratis permite 1 cuenta en este dispositivo. Activa Nexus VIP para guardar hasta 5 cuentas."
                }
            )
        }
        val payload = JSONObject()
            .put("email", cleanEmail)
            .put("password", password)
            .put("options", JSONObject().put("displayName", cleanName))
            .toString()
        val resp = httpJson(
            url = "${cfg.authUrl}/signup/email-password",
            method = "POST",
            token = null,
            bodyJson = payload
        )
        if (!resp.isSuccess) {
            throw IOException(extractErrorMessage(resp.body, "No se pudo registrar la cuenta (${resp.code})."))
        }
        val token = extractAndPersistTokens(context, resp.body)
        if (token == null || token.first.isBlank()) {
            return@runCatching signIn(context, cleanEmail, password).getOrElse {
                throw IOException("Cuenta creada. Verifica tu correo electrónico y luego inicia sesión.")
            }
        }
        readVipStatus(context).getOrThrow()
    }

    fun signOut(context: Context): Result<VipStatusState> = runCatching {
        val activeUid = currentUserId(context)
        val cfg = getConfig(context)
        val bundle = SecureTokenStore.read(context)
        if (bundle.refreshToken.isNotBlank()) {
            runCatching {
                httpJson(
                    url = "${cfg.authUrl}/signout",
                    method = "POST",
                    token = bundle.accessToken.ifBlank { null },
                    bodyJson = JSONObject().put("refreshToken", bundle.refreshToken).put("all", false).toString()
                )
            }
        }
        if (activeUid.isNotBlank()) {
            val remaining = listSavedAccounts(context).filterNot { it.userId == activeUid }
            persistSavedAccounts(context, remaining)
        }
        clearTokens(context)
        VipStatusState.SignedOut
    }

    private fun restorePreviousSession(
        context: Context,
        prevBundle: SecureTokenStore.TokenBundle,
        prevVip: Boolean,
        prevGod: Boolean
    ) {
        if (prevBundle.accessToken.isNotBlank() || prevBundle.refreshToken.isNotBlank()) {
            val remSec = ((prevBundle.expiresAtMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(DEFAULT_EXPIRES_IN_SEC)
            saveTokens(context, prevBundle.accessToken, prevBundle.refreshToken, remSec, prevBundle.userId)
            val prevSaved = listSavedAccounts(context).firstOrNull { it.userId == prevBundle.userId }
            if (prevSaved != null) {
                context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_USER_ID, prevSaved.userId)
                    .putString(KEY_USER_NAME, prevSaved.name)
                    .putString(KEY_DISPLAY_NAME, prevSaved.name)
                    .putString(KEY_USER_EMAIL, prevSaved.email)
                    .putString(KEY_AVATAR_URL, prevSaved.avatarUrl)
                    .commit()
            }
            saveCachedState(context, esVip = prevVip, isGodMode = prevGod, lastTx = "")
        } else {
            clearTokens(context)
        }
    }

    fun verifyPayment(context: Context, txHash: String): Result<VerifyPaymentResult> = runCatching {
        val cfg = getConfig(context)
        if (!hasSession(context)) {
            throw IllegalStateException("Inicia sesión en tu cuenta antes de verificar tu pago.")
        }
        val cleanTx = txHash.trim()
        if (!TX_HASH_REGEX.matches(cleanTx)) {
            return@runCatching VerifyPaymentResult(
                success = false,
                message = "TxHash inválido. Debe iniciar con 0x y tener 64 caracteres hexadecimales."
            )
        }
        val resp = authorizedHttpJson(
            context = context,
            url = "${cfg.functionsUrl}/verify-payment",
            method = "POST",
            bodyJson = JSONObject().put("txHash", cleanTx).toString()
        )
        val json = JSONObject(resp.body.ifBlank { "{}" })
        val ok = json.optBoolean("success", false)
        val msg = json.optString("message", if (ok) "VIP activado" else "No se pudo verificar la transacción.")
        val wallet = json.optString("recipientWallet", NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET)
        if (ok) {
            saveCachedState(context, esVip = true, isGodMode = isGodModeCached(context), lastTx = cleanTx)
        }
        VerifyPaymentResult(
            success = ok,
            message = msg,
            esVip = ok || json.optBoolean("esVIP", false),
            txHash = json.optString("txHash", cleanTx),
            recipientWallet = wallet
        )
    }

    fun adminListProfiles(context: Context): Result<List<AdminVipTarget>> = runCatching {
        val cfg = getConfig(context)
        if (!hasSession(context)) throw IllegalStateException("Inicia sesión primero.")
        val resp = authorizedHttpJson(
            context = context,
            url = "${cfg.functionsUrl}/admin-manage-vip",
            method = "POST",
            bodyJson = JSONObject().put("action", "list").toString()
        )
        val json = JSONObject(resp.body.ifBlank { "{}" })
        if (!json.optBoolean("success", false)) {
            throw IllegalStateException(json.optString("message", "No autorizado"))
        }
        val arr = json.optJSONArray("profiles") ?: JSONArray()
        val list = ArrayList<AdminVipTarget>(arr.length())
        for (i in 0 until arr.length()) {
            val row = arr.optJSONObject(i) ?: continue
            list.add(parseAdminProfile(row, ""))
        }
        list
    }

    fun adminManageVip(context: Context, action: String, target: String): Result<AdminVipTarget> = runCatching {
        val cfg = getConfig(context)
        if (!hasSession(context)) throw IllegalStateException("Inicia sesión primero.")
        val cleanTarget = target.trim()
        if (cleanTarget.isEmpty()) {
            throw IllegalArgumentException("Ingresa un profile_id, user_id (UUID) o correo.")
        }
        val payload = JSONObject()
            .put("action", action)
            .put("target", cleanTarget)
            .apply {
                if (cleanTarget.contains('@')) put("email", cleanTarget)
            }
            .toString()
        val resp = authorizedHttpJson(
            context = context,
            url = "${cfg.functionsUrl}/admin-manage-vip",
            method = "POST",
            bodyJson = payload
        )
        val json = JSONObject(resp.body.ifBlank { "{}" })
        if (!json.optBoolean("success", false)) {
            throw IllegalStateException(json.optString("message", "Operación no autorizada"))
        }
        val msg = json.optString("message", "")
        val row = json.optJSONObject("profile") ?: JSONObject()
        parseAdminProfile(row, msg)
    }

    private fun parseAdminProfile(row: JSONObject, msg: String): AdminVipTarget {
        val rawTx = if (row.isNull("tx_hash")) "" else row.optString("tx_hash", "")
        return AdminVipTarget(
            userId = row.optString("user_id", ""),
            email = row.optString("email", ""),
            profileId = row.optString("id", ""),
            esVip = row.optBoolean("esVIP", false),
            txHash = rawTx,
            message = msg
        )
    }

    private data class ParsedTokenInfo(
        val accessToken: String,
        val refreshToken: String,
        val expiresInSec: Long,
        val userId: String
    )

    private fun extractTokenInfo(rawBody: String): ParsedTokenInfo? {
        return try {
            val root = JSONObject(rawBody)
            val session = root.optJSONObject("session") ?: root
            val access = session.optString("accessToken", "").trim()
            val refresh = session.optString("refreshToken", "").trim()
            val expiresIn = session.optLong("expiresIn", 0L)
                .takeIf { it > 0L }
                ?: session.optLong("accessTokenExpiresIn", DEFAULT_EXPIRES_IN_SEC)
                    .takeIf { it > 0L }
                ?: DEFAULT_EXPIRES_IN_SEC
            val userObj = session.optJSONObject("user") ?: root.optJSONObject("user")
            val userId = userObj?.optString("id", "").orEmpty().trim()
            if (access.isNotBlank()) {
                ParsedTokenInfo(access, refresh, expiresIn, userId)
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun extractAndPersistTokens(context: Context, rawBody: String): Pair<String, Long>? {
        val parsed = extractTokenInfo(rawBody) ?: return null
        val expiresAtMs = saveTokens(context, parsed.accessToken, parsed.refreshToken, parsed.expiresInSec, parsed.userId)
        return Pair(parsed.accessToken, expiresAtMs)
    }

    /** Executes an authenticated HTTP call, refreshing and retrying once on HTTP 401/403. */
    private fun authorizedHttpJson(
        context: Context,
        url: String,
        method: String,
        bodyJson: String?
    ): HttpResp {
        var token = accessToken(context)
        if (token.isBlank()) {
            when (val r = refreshSessionBlocking(context)) {
                is RefreshOutcome.Refreshed -> token = r.accessToken
                RefreshOutcome.InvalidToken, RefreshOutcome.NoRefreshToken -> return HttpResp(401, "{}")
                is RefreshOutcome.TransientError -> throw IOException(r.message)
            }
        }
        var resp = httpJson(url = url, method = method, token = token, bodyJson = bodyJson)
        if (resp.code == 401 || resp.code == 403) {
            when (val r = refreshSessionBlocking(context)) {
                is RefreshOutcome.Refreshed -> {
                    resp = httpJson(url = url, method = method, token = r.accessToken, bodyJson = bodyJson)
                }
                RefreshOutcome.InvalidToken, RefreshOutcome.NoRefreshToken -> return resp
                is RefreshOutcome.TransientError -> throw IOException(r.message)
            }
        }
        return resp
    }

    @JvmStatic
    fun refreshSessionBlocking(context: Context): RefreshOutcome {
        val appCtx = context.applicationContext
        val cfg = getConfig(appCtx)
        synchronized(refreshLock) {
            val current = SecureTokenStore.read(appCtx)
            if (current.refreshToken.isBlank()) {
                return RefreshOutcome.NoRefreshToken
            }
            return try {
                val body = JSONObject().put("refreshToken", current.refreshToken).toString()
                var resp = httpJson(
                    url = "${cfg.authUrl}/token/refresh",
                    method = "POST",
                    token = null,
                    bodyJson = body
                )
                // Standard Nhost v1 auth uses /token; fall back cleanly if /token/refresh returns 404
                if (resp.code == 404) {
                    resp = httpJson(
                        url = "${cfg.authUrl}/token",
                        method = "POST",
                        token = null,
                        bodyJson = body
                    )
                }
                when {
                    resp.isSuccess -> {
                        val saved = extractAndPersistTokens(appCtx, resp.body)
                        if (saved != null) {
                            val newBundle = SecureTokenStore.read(appCtx)
                            val uid = newBundle.userId.ifBlank { current.userId }
                            if (uid.isNotBlank()) {
                                val existingList = listSavedAccounts(appCtx).toMutableList()
                                val idx = existingList.indexOfFirst { it.userId == uid }
                                if (idx >= 0) {
                                    existingList[idx] = existingList[idx].copy(
                                        accessToken = newBundle.accessToken,
                                        refreshToken = newBundle.refreshToken,
                                        expiresAtMs = newBundle.expiresAtMs,
                                        needsReauth = false
                                    )
                                    persistSavedAccounts(appCtx, existingList)
                                }
                            }
                            RefreshOutcome.Refreshed(saved.first, saved.second)
                        } else {
                            RefreshOutcome.TransientError("Respuesta inválida al renovar la sesión.")
                        }
                    }
                    resp.code == 401 || resp.code == 403 -> {
                        val uid = current.userId.ifBlank { currentUserId(appCtx) }
                        if (uid.isNotBlank()) markAccountNeedsReauth(appCtx, uid)
                        clearTokens(appCtx)
                        notifySessionExpired()
                        RefreshOutcome.InvalidToken
                    }
                    else -> {
                        RefreshOutcome.TransientError(
                            extractErrorMessage(resp.body, "Error temporal renovando sesión (${resp.code}).")
                        )
                    }
                }
            } catch (t: Throwable) {
                RefreshOutcome.TransientError(t.message ?: "Sin conexión para renovar sesión.")
            }
        }
    }

    private data class HttpResp(val code: Int, val body: String) {
        val isSuccess: Boolean get() = code in 200..299
    }

    private fun httpJson(
        url: String,
        method: String,
        token: String?,
        bodyJson: String?
    ): HttpResp {
        return try {
            execHttp(url, method, token, bodyJson, Proxy.NO_PROXY)
        } catch (directErr: IOException) {
            if (Warp.state == Warp.State.ON && Warp.port > 0) {
                execHttp(url, method, token, bodyJson, Warp.proxyFor("nhost.run"))
            } else {
                throw directErr
            }
        }
    }

    private fun execHttp(
        url: String,
        method: String,
        token: String?,
        bodyJson: String?,
        proxy: Proxy
    ): HttpResp {
        val conn = Warp.connect(url, proxy, 10000, 15000)
        conn.requestMethod = method
        conn.setRequestProperty("Accept", "application/json")
        if (!token.isNullOrBlank()) {
            conn.setRequestProperty("Authorization", "Bearer $token")
        }
        if (bodyJson != null) {
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            conn.doOutput = true
            val bytes = bodyJson.toByteArray(StandardCharsets.UTF_8)
            conn.outputStream.use { os -> os.write(bytes) }
        }
        val code = conn.responseCode
        val stream: InputStream? = if (code >= 400) conn.errorStream else NetSpeedGuard.openDecodedStream(conn)
        val text = stream?.use { readAllUtf8(it) }.orEmpty()
        conn.disconnect()
        return HttpResp(code, text)
    }

    private fun readAllUtf8(ins: InputStream): String {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(4096)
        var n: Int
        while (ins.read(buf).also { n = it } >= 0) {
            if (n > 0) out.write(buf, 0, n)
        }
        return out.toString(StandardCharsets.UTF_8.name())
    }

    private fun extractErrorMessage(raw: String, fallback: String): String {
        return try {
            val obj = JSONObject(raw)
            obj.optString("message").ifBlank { fallback }
        } catch (_: Throwable) {
            fallback
        }
    }
}
