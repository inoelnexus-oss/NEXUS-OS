package me.champdev.weblock;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;

/**
 * Persistent disk-backed offline cache for full title metadata, episodes, Stremio catalogs/streams,
 * resolved torrent magnet links, and manga chapter lists. Survives restarts, complete offline state,
 * and extreme network latency without wiping previously resolved links.
 */
final class OfflineCache {

    private static final int MAX_FILES_PER_BUCKET = 320;

    private OfflineCache() { }

    private static File bucket(String name) {
        File dir = new File(new File(App.app.getFilesDir(), "offline_cache"), name);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static String hashKey(String key) {
        try {
            byte[] sha = MessageDigest.getInstance("SHA-1").digest((key == null ? "" : key).getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : sha) sb.append(String.format("%02x", b));
            return sb.toString() + ".json";
        } catch (Exception e) {
            String safe = (key == null ? "k" : key).replaceAll("[^a-zA-Z0-9._-]", "_");
            return (safe.length() > 64 ? safe.substring(0, 64) : safe) + ".json";
        }
    }

    private static synchronized void writeJson(String bucketName, String key, String json) {
        if (App.app == null || key == null || key.isEmpty() || json == null || json.isEmpty()) return;
        File dir = bucket(bucketName);
        File f = new File(dir, hashKey(key));
        File tmp = new File(dir, f.getName() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(json.getBytes(StandardCharsets.UTF_8));
            }
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException atomicUnsupported) {
                try {
                    Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException fallback) {
                    if (!tmp.renameTo(f) && tmp.exists()) tmp.delete();
                }
            }
            pruneBucketIfNeeded(dir);
        } catch (Exception ignored) {
            if (tmp.exists()) tmp.delete();
        }
    }

    private static JSONObject readJsonObj(String bucketName, String key) {
        if (App.app == null || key == null || key.isEmpty()) return null;
        File f = new File(bucket(bucketName), hashKey(key));
        if (!f.exists()) return null;
        try (FileInputStream fis = new FileInputStream(f)) {
            String raw = Sites.readAll(fis);
            if (raw.isEmpty()) return null;
            return new JSONObject(raw);
        } catch (Exception ignored) {
            return null;
        }
    }

    private static void pruneBucketIfNeeded(File dir) {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
        if (files == null || files.length <= MAX_FILES_PER_BUCKET) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        int toDelete = files.length - MAX_FILES_PER_BUCKET;
        for (int i = 0; i < toDelete; i++) {
            files[i].delete();
        }
    }

    // ---- Title Serialization & Metadata Cache ----

    static JSONObject titleToJson(Catalog.Title t) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", nz(t.id));
            o.put("type", nz(t.type));
            o.put("name", nz(t.name));
            o.put("year", nz(t.year));
            o.put("rating", nz(t.rating));
            o.put("poster", nz(t.poster));
            o.put("background", nz(t.background));
            o.put("overview", nz(t.overview));
            o.put("runtime", nz(t.runtime));
            o.put("genres", nz(t.genres));
            o.put("cast", nz(t.cast));
            o.put("director", nz(t.director));
            o.put("writer", nz(t.writer));
            o.put("country", nz(t.country));
            o.put("awards", nz(t.awards));
            o.put("status", nz(t.status));
            o.put("trailer", nz(t.trailer));
            o.put("released", nz(t.released));
            o.put("tmdb", nz(t.tmdb));
            o.put("addonUrl", nz(t.addonUrl));
            o.put("altTitles", nz(t.altTitles));
            o.put("altImdb", nz(t.altImdb));
            o.put("mdlSlug", nz(t.mdlSlug));
            o.put("anime", t.anime);
            o.put("dorama", t.dorama);
            o.put("adult", t.adult);
            JSONArray eps = new JSONArray();
            for (Catalog.Episode e : t.episodes) {
                JSONObject eo = new JSONObject();
                eo.put("s", e.season);
                eo.put("n", e.number);
                eo.put("t", nz(e.title));
                eo.put("o", nz(e.overview));
                eo.put("th", nz(e.thumb));
                eps.put(eo);
            }
            o.put("episodes", eps);
        } catch (Exception ignored) { }
        return o;
    }

    static Catalog.Title titleFromJson(JSONObject o) {
        if (o == null) return null;
        Catalog.Title t = new Catalog.Title();
        t.id = o.optString("id");
        t.type = o.optString("type", "movie");
        t.name = o.optString("name");
        t.year = o.optString("year");
        t.rating = o.optString("rating");
        t.poster = o.optString("poster");
        t.background = o.optString("background");
        t.overview = o.optString("overview");
        t.runtime = o.optString("runtime");
        t.genres = o.optString("genres");
        t.cast = o.optString("cast");
        t.director = o.optString("director");
        t.writer = o.optString("writer");
        t.country = o.optString("country");
        t.awards = o.optString("awards");
        t.status = o.optString("status");
        t.trailer = o.optString("trailer");
        t.released = o.optString("released");
        t.tmdb = o.optString("tmdb");
        t.addonUrl = o.optString("addonUrl");
        t.altTitles = o.optString("altTitles");
        t.altImdb = o.optString("altImdb");
        t.mdlSlug = o.optString("mdlSlug");
        t.anime = o.optBoolean("anime", false);
        t.dorama = o.optBoolean("dorama", false);
        t.adult = o.optBoolean("adult", false);
        JSONArray eps = o.optJSONArray("episodes");
        if (eps != null) {
            for (int i = 0; i < eps.length(); i++) {
                JSONObject eo = eps.optJSONObject(i);
                if (eo == null) continue;
                Catalog.Episode e = new Catalog.Episode();
                e.season = eo.optInt("s");
                e.number = eo.optInt("n");
                e.title = eo.optString("t");
                e.overview = eo.optString("o");
                e.thumb = eo.optString("th");
                if (e.season >= 1 && e.number >= 1) t.episodes.add(e);
            }
        }
        return t.id.isEmpty() && t.name.isEmpty() ? null : t;
    }

    static void saveTitleMeta(Catalog.Title t) {
        if (t == null || t.id == null || t.id.isEmpty()) return;
        try {
            JSONObject wrap = new JSONObject();
            wrap.put("ts", System.currentTimeMillis());
            wrap.put("meta", titleToJson(t));
            writeJson("meta", t.type + ":" + t.id, wrap.toString());
        } catch (Exception ignored) { }
    }

    static Catalog.Title loadTitleMeta(String type, String id) {
        if (id == null || id.isEmpty()) return null;
        JSONObject wrap = readJsonObj("meta", nz(type) + ":" + id);
        if (wrap == null) wrap = readJsonObj("meta", "movie:" + id);
        if (wrap == null) wrap = readJsonObj("meta", "series:" + id);
        if (wrap == null) return null;
        return titleFromJson(wrap.optJSONObject("meta"));
    }

    // ---- Stremio / Search Catalog List Cache ----

    static void saveTitleList(String key, List<Catalog.Title> list) {
        if (key == null || key.isEmpty() || list == null || list.isEmpty()) return;
        try {
            JSONObject wrap = new JSONObject();
            wrap.put("ts", System.currentTimeMillis());
            JSONArray arr = new JSONArray();
            int cap = Math.min(list.size(), 60);
            for (int i = 0; i < cap; i++) arr.put(titleToJson(list.get(i)));
            wrap.put("items", arr);
            writeJson("cats", key, wrap.toString());
        } catch (Exception ignored) { }
    }

    static List<Catalog.Title> loadTitleList(String key) {
        List<Catalog.Title> out = new ArrayList<>();
        JSONObject wrap = readJsonObj("cats", key);
        if (wrap == null) return out;
        JSONArray arr = wrap.optJSONArray("items");
        for (int i = 0; arr != null && i < arr.length(); i++) {
            Catalog.Title t = titleFromJson(arr.optJSONObject(i));
            if (t != null) out.add(t);
        }
        return out;
    }

    // ---- Torrent Magnet Links Cache ----

    static void saveTorrents(String key, List<AddonPlayHelper.TitleTorrent> list) {
        if (key == null || key.isEmpty() || list == null || list.isEmpty()) return;
        try {
            JSONObject wrap = new JSONObject();
            wrap.put("ts", System.currentTimeMillis());
            JSONArray arr = new JSONArray();
            int cap = Math.min(list.size(), 48);
            for (int i = 0; i < cap; i++) {
                AddonPlayHelper.TitleTorrent tt = list.get(i);
                JSONObject o = new JSONObject();
                o.put("title", nz(tt.title));
                o.put("source", nz(tt.source));
                o.put("infoHash", nz(tt.infoHash));
                o.put("magnet", nz(tt.magnet));
                o.put("quality", nz(tt.quality));
                o.put("codec", nz(tt.codec));
                o.put("size", nz(tt.size));
                o.put("seeders", tt.seeders);
                o.put("leechers", tt.leechers);
                o.put("epScore", tt.epScore);
                o.put("exactEpisode", tt.exactEpisode);
                arr.put(o);
            }
            wrap.put("torrents", arr);
            writeJson("torrents", key, wrap.toString());
        } catch (Exception ignored) { }
    }

    static long torrentsTimestamp(String key) {
        JSONObject wrap = readJsonObj("torrents", key);
        return wrap == null ? 0L : wrap.optLong("ts", 0L);
    }

    static List<AddonPlayHelper.TitleTorrent> loadTorrents(String key) {
        List<AddonPlayHelper.TitleTorrent> out = new ArrayList<>();
        JSONObject wrap = readJsonObj("torrents", key);
        if (wrap == null) return out;
        JSONArray arr = wrap.optJSONArray("torrents");
        for (int i = 0; arr != null && i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            AddonPlayHelper.TitleTorrent tt = new AddonPlayHelper.TitleTorrent();
            tt.title = o.optString("title");
            tt.source = o.optString("source");
            tt.infoHash = o.optString("infoHash");
            tt.magnet = o.optString("magnet");
            tt.quality = o.optString("quality", "HD P2P");
            tt.codec = o.optString("codec", "MKV");
            tt.size = o.optString("size");
            tt.seeders = o.optInt("seeders", 0);
            tt.leechers = o.optInt("leechers", 0);
            tt.epScore = o.optInt("epScore", 0);
            tt.exactEpisode = o.optBoolean("exactEpisode", false);
            if (!tt.magnet.isEmpty() || !tt.infoHash.isEmpty()) out.add(tt);
        }
        return out;
    }

    // ---- Stremio Streams Cache ----

    static void saveStremioStreams(String key, List<StremioAddons.StreamItem> list) {
        if (key == null || key.isEmpty() || list == null || list.isEmpty()) return;
        try {
            JSONObject wrap = new JSONObject();
            wrap.put("ts", System.currentTimeMillis());
            JSONArray arr = new JSONArray();
            int cap = Math.min(list.size(), 60);
            for (int i = 0; i < cap; i++) {
                StremioAddons.StreamItem s = list.get(i);
                JSONObject o = new JSONObject();
                o.put("addonId", nz(s.addonId));
                o.put("addonName", nz(s.addonName));
                o.put("addonIcon", nz(s.addonIcon));
                o.put("name", nz(s.name));
                o.put("title", nz(s.title));
                o.put("description", nz(s.description));
                o.put("url", nz(s.url));
                o.put("infoHash", nz(s.infoHash));
                o.put("fileIdx", s.fileIdx);
                o.put("ytId", nz(s.ytId));
                o.put("externalUrl", nz(s.externalUrl));
                o.put("notWebReady", s.notWebReady);
                o.put("bingeGroup", nz(s.bingeGroup));
                o.put("filename", nz(s.filename));
                if (!s.sources.isEmpty()) o.put("sources", new JSONArray(s.sources));
                if (!s.headers.isEmpty()) o.put("headers", new JSONObject(s.headers));
                if (!s.subtitles.isEmpty()) {
                    JSONArray subs = new JSONArray();
                    for (StremioAddons.SubEntry se : s.subtitles) {
                        subs.put(new JSONObject().put("id", nz(se.id)).put("url", nz(se.url)).put("lang", nz(se.lang)));
                    }
                    o.put("subtitles", subs);
                }
                arr.put(o);
            }
            wrap.put("streams", arr);
            writeJson("streams", key, wrap.toString());
        } catch (Exception ignored) { }
    }

    static long streamsTimestamp(String key) {
        JSONObject wrap = readJsonObj("streams", key);
        return wrap == null ? 0L : wrap.optLong("ts", 0L);
    }

    static List<StremioAddons.StreamItem> loadStremioStreams(String key) {
        List<StremioAddons.StreamItem> out = new ArrayList<>();
        JSONObject wrap = readJsonObj("streams", key);
        if (wrap == null) return out;
        JSONArray arr = wrap.optJSONArray("streams");
        for (int i = 0; arr != null && i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            StremioAddons.StreamItem s = new StremioAddons.StreamItem();
            s.addonId = o.optString("addonId");
            s.addonName = o.optString("addonName");
            s.addonIcon = o.optString("addonIcon");
            s.name = o.optString("name");
            s.title = o.optString("title");
            s.description = o.optString("description");
            s.url = o.optString("url");
            s.infoHash = o.optString("infoHash");
            s.fileIdx = o.optInt("fileIdx", -1);
            s.ytId = o.optString("ytId");
            s.externalUrl = o.optString("externalUrl");
            s.notWebReady = o.optBoolean("notWebReady", false);
            s.bingeGroup = o.optString("bingeGroup");
            s.filename = o.optString("filename");
            JSONArray srcs = o.optJSONArray("sources");
            for (int j = 0; srcs != null && j < srcs.length(); j++) s.sources.add(srcs.optString(j));
            JSONObject hdrs = o.optJSONObject("headers");
            if (hdrs != null) {
                for (Iterator<String> it = hdrs.keys(); it.hasNext(); ) {
                    String k = it.next();
                    s.headers.put(k, hdrs.optString(k));
                }
            }
            JSONArray subs = o.optJSONArray("subtitles");
            for (int j = 0; subs != null && j < subs.length(); j++) {
                JSONObject so = subs.optJSONObject(j);
                if (so == null) continue;
                StremioAddons.SubEntry se = new StremioAddons.SubEntry();
                se.id = so.optString("id");
                se.url = so.optString("url");
                se.lang = so.optString("lang");
                if (!se.url.isEmpty()) s.subtitles.add(se);
            }
            if (!s.url.isEmpty() || !s.infoHash.isEmpty() || !s.ytId.isEmpty() || !s.externalUrl.isEmpty()) {
                out.add(s);
            }
        }
        return out;
    }

    // ---- Manga Catalogs & Chapters Cache ----

    static void saveMangaCategory(String catKey, List<MangaManager.MangaEntry> list) {
        if (catKey == null || catKey.isEmpty() || list == null || list.isEmpty()) return;
        try {
            JSONObject wrap = new JSONObject();
            wrap.put("ts", System.currentTimeMillis());
            wrap.put("items", MangaManager.serializeEntryArray(list));
            writeJson("manga", "cat:" + catKey, wrap.toString());
        } catch (Exception ignored) { }
    }

    static List<MangaManager.MangaEntry> loadMangaCategory(String catKey) {
        JSONObject wrap = readJsonObj("manga", "cat:" + catKey);
        if (wrap == null) return new ArrayList<>();
        return MangaManager.parseEntryArray(wrap.optJSONArray("items"));
    }

    static void saveMangaChapters(String key, List<MangaManager.ChapterEntry> list) {
        if (key == null || key.isEmpty() || list == null || list.isEmpty()) return;
        try {
            JSONObject wrap = new JSONObject();
            wrap.put("ts", System.currentTimeMillis());
            wrap.put("chapters", MangaManager.serializeChapters(list));
            writeJson("manga", "ch:" + key, wrap.toString());
        } catch (Exception ignored) { }
    }

    static List<MangaManager.ChapterEntry> loadMangaChapters(String key) {
        JSONObject wrap = readJsonObj("manga", "ch:" + key);
        if (wrap == null) return new ArrayList<>();
        JSONArray arr = wrap.optJSONArray("chapters");
        return arr == null ? new ArrayList<>() : MangaManager.parseChapters(arr.toString());
    }

    // ---- Maintenance & Storage Stats ----

    /** Returns `[entryCount, totalBytes]` across all persistent offline cache buckets. */
    static long[] stats() {
        long count = 0;
        long bytes = 0;
        if (App.app == null) return new long[]{0, 0};
        File root = new File(App.app.getFilesDir(), "offline_cache");
        String[] names = {"meta", "torrents", "streams", "cats", "manga"};
        for (String b : names) {
            File dir = new File(root, b);
            File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
            if (files == null) continue;
            for (File f : files) {
                count++;
                bytes += f.length();
            }
        }
        return new long[]{count, bytes};
    }

    static void clearAll() {
        if (App.app == null) return;
        File root = new File(App.app.getFilesDir(), "offline_cache");
        deleteRecursive(root);
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        if (f.isDirectory()) {
            File[] ch = f.listFiles();
            if (ch != null) for (File c : ch) deleteRecursive(c);
        }
        f.delete();
    }

    private static String nz(String s) { return s == null ? "" : s; }
}
