package me.champdev.weblock

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Cliente de chat efímero en vivo por sala usando Supabase Realtime Broadcast.
 *
 * - Canal exclusivo: `realtime:chat_room_<room_id>`
 * - 100% en memoria (efímero): NUNCA persiste mensajes en Supabase Postgres ni en Nhost ni en disco.
 * - Solo texto plano + emojis (<= 500 caracteres). Rechaza estrictamente imágenes, archivos, stickers, base64 y URLs multimedia.
 */
object SupabaseRealtimeChatClient {

    private const val TAG = "SupabaseRoomChat"

    const val SUPABASE_URL = "https://cadcfhafzdgzrzrfuiaj.supabase.co"
    const val SUPABASE_ANON_KEY = "sb_publishable_soLc8KggcO1WAMYz5oIVig_rGycnbaY"
    const val MAX_MESSAGE_LENGTH = 500

    private val FORBIDDEN_MEDIA_REGEX = Regex(
        pattern = "(?i)(data:image/|base64,|file://|content://|<img\\b|!\\[.*\\]\\(|\\.(png|jpe?g|gif|webp|bmp|svg|heic|mp4|mkv|webm|mov|avi|mp3|wav|pdf|zip|apk)(\\?.*)?$|giphy\\.com|tenor\\.com)",
        options = setOf(RegexOption.IGNORE_CASE)
    )

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
    }

    sealed class ValidationResult {
        data class Valid(val sanitizedText: String) : ValidationResult()
        data class Invalid(val reason: String) : ValidationResult()
    }

    interface Listener {
        fun onConnected()
        fun onMessagesUpdated(messages: List<LiveChatMessage>)
        fun onError(reason: String)
        fun onDisconnected()
    }

    @JvmStatic
    fun buildRealtimeWebSocketUrl(
        supabaseUrl: String = SUPABASE_URL,
        anonKey: String = SUPABASE_ANON_KEY
    ): String {
        val base = supabaseUrl.trim().trimEnd('/')
        val wsBase = when {
            base.startsWith("https://") -> "wss://" + base.removePrefix("https://")
            base.startsWith("http://") -> "ws://" + base.removePrefix("http://")
            else -> base
        }
        return "$wsBase/realtime/v1/websocket?apikey=$anonKey&vsn=1.0.0"
    }

    @JvmStatic
    fun channelTopicForRoom(roomId: String): String = "realtime:chat_room_${roomId.trim()}"

    @JvmStatic
    fun validatePlainTextMessage(raw: String?): ValidationResult {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) {
            return ValidationResult.Invalid("Escribe un mensaje antes de enviar.")
        }
        if (clean.length > MAX_MESSAGE_LENGTH) {
            return ValidationResult.Invalid("El mensaje no puede superar $MAX_MESSAGE_LENGTH caracteres.")
        }
        if (FORBIDDEN_MEDIA_REGEX.containsMatchIn(clean)) {
            return ValidationResult.Invalid("Solo se permiten texto y emojis (sin fotos, archivos ni stickers).")
        }
        return ValidationResult.Valid(clean)
    }

    @JvmStatic
    fun openSession(
        roomId: String,
        senderId: String,
        senderName: String,
        listener: Listener,
        wsUrlOverride: String? = null
    ): RoomChatSession {
        return RoomChatSession(
            roomId = roomId.trim(),
            senderId = senderId.trim().ifEmpty { "anon_${UUID.randomUUID().toString().take(8)}" },
            senderName = senderName.trim().ifEmpty { "Usuario Nexus" },
            listener = listener,
            wsUrl = wsUrlOverride ?: buildRealtimeWebSocketUrl()
        ).also { it.connect() }
    }

    class RoomChatSession internal constructor(
        val roomId: String,
        val senderId: String,
        val senderName: String,
        private val listener: Listener,
        private val wsUrl: String
    ) {
        private val topic = channelTopicForRoom(roomId)
        private val messages = CopyOnWriteArrayList<LiveChatMessage>()
        private val refSeq = AtomicInteger(1)
        private val joined = AtomicBoolean(false)
        private val closed = AtomicBoolean(false)
        private val scheduler: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor()
        @Volatile private var webSocket: WebSocket? = null

        fun currentMessages(): List<LiveChatMessage> = messages.toList()

        internal fun connect() {
            val req = Request.Builder().url(wsUrl).build()
            webSocket = client.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (closed.get()) {
                        webSocket.close(1000, "closed")
                        return
                    }
                    val joinFrame = JSONObject()
                        .put("topic", topic)
                        .put("event", "phx_join")
                        .put(
                            "payload",
                            JSONObject().put(
                                "config",
                                JSONObject().put(
                                    "broadcast",
                                    JSONObject()
                                        .put("self", true)
                                        .put("ack", false)
                                )
                            )
                        )
                        .put("ref", refSeq.getAndIncrement().toString())
                    webSocket.send(joinFrame.toString())

                    scheduler.scheduleWithFixedDelay({
                        if (closed.get()) return@scheduleWithFixedDelay
                        val hb = JSONObject()
                            .put("topic", "phoenix")
                            .put("event", "heartbeat")
                            .put("payload", JSONObject())
                            .put("ref", refSeq.getAndIncrement().toString())
                        runCatching { webSocket.send(hb.toString()) }
                    }, 25, 25, TimeUnit.SECONDS)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (closed.get()) return
                    val frame = runCatching { JSONObject(text) }.getOrNull() ?: return
                    val event = frame.optString("event", "")
                    val frameTopic = frame.optString("topic", "")
                    val payload = frame.optJSONObject("payload")

                    when (event) {
                        "phx_reply" -> {
                            if (frameTopic == topic && payload?.optString("status") == "ok") {
                                if (joined.compareAndSet(false, true)) {
                                    listener.onConnected()
                                }
                            } else if (frameTopic == topic && payload?.optString("status") == "error") {
                                listener.onError("No se pudo conectar al chat de la sala.")
                            }
                        }
                        "broadcast" -> {
                            if (frameTopic != topic || payload == null) return
                            val inner = payload.optJSONObject("payload") ?: return
                            val rawText = inner.optString("text", "")
                            val valid = validatePlainTextMessage(rawText)
                            if (valid !is ValidationResult.Valid) return
                            val msg = LiveChatMessage(
                                id = inner.optString("id", UUID.randomUUID().toString()),
                                senderName = inner.optString("senderName", "Usuario").take(40),
                                senderId = inner.optString("senderId", ""),
                                text = valid.sanitizedText,
                                sentAtMs = inner.optLong("timestampMs", System.currentTimeMillis())
                            )
                            if (messages.none { it.id == msg.id }) {
                                messages.add(msg)
                                while (messages.size > 150) {
                                    messages.removeAt(0)
                                }
                                listener.onMessagesUpdated(messages.toList())
                            }
                        }
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (!closed.get()) {
                        Log.w(TAG, "Realtime broadcast error: ${t.message}")
                        listener.onError("Conexión de chat interrumpida.")
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!closed.get()) listener.onDisconnected()
                }
            })
        }

        fun sendMessage(rawText: String): ValidationResult {
            val validation = validatePlainTextMessage(rawText)
            if (validation !is ValidationResult.Valid) return validation

            val msg = LiveChatMessage(
                id = UUID.randomUUID().toString(),
                senderName = senderName.take(40),
                senderId = senderId,
                text = validation.sanitizedText,
                sentAtMs = System.currentTimeMillis()
            )
            val broadcastPayload = JSONObject()
                .put("topic", topic)
                .put("event", "broadcast")
                .put(
                    "payload",
                    JSONObject()
                        .put("type", "broadcast")
                        .put("event", "chat_message")
                        .put(
                            "payload",
                            JSONObject()
                                .put("id", msg.id)
                                .put("roomId", roomId)
                                .put("senderId", msg.senderId)
                                .put("senderName", msg.senderName)
                                .put("text", msg.text)
                                .put("timestampMs", msg.sentAtMs)
                        )
                )
                .put("ref", refSeq.getAndIncrement().toString())

            val ws = webSocket
            if (ws == null) {
                return ValidationResult.Invalid("Chat desconectado. Reintentando conexión…")
            }
            val sent = runCatching { ws.send(broadcastPayload.toString()) }.getOrDefault(false)
            if (!sent) {
                return ValidationResult.Invalid("No se pudo enviar el mensaje en este momento.")
            }
            if (messages.none { it.id == msg.id }) {
                messages.add(msg)
                while (messages.size > 150) messages.removeAt(0)
                listener.onMessagesUpdated(messages.toList())
            }
            return validation
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                runCatching {
                    val leaveFrame = JSONObject()
                        .put("topic", topic)
                        .put("event", "phx_leave")
                        .put("payload", JSONObject())
                        .put("ref", refSeq.getAndIncrement().toString())
                    webSocket?.send(leaveFrame.toString())
                    webSocket?.close(1000, "room_left")
                }
                messages.clear()
                scheduler.shutdownNow()
            }
        }
    }
}
