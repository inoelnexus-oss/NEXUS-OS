package me.champdev.weblock

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

internal object NodeHttp {
    const val DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    fun get(url: String, referer: String? = null, extraHeaders: Map<String, String> = emptyMap()): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DEFAULT_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                .apply {
                    if (!referer.isNullOrBlank()) header("Referer", referer)
                    for ((k, v) in extraHeaders) header(k, v)
                }
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun getFinalUrl(url: String, referer: String? = null): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DEFAULT_UA)
                .apply { if (!referer.isNullOrBlank()) header("Referer", referer) }
                .build()
            client.newCall(req).execute().use { resp ->
                resp.request.url.toString()
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun originOf(url: String, fallback: String): String {
        return try {
            val u = URI(url)
            if (u.scheme != null && u.host != null) "${u.scheme}://${u.host}" else fallback
        } catch (_: Throwable) {
            fallback
        }
    }

    fun decodeHtml(s: String): String {
        return s
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#x27;", "'")
            .replace("&#038;", "&")
            .replace("&nbsp;", " ")
            .replace("\\/", "/")
            .trim()
    }

    fun stripTags(html: String): String {
        return decodeHtml(
            html.replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
                .replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("\\s+"), " ")
        )
    }

    fun decodeBase64(input: String): String? {
        val cleaned = input.trim().replace("\\s+".toRegex(), "")
        if (cleaned.isEmpty()) return null
        return try {
            val bytes = Base64.decode(cleaned, Base64.DEFAULT)
            String(bytes, StandardCharsets.UTF_8)
        } catch (_: Throwable) {
            pureBase64Decode(cleaned)
        }
    }

    private fun pureBase64Decode(input: String): String? {
        return try {
            val table = IntArray(128) { -1 }
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            for (i in chars.indices) table[chars[i].code] = i
            val out = java.io.ByteArrayOutputStream()
            var acc = 0
            var bits = 0
            for (c in input) {
                if (c == '=') break
                val v = if (c.code < 128) table[c.code] else -1
                if (v < 0) continue
                acc = (acc shl 6) or v
                bits += 6
                if (bits >= 8) {
                    bits -= 8
                    out.write((acc shr bits) and 0xFF)
                }
            }
            String(out.toByteArray(), StandardCharsets.UTF_8)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Minimal Dean Edwards JS unpacker for eval(function(p,a,c,k,e,d){...}(...)).
     */
    fun unpackDeanEdwards(html: String): String? {
        val regex = Regex(
            """eval\(function\(p,a,c,k,e,[dr]\)\{.*?\}\('(.*?)',(\d+),(\d+),'(.*?)'\.split\('\|'\)""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )
        val match = regex.find(html) ?: return null
        var payload = match.groupValues[1]
            .replace("\\'", "'")
            .replace("\\\\", "\\")
        val radix = match.groupValues[2].toIntOrNull() ?: return null
        val count = match.groupValues[3].toIntOrNull() ?: return null
        val symtab = match.groupValues[4].split("|")
        if (radix < 2 || radix > 62) return null

        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        fun encodeBase(num: Int, base: Int): String {
            if (num == 0) return "0"
            var n = num
            val sb = StringBuilder()
            while (n > 0) {
                sb.append(alphabet[n % base])
                n /= base
            }
            return sb.reverse().toString()
        }

        val dict = HashMap<String, String>(count)
        for (i in 0 until minOf(count, symtab.size)) {
            val key = encodeBase(i, radix)
            val word = symtab[i]
            dict[key] = if (word.isEmpty()) key else word
        }
        payload = Regex("\\b\\w+\\b").replace(payload) { m -> dict[m.value] ?: m.value }
        return payload
    }
}

/**
 * JKPlayer extractor compatible with https://jkanime.net/jkplayer/
 * Decodes atob(...) base64 HLS URLs and falls back to raw .m3u8/.mp4 links.
 */
class JKPlayerExtractor : NodeExtractor {
    override val name = "JKPlayer"
    override val mainUrl = "https://jkanime.net/jkplayer/"
    override val domains = listOf("jkanime.net/jkplayer", "jkplayer/", "jkanime.net/um.php", "jkanime.net/jkokru")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val ref = referer?.takeIf { it.isNotBlank() } ?: "https://jkanime.net/"
        val html = NodeHttp.get(link, ref) ?: return emptyList()
        return parseHtml(html, link, ref)
    }

    fun parseHtml(html: String, sourceLink: String, referer: String = "https://jkanime.net/"): List<NodeVideo> {
        val origin = NodeHttp.originOf(sourceLink, "https://jkanime.net")
        val headers = mapOf(
            "Origin" to origin,
            "Referer" to if (referer.isNotBlank()) referer else sourceLink,
            "User-Agent" to NodeHttp.DEFAULT_UA
        )
        val results = mutableListOf<NodeVideo>()

        // 1) atob('...') base64 HLS decode
        val atobRegex = Regex("""atob\s*\(\s*['"]([A-Za-z0-9+/=]{12,})['"]\s*\)""")
        for (m in atobRegex.findAll(html)) {
            val decoded = NodeHttp.decodeBase64(m.groupValues[1])?.trim() ?: continue
            val clean = NodeHttp.decodeHtml(decoded)
            if (clean.startsWith("http") && (clean.contains(".m3u8", true) || clean.contains(".mp4", true))) {
                results.add(
                    NodeVideo(
                        source = clean,
                        quality = if (clean.contains(".m3u8", true)) "HLS" else "MP4",
                        headers = headers,
                        extractorName = name
                    )
                )
            }
        }

        // 2) Fallback: raw .m3u8 or .mp4 URL in page scripts
        if (results.isEmpty()) {
            val rawM3u8 = Regex("""https?://[^\s"'<>\\]+\.m3u8[^\s"'<>\\]*""")
            for (m in rawM3u8.findAll(html)) {
                val url = NodeHttp.decodeHtml(m.value)
                results.add(NodeVideo(url, "HLS", "application/x-mpegURL", headers, emptyList(), name))
            }
        }
        if (results.isEmpty()) {
            val rawMp4 = Regex("""https?://[^\s"'<>\\]+\.mp4[^\s"'<>\\]*""")
            for (m in rawMp4.findAll(html)) {
                val url = NodeHttp.decodeHtml(m.value)
                results.add(NodeVideo(url, "MP4", "video/mp4", headers, emptyList(), name))
            }
        }

        return results.distinctBy { it.source }
    }
}

class StreamtapeExtractor : NodeExtractor {
    override val name = "Streamtape"
    override val mainUrl = "https://streamtape.com"
    override val domains = listOf("streamtape.", "strtape", "stapadblockuser", "tapecontent", "watchadsontape")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val norm = link.replace("/v/", "/e/")
        val html = NodeHttp.get(norm, referer ?: mainUrl) ?: return emptyList()
        return parseHtml(html, norm)
    }

    fun parseHtml(html: String, referer: String = mainUrl): List<NodeVideo> {
        val match = Regex(
            """getElementById\(['"](?:no)?robotlink['"]\)\.innerHTML\s*=\s*['"]([^'"]+)['"]\s*\+\s*\(['"]([^'"]+)['"]\)\.substring\((\d+)\)"""
        ).find(html) ?: Regex(
            """['"](//streamtape\.com/get_video\?[^'"]+)['"]"""
        ).find(html)

        val rawUrl = if (match != null && match.groupValues.size >= 4) {
            val part1 = match.groupValues[1]
            val part2 = match.groupValues[2]
            val sub = match.groupValues[3].toIntOrNull() ?: 0
            val tail = if (sub < part2.length) part2.substring(sub) else part2
            part1 + tail
        } else {
            match?.groupValues?.getOrNull(1)
        } ?: return emptyList()

        val full = if (rawUrl.startsWith("//")) "https:$rawUrl" else rawUrl
        val headers = mapOf("Referer" to referer, "User-Agent" to NodeHttp.DEFAULT_UA)
        return listOf(NodeVideo(full, "HD", "video/mp4", headers, emptyList(), name))
    }
}

class FilemoonExtractor : NodeExtractor {
    override val name = "Filemoon"
    override val mainUrl = "https://filemoon.sx"
    override val domains = listOf("filemoon.", "moonplayer.", "byse", "ico3c.")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val ref = referer ?: mainUrl
        val html = NodeHttp.get(link, ref) ?: return emptyList()
        val unpacked = NodeHttp.unpackDeanEdwards(html) ?: html
        return GenericHlsExtractor.extractFromText(unpacked, link, name)
    }
}

class StreamWishExtractor : NodeExtractor {
    override val name = "StreamWish"
    override val mainUrl = "https://streamwish.to"
    override val domains = listOf(
        "streamwish.", "swdyu.", "awish.", "dwish.", "hlswish.",
        "wishembed.", "sfastwish.", "flaswish.", "obeywish.", "strwish.", "cdnwish."
    )

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val html = NodeHttp.get(link, referer ?: mainUrl) ?: return emptyList()
        val unpacked = NodeHttp.unpackDeanEdwards(html) ?: html
        return GenericHlsExtractor.extractFromText(unpacked, link, name)
    }
}

