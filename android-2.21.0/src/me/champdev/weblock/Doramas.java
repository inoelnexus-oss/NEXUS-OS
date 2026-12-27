package me.champdev.weblock;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Hub completo de Doramas y Dramas Asiáticos:
 * - Filtrado estricto 100% live-action asiático (sin series occidentales ni anime mezclado)
 * - Catálogos por categoría (K-Dramas, C-Dramas, J-Dramas, T-Dramas, TW/HK/PH y Películas Asiáticas)
 * - Búsqueda en vivo en MyDramaList (API Kuryana sin clave) + catálogos/addons multiplataforma
 * - Integración nativa con Addons de Stremio, Kodi, CloudStream, Nuvio y Aniyomi para Doramas
 * - 12 proveedores web gratuitos de Doramas con búsqueda y sniffer automático de video
 * - Caché offline persistente vía OfflineCache optimizado para redes de 50-100 KB/s
 */
final class Doramas {

    static final String MDL_API = "https://kuryana.tbdh.app";
    private static final String TMDB_BEAMUP = "https://94c8cb9f702d-tmdb-addon.baby-beamup.club";
    private static final String PREF_CUSTOM_SITES = "dorama_custom_sites";

    static final String SORT_POPULAR = "popular";
    static final String SORT_MOST_VIEWED = "views";
    static final String SORT_TOP_RATED = "rating";

    static List<Catalog.Title> sortTitles(List<Catalog.Title> input, String sortMode) {
        List<Catalog.Title> out = new ArrayList<>();
        if (input == null) return out;
        out.addAll(input);
        final String mode = sortMode == null ? SORT_POPULAR : sortMode;
        if (SORT_POPULAR.equals(mode)) {
            // Mantener prioridad de popularidad del catálogo + impulsar valorados/recientes
            final java.util.Map<Catalog.Title, Integer> originalIdx = new java.util.IdentityHashMap<>();
            for (int i = 0; i < out.size(); i++) originalIdx.put(out.get(i), i);
            out.sort((a, b) -> {
                double sa = popularityScore(a, originalIdx.getOrDefault(a, 50), out.size());
                double sb = popularityScore(b, originalIdx.getOrDefault(b, 50), out.size());
                return Double.compare(sb, sa);
            });
            return out;
        }
        if (SORT_MOST_VIEWED.equals(mode)) {
            final java.util.Map<Catalog.Title, Integer> originalIdx = new java.util.IdentityHashMap<>();
            for (int i = 0; i < out.size(); i++) originalIdx.put(out.get(i), i);
            out.sort((a, b) -> {
                double sa = viewsScore(a, originalIdx.getOrDefault(a, 50), out.size());
                double sb = viewsScore(b, originalIdx.getOrDefault(b, 50), out.size());
                return Double.compare(sb, sa);
            });
            return out;
        }
        // SORT_TOP_RATED
        out.sort((a, b) -> {
            int rCmp = Double.compare(parseRating(b), parseRating(a));
            if (rCmp != 0) return rCmp;
            return Integer.compare(parseYear(b), parseYear(a));
        });
        return out;
    }

    private static double parseRating(Catalog.Title t) {
        if (t == null || t.rating == null || t.rating.trim().isEmpty()) return 0.0;
        try {
            String clean = t.rating.trim().replace(',', '.').replaceAll("[^0-9.]", "");
            return clean.isEmpty() ? 0.0 : Double.parseDouble(clean);
        } catch (Exception ignored) {
            return 0.0;
        }
    }

