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
    const val TCP_FILE_PORT = 45932
    const val MAX_JSON_BYTES = 64 * 1024
    const val MAX_MEDIA_BYTES = 2 * 1024 * 1024
    private const val DISCOVERY_MAGIC = "NEXUS_LOCAL_PARTY_V1"
    private val BT_UUID: UUID = UUID.fromString("7b9e6c10-5c4d-4a92-9f31-8b42c5d0a214")
    private const val BT_SERVICE_NAME = "NexusLocalWatchParty"

    enum class MsgType { SYSTEM, TEXT, IMAGE, AUDIO }

    enum class SyncHealth { IDLE, SYNCING, SYNCED, DRIFTING, BUFFERING, RECONNECTING }

    enum class DriftMode { NONE, RATE_NUDGE, HARD_SEEK }

    data class DriftCorrection(
        val mode: DriftMode,
        val playbackRate: Float,
        val driftMs: Long,
        val health: SyncHealth
    )

    data class Telemetry(
        val rttMs: Long = -1L,
        val clockOffsetMs: Long = 0L,
        val driftMs: Long = 0L,
        val health: SyncHealth = SyncHealth.IDLE,
        val bufferingPeer: String = "",
        val lastSyncTs: Long = 0L
    )

    /**
     * NTP-inspired minimum-RTT clock offset estimator with spike rejection and EMA RTT smoothing.
     * Thread-safe and pure JVM (unit-testable without Android runtime).
     */
    class ClockEstimator(private val maxSamples: Int = 5) {
        private data class Sample(val rttMs: Long, val offsetMs: Long)
        private val samples = ArrayDeque<Sample>()
        private var emaRttMs: Double = -1.0
        private var currentOffsetMs: Long = 0L

        @Synchronized
        fun recordSample(clientSendMs: Long, hostTsMs: Long, clientRecvMs: Long): Pair<Long, Long> {
            val rtt = (clientRecvMs - clientSendMs).coerceIn(0L, 10_000L)
            val rawOffset = hostTsMs - (clientSendMs + rtt / 2L)

            if (samples.size >= 3) {
                val sortedRtts = samples.map { it.rttMs }.sorted()
                val median = sortedRtts[sortedRtts.size / 2].coerceAtLeast(1L)
                if (rtt > (median * 2.5).toLong() && rtt > 80L) {
                    // Reject isolated Wi-Fi queuing spike, keep existing offset & lightly nudge RTT
                    emaRttMs = if (emaRttMs < 0.0) rtt.toDouble() else emaRttMs * 0.90 + rtt * 0.10
                    return Pair(Math.round(emaRttMs), currentOffsetMs)
                }
            }

            samples.addLast(Sample(rtt, rawOffset))
            while (samples.size > maxSamples) samples.removeFirst()

            // Minimum-RTT sample minimizes asymmetric network delay error
            val best = samples.minByOrNull { it.rttMs }
            if (best != null) currentOffsetMs = best.offsetMs

            emaRttMs = if (emaRttMs < 0.0) rtt.toDouble() else emaRttMs * 0.65 + rtt * 0.35
            return Pair(Math.round(emaRttMs), currentOffsetMs)
        }

        @Synchronized fun rttMs(): Long = if (emaRttMs < 0.0) -1L else Math.round(emaRttMs)
        @Synchronized fun offsetMs(): Long = currentOffsetMs
        @Synchronized fun estimatedHostNow(localNowMs: Long): Long = localNowMs + currentOffsetMs

        @Synchronized
        fun reset() {
            samples.clear()
            emaRttMs = -1.0
            currentOffsetMs = 0L
        }
    }

    @JvmStatic
    fun computeDriftCorrection(
        signedDriftMs: Long,
        baseRate: Float,
        forceSeek: Boolean,
        wasNudging: Boolean
    ): DriftCorrection {
        val safeBase = baseRate.coerceIn(0.25f, 3.0f)
        val absDrift = kotlin.math.abs(signedDriftMs)
        if (forceSeek || absDrift > 900L) {
            return DriftCorrection(DriftMode.HARD_SEEK, safeBase, signedDriftMs, SyncHealth.SYNCING)
        }
        val enterNudge = absDrift > 180L
        val keepNudge = wasNudging && absDrift > 120L
        if (enterNudge || keepNudge) {
            val delta = if (signedDriftMs > 0L) 0.05f else -0.05f
            val rate = (safeBase + delta).coerceIn(0.5f, 2.5f)
            return DriftCorrection(DriftMode.RATE_NUDGE, rate, signedDriftMs, SyncHealth.DRIFTING)
        }
        return DriftCorrection(DriftMode.NONE, safeBase, signedDriftMs, SyncHealth.SYNCED)
    }

    @JvmStatic
    fun computeCompensatedTarget(state: SyncState, localNowMs: Long = System.currentTimeMillis()): Long {
        val basePos = state.posMs.coerceAtLeast(0L)
        if (!state.playing) return basePos
        val hostNow = if (isHostFlag.get()) localNowMs else clockEstimator.estimatedHostNow(localNowMs)
        val elapsedMs = (hostNow - state.hostTs).coerceIn(0L, 3000L)
        val rate = state.rate.coerceIn(0.25f, 3.0f)
        return basePos + (elapsedMs * rate).toLong()
    }

    data class SyncState(
        val action: String, // "play", "pause", "seek", "heartbeat"
        val posMs: Long,
        val playing: Boolean,
        val rate: Float,
        val hostTs: Long,
        val title: String,
        val sender: String
    )

    data class VideoOffer(
        val fileId: String,
        val title: String,
        val fileName: String,
        val ext: String,
        val mimeType: String,
        val sizeBytes: Long,
        val hostIp: String,
        val filePort: Int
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

    data class SharedVideoSource(
        val offer: VideoOffer,
        val localFile: File?,
        val contentUri: android.net.Uri?
    )

    interface Listener {
        fun onStatusChanged(active: Boolean, isHost: Boolean, peerCount: Int, roomLabel: String)
        fun onSyncReceived(state: SyncState)
        fun onChatMessage(msg: ChatMessage)
        fun onError(message: String)
        fun onVideoOffer(offer: VideoOffer) {}
        fun onVideoTransferProgress(fileId: String, receivedBytes: Long, totalBytes: Long, speedBps: Long) {}
        fun onVideoReady(localFile: File, offer: VideoOffer) {}
        fun onVideoTransferError(message: String) {}
        fun onTelemetryUpdated(telemetry: Telemetry) {}
    }

    private class PeerConn(
        val label: String,
        val transport: String, // "wifi" | "bt"
        val input: DataInputStream,
        val output: DataOutputStream,
        val closeAction: () -> Unit
    ) {
        val writeLock = Any()
        @Volatile var closed = false
        @Volatile var lastRxMs: Long = System.currentTimeMillis()
        @Volatile var peerBuffering: Boolean = false
        @Volatile var peerName: String = label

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
    @Volatile private var fileServer: ServerSocket? = null
    @Volatile private var udpSocket: DatagramSocket? = null
    @Volatile private var btServer: BluetoothServerSocket? = null
    @Volatile private var multicastLock: android.net.wifi.WifiManager.MulticastLock? = null
    @Volatile private var localDisplayName: String = "Usuario"
    @Volatile private var currentTitle: String = ""
    @Volatile private var currentRoomLabel: String = ""
    @Volatile private var appCtx: Context? = null
    @Volatile private var stateSupplier: (() -> Pair<Long, Boolean>)? = null
    @Volatile private var sharedVideo: SharedVideoSource? = null
    @Volatile private var lastReceivedVideoFile: File? = null
    @Volatile private var lastVideoOffer: VideoOffer? = null
    @Volatile private var lastHostIp: String = ""
    private val transferGen = AtomicInteger(0)
    private val clockEstimator = ClockEstimator(5)
    @Volatile private var currentTelemetry = Telemetry()
    @Volatile private var lastHeartbeatSentMs = 0L
    @Volatile private var lastPingSentMs = 0L
    @Volatile private var lastAnyRxMs = 0L
    @Volatile private var localBuffering = false

    @JvmStatic fun currentTelemetry(): Telemetry = currentTelemetry

    @JvmStatic fun reportLocalBuffering(buffering: Boolean) {
        if (localBuffering == buffering) return
        localBuffering = buffering
        if (!active.get()) return
        val json = JSONObject()
            .put("t", "PEER_BUFFERING")
            .put("buffering", buffering)
            .put("sender", localDisplayName.take(32))
            .toString()
        broadcastRaw(json, ByteArray(0), exclude = null)
        refreshTelemetry(healthOverride = if (buffering) SyncHealth.BUFFERING else null)
    }

    @JvmStatic fun reportSyncDrift(driftMs: Long, health: SyncHealth) {
        val now = System.currentTimeMillis()
        currentTelemetry = currentTelemetry.copy(
            rttMs = clockEstimator.rttMs(),
            clockOffsetMs = clockEstimator.offsetMs(),
            driftMs = driftMs,
            health = if (localBuffering || activeBufferingPeer().isNotEmpty()) SyncHealth.BUFFERING else health,
            bufferingPeer = if (localBuffering) "Tú" else activeBufferingPeer(),
            lastSyncTs = now
        )
        postTelemetry()
    }

    private fun activeBufferingPeer(): String {
        for (p in peers) if (p.peerBuffering) return p.peerName
        return ""
    }

    private fun refreshTelemetry(healthOverride: SyncHealth? = null) {
        val bufWho = if (localBuffering) "Tú" else activeBufferingPeer()
        val nextHealth = when {
            !active.get() -> SyncHealth.IDLE
            healthOverride != null -> healthOverride
            bufWho.isNotEmpty() -> SyncHealth.BUFFERING
            peers.isEmpty() -> SyncHealth.IDLE
            isHostFlag.get() -> SyncHealth.SYNCED
            currentTelemetry.health == SyncHealth.IDLE -> SyncHealth.SYNCING
            else -> currentTelemetry.health
        }
        currentTelemetry = currentTelemetry.copy(
            rttMs = clockEstimator.rttMs(),
            clockOffsetMs = clockEstimator.offsetMs(),
            health = nextHealth,
            bufferingPeer = bufWho
        )
        postTelemetry()
    }

    private fun postTelemetry() {
        val snap = currentTelemetry
        mainHandler.post { for (l in listeners) l.onTelemetryUpdated(snap) }
    }

    @JvmStatic fun isWifiEnabled(ctx: Context): Boolean {
        return try {
            val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            if (wm != null && wm.isWifiEnabled) return true
            val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
            if (cm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val net = cm.activeNetwork
                val caps = if (net != null) cm.getNetworkCapabilities(net) else null
                if (caps != null && caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)) return true
            }
            false
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic fun isBluetoothEnabled(ctx: Context): Boolean {
        return try {
            val mgr = ctx.applicationContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = mgr?.adapter ?: return false
            adapter.isEnabled
        } catch (_: Throwable) {
            false
        }
    }

    @JvmStatic fun areWifiAndBtActive(ctx: Context): Boolean = isWifiEnabled(ctx) && isBluetoothEnabled(ctx)

    @JvmStatic fun currentVideoOffer(): VideoOffer? = sharedVideo?.offer ?: lastVideoOffer
    @JvmStatic fun currentReceivedVideoFile(): File? = lastReceivedVideoFile

    @JvmStatic fun retryVideoTransfer(): Boolean {
        val offer = lastVideoOffer ?: return false
        if (!active.get() || isHostFlag.get()) return false
        downloadVideoFromHost(offer)
        return true
    }

    @JvmStatic fun videoDir(ctx: Context): File {
        val dir = File(ctx.cacheDir, "local_party_videos")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    @JvmStatic fun sanitizeVideoExt(rawExt: String?): String {
        val e = rawExt?.lowercase()?.replace(Regex("[^a-z0-9]"), "").orEmpty()
        return when (e) {
            "mp4", "mkv", "webm", "mov", "m4v", "ts", "3gp", "avi" -> e
            else -> "mp4"
        }
    }

    @JvmStatic fun safeVideoFile(baseDir: File, fileId: String, rawExt: String): File {
        val safeExt = sanitizeVideoExt(rawExt)
        val safeId = fileId.replace(Regex("[^a-zA-Z0-9_-]"), "").take(32).ifBlank {
            System.currentTimeMillis().toString()
        }
        val candidate = File(baseDir, "party_vid_$safeId.$safeExt")
        val baseCanon = baseDir.canonicalPath
        val candCanon = candidate.canonicalPath
        require(candCanon.startsWith(baseCanon + File.separator)) {
            "Ruta de video no permitida"
        }
        return candidate
    }

    @JvmStatic fun setSharedVideo(
        ctx: Context,
        title: String,
        fileName: String,
        ext: String,
        mimeType: String,
        sizeBytes: Long,
        localFile: File?,
        contentUri: android.net.Uri?
    ): VideoOffer {
        appCtx = ctx.applicationContext
        val cleanExt = sanitizeVideoExt(ext)
        val ip = getLocalIpv4()
        val idSource = (localFile?.absolutePath ?: contentUri?.toString() ?: title) + "_" + sizeBytes
        val fileId = UUID.nameUUIDFromBytes(idSource.toByteArray(Charsets.UTF_8)).toString().replace("-", "").take(16)
        val offer = VideoOffer(
            fileId = fileId,
            title = title.trim().ifEmpty { fileName.ifEmpty { "Video Local" } }.take(120),
            fileName = fileName.ifEmpty { "video.$cleanExt" }.take(120),
            ext = cleanExt,
            mimeType = mimeType.ifEmpty { "video/$cleanExt" },
            sizeBytes = sizeBytes.coerceAtLeast(0L),
            hostIp = ip,
            filePort = TCP_FILE_PORT
        )
        sharedVideo = SharedVideoSource(offer, localFile, contentUri)
        lastVideoOffer = offer
        currentTitle = offer.title
        if (isHostFlag.get() && active.get()) {
            val gen = sessionGen.get()
            if (fileServer == null || fileServer?.isClosed == true) {
                ioExec.execute { runFileServer(gen) }
            }
            broadcastVideoOffer(offer, null)
            postSystemMessage("Video listo para compartir: ${offer.title}")
        }
        return offer
    }

    private fun broadcastVideoOffer(offer: VideoOffer, onlyTo: PeerConn?) {
        val json = JSONObject()
            .put("t", "VIDEO_OFFER")
            .put("fileId", offer.fileId)
            .put("title", offer.title)
            .put("fileName", offer.fileName)
            .put("ext", offer.ext)
            .put("mimeType", offer.mimeType)
            .put("sizeBytes", offer.sizeBytes)
            .put("hostIp", offer.hostIp.ifEmpty { getLocalIpv4() })
            .put("filePort", offer.filePort)
            .toString()
        if (onlyTo != null) {
            onlyTo.sendFrame(json, ByteArray(0))
        } else {
            broadcastRaw(json, ByteArray(0), exclude = null)
        }
    }

    private fun runFileServer(gen: Int) {
        try {
            val srv = ServerSocket()
            srv.reuseAddress = true
            srv.bind(InetSocketAddress(TCP_FILE_PORT))
            fileServer = srv
            while (gen == sessionGen.get()) {
                val sock = srv.accept()
                sock.tcpNoDelay = true
                sock.soTimeout = 30000
                ioExec.execute { serveVideoClient(sock) }
            }
        } catch (t: Throwable) {
            if (gen == sessionGen.get()) {
                Log.w(TAG, "File server error: ${t.message}")
            }
        }
    }

    private fun serveVideoClient(sock: Socket) {
        try {
            val src = sharedVideo ?: return
            val ctx = appCtx ?: return
            val input = DataInputStream(BufferedInputStream(sock.getInputStream()))
            val reqFileId = input.readUTF()
            val startOffset = input.readLong().coerceAtLeast(0L)
            if (reqFileId != src.offer.fileId) return

            val out = BufferedOutputStream(sock.getOutputStream(), 128 * 1024)
            val dataOut = DataOutputStream(out)
            val total = src.offer.sizeBytes
            dataOut.writeLong(total)
            dataOut.flush()

            val buf = ByteArray(128 * 1024)
            val stream: java.io.InputStream = when {
                src.localFile != null && src.localFile.exists() -> {
                    val fis = java.io.FileInputStream(src.localFile)
                    if (startOffset > 0L) fis.channel.position(startOffset)
                    fis
                }
                src.contentUri != null -> {
                    val raw = ctx.contentResolver.openInputStream(src.contentUri) ?: return
                    if (startOffset > 0L) {
                        var toSkip = startOffset
                        while (toSkip > 0L) {
                            val s = raw.skip(toSkip)
                            if (s <= 0L) break
                            toSkip -= s
                        }
                    }
                    raw
                }
                else -> return
            }
            stream.use { ins ->
                while (active.get() && !sock.isClosed) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
                out.flush()
            }
        } catch (t: Throwable) {
            Log.w(TAG, "serveVideoClient error: ${t.message}")
        } finally {
            try { sock.close() } catch (_: Throwable) { }
        }
    }

    private fun downloadVideoFromHost(offer: VideoOffer) {
        val ctx = appCtx ?: return
        val myGen = transferGen.incrementAndGet()
        val targetIp = offer.hostIp.ifEmpty { lastHostIp }
        if (targetIp.isEmpty()) {
            mainHandler.post { for (l in listeners) l.onVideoTransferError("No se encontró la IP Wi-Fi del anfitrión.") }
            return
        }
        val destFile = safeVideoFile(videoDir(ctx), offer.fileId, offer.ext)
        // Reuse already downloaded complete file immediately
        if (offer.sizeBytes > 0L && destFile.exists() && destFile.length() == offer.sizeBytes) {
            lastReceivedVideoFile = destFile
            notifyVideoReady(destFile, offer)
            return
        }

        ioExec.execute {
            val partFile = File(destFile.parentFile, destFile.name + ".part")
            var sock: Socket? = null
            try {
                val startOffset = if (partFile.exists() && partFile.length() < offer.sizeBytes) partFile.length() else 0L
                sock = Socket()
                sock.tcpNoDelay = true
                sock.soTimeout = 25000
                sock.connect(InetSocketAddress(targetIp, offer.filePort), 8000)

                val dataOut = DataOutputStream(sock.getOutputStream())
                dataOut.writeUTF(offer.fileId)
                dataOut.writeLong(startOffset)
                dataOut.flush()

                val dataIn = DataInputStream(BufferedInputStream(sock.getInputStream(), 128 * 1024))
                val totalBytes = dataIn.readLong().let { if (it > 0L) it else offer.sizeBytes }
                var received = startOffset
                val buf = ByteArray(128 * 1024)
                var lastReportAt = 0L
                var windowStartAt = System.currentTimeMillis()
                var windowBytes = 0L

                FileOutputStream(partFile, startOffset > 0L).use { fos ->
                    while (myGen == transferGen.get() && active.get()) {
                        val n = dataIn.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        received += n
                        windowBytes += n
                        val now = System.currentTimeMillis()
                        if (now - lastReportAt >= 200L || (totalBytes > 0L && received >= totalBytes)) {
                            val elapsed = (now - windowStartAt).coerceAtLeast(1L)
                            val speedBps = (windowBytes * 1000L) / elapsed
                            if (elapsed >= 1000L) {
                                windowStartAt = now
                                windowBytes = 0L
                            }
                            lastReportAt = now
                            val rSnap = received
                            val tSnap = totalBytes
                            mainHandler.post {
                                for (l in listeners) l.onVideoTransferProgress(offer.fileId, rSnap, tSnap, speedBps)
                            }
                        }
                    }
                    fos.flush()
                }
                if (myGen != transferGen.get() || !active.get()) return@execute
                if (totalBytes > 0L && received < totalBytes) {
                    throw java.io.IOException("Transferencia incompleta (${received / (1024 * 1024)} / ${totalBytes / (1024 * 1024)} MB)")
                }
                if (destFile.exists()) destFile.delete()
                if (!partFile.renameTo(destFile)) {
                    partFile.copyTo(destFile, overwrite = true)
                    partFile.delete()
                }
                lastReceivedVideoFile = destFile
                notifyVideoReady(destFile, offer)
            } catch (t: Throwable) {
                if (myGen == transferGen.get() && active.get()) {
                    Log.w(TAG, "Video transfer failed: ${t.message}")
                    val msg = t.message ?: "Error al recibir el archivo de video"
                    mainHandler.post { for (l in listeners) l.onVideoTransferError(msg) }
                }
            } finally {
                try { sock?.close() } catch (_: Throwable) { }
            }
        }
    }

    private fun notifyVideoReady(file: File, offer: VideoOffer) {
        val readyJson = JSONObject()
            .put("t", "VIDEO_READY")
            .put("fileId", offer.fileId)
            .put("sender", localDisplayName.take(32))
            .toString()
        broadcastRaw(readyJson, ByteArray(0), exclude = null)
        postSystemMessage("Video listo y sincronizado: ${offer.title}")
        mainHandler.post { for (l in listeners) l.onVideoReady(file, offer) }
    }

    /** Parses '192.168.1.10', '192.168.1.10:45930', or 'http://192.168.1.10:45930' cleanly. */
    @JvmStatic fun parseHostAndPort(raw: String, defaultPort: Int = TCP_PORT): Pair<String, Int>? {
        val cleaned = raw.trim()
            .removePrefix("http://")
            .removePrefix("https://")
            .substringBefore("/")
            .trim()
        if (cleaned.isEmpty()) return null
        val idx = cleaned.lastIndexOf(':')
        return if (idx > 0 && idx < cleaned.length - 1) {
            val host = cleaned.substring(0, idx).trim()
            val port = cleaned.substring(idx + 1).trim().toIntOrNull()
            if (host.isEmpty() || port == null || port !in 1..65535) null else Pair(host, port)
        } else {
            Pair(cleaned, defaultPort)
        }
    }

    private fun acquireMulticastLock(ctx: Context) {
        try {
            if (multicastLock == null) {
                val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
                multicastLock = wm?.createMulticastLock("nexus_watch_party_udp")?.apply {
                    setReferenceCounted(false)
                }
            }
            if (multicastLock?.isHeld == false) multicastLock?.acquire()
        } catch (_: Throwable) { }
    }

    private fun releaseMulticastLock() {
        try {
            if (multicastLock?.isHeld == true) multicastLock?.release()
        } catch (_: Throwable) { }
    }

    private fun broadcastAddresses(): List<InetAddress> {
        val out = LinkedHashSet<InetAddress>()
        try { out.add(InetAddress.getByName("255.255.255.255")) } catch (_: Throwable) { }
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces != null && ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ia in iface.interfaceAddresses) {
                    val b = ia.broadcast
                    if (b is Inet4Address) out.add(b)
                }
            }
        } catch (_: Throwable) { }
        return out.toList()
    }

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
        msgHistory.clear()
        appCtx = ctx.applicationContext
        localDisplayName = resolveDisplayName(ctx)
        currentTitle = title.trim()
        val gen = sessionGen.incrementAndGet()
        active.set(true)
        isHostFlag.set(true)

        val ip = getLocalIpv4()
        currentRoomLabel = if (ip.isNotEmpty()) "$ip:$TCP_PORT" else "Wi-Fi/BT"
        postStatus()
        postSystemMessage("Sala creada · $localDisplayName" + if (ip.isNotEmpty()) " ($ip)" else "")

        if (enableWifi) {
            acquireMulticastLock(ctx)
            ioExec.execute { runTcpServer(gen) }
            ioExec.execute { runUdpBeacon(gen) }
            if (sharedVideo != null) {
                ioExec.execute { runFileServer(gen) }
            }
        }
        if (enableBt) {
            ioExec.execute { runBtServer(ctx.applicationContext, gen) }
        }
        startHeartbeat(gen)
    }

    @JvmStatic fun joinWifi(ctx: Context, hostIp: String, port: Int = TCP_PORT) {
        val parsed = parseHostAndPort(hostIp, port)
        if (parsed == null) {
            postError("IP inválida")
            return
        }
        val cleanIp = parsed.first
        val targetPort = parsed.second
        leave()
        msgHistory.clear()
        appCtx = ctx.applicationContext
        localDisplayName = resolveDisplayName(ctx)
        val gen = sessionGen.incrementAndGet()
        active.set(true)
        isHostFlag.set(false)
        currentRoomLabel = "Conectando · $cleanIp"
        postStatus()

        ioExec.execute {
            try {
                val sock = Socket()
                sock.tcpNoDelay = true
                sock.connect(InetSocketAddress(cleanIp, targetPort), 6000)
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
                lastHostIp = cleanIp
                lastAnyRxMs = System.currentTimeMillis()
                currentRoomLabel = "Conectado · $cleanIp"
                attachPeer(gen, conn)
                sendHello(conn)
                sendPing(conn)
                startHeartbeat(gen)
                refreshTelemetry(SyncHealth.SYNCING)
                postSystemMessage("Conectado por Wi-Fi a $cleanIp")
                readLoop(gen, conn)
            } catch (t: Throwable) {
                if (gen == sessionGen.get()) {
                    Log.w(TAG, "Wi-Fi join failed: ${t.message}")
                    postError("No se pudo conectar a $cleanIp:$targetPort")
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
                lastAnyRxMs = System.currentTimeMillis()
                currentRoomLabel = "Bluetooth · $devLabel"
                attachPeer(gen, conn)
                sendHello(conn)
                sendPing(conn)
                startHeartbeat(gen)
                refreshTelemetry(SyncHealth.SYNCING)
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
            val ctx = appCtx
            if (ctx != null) acquireMulticastLock(ctx)
            var sock: DatagramSocket? = null
            try {
                // Must set reuseAddress BEFORE bind() so it shares UDP_DISCOVERY_PORT reliably on Android.
                sock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 350
                    bind(InetSocketAddress(UDP_DISCOVERY_PORT))
                }
                val probe = JSONObject()
                    .put("magic", DISCOVERY_MAGIC)
                    .put("t", "DISCOVER")
                    .toString()
                    .toByteArray(Charsets.UTF_8)
                val bcasts = broadcastAddresses()
                for (addr in bcasts) {
                    try { sock.send(DatagramPacket(probe, probe.size, addr, UDP_DISCOVERY_PORT)) } catch (_: Throwable) { }
                }
                val myIp = getLocalIpv4()
                val buf = ByteArray(1024)
                val endAt = System.currentTimeMillis() + timeoutMs
                var lastProbeAt = System.currentTimeMillis()
                while (System.currentTimeMillis() < endAt) {
                    if (System.currentTimeMillis() - lastProbeAt >= 800L) {
                        lastProbeAt = System.currentTimeMillis()
                        for (addr in bcasts) {
                            try { sock.send(DatagramPacket(probe, probe.size, addr, UDP_DISCOVERY_PORT)) } catch (_: Throwable) { }
                        }
                    }
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        val txt = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                        val obj = JSONObject(txt)
                        if (obj.optString("magic") == DISCOVERY_MAGIC && obj.optString("t") != "DISCOVER") {
                            val ip = pkt.address?.hostAddress.orEmpty()
                            if (ip.isNotEmpty() && ip != myIp && ip != "127.0.0.1") {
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
                        // continue listening until deadline
                    } catch (_: Throwable) { }
                }
            } catch (_: Throwable) {
            } finally {
                try { sock?.close() } catch (_: Throwable) { }
                if (!active.get()) releaseMulticastLock()
            }
            val list = found.values.toList()
            mainHandler.post { onResult(list) }
        }
    }

    @JvmStatic fun leave() {
        sessionGen.incrementAndGet()
        transferGen.incrementAndGet()
        active.set(false)
        isHostFlag.set(false)
        currentRoomLabel = ""
        lastVideoOffer = null
        lastReceivedVideoFile = null
        lastHostIp = ""
        lastHeartbeatSentMs = 0L
        lastPingSentMs = 0L
        lastAnyRxMs = 0L
        localBuffering = false
        clockEstimator.reset()
        currentTelemetry = Telemetry()
        heartbeatExec?.shutdownNow()
        heartbeatExec = null
        try { tcpServer?.close() } catch (_: Throwable) { }
        tcpServer = null
        try { fileServer?.close() } catch (_: Throwable) { }
        fileServer = null
        try { udpSocket?.close() } catch (_: Throwable) { }
        udpSocket = null
        try { btServer?.close() } catch (_: Throwable) { }
        btServer = null
        releaseMulticastLock()
        for (p in peers) p.close()
        peers.clear()
        postStatus()
        postTelemetry()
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
            val server = ServerSocket()
            server.reuseAddress = true
            server.bind(InetSocketAddress(TCP_PORT))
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
                    postSystemMessage("$ip conectado (Wi-Fi)")
                    sharedVideo?.offer?.let { broadcastVideoOffer(it, conn) }
                    sendImmediateSnapshot(conn)
                    readLoop(gen, conn)
                }
            }
        } catch (t: Throwable) {
            if (gen == sessionGen.get()) {
                Log.w(TAG, "TCP server error: ${t.message}")
            }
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
                    postSystemMessage("$label conectado (BT)")
                    sharedVideo?.offer?.let { broadcastVideoOffer(it, conn) }
                    sendImmediateSnapshot(conn)
                    readLoop(gen, conn)
                }
            }
        } catch (_: SecurityException) {
            postSystemMessage("Permiso BT requerido · Wi-Fi activo")
        } catch (_: Throwable) {
            // Expected on close()
        }
    }

    private fun runUdpBeacon(gen: Int) {
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket(null).apply {
                reuseAddress = true
                broadcast = true
                soTimeout = 700
                bind(InetSocketAddress(UDP_DISCOVERY_PORT))
            }
            udpSocket = sock
            val recvBuf = ByteArray(512)
            var lastBeaconAt = 0L
            while (gen == sessionGen.get()) {
                val payload = JSONObject()
                    .put("magic", DISCOVERY_MAGIC)
                    .put("t", "BEACON")
                    .put("port", TCP_PORT)
                    .put("host", localDisplayName.take(24))
                    .put("title", currentTitle.take(64))
                    .toString()
                    .toByteArray(Charsets.UTF_8)

                val now = System.currentTimeMillis()
                if (now - lastBeaconAt >= 1500L) {
                    lastBeaconAt = now
                    for (addr in broadcastAddresses()) {
                        try { sock.send(DatagramPacket(payload, payload.size, addr, UDP_DISCOVERY_PORT)) } catch (_: Throwable) { }
                    }
                }
                // Respond immediately to active DISCOVER probes from nearby clients
                try {
                    val pkt = DatagramPacket(recvBuf, recvBuf.size)
                    sock.receive(pkt)
                    val txt = String(pkt.data, pkt.offset, pkt.length, Charsets.UTF_8)
                    val obj = JSONObject(txt)
                    if (obj.optString("magic") == DISCOVERY_MAGIC && obj.optString("t") == "DISCOVER") {
                        val replyAddr = pkt.address ?: continue
                        sock.send(DatagramPacket(payload, payload.size, replyAddr, pkt.port))
                    }
                } catch (_: SocketTimeoutException) {
                } catch (_: Throwable) { }
            }
        } catch (_: Throwable) {
            // Expected on close()
        } finally {
            try { sock?.close() } catch (_: Throwable) { }
        }
    }

    private fun startHeartbeat(gen: Int) {
        heartbeatExec?.shutdownNow()
        val exec = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "local-party-hb").apply { isDaemon = true }
        }
        heartbeatExec = exec
        exec.scheduleAtFixedRate({
            if (gen != sessionGen.get() || !active.get()) return@scheduleAtFixedRate
            val now = System.currentTimeMillis()
            if (isHostFlag.get()) {
                // Close stale peers that haven't sent any frame (including PING/HELLO) in > 18s
                for (p in peers) {
                    if (now - p.lastRxMs > 18_000L) {
                        p.close()
                        peers.remove(p)
                        postStatus()
                        postSystemMessage("${p.peerName} perdió la conexión")
                    }
                }
                if (peers.isEmpty()) return@scheduleAtFixedRate
                val st = stateSupplier?.invoke() ?: return@scheduleAtFixedRate
                val intervalMs = if (st.second) 1500L else 4000L
                if (now - lastHeartbeatSentMs >= intervalMs) {
                    lastHeartbeatSentMs = now
                    broadcastSync("heartbeat", st.first, st.second, 1.0f)
                }
            } else {
                // Guest continuously measures RTT & clock offset via PING/PONG every 2s
                if (peers.isEmpty()) return@scheduleAtFixedRate
                if (now - lastPingSentMs >= 2000L) {
                    lastPingSentMs = now
                    for (p in peers) sendPing(p)
                }
                if (lastAnyRxMs > 0L && now - lastAnyRxMs > 7500L) {
                    refreshTelemetry(SyncHealth.RECONNECTING)
                }
            }
        }, 500L, 500L, TimeUnit.MILLISECONDS)
    }

    private fun sendPing(conn: PeerConn) {
        val json = JSONObject()
            .put("t", "PING")
            .put("clientSendMs", System.currentTimeMillis())
            .toString()
        conn.sendFrame(json, ByteArray(0))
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
        val nowMs = System.currentTimeMillis()
        from.lastRxMs = nowMs
        lastAnyRxMs = nowMs
        when (obj.optString("t")) {
            "HELLO" -> {
                val nm = obj.optString("name", "").trim()
                if (nm.isNotEmpty()) from.peerName = nm.take(32)
                val title = obj.optString("title", "")
                if (title.isNotEmpty() && !isHostFlag.get()) {
                    currentTitle = title
                }
            }
            "PING" -> {
                val clientSendMs = obj.optLong("clientSendMs", 0L)
                if (clientSendMs > 0L) {
                    val pong = JSONObject()
                        .put("t", "PONG")
                        .put("clientSendMs", clientSendMs)
                        .put("hostTs", nowMs)
                        .toString()
                    from.sendFrame(pong, ByteArray(0))
                }
            }
            "PONG" -> {
                if (isHostFlag.get()) return
                val clientSendMs = obj.optLong("clientSendMs", 0L)
                val hostTs = obj.optLong("hostTs", 0L)
                if (clientSendMs > 0L && hostTs > 0L) {
                    val (rtt, offset) = clockEstimator.recordSample(clientSendMs, hostTs, nowMs)
                    val cur = currentTelemetry
                    val nextHealth = if (cur.health == SyncHealth.RECONNECTING || cur.health == SyncHealth.IDLE) {
                        SyncHealth.SYNCING
                    } else {
                        cur.health
                    }
                    currentTelemetry = cur.copy(
                        rttMs = rtt,
                        clockOffsetMs = offset,
                        health = nextHealth
                    )
                    postTelemetry()
                }
            }
            "PEER_BUFFERING" -> {
                val buf = obj.optBoolean("buffering", false)
                val who = obj.optString("sender", from.peerName).take(32)
                from.peerBuffering = buf
                if (who.isNotEmpty()) from.peerName = who
                if (isHostFlag.get()) {
                    broadcastRaw(rawHeader, ByteArray(0), exclude = from)
                }
                refreshTelemetry()
            }
            "VIDEO_OFFER" -> {
                if (isHostFlag.get()) return
                val offer = VideoOffer(
                    fileId = obj.optString("fileId", ""),
                    title = obj.optString("title", "Video"),
                    fileName = obj.optString("fileName", "video.mp4"),
                    ext = sanitizeVideoExt(obj.optString("ext", "mp4")),
                    mimeType = obj.optString("mimeType", "video/mp4"),
                    sizeBytes = obj.optLong("sizeBytes", 0L).coerceAtLeast(0L),
                    hostIp = obj.optString("hostIp", lastHostIp),
                    filePort = obj.optInt("filePort", TCP_FILE_PORT)
                )
                if (offer.fileId.isNotEmpty()) {
                    lastVideoOffer = offer
                    currentTitle = offer.title
                    postSystemMessage("Preparando video: ${offer.title}…")
                    mainHandler.post { for (l in listeners) l.onVideoOffer(offer) }
                    downloadVideoFromHost(offer)
                }
            }
            "VIDEO_READY" -> {
                val who = obj.optString("sender", from.peerName).take(32)
                postSystemMessage("$who ya tiene el video listo y sincronizado")
                if (isHostFlag.get()) {
                    sendImmediateSnapshot(from)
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
