package me.champdev.weblock;

import android.app.Activity;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Headless/offscreen Android WebView extractor for YouTube (NEXUS OS).
 * Runs ONLY when API-level extractors (NewPipeExtractor / InnerTube / Piped / Invidious)
 * cannot resolve direct URLs due to BotGuard / PoToken / login-gate challenges.
 * Reuses Chrome V8 + active WebView YouTube session cookies so playback & download always work.
 */
final class YouTubeWebResolver {

    private static final String HOOK_JS =
        "(function(){"
        + "try{"
        + "if(!window.__nxYtHooked){"
        + "  window.__nxYtHooked=1;"
        + "  var origFetch=window.fetch;"
        + "  if(origFetch){window.fetch=function(u,o){"
        + "    var p=origFetch.apply(this,arguments);"
        + "    try{var us=String(typeof u==='string'?u:(u&&u.url)||'');"
        + "      if(us.indexOf('/youtubei/v1/player')!==-1){"
        + "        p.then(function(r){try{r.clone().text().then(function(t){window.NexusYt&&NexusYt.onPlayerJson(t);});}catch(e){}});"
        + "      }"
        + "    }catch(e){}"
        + "    return p;"
        + "  };}"
        + "  var origOpen=XMLHttpRequest.prototype.open;"
        + "  var origSend=XMLHttpRequest.prototype.send;"
        + "  XMLHttpRequest.prototype.open=function(m,u){this.__nxUrl=String(u||'');return origOpen.apply(this,arguments);};"
        + "  XMLHttpRequest.prototype.send=function(){"
        + "    if(this.__nxUrl&&this.__nxUrl.indexOf('/youtubei/v1/player')!==-1){"
        + "      this.addEventListener('load',function(){try{if(this.responseText)window.NexusYt&&NexusYt.onPlayerJson(this.responseText);}catch(e){}});"
        + "    }"
        + "    return origSend.apply(this,arguments);"
        + "  };"
        + "}"
        + "if(window.ytInitialPlayerResponse&&!window.__nxSentInit){"
        + "  window.__nxSentInit=1;"
        + "  try{window.NexusYt&&NexusYt.onPlayerJson(JSON.stringify(window.ytInitialPlayerResponse));}catch(e){}"
        + "}"
        + "document.querySelectorAll('.ytp-ad-skip-button,.ytp-ad-skip-button-modern,.ytm-skip-ad-button').forEach(function(b){try{b.click();}catch(e){}});"
        + "var v=document.querySelector('video');"
        + "if(v){try{v.muted=true;if(v.paused)v.play().catch(function(){});}catch(e){}}"
        + "var pb=document.querySelector('.ytp-large-play-button,.ytm-play-button,button[aria-label*=\"Play\"],button[aria-label*=\"Reproducir\"]');"
        + "if(pb&&(!v||v.paused)){try{pb.click();}catch(e){}}"
        + "}catch(e){}"
        + "})();";

    private YouTubeWebResolver() { }

    interface Callback {
        void onResolved(YouTubeEngine.PlaybackBundle bundle);
    }

