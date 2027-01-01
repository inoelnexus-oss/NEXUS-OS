package me.champdev.weblock;

import android.net.Uri;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/** Spots the video stream a page starts (HLS/DASH manifest, subtitle files) from the WebView's requests, so it can play natively. */
final class Sniffer {
    static final class Hit {
        final String url;
        final boolean dash, master;
        final Map<String, String> headers;

        Hit(String url, boolean dash, Map<String, String> headers) {
            this.url = url;
            this.dash = dash;
            // by the file's name, not the whole address: a show called "MasterChef" in the folder made every quality a "master"
            String p = path(url);
            this.master = !dash && p.substring(p.lastIndexOf('/') + 1).contains("master");
            this.headers = headers == null ? Collections.emptyMap() : new HashMap<>(headers);
        }
    }

    private final List<Hit> manifests = new CopyOnWriteArrayList<>();
    private final List<String> subs = new CopyOnWriteArrayList<>();
    private final Runnable onSeen, onFound;
    private volatile boolean armed = true, pending;
    private volatile String handed = "";   // folder of the stream last given to the player
    private String key = "";
    // The stream being left behind when another episode is picked: its requests must not be mistaken for the new one
    private final List<String> stale = new CopyOnWriteArrayList<>();
    private volatile long staleAt;

    /** @param onSeen runs on the main thread when a stream first shows up; @param onFound runs there shortly after, to hand it over */
    Sniffer(Runnable onSeen, Runnable onFound) {
        this.onSeen = onSeen;
        this.onFound = onFound;
    }

    /**
     * A new page (host or path changed) starts over; the same page keeps what it has. Main thread.
     * After a hand-off the site's player is still alive while the next episode loads, so the stream just watched stays ignored until a different one shows up.
     */
    void page(String url) {
        String k = path(url);
        if (k.equals(key)) return;
        key = k;
        if (handed.isEmpty()) fresh(); else switching();
    }

    /** Forget what was seen and watch for the next stream (new page, or another server picked). */
    void fresh() {
        manifests.clear();
        subs.clear();
        armed = true;
        handed = "";
    }

    /** Another episode is coming: forget the current stream but ignore it (its playlists, its folder) until a different one shows up. */
    void switching() {
        stale.clear();
        for (Hit h : manifests) stale.add(path(h.url));
        if (!handed.isEmpty()) stale.add(handed);
        staleAt = System.currentTimeMillis();
        fresh();
    }

    private boolean isStale(String url) {
        if (stale.isEmpty()) return false;
        if (System.currentTimeMillis() - staleAt > 90000) { stale.clear(); return false; }
        String p = path(url);
        for (String s : stale) {
            if (!s.endsWith("/")) { if (s.equals(p)) return true; }
            // a folder counts only when it is a directory or more below the host (a host root would block every stream there)
            else if (p.startsWith(s) && s.indexOf('/', s.indexOf("//") + 2) < s.length() - 1) return true;
        }
        return false;
    }

    /** This stream went to the player: stay quiet about it (and its own variants) until a different one shows up. */
    void handedOff(Hit h) {
        stale.clear();
        armed = false;
        handed = folder(h.url);
    }

    // Same host and one folder inside the other = the same stream's playlists; anything else is another server
    private static boolean related(String a, String b) {
        return a.startsWith(b) || b.startsWith(a);
    }

    static String folder(String url) {
        String p = path(url);
        return p.substring(0, p.lastIndexOf('/') + 1);
    }

    /** Any WebView thread. */
    // A site's own clip before the video (one site's 12 s "/promo/" bumper): never the stream to hand over
    static final java.util.regex.Pattern PROMO = java.util.regex.Pattern.compile("/(promo|promos|preroll|pre-roll|bumper|bumpers)/");