class VoeExtractor : NodeExtractor {
    override val name = "Voe"
    override val mainUrl = "https://voe.sx"
    override val domains = listOf("voe.sx", "voe-unblock", "jilliandescribecompany", "mikaylaarealike", "christopherucan")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        var html = NodeHttp.get(link, referer ?: mainUrl) ?: return emptyList()
        val redirect = Regex("""window\.location\.href\s*=\s*['"](https?://[^'"]+)['"]""").find(html)?.groupValues?.get(1)
        var base = link
        if (redirect != null) {
            base = redirect
            html = NodeHttp.get(redirect, link) ?: html
        }
        val headers = mapOf("Referer" to base, "Origin" to NodeHttp.originOf(base, mainUrl), "User-Agent" to NodeHttp.DEFAULT_UA)
        val results = mutableListOf<NodeVideo>()
        val hlsB64 = Regex("""['"]hls['"]\s*:\s*['"]([A-Za-z0-9+/=]{16,})['"]""").find(html)?.groupValues?.get(1)
        if (hlsB64 != null) {
            val decoded = NodeHttp.decodeBase64(hlsB64)?.trim()
            if (!decoded.isNullOrBlank() && decoded.startsWith("http")) {
                results.add(NodeVideo(decoded, "HLS", "application/x-mpegURL", headers, emptyList(), name))
            }
        }
        if (results.isEmpty()) {
            results.addAll(GenericHlsExtractor.extractFromText(html, base, name))
        }
        return results.distinctBy { it.source }
    }
}

