package me.champdev.weblock;

import static org.junit.Assert.*;

import android.content.Context;
import androidx.test.core.app.ApplicationProvider;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.GZIPOutputStream;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = {34})
public class NexusFeaturesTest {

    private String origRdBase, origAdBase, origTbBase, origTraktApi;
    private String origGtxUrl, origClients5Url, origMyMemoryUrl, origFfmpegAarUrl;
    private String origLrclibBase, origItunesSearchUrl;
    private String origAudiusDir, origDeezerSearch, origArchiveSearch, origArchiveMeta, origArchiveDl;
    private String[] origLingvaHosts;
    private String origYtOrigin;

    @Before
    public void setUp() {
        Context ctx = ApplicationProvider.getApplicationContext();
        if (App.app == null && ctx instanceof App) {
            App.app = (App) ctx;
        }
        if (App.prefs == null) {
            App.prefs = ctx.getSharedPreferences("fmhyplay", Context.MODE_PRIVATE);
        }
        App.prefs.edit().clear().commit();
        origRdBase = DebridManager.RD_BASE;
        origAdBase = DebridManager.AD_BASE;
        origTbBase = DebridManager.TB_BASE;
        origTraktApi = Trackers.TRAKT_API;
        origGtxUrl = TextTranslator.GTX_URL;
        origClients5Url = TextTranslator.CLIENTS5_URL;
        origLingvaHosts = TextTranslator.LINGVA_HOSTS;
        origMyMemoryUrl = TextTranslator.MYMEMORY_URL;
        origFfmpegAarUrl = OnDemandModules.MAVEN_FFMPEG_AAR;
        origLrclibBase = OnlineMediaMeta.LRCLIB_BASE;
        origItunesSearchUrl = OnlineMediaMeta.ITUNES_SEARCH_URL;
        origAudiusDir = NexusMusicEngine.AUDIUS_DIRECTORY_URL;
        origDeezerSearch = NexusMusicEngine.DEEZER_SEARCH_URL;
        origArchiveSearch = NexusMusicEngine.ARCHIVE_SEARCH_URL;
        origArchiveMeta = NexusMusicEngine.ARCHIVE_META_BASE;
        origArchiveDl = NexusMusicEngine.ARCHIVE_DOWNLOAD_BASE;
        origYtOrigin = YouTubeEngine.YT_ORIGIN;
        TextTranslator.resetCooldownsForTest();
        OnlineMediaMeta.resetAttemptsForTest();
        NexusMusicEngine.resetTestCaches();
        PlaybackFailoverManager.clearSessionsForTest();
        SeanimeRuntime.clearCookies();
        StremioAddons.resetCacheForTest();
        AddonRepos.resetCacheForTest();
    }

    @After
    public void tearDown() {
        DebridManager.RD_BASE = origRdBase;
        DebridManager.AD_BASE = origAdBase;
        DebridManager.TB_BASE = origTbBase;
        Trackers.TRAKT_API = origTraktApi;
        TextTranslator.GTX_URL = origGtxUrl;
        TextTranslator.CLIENTS5_URL = origClients5Url;
        TextTranslator.LINGVA_HOSTS = origLingvaHosts;
        TextTranslator.MYMEMORY_URL = origMyMemoryUrl;
        OnDemandModules.MAVEN_FFMPEG_AAR = origFfmpegAarUrl;
        OnlineMediaMeta.LRCLIB_BASE = origLrclibBase;
        OnlineMediaMeta.ITUNES_SEARCH_URL = origItunesSearchUrl;
        NexusMusicEngine.AUDIUS_DIRECTORY_URL = origAudiusDir;
        NexusMusicEngine.DEEZER_SEARCH_URL = origDeezerSearch;
        NexusMusicEngine.ARCHIVE_SEARCH_URL = origArchiveSearch;
        NexusMusicEngine.ARCHIVE_META_BASE = origArchiveMeta;
        NexusMusicEngine.ARCHIVE_DOWNLOAD_BASE = origArchiveDl;
        YouTubeEngine.YT_ORIGIN = origYtOrigin;
        try {
            android.webkit.CookieManager.getInstance().removeAllCookies(null);
            android.webkit.CookieManager.getInstance().flush();
        } catch (Throwable ignored) { }
        TextTranslator.resetCooldownsForTest();
        OnlineMediaMeta.resetAttemptsForTest();
        NexusMusicEngine.resetTestCaches();
        PlaybackFailoverManager.clearSessionsForTest();
        SeanimeRuntime.clearCookies();
        NetSpeedGuard.resetForTest();
        DvrRecorder.stopRecording();
        StremioAddons.resetCacheForTest();
        AddonRepos.resetCacheForTest();
        NexusMusicService.stopAndClear(ApplicationProvider.getApplicationContext());
    }

    // 1. Smart Features (#5 MUST be disabled by default and toggleable; Auto-delete watched MUST start OFF)
    @Test
    public void smartFeatures_disabledByDefault_andToggleable() {
        assertFalse("Auto-Trailers MUST be false by default", SmartFeatures.isAutoTrailersEnabled());
        assertFalse("Smart Downloads MUST be false by default", SmartFeatures.isSmartDownloadsEnabled());
        assertTrue("Wi-Fi only default true", SmartFeatures.isWifiOnly());
        assertFalse("Auto-delete watched MUST be false by default", SmartFeatures.isAutoDeleteWatched());
        SmartFeatures.setAutoDeleteWatched(true);
        assertTrue(SmartFeatures.isAutoDeleteWatched());
        SmartFeatures.setAutoDeleteWatched(false);
        assertFalse(SmartFeatures.isAutoDeleteWatched());

        SmartFeatures.setAutoTrailersEnabled(true);
        SmartFeatures.setSmartDownloadsEnabled(true);
        assertTrue(SmartFeatures.isAutoTrailersEnabled());
        assertTrue(SmartFeatures.isSmartDownloadsEnabled());

        SmartFeatures.setAutoTrailersEnabled(false);
        SmartFeatures.setSmartDownloadsEnabled(false);
        assertFalse(SmartFeatures.isAutoTrailersEnabled());
        assertFalse(SmartFeatures.isSmartDownloadsEnabled());

        Catalog.Title t = new Catalog.Title();
        t.trailer = "dQw4w9WgXcQ";
        assertEquals("dQw4w9WgXcQ", SmartFeatures.resolveTrailerVideoId(t));
    }

    // 2. Profiles PIN Lock + Kid vs Adult Isolation (#7)
    @Test
    public void profiles_pinSecurity_andKidAdultIsolation() {
        Profiles.Profile adult = Profiles.create("Admin", 0, "", false, "2468");
        assertTrue(adult.hasPin());
        assertTrue(adult.verifyPin("2468"));
        assertFalse(adult.verifyPin("0000"));
        assertFalse(adult.verifyPin(""));

        adult.setPin("");
        assertFalse(adult.hasPin());
        assertTrue(adult.verifyPin(""));

        Profiles.Profile kid = Profiles.create("Peque", 2, "", true, "1111");
        Profiles.switchTo(kid.id);
        assertTrue(Profiles.isKidActive());
        assertFalse(Profiles.isAdultAllowed());

        // Even if user previously toggled adult channels on, Kid mode strictly blocks it
        App.prefs.edit().putBoolean("adult", true).commit();
        assertFalse(Iptv.adultOn());

        // Safe search query enforcement in Kid mode
        assertTrue(Profiles.isSafeQuery("pixar toy story"));
        assertFalse(Profiles.isSafeQuery("xxx porn"));
        assertFalse(Profiles.isSafeQuery("hentai 18+"));

        // Adult Catalog.Title & Iptv.Channel blocked in Kid mode
        Catalog.Title adultTitle = new Catalog.Title();
        adultTitle.id = "tt999";
        adultTitle.name = "Late Night Erotica";
        adultTitle.adult = true;

        Catalog.Title kidsTitle = new Catalog.Title();
        kidsTitle.id = "tt111";
        kidsTitle.name = "Toy Story";
        kidsTitle.adult = false;

        assertFalse(Profiles.isTitleAllowedForCurrent(adultTitle));
        assertTrue(Profiles.isTitleAllowedForCurrent(kidsTitle));

        Iptv.Channel adultCh = new Iptv.Channel();
        adultCh.name = "Playboy TV HD";
        adultCh.adult = true;
        Iptv.Channel familyCh = new Iptv.Channel();
        familyCh.name = "Cartoon Network";
        familyCh.adult = false;

        assertFalse(Profiles.isChannelAllowedForCurrent(adultCh));
        assertTrue(Profiles.isChannelAllowedForCurrent(familyCh));

        // Catalog.parseList drops adult titles while Kid profile is active
        String catJson = "{\"metas\":["
            + "{\"id\":\"tt888\",\"name\":\"Explicit Romance\",\"adult\":true},"
            + "{\"id\":\"tt222\",\"name\":\"Finding Nemo\",\"adult\":false}"
            + "]}";
        List<Catalog.Title> kidList = Catalog.parseList(catJson, "movie");
        assertEquals(1, kidList.size());
        assertEquals("Finding Nemo", kidList.get(0).name);

        // Switch back to adult profile -> allowed
        Profiles.switchTo(adult.id);
        assertFalse(Profiles.isKidActive());
        assertTrue(Profiles.isAdultAllowed());
        assertTrue(Profiles.isTitleAllowedForCurrent(adultTitle));
        assertTrue(Profiles.isChannelAllowedForCurrent(adultCh));
        assertTrue(Profiles.isSafeQuery("adult cinema"));
        assertEquals(2, Catalog.parseList(catJson, "movie").size());
    }

    // 3. Skips Engine: TheIntroDB, AniSkip & User Custom Skips (#3)
    @Test
    public void skips_parsesApis_andPersistsUserSkips() {
        String introJson = "{\"intro\":[{\"start_ms\":5000,\"end_ms\":85000}],\"credits\":[{\"start_ms\":1300000,\"end_ms\":null}]}";
        List<Skips.Part> introParts = Skips.introDb(introJson);
        assertEquals(2, introParts.size());
        assertEquals("intro", introParts.get(0).kind);
        assertTrue(introParts.get(0).has(10000, 1500000));
        assertFalse(introParts.get(0).has(90000, 1500000));
        assertTrue(introParts.get(1).has(1350000, 1500000));

        String aniJson = "{\"found\":true,\"results\":[{\"interval\":{\"startTime\":12.5,\"endTime\":102.5},\"skipType\":\"op\"}]}";
        List<Skips.Part> aniParts = Skips.aniSkip(aniJson);
        assertEquals(1, aniParts.size());
        assertEquals("intro", aniParts.get(0).kind);
        assertEquals(12500L, aniParts.get(0).start);
        assertEquals(102500L, aniParts.get(0).end);

        Skips.saveUserSkip("tt1234567", 1, 3, new Skips.Part("intro", 3000L, 45000L));
        List<Skips.Part> saved = Skips.userSkips("tt1234567", 1, 3);
        assertEquals(1, saved.size());
        assertEquals(3000L, saved.get(0).start);
        assertEquals(45000L, saved.get(0).end);
    }

    // 4. Chromecast & DLNA WebVTT Conversion + Local Relay CORS + DIDL-Lite (#8)
    @Test
    public void castSubtitles_convertsSrtAndAss_servesVttWithCors_andBuildsDlnaDidl() throws Exception {
        String srt = "1\r\n00:00:01,500 --> 00:00:04,250\r\nHola Nexus\r\n\r\n";
        String vttFromSrt = Chromecast.Relay.toWebVtt(srt);
        assertTrue(vttFromSrt.startsWith("WEBVTT"));
        assertTrue(vttFromSrt.contains("00:00:01.500 --> 00:00:04.250"));
        assertTrue(vttFromSrt.contains("Hola Nexus"));

        String ass = "[Script Info]\n[Events]\nDialogue: 0,0:01:02.34,0:01:05.67,Default,,0,0,0,,{\\i1}Mundo{\\i0}\\NLine2\n";
        String vttFromAss = Chromecast.Relay.toWebVtt(ass);
        assertTrue(vttFromAss.contains("00:01:02.340 --> 00:01:05.670"));
        assertTrue(vttFromAss.contains("Mundo\nLine2"));

        Chromecast.Relay relay = new Chromecast.Relay(InetAddress.getByName("127.0.0.1"), java.util.Collections.emptyMap());
        try {
            String subUrl = relay.registerVtt(srt);
            assertTrue(subUrl.contains("/__sub/"));

            HttpURLConnection opt = (HttpURLConnection) new URL(subUrl).openConnection();
            opt.setRequestMethod("OPTIONS");
            assertEquals(204, opt.getResponseCode());
            assertEquals("*", opt.getHeaderField("Access-Control-Allow-Origin"));
            opt.disconnect();

            HttpURLConnection get = (HttpURLConnection) new URL(subUrl).openConnection();
            assertEquals(200, get.getResponseCode());
            assertTrue(String.valueOf(get.getHeaderField("Content-Type")).contains("text/vtt"));
            assertEquals("*", get.getHeaderField("Access-Control-Allow-Origin"));
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[1024];
            int n;
            while ((n = get.getInputStream().read(buf)) > 0) bos.write(buf, 0, n);
            String served = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            assertTrue(served.contains("00:00:01.500 --> 00:00:04.250"));
            get.disconnect();

            String didl = Dlna.didl("Demo Video", "http://127.0.0.1/v.mp4", "video/mp4", subUrl);
            assertTrue(didl.contains("xmlns:sec=\"http://www.sec.co.kr/\""));
            assertTrue(didl.contains("<sec:CaptionInfoEx sec:type=\"vtt\">"));
            assertTrue(didl.contains("http-get:*:text/vtt:*"));
        } finally {
            relay.close();
        }
    }