    static void resolve(Activity host, YouTubeEngine.PlaybackBundle bundle, Runnable onStageUpdate, Callback callback) {
        if (host == null || host.isFinishing() || host.isDestroyed() || bundle == null || bundle.videoId.isEmpty()) {
            if (callback != null) callback.onResolved(bundle);
            return;
        }
        Handler main = new Handler(Looper.getMainLooper());
        main.post(() -> {
            if (host.isFinishing() || host.isDestroyed()) {
                if (callback != null) callback.onResolved(bundle);
                return;
            }
            if (onStageUpdate != null) onStageUpdate.run();

            ViewGroup root = host.findViewById(android.R.id.content);
            if (root == null) {
                if (callback != null) callback.onResolved(bundle);
                return;
            }

            try {
                PasswordVault.restoreWebCookiesIfNeeded(host, true);
            } catch (Throwable ignored) { }

            final WebView wv;
            try {
                wv = new WebView(host);
            } catch (Throwable t) {
                if (callback != null) callback.onResolved(bundle);
                return;
            }

            final String ua = YouTubeAuthActivity.CHROME_UA;
            final String headersJson = buildHeadersJson(ua);
            final AtomicBoolean done = new AtomicBoolean(false);
            final AtomicBoolean finishScheduled = new AtomicBoolean(false);

            final String[] capturedAudioM4a = {""};
            final String[] capturedAudioWebm = {""};
            final String[] capturedMuxed = {""};
            final String[] capturedVidMp4 = {""};
            final int[] capturedVidMp4Height = {0};
            final String[] capturedVidWebm = {""};
            final int[] capturedVidWebmHeight = {0};

            Runnable cleanupAndReturn = new Runnable() {
                @Override
                public void run() {
                    if (!done.compareAndSet(false, true)) return;
                    main.removeCallbacksAndMessages(wv);
                    try {
                        wv.stopLoading();
                        wv.evaluateJavascript("document.querySelectorAll('video,audio').forEach(function(m){try{m.pause();m.src='';}catch(e){}});", null);
                    } catch (Throwable ignored) { }
                    try {
                        ViewGroup p = (ViewGroup) wv.getParent();
                        if (p != null) p.removeView(wv);
                        wv.setWebViewClient(new WebActivity.SafeEmptyWebViewClient());
                        wv.setWebChromeClient(null);
                        wv.removeJavascriptInterface("NexusYt");
                        wv.destroy();
                    } catch (Throwable ignored) { }

                    // Merge any captured googlevideo.com network URLs into bundle.streams
                    String bestPairAudio = !capturedAudioM4a[0].isEmpty() ? capturedAudioM4a[0] : capturedAudioWebm[0];
                    if (!capturedAudioM4a[0].isEmpty()) {
                        YouTubeEngine.StreamOption ao = new YouTubeEngine.StreamOption();
                        ao.label = "Solo Audio M4A (Sesión YouTube)";
                        ao.url = capturedAudioM4a[0];
                        ao.mime = "audio/mp4";
                        ao.ext = "m4a";
                        ao.isAudioOnly = true;
                        ao.headersJson = YouTubeEngine.headersJsonForStreamUrl(ao.url, ua);
                        YouTubeEngine.addStreamUniquePublic(bundle.streams, ao);
                        if (bundle.bestDlAudioUrl.isEmpty()) bundle.bestDlAudioUrl = capturedAudioM4a[0];
                    }
                    if (!capturedAudioWebm[0].isEmpty()) {
                        YouTubeEngine.StreamOption ao = new YouTubeEngine.StreamOption();
                        ao.label = "Solo Audio WEBM (Sesión YouTube)";
                        ao.url = capturedAudioWebm[0];
                        ao.mime = "audio/webm";
                        ao.ext = "webm";
                        ao.isAudioOnly = true;
                        ao.headersJson = YouTubeEngine.headersJsonForStreamUrl(ao.url, ua);
                        YouTubeEngine.addStreamUniquePublic(bundle.streams, ao);
                        if (bundle.bestDlAudioUrl.isEmpty()) bundle.bestDlAudioUrl = capturedAudioWebm[0];
                    }
                    if (!capturedMuxed[0].isEmpty()) {
                        YouTubeEngine.StreamOption mo = new YouTubeEngine.StreamOption();
                        mo.label = "MP4 Directo (Sesión YouTube)";
                        mo.url = capturedMuxed[0];
                        mo.mime = "video/mp4";
                        mo.height = 360;
                        mo.ext = "mp4";
                        mo.headersJson = YouTubeEngine.headersJsonForStreamUrl(mo.url, ua);
                        YouTubeEngine.addStreamUniquePublic(bundle.streams, mo);
                    }
                    if (!capturedVidMp4[0].isEmpty()) {
                        int h = capturedVidMp4Height[0] > 0 ? capturedVidMp4Height[0] : 720;
                        YouTubeEngine.StreamOption vo = new YouTubeEngine.StreamOption();
                        vo.label = h + "p MP4 (Sesión YouTube)";
                        vo.url = capturedVidMp4[0];
                        vo.audioUrl = !capturedAudioM4a[0].isEmpty() ? capturedAudioM4a[0] : bestPairAudio;
                        vo.mime = "video/mp4";
                        vo.height = h;
                        vo.ext = "mp4";
                        vo.headersJson = YouTubeEngine.headersJsonForStreamUrl(vo.url, ua);
                        YouTubeEngine.addStreamUniquePublic(bundle.streams, vo);
                        if (bundle.bestDlVideoUrl.isEmpty()) {
                            bundle.bestDlVideoUrl = capturedVidMp4[0];
                            bundle.bestDlHeight = h;
                            bundle.bestDlAudioUrl = vo.audioUrl;
                        }
                    }
                    if (!capturedVidWebm[0].isEmpty()) {
                        int h = capturedVidWebmHeight[0] > 0 ? capturedVidWebmHeight[0] : 720;
                        YouTubeEngine.StreamOption vo = new YouTubeEngine.StreamOption();
                        vo.label = h + "p WEBM (Sesión YouTube)";
                        vo.url = capturedVidWebm[0];
                        vo.audioUrl = !capturedAudioWebm[0].isEmpty() ? capturedAudioWebm[0] : bestPairAudio;
                        vo.mime = "video/webm";
                        vo.height = h;
                        vo.ext = "webm";
                        vo.headersJson = YouTubeEngine.headersJsonForStreamUrl(vo.url, ua);
                        YouTubeEngine.addStreamUniquePublic(bundle.streams, vo);
                    }

                    App.io.execute(() -> {
                        YouTubeEngine.verifyPlaybackBundleStreams(bundle);
                        YouTubeEngine.finalizeBestSelection(bundle);
                        if (!bundle.bestPlayUrl.isEmpty() && bundle.sourceUsed.isEmpty()) {
                            bundle.sourceUsed = "YouTube WebView (Sesión Activa)";
                        }
                        YouTubeEngine.finalizeStreamLabelsAndSizes(bundle);
                        main.post(() -> {
                            if (callback != null) callback.onResolved(bundle);
                        });
                    });
                }
            };

            Runnable checkReadyAndFinish = () -> {
                if (done.get() || finishScheduled.get()) return;
                boolean hasPlayable = !bundle.hlsUrl.isEmpty()
                    || !capturedMuxed[0].isEmpty()
                    || (!capturedVidMp4[0].isEmpty() && (!capturedAudioM4a[0].isEmpty() || !capturedAudioWebm[0].isEmpty()))
                    || (!capturedVidWebm[0].isEmpty() && (!capturedAudioWebm[0].isEmpty() || !capturedAudioM4a[0].isEmpty()))
                    || hasDirectPlayableStream(bundle);
                if (hasPlayable) {
                    finishScheduled.set(true);
                    main.postAtTime(cleanupAndReturn, wv, android.os.SystemClock.uptimeMillis() + 650);
                }
            };

            try {
                wv.setVisibility(View.INVISIBLE);
                wv.setAlpha(0f);
                wv.setFocusable(false);
                wv.setFocusableInTouchMode(false);
                WebSettings s = wv.getSettings();
                s.setJavaScriptEnabled(true);
                s.setDomStorageEnabled(true);
                s.setMediaPlaybackRequiresUserGesture(false);
                s.setUserAgentString(ua);
                s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
                CookieManager cm = CookieManager.getInstance();
                cm.setAcceptCookie(true);
                cm.setAcceptThirdPartyCookies(wv, true);
                cm.flush();

                wv.addJavascriptInterface(new Object() {
                    @JavascriptInterface
                    public void onPlayerJson(String raw) {
                        if (done.get() || raw == null || raw.isEmpty()) return;
                        boolean found = populateFromPlayerJson(bundle, raw, ua);
                        if (found) {
                            main.post(checkReadyAndFinish);
                        }
                    }
                }, "NexusYt");

                wv.setWebViewClient(new WebViewClient() {
                    @Override
                    public boolean onRenderProcessGone(WebView view, android.webkit.RenderProcessGoneDetail detail) {
                        main.post(cleanupAndReturn);
                        return true;
                    }

                    @Override
                    public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                        if (done.get() || req == null || req.getUrl() == null) return null;
                        String u = req.getUrl().toString();
                        String host = req.getUrl().getHost();
                        String low = u.toLowerCase(Locale.ROOT);
                        if (host != null && ((host.contains("youtube.com") && (low.contains("/pagead/") || low.contains("/api/stats/ads") || low.contains("/ptracking") || low.contains("get_midroll_")))
                            || (AdBlock.enabled() && AdBlock.blocked(host) && !host.contains("googlevideo.com") && !host.contains("youtube.com")))) {
                            return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                        }
                        if (u.contains("manifest.googlevideo.com") && (u.contains("hls_playlist") || u.contains(".m3u8"))) {
                            if (bundle.hlsUrl.isEmpty()) {
                                bundle.hlsUrl = u;
                                YouTubeEngine.StreamOption hls = new YouTubeEngine.StreamOption();
                                hls.label = "Auto HD (HLS · Sesión YouTube)";
                                hls.url = u;
                                hls.mime = "application/x-mpegURL";
                                hls.isHls = true;
                                hls.ext = "mp4";
                                hls.headersJson = headersJson;
                                YouTubeEngine.addStreamUniquePublic(bundle.streams, hls);
                                main.post(checkReadyAndFinish);
                            }
                        } else if (host != null && host.contains("googlevideo.com") && u.contains("/videoplayback")) {
                            String clean = normalizePlaybackUrl(u);
                            Map<String, String> q = parseQueryParams(clean);
                            String mime = q.get("mime");
                            if (mime == null) mime = "";
                            int itag = parseIntSafe(q.get("itag"));
                            if (itag == 18 || itag == 22 || itag == 37) {
                                if (capturedMuxed[0].isEmpty()) capturedMuxed[0] = clean;
                            } else if (mime.startsWith("audio/mp4") || itag == 140 || itag == 139 || itag == 141) {
                                if (capturedAudioM4a[0].isEmpty()) capturedAudioM4a[0] = clean;
                            } else if (mime.startsWith("audio/webm") || itag == 251 || itag == 250 || itag == 249) {
                                if (capturedAudioWebm[0].isEmpty()) capturedAudioWebm[0] = clean;
                            } else if (mime.startsWith("video/mp4")) {
                                int h = itagHeight(itag);
                                if (h >= capturedVidMp4Height[0]) {
                                    capturedVidMp4Height[0] = h;
                                    capturedVidMp4[0] = clean;
                                }
                            } else if (mime.startsWith("video/webm")) {
                                int h = itagHeight(itag);
                                if (h >= capturedVidWebmHeight[0]) {
                                    capturedVidWebmHeight[0] = h;
                                    capturedVidWebm[0] = clean;
                                }
                            }
                            main.post(checkReadyAndFinish);
                        }
                        return null;
                    }

                    @Override
                    public void onPageFinished(WebView view, String url) {
                        if (done.get()) return;
                        view.evaluateJavascript(HOOK_JS, null);
                    }
                });

                root.addView(wv, new FrameLayout.LayoutParams(2, 2));
                // Repeatedly ensure JS hook & play trigger run across SPA transitions
                for (long delayMs : new long[]{700, 1600, 2800, 4500, 6800, 9200}) {
                    main.postAtTime(() -> {
                        if (!done.get()) wv.evaluateJavascript(HOOK_JS, null);
                    }, wv, android.os.SystemClock.uptimeMillis() + delayMs);
                }
                // Hard safety timeout: 12.5 seconds max
                main.postAtTime(cleanupAndReturn, wv, android.os.SystemClock.uptimeMillis() + 12500);
                wv.loadUrl("https://m.youtube.com/watch?v=" + Uri.encode(bundle.videoId) + "&has_verified=1&bpctr=9999999999");
            } catch (Throwable err) {
                cleanupAndReturn.run();
            }
        });
    }

    /** Strips MSE range-slice query params (&range=, &rn=, &rbuf=, &ump=, &srfvp=) cleanly without touching auth/sig params. */
    static String normalizePlaybackUrl(String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty()) return "";
        int qIdx = rawUrl.indexOf('?');
        if (qIdx < 0) return rawUrl;
        String base = rawUrl.substring(0, qIdx);
        String query = rawUrl.substring(qIdx + 1);
        StringBuilder out = new StringBuilder(base).append('?');
        boolean first = true;
        for (String pair : query.split("&")) {
            if (pair.isEmpty()) continue;
            int eq = pair.indexOf('=');
            String key = (eq >= 0 ? pair.substring(0, eq) : pair).toLowerCase(Locale.ROOT);
            if ("range".equals(key) || "rn".equals(key) || "rbuf".equals(key) || "ump".equals(key) || "srfvp".equals(key)) {
                continue;
            }
            if (!first) out.append('&');
            out.append(pair);
            first = false;
        }
        return first ? base : out.toString();
    }

    /** Parses ytInitialPlayerResponse or /youtubei/v1/player JSON and fills any direct playback URLs/metadata. */
    static boolean populateFromPlayerJson(YouTubeEngine.PlaybackBundle b, String rawJson, String ua) {
        if (b == null || rawJson == null || !rawJson.trim().startsWith("{")) return false;
        try {
            JSONObject j = new JSONObject(rawJson);
            JSONObject vd = j.optJSONObject("videoDetails");
            long durSec = b.durationSec;
            if (vd != null) {
                String vidId = vd.optString("videoId", "");
                if (!vidId.isEmpty() && !b.videoId.isEmpty() && !vidId.equals(b.videoId)) {
                    return false; // ignore pre-roll / unrelated video player JSON
                }
                if (b.title.isEmpty()) b.title = vd.optString("title", "");
                if (b.channelName.isEmpty()) b.channelName = vd.optString("author", "");
                if (b.channelId.isEmpty()) b.channelId = vd.optString("channelId", "");
                long ls = vd.optLong("lengthSeconds", 0L);
                if (ls > 0L) { b.durationSec = ls; durSec = ls; }
                b.isLive = b.isLive || vd.optBoolean("isLiveContent", false);
            }
            JSONObject sd = j.optJSONObject("streamingData");
            if (sd == null) return false;
            String headersJson = buildHeadersJson(ua);
            boolean addedAny = false;

            String hls = sd.optString("hlsManifestUrl", "");
            if (!hls.isEmpty()) {
                if (b.hlsUrl.isEmpty()) b.hlsUrl = hls;
                YouTubeEngine.StreamOption hlsOpt = new YouTubeEngine.StreamOption();
                hlsOpt.label = "Auto HD (HLS · YouTube Directo)";
                hlsOpt.url = hls;
                hlsOpt.mime = "application/x-mpegURL";
                hlsOpt.isHls = true;
                hlsOpt.ext = "mp4";
                hlsOpt.headersJson = YouTubeEngine.headersJsonForStreamUrl(hls, ua);
                YouTubeEngine.addStreamUniquePublic(b.streams, hlsOpt);
                addedAny = true;
            }

            JSONArray fmts = sd.optJSONArray("formats");
            if (fmts != null) {
                for (int i = 0; i < fmts.length(); i++) {
                    JSONObject f = fmts.optJSONObject(i);
                    if (f == null) continue;
                    String u = f.optString("url", "");
                    if (u.isEmpty()) continue;
                    int h = f.optInt("height", 360);
                    String mime = f.optString("mimeType", "video/mp4").split(";")[0].trim();
                    long cl = f.optLong("contentLength", 0L);
                    long br = f.optLong("bitrate", 0L);
                    long approxMs = f.optLong("approxDurationMs", 0L);
                    long d = durSec > 0L ? durSec : (approxMs > 0L ? Math.max(1L, approxMs / 1000L) : 0L);
                    YouTubeEngine.StreamOption so = new YouTubeEngine.StreamOption();
                    so.label = h + "p MP4 (Directo)";
                    so.url = u;
                    so.mime = mime;
                    so.height = h;
                    so.ext = mime.contains("webm") ? "webm" : "mp4";
                    so.headersJson = YouTubeEngine.headersJsonForStreamUrl(u, ua);
                    YouTubeEngine.applySizeFromMetadata(so, cl, br, d);
                    YouTubeEngine.addStreamUniquePublic(b.streams, so);
                    addedAny = true;
                }
            }

            JSONArray af = sd.optJSONArray("adaptiveFormats");
            if (af != null) {
                java.util.List<YouTubeEngine.AudioTrackOption> localAuds = new java.util.ArrayList<>();
                for (int i = 0; i < af.length(); i++) {
                    JSONObject f = af.optJSONObject(i);
                    if (f == null) continue;
                    String u = f.optString("url", "");
                    if (u.isEmpty()) continue;
                    String mime = f.optString("mimeType", "").toLowerCase(Locale.ROOT);
                    if (!mime.startsWith("audio/")) continue;
                    boolean isWebmAud = mime.startsWith("audio/webm");
                    String ext = isWebmAud ? "webm" : "m4a";
                    String baseMime = mime.split(";")[0].trim();
                    int br = Math.max(0, f.optInt("bitrate", 0));
                    long cl = f.optLong("contentLength", 0L);
                    long approxMs = f.optLong("approxDurationMs", 0L);
                    long d = durSec > 0L ? durSec : (approxMs > 0L ? Math.max(1L, approxMs / 1000L) : 0L);
                    long audSz = YouTubeEngine.computeStreamBytes(cl, u, br, d);

                    JSONObject at = f.optJSONObject("audioTrack");
                    String trackId = at != null ? at.optString("id", "") : "";
                    String rawName = at != null ? at.optString("displayName", "") : "";
                    boolean isDef = at != null && at.optBoolean("audioIsDefault", false);
                    String rawLow = rawName.toLowerCase(Locale.ROOT);
                    boolean isOrig = rawLow.contains("orig") || trackId.toLowerCase(Locale.ROOT).contains("orig");
                    boolean isDesc = !isOrig && (rawLow.contains("descript") || rawLow.contains("audiodescri"));
                    boolean isDub = !isOrig && !isDesc && (rawLow.contains("dub")
                        || rawLow.contains("dobl")
                        || (!trackId.isEmpty() && !isDef && rawLow.contains("auto")));
                    String trackType = isOrig ? YouTubeEngine.TRACK_TYPE_ORIGINAL
                        : (isDesc ? YouTubeEngine.TRACK_TYPE_DESCRIPTIVE : (isDub ? YouTubeEngine.TRACK_TYPE_DUBBED : YouTubeEngine.TRACK_TYPE_UNKNOWN));
                    String langCode = !trackId.isEmpty() ? trackId.split("\\.")[0] : "";
                    String label = YouTubeEngine.audioTrackDisplayName(langCode, rawName, isOrig, isDub, isDef && !isDub && !isDesc);
                    if (isDesc && !label.toLowerCase(Locale.ROOT).contains("descrip")) {
                        label += " (Descriptivo)";
                    }

                    YouTubeEngine.AudioTrackOption aoTrack = new YouTubeEngine.AudioTrackOption();
                    aoTrack.trackId = trackId;
                    aoTrack.langCode = langCode;
                    aoTrack.label = label;
                    aoTrack.url = u;
                    aoTrack.mime = baseMime.isEmpty() ? (isWebmAud ? "audio/webm" : "audio/mp4") : baseMime;
                    aoTrack.ext = ext;
                    aoTrack.trackType = trackType;
                    aoTrack.bitrateBps = br;
                    aoTrack.sizeBytes = audSz;
                    aoTrack.sizeEstimated = (cl <= 0L && YouTubeEngine.extractClenFromUrl(u) <= 0L && audSz > 0L);
                    aoTrack.isOriginal = isOrig;
                    aoTrack.isDubbed = isDub;
                    aoTrack.isDescriptive = isDesc;
                    aoTrack.isDefault = (isDef && !isDub && !isDesc) || isOrig;
                    aoTrack.headersJson = YouTubeEngine.headersJsonForStreamUrl(u, ua);
                    YouTubeEngine.addAudioTrackUniquePublic(localAuds, aoTrack);
                    YouTubeEngine.addAudioTrackUniquePublic(b.audioTracks, aoTrack);

                    boolean hasMulti = !langCode.isEmpty() || !rawName.isEmpty() || isDub || isDesc;
                    YouTubeEngine.StreamOption ao = new YouTubeEngine.StreamOption();
                    ao.label = "Solo Audio " + (isWebmAud ? "WEBM/Opus" : "M4A")
                        + (hasMulti ? " · " + label : "")
                        + (br > 0 ? " · " + (br / 1000) + " kbps" : "");
                    ao.url = u;
                    ao.mime = aoTrack.mime;
                    ao.ext = ext;
                    ao.isAudioOnly = true;
                    ao.audioTrackId = trackId;
                    ao.audioLangCode = langCode;
                    ao.audioTrackLabel = label;
                    ao.audioTrackType = trackType;
                    ao.audioIsOriginal = isOrig;
                    ao.audioIsDubbed = isDub;
                    ao.audioIsDescriptive = isDesc;
                    ao.headersJson = aoTrack.headersJson;
                    ao.sizeBytes = audSz;
                    ao.sizeEstimated = aoTrack.sizeEstimated;
                    YouTubeEngine.refreshLabelWithSize(ao);
                    YouTubeEngine.addStreamUniquePublic(b.streams, ao);
                    addedAny = true;
                }

                YouTubeEngine.AudioTrackOption prefM4a = YouTubeEngine.pickPreferredAudioTrackPublic(localAuds, "m4a");
                YouTubeEngine.AudioTrackOption prefWebm = YouTubeEngine.pickPreferredAudioTrackPublic(localAuds, "webm");
                YouTubeEngine.AudioTrackOption prefAny = prefM4a != null ? prefM4a : YouTubeEngine.pickPreferredAudioTrackPublic(localAuds, "");
                if (b.bestDlAudioUrl.isEmpty() && prefAny != null) b.bestDlAudioUrl = prefAny.url;

                if (prefAny != null) {
                    for (int i = 0; i < af.length(); i++) {
                        JSONObject f = af.optJSONObject(i);
                        if (f == null) continue;
                        String u = f.optString("url", "");
                        if (u.isEmpty()) continue;
                        String mime = f.optString("mimeType", "").toLowerCase(Locale.ROOT);
                        if (!mime.startsWith("video/")) continue;
                        boolean isWebm = mime.startsWith("video/webm");
                        YouTubeEngine.AudioTrackOption matchedAud = isWebm
                            ? (prefWebm != null ? prefWebm : prefAny)
                            : (prefM4a != null ? prefM4a : prefAny);
                        if (matchedAud == null || matchedAud.url.isEmpty()) continue;
                        int h = f.optInt("height", 0);
                        if (h < 144) continue;
                        int fps = f.optInt("fps", 0);
                        String ext = isWebm ? "webm" : "mp4";
                        long cl = f.optLong("contentLength", 0L);
                        long br = f.optLong("bitrate", 0L);
                        long approxMs = f.optLong("approxDurationMs", 0L);
                        long d = durSec > 0L ? durSec : (approxMs > 0L ? Math.max(1L, approxMs / 1000L) : 0L);
                        long vidSz = YouTubeEngine.computeStreamBytes(cl, u, br, d);
                        long pairAudSize = matchedAud.sizeBytes;
                        long pairAudBr = Math.max(0, matchedAud.bitrateBps);
                        long totalCombined = (vidSz > 0L && pairAudSize > 0L) ? (vidSz + pairAudSize) : vidSz;
                        boolean est = (cl <= 0L && YouTubeEngine.extractClenFromUrl(u) <= 0L) || pairAudSize <= 0L;
                        YouTubeEngine.StreamOption so = new YouTubeEngine.StreamOption();
                        String resTag = h + (fps >= 50 ? "p" + fps : "p");
                        String tier = h >= 2160 ? " 4K" : (h >= 1440 ? " 2K" : (h >= 720 ? " HD" : ""));
                        so.label = resTag + tier + " (" + ext.toUpperCase(Locale.US) + "+Audio)";
                        so.url = u;
                        so.audioUrl = matchedAud.url;
                        so.audioTrackId = matchedAud.trackId;
                        so.audioLangCode = matchedAud.langCode;
                        so.audioTrackLabel = matchedAud.label;
                        so.audioTrackType = matchedAud.trackType;
                        so.audioIsOriginal = matchedAud.isOriginal;
                        so.audioIsDubbed = matchedAud.isDubbed;
                        so.audioIsDescriptive = matchedAud.isDescriptive;
                        so.mime = isWebm ? "video/webm" : "video/mp4";
                        so.height = h;
                        so.fps = fps;
                        so.ext = ext;
                        so.headersJson = YouTubeEngine.headersJsonForStreamUrl(u, ua);
                        so.sizeBytes = totalCombined > 0L ? totalCombined : 0L;
                        so.sizeEstimated = est || pairAudSize <= 0L;
                        if (so.sizeBytes <= 0L && (br + pairAudBr) > 0L && d > 0L) {
                            so.sizeBytes = Math.round(((br + pairAudBr) / 8.0) * d);
                            so.sizeEstimated = true;
                        }
                        YouTubeEngine.refreshLabelWithSize(so);
                        YouTubeEngine.addStreamUniquePublic(b.streams, so);
                        if (!isWebm && h > b.bestDlHeight && h <= 1080) {
                            b.bestDlHeight = h;
                            b.bestDlVideoUrl = u;
                            b.bestDlAudioUrl = matchedAud.url;
                        }
                        addedAny = true;
                    }
                }
            }
            YouTubeEngine.extractCaptionsFromPlayerJson(b, j);
            if (addedAny) {
                b.error = "";
                if (b.sourceUsed.isEmpty()) {
                    b.sourceUsed = "YouTube WebView (Sin Anuncios)";
                }
            }
            return addedAny;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** Extracts ytInitialPlayerResponse JSON object from YouTube watch HTML cleanly using brace balancing. */
    static String extractInitialPlayerJsonFromHtml(String html) {
        if (html == null || html.isEmpty()) return "";
        String[] markers = {"var ytInitialPlayerResponse = ", "ytInitialPlayerResponse = ", "\"ytInitialPlayerResponse\":"};
        for (String marker : markers) {
            int idx = html.indexOf(marker);
            if (idx < 0) continue;
            int start = html.indexOf('{', idx + marker.length());
            if (start < 0) continue;
            int depth = 0;
            boolean inStr = false;
            boolean esc = false;
            int limit = Math.min(html.length(), start + 1_200_000);
            for (int i = start; i < limit; i++) {
                char c = html.charAt(i);
                if (esc) { esc = false; continue; }
                if (c == '\\' && inStr) { esc = true; continue; }
                if (c == '"') { inStr = !inStr; continue; }
                if (!inStr) {
                    if (c == '{') depth++;
                    else if (c == '}') {
                        depth--;
                        if (depth == 0) return html.substring(start, i + 1);
                    }
                }
            }
        }
        return "";
    }

    private static boolean hasDirectPlayableStream(YouTubeEngine.PlaybackBundle b) {
        for (YouTubeEngine.StreamOption so : b.streams) {
            if (!so.isAudioOnly && (so.isHls || !so.audioUrl.isEmpty() || so.height > 0)) return true;
        }
        return false;
    }

    private static String buildHeadersJson(String ua) {
        try {
            return new JSONObject()
                .put("User-Agent", ua != null && !ua.isEmpty() ? ua : "Mozilla/5.0")
                .put("Origin", "https://www.youtube.com")
                .put("Referer", "https://www.youtube.com/")
                .toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private static Map<String, String> parseQueryParams(String url) {
        Map<String, String> map = new LinkedHashMap<>();
        int q = url.indexOf('?');
        if (q < 0) return map;
        for (String p : url.substring(q + 1).split("&")) {
            int eq = p.indexOf('=');
            if (eq > 0) {
                try {
                    String k = URLDecoder.decode(p.substring(0, eq), StandardCharsets.UTF_8.name()).toLowerCase(Locale.ROOT);
                    String v = URLDecoder.decode(p.substring(eq + 1), StandardCharsets.UTF_8.name());
                    map.put(k, v);
                } catch (Exception ignored) { }
            }
        }
        return map;
    }

    private static int parseIntSafe(String s) {
        if (s == null || s.isEmpty()) return 0;
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return 0; }
    }

    static int itagHeight(int itag) {
        switch (itag) {
            case 18: return 360;
            case 22: return 720;
            case 37: return 1080;
            case 135: case 244: case 397: return 480;
            case 136: case 247: case 298: case 302: case 398: return 720;
            case 137: case 248: case 299: case 303: case 399: return 1080;
            case 264: case 271: case 308: case 400: return 1440;
            case 266: case 313: case 315: case 401: return 2160;
            default: return 720;
        }
    }
}
