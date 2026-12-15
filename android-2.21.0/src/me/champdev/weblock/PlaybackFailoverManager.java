package me.champdev.weblock;

import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Automatic Cross-Provider Video Failover Manager:
 * - Tracks candidate streams across Stremio addons, Nuvio JS scrapers, Seanime OnlineStream servers,
 *   Debrid mirrors, and YouTube multi-extractor streams (NewPipe, InnerTube, Piped, Invidious).
 * - Detects dead/cancelled streams (HTTP 403/404/410/451/5xx, removed HTML error pages, or abrupt drops),
 *   probes the next backup provider live, and hands PlayerActivity a healthy stream so playback resumes
 *   seamlessly at the exact scene timestamp where the viewer left off.
 */
final class PlaybackFailoverManager {

    static final int MAX_FAILOVER_HOPS = 6;

    static final class SourceCandidate {
        String url = "";
        String audioUrl = "";
        String mime = "";
        String headersJson = "{}";
        final ArrayList<String> subs = new ArrayList<>();
        final ArrayList<String> subLabels = new ArrayList<>();
        final ArrayList<String> subLangs = new ArrayList<>();
        String providerName = "";
        String addonId = "";
        boolean isDash;
        int height;
        int fps;
        String ext = "";
    }

    static final class FailoverSession {
        final String id;
        String title = "";
        String imdbId = "";
        String tmdbId = "";
        boolean series;
        int season;
        int episode;
        boolean anime;
        boolean dorama;
        String ytId = "";
        final List<SourceCandidate> candidates = new ArrayList<>();
        final Set<String> deadUrls = new LinkedHashSet<>();
        final Set<String> deadProviders = new LinkedHashSet<>();
        int attempts;
        boolean refreshedLive;

        FailoverSession(String id) {
            this.id = id;
        }

        synchronized void addCandidate(SourceCandidate c) {
            if (c == null || c.url == null || c.url.trim().isEmpty()) return;
            for (SourceCandidate ex : candidates) {
                if (c.url.equals(ex.url)) return;
            }
            candidates.add(c);
        }
    }

    private static final ConcurrentHashMap<String, FailoverSession> SESSIONS = new ConcurrentHashMap<>();
    static volatile boolean disableLoopbackProbeBypassForTest = false;

    static void clearSessionsForTest() {
        SESSIONS.clear();
        disableLoopbackProbeBypassForTest = false;
    }

    static FailoverSession registerSession(String title, String imdbId, String tmdbId,
                                           boolean series, int season, int episode,
                                           boolean anime, boolean dorama, String ytId,
                                           List<SourceCandidate> initialCandidates) {
        if (SESSIONS.size() > 40) {
            Iterator<String> it = SESSIONS.keySet().iterator();
            int drop = 0;
            while (it.hasNext() && drop < 15) {
                it.next();
                it.remove();
                drop++;
            }
        }
        String sid = UUID.randomUUID().toString();
        FailoverSession s = new FailoverSession(sid);
        s.title = title == null ? "" : title;
        s.imdbId = imdbId == null ? "" : imdbId;
        s.tmdbId = tmdbId == null ? "" : tmdbId;
        s.series = series;
        s.season = season;
        s.episode = episode;
        s.anime = anime;
        s.dorama = dorama;
        s.ytId = ytId == null ? "" : ytId;
        if (initialCandidates != null) {
            for (SourceCandidate c : initialCandidates) s.addCandidate(c);
        }
        SESSIONS.put(sid, s);
        return s;
    }

    static FailoverSession getSession(String sessionId) {
        return sessionId == null || sessionId.isEmpty() ? null : SESSIONS.get(sessionId);
    }

    static FailoverSession getOrCreateFromIntent(Intent in) {
        if (in == null) return null;
        String sid = in.getStringExtra("failoverId");
        FailoverSession existing = getSession(sid);
        if (existing != null) return existing;

        String ytId = in.getStringExtra("ytId");
        String imdb = in.getStringExtra("imdb");
        String tmdb = in.getStringExtra("tmdb");
        if ((ytId == null || ytId.isEmpty())
            && (imdb == null || imdb.isEmpty())
            && (tmdb == null || tmdb.isEmpty())) {
            return null;
        }
        String title = in.getStringExtra("pageTitle");
        if (title == null || title.isEmpty()) title = in.getStringExtra("title");
        FailoverSession created = registerSession(
            title,
            imdb,
            tmdb,
            in.getBooleanExtra("series", false),
            in.getIntExtra("season", 1),
            in.getIntExtra("episode", 0),
            in.getBooleanExtra("anime", false),
            in.getBooleanExtra("dorama", false),
            ytId,
            Collections.emptyList()
        );
        in.putExtra("failoverId", created.id);
        return created;
    }

