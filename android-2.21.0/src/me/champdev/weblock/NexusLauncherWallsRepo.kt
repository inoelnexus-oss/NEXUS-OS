package me.champdev.weblock

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class OnlineWallpaperItem(
    val id: String,
    val title: String,
    val resolution: String,
    val is4K: Boolean,
    val thumbUrl: String,
    val fullUrl: String,
    val isLandscape: Boolean,
    val accentColorHex: Long
)

/**
 * Endless online 4K / Full HD wallpaper & theme discovery repository (keyless public Wallhaven API,
 * purity=100 SFW safe filter) with local caching and optional WallpaperManager application.
 */
object NexusLauncherWallsRepo {

    private val thumbCache = LinkedHashMap<String, Bitmap>(32, 0.75f, true)
    private const val MAX_MEM_THUMBS = 48

    val CATEGORIES: List<Pair<String, String>> = listOf(
        "Populares" to "",
        "4K UHD" to "4k",
        "Anime" to "anime",
        "Gaming / PS5" to "gaming neon",
        "Espacio" to "space nebula",
        "Cyberpunk" to "cyberpunk",
        "Minimal" to "minimalist dark",
        "Autos" to "supercar dark",
        "Naturaleza" to "night mountains"
    )

    suspend fun fetchPage(
        page: Int,
        query: String,
        only4K: Boolean,
        horizontal: Boolean
    ): Result<List<OnlineWallpaperItem>> = withContext(Dispatchers.IO) {
        runCatching {
            val encodedQ = URLEncoder.encode(query.trim(), "UTF-8")
            val atleast = if (only4K) "3840x2160" else "1920x1080"
            val ratios = if (horizontal) "16x9,16x10,21x9" else "9x16,9x18,10x16"
            val sorting = if (query.isBlank()) "toplist" else "relevance"
            val url = buildString {
                append("https://wallhaven.cc/api/v1/search?purity=100")
                append("&categories=111")
                append("&sorting=").append(sorting)
                append("&atleast=").append(atleast)
                append("&ratios=").append(ratios)
                append("&page=").append(page.coerceAtLeast(1))
                if (encodedQ.isNotEmpty()) append("&q=").append(encodedQ)
            }
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 9000
                readTimeout = 14000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "NexusOS-Launcher/1.0")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IllegalStateException("Servidor de fondos respondió HTTP $code")
                }
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val root = JSONObject(body)
                val data = root.optJSONArray("data") ?: return@runCatching emptyList()
                val out = ArrayList<OnlineWallpaperItem>(data.length())
                for (i in 0 until data.length()) {
                    val o = data.optJSONObject(i) ?: continue
                    val id = o.optString("id", "").trim()
                    val full = o.optString("path", "").trim()
                    val thumbs = o.optJSONObject("thumbs")
                    val thumb = thumbs?.optString("large", "").orEmpty()
                        .ifBlank { thumbs?.optString("small", "").orEmpty() }
                        .ifBlank { full }
                    if (id.isEmpty() || full.isEmpty()) continue
                    val w = o.optInt("dimension_x", 0)
                    val h = o.optInt("dimension_y", 0)
                    val colors = o.optJSONArray("colors")
                    val hexStr = colors?.optString(0, "#38BDF8").orEmpty().removePrefix("#")
                    val parsedHex = hexStr.toLongOrNull(16)?.let { 0xFF000000L or it } ?: 0xFF38BDF8L
                    val is4k = w >= 3840 || h >= 3840
                    out.add(
                        OnlineWallpaperItem(
                            id = id,
                            title = if (query.isBlank()) "Fondo #${id.uppercase()}" else "$query · #${id.uppercase()}",
                            resolution = if (w > 0 && h > 0) "${w}x${h}" else if (is4k) "4K" else "Full HD",
                            is4K = is4k,
                            thumbUrl = thumb,
                            fullUrl = full,
                            isLandscape = w >= h,
                            accentColorHex = parsedHex
                        )
                    )
                }
                out
            } finally {
                conn.disconnect()
            }
        }
    }

    suspend fun loadThumbnail(url: String): Bitmap? = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext null
        synchronized(thumbCache) {
            thumbCache[url]?.let { return@withContext it }
        }
        runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 7000
                readTimeout = 10000
                setRequestProperty("User-Agent", "NexusOS-Launcher/1.0")
            }
            try {
                conn.inputStream.use { ins ->
                    val bmp = BitmapFactory.decodeStream(ins) ?: return@runCatching null
                    synchronized(thumbCache) {
                        if (thumbCache.size >= MAX_MEM_THUMBS) {
                            val first = thumbCache.entries.iterator()
                            if (first.hasNext()) {
                                first.next()
                                first.remove()
                            }
                        }
                        thumbCache[url] = bmp
                    }
                    bmp
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }

    suspend fun downloadToLocalFile(ctx: Context, item: OnlineWallpaperItem): Result<File> =
        withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(ctx.filesDir, "launcher_walls").apply { mkdirs() }
                val ext = if (item.fullUrl.endsWith(".png", ignoreCase = true)) ".png" else ".jpg"
                val dest = File(dir, "wall_${item.id}$ext")
                if (dest.exists() && dest.length() > 4096L) return@runCatching dest
                val conn = (URL(item.fullUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 30000
                    setRequestProperty("User-Agent", "NexusOS-Launcher/1.0")
                }
                try {
                    if (conn.responseCode !in 200..299) {
                        throw IllegalStateException("No se pudo descargar (HTTP ${conn.responseCode})")
                    }
                    conn.inputStream.use { ins ->
                        FileOutputStream(dest).use { out ->
                            val buf = ByteArray(16 * 1024)
                            var n: Int
                            while (ins.read(buf).also { n = it } > 0) {
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    dest
                } finally {
                    conn.disconnect()
                }
            }
        }

    fun applyAsSystemWallpaper(ctx: Context, localFile: File): Result<Unit> = runCatching {
        val bmp = BitmapFactory.decodeFile(localFile.absolutePath)
            ?: throw IllegalStateException("Imagen no válida para fondo de pantalla")
        WallpaperManager.getInstance(ctx).setBitmap(bmp)
    }

    fun extractDominantAccent(uriString: String): Long? {
        return runCatching {
            val file = when {
                uriString.startsWith("/") -> File(uriString)
                uriString.startsWith("file://") -> File(Uri.parse(uriString).path.orEmpty())
                else -> return null
            }
            if (!file.exists()) return null
            val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L
            for (y in 0 until bmp.height step 2) {
                for (x in 0 until bmp.width step 2) {
                    val c = bmp.getPixel(x, y)
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    val lum = (r * 3 + g * 6 + b) / 10
                    if (lum in 45..225) {
                        rSum += r
                        gSum += g
                        bSum += b
                        count++
                    }
                }
            }
            bmp.recycle()
            if (count == 0L) return null
            val rr = (rSum / count).toInt().coerceIn(80, 255)
            val gg = (gSum / count).toInt().coerceIn(80, 255)
            val bb = (bSum / count).toInt().coerceIn(80, 255)
            0xFF000000L or (rr.toLong() shl 16) or (gg.toLong() shl 8) or bb.toLong()
        }.getOrNull()
    }

    fun listDownloadedWallpapers(ctx: Context): List<File> {
        val dir = File(ctx.filesDir, "launcher_walls")
        if (!dir.exists()) return emptyList()
        return dir.listFiles()?.filter { it.isFile && it.length() > 1024L }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }
}