    void request(String url, Map<String, String> headers) {
        String p = path(url);
        boolean hls = p.endsWith(".m3u8"), dash = p.endsWith(".mpd"), flv = p.endsWith(".flv");   // FLV: live sports pages (mpegts.js)
        boolean directAudio = p.endsWith(".mp3") || p.endsWith(".m4a") || p.endsWith(".opus") || p.endsWith(".aac") || p.endsWith(".flac");
        boolean directVideo = p.endsWith(".mp4") || p.endsWith(".webm") || p.endsWith(".mkv");
        if (hls || dash || flv) manifest(url, dash, headers);
        else if (directAudio || directVideo) {
            try {
                String hdrJson = headers == null ? "{}" : new org.json.JSONObject(headers).toString();
                FloatingDownloadService.reportUrl(App.app, url, "", false, directAudio, hdrJson);
            } catch (Throwable ignored) { }
        }
        else if ((p.endsWith(".vtt") || p.endsWith(".srt")) && subs.size() < 8 && !subs.contains(url)) subs.add(url);
    }

    /** A playlist the page downloaded under a URL with no .m3u8 in it (found by its first bytes). Any thread. */
    void manifest(String url, boolean dash, Map<String, String> headers) {
        if (PROMO.matcher(path(url)).find()) return;
        String host = Uri.parse(url).getHost();
        if (host == null || AdBlock.blocked(host) || manifests.size() >= 20) return;
        last = new Hit(url, dash, headers);
        try {
            String hdrJson = headers == null ? "{}" : new org.json.JSONObject(headers).toString();
            FloatingDownloadService.reportUrl(App.app, url, "", dash, false, hdrJson);
        } catch (Throwable ignored) { }
        if (isStale(url)) return;
        for (Hit h : manifests) if (h.url.equals(url)) return;
        // After Back, a stream from somewhere else (the user picked another server on the page) goes native again
        if (!armed && !handed.isEmpty() && !related(handed, folder(url))) fresh();
        manifests.add(new Hit(url, dash, headers));
        // Wait a moment: a master playlist usually follows the variant that was asked for first
        if (armed && !pending) {
            pending = true;
            App.main.post(onSeen);
            App.main.postDelayed(() -> {
                pending = false;
                if (armed) onFound.run();
            }, 700);
        }
    }

    boolean has() {
        return !manifests.isEmpty();
    }

    private volatile Hit last;   // the newest stream the page asked for, even one held back as the old one

    /** What the page plays right now, also when it was held back (a switch that did not happen): for the AnantPlayer button. */
    Hit lastSeen() {
        Hit b = best();
        return b != null ? b : last;
    }

    /** A switch that did not happen: the stream the page still plays is the one to hand over again. */
    void unswitch() {
        stale.clear();
        Hit h = last;
        fresh();
        if (h != null) manifest(h.url, h.dash, h.headers);
    }

    /** HLS before DASH; among HLS the newest master playlist, else the first one asked for. */
    Hit best() {
        Hit first = null, master = null, dash = null;
        for (Hit h : manifests) {
            if (h.dash) { if (dash == null) dash = h; continue; }
            if (first == null) first = h;
            if (h.master) master = h;
        }
        return master != null ? master : first != null ? first : dash;
    }

    List<String> subtitles() {
        return subs;
    }

    // A proxy carries the real address in its query (/proxy/hls?url=https%3A%2F%2Fcdn/.../master.m3u8): that address is the stream
    static final java.util.regex.Pattern CARRIED = java.util.regex.Pattern.compile("[?&][^=&]+=(https?(?::|%3A)[^&]+)", java.util.regex.Pattern.CASE_INSENSITIVE);

    static final java.util.regex.Pattern MEDIA = java.util.regex.Pattern.compile("(?i)\\.(m3u8|mpd|flv|vtt|srt)$");

    static String path(String url) {
        java.util.regex.Matcher m = CARRIED.matcher(url);
        // not when the address itself is the stream (master.m3u8?ref=https://site): that query only says where it was asked from
        if (!MEDIA.matcher(plain(url)).find() && m.find()) {
            try {
                String inner = java.net.URLDecoder.decode(m.group(1), "UTF-8");
                if (inner.startsWith("http")) url = inner;
            } catch (Exception ignored) { }
        }
        return plain(url).toLowerCase(java.util.Locale.ROOT);
    }

