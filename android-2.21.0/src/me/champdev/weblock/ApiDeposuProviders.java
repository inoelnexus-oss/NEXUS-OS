package me.champdev.weblock;

import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Verified public, keyless API providers curated from apideposu.com:
 * 1) Archive.org (movies/animation direct MP4/MKV streams + classic film catalog)
 * 2) TVmaze (global TV series search with IMDb bridge for instant Stremio/P2P streams)
 * 3) Shikimori (anime catalog search + Kitsu bridge)
 * 4) OpenLigaDB (live & recent European football match scores for the Sports tab)
 */
final class ApiDeposuProviders {
    private static final String TAG = "ApiDeposu";

    static final class MatchFixture {
        String league = "", home = "", away = "", kickoff = "", status = "";
        int homeScore = -1, awayScore = -1;
        boolean finished;
    }

    // ---- 1. Archive.org (Direct playable MP4/MKV streams + public cinema catalog) ----

    static List<Catalog.Title> searchArchive(String query, int limit) {
        String cleanQ = query == null ? "" : query.trim();
        String cacheKey = "ia_search:" + cleanQ.toLowerCase(Locale.ROOT) + ":" + limit;
        if (!cleanQ.isEmpty()) {
            List<Catalog.Title> cached = OfflineCache.loadTitleList(cacheKey);
            if (!cached.isEmpty()) return cached;
        }
        String lucene = cleanQ.isEmpty()
            ? "collection:(feature_films OR classic_tv OR animationandcartoons) AND mediatype:movies"
            : "(collection:(feature_films OR classic_tv OR animationandcartoons OR moviesandfilms)) AND mediatype:movies AND title:(" + cleanQ + ")";
        String url = "https://archive.org/advancedsearch.php?q=" + Uri.encode(lucene)
            + "&fl[]=identifier,title,year,description,downloads&sort[]=downloads+desc&rows=" + limit + "&output=json";
        List<Catalog.Title> out = new ArrayList<>();
        try {
            String raw = readUrl(url, 5500, 9000, null);
            if (raw == null) return out;
            JSONArray docs = new JSONObject(raw).getJSONObject("response").getJSONArray("docs");
            for (int i = 0; i < docs.length(); i++) {
                JSONObject d = docs.getJSONObject(i);
                String id = d.optString("identifier");
                String title = d.optString("title");
                if (id.isEmpty() || title.isEmpty()) continue;
                Catalog.Title t = new Catalog.Title();
                t.id = "ia:" + id;
                t.type = "movie";
                t.name = title;
                t.year = d.optString("year");
                t.overview = stripHtml(d.optString("description"));
                t.poster = "https://archive.org/services/img/" + id;
                t.background = t.poster;
                t.genres = "Archive.org";
                out.add(t);
            }
            if (!out.isEmpty()) OfflineCache.saveTitleList(cacheKey, out);
        } catch (Exception e) {
            Log.w(TAG, "Archive search failed", e);
        }
        return out;
    }

    static List<Catalog.Title> featuredArchiveClassics(boolean diskOnly, boolean allowStale) {
        String cacheKey = "ia_classics_featured";
        File f = cacheFile(cacheKey, 6L * 3600 * 1000L, allowStale);
        if (f != null && f.exists()) {
            try {
                List<Catalog.Title> list = parseCachedTitles(Sites.readAll(new FileInputStream(f)));
                if (!list.isEmpty()) return list;
            } catch (Exception ignored) { }
        }
        if (diskOnly) {
            List<Catalog.Title> off = OfflineCache.loadTitleList(cacheKey);
            return off.isEmpty() ? null : off;
        }
        List<Catalog.Title> live = searchArchive("", 24);
        if (!live.isEmpty()) {
            saveDiskTitles(cacheKey, live);
            OfflineCache.saveTitleList(cacheKey, live);
            return live;
        }
        List<Catalog.Title> off = OfflineCache.loadTitleList(cacheKey);
        return off.isEmpty() ? null : off;
    }

