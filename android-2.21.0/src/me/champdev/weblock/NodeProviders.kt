package me.champdev.weblock

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Refactored AnikotoProvider adapted to Nexus OS (me.champdev.weblock + OkHttp + org.json).
 * No Jsoup/Retrofit dependencies required.
 *
 * Improvements:
 * - Composite ID separator "|||" (avoids collision when URLs contain "|")
 * - Fallback HTML selectors for headings, synopsis, posters, genres, ratings
 * - Movie classification via word-boundary regex \b(Movie|Film)\b
 * - Centralized resolveEpisodeReference() avoiding redundant fetches
 * - distinctBy on every returned list and runCatching on non-critical AJAX calls
 * - Diacritic-insensitive search matching
 * - UnsupportedOperationException semantics for unsupported People pages
 */
class AnikotoProvider : NodeProvider {
    override val id = "anikoto"
    override val name = "Anikoto"
    override val baseUrl = "https://anikototv.to"
    override val language = "EN / SUB"
    override val description = "Anime HD, películas y series (anikototv.to)"

    private val ajaxHeaders = mapOf(
        "Accept" to AJAX_ACCEPT,
        "X-Requested-With" to "XMLHttpRequest",
        "Cookie" to COUNTRY_COOKIE
    )

    override fun home(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/home", baseUrl, mapOf("Cookie" to COUNTRY_COOKIE))
            ?: NodeHttp.get(baseUrl, baseUrl, mapOf("Cookie" to COUNTRY_COOKIE))
            ?: return emptyList()
        return parseCards(html, id, name, baseUrl).distinctBy { it.url }
    }