class OkRuExtractor : NodeExtractor {
    override val name = "OK.ru"
    override val mainUrl = "https://ok.ru"
    override val domains = listOf("ok.ru/video", "odnoklassniki.ru/video")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val embed = link.replace("/video/", "/videoembed/")
        val html = NodeHttp.get(embed, referer ?: mainUrl) ?: return emptyList()
        return parseEmbedHtml(html, embed)
    }

    fun parseEmbedHtml(html: String, referer: String = mainUrl): List<NodeVideo> {
        val rawAttr = Regex("""data-options="([^"]+)"""").find(html)?.groupValues?.get(1) ?: return emptyList()
        val jsonStr = NodeHttp.decodeHtml(rawAttr)
        val headers = mapOf("Referer" to referer, "Origin" to "https://ok.ru", "User-Agent" to NodeHttp.DEFAULT_UA)
        val out = mutableListOf<NodeVideo>()
        try {
            val root = JSONObject(jsonStr)
            val flashvars = root.optJSONObject("flashvars") ?: return emptyList()
            val metaRaw = flashvars.optString("metadata")
            if (metaRaw.isNullOrBlank()) return emptyList()
            val meta = JSONObject(metaRaw)
            val hls = meta.optString("hlsManifestUrl")
            if (hls.startsWith("http")) {
                out.add(NodeVideo(hls, "HLS", "application/x-mpegURL", headers, emptyList(), name))
            }
            val videos: JSONArray? = meta.optJSONArray("videos")
            if (videos != null) {
                for (i in 0 until videos.length()) {
                    val v = videos.optJSONObject(i) ?: continue
                    val u = v.optString("url")
                    val q = v.optString("name", "MP4").uppercase()
                    if (u.startsWith("http")) {
                        out.add(NodeVideo(u, q, "video/mp4", headers, emptyList(), name))
                    }
                }
            }
        } catch (_: Throwable) {
            return emptyList()
        }
        return out.distinctBy { it.source }
    }
}

class DoodStreamExtractor : NodeExtractor {
    override val name = "DoodStream"
    override val mainUrl = "https://dood.to"
    override val domains = listOf("dood.", "ds2play.", "doodstream.", "do0od.", "dooood.", "d0o0d.", "d000d.")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val html = NodeHttp.get(link, referer ?: mainUrl) ?: return emptyList()
        val passMd5 = Regex("""/pass_md5/[^'"]+""").find(html)?.value ?: return emptyList()
        val origin = NodeHttp.originOf(link, mainUrl)
        val token = passMd5.substringAfterLast("/")
        val prefix = NodeHttp.get(origin + passMd5, link) ?: return emptyList()
        if (!prefix.startsWith("http")) return emptyList()
        val randomChars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
        val nonce = (1..10).map { randomChars.random() }.joinToString("")
        val url = "$prefix$nonce?token=$token&expiry=${System.currentTimeMillis()}"
        val headers = mapOf("Referer" to "$origin/", "User-Agent" to NodeHttp.DEFAULT_UA)
        return listOf(NodeVideo(url, "MP4", "video/mp4", headers, emptyList(), name))
    }
}