    static boolean fillArchiveMeta(Catalog.Title t) {
        if (t == null || t.id == null || !t.id.startsWith("ia:")) return false;
        String ident = t.id.substring(3);
        try {
            String raw = readUrl("https://archive.org/metadata/" + Uri.encode(ident), 5000, 8500, null);
            if (raw == null) return false;
            JSONObject root = new JSONObject(raw);
            JSONObject meta = root.optJSONObject("metadata");
            if (meta != null) {
                if (t.name.isEmpty()) t.name = meta.optString("title", ident);
                if (t.year.isEmpty()) t.year = meta.optString("year");
                String desc = stripHtml(meta.optString("description"));
                if (!desc.isEmpty()) t.overview = desc;
                String rt = meta.optString("runtime");
                if (!rt.isEmpty()) t.runtime = rt;
                String dir = meta.optString("director");
                if (!dir.isEmpty()) t.director = dir;
            }
            if (t.poster.isEmpty()) t.poster = "https://archive.org/services/img/" + ident;
            if (t.background.isEmpty()) t.background = t.poster;
            OfflineCache.saveTitleMeta(t);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static List<StremioAddons.StreamItem> resolveArchiveStreams(String identifier, String displayName) {
        List<StremioAddons.StreamItem> out = new ArrayList<>();
        if (identifier == null || identifier.isEmpty()) return out;
        String ident = identifier.startsWith("ia:") ? identifier.substring(3) : identifier;
        try {
            String raw = readUrl("https://archive.org/metadata/" + Uri.encode(ident), 5500, 9000, null);
            if (raw == null) return out;
            JSONObject root = new JSONObject(raw);
            String server = root.optString("d1");
            if (server.isEmpty()) server = root.optString("server");
            String dir = root.optString("dir");
            JSONArray files = root.optJSONArray("files");
            if (server.isEmpty() || dir.isEmpty() || files == null) return out;

            List<StremioAddons.SubEntry> subs = new ArrayList<>();
            for (int i = 0; i < files.length(); i++) {
                JSONObject f = files.getJSONObject(i);
                String name = f.optString("name");
                String low = name.toLowerCase(Locale.ROOT);
                if (low.endsWith(".vtt") || low.endsWith(".srt")) {
                    StremioAddons.SubEntry se = new StremioAddons.SubEntry();
                    se.url = "https://" + server + dir + "/" + encodePath(name);
                    se.lang = "en";
                    subs.add(se);
                }
            }
            for (int i = 0; i < files.length() && out.size() < 8; i++) {
                JSONObject f = files.getJSONObject(i);
                String name = f.optString("name");
                String fmt = f.optString("format");
                String low = name.toLowerCase(Locale.ROOT);
                if (!(low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".ogv") || fmt.contains("MPEG4") || fmt.contains("h.264"))) continue;
                if (low.contains(".ia.") || low.endsWith(".thumbs.mp4")) continue;
                StremioAddons.StreamItem si = new StremioAddons.StreamItem();
                si.addonId = "apideposu_archive";
                si.addonName = "Archive.org (apideposu)";
                si.url = "https://" + server + dir + "/" + encodePath(name);
                long sz = parseLong(f.optString("size"));
                String szTxt = sz > 0 ? " · " + android.text.format.Formatter.formatShortFileSize(App.app, sz) : "";
                si.name = "Archive.org · " + (fmt.isEmpty() ? "MP4" : fmt);
                si.title = (displayName == null || displayName.isEmpty() ? name : displayName) + " (" + name + szTxt + ")";
                si.subtitles.addAll(subs);
                out.add(si);
            }
        } catch (Exception e) {
            Log.w(TAG, "Archive metadata failed for " + ident, e);
        }
        return out;
    }

    // ---- 2. TVmaze (TV Series search bridged via IMDb ID) ----

    static List<Catalog.Title> searchTvMaze(String query) {
        List<Catalog.Title> out = new ArrayList<>();
        if (query == null || query.trim().length() < 2) return out;
        try {
            String raw = readUrl("https://api.tvmaze.com/search/shows?q=" + Uri.encode(query.trim()), 4500, 7000, null);
            if (raw == null) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && out.size() < 12; i++) {
                JSONObject show = arr.getJSONObject(i).optJSONObject("show");
                if (show == null) continue;
                JSONObject ext = show.optJSONObject("externals");
                String imdb = ext != null ? ext.optString("imdb") : "";
                if (!imdb.startsWith("tt")) continue;
                Catalog.Title t = new Catalog.Title();
                t.id = imdb;
                t.type = "series";
                t.name = show.optString("name");
                String prem = show.optString("premiered");
                if (prem.length() >= 4) t.year = prem.substring(0, 4);
                JSONObject img = show.optJSONObject("image");
                if (img != null) {
                    t.poster = img.optString("medium", img.optString("original"));
                    t.background = img.optString("original");
                }
                JSONObject rating = show.optJSONObject("rating");
                if (rating != null && !rating.isNull("average")) t.rating = String.valueOf(rating.optDouble("average"));
                t.overview = stripHtml(show.optString("summary"));
                t.genres = Catalog.joined(show.optJSONArray("genres"), 3);
                if (!t.name.isEmpty()) out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }

    // ---- 3. Shikimori (Anime catalog search) ----

    static List<Catalog.Title> searchShikimori(String query) {
        List<Catalog.Title> out = new ArrayList<>();
        if (query == null || query.trim().length() < 2) return out;
        try {
            Map<String, String> hdrs = new LinkedHashMap<>();
            hdrs.put("User-Agent", "NEXUS-OS/1.0");
            String raw = readUrl("https://shikimori.one/api/animes?search=" + Uri.encode(query.trim()) + "&limit=10", 4500, 7500, hdrs);
            if (raw == null) return out;
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject a = arr.getJSONObject(i);
                String name = a.optString("name");
                if (name.isEmpty()) continue;
                int malId = a.optInt("id");
                // Map MAL id to IMDb via haglund arm if available, else kitsu search matches later
                String imdb = mapMalToImdb(malId);
                if (imdb.isEmpty()) continue;
                Catalog.Title t = new Catalog.Title();
                t.id = imdb;
                t.type = "movie".equalsIgnoreCase(a.optString("kind")) ? "movie" : "series";
                t.anime = true;
                t.name = name;
                String aired = a.optString("aired_on");
                if (aired.length() >= 4) t.year = aired.substring(0, 4);
                t.rating = a.optString("score");
                JSONObject im = a.optJSONObject("image");
                if (im != null) {
                    String orig = im.optString("original", im.optString("preview"));
                    if (!orig.isEmpty()) {
                        t.poster = orig.startsWith("http") ? orig : "https://shikimori.one" + orig;
                    }
                }
                out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static String mapMalToImdb(int malId) {
        if (malId <= 0) return "";
        try {
            String res = Catalog.get("https://arm.haglund.dev/api/v2/myanimelist?id=" + malId, true);
            if (res == null || res.isEmpty()) return "";
            JSONObject obj = res.trim().startsWith("[") ? new JSONArray(res).optJSONObject(0) : new JSONObject(res);
            if (obj == null) return "";
            String imdb = obj.optString("imdb");
            return imdb.startsWith("tt") ? imdb : "";
        } catch (Exception e) {
            return "";
        }
    }

    // ---- 4. OpenLigaDB (Live & Recent Football Scores for Sports Tab) ----

    static List<MatchFixture> fetchOpenLigaMatches() {
        String cacheKey = "openligadb_bl1";
        List<MatchFixture> out = new ArrayList<>();
        File f = cacheFile(cacheKey, 10L * 60 * 1000L, false);
        String raw = null;
        if (f != null && f.exists()) {
            try { raw = Sites.readAll(new FileInputStream(f)); } catch (Exception ignored) { }
        }
        if (raw == null) {
            raw = readUrl("https://api.openligadb.de/getmatchdata/bl1", 4000, 7000, null);
            if (raw != null && raw.trim().startsWith("[")) {
                writeFile(new File(cacheDir(), cacheKey + ".json"), raw);
            } else {
                File stale = cacheFile(cacheKey, 10L * 60 * 1000L, true);
                if (stale != null && stale.exists()) {
                    try { raw = Sites.readAll(new FileInputStream(stale)); } catch (Exception ignored) { }
                }
            }
        }
        if (raw == null) return out;
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length() && out.size() < 12; i++) {
                JSONObject m = arr.getJSONObject(i);
                JSONObject t1 = m.optJSONObject("team1");
                JSONObject t2 = m.optJSONObject("team2");
                if (t1 == null || t2 == null) continue;
                MatchFixture fx = new MatchFixture();
                fx.league = m.optString("leagueShortcut", "BL1").toUpperCase(Locale.ROOT);
                fx.home = t1.optString("shortName", t1.optString("teamName"));
                fx.away = t2.optString("shortName", t2.optString("teamName"));
                fx.finished = m.optBoolean("matchIsFinished", false);
                String dt = m.optString("matchDateTime");
                fx.kickoff = dt.length() >= 16 ? dt.substring(5, 16).replace('T', ' ') : dt;
                JSONArray res = m.optJSONArray("matchResults");
                if (res != null && res.length() > 0) {
                    JSONObject last = res.getJSONObject(res.length() - 1);
                    fx.homeScore = last.optInt("pointsTeam1", -1);
                    fx.awayScore = last.optInt("pointsTeam2", -1);
                }
                fx.status = fx.finished ? "FINAL" : (fx.homeScore >= 0 ? "LIVE" : fx.kickoff);
                out.add(fx);
            }
        } catch (Exception ignored) { }
        return out;
    }

    // ---- Helpers ----

    private static String readUrl(String url, int connMs, int readMs, Map<String, String> hdrs) {
        HttpURLConnection c = null;
        try {
            c = Warp.connect(url, Warp.state == Warp.State.ON ? Warp.proxyFor(Uri.parse(url).getHost()) : java.net.Proxy.NO_PROXY, connMs, readMs);
            c.setRequestProperty("User-Agent", hdrs != null && hdrs.containsKey("User-Agent")
                ? hdrs.get("User-Agent") : "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/130.0 Mobile Safari/537.36");
            c.setRequestProperty("Accept", "application/json");
            if (c.getResponseCode() >= 200 && c.getResponseCode() < 300) {
                return Sites.readAll(c.getInputStream());
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) try { c.disconnect(); } catch (Exception ignored) { }
        }
        return null;
    }

    private static String stripHtml(String s) {
        return s == null ? "" : s.replaceAll("<[^>]+>", " ").replaceAll("\\s{2,}", " ").trim();
    }

    private static String encodePath(String p) {
        String[] parts = p.split("/");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) sb.append('/');
            sb.append(Uri.encode(parts[i]));
        }
        return sb.toString();
    }

