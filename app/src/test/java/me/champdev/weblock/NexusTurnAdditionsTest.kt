package me.champdev.weblock

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.charset.StandardCharsets
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
class NexusTurnAdditionsTest {

    // --- 1. DNS VPN packet helpers ---

    private fun buildIpv4UdpDnsQuery(domain: String, txId: Int = 0x1234, qType: Int = 1): ByteArray {
        val qBytes = java.io.ByteArrayOutputStream()
        // DNS header (12 bytes)
        qBytes.write((txId ushr 8) and 0xFF)
        qBytes.write(txId and 0xFF)
        qBytes.write(0x01); qBytes.write(0x00) // RD=1
        qBytes.write(0x00); qBytes.write(0x01) // QDCOUNT=1
        qBytes.write(byteArrayOf(0, 0, 0, 0, 0, 0))
        for (label in domain.split(".")) {
            val b = label.toByteArray(StandardCharsets.US_ASCII)
            qBytes.write(b.size)
            qBytes.write(b)
        }
        qBytes.write(0x00)
        qBytes.write((qType ushr 8) and 0xFF); qBytes.write(qType and 0xFF)
        qBytes.write(0x00); qBytes.write(0x01) // IN
        val dns = qBytes.toByteArray()

        val totalLen = 20 + 8 + dns.size
        val pkt = ByteArray(totalLen)
        pkt[0] = 0x45.toByte() // IPv4, IHL=5
        pkt[2] = ((totalLen ushr 8) and 0xFF).toByte()
        pkt[3] = (totalLen and 0xFF).toByte()
        pkt[8] = 64
        pkt[9] = 17 // UDP
        // Src 10.88.0.2
        pkt[12] = 10; pkt[13] = 88; pkt[14] = 0; pkt[15] = 2
        // Dst 10.88.0.1
        pkt[16] = 10; pkt[17] = 88; pkt[18] = 0; pkt[19] = 1
        // UDP header
        pkt[20] = 0xC0.toByte(); pkt[21] = 0x01 // src port
        pkt[22] = 0x00; pkt[23] = 53 // dst port 53
        val udpLen = 8 + dns.size
        pkt[24] = ((udpLen ushr 8) and 0xFF).toByte()
        pkt[25] = (udpLen and 0xFF).toByte()
        System.arraycopy(dns, 0, pkt, 28, dns.size)
        return pkt
    }

    @Test
    fun dnsVpn_parsesQueries_validatesResponses_clonesTxId_andWrapsReply() {
        val pkt = buildIpv4UdpDnsQuery("ads.example.com", txId = 0x4321, qType = 28)
        assertTrue(NexusDnsVpnService.isIpv4UdpDnsPacket(pkt, pkt.size))
        val dns = NexusDnsVpnService.extractUdpDnsPayload(pkt, pkt.size)
        assertNotNull(dns)
        assertEquals("ads.example.com", NexusDnsVpnService.extractQName(dns))
        assertEquals(28, NexusDnsVpnService.extractQType(dns))

        val blocked = NexusDnsVpnService.buildBlockedDnsResponse(dns)
        assertNotNull(blocked)
        assertTrue(NexusDnsVpnService.isValidDnsResponse(blocked, dns))

        val otherQuery = buildIpv4UdpDnsQuery("ads.example.com", txId = 0xBEEF, qType = 28)
        val otherDns = NexusDnsVpnService.extractUdpDnsPayload(otherQuery, otherQuery.size)
        val cloned = NexusDnsVpnService.cloneWithTxId(blocked, otherDns)
        assertEquals(0xBE, cloned[0].toInt() and 0xFF)
        assertEquals(0xEF, cloned[1].toInt() and 0xFF)

        val reply = NexusDnsVpnService.wrapIpv4UdpReply(otherQuery, 20, cloned)
        assertNotNull(reply)
        assertEquals(10, reply[16].toInt() and 0xFF)
        assertEquals(2, reply[19].toInt() and 0xFF)
        assertEquals(53, ((reply[20].toInt() and 0xFF) shl 8) or (reply[21].toInt() and 0xFF))
        assertArrayEquals(cloned, reply.copyOfRange(28, reply.size))

        // Invalid packet check
        assertFalse(NexusDnsVpnService.isIpv4UdpDnsPacket(ByteArray(10), 10))
        assertFalse(NexusDnsVpnService.isValidDnsResponse(dns, dns)) // QR=0 query
    }