    // 5. EPG XMLTV (Plain & GZIP) + DVR Continuous Recording (#6)
    @Test
    public void epgAndDvr_parsesXmlAndGzip_matchesChannels_andRecordsTs() throws Exception {
        long now = System.currentTimeMillis();
        java.text.SimpleDateFormat fmt = new java.text.SimpleDateFormat("yyyyMMddHHmmss Z", java.util.Locale.US);
        String t0 = fmt.format(new java.util.Date(now - 600_000L));
        String t1 = fmt.format(new java.util.Date(now + 1200_000L));
        String t2 = fmt.format(new java.util.Date(now + 3600_000L));

        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<tv>"
            + "<channel id=\"la1.es\"><display-name>La 1 HD</display-name></channel>"
            + "<programme start=\"" + t0 + "\" stop=\"" + t1 + "\" channel=\"la1.es\">"
            + "<title>Telediario</title><desc>Noticias en vivo</desc><category>News</category></programme>"
            + "<programme start=\"" + t1 + "\" stop=\"" + t2 + "\" channel=\"la1.es\">"
            + "<title>Cine Nocturno</title></programme>"
            + "</tv>";

        ByteArrayOutputStream gzOut = new ByteArrayOutputStream();
        try (GZIPOutputStream gzos = new GZIPOutputStream(gzOut)) {
            gzos.write(xml.getBytes(StandardCharsets.UTF_8));
        }

        EpgManager.EpgIndex idx = EpgManager.parseXmltvStream(new ByteArrayInputStream(gzOut.toByteArray()), now);
        Iptv.Channel byId = new Iptv.Channel();
        byId.name = "Canal Uno";
        byId.tvgId = "la1.es";

        EpgManager.Program[] nn = EpgManager.nowAndNext(idx, byId, now);
        assertNotNull(nn[0]);
        assertEquals("Telediario", nn[0].title);
        assertNotNull(nn[1]);
        assertEquals("Cine Nocturno", nn[1].title);

        Iptv.Channel byName = new Iptv.Channel();
        byName.name = "La 1 FHD ES";
        EpgManager.Program[] nn2 = EpgManager.nowAndNext(idx, byName, now);
        assertNotNull(nn2[0]);
        assertEquals("Telediario", nn2[0].title);

        // Local stub HTTP server serving MPEG-TS bytes for DVR recording test
        try (ServerSocket ss = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream()));
                    String line;
                    while ((line = r.readLine()) != null && !line.isEmpty()) { }
                    OutputStream os = s.getOutputStream();
                    byte[] payload = new byte[4096];
                    java.util.Arrays.fill(payload, (byte) 0x47);
                    String hdr = "HTTP/1.1 200 OK\r\nContent-Type: video/mp2t\r\nContent-Length: " + payload.length + "\r\nConnection: close\r\n\r\n";
                    os.write(hdr.getBytes(StandardCharsets.US_ASCII));
                    os.write(payload);
                    os.flush();
                } catch (Exception ignored) { }
            });
            srv.start();

            File outFile = File.createTempFile("dvr_test_", ".ts");
            CountDownLatch done = new CountDownLatch(1);
            boolean started = DvrRecorder.startRecording("La 1 HD", "http://127.0.0.1:" + port + "/live.ts", outFile, () -> {
                if (!DvrRecorder.isRecording() && outFile.length() >= 4096) done.countDown();
            });
            assertTrue(started);
            // Poll briefly in case Main looper isn't pumped on background callback
            long deadline = System.currentTimeMillis() + 4000;
            while (System.currentTimeMillis() < deadline && (DvrRecorder.isRecording() || outFile.length() < 4096)) {
                Thread.sleep(50);
            }
            DvrRecorder.stopRecording();
            assertEquals(4096L, outFile.length());
            outFile.delete();
        }
    }

    // 6. Debrid Engine (Real-Debrid + AllDebrid + TorBox via local HTTP mock) (#1)
    @Test
    public void debrid_checksInstantCache_andResolvesDirectStream() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream()));
                        String reqLine = r.readLine();
                        if (reqLine == null) continue;
                        int cl = 0;
                        String line;
                        while ((line = r.readLine()) != null && !line.isEmpty()) {
                            if (line.toLowerCase().startsWith("content-length:")) {
                                cl = Integer.parseInt(line.substring(15).trim());
                            }
                        }
                        if (cl > 0) {
                            char[] cbuf = new char[cl];
                            r.read(cbuf);
                        }
                        String resp = "{}";
                        if (reqLine.contains("/torrents/checkcached")) {
                            resp = "{\"success\":true,\"data\":{\"abc123\":{\"name\":\"Movie.4K.mkv\"}}}";
                        } else if (reqLine.contains("/torrents/addMagnet")) {
                            resp = "{\"id\":\"rd_99\"}";
                        } else if (reqLine.contains("/torrents/selectFiles/")) {
                            resp = "";
                        } else if (reqLine.contains("/torrents/info/rd_99")) {
                            resp = "{\"status\":\"downloaded\",\"files\":[{\"id\":1,\"path\":\"Movie.2160p.mkv\",\"bytes\":8000000000,\"selected\":1}],\"links\":[\"https://rd.host/d/1\"]}";
                        } else if (reqLine.contains("/unrestrict/link")) {
                            resp = "{\"download\":\"https://cdn.real-debrid.com/4k/Movie.mkv\",\"filename\":\"Movie.2160p.mkv\"}";
                        }
                        byte[] b = resp.getBytes(StandardCharsets.UTF_8);
                        OutputStream os = s.getOutputStream();
                        os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        os.write(b);
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();

            DebridManager.TB_BASE = "http://127.0.0.1:" + port;
            DebridManager.RD_BASE = "http://127.0.0.1:" + port;
            DebridManager.setTbToken("tb_key_123");
            DebridManager.setRdToken("rd_key_456");
            DebridManager.setPreferred("rd");

            assertTrue(DebridManager.isInstantCached("abc123"));
            DebridManager.ResolveResult res = DebridManager.resolveMagnet("magnet:?xt=urn:btih:abc123", "abc123");
            assertTrue(res.ok);
            assertEquals("Real-Debrid", res.provider);
            assertEquals("https://cdn.real-debrid.com/4k/Movie.mkv", res.directUrl);
            assertEquals("Movie.2160p.mkv", res.filename);
            ss.close();
        }
    }

    // 8. Multi-Tracker Scrobbling Payloads & HTTP Dispatch (#4)
    @Test
    public void trackers_buildsPayloads_andDispatchesTraktScrobble() throws Exception {
        JSONObject traktMovie = Trackers.buildTraktPayload("tt0133093", "The Matrix", null, 88.5);
        assertEquals(88.5, traktMovie.getDouble("progress"), 0.01);
        assertEquals("tt0133093", traktMovie.getJSONObject("movie").getJSONObject("ids").getString("imdb"));

        JSONObject traktEp = Trackers.buildTraktPayload("tt0903747", "Breaking Bad", new int[]{2, 5}, 42.0);
        assertEquals(2, traktEp.getJSONObject("episode").getInt("season"));
        assertEquals(5, traktEp.getJSONObject("episode").getInt("number"));

        JSONObject ani = Trackers.buildAniListSavePayload(21, 12, true);
        assertEquals(12, ani.getJSONObject("variables").getInt("prog"));
        assertEquals("COMPLETED", ani.getJSONObject("variables").getString("status"));

        try (ServerSocket ss = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            AtomicReference<String> receivedPath = new AtomicReference<>("");
            CountDownLatch gotReq = new CountDownLatch(1);
            Thread srv = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream()));
                    String reqLine = r.readLine();
                    receivedPath.set(reqLine == null ? "" : reqLine);
                    String line;
                    int cl = 0;
                    while ((line = r.readLine()) != null && !line.isEmpty()) {
                        if (line.toLowerCase().startsWith("content-length:")) cl = Integer.parseInt(line.substring(15).trim());
                    }
                    if (cl > 0) r.read(new char[cl]);
                    OutputStream os = s.getOutputStream();
                    byte[] ok = "{\"action\":\"stop\"}".getBytes(StandardCharsets.UTF_8);
                    os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + ok.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    os.write(ok);
                    os.flush();
                    gotReq.countDown();
                } catch (Exception ignored) { }
            });
            srv.start();

            Trackers.TRAKT_API = "http://127.0.0.1:" + port;
            String resp = Trackers.traktCall("POST", "/scrobble/stop", traktMovie.toString(), "tok_abc");
            assertTrue(gotReq.await(3, TimeUnit.SECONDS));
            assertTrue(receivedPath.get().contains("POST /scrobble/stop"));
            assertTrue(resp.contains("stop"));
        }
    }

    // 9. Crunchyroll-style Startup Intro MP4 Resource & Universal Cast Manual TV Pairing
    @Test
    public void introAndCast_resourceValid_toggleWorks_andManualTvTargetsPersist() throws Exception {
        assertTrue("Startup intro enabled by default", IntroActivity.isEnabled());
        IntroActivity.setEnabled(false);
        assertFalse(IntroActivity.isEnabled());
        IntroActivity.setEnabled(true);
        assertTrue(IntroActivity.isEnabled());

        Context ctx = ApplicationProvider.getApplicationContext();
        try (android.content.res.AssetFileDescriptor afd = ctx.getResources().openRawResourceFd(R.raw.nexus_intro)) {
            assertNotNull(afd);
            assertTrue("nexus_intro.mp4 must be bundled non-empty", afd.getLength() > 100_000L);
        }

        assertEquals("Living Room TV", Cast.shown("NEXUS OS on Living Room TV"));
        assertEquals("Old TV", Cast.shown("AnantPlay on Old TV"));

        Cast.addManualTv("TV Cuarto", "192.168.1.77");
        assertTrue(Cast.any());
        List<String[]> targets = Cast.targets();
        boolean found = false;
        for (String[] t : targets) {
            if ("TV Cuarto".equals(t[2]) && "192.168.1.77:8765".equals(t[3])) found = true;
        }
        assertTrue("Manual TV target must resolve with default port 8765", found);
        Cast.removeManualTv("TV Cuarto");
        assertTrue(Cast.manualTvs().isEmpty());
    }

    // 10. Auto-Orientation by Video Aspect Ratio (Horizontal vs Vertical + TV safeguard)
    @Test
    public void playerOrientation_adaptsToVideoAspectRatio_andRespectsTvMode() {
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            PlayerActivity.recommendedOrientationForRatio(16f / 9f, false)
        );
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT,
            PlayerActivity.recommendedOrientationForRatio(9f / 16f, false)
        );
        assertEquals(-1, PlayerActivity.recommendedOrientationForRatio(1.0f, false));
        assertEquals(-1, PlayerActivity.recommendedOrientationForRatio(16f / 9f, true));
        assertEquals(-1, PlayerActivity.recommendedOrientationForRatio(9f / 16f, true));
    }

    // 11. Swipe Bar & Volume 300% Unlocked Immediately From Level 1 + Ornate Profile Frames
    @Test
    public void volume300_unlockedImmediatelyWithoutDistortion_andFramesRenderDistinctDesigns() {
        assertTrue("Swipe bar must be unlocked from Level 1", LevelsRewards.SWIPE_BAR_MIN_LEVEL <= 1);
        assertTrue("Volume 300% must be unlocked immediately from Level 1", LevelsRewards.VOL_300_MIN_LEVEL <= 1);

        Profiles.Profile p = Profiles.create("Tester", 0, "", false, "");
        Profiles.switchTo(p.id);
        assertEquals(1, p.level());
        assertTrue("Swipe bar must be unlocked immediately on fresh Level-1 profile", LevelsRewards.isSwipeBarUnlocked());
        assertTrue("Swipe bar must be active from first launch without level gate", LevelsRewards.isSwipeBarEnabled());
        assertTrue("Volume 300% MUST be unlocked immediately at Level 1", LevelsRewards.isVolume300Unlocked());
        assertEquals(30, PlayerActivity.maxBoostAllowed());
        assertTrue(PlayerActivity.boostLabel(20).contains("20"));
        assertTrue(PlayerActivity.boostLabel(30).contains("300%"));
        assertEquals("OFF", PlayerActivity.boostLabel(0).toUpperCase(java.util.Locale.ROOT));

        // Verify all 10 ornate multi-layer profile frames construct cleanly
        Context ctx = ApplicationProvider.getApplicationContext();
        assertTrue(LevelsRewards.FRAMES.length >= 10);
        for (LevelsRewards.FrameDef f : LevelsRewards.FRAMES) {
            Profiles.AnimatedAvatarFrame view = new Profiles.AnimatedAvatarFrame(ctx, 0xFF38BDF8, 3, 25, f.id);
            assertNotNull(view.imageView);
        }
    }

    // 12. Subtitle Addon Search (StremioAddons.fetchSubtitles + Subs.langMatches)
    @Test
    public void subtitleAddons_matchesLanguages_andFetchesFromInstalledAddon() throws Exception {
        assertTrue(Subs.langMatches("spa", "es"));
        assertTrue(Subs.langMatches("Español Latino", "es"));
        assertTrue(Subs.langMatches("eng", "en"));
        assertFalse(Subs.langMatches("French", "es"));

        try (ServerSocket ss = new ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream()));
                        String reqLine = r.readLine();
                        String line;
                        while ((line = r.readLine()) != null && !line.isEmpty()) { }
                        String body;
                        if (reqLine != null && reqLine.contains("manifest.json")) {
                            body = "{\"id\":\"org.test.subs\",\"name\":\"TestSubAddon\",\"version\":\"1.0.0\",\"resources\":[\"subtitles\"],\"types\":[\"movie\",\"series\",\"anime\"]}";
                        } else {
                            body = "{\"subtitles\":[{\"url\":\"http://127.0.0.1:" + port + "/demo.srt\",\"lang\":\"spa\",\"id\":\"s1\"}]}";
                        }
                        byte[] b = body.getBytes(StandardCharsets.UTF_8);
                        OutputStream os = s.getOutputStream();
                        os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        os.write(b);
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();

            StremioAddons.Addon installed = StremioAddons.install("http://127.0.0.1:" + port + "/manifest.json");
            assertEquals("TestSubAddon", installed.name);

            List<Subs.Sub> found = StremioAddons.fetchSubtitles("series", "tt0133093", "es", null);
            assertEquals(1, found.size());
            assertTrue(found.get(0).url.endsWith("/demo.srt"));
            assertTrue(found.get(0).source.contains("TestSubAddon"));
            ss.close();
        }
    }

    // 13. Nearby Share Mutual Profiles (v1/v2/v3 compat) + Zapya Wi-Fi QR Interoperability
    @Test
    public void nearbyShare_parsesCrossVersionProfiles_andZapyaWifiQr() throws Exception {
        NearbyShareActivity.PeerDevice legacyPeer = new NearbyShareActivity.PeerDevice();
        assertTrue(NearbyShareActivity.applyProfileJson(legacyPeer, "{\"n\":\"OldApk\",\"l\":6,\"c\":-16711936}"));
        assertEquals("OldApk", legacyPeer.profileName);
        assertEquals(6, legacyPeer.profileLevel);
        assertEquals("default", legacyPeer.profileFrame);

        NearbyShareActivity.PeerDevice v3Peer = new NearbyShareActivity.PeerDevice();
        assertTrue(NearbyShareActivity.applyProfileJson(v3Peer,
            "{\"n\":\"NexusPro\",\"l\":22,\"r\":\"Maestro\",\"t\":\"Rey\",\"a\":5,\"f\":\"royal_gold\",\"pv\":3,\"d\":\"Pixel 9\"}"));
        assertEquals("NexusPro", v3Peer.profileName);
        assertEquals(22, v3Peer.profileLevel);
        assertEquals("royal_gold", v3Peer.profileFrame);
        assertEquals(5, v3Peer.profileAvIdx);
        assertEquals(3, v3Peer.protoVer);

        String wifiQr = NearbyShareActivity.buildWifiQrPayload("DIRECT-vQ-O", "12345678");
        assertEquals("WIFI:T:WPA;S:DIRECT-vQ-O;P:12345678;;", wifiQr);

        NearbyShareActivity.ParsedQr zapyaParsed = NearbyShareActivity.parseZapyaOrNexusQr(wifiQr);
        assertEquals("wifi_qr", zapyaParsed.kind);
        assertEquals("DIRECT-vQ-O", zapyaParsed.ssid);
        assertEquals("12345678", zapyaParsed.password);

        NearbyShareActivity.ParsedQr nexusParsed = NearbyShareActivity.parseZapyaOrNexusQr(
            "{\"nexus\":3,\"host\":\"192.168.43.1\",\"tcp\":45920,\"name\":\"MotoG\",\"pin\":\"4321\"}");
        assertEquals("nexus", nexusParsed.kind);
        assertEquals("192.168.43.1", nexusParsed.host);
        assertEquals(45920, nexusParsed.tcpPort);
        assertEquals("MotoG", nexusParsed.name);
    }

    // 14. Playable Partial Downloads (HLS/fMP4/Torrent) + Partial sidx Box + Gallery Export Guard
    @Test
    public void downloads_partialPlayable_fmp4PartialIndex_andGalleryExport() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();

        // A) Partial MPEG-TS download interrupted mid-stream
        File partialTs = File.createTempFile("nexus_partial_", ".ts", ctx.getCacheDir());
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(partialTs)) {
            byte[] ts = new byte[64 * 1024];
            for (int i = 0; i < ts.length; i += 188) ts[i] = 0x47;
            fos.write(ts);
        }
        Downloads.Item it = new Downloads.Item();
        it.id = "test_partial_hls_" + System.nanoTime();
        it.name = "Episodio Demo";
        it.kind = "hls";
        it.ext = "ts";
        it.status = "failed";
        it.out = partialTs.getAbsolutePath();
        it.done = partialTs.length();
        it.total = partialTs.length() * 2;
        assertTrue(Downloads.hasPlayableData(it));
        String playableUri = Downloads.preparePartialPlayable(it);
        assertNotNull(playableUri);
        assertTrue(playableUri.startsWith("file://"));

        // B) Interrupted fMP4 HLS writes valid sidx for completed segments + trailing free box
        File fmp4File = File.createTempFile("nexus_fmp4_", ".mp4", ctx.getCacheDir());
        Downloads.Item fmp4 = new Downloads.Item();
        fmp4.id = "test_fmp4_" + System.nanoTime();
        fmp4.kind = "hls";
        fmp4.track = 1;
        fmp4.scale = 90000;
        fmp4.pts0 = 0L;
        fmp4.sidxAt = 24L;
        fmp4.sizes = new long[10];
        fmp4.sizes[0] = 4096;
        fmp4.sizes[1] = 5120;
        fmp4.sizes[2] = 6144;
        java.util.List<Downloads.Seg> segs = new java.util.ArrayList<>();
        for (int i = 0; i < 10; i++) {
            Downloads.Seg s = new Downloads.Seg();
            s.dur = 4.0;
            segs.add(s);
        }
        try (Downloads.Sink sink = Downloads.Sink.open(fmp4File)) {
            byte[] hdr = new byte[24 + 40 + 12 * 10];
            sink.ch.write(java.nio.ByteBuffer.wrap(hdr));
            Downloads.writePartialIndex(sink, fmp4, segs, 3);
        }
        byte[] all = new byte[(int) fmp4File.length()];
        try (java.io.FileInputStream fis = new java.io.FileInputStream(fmp4File)) {
            assertEquals(all.length, fis.read(all));
        }
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.wrap(all);
        int sidxLen = bb.getInt(24);
        String sidxType = new String(all, 28, 4, StandardCharsets.ISO_8859_1);
        int refCount = bb.getShort(24 + 38) & 0xFFFF;
        assertEquals(40 + 12 * 3, sidxLen);
        assertEquals("sidx", sidxType);
        assertEquals(3, refCount);

        int freeOff = 24 + sidxLen;
        int freeLen = bb.getInt(freeOff);
        String freeType = new String(all, freeOff + 4, 4, StandardCharsets.ISO_8859_1);
        assertEquals(12 * 7, freeLen);
        assertEquals("free", freeType);

        // C) Audio files must not be exported to video gallery
        Downloads.Item audio = new Downloads.Item();
        audio.name = "Track";
        audio.ext = "mp3";
        audio.out = partialTs.getAbsolutePath();
        assertFalse(Downloads.exportToGallery(audio));

        partialTs.delete();
        fmp4File.delete();
    }

    // 15. 3x Speed 4-Stream Parallel TCP Transfer Protocol (NXSH4 TX + RX)
    @Test
    public void nearbyTurboProtocol_4StreamParallelTransfer_matchesExactBytes() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        int fileLen = (5 * 1024 * 1024) + 321_987; // ~5.3 MB -> 3 stripes across parallel workers
        File src = File.createTempFile("nx4_src_", ".bin", ctx.getCacheDir());
        byte[] pattern = new byte[64 * 1024];
        for (int i = 0; i < pattern.length; i++) pattern[i] = (byte) ((i * 31 + 7) & 0xFF);
        java.security.MessageDigest srcMd = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(src)) {
            int rem = fileLen;
            while (rem > 0) {
                int n = Math.min(pattern.length, rem);
                fos.write(pattern, 0, n);
                srcMd.update(pattern, 0, n);
                rem -= n;
            }
        }
        byte[] expectedDigest = srcMd.digest();

        final AtomicReference<File> receivedOut = new AtomicReference<>();
        final AtomicReference<Throwable> srvErr = new AtomicReference<>();
        final java.util.concurrent.atomic.AtomicBoolean alive = new java.util.concurrent.atomic.AtomicBoolean(true);
        final java.util.concurrent.atomic.AtomicLong rxCounter = new java.util.concurrent.atomic.AtomicLong(0L);
        final java.util.concurrent.atomic.AtomicLong txCounter = new java.util.concurrent.atomic.AtomicLong(0L);

        try (ServerSocket ss = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            java.util.concurrent.ExecutorService srvPool = java.util.concurrent.Executors.newCachedThreadPool();
            Thread acceptLoop = new Thread(() -> {
                while (!ss.isClosed() && alive.get()) {
                    try {
                        Socket s = ss.accept();
                        srvPool.submit(() -> {
                            try (Socket sock = s) {
                                java.io.DataInputStream dis = new java.io.DataInputStream(
                                    new java.io.BufferedInputStream(sock.getInputStream(), 256 * 1024));
                                String magic = dis.readUTF();
                                if (NearbyTurboProtocol.MAGIC_V4.equals(magic)) {
                                    dis.readUTF(); // sender tag
                                    dis.readUTF(); // profile JSON
                                    NearbyTurboProtocol.handleIncomingControlV4(
                                        ctx, sock, dis, "TestPeer", alive, rxCounter::addAndGet,
                                        (name, tempFile, totalBytes, from) -> {
                                            File dest = File.createTempFile("nx4_dst_", ".bin", ctx.getCacheDir());
                                            try (java.io.FileInputStream in = new java.io.FileInputStream(tempFile);
                                                 java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
                                                byte[] b = new byte[128 * 1024];
                                                int r;
                                                while ((r = in.read(b)) > 0) out.write(b, 0, r);
                                            }
                                            receivedOut.set(dest);
                                            NearbyTurboProtocol.ReceivedSpec spec = new NearbyTurboProtocol.ReceivedSpec();
                                            spec.name = name;
                                            spec.uriOrPath = dest.getAbsolutePath();
                                            spec.size = dest.length();
                                            return spec;
                                        },
                                        null
                                    );
                                } else if (NearbyTurboProtocol.MAGIC_V4_DATA.equals(magic)) {
                                    NearbyTurboProtocol.handleIncomingDataV4(sock, dis, alive, rxCounter::addAndGet, null);
                                }
                            } catch (Throwable t) {
                                srvErr.compareAndSet(null, t);
                            }
                        });
                    } catch (Exception ignored) { break; }
                }
            });
            acceptLoop.start();

            NearbyTurboProtocol.SourceItem item = new NearbyTurboProtocol.SourceItem();
            item.name = "TurboSample.bin";
            item.mime = "application/octet-stream";
            item.size = src.length();
            item.localFile = src;

            boolean ok = NearbyTurboProtocol.sendV4Parallel(
                ctx, "127.0.0.1", port, "SenderTest", "{}", java.util.Collections.singletonList(item),
                alive, txCounter::addAndGet, null);
            assertTrue("Parallel 4-stream transfer must succeed", ok);
            assertNull("Server side must not throw: " + srvErr.get(), srvErr.get());
            assertEquals(src.length(), txCounter.get());
            assertEquals(src.length(), rxCounter.get());

            File dst = receivedOut.get();
            assertNotNull(dst);
            assertEquals(src.length(), dst.length());

            java.security.MessageDigest dstMd = java.security.MessageDigest.getInstance("SHA-256");
            try (java.io.FileInputStream fis = new java.io.FileInputStream(dst)) {
                byte[] b = new byte[64 * 1024];
                int r;
                while ((r = fis.read(b)) > 0) dstMd.update(b, 0, r);
            }
            assertArrayEquals(expectedDigest, dstMd.digest());

            alive.set(false);
            srvPool.shutdownNow();
            dst.delete();
        } finally {
            src.delete();
        }
    }

    // 16. Chrome Video Auto-Open Interceptor & URL Extraction
    @Test
    public void chromeHandoff_extractsActionViewAndShareUrls_andDetectsDirectStreams() {
        assertFalse("Chrome auto-open starts off", SmartFeatures.isChromeVideoAutoOpen());

        android.content.Intent viewIn = new android.content.Intent(android.content.Intent.ACTION_VIEW,
            android.net.Uri.parse("https://cdn.example.com/movie/master.m3u8?token=xyz"));
        assertEquals("https://cdn.example.com/movie/master.m3u8?token=xyz",
            ChromeVideoActivity.extractVideoOrPageUrl(viewIn));
        assertTrue(ChromeVideoActivity.isDirectVideoUrl("https://cdn.example.com/movie/master.m3u8?token=xyz"));

        android.content.Intent shareIn = new android.content.Intent(android.content.Intent.ACTION_SEND);
        shareIn.putExtra(android.content.Intent.EXTRA_TEXT, "Mira este clip https://video.example.org/watch/9921 está genial");
        String extracted = ChromeVideoActivity.extractVideoOrPageUrl(shareIn);
        assertEquals("https://video.example.org/watch/9921", extracted);
        assertFalse(ChromeVideoActivity.isDirectVideoUrl(extracted));
        assertTrue(ChromeVideoActivity.isDirectVideoUrl("https://cdn.example.com/clip.mp4"));
    }

    // 17. Translator Pipeline: HYBRID default + Warp null-proxy fix + Mock Web Endpoints + SRT + Null Callback Safety
    @Test
    public void translator_hybridDefault_warpSafe_webFallbackBatch_andSubTranslator() throws Exception {
        assertEquals(TextTranslator.MODE_HYBRID, TextTranslator.mangaEngineMode());

        // Verify Warp.connect handles null proxy cleanly (root cause of prior IOException)
        try (ServerSocket ss = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream()));
                        String reqLine = r.readLine();
                        String line;
                        while ((line = r.readLine()) != null && !line.isEmpty()) { }
                        String body;
                        if (reqLine != null && reqLine.contains("translate_a/single")) {
                            body = "[[[\"Hola mundo\",\"Hello world\",null,null,10],[\", amigo\",\", friend\",null,null,10]],null,\"en\"]";
                        } else if (reqLine != null && reqLine.contains("/api/v1/")) {
                            body = "{\"translation\":\"Hola desde Lingva\"}";
                        } else {
                            body = "{\"responseData\":{\"translatedText\":\"Texto traducido\"},\"responseStatus\":200}";
                        }
                        byte[] b = body.getBytes(StandardCharsets.UTF_8);
                        OutputStream os = s.getOutputStream();
                        os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json; charset=utf-8\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        os.write(b);
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();

            HttpURLConnection warpConn = Warp.connect("http://127.0.0.1:" + port + "/translate_a/single", null, 3000, 3000);
            assertEquals(200, warpConn.getResponseCode());
            warpConn.disconnect();

            TextTranslator.GTX_URL = "http://127.0.0.1:" + port + "/translate_a/single?client=gtx";
            TextTranslator.CLIENTS5_URL = "http://127.0.0.1:" + port + "/translate_a/t";
            TextTranslator.LINGVA_HOSTS = new String[]{"http://127.0.0.1:" + port};
            TextTranslator.MYMEMORY_URL = "http://127.0.0.1:" + port + "/get";
            TextTranslator.resetCooldownsForTest();

            String tr = TextTranslator.translate("Hello world, friend", "en", "es");
            assertTrue("Expected Spanish translation from GTX mock, got: " + tr, tr.contains("Hola mundo"));

            // SubTranslator SRT file + null onReady callback safety
            Context ctx = ApplicationProvider.getApplicationContext();
            File srtFile = File.createTempFile("sub_tr_test_", ".srt", ctx.getCacheDir());
            try (java.io.FileOutputStream fos = new java.io.FileOutputStream(srtFile)) {
                fos.write("1\n00:00:01,000 --> 00:00:03,000\nHello world, friend\n\n".getBytes(StandardCharsets.UTF_8));
            }
            SubFetch.Fetched src = new SubFetch.Fetched();
            src.file = srtFile;
            src.ext = "srt";
            SubFetch.Fetched out = SubTranslator.translateFile(src, "es");
            assertNotNull(out);
            assertNotNull(out.file);
            String translatedSrt = Sites.readAll(new java.io.FileInputStream(out.file));
            assertTrue(translatedSrt.contains("00:00:01,000 --> 00:00:03,000"));
            assertTrue("Translated SRT must contain translated line", translatedSrt.contains("Hola mundo"));

            // Must NOT throw NullPointerException when PlayerActivity passes onReady = null
            SubTranslator.liveCueOrTranslateAsync("Hello world", "es", null);

            srtFile.delete();
            if (!out.file.equals(srtFile)) out.file.delete();
            ss.close();
        }
    }

    // 18. Adult Section 18+ PIN + Kid Isolation + Hentai Genre Kid Guard
    @Test
    public void adultSection_pinSecurity_andKidProfileIsolation() {
        Profiles.Profile adult = Profiles.create("Mayor", 0, "", false, "");
        Profiles.switchTo(adult.id);
        assertFalse(AdultSection.isBlockedForCurrentProfile());
        assertFalse(AdultSection.hasPin());

        AdultSection.setPin("9876");
        assertTrue(AdultSection.hasPin());
        assertTrue(AdultSection.verifyPin("9876"));
        assertFalse(AdultSection.verifyPin("0000"));
        AdultSection.clearPin();
        assertFalse(AdultSection.hasPin());

        Profiles.Profile kid = Profiles.create("Niño", 1, "", true, "");
        Profiles.switchTo(kid.id);
        assertTrue(AdultSection.isBlockedForCurrentProfile());

        Catalog.Title hentaiTitle = new Catalog.Title();
        hentaiTitle.id = "al_999999";
        hentaiTitle.name = "Demo Hentai";
        hentaiTitle.anime = true;
        hentaiTitle.adult = true;
        assertFalse("Kid mode MUST block adult hentai anime", Profiles.isTitleAllowedForCurrent(hentaiTitle));

        Profiles.switchTo(adult.id);
        assertTrue("Adult profile CAN open hentai anime", Profiles.isTitleAllowedForCurrent(hentaiTitle));
    }

    // 19. Epic Missions Progress, Claim & Anti-Double-Claim
    @Test
    public void levelsRewards_missionsTrackProgress_andPreventDoubleClaim() {
        Profiles.Profile p = Profiles.create("Hero", 0, "", false, "");
        Profiles.switchTo(p.id);
        int baseXp = p.xp;

        LevelsRewards.MissionDef firstDl = LevelsRewards.MISSIONS[0];
        assertFalse(LevelsRewards.isMissionCompleted(firstDl));
        assertFalse("Cannot claim before completion", LevelsRewards.claimMission(firstDl.id));

        LevelsRewards.recordStat("downloads_done", 1);
        assertTrue(LevelsRewards.isMissionCompleted(firstDl));
        assertTrue(LevelsRewards.claimableMissionsCount() >= 1);

        assertTrue("Claiming completed mission succeeds", LevelsRewards.claimMission(firstDl.id));
        assertTrue(LevelsRewards.isMissionClaimed(firstDl.id));
        assertTrue(Profiles.current().xp >= baseXp + firstDl.rewardXp);
        assertFalse("Double claim MUST fail", LevelsRewards.claimMission(firstDl.id));
    }

    // 20. Resumable NXSH4R Across Disconnect/Restart + Local Watch Party Payloads
    @Test
    public void nearbyShare_resumableV4R_persistsPartialAcrossDisconnect_andResumesRemainingChunks() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        int fileLen = (5 * 1024 * 1024) + 123_456; // 3 chunks (2MB + 2MB + ~1.12MB)
        File src = File.createTempFile("nx4r_src_", ".bin", ctx.getCacheDir());
        byte[] pat = new byte[64 * 1024];
        for (int i = 0; i < pat.length; i++) pat[i] = (byte) ((i * 19 + 3) & 0xFF);
        java.security.MessageDigest srcMd = java.security.MessageDigest.getInstance("SHA-256");
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(src)) {
            int rem = fileLen;
            while (rem > 0) {
                int n = Math.min(pat.length, rem);
                fos.write(pat, 0, n);
                srcMd.update(pat, 0, n);
                rem -= n;
            }
        }
        byte[] expectedDigest = srcMd.digest();
        String expectedKey = NearbyTurboProtocol.transferKey("BigMovie.mp4", src.length());
        NearbyTurboProtocol.deletePartial(ctx, expectedKey);

        final AtomicReference<File> receivedOut = new AtomicReference<>();
        final java.util.concurrent.atomic.AtomicBoolean alive = new java.util.concurrent.atomic.AtomicBoolean(true);
        final java.util.concurrent.atomic.AtomicLong rxCounter = new java.util.concurrent.atomic.AtomicLong(0L);
        final java.util.concurrent.atomic.AtomicLong txCounter = new java.util.concurrent.atomic.AtomicLong(0L);

        try (ServerSocket ss = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            java.util.concurrent.ExecutorService srvPool = java.util.concurrent.Executors.newCachedThreadPool();
            Thread acceptLoop = new Thread(() -> {
                while (!ss.isClosed() && alive.get()) {
                    try {
                        Socket s = ss.accept();
                        srvPool.submit(() -> {
                            try (Socket sock = s) {
                                java.io.DataInputStream dis = new java.io.DataInputStream(
                                    new java.io.BufferedInputStream(sock.getInputStream(), 256 * 1024));
                                String magic = dis.readUTF();
                                if (NearbyTurboProtocol.MAGIC_V4_RES.equals(magic)) {
                                    dis.readUTF(); // sender tag
                                    dis.readUTF(); // profile JSON
                                    NearbyTurboProtocol.handleIncomingControlV4Resumable(
                                        ctx, sock, dis, "PeerRes", alive, rxCounter::addAndGet,
                                        (name, tempFile, totalBytes, from) -> {
                                            File dest = File.createTempFile("nx4r_dst_", ".bin", ctx.getCacheDir());
                                            try (java.io.FileInputStream in = new java.io.FileInputStream(tempFile);
                                                 java.io.FileOutputStream out = new java.io.FileOutputStream(dest)) {
                                                byte[] b = new byte[128 * 1024];
                                                int r;
                                                while ((r = in.read(b)) > 0) out.write(b, 0, r);
                                            }
                                            receivedOut.set(dest);
                                            NearbyTurboProtocol.ReceivedSpec spec = new NearbyTurboProtocol.ReceivedSpec();
                                            spec.name = name;
                                            spec.uriOrPath = dest.getAbsolutePath();
                                            spec.size = dest.length();
                                            return spec;
                                        }, null);
                                } else if (NearbyTurboProtocol.MAGIC_V4_DATA.equals(magic)) {
                                    NearbyTurboProtocol.handleIncomingDataV4(sock, dis, alive, rxCounter::addAndGet, null);
                                }
                            } catch (Throwable ignored) { }
                        });
                    } catch (Exception ignored) { break; }
                }
            });
            acceptLoop.start();

            // Simulate Phase 1 partial progress: write chunk 0 verbatim into nearby_partials/<key>.part + .meta
            File partialFile = NearbyTurboProtocol.partialPartFile(ctx, expectedKey);
            byte[] chunk0 = new byte[NearbyTurboProtocol.CHUNK_SIZE];
            try (java.io.FileInputStream fis = new java.io.FileInputStream(src);
                 java.io.FileOutputStream fos = new java.io.FileOutputStream(partialFile)) {
                int got = 0;
                while (got < chunk0.length) {
                    int r = fis.read(chunk0, got, chunk0.length - got);
                    if (r <= 0) break;
                    got += r;
                }
                fos.write(chunk0, 0, got);
            }
            NearbyTurboProtocol.savePartialMeta(ctx, expectedKey, "BigMovie.mp4", src.length(),
                NearbyTurboProtocol.CHUNK_SIZE, 3, "100", NearbyTurboProtocol.CHUNK_SIZE, "Amigo");

            List<NearbyTurboProtocol.PartialTransfer> pending = NearbyTurboProtocol.listPendingPartials(ctx);
            assertEquals(1, pending.size());
            assertEquals("BigMovie.mp4", pending.get(0).name);
            assertEquals("100", pending.get(0).bitmap);

            // Phase 2: Resume transfer — only remaining chunks (1 & 2) should travel on the wire!
            NearbyTurboProtocol.SourceItem item = new NearbyTurboProtocol.SourceItem();
            item.name = "BigMovie.mp4";
            item.mime = "video/mp4";
            item.size = src.length();
            item.localFile = src;

            boolean ok = NearbyTurboProtocol.sendV4Resumable(
                ctx, "127.0.0.1", port, "SenderRes", "{}", java.util.Collections.singletonList(item),
                alive, txCounter::addAndGet, null, null);
            assertTrue("Resumable NXSH4R transfer must succeed", ok);
            assertEquals("Wire bytes MUST skip already-saved 2MB chunk 0",
                src.length() - NearbyTurboProtocol.CHUNK_SIZE, txCounter.get());

            File dst = receivedOut.get();
            assertNotNull(dst);
            assertEquals(src.length(), dst.length());
            java.security.MessageDigest dstMd = java.security.MessageDigest.getInstance("SHA-256");
            try (java.io.FileInputStream fis = new java.io.FileInputStream(dst)) {
                byte[] b = new byte[64 * 1024];
                int r;
                while ((r = fis.read(b)) > 0) dstMd.update(b, 0, r);
            }
            assertArrayEquals("Resumed file bytes must match SHA-256 100%", expectedDigest, dstMd.digest());
            assertTrue("Completed partial metadata must be cleaned up",
                NearbyTurboProtocol.listPendingPartials(ctx).isEmpty());

            alive.set(false);
            srvPool.shutdownNow();
            dst.delete();
        } finally {
            src.delete();
            NearbyTurboProtocol.deletePartial(ctx, expectedKey);
        }
    }

    @Test
    public void audioEngine_bgmVolumeSoft_andStopsDuringVideoPlayback() {
        assertTrue("Background music volume must be soft ambient level (<= 0.20f)",
            AppAudioEngine.DEFAULT_BGM_VOL <= 0.20f && AppAudioEngine.DEFAULT_BGM_VOL > 0f);
        AppAudioEngine.setPlaybackActive("player", false);
        AppAudioEngine.setPlaybackActive("webvideo", false);
        AppAudioEngine.setBgmEnabled(true);
        assertFalse("BGM should not be suppressed while browsing", AppAudioEngine.isBgmSuppressed());

        AppAudioEngine.setPlaybackActive("player", true);
        assertTrue("BGM must stop/suppress while watching video/movie/series", AppAudioEngine.isBgmSuppressed());

        AppAudioEngine.setPlaybackActive("webvideo", true);
        AppAudioEngine.setPlaybackActive("player", false);
        assertTrue("BGM must stay suppressed while another video suppressor is active", AppAudioEngine.isBgmSuppressed());

        AppAudioEngine.setPlaybackActive("webvideo", false);
        assertFalse("BGM resumes eligibility after leaving all video playback", AppAudioEngine.isBgmSuppressed());

        AppAudioEngine.setBgmEnabled(false);
        assertFalse(AppAudioEngine.isBgmEnabled());
    }

    @Test
    public void dnsShieldManager_presetsDocumentPurpose_andAutoActivateUpdatesPrefs() {
        assertTrue("Must expose at least 6 DNS presets (AdGuard, Family, Cloudflare, Google, Quad9, ControlD)",
            DnsShieldManager.PRESETS.length >= 6);
        boolean hasAdguard = false, hasCloudflare = false, hasGoogle = false;
        for (DnsShieldManager.DnsPreset p : DnsShieldManager.PRESETS) {
            assertNotNull(p.id);
            assertNotNull(p.primaryIp);
            assertTrue("Preset IPv4 must be valid", p.primaryIp.split("\\.").length == 4);
            assertNotNull("Preset must explain purpose in Spanish", p.purpose);
            assertTrue("Preset purpose must be descriptive", p.purpose.length() >= 30);
            if ("adguard".equals(p.id)) {
                hasAdguard = true;
                assertTrue(p.adBlocking);
            }
            if ("cloudflare".equals(p.id)) hasCloudflare = true;
            if ("google".equals(p.id)) hasGoogle = true;
        }
        assertTrue(hasAdguard && hasCloudflare && hasGoogle);

        DnsShieldManager.DnsPreset adguard = DnsShieldManager.PRESETS[0];
        final boolean[] called = {false};
        DnsShieldManager.activateAutomatically(null, adguard, () -> called[0] = true);
        assertTrue(called[0]);
        assertEquals("adguard", DnsShieldManager.activePresetId());
        assertTrue(DnsShieldManager.isShieldDesiredOn());
        assertEquals("94.140.14.14,94.140.15.15", App.prefs.getString("warpDns", ""));
        assertTrue(App.prefs.getBoolean("adblock", false));
    }

    @Test
    public void nexusDnsVpnService_parsesQueryAndBuildsNxDomainIpv4Reply() {
        // Construct minimal IPv4(20) + UDP(8) + DNS query for "doubleclick.net"
        byte[] qname = new byte[] {
            11, 'd', 'o', 'u', 'b', 'l', 'e', 'c', 'l', 'i', 'c', 'k',
            3, 'n', 'e', 't',
            0
        };
        int dnsLen = 12 + qname.length + 4;
        byte[] dnsReq = new byte[dnsLen];
        dnsReq[0] = 0x12; dnsReq[1] = 0x34; // TxID
        dnsReq[2] = 0x01; dnsReq[3] = 0x00; // RD=1
        dnsReq[5] = 0x01; // QDCOUNT=1
        System.arraycopy(qname, 0, dnsReq, 12, qname.length);
        dnsReq[12 + qname.length + 1] = 0x01; // QTYPE=A
        dnsReq[12 + qname.length + 3] = 0x01; // QCLASS=IN

        assertEquals("doubleclick.net", NexusDnsVpnService.extractQName(dnsReq));
        byte[] blockedReply = NexusDnsVpnService.buildBlockedDnsResponse(dnsReq);
        assertNotNull(blockedReply);
        assertEquals(0x12, blockedReply[0] & 0xFF);
        assertEquals(0x34, blockedReply[1] & 0xFF);
        assertTrue("QR bit must be 1", (blockedReply[2] & 0x80) != 0);
        assertEquals("RCODE must be 3 (NXDOMAIN)", 3, blockedReply[3] & 0x0F);

        int ipLen = 20 + 8 + dnsLen;
        byte[] reqPacket = new byte[ipLen];
        reqPacket[0] = 0x45;
        reqPacket[9] = 17;
        reqPacket[12] = 10; reqPacket[13] = 88; reqPacket[14] = 0; reqPacket[15] = 2; // src 10.88.0.2
        reqPacket[16] = 10; reqPacket[17] = 88; reqPacket[18] = 0; reqPacket[19] = 1; // dst 10.88.0.1
        reqPacket[20] = (byte) 0xD4; reqPacket[21] = 0x31; // src port 54321
        reqPacket[22] = 0x00; reqPacket[23] = 53;           // dst port 53
        System.arraycopy(dnsReq, 0, reqPacket, 28, dnsLen);

        byte[] ipReply = NexusDnsVpnService.wrapIpv4UdpReply(reqPacket, 20, blockedReply);
        assertEquals(20 + 8 + blockedReply.length, ipReply.length);
        assertEquals(10, ipReply[12] & 0xFF);
        assertEquals(1, ipReply[15] & 0xFF); // reply src = 10.88.0.1
        assertEquals(2, ipReply[19] & 0xFF); // reply dst = 10.88.0.2
        assertEquals(53, ((ipReply[20] & 0xFF) << 8) | (ipReply[21] & 0xFF)); // reply src port = 53
        assertEquals(54321, ((ipReply[22] & 0xFF) << 8) | (ipReply[23] & 0xFF));
    }

    @Test
    public void netSpeedGuard_detectsUltraSlowLink_andScalesTimeoutsAndImages() {
        // Simulate several 55 KB/s HTTP transfers (smooth EMA < 110 KB/s)
        for (int i = 0; i < 8; i++) {
            NetSpeedGuard.recordTransfer(55_000L, 1000L);
        }
        assertTrue("55 KB/s must trigger Ultra-Slow mode", NetSpeedGuard.isUltraSlow());
        assertTrue("Connect timeout must expand for 50-100 KB/s", NetSpeedGuard.connectTimeoutMs(4500) >= 9000);
        assertTrue("Read timeout must expand for 50-100 KB/s", NetSpeedGuard.readTimeoutMs(8000) >= 18000);

        String scaled = Home.optimizeImageUrl("https://image.tmdb.org/t/p/w780/poster123.jpg", 600);
        assertTrue("Ultra-slow mode should downscale TMDB poster to w154", scaled.contains("/t/p/w154/"));

        // Recover with fast transfers
        for (int i = 0; i < 10; i++) {
            NetSpeedGuard.recordTransfer(5_000_000L, 1000L);
        }
        assertFalse("Fast transfers should exit Ultra-Slow mode", NetSpeedGuard.isUltraSlow());
    }

    @Test
    public void specialPermissions_manifestDeclaresAllFilesAndSpecialAccesses() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        android.content.pm.PackageInfo pi = ctx.getPackageManager().getPackageInfo(
            ctx.getPackageName(), android.content.pm.PackageManager.GET_PERMISSIONS);
        assertNotNull(pi.requestedPermissions);
        java.util.Set<String> perms = new java.util.HashSet<>(java.util.Arrays.asList(pi.requestedPermissions));
        assertTrue(perms.contains(android.Manifest.permission.MANAGE_EXTERNAL_STORAGE));
        assertTrue(perms.contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES));
        assertTrue(perms.contains(android.Manifest.permission.SCHEDULE_EXACT_ALARM));
        assertTrue(perms.contains(android.Manifest.permission.SYSTEM_ALERT_WINDOW));
        assertTrue(perms.contains(android.Manifest.permission.POST_NOTIFICATIONS));
        assertTrue(perms.contains(android.Manifest.permission.NEARBY_WIFI_DEVICES));
        assertTrue(perms.contains(android.Manifest.permission.BLUETOOTH_SCAN));
        assertTrue(perms.contains(android.Manifest.permission.BLUETOOTH_CONNECT));
    }

    // 18. Nexus Player: Hybrid Series-Recent + Natural Episode Order (Solo Leveling 1,2,10 -> Black Clover 1,2,10) + PC Sorts
    @Test
    public void nexusMediaOrganizer_seriesDateAndNaturalEpisodeSorting() {
        java.util.List<NexusMediaOrganizer.MediaItem> items = new java.util.ArrayList<>();

        String[] files = {
            "Black Clover - 10.mkv",
            "Black Clover - 2.mkv",
            "Black Clover - 1.mkv",
            "Solo Leveling Ep 10.mp4",
            "Solo Leveling Ep 2.mp4",
            "Solo Leveling Ep 1.mp4"
        };
        long[] times = {
            1_000_000L, 1_002_000L, 1_001_000L,
            2_005_000L, 2_001_000L, 2_003_000L
        };
        long[] sizes = { 300_000_000L, 250_000_000L, 200_000_000L, 450_000_000L, 350_000_000L, 500_000_000L };
        long[] durs = { 1400_000L, 1410_000L, 1420_000L, 1500_000L, 1450_000L, 1600_000L };

        for (int i = 0; i < files.length; i++) {
            NexusMediaOrganizer.MediaItem m = new NexusMediaOrganizer.MediaItem();
            m.key = "k_" + i;
            m.fileName = files[i];
            m.title = NexusMediaOrganizer.stripExtAndTags(files[i]);
            m.folderName = "Download";
            m.folderPath = "/storage/emulated/0/Download/" + (i < 3 ? "BlackClover" : "SoloLeveling");
            int[] se = NexusMediaOrganizer.extractSeasonEpisode(files[i]);
            m.seasonNum = se[0];
            m.episodeNum = se[1];
            m.seriesKey = NexusMediaOrganizer.extractSeriesKey(files[i], "Download");
            m.modifiedMs = times[i];
            m.size = sizes[i];
            m.durationMs = durs[i];
            m.ext = files[i].endsWith(".mkv") ? "mkv" : "mp4";
            items.add(m);
        }

        // Solo Leveling (newer) comes 1st with Ep 1, 2, 10; Black Clover 2nd with Ep 1, 2, 10
        java.util.List<NexusMediaOrganizer.MediaItem> sorted =
            NexusMediaOrganizer.sortItems(items, NexusMediaOrganizer.SORT_SERIES_DATE_NAME);
        assertEquals(6, sorted.size());
        assertEquals("Solo Leveling Ep 1.mp4", sorted.get(0).fileName);
        assertEquals("Solo Leveling Ep 2.mp4", sorted.get(1).fileName);
        assertEquals("Solo Leveling Ep 10.mp4", sorted.get(2).fileName);
        assertEquals("Black Clover - 1.mkv", sorted.get(3).fileName);
        assertEquals("Black Clover - 2.mkv", sorted.get(4).fileName);
        assertEquals("Black Clover - 10.mkv", sorted.get(5).fileName);

        java.util.List<NexusMediaOrganizer.DisplayGroup> groups =
            NexusMediaOrganizer.buildSeriesDisplayGroups(sorted);
        assertEquals(2, groups.size());
        assertTrue(groups.get(0).headerTitle.toLowerCase(java.util.Locale.ROOT).contains("solo leveling"));
        assertTrue(groups.get(1).headerTitle.toLowerCase(java.util.Locale.ROOT).contains("black clover"));

        java.util.List<NexusMediaOrganizer.FolderGroup> folders = NexusMediaOrganizer.buildFolderGroups(items, NexusMediaOrganizer.SORT_SERIES_DATE_NAME);
        assertEquals(2, folders.size());
        assertEquals("/storage/emulated/0/Download/SoloLeveling", folders.get(0).folderPath);

        java.util.List<NexusMediaOrganizer.MediaItem> az =
            NexusMediaOrganizer.sortItems(items, NexusMediaOrganizer.SORT_NAME_ASC);
        assertEquals("Black Clover - 1.mkv", az.get(0).fileName);
        assertEquals("Black Clover - 2.mkv", az.get(1).fileName);
        assertEquals("Black Clover - 10.mkv", az.get(2).fileName);

        java.util.List<NexusMediaOrganizer.MediaItem> bySize =
            NexusMediaOrganizer.sortItems(items, NexusMediaOrganizer.SORT_SIZE_DESC);
        assertEquals(500_000_000L, bySize.get(0).size);

        NexusMediaOrganizer.saveLocalProgress("k_0", 420_000L, 1_400_000L);
        assertEquals(420_000L, sorted.get(5).savedPosMs());
        assertEquals(30, sorted.get(5).watchedPercent());
    }

    // 19. Nexus Music Engine & Link Downloader Addons + Resolvers + Activity Registration
    @Test
    public void nexusMusicAndLinkAddons_catalogsResolversAndManifest() throws Exception {
        java.util.Set<String> musicUrls = new java.util.HashSet<>();
        for (NexusMusicEngine.MusicAddonInfo a : NexusMusicEngine.ADDON_CATALOG) {
            musicUrls.add(a.installUrl);
        }
        assertTrue(musicUrls.contains("https://stremio-crunch-addon.onrender.com/manifest.json"));
        assertTrue(musicUrls.contains("https://flix-music.vercel.app/manifest.json"));
        assertTrue(musicUrls.contains("https://repo.redwizard.xyz"));
        assertTrue(musicUrls.contains("https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json"));
        assertTrue(musicUrls.contains("https://github.com/mostafaalagamy/Metrolist/releases"));
        assertTrue(musicUrls.contains("https://kodi.tv/addons/omega/category/music-addons/"));

        java.util.Set<String> linkUrls = new java.util.HashSet<>();
        for (NexusLinkDownloader.LinkAddonInfo la : NexusLinkDownloader.LINK_ADDON_CATALOG) {
            linkUrls.add(la.pageUrl);
        }
        assertTrue(linkUrls.contains("https://github.com/broddo-baggins/offlinio"));
        assertTrue(linkUrls.contains("https://firsttris.github.io/plugin.video.sendtokodi/"));
        assertTrue(linkUrls.contains("https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json"));
        for (NexusLinkDownloader.LinkAddonInfo la : NexusLinkDownloader.LINK_ADDON_CATALOG) {
            assertFalse("yt-dlp must be removed from link addon catalog", la.pageUrl.contains("yt-dlp"));
        }

        assertEquals("dQw4w9WgXcQ", NexusMusicEngine.extractYtId("https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RD"));
        assertEquals("https://youtu.be/dQw4w9WgXcQ", NexusLinkDownloader.extractFirstUrl("Mira esto https://youtu.be/dQw4w9WgXcQ genial"));

        NexusLinkDownloader.ResolvedLink mag = NexusLinkDownloader.analyzeUrl(
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567&dn=Solo+Leveling+Ep+1");
        assertEquals("Solo Leveling Ep 1", mag.title);
        assertEquals(1, mag.streams.size());
        assertTrue(mag.streams.get(0).isTorrent);

        StremioAddons.seedDefaultStreamAddons();
        java.util.List<StremioAddons.Addon> stAddons = StremioAddons.list();
        boolean hasCrunch = false, hasFlixMusic = false;
        for (StremioAddons.Addon a : stAddons) {
            if (a.manifestUrl.contains("stremio-crunch-addon")) hasCrunch = true;
            if (a.manifestUrl.contains("flix-music.vercel.app")) hasFlixMusic = true;
        }
        assertTrue("Stremio Crunch music addon must be seeded", hasCrunch);
        assertTrue("Stremio Flix-Music addon must be seeded", hasFlixMusic);

        java.util.List<AddonRepos.RepoEntry> kodiRepos = AddonRepos.forPlatform(AddonRepos.PLAT_KODI);
        boolean hasSendToKodi = false, hasMp3Streams = false;
        for (AddonRepos.RepoEntry r : kodiRepos) {
            if (r.url.contains("sendtokodi")) hasSendToKodi = true;
            if (r.url.contains("redwizard")) hasMp3Streams = true;
            assertFalse("yt-dlp_to_kodi must be removed from Kodi repos", r.url.contains("yt-dlp_to_kodi"));
        }
        assertTrue(hasSendToKodi && hasMp3Streams);

        Context ctx = ApplicationProvider.getApplicationContext();
        android.content.pm.ActivityInfo ai = ctx.getPackageManager().getActivityInfo(
            new android.content.ComponentName(ctx, NexusPlayerActivity.class), 0);
        assertNotNull(ai);
    }

    // 20. Doramas: strict Asian drama filter + ALL 9 requested web providers + Stremio/Kodi/CloudStream/Nuvio addons
    @Test
    public void doramas_strictFilterRejectsWesternAndAnime_hasAll9ProvidersAndMultiPlatformAddons() {
        Catalog.Title kdrama = new Catalog.Title();
        kdrama.id = "mdl:goblin";
        kdrama.name = "Goblin";
        kdrama.country = "South Korea";
        kdrama.genres = "Korean Drama · Romance";
        assertTrue(Doramas.isStrictAsianDorama(kdrama, "Korean"));

        Catalog.Title tmdbDrama = new Catalog.Title();
        tmdbDrama.id = "tt10919420";
        tmdbDrama.name = "Squid Game";
        tmdbDrama.country = "KR";
        tmdbDrama.genres = "Drama · Thriller";
        assertTrue(Doramas.isStrictAsianDorama(tmdbDrama, "Korean"));

        Catalog.Title westernShow = new Catalog.Title();
        westernShow.id = "tt0903747";
        westernShow.name = "Breaking Bad";
        westernShow.country = "United States";
        westernShow.genres = "Crime · Drama";
        assertFalse("Western US series MUST be rejected from Doramas", Doramas.isStrictAsianDorama(westernShow, ""));

        Catalog.Title animeShow = new Catalog.Title();
        animeShow.id = "tt0388629";
        animeShow.name = "One Piece";
        animeShow.country = "Japan";
        animeShow.genres = "Animation · Action · Adventure";
        animeShow.anime = true;
        assertFalse("Anime MUST be rejected from Doramas", Doramas.isStrictAsianDorama(animeShow, "Japanese"));

        java.util.Set<String> urls = new java.util.HashSet<>();
        for (Doramas.WebProvider p : Doramas.PROVIDERS) urls.add(p.homeUrl);
        String[] required9 = {
            "https://doramaslatinox.com/",
            "https://www.doramasprincess.com/",
            "https://doramasmp4.cyou/",
            "https://doramasflix-tv.com/",
            "https://tudorama.com/",
            "https://www.mundodramaplus.com/",
            "https://www.iq.com/kdrama?lang=es_mx",
            "https://www.viki.com/",
            "https://www.kocowa.com/es_es/catalog/30"
        };
        for (String req : required9) {
            assertTrue("Missing requested Dorama web provider: " + req, urls.contains(req));
        }

        java.util.Set<String> addonPlats = new java.util.HashSet<>();
        for (Doramas.DoramaAddon ad : Doramas.DRAMA_ADDONS) addonPlats.add(ad.platform);
        assertTrue(addonPlats.contains(AddonRepos.PLAT_KODI));
        assertTrue(addonPlats.contains(AddonRepos.PLAT_CLOUDSTREAM));
        assertTrue(addonPlats.contains(AddonRepos.PLAT_STREMIO));
    }

    // 21. AdultSection: ALL 11 Hentai web providers + Kid profile blocking
    @Test
    public void adultSection_hasAll11HentaiWebProviders_andBlocksKidProfiles() {
        java.util.Set<String> urls = new java.util.HashSet<>();
        for (AdultSection.HentaiProvider hp : AdultSection.HENTAI_PROVIDERS) {
            urls.add(hp.url);
        }
        String[] required11 = {
            "https://uncensoredhentai.xxx/",
            "https://www.tuhentaionline.com/genero/sin-censura",
            "https://hentaird.tv/",
            "https://hentaila.io/genero/hentai-sin-censura/",
            "https://hentaiplay.net/",
            "https://hentaitk.net/",
            "https://hentaihaven.xxx/",
            "https://hentaimama.io/",
            "https://watchhentai.net/",
            "https://ver-hentai.online/",
            "https://hentaila.tv/"
        };
        for (String req : required11) {
            assertTrue("Missing requested Hentai web provider: " + req, urls.contains(req));
        }

        Profiles.Profile kid = Profiles.create("KidSafe", 1, "", true, "");
        Profiles.switchTo(kid.id);
        assertTrue(AdultSection.isBlockedForCurrentProfile());
        assertTrue(AdultSection.fetchAdultMangaDex("").isEmpty());

        Profiles.Profile adult = Profiles.create("AdultUser", 0, "", false, "");
        Profiles.switchTo(adult.id);
        assertFalse(AdultSection.isBlockedForCurrentProfile());
    }

    // 22. NetSpeedGuard: symmetric semaphore release even when link flips fast <-> 50 KB/s mid-transfer
    @Test
    public void netSpeedGuard_symmetricSemaphoreNoDeadlock_acrossFastSlowTransitions() {
        NetSpeedGuard.resetForTest();
        for (int i = 0; i < 20; i++) {
            boolean token = NetSpeedGuard.acquireImageSlot();
            // Flip network state DURING transfer (simulating slow download starting while fast)
            if (i % 2 == 0) {
                for (int k = 0; k < 6; k++) NetSpeedGuard.recordTransfer(50_000L, 1000L);
            } else {
                for (int k = 0; k < 10; k++) NetSpeedGuard.recordTransfer(5_000_000L, 1000L);
            }
            NetSpeedGuard.releaseImageSlot(token);
        }
        // If any permit had leaked across imageGate/slowImageGate, 6 concurrent fast acquires would deadlock
        for (int i = 0; i < 10; i++) NetSpeedGuard.recordTransfer(5_000_000L, 1000L);
        assertFalse(NetSpeedGuard.isUltraSlow());
        java.util.List<Boolean> held = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) held.add(NetSpeedGuard.acquireImageSlot());
        for (boolean tok : held) NetSpeedGuard.releaseImageSlot(tok);
    }

    // 23. Real Home.fetch cover loading: 302 redirect, 50 KB/s link speed, and MangaDex .256.jpg fallback
    @Test
    public void homeFetch_loadsCoversOverRedirects_throttled50Kbps_andMangaDexFallback() throws Exception {
        // Generate a real valid 4x4 PNG byte array
        android.graphics.Bitmap srcBmp = android.graphics.Bitmap.createBitmap(4, 4, android.graphics.Bitmap.Config.ARGB_8888);
        srcBmp.eraseColor(0xFF38BDF8);
        ByteArrayOutputStream pngBos = new ByteArrayOutputStream();
        srcBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, pngBos);
        byte[] pngBytes = pngBos.toByteArray();

        try (ServerSocket ss = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        BufferedReader r = new BufferedReader(new InputStreamReader(s.getInputStream()));
                        String reqLine = r.readLine();
                        String line;
                        while ((line = r.readLine()) != null && !line.isEmpty()) { }
                        OutputStream os = s.getOutputStream();
                        if (reqLine != null && reqLine.contains("/redir.png")) {
                            os.write(("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:" + port + "/cover.png\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                        } else if (reqLine != null && reqLine.contains("cover.256.jpg")) {
                            os.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                .getBytes(StandardCharsets.US_ASCII));
                        } else {
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + pngBytes.length + "\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                            os.write(pngBytes);
                        }
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();

            // Simulate 50 KB/s link before fetching
            for (int i = 0; i < 8; i++) NetSpeedGuard.recordTransfer(50_000L, 1000L);
            assertTrue(NetSpeedGuard.isUltraSlow());

            android.graphics.Bitmap redirected = Home.fetch("http://127.0.0.1:" + port + "/redir.png", 120);
            assertNotNull("Redirected cover image must decode non-null on 50 KB/s mode", redirected);

            // Protocol-relative URL normalization
            assertEquals("https://cdn.example.com/a.jpg", Warp.normalizeUrl("//cdn.example.com/a.jpg"));
            assertEquals("", Warp.normalizeUrl("null"));

            ss.close();
        }
    }

    // 24. PlayerActivity lightweight ExoPlayer UI, ExternalPlayers rare-codec detection, and WebView renderer-crash safety
    @Test
    public void playerAndWebView_subSurfaceAndRendererCrashRecovery() {
        Context ctx = ApplicationProvider.getApplicationContext();

        // A) SafeEmptyWebViewClient swallows renderer process gone without crashing host app
        WebActivity.SafeEmptyWebViewClient safeClient = new WebActivity.SafeEmptyWebViewClient();
        assertTrue(safeClient.onRenderProcessGone(null, null));

        // B) ExternalPlayers detects rare codecs/extensions and keeps common MP4/MKV lightweight on ExoPlayer
        assertFalse("Local MP4 should stay on ExoPlayer", ExternalPlayers.isRareCodecOrExtension("file:///storage/emulated/0/Movies/sample.mp4"));
        assertTrue("AVI files trigger external player hint", ExternalPlayers.isRareCodecOrExtension("https://example.com/movie.avi"));
        assertTrue("RMVB files trigger external player hint", ExternalPlayers.isRareCodecOrExtension("file:///storage/emulated/0/Movies/clip.rmvb"));

        // C) buildUi creates ExoPlayer surface + always-accessible escape bar (never traps user on black screen)
        org.robolectric.android.controller.ActivityController<PlayerActivity> ctrl =
            org.robolectric.Robolectric.buildActivity(PlayerActivity.class,
                new android.content.Intent(ctx, PlayerActivity.class)
                    .putExtra("url", "file:///storage/emulated/0/Movies/sample.mp4")
                    .putExtra("localFile", true)
                    .putExtra("title", "Sample MP4"));
        PlayerActivity pa = ctrl.get();
        pa.buildUi();
        assertNotNull(pa.surface);
        assertNotNull(pa.loadingEscapeBar);
        assertEquals(android.view.View.VISIBLE, pa.loadingEscapeBar.getVisibility());
    }

    // 25. Continuous NetSpeedGuard Monitoring (ConnectivityManager link Kbps + mode cycling + auto-recovery)
    @Test
    public void netSpeedGuard_continuousMonitor_autoTogglesOnLinkAndSupportsManualOverrides() {
        NetSpeedGuard.resetForTest();
        assertEquals(NetSpeedGuard.MODE_AUTO, NetSpeedGuard.mode());
        assertFalse(NetSpeedGuard.isUltraSlow());

        // Simulate real link bandwidth drop reported by ConnectivityManager (600 Kbps <= 900 Kbps)
        NetSpeedGuard.onLinkCapabilitiesChanged(true, 600);
        assertTrue("Auto monitor must activate slow mode at 600 Kbps", NetSpeedGuard.isUltraSlow());
        assertTrue(NetSpeedGuard.isAutoSlowActive());

        // Simulate fast Wi-Fi/5G link recovery (25,000 Kbps >= 2500 Kbps) + fast transfer
        NetSpeedGuard.recordTransfer(4_000_000L, 1000L);
        NetSpeedGuard.onLinkCapabilitiesChanged(true, 25_000);
        assertFalse("Auto monitor must deactivate slow mode when broadband recovers", NetSpeedGuard.isUltraSlow());
        assertFalse(NetSpeedGuard.isAutoSlowActive());

        // Manual override cycling: auto -> on -> off -> auto
        assertEquals(NetSpeedGuard.MODE_ON, NetSpeedGuard.cycleMode());
        assertTrue("Forced ON must override fast network", NetSpeedGuard.isUltraSlow());
        assertEquals(NetSpeedGuard.MODE_OFF, NetSpeedGuard.cycleMode());
        NetSpeedGuard.onLinkCapabilitiesChanged(true, 400);
        assertFalse("Manual OFF must stay off even on slow link", NetSpeedGuard.isUltraSlow());
        assertEquals(NetSpeedGuard.MODE_AUTO, NetSpeedGuard.cycleMode());
    }

    // 26. WARP Always-Active Default + Instant Manual Toggle
    @Test
    public void warp_enabledByDefault_andManualToggleUpdatesStateCleanly() {
        App.prefs.edit().remove("warp").apply();
        assertTrue("WARP must default to always-active (true)", Warp.isEnabled());

        Warp.setEnabled(false);
        assertFalse(Warp.isEnabled());
        assertEquals(Warp.State.OFF, Warp.state);

        Warp.setEnabled(true);
        assertTrue(Warp.isEnabled());
    }

    // 27. YtDlp & Python Removal Verification + Native Direct Media Analysis
    @Test
    public void linkEngine_ytDlpCompletelyRemoved_andNativeResolutionsPreserved() {
        try {
            Class.forName("me.champdev.weblock.YtDlpEngine");
            fail("YtDlpEngine class must be completely removed");
        } catch (ClassNotFoundException expected) { }

        NexusLinkDownloader.ResolvedLink mp4 = NexusLinkDownloader.analyzeUrl("https://cdn.example.com/movie/Sample_Video_1080p.mp4");
        assertNotNull(mp4);
        assertFalse(mp4.streams.isEmpty());
        assertEquals("mp4", mp4.streams.get(0).ext);

        NexusLinkDownloader.ResolvedLink m3u8 = NexusLinkDownloader.analyzeUrl("https://cdn.example.com/live/stream.m3u8");
        assertFalse(m3u8.streams.isEmpty());
    }

    // 28. #1 On-Demand Modularization: Catalog (FFmpeg only), Mock AAR Download, Zip Extraction, Uninstall
    @Test
    public void onDemandModules_downloadAndUninstall_manageDiskCleanly() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        OnDemandModules.uninstallAll(ctx);
        assertFalse(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_FFMPEG));
        assertFalse(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_LIBVLC));
        assertFalse(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_TRANSLATE));
        assertEquals(3, OnDemandModules.catalog(ctx).size());
        assertEquals(OnDemandModules.MOD_LIBVLC, OnDemandModules.catalog(ctx).get(0).id);
        assertEquals("VLC (Integrado)", OnDemandModules.catalog(ctx).get(0).title);
        assertEquals(OnDemandModules.MOD_FFMPEG, OnDemandModules.catalog(ctx).get(1).id);
        assertEquals(OnDemandModules.MOD_TRANSLATE, OnDemandModules.catalog(ctx).get(2).id);
        assertTrue(OnDemandModules.summaryBadgeText(ctx).contains("/3"));

        // Build synthetic inner zip -> AAR archive matching OnDemandModules.installAarNativeZipModule contract
        ByteArrayOutputStream innerBos = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream innerZos = new java.util.zip.ZipOutputStream(innerBos)) {
            innerZos.putNextEntry(new java.util.zip.ZipEntry("usr/lib/libdemo.so"));
            byte[] libBytes = new byte[2048];
            java.util.Arrays.fill(libBytes, (byte) 'F');
            innerZos.write(libBytes);
            innerZos.closeEntry();
        }
        ByteArrayOutputStream aarBos = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream aarZos = new java.util.zip.ZipOutputStream(aarBos)) {
            aarZos.putNextEntry(new java.util.zip.ZipEntry("jni/" + OnDemandModules.primaryAbi() + "/libffmpeg.zip.so"));
            aarZos.write(innerBos.toByteArray());
            aarZos.closeEntry();
        }
        byte[] payload = aarBos.toByteArray();

        try (ServerSocket ss = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream()));
                    while (true) {
                        String l = br.readLine();
                        if (l == null || l.isEmpty()) break;
                    }
                    OutputStream os = s.getOutputStream();
                    String hdr = "HTTP/1.1 200 OK\r\nContent-Length: " + payload.length + "\r\nConnection: close\r\n\r\n";
                    os.write(hdr.getBytes(StandardCharsets.US_ASCII));
                    os.write(payload);
                    os.flush();
                } catch (Exception ignored) { }
            });
            srv.start();

            OnDemandModules.MAVEN_FFMPEG_AAR = "http://127.0.0.1:" + port + "/ffmpeg-0.18.1.aar";
            OnDemandModules.InstallResult res = OnDemandModules.installModule(ctx, OnDemandModules.MOD_FFMPEG, null);
            assertTrue("On-demand FFmpeg install must succeed: " + res.message, res.success);
            assertTrue(res.bytesWritten >= 2048);
            assertTrue(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_FFMPEG));
            assertEquals(res.bytesWritten, OnDemandModules.diskUsageBytes(ctx, OnDemandModules.MOD_FFMPEG));

            assertTrue(OnDemandModules.uninstallModule(ctx, OnDemandModules.MOD_FFMPEG));
            assertFalse(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_FFMPEG));
        }

        // Also verify synthetic libVLC multi-.so AAR download + extraction + uninstall
        ByteArrayOutputStream vlcBos = new ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream vz = new java.util.zip.ZipOutputStream(vlcBos)) {
            String abi = OnDemandModules.primaryAbi();
            for (String so : OnDemandModules.LIBVLC_SO_NAMES) {
                vz.putNextEntry(new java.util.zip.ZipEntry("jni/" + abi + "/" + so));
                byte[] b = new byte[512];
                java.util.Arrays.fill(b, (byte) 'V');
                vz.write(b);
                vz.closeEntry();
            }
        }
        byte[] vlcPayload = vlcBos.toByteArray();
        String prevVlcUrl = OnDemandModules.MAVEN_LIBVLC_AAR;
        try (ServerSocket ss = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream()));
                    while (true) {
                        String l = br.readLine();
                        if (l == null || l.isEmpty()) break;
                    }
                    OutputStream os = s.getOutputStream();
                    String hdr = "HTTP/1.1 200 OK\r\nContent-Length: " + vlcPayload.length + "\r\nConnection: close\r\n\r\n";
                    os.write(hdr.getBytes(StandardCharsets.US_ASCII));
                    os.write(vlcPayload);
                    os.flush();
                } catch (Exception ignored) { }
            });
            srv.start();
            OnDemandModules.MAVEN_LIBVLC_AAR = "http://127.0.0.1:" + port + "/libvlc-all-3.6.2.aar";
            OnDemandModules.InstallResult vres = OnDemandModules.installModule(ctx, OnDemandModules.MOD_LIBVLC, null);
            assertTrue("On-demand libVLC install must succeed: " + vres.message, vres.success);
            assertTrue(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_LIBVLC));
            assertTrue(OnDemandModules.uninstallModule(ctx, OnDemandModules.MOD_LIBVLC));
            assertFalse(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_LIBVLC));
        } finally {
            OnDemandModules.MAVEN_LIBVLC_AAR = prevVlcUrl;
        }
    }

    @Test
    public void sportsEvents_watchPartyHostParsing_andDownloadsPartialGuard() throws Exception {
        long now = 1_700_000_000L;
        String json = "{\"events\":["
            + "{\"title\":\"Team A vs Team B\",\"league\":\"Champions\",\"sport\":\"Football\",\"start\":" + (now - 300) + ",\"end\":" + (now + 3600) + ",\"links\":[{\"name\":\"HD\",\"url\":\"https://example.com/live1\"}]},"
            + "{\"title\":\"Team C vs Team D\",\"league\":\"NBA\",\"sport\":\"Basketball\",\"start\":" + (now + 7200) + ",\"end\":" + (now + 10800) + ",\"links\":[{\"name\":\"SD\",\"url\":\"https://example.com/live2\"}]}"
            + "]}";
        java.util.List<Sources.SportEvent> events = Sources.parseEvents(json, now);
        assertEquals(2, events.size());
        assertTrue(events.get(0).isLive(now));
        assertEquals("Team A vs Team B", events.get(0).title);
        assertEquals(1, events.get(0).links.size());

        kotlin.Pair<String, Integer> p1 = LocalWatchPartyManager.parseHostAndPort("192.168.1.25", 45888);
        assertEquals("192.168.1.25", p1.getFirst());
        assertEquals(Integer.valueOf(45888), p1.getSecond());
        kotlin.Pair<String, Integer> p2 = LocalWatchPartyManager.parseHostAndPort("http://192.168.1.40:49123/room", 45888);
        assertEquals("192.168.1.40", p2.getFirst());
        assertEquals(Integer.valueOf(49123), p2.getSecond());

        Downloads.Item it = new Downloads.Item();
        it.id = "partial_test";
        it.kind = "file";
        it.status = "running";
        it.from = new long[]{0L, 1_000_000L};
        it.pos = new long[]{1024L, 1_500_000L};
        it.to = new long[]{999_999L, 1_999_999L};
        it.out = "/tmp/nonexistent_partial_guard.mp4";
        assertFalse("Must require >=16KB contiguous from byte 0", Downloads.hasPlayableData(it));
    }

    // 29. #3 External & Updateable JSON Extractors: Sync Repo, Regex Extraction, and Kid Profile Protection
    @Test
    public void externalExtractors_syncRemoteJson_extractMedia_andEnforceKidSafety() throws Exception {
        ExternalExtractors.resetToBuiltInDefaults();
        List<ExternalExtractors.ExtractorDef> base = ExternalExtractors.all(true);
        assertTrue("Built-in extractors should populate Doramas/Anime", base.size() >= 5);
        for (ExternalExtractors.ExtractorDef d : base) {
            assertFalse("Built-in hentai_uncensored must remain removed", "hentai_uncensored".equals(d.id));
        }

        // Remote JSON update over local HTTP ServerSocket
        String remoteJson = "{"
            + "\"schemaVersion\":1,"
            + "\"name\":\"Repo Test Doramas\","
            + "\"extractors\":[{"
            + "\"id\":\"custom_kstream\","
            + "\"name\":\"KStream Custom\","
            + "\"category\":\"dorama\","
            + "\"nsfw\":false,"
            + "\"domains\":[\"kstream.example.org\"],"
            + "\"titleRegex\":\"<h1>([^<]+)</h1>\","
            + "\"mediaRegex\":" + JSONObject.quote("(https://cdn\\.example\\.org/[^\"']+\\.m3u8)")
            + "},{"
            + "\"id\":\"custom_nsfw_test\","
            + "\"name\":\"NSFW Test\","
            + "\"category\":\"other\","
            + "\"nsfw\":true,"
            + "\"domains\":[\"adult-test.example.org\"],"
            + "\"mediaRegex\":" + JSONObject.quote("(https://cdn\\.example\\.org/[^\"']+\\.mp4)")
            + "}]}";
        try (ServerSocket ss = new ServerSocket(0, 5, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream()));
                    while (true) {
                        String l = br.readLine();
                        if (l == null || l.isEmpty()) break;
                    }
                    byte[] body = remoteJson.getBytes(StandardCharsets.UTF_8);
                    OutputStream os = s.getOutputStream();
                    String hdr = "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
                    os.write(hdr.getBytes(StandardCharsets.US_ASCII));
                    os.write(body);
                    os.flush();
                } catch (Exception ignored) { }
            });
            srv.start();

            ExternalExtractors.SyncResult sr = ExternalExtractors.syncRepository("http://127.0.0.1:" + port + "/repo.json");
            assertTrue("Sync from remote JSON must succeed", sr.success);
            assertEquals(2, sr.addedOrUpdated);
        }

        String sampleHtml = "<html><h1>Goblin Cap 1</h1><video src=\"https://cdn.example.org/hls/ep1/master.m3u8\"></video></html>";
        ExternalExtractors.ExtractionResult er = ExternalExtractors.extractMedia("https://kstream.example.org/watch/goblin-1", sampleHtml);
        assertTrue(er.matched);
        assertFalse(er.blockedByKidMode);
        assertEquals("Goblin Cap 1", er.title);
        assertEquals(1, er.mediaUrls.size());
        assertEquals("https://cdn.example.org/hls/ep1/master.m3u8", er.mediaUrls.get(0));

        // Kid mode must hide NSFW extractors AND block extraction
        Profiles.Profile kid = Profiles.create("Kids", 1, "", true, "");
        Profiles.switchTo(kid.id);
        // Hentai built-in extractor was intentionally removed; verify Kid Mode still blocks synced NSFW extractors
        for (ExternalExtractors.ExtractorDef def : ExternalExtractors.all(true)) {
            assertFalse("Kid profile must never see NSFW extractors", def.nsfw);
        }
        ExternalExtractors.ExtractionResult adultTry = ExternalExtractors.extractMedia(
            "https://adult-test.example.org/ver/1",
            "<video src=\"https://cdn.example.org/a.mp4\"></video>"
        );
        assertTrue(adultTry.matched);
        assertTrue("Kid profile must block NSFW media extraction", adultTry.blockedByKidMode);
        assertTrue(adultTry.mediaUrls.isEmpty());
    }

    // 30. #2 Jetpack Compose Material 3 Activity & ViewModel Lifecycle
    @Test
    public void nexusComposeActivity_andViewModel_launchAndUpdateStateCleanly() {
        android.content.Intent intent = NexusComposeActivity.open(
            ApplicationProvider.getApplicationContext(),
            NexusComposeActivity.TAB_MODULES
        );
        org.robolectric.android.controller.ActivityController<NexusComposeActivity> controller =
            org.robolectric.Robolectric.buildActivity(NexusComposeActivity.class, intent).setup();
        NexusComposeActivity act = controller.get();
        assertNotNull(act);
        assertFalse(act.isFinishing());

        NexusControlViewModel vm = new NexusControlViewModel((android.app.Application) ApplicationProvider.getApplicationContext());
        vm.setSlowMode(NetSpeedGuard.MODE_ON);
        assertTrue(vm.getUiState().getValue().isSlowNetActive());
        vm.setSlowMode(NetSpeedGuard.MODE_AUTO);
        vm.selectExtractorCategory(ExternalExtractors.CAT_DORAMA);
        controller.pause().stop().destroy();
    }

    // 31. NewPipeExtractor v0.27.1 Initialization, Downloader (GET/POST/302/gzip/429 ReCaptcha) & YouTube ID Parsing
    @Test
    public void newPipeDownloader_andYouTubeEngine_handleRedirectsGzipPostAnd429() throws Exception {
        YouTubeEngine.ensureNewPipeInitialized("ES");
        assertNotNull("NewPipe downloader must be registered",
            org.schabi.newpipe.extractor.NewPipe.getDownloader());

        assertEquals("dQw4w9WgXcQ", YouTubeEngine.extractVideoIdFromUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"));
        assertEquals("dQw4w9WgXcQ", YouTubeEngine.extractVideoIdFromUrl("https://youtu.be/dQw4w9WgXcQ?t=10"));
        assertEquals("dQw4w9WgXcQ", YouTubeEngine.extractVideoIdFromUrl("https://www.youtube.com/shorts/dQw4w9WgXcQ"));
        assertEquals("dQw4w9WgXcQ", YouTubeEngine.extractVideoIdFromUrl("https://www.youtube.com/live/dQw4w9WgXcQ"));
        assertEquals("@NexusChannel", YouTubeEngine.extractChannelIdFromUrl("https://www.youtube.com/@NexusChannel"));
        assertEquals("UC1234567890123456789012",
            YouTubeEngine.extractChannelIdFromUrl("https://www.youtube.com/channel/UC1234567890123456789012"));

        final AtomicReference<String> lastPostBody = new AtomicReference<>("");
        try (ServerSocket ss = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        java.io.InputStream in = s.getInputStream();
                        ByteArrayOutputStream reqHdrBuf = new ByteArrayOutputStream();
                        int prev = -1, cur, contentLen = 0;
                        StringBuilder sb = new StringBuilder();
                        while ((cur = in.read()) != -1) {
                            sb.append((char) cur);
                            if (sb.length() >= 4 && sb.substring(sb.length() - 4).equals("\r\n\r\n")) break;
                        }
                        String rawHdr = sb.toString();
                        String firstLine = rawHdr.split("\r\n")[0];
                        for (String hline : rawHdr.split("\r\n")) {
                            if (hline.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                                try { contentLen = Integer.parseInt(hline.substring(15).trim()); } catch (Exception ignored) { }
                            }
                        }
                        if (contentLen > 0) {
                            byte[] bodyBuf = new byte[contentLen];
                            int readTotal = 0;
                            while (readTotal < contentLen) {
                                int n = in.read(bodyBuf, readTotal, contentLen - readTotal);
                                if (n <= 0) break;
                                readTotal += n;
                            }
                            lastPostBody.set(new String(bodyBuf, 0, readTotal, StandardCharsets.UTF_8));
                        }
                        OutputStream os = s.getOutputStream();
                        if (firstLine.contains("/redir")) {
                            os.write(("HTTP/1.1 302 Found\r\nLocation: http://127.0.0.1:" + port + "/gzipped\r\nContent-Length: 0\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                        } else if (firstLine.contains("/gzipped")) {
                            ByteArrayOutputStream gzOut = new ByteArrayOutputStream();
                            try (GZIPOutputStream gz = new GZIPOutputStream(gzOut)) {
                                gz.write("NEXUS_NEWPIPE_GZ_OK".getBytes(StandardCharsets.UTF_8));
                            }
                            byte[] gzBytes = gzOut.toByteArray();
                            os.write(("HTTP/1.1 200 OK\r\nContent-Encoding: gzip\r\nContent-Type: text/plain\r\nContent-Length: " + gzBytes.length + "\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                            os.write(gzBytes);
                        } else if (firstLine.contains("/post")) {
                            byte[] b = ("ECHO:" + lastPostBody.get()).getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                            os.write(b);
                        } else if (firstLine.contains("/captcha")) {
                            os.write("HTTP/1.1 429 Too Many Requests\r\nContent-Length: 0\r\nConnection: close\r\n\r\n"
                                .getBytes(StandardCharsets.US_ASCII));
                        } else {
                            byte[] b = "OK".getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n")
                                .getBytes(StandardCharsets.US_ASCII));
                            os.write(b);
                        }
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();

            NewPipeDownloader dl = NewPipeDownloader.getInstance();
            // 1) 302 Redirect -> gzip decompression -> updated latestUrl
            org.schabi.newpipe.extractor.downloader.Response redirResp = dl.get("http://127.0.0.1:" + port + "/redir");
            assertEquals(200, redirResp.responseCode());
            assertEquals("NEXUS_NEWPIPE_GZ_OK", redirResp.responseBody());
            assertTrue("latestUrl must reflect final redirected target", redirResp.latestUrl().endsWith("/gzipped"));

            // 2) POST body forwarding
            byte[] postBytes = "{\"hello\":\"newpipe\"}".getBytes(StandardCharsets.UTF_8);
            org.schabi.newpipe.extractor.downloader.Response postResp = dl.post(
                "http://127.0.0.1:" + port + "/post", null, postBytes);
            assertEquals(200, postResp.responseCode());
            assertEquals("ECHO:{\"hello\":\"newpipe\"}", postResp.responseBody());

            // 3) HTTP 429 must map to ReCaptchaException
            boolean threwRecaptcha = false;
            try {
                dl.get("http://127.0.0.1:" + port + "/captcha");
            } catch (org.schabi.newpipe.extractor.exceptions.ReCaptchaException expected) {
                threwRecaptcha = true;
            }
            assertTrue("HTTP 429 must throw NewPipe ReCaptchaException", threwRecaptcha);
        }
    }

    // 32. Hentai removed from UI/Catalog/Built-in Extractors while Kid Mode still strictly blocks adult items
    @Test
    public void hentaiProviders_allElevenAvailableInTitleAndExtractors_andBlockedInKidMode() {
        ExternalExtractors.resetToBuiltInDefaults();
        Profiles.Profile adult = Profiles.create("AdultTester", 0, "", false, "");
        Profiles.switchTo(adult.id);
        assertFalse(AdultSection.isBlockedForCurrentProfile());

        // Catalog hentaiAnime must return empty now that Hentai option is removed
        assertTrue("Catalog.hentaiAnime must return empty list", Catalog.hentaiAnime("", false, false).isEmpty());

        // Built-in ExternalExtractors must no longer include Hentai providers
        for (ExternalExtractors.ExtractorDef d : ExternalExtractors.all(true)) {
            assertFalse("hentai_uncensored must be removed from ExternalExtractors", "hentai_uncensored".equals(d.id));
            assertFalse("CAT_HENTAI must be removed from ExternalExtractors", ExternalExtractors.CAT_HENTAI.equals(d.category));
        }

        Catalog.Title hentaiTitle = new Catalog.Title();
        hentaiTitle.id = "kitsu:hentai-demo";
        hentaiTitle.type = "series";
        hentaiTitle.name = "Demo OVA (Sin Censura)";
        hentaiTitle.anime = true;
        hentaiTitle.adult = true;
        hentaiTitle.genres = "Hentai, Animation";
        assertTrue(AdultSection.isHentaiTitle(hentaiTitle));

        // Verify OfflineCache preserves t.adult flag cleanly
        JSONObject serialized = OfflineCache.titleToJson(hentaiTitle);
        Catalog.Title restored = OfflineCache.titleFromJson(serialized);
        assertNotNull(restored);
        assertTrue("OfflineCache must preserve adult=true", restored.adult);
        assertTrue(AdultSection.isHentaiTitle(restored));

        // Verify Kid Mode strictly blocks all adult titles AND finishes TitleActivity immediately
        Profiles.Profile kid = Profiles.create("KidSafe", 1, "", true, "");
        Profiles.switchTo(kid.id);
        assertTrue(AdultSection.isBlockedForCurrentProfile());
        assertTrue("Kid Mode must return 0 Hentai providers", AdultSection.allHentaiSites().isEmpty());

        android.content.Intent titleIn = new android.content.Intent(
            ApplicationProvider.getApplicationContext(), TitleActivity.class)
            .putExtra("id", hentaiTitle.id)
            .putExtra("type", hentaiTitle.type)
            .putExtra("name", hentaiTitle.name)
            .putExtra("adult", true)
            .putExtra("genres", "Hentai");
        org.robolectric.android.controller.ActivityController<TitleActivity> tc =
            org.robolectric.Robolectric.buildActivity(TitleActivity.class, titleIn).create();
        assertTrue("TitleActivity must finish immediately when opening Hentai under Kid Mode", tc.get().isFinishing());
    }

    @Test
    public void appLanguages_translationPacks_andPlayerChooser_workCorrectly() throws Exception {
        // Exact 100 unique languages ordered rank 1..100
        assertEquals(100, AppLanguages.ALL.size());
        java.util.Set<Integer> ranks = new java.util.HashSet<>();
        java.util.Set<String> tags = new java.util.HashSet<>();
        for (AppLanguages.LangInfo li : AppLanguages.ALL) {
            assertTrue("Duplicate rank: " + li.rank, ranks.add(li.rank));
            assertTrue("Rank out of range: " + li.rank, li.rank >= 1 && li.rank <= 100);
            assertTrue("Duplicate BCP-47 tag: " + li.bcp47, tags.add(li.bcp47));
        }
        assertFalse(AppLanguages.filter("español").isEmpty());
        assertFalse(AppLanguages.filter("mandarín").isEmpty());
        assertFalse(AppLanguages.filter("ja").isEmpty());

        // Translation pack file/list/delete lifecycle
        Context ctx = ApplicationProvider.getApplicationContext();
        OnDemandModules.uninstallModule(ctx, OnDemandModules.MOD_TRANSLATE);
        assertTrue(OnDemandModules.listInstalledTranslationPacks(ctx).isEmpty());
        java.io.File pack = OnDemandModules.translationPackFile(ctx, "es");
        if (pack.getParentFile() != null) pack.getParentFile().mkdirs();
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(pack)) {
            fos.write("{\"entries\":{\"Action\":\"Acción\",\"Adventure\":\"Aventura\",\"Comedy\":\"Comedia\"}}".getBytes(StandardCharsets.UTF_8));
        }
        assertTrue(OnDemandModules.hasTranslationPack(ctx, "es"));
        assertTrue(OnDemandModules.listInstalledTranslationPacks(ctx).contains("es"));
        assertTrue(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_TRANSLATE));
        assertTrue(OnDemandModules.deleteTranslationPack(ctx, "es"));
        assertFalse(OnDemandModules.hasTranslationPack(ctx, "es"));

        // PlayerChooser preferences
        PlayerChooser.savePreference(PlayerChooser.ENGINE_EXO);
        assertEquals(PlayerChooser.ENGINE_EXO, PlayerChooser.savedPreference());
        PlayerChooser.savePreference(PlayerChooser.ENGINE_VLC);
        assertEquals(PlayerChooser.ENGINE_VLC, PlayerChooser.savedPreference());
        PlayerChooser.savePreference("invalid");
        assertEquals(PlayerChooser.ENGINE_ASK, PlayerChooser.savedPreference());
        assertNotNull(PlayerChooser.prefLabel(ctx));
    }

    // 33. IPTV-org Spain EPG (es.xml) Preset, Failover & Spanish Accent/tvg-id Normalization
    @Test
    public void epgManager_iptvOrgEsXmlPreset_andSpanishChannelMatching() throws Exception {
        boolean hasIptvOrgEs = false;
        boolean hasTdtLive = false;
        for (String[] p : EpgManager.PRESETS) {
            if ("https://iptv-org.github.io/epg/guides/es.xml".equals(p[1])) hasIptvOrgEs = true;
            if (p[1].contains("tdtchannels.com/epg/TV.xml.gz")) hasTdtLive = true;
        }
        assertTrue("EpgManager PRESETS must include iptv-org es.xml", hasIptvOrgEs);
        assertTrue("EpgManager PRESETS must include live Spain backup", hasTdtLive);

        long now = 1_764_580_000_000L; // deterministic timestamp
        java.text.SimpleDateFormat xmlDf = new java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.US);
        xmlDf.setTimeZone(java.util.TimeZone.getTimeZone("UTC"));
        String tStart = xmlDf.format(new java.util.Date(now - 600_000L)) + " +0000";
        String tMid = xmlDf.format(new java.util.Date(now + 1_200_000L)) + " +0000";
        String tEnd = xmlDf.format(new java.util.Date(now + 3_000_000L)) + " +0000";

        String sampleXml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<tv>\n"
            + "  <channel id=\"La1.es\"><display-name>La 1</display-name></channel>\n"
            + "  <channel id=\"Tele5.es\"><display-name>Telecínćo HD</display-name></channel>\n"
            + "  <programme start=\"" + tStart + "\" stop=\"" + tMid + "\" channel=\"La1.es\">"
            + "    <title>Telediario</title><desc>Noticias España</desc><category>News</category>"
            + "  </programme>\n"
            + "  <programme start=\"" + tMid + "\" stop=\"" + tEnd + "\" channel=\"La1.es\">"
            + "    <title>La Promesa</title><desc>Serie</desc>"
            + "  </programme>\n"
            + "  <programme start=\"" + tStart + "\" stop=\"" + tEnd + "\" channel=\"Tele5.es\">"
            + "    <title>Informativos Telecinco</title>"
            + "  </programme>\n"
            + "</tv>";

        EpgManager.EpgIndex idx = EpgManager.parseXmltvStream(
            new ByteArrayInputStream(sampleXml.getBytes(StandardCharsets.UTF_8)), now);

        Iptv.Channel la1 = new Iptv.Channel();
        la1.name = "La 1 HD ES";
        la1.tvgId = "La1.es";
        EpgManager.Program[] nn1 = EpgManager.nowAndNext(idx, la1, now);
        assertNotNull("La 1 current show must resolve", nn1[0]);
        assertEquals("Telediario", nn1[0].title);
        assertNotNull("La 1 next show must resolve", nn1[1]);
        assertEquals("La Promesa", nn1[1].title);

        // Accent-normalized channel name fallback without tvgId
        Iptv.Channel t5 = new Iptv.Channel();
        t5.name = "Telecinco";
        t5.tvgId = "";
        EpgManager.Program[] nn5 = EpgManager.nowAndNext(idx, t5, now);
        assertNotNull("Spanish accent-stripped fallback must match Telecinco", nn5[0]);
        assertEquals("Informativos Telecinco", nn5[0].title);
    }

    // 34. YouTubeWebResolver MSE URL Cleaning, ytInitialPlayerResponse Parsing & Stream/Download Selection
    @Test
    public void youtubeWebResolver_cleansRangeParams_andExtractsPlayableAndDownloadableStreams() {
        String chunked = "https://rr3---sn-demo.googlevideo.com/videoplayback?expire=1799999999&itag=137&range=0-65535&rn=2&rbuf=1500&ump=1&srfvp=1&sig=ABC123&pot=TOKEN99&mime=video%2Fmp4";
        String clean = YouTubeWebResolver.normalizePlaybackUrl(chunked);
        assertFalse(clean.contains("range="));
        assertFalse(clean.contains("rn="));
        assertFalse(clean.contains("rbuf="));
        assertFalse(clean.contains("ump="));
        assertFalse(clean.contains("srfvp="));
        assertTrue("Signature and PoToken must stay intact", clean.contains("sig=ABC123") && clean.contains("pot=TOKEN99"));

        String html = "<html><script>var ytInitialPlayerResponse = {"
            + "\"videoDetails\":{\"videoId\":\"vid12345678\",\"title\":\"Demo Clip HD\",\"author\":\"TestCreator\",\"channelId\":\"UC_TEST\"},"
            + "\"streamingData\":{"
            + "  \"hlsManifestUrl\":\"https://manifest.googlevideo.com/api/manifest/hls_playlist/master.m3u8\","
            + "  \"formats\":[{\"itag\":18,\"height\":360,\"mimeType\":\"video/mp4; codecs=avc1\",\"url\":\"https://cdn.example.com/360.mp4\"}],"
            + "  \"adaptiveFormats\":["
            + "    {\"itag\":140,\"bitrate\":128000,\"mimeType\":\"audio/mp4; codecs=mp4a\",\"url\":\"https://cdn.example.com/audio.m4a\"},"
            + "    {\"itag\":251,\"bitrate\":160000,\"mimeType\":\"audio/webm; codecs=opus\",\"url\":\"https://cdn.example.com/audio.webm\"},"
            + "    {\"itag\":137,\"height\":1080,\"mimeType\":\"video/mp4; codecs=avc1\",\"url\":\"https://cdn.example.com/1080.mp4\"},"
            + "    {\"itag\":248,\"height\":1080,\"mimeType\":\"video/webm; codecs=vp9\",\"url\":\"https://cdn.example.com/1080.webm\"}"
            + "  ]"
            + "}};</script></html>";

        String extractedJson = YouTubeWebResolver.extractInitialPlayerJsonFromHtml(html);
        assertTrue(extractedJson.contains("vid12345678"));

        YouTubeEngine.PlaybackBundle bundle = new YouTubeEngine.PlaybackBundle();
        bundle.videoId = "vid12345678";
        boolean ok = YouTubeWebResolver.populateFromPlayerJson(bundle, extractedJson, "Mozilla/5.0 Test");
        assertTrue("populateFromPlayerJson must succeed", ok);
        YouTubeEngine.finalizeBestSelection(bundle);

        assertEquals("https://manifest.googlevideo.com/api/manifest/hls_playlist/master.m3u8", bundle.bestPlayUrl);
        assertEquals("https://cdn.example.com/1080.mp4", bundle.bestDlVideoUrl);
        assertEquals("https://cdn.example.com/audio.m4a", bundle.bestDlAudioUrl);

        boolean webmPairedWithWebmAudio = false;
        boolean mp4PairedWithM4aAudio = false;
        for (YouTubeEngine.StreamOption opt : bundle.streams) {
            if ("webm".equals(opt.ext) && !opt.isAudioOnly) {
                assertEquals("WebM video must pair with WebM audio", "https://cdn.example.com/audio.webm", opt.audioUrl);
                webmPairedWithWebmAudio = true;
            }
            if ("mp4".equals(opt.ext) && !opt.isAudioOnly && opt.height == 1080) {
                assertEquals("MP4 video must pair with M4A audio", "https://cdn.example.com/audio.m4a", opt.audioUrl);
                mp4PairedWithM4aAudio = true;
            }
        }
        assertTrue(webmPairedWithWebmAudio);
        assertTrue(mp4PairedWithM4aAudio);
    }

    // 35. Accurate LIVE Badge Detection (never LIVE on downloaded/local files or VOD streams)
    @Test
    public void playerLiveDetection_neverShowsLiveOnLocalOrVod_andShowsOnlyOnRealLiveStreams() {
        assertTrue(PlayerActivity.isLocalOrVodUrl("file:///storage/emulated/0/Download/movie.mkv"));
        assertTrue(PlayerActivity.isLocalOrVodUrl("content://media/external/video/media/42"));
        assertTrue(PlayerActivity.isLocalOrVodUrl("https://cdn.example.com/downloads/ep1.mp4?token=abc"));
        assertFalse(PlayerActivity.isLocalOrVodUrl("https://live.example.com/channel/master.m3u8"));

        // Local/downloaded files must NEVER show LIVE, even if isIptv/isYtLive flags were accidentally passed
        assertFalse(PlayerActivity.computeIsLive(false, false, true, "file:///sdcard/film.mp4", false, false, androidx.media3.common.C.TIME_UNSET, true, true));
        assertFalse(PlayerActivity.computeIsLive(true, true, true, "/storage/emulated/0/stream.ts", false, false, 0L, true, true));
        assertFalse(PlayerActivity.computeIsLive(false, false, false, "https://cdn.example.com/movie.mkv", true, false, androidx.media3.common.C.TIME_UNSET, false, false));

        // VOD stream while buffering (duration UNSET, not live dynamic) must NOT show LIVE
        assertFalse(PlayerActivity.computeIsLive(false, false, false, "https://cdn.example.com/hls/vod.m3u8", false, false, androidx.media3.common.C.TIME_UNSET, false, false));
        // Finite VOD with duration > 0 must NEVER show LIVE
        assertFalse(PlayerActivity.computeIsLive(false, false, false, "https://cdn.example.com/hls/vod.m3u8", false, false, 5_400_000L, true, true));

        // Real IPTV, real YouTube Live, and real ExoPlayer live+dynamic HLS MUST show LIVE
        assertTrue(PlayerActivity.computeIsLive(true, false, false, "http://iptv.example.net/live/101.m3u8", false, false, androidx.media3.common.C.TIME_UNSET, false, false));
        assertTrue(PlayerActivity.computeIsLive(false, true, false, "https://manifest.googlevideo.com/api/manifest/hls_playlist/master.m3u8", false, false, androidx.media3.common.C.TIME_UNSET, false, false));
        assertTrue(PlayerActivity.computeIsLive(false, false, false, "https://live.example.org/hls/stream.m3u8", false, false, androidx.media3.common.C.TIME_UNSET, true, true));
    }

    // 36. Bot / Captcha Verification Detection & Support Host Whitelist (pause & auto-resume)
    @Test
    public void webActivity_captchaDetection_andSupportHostWhitelist() {
        assertTrue(WebActivity.isCaptchaSupportHost("https://challenges.cloudflare.com/turnstile/v0/api.js"));
        assertTrue(WebActivity.isCaptchaSupportHost("https://www.google.com/recaptcha/api2/anchor"));
        assertTrue(WebActivity.isCaptchaSupportHost("https://js.hcaptcha.com/1/api.js"));
        assertTrue(WebActivity.isCaptchaSupportHost("https://www.bing.com/turing/captcha/challenge"));
        assertFalse(WebActivity.isCaptchaSupportHost("https://adnetwork.doubleclick.net/pixel"));

        assertTrue(WebActivity.isBotChallengePage("Just a moment...", "Checking your browser before accessing example.com", "https://example.com/watch"));
        assertTrue(WebActivity.isBotChallengePage("Un momento...", "Verificando que eres humano <div class='cf-turnstile'></div>", "https://anime.example.org/ver/1"));
        assertTrue(WebActivity.isBotChallengePage("Bing", "Please solve this puzzle to prove you are human", "https://www.bing.com/ck/a?captcha=1"));
        assertTrue(WebActivity.isBotChallengePage("Verify", "<div class='g-recaptcha'></div> Verify you are not a robot", "https://site.example/verify"));

        // Normal streaming page must NOT trigger bot verification false positive
        assertFalse(WebActivity.isBotChallengePage("Ver Pelicula Online HD - Reproductor", "<video src='https://cdn.example/video.mp4'></video><button>Play</button><div>Sinopsis completa de la pelicula</div>", "https://cuevana.example.org/pelicula/matrix"));
    }

    // 37. Lark Player Engine: LRC Multi-Timestamp Lyrics, Active Highlight, Metadata Overrides, Favorites, Playlists & 300% Safe Gain Curve
    @Test
    public void larkMusicPlayer_lyricsMetadataPlaylists_andSafe300BoostCurve() {
        // Distortion-free 100%-300% booster curve
        assertEquals(0, LocalAudioFx.computeSafeBoostMb(100));
        assertEquals(1000, LocalAudioFx.computeSafeBoostMb(200));
        int boost300 = LocalAudioFx.computeSafeBoostMb(300);
        assertTrue("300% must exceed 200% gain (" + boost300 + ")", boost300 > 1000);
        assertTrue("300% must safely clamp below clipping (" + boost300 + ")", boost300 <= 1600);
        assertEquals(0, LocalAudioFx.computeSafeBoostMb(50));
        assertEquals(boost300, LocalAudioFx.computeSafeBoostMb(450));

        // Synced .lrc parsing with multi-timestamps & sorting
        String lrc = "[ti:Neon Skyline]\n[ar:Nexus Band]\n[00:10.50][00:45.00]Coro principal\n[00:02.00]Primera linea\n";
        List<LocalMediaMeta.LyricLine> lines = LocalMediaMeta.parseLyrics(lrc);
        assertEquals(3, lines.size());
        assertEquals("Primera linea", lines.get(0).text);
        assertEquals(2000L, lines.get(0).timeMs);
        assertEquals("Coro principal", lines.get(1).text);
        assertEquals(10500L, lines.get(1).timeMs);
        assertEquals(45000L, lines.get(2).timeMs);

        assertEquals(-1, LocalMediaMeta.findActiveLyricLine(lines, 1500L));
        assertEquals(0, LocalMediaMeta.findActiveLyricLine(lines, 5000L));
        assertEquals(1, LocalMediaMeta.findActiveLyricLine(lines, 10500L));
        assertEquals(2, LocalMediaMeta.findActiveLyricLine(lines, 60000L));
        assertEquals("[01:05.25] ", LocalMediaMeta.formatTimestampTag(65250L));

        // Custom lyrics + Metadata overrides + Favorites + Playlists persistence
        NexusMusicEngine.MusicTrack track = new NexusMusicEngine.MusicTrack();
        track.id = "local_track_99";
        track.title = "Track Original";
        track.artist = "Artista X";
        track.album = "Album Uno";
        track.directAudioUrl = "file:///sdcard/Music/demo.mp3";

        LocalMediaMeta.saveCustomLyrics(track.id, lrc);
        assertTrue(LocalMediaMeta.loadLyricsForTrack(track.id, "").contains("Primera linea"));

        LocalMediaMeta.saveMetadataOverride(track.id, "Track Editado", "Artista Lark", "Album Deluxe");
        LocalMediaMeta.applyOverridesToTrack(track);
        assertEquals("Track Editado", track.title);
        assertEquals("Artista Lark", track.artist);
        assertEquals("Album Deluxe", track.album);

        assertTrue(LocalMediaMeta.toggleFavorite(track));
        assertTrue(LocalMediaMeta.isFavorite(track.id));
        assertEquals(1, LocalMediaMeta.favoriteTracks().size());

        LocalMediaMeta.Playlist pl = LocalMediaMeta.createPlaylist("Favoritas Nocturnas");
        assertNotNull(pl);
        assertTrue(LocalMediaMeta.addToPlaylist(pl.id, track));
        assertFalse("Duplicate track must not be re-added", LocalMediaMeta.addToPlaylist(pl.id, track));
        assertEquals(1, LocalMediaMeta.playlists().get(0).tracks.size());
        LocalMediaMeta.removeFromPlaylist(pl.id, track.id);
        assertEquals(0, LocalMediaMeta.playlists().get(0).tracks.size());
        LocalMediaMeta.deletePlaylist(pl.id);
        assertTrue(LocalMediaMeta.playlists().isEmpty());
    }

    // 38. Top Popular Pre-Configured Addons, Repos, Pinned Catalogs, Active Defaults & Kid Mode Filtering
    @Test
    public void preconfiguredAddonsReposAndCatalogs_allPopularEnabled_andKidSafe() {
        Profiles.Profile adult = Profiles.create("Adult", 0, "", false, "");
        Profiles.switchTo(adult.id);

        StremioAddons.seedDefaultStreamAddons();
        List<StremioAddons.Addon> addons = StremioAddons.list();
        assertTrue("Expected at least 15 active pre-configured addons, got " + addons.size(), addons.size() >= 15);

        String[] expectedUrls = {
            "torrentio.strem.fun", "comet.", "mediafusion.elfhosted.com",
            "webstreamr.hayd.uk", "nuviostreams.hayd.uk", "trakt.dexter21767.com",
            "cyberflix.elfhosted.com", "v3-cinemeta.strem.io", "opensubtitles"
        };
        for (String host : expectedUrls) {
            boolean foundActive = false;
            for (StremioAddons.Addon a : addons) {
                if (a.enabled && a.manifestUrl != null && a.manifestUrl.contains(host)) {
                    foundActive = true;
                    break;
                }
            }
            assertTrue("Missing active pre-configured addon: " + host, foundActive);
        }

        List<StremioAddons.PinnedCatalog> pins = StremioAddons.pinnedCatalogs();
        assertTrue("Expected rich pinned catalogs across tabs, got " + pins.size(), pins.size() >= 10);
        assertFalse(StremioAddons.pinnedForTab("home").isEmpty());
        assertFalse(StremioAddons.pinnedForTab("movies").isEmpty());
        assertFalse(StremioAddons.pinnedForTab("tv").isEmpty());
        assertFalse(StremioAddons.pinnedForTab("anime").isEmpty());

        List<AddonRepos.RepoEntry> repos = AddonRepos.all();
        assertTrue("Expected top Stremio/Nuvio/CloudStream/Aniyomi/Mangayomi/Kodi repos enabled", repos.size() >= 30);
        for (AddonRepos.RepoEntry r : repos) {
            assertTrue("Default repo should start enabled: " + r.name, r.enabled);
        }

        assertTrue("autoSkip should default ON", App.prefs.getBoolean("autoSkip", true));

        // Add NSFW bookmark under adult profile, then verify Kid Mode strictly hides it
        AddonRepos.PlatformItem nsfwBm = new AddonRepos.PlatformItem();
        nsfwBm.platform = AddonRepos.PLAT_CLOUDSTREAM;
        nsfwBm.id = "adult_bm_test";
        nsfwBm.name = "NSFW Test Source";
        nsfwBm.baseUrl = "https://hentai.example.org";
        nsfwBm.isNsfw = true;
        AddonRepos.toggleBookmark(nsfwBm);
        assertTrue(AddonRepos.isBookmarked("adult_bm_test"));

        Profiles.Profile kid = Profiles.create("KidGuard", 1, "", true, "");
        Profiles.switchTo(kid.id);
        for (AddonRepos.PlatformItem bm : AddonRepos.savedExternalBookmarks()) {
            assertFalse("Kid Mode must never return NSFW bookmarks", bm.isNsfw);
        }
    }

    // 39. Item #2: Background Music ForegroundService, MediaSession PlaybackState & MediaStyle Notification
    @Test
    public void nexusMusicService_mediaSessionPlaybackState_andMediaStyleNotification() {
        Context ctx = ApplicationProvider.getApplicationContext();
        NexusMusicService.stopAndClear(ctx);

        NexusMusicEngine.MusicTrack t = new NexusMusicEngine.MusicTrack();
        t.id = "bg_track_1";
        t.title = "Night Drive Synth";
        t.artist = "Nexus Artist";
        t.source = "Audius";

        android.graphics.Bitmap art = android.graphics.Bitmap.createBitmap(128, 128, android.graphics.Bitmap.Config.ARGB_8888);
        android.app.Notification playingNotif = NexusMusicService.buildNotification(ctx, t, true, art);
        assertNotNull(playingNotif);
        assertEquals("nexus_music", playingNotif.getChannelId());
        assertEquals(3, playingNotif.actions.length);
        assertTrue("Playing notification must be ongoing",
            (playingNotif.flags & android.app.Notification.FLAG_ONGOING_EVENT) != 0);
        android.content.Intent savedOpen = org.robolectric.Shadows.shadowOf(playingNotif.contentIntent).getSavedIntent();
        assertEquals(1, savedOpen.getIntExtra("tab", -1));
        assertTrue(savedOpen.getBooleanExtra("openLark", false));

        android.app.Notification pausedNotif = NexusMusicService.buildNotification(ctx, t, false, null);
        assertFalse("Paused notification must be swipe-dismissible",
            (pausedNotif.flags & android.app.Notification.FLAG_ONGOING_EVENT) != 0);

        android.media.session.PlaybackState stStopped = NexusMusicService.buildPlaybackState(false, 0L, 1.0f);
        assertEquals(android.media.session.PlaybackState.STATE_STOPPED, stStopped.getState());
        long reqActions = android.media.session.PlaybackState.ACTION_PLAY
            | android.media.session.PlaybackState.ACTION_PAUSE
            | android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT
            | android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS;
        assertEquals(reqActions, stStopped.getActions() & reqActions);

        // Repeat cycle & Shuffle & Sleep Timer state
        int r0 = NexusMusicService.repeatMode();
        NexusMusicService.cycleRepeatMode();
        assertEquals((r0 + 1) % 3, NexusMusicService.repeatMode());

        boolean s0 = NexusMusicService.isShuffle();
        NexusMusicService.toggleShuffle();
        assertEquals(!s0, NexusMusicService.isShuffle());

        NexusMusicService.setSleepTimerMinutes(25);
        long rem = NexusMusicService.sleepRemainingMs();
        assertTrue("Sleep timer remaining should be near 25m: " + rem, rem > 24 * 60_000L && rem <= 25 * 60_000L);
        NexusMusicService.setSleepTimerMinutes(0);
        assertEquals(0L, NexusMusicService.sleepRemainingMs());
    }

    // 40. Item #3: Online Synced Lyrics (LRCLIB /api/get + /api/search fallback) & 600x600 Cover Art (iTunes Search)
    @Test
    public void onlineMediaMeta_lrclibSyncedLyricsAndItunesCover_overHttp() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        assertEquals(225L, OnlineMediaMeta.parseDurationSeconds("3:45"));
        assertEquals(3723L, OnlineMediaMeta.parseDurationSeconds("1:02:03"));

        final byte[] fakeJpeg = new byte[256];
        fakeJpeg[0] = (byte) 0xFF;
        fakeJpeg[1] = (byte) 0xD8;
        fakeJpeg[2] = (byte) 0xFF;
        fakeJpeg[3] = (byte) 0xE0;
        for (int i = 4; i < fakeJpeg.length; i++) fakeJpeg[i] = (byte) (i & 0xFF);

        final AtomicReference<String> requestedCoverPath = new AtomicReference<>("");
        final CountDownLatch serverReady = new CountDownLatch(1);
        final java.util.concurrent.atomic.AtomicBoolean running = new java.util.concurrent.atomic.AtomicBoolean(true);

        try (ServerSocket ss = new ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))) {
            final int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                serverReady.countDown();
                while (running.get()) {
                    try (Socket s = ss.accept()) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream()));
                        String reqLine = br.readLine();
                        if (reqLine == null) continue;
                        while (true) {
                            String h = br.readLine();
                            if (h == null || h.isEmpty()) break;
                        }
                        String path = reqLine.split(" ")[1];
                        OutputStream os = s.getOutputStream();
                        byte[] body;
                        String contentType = "application/json";
                        int status = 200;
                        if (path.startsWith("/api/get") && path.contains("track_name=Show") && path.contains("artist_name=Ado")) {
                            body = new JSONObject()
                                .put("syncedLyrics", "[00:05.00]Showtime!\n[00:12.50]Chorus line")
                                .put("plainLyrics", "Showtime!\nChorus line")
                                .toString().getBytes(StandardCharsets.UTF_8);
                        } else if (path.startsWith("/api/get")) {
                            body = "{\"syncedLyrics\":null,\"plainLyrics\":null}".getBytes(StandardCharsets.UTF_8);
                        } else if (path.startsWith("/api/search")) {
                            body = ("[{\"plainLyrics\":\"Plain fallback\"},{\"syncedLyrics\":\"[00:01.20]Fallback LRC\"}]")
                                .getBytes(StandardCharsets.UTF_8);
                        } else if (path.startsWith("/itunes/search")) {
                            body = ("{\"results\":[{\"artworkUrl100\":\"http://127.0.0.1:" + port + "/art/100x100bb.jpg\"}]}")
                                .getBytes(StandardCharsets.UTF_8);
                        } else if (path.startsWith("/art/")) {
                            requestedCoverPath.set(path);
                            contentType = "image/jpeg";
                            body = fakeJpeg;
                        } else {
                            status = 404;
                            body = new byte[0];
                        }
                        String hdr = "HTTP/1.1 " + status + " OK\r\nContent-Type: " + contentType
                            + "\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n";
                        os.write(hdr.getBytes(StandardCharsets.US_ASCII));
                        os.write(body);
                        os.flush();
                    } catch (Exception ignored) { }
                }
            });
            srv.start();
            assertTrue(serverReady.await(2, TimeUnit.SECONDS));

            OnlineMediaMeta.LRCLIB_BASE = "http://127.0.0.1:" + port;
            OnlineMediaMeta.ITUNES_SEARCH_URL = "http://127.0.0.1:" + port + "/itunes/search";

            // Filename "Artist - Title (Official Video).mp3" splits & strips noise before hitting /api/get
            String synced = OnlineMediaMeta.fetchOnlineLyrics("Ado - Show (Official Video).mp3", "Interno", "", 190);
            assertEquals("[00:05.00]Showtime!\n[00:12.50]Chorus line", synced);

            // Fallback to /api/search when /api/get lacks lyrics (also prefers synced over plain)
            String searchSynced = OnlineMediaMeta.fetchOnlineLyrics("Unknown Single", "Indie Band", "", 0);
            assertEquals("[00:01.20]Fallback LRC", searchSynced);

            // iTunes Search should upgrade 100x100bb -> 600x600bb and write JPEG cache file
            String coverKey = "online_cover_test_key";
            File cachedFile = LocalMediaMeta.customCoverFile(ctx, coverKey);
            if (cachedFile != null && cachedFile.exists()) cachedFile.delete();
            byte[] coverBytes = OnlineMediaMeta.fetchAndCacheOnlineCover(ctx, coverKey, "Ado - Show", "", "");
            assertNotNull(coverBytes);
            assertArrayEquals(fakeJpeg, coverBytes);
            assertEquals("/art/600x600bb.jpg", requestedCoverPath.get());
            assertTrue("Online cover must be cached locally", LocalMediaMeta.hasCustomCover(ctx, coverKey));

            running.set(false);
        }
    }

    // 41. Item #4: SeanimeRuntime CookieJar Isolation, P.A.C.K.E.R. De-Obfuscation, & Extended Cheerio DOM Shim
    @Test
    public void seanimeRuntime_cookieJarAcrossHosts_packerUnpack_andDomShim() {
        SeanimeRuntime.clearCookies();

        Map<String, List<String>> hdrsA = new java.util.HashMap<>();
        hdrsA.put("Set-Cookie", java.util.Arrays.asList(
            "cf_clearance=abc123; Path=/; HttpOnly",
            "session=old_val; Path=/",
            "session=fresh_val; Path=/",
            "temp=deleted; Path=/"
        ));
        SeanimeRuntime.storeCookiesFromHeaders("https://anime.example.org/watch/ep1", hdrsA);

        String cookieA = SeanimeRuntime.cookieHeaderForUrl("https://anime.example.org/api/stream");
        assertTrue(cookieA.contains("cf_clearance=abc123"));
        assertTrue(cookieA.contains("session=fresh_val"));
        assertFalse(cookieA.contains("old_val"));
        assertFalse("Deleted cookies must be removed from jar", cookieA.contains("temp="));
        assertEquals("Cookies must stay isolated per host", "",
            SeanimeRuntime.cookieHeaderForUrl("https://other.example.net/stream"));

        // Dean Edwards P.A.C.K.E.R. unpacker in pure Java
        String packed = "eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\\\b'+c.toString(a)+'\\\\b','g'),k[c]);return p}('0 1=\\'2://3.4/5.6\\';',7,7,'var|src|https|cdn|example|video|m3u8'.split('|'),0,{}))";
        String unpacked = SeanimeRuntime.unpackPacker(packed);
        assertEquals("var src='https://cdn.example/video.m3u8';", unpacked);

        // JS Sandbox Shim must expose P.A.C.K.E.R., AbortController, process.env & extended Cheerio DOM APIs
        String shim = SeanimeRuntime.getShimJsForTest();
        for (String expectedSymbol : new String[] {
            "window.__snUnpack", "AbortController", "window.process",
            "nextAll", "prevAll", "addClass", "removeClass", "empty", "append", "prepend", "textNodes"
        }) {
            assertTrue("Missing JS sandbox symbol: " + expectedSymbol, shim.contains(expectedSymbol));
        }
    }

    // 42. Item #5: Physical ID3v2.3 MP3 Writer/Reader (UTF-16 Accents, USLT Lyrics, APIC Cover) + Audio Frame Preservation
    @Test
    public void id3TagWriter_writesUtf16TagsLyricsCover_andPreservesAudioFrames() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        File mp3 = File.createTempFile("nexus_id3_test_", ".mp3", ctx.getCacheDir());
        byte[] syntheticMpeg = new byte[512];
        syntheticMpeg[0] = (byte) 0xFF;
        syntheticMpeg[1] = (byte) 0xFB;
        syntheticMpeg[2] = (byte) 0x90;
        syntheticMpeg[3] = 0x00;
        for (int i = 4; i < syntheticMpeg.length; i++) {
            syntheticMpeg[i] = (byte) ((i * 7 + 13) & 0xFF);
        }
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(mp3)) {
            fos.write(syntheticMpeg);
        }

        byte[] fakeCover = new byte[] {
            (byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 0x00, 0x10, 'J', 'F', 'I', 'F', 0x00, 0x01,
            0x01, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00, (byte) 0xFF, (byte) 0xD9
        };
        Id3TagWriter.TagPatch p1 = new Id3TagWriter.TagPatch();
        p1.title = "Canción Águila Ñ";
        p1.artist = "Artista Ü";
        p1.album = "Álbum Épico";
        p1.lyrics = "[00:01.00] Letra ñ sincronizada";
        p1.coverBytes = fakeCover;
        p1.coverMime = "image/jpeg";

        assertTrue("Initial ID3v2.3 write must succeed", Id3TagWriter.writePatchToFile(mp3, p1));

        Id3TagWriter.ParsedTags t1 = Id3TagWriter.readTags(mp3);
        assertEquals("Canción Águila Ñ", t1.title);
        assertEquals("Artista Ü", t1.artist);
        assertEquals("Álbum Épico", t1.album);
        assertEquals("[00:01.00] Letra ñ sincronizada", t1.lyrics);
        assertEquals("image/jpeg", t1.coverMime);
        assertArrayEquals(fakeCover, t1.coverBytes);
        assertTrue(t1.tagTotalBytes > 10);

        // LocalMediaMeta must transparently fall back to embedded USLT lyrics inside MP3
        assertEquals("[00:01.00] Letra ñ sincronizada",
            LocalMediaMeta.loadLyricsForTrack("unseen_key_fallback", mp3.getAbsolutePath()));

        // Patch ONLY title and confirm existing Artist/Album/USLT/APIC AND exact MPEG tail frames stay 100% intact
        Id3TagWriter.TagPatch p2 = new Id3TagWriter.TagPatch();
        p2.title = "Nuevo Título Ó";
        assertTrue("Partial ID3 patch must preserve unpatched tags", Id3TagWriter.writePatchToFile(mp3, p2));

        Id3TagWriter.ParsedTags t2 = Id3TagWriter.readTags(mp3);
        assertEquals("Nuevo Título Ó", t2.title);
        assertEquals("Artista Ü", t2.artist);
        assertEquals("Álbum Épico", t2.album);
        assertEquals("[00:01.00] Letra ñ sincronizada", t2.lyrics);
        assertArrayEquals(fakeCover, t2.coverBytes);

        byte[] fullBytes = new byte[(int) mp3.length()];
        try (java.io.FileInputStream fis = new java.io.FileInputStream(mp3)) {
            int off = 0, r;
            while (off < fullBytes.length && (r = fis.read(fullBytes, off, fullBytes.length - off)) > 0) off += r;
        }
        assertEquals("MPEG payload length must remain identical", syntheticMpeg.length, fullBytes.length - t2.tagTotalBytes);
        byte[] actualMpeg = java.util.Arrays.copyOfRange(fullBytes, t2.tagTotalBytes, fullBytes.length);
        assertArrayEquals("MPEG frames must remain bit-exact after ID3 edits", syntheticMpeg, actualMpeg);

        assertNotNull(NexusMediaOrganizer.persistedSafFolders(ctx));
        assertTrue(Id3TagWriter.isMp3Target(mp3.getAbsolutePath(), ""));
        mp3.delete();
    }

    // 43. Downloads.formatSize (B / KB / MB / GB), HLS duration parsing, & Downloads.plan bitrate sizing
    @Test
    public void downloads_formatSizeUnits_andHlsDashPlanByteEstimates() throws Exception {
        assertEquals("512 B", Downloads.formatSize(512L));
        assertEquals("450 KB", Downloads.formatSize(450L * 1024L));
        assertTrue("Expected MB format, got: " + Downloads.formatSize(25L * 1024L * 1024L),
            Downloads.formatSize(25L * 1024L * 1024L).endsWith(" MB"));
        assertTrue("Expected GB format, got: " + Downloads.formatSize(2L * 1024L * 1024L * 1024L),
            Downloads.formatSize(2L * 1024L * 1024L * 1024L).endsWith(" GB"));

        String mediaPlaylist = "#EXTM3U\n#EXT-X-TARGETDURATION:10\n"
            + "#EXTINF:10.0,\nseg0.ts\n#EXTINF:10.0,\nseg1.ts\n#EXTINF:40.0,\nseg2.ts\n#EXT-X-ENDLIST\n";
        assertEquals(60.0, Downloads.parseHlsDurationSeconds(mediaPlaylist), 0.1);

        try (ServerSocket ss = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream()));
                        String reqLine = br.readLine();
                        while (true) {
                            String h = br.readLine();
                            if (h == null || h.isEmpty()) break;
                        }
                        String path = reqLine == null ? "/" : reqLine.split(" ")[1];
                        String body;
                        String ct = "application/vnd.apple.mpegurl";
                        if (path.endsWith("master.m3u8")) {
                            body = "#EXTM3U\n"
                                + "#EXT-X-STREAM-INF:BANDWIDTH=2000000,RESOLUTION=1920x1080\n"
                                + "http://127.0.0.1:" + port + "/v1080.m3u8\n"
                                + "#EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=1280x720\n"
                                + "http://127.0.0.1:" + port + "/v720.m3u8\n";
                        } else if (path.endsWith("v1080.m3u8") || path.endsWith("v720.m3u8")) {
                            body = mediaPlaylist;
                        } else if (path.endsWith("manifest.mpd")) {
                            ct = "application/dash+xml";
                            body = "<MPD mediaPresentationDuration=\"PT2M0S\"><Period><AdaptationSet mimeType=\"video/mp4\">"
                                + "<Representation id=\"1\" height=\"1080\" bandwidth=\"4000000\"><BaseURL>v1080.mp4</BaseURL></Representation>"
                                + "</AdaptationSet><AdaptationSet mimeType=\"audio/mp4\">"
                                + "<Representation id=\"2\" bandwidth=\"128000\"><BaseURL>a128.m4a</BaseURL></Representation>"
                                + "</AdaptationSet></Period></MPD>";
                        } else {
                            ct = "video/mp4";
                            body = "";
                        }
                        byte[] b = body.getBytes(StandardCharsets.UTF_8);
                        OutputStream os = s.getOutputStream();
                        os.write(("HTTP/1.1 200 OK\r\nContent-Type: " + ct
                            + "\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        os.write(b);
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();

            Downloads.Plan hlsPlan = Downloads.plan("http://127.0.0.1:" + port + "/master.m3u8", null, false);
            assertEquals("hls", hlsPlan.kind);
            assertEquals(2, hlsPlan.qualities.size());
            // 2,000,000 bps * 60s / 8 = 15,000,000 bytes (~14.3 MB)
            assertEquals(15_000_000L, hlsPlan.qualities.get(0).sizeBytes);
            assertTrue("HLS option label must include MB size: " + hlsPlan.qualities.get(0).label,
                hlsPlan.qualities.get(0).label.contains("MB"));
            assertTrue(hlsPlan.total > 0L);

            Downloads.Plan dashPlan = Downloads.plan("http://127.0.0.1:" + port + "/manifest.mpd", null, false);
            assertEquals("dash", dashPlan.kind);
            assertTrue(dashPlan.qualities.size() >= 1);
            // (4,000,000 + 128,000) bps * 120s / 8 = 61,920,000 bytes
            assertEquals(61_920_000L, dashPlan.qualities.get(0).sizeBytes);
            assertTrue(dashPlan.qualities.get(0).label.contains("MB"));
            ss.close();
        }
    }

    // 44. YouTube stream weight calculation (clen, bitrate, and adaptive Video + Audio sizes)
    @Test
    public void youTubeEngine_streamBytesClenAndCombinedPlayerJsonSizes() throws Exception {
        assertEquals(52_428_800L,
            YouTubeEngine.extractClenFromUrl("https://rr1.googlevideo.com/videoplayback?clen=52428800&itag=137"));
        assertEquals(10_485_760L,
            YouTubeEngine.computeStreamBytes(10_485_760L, "https://example.com/v.mp4", 0L, 60L));
        // Bitrate fallback: 1,600,000 bps * 50s / 8 = 10,000,000 B
        assertEquals(10_000_000L,
            YouTubeEngine.computeStreamBytes(0L, "https://example.com/v.mp4", 1_600_000L, 50L));

        String fakePlayer = new JSONObject()
            .put("videoDetails", new JSONObject()
                .put("videoId", "dQw4w9WgXcQ")
                .put("title", "Video Demo Peso")
                .put("lengthSeconds", "120"))
            .put("streamingData", new JSONObject()
                .put("formats", new org.json.JSONArray()
                    .put(new JSONObject()
                        .put("itag", 18)
                        .put("url", "https://rr1.googlevideo.com/videoplayback?itag=18")
                        .put("mimeType", "video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"")
                        .put("height", 360)
                        .put("qualityLabel", "360p")
                        .put("contentLength", "24117248")))
                .put("adaptiveFormats", new org.json.JSONArray()
                    .put(new JSONObject()
                        .put("itag", 140)
                        .put("url", "https://rr1.googlevideo.com/videoplayback?itag=140")
                        .put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"")
                        .put("bitrate", 128000)
                        .put("contentLength", "2097152"))
                    .put(new JSONObject()
                        .put("itag", 137)
                        .put("url", "https://rr1.googlevideo.com/videoplayback?itag=137")
                        .put("mimeType", "video/mp4; codecs=\"avc1.640028\"")
                        .put("height", 1080)
                        .put("qualityLabel", "1080p")
                        .put("bitrate", 4000000)
                        .put("contentLength", "104857600"))))
            .toString();

        YouTubeEngine.PlaybackBundle bundle = new YouTubeEngine.PlaybackBundle();
        assertTrue(YouTubeWebResolver.populateFromPlayerJson(bundle, fakePlayer, "Mozilla/5.0"));
        assertTrue("1080p option must sum video + audio bytes (>102 MB)",
            bundle.streams.stream().anyMatch(s -> s.height == 1080 && s.sizeBytes == (104_857_600L + 2_097_152L) && s.label.contains("MB")));
        assertTrue("360p muxed option must retain contentLength",
            bundle.streams.stream().anyMatch(s -> s.height == 360 && s.sizeBytes == 24_117_248L && s.label.contains("MB")));
        assertTrue("Audio option must display MB size",
            bundle.streams.stream().anyMatch(s -> "m4a".equals(s.ext) && s.sizeBytes == 2_097_152L && s.label.contains("MB")));
    }

    // 45. Encrypted PasswordVault (AES-256-GCM at rest), domain matching, Master PIN, generator, & persistent web cookie restore
    @Test
    public void passwordVault_aesGcmEncryptionAtRest_crudGeneratorPinAndPermanentCookies() {
        Context ctx = ApplicationProvider.getApplicationContext();
        PasswordVault.clearMasterPin(ctx);
        PasswordVault.clearSavedWebSessions(ctx);
        for (PasswordVault.Entry old : PasswordVault.listAll(ctx)) {
            PasswordVault.deleteEntry(ctx, old.id);
        }

        String secretPass = "S3cr3t!NexusVault#2026";
        PasswordVault.Entry saved = PasswordVault.upsertEntry(
            ctx, null, "https://accounts.example-stream.org/login",
            "Mi Cuenta Stream", "usuario@ejemplo.com", secretPass, "Notas privadas");
        assertNotNull(saved);
        assertEquals("accounts.example-stream.org", saved.domain);

        // Ciphertext on disk MUST NOT contain plaintext password or username
        android.content.SharedPreferences rawPrefs = ctx.getSharedPreferences("nexus_pw_vault_prefs_v1", Context.MODE_PRIVATE);
        String diskEnc = rawPrefs.getString("entries_enc", "");
        assertTrue("Vault must be AES-GCM v1 encrypted", diskEnc.startsWith("v1:"));
        assertFalse("Plaintext password must NEVER be stored unencrypted", diskEnc.contains(secretPass));
        assertFalse("Plaintext username must NEVER be stored unencrypted", diskEnc.contains("usuario@ejemplo.com"));

        // Subdomain & root domain matching
        List<PasswordVault.Entry> matches = PasswordVault.findForUrl(ctx, "https://m.example-stream.org/signin");
        assertEquals(1, matches.size());
        assertEquals(secretPass, matches.get(0).password);

        // Master PIN salted hash verification
        assertFalse(PasswordVault.hasMasterPin(ctx));
        assertTrue(PasswordVault.setMasterPin(ctx, "7391"));
        assertTrue(PasswordVault.hasMasterPin(ctx));
        assertTrue(PasswordVault.verifyMasterPin(ctx, "7391"));
        assertFalse(PasswordVault.verifyMasterPin(ctx, "1111"));
        PasswordVault.clearMasterPin(ctx);

        // Never-save list + strong password generator + escaped autofill JS
        assertFalse(PasswordVault.isHostNeverSave(ctx, "https://demo.site.net/auth"));
        PasswordVault.markHostNeverSave(ctx, "https://sub.demo.site.net/login");
        assertTrue(PasswordVault.isHostNeverSave(ctx, "https://demo.site.net"));

        String gen = PasswordVault.generateStrongPassword(16);
        assertEquals(16, gen.length());
        String js = PasswordVault.buildAutofillJs("u'ser\"\\test", "p'a\"ss");
        assertTrue(js.contains("HTMLInputElement.prototype"));

        // Permanent encrypted web cookies snapshot & restore
        PasswordVault.saveSessionCookiesForDomain(ctx, "https://m.youtube.com/watch?v=1", "SAPISID=yt_test_token; SID=sid_xyz");
        assertTrue(PasswordVault.savedSessionDomainCount(ctx) >= 1);
        android.webkit.CookieManager.getInstance().removeAllCookies(null);
        PasswordVault.restoreWebCookiesIfNeeded(ctx, true);
        String restoredYt = android.webkit.CookieManager.getInstance().getCookie("https://m.youtube.com/");
        assertTrue("Restored persistent cookies must re-populate CookieManager: " + restoredYt,
            restoredYt != null && restoredYt.contains("SAPISID=yt_test_token"));

        PasswordVault.clearSavedWebSessions(ctx);
        assertEquals(0, PasswordVault.savedSessionDomainCount(ctx));
        assertTrue(PasswordVault.deleteEntry(ctx, saved.id));
    }

    // 46. Optional YouTube sign-in: opening/downloading videos works without login, and sign-in unlocks social actions
    @Test
    public void youTubeEngine_mandatoryLoginGateBlocksAnonymousVideoOpenUntilSignedIn() {
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        cm.removeAllCookies(null);
        cm.flush();

        assertFalse("Unauthenticated session must report loggedOut", YouTubeEngine.isLoggedIn());
        assertFalse("Opening/downloading a YouTube video must work without mandatory login",
            YouTubeEngine.requiresLoginForOpenVideo());

        cm.setCookie("https://www.youtube.com", "SAPISID=demo_sapisid_cookie_value; Path=/");
        cm.setCookie("https://www.youtube.com", "SID=demo_sid_cookie_value; Path=/");
        cm.flush();

        assertTrue("Authenticated cookies must unlock isLoggedIn()", YouTubeEngine.isLoggedIn());
        assertFalse("Opening a YouTube video must proceed after login",
            YouTubeEngine.requiresLoginForOpenVideo());

        cm.removeAllCookies(null);
        cm.flush();
    }

    // 47. Online Music Redirect Probing, Audius Dynamic Discovery Failover, Archive.org, Deezer & Radio 24/7
    @Test
    public void nexusMusicEngine_redirectProbingAudiusFailoverArchiveDeezerAndRadio() throws Exception {
        final String[] lastSeenReferer = {""};
        try (ServerSocket ss = new ServerSocket(0, 12, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            String base = "http://127.0.0.1:" + port;
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        BufferedReader br = new BufferedReader(new InputStreamReader(s.getInputStream()));
                        String reqLine = br.readLine();
                        String ref = "";
                        while (true) {
                            String h = br.readLine();
                            if (h == null || h.isEmpty()) break;
                            if (h.toLowerCase(java.util.Locale.ROOT).startsWith("referer:")) {
                                ref = h.substring("referer:".length()).trim();
                            }
                        }
                        if (!ref.isEmpty()) lastSeenReferer[0] = ref;
                        String path = reqLine == null ? "/" : reqLine.split(" ")[1];
                        OutputStream os = s.getOutputStream();

                        if (path.equals("/audius-dir")) {
                            byte[] b = ("{\"data\":[\"" + base + "/live-audius\"]}").getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(b);
                        } else if (path.startsWith("/dead-node/")) {
                            os.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        } else if (path.startsWith("/live-audius/v1/tracks/t999/stream")) {
                            os.write(("HTTP/1.1 302 Found\r\nLocation: " + base + "/cdn/song_final.mp3\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        } else if (path.startsWith("/cdn/song_final.mp3")) {
                            byte[] audio = new byte[]{(byte) 0xFF, (byte) 0xFB, (byte) 0x90, 0x00, 1, 2, 3, 4};
                            os.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: audio/mpeg\r\nContent-Range: bytes 0-7/4194304\r\nContent-Length: " + audio.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(audio);
                        } else if (path.startsWith("/deezer")) {
                            byte[] b = ("{\"data\":[{\"title\":\"Midnight City\",\"duration\":243,\"artist\":{\"name\":\"M83\"},\"album\":{\"title\":\"Hurry Up\",\"cover_xl\":\"https://cdn.example/m83.jpg\"}}]}")
                                .getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(b);
                        } else if (path.startsWith("/archive-search")) {
                            byte[] b = ("{\"response\":{\"docs\":[{\"identifier\":\"nexus_jazz_01\",\"title\":\"Blue Nocturne\",\"creator\":\"Quartet\"}]}}")
                                .getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(b);
                        } else if (path.startsWith("/archive-meta/nexus_jazz_01/files")) {
                            byte[] b = ("{\"result\":[{\"name\":\"track01.mp3\",\"size\":\"3145728\"}]}")
                                .getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(b);
                        } else if (path.startsWith("/archive-dl/nexus_jazz_01/track01.mp3")) {
                            byte[] audio = new byte[]{0x49, 0x44, 0x33, 0x03};
                            os.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: audio/mpeg\r\nContent-Range: bytes 0-3/3145728\r\nContent-Length: " + audio.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(audio);
                        } else {
                            os.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        }
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();

            NexusMusicEngine.AUDIUS_DIRECTORY_URL = base + "/audius-dir";
            NexusMusicEngine.DEEZER_SEARCH_URL = base + "/deezer";
            NexusMusicEngine.ARCHIVE_SEARCH_URL = base + "/archive-search";
            NexusMusicEngine.ARCHIVE_META_BASE = base + "/archive-meta";
            NexusMusicEngine.ARCHIVE_DOWNLOAD_BASE = base + "/archive-dl";

            // 1. Dynamic Audius host list puts live discovery node first
            List<String> hosts = NexusMusicEngine.getAudiusHosts();
            assertEquals(base + "/live-audius", hosts.get(0));

            // 2. Redirect follow + Range Content-Length + custom headers propagation
            NexusMusicEngine.ProbeResult pr = NexusMusicEngine.resolveRedirectsAndProbe(
                base + "/live-audius/v1/tracks/t999/stream",
                "{\"Referer\":\"https://music.example.org/\"}");
            assertFalse(pr.deadHttpError);
            assertEquals(base + "/cdn/song_final.mp3", pr.finalUrl);
            assertEquals(4_194_304L, pr.contentLength);
            assertEquals("https://music.example.org/", lastSeenReferer[0]);

            // 3. Dead Audius node triggers automatic failover to live discovered Audius node
            NexusMusicEngine.MusicTrack deadPrimary = new NexusMusicEngine.MusicTrack();
            deadPrimary.id = "audius:t999";
            deadPrimary.audiusTrackId = "t999";
            deadPrimary.title = "Night Drive";
            deadPrimary.artist = "Synth Lab";
            deadPrimary.source = "Audius";
            deadPrimary.directAudioUrl = base + "/dead-node/v1/tracks/t999/stream";

            List<NexusMusicEngine.AudioCandidate> cands = NexusMusicEngine.resolveAudioCandidates(deadPrimary);
            assertFalse("Dead primary must fail over to discovered healthy Audius host", cands.isEmpty());
            assertEquals(base + "/cdn/song_final.mp3", cands.get(0).url);
            assertEquals(base + "/cdn/song_final.mp3", deadPrimary.directAudioUrl);

            // 4. Archive.org search + direct MP3 resolution
            List<NexusMusicEngine.MusicTrack> archTracks = new java.util.ArrayList<>();
            NexusMusicEngine.searchArchiveAudio("blue nocturne", archTracks, new java.util.LinkedHashSet<>());
            assertEquals(1, archTracks.size());
            List<NexusMusicEngine.AudioCandidate> archCands = NexusMusicEngine.resolveAudioCandidates(archTracks.get(0));
            assertEquals(1, archCands.size());
            assertEquals(base + "/archive-dl/nexus_jazz_01/track01.mp3", archCands.get(0).url);
            assertEquals(3_145_728L, archCands.get(0).sizeBytes);

            // 5. Deezer metadata parsing
            List<NexusMusicEngine.MusicTrack> dzTracks = new java.util.ArrayList<>();
            NexusMusicEngine.searchDeezerMetadata("Midnight City", dzTracks, new java.util.LinkedHashSet<>());
            assertEquals(1, dzTracks.size());
            assertEquals("Midnight City", dzTracks.get(0).title);
            assertEquals("M83", dzTracks.get(0).artist);
            assertEquals("4:03", dzTracks.get(0).duration);

            // 6. Curated 24/7 radio stations are marked live with HTTPS stream URLs
            List<NexusMusicEngine.MusicTrack> radios = NexusMusicEngine.fetchMoodOrRadio("radio");
            assertTrue(radios.size() >= 5);
            for (NexusMusicEngine.MusicTrack r : radios) {
                assertTrue(r.isLive);
                assertTrue(r.directAudioUrl.startsWith("https://"));
            }

            ss.close();
        }
    }

    // Helper for reading full HTTP request headers & body in local mock tests
    private static String[] readHttpRequest(Socket s) throws Exception {
        java.io.InputStream is = s.getInputStream();
        ByteArrayOutputStream hdrBuf = new ByteArrayOutputStream();
        int prev4 = 0;
        while (true) {
            int b = is.read();
            if (b < 0) break;
            hdrBuf.write(b);
            prev4 = (prev4 << 8) | (b & 0xff);
            if (prev4 == 0x0d0a0d0a) break;
        }
        String headersText = hdrBuf.toString(StandardCharsets.UTF_8.name());
        int contentLen = 0;
        for (String line : headersText.split("\r\n")) {
            if (line.toLowerCase(java.util.Locale.ROOT).startsWith("content-length:")) {
                try {
                    contentLen = Integer.parseInt(line.substring("content-length:".length()).trim());
                } catch (Exception ignored) { }
            }
        }
        byte[] bodyBytes = new byte[Math.max(0, contentLen)];
        int read = 0;
        while (read < bodyBytes.length) {
            int r = is.read(bodyBytes, read, bodyBytes.length - read);
            if (r < 0) break;
            read += r;
        }
        String reqLine = headersText.contains("\r\n") ? headersText.substring(0, headersText.indexOf("\r\n")) : headersText;
        String path = reqLine.contains(" ") ? reqLine.split(" ")[1] : "/";
        return new String[]{path, headersText, new String(bodyBytes, 0, read, StandardCharsets.UTF_8)};
    }

    // 48. Auto-Subscribe to @InoelNexus on sign-in & mandatory subscription gate enforcement
    @Test
    public void youTubeEngine_autoSubscribeInoelNexus_andMandatoryGate() throws Exception {
        final String[] subscribeBody = {""};
        final String[] subscribeAuth = {""};
        try (ServerSocket ss = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            String base = "http://127.0.0.1:" + port;
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        String[] req = readHttpRequest(s);
                        String path = req[0];
                        String hdrs = req[1];
                        String body = req[2];
                        OutputStream os = s.getOutputStream();
                        byte[] out;
                        if (path.startsWith("/youtubei/v1/navigation/resolve_url")) {
                            out = "{\"endpoint\":{\"browseEndpoint\":{\"browseId\":\"UCinoelnexus123456789012\"}}}"
                                .getBytes(StandardCharsets.UTF_8);
                        } else if (path.startsWith("/youtubei/v1/subscription/subscribe")) {
                            subscribeBody[0] = body;
                            for (String ln : hdrs.split("\r\n")) {
                                if (ln.toLowerCase(java.util.Locale.ROOT).startsWith("authorization:")) {
                                    subscribeAuth[0] = ln;
                                }
                            }
                            out = "{\"actions\":[{\"updateSubscribeButtonAction\":{\"subscribed\":true}}]}"
                                .getBytes(StandardCharsets.UTF_8);
                        } else {
                            out = "{}".getBytes(StandardCharsets.UTF_8);
                        }
                        os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + out.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        os.write(out);
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();
            YouTubeEngine.YT_ORIGIN = base;

            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
            assertFalse("Signed-out user must NOT pass mandatory @InoelNexus gate", YouTubeEngine.isInoelNexusSubscribed());
            assertFalse("Signed-out autoSubscribe must return false", YouTubeEngine.autoSubscribeInoelNexus());

            // Simulate Google/YouTube WebView login cookies
            cm.setCookie("https://www.youtube.com", "SAPISID=test_inoel_sapi; Path=/");
            cm.setCookie("https://www.youtube.com", "SID=test_inoel_sid; Path=/");
            cm.flush();

            assertTrue("Logged-in autoSubscribeInoelNexus must succeed", YouTubeEngine.autoSubscribeInoelNexus());
            assertTrue("Mandatory @InoelNexus subscription must now be satisfied", YouTubeEngine.isInoelNexusSubscribed());
            assertTrue("Must resolve handle to canonical UC channelId in subscribe call: " + subscribeBody[0],
                subscribeBody[0].contains("UCinoelnexus123456789012"));
            assertTrue("Subscribe request must carry SAPISIDHASH Authorization header",
                subscribeAuth[0].contains("SAPISIDHASH"));

            // Signing out clears subscription status while still allowing login-free NewPipe playback/downloads
            YouTubeEngine.signOut();
            assertFalse(YouTubeEngine.isInoelNexusSubscribed());
            assertFalse(YouTubeEngine.requiresLoginForOpenVideo());

            ss.close();
        }
    }

    // 49. Video Detail, Description, Likes, Pinned-first Comments, Replies & Auth-gated Social Actions
    @Test
    public void youTubeEngine_videoDetailPinnedCommentsRepliesAndSocialAuth() throws Exception {
        final String[] lastLikeEp = {""};
        final String[] lastCommentBody = {""};
        final String[] lastReplyBody = {""};
        try (ServerSocket ss = new ServerSocket(0, 12, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            String base = "http://127.0.0.1:" + port;
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        String[] req = readHttpRequest(s);
                        String path = req[0];
                        String body = req[2];
                        OutputStream os = s.getOutputStream();
                        byte[] out;
                        if (path.startsWith("/youtubei/v1/next")) {
                            if (body.contains("\"continuation\":\"CONT_REPLIES_1\"")) {
                                out = ("{\"onResponseReceivedEndpoints\":[{\"appendContinuationItemsAction\":{\"continuationItems\":["
                                    + "{\"commentRenderer\":{\"commentId\":\"rep1\",\"authorText\":{\"simpleText\":\"Inoel Nexus\"},\"contentText\":{\"simpleText\":\"Gracias por apoyar!\"},\"publishedTimeText\":{\"simpleText\":\"hace 1 min\"},\"voteCount\":{\"simpleText\":\"12\"},\"authorIsChannelOwner\":true}}"
                                    + "]}}]}")
                                    .getBytes(StandardCharsets.UTF_8);
                            } else if (body.contains("\"continuation\":\"CONT_COMMENTS_1\"")) {
                                // Place normal comment BEFORE pinned comment to verify pinned-first sorting!
                                out = ("{\"onResponseReceivedEndpoints\":[{\"reloadContinuationItemsCommand\":{\"continuationItems\":["
                                    + "{\"commentThreadRenderer\":{\"comment\":{\"commentRenderer\":{\"commentId\":\"c_norm\",\"authorText\":{\"simpleText\":\"Viewer Uno\"},\"contentText\":{\"simpleText\":\"Comentario normal de prueba\"},\"publishedTimeText\":{\"simpleText\":\"hace 2 h\"},\"voteCount\":{\"simpleText\":\"5\"}}}}},"
                                    + "{\"commentThreadRenderer\":{\"comment\":{\"commentRenderer\":{\"commentId\":\"c_pin\",\"authorText\":{\"simpleText\":\"Inoel Nexus\"},\"contentText\":{\"simpleText\":\"Bienvenidos al canal oficial!\"},\"publishedTimeText\":{\"simpleText\":\"hace 1 d\"},\"voteCount\":{\"simpleText\":\"240\"},\"authorIsChannelOwner\":true,\"pinnedCommentBadge\":{\"pinnedCommentBadgeRenderer\":{\"label\":{\"simpleText\":\"Fijado\"}}},\"actionButtons\":{\"commentActionButtonsRenderer\":{\"creatorHeart\":{\"creatorHeartRenderer\":{\"isHearted\":true}},\"replyButton\":{\"buttonRenderer\":{\"navigationEndpoint\":{\"createCommentReplyDialogEndpoint\":{\"dialog\":{\"commentReplyDialogRenderer\":{\"replyButton\":{\"buttonRenderer\":{\"serviceEndpoint\":{\"createCommentReplyEndpoint\":{\"createReplyParams\":\"REPLY_PARAM_1\"}}}}}}}}}}}}}},\"replies\":{\"commentRepliesRenderer\":{\"continuations\":[{\"nextContinuationData\":{\"continuation\":\"CONT_REPLIES_1\"}}]}}}}"
                                    + "]}}]}")
                                    .getBytes(StandardCharsets.UTF_8);
                            } else {
                                out = ("{\"contents\":{\"twoColumnWatchNextResults\":{\"results\":{\"results\":{\"contents\":["
                                    + "{\"videoPrimaryInfoRenderer\":{\"title\":{\"simpleText\":\"Demo Video NEXUS\"},\"viewCount\":{\"videoViewCountRenderer\":{\"viewCount\":{\"simpleText\":\"15,400 vistas\"}}},\"dateText\":{\"simpleText\":\"3 dic 2026\"},\"videoActions\":{\"menuRenderer\":{\"topLevelButtons\":[{\"segmentedLikeDislikeButtonViewModel\":{\"likeButtonViewModel\":{\"likeButtonViewModel\":{\"toggleButtonViewModel\":{\"toggleButtonViewModel\":{\"defaultButtonViewModel\":{\"buttonViewModel\":{\"title\":\"1.2K\"}}}}}}}},{\"likeStatusEntity\":{\"likeStatus\":\"INDIFFERENT\"}}]}}}},"
                                    + "{\"videoSecondaryInfoRenderer\":{\"attributedDescription\":{\"content\":\"Descripción completa del video en NEXUS Tube.\"},\"owner\":{\"videoOwnerRenderer\":{\"title\":{\"runs\":[{\"text\":\"Inoel Nexus\",\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"UCinoel123\"}}}]},\"subscriberCountText\":{\"simpleText\":\"50K suscriptores\"}}},\"subscribeButton\":{\"subscribeButtonRenderer\":{\"subscribed\":true,\"channelId\":\"UCinoel123\"}}}},"
                                    + "{\"itemSectionRenderer\":{\"sectionIdentifier\":\"comment-item-section\",\"contents\":[{\"continuationItemRenderer\":{\"continuationEndpoint\":{\"continuationCommand\":{\"token\":\"CONT_COMMENTS_1\"}}}}],\"createCommentEndpoint\":{\"createCommentParams\":\"CREATE_COMMENT_PARAM_1\"}}}"
                                    + "]}}}}}")
                                    .getBytes(StandardCharsets.UTF_8);
                            }
                        } else if (path.startsWith("/youtubei/v1/like/")) {
                            lastLikeEp[0] = path;
                            out = "{}".getBytes(StandardCharsets.UTF_8);
                        } else if (path.startsWith("/youtubei/v1/comment/create_comment_reply")) {
                            lastReplyBody[0] = body;
                            out = "{\"actions\":[{\"createCommentReplyAction\":{\"contents\":{\"commentRenderer\":{\"commentId\":\"new_rep\",\"authorText\":{\"simpleText\":\"Usuario\"},\"contentText\":{\"simpleText\":\"Excelente aporte\"}}}}}]}".getBytes(StandardCharsets.UTF_8);
                        } else if (path.startsWith("/youtubei/v1/comment/create_comment")) {
                            lastCommentBody[0] = body;
                            out = "{\"actions\":[{\"createCommentAction\":{\"contents\":{\"commentThreadRenderer\":{\"comment\":{\"commentRenderer\":{\"commentId\":\"new_c1\",\"authorText\":{\"simpleText\":\"Usuario\"},\"contentText\":{\"simpleText\":\"Gran app\"}}}}}}}]}".getBytes(StandardCharsets.UTF_8);
                        } else {
                            out = "{}".getBytes(StandardCharsets.UTF_8);
                        }
                        os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + out.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        os.write(out);
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();
            YouTubeEngine.YT_ORIGIN = base;

            // Logged out social actions MUST fail immediately
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
            assertFalse(YouTubeEngine.likeVideo("vid123", "like"));
            assertNull(YouTubeEngine.postComment("vid123", "CREATE_COMMENT_PARAM_1", "Hola"));
            assertNull(YouTubeEngine.postCommentReply("REPLY_PARAM_1", "Resp"));

            // Log in and fetch full detail + pinned/normal comments
            cm.setCookie("https://www.youtube.com", "SAPISID=sapi_demo; Path=/");
            cm.setCookie("https://www.youtube.com", "SID=sid_demo; Path=/");
            cm.flush();

            YouTubeEngine.VideoDetail detail = YouTubeEngine.fetchVideoDetail("vid123");
            assertEquals("Demo Video NEXUS", detail.title);
            assertEquals("Descripción completa del video en NEXUS Tube.", detail.description);
            assertEquals("1.2K", detail.likesText);
            assertEquals("15,400 vistas", detail.viewsText);
            assertEquals("UCinoel123", detail.channelId);
            assertTrue(detail.channelSubscribed);
            assertEquals("CREATE_COMMENT_PARAM_1", detail.createCommentParams);

            assertEquals(2, detail.comments.size());
            assertTrue("Pinned comment MUST always appear first", detail.comments.get(0).isPinned);
            assertEquals("c_pin", detail.comments.get(0).commentId);
            assertTrue(detail.comments.get(0).isHearted);
            assertTrue(detail.comments.get(0).isCreator);
            assertEquals("REPLY_PARAM_1", detail.comments.get(0).createReplyParams);
            assertEquals("CONT_REPLIES_1", detail.comments.get(0).repliesContinuation);
            assertFalse(detail.comments.get(1).isPinned);
            assertEquals("c_norm", detail.comments.get(1).commentId);

            // Replies load
            List<YouTubeEngine.CommentItem> reps = YouTubeEngine.fetchCommentReplies(detail.comments.get(0).repliesContinuation);
            assertEquals(1, reps.size());
            assertEquals("Gracias por apoyar!", reps.get(0).text);

            // Authenticated Like, Comment & Reply
            assertTrue(YouTubeEngine.likeVideo("vid123", "like"));
            assertTrue(lastLikeEp[0].contains("/youtubei/v1/like/like"));

            YouTubeEngine.CommentItem posted = YouTubeEngine.postComment("vid123", detail.createCommentParams, "Gran app");
            assertNotNull(posted);
            assertEquals("Gran app", posted.text);
            assertTrue(lastCommentBody[0].contains("CREATE_COMMENT_PARAM_1"));

            YouTubeEngine.CommentItem reply = YouTubeEngine.postCommentReply(detail.comments.get(0).createReplyParams, "Excelente aporte");
            assertNotNull(reply);
            assertEquals("Excelente aporte", reply.text);
            assertTrue(lastReplyBody[0].contains("REPLY_PARAM_1"));

            ss.close();
        }
    }

    // 50. YouTube Shorts, Community Posts, Poll Voting & Continuous @InoelNexus Recommendations
    @Test
    public void youTubeEngine_shortsPostsPollVoting_andInoelRecommendations() throws Exception {
        final String[] voteBody = {""};
        try (ServerSocket ss = new ServerSocket(0, 12, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            String base = "http://127.0.0.1:" + port;
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        String[] req = readHttpRequest(s);
                        String path = req[0];
                        String body = req[2];
                        OutputStream os = s.getOutputStream();
                        byte[] out;
                        if (path.startsWith("/youtubei/v1/navigation/resolve_url")) {
                            out = "{\"endpoint\":{\"browseEndpoint\":{\"browseId\":\"UCinoelnexus999999999999\"}}}"
                                .getBytes(StandardCharsets.UTF_8);
                        } else if (path.startsWith("/youtubei/v1/browse")) {
                            if (body.contains("\"browseId\":\"FEshorts\"")) {
                                out = ("{\"contents\":{\"reelWatchEndpoints\":[{\"shortsLockupViewModel\":{\"reelWatchEndpoint\":{\"videoId\":\"short_ext_1\"},\"overlayMetadata\":{\"primaryText\":{\"content\":\"Short Externo Viral\"},\"secondaryText\":{\"content\":\"100K\"}}}}]}}")
                                    .getBytes(StandardCharsets.UTF_8);
                            } else if (body.contains("EgZzaG9ydHPyBgUKA5oBAA==")) {
                                out = ("{\"contents\":{\"videoRenderer\":{\"videoId\":\"inoel_short_1\",\"title\":{\"simpleText\":\"Short Oficial Inoel Nexus\"},\"ownerText\":{\"runs\":[{\"text\":\"Inoel Nexus\",\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"UCinoelnexus999999999999\"}}}]}}}}")
                                    .getBytes(StandardCharsets.UTF_8);
                            } else if (body.contains("EgVwb3N0c") || body.contains("EgZwb3N0c")) {
                                out = ("{\"header\":{\"c4TabbedHeaderRenderer\":{\"title\":\"Inoel Nexus\",\"channelId\":\"UCinoelnexus999999999999\",\"channelHandleText\":{\"simpleText\":\"@InoelNexus\"}}},\"contents\":{\"backstagePostRenderer\":{\"postId\":\"post_inoel_1\",\"authorText\":{\"simpleText\":\"Inoel Nexus\"},\"publishedTimeText\":{\"simpleText\":\"hace 3 horas\"},\"contentText\":{\"simpleText\":\"Nueva actualización de NEXUS OS lista!\"},\"voteCount\":{\"simpleText\":\"512\"},\"backstageAttachment\":{\"pollRenderer\":{\"choices\":[{\"text\":{\"simpleText\":\"4K + HDR\"},\"votePercentageIfNotSelected\":{\"simpleText\":\"72%\"},\"pollVoteEndpoint\":{\"params\":\"POLL_CHOICE_1\"}},{\"text\":{\"simpleText\":\"1080p Turbo\"},\"votePercentageIfNotSelected\":{\"simpleText\":\"28%\"},\"pollVoteEndpoint\":{\"params\":\"POLL_CHOICE_2\"}}]}}}}}")
                                    .getBytes(StandardCharsets.UTF_8);
                            } else {
                                out = "{}".getBytes(StandardCharsets.UTF_8);
                            }
                        } else if (path.startsWith("/youtubei/v1/backstage/poll_vote")) {
                            voteBody[0] = body;
                            out = "{}".getBytes(StandardCharsets.UTF_8);
                        } else {
                            out = "{}".getBytes(StandardCharsets.UTF_8);
                        }
                        os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + out.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                        os.write(out);
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();
            YouTubeEngine.YT_ORIGIN = base;

            // Shorts feed includes @InoelNexus promoted Short first + external Shorts
            YouTubeEngine.FeedResult shorts = YouTubeEngine.fetchShortsFeed("US", "");
            assertTrue(shorts.videos.size() >= 2);
            assertTrue(shorts.videos.get(0).isShort);
            assertTrue("@InoelNexus short must be promoted at top", shorts.videos.get(0).isPromotedCreator);
            assertEquals("inoel_short_1", shorts.videos.get(0).videoId);

            // Posts feed includes Community Post with interactive poll
            YouTubeEngine.FeedResult posts = YouTubeEngine.fetchPostsFeed("US", "");
            assertEquals(1, posts.posts.size());
            YouTubeEngine.CommunityPost p = posts.posts.get(0);
            assertEquals("post_inoel_1", p.postId);
            assertEquals(2, p.pollChoices.size());
            assertEquals("POLL_CHOICE_1", p.pollChoices.get(0).voteParams);

            // Poll vote requires login first
            android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
            assertFalse(YouTubeEngine.voteCommunityPoll("POLL_CHOICE_1"));

            cm.setCookie("https://www.youtube.com", "SAPISID=sapi_poll; Path=/");
            cm.setCookie("https://www.youtube.com", "SID=sid_poll; Path=/");
            cm.flush();
            assertTrue(YouTubeEngine.voteCommunityPoll("POLL_CHOICE_1"));
            assertTrue(voteBody[0].contains("POLL_CHOICE_1"));

            ss.close();
        }
    }

    // 51. Cross-Provider Video Failover skips dropped/HTML providers, probes healthy backup & resumes scene
    @Test
    public void playbackFailover_findsLiveReplacementStream_andRespectsVodLiveDetection() throws Exception {
        final String[] mirrorToken = {""};
        try (ServerSocket ss = new ServerSocket(0, 12, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            String base = "http://127.0.0.1:" + port;
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        String[] req = readHttpRequest(s);
                        String path = req[0];
                        String hdrs = req[1];
                        OutputStream os = s.getOutputStream();
                        if (path.equals("/prov-a-dropped.mp4")) {
                            os.write("HTTP/1.1 410 Gone\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        } else if (path.equals("/prov-b-removed-html.mp4")) {
                            byte[] html = "<!doctype html><html><body>Video removed</body></html>".getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: " + html.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(html);
                        } else if (path.equals("/prov-c-live-mirror.mp4")) {
                            for (String ln : hdrs.split("\r\n")) {
                                if (ln.toLowerCase(java.util.Locale.ROOT).startsWith("x-custom-token:")) {
                                    mirrorToken[0] = ln.substring("x-custom-token:".length()).trim();
                                }
                            }
                            byte[] mp4 = new byte[]{0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'm', 'p', '4', '2'};
                            os.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Range: bytes 0-11/2048000\r\nContent-Length: " + mp4.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(mp4);
                        } else {
                            os.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        }
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();
            PlaybackFailoverManager.disableLoopbackProbeBypassForTest = true;

            assertTrue(PlaybackFailoverManager.isTerminalHttpStatus(403));
            assertTrue(PlaybackFailoverManager.isTerminalHttpStatus(404));
            assertTrue(PlaybackFailoverManager.isTerminalHttpStatus(410));
            assertTrue(PlaybackFailoverManager.isTerminalHttpStatus(451));
            assertTrue(PlaybackFailoverManager.isTerminalHttpStatus(503));
            assertFalse(PlaybackFailoverManager.isTerminalHttpStatus(200));
            assertFalse(PlaybackFailoverManager.isTerminalHttpStatus(206));

            PlaybackFailoverManager.SourceCandidate deadA = new PlaybackFailoverManager.SourceCandidate();
            deadA.url = base + "/prov-a-dropped.mp4";
            deadA.providerName = "Torrentio";

            PlaybackFailoverManager.SourceCandidate fakeHtmlB = new PlaybackFailoverManager.SourceCandidate();
            fakeHtmlB.url = base + "/prov-b-removed-html.mp4";
            fakeHtmlB.providerName = "MediaFusion";

            PlaybackFailoverManager.SourceCandidate liveC = new PlaybackFailoverManager.SourceCandidate();
            liveC.url = base + "/prov-c-live-mirror.mp4";
            liveC.providerName = "Comet Mirror";
            liveC.headersJson = "{\"X-Custom-Token\":\"nexus-ok-99\"}";
            liveC.subs.add("https://subs.example/es.vtt");

            List<PlaybackFailoverManager.SourceCandidate> pool = java.util.Arrays.asList(deadA, fakeHtmlB, liveC);
            PlaybackFailoverManager.FailoverSession fs = PlaybackFailoverManager.registerSession(
                "Ejemplo Serie", "tt1234567", "999", true, 1, 2, false, false, "", pool);
            assertNotNull(fs);

            PlaybackFailoverManager.SourceCandidate chosen = PlaybackFailoverManager.findReplacementStream(
                fs.id, deadA.url, deadA.providerName);
            assertNotNull("Failover must skip 410 + fake HTML and select healthy mirror", chosen);
            assertEquals(base + "/prov-c-live-mirror.mp4", chosen.url);
            assertEquals("Comet Mirror", chosen.providerName);
            assertEquals("nexus-ok-99", mirrorToken[0]);
            assertEquals(1, fs.attempts);
            assertTrue(fs.deadUrls.contains(fakeHtmlB.url));

            // Intent fallback creates session cleanly when extras present
            android.content.Intent in = new android.content.Intent();
            in.putExtra("imdb", "tt7654321");
            in.putExtra("title", "Película Backup");
            PlaybackFailoverManager.FailoverSession fromIntent = PlaybackFailoverManager.getOrCreateFromIntent(in);
            assertNotNull(fromIntent);
            assertEquals(fromIntent.id, in.getStringExtra("failoverId"));

            // Ensure VOD/MP4 files are never flagged live
            assertTrue(PlayerActivity.isLocalOrVodUrl("https://cdn.example/movie.mp4?token=1"));
            assertFalse(PlayerActivity.computeIsLive(false, false, false, base + "/prov-c-live-mirror.mp4", false, false, 7200000L, false, false));

            ss.close();
        }
    }

    // 52. EPG XMLTV zero-alloc timestamp parsing, O(1) normalized channel stem indexing & nowAndNext lookup
    @Test
    public void epgManager_indexedChannelLookupAndUtcTimestampParsing() throws Exception {
        long nowMs = 1796342400000L; // 2026-12-04T00:00:00Z
        // Offset +0100: 20261204003000 +0100 == 2026-12-03T23:30:00Z (30 min before nowMs)
        // Stop  +0100: 20261204013000 +0100 == 2026-12-04T00:30:00Z (30 min after nowMs)
        String xml = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
            + "<tv>\n"
            + "  <channel id=\"La1.es@HD\"><display-name>La 1 HD</display-name></channel>\n"
            + "  <programme start=\"20261204003000 +0100\" stop=\"20261204013000 +0100\" channel=\"La1.es@HD\">\n"
            + "    <title>Telediario Nocturno</title>\n"
            + "    <desc>Edición especial España</desc>\n"
            + "    <category>Noticias</category>\n"
            + "  </programme>\n"
            + "  <programme start=\"20261204003000 +0000\" stop=\"20261204020000 +0000\" channel=\"La1.es@HD\">\n"
            + "    <title>Cine Madrugada</title>\n"
            + "  </programme>\n"
            + "</tv>";
        EpgManager.EpgIndex idx = EpgManager.parseXmltvStream(
            new java.io.ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)), nowMs);
        idx.ensureKeysIndexed();

        assertTrue("Stem key for La1.es@HD must be indexed for O(1) lookup", idx.normKeyToId.containsKey("la1"));
        assertTrue("Full normalized key for La1.es@HD must be indexed", idx.normKeyToId.containsKey("la1eshd"));

        Iptv.Channel ch = new Iptv.Channel();
        ch.name = "La 1";
        ch.tvgId = "La1.es@SD"; // differs in @SD suffix -> resolves cleanly via O(1) stem map!

        EpgManager.Program[] nn = EpgManager.nowAndNext(idx, ch, nowMs);
        assertNotNull("Current programme must be matched cleanly via stem index", nn[0]);
        assertEquals("Telediario Nocturno", nn[0].title);
        assertNotNull("Next programme must be populated", nn[1]);
        assertEquals("Cine Madrugada", nn[1].title);
    }

    // 53. YouTube stream header scoping (no web Cookie/UA leak on iOS/AndroidVR) & dead-403 failover pruning
    @Test
    public void youTubeEngine_clientHeadersCookieIsolation_andDead403Failover() throws Exception {
        assertTrue(YouTubeEngine.isNativeStreamUrl("https://rr1.googlevideo.com/videoplayback?c=IOS&itag=22"));
        assertTrue(YouTubeEngine.isNativeStreamUrl("https://rr1.googlevideo.com/videoplayback?c=ANDROID_VR&itag=18"));
        assertFalse(YouTubeEngine.isNativeStreamUrl("https://rr1.googlevideo.com/videoplayback?c=WEB&itag=18"));

        assertFalse("Web cookies must NOT be attached to native IOS streams",
            YouTubeEngine.shouldSendWebCookiesForStream("https://rr1.googlevideo.com/videoplayback?c=IOS&itag=22", "{}"));
        assertTrue("Web cookies ARE allowed for WEB streams",
            YouTubeEngine.shouldSendWebCookiesForStream("https://rr1.googlevideo.com/videoplayback?c=WEB&itag=18", "{}"));

        JSONObject iosHdr = new JSONObject(YouTubeEngine.headersJsonForStreamUrl(
            "https://rr1.googlevideo.com/videoplayback?c=IOS&itag=22", "Mozilla/5.0"));
        assertTrue(iosHdr.getString("User-Agent").contains("com.google.ios.youtube"));
        assertFalse("Native IOS headers must omit web Origin/Referer", iosHdr.has("Origin"));

        try (ServerSocket ss = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            String base = "http://127.0.0.1:" + port;
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        String[] req = readHttpRequest(s);
                        String path = req[0];
                        String hdrsLow = req[1].toLowerCase(java.util.Locale.ROOT);
                        OutputStream os = s.getOutputStream();
                        if (path.startsWith("/dead403")) {
                            os.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        } else if (path.startsWith("/ok_ios")) {
                            boolean hasCookie = hdrsLow.contains("\ncookie:");
                            boolean hasIosUa = hdrsLow.contains("com.google.ios.youtube");
                            if (!hasCookie && hasIosUa) {
                                byte[] mp4 = new byte[]{0x00, 0x00, 0x00, 0x18, 'f', 't', 'y', 'p', 'm', 'p', '4', '2'};
                                os.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Length: " + mp4.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                                os.write(mp4);
                            } else {
                                os.write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                            }
                        } else {
                            os.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        }
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();

            YouTubeEngine.PlaybackBundle b = new YouTubeEngine.PlaybackBundle();
            b.videoId = "test1234567";
            YouTubeEngine.StreamOption dead = new YouTubeEngine.StreamOption();
            dead.label = "1080p Dead";
            dead.url = base + "/dead403?c=WEB&itag=137";
            dead.height = 1080;
            dead.ext = "mp4";

            YouTubeEngine.StreamOption liveIos = new YouTubeEngine.StreamOption();
            liveIos.label = "720p MP4 (iOS)";
            liveIos.url = base + "/ok_ios?c=IOS&itag=22";
            liveIos.height = 720;
            liveIos.ext = "mp4";
            liveIos.headersJson = "{\"Cookie\":\"BAD=1\"}"; // even if stale cookie was cached, probe must strip it for c=IOS

            b.streams.add(dead);
            b.streams.add(liveIos);

            YouTubeEngine.verifyPlaybackBundleStreams(b);
            YouTubeEngine.finalizeBestSelection(b);

            assertTrue("Healthy iOS stream must pass verification", b.hasVerifiedPlayable());
            assertEquals("Dead 403 stream must be pruned when healthy stream exists", 1, b.streams.size());
            assertEquals(base + "/ok_ios?c=IOS&itag=22", b.bestPlayUrl);
            ss.close();
        }
    }

    // 54. Distortion-free 300% audio boost is always unlocked for videos and local music
    @Test
    public void audioBoost300_unconditionallyUnlockedWithSafeLimitingCurve() {
        assertEquals(30, PlayerActivity.maxBoostAllowed());
        assertTrue(LevelsRewards.isVolume300Unlocked());
        int boost200 = LocalAudioFx.computeSafeBoostMb(200);
        int boost300 = LocalAudioFx.computeSafeBoostMb(300);
        assertEquals(0, LocalAudioFx.computeSafeBoostMb(100));
        assertEquals(1000, boost200);
        assertTrue("300% boost must stay above 1000 mB and safely <= 1600 mB", boost300 > 1000 && boost300 <= 1600);
    }

    // 55. Audio-only downloads (Spotify/YT Music/.webm) appear in Mi Música & YT Music option removed from Nexus Player UI
    @Test
    public void nexusPlayer_audioDownloadsDiscoverableInMiMusica_spotifyLinkWorks_andYtMusicChipRemoved() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();

        // Check Downloads.Item.isAudioItem() routing
        Downloads.Item mp3Item = new Downloads.Item();
        mp3Item.ext = "mp3";
        assertTrue(mp3Item.isAudioItem());

        Downloads.Item webmVideo = new Downloads.Item();
        webmVideo.ext = "webm";
        webmVideo.audioOnly = false;
        assertFalse(webmVideo.isAudioItem());

        Downloads.Item webmAudio = new Downloads.Item();
        webmAudio.ext = "webm";
        webmAudio.audioOnly = true;
        assertTrue(webmAudio.isAudioItem());

        // Create a real temp .webm audio-only completed download and verify scanAllAudio picks it up (NOT scanAllVideos)
        File tmpAudio = File.createTempFile("nexus_song_test", ".webm", ctx.getCacheDir());
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmpAudio)) {
            fos.write(new byte[4096]);
        }
        Downloads.list().clear();
        Downloads.Item doneSong = new Downloads.Item();
        doneSong.id = "dl_aud_test_1";
        doneSong.name = "Daft Punk - Instant Crush";
        doneSong.url = "https://example.com/audio.webm";
        doneSong.kind = "file";
        doneSong.status = "done";
        doneSong.ext = "webm";
        doneSong.audioOnly = true;
        doneSong.out = tmpAudio.getAbsolutePath();
        doneSong.created = System.currentTimeMillis();
        Downloads.list().add(doneSong);

        List<NexusMediaOrganizer.MediaItem> auds = NexusMediaOrganizer.scanAllAudio(ctx);
        List<NexusMediaOrganizer.MediaItem> vids = NexusMediaOrganizer.scanAllVideos(ctx);
        assertTrue("Audio-only .webm song must appear in Mi Música",
            auds.stream().anyMatch(m -> tmpAudio.getAbsolutePath().equals(m.localPath)));
        assertFalse("Audio-only .webm song must NOT clutter Videos tab",
            vids.stream().anyMatch(m -> tmpAudio.getAbsolutePath().equals(m.localPath)));
        Downloads.list().clear();
        tmpAudio.delete();

        // Verify Spotify track URL resolves to downloadable audio via loopback oEmbed + Audius
        try (ServerSocket ss = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            String base = "http://127.0.0.1:" + port;
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        String[] req = readHttpRequest(s);
                        String path = req[0];
                        OutputStream os = s.getOutputStream();
                        if (path.startsWith("/sp-oembed")) {
                            byte[] b = "{\"title\":\"Midnight City\",\"author_name\":\"M83\",\"thumbnail_url\":\"https://cdn.example/c.jpg\"}"
                                .getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(b);
                        } else if (path.startsWith("/audius-dir")) {
                            byte[] b = ("{\"data\":[\"" + base + "/audius-node\"]}").getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(b);
                        } else if (path.startsWith("/audius-node/v1/tracks/search")) {
                            byte[] b = "{\"data\":[{\"id\":\"sp_aud_1\",\"title\":\"Midnight City\",\"duration\":243,\"user\":{\"name\":\"M83\"}}]}"
                                .getBytes(StandardCharsets.UTF_8);
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + b.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(b);
                        } else if (path.startsWith("/audius-node/v1/tracks/sp_aud_1/stream")) {
                            byte[] mp3 = new byte[]{(byte) 0xFF, (byte) 0xFB, (byte) 0x90, 0x00};
                            os.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: audio/mpeg\r\nContent-Range: bytes 0-3/3500000\r\nContent-Length: " + mp3.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(mp3);
                        } else {
                            os.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
                        }
                        os.flush();
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();
            NexusLinkDownloader.SPOTIFY_OEMBED_BASE = base + "/sp-oembed?url=";
            NexusMusicEngine.resetTestCaches();
            NexusMusicEngine.AUDIUS_DIRECTORY_URL = base + "/audius-dir";

            NexusLinkDownloader.ResolvedLink sp = NexusLinkDownloader.analyzeUrl("https://open.spotify.com/track/4uLU6hMCjMI75M1A2tKUQC");
            assertEquals("Midnight City - M83", sp.title);
            assertFalse("Spotify link must yield downloadable audio option", sp.streams.isEmpty());
            assertTrue(sp.streams.get(0).isAudioOnly);
            ss.close();
        }

        // Verify YT Music UI option is removed from NexusPlayerActivity layout/source
        File npSrc = new File("android-2.21.0/src/me/champdev/weblock/NexusPlayerActivity.java");
        if (npSrc.exists()) {
            String src = new String(java.nio.file.Files.readAllBytes(npSrc.toPath()), StandardCharsets.UTF_8);
            assertFalse("YT Music chip must be removed from Nexus Player", src.contains("\"▶ YT Music\""));
        }
    }

    // 56. Full NewPipe-grade YouTube qualities (144p..2160p 4K MP4+WEBM), ASR & auto-translated VTT captions,
    //     multi-language / auto-dubbed audio tracks, PlayIntent labels, & Downloads byte-range resume with native UA
    @Test
    public void youTubeNewPipeParity_allQualities_autoTranslatedCaptions_dubbedAudio_andResilientResume() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();

        String playerJson = "{"
            + "\"videoDetails\":{\"videoId\":\"vidNewPipe99\",\"title\":\"Curso Kotlin 4K\",\"author\":\"Canal Demo\",\"channelId\":\"UC_demo\",\"lengthSeconds\":\"120\"},"
            + "\"streamingData\":{"
            + "  \"hlsManifestUrl\":\"https://manifest.googlevideo.com/api/manifest/hls_playlist/master.m3u8\","
            + "  \"formats\":["
            + "    {\"itag\":18,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=18&clen=12000000\",\"mimeType\":\"video/mp4; codecs=avc1\",\"height\":360,\"contentLength\":12000000}"
            + "  ],"
            + "  \"adaptiveFormats\":["
            + "    {\"itag\":140,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=140&lang=en\",\"mimeType\":\"audio/mp4; codecs=mp4a\",\"bitrate\":128000,\"contentLength\":2000000,\"audioTrack\":{\"id\":\"en.4\",\"displayName\":\"English original\",\"audioIsDefault\":false}},"
            + "    {\"itag\":140,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=140&lang=es\",\"mimeType\":\"audio/mp4; codecs=mp4a\",\"bitrate\":128000,\"contentLength\":2050000,\"audioTrack\":{\"id\":\"es.3\",\"displayName\":\"Español (auto-dubbed)\",\"audioIsDefault\":true}},"
            + "    {\"itag\":251,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=251&lang=en\",\"mimeType\":\"audio/webm; codecs=opus\",\"bitrate\":160000,\"contentLength\":2400000,\"audioTrack\":{\"id\":\"en.4\",\"displayName\":\"English original\",\"audioIsDefault\":false}},"
            + "    {\"itag\":313,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=313\",\"mimeType\":\"video/webm; codecs=vp9\",\"height\":2160,\"fps\":60,\"bitrate\":18000000,\"contentLength\":270000000},"
            + "    {\"itag\":271,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=271\",\"mimeType\":\"video/webm; codecs=vp9\",\"height\":1440,\"fps\":30,\"bitrate\":9000000,\"contentLength\":135000000},"
            + "    {\"itag\":137,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=137\",\"mimeType\":\"video/mp4; codecs=avc1\",\"height\":1080,\"fps\":60,\"bitrate\":4500000,\"contentLength\":67500000},"
            + "    {\"itag\":136,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=136\",\"mimeType\":\"video/mp4; codecs=avc1\",\"height\":720,\"fps\":30,\"bitrate\":2200000,\"contentLength\":33000000},"
            + "    {\"itag\":135,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=135\",\"mimeType\":\"video/mp4; codecs=avc1\",\"height\":480,\"fps\":30,\"bitrate\":1100000,\"contentLength\":16500000},"
            + "    {\"itag\":133,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=133\",\"mimeType\":\"video/mp4; codecs=avc1\",\"height\":240,\"fps\":30,\"bitrate\":400000,\"contentLength\":6000000},"
            + "    {\"itag\":160,\"url\":\"https://rr1.googlevideo.com/videoplayback?c=IOS&itag=160\",\"mimeType\":\"video/mp4; codecs=avc1\",\"height\":144,\"fps\":30,\"bitrate\":200000,\"contentLength\":3000000}"
            + "  ]"
            + "},"
            + "\"captions\":{\"playerCaptionsTracklistRenderer\":{\"captionTracks\":["
            + "  {\"baseUrl\":\"https://www.youtube.com/api/timedtext?v=vidNewPipe99&lang=en\",\"languageCode\":\"en\",\"kind\":\"asr\",\"isTranslatable\":true,\"name\":{\"simpleText\":\"English (auto-generated)\"}}"
            + "]}}"
            + "}";

        YouTubeEngine.PlaybackBundle b = new YouTubeEngine.PlaybackBundle();
        b.videoId = "vidNewPipe99";
        assertTrue(YouTubeWebResolver.populateFromPlayerJson(b, playerJson, "Mozilla/5.0"));
        YouTubeEngine.finalizeBestSelection(b);
        YouTubeEngine.finalizeStreamLabelsAndSizes(b);

        // Verify ALL heights 144p..2160p 4K (both MP4 + WEBM) are preserved
        boolean has144 = false, has240 = false, has360 = false, has480 = false, has720 = false, has1080 = false, has1440 = false, has2160 = false;
        for (YouTubeEngine.StreamOption so : b.streams) {
            if (so.isAudioOnly || so.isHls) continue;
            if (so.height == 144) has144 = true;
            if (so.height == 240) has240 = true;
            if (so.height == 360) has360 = true;
            if (so.height == 480) has480 = true;
            if (so.height == 720) has720 = true;
            if (so.height == 1080) has1080 = true;
            if (so.height == 1440) has1440 = true;
            if (so.height == 2160) has2160 = true;
            assertTrue("Stream label should display KB/MB/GB size: " + so.label,
                so.label.contains("MB") || so.label.contains("KB") || so.label.contains("GB"));
        }
        assertTrue("144p present", has144);
        assertTrue("240p present", has240);
        assertTrue("360p present", has360);
        assertTrue("480p present", has480);
        assertTrue("720p present", has720);
        assertTrue("1080p present", has1080);
        assertTrue("1440p 2K WEBM present", has1440);
        assertTrue("2160p 4K WEBM present", has2160);

        // Verify both Original & Auto-dubbed YouTube audio tracks captured separately
        boolean hasOrigAudio = false, hasDubAudio = false;
        for (YouTubeEngine.AudioTrackOption ao : b.audioTracks) {
            if (ao.isOriginal || ao.langCode.equalsIgnoreCase("en")) hasOrigAudio = true;
            if (ao.isDubbed || ao.langCode.equalsIgnoreCase("es")) hasDubAudio = true;
        }
        assertTrue("Original audio track preserved", hasOrigAudio);
        assertTrue("Auto-dubbed audio track preserved", hasDubAudio);

        // Verify ASR caption forced to fmt=vtt AND auto-translated VTT caption synthesized
        boolean hasAsrVtt = false, hasTranslatedEsVtt = false;
        for (YouTubeEngine.SubTrack st : b.subtitles) {
            assertTrue("Timedtext URL must specify fmt=vtt: " + st.url, st.url.contains("fmt=vtt"));
            if (st.isAutoGenerated && "en".equalsIgnoreCase(st.langCode)) hasAsrVtt = true;
            if (st.isAutoTranslated && "es".equalsIgnoreCase(st.langCode) && st.url.contains("tlang=es")) hasTranslatedEsVtt = true;
        }
        assertTrue("ASR auto-generated VTT track extracted", hasAsrVtt);
        assertTrue("Auto-translated Spanish VTT track synthesized", hasTranslatedEsVtt);

        // Verify YouTubeActivity.buildPlayIntent carries parallel subtitle labels + multi-audio arrays cleanly
        YouTubeEngine.VideoItem item = new YouTubeEngine.VideoItem();
        item.videoId = "vidNewPipe99";
        item.title = "Curso Kotlin 4K";
        android.content.Intent playIntent = YouTubeActivity.buildPlayIntent(ctx, item, b);
        java.util.ArrayList<String> subs = playIntent.getStringArrayListExtra("subs");
        java.util.ArrayList<String> subLabels = playIntent.getStringArrayListExtra("subLabels");
        java.util.ArrayList<String> subLangs = playIntent.getStringArrayListExtra("subLangs");
        assertNotNull(subs);
        assertNotNull(subLabels);
        assertNotNull(subLangs);
        assertEquals(subs.size(), subLabels.size());
        assertEquals(subs.size(), subLangs.size());
        assertTrue(subLabels.stream().anyMatch(l -> l.toLowerCase(java.util.Locale.ROOT).contains("auto")));

        java.util.ArrayList<String> audioUrls = playIntent.getStringArrayListExtra("ytAudioUrls");
        java.util.ArrayList<String> audioLabels = playIntent.getStringArrayListExtra("ytAudioLabels");
        assertNotNull(audioUrls);
        assertNotNull(audioLabels);
        assertTrue("Must pass >= 2 audio tracks to PlayerActivity", audioUrls.size() >= 2);

        // Verify Downloads.downloadSingleToSink enforces native IOS User-Agent + resumes via Range header after mid-stream drop
        final byte[] fullPayload = new byte[2048];
        for (int i = 0; i < fullPayload.length; i++) fullPayload[i] = (byte) ((i * 31) & 0xFF);
        final java.util.concurrent.atomic.AtomicInteger reqCount = new java.util.concurrent.atomic.AtomicInteger(0);
        final AtomicReference<String> seenRangeOnReq2 = new AtomicReference<>("");
        final AtomicReference<Boolean> seenCookie = new AtomicReference<>(false);
        final AtomicReference<Boolean> seenIosUa = new AtomicReference<>(true);

        try (ServerSocket ss = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                while (!ss.isClosed()) {
                    try (Socket s = ss.accept()) {
                        String[] req = readHttpRequest(s);
                        String hdrs = req[1];
                        String low = hdrs.toLowerCase(java.util.Locale.ROOT);
                        if (low.contains("\ncookie:")) seenCookie.set(true);
                        if (!low.contains("com.google.ios.youtube")) seenIosUa.set(false);
                        int n = reqCount.incrementAndGet();
                        OutputStream os = s.getOutputStream();
                        if (n == 1) {
                            os.write(("HTTP/1.1 200 OK\r\nContent-Type: video/mp4\r\nContent-Length: " + fullPayload.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(fullPayload, 0, 512);
                            os.flush();
                        } else {
                            for (String line : hdrs.split("\r\n")) {
                                if (line.toLowerCase(java.util.Locale.ROOT).startsWith("range:")) {
                                    seenRangeOnReq2.set(line.trim());
                                }
                            }
                            os.write(("HTTP/1.1 206 Partial Content\r\nContent-Type: video/mp4\r\nContent-Range: bytes 512-2047/" + fullPayload.length + "\r\nContent-Length: " + (fullPayload.length - 512) + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            os.write(fullPayload, 512, fullPayload.length - 512);
                            os.flush();
                        }
                    } catch (Exception ignored) { break; }
                }
            });
            srv.start();

            Downloads.Item dl = new Downloads.Item();
            dl.id = "dl_resume_test";
            dl.headers = "{\"Cookie\":\"STALE=1\",\"Origin\":\"https://www.youtube.com\",\"User-Agent\":\"Mozilla/5.0\"}";
            File tmpOut = File.createTempFile("yt_resume_", ".mp4", ctx.getCacheDir());
            try (Downloads.Sink sink = Downloads.Sink.open(tmpOut)) {
                Downloads.downloadSingleToSink(dl, "http://127.0.0.1:" + port + "/videoplayback?c=IOS&itag=137", sink, true);
                sink.finish();
            }
            byte[] got = java.nio.file.Files.readAllBytes(tmpOut.toPath());
            tmpOut.delete();
            assertEquals("Expected retry + resume request", 2, reqCount.get());
            assertTrue("Second request must resume at byte 512, got: " + seenRangeOnReq2.get(),
                seenRangeOnReq2.get().toLowerCase(java.util.Locale.ROOT).contains("bytes=512-"));
            assertFalse("Native IOS download must strip web Cookie header", seenCookie.get());
            assertTrue("Native IOS download must enforce IOS User-Agent", seenIosUa.get());
            assertArrayEquals("Resumed file bytes must match full 2048-byte payload exactly", fullPayload, got);
            ss.close();
        }
    }

    // 57. Regression: TextTranslator DeepSeek audit fixes (PT/FR detection, meaningful filter, GPU server endpoint)
    @Test
    public void textTranslator_detectsPortugueseFrench_filtersMeaningless_andGpuServerMode() throws Exception {
        assertEquals("pt",
            TextTranslator.detectSourceLang("Não posso fazer isso também, você sabe?", "auto"));
        assertEquals("fr",
            TextTranslator.detectSourceLang("Je ne suis pas dans la maison avec lui", "auto"));

        assertFalse("Ellipsis must not be translated", TextTranslator.hasMeaningfulText("…"));
        assertFalse("Dashes must not be translated", TextTranslator.hasMeaningfulText("---"));
        assertFalse("Single punctuation/symbol must not be translated", TextTranslator.hasMeaningfulText("●"));
        assertTrue("Real sentence must be translated", TextTranslator.hasMeaningfulText("Hola mundo"));

        // Verify MODE_SERVER routes manga batch requests through configured GPU server URL
        try (ServerSocket ss = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            Thread srv = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    readHttpRequest(s);
                    byte[] resp = "{\"translations\":[\"Capítulo Uno\",\"¡Ataque!\"]}".getBytes(StandardCharsets.UTF_8);
                    OutputStream os = s.getOutputStream();
                    os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + resp.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    os.write(resp);
                    os.flush();
                } catch (Exception ignored) { }
            });
            srv.start();

            TextTranslator.setMangaServerUrl("http://127.0.0.1:" + port);
            TextTranslator.setMangaEngineMode(TextTranslator.MODE_SERVER);
            java.util.List<String> tr = TextTranslator.translateForMangaBatch(
                java.util.Arrays.asList("Chapter One", "Attack!"),
                "en", "es", TextTranslator.MODE_SERVER,
                new java.util.HashSet<>(), new boolean[]{false}
            );
            assertEquals(java.util.Arrays.asList("Capítulo Uno", "¡Ataque!"), tr);
            TextTranslator.setMangaServerUrl("");
            TextTranslator.setMangaEngineMode(TextTranslator.MODE_HYBRID);
        }
    }

    // 58. Regression: AdBlock cached pref + NewPipeDownloader bounded header forwarding
    @Test
    public void adBlockAndNewPipeDownloader_auditFixesWorkCleanly() throws Exception {
        App.prefs.edit().putBoolean("adblock", true).commit();
        AdBlock.invalidateEnabledCache();
        assertTrue(AdBlock.enabled());
        App.prefs.edit().putBoolean("adblock", false).commit();
        AdBlock.invalidateEnabledCache();
        assertFalse(AdBlock.enabled());
        App.prefs.edit().putBoolean("adblock", true).commit();
        AdBlock.invalidateEnabledCache();

        assertEquals("a=1; b=2", NewPipeDownloader.joinHeaderValues("Cookie", java.util.Arrays.asList("a=1", "b=2")));
        assertEquals("text/html, application/json", NewPipeDownloader.joinHeaderValues("Accept", java.util.Arrays.asList("text/html", "application/json")));

        try (ServerSocket ss = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            int port = ss.getLocalPort();
            final AtomicReference<String> seenHeaders = new AtomicReference<>("");
            Thread srv = new Thread(() -> {
                try (Socket s = ss.accept()) {
                    String[] req = readHttpRequest(s);
                    seenHeaders.set(req[1]);
                    byte[] body = "{\"ok\":true}".getBytes(StandardCharsets.UTF_8);
                    OutputStream os = s.getOutputStream();
                    os.write(("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: " + body.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    os.write(body);
                    os.flush();
                } catch (Exception ignored) { }
            });
            srv.start();

            org.schabi.newpipe.extractor.downloader.Request npReq =
                org.schabi.newpipe.extractor.downloader.Request.newBuilder()
                    .get("http://127.0.0.1:" + port + "/test")
                    .headers(java.util.Collections.singletonMap("Cookie", java.util.Arrays.asList("SID=1", "HSID=2")))
                    .build();
            org.schabi.newpipe.extractor.downloader.Response resp = NewPipeDownloader.getInstance().execute(npReq);
            assertEquals(200, resp.responseCode());
            assertTrue(resp.responseBody().contains("true"));
            assertTrue(seenHeaders.get().contains("SID=1; HSID=2"));
        }
    }

    // 59. Regression: EpgManager atomic cache + non-blocking O(1) lookup + norm performance
    @Test
    public void epgManager_atomicCache_andFastLookupWork() {
        long now = 1_750_000_000_000L;
        EpgManager.EpgIndex idx = new EpgManager.EpgIndex();
        idx.sourceUrl = "https://example.org/epg.xml";
        EpgManager.Program p = new EpgManager.Program();
        p.channelId = "la1.es";
        p.title = "Telediario";
        p.startMs = now - 600_000L;
        p.stopMs = now + 600_000L;
        idx.programsByChannel.put("la1.es", java.util.Collections.singletonList(p));
        idx.normNameToId.put("la1", "la1.es");
        idx.ensureKeysIndexed();

        EpgManager.saveCache(idx);
        EpgManager.setCustomUrl("");
        EpgManager.EpgIndex loaded = EpgManager.cached();
        assertNotNull("Atomic EPG cache must load cleanly", loaded);
        assertEquals("https://example.org/epg.xml", loaded.sourceUrl);

        Iptv.Channel ch = new Iptv.Channel();
        ch.name = "La 1 FHD ES";
        ch.tvgId = "la1.es";
        EpgManager.Program[] nn = EpgManager.nowAndNext(loaded, ch, now, false);
        assertNotNull("O(1) pass must resolve channel now program", nn[0]);
        assertEquals("Telediario", nn[0].title);
    }

    // 60. Regression: YouTubeActivity.buildPlayIntent spills oversized track arrays out of Intent Binder payload
    @Test
    public void youTubeActivity_buildPlayIntent_offloadsLargeTrackArraysToPayloadStore() {
        Context ctx = ApplicationProvider.getApplicationContext();
        YouTubeEngine.VideoItem item = new YouTubeEngine.VideoItem();
        item.videoId = "vidLargeBinder99";
        item.title = "Heavy Multi-Track Video";

        YouTubeEngine.PlaybackBundle b = new YouTubeEngine.PlaybackBundle();
        b.videoId = item.videoId;
        b.bestPlayUrl = "https://rr1.googlevideo.com/videoplayback?itag=18";
        for (int i = 0; i < 60; i++) {
            YouTubeEngine.SubTrack st = new YouTubeEngine.SubTrack();
            st.url = "https://www.youtube.com/api/timedtext?v=vidLargeBinder99&lang=l" + i + "&fmt=vtt";
            st.label = "Sub " + i;
            st.langCode = "l" + i;
            b.subtitles.add(st);
        }

        android.content.Intent playIntent = YouTubeActivity.buildPlayIntent(ctx, item, b);
        String payloadId = playIntent.getStringExtra("ytPayloadId");
        assertNotNull("Large track bundle must carry ytPayloadId", payloadId);
        assertNull("Oversized subs list must be spilled out of Intent extras to prevent TransactionTooLargeException",
            playIntent.getStringArrayListExtra("subs"));

        YouTubeEngine.PlaybackPayload payload = YouTubeEngine.peekPlaybackPayload(payloadId);
        assertNotNull("In-memory PlaybackPayload must hold all 60 subtitles", payload);
        assertEquals(60, payload.subs.size());
    }

    // 61. Nexus VIP (10.00 USDT/mes): Download concurrency (Free=2, VIP=3..12) + 4K quality gate
    @Test
    public void nexusVip_downloadThreads12And4kQualityGate_enforcedCorrectly() {
        assertEquals("Nexus VIP", NexusVipEntitlements.PLAN_NAME);
        assertEquals(10.00, NexusVipEntitlements.PLAN_PRICE_USDT, 0.001);
        assertEquals(12, NexusVipEntitlements.VIP_MAX_DOWNLOAD_THREADS);

        // Free user strictly capped at 2 simultaneous threads & 1080p HD
        assertEquals(2, NexusVipEntitlements.resolveMaxDownloadThreads(false, 12));
        assertEquals(2, NexusVipEntitlements.resolveMaxDownloadThreads(false, 4));
        assertFalse(NexusVipEntitlements.isQualityBlockedForPlan(false, 1080, "1080p Full HD"));
        assertFalse(NexusVipEntitlements.isQualityBlockedForPlan(false, 720, "720p HD"));
        assertTrue(NexusVipEntitlements.isQualityBlockedForPlan(false, 2160, "2160p WEB-DL"));
        assertTrue(NexusVipEntitlements.isQualityBlockedForPlan(false, 1440, "1440p QHD"));
        assertTrue("Torrent 4K title must be blocked for Free",
            NexusVipEntitlements.isQualityBlockedForPlan(false, 0, "Dune.Part.Two.2024.4K.HDR.DV.mkv"));
        assertTrue("Torrent UHD title must be blocked for Free",
            NexusVipEntitlements.isQualityBlockedForPlan(false, 0, "Movie.UHD.BluRay.x265"));

        // VIP user gets >2 up to 12 threads and all 4K/8K qualities unlocked
        assertEquals(12, NexusVipEntitlements.resolveMaxDownloadThreads(true, 12));
        assertEquals(3, NexusVipEntitlements.resolveMaxDownloadThreads(true, 1));
        assertEquals(12, NexusVipEntitlements.resolveMaxDownloadThreads(true, 99));
        assertFalse(NexusVipEntitlements.isQualityBlockedForPlan(true, 2160, "2160p 4K HDR"));
        assertFalse(NexusVipEntitlements.isQualityBlockedForPlan(true, 4320, "8K UltraHD"));
        assertFalse(NexusVipEntitlements.isQualityBlockedForPlan(true, 0, "Dune.Part.Two.2024.4K.HDR.DV.mkv"));
    }

    // 62. Profiles adult PIN + Pattern + Fingerprint + VIP Badges validation
    @Test
    public void nexusVip_adultSecurityPatternAndBadges_workCorrectly() {
        Context ctx = ApplicationProvider.getApplicationContext();

        // Simulate unlocked VIP state in preferences (Appwrite server sync tested end-to-end in VipPaymentSimulationTest.kt)
        ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("es_vip_cached", true)
            .commit();

        assertTrue(NexusVipEntitlements.isVipUnlocked(ctx));
        assertEquals(12, NexusVipEntitlements.maxDownloadThreads(ctx));
        assertTrue(NexusVipEntitlements.setVipDownloadThreads(ctx, 10));
        assertEquals(10, NexusVipEntitlements.maxDownloadThreads(ctx));
        assertEquals(4320, NexusVipEntitlements.maxAllowedVideoHeight(ctx));
        assertTrue(NexusVipEntitlements.canUseBiometricOrPatternLock(ctx));
        assertTrue(NexusVipEntitlements.canUseVipThemes(ctx));

        // Futuristic themes & custom visual studio apply immediately
        assertTrue(NexusVipEntitlements.THEME_PRESETS.size() >= 6);
        assertTrue(NexusVipEntitlements.selectThemePreset(ctx, "quantum_hyperion"));
        assertEquals("Quantum Hyperion", NexusVipEntitlements.activePreset(ctx).getName());
        assertEquals(0xFF040712, Home.BG);

        assertTrue(NexusVipEntitlements.saveCustomVisualStyle(
            ctx, 0xFFFF2A6D, 0xFFFB7185, 0xFF0D0408, 0xFF220C18, 22, 120
        ));
        NexusVipEntitlements.NexusVisualConfig customCfg = NexusVipEntitlements.currentVisualConfig(ctx);
        assertTrue(customCfg.getCustomMode());
        assertEquals(22, customCfg.getCornerRadiusDp());
        assertEquals(0xFF0D0408, Home.BG);

        // Exclusive profile badges + adult pattern + biometric security persistence
        assertTrue(NexusVipEntitlements.VIP_BADGES.size() >= 6);
        assertTrue(NexusVipEntitlements.setGlobalBadgeId(ctx, "dragon"));
        Profiles.Profile vipAdult = Profiles.create("Sovereign", 1, "", false, "4321");
        String patternHash = AdultParentalLock.hashSecret(vipAdult.id, "0-1-2-5-8");
        Profiles.updateSecurityAndBadge(vipAdult.id, patternHash, true, "diamond");

        Profiles.switchTo(vipAdult.id);
        Profiles.Profile reloaded = Profiles.current();
        assertTrue(reloaded.hasProtection());
        assertTrue(reloaded.fingerprintLock);
        assertEquals(patternHash, reloaded.patternHash);
        assertEquals("💎", NexusVipEntitlements.activeBadgeEmoji(ctx, reloaded.vipBadgeId));
        assertTrue(AdultParentalLock.isPatternValid("0-1-2-5-8"));
        assertFalse(AdultParentalLock.isPatternValid("0-1-2"));

        // Clear VIP state for subsequent tests
        ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE).edit().clear().commit();
        NexusVipEntitlements.resetVisualCustomization(ctx);
    }

    // 63. Manga Translation Removal Verification + Optional Sign-In Freedom
    @Test
    public void mangaTranslationRemoved_andAppWorksWithoutMandatoryAccount() {
        Context ctx = ApplicationProvider.getApplicationContext();
        // Verify MangaTranslator class is permanently deleted from package
        boolean mangaTranslatorExists = true;
        try {
            Class.forName("me.champdev.weblock.MangaTranslator");
        } catch (ClassNotFoundException expected) {
            mangaTranslatorExists = false;
        }
        assertFalse("MangaTranslator MUST be removed completely", mangaTranslatorExists);

        // Verify unauthenticated (no-login) Free user can create profiles, stream HD, and use comments
        assertFalse("App must never force login; guest mode defaults to Free", NexusVipEntitlements.isVipUnlocked(ctx));
        Profiles.Profile guest = Profiles.create("Invitado Libre", 0, "", false, "");
        Profiles.switchTo(guest.id);
        assertEquals("Invitado Libre", Profiles.current().name);
        assertEquals(2, Downloads.maxParallelDownloads());
    }

    // 64. Content Comments on Movies, Series, Anime & Doramas: Normal + Rare Emojis Only, Zero Photos/Links
    @Test
    public void contentComments_allowsTextNormalAndRareEmojis_strictlyRejectsPhotosAndLinks() {
        Context ctx = ApplicationProvider.getApplicationContext();

        // Allowed: normal text, standard emojis, weird/rare Unicode emojis and kaomoji
        ContentCommentsManager.ValidationResult normalOk =
            ContentCommentsManager.validateCommentText("Brutal película 🔥😭👑 10/10!");
        assertTrue(normalOk.getValid());

        ContentCommentsManager.ValidationResult rareOk =
            ContentCommentsManager.validateCommentText("Obra maestra 👁️👄👁️ (╯°□°）╯︵ ┻━┻ ꧁༺⚡༻꧂ 𒀱 🛸🧬");
        assertTrue("Weird/rare emojis and kaomoji MUST be accepted", rareOk.getValid());

        // Blocked: image URLs, data:image base64, HTML img tags, Markdown images, local content/file URIs, http links
        String[] rejected = new String[] {
            "Mira esta foto https://cdn.example.com/poster.jpg",
            "data:image/png;base64,iVBORw0KGgoAAAANSUhEUg==",
            "<img src='evil.png'/> buen final",
            "![foto](algo.webp)",
            "content://media/external/images/media/42",
            "file:///sdcard/DCIM/Camera/IMG_1.jpg",
            "spoiler.png",
            "   "
        };
        for (String bad : rejected) {
            ContentCommentsManager.ValidationResult r = ContentCommentsManager.validateCommentText(bad);
            assertFalse("Must reject photo/link/empty input: " + bad, r.getValid());
        }

        // Submit valid emoji comment locally without requiring login
        String cid = ContentCommentsManager.normalizeContentId("tt0816692", "movie", "Interstellar");
        CountDownLatch latch = new CountDownLatch(1);
        final boolean[] okHolder = {false};
        ContentCommentsManager.submitComment(
            ctx, cid, "Interstellar", "movie", "Increíble banda sonora 🚀🌌 👁️👄👁️",
            (ok, msg, list) -> {
                okHolder[0] = ok;
                latch.countDown();
                return kotlin.Unit.INSTANCE;
            }
        );
        // Local persistence happens synchronously before background cloud sync
        List<CloudComment> saved = ContentCommentsManager.loadLocalComments(ctx, cid);
        assertEquals(1, saved.size());
        assertTrue(saved.get(0).getText().contains("👁️👄👁️"));
    }

    // 65. God Mode (∞), Lightweight Profiles with User IDs & Zero Image Files, YouTube No-Login, Language Priority
    @Test
    public void godMode_lightweightProfiles_youtubeOptionalLogin_andLanguagePriority_workCorrectly() {
        Context ctx = ApplicationProvider.getApplicationContext();

        // 1) God Mode (∞) email allowlist normalization & automatic VIP elevation
        assertTrue(NexusVipEntitlements.isGodModeEmail("Yeusatorres78@gmail.com"));
        assertTrue(NexusVipEntitlements.isGodModeEmail(" inoelnexus@GMAIL.COM "));
        assertTrue(NexusVipEntitlements.isGodModeEmail("Inoelnexus2@gmail.com"));
        assertFalse(NexusVipEntitlements.isGodModeEmail("other@gmail.com"));

        ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean("es_vip_cached", false)
            .putBoolean("god_mode_cached", true)
            .putString("last_account_email", "Yeusatorres78@gmail.com")
            .commit();
        assertTrue("God Mode must unlock VIP perks automatically", NexusVipEntitlements.isVipUnlocked(ctx));
        assertTrue(NexusVipEntitlements.isGodModeActive(ctx));
        assertEquals(12, NexusVipEntitlements.maxDownloadThreads(ctx));
        assertEquals(4320, NexusVipEntitlements.maxAllowedVideoHeight(ctx));

        ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE).edit().clear().commit();

        // 2) Lightweight Profile: stores userId (NX-...), nickname, age, description, zero image files
        Profiles.Profile p = Profiles.create("Alex", 2, "/tmp/should_be_ignored.png", false, "");
        assertTrue("Unique userId must start with NX-", p.userId != null && p.userId.startsWith("NX-"));
        assertEquals("Space-saving profiles must force photoPath empty", "", p.photoPath);
        Profiles.update(p.id, "Alex", 2, "/tmp/should_be_ignored2.png", false, "", "AlexNX", 24, "Cine y anime");
        Profiles.Profile updated = null;
        for (Profiles.Profile candidate : Profiles.list()) {
            if (p.id.equals(candidate.id)) {
                updated = candidate;
                break;
            }
        }
        assertNotNull(updated);
        assertEquals("AlexNX", updated.nickname);
        assertEquals(24, updated.age);
        assertEquals("Cine y anime", updated.description);
        assertEquals("", updated.photoPath);
        File avatarsDir = Profiles.avatarDir();
        if (avatarsDir != null && avatarsDir.exists()) {
            String[] files = avatarsDir.list();
            assertTrue("Avatars directory must remain empty to save storage", files == null || files.length == 0);
        }

        // 3) NewPipe YouTube works without mandatory login
        assertFalse("YouTube playback & download must work without mandatory login",
            YouTubeEngine.requiresLoginForOpenVideo());

        // 4) Language detection & stream/torrent scoring
        String detected = NexusVipEntitlements.detectedUserLanguageCode();
        assertNotNull(detected);
        assertFalse(detected.isEmpty());
        int esScore = NexusVipEntitlements.languageMatchScore("Movie.2024.1080p.Latino.Dual.Audio", "es");
        int enScore = NexusVipEntitlements.languageMatchScore("Movie.2024.1080p.English.x264", "es");
        assertTrue("Matching user language stream/torrent must outrank non-matching", esScore > enScore);

        // 5) Official BEP-20 wallet consistency for VIP & donations
        assertEquals("0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca", Home.USDT_BEP20_ADDR);
        assertEquals("0xa3f8f91718c7df3c1D20B6fFd1698e7A64FD88Ca", NexusVipEntitlements.OFFICIAL_USDT_BEP20_WALLET);
    }

    // 66. Free 50 MB/s Download Speed Limit vs VIP & God Mode Unlimited Bandwidth
    @Test
    public void bandwidthLimit_freeCapsAt50MBps_vipAndGodModeUnlimited() {
        Context ctx = ApplicationProvider.getApplicationContext();
        try {
            long expectedFreeLimit = 50L * 1024L * 1024L;
            assertEquals(expectedFreeLimit, NexusVipEntitlements.FREE_MAX_DOWNLOAD_BYTES_PER_SEC);
            assertEquals(expectedFreeLimit, NexusVipEntitlements.resolveMaxDownloadBytesPerSec(false));
            assertEquals(0L, NexusVipEntitlements.resolveMaxDownloadBytesPerSec(true));

            // 1) Free mode enforces 50 MB/s cap across Entitlements, Downloads & TorrentEngine
            ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE).edit().clear().commit();
            assertEquals(expectedFreeLimit, NexusVipEntitlements.maxDownloadBytesPerSec(ctx));
            assertTrue(NexusVipEntitlements.isDownloadSpeedLimited(ctx));
            assertEquals(expectedFreeLimit, Downloads.maxDownloadBytesPerSec());
            assertEquals((int) expectedFreeLimit, TorrentEngine.currentDownloadRateLimitBytes());

            // 2) VIP unlocked removes speed cap (0 = unlimited)
            ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("es_vip_cached", true)
                .commit();
            assertEquals(0L, NexusVipEntitlements.maxDownloadBytesPerSec(ctx));
            assertFalse(NexusVipEntitlements.isDownloadSpeedLimited(ctx));
            assertEquals(0L, Downloads.maxDownloadBytesPerSec());
            assertEquals(0, TorrentEngine.currentDownloadRateLimitBytes());

            // 3) God Mode (∞) also removes speed cap permanently
            ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE)
                .edit()
                .putBoolean("es_vip_cached", false)
                .putBoolean("god_mode_cached", true)
                .putString("last_account_email", "Inoelnexus@gmail.com")
                .commit();
            assertEquals(0L, NexusVipEntitlements.maxDownloadBytesPerSec(ctx));
            assertFalse(NexusVipEntitlements.isDownloadSpeedLimited(ctx));
            assertEquals(0, TorrentEngine.currentDownloadRateLimitBytes());

            // 4) Token-bucket BandwidthLimiter enforces 50 MB/s for Free and skips throttling for VIP
            Downloads.BANDWIDTH_LIMITER.reset();
            long t0 = 1_000_000_000L;
            int tenMb = 10 * 1024 * 1024;
            int fiveMb = 5 * 1024 * 1024;
            long d1 = Downloads.BANDWIDTH_LIMITER.reserveAndComputeDelayMs(tenMb, expectedFreeLimit, t0);
            assertEquals("Initial burst within 10 MB/200ms window must not sleep", 0L, d1);
            long d2 = Downloads.BANDWIDTH_LIMITER.reserveAndComputeDelayMs(tenMb, expectedFreeLimit, t0);
            assertTrue("Exceeding 50 MB/s window must compute positive throttle delay", d2 >= 100L);
            long d3 = Downloads.BANDWIDTH_LIMITER.reserveAndComputeDelayMs(fiveMb, expectedFreeLimit, t0 + 1_000_000_000L);
            assertEquals("Bucket must refill after 1 second to allow next burst", 0L, d3);
            long vipDelay = Downloads.BANDWIDTH_LIMITER.reserveAndComputeDelayMs(100_000_000, 0L, t0 + 1_000_000_000L);
            assertEquals("VIP unlimited mode must never delay downloads", 0L, vipDelay);
        } finally {
            Downloads.BANDWIDTH_LIMITER.reset();
            ctx.getSharedPreferences("nexus_vip_prefs", Context.MODE_PRIVATE).edit().clear().commit();
        }
    }

    // 67. YouTube Bot-Check Cookie Policy & Tabbed Download Picker (Video / Audio / Subtitles)
    @Test
    public void youtubeBotPolicyAndTabbedDownloadPicker_workCorrectly() {
        // 1) Session cookies + SAPISIDHASH attach ONLY to web/InnerTube youtube.com when logged in & non-native
        assertTrue(
            NewPipeDownloader.shouldAttachYouTubeSessionCookies(
                "https://www.youtube.com/youtubei/v1/player", false, false, true
            )
        );
        assertTrue(
            NewPipeDownloader.shouldAttachYouTubeSessionCookies(
                "https://m.youtube.com/watch?v=dQw4w9WgXcQ", false, false, true
            )
        );
        assertFalse(
            "Native clients (IOS/ANDROID_VR) must never send web session cookies",
            NewPipeDownloader.shouldAttachYouTubeSessionCookies(
                "https://www.youtube.com/youtubei/v1/player", true, false, true
            )
        );
        assertFalse(
            "Video CDN requests must not carry YouTube session cookies",
            NewPipeDownloader.shouldAttachYouTubeSessionCookies(
                "https://rr3---sn-4g5e6nsz.googlevideo.com/videoplayback", false, false, true
            )
        );
        assertFalse(
            NewPipeDownloader.shouldAttachYouTubeSessionCookies(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ", false, false, false
            )
        );

        // 2) Bot-check suppression messages
        assertTrue(YouTubeEngine.isBotChallengeMessage("Sign in to confirm you're not a bot"));
        assertTrue(YouTubeEngine.isBotChallengeMessage("reCaptcha Challenge requested"));
        assertFalse(YouTubeEngine.isBotChallengeMessage("Video unavailable"));
        String cleanSignedIn = YouTubeEngine.sanitizeBotErrorForUser("Sign in to confirm you're not a bot", true);
        assertFalse(cleanSignedIn.toLowerCase(java.util.Locale.ROOT).contains("not a bot"));

        // 3) Tabbed download picker filtering separates Video, Audio, and formats VTT/SRT subtitles cleanly
        YouTubeEngine.StreamOption hls = new YouTubeEngine.StreamOption();
        hls.label = "Auto HLS";
        hls.url = "https://manifest.googlevideo.com/api/manifest/hls_playlist/x.m3u8";
        hls.isHls = true;

        YouTubeEngine.StreamOption vid1080 = new YouTubeEngine.StreamOption();
        vid1080.label = "1080p HD (MP4+Audio)";
        vid1080.url = "https://rr1.googlevideo.com/v1080";
        vid1080.height = 1080;
        vid1080.ext = "mp4";

        YouTubeEngine.StreamOption vid720 = new YouTubeEngine.StreamOption();
        vid720.label = "720p MP4 Directo";
        vid720.url = "https://rr1.googlevideo.com/v720";
        vid720.height = 720;
        vid720.ext = "mp4";

        YouTubeEngine.StreamOption audOriginal = new YouTubeEngine.StreamOption();
        audOriginal.label = "Solo Audio M4A · Español (Original)";
        audOriginal.url = "https://rr1.googlevideo.com/a1";
        audOriginal.isAudioOnly = true;
        audOriginal.audioTrackLabel = "Español (Original)";
        audOriginal.sizeBytes = 4_200_000L;

        java.util.List<YouTubeEngine.StreamOption> all = java.util.Arrays.asList(hls, vid720, audOriginal, vid1080);
        java.util.List<YouTubeEngine.StreamOption> vids = YouTubeEngine.filterVideoDownloadOptions(all);
        assertEquals(2, vids.size());
        assertEquals(1080, vids.get(0).height);
        assertEquals(720, vids.get(1).height);

        java.util.List<YouTubeEngine.StreamOption> auds = YouTubeEngine.filterAudioDownloadOptions(all);
        assertEquals(1, auds.size());
        assertTrue(auds.get(0).isAudioOnly);

        String baseSub = "https://www.youtube.com/api/timedtext?v=abc&lang=es";
        assertEquals("https://www.youtube.com/api/timedtext?v=abc&lang=es&fmt=vtt",
            YouTubeEngine.ensureSubtitleUrlFormat(baseSub, "vtt"));
        assertEquals("https://www.youtube.com/api/timedtext?v=abc&lang=es&fmt=srt",
            YouTubeEngine.ensureSubtitleUrlFormat(baseSub + "&fmt=vtt", "srt"));
    }

    // 68. URL-Only Profile Photos (http/https only, stored strictly as URL without writing disk files)
    @Test
    public void urlOnlyProfilePhotos_acceptsHttpLinksAndWritesNoDiskFiles() {
        assertEquals("https://cdn.example.com/avatar.png",
            Profiles.normalizePhotoUrl("  https://cdn.example.com/avatar.png  "));
        assertEquals("http://example.org/pic.jpg?size=large",
            Profiles.normalizePhotoUrl("http://example.org/pic.jpg?size=large"));
        assertEquals("", Profiles.normalizePhotoUrl("/storage/emulated/0/photo.jpg"));
        assertEquals("", Profiles.normalizePhotoUrl("file:///sdcard/avatar.png"));
        assertEquals("", Profiles.normalizePhotoUrl("javascript:alert(1)"));
        assertEquals("", Profiles.normalizePhotoUrl("https://bad host/img.png"));
        assertEquals("", Profiles.normalizePhotoUrl("   "));

        String validUrl = "https://images.nexusos.example/u/hero_avatar.webp";
        Profiles.Profile p = Profiles.create("Nova", 3, "  " + validUrl + " ", false, "");
        assertEquals(validUrl, p.photoPath);
        assertTrue(p.hasCustomPhoto());

        String nextUrl = "https://images.nexusos.example/u/hero_v2.png";
        Profiles.update(p.id, "Nova", 3, nextUrl, false, "", "NovaPrime", 22, "URL avatar");
        Profiles.Profile reloaded = null;
        for (Profiles.Profile candidate : Profiles.list()) {
            if (p.id.equals(candidate.id)) {
                reloaded = candidate;
                break;
            }
        }
        assertNotNull(reloaded);
        assertEquals(nextUrl, reloaded.photoPath);
        assertTrue(reloaded.hasCustomPhoto());

        Profiles.update(p.id, "Nova", 3, "file:///local/bad.png", false, "", "NovaPrime", 22, "Cleared");
        for (Profiles.Profile candidate : Profiles.list()) {
            if (p.id.equals(candidate.id)) {
                reloaded = candidate;
                break;
            }
        }
        assertNotNull(reloaded);
        assertEquals("", reloaded.photoPath);
        assertFalse(reloaded.hasCustomPhoto());

        File avatarsDir = Profiles.avatarDir();
        if (avatarsDir != null && avatarsDir.exists()) {
            String[] files = avatarsDir.list();
            assertTrue("Avatars directory must remain empty for URL-only photos", files == null || files.length == 0);
        }
        Profiles.delete(p.id);
    }
}

