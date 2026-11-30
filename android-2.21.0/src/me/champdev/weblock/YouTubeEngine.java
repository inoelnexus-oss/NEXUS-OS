package me.champdev.weblock;

import android.net.Uri;
import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONObject;

import org.schabi.newpipe.extractor.Image;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.channel.ChannelInfo;
import org.schabi.newpipe.extractor.channel.ChannelInfoItem;
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabInfo;
import org.schabi.newpipe.extractor.kiosk.KioskInfo;
import org.schabi.newpipe.extractor.linkhandler.ListLinkHandler;
import org.schabi.newpipe.extractor.localization.ContentCountry;
import org.schabi.newpipe.extractor.localization.Localization;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.DeliveryMethod;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.stream.StreamType;
import org.schabi.newpipe.extractor.stream.SubtitlesStream;
import org.schabi.newpipe.extractor.stream.VideoStream;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Motor completo de YouTube Sin Anuncios (NEXUS Tube):
 * - Motor principal TeamNewPipe/NewPipeExtractor (v0.27.1) para reproducción HD/4K, HLS y descargas MP4/M4A sin anuncios
 * - InnerTube API nativa (WEB autenticado con cookies/SAPISIDHASH para Suscripciones/Historial/Para Ti) + IOS/ANDROID_VR
 * - Failover automático multi-instancia vía Piped API, Invidious API, RSS XML de canales, Stremio (YouTubio) y yt-dlp
 * - Subtítulos VTT/TTML + SponsorBlock Auto-Skip
 */
final class YouTubeEngine {

    private static volatile String lastNewPipeLocaleKey = "";

    static synchronized void ensureNewPipeInitialized(String regionOverride) {
        String lang = defaultLangCode();
        String country = (regionOverride != null && regionOverride.length() == 2)
            ? regionOverride.toUpperCase(Locale.US)
            : defaultRegionCode();
        String key = lang + "_" + country;
        if (!key.equals(lastNewPipeLocaleKey)) {
            NewPipe.init(
                NewPipeDownloader.getInstance(),
                new Localization(lang, country),
                new ContentCountry(country)
            );
            lastNewPipeLocaleKey = key;
        }
    }

    private static final String PREF_ACCOUNT = "yt_account_cache_v1";
    private static final String PREF_LOCAL_HISTORY = "yt_local_history_v1";
    private static final String PREF_LOCAL_WL = "yt_local_watchlater_v1";
    private static final String PREF_LOCAL_SUBS = "yt_local_subs_v1";

    private static final String YT_ORIGIN = "https://www.youtube.com";
    private static final String WEB_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String IOS_UA = "com.google.ios.youtube/19.29.1 (iPhone16,2; U; CPU iOS 17_5_1 like Mac OS X;)";
    private static final String ANDROID_UA = "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip";

    static final String[] PIPED_INSTANCES = {
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.leptons.xyz",
        "https://api.piped.private.coffee",
        "https://api.piped.yt",
        "https://pipedapi.darkness.services"
    };

    static final String[] INVIDIOUS_INSTANCES = {
        "https://inv.nadeko.net",
        "https://yewtu.be",
        "https://invidious.privacydev.net",
        "https://invidious.private.coffee",
        "https://yt.artemislena.eu"
    };

    static final class AccountInfo {
        boolean loggedIn;
        String name = "";
        String handle = "";
        String avatarUrl = "";
    }

    static final class VideoItem {
        String videoId = "";
        String title = "";
        String channelName = "";
        String channelId = "";
        String channelAvatar = "";
        String thumbnail = "";
        String durationText = "";
        String viewsText = "";
        String publishedText = "";
        boolean isLive;
        boolean isShort;

        String bestThumb() {
            if (!thumbnail.isEmpty()) return thumbnail;
            if (!videoId.isEmpty()) return "https://i.ytimg.com/vi/" + videoId + "/hqdefault.jpg";
            return "";
        }
    }

    static final class ChannelItem {
        String channelId = "";
        String name = "";
        String handle = "";
        String avatarUrl = "";
        String bannerUrl = "";
        String subscribersText = "";
        String videoCountText = "";
        String description = "";
        boolean subscribed;
    }

    static final class FeedResult {
        final List<VideoItem> videos = new ArrayList<>();
        final List<ChannelItem> channels = new ArrayList<>();
        String continuation = "";
        String sourceLabel = "";
        String error = "";
    }

    static final class ChannelDetail {
        final ChannelItem info = new ChannelItem();
        final List<VideoItem> latest = new ArrayList<>();
        final List<VideoItem> popular = new ArrayList<>();
        String continuation = "";
        String error = "";
    }

    static final class SubTrack {
        String url = "";
        String langCode = "";
        String label = "";
    }

    static final class StreamOption {
        String label = "";
        String url = "";
        String audioUrl = "";
        String mime = "video/mp4";
        int height;
        String ext = "mp4";
        boolean isHls;
        boolean isAudioOnly;
        String headersJson = "{}";
    }

    static final class PlaybackBundle {
        String videoId = "";
        String title = "";
        String channelName = "";
        String channelId = "";
        String thumbnail = "";
        boolean isLive;
        String hlsUrl = "";
        String bestPlayUrl = "";
        String bestPlayAudioUrl = "";
        String bestPlayMime = "video/mp4";
        String bestDlVideoUrl = "";
        String bestDlAudioUrl = "";
        int bestDlHeight;
        final List<StreamOption> streams = new ArrayList<>();
        final List<SubTrack> subtitles = new ArrayList<>();
        final List<VideoItem> related = new ArrayList<>();
        String sourceUsed = "";
        String error = "";
    }

    // ---- Auth / Cookies / SAPISIDHASH ----

