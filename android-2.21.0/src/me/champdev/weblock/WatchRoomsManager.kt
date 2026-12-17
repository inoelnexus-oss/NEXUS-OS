package me.champdev.weblock

import android.content.Context
import android.net.Uri
import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Gestor de Salas de Watch Party ("Salas") sincronizadas en tiempo real mediante Nhost GraphQL
 * (tablas `watch_rooms` y `watch_room_members` + WebSocket `graphql-transport-ws`).
 *
 * - Las salas privadas requieren `invite_code` único (deep link `nexusos://sala/{code}` o `https://nexusos.app/sala/{code}`).
 * - Las salas públicas aparecen en el listado general ordenadas por `updated_at DESC`.
 * - Sincroniza `is_playing`, `current_time_seconds`, `current_episode_index` y `video_url` sin imponer calidad de video a los invitados.
 */
object WatchRoomsManager {

    private const val TAG = "WatchRoomsManager"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val random = SecureRandom()

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .pingInterval(20, TimeUnit.SECONDS)
            .build()
    }

    interface RoomSubscriptionListener {
        fun onRoomUpdated(room: WatchRoom)
        fun onRoomDeleted(roomId: String)
        fun onError(message: String)
    }

    class RoomSubscriptionHandle internal constructor(
        private val closeFn: () -> Unit
    ) {
        fun close() = closeFn()
    }

    @JvmStatic
    fun generateInviteCode(): String {
        val sb = StringBuilder(8)
        for (i in 0 until 8) {
            sb.append(CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)])
        }
        return sb.toString()
    }

    @JvmStatic
    fun buildShareLinks(inviteCode: String): Pair<String, String> {
        val clean = inviteCode.trim().uppercase(Locale.ROOT)
        return "nexusos://sala/$clean" to "https://nexusos.app/sala/$clean"
    }

    /**
     * Extrae el código de invitación desde texto plano (`AB12CD34`),
     * `nexusos://sala/AB12CD34`, `nexusos://sala?code=AB12CD34`, o `https://nexusos.app/sala/AB12CD34`.
     */
    @JvmStatic
    fun parseInviteCodeFromUriOrText(rawInput: String?): String {
        val trimmed = rawInput?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        if (trimmed.contains("://")) {
            val uri = runCatching { Uri.parse(trimmed) }.getOrNull()
            if (uri != null) {
                val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
                val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
                val qCode = uri.getQueryParameter("code") ?: uri.getQueryParameter("sala")
                if (!qCode.isNullOrBlank()) {
                    return qCode.trim().uppercase(Locale.ROOT)
                }
                val segs = uri.pathSegments.orEmpty().filter { it.isNotBlank() }
                if (scheme == "nexusos" && host == "sala" && segs.isNotEmpty()) {
                    return segs.last().trim().uppercase(Locale.ROOT)
                }
                if ((scheme == "https" || scheme == "http") && host == "nexusos.app") {
                    val idx = segs.indexOfFirst { it.equals("sala", ignoreCase = true) }
                    if (idx >= 0 && idx + 1 < segs.size) {
                        return segs[idx + 1].trim().uppercase(Locale.ROOT)
                    }
                    if (segs.size == 1 && !segs[0].equals("sala", ignoreCase = true)) {
                        return segs[0].trim().uppercase(Locale.ROOT)
                    }
                }
                if (segs.isNotEmpty()) {
                    return segs.last().trim().uppercase(Locale.ROOT)
                }
            }
        }
        return trimmed
            .removePrefix("#")
            .trim()
            .uppercase(Locale.ROOT)
            .replace(Regex("[^A-Z0-9_-]"), "")
    }

    @JvmStatic
    fun toRoomJson(room: WatchRoom): String {
        val eps = JSONArray()
        room.episodeList.forEach { ep ->
            eps.put(
                JSONObject()
                    .put("title", ep.title)
                    .put("url", ep.url)
                    .put("season", ep.season)
                    .put("episode", ep.episode)
            )
        }
        return JSONObject()
            .put("id", room.id)
            .put("host_user_id", room.hostUserId)
            .put("video_url", room.videoUrl)
            .put("episode_list", eps)
            .put("current_episode_index", room.currentEpisodeIndex)
            .put("is_playing", room.isPlaying)
            .put("current_time_seconds", room.currentTimeSeconds)
            .put("updated_at", room.updatedAt)
            .put("title", room.title)
            .put("description", room.description)
            .put("is_public", room.isPublic)
            .put("invite_code", room.inviteCode)
            .toString()
    }

    @JvmStatic
    fun parseRoomFromJson(obj: JSONObject?): WatchRoom? {
        if (obj == null) return null
        val id = obj.optString("id", "").trim()
        if (id.isEmpty()) return null
        val epArr = obj.optJSONArray("episode_list")
            ?: runCatching {
                val raw = obj.optString("episode_list", "")
                if (raw.startsWith("[")) JSONArray(raw) else null
            }.getOrNull()
        val episodes = mutableListOf<WatchRoomEpisode>()
        if (epArr != null) {
            for (i in 0 until epArr.length()) {
                when (val item = epArr.opt(i)) {
                    is JSONObject -> {
                        val u = item.optString("url", "").trim()
                        if (u.isNotEmpty()) {
                            episodes.add(
                                WatchRoomEpisode(
                                    title = item.optString("title", "Episodio ${i + 1}"),
                                    url = u,
                                    season = item.optInt("season", 1),
                                    episode = item.optInt("episode", i + 1)
                                )
                            )
                        }
                    }
                    is String -> {
                        if (item.isNotBlank()) {
                            episodes.add(
                                WatchRoomEpisode(
                                    title = "Episodio ${i + 1}",
                                    url = item.trim(),
                                    season = 1,
                                    episode = i + 1
                                )
                            )
                        }
                    }
                }
            }
        }
        return WatchRoom(
            id = id,
            hostUserId = obj.optString("host_user_id", "").trim(),
            videoUrl = obj.optString("video_url", "").trim(),
            episodeList = episodes,
            currentEpisodeIndex = obj.optInt("current_episode_index", 0).coerceAtLeast(0),
            isPlaying = obj.optBoolean("is_playing", false),
            currentTimeSeconds = obj.optDouble("current_time_seconds", 0.0).coerceAtLeast(0.0),
            updatedAt = obj.optString("updated_at", ""),
            title = obj.optString("title", "Sala Nexus").ifBlank { "Sala Nexus" },
            description = obj.optString("description", ""),
            isPublic = obj.optBoolean("is_public", true),
            inviteCode = obj.optString("invite_code", "")
        )
    }

    @JvmStatic
    fun fetchPublicRooms(context: Context): Result<List<WatchRoom>> = runCatching {
        val query = """
            query FetchPublicWatchRooms {
              watch_rooms(
                where: { is_public: { _eq: true } }
                order_by: [{ updated_at: desc }]
                limit: 50
              ) {
                id
                host_user_id
                video_url
                episode_list
                current_episode_index
                is_playing
                current_time_seconds
                updated_at
                title
                description
                is_public
                invite_code
              }
            }
        """.trimIndent()
        val data = executeGraphql(context, query, JSONObject())
        val arr = data.optJSONArray("watch_rooms") ?: JSONArray()
        val out = ArrayList<WatchRoom>(arr.length())
        for (i in 0 until arr.length()) {
            parseRoomFromJson(arr.optJSONObject(i))?.let { out.add(it) }
        }
        out
    }

    @JvmStatic
    fun fetchMyRooms(context: Context): Result<List<WatchRoom>> = runCatching {
        val uid = ensureCurrentUserId(context)
        val vars = JSONObject().put("uid", uid)
        val query = """
            query FetchMyWatchRooms(${'$'}uid: uuid!) {
              hosted: watch_rooms(
                where: { host_user_id: { _eq: ${'$'}uid } }
                order_by: [{ updated_at: desc }]
                limit: 30
              ) {
                id host_user_id video_url episode_list current_episode_index
                is_playing current_time_seconds updated_at title description is_public invite_code
              }
              memberships: watch_room_members(
                where: { user_id: { _eq: ${'$'}uid } }
                order_by: [{ joined_at: desc }]
                limit: 30
              ) {
                room_id
                watch_room {
                  id host_user_id video_url episode_list current_episode_index
                  is_playing current_time_seconds updated_at title description is_public invite_code
                }
              }
            }
        """.trimIndent()
        val data = executeGraphql(context, query, vars)
        val byId = LinkedHashMap<String, WatchRoom>()
        val hosted = data.optJSONArray("hosted") ?: JSONArray()
        for (i in 0 until hosted.length()) {
            parseRoomFromJson(hosted.optJSONObject(i))?.let { byId[it.id] = it }
        }
        val mems = data.optJSONArray("memberships") ?: JSONArray()
        for (i in 0 until mems.length()) {
            val row = mems.optJSONObject(i) ?: continue
            parseRoomFromJson(row.optJSONObject("watch_room"))?.let { byId.putIfAbsent(it.id, it) }
        }
        byId.values.toList()
    }

    @JvmStatic
    fun createRoom(
        context: Context,
        title: String,
        description: String,
        videoUrl: String,
        episodeList: List<WatchRoomEpisode>,
        isPublic: Boolean
    ): Result<WatchRoom> = runCatching {
        val uid = ensureCurrentUserId(context)
        val cleanTitle = title.trim().take(120)
        if (cleanTitle.isEmpty()) throw IllegalArgumentException("Ingresa un título para la sala.")
        val cleanVideoUrl = videoUrl.trim().ifEmpty { episodeList.firstOrNull()?.url.orEmpty() }
        if (cleanVideoUrl.isEmpty()) throw IllegalArgumentException("Ingresa una URL de video o lista de episodios.")

        val episodesJson = JSONArray()
        episodeList.forEach { ep ->
            if (ep.url.isNotBlank()) {
                episodesJson.put(
                    JSONObject()
                        .put("title", ep.title.ifBlank { "Episodio ${ep.episode}" })
                        .put("url", ep.url.trim())
                        .put("season", ep.season.coerceAtLeast(1))
                        .put("episode", ep.episode.coerceAtLeast(1))
                )
            }
        }
        val inviteCode = generateInviteCode()
        val vars = JSONObject()
            .put("hostUserId", uid)
            .put("title", cleanTitle)
            .put("description", description.trim().take(400))
            .put("videoUrl", cleanVideoUrl)
            .put("episodeList", episodesJson)
            .put("isPublic", isPublic)
            .put("inviteCode", inviteCode)

        val mutation = """
            mutation CreateWatchRoom(
              ${'$'}hostUserId: uuid!,
              ${'$'}title: String!,
              ${'$'}description: String!,
              ${'$'}videoUrl: String!,
              ${'$'}episodeList: jsonb!,
              ${'$'}isPublic: Boolean!,
              ${'$'}inviteCode: String!
            ) {
              insert_watch_rooms_one(
                object: {
                  host_user_id: ${'$'}hostUserId
                  title: ${'$'}title
                  description: ${'$'}description
                  video_url: ${'$'}videoUrl
                  episode_list: ${'$'}episodeList
                  current_episode_index: 0
                  is_playing: false
                  current_time_seconds: 0
                  is_public: ${'$'}isPublic
                  invite_code: ${'$'}inviteCode
                }
              ) {
                id host_user_id video_url episode_list current_episode_index
                is_playing current_time_seconds updated_at title description is_public invite_code
              }
            }
        """.trimIndent()
        val data = executeGraphql(context, mutation, vars)
        val room = parseRoomFromJson(data.optJSONObject("insert_watch_rooms_one"))
            ?: throw IOException("No se pudo crear la sala en Nexus OS.")
        runCatching { upsertRoomMember(context, room.id, uid) }
        room
    }

    @JvmStatic
    fun joinRoomByInviteCode(context: Context, codeOrLink: String): Result<WatchRoom> = runCatching {
        val code = parseInviteCodeFromUriOrText(codeOrLink)
        if (code.length < 4) throw IllegalArgumentException("Código o enlace de sala inválido.")
        val vars = JSONObject().put("code", code)
        val query = """
            query FindRoomByInviteCode(${'$'}code: String!) {
              watch_rooms(where: { invite_code: { _eq: ${'$'}code } }, limit: 1) {
                id host_user_id video_url episode_list current_episode_index
                is_playing current_time_seconds updated_at title description is_public invite_code
              }
            }
        """.trimIndent()
        val data = executeGraphql(context, query, vars)
        val arr = data.optJSONArray("watch_rooms")
        val room = if (arr != null && arr.length() > 0) parseRoomFromJson(arr.optJSONObject(0)) else null
        room ?: throw IOException("No existe ninguna sala activa con el código $code.")
        val uid = ensureCurrentUserId(context)
        upsertRoomMember(context, room.id, uid)
        room
    }

    @JvmStatic
    fun joinRoomByInviteCodeBlocking(context: Context, codeOrLink: String): WatchRoom? {
        return joinRoomByInviteCode(context, codeOrLink).getOrNull()
    }

    @JvmStatic
    fun parseRoomJsonString(roomJson: String?): WatchRoom? {
        if (roomJson.isNullOrBlank()) return null
        return runCatching { parseRoomFromJson(JSONObject(roomJson)) }.getOrNull()
    }

    @JvmStatic
    fun updateRoomPlaybackBlocking(
        context: Context,
        roomId: String,
        isPlaying: Boolean,
        currentTimeSeconds: Double,
        currentEpisodeIndex: Int,
        videoUrl: String? = null
    ): WatchRoom? {
        return updateRoomPlayback(context, roomId, isPlaying, currentTimeSeconds, currentEpisodeIndex, videoUrl).getOrNull()
    }

    @JvmStatic
    fun joinRoomById(context: Context, roomId: String): Result<WatchRoom> = runCatching {
        val cleanId = roomId.trim()
        if (cleanId.isEmpty()) throw IllegalArgumentException("ID de sala inválido.")
        val vars = JSONObject().put("id", cleanId)
        val query = """
            query GetWatchRoom(${'$'}id: uuid!) {
              watch_rooms_by_pk(id: ${'$'}id) {
                id host_user_id video_url episode_list current_episode_index
                is_playing current_time_seconds updated_at title description is_public invite_code
              }
            }
        """.trimIndent()
        val data = executeGraphql(context, query, vars)
        val room = parseRoomFromJson(data.optJSONObject("watch_rooms_by_pk"))
            ?: throw IOException("La sala solicitada no existe o fue cerrada.")
        val uid = ensureCurrentUserId(context)
        upsertRoomMember(context, room.id, uid)
        room
    }

    @JvmStatic
    fun leaveRoom(context: Context, roomId: String): Result<Unit> = runCatching {
        val uid = ensureCurrentUserId(context)
        val vars = JSONObject().put("roomId", roomId).put("userId", uid)
        val mutation = """
            mutation LeaveWatchRoom(${'$'}roomId: uuid!, ${'$'}userId: uuid!) {
              delete_watch_room_members(
                where: { room_id: { _eq: ${'$'}roomId }, user_id: { _eq: ${'$'}userId } }
              ) {
                affected_rows
              }
            }
        """.trimIndent()
        executeGraphql(context, mutation, vars)
        Unit
    }

    @JvmStatic
    fun deleteRoom(context: Context, roomId: String): Result<Boolean> = runCatching {
        val vars = JSONObject().put("id", roomId)
        val mutation = """
            mutation DeleteWatchRoom(${'$'}id: uuid!) {
              delete_watch_rooms_by_pk(id: ${'$'}id) {
                id
              }
            }
        """.trimIndent()
        val data = executeGraphql(context, mutation, vars)
        data.optJSONObject("delete_watch_rooms_by_pk") != null
    }

    @JvmStatic
    fun updateRoomPlayback(
        context: Context,
        roomId: String,
        isPlaying: Boolean,
        currentTimeSeconds: Double,
        currentEpisodeIndex: Int,
        videoUrl: String? = null
    ): Result<WatchRoom?> = runCatching {
        val setObj = JSONObject()
            .put("is_playing", isPlaying)
            .put("current_time_seconds", currentTimeSeconds.coerceAtLeast(0.0))
            .put("current_episode_index", currentEpisodeIndex.coerceAtLeast(0))
            .put("updated_at", java.time.Instant.now().toString())
        if (!videoUrl.isNullOrBlank()) {
            setObj.put("video_url", videoUrl.trim())
        }
        val vars = JSONObject()
            .put("id", roomId)
            .put("set", setObj)
        val mutation = """
            mutation SyncRoomPlayback(${'$'}id: uuid!, ${'$'}set: watch_rooms_set_input!) {
              update_watch_rooms_by_pk(pk_columns: { id: ${'$'}id }, _set: ${'$'}set) {
                id host_user_id video_url episode_list current_episode_index
                is_playing current_time_seconds updated_at title description is_public invite_code
              }
            }
        """.trimIndent()
        val data = executeGraphql(context, mutation, vars)
        parseRoomFromJson(data.optJSONObject("update_watch_rooms_by_pk"))
    }

    /**
     * Suscripción en tiempo real a `watch_rooms_by_pk` mediante Nhost GraphQL WebSocket (`graphql-transport-ws`).
     * Si la red bloquea WebSocket, activa respaldo por polling ligero cada 3 s automáticamente.
     */
    @JvmStatic
    fun subscribeToRoom(
        context: Context,
        roomId: String,
        listener: RoomSubscriptionListener
    ): RoomSubscriptionHandle {
        val appCtx = context.applicationContext
        val closed = AtomicBoolean(false)
        val wsUrl = NhostVipManager.graphqlWsUrl(appCtx)
        val token = NhostVipManager.accessToken(appCtx)
        val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
        var activeSocket: WebSocket? = null

        val subPayload = """
            subscription WatchRoomSync(${'$'}id: uuid!) {
              watch_rooms_by_pk(id: ${'$'}id) {
                id host_user_id video_url episode_list current_episode_index
                is_playing current_time_seconds updated_at title description is_public invite_code
              }
            }
        """.trimIndent()

        fun startFallbackPolling() {
            if (closed.get() || scheduler.isShutdown) return
            scheduler.scheduleWithFixedDelay({
                if (closed.get()) return@scheduleWithFixedDelay
                runCatching {
                    val vars = JSONObject().put("id", roomId)
                    val q = """
                        query PollWatchRoom(${'$'}id: uuid!) {
                          watch_rooms_by_pk(id: ${'$'}id) {
                            id host_user_id video_url episode_list current_episode_index
                            is_playing current_time_seconds updated_at title description is_public invite_code
                          }
                        }
                    """.trimIndent()
                    val data = executeGraphql(appCtx, q, vars)
                    val room = parseRoomFromJson(data.optJSONObject("watch_rooms_by_pk"))
                    if (room != null) listener.onRoomUpdated(room) else listener.onRoomDeleted(roomId)
                }
            }, 3, 3, TimeUnit.SECONDS)
        }

        if (token.isNotBlank() && (wsUrl.startsWith("wss://") || wsUrl.startsWith("ws://"))) {
            val req = Request.Builder()
                .url(wsUrl)
                .addHeader("Sec-WebSocket-Protocol", "graphql-transport-ws")
                .build()
            activeSocket = client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (closed.get()) {
                        webSocket.close(1000, "closed")
                        return
                    }
                    val initMsg = JSONObject()
                        .put("type", "connection_init")
                        .put(
                            "payload",
                            JSONObject().put(
                                "headers",
                                JSONObject().put("Authorization", "Bearer $token")
                            )
                        )
                    webSocket.send(initMsg.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (closed.get()) return
                    val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                    when (msg.optString("type")) {
                        "connection_ack" -> {
                            val subMsg = JSONObject()
                                .put("id", "room_$roomId")
                                .put("type", "subscribe")
                                .put(
                                    "payload",
                                    JSONObject()
                                        .put("query", subPayload)
                                        .put("variables", JSONObject().put("id", roomId))
                                )
                            webSocket.send(subMsg.toString())
                        }
                        "next" -> {
                            val data = msg.optJSONObject("payload")?.optJSONObject("data") ?: return
                            if (data.isNull("watch_rooms_by_pk")) {
                                listener.onRoomDeleted(roomId)
                            } else {
                                parseRoomFromJson(data.optJSONObject("watch_rooms_by_pk"))?.let {
                                    listener.onRoomUpdated(it)
                                }
                            }
                        }
                        "error" -> {
                            val err = msg.optJSONArray("payload")?.optJSONObject(0)?.optString("message")
                                ?: "Error en suscripción de sala."
                            listener.onError(err)
                            startFallbackPolling()
                        }
                        "ping" -> {
                            webSocket.send(JSONObject().put("type", "pong").toString())
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!closed.get()) {
                        Log.w(TAG, "WS sync fallback to polling: ${t.message}")
                        startFallbackPolling()
                    }
                }
            })
        } else {
            startFallbackPolling()
        }

        return RoomSubscriptionHandle {
            if (closed.compareAndSet(false, true)) {
                runCatching {
                    activeSocket?.send(JSONObject().put("id", "room_$roomId").put("type", "complete").toString())
                    activeSocket?.close(1000, "room_closed")
                }
                scheduler.shutdownNow()
            }
        }
    }

    private fun upsertRoomMember(context: Context, roomId: String, userId: String) {
        val vars = JSONObject().put("roomId", roomId).put("userId", userId)
        val mutation = """
            mutation JoinWatchRoomMember(${'$'}roomId: uuid!, ${'$'}userId: uuid!) {
              insert_watch_room_members_one(
                object: { room_id: ${'$'}roomId, user_id: ${'$'}userId }
                on_conflict: {
                  constraint: watch_room_members_pkey
                  update_columns: [joined_at]
                }
              ) {
                room_id
                user_id
              }
            }
        """.trimIndent()
        executeGraphql(context, mutation, vars)
    }

    private fun ensureCurrentUserId(context: Context): String {
        var uid = NhostVipManager.currentUserId(context)
        if (uid.isNotBlank()) return uid
        NhostVipManager.readVipStatus(context)
        uid = NhostVipManager.currentUserId(context)
        if (uid.isBlank()) throw IllegalStateException("Inicia sesión en Nexus OS para usar Salas.")
        return uid
    }

    private fun executeGraphql(context: Context, query: String, variables: JSONObject): JSONObject {
        val cfg = NhostVipManager.getConfig(context)
        var token = NhostVipManager.accessToken(context)
        if (token.isBlank()) throw IllegalStateException("Inicia sesión en Nexus OS primero.")
        val payload = JSONObject()
            .put("query", query)
            .put("variables", variables)
            .toString()

        var bodyStr = postGraphql(cfg.graphqlUrl, token, payload)
        var root = JSONObject(bodyStr.ifBlank { "{}" })
        val errors = root.optJSONArray("errors")
        if (errors != null && errors.length() > 0) {
            val firstMsg = errors.optJSONObject(0)?.optString("message", "").orEmpty()
            if (firstMsg.contains("JWT", ignoreCase = true) || firstMsg.contains("expired", ignoreCase = true)) {
                NhostVipManager.readVipStatus(context)
                token = NhostVipManager.accessToken(context)
                if (token.isNotBlank()) {
                    bodyStr = postGraphql(cfg.graphqlUrl, token, payload)
                    root = JSONObject(bodyStr.ifBlank { "{}" })
                }
            }
        }
        val finalErrors = root.optJSONArray("errors")
        if (finalErrors != null && finalErrors.length() > 0) {
            val msg = finalErrors.optJSONObject(0)?.optString("message", "Error GraphQL en Salas.")
                ?: "Error GraphQL en Salas."
            throw IOException(msg)
        }
        return root.optJSONObject("data") ?: JSONObject()
    }

    private fun postGraphql(url: String, token: String, payloadJson: String): String {
        val req = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .addHeader("Authorization", "Bearer $token")
            .post(payloadJson.toRequestBody(JSON_MEDIA))
            .build()
        client.newCall(req).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("HTTP ${resp.code} al consultar Nexus OS: $text")
            }
            return text
        }
    }
}