    // --- 2. YouTube RYD dislikes parser ---

    @Test
    fun youTubeRyd_parsesJsonAndFormatsCounts() {
        val json = """{"id":"abc123","likes":12450,"dislikes":842,"rating":4.7}"""
        val votes = YouTubeEngine.parseRydVotesJson(json)
        assertNotNull(votes)
        assertEquals(12450L, votes.likes)
        assertEquals(842L, votes.dislikes)
        assertEquals("842", YouTubeEngine.formatCompactCount(842L))
        val compact12k = YouTubeEngine.formatCompactCount(12450L)
        assertTrue("Expected 12.4K or 12.5K, got $compact12k", compact12k == "12.4K" || compact12k == "12.5K")
        assertEquals("1.2M", YouTubeEngine.formatCompactCount(1_200_000L))
        assertTrue(YouTubeEngine.formatExactCount(12450L).contains("12"))
    }

    // --- 3. WebActivity auto-search empty results & captcha detection ---

    @Test
    fun webActivity_detectsEmptyResultsAndBotChallenges() {
        assertTrue(WebActivity.isEmptySearchResultsPage("No se encontraron resultados para tu búsqueda.", "https://site.test/search?q=xyz"))
        assertTrue(WebActivity.isEmptySearchResultsPage("Sorry, nothing found matching your query.", "https://site.test/buscar?q=xyz"))
        assertFalse(WebActivity.isEmptySearchResultsPage("Película encontrada: Dune (2021) Ver online HD", "https://site.test/search?q=dune"))

        assertTrue(WebActivity.isBotChallengePage("Just a moment", "Comprobando tu navegador antes de acceder", "https://site.test"))
        assertTrue(WebActivity.isBotChallengePage("Security check", "Are you human? px-captcha", "https://site.test"))
        assertFalse(WebActivity.isBotChallengePage("Inicio", "Bienvenido al catálogo de anime", "https://site.test"))
    }

    // --- 4. NewPipe PR #13883 / #13922 audio track selection & queue persistence ---