    private static int parseYear(Catalog.Title t) {
        if (t == null || t.year == null) return 0;
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(19|20)\\d{2}").matcher(t.year);
            return m.find() ? Integer.parseInt(m.group()) : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    private static double popularityScore(Catalog.Title t, int rankIdx, int total) {
        double rankBonus = Math.max(0, total - rankIdx) / Math.max(1.0, total) * 40.0;
        double ratingBonus = parseRating(t) * 4.5;
        int y = parseYear(t);
        double yearBonus = y >= 2023 ? 12.0 : (y >= 2020 ? 8.0 : (y >= 2016 ? 4.0 : 0.0));
        return rankBonus + ratingBonus + yearBonus;
    }

    private static double viewsScore(Catalog.Title t, int rankIdx, int total) {
        // Prioriza títulos más vistos combinando posición del catálogo, calificación alta y popularidad sostenida
        double ratingBonus = parseRating(t) * 7.0;
        double rankBonus = Math.max(0, total - rankIdx) / Math.max(1.0, total) * 35.0;
        int y = parseYear(t);
        double longevityBonus = (y >= 2016 && y <= 2025) ? 6.0 : (y > 2025 ? 4.0 : 2.0);
        double hasPosterBonus = (t != null && t.poster != null && !t.poster.isEmpty()) ? 3.0 : 0.0;
        return ratingBonus + rankBonus + longevityBonus + hasPosterBonus;
    }

    static final class Category {
        final String key;
        final String label;
        final String desc;
        final int accent;

        Category(String key, String label, String desc, int accent) {
            this.key = key;
            this.label = label;
            this.desc = desc;
            this.accent = accent;
        }
    }

    static final List<Category> CATEGORIES = new ArrayList<>();
    static {
        CATEGORIES.add(new Category("all", "🌏 Todos", "Lo mejor de Corea, China, Japón, Tailandia y Asia", 0xFFF472B6));
        CATEGORIES.add(new Category("kdrama", "🇰🇷 K-Dramas", "Dramas de Corea del Sur (Romance, Thriller, Histórico)", 0xFF38BDF8));
        CATEGORIES.add(new Category("cdrama", "🇨🇳 C-Dramas", "Dramas Chinos, Wuxia, Xianxia y Romance Moderno", 0xFFF59E0B));
        CATEGORIES.add(new Category("jdrama", "🇯🇵 J-Dramas", "Doramas Japoneses Live-Action, Misterio y Slice of Life", 0xFFFB7185));
        CATEGORIES.add(new Category("tdrama", "🇹🇭 T-Dramas", "Dramas Tailandeses, Lakorn y BL", 0xFF34D399));
        CATEGORIES.add(new Category("tw_other", "🇹🇼🇭🇰🇵🇭 TW · HK · PH", "Dramas Taiwaneses, Cantoneses (HK) y Filipinos", 0xFFA78BFA));
        CATEGORIES.add(new Category("kmovies", "🎬 Películas", "Cine Asiático, Romance y Acción", 0xFFFBBF24));
    }

    static final class WebProvider {
        final String name;
        final String homeUrl;
        final String searchTemplate; // uses {q}, empty if root + autosearch.js
        final String subtitle;

        WebProvider(String name, String homeUrl, String searchTemplate, String subtitle) {
            this.name = name;
            this.homeUrl = homeUrl;
            this.searchTemplate = searchTemplate;
            this.subtitle = subtitle;
        }

        Sites.Site toSite() {
            Sites.Site s = new Sites.Site();
            s.name = name;
            s.url = homeUrl;
            s.tags = subtitle;
            s.group = "Doramas";
            s.pick = true;
            return s;
        }
    }

    /** Proveedores web para Doramas (incluye las 9 webs solicitadas + espejos HD activos). */
    static final List<WebProvider> PROVIDERS = new ArrayList<>();
    static {
        PROVIDERS.add(new WebProvider("DoramasLatinoX", "https://doramaslatinox.com/", "https://doramaslatinox.com/?s={q}", "Audio Latino · Sub Español HD"));
        PROVIDERS.add(new WebProvider("DoramasPrincess", "https://www.doramasprincess.com/", "https://www.doramasprincess.com/?s={q}", "K · C · J · T-Dramas Sub ES"));
        PROVIDERS.add(new WebProvider("DoramasMP4", "https://doramasmp4.cyou/", "https://doramasmp4.cyou/?s={q}", "Estrenos MP4 · Sub Español"));
        PROVIDERS.add(new WebProvider("DoramasFlix TV", "https://doramasflix-tv.com/", "https://doramasflix-tv.com/?s={q}", "Sub Español · Latino Full HD"));
        PROVIDERS.add(new WebProvider("TuDorama", "https://tudorama.com/", "https://tudorama.com/?s={q}", "K-Dramas y C-Dramas Completos"));
        PROVIDERS.add(new WebProvider("MundoDramaPlus", "https://www.mundodramaplus.com/", "https://www.mundodramaplus.com/?s={q}", "Dramas Asiáticos · HD"));
        PROVIDERS.add(new WebProvider("iQIYI K-Drama ES", "https://www.iq.com/kdrama?lang=es_mx", "https://www.iq.com/search?query={q}", "Oficial · C-Dramas y K-Dramas"));
        PROVIDERS.add(new WebProvider("Rakuten Viki", "https://www.viki.com/", "https://www.viki.com/search?q={q}", "Oficial · Sub Multi"));
        PROVIDERS.add(new WebProvider("KOCOWA+", "https://www.kocowa.com/es_es/catalog/30", "https://www.kocowa.com/search?q={q}", "Oficial · K-Dramas KBS/MBC/SBS"));
        PROVIDERS.add(new WebProvider("DoramasYT", "https://doramasyt.com/", "https://doramasyt.com/buscar?q={q}", "K · C · J-Dramas · Sub Español"));
        PROVIDERS.add(new WebProvider("Dramacool", "https://dramacool9.co.za/", "https://dramacool9.co.za/search.html?keyword={q}", "K · C · J · T-Dramas"));
        PROVIDERS.add(new WebProvider("WeTV", "https://wetv.vip/", "https://wetv.vip/en/search?q={q}", "Oficial · C · T · K-Dramas"));
    }

    /** Addons integrados de Stremio, Kodi, CloudStream, Nuvio y Aniyomi especializados en Doramas. */
    static final class DoramaAddon {
        final String id;
        final String platform;
        final String name;
        final String description;
        final String url;
        final String kind; // "stremio", "repo"

        DoramaAddon(String id, String platform, String name, String description, String url, String kind) {
            this.id = id;
            this.platform = platform;
            this.name = name;
            this.description = description;
            this.url = url;
            this.kind = kind;
        }
    }

    static final List<DoramaAddon> DRAMA_ADDONS = Arrays.asList(
        new DoramaAddon("kodi_dramacool", AddonRepos.PLAT_KODI, "Kodi · Dramacool (Lime Repo)",
            "Catálogo y streams HD de K-Dramas, C-Dramas y J-Dramas desde Lime Repo",
            "https://groggyegg.github.io/", "repo"),
        new DoramaAddon("kodi_icdrama", AddonRepos.PLAT_KODI, "Kodi · IcDrama (Aznhusband)",
            "Addon clásico de Kodi para dramas coreanos, chinos, hongkoneses y japoneses",
            "https://aznhusband.github.io/repo/", "repo"),
        new DoramaAddon("cs_kisskh_phisher", AddonRepos.PLAT_CLOUDSTREAM, "CloudStream · KissKH & Asia (Phisher)",
            "Scrapers KissKH, Dramacool y AsianLoad dentro de Phisher CloudStream Repo",
            "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json", "repo"),
        new DoramaAddon("cs_nube_doramas", AddonRepos.PLAT_CLOUDSTREAM, "CloudStream · DoramasFlix (NubePlugins)",
            "Extensiones en español latino de DoramasFlix, DoramasYT y series asiáticas",
            "https://raw.githubusercontent.com/MrE8065/NubePlugins/refs/heads/builds/repo.json", "repo"),
        new DoramaAddon("cs_cnc_asia", AddonRepos.PLAT_CLOUDSTREAM, "CloudStream · CNCVerse Asian Dramas",
            "Colección de proveedores de C-Dramas, K-Dramas y cine asiático HD",
            "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/refs/heads/builds/CNC.json", "repo"),
        new DoramaAddon("st_tmdb_asia", AddonRepos.PLAT_STREMIO, "Stremio · TMDB Catálogos Asiáticos",
            "Catálogos por idioma coreano, mandarín, japonés y tailandés en español",
            "https://94c8cb9f702d-tmdb-addon.baby-beamup.club/manifest.json", "stremio"),
        new DoramaAddon("st_yukistreams", AddonRepos.PLAT_STREMIO, "Stremio · Yukistreams Doramas",
            "Gateway Stremio para catálogos y enlaces de dramas asiáticos y anime",
            "https://stremio.yukistreams.xyz/manifest.json", "stremio"),
        new DoramaAddon("st_buta_subs", AddonRepos.PLAT_STREMIO, "Stremio · Buta No Subs (Dramas)",
            "Subtítulos especializados para dramas asiáticos y producciones de Asia",
            "https://buta-no-subs-stremio-addon.onrender.com/manifest.json", "stremio"),
        new DoramaAddon("st_subs_pro", AddonRepos.PLAT_STREMIO, "Stremio · OpenSubtitles PRO (ES/Lat)",
            "Subtítulos sincronizados en español latino y castellano para K/C/J-Dramas",
            "https://opensubtitlesv3-pro.dexter21767.com/manifest.json", "stremio"),
        new DoramaAddon("nv_allinone_asia", AddonRepos.PLAT_STREMIO, "Nuvio · All-in-One Scrapers",
            "66 scrapers JS compatibles con Stremio/Nuvio para streams HD y dramas",
            "https://raw.githubusercontent.com/NuvioPlugin/All-in-One-Nuvio/refs/heads/main/manifest.json", "repo")
    );

    private Doramas() { }

    static List<Sites.Site> allProviderSites() {
        List<Sites.Site> out = new ArrayList<>();
        for (WebProvider p : PROVIDERS) out.add(p.toSite());
        for (String url : customSites()) {
            Sites.Site s = new Sites.Site();
            String host = Sites.hostOf(url);
            s.name = host.isEmpty() ? url : host;
            s.url = url;
            s.tags = "Personalizado";
            s.group = "Doramas";
            out.add(s);
        }
        return out;
    }

    static List<String> customSites() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(App.prefs.getString(PREF_CUSTOM_SITES, "[]"));
            for (int i = 0; i < a.length(); i++) {
                String u = a.optString(i).trim();
                if (!u.isEmpty()) out.add(u);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static boolean addCustomSite(String rawUrl) {
        if (rawUrl == null) return false;
        String u = rawUrl.trim();
        if (u.isEmpty()) return false;
        if (!u.startsWith("http://") && !u.startsWith("https://")) u = "https://" + u;
        try {
            JSONArray old = new JSONArray(App.prefs.getString(PREF_CUSTOM_SITES, "[]"));
            for (int i = 0; i < old.length(); i++) if (old.optString(i).equalsIgnoreCase(u)) return true;
            old.put(u);
            App.prefs.edit().putString(PREF_CUSTOM_SITES, old.toString()).apply();
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    static void removeCustomSite(String url) {
        try {
            JSONArray old = new JSONArray(App.prefs.getString(PREF_CUSTOM_SITES, "[]")), now = new JSONArray();
            for (int i = 0; i < old.length(); i++) {
                if (!old.optString(i).equalsIgnoreCase(url)) now.put(old.get(i));
            }
            App.prefs.edit().putString(PREF_CUSTOM_SITES, now.toString()).apply();
        } catch (Exception ignored) { }
    }

    static String searchUrl(String siteUrl, String query) {
        if (siteUrl == null || query == null || query.trim().isEmpty()) return siteUrl;
        String host = Sites.hostOf(siteUrl);
        String enc = Uri.encode(cleanTitleForSearch(query));
        for (WebProvider p : PROVIDERS) {
            if (Sites.hostOf(p.homeUrl).equalsIgnoreCase(host)) {
                if (!p.searchTemplate.isEmpty()) return p.searchTemplate.replace("{q}", enc);
                return p.homeUrl;
            }
        }
        return siteUrl;
    }

    static String cleanTitleForSearch(String title) {
        if (title == null) return "";
        return title.replaceAll("\\s*\\((?:19|20)\\d{2}(?:\\s*-\\s*(?:19|20)\\d{2})?\\)\\s*$", "").trim();
    }

    /**
     * Filtro estricto 100% Doramas y Cine/Series Asiáticos Live-Action.
     * Rechaza Anime/Animación y rechaza series/películas occidentales o no asiáticas.
     */
    static boolean isStrictAsianDorama(Catalog.Title t, String expectedLang) {
        if (t == null || t.name == null || t.name.trim().isEmpty()) return false;
        if (t.anime) return false;
        String g = t.genres == null ? "" : t.genres.toLowerCase(Locale.ROOT);
        if (g.contains("animation") || g.contains("animación") || g.contains("anime") || g.contains("hentai")) {
            return false;
        }
        if (t.id != null && t.id.startsWith("mdl:")) return true;
        if (t.mdlSlug != null && !t.mdlSlug.isEmpty()) return true;

        String c = t.country == null ? "" : t.country.toLowerCase(Locale.ROOT);
        boolean hasAsianCountry = c.contains("korea") || c.contains("corea") || c.contains("china")
            || c.contains("taiwan") || c.contains("taiwán") || c.contains("japan") || c.contains("japón")
            || c.contains("thailand") || c.contains("tailandia") || c.contains("hong kong")
            || c.contains("philippines") || c.contains("filipinas") || c.contains("asia")
            || c.contains("vietnam") || c.contains("indonesia") || c.contains("singapore")
            || c.contains("malaysia") || c.equals("kr") || c.equals("cn") || c.equals("jp")
            || c.equals("th") || c.equals("tw") || c.equals("hk") || c.equals("ph");

        if (!c.isEmpty() && !hasAsianCountry) {
            return false; // Rechaza explícitamente EE. UU., Reino Unido, España, México, etc.
        }
        if (hasAsianCountry) return true;

        if (expectedLang != null && !expectedLang.isEmpty()) {
            String el = expectedLang.toLowerCase(Locale.ROOT);
            if (el.equals("korean") || el.equals("mandarin") || el.equals("japanese")
                || el.equals("thai") || el.equals("cantonese") || el.equals("tagalog")) {
                return true;
            }
        }

        if (g.contains("k-drama") || g.contains("kdrama") || g.contains("c-drama") || g.contains("cdrama")
            || g.contains("j-drama") || g.contains("jdrama") || g.contains("t-drama") || g.contains("dorama")
            || g.contains("korean drama") || g.contains("chinese drama") || g.contains("japanese drama")
            || g.contains("thai drama") || g.contains("asian") || g.contains("wuxia") || g.contains("xianxia")) {
            return true;
        }

        String text = (t.name + " " + (t.altTitles == null ? "" : t.altTitles));
        for (int i = 0; i < text.length(); i++) {
            Character.UnicodeBlock ub = Character.UnicodeBlock.of(text.charAt(i));
            if (ub == Character.UnicodeBlock.HANGUL_SYLLABLES
                || ub == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || ub == Character.UnicodeBlock.HIRAGANA
                || ub == Character.UnicodeBlock.KATAKANA
                || ub == Character.UnicodeBlock.THAI) {
                return true;
            }
        }
        return false;
    }

    // ---- Catalog fetching (TMDB Asian Drama catalogs + MyDramaList live + OfflineCache) ----

    static List<Catalog.Title> cachedCategory(String catKey, int skip) {
        String cacheKey = "dorama_cat:" + catKey + ":" + skip;
        List<Catalog.Title> list = OfflineCache.loadTitleList(cacheKey);
        List<Catalog.Title> filtered = new ArrayList<>();
        for (Catalog.Title t : list) {
            if (isStrictAsianDorama(t, "")) {
                t.dorama = true;
                t.poster = Warp.normalizeUrl(t.poster);
                filtered.add(t);
            }
        }
        return filtered;
    }

    private static String fetchMdlJson(String url, int connMs, int readMs) {
        for (int attempt = 0; attempt < 2; attempt++) {
            java.net.HttpURLConnection conn = null;
            try {
                String host = "";
                try { host = java.net.URI.create(url).getHost(); } catch (Exception ignored) { }
                conn = Warp.connect(url, Warp.proxyFor(host == null ? "" : host), connMs, readMs);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36");
                conn.setRequestProperty("Accept", "application/json");
                int code = conn.getResponseCode();
                if (code >= 200 && code < 300) {
                    try (java.io.InputStream in = conn.getInputStream();
                         java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream()) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                        return bos.toString("UTF-8");
                    }
                }
                if (code < 500) return "";
            } catch (Exception ignored) {
            } finally {
                if (conn != null) try { conn.disconnect(); } catch (Exception ignored) { }
            }
            try { Thread.sleep(250L); } catch (InterruptedException ignored) { break; }
        }
        return "";
    }

    static List<Catalog.Title> fetchCategory(String catKey, int skip) {
        String cacheKey = "dorama_cat:" + catKey + ":" + skip;
        List<Catalog.Title> out = new ArrayList<>();

        // 1) Primary fast live MyDramaList (Kuryana) fetch — 100% recognized mdl:<slug> series with real ratings & posters!
        if (skip == 0) {
            out = fetchMdlCategoryLive(catKey);
        }

        // 2) Secondary / pagination: search broader live queries on Kuryana
        if (out.size() < 8) {
            List<Catalog.Title> extra = fetchMdlCategoryFallback(catKey, skip);
            Map<String, Catalog.Title> merged = new LinkedHashMap<>();
            for (Catalog.Title t : out) merged.putIfAbsent(t.id, t);
            for (Catalog.Title t : extra) merged.putIfAbsent(t.id, t);
            out = new ArrayList<>(merged.values());
        }

        // 3) Tertiary fallback: TMDB catalogs (only if MyDramaList returned nothing, avoiding slow dead timeouts)
        if (out.isEmpty()) {
            switch (catKey) {
                case "kdrama": out = fetchTmdbDrama("series", "Korean", skip); break;
                case "cdrama": out = fetchTmdbDrama("series", "Mandarin", skip); break;
                case "jdrama": out = fetchTmdbDrama("series", "Japanese", skip); break;
                case "tdrama": out = fetchTmdbDrama("series", "Thai", skip); break;
                case "tw_other": out = interleave(fetchTmdbDrama("series", "Cantonese", skip), fetchTmdbDrama("series", "Tagalog", skip)); break;
                case "kmovies": out = interleave(fetchTmdbDrama("movie", "Korean", skip), fetchTmdbDrama("movie", "Mandarin", skip)); break;
                default: out = interleave(fetchTmdbDrama("series", "Korean", skip), fetchTmdbDrama("series", "Mandarin", skip)); break;
            }
        }

        if (out != null && !out.isEmpty()) {
            OfflineCache.saveTitleList(cacheKey, out);
            return out;
        }
        return cachedCategory(catKey, skip);
    }

    private static List<Catalog.Title> fetchMdlCategoryLive(String catKey) {
        String[] queries;
        switch (catKey) {
            case "kdrama": queries = new String[]{"crash landing on you", "squid game", "vincenzo", "my demon", "queen of tears", "all of us are dead"}; break;
            case "cdrama": queries = new String[]{"the untamed", "hidden love", "love between fairy", "meteor garden", "eternal love"}; break;
            case "jdrama": queries = new String[]{"alice in borderland", "first love", "silent", "good morning call", "my happy marriage"}; break;
            case "tdrama": queries = new String[]{"kinnporsche", "f4 thailand", "2gether", "bad buddy", "girl from nowhere"}; break;
            case "tw_other": queries = new String[]{"someday or one day", "light the night", "taipei", "hong kong"}; break;
            case "kmovies": queries = new String[]{"train to busan", "parasite", "20th century girl", "the roundup"}; break;
            default: queries = new String[]{"crash landing on you", "the untamed", "alice in borderland", "squid game", "hidden love", "kinnporsche"}; break;
        }
        return fetchMdlQueriesParallel(queries, catKey, 24);
    }

    private static List<Catalog.Title> fetchMdlQueriesParallel(String[] queries, String catKey, int maxResults) {
        java.util.concurrent.ExecutorService ex = java.util.concurrent.Executors.newFixedThreadPool(Math.min(4, queries.length));
        List<java.util.concurrent.Future<List<Catalog.Title>>> futs = new ArrayList<>();
        for (String q : queries) {
            futs.add(ex.submit(() -> searchMdlOnly(q, catKey)));
        }
        Map<String, Catalog.Title> merged = new LinkedHashMap<>();
        try {
            for (java.util.concurrent.Future<List<Catalog.Title>> f : futs) {
                try {
                    List<Catalog.Title> hits = f.get(10, java.util.concurrent.TimeUnit.SECONDS);
                    if (hits != null) {
                        for (Catalog.Title t : hits) {
                            if (t.name == null || t.name.toLowerCase(Locale.ROOT).contains("behind the scenes")
                                || t.name.toLowerCase(Locale.ROOT).contains("special:")
                                || t.name.toLowerCase(Locale.ROOT).contains("in conversation")) continue;
                            merged.putIfAbsent(t.id, t);
                            if (merged.size() >= maxResults) break;
                        }
                    }
                } catch (Exception ignored) { }
                if (merged.size() >= maxResults) break;
            }
        } finally {
            ex.shutdownNow();
        }
        return new ArrayList<>(merged.values());
    }

    private static List<Catalog.Title> fetchTmdbDrama(String mediaType, String lang, int skip) {
        String rest = lang + (skip > 0 ? "&skip=" + skip : "");
        List<Catalog.Title> raw = Catalog.language(mediaType, rest, false, true);
        if (raw == null || raw.isEmpty()) {
            try {
                String beamupUrl = TMDB_BEAMUP + "/catalog/" + mediaType + "/tmdb.language/genre="
                    + URLEncoder.encode(lang, StandardCharsets.UTF_8.name()).replace("+", "%20")
                    + (skip > 0 ? "&skip=" + skip : "") + ".json";
                String body = Catalog.get(beamupUrl, true);
                if (body != null && !body.isEmpty()) raw = Catalog.parseTmdb(body, mediaType);
            } catch (Exception ignored) { }
        }
        if (raw == null) return new ArrayList<>();
        List<Catalog.Title> filtered = new ArrayList<>();
        for (Catalog.Title t : raw) {
            if (!isStrictAsianDorama(t, lang)) continue;
            t.dorama = true;
            t.poster = Warp.normalizeUrl(t.poster);
            t.background = Warp.normalizeUrl(t.background);
            if (t.country == null || t.country.isEmpty()) t.country = countryLabel(lang);
            filtered.add(t);
        }
        return filtered;
    }

    private static List<Catalog.Title> fetchMdlCategoryFallback(String catKey, int skip) {
        String[][] pages;
        switch (catKey) {
            case "kdrama": pages = new String[][]{{"love", "king"}, {"doctor", "secretary"}, {"moon", "flower"}}; break;
            case "cdrama": pages = new String[][]{{"legend", "princess"}, {"bloom", "sword"}, {"prince", "moonlight"}}; break;
            case "jdrama": pages = new String[][]{{"tokyo", "koi"}, {"love", "school"}, {"detect", "night"}}; break;
            case "tdrama": pages = new String[][]{{"bangkok", "heart"}, {"my love", "star"}, {"boss", "moon"}}; break;
            case "tw_other": pages = new String[][]{{"taiwan", "hong kong"}, {"taipei", "love"}}; break;
            case "kmovies": pages = new String[][]{{"busan", "night"}, {"love", "dark"}, {"king", "city"}}; break;
            default: pages = new String[][]{{"love", "queen"}, {"secret", "prince"}, {"moon", "star"}}; break;
        }
        int pageIdx = Math.abs(skip / 20) % pages.length;
        return fetchMdlQueriesParallel(pages[pageIdx], catKey, 20);
    }

    @SafeVarargs
    private static List<Catalog.Title> interleave(List<Catalog.Title>... lists) {
        Map<String, Catalog.Title> map = new LinkedHashMap<>();
        int max = 0;
        for (List<Catalog.Title> l : lists) if (l != null) max = Math.max(max, l.size());
        for (int i = 0; i < max; i++) {
            for (List<Catalog.Title> l : lists) {
                if (l != null && i < l.size()) {
                    Catalog.Title t = l.get(i);
                    if (!isStrictAsianDorama(t, "")) continue;
                    t.dorama = true;
                    map.putIfAbsent(t.id, t);
                }
            }
        }
        return new ArrayList<>(map.values());
    }

    private static String countryLabel(String lang) {
        switch (lang) {
            case "Korean": return "South Korea";
            case "Mandarin": return "China / Taiwan";
            case "Japanese": return "Japan";
            case "Thai": return "Thailand";
            case "Cantonese": return "Hong Kong";
            case "Tagalog": return "Philippines";
            default: return "Asia";
        }
    }

    // ---- MyDramaList Live Search & Full Metadata via Kuryana ----

    private static List<Catalog.Title> searchMdlOnly(String clean, String catKey) {
        List<Catalog.Title> out = new ArrayList<>();
        try {
            String url = MDL_API + "/search/q/" + URLEncoder.encode(clean, StandardCharsets.UTF_8.name()).replace("+", "%20");
            String body = fetchMdlJson(url, 6500, 12000);
            if (body.isEmpty()) return out;
            JSONObject root = new JSONObject(body);
            JSONObject results = root.optJSONObject("results");
            JSONArray dramas = results != null ? results.optJSONArray("dramas") : null;
            if (dramas != null) {
                for (int i = 0; i < dramas.length(); i++) {
                    JSONObject o = dramas.getJSONObject(i);
                    String slug = o.optString("slug").trim();
                    String title = o.optString("title").trim();
                    if (slug.isEmpty() || title.isEmpty()) continue;
                    String mdlType = o.optString("type", "Korean Drama");
                    if (!matchesCategory(mdlType, catKey)) continue;

                    Catalog.Title t = new Catalog.Title();
                    t.id = "mdl:" + slug;
                    t.mdlSlug = slug;
                    t.dorama = true;
                    t.name = title;
                    t.type = mdlType.toLowerCase(Locale.ROOT).contains("movie") ? "movie" : "series";
                    int y = o.optInt("year", 0);
                    t.year = y > 0 ? String.valueOf(y) : "";
                    double mdlRating = o.optDouble("rating", 0.0);
                    if (mdlRating > 0.0 && !Double.isNaN(mdlRating)) {
                        t.rating = String.format(Locale.US, "%.1f", mdlRating);
                    }
                    t.poster = Warp.normalizeUrl(o.optString("thumb", ""));
                    t.genres = mdlType;
                    t.country = countryFromMdlType(mdlType);
                    if (isStrictAsianDorama(t, "")) out.add(t);
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    static List<Catalog.Title> searchAll(String query, String catKey) {
        String clean = query == null ? "" : query.trim();
        if (clean.length() < 2) return new ArrayList<>();
        String cacheKey = "dorama_mdl_q:" + catKey + ":" + clean.toLowerCase(Locale.ROOT);
        Map<String, Catalog.Title> merged = new LinkedHashMap<>();

        // 1) Primary: MyDramaList via Kuryana API (100% Asian Dramas)
        for (Catalog.Title t : searchMdlOnly(clean, catKey)) {
            merged.putIfAbsent(t.id, t);
        }

        // 2) Secondary: Search installed Stremio Drama/TMDB catalogs, strictly filtered by isStrictAsianDorama!
        //    (NEVER use unfiltered Cinemeta/Western search in Doramas)
        if (merged.size() < 4) {
            try {
                List<Catalog.Title> stHits = StremioAddons.searchCatalogs(clean);
                if (stHits != null) {
                    for (Catalog.Title t : stHits) {
                        if (!isStrictAsianDorama(t, "")) continue;
                        t.dorama = true;
                        t.poster = Warp.normalizeUrl(t.poster);
                        merged.putIfAbsent(t.id, t);
                        if (merged.size() >= 18) break;
                    }
                }
            } catch (Exception ignored) { }
        }

        // 3) Match local cached Doramas categories if offline/slow so user always finds cached dramas
        if (merged.size() < 4) {
            String lowQ = clean.toLowerCase(Locale.ROOT);
            for (Catalog.Title cached : cachedCategory(catKey, 0)) {
                if (cached.name != null && cached.name.toLowerCase(Locale.ROOT).contains(lowQ)
                    && isStrictAsianDorama(cached, "")) {
                    cached.dorama = true;
                    merged.putIfAbsent(cached.id, cached);
                }
            }
        }

        if (!merged.isEmpty()) {
            List<Catalog.Title> out = new ArrayList<>(merged.values());
            OfflineCache.saveTitleList(cacheKey, out);
            return out;
        }
        List<Catalog.Title> offline = OfflineCache.loadTitleList(cacheKey);
        List<Catalog.Title> safeOffline = new ArrayList<>();
        for (Catalog.Title t : offline) {
            if (isStrictAsianDorama(t, "")) {
                t.dorama = true;
                t.poster = Warp.normalizeUrl(t.poster);
                safeOffline.add(t);
            }
        }
        return safeOffline;
    }

    private static boolean matchesCategory(String mdlType, String catKey) {
        if (catKey == null || "all".equals(catKey)) return true;
        String m = mdlType == null ? "" : mdlType.toLowerCase(Locale.ROOT);
        switch (catKey) {
            case "kdrama": return m.contains("korean") && !m.contains("movie");
            case "cdrama": return m.contains("chinese") && !m.contains("movie");
            case "jdrama": return m.contains("japanese") && !m.contains("movie");
            case "tdrama": return m.contains("thai") && !m.contains("movie");
            case "tw_other": return (m.contains("taiwanese") || m.contains("hong kong") || m.contains("philippine")) && !m.contains("movie");
            case "kmovies": return m.contains("movie");
            default: return true;
        }
    }

    private static String countryFromMdlType(String mdlType) {
        if (mdlType == null) return "Asia";
        String m = mdlType.toLowerCase(Locale.ROOT);
        if (m.contains("korean")) return "South Korea";
        if (m.contains("chinese")) return "China";
        if (m.contains("japanese")) return "Japan";
        if (m.contains("thai")) return "Thailand";
        if (m.contains("taiwanese")) return "Taiwan";
        if (m.contains("hong kong")) return "Hong Kong";
        if (m.contains("philippine")) return "Philippines";
        return "Asia";
    }

    /** Rellena metadatos y episodios completos desde MyDramaList (Kuryana) y busca su IMDb para torrents/addons. */
    static boolean fillMyDramaListMeta(Catalog.Title t) {
        if (t == null || t.id == null || !t.id.startsWith("mdl:")) return false;
        String slug = t.id.substring(4).trim();
        if (slug.isEmpty()) return false;
        t.mdlSlug = slug;
        t.dorama = true;

        boolean updated = false;
        try {
            String raw = fetchMdlJson(MDL_API + "/id/" + Uri.encode(slug), 6500, 14000);
            if (raw.isEmpty()) return false;
            JSONObject data = new JSONObject(raw).optJSONObject("data");
            if (data != null) {
                String cTitle = data.optString("complete_title").trim();
                String shortTitle = cleanTitleForSearch(data.optString("title", cTitle));
                if (!shortTitle.isEmpty()) t.name = shortTitle;
                String poster = Warp.normalizeUrl(data.optString("poster"));
                if (!poster.isEmpty()) t.poster = poster;
                String syn = data.optString("synopsis").trim();
                if (!syn.isEmpty()) t.overview = syn;
                String yr = data.optString("year").trim();
                if (!yr.isEmpty()) t.year = yr;
                double rating = data.optDouble("rating", 0);
                if (rating > 0) t.rating = String.format(Locale.US, "%.1f", rating);

                JSONObject details = data.optJSONObject("details");
                if (details != null) {
                    String country = details.optString("country").trim();
                    if (!country.isEmpty()) t.country = country;
                    String dur = details.optString("duration").trim();
                    if (!dur.isEmpty()) t.runtime = dur;
                    String epsCount = details.optString("episodes").trim();
                    if (!epsCount.isEmpty() && !t.series()) {
                        if (!"1".equals(epsCount)) t.type = "series";
                    }
                    String type = details.optString("type").trim();
                    if (type.toLowerCase(Locale.ROOT).contains("movie")) t.type = "movie";
                }

                JSONObject others = data.optJSONObject("others");
                if (others != null) {
                    JSONArray genres = others.optJSONArray("genres");
                    if (genres != null && genres.length() > 0) t.genres = Catalog.joined(genres, 5);
                    JSONArray aka = others.optJSONArray("also_known_as");
                    if (aka != null && aka.length() > 0) t.altTitles = Catalog.joined(aka, 4).replace(", ", "|");
                }

                JSONArray casts = data.optJSONArray("casts");
                if (casts != null && casts.length() > 0) {
                    List<String> actors = new ArrayList<>();
                    for (int i = 0; i < casts.length() && actors.size() < 6; i++) {
                        String an = casts.optJSONObject(i) != null ? casts.optJSONObject(i).optString("name").trim() : "";
                        if (!an.isEmpty()) actors.add(an);
                    }
                    if (!actors.isEmpty()) t.cast = String.join(", ", actors);
                }
                updated = true;
            }
        } catch (Exception ignored) { }

        // Fetch full episodes list from Kuryana
        if (t.series()) {
            try {
                String epRaw = fetchMdlJson(MDL_API + "/id/" + Uri.encode(slug) + "/episodes", 6500, 14000);
                JSONObject epData = epRaw.isEmpty() ? null : new JSONObject(epRaw).optJSONObject("data");
                JSONArray eps = epData != null ? epData.optJSONArray("episodes") : null;
                if (eps != null && eps.length() > 0) {
                    t.episodes.clear();
                    for (int i = 0; i < eps.length(); i++) {
                        JSONObject eo = eps.optJSONObject(i);
                        if (eo == null) continue;
                        Catalog.Episode ep = new Catalog.Episode();
                        ep.season = 1;
                        ep.number = i + 1;
                        String et = eo.optString("title").trim();
                        ep.title = et.isEmpty() ? ("Episodio " + (i + 1)) : et;
                        ep.thumb = Warp.normalizeUrl(eo.optString("image", ""));
                        String air = eo.optString("air_date", "");
                        String r = eo.optString("rating", "");
                        ep.overview = !air.isEmpty() && !r.isEmpty() ? (air + " · ★ " + r) : (!air.isEmpty() ? air : "");
                        t.episodes.add(ep);
                    }
                    updated = true;
                }
            } catch (Exception ignored) { }

            if (t.episodes.isEmpty()) {
                Catalog.Episode e1 = new Catalog.Episode();
                e1.season = 1;
                e1.number = 1;
                e1.title = "Episodio 1";
                t.episodes.add(e1);
            }
        }

        if (t.altImdb == null || t.altImdb.isEmpty()) {
            resolveAltImdb(t);
        }
        return updated;
    }

    private static void resolveAltImdb(Catalog.Title t) {
        String q = cleanTitleForSearch(t.name);
        if (q.isEmpty()) return;
        try {
            List<Catalog.Title> hits = Catalog.list(t.series() ? "series" : "movie", "search=" + Uri.encode(q));
            if (hits != null && !hits.isEmpty()) {
                String want = norm(q);
                for (Catalog.Title h : hits) {
                    if (h.id != null && h.id.startsWith("tt") && norm(h.name).equals(want)) {
                        t.altImdb = h.id;
                        if (t.background.isEmpty()) t.background = "https://images.metahub.space/background/medium/" + h.id + "/img";
                        return;
                    }
                }
                if (hits.get(0).id != null && hits.get(0).id.startsWith("tt")) {
                    t.altImdb = hits.get(0).id;
                    if (t.background.isEmpty()) t.background = "https://images.metahub.space/background/medium/" + hits.get(0).id + "/img";
                    return;
                }
            }
        } catch (Exception ignored) { }

        if (t.series()) {
            try {
                String raw = Sites.readAll(Warp.openPublic("https://api.tvmaze.com/search/shows?q=" + Uri.encode(q), 4500, 9000));
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length() && i < 5; i++) {
                    JSONObject show = arr.getJSONObject(i).optJSONObject("show");
                    if (show == null) continue;
                    JSONObject ext = show.optJSONObject("externals");
                    String imdb = ext != null ? ext.optString("imdb") : "";
                    if (imdb.startsWith("tt")) {
                        t.altImdb = imdb;
                        if (t.background.isEmpty()) t.background = "https://images.metahub.space/background/medium/" + imdb + "/img";
                        return;
                    }
                }
            } catch (Exception ignored) { }
        }
    }

    private static String norm(String s) {
        if (s == null) return "";
        return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }
}
