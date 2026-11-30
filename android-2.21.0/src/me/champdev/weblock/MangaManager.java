package me.champdev.weblock;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Complete Manga & Manhwa Catalog + Multi-Provider Search + Offline Downloader + Progress Store.
 * Uses pre-configured Seanime Manga addons (`nexus-mangadex`, `nexus-mangadex-es`, `nexus-manga-jikan`,
 * Marketplace Manga providers) and direct fast REST APIs with disk caching for instant 100 KB/s loading.
 */
final class MangaManager {

    static final class MangaEntry {
        String id = "", extId = "nexus-mangadex", title = "", altTitles = "", coverUrl = "", description = "", year = "", sourceName = "MangaDex";
    }

    static final class ChapterEntry {
        String id = "", extId = "nexus-mangadex", mangaId = "", title = "", chapterNum = "1", url = "";
        int index;
    }

    static final class PageEntry {
        String url = "";
        boolean localFile;
        final Map<String, String> headers = new LinkedHashMap<>();
    }

    static final class OfflineChapter {
        String chapterId = "", mangaId = "", extId = "", chapterNum = "1", title = "", dirName = "";
        int pagesCount;
        long sizeBytes, downloadedAt;
    }

    static final class OfflineManga {
        String mangaId = "", extId = "", title = "", coverPath = "", coverUrl = "";
        final List<OfflineChapter> chapters = new ArrayList<>();
    }

    static final class ActiveDl {
        String chapterId = "", status = "running", error = "";
        int done, total;
    }

    static final class ReadProgress {
        String chapterId = "", chapterNum = "";
        int pageIndex;
    }

    private static final long CAT_TTL = 30 * 60_000L;
    private static final Map<String, List<MangaEntry>> memCatCache = new ConcurrentHashMap<>();
    private static final Map<String, Long> memCatTs = new ConcurrentHashMap<>();
    static final Map<String, ActiveDl> activeDownloads = new ConcurrentHashMap<>();
    private static final List<Runnable> dlListeners = Collections.synchronizedList(new ArrayList<>());
    private static final ExecutorService dlPool = Executors.newFixedThreadPool(2);
    private static List<OfflineManga> offlineCache;

    static void addDlListener(Runnable r) { if (r != null && !dlListeners.contains(r)) dlListeners.add(r); }
    static void removeDlListener(Runnable r) { dlListeners.remove(r); }

    private static void notifyDlListeners() {
        List<Runnable> snap;
        synchronized (dlListeners) { snap = new ArrayList<>(dlListeners); }
        App.main.post(() -> {
            for (Runnable r : snap) {
                try { r.run(); } catch (Throwable ignored) { }
            }
        });
    }

    static File offlineRoot() {
        File d = new File(App.app.getFilesDir(), "manga_offline");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private static String safeName(String s) {
        if (s == null || s.isEmpty()) return "item";
        String clean = s.replaceAll("[^a-zA-Z0-9._-]", "_");
        return clean.length() > 80 ? clean.substring(0, 80) : clean;
    }

    static void expireCatalogCache() {
        memCatCache.clear();
        memCatTs.clear();
    }

    // ---- Catalog Fetching (with instant disk cache) ----

    static List<MangaEntry> cachedCategory(String catKey) {
        List<MangaEntry> hit = memCatCache.get(catKey);
        if (hit != null && System.currentTimeMillis() - memCatTs.getOrDefault(catKey, 0L) < CAT_TTL) {
            return new ArrayList<>(hit);
        }
        File f = new File(App.app.getCacheDir(), "manga_cat_" + safeName(catKey) + ".json");
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < CAT_TTL) {
            try {
                String raw = Sites.readAll(new FileInputStream(f));
                List<MangaEntry> parsed = parseEntryArray(new JSONArray(raw));
                if (!parsed.isEmpty()) {
                    memCatCache.put(catKey, parsed);
                    memCatTs.put(catKey, f.lastModified());
                    return new ArrayList<>(parsed);
                }
            } catch (Exception ignored) { }
        }
        return null;
    }