    @Test
    fun youTubeAudio_selectsSpanishOriginal_excludesDubbedAndDescriptive_andPersistsAcrossPauseResume() {
        val ptDub = YouTubeEngine.AudioTrackOption().apply {
            trackId = "pt-BR.3"
            langCode = "pt-BR"
            label = "Portugués (Auto-doblaje YouTube)"
            url = "https://googlevideo.test/pt_dub"
            ext = "m4a"
            bitrateBps = 192_000
            isOriginal = false
            isDubbed = true
            trackType = YouTubeEngine.TRACK_TYPE_DUBBED
        }
        val esDesc = YouTubeEngine.AudioTrackOption().apply {
            trackId = "es.2"
            langCode = "es"
            label = "Español (Descriptivo)"
            url = "https://googlevideo.test/es_desc"
            ext = "m4a"
            bitrateBps = 160_000
            isOriginal = false
            isDescriptive = true
            trackType = YouTubeEngine.TRACK_TYPE_DESCRIPTIVE
        }
        val esOrig = YouTubeEngine.AudioTrackOption().apply {
            trackId = "es.4"
            langCode = "es"
            label = "Español (Original)"
            url = "https://googlevideo.test/es_orig"
            ext = "m4a"
            bitrateBps = 128_000
            isOriginal = true
            isDubbed = false
            trackType = YouTubeEngine.TRACK_TYPE_ORIGINAL
        }
        // Put Portuguese auto-dub at index 0 to prove we never blindly pick list.get(0)
        val tracks = listOf(ptDub, esDesc, esOrig)

        val picked = YouTubeEngine.selectAudioTrackForDownload(
            tracks, "es", "es.4", YouTubeEngine.TRACK_TYPE_ORIGINAL, "m4a"
        )
        assertNotNull(picked)
        assertEquals("es.4", picked!!.trackId)
        assertEquals("https://googlevideo.test/es_orig", picked.url)
        assertEquals(YouTubeEngine.TRACK_TYPE_ORIGINAL, picked.trackType)

        // When ORIGINAL is requested without explicit locale, dubbed and descriptive must be excluded
        val onlyBad = listOf(ptDub, esDesc)
        assertEquals(
            null,
            YouTubeEngine.selectAudioTrackForDownload(onlyBad, "", "", YouTubeEngine.TRACK_TYPE_ORIGINAL, "m4a")
        )

        // Even with preferred track selection, ORIGINAL beats DUBBED regardless of bitrate
        val pref = YouTubeEngine.pickPreferredAudioTrack(tracks, "m4a")
        assertNotNull(pref)
        assertEquals("es.4", pref!!.trackId)

        // Queue persistence across pause/resume (save + reload simulation via Downloads JSON)
        val item = Downloads.Item().apply {
            id = "test_yt_audio_1"
            name = "Video Prueba"
            url = "https://googlevideo.test/video_1080"
            audioUrl = picked.url
            kind = "av"
            ext = "mp4"
            status = "running"
        }
        Downloads.applyYouTubeAudioMeta(item, "dQw4w9WgXcQ", picked.trackId, picked.langCode, picked.trackType, picked.label)
        Downloads.pause(item)
        assertEquals("es.4", item.audioTrackId)
        assertEquals("es", item.audioTrackLocale)
        assertEquals(YouTubeEngine.TRACK_TYPE_ORIGINAL, item.audioTrackType)
        assertEquals("dQw4w9WgXcQ", item.ytVideoId)

        // Save to SharedPreferences and verify JSON retains all 5 fields
        Downloads.items.add(0, item)
        Downloads.save()
        val raw = App.prefs.getString("downloads", "[]")!!
        assertTrue(raw.contains("\"audioTrackId\":\"es.4\""))
        assertTrue(raw.contains("\"audioTrackLocale\":\"es\""))
        assertTrue(raw.contains("\"audioTrackType\":\"ORIGINAL\""))
        assertTrue(raw.contains("\"ytVideoId\":\"dQw4w9WgXcQ\""))

        // Resume keeps the exact persisted audio track without drifting to Portuguese auto-dub
        Downloads.resume(item)
        assertEquals("es.4", item.audioTrackId)
        assertEquals("es", item.audioTrackLocale)
        assertEquals(YouTubeEngine.TRACK_TYPE_ORIGINAL, item.audioTrackType)
        assertEquals("https://googlevideo.test/es_orig", item.audioUrl)
        Downloads.items.remove(item)
        Downloads.save()
    }

    @Test
    fun newPipeAudioStream_filtersByAudioTrackTypeOriginal_andExcludesAutoDubs() {
        val ptDub = org.schabi.newpipe.extractor.stream.AudioStream.Builder()
            .setId("251-pt")
            .setContent("https://googlevideo.test/np_pt", true)
            .setMediaFormat(org.schabi.newpipe.extractor.MediaFormat.WEBMA_OPUS)
            .setAverageBitrate(160)
            .setAudioTrackId("pt-BR.3")
            .setAudioLocale(java.util.Locale("pt", "BR"))
            .setAudioTrackType(org.schabi.newpipe.extractor.stream.AudioTrackType.DUBBED)
            .build()
        val esDesc = org.schabi.newpipe.extractor.stream.AudioStream.Builder()
            .setId("140-es-desc")
            .setContent("https://googlevideo.test/np_es_desc", true)
            .setMediaFormat(org.schabi.newpipe.extractor.MediaFormat.M4A)
            .setAverageBitrate(144)
            .setAudioTrackId("es.2")
            .setAudioLocale(java.util.Locale("es"))
            .setAudioTrackType(org.schabi.newpipe.extractor.stream.AudioTrackType.DESCRIPTIVE)
            .build()
        val esOrig = org.schabi.newpipe.extractor.stream.AudioStream.Builder()
            .setId("140-es-orig")
            .setContent("https://googlevideo.test/np_es_orig", true)
            .setMediaFormat(org.schabi.newpipe.extractor.MediaFormat.M4A)
            .setAverageBitrate(128)
            .setAudioTrackId("es.4")
            .setAudioLocale(java.util.Locale("es"))
            .setAudioTrackType(org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL)
            .build()

        val selected = YouTubeEngine.selectNewPipeAudioStream(listOf(ptDub, esDesc, esOrig), "es", "es.4", true)
        assertNotNull(selected)
        assertEquals("es.4", selected!!.audioTrackId)
        assertEquals("https://googlevideo.test/np_es_orig", selected.content)
        assertEquals(org.schabi.newpipe.extractor.stream.AudioTrackType.ORIGINAL, selected.audioTrackType)

        // When requireOriginal is true and only DUBBED/DESCRIPTIVE exist, return null instead of auto-dub
        assertEquals(null, YouTubeEngine.selectNewPipeAudioStream(listOf(ptDub, esDesc), "es", "", true))
    }