    /** The address without its query and fragment. */
    static String plain(String url) {
        if (url == null) return "";
        int q = url.length();
        for (char c : new char[]{'?', '#'}) {
            int i = url.indexOf(c);
            if (i >= 0 && i < q) q = i;
        }
        return url.substring(0, q);
    }

    // ---- Strict stream validation (pure JVM, fail-safe for headless downloads) ----

    static final long HEADLESS_TIMEOUT_MS = 18_000L;

    static final class ValidationResult {
        final boolean valid;
        final boolean dash;
        final String reason;
        final long bandwidth;

        ValidationResult(boolean valid, boolean dash, String reason, long bandwidth) {
            this.valid = valid;
            this.dash = dash;
            this.reason = reason == null ? "" : reason;
            this.bandwidth = Math.max(0L, bandwidth);
        }

        static ValidationResult ok(boolean dash, long bandwidth) {
            return new ValidationResult(true, dash, "OK", bandwidth);
        }

        static ValidationResult reject(boolean dash, String reason) {
            return new ValidationResult(false, dash, reason, 0L);
        }
    }

    private static final java.util.regex.Pattern SEGMENT_EXT =
        java.util.regex.Pattern.compile("(?i)\\.(ts|m4s|m2ts|mts|aac|cmfv|cmfa|fmp4|mp4)$");
    private static final java.util.regex.Pattern HLS_BW =
        java.util.regex.Pattern.compile("BANDWIDTH\\s*=\\s*(\\d+)", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern DASH_BW =
        java.util.regex.Pattern.compile("bandwidth\\s*=\\s*[\"'](\\d+)[\"']", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern DASH_DYNAMIC =
        java.util.regex.Pattern.compile("type\\s*=\\s*[\"']dynamic[\"']", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern DASH_STATIC =
        java.util.regex.Pattern.compile("type\\s*=\\s*[\"']static[\"']", java.util.regex.Pattern.CASE_INSENSITIVE);
    private static final java.util.regex.Pattern DASH_DURATION =
        java.util.regex.Pattern.compile("mediaPresentationDuration\\s*=", java.util.regex.Pattern.CASE_INSENSITIVE);

    static boolean isSegmentUrl(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        return SEGMENT_EXT.matcher(path(url)).find();
    }

    static boolean isManifestUrl(String url) {
        if (url == null || url.trim().isEmpty()) return false;
        String p = path(url);
        return p.endsWith(".m3u8") || p.endsWith(".mpd");
    }

    /**
     * Pure-JVM fail-safe stream validator for direct episode downloads:
     * 1. Rejects segments (.ts, .m4s, etc.) and requires .m3u8/.mpd (or explicit HLS/DASH flag).
     * 2. Rejects unreadable/empty manifest bodies by default (cannot confirm DRM-free or VOD).
     * 3. Rejects DRM-protected manifests (EXT-X-KEY in HLS, ContentProtection in DASH).
     * 4. Rejects live/non-VOD streams:
     *    - HLS media playlists must contain #EXT-X-ENDLIST or #EXT-X-PLAYLIST-TYPE:VOD.
     *    - HLS master playlists (#EXT-X-STREAM-INF) are accepted only when DRM-free; caller MUST also
     *      validate the selected media variant playlist via this same method before enqueuing.
     *    - DASH MPDs must NOT declare type="dynamic" and must contain positive VOD evidence
     *      (type="static" or mediaPresentationDuration=).
     */
    static ValidationResult isValidStream(String url, boolean explicitHlsOrDash, String manifestBody) {
        if (url == null || url.trim().isEmpty()) {
            return ValidationResult.reject(false, "URL vacía");
        }
        String p = path(url);
        if (isSegmentUrl(url)) {
            return ValidationResult.reject(false, "Segmento descartado (solo manifiestos)");
        }
        boolean isMpd = p.endsWith(".mpd");
        boolean isM3u8 = p.endsWith(".m3u8");
        if (!isMpd && !isM3u8 && !explicitHlsOrDash) {
            return ValidationResult.reject(false, "No es un manifiesto HLS (.m3u8) ni DASH (.mpd)");
        }
        if (manifestBody == null || manifestBody.trim().isEmpty()) {
            return ValidationResult.reject(isMpd, "Manifiesto inaccesible (rechazado por política fail-safe)");
        }

        String body = manifestBody.replace("\uFEFF", "").trim();
        String upper = body.toUpperCase(java.util.Locale.ROOT);
        boolean looksDash = isMpd || upper.contains("<MPD");
        boolean looksHls = isM3u8 || upper.startsWith("#EXTM3U");

        if (looksDash) {
            if (!upper.contains("<MPD")) {
                return ValidationResult.reject(true, "Contenido DASH inválido");
            }
            if (upper.contains("CONTENTPROTECTION")) {
                return ValidationResult.reject(true, "Stream protegido con DRM (ContentProtection)");
            }
            if (DASH_DYNAMIC.matcher(body).find()) {
                return ValidationResult.reject(true, "Stream DASH en directo (type=dynamic)");
            }
            boolean hasPositiveVod = DASH_STATIC.matcher(body).find() || DASH_DURATION.matcher(body).find();
            if (!hasPositiveVod) {
                return ValidationResult.reject(true, "DASH sin evidencia positiva de VOD (fail-safe)");
            }
            return ValidationResult.ok(true, maxBandwidth(body, true));
        }

        if (looksHls) {
            if (!upper.contains("#EXTM3U")) {
                return ValidationResult.reject(false, "Contenido HLS inválido");
            }
            if (upper.contains("EXT-X-KEY")) {
                return ValidationResult.reject(false, "Stream protegido con DRM (EXT-X-KEY)");
            }
            // Per RFC 8216, master playlists list variant playlists via #EXT-X-STREAM-INF.
            // Media/variant playlists must positively declare VOD via #EXT-X-ENDLIST or #EXT-X-PLAYLIST-TYPE:VOD.
            boolean isMaster = upper.contains("#EXT-X-STREAM-INF");
            if (!isMaster) {
                boolean hasVod = upper.contains("#EXT-X-ENDLIST") || upper.contains("#EXT-X-PLAYLIST-TYPE:VOD");
                if (!hasVod) {
                    return ValidationResult.reject(false, "HLS en directo o sin confirmación VOD (fail-safe)");
                }
            }
            return ValidationResult.ok(false, maxBandwidth(body, false));
        }

        return ValidationResult.reject(false, "Formato de manifiesto no reconocido");
    }

    static boolean isHlsMasterPlaylist(String manifestBody) {
        if (manifestBody == null) return false;
        return manifestBody.toUpperCase(java.util.Locale.ROOT).contains("#EXT-X-STREAM-INF");
    }

    static long maxBandwidth(String manifestBody, boolean dash) {
        if (manifestBody == null || manifestBody.isEmpty()) return 0L;
        java.util.regex.Matcher m = (dash ? DASH_BW : HLS_BW).matcher(manifestBody);
        long best = 0L;
        while (m.find()) {
            try {
                long v = Long.parseLong(m.group(1));
                if (v > best) best = v;
            } catch (NumberFormatException ignored) { }
        }
        return best;
    }

    /** Returns the absolute URL of the highest-BANDWIDTH variant in an HLS master playlist, or null. */
    static String extractHighestBandwidthVariant(String masterUrl, String manifestBody) {
        if (masterUrl == null || manifestBody == null) return null;
        String[] lines = manifestBody.split("\\r?\\n");
        long bestBw = -1L;
        String bestUri = null;
        long pendingBw = -1L;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.toUpperCase(java.util.Locale.ROOT).startsWith("#EXT-X-STREAM-INF")) {
                java.util.regex.Matcher m = HLS_BW.matcher(line);
                pendingBw = -1L;
                if (m.find()) {
                    try { pendingBw = Long.parseLong(m.group(1)); } catch (NumberFormatException ignored) { }
                }
                continue;
            }
            if (line.startsWith("#")) continue;
            if (pendingBw >= 0L || bestUri == null) {
                long bw = Math.max(0L, pendingBw);
                if (bw > bestBw) {
                    bestBw = bw;
                    bestUri = line;
                }
                pendingBw = -1L;
            }
        }
        if (bestUri == null) return null;
        if (bestUri.startsWith("http://") || bestUri.startsWith("https://")) return bestUri;
        try {
            return new java.net.URL(new java.net.URL(masterUrl), bestUri).toString();
        } catch (Exception ignored) {
            return null;
        }
    }

    /**
     * Selects the best valid manifest from captured candidates:
     * - Prefers HLS master playlist (contains #EXT-X-STREAM-INF per RFC 8216), because it lets
     *   Downloads pick the optimal quality while keeping adaptive audio/video tracks intact.
     * - Otherwise picks the highest-BANDWIDTH valid HLS variant.
     * - Falls back to the highest-bandwidth valid DASH MPD.
     */
    static Hit selectBestManifest(List<Hit> candidates, Map<String, String> bodiesByUrl) {
        if (candidates == null || candidates.isEmpty()) return null;
        Hit bestMaster = null;
        long bestMasterBw = -1L;
        Hit bestVariant = null;
        long bestVariantBw = -1L;
        Hit bestDash = null;
        long bestDashBw = -1L;

        for (Hit h : candidates) {
            if (h == null || h.url == null) continue;
            String body = bodiesByUrl == null ? null : bodiesByUrl.get(h.url);
            ValidationResult vr = isValidStream(h.url, true, body);
            if (!vr.valid) continue;
            if (vr.dash) {
                if (bestDash == null || vr.bandwidth > bestDashBw) {
                    bestDash = h;
                    bestDashBw = vr.bandwidth;
                }
            } else if (isHlsMasterPlaylist(body)) {
                if (bestMaster == null || vr.bandwidth > bestMasterBw) {
                    bestMaster = h;
                    bestMasterBw = vr.bandwidth;
                }
            } else {
                if (bestVariant == null || vr.bandwidth > bestVariantBw) {
                    bestVariant = h;
                    bestVariantBw = vr.bandwidth;
                }
            }
        }
        if (bestMaster != null) return bestMaster;
        if (bestVariant != null) return bestVariant;
        return bestDash;
    }

    /**
     * Builds the JSON headers string passed into Downloads.plan()/enqueue() so CDNs receive
     * Referer, Origin, User-Agent, and CookieManager cookies (prevents HTTP 403).
     */
    static String buildDownloadHeadersJson(String pageUrl, String userAgent, String streamUrl, Map<String, String> captured) {
        org.json.JSONObject out = new org.json.JSONObject();
        try {
            if (captured != null) {
                for (Map.Entry<String, String> e : captured.entrySet()) {
                    if (e.getKey() == null || e.getValue() == null) continue;
                    String k = e.getKey().trim();
                    String v = e.getValue().trim();
                    if (!k.isEmpty() && !v.isEmpty() && !"host".equalsIgnoreCase(k) && !"accept-encoding".equalsIgnoreCase(k)) {
                        out.put(k, v);
                    }
                }
            }
            if (pageUrl != null && !pageUrl.trim().isEmpty()) {
                String ref = pageUrl.trim();
                out.put("Referer", ref);
                try {
                    java.net.URI u = java.net.URI.create(ref);
                    if (u.getScheme() != null && u.getHost() != null) {
                        out.put("Origin", u.getScheme() + "://" + u.getHost());
                    }
                } catch (Exception ignored) { }
            }
            if (userAgent != null && !userAgent.trim().isEmpty()) {
                out.put("User-Agent", userAgent.trim());
            }
            try {
                android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
                String cookie = streamUrl != null ? cm.getCookie(streamUrl) : null;
                if ((cookie == null || cookie.isEmpty()) && pageUrl != null) {
                    cookie = cm.getCookie(pageUrl);
                }
                if (cookie != null && !cookie.isEmpty()) {
                    out.put("Cookie", cookie);
                }
            } catch (Throwable ignored) { }
        } catch (org.json.JSONException ignored) { }
        return out.toString();
    }

    // ---- Headless WebView stream detection (max 1 concurrent, FIFO queue, strict cleanup) ----

    /**
     * LIMITATION: Headless detection reuses WebViewClient.shouldInterceptRequest() and shared
     * CookieManager/User-Agent without displaying the page. Sites that require real user clicks,
     * CAPTCHAs, Turnstile challenges, or interactive server pickers will time out and trigger
     * onFailure(...) so the caller falls back to opening WebActivity/PlayerActivity manually.
     */
    interface HeadlessCallback {
        void onQueued();
        void onDetecting();
        void onFound(Hit hit, String headersJson, long bandwidth);
        void onFailure(String reason, String lastCandidateUrl, boolean dash);
    }

    private static final class HeadlessJob {
        final android.content.Context ctx;
        final String key;
        final String pageUrl;
        final HeadlessCallback cb;
        volatile boolean cancelled;
        android.webkit.WebView webView;
        Runnable timeoutTask;
        final List<Hit> hits = new CopyOnWriteArrayList<>();
        volatile boolean validating;
        volatile boolean finished;
        volatile String userAgent = "";
        volatile String lastCandidateUrl = "";
        volatile boolean lastCandidateDash;

        HeadlessJob(android.content.Context ctx, String key, String pageUrl, HeadlessCallback cb) {
            this.ctx = ctx.getApplicationContext();
            this.key = key;
            this.pageUrl = pageUrl;
            this.cb = cb;
        }
    }

    private static final java.util.ArrayDeque<HeadlessJob> HEADLESS_QUEUE = new java.util.ArrayDeque<>();
    private static volatile HeadlessJob ACTIVE_HEADLESS;
    private static volatile android.os.Handler MAIN_HANDLER;
    private static android.os.Handler mainHandler() {
        android.os.Handler h = MAIN_HANDLER;
        if (h == null) {
            synchronized (HEADLESS_QUEUE) {
                if (MAIN_HANDLER == null) {
                    MAIN_HANDLER = new android.os.Handler(android.os.Looper.getMainLooper());
                }
                h = MAIN_HANDLER;
            }
        }
        return h;
    }

    static boolean isHeadlessPending(String key) {
        if (key == null) return false;
        synchronized (HEADLESS_QUEUE) {
            if (ACTIVE_HEADLESS != null && key.equals(ACTIVE_HEADLESS.key) && !ACTIVE_HEADLESS.finished) return true;
            for (HeadlessJob j : HEADLESS_QUEUE) {
                if (key.equals(j.key) && !j.cancelled) return true;
            }
        }
        return false;
    }

    static void cancelHeadless(String key) {
        if (key == null) return;
        final HeadlessJob toStop;
        synchronized (HEADLESS_QUEUE) {
            java.util.Iterator<HeadlessJob> it = HEADLESS_QUEUE.iterator();
            while (it.hasNext()) {
                HeadlessJob j = it.next();
                if (key.equals(j.key)) {
                    j.cancelled = true;
                    j.finished = true;
                    it.remove();
                }
            }
            if (ACTIVE_HEADLESS != null && key.equals(ACTIVE_HEADLESS.key)) {
                toStop = ACTIVE_HEADLESS;
                toStop.cancelled = true;
            } else {
                toStop = null;
            }
        }
        if (toStop != null) {
            mainHandler().post(() -> finishHeadlessJob(toStop, null, null, 0L, "Cancelado"));
        }
    }

    static void detectHeadless(android.content.Context ctx, String key, String pageUrl, HeadlessCallback cb) {
        if (ctx == null || pageUrl == null || pageUrl.trim().isEmpty()) {
            if (cb != null) mainHandler().post(() -> cb.onFailure("URL de episodio inválida", "", false));
            return;
        }
        HeadlessJob job = new HeadlessJob(ctx, key == null ? pageUrl : key, pageUrl.trim(), cb);
        boolean startNow;
        synchronized (HEADLESS_QUEUE) {
            if (ACTIVE_HEADLESS == null) {
                ACTIVE_HEADLESS = job;
                startNow = true;
            } else {
                HEADLESS_QUEUE.addLast(job);
                startNow = false;
            }
        }
        if (startNow) {
            mainHandler().post(() -> startHeadlessJob(job));
        } else if (cb != null) {
            mainHandler().post(cb::onQueued);
        }
    }

    private static void startHeadlessJob(HeadlessJob job) {
        if (job.cancelled || job.finished) {
            advanceHeadlessQueue(job);
            return;
        }
        if (job.cb != null) job.cb.onDetecting();

        // Sniffer intercepts via WebViewClient.shouldInterceptRequest(), so no view-hierarchy attachment is required.
        android.webkit.WebView wv;
        try {
            wv = new android.webkit.WebView(job.ctx);
        } catch (Throwable t) {
            finishHeadlessJob(job, null, null, 0L, "WebView no disponible: " + t.getMessage());
            return;
        }
        job.webView = wv;

        android.webkit.WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(false); // Never spawn popups in headless mode
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setMixedContentMode(android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        // Share exact User-Agent normalization with WebActivity.configureWebView()
        String ua = s.getUserAgentString().replace("; wv", "").replace(" Version/4.0", "");
        s.setUserAgentString(ua);
        job.userAgent = ua;

        // Share global process CookieManager session with WebActivity/PlayerActivity
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(wv, true);

        final Sniffer localSniffer = new Sniffer(
            () -> { },
            () -> validateHeadlessCandidates(job)
        );

        wv.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(android.webkit.WebView view, android.webkit.WebResourceRequest request) {
                Uri u = request == null ? null : request.getUrl();
                String scheme = u == null || u.getScheme() == null ? "" : u.getScheme().toLowerCase(java.util.Locale.ROOT);
                // Block external app schemes (intent://, market://, tel://, mailto://, etc.)
                return !(scheme.equals("http") || scheme.equals("https") || scheme.equals("about")
                    || scheme.equals("data") || scheme.equals("blob") || scheme.equals("javascript"));
            }

            @Override public android.webkit.WebResourceResponse shouldInterceptRequest(android.webkit.WebView view, android.webkit.WebResourceRequest request) {
                if (job.finished || job.cancelled || request == null || request.getUrl() == null) return null;
                String reqUrl = request.getUrl().toString();
                String host = request.getUrl().getHost();
                if (host != null && AdBlock.enabled() && AdBlock.blocked(host) && !request.isForMainFrame()) {
                    return new android.webkit.WebResourceResponse("text/plain", "utf-8", new java.io.ByteArrayInputStream(new byte[0]));
                }
                if (isManifestUrl(reqUrl)) {
                    boolean dash = path(reqUrl).endsWith(".mpd");
                    job.lastCandidateUrl = reqUrl;
                    job.lastCandidateDash = dash;
                    boolean exists = false;
                    for (Hit ex : job.hits) {
                        if (ex.url.equals(reqUrl)) { exists = true; break; }
                    }
                    if (!exists && job.hits.size() < 20) {
                        job.hits.add(new Hit(reqUrl, dash, request.getRequestHeaders()));
                    }
                    localSniffer.manifest(reqUrl, dash, request.getRequestHeaders());
                }
                return null;
            }

            @Override public boolean onRenderProcessGone(android.webkit.WebView view, android.webkit.RenderProcessGoneDetail detail) {
                finishHeadlessJob(job, null, null, 0L, "El proceso de WebView se detuvo");
                return true;
            }
        });
        wv.setWebChromeClient(new android.webkit.WebChromeClient() {
            @Override public void onPermissionRequest(android.webkit.PermissionRequest request) {
                if (request != null) {
                    try { request.deny(); } catch (Throwable ignored) { }
                }
            }
        });

        job.timeoutTask = () -> {
            if (job.finished) return;
            if (!job.hits.isEmpty() && !job.validating) {
                validateHeadlessCandidates(job);
            } else {
                finishHeadlessJob(job, null, null, 0L, "Tiempo de espera agotado (18 s)");
            }
        };
        mainHandler().postDelayed(job.timeoutTask, HEADLESS_TIMEOUT_MS);

        try {
            wv.loadUrl(job.pageUrl);
        } catch (Throwable t) {
            finishHeadlessJob(job, null, null, 0L, "No se pudo cargar la página: " + t.getMessage());
        }
    }

