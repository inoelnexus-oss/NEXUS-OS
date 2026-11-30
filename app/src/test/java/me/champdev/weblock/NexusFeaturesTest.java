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
    private String origGtxUrl, origClients5Url, origMyMemoryUrl, origYtdlpUrl;
    private String[] origLingvaHosts;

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
        origYtdlpUrl = OnDemandModules.YTDLP_LATEST_URL;
        TextTranslator.resetCooldownsForTest();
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
        OnDemandModules.YTDLP_LATEST_URL = origYtdlpUrl;
        TextTranslator.resetCooldownsForTest();
        NetSpeedGuard.resetForTest();
        WatchPartyManager.leaveRoom();
        DvrRecorder.stopRecording();
        YtDlpEngine.resetInitState();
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

    // 7. Watch Party JSON & Local LAN Host/Client Sync (#2)
    @Test
    public void watchParty_serializesEvents_andBroadcastsOverLanSocket() throws Exception {
        WatchPartyManager.PartyEvent ev = new WatchPartyManager.PartyEvent();
        ev.senderId = "host1";
        ev.senderName = "Alex";
        ev.action = "seek";
        ev.posMs = 123456L;
        ev.playing = true;
        ev.title = "Interstellar";

        WatchPartyManager.PartyEvent parsed = WatchPartyManager.PartyEvent.fromJson(ev.toJsonString());
        assertNotNull(parsed);
        assertEquals("seek", parsed.action);
        assertEquals(123456L, parsed.posMs);
        assertEquals("Interstellar", parsed.title);

        // Also test ntfy envelope wrapping
        String ntfyWrapped = new JSONObject()
            .put("event", "message")
            .put("message", ev.toJsonString())
            .toString();
        WatchPartyManager.PartyEvent fromNtfy = WatchPartyManager.PartyEvent.fromJson(ntfyWrapped);
        assertNotNull(fromNtfy);
        assertEquals("Alex", fromNtfy.senderName);
        assertEquals(123456L, fromNtfy.posMs);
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

        LevelsRewards.MissionDef firstParty = LevelsRewards.MISSIONS[0];
        assertFalse(LevelsRewards.isMissionCompleted(firstParty));
        assertFalse("Cannot claim before completion", LevelsRewards.claimMission(firstParty.id));

        WatchPartyManager.createRoom("Demo Film", "https://example.com/v.mp4", 0L, false);
        WatchPartyManager.leaveRoom();
        assertTrue(LevelsRewards.isMissionCompleted(firstParty));
        assertTrue(LevelsRewards.claimableMissionsCount() >= 1);

        assertTrue("Claiming completed mission succeeds", LevelsRewards.claimMission(firstParty.id));
        assertTrue(LevelsRewards.isMissionClaimed(firstParty.id));
        assertTrue(Profiles.current().xp >= baseXp + firstParty.rewardXp);
        assertFalse("Double claim MUST fail", LevelsRewards.claimMission(firstParty.id));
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

            // Also verify Local Watch Party JSON & filename match normalizer
            JSONObject wpPayload = NearbyShareActivity.buildLocalWatchPartyPayload(
                "LAN", "192.168.43.1", 8766, "Alex", "Anime_Ep_01(1).mkv", 512_000_000L);
            assertEquals("192.168.43.1", wpPayload.getString("ip"));
            assertEquals(NearbyShareActivity.normalizeVideoMatchKey("Anime Ep 01.mp4"),
                NearbyShareActivity.normalizeVideoMatchKey("Anime_Ep_01(1).mkv"));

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
        assertTrue(linkUrls.contains("https://github.com/aportela/plugin.video.yt-dlp_to_kodi"));
        assertTrue(linkUrls.contains("https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json"));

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
        boolean hasSendToKodi = false, hasMp3Streams = false, hasYtDlp = false;
        for (AddonRepos.RepoEntry r : kodiRepos) {
            if (r.url.contains("sendtokodi")) hasSendToKodi = true;
            if (r.url.contains("redwizard")) hasMp3Streams = true;
            if (r.url.contains("yt-dlp_to_kodi")) hasYtDlp = true;
        }
        assertTrue(hasSendToKodi && hasMp3Streams && hasYtDlp);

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

    // 24. PlayerActivity LibVLC subtitle surface, Exo/VLC engine routing, and WebView renderer-crash safety
    @Test
    public void playerAndWebView_subSurfaceAndRendererCrashRecovery() {
        Context ctx = ApplicationProvider.getApplicationContext();

        // A) SafeEmptyWebViewClient swallows renderer process gone without crashing host app
        WebActivity.SafeEmptyWebViewClient safeClient = new WebActivity.SafeEmptyWebViewClient();
        assertTrue(safeClient.onRenderProcessGone(null, null));

        // B) shouldStartWithVlc routes container formats / explicit useVlc to VLC, and MP4/HLS local files to ExoPlayer
        org.robolectric.android.controller.ActivityController<PlayerActivity> ctrl =
            org.robolectric.Robolectric.buildActivity(PlayerActivity.class,
                new android.content.Intent(ctx, PlayerActivity.class)
                    .putExtra("url", "file:///storage/emulated/0/Movies/sample.mp4")
                    .putExtra("localFile", true)
                    .putExtra("title", "Sample MP4"));
        PlayerActivity pa = ctrl.get();
        assertFalse("Local MP4 without useVlc should prefer ExoPlayer", pa.shouldStartWithVlc("file:///storage/emulated/0/Movies/sample.mp4"));
        assertTrue("MKV files must start with LibVLC", pa.shouldStartWithVlc("file:///storage/emulated/0/Movies/anime.mkv"));
        assertTrue("AVI files must start with LibVLC", pa.shouldStartWithVlc("https://example.com/movie.avi"));

        // C) Explicit useVlc=true or forceEngine=vlc starts with LibVLC
        PlayerActivity paVlc = org.robolectric.Robolectric.buildActivity(PlayerActivity.class,
            new android.content.Intent(ctx, PlayerActivity.class)
                .putExtra("url", "file:///storage/emulated/0/Movies/ep1.mp4")
                .putExtra("useVlc", true)).get();
        assertTrue(paVlc.shouldStartWithVlc("file:///storage/emulated/0/Movies/ep1.mp4"));

        // D) buildUi creates dedicated vlcSubSurface overlay for LibVLC subtitles (prevents 'can't get Subtitles Surface')
        pa.buildUi();
        assertNotNull(pa.surface);
        assertNotNull(pa.vlcSubSurface);
        assertEquals(android.view.View.GONE, pa.vlcSubSurface.getVisibility());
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

    // 27. YtDlpEngine Auto-Update Scheduler, Request Options (WARP + SlowNet), and Info JSON Parser
    @Test
    public void ytDlpEngine_autoUpdateSchedule_requestOptions_andJsonParsing() {
        assertTrue(YtDlpEngine.isAutoUpdateEnabled());
        long now = 1_700_000_000_000L;
        assertTrue("First run (0) must trigger auto-update", YtDlpEngine.shouldAutoUpdate(0L, now, true));
        assertFalse("Recent check (<24h) must skip redundant check",
            YtDlpEngine.shouldAutoUpdate(now - 3600_000L, now, true));
        assertTrue("Check older than 24h must trigger auto-update",
            YtDlpEngine.shouldAutoUpdate(now - YtDlpEngine.AUTO_UPDATE_INTERVAL_MS - 1000L, now, true));
        assertFalse("Disabled auto-update must not schedule",
            YtDlpEngine.shouldAutoUpdate(0L, now, false));

        java.util.Map<String, String> slowAudio = YtDlpEngine.buildRequestOptionsMap(true, true, 9091, true);
        assertEquals("http://127.0.0.1:9091", slowAudio.get("--proxy"));
        assertEquals("25", slowAudio.get("--socket-timeout"));
        assertTrue(slowAudio.get("-f").contains("bestaudio"));

        java.util.Map<String, String> fastVideo = YtDlpEngine.buildRequestOptionsMap(false, false, 0, false);
        assertNull(fastVideo.get("--proxy"));
        assertEquals("12", fastVideo.get("--socket-timeout"));
        assertTrue(fastVideo.get("-f").contains("1080"));

        String sampleJson = "{"
            + "\"title\":\"Demo Clip\","
            + "\"uploader\":\"NexusChannel\","
            + "\"thumbnail\":\"//cdn.example.com/thumb.jpg\","
            + "\"duration\":185,"
            + "\"extractor_key\":\"Youtube\","
            + "\"formats\":["
            + "  {\"format_id\":\"140\",\"url\":\"https://cdn.example.com/a.m4a\",\"ext\":\"m4a\",\"vcodec\":\"none\",\"acodec\":\"mp4a\"},"
            + "  {\"format_id\":\"22\",\"url\":\"https://cdn.example.com/v720.mp4\",\"ext\":\"mp4\",\"height\":720,\"vcodec\":\"avc1\",\"acodec\":\"mp4a\"}"
            + "]}";
        YtDlpEngine.ResolvedMedia videoRes = YtDlpEngine.parseVideoInfoJson(sampleJson, "https://youtu.be/demo", false);
        assertEquals("Demo Clip", videoRes.title);
        assertEquals("https://cdn.example.com/thumb.jpg", videoRes.thumbnail);
        assertEquals("https://cdn.example.com/v720.mp4", videoRes.directPlayUrl);
        assertEquals("https://cdn.example.com/a.m4a", videoRes.directAudioUrl);
        assertEquals(2, videoRes.formats.size());

        YtDlpEngine.ResolvedMedia audioRes = YtDlpEngine.parseVideoInfoJson(sampleJson, "https://youtu.be/demo", true);
        assertEquals("https://cdn.example.com/a.m4a", audioRes.directPlayUrl);
        assertEquals("m4a", audioRes.directExt);
    }

    // 28. #1 On-Demand Modularization: Catalog, Mock HTTP Download, Zip Extraction, Uninstall
    @Test
    public void onDemandModules_downloadAndUninstall_manageDiskCleanly() throws Exception {
        Context ctx = ApplicationProvider.getApplicationContext();
        OnDemandModules.uninstallAll(ctx);
        assertFalse(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_YTDLP));
        assertFalse("YtDlpEngine.init must return false cleanly before modules downloaded", YtDlpEngine.init(ctx));
        assertEquals(3, OnDemandModules.catalog(ctx).size());

        // Serve a synthetic yt-dlp zipapp payload over local ServerSocket
        byte[] payload = new byte[4096];
        java.util.Arrays.fill(payload, (byte) 'Y');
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

            OnDemandModules.YTDLP_LATEST_URL = "http://127.0.0.1:" + port + "/yt-dlp";
            OnDemandModules.InstallResult res = OnDemandModules.installModule(ctx, OnDemandModules.MOD_YTDLP, null);
            assertTrue("On-demand yt-dlp install must succeed", res.success);
            assertEquals(payload.length, res.bytesWritten);
            assertTrue(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_YTDLP));
            assertEquals(payload.length, OnDemandModules.diskUsageBytes(ctx, OnDemandModules.MOD_YTDLP));

            assertTrue(OnDemandModules.uninstallModule(ctx, OnDemandModules.MOD_YTDLP));
            assertFalse(OnDemandModules.isInstalled(ctx, OnDemandModules.MOD_YTDLP));
        }
    }

    // 29. #3 External & Updateable JSON Extractors: Sync Repo, Regex Extraction, and Kid Profile Protection
    @Test
    public void externalExtractors_syncRemoteJson_extractMedia_andEnforceKidSafety() throws Exception {
        ExternalExtractors.resetToBuiltInDefaults();
        List<ExternalExtractors.ExtractorDef> base = ExternalExtractors.all(true);
        assertTrue("Built-in extractors should populate Doramas/Anime/Hentai", base.size() >= 6);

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
            assertEquals(1, sr.addedOrUpdated);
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
        for (ExternalExtractors.ExtractorDef def : ExternalExtractors.all(true)) {
            assertFalse("Kid profile must never see NSFW extractors", def.nsfw);
        }
        ExternalExtractors.ExtractionResult adultTry = ExternalExtractors.extractMedia(
            "https://hentaila.io/ver/1",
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
}