    static List<MangaEntry> fetchCategory(String catKey, boolean forceRefresh) {
        if (!forceRefresh) {
            List<MangaEntry> cached = cachedCategory(catKey);
            if (cached != null && !cached.isEmpty()) return cached;
        }
        List<MangaEntry> out = new ArrayList<>();
        try {
            String url = "https://api.mangadex.org/manga?limit=24&includes[]=cover_art&contentRating[]=safe&contentRating[]=suggestive";
            switch (catKey) {
                case "spanish":
                    url += "&availableTranslatedLanguage[]=es&availableTranslatedLanguage[]=es-la&order[followedCount]=desc";
                    break;
                case "latest":
                    url += "&availableTranslatedLanguage[]=es&availableTranslatedLanguage[]=es-la&availableTranslatedLanguage[]=en&order[latestUploadedChapter]=desc";
                    break;
                case "action":
                    url += "&includedTags[]=391b0423-d847-456f-aff0-8b0cfc03066b&order[followedCount]=desc";
                    break;
                case "manhwa":
                    url += "&originalLanguage[]=ko&order[followedCount]=desc";
                    break;
                default:
                    url += "&order[followedCount]=desc";
                    break;
            }
            String raw = MangaDexApi.get(url, 6000, 10000);
            JSONObject obj = new JSONObject(raw);
            JSONArray data = obj.optJSONArray("data");
            String extPref = "spanish".equals(catKey) ? "nexus-mangadex-es" : "nexus-mangadex";
            String srcPref = "spanish".equals(catKey) ? "MangaDex ES" : "MangaDex";
            for (int i = 0; data != null && i < data.length(); i++) {
                MangaEntry m = parseMangaDexObject(data.getJSONObject(i), extPref, srcPref);
                if (m != null) out.add(m);
            }
        } catch (Exception ignored) { }

        // Fallback to AniList Manga GraphQL if MangaDex unreachable
        if (out.isEmpty()) {
            out.addAll(fetchAniListFallback(catKey, ""));
        }

        if (!out.isEmpty()) {
            memCatCache.put(catKey, out);
            memCatTs.put(catKey, System.currentTimeMillis());
            OfflineCache.saveMangaCategory(catKey, out);
            try {
                File f = new File(App.app.getCacheDir(), "manga_cat_" + safeName(catKey) + ".json");
                try (FileOutputStream fos = new FileOutputStream(f)) {
                    fos.write(serializeEntryArray(out).toString().getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception ignored) { }
        } else {
            List<MangaEntry> staleOffline = OfflineCache.loadMangaCategory(catKey);
            if (!staleOffline.isEmpty()) return staleOffline;
        }
        return out;
    }

    private static List<MangaEntry> fetchAniListFallback(String catKey, String query) {
        List<MangaEntry> out = new ArrayList<>();
        HttpURLConnection c = null;
        try {
            String sort = "latest".equals(catKey) ? "UPDATED_AT_DESC" : "POPULARITY_DESC";
            String gql = "query($s:String,$sort:[MediaSort]){Page(page:1,perPage:24){media(type:MANGA,sort:$sort,search:$s,isAdult:false){id title{userPreferred english romaji} synonyms coverImage{large medium} description startDate{year} countryOfOrigin}}}";
            JSONObject vars = new JSONObject().put("sort", new JSONArray().put(sort));
            if (query != null && !query.trim().isEmpty()) vars.put("s", query.trim());
            String body = new JSONObject().put("query", gql).put("variables", vars).toString();
            c = Warp.connect("https://graphql.anilist.co", Warp.proxyFor("graphql.anilist.co"), 5000, 8000);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("Accept", "application/json");
            try (java.io.OutputStream os = c.getOutputStream()) {
                os.write(body.getBytes(StandardCharsets.UTF_8));
            }
            if (c.getResponseCode() == 200) {
                String raw = Sites.readAll(c.getInputStream());
                JSONArray media = new JSONObject(raw).getJSONObject("data").getJSONObject("Page").getJSONArray("media");
                for (int i = 0; i < media.length(); i++) {
                    JSONObject m = media.getJSONObject(i);
                    if ("manhwa".equals(catKey) && !"KR".equalsIgnoreCase(m.optString("countryOfOrigin"))) continue;
                    MangaEntry e = new MangaEntry();
                    e.id = "anilist:" + m.optInt("id");
                    e.extId = "nexus-mangadex";
                    e.sourceName = "AniList Manga";
                    JSONObject t = m.optJSONObject("title");
                    if (t != null) {
                        String eng = t.optString("english", "");
                        String pref = t.optString("userPreferred", "");
                        String rom = t.optString("romaji", "");
                        e.title = !pref.isEmpty() ? pref : (!eng.isEmpty() ? eng : rom);
                        List<String> alts = new ArrayList<>();
                        if (!eng.isEmpty() && !"null".equals(eng)) alts.add(eng);
                        if (!rom.isEmpty() && !"null".equals(rom)) alts.add(rom);
                        if (!pref.isEmpty() && !"null".equals(pref)) alts.add(pref);
                        JSONArray syn = m.optJSONArray("synonyms");
                        for (int s = 0; syn != null && s < Math.min(4, syn.length()); s++) {
                            String sv = syn.optString(s);
                            if (!sv.isEmpty() && !"null".equals(sv)) alts.add(sv);
                        }
                        e.altTitles = String.join("|", alts);
                    }
                    JSONObject cov = m.optJSONObject("coverImage");
                    e.coverUrl = cov != null ? cov.optString("large", cov.optString("medium")) : "";
                    e.description = m.optString("description", "").replaceAll("<[^>]+>", " ").trim();
                    JSONObject sd = m.optJSONObject("startDate");
                    if (sd != null && sd.optInt("year") > 0) e.year = String.valueOf(sd.optInt("year"));
                    if (!e.title.isEmpty()) out.add(e);
                }
            }
        } catch (Exception ignored) { } finally { if (c != null) c.disconnect(); }
        return out;
    }

    /** Queries MangaDex + all enabled Seanime Manga extensions in parallel for crisp instant results. */
    static List<MangaEntry> searchAllProviders(String query) {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) return fetchCategory("popular", false);

        final List<MangaEntry> combined = Collections.synchronizedList(new ArrayList<>());
        List<CompletableFuture<Void>> futs = new ArrayList<>();

        // Direct fast MangaDex REST search
        futs.add(CompletableFuture.runAsync(() -> {
            try {
                String url = "https://api.mangadex.org/manga?limit=20&includes[]=cover_art&title=" + Uri.encode(q) + "&order[relevance]=desc";
                String raw = MangaDexApi.get(url, 8000, 15000);
                JSONArray data = new JSONObject(raw).optJSONArray("data");
                for (int i = 0; data != null && i < data.length(); i++) {
                    MangaEntry m = parseMangaDexObject(data.getJSONObject(i), "nexus-mangadex", "MangaDex");
                    if (m != null) combined.add(m);
                }
            } catch (Exception ignored) { }
        }, App.io));

        // Direct WeebCentral fast HTML search
        futs.add(CompletableFuture.runAsync(() -> {
            try {
                combined.addAll(searchWeebCentral(q));
            } catch (Exception ignored) { }
        }, App.io));

        // Direct MangaRead fast HTML search
        futs.add(CompletableFuture.runAsync(() -> {
            try {
                combined.addAll(searchMangaRead(q));
            } catch (Exception ignored) { }
        }, App.io));

        // All active Seanime TYPE_MANGA providers
        for (SeanimeExtensions.Extension ext : SeanimeExtensions.byType(SeanimeExtensions.TYPE_MANGA)) {
            if ("nexus-mangadex".equals(ext.id)) continue;
            futs.add(CompletableFuture.runAsync(() -> {
                try {
                    List<SeanimeExtensions.MangaResult> res = SeanimeExtensions.searchManga(ext, q);
                    for (SeanimeExtensions.MangaResult r : res) {
                        MangaEntry m = new MangaEntry();
                        m.id = r.id;
                        m.extId = ext.id;
                        m.title = r.title;
                        m.altTitles = r.synonyms;
                        m.coverUrl = r.image;
                        m.year = r.year;
                        m.sourceName = ext.name;
                        if (!m.title.isEmpty()) combined.add(m);
                    }
                } catch (Exception ignored) { }
            }, App.io));
        }

        long deadline = System.currentTimeMillis() + (NetSpeedGuard.isUltraSlow() ? 14000L : 8500L);
        for (CompletableFuture<Void> f : futs) {
            long rem = Math.max(150L, deadline - System.currentTimeMillis());
            try { f.get(rem, TimeUnit.MILLISECONDS); } catch (Exception ignored) { }
        }

        if (combined.isEmpty()) {
            combined.addAll(fetchAniListFallback("popular", q));
        }

        Map<String, MangaEntry> dedup = new LinkedHashMap<>();
        synchronized (combined) {
            for (MangaEntry m : combined) {
                String key = m.title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
                if (key.isEmpty()) key = m.id;
                MangaEntry prev = dedup.get(key);
                if (prev == null || (prev.coverUrl.isEmpty() && !m.coverUrl.isEmpty())) {
                    if (prev != null && !prev.altTitles.isEmpty() && m.altTitles.isEmpty()) m.altTitles = prev.altTitles;
                    dedup.put(key, m);
                }
            }
        }
        return new ArrayList<>(dedup.values());
    }

    static SeanimeExtensions.Extension findExtension(String extId) {
        if (extId == null || extId.isEmpty()) return null;
        for (SeanimeExtensions.Extension e : SeanimeExtensions.list()) {
            if (extId.equals(e.id)) return e;
        }
        return null;
    }

    private static List<String> titleCandidates(MangaEntry manga) {
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        if (manga.altTitles != null && !manga.altTitles.isEmpty()) {
            for (String p : manga.altTitles.split("\\|")) {
                String t = p.trim();
                if (!t.isEmpty() && !"null".equalsIgnoreCase(t)) set.add(t);
            }
        }
        if (manga.title != null && !manga.title.trim().isEmpty()) {
            String main = manga.title.trim();
            set.add(main);
            if (main.contains(":")) {
                String base = main.substring(0, main.indexOf(':')).trim();
                if (base.length() >= 4) set.add(base);
            }
            if (main.contains("(")) {
                String base = main.substring(0, main.indexOf('(')).trim();
                if (base.length() >= 4) set.add(base);
            }
        }
        return new ArrayList<>(set);
    }

    static List<ChapterEntry> fetchChapters(MangaEntry manga) {
        List<ChapterEntry> out = new ArrayList<>();
        if (manga == null) return out;
        String resolvedId = manga.id == null ? "" : manga.id;
        boolean virtualId = resolvedId.startsWith("anilist:") || resolvedId.startsWith("manga:") || resolvedId.startsWith("q:") || resolvedId.isEmpty();
        boolean isNativeMd = !virtualId && resolvedId.matches("[0-9a-fA-F-]{32,36}");
        boolean isWeebCentral = resolvedId.startsWith("wc:");

        // 1. Primary explicit provider (paginated MangaDex direct for nexus-mangadex*, WeebCentral direct for wc:, else Seanime JS)
        SeanimeExtensions.Extension ext = findExtension(manga.extId);
        if (isNativeMd) {
            mergeMissingChapters(out, MangaDexApi.fetchAllFeedChapters(resolvedId, manga.id));
        } else if (isWeebCentral) {
            String wcSeriesUrl = resolvedId.substring(3);
            mergeMissingChapters(out, fetchWeebCentralSeriesChapters(wcSeriesUrl, manga.id));
        } else if (ext != null && SeanimeExtensions.TYPE_MANGA.equals(ext.type) && !virtualId) {
            try {
                List<SeanimeExtensions.ChapterResult> rawCh = SeanimeExtensions.findChapters(ext, resolvedId);
                List<ChapterEntry> tmp = new ArrayList<>();
                for (int i = 0; i < rawCh.size(); i++) {
                    SeanimeExtensions.ChapterResult r = rawCh.get(i);
                    ChapterEntry ce = new ChapterEntry();
                    ce.id = r.id;
                    ce.extId = ext.id;
                    ce.mangaId = manga.id;
                    ce.title = r.title;
                    ce.chapterNum = r.chapter.isEmpty() ? String.valueOf(i + 1) : r.chapter;
                    ce.url = r.url;
                    ce.index = i;
                    tmp.add(ce);
                }
                mergeMissingChapters(out, tmp);
            } catch (Exception ignored) { }
        }

        // 2. Direct MangaDex paginated feed by smart title match when primary didn't already query MangaDex UUID
        if (!isNativeMd && needsMoreChapters(out)) {
            String mdId = MangaDexApi.findBestMangaDexId(titleCandidates(manga));
            if (!mdId.isEmpty()) {
                mergeMissingChapters(out, MangaDexApi.fetchAllFeedChapters(mdId, manga.id));
            }
        }

        // 3. Parallel multi-provider gap filler (WeebCentral + MangaPill + MangaRead) whenever Cap. 1 is missing or chapters are sparse
        if (needsMoreChapters(out)) {
            final List<String> cands = titleCandidates(manga);
            CompletableFuture<List<ChapterEntry>> wcFut = CompletableFuture.supplyAsync(() -> {
                for (String cand : cands) {
                    List<ChapterEntry> ch = fetchWeebCentralChaptersByTitle(cand, manga.id);
                    if (!ch.isEmpty()) return ch;
                }
                return Collections.emptyList();
            }, App.io);
            CompletableFuture<List<ChapterEntry>> mpFut = CompletableFuture.supplyAsync(() -> {
                for (String cand : cands) {
                    List<ChapterEntry> ch = fetchMangaPillChaptersByTitle(cand, manga.id);
                    if (!ch.isEmpty()) return ch;
                }
                return Collections.emptyList();
            }, App.io);
            CompletableFuture<List<ChapterEntry>> mrFut = CompletableFuture.supplyAsync(() -> {
                for (String cand : cands) {
                    List<ChapterEntry> ch = fetchMangaReadChaptersByTitle(cand, manga.id);
                    if (!ch.isEmpty()) return ch;
                }
                return Collections.emptyList();
            }, App.io);

            try { mergeMissingChapters(out, wcFut.get(9000, TimeUnit.MILLISECONDS)); } catch (Exception ignored) { }
            try { mergeMissingChapters(out, mpFut.get(4000, TimeUnit.MILLISECONDS)); } catch (Exception ignored) { }
            try { mergeMissingChapters(out, mrFut.get(4000, TimeUnit.MILLISECONDS)); } catch (Exception ignored) { }
        }

        // 4. Cascade across ALL remaining enabled TYPE_MANGA Seanime/Mangayomi JS extensions if still missing Cap. 1 or empty
        if (needsMoreChapters(out)) {
            List<String> cands = titleCandidates(manga);
            for (SeanimeExtensions.Extension other : SeanimeExtensions.byType(SeanimeExtensions.TYPE_MANGA)) {
                if (other.id.startsWith("nexus-mangadex") || "nexus-weebcentral".equals(other.id)
                    || "nexus-mangaread".equals(other.id) || "nexus-mangapill".equals(other.id)
                    || (ext != null && other.id.equals(ext.id))) continue;
                for (String q : cands) {
                    try {
                        List<SeanimeExtensions.MangaResult> res = SeanimeExtensions.searchManga(other, q);
                        for (int rIdx = 0; rIdx < Math.min(2, res.size()); rIdx++) {
                            SeanimeExtensions.MangaResult hit = res.get(rIdx);
                            List<SeanimeExtensions.ChapterResult> rawCh = SeanimeExtensions.findChapters(other, hit.id);
                            if (rawCh != null && !rawCh.isEmpty()) {
                                List<ChapterEntry> tmp = new ArrayList<>();
                                for (int i = 0; i < rawCh.size(); i++) {
                                    SeanimeExtensions.ChapterResult r = rawCh.get(i);
                                    ChapterEntry ce = new ChapterEntry();
                                    ce.id = r.id;
                                    ce.extId = other.id;
                                    ce.mangaId = manga.id;
                                    ce.title = r.title;
                                    ce.chapterNum = r.chapter.isEmpty() ? String.valueOf(i + 1) : r.chapter;
                                    ce.url = r.url;
                                    ce.index = i;
                                    tmp.add(ce);
                                }
                                mergeMissingChapters(out, tmp);
                                break;
                            }
                        }
                    } catch (Exception ignored) { }
                    if (!needsMoreChapters(out)) break;
                }
                if (!needsMoreChapters(out)) break;
            }
        }

        // 5. Merge persisted OfflineCache chapters (recovers offline state & never loses earlier complete lists)
        List<ChapterEntry> cached = OfflineCache.loadMangaChapters(manga.id);
        if (cached.isEmpty() && !manga.title.isEmpty()) {
            cached = OfflineCache.loadMangaChapters("title:" + manga.title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", ""));
        }
        if (!cached.isEmpty()) {
            if (out.isEmpty()) out.addAll(cached);
            else mergeMissingChapters(out, cached);
        }

        // 6. Merge locally downloaded chapters so offline reading always works
        OfflineManga om = findOfflineManga(manga.id);
        if (om != null) {
            for (OfflineChapter oc : om.chapters) {
                boolean exists = false;
                for (ChapterEntry ce : out) {
                    if (ce.id.equals(oc.chapterId)) { exists = true; break; }
                }
                if (!exists) {
                    ChapterEntry ce = new ChapterEntry();
                    ce.id = oc.chapterId;
                    ce.extId = oc.extId.isEmpty() ? manga.extId : oc.extId;
                    ce.mangaId = manga.id;
                    ce.chapterNum = oc.chapterNum;
                    ce.title = oc.title;
                    ce.index = out.size();
                    out.add(ce);
                }
            }
        }

        normalizeAndSortChapters(out);
        if (!out.isEmpty()) {
            OfflineCache.saveMangaChapters(manga.id, out);
            if (!manga.title.isEmpty()) {
                OfflineCache.saveMangaChapters("title:" + manga.title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", ""), out);
            }
        }
        return out;
    }

    /** Returns true when chapter list is empty, misses Chapter 1, or has early chapter holes (e.g. only 305..307). */
    static boolean needsMoreChapters(List<ChapterEntry> list) {
        if (list == null || list.isEmpty()) return true;
        normalizeAndSortChapters(list);
        float minCh = parseChapterFloat(list.get(0).chapterNum);
        float maxCh = parseChapterFloat(list.get(list.size() - 1).chapterNum);
        if (minCh > 1.5f && minCh < 999000f) return true;
        if (maxCh >= 5f && maxCh < 999000f) {
            boolean has2 = false, has3 = false;
            for (ChapterEntry c : list) {
                int n = Math.round(parseChapterFloat(c.chapterNum));
                if (n == 2) has2 = true;
                else if (n == 3) has3 = true;
            }
            if (!has2 || !has3) return true;
        }
        return list.size() < 4;
    }

    /**
     * Merges missing chapter numbers from `incoming` into `target` without discarding
     * already-loaded preferred translations (ES / ES-LA / EN) for existing chapter numbers.
     */
    static void mergeMissingChapters(List<ChapterEntry> target, List<ChapterEntry> incoming) {
        if (target == null || incoming == null || incoming.isEmpty()) return;
        normalizeAndSortChapters(incoming);
        java.util.Set<String> present = new java.util.HashSet<>();
        for (ChapterEntry ce : target) present.add(chapterMergeKey(ce));
        for (ChapterEntry ce : incoming) {
            String key = chapterMergeKey(ce);
            if (present.add(key)) {
                target.add(ce);
            }
        }
        normalizeAndSortChapters(target);
    }

    private static String chapterMergeKey(ChapterEntry ce) {
        float num = parseChapterFloat(ce.chapterNum);
        return num < 999000f
            ? ("n:" + (num == (int) num ? String.valueOf((int) num) : String.valueOf(num)))
            : ("id:" + ce.id);
    }

    /**
     * Ensures chapters ALWAYS begin from Chapter 1 (lowest chapter ascending: 1, 2, 3...),
     * removes duplicate scans of the exact same chapter number (preferring ES/ES-LA first),
     * and fixes inverted HTML/extension feeds.
     */
    static void normalizeAndSortChapters(List<ChapterEntry> list) {
        if (list == null || list.isEmpty()) return;
        // If scraper returned newest-first without numeric labels, flip when tail looks smaller than head
        if (list.size() >= 2 && parseChapterFloat(list.get(0).chapterNum) > parseChapterFloat(list.get(list.size() - 1).chapterNum)) {
            Collections.reverse(list);
        }
        list.sort((a, b) -> {
            float fa = parseChapterFloat(a.chapterNum);
            float fb = parseChapterFloat(b.chapterNum);
            int cmp = Float.compare(fa, fb);
            if (cmp != 0) return cmp;
            return Integer.compare(langPriority(a.title), langPriority(b.title));
        });
        Map<String, ChapterEntry> dedup = new LinkedHashMap<>();
        for (ChapterEntry ce : list) {
            float num = parseChapterFloat(ce.chapterNum);
            String key = num < 999000f
                ? ("n:" + (num == (int) num ? String.valueOf((int) num) : String.valueOf(num)))
                : ("id:" + ce.id);
            if (!dedup.containsKey(key)) {
                dedup.put(key, ce);
            }
        }
        list.clear();
        list.addAll(dedup.values());
        for (int i = 0; i < list.size(); i++) list.get(i).index = i;
    }

    private static int langPriority(String title) {
        if (title == null) return 3;
        String up = title.toUpperCase(Locale.ROOT);
        if (up.contains("[ES]") || up.contains("[ES-LA]")) return 0;
        if (up.contains("[EN]")) return 1;
        return 2;
    }

    static float parseChapterFloat(String ch) {
        if (ch == null || ch.trim().isEmpty()) return 999999f;
        String s = ch.trim();
        // Prefer explicit chapter markers (ignores preceding "Vol. 2" / "Tomo 1")
        java.util.regex.Matcher explicit = java.util.regex.Pattern.compile(
            "(?i)(?:cap(?:[íi]tulo)?|ch(?:apter)?|ep(?:isode)?|#)\\s*[:.\\-]?\\s*([0-9]+(?:\\.[0-9]+)?)")
            .matcher(s);
        if (explicit.find()) {
            try { return Float.parseFloat(explicit.group(1)); } catch (Exception ignored) { }
        }
        String noVol = s.replaceAll("(?i)(?:vol(?:umen|ume)?|tomo|t\\.?)\\s*[:.\\-]?\\s*[0-9]+(?:\\.[0-9]+)?", " ").trim();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("([0-9]+(?:\\.[0-9]+)?)").matcher(noVol);
        if (m.find()) {
            try { return Float.parseFloat(m.group(1)); } catch (Exception ignored) { }
        }
        String low = s.toLowerCase(Locale.ROOT);
        if (low.contains("prolog") || low.contains("oneshot") || low.contains("one-shot")) return 0f;
        return 999999f;
    }

    // ---- Direct WeebCentral, MangaRead & MangaPill Scrapers ----

    private static List<MangaEntry> searchWeebCentral(String query) {
        List<MangaEntry> out = new ArrayList<>();
        try {
            String html = StremioAddons.httpGet(
                "https://weebcentral.com/search/data?text=" + Uri.encode(query) + "&display_mode=Full+Display", 6500, 12000);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "href=\"(https://weebcentral\\.com/series/([A-Z0-9]+)/([^\"#?]+))\"",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
            java.util.Set<String> seen = new java.util.HashSet<>();
            while (m.find() && out.size() < 14) {
                String href = m.group(1), slug = m.group(3);
                if (href == null || !seen.add(href)) continue;
                MangaEntry e = new MangaEntry();
                e.id = "wc:" + href;
                e.extId = "nexus-weebcentral";
                e.title = slug.replace('-', ' ').trim();
                e.coverUrl = "https://temp.compsci88.com/cover/normal/" + m.group(2) + ".webp";
                e.sourceName = "WeebCentral";
                out.add(e);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static List<ChapterEntry> fetchWeebCentralChaptersByTitle(String title, String displayMangaId) {
        if (title == null || title.trim().isEmpty()) return Collections.emptyList();
        try {
            String html = StremioAddons.httpGet(
                "https://weebcentral.com/search/data?text=" + Uri.encode(title.trim()) + "&display_mode=Full+Display", 5500, 9000);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "href=\"(https://weebcentral\\.com/series/([A-Z0-9]+)/([^\"#?]+))\"",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
            String wantNorm = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
            String bestUrl = "";
            String fallbackUrl = "";
            while (m.find()) {
                String href = m.group(1), slug = m.group(3);
                String slugNorm = slug.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
                if (slugNorm.endsWith("novel") && !wantNorm.endsWith("novel")) continue;
                if (slugNorm.contains("ragnarok") && !wantNorm.contains("ragnarok")) continue;
                if (slugNorm.equals(wantNorm)) { bestUrl = href; break; }
                if (bestUrl.isEmpty() && (slugNorm.contains(wantNorm) || wantNorm.contains(slugNorm))) bestUrl = href;
                if (fallbackUrl.isEmpty()) fallbackUrl = href;
            }
            String chosen = !bestUrl.isEmpty() ? bestUrl : fallbackUrl;
            if (chosen.isEmpty()) return Collections.emptyList();
            return fetchWeebCentralSeriesChapters(chosen, displayMangaId);
        } catch (Exception e) {
            return Collections.emptyList();
        }
    }

    private static List<ChapterEntry> fetchWeebCentralSeriesChapters(String seriesUrl, String displayMangaId) {
        List<ChapterEntry> out = new ArrayList<>();
        try {
            java.util.regex.Matcher idm = java.util.regex.Pattern.compile("/series/([A-Z0-9]+)").matcher(seriesUrl);
            if (!idm.find()) return out;
            String sid = idm.group(1);
            String listHtml = StremioAddons.httpGet("https://weebcentral.com/series/" + sid + "/full-chapter-list", 6500, 12000);
            java.util.regex.Matcher cm = java.util.regex.Pattern.compile(
                "href=\"(/chapters/([A-Z0-9]+))\"[^>]*>(.*?)</a>",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL).matcher(listHtml);
            java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
            int idx = 0;
            while (cm.find()) {
                String path = cm.group(1);
                if (!seen.add(path)) continue;
                String rawInner = cm.group(3) == null ? "" : cm.group(3).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
                float parsed = parseChapterFloat(rawInner);
                String num = parsed < 999000f
                    ? (parsed == (int) parsed ? String.valueOf((int) parsed) : String.valueOf(parsed))
                    : String.valueOf(idx + 1);
                ChapterEntry ce = new ChapterEntry();
                ce.id = "wc:https://weebcentral.com" + path;
                ce.url = "https://weebcentral.com" + path;
                ce.extId = "nexus-weebcentral";
                ce.mangaId = displayMangaId;
                ce.chapterNum = num;
                ce.title = "WeebCentral [EN]";
                ce.index = idx++;
                out.add(ce);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static List<MangaEntry> searchMangaRead(String query) {
        List<MangaEntry> out = new ArrayList<>();
        try {
            String html = StremioAddons.httpGet("https://www.mangaread.org/?s=" + Uri.encode(query) + "&post_type=wp-manga", 6500, 12000);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<a[^>]+href=\"(https://www\\.mangaread\\.org/manga/[^\"/?#]+/)\"[^>]+title=\"([^\"]+)\"[^>]*>(.*?)</a>",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL).matcher(html);
            java.util.regex.Pattern imgP = java.util.regex.Pattern.compile(
                "(?:data-src|data-lazy-src|src)=\"((?:https?:)?//[^\"]+\\.(?:jpg|jpeg|png|webp)[^\"]*)\"",
                java.util.regex.Pattern.CASE_INSENSITIVE);
            java.util.Set<String> seen = new java.util.HashSet<>();
            while (m.find() && out.size() < 12) {
                String href = m.group(1);
                String title = android.text.Html.fromHtml(m.group(2), android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
                if (href == null || title.isEmpty() || !seen.add(href)) continue;
                MangaEntry e = new MangaEntry();
                e.id = "mr:" + href;
                e.extId = "nexus-mangaread";
                e.title = title;
                e.sourceName = "MangaRead";
                String inner = m.group(3) == null ? "" : m.group(3);
                java.util.regex.Matcher im = imgP.matcher(inner);
                if (im.find()) {
                    e.coverUrl = Warp.normalizeUrl(im.group(1));
                }
                out.add(e);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static List<ChapterEntry> fetchMangaReadChaptersByTitle(String title, String displayMangaId) {
        List<ChapterEntry> out = new ArrayList<>();
        try {
            if (title == null || title.trim().isEmpty()) return out;
            String html = StremioAddons.httpGet("https://www.mangaread.org/?s=" + Uri.encode(title.trim()) + "&post_type=wp-manga", 5000, 8500);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "<a[^>]+href=\"(https://www\\.mangaread\\.org/manga/([^\"/?#]+)/)\"[^>]*title=\"([^\"]+)\"",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
            String bestUrl = "";
            String wantNorm = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
            while (m.find()) {
                String href = m.group(1), slug = m.group(2), lbl = m.group(3);
                if (slug.contains("ragnarok") && !wantNorm.contains("ragnarok")) continue;
                String lblNorm = lbl.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
                if (lblNorm.equals(wantNorm) || lblNorm.contains(wantNorm) || bestUrl.isEmpty()) {
                    bestUrl = href;
                    if (lblNorm.equals(wantNorm)) break;
                }
            }
            if (bestUrl.isEmpty() && wantNorm.contains("sololeveling") && !wantNorm.contains("ragnarok")) {
                bestUrl = "https://www.mangaread.org/manga/solo-leveling-manhwa/";
            }
            if (bestUrl.isEmpty()) return out;
            String page = StremioAddons.httpGet(bestUrl, 5000, 9000);
            java.util.regex.Matcher cm = java.util.regex.Pattern.compile(
                "href=\"(" + java.util.regex.Pattern.quote(bestUrl) + "chapter-[^\"]+/)\"",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(page);
            java.util.LinkedHashSet<String> seenCh = new java.util.LinkedHashSet<>();
            while (cm.find()) seenCh.add(cm.group(1));
            int idx = 0;
            for (String chUrl : seenCh) {
                java.util.regex.Matcher nm = java.util.regex.Pattern.compile("chapter-([0-9]+(?:-[0-9]+)?)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(chUrl);
                String num = nm.find() ? nm.group(1).replace('-', '.') : String.valueOf(idx + 1);
                ChapterEntry ce = new ChapterEntry();
                ce.id = "mr:" + chUrl;
                ce.url = chUrl;
                ce.extId = "nexus-mangaread";
                ce.mangaId = displayMangaId;
                ce.chapterNum = num;
                ce.title = "MangaRead [EN]";
                ce.index = idx++;
                out.add(ce);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static List<ChapterEntry> fetchMangaPillChaptersByTitle(String title, String displayMangaId) {
        List<ChapterEntry> out = new ArrayList<>();
        try {
            if (title == null || title.trim().isEmpty()) return out;
            String html = StremioAddons.httpGet("https://mangapill.com/search?q=" + Uri.encode(title.trim()), 5000, 8500);
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("href=\"(/manga/[0-9]+/([^\"#?]+))\"", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
            String bestHref = "";
            String wantNorm = title.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
            while (m.find()) {
                String href = m.group(1), slug = m.group(2);
                if (slug.endsWith("-novel") || slug.contains("-novel")) continue;
                String slugNorm = slug.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "");
                if (slugNorm.equals(wantNorm)) { bestHref = href; break; }
                if (slugNorm.contains(wantNorm) && bestHref.isEmpty()) bestHref = href;
                if (bestHref.isEmpty()) bestHref = href;
            }
            if (bestHref.isEmpty()) return out;
            String mHtml = StremioAddons.httpGet("https://mangapill.com" + bestHref, 5000, 9000);
            java.util.regex.Matcher cm = java.util.regex.Pattern.compile(
                "href=\"(/chapters/[0-9-]+/([^\"#?]+))\"[^>]*>(.*?)</a>",
                java.util.regex.Pattern.CASE_INSENSITIVE | java.util.regex.Pattern.DOTALL).matcher(mHtml);
            java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
            int idx = 0;
            while (cm.find()) {
                String href = cm.group(1);
                String slug = cm.group(2) == null ? "" : cm.group(2);
                String label = cm.group(3) == null ? "" : cm.group(3).replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
                if (!seen.add(href)) continue;
                float parsed = parseChapterFloat(label);
                String num;
                if (parsed < 999000f) {
                    num = parsed == (int) parsed ? String.valueOf((int) parsed) : String.valueOf(parsed);
                } else {
                    java.util.regex.Matcher sm = java.util.regex.Pattern.compile("chapter-([0-9]+(?:-[0-9]+)?)", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(slug);
                    num = sm.find() ? sm.group(1).replace('-', '.') : String.valueOf(idx + 1);
                }
                ChapterEntry ce = new ChapterEntry();
                ce.id = "mp:https://mangapill.com" + href;
                ce.url = "https://mangapill.com" + href;
                ce.extId = "nexus-mangapill";
                ce.mangaId = displayMangaId;
                ce.chapterNum = num;
                ce.title = "MangaPill [EN]";
                ce.index = idx++;
                out.add(ce);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static List<PageEntry> fetchPages(String extId, String mangaId, String chapterId) throws Exception {
        return fetchPagesWithFallback(extId, mangaId, chapterId, "", "");
    }

    static List<PageEntry> fetchPagesWithFallback(String extId, String mangaId, String chapterId, String mangaTitle, String chapterNum) throws Exception {
        // 1. Offline local files first (instant 0ms, zero data)
        List<File> offline = offlinePageFiles(mangaId, chapterId);
        if (!offline.isEmpty()) {
            List<PageEntry> out = new ArrayList<>();
            for (File f : offline) {
                PageEntry pe = new PageEntry();
                pe.url = Uri.fromFile(f).toString();
                pe.localFile = true;
                out.add(pe);
            }
            return out;
        }

        // 2. Direct WeebCentral pages (`wc:...`)
        if (chapterId != null && (chapterId.startsWith("wc:") || chapterId.contains("weebcentral.com/"))) {
            String url = chapterId.startsWith("wc:") ? chapterId.substring(3) : chapterId;
            String html = StremioAddons.httpGet(url + "/images?is_prev=False&current_page=1&reading_style=long_strip", 6500, 11000);
            java.util.regex.Matcher pm = java.util.regex.Pattern.compile("src=\"(https?://[^\"]+\\.(?:jpg|jpeg|png|webp)[^\"]*)\"", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
            java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
            List<PageEntry> out = new ArrayList<>();
            while (pm.find()) {
                String u = pm.group(1);
                if (!seen.add(u) || u.contains("chapter-badge")) continue;
                PageEntry pe = new PageEntry();
                pe.url = u;
                pe.headers.put("Referer", "https://weebcentral.com/");
                out.add(pe);
            }
            if (!out.isEmpty()) return out;
        }

        // 3. Direct MangaRead pages (`mr:...`)
        if (chapterId != null && (chapterId.startsWith("mr:") || chapterId.contains("mangaread.org/"))) {
            String url = chapterId.startsWith("mr:") ? chapterId.substring(3) : chapterId;
            String html = StremioAddons.httpGet(url, 6000, 10000);
            java.util.regex.Matcher pm = java.util.regex.Pattern.compile("(https?://[^\"'\\s<>]+WP-manga/data/[^\"'\\s<>]+\\.(?:jpg|jpeg|png|webp))", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
            java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
            List<PageEntry> out = new ArrayList<>();
            while (pm.find()) {
                String u = pm.group(1);
                if (!seen.add(u)) continue;
                PageEntry pe = new PageEntry();
                pe.url = u;
                pe.headers.put("Referer", "https://www.mangaread.org/");
                out.add(pe);
            }
            if (!out.isEmpty()) return out;
        }

        // 4. Direct MangaPill pages (`mp:...`)
        if (chapterId != null && (chapterId.startsWith("mp:") || chapterId.contains("mangapill.com/"))) {
            String url = chapterId.startsWith("mp:") ? chapterId.substring(3) : chapterId;
            String html = StremioAddons.httpGet(url, 6000, 10000);
            java.util.regex.Matcher pm = java.util.regex.Pattern.compile("data-src=\"(https?://[^\"]+\\.(?:jpg|jpeg|png|webp)[^\"]*)\"", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(html);
            java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
            List<PageEntry> out = new ArrayList<>();
            while (pm.find()) {
                String u = pm.group(1);
                if (!seen.add(u)) continue;
                PageEntry pe = new PageEntry();
                pe.url = u;
                pe.headers.put("Referer", "https://mangapill.com/");
                out.add(pe);
            }
            if (!out.isEmpty()) return out;
        }

        // 5. Direct MangaDex at-home API (rate-limited + User-Agent compliant + OAuth2 token when signed in)
        if (chapterId != null && chapterId.matches("[0-9a-fA-F-]{32,36}")) {
            try {
                List<PageEntry> mdPages = MangaDexApi.fetchAtHomePages(chapterId, App.slowNet());
                if (!mdPages.isEmpty()) return mdPages;
            } catch (Exception ignored) { }
        }

        // 6. Seanime extension provider
        SeanimeExtensions.Extension ext = findExtension(extId);
        if (ext != null && SeanimeExtensions.TYPE_MANGA.equals(ext.type)) {
            try {
                List<SeanimeExtensions.PageResult> res = SeanimeExtensions.findChapterPages(ext, chapterId);
                if (!res.isEmpty()) {
                    List<PageEntry> out = new ArrayList<>();
                    for (SeanimeExtensions.PageResult pr : res) {
                        if (pr.url == null || pr.url.trim().isEmpty()) continue;
                        PageEntry pe = new PageEntry();
                        pe.url = pr.url.trim();
                        pe.headers.putAll(pr.headers);
                        out.add(pe);
                    }
                    if (!out.isEmpty()) return out;
                }
            } catch (Exception ignored) { }
        }

        // 7. Automatic cross-provider recovery by matching (mangaTitle, chapterNum) if MangaDex failed/rate-limited
        if (mangaTitle != null && !mangaTitle.trim().isEmpty() && chapterNum != null && !chapterNum.trim().isEmpty()) {
            float want = parseChapterFloat(chapterNum);
            if (want < 999000f) {
                for (ChapterEntry ce : fetchWeebCentralChaptersByTitle(mangaTitle.trim(), mangaId)) {
                    if (Math.abs(parseChapterFloat(ce.chapterNum) - want) < 0.05f && !ce.id.equals(chapterId)) {
                        List<PageEntry> alt = fetchPagesWithFallback(ce.extId, mangaId, ce.id, "", "");
                        if (!alt.isEmpty()) return alt;
                    }
                }
                for (ChapterEntry ce : fetchMangaPillChaptersByTitle(mangaTitle.trim(), mangaId)) {
                    if (Math.abs(parseChapterFloat(ce.chapterNum) - want) < 0.05f && !ce.id.equals(chapterId)) {
                        List<PageEntry> alt = fetchPagesWithFallback(ce.extId, mangaId, ce.id, "", "");
                        if (!alt.isEmpty()) return alt;
                    }
                }
            }
        }
        return Collections.emptyList();
    }

    // ---- Offline Chapter Downloader & Store ----

    static synchronized List<OfflineManga> offlineMangas() {
        if (offlineCache != null) return new ArrayList<>(offlineCache);
        List<OfflineManga> out = new ArrayList<>();
        File idx = new File(offlineRoot(), "index.json");
        if (!idx.exists()) {
            offlineCache = out;
            return out;
        }
        try {
            JSONArray a = new JSONArray(Sites.readAll(new FileInputStream(idx)));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                OfflineManga om = new OfflineManga();
                om.mangaId = o.optString("mangaId");
                om.extId = o.optString("extId");
                om.title = o.optString("title");
                om.coverPath = o.optString("coverPath");
                om.coverUrl = o.optString("coverUrl");
                JSONArray chs = o.optJSONArray("chapters");
                for (int j = 0; chs != null && j < chs.length(); j++) {
                    JSONObject co = chs.getJSONObject(j);
                    OfflineChapter oc = new OfflineChapter();
                    oc.chapterId = co.optString("chapterId");
                    oc.mangaId = om.mangaId;
                    oc.extId = co.optString("extId", om.extId);
                    oc.chapterNum = co.optString("chapterNum", "1");
                    oc.title = co.optString("title");
                    oc.dirName = co.optString("dirName");
                    oc.pagesCount = co.optInt("pagesCount");
                    oc.sizeBytes = co.optLong("sizeBytes");
                    oc.downloadedAt = co.optLong("downloadedAt");
                    File chDir = new File(new File(offlineRoot(), safeName(om.mangaId)), oc.dirName);
                    if (chDir.exists() && chDir.listFiles() != null && chDir.listFiles().length > 0) {
                        om.chapters.add(oc);
                    }
                }
                if (!om.chapters.isEmpty()) {
                    om.chapters.sort((x, y) -> Float.compare(parseChapterFloat(x.chapterNum), parseChapterFloat(y.chapterNum)));
                    out.add(om);
                }
            }
        } catch (Exception ignored) { }
        offlineCache = out;
        return new ArrayList<>(out);
    }

    private static synchronized void saveOfflineIndex(List<OfflineManga> list) {
        offlineCache = new ArrayList<>(list);
        JSONArray a = new JSONArray();
        for (OfflineManga om : list) {
            try {
                JSONObject o = new JSONObject()
                    .put("mangaId", om.mangaId)
                    .put("extId", om.extId)
                    .put("title", om.title)
                    .put("coverPath", om.coverPath)
                    .put("coverUrl", om.coverUrl);
                JSONArray chs = new JSONArray();
                for (OfflineChapter oc : om.chapters) {
                    chs.put(new JSONObject()
                        .put("chapterId", oc.chapterId)
                        .put("extId", oc.extId)
                        .put("chapterNum", oc.chapterNum)
                        .put("title", oc.title)
                        .put("dirName", oc.dirName)
                        .put("pagesCount", oc.pagesCount)
                        .put("sizeBytes", oc.sizeBytes)
                        .put("downloadedAt", oc.downloadedAt));
                }
                o.put("chapters", chs);
                a.put(o);
            } catch (Exception ignored) { }
        }
        try (FileOutputStream fos = new FileOutputStream(new File(offlineRoot(), "index.json"))) {
            fos.write(a.toString().getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) { }
        notifyDlListeners();
    }

    static OfflineManga findOfflineManga(String mangaId) {
        if (mangaId == null || mangaId.isEmpty()) return null;
        for (OfflineManga om : offlineMangas()) {
            if (mangaId.equals(om.mangaId)) return om;
        }
        return null;
    }

    static boolean isChapterDownloaded(String mangaId, String chapterId) {
        return !offlinePageFiles(mangaId, chapterId).isEmpty();
    }

    static List<File> offlinePageFiles(String mangaId, String chapterId) {
        if (mangaId == null || chapterId == null || mangaId.isEmpty() || chapterId.isEmpty()) return Collections.emptyList();
        File chDir = new File(new File(offlineRoot(), safeName(mangaId)), safeName(chapterId));
        File[] files = chDir.listFiles((d, name) -> name.endsWith(".jpg") || name.endsWith(".png") || name.endsWith(".webp"));
        if (files == null || files.length == 0) return Collections.emptyList();
        List<File> list = new ArrayList<>();
        java.util.Arrays.sort(files, Comparator.comparing(File::getName));
        for (File f : files) if (f.length() > 0) list.add(f);
        return list;
    }

    static void downloadChapter(MangaEntry manga, ChapterEntry chap) {
        if (manga == null || chap == null) return;
        ActiveDl prev = activeDownloads.get(chap.id);
        if (prev != null && "running".equals(prev.status)) return;

        final ActiveDl state = new ActiveDl();
        state.chapterId = chap.id;
        state.status = "running";
        activeDownloads.put(chap.id, state);
        notifyDlListeners();

        dlPool.execute(() -> {
            try {
                List<PageEntry> pages = fetchPagesWithFallback(chap.extId, manga.id, chap.id, manga.title, chap.chapterNum);
                if (pages.isEmpty()) throw new Exception("Sin páginas disponibles");
                state.total = pages.size();
                notifyDlListeners();

                File mangaDir = new File(offlineRoot(), safeName(manga.id));
                if (!mangaDir.exists()) mangaDir.mkdirs();

                // Save cover locally if available
                String coverPath = "";
                File coverFile = new File(mangaDir, "cover.jpg");
                if (coverFile.exists() && coverFile.length() > 0) {
                    coverPath = coverFile.getAbsolutePath();
                } else if (manga.coverUrl != null && manga.coverUrl.startsWith("http")) {
                    try {
                        downloadFile(manga.coverUrl, null, coverFile);
                        coverPath = coverFile.getAbsolutePath();
                    } catch (Exception ignored) { }
                }

                File chDir = new File(mangaDir, safeName(chap.id));
                if (!chDir.exists()) chDir.mkdirs();

                long totalBytes = 0;
                for (int i = 0; i < pages.size(); i++) {
                    PageEntry pe = pages.get(i);
                    String ext = pe.url.toLowerCase(Locale.ROOT).contains(".png") ? ".png"
                        : pe.url.toLowerCase(Locale.ROOT).contains(".webp") ? ".webp" : ".jpg";
                    File dest = new File(chDir, String.format(Locale.ROOT, "%04d%s", i, ext));
                    if (!dest.exists() || dest.length() == 0) {
                        downloadFile(pe.url, pe.headers, dest);
                    }
                    totalBytes += dest.length();
                    state.done = i + 1;
                    notifyDlListeners();
                }

                registerDownloadedChapter(manga, chap, coverPath, pages.size(), totalBytes);
                state.status = "done";
                LevelsRewards.recordStat("downloads", 1);
                LevelsRewards.recordStat("manga_dl", 1);
                Profiles.awardXp(20, false);
                notifyDlListeners();
            } catch (Exception e) {
                state.status = "error";
                state.error = e.getMessage() != null ? e.getMessage() : "Error";
                notifyDlListeners();
            }
        });
    }

    static void downloadChaptersBatch(MangaEntry manga, List<ChapterEntry> chaps) {
        if (manga == null || chaps == null) return;
        for (ChapterEntry c : chaps) {
            if (!isChapterDownloaded(manga.id, c.id)) {
                downloadChapter(manga, c);
            }
        }
    }

    private static synchronized void registerDownloadedChapter(MangaEntry manga, ChapterEntry chap, String coverPath, int pagesCount, long totalBytes) {
        List<OfflineManga> list = offlineMangas();
        OfflineManga target = null;
        for (OfflineManga om : list) {
            if (manga.id.equals(om.mangaId)) { target = om; break; }
        }
        if (target == null) {
            target = new OfflineManga();
            target.mangaId = manga.id;
            target.extId = manga.extId;
            target.title = manga.title;
            target.coverUrl = manga.coverUrl;
            target.coverPath = coverPath;
            list.add(0, target);
        } else if (target.coverPath.isEmpty() && !coverPath.isEmpty()) {
            target.coverPath = coverPath;
        }
        for (Iterator<OfflineChapter> it = target.chapters.iterator(); it.hasNext(); ) {
            if (it.next().chapterId.equals(chap.id)) it.remove();
        }
        OfflineChapter oc = new OfflineChapter();
        oc.chapterId = chap.id;
        oc.mangaId = manga.id;
        oc.extId = chap.extId;
        oc.chapterNum = chap.chapterNum;
        oc.title = chap.title;
        oc.dirName = safeName(chap.id);
        oc.pagesCount = pagesCount;
        oc.sizeBytes = totalBytes;
        oc.downloadedAt = System.currentTimeMillis();
        target.chapters.add(oc);
        target.chapters.sort((x, y) -> Float.compare(parseChapterFloat(x.chapterNum), parseChapterFloat(y.chapterNum)));
        saveOfflineIndex(list);
    }

    static synchronized void deleteChapter(String mangaId, String chapterId) {
        File chDir = new File(new File(offlineRoot(), safeName(mangaId)), safeName(chapterId));
        deleteRecursive(chDir);
        List<OfflineManga> list = offlineMangas();
        for (Iterator<OfflineManga> it = list.iterator(); it.hasNext(); ) {
            OfflineManga om = it.next();
            if (!mangaId.equals(om.mangaId)) continue;
            om.chapters.removeIf(c -> c.chapterId.equals(chapterId));
            if (om.chapters.isEmpty()) {
                deleteRecursive(new File(offlineRoot(), safeName(mangaId)));
                it.remove();
            }
        }
        activeDownloads.remove(chapterId);
        saveOfflineIndex(list);
    }

    static synchronized void deleteManga(String mangaId) {
        deleteRecursive(new File(offlineRoot(), safeName(mangaId)));
        List<OfflineManga> list = offlineMangas();
        list.removeIf(om -> mangaId.equals(om.mangaId));
        saveOfflineIndex(list);
    }

    private static void deleteRecursive(File f) {
        if (f == null || !f.exists()) return;
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteRecursive(c);
        f.delete();
    }

    private static void downloadFile(String url, Map<String, String> headers, File dest) throws Exception {
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        HttpURLConnection c = Warp.connect(url, Warp.proxyFor(Uri.parse(url).getHost()), 7000, 15000);
        if (headers != null) {
            for (Map.Entry<String, String> e : headers.entrySet()) {
                if ("authorization".equalsIgnoreCase(e.getKey()) && !MangaDexApi.isAuthAllowedHost(url)) continue;
                c.setRequestProperty(e.getKey(), e.getValue());
            }
        }
        try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        } finally {
            c.disconnect();
        }
        if (dest.exists()) dest.delete();
        if (!tmp.renameTo(dest)) throw new Exception("No se pudo guardar página");
    }

    // ---- Reading Progress ----

    static void saveReadProgress(String mangaId, String chapterId, String chapterNum, int pageIdx) {
        if (mangaId == null || mangaId.isEmpty()) return;
        try {
            JSONObject o = new JSONObject()
                .put("chapterId", chapterId)
                .put("chapterNum", chapterNum)
                .put("page", pageIdx);
            App.prefs.edit().putString("manga_prog_" + Profiles.current().id + "_" + safeName(mangaId), o.toString()).apply();
        } catch (Exception ignored) { }
    }

    static ReadProgress getReadProgress(String mangaId) {
        if (mangaId == null || mangaId.isEmpty()) return null;
        try {
            String raw = App.prefs.getString("manga_prog_" + Profiles.current().id + "_" + safeName(mangaId), "");
            if (raw.isEmpty()) return null;
            JSONObject o = new JSONObject(raw);
            ReadProgress rp = new ReadProgress();
            rp.chapterId = o.optString("chapterId");
            rp.chapterNum = o.optString("chapterNum");
            rp.pageIndex = o.optInt("page", 0);
            return rp;
        } catch (Exception e) {
            return null;
        }
    }

    // ---- Manga Favorites (Profile-Scoped) ----

    static List<MangaEntry> favorites() {
        try {
            String raw = App.prefs.getString(Profiles.key("manga_favorites"), "[]");
            return parseEntryArray(new JSONArray(raw));
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    static boolean isFavorite(String mangaId) {
        if (mangaId == null || mangaId.isEmpty()) return false;
        for (MangaEntry m : favorites()) if (mangaId.equals(m.id)) return true;
        return false;
    }

    /** Adds (newest first) or removes; returns true if the manga is now a favorite. */
    static boolean toggleFavorite(MangaEntry m) {
        if (m == null || m.id == null || m.id.isEmpty()) return false;
        List<MangaEntry> list = favorites();
        boolean removed = list.removeIf(e -> m.id.equals(e.id));
        if (!removed) {
            list.add(0, m);
            Profiles.awardXp(10, false);
        }
        App.prefs.edit().putString(Profiles.key("manga_favorites"), serializeEntryArray(list).toString()).apply();
        return !removed;
    }

    // ---- JSON Parsers ----

    static String resolveCoverFallback(MangaEntry manga) {
        if (manga == null) return "";
        if (manga.coverUrl != null && !manga.coverUrl.trim().isEmpty()) return manga.coverUrl.trim();
        for (String t : titleCandidates(manga)) {
            if (t == null || t.trim().isEmpty()) continue;
            try {
                String url = "https://api.mangadex.org/manga?limit=4&includes[]=cover_art&title=" + Uri.encode(t.trim()) + "&order[relevance]=desc";
                String raw = MangaDexApi.get(url, 4500, 7500);
                JSONArray data = new JSONObject(raw).optJSONArray("data");
                for (int i = 0; data != null && i < data.length(); i++) {
                    MangaEntry parsed = parseMangaDexObject(data.getJSONObject(i), "nexus-mangadex", "MangaDex");
                    if (parsed != null && !parsed.coverUrl.isEmpty()) {
                        manga.coverUrl = parsed.coverUrl;
                        return parsed.coverUrl;
                    }
                }
            } catch (Exception ignored) { }
        }
        try {
            List<MangaEntry> al = fetchAniListFallback("popular", manga.title);
            for (MangaEntry e : al) {
                if (!e.coverUrl.isEmpty()) {
                    manga.coverUrl = e.coverUrl;
                    return e.coverUrl;
                }
            }
        } catch (Exception ignored) { }
        return "";
    }

    private static MangaEntry parseMangaDexObject(JSONObject m, String extId, String sourceName) {
        if (m == null) return null;
        MangaEntry entry = new MangaEntry();
        entry.id = m.optString("id");
        entry.extId = extId;
        entry.sourceName = sourceName;
        List<String> alts = new ArrayList<>();
        JSONObject attr = m.optJSONObject("attributes");
        if (attr != null) {
            JSONObject titles = attr.optJSONObject("title");
            if (titles != null) {
                entry.title = titles.optString("es", titles.optString("es-la", titles.optString("en", titles.optString("ja-ro"))));
                for (Iterator<String> it = titles.keys(); it.hasNext(); ) {
                    String v = titles.optString(it.next());
                    if (!v.isEmpty() && !"null".equals(v)) {
                        if (entry.title.isEmpty()) entry.title = v;
                        if (!alts.contains(v)) alts.add(v);
                    }
                }
            }
            JSONArray altArr = attr.optJSONArray("altTitles");
            for (int k = 0; altArr != null && k < Math.min(8, altArr.length()); k++) {
                JSONObject ao = altArr.optJSONObject(k);
                if (ao == null) continue;
                for (Iterator<String> it = ao.keys(); it.hasNext(); ) {
                    String lang = it.next();
                    if ("en".equals(lang) || "es".equals(lang) || "es-la".equals(lang) || "ja-ro".equals(lang) || "ko-ro".equals(lang)) {
                        String av = ao.optString(lang);
                        if (!av.isEmpty() && !"null".equals(av) && !alts.contains(av)) alts.add(av);
                    }
                }
            }
            JSONObject descs = attr.optJSONObject("description");
            if (descs != null) {
                entry.description = descs.optString("es", descs.optString("es-la", descs.optString("en")));
            }
            int yr = attr.optInt("year", 0);
            if (yr > 0) entry.year = String.valueOf(yr);
        }
        entry.altTitles = String.join("|", alts);
        JSONArray rels = m.optJSONArray("relationships");
        for (int j = 0; rels != null && j < rels.length(); j++) {
            JSONObject rel = rels.optJSONObject(j);
            if (rel != null && "cover_art".equals(rel.optString("type"))) {
                JSONObject ra = rel.optJSONObject("attributes");
                String fn = ra != null ? ra.optString("fileName") : "";
                if (!fn.isEmpty()) {
                    entry.coverUrl = "https://uploads.mangadex.org/covers/" + entry.id + "/" + fn + ".256.jpg";
                }
                break;
            }
        }
        return entry.id.isEmpty() || entry.title.isEmpty() ? null : entry;
    }

    static JSONArray serializeEntryArray(List<MangaEntry> list) {
        JSONArray a = new JSONArray();
        for (MangaEntry e : list) {
            try {
                a.put(new JSONObject()
                    .put("id", e.id)
                    .put("extId", e.extId)
                    .put("title", e.title)
                    .put("altTitles", e.altTitles)
                    .put("coverUrl", e.coverUrl)
                    .put("description", e.description)
                    .put("year", e.year)
                    .put("sourceName", e.sourceName));
            } catch (Exception ignored) { }
        }
        return a;
    }

    static List<MangaEntry> parseEntryArray(JSONArray a) {
        List<MangaEntry> out = new ArrayList<>();
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            JSONObject o = a.optJSONObject(i);
            if (o == null) continue;
            MangaEntry e = new MangaEntry();
            e.id = o.optString("id");
            e.extId = o.optString("extId", "nexus-mangadex");
            e.title = o.optString("title");
            e.altTitles = o.optString("altTitles");
            e.coverUrl = o.optString("coverUrl");
            e.description = o.optString("description");
            e.year = o.optString("year");
            e.sourceName = o.optString("sourceName", "MangaDex");
            if (!e.id.isEmpty() && !e.title.isEmpty()) out.add(e);
        }
        return out;
    }

    static JSONArray serializeChapters(List<ChapterEntry> chaps) {
        JSONArray a = new JSONArray();
        for (ChapterEntry c : chaps) {
            try {
                a.put(new JSONObject()
                    .put("id", c.id)
                    .put("extId", c.extId)
                    .put("mangaId", c.mangaId)
                    .put("title", c.title)
                    .put("chapterNum", c.chapterNum)
                    .put("url", c.url)
                    .put("index", c.index));
            } catch (Exception ignored) { }
        }
        return a;
    }

    static List<ChapterEntry> parseChapters(String json) {
        List<ChapterEntry> out = new ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                ChapterEntry c = new ChapterEntry();
                c.id = o.optString("id");
                c.extId = o.optString("extId", "nexus-mangadex");
                c.mangaId = o.optString("mangaId");
                c.title = o.optString("title");
                c.chapterNum = o.optString("chapterNum", String.valueOf(i + 1));
                c.url = o.optString("url");
                c.index = o.optInt("index", i);
                if (!c.id.isEmpty()) out.add(c);
            }
        } catch (Exception ignored) { }
        return out;
    }
}
