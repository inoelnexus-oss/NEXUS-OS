package me.champdev.weblock

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Zero-cloud Local Watch Party manager supporting Wi-Fi (LAN TCP + UDP discovery)
 * and Bluetooth (RFCOMM SPP) simultaneously.
 *
 * Frame format:
 *   [int32 jsonLen][utf8 JSON bytes][int32 payloadLen][raw payload bytes]
 */
object LocalWatchPartyManager {

    private const val TAG = "LocalWatchParty"
    const val TCP_PORT = 45930
    const val UDP_DISCOVERY_PORT = 45931
    const val MAX_JSON_BYTES = 64 * 1024
    const val MAX_MEDIA_BYTES = 2 * 1024 * 1024
    private const val DISCOVERY_MAGIC = "NEXUS_LOCAL_PARTY_V1"
    private val BT_UUID: UUID = UUID.fromString("7b9e6c10-5c4d-4a92-9f31-8b42c5d0a214")
    private const val BT_SERVICE_NAME = "NexusLocalWatchParty"

    enum class MsgType { SYSTEM, TEXT, IMAGE, AUDIO }

    data class SyncState(
        val action: String, // "play", "pause", "seek", "heartbeat"
        val posMs: Long,
        val playing: Boolean,
        val rate: Float,
        val hostTs: Long,
        val title: String,
        val sender: String
    )

    data class ChatMessage(
        val id: String,
        val type: MsgType,
        val sender: String,
        val text: String = "",
        val localFilePath: String = "",
        val durationMs: Long = 0L,
        val timestampMs: Long = System.currentTimeMillis(),
        val fromSelf: Boolean = false
    )

    data class DiscoveredRoom(
        val ip: String,
        val port: Int,
        val hostName: String,
        val title: String,
        val lastSeenMs: Long
    )

    interface Listener {
        fun onStatusChanged(active: Boolean, isHost: Boolean, peerCount: Int, roomLabel: String)
        fun onSyncReceived(state: SyncState)
        fun onChatMessage(msg: ChatMessage)
        fun onError(message: String)
    }