    static boolean isTerminalHttpStatus(int statusCode) {
        return statusCode == 403 || statusCode == 404 || statusCode == 410 || statusCode == 451 || statusCode >= 500;
    }

    static SourceCandidate candidateFromStremio(StremioAddons.StreamItem st) {
        if (st == null || !st.isDirectPlayable()) return null;
        SourceCandidate c = new SourceCandidate();
        c.url = st.url;
        c.isDash = st.isDash();
        c.mime = st.isDash() ? "application/dash+xml"
            : (st.url.toLowerCase(Locale.ROOT).contains(".m3u8") ? "application/x-mpegURL" : "");
        try {
            c.headersJson = new JSONObject(st.headers).toString();
        } catch (Exception e) {
            c.headersJson = "{}";
        }
        for (StremioAddons.SubEntry se : st.subtitles) {
            if (se != null && !se.url.isEmpty()) c.subs.add(se.url);
        }
        c.providerName = st.addonName;
        c.addonId = st.addonId;
        return c;
    }

    static SourceCandidate candidateFromYouTubeStream(YouTubeEngine.StreamOption so, List<YouTubeEngine.SubTrack> subs) {
        if (so == null || so.url == null || so.url.isEmpty() || so.isAudioOnly) return null;
        SourceCandidate c = new SourceCandidate();
        c.url = so.url;
        c.audioUrl = so.audioUrl;
        c.mime = so.mime;
        c.headersJson = (so.headersJson == null || so.headersJson.isEmpty()) ? "{}" : so.headersJson;
        c.providerName = so.label;
        c.height = so.height;
        c.fps = so.fps;
        c.ext = so.ext == null ? "" : so.ext;
        if (subs != null) {
            for (YouTubeEngine.SubTrack st : subs) {
                if (st != null && !st.url.isEmpty()) {
                    c.subs.add(st.url);
                    c.subLabels.add(st.label != null ? st.label : "");
                    c.subLangs.add(st.langCode != null ? st.langCode : "");
                }
            }
        }
        return c;
    }

    /**
     * Finds and HTTP-probes the next working replacement stream across cached candidates or live providers.
     * Blocking/network operation — must run off the main thread.
     */
    static SourceCandidate findReplacementStream(String sessionId, String deadUrl, String deadProvider) {
        FailoverSession s = getSession(sessionId);
        if (s == null) return null;
        synchronized (s) {
            if (s.attempts >= MAX_FAILOVER_HOPS) return null;
            if (deadUrl != null && !deadUrl.trim().isEmpty()) {
                s.deadUrls.add(deadUrl.trim());
            }
            if (deadProvider != null && !deadProvider.trim().isEmpty()) {
                s.deadProviders.add(deadProvider.trim().toLowerCase(Locale.ROOT));
            }
            s.attempts++;
        }

        // 1) Try remaining untested candidates from the initial session batch first (preferring different providers)
        SourceCandidate hit = pickFirstLiveCandidate(s, true);
        if (hit != null) return hit;
        hit = pickFirstLiveCandidate(s, false);
        if (hit != null) return hit;

        // 2) Pull fresh streams live from backup extractors / addons if candidates were exhausted
        boolean shouldRefresh;
        synchronized (s) {
            shouldRefresh = !s.refreshedLive;
            s.refreshedLive = true;
        }
        if (shouldRefresh) {
            fetchLiveBackupCandidates(s);
            hit = pickFirstLiveCandidate(s, true);
            if (hit != null) return hit;
            hit = pickFirstLiveCandidate(s, false);
            if (hit != null) return hit;
        }

        return null;
    }

