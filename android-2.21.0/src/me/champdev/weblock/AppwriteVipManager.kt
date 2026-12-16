package me.champdev.weblock

import android.content.Context
import android.util.Log
import io.appwrite.Client
import io.appwrite.ID
import io.appwrite.Query
import io.appwrite.enums.ExecutionMethod
import io.appwrite.exceptions.AppwriteException
import io.appwrite.services.Account
import io.appwrite.services.Databases
import io.appwrite.services.Functions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * ============================================================================
 * BLOQUE 4 Y 5: GESTOR OFICIAL DE APPWRITE PARA MEMBRESÍA VIP (USDT BEP-20)
 * ============================================================================
 * REGLA CRÍTICA DE SEGURIDAD:
 *  - Android NUNCA escribe en el campo "esVIP".
 *  - Android SOLO LEE "esVIP" desde la colección "vip_db.users".
 *  - Para comprar VIP, Android invoca la Appwrite Function "create-vip-payment"
 *    y abre el enlace "redirectUrl" de PayerURL en el navegador del teléfono.
 *  - NINGUNA clave de PayerURL ni API Key de servidor va en esta app Android.
 */
object AppwriteVipManager {

    private const val TAG = "NexusVIP"
    private const val PREFS_NAME = "nexus_vip_prefs"
    private const val KEY_ENDPOINT = "appwrite_endpoint"
    private const val KEY_PROJECT_ID = "appwrite_project_id"
    private const val KEY_VIP_CACHED = "es_vip_cached"
    private const val KEY_GOD_MODE_CACHED = "god_mode_cached"
    private const val KEY_VIP_EXPIRES_AT = "vip_expires_at"
    private const val KEY_LAST_ORDER_ID = "last_order_id"

    // ========================================================================
    // CONFIGURACIÓN POR DEFECTO (Reemplaza con tu Project ID de Appwrite, o
    // ingrésalo directo desde la pantalla VIP dentro de la app Nexus OS).
    // ========================================================================
    const val DEFAULT_ENDPOINT = "https://cloud.appwrite.io/v1"
    const val DEFAULT_PROJECT_ID = "REEMPLAZAR_CON_TU_PROJECT_ID"

    const val DATABASE_ID = "vip_db"
    const val USERS_COLLECTION_ID = "users"
    const val COMMENTS_COLLECTION_ID = "comments"
    const val CREATE_PAYMENT_FUNCTION_ID = "create-vip-payment"
    const val ADMIN_MANAGE_FUNCTION_ID = "admin-manage-vip"

    @Volatile
    private var cachedClientKey: String = ""

    @Volatile
    private var cachedClient: Client? = null

