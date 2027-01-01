package me.champdev.weblock;

import android.content.ContentValues;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.format.Formatter;
import android.util.Log;
import android.webkit.CookieManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.xml.parsers.DocumentBuilderFactory;

/**
 * NEXUS Turbo Download Manager (3x speed engine + universal format support).
 * Supports plain files in any container/audio format (MKV, MP4, WebM, TS, AVI, MOV, FLV, M4V, 3GP, M4A, MP3, etc.),
 * HLS playlists (with AES-128, fMP4 sidx seek indexing, separate multi-language audio tracks),
 * and DASH (.mpd) manifests (BaseURL, SegmentTemplate, SegmentTimeline, SegmentList).
 */
final class Downloads {
    static final String TAG = "Downloads";
    static final int DEFAULT_CONNS = 16, MAX_CONNS = 24, PARALLEL = 2;

    static int maxParallelDownloads() {
        return NexusVipEntitlements.maxDownloadThreads(App.app);
    }

    static long maxDownloadBytesPerSec() {
        return NexusVipEntitlements.maxDownloadBytesPerSec(App.app);
    }

    /** Thread-safe token bucket limiter shared across all download workers (Free: 50 MB/s, VIP: unlimited). */
    static final class BandwidthLimiter {
        private double availableBytes = -1.0;
        private long lastRefillNs = 0L;

        synchronized long reserveAndComputeDelayMs(int bytesRead, long maxBytesPerSec, long nowNs) {
            if (maxBytesPerSec <= 0L || bytesRead <= 0) {
                availableBytes = -1.0;
                lastRefillNs = 0L;
                return 0L;
            }
            double burstCap = Math.max(bytesRead, maxBytesPerSec / 5.0);
            if (lastRefillNs == 0L) {
                availableBytes = burstCap;
                lastRefillNs = nowNs;
            } else {
                long elapsedNs = Math.max(0L, nowNs - lastRefillNs);
                availableBytes = Math.min(burstCap, availableBytes + (elapsedNs * (double) maxBytesPerSec) / 1_000_000_000.0);
                lastRefillNs = nowNs;
            }
            availableBytes -= bytesRead;
            if (availableBytes >= 0.0) return 0L;
            double deficit = -availableBytes;
            long delayMs = (long) Math.ceil((deficit * 1000.0) / maxBytesPerSec);
            return Math.max(1L, Math.min(500L, delayMs));
        }

        synchronized void reset() {
            availableBytes = -1.0;
            lastRefillNs = 0L;
        }
    }

    static final BandwidthLimiter BANDWIDTH_LIMITER = new BandwidthLimiter();

    static void throttleDownloadBytes(int bytesRead, Item it) throws Stopped {
        if (bytesRead <= 0) return;
        long limit = maxDownloadBytesPerSec();
        if (limit <= 0L) return;
        long delayMs = BANDWIDTH_LIMITER.reserveAndComputeDelayMs(bytesRead, limit, System.nanoTime());
        if (delayMs <= 0L) return;
        long remaining = delayMs;
        while (remaining > 0L) {
            if (it != null && it.stop) throw new Stopped();
            long slice = Math.min(50L, remaining);
            try {
                Thread.sleep(slice);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new Stopped();
            }
            remaining -= slice;
        }
    }

    private static final String KNOWN_EXT_REGEX =
        "mp4|mkv|webm|flv|avi|mov|m4v|ts|m2ts|mts|3gp|ogv|mpg|mpeg|wmv|m4a|mp3|aac|flac|ogg|opus|wav";

    static final class Item {
        String id, name, url, audioUrl = "", headers = "{}", kind = "", status = "queued", error = "", ext = "", out = "", path = "", infoHash = "", category = "";
        String ytVideoId = "", audioTrackId = "", audioTrackLocale = "", audioTrackType = "", audioTrackLabel = "";
        String episodeKey = "";
        long total, done, created;
        int segs, segDone, episodeHint;
        int asegs, aSegDone;
        long aDone;
        long[] from = {}, pos = {}, to = {};
        long[] sizes = {};
        long pts0, sidxAt;
        int track, scale;
        int prefHeight;
        long prefBandwidth;
        boolean audioOnly;
        volatile boolean stop;
        volatile int conns;
        long speed, lastDone, lastAt;
        Thread thread;

        boolean isAudioItem() {
            if (audioOnly) return true;
            String e = ext == null ? "" : ext.toLowerCase(Locale.ROOT);
            return e.equals("mp3") || e.equals("m4a") || e.equals("aac") || e.equals("flac")
                || e.equals("ogg") || e.equals("opus") || e.equals("wav") || e.equals("mka");
        }

        long doneBytes() {
            if (!kind.equals("file")) return done + aDone;
            long s = 0;
            for (int i = 0; i < pos.length; i++) s += pos[i] - from[i];
            return s;
        }

        int percent() {
            if (kind.equals("torrent")) return status.equals("done") ? 100 : Math.min(99, Math.max(0, segDone));
            if (kind.equals("file")) return total > 0 ? (int) Math.min(100, doneBytes() * 100 / total) : 0;
            if (kind.equals("av")) return status.equals("done") ? 100 : (total > 0 ? (int) Math.min(99, doneBytes() * 100 / total) : 0);
            int all = segs + asegs;
            if (all <= 0) return total > 0 ? (int) Math.min(99, doneBytes() * 100 / total) : 0;
            int p = (segDone + aSegDone) * 100 / all;
            return asegs > 0 && !status.equals("done") ? Math.min(p, 99) : p;
        }

        boolean active() {
            return status.equals("running") || status.equals("queued");
        }
    }

    static final class Stopped extends IOException {
        Stopped() { super("stopped"); }
    }

    static final List<Item> items = new CopyOnWriteArrayList<>();
    static volatile int version;
    private static boolean loaded, ticking;
    private static int saveTick;
    private static final Handler ui = new Handler(Looper.getMainLooper());

    // ---- Settings ----

    static int connections() {
        return Math.max(1, Math.min(MAX_CONNS, App.prefs.getInt("dlConns", DEFAULT_CONNS)));
    }

    static String folder() {
        return App.prefs.getString("dlFolder", "Movies/NEXUS");
    }

    static String root() {
        return Environment.getExternalStorageDirectory().getAbsolutePath();
    }

    static String folderPath() {
        return root() + "/" + folder().replaceAll("^/+|/+$", "") + "/";
    }

    // ---- List persistence ----

