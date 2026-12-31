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

    // --- 4. NodeExtractors ---

    @Test
    fun jkPlayerExtractor_decodesAtobHlsAndFallsBackToRawM3u8() {
        val hls = "https://cdn.jk.test/stream/master.m3u8?sig=abc"
        val b64 = Base64.getEncoder().encodeToString(hls.toByteArray(StandardCharsets.UTF_8))
        val htmlAtob = """<script>var url = atob('$b64'); player.load(url);</script>"""
        val ext = JKPlayerExtractor()
        val resAtob = ext.parseHtml(htmlAtob, "https://jkanime.net/jkplayer/um?e=1", "https://jkanime.net/test/1/")
        assertEquals(1, resAtob.size)
        assertEquals(hls, resAtob[0].source)
        assertEquals("https://jkanime.net", resAtob[0].headers["Origin"])
        assertEquals("https://jkanime.net/test/1/", resAtob[0].headers["Referer"])

        val htmlRaw = """<script>const src = "https://cdn.jk.test/fallback/index.m3u8";</script>"""
        val resRaw = ext.parseHtml(htmlRaw, "https://jkanime.net/jkplayer/um?e=2")
        assertEquals(1, resRaw.size)
        assertEquals("https://cdn.jk.test/fallback/index.m3u8", resRaw[0].source)

        // URL-safe Base64 without padding (contains '-' / '_', no trailing '=')
        val urlSafeHls = "https://cdn.jk.test/path/master.m3u8?a=~~b&c=>d"
        val urlSafeB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(urlSafeHls.toByteArray(StandardCharsets.UTF_8))
        val htmlUrlSafe = """<script>const s = atob( ` $urlSafeB64 ` );</script>"""
        val resUrlSafe = ext.parseHtml(htmlUrlSafe, "https://mirror.jk.test/jkplayer/v2?id=9", "")
        assertEquals(1, resUrlSafe.size)
        assertEquals(urlSafeHls, resUrlSafe[0].source)
        assertEquals("application/x-mpegURL", resUrlSafe[0].mimeType)
        assertEquals("https://mirror.jk.test", resUrlSafe[0].headers["Origin"])
        assertEquals("https://mirror.jk.test/", resUrlSafe[0].headers["Referer"])

        // Protocol-relative <video><source src="//..."> attribute fallback + MP4 mimeType detection
        val htmlVideoTag = """<html><body><video><source src="//media.jk.test/clip/ep1.mp4?t=1" /></video></body></html>"""
        val resVideoTag = ext.parseHtml(htmlVideoTag, "https://jkanime.net/jkplayer/um?e=3")
        assertEquals(1, resVideoTag.size)
        assertEquals("https://media.jk.test/clip/ep1.mp4?t=1", resVideoTag[0].source)
        assertEquals("video/mp4", resVideoTag[0].mimeType)

        // loadSource(...) tolerant regex
        val htmlLoadSource = """<script>hls.loadSource( "https://edge.jk.test/hls/v.m3u8" );</script>"""
        val resLoad = ext.parseHtml(htmlLoadSource, "https://jkanime.net/jkplayer/um?e=4")
        assertEquals(1, resLoad.size)
        assertEquals("https://edge.jk.test/hls/v.m3u8", resLoad[0].source)

        // Descriptive IllegalStateException when no valid source is present
        var threw = false
        try {
            ext.resolveSource("<html><body>No video here</body></html>", "https://jkanime.net/jkplayer/empty")
        } catch (e: IllegalStateException) {
            threw = e.message.orEmpty().contains("https://jkanime.net/jkplayer/empty")
        }
        assertTrue("Expected descriptive IllegalStateException containing URL", threw)
    }

    @Test
    fun okRuExtractor_parsesDataOptionsJson() {
        val meta = """{"hlsManifestUrl":"https://ok.test/master.m3u8","videos":[{"name":"hd","url":"https://ok.test/720.mp4"}]}"""
        val options = """{"flashvars":{"metadata":"${meta.replace("\"", "\\\"")}"}}"""
            .replace("\"", "&quot;")
        val html = """<div data-options="$options"></div>"""
        val vids = OkRuExtractor().parseEmbedHtml(html)
        assertEquals(2, vids.size)
        assertEquals("https://ok.test/master.m3u8", vids[0].source)
        assertEquals("https://ok.test/720.mp4", vids[1].source)
    }

    @Test
    fun streamtapeAndGenericExtractors_parseExpectedLinks() {
        val stHtml = """document.getElementById('robotlink').innerHTML = '//streamtape.com/get_video?id=1' + ('xcd&token=abc').substring(3);"""
        val stVids = StreamtapeExtractor().parseHtml(stHtml)
        assertEquals(1, stVids.size)
        assertEquals("https://streamtape.com/get_video?id=1&token=abc", stVids[0].source)

        val gen = GenericHlsExtractor.extractFromText("""sources: [{ file: "https://host.test/v/playlist.m3u8" }]""", "https://host.test/", "Test")
        assertEquals(1, gen.size)
        assertEquals("https://host.test/v/playlist.m3u8", gen[0].source)

        // New StreamFlix-style extractors
        val mp4Html = """player.src({ type: "video/mp4", src: "https://www1.mp4upload.com/d/abc/video.mp4" });"""
        assertEquals("https://www1.mp4upload.com/d/abc/video.mp4", Mp4UploadExtractor().parseHtml(mp4Html)[0].source)

        val mdHtml = """MDCore.wurl="//s-delivery.mxcontent.net/v/test.mp4?s=1";"""
        assertEquals("https://s-delivery.mxcontent.net/v/test.mp4?s=1", MixDropExtractor().parseHtml(mdHtml)[0].source)

        val uqHtml = """sources: ["https://m1.uqload.cx/v/sample.mp4"]"""
        assertEquals("https://m1.uqload.cx/v/sample.mp4", UqloadExtractor().parseHtml(uqHtml)[0].source)

        val yuHtml = """file: 'https://vidcache.yourupload.com/play.mp4'"""
        assertEquals("https://vidcache.yourupload.com/play.mp4", YourUploadExtractor().parseHtml(yuHtml)[0].source)

        assertTrue(NodeExtractors.all().size >= 14)
    }

    // --- 5. NodeProviders HTML parsing ---

    @Test
    fun nodeProviders_parseAnikotoJkAnimeAndAnimeFlvHtml() {
        val anikotoHtml = """
            <div class="flw-item">
              <a href="/watch/solo-leveling-123" title="Solo Leveling">
                <img data-src="https://img.test/solo.jpg" alt="Solo Leveling" />
              </a>
            </div>
        """.trimIndent()
        val cards = AnikotoProvider.parseCards(anikotoHtml, "anikoto", "Anikoto", "https://anikototv.to")
        assertEquals(1, cards.size)
        assertEquals("Solo Leveling", cards[0].title)
        assertEquals("https://anikototv.to/watch/solo-leveling-123", cards[0].url)

        // Composite ID separator "|||" safely handles URLs containing single '|'
        val refWithPipe = "https://anikototv.to/watch/show?a=1|2"
        val composite = AnikotoProvider.buildCompositeId("tok99", refWithPipe)
        val (tok, ref) = AnikotoProvider.splitCompositeId(composite)
        assertEquals("tok99", tok)
        assertEquals(refWithPipe, ref)

        // Word-boundary regex \b(Movie|Film)\b avoids false matches like "Moviemaker"
        assertTrue(AnikotoProvider.isMovieMetadata("2025 · Movie · 120 min"))
        assertTrue(AnikotoProvider.isMovieMetadata("Short Film HD"))
        assertFalse(AnikotoProvider.isMovieMetadata("Moviemaker Chronicles Ep 12"))

        // Diacritic-insensitive search matching
        assertTrue(AnikotoProvider.matchesSearchQuery("Shingeki no Kyojin: Acción", "accion shingeki"))
        assertFalse(AnikotoProvider.matchesSearchQuery("Solo Leveling", "naruto"))

        // People pages throw UnsupportedOperationException
        var unsupported = false
        try {
            AnikotoProvider().getPeople("123")
        } catch (_: UnsupportedOperationException) {
            unsupported = true
        }
        assertTrue(unsupported)

        val jkServersHtml = """<script>video[0] = '<iframe src="https://jkanime.net/jkplayer/um?e=xyz"></iframe>';</script>"""
        val jkServers = JkAnimeNodeProvider().parseServers(jkServersHtml, "https://jkanime.net/naruto/1/")
        assertEquals(1, jkServers.size)
        assertEquals("https://jkanime.net/jkplayer/um?e=xyz", jkServers[0].src)

        val flvHtml = """<script>var videos = {"SUB":[{"title":"StreamWish","code":"https://streamwish.to/e/abc123"}]};</script>"""
        val flvServers = AnimeFlvNodeProvider().parseServers(flvHtml, "https://www3.animeflv.net/ver/naruto-1")
        assertEquals(1, flvServers.size)
        assertEquals("StreamWish", flvServers[0].name)
        assertEquals("https://streamwish.to/e/abc123", flvServers[0].src)

        val tioHtml = """<script>var videos = [["Mega","https://mega.nz/embed/abc"],["YourUpload","https://www.yourupload.com/embed/xyz"]];</script>"""
        val tioServers = TioAnimeNodeProvider().parseServers(tioHtml, "https://tioanime.com/ver/test-1")
        assertEquals(2, tioServers.size)
        assertEquals("Mega", tioServers[0].name)

        // AJAX servers use "|||" composite ID and deduplicate duplicates
        val ajaxHtml = """<div class="type" data-type="sub"><ul><li data-link-id="987">Vidplay</li><li data-link-id="987">Vidplay</li></ul></div>"""
        val ajaxServers = AnikotoProvider().parseAjaxServers(ajaxHtml, "https://anikototv.to/watch/test")
        assertEquals(1, ajaxServers.size)
        assertEquals("Vidplay", ajaxServers[0].name)
        assertEquals("SUB", ajaxServers[0].lang)
        assertEquals("anikoto_link:987|||https://anikototv.to/watch/test", ajaxServers[0].src)

        // safeWebUrl never leaks internal composite tokens into WebActivity
        assertEquals(
            "https://anikototv.to/watch/test",
            NodeProviders.safeWebUrl(ajaxServers[0], "https://anikototv.to/fallback")
        )
        assertEquals(
            "https://anikototv.to/fallback",
            NodeProviders.safeWebUrl(NodeServer("X", "anikoto_link:1", "SUB", ""), "https://anikototv.to/fallback")
        )

        // Modern VOE payload decode round-trip: JSON -> Base64 -> reverse -> shift(+3) -> Base64 -> insert junk -> ROT13
        val voeJson = """{"source":"https://cdn.voe.test/master.m3u8?k=1","direct_access_url":"https://cdn.voe.test/v.mp4"}"""
        val voeB64a = Base64.getEncoder().encodeToString(voeJson.toByteArray(StandardCharsets.UTF_8))
        val voeRev = voeB64a.reversed()
        val voeShifted = buildString(voeRev.length) { for (c in voeRev) append((c.code + 3).toChar()) }
        val voeB64b = Base64.getEncoder().encodeToString(voeShifted.toByteArray(StandardCharsets.UTF_8))
        val voeWithJunk = voeB64b.take(8) + "@$" + voeB64b.drop(8)
        val voeEncoded = VoeExtractor.rot13(voeWithJunk)
        val voeHtml = """<script type="application/json">["$voeEncoded"]</script>"""
        val voeRes = VoeExtractor().parseHtml(voeHtml, "https://voe.sx/e/abc123")
        assertEquals(2, voeRes.size)
        assertEquals("https://cdn.voe.test/master.m3u8?k=1", voeRes[0].source)
        assertEquals("application/x-mpegURL", voeRes[0].mimeType)
        assertTrue(VoeExtractor.isDecoyUrl("https://cdn.test/big_buck_bunny_720p.mp4"))
        assertFalse(VoeExtractor.isDecoyUrl("https://cdn.voe.test/master.m3u8"))

        // streamAll respects immediate cancellation without hanging
        val cancelNow = java.util.concurrent.atomic.AtomicBoolean(true)
        val batchCount = java.util.concurrent.atomic.AtomicInteger(0)
        NodeProviders.streamAll("home", "", "all", 4, cancelNow, object : NodeStreamCallback {
            override fun onBatch(providerName: String, items: List<NodeMediaItem>, completed: Int, total: Int) {
                batchCount.incrementAndGet()
            }
            override fun onComplete(totalItems: Int, completed: Int, total: Int) { }
        })
        assertEquals(0, batchCount.get())

        assertTrue(NodeProviders.all().size >= 7)
    }

    // --- 6. NewPipe PR #13883 / #13922 audio track selection & queue persistence ---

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
}