    // --- 7. Anime & Dorama custom IDs, parsers, and Addon prefix matching ---

    @Test
    fun stremioAddons_parsesCustomIds_normalizesPrefixes_andBuildsVideoIds() {
        val kitsu = StremioAddons.parseCustomId("kitsu:12345:4")
        assertEquals("kitsu", kitsu.scheme)
        assertEquals("12345", kitsu.coreId)
        assertEquals(4, kitsu.episode)
        assertTrue(kitsu.isAnimeId())

        val anilist = StremioAddons.parseCustomId("anilist:16498")
        assertEquals("anilist", anilist.scheme)
        assertEquals("16498", anilist.coreId)
        assertTrue(anilist.isAnimeId())

        val mal = StremioAddons.parseCustomId("mal:52991:12")
        assertEquals("mal", mal.scheme)
        assertEquals("52991", mal.coreId)
        assertEquals(12, mal.episode)
        assertTrue(mal.isAnimeId())

        val dorama = StremioAddons.parseCustomId("dorama:doramasyt:goblin:1:3")
        assertEquals("dorama", dorama.scheme)
        assertEquals("doramasyt", dorama.provider)
        assertEquals("goblin", dorama.coreId)
        assertEquals(1, dorama.season)
        assertEquals(3, dorama.episode)
        assertTrue(dorama.isDoramaId())

        val imdb = StremioAddons.parseCustomId("tt0944947:1:2")
        assertEquals("imdb", imdb.scheme)
        assertEquals("tt0944947", imdb.coreId)
        assertEquals(1, imdb.season)
        assertEquals(2, imdb.episode)

        val tMal = Catalog.Title().apply { id = "mal:52991"; type = "anime"; this.anime = true }
        assertEquals("mal:52991:7", StremioAddons.videoIdFor(tMal, 1, 7))
        assertEquals("mal:52991", StremioAddons.videoIdFor(tMal, 0, 0))

        val tMdlNoImdb = Catalog.Title().apply { id = "mdl:1234-vincenzo"; type = "series"; this.dorama = true }
        assertEquals("mdl:1234-vincenzo:1:5", StremioAddons.videoIdFor(tMdlNoImdb, 1, 5))

        val tMdlWithImdb = Catalog.Title().apply { id = "mdl:1234-vincenzo"; altImdb = "tt13433812"; type = "series"; this.dorama = true }
        assertEquals("tt13433812:1:5", StremioAddons.videoIdFor(tMdlWithImdb, 1, 5))

        val tTmdb = Catalog.Title().apply { id = "tmdb:1399"; type = "series" }
        assertEquals("tmdb:1399:2:3", StremioAddons.videoIdFor(tTmdb, 2, 3))

        val tDorama = Catalog.Title().apply { id = "dorama:doramasyt:goblin"; type = "series"; this.dorama = true }
        assertEquals("dorama:doramasyt:goblin:1:2", StremioAddons.videoIdFor(tDorama, 1, 2))

        val addon = StremioAddons.Addon().apply {
            enabled = true
            types.addAll(listOf("series", "anime", "dorama"))
            idPrefixes.addAll(listOf("kitsu:", "mal:", "anilist:", "mdl:", "tt"))
            resources.add(StremioAddons.ResourceRule().apply { name = "stream" })
        }
        assertTrue(addon.supports("stream", "anime", "kitsu:12345:1"))
        assertTrue(addon.supports("stream", "anime", "mal:52991:2"))
        assertTrue(addon.supports("stream", "series", "anilist:16498:3"))
        assertTrue(addon.supports("stream", "dorama", "mdl:1234-vincenzo:1:1"))
        assertTrue(addon.supports("stream", "series", "tt13433812:1:1"))
        assertFalse(addon.supports("stream", "series", "unknown:999:1"))
    }

