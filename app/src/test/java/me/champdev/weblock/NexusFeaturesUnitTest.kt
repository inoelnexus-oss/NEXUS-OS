package me.champdev.weblock

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NexusFeaturesUnitTest {

    @Test
    fun usernameNormalizationAndValidation() {
        assertEquals("inoel_nexus", NhostVipManager.normalizeAndValidateUsername("  @Inoel_Nexus ").getOrThrow())
        assertEquals("", NhostVipManager.normalizeAndValidateUsername("   ").getOrThrow())
        assertTrue(NhostVipManager.normalizeAndValidateUsername("ab").isFailure)
        assertTrue(NhostVipManager.normalizeAndValidateUsername("has space").isFailure)
        assertTrue(NhostVipManager.normalizeAndValidateUsername("a".repeat(21)).isFailure)
        assertTrue(NhostVipManager.normalizeAndValidateUsername("bad-char!").isFailure)
    }

    @Test
    fun ageAndAvatarValidation() {
        assertNull(NhostVipManager.parseAndValidateAge("").getOrThrow())
        assertEquals(24, NhostVipManager.parseAndValidateAge("24").getOrThrow())
        assertTrue(NhostVipManager.parseAndValidateAge("0").isFailure)
        assertTrue(NhostVipManager.parseAndValidateAge("121").isFailure)
        assertTrue(NhostVipManager.parseAndValidateAge("abc").isFailure)

        assertEquals("", NhostVipManager.validateAvatarUrl(" ").getOrThrow())
        assertEquals("https://example.com/a.jpg", NhostVipManager.validateAvatarUrl("https://example.com/a.jpg").getOrThrow())
        assertTrue(NhostVipManager.validateAvatarUrl("ftp://example.com/a.jpg").isFailure)
        assertTrue(NhostVipManager.validateAvatarUrl("javascript:alert(1)").isFailure)
    }

    @Test
    fun duplicateUsernameErrorMappedClearly() {
        assertEquals(
            "Ese @usuario ya está en uso, elige otro",
            NhostVipManager.mapProfileUpdateError("Uniqueness violation. duplicate key value violates unique constraint \"public_profile_username_key\"")
        )
        assertEquals(
            "Ese @usuario ya está en uso, elige otro",
            NhostVipManager.mapProfileUpdateError("ERROR 23505 on username")
        )
        assertEquals(
            "Error de red",
            NhostVipManager.mapProfileUpdateError("Error de red")
        )
    }

    @Test
    fun profileUpdateMutationStrictlyAllowlistsColumns() {
        val raw = NhostVipManager.buildProfileUpdatePayload(
            userId = "00000000-0000-0000-0000-000000000001",
            username = "inoel_nexus",
            displayName = "Inoel Nexus",
            nickname = "Inoel",
            age = 22,
            description = "Hola mundo",
            avatarUrl = "https://example.com/avatar.png",
            preferredLanguage = "es"
        )
        val root = JSONObject(raw)
        val query = root.getString("query")
        assertTrue(query.contains("update_public_profile"))
        assertFalse(query.contains("insert_public_profile"))
        assertFalse(query.contains("delete_public_profile"))

        val setObj = root.getJSONObject("variables").getJSONObject("set")
        val allowed = setOf("username", "display_name", "nickname", "age", "description", "avatar_url", "preferred_language")
        val actual = setObj.keys().asSequence().toSet()
        assertEquals(allowed, actual)
        assertFalse(setObj.has("esVIP"))
        assertFalse(setObj.has("tx_hash"))
        assertFalse(setObj.has("user_id"))
        assertFalse(setObj.has("id"))
    }

    @Test
    fun localWatchPartySyncAndPathConfinement() {
        val jsonStr = LocalWatchPartyManager.encodeSyncJson(
            action = "seek",
            posMs = 45000L,
            playing = true,
            rate = 1.25f,
            hostTs = 123456L,
            title = "Demo",
            sender = "Inoel"
        )
        val parsed = LocalWatchPartyManager.parseSyncJson(JSONObject(jsonStr))
        assertNotNull(parsed)
        assertEquals("seek", parsed!!.action)
        assertEquals(45000L, parsed.posMs)
        assertTrue(parsed.playing)
        assertEquals("Demo", parsed.title)

        val txtObj = JSONObject(LocalWatchPartyManager.encodeTextJson("id1", "Inoel", "Hola 🔥", 999L))
        assertEquals("MSG_TEXT", txtObj.getString("t"))
        assertEquals("Hola 🔥", txtObj.getString("text"))

        assertEquals("jpg", LocalWatchPartyManager.sanitizeExt("JPG"))
        assertEquals("m4a", LocalWatchPartyManager.sanitizeExt("m4a"))
        assertEquals("bin", LocalWatchPartyManager.sanitizeExt("../../exe"))

        val tmpDir: File = Files.createTempDirectory("party_test").toFile()
        try {
            val f = LocalWatchPartyManager.safeMediaFile(tmpDir, "../../escape", "jpg")
            assertTrue(f.canonicalPath.startsWith(tmpDir.canonicalPath + File.separator))
            assertTrue(f.name.endsWith(".jpg"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test
    fun downloadsCategorizationAndNewestFirstSorting() {
        val sub = Downloads.Item().apply {
            name = "movie_es_subs"
            ext = "srt"
            created = 100L
        }
        assertEquals(Downloads.CAT_SUBTITLES, Downloads.classifyCategory(sub))

        val yt = Downloads.Item().apply {
            name = "Vlog YouTube"
            url = "https://rr3---sn-test.googlevideo.com/videoplayback"
            ext = "mp4"
            created = 200L
        }
        assertEquals(Downloads.CAT_YOUTUBE, Downloads.classifyCategory(yt))

        val manga = Downloads.Item().apply {
            name = "One Piece Cap 1000"
            ext = "cbz"
            created = 300L
        }
        assertEquals(Downloads.CAT_MANGA, Downloads.classifyCategory(manga))

        val mediaOld = Downloads.Item().apply {
            name = "Anime Ep 1"
            ext = "mkv"
            created = 1000L
        }
        val mediaNew = Downloads.Item().apply {
            name = "Anime Ep 2"
            ext = "mkv"
            created = 5000L
        }
        assertEquals(Downloads.CAT_MEDIA, Downloads.classifyCategory(mediaOld))

        val sorted = Downloads.sortNewestFirst(listOf(mediaOld, mediaNew))
        assertEquals("Anime Ep 2", sorted[0].name)
        assertEquals("Anime Ep 1", sorted[1].name)
    }

    @Test
    fun externalPlayersCatalogRareCodecsAndPeriodicReminder() {
        val pkgs = ExternalPlayers.CATALOG.map { it.packageName }
        assertTrue(pkgs.contains("org.videolan.vlc"))
        assertTrue(pkgs.contains("dev.anilbeesetti.nextplayer"))
        assertTrue(pkgs.contains("is.xyz.mpv"))
        assertTrue(pkgs.contains("com.mxtech.videoplayer.ad"))
        assertTrue(pkgs.contains("org.courville.nova"))
        assertEquals(5, ExternalPlayers.CATALOG.size)

        // Rare codecs and extensions
        assertTrue(ExternalPlayers.isRareCodecOrExtension("file:///storage/emulated/0/Movies/old.avi"))
        assertTrue(ExternalPlayers.isRareCodecOrExtension("https://cdn.example.com/clip.wmv?token=1"))
        assertTrue(ExternalPlayers.isRareCodecOrExtension("video.rmvb#t=10"))
        assertTrue(ExternalPlayers.isRareCodecOrExtension("movie.2026.DTS.mkv"))
        assertTrue(ExternalPlayers.isRareCodecOrExtension("anime_hi10p.mp4"))
        assertFalse(ExternalPlayers.isRareCodecOrExtension("https://cdn.example.com/video.mp4"))
        assertFalse(ExternalPlayers.isRareCodecOrExtension("file:///storage/emulated/0/Movies/ep1.webm"))
        assertFalse(ExternalPlayers.isRareCodecOrExtension(""))

        // Periodic 7-day reminder + never_remind flag
        val ctx = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        ctx.getSharedPreferences(ExternalPlayers.PREFS, android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val t0 = 1_700_000_000_000L
        assertTrue(ExternalPlayers.shouldShowPeriodicReminder(ctx, t0))
        ExternalPlayers.markPromptShown(ctx, t0)
        assertFalse(ExternalPlayers.shouldShowPeriodicReminder(ctx, t0 + 1000L))
        assertFalse(ExternalPlayers.shouldShowPeriodicReminder(ctx, t0 + ExternalPlayers.REMINDER_INTERVAL_MS - 1L))
        assertTrue(ExternalPlayers.shouldShowPeriodicReminder(ctx, t0 + ExternalPlayers.REMINDER_INTERVAL_MS))
        ExternalPlayers.setNeverRemind(ctx, true)
        assertFalse(ExternalPlayers.shouldShowPeriodicReminder(ctx, t0 + ExternalPlayers.REMINDER_INTERVAL_MS * 10L))
    }
}
