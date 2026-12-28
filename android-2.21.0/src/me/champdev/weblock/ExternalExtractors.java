package me.champdev.weblock;

import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * #3 External & Updateable Web Extractors Engine.
 *
 * Replaces fragile hardcoded HTML scrapers with hot-updateable JSON definitions
 * (can be synced from remote GitHub/JSON repositories without recompiling the APK).
 *
 * Security & Child-Safety:
 * - Any extractor tagged `"nsfw": true` is strictly hidden and blocked whenever
 *   `Profiles.isKidActive()` is true.
 * - Safe bounded regex evaluation & URL validation (http/https only).
 */
public final class ExternalExtractors {

    private static final String TAG = "ExternalExtractors";
    private static final String PREF_EXTRACTORS_JSON = "nexus_external_extractors_v1";
    private static final String PREF_REPOS_JSON = "nexus_external_extractor_repos_v1";

    static final String CAT_ALL = "all";
    static final String CAT_DORAMA = "dorama";
    static final String CAT_ANIME = "anime";
    static final String CAT_MANGA = "manga";
    static final String CAT_VIDEO = "video";
    static final String CAT_HENTAI = "hentai";

    public static final class ExtractorDef {
        public String id = "";
        public String name = "";
        public String category = CAT_VIDEO;
        public String repoUrl = "builtin";
        public String homeUrl = "";
        public String searchTemplate = "";
        public boolean nsfw;
        public boolean enabled = true;
        public int version = 1;
        public final List<String> domains = new ArrayList<>();
        public String titleRegex = "";
        public String posterRegex = "";
        public String mediaRegex = "";
        public String searchItemRegex = "";
        public final Map<String, String> headers = new LinkedHashMap<>();

        boolean matchesHost(String host) {
            if (host == null || host.isEmpty()) return false;
            String low = host.toLowerCase(Locale.ROOT);
            for (String d : domains) {
                String clean = d == null ? "" : d.toLowerCase(Locale.ROOT).trim();
                if (!clean.isEmpty() && (low.equals(clean) || low.endsWith("." + clean))) return true;
            }
            return false;
        }
    }

    public static final class RepoSource {
        public String url = "";
        public String name = "";
        public long lastSyncMs;
        public int extractorCount;
        public String lastError = "";
    }

    static final class ExtractionResult {
        boolean matched;
        boolean blockedByKidMode;
        String extractorId = "";
        String extractorName = "";
        String sourceUrl = "";
        String title = "";
        String poster = "";
        String error = "";
        final List<String> mediaUrls = new ArrayList<>();
    }

    static final class SyncResult {
        boolean success;
        int addedOrUpdated;
        String repoName = "";
        String message = "";
    }

    private ExternalExtractors() { }