    fun getConfig(context: Context): VipServerConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val endpoint = prefs.getString(KEY_ENDPOINT, null)?.trim().orEmpty()
            .ifEmpty { DEFAULT_ENDPOINT }
        val projectId = prefs.getString(KEY_PROJECT_ID, null)?.trim().orEmpty()
            .ifEmpty { DEFAULT_PROJECT_ID }
        return VipServerConfig(endpoint = endpoint, projectId = projectId)
    }

    fun saveServerConfig(context: Context, endpoint: String, projectId: String) {
        val cleanEndpoint = endpoint.trim().ifEmpty { DEFAULT_ENDPOINT }
        val cleanProjectId = projectId.trim()
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_ENDPOINT, cleanEndpoint)
            .putString(KEY_PROJECT_ID, cleanProjectId)
            .apply()
        synchronized(this) {
            cachedClient = null
            cachedClientKey = ""
        }
    }

    @JvmStatic
    fun isGodModeCached(context: Context): Boolean {
        return context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_GOD_MODE_CACHED, false)
    }

    @JvmStatic
    fun isVipCached(context: Context): Boolean {
        val prefs = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_GOD_MODE_CACHED, false)) return true
        if (!prefs.getBoolean(KEY_VIP_CACHED, false)) return false
        val exp = prefs.getString(KEY_VIP_EXPIRES_AT, null).orEmpty()
        return !isExpiredIso(exp)
    }

    private fun setVipCached(
        context: Context,
        isVip: Boolean,
        lastOrderId: String = "",
        isGodMode: Boolean = false,
        expiresAt: String = ""
    ) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_VIP_CACHED, isVip)
            .putBoolean(KEY_GOD_MODE_CACHED, isGodMode)
            .putString(KEY_VIP_EXPIRES_AT, expiresAt)
            .putString(KEY_LAST_ORDER_ID, lastOrderId)
            .apply()
    }

    internal fun isExpiredIso(iso: String?): Boolean {
        val clean = iso?.trim().orEmpty()
        if (clean.isEmpty()) return false
        return try {
            val ms = java.time.Instant.parse(clean).toEpochMilli()
            ms <= System.currentTimeMillis()
        } catch (_: Throwable) {
            false
        }
    }

    private fun getClient(context: Context): Client {
        val appCtx = context.applicationContext
        val cfg = getConfig(appCtx)
        val key = "${cfg.endpoint}|${cfg.projectId}"
        synchronized(this) {
            val existing = cachedClient
            if (existing != null && cachedClientKey == key) {
                return existing
            }
            val created = Client(appCtx)
                .setEndpoint(cfg.endpoint)
                .setProject(cfg.projectId)
            cachedClient = created
            cachedClientKey = key
            return created
        }
    }

    /**
     * BLOQUE 4: SOLO LECTURA de la sesión actual y del atributo booleano "esVIP".
     */
    suspend fun readVipStatus(context: Context): Result<VipStatusState> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cfg = getConfig(appCtx)
        if (!cfg.isConfigured) {
            setVipCached(appCtx, false)
            return@withContext Result.success(VipStatusState.Unconfigured)
        }

        try {
            val client = getClient(appCtx)
            val account = Account(client)
            val user = try {
                account.get()
            } catch (e: AppwriteException) {
                if (e.code == 401 || e.code == 403) {
                    setVipCached(appCtx, false)
                    return@withContext Result.success(VipStatusState.SignedOut)
                }
                throw e
            }

            // Leemos el documento cuyo ID coincide con user.id en vip_db.users.
            // Si aún no existe (404), el usuario no es VIP todavía (esVIP = false),
            // salvo cuentas Nivel Dios (∞) autorizadas.
            val databases = Databases(client)
            val isGodMode = NexusVipEntitlements.isGodModeEmail(user.email)
            var rawEsVip = false
            var lastOrderId = ""
            var vipUpdatedAt = ""
            var profileCode = ""
            var vipPlan = NexusVipEntitlements.PLAN_NAME
            var vipExpiresAt = ""
            var grantedByAdmin = ""

            try {
                val doc = databases.getDocument(
                    databaseId = cfg.databaseId,
                    collectionId = cfg.usersCollectionId,
                    documentId = user.id
                )
                rawEsVip = (doc.data["esVIP"] as? Boolean) == true
                lastOrderId = (doc.data["lastOrderId"] as? String).orEmpty()
                vipUpdatedAt = (doc.data["vipUpdatedAt"] as? String).orEmpty()
                profileCode = (doc.data["profileCode"] as? String).orEmpty()
                vipPlan = (doc.data["vipPlan"] as? String).orEmpty().ifBlank { NexusVipEntitlements.PLAN_NAME }
                vipExpiresAt = (doc.data["vipExpiresAt"] as? String).orEmpty()
                grantedByAdmin = (doc.data["grantedByAdmin"] as? String).orEmpty()
            } catch (e: AppwriteException) {
                if (e.code != 404) {
                    throw e
                }
            }

            if (profileCode.isBlank()) {
                profileCode = runCatching { Profiles.current()?.userId.orEmpty() }.getOrDefault("")
            }

            val esVip = isGodMode || (rawEsVip && !isExpiredIso(vipExpiresAt))
            setVipCached(appCtx, esVip, lastOrderId, isGodMode = isGodMode, expiresAt = if (isGodMode) "" else vipExpiresAt)
            Result.success(
                VipStatusState.Loaded(
                    VipAccountInfo(
                        userId = user.id,
                        name = user.name.ifBlank { "Usuario Nexus OS" },
                        email = user.email,
                        esVip = esVip,
                        lastOrderId = lastOrderId,
                        vipUpdatedAt = vipUpdatedAt,
                        profileCode = profileCode,
                        vipPlan = if (isGodMode) "Nivel Dios (∞)" else vipPlan,
                        vipExpiresAt = if (isGodMode) "" else vipExpiresAt,
                        grantedByAdmin = grantedByAdmin,
                        isGodMode = isGodMode
                    )
                )
            )
        } catch (e: AppwriteException) {
            Log.w(TAG, "Error Appwrite leyendo esVIP (code=${e.code}): ${e.message}")
            Result.failure(Exception(mapAppwriteError(e)))
        } catch (e: Exception) {
            Log.w(TAG, "Error de red leyendo esVIP: ${e.message}")
            Result.failure(Exception("Sin conexión con el servidor Nexus OS. Verifica WARP o tu red."))
        }
    }

    /**
     * Inicia sesión en Appwrite con correo y contraseña y luego lee esVIP.
     */
    suspend fun signIn(
        context: Context,
        email: String,
        password: String
    ): Result<VipStatusState> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cfg = getConfig(appCtx)
        if (!cfg.isConfigured) {
            return@withContext Result.failure(Exception("Configura primero los parámetros del servidor Nexus OS."))
        }
        if (email.isBlank() || password.length < 8) {
            return@withContext Result.failure(Exception("Ingresa un correo válido y contraseña (mínimo 8 caracteres)."))
        }

        try {
            val account = Account(getClient(appCtx))
            try {
                account.deleteSession("current")
            } catch (_: Exception) {
                // No había sesión previa
            }
            account.createEmailPasswordSession(email = email.trim(), password = password)
            readVipStatus(appCtx)
        } catch (e: AppwriteException) {
            Result.failure(Exception(mapAppwriteError(e)))
        } catch (e: Exception) {
            Result.failure(Exception("Error al iniciar sesión: ${e.message ?: "desconocido"}"))
        }
    }

    /**
     * Registra una cuenta nueva en Appwrite, abre sesión y lee su estado VIP.
     */
    suspend fun signUp(
        context: Context,
        name: String,
        email: String,
        password: String
    ): Result<VipStatusState> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cfg = getConfig(appCtx)
        if (!cfg.isConfigured) {
            return@withContext Result.failure(Exception("Configura primero los parámetros del servidor Nexus OS."))
        }
        if (email.isBlank() || password.length < 8) {
            return@withContext Result.failure(Exception("Correo inválido o contraseña menor a 8 caracteres."))
        }

        try {
            val account = Account(getClient(appCtx))
            account.create(
                userId = ID.unique(),
                email = email.trim(),
                password = password,
                name = name.trim().ifEmpty { "Usuario Nexus OS" }
            )
            try {
                account.deleteSession("current")
            } catch (_: Exception) {
            }
            account.createEmailPasswordSession(email = email.trim(), password = password)
            readVipStatus(appCtx)
        } catch (e: AppwriteException) {
            Result.failure(Exception(mapAppwriteError(e)))
        } catch (e: Exception) {
            Result.failure(Exception("Error al crear cuenta: ${e.message ?: "desconocido"}"))
        }
    }

    /**
     * Cierra la sesión actual de Appwrite en este dispositivo.
     */
    suspend fun signOut(context: Context): Result<VipStatusState> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        try {
            if (getConfig(appCtx).isConfigured) {
                Account(getClient(appCtx)).deleteSession("current")
            }
        } catch (_: Exception) {
        }
        setVipCached(appCtx, false)
        Result.success(if (getConfig(appCtx).isConfigured) VipStatusState.SignedOut else VipStatusState.Unconfigured)
    }

    /**
     * BLOQUE 5: Llama a la Appwrite Function "create-vip-payment" para obtener
     * el enlace alojado "redirectUrl" de PayerURL y pagarlo en USDT BEP-20.
     */
    suspend fun createVipCheckout(context: Context): Result<VipCheckoutResult> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cfg = getConfig(appCtx)
        if (!cfg.isConfigured) {
            return@withContext Result.failure(Exception("Configura primero los parámetros del servidor Nexus OS."))
        }

        try {
            val localCode = runCatching { Profiles.current()?.userId.orEmpty() }.getOrDefault("")
            val payload = JSONObject().apply {
                if (localCode.isNotBlank()) put("profileCode", localCode)
            }.toString()
            val functions = Functions(getClient(appCtx))
            val execution = functions.createExecution(
                functionId = cfg.createPaymentFunctionId,
                body = payload,
                async = false,
                path = "/",
                method = ExecutionMethod.POST
            )

            val rawBody = execution.responseBody
            val statusCode = execution.responseStatusCode.toInt()
            val json = try {
                JSONObject(rawBody)
            } catch (_: Exception) {
                JSONObject()
            }

            val ok = json.optBoolean("ok", false)
            if (statusCode !in 200..299 || !ok) {
                val errMsg = json.optString("error")
                    .ifBlank { "Error del servidor al generar el pago (HTTP $statusCode)." }
                return@withContext Result.failure(Exception(errMsg))
            }

            val alreadyVip = json.optBoolean("alreadyVip", false)
            if (alreadyVip) {
                setVipCached(appCtx, true)
                return@withContext Result.success(
                    VipCheckoutResult(
                        ok = true,
                        alreadyVip = true,
                        message = json.optString("message", "Tu cuenta ya tiene membresía VIP activa.")
                    )
                )
            }

            val redirectUrl = json.optString("redirectUrl")
            if (redirectUrl.isBlank() || !redirectUrl.startsWith("http")) {
                return@withContext Result.failure(Exception("PayerURL no devolvió un enlace de pago válido."))
            }

            Result.success(
                VipCheckoutResult(
                    ok = true,
                    alreadyVip = false,
                    orderId = json.optString("orderId"),
                    amount = json.optDouble("amount", 0.0),
                    currency = json.optString("currency", "USDT"),
                    network = json.optString("network", "BEP20"),
                    recipientWallet = json.optString("recipientWallet")
                        .ifBlank { NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET },
                    redirectUrl = redirectUrl,
                    message = "Factura USDT BEP-20 generada correctamente."
                )
            )
        } catch (e: AppwriteException) {
            Log.w(TAG, "Error Appwrite en createVipCheckout (code=${e.code}): ${e.message}")
            Result.failure(Exception(mapAppwriteError(e)))
        } catch (e: Exception) {
            Log.w(TAG, "Error creando pago VIP: ${e.message}")
            Result.failure(Exception("No se pudo conectar para generar el pago. Revisa tu conexión."))
        }
    }

    /**
     * PANEL NIVEL DIOS (∞): Ejecuta la Appwrite Function "admin-manage-vip"
     * para consultar, otorgar VIP gratis (7d / 30d / 90d / 1 año / ∞) o revocar
     * por ID de usuario, código NX-XXXXXX o correo. El servidor valida los 3 correos.
     */
    suspend fun adminManageVip(
        context: Context,
        action: String,
        targetId: String,
        durationDays: Int = 30
    ): Result<AdminVipTarget> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cfg = getConfig(appCtx)
        if (!cfg.isConfigured) {
            return@withContext Result.failure(Exception("Configura primero los parámetros del servidor Nexus OS."))
        }
        val cleanTarget = targetId.trim()
        if (action != "list" && cleanTarget.isEmpty()) {
            return@withContext Result.failure(Exception("Ingresa el ID de cuenta, código NX o correo del usuario."))
        }
        try {
            val bodyJson = JSONObject().apply {
                put("action", action)
                put("targetId", cleanTarget)
                put("durationDays", durationDays)
            }.toString()
            val functions = Functions(getClient(appCtx))
            val execution = functions.createExecution(
                functionId = cfg.adminManageFunctionId,
                body = bodyJson,
                async = false,
                path = "/",
                method = ExecutionMethod.POST
            )
            val statusCode = execution.responseStatusCode.toInt()
            val json = runCatching { JSONObject(execution.responseBody) }.getOrDefault(JSONObject())
            if (statusCode !in 200..299 || !json.optBoolean("ok", false)) {
                val errMsg = json.optString("error")
                    .ifBlank { "Error del servidor Nivel Dios (HTTP $statusCode)." }
                return@withContext Result.failure(Exception(errMsg))
            }
            val found = json.optBoolean("found", true)
            val targetObj = json.optJSONObject("target")
            if (!found || targetObj == null) {
                return@withContext Result.failure(
                    Exception(json.optString("message").ifBlank { "Usuario no encontrado para \"$cleanTarget\"." })
                )
            }
            Result.success(
                AdminVipTarget(
                    userId = targetObj.optString("userId"),
                    email = targetObj.optString("email"),
                    profileCode = targetObj.optString("profileCode"),
                    esVip = targetObj.optBoolean("esVIP", false),
                    vipPlan = targetObj.optString("vipPlan", NexusVipEntitlements.PLAN_NAME),
                    vipExpiresAt = if (targetObj.isNull("vipExpiresAt")) "" else targetObj.optString("vipExpiresAt"),
                    grantedByAdmin = targetObj.optString("grantedByAdmin"),
                    vipUpdatedAt = if (targetObj.isNull("vipUpdatedAt")) "" else targetObj.optString("vipUpdatedAt"),
                    message = json.optString("message")
                )
            )
        } catch (e: AppwriteException) {
            Log.w(TAG, "Error Appwrite en adminManageVip (code=${e.code}): ${e.message}")
            Result.failure(Exception(mapAppwriteError(e)))
        } catch (e: Exception) {
            Log.w(TAG, "Error ejecutando adminManageVip: ${e.message}")
            Result.failure(Exception("No se pudo conectar con admin-manage-vip. Revisa tu conexión."))
        }
    }

    /**
     * Lee comentarios públicos de un título (película, serie, anime o dorama) desde Appwrite.
     * No requiere iniciar sesión ni ser VIP (lectura libre).
     */
    suspend fun fetchComments(context: Context, contentId: String): List<CloudComment> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cfg = getConfig(appCtx)
        if (!cfg.isConfigured || contentId.isBlank()) return@withContext emptyList()
        try {
            val databases = Databases(getClient(appCtx))
            val res = databases.listDocuments(
                databaseId = cfg.databaseId,
                collectionId = cfg.commentsCollectionId,
                queries = listOf(
                    Query.equal("contentId", contentId),
                    Query.orderDesc("createdAt"),
                    Query.limit(60)
                )
            )
            res.documents.mapNotNull { doc ->
                val txt = (doc.data["text"] as? String).orEmpty()
                if (txt.isBlank()) null
                else CloudComment(
                    id = doc.id,
                    contentId = (doc.data["contentId"] as? String).orEmpty().ifBlank { contentId },
                    contentTitle = (doc.data["contentTitle"] as? String).orEmpty(),
                    contentType = (doc.data["contentType"] as? String).orEmpty().ifBlank { "movie" },
                    userId = (doc.data["userId"] as? String).orEmpty(),
                    authorName = (doc.data["authorName"] as? String).orEmpty().ifBlank { "Usuario Nexus" },
                    authorBadge = (doc.data["authorBadge"] as? String).orEmpty(),
                    text = txt,
                    createdAt = (doc.data["createdAt"] as? String).orEmpty(),
                    syncedToCloud = true
                )
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error leyendo comentarios en Appwrite: ${e.message}")
            emptyList()
        }
    }

    /**
     * Publica un comentario de solo texto/emojis en Appwrite cuando el usuario tiene sesión iniciada
     * (funciona tanto para usuarios Free como VIP).
     */
    suspend fun postComment(context: Context, comment: CloudComment): CloudComment? = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cfg = getConfig(appCtx)
        if (!cfg.isConfigured || comment.contentId.isBlank() || comment.text.isBlank()) return@withContext null
        try {
            val client = getClient(appCtx)
            val user = Account(client).get()
            val databases = Databases(client)
            val payload = mapOf(
                "contentId" to comment.contentId.take(160),
                "contentTitle" to comment.contentTitle.take(200),
                "contentType" to comment.contentType.take(40),
                "userId" to user.id.take(100),
                "authorName" to comment.authorName.ifBlank { user.name }.ifBlank { "Usuario Nexus" }.take(120),
                "authorBadge" to comment.authorBadge.take(80),
                "text" to comment.text.take(500),
                "createdAt" to comment.createdAt.take(48)
            )
            val created = databases.createDocument(
                databaseId = cfg.databaseId,
                collectionId = cfg.commentsCollectionId,
                documentId = ID.unique(),
                data = payload
            )
            comment.copy(
                id = created.id,
                userId = user.id,
                syncedToCloud = true
            )
        } catch (e: Exception) {
            Log.w(TAG, "Comentario guardado solo en local (Appwrite: ${e.message})")
            null
        }
    }

    private fun mapAppwriteError(e: AppwriteException): String {
        return when (e.code) {
            401 -> "Sesión expirada o credenciales incorrectas."
            404 -> "Servicio o función de Nexus OS no encontrada. Revisa la configuración."
            409 -> "Ya existe una cuenta registrada con ese correo."
            429 -> "Demasiados intentos. Espera un minuto e intenta de nuevo."
            else -> e.message?.takeIf { it.isNotBlank() } ?: "Error del servidor Nexus OS (código ${e.code})."
        }
    }
}