    private static void validateHeadlessCandidates(HeadlessJob job) {
        if (job.finished || job.cancelled || job.validating) return;
        final List<Hit> snapshot = new java.util.ArrayList<>(job.hits);
        if (snapshot.isEmpty()) return;
        job.validating = true;

        App.io.execute(() -> {
            Map<String, String> bodies = new HashMap<>();
            String lastReason = "No se encontró ningún stream VOD válido";
            for (Hit h : snapshot) {
                if (job.finished || job.cancelled) return;
                String headersJson = buildDownloadHeadersJson(job.pageUrl, job.userAgent, h.url, h.headers);
                String body = Downloads.fetchManifestText(h.url, headersJson);
                ValidationResult vr = isValidStream(h.url, true, body);
                if (!vr.valid) {
                    lastReason = vr.reason;
                    continue;
                }
                // For HLS master playlists, also verify the highest-bandwidth media playlist for DRM/live!
                if (!vr.dash && isHlsMasterPlaylist(body)) {
                    String variantUrl = extractHighestBandwidthVariant(h.url, body);
                    if (variantUrl == null) {
                        lastReason = "Master HLS sin variante válida";
                        continue;
                    }
                    String varHeaders = buildDownloadHeadersJson(job.pageUrl, job.userAgent, variantUrl, h.headers);
                    String varBody = Downloads.fetchManifestText(variantUrl, varHeaders);
                    ValidationResult varVr = isValidStream(variantUrl, true, varBody);
                    if (!varVr.valid) {
                        lastReason = varVr.reason;
                        continue;
                    }
                }
                bodies.put(h.url, body);
            }

            if (job.finished || job.cancelled) return;
            Hit best = selectBestManifest(snapshot, bodies);
            if (best != null) {
                String finalHeaders = buildDownloadHeadersJson(job.pageUrl, job.userAgent, best.url, best.headers);
                ValidationResult vr = isValidStream(best.url, true, bodies.get(best.url));
                mainHandler().post(() -> finishHeadlessJob(job, best, finalHeaders, vr.bandwidth, null));
            } else {
                job.validating = false;
                final String reason = lastReason;
                mainHandler().post(() -> finishHeadlessJob(job, null, null, 0L, reason));
            }
        });
    }