    @Test
    fun stremioAddons_parsesAnimeDoramaCatalogsAndCustomStreams() {
        val kitsuJson = """{"data":[{"id":"42","attributes":{"canonicalTitle":"Cowboy Bebop","subtype":"tv","startDate":"1998-04-03","averageRating":"87.5","posterImage":{"large":"https://img.test/cb.jpg"}}}]}"""
        val kitsuList = StremioAddons.parseAnimeCatalogJson("kitsu", kitsuJson)
        assertEquals(1, kitsuList.size)
        assertEquals("kitsu:42", kitsuList[0].id)
        assertEquals("Cowboy Bebop", kitsuList[0].name)
        assertEquals("1998", kitsuList[0].year)
        assertTrue(kitsuList[0].anime)

        val anilistJson = """{"data":{"Page":{"media":[{"id":16498,"format":"TV","seasonYear":2013,"averageScore":85,"title":{"english":"Attack on Titan","romaji":"Shingeki no Kyojin"},"coverImage":{"large":"https://img.test/aot.jpg"},"genres":["Action","Drama"]}]}}}"""
        val anilistList = StremioAddons.parseAnimeCatalogJson("anilist", anilistJson)
        assertEquals(1, anilistList.size)
        assertEquals("anilist:16498", anilistList[0].id)
        assertEquals("8.5", anilistList[0].rating)

        val malJson = """{"data":[{"mal_id":52991,"title":"Sousou no Frieren","title_english":"Frieren","type":"TV","year":2023,"score":9.3}]}"""
        val malList = StremioAddons.parseAnimeCatalogJson("mal", malJson)
        assertEquals(1, malList.size)
        assertEquals("mal:52991", malList[0].id)
        assertEquals("Frieren", malList[0].name)

        val mdlJson = """{"results":{"dramas":[{"slug":"38282-moving","title":"Moving","type":"Drama","year":2023,"rating":9.1,"thumb":"https://img.test/moving.jpg"}]}}"""
        val mdlList = StremioAddons.parseDoramaCatalogJson("mdl", mdlJson)
        assertEquals(1, mdlList.size)
        assertEquals("mdl:38282-moving", mdlList[0].id)
        assertTrue(mdlList[0].dorama)
        assertEquals("Moving", mdlList[0].name)

        val customStreamJson = """{"sources":[{"file":"https://cdn.test/ep1.m3u8","quality":"1080p","lang":"es","headers":{"Referer":"https://origin.test"},"subtitles":[{"file":"https://cdn.test/es.vtt","lang":"es"}]}]}"""
        val addon = StremioAddons.Addon().apply { id = "custom-anime"; name = "Custom Anime" }
        val streams = StremioAddons.parseCustomStreamJson(addon, customStreamJson)
        assertEquals(1, streams.size)
        assertEquals("https://cdn.test/ep1.m3u8", streams[0].url)
        assertEquals("https://origin.test", streams[0].headers["Referer"])
        assertEquals(1, streams[0].subtitles.size)
    }

    @Test
    fun youTubeComments_togglesLikeCountsAndTracksDislikeReplyState() {
        assertEquals("5", YouTubeEngine.formatLikesAfterToggle("4", 1))
        assertEquals("1", YouTubeEngine.formatLikesAfterToggle("", 1))
        assertEquals("", YouTubeEngine.formatLikesAfterToggle("1", -1))
        assertEquals("3", YouTubeEngine.formatLikesAfterToggle("4", -1))
        assertEquals("1.2K", YouTubeEngine.formatLikesAfterToggle("1.2K", 1))
        assertEquals("1.2K", YouTubeEngine.formatLikesAfterToggle("1.2K", -1))

        val c = YouTubeEngine.CommentItem()
        assertFalse(c.liked)
        assertFalse(c.disliked)
        assertFalse(c.repliesLoaded)
        assertEquals(0xFFFF7A00.toInt(), LibVlcPlayerActivity.VLC_ORANGE)
    }
}