    private static SourceCandidate pickFirstLiveCandidate(FailoverSession s, boolean avoidDeadProvider) {
        List<SourceCandidate> snapshot;
        Set<String> deadUrls;
        Set<String> deadProviders;
        synchronized (s) {
            snapshot = new ArrayList<>(s.candidates);
            deadUrls = new LinkedHashSet<>(s.deadUrls);
            deadProviders = new LinkedHashSet<>(s.deadProviders);
        }
        for (SourceCandidate c : snapshot) {
            if (c == null || c.url.isEmpty() || deadUrls.contains(c.url)) continue;
            if (avoidDeadProvider && !c.providerName.isEmpty()
                && deadProviders.contains(c.providerName.toLowerCase(Locale.ROOT))) {
                continue;
            }
            if (probeStreamAlive(c.url, c.headersJson)) {
                return c;
            }
            synchronized (s) {
                s.deadUrls.add(c.url);
            }
        }
        return null;
    }

    private static void fetchLiveBackupCandidates(FailoverSession s) {
        if (!s.ytId.isEmpty()) {
            try {
                YouTubeEngine.PlaybackBundle b = YouTubeEngine.resolvePlayback(s.ytId);
                if (b != null) {
                    if (!b.bestPlayUrl.isEmpty()) {
                        SourceCandidate best = new SourceCandidate();
                        best.url = b.bestPlayUrl;
                        best.audioUrl = b.bestPlayAudioUrl;
                        best.mime = b.bestPlayMime;
                        best.providerName = b.sourceUsed.isEmpty() ? "YouTube Backup" : b.sourceUsed;
                        for (YouTubeEngine.StreamOption so : b.streams) {
                            if (so != null && b.bestPlayUrl.equals(so.url) && so.headersJson != null && !so.headersJson.isEmpty()) {
                                best.headersJson = so.headersJson;
                                break;
                            }
                        }
                        if ("{}".equals(best.headersJson) || best.headersJson.isEmpty()) {
                            best.headersJson = YouTubeEngine.headersJsonForStreamUrl(b.bestPlayUrl, "");
                        }
                        for (YouTubeEngine.SubTrack st : b.subtitles) {
                            if (st != null && !st.url.isEmpty()) {
                                best.subs.add(st.url);
                                best.subLabels.add(st.label != null ? st.label : "");
                                best.subLangs.add(st.langCode != null ? st.langCode : "");
                            }
                        }
                        s.addCandidate(best);
                    }
                    for (YouTubeEngine.StreamOption so : b.streams) {
                        SourceCandidate sc = candidateFromYouTubeStream(so, b.subtitles);
                        if (sc != null) s.addCandidate(sc);
                    }
                }
            } catch (Throwable ignored) { }
            return;
        }

        // Catalog / Stremio addons live backup
        String type = s.series ? "series" : (s.anime ? "anime" : "movie");
        String vid = "";
        if (!s.imdbId.isEmpty()) {
            vid = (s.series && s.season > 0 && s.episode > 0)
                ? s.imdbId + ":" + s.season + ":" + s.episode
                : s.imdbId;
        }
        if (!vid.isEmpty()) {
            try {
                List<StremioAddons.StreamItem> items = StremioAddons.fetchStreams(type, vid);
                for (StremioAddons.StreamItem it : items) {
                    if (it.isDirectPlayable()) {
                        s.addCandidate(candidateFromStremio(it));
                    } else if (it.isTorrent() && DebridManager.hasAnyToken()) {
                        try {
                            DebridManager.ResolveResult dr = DebridManager.resolveMagnet(it.magnetUri(s.title), it.infoHash);
                            if (dr != null && dr.ok && !dr.directUrl.isEmpty()) {
                                SourceCandidate dc = new SourceCandidate();
                                dc.url = dr.directUrl;
                                dc.providerName = dr.provider;
                                s.addCandidate(dc);
                            }
                        } catch (Throwable ignored) { }
                    }
                }
            } catch (Throwable ignored) { }
        }

        // Nuvio JS online-stream backup
        if (!s.tmdbId.isEmpty()) {
            try {
                String mType = s.series ? "tv" : "movie";
                int checked = 0;
                for (SeanimeExtensions.Extension ext : SeanimeExtensions.byType(SeanimeExtensions.TYPE_ONLINESTREAM)) {
                    if (!ext.id.startsWith("nuvio-")) continue;
                    if (checked++ >= 6) break;
                    try {
                        String raw = SeanimeRuntime.callNuvioStreams(ext, s.tmdbId, mType,
                            Math.max(1, s.season), Math.max(1, s.episode), 6000);
                        if (raw != null && raw.trim().startsWith("[")) {
                            JSONArray arr = new JSONArray(raw);
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject o = arr.optJSONObject(i);
                                if (o == null) continue;
                                String u = o.optString("url", "");
                                if (u.isEmpty()) continue;
                                SourceCandidate c = new SourceCandidate();
                                c.url = u;
                                c.providerName = ext.name;
                                c.addonId = ext.id;
                                JSONObject h = o.optJSONObject("headers");
                                if (h != null) c.headersJson = h.toString();
                                s.addCandidate(c);
                            }
                        }
                    } catch (Throwable ignored) { }
                }
            } catch (Throwable ignored) { }
        }
    }

    /**
     * Checks that a stream URL responds cleanly (2xx non-HTML body) before committing PlayerActivity to switch to it.
     */
    static boolean probeStreamAlive(String url, String headersJson) {
        if (url == null || url.trim().isEmpty()) return false;
        String low = url.trim().toLowerCase(Locale.ROOT);
        if (low.startsWith("file://")) {
            String path = Uri.parse(url).getPath();
            return path != null && new File(path).exists();
        }
        if (low.startsWith("content://")
            || (!disableLoopbackProbeBypassForTest && low.startsWith("http://127.0.0.1:"))) return true;
        if (!low.startsWith("http://") && !low.startsWith("https://")) return true;

        try {
            return execProbe(url, headersJson, Proxy.NO_PROXY);
        } catch (IOException first) {
            if (Warp.state == Warp.State.ON && Warp.port > 0) {
                try {
                    return execProbe(url, headersJson, Warp.proxyFor(Uri.parse(url).getHost()));
                } catch (IOException ignored) { }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean execProbe(String url, String headersJson, Proxy proxy) throws IOException {
        HttpURLConnection conn = Warp.connect(url, proxy, 4500, 6500);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("Range", "bytes=0-1023");
        boolean hasUa = false;
        boolean nativeUrl = YouTubeEngine.isNativeStreamUrl(url);
        if (headersJson != null && headersJson.trim().startsWith("{")) {
            try {
                JSONObject h = new JSONObject(headersJson);
                for (Iterator<String> it = h.keys(); it.hasNext(); ) {
                    String k = it.next();
                    String val = h.optString(k, "");
                    if (val.isEmpty()) continue;
                    if (nativeUrl && ("Cookie".equalsIgnoreCase(k) || "Origin".equalsIgnoreCase(k) || "Referer".equalsIgnoreCase(k))) {
                        continue;
                    }
                    if ("User-Agent".equalsIgnoreCase(k)) hasUa = true;
                    conn.setRequestProperty(k, val);
                }
            } catch (Exception ignored) { }
        }
        if (!hasUa) {
            String fallbackUa = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36";
            try {
                String defJson = YouTubeEngine.headersJsonForStreamUrl(url, fallbackUa);
                String matchedUa = new JSONObject(defJson).optString("User-Agent", fallbackUa);
                conn.setRequestProperty("User-Agent", matchedUa);
            } catch (Exception ignored) {
                conn.setRequestProperty("User-Agent", fallbackUa);
            }
        }
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            return false;
        }
        String ct = conn.getContentType();
        if (ct != null) {
            String ctLow = ct.toLowerCase(Locale.ROOT);
            if ((ctLow.contains("text/html") || ctLow.contains("application/xhtml"))
                && !url.toLowerCase(Locale.ROOT).contains(".m3u8")) {
                conn.disconnect();
                return false;
            }
        }
        try (InputStream in = conn.getInputStream()) {
            byte[] buf = new byte[256];
            int n = in.read(buf);
            if (n > 0) {
                String head = new String(buf, 0, n, StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
                if (head.startsWith("<!doctype html") || head.startsWith("<html")) {
                    return false;
                }
            }
        } finally {
            conn.disconnect();
        }
        return true;
    }
}