    static String cookiesForYouTube() {
        try {
            CookieManager cm = CookieManager.getInstance();
            String c1 = cm.getCookie("https://www.youtube.com");
            String c2 = cm.getCookie("https://m.youtube.com");
            Map<String, String> merged = new LinkedHashMap<>();
            parseCookieHeader(c1, merged);
            parseCookieHeader(c2, merged);
            if (merged.isEmpty()) return "";
            StringBuilder sb = new StringBuilder();
            for (Map.Entry<String, String> e : merged.entrySet()) {
                if (sb.length() > 0) sb.append("; ");
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void parseCookieHeader(String raw, Map<String, String> out) {
        if (raw == null || raw.trim().isEmpty()) return;
        String[] parts = raw.split(";");
        for (String p : parts) {
            int eq = p.indexOf('=');
            if (eq <= 0) continue;
            String k = p.substring(0, eq).trim();
            String v = p.substring(eq + 1).trim();
            if (!k.isEmpty()) out.put(k, v);
        }
    }

    private static String cookieValue(String cookieHeader, String key) {
        if (cookieHeader == null || cookieHeader.isEmpty()) return "";
        for (String p : cookieHeader.split(";")) {
            int eq = p.indexOf('=');
            if (eq <= 0) continue;
            if (key.equals(p.substring(0, eq).trim())) {
                return p.substring(eq + 1).trim();
            }
        }
        return "";
    }

    static boolean isLoggedIn() {
        String c = cookiesForYouTube();
        if (c.isEmpty()) return false;
        String sapisid = cookieValue(c, "SAPISID");
        String p3 = cookieValue(c, "__Secure-3PAPISID");
        String p1 = cookieValue(c, "__Secure-1PAPISID");
        String sid = cookieValue(c, "SID");
        return !sapisid.isEmpty() || !p3.isEmpty() || !p1.isEmpty() || (!sid.isEmpty() && !cookieValue(c, "SSID").isEmpty());
    }

    static String sapisidHashHeader(String cookieHeader) {
        String sapisid = cookieValue(cookieHeader, "SAPISID");
        String p3 = cookieValue(cookieHeader, "__Secure-3PAPISID");
        String p1 = cookieValue(cookieHeader, "__Secure-1PAPISID");
        if (sapisid.isEmpty()) sapisid = !p3.isEmpty() ? p3 : p1;
        if (sapisid.isEmpty()) return "";
        long ts = System.currentTimeMillis() / 1000L;
        List<String> parts = new ArrayList<>();
        String h0 = sha1Hex(ts + " " + sapisid + " " + YT_ORIGIN);
        if (!h0.isEmpty()) parts.add("SAPISIDHASH " + ts + "_" + h0);
        if (!p1.isEmpty()) {
            String h1 = sha1Hex(ts + " " + p1 + " " + YT_ORIGIN);
            if (!h1.isEmpty()) parts.add("SAPISID1PHASH " + ts + "_" + h1);
        }
        if (!p3.isEmpty()) {
            String h3 = sha1Hex(ts + " " + p3 + " " + YT_ORIGIN);
            if (!h3.isEmpty()) parts.add("SAPISID3PHASH " + ts + "_" + h3);
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(' ');
            sb.append(parts.get(i));
        }
        return sb.toString();
    }

    private static String sha1Hex(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] dig = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(dig.length * 2);
            for (byte b : dig) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    static AccountInfo cachedAccount() {
        AccountInfo info = new AccountInfo();
        info.loggedIn = isLoggedIn();
        try {
            JSONObject o = new JSONObject(App.prefs.getString(PREF_ACCOUNT, "{}"));
            info.name = o.optString("name", "");
            info.handle = o.optString("handle", "");
            info.avatarUrl = o.optString("avatarUrl", "");
        } catch (Exception ignored) { }
        if (info.loggedIn && info.name.isEmpty()) info.name = "Cuenta YouTube";
        return info;
    }

    static AccountInfo fetchAccountInfo(boolean forceRefresh) {
        if (!isLoggedIn()) {
            App.prefs.edit().remove(PREF_ACCOUNT).apply();
            return new AccountInfo();
        }
        AccountInfo cur = cachedAccount();
        if (!forceRefresh && !cur.name.isEmpty() && !"Cuenta YouTube".equals(cur.name)) {
            return cur;
        }
        AccountInfo res = new AccountInfo();
        res.loggedIn = true;
        res.name = cur.name.isEmpty() ? "Cuenta YouTube" : cur.name;
        res.handle = cur.handle;
        res.avatarUrl = cur.avatarUrl;
        try {
            JSONObject body = new JSONObject().put("context", webContext());
            JSONObject resp = postInnerTube("account/account_menu", body, true, DESKTOP_UA, null);
            if (resp != null) {
                JSONObject acc = findFirstObject(resp, "activeAccountHeaderRenderer");
                if (acc != null) {
                    String nm = readRunsText(acc.opt("accountName"));
                    String hd = readRunsText(acc.opt("channelHandle"));
                    if (hd.isEmpty()) hd = readRunsText(acc.opt("email"));
                    String av = pickBestThumb(acc.optJSONObject("accountPhoto"));
                    if (!nm.isEmpty()) res.name = nm;
                    if (!hd.isEmpty()) res.handle = hd;
                    if (!av.isEmpty()) res.avatarUrl = av;
                }
            }
            App.prefs.edit().putString(PREF_ACCOUNT, new JSONObject()
                .put("name", res.name)
                .put("handle", res.handle)
                .put("avatarUrl", res.avatarUrl)
                .toString()).apply();
        } catch (Exception ignored) { }
        return res;
    }

    static void signOut() {
        try {
            CookieManager cm = CookieManager.getInstance();
            String[] domains = {"https://www.youtube.com", "https://m.youtube.com", "https://accounts.google.com", "https://youtube.com"};
            for (String dom : domains) {
                String c = cm.getCookie(dom);
                if (c == null) continue;
                for (String part : c.split(";")) {
                    int eq = part.indexOf('=');
                    if (eq <= 0) continue;
                    String name = part.substring(0, eq).trim();
                    cm.setCookie(dom, name + "=; Max-Age=0; path=/");
                }
            }
            cm.flush();
        } catch (Throwable ignored) { }
        App.prefs.edit().remove(PREF_ACCOUNT).apply();
    }

    static String exportNetscapeCookies() {
        String raw = cookiesForYouTube();
        if (raw.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("# Netscape HTTP Cookie File\n# NEXUS OS YouTube Session Export\n\n");
        long exp = (System.currentTimeMillis() / 1000L) + 86400L * 365L;
        Map<String, String> map = new LinkedHashMap<>();
        parseCookieHeader(raw, map);
        for (Map.Entry<String, String> e : map.entrySet()) {
            boolean secure = e.getKey().startsWith("__Secure") || e.getKey().startsWith("__Host");
            sb.append(".youtube.com\tTRUE\t/\t").append(secure ? "TRUE" : "FALSE").append('\t')
                .append(exp).append('\t').append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        }
        return sb.toString();
    }

    // ---- Feed / Browse / Search / Channels ----

    static String defaultRegionCode() {
        String c = Locale.getDefault().getCountry();
        if (c == null || c.length() != 2) return "US";
        return c.toUpperCase(Locale.US);
    }

    static String defaultLangCode() {
        String l = Locale.getDefault().getLanguage();
        if (l == null || l.length() < 2) return "es";
        return l.toLowerCase(Locale.US);
    }

    static FeedResult fetchFeed(String tab, String category, String region, String continuation) {
        FeedResult out = new FeedResult();
        String reg = (region == null || region.isEmpty() || "GLOBAL".equalsIgnoreCase(region))
            ? defaultRegionCode() : region.toUpperCase(Locale.US);
        boolean hasCont = continuation != null && !continuation.isEmpty();

        if ("subscriptions".equals(tab)) {
            if (isLoggedIn()) {
                try {
                    JSONObject body = new JSONObject().put("context", webContext(reg));
                    if (hasCont) body.put("continuation", continuation);
                    else body.put("browseId", "FEsubscriptions");
                    JSONObject j = postInnerTube("browse", body, true, DESKTOP_UA, null);
                    if (j != null) {
                        extractFromTree(j, out.videos, out.channels);
                        out.continuation = extractContinuation(j);
                        out.sourceLabel = "YouTube Cuenta (Suscripciones)";
                    }
                    if (!hasCont) {
                        JSONObject chBody = new JSONObject().put("context", webContext(reg)).put("browseId", "FEchannels");
                        JSONObject chJ = postInnerTube("browse", chBody, true, DESKTOP_UA, null);
                        if (chJ != null) extractChannelsOnly(chJ, out.channels);
                    }
                } catch (Exception ignored) { }
            }
            if (!hasCont) {
                mergeLocalSubscribedChannels(out);
            }
            if (out.videos.isEmpty() && out.channels.isEmpty() && !isLoggedIn()) {
                out.error = "Enlaza tu cuenta o suscríbete a canales para ver tus suscripciones aquí.";
            }
            return out;
        }

        if ("channels".equals(tab)) {
            if (isLoggedIn() && !hasCont) {
                try {
                    JSONObject chBody = new JSONObject().put("context", webContext(reg)).put("browseId", "FEchannels");
                    JSONObject chJ = postInnerTube("browse", chBody, true, DESKTOP_UA, null);
                    if (chJ != null) {
                        extractChannelsOnly(chJ, out.channels);
                        out.sourceLabel = "Tus Canales Suscritos";
                    }
                } catch (Exception ignored) { }
            }
            if (!hasCont) {
                for (ChannelItem c : localSubscribedChannels()) {
                    addChannelUnique(out.channels, c);
                }
            }
            if (out.channels.isEmpty() || hasCont) {
                FeedResult chSearch = search("music gaming trailers tech anime", "channels", continuation);
                for (ChannelItem c : chSearch.channels) addChannelUnique(out.channels, c);
                if (out.continuation.isEmpty()) out.continuation = chSearch.continuation;
                if (out.sourceLabel.isEmpty()) out.sourceLabel = chSearch.sourceLabel;
            }
            return out;
        }

        if ("history".equals(tab)) {
            if (isLoggedIn()) {
                try {
                    JSONObject body = new JSONObject().put("context", webContext(reg));
                    if (hasCont) body.put("continuation", continuation);
                    else body.put("browseId", "FEhistory");
                    JSONObject j = postInnerTube("browse", body, true, DESKTOP_UA, null);
                    if (j != null) {
                        extractFromTree(j, out.videos, out.channels);
                        out.continuation = extractContinuation(j);
                        out.sourceLabel = "Historial de Cuenta YouTube";
                    }
                } catch (Exception ignored) { }
            }
            if (!hasCont) {
                for (VideoItem v : localVideoList(PREF_LOCAL_HISTORY)) addVideoUnique(out.videos, v);
                if (out.sourceLabel.isEmpty() && !out.videos.isEmpty()) out.sourceLabel = "Historial Local NEXUS";
            }
            return out;
        }

        if ("watch_later".equals(tab)) {
            if (isLoggedIn()) {
                try {
                    JSONObject body = new JSONObject().put("context", webContext(reg));
                    if (hasCont) body.put("continuation", continuation);
                    else body.put("browseId", "VLWL");
                    JSONObject j = postInnerTube("browse", body, true, DESKTOP_UA, null);
                    if (j != null) {
                        extractFromTree(j, out.videos, out.channels);
                        out.continuation = extractContinuation(j);
                        out.sourceLabel = "Ver Más Tarde (Cuenta YouTube)";
                    }
                } catch (Exception ignored) { }
            }
            if (!hasCont) {
                for (VideoItem v : localVideoList(PREF_LOCAL_WL)) addVideoUnique(out.videos, v);
                if (out.sourceLabel.isEmpty() && !out.videos.isEmpty()) out.sourceLabel = "Guardados en NEXUS";
            }
            return out;
        }

        if ("for_you".equals(tab)) {
            if (isLoggedIn()) {
                try {
                    JSONObject body = new JSONObject().put("context", webContext(reg));
                    if (hasCont) body.put("continuation", continuation);
                    else body.put("browseId", "FEwhat_to_watch");
                    JSONObject j = postInnerTube("browse", body, true, DESKTOP_UA, null);
                    if (j != null) {
                        extractFromTree(j, out.videos, out.channels);
                        out.continuation = extractContinuation(j);
                        out.sourceLabel = "Para Ti · Cuenta Enlazada";
                    }
                } catch (Exception ignored) { }
            }
            if (out.videos.isEmpty() && !hasCont) {
                FeedResult tr = fetchRecentOrTrending("all", reg, "");
                out.videos.addAll(tr.videos);
                out.channels.addAll(tr.channels);
                out.continuation = tr.continuation;
                out.sourceLabel = tr.sourceLabel.isEmpty() ? "Recomendados Sin Anuncios" : tr.sourceLabel;
                out.error = tr.error;
            }
            return out;
        }

        // Default: "recent" / Tendencias & Últimos Videos Subidos
        return fetchRecentOrTrending(category, reg, continuation);
    }

    private static FeedResult fetchRecentOrTrending(String category, String reg, String continuation) {
        FeedResult out = new FeedResult();
        String cat = category == null ? "all" : category;
        if ("live".equals(cat)) {
            return search("en vivo live music news gaming", "live", continuation);
        }
        // 1) NewPipeExtractor Kiosk Trending when browsing initial page of default trending
        if ((continuation == null || continuation.isEmpty()) && "all".equals(cat)) {
            tryNewPipeTrending(reg, out);
            if (!out.videos.isEmpty()) {
                out.sourceLabel = "NewPipeExtractor (" + reg + ")";
                return out;
            }
        }
        // 2) InnerTube FEtrending (supports music/gaming/movies/news params + pagination)
        try {
            JSONObject body = new JSONObject().put("context", webContext(reg));
            if (continuation != null && !continuation.isEmpty()) {
                body.put("continuation", continuation);
            } else {
                body.put("browseId", "FEtrending");
                String params = trendingParamsForCategory(cat);
                if (!params.isEmpty()) body.put("params", params);
            }
            JSONObject j = postInnerTube("browse", body, isLoggedIn(), DESKTOP_UA, null);
            if (j != null) {
                extractFromTree(j, out.videos, out.channels);
                out.continuation = extractContinuation(j);
                if (!out.videos.isEmpty()) {
                    out.sourceLabel = "YouTube Directo (" + reg + ")";
                    return out;
                }
            }
        } catch (Exception ignored) { }

        // 2) Piped Trending failover
        if (continuation == null || continuation.isEmpty()) {
            for (String base : PIPED_INSTANCES) {
                try {
                    String raw = httpGet(base + "/trending?region=" + Uri.encode(reg), 5500, 8000, null);
                    if (raw != null && raw.trim().startsWith("[")) {
                        JSONArray arr = new JSONArray(raw);
                        for (int i = 0; i < arr.length(); i++) {
                            VideoItem v = parsePipedVideo(arr.optJSONObject(i));
                            if (v != null) addVideoUnique(out.videos, v);
                        }
                        if (!out.videos.isEmpty()) {
                            out.sourceLabel = "Piped (" + reg + ")";
                            return out;
                        }
                    }
                } catch (Exception ignored) { }
            }

            // 3) Invidious Trending failover
            String invType = invidiousTrendingType(cat);
            for (String base : INVIDIOUS_INSTANCES) {
                try {
                    String u = base + "/api/v1/trending?region=" + Uri.encode(reg);
                    if (!invType.isEmpty()) u += "&type=" + Uri.encode(invType);
                    String raw = httpGet(u, 5500, 8000, null);
                    if (raw != null && raw.trim().startsWith("[")) {
                        JSONArray arr = new JSONArray(raw);
                        for (int i = 0; i < arr.length(); i++) {
                            VideoItem v = parseInvidiousVideo(arr.optJSONObject(i));
                            if (v != null) addVideoUnique(out.videos, v);
                        }
                        if (!out.videos.isEmpty()) {
                            out.sourceLabel = "Invidious (" + reg + ")";
                            return out;
                        }
                    }
                } catch (Exception ignored) { }
            }
        }

        if (out.videos.isEmpty()) out.error = "No se pudo cargar el feed de YouTube. Revisa tu conexión o activa WARP.";
        return out;
    }

    private static String trendingParamsForCategory(String cat) {
        switch (cat) {
            case "music": return "4gINGgt5dG1hX2NoYXJ0cw==";
            case "gaming": return "4gIcGhpnYW1pbmdfY29ycHVzX21vc3RfcG9wdWxhcg==";
            case "movies": return "4gIKGgh0cmFpbGVycw==";
            case "news": return "4gIOGg9uZXdzX2Zyb250X3BhZ2U=";
            default: return "";
        }
    }

    private static String invidiousTrendingType(String cat) {
        switch (cat) {
            case "music": return "Music";
            case "gaming": return "Gaming";
            case "movies": return "Movies";
            case "news": return "News";
            default: return "";
        }
    }

    static FeedResult search(String query, String filter, String continuation) {
        FeedResult out = new FeedResult();
        String q = query == null ? "" : query.trim();
        if (q.isEmpty() && (continuation == null || continuation.isEmpty())) return out;
        String reg = defaultRegionCode();

        // 1) NewPipeExtractor Search (primary when fresh query & standard/channels filter)
        if ((continuation == null || continuation.isEmpty()) && !"recent".equals(filter) && !"live".equals(filter)) {
            tryNewPipeSearch(q, filter, reg, out);
            if (!out.videos.isEmpty() || !out.channels.isEmpty()) {
                out.sourceLabel = "NewPipeExtractor Search";
                return out;
            }
        }

        // 2) InnerTube Search (also powers continuation & recent/live filters)
        try {
            JSONObject body = new JSONObject().put("context", webContext(reg));
            if (continuation != null && !continuation.isEmpty()) {
                body.put("continuation", continuation);
            } else {
                body.put("query", q);
                String sp = searchParamsForFilter(filter);
                if (!sp.isEmpty()) body.put("params", sp);
            }
            JSONObject j = postInnerTube("search", body, isLoggedIn(), DESKTOP_UA, null);
            if (j != null) {
                extractFromTree(j, out.videos, out.channels);
                out.continuation = extractContinuation(j);
                if (!out.videos.isEmpty() || !out.channels.isEmpty()) {
                    out.sourceLabel = "YouTube Search";
                    return out;
                }
            }
        } catch (Exception ignored) { }

        if (continuation == null || continuation.isEmpty()) {
            // 2) Piped Search failover
            String pipedFilter = "channels".equals(filter) ? "channels" : "videos";
            for (String base : PIPED_INSTANCES) {
                try {
                    String raw = httpGet(base + "/search?q=" + Uri.encode(q) + "&filter=" + pipedFilter, 5500, 8000, null);
                    if (raw != null && raw.trim().startsWith("{")) {
                        JSONObject j = new JSONObject(raw);
                        JSONArray arr = j.optJSONArray("items");
                        if (arr != null) {
                            for (int i = 0; i < arr.length(); i++) {
                                JSONObject item = arr.optJSONObject(i);
                                if (item == null) continue;
                                String tp = item.optString("type", "");
                                if ("channel".equals(tp)) {
                                    ChannelItem c = parsePipedChannel(item);
                                    if (c != null) addChannelUnique(out.channels, c);
                                } else {
                                    VideoItem v = parsePipedVideo(item);
                                    if (v != null) addVideoUnique(out.videos, v);
                                }
                            }
                        }
                        if (!out.videos.isEmpty() || !out.channels.isEmpty()) {
                            out.sourceLabel = "Piped Search";
                            return out;
                        }
                    }
                } catch (Exception ignored) { }
            }

            // 3) Invidious Search failover
            String invType = "channels".equals(filter) ? "channel" : "video";
            String extra = "recent".equals(filter) ? "&sort_by=upload_date" : "";
            for (String base : INVIDIOUS_INSTANCES) {
                try {
                    String raw = httpGet(base + "/api/v1/search?q=" + Uri.encode(q) + "&type=" + invType + extra, 5500, 8000, null);
                    if (raw != null && raw.trim().startsWith("[")) {
                        JSONArray arr = new JSONArray(raw);
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject item = arr.optJSONObject(i);
                            if (item == null) continue;
                            if ("channel".equals(item.optString("type")) || "channels".equals(filter)) {
                                ChannelItem c = parseInvidiousChannel(item);
                                if (c != null) addChannelUnique(out.channels, c);
                            } else {
                                VideoItem v = parseInvidiousVideo(item);
                                if (v != null) addVideoUnique(out.videos, v);
                            }
                        }
                        if (!out.videos.isEmpty() || !out.channels.isEmpty()) {
                            out.sourceLabel = "Invidious Search";
                            return out;
                        }
                    }
                } catch (Exception ignored) { }
            }
        }
        return out;
    }

    private static String searchParamsForFilter(String filter) {
        if ("recent".equals(filter)) return "CAISBAgCEAE="; // Sort by upload date (today/latest)
        if ("channels".equals(filter)) return "EgIQAg==";   // Channels only
        if ("live".equals(filter)) return "EgJAAQ==";       // Live streams
        return "";
    }

    static ChannelDetail fetchChannelDetail(String channelIdOrHandle) {
        ChannelDetail detail = new ChannelDetail();
        if (channelIdOrHandle == null || channelIdOrHandle.trim().isEmpty()) {
            detail.error = "Canal inválido";
            return detail;
        }
        String cid = channelIdOrHandle.trim();
        detail.info.channelId = cid;
        detail.info.subscribed = isChannelSubscribedLocally(cid);

        // 1) NewPipeExtractor Channel Info + Videos Tab
        tryNewPipeChannel(cid, detail);

        // 2) InnerTube browse channel (Videos tab -> latest uploads)
        if (detail.latest.isEmpty() || detail.info.name.isEmpty()) {
            try {
                JSONObject body = new JSONObject()
                    .put("context", webContext(defaultRegionCode()))
                    .put("browseId", cid)
                    .put("params", "EgZ2aWRlb3PyBgQKAjoA");
                JSONObject j = postInnerTube("browse", body, isLoggedIn(), DESKTOP_UA, null);
                if (j != null) {
                    parseChannelHeaderMeta(j, detail.info);
                    List<ChannelItem> dummyCh = new ArrayList<>();
                    extractFromTree(j, detail.latest, dummyCh);
                    detail.continuation = extractContinuation(j);
                }
            } catch (Exception ignored) { }
        }

        // 2) YouTube official RSS feed (fast, reliable latest 15 uploads with exact timestamps)
        if (detail.info.channelId.startsWith("UC")) {
            List<VideoItem> rss = fetchChannelRss(detail.info.channelId);
            if (!rss.isEmpty()) {
                if (detail.info.name.isEmpty()) detail.info.name = rss.get(0).channelName;
                for (VideoItem v : rss) {
                    if (v.channelId.isEmpty()) v.channelId = detail.info.channelId;
                    addVideoUnique(detail.latest, v);
                }
            }
        }

        // 3) Piped channel failover
        if (detail.latest.isEmpty() || detail.info.name.isEmpty()) {
            for (String base : PIPED_INSTANCES) {
                try {
                    String raw = httpGet(base + "/channel/" + Uri.encode(detail.info.channelId), 5500, 8000, null);
                    if (raw != null && raw.trim().startsWith("{")) {
                        JSONObject j = new JSONObject(raw);
                        if (detail.info.name.isEmpty()) detail.info.name = j.optString("name", "");
                        if (detail.info.avatarUrl.isEmpty()) detail.info.avatarUrl = j.optString("avatarUrl", "");
                        if (detail.info.bannerUrl.isEmpty()) detail.info.bannerUrl = j.optString("bannerUrl", "");
                        if (detail.info.subscribersText.isEmpty()) {
                            long subC = j.optLong("subscriberCount", -1);
                            if (subC >= 0) detail.info.subscribersText = formatCount(subC) + " suscriptores";
                        }
                        if (detail.info.description.isEmpty()) detail.info.description = j.optString("description", "");
                        JSONArray rel = j.optJSONArray("relatedStreams");
                        if (rel != null) {
                            for (int i = 0; i < rel.length(); i++) {
                                VideoItem v = parsePipedVideo(rel.optJSONObject(i));
                                if (v != null) {
                                    if (v.channelId.isEmpty()) v.channelId = detail.info.channelId;
                                    if (v.channelName.isEmpty()) v.channelName = detail.info.name;
                                    addVideoUnique(detail.latest, v);
                                }
                            }
                        }
                        if (!detail.latest.isEmpty()) break;
                    }
                } catch (Exception ignored) { }
            }
        }

        // 4) Invidious channel failover
        if (detail.latest.isEmpty()) {
            for (String base : INVIDIOUS_INSTANCES) {
                try {
                    String raw = httpGet(base + "/api/v1/channels/" + Uri.encode(detail.info.channelId), 5500, 8000, null);
                    if (raw != null && raw.trim().startsWith("{")) {
                        JSONObject j = new JSONObject(raw);
                        if (detail.info.name.isEmpty()) detail.info.name = j.optString("author", "");
                        if (detail.info.subscribersText.isEmpty()) {
                            long subC = j.optLong("subCount", -1);
                            if (subC >= 0) detail.info.subscribersText = formatCount(subC) + " suscriptores";
                        }
                        JSONArray lv = j.optJSONArray("latestVideos");
                        if (lv != null) {
                            for (int i = 0; i < lv.length(); i++) {
                                VideoItem v = parseInvidiousVideo(lv.optJSONObject(i));
                                if (v != null) addVideoUnique(detail.latest, v);
                            }
                        }
                        if (!detail.latest.isEmpty()) break;
                    }
                } catch (Exception ignored) { }
            }
        }

        for (VideoItem v : detail.latest) {
            if (v.channelName.isEmpty()) v.channelName = detail.info.name;
            if (v.channelId.isEmpty()) v.channelId = detail.info.channelId;
            if (v.channelAvatar.isEmpty()) v.channelAvatar = detail.info.avatarUrl;
        }
        return detail;
    }

    static List<VideoItem> fetchChannelRss(String channelId) {
        List<VideoItem> out = new ArrayList<>();
        if (channelId == null || !channelId.startsWith("UC")) return out;
        try {
            String xml = httpGet("https://www.youtube.com/feeds/videos.xml?channel_id=" + Uri.encode(channelId), 5000, 7000, null);
            if (xml == null || !xml.contains("<entry>")) return out;
            String chTitle = extractTag(xml, "title");
            Matcher m = Pattern.compile("<entry>([\\s\\S]*?)</entry>").matcher(xml);
            while (m.find()) {
                String block = m.group(1);
                String vid = extractTag(block, "yt:videoId");
                String title = unescapeXml(extractTag(block, "title"));
                String author = unescapeXml(extractTag(block, "name"));
                String pub = extractTag(block, "published");
                if (vid.isEmpty() || title.isEmpty()) continue;
                VideoItem v = new VideoItem();
                v.videoId = vid;
                v.title = title;
                v.channelId = channelId;
                v.channelName = author.isEmpty() ? unescapeXml(chTitle) : author;
                v.publishedText = pub.length() >= 10 ? pub.substring(0, 10) : pub;
                v.thumbnail = "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg";
                out.add(v);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static boolean toggleSubscribeChannel(ChannelItem ch, boolean subscribe) {
        if (ch == null || ch.channelId.isEmpty()) return false;
        saveLocalSub(ch, subscribe);
        if (isLoggedIn()) {
            try {
                JSONObject body = new JSONObject()
                    .put("context", webContext(defaultRegionCode()))
                    .put("channelIds", new JSONArray().put(ch.channelId));
                JSONObject r = postInnerTube(subscribe ? "subscription/subscribe" : "subscription/unsubscribe",
                    body, true, DESKTOP_UA, null);
                return r != null;
            } catch (Exception ignored) { }
        }
        return true;
    }

    // ---- Playback & Download Stream Resolution (100% Ad-Free) ----

    static PlaybackBundle resolvePlayback(String videoId) {
        PlaybackBundle b = new PlaybackBundle();
        b.videoId = videoId == null ? "" : videoId.trim();
        if (b.videoId.isEmpty()) {
            b.error = "ID de video vacío";
            return b;
        }
        b.thumbnail = "https://i.ytimg.com/vi/" + b.videoId + "/hqdefault.jpg";

        // 1) PRIMARY ENGINE: TeamNewPipe NewPipeExtractor (same engine used by NewPipe for ad-free streaming & downloads)
        tryNewPipePlayback(b);

        // 2) InnerTube failover/supplement (IOS HLS / ANDROID_VR / ANDROID / TVHTML5) if NewPipe missed playable or HD mux streams
        if (b.bestDlVideoUrl.isEmpty() || b.streams.isEmpty()) {
            tryInnerTubePlayer(b, "IOS", "19.29.1", IOS_UA, false);
        }
        if (b.bestDlVideoUrl.isEmpty() || b.streams.isEmpty()) {
            tryInnerTubePlayer(b, "ANDROID_VR", "1.57.29", ANDROID_UA, false);
        }
        if (b.streams.isEmpty()) {
            tryInnerTubePlayer(b, "ANDROID", "19.29.37", ANDROID_UA, isLoggedIn());
        }
        if (b.streams.isEmpty()) {
            tryInnerTubePlayer(b, "TVHTML5_SIMPLY_EMBEDDED_PLAYER", "2.0", DESKTOP_UA, false);
        }

        // 3) Piped API failover
        if (b.streams.isEmpty() || b.related.isEmpty()) {
            tryPipedStreams(b);
        }

        // 4) Invidious API failover
        if (b.streams.isEmpty()) {
            tryInvidiousStreams(b);
        }

        // 5) Stremio YouTube Addons failover (YouTubio ElfHosted / YouTube Channels)
        if (b.streams.isEmpty()) {
            tryStremioYoutubeAddons(b);
        }

        // 6) On-demand yt-dlp engine fallback (handles signature/n-challenge rotations cleanly)
        if (b.streams.isEmpty() && b.hlsUrl.isEmpty()) {
            tryYtDlpFallback(b);
        }

        // Pick best playback URL (prefer HLS for smooth adaptive playback, then >=720p muxed MP4, then 1080p adaptive + M4A audio, then 360p muxed)
        if (!b.hlsUrl.isEmpty()) {
            b.bestPlayUrl = b.hlsUrl;
            b.bestPlayAudioUrl = "";
            b.bestPlayMime = "application/x-mpegURL";
        } else {
            StreamOption muxed = null;
            StreamOption vidOnly = null;
            StreamOption audOnly = null;
            for (StreamOption so : b.streams) {
                if (so.isAudioOnly) {
                    if (audOnly == null) audOnly = so;
                } else if (!so.isHls && so.audioUrl.isEmpty()) {
                    if (muxed == null || so.height > muxed.height) muxed = so;
                } else if (!so.isHls && !so.audioUrl.isEmpty()) {
                    if (vidOnly == null || so.height > vidOnly.height) vidOnly = so;
                }
            }
            if (muxed != null && (muxed.height >= 720 || vidOnly == null || NetSpeedGuard.isUltraSlow())) {
                b.bestPlayUrl = muxed.url;
                b.bestPlayAudioUrl = "";
                b.bestPlayMime = muxed.mime;
            } else if (vidOnly != null) {
                b.bestPlayUrl = vidOnly.url;
                b.bestPlayAudioUrl = vidOnly.audioUrl;
                b.bestPlayMime = vidOnly.mime;
            } else if (muxed != null) {
                b.bestPlayUrl = muxed.url;
                b.bestPlayAudioUrl = "";
                b.bestPlayMime = muxed.mime;
            } else if (audOnly != null) {
                b.bestPlayUrl = audOnly.url;
                b.bestPlayMime = audOnly.mime;
            }
        }

        if (b.bestPlayUrl.isEmpty() && b.error.isEmpty()) {
            b.error = "No se encontró stream directo para este video. Prueba con 'Web Sin Anuncios'.";
        }
        return b;
    }

    // ---- TeamNewPipe NewPipeExtractor Integration (Primary Playback, Downloads, Search, Trending & Channels) ----

    static void tryNewPipePlayback(PlaybackBundle b) {
        if (b == null || b.videoId.isEmpty()) return;
        try {
            ensureNewPipeInitialized(null);
            String watchUrl = YT_ORIGIN + "/watch?v=" + b.videoId;
            StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, watchUrl);
            if (info == null) return;

            if (b.title.isEmpty() && info.getName() != null) b.title = info.getName();
            if (b.channelName.isEmpty() && info.getUploaderName() != null) b.channelName = info.getUploaderName();
            if (b.channelId.isEmpty()) b.channelId = extractChannelIdFromUrl(info.getUploaderUrl());
            String bestThumb = pickNewPipeImage(info.getThumbnails());
            if (!bestThumb.isEmpty()) b.thumbnail = bestThumb;
            StreamType st = info.getStreamType();
            b.isLive = b.isLive || st == StreamType.LIVE_STREAM || st == StreamType.AUDIO_LIVE_STREAM;

            String hls = info.getHlsUrl();
            if (hls != null && !hls.isEmpty()) {
                if (b.hlsUrl.isEmpty()) b.hlsUrl = hls;
                StreamOption hlsOpt = new StreamOption();
                hlsOpt.label = "Auto HD (NewPipe HLS Sin Anuncios)";
                hlsOpt.url = hls;
                hlsOpt.mime = "application/x-mpegURL";
                hlsOpt.isHls = true;
                hlsOpt.ext = "mp4";
                addStreamUnique(b.streams, hlsOpt);
            }

            // Collect Audio streams (prefer M4A for universal MP4/MergingMediaSource & Downloads muxing compatibility)
            String bestM4aUrl = "";
            int bestM4aBitrate = -1;
            String bestAnyAudioUrl = "";
            int bestAnyAudioBitrate = -1;

            List<AudioStream> audioStreams = info.getAudioStreams();
            if (audioStreams != null) {
                for (AudioStream a : audioStreams) {
                    if (a == null || !a.isUrl()) continue;
                    String au = a.getContent();
                    if (au == null || au.isEmpty()) continue;
                    int br = Math.max(0, a.getAverageBitrate());
                    String fmtName = a.getFormat() != null ? a.getFormat().getName() : "M4A";
                    String fmtUpper = fmtName.toUpperCase(Locale.US);
                    String ext = (a.getFormat() != null && a.getFormat().getSuffix() != null && !a.getFormat().getSuffix().isEmpty())
                        ? a.getFormat().getSuffix() : "m4a";
                    String mime = (a.getFormat() != null && a.getFormat().getMimeType() != null && !a.getFormat().getMimeType().isEmpty())
                        ? a.getFormat().getMimeType() : "audio/mp4";

                    boolean isM4a = fmtUpper.contains("M4A") || mime.contains("mp4");
                    if (isM4a && br >= bestM4aBitrate) {
                        bestM4aBitrate = br;
                        bestM4aUrl = au;
                    }
                    if (br >= bestAnyAudioBitrate) {
                        bestAnyAudioBitrate = br;
                        bestAnyAudioUrl = au;
                    }

                    StreamOption ao = new StreamOption();
                    ao.label = "Solo Audio " + fmtUpper + (br > 0 ? " · " + br + " kbps" : "") + " (NewPipe)";
                    ao.url = au;
                    ao.mime = mime;
                    ao.ext = ext;
                    ao.isAudioOnly = true;
                    addStreamUnique(b.streams, ao);
                }
            }

            String pairAudioUrl = !bestM4aUrl.isEmpty() ? bestM4aUrl : bestAnyAudioUrl;
            if (b.bestDlAudioUrl.isEmpty() && !pairAudioUrl.isEmpty()) {
                b.bestDlAudioUrl = pairAudioUrl;
            }

            // Progressive muxed video+audio streams (typically 360p/720p direct MP4)
            List<VideoStream> muxedList = info.getVideoStreams();
            if (muxedList != null) {
                List<VideoStream> sortedMux = new ArrayList<>(muxedList);
                Collections.sort(sortedMux, (v1, v2) -> Integer.compare(v2.getHeight(), v1.getHeight()));
                for (VideoStream vs : sortedMux) {
                    if (vs == null || !vs.isUrl()) continue;
                    if (vs.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) continue;
                    String vu = vs.getContent();
                    if (vu == null || vu.isEmpty()) continue;
                    int h = Math.max(0, vs.getHeight());
                    String resLabel = vs.getResolution() != null && !vs.getResolution().isEmpty()
                        ? vs.getResolution() : (h > 0 ? h + "p" : "SD");
                    String ext = (vs.getFormat() != null && vs.getFormat().getSuffix() != null && !vs.getFormat().getSuffix().isEmpty())
                        ? vs.getFormat().getSuffix() : "mp4";
                    String mime = (vs.getFormat() != null && vs.getFormat().getMimeType() != null && !vs.getFormat().getMimeType().isEmpty())
                        ? vs.getFormat().getMimeType() : "video/mp4";
                    StreamOption so = new StreamOption();
                    so.label = resLabel + " " + ext.toUpperCase(Locale.US) + " Directo (NewPipe)";
                    so.url = vu;
                    so.mime = mime;
                    so.height = h;
                    so.ext = ext;
                    addStreamUnique(b.streams, so);
                }
            }

            // Adaptive HD/FHD/4K video-only streams paired with audio for dual-stream playback & MP4 mux downloads
            List<VideoStream> vidOnlyList = info.getVideoOnlyStreams();
            if (vidOnlyList != null && !pairAudioUrl.isEmpty()) {
                List<VideoStream> sortedVid = new ArrayList<>(vidOnlyList);
                Collections.sort(sortedVid, (v1, v2) -> {
                    boolean m1 = v1.getFormat() != null && "MPEG-4".equalsIgnoreCase(v1.getFormat().getName());
                    boolean m2 = v2.getFormat() != null && "MPEG-4".equalsIgnoreCase(v2.getFormat().getName());
                    int cmp = Integer.compare(v2.getHeight(), v1.getHeight());
                    if (cmp != 0) return cmp;
                    return Boolean.compare(m2, m1);
                });
                Set<String> seenResFmt = new LinkedHashSet<>();
                for (VideoStream vs : sortedVid) {
                    if (vs == null || !vs.isUrl()) continue;
                    if (vs.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) continue;
                    String vu = vs.getContent();
                    if (vu == null || vu.isEmpty()) continue;
                    int h = Math.max(0, vs.getHeight());
                    if (h < 480) continue;
                    String ext = (vs.getFormat() != null && vs.getFormat().getSuffix() != null && !vs.getFormat().getSuffix().isEmpty())
                        ? vs.getFormat().getSuffix() : "mp4";
                    String resLabel = vs.getResolution() != null && !vs.getResolution().isEmpty()
                        ? vs.getResolution() : (h + "p");
                    String key = resLabel + "_" + ext;
                    if (!seenResFmt.add(key)) continue;

                    String mime = (vs.getFormat() != null && vs.getFormat().getMimeType() != null && !vs.getFormat().getMimeType().isEmpty())
                        ? vs.getFormat().getMimeType() : "video/mp4";

                    StreamOption so = new StreamOption();
                    so.label = resLabel + " HD (" + ext.toUpperCase(Locale.US) + "+Audio · NewPipe)";
                    so.url = vu;
                    so.audioUrl = pairAudioUrl;
                    so.mime = mime;
                    so.height = h;
                    so.ext = ext;
                    addStreamUnique(b.streams, so);

                    if ("mp4".equalsIgnoreCase(ext) && h > b.bestDlHeight && h <= 1080) {
                        b.bestDlHeight = h;
                        b.bestDlVideoUrl = vu;
                        b.bestDlAudioUrl = pairAudioUrl;
                    }
                }
            }

            // Subtitles
            List<SubtitlesStream> subs = info.getSubtitles();
            if (subs != null && b.subtitles.isEmpty()) {
                for (SubtitlesStream sub : subs) {
                    if (sub == null || !sub.isUrl()) continue;
                    String su = sub.getContent();
                    if (su == null || su.isEmpty()) continue;
                    SubTrack st = new SubTrack();
                    st.url = su;
                    st.langCode = sub.getLanguageTag() != null ? sub.getLanguageTag() : "";
                    st.label = sub.getDisplayLanguageName() != null && !sub.getDisplayLanguageName().isEmpty()
                        ? sub.getDisplayLanguageName() : st.langCode;
                    b.subtitles.add(st);
                }
            }

            // Related items
            List<InfoItem> related = info.getRelatedItems();
            if (related != null && b.related.isEmpty()) {
                for (InfoItem item : related) {
                    if (item instanceof StreamInfoItem) {
                        VideoItem rv = mapNewPipeStreamItem((StreamInfoItem) item);
                        if (rv != null) addVideoUnique(b.related, rv);
                    }
                }
            }

            if (!b.hlsUrl.isEmpty() || !b.streams.isEmpty()) {
                b.sourceUsed = "NewPipeExtractor (v0.27.1)";
            }
        } catch (Throwable ignored) { }
    }

    private static void tryNewPipeTrending(String region, FeedResult out) {
        try {
            ensureNewPipeInitialized(region);
            KioskInfo kiosk = KioskInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/feed/trending");
            if (kiosk == null || kiosk.getRelatedItems() == null) return;
            for (InfoItem item : kiosk.getRelatedItems()) {
                if (item instanceof StreamInfoItem) {
                    VideoItem v = mapNewPipeStreamItem((StreamInfoItem) item);
                    if (v != null) addVideoUnique(out.videos, v);
                }
            }
        } catch (Throwable ignored) { }
    }

    private static void tryNewPipeSearch(String query, String filter, String region, FeedResult out) {
        try {
            ensureNewPipeInitialized(region);
            List<String> contentFilter = "channels".equals(filter)
                ? Collections.singletonList("channels")
                : Collections.emptyList();
            SearchInfo search = SearchInfo.getInfo(
                ServiceList.YouTube,
                ServiceList.YouTube.getSearchQHFactory().fromQuery(query, contentFilter, "")
            );
            if (search == null || search.getRelatedItems() == null) return;
            for (InfoItem item : search.getRelatedItems()) {
                if (item instanceof StreamInfoItem) {
                    VideoItem v = mapNewPipeStreamItem((StreamInfoItem) item);
                    if (v != null) addVideoUnique(out.videos, v);
                } else if (item instanceof ChannelInfoItem) {
                    ChannelItem c = mapNewPipeChannelItem((ChannelInfoItem) item);
                    if (c != null) addChannelUnique(out.channels, c);
                }
            }
        } catch (Throwable ignored) { }
    }

    private static void tryNewPipeChannel(String cid, ChannelDetail detail) {
        try {
            ensureNewPipeInitialized(null);
            String url = cid.startsWith("http")
                ? cid
                : (cid.startsWith("@") ? YT_ORIGIN + "/" + cid : YT_ORIGIN + "/channel/" + Uri.encode(cid));
            ChannelInfo ch = ChannelInfo.getInfo(ServiceList.YouTube, url);
            if (ch == null) return;
            if (detail.info.name.isEmpty() && ch.getName() != null) detail.info.name = ch.getName();
            String chId = extractChannelIdFromUrl(ch.getUrl());
            if (!chId.isEmpty()) detail.info.channelId = chId;
            if (detail.info.avatarUrl.isEmpty()) detail.info.avatarUrl = pickNewPipeImage(ch.getAvatars());
            if (detail.info.bannerUrl.isEmpty()) detail.info.bannerUrl = pickNewPipeImage(ch.getBanners());
            if (detail.info.subscribersText.isEmpty() && ch.getSubscriberCount() >= 0) {
                detail.info.subscribersText = formatCount(ch.getSubscriberCount()) + " suscriptores";
            }
            if (detail.info.description.isEmpty() && ch.getDescription() != null) {
                detail.info.description = ch.getDescription();
            }
            List<ListLinkHandler> tabs = ch.getTabs();
            if (tabs != null && !tabs.isEmpty()) {
                ChannelTabInfo tab = ChannelTabInfo.getInfo(ServiceList.YouTube, tabs.get(0));
                if (tab != null && tab.getRelatedItems() != null) {
                    for (InfoItem item : tab.getRelatedItems()) {
                        if (item instanceof StreamInfoItem) {
                            VideoItem v = mapNewPipeStreamItem((StreamInfoItem) item);
                            if (v != null) addVideoUnique(detail.latest, v);
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
    }

    private static VideoItem mapNewPipeStreamItem(StreamInfoItem item) {
        if (item == null || item.getUrl() == null) return null;
        String vid = extractVideoIdFromUrl(item.getUrl());
        if (vid.isEmpty()) return null;
        VideoItem v = new VideoItem();
        v.videoId = vid;
        v.title = item.getName() != null ? item.getName() : "";
        v.channelName = item.getUploaderName() != null ? item.getUploaderName() : "";
        v.channelId = extractChannelIdFromUrl(item.getUploaderUrl());
        v.channelAvatar = pickNewPipeImage(item.getUploaderAvatars());
        v.thumbnail = pickNewPipeImage(item.getThumbnails());
        StreamType st = item.getStreamType();
        v.isLive = st == StreamType.LIVE_STREAM || st == StreamType.AUDIO_LIVE_STREAM;
        long dur = item.getDuration();
        v.durationText = v.isLive ? "EN VIVO" : formatDuration(dur);
        long views = item.getViewCount();
        v.viewsText = views >= 0 ? formatCount(views) + " vistas" : "";
        v.publishedText = item.getTextualUploadDate() != null ? item.getTextualUploadDate() : "";
        v.isShort = item.isShortFormContent();
        return v.title.isEmpty() ? null : v;
    }

    private static ChannelItem mapNewPipeChannelItem(ChannelInfoItem item) {
        if (item == null || item.getUrl() == null) return null;
        String cid = extractChannelIdFromUrl(item.getUrl());
        if (cid.isEmpty()) return null;
        ChannelItem c = new ChannelItem();
        c.channelId = cid;
        c.name = item.getName() != null ? item.getName() : "";
        c.avatarUrl = pickNewPipeImage(item.getThumbnails());
        long subs = item.getSubscriberCount();
        if (subs >= 0) c.subscribersText = formatCount(subs) + " suscriptores";
        c.description = item.getDescription() != null ? item.getDescription() : "";
        c.subscribed = isChannelSubscribedLocally(cid);
        return c.name.isEmpty() ? null : c;
    }

    private static String pickNewPipeImage(List<Image> images) {
        if (images == null || images.isEmpty()) return "";
        String best = "";
        int bestW = -1;
        for (Image img : images) {
            if (img == null || img.getUrl() == null || img.getUrl().isEmpty()) continue;
            int w = Math.max(0, img.getWidth());
            if (w >= bestW) {
                bestW = w;
                best = img.getUrl();
            }
        }
        return best;
    }

    static String extractVideoIdFromUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        try {
            Uri u = Uri.parse(url);
            String v = u.getQueryParameter("v");
            if (v != null && v.length() >= 6) return v;
            String path = u.getPath();
            if (path != null) {
                if (path.startsWith("/shorts/")) return path.substring(8).split("[/?]")[0];
                if (path.startsWith("/live/")) return path.substring(6).split("[/?]")[0];
                if ("youtu.be".equalsIgnoreCase(u.getHost()) && path.length() > 1) {
                    return path.substring(1).split("[/?]")[0];
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    static String extractChannelIdFromUrl(String url) {
        if (url == null || url.isEmpty()) return "";
        if (url.contains("/channel/")) {
            return url.substring(url.indexOf("/channel/") + 9).split("[/?]")[0];
        }
        if (url.contains("/@")) {
            return "@" + url.substring(url.indexOf("/@") + 2).split("[/?]")[0];
        }
        return "";
    }

    private static void tryInnerTubePlayer(PlaybackBundle b, String clientName, String clientVersion, String ua, boolean useCookies) {
        try {
            JSONObject client = new JSONObject()
                .put("clientName", clientName)
                .put("clientVersion", clientVersion)
                .put("hl", defaultLangCode())
                .put("gl", defaultRegionCode());
            if ("IOS".equals(clientName)) {
                client.put("deviceMake", "Apple").put("deviceModel", "iPhone16,2").put("osName", "iOS").put("osVersion", "17.5.1.21F90");
            } else if ("ANDROID_VR".equals(clientName)) {
                client.put("deviceMake", "Oculus").put("deviceModel", "Quest 3").put("osName", "Android").put("osVersion", "12");
            } else if ("ANDROID".equals(clientName)) {
                client.put("androidSdkVersion", 34).put("osName", "Android").put("osVersion", "14");
            }
            JSONObject ctx = new JSONObject().put("client", client);
            if ("TVHTML5_SIMPLY_EMBEDDED_PLAYER".equals(clientName)) {
                ctx.put("thirdParty", new JSONObject().put("embedUrl", "https://www.youtube.com/"));
            }
            JSONObject body = new JSONObject()
                .put("context", ctx)
                .put("videoId", b.videoId)
                .put("contentCheckOk", true)
                .put("racyCheckOk", true);

            JSONObject j = postInnerTube("player", body, useCookies, ua, clientName);
            if (j == null) return;

            JSONObject ps = j.optJSONObject("playabilityStatus");
            String status = ps != null ? ps.optString("status", "") : "";
            if (!"OK".equals(status) && b.error.isEmpty()) {
                String reason = ps != null ? ps.optString("reason", "") : "";
                if (!reason.isEmpty()) b.error = reason;
            }

            JSONObject vd = j.optJSONObject("videoDetails");
            if (vd != null) {
                if (b.title.isEmpty()) b.title = vd.optString("title", "");
                if (b.channelName.isEmpty()) b.channelName = vd.optString("author", "");
                if (b.channelId.isEmpty()) b.channelId = vd.optString("channelId", "");
                b.isLive = b.isLive || vd.optBoolean("isLiveContent", false);
                String th = pickBestThumb(vd.optJSONObject("thumbnail"));
                if (!th.isEmpty()) b.thumbnail = th;
            }

            JSONObject sd = j.optJSONObject("streamingData");
            if (sd != null) {
                String hls = sd.optString("hlsManifestUrl", "");
                if (!hls.isEmpty() && b.hlsUrl.isEmpty()) {
                    b.hlsUrl = hls;
                    StreamOption so = new StreamOption();
                    so.label = "Auto HD (HLS Sin Anuncios)";
                    so.url = hls;
                    so.mime = "application/x-mpegURL";
                    so.isHls = true;
                    so.ext = "mp4";
                    so.headersJson = headersJsonForUa(ua);
                    addStreamUnique(b.streams, so);
                }

                // Muxed formats (typically 360p / 720p MP4 with audio)
                JSONArray fmts = sd.optJSONArray("formats");
                if (fmts != null) {
                    for (int i = 0; i < fmts.length(); i++) {
                        JSONObject f = fmts.optJSONObject(i);
                        if (f == null) continue;
                        String u = f.optString("url", "");
                        if (u.isEmpty()) continue;
                        int h = f.optInt("height", 360);
                        String mime = f.optString("mimeType", "video/mp4").split(";")[0].trim();
                        if (!mime.contains("mp4") && !mime.contains("webm")) continue;
                        StreamOption so = new StreamOption();
                        so.label = h + "p MP4 (Directo)";
                        so.url = u;
                        so.mime = mime;
                        so.height = h;
                        so.ext = mime.contains("webm") ? "webm" : "mp4";
                        so.headersJson = headersJsonForUa(ua);
                        addStreamUnique(b.streams, so);
                    }
                }

                // Adaptive formats -> pair highest H.264/MP4 video with M4A AAC audio for native Download muxing & ExoPlayer MergingMediaSource!
                JSONArray af = sd.optJSONArray("adaptiveFormats");
                if (af != null) {
                    String bestM4aAudio = "";
                    int bestAudioBitrate = -1;
                    for (int i = 0; i < af.length(); i++) {
                        JSONObject f = af.optJSONObject(i);
                        if (f == null) continue;
                        String u = f.optString("url", "");
                        if (u.isEmpty()) continue;
                        String mime = f.optString("mimeType", "");
                        if (mime.startsWith("audio/mp4")) {
                            int br = f.optInt("bitrate", 0);
                            if (br > bestAudioBitrate) {
                                bestAudioBitrate = br;
                                bestM4aAudio = u;
                            }
                        }
                    }
                    if (!bestM4aAudio.isEmpty()) {
                        StreamOption ao = new StreamOption();
                        ao.label = "Solo Audio M4A (Alta Calidad)";
                        ao.url = bestM4aAudio;
                        ao.mime = "audio/mp4";
                        ao.isAudioOnly = true;
                        ao.ext = "m4a";
                        ao.headersJson = headersJsonForUa(ua);
                        addStreamUnique(b.streams, ao);
                        if (b.bestDlAudioUrl.isEmpty()) b.bestDlAudioUrl = bestM4aAudio;
                    }
                    if (!bestM4aAudio.isEmpty()) {
                        for (int i = 0; i < af.length(); i++) {
                            JSONObject f = af.optJSONObject(i);
                            if (f == null) continue;
                            String u = f.optString("url", "");
                            if (u.isEmpty()) continue;
                            String mime = f.optString("mimeType", "");
                            if (!mime.startsWith("video/mp4")) continue;
                            int h = f.optInt("height", 0);
                            if (h < 480) continue;
                            StreamOption so = new StreamOption();
                            so.label = h + "p HD (Video+Audio Mux)";
                            so.url = u;
                            so.audioUrl = bestM4aAudio;
                            so.mime = "video/mp4";
                            so.height = h;
                            so.ext = "mp4";
                            so.headersJson = headersJsonForUa(ua);
                            addStreamUnique(b.streams, so);
                            if (h > b.bestDlHeight && h <= 1080) {
                                b.bestDlHeight = h;
                                b.bestDlVideoUrl = u;
                                b.bestDlAudioUrl = bestM4aAudio;
                            }
                        }
                    }
                }
                if (b.sourceUsed.isEmpty() && (!b.hlsUrl.isEmpty() || !b.streams.isEmpty())) {
                    b.sourceUsed = "YouTube InnerTube (" + clientName + ")";
                }
            }

            // Captions (VTT subtitles)
            JSONObject caps = j.optJSONObject("captions");
            JSONObject trackList = caps != null ? caps.optJSONObject("playerCaptionsTracklistRenderer") : null;
            JSONArray tracks = trackList != null ? trackList.optJSONArray("captionTracks") : null;
            if (tracks != null && b.subtitles.isEmpty()) {
                for (int i = 0; i < tracks.length(); i++) {
                    JSONObject tr = tracks.optJSONObject(i);
                    if (tr == null) continue;
                    String bu = tr.optString("baseUrl", "");
                    if (bu.isEmpty()) continue;
                    if (!bu.contains("fmt=")) bu += (bu.contains("?") ? "&" : "?") + "fmt=vtt";
                    SubTrack st = new SubTrack();
                    st.url = bu;
                    st.langCode = tr.optString("languageCode", "");
                    st.label = readRunsText(tr.opt("name"));
                    if (st.label.isEmpty()) st.label = st.langCode;
                    b.subtitles.add(st);
                }
            }
        } catch (Exception ignored) { }
    }

    private static void tryPipedStreams(PlaybackBundle b) {
        for (String base : PIPED_INSTANCES) {
            try {
                String raw = httpGet(base + "/streams/" + Uri.encode(b.videoId), 5500, 8500, null);
                if (raw == null || !raw.trim().startsWith("{")) continue;
                JSONObject j = new JSONObject(raw);
                if (j.has("error") && !j.optString("error").isEmpty()) continue;
                if (b.title.isEmpty()) b.title = j.optString("title", "");
                if (b.channelName.isEmpty()) b.channelName = j.optString("uploader", "");
                if (b.channelId.isEmpty()) {
                    String upUrl = j.optString("uploaderUrl", "");
                    if (upUrl.contains("/channel/")) b.channelId = upUrl.substring(upUrl.indexOf("/channel/") + 9);
                }
                if (b.thumbnail.isEmpty() && !j.optString("thumbnailUrl", "").isEmpty()) {
                    b.thumbnail = j.optString("thumbnailUrl");
                }
                b.isLive = b.isLive || j.optBoolean("livestream", false);
                String hls = j.optString("hls", "");
                if (!hls.isEmpty() && b.hlsUrl.isEmpty()) {
                    b.hlsUrl = hls;
                    StreamOption so = new StreamOption();
                    so.label = "Auto HD (Piped HLS)";
                    so.url = hls;
                    so.mime = "application/x-mpegURL";
                    so.isHls = true;
                    so.ext = "mp4";
                    addStreamUnique(b.streams, so);
                }
                String bestAudio = "";
                JSONArray auds = j.optJSONArray("audioStreams");
                if (auds != null) {
                    int maxBr = -1;
                    for (int i = 0; i < auds.length(); i++) {
                        JSONObject a = auds.optJSONObject(i);
                        if (a == null) continue;
                        String au = a.optString("url", "");
                        String fmt = a.optString("format", "");
                        int br = a.optInt("bitrate", 0);
                        if (!au.isEmpty() && fmt.toUpperCase(Locale.US).contains("M4A") && br > maxBr) {
                            maxBr = br;
                            bestAudio = au;
                        }
                    }
                    if (!bestAudio.isEmpty()) {
                        StreamOption ao = new StreamOption();
                        ao.label = "Solo Audio M4A (Piped)";
                        ao.url = bestAudio;
                        ao.mime = "audio/mp4";
                        ao.isAudioOnly = true;
                        ao.ext = "m4a";
                        addStreamUnique(b.streams, ao);
                    }
                }
                JSONArray vids = j.optJSONArray("videoStreams");
                if (vids != null) {
                    for (int i = 0; i < vids.length(); i++) {
                        JSONObject v = vids.optJSONObject(i);
                        if (v == null) continue;
                        String vu = v.optString("url", "");
                        if (vu.isEmpty()) continue;
                        boolean videoOnly = v.optBoolean("videoOnly", false);
                        String fmt = v.optString("format", "");
                        int h = v.optInt("height", parseHeight(v.optString("quality", "")));
                        if (videoOnly && (bestAudio.isEmpty() || !fmt.toUpperCase(Locale.US).contains("MPEG"))) continue;
                        StreamOption so = new StreamOption();
                        so.label = (h > 0 ? h + "p " : "") + (videoOnly ? "HD (Piped Mux)" : "MP4 (Piped)");
                        so.url = vu;
                        if (videoOnly) so.audioUrl = bestAudio;
                        so.mime = "video/mp4";
                        so.height = h;
                        so.ext = "mp4";
                        addStreamUnique(b.streams, so);
                        if (videoOnly && h > b.bestDlHeight && h <= 1080) {
                            b.bestDlHeight = h;
                            b.bestDlVideoUrl = vu;
                            b.bestDlAudioUrl = bestAudio;
                        }
                    }
                }
                JSONArray subs = j.optJSONArray("subtitles");
                if (subs != null && b.subtitles.isEmpty()) {
                    for (int i = 0; i < subs.length(); i++) {
                        JSONObject s = subs.optJSONObject(i);
                        if (s == null) continue;
                        String su = s.optString("url", "");
                        if (su.isEmpty()) continue;
                        SubTrack st = new SubTrack();
                        st.url = su;
                        st.langCode = s.optString("code", "");
                        st.label = s.optString("name", st.langCode);
                        b.subtitles.add(st);
                    }
                }
                JSONArray rel = j.optJSONArray("relatedStreams");
                if (rel != null && b.related.isEmpty()) {
                    for (int i = 0; i < rel.length(); i++) {
                        VideoItem rv = parsePipedVideo(rel.optJSONObject(i));
                        if (rv != null) addVideoUnique(b.related, rv);
                    }
                }
                if (b.sourceUsed.isEmpty() && (!b.hlsUrl.isEmpty() || !b.streams.isEmpty())) {
                    b.sourceUsed = "Piped API";
                }
                if (!b.hlsUrl.isEmpty() || !b.streams.isEmpty()) return;
            } catch (Exception ignored) { }
        }
    }

    private static void tryInvidiousStreams(PlaybackBundle b) {
        for (String base : INVIDIOUS_INSTANCES) {
            try {
                String raw = httpGet(base + "/api/v1/videos/" + Uri.encode(b.videoId), 5500, 8500, null);
                if (raw == null || !raw.trim().startsWith("{")) continue;
                JSONObject j = new JSONObject(raw);
                if (b.title.isEmpty()) b.title = j.optString("title", "");
                if (b.channelName.isEmpty()) b.channelName = j.optString("author", "");
                if (b.channelId.isEmpty()) b.channelId = j.optString("authorId", "");
                b.isLive = b.isLive || j.optBoolean("liveNow", false);
                String hls = j.optString("hlsUrl", "");
                if (!hls.isEmpty() && b.hlsUrl.isEmpty()) {
                    b.hlsUrl = hls;
                    StreamOption so = new StreamOption();
                    so.label = "Auto HD (Invidious HLS)";
                    so.url = hls;
                    so.mime = "application/x-mpegURL";
                    so.isHls = true;
                    so.ext = "mp4";
                    addStreamUnique(b.streams, so);
                }
                JSONArray fmts = j.optJSONArray("formatStreams");
                if (fmts != null) {
                    for (int i = 0; i < fmts.length(); i++) {
                        JSONObject f = fmts.optJSONObject(i);
                        if (f == null) continue;
                        String u = f.optString("url", "");
                        if (u.isEmpty()) continue;
                        int h = parseHeight(f.optString("qualityLabel", f.optString("resolution", "")));
                        StreamOption so = new StreamOption();
                        so.label = (h > 0 ? h + "p " : "") + "MP4 (Invidious)";
                        so.url = u;
                        so.mime = "video/mp4";
                        so.height = h;
                        so.ext = "mp4";
                        addStreamUnique(b.streams, so);
                    }
                }
                JSONArray rec = j.optJSONArray("recommendedVideos");
                if (rec != null && b.related.isEmpty()) {
                    for (int i = 0; i < rec.length(); i++) {
                        VideoItem rv = parseInvidiousVideo(rec.optJSONObject(i));
                        if (rv != null) addVideoUnique(b.related, rv);
                    }
                }
                if (b.sourceUsed.isEmpty() && (!b.hlsUrl.isEmpty() || !b.streams.isEmpty())) {
                    b.sourceUsed = "Invidious API";
                }
                if (!b.hlsUrl.isEmpty() || !b.streams.isEmpty()) return;
            } catch (Exception ignored) { }
        }
    }

    private static void tryStremioYoutubeAddons(PlaybackBundle b) {
        try {
            List<StremioAddons.Addon> addons = StremioAddons.list();
            for (StremioAddons.Addon a : addons) {
                if (!a.enabled || a.baseUrl.isEmpty()) continue;
                String low = (a.id + " " + a.name + " " + a.baseUrl).toLowerCase(Locale.ROOT);
                if (!low.contains("youtub")) continue;
                String[] ids = {"yt_id:" + b.videoId, b.videoId};
                for (String id : ids) {
                    try {
                        String raw = StremioAddons.httpGet(a.baseUrl + "/stream/movie/" + Uri.encode(id) + ".json", 4500, 6500);
                        if (raw == null || !raw.trim().startsWith("{")) continue;
                        JSONArray arr = new JSONObject(raw).optJSONArray("streams");
                        if (arr == null) continue;
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject s = arr.optJSONObject(i);
                            if (s == null) continue;
                            String u = s.optString("url", "");
                            if (u.isEmpty()) continue;
                            StreamOption so = new StreamOption();
                            so.label = s.optString("title", s.optString("name", a.name));
                            so.url = u;
                            so.isHls = u.contains(".m3u8");
                            so.mime = so.isHls ? "application/x-mpegURL" : "video/mp4";
                            so.ext = "mp4";
                            addStreamUnique(b.streams, so);
                            if (b.hlsUrl.isEmpty() && so.isHls) b.hlsUrl = u;
                        }
                        if (!b.streams.isEmpty()) {
                            b.sourceUsed = a.name;
                            return;
                        }
                    } catch (Exception ignored) { }
                }
            }
        } catch (Exception ignored) { }
    }

    private static void tryYtDlpFallback(PlaybackBundle b) {
        if (App.app == null) return;
        try {
            YtDlpEngine.ResolvedMedia rm = YtDlpEngine.resolve(App.app, "https://www.youtube.com/watch?v=" + b.videoId, false);
            if (rm == null) return;
            if (b.title.isEmpty() && !rm.title.isEmpty()) b.title = rm.title;
            if (b.channelName.isEmpty() && !rm.uploader.isEmpty()) b.channelName = rm.uploader;
            if (!rm.thumbnail.isEmpty()) b.thumbnail = rm.thumbnail;
            for (YtDlpEngine.FormatItem f : rm.formats) {
                if (f.url.isEmpty()) continue;
                StreamOption so = new StreamOption();
                so.label = f.label + " · yt-dlp";
                so.url = f.url;
                so.height = f.height;
                so.ext = f.ext.isEmpty() ? "mp4" : f.ext;
                so.isHls = f.isHls;
                so.isAudioOnly = !f.hasVideo && f.hasAudio;
                so.mime = so.isHls ? "application/x-mpegURL" : (so.isAudioOnly ? "audio/mp4" : "video/mp4");
                if (!so.isAudioOnly && !f.hasAudio && !rm.directAudioUrl.isEmpty()) {
                    so.audioUrl = rm.directAudioUrl;
                }
                addStreamUnique(b.streams, so);
                if (b.hlsUrl.isEmpty() && so.isHls) b.hlsUrl = f.url;
                if (b.bestDlVideoUrl.isEmpty() && !so.isAudioOnly && !so.isHls) {
                    b.bestDlVideoUrl = f.url;
                    b.bestDlHeight = f.height;
                }
                if (b.bestDlAudioUrl.isEmpty() && so.isAudioOnly) {
                    b.bestDlAudioUrl = f.url;
                }
            }
            if (b.bestDlAudioUrl.isEmpty() && !rm.directAudioUrl.isEmpty()) {
                b.bestDlAudioUrl = rm.directAudioUrl;
            }
            if (b.bestPlayUrl.isEmpty() && !rm.directPlayUrl.isEmpty()) {
                b.bestPlayUrl = rm.directPlayUrl;
                b.bestPlayAudioUrl = rm.directAudioUrl;
                b.bestPlayMime = rm.directPlayUrl.contains(".m3u8") ? "application/x-mpegURL" : "video/mp4";
            }
            if (!b.bestPlayUrl.isEmpty() || !b.streams.isEmpty()) {
                b.sourceUsed = rm.extractor;
            }
        } catch (Throwable ignored) { }
    }

    // ---- Local History, Watch Later & Followed Channels ----

    static void recordLocalHistory(VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        addToLocalVideoList(PREF_LOCAL_HISTORY, v, 80);
    }

    static boolean isInWatchLater(String videoId) {
        for (VideoItem v : localVideoList(PREF_LOCAL_WL)) {
            if (videoId.equals(v.videoId)) return true;
        }
        return false;
    }

    static boolean toggleWatchLater(VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return false;
        List<VideoItem> list = localVideoList(PREF_LOCAL_WL);
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (v.videoId.equals(list.get(i).videoId)) {
                list.remove(i);
                removed = true;
            }
        }
        if (!removed) list.add(0, v);
        saveLocalVideoList(PREF_LOCAL_WL, list, 120);
        return !removed;
    }

    static List<VideoItem> localVideoList(String prefKey) {
        List<VideoItem> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(prefKey, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                VideoItem v = new VideoItem();
                v.videoId = o.optString("videoId", "");
                v.title = o.optString("title", "");
                v.channelName = o.optString("channelName", "");
                v.channelId = o.optString("channelId", "");
                v.channelAvatar = o.optString("channelAvatar", "");
                v.thumbnail = o.optString("thumbnail", "");
                v.durationText = o.optString("durationText", "");
                v.viewsText = o.optString("viewsText", "");
                v.publishedText = o.optString("publishedText", "");
                v.isLive = o.optBoolean("isLive", false);
                if (!v.videoId.isEmpty()) out.add(v);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static void addToLocalVideoList(String prefKey, VideoItem v, int max) {
        List<VideoItem> list = localVideoList(prefKey);
        for (int i = list.size() - 1; i >= 0; i--) {
            if (v.videoId.equals(list.get(i).videoId)) list.remove(i);
        }
        list.add(0, v);
        saveLocalVideoList(prefKey, list, max);
    }

    private static void saveLocalVideoList(String prefKey, List<VideoItem> list, int max) {
        try {
            JSONArray arr = new JSONArray();
            for (int i = 0; i < Math.min(list.size(), max); i++) {
                VideoItem v = list.get(i);
                arr.put(new JSONObject()
                    .put("videoId", v.videoId)
                    .put("title", v.title)
                    .put("channelName", v.channelName)
                    .put("channelId", v.channelId)
                    .put("channelAvatar", v.channelAvatar)
                    .put("thumbnail", v.bestThumb())
                    .put("durationText", v.durationText)
                    .put("viewsText", v.viewsText)
                    .put("publishedText", v.publishedText)
                    .put("isLive", v.isLive));
            }
            App.prefs.edit().putString(prefKey, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    static boolean isChannelSubscribedLocally(String channelId) {
        if (channelId == null || channelId.isEmpty()) return false;
        for (ChannelItem c : localSubscribedChannels()) {
            if (channelId.equals(c.channelId)) return true;
        }
        return false;
    }

    static List<ChannelItem> localSubscribedChannels() {
        List<ChannelItem> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_LOCAL_SUBS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                ChannelItem c = new ChannelItem();
                c.channelId = o.optString("channelId", "");
                c.name = o.optString("name", "");
                c.handle = o.optString("handle", "");
                c.avatarUrl = o.optString("avatarUrl", "");
                c.subscribersText = o.optString("subscribersText", "");
                c.subscribed = true;
                if (!c.channelId.isEmpty()) out.add(c);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static void saveLocalSub(ChannelItem ch, boolean add) {
        List<ChannelItem> list = localSubscribedChannels();
        for (int i = list.size() - 1; i >= 0; i--) {
            if (ch.channelId.equals(list.get(i).channelId)) list.remove(i);
        }
        if (add) {
            ch.subscribed = true;
            list.add(0, ch);
        } else {
            ch.subscribed = false;
        }
        try {
            JSONArray arr = new JSONArray();
            for (ChannelItem c : list) {
                arr.put(new JSONObject()
                    .put("channelId", c.channelId)
                    .put("name", c.name)
                    .put("handle", c.handle)
                    .put("avatarUrl", c.avatarUrl)
                    .put("subscribersText", c.subscribersText));
            }
            App.prefs.edit().putString(PREF_LOCAL_SUBS, arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    private static void mergeLocalSubscribedChannels(FeedResult out) {
        List<ChannelItem> subs = localSubscribedChannels();
        for (ChannelItem c : subs) addChannelUnique(out.channels, c);
        if (out.videos.isEmpty() && !subs.isEmpty()) {
            int pulled = 0;
            for (ChannelItem c : subs) {
                if (pulled >= 8) break;
                if (c.channelId.startsWith("UC")) {
                    for (VideoItem v : fetchChannelRss(c.channelId)) {
                        if (v.channelAvatar.isEmpty()) v.channelAvatar = c.avatarUrl;
                        addVideoUnique(out.videos, v);
                    }
                    pulled++;
                }
            }
            if (!out.videos.isEmpty() && out.sourceLabel.isEmpty()) {
                out.sourceLabel = "Canales Seguidos (RSS Vivo)";
            }
        }
    }

    // ---- InnerTube JSON Tree Walkers & Parsers ----

    private static void extractFromTree(Object node, List<VideoItem> videos, List<ChannelItem> channels) {
        if (node == null) return;
        if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) extractFromTree(arr.opt(i), videos, channels);
            return;
        }
        if (!(node instanceof JSONObject)) return;
        JSONObject obj = (JSONObject) node;

        if (obj.has("videoRenderer")) {
            VideoItem v = parseVideoRenderer(obj.optJSONObject("videoRenderer"));
            if (v != null) addVideoUnique(videos, v);
        }
        if (obj.has("gridVideoRenderer")) {
            VideoItem v = parseVideoRenderer(obj.optJSONObject("gridVideoRenderer"));
            if (v != null) addVideoUnique(videos, v);
        }
        if (obj.has("compactVideoRenderer")) {
            VideoItem v = parseVideoRenderer(obj.optJSONObject("compactVideoRenderer"));
            if (v != null) addVideoUnique(videos, v);
        }
        if (obj.has("playlistVideoRenderer")) {
            VideoItem v = parseVideoRenderer(obj.optJSONObject("playlistVideoRenderer"));
            if (v != null) addVideoUnique(videos, v);
        }
        if (obj.has("reelItemRenderer")) {
            VideoItem v = parseReelRenderer(obj.optJSONObject("reelItemRenderer"));
            if (v != null) addVideoUnique(videos, v);
        }
        if (obj.has("shortsLockupViewModel")) {
            VideoItem v = parseShortsLockup(obj.optJSONObject("shortsLockupViewModel"));
            if (v != null) addVideoUnique(videos, v);
        }
        if (obj.has("videoWithContextRenderer")) {
            VideoItem v = parseVideoRenderer(obj.optJSONObject("videoWithContextRenderer"));
            if (v != null) addVideoUnique(videos, v);
        }
        if (obj.has("channelRenderer")) {
            ChannelItem c = parseChannelRenderer(obj.optJSONObject("channelRenderer"));
            if (c != null) addChannelUnique(channels, c);
        }
        if (obj.has("gridChannelRenderer")) {
            ChannelItem c = parseChannelRenderer(obj.optJSONObject("gridChannelRenderer"));
            if (c != null) addChannelUnique(channels, c);
        }

        for (java.util.Iterator<String> it = obj.keys(); it.hasNext(); ) {
            String k = it.next();
            if ("videoRenderer".equals(k) || "gridVideoRenderer".equals(k)
                || "compactVideoRenderer".equals(k) || "playlistVideoRenderer".equals(k)
                || "reelItemRenderer".equals(k) || "shortsLockupViewModel".equals(k)
                || "videoWithContextRenderer".equals(k) || "channelRenderer".equals(k)
                || "gridChannelRenderer".equals(k)) continue;
            extractFromTree(obj.opt(k), videos, channels);
        }
    }

    private static void extractChannelsOnly(Object node, List<ChannelItem> channels) {
        if (node == null) return;
        if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) extractChannelsOnly(arr.opt(i), channels);
            return;
        }
        if (!(node instanceof JSONObject)) return;
        JSONObject obj = (JSONObject) node;
        if (obj.has("channelRenderer")) {
            ChannelItem c = parseChannelRenderer(obj.optJSONObject("channelRenderer"));
            if (c != null) addChannelUnique(channels, c);
        }
        if (obj.has("gridChannelRenderer")) {
            ChannelItem c = parseChannelRenderer(obj.optJSONObject("gridChannelRenderer"));
            if (c != null) addChannelUnique(channels, c);
        }
        if (obj.has("channelListItemRenderer")) {
            ChannelItem c = parseChannelRenderer(obj.optJSONObject("channelListItemRenderer"));
            if (c != null) addChannelUnique(channels, c);
        }
        for (java.util.Iterator<String> it = obj.keys(); it.hasNext(); ) {
            String k = it.next();
            extractChannelsOnly(obj.opt(k), channels);
        }
    }

    private static VideoItem parseVideoRenderer(JSONObject r) {
        if (r == null) return null;
        String vid = r.optString("videoId", "");
        if (vid.isEmpty()) return null;
        VideoItem v = new VideoItem();
        v.videoId = vid;
        v.title = readRunsText(r.opt("title"));
        if (v.title.isEmpty()) v.title = readRunsText(r.opt("headline"));
        v.thumbnail = pickBestThumb(r.optJSONObject("thumbnail"));
        v.durationText = readRunsText(r.opt("lengthText"));
        v.viewsText = readRunsText(r.opt("shortViewCountText"));
        if (v.viewsText.isEmpty()) v.viewsText = readRunsText(r.opt("viewCountText"));
        v.publishedText = readRunsText(r.opt("publishedTimeText"));
        v.channelName = readRunsText(r.opt("ownerText"));
        if (v.channelName.isEmpty()) v.channelName = readRunsText(r.opt("shortBylineText"));
        if (v.channelName.isEmpty()) v.channelName = readRunsText(r.opt("longBylineText"));
        v.channelId = extractBrowseIdFromRuns(r.optJSONObject("ownerText"));
        if (v.channelId.isEmpty()) v.channelId = extractBrowseIdFromRuns(r.optJSONObject("shortBylineText"));
        if (v.channelId.isEmpty()) v.channelId = extractBrowseIdFromRuns(r.optJSONObject("longBylineText"));

        JSONObject avatar = findFirstObject(r.optJSONObject("channelThumbnailSupportedRenderers"), "thumbnail");
        if (avatar == null) avatar = r.optJSONObject("channelThumbnail");
        v.channelAvatar = pickBestThumb(avatar);

        String badgesJson = String.valueOf(r.optJSONArray("badges"));
        if (badgesJson.contains("LIVE") || badgesJson.contains("EN DIRECTO") || badgesJson.contains("EN VIVO")) {
            v.isLive = true;
            if (v.durationText.isEmpty()) v.durationText = "EN VIVO";
        }
        if (v.title.isEmpty()) return null;
        return v;
    }

    private static VideoItem parseReelRenderer(JSONObject r) {
        if (r == null) return null;
        String vid = r.optString("videoId", "");
        if (vid.isEmpty()) return null;
        VideoItem v = new VideoItem();
        v.videoId = vid;
        v.isShort = true;
        v.title = readRunsText(r.opt("headline"));
        v.thumbnail = pickBestThumb(r.optJSONObject("thumbnail"));
        v.viewsText = readRunsText(r.opt("viewCountText"));
        v.durationText = "SHORT";
        return v.title.isEmpty() ? null : v;
    }

    private static VideoItem parseShortsLockup(JSONObject r) {
        if (r == null) return null;
        String vid = "";
        JSONObject cmd = findFirstObject(r, "reelWatchEndpoint");
        if (cmd != null) vid = cmd.optString("videoId", "");
        if (vid.isEmpty()) return null;
        VideoItem v = new VideoItem();
        v.videoId = vid;
        v.isShort = true;
        v.durationText = "SHORT";
        JSONObject ov = r.optJSONObject("overlayMetadata");
        if (ov != null) {
            v.title = ov.optJSONObject("primaryText") != null ? ov.optJSONObject("primaryText").optString("content", "") : "";
            v.viewsText = ov.optJSONObject("secondaryText") != null ? ov.optJSONObject("secondaryText").optString("content", "") : "";
        }
        if (v.title.isEmpty()) v.title = r.optString("accessibilityText", "");
        v.thumbnail = pickBestThumb(r.optJSONObject("thumbnail"));
        return v.title.isEmpty() ? null : v;
    }

    private static ChannelItem parseChannelRenderer(JSONObject r) {
        if (r == null) return null;
        String cid = r.optString("channelId", "");
        if (cid.isEmpty()) cid = extractBrowseId(r.optJSONObject("navigationEndpoint"));
        if (cid.isEmpty()) return null;
        ChannelItem c = new ChannelItem();
        c.channelId = cid;
        c.name = readRunsText(r.opt("title"));
        c.avatarUrl = pickBestThumb(r.optJSONObject("thumbnail"));
        c.subscribersText = readRunsText(r.opt("subscriberCountText"));
        c.videoCountText = readRunsText(r.opt("videoCountText"));
        c.description = readRunsText(r.opt("descriptionSnippet"));
        if (c.handle.isEmpty() && c.subscribersText.startsWith("@")) c.handle = c.subscribersText;
        c.subscribed = isChannelSubscribedLocally(cid);
        return c.name.isEmpty() ? null : c;
    }

    private static void parseChannelHeaderMeta(JSONObject root, ChannelItem info) {
        JSONObject c4 = findFirstObject(root, "c4TabbedHeaderRenderer");
        if (c4 != null) {
            if (info.name.isEmpty()) info.name = c4.optString("title", "");
            if (info.channelId.isEmpty()) info.channelId = c4.optString("channelId", "");
            if (info.avatarUrl.isEmpty()) info.avatarUrl = pickBestThumb(c4.optJSONObject("avatar"));
            if (info.bannerUrl.isEmpty()) info.bannerUrl = pickBestThumb(c4.optJSONObject("banner"));
            if (info.subscribersText.isEmpty()) info.subscribersText = readRunsText(c4.opt("subscriberCountText"));
            if (info.handle.isEmpty()) info.handle = readRunsText(c4.opt("channelHandleText"));
        }
        JSONObject pageHdr = findFirstObject(root, "pageHeaderViewModel");
        if (pageHdr != null) {
            if (info.name.isEmpty()) {
                JSONObject t = findFirstObject(pageHdr.optJSONObject("title"), "text");
                if (t != null) info.name = t.optString("content", "");
            }
            if (info.avatarUrl.isEmpty()) {
                JSONObject img = findFirstObject(pageHdr.optJSONObject("image"), "image");
                if (img != null) info.avatarUrl = pickBestThumb(img);
            }
        }
    }

    private static String extractContinuation(Object node) {
        JSONObject cont = findFirstObject(node, "continuationCommand");
        if (cont != null) return cont.optString("token", "");
        JSONObject ncd = findFirstObject(node, "nextContinuationData");
        if (ncd != null) return ncd.optString("continuation", "");
        return "";
    }

    // ---- Piped & Invidious DTO Mappers ----

    private static VideoItem parsePipedVideo(JSONObject o) {
        if (o == null) return null;
        String url = o.optString("url", "");
        String vid = "";
        if (url.contains("v=")) vid = url.substring(url.indexOf("v=") + 2).split("&")[0];
        else if (url.contains("/")) vid = url.substring(url.lastIndexOf('/') + 1);
        if (vid.isEmpty()) return null;
        VideoItem v = new VideoItem();
        v.videoId = vid;
        v.title = o.optString("title", "");
        v.thumbnail = o.optString("thumbnail", "");
        v.channelName = o.optString("uploaderName", "");
        String upUrl = o.optString("uploaderUrl", "");
        if (upUrl.contains("/channel/")) v.channelId = upUrl.substring(upUrl.indexOf("/channel/") + 9);
        v.channelAvatar = o.optString("uploaderAvatar", "");
        long dur = o.optLong("duration", 0);
        v.isLive = dur <= 0 && (o.optBoolean("livestream", false) || "live".equalsIgnoreCase(o.optString("uploadedDate")));
        v.durationText = v.isLive ? "EN VIVO" : formatDuration(dur);
        long views = o.optLong("views", -1);
        v.viewsText = views >= 0 ? formatCount(views) + " vistas" : "";
        v.publishedText = o.optString("uploadedDate", "");
        v.isShort = o.optBoolean("isShort", false);
        return v.title.isEmpty() ? null : v;
    }

    private static ChannelItem parsePipedChannel(JSONObject o) {
        if (o == null) return null;
        String url = o.optString("url", "");
        String cid = url.contains("/channel/") ? url.substring(url.indexOf("/channel/") + 9) : url.replaceAll("^/+", "");
        if (cid.isEmpty()) return null;
        ChannelItem c = new ChannelItem();
        c.channelId = cid;
        c.name = o.optString("name", "");
        c.avatarUrl = o.optString("thumbnail", "");
        long subs = o.optLong("subscribers", -1);
        if (subs >= 0) c.subscribersText = formatCount(subs) + " suscriptores";
        c.description = o.optString("description", "");
        c.subscribed = isChannelSubscribedLocally(cid);
        return c.name.isEmpty() ? null : c;
    }

    private static VideoItem parseInvidiousVideo(JSONObject o) {
        if (o == null) return null;
        String vid = o.optString("videoId", "");
        if (vid.isEmpty()) return null;
        VideoItem v = new VideoItem();
        v.videoId = vid;
        v.title = o.optString("title", "");
        v.channelName = o.optString("author", "");
        v.channelId = o.optString("authorId", "");
        JSONArray th = o.optJSONArray("videoThumbnails");
        if (th != null && th.length() > 0) {
            v.thumbnail = th.optJSONObject(0) != null ? th.optJSONObject(0).optString("url", "") : "";
        }
        long dur = o.optLong("lengthSeconds", 0);
        v.isLive = o.optBoolean("liveNow", false);
        v.durationText = v.isLive ? "EN VIVO" : formatDuration(dur);
        long views = o.optLong("viewCount", -1);
        v.viewsText = views >= 0 ? formatCount(views) + " vistas" : "";
        v.publishedText = o.optString("publishedText", "");
        return v.title.isEmpty() ? null : v;
    }

    private static ChannelItem parseInvidiousChannel(JSONObject o) {
        if (o == null) return null;
        String cid = o.optString("authorId", "");
        if (cid.isEmpty()) return null;
        ChannelItem c = new ChannelItem();
        c.channelId = cid;
        c.name = o.optString("author", "");
        JSONArray th = o.optJSONArray("authorThumbnails");
        if (th != null && th.length() > 0) {
            c.avatarUrl = th.optJSONObject(th.length() - 1).optString("url", "");
            if (c.avatarUrl.startsWith("//")) c.avatarUrl = "https:" + c.avatarUrl;
        }
        long sub = o.optLong("subCount", -1);
        if (sub >= 0) c.subscribersText = formatCount(sub) + " suscriptores";
        c.description = o.optString("description", "");
        c.subscribed = isChannelSubscribedLocally(cid);
        return c.name.isEmpty() ? null : c;
    }

    // ---- HTTP & InnerTube Transport ----

    private static JSONObject webContext() throws Exception {
        return webContext(defaultRegionCode());
    }

    private static JSONObject webContext(String region) throws Exception {
        return new JSONObject().put("client", new JSONObject()
            .put("clientName", "WEB")
            .put("clientVersion", "2.20241120.01.00")
            .put("hl", defaultLangCode())
            .put("gl", region == null || region.isEmpty() ? "US" : region));
    }

    private static JSONObject postInnerTube(String endpoint, JSONObject body, boolean useCookies, String ua, String clientIdHeader) throws Exception {
        String url = YT_ORIGIN + "/youtubei/v1/" + endpoint + "?prettyPrint=false";
        String cookies = useCookies ? cookiesForYouTube() : "";
        String payload = body.toString();
        String raw = httpPost(url, payload, ua, cookies, clientIdHeader);
        if (raw == null || !raw.trim().startsWith("{")) return null;
        return new JSONObject(raw);
    }

    private static String httpPost(String url, String jsonBody, String ua, String cookies, String clientTag) throws IOException {
        try {
            return execPost(url, jsonBody, ua, cookies, clientTag, Proxy.NO_PROXY);
        } catch (IOException direct) {
            if (Warp.state == Warp.State.ON && Warp.port > 0) {
                return execPost(url, jsonBody, ua, cookies, clientTag, Warp.proxyFor("youtube.com"));
            }
            throw direct;
        }
    }

    private static String execPost(String url, String jsonBody, String ua, String cookies, String clientTag, Proxy proxy) throws IOException {
        HttpURLConnection c = Warp.connect(url, proxy, 6500, 10000);
        c.setRequestMethod("POST");
        c.setDoOutput(true);
        c.setRequestProperty("User-Agent", ua != null && !ua.isEmpty() ? ua : WEB_UA);
        c.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
        c.setRequestProperty("Origin", YT_ORIGIN);
        c.setRequestProperty("Referer", YT_ORIGIN + "/");
        if ("IOS".equals(clientTag)) {
            c.setRequestProperty("X-YouTube-Client-Name", "5");
            c.setRequestProperty("X-YouTube-Client-Version", "19.29.1");
        } else if ("ANDROID".equals(clientTag)) {
            c.setRequestProperty("X-YouTube-Client-Name", "3");
            c.setRequestProperty("X-YouTube-Client-Version", "19.29.37");
        } else if ("ANDROID_VR".equals(clientTag)) {
            c.setRequestProperty("X-YouTube-Client-Name", "28");
            c.setRequestProperty("X-YouTube-Client-Version", "1.57.29");
        }
        if (cookies != null && !cookies.isEmpty()) {
            c.setRequestProperty("Cookie", cookies);
            String auth = sapisidHashHeader(cookies);
            if (!auth.isEmpty()) c.setRequestProperty("Authorization", auth);
            c.setRequestProperty("X-Goog-AuthUser", "0");
            c.setRequestProperty("X-Origin", YT_ORIGIN);
        }
        byte[] bytes = jsonBody.getBytes(StandardCharsets.UTF_8);
        try (OutputStream os = c.getOutputStream()) {
            os.write(bytes);
        }
        int code = c.getResponseCode();
        InputStream in = code >= 400 ? c.getErrorStream() : c.getInputStream();
        if (in == null) throw new IOException("HTTP " + code);
        return readAll(in);
    }

    private static String httpGet(String url, int connectMs, int readMs, String cookies) throws IOException {
        try {
            return execGet(url, connectMs, readMs, cookies, Proxy.NO_PROXY);
        } catch (IOException direct) {
            if (Warp.state == Warp.State.ON && Warp.port > 0) {
                return execGet(url, connectMs, readMs, cookies, Warp.proxyFor(Uri.parse(url).getHost()));
            }
            throw direct;
        }
    }

    private static String execGet(String url, int connectMs, int readMs, String cookies, Proxy proxy) throws IOException {
        HttpURLConnection c = Warp.connect(url, proxy, connectMs, readMs);
        c.setRequestProperty("User-Agent", WEB_UA);
        c.setRequestProperty("Accept-Language", defaultLangCode() + ",en;q=0.8");
        if (cookies != null && !cookies.isEmpty()) c.setRequestProperty("Cookie", cookies);
        int code = c.getResponseCode();
        if (code >= 400) throw new IOException("HTTP " + code);
        try (InputStream in = c.getInputStream()) {
            return readAll(in);
        }
    }

    private static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
        return out.toString(StandardCharsets.UTF_8.name());
    }

    // ---- Small JSON & Format Utilities ----

    private static JSONObject findFirstObject(Object node, String targetKey) {
        if (node == null) return null;
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) {
                JSONObject hit = findFirstObject(a.opt(i), targetKey);
                if (hit != null) return hit;
            }
            return null;
        }
        if (!(node instanceof JSONObject)) return null;
        JSONObject obj = (JSONObject) node;
        if (obj.has(targetKey) && obj.optJSONObject(targetKey) != null) return obj.optJSONObject(targetKey);
        for (java.util.Iterator<String> it = obj.keys(); it.hasNext(); ) {
            JSONObject hit = findFirstObject(obj.opt(it.next()), targetKey);
            if (hit != null) return hit;
        }
        return null;
    }

    private static String readRunsText(Object obj) {
        if (obj == null) return "";
        if (obj instanceof String) return (String) obj;
        if (!(obj instanceof JSONObject)) return "";
        JSONObject o = (JSONObject) obj;
        String simple = o.optString("simpleText", "");
        if (!simple.isEmpty()) return simple;
        String content = o.optString("content", "");
        if (!content.isEmpty()) return content;
        JSONArray runs = o.optJSONArray("runs");
        if (runs != null) {
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < runs.length(); i++) {
                JSONObject r = runs.optJSONObject(i);
                if (r != null) sb.append(r.optString("text", ""));
            }
            return sb.toString();
        }
        return "";
    }

    private static String pickBestThumb(JSONObject thumbObj) {
        if (thumbObj == null) return "";
        JSONArray arr = thumbObj.optJSONArray("thumbnails");
        if (arr == null) arr = thumbObj.optJSONArray("sources");
        if (arr == null || arr.length() == 0) return "";
        String best = "";
        int bestW = -1;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject t = arr.optJSONObject(i);
            if (t == null) continue;
            String u = t.optString("url", "");
            int w = t.optInt("width", i);
            if (!u.isEmpty() && w >= bestW) {
                bestW = w;
                best = u;
            }
        }
        if (best.startsWith("//")) best = "https:" + best;
        return best;
    }

    private static String extractBrowseIdFromRuns(JSONObject runsObj) {
        if (runsObj == null) return "";
        JSONArray runs = runsObj.optJSONArray("runs");
        if (runs != null) {
            for (int i = 0; i < runs.length(); i++) {
                JSONObject r = runs.optJSONObject(i);
                if (r == null) continue;
                String id = extractBrowseId(r.optJSONObject("navigationEndpoint"));
                if (!id.isEmpty()) return id;
            }
        }
        return extractBrowseId(runsObj.optJSONObject("navigationEndpoint"));
    }

    private static String extractBrowseId(JSONObject nav) {
        if (nav == null) return "";
        JSONObject be = nav.optJSONObject("browseEndpoint");
        return be != null ? be.optString("browseId", "") : "";
    }

    private static void addVideoUnique(List<VideoItem> list, VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        for (VideoItem ex : list) {
            if (ex.videoId.equals(v.videoId)) return;
        }
        list.add(v);
    }

    private static void addChannelUnique(List<ChannelItem> list, ChannelItem c) {
        if (c == null || c.channelId.isEmpty()) return;
        for (ChannelItem ex : list) {
            if (ex.channelId.equals(c.channelId)) return;
        }
        list.add(c);
    }

    private static void addStreamUnique(List<StreamOption> list, StreamOption so) {
        if (so == null || so.url.isEmpty()) return;
        for (StreamOption ex : list) {
            if (ex.label.equals(so.label) && ex.height == so.height && ex.isAudioOnly == so.isAudioOnly) return;
        }
        list.add(so);
    }

    private static String headersJsonForUa(String ua) {
        try {
            return new JSONObject().put("User-Agent", ua).toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private static int parseHeight(String label) {
        if (label == null) return 0;
        Matcher m = Pattern.compile("(\\d{3,4})p").matcher(label);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) { }
        }
        return 0;
    }

    private static String formatDuration(long sec) {
        if (sec <= 0) return "";
        long h = sec / 3600;
        long m = (sec % 3600) / 60;
        long s = sec % 60;
        return h > 0
            ? String.format(Locale.US, "%d:%02d:%02d", h, m, s)
            : String.format(Locale.US, "%d:%02d", m, s);
    }

    private static String formatCount(long n) {
        if (n >= 1_000_000_000L) return String.format(Locale.US, "%.1fB", n / 1_000_000_000.0);
        if (n >= 1_000_000L) return String.format(Locale.US, "%.1fM", n / 1_000_000.0);
        if (n >= 1_000L) return String.format(Locale.US, "%.1fK", n / 1_000.0);
        return String.valueOf(n);
    }

    private static String extractTag(String xml, String tag) {
        Matcher m = Pattern.compile("<" + Pattern.quote(tag) + "[^>]*>([\\s\\S]*?)</" + Pattern.quote(tag) + ">").matcher(xml);
        return m.find() ? m.group(1).trim() : "";
    }

    private static String unescapeXml(String s) {
        if (s == null) return "";
        return s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'");
    }
}