    private static void finishHeadlessJob(HeadlessJob job, Hit found, String headersJson, long bw, String failReason) {
        if (job.finished) return;
        job.finished = true;
        if (job.timeoutTask != null) {
            mainHandler().removeCallbacks(job.timeoutTask);
            job.timeoutTask = null;
        }
        android.webkit.WebView wv = job.webView;
        job.webView = null;
        if (wv != null) {
            try { wv.stopLoading(); } catch (Throwable ignored) { }
            try { wv.loadUrl("about:blank"); } catch (Throwable ignored) { }
            try { wv.setWebViewClient(new WebActivity.SafeEmptyWebViewClient()); } catch (Throwable ignored) { }
            try { wv.setWebChromeClient(null); } catch (Throwable ignored) { }
            try { wv.clearHistory(); } catch (Throwable ignored) { }
            try { wv.removeAllViews(); } catch (Throwable ignored) { }
            try { wv.destroy(); } catch (Throwable ignored) { }
        }
        if (job.cb != null && !job.cancelled) {
            if (found != null) {
                job.cb.onFound(found, headersJson, bw);
            } else {
                job.cb.onFailure(failReason == null ? "No se pudo detectar el stream" : failReason,
                    job.lastCandidateUrl, job.lastCandidateDash);
            }
        }
        advanceHeadlessQueue(job);
    }

    private static void advanceHeadlessQueue(HeadlessJob finishedJob) {
        final HeadlessJob next;
        synchronized (HEADLESS_QUEUE) {
            if (ACTIVE_HEADLESS == finishedJob) ACTIVE_HEADLESS = null;
            next = ACTIVE_HEADLESS == null ? HEADLESS_QUEUE.pollFirst() : null;
            if (next != null) ACTIVE_HEADLESS = next;
        }
        if (next != null) {
            mainHandler().post(() -> startHeadlessJob(next));
        }
    }
}
