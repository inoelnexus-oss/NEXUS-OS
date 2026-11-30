package me.champdev.weblock

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.json.JSONArray

/**
 * Single source of truth for watch history and "Continue Watching" persistence via Room.
 * Exposes Flow + suspend APIs for Kotlin consumers and non-blocking IO bridge helpers for Java screens.
 */
class WatchHistoryRepository(private val dao: WatchHistoryDao) {

    fun observeHistory(profileId: String, limit: Int = History.MAX): Flow<List<WatchHistoryEntity>> =
        dao.observeHistory(profileId, limit)

    fun observeContinueWatching(profileId: String, limit: Int = 30): Flow<List<WatchHistoryEntity>> =
        dao.observeContinueWatching(profileId, limit)

    suspend fun getAllForProfile(profileId: String): List<WatchHistoryEntity> =
        dao.getAllForProfile(profileId, History.MAX)

    suspend fun getContinueWatching(profileId: String): List<WatchHistoryEntity> =
        dao.getContinueWatching(profileId, 30)

    suspend fun upsert(entry: WatchHistoryEntity) {
        dao.upsert(entry)
    }

    suspend fun replaceAllForProfile(profileId: String, entries: List<WatchHistoryEntity>) {
        dao.clearProfile(profileId)
        if (entries.isNotEmpty()) {
            dao.upsertAll(entries.take(History.MAX))
        }
    }

    suspend fun updatePosition(
        profileId: String,
        site: String,
        normalizedTitle: String,
        posMs: Long,
        durMs: Long,
        posEpisode: String,
        posAt: Long,
        completed: Boolean
    ) {
        dao.updatePlaybackPosition(profileId, site, normalizedTitle, posMs, durMs, posEpisode, posAt, completed)
    }

    suspend fun bestResumeMs(profileId: String, normalizedTitle: String, posEpisode: String): Long {
        return dao.findBestResume(profileId, normalizedTitle, posEpisode)?.posMs ?: 0L
    }

    suspend fun deleteEntry(profileId: String, site: String, normalizedTitle: String) {
        dao.deleteEntry(profileId, site, normalizedTitle)
    }

    suspend fun clearProfile(profileId: String) {
        dao.clearProfile(profileId)
    }

    suspend fun migrateLegacyJsonIfEmpty(profileId: String, rawJson: String) {
        if (rawJson.isBlank() || rawJson == "[]") return
        if (dao.countForProfile(profileId) > 0) return
        val items = parseLegacyJson(profileId, rawJson)
        if (items.isNotEmpty()) {
            dao.upsertAll(items)
        }
    }