    private class PeerConn(
        val label: String,
        val transport: String, // "wifi" | "bt"
        val input: DataInputStream,
        val output: DataOutputStream,
        val closeAction: () -> Unit
    ) {
        val writeLock = Any()
        var closed = false

        fun sendFrame(headerJson: String, payload: ByteArray): Boolean {
            val jb = headerJson.toByteArray(Charsets.UTF_8)
            if (jb.size > MAX_JSON_BYTES || payload.size > MAX_MEDIA_BYTES) return false
            synchronized(writeLock) {
                if (closed) return false
                return try {
                    output.writeInt(jb.size)
                    output.write(jb)
                    output.writeInt(payload.size)
                    if (payload.isNotEmpty()) output.write(payload)
                    output.flush()
                    true
                } catch (_: Throwable) {
                    false
                }
            }
        }

        fun close() {
            synchronized(writeLock) {
                if (closed) return
                closed = true
            }
            try { closeAction() } catch (_: Throwable) {}
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExec = Executors.newCachedThreadPool { r ->
        Thread(r, "local-party-io").apply { isDaemon = true }
    }
    private var heartbeatExec: ScheduledExecutorService? = null

    private val peers = CopyOnWriteArrayList<PeerConn>()
    private val listeners = CopyOnWriteArrayList<Listener>()
    private val msgHistory = CopyOnWriteArrayList<ChatMessage>()
    private val active = AtomicBoolean(false)
    private val isHostFlag = AtomicBoolean(false)
    private val sessionGen = AtomicInteger(0)

    @Volatile private var tcpServer: ServerSocket? = null
    @Volatile private var udpSocket: DatagramSocket? = null
    @Volatile private var btServer: BluetoothServerSocket? = null
    @Volatile private var localDisplayName: String = "Usuario"
    @Volatile private var currentTitle: String = ""
    @Volatile private var currentRoomLabel: String = ""
    @Volatile private var appCtx: Context? = null
    @Volatile private var stateSupplier: (() -> Pair<Long, Boolean>)? = null

    @JvmStatic fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    @JvmStatic fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    @JvmStatic fun isActive(): Boolean = active.get()
    @JvmStatic fun isHost(): Boolean = isHostFlag.get()
    @JvmStatic fun peerCount(): Int = peers.size
    @JvmStatic fun roomLabel(): String = currentRoomLabel
    @JvmStatic fun history(): List<ChatMessage> = ArrayList(msgHistory)

    @JvmStatic fun setPlaybackStateSupplier(supplier: (() -> Pair<Long, Boolean>)?) {
        stateSupplier = supplier
    }

    @JvmStatic fun setCurrentTitle(title: String?) {
        currentTitle = title?.trim().orEmpty()
    }

    @JvmStatic fun getLocalIpv4(): String {
        return try {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return ""
            var fallback = ""
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress.orEmpty()
                        if (ip.startsWith("192.168.") || ip.startsWith("10.") || ip.startsWith("172.")) {
                            return ip
                        }
                        if (fallback.isEmpty()) fallback = ip
                    }
                }
            }
            fallback
        } catch (_: Throwable) {
            ""
        }
    }

    @JvmStatic fun resolveDisplayName(ctx: Context): String {
        val nick = NhostVipManager.cachedNickname(ctx)
        if (nick.isNotBlank()) return nick.take(24)
        val disp = NhostVipManager.cachedDisplayName(ctx)
        if (disp.isNotBlank()) return disp.take(24)
        val user = NhostVipManager.cachedUsername(ctx)
        if (user.isNotBlank()) return "@${user.take(20)}"
        return Build.MODEL?.take(18)?.ifBlank { "Usuario" } ?: "Usuario"
    }

    @JvmStatic fun mediaDir(ctx: Context): File {
        val dir = File(ctx.cacheDir, "local_party_media")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    /** Confines received media strictly inside cacheDir/local_party_media/. */
    @JvmStatic fun safeMediaFile(baseDir: File, id: String, rawExt: String): File {
        val safeExt = sanitizeExt(rawExt)
        val safeId = id.replace(Regex("[^a-zA-Z0-9_-]"), "").take(24).ifBlank {
            System.currentTimeMillis().toString()
        }
        val candidate = File(baseDir, "party_${safeId}_${System.nanoTime()}.$safeExt")
        val baseCanon = baseDir.canonicalPath
        val candCanon = candidate.canonicalPath
        require(candCanon.startsWith(baseCanon + File.separator)) {
            "Ruta de archivo no permitida"
        }
        return candidate
    }

    @JvmStatic fun sanitizeExt(rawExt: String?): String {
        val e = rawExt?.lowercase()?.replace(Regex("[^a-z0-9]"), "").orEmpty()
        return when (e) {
            "jpg", "jpeg", "png", "webp", "m4a", "aac", "mp3", "ogg" -> e
            else -> "bin"
        }
    }

    @JvmStatic fun encodeSyncJson(
        action: String,
        posMs: Long,
        playing: Boolean,
        rate: Float,
        hostTs: Long,
        title: String,
        sender: String
    ): String {
        return JSONObject()
            .put("t", "SYNC")
            .put("action", action)
            .put("posMs", posMs.coerceAtLeast(0L))
            .put("playing", playing)
            .put("rate", rate.coerceIn(0.25f, 3.0f).toDouble())
            .put("hostTs", hostTs)
            .put("title", title.take(120))
            .put("sender", sender.take(32))
            .toString()
    }

    @JvmStatic fun encodeTextJson(id: String, sender: String, text: String, ts: Long): String {
        return JSONObject()
            .put("t", "MSG_TEXT")
            .put("id", id)
            .put("sender", sender.take(32))
            .put("text", text.take(1200))
            .put("ts", ts)
            .toString()
    }

    @JvmStatic fun parseSyncJson(obj: JSONObject): SyncState? {
        if (obj.optString("t") != "SYNC") return null
        return SyncState(
            action = obj.optString("action", "heartbeat"),
            posMs = obj.optLong("posMs", 0L).coerceAtLeast(0L),
            playing = obj.optBoolean("playing", false),
            rate = obj.optDouble("rate", 1.0).toFloat().coerceIn(0.25f, 3.0f),
            hostTs = obj.optLong("hostTs", System.currentTimeMillis()),
            title = obj.optString("title", ""),
            sender = obj.optString("sender", "")
        )
    }

    @JvmStatic fun startHost(ctx: Context, title: String, enableWifi: Boolean = true, enableBt: Boolean = true) {
        leave()
        appCtx = ctx.applicationContext
        localDisplayName = resolveDisplayName(ctx)
        currentTitle = title.trim()
        val gen = sessionGen.incrementAndGet()
        active.set(true)
        isHostFlag.set(true)

        val ip = getLocalIpv4()
        currentRoomLabel = if (ip.isNotEmpty()) "Sala Local · $ip:$TCP_PORT" else "Sala Local (Wi-Fi/BT)"
        postStatus()
        postSystemMessage("Sala creada por $localDisplayName" + if (ip.isNotEmpty()) " · IP: $ip" else "")

        if (enableWifi) {
            ioExec.execute { runTcpServer(gen) }
            ioExec.execute { runUdpBeacon(gen) }
        }
        if (enableBt) {
            ioExec.execute { runBtServer(ctx.applicationContext, gen) }
        }
        startHeartbeat(gen)
    }

    @JvmStatic fun joinWifi(ctx: Context, hostIp: String, port: Int = TCP_PORT) {
        val cleanIp = hostIp.trim()
        if (cleanIp.isEmpty()) {
            postError("Ingresa una IP válida de la sala local.")
            return
        }
        leave()
        appCtx = ctx.applicationContext
        localDisplayName = resolveDisplayName(ctx)
        val gen = sessionGen.incrementAndGet()
        active.set(true)
        isHostFlag.set(false)
        currentRoomLabel = "Conectando a $cleanIp…"
        postStatus()

        ioExec.execute {
            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(cleanIp, port), 5000)
                sock.tcpNoDelay = true
                if (gen != sessionGen.get()) {
                    try { sock.close() } catch (_: Throwable) {}
                    return@execute
                }
                val conn = PeerConn(
                    label = cleanIp,
                    transport = "wifi",
                    input = DataInputStream(BufferedInputStream(sock.getInputStream())),
                    output = DataOutputStream(BufferedOutputStream(sock.getOutputStream())),
                    closeAction = { sock.close() }
                )
                currentRoomLabel = "Conectado · $cleanIp"
                attachPeer(gen, conn)
                sendHello(conn)
                postSystemMessage("Conectado por Wi-Fi a $cleanIp")
                readLoop(gen, conn)
            } catch (t: Throwable) {
                if (gen == sessionGen.get()) {
                    Log.w(TAG, "Wi-Fi join failed: ${t.message}")
                    postError("No se pudo conectar a $cleanIp:$port (${t.message ?: "error"})")
                    leave()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    @JvmStatic fun joinBluetooth(ctx: Context, device: BluetoothDevice) {
        leave()
        appCtx = ctx.applicationContext
        localDisplayName = resolveDisplayName(ctx)
        val gen = sessionGen.incrementAndGet()
        active.set(true)
        isHostFlag.set(false)
        val devLabel = try { device.name ?: device.address } catch (_: SecurityException) { "Dispositivo BT" }
        currentRoomLabel = "Conectando BT · $devLabel…"
        postStatus()

        ioExec.execute {
            try {
                val sock: BluetoothSocket = device.createRfcommSocketToServiceRecord(BT_UUID)
                sock.connect()
                if (gen != sessionGen.get()) {
                    try { sock.close() } catch (_: Throwable) {}
                    return@execute
                }
                val conn = PeerConn(
                    label = devLabel,
                    transport = "bt",
                    input = DataInputStream(BufferedInputStream(sock.inputStream)),
                    output = DataOutputStream(BufferedOutputStream(sock.outputStream)),
                    closeAction = { sock.close() }
                )
                currentRoomLabel = "Bluetooth · $devLabel"
                attachPeer(gen, conn)
                sendHello(conn)
                postSystemMessage("Conectado por Bluetooth a $devLabel")
                readLoop(gen, conn)
            } catch (t: Throwable) {
                if (gen == sessionGen.get()) {
                    Log.w(TAG, "BT join failed: ${t.message}")
                    postError("No se pudo conectar por Bluetooth (${t.message ?: "verifica permiso y vinculación"})")
                    leave()
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    @JvmStatic fun pairedBluetoothDevices(ctx: Context): List<BluetoothDevice> {
        return try {
            val mgr = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter? = mgr?.adapter
            if (adapter == null || !adapter.isEnabled) emptyList()
            else adapter.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
    }

    @JvmStatic fun discoverRoomsWifi(timeoutMs: Long = 2200L, onResult: (List<DiscoveredRoom>) -> Unit) {
        ioExec.execute {
            val found = LinkedHashMap<String, DiscoveredRoom>()
            var sock: DatagramSocket? = null
            try {
                sock = DatagramSocket(UDP_DISCOVERY_PORT).apply {
                    reuseAddress = true
                    soTimeout = 450
                }
                val buf = ByteArray(1024)
                val endAt = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < endAt) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        val txt = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                        val obj = JSONObject(txt)
                        if (obj.optString("magic") == DISCOVERY_MAGIC) {
                            val ip = pkt.address?.hostAddress.orEmpty()
                            if (ip.isNotEmpty() && ip != getLocalIpv4()) {
                                found[ip] = DiscoveredRoom(
                                    ip = ip,
                                    port = obj.optInt("port", TCP_PORT),
                                    hostName = obj.optString("host", "Sala Local"),
                                    title = obj.optString("title", ""),
                                    lastSeenMs = System.currentTimeMillis()
                                )
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                        // keep scanning until deadline
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { sock?.close() } catch (_: Throwable) {}
            }
            val list = found.values.toList()
            mainHandler.post { onResult(list) }
        }
    }

    @JvmStatic fun leave() {
        sessionGen.incrementAndGet()
        active.set(false)
        isHostFlag.set(false)
        currentRoomLabel = ""
        heartbeatExec?.shutdownNow()
        heartbeatExec = null
        try { tcpServer?.close() } catch (_: Throwable) {}
        tcpServer = null
        try { udpSocket?.close() } catch (_: Throwable) {}
        udpSocket = null
        try { btServer?.close() } catch (_: Throwable) {}
        btServer = null
        for (p in peers) p.close()
        peers.clear()
        postStatus()
    }

    @JvmStatic fun broadcastSync(action: String, posMs: Long, playing: Boolean, rate: Float = 1.0f) {
        if (!active.get()) return
        val json = encodeSyncJson(
            action = action,
            posMs = posMs,
            playing = playing,
            rate = rate,
            hostTs = System.currentTimeMillis(),
            title = currentTitle,
            sender = localDisplayName
        )
        broadcastRaw(json, ByteArray(0), exclude = null)
    }

    @JvmStatic fun sendTextMessage(rawText: String) {
        val text = rawText.trim()
        if (text.isEmpty() || !active.get()) return
        val id = UUID.randomUUID().toString().take(8)
        val ts = System.currentTimeMillis()
        val json = encodeTextJson(id, localDisplayName, text, ts)
        val msg = ChatMessage(
            id = id,
            type = MsgType.TEXT,
            sender = localDisplayName,
            text = text,
            timestampMs = ts,
            fromSelf = true
        )
        addAndDispatch(msg)
        broadcastRaw(json, ByteArray(0), exclude = null)
    }

    @JvmStatic fun sendMediaBytes(type: MsgType, bytes: ByteArray, ext: String, durationMs: Long = 0L): Boolean {
        if (!active.get()) return false
        if (bytes.isEmpty() || bytes.size > MAX_MEDIA_BYTES) {
            postError("El archivo supera el límite de 2 MB para la sala local.")
            return false
        }
        val ctx = appCtx ?: return false
        val id = UUID.randomUUID().toString().take(8)
        val ts = System.currentTimeMillis()
        val safeExt = sanitizeExt(ext)
        val saved = try {
            val f = safeMediaFile(mediaDir(ctx), id, safeExt)
            FileOutputStream(f).use { it.write(bytes) }
            f
        } catch (t: Throwable) {
            postError("No se pudo guardar el archivo local.")
            return false
        }
        val tStr = if (type == MsgType.IMAGE) "MSG_IMAGE" else "MSG_AUDIO"
        val header = JSONObject()
            .put("t", tStr)
            .put("id", id)
            .put("sender", localDisplayName.take(32))
            .put("ext", safeExt)
            .put("durMs", durationMs.coerceAtLeast(0L))
            .put("ts", ts)
            .toString()
        val msg = ChatMessage(
            id = id,
            type = type,
            sender = localDisplayName,
            localFilePath = saved.absolutePath,
            durationMs = durationMs,
            timestampMs = ts,
            fromSelf = true
        )
        addAndDispatch(msg)
        ioExec.execute { broadcastRaw(header, bytes, exclude = null) }
        return true
    }

    private fun runTcpServer(gen: Int) {
        try {
            val server = ServerSocket(TCP_PORT)
            server.reuseAddress = true
            tcpServer = server
            while (gen == sessionGen.get()) {
                val sock = server.accept()
                sock.tcpNoDelay = true
                val ip = sock.inetAddress?.hostAddress ?: "Wi-Fi"
                val conn = PeerConn(
                    label = ip,
                    transport = "wifi",
                    input = DataInputStream(BufferedInputStream(sock.getInputStream())),
                    output = DataOutputStream(BufferedOutputStream(sock.getOutputStream())),
                    closeAction = { sock.close() }
                )
                ioExec.execute {
                    attachPeer(gen, conn)
                    sendHello(conn)
                    postSystemMessage("$ip se unió por Wi-Fi")
                    sendImmediateSnapshot(conn)
                    readLoop(gen, conn)
                }
            }
        } catch (_: Throwable) {
            // Expected on close()
        }
    }

    @SuppressLint("MissingPermission")
    private fun runBtServer(ctx: Context, gen: Int) {
        try {
            val mgr = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = mgr?.adapter ?: return
            if (!adapter.isEnabled) return
            val server = adapter.listenUsingRfcommWithServiceRecord(BT_SERVICE_NAME, BT_UUID)
            btServer = server
            while (gen == sessionGen.get()) {
                val sock = server.accept()
                val label = try { sock.remoteDevice?.name ?: sock.remoteDevice?.address ?: "Bluetooth" } catch (_: SecurityException) { "Bluetooth" }
                val conn = PeerConn(
                    label = label,
                    transport = "bt",
                    input = DataInputStream(BufferedInputStream(sock.inputStream)),
                    output = DataOutputStream(BufferedOutputStream(sock.outputStream)),
                    closeAction = { sock.close() }
                )
                ioExec.execute {
                    attachPeer(gen, conn)
                    sendHello(conn)
                    postSystemMessage("$label se unió por Bluetooth")
                    sendImmediateSnapshot(conn)
                    readLoop(gen, conn)
                }
            }
        } catch (_: SecurityException) {
            postSystemMessage("Bluetooth no disponible (sin permiso o desactivado). Wi-Fi activo.")
        } catch (_: Throwable) {
            // Expected on close()
        }
    }

    private fun runUdpBeacon(gen: Int) {
        try {
            val sock = DatagramSocket()
            sock.broadcast = true
            udpSocket = sock
            val bcast = InetAddress.getByName("255.255.255.255")
            while (gen == sessionGen.get()) {
                val payload = JSONObject()
                    .put("magic", DISCOVERY_MAGIC)
                    .put("port", TCP_PORT)
                    .put("host", localDisplayName.take(24))
                    .put("title", currentTitle.take(64))
                    .toString()
                    .toByteArray(Charsets.UTF_8)
                try {
                    sock.send(DatagramPacket(payload, payload.size, bcast, UDP_DISCOVERY_PORT))
                } catch (_: Throwable) {}
                Thread.sleep(1500)
            }
        } catch (_: Throwable) {
            // Expected on interrupt/close
        }
    }

    private fun startHeartbeat(gen: Int) {
        heartbeatExec?.shutdownNow()
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "local-party-hb").apply { isDaemon = true }
        }
        heartbeatExec = exec
        exec.scheduleAtFixedRate({
            if (gen != sessionGen.get() || !isHostFlag.get()) return@scheduleAtFixedRate
            if (peers.isEmpty()) return@scheduleAtFixedRate
            val st = stateSupplier?.invoke() ?: return@scheduleAtFixedRate
            broadcastSync("heartbeat", st.first, st.second, 1.0f)
        }, 2, 2, TimeUnit.SECONDS)
    }

    private fun sendImmediateSnapshot(conn: PeerConn) {
        val st = stateSupplier?.invoke() ?: return
        val json = encodeSyncJson("heartbeat", st.first, st.second, 1.0f, System.currentTimeMillis(), currentTitle, localDisplayName)
        conn.sendFrame(json, ByteArray(0))
    }

    private fun sendHello(conn: PeerConn) {
        val json = JSONObject()
            .put("t", "HELLO")
            .put("name", localDisplayName.take(32))
            .put("title", currentTitle.take(120))
            .toString()
        conn.sendFrame(json, ByteArray(0))
    }

    private fun attachPeer(gen: Int, conn: PeerConn) {
        if (gen != sessionGen.get()) {
            conn.close()
            return
        }
        peers.add(conn)
        postStatus()
    }

    private fun readLoop(gen: Int, conn: PeerConn) {
        try {
            while (gen == sessionGen.get() && !conn.closed) {
                val jsonLen = conn.input.readInt()
                if (jsonLen <= 0 || jsonLen > MAX_JSON_BYTES) break
                val jsonBytes = ByteArray(jsonLen)
                conn.input.readFully(jsonBytes)
                val payloadLen = conn.input.readInt()
                if (payloadLen < 0 || payloadLen > MAX_MEDIA_BYTES) break
                val payload = if (payloadLen > 0) ByteArray(payloadLen).also { conn.input.readFully(it) } else ByteArray(0)

                val headerStr = String(jsonBytes, Charsets.UTF_8)
                val obj = JSONObject(headerStr)
                handleIncoming(obj, headerStr, payload, conn)
            }
        } catch (_: Throwable) {
            // Peer disconnected
        } finally {
            conn.close()
            peers.remove(conn)
            if (gen == sessionGen.get()) {
                postStatus()
                postSystemMessage("${conn.label} salió de la sala")
            }
        }
    }

    private fun handleIncoming(obj: JSONObject, rawHeader: String, payload: ByteArray, from: PeerConn) {
        when (obj.optString("t")) {
            "HELLO" -> {
                val title = obj.optString("title", "")
                if (title.isNotEmpty() && !isHostFlag.get()) {
                    currentTitle = title
                }
            }
            "SYNC" -> {
                val st = parseSyncJson(obj) ?: return
                mainHandler.post { for (l in listeners) l.onSyncReceived(st) }
                if (isHostFlag.get()) {
                    broadcastRaw(rawHeader, ByteArray(0), exclude = from)
                }
            }
            "MSG_TEXT" -> {
                val msg = ChatMessage(
                    id = obj.optString("id", UUID.randomUUID().toString().take(8)),
                    type = MsgType.TEXT,
                    sender = obj.optString("sender", from.label).take(32),
                    text = obj.optString("text", "").take(1200),
                    timestampMs = obj.optLong("ts", System.currentTimeMillis()),
                    fromSelf = false
                )
                addAndDispatch(msg)
                if (isHostFlag.get()) {
                    broadcastRaw(rawHeader, ByteArray(0), exclude = from)
                }
            }
            "MSG_IMAGE", "MSG_AUDIO" -> {
                val ctx = appCtx ?: return
                if (payload.isEmpty()) return
                val id = obj.optString("id", UUID.randomUUID().toString().take(8))
                val ext = sanitizeExt(obj.optString("ext", if (obj.optString("t") == "MSG_IMAGE") "jpg" else "m4a"))
                val file = try {
                    safeMediaFile(mediaDir(ctx), id, ext).also { f ->
                        FileOutputStream(f).use { it.write(payload) }
                    }
                } catch (_: Throwable) {
                    return
                }
                val type = if (obj.optString("t") == "MSG_IMAGE") MsgType.IMAGE else MsgType.AUDIO
                val msg = ChatMessage(
                    id = id,
                    type = type,
                    sender = obj.optString("sender", from.label).take(32),
                    localFilePath = file.absolutePath,
                    durationMs = obj.optLong("durMs", 0L).coerceAtLeast(0L),
                    timestampMs = obj.optLong("ts", System.currentTimeMillis()),
                    fromSelf = false
                )
                addAndDispatch(msg)
                if (isHostFlag.get()) {
                    broadcastRaw(rawHeader, payload, exclude = from)
                }
            }
        }
    }

    private fun broadcastRaw(headerJson: String, payload: ByteArray, exclude: PeerConn?) {
        for (p in peers) {
            if (p === exclude) continue
            if (!p.sendFrame(headerJson, payload)) {
                p.close()
                peers.remove(p)
                postStatus()
            }
        }
    }

    private fun addAndDispatch(msg: ChatMessage) {
        msgHistory.add(msg)
        while (msgHistory.size > 150) msgHistory.removeAt(0)
        mainHandler.post { for (l in listeners) l.onChatMessage(msg) }
    }

    private fun postSystemMessage(text: String) {
        val msg = ChatMessage(
            id = UUID.randomUUID().toString().take(8),
            type = MsgType.SYSTEM,
            sender = "Sala Local",
            text = text,
            timestampMs = System.currentTimeMillis(),
            fromSelf = false
        )
        addAndDispatch(msg)
    }

    private fun postStatus() {
        val a = active.get()
        val h = isHostFlag.get()
        val c = peers.size
        val lbl = currentRoomLabel
        mainHandler.post { for (l in listeners) l.onStatusChanged(a, h, c, lbl) }
    }

    private fun postError(msg: String) {
        mainHandler.post { for (l in listeners) l.onError(msg) }
    }
}