    private static long parseLong(String s) {
        try { return Long.parseLong(s.trim()); } catch (Exception e) { return 0L; }
    }

    private static File cacheDir() {
        File d = new File(App.app.getFilesDir(), "apideposu_cache");
        d.mkdirs();
        return d;
    }

    private static File cacheFile(String key, long ttlMs, boolean allowStale) {
        File f = new File(cacheDir(), key + ".json");
        if (!f.exists()) return null;
        if (!allowStale && System.currentTimeMillis() - f.lastModified() > ttlMs) return null;
        return f;
    }

    private static void writeFile(File f, String body) {
        try (FileOutputStream fos = new FileOutputStream(f)) {
            fos.write(body.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
    }

    private static void saveDiskTitles(String key, List<Catalog.Title> list) {
        try {
            JSONArray arr = new JSONArray();
            for (Catalog.Title t : list) {
                arr.put(new JSONObject().put("id", t.id).put("type", t.type).put("name", t.name)
                    .put("year", t.year).put("poster", t.poster).put("background", t.background).put("overview", t.overview));
            }
            writeFile(new File(cacheDir(), key + ".json"), arr.toString());
        } catch (Exception ignored) { }
    }

    private static List<Catalog.Title> parseCachedTitles(String raw) {
        List<Catalog.Title> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Catalog.Title t = new Catalog.Title();
                t.id = o.optString("id");
                t.type = o.optString("type", "movie");
                t.name = o.optString("name");
                t.year = o.optString("year");
                t.poster = o.optString("poster");
                t.background = o.optString("background");
                t.overview = o.optString("overview");
                t.genres = "Archive.org";
                if (!t.id.isEmpty()) out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }
}
