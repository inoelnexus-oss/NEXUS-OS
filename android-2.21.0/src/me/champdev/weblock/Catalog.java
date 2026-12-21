package me.champdev.weblock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/** Movies and series from Cinemeta (Stremio's public catalog, no key): popular lists, search, details with episodes. */
final class Catalog {
    static final String BASE = "https://v3-cinemeta.strem.io";
    static final long TTL = 6L * 3600 * 1000;
    static final String[] GENRES = {"Action", "Adventure", "Animation", "Biography", "Comedy", "Crime", "Documentary", "Drama", "Family",
        "Fantasy", "History", "Horror", "Mystery", "Romance", "Sci-Fi", "Sport", "Thriller", "War", "Western"};
    /** Genre chips that are really other lists: popular titles out lately (see fresh), and Cinemeta's catalog of this year's releases. */
    static final String NEW = "New";
    /** Worldwide multi-country/multi-language mix showcase chip. */
    static final String GENRE_INTL = "intl:all";
    /** Public-domain cinema & animation archive from ApiDeposu/Archive.org. */
    static final String GENRE_ARCHIVE = "archive";
    /** A row's `extra` for New anime (see newAnime). */
    static final String NEW_ANIME = "anime=new", TRENDING_ANIME = "anime=trending";
    /** The Anime tab's grid: Kitsu's most popular anime (paged), every title marked as anime. Used as the tab's genre. */
    static final String POPULAR_ANIME = "anime-popular";
    /** Adult-only Hentai anime genre (strictly hidden & blocked for Kid profiles). */
    static final String GENRE_HENTAI = "hentai";