    static synchronized List<Item> list() {
        if (!loaded) {
            loaded = true;
            try {
                JSONArray a = new JSONArray(App.prefs.getString("downloads", "[]"));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.getJSONObject(i);
                    Item it = new Item();
                    it.id = o.getString("id");
                    it.name = o.getString("name");
                    it.url = o.getString("url");
                    it.headers = o.optString("headers", "{}");
                    it.kind = o.optString("kind");
                    it.status = o.optString("status");
                    it.error = o.optString("error");
                    it.ext = o.optString("ext");
                    it.out = o.optString("out");
                    it.path = o.optString("path");
                    it.infoHash = o.optString("infoHash");
                    it.audioUrl = o.optString("audioUrl");
                    it.episodeHint = o.optInt("epHint");
                    it.total = o.optLong("total");
                    it.done = o.optLong("done");
                    it.created = o.optLong("created");
                    it.segs = o.optInt("segs");
                    it.segDone = o.optInt("segDone");
                    it.asegs = o.optInt("asegs");
                    it.aSegDone = o.optInt("aSegDone");
                    it.aDone = o.optLong("aDone");
                    it.from = longs(o.optJSONArray("from"));
                    it.pos = longs(o.optJSONArray("pos"));
                    it.to = longs(o.optJSONArray("to"));
                    it.sizes = longs(o.optJSONArray("sizes"));
                    it.pts0 = o.optLong("pts0");
                    it.sidxAt = o.optLong("sidxAt");
                    it.track = o.optInt("track");
                    it.scale = o.optInt("scale");
                    it.prefHeight = o.optInt("prefH");
                    it.prefBandwidth = o.optLong("prefBw");
                    it.audioOnly = o.optBoolean("audioOnly", false);
                    it.category = o.optString("category", "");
                    it.ytVideoId = o.optString("ytVideoId", "");
                    it.audioTrackId = o.optString("audioTrackId", "");
                    it.audioTrackLocale = o.optString("audioTrackLocale", "");
                    it.audioTrackType = o.optString("audioTrackType", "");
                    it.audioTrackLabel = o.optString("audioTrackLabel", "");
                    it.episodeKey = o.optString("episodeKey", "");
                    if (it.active()) it.status = "paused";
                    items.add(it);
                }
            } catch (JSONException ignored) { }
        }
        return items;
    }

    private static long[] longs(JSONArray a) {
        long[] out = new long[a == null ? 0 : a.length()];
        for (int i = 0; i < out.length; i++) out[i] = a.optLong(i);
        return out;
    }

    private static JSONArray array(long[] v) {
        JSONArray a = new JSONArray();
        for (long x : v) a.put(x);
        return a;
    }

    static synchronized void save() {
        JSONArray a = new JSONArray();
        try {
            for (Item it : items) {
                a.put(new JSONObject().put("id", it.id).put("name", it.name).put("url", it.url).put("headers", it.headers).put("kind", it.kind)
                    .put("status", it.status).put("error", it.error).put("ext", it.ext).put("out", it.out).put("path", it.path)
                    .put("infoHash", it.infoHash).put("audioUrl", it.audioUrl).put("epHint", it.episodeHint).put("total", it.total).put("done", it.done)
                    .put("created", it.created).put("segs", it.segs).put("segDone", it.segDone).put("asegs", it.asegs).put("aSegDone", it.aSegDone).put("aDone", it.aDone)
                    .put("from", array(it.from)).put("pos", array(it.pos)).put("to", array(it.to))
                    .put("sizes", array(it.sizes)).put("pts0", it.pts0).put("sidxAt", it.sidxAt).put("track", it.track).put("scale", it.scale)
                    .put("prefH", it.prefHeight).put("prefBw", it.prefBandwidth).put("audioOnly", it.audioOnly)
                    .put("category", it.category == null ? "" : it.category)
                    .put("ytVideoId", it.ytVideoId == null ? "" : it.ytVideoId)
                    .put("audioTrackId", it.audioTrackId == null ? "" : it.audioTrackId)
                    .put("audioTrackLocale", it.audioTrackLocale == null ? "" : it.audioTrackLocale)
                    .put("audioTrackType", it.audioTrackType == null ? "" : it.audioTrackType)
                    .put("audioTrackLabel", it.audioTrackLabel == null ? "" : it.audioTrackLabel)
                    .put("episodeKey", it.episodeKey == null ? "" : it.episodeKey));
            }
        } catch (JSONException ignored) { }
        App.prefs.edit().putString("downloads", a.toString()).apply();
    }

    static final String CAT_YOUTUBE = "youtube";
    static final String CAT_SUBTITLES = "subtitles";
    static final String CAT_MEDIA = "media";
    static final String CAT_MANGA = "manga";
    static final String CAT_MUSIC = "music";
    static final String CAT_OTHER = "other";

    static final String[] SECTION_ORDER = {
        CAT_YOUTUBE,
        CAT_SUBTITLES,
        CAT_MEDIA,
        CAT_MANGA,
        CAT_MUSIC,
        CAT_OTHER
    };

    static String sectionLabel(String cat) {
        if (CAT_YOUTUBE.equals(cat)) return "▶ Nexus-Tube";
        if (CAT_SUBTITLES.equals(cat)) return "💬 Subtítulos";
        if (CAT_MEDIA.equals(cat)) return "🎬 Movies, Series, Animes...";
        if (CAT_MANGA.equals(cat)) return "📚 Mangas";
        if (CAT_MUSIC.equals(cat)) return "🎵 Música / Audio";
        return "📁 Otros";
    }

    static String classifyCategory(Item it) {
        if (it == null) return CAT_OTHER;
        String explicit = it.category == null ? "" : it.category.trim().toLowerCase(Locale.ROOT);
        if (CAT_YOUTUBE.equals(explicit) || CAT_SUBTITLES.equals(explicit)
            || CAT_MEDIA.equals(explicit) || CAT_MANGA.equals(explicit)
            || CAT_MUSIC.equals(explicit) || CAT_OTHER.equals(explicit)) {
            return explicit;
        }
        String e = it.ext == null ? "" : it.ext.trim().toLowerCase(Locale.ROOT);
        String n = it.name == null ? "" : it.name.toLowerCase(Locale.ROOT);
        String u = it.url == null ? "" : it.url.toLowerCase(Locale.ROOT);
        String h = it.headers == null ? "" : it.headers.toLowerCase(Locale.ROOT);
        String p = it.path == null ? "" : it.path.toLowerCase(Locale.ROOT);
        if (e.equals("srt") || e.equals("vtt") || e.equals("ass") || e.equals("ssa")
            || e.equals("sub") || e.equals("lrc") || n.endsWith("_subs")) {
            return CAT_SUBTITLES;
        }
        if (e.equals("cbz") || e.equals("cbr") || e.equals("pdf") || e.equals("epub")
            || "manga".equalsIgnoreCase(it.kind)
            || p.contains("/manga") || p.contains("/mangas")
            || n.contains("manga") || n.contains("manhwa") || n.contains("manhua") || n.contains("comic")) {
            return CAT_MANGA;
        }
        if (u.contains("googlevideo.com") || u.contains("youtube.com") || u.contains("youtu.be")
            || u.contains("invidious") || u.contains("piped") || h.contains("youtube.com")
            || n.startsWith("youtube_") || n.contains("[youtube]")) {
            return CAT_YOUTUBE;
        }
        if (it.isAudioItem()) {
            return CAT_MUSIC;
        }
        if (e.equals("mp4") || e.equals("mkv") || e.equals("webm") || e.equals("avi")
            || e.equals("mov") || e.equals("ts") || e.equals("m2ts") || e.equals("mts")
            || e.equals("flv") || e.equals("m4v") || e.equals("3gp") || e.equals("ogv")
            || e.equals("mpg") || e.equals("mpeg") || e.equals("wmv")
            || "hls".equals(it.kind) || "dash".equals(it.kind) || "av".equals(it.kind) || "torrent".equals(it.kind)) {
            return CAT_MEDIA;
        }
        return CAT_OTHER;
    }

    static long effectiveTimestampMs(Item it) {
        if (it == null) return 0L;
        if (it.created > 0L) return it.created;
        try {
            if (it.out != null && !it.out.isEmpty() && !it.out.startsWith("content://")) {
                File f = new File(it.out);
                if (f.exists()) return f.lastModified();
            }
        } catch (Throwable ignored) { }
        return 0L;
    }

    static java.util.List<Item> sortNewestFirst(java.util.List<Item> source) {
        java.util.ArrayList<Item> copy = new java.util.ArrayList<>(source);
        copy.sort((a, b) -> {
            int cmp = Long.compare(effectiveTimestampMs(b), effectiveTimestampMs(a));
            if (cmp != 0) return cmp;
            String an = a.name == null ? "" : a.name;
            String bn = b.name == null ? "" : b.name;
            return an.compareToIgnoreCase(bn);
        });
        return copy;
    }

    static int active() {
        int n = 0;
        for (Item it : list()) if (it.active()) n++;
        return n;
    }

    // ---- Stream planning & format detection ----

    static final class Plan {
        static final class QualityOption {
            String label = "";
            int height;
            long bandwidth;
            long sizeBytes;
            String ext = "mp4";
        }

        String ext = "mp4";
        String kind = "";   // "file", "hls", "dash"
        int height;
        long total;
        boolean audioOnly;
        final List<QualityOption> qualities = new ArrayList<>();
        int selectedQuality;
    }

    /** Formats bytes into B, KB, MB, or GB cleanly for download quality selectors and dialogs. */
    static String formatSize(long bytes) {
        if (bytes <= 0L) return "";
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) {
            double kb = bytes / 1024.0;
            return kb < 100.0
                ? String.format(Locale.US, "%.1f KB", kb)
                : Math.round(kb) + " KB";
        }
        if (bytes < 1024L * 1024L * 1024L) {
            double mb = bytes / (1024.0 * 1024.0);
            return mb < 100.0
                ? String.format(Locale.US, "%.1f MB", mb)
                : String.format(Locale.US, "%.0f MB", mb);
        }
        double gb = bytes / (1024.0 * 1024.0 * 1024.0);
        return String.format(Locale.US, "%.2f GB", gb);
    }

    /** Sums #EXTINF segment durations inside a media HLS playlist (.m3u8) cleanly. */
    static double parseHlsDurationSeconds(String mediaPlaylistText) {
        if (mediaPlaylistText == null || mediaPlaylistText.isEmpty()) return 0.0;
        double sum = 0.0;
        for (String raw : mediaPlaylistText.split("\\r?\\n")) {
            String l = raw.trim();
            if (!l.startsWith("#EXTINF:")) continue;
            String d = l.substring(8);
            int comma = d.indexOf(',');
            try {
                double sec = Double.parseDouble((comma >= 0 ? d.substring(0, comma) : d).trim());
                if (sec > 0 && Double.isFinite(sec)) sum += sec;
            } catch (NumberFormatException ignored) { }
        }
        return sum;
    }

    /** Fast Content-Length probe (Range: bytes=0-0) without downloading media payload. */
    static long probeContentLength(String url, String headersJson) {
        if (url == null || !url.toLowerCase(Locale.ROOT).startsWith("http")) return 0L;
        HttpURLConnection c = null;
        try {
            Item dummy = new Item();
            dummy.url = url;
            dummy.headers = (headersJson == null || headersJson.isEmpty()) ? "{}" : headersJson;
            c = connect(dummy, url, 0, 0);
            int code = c.getResponseCode();
            if (code == 200 || code == 206) {
                long len = parseTotalLength(c, code);
                if (len > 0) return len;
            }
        } catch (Throwable ignored) {
        } finally {
            if (c != null) try { c.disconnect(); } catch (Throwable ignored) { }
        }
        return 0L;
    }

    /** Inspects headers + playlist + magic bytes for ANY site, addon, or container format before confirming. Call off main thread. */
    static Plan plan(String url, String headers, boolean dash) {
        Plan p = new Plan();
        String urlExt = extFromUrl(url);
        if (!urlExt.isEmpty() && !urlExt.equals("m3u8") && !urlExt.equals("mpd")) {
            p.ext = urlExt;
            p.kind = "file";
            // Still probe quickly when size/content-disposition isn't clear from URL, capped at 16KB
        } else {
            p.ext = expectedExt(url, dash);
            p.kind = dash || isMpdUrl(url) ? "dash" : isM3u8Url(url) ? "hls" : "";
        }

        Item look = new Item();
        look.url = url;
        look.headers = headers == null || headers.isEmpty() ? "{}" : headers;
        HttpURLConnection c = null;
        try {
            c = connect(look, url, 0, 65535);
            int code = c.getResponseCode();
            if (code == 200 || code == 206) {
                long len = parseTotalLength(c, code);
                if (len > 0) p.total = len;

                String ct = lower(c.getContentType());
                String cdExt = extFromContentDisposition(c.getHeaderField("Content-Disposition"));
                String ctExt = extFromMime(ct);

                byte[] head = readHead(c, 65536);
                String text = seemsText(ct, head) ? new String(head, StandardCharsets.UTF_8).replace("\uFEFF", "").trim() : "";

                if (text.startsWith("#EXTM3U") || ct.contains("mpegurl")) {
                    p.kind = "hls";
                    if (text.length() >= 65500) {
                        text = fetchText(look, url);
                    }
                    p.ext = "ts";
                    if (text.contains("#EXT-X-STREAM-INF")) {
                        List<String[]> variants = allVariants(text);
                        String fallbackExt = "ts";
                        double hlsDurationSec = 0.0;
                        boolean checkedFirstVariant = false;
                        for (String[] v : variants) {
                            int vh = 0;
                            long vbw = 0;
                            try { vh = Integer.parseInt(v[1]); } catch (NumberFormatException ignored) { }
                            try { vbw = Long.parseLong(v[3]); } catch (NumberFormatException ignored) { }
                            boolean hasAudioGroup = audioUri(text, v[2]) != null;
                            String vExt = hasAudioGroup ? "mp4" : "ts";
                            if (!checkedFirstVariant) {
                                checkedFirstVariant = true;
                                try {
                                    String subTxt = fetchText(look, resolve(url, v[0]));
                                    hlsDurationSec = parseHlsDurationSeconds(subTxt);
                                    if (!hasAudioGroup && subTxt.contains("#EXT-X-MAP:")) {
                                        vExt = "mp4";
                                    }
                                    fallbackExt = vExt;
                                } catch (Exception ignored) { }
                            } else if (!hasAudioGroup) {
                                vExt = fallbackExt;
                            }
                            Plan.QualityOption qo = new Plan.QualityOption();
                            qo.height = vh;
                            qo.bandwidth = vbw;
                            qo.ext = vExt;
                            if (vbw > 0 && hlsDurationSec > 0) {
                                qo.sizeBytes = Math.round((vbw / 8.0) * hlsDurationSec);
                            }
                            String kbps = vbw > 0 ? " · " + Math.max(1, vbw / 1000) + " kbps" : "";
                            String sz = qo.sizeBytes > 0 ? " · ~" + formatSize(qo.sizeBytes) : "";
                            qo.label = (vh > 0 ? vh + "p" : App.t(R.string.dl_quality_auto)) + sz + kbps;
                            p.qualities.add(qo);
                        }
                        if (!p.qualities.isEmpty()) {
                            int pickIdx = 0;
                            if (!NexusVipEntitlements.isVipUnlocked(App.app)) {
                                for (int qi = 0; qi < p.qualities.size(); qi++) {
                                    int qh = p.qualities.get(qi).height;
                                    if (qh > 0 && qh <= NexusVipEntitlements.FREE_MAX_VIDEO_HEIGHT) {
                                        pickIdx = qi;
                                        break;
                                    }
                                }
                            }
                            Plan.QualityOption top = p.qualities.get(pickIdx);
                            p.height = top.height;
                            p.ext = top.ext;
                            if (top.sizeBytes > 0) p.total = top.sizeBytes;
                            p.selectedQuality = pickIdx;
                            return p;
                        }
                    }
                    if (text.contains("#EXT-X-MAP:")) p.ext = "mp4";
                    if (p.total <= 0) {
                        double dur = parseHlsDurationSeconds(text);
                        if (dur > 0) {
                            long bw = 0;
                            try { bw = Long.parseLong(String.valueOf(attr(text, "BANDWIDTH")).trim()); } catch (NumberFormatException ignored) { }
                            if (bw > 0) p.total = Math.round((bw / 8.0) * dur);
                        }
                    }
                    return p;
                }

                if (dash || ct.contains("dash+xml") || text.contains("<MPD")) {
                    p.kind = "dash";
                    if (text.isEmpty() || text.length() >= 65500 || !text.contains("</MPD>")) {
                        text = fetchText(look, url);
                    }
                    DashPlan dp = parseDash(url, text, 0, 0);
                    if (dp != null) {
                        p.height = dp.height;
                        p.ext = dp.ext;
                        int audioBw = dp.audio != null ? Math.max(0, dp.audio.bandwidth) : 0;
                        for (DashTrack dt : dp.videos) {
                            Plan.QualityOption qo = new Plan.QualityOption();
                            qo.height = dt.height;
                            qo.bandwidth = dt.bandwidth;
                            qo.ext = dt.mime.contains("webm") ? "webm" : "mp4";
                            if ((dt.bandwidth + audioBw) > 0 && dp.durationSec > 0) {
                                qo.sizeBytes = Math.round(((dt.bandwidth + audioBw) / 8.0) * dp.durationSec);
                            }
                            String kbps = dt.bandwidth > 0 ? " · " + Math.max(1, dt.bandwidth / 1000) + " kbps" : "";
                            String sz = qo.sizeBytes > 0 ? " · ~" + formatSize(qo.sizeBytes) : "";
                            qo.label = (dt.height > 0 ? dt.height + "p" : App.t(R.string.dl_quality_auto)) + sz + kbps;
                            p.qualities.add(qo);
                        }
                        if (!p.qualities.isEmpty()) {
                            int pickIdx = 0;
                            if (!NexusVipEntitlements.isVipUnlocked(App.app)) {
                                for (int qi = 0; qi < p.qualities.size(); qi++) {
                                    int qh = p.qualities.get(qi).height;
                                    if (qh > 0 && qh <= NexusVipEntitlements.FREE_MAX_VIDEO_HEIGHT) {
                                        pickIdx = qi;
                                        break;
                                    }
                                }
                            }
                            Plan.QualityOption top = p.qualities.get(pickIdx);
                            p.height = top.height;
                            p.ext = top.ext;
                            if (top.sizeBytes > 0) p.total = top.sizeBytes;
                            p.selectedQuality = pickIdx;
                        }
                    } else {
                        p.ext = "mp4";
                    }
                    return p;
                }

                // Direct binary media file (MKV, MP4, WebM, AVI, MOV, FLV, TS, audio, etc.)
                p.kind = "file";
                String magicExt = extFromMagicBytes(head);
                if (!cdExt.isEmpty()) p.ext = cdExt;
                else if (!ctExt.isEmpty()) p.ext = ctExt;
                else if (!magicExt.isEmpty()) p.ext = magicExt;
                else if (!urlExt.isEmpty() && !urlExt.equals("m3u8") && !urlExt.equals("mpd")) p.ext = urlExt;
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "plan " + url, e);
        } finally {
            if (c != null) c.disconnect();
        }
        if (p.kind.isEmpty()) {
            p.kind = dash || isMpdUrl(url) ? "dash" : isM3u8Url(url) ? "hls" : "file";
        }
        return p;
    }

    static String fileBase(String name, int height) {
        String base = name == null ? "" : name.replaceAll("['\u2019`]", "").replaceAll("[^\\p{L}\\p{N}]+", ".").replaceAll("^\\.+|\\.+$", "");
        if (base.length() > 110) base = base.substring(0, 110).replaceAll("\\.+$", "");
        if (base.isEmpty()) base = "video";
        return base + (height > 0 ? "." + height + "p" : "") + ".NEXUS";
    }

    /** Adds the stream to the queue and starts it immediately up to PARALLEL workers. */
    static Item enqueue(String url, String headers, String name, boolean dash, Plan plan) {
        list();
        Item it = new Item();
        it.id = Long.toString(System.nanoTime(), 36);
        it.name = safeName(name);
        it.ext = plan != null && !plan.ext.isEmpty() ? plan.ext : expectedExt(url, dash);
        it.url = url;
        it.headers = headers == null || headers.isEmpty() ? "{}" : headers;
        it.created = System.currentTimeMillis();
        if (plan != null) {
            it.audioOnly = plan.audioOnly;
            if (plan.total > 0) it.total = plan.total;
            if (!plan.qualities.isEmpty() && plan.selectedQuality >= 0 && plan.selectedQuality < plan.qualities.size()) {
                Plan.QualityOption qo = plan.qualities.get(plan.selectedQuality);
                it.prefHeight = qo.height;
                it.prefBandwidth = qo.bandwidth;
            } else if (plan.height > 0) {
                it.prefHeight = plan.height;
            }
        }
        if (plan != null && !plan.kind.isEmpty()) {
            it.kind = plan.kind;
        } else if (dash || isMpdUrl(url)) {
            it.kind = "dash";
        } else if (isM3u8Url(url)) {
            it.kind = "hls";
        } else {
            it.kind = "file";
        }
        items.add(0, it);
        version++;
        save();
        pump();
        LevelsRewards.recordStat("downloads", 1);
        Profiles.awardXp(20, false);
        return it;
    }

    /** Enqueues a direct episode download tagged with episodeKey so episode rows can track live state. */
    static Item enqueueWithEpisodeKey(String episodeKey, String url, String headers, String name, boolean dash, Plan plan) {
        Item it = enqueue(url, headers, name, dash, plan);
        if (episodeKey != null && !episodeKey.trim().isEmpty()) {
            it.episodeKey = episodeKey.trim();
            save();
        }
        return it;
    }

    /** Returns the most recent download item matching episodeKey, or null. */
    static Item findByEpisodeKey(String episodeKey) {
        if (episodeKey == null || episodeKey.trim().isEmpty()) return null;
        String k = episodeKey.trim();
        for (Item it : list()) {
            if (k.equals(it.episodeKey)) return it;
        }
        return null;
    }

    /** Pauses all running or queued downloads (used by notification Cancel action). */
    static void pauseAll() {
        boolean changed = false;
        for (Item it : list()) {
            if (it.status.equals("running") || it.status.equals("queued")) {
                it.stop = true;
                if (it.status.equals("queued")) it.status = "paused";
                changed = true;
            }
        }
        if (changed) {
            version++;
            save();
        }
    }

    /** Fetches a manifest body using Downloads.connect() so Referer/Origin/User-Agent/Cookie headers match. */
    static String fetchManifestText(String url, String headersJson) {
        if (url == null || url.trim().isEmpty()) return null;
        Item look = new Item();
        look.url = url.trim();
        look.headers = (headersJson == null || headersJson.isEmpty()) ? "{}" : headersJson;
        HttpURLConnection c = null;
        try {
            c = connect(look, look.url, -1, -1);
            int code = c.getResponseCode();
            if (code != 200 && code != 206) return null;
            byte[] data = readHead(c, 512 * 1024);
            return new String(data, StandardCharsets.UTF_8);
        } catch (Throwable ignored) {
            return null;
        } finally {
            if (c != null) c.disconnect();
        }
    }

    /** Queues a dual-stream (separate HD video + M4A/Opus audio) download and muxes them into one MP4/WebM file. */
    static Item enqueueAv(String videoUrl, String audioUrl, String headers, String name, int height, String ext) {
        if (audioUrl == null || audioUrl.isEmpty()) {
            Plan p = new Plan();
            p.kind = "file";
            p.ext = (ext == null || ext.isEmpty()) ? "mp4" : ext;
            p.height = height;
            return enqueue(videoUrl, headers, name, false, p);
        }
        list();
        Item it = new Item();
        it.id = Long.toString(System.nanoTime(), 36);
        it.name = safeName(name);
        it.kind = "av";
        it.ext = (ext == null || ext.isEmpty()) ? "mp4" : ext;
        it.url = videoUrl;
        it.audioUrl = audioUrl;
        it.headers = headers == null || headers.isEmpty() ? "{}" : headers;
        it.prefHeight = height;
        it.created = System.currentTimeMillis();
        items.add(0, it);
        version++;
        save();
        pump();
        LevelsRewards.recordStat("downloads", 1);
        Profiles.awardXp(20, false);
        return it;
    }

    static Item findTorrent(String magnetOrUrl, String infoHash) {
        String normHash = infoHash != null && !infoHash.isEmpty()
            ? infoHash.trim().toLowerCase(Locale.ROOT)
            : TorrentEngine.extractHash(magnetOrUrl);
        for (Item it : list()) {
            if (!"torrent".equals(it.kind)) continue;
            if (!normHash.isEmpty() && normHash.equalsIgnoreCase(it.infoHash)) return it;
            if (magnetOrUrl != null && !magnetOrUrl.isEmpty() && magnetOrUrl.equals(it.url)) return it;
        }
        return null;
    }

    static Item findById(String id) {
        if (id == null || id.isEmpty()) return null;
        for (Item it : list()) if (id.equals(it.id)) return it;
        return null;
    }

    /** Queues a P2P torrent (magnet or .torrent URL) for in-app local download so the user can watch it natively once complete. */
    static Item enqueueTorrent(String name, String magnetOrUrl, String infoHash, int episodeHint) {
        Item existing = findTorrent(magnetOrUrl, infoHash);
        if (existing != null) {
            if (existing.status.equals("paused") || existing.status.equals("failed")) resume(existing);
            return existing;
        }
        list();
        Item it = new Item();
        it.id = Long.toString(System.nanoTime(), 36);
        it.name = safeName(name);
        it.kind = "torrent";
        it.ext = "mkv";
        it.segs = 100;
        it.episodeHint = episodeHint;
        String hash = infoHash != null && !infoHash.isEmpty() ? infoHash.trim().toLowerCase(Locale.ROOT) : TorrentEngine.extractHash(magnetOrUrl);
        it.infoHash = hash;
        String uri = magnetOrUrl == null ? "" : magnetOrUrl.trim();
        if (uri.isEmpty() && !hash.isEmpty()) uri = "magnet:?xt=urn:btih:" + hash + "&dn=" + Uri.encode(it.name);
        it.url = uri.startsWith("magnet:") ? TorrentEngine.ensureTrackers(uri) : uri;
        it.created = System.currentTimeMillis();
        items.add(0, it);
        version++;
        save();
        pump();
        LevelsRewards.recordStat("downloads", 1);
        Profiles.awardXp(20, false);
        return it;
    }

    static void pause(Item it) {
        it.stop = true;
        if (it.status.equals("queued")) it.status = "paused";
        version++;
        save();
    }

    static void resume(Item it) {
        if (!it.status.equals("paused") && !it.status.equals("failed")) return;
        // If a previous run stalled because the server rejected Range or temp files vanished, reset safely so Resume progresses
        String prevErr = it.error == null ? "" : it.error;
        if ("file".equals(it.kind) && prevErr.contains("no permite reanudar")) {
            it.pos = null;
            it.to = null;
            it.done = 0L;
        } else if ("hls".equals(it.kind) || "dash".equals(it.kind)) {
            File vf = tmp(it, "v");
            boolean outOk = it.out != null && !it.out.isEmpty() && !it.out.startsWith("content://") && new File(it.out).length() > 0;
            if (it.segDone > 0 && !outOk && (!vf.exists() || vf.length() == 0)) {
                it.segDone = 0;
                it.done = 0L;
            }
            if (it.aSegDone > 0) {
                File af = tmp(it, "a");
                if (!af.exists() || af.length() == 0) {
                    it.aSegDone = 0;
                    it.aDone = 0L;
                }
            }
        } else if ("av".equals(it.kind)) {
            // av() uses temp files; if already done downloading video+audio and merge failed, retry merge cleanly
            File vf = tmp(it, "v");
            if (it.total > 0 && (!vf.exists() || vf.length() == 0)) {
                it.done = 0L;
                it.aDone = 0L;
            }
        }
        it.stop = false;
        it.error = "";
        it.status = "queued";
        version++;
        save();
        pump();
    }

    static void applyYouTubeAudioMeta(Item it, String ytVideoId, String trackId, String locale, String trackType, String label) {
        if (it == null) return;
        it.ytVideoId = ytVideoId == null ? "" : ytVideoId.trim();
        it.audioTrackId = trackId == null ? "" : trackId.trim();
        it.audioTrackLocale = locale == null ? "" : locale.trim();
        it.audioTrackType = trackType == null ? "" : trackType.trim().toUpperCase(Locale.ROOT);
        it.audioTrackLabel = label == null ? "" : label.trim();
    }

    static void remove(Item it, boolean deleteFile) {
        it.stop = true;
        items.remove(it);
        version++;
        save();
        if (deleteFile) App.io.execute(() -> {
            try { if (it.thread != null) it.thread.join(4000); } catch (InterruptedException ignored) { }
            Sink.delete(it);
        });
        pump();
    }

    static void pump() {
        int running = 0;
        int maxParallel = maxParallelDownloads();
        for (Item it : list()) if (it.status.equals("running")) running++;
        for (Item it : list()) {
            if (running >= maxParallel) break;
            if (!it.status.equals("queued")) continue;
            it.status = "running";
            it.stop = false;
            it.lastDone = it.doneBytes();
            it.lastAt = SystemClock.elapsedRealtime();
            running++;
            version++;
            DownloadService.start(App.app);
            it.thread = new Thread(() -> run(it), "download-" + it.id);
            it.thread.setPriority(Math.min(Thread.MAX_PRIORITY, Thread.MAX_PRIORITY - 1));
            it.thread.start();
        }
        if (running > 0 && !ticking) { ticking = true; ui.postDelayed(Downloads::tick, 900); }
    }

    /** Updates download speeds and builds a clear notification with anime name, speed and percentage. */
    private static void tick() {
        long now = SystemClock.elapsedRealtime();
        int running = 0, pctSum = 0;
        long totalSpeed = 0;
        Item primary = null;
        StringBuilder details = new StringBuilder();
        for (Item it : items) {
            if (!it.status.equals("running")) continue;
            long d = it.doneBytes();
            long dt = Math.max(1, now - it.lastAt);
            if (!it.kind.equals("torrent")) {
                long instant = Math.max(0, (d - it.lastDone) * 1000 / dt);
                it.speed = it.speed == 0 ? instant : (it.speed + instant * 2) / 3;
            }
            it.lastDone = d;
            it.lastAt = now;
            if (primary == null) primary = it;
            running++;
            totalSpeed += it.speed;
            int p = it.percent();
            pctSum += p;
            if (details.length() > 0) details.append('\n');
            details.append(it.name)
                .append("  ·  ").append(p).append("%")
                .append("  ·  ").append(Formatter.formatFileSize(App.app, it.speed)).append("/s");
        }
        if (running == 0) { ticking = false; return; }
        save();
        saveTick++;
        int pct = pctSum / running;
        String rate = Formatter.formatFileSize(App.app, totalSpeed) + "/s";
        String title = running == 1 && primary != null
            ? primary.name + " (" + pct + "%)"
            : (primary != null ? primary.name : App.t(R.string.dl_title)) + " (+" + (running - 1) + ")";
        String text;
        if (running == 1 && primary != null) {
            String doneStr = Formatter.formatFileSize(App.app, primary.doneBytes());
            String totStr = primary.total > 0 ? " / " + Formatter.formatFileSize(App.app, primary.total) : "";
            text = pct + "%  ·  " + rate + "  ·  " + doneStr + totStr;
        } else {
            text = pct + "%  ·  " + rate + "  ·  " + App.t(R.string.dl_notify_many, running);
        }
        DownloadService.update(pct, title, text, rate, details.toString());
        ui.postDelayed(Downloads::tick, 1000);
    }

    private static void run(Item it) {
        try {
            // PR #13883 fix: if a paused/failed YouTube download had an explicit audio track selected,
            // verify/refresh its URL while strictly preserving audioTrackId/audioTrackLocale/audioTrackType.
            if (it.ytVideoId != null && !it.ytVideoId.isEmpty()
                    && ((it.audioTrackId != null && !it.audioTrackId.isEmpty())
                        || (it.audioTrackLocale != null && !it.audioTrackLocale.isEmpty())
                        || (it.audioTrackType != null && !it.audioTrackType.isEmpty()))
                    && (it.url == null || it.url.isEmpty() || ("av".equals(it.kind) && (it.audioUrl == null || it.audioUrl.isEmpty())))) {
                YouTubeEngine.reapplyPersistedAudioTrack(it);
                save();
            }
            if (it.kind.equals("torrent")) TorrentEngine.download(it);
            else if (it.kind.equals("av")) av(it);
            else if (it.kind.equals("dash")) dash(it);
            else if (it.kind.equals("hls")) hls(it);
            else file(it);
            if ("hls".equals(it.kind) && "ts".equalsIgnoreCase(it.ext)) {
                remuxTsToMp4IfPossible(it);
            }
            it.status = "done";
            it.error = "";
            try { LevelsRewards.recordStat("downloads_done", 1); } catch (Throwable ignored) { }
            try { exportToGallery(it); } catch (Throwable ignored) { }
            if (it.out != null && !it.out.isEmpty() && !it.out.startsWith("content://")) {
                try {
                    String mime = (it.isAudioItem() && "webm".equalsIgnoreCase(it.ext)) ? "audio/webm" : mimeOf(it.ext);
                    android.media.MediaScannerConnection.scanFile(App.app, new String[]{it.out}, new String[]{mime}, null);
                } catch (Throwable ignored) { }
            }
            DownloadService.finished(it.name);
        } catch (Stopped e) {
            if (items.contains(it)) it.status = "paused";
        } catch (Exception e) {
            String msg = String.valueOf(e.getMessage());
            boolean expiredYt = it.ytVideoId != null && !it.ytVideoId.isEmpty()
                && (msg.contains("403") || msg.contains("410") || msg.toLowerCase(Locale.ROOT).contains("expired"));
            if (expiredYt && !it.stop && YouTubeEngine.reapplyPersistedAudioTrack(it)) {
                save();
                try {
                    if (it.kind.equals("av")) av(it);
                    else if (it.kind.equals("dash")) dash(it);
                    else if (it.kind.equals("hls")) hls(it);
                    else file(it);
                    it.status = "done";
                    it.error = "";
                    try { LevelsRewards.recordStat("downloads_done", 1); } catch (Throwable ignored) { }
                    try { exportToGallery(it); } catch (Throwable ignored) { }
                    DownloadService.finished(it.name);
                    return;
                } catch (Stopped s2) {
                    if (items.contains(it)) it.status = "paused";
                    return;
                } catch (Exception e2) {
                    e = e2;
                }
            }
            Log.w(TAG, it.name, e);
            it.status = "failed";
            it.error = String.valueOf(e.getMessage());
            DownloadService.failed(it.name, it.error);
        } finally {
            it.speed = 0;
            it.conns = 0;
            version++;
            save();
            ui.post(Downloads::pump);
            ui.postDelayed(DownloadService::stopIfIdle, 500);
        }
    }

    // ---- Plain file: high-speed parallel byte ranges with true format detection ----

    private static void probe(Item it) throws IOException {
        HttpURLConnection c = connect(it, it.url, 0, 16383);
        try {
            int code = c.getResponseCode();
            long len = -1;
            boolean ranges = false;
            if (code == 206) {
                len = parseTotalLength(c, code);
                ranges = len > 0;
            } else if (code == 200) {
                len = c.getContentLengthLong();
            } else {
                throw new IOException("HTTP " + code);
            }

            String ct = lower(c.getContentType());
            String cdExt = extFromContentDisposition(c.getHeaderField("Content-Disposition"));
            String ctExt = extFromMime(ct);
            String urlExt = extFromUrl(it.url);

            byte[] head = readUpTo(c.getInputStream(), 16384);
            String text = seemsText(ct, head) ? new String(head, StandardCharsets.UTF_8).replace("\uFEFF", "").trim() : "";

            // Handle cases where a dynamic URL redirected to a playlist or MPD at runtime
            if (text.startsWith("#EXTM3U") || ct.contains("mpegurl")) {
                it.kind = "hls";
                return;
            }
            if (text.contains("<MPD") || ct.contains("dash+xml")) {
                it.kind = "dash";
                return;
            }

            String magicExt = extFromMagicBytes(head);
            if (!cdExt.isEmpty()) it.ext = cdExt;
            else if (!ctExt.isEmpty()) it.ext = ctExt;
            else if (!magicExt.isEmpty()) it.ext = magicExt;
            else if (!urlExt.isEmpty() && !urlExt.equals("m3u8") && !urlExt.equals("mpd")) it.ext = urlExt;
            else if (it.ext.isEmpty()) it.ext = "mp4";

            it.total = Math.max(len, 0);
            int n = ranges && len > (512L << 10) ? (int) Math.max(1, Math.min(connections(), len >> 18)) : 1;
            it.from = new long[n];
            it.pos = new long[n];
            it.to = new long[n];
            for (int i = 0; i < n; i++) {
                it.from[i] = it.pos[i] = len / n * i;
                it.to[i] = n == 1 && !ranges ? -1 : i == n - 1 ? len - 1 : len / n * (i + 1) - 1;
            }
        } finally {
            c.disconnect();
        }
    }

    private static void file(Item it) throws Exception {
        if (it.pos.length == 0) {
            probe(it);
            if (it.kind.equals("hls")) { hls(it); return; }
            if (it.kind.equals("dash")) { dash(it); return; }
            save();
        }
        Sink sink = Sink.open(it);
        try {
            int n = it.pos.length;
            Thread[] workers = new Thread[n];
            Throwable[] failed = new Throwable[1];
            it.conns = 0;
            for (int p = 0; p < n; p++) {
                if (it.to[p] >= 0 && it.pos[p] > it.to[p]) continue;
                final int part = p;
                it.conns++;
                workers[p] = new Thread(() -> {
                    try {
                        part(it, sink, part, failed);
                    } catch (Throwable e) {
                        synchronized (failed) { if (failed[0] == null) failed[0] = e; }
                    }
                    it.conns--;
                }, "download-" + it.id + "-" + p);
                workers[p].setPriority(Math.min(Thread.MAX_PRIORITY, Thread.MAX_PRIORITY - 1));
                workers[p].start();
            }
            for (Thread w : workers) if (w != null) w.join();
            if (it.stop) throw new Stopped();
            if (failed[0] != null) throw failed[0] instanceof Exception ? (Exception) failed[0] : new IOException(failed[0]);
            sink.finish();
        } finally {
            sink.close();
        }
    }

    private static void part(Item it, Sink sink, int p, Throwable[] failed) throws IOException {
        byte[] buf = new byte[256 * 1024];
        int tries = 0;
        while (true) {
            if (it.stop || failed[0] != null) throw new Stopped();
            long from = it.pos[p], to = it.to[p];
            if (to >= 0 && from > to) return;
            boolean ranged = from > 0 || it.pos.length > 1;
            HttpURLConnection c = null;
            try {
                c = connect(it, it.url, ranged ? from : -1, to);
                int code = c.getResponseCode();
                if (code == 403 || code == 410) {
                    throw new IOException("Enlace caducado (HTTP " + code + ") · " + it.percent() + "% guardado");
                }
                if (code == 416 && from > 0) {
                    // Range reached or passed EOF on server (prevents 99% loop)
                    if (to < 0 || from >= to || (it.total > 0 && from >= it.total - 4096)) {
                        return;
                    }
                    // Otherwise server length shrank; accept current progress
                    return;
                }
                boolean restartFromZero = false;
                if (ranged ? code != 206 : code != 200 && code != 206) {
                    if (ranged && code == 200 && from > 0) {
                        if (it.pos.length == 1) {
                            // Server ignores Range headers: transparently restart from 0 using this HTTP 200 stream
                            try { sink.ch.truncate(0); } catch (IOException ignored) { }
                            it.pos[0] = 0L;
                            it.done = 0L;
                            from = 0L;
                            restartFromZero = true;
                        } else {
                            throw new IOException("Servidor no permite reanudar (HTTP 200) · " + it.percent() + "% guardado");
                        }
                    } else {
                        throw new IOException("HTTP " + code + (ranged ? " (range unsupported)" : ""));
                    }
                }
                if (code == 206) {
                    long realTotal = parseTotalLength(c, code);
                    if (realTotal > 0 && (it.total <= 0 || realTotal < it.total)) {
                        it.total = realTotal;
                        if (p == it.to.length - 1) to = it.to[p] = realTotal - 1;
                    }
                } else if (restartFromZero) {
                    long newLen = c.getContentLengthLong();
                    if (newLen > 0) {
                        it.total = newLen;
                        it.to[0] = newLen - 1;
                        to = newLen - 1;
                    }
                }
                InputStream in = c.getInputStream();
                int r;
                while ((r = in.read(buf)) > 0) {
                    if (it.stop || failed[0] != null) throw new Stopped();
                    int len = to >= 0 ? (int) Math.min(r, to - it.pos[p] + 1) : r;
                    if (len <= 0) break;
                    throttleDownloadBytes(len, it);
                    Sink.write(sink.ch, ByteBuffer.wrap(buf, 0, len), it.pos[p]);
                    it.pos[p] += len;
                }
                if (to < 0) { it.to[p] = it.pos[p] - 1; it.total = it.pos[p]; return; }
                if (it.pos[p] > to) return;
                // Tolerate tiny trailing length mismatch (1-2 KB) at EOF so downloads don't stall at 99%
                if (to - it.pos[p] < 4096 && tries >= 1) {
                    it.to[p] = it.pos[p] - 1;
                    if (p == it.to.length - 1 && it.total > it.pos[p]) it.total = it.pos[p];
                    return;
                }
                throw new IOException("connection closed early");
            } catch (Stopped e) {
                throw e;
            } catch (IOException e) {
                String msg = e.getMessage() == null ? "" : e.getMessage();
                if (msg.contains("Enlace caducado") || msg.contains("no permite reanudar")) throw e;
                if (++tries > 6) throw e;
                nap(500L * tries, it);
            } finally {
                if (c != null) c.disconnect();
                try { save(); } catch (Throwable ignored) { }
            }
        }
    }

    // ---- HLS: 3x parallel segment pipeline ----

    static final class Seg {
        String url, key;
        byte[] iv;
        double dur;
    }

    private static void hls(Item it) throws Exception {
        String text = fetchText(it, it.url);
        if (!text.startsWith("#EXTM3U")) {
            if (text.contains("<MPD")) { it.kind = "dash"; dash(it); return; }
            it.kind = "file";
            file(it);
            return;
        }
        String base = it.url, audioUrl = null;
        if (text.contains("#EXT-X-STREAM-INF")) {
            String[] best = bestVariant(text, it.prefHeight, it.prefBandwidth);
            if (best == null) throw new IOException("empty playlist");
            String au = audioUri(text, best[2]);
            if (au != null) audioUrl = resolve(base, au);
            base = resolve(base, best[0]);
            text = fetchText(it, base);
        }
        Track vt = track(text, base);
        List<Seg> segs = vt.segs;
        String map = vt.map;
        it.segs = segs.size();
        Track at = null;
        if (audioUrl != null) at = track(fetchText(it, audioUrl), audioUrl);
        it.asegs = at == null ? 0 : at.segs.size();
        it.ext = at != null || map != null ? "mp4" : "ts";
        File vfile = tmp(it, "v");
        File afile = at != null ? tmp(it, "a") : null;
        Sink sink = at != null ? Sink.open(vfile) : Sink.open(it);
        Sink asink = afile != null ? Sink.open(afile) : null;
        int conns = connections();
        ExecutorService pool = Executors.newFixedThreadPool(conns);
        boolean completed = false;
        try {
            // Clamp resume pointers and verify backing files actually exist so resume never stalls at 99%
            if (it.segDone > segs.size()) it.segDone = segs.size();
            long sinkSize = 0L;
            try { sinkSize = sink.ch.size(); } catch (IOException ignored) { }
            if (it.segDone > 0 && sinkSize <= 0L) {
                it.segDone = 0;
                it.done = 0L;
            }
            long pos = it.segDone == 0 ? 0 : (sinkSize > 0L ? sinkSize : it.done);
            it.done = pos;
            if (it.segDone == 0 && map != null) {
                byte[] init = get(it, map);
                Sink.write(sink.ch, ByteBuffer.wrap(init), 0);
                pos = init.length;
                int[] tr = segs.size() <= 65535 && at == null ? videoTrack(init) : null;
                if (tr != null) {
                    it.track = tr[0];
                    it.scale = tr[1];
                    it.sidxAt = pos;
                    it.sizes = new long[segs.size()];
                    int room = 40 + 12 * segs.size();
                    ByteBuffer free = ByteBuffer.allocate(room);
                    free.putInt(room).put("free".getBytes(StandardCharsets.ISO_8859_1)).rewind();
                    Sink.write(sink.ch, free, pos);
                    pos += room;
                }
            }
            if (it.scale > 0 && it.sizes.length != segs.size()) it.scale = 0;

            if (at != null && it.aSegDone > at.segs.size()) it.aSegDone = at.segs.size();
            long aSinkSize = 0L;
            if (asink != null) {
                try { aSinkSize = asink.ch.size(); } catch (IOException ignored) { }
            }
            if (at != null && it.aSegDone > 0 && aSinkSize <= 0L) {
                it.aSegDone = 0;
                it.aDone = 0L;
            }
            long apos = it.aSegDone == 0 ? 0 : (aSinkSize > 0L ? aSinkSize : it.aDone);
            it.aDone = apos;
            if (at != null && asink != null && it.aSegDone == 0 && at.map != null) {
                byte[] aInit = get(it, at.map);
                Sink.write(asink.ch, ByteBuffer.wrap(aInit), 0);
                apos = aInit.length;
                it.aDone = apos;
            }

            double vSec = 0, aSec = 0;
            for (int k = 0; k < Math.min(it.segDone, segs.size()); k++) vSec += Math.max(1.0, segs.get(k).dur);
            if (at != null) {
                for (int k = 0; k < Math.min(it.aSegDone, at.segs.size()); k++) aSec += Math.max(1.0, at.segs.get(k).dur);
            }

            Map<String, byte[]> keys = new ConcurrentHashMap<>();
            ArrayDeque<Future<byte[]>> ahead = new ArrayDeque<>();
            ArrayDeque<Future<byte[]>> audioAhead = new ArrayDeque<>();
            int next = it.segDone;
            int nextA = it.aSegDone;
            int depth = conns * 3;
            it.conns = conns;
            while (next < segs.size() || !ahead.isEmpty() || (at != null && (nextA < at.segs.size() || !audioAhead.isEmpty()))) {
                if (it.stop) throw new Stopped();
                while (next < segs.size() && ahead.size() < depth) {
                    final Seg s = segs.get(next++);
                    ahead.add(pool.submit(() -> segment(it, s, keys)));
                }
                if (at != null) {
                    while (nextA < at.segs.size() && audioAhead.size() < Math.max(2, conns) && (aSec <= vSec + 4.0 || next >= segs.size())) {
                        final Seg as = at.segs.get(nextA++);
                        aSec += Math.max(1.0, as.dur);
                        audioAhead.add(pool.submit(() -> segment(it, as, keys)));
                    }
                }
                if (!ahead.isEmpty()) {
                    byte[] data;
                    try {
                        data = ahead.poll().get();
                    } catch (ExecutionException e) {
                        if (it.stop) throw new Stopped();
                        throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
                    }
                    Sink.write(sink.ch, ByteBuffer.wrap(data), pos);
                    pos += data.length;
                    it.done = pos;
                    if (it.scale > 0 && it.segDone < it.sizes.length) {
                        it.sizes[it.segDone] = data.length;
                        if (it.segDone == 0) it.pts0 = firstTfdt(data, it.track);
                    }
                    if (it.segDone < segs.size()) vSec += Math.max(1.0, segs.get(it.segDone).dur);
                    it.segDone++;
                    it.total = Math.max(it.done + it.aDone, it.done * Math.max(1, it.segs) / Math.max(1, it.segDone));
                }
                while (asink != null && !audioAhead.isEmpty() && (ahead.isEmpty() || audioAhead.peek().isDone())) {
                    byte[] adata;
                    try {
                        adata = audioAhead.poll().get();
                    } catch (ExecutionException e) {
                        if (it.stop) throw new Stopped();
                        throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
                    }
                    Sink.write(asink.ch, ByteBuffer.wrap(adata), apos);
                    apos += adata.length;
                    it.aDone = apos;
                    it.aSegDone++;
                }
            }
            it.total = it.done + it.aDone;
            if (it.scale > 0) writeIndex(sink, it, segs);
            if (asink != null) {
                try { asink.ch.force(false); } catch (IOException ignored) { }
                asink.close();
                asink = null;
            }
            if (at != null && afile != null) {
                sink.close();
                sink = null;
                it.total = it.done + it.aDone;
                try {
                    merge(it, vfile, afile);
                } catch (Stopped s) {
                    throw s;
                } catch (Exception muxErr) {
                    Log.w(TAG, "HLS merge failed, keeping standalone video stream", muxErr);
                    copyTempToOutput(it, vfile);
                }
                vfile.delete();
                afile.delete();
                tmp(it, "partial.mp4").delete();
            } else {
                sink.finish();
            }
            completed = true;
        } finally {
            pool.shutdownNow();
            if (!completed && sink != null && it.scale > 0 && it.segDone > 0 && it.segDone < segs.size()) {
                try { writePartialIndex(sink, it, segs, it.segDone); } catch (IOException ignored) { }
            }
            if (asink != null) {
                try { asink.ch.force(false); } catch (IOException ignored) { }
                asink.close();
            }
            if (sink != null) {
                try { sink.ch.force(false); } catch (IOException ignored) { }
                sink.close();
            }
        }
    }

    // ---- DASH (.mpd): parses BaseURL, SegmentTemplate ($Number$, $Time$, SegmentTimeline) and SegmentList ----

    private static final class DashTrack {
        String mime = "";
        String lang = "";
        int bandwidth;
        int height;
        String directUrl = "";
        String initUrl = "";
        final List<String> segments = new ArrayList<>();
    }

    private static final class DashPlan {
        DashTrack video, audio;
        final List<DashTrack> videos = new ArrayList<>();
        String ext = "mp4";
        int height;
        double durationSec;
    }

    private static void dash(Item it) throws Exception {
        String xml = fetchText(it, it.url);
        DashPlan dp = parseDash(it.url, xml, it.prefHeight, it.prefBandwidth);
        if (dp == null || dp.video == null) throw new IOException(App.t(R.string.dl_dash));

        // Simple direct BaseURL DASH without separate audio track: download directly via high-speed range fetcher
        if (!dp.video.directUrl.isEmpty() && dp.audio == null) {
            it.url = dp.video.directUrl;
            it.kind = "file";
            it.ext = dp.ext;
            file(it);
            return;
        }

        List<String> vUrls = new ArrayList<>();
        if (!dp.video.initUrl.isEmpty()) vUrls.add(dp.video.initUrl);
        if (!dp.video.directUrl.isEmpty()) vUrls.add(dp.video.directUrl);
        vUrls.addAll(dp.video.segments);

        List<String> aUrls = new ArrayList<>();
        if (dp.audio != null) {
            if (!dp.audio.initUrl.isEmpty()) aUrls.add(dp.audio.initUrl);
            if (!dp.audio.directUrl.isEmpty()) aUrls.add(dp.audio.directUrl);
            aUrls.addAll(dp.audio.segments);
        }

        it.ext = dp.ext;
        it.segs = Math.max(1, vUrls.size());
        it.asegs = aUrls.size();

        File vfile = tmp(it, "v");
        File afile = tmp(it, "a");
        Sink vsink = aUrls.isEmpty() ? Sink.open(it) : Sink.open(vfile);
        Sink asink = aUrls.isEmpty() ? null : Sink.open(afile);
        int conns = connections();
        ExecutorService pool = Executors.newFixedThreadPool(conns);
        try {
            long vSize = 0L;
            try { vSize = vsink.ch.size(); } catch (IOException ignored) { }
            if (it.segDone > 0 && vSize <= 0L) {
                it.segDone = 0;
                it.done = 0L;
            }
            long pos = it.segDone > 0 && vSize > 0 ? vSize : 0L;

            long aSize = 0L;
            if (asink != null) {
                try { aSize = asink.ch.size(); } catch (IOException ignored) { }
                if (it.aSegDone > 0 && aSize <= 0L) {
                    it.aSegDone = 0;
                    it.aDone = 0L;
                }
            }
            long apos = it.aSegDone > 0 && aSize > 0L ? aSize : 0L;

            Future<Exception> directAudioTask = null;
            if (asink != null && dp.audio != null && !dp.audio.directUrl.isEmpty() && aUrls.size() == 1 && it.aSegDone == 0) {
                final Sink audioSinkRef = asink;
                final String audioUrlRef = dp.audio.directUrl;
                directAudioTask = pool.submit(() -> {
                    try {
                        downloadSingleToSink(it, audioUrlRef, audioSinkRef, false);
                        it.aSegDone = 1;
                        return null;
                    } catch (Exception ex) {
                        return ex;
                    }
                });
            }

            if (!dp.video.directUrl.isEmpty() && vUrls.size() == 1) {
                if (it.segDone == 0 || vSize <= 0L) {
                    downloadSingleToSink(it, dp.video.directUrl, vsink, true);
                    it.segDone = 1;
                }
            } else {
                ArrayDeque<Future<byte[]>> ahead = new ArrayDeque<>();
                ArrayDeque<Future<byte[]>> audioAhead = new ArrayDeque<>();
                int next = Math.max(0, Math.min(it.segDone, vUrls.size()));
                int nextA = directAudioTask != null ? aUrls.size() : Math.max(0, Math.min(it.aSegDone, aUrls.size()));
                if (next == 0) { pos = 0L; it.done = 0L; it.segDone = 0; }
                if (directAudioTask == null && nextA == 0 && asink != null) { apos = 0L; it.aDone = 0L; it.aSegDone = 0; }
                int depth = conns * 3;
                it.conns = conns;
                while (next < vUrls.size() || !ahead.isEmpty() || (asink != null && directAudioTask == null && (nextA < aUrls.size() || !audioAhead.isEmpty()))) {
                    if (it.stop) throw new Stopped();
                    while (next < vUrls.size() && ahead.size() < depth) {
                        final String su = vUrls.get(next++);
                        ahead.add(pool.submit(() -> get(it, su)));
                    }
                    // Keep audio segments slightly ahead of video so partial playback (e.g. 50%) always has audio
                    if (asink != null && directAudioTask == null) {
                        double vFrac = (double) next / Math.max(1, vUrls.size());
                        while (nextA < aUrls.size() && audioAhead.size() < Math.max(2, conns)
                            && (((double) nextA / Math.max(1, aUrls.size())) <= vFrac + 0.08 || next >= vUrls.size())) {
                            final String asu = aUrls.get(nextA++);
                            audioAhead.add(pool.submit(() -> get(it, asu)));
                        }
                    }
                    if (!ahead.isEmpty()) {
                        byte[] data;
                        try { data = ahead.poll().get(); }
                        catch (ExecutionException e) {
                            if (it.stop) throw new Stopped();
                            throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
                        }
                        Sink.write(vsink.ch, ByteBuffer.wrap(data), pos);
                        pos += data.length;
                        it.done = pos;
                        it.segDone++;
                        it.total = Math.max(it.done + it.aDone, it.done * it.segs / Math.max(1, it.segDone));
                    }
                    while (asink != null && !audioAhead.isEmpty() && (ahead.isEmpty() || audioAhead.peek().isDone())) {
                        byte[] adata;
                        try { adata = audioAhead.poll().get(); }
                        catch (ExecutionException e) {
                            if (it.stop) throw new Stopped();
                            throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
                        }
                        Sink.write(asink.ch, ByteBuffer.wrap(adata), apos);
                        apos += adata.length;
                        it.aDone = apos;
                        it.aSegDone++;
                    }
                }
            }

            if (directAudioTask != null) {
                Exception audioErr = directAudioTask.get();
                if (audioErr != null) throw audioErr;
            }

            if (asink != null) {
                asink.finish();
                try { asink.ch.force(false); } catch (IOException ignored) { }
                asink.close();
                asink = null;
                it.total = it.done + it.aDone;
                try {
                    merge(it, vfile, afile);
                } catch (Stopped s) {
                    throw s;
                } catch (Exception muxErr) {
                    Log.w(TAG, "DASH merge failed, keeping standalone video stream", muxErr);
                    copyTempToOutput(it, vfile);
                }
                vfile.delete();
                afile.delete();
                tmp(it, "partial.mp4").delete();
            } else {
                vsink.finish();
            }
        } finally {
            pool.shutdownNow();
            if (asink != null) {
                try { asink.ch.force(false); } catch (IOException ignored) { }
                asink.close();
            }
            try { vsink.ch.force(false); } catch (IOException ignored) { }
            vsink.close();
            try { save(); } catch (Throwable ignored) { }
        }
    }

    private static void av(Item it) throws Exception {
        if (it.audioUrl == null || it.audioUrl.isEmpty()) {
            it.kind = "file";
            file(it);
            return;
        }
        File vfile = tmp(it, "v"), afile = tmp(it, "a");
        Sink vsink = Sink.open(vfile), asink = Sink.open(afile);
        final Throwable[] audioFailure = new Throwable[1];
        final long[] audioLength = new long[]{0L};
        Thread audioThread = new Thread(() -> {
            try {
                // Download audio contiguously from byte 0 alongside video so partial playback (e.g. 50%) always includes audio.
                downloadSingleToSink(it, it.audioUrl, asink, false);
                audioLength[0] = it.aDone;
            } catch (Throwable t) {
                audioFailure[0] = t;
            }
        }, "nexus-av-audio-" + it.id);
        try {
            audioThread.start();
            long vLen = downloadTempParallelOrSingle(it, it.url, vsink, true);
            audioThread.join();
            if (it.stop) throw new Stopped();
            if (audioFailure[0] != null) {
                if (audioFailure[0] instanceof Exception) throw (Exception) audioFailure[0];
                throw new IOException(String.valueOf(audioFailure[0]));
            }
            long aLen = audioLength[0] > 0L ? audioLength[0] : it.aDone;
            it.done = vLen;
            it.aDone = aLen;
            it.total = vLen + aLen;
            vsink.finish();
            asink.finish();
        } finally {
            if (audioThread.isAlive()) {
                try { audioThread.interrupt(); } catch (Throwable ignored) { }
                try { audioThread.join(1500); } catch (InterruptedException ignored) { }
            }
            vsink.close();
            asink.close();
        }
        if (it.stop) throw new Stopped();

        String vExt = magicExtOfFile(vfile);
        String aExt = magicExtOfFile(afile);
        boolean vWebm = "webm".equals(vExt) || "mkv".equals(vExt);
        boolean aWebm = "webm".equals(aExt) || "mkv".equals(aExt);
        if (vWebm && (aWebm || aExt.isEmpty())) {
            it.ext = "webm";
        } else if (!vWebm && !"webm".equalsIgnoreCase(it.ext)) {
            it.ext = "mp4";
        }

        try {
            merge(it, vfile, afile);
        } catch (Stopped s) {
            throw s;
        } catch (Exception muxErr) {
            Log.w(TAG, "merge failed, keeping standalone video stream", muxErr);
            if (!vExt.isEmpty()) it.ext = "mkv".equals(vExt) ? "webm" : vExt;
            copyTempToOutput(it, vfile);
        }
        vfile.delete();
        afile.delete();
        tmp(it, "partial.mp4").delete();
    }

    private static void copyTempToOutput(Item it, File srcFile) throws IOException {
        Sink out = Sink.open(it);
        try {
            out.ch.truncate(0);
            try (java.io.FileInputStream fis = new java.io.FileInputStream(srcFile)) {
                byte[] buf = new byte[128 * 1024];
                long off = 0L;
                int r;
                while ((r = fis.read(buf)) > 0) {
                    if (it.stop) throw new Stopped();
                    Sink.write(out.ch, ByteBuffer.wrap(buf, 0, r), off);
                    off += r;
                }
                it.total = off;
                it.done = off;
            }
            out.finish();
        } finally {
            out.close();
        }
    }

    private static String magicExtOfFile(File f) {
        if (f == null || !f.exists() || f.length() < 12) return "";
        byte[] head = new byte[4096];
        try (java.io.FileInputStream fis = new java.io.FileInputStream(f)) {
            int n = fis.read(head);
            if (n <= 0) return "";
            if (n < head.length) {
                byte[] trimmed = new byte[n];
                System.arraycopy(head, 0, trimmed, 0, n);
                head = trimmed;
            }
            return extFromMagicBytes(head);
        } catch (IOException ignored) {
            return "";
        }
    }

    private static long downloadTempParallelOrSingle(Item it, String fileUrl, Sink sink, boolean isVideo) throws Exception {
        long len = -1L;
        boolean ranges = false;
        HttpURLConnection probe = null;
        try {
            probe = connect(it, fileUrl, 0L, -1L);
            int code = probe.getResponseCode();
            if (code == 206) {
                len = parseTotalLength(probe, code);
                ranges = len > (512L << 10);
            } else if (code == 200) {
                len = probe.getContentLengthLong();
            }
        } catch (IOException ignored) {
        } finally {
            if (probe != null) probe.disconnect();
        }
        int maxConns = connections();
        if (ranges && len > (512L << 10) && maxConns > 1) {
            int n = (int) Math.max(1, Math.min(maxConns, len >> 18));
            if (n > 1) {
                if (isVideo) it.total = len;
                it.conns = n;
                final long[] doneParts = new long[n];
                final Throwable[] failed = new Throwable[1];
                Thread[] workers = new Thread[n];
                for (int i = 0; i < n; i++) {
                    final int idx = i;
                    final long start = (len / n) * i;
                    final long end = (i == n - 1) ? (len - 1) : ((len / n) * (i + 1) - 1);
                    workers[i] = new Thread(() -> {
                        byte[] buf = new byte[128 * 1024];
                        long pos = start;
                        int tries = 0;
                        while (pos <= end) {
                            if (it.stop || failed[0] != null) return;
                            HttpURLConnection c = null;
                            try {
                                c = connect(it, fileUrl, pos, end);
                                int code = c.getResponseCode();
                                if (code != 206 && !(pos == 0L && code == 200)) {
                                    throw new IOException("HTTP " + code);
                                }
                                try (InputStream in = c.getInputStream()) {
                                    int r;
                                    while ((r = in.read(buf)) > 0) {
                                        if (it.stop || failed[0] != null) return;
                                        int take = (int) Math.min(r, end - pos + 1);
                                        if (take <= 0) break;
                                        throttleDownloadBytes(take, it);
                                        Sink.write(sink.ch, ByteBuffer.wrap(buf, 0, take), pos);
                                        pos += take;
                                        doneParts[idx] = pos - start;
                                        long sum = 0L;
                                        for (long dpVal : doneParts) sum += dpVal;
                                        if (isVideo) it.done = sum; else it.aDone = sum;
                                    }
                                }
                                if (pos <= end) throw new IOException("Truncated range");
                            } catch (Throwable t) {
                                if (++tries > 4) {
                                    synchronized (failed) { if (failed[0] == null) failed[0] = t; }
                                    return;
                                }
                                try { nap(400L * tries, it); } catch (Stopped st) { return; }
                            } finally {
                                if (c != null) c.disconnect();
                            }
                        }
                    }, "yt-av-" + it.id + "-" + (isVideo ? "v" : "a") + "-" + i);
                    workers[i].start();
                }
                for (Thread w : workers) w.join();
                if (it.stop) throw new Stopped();
                if (failed[0] == null) {
                    return len;
                }
                // Fall back to single stream cleanly if range throttling occurred
                sink.ch.truncate(0);
            }
        }
        it.conns = 1;
        downloadSingleToSink(it, fileUrl, sink, isVideo);
        return isVideo ? it.done : it.aDone;
    }

    static void downloadSingleToSink(Item it, String fileUrl, Sink sink, boolean isVideo) throws IOException {
        long off = 0L;
        long totalLen = -1L;
        IOException last = null;
        byte[] buf = new byte[128 * 1024];
        for (int attempt = 0; attempt < 5; attempt++) {
            if (it.stop) throw new Stopped();
            HttpURLConnection c = null;
            try {
                c = connect(it, fileUrl, off > 0L ? off : -1L, -1L);
                int code = c.getResponseCode();
                if (code == 416 && off > 0L) {
                    // Range past EOF: stream already completed
                    return;
                }
                if (code != 200 && code != 206) throw new IOException("HTTP " + code);
                if (code == 200 && off > 0L) {
                    // Server ignored Range header and restarted from byte 0
                    off = 0L;
                }
                long len = c.getContentLengthLong();
                if (totalLen <= 0L && len > 0L) {
                    totalLen = parseTotalLength(c, code);
                    if (totalLen <= 0L) totalLen = off + len;
                    if (isVideo && totalLen > 0L) it.total = totalLen;
                }
                try (InputStream in = c.getInputStream()) {
                    int r;
                    while ((r = in.read(buf)) > 0) {
                        if (it.stop) throw new Stopped();
                        throttleDownloadBytes(r, it);
                        Sink.write(sink.ch, ByteBuffer.wrap(buf, 0, r), off);
                        off += r;
                        if (isVideo) it.done = off; else it.aDone = off;
                    }
                }
                if (totalLen <= 0L || off >= totalLen || (totalLen - off < 4096 && attempt >= 1)) {
                    return;
                }
                last = new IOException("Truncated stream at " + off + "/" + totalLen);
            } catch (Stopped e) {
                throw e;
            } catch (IOException e) {
                last = e;
            } finally {
                if (c != null) c.disconnect();
            }
            nap(500L * (attempt + 1), it);
        }
        throw last != null ? last : new IOException("Download failed");
    }

    private static DashPlan parseDash(String mpdUrl, String xml, int prefHeight, long prefBandwidth) {
        try {
            DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
            f.setNamespaceAware(false);
            Document doc = f.newDocumentBuilder().parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
            Element mpd = doc.getDocumentElement();
            if (mpd == null) return null;
            double periodSec = parseIsoDuration(mpd.getAttribute("mediaPresentationDuration"));
            String mpdBase = resolveBase(mpdUrl, mpd);

            List<Element> periods = children(mpd, "Period");
            if (periods.isEmpty()) return null;
            Element p0 = periods.get(0);
            double pDur = parseIsoDuration(p0.getAttribute("duration"));
            if (pDur > 0) periodSec = pDur;
            String pBase = resolveBase(mpdBase, p0);

            List<DashTrack> videos = new ArrayList<>(), audios = new ArrayList<>();
            for (Element as : children(p0, "AdaptationSet")) {
                String asBase = resolveBase(pBase, as);
                String asMime = lower(as.getAttribute("mimeType"));
                String asType = lower(as.getAttribute("contentType"));
                String lang = lower(as.getAttribute("lang"));
                Element asTpl = firstChild(as, "SegmentTemplate");
                Element asList = firstChild(as, "SegmentList");
                for (Element rep : children(as, "Representation")) {
                    String mime = lower(rep.getAttribute("mimeType"));
                    if (mime.isEmpty()) mime = asMime;
                    boolean isVideo = mime.startsWith("video/") || asType.equals("video") || !rep.getAttribute("height").isEmpty();
                    boolean isAudio = mime.startsWith("audio/") || asType.equals("audio");
                    if (!isVideo && !isAudio) continue;

                    DashTrack dt = new DashTrack();
                    dt.mime = mime;
                    dt.lang = lang;
                    try { dt.bandwidth = Integer.parseInt(rep.getAttribute("bandwidth").trim()); } catch (Exception ignored) { }
                    try { dt.height = Integer.parseInt(rep.getAttribute("height").trim()); } catch (Exception ignored) { }
                    String repId = rep.getAttribute("id");
                    String rBase = resolveBase(asBase, rep);

                    Element tpl = firstChild(rep, "SegmentTemplate");
                    if (tpl == null) tpl = asTpl;
                    Element sl = firstChild(rep, "SegmentList");
                    if (sl == null) sl = asList;

                    if (tpl != null) {
                        fillSegmentTemplate(dt, tpl, rBase, repId, dt.bandwidth, periodSec);
                    } else if (sl != null) {
                        Element init = firstChild(sl, "Initialization");
                        if (init != null && !init.getAttribute("sourceURL").isEmpty()) {
                            dt.initUrl = resolveQuiet(rBase, init.getAttribute("sourceURL"));
                        }
                        for (Element su : children(sl, "SegmentURL")) {
                            String m = su.getAttribute("media");
                            if (!m.isEmpty()) dt.segments.add(resolveQuiet(rBase, m));
                        }
                    } else if (!rBase.equals(mpdUrl)) {
                        dt.directUrl = rBase;
                    }

                    if (dt.directUrl.isEmpty() && dt.segments.isEmpty()) continue;
                    if (isVideo) videos.add(dt); else audios.add(dt);
                }
            }
            if (videos.isEmpty()) return null;
            videos.sort((a, b) -> {
                int hc = Integer.compare(b.height, a.height);
                return hc != 0 ? hc : Integer.compare(b.bandwidth, a.bandwidth);
            });
            DashTrack bestV = videos.get(0);
            if (prefHeight > 0 || prefBandwidth > 0) {
                for (DashTrack dt : videos) {
                    if ((prefHeight <= 0 || dt.height == prefHeight) && (prefBandwidth <= 0 || dt.bandwidth == prefBandwidth)) {
                        bestV = dt;
                        break;
                    }
                }
                if (prefHeight > 0 && bestV.height != prefHeight) {
                    int bestDiff = Integer.MAX_VALUE;
                    for (DashTrack dt : videos) {
                        if (dt.height <= 0) continue;
                        int diff = Math.abs(dt.height - prefHeight);
                        if (diff < bestDiff) { bestDiff = diff; bestV = dt; }
                    }
                }
            }

            DashTrack bestA = null;
            if (!audios.isEmpty()) {
                String pref = lower(Subs.preferred());
                for (DashTrack a : audios) {
                    if (!pref.isEmpty() && !a.lang.isEmpty() && (a.lang.startsWith(pref.substring(0, Math.min(2, pref.length()))) || pref.startsWith(a.lang))) {
                        if (bestA == null || a.bandwidth > bestA.bandwidth) bestA = a;
                    }
                }
                if (bestA == null) {
                    audios.sort((a, b) -> Integer.compare(b.bandwidth, a.bandwidth));
                    bestA = audios.get(0);
                }
            }

            DashPlan plan = new DashPlan();
            plan.videos.addAll(videos);
            plan.video = bestV;
            plan.audio = bestA;
            plan.height = bestV.height;
            plan.ext = bestV.mime.contains("webm") ? "webm" : "mp4";
            plan.durationSec = periodSec;
            return plan;
        } catch (Exception e) {
            Log.w(TAG, "parseDash", e);
            return null;
        }
    }

    private static void fillSegmentTemplate(DashTrack dt, Element tpl, String base, String repId, int bw, double periodSec) {
        String init = tpl.getAttribute("initialization");
        if (!init.isEmpty()) dt.initUrl = resolveQuiet(base, expandDashVars(init, repId, bw, 0, 0));
        String media = tpl.getAttribute("media");
        if (media.isEmpty()) return;

        long startNum = 1;
        try { if (!tpl.getAttribute("startNumber").isEmpty()) startNum = Long.parseLong(tpl.getAttribute("startNumber").trim()); } catch (Exception ignored) { }

        Element timeline = firstChild(tpl, "SegmentTimeline");
        if (timeline != null) {
            long time = 0, num = startNum;
            for (Element s : children(timeline, "S")) {
                if (!s.getAttribute("t").isEmpty()) {
                    try { time = Long.parseLong(s.getAttribute("t").trim()); } catch (Exception ignored) { }
                }
                long d = 0;
                try { d = Long.parseLong(s.getAttribute("d").trim()); } catch (Exception ignored) { }
                int repeat = 0;
                try { if (!s.getAttribute("r").isEmpty()) repeat = Integer.parseInt(s.getAttribute("r").trim()); } catch (Exception ignored) { }
                if (repeat < 0) repeat = 0;
                for (int k = 0; k <= repeat; k++) {
                    dt.segments.add(resolveQuiet(base, expandDashVars(media, repId, bw, num++, time)));
                    time += d;
                }
            }
            return;
        }

        double timescale = 1, duration = 0;
        try { if (!tpl.getAttribute("timescale").isEmpty()) timescale = Double.parseDouble(tpl.getAttribute("timescale").trim()); } catch (Exception ignored) { }
        try { if (!tpl.getAttribute("duration").isEmpty()) duration = Double.parseDouble(tpl.getAttribute("duration").trim()); } catch (Exception ignored) { }
        if (duration > 0 && timescale > 0 && periodSec > 0) {
            double segSec = duration / timescale;
            long count = Math.max(1, (long) Math.ceil(periodSec / segSec));
            for (long n = 0; n < count; n++) {
                dt.segments.add(resolveQuiet(base, expandDashVars(media, repId, bw, startNum + n, (long) (n * duration))));
            }
        }
    }

    private static String expandDashVars(String tpl, String repId, int bw, long num, long time) {
        String out = tpl.replace("$RepresentationID$", repId == null ? "" : repId)
            .replace("$Bandwidth$", String.valueOf(bw))
            .replace("$Time$", String.valueOf(time))
            .replace("$Number$", String.valueOf(num));
        Matcher m = Pattern.compile("\\$Number%0(\\d+)d\\$").matcher(out);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            int w = Integer.parseInt(m.group(1));
            m.appendReplacement(sb, String.format(Locale.ROOT, "%0" + w + "d", num));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    private static String resolveBase(String parentUrl, Element el) {
        Element b = firstChild(el, "BaseURL");
        if (b == null) return parentUrl;
        String text = b.getTextContent().trim();
        return text.isEmpty() ? parentUrl : resolveQuiet(parentUrl, text);
    }

    private static String resolveQuiet(String base, String ref) {
        try { return new URL(new URL(base), ref).toString(); } catch (Exception e) { return ref; }
    }

    private static List<Element> children(Element p, String tag) {
        List<Element> out = new ArrayList<>();
        NodeList nl = p.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n instanceof Element && tag.equals(((Element) n).getTagName())) out.add((Element) n);
        }
        return out;
    }

    private static Element firstChild(Element p, String tag) {
        NodeList nl = p.getChildNodes();
        for (int i = 0; i < nl.getLength(); i++) {
            Node n = nl.item(i);
            if (n instanceof Element && tag.equals(((Element) n).getTagName())) return (Element) n;
        }
        return null;
    }

    private static double parseIsoDuration(String iso) {
        if (iso == null || iso.isEmpty()) return 0;
        Matcher m = Pattern.compile("PT(?:(\\d+(?:\\.\\d+)?)H)?(?:(\\d+(?:\\.\\d+)?)M)?(?:(\\d+(?:\\.\\d+)?)S)?").matcher(iso.trim());
        if (!m.find()) return 0;
        double h = m.group(1) != null ? Double.parseDouble(m.group(1)) : 0;
        double min = m.group(2) != null ? Double.parseDouble(m.group(2)) : 0;
        double s = m.group(3) != null ? Double.parseDouble(m.group(3)) : 0;
        return h * 3600 + min * 60 + s;
    }

    // ---- HLS parsing & track merging ----

    static final class Track {
        final List<Seg> segs = new ArrayList<>();
        String map;
    }

    private static Track track(String text, String base) throws IOException {
        if (!text.contains("#EXT-X-ENDLIST")) throw new IOException(App.t(R.string.dl_live));
        Track t = new Track();
        String keyUri = null;
        byte[] keyIv = null;
        boolean aes = false;
        long seq = 0;
        double dur = 0;
        for (String raw : text.split("\\r?\\n")) {
            String l = raw.trim();
            if (l.isEmpty()) continue;
            if (l.startsWith("#EXTINF:")) {
                String d = l.substring(8);
                int comma = d.indexOf(',');
                try { dur = Double.parseDouble((comma >= 0 ? d.substring(0, comma) : d).trim()); } catch (NumberFormatException e) { dur = 0; }
            } else if (l.startsWith("#EXT-X-MEDIA-SEQUENCE:")) {
                try { seq = Long.parseLong(l.substring(22).trim()); } catch (NumberFormatException ignored) { }
            } else if (l.startsWith("#EXT-X-KEY:")) {
                String method = attr(l, "METHOD");
                if ("AES-128".equals(method)) {
                    aes = true;
                    keyUri = resolve(base, attr(l, "URI"));
                    keyIv = ivFromHex(attr(l, "IV"));
                } else if ("NONE".equals(method)) {
                    aes = false;
                } else {
                    throw new IOException(App.t(R.string.dl_protected));
                }
            } else if (l.startsWith("#EXT-X-MAP:")) {
                if (t.map == null) t.map = resolve(base, attr(l, "URI"));
            } else if (l.charAt(0) != '#') {
                Seg s = new Seg();
                s.url = resolve(base, l);
                s.dur = dur;
                dur = 0;
                if (aes) { s.key = keyUri; s.iv = keyIv != null ? keyIv : ivFromNumber(seq + t.segs.size()); }
                t.segs.add(s);
            }
        }
        if (t.segs.isEmpty()) throw new IOException("no segments in the playlist");
        return t;
    }

    /** Extracts every HLS master variant ordered highest quality first: [uri, height, audioGroup, bandwidth]. */
    private static List<String[]> allVariants(String text) {
        List<String[]> out = new ArrayList<>();
        String[] lines = text.split("\\r?\\n");
        for (int i = 0; i < lines.length; i++) {
            if (!lines[i].startsWith("#EXT-X-STREAM-INF")) continue;
            long bandwidth = 0;
            try { bandwidth = Long.parseLong(String.valueOf(attr(lines[i], "BANDWIDTH")).trim()); } catch (NumberFormatException ignored) { }
            String uri = null;
            for (int k = i + 1; k < lines.length && uri == null; k++) {
                if (!lines[k].trim().isEmpty() && !lines[k].startsWith("#")) uri = lines[k].trim();
            }
            if (uri == null) continue;
            String group = attr(lines[i], "AUDIO");
            String r = attr(lines[i], "RESOLUTION");
            int height = 0;
            if (r != null && r.contains("x")) try { height = Integer.parseInt(r.substring(r.indexOf('x') + 1).trim()); } catch (NumberFormatException ignored) { }
            out.add(new String[]{uri, String.valueOf(height), group, String.valueOf(bandwidth)});
        }
        out.sort((a, b) -> {
            int ha = 0, hb = 0;
            long ba = 0, bb = 0;
            try { ha = Integer.parseInt(a[1]); } catch (NumberFormatException ignored) { }
            try { hb = Integer.parseInt(b[1]); } catch (NumberFormatException ignored) { }
            try { ba = Long.parseLong(a[3]); } catch (NumberFormatException ignored) { }
            try { bb = Long.parseLong(b[3]); } catch (NumberFormatException ignored) { }
            int hc = Integer.compare(hb, ha);
            return hc != 0 ? hc : Long.compare(bb, ba);
        });
        return out;
    }

    private static String[] bestVariant(String text, int prefHeight, long prefBandwidth) {
        List<String[]> all = allVariants(text);
        if (all.isEmpty()) return null;
        if (prefHeight <= 0 && prefBandwidth <= 0) return all.get(0);
        for (String[] v : all) {
            int vh = 0;
            long vbw = 0;
            try { vh = Integer.parseInt(v[1]); } catch (NumberFormatException ignored) { }
            try { vbw = Long.parseLong(v[3]); } catch (NumberFormatException ignored) { }
            if ((prefHeight <= 0 || vh == prefHeight) && (prefBandwidth <= 0 || vbw == prefBandwidth)) return v;
        }
        if (prefHeight > 0) {
            String[] closest = all.get(0);
            int bestDiff = Integer.MAX_VALUE;
            for (String[] v : all) {
                int vh = 0;
                try { vh = Integer.parseInt(v[1]); } catch (NumberFormatException ignored) { }
                if (vh <= 0) continue;
                int diff = Math.abs(vh - prefHeight);
                if (diff < bestDiff) { bestDiff = diff; closest = v; }
            }
            return closest;
        }
        return all.get(0);
    }

    /** Chooses preferred audio track matching user's language, else DEFAULT=YES, else first. */
    private static String audioUri(String text, String group) {
        if (group == null) return null;
        String pref = lower(Subs.preferred());
        String pref2 = pref.length() >= 2 ? pref.substring(0, 2) : pref;
        String def = null, first = null;
        for (String raw : text.split("\\r?\\n")) {
            String l = raw.trim();
            if (!l.startsWith("#EXT-X-MEDIA:") || !"AUDIO".equals(attr(l, "TYPE")) || !group.equals(attr(l, "GROUP-ID"))) continue;
            String uri = attr(l, "URI");
            if (uri == null) continue;
            String lang = lower(attr(l, "LANGUAGE"));
            if (!pref2.isEmpty() && !lang.isEmpty() && (lang.equals(pref) || lang.startsWith(pref2))) return uri;
            if (def == null && "YES".equalsIgnoreCase(attr(l, "DEFAULT"))) def = uri;
            if (first == null) first = uri;
        }
        return def != null ? def : first;
    }

    private static File tmp(Item it, String k) {
        File base = App.app.getExternalFilesDir(null);
        File dir = new File(base != null ? base : App.app.getFilesDir(), "downloading");
        dir.mkdirs();
        return new File(dir, it.id + "." + k);
    }

    private static void fetchAudio(Item it, Track t, File f) throws Exception {
        if (it.aSegDone >= t.segs.size()) return;
        Sink sink = Sink.open(f);
        int conns = connections();
        ExecutorService pool = Executors.newFixedThreadPool(conns);
        try {
            long pos = it.aSegDone == 0 ? 0 : it.aDone;
            if (it.aSegDone == 0 && t.map != null) {
                byte[] init = get(it, t.map);
                Sink.write(sink.ch, ByteBuffer.wrap(init), 0);
                pos = init.length;
            }
            Map<String, byte[]> keys = new ConcurrentHashMap<>();
            ArrayDeque<Future<byte[]>> ahead = new ArrayDeque<>();
            int next = it.aSegDone;
            int depth = conns * 3;
            while (next < t.segs.size() || !ahead.isEmpty()) {
                if (it.stop) throw new Stopped();
                while (next < t.segs.size() && ahead.size() < depth) {
                    final Seg s = t.segs.get(next++);
                    ahead.add(pool.submit(() -> segment(it, s, keys)));
                }
                byte[] data;
                try {
                    data = ahead.poll().get();
                } catch (ExecutionException e) {
                    if (it.stop) throw new Stopped();
                    throw e.getCause() instanceof Exception ? (Exception) e.getCause() : e;
                }
                Sink.write(sink.ch, ByteBuffer.wrap(data), pos);
                pos += data.length;
                it.aDone = pos;
                it.aSegDone++;
            }
        } finally {
            pool.shutdownNow();
            sink.close();
        }
    }

    private static int trackOf(MediaExtractor e, String kind) {
        for (int i = 0; i < e.getTrackCount(); i++) {
            String mime = e.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(kind)) return i;
        }
        return -1;
    }

    /** Joins video and audio samples into MP4 or WebM depending on codecs; keeps video if audio codec isn't container-compatible. */
    private static void merge(Item it, File video, File audio) throws Exception {
        Sink out = Sink.open(it);
        try {
            out.ch.truncate(0);
            muxFiles(video, audio, out.fd(), "webm".equalsIgnoreCase(it.ext), it);
            out.finish();
            long size = out.ch.size();
            if (size > 0) {
                it.total = size;
                it.done = size;
            }
        } finally {
            out.close();
        }
    }

    private static void muxFiles(File video, File audio, java.io.FileDescriptor outFd, boolean webm, Item checkStop) throws Exception {
        muxFiles(video, audio, outFd, webm, checkStop, false);
    }

    private static void muxFiles(File video, File audio, java.io.FileDescriptor outFd, boolean webm, Item checkStop, boolean allowPartial) throws Exception {
        MediaExtractor v = new MediaExtractor(), a = audio != null && audio.exists() && audio.length() > 0 ? new MediaExtractor() : null;
        MediaMuxer mux = null;
        boolean started = false;
        try {
            v.setDataSource(video.getAbsolutePath());
            int vt = trackOf(v, "video/");
            int at = -1;
            if (a != null) {
                try {
                    a.setDataSource(audio.getAbsolutePath());
                    at = trackOf(a, "audio/");
                } catch (Exception ignored) {
                    at = -1;
                }
            }
            if (vt < 0) throw new IOException(App.t(R.string.dl_merge_failed));
            v.selectTrack(vt);
            long vs = v.getSampleTime();
            long as = -1;
            if (at >= 0) {
                a.selectTrack(at);
                as = a.getSampleTime();
            }
            if (vs < 0) throw new IOException(App.t(R.string.dl_merge_failed));
            long base = as >= 0 ? Math.min(vs, as) : vs;
            int fmt = webm
                ? MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
                : MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4;
            mux = new MediaMuxer(outFd, fmt);
            int vi = mux.addTrack(v.getTrackFormat(vt));
            int ai = -1;
            boolean hasAudio = at >= 0 && as >= 0;
            if (hasAudio) {
                try {
                    ai = mux.addTrack(a.getTrackFormat(at));
                } catch (IllegalArgumentException | IllegalStateException e) {
                    hasAudio = false;
                    Log.w(TAG, "Audio track incompatible with muxer container, keeping video", e);
                }
            }
            mux.start();
            started = true;
            ByteBuffer buf = ByteBuffer.allocate(4 << 20);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (true) {
                if (checkStop != null && checkStop.stop) throw new Stopped();
                vs = v.getSampleTime();
                as = hasAudio ? a.getSampleTime() : -1;
                if (vs < 0 && as < 0) break;
                boolean pic = as < 0 || (vs >= 0 && vs <= as);
                MediaExtractor e = pic ? v : a;
                buf.clear();
                int n;
                try {
                    n = e.readSampleData(buf, 0);
                } catch (Throwable readErr) {
                    if (allowPartial) {
                        if (pic) break;
                        hasAudio = false;
                        continue;
                    }
                    throw readErr;
                }
                if (n < 0) {
                    if (pic) break;
                    hasAudio = false;
                    continue;
                }
                long pts = Math.max(0L, e.getSampleTime() - base);
                info.set(0, n, pts, (e.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                try {
                    mux.writeSampleData(pic ? vi : ai, buf, info);
                } catch (Throwable writeErr) {
                    if (allowPartial) {
                        if (pic) break;
                        hasAudio = false;
                        continue;
                    }
                    throw writeErr;
                }
                e.advance();
            }
            mux.stop();
            started = false;
        } finally {
            if (mux != null) try { if (started) mux.stop(); } catch (RuntimeException ignored) { }
            if (mux != null) mux.release();
            v.release();
            if (a != null) a.release();
        }
    }

    /** Converts a completed single-file MPEG-TS HLS download into a single MP4 file for universal playback and Gallery support. */
    private static void remuxTsToMp4IfPossible(Item it) {
        if (it == null || it.out == null || it.out.isEmpty()) return;
        File remuxTmp = tmp(it, "remux.mp4");
        File srcCopy = null;
        try {
            File srcFile;
            if (it.out.startsWith("content://")) {
                srcCopy = tmp(it, "src.ts");
                try (InputStream in = App.app.getContentResolver().openInputStream(Uri.parse(it.out));
                     FileOutputStream fos = new FileOutputStream(srcCopy)) {
                    if (in == null) return;
                    byte[] b = new byte[128 * 1024];
                    int n;
                    while ((n = in.read(b)) > 0) fos.write(b, 0, n);
                }
                srcFile = srcCopy;
            } else {
                srcFile = new File(it.out);
            }
            if (!srcFile.exists() || srcFile.length() < 16 * 1024) return;

            MediaExtractor ext = new MediaExtractor();
            MediaMuxer mux = null;
            boolean started = false;
            try {
                ext.setDataSource(srcFile.getAbsolutePath());
                int vt = trackOf(ext, "video/");
                int at = trackOf(ext, "audio/");
                if (vt < 0) return;
                try (Sink rs = Sink.open(remuxTmp)) {
                    rs.ch.truncate(0);
                    mux = new MediaMuxer(rs.fd(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                    ext.selectTrack(vt);
                    int vi = mux.addTrack(ext.getTrackFormat(vt));
                    int ai = -1;
                    if (at >= 0) {
                        ext.selectTrack(at);
                        try { ai = mux.addTrack(ext.getTrackFormat(at)); } catch (Exception ignored) { ai = -1; }
                    }
                    mux.start();
                    started = true;
                    ByteBuffer buf = ByteBuffer.allocate(2 << 20);
                    MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
                    long base = -1L;
                    while (true) {
                        int tr = ext.getSampleTrackIndex();
                        if (tr < 0) break;
                        buf.clear();
                        int n = ext.readSampleData(buf, 0);
                        if (n < 0) break;
                        long st = ext.getSampleTime();
                        if (base < 0) base = Math.max(0L, st);
                        long pts = Math.max(0L, st - base);
                        if (tr == vt || tr == ai || (tr == at && ai >= 0)) {
                            int outTrack = (tr == vt) ? vi : ai;
                            if (outTrack >= 0) {
                                info.set(0, n, pts, (ext.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC) != 0 ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0);
                                mux.writeSampleData(outTrack, buf, info);
                            }
                        }
                        ext.advance();
                    }
                    mux.stop();
                    started = false;
                }
            } finally {
                if (mux != null) try { if (started) mux.stop(); } catch (RuntimeException ignored) { }
                if (mux != null) mux.release();
                ext.release();
            }
            if (!remuxTmp.exists() || remuxTmp.length() < 8192) return;

            // Replace item output with the clean MP4 single file
            String oldOut = it.out;
            it.out = "";
            it.path = "";
            it.ext = "mp4";
            Sink dst = Sink.open(it);
            try (java.io.FileInputStream fis = new java.io.FileInputStream(remuxTmp)) {
                byte[] buf = new byte[128 * 1024];
                long off = 0;
                int n;
                while ((n = fis.read(buf)) > 0) {
                    Sink.write(dst.ch, ByteBuffer.wrap(buf, 0, n), off);
                    off += n;
                }
                dst.finish();
                it.done = off;
                it.total = off;
            } finally {
                dst.close();
            }
            if (!oldOut.isEmpty()) {
                try {
                    if (oldOut.startsWith("content://")) App.app.getContentResolver().delete(Uri.parse(oldOut), null, null);
                    else new File(oldOut).delete();
                } catch (RuntimeException ignored) { }
            }
        } catch (Throwable t) {
            Log.w(TAG, "remuxTsToMp4IfPossible fallback to TS: " + t.getMessage());
        } finally {
            remuxTmp.delete();
            if (srcCopy != null) srcCopy.delete();
        }
    }

    private static byte[] segment(Item it, Seg s, Map<String, byte[]> keys) throws Exception {
        byte[] data = get(it, s.url);
        if (s.key == null) return data;
        byte[] key = keys.get(s.key);
        if (key == null) { key = get(it, s.key); keys.put(s.key, key); }
        Cipher c = Cipher.getInstance("AES/CBC/PKCS5Padding");
        c.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(s.iv));
        return c.doFinal(data);
    }

    private static void writeIndex(Sink sink, Item it, List<Seg> segs) throws IOException {
        writePartialIndex(sink, it, segs, segs.size());
    }

    /** Writes a valid sidx box for the first completedCount segments while filling leftover reserved bytes with a valid free box. */
    static void writePartialIndex(Sink sink, Item it, List<Seg> segs, int completedCount) throws IOException {
        if (sink == null || sink.ch == null || it.scale <= 0) return;
        int totalRoom = 40 + 12 * segs.size();
        int n = Math.max(0, Math.min(completedCount, Math.min(segs.size(), it.sizes.length)));
        if (n <= 0) return;
        int sidxBytes = 40 + 12 * n;
        int freeBytes = totalRoom - sidxBytes;
        ByteBuffer b = ByteBuffer.allocate(totalRoom);
        b.putInt(sidxBytes).put("sidx".getBytes(StandardCharsets.ISO_8859_1)).putInt(0x01000000)
            .putInt(it.track).putInt(it.scale).putLong(it.pts0).putLong(0).putShort((short) 0).putShort((short) n);
        for (int i = 0; i < n; i++) {
            b.putInt((int) it.sizes[i]).putInt((int) Math.round(segs.get(i).dur * it.scale)).putInt(0x90000000);
        }
        if (freeBytes >= 8) {
            b.putInt(freeBytes).put("free".getBytes(StandardCharsets.ISO_8859_1));
            for (int k = 8; k < freeBytes; k++) b.put((byte) 0);
        }
        b.rewind();
        Sink.write(sink.ch, b, it.sidxAt);
    }

    private static long u32(byte[] d, int p) {
        return p < 0 || p + 4 > d.length ? 0 : (d[p] & 0xFFL) << 24 | (d[p + 1] & 0xFFL) << 16 | (d[p + 2] & 0xFFL) << 8 | (d[p + 3] & 0xFFL);
    }

    private static String fourcc(byte[] d, int p) {
        return p + 8 > d.length ? "" : new String(d, p + 4, 4, StandardCharsets.ISO_8859_1);
    }

    private static int[] box(byte[] d, int from, int to, String type) {
        for (int p = from; p + 8 <= to; ) {
            long size = u32(d, p);
            if (size == 0) size = to - p;
            if (size < 8 || p + size > to) return null;
            if (fourcc(d, p).equals(type)) return new int[]{p + 8, (int) (p + size)};
            p += (int) size;
        }
        return null;
    }

    private static int[] videoTrack(byte[] d) {
        int[] moov = box(d, 0, d.length, "moov");
        if (moov == null) return null;
        int[] first = null;
        for (int p = moov[0]; p + 8 <= moov[1]; ) {
            long size = u32(d, p);
            if (size < 8) break;
            int end = (int) Math.min(moov[1], p + size);
            if (fourcc(d, p).equals("trak")) {
                int[] tkhd = box(d, p + 8, end, "tkhd"), mdia = box(d, p + 8, end, "mdia");
                int[] mdhd = mdia == null ? null : box(d, mdia[0], mdia[1], "mdhd"), hdlr = mdia == null ? null : box(d, mdia[0], mdia[1], "hdlr");
                if (tkhd != null && mdhd != null) {
                    int[] t = {(int) u32(d, tkhd[0] + (d[tkhd[0]] == 1 ? 20 : 12)), (int) u32(d, mdhd[0] + (d[mdhd[0]] == 1 ? 20 : 12))};
                    if (t[1] > 0) {
                        if (first == null) first = t;
                        if (hdlr != null && hdlr[0] + 12 <= d.length && new String(d, hdlr[0] + 8, 4, StandardCharsets.ISO_8859_1).equals("vide")) return t;
                    }
                }
            }
            p += (int) size;
        }
        return first;
    }

    private static long firstTfdt(byte[] d, int trackId) {
        int[] moof = box(d, 0, d.length, "moof");
        if (moof == null) return 0;
        for (int p = moof[0]; p + 8 <= moof[1]; ) {
            long size = u32(d, p);
            if (size < 8) break;
            if (fourcc(d, p).equals("traf")) {
                int end = (int) Math.min(moof[1], p + size);
                int[] tfhd = box(d, p + 8, end, "tfhd"), tfdt = box(d, p + 8, end, "tfdt");
                if (tfhd != null && tfdt != null && u32(d, tfhd[0] + 4) == trackId) {
                    int q = tfdt[0];
                    return d[q] == 1 ? u32(d, q + 4) << 32 | u32(d, q + 8) : u32(d, q + 4);
                }
            }
            p += (int) size;
        }
        return 0;
    }

    private static byte[] ivFromNumber(long n) {
        byte[] iv = new byte[16];
        for (int i = 15; i >= 8; i--) { iv[i] = (byte) n; n >>= 8; }
        return iv;
    }

    private static byte[] ivFromHex(String hex) {
        if (hex == null) return null;
        hex = hex.replaceFirst("^0[xX]", "");
        while (hex.length() < 32) hex = "0" + hex;
        byte[] iv = new byte[16];
        for (int i = 0; i < 16; i++) iv[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
        return iv;
    }

    private static String attr(String line, String key) {
        Matcher m = Pattern.compile("[:,]" + key + "=(\"([^\"]*)\"|[^,]*)").matcher(line);
        return m.find() ? (m.group(2) != null ? m.group(2) : m.group(1)) : null;
    }

    private static String resolve(String base, String ref) throws IOException {
        if (ref == null) throw new IOException("a playlist line without an address");
        return new URL(new URL(base), ref).toString();
    }

    // ---- Requests & format inspection helpers ----

    private static HttpURLConnection connect(Item it, String url, long from, long to) throws IOException {
        String cur = url;
        for (int hop = 0; hop < 8; hop++) {
            HttpURLConnection c = Warp.connect(cur, Warp.proxyFor(String.valueOf(Uri.parse(cur).getHost())),
                NetSpeedGuard.connectTimeoutMs(12000), NetSpeedGuard.readTimeoutMs(30000));
            c.setInstanceFollowRedirects(false);
            c.setRequestProperty("Connection", "keep-alive");
            boolean hasCookie = false;
            boolean hasUa = false;
            boolean nativeUrl = YouTubeEngine.isNativeStreamUrl(cur);
            try {
                JSONObject h = new JSONObject(it.headers);
                for (Iterator<String> k = h.keys(); k.hasNext(); ) {
                    String key = k.next();
                    String val = h.getString(key);
                    if (nativeUrl
                        && ("Cookie".equalsIgnoreCase(key) || "Origin".equalsIgnoreCase(key) || "Referer".equalsIgnoreCase(key))) {
                        continue;
                    }
                    if ("Cookie".equalsIgnoreCase(key) && !val.isEmpty()) hasCookie = true;
                    if ("User-Agent".equalsIgnoreCase(key) && !val.isEmpty()) hasUa = true;
                    c.setRequestProperty(key, val);
                }
            } catch (JSONException ignored) { }
            if (nativeUrl || !hasUa) {
                try {
                    String matchedJson = YouTubeEngine.headersJsonForStreamUrl(cur, "");
                    if (matchedJson != null && matchedJson.trim().startsWith("{")) {
                        String matchedUa = new JSONObject(matchedJson).optString("User-Agent", "");
                        if (!matchedUa.isEmpty() && (nativeUrl || !hasUa)) {
                            c.setRequestProperty("User-Agent", matchedUa);
                        }
                    }
                } catch (Exception ignored) { }
            }
            try {
                if (!hasCookie && YouTubeEngine.shouldSendWebCookiesForStream(cur, it.headers)) {
                    String cookie = CookieManager.getInstance().getCookie(cur);
                    if (cookie != null && !cookie.isEmpty()) c.setRequestProperty("Cookie", cookie);
                }
            } catch (RuntimeException ignored) { }
            c.setRequestProperty("Accept-Encoding", "identity");
            if (from >= 0) c.setRequestProperty("Range", "bytes=" + from + "-" + (to >= 0 ? to : ""));
            int code = c.getResponseCode();
            String where = c.getHeaderField("Location");
            if (code >= 300 && code < 400 && where != null) {
                cur = new URL(new URL(cur), where).toString();
                c.disconnect();
                continue;
            }
            return c;
        }
        throw new IOException("too many redirects");
    }

    private static String fetchText(Item it, String url) throws IOException {
        HttpURLConnection c = connect(it, url, -1, -1);
        try {
            int code = c.getResponseCode();
            if (code != 200 && code != 206) throw new IOException("HTTP " + code);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[32768];
            int n;
            try (InputStream in = c.getInputStream()) {
                while ((n = in.read(b)) > 0 && out.size() < (4 << 20)) out.write(b, 0, n);
            }
            return out.toString("UTF-8").replace("\uFEFF", "").trim();
        } finally {
            c.disconnect();
        }
    }

    private static byte[] readHead(HttpURLConnection c, int maxBytes) {
        try {
            return readUpTo(c.getInputStream(), maxBytes);
        } catch (IOException e) {
            return new byte[0];
        }
    }

    private static byte[] readUpTo(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int total = 0, n;
        while (total < maxBytes && (n = in.read(buf, 0, Math.min(buf.length, maxBytes - total))) > 0) {
            out.write(buf, 0, n);
            total += n;
        }
        return out.toByteArray();
    }

    private static byte[] get(Item it, String url) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 5; attempt++) {
            if (it.stop) throw new Stopped();
            HttpURLConnection c = null;
            try {
                c = connect(it, url, -1, -1);
                int code = c.getResponseCode();
                if (code != 200 && code != 206) throw new IOException("HTTP " + code);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[128 * 1024];
                int n;
                try (InputStream in = c.getInputStream()) {
                    while ((n = in.read(b)) > 0) {
                        if (it.stop) throw new Stopped();
                        throttleDownloadBytes(n, it);
                        out.write(b, 0, n);
                    }
                }
                return out.toByteArray();
            } catch (Stopped e) {
                throw e;
            } catch (IOException e) {
                last = e;
                nap(400L * (attempt + 1), it);
            } finally {
                if (c != null) c.disconnect();
            }
        }
        throw last;
    }

    private static void nap(long ms, Item it) throws Stopped {
        for (long t = 0; t < ms; t += 100) {
            if (it.stop) throw new Stopped();
            try { Thread.sleep(100); } catch (InterruptedException e) { throw new Stopped(); }
        }
    }

    private static long parseTotalLength(HttpURLConnection c, int code) {
        if (code == 206) {
            String cr = c.getHeaderField("Content-Range");
            int slash = cr == null ? -1 : cr.lastIndexOf('/');
            if (slash > 0) try { return Long.parseLong(cr.substring(slash + 1).trim()); } catch (NumberFormatException ignored) { }
        }
        return c.getContentLengthLong();
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).trim();
    }

    private static boolean isM3u8Url(String url) {
        String p = lower(Sniffer.path(url));
        return p.endsWith(".m3u8") || p.endsWith(".m3u") || lower(url).contains(".m3u8?");
    }

    private static boolean isMpdUrl(String url) {
        String p = lower(Sniffer.path(url));
        return p.endsWith(".mpd") || lower(url).contains(".mpd?");
    }

    static String extFromUrl(String url) {
        if (url == null) return "";
        Matcher m = Pattern.compile("\\.(" + KNOWN_EXT_REGEX + "|m3u8|mpd)$").matcher(lower(Sniffer.path(url)));
        if (m.find()) return m.group(1);
        // Also inspect query params such as ?file=episode.mkv&name=video.mp4
        try {
            String decoded = URLDecoder.decode(url, "UTF-8").toLowerCase(Locale.ROOT);
            Matcher qm = Pattern.compile("\\.(" + KNOWN_EXT_REGEX + ")(?:[&#?]|$)").matcher(decoded);
            if (qm.find()) return qm.group(1);
        } catch (Exception ignored) { }
        return "";
    }

    private static String extFromContentDisposition(String cd) {
        if (cd == null || cd.isEmpty()) return "";
        Matcher m = Pattern.compile("filename\\*?=(?:utf-8''|\"?)([^\";\\r\\n]+)", Pattern.CASE_INSENSITIVE).matcher(cd);
        if (m.find()) {
            String fn = m.group(1).replace("\"", "").trim().toLowerCase(Locale.ROOT);
            int dot = fn.lastIndexOf('.');
            if (dot >= 0 && dot < fn.length() - 1) {
                String e = fn.substring(dot + 1);
                if (e.matches(KNOWN_EXT_REGEX)) return e;
            }
        }
        return "";
    }

    private static String extFromMime(String ct) {
        if (ct == null || ct.isEmpty()) return "";
        if (ct.contains("matroska")) return ct.startsWith("audio/") ? "mka" : "mkv";
        if (ct.contains("webm")) return "webm";
        if (ct.contains("mp2t")) return "ts";
        if (ct.contains("quicktime")) return "mov";
        if (ct.contains("x-msvideo") || ct.contains("avi")) return "avi";
        if (ct.contains("x-flv")) return "flv";
        if (ct.contains("3gpp")) return "3gp";
        if (ct.contains("x-m4v")) return "m4v";
        if (ct.contains("ogg")) return ct.startsWith("audio/") ? "ogg" : "ogv";
        if (ct.contains("mpeg") && !ct.contains("mpegurl")) return ct.startsWith("audio/") ? "mp3" : "mpg";
        if (ct.contains("mp4")) return ct.startsWith("audio/") ? "m4a" : "mp4";
        if (ct.contains("aac")) return "aac";
        if (ct.contains("flac")) return "flac";
        if (ct.contains("wav")) return "wav";
        return "";
    }

    private static String extFromMagicBytes(byte[] d) {
        if (d == null || d.length < 12) return "";
        // EBML header: 1A 45 DF A3 (Matroska / WebM)
        if ((d[0] & 0xFF) == 0x1A && (d[1] & 0xFF) == 0x45 && (d[2] & 0xFF) == 0xDF && (d[3] & 0xFF) == 0xA3) {
            String probe = new String(d, 0, Math.min(d.length, 4096), StandardCharsets.ISO_8859_1).toLowerCase(Locale.ROOT);
            return probe.contains("webm") ? "webm" : "mkv";
        }
        // ISO BMFF: ....ftyp
        if (d[4] == 'f' && d[5] == 't' && d[6] == 'y' && d[7] == 'p') {
            String brand = new String(d, 8, 4, StandardCharsets.ISO_8859_1);
            if ("qt  ".equals(brand)) return "mov";
            if ("M4A ".equals(brand)) return "m4a";
            if ("M4V ".equals(brand)) return "m4v";
            return "mp4";
        }
        if (d[0] == 'F' && d[1] == 'L' && d[2] == 'V') return "flv";
        if (d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F' && d[8] == 'A' && d[9] == 'V' && d[10] == 'I') return "avi";
        if (d[0] == 'O' && d[1] == 'g' && d[2] == 'g' && d[3] == 'S') return "ogv";
        if (d[0] == 0x47 && (d.length < 189 || d[188] == 0x47)) return "ts";
        return "";
    }

    private static boolean seemsText(String ct, byte[] head) {
        if (ct.contains("mpegurl") || ct.contains("xml") || ct.startsWith("text/")) return true;
        if (head.length == 0) return false;
        int ascii = 0, n = Math.min(head.length, 256);
        for (int i = 0; i < n; i++) {
            int b = head[i] & 0xFF;
            if ((b >= 32 && b < 127) || b == '\n' || b == '\r' || b == '\t' || b >= 0xC0) ascii++;
        }
        return ascii > n * 0.85;
    }

    // ---- Names ----

    static String safeName(String name) {
        String s = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "").replaceAll("\\s+", " ").trim().replaceAll("^[.\\s]+|[.\\s]+$", "");
        if (s.length() > 120) s = s.substring(0, 120).trim();
        return s.isEmpty() ? "NEXUS video" : s;
    }

    static String expectedExt(String url, boolean dash) {
        String e = extFromUrl(url);
        if (!e.isEmpty() && !e.equals("m3u8") && !e.equals("mpd")) return e;
        if (dash || isMpdUrl(url)) return "mp4";
        if (isM3u8Url(url)) return "ts";
        return "mp4";
    }

    static String pathOf(Item it) {
        if (it.path.startsWith("/sdcard/")) it.path = root() + it.path.substring(7);
        if (!it.path.isEmpty() || it.out.isEmpty()) return it.path;
        if (!it.out.startsWith("content://")) return it.path = it.out;
        try (android.database.Cursor c = App.app.getContentResolver().query(Uri.parse(it.out),
            new String[]{MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) it.path = root() + "/" + c.getString(0) + c.getString(1);
        } catch (RuntimeException ignored) { }
        return it.path;
    }

    static String mimeOf(String ext) {
        switch (ext == null ? "" : ext.toLowerCase(Locale.ROOT)) {
            case "ts":
            case "m2ts":
            case "mts": return "video/mp2t";
            case "mkv": return "video/x-matroska";
            case "mka": return "audio/x-matroska";
            case "webm": return "video/webm";
            case "flv": return "video/x-flv";
            case "avi": return "video/x-msvideo";
            case "mov": return "video/quicktime";
            case "3gp": return "video/3gpp";
            case "ogv": return "video/ogg";
            case "ogg":
            case "opus": return "audio/ogg";
            case "mpg":
            case "mpeg": return "video/mpeg";
            case "wmv": return "video/x-ms-wmv";
            case "mp3": return "audio/mpeg";
            case "m4a": return "audio/mp4";
            case "aac": return "audio/aac";
            case "flac": return "audio/flac";
            case "wav": return "audio/wav";
            default: return "video/mp4";
        }
    }

    // ---- File storage Sink ----

    static final class Sink implements java.io.Closeable {
        FileChannel ch;
        Uri uri;
        private ParcelFileDescriptor pfd;
        private RandomAccessFile raf;
        private FileOutputStream fos;

        static Sink open(File f) throws IOException {
            Sink s = new Sink();
            s.raf = new RandomAccessFile(f, "rw");
            s.ch = s.raf.getChannel();
            return s;
        }

        java.io.FileDescriptor fd() throws IOException {
            return pfd != null ? pfd.getFileDescriptor() : raf.getFD();
        }

        static Sink open(Item it) throws IOException {
            if (it.out.isEmpty()) create(it);
            Sink s = new Sink();
            if (it.out.startsWith("content://")) {
                s.uri = Uri.parse(it.out);
                s.pfd = App.app.getContentResolver().openFileDescriptor(s.uri, "rw");
                if (s.pfd == null) throw new IOException("the file cannot be opened");
                s.fos = new FileOutputStream(s.pfd.getFileDescriptor());
                s.ch = s.fos.getChannel();
            } else {
                s.raf = new RandomAccessFile(new File(it.out), "rw");
                s.ch = s.raf.getChannel();
            }
            return s;
        }

        private static void create(Item it) throws IOException {
            String file = it.name + "." + it.ext;
            boolean isAud = it.isAudioItem();
            if (Build.VERSION.SDK_INT >= 29) {
                String rel = isAud ? (Environment.DIRECTORY_MUSIC + "/NEXUS/")
                    : (folder().endsWith("/") ? folder() : folder() + "/");
                String mime = (isAud && "webm".equalsIgnoreCase(it.ext)) ? "audio/webm" : mimeOf(it.ext);
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, file);
                v.put(MediaStore.MediaColumns.MIME_TYPE, mime);
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, rel);
                v.put(MediaStore.MediaColumns.IS_PENDING, 1);
                Uri collection = isAud
                    ? ("webm".equalsIgnoreCase(it.ext) || "mka".equalsIgnoreCase(it.ext)
                        ? MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY))
                    : (rel.startsWith("Movies/")
                        ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                        : MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY));
                try {
                    Uri u = App.app.getContentResolver().insert(collection, v);
                    if (u != null) { it.out = u.toString(); pathOf(it); return; }
                } catch (RuntimeException e) {
                    Log.w(TAG, "folder " + rel, e);
                }
            }
            File dir = new File(App.app.getExternalFilesDir(isAud ? Environment.DIRECTORY_MUSIC : Environment.DIRECTORY_MOVIES), "NEXUS");
            dir.mkdirs();
            File f = new File(dir, file);
            for (int n = 2; f.exists(); n++) f = new File(dir, it.name + " (" + n + ")." + it.ext);
            it.out = f.getAbsolutePath();
            it.path = it.out;
        }

        static void write(FileChannel ch, ByteBuffer b, long at) throws IOException {
            while (b.hasRemaining()) at += ch.write(b, at);
        }

        void finish() {
            if (uri == null) return;
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            App.app.getContentResolver().update(uri, v, null, null);
        }

        @Override public void close() {
            try { if (ch != null) ch.close(); } catch (IOException ignored) { }
            try { if (fos != null) fos.close(); } catch (IOException ignored) { }
            try { if (pfd != null) pfd.close(); } catch (IOException ignored) { }
            try { if (raf != null) raf.close(); } catch (IOException ignored) { }
        }

        static void delete(Item it) {
            tmp(it, "v").delete();
            tmp(it, "a").delete();
            tmp(it, "partial.mp4").delete();
            tmp(it, "remux.mp4").delete();
            tmp(it, "src.ts").delete();
            if ("torrent".equals(it.kind)) TorrentEngine.deleteItem(it);
            if (it.out.isEmpty()) return;
            try {
                if (it.out.startsWith("content://")) App.app.getContentResolver().delete(Uri.parse(it.out), null, null);
                else new File(it.out).delete();
            } catch (RuntimeException e) {
                Log.w(TAG, "delete " + it.out, e);
            }
        }
    }

    /** Returns true if enough media bytes exist on disk (even for paused/failed HLS, .m3u8, DASH, or Torrent) to play immediately. */
    static boolean hasPlayableData(Item it) {
        if (it == null) return false;
        if ("done".equals(it.status)) return it.out != null && !it.out.isEmpty();
        if ("torrent".equals(it.kind)) return TorrentEngine.hasPlayablePartial(it);
        if ("file".equals(it.kind) && it.pos != null && it.pos.length > 0 && it.from != null && it.from.length > 0) {
            // Ensure contiguous data starting from byte 0 exists before allowing progressive playback
            if ((it.pos[0] - it.from[0]) < 16 * 1024) return false;
        }
        File v = tmp(it, "v");
        if (v.exists() && v.length() >= 16 * 1024) return true;
        if (it.out != null && !it.out.isEmpty()) {
            if (it.out.startsWith("content://")) return it.doneBytes() >= 16 * 1024;
            File f = new File(it.out);
            return f.exists() && f.length() >= 16 * 1024;
        }
        return false;
    }

    /** Resolves or builds a locally playable URI for a partial (or completed) download so disconnected HLS/Torrent/File items play up to where downloaded. Call off main thread. */
    static String preparePartialPlayable(Item it) {
        if (it == null) return null;
        if ("done".equals(it.status) && !it.out.isEmpty()) {
            return it.out.startsWith("content://") ? it.out : Uri.fromFile(new File(it.out)).toString();
        }
        if ("torrent".equals(it.kind)) {
            File tf = TorrentEngine.resolveFileForStreaming(it);
            return tf != null && tf.exists() && tf.length() >= 16 * 1024 ? Uri.fromFile(tf).toString() : null;
        }
        File v = tmp(it, "v");
        if (v.exists() && v.length() >= 16 * 1024) {
            File a = tmp(it, "a");
            if (a.exists() && a.length() >= 4096) {
                File partial = tmp(it, "partial.mp4");
                try (Sink ps = Sink.open(partial)) {
                    ps.ch.truncate(0);
                    muxFiles(v, a, ps.fd(), "webm".equalsIgnoreCase(it.ext), null, true);
                    if (partial.exists() && partial.length() >= 8192) {
                        return Uri.fromFile(partial).toString();
                    }
                } catch (Throwable t) {
                    Log.w(TAG, "partial mux fallback to video-only: " + t.getMessage());
                }
            }
            return Uri.fromFile(v).toString();
        }
        if (it.out != null && !it.out.isEmpty()) {
            if (it.out.startsWith("content://")) return it.doneBytes() >= 16 * 1024 ? it.out : null;
            File f = new File(it.out);
            if (f.exists() && f.length() >= 16 * 1024) return Uri.fromFile(f).toString();
        }
        return null;
    }

    /** Copies or registers a completed video (HTTP, HLS, DASH, or Torrent) into the Android Gallery (Movies/NEXUS). */
    static boolean exportToGallery(Item it) {
        if (it == null || it.out == null || it.out.isEmpty()) return false;
        String ext = (it.ext == null || it.ext.isEmpty()) ? "mp4" : it.ext.toLowerCase(Locale.ROOT);
        if (ext.matches("mp3|m4a|aac|flac|ogg|opus|wav|mka")) return false;
        if (it.out.startsWith("content://") && it.out.contains("/video/")) {
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.MediaColumns.IS_PENDING, 0);
                    App.app.getContentResolver().update(Uri.parse(it.out), v, null, null);
                } catch (RuntimeException ignored) { }
            }
            return true;
        }
        String fileName = safeName(it.name) + "." + ext;
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues v = new ContentValues();
            v.put(MediaStore.MediaColumns.DISPLAY_NAME, fileName);
            v.put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(ext));
            v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/NEXUS/");
            v.put(MediaStore.MediaColumns.IS_PENDING, 1);
            Uri collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            Uri dstUri = null;
            try {
                dstUri = App.app.getContentResolver().insert(collection, v);
                if (dstUri == null) return false;
                try (InputStream in = it.out.startsWith("content://")
                    ? App.app.getContentResolver().openInputStream(Uri.parse(it.out))
                    : new java.io.FileInputStream(new File(it.out));
                     java.io.OutputStream out = App.app.getContentResolver().openOutputStream(dstUri)) {
                    if (in == null || out == null) throw new IOException("stream null");
                    byte[] buf = new byte[128 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                    out.flush();
                }
                ContentValues done = new ContentValues();
                done.put(MediaStore.MediaColumns.IS_PENDING, 0);
                App.app.getContentResolver().update(dstUri, done, null, null);
                String oldOut = it.out;
                it.out = dstUri.toString();
                it.path = root() + "/Movies/NEXUS/" + fileName;
                if ("torrent".equals(it.kind) && !oldOut.startsWith("content://") && !TorrentStreamServer.isStreaming(it.id)) {
                    TorrentEngine.deleteItem(it);
                }
                save();
                return true;
            } catch (Exception e) {
                Log.w(TAG, "exportToGallery failed", e);
                if (dstUri != null) try { App.app.getContentResolver().delete(dstUri, null, null); } catch (RuntimeException ignored) { }
                return false;
            }
        } else {
            try {
                File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "NEXUS");
                dir.mkdirs();
                File dst = new File(dir, fileName);
                for (int n = 2; dst.exists(); n++) dst = new File(dir, safeName(it.name) + " (" + n + ")." + ext);
                File src = new File(it.out);
                if (!src.exists()) return false;
                try (InputStream in = new java.io.FileInputStream(src);
                     FileOutputStream out = new FileOutputStream(dst)) {
                    byte[] buf = new byte[128 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                android.media.MediaScannerConnection.scanFile(App.app, new String[]{dst.getAbsolutePath()}, new String[]{mimeOf(ext)}, null);
                it.out = dst.getAbsolutePath();
                it.path = dst.getAbsolutePath();
                if ("torrent".equals(it.kind) && !TorrentStreamServer.isStreaming(it.id)) TorrentEngine.deleteItem(it);
                save();
                return true;
            } catch (Exception e) {
                Log.w(TAG, "exportToGallery legacy failed", e);
                return false;
            }
        }
    }
}