    static String defaultBuiltInJson() {
        try {
            JSONArray arr = new JSONArray();
            arr.put(toJson(builtIn("doramaslatinox", "DoramasLatinoX", CAT_DORAMA, false,
                "https://doramaslatinox.com/", "https://doramaslatinox.com/?s={q}",
                new String[]{"doramaslatinox.com"},
                "(https?://[^\"'\\s<>]+\\.(?:m3u8|mp4|mpd)(?:\\?[^\"'\\s<>]*)?)")));
            arr.put(toJson(builtIn("doramasmp4", "DoramasMP4", CAT_DORAMA, false,
                "https://doramasmp4.cyou/", "https://doramasmp4.cyou/?s={q}",
                new String[]{"doramasmp4.cyou", "doramasprincess.com", "doramasflix-tv.com", "tudorama.com", "mundodramaplus.com"},
                "(https?://[^\"'\\s<>]+\\.(?:m3u8|mp4|mpd)(?:\\?[^\"'\\s<>]*)?)")));
            arr.put(toJson(builtIn("doramasyt_asia", "DoramasYT & Dramacool", CAT_DORAMA, false,
                "https://doramasyt.com/", "https://doramasyt.com/buscar?q={q}",
                new String[]{"doramasyt.com", "dramacool9.co.za"},
                "(https?://[^\"'\\s<>]+\\.(?:m3u8|mp4)(?:\\?[^\"'\\s<>]*)?)")));
            arr.put(toJson(builtIn("anime_universal", "AnimeFLV / JKAnime / TioAnime", CAT_ANIME, false,
                "https://www3.animeflv.net/", "https://www3.animeflv.net/browse?q={q}",
                new String[]{"animeflv.net", "www3.animeflv.net", "jkanime.net", "tioanime.com"},
                "(https?://[^\"'\\s<>]+\\.(?:m3u8|mp4)(?:\\?[^\"'\\s<>]*)?)")));
            arr.put(toJson(builtIn("manga_readers", "MangaDex / TMO / InManga", CAT_MANGA, false,
                "https://mangadex.org/", "https://mangadex.org/titles?q={q}",
                new String[]{"mangadex.org", "visortmo.com", "lectortmo.com"},
                "(https?://[^\"'\\s<>]+\\.(?:webp|jpg|jpeg|png)(?:\\?[^\"'\\s<>]*)?)")));
            arr.put(toJson(builtIn("video_mirrors", "Dailymotion / OK.ru / Streamtape", CAT_VIDEO, false,
                "https://www.dailymotion.com/", "https://www.dailymotion.com/search/{q}",
                new String[]{"dailymotion.com", "ok.ru", "streamtape.com", "voe.sx", "filemoon.sx"},
                "(https?://[^\"'\\s<>]+\\.(?:m3u8|mp4)(?:\\?[^\"'\\s<>]*)?)")));
            JSONObject root = new JSONObject();
            root.put("schemaVersion", 1);
            root.put("name", "NEXUS Extractores Base (Doramas · Anime · Manga · Video)");
            root.put("version", 3);
            root.put("extractors", arr);
            return root.toString();
        } catch (Throwable t) {
            return "{\"schemaVersion\":1,\"extractors\":[]}";
        }
    }

    private static ExtractorDef builtIn(String id, String name, String cat, boolean nsfw,
                                        String home, String search, String[] domains, String mediaRx) {
        ExtractorDef d = new ExtractorDef();
        d.id = id;
        d.name = name;
        d.category = cat;
        d.nsfw = nsfw;
        d.enabled = true;
        d.repoUrl = "builtin";
        d.version = 1;
        d.homeUrl = home;
        d.searchTemplate = search;
        Collections.addAll(d.domains, domains);
        d.titleRegex = "property=[\"']og:title[\"'][^>]*content=[\"']([^\"']+)[\"']";
        d.posterRegex = "property=[\"']og:image[\"'][^>]*content=[\"']([^\"']+)[\"']";
        d.mediaRegex = mediaRx;
        return d;
    }

