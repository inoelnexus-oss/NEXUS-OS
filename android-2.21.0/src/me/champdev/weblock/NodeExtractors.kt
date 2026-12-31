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
        "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    /**
     * Fetches a page strictly, throwing descriptive [IllegalStateException] with URL and HTTP code
     * if the request fails or returns an empty/blank body.
     */
    private fun sanitizeHeaderValue(value: String): String {
        val sb = StringBuilder(value.length)
        for (c in value) {
            if (c == '\t' || (c.code in 0x20..0x7E)) sb.append(c)
        }
        return sb.toString().trim()
    }

    fun getStrict(
        url: String,
        referer: String? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        originFallback: String = "https://jkanime.net"
    ): String {
        val origin = sanitizeHeaderValue(originOf(url, originFallback))
        val effectiveReferer = sanitizeHeaderValue(referer?.takeIf { it.isNotBlank() } ?: "$origin/")
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", DEFAULT_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
            .apply {
                if (origin.isNotEmpty()) header("Origin", origin)
                if (effectiveReferer.isNotEmpty()) header("Referer", effectiveReferer)
                for ((k, v) in extraHeaders) {
                    val cleanKey = sanitizeHeaderValue(k)
                    val cleanVal = sanitizeHeaderValue(v)
                    if (cleanKey.isNotEmpty() && cleanVal.isNotEmpty()) {
                        header(cleanKey, cleanVal)
                    }
                }
            }
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("La solicitud falló para $url (HTTP ${resp.code})")
            }
            val body = resp.body?.string()
                ?: throw IllegalStateException("Respuesta con cuerpo vacío para $url")
            if (body.isBlank()) {
                throw IllegalStateException("Respuesta HTML en blanco para $url")
            }
            body
        }
    }

    fun get(url: String, referer: String? = null, extraHeaders: Map<String, String> = emptyMap()): String? {
        return try {
            val cleanRef = referer?.let { sanitizeHeaderValue(it) }.orEmpty()
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DEFAULT_UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "es-ES,es;q=0.9,en;q=0.8")
                .apply {
                    if (cleanRef.isNotEmpty()) header("Referer", cleanRef)
                    for ((k, v) in extraHeaders) {
                        val cleanKey = sanitizeHeaderValue(k)
                        val cleanVal = sanitizeHeaderValue(v)
                        if (cleanKey.isNotEmpty() && cleanVal.isNotEmpty()) {
                            header(cleanKey, cleanVal)
                        }
                    }
                }
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body?.string()
            }
        } catch (e: Exception) {
            android.util.Log.w("NodeHttp", "GET failed for $url", e)
            null
        }
    }

    fun getFinalUrl(url: String, referer: String? = null): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DEFAULT_UA)
                .apply {
                    val cleanRef = referer?.let { sanitizeHeaderValue(it) }.orEmpty()
                    if (cleanRef.isNotEmpty()) header("Referer", cleanRef)
                }
                .build()
            client.newCall(req).execute().use { resp ->
                resp.body?.close()
                resp.request.url.toString()
            }
        } catch (e: Exception) {
            android.util.Log.w("NodeHttp", "getFinalUrl failed for $url", e)
            null
        }
    }

    fun originOf(url: String, fallback: String): String {
        return try {
            val u = URI(url)
            if (!u.scheme.isNullOrBlank() && !u.host.isNullOrBlank()) "${u.scheme}://${u.host}" else fallback
        } catch (_: Exception) {
            fallback
        }
    }

    fun toAbsoluteUrl(raw: String, base: String): String {
        val trimmed = decodeHtml(raw).trim()
        if (trimmed.isEmpty()) return ""
        return when {
            trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true) -> trimmed
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "${originOf(base, base.trimEnd('/'))}$trimmed"
            else -> "${originOf(base, base.trimEnd('/'))}/${trimmed.removePrefix("/")}"
        }
    }

    fun detectMimeType(url: String): String {
        val lower = url.lowercase()
        return when {
            lower.contains(".m3u8") -> "application/x-mpegURL"
            lower.contains(".mp4") -> "video/mp4"
            else -> "application/x-mpegURL"
        }
    }

    fun isValidMediaUrl(url: String): Boolean {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
        return lower.contains(".m3u8") || lower.contains(".mp4")
    }

    fun extractScriptsContent(html: String): String {
        val scriptRegex = Regex("""<script\b[^>]*>(.*?)</script>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        return scriptRegex.findAll(html).joinToString("\n") { it.groupValues[1] }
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
            .replace("\\u002F", "/")
            .replace("\\u002f", "/")
            .replace("&#x2F;", "/")
            .replace("&#x2f;", "/")
            .replace("&apos;", "'")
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

    fun decodeBase64(input: String): String? = decodeBase64UrlSafe(input)

    /**
     * Decodes both standard Base64 (+/) and URL-safe Base64 (-_) with or without padding,
     * falling back to a pure-JVM decoder so Robolectric/JVM unit tests behave identically.
     */
    fun decodeBase64UrlSafe(input: String): String? {
        val cleaned = input.trim().replace(Regex("\\s+"), "")
        if (cleaned.isEmpty()) return null
        // 1) Try Android URL_SAFE | NO_WRAP | NO_PADDING (handles -/_ and missing =)
        try {
            val normalized = cleaned.replace('+', '-').replace('/', '_')
            val bytes = Base64.decode(normalized, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            if (bytes != null && bytes.isNotEmpty()) {
                return String(bytes, StandardCharsets.UTF_8)
            }
        } catch (_: Exception) {
            // Fall through
        }
        // 2) Try Android DEFAULT
        try {
            val bytes = Base64.decode(cleaned, Base64.DEFAULT)
            if (bytes != null && bytes.isNotEmpty()) {
                return String(bytes, StandardCharsets.UTF_8)
            }
        } catch (_: Exception) {
            // Fall through
        }
        // 3) Pure-JVM fallback accepting both standard and URL-safe alphabets
        return pureBase64Decode(cleaned)
    }

    private fun pureBase64Decode(input: String): String? {
        return try {
            val normalized = input.replace('-', '+').replace('_', '/')
            val table = IntArray(128) { -1 }
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            for (i in chars.indices) table[chars[i].code] = i
            val out = java.io.ByteArrayOutputStream()
            var acc = 0
            var bits = 0
            for (c in normalized) {
                if (c == '=') break
                val v = if (c.code < 128) table[c.code] else -1
                if (v < 0) return null
                acc = (acc shl 6) or v
                bits += 6
                if (bits >= 8) {
                    bits -= 8
                    out.write((acc shr bits) and 0xFF)
                }
            }
            if (out.size() == 0) null else String(out.toByteArray(), StandardCharsets.UTF_8)
        } catch (_: Exception) {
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
 * Refactored JKPlayer extractor adapted to Nexus OS (me.champdev.weblock + OkHttp).
 * Features:
 * - Explicit OkHttp timeouts (15s connect / 20s read / 15s write) + retryOnConnectionFailure
 * - Multi-layer extraction: <script> tolerant atob/url/loadSource regexes, <video>/<source> src attrs, raw .m3u8/.mp4 fallback
 * - Standard AND URL-safe Base64 decoding (with pure-JVM fallback)
 * - Protocol-relative (//) and relative URL resolution
 * - Dynamic Origin/Referer headers derived from real host
 * - Auto-detected mimeType (application/x-mpegURL vs video/mp4)
 * - Descriptive IllegalStateException with URL & HTTP code in [extractStrict]
 */
class JKPlayerExtractor : NodeExtractor {
    override val name = "JKPlayer"
    override val mainUrl = "https://jkanime.net/jkplayer/"
    override val domains = listOf(
        "jkanime.net/jkplayer",
        "jkanime.net/um.php",
        "jkanime.net/jkokru"
    )

    override fun canHandle(url: String): Boolean {
        val host = NodeHttp.originOf(url, "").lowercase()
        if (host.isBlank() || !host.contains("jkanime.net")) return false
        val lower = url.lowercase()
        return domains.any { lower.contains(it.lowercase()) }
    }

    /**
     * Strict extraction throwing descriptive [IllegalStateException] with URL & HTTP status code.
     */
    fun extractStrict(link: String, referer: String? = null): NodeVideo {
        val normalizedLink = NodeHttp.toAbsoluteUrl(link, mainUrl)
        if (normalizedLink.isBlank()) {
            throw IllegalStateException("URL inválida para JKPlayer: '$link'")
        }
        val html = NodeHttp.getStrict(
            url = normalizedLink,
            referer = referer?.takeIf { it.isNotBlank() },
            originFallback = "https://jkanime.net"
        )
        val source = resolveSource(html, normalizedLink)
        return buildVideo(source, normalizedLink, referer)
    }

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        return try {
            val normalizedLink = NodeHttp.toAbsoluteUrl(link, mainUrl)
            if (normalizedLink.isBlank()) return emptyList()
            val html = NodeHttp.getStrict(
                url = normalizedLink,
                referer = referer?.takeIf { it.isNotBlank() },
                originFallback = "https://jkanime.net"
            )
            parseHtml(html, normalizedLink, referer.orEmpty())
        } catch (e: Exception) {
            android.util.Log.w("JKPlayerExtractor", "Extraction failed for $link", e)
            emptyList()
        }
    }

    fun resolveSource(html: String, pageUrl: String): String {
        val results = parseHtml(html, pageUrl, "")
        return results.firstOrNull()?.source ?: throw IllegalStateException(
            "No se encontró la fuente HLS/MP4 de JKPlayer en $pageUrl. La estructura del reproductor puede haber cambiado."
        )
    }

    fun parseHtml(html: String, sourceLink: String, referer: String = "https://jkanime.net/"): List<NodeVideo> {
        val normalizedPage = NodeHttp.toAbsoluteUrl(sourceLink, mainUrl)
            .ifBlank { sourceLink }
            .ifBlank { mainUrl }
        val results = mutableListOf<NodeVideo>()

        // Layer 1: Extract <script> contents and apply tolerant atob(...) and url:/loadSource(...) regexes
        val scriptsContent = NodeHttp.extractScriptsContent(html).ifBlank { html }
        val scriptCandidates = sequenceOf(
            ATOB_URL_REGEX.findAll(scriptsContent).map { it.groupValues[1] },
            RAW_HLS_REGEX.findAll(scriptsContent).map { it.groupValues[1] },
            RAW_HLS_REGEX.findAll(html).map { it.groupValues[1] }
        ).flatten()

        for (candidate in scriptCandidates) {
            val decoded = decodeIfNeeded(candidate, normalizedPage) ?: continue
            if (NodeHttp.isValidMediaUrl(decoded)) {
                results.add(buildVideo(decoded, normalizedPage, referer))
            }
        }

        // Layer 2: Check <video source[src], source[src], video[src]> attributes (including protocol-relative // and relative URLs)
        for (m in MEDIA_ATTR_REGEX.findAll(html)) {
            val rawSrc = m.groupValues[1].trim()
            if (rawSrc.isBlank()) continue
            val resolved = NodeHttp.toAbsoluteUrl(rawSrc, normalizedPage)
            if (NodeHttp.isValidMediaUrl(resolved)) {
                results.add(buildVideo(resolved, normalizedPage, referer))
            }
        }

        // Layer 3: Generic .m3u8 and .mp4 fallback anywhere in HTML
        if (results.isEmpty()) {
            for (m in M3U8_REGEX.findAll(html)) {
                val url = NodeHttp.decodeHtml(m.groupValues[1])
                if (NodeHttp.isValidMediaUrl(url)) {
                    results.add(buildVideo(url, normalizedPage, referer))
                }
            }
        }
        if (results.isEmpty()) {
            for (m in MP4_REGEX.findAll(html)) {
                val url = NodeHttp.decodeHtml(m.groupValues[1])
                if (NodeHttp.isValidMediaUrl(url)) {
                    results.add(buildVideo(url, normalizedPage, referer))
                }
            }
        }

        return results.distinctBy { it.source }
    }

    private fun decodeIfNeeded(value: String, pageUrl: String): String? {
        val cleaned = NodeHttp.decodeHtml(value).trim()
        if (cleaned.isEmpty()) return null
        if (cleaned.startsWith("http://", ignoreCase = true) ||
            cleaned.startsWith("https://", ignoreCase = true) ||
            cleaned.startsWith("//")
        ) {
            return NodeHttp.toAbsoluteUrl(cleaned, pageUrl)
        }
        val decoded = NodeHttp.decodeBase64UrlSafe(cleaned)?.trim()?.let { NodeHttp.decodeHtml(it) } ?: return null
        return if (decoded.startsWith("http://", true) || decoded.startsWith("https://", true) || decoded.startsWith("//")) {
            NodeHttp.toAbsoluteUrl(decoded, pageUrl)
        } else {
            null
        }
    }

    private fun buildVideo(source: String, pageUrl: String, referer: String?): NodeVideo {
        val origin = NodeHttp.originOf(pageUrl, "https://jkanime.net")
        val refHeader = referer?.takeIf { it.isNotBlank() } ?: "$origin/"
        val mimeType = NodeHttp.detectMimeType(source)
        val headers = mapOf(
            "Origin" to origin,
            "Referer" to refHeader,
            "User-Agent" to NodeHttp.DEFAULT_UA
        )
        return NodeVideo(
            source = source,
            quality = if (mimeType == "application/x-mpegURL") "HLS" else "MP4",
            mimeType = mimeType,
            headers = headers,
            subtitles = emptyList(),
            extractorName = name
        )
    }

    companion object {
        // Tolerant: allows whitespace, single quotes, double quotes, and backticks; supports URL-safe Base64.
        private val ATOB_URL_REGEX = Regex(
            """atob\s*\(\s*['"`]\s*([^'"`\s)]+)\s*['"`]\s*\)""",
            RegexOption.IGNORE_CASE
        )

        // Matches url: "...", file: "...", src: "...", or loadSource("...") pointing to m3u8/mp4 (including // relative).
        private val RAW_HLS_REGEX = Regex(
            """(?:url|file|src|loadSource)\s*[:=(]\s*\(?\s*['"`]((?:https?:)?//[^'"`\s<>]+\.(?:m3u8|mp4)[^'"`\s<>]*)['"`]""",
            RegexOption.IGNORE_CASE
        )

        // Matches <video src="...">, <source src="...">, and data-src attributes.
        private val MEDIA_ATTR_REGEX = Regex(
            """<(?:video|source)\b[^>]*\b(?:src|data-src)\s*=\s*['"]([^'"]+)['"]""",
            RegexOption.IGNORE_CASE
        )

        private val M3U8_REGEX = Regex(
            """(https?://[^\s'"<>\\]+\.m3u8[^\s'"<>\\]*)""",
            RegexOption.IGNORE_CASE
        )

        private val MP4_REGEX = Regex(
            """(https?://[^\s'"<>\\]+\.mp4[^\s'"<>\\]*)""",
            RegexOption.IGNORE_CASE
        )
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

        val full = NodeHttp.toAbsoluteUrl(rawUrl, referer)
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
    override val domains = listOf(
        "voe.sx", "voe-unblock", "jilliandescribecompany", "mikaylaarealike",
        "christopherucan", "lancewhosedifficult", "dianaavoidthey", "jonathansociallike",
        "jeffreycontrol", "donaldlineelse", "telyn610zoanthropy", "markstyleall"
    )

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        var html = NodeHttp.get(link, referer ?: mainUrl) ?: return emptyList()
        val redirect = Regex("""window\.location\.href\s*=\s*['"](https?://[^'"]+)['"]""").find(html)?.groupValues?.get(1)
        var base = link
        if (redirect != null && !redirect.contains("voe.sx/notfound", ignoreCase = true)) {
            base = redirect
            html = NodeHttp.get(redirect, link) ?: html
        }
        return parseHtml(html, base)
    }

    fun parseHtml(html: String, baseUrl: String = mainUrl): List<NodeVideo> {
        val headers = mapOf(
            "Referer" to baseUrl,
            "Origin" to NodeHttp.originOf(baseUrl, mainUrl),
            "User-Agent" to NodeHttp.DEFAULT_UA
        )
        val results = mutableListOf<NodeVideo>()

        // 1) Modern VOE obfuscated <script type="application/json">["..."]</script> payload
        for (m in APP_JSON_REGEX.findAll(html)) {
            val encoded = m.groupValues[1].trim()
            val decodedJson = decodeVoePayload(encoded) ?: continue
            runCatching {
                val obj = JSONObject(decodedJson)
                for (key in listOf("source", "direct_access_url")) {
                    val u = obj.optString(key).trim()
                    if (u.startsWith("http") && !isDecoyUrl(u)) {
                        results.add(NodeVideo(u, if (u.contains(".m3u8", true)) "HLS" else "MP4", NodeHttp.detectMimeType(u), headers, emptyList(), name))
                    }
                }
            }
        }

        // 2) Legacy 'hls': base64 fallback
        if (results.isEmpty()) {
            val hlsB64 = Regex("""['"]hls['"]\s*:\s*['"]([A-Za-z0-9+/_=-]{16,})['"]""").find(html)?.groupValues?.get(1)
            if (hlsB64 != null) {
                val decoded = NodeHttp.decodeBase64UrlSafe(hlsB64)?.trim()
                if (!decoded.isNullOrBlank() && decoded.startsWith("http") && !isDecoyUrl(decoded)) {
                    results.add(NodeVideo(decoded, "HLS", "application/x-mpegURL", headers, emptyList(), name))
                }
            }
        }

        // 3) Generic HLS / MP4 scan excluding decoys
        if (results.isEmpty()) {
            results.addAll(GenericHlsExtractor.extractFromText(html, baseUrl, name).filterNot { isDecoyUrl(it.source) })
        }

        return results.distinctBy { it.source }
    }

    companion object {
        private val APP_JSON_REGEX = Regex(
            """<script[^>]*type\s*=\s*['"]application/json['"][^>]*>\s*\[\s*['"]([^'"]{40,})['"]\s*]\s*</script>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        private val JUNK_TOKENS = listOf("@$", "^^", "~@", "%?", "*~", "!!", "#&")

        fun isDecoyUrl(url: String): Boolean {
            val low = url.lowercase()
            return low.contains("big_buck_bunny") || low.contains("test-videos") || low.contains("samplelib")
        }

        fun rot13(input: String): String {
            val sb = StringBuilder(input.length)
            for (c in input) {
                sb.append(
                    when (c) {
                        in 'a'..'z' -> ('a'.code + (c.code - 'a'.code + 13) % 26).toChar()
                        in 'A'..'Z' -> ('A'.code + (c.code - 'A'.code + 13) % 26).toChar()
                        else -> c
                    }
                )
            }
            return sb.toString()
        }

        /**
         * Decodes modern VOE payload: ROT13 -> strip junk markers -> Base64 -> shift(-3) -> reverse -> Base64 -> JSON.
         */
        fun decodeVoePayload(encoded: String): String? {
            return runCatching {
                var s = rot13(encoded)
                for (tok in JUNK_TOKENS) s = s.replace(tok, "_")
                s = s.replace("_", "")
                val step1 = NodeHttp.decodeBase64UrlSafe(s) ?: return@runCatching null
                val shifted = buildString(step1.length) {
                    for (c in step1) append((c.code - 3).toChar())
                }
                val reversed = shifted.reversed()
                val json = NodeHttp.decodeBase64UrlSafe(reversed) ?: return@runCatching null
                json.takeIf { it.trimStart().startsWith("{") }
            }.getOrNull()
        }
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
        } catch (_: Exception) {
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

class Mp4UploadExtractor : NodeExtractor {
    override val name = "Mp4Upload"
    override val mainUrl = "https://www.mp4upload.com"
    override val domains = listOf("mp4upload.com")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val html = NodeHttp.get(link, referer ?: "$mainUrl/") ?: return emptyList()
        return parseHtml(html, link)
    }

    fun parseHtml(html: String, pageUrl: String = mainUrl): List<NodeVideo> {
        val origin = NodeHttp.originOf(pageUrl, mainUrl)
        val headers = mapOf("Referer" to "$origin/", "Origin" to origin, "User-Agent" to NodeHttp.DEFAULT_UA)
        val unpacked = NodeHttp.unpackDeanEdwards(html) ?: html
        val match = Regex("""player\.src\s*\(\s*\{[^}]*\bsrc\s*:\s*['"]([^'"]+\.mp4[^'"]*)['"]""", RegexOption.IGNORE_CASE)
            .find(unpacked)
            ?: Regex("""src\s*:\s*['"](https?://[^'"]+\.mp4[^'"]*)['"]""", RegexOption.IGNORE_CASE).find(unpacked)
            ?: return emptyList()
        val src = NodeHttp.toAbsoluteUrl(match.groupValues[1], pageUrl)
        if (!src.startsWith("http")) return emptyList()
        return listOf(NodeVideo(src, "MP4", "video/mp4", headers, emptyList(), name))
    }
}

class MixDropExtractor : NodeExtractor {
    override val name = "MixDrop"
    override val mainUrl = "https://mixdrop.ag"
    override val domains = listOf("mixdrop.", "mdy48tn97.", "mdbekjwqa.", "mixdrp.")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val norm = link.replace("/f/", "/e/")
        val html = NodeHttp.get(norm, referer ?: "$mainUrl/") ?: return emptyList()
        return parseHtml(html, norm)
    }

    fun parseHtml(html: String, pageUrl: String = mainUrl): List<NodeVideo> {
        val unpacked = NodeHttp.unpackDeanEdwards(html) ?: html
        val raw = Regex("""MDCore\.wurl\s*=\s*['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
            .find(unpacked)?.groupValues?.get(1)
            ?: Regex("""wurl\s*=\s*['"]((?:https?:)?//[^'"]+)['"]""", RegexOption.IGNORE_CASE)
                .find(unpacked)?.groupValues?.get(1)
            ?: return emptyList()
        val url = NodeHttp.toAbsoluteUrl(raw, pageUrl)
        if (!url.startsWith("http")) return emptyList()
        val origin = NodeHttp.originOf(pageUrl, mainUrl)
        val headers = mapOf("Referer" to "$origin/", "User-Agent" to NodeHttp.DEFAULT_UA)
        return listOf(NodeVideo(url, "HD", NodeHttp.detectMimeType(url), headers, emptyList(), name))
    }
}

class UqloadExtractor : NodeExtractor {
    override val name = "Uqload"
    override val mainUrl = "https://uqload.cx"
    override val domains = listOf("uqload.")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val html = NodeHttp.get(link, referer ?: "$mainUrl/") ?: return emptyList()
        return parseHtml(html, link)
    }

    fun parseHtml(html: String, pageUrl: String = mainUrl): List<NodeVideo> {
        val match = Regex("""sources\s*:\s*\[\s*['"]((?:https?:)?//[^'"]+\.(?:mp4|m3u8)[^'"]*)['"]""", RegexOption.IGNORE_CASE)
            .find(html) ?: return emptyList()
        val url = NodeHttp.toAbsoluteUrl(match.groupValues[1], pageUrl)
        val origin = NodeHttp.originOf(pageUrl, mainUrl)
        val headers = mapOf("Referer" to "$origin/", "Origin" to origin, "User-Agent" to NodeHttp.DEFAULT_UA)
        return listOf(NodeVideo(url, if (url.contains(".m3u8", true)) "HLS" else "MP4", NodeHttp.detectMimeType(url), headers, emptyList(), name))
    }
}

class YourUploadExtractor : NodeExtractor {
    override val name = "YourUpload"
    override val mainUrl = "https://www.yourupload.com"
    override val domains = listOf("yourupload.com")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val html = NodeHttp.get(link, referer ?: "$mainUrl/") ?: return emptyList()
        return parseHtml(html, link)
    }

    fun parseHtml(html: String, pageUrl: String = mainUrl): List<NodeVideo> {
        val raw = Regex("""file\s*:\s*['"]((?:https?:)?//[^'"]+\.(?:mp4|m3u8)[^'"]*)['"]""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)
            ?: Regex("""<meta[^>]*property=['"]og:video['"][^>]*content=['"]([^'"]+)['"]""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.get(1)
            ?: return emptyList()
        val url = NodeHttp.toAbsoluteUrl(raw, pageUrl)
        if (!url.startsWith("http")) return emptyList()
        val origin = NodeHttp.originOf(pageUrl, mainUrl)
        val headers = mapOf("Referer" to "$origin/", "User-Agent" to NodeHttp.DEFAULT_UA)
        return listOf(NodeVideo(url, if (url.contains(".m3u8", true)) "HLS" else "MP4", NodeHttp.detectMimeType(url), headers, emptyList(), name))
    }
}

class VidHideExtractor : NodeExtractor {
    override val name = "VidHide"
    override val mainUrl = "https://vidhidevip.com"
    override val domains = listOf("vidhide.", "vidhidepro.", "vidhidevip.", "callistanise.", "dhtpre.")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val html = NodeHttp.get(link, referer ?: "$mainUrl/") ?: return emptyList()
        val unpacked = NodeHttp.unpackDeanEdwards(html) ?: html
        return GenericHlsExtractor.extractFromText(unpacked, link, name)
    }
}

class LuluStreamExtractor : NodeExtractor {
    override val name = "LuluStream"
    override val mainUrl = "https://lulustream.com"
    override val domains = listOf("lulustream.", "luluvdo.", "luluvid.", "lulu.")

    override fun extract(link: String, referer: String?): List<NodeVideo> {
        val html = NodeHttp.get(link, referer ?: "$mainUrl/") ?: return emptyList()
        val unpacked = NodeHttp.unpackDeanEdwards(html) ?: html
        return GenericHlsExtractor.extractFromText(unpacked, link, name)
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
                    mimeType = NodeHttp.detectMimeType(link),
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
            val fileRegex = Regex("""(?:file|src|source)\s*[:=]\s*['"]((?:https?:)?//[^'"]+\.(?:m3u8|mp4)[^'"]*)['"]""", RegexOption.IGNORE_CASE)
            for (m in fileRegex.findAll(text)) {
                val u = NodeHttp.toAbsoluteUrl(m.groupValues[1], referer)
                if (NodeHttp.isValidMediaUrl(u)) {
                    list.add(
                        NodeVideo(
                            source = u,
                            quality = if (u.contains(".m3u8", true)) "HLS" else "MP4",
                            mimeType = NodeHttp.detectMimeType(u),
                            headers = headers,
                            extractorName = extractorName
                        )
                    )
                }
            }
            if (list.isEmpty()) {
                val bare = Regex("""https?://[^\s"'<>\\]+\.m3u8[^\s"'<>\\]*""", RegexOption.IGNORE_CASE)
                for (m in bare.findAll(text)) {
                    val u = NodeHttp.decodeHtml(m.value)
                    if (NodeHttp.isValidMediaUrl(u)) {
                        list.add(NodeVideo(u, "HLS", "application/x-mpegURL", headers, emptyList(), extractorName))
                    }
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
        Mp4UploadExtractor(),
        MixDropExtractor(),
        UqloadExtractor(),
        YourUploadExtractor(),
        VidHideExtractor(),
        LuluStreamExtractor(),
        GenericHlsExtractor()
    )

    @JvmStatic
    fun all(): List<NodeExtractor> = registry

    @JvmStatic
    fun findForUrl(url: String): NodeExtractor? = registry.firstOrNull { it.canHandle(url) }

    @JvmStatic
    fun find(url: String): NodeExtractor? = findForUrl(url)

    @JvmStatic
    @JvmOverloads
    fun extractAll(url: String, referer: String? = null): List<NodeVideo> {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return emptyList()
        val decoded = if (trimmed.startsWith("http%3A", true) || trimmed.startsWith("https%3A", true)) {
            try { URLDecoder.decode(trimmed, "UTF-8") } catch (_: Exception) { trimmed }
        } else trimmed
        if (!decoded.startsWith("http://", true) && !decoded.startsWith("https://", true)) {
            return emptyList()
        }
        val matched = findForUrl(decoded)
        if (matched != null) {
            val res = try {
                matched.extract(decoded, referer)
            } catch (e: Exception) {
                android.util.Log.w("NodeExtractors", "Extraction failed for $decoded", e)
                emptyList()
            }
            if (res.isNotEmpty()) return res
        }
        // Fallback chain for rotated mirror domains: try real HTML parsers across known extractors
        val html = NodeHttp.get(decoded, referer) ?: return emptyList()
        val unpacked = NodeHttp.unpackDeanEdwards(html) ?: html
        val fallbackLabel = matched?.name ?: "Auto"

        val candidates: List<() -> List<NodeVideo>> = listOf(
            { VoeExtractor().parseHtml(html, decoded) },
            { JKPlayerExtractor().parseHtml(html, decoded, referer ?: decoded) },
            { StreamtapeExtractor().parseHtml(unpacked, decoded) },
            { MixDropExtractor().parseHtml(unpacked, decoded) },
            { Mp4UploadExtractor().parseHtml(unpacked, decoded) },
            { UqloadExtractor().parseHtml(unpacked, decoded) },
            { YourUploadExtractor().parseHtml(unpacked, decoded) },
            { OkRuExtractor().parseEmbedHtml(html, decoded) },
            { GenericHlsExtractor.extractFromText(unpacked, decoded, fallbackLabel) }
        )
        for (fn in candidates) {
            val found = try {
                fn()
            } catch (e: Exception) {
                android.util.Log.w("NodeExtractors", "Fallback extraction failed for $decoded", e)
                emptyList()
            }
            if (found.isNotEmpty()) return found.distinctBy { it.source }
        }
        return emptyList()
    }

    @JvmStatic
    @JvmOverloads
    fun extract(url: String, referer: String? = null): NodeVideo? = extractAll(url, referer).firstOrNull()

    suspend fun extractSuspend(url: String, referer: String? = null): NodeVideo? =
        withContext(Dispatchers.IO) { extract(url, referer) }

    @JvmStatic
    fun extractAsync(url: String, referer: String?, callback: NodeVideoCallback) {
        App.io.execute {
            val res = try {
                extract(url, referer)
            } catch (e: Exception) {
                android.util.Log.w("NodeExtractors", "Async extraction failed for $url", e)
                null
            }
            App.main.post { callback.onResult(res) }
        }
    }
}
