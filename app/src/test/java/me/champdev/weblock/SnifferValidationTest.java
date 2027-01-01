package me.champdev.weblock;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Pure JVM unit tests for Sniffer.isValidStream(), manifest selection, DRM/live rejection,
 * and segment filtering for direct headless episode downloads.
 */
public class SnifferValidationTest {

    private static final String HLS_VOD_ENDLIST =
        "#EXTM3U\n" +
        "#EXT-X-VERSION:3\n" +
        "#EXT-X-TARGETDURATION:6\n" +
        "#EXTINF:6.000,\n" +
        "seg0.ts\n" +
        "#EXTINF:6.000,\n" +
        "seg1.ts\n" +
        "#EXT-X-ENDLIST\n";

    private static final String HLS_VOD_TYPE =
        "#EXTM3U\n" +
        "#EXT-X-PLAYLIST-TYPE:VOD\n" +
        "#EXT-X-TARGETDURATION:6\n" +
        "#EXTINF:6.000,\n" +
        "seg0.ts\n";

    private static final String HLS_LIVE =
        "#EXTM3U\n" +
        "#EXT-X-VERSION:3\n" +
        "#EXT-X-TARGETDURATION:6\n" +
        "#EXT-X-MEDIA-SEQUENCE:1204\n" +
        "#EXTINF:6.000,\n" +
        "live_1204.ts\n";

    private static final String HLS_DRM =
        "#EXTM3U\n" +
        "#EXT-X-PLAYLIST-TYPE:VOD\n" +
        "#EXT-X-KEY:METHOD=AES-128,URI=\"https://license.test/key\"\n" +
        "#EXTINF:6.000,\n" +
        "enc0.ts\n" +
        "#EXT-X-ENDLIST\n";

    private static final String HLS_MASTER =
        "#EXTM3U\n" +
        "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360\n" +
        "low/index.m3u8\n" +
        "#EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080\n" +
        "high/index.m3u8\n";

    private static final String DASH_VOD =
        "<?xml version=\"1.0\"?>\n" +
        "<MPD type=\"static\" mediaPresentationDuration=\"PT24M10S\">\n" +
        "  <Period><AdaptationSet mimeType=\"video/mp4\">\n" +
        "    <Representation id=\"1\" bandwidth=\"1200000\" height=\"480\"/>\n" +
        "    <Representation id=\"2\" bandwidth=\"4800000\" height=\"1080\"/>\n" +
        "  </AdaptationSet></Period>\n" +
        "</MPD>";

    private static final String DASH_DYNAMIC =
        "<?xml version=\"1.0\"?>\n" +
        "<MPD type=\"dynamic\" minimumUpdatePeriod=\"PT4S\">\n" +
        "  <Period><AdaptationSet mimeType=\"video/mp4\">\n" +
        "    <Representation id=\"1\" bandwidth=\"3000000\" height=\"720\"/>\n" +
        "  </AdaptationSet></Period>\n" +
        "</MPD>";

    private static final String DASH_DRM =
        "<?xml version=\"1.0\"?>\n" +
        "<MPD type=\"static\" mediaPresentationDuration=\"PT20M\">\n" +
        "  <Period><AdaptationSet mimeType=\"video/mp4\">\n" +
        "    <ContentProtection schemeIdUri=\"urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed\"/>\n" +
        "    <Representation id=\"1\" bandwidth=\"2500000\" height=\"720\"/>\n" +
        "  </AdaptationSet></Period>\n" +
        "</MPD>";

    @Test
    public void isValidStream_acceptsVodHlsAndDash() {
        Sniffer.ValidationResult r1 = Sniffer.isValidStream("https://cdn.test/ep1/index.m3u8", false, HLS_VOD_ENDLIST);
        assertTrue(r1.valid);
        assertFalse(r1.dash);

        Sniffer.ValidationResult r2 = Sniffer.isValidStream("https://cdn.test/ep1/playlist.m3u8?token=abc", false, HLS_VOD_TYPE);
        assertTrue(r2.valid);
        assertFalse(r2.dash);

        Sniffer.ValidationResult r3 = Sniffer.isValidStream("https://cdn.test/ep1/manifest.mpd", false, DASH_VOD);
        assertTrue(r3.valid);
        assertTrue(r3.dash);
        assertEquals(4_800_000L, r3.bandwidth);
    }

    @Test
    public void isValidStream_rejectsLiveDrmSegmentsAndUnreadable() {
        assertFalse(Sniffer.isValidStream("https://cdn.test/live/index.m3u8", false, HLS_LIVE).valid);
        assertFalse(Sniffer.isValidStream("https://cdn.test/drm/index.m3u8", false, HLS_DRM).valid);
        assertFalse(Sniffer.isValidStream("https://cdn.test/live/manifest.mpd", false, DASH_DYNAMIC).valid);
        assertFalse(Sniffer.isValidStream("https://cdn.test/drm/manifest.mpd", false, DASH_DRM).valid);
        assertFalse(Sniffer.isValidStream("https://cdn.test/ep1/seg0.ts", false, HLS_VOD_ENDLIST).valid);
        assertFalse(Sniffer.isValidStream("https://cdn.test/ep1/seg0.m4s", true, DASH_VOD).valid);
        assertFalse(Sniffer.isValidStream("https://cdn.test/ep1/stream.flv", false, HLS_VOD_ENDLIST).valid);
        // Fail-safe: null/empty manifest body MUST be rejected
        assertFalse(Sniffer.isValidStream("https://cdn.test/ep1/index.m3u8", false, null).valid);
        assertFalse(Sniffer.isValidStream("https://cdn.test/ep1/manifest.mpd", false, "").valid);
        // Fail-safe: DASH without type="static" or mediaPresentationDuration
        assertFalse(Sniffer.isValidStream("https://cdn.test/ep1/unknown.mpd", false, "<MPD><Period/></MPD>").valid);
    }

    @Test
    public void selectBestManifest_prefersMasterAndHighestBandwidth() {
        assertEquals(
            "https://cdn.test/show/high/index.m3u8",
            Sniffer.extractHighestBandwidthVariant("https://cdn.test/show/master.m3u8", HLS_MASTER)
        );

        Sniffer.Hit variantLow = new Sniffer.Hit("https://cdn.test/show/low.m3u8", false, Collections.emptyMap());
        Sniffer.Hit master = new Sniffer.Hit("https://cdn.test/show/master.m3u8", false, Collections.emptyMap());
        Sniffer.Hit dash = new Sniffer.Hit("https://cdn.test/show/manifest.mpd", true, Collections.emptyMap());

        Map<String, String> bodies = new HashMap<>();
        bodies.put(variantLow.url, HLS_VOD_ENDLIST);
        bodies.put(master.url, HLS_MASTER);
        bodies.put(dash.url, DASH_VOD);

        Sniffer.Hit picked = Sniffer.selectBestManifest(Arrays.asList(variantLow, dash, master), bodies);
        assertNotNull(picked);
        assertEquals(master.url, picked.url);
    }
}
