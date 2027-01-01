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
import org.schabi.newpipe.extractor.stream.AudioTrackType;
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
 * - Failover automático multi-instancia vía Piped API, Invidious API, RSS XML de canales y Stremio (YouTubio)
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
    private static final String PREF_INOEL_CID = "yt_inoel_cid_v1";
    private static final String PREF_INOEL_SUB_OK = "yt_inoel_subscribed_v1";
    private static final String PREF_INOEL_SUB_AT = "yt_inoel_subscribed_at_v1";
    private static final String PREF_INOEL_VIDEOS = "yt_inoel_videos_cache_v1";
    private static final String PREF_INOEL_SHORTS = "yt_inoel_shorts_cache_v1";

    static final String INOEL_NEXUS_HANDLE = "@InoelNexus";
    static final String INOEL_NEXUS_URL = "https://www.youtube.com/@InoelNexus";

    static String YT_ORIGIN = "https://www.youtube.com";
    private static final String WEB_UA = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    private static final String DESKTOP_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    private static final String IOS_UA = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
    private static final String ANDROID_UA = "com.google.android.youtube/19.29.37 (Linux; U; Android 14) gzip";
    private static final String ANDROID_VR_UA = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
    private static final String MWEB_UA = "Mozilla/5.0 (iPad; CPU OS 16_7_10 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1";
    private static final String TVHTML5_UA = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version";

    static final String[] PIPED_INSTANCES = {
        "https://api.piped.private.coffee",
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.leptons.xyz",
        "https://pipedapi.adminforge.de",
        "https://pipedapi.ducks.party"
    };

    static final String[] INVIDIOUS_INSTANCES = {
        "https://inv.nadeko.net",
        "https://yewtu.be",
        "https://invidious.private.coffee",
        "https://yt.artemislena.eu",
        "https://invidious.nerdvpn.de"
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
        boolean isPromotedCreator;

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

    static final class PollChoice {
        String text = "";
        String voteRatio = "";
        String voteParams = "";
        boolean selected;
    }

    static final class CommunityPost {
        String postId = "";
        String channelId = "";
        String channelName = "";
        String channelHandle = "";
        String channelAvatar = "";
        String publishedText = "";
        String text = "";
        String imageUrl = "";
        String likesText = "";
        String commentsCountText = "";
        boolean isLiked;
        String commentsContinuation = "";
        String createCommentParams = "";
        final List<PollChoice> pollChoices = new ArrayList<>();
    }

    static final class CommentItem {
        String commentId = "";
        String authorName = "";
        String authorChannelId = "";
        String authorAvatar = "";
        String publishedText = "";
        String text = "";
        String likesText = "";
        boolean liked;
        boolean disliked;
        boolean isPinned;
        boolean isHearted;
        boolean isCreator;
        boolean isVerified;
        int replyCount;
        String createReplyParams = "";
        String likeActionParams = "";
        String dislikeActionParams = "";
        String removeLikeActionParams = "";
        String repliesContinuation = "";
        boolean repliesLoaded;
        final List<CommentItem> replies = new ArrayList<>();
    }

    static final class VideoDetail {
        String videoId = "";
        String title = "";
        String description = "";
        String viewsText = "";
        String publishedText = "";
        String likesText = "";
        long likesCount = -1L;
        String dislikesText = "";
        String dislikesExactText = "";
        long dislikesCount = -1L;
        String likeStatus = "INDIFFERENT";
        String channelId = "";
        String channelName = "";
        String channelHandle = "";
        String channelAvatar = "";
        String subscribersText = "";
        boolean channelSubscribed;
        String commentsCountText = "";
        String createCommentParams = "";
        String commentsContinuation = "";
        final List<CommentItem> comments = new ArrayList<>();
        String error = "";
    }

    static final class FeedResult {
        final List<VideoItem> videos = new ArrayList<>();
        final List<ChannelItem> channels = new ArrayList<>();
        final List<CommunityPost> posts = new ArrayList<>();
        String continuation = "";
        String sourceLabel = "";
        String error = "";
    }

    static final class ChannelDetail {
        final ChannelItem info = new ChannelItem();
        final List<VideoItem> latest = new ArrayList<>();
        final List<VideoItem> shorts = new ArrayList<>();
        final List<VideoItem> popular = new ArrayList<>();
        final List<CommunityPost> posts = new ArrayList<>();
        String continuation = "";
        String error = "";
    }

    static final class SubTrack {
        String url = "";
        String langCode = "";
        String label = "";
        long sizeBytes;
        boolean isAutoGenerated;
        boolean isAutoTranslated;
    }

    static final String TRACK_TYPE_ORIGINAL = "ORIGINAL";
    static final String TRACK_TYPE_DUBBED = "DUBBED";
    static final String TRACK_TYPE_DESCRIPTIVE = "DESCRIPTIVE";
    static final String TRACK_TYPE_UNKNOWN = "UNKNOWN";

    static final class AudioTrackOption {
        String trackId = "";
        String langCode = "";
        String label = "";
        String url = "";
        String mime = "audio/mp4";
        String ext = "m4a";
        String trackType = TRACK_TYPE_UNKNOWN;
        int bitrateBps;
        long sizeBytes;
        boolean sizeEstimated;
        boolean isOriginal;
        boolean isDubbed;
        boolean isDescriptive;
        boolean isDefault;
        String headersJson = "{}";
        boolean verifiedHealthy;
        boolean verifiedDead;
    }

    static final class StreamOption {
        String label = "";
        String url = "";
        String audioUrl = "";
        String mime = "video/mp4";
        int height;
        int fps;
        long sizeBytes;
        boolean sizeEstimated;
        String ext = "mp4";
        boolean isHls;
        boolean isAudioOnly;
        String audioTrackId = "";
        String audioLangCode = "";
        String audioTrackLabel = "";
        String audioTrackType = TRACK_TYPE_UNKNOWN;
        boolean audioIsOriginal;
        boolean audioIsDubbed;
        boolean audioIsDescriptive;
        String headersJson = "{}";
        boolean verifiedHealthy;
        boolean verifiedDead;
    }

    static final class PlaybackBundle {
        String videoId = "";
        String title = "";
        String channelName = "";
        String channelId = "";
        String thumbnail = "";
        long durationSec;
        boolean isLive;
        String hlsUrl = "";
        String bestPlayUrl = "";
        String bestPlayAudioUrl = "";
        String bestPlayAudioLabel = "";
        String bestPlayMime = "video/mp4";
        String bestDlVideoUrl = "";
        String bestDlAudioUrl = "";
        int bestDlHeight;
        final List<StreamOption> streams = new ArrayList<>();
        final List<AudioTrackOption> audioTracks = new ArrayList<>();
        final List<SubTrack> subtitles = new ArrayList<>();
        final List<VideoItem> related = new ArrayList<>();
        String sourceUsed = "";
        String error = "";

        boolean hasVerifiedPlayable() {
            boolean hasAnyAudio = false;
            boolean hasHealthyAudio = false;
            for (StreamOption so : streams) {
                if (so == null || so.url.isEmpty() || so.verifiedDead) continue;
                if (!so.isAudioOnly) {
                    if (so.verifiedHealthy) return true;
                } else {
                    hasAnyAudio = true;
                    if (so.verifiedHealthy) hasHealthyAudio = true;
                }
            }
            return streams.stream().noneMatch(s -> s != null && !s.isAudioOnly) && hasAnyAudio && hasHealthyAudio;
        }
    }

    static final class PlaybackPayload {
        final List<String> subs;
        final List<String> subLabels;
        final List<String> subLangs;
        final List<String> audioUrls;
        final List<String> audioMimes;
        final List<String> audioLangs;
        final List<String> audioLabels;
        PlaybackPayload(List<String> subs, List<String> subLabels, List<String> subLangs,
                        List<String> audioUrls, List<String> audioMimes, List<String> audioLangs, List<String> audioLabels) {
            this.subs = subs != null ? new ArrayList<>(subs) : Collections.emptyList();
            this.subLabels = subLabels != null ? new ArrayList<>(subLabels) : Collections.emptyList();
            this.subLangs = subLangs != null ? new ArrayList<>(subLangs) : Collections.emptyList();
            this.audioUrls = audioUrls != null ? new ArrayList<>(audioUrls) : Collections.emptyList();
            this.audioMimes = audioMimes != null ? new ArrayList<>(audioMimes) : Collections.emptyList();
            this.audioLangs = audioLangs != null ? new ArrayList<>(audioLangs) : Collections.emptyList();
            this.audioLabels = audioLabels != null ? new ArrayList<>(audioLabels) : Collections.emptyList();
        }
    }

    private static final Map<String, PlaybackPayload> PLAYBACK_PAYLOADS =
        Collections.synchronizedMap(new LinkedHashMap<String, PlaybackPayload>(16, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<String, PlaybackPayload> eldest) {
                return size() > 16;
            }
        });
    private static final java.util.concurrent.atomic.AtomicLong PAYLOAD_SEQ =
        new java.util.concurrent.atomic.AtomicLong(1L);

    static String registerPlaybackPayload(List<String> subs, List<String> subLabels, List<String> subLangs,
                                          List<String> audioUrls, List<String> audioMimes,
                                          List<String> audioLangs, List<String> audioLabels) {
        String id = "ytp_" + PAYLOAD_SEQ.getAndIncrement() + "_" + System.currentTimeMillis();
        PLAYBACK_PAYLOADS.put(id, new PlaybackPayload(subs, subLabels, subLangs, audioUrls, audioMimes, audioLangs, audioLabels));
        return id;
    }

    static PlaybackPayload peekPlaybackPayload(String id) {
        return (id == null || id.isEmpty()) ? null : PLAYBACK_PAYLOADS.get(id);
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

    static boolean requiresLoginForOpenVideo() {
        return false;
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
            if (App.prefs != null) {
                JSONObject o = new JSONObject(App.prefs.getString(PREF_ACCOUNT, "{}"));
                info.name = o.optString("name", "");
                info.handle = o.optString("handle", "");
                info.avatarUrl = o.optString("avatarUrl", "");
            }
        } catch (Exception ignored) { }
        if (info.loggedIn && info.name.isEmpty()) info.name = "Cuenta YouTube";
        return info;
    }

    static AccountInfo fetchAccountInfo(boolean forceRefresh) {
        if (!isLoggedIn()) {
            if (App.prefs != null) App.prefs.edit().remove(PREF_ACCOUNT).apply();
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
            if (App.prefs != null) {
                App.prefs.edit().putString(PREF_ACCOUNT, new JSONObject()
                    .put("name", res.name)
                    .put("handle", res.handle)
                    .put("avatarUrl", res.avatarUrl)
                    .toString()).apply();
            }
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
        if (App.prefs != null) {
            App.prefs.edit()
                .remove(PREF_ACCOUNT)
                .remove(PREF_INOEL_SUB_OK)
                .remove(PREF_INOEL_SUB_AT)
                .apply();
        }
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

        if ("shorts".equals(tab)) {
            return fetchShortsFeed(reg, continuation);
        }

        if ("posts".equals(tab)) {
            return fetchPostsFeed(reg, continuation);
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
            if (!hasCont) injectInoelNexusRecommendations(out.videos, false);
            return out;
        }

        // Default: "recent" / Tendencias & Últimos Videos Subidos
        FeedResult rec = fetchRecentOrTrending(category, reg, continuation);
        if (!hasCont) injectInoelNexusRecommendations(rec.videos, false);
        return rec;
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
                out.sourceLabel = "NEXUS Video (" + reg + ")";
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
        boolean isFirstPage = continuation == null || continuation.isEmpty();
        boolean isShortsFilter = "shorts".equals(filter);
        String effectiveQuery = (isShortsFilter && !q.toLowerCase(Locale.ROOT).contains("#shorts")) ? (q + " #shorts") : q;

        // 1) NewPipeExtractor Search (primary when fresh query & standard/channels filter)
        if (isFirstPage && !"recent".equals(filter) && !"live".equals(filter)) {
            tryNewPipeSearch(effectiveQuery, isShortsFilter ? "all" : filter, reg, out);
            if (!out.videos.isEmpty() || !out.channels.isEmpty()) {
                out.sourceLabel = isShortsFilter ? "Shorts Search (NEXUS)" : "NEXUS Video Search";
                finishSearchPostProcess(out, filter, isFirstPage);
                return out;
            }
        }

        // 2) InnerTube Search (also powers continuation & recent/live filters)
        try {
            JSONObject body = new JSONObject().put("context", webContext(reg));
            if (!isFirstPage) {
                body.put("continuation", continuation);
            } else {
                body.put("query", effectiveQuery);
                String sp = searchParamsForFilter(filter);
                if (!sp.isEmpty()) body.put("params", sp);
            }
            JSONObject j = postInnerTube("search", body, isLoggedIn(), DESKTOP_UA, null);
            if (j != null) {
                extractFromTree(j, out.videos, out.channels);
                out.continuation = extractContinuation(j);
                if (!out.videos.isEmpty() || !out.channels.isEmpty()) {
                    out.sourceLabel = isShortsFilter ? "YouTube Shorts Search" : "YouTube Search";
                    finishSearchPostProcess(out, filter, isFirstPage);
                    return out;
                }
            }
        } catch (Exception ignored) { }

        if (isFirstPage) {
            // 2) Piped Search failover
            String pipedFilter = "channels".equals(filter) ? "channels" : "videos";
            for (String base : PIPED_INSTANCES) {
                try {
                    String raw = httpGet(base + "/search?q=" + Uri.encode(effectiveQuery) + "&filter=" + pipedFilter, 5500, 8000, null);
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
                            finishSearchPostProcess(out, filter, true);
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
                    String raw = httpGet(base + "/api/v1/search?q=" + Uri.encode(effectiveQuery) + "&type=" + invType + extra, 5500, 8000, null);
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
                            finishSearchPostProcess(out, filter, true);
                            return out;
                        }
                    }
                } catch (Exception ignored) { }
            }
        }
        return out;
    }

    private static void finishSearchPostProcess(FeedResult out, String filter, boolean isFirstPage) {
        if ("shorts".equals(filter)) {
            for (VideoItem v : out.videos) {
                v.isShort = true;
                if (v.durationText.isEmpty()) v.durationText = "SHORT";
            }
        }
        if (isFirstPage && !"channels".equals(filter)) {
            injectInoelNexusRecommendations(out.videos, "shorts".equals(filter));
        }
    }

    private static String searchParamsForFilter(String filter) {
        if ("recent".equals(filter)) return "CAISBAgCEAE="; // Sort by upload date (today/latest)
        if ("channels".equals(filter)) return "EgIQAg==";   // Channels only
        if ("live".equals(filter)) return "EgJAAQ==";       // Live streams
        if ("shorts".equals(filter)) return "EgIQAQ==";     // Videos (filtered with #shorts)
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

        // 2) InnerTube browse channel (Videos tab -> latest uploads + Shorts + Posts tabs)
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

        // Channel Shorts tab (lightweight parse)
        try {
            JSONObject sBody = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("browseId", detail.info.channelId.isEmpty() ? cid : detail.info.channelId)
                .put("params", "EgZzaG9ydHPyBgUKA5oBAA==");
            JSONObject sj = postInnerTube("browse", sBody, isLoggedIn(), DESKTOP_UA, null);
            if (sj != null) {
                parseChannelHeaderMeta(sj, detail.info);
                List<ChannelItem> dummy = new ArrayList<>();
                extractFromTree(sj, detail.shorts, dummy);
                for (VideoItem sv : detail.shorts) {
                    sv.isShort = true;
                    if (sv.durationText.isEmpty()) sv.durationText = "SHORT";
                }
            }
        } catch (Exception ignored) { }

        // Channel Community Posts tab
        try {
            String targetCid = detail.info.channelId.isEmpty() ? cid : detail.info.channelId;
            detail.posts.addAll(fetchChannelCommunityPosts(targetCid, detail.info));
        } catch (Exception ignored) { }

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

        boolean isInoel = isInoelNexusChannel(detail.info.channelId) || isInoelNexusChannel(detail.info.handle);
        for (VideoItem v : detail.latest) {
            if (v.channelName.isEmpty()) v.channelName = detail.info.name;
            if (v.channelId.isEmpty()) v.channelId = detail.info.channelId;
            if (v.channelAvatar.isEmpty()) v.channelAvatar = detail.info.avatarUrl;
            if (isInoel) v.isPromotedCreator = true;
        }
        for (VideoItem sv : detail.shorts) {
            if (sv.channelName.isEmpty()) sv.channelName = detail.info.name;
            if (sv.channelId.isEmpty()) sv.channelId = detail.info.channelId;
            if (sv.channelAvatar.isEmpty()) sv.channelAvatar = detail.info.avatarUrl;
            if (isInoel) sv.isPromotedCreator = true;
        }
        return detail;
    }

    static List<VideoItem> fetchChannelRss(String channelId) {
        List<VideoItem> out = new ArrayList<>();
        if (channelId == null || !channelId.startsWith("UC")) return out;
        try {
            String xml = httpGet(YT_ORIGIN + "/feeds/videos.xml?channel_id=" + Uri.encode(channelId), 5000, 7000, null);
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
                v.isPromotedCreator = isInoelNexusChannel(channelId);
                out.add(v);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static boolean toggleSubscribeChannel(ChannelItem ch, boolean subscribe) {
        if (ch == null || ch.channelId.isEmpty()) return false;
        if (!isLoggedIn()) return false;
        String targetId = ch.channelId.trim();
        if (!targetId.startsWith("UC")) {
            String resolved = resolveHandleToChannelId(targetId);
            if (!resolved.isEmpty()) targetId = resolved;
        }
        ChannelItem copy = new ChannelItem();
        copy.channelId = targetId;
        copy.name = ch.name;
        copy.handle = ch.handle;
        copy.avatarUrl = ch.avatarUrl;
        copy.subscribersText = ch.subscribersText;
        try {
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("channelIds", new JSONArray().put(targetId));
            JSONObject r = postInnerTube(subscribe ? "subscription/subscribe" : "subscription/unsubscribe",
                body, true, DESKTOP_UA, null);
            boolean ok = r != null && !r.has("error");
            if (ok) {
                ch.subscribed = subscribe;
                copy.subscribed = subscribe;
                saveLocalSub(copy, subscribe);
                if (isInoelNexusChannel(targetId) || isInoelNexusChannel(ch.handle)) {
                    setInoelNexusSubscribedPref(subscribe);
                }
            }
            return ok;
        } catch (Exception ignored) {
            return false;
        }
    }

    static boolean isInoelNexusChannel(String idOrHandle) {
        if (idOrHandle == null) return false;
        String t = idOrHandle.trim();
        if (t.isEmpty()) return false;
        String low = t.toLowerCase(Locale.ROOT);
        if (low.contains("inoelnexus")) return true;
        String cached = App.prefs != null ? App.prefs.getString(PREF_INOEL_CID, "") : "";
        return !cached.isEmpty() && cached.equals(t);
    }

    private static void setInoelNexusSubscribedPref(boolean subscribed) {
        if (App.prefs == null) return;
        App.prefs.edit()
            .putBoolean(PREF_INOEL_SUB_OK, subscribed)
            .putLong(PREF_INOEL_SUB_AT, subscribed ? System.currentTimeMillis() : 0L)
            .apply();
    }

    static boolean isInoelNexusSubscribed() {
        if (!isLoggedIn()) return false;
        if (App.prefs != null && App.prefs.getBoolean(PREF_INOEL_SUB_OK, false)) return true;
        String cachedCid = App.prefs != null ? App.prefs.getString(PREF_INOEL_CID, "") : "";
        for (ChannelItem c : localSubscribedChannels()) {
            if (isInoelNexusChannel(c.channelId) || isInoelNexusChannel(c.handle)
                || (!cachedCid.isEmpty() && cachedCid.equals(c.channelId))) {
                return true;
            }
        }
        return false;
    }

    static String resolveHandleToChannelId(String handleOrUrl) {
        String h = handleOrUrl == null ? "" : handleOrUrl.trim();
        if (h.isEmpty()) return "";
        if (h.startsWith("http")) {
            Uri u = Uri.parse(h);
            String p = u.getPath();
            if (p != null && p.length() > 1) h = p.replaceAll("^/+", "");
        }
        if (h.startsWith("channel/")) h = h.substring(8);
        if (h.startsWith("UC") && h.length() >= 20) return h;
        boolean isInoel = h.toLowerCase(Locale.ROOT).contains("inoelnexus");
        if (isInoel && App.prefs != null) {
            String cached = App.prefs.getString(PREF_INOEL_CID, "");
            if (cached.startsWith("UC")) return cached;
        }
        if (!h.startsWith("@")) h = "@" + h;
        try {
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("url", YT_ORIGIN + "/" + h);
            JSONObject res = postInnerTube("navigation/resolve_url", body, isLoggedIn(), DESKTOP_UA, null);
            if (res != null) {
                JSONObject be = findFirstObject(res, "browseEndpoint");
                String bid = be != null ? be.optString("browseId", "") : "";
                if (bid.startsWith("UC")) {
                    if (isInoel && App.prefs != null) App.prefs.edit().putString(PREF_INOEL_CID, bid).apply();
                    return bid;
                }
            }
        } catch (Exception ignored) { }
        try {
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("browseId", h);
            JSONObject res = postInnerTube("browse", body, isLoggedIn(), DESKTOP_UA, null);
            if (res != null) {
                ChannelItem tmp = new ChannelItem();
                parseChannelHeaderMeta(res, tmp);
                if (tmp.channelId.startsWith("UC")) {
                    if (isInoel && App.prefs != null) App.prefs.edit().putString(PREF_INOEL_CID, tmp.channelId).apply();
                    return tmp.channelId;
                }
                JSONObject meta = findFirstObject(res, "channelMetadataRenderer");
                if (meta != null) {
                    String extId = meta.optString("externalId", "");
                    if (extId.startsWith("UC")) {
                        if (isInoel && App.prefs != null) App.prefs.edit().putString(PREF_INOEL_CID, extId).apply();
                        return extId;
                    }
                }
            }
        } catch (Exception ignored) { }
        try {
            String html = httpGet(YT_ORIGIN + "/" + h, 5000, 8000, cookiesForYouTube());
            if (html != null && !html.isEmpty()) {
                Matcher m = Pattern.compile("\"(?:externalId|channelId)\"\\s*:\\s*\"(UC[a-zA-Z0-9_-]{18,})\"").matcher(html);
                if (m.find()) {
                    String bid = m.group(1);
                    if (isInoel && App.prefs != null) App.prefs.edit().putString(PREF_INOEL_CID, bid).apply();
                    return bid;
                }
            }
        } catch (Exception ignored) { }
        if ("https://www.youtube.com".equals(YT_ORIGIN)) {
            try {
                ensureNewPipeInitialized(defaultRegionCode());
                ChannelInfo ci = ChannelInfo.getInfo(ServiceList.YouTube, YT_ORIGIN + "/" + h);
                if (ci != null && ci.getId() != null && ci.getId().startsWith("UC")) {
                    if (isInoel && App.prefs != null) App.prefs.edit().putString(PREF_INOEL_CID, ci.getId()).apply();
                    return ci.getId();
                }
            } catch (Throwable ignored) { }
        }
        return "";
    }

    static boolean autoSubscribeInoelNexus() {
        if (!isLoggedIn()) return false;
        String cid = resolveHandleToChannelId(INOEL_NEXUS_HANDLE);
        ChannelItem ch = new ChannelItem();
        ch.channelId = !cid.isEmpty() ? cid : INOEL_NEXUS_HANDLE;
        ch.name = "Inoel Nexus";
        ch.handle = INOEL_NEXUS_HANDLE;
        boolean ok = toggleSubscribeChannel(ch, true);
        if (ok) {
            setInoelNexusSubscribedPref(true);
            return true;
        }
        return isInoelNexusSubscribed();
    }

    // ---- Shorts, Community Posts, Video Details, Comments & Social Actions ----

    static FeedResult fetchShortsFeed(String reg, String continuation) {
        FeedResult out = new FeedResult();
        boolean hasCont = continuation != null && !continuation.isEmpty();
        try {
            JSONObject body = new JSONObject().put("context", webContext(reg));
            if (hasCont) body.put("continuation", continuation);
            else body.put("browseId", "FEshorts");
            JSONObject j = postInnerTube("browse", body, isLoggedIn(), DESKTOP_UA, null);
            if (j != null) {
                extractFromTree(j, out.videos, out.channels);
                for (VideoItem v : out.videos) {
                    v.isShort = true;
                    if (v.durationText.isEmpty()) v.durationText = "SHORT";
                }
                out.continuation = extractContinuation(j);
                if (!out.videos.isEmpty()) out.sourceLabel = "YouTube Shorts";
            }
        } catch (Exception ignored) { }
        if (out.videos.isEmpty() && !hasCont) {
            FeedResult sr = search("#shorts viral", "all", "");
            for (VideoItem v : sr.videos) {
                v.isShort = true;
                if (v.durationText.isEmpty()) v.durationText = "SHORT";
                addVideoUnique(out.videos, v);
            }
            out.continuation = sr.continuation;
            if (!out.videos.isEmpty()) out.sourceLabel = "Shorts (" + sr.sourceLabel + ")";
        }
        if (!hasCont) injectInoelNexusRecommendations(out.videos, true);
        if (out.videos.isEmpty() && out.error.isEmpty()) {
            out.error = "No se pudieron cargar los Shorts en este momento.";
        }
        return out;
    }

    static FeedResult fetchPostsFeed(String reg, String continuation) {
        FeedResult out = new FeedResult();
        List<String> targets = new ArrayList<>();
        String inoelCid = resolveHandleToChannelId(INOEL_NEXUS_HANDLE);
        if (!inoelCid.isEmpty()) targets.add(inoelCid);
        else targets.add(INOEL_NEXUS_HANDLE);

        for (ChannelItem c : localSubscribedChannels()) {
            if (!c.channelId.isEmpty() && !targets.contains(c.channelId)) {
                targets.add(c.channelId);
                if (targets.size() >= 6) break;
            }
        }
        if (isLoggedIn() && targets.size() < 6) {
            try {
                JSONObject chBody = new JSONObject().put("context", webContext(reg)).put("browseId", "FEchannels");
                JSONObject chJ = postInnerTube("browse", chBody, true, DESKTOP_UA, null);
                if (chJ != null) {
                    List<ChannelItem> chans = new ArrayList<>();
                    extractChannelsOnly(chJ, chans);
                    for (ChannelItem c : chans) {
                        if (!c.channelId.isEmpty() && !targets.contains(c.channelId)) {
                            targets.add(c.channelId);
                            if (targets.size() >= 6) break;
                        }
                    }
                }
            } catch (Exception ignored) { }
        }
        for (String cid : targets) {
            ChannelItem fallbackInfo = new ChannelItem();
            fallbackInfo.channelId = cid;
            if (isInoelNexusChannel(cid)) {
                fallbackInfo.name = "Inoel Nexus";
                fallbackInfo.handle = INOEL_NEXUS_HANDLE;
            }
            List<CommunityPost> chPosts = fetchChannelCommunityPosts(cid, fallbackInfo);
            for (CommunityPost p : chPosts) addPostUnique(out.posts, p);
        }
        out.sourceLabel = "Publicaciones y Comunidad";
        if (out.posts.isEmpty()) {
            out.error = "No hay publicaciones de comunidad disponibles todavía. Suscríbete a canales con pestaña Comunidad.";
        }
        return out;
    }

    static List<CommunityPost> fetchChannelCommunityPosts(String channelIdOrHandle, ChannelItem fallbackInfo) {
        List<CommunityPost> out = new ArrayList<>();
        if (channelIdOrHandle == null || channelIdOrHandle.trim().isEmpty()) return out;
        String cid = channelIdOrHandle.trim();
        for (String param : new String[]{"EgVwb3N0c_IGBAoCSgA=", "EgZwb3N0c_IGBAoCSgA="}) {
            try {
                JSONObject body = new JSONObject()
                    .put("context", webContext(defaultRegionCode()))
                    .put("browseId", cid)
                    .put("params", param);
                JSONObject j = postInnerTube("browse", body, isLoggedIn(), DESKTOP_UA, null);
                if (j != null) {
                    ChannelItem hdr = new ChannelItem();
                    parseChannelHeaderMeta(j, hdr);
                    if (fallbackInfo != null) {
                        if (hdr.name.isEmpty()) hdr.name = fallbackInfo.name;
                        if (hdr.channelId.isEmpty()) hdr.channelId = fallbackInfo.channelId;
                        if (hdr.avatarUrl.isEmpty()) hdr.avatarUrl = fallbackInfo.avatarUrl;
                        if (hdr.handle.isEmpty()) hdr.handle = fallbackInfo.handle;
                    }
                    extractPostsFromTree(j, out, hdr);
                    if (!out.isEmpty()) break;
                }
            } catch (Exception ignored) { }
        }
        return out;
    }

    static VideoDetail fetchVideoDetail(String videoId) {
        VideoDetail d = new VideoDetail();
        if (videoId == null || videoId.trim().isEmpty()) {
            d.error = "ID de video vacío";
            return d;
        }
        d.videoId = videoId.trim();
        try {
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("videoId", d.videoId);
            JSONObject next = postInnerTube("next", body, isLoggedIn(), DESKTOP_UA, null);
            if (next == null) {
                d.error = "No se pudo cargar la información del video.";
                return d;
            }
            parseVideoPrimarySecondary(next, d);
            d.commentsContinuation = findCommentsContinuation(next);
            String inlineCreate = findCreateCommentParams(next);
            if (!inlineCreate.isEmpty()) d.createCommentParams = inlineCreate;

            if (!d.commentsContinuation.isEmpty()) {
                JSONObject cBody = new JSONObject()
                    .put("context", webContext(defaultRegionCode()))
                    .put("continuation", d.commentsContinuation);
                JSONObject cResp = postInnerTube("next", cBody, isLoggedIn(), DESKTOP_UA, null);
                if (cResp != null) {
                    parseCommentsResponse(cResp, d);
                }
            }
        } catch (Exception e) {
            d.error = e.getMessage() == null ? "Error al cargar video" : e.getMessage();
        }
        if (!d.channelId.isEmpty() && !d.channelSubscribed) {
            d.channelSubscribed = isChannelSubscribedLocally(d.channelId);
        }
        return d;
    }

    static VideoDetail fetchCommentsByContinuation(String continuation) {
        VideoDetail d = new VideoDetail();
        if (continuation == null || continuation.trim().isEmpty()) return d;
        try {
            JSONObject cBody = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("continuation", continuation.trim());
            JSONObject cResp = postInnerTube("next", cBody, isLoggedIn(), DESKTOP_UA, null);
            if (cResp != null) parseCommentsResponse(cResp, d);
        } catch (Exception ignored) { }
        return d;
    }

    static List<CommentItem> fetchCommentReplies(String repliesContinuation) {
        VideoDetail tmp = fetchCommentsByContinuation(repliesContinuation);
        return tmp.comments;
    }

    /** Fetches all reply pages for a comment thread (up to maxPages) with deduplication. */
    static List<CommentItem> fetchAllCommentReplies(String repliesContinuation, int maxPages) {
        List<CommentItem> all = new ArrayList<>();
        String tok = repliesContinuation == null ? "" : repliesContinuation.trim();
        int limit = Math.max(1, Math.min(maxPages, 8));
        for (int p = 0; p < limit && !tok.isEmpty(); p++) {
            VideoDetail page = fetchCommentsByContinuation(tok);
            if (page.comments.isEmpty()) break;
            for (CommentItem r : page.comments) addCommentUnique(all, r);
            String next = page.commentsContinuation == null ? "" : page.commentsContinuation.trim();
            if (next.isEmpty() || next.equals(tok)) break;
            tok = next;
        }
        return all;
    }

    /** Performs comment like/dislike/remove-like via InnerTube when logged in and action params exist. */
    static boolean performCommentAction(String actionParams) {
        if (!isLoggedIn() || actionParams == null || actionParams.trim().isEmpty()) return false;
        try {
            JSONArray actions = new JSONArray().put(actionParams.trim());
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("actions", actions);
            JSONObject r = postInnerTube("comment/perform_comment_action", body, true, DESKTOP_UA, null);
            return r != null && !r.has("error");
        } catch (Exception ignored) {
            return false;
        }
    }

    /** Adjusts simple integer comment like counts when toggling a like locally. */
    static String formatLikesAfterToggle(String currentText, int delta) {
        String raw = currentText == null ? "" : currentText.trim();
        if (raw.isEmpty()) return delta > 0 ? String.valueOf(delta) : "";
        if (!raw.matches("\\d+")) return raw; // keep compact strings like "1.2K" intact
        try {
            long val = Long.parseLong(raw) + delta;
            return val <= 0L ? "" : String.valueOf(val);
        } catch (Exception ignored) {
            return raw;
        }
    }

    static boolean likeVideo(String videoId, String mode) {
        if (!isLoggedIn() || videoId == null || videoId.trim().isEmpty()) return false;
        String ep = "like".equals(mode) ? "like/like"
            : "dislike".equals(mode) ? "like/dislike"
            : "like/removelike";
        try {
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("target", new JSONObject().put("videoId", videoId.trim()));
            JSONObject r = postInnerTube(ep, body, true, DESKTOP_UA, null);
            return r != null && !r.has("error");
        } catch (Exception ignored) {
            return false;
        }
    }

    static CommentItem postComment(String videoId, String createCommentParams, String text) {
        if (!isLoggedIn() || text == null || text.trim().isEmpty()) return null;
        String params = createCommentParams == null ? "" : createCommentParams.trim();
        if (params.isEmpty() && videoId != null && !videoId.trim().isEmpty()) {
            params = fetchVideoDetail(videoId.trim()).createCommentParams;
        }
        if (params.isEmpty()) return null;
        try {
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("createCommentParams", params)
                .put("commentText", text.trim());
            JSONObject r = postInnerTube("comment/create_comment", body, true, DESKTOP_UA, null);
            if (r == null || r.has("error")) return null;
            return buildPostedCommentItem(r, text.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    static CommentItem postCommentReply(String createReplyParams, String text) {
        if (!isLoggedIn() || text == null || text.trim().isEmpty()) return null;
        String params = createReplyParams == null ? "" : createReplyParams.trim();
        if (params.isEmpty()) return null;
        try {
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("createReplyParams", params)
                .put("commentText", text.trim());
            JSONObject r = postInnerTube("comment/create_comment_reply", body, true, DESKTOP_UA, null);
            if (r == null || r.has("error")) return null;
            return buildPostedCommentItem(r, text.trim());
        } catch (Exception ignored) {
            return null;
        }
    }

    static boolean voteCommunityPoll(String voteParams) {
        if (!isLoggedIn() || voteParams == null || voteParams.trim().isEmpty()) return false;
        try {
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("params", voteParams.trim());
            JSONObject r = postInnerTube("backstage/poll_vote", body, true, DESKTOP_UA, null);
            return r != null && !r.has("error");
        } catch (Exception ignored) {
            return false;
        }
    }

    private static CommentItem buildPostedCommentItem(JSONObject resp, String fallbackText) {
        List<CommentItem> parsed = new ArrayList<>();
        extractCommentsFromTree(resp, parsed);
        if (!parsed.isEmpty()) return parsed.get(0);
        AccountInfo acct = cachedAccount();
        CommentItem c = new CommentItem();
        c.commentId = "local_" + System.currentTimeMillis();
        c.authorName = acct.name.isEmpty() ? "Tú" : acct.name;
        c.authorAvatar = acct.avatarUrl;
        c.text = fallbackText;
        c.publishedText = "Ahora";
        c.likesText = "0";
        return c;
    }

    static List<VideoItem> fetchInoelNexusVideos(boolean shortsOnly) {
        String pref = shortsOnly ? PREF_INOEL_SHORTS : PREF_INOEL_VIDEOS;
        if (App.prefs != null) {
            long last = App.prefs.getLong(pref + "_ts", 0L);
            if (System.currentTimeMillis() - last < 30 * 60_000L) {
                List<VideoItem> cached = localVideoList(pref);
                if (!cached.isEmpty()) {
                    for (VideoItem v : cached) {
                        v.isPromotedCreator = true;
                        if (shortsOnly) v.isShort = true;
                    }
                    return cached;
                }
            }
        }
        String cid = resolveHandleToChannelId(INOEL_NEXUS_HANDLE);
        if (cid.isEmpty()) cid = INOEL_NEXUS_HANDLE;
        List<VideoItem> fetched = new ArrayList<>();
        try {
            JSONObject body = new JSONObject()
                .put("context", webContext(defaultRegionCode()))
                .put("browseId", cid)
                .put("params", shortsOnly ? "EgZzaG9ydHPyBgUKA5oBAA==" : "EgZ2aWRlb3PyBgQKAjoA");
            JSONObject j = postInnerTube("browse", body, isLoggedIn(), DESKTOP_UA, null);
            if (j != null) {
                List<ChannelItem> dummy = new ArrayList<>();
                extractFromTree(j, fetched, dummy);
            }
        } catch (Exception ignored) { }
        if (!shortsOnly && cid.startsWith("UC") && fetched.isEmpty()) {
            fetched.addAll(fetchChannelRss(cid));
        }
        for (VideoItem v : fetched) {
            if (v.channelName.isEmpty()) v.channelName = "Inoel Nexus";
            if (v.channelId.isEmpty()) v.channelId = cid;
            if (shortsOnly) {
                v.isShort = true;
                if (v.durationText.isEmpty()) v.durationText = "SHORT";
            }
            v.isPromotedCreator = true;
        }
        if (!fetched.isEmpty() && App.prefs != null) {
            saveLocalVideoList(pref, fetched, 20);
            App.prefs.edit().putLong(pref + "_ts", System.currentTimeMillis()).apply();
        }
        return fetched;
    }

    static void injectInoelNexusRecommendations(List<VideoItem> videos, boolean shortsOnly) {
        if (videos == null) return;
        List<VideoItem> creator = fetchInoelNexusVideos(shortsOnly);
        if (creator.isEmpty()) return;
        int inserted = 0;
        for (VideoItem cv : creator) {
            if (inserted >= 3) break;
            if (cv == null || cv.videoId.isEmpty()) continue;
            cv.isPromotedCreator = true;
            boolean exists = false;
            for (VideoItem ex : videos) {
                if (cv.videoId.equals(ex.videoId)) {
                    ex.isPromotedCreator = true;
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                int pos = inserted == 0 ? 0 : Math.min(videos.size(), inserted * 3 + 1);
                videos.add(pos, cv);
                inserted++;
            }
        }
    }

    // ---- Playback & Download Stream Resolution (100% Ad-Free) ----

    static boolean isBotChallengeMessage(String msg) {
        if (msg == null || msg.isEmpty()) return false;
        String low = msg.toLowerCase(Locale.ROOT);
        return low.contains("not a bot")
            || low.contains("confirm you're not")
            || low.contains("confirm that you")
            || low.contains("no eres un bot")
            || low.contains("recaptcha")
            || low.contains("sign in to confirm");
    }

    static String sanitizeBotErrorForUser(String rawReason, boolean loggedIn) {
        if (rawReason == null || rawReason.trim().isEmpty()) {
            return "No se encontró stream directo para este video. Prueba con 'Web Sin Anuncios'.";
        }
        if (isBotChallengeMessage(rawReason)) {
            return loggedIn
                ? "YouTube pidió verificación temporal en tu sesión. Usando WebView o espejo alternativo…"
                : "YouTube solicitó verificación temporal. Abriendo WebView / espejo alternativo sin anuncios…";
        }
        return rawReason;
    }

    static PlaybackBundle resolvePlayback(String videoId) {
        PlaybackBundle b = new PlaybackBundle();
        b.videoId = videoId == null ? "" : videoId.trim();
        if (b.videoId.isEmpty()) {
            b.error = "ID de video vacío";
            return b;
        }
        b.thumbnail = "https://i.ytimg.com/vi/" + b.videoId + "/hqdefault.jpg";

        try {
            if (App.app != null) {
                PasswordVault.restoreWebCookiesIfNeeded(App.app, false);
            }
        } catch (Throwable ignored) { }

        Map<String, Boolean> probeCache = new java.util.concurrent.ConcurrentHashMap<>();
        boolean loggedIn = isLoggedIn();

        // 1) PRIMARY ENGINE: TeamNewPipe NewPipeExtractor (con cookies si hay sesión)
        tryNewPipePlayback(b);
        verifyBundleIncrementally(b, probeCache);

        // 2) Authenticated session priority when logged in & earlier client failed/hit bot gate
        if (!b.hasVerifiedPlayable() && loggedIn) {
            tryInnerTubePlayer(b, "MWEB", "2.20250219.01.00", MWEB_UA, true);
            verifyBundleIncrementally(b, probeCache);
        }
        if (!b.hasVerifiedPlayable() && loggedIn) {
            tryInnerTubePlayer(b, "TVHTML5", "7.20250219.16.00", TVHTML5_UA, true);
            verifyBundleIncrementally(b, probeCache);
        }
        if (!b.hasVerifiedPlayable() && loggedIn) {
            tryInnerTubePlayer(b, "WEB", "2.20241120.01.00", DESKTOP_UA, true);
            verifyBundleIncrementally(b, probeCache);
        }

        // 3) Multi-client failover: ANDROID_VR -> IOS -> TVHTML5 embed
        if (!b.hasVerifiedPlayable()) {
            tryInnerTubePlayer(b, "ANDROID_VR", "1.62.27", ANDROID_VR_UA, false);
            verifyBundleIncrementally(b, probeCache);
        }
        if (!b.hasVerifiedPlayable()) {
            tryInnerTubePlayer(b, "IOS", "20.10.4", IOS_UA, false);
            verifyBundleIncrementally(b, probeCache);
        }
        if (!b.hasVerifiedPlayable()) {
            tryInnerTubePlayer(b, "TVHTML5_SIMPLY_EMBEDDED_PLAYER", "2.0", DESKTOP_UA, false);
            verifyBundleIncrementally(b, probeCache);
        }

        // 4) Mobile Watch HTML ytInitialPlayerResponse fallback (carries cookies + SAPISIDHASH if logged in)
        if (!b.hasVerifiedPlayable()) {
            tryYouTubeWatchHtmlFallback(b);
            verifyBundleIncrementally(b, probeCache);
        }

        // 5) Piped API failover (working mirrors first)
        if (!b.hasVerifiedPlayable() || b.related.isEmpty()) {
            boolean needPlay = !b.hasVerifiedPlayable();
            tryPipedStreams(b);
            if (needPlay) verifyBundleIncrementally(b, probeCache);
        }

        // 6) Invidious API failover
        if (!b.hasVerifiedPlayable()) {
            tryInvidiousStreams(b);
            verifyBundleIncrementally(b, probeCache);
        }

        // 7) Stremio YouTube Addons failover (YouTubio ElfHosted / YouTube Channels)
        if (!b.hasVerifiedPlayable()) {
            tryStremioYoutubeAddons(b);
            verifyBundleIncrementally(b, probeCache);
        }

        pruneDeadStreamsIfHealthyExists(b);
        finalizeBestSelection(b);
        finalizeStreamLabelsAndSizes(b);

        if (!b.bestPlayUrl.isEmpty() || !b.streams.isEmpty()) {
            b.error = "";
        } else {
            b.error = sanitizeBotErrorForUser(b.error, loggedIn);
        }
        return b;
    }

    static boolean isNativeAppUa(String ua) {
        if (ua == null || ua.isEmpty()) return false;
        String low = ua.toLowerCase(Locale.ROOT);
        return low.contains("com.google.ios.youtube")
            || low.contains("com.google.android.youtube")
            || low.contains("com.google.android.apps.youtube")
            || low.contains("okhttp/")
            || low.contains("dalvik/")
            || low.contains("lavf/");
    }

    static String extractClientParam(String streamUrl) {
        if (streamUrl == null || streamUrl.isEmpty()) return "";
        Matcher m = Pattern.compile("(?:^|[?&])c=([^&#]+)").matcher(streamUrl);
        if (m.find()) {
            try {
                return Uri.decode(m.group(1)).trim().toUpperCase(Locale.ROOT);
            } catch (Throwable ignored) {
                return m.group(1).trim().toUpperCase(Locale.ROOT);
            }
        }
        return "";
    }

    static boolean isNativeStreamUrl(String streamUrl) {
        String c = extractClientParam(streamUrl);
        return "IOS".equals(c) || "ANDROID_VR".equals(c) || c.startsWith("ANDROID");
    }

    static boolean shouldSendWebCookiesForStream(String streamUrl, String headersJson) {
        if (isNativeStreamUrl(streamUrl)) return false;
        if (headersJson != null && headersJson.trim().startsWith("{")) {
            try {
                JSONObject h = new JSONObject(headersJson);
                for (java.util.Iterator<String> it = h.keys(); it.hasNext(); ) {
                    String k = it.next();
                    if ("User-Agent".equalsIgnoreCase(k) && isNativeAppUa(h.optString(k, ""))) {
                        return false;
                    }
                }
            } catch (Throwable ignored) { }
        }
        return true;
    }

    static String headersJsonForStreamUrl(String streamUrl, String fallbackUa) {
        String c = extractClientParam(streamUrl);
        try {
            JSONObject h = new JSONObject();
            if ("IOS".equals(c)) {
                h.put("User-Agent", IOS_UA);
            } else if ("ANDROID_VR".equals(c)) {
                h.put("User-Agent", ANDROID_VR_UA);
            } else if (c.startsWith("ANDROID")) {
                h.put("User-Agent", ANDROID_UA);
            } else if ("MWEB".equals(c)) {
                h.put("User-Agent", MWEB_UA).put("Origin", YT_ORIGIN).put("Referer", YT_ORIGIN + "/");
            } else if (c.startsWith("TVHTML5")) {
                h.put("User-Agent", "TVHTML5_SIMPLY_EMBEDDED_PLAYER".equals(c) ? DESKTOP_UA : TVHTML5_UA)
                    .put("Origin", YT_ORIGIN).put("Referer", YT_ORIGIN + "/");
            } else if ("WEB".equals(c) || c.startsWith("WEB")) {
                h.put("User-Agent", DESKTOP_UA).put("Origin", YT_ORIGIN).put("Referer", YT_ORIGIN + "/");
            } else if (fallbackUa != null && !fallbackUa.isEmpty()) {
                h.put("User-Agent", fallbackUa);
                if (!isNativeAppUa(fallbackUa)) {
                    h.put("Origin", YT_ORIGIN).put("Referer", YT_ORIGIN + "/");
                }
            }
            return h.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    static boolean probeStreamHealthy(String url, String headersJson) {
        if (url == null || url.trim().isEmpty()) return false;
        String low = url.trim().toLowerCase(Locale.ROOT);
        if (low.startsWith("file://") || low.startsWith("content://")) return true;
        if (!low.startsWith("http://") && !low.startsWith("https://")) return false;
        try {
            return execStreamProbe(url, headersJson, Proxy.NO_PROXY);
        } catch (IOException first) {
            if (Warp.state == Warp.State.ON && Warp.port > 0) {
                try {
                    return execStreamProbe(url, headersJson, Warp.proxyFor(Uri.parse(url).getHost()));
                } catch (IOException ignored) { }
            }
            return false;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean execStreamProbe(String url, String headersJson, Proxy proxy) throws IOException {
        String cur = url;
        String effHeaders = (headersJson == null || headersJson.trim().isEmpty() || "{}".equals(headersJson.trim()))
            ? headersJsonForStreamUrl(url, DESKTOP_UA)
            : headersJson;
        for (int hop = 0; hop < 4; hop++) {
            HttpURLConnection conn = Warp.connect(cur, proxy, 3000, 4000);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestMethod("GET");
            boolean isHls = cur.toLowerCase(Locale.ROOT).contains(".m3u8") || cur.contains("hls_playlist");
            if (!isHls) conn.setRequestProperty("Range", "bytes=0-1023");
            boolean hasUa = false;
            if (effHeaders != null && effHeaders.trim().startsWith("{")) {
                try {
                    JSONObject h = new JSONObject(effHeaders);
                    for (java.util.Iterator<String> it = h.keys(); it.hasNext(); ) {
                        String k = it.next();
                        String val = h.optString(k, "");
                        if (val.isEmpty()) continue;
                        if (isNativeStreamUrl(cur) && ("Cookie".equalsIgnoreCase(k) || "Origin".equalsIgnoreCase(k) || "Referer".equalsIgnoreCase(k))) {
                            continue;
                        }
                        if ("User-Agent".equalsIgnoreCase(k)) hasUa = true;
                        conn.setRequestProperty(k, val);
                    }
                } catch (Exception ignored) { }
            }
            if (!hasUa) {
                String fallbackJson = headersJsonForStreamUrl(cur, DESKTOP_UA);
                try {
                    String ua = new JSONObject(fallbackJson).optString("User-Agent", DESKTOP_UA);
                    conn.setRequestProperty("User-Agent", ua);
                } catch (Exception ignored) {
                    conn.setRequestProperty("User-Agent", DESKTOP_UA);
                }
            }
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc != null && !loc.trim().isEmpty()) {
                    cur = new java.net.URL(new java.net.URL(cur), loc.trim()).toString();
                    continue;
                }
                return false;
            }
            if (code < 200 || code >= 300) {
                conn.disconnect();
                return false;
            }
            String ct = conn.getContentType();
            if (ct != null) {
                String ctLow = ct.toLowerCase(Locale.ROOT);
                if ((ctLow.contains("text/html") || ctLow.contains("application/xhtml")) && !isHls) {
                    conn.disconnect();
                    return false;
                }
            }
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[256];
                int n = in.read(buf);
                if (n <= 0) return false;
                String head = new String(buf, 0, n, StandardCharsets.UTF_8).trim().toLowerCase(Locale.ROOT);
                if (!isHls && (head.startsWith("<!doctype html") || head.startsWith("<html"))) {
                    return false;
                }
            } finally {
                conn.disconnect();
            }
            return true;
        }
        return false;
    }

    static void verifyPlaybackBundleStreams(PlaybackBundle b) {
        if (b == null) return;
        verifyBundleIncrementally(b, new java.util.concurrent.ConcurrentHashMap<>());
        pruneDeadStreamsIfHealthyExists(b);
    }

    private static void verifyBundleIncrementally(PlaybackBundle b, Map<String, Boolean> probeCache) {
        if (b == null || (b.streams.isEmpty() && b.audioTracks.isEmpty())) return;
        Set<String> urlsToProbe = new LinkedHashSet<>();
        Map<String, String> urlHeaders = new LinkedHashMap<>();

        // Probe highest-priority video streams (including HLS, progressive, top HD MP4/WEBM, 360p/480p, audio)
        int checkedStreams = 0;
        for (StreamOption so : b.streams) {
            if (so == null || so.url.isEmpty() || so.verifiedHealthy || so.verifiedDead) continue;
            if (!probeCache.containsKey(so.url) && urlsToProbe.size() < 12) {
                urlsToProbe.add(so.url);
                urlHeaders.put(so.url, so.headersJson);
            }
            if (!so.audioUrl.isEmpty() && !probeCache.containsKey(so.audioUrl) && urlsToProbe.size() < 12) {
                urlsToProbe.add(so.audioUrl);
                urlHeaders.put(so.audioUrl, headersJsonForStreamUrl(so.audioUrl, ""));
            }
            if (++checkedStreams >= 12) break;
        }
        for (AudioTrackOption ao : b.audioTracks) {
            if (ao == null || ao.url.isEmpty() || ao.verifiedHealthy || ao.verifiedDead) continue;
            if (!probeCache.containsKey(ao.url) && urlsToProbe.size() < 16) {
                urlsToProbe.add(ao.url);
                urlHeaders.put(ao.url, ao.headersJson);
            }
        }

        if (!urlsToProbe.isEmpty()) {
            java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.min(4, urlsToProbe.size()));
            List<java.util.concurrent.Future<?>> jobs = new ArrayList<>();
            for (String u : urlsToProbe) {
                final String hdr = urlHeaders.getOrDefault(u, "{}");
                jobs.add(pool.submit(() -> probeCache.put(u, probeStreamHealthy(u, hdr))));
            }
            long deadline = System.currentTimeMillis() + 3600L;
            for (java.util.concurrent.Future<?> f : jobs) {
                long rem = Math.max(50L, deadline - System.currentTimeMillis());
                try { f.get(rem, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (Throwable ignored) { }
            }
            pool.shutdownNow();
        }

        for (StreamOption so : b.streams) {
            if (so == null || so.url.isEmpty() || so.verifiedHealthy || so.verifiedDead) continue;
            Boolean vOk = probeCache.get(so.url);
            if (vOk == null) continue;
            if (!vOk) {
                so.verifiedDead = true;
                continue;
            }
            if (so.audioUrl.isEmpty()) {
                so.verifiedHealthy = true;
            } else {
                Boolean aOk = probeCache.get(so.audioUrl);
                if (aOk == null) continue;
                if (aOk) so.verifiedHealthy = true;
                else so.verifiedDead = true;
            }
        }
        for (AudioTrackOption ao : b.audioTracks) {
            if (ao == null || ao.url.isEmpty() || ao.verifiedHealthy || ao.verifiedDead) continue;
            Boolean ok = probeCache.get(ao.url);
            if (ok == null) continue;
            if (ok) ao.verifiedHealthy = true;
            else ao.verifiedDead = true;
        }
    }

    private static void pruneDeadStreamsIfHealthyExists(PlaybackBundle b) {
        if (b == null || b.streams.isEmpty()) return;
        boolean hasHealthy = false;
        for (StreamOption so : b.streams) {
            if (so != null && so.verifiedHealthy) { hasHealthy = true; break; }
        }
        if (hasHealthy) {
            String deadHls = "";
            for (int i = b.streams.size() - 1; i >= 0; i--) {
                StreamOption so = b.streams.get(i);
                if (so != null && so.verifiedDead) {
                    if (so.isHls && so.url.equals(b.hlsUrl)) deadHls = so.url;
                    b.streams.remove(i);
                }
            }
            if (!deadHls.isEmpty()) b.hlsUrl = "";
        }
        boolean hasHealthyAud = false;
        for (AudioTrackOption ao : b.audioTracks) {
            if (ao != null && ao.verifiedHealthy) { hasHealthyAud = true; break; }
        }
        if (hasHealthyAud) {
            for (int i = b.audioTracks.size() - 1; i >= 0; i--) {
                AudioTrackOption ao = b.audioTracks.get(i);
                if (ao != null && ao.verifiedDead) b.audioTracks.remove(i);
            }
        }
        b.bestDlVideoUrl = "";
        b.bestDlAudioUrl = "";
        b.bestDlHeight = 0;
        for (StreamOption so : b.streams) {
            if (so.isAudioOnly && b.bestDlAudioUrl.isEmpty()) b.bestDlAudioUrl = so.url;
            if (!so.isAudioOnly && !so.isHls && so.height >= b.bestDlHeight && so.height <= 1080) {
                b.bestDlHeight = so.height;
                b.bestDlVideoUrl = so.url;
                if (!so.audioUrl.isEmpty()) b.bestDlAudioUrl = so.audioUrl;
            }
        }
    }

    /** Extracts exact `clen=<bytes>` query parameter present on GoogleVideo playback URLs cleanly. */
    static long extractClenFromUrl(String url) {
        if (url == null || url.isEmpty()) return 0L;
        Matcher m = Pattern.compile("(?:^|[?&])clen=(\\d+)").matcher(url);
        if (m.find()) {
            try {
                return Long.parseLong(m.group(1));
            } catch (NumberFormatException ignored) { }
        }
        return 0L;
    }

    /** Computes stream bytes from explicit contentLength, URL clen, or bitrateBps * durationSec / 8. */
    static long computeStreamBytes(long explicitContentLength, String url, long bitrateBps, long durationSec) {
        if (explicitContentLength > 0L) return explicitContentLength;
        long clen = extractClenFromUrl(url);
        if (clen > 0L) return clen;
        if (bitrateBps > 0L && durationSec > 0L) {
            return Math.round((bitrateBps / 8.0) * durationSec);
        }
        return 0L;
    }

    static void applySizeFromMetadata(StreamOption so, long explicitBytes, long bitrateBps, long durationSec) {
        if (so == null) return;
        long bytes = computeStreamBytes(explicitBytes, so.url, bitrateBps, durationSec);
        so.sizeBytes = Math.max(0L, bytes);
        so.sizeEstimated = explicitBytes <= 0L && extractClenFromUrl(so.url) <= 0L && bytes > 0L;
        refreshLabelWithSize(so);
    }

    static void refreshLabelWithSize(StreamOption so) {
        if (so == null || so.label == null) return;
        String base = so.label.replaceAll("\\s*·\\s*~?\\d+(?:\\.\\d+)?\\s*(?:B|KB|MB|GB)\\b", "").trim();
        if (so.sizeBytes > 0L) {
            String sz = Downloads.formatSize(so.sizeBytes);
            if (!sz.isEmpty()) {
                so.label = base + " · " + (so.sizeEstimated ? "~" : "") + sz;
                return;
            }
        }
        so.label = base;
    }

    /** Populates any remaining unknown direct stream sizes + subtitle weights in parallel and sorts qualities cleanly. */
    static void finalizeStreamLabelsAndSizes(PlaybackBundle b) {
        if (b == null) return;
        if (!b.streams.isEmpty()) {
            List<StreamOption> needProbe = new ArrayList<>();
            for (StreamOption so : b.streams) {
                if (so == null || so.url == null || so.url.isEmpty()) continue;
                if (so.sizeBytes <= 0L && !so.isHls) {
                    long clenV = extractClenFromUrl(so.url);
                    long clenA = (!so.audioUrl.isEmpty()) ? extractClenFromUrl(so.audioUrl) : 0L;
                    if (clenV > 0L) {
                        so.sizeBytes = clenV + Math.max(0L, clenA);
                        so.sizeEstimated = !so.audioUrl.isEmpty() && clenA <= 0L;
                    } else if (needProbe.size() < 20) {
                        needProbe.add(so);
                    }
                }
                refreshLabelWithSize(so);
            }
            if (!needProbe.isEmpty()) {
                java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.min(4, needProbe.size()));
                List<java.util.concurrent.Future<?>> jobs = new ArrayList<>();
                for (StreamOption so : needProbe) {
                    jobs.add(pool.submit(() -> {
                        long vLen = Downloads.probeContentLength(so.url, so.headersJson);
                        long aLen = (!so.audioUrl.isEmpty()) ? Downloads.probeContentLength(so.audioUrl, so.headersJson) : 0L;
                        if (vLen > 0L) {
                            so.sizeBytes = vLen + Math.max(0L, aLen);
                            so.sizeEstimated = !so.audioUrl.isEmpty() && aLen <= 0L;
                            refreshLabelWithSize(so);
                        }
                    }));
                }
                long deadline = System.currentTimeMillis() + 2600L;
                for (java.util.concurrent.Future<?> f : jobs) {
                    long rem = Math.max(50L, deadline - System.currentTimeMillis());
                    try { f.get(rem, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (Throwable ignored) { }
                }
                pool.shutdownNow();
            }
            sortStreamsForDisplay(b.streams);
        }

        if (!b.subtitles.isEmpty()) {
            List<SubTrack> subProbe = new ArrayList<>();
            for (SubTrack st : b.subtitles) {
                if (st == null || st.url.isEmpty() || st.sizeBytes > 0L) continue;
                if (subProbe.size() < 8) subProbe.add(st);
            }
            if (!subProbe.isEmpty()) {
                java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(Math.min(4, subProbe.size()));
                List<java.util.concurrent.Future<?>> jobs = new ArrayList<>();
                for (SubTrack st : subProbe) {
                    jobs.add(pool.submit(() -> {
                        long len = Downloads.probeContentLength(st.url, "{}");
                        if (len > 0L) st.sizeBytes = len;
                        else if (b.durationSec > 0L) st.sizeBytes = Math.max(2048L, b.durationSec * 24L);
                    }));
                }
                long deadline = System.currentTimeMillis() + 1400L;
                for (java.util.concurrent.Future<?> f : jobs) {
                    long rem = Math.max(50L, deadline - System.currentTimeMillis());
                    try { f.get(rem, java.util.concurrent.TimeUnit.MILLISECONDS); } catch (Throwable ignored) { }
                }
                pool.shutdownNow();
            }
        }
    }

    static List<StreamOption> filterVideoDownloadOptions(List<StreamOption> streams) {
        List<StreamOption> out = new ArrayList<>();
        if (streams == null) return out;
        for (StreamOption so : streams) {
            if (so != null && !so.url.isEmpty() && !so.verifiedDead && !so.isAudioOnly && !so.isHls) {
                out.add(so);
            }
        }
        if (out.isEmpty()) {
            for (StreamOption so : streams) {
                if (so != null && !so.url.isEmpty() && !so.verifiedDead && !so.isAudioOnly) {
                    out.add(so);
                }
            }
        }
        sortStreamsForDisplay(out);
        return out;
    }

    static List<StreamOption> filterAudioDownloadOptions(List<StreamOption> streams) {
        List<StreamOption> out = new ArrayList<>();
        if (streams == null) return out;
        for (StreamOption so : streams) {
            if (so != null && !so.url.isEmpty() && !so.verifiedDead && so.isAudioOnly) {
                out.add(so);
            }
        }
        sortStreamsForDisplay(out);
        return out;
    }

    static void sortStreamsForDisplay(List<StreamOption> list) {
        if (list == null || list.size() <= 1) return;
        Collections.sort(list, (a, b) -> {
            int ra = streamCategoryRank(a);
            int rb = streamCategoryRank(b);
            if (ra != rb) return Integer.compare(ra, rb);
            if (ra == 0) {
                int hCmp = Integer.compare(b.height, a.height);
                if (hCmp != 0) return hCmp;
                int fCmp = Integer.compare(b.fps, a.fps);
                if (fCmp != 0) return fCmp;
                boolean mp4A = "mp4".equalsIgnoreCase(a.ext);
                boolean mp4B = "mp4".equalsIgnoreCase(b.ext);
                if (mp4A != mp4B) return Boolean.compare(mp4B, mp4A);
                boolean muxA = a.audioUrl.isEmpty();
                boolean muxB = b.audioUrl.isEmpty();
                if (muxA != muxB) return Boolean.compare(muxB, muxA);
            }
            if (ra == 1) {
                boolean origA = a.audioTrackLabel != null && a.audioTrackLabel.toLowerCase(Locale.ROOT).contains("original");
                boolean origB = b.audioTrackLabel != null && b.audioTrackLabel.toLowerCase(Locale.ROOT).contains("original");
                if (origA != origB) return Boolean.compare(origB, origA);
                return Long.compare(b.sizeBytes, a.sizeBytes);
            }
            return a.label.compareToIgnoreCase(b.label);
        });
    }

    private static int streamCategoryRank(StreamOption so) {
        if (so == null) return 9;
        if (so.isHls) return 2;
        if (so.isAudioOnly) return 1;
        return 0;
    }

    static void finalizeBestSelection(PlaybackBundle b) {
        if (b == null) return;
        injectInoelNexusRecommendations(b.related, false);

        AudioTrackOption prefAud = pickPreferredAudioTrack(b.audioTracks, "");
        if (prefAud != null && b.bestPlayAudioLabel.isEmpty()) {
            b.bestPlayAudioLabel = prefAud.label;
        }

        StreamOption healthyHls = null;
        StreamOption unverifiedHls = null;
        StreamOption muxed = null;
        StreamOption vidOnly = null;
        StreamOption audOnly = null;
        boolean hasAnyHealthyVideo = false;
        boolean hlsMarkedDead = false;
        for (StreamOption so : b.streams) {
            if (so == null) continue;
            if (!so.isAudioOnly && so.verifiedHealthy) {
                hasAnyHealthyVideo = true;
            }
            if (so.verifiedDead && (so.isHls || (!b.hlsUrl.isEmpty() && b.hlsUrl.equals(so.url)))) {
                hlsMarkedDead = true;
            }
        }
        for (StreamOption so : b.streams) {
            if (so == null || so.url.isEmpty() || so.verifiedDead) continue;
            if (hasAnyHealthyVideo && !so.verifiedHealthy) continue;
            if (so.isHls) {
                if (so.verifiedHealthy && healthyHls == null) healthyHls = so;
                else if (unverifiedHls == null) unverifiedHls = so;
            } else if (so.isAudioOnly) {
                if (audOnly == null) audOnly = so;
            } else if (so.audioUrl.isEmpty()) {
                if (muxed == null || so.height > muxed.height) muxed = so;
            } else {
                if (vidOnly == null || so.height > vidOnly.height) vidOnly = so;
            }
        }
        // Prefer crisp adaptive HD/FHD/4K video+audio or muxed >=720p when direct verified MP4/WEBM streams exist,
        // or healthy HLS (which supports multi-track ABR switching natively).
        if (healthyHls != null) {
            b.bestPlayUrl = healthyHls.url;
            b.bestPlayAudioUrl = "";
            b.bestPlayMime = "application/x-mpegURL";
            return;
        }
        if (!hasAnyHealthyVideo) {
            if (unverifiedHls != null) {
                b.bestPlayUrl = unverifiedHls.url;
                b.bestPlayAudioUrl = "";
                b.bestPlayMime = "application/x-mpegURL";
                return;
            }
            if (!hlsMarkedDead && !b.hlsUrl.isEmpty()) {
                b.bestPlayUrl = b.hlsUrl;
                b.bestPlayAudioUrl = "";
                b.bestPlayMime = "application/x-mpegURL";
                return;
            }
        }
        if (muxed != null && (muxed.height >= 720 || vidOnly == null || NetSpeedGuard.isUltraSlow())) {
            b.bestPlayUrl = muxed.url;
            b.bestPlayAudioUrl = "";
            b.bestPlayMime = muxed.mime;
        } else if (vidOnly != null) {
            b.bestPlayUrl = vidOnly.url;
            b.bestPlayAudioUrl = vidOnly.audioUrl;
            if (b.bestPlayAudioLabel.isEmpty() && !vidOnly.audioTrackLabel.isEmpty()) {
                b.bestPlayAudioLabel = vidOnly.audioTrackLabel;
            }
            b.bestPlayMime = vidOnly.mime;
        } else if (muxed != null) {
            b.bestPlayUrl = muxed.url;
            b.bestPlayAudioUrl = "";
            b.bestPlayMime = muxed.mime;
        } else if (audOnly != null) {
            b.bestPlayUrl = audOnly.url;
            b.bestPlayAudioUrl = "";
            b.bestPlayMime = audOnly.mime;
        }
    }

    static void addStreamUniquePublic(List<StreamOption> list, StreamOption so) {
        addStreamUnique(list, so);
    }

    static void addAudioTrackUniquePublic(List<AudioTrackOption> list, AudioTrackOption ao) {
        addAudioTrackUnique(list, ao);
    }

    static AudioTrackOption pickPreferredAudioTrackPublic(List<AudioTrackOption> tracks, String wantExt) {
        return pickPreferredAudioTrack(tracks, wantExt);
    }

    static String audioTrackDisplayName(String langCode, String rawName, boolean isOriginal, boolean isDubbed, boolean isDefault) {
        String name = rawName == null ? "" : rawName.trim();
        if (name.isEmpty() && langCode != null && !langCode.trim().isEmpty()) {
            try {
                Locale loc = Locale.forLanguageTag(langCode.trim().replace('_', '-'));
                String disp = loc.getDisplayName(Locale.getDefault());
                if (disp != null && !disp.trim().isEmpty()) {
                    name = Character.toUpperCase(disp.charAt(0)) + disp.substring(1);
                }
            } catch (Throwable ignored) { }
            if (name.isEmpty()) name = langCode.trim().toUpperCase(Locale.US);
        }
        if (name.isEmpty()) name = "Audio Principal";
        String low = name.toLowerCase(Locale.ROOT);
        if (isOriginal && !low.contains("orig")) {
            name += " (Original)";
        } else if (isDubbed && !low.contains("dub") && !low.contains("dobl")) {
            name += " (Auto-doblaje YouTube)";
        } else if (isDefault && !isOriginal && !isDubbed && !low.contains("predet") && !low.contains("default")) {
            name += " (Predeterminado)";
        }
        return name;
    }

    static void addAudioTrackUnique(List<AudioTrackOption> list, AudioTrackOption ao) {
        if (list == null || ao == null || ao.url == null || ao.url.isEmpty()) return;
        String keyLang = ao.langCode == null ? "" : ao.langCode.trim().toLowerCase(Locale.ROOT);
        String keyId = ao.trackId == null ? "" : ao.trackId.trim().toLowerCase(Locale.ROOT);
        String keyExt = ao.ext == null ? "" : ao.ext.trim().toLowerCase(Locale.ROOT);
        for (int i = 0; i < list.size(); i++) {
            AudioTrackOption ex = list.get(i);
            String exLang = ex.langCode == null ? "" : ex.langCode.trim().toLowerCase(Locale.ROOT);
            String exId = ex.trackId == null ? "" : ex.trackId.trim().toLowerCase(Locale.ROOT);
            String exExt = ex.ext == null ? "" : ex.ext.trim().toLowerCase(Locale.ROOT);
            boolean sameTrack = (!keyId.isEmpty() && keyId.equals(exId) && keyExt.equals(exExt))
                || (keyLang.equals(exLang) && ao.isOriginal == ex.isOriginal && ao.isDubbed == ex.isDubbed
                    && ao.isDescriptive == ex.isDescriptive && keyExt.equals(exExt)
                    && (ao.label.equalsIgnoreCase(ex.label) || !keyLang.isEmpty()));
            if (sameTrack) {
                if ((ao.verifiedHealthy && !ex.verifiedHealthy) || (!ex.verifiedHealthy && ao.bitrateBps > ex.bitrateBps)) {
                    list.set(i, ao);
                }
                return;
            }
        }
        list.add(ao);
    }

    static AudioTrackOption pickPreferredAudioTrack(List<AudioTrackOption> tracks, String wantExt) {
        return pickPreferredAudioTrack(tracks, wantExt, false);
    }

    static AudioTrackOption pickPreferredAudioTrackStrict(List<AudioTrackOption> tracks, String wantExt) {
        return pickPreferredAudioTrack(tracks, wantExt, true);
    }

    private static AudioTrackOption pickPreferredAudioTrack(List<AudioTrackOption> tracks, String wantExt, boolean strictContainer) {
        if (tracks == null || tracks.isEmpty()) return null;
        String extWant = wantExt == null ? "" : wantExt.trim().toLowerCase(Locale.ROOT);
        String prefLang = defaultLangCode();
        AudioTrackOption best = null;
        int bestScore = Integer.MIN_VALUE;
        for (AudioTrackOption ao : tracks) {
            if (ao == null || ao.url.isEmpty() || ao.verifiedDead) continue;
            if (!extWant.isEmpty() && !audioExtMatches(ao.ext, extWant)) continue;
            int score = 0;
            if (ao.verifiedHealthy) score += 10_000;
            // PR #13883 fix: ORIGINAL must beat auto-dubbed tracks even if device locale matches a dubbed track.
            if (ao.isOriginal || TRACK_TYPE_ORIGINAL.equalsIgnoreCase(ao.trackType)) score += 1_200;
            if (ao.isDubbed || TRACK_TYPE_DUBBED.equalsIgnoreCase(ao.trackType)) score -= 1_000;
            if (ao.isDescriptive || TRACK_TYPE_DESCRIPTIVE.equalsIgnoreCase(ao.trackType)) score -= 1_500;
            if (!prefLang.isEmpty() && localeMatches(ao.langCode, prefLang)) {
                score += 650;
            }
            if (ao.isDefault && !ao.isDubbed && !ao.isDescriptive) score += 300;
            score += Math.min(150, ao.bitrateBps / 2000);
            if (score > bestScore) {
                bestScore = score;
                best = ao;
            }
        }
        if (best == null && !extWant.isEmpty() && !strictContainer) {
            return pickPreferredAudioTrack(tracks, "", false);
        }
        return best;
    }

    static boolean audioExtMatches(String actualExt, String wantExt) {
        if (wantExt == null || wantExt.trim().isEmpty()) return true;
        String w = wantExt.trim().toLowerCase(Locale.ROOT);
        String ae = actualExt == null ? "" : actualExt.trim().toLowerCase(Locale.ROOT);
        return w.equals(ae)
            || ("m4a".equals(w) && ("mp4".equals(ae) || "aac".equals(ae)))
            || ("webm".equals(w) && "opus".equals(ae));
    }

    static boolean localeMatches(String candidateTag, String targetLocale) {
        if (targetLocale == null || targetLocale.trim().isEmpty()) return false;
        if (candidateTag == null || candidateTag.trim().isEmpty()) return false;
        String c = candidateTag.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        String t = targetLocale.trim().toLowerCase(Locale.ROOT).replace('_', '-');
        if (c.equals(t)) return true;
        String cBase = c.split("-")[0];
        String tBase = t.split("-")[0];
        return !tBase.isEmpty() && cBase.equals(tBase);
    }

    /**
     * Strict NewPipe AudioStream selector (PR #13883 / #13922):
     * filters by explicit audioTrackId, audioLocale, and AudioTrackType.ORIGINAL,
     * excluding DUBBED and DESCRIPTIVE auto-dubs when requireOriginal is true.
     */
    static AudioStream selectNewPipeAudioStream(
            List<AudioStream> streams, String targetLocale, String targetTrackId, boolean requireOriginal) {
        if (streams == null || streams.isEmpty()) return null;
        String wantId = targetTrackId == null ? "" : targetTrackId.trim();
        String wantLoc = targetLocale == null ? "" : targetLocale.trim();

        List<AudioStream> pool = new ArrayList<>();
        for (AudioStream a : streams) {
            if (a == null || !a.isUrl() || a.getContent() == null || a.getContent().isEmpty()) continue;
            AudioTrackType att = null;
            try { att = a.getAudioTrackType(); } catch (Throwable ignored) { }
            if (requireOriginal && (att == AudioTrackType.DUBBED || att == AudioTrackType.DESCRIPTIVE)) {
                continue;
            }
            pool.add(a);
        }
        if (pool.isEmpty()) return null;

        AudioStream best = null;
        int bestScore = Integer.MIN_VALUE;
        for (AudioStream a : pool) {
            String tid = "";
            String loc = "";
            AudioTrackType att = null;
            try {
                if (a.getAudioTrackId() != null) tid = a.getAudioTrackId().trim();
                if (a.getAudioLocale() != null) loc = a.getAudioLocale().toLanguageTag();
                att = a.getAudioTrackType();
            } catch (Throwable ignored) { }
            int score = 0;
            if (!wantId.isEmpty() && wantId.equalsIgnoreCase(tid)) score += 20_000;
            if (!wantLoc.isEmpty() && localeMatches(loc, wantLoc)) score += 5_000;
            if (att == AudioTrackType.ORIGINAL) score += 2_000;
            else if (att == AudioTrackType.DUBBED) score -= 2_000;
            else if (att == AudioTrackType.DESCRIPTIVE) score -= 3_000;
            score += Math.min(500, Math.max(0, a.getAverageBitrate()));
            if (score > bestScore) {
                bestScore = score;
                best = a;
            }
        }
        return best;
    }

    /**
     * Strict AudioTrackOption selector used at download enqueue AND resume time.
     * Excludes DUBBED/DESCRIPTIVE whenever ORIGINAL is requested.
     */
    static AudioTrackOption selectAudioTrackForDownload(
            List<AudioTrackOption> tracks, String targetLocale, String targetTrackId, String targetTrackType, String wantExt) {
        if (tracks == null || tracks.isEmpty()) return null;
        String wantId = targetTrackId == null ? "" : targetTrackId.trim();
        String wantLoc = targetLocale == null ? "" : targetLocale.trim();
        String wantType = targetTrackType == null ? "" : targetTrackType.trim().toUpperCase(Locale.ROOT);
        boolean requireOriginal = TRACK_TYPE_ORIGINAL.equals(wantType);

        List<AudioTrackOption> pool = new ArrayList<>();
        for (AudioTrackOption ao : tracks) {
            if (ao == null || ao.url == null || ao.url.isEmpty() || ao.verifiedDead) continue;
            if (!wantExt.isEmpty() && !audioExtMatches(ao.ext, wantExt)) continue;
            boolean isDub = ao.isDubbed || TRACK_TYPE_DUBBED.equalsIgnoreCase(ao.trackType);
            boolean isDesc = ao.isDescriptive || TRACK_TYPE_DESCRIPTIVE.equalsIgnoreCase(ao.trackType);
            if (requireOriginal && (isDub || isDesc)) continue;
            pool.add(ao);
        }
        if (pool.isEmpty() && !wantExt.isEmpty()) {
            return selectAudioTrackForDownload(tracks, targetLocale, targetTrackId, targetTrackType, "");
        }
        if (pool.isEmpty()) return null;

        AudioTrackOption best = null;
        int bestScore = Integer.MIN_VALUE;
        for (AudioTrackOption ao : pool) {
            boolean isOrig = ao.isOriginal || TRACK_TYPE_ORIGINAL.equalsIgnoreCase(ao.trackType);
            boolean isDub = ao.isDubbed || TRACK_TYPE_DUBBED.equalsIgnoreCase(ao.trackType);
            boolean isDesc = ao.isDescriptive || TRACK_TYPE_DESCRIPTIVE.equalsIgnoreCase(ao.trackType);
            int score = 0;
            if (!wantId.isEmpty() && wantId.equalsIgnoreCase(ao.trackId)) score += 20_000;
            if (!wantLoc.isEmpty() && localeMatches(ao.langCode, wantLoc)) score += 5_000;
            if (TRACK_TYPE_ORIGINAL.equals(wantType) && isOrig) score += 2_500;
            else if (TRACK_TYPE_DUBBED.equals(wantType) && isDub) score += 1_500;
            else if (isOrig) score += 1_200;
            else if (isDub) score -= 1_200;
            else if (isDesc) score -= 2_000;
            if (ao.verifiedHealthy) score += 100;
            score += Math.min(99, Math.max(0, ao.bitrateBps / 4000));
            if (score > bestScore) {
                bestScore = score;
                best = ao;
            }
        }
        return best;
    }

    /**
     * Re-resolves a paused/expired YouTube download item and re-applies the EXACT persisted
     * audioTrackId / audioTrackLocale / audioTrackType instead of falling back to track 0 or an auto-dub.
     */
    static boolean reapplyPersistedAudioTrack(Downloads.Item it) {
        if (it == null || it.ytVideoId == null || it.ytVideoId.trim().isEmpty()) return false;
        try {
            PlaybackBundle fresh = resolvePlayback(it.ytVideoId.trim());
            if (fresh == null || (fresh.audioTracks.isEmpty() && fresh.streams.isEmpty())) return false;
            String wantExt = it.isAudioItem() ? it.ext : ("webm".equalsIgnoreCase(it.ext) ? "webm" : "m4a");
            AudioTrackOption match = selectAudioTrackForDownload(
                fresh.audioTracks, it.audioTrackLocale, it.audioTrackId, it.audioTrackType, wantExt);
            if (match == null) return false;
            if ("av".equals(it.kind)) {
                it.audioUrl = match.url;
                // Also refresh matching video stream URL if expired
                if (it.prefHeight > 0) {
                    for (StreamOption so : fresh.streams) {
                        if (so != null && !so.isAudioOnly && !so.isHls && so.height == it.prefHeight && so.url != null && !so.url.isEmpty()) {
                            it.url = so.url;
                            if (so.headersJson != null && !so.headersJson.isEmpty()) it.headers = so.headersJson;
                            break;
                        }
                    }
                }
            } else if (it.isAudioItem()) {
                it.url = match.url;
                if (match.headersJson != null && !match.headersJson.isEmpty()) it.headers = match.headersJson;
                if (match.ext != null && !match.ext.isEmpty()) it.ext = match.ext;
            }
            if (match.trackId != null && !match.trackId.isEmpty()) it.audioTrackId = match.trackId;
            if (match.langCode != null && !match.langCode.isEmpty()) it.audioTrackLocale = match.langCode;
            if (match.trackType != null && !match.trackType.isEmpty()) it.audioTrackType = match.trackType;
            if (match.label != null && !match.label.isEmpty()) it.audioTrackLabel = match.label;
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    static String ensureSubtitleUrlFormat(String rawUrl, String fmt) {
        if (rawUrl == null || rawUrl.isEmpty()) return "";
        String targetFmt = (fmt == null || fmt.trim().isEmpty()) ? "vtt" : fmt.trim().toLowerCase(Locale.ROOT);
        if (!rawUrl.contains("timedtext")) return rawUrl;
        String clean = rawUrl.replaceAll("([?&])fmt=[^&#]*", "$1fmt=" + targetFmt);
        if (!clean.contains("fmt=")) {
            clean += (clean.contains("?") ? "&" : "?") + "fmt=" + targetFmt;
        }
        return clean.replace("?&", "?").replace("&&", "&");
    }

    static String ensureVttSubtitleUrl(String rawUrl) {
        return ensureSubtitleUrlFormat(rawUrl, "vtt");
    }

    static String buildTranslatedSubtitleUrl(String baseUrl, String targetLang) {
        if (baseUrl == null || baseUrl.isEmpty() || targetLang == null || targetLang.isEmpty()) return "";
        String clean = ensureVttSubtitleUrl(baseUrl)
            .replaceAll("([?&])tlang=[^&#]*", "$1");
        clean = clean.replace("?&", "?").replace("&&", "&");
        if (clean.endsWith("&") || clean.endsWith("?")) clean = clean.substring(0, clean.length() - 1);
        return clean + (clean.contains("?") ? "&" : "?") + "tlang=" + Uri.encode(targetLang);
    }

    static void registerSubTrack(List<SubTrack> list, String rawUrl, String langCode, String rawLabel, boolean isAutoGenerated, boolean isAutoTranslated) {
        if (list == null || rawUrl == null || rawUrl.isEmpty()) return;
        String u = ensureVttSubtitleUrl(rawUrl);
        String lc = langCode == null ? "" : langCode.trim();
        String lbl = rawLabel == null ? "" : rawLabel.trim();
        if (lbl.isEmpty() && !lc.isEmpty()) {
            try {
                Locale loc = Locale.forLanguageTag(lc.replace('_', '-'));
                String disp = loc.getDisplayName(Locale.getDefault());
                if (disp != null && !disp.trim().isEmpty()) {
                    lbl = Character.toUpperCase(disp.charAt(0)) + disp.substring(1);
                }
            } catch (Throwable ignored) { }
            if (lbl.isEmpty()) lbl = lc.toUpperCase(Locale.US);
        }
        if (lbl.isEmpty()) lbl = "Subtítulos";
        String low = lbl.toLowerCase(Locale.ROOT);
        if (isAutoGenerated && !low.contains("auto") && !low.contains("generad")) {
            lbl += " (Auto-generado)";
        }
        if (isAutoTranslated && !low.contains("trad")) {
            lbl += " (Auto-traducido)";
        }
        for (SubTrack ex : list) {
            if (ex.url.equals(u)) return;
            if (!lc.isEmpty() && lc.equalsIgnoreCase(ex.langCode)
                && ex.isAutoGenerated == isAutoGenerated
                && ex.isAutoTranslated == isAutoTranslated) {
                return;
            }
        }
        SubTrack st = new SubTrack();
        st.url = u;
        st.langCode = lc;
        st.label = lbl;
        st.isAutoGenerated = isAutoGenerated;
        st.isAutoTranslated = isAutoTranslated;
        list.add(st);
    }

    static final String[][] AUTO_TRANSLATE_LANGS = {
        {"es", "Español"}, {"en", "English"}, {"pt", "Português"}, {"fr", "Français"},
        {"de", "Deutsch"}, {"it", "Italiano"}, {"ja", "日本語"}, {"ko", "한국어"},
        {"zh-Hans", "中文 (Simplificado)"}, {"ru", "Русский"}, {"ar", "العربية"},
        {"hi", "हिन्दी"}, {"tr", "Türkçe"}, {"nl", "Nederlands"}, {"pl", "Polski"},
        {"id", "Bahasa Indonesia"}, {"vi", "Tiếng Việt"}, {"th", "ไทย"}, {"uk", "Українська"}
    };

    static String findTranslatableBaseUrl(List<SubTrack> list) {
        if (list == null) return "";
        for (SubTrack st : list) {
            if (st != null && st.url != null && st.url.contains("timedtext") && !st.isAutoTranslated) {
                return st.url;
            }
        }
        for (SubTrack st : list) {
            if (st != null && st.url != null && st.url.contains("timedtext")) {
                return st.url;
            }
        }
        return "";
    }

    static SubTrack makeTranslatedSubTrack(String baseTranslatableUrl, String targetLang, String targetLabel) {
        String url = buildTranslatedSubtitleUrl(baseTranslatableUrl, targetLang);
        if (url.isEmpty()) return null;
        SubTrack st = new SubTrack();
        st.url = url;
        st.langCode = targetLang;
        st.label = targetLabel + " (Auto-traducido)";
        st.isAutoGenerated = false;
        st.isAutoTranslated = true;
        return st;
    }

    static void appendAutoTranslatedSubTracks(List<SubTrack> list, String baseTranslatableUrl, String sourceLang) {
        if (list == null || baseTranslatableUrl == null || baseTranslatableUrl.isEmpty() || !baseTranslatableUrl.contains("timedtext")) {
            return;
        }
        String srcBase = sourceLang == null ? "" : sourceLang.toLowerCase(Locale.ROOT).split("[-_]")[0];
        List<String> targets = new ArrayList<>();
        String devLang = defaultLangCode();
        if (!devLang.isEmpty()) targets.add(devLang);
        for (String[] pair : new String[][]{{"es", ""}, {"en", ""}, {"pt", ""}, {"fr", ""}, {"de", ""}, {"it", ""}, {"ja", ""}, {"ko", ""}, {"zh-Hans", ""}, {"ru", ""}}) {
            if (!targets.contains(pair[0])) targets.add(pair[0]);
        }
        for (String target : targets) {
            String tBase = target.toLowerCase(Locale.ROOT).split("[-_]")[0];
            if (tBase.isEmpty() || tBase.equals(srcBase)) continue;
            boolean alreadyNative = false;
            for (SubTrack ex : list) {
                if (!ex.isAutoTranslated && ex.langCode != null
                    && ex.langCode.toLowerCase(Locale.ROOT).split("[-_]")[0].equals(tBase)) {
                    alreadyNative = true;
                    break;
                }
            }
            if (alreadyNative) continue;
            String tUrl = buildTranslatedSubtitleUrl(baseTranslatableUrl, target);
            registerSubTrack(list, tUrl, target, "", false, true);
        }
    }

    static void extractCaptionsFromPlayerJson(PlaybackBundle b, JSONObject root) {
        if (b == null || root == null) return;
        JSONObject caps = root.optJSONObject("captions");
        JSONObject trackList = caps != null ? caps.optJSONObject("playerCaptionsTracklistRenderer") : null;
        if (trackList == null) return;
        JSONArray tracks = trackList.optJSONArray("captionTracks");
        if (tracks == null) return;
        String translatableBase = "";
        String translatableSrcLang = "";
        for (int i = 0; i < tracks.length(); i++) {
            JSONObject tr = tracks.optJSONObject(i);
            if (tr == null) continue;
            String bu = tr.optString("baseUrl", "");
            if (bu.isEmpty()) continue;
            String lang = tr.optString("languageCode", "");
            String kind = tr.optString("kind", "");
            boolean isAsr = "asr".equalsIgnoreCase(kind) || tr.optString("vssId", "").startsWith("a.");
            String label = readRunsText(tr.opt("name"));
            registerSubTrack(b.subtitles, bu, lang, label, isAsr, false);
            if (translatableBase.isEmpty() && (!tr.has("isTranslatable") || tr.optBoolean("isTranslatable", true))) {
                translatableBase = bu;
                translatableSrcLang = lang;
            }
        }
        if (!translatableBase.isEmpty()) {
            appendAutoTranslatedSubTracks(b.subtitles, translatableBase, translatableSrcLang);
        }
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
            if (b.durationSec <= 0L && info.getDuration() > 0L) b.durationSec = info.getDuration();
            long durSec = b.durationSec;
            String bestThumb = pickNewPipeImage(info.getThumbnails());
            if (!bestThumb.isEmpty()) b.thumbnail = bestThumb;
            StreamType st = info.getStreamType();
            b.isLive = b.isLive || st == StreamType.LIVE_STREAM || st == StreamType.AUDIO_LIVE_STREAM;

            String hls = info.getHlsUrl();
            if (hls != null && !hls.isEmpty()) {
                if (b.hlsUrl.isEmpty()) b.hlsUrl = hls;
                StreamOption hlsOpt = new StreamOption();
                hlsOpt.label = "Auto HD (NEXUS HLS Sin Anuncios)";
                hlsOpt.url = hls;
                hlsOpt.mime = "application/x-mpegURL";
                hlsOpt.isHls = true;
                hlsOpt.ext = "mp4";
                hlsOpt.headersJson = headersJsonForStreamUrl(hls, DESKTOP_UA);
                addStreamUnique(b.streams, hlsOpt);
            }

            // Collect ALL Audio streams (preserving Original + all Auto-Dubbed / multi-language tracks + best M4A & WebM/Opus per pairing)
            List<AudioTrackOption> localAuds = new ArrayList<>();
            List<AudioStream> audioStreams = info.getAudioStreams();
            if (audioStreams != null) {
                for (AudioStream a : audioStreams) {
                    if (a == null || !a.isUrl()) continue;
                    String au = a.getContent();
                    if (au == null || au.isEmpty()) continue;
                    int br = Math.max(0, a.getAverageBitrate());
                    long aClen = 0L;
                    try {
                        if (a.getItagItem() != null && a.getItagItem().getContentLength() > 0) {
                            aClen = a.getItagItem().getContentLength();
                        }
                    } catch (Throwable ignored) { }
                    long audBytes = computeStreamBytes(aClen, au, br * 1000L, durSec);
                    String fmtName = a.getFormat() != null ? a.getFormat().getName() : "M4A";
                    String fmtUpper = fmtName.toUpperCase(Locale.US);
                    String ext = (a.getFormat() != null && a.getFormat().getSuffix() != null && !a.getFormat().getSuffix().isEmpty())
                        ? a.getFormat().getSuffix() : "m4a";
                    String mime = (a.getFormat() != null && a.getFormat().getMimeType() != null && !a.getFormat().getMimeType().isEmpty())
                        ? a.getFormat().getMimeType() : "audio/mp4";

                    String trackId = "";
                    String rawTrackName = "";
                    String langCode = "";
                    boolean isOriginal = false;
                    boolean isDubbed = false;
                    boolean isDescriptive = false;
                    String trackType = TRACK_TYPE_UNKNOWN;
                    try {
                        if (a.getAudioTrackId() != null) trackId = a.getAudioTrackId();
                        if (a.getAudioTrackName() != null) rawTrackName = a.getAudioTrackName();
                        if (a.getAudioLocale() != null) langCode = a.getAudioLocale().toLanguageTag();
                        AudioTrackType att = a.getAudioTrackType();
                        if (att == AudioTrackType.ORIGINAL) {
                            isOriginal = true;
                            trackType = TRACK_TYPE_ORIGINAL;
                        } else if (att == AudioTrackType.DUBBED) {
                            isDubbed = true;
                            trackType = TRACK_TYPE_DUBBED;
                        } else if (att == AudioTrackType.DESCRIPTIVE) {
                            isDescriptive = true;
                            trackType = TRACK_TYPE_DESCRIPTIVE;
                        }
                    } catch (Throwable ignored) { }

                    String trackLabel = audioTrackDisplayName(langCode, rawTrackName, isOriginal, isDubbed, isOriginal);
                    if (isDescriptive && !trackLabel.toLowerCase(Locale.ROOT).contains("descrip")) {
                        trackLabel += " (Descriptivo)";
                    }

                    AudioTrackOption trackOpt = new AudioTrackOption();
                    trackOpt.trackId = trackId;
                    trackOpt.langCode = langCode;
                    trackOpt.label = trackLabel;
                    trackOpt.url = au;
                    trackOpt.mime = mime;
                    trackOpt.ext = ext;
                    trackOpt.trackType = trackType;
                    trackOpt.bitrateBps = br * 1000;
                    trackOpt.sizeBytes = audBytes;
                    trackOpt.sizeEstimated = (aClen <= 0L && extractClenFromUrl(au) <= 0L && audBytes > 0L);
                    trackOpt.isOriginal = isOriginal;
                    trackOpt.isDubbed = isDubbed;
                    trackOpt.isDescriptive = isDescriptive;
                    trackOpt.isDefault = isOriginal || (!isDubbed && !isDescriptive && trackId.isEmpty());
                    trackOpt.headersJson = headersJsonForStreamUrl(au, DESKTOP_UA);
                    addAudioTrackUnique(localAuds, trackOpt);
                    addAudioTrackUnique(b.audioTracks, trackOpt);

                    boolean hasMultiLang = !langCode.isEmpty() || !rawTrackName.isEmpty() || isDubbed || isDescriptive;
                    StreamOption ao = new StreamOption();
                    ao.label = "Solo Audio " + fmtUpper + (hasMultiLang ? " · " + trackLabel : "") + (br > 0 ? " · " + br + " kbps" : "") + " (NEXUS)";
                    ao.url = au;
                    ao.mime = mime;
                    ao.ext = ext;
                    ao.isAudioOnly = true;
                    ao.audioTrackId = trackId;
                    ao.audioLangCode = langCode;
                    ao.audioTrackLabel = trackLabel;
                    ao.audioTrackType = trackType;
                    ao.audioIsOriginal = isOriginal;
                    ao.audioIsDubbed = isDubbed;
                    ao.audioIsDescriptive = isDescriptive;
                    ao.headersJson = trackOpt.headersJson;
                    ao.sizeBytes = audBytes;
                    ao.sizeEstimated = trackOpt.sizeEstimated;
                    refreshLabelWithSize(ao);
                    addStreamUnique(b.streams, ao);
                }
            }

            AudioTrackOption prefM4a = pickPreferredAudioTrackStrict(localAuds, "m4a");
            AudioTrackOption prefWebm = pickPreferredAudioTrackStrict(localAuds, "webm");
            AudioTrackOption prefAnyAud = prefM4a != null ? prefM4a : pickPreferredAudioTrack(localAuds, "");
            String pairAudioUrl = prefAnyAud != null ? prefAnyAud.url : "";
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
                    int fps = 0;
                    try { fps = Math.max(0, vs.getFps()); } catch (Throwable ignored) { }
                    long vClen = 0L;
                    long vBr = 0L;
                    try {
                        if (vs.getItagItem() != null) {
                            if (vs.getItagItem().getContentLength() > 0) vClen = vs.getItagItem().getContentLength();
                            if (vs.getItagItem().getBitrate() > 0) vBr = vs.getItagItem().getBitrate();
                        }
                    } catch (Throwable ignored) { }
                    String resLabel = vs.getResolution() != null && !vs.getResolution().isEmpty()
                        ? vs.getResolution() : (h > 0 ? h + "p" : "SD");
                    String ext = (vs.getFormat() != null && vs.getFormat().getSuffix() != null && !vs.getFormat().getSuffix().isEmpty())
                        ? vs.getFormat().getSuffix() : "mp4";
                    String mime = (vs.getFormat() != null && vs.getFormat().getMimeType() != null && !vs.getFormat().getMimeType().isEmpty())
                        ? vs.getFormat().getMimeType() : "video/mp4";
                    StreamOption so = new StreamOption();
                    so.label = resLabel + " " + ext.toUpperCase(Locale.US) + " Directo (NEXUS)";
                    so.url = vu;
                    so.mime = mime;
                    so.height = h;
                    so.fps = fps;
                    so.ext = ext;
                    so.headersJson = headersJsonForStreamUrl(vu, DESKTOP_UA);
                    applySizeFromMetadata(so, vClen, vBr, durSec);
                    addStreamUnique(b.streams, so);
                }
            }

            // ALL adaptive video-only streams (144p..2160p 4K across MP4 + WEBM), strict container & H.264-first
            List<VideoStream> vidOnlyList = info.getVideoOnlyStreams();
            if (vidOnlyList != null && (prefM4a != null || prefWebm != null)) {
                List<VideoStream> sortedVid = new ArrayList<>(vidOnlyList);
                Collections.sort(sortedVid, (v1, v2) -> {
                    int cmp = Integer.compare(v2.getHeight(), v1.getHeight());
                    if (cmp != 0) return cmp;
                    int f1 = 0, f2 = 0;
                    try { f1 = v1.getFps(); f2 = v2.getFps(); } catch (Throwable ignored) { }
                    if (f1 != f2) return Integer.compare(f2, f1);
                    String c1 = v1.getCodec() != null ? v1.getCodec().toLowerCase(Locale.ROOT) : "";
                    String c2 = v2.getCodec() != null ? v2.getCodec().toLowerCase(Locale.ROOT) : "";
                    boolean avc1 = c1.contains("avc1") || c1.contains("h264");
                    boolean avc2 = c2.contains("avc1") || c2.contains("h264");
                    if (avc1 != avc2) return Boolean.compare(avc2, avc1);
                    boolean m1 = v1.getFormat() != null && "MPEG-4".equalsIgnoreCase(v1.getFormat().getName());
                    boolean m2 = v2.getFormat() != null && "MPEG-4".equalsIgnoreCase(v2.getFormat().getName());
                    return Boolean.compare(m2, m1);
                });
                Set<String> seenResFmt = new LinkedHashSet<>();
                for (VideoStream vs : sortedVid) {
                    if (vs == null || !vs.isUrl()) continue;
                    if (vs.getDeliveryMethod() != DeliveryMethod.PROGRESSIVE_HTTP) continue;
                    String vu = vs.getContent();
                    if (vu == null || vu.isEmpty()) continue;
                    int h = Math.max(0, vs.getHeight());
                    if (h < 144) continue;
                    int fps = 0;
                    try { fps = Math.max(0, vs.getFps()); } catch (Throwable ignored) { }
                    String ext = (vs.getFormat() != null && vs.getFormat().getSuffix() != null && !vs.getFormat().getSuffix().isEmpty())
                        ? vs.getFormat().getSuffix() : "mp4";
                    boolean isWebm = "webm".equalsIgnoreCase(ext);
                    AudioTrackOption matchedAud = isWebm ? prefWebm : prefM4a;
                    if (matchedAud == null || matchedAud.url.isEmpty()) continue;
                    String resLabel = vs.getResolution() != null && !vs.getResolution().isEmpty()
                        ? vs.getResolution() : (h + (fps >= 50 ? "p" + fps : "p"));
                    if (fps >= 50 && !resLabel.endsWith(String.valueOf(fps))) resLabel = h + "p" + fps;
                    String key = h + "_" + (fps >= 50 ? fps : 30) + "_" + ext.toLowerCase(Locale.US);
                    if (!seenResFmt.add(key)) continue;

                    long vClen = 0L;
                    long vBr = 0L;
                    try {
                        if (vs.getItagItem() != null) {
                            if (vs.getItagItem().getContentLength() > 0) vClen = vs.getItagItem().getContentLength();
                            if (vs.getItagItem().getBitrate() > 0) vBr = vs.getItagItem().getBitrate();
                        }
                    } catch (Throwable ignored) { }
                    long vBytes = computeStreamBytes(vClen, vu, vBr, durSec);
                    long matchedAudSize = matchedAud.sizeBytes;
                    long matchedAudBr = Math.max(0, matchedAud.bitrateBps);
                    long combinedBytes = (vBytes > 0L && matchedAudSize > 0L) ? (vBytes + matchedAudSize) : vBytes;
                    boolean est = (vClen <= 0L && extractClenFromUrl(vu) <= 0L) || matchedAudSize <= 0L;
                    if (combinedBytes <= 0L && (vBr + matchedAudBr) > 0L && durSec > 0L) {
                        combinedBytes = Math.round(((vBr + matchedAudBr) / 8.0) * durSec);
                        est = true;
                    }

                    String mime = (vs.getFormat() != null && vs.getFormat().getMimeType() != null && !vs.getFormat().getMimeType().isEmpty())
                        ? vs.getFormat().getMimeType() : (isWebm ? "video/webm" : "video/mp4");

                    StreamOption so = new StreamOption();
                    String tier = h >= 2160 ? " 4K" : (h >= 1440 ? " 2K" : (h >= 720 ? " HD" : ""));
                    so.label = resLabel + tier + " (" + ext.toUpperCase(Locale.US) + "+Audio · NEXUS)";
                    so.url = vu;
                    so.audioUrl = matchedAud.url;
                    so.audioTrackId = matchedAud.trackId;
                    so.audioLangCode = matchedAud.langCode;
                    so.audioTrackLabel = matchedAud.label;
                    so.audioTrackType = matchedAud.trackType;
                    so.audioIsOriginal = matchedAud.isOriginal;
                    so.audioIsDubbed = matchedAud.isDubbed;
                    so.audioIsDescriptive = matchedAud.isDescriptive;
                    so.mime = mime;
                    so.height = h;
                    so.fps = fps;
                    so.ext = ext;
                    so.headersJson = headersJsonForStreamUrl(vu, DESKTOP_UA);
                    so.sizeBytes = Math.max(0L, combinedBytes);
                    so.sizeEstimated = est && so.sizeBytes > 0L;
                    refreshLabelWithSize(so);
                    addStreamUnique(b.streams, so);

                    if ("mp4".equalsIgnoreCase(ext) && h > b.bestDlHeight && h <= 1080) {
                        b.bestDlHeight = h;
                        b.bestDlVideoUrl = vu;
                        b.bestDlAudioUrl = matchedAud.url;
                    }
                }
            }

            // Subtitles (manual + auto-generated ASR + auto-translated VTT)
            List<SubtitlesStream> subs = info.getSubtitles();
            if (subs != null) {
                String transBase = "";
                String transSrcLang = "";
                for (SubtitlesStream sub : subs) {
                    if (sub == null || !sub.isUrl()) continue;
                    String su = sub.getContent();
                    if (su == null || su.isEmpty()) continue;
                    String lc = sub.getLanguageTag() != null ? sub.getLanguageTag() : "";
                    String dn = sub.getDisplayLanguageName() != null ? sub.getDisplayLanguageName() : "";
                    boolean autoGen = false;
                    try { autoGen = sub.isAutoGenerated(); } catch (Throwable ignored) { }
                    registerSubTrack(b.subtitles, su, lc, dn, autoGen, false);
                    if (transBase.isEmpty() && su.contains("timedtext")) {
                        transBase = su;
                        transSrcLang = lc;
                    }
                }
                if (!transBase.isEmpty()) {
                    appendAutoTranslatedSubTracks(b.subtitles, transBase, transSrcLang);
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
                b.sourceUsed = "NEXUS Video Engine";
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
                client.put("deviceMake", "Apple").put("deviceModel", "iPhone16,2").put("osName", "iOS").put("osVersion", "18.3.2.22D82");
            } else if ("ANDROID_VR".equals(clientName)) {
                client.put("deviceMake", "Oculus").put("deviceModel", "Quest 3").put("osName", "Android").put("osVersion", "12L").put("androidSdkVersion", 32);
            } else if ("ANDROID".equals(clientName)) {
                client.put("androidSdkVersion", 34).put("osName", "Android").put("osVersion", "14");
            } else if ("MWEB".equals(clientName)) {
                client.put("platform", "MOBILE").put("osName", "iOS").put("osVersion", "16.7");
            } else if ("TVHTML5".equals(clientName)) {
                client.put("platform", "TV");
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
                if (!reason.isEmpty() && !isBotChallengeMessage(reason)) {
                    b.error = reason;
                } else if (!reason.isEmpty() && b.streams.isEmpty()) {
                    b.error = reason;
                }
            } else if ("OK".equals(status)) {
                b.error = "";
            }

            JSONObject vd = j.optJSONObject("videoDetails");
            if (vd != null) {
                if (b.title.isEmpty()) b.title = vd.optString("title", "");
                if (b.channelName.isEmpty()) b.channelName = vd.optString("author", "");
                if (b.channelId.isEmpty()) b.channelId = vd.optString("channelId", "");
                long ls = vd.optLong("lengthSeconds", 0L);
                if (ls > 0L) b.durationSec = ls;
                b.isLive = b.isLive || vd.optBoolean("isLiveContent", false);
                String th = pickBestThumb(vd.optJSONObject("thumbnail"));
                if (!th.isEmpty()) b.thumbnail = th;
            }
            long durSec = b.durationSec;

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
                        long cl = f.optLong("contentLength", 0L);
                        long br = f.optLong("bitrate", 0L);
                        long approxMs = f.optLong("approxDurationMs", 0L);
                        long d = durSec > 0L ? durSec : (approxMs > 0L ? Math.max(1L, approxMs / 1000L) : 0L);
                        StreamOption so = new StreamOption();
                        so.label = h + "p MP4 (Directo)";
                        so.url = u;
                        so.mime = mime;
                        so.height = h;
                        so.ext = mime.contains("webm") ? "webm" : "mp4";
                        so.headersJson = headersJsonForUa(ua);
                        applySizeFromMetadata(so, cl, br, d);
                        addStreamUnique(b.streams, so);
                    }
                }

                // Adaptive formats -> ALL audio languages / auto-dubbed tracks + ALL MP4 & WEBM video qualities (144p..2160p 4K)
                JSONArray af = sd.optJSONArray("adaptiveFormats");
                if (af != null) {
                    List<AudioTrackOption> localAuds = new ArrayList<>();
                    for (int i = 0; i < af.length(); i++) {
                        JSONObject f = af.optJSONObject(i);
                        if (f == null) continue;
                        String u = f.optString("url", "");
                        if (u.isEmpty()) continue;
                        String mimeFull = f.optString("mimeType", "").toLowerCase(Locale.ROOT);
                        if (!mimeFull.startsWith("audio/")) continue;
                        boolean isWebmAud = mimeFull.startsWith("audio/webm");
                        String ext = isWebmAud ? "webm" : "m4a";
                        String baseMime = mimeFull.split(";")[0].trim();
                        int br = Math.max(0, f.optInt("bitrate", 0));
                        long cl = f.optLong("contentLength", 0L);
                        long approxMs = f.optLong("approxDurationMs", 0L);
                        long d = durSec > 0L ? durSec : (approxMs > 0L ? Math.max(1L, approxMs / 1000L) : 0L);
                        long audSz = computeStreamBytes(cl, u, br, d);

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
                        String trackType = isOrig ? TRACK_TYPE_ORIGINAL
                            : (isDesc ? TRACK_TYPE_DESCRIPTIVE : (isDub ? TRACK_TYPE_DUBBED : TRACK_TYPE_UNKNOWN));
                        String langCode = "";
                        if (!trackId.isEmpty()) {
                            langCode = trackId.split("\\.")[0];
                        }
                        String label = audioTrackDisplayName(langCode, rawName, isOrig, isDub, isDef && !isDub && !isDesc);
                        if (isDesc && !label.toLowerCase(Locale.ROOT).contains("descrip")) {
                            label += " (Descriptivo)";
                        }

                        AudioTrackOption aoTrack = new AudioTrackOption();
                        aoTrack.trackId = trackId;
                        aoTrack.langCode = langCode;
                        aoTrack.label = label;
                        aoTrack.url = u;
                        aoTrack.mime = baseMime.isEmpty() ? (isWebmAud ? "audio/webm" : "audio/mp4") : baseMime;
                        aoTrack.ext = ext;
                        aoTrack.trackType = trackType;
                        aoTrack.bitrateBps = br;
                        aoTrack.sizeBytes = audSz;
                        aoTrack.sizeEstimated = (cl <= 0L && extractClenFromUrl(u) <= 0L && audSz > 0L);
                        aoTrack.isOriginal = isOrig;
                        aoTrack.isDubbed = isDub;
                        aoTrack.isDescriptive = isDesc;
                        aoTrack.isDefault = (isDef && !isDub && !isDesc) || isOrig;
                        aoTrack.headersJson = headersJsonForUa(ua);
                        addAudioTrackUnique(localAuds, aoTrack);
                        addAudioTrackUnique(b.audioTracks, aoTrack);

                        boolean hasMulti = !langCode.isEmpty() || !rawName.isEmpty() || isDub || isDesc;
                        StreamOption ao = new StreamOption();
                        ao.label = "Solo Audio " + (isWebmAud ? "WEBM/Opus" : "M4A")
                            + (hasMulti ? " · " + label : "")
                            + (br > 0 ? " · " + (br / 1000) + " kbps" : "");
                        ao.url = u;
                        ao.mime = aoTrack.mime;
                        ao.isAudioOnly = true;
                        ao.ext = ext;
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
                        refreshLabelWithSize(ao);
                        addStreamUnique(b.streams, ao);
                    }

                    AudioTrackOption prefM4a = pickPreferredAudioTrackStrict(localAuds, "m4a");
                    AudioTrackOption prefWebm = pickPreferredAudioTrackStrict(localAuds, "webm");
                    AudioTrackOption prefAnyAud = prefM4a != null ? prefM4a : pickPreferredAudioTrack(localAuds, "");
                    if (b.bestDlAudioUrl.isEmpty() && prefAnyAud != null) b.bestDlAudioUrl = prefAnyAud.url;

                    if (prefM4a != null || prefWebm != null) {
                        for (int i = 0; i < af.length(); i++) {
                            JSONObject f = af.optJSONObject(i);
                            if (f == null) continue;
                            String u = f.optString("url", "");
                            if (u.isEmpty()) continue;
                            String mime = f.optString("mimeType", "").toLowerCase(Locale.ROOT);
                            if (!mime.startsWith("video/")) continue;
                            boolean isWebm = mime.startsWith("video/webm");
                            AudioTrackOption matchedAud = isWebm ? prefWebm : prefM4a;
                            if (matchedAud == null || matchedAud.url.isEmpty()) continue;
                            int h = f.optInt("height", 0);
                            if (h < 144) continue;
                            int fps = f.optInt("fps", 0);
                            String ext = isWebm ? "webm" : "mp4";
                            long cl = f.optLong("contentLength", 0L);
                            long br = f.optLong("bitrate", 0L);
                            long approxMs = f.optLong("approxDurationMs", 0L);
                            long d = durSec > 0L ? durSec : (approxMs > 0L ? Math.max(1L, approxMs / 1000L) : 0L);
                            long vidSz = computeStreamBytes(cl, u, br, d);
                            long matchedAudSize = matchedAud.sizeBytes;
                            long matchedAudBr = Math.max(0, matchedAud.bitrateBps);
                            long combined = (vidSz > 0L && matchedAudSize > 0L) ? (vidSz + matchedAudSize) : vidSz;
                            boolean est = (cl <= 0L && extractClenFromUrl(u) <= 0L) || matchedAudSize <= 0L;
                            if (combined <= 0L && (br + matchedAudBr) > 0L && d > 0L) {
                                combined = Math.round(((br + matchedAudBr) / 8.0) * d);
                                est = true;
                            }
                            StreamOption so = new StreamOption();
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
                            so.headersJson = headersJsonForUa(ua);
                            so.sizeBytes = Math.max(0L, combined);
                            so.sizeEstimated = est && so.sizeBytes > 0L;
                            refreshLabelWithSize(so);
                            addStreamUnique(b.streams, so);
                            if (!isWebm && h > b.bestDlHeight && h <= 1080) {
                                b.bestDlHeight = h;
                                b.bestDlVideoUrl = u;
                                b.bestDlAudioUrl = matchedAud.url;
                            }
                        }
                    }
                }
                if (b.sourceUsed.isEmpty() && (!b.hlsUrl.isEmpty() || !b.streams.isEmpty())) {
                    b.sourceUsed = "YouTube InnerTube (" + clientName + ")";
                }
            }

            // Captions (VTT subtitles + auto-generated + auto-translated)
            extractCaptionsFromPlayerJson(b, j);
        } catch (Exception ignored) { }
    }

    private static void tryYouTubeWatchHtmlFallback(PlaybackBundle b) {
        try {
            String cookies = cookiesForYouTube();
            String url = YT_ORIGIN + "/watch?v=" + Uri.encode(b.videoId) + "&bpctr=9999999999&has_verified=1";
            String html = httpGet(url, NetSpeedGuard.connectTimeoutMs(6500), NetSpeedGuard.readTimeoutMs(11000), cookies);
            String json = YouTubeWebResolver.extractInitialPlayerJsonFromHtml(html);
            if (!json.isEmpty()) {
                YouTubeWebResolver.populateFromPlayerJson(b, json, DESKTOP_UA);
            }
        } catch (Exception ignored) { }
    }

    private static void tryPipedStreams(PlaybackBundle b) {
        for (String base : PIPED_INSTANCES) {
            try {
                String raw = httpGet(base + "/streams/" + Uri.encode(b.videoId), 3500, 6500, null);
                if (raw == null || !raw.trim().startsWith("{")) continue;
                JSONObject j = new JSONObject(raw);
                if (j.has("error") && !j.optString("error").isEmpty()) continue;
                if (b.title.isEmpty()) b.title = j.optString("title", "");
                if (b.channelName.isEmpty()) b.channelName = j.optString("uploader", "");
                if (b.channelId.isEmpty()) {
                    String upUrl = j.optString("uploaderUrl", "");
                    if (upUrl.contains("/channel/")) b.channelId = upUrl.substring(upUrl.indexOf("/channel/") + 9);
                }
                if (b.durationSec <= 0L) b.durationSec = j.optLong("duration", 0L);
                long durSec = b.durationSec;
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
                long bestAudioSize = 0L;
                int maxBr = -1;
                JSONArray auds = j.optJSONArray("audioStreams");
                if (auds != null) {
                    for (int i = 0; i < auds.length(); i++) {
                        JSONObject a = auds.optJSONObject(i);
                        if (a == null) continue;
                        String au = a.optString("url", "");
                        String fmt = a.optString("format", "");
                        int br = a.optInt("bitrate", 0);
                        if (!au.isEmpty() && fmt.toUpperCase(Locale.US).contains("M4A") && br > maxBr) {
                            maxBr = br;
                            bestAudio = au;
                            bestAudioSize = computeStreamBytes(a.optLong("contentLength", 0L), au, br, durSec);
                        }
                    }
                    if (!bestAudio.isEmpty()) {
                        StreamOption ao = new StreamOption();
                        ao.label = "Solo Audio M4A (Piped)";
                        ao.url = bestAudio;
                        ao.mime = "audio/mp4";
                        ao.isAudioOnly = true;
                        ao.ext = "m4a";
                        applySizeFromMetadata(ao, bestAudioSize, Math.max(0, maxBr), durSec);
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
                        long cl = v.optLong("contentLength", 0L);
                        long br = v.optLong("bitrate", 0L);
                        long vidSz = computeStreamBytes(cl, vu, br, durSec);
                        long totalSz = videoOnly
                            ? ((vidSz > 0L && bestAudioSize > 0L) ? (vidSz + bestAudioSize) : vidSz)
                            : vidSz;
                        boolean est = cl <= 0L && extractClenFromUrl(vu) <= 0L;
                        StreamOption so = new StreamOption();
                        so.label = (h > 0 ? h + "p " : "") + (videoOnly ? "HD (Piped Mux)" : "MP4 (Piped)");
                        so.url = vu;
                        if (videoOnly) so.audioUrl = bestAudio;
                        so.mime = "video/mp4";
                        so.height = h;
                        so.ext = "mp4";
                        so.sizeBytes = Math.max(0L, totalSz);
                        so.sizeEstimated = (est || (videoOnly && bestAudioSize <= 0L)) && so.sizeBytes > 0L;
                        refreshLabelWithSize(so);
                        addStreamUnique(b.streams, so);
                        if (videoOnly && h > b.bestDlHeight && h <= 1080) {
                            b.bestDlHeight = h;
                            b.bestDlVideoUrl = vu;
                            b.bestDlAudioUrl = bestAudio;
                        }
                    }
                }
                JSONArray subs = j.optJSONArray("subtitles");
                if (subs != null) {
                    String transBase = "";
                    String transSrcLang = "";
                    for (int i = 0; i < subs.length(); i++) {
                        JSONObject s = subs.optJSONObject(i);
                        if (s == null) continue;
                        String su = s.optString("url", "");
                        if (su.isEmpty()) continue;
                        String lc = s.optString("code", "");
                        String nm = s.optString("name", lc);
                        boolean autoGen = s.optBoolean("autoGenerated", false);
                        registerSubTrack(b.subtitles, su, lc, nm, autoGen, false);
                        if (transBase.isEmpty() && su.contains("timedtext")) {
                            transBase = su;
                            transSrcLang = lc;
                        }
                    }
                    if (!transBase.isEmpty()) {
                        appendAutoTranslatedSubTracks(b.subtitles, transBase, transSrcLang);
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
                if (b.durationSec <= 0L) b.durationSec = j.optLong("lengthSeconds", 0L);
                long durSec = b.durationSec;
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
                        long cl = f.optLong("size", f.optLong("contentLength", 0L));
                        long br = f.optLong("bitrate", 0L);
                        StreamOption so = new StreamOption();
                        so.label = (h > 0 ? h + "p " : "") + "MP4 (Invidious)";
                        so.url = u;
                        so.mime = "video/mp4";
                        so.height = h;
                        so.ext = "mp4";
                        applySizeFromMetadata(so, cl, br, durSec);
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
                v.isShort = o.optBoolean("isShort", false);
                v.isPromotedCreator = o.optBoolean("isPromotedCreator", false) || isInoelNexusChannel(v.channelId);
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
                    .put("isLive", v.isLive)
                    .put("isShort", v.isShort)
                    .put("isPromotedCreator", v.isPromotedCreator));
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
            JSONObject subBtn = findFirstObject(c4.optJSONObject("subscribeButton"), "subscribeButtonRenderer");
            if (subBtn != null && subBtn.optBoolean("subscribed", false)) info.subscribed = true;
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

    private static void parseVideoPrimarySecondary(JSONObject next, VideoDetail d) {
        JSONObject primary = findFirstObject(next, "videoPrimaryInfoRenderer");
        if (primary != null) {
            if (d.title.isEmpty()) d.title = readRunsText(primary.opt("title"));
            d.viewsText = readRunsText(findFirstObject(primary, "videoViewCountRenderer") != null
                ? findFirstObject(primary, "videoViewCountRenderer").opt("viewCount")
                : primary.opt("viewCount"));
            d.publishedText = readRunsText(primary.opt("dateText"));
            if (d.publishedText.isEmpty()) d.publishedText = readRunsText(primary.opt("relativeDateText"));
            JSONObject likeBtn = findFirstObject(primary, "segmentedLikeDislikeButtonViewModel");
            if (likeBtn != null) {
                JSONObject likeTxt = findFirstObject(likeBtn.optJSONObject("likeButtonViewModel"), "toggleButtonViewModel");
                if (likeTxt != null) {
                    JSONObject defBtn = findFirstObject(likeTxt, "buttonViewModel");
                    if (defBtn != null) d.likesText = defBtn.optString("title", "");
                }
                JSONObject likeStatus = findFirstObject(likeBtn, "likeStatusEntity");
                if (likeStatus != null) {
                    String st = likeStatus.optString("likeStatus", "");
                    if (!st.isEmpty()) d.likeStatus = st;
                }
            }
            if (d.likesText.isEmpty()) {
                JSONObject toggleLike = findFirstObject(primary, "toggleButtonRenderer");
                if (toggleLike != null) {
                    d.likesText = readRunsText(toggleLike.opt("defaultText"));
                    if (toggleLike.optBoolean("isToggled", false)) d.likeStatus = "LIKE";
                }
            }
        }
        JSONObject lsEnt = findFirstObject(next, "likeStatusEntity");
        if (lsEnt != null && !lsEnt.optString("likeStatus", "").isEmpty()) {
            d.likeStatus = lsEnt.optString("likeStatus", "INDIFFERENT");
        }
        JSONObject secondary = findFirstObject(next, "videoSecondaryInfoRenderer");
        if (secondary != null) {
            d.description = readRunsText(secondary.opt("attributedDescription"));
            if (d.description.isEmpty()) d.description = readRunsText(secondary.opt("description"));
            JSONObject owner = findFirstObject(secondary.optJSONObject("owner"), "videoOwnerRenderer");
            if (owner != null) {
                d.channelName = readRunsText(owner.opt("title"));
                d.channelAvatar = pickBestThumb(owner.optJSONObject("thumbnail"));
                d.subscribersText = readRunsText(owner.opt("subscriberCountText"));
                String cid = extractBrowseId(owner.optJSONObject("navigationEndpoint"));
                if (cid.isEmpty()) cid = extractBrowseIdFromRuns(owner.optJSONObject("title"));
                if (!cid.isEmpty()) d.channelId = cid;
            }
            JSONObject subBtn = findFirstObject(secondary, "subscribeButtonRenderer");
            if (subBtn != null) {
                d.channelSubscribed = subBtn.optBoolean("subscribed", false);
                if (d.channelId.isEmpty()) d.channelId = subBtn.optString("channelId", "");
            }
        }
        if (d.description.isEmpty()) {
            JSONObject descPanel = findFirstObject(next, "expandableVideoDescriptionBodyRenderer");
            if (descPanel != null) {
                d.description = readRunsText(descPanel.opt("attributedDescriptionBodyText"));
            }
        }
        JSONObject hdr = findFirstObject(next, "commentsEntryPointHeaderRenderer");
        if (hdr != null && d.commentsCountText.isEmpty()) {
            d.commentsCountText = readRunsText(hdr.opt("commentCount"));
        }
    }

    private static String findCommentsContinuation(JSONObject next) {
        JSONObject header = findFirstObject(next, "commentsHeaderRenderer");
        if (header != null) {
            String c = extractContinuation(header);
            if (!c.isEmpty()) return c;
        }
        JSONObject sec = findFirstObject(next, "itemSectionRenderer");
        if (sec != null) {
            String id = sec.optString("sectionIdentifier", "");
            if ("comment-item-section".equals(id)) {
                String c = extractContinuation(sec);
                if (!c.isEmpty()) return c;
            }
        }
        try {
            String raw = next.toString();
            Matcher m = Pattern.compile("\"sectionIdentifier\"\\s*:\\s*\"comment-item-section\"[\\s\\S]{0,1200}?\"token\"\\s*:\\s*\"([^\"]{20,})\"").matcher(raw);
            if (m.find()) return m.group(1);
        } catch (Exception ignored) { }
        JSONObject ep = findFirstObject(next, "commentsEntryPointHeaderRenderer");
        if (ep != null) {
            String c = extractContinuation(ep);
            if (!c.isEmpty()) return c;
        }
        return "";
    }

    private static String findCreateCommentParams(Object node) {
        if (node == null) return "";
        JSONObject ep = findFirstObject(node, "createCommentEndpoint");
        if (ep != null) {
            String p = ep.optString("createCommentParams", "");
            if (!p.isEmpty()) return p;
        }
        JSONObject dialogEp = findFirstObject(node, "createCommentDialogEndpoint");
        if (dialogEp != null) {
            JSONObject inner = findFirstObject(dialogEp, "createCommentEndpoint");
            if (inner != null && !inner.optString("createCommentParams", "").isEmpty()) {
                return inner.optString("createCommentParams", "");
            }
        }
        try {
            Matcher m = Pattern.compile("\"createCommentParams\"\\s*:\\s*\"([^\"]+)\"").matcher(String.valueOf(node));
            if (m.find()) return m.group(1);
        } catch (Exception ignored) { }
        return "";
    }

    private static void parseCommentsResponse(JSONObject resp, VideoDetail d) {
        if (resp == null || d == null) return;
        JSONObject hdr = findFirstObject(resp, "commentsHeaderRenderer");
        if (hdr != null && d.commentsCountText.isEmpty()) {
            d.commentsCountText = readRunsText(hdr.opt("countText"));
            if (d.commentsCountText.isEmpty()) d.commentsCountText = readRunsText(hdr.opt("titleText"));
        }
        String cp = findCreateCommentParams(resp);
        if (!cp.isEmpty() && d.createCommentParams.isEmpty()) d.createCommentParams = cp;

        List<CommentItem> parsed = new ArrayList<>();
        extractCommentsFromTree(resp, parsed);
        List<CommentItem> pinned = new ArrayList<>();
        List<CommentItem> normal = new ArrayList<>();
        for (CommentItem c : parsed) {
            boolean dup = false;
            for (CommentItem ex : d.comments) {
                if (!c.commentId.isEmpty() && c.commentId.equals(ex.commentId)) { dup = true; break; }
            }
            if (dup) continue;
            if (c.isPinned) pinned.add(c);
            else normal.add(c);
        }
        // Pinned comments always placed at the top before normal comments
        for (int i = pinned.size() - 1; i >= 0; i--) d.comments.add(0, pinned.get(i));
        d.comments.addAll(normal);
        d.commentsContinuation = extractContinuationAfterComments(resp);
    }

    private static String extractContinuationAfterComments(JSONObject resp) {
        JSONObject contItem = findFirstObject(resp, "continuationItemRenderer");
        if (contItem != null) {
            String tok = extractContinuation(contItem);
            if (!tok.isEmpty()) return tok;
        }
        return "";
    }

    private static void extractCommentsFromTree(Object node, List<CommentItem> out) {
        if (node == null) return;
        Map<String, JSONObject> entityComments = new LinkedHashMap<>();
        Map<String, JSONObject> toolbarStates = new LinkedHashMap<>();
        if (node instanceof JSONObject) {
            collectCommentEntityMutations((JSONObject) node, entityComments, toolbarStates);
        }
        walkCommentsTree(node, out, entityComments, toolbarStates);
        // If entity batch only returned comments without commentThreadRenderer wrappers
        if (out.isEmpty() && !entityComments.isEmpty()) {
            for (JSONObject payload : entityComments.values()) {
                CommentItem c = commentFromEntityPayload(payload, toolbarStates, null);
                if (c != null) addCommentUnique(out, c);
            }
        }
        sortPinnedCommentsFirst(out);
    }

    private static void collectCommentEntityMutations(Object node, Map<String, JSONObject> comments, Map<String, JSONObject> toolbars) {
        if (node == null) return;
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) collectCommentEntityMutations(a.opt(i), comments, toolbars);
            return;
        }
        if (!(node instanceof JSONObject)) return;
        JSONObject obj = (JSONObject) node;
        if (obj.has("payload") && obj.has("entityKey")) {
            String key = obj.optString("entityKey", "");
            JSONObject p = obj.optJSONObject("payload");
            if (p != null) {
                if (p.has("commentEntityPayload")) {
                    JSONObject cep = p.optJSONObject("commentEntityPayload");
                    if (cep != null && !key.isEmpty()) comments.put(key, cep);
                    String cid = cep != null && cep.optJSONObject("properties") != null
                        ? cep.optJSONObject("properties").optString("commentId", "") : "";
                    if (!cid.isEmpty()) comments.put(cid, cep);
                }
                if (p.has("engagementToolbarStateEntityPayload") && !key.isEmpty()) {
                    toolbars.put(key, p.optJSONObject("engagementToolbarStateEntityPayload"));
                }
            }
        }
        for (java.util.Iterator<String> it = obj.keys(); it.hasNext(); ) {
            collectCommentEntityMutations(obj.opt(it.next()), comments, toolbars);
        }
    }

    private static void walkCommentsTree(Object node, List<CommentItem> out,
                                         Map<String, JSONObject> entityComments, Map<String, JSONObject> toolbars) {
        if (node == null) return;
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) walkCommentsTree(a.opt(i), out, entityComments, toolbars);
            return;
        }
        if (!(node instanceof JSONObject)) return;
        JSONObject obj = (JSONObject) node;
        if (obj.has("commentThreadRenderer")) {
            JSONObject thr = obj.optJSONObject("commentThreadRenderer");
            if (thr != null) {
                CommentItem c = parseCommentThread(thr, entityComments, toolbars);
                if (c != null) addCommentUnique(out, c);
            }
            return;
        }
        if (obj.has("commentRenderer")) {
            CommentItem c = parseLegacyCommentRenderer(obj.optJSONObject("commentRenderer"));
            if (c != null) addCommentUnique(out, c);
            return;
        }
        if (obj.has("commentViewModel")) {
            CommentItem c = parseCommentViewModel(obj.optJSONObject("commentViewModel"), entityComments, toolbars);
            if (c != null) addCommentUnique(out, c);
            return;
        }
        for (java.util.Iterator<String> it = obj.keys(); it.hasNext(); ) {
            walkCommentsTree(obj.opt(it.next()), out, entityComments, toolbars);
        }
    }

    private static CommentItem parseCommentThread(JSONObject thr, Map<String, JSONObject> entityComments, Map<String, JSONObject> toolbars) {
        JSONObject cWrap = thr.optJSONObject("comment");
        CommentItem c = null;
        if (cWrap != null && cWrap.has("commentRenderer")) {
            c = parseLegacyCommentRenderer(cWrap.optJSONObject("commentRenderer"));
        } else if (thr.has("commentViewModel")) {
            JSONObject cvmWrap = thr.optJSONObject("commentViewModel");
            JSONObject cvm = cvmWrap != null && cvmWrap.has("commentViewModel")
                ? cvmWrap.optJSONObject("commentViewModel") : cvmWrap;
            c = parseCommentViewModel(cvm, entityComments, toolbars);
        }
        if (c == null) return null;
        JSONObject repliesWrap = findFirstObject(thr.optJSONObject("replies"), "commentRepliesRenderer");
        if (repliesWrap != null) {
            String rCont = extractContinuation(repliesWrap);
            if (!rCont.isEmpty()) c.repliesContinuation = rCont;
            if (c.replyCount == 0) {
                String moreTxt = readRunsText(repliesWrap.opt("viewReplies") != null
                    ? findFirstObject(repliesWrap.optJSONObject("viewReplies"), "text") : null);
                Matcher m = Pattern.compile("(\\d+)").matcher(moreTxt);
                if (m.find()) {
                    try { c.replyCount = Integer.parseInt(m.group(1)); } catch (Exception ignored) { }
                }
            }
        }
        return c;
    }

    private static CommentItem parseLegacyCommentRenderer(JSONObject cr) {
        if (cr == null) return null;
        CommentItem c = new CommentItem();
        c.commentId = cr.optString("commentId", "");
        c.authorName = readRunsText(cr.opt("authorText"));
        c.authorChannelId = extractBrowseId(cr.optJSONObject("authorEndpoint"));
        c.authorAvatar = pickBestThumb(cr.optJSONObject("authorThumbnail"));
        c.text = readRunsText(cr.opt("contentText"));
        c.publishedText = readRunsText(cr.opt("publishedTimeText"));
        c.likesText = readRunsText(cr.opt("voteCount"));
        if (c.likesText.isEmpty()) c.likesText = String.valueOf(cr.optInt("likeCount", 0));
        c.liked = "LIKE".equals(cr.optString("voteStatus", ""));
        c.disliked = "DISLIKE".equals(cr.optString("voteStatus", ""));
        c.isCreator = cr.optBoolean("authorIsChannelOwner", false);
        JSONArray badges = cr.optJSONArray("authorBadges");
        if (badges != null && badges.length() > 0) c.isVerified = true;
        c.replyCount = cr.optInt("replyCount", 0);
        c.isPinned = cr.has("pinnedCommentBadge") || readRunsText(cr.opt("pinnedCommentBadge")).length() > 0;
        JSONObject actionBar = cr.optJSONObject("actionButtons");
        if (actionBar != null) {
            JSONObject chBtn = findFirstObject(actionBar, "creatorHeartRenderer");
            if (chBtn != null) c.isHearted = chBtn.optBoolean("isHearted", false);
            JSONObject likeBtnObj = findFirstObject(actionBar, "likeButton");
            if (likeBtnObj != null) {
                c.likeActionParams = extractPerformActionParam(likeBtnObj.optJSONObject("serviceEndpoint"));
                if (c.likeActionParams.isEmpty()) {
                    JSONObject toggle = findFirstObject(likeBtnObj, "toggleButtonRenderer");
                    if (toggle != null) {
                        c.likeActionParams = extractPerformActionParam(toggle.optJSONObject("defaultServiceEndpoint"));
                        c.removeLikeActionParams = extractPerformActionParam(toggle.optJSONObject("toggledServiceEndpoint"));
                    }
                }
            }
            JSONObject dislikeBtnObj = findFirstObject(actionBar, "dislikeButton");
            if (dislikeBtnObj != null) {
                c.dislikeActionParams = extractPerformActionParam(dislikeBtnObj.optJSONObject("serviceEndpoint"));
                if (c.dislikeActionParams.isEmpty()) {
                    JSONObject toggle = findFirstObject(dislikeBtnObj, "toggleButtonRenderer");
                    if (toggle != null) {
                        c.dislikeActionParams = extractPerformActionParam(toggle.optJSONObject("defaultServiceEndpoint"));
                    }
                }
            }
            JSONObject rep = findFirstObject(actionBar, "createCommentReplyEndpoint");
            if (rep != null) c.createReplyParams = rep.optString("createReplyParams", "");
            if (c.createReplyParams.isEmpty()) {
                JSONObject dlg = findFirstObject(actionBar, "createCommentReplyDialogEndpoint");
                if (dlg != null) {
                    JSONObject inner = findFirstObject(dlg, "createCommentReplyEndpoint");
                    if (inner != null) c.createReplyParams = inner.optString("createReplyParams", "");
                }
            }
        }
        return c.text.isEmpty() ? null : c;
    }

    private static String extractPerformActionParam(JSONObject serviceEndpoint) {
        if (serviceEndpoint == null) return "";
        JSONObject p = serviceEndpoint.optJSONObject("performCommentActionEndpoint");
        if (p == null) return "";
        String action = p.optString("action", "");
        if (!action.isEmpty()) return action;
        JSONArray arr = p.optJSONArray("actions");
        if (arr != null && arr.length() > 0) return arr.optString(0, "");
        return "";
    }

    private static CommentItem parseCommentViewModel(JSONObject vm, Map<String, JSONObject> entityComments, Map<String, JSONObject> toolbars) {
        if (vm == null) return null;
        String key = vm.optString("commentKey", "");
        String cid = vm.optString("commentId", "");
        JSONObject payload = !key.isEmpty() ? entityComments.get(key) : null;
        if (payload == null && !cid.isEmpty()) payload = entityComments.get(cid);
        if (payload == null) return null;
        return commentFromEntityPayload(payload, toolbars, vm);
    }

    private static CommentItem commentFromEntityPayload(JSONObject payload, Map<String, JSONObject> toolbars, JSONObject vm) {
        if (payload == null) return null;
        CommentItem c = new CommentItem();
        JSONObject props = payload.optJSONObject("properties");
        if (props != null) {
            c.commentId = props.optString("commentId", "");
            c.text = readRunsText(props.opt("content"));
            c.publishedText = props.optString("publishedTime", "");
            c.replyCount = props.optInt("replyLevel", 0);
            try {
                Matcher m = Pattern.compile("\"createReplyParams\"\\s*:\\s*\"([^\"]+)\"").matcher(props.toString());
                if (m.find()) c.createReplyParams = m.group(1);
            } catch (Exception ignored) { }
        }
        if (c.commentId.isEmpty() && vm != null) c.commentId = vm.optString("commentId", "");
        JSONObject author = payload.optJSONObject("author");
        if (author != null) {
            c.authorName = author.optString("displayName", "");
            c.authorChannelId = author.optString("channelId", "");
            c.authorAvatar = author.optString("avatarThumbnailUrl", "");
            c.isCreator = author.optBoolean("isCreator", false);
            c.isVerified = author.optBoolean("isVerified", false) || author.optBoolean("isVerifiedArtist", false);
        }
        JSONObject toolbar = payload.optJSONObject("toolbar");
        if (toolbar != null) {
            c.likesText = toolbar.optString("likeCountNotliked", "");
            if (c.likesText.isEmpty()) c.likesText = toolbar.optString("likeCountLiked", "");
            String repStr = toolbar.optString("replyCount", "");
            if (!repStr.isEmpty()) {
                try { c.replyCount = Integer.parseInt(repStr.replaceAll("[^0-9]", "")); } catch (Exception ignored) { }
            }
            c.isHearted = !toolbar.optString("heartActiveTooltip", "").isEmpty()
                && toolbar.optBoolean("heartActive", false);
        }
        String tbKey = vm != null ? vm.optString("toolbarStateKey", "") : "";
        JSONObject tbState = !tbKey.isEmpty() ? toolbars.get(tbKey) : null;
        if (tbState != null) {
            if ("HEART_STATE_HEARTED".equals(tbState.optString("heartState", ""))) c.isHearted = true;
            String ls = tbState.optString("likeState", "");
            if ("TOOLBAR_LIKE_STATE_LIKED".equals(ls)) c.liked = true;
            if ("TOOLBAR_LIKE_STATE_DISLIKED".equals(ls)) c.disliked = true;
        }
        if (vm != null && c.likeActionParams.isEmpty()) {
            try {
                Matcher lm = Pattern.compile("\"performCommentActionEndpoint\"\\s*:\\s*\\{[^}]*\"action\"\\s*:\\s*\"([^\"]+)\"").matcher(payload.toString());
                if (lm.find()) c.likeActionParams = lm.group(1);
                if (lm.find()) c.dislikeActionParams = lm.group(1);
            } catch (Exception ignored) { }
        }
        if (vm != null && vm.has("pinnedText")) {
            String pt = vm.optString("pinnedText", "");
            if (!pt.isEmpty()) c.isPinned = true;
        }
        if (payload.has("pinnedText") && !payload.optString("pinnedText", "").isEmpty()) {
            c.isPinned = true;
        }
        if (vm != null && c.createReplyParams.isEmpty()) {
            JSONObject rep = findFirstObject(vm, "createCommentReplyEndpoint");
            if (rep != null) c.createReplyParams = rep.optString("createReplyParams", "");
        }
        return c.text.isEmpty() ? null : c;
    }

    private static void addCommentUnique(List<CommentItem> out, CommentItem c) {
        if (c == null || c.text.isEmpty()) return;
        for (CommentItem ex : out) {
            if (!c.commentId.isEmpty() && c.commentId.equals(ex.commentId)) return;
        }
        out.add(c);
    }

    private static void sortPinnedCommentsFirst(List<CommentItem> list) {
        if (list == null || list.size() <= 1) return;
        List<CommentItem> pinned = new ArrayList<>();
        List<CommentItem> rest = new ArrayList<>();
        for (CommentItem c : list) {
            if (c.isPinned) pinned.add(c);
            else rest.add(c);
        }
        list.clear();
        list.addAll(pinned);
        list.addAll(rest);
    }

    private static void extractPostsFromTree(Object node, List<CommunityPost> out, ChannelItem fallbackHdr) {
        if (node == null) return;
        if (node instanceof JSONArray) {
            JSONArray a = (JSONArray) node;
            for (int i = 0; i < a.length(); i++) extractPostsFromTree(a.opt(i), out, fallbackHdr);
            return;
        }
        if (!(node instanceof JSONObject)) return;
        JSONObject obj = (JSONObject) node;
        if (obj.has("backstagePostRenderer")) {
            CommunityPost p = parseBackstagePostRenderer(obj.optJSONObject("backstagePostRenderer"), fallbackHdr);
            if (p != null) addPostUnique(out, p);
            return;
        }
        if (obj.has("postRenderer")) {
            CommunityPost p = parseBackstagePostRenderer(obj.optJSONObject("postRenderer"), fallbackHdr);
            if (p != null) addPostUnique(out, p);
            return;
        }
        for (java.util.Iterator<String> it = obj.keys(); it.hasNext(); ) {
            extractPostsFromTree(obj.opt(it.next()), out, fallbackHdr);
        }
    }

    private static CommunityPost parseBackstagePostRenderer(JSONObject r, ChannelItem fallbackHdr) {
        if (r == null) return null;
        String pid = r.optString("postId", "");
        if (pid.isEmpty()) return null;
        CommunityPost p = new CommunityPost();
        p.postId = pid;
        p.channelName = readRunsText(r.opt("authorText"));
        p.channelId = extractBrowseId(r.optJSONObject("authorEndpoint"));
        p.channelAvatar = pickBestThumb(r.optJSONObject("authorThumbnail"));
        if (fallbackHdr != null) {
            if (p.channelName.isEmpty()) p.channelName = fallbackHdr.name;
            if (p.channelId.isEmpty()) p.channelId = fallbackHdr.channelId;
            if (p.channelAvatar.isEmpty()) p.channelAvatar = fallbackHdr.avatarUrl;
            p.channelHandle = fallbackHdr.handle;
        }
        p.publishedText = readRunsText(r.opt("publishedTimeText"));
        p.text = readRunsText(r.opt("contentText"));
        p.likesText = readRunsText(r.opt("voteCount"));
        p.isLiked = "LIKE".equals(r.optString("voteStatus", ""));

        JSONObject att = r.optJSONObject("backstageAttachment");
        if (att != null) {
            JSONObject imgR = findFirstObject(att, "backstageImageRenderer");
            if (imgR != null) p.imageUrl = pickBestThumb(imgR.optJSONObject("image"));
            JSONObject pollR = findFirstObject(att, "pollRenderer");
            if (pollR != null) {
                JSONArray chs = pollR.optJSONArray("choices");
                if (chs != null) {
                    for (int i = 0; i < chs.length(); i++) {
                        JSONObject ch = chs.optJSONObject(i);
                        if (ch == null) continue;
                        PollChoice pc = new PollChoice();
                        pc.text = readRunsText(ch.opt("text"));
                        pc.voteRatio = readRunsText(ch.opt("votePercentageIfSelected"));
                        if (pc.voteRatio.isEmpty()) pc.voteRatio = readRunsText(ch.opt("votePercentageIfNotSelected"));
                        pc.selected = ch.optBoolean("selected", false);
                        JSONObject vEp = findFirstObject(ch, "pollVoteEndpoint");
                        if (vEp != null) pc.voteParams = vEp.optString("params", "");
                        if (pc.voteParams.isEmpty()) {
                            JSONObject sEp = findFirstObject(ch.optJSONObject("selectServiceEndpoint"), "pollVoteEndpoint");
                            if (sEp != null) pc.voteParams = sEp.optString("params", "");
                        }
                        if (!pc.text.isEmpty()) p.pollChoices.add(pc);
                    }
                }
            }
        }
        JSONObject ab = r.optJSONObject("actionButtons");
        if (ab != null) {
            JSONObject commentBtn = findFirstObject(ab, "commentActionButtonsRenderer");
            if (commentBtn != null) {
                JSONObject btnR = findFirstObject(commentBtn, "buttonRenderer");
                if (btnR != null) {
                    p.commentsCountText = readRunsText(btnR.opt("text"));
                    p.commentsContinuation = extractContinuation(btnR);
                    p.createCommentParams = findCreateCommentParams(btnR);
                }
            }
        }
        if (p.text.isEmpty() && p.imageUrl.isEmpty() && p.pollChoices.isEmpty()) return null;
        return p;
    }

    private static void addPostUnique(List<CommunityPost> out, CommunityPost p) {
        if (p == null || p.postId.isEmpty()) return;
        for (CommunityPost ex : out) {
            if (p.postId.equals(ex.postId)) return;
        }
        out.add(p);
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
        c.setRequestProperty("Accept-Encoding", "gzip, deflate");
        if ("IOS".equals(clientTag)) {
            c.setRequestProperty("X-YouTube-Client-Name", "5");
            c.setRequestProperty("X-YouTube-Client-Version", "20.10.4");
        } else if ("ANDROID".equals(clientTag)) {
            c.setRequestProperty("X-YouTube-Client-Name", "3");
            c.setRequestProperty("X-YouTube-Client-Version", "19.29.37");
        } else if ("ANDROID_VR".equals(clientTag)) {
            c.setRequestProperty("X-YouTube-Client-Name", "28");
            c.setRequestProperty("X-YouTube-Client-Version", "1.62.27");
        } else if ("MWEB".equals(clientTag)) {
            c.setRequestProperty("X-YouTube-Client-Name", "2");
            c.setRequestProperty("X-YouTube-Client-Version", "2.20250219.01.00");
        } else if ("TVHTML5".equals(clientTag)) {
            c.setRequestProperty("X-YouTube-Client-Name", "7");
            c.setRequestProperty("X-YouTube-Client-Version", "7.20250219.16.00");
        } else if ("WEB_CREATOR".equals(clientTag)) {
            c.setRequestProperty("X-YouTube-Client-Name", "62");
            c.setRequestProperty("X-YouTube-Client-Version", "1.20250219.03.00");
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
        InputStream in = code >= 400 ? c.getErrorStream() : NetSpeedGuard.openDecodedStream(c);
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
        c.setRequestProperty("Accept-Encoding", "gzip, deflate");
        c.setRequestProperty("Accept-Language", defaultLangCode() + ",en;q=0.8");
        if (cookies != null && !cookies.isEmpty()) {
            c.setRequestProperty("Cookie", cookies);
            if (url.contains("youtube.com")) {
                String auth = sapisidHashHeader(cookies);
                if (!auth.isEmpty()) c.setRequestProperty("Authorization", auth);
                c.setRequestProperty("X-Goog-AuthUser", "0");
                c.setRequestProperty("X-Origin", YT_ORIGIN);
            }
        } else if (url.contains("youtube.com")) {
            c.setRequestProperty("Cookie", "CONSENT=YES+cb; SOCS=CAI");
        }
        int code = c.getResponseCode();
        if (code >= 400) throw new IOException("HTTP " + code);
        try (InputStream in = NetSpeedGuard.openDecodedStream(c)) {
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
        for (int i = 0; i < list.size(); i++) {
            StreamOption ex = list.get(i);
            boolean same = ex.isHls == so.isHls
                && ex.isAudioOnly == so.isAudioOnly
                && ex.height == so.height
                && ex.fps == so.fps
                && equalsIgnoreCaseSafe(ex.ext, so.ext)
                && equalsIgnoreCaseSafe(ex.audioLangCode, so.audioLangCode)
                && (!ex.isAudioOnly || equalsIgnoreCaseSafe(ex.audioTrackLabel, so.audioTrackLabel));
            if (same) {
                if ((so.verifiedHealthy && !ex.verifiedHealthy) || ex.url.equals(so.url)) {
                    list.set(i, so);
                }
                return;
            }
        }
        list.add(so);
    }

    private static boolean equalsIgnoreCaseSafe(String a, String b) {
        String sa = a == null ? "" : a;
        String sb = b == null ? "" : b;
        return sa.equalsIgnoreCase(sb);
    }

    private static String headersJsonForUa(String ua) {
        try {
            JSONObject h = new JSONObject().put("User-Agent", ua);
            if (!isNativeAppUa(ua)) {
                h.put("Origin", YT_ORIGIN).put("Referer", YT_ORIGIN + "/");
            }
            return h.toString();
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

    static final class RydVotes {
        final long likes;
        final long dislikes;
        final long fetchedAtMs;

        RydVotes(long likes, long dislikes, long fetchedAtMs) {
            this.likes = likes;
            this.dislikes = dislikes;
            this.fetchedAtMs = fetchedAtMs;
        }
    }

    private static final java.util.Map<String, RydVotes> RYD_CACHE = java.util.Collections.synchronizedMap(
        new java.util.LinkedHashMap<String, RydVotes>(64, 0.75f, true) {
            @Override protected boolean removeEldestEntry(java.util.Map.Entry<String, RydVotes> eldest) {
                return size() > 256;
            }
        }
    );

    static String formatCompactCount(long n) {
        if (n < 0) return "";
        return formatCount(n);
    }

    static String formatExactCount(long n) {
        if (n < 0) return "";
        return java.text.NumberFormat.getIntegerInstance(new Locale("es", "ES")).format(n);
    }

    /** Parses a Return YouTube Dislike JSON payload safely (unit-testable). */
    static RydVotes parseRydVotesJson(String json) {
        if (json == null || json.isEmpty()) return null;
        try {
            JSONObject obj = new JSONObject(json);
            if (!obj.has("dislikes") || obj.isNull("dislikes")) return null;
            long dislikes = Math.max(0L, obj.optLong("dislikes", -1L));
            long likes = obj.has("likes") && !obj.isNull("likes") ? Math.max(0L, obj.optLong("likes", -1L)) : -1L;
            if (dislikes < 0L) return null;
            return new RydVotes(likes, dislikes, System.currentTimeMillis());
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** Fetches real numeric dislike counts via Return YouTube Dislike API with 10-minute memory cache. */
    static RydVotes fetchDislikesRyd(String videoId) {
        if (videoId == null || videoId.trim().isEmpty()) return null;
        String id = videoId.trim();
        RydVotes cached = RYD_CACHE.get(id);
        if (cached != null && (System.currentTimeMillis() - cached.fetchedAtMs) < 600_000L) {
            return cached;
        }
        HttpURLConnection conn = null;
        try {
            String url = "https://returnyoutubedislikeapi.com/votes?videoId=" + java.net.URLEncoder.encode(id, "UTF-8");
            conn = (HttpURLConnection) new java.net.URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(5000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", WEB_UA);
            if (conn.getResponseCode() != 200) return cached;
            StringBuilder sb = new StringBuilder();
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                new java.io.InputStreamReader(conn.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null && sb.length() < 64_000) sb.append(line);
            }
            RydVotes parsed = parseRydVotesJson(sb.toString());
            if (parsed != null) {
                RYD_CACHE.put(id, parsed);
                return parsed;
            }
        } catch (Throwable ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return cached;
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
