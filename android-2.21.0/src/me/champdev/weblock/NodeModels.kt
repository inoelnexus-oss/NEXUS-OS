package me.champdev.weblock

/**
 * Shared data models and interfaces for the Nexus "Nodos" module
 * (StreamFlix-style extractors and content providers built purely on OkHttp + Kotlin).
 */
data class NodeSubtitle(
    @JvmField val label: String,
    @JvmField val file: String,
    @JvmField val lang: String = ""
)

data class NodeVideo(
    @JvmField val source: String,
    @JvmField val quality: String = "Auto",
    @JvmField val mimeType: String = if (source.contains(".m3u8", ignoreCase = true)) {
        "application/x-mpegURL"
    } else {
        "video/mp4"
    },
    @JvmField val headers: Map<String, String> = emptyMap(),
    @JvmField val subtitles: List<NodeSubtitle> = emptyList(),
    @JvmField val extractorName: String = ""
)

data class NodeGenre(
    @JvmField val name: String,
    @JvmField val url: String
)

data class NodeMediaItem(
    @JvmField val providerId: String,
    @JvmField val providerName: String,
    @JvmField val id: String,
    @JvmField val title: String,
    @JvmField val url: String,
    @JvmField val poster: String = "",
    @JvmField val type: String = TYPE_SERIES,
    @JvmField val badge: String = "",
    @JvmField val year: String = ""
) {
    companion object {
        const val TYPE_MOVIE = "movie"
        const val TYPE_SERIES = "series"
        const val TYPE_ANIME = "anime"
    }
}

data class NodeEpisode(
    @JvmField val number: Int,
    @JvmField val title: String,
    @JvmField val url: String,
    @JvmField val seasonNumber: Int = 1,
    @JvmField val thumbnail: String = ""
)

data class NodeSeason(
    @JvmField val number: Int,
    @JvmField val title: String,
    @JvmField val episodes: List<NodeEpisode>
)

data class NodeServer(
    @JvmField val name: String,
    @JvmField val src: String,
    @JvmField val lang: String = "",
    @JvmField val referer: String = ""
)

data class NodeDetail(
    @JvmField val providerId: String,
    @JvmField val providerName: String,
    @JvmField val title: String,
    @JvmField val url: String,
    @JvmField val poster: String = "",
    @JvmField val banner: String = "",
    @JvmField val overview: String = "",
    @JvmField val status: String = "",
    @JvmField val type: String = NodeMediaItem.TYPE_SERIES,
    @JvmField val genres: List<NodeGenre> = emptyList(),
    @JvmField val seasons: List<NodeSeason> = emptyList()
)

interface NodeExtractor {
    val name: String
    val mainUrl: String
    val domains: List<String>

    fun canHandle(url: String): Boolean {
        val lower = url.lowercase()
        return domains.any { lower.contains(it.lowercase()) }
    }

    fun extract(link: String, referer: String? = null): List<NodeVideo>
}

interface NodeProvider {
    val id: String
    val name: String
    val baseUrl: String
    val language: String
    val description: String

    fun home(): List<NodeMediaItem>
    fun search(query: String): List<NodeMediaItem>
    fun movies(): List<NodeMediaItem>
    fun tvShows(): List<NodeMediaItem>
    fun genres(): List<NodeGenre>
    fun byGenre(genre: NodeGenre): List<NodeMediaItem>
    fun details(url: String): NodeDetail?
    fun servers(episodeUrl: String): List<NodeServer>
    fun extractVideo(server: NodeServer): NodeVideo? =
        NodeExtractors.extract(server.src, server.referer.ifBlank { baseUrl + "/" })
}

fun interface NodeVideoCallback {
    fun onResult(video: NodeVideo?)
}

interface NodeStreamCallback {
    fun onBatch(providerName: String, items: List<NodeMediaItem>, completed: Int, total: Int)
    fun onComplete(totalItems: Int, completed: Int, total: Int)
}