class GenericHlsExtractor : NodeExtractor {
    override val name = "Direct HLS / MP4"
    override val mainUrl = "https://"
    override val domains = listOf(".m3u8", ".mp4")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val headers = buildMap {
            put("User-Agent", NodeHttp.DEFAULT_UA)
            if (!referer.isNullOrBlank()) {
                put("Referer", referer)
                put("Origin", NodeHttp.originOf(referer, referer))
            }
        }
        if (link.contains(".m3u8", true) || link.contains(".mp4", true)) {
            return listOf(
                NodeVideo(
                    source = link,
                    quality = if (link.contains(".m3u8", true)) "HLS" else "MP4",
                    headers = headers,
                    extractorName = name
                )
            )
        }
        val html = NodeHttp.get(link, referer) ?: return emptyList()
        return extractFromText(html, link, name)
    }

    companion object {
        fun extractFromText(text: String, referer: String, extractorName: String): List<NodeVideo> {
            val headers = mapOf(
                "Referer" to referer,
                "Origin" to NodeHttp.originOf(referer, referer),
                "User-Agent" to NodeHttp.DEFAULT_UA
            )
            val list = mutableListOf<NodeVideo>()
            val fileRegex = Regex("""(?:file|src|source)\s*[:=]\s*['"](https?://[^'"]+\.(?:m3u8|mp4)[^'"]*)['"]""", RegexOption.IGNORE_CASE)
            for (m in fileRegex.findAll(text)) {
                val u = NodeHttp.decodeHtml(m.groupValues[1])
                list.add(NodeVideo(u, if (u.contains(".m3u8", true)) "HLS" else "MP4", headers = headers, extractorName = extractorName))
            }
            if (list.isEmpty()) {
                val bare = Regex("""https?://[^\s"'<>\\]+\.m3u8[^\s"'<>\\]*""", RegexOption.IGNORE_CASE)
                for (m in bare.findAll(text)) {
                    val u = NodeHttp.decodeHtml(m.value)
                    list.add(NodeVideo(u, "HLS", "application/x-mpegURL", headers, emptyList(), extractorName))
                }
            }
            return list.distinctBy { it.source }
        }
    }
}

object NodeExtractors {
    private val registry: List<NodeExtractor> = listOf(
        JKPlayerExtractor(),
        StreamtapeExtractor(),
        FilemoonExtractor(),
        StreamWishExtractor(),
        VoeExtractor(),
        OkRuExtractor(),
        DoodStreamExtractor(),
        GenericHlsExtractor()
    )

    @JvmStatic
    fun all(): List<NodeExtractor> = registry

    @JvmStatic
    fun findForUrl(url: String): NodeExtractor? = registry.firstOrNull { it.canHandle(url) }

    @JvmStatic
    @JvmOverloads
    fun extractAll(url: String, referer: String? = null): List<NodeVideo> {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return emptyList()
        val decoded = if (trimmed.startsWith("http%3A", true) || trimmed.startsWith("https%3A", true)) {
            try { URLDecoder.decode(trimmed, "UTF-8") } catch (_: Throwable) { trimmed }
        } else trimmed
        val matched = findForUrl(decoded)
        if (matched != null) {
            val res = try { matched.extract(decoded, referer) } catch (_: Throwable) { emptyList() }
            if (res.isNotEmpty()) return res
        }
        // Fallback: try generic HTML scan if matched extractor returned nothing
        val html = NodeHttp.get(decoded, referer) ?: return emptyList()
        val jkFallback = JKPlayerExtractor().parseHtml(html, decoded, referer ?: decoded)
        if (jkFallback.isNotEmpty()) return jkFallback
        val unpacked = NodeHttp.unpackDeanEdwards(html) ?: html
        return GenericHlsExtractor.extractFromText(unpacked, decoded, matched?.name ?: "Auto")
    }

    @JvmStatic
    @JvmOverloads
    fun extract(url: String, referer: String? = null): NodeVideo? = extractAll(url, referer).firstOrNull()

    suspend fun extractSuspend(url: String, referer: String? = null): NodeVideo? =
        withContext(Dispatchers.IO) { extract(url, referer) }

    @JvmStatic
    fun extractAsync(url: String, referer: String?, callback: NodeVideoCallback) {
        App.io.execute {
            val res = extract(url, referer)
            App.main.post { callback.onResult(res) }
        }
    }
}