    override fun search(query: String): List<NodeMediaItem> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return home()
        val q = URLEncoder.encode(trimmed, "UTF-8")
        val html = NodeHttp.get("$baseUrl/filter?keyword=$q", baseUrl, mapOf("Cookie" to COUNTRY_COOKIE))
            ?: NodeHttp.get("$baseUrl/search?keyword=$q", baseUrl, mapOf("Cookie" to COUNTRY_COOKIE))
            ?: return emptyList()
        val parsed = parseCards(html, id, name, baseUrl)
        val filtered = parsed.filter { matchesSearchQuery(it.title, trimmed) }
        return (if (filtered.isNotEmpty()) filtered else parsed).distinctBy { it.url }
    }

    override fun movies(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/movie", baseUrl, mapOf("Cookie" to COUNTRY_COOKIE)) ?: return emptyList()
        return parseCards(html, id, name, baseUrl)
            .map { it.copy(type = NodeMediaItem.TYPE_MOVIE) }
            .distinctBy { it.url }
    }

    override fun tvShows(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/tv", baseUrl, mapOf("Cookie" to COUNTRY_COOKIE)) ?: return emptyList()
        return parseCards(html, id, name, baseUrl)
            .map { it.copy(type = NodeMediaItem.TYPE_SERIES) }
            .distinctBy { it.url }
    }

    override fun genres(): List<NodeGenre> {
        val html = runCatching { NodeHttp.get("$baseUrl/filter", baseUrl, mapOf("Cookie" to COUNTRY_COOKIE)) }.getOrNull()
        if (!html.isNullOrBlank()) {
            val dynamic = GENRE_LINK_REGEX.findAll(html).mapNotNull { m ->
                val slug = m.groupValues[1].trim().trimEnd('/')
                val label = NodeHttp.stripTags(m.groupValues[2]).trim()
                if (slug.isBlank() || label.isBlank()) null
                else NodeGenre(label, "$baseUrl/genre/$slug")
            }.distinctBy { it.url }.sortedBy { it.name }.toList()
            if (dynamic.isNotEmpty()) return dynamic
        }
        return DEFAULT_GENRES.map {
            NodeGenre(it, "$baseUrl/genre/${it.lowercase(Locale.ROOT).replace(" ", "-")}")
        }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl, mapOf("Cookie" to COUNTRY_COOKIE)) ?: return emptyList()
        return parseCards(html, id, name, baseUrl).distinctBy { it.url }
    }

    @Throws(UnsupportedOperationException::class)
    fun getPeople(id: String): Nothing {
        throw UnsupportedOperationException("Las páginas de personas no están soportadas por Anikoto ($id)")
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = normalizeUrl(url, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl, mapOf("Cookie" to COUNTRY_COOKIE)) ?: return null
        val detail = parseDetail(html, fullUrl)
        val animeId = ANIME_ID_REGEX.find(html)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }.orEmpty()
        if (animeId.isBlank()) return detail

        val seasons = fetchSeasons(animeId, fullUrl, detail.title)
        val ajaxEps = runCatching { fetchAjaxEpisodes(animeId, fullUrl) }.getOrDefault(emptyList())

        val finalSeasons = when {
            seasons.isNotEmpty() && ajaxEps.isNotEmpty() -> {
                seasons.mapIndexed { idx, s -> if (idx == 0) s.copy(episodes = ajaxEps) else s }
            }
            ajaxEps.isNotEmpty() -> listOf(NodeSeason(inferSeasonNumber(detail.title), "Episodios", ajaxEps))
            seasons.isNotEmpty() -> seasons
            else -> detail.seasons
        }
        return detail.copy(seasons = finalSeasons)
    }

    private fun fetchSeasons(animeId: String, watchUrl: String, title: String): List<NodeSeason> {
        if (animeId.isBlank()) return emptyList()
        return runCatching {
            val raw = NodeHttp.get("$baseUrl/api/seasons/$animeId", watchUrl, ajaxHeaders) ?: return@runCatching emptyList()
            val html = JSONObject(raw).optString("result").orEmpty()
            if (html.isBlank()) return@runCatching emptyList()
            val out = mutableListOf<NodeSeason>()
            val seasonRe = Regex("""<a[^>]*href=["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            var idx = 1
            for (m in seasonRe.findAll(html)) {
                val seasonUrl = normalizeUrl(m.groupValues[1], baseUrl)
                val inner = m.groupValues[2]
                val sTitleRaw = Regex("""class=["'][^"']*name[^"']*["'][^>]*>(.*?)</""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(inner)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }?.ifBlank { null }
                val sNum = extractSeasonNumber(sTitleRaw) ?: idx
                val sTitle = sTitleRaw?.takeUnless { isGenericSeasonTitle(it) } ?: "Temporada $sNum"
                out.add(NodeSeason(sNum, sTitle, listOf(NodeEpisode(1, "Ver temporada $sNum", seasonUrl, sNum))))
                idx++
            }
            out.distinctBy { it.number }
        }.getOrDefault(emptyList())
    }

    private fun fetchAjaxEpisodes(animeId: String, referer: String): List<NodeEpisode> {
        val raw = NodeHttp.get("$baseUrl/ajax/episode/list/$animeId", referer, ajaxHeaders) ?: return emptyList()
        val html = runCatching { JSONObject(raw).optString("result") }.getOrDefault("")
        if (html.isBlank()) return emptyList()
        val out = mutableListOf<NodeEpisode>()
        val re = Regex("""<a[^>]*data-ids=["']([^"']+)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        var idx = 1
        for (m in re.findAll(html)) {
            val token = m.groupValues[1].trim()
            if (token.isEmpty()) continue
            val tag = m.value
            val num = Regex("""data-num=["'](\d+)["']""", RegexOption.IGNORE_CASE).find(tag)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: Regex("""(\d+)""").find(NodeHttp.stripTags(m.groupValues[2]))?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: idx
            val title = Regex("""class=["'][^"']*d-title[^"']*["'][^>]*>(.*?)</""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(m.groupValues[2])?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }
                ?.takeIf { it.isNotBlank() } ?: "Episodio $num"
            out.add(NodeEpisode(num, title, "$baseUrl/__ajax_ep__/${buildCompositeId(token, referer)}"))
            idx++
        }
        return out.distinctBy { it.url }.sortedBy { it.number }
    }

    /**
     * Centralizes resolving (episodeToken, referer) from either an AJAX composite episode reference
     * or a direct watch/movie URL, avoiding redundant requests.
     */
    internal fun resolveEpisodeReference(episodeUrl: String, isMovie: Boolean = false): Pair<String, String> {
        if (episodeUrl.contains("/__ajax_ep__/")) {
            val payload = episodeUrl.substringAfter("/__ajax_ep__/")
            val (token, ref) = splitCompositeId(payload, baseUrl)
            return token to ref
        }
        val watchUrl = normalizeUrl(episodeUrl, baseUrl)
        val html = NodeHttp.get(watchUrl, baseUrl, mapOf("Cookie" to COUNTRY_COOKIE)) ?: return "" to watchUrl
        val animeId = ANIME_ID_REGEX.find(html)?.let { it.groupValues[1].ifBlank { it.groupValues[2] } }.orEmpty()
        if (animeId.isBlank()) return "" to watchUrl
        val firstEp = runCatching { fetchAjaxEpisodes(animeId, watchUrl).firstOrNull() }.getOrNull()
            ?: return "" to watchUrl
        val payload = firstEp.url.substringAfter("/__ajax_ep__/", "")
        val (token, ref) = splitCompositeId(payload, watchUrl)
        return token to (if (isMovie && ref.isBlank()) watchUrl else ref)
    }

    override fun servers(episodeUrl: String): List<NodeServer> {
        val (episodeToken, referer) = resolveEpisodeReference(episodeUrl)
        if (episodeToken.isNotBlank()) {
            val encodedToken = URLEncoder.encode(episodeToken, "UTF-8")
            val raw = NodeHttp.get("$baseUrl/ajax/server/list?servers=$encodedToken", referer, ajaxHeaders)
            val html = runCatching { JSONObject(raw.orEmpty()).optString("result") }.getOrDefault("")
            val ajaxServers = parseAjaxServers(html, referer)
            if (ajaxServers.isNotEmpty()) return ajaxServers
        }
        val fullUrl = normalizeUrl(episodeUrl.substringBefore("/__ajax_ep__/"), baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl, mapOf("Cookie" to COUNTRY_COOKIE)) ?: return emptyList()
        return parseServers(html, fullUrl)
    }

    override fun extractVideo(server: NodeServer): NodeVideo? {
        if (server.src.startsWith(SERVER_LINK_PREFIX)) {
            val payload = server.src.removePrefix(SERVER_LINK_PREFIX)
            val (linkId, compositeRef) = splitCompositeId(payload, server.referer.ifBlank { "$baseUrl/" })
            if (linkId.isBlank()) return null
            val ref = compositeRef.ifBlank { "$baseUrl/" }
            val encodedLinkId = URLEncoder.encode(linkId, "UTF-8")
            val raw = NodeHttp.get("$baseUrl/ajax/server?get=$encodedLinkId", ref, ajaxHeaders) ?: return null
            val targetUrl = runCatching {
                JSONObject(raw).optJSONObject("result")?.optString("url").orEmpty()
            }.getOrDefault("")
            if (targetUrl.isBlank()) return null
            return NodeExtractors.extract(normalizeUrl(targetUrl, baseUrl), ref)
        }
        return super.extractVideo(server)
    }

    fun parseAjaxServers(html: String, referer: String): List<NodeServer> {
        if (html.isBlank()) return emptyList()
        val out = mutableListOf<NodeServer>()
        val typeBlock = Regex(
            """<div[^>]*class=["'][^"']*type[^"']*["'][^>]*data-type=["']([^"']+)["'][^>]*>(.*?)</div>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (tb in typeBlock.findAll(html)) {
            val lang = tb.groupValues[1].uppercase(Locale.ROOT).ifBlank { "SUB" }
            val liRe = Regex(
                """<li[^>]*data-link-id=["']([^"']+)["'][^>]*>(.*?)</li>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            for (li in liRe.findAll(tb.groupValues[2])) {
                val linkId = li.groupValues[1].trim()
                val label = NodeHttp.stripTags(li.groupValues[2]).ifBlank { "Server" }
                if (linkId.isNotEmpty()) {
                    out.add(
                        NodeServer(
                            name = label,
                            src = SERVER_LINK_PREFIX + buildCompositeId(linkId, referer),
                            lang = lang,
                            referer = referer
                        )
                    )
                }
            }
        }
        return out.distinctBy { it.src }
    }

    fun parseDetail(html: String, fullUrl: String): NodeDetail {
        val title = Regex("""<h1[^>]*(?:itemprop=["']name["']|class=["'][^"']*(?:title|name|d-title)[^"']*["'])[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }?.takeIf { it.isNotBlank() }
            ?: Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }?.takeIf { it.isNotBlank() }
            ?: Regex("""<meta\s+property=["']og:title["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
            ?: "Anikoto"

        val poster = Regex("""<meta\s+property=["']og:image["']\s+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let { normalizeUrl(it, baseUrl) }
            ?: Regex("""class=["'][^"']*poster[^"']*["'][^>]*>.*?<img[^>]+(?:src|data-src)=["']([^"']+)["']""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)?.let { normalizeUrl(it, baseUrl) }
            ?: ""

        val banner = extractBackgroundImage(
            Regex("""id=["']player["'][^>]*style=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1).orEmpty()
        ) ?: poster

        val overview = Regex("""<(?:div|p)[^>]*(?:itemprop=["']description["']|class=["'][^"']*(?:synopsis|content|description|desc|story|shorting)[^"']*["'])[^>]*>(.*?)</(?:div|p)>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }.orEmpty()

        val genres = GENRE_LINK_REGEX.findAll(html).mapNotNull { m ->
            val slug = m.groupValues[1].trim().trimEnd('/')
            val gName = NodeHttp.stripTags(m.groupValues[2]).trim()
            if (slug.isBlank() || gName.isBlank()) null
            else NodeGenre(gName, "$baseUrl/genre/$slug")
        }.distinctBy { it.url }.toList()

        val epRegex = Regex("""<a[^>]+href=["']([^"']*(?:/watch/|/ep-|episode-)[^"']*)["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        val episodes = mutableListOf<NodeEpisode>()
        val seen = HashSet<String>()
        var idx = 1
        for (m in epRegex.findAll(html)) {
            val href = normalizeUrl(NodeHttp.decodeHtml(m.groupValues[1]), baseUrl)
            if (!seen.add(href)) continue
            val rawLabel = NodeHttp.stripTags(m.groupValues[2])
            val num = Regex("""(\d+)""").find(rawLabel)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: idx
            val label = if (rawLabel.isBlank() || rawLabel.length > 40) "Ep. $num" else rawLabel
            episodes.add(NodeEpisode(num, label, href))
            idx++
            if (episodes.size >= 150) break
        }
        if (episodes.isEmpty()) {
            episodes.add(NodeEpisode(1, "Ver episodio / película", fullUrl))
        }
        val mediaType = if (isMovieMetadata(html, fullUrl)) NodeMediaItem.TYPE_MOVIE else NodeMediaItem.TYPE_ANIME
        val season = NodeSeason(inferSeasonNumber(title), "Episodios", episodes.distinctBy { it.url }.sortedBy { it.number })
        return NodeDetail(id, name, NodeHttp.decodeHtml(title), fullUrl, poster, banner, overview, "", mediaType, genres, listOf(season))
    }

    fun parseServers(html: String, pageUrl: String): List<NodeServer> {
        val list = mutableListOf<NodeServer>()
        val iframeRegex = Regex("""(?:<iframe[^>]+(?:src|data-src)=|data-embed=|data-video=|data-link=)["'](https?://[^"']+)["']""", RegexOption.IGNORE_CASE)
        for (m in iframeRegex.findAll(html)) {
            val src = NodeHttp.decodeHtml(m.groupValues[1])
            if (src.contains("google") || src.contains("facebook") || src.contains("disqus")) continue
            val hostLabel = NodeExtractors.findForUrl(src)?.name
                ?: NodeHttp.originOf(src, "Server").removePrefix("https://").removePrefix("http://")
            list.add(NodeServer(hostLabel, src, "SUB", pageUrl))
        }
        return list.distinctBy { it.src }
    }

    companion object {
        const val ID_SEPARATOR = "|||"
        const val SERVER_LINK_PREFIX = "anikoto_link:"
        private const val AJAX_ACCEPT = "application/json, text/javascript, */*; q=0.01"
        private const val COUNTRY_COOKIE = "country_code=US"

        private val DEFAULT_GENRES = listOf(
            "Action", "Adventure", "Comedy", "Drama", "Fantasy",
            "Horror", "Mystery", "Romance", "Sci-Fi", "Slice of Life", "Supernatural", "Thriller"
        )

        private val ANIME_ID_REGEX = Regex("""id=["']watch-main["'][^>]*data-id=["']([^"']+)["']|data-id=["']([^"']+)["'][^>]*id=["']watch-main["']""", RegexOption.IGNORE_CASE)
        private val MOVIE_TYPE_REGEX = Regex("""\b(?:Movie|Film)\b""", RegexOption.IGNORE_CASE)
        private val GENRE_LINK_REGEX = Regex("""<a[^>]*href=["'][^"']*/genre/([^"'/]+)/?["'][^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        @JvmStatic
        fun buildCompositeId(first: String, second: String): String = "$first$ID_SEPARATOR$second"

        @JvmStatic
        fun splitCompositeId(id: String, fallbackSecond: String = ""): Pair<String, String> {
            return if (id.contains(ID_SEPARATOR)) {
                id.substringBefore(ID_SEPARATOR).trim() to id.substringAfter(ID_SEPARATOR, fallbackSecond).trim()
            } else if (id.contains("|")) {
                // Backward compatibility for any previously saved single-pipe composite ID
                id.substringBefore("|").trim() to id.substringAfter("|", fallbackSecond).trim()
            } else {
                id.trim() to fallbackSecond
            }
        }

        @JvmStatic
        fun isMovieMetadata(metaText: String, url: String = ""): Boolean {
            return MOVIE_TYPE_REGEX.containsMatchIn(metaText) || MOVIE_TYPE_REGEX.containsMatchIn(url)
        }

        fun extractBackgroundImage(style: String): String? {
            if (style.isBlank()) return null
            return Regex("""background-image\s*:\s*url\(\s*['"]?([^'")]+)['"]?\s*\)""", RegexOption.IGNORE_CASE)
                .find(style)?.groupValues?.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() }
        }

        fun extractSeasonNumber(title: String?): Int? {
            if (title.isNullOrBlank()) return null
            return Regex("""(\d+)""").find(title)?.groupValues?.getOrNull(1)?.toIntOrNull()
        }

        fun inferSeasonNumber(title: String): Int {
            return Regex("""Season\s+(\d+)""", RegexOption.IGNORE_CASE)
                .find(title)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
        }

        fun isGenericSeasonTitle(title: String): Boolean {
            return Regex("""^\s*Season\s+\d+\s*$""", RegexOption.IGNORE_CASE).matches(title)
        }

        fun normalizeUrl(raw: String, baseUrl: String): String = NodeHttp.toAbsoluteUrl(raw, baseUrl)

        private fun normalizeSearchText(text: String): String {
            return Normalizer.normalize(text, Normalizer.Form.NFD)
                .replace(Regex("""\p{Mn}+"""), "")
                .lowercase(Locale.ROOT)
                .replace(Regex("""[^a-z0-9]+"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
        }

        fun matchesSearchQuery(title: String, query: String): Boolean {
            val normalizedQuery = normalizeSearchText(query)
            if (normalizedQuery.isBlank()) return true
            val normalizedTitle = normalizeSearchText(title)
            if (normalizedTitle.contains(normalizedQuery)) return true
            val tokens = normalizedQuery.split(" ").filter { it.length > 1 }
            return tokens.isNotEmpty() && tokens.all { it in normalizedTitle }
        }

        fun parseCards(html: String, providerId: String, providerName: String, baseUrl: String): List<NodeMediaItem> {
            val items = mutableListOf<NodeMediaItem>()
            val seen = HashSet<String>()
            val blockRegex = Regex(
                """<(?:div|article|li)[^>]*class=["'][^"']*(?:item|card|film|anime__item|flw-item|swiper-slide)[^"']*["'][^>]*>(.*?)</(?:div|article|li)>""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
            )
            for (b in blockRegex.findAll(html)) {
                val chunk = b.groupValues[1]
                val hrefMatch = Regex("""href=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(chunk) ?: continue
                val href = normalizeUrl(hrefMatch.groupValues[1], baseUrl)
                if (href.isBlank() || href == baseUrl || href.contains("#") || !seen.add(href)) continue
                val img = Regex("""(?:data-src|src)=["']([^"']+\.(?:jpg|jpeg|png|webp)[^"']*)["']""", RegexOption.IGNORE_CASE)
                    .find(chunk)?.groupValues?.getOrNull(1)?.let { normalizeUrl(it, baseUrl) }.orEmpty()
                val title = Regex("""class=["'][^"']*(?:name|film-name|d-title)[^"']*["'][^>]*>(.*?)</""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(chunk)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }?.takeIf { it.isNotBlank() }
                    ?: Regex("""(?:title|alt)=["']([^"']{2,120})["']""", RegexOption.IGNORE_CASE)
                        .find(chunk)?.groupValues?.getOrNull(1)
                    ?: Regex("""<h[2-5][^>]*>(.*?)</h[2-5]>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                        .find(chunk)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }
                    ?: ""
                val cleanTitle = NodeHttp.decodeHtml(title)
                if (cleanTitle.length < 2) continue
                val metaText = Regex("""class=["'][^"']*(?:meta|fd-infor)[^"']*["'][^>]*>(.*?)</""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                    .find(chunk)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }.orEmpty()
                val isMovie = isMovieMetadata(metaText, href)
                items.add(
                    NodeMediaItem(
                        providerId = providerId,
                        providerName = providerName,
                        id = href.trimEnd('/').substringAfterLast("/").ifBlank { cleanTitle },
                        title = cleanTitle,
                        url = href,
                        poster = img,
                        type = if (isMovie) NodeMediaItem.TYPE_MOVIE else NodeMediaItem.TYPE_ANIME
                    )
                )
                if (items.size >= 40) break
            }
            return items.distinctBy { it.url }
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
            .map { NodeGenre(it.replaceFirstChar { c -> c.uppercase(Locale.ROOT) }, "$baseUrl/genero/$it/") }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = AnikotoProvider.normalizeUrl(url, baseUrl).let { if (it.endsWith("/")) it else "$it/" }
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return null
        val title = Regex("""<div[^>]*class="anime__details__title"[^>]*>.*?<h3[^>]*>(.*?)</h3>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }
            ?: Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }
            ?: "JKAnime"
        val poster = Regex("""<meta\s+property="og:image"\s+content="([^"]+)"""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1).orEmpty()
        val overview = Regex("""<p[^>]*class="[^"]*sinopsis[^"]*"[^>]*>(.*?)</p>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }.orEmpty()

        val lastEp = Regex("""href="#pag(\d+)"[^>]*>\d+\s*-\s*(\d+)</a>""").findAll(html)
            .mapNotNull { it.groupValues[2].toIntOrNull() }.maxOrNull()
            ?: Regex("""episodios\s*:\s*(\d+)""", RegexOption.IGNORE_CASE).find(html)?.groupValues?.getOrNull(1)?.toIntOrNull()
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
                .find(c)?.groupValues?.getOrNull(1) ?: continue
            if (href.contains("/buscar/") || href.contains("/genero/") || href.contains("/directorio/") || !seen.add(href)) continue
            val poster = Regex("""data-setbg=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(c)?.groupValues?.getOrNull(1)
                ?: Regex("""src=["']([^"']+\.(?:jpg|jpeg|png|webp))["']""", RegexOption.IGNORE_CASE).find(c)?.groupValues?.getOrNull(1).orEmpty()
            val title = Regex("""<h5[^>]*>.*?<a[^>]*>(.*?)</a>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(c)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }
                ?: Regex("""title=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(c)?.groupValues?.getOrNull(1)
                ?: continue
            if (title.length < 2) continue
            out.add(NodeMediaItem(id, name, href.trimEnd('/').substringAfterLast("/"), title, href, poster, NodeMediaItem.TYPE_ANIME))
            if (out.size >= 40) break
        }
        return (if (out.isNotEmpty()) out else AnikotoProvider.parseCards(html, id, name, baseUrl)).distinctBy { it.url }
    }

    fun parseServers(html: String, episodeUrl: String): List<NodeServer> {
        val servers = mutableListOf<NodeServer>()
        val jsonArr = Regex("""var\s+servers\s*=\s*(\[.*?\])\s*;""", setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.getOrNull(1)
        if (jsonArr != null) {
            runCatching {
                val arr = JSONArray(jsonArr)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val serverName = obj.optString("server", "JKPlayer")
                    val remote = obj.optString("remote")
                    val url = if (remote.startsWith("http")) remote else NodeHttp.decodeBase64UrlSafe(remote).orEmpty()
                    if (url.startsWith("http")) {
                        servers.add(NodeServer(serverName, url, "SUB", episodeUrl))
                    }
                }
            }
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
            .map { NodeGenre(it.replaceFirstChar { c -> c.uppercase(Locale.ROOT) }, "$baseUrl/browse?genre%5B%5D=$it") }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = AnikotoProvider.normalizeUrl(url, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return null
        val title = Regex("""<h1[^>]*class="Title"[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) } ?: "AnimeFLV"
        val poster = Regex("""<div[^>]*class="Image"[^>]*>.*?<img[^>]+src="([^"]+)"""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { AnikotoProvider.normalizeUrl(it, baseUrl) }.orEmpty()
        val overview = Regex("""<div[^>]*class="Description"[^>]*>(.*?)</div>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }.orEmpty()

        val slug = fullUrl.trimEnd('/').substringAfterLast("/")
        val episodes = mutableListOf<NodeEpisode>()
        val epVar = Regex("""var\s+episodes\s*=\s*(\[\[.*?\]\])\s*;""", setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.getOrNull(1)
        if (epVar != null) {
            runCatching {
                val arr = JSONArray(epVar)
                for (i in 0 until arr.length()) {
                    val pair = arr.optJSONArray(i) ?: continue
                    val num = pair.optInt(0, i + 1)
                    episodes.add(NodeEpisode(num, "Episodio $num", "$baseUrl/ver/$slug-$num"))
                }
            }
        }
        return NodeDetail(id, name, title, fullUrl, poster, poster, overview, "", NodeMediaItem.TYPE_ANIME, emptyList(), listOf(NodeSeason(1, "Episodios", episodes.distinctBy { it.url }.sortedBy { it.number })))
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
            val href = Regex("""href=["'](/anime/[^"']+)["']""").find(c)?.groupValues?.getOrNull(1) ?: continue
            val full = baseUrl + href
            if (!seen.add(full)) continue
            val title = Regex("""<h3[^>]*class="Title"[^>]*>(.*?)</h3>""", setOf(RegexOption.DOT_MATCHES_ALL))
                .find(c)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) } ?: continue
            val poster = Regex("""<img[^>]+src=["']([^"']+)["']""").find(c)?.groupValues?.getOrNull(1)
                ?.let { AnikotoProvider.normalizeUrl(it, baseUrl) }.orEmpty()
            out.add(NodeMediaItem(id, name, href.substringAfterLast("/"), title, full, poster, NodeMediaItem.TYPE_ANIME))
            if (out.size >= 40) break
        }
        return out.distinctBy { it.url }
    }

    fun parseServers(html: String, pageUrl: String): List<NodeServer> {
        val rawJson = Regex("""var\s+videos\s*=\s*(\{.*?\})\s*;""", setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.getOrNull(1) ?: return emptyList()
        val out = mutableListOf<NodeServer>()
        runCatching {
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
                        out.add(NodeServer(title, code, lang.uppercase(Locale.ROOT), pageUrl))
                    }
                }
            }
        }
        return out.distinctBy { it.src }
    }
}

/**
 * TioAnime Node Provider (tioanime.com) — StreamFlix-style anime provider parsing `var videos = [...]`.
 */
class TioAnimeNodeProvider : NodeProvider {
    override val id = "tioanime"
    override val name = "TioAnime"
    override val baseUrl = "https://tioanime.com"
    override val language = "ES-SUB"
    override val description = "Anime subtitulado (multi-servidor HLS/MP4)"

    override fun home(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/directorio", baseUrl) ?: NodeHttp.get(baseUrl, baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun search(query: String): List<NodeMediaItem> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val html = NodeHttp.get("$baseUrl/directorio?q=$q", baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun movies(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/directorio?type%5B%5D=1", baseUrl) ?: return emptyList()
        return parseCards(html).map { it.copy(type = NodeMediaItem.TYPE_MOVIE) }
    }

    override fun tvShows(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/directorio?type%5B%5D=0", baseUrl) ?: return emptyList()
        return parseCards(html).map { it.copy(type = NodeMediaItem.TYPE_ANIME) }
    }

    override fun genres(): List<NodeGenre> {
        return listOf("accion", "aventura", "comedia", "drama", "fantasia", "misterio", "romance", "sci-fi", "shounen", "terror")
            .map { NodeGenre(it.replaceFirstChar { c -> c.uppercase(Locale.ROOT) }, "$baseUrl/directorio?genero%5B%5D=$it") }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl) ?: return emptyList()
        return parseCards(html)
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = AnikotoProvider.normalizeUrl(url, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return null
        val title = Regex("""<h1[^>]*class=["']title["'][^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) } ?: "TioAnime"
        val poster = Regex("""<div[^>]*class=["']thumb["'][^>]*>.*?<img[^>]+src=["']([^"']+)["']""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { AnikotoProvider.normalizeUrl(it, baseUrl) }.orEmpty()
        val overview = Regex("""<p[^>]*class=["']sinopsis["'][^>]*>(.*?)</p>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }.orEmpty()
        val slug = Regex("""var\s+anime_info\s*=\s*\[\s*["'][^"']*["']\s*,\s*["'][^"']*["']\s*,\s*["']([^"']+)["']""").find(html)?.groupValues?.getOrNull(1)
            ?: fullUrl.trimEnd('/').substringAfterLast("/")
        val epsRaw = Regex("""var\s+episodes\s*=\s*\[([\d,\s]+)\]""").find(html)?.groupValues?.getOrNull(1).orEmpty()
        val episodes = epsRaw.split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .distinct()
            .sorted()
            .map { n -> NodeEpisode(n, "Episodio $n", "$baseUrl/ver/$slug-$n") }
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
        val artRe = Regex("""<article[^>]*class=["'][^"']*anime[^"']*["'][^>]*>(.*?)</article>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        for (m in artRe.findAll(html)) {
            val c = m.groupValues[1]
            val href = Regex("""href=["'](/anime/[^"']+)["']""").find(c)?.groupValues?.getOrNull(1) ?: continue
            val full = baseUrl + href
            if (!seen.add(full)) continue
            val title = Regex("""<h3[^>]*class=["']title["'][^>]*>(.*?)</h3>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(c)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) } ?: continue
            val poster = Regex("""<img[^>]+src=["']([^"']+)["']""").find(c)?.groupValues?.getOrNull(1)
                ?.let { AnikotoProvider.normalizeUrl(it, baseUrl) }.orEmpty()
            out.add(NodeMediaItem(id, name, href.substringAfterLast("/"), title, full, poster, NodeMediaItem.TYPE_ANIME))
            if (out.size >= 40) break
        }
        return out.distinctBy { it.url }
    }

    fun parseServers(html: String, pageUrl: String): List<NodeServer> {
        val raw = Regex("""var\s+videos\s*=\s*(\[\[.*?\]\])\s*;""", setOf(RegexOption.DOT_MATCHES_ALL)).find(html)?.groupValues?.getOrNull(1)
            ?: return emptyList()
        val out = mutableListOf<NodeServer>()
        runCatching {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val entry = arr.optJSONArray(i) ?: continue
                val serverName = entry.optString(0, "Server")
                val url = entry.optString(1)
                if (url.startsWith("http")) {
                    out.add(NodeServer(serverName, url, "SUB", pageUrl))
                }
            }
        }
        return out.distinctBy { it.src }
    }
}

/**
 * AnimeOnline.ninja Node Provider — Spanish LAT/SUB anime & movies.
 */
class AnimeOnlineNinjaNodeProvider : NodeProvider {
    override val id = "animeonline"
    override val name = "AnimeOnline"
    override val baseUrl = "https://ww3.animeonline.ninja"
    override val language = "ES-LAT / SUB"
    override val description = "Anime y películas en latino y subtitulado"

    override fun home(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/online/", baseUrl) ?: NodeHttp.get(baseUrl, baseUrl) ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl)
    }

    override fun search(query: String): List<NodeMediaItem> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val html = NodeHttp.get("$baseUrl/?s=$q", baseUrl) ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl)
    }

    override fun movies(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/pelicula/", baseUrl) ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl).map { it.copy(type = NodeMediaItem.TYPE_MOVIE) }
    }

    override fun tvShows(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/online/", baseUrl) ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl).map { it.copy(type = NodeMediaItem.TYPE_ANIME) }
    }

    override fun genres(): List<NodeGenre> {
        return listOf("accion", "aventura", "comedia", "drama", "fantasia", "misterio", "romance", "ciencia-ficcion", "terror")
            .map { NodeGenre(it.replace("-", " ").replaceFirstChar { c -> c.uppercase(Locale.ROOT) }, "$baseUrl/genero/$it/") }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl) ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl)
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = AnikotoProvider.normalizeUrl(url, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return null
        return AnikotoProvider().parseDetail(html, fullUrl).copy(providerId = id, providerName = name)
    }

    override fun servers(episodeUrl: String): List<NodeServer> {
        val fullUrl = AnikotoProvider.normalizeUrl(episodeUrl, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return emptyList()
        return AnikotoProvider().parseServers(html, fullUrl)
    }
}

/**
 * Cuevana Node Provider — Spanish LAT/SUB movies & series catalog.
 */
class CuevanaNodeProvider : NodeProvider {
    override val id = "cuevana"
    override val name = "Cuevana"
    override val baseUrl = "https://cuevana3.eu"
    override val language = "ES-LAT / SUB"
    override val description = "Películas y series en español latino y subtitulado"

    override fun home(): List<NodeMediaItem> {
        val html = NodeHttp.get(baseUrl, baseUrl) ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl)
    }

    override fun search(query: String): List<NodeMediaItem> {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val html = NodeHttp.get("$baseUrl/search?q=$q", baseUrl)
            ?: NodeHttp.get("$baseUrl/?s=$q", baseUrl)
            ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl)
    }

    override fun movies(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/peliculas", baseUrl) ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl).map { it.copy(type = NodeMediaItem.TYPE_MOVIE) }
    }

    override fun tvShows(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/series", baseUrl) ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl).map { it.copy(type = NodeMediaItem.TYPE_SERIES) }
    }

    override fun genres(): List<NodeGenre> {
        return listOf("accion", "aventura", "comedia", "drama", "fantasia", "ciencia-ficcion", "suspenso", "terror")
            .map { NodeGenre(it.replace("-", " ").replaceFirstChar { c -> c.uppercase(Locale.ROOT) }, "$baseUrl/genero/$it") }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl) ?: return emptyList()
        return AnikotoProvider.parseCards(html, id, name, baseUrl)
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = AnikotoProvider.normalizeUrl(url, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return null
        return AnikotoProvider().parseDetail(html, fullUrl).copy(providerId = id, providerName = name)
    }

    override fun servers(episodeUrl: String): List<NodeServer> {
        val fullUrl = AnikotoProvider.normalizeUrl(episodeUrl, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return emptyList()
        return AnikotoProvider().parseServers(html, fullUrl)
    }
}

/**
 * Dynamic NodeProvider exposing the streaming sites configured in the app's own Index / `sites.json`
 * ([Sites.all] / [Sources.SITES]). Allows browsing and extracting links from every active index source.
 */
class IndexSitesNodeProvider : NodeProvider {
    override val id = "index_sites"
    override val name = "Fuentes Index"
    override val baseUrl = Sources.INDEX
    override val language = "MULTI"
    override val description = "Sitios de streaming activos de las fuentes en Index"

    private fun safeSites(): List<Sites.Site> {
        return runCatching { Sites.all().orEmpty() }.getOrDefault(emptyList())
    }

    private fun siteToItem(site: Sites.Site): NodeMediaItem {
        val tagText = site.tags.ifBlank { site.group }
        val lower = (site.group + " " + site.tags + " " + site.name).lowercase(Locale.ROOT)
        val type = when {
            lower.contains("anime") -> NodeMediaItem.TYPE_ANIME
            lower.contains("movie") || lower.contains("pelicula") || lower.contains("película") -> NodeMediaItem.TYPE_MOVIE
            else -> NodeMediaItem.TYPE_SERIES
        }
        return NodeMediaItem(
            providerId = id,
            providerName = name,
            id = site.url,
            title = site.name,
            url = site.url,
            poster = "",
            type = type,
            badge = tagText.take(24)
        )
    }

    override fun home(): List<NodeMediaItem> =
        safeSites().take(40).map { siteToItem(it) }.distinctBy { it.url }

    override fun search(query: String): List<NodeMediaItem> {
        val q = query.trim()
        val sites = safeSites()
        if (q.isBlank()) return sites.take(40).map { siteToItem(it) }
        return sites.filter {
            AnikotoProvider.matchesSearchQuery("${it.name} ${it.tags} ${it.group} ${it.url}", q)
        }.take(40).map { siteToItem(it) }.distinctBy { it.url }
    }

    override fun movies(): List<NodeMediaItem> =
        safeSites().map { siteToItem(it) }.filter { it.type == NodeMediaItem.TYPE_MOVIE }.distinctBy { it.url }

    override fun tvShows(): List<NodeMediaItem> =
        safeSites().map { siteToItem(it) }.filter { it.type != NodeMediaItem.TYPE_MOVIE }.distinctBy { it.url }

    override fun genres(): List<NodeGenre> {
        return safeSites()
            .mapNotNull { it.group.trim().takeIf { g -> g.isNotEmpty() } }
            .distinct()
            .sorted()
            .map { g -> NodeGenre(g, "group://$g") }
    }

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val target = genre.url.removePrefix("group://")
        return safeSites().filter { it.group.equals(target, ignoreCase = true) }.map { siteToItem(it) }
    }

    override fun details(url: String): NodeDetail? {
        val site = safeSites().firstOrNull { it.url == url }
        val title = site?.name ?: NodeHttp.originOf(url, url).removePrefix("https://").removePrefix("http://")
        val desc = site?.tags?.takeIf { it.isNotBlank() } ?: "Sitio de streaming de las fuentes Index."
        val eps = buildList {
            add(NodeEpisode(1, "Abrir sitio principal", url))
            site?.mirrors?.forEachIndexed { idx, m ->
                add(NodeEpisode(idx + 2, "Espejo ${idx + 1}", m))
            }
        }
        return NodeDetail(id, name, title, url, "", "", desc, "", NodeMediaItem.TYPE_SERIES, emptyList(), listOf(NodeSeason(1, "Enlaces", eps)))
    }

    override fun servers(episodeUrl: String): List<NodeServer> {
        val html = NodeHttp.get(episodeUrl, episodeUrl) ?: return listOf(
            NodeServer("Abrir directo", episodeUrl, "WEB", episodeUrl)
        )
        val parsed = AnikotoProvider().parseServers(html, episodeUrl)
        return parsed.ifEmpty { listOf(NodeServer("Sitio web", episodeUrl, "WEB", episodeUrl)) }
    }
}

class DoramasYtNodeProvider : NodeProvider {
    override val id = "doramasyt"
    override val name = "DoramasYT"
    override val baseUrl = "https://doramasyt.com"
    override val language = "ES-SUB / LAT"
    override val description = "K-Dramas, C-Dramas y J-Dramas subtitulados (doramasyt.com)"

    override fun home(): List<NodeMediaItem> {
        val html = NodeHttp.get(baseUrl, baseUrl) ?: return emptyList()
        return parseCards(html, id, name, baseUrl).distinctBy { it.url }
    }

    override fun search(query: String): List<NodeMediaItem> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return home()
        val q = URLEncoder.encode(trimmed, "UTF-8")
        val html = NodeHttp.get("$baseUrl/buscar?q=$q", baseUrl) ?: return emptyList()
        val parsed = parseCards(html, id, name, baseUrl)
        val filtered = parsed.filter { AnikotoProvider.matchesSearchQuery(it.title, trimmed) }
        return (if (filtered.isNotEmpty()) filtered else parsed).distinctBy { it.url }
    }

    override fun movies(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/doramas?categoria=pelicula", baseUrl) ?: return emptyList()
        return parseCards(html, id, name, baseUrl)
            .map { it.copy(type = NodeMediaItem.TYPE_MOVIE) }
            .distinctBy { it.url }
    }

    override fun tvShows(): List<NodeMediaItem> {
        val html = NodeHttp.get("$baseUrl/doramas", baseUrl) ?: return emptyList()
        return parseCards(html, id, name, baseUrl)
            .map { it.copy(type = NodeMediaItem.TYPE_SERIES) }
            .distinctBy { it.url }
    }

    override fun genres(): List<NodeGenre> = listOf(
        NodeGenre("K-Drama", "$baseUrl/doramas?categoria=kdrama"),
        NodeGenre("C-Drama", "$baseUrl/doramas?categoria=cdrama"),
        NodeGenre("J-Drama", "$baseUrl/doramas?categoria=jdrama"),
        NodeGenre("Romance", "$baseUrl/doramas?genero=romance"),
        NodeGenre("Comedia", "$baseUrl/doramas?genero=comedia"),
        NodeGenre("Drama", "$baseUrl/doramas?genero=drama"),
        NodeGenre("Acción", "$baseUrl/doramas?genero=accion"),
        NodeGenre("Misterio", "$baseUrl/doramas?genero=misterio"),
        NodeGenre("Histórico", "$baseUrl/doramas?genero=historico")
    )

    override fun byGenre(genre: NodeGenre): List<NodeMediaItem> {
        val html = NodeHttp.get(genre.url, baseUrl) ?: return emptyList()
        return parseCards(html, id, name, baseUrl).distinctBy { it.url }
    }

    override fun details(url: String): NodeDetail? {
        val fullUrl = AnikotoProvider.normalizeUrl(url, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return null
        return parseDetail(html, fullUrl)
    }

    override fun servers(episodeUrl: String): List<NodeServer> {
        val fullUrl = AnikotoProvider.normalizeUrl(episodeUrl, baseUrl)
        val html = NodeHttp.get(fullUrl, baseUrl) ?: return emptyList()
        return parseServers(html, fullUrl)
    }

    fun parseCards(html: String, providerId: String, providerName: String, origin: String): List<NodeMediaItem> {
        if (html.isBlank()) return emptyList()
        val out = mutableListOf<NodeMediaItem>()
        val cardRe = Regex(
            """<a[^>]*href=["']([^"']*(?:/dorama/|/pelicula/|/ver/)[^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (m in cardRe.findAll(html)) {
            val href = AnikotoProvider.normalizeUrl(m.groupValues[1], origin)
            val inner = m.groupValues[2]
            val title = Regex("""<(?:h2|h3|p|div)[^>]*class=["'][^"']*(?:title|seriestitle|name)[^"']*["'][^>]*>(.*?)</""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(inner)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }
                ?: Regex("""alt=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(inner)?.groupValues?.getOrNull(1)
                ?: NodeHttp.stripTags(inner)
            val cleanTitle = title.trim()
            if (cleanTitle.length < 2 || href.contains("/buscar")) continue
            val poster = Regex("""(?:data-src|src)=["']([^"']+\.(?:jpg|jpeg|png|webp)[^"']*)["']""", RegexOption.IGNORE_CASE)
                .find(inner)?.groupValues?.getOrNull(1)?.let { AnikotoProvider.normalizeUrl(it, origin) }.orEmpty()
            val isMovie = href.contains("/pelicula/", ignoreCase = true)
            out.add(
                NodeMediaItem(
                    providerId = providerId,
                    providerName = providerName,
                    id = href,
                    title = cleanTitle,
                    url = href,
                    poster = poster,
                    type = if (isMovie) NodeMediaItem.TYPE_MOVIE else NodeMediaItem.TYPE_SERIES
                )
            )
        }
        return out.distinctBy { it.url }
    }

    fun parseDetail(html: String, fullUrl: String): NodeDetail {
        val title = Regex("""<h1[^>]*>(.*?)</h1>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }.orEmpty()
        val poster = Regex("""<meta[^>]*property=["']og:image["'][^>]*content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.let { AnikotoProvider.normalizeUrl(it, baseUrl) }.orEmpty()
        val desc = Regex("""<(?:p|div)[^>]*class=["'][^"']*(?:sinopsis|synopsis|text-muted|desc)[^"']*["'][^>]*>(.*?)</(?:p|div)>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
            .find(html)?.groupValues?.getOrNull(1)?.let { NodeHttp.stripTags(it) }.orEmpty()
        val year = Regex("""\b(19|20)\d{2}\b""").find(html)?.value.orEmpty()
        val eps = mutableListOf<NodeEpisode>()
        val epRe = Regex(
            """<a[^>]*href=["']([^"']*(?:/ver/|-episodio-)[^"']+)["'][^>]*>(.*?)</a>""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        var idx = 1
        for (m in epRe.findAll(html)) {
            val epUrl = AnikotoProvider.normalizeUrl(m.groupValues[1], baseUrl)
            val label = NodeHttp.stripTags(m.groupValues[2]).trim()
            val num = Regex("""(?:episodio|cap|ep)[^0-9]*(\d+)""", RegexOption.IGNORE_CASE).find(epUrl)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: Regex("""(\d+)""").find(label)?.groupValues?.getOrNull(1)?.toIntOrNull()
                ?: idx
            eps.add(NodeEpisode(num, if (label.isNotBlank()) label else "Episodio $num", epUrl))
            idx++
        }
        val cleanEps = eps.distinctBy { it.url }.sortedBy { it.number }
        val isMovie = fullUrl.contains("/pelicula/", ignoreCase = true) && cleanEps.isEmpty()
        val seasons = if (cleanEps.isNotEmpty()) {
            listOf(NodeSeason(1, "Episodios", cleanEps))
        } else {
            listOf(NodeSeason(1, "Reproducir", listOf(NodeEpisode(1, title.ifBlank { "Ver ahora" }, fullUrl))))
        }
        return NodeDetail(
            providerId = id,
            providerName = name,
            title = title.ifBlank { "Dorama" },
            url = fullUrl,
            poster = poster,
            banner = poster,
            overview = desc,
            status = year,
            type = if (isMovie) NodeMediaItem.TYPE_MOVIE else NodeMediaItem.TYPE_SERIES,
            genres = emptyList(),
            seasons = seasons
        )
    }

    fun parseServers(html: String, referer: String): List<NodeServer> {
        val out = mutableListOf<NodeServer>()
        val btnRe = Regex(
            """data-video=["']([^"']+)["'][^>]*>(.*?)</""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (m in btnRe.findAll(html)) {
            val rawVal = m.groupValues[1].trim()
            if (rawVal.isEmpty()) continue
            val decoded = if (rawVal.startsWith("http", ignoreCase = true) || rawVal.startsWith("//")) {
                rawVal
            } else {
                NodeHttp.decodeBase64(rawVal).orEmpty().trim()
            }
            if (decoded.startsWith("http", ignoreCase = true) || decoded.startsWith("//")) {
                val label = NodeHttp.stripTags(m.groupValues[2]).ifBlank { "Servidor" }
                out.add(NodeServer(label, AnikotoProvider.normalizeUrl(decoded, baseUrl), "SUB", referer))
            }
        }
        if (out.isEmpty()) {
            out.addAll(AnikotoProvider().parseServers(html, referer))
        }
        return out.distinctBy { it.src }
    }
}

object NodeProviders {
    private val providers: List<NodeProvider> = listOf(
        AnikotoProvider(),
        JkAnimeNodeProvider(),
        AnimeFlvNodeProvider(),
        TioAnimeNodeProvider(),
        AnimeOnlineNinjaNodeProvider(),
        DoramasYtNodeProvider(),
        CuevanaNodeProvider(),
        IndexSitesNodeProvider()
    )

    @JvmStatic
    fun all(): List<NodeProvider> = providers

    @JvmStatic
    fun byId(id: String): NodeProvider? = providers.firstOrNull { it.id.equals(id, ignoreCase = true) }

    @JvmStatic
    fun safeWebUrl(server: NodeServer?, fallbackUrl: String): String {
        val src = server?.src?.trim().orEmpty()
        if (src.startsWith("http://", ignoreCase = true) || src.startsWith("https://", ignoreCase = true)) {
            return src
        }
        val ref = server?.referer?.trim().orEmpty()
        if (ref.startsWith("http://", ignoreCase = true) || ref.startsWith("https://", ignoreCase = true)) {
            return ref
        }
        if (fallbackUrl.startsWith("http://", ignoreCase = true) || fallbackUrl.startsWith("https://", ignoreCase = true)) {
            return fallbackUrl
        }
        return fallbackUrl.substringBefore("/__ajax_ep__/").trim()
    }

    /**
     * Queries all selected providers in parallel and emits each provider's batch immediately
     * via [callback] as soon as that provider completes (no waiting for slower/offline nodes).
     */
    @JvmStatic
    fun streamAll(
        mode: String,
        query: String,
        providerId: String,
        limitPerProvider: Int,
        cancelled: java.util.concurrent.atomic.AtomicBoolean,
        callback: NodeStreamCallback
    ) {
        val targets = if (providerId == "all") providers else listOfNotNull(byId(providerId))
        if (targets.isEmpty()) {
            callback.onComplete(0, 0, 0)
            return
        }
        val pool = Executors.newFixedThreadPool(targets.size)
        val ecs = java.util.concurrent.ExecutorCompletionService<Pair<String, List<NodeMediaItem>>>(pool)
        try {
            for (p in targets) {
                ecs.submit(Callable {
                    if (cancelled.get()) return@Callable p.name to emptyList()
                    val res = runCatching {
                        val list = when {
                            query.trim().length >= 2 -> p.search(query.trim())
                            mode == "movies" -> p.movies()
                            mode == "tv" -> p.tvShows()
                            else -> p.home()
                        }
                        if (limitPerProvider > 0) list.take(limitPerProvider) else list
                    }.getOrDefault(emptyList())
                    p.name to res.distinctBy { it.url }
                })
            }
            val seen = HashSet<String>()
            var completed = 0
            for (i in targets.indices) {
                if (cancelled.get()) break
                val fut = runCatching { ecs.poll(12, TimeUnit.SECONDS) }.getOrNull() ?: continue
                val pair = runCatching { fut.get() }.getOrNull() ?: continue
                completed++
                if (cancelled.get()) break
                val fresh = pair.second.filter { seen.add(it.url) }
                callback.onBatch(pair.first, fresh, completed, targets.size)
            }
            if (!cancelled.get()) {
                callback.onComplete(seen.size, completed, targets.size)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @JvmStatic
    @JvmOverloads
    fun searchAll(query: String, limitPerProvider: Int = 12): List<NodeMediaItem> {
        val q = query.trim()
        if (q.length < 2) return emptyList()
        val pool = Executors.newFixedThreadPool(providers.size)
        return try {
            val futures = providers.map { p ->
                pool.submit(Callable {
                    runCatching { p.search(q).take(limitPerProvider) }.getOrDefault(emptyList())
                })
            }
            val combined = mutableListOf<NodeMediaItem>()
            for (f in futures) {
                runCatching { combined.addAll(f.get(10, TimeUnit.SECONDS)) }
            }
            combined.distinctBy { it.url }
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
                    runCatching { p.home().take(limitPerProvider) }.getOrDefault(emptyList())
                })
            }
            val combined = mutableListOf<NodeMediaItem>()
            for (f in futures) {
                runCatching { combined.addAll(f.get(10, TimeUnit.SECONDS)) }
            }
            combined.distinctBy { it.url }
        } finally {
            pool.shutdownNow()
        }
    }
}