    static synchronized List<ExtractorDef> all(boolean respectKidMode) {
        List<ExtractorDef> list = loadStoredExtractors();
        boolean changed = false;
        if (list.isEmpty()) {
            importJson(defaultBuiltInJson(), "builtin");
            list = loadStoredExtractors();
        } else {
            int before = list.size();
            list.removeIf(e -> "hentai_uncensored".equals(e.id) || CAT_HENTAI.equalsIgnoreCase(e.category));
            if (list.size() != before) changed = true;
            // Auto-merge any missing built-in sources
            try {
                JSONObject root = new JSONObject(defaultBuiltInJson());
                JSONArray arr = root.optJSONArray("extractors");
                java.util.Set<String> ids = new java.util.HashSet<>();
                for (ExtractorDef e : list) ids.add(e.id);
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        ExtractorDef def = fromJson(arr.optJSONObject(i), "builtin");
                        if (def != null && !ids.contains(def.id)) {
                            def.enabled = true;
                            list.add(def);
                            ids.add(def.id);
                            changed = true;
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }
        // Sources are always active automatically and cannot be disabled
        for (ExtractorDef e : list) {
            if (!e.enabled) {
                e.enabled = true;
                changed = true;
            }
        }
        if (changed) saveExtractors(list);
        if (!respectKidMode || !Profiles.isKidActive()) return list;
        List<ExtractorDef> filtered = new ArrayList<>();
        for (ExtractorDef e : list) {
            if (!e.nsfw && !CAT_HENTAI.equalsIgnoreCase(e.category)) {
                filtered.add(e);
            }
        }
        return filtered;
    }

    static List<ExtractorDef> byCategory(String category) {
        List<ExtractorDef> base = all(true);
        if (category == null || category.isEmpty() || CAT_ALL.equals(category)) return base;
        List<ExtractorDef> out = new ArrayList<>();
        for (ExtractorDef e : base) {
            if (category.equalsIgnoreCase(e.category)) out.add(e);
        }
        return out;
    }

    static synchronized void setExtractorEnabled(String id, boolean enabled) {
        if (id == null) return;
        List<ExtractorDef> list = all(false);
        for (ExtractorDef e : list) {
            e.enabled = true; // Sources stay active automatically
        }
        saveExtractors(list);
    }

    static ExtractorDef matchForUrl(String url) {
        if (url == null || url.trim().isEmpty()) return null;
        String host;
        try {
            host = Uri.parse(url.trim()).getHost();
        } catch (Throwable t) {
            return null;
        }
        if (host == null || host.isEmpty()) return null;
        for (ExtractorDef e : all(false)) {
            if (e.matchesHost(host)) return e;
        }
        return null;
    }

    /** Parses & merges an external JSON repository definition cleanly without touching the APK. */
    static synchronized SyncResult importJson(String rawJson, String repoUrl) {
        SyncResult res = new SyncResult();
        if (rawJson == null || !rawJson.trim().startsWith("{")) {
            res.message = "JSON de repositorio inválido";
            return res;
        }
        try {
            JSONObject root = new JSONObject(rawJson);
            res.repoName = root.optString("name", "Repositorio Externo");
            JSONArray arr = root.optJSONArray("extractors");
            if (arr == null || arr.length() == 0) {
                res.message = "El JSON no contiene extractores válidos";
                return res;
            }
            Map<String, ExtractorDef> map = new LinkedHashMap<>();
            for (ExtractorDef existing : loadStoredExtractors()) {
                existing.enabled = true;
                map.put(existing.id, existing);
            }
            int updated = 0;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject obj = arr.optJSONObject(i);
                if (obj == null) continue;
                ExtractorDef def = fromJson(obj, repoUrl);
                if (def == null) continue;
                def.enabled = true; // Always auto-enabled
                map.put(def.id, def);
                updated++;
            }
            saveExtractors(new ArrayList<>(map.values()));
            if (repoUrl != null && !repoUrl.isEmpty() && !"builtin".equals(repoUrl)) {
                recordRepoSync(repoUrl, res.repoName, updated, "");
            }
            res.success = updated > 0;
            res.addedOrUpdated = updated;
            res.message = updated + " extractores sincronizados desde " + res.repoName;
        } catch (Throwable t) {
            res.message = "Error leyendo JSON: " + t.getMessage();
            if (repoUrl != null && !repoUrl.isEmpty() && !"builtin".equals(repoUrl)) {
                recordRepoSync(repoUrl, repoUrl, 0, res.message);
            }
        }
        return res;
    }

    /** Downloads and applies an external JSON extractor repository URL over HTTP/HTTPS/WARP. */
    static SyncResult syncRepository(String repoUrl) {
        SyncResult res = new SyncResult();
        String clean = repoUrl == null ? "" : repoUrl.trim();
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) {
            res.message = "URL de repositorio inválida (debe iniciar con http:// o https://)";
            return res;
        }
        try (java.io.InputStream in = Warp.openPublic(
                clean,
                NetSpeedGuard.isUltraSlow() ? 16000 : 9000,
                NetSpeedGuard.isUltraSlow() ? 25000 : 14000,
                "application/json")) {
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null && sb.length() < 1_500_000) {
                    sb.append(line).append('\n');
                }
            }
            return importJson(sb.toString(), clean);
        } catch (Throwable t) {
            res.message = "Error de red: " + t.getMessage();
            recordRepoSync(clean, clean, 0, res.message);
            return res;
        }
    }

    static List<RepoSource> syncedRepositories() {
        List<RepoSource> list = new ArrayList<>();
        if (App.prefs == null) return list;
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_REPOS_JSON, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                RepoSource rs = new RepoSource();
                rs.url = o.optString("url", "");
                rs.name = o.optString("name", "");
                rs.lastSyncMs = o.optLong("lastSyncMs", 0L);
                rs.extractorCount = o.optInt("count", 0);
                rs.lastError = o.optString("error", "");
                if (!rs.url.isEmpty()) list.add(rs);
            }
        } catch (Throwable ignored) { }
        return list;
    }

    /**
     * Runs matching JSON-defined extractor against URL (or preloaded HTML for offline/unit tests).
     * Blocks NSFW extractors automatically in Kid profiles.
     */
    static ExtractionResult extractMedia(String url, String preloadedHtml) {
        ExtractionResult out = new ExtractionResult();
        out.sourceUrl = url == null ? "" : url.trim();
        ExtractorDef def = matchForUrl(out.sourceUrl);
        if (def == null) {
            out.matched = false;
            return out;
        }
        out.matched = true;
        out.extractorId = def.id;
        out.extractorName = def.name;

        if (Profiles.isKidActive() && (def.nsfw || CAT_HENTAI.equalsIgnoreCase(def.category))) {
            out.blockedByKidMode = true;
            out.error = "Bloqueado por control parental (Perfil Infantil)";
            return out;
        }

        String html = preloadedHtml;
        if (html == null) {
            html = fetchWithHeaders(out.sourceUrl, def.headers);
        }
        if (html == null || html.isEmpty()) {
            out.error = "No se pudo obtener HTML del proveedor " + def.name;
            return out;
        }

        if (!def.titleRegex.isEmpty()) {
            String t = firstMatch(def.titleRegex, html);
            if (!t.isEmpty()) out.title = t;
        }
        if (out.title.isEmpty()) {
            out.title = NexusLinkDownloader.extractHtmlMetaTitle(html, def.name);
        }
        if (!def.posterRegex.isEmpty()) {
            String p = firstMatch(def.posterRegex, html);
            if (!p.isEmpty()) out.poster = Warp.normalizeUrl(p);
        }

        if (!def.mediaRegex.isEmpty()) {
            try {
                Matcher m = Pattern.compile(def.mediaRegex, Pattern.CASE_INSENSITIVE).matcher(html);
                while (m.find() && out.mediaUrls.size() < 12) {
                    String g = m.groupCount() >= 1 ? m.group(1) : m.group(0);
                    if (g == null) continue;
                    String clean = g.replace("\\u0026", "&").replace("\\/", "/").trim();
                    if ((clean.startsWith("http://") || clean.startsWith("https://")) && !out.mediaUrls.contains(clean)) {
                        out.mediaUrls.add(clean);
                    }
                }
            } catch (Throwable t) {
                Log.w(TAG, "Regex media parse error in " + def.id, t);
            }
        }
        return out;
    }

    static void resetToBuiltInDefaults() {
        if (App.prefs != null) {
            App.prefs.edit().remove(PREF_EXTRACTORS_JSON).remove(PREF_REPOS_JSON).apply();
        }
        importJson(defaultBuiltInJson(), "builtin");
    }

    private static String fetchWithHeaders(String url, Map<String, String> headers) {
        if (headers == null || headers.isEmpty()) {
            try (java.io.InputStream in = Warp.openPublic(
                    url,
                    NetSpeedGuard.isUltraSlow() ? 14000 : 7000,
                    NetSpeedGuard.isUltraSlow() ? 20000 : 10000)) {
                StringBuilder sb = new StringBuilder();
                try (BufferedReader br = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = br.readLine()) != null && sb.length() < 900_000) sb.append(line).append('\n');
                }
                return sb.toString();
            } catch (Throwable ignored) {
                return "";
            }
        }
        HttpURLConnection conn = null;
        try {
            int cMs = NetSpeedGuard.isUltraSlow() ? 14000 : 7000;
            int rMs = NetSpeedGuard.isUltraSlow() ? 20000 : 10000;
            conn = (Warp.state == Warp.State.ON && Warp.port > 0)
                ? Warp.open(url)
                : Warp.connect(url, java.net.Proxy.NO_PROXY, cMs, rMs);
            for (Map.Entry<String, String> e : headers.entrySet()) {
                conn.setRequestProperty(e.getKey(), e.getValue());
            }
            if (conn.getResponseCode() >= 400) return "";
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(NetSpeedGuard.openDecodedStream(conn), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null && sb.length() < 900_000) sb.append(line).append('\n');
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return "";
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String firstMatch(String regex, String text) {
        try {
            Matcher m = Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(text);
            if (m.find()) {
                return (m.groupCount() >= 1 ? m.group(1) : m.group(0)).trim();
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private static List<ExtractorDef> loadStoredExtractors() {
        List<ExtractorDef> list = new ArrayList<>();
        if (App.prefs == null) return list;
        try {
            String raw = App.prefs.getString(PREF_EXTRACTORS_JSON, "");
            if (raw.isEmpty()) return list;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                ExtractorDef d = fromJson(arr.optJSONObject(i), "stored");
                if (d != null) list.add(d);
            }
        } catch (Throwable ignored) { }
        return list;
    }

    private static void saveExtractors(List<ExtractorDef> list) {
        if (App.prefs == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (ExtractorDef d : list) arr.put(toJson(d));
            App.prefs.edit().putString(PREF_EXTRACTORS_JSON, arr.toString()).apply();
        } catch (Throwable ignored) { }
    }

    private static ExtractorDef fromJson(JSONObject o, String fallbackRepo) {
        if (o == null) return null;
        String id = o.optString("id", "").trim();
        String name = o.optString("name", "").trim();
        if (id.isEmpty() || name.isEmpty()) return null;
        ExtractorDef d = new ExtractorDef();
        d.id = id;
        d.name = name;
        d.category = o.optString("category", CAT_VIDEO).toLowerCase(Locale.ROOT);
        d.repoUrl = o.optString("repoUrl", fallbackRepo == null ? "builtin" : fallbackRepo);
        d.homeUrl = o.optString("homeUrl", "");
        d.searchTemplate = o.optString("searchTemplate", "");
        d.nsfw = o.optBoolean("nsfw", CAT_HENTAI.equals(d.category));
        d.enabled = true;
        d.version = o.optInt("version", 1);
        d.titleRegex = o.optString("titleRegex", "");
        d.posterRegex = o.optString("posterRegex", "");
        d.mediaRegex = o.optString("mediaRegex", "");
        d.searchItemRegex = o.optString("searchItemRegex", "");
        JSONArray doms = o.optJSONArray("domains");
        if (doms != null) {
            for (int i = 0; i < doms.length(); i++) {
                String dom = doms.optString(i, "").trim();
                if (!dom.isEmpty()) d.domains.add(dom);
            }
        }
        JSONObject hdrs = o.optJSONObject("headers");
        if (hdrs != null) {
            Iterator<String> keys = hdrs.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = hdrs.optString(k, "");
                if (!k.isEmpty() && !v.isEmpty()) d.headers.put(k, v);
            }
        }
        return d;
    }

    private static JSONObject toJson(ExtractorDef d) throws Exception {
        JSONObject o = new JSONObject();
        o.put("id", d.id);
        o.put("name", d.name);
        o.put("category", d.category);
        o.put("repoUrl", d.repoUrl);
        o.put("homeUrl", d.homeUrl);
        o.put("searchTemplate", d.searchTemplate);
        o.put("nsfw", d.nsfw);
        o.put("enabled", d.enabled);
        o.put("version", d.version);
        o.put("titleRegex", d.titleRegex);
        o.put("posterRegex", d.posterRegex);
        o.put("mediaRegex", d.mediaRegex);
        o.put("searchItemRegex", d.searchItemRegex);
        o.put("domains", new JSONArray(d.domains));
        o.put("headers", new JSONObject(d.headers));
        return o;
    }

    private static void recordRepoSync(String url, String name, int count, String error) {
        if (App.prefs == null) return;
        try {
            List<RepoSource> list = syncedRepositories();
            RepoSource match = null;
            for (RepoSource rs : list) {
                if (url.equals(rs.url)) { match = rs; break; }
            }
            if (match == null) {
                match = new RepoSource();
                match.url = url;
                list.add(match);
            }
            if (name != null && !name.isEmpty()) match.name = name;
            match.lastSyncMs = System.currentTimeMillis();
            match.extractorCount = count;
            match.lastError = error == null ? "" : error;

            JSONArray arr = new JSONArray();
            for (RepoSource rs : list) {
                JSONObject o = new JSONObject();
                o.put("url", rs.url);
                o.put("name", rs.name);
                o.put("lastSyncMs", rs.lastSyncMs);
                o.put("count", rs.extractorCount);
                o.put("error", rs.lastError);
                arr.put(o);
            }
            App.prefs.edit().putString(PREF_REPOS_JSON, arr.toString()).apply();
        } catch (Throwable ignored) { }
    }
}