    companion object {
        private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        @Volatile
        private var defaultRepo: WatchHistoryRepository? = null

        @JvmStatic
        fun getDefault(context: Context): WatchHistoryRepository {
            return defaultRepo ?: synchronized(this) {
                defaultRepo ?: WatchHistoryRepository(
                    WatchHistoryDatabase.getInstance(context).watchHistoryDao()
                ).also { defaultRepo = it }
            }
        }

        private fun safeRepo(): WatchHistoryRepository? {
            val app = App.app ?: return null
            return try {
                getDefault(app)
            } catch (_: Throwable) {
                null
            }
        }

        @JvmStatic
        fun toEntity(profileId: String, e: History.Entry): WatchHistoryEntity {
            val norm = History.same(e.title)
            val completed = e.dur > 0 && e.pos == 0L && e.posAt > 0L
            return WatchHistoryEntity(
                profileId = profileId,
                site = e.site ?: "",
                normalizedTitle = if (norm.isEmpty()) (e.title ?: "") else norm,
                siteUrl = e.siteUrl ?: "",
                title = e.title ?: "",
                url = e.url ?: "",
                image = e.image ?: "",
                episode = e.episode ?: "",
                posMs = e.pos,
                durMs = e.dur,
                posEpisode = e.posEpisode ?: "",
                posAt = e.posAt,
                updatedAt = if (e.time > 0) e.time else System.currentTimeMillis(),
                mediaType = if (!e.episode.isNullOrEmpty() || !e.posEpisode.isNullOrEmpty()) "series" else "movie",
                imdbId = "",
                completed = completed
            )
        }

        @JvmStatic
        fun fromEntity(en: WatchHistoryEntity): History.Entry {
            val e = History.Entry()
            e.site = en.site
            e.siteUrl = en.siteUrl
            e.title = en.title
            e.url = en.url
            e.image = en.image
            e.episode = en.episode
            e.time = en.updatedAt
            e.pos = en.posMs
            e.dur = en.durMs
            e.posEpisode = en.posEpisode
            e.posAt = en.posAt
            return e
        }

        @JvmStatic
        fun parseLegacyJson(profileId: String, rawJson: String): List<WatchHistoryEntity> {
            val out = ArrayList<WatchHistoryEntity>()
            try {
                val arr = JSONArray(rawJson)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val rawTitle = o.optString("title").replace(Regex("\\s*[(\\[]\\d{4}[)\\]]$"), "")
                    val site = o.optString("site")
                    val norm = History.same(rawTitle).ifEmpty { rawTitle }
                    if (site.isEmpty() || norm.isEmpty()) continue
                    val dur = o.optLong("dur")
                    val pos = o.optLong("pos")
                    val posAt = o.optLong("posAt")
                    val ep = o.optString("episode")
                    val posEp = o.optString("posEp")
                    out.add(
                        WatchHistoryEntity(
                            profileId = profileId,
                            site = site,
                            normalizedTitle = norm,
                            siteUrl = o.optString("siteUrl"),
                            title = rawTitle,
                            url = o.optString("url"),
                            image = o.optString("image"),
                            episode = ep,
                            posMs = pos,
                            durMs = dur,
                            posEpisode = posEp,
                            posAt = posAt,
                            updatedAt = o.optLong("time"),
                            mediaType = if (ep.isNotEmpty() || posEp.isNotEmpty()) "series" else "movie",
                            imdbId = "",
                            completed = dur > 0 && pos == 0L && posAt > 0L
                        )
                    )
                }
            } catch (_: Throwable) { }
            return out
        }

        @JvmStatic
        fun syncLegacyAsync(profileId: String, rawJson: String) {
            val repo = safeRepo() ?: return
            repoScope.launch {
                try {
                    repo.migrateLegacyJsonIfEmpty(profileId, rawJson)
                } catch (_: Throwable) { }
            }
        }

        @JvmStatic
        fun upsertAsync(profileId: String, entry: History.Entry) {
            val repo = safeRepo() ?: return
            val entity = toEntity(profileId, entry)
            repoScope.launch {
                try {
                    repo.upsert(entity)
                } catch (_: Throwable) { }
            }
        }

        @JvmStatic
        fun updatePositionAsync(
            profileId: String,
            site: String,
            rawTitle: String,
            posMs: Long,
            durMs: Long,
            posEpisode: String,
            posAt: Long,
            completed: Boolean
        ) {
            val repo = safeRepo() ?: return
            val clean = History.titleOf(rawTitle, site)
            val norm = History.same(clean)
            if (norm.isEmpty()) return
            repoScope.launch {
                try {
                    repo.updatePosition(profileId, site, norm, posMs, durMs, posEpisode, posAt, completed)
                } catch (_: Throwable) { }
            }
        }

        @JvmStatic
        fun replaceAllAsync(profileId: String, list: List<History.Entry>) {
            val repo = safeRepo() ?: return
            val mapped = list.map { toEntity(profileId, it) }
            repoScope.launch {
                try {
                    repo.replaceAllForProfile(profileId, mapped)
                } catch (_: Throwable) { }
            }
        }

        @JvmStatic
        fun deleteAsync(profileId: String, entry: History.Entry) {
            val repo = safeRepo() ?: return
            val norm = History.same(entry.title ?: "").ifEmpty { entry.title ?: "" }
            val site = entry.site ?: ""
            repoScope.launch {
                try {
                    repo.deleteEntry(profileId, site, norm)
                } catch (_: Throwable) { }
            }
        }

        @JvmStatic
        fun clearProfileAsync(profileId: String) {
            val repo = safeRepo() ?: return
            repoScope.launch {
                try {
                    repo.clearProfile(profileId)
                } catch (_: Throwable) { }
            }
        }
    }
}
