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

        val jkServersHtml = """<script>video[0] = '<iframe src="https://jkanime.net/jkplayer/um?e=xyz"></iframe>';</script>"""
        val jkServers = JkAnimeNodeProvider().parseServers(jkServersHtml, "https://jkanime.net/naruto/1/")
        assertEquals(1, jkServers.size)
        assertEquals("https://jkanime.net/jkplayer/um?e=xyz", jkServers[0].src)

        val flvHtml = """<script>var videos = {"SUB":[{"title":"StreamWish","code":"https://streamwish.to/e/abc123"}]};</script>"""
        val flvServers = AnimeFlvNodeProvider().parseServers(flvHtml, "https://www3.animeflv.net/ver/naruto-1")
        assertEquals(1, flvServers.size)
        assertEquals("StreamWish", flvServers[0].name)
        assertEquals("https://streamwish.to/e/abc123", flvServers[0].src)
    }
}
