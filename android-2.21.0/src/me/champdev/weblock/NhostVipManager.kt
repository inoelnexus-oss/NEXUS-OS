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
    const val DEFAULT_FUNCTIONS_URL = "https://ttygwjniacijmdcrfgig.functions.eu-central-1.nhost.run/v1"

    private const val PREFS_NHOST = "nexus_nhost_vip_prefs"
    private const val PREFS_CACHE = "nexus_vip_prefs"

    private const val KEY_AUTH_URL = "nhost_auth_url"
    private const val KEY_GRAPHQL_URL = "nhost_graphql_url"
    private const val KEY_FUNCTIONS_URL = "nhost_functions_url"
    private const val KEY_ACCESS_TOKEN = "nhost_access_token"
    private const val KEY_REFRESH_TOKEN = "nhost_refresh_token"
    private const val KEY_LAUNCH_COUNTER = "nhost_login_prompt_launches"

    private const val KEY_VIP_CACHED = "es_vip_cached"
    private const val KEY_GOD_MODE_CACHED = "god_mode_cached"
    private const val KEY_VIP_EXPIRES = "vip_expires_at"
    private const val KEY_LAST_ORDER = "last_order_id"

    private val TX_HASH_REGEX = Regex("^0x[a-fA-F0-9]{64}$")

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
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        return !prefs.getString(KEY_ACCESS_TOKEN, "").isNullOrBlank()
    }

    @JvmStatic
    fun isLoginRequired(context: Context): Boolean = !hasSession(context)

    @JvmStatic
    fun accessToken(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        return prefs.getString(KEY_ACCESS_TOKEN, "").orEmpty()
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

    private fun saveTokens(context: Context, accessToken: String, refreshToken: String) {
        context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ACCESS_TOKEN, accessToken)
            .apply {
                if (refreshToken.isNotBlank()) putString(KEY_REFRESH_TOKEN, refreshToken)
            }
            .apply()
    }

    private fun clearTokens(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_ACCESS_TOKEN)
            .remove(KEY_REFRESH_TOKEN)
            .apply()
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
            val refreshed = tryRefreshToken(context, cfg)
            if (refreshed.isBlank()) {
                saveCachedState(context, esVip = false, isGodMode = false, lastTx = "")
                return@runCatching VipStatusState.SignedOut
            }
            token = refreshed
        }

        var userResp = httpJson(
            url = "${cfg.authUrl}/user",
            method = "GET",
            token = token,
            bodyJson = null
        )
        if (userResp.code == 401 || userResp.code == 403) {
            val refreshed = tryRefreshToken(context, cfg)
            if (refreshed.isNotBlank()) {
                token = refreshed
                userResp = httpJson(
                    url = "${cfg.authUrl}/user",
                    method = "GET",
                    token = token,
                    bodyJson = null
                )
            }
        }

        if (userResp.code == 401 || userResp.code == 403) {
            clearTokens(context)
            return@runCatching VipStatusState.SignedOut
        }
        if (!userResp.isSuccess) {
            throw IOException(extractErrorMessage(userResp.body, "Error consultando sesión Nexus OS (${userResp.code})"))
        }

        val userObj = JSONObject(userResp.body)
        val userId = userObj.optString("id", "").trim()
        val email = userObj.optString("email", "").trim()
        val displayName = userObj.optString("displayName", "")
            .ifBlank { userObj.optJSONObject("metadata")?.optString("displayName", "").orEmpty() }
            .ifBlank { email.substringBefore('@').ifBlank { "Usuario Nexus" } }

        // Lectura estricta por GraphQL de public_profile (rol user solo SELECT en su propia fila)
        var esVip = false
        var profileId = ""
        val gqlBody = JSONObject()
            .put(
                "query",
                "query ReadMyVipProfile { public_profile(limit: 1) { id user_id esVIP } }"
            )
            .toString()
        val gqlResp = httpJson(
            url = cfg.graphqlUrl,
            method = "POST",
            token = token,
            bodyJson = gqlBody
        )
        if (gqlResp.isSuccess) {
            val gqlRoot = JSONObject(gqlResp.body)
            val rows = gqlRoot.optJSONObject("data")?.optJSONArray("public_profile")
            if (rows != null && rows.length() > 0) {
                val row = rows.optJSONObject(0)
                if (row != null) {
                    profileId = row.optString("id", "")
                    esVip = row.optBoolean("esVIP", false)
                }
            }
        }

        // Confirmacion del backend para Panel Modo Dios (solo si ADMIN_EMAILS lo autoriza)
        val backendAdminAuthorized = checkAdminAuthorizationWithBackend(cfg, token)
        val effectiveVip = esVip || backendAdminAuthorized
        saveCachedState(context, esVip = effectiveVip, isGodMode = backendAdminAuthorized, lastTx = "")

        val profileCode = runCatching { Profiles.current()?.userId.orEmpty() }.getOrDefault("")
        VipStatusState.Loaded(
            VipAccountInfo(
                userId = userId,
                name = displayName,
                email = email,
                esVip = esVip,
                profileId = profileId,
                profileCode = profileCode,
                isGodMode = backendAdminAuthorized,
                vipPlan = NexusVipEntitlements.PLAN_NAME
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
        extractAndPersistTokens(context, resp.body)
            ?: throw IOException("El servidor Nexus OS no devolvió un token de sesión válido.")
        readVipStatus(context).getOrThrow()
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
        if (token.isNullOrBlank()) {
            // Si Nhost requiere verificación de correo antes de emitir sesión, intentar sign-in directo
            return@runCatching signIn(context, cleanEmail, password).getOrElse {
                throw IOException("Cuenta creada. Verifica tu correo electrónico y luego inicia sesión.")
            }
        }
        readVipStatus(context).getOrThrow()
    }

    fun signOut(context: Context): Result<VipStatusState> = runCatching {
        val cfg = getConfig(context)
        val token = accessToken(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        val refresh = prefs.getString(KEY_REFRESH_TOKEN, "").orEmpty()
        if (refresh.isNotBlank()) {
            runCatching {
                httpJson(
                    url = "${cfg.authUrl}/signout",
                    method = "POST",
                    token = token,
                    bodyJson = JSONObject().put("refreshToken", refresh).put("all", false).toString()
                )
            }
        }
        clearTokens(context)
        VipStatusState.SignedOut
    }

    fun verifyPayment(context: Context, txHash: String): Result<VerifyPaymentResult> = runCatching {
        val cfg = getConfig(context)
        val token = accessToken(context)
        if (token.isBlank()) {
            throw IllegalStateException("Inicia sesión en tu cuenta antes de verificar tu pago.")
        }
        val cleanTx = txHash.trim()
        if (!TX_HASH_REGEX.matches(cleanTx)) {
            return@runCatching VerifyPaymentResult(
                success = false,
                message = "TxHash inválido. Debe iniciar con 0x y tener 64 caracteres hexadecimales."
            )
        }
        val resp = httpJson(
            url = "${cfg.functionsUrl}/verify-payment",
            method = "POST",
            token = token,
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
        val token = accessToken(context)
        if (token.isBlank()) throw IllegalStateException("Inicia sesión primero.")
        val resp = httpJson(
            url = "${cfg.functionsUrl}/admin-manage-vip",
            method = "POST",
            token = token,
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
        val token = accessToken(context)
        if (token.isBlank()) throw IllegalStateException("Inicia sesión primero.")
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
        val resp = httpJson(
            url = "${cfg.functionsUrl}/admin-manage-vip",
            method = "POST",
            token = token,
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

    private fun extractAndPersistTokens(context: Context, rawBody: String): String? {
        return try {
            val root = JSONObject(rawBody)
            val session = root.optJSONObject("session") ?: root
            val access = session.optString("accessToken", "").trim()
            val refresh = session.optString("refreshToken", "").trim()
            if (access.isNotBlank()) {
                saveTokens(context, access, refresh)
                access
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun tryRefreshToken(context: Context, cfg: NhostServerConfig): String {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NHOST, Context.MODE_PRIVATE)
        val refresh = prefs.getString(KEY_REFRESH_TOKEN, "").orEmpty().trim()
        if (refresh.isEmpty()) return ""
        return try {
            val resp = httpJson(
                url = "${cfg.authUrl}/token",
                method = "POST",
                token = null,
                bodyJson = JSONObject().put("refreshToken", refresh).toString()
            )
            if (!resp.isSuccess) return ""
            extractAndPersistTokens(context, resp.body).orEmpty()
        } catch (_: Throwable) {
            ""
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
