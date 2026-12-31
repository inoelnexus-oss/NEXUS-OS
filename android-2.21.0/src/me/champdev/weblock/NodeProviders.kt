package me.champdev.weblock

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Pure OkHttp + regex/HTML implementation of AnikotoProvider (anikototv.to).
 * No Jsoup/Retrofit dependencies required.
 */
class AnikotoProvider : NodeProvider {
    override val id = "anikoto"
    override val name = "Anikoto"
    override val baseUrl = "https://anikototv.to"
    override val language = "EN / SUB"
    override val description = "Anime HD, películas y series (anikototv.to)"

    override fun home(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/home", baseUrl) ?: NodeHttp.get(baseUrl, baseUrl) ?: return emptyList()
        return parseCards(html, id, name, baseUrl)
    }

    override fun search(query: String): List<NodeMediaItem> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val html = NodeHttp.get("$baseUrl/filter?keyword=$q", baseUrl)
            ?: NodeHttp.get("$baseUrl/search?keyword=$q", baseUrl)
            ?: return emptyList()
        return parseCards(html, id, name, baseUrl)
    }

    override fun movies(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/movie", baseUrl) ?: return emptyList()
        return parseCards(html, id, name, baseUrl).map { it.copy(type = NodeMediaItem.TYPE_MOVIE) }
    }

    override fun tvShows(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/tv", baseUrl) ?: return emptyList()
        return parseCards(html, id, name, baseUrl).map { it.copy(type = NodeMediaItem.TYPE_SERIES) }
    }

    override fun genres(): List<NodeGenre> {
        return listOf(
            "Action", "Adventure", "Comedy", "Drama", "Fantasy",
            "Horror", "Mystery", "Romance", "Sci-Fi", "Slice of Life", "Supernatural", "Thriller"
        ).map { NodeGenre(it, "$baseUrl/genre/${it.lowercase().replace(" ", "-")}") }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl) ?: return emptyList()
        return parseCards(html, id, name, baseUrl)
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = normalizeUrl(url, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return null
        return parseDetail(html, fullUrl)
    }

    override fun servers(episodeUrl: String): List<NodeServer> {
        val fullUrl = normalizeUrl(episodeUrl, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return emptyList()
        return parseServers(html, fullUrl)
    }

    fun parseDetail(html: String, fullUrl: String): NodeDetail {
        val title = Regex("""<h1[^>]*class="[^"]*(?:title|name)[^"]*"[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) }
            ?: Regex("""<meta\s+property="og:title"\s+content="([^"]+)" """, RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: "Anikoto"
        val poster = Regex("""<meta\s+property="og:image"\s+content="([^"]+)"""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1)?.let { normalizeUrl(it, baseUrl) }.orEmpty()
        val overview = Regex("""<(?:div|p)[^>]*class="[^"]*(?:desc|synopsis|story|shorting)[^"]*"[^>]*>(.*?)</(?:div|p)>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) }.orEmpty()

        val epRegex = Regex("""<a[^>]+href="([^"]*(?:/watch/|/ep-|episode-)[^"]*)"[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val episodes = mutableListOf<NodeEpisode>()
        val seen = HashSet<String>()
        var idx = 1
        for (m in epRegex.findAll(html)) {
            val href = normalizeUrl(NodeHttp.decodeHtml(m.groupValues[1]), baseUrl)
            if (!seen.add(href)) continue
            val rawLabel = NodeHttp.stripTags(m.groupValues[2])
            val num = Regex("""(\d+)""").find(rawLabel)?.groupValues?.get(1)?.toIntOrNull() ?: idx
            val label = if (rawLabel.isBlank() || rawLabel.length > 40) "Ep. $num" else rawLabel
            episodes.add(NodeEpisode(num, label, href))
            idx++
            if (episodes.size >= 150) break
        }
        if (episodes.isEmpty()) {
            episodes.add(NodeEpisode(1, "Ver episodio / película", fullUrl))
        }
        val season = NodeSeason(1, "Episodios", episodes.sortedBy { it.number })
        return NodeDetail(id, name, NodeHttp.decodeHtml(title), fullUrl, poster, poster, overview, "", NodeMediaItem.TYPE_ANIME, emptyList(), listOf(season))
    }

    fun parseServers(html: String, pageUrl: String): List<NodeServer> {
        val list = mutableListOf<NodeServer>()
        val iframeRegex = Regex("""(?:<iframe[^>]+(?:src|data-src)=|data-embed=|data-video=|data-link=)["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
        for (m in iframeRegex.findAll(html)) {
            val src = NodeHttp.decodeHtml(m.groupValues[1])
            if (src.contains("google") || src.contains("facebook") || src.contains("disqus")) continue
            val hostLabel = NodeExtractors.findForUrl(src)?.name ?: NodeHttp.originOf(src, "Server").removePrefix("https://").removePrefix("http://")
            list.add(NodeServer(hostLabel, src, "SUB", pageUrl))
        }
        return list.distinctBy { it.src }
    }

    companion object {
        fun normalizeUrl(raw: String, baseUrl: String): String {
            val s = NodeHttp.decodeHtml(raw).trim()
            return when {
                s.startsWith("http://") || s.startsWith("https://") -> s
                s.startsWith("//") -> "https:$s"
                s.startsWith("/") -> baseUrl.trimEnd('/') + s
                else -> "${baseUrl.trimEnd('/')}/$s"
            }
        }

        fun parseCards(html: String, providerId: String, providerName: String, baseUrl: String): List<NodeMediaItem> {
            val items = mutableListOf<NodeMediaItem>()
            val seen = HashSet<String>()
            val blockRegex = Regex(
                """<(?:div|article|li)[^>]*class="[^"]*(?:item|card|film|anime__item|flw-item)[^"]*"[^>]*>(.*?)</(?:div|article|li)>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            for (b in blockRegex.findAll(html)) {
                val chunk = b.groupValues[1]
                val hrefMatch = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(chunk) ?: continue
                val href = normalizeUrl(hrefMatch.groupValues[1], baseUrl)
                if (href == baseUrl || href.contains("#") || !seen.add(href)) continue
                val img = Regex("""(?:data-src|src)=["']([^"']+\.(?:jpg|jpeg|png|webp)[^"']*)["']""", RegexOption.IGNORE_CASE)
                    .find(chunk)?.groupValues?.get(1)?.let { normalizeUrl(it, baseUrl) }.orEmpty()
                val title = Regex("""(?:title|alt)=["']([^"']{2,120})["']""", RegexOption.IGNORE_CASE)
                    .find(chunk)?.groupValues?.get(1)
                    ?: Regex("""<h[2-5][^>]*>(.*?)</h[2-5]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .find(chunk)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) }
                    ?: ""
                val cleanTitle = NodeHttp.decodeHtml(title)
                if (cleanTitle.length < 2) continue
                items.add(
                    NodeMediaItem(
                        providerId = providerId,
                        providerName = providerName,
                        id = href.substringAfterLast("/").ifBlank { cleanTitle },
                        title = cleanTitle,
                        url = href,
                        poster = img,
                        type = if (href.contains("movie", true)) NodeMediaItem.TYPE_MOVIE else NodeMediaItem.TYPE_ANIME
                    )
                )
                if (items.size >= 40) break
            }
            return items
        }
    }
}

/**
 * JKAnime Node Provider — pairs directly with JKPlayerExtractor (atob HLS decode).
 */
class JkAnimeNodeProvider : NodeProvider {
    override val id = "jkanime"
    override val name = "JKAnime"
    override val baseUrl = "https://jkanime.net"
    override val language = "ES-SUB"
    override val description = "Anime subtitulado con JKPlayer HLS"

    override fun home(): List<NodeMediaItem> {
        val html = NodeHttp.get(baseUrl, baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun search(query: String): List<NodeMediaItem> {
        val q = URLEncoder.encode(query.trim(), "UTF-8").replace("+", "_")
        val html = NodeHttp.get("$baseUrl/buscar/$q/", baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun movies(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/directorio/?tipo=pelicula", baseUrl) ?: return emptyList()
        return parseCards(html).map { it.copy(type = NodeMediaItem.TYPE_MOVIE) }
    }

    override fun tvShows(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/directorio/?tipo=anime", baseUrl) ?: return emptyList()
        return parseCards(html).map { it.copy(type = NodeMediaItem.TYPE_ANIME) }
    }

    override fun genres(): List<NodeGenre> {
        return listOf("accion", "aventura", "comedia", "drama", "fantasia", "misterio", "romance", "sci-fi", "shonen", "terror")
            .map { NodeGenre(it.replaceFirstChar { c -> c.uppercase() }, "$baseUrl/genero/$it/") }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = AnikotoProvider.normalizeUrl(url, baseUrl).let { if (it.endsWith("/")) it else "$it/" }
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return null
        val title = Regex("""<div[^>]*class="anime__details__title"[^>]*>.*?<h3[^>]*>(.*?)</h3>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) }
            ?: Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) }
            ?: "JKAnime"
        val poster = Regex("""<meta\s+property="og:image"\s+content="([^"]+)"""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.get(1).orEmpty()
        val overview = Regex("""<p[^>]*class="[^"]*sinopsis[^"]*"[^>]*>(.*?)</p>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) }.orEmpty()

        val lastEp = Regex("""href="#pag(\d+)"[^>]*>\d+\s*-\s*(\d+)</a>""").findAll(html)
            .mapNotNull { it.groupValues[2].toIntOrNull() }.maxOrNull()
            ?: Regex("""episodios\s*:\s*(\d+)""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)?.toIntOrNull()
            ?: 12
        val count = lastEp.coerceIn(1, 200)
        val episodes = (1..count).map { n ->
            NodeEpisode(n, "Episodio $n", "$fullUrl$n/")
        }
        return NodeDetail(id, name, title, fullUrl, poster, poster, overview, "", NodeMediaItem.TYPE_ANIME, emptyList(), listOf(NodeSeason(1, "Episodios", episodes)))
    }

    override fun servers(episodeUrl: String): List<NodeServer> {
        val fullUrl = AnikotoProvider.normalizeUrl(episodeUrl, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return emptyList()
        return parseServers(html, fullUrl)
    }

    fun parseCards(html: String): List<NodeMediaItem> {
        val out = mutableListOf<NodeMediaItem>()
        val seen = HashSet<String>()
        val cardRegex = Regex(
            """<div[^>]*class="[^"]*anime__item[^"]*"[^>]*>(.*?)</div>\s*</div>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (m in cardRegex.findAll(html)) {
            val c = m.groupValues[1]
            val href = Regex("""href=["'](https://jkanime\.net/[^"'/]+/?)["']""", RegexOption.IGNORE_CASE)
                .find(c)?.groupValues?.get(1) ?: continue
            if (href.contains("/buscar/") || href.contains("/genero/") || href.contains("/directorio/") || !seen.add(href)) continue
            val poster = Regex("""data-setbg=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(c)?.groupValues?.get(1)
                ?: Regex("""src=["']([^"']+\.(?:jpg|jpeg|png|webp))["']""", RegexOption.IGNORE_CASE).find(c)?.groupValues?.get(1).orEmpty()
            val title = Regex("""<h5[^>]*>.*?<a[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(c)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) }
                ?: Regex("""title=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(c)?.groupValues?.get(1)
                ?: continue
            if (title.length < 2) continue
            out.add(NodeMediaItem(id, name, href.trimEnd('/').substringAfterLast("/"), title, href, poster, NodeMediaItem.TYPE_ANIME))
            if (out.size >= 40) break
        }
        return if (out.isNotEmpty()) out else AnikotoProvider.parseCards(html, id, name, baseUrl)
    }

    fun parseServers(html: String, episodeUrl: String): List<NodeServer> {
        val servers = mutableListOf<NodeServer>()
        // JKAnime encodes servers as var servers = [...] JSON or video[i] = '<iframe src="...">';
        val jsonArr = Regex("""var\s+servers\s*=\s*(\[.*?\])\s*;""", setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.get(1)
        if (jsonArr != null) {
            try {
                val arr = JSONArray(jsonArr)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val serverName = obj.optString("server", "JKPlayer")
                    val remote = obj.optString("remote")
                    val url = if (remote.startsWith("http")) remote else NodeHttp.decodeBase64(remote).orEmpty()
                    if (url.startsWith("http")) {
                        servers.add(NodeServer(serverName, url, "SUB", episodeUrl))
                    }
                }
            } catch (_: Throwable) {}
        }
        val videoAssign = Regex("""video\[\d+\]\s*=\s*['"].*?src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
        for (m in videoAssign.findAll(html)) {
            val u = AnikotoProvider.normalizeUrl(m.groupValues[1], baseUrl)
            val sName = NodeExtractors.findForUrl(u)?.name ?: "JKPlayer"
            servers.add(NodeServer(sName, u, "SUB", episodeUrl))
        }
        return servers.distinctBy { it.src }
    }
}

/**
 * AnimeFLV Node Provider (www3.animeflv.net) — parses `var videos = {...}` JSON.
 */
class AnimeFlvNodeProvider : NodeProvider {
    override val id = "animeflv"
    override val name = "AnimeFLV"
    override val baseUrl = "https://www3.animeflv.net"
    override val language = "ES-SUB"
    override val description = "Anime subtitulado (multi-servidor)"

    override fun home(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/browse?order=default", baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun search(query: String): List<NodeMediaItem> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val html = NodeHttp.get("$baseUrl/browse?q=$q", baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun movies(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/browse?type%5B%5D=movie", baseUrl) ?: return emptyList()
        return parseCards(html).map { it.copy(type = NodeMediaItem.TYPE_MOVIE) }
    }

    override fun tvShows(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/browse?type%5B%5D=tv", baseUrl) ?: return emptyList()
        return parseCards(html).map { it.copy(type = NodeMediaItem.TYPE_ANIME) }
    }

    override fun genres(): List<NodeGenre> {
        return listOf("accion", "aventura", "comedia", "drama", "fantasia", "misterio", "romance", "sci-fi", "shounen", "terror")
            .map { NodeGenre(it.replaceFirstChar { c -> c.uppercase() }, "$baseUrl/browse?genre%5B%5D=$it") }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = AnikotoProvider.normalizeUrl(url, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return null
        val title = Regex("""<h1[^>]*class="Title"[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) } ?: "AnimeFLV"
        val poster = Regex("""<div[^>]*class="Image"[^>]*>.*?<img[^>]+src="([^"]+)"""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let { AnikotoProvider.normalizeUrl(it, baseUrl) }.orEmpty()
        val overview = Regex("""<div[^>]*class="Description"[^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) }.orEmpty()

        val slug = fullUrl.trimEnd('/').substringAfterLast("/")
        val episodes = mutableListOf<NodeEpisode>()
        val epVar = Regex("""var\s+episodes\s*=\s*(\[\[.*?\]\])\s*;""", setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.get(1)
        if (epVar != null) {
            try {
                val arr = JSONArray(epVar)
                for (i in 0 until arr.length()) {
                    val pair = arr.optJSONArray(i) ?: continue
                    val num = pair.optInt(0, i + 1)
                    episodes.add(NodeEpisode(num, "Episodio $num", "$baseUrl/ver/$slug-$num"))
                }
            } catch (_: Throwable) {}
        }
        return NodeDetail(id, name, title, fullUrl, poster, poster, overview, "", NodeMediaItem.TYPE_ANIME, emptyList(), listOf(NodeSeason(1, "Episodios", episodes.sortedBy { it.number })))
    }

    override fun servers(episodeUrl: String): List<NodeServer> {
        val fullUrl = AnikotoProvider.normalizeUrl(episodeUrl, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return emptyList()
        return parseServers(html, fullUrl)
    }

    private fun parseCards(html: String): List<NodeMediaItem> {
        val out = mutableListOf<NodeMediaItem>()
        val seen = HashSet<String>()
        val artRegex = Regex("""<article[^>]*class="Anime[^"]*"[^>]*>(.*?)</article>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        for (m in artRegex.findAll(html)) {
            val c = m.groupValues[1]
            val href = Regex("""href=["'](/anime/[^"']+)["']""").find(c)?.groupValues?.get(1) ?: continue
            val full = baseUrl + href
            if (!seen.add(full)) continue
            val title = Regex("""<h3[^>]*class="Title"[^>]*>(.*?)</h3>""", setOf(RegexOption.DOT_MATCHES_ALL))
                .find(c)?.groupValues?.get(1)?.let { NodeHttp.stripTags(it) } ?: continue
            val poster = Regex("""<img[^>]+src=["']([^"']+)["']""").find(c)?.groupValues?.get(1)
                ?.let { AnikotoProvider.normalizeUrl(it, baseUrl) }.orEmpty()
            out.add(NodeMediaItem(id, name, href.substringAfterLast("/"), title, full, poster, NodeMediaItem.TYPE_ANIME))
            if (out.size >= 40) break
        }
        return out
    }

    fun parseServers(html: String, pageUrl: String): List<NodeServer> {
        val rawJson = Regex("""var\s+videos\s*=\s*(\{.*?\})\s*;""", setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.get(1) ?: return emptyList()
        val out = mutableListOf<NodeServer>()
        try {
            val obj = JSONObject(rawJson)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val lang = keys.next()
                val arr = obj.optJSONArray(lang) ?: continue
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val title = s.optString("title", s.optString("server", "Server"))
                    val code = s.optString("code", s.optString("url"))
                    if (code.startsWith("http")) {
                        out.add(NodeServer(title, code, lang.uppercase(), pageUrl))
                    }
                }
            }
        } catch (_: Throwable) {}
        return out.distinctBy { it.src }
    }
}

object NodeProviders {
    private val providers: List<NodeProvider> = listOf(
        AnikotoProvider(),
        JkAnimeNodeProvider(),
        AnimeFlvNodeProvider()
    )

    @JvmStatic
    fun all(): List<NodeProvider> = providers

    @JvmStatic
    fun byId(id: String): NodeProvider? = providers.firstOrNull { it.id.equals(id, ignoreCase = true) }

    @JvmStatic
    @JvmOverloads
    fun searchAll(query: String, limitPerProvider: Int = 12): List<NodeMediaItem> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val pool = Executors.newFixedThreadPool(providers.size)
        return try {
            val futures = providers.map { p ->
                pool.submit(Callable {
                    try { p.search(q).take(limitPerProvider) } catch (_: Throwable) { emptyList() }
                })
            }
            val combined = mutableListOf<NodeMediaItem>()
            for (f in futures) {
                try {
                    combined.addAll(f.get(10, TimeUnit.SECONDS))
                } catch (_: Throwable) {}
            }
            combined
        } finally {
            pool.shutdownNow()
        }
    }

    @JvmStatic
    @JvmOverloads
    fun homeAll(limitPerProvider: Int = 10): List<NodeMediaItem> {
        val pool = Executors.newFixedThreadPool(providers.size)
        return try {
            val futures = providers.map { p ->
                pool.submit(Callable {
                    try { p.home().take(limitPerProvider) } catch (_: Throwable) { emptyList() }
                })
            }
            val combined = mutableListOf<NodeMediaItem>()
            for (f in futures) {
                try {
                    combined.addAll(f.get(10, TimeUnit.SECONDS))
                } catch (_: Throwable) {}
            }
            combined
        } finally {
            pool.shutdownNow()
        }
    }
}