    /** Kitsu's page for the grid's skip: Kitsu repeats page one at skip=20, so later pages start at 40 (20 per page). */
    static List<Title> popularAnime(String extra, boolean diskOnly) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("skip=(\\d+)").matcher(extra);
        int skip = m.find() ? Integer.parseInt(m.group(1)) : 0;
        return kitsu("kitsu-anime-popular", new int[]{skip == 0 ? 0 : skip + 20}, 0, diskOnly);
    }
    static final String KITSU = "https://anime-kitsu.strem.fun";

    static final class Episode {
        int season, number;
        String title = "", overview = "", thumb = "";
    }

    static final class Title {
        String tmdb = "";   // TheMovieDB id (Cinemeta meta only): many sites key their pages by it
        String id = "", type = "movie", name = "", year = "", rating = "", poster = "", background = "", overview = "", runtime = "", genres = "";
        String cast = "", director = "", writer = "", country = "", awards = "", status = "";   // from the detail page
        String trailer = "";   // YouTube id (detail page)
        String released = "";   // "2026-10-02T00:00:00.000Z": cinema release for a movie, first episode for a series
        String addonUrl = "";   // non-empty when loaded from a custom Stremio addon catalog
        String altTitles = "";  // pipe-separated alternative titles (e.g. English / Romaji)
        String altImdb = "";    // resolved IMDb id (tt...) for MyDramaList titles so P2P/addons work
        String mdlSlug = "";    // MyDramaList slug when loaded via Kuryana
        boolean anime;   // set by search, from Kitsu's anime list
        boolean dorama;  // Asian live-action drama / movie
        boolean adult;   // adult/explicit rating flag
        final List<Episode> episodes = new ArrayList<>();

        boolean series() { return "series".equals(type) || "anime".equals(type); }

        String imdbId() { return id != null && id.startsWith("tt") ? id : (altImdb == null ? "" : altImdb); }

        String kind() { return dorama ? "Dorama" : anime ? "Anime" : series() ? "TV Series" : "Movie"; }
    }

    /** One catalog page. type = movie|series; extra = "" | "genre=Comedy" | "skip=50" | "search=text". Null when offline with nothing cached. */
    static List<Title> list(String type, String extra) {
        if (extra.startsWith("local=")) return local(type, extra.substring(6), false, false);
        if (extra.equals("genre=" + GENRE_INTL)) return international(type, false, false);
        if (extra.equals("genre=" + GENRE_ARCHIVE)) return ApiDeposuProviders.featuredArchiveClassics(false, false);
        if (extra.startsWith("genre=" + LANG)) return language(type, extra.substring(6 + LANG.length()), false, false);
        if (extra.equals(NEW_ANIME)) return newAnime(false, false);
        if (extra.equals(TRENDING_ANIME)) return kitsu("kitsu-anime-trending", new int[]{0}, 0, false, false);
        if (extra.startsWith("genre=" + GENRE_HENTAI)) return hentaiAnime(extra, false, false);
        if (extra.startsWith("genre=" + POPULAR_ANIME)) return popularAnime(extra, false, false);
        if (extra.startsWith("genre=" + NEW)) return extra.contains("skip=") ? new ArrayList<>() : fresh(type, false, false);   // one page only
        String text = get(path(type, extra), !extra.startsWith("search="));
        return text == null ? null : parseList(text, type);
    }

    static String path(String type, String extra) {
        return "/catalog/" + type + "/top" + (extra.isEmpty() ? "" : "/" + extra) + ".json";
    }

    /**
     * New: the newest releases, newest first. The first 100 of this year's catalog (and last year's while the 200-day window reaches
     * back into it), keeping what is already out: a movie from its cinema release (sites have a CAM copy within days), a series from its
     * first episode. Upcoming titles are left out. `diskOnly`: null unless every page is already cached. Null when offline with nothing cached.
     */
    static List<Title> fresh(String type, boolean diskOnly) {
        return fresh(type, diskOnly, false);
    }

    static List<Title> fresh(String type, boolean diskOnly, boolean allowStaleDisk) {
        java.time.LocalDate now = java.time.LocalDate.now();
        long today = now.toEpochDay();
        java.util.Map<String, Title> found = new java.util.LinkedHashMap<>();
        boolean any = false;
        for (int year = now.getYear(); year >= now.minusDays(200).getYear(); year--) {
            for (int skip = 0; skip < 100; skip += 50) {
                String path = "/catalog/" + type + "/year/genre=" + year + (skip == 0 ? "" : "&skip=" + skip) + ".json";
                String text = diskOnly ? (allowStaleDisk ? diskAny(path) : disk(path)) : get(path, true);
                if (text == null) { if (diskOnly && !allowStaleDisk) return null; continue; }
                any = true;
                for (Title t : parseList(text, type)) if (isNew(t, today)) found.putIfAbsent(t.id, t);
            }
        }
        if (!any) return null;
        List<Title> out = new ArrayList<>(found.values());
        out.sort((a, b) -> b.released.compareTo(a.released));   // ISO dates sort as text
        return out;
    }

    static List<Title> popularAnime(String extra, boolean diskOnly, boolean allowStaleDisk) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("skip=(\\d+)").matcher(extra);
        int skip = m.find() ? Integer.parseInt(m.group(1)) : 0;
        return kitsu("kitsu-anime-popular", new int[]{skip == 0 ? 0 : skip + 20}, 0, diskOnly, allowStaleDisk);
    }

    /**
     * New anime: Kitsu's top airing shows (five pages) that started this year (or last year, early in the year), most popular first.
     * Only ones with an IMDb id, so the title page and the sites' search work as for any series. `diskOnly`/null as in fresh().
     */
    static List<Title> newAnime(boolean diskOnly) {
        return newAnime(diskOnly, false);
    }

    static List<Title> newAnime(boolean diskOnly, boolean allowStaleDisk) {
        // Kitsu's skip=20 repeats page one; 40 onwards are the next pages
        return kitsu("kitsu-anime-airing", new int[]{0, 40, 60, 80, 100}, java.time.LocalDate.now().minusDays(120).getYear(), diskOnly, allowStaleDisk);
    }

    /** A Kitsu catalog's shows with an IMDb id, those that started in `from` or later (0 = all), each once, in Kitsu's order. */
    static List<Title> kitsu(String catalog, int[] skips, int from, boolean diskOnly) {
        return kitsu(catalog, skips, from, diskOnly, false);
    }

    static List<Title> kitsu(String catalog, int[] skips, int from, boolean diskOnly, boolean allowStaleDisk) {
        java.util.Map<String, Title> out = new java.util.LinkedHashMap<>();
        boolean any = false;
        for (int skip : skips) {
            String path = KITSU + "/catalog/anime/" + catalog + (skip == 0 ? "" : "/skip=" + skip) + ".json";
            String text = diskOnly ? (allowStaleDisk ? diskAny(path) : disk(path)) : get(path, true);
            if (text == null) { if (diskOnly && !allowStaleDisk) return null; continue; }
            any = true;
            try {
                JSONArray metas = new JSONObject(text).getJSONArray("metas");
                for (int i = 0; i < metas.length(); i++) {
                    JSONObject o = metas.getJSONObject(i);
                    String imdb = o.optString("imdb_id");
                    if (!imdb.startsWith("tt") || startYear(o.optString("releaseInfo")) < from) continue;
                    Title t = parse(o, o.optString("type").equals("movie") ? "movie" : "series");
                    t.id = imdb;
                    t.anime = true;
                    out.putIfAbsent(t.id, t);
                }
            } catch (JSONException ignored) { }
        }
        return any ? new ArrayList<>(out.values()) : null;
    }

    static List<Title> hentaiAnime(String extra, boolean diskOnly, boolean allowStaleDisk) {
        if (Profiles.isKidActive()) return new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("skip=(\\d+)").matcher(extra);
        int skip = m.find() ? Integer.parseInt(m.group(1)) : 0;
        int pageNum = (skip / 24) + 1;
        String cacheId = "anilist_hentai_p" + pageNum;
        File f = file(cacheId);
        String json = null;
        if (f.exists() && (allowStaleDisk || System.currentTimeMillis() - f.lastModified() < TTL)) {
            try { json = Sites.readAll(new java.io.FileInputStream(f)); } catch (IOException ignored) { }
        }
        if (json == null && !diskOnly) {
            try {
                String gql = "query { Page(page:" + pageNum + ", perPage:24) { media(type:ANIME, genre_in:[\"Hentai\"], sort:POPULARITY_DESC) { id idMal title { romaji english } coverImage { large } bannerImage description(asHtml:false) seasonYear genres episodes averageScore } } }";
                String body = new JSONObject().put("query", gql).toString();
                java.net.HttpURLConnection c = Warp.connect("https://graphql.anilist.co", java.net.Proxy.NO_PROXY,
                    NetSpeedGuard.connectTimeoutMs(6500), NetSpeedGuard.readTimeoutMs(11000));
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/json");
                c.setRequestProperty("Accept", "application/json");
                c.setRequestProperty("Accept-Encoding", "gzip, deflate");
                try (java.io.OutputStream os = c.getOutputStream()) {
                    os.write(body.getBytes(StandardCharsets.UTF_8));
                }
                if (c.getResponseCode() >= 200 && c.getResponseCode() < 300) {
                    json = Sites.readAll(NetSpeedGuard.openDecodedStream(c));
                    if (json != null && !json.isEmpty()) {
                        try (FileOutputStream fos = new FileOutputStream(f)) {
                            fos.write(json.getBytes(StandardCharsets.UTF_8));
                        }
                    }
                }
                c.disconnect();
            } catch (Exception ignored) { }
        }
        if (json == null && diskOnly) return null;
        if (json == null) return new ArrayList<>();
        List<Title> out = new ArrayList<>();
        try {
            JSONArray media = new JSONObject(json).getJSONObject("data").getJSONObject("Page").getJSONArray("media");
            for (int i = 0; i < media.length(); i++) {
                JSONObject o = media.getJSONObject(i);
                JSONObject tt = o.optJSONObject("title");
                String romaji = tt != null ? tt.optString("romaji") : "";
                String english = tt != null ? tt.optString("english") : "";
                String name = !english.isEmpty() && !"null".equals(english) ? english : romaji;
                if (name.isEmpty()) continue;
                Title t = new Title();
                int alId = o.optInt("id");
                t.id = "kitsu:" + alId;
                t.type = "series";
                t.name = name;
                t.altTitles = romaji.equals(name) ? "" : romaji;
                t.anime = true;
                t.adult = true;
                t.year = o.optInt("seasonYear") > 0 ? String.valueOf(o.optInt("seasonYear")) : "";
                t.rating = o.optInt("averageScore") > 0 ? String.valueOf(o.optInt("averageScore") / 10.0) : "";
                JSONObject cov = o.optJSONObject("coverImage");
                t.poster = cov != null ? cov.optString("large") : "";
                t.background = o.optString("bannerImage");
                t.overview = o.optString("description", "").replaceAll("<[^>]+>", " ").trim();
                t.genres = "Hentai · +18";
                int eps = Math.max(1, Math.min(24, o.optInt("episodes", 2)));
                for (int e = 1; e <= eps; e++) {
                    Episode ep = new Episode();
                    ep.season = 1;
                    ep.number = e;
                    ep.title = "Episodio " + e;
                    t.episodes.add(ep);
                }
                if (Profiles.isTitleAllowedForCurrent(t)) out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static boolean isNew(Title t, long today) {
        if (t == null || t.released == null || t.released.length() < 10) return false;
        try {
            long d = java.time.LocalDate.parse(t.released.substring(0, 10)).toEpochDay();
            return d <= today && today - d <= 200;
        } catch (Exception ignored) {
            return false;
        }
    }

    static int startYear(String releaseInfo) {
        if (releaseInfo == null || releaseInfo.isEmpty()) return 0;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(19|20)\\d{2}").matcher(releaseInfo);
        if (m.find()) {
            try { return Integer.parseInt(m.group()); } catch (NumberFormatException ignored) { }
        }
        return 0;
    }

    static java.util.Set<String> animeIds(String query) {
        java.util.Set<String> ids = new java.util.HashSet<>();
        if (query == null || query.trim().length() < 2) return ids;
        String text = get(KITSU + "/catalog/anime/kitsu-anime-list/search=" + android.net.Uri.encode(query.trim()) + ".json", false);
        if (text == null) return ids;
        try {
            JSONArray metas = new JSONObject(text).optJSONArray("metas");
            for (int i = 0; metas != null && i < metas.length(); i++) {
                String imdb = metas.getJSONObject(i).optString("imdb_id");
                if (imdb.startsWith("tt")) ids.add(imdb);
            }
        } catch (JSONException ignored) { }
        return ids;
    }

    static List<Title> searchKitsuTitles(String query) {
        List<Title> out = new ArrayList<>();
        if (query == null || query.trim().length() < 2) return out;
        String text = get(KITSU + "/catalog/anime/kitsu-anime-list/search=" + android.net.Uri.encode(query.trim()) + ".json", false);
        if (text == null) return out;
        try {
            JSONArray metas = new JSONObject(text).optJSONArray("metas");
            for (int i = 0; metas != null && i < Math.min(20, metas.length()); i++) {
                JSONObject o = metas.getJSONObject(i);
                String imdb = o.optString("imdb_id");
                String kitsuId = o.optString("id");
                String useId = imdb.startsWith("tt") ? imdb : kitsuId;
                if (useId.isEmpty()) continue;
                Title t = parse(o, "movie".equals(o.optString("type")) ? "movie" : "series");
                t.id = useId;
                t.anime = true;
                out.add(t);
            }
        } catch (JSONException ignored) { }
        return out;
    }

    // ---- local titles: TMDB's lists by original language, through the public Stremio TMDB addon (no key) ----

    static final String TMDB = "https://tmdb.elfhosted.com";
    /** A genre chip that is a language list: LANG + the addon's language name ("lang:Hindi"). */
    static final String LANG = "lang:";
    // ponytail: language stands in for country (Spain also gets Mexican films); a per-country list needs a TMDB key
    static final String[] LOCAL = {"IN=Hindi,Tamil,Telugu,Malayalam,Kannada,Bengali,Marathi,Punjabi", "PK=Urdu,Punjabi", "BD=Bengali", "LK=Sinhalese,Tamil",
        "NP=Nepali,Hindi", "JP=Japanese", "KR=Korean", "CN=Mandarin", "TW=Mandarin", "HK=Mandarin", "SG=Mandarin,Malay,Tamil", "TH=Thai", "VN=Vietnamese",
        "ID=Indonesian", "MY=Malay,Mandarin,Tamil", "PH=Tagalog", "TR=Turkish", "IR=Persian", "IL=Hebrew", "SA=Arabic", "AE=Arabic", "EG=Arabic", "MA=Arabic,French",
        "DZ=Arabic,French", "TN=Arabic,French", "IQ=Arabic,Kurdish", "JO=Arabic", "KW=Arabic", "QA=Arabic", "LB=Arabic", "SY=Arabic", "RU=Russian", "UA=Ukrainian",
        "BY=Belarusian,Russian", "KZ=Kazakh,Russian", "UZ=Uzbek", "GE=Georgian", "AM=Armenian", "PL=Polish", "CZ=Czech", "SK=Slovak", "HU=Hungarian", "RO=Romanian",
        "BG=Bulgarian", "GR=Greek", "RS=Serbian", "HR=Croatian", "SI=Slovenian", "AL=Albanian", "DE=German", "AT=German", "CH=German,French,Italian", "FR=French",
        "BE=French,Dutch", "NL=Dutch", "IT=Italian", "ES=Spanish,Catalan", "MX=Spanish", "AR=Spanish", "CO=Spanish", "CL=Spanish", "PE=Spanish", "VE=Spanish",
        "PT=Portuguese", "BR=Portuguese", "SE=Swedish", "NO=Norwegian", "DK=Danish", "FI=Finnish", "EE=Estonian", "LV=Latvian", "LT=Lithuanian", "ZA=Afrikaans,Zulu",
        "KE=Swahili", "TZ=Swahili", "SO=Somali",
        // English-speaking countries: their row is English-language titles (the lists are by language, so they share one)
        "GB=English", "US=English", "CA=English,French", "AU=English", "NZ=English", "IE=English,Irish"};

    /** The languages a country's own films and series are made in ("IN" -> Hindi, Tamil...); none for a country that is not in the table. */
    static String[] languages(String country) {
        for (String row : LOCAL) if (row.startsWith(country + "=") && !country.isEmpty()) return row.substring(3).split(",");
        return new String[0];
    }

    /** Top world languages included in the All-Countries international catalog mix and tabs. */
    static final String[] WORLD_LANGUAGES = {
        "Spanish", "English", "Korean", "Japanese", "Hindi", "French",
        "Portuguese", "Turkish", "Arabic", "Italian", "German", "Mandarin"
    };

    /** One page of a language's most popular titles. `rest` = "Hindi" or "Hindi&skip=20". Null when it can't be reached. */
    static List<Title> language(String type, String rest, boolean diskOnly) {
        return language(type, rest, diskOnly, false);
    }

    static List<Title> language(String type, String rest, boolean diskOnly, boolean allowStaleDisk) {
        try {
            String[] parts = rest.split("&", 2);
            String path = TMDB + "/catalog/" + type + "/tmdb.language/genre=" + java.net.URLEncoder.encode(parts[0], "UTF-8").replace("+", "%20")
                + (parts.length > 1 ? "&" + parts[1] : "") + ".json";
            String text = diskOnly ? (allowStaleDisk ? diskAny(path) : disk(path)) : get(path, true);
            if (text == null) return null;
            List<Title> out = parseTmdb(text, type);
            if (out.isEmpty() && !diskOnly) file(path).delete();   // an error page: don't keep it for six hours
            return out;
        } catch (java.io.UnsupportedEncodingException e) {
            return null;
        }
    }

    /** A country's row: the top titles of each of its languages (five at most), taken in turns. Null when none could be read. */
    static List<Title> local(String type, String country, boolean diskOnly) {
        return local(type, country, diskOnly, false);
    }

    static List<Title> local(String type, String country, boolean diskOnly, boolean allowStaleDisk) {
        String[] langs = languages(country);
        List<List<Title>> lists = java.util.Arrays.stream(langs).limit(5).parallel()
            .map(l -> language(type, l, diskOnly, allowStaleDisk)).collect(java.util.stream.Collectors.toList());
        java.util.Map<String, Title> out = new java.util.LinkedHashMap<>();
        boolean any = false;
        for (List<Title> l : lists) {
            if (l == null && diskOnly && !allowStaleDisk) return null;
            any |= l != null;
        }
        for (int i = 0; i < 20 && out.size() < 30; i++) for (List<Title> l : lists) if (l != null && i < l.size()) out.putIfAbsent(l.get(i).id, l.get(i));
        return any ? new ArrayList<>(out.values()) : null;
    }

    /** Worldwide international showcase mixing top titles from multiple countries & languages in turns. */
    static List<Title> international(String type, boolean diskOnly, boolean allowStaleDisk) {
        String cacheKey = "intl_mix:" + type;
        String[] mixLangs = {"Spanish", "Korean", "Japanese", "Hindi", "French", "Portuguese", "Turkish", "English"};
        List<List<Title>> lists = java.util.Arrays.stream(mixLangs).parallel()
            .map(l -> language(type, l, diskOnly, allowStaleDisk)).collect(java.util.stream.Collectors.toList());
        java.util.Map<String, Title> out = new java.util.LinkedHashMap<>();
        boolean any = false;
        for (List<Title> l : lists) {
            if (l == null && diskOnly && !allowStaleDisk) return null;
            any |= l != null && !l.isEmpty();
        }
        for (int i = 0; i < 12 && out.size() < 40; i++) {
            for (List<Title> l : lists) {
                if (l != null && i < l.size()) out.putIfAbsent(l.get(i).id, l.get(i));
            }
        }
        if (any && !out.isEmpty()) {
            List<Title> res = new ArrayList<>(out.values());
            if (!diskOnly) OfflineCache.saveTitleList(cacheKey, res);
            return res;
        }
        if (diskOnly || !any) {
            List<Title> offline = OfflineCache.loadTitleList(cacheKey);
            if (!offline.isEmpty()) return offline;
        }
        return any ? new ArrayList<>(out.values()) : null;
    }

    /** The TMDB addon's titles under their IMDb ids (from each one's IMDb link), so title pages, subtitles and site links work as for Cinemeta's. */
    static List<Title> parseTmdb(String json, String type) {
        List<Title> out = new ArrayList<>();
        try {
            JSONArray metas = new JSONObject(json).getJSONArray("metas");
            for (int i = 0; i < metas.length(); i++) {
                JSONObject o = metas.getJSONObject(i);
                JSONArray links = o.optJSONArray("links");
                String imdb = "";
                for (int k = 0; links != null && k < links.length() && imdb.isEmpty(); k++) {
                    java.util.regex.Matcher m = java.util.regex.Pattern.compile("imdb\\.com/title/(tt\\d+)").matcher(links.getJSONObject(k).optString("url"));
                    if (m.find()) imdb = m.group(1);
                }
                if (imdb.isEmpty() || o.optString("name").isEmpty()) continue;
                Title t = parse(o, type);
                t.tmdb = o.optString("id").replaceFirst("^tmdb:", "");
                t.id = imdb;
                if (App.tv && !App.slowNet()) t.poster = t.poster.replace("/t/p/w342/", "/t/p/w500/");
                out.add(t);
            }
        } catch (JSONException ignored) { }
        return out;
    }

    /** A wide picture for a title: its own, else Cinemeta's by IMDb id ("" when there is no id to ask by). */
    static String backdrop(Title t) {
        String imdb = t.imdbId();
        return !t.background.isEmpty() ? t.background : imdb.startsWith("tt") ? "https://images.metahub.space/background/medium/" + imdb + "/img" : "";
    }

    /** The list if a fresh copy is already on disk (no network), else null: lets a row draw without waiting. */
    static List<Title> cached(String type, String extra) {
        String key = type + "|" + extra;
        Object[] hit = memo.get(key);
        if (hit != null && System.currentTimeMillis() - (Long) hit[0] < 10 * 60000) { @SuppressWarnings("unchecked") List<Title> l = (List<Title>) hit[1]; return l; }
        List<Title> list = fromDisk(type, extra, false);
        if (list != null && !list.isEmpty()) memo.put(key, new Object[]{System.currentTimeMillis(), list});
        return list;
    }

    /** Returns any cached list (even stale) for instant 0ms UI rendering while refreshing in background. */
    static List<Title> cachedStale(String type, String extra) {
        List<Title> freshHit = cached(type, extra);
        if (freshHit != null && !freshHit.isEmpty()) return freshHit;
        return fromDisk(type, extra, true);
    }

    /** Everything cached counts as old from now: the next read asks the network (and still falls back to the old copy offline). */
    static void expire() {
        memo.clear();
        File[] all = new File(App.app.getFilesDir(), "catalog").listFiles();
        if (all != null) for (File f : all) f.setLastModified(1000);
    }

    // Lists already read and parsed, for ten minutes: a tab switch does not read and parse its files again
    static final java.util.Map<String, Object[]> memo = new java.util.concurrent.ConcurrentHashMap<>();

    static List<Title> fromDisk(String type, String extra, boolean allowStale) {
        if (extra.startsWith("local=")) return local(type, extra.substring(6), true, allowStale);
        if (extra.equals("genre=" + GENRE_INTL)) return international(type, true, allowStale);
        if (extra.equals("genre=" + GENRE_ARCHIVE)) return ApiDeposuProviders.featuredArchiveClassics(true, allowStale);
        if (extra.startsWith("genre=" + LANG)) return language(type, extra.substring(6 + LANG.length()), true, allowStale);
        if (extra.equals(NEW_ANIME)) return newAnime(true, allowStale);
        if (extra.equals(TRENDING_ANIME)) return kitsu("kitsu-anime-trending", new int[]{0}, 0, true, allowStale);
        if (extra.startsWith("genre=" + GENRE_HENTAI)) return hentaiAnime(extra, true, allowStale);
        if (extra.startsWith("genre=" + POPULAR_ANIME)) return popularAnime(extra, true, allowStale);
        if (extra.startsWith("genre=" + NEW)) return extra.contains("skip=") ? new ArrayList<>() : fresh(type, true, allowStale);
        String p = path(type, extra);
        File f = file(p);
        if (!f.exists() || (!allowStale && System.currentTimeMillis() - f.lastModified() > TTL)) return null;
        try {
            String raw = Sites.readAll(new java.io.FileInputStream(f));
            return parseList(raw, type);
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * An anime's ids on AniList, MyAnimeList, Kitsu and AniDB for one season, with the episode numbered the way those sites count it:
     * they have one entry per season, or one entry for the whole run (One Piece), counted from its first episode.
     * From arm.haglund.dev (by IMDb id); empty when unknown. Call off the main thread.
     */
    /** Whether an IMDb title is an anime (the anime databases know it): for an animated title that came from Cinemeta. Off the main thread. */
    static boolean isAnime(String imdb) {
        String text = imdb != null && imdb.startsWith("tt") ? get("https://arm.haglund.dev/api/v2/imdb?id=" + imdb, true) : null;
        return text != null && text.trim().startsWith("[{");
    }

    static java.util.Map<String, String> animeEntry(Title t, int season, int episode) {
        java.util.Map<String, String> out = new java.util.HashMap<>();
        String text = t.id.startsWith("tt") ? get("https://arm.haglund.dev/api/v2/imdb?id=" + t.id, true) : null;
        if (text == null) return out;
        try {
            JSONArray all = new JSONArray(text);
            List<JSONObject> tv = new ArrayList<>();
            for (int i = 0; i < all.length(); i++) if (!"OVA".equals(all.getJSONObject(i).optString("media")) && !"SPECIAL".equals(all.getJSONObject(i).optString("media"))) tv.add(all.getJSONObject(i));
            JSONObject pick = null;
            // ponytail: a season aired in two parts (Attack on Titan S3) gets the first part's id; placing part 2 needs AniList's episode counts
            for (JSONObject o : tv) if (o.optInt("thetvdb-season", -1) == season) { pick = o; break; }
            boolean whole = pick == null && tv.size() == 1;
            if (whole) pick = tv.get(0);
            if (pick == null) return out;
            String[][] keys = {{"anilist", "anilist"}, {"myanimelist", "mal"}, {"kitsu", "kitsu"}, {"anidb", "anidb"}};
            for (String[] k : keys) if (!pick.isNull(k[0]) && pick.has(k[0])) out.put(k[1], String.valueOf(pick.get(k[0])));
            int n = 0;
            if (whole) for (Episode e : t.episodes) if (e.season < season || (e.season == season && e.number <= episode)) n++;
            out.put("episode", String.valueOf(n > 0 ? n : episode));
        } catch (JSONException ignored) { }
        return out;
    }

    /** Fills in the overview, runtime, backdrop and episodes of a title from its detail page (or its origin Stremio addon / MyDramaList). */
    static void fill(Title t) {
        if (t.id != null && t.id.startsWith("mdl:") && Doramas.fillMyDramaListMeta(t)) {
            localizeTitleMetadata(t);
            OfflineCache.saveTitleMeta(t);
            return;
        }
        if (t.id != null && t.id.startsWith("ia:") && ApiDeposuProviders.fillArchiveMeta(t)) {
            localizeTitleMetadata(t);
            OfflineCache.saveTitleMeta(t);
            return;
        }
        String text = t.addonUrl.isEmpty() ? get("/meta/" + t.type + "/" + t.id + ".json", true) : null;
        if (text == null) {
            Title stremioMeta = StremioAddons.fetchMeta(t.type, t.id, t.addonUrl);
            if (stremioMeta != null) {
                applyMetaFields(t, stremioMeta);
                localizeTitleMetadata(t);
                OfflineCache.saveTitleMeta(t);
                return;
            }
            if (!t.addonUrl.isEmpty()) text = get("/meta/" + t.type + "/" + t.id + ".json", true);
        }
        if (text != null) {
            try {
                Title full = parse(new JSONObject(text).getJSONObject("meta"), t.type);
                applyMetaFields(t, full);
                if (!t.anime && t.genres.contains("Animation") && isAnime(t.id)) t.anime = true;   // also a title known only by its page's name (Continue watching)
                localizeTitleMetadata(t);
                OfflineCache.saveTitleMeta(t);
                return;
            } catch (JSONException ignored) { }
        }
        // Complete offline fallback: restore full meta & episodes from OfflineCache if network/Cinemeta failed
        Title cached = OfflineCache.loadTitleMeta(t.type, t.id);
        if (cached != null) {
            applyMetaFields(t, cached);
            localizeTitleMetadata(t);
        }
    }

    static String userTargetLang() {
        try {
            if (App.app != null) {
                String pref = NhostVipManager.preferredLanguage(App.app);
                if (pref != null && !pref.trim().isEmpty()) {
                    return pref.trim().toLowerCase(java.util.Locale.ROOT).split("[-_]")[0];
                }
            }
        } catch (Throwable ignored) { }
        String dev = java.util.Locale.getDefault().getLanguage();
        return (dev == null || dev.trim().isEmpty()) ? "es" : dev.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, String> LOCALIZED_OVERVIEW_CACHE =
        new java.util.concurrent.ConcurrentHashMap<>();

    private static String translateSafe(String raw, String targetLang) {
        if (raw == null) return "";
        String clean = raw.trim();
        if (clean.isEmpty() || "null".equalsIgnoreCase(clean)) return "";
        String key = targetLang + "|" + clean.hashCode() + "|" + clean.length();
        String cached = LOCALIZED_OVERVIEW_CACHE.get(key);
        if (cached != null) return cached;
        try {
            String tr = TextTranslator.translate(clean, "auto", targetLang);
            if (tr != null && !tr.trim().isEmpty()) {
                String out = tr.trim();
                LOCALIZED_OVERVIEW_CACHE.put(key, out);
                return out;
            }
        } catch (Throwable ignored) { }
        return clean;
    }

    static void localizeTitleMetadata(Title t) {
        if (t == null) return;
        String target = userTargetLang();
        if (target.isEmpty()) return;
        if (t.overview != null && !t.overview.trim().isEmpty()) {
            t.overview = translateSafe(t.overview, target);
        }
        if (t.genres != null && !t.genres.trim().isEmpty()) {
            t.genres = translateSafe(t.genres, target);
        }
        if (t.status != null && !t.status.trim().isEmpty()) {
            t.status = translateSafe(t.status, target);
        }
        int limit = Math.min(t.episodes.size(), 24);
        for (int i = 0; i < limit; i++) {
            Episode e = t.episodes.get(i);
            if (e.overview != null && !e.overview.trim().isEmpty()) {
                e.overview = translateSafe(e.overview, target);
            }
        }
    }

    static void localizeHeroOverviewAsync(Title t, Runnable onUiUpdated) {
        if (t == null || t.overview == null || t.overview.trim().isEmpty()) return;
        String target = userTargetLang();
        if (target.isEmpty()) return;
        String orig = t.overview.trim();
        String key = target + "|" + orig.hashCode() + "|" + orig.length();
        String hit = LOCALIZED_OVERVIEW_CACHE.get(key);
        if (hit != null) {
            if (!hit.equals(t.overview)) {
                t.overview = hit;
                if (onUiUpdated != null) onUiUpdated.run();
            }
            return;
        }
        App.io.execute(() -> {
            String tr = translateSafe(orig, target);
            if (!tr.equals(orig)) {
                t.overview = tr;
                if (onUiUpdated != null) App.main.post(onUiUpdated);
            }
        });
    }

    private static void applyMetaFields(Title t, Title src) {
        if (!src.overview.isEmpty()) t.overview = src.overview;
        if (!src.runtime.isEmpty()) t.runtime = src.runtime;
        if (!src.background.isEmpty()) t.background = src.background;
        if (!src.genres.isEmpty()) t.genres = src.genres;
        if (!src.cast.isEmpty()) t.cast = src.cast;
        if (!src.director.isEmpty()) t.director = src.director;
        if (!src.writer.isEmpty()) t.writer = src.writer;
        if (!src.country.isEmpty()) t.country = src.country;
        if (!src.awards.isEmpty()) t.awards = src.awards;
        if (!src.status.isEmpty()) t.status = src.status;
        if (!src.trailer.isEmpty()) t.trailer = src.trailer;
        if (!src.tmdb.isEmpty()) t.tmdb = src.tmdb;
        if (!src.year.isEmpty()) t.year = src.year;
        if (!src.rating.isEmpty()) t.rating = src.rating;
        if ((t.poster.isEmpty() || "null".equals(t.poster)) && !src.poster.isEmpty()) t.poster = src.poster;
        if (!src.altImdb.isEmpty()) t.altImdb = src.altImdb;
        if (!src.mdlSlug.isEmpty()) t.mdlSlug = src.mdlSlug;
        if (src.anime) t.anime = true;
        if (src.dorama) t.dorama = true;
        if (src.adult) t.adult = true;
        if (!src.episodes.isEmpty()) {
            t.episodes.clear();
            t.episodes.addAll(src.episodes);
        }
    }

    /** The first `max` names of a list, comma separated ("" when there is none). */
    static String joined(JSONArray a, int max) {
        List<String> out = new ArrayList<>();
        for (int i = 0; a != null && i < a.length() && out.size() < max; i++) if (!a.optString(i).isEmpty()) out.add(a.optString(i));
        return String.join(", ", out);
    }

    static List<Title> parseList(String json, String type) {
        List<Title> out = new ArrayList<>();
        try {
            JSONArray metas = new JSONObject(json).getJSONArray("metas");
            for (int i = 0; i < metas.length(); i++) {
                Title t = parse(metas.getJSONObject(i), type);
                if (!t.id.isEmpty() && !t.name.isEmpty() && Profiles.isTitleAllowedForCurrent(t)) out.add(t);
            }
        } catch (JSONException ignored) { }
        return out;
    }

    static Title parse(JSONObject o, String type) throws JSONException {
        Title t = new Title();
        t.type = type;
        t.id = o.optString("id");
        t.adult = o.optBoolean("adult", false);
        t.tmdb = o.optInt("moviedb_id") > 0 ? String.valueOf(o.optInt("moviedb_id")) : "";
        t.name = o.optString("name");
        t.year = o.optString("releaseInfo", o.optString("year"));
        t.released = o.optString("released");
        t.rating = o.optString("imdbRating");
        // Keep medium/small thumbnails for fast low-bandwidth loading
        String rawPoster = o.optString("poster");
        t.poster = (!App.tv || App.slowNet()) ? rawPoster : rawPoster.replace("/poster/small/", "/poster/medium/");
        t.background = o.optString("background");
        t.overview = o.optString("description");
        t.runtime = o.optString("runtime");
        JSONArray g = o.optJSONArray("genres");
        if (g == null) g = o.optJSONArray("genre");
        java.util.Set<String> names = new java.util.LinkedHashSet<>();   // TMDB can name one twice
        for (int i = 0; g != null && i < g.length(); i++) names.add(g.getString(i));
        t.genres = String.join(" · ", names);
        t.cast = joined(o.optJSONArray("cast"), 6);
        t.director = joined(o.optJSONArray("director"), 3);
        t.writer = joined(o.optJSONArray("writer"), 3);
        t.country = o.optString("country");
        t.awards = o.optString("awards");
        t.status = o.optString("status");
        JSONArray trailers = o.optJSONArray("trailers");
        if (trailers != null && trailers.length() > 0) t.trailer = trailers.getJSONObject(0).optString("source");
        JSONArray videos = o.optJSONArray("videos");
        for (int i = 0; videos != null && i < videos.length(); i++) {
            JSONObject v = videos.getJSONObject(i);
            Episode e = new Episode();
            e.season = v.optInt("season");
            e.number = v.optInt("episode", v.optInt("number"));
            // Season 0 is "Specials" and entries without a number are placeholders
            if (e.season < 1 || e.number < 1) continue;
            e.title = v.optString("name", v.optString("title"));
            e.overview = v.optString("overview", v.optString("description"));
            e.thumb = v.optString("thumbnail");
            t.episodes.add(e);
        }
        return t;
    }

    /** Instantaneous offline detail population from stale/fresh disk cache or OfflineCache before network refresh. */
    static boolean fillCached(Title t) {
        if (t == null || t.id == null || t.id.isEmpty()) return false;
        if (t.addonUrl.isEmpty()) {
            String text = diskAny("/meta/" + t.type + "/" + t.id + ".json");
            if (text != null) {
                try {
                    Title full = parse(new JSONObject(text).getJSONObject("meta"), t.type);
                    applyMetaFields(t, full);
                    return true;
                } catch (JSONException ignored) { }
            }
        }
        Title cached = OfflineCache.loadTitleMeta(t.type, t.id);
        if (cached != null) {
            applyMetaFields(t, cached);
            return true;
        }
        return false;
    }

    static int seasons(Title t) {
        int n = 0;
        for (Episode e : t.episodes) n = Math.max(n, e.season);
        return n;
    }

    // ---- disk cache: a stale copy is used when the network fails, so the home screen still has posters offline ----

    static File file(String path) {
        try {
            byte[] sha = MessageDigest.getInstance("SHA-1").digest(path.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (byte x : sha) name.append(String.format("%02x", x));
            File dir = new File(App.app.getFilesDir(), "catalog");
            dir.mkdirs();
            return new File(dir, name.toString());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String disk(String path) {
        File f = file(path);
        if (!f.exists() || System.currentTimeMillis() - f.lastModified() > TTL) return null;
        try {
            return Sites.readAll(new java.io.FileInputStream(f));
        } catch (IOException e) {
            return null;
        }
    }

    static String diskAny(String path) {
        File f = file(path);
        if (!f.exists()) return null;
        try {
            return Sites.readAll(new java.io.FileInputStream(f));
        } catch (IOException e) {
            return null;
        }
    }

    static String get(String path, boolean keep) {
        File f = file(path);
        try {
            if (f.exists() && System.currentTimeMillis() - f.lastModified() < TTL) return Sites.readAll(new java.io.FileInputStream(f));
            String text = Sites.readAll(Warp.openPublic(path.startsWith("http") ? path : BASE + path, 7000, 14000));
            if (keep && text != null && !text.isEmpty()) try (FileOutputStream out = new FileOutputStream(f)) { out.write(text.getBytes(StandardCharsets.UTF_8)); }
            return text;
        } catch (IOException e) {
            try {
                return f.exists() ? Sites.readAll(new java.io.FileInputStream(f)) : null;
            } catch (IOException again) {
                return null;
            }
        }
    }

    // ---- My list ----

    static List<Title> mine() {
        List<Title> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(App.prefs.getString(Profiles.key("mylist"), "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Title t = new Title();
                t.id = o.getString("id");
                t.type = o.optString("type", "movie");
                t.name = o.optString("name");
                t.year = o.optString("year");
                t.poster = o.optString("poster");
                t.rating = o.optString("rating");
                t.tmdb = o.optString("tmdb");
                t.altImdb = o.optString("altImdb");
                t.mdlSlug = o.optString("mdlSlug");
                t.anime = o.optBoolean("anime", false);
                t.dorama = o.optBoolean("dorama", false);
                out.add(t);
            }
        } catch (JSONException ignored) { }
        return out;
    }

    static boolean isMine(String id) {
        if (id == null || id.isEmpty()) return false;
        for (Title t : mine()) if (t.id.equals(id)) return true;
        return false;
    }

    /** Adds (newest first) or removes; true if the title is now in the list. */
    static boolean toggleMine(Title t) {
        if (t == null || t.id == null || t.id.isEmpty()) return false;
        try {
            JSONArray old = new JSONArray(App.prefs.getString(Profiles.key("mylist"), "[]")), now = new JSONArray();
            boolean had = false;
            now.put(new JSONObject()
                .put("id", t.id)
                .put("type", t.type)
                .put("name", t.name)
                .put("year", t.year)
                .put("poster", t.poster)
                .put("rating", t.rating)
                .put("tmdb", t.tmdb)
                .put("altImdb", t.altImdb)
                .put("mdlSlug", t.mdlSlug)
                .put("anime", t.anime)
                .put("dorama", t.dorama));
            for (int i = 0; i < old.length(); i++) {
                if (old.getJSONObject(i).getString("id").equals(t.id)) had = true;
                else now.put(old.get(i));
            }
            if (had) {
                now = new JSONArray();
                for (int i = 0; i < old.length(); i++) if (!old.getJSONObject(i).getString("id").equals(t.id)) now.put(old.get(i));
            }
            App.prefs.edit().putString(Profiles.key("mylist"), now.toString()).apply();
            if (!had) Profiles.awardXp(10, false);
            return !had;
        } catch (JSONException e) {
            return false;
        }
    }
}
