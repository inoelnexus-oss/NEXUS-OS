package me.champdev.weblock

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoomWatchHistoryTest {

    private lateinit var db: WatchHistoryDatabase
    private lateinit var dao: WatchHistoryDao

    @Before
    fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        if (App.app == null && ctx is App) App.app = ctx
        if (App.prefs == null) App.prefs = ctx.getSharedPreferences("fmhyplay", Context.MODE_PRIVATE)
        db = WatchHistoryDatabase.inMemoryForTest(ctx)
        dao = db.watchHistoryDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun roomWatchHistory_tracksContinueWatching_excludesCompleted_andIsolatesProfiles() = runBlocking {
        val p1 = "profile_alpha"
        val p2 = "profile_beta"

        val inProgress = WatchHistoryEntity(
            profileId = p1,
            site = "cinemahd",
            normalizedTitle = "interstellar",
            title = "Interstellar",
            url = "https://example.com/interstellar",
            posMs = 45 * 60_000L,
            durMs = 169 * 60_000L,
            posEpisode = "Interstellar",
            posAt = 2000L,
            updatedAt = 2000L,
            mediaType = "movie",
            imdbId = "tt0816692",
            completed = false
        )
        val completed = WatchHistoryEntity(
            profileId = p1,
            site = "cinemahd",
            normalizedTitle = "the matrix",
            title = "The Matrix",
            url = "https://example.com/matrix",
            posMs = 128 * 60_000L,
            durMs = 136 * 60_000L,
            posEpisode = "The Matrix",
            posAt = 3000L,
            updatedAt = 3000L,
            mediaType = "movie",
            imdbId = "tt0133093",
            completed = true
        )
        val otherProfile = WatchHistoryEntity(
            profileId = p2,
            site = "aniwatch",
            normalizedTitle = "frieren",
            title = "Frieren",
            url = "https://example.com/frieren",
            posMs = 300_000L,
            durMs = 1440_000L,
            posEpisode = "Ep 04",
            posAt = 4000L,
            updatedAt = 4000L,
            mediaType = "series",
            completed = false
        )

        dao.upsertAll(listOf(inProgress, completed, otherProfile))

        val allP1 = dao.observeHistory(p1).first()
        assertEquals(2, allP1.size)

        val cwP1 = dao.observeContinueWatching(p1).first()
        assertEquals(1, cwP1.size)
        assertEquals("Interstellar", cwP1[0].title)
        assertFalse(cwP1[0].completed)

        dao.updatePlaybackPosition(
            profileId = p1,
            site = "cinemahd",
            normalizedTitle = "interstellar",
            posMs = 160 * 60_000L,
            durMs = 169 * 60_000L,
            posEpisode = "Interstellar",
            posAt = 5000L,
            completed = true
        )
        assertTrue(dao.observeContinueWatching(p1).first().isEmpty())

        val resumeBeta = dao.findBestResume(p2, "frieren", "Ep 04")
        assertNotNull(resumeBeta)
        assertEquals(300_000L, resumeBeta!!.posMs)

        dao.clearProfile(p1)
        assertEquals(0, dao.countForProfile(p1))
        assertEquals(1, dao.countForProfile(p2))
    }
}
