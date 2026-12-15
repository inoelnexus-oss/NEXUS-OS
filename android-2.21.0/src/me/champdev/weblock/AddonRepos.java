package me.champdev.weblock;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Multi-Platform Addon & Extension Repository Registry + Safe Policy-Compliant Parsers
 * covering Stremio/Nuvio, Seanime, Mangayomi (including JS MProvider bridge),
 * CloudStream (repo.json/plugins.json), Aniyomi/Tachiyomi/Mihon/Komikku (index.min.json/.pb),
 * and Kodi (GitHub repos, addons.xml & directory indexes).
 *
 * Strictly Google Play Policy compliant: NEVER downloads or loads external .dex/.apk/.cs3/.jar/.so code.
 */
final class AddonRepos {
    static final String PREF_REPOS = "addon_repos_v1";
    static final String PREF_REPOS_SEEDED = "addon_repos_seeded_v7";
    static final String PREF_BOOKMARKS = "addon_ext_bookmarks_v1";
    static final String PREF_BOOKMARKS_SEEDED = "addon_bookmarks_seeded_v4";

    static final String PLAT_STREMIO = "stremio";
    static final String PLAT_SEANIME = "seanime";
    static final String PLAT_MANGAYOMI = "mangayomi";
    static final String PLAT_CLOUDSTREAM = "cloudstream";
    static final String PLAT_ANIYOMI = "aniyomi";
    static final String PLAT_KODI = "kodi";

    static final class RepoEntry {
        String id = "";
        String platform = PLAT_STREMIO;
        String name = "";
        String url = "";
        String kind = "";
        boolean enabled = true;
        boolean builtIn = true;
    }

    static final class PlatformItem {
        String id = "";
        String platform = "";
        String repoName = "";
        String name = "";
        String description = "";
        String version = "";
        String lang = "";
        String category = "";
        String baseUrl = "";
        String sourceUrl = "";
        String manifestUrl = "";
        String iconUrl = "";
        boolean isJsExecutable;
        boolean isNsfw;
        int mangayomiItemType; // 0=Manga, 1=Anime, 2=Novela
        String searchQuery = "";
    }

    private static List<RepoEntry> cache;

    static synchronized void resetCacheForTest() {
        cache = null;
        bookmarksReconciled = false;
    }

    static synchronized List<RepoEntry> all() {
        if (!App.prefs.getBoolean(PREF_REPOS_SEEDED, false)) {
            seedDefaults();
        }
        if (cache != null) return copyList(cache);
        List<RepoEntry> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_REPOS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                RepoEntry r = new RepoEntry();
                r.id = o.optString("id");
                r.platform = o.optString("platform", PLAT_STREMIO);
                r.name = o.optString("name");
                r.url = o.optString("url");
                r.kind = o.optString("kind");
                r.enabled = o.optBoolean("enabled", true);
                r.builtIn = o.optBoolean("builtIn", true);
                if (!r.id.isEmpty() && !r.url.isEmpty()) out.add(r);
            }
        } catch (Exception ignored) { }
        cache = out;
        return copyList(out);
    }

    private static List<RepoEntry> copyList(List<RepoEntry> in) {
        return new ArrayList<>(in);
    }

    static List<RepoEntry> forPlatform(String platform) {
        List<RepoEntry> out = new ArrayList<>();
        for (RepoEntry r : all()) {
            if (platform.equals(r.platform)) out.add(r);
        }
        return out;
    }

    private static synchronized void save(List<RepoEntry> list) {
        cache = new ArrayList<>(list);
        JSONArray a = new JSONArray();
        for (RepoEntry r : list) {
            try {
                a.put(new JSONObject()
                    .put("id", r.id)
                    .put("platform", r.platform)
                    .put("name", r.name)
                    .put("url", r.url)
                    .put("kind", r.kind)
                    .put("enabled", r.enabled)
                    .put("builtIn", r.builtIn));
            } catch (JSONException ignored) { }
        }
        App.prefs.edit().putString(PREF_REPOS, a.toString()).apply();
    }

    static synchronized void seedDefaults() {
        App.prefs.edit().putBoolean(PREF_REPOS_SEEDED, true).apply();
        List<RepoEntry> existing = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_REPOS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                RepoEntry r = new RepoEntry();
                r.id = o.optString("id");
                r.platform = o.optString("platform", PLAT_STREMIO);
                r.name = o.optString("name");
                r.url = o.optString("url");
                r.kind = o.optString("kind");
                r.enabled = o.optBoolean("enabled", true);
                r.builtIn = o.optBoolean("builtIn", true);
                if (!r.id.isEmpty() && !r.url.isEmpty()) existing.add(r);
            }
        } catch (Exception ignored) { }

        String[][] defs = defaultDefs();
        boolean changed = false;
        for (String[] d : defs) {
            boolean found = false;
            for (RepoEntry ex : existing) {
                if (ex.id.equals(d[0]) || (ex.platform.equals(d[1]) && ex.url.equalsIgnoreCase(d[3]))) {
                    if (!ex.enabled) { ex.enabled = true; changed = true; }
                    found = true;
                    break;
                }
            }
            if (!found) {
                RepoEntry r = new RepoEntry();
                r.id = d[0];
                r.platform = d[1];
                r.name = d[2];
                r.url = d[3];
                r.kind = d[4];
                r.enabled = true;
                r.builtIn = true;
                existing.add(r);
                changed = true;
            }
        }
        if (changed || cache == null) save(existing);
    }

    private static String[][] defaultDefs() {
        return new String[][]{
            // ---- STREMIO & NUVIO ----
            {"st_torrentio", PLAT_STREMIO, "Torrentio (Global P2P)", "https://torrentio.strem.fun/sort=seeders/manifest.json", "manifest"},
            {"st_torrentio_lite", PLAT_STREMIO, "Torrentio Lite", "https://torrentio.strem.fun/lite/manifest.json", "manifest"},
            {"st_comet", PLAT_STREMIO, "Comet (feels.legal)", "https://comet.feels.legal/manifest.json", "manifest"},
            {"st_comet_elf", PLAT_STREMIO, "Comet ElfHosted", "https://comet.elfhosted.com/manifest.json", "manifest"},
            {"st_mediafusion", PLAT_STREMIO, "MediaFusion (Deportes/En Vivo)", "https://mediafusion.elfhosted.com/manifest.json", "manifest"},
            {"st_jackettio", PLAT_STREMIO, "Jackettio ElfHosted", "https://jackettio.elfhosted.com/manifest.json", "manifest"},
            {"st_peerflix", PLAT_STREMIO, "Peerflix (ES/EN)", "https://peerflix.mov/manifest.json", "manifest"},
            {"st_aiostreams", PLAT_STREMIO, "AIOStreams (Multi-Scraper)", "https://aiostreamsfortheweebsstable.midnightignite.me/stremio/manifest.json", "manifest"},
            {"st_ftv", PLAT_STREMIO, "FTV Channels (TV en vivo)", "https://ftv-stremio.surge.sh/manifest.json", "manifest"},
            {"st_streaming_cat", PLAT_STREMIO, "Streaming Catalogs (NFX/DNP/HBO)", "https://7a82163c306e-stremio-netflix-catalog-addon.baby-beamup.club/manifest.json", "manifest"},
            {"st_tmdb_beamup", PLAT_STREMIO, "TMDB Beamup (12 Catálogos)", "https://94c8cb9f702d-tmdb-addon.baby-beamup.club/manifest.json", "manifest"},
            {"st_ott", PLAT_STREMIO, "OTTCatalog", "https://5c338d22c948-ott-catalog.baby-beamup.club/manifest.json", "manifest"},
            {"st_torrent_cat", PLAT_STREMIO, "Torrent Catalogs", "https://torrent-catalogs.strem.fun/manifest.json", "manifest"},
            {"st_youtubio", PLAT_STREMIO, "YouTubio (ElfHosted · YouTube)", "https://youtubio.elfhosted.com/manifest.json", "manifest"},
            {"st_yt_channels", PLAT_STREMIO, "YouTube Channels (Oficial)", "https://v3-channels.strem.io/manifest.json", "manifest"},
            {"st_yt_universe", PLAT_STREMIO, "YouTube Universe", "https://stremio-youtube-addon.onrender.com/manifest.json", "manifest"},
            {"st_yukistreams", PLAT_STREMIO, "Yukistreams (Doramas/Anime · Config)", "https://stremio.yukistreams.xyz/manifest.json", "manifest"},
            {"st_crunch", PLAT_STREMIO, "Crujido / Crunch (Música Gratis)", "https://stremio-crunch-addon.onrender.com/manifest.json", "manifest"},
            {"st_flixmusic", PLAT_STREMIO, "Flix-Música (Streaming Audio)", "https://flix-music.vercel.app/manifest.json", "manifest"},
            {"st_offlinio", PLAT_STREMIO, "Offlinio (Guardar Enlaces Offline)", "https://github.com/broddo-baggins/offlinio", "github"},
            {"nv_allinone", PLAT_STREMIO, "Nuvio Plugin · All-in-One (66 Scrapers)", "https://raw.githubusercontent.com/NuvioPlugin/All-in-One-Nuvio/refs/heads/main/manifest.json", "nuvio_manifest"},
            {"nv_yoru", PLAT_STREMIO, "Nuvio Providers · Yoruix (29 Scrapers)", "https://raw.githubusercontent.com/yoruix/nuvio-providers/refs/heads/main/manifest.json", "nuvio_manifest"},
            {"st_nuvio_guide", PLAT_STREMIO, "Nuvio Addons Compat", "https://nuviosync.com/blog/stremio-addons-that-work-in-nuvio", "guide"},
            {"st_webstreamr", PLAT_STREMIO, "WebStreamr (HTTPS Directo)", "https://webstreamr.hayd.uk/manifest.json", "manifest"},
            {"st_nuviostreams", PLAT_STREMIO, "NuvioStreams (HTTPS Rápido)", "https://nuviostreams.hayd.uk/manifest.json", "manifest"},
            {"st_trakt", PLAT_STREMIO, "Trakt TV (Tendencias y Listas)", "https://trakt.dexter21767.com/manifest.json", "manifest"},
            {"st_cyberflix", PLAT_STREMIO, "Cyberflix Catalog", "https://cyberflix.elfhosted.com/manifest.json", "manifest"},

            // ---- SEANIME ----
            {"sn_marketplace", PLAT_SEANIME, "Bas1874 Seanime Marketplace", "https://raw.githubusercontent.com/Bas1874/Seanime-Marketplace/main/Marketplace/Main.json", "marketplace"},
            {"sn_providers", PLAT_SEANIME, "Seanime-Providers (GitHub)", "https://github.com/Seanime-contributions/Seanime-Providers", "github"},

            // ---- MANGAYOMI ----
            {"my_m2k3a_manga", PLAT_MANGAYOMI, "m2k3a Mangayomi · Manga", "https://m2k3a.github.io/mangayomi-extensions/index.json", "manga"},
            {"my_m2k3a_anime", PLAT_MANGAYOMI, "m2k3a Mangayomi · Anime", "https://m2k3a.github.io/mangayomi-extensions/anime_index.json", "anime"},
            {"my_m2k3a_novel", PLAT_MANGAYOMI, "m2k3a Mangayomi · Novelas", "https://m2k3a.github.io/mangayomi-extensions/novel_index.json", "novel"},
            {"my_kodjo_manga", PLAT_MANGAYOMI, "kodjodevf Mangayomi · Manga", "https://kodjodevf.github.io/mangayomi-extensions/index.json", "manga"},

            // ---- CLOUDSTREAM ----
            {"cs_master", PLAT_CLOUDSTREAM, "recloudstream · Master Repo", "https://raw.githubusercontent.com/recloudstream/extensions/master/repo.json", "repo"},
            {"cs_plugins", PLAT_CLOUDSTREAM, "recloudstream · Plugins JSON", "https://raw.githubusercontent.com/recloudstream/extensions/builds/plugins.json", "plugins"},
            {"cs_mega", PLAT_CLOUDSTREAM, "MegaRepo (self-similarity · Invidious)", "https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json", "repo"},
            {"cs_phisher", PLAT_CLOUDSTREAM, "Phisher Extensions Repo", "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json", "repo"},
            {"cs_cncverse", PLAT_CLOUDSTREAM, "CNCVerse CloudStream Repo", "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/refs/heads/builds/CNC.json", "repo"},
            {"cs_nube", PLAT_CLOUDSTREAM, "NubePlugins Repo (ES/Lat)", "https://raw.githubusercontent.com/MrE8065/NubePlugins/refs/heads/builds/repo.json", "repo"},

            // ---- ANIYOMI / TACHIYOMI / MIHON / KOMIKKU ----
            {"an_keiyoushi", PLAT_ANIYOMI, "Keiyoushi (Tachiyomi / Mihon / Komikku)", "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.min.json", "manga"},
            {"an_yuzono_manga", PLAT_ANIYOMI, "Yuzono · Manga Repo", "https://raw.githubusercontent.com/yuzono/manga-repo/repo/index.min.json", "manga"},
            {"an_yuzono_anime", PLAT_ANIYOMI, "Yuzono · Anime Repo", "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json", "anime"},
            {"an_salman", PLAT_ANIYOMI, "Salmanbappi Repo", "https://raw.githubusercontent.com/salmanbappi/extensions-repo/main/index.min.json", "mixed"},
            {"an_secozzi_pb", PLAT_ANIYOMI, "Secozzi Aniyomi (.pb)", "https://github.com/Secozzi/aniyomi-extensions/raw/repo/index.pb", "pb"},

            // ---- KODI ----
            {"kd_plugins", PLAT_KODI, "Kodi Official · Repo Plugins", "https://github.com/xbmc/repo-plugins", "github"},
            {"kd_binary", PLAT_KODI, "Kodi Official · Repo Binary", "https://github.com/xbmc/repo-binary", "github"},
            {"kd_music_dir", PLAT_KODI, "Kodi Omega · Music Addons Directory", "https://kodi.tv/addons/omega/category/music-addons/", "kodi_web"},
            {"kd_redwizard", PLAT_KODI, "RedWizard Repo (MP3 Streams)", "https://repo.redwizard.xyz", "kodi_web"},
            {"kd_sendtokodi", PLAT_KODI, "SendToKodi (Enviar/Descargar Enlaces)", "https://firsttris.github.io/plugin.video.sendtokodi/", "kodi_web"},
            {"kd_adams", PLAT_KODI, "Adams Builds Repo", "https://adamsbuilds.github.io/repo", "kodi_web"},
            {"kd_diggz", PLAT_KODI, "Diggz123 Repo", "https://tinyurl.com/diggz123/", "kodi_web"},
            {"kd_misfit", PLAT_KODI, "Misfit Mods Repo", "http://misfitmods.com/misfits/repo", "kodi_web"},
            {"kd_lime", PLAT_KODI, "Lime Repo (Dramacool · Doramas)", "https://groggyegg.github.io/", "kodi_web"},
            {"kd_umbrella", PLAT_KODI, "Umbrella Kodi Repo", "https://umbrellaplug.github.io/", "kodi_web"},
            {"kd_aznhusband", PLAT_KODI, "Aznhusband Repo (IcDrama · Asia)", "https://aznhusband.github.io/repo/", "kodi_web"},
            {"kd_youtube", PLAT_KODI, "YouTube Kodi Official (anxdpanic)", "https://github.com/anxdpanic/plugin.video.youtube", "github"}
        };
    }

    static synchronized RepoEntry add(String platform, String name, String url, String kind) {
        List<RepoEntry> list = all();
        RepoEntry r = new RepoEntry();
        r.id = "usr_" + System.currentTimeMillis();
        r.platform = platform;
        r.name = name == null || name.trim().isEmpty() ? guessHost(url) : name.trim();
        r.url = url.trim();
        r.kind = kind == null ? "custom" : kind;
        r.enabled = true;
        r.builtIn = false;
        list.add(0, r);
        save(list);
        return r;
    }

    static synchronized void edit(String id, String newName, String newUrl) {
        List<RepoEntry> list = all();
        for (RepoEntry r : list) {
            if (r.id.equals(id)) {
                if (newName != null && !newName.trim().isEmpty()) r.name = newName.trim();
                if (newUrl != null && !newUrl.trim().isEmpty()) r.url = newUrl.trim();
                break;
            }
        }
        save(list);
    }

    static synchronized void setEnabled(String id, boolean enabled) {
        List<RepoEntry> list = all();
        for (RepoEntry r : list) {
            if (r.id.equals(id)) {
                r.enabled = enabled;
                break;
            }
        }
        save(list);
    }

    static synchronized void remove(String id) {
        List<RepoEntry> list = all();
        list.removeIf(r -> r.id.equals(id));
        save(list);
    }

    static synchronized void resetPlatformDefaults(String platform) {
        List<RepoEntry> list = all();
        list.removeIf(r -> platform.equals(r.platform) && r.builtIn);
        save(list);
        seedDefaults();
    }

    // ---- External Source Bookmarks (for CloudStream / Aniyomi / Kodi cross-search integration) ----

    static List<PlatformItem> savedExternalBookmarks() {
        List<PlatformItem> out = new ArrayList<>();
        boolean kid = Profiles.isKidActive();
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_BOOKMARKS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                PlatformItem it = new PlatformItem();
                it.id = o.optString("id");
                it.platform = o.optString("platform");
                it.repoName = o.optString("repoName");
                it.name = o.optString("name");
                it.description = o.optString("description");
                it.version = o.optString("version");
                it.lang = o.optString("lang");
                it.category = o.optString("category");
                it.baseUrl = o.optString("baseUrl");
                it.sourceUrl = o.optString("sourceUrl");
                it.searchQuery = o.optString("searchQuery");
                it.isNsfw = o.optBoolean("isNsfw", false);
                if (kid && (it.isNsfw || isAdultBookmarkText(it))) continue;
                if (!it.id.isEmpty()) out.add(it);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static boolean isAdultBookmarkText(PlatformItem it) {
        if (it == null) return false;
        String blob = (it.name + " " + it.category + " " + it.description).toLowerCase(Locale.ROOT);
        return blob.contains("hentai") || blob.contains("nsfw") || blob.contains("18+") || blob.contains("porn");
    }

    static boolean isBookmarked(String id) {
        for (PlatformItem p : savedExternalBookmarks()) if (p.id.equals(id)) return true;
        return false;
    }

    static void toggleBookmark(PlatformItem item) {
        List<PlatformItem> list = savedExternalBookmarks();
        boolean removed = list.removeIf(p -> p.id.equals(item.id));
        if (!removed) list.add(0, item);
        saveBookmarks(list);
    }

    private static synchronized void saveBookmarks(List<PlatformItem> list) {
        JSONArray a = new JSONArray();
        for (PlatformItem p : list) {
            try {
                a.put(new JSONObject()
                    .put("id", p.id)
                    .put("platform", p.platform)
                    .put("repoName", p.repoName)
                    .put("name", p.name)
                    .put("description", p.description)
                    .put("version", p.version)
                    .put("lang", p.lang)
                    .put("category", p.category)
                    .put("baseUrl", p.baseUrl)
                    .put("sourceUrl", p.sourceUrl)
                    .put("searchQuery", p.searchQuery)
                    .put("isNsfw", p.isNsfw));
            } catch (JSONException ignored) { }
        }
        App.prefs.edit().putString(PREF_BOOKMARKS, a.toString()).apply();
    }

    private static volatile boolean bookmarksReconciled;

    /** Pre-configures & activates default Kodi, CloudStream, Aniyomi bookmarks and installs Mangayomi JS extensions out of the box. */
    static synchronized void seedDefaultActiveBookmarks() {
        if (!bookmarksReconciled || !App.prefs.getBoolean(PREF_BOOKMARKS_SEEDED, false)) {
            bookmarksReconciled = true;
            App.prefs.edit().putBoolean(PREF_BOOKMARKS_SEEDED, true).apply();
            List<PlatformItem> list = savedExternalBookmarks();
            Set<String> ids = new LinkedHashSet<>();
            for (PlatformItem p : list) ids.add(p.id);

            String[][] defaults = {
                // Kodi active defaults (including Asian Drama addons)
                {"kd:plugin.video.thecrew", PLAT_KODI, "Kodi Official / Community", "The Crew (Movies / IPTV / Sports)", "Kodi Video", "Addon completo de películas, series, anime y deportes en vivo", "The Crew", "https://github.com/xbmc/repo-plugins"},
                {"kd:plugin.video.elementum", PLAT_KODI, "Kodi P2P", "Elementum (P2P Torrents)", "Kodi Video", "Streaming torrent P2P de alta velocidad compatible con NEXUS OS", "1080p", "https://github.com/xbmc/repo-plugins"},
                {"kd:plugin.video.seren", PLAT_KODI, "Kodi Debrid/P2P", "Seren Multi-Provider", "Kodi Video", "Motor avanzado de series y películas multi-fuente", "2025", "https://github.com/xbmc/repo-plugins"},
                {"kd:plugin.video.umbrella", PLAT_KODI, "Umbrella Kodi Repo", "Umbrella Multi-Source", "Kodi Video", "Motor Kodi de ultra velocidad para cine y series", "Umbrella", "https://umbrellaplug.github.io/"},
                {"kd:plugin.video.fenlight", PLAT_KODI, "Kodi Community", "Fen Light HD", "Kodi Video", "Buscador rápido de torrents y caches para series y películas", "Fen", "https://umbrellaplug.github.io/"},
                {"kd:plugin.video.dramacool", PLAT_KODI, "Lime Repo (Dramacool)", "Dramacool Kodi (K/C/J-Drama)", "Kodi Drama", "Dramas coreanos, chinos y japoneses con subtítulos completos", "Dramacool", "https://groggyegg.github.io/"},
                {"kd:plugin.video.icdrama", PLAT_KODI, "Aznhusband Repo", "IcDrama (K-Drama · C-Drama · HK)", "Kodi Drama", "Catálogo clásico de dramas coreanos, chinos y de Hong Kong", "IcDrama", "https://aznhusband.github.io/repo/"},
                {"kd:plugin.video.plutotv", PLAT_KODI, "Kodi Official Repo", "Pluto TV Channels", "Kodi Video", "Canales de televisión gratuitos y VOD oficial", "Pluto", "https://github.com/xbmc/repo-plugins"},
                {"kd:plugin.video.samsungtvplus", PLAT_KODI, "Kodi Official Repo", "Samsung TV Plus", "Kodi Video", "Canales de TV en vivo gratuitos internacionales", "Samsung TV", "https://github.com/xbmc/repo-plugins"},

                // CloudStream active defaults (Movies, Series, Anime & Asian Dramas)
                {"cs_def_cinecalidad", PLAT_CLOUDSTREAM, "recloudstream · Master Repo", "CineCalidad (ES/Lat)", "Movie, Series", "Películas y series en Español Latino y Castellano HD", "CineCalidad", "https://raw.githubusercontent.com/recloudstream/extensions/master/repo.json"},
                {"cs_def_cuevana3", PLAT_CLOUDSTREAM, "recloudstream · Master Repo", "Cuevana3 HD (ES)", "Movie, Series", "Estrenos y series completas en Español Latino", "Cuevana3", "https://raw.githubusercontent.com/recloudstream/extensions/master/repo.json"},
                {"cs_def_pelisplushd", PLAT_CLOUDSTREAM, "MegaRepo", "PelisPlusHD (ES)", "Movie, Series, Anime", "Catálogo masivo Latino HD y Anime subtitulado", "PelisPlusHD", "https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json"},
                {"cs_def_sololatino", PLAT_CLOUDSTREAM, "NubePlugins", "SoloLatino HD", "Movie, Series, Anime", "Series, películas y anime en Español Latino", "SoloLatino", "https://raw.githubusercontent.com/MrE8065/NubePlugins/refs/heads/builds/repo.json"},
                {"cs_def_poseidonhd", PLAT_CLOUDSTREAM, "NubePlugins", "PoseidonHD (ES)", "Movie, Series", "Estrenos 1080p en Español Latino", "PoseidonHD", "https://raw.githubusercontent.com/MrE8065/NubePlugins/refs/heads/builds/repo.json"},
                {"cs_def_animeflv", PLAT_CLOUDSTREAM, "recloudstream · Master Repo", "AnimeFLV (ES)", "Anime", "Anime subtitulado al Español en calidad HD", "AnimeFLV", "https://raw.githubusercontent.com/recloudstream/extensions/master/repo.json"},
                {"cs_def_tioanime", PLAT_CLOUDSTREAM, "NubePlugins", "TioAnime (ES)", "Anime", "Episodios diarios de anime sub Español", "TioAnime", "https://raw.githubusercontent.com/MrE8065/NubePlugins/refs/heads/builds/repo.json"},
                {"cs_def_monoschinos", PLAT_CLOUDSTREAM, "NubePlugins", "MonosChinos2 (ES)", "Anime", "Anime en emisión y estrenos HD en Español", "MonosChinos", "https://raw.githubusercontent.com/MrE8065/NubePlugins/refs/heads/builds/repo.json"},
                {"cs_def_superstream", PLAT_CLOUDSTREAM, "Phisher Extensions Repo", "SuperStream 4K", "Movie, Series", "Streams directos multi-calidad 1080p/4K sin anuncios", "SuperStream", "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json"},
                {"cs_def_codestream", PLAT_CLOUDSTREAM, "Phisher Extensions Repo", "CodeStream / StreamPlay", "Movie, Series, AsianDrama", "Multi-servidor 4K para cine, series y dramas asiáticos", "StreamPlay", "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json"},
                {"cs_def_sorastream", PLAT_CLOUDSTREAM, "MegaRepo", "SoraStream Global", "Movie, Series, Anime", "Fuente multi-idioma de películas y series", "SoraStream", "https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json"},
                {"cs_def_dramacool", PLAT_CLOUDSTREAM, "Phisher Extensions Repo", "Dramacool (K/C/J-Drama)", "AsianDrama", "K-Dramas, C-Dramas, J-Dramas y programas asiáticos", "Dramacool", "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json"},
                {"cs_def_kisskh", PLAT_CLOUDSTREAM, "Phisher Extensions Repo", "KissKH (Asian Drama HD)", "AsianDrama", "K-Dramas, C-Dramas y J-Dramas subtitulados en ES/EN", "KissKH", "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json"},
                {"cs_def_doramasflix", PLAT_CLOUDSTREAM, "NubePlugins", "DoramasFlix (Sub ES)", "AsianDrama", "Doramas coreanos, chinos y japoneses en Español", "DoramasFlix", "https://raw.githubusercontent.com/MrE8065/NubePlugins/refs/heads/builds/repo.json"},
                {"cs_def_cncverse", PLAT_CLOUDSTREAM, "CNCVerse Repo", "CNCVerse Asian & Global", "Movie, Series, AsianDrama", "Colección completa Netflix/Prime/Disney+/K-Drama en HD", "CNCVerse", "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/refs/heads/builds/CNC.json"},
                {"cs_def_bilibili", PLAT_CLOUDSTREAM, "Phisher Extensions Repo", "Bilibili (Anime / Donghua)", "Anime, Donghua", "Donghua chino y anime asiático oficial HD", "Bilibili", "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json"},

                // Aniyomi / Tachiyomi active defaults
                {"an_def_mangadex", PLAT_ANIYOMI, "Keiyoushi", "MangaDex (ES / EN)", "Manga · ES/EN", "Base global de manga y manhwa sincronizada con NEXUS Manga", "MangaDex", "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.min.json"},
                {"an_def_tmo", PLAT_ANIYOMI, "Keiyoushi", "TuMangaOnline (TMO)", "Manga · ES", "El mayor catálogo de manga, manhwa y manhua en Español", "TuMangaOnline", "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.min.json"},
                {"an_def_lectormanga", PLAT_ANIYOMI, "Keiyoushi", "LectorManga (ES)", "Manga · ES", "Lectura completa de mangas y manhwas en Español", "LectorManga", "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.min.json"},
                {"an_def_inmanga", PLAT_ANIYOMI, "Keiyoushi", "InManga (ES)", "Manga · ES", "Mangas semanales en Español", "InManga", "https://raw.githubusercontent.com/keiyoushi/extensions/repo/index.min.json"},
                {"an_def_olympus", PLAT_ANIYOMI, "Yuzono · Manga Repo", "Olympus Scanlation", "Manga · ES", "Manhwas populares traducidos al Español (Solo Leveling y más)", "Olympus", "https://raw.githubusercontent.com/yuzono/manga-repo/repo/index.min.json"},
                {"an_def_jkanime", PLAT_ANIYOMI, "Yuzono · Anime Repo", "JKAnime / AnimeFLV (Aniyomi)", "Anime · ES", "Fuentes de anime sub Español listas para búsqueda cruzada", "JKAnime", "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json"},
                {"an_def_hianime", PLAT_ANIYOMI, "Yuzono · Anime Repo", "HiAnime / AnimePahe", "Anime · ALL", "Streams rápidos multi-servidor en HD", "HiAnime", "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json"},
                {"an_def_dramacool", PLAT_ANIYOMI, "Secozzi / Yuzono", "Dramacool / AsianLoad (Aniyomi)", "AsianDrama · ALL", "Catálogo Aniyomi de dramas asiáticos subtitulados", "Dramacool", "https://github.com/Secozzi/aniyomi-extensions/raw/repo/index.pb"},

                // YouTube Ad-Free Addons (Kodi / CloudStream / Aniyomi)
                {"kd:plugin.video.youtube", PLAT_KODI, "Kodi Official (anxdpanic)", "YouTube Oficial (Kodi · Sin Anuncios)", "Kodi Video · YouTube", "Addon oficial de YouTube para Kodi con canales, suscripciones y búsqueda", "YouTube", "https://github.com/anxdpanic/plugin.video.youtube"},
                {"kd:plugin.video.invidious", PLAT_KODI, "Kodi Community", "Invidious Ad-Free (Kodi)", "Kodi Video · YouTube", "Reproductor YouTube privado sin rastreadores ni anuncios", "Invidious", "https://github.com/xbmc/repo-plugins"},
                {"kd:plugin.video.tubed", PLAT_KODI, "Kodi Official Repo", "Tubed (YouTube Kodi)", "Kodi Video · YouTube", "Cliente ligero de YouTube integrado en el ecosistema Kodi", "Tubed", "https://github.com/xbmc/repo-plugins"},
                {"cs_def_youtube_piped", PLAT_CLOUDSTREAM, "Phisher / MegaRepo", "YouTube / Piped Ad-Free", "YouTube · CloudStream", "Videos, canales y directos de YouTube sin anuncios vía Piped", "YouTube", "https://raw.githubusercontent.com/phisher98/cloudstream-extensions-phisher/refs/heads/builds/repo.json"},
                {"cs_def_invidious", PLAT_CLOUDSTREAM, "CNCVerse / Community", "Invidious HD (Sin Anuncios)", "YouTube · CloudStream", "Extractor directo de YouTube en 1080p/4K sin publicidad", "Invidious", "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Cloud-Stream-Extension/refs/heads/builds/CNC.json"},
                {"an_def_youtube", PLAT_ANIYOMI, "Yuzono / Piped", "YouTube Channels (Piped)", "YouTube · ALL", "Seguimiento de canales y videos recientes de YouTube", "YouTube", "https://raw.githubusercontent.com/yuzono/anime-repo/repo/index.min.json"}
            };

            boolean changed = false;
            for (String[] d : defaults) {
                if (!ids.add(d[0])) continue;
                PlatformItem it = new PlatformItem();
                it.id = d[0];
                it.platform = d[1];
                it.repoName = d[2];
                it.name = d[3];
                it.category = d[4];
                it.description = d[5];
                it.searchQuery = d[6];
                it.sourceUrl = d[7];
                it.version = "1.0";
                it.lang = "es";
                list.add(it);
                changed = true;
            }
            if (changed) saveBookmarks(list);
        }

        if (!App.prefs.getBoolean("my_js_autoinstalled_v2", false)) {
            Warp.whenSettled(() -> App.io.execute(() -> {
                try {
                    List<RepoEntry> myRepos = forPlatform(PLAT_MANGAYOMI);
                    List<PlatformItem> items = fetchMangayomiRepos(myRepos);
                    if (items.isEmpty()) return;
                    App.prefs.edit().putBoolean("my_js_autoinstalled_v2", true).apply();
                    List<SeanimeExtensions.Extension> batch = new ArrayList<>();
                    for (int pass = 0; pass < 2; pass++) {
                        for (PlatformItem p : items) {
                            if (batch.size() >= 100) break;
                            if (!p.isJsExecutable || p.isNsfw || p.sourceUrl.isEmpty()) continue;
                            boolean esOrAll = "es".equalsIgnoreCase(p.lang) || "all".equalsIgnoreCase(p.lang) || "en".equalsIgnoreCase(p.lang);
                            if (pass == 0 && !esOrAll) continue;
                            String extId = "custom-" + ("Mangayomi · " + p.name).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
                            if (SeanimeExtensions.isInstalled(extId)) continue;
                            try {
                                SeanimeExtensions.Extension ex = installMangayomiJsExtensionInternal(p, false);
                                if (ex != null) batch.add(ex);
                            } catch (Exception ignored) { }
                        }
                    }
                    if (!batch.isEmpty()) SeanimeExtensions.mergeBatch(batch);
                } catch (Exception ignored) { }
            }));
        }

        if (!App.prefs.getBoolean("my_nuvio_autoinstalled_v1", false)) {
            Warp.whenSettled(() -> App.io.execute(() -> {
                try {
                    List<RepoEntry> nvRepos = new ArrayList<>();
                    for (RepoEntry r : forPlatform(PLAT_STREMIO)) {
                        if (r.enabled && "nuvio_manifest".equals(r.kind)) nvRepos.add(r);
                    }
                    if (nvRepos.isEmpty()) return;
                    List<PlatformItem> items = new ArrayList<>();
                    Set<String> seen = new LinkedHashSet<>();
                    parseNuvioManifestRepos(nvRepos, seen, items);
                    if (items.isEmpty()) return;
                    App.prefs.edit().putBoolean("my_nuvio_autoinstalled_v1", true).apply();

                    String[] prioritySlugs = {
                        "onlykdrama", "kisskh", "hianime", "animekai", "animepahe", "allwish", "animesalt",
                        "4khdhub", "uhdmovies", "showbox", "moviebox", "vidlink", "vidsrc", "netmirror",
                        "castle", "dooflix", "torrentio", "moviesmod", "dahmermovies", "streamflix",
                        "vixsrc", "yflix", "dramacool", "cineby", "rive", "embedsu", "vidfast", "superstream"
                    };
                    List<SeanimeExtensions.Extension> batch = new ArrayList<>();
                    for (int pass = 0; pass < 2; pass++) {
                        for (PlatformItem p : items) {
                            if (batch.size() >= 28) break;
                            if (!p.isJsExecutable || p.isNsfw || p.sourceUrl.isEmpty()) continue;
                            String low = (p.id + " " + p.name).toLowerCase(Locale.ROOT);
                            boolean prio = false;
                            for (String s : prioritySlugs) if (low.contains(s)) { prio = true; break; }
                            if (pass == 0 && !prio) continue;
                            String extId = nuvioExtId(p);
                            if (SeanimeExtensions.isInstalled(extId)) continue;
                            try {
                                SeanimeExtensions.Extension ex = installNuvioJsExtensionInternal(p, false);
                                if (ex != null) batch.add(ex);
                            } catch (Exception ignored) { }
                        }
                    }
                    if (!batch.isEmpty()) SeanimeExtensions.mergeBatch(batch);
                } catch (Exception ignored) { }
            }));
        }
    }

    // ---- Live Fetchers Per Platform (run off main thread) ----

    static List<PlatformItem> fetchItems(String platform) {
        List<RepoEntry> repos = forPlatform(platform);
        List<PlatformItem> out;
        switch (platform) {
            case PLAT_STREMIO: out = fetchStremioRepos(repos); break;
            case PLAT_SEANIME: out = fetchSeanimeRepos(repos); break;
            case PLAT_MANGAYOMI: out = fetchMangayomiRepos(repos); break;
            case PLAT_CLOUDSTREAM: out = fetchCloudStreamRepos(repos); break;
            case PLAT_ANIYOMI: out = fetchAniyomiRepos(repos); break;
            case PLAT_KODI: out = fetchKodiRepos(repos); break;
            default: out = new ArrayList<>(); break;
        }
        if (Profiles.isKidActive()) {
            out.removeIf(it -> it.isNsfw || isAdultBookmarkText(it));
        }
        return out;
    }

    private static List<PlatformItem> fetchStremioRepos(List<RepoEntry> repos) {
        List<PlatformItem> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        // Include CURATED + active repo manifest entries first
        for (StremioAddons.Preset p : StremioAddons.CURATED) {
            PlatformItem it = new PlatformItem();
            it.id = p.url;
            it.platform = PLAT_STREMIO;
            it.repoName = "NEXUS Curated";
            it.name = p.name;
            it.description = p.description;
            it.category = p.category;
            it.manifestUrl = StremioAddons.normalizeManifestUrl(p.url);
            seen.add(it.manifestUrl);
            out.add(it);
        }
        List<RepoEntry> nuvioRepos = new ArrayList<>();
        for (RepoEntry r : repos) {
            if (!r.enabled) continue;
            if ("nuvio_manifest".equals(r.kind)) {
                nuvioRepos.add(r);
            } else if ("guide".equals(r.kind) || r.url.contains("nuviosync.com")) {
                try {
                    String html = StremioAddons.httpGet(r.url, 6000, 9000);
                    Matcher m = Pattern.compile("https?://[^\\s\"'<>]+?/manifest\\.json").matcher(html);
                    while (m.find()) {
                        String u = StremioAddons.normalizeManifestUrl(m.group());
                        if (!seen.add(u)) continue;
                        PlatformItem it = new PlatformItem();
                        it.id = u;
                        it.platform = PLAT_STREMIO;
                        it.repoName = r.name;
                        it.name = guessHost(u);
                        it.description = "Compatible Nuvio / Stremio · " + u;
                        it.category = "Nuvio";
                        it.manifestUrl = u;
                        out.add(it);
                    }
                } catch (Exception ignored) { }
            } else {
                String u = StremioAddons.normalizeManifestUrl(r.url);
                if (!u.isEmpty() && seen.add(u)) {
                    PlatformItem it = new PlatformItem();
                    it.id = u;
                    it.platform = PLAT_STREMIO;
                    it.repoName = r.name;
                    it.name = r.name;
                    it.description = u;
                    it.category = "Stremio / Nuvio";
                    it.manifestUrl = u;
                    out.add(it);
                }
            }
        }
        parseNuvioManifestRepos(nuvioRepos, seen, out);
        try {
            for (StremioAddons.Preset p : StremioAddons.fetchDirectory()) {
                String u = StremioAddons.normalizeManifestUrl(p.url);
                if (!seen.add(u)) continue;
                PlatformItem it = new PlatformItem();
                it.id = u;
                it.platform = PLAT_STREMIO;
                it.repoName = "Stremio Community";
                it.name = p.name;
                it.description = p.description;
                it.category = p.category;
                it.manifestUrl = u;
                out.add(it);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static List<PlatformItem> fetchSeanimeRepos(List<RepoEntry> repos) {
        List<PlatformItem> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (RepoEntry r : repos) {
            if (!r.enabled) continue;
            if (r.url.contains("github.com/") && !r.url.contains("raw.githubusercontent.com")) {
                // GitHub tree browser for Seanime-contributions/Seanime-Providers
                try {
                    String api = githubContentsApi(r.url);
                    String raw = StremioAddons.httpGet(api, 7000, 12000);
                    JSONArray arr = new JSONArray(raw);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        String nm = o.optString("name");
                        String type = o.optString("type");
                        String htmlUrl = o.optString("html_url");
                        String dlUrl = o.optString("download_url");
                        if (nm.startsWith(".")) continue;
                        if ("dir".equals(type)) {
                            // Probe manifest inside subdir (common layout: providers/<name>/manifest.json)
                            String ownerRepo = extractGithubOwnerRepo(r.url);
                            String probeJson = "https://raw.githubusercontent.com/" + ownerRepo + "/main/" + Uri.encode(nm) + "/manifest.json";
                            PlatformItem it = new PlatformItem();
                            it.id = "sn_gh:" + nm;
                            it.platform = PLAT_SEANIME;
                            it.repoName = r.name;
                            it.name = nm;
                            it.description = "Proveedor Seanime-Contributions (" + htmlUrl + ")";
                            it.category = "GitHub Provider";
                            it.manifestUrl = probeJson;
                            it.baseUrl = htmlUrl;
                            if (seen.add(it.id)) out.add(it);
                        } else if (nm.endsWith(".json") && !"package.json".equals(nm) && !"tsconfig.json".equals(nm)) {
                            PlatformItem it = new PlatformItem();
                            it.id = "sn_gh:" + nm;
                            it.platform = PLAT_SEANIME;
                            it.repoName = r.name;
                            it.name = nm.replace(".json", "");
                            it.description = "Manifest JSON en " + r.name;
                            it.category = "Seanime JSON";
                            it.manifestUrl = dlUrl.isEmpty() ? htmlUrl : dlUrl;
                            if (seen.add(it.id)) out.add(it);
                        }
                    }
                } catch (Exception ignored) { }
            } else {
                try {
                    List<SeanimeExtensions.Extension> list = SeanimeExtensions.fetchMarketplace(r.url);
                    for (SeanimeExtensions.Extension e : list) {
                        if (!seen.add(e.id)) continue;
                        PlatformItem it = new PlatformItem();
                        it.id = e.id;
                        it.platform = PLAT_SEANIME;
                        it.repoName = r.name;
                        it.name = e.name;
                        it.description = e.description;
                        it.version = e.version;
                        it.lang = e.lang;
                        it.category = e.typeLabel();
                        it.manifestUrl = e.manifestURI;
                        it.iconUrl = e.icon;
                        it.sourceUrl = e.rawManifest;
                        out.add(it);
                    }
                } catch (Exception ignored) { }
            }
        }
        return out;
    }

    private static List<PlatformItem> fetchMangayomiRepos(List<RepoEntry> repos) {
        List<PlatformItem> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (RepoEntry r : repos) {
            if (!r.enabled) continue;
            try {
                String raw = StremioAddons.httpGet(r.url, 7000, 14000);
                if (!raw.trim().startsWith("[")) continue;
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String name = o.optString("name");
                    if (name.isEmpty()) continue;
                    int itemType = o.optInt("itemType", "anime".equals(r.kind) ? 1 : "novel".equals(r.kind) ? 2 : 0);
                    int codeLang = o.optInt("sourceCodeLanguage", 0); // 1 = JS
                    String srcUrl = o.optString("sourceCodeUrl");
                    boolean isJs = codeLang == 1 || srcUrl.toLowerCase(Locale.ROOT).endsWith(".js");
                    String key = o.optString("id", "") + ":" + name + ":" + o.optString("lang") + ":" + itemType;
                    if (!seen.add(key)) continue;
                    PlatformItem it = new PlatformItem();
                    it.id = "my:" + Math.abs(key.hashCode());
                    it.platform = PLAT_MANGAYOMI;
                    it.repoName = r.name;
                    it.name = name;
                    it.lang = o.optString("lang", "all");
                    it.version = o.optString("version", "1.0");
                    it.baseUrl = o.optString("baseUrl");
                    it.sourceUrl = srcUrl;
                    it.iconUrl = o.optString("iconUrl");
                    it.isNsfw = o.optBoolean("isNsfw", false);
                    it.isJsExecutable = isJs;
                    it.mangayomiItemType = itemType;
                    it.category = (itemType == 1 ? "Anime" : itemType == 2 ? "Novela" : "Manga")
                        + (isJs ? " · JS Nativo" : " · Dart Index");
                    it.description = (!it.baseUrl.isEmpty() ? it.baseUrl + " · " : "")
                        + "Idioma: " + it.lang.toUpperCase(Locale.ROOT) + " · v" + it.version;
                    it.searchQuery = name.replaceAll("\\s*\\(.*?\\)", "").trim();
                    out.add(it);
                }
            } catch (Exception ignored) { }
        }
        return out;
    }

    private static void parseNuvioManifestRepos(List<RepoEntry> repos, Set<String> seen, List<PlatformItem> out) {
        for (RepoEntry r : repos) {
            try {
                String raw = StremioAddons.httpGet(r.url, 7000, 14000).trim();
                JSONObject obj = new JSONObject(raw);
                JSONArray arr = obj.optJSONArray("scrapers");
                if (arr == null) arr = obj.optJSONArray("providers");
                if (arr == null) continue;
                String baseDir = r.url.contains("/") ? r.url.substring(0, r.url.lastIndexOf('/') + 1) : r.url;
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null || !o.optBoolean("enabled", true)) continue;
                    String id = o.optString("id", o.optString("name"));
                    String name = o.optString("name", id);
                    if (name.isEmpty()) continue;
                    String fn = o.optString("filename", o.optString("url"));
                    if (fn.isEmpty()) continue;
                    String rawJsUrl = fn.matches("(?i)^https?://.*") ? fn : (baseDir + fn.replaceFirst("^/+", ""));
                    String slug = id.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-");
                    if (!seen.add("nuvio:" + slug)) continue;
                    PlatformItem it = new PlatformItem();
                    it.id = "nuvio-" + slug;
                    it.platform = PLAT_STREMIO;
                    it.repoName = r.name;
                    it.name = name;
                    it.version = o.optString("version", "1.0");
                    it.description = o.optString("description", "Nuvio JS Scraper");
                    JSONArray fmts = o.optJSONArray("supportedTypes");
                    if (fmts == null) fmts = o.optJSONArray("formats");
                    it.category = "Nuvio JS" + (fmts != null && fmts.length() > 0 ? " · " + fmts.optString(0) : "");
                    it.manifestUrl = "nuvio_js";
                    it.sourceUrl = rawJsUrl;
                    it.isJsExecutable = true;
                    it.lang = o.optString("language", "all");
                    out.add(it);
                }
            } catch (Exception ignored) { }
        }
    }

    static String nuvioExtId(PlatformItem item) {
        String raw = item.id != null && item.id.startsWith("nuvio-") ? item.id : ("nuvio-" + item.name);
        return raw.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9-]+", "-").replaceAll("-+", "-");
    }

    static SeanimeExtensions.Extension installNuvioJsExtension(PlatformItem item) throws Exception {
        return installNuvioJsExtensionInternal(item, true);
    }

    private static SeanimeExtensions.Extension installNuvioJsExtensionInternal(PlatformItem item, boolean persistNow) throws Exception {
        if (item == null || item.sourceUrl.isEmpty()) throw new IOException("Sin código fuente Nuvio JS");
        String jsCode = StremioAddons.httpGet(item.sourceUrl, 10000, 18000);
        if (jsCode.trim().isEmpty()) throw new IOException("Scraper Nuvio JS vacío");
        String wrapped = "var __nuvioMeta = " + new JSONObject()
            .put("id", item.id)
            .put("name", item.name)
            .toString() + ";\n"
            + jsCode + "\n"
            + "if (typeof Provider === 'undefined') {\n"
            + "  if (module && module.exports && typeof module.exports.getStreams === 'function') var Provider = __snWrapNuvio(module.exports, __nuvioMeta);\n"
            + "  else if (typeof getStreams === 'function') var Provider = __snWrapNuvio({ getStreams: getStreams }, __nuvioMeta);\n"
            + "}\n";
        return SeanimeExtensions.installRawScriptWithId(nuvioExtId(item), "Nuvio · " + item.name, SeanimeExtensions.TYPE_ONLINESTREAM, "javascript", wrapped, persistNow);
    }

    /** Installs a JS-based Mangayomi extension directly into NEXUS OS via the MProvider compatibility shim. */
    static SeanimeExtensions.Extension installMangayomiJsExtension(PlatformItem item) throws Exception {
        return installMangayomiJsExtensionInternal(item, true);
    }

    private static SeanimeExtensions.Extension installMangayomiJsExtensionInternal(PlatformItem item, boolean persistNow) throws Exception {
        if (item == null || item.sourceUrl.isEmpty()) throw new IOException("Sin código fuente JS disponible");
        String jsCode = StremioAddons.httpGet(item.sourceUrl, 10000, 20000);
        if (jsCode.trim().isEmpty()) throw new IOException("El archivo fuente JS está vacío");
        String targetType = item.mangayomiItemType == 1 ? SeanimeExtensions.TYPE_ONLINESTREAM : SeanimeExtensions.TYPE_MANGA;
        String wrapped = "var __mySourceMeta = " + new JSONObject()
            .put("name", item.name)
            .put("lang", item.lang)
            .put("baseUrl", item.baseUrl)
            .put("isManga", item.mangayomiItemType == 0)
            .toString() + ";\n"
            + jsCode + "\n"
            + "if (typeof Provider === 'undefined' && typeof DefaultExtension === 'function') {\n"
            + "  var Provider = __snWrapMangayomi(DefaultExtension, __mySourceMeta);\n"
            + "}\n";
        return SeanimeExtensions.installRawScriptWithId(null, "Mangayomi · " + item.name, targetType, "javascript", wrapped, persistNow);
    }

    private static List<PlatformItem> fetchCloudStreamRepos(List<RepoEntry> repos) {
        List<PlatformItem> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        Set<String> visitedRepoUrls = new LinkedHashSet<>();
        for (RepoEntry r : repos) {
            if (!r.enabled) continue;
            parseCloudStreamEndpoint(r.name, r.url, 0, visitedRepoUrls, seen, out);
        }
        return out;
    }

    private static void parseCloudStreamEndpoint(String repoName, String url, int depth, Set<String> visited, Set<String> seen, List<PlatformItem> out) {
        if (depth > 2 || url == null || url.isEmpty() || !visited.add(url)) return;
        try {
            String raw = StremioAddons.httpGet(url, 6500, 13000).trim();
            if (raw.startsWith("{")) {
                JSONObject obj = new JSONObject(raw);
                String rName = obj.optString("name", repoName);
                JSONArray lists = obj.optJSONArray("pluginLists");
                for (int i = 0; lists != null && i < lists.length(); i++) {
                    parseCloudStreamEndpoint(rName, lists.optString(i), depth + 1, visited, seen, out);
                }
                JSONArray inc = obj.optJSONArray("includedRepos");
                for (int i = 0; inc != null && i < inc.length(); i++) {
                    parseCloudStreamEndpoint(rName, inc.optString(i), depth + 1, visited, seen, out);
                }
            } else if (raw.startsWith("[")) {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    String name = o.optString("name", o.optString("internalName"));
                    if (name.isEmpty()) continue;
                    String intName = o.optString("internalName", name);
                    if (!seen.add(repoName + ":" + intName)) continue;
                    PlatformItem it = new PlatformItem();
                    it.id = "cs:" + Math.abs((repoName + ":" + intName).hashCode());
                    it.platform = PLAT_CLOUDSTREAM;
                    it.repoName = repoName;
                    it.name = name;
                    it.description = o.optString("description", "");
                    it.version = String.valueOf(o.optInt("version", 1));
                    it.lang = o.optString("language", "es");
                    it.iconUrl = o.optString("iconUrl", "").replace("%size%", "128");
                    JSONArray tvTypes = o.optJSONArray("tvTypes");
                    StringBuilder cats = new StringBuilder();
                    for (int j = 0; tvTypes != null && j < tvTypes.length(); j++) {
                        if (j > 0) cats.append(", ");
                        cats.append(tvTypes.optString(j));
                    }
                    it.category = cats.length() > 0 ? cats.toString() : "Plugin CloudStream";
                    int status = o.optInt("status", 1);
                    if (it.description.isEmpty()) {
                        it.description = (status == 1 ? "Activo · " : "Beta · ") + it.category + " (" + it.lang.toUpperCase(Locale.ROOT) + ")";
                    }
                    it.sourceUrl = o.optString("repositoryUrl", url);
                    it.searchQuery = name;
                    out.add(it);
                }
            }
        } catch (Exception ignored) { }
    }

    private static List<PlatformItem> fetchAniyomiRepos(List<RepoEntry> repos) {
        List<PlatformItem> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (RepoEntry r : repos) {
            if (!r.enabled) continue;
            try {
                if (r.url.toLowerCase(Locale.ROOT).endsWith(".pb")) {
                    // Safe protobuf UTF-8 scanner (never loads/executes APK bytecode)
                    byte[] raw = readBinary(r.url, 6500, 14000);
                    extractProtobufExtensions(r, raw, seen, out);
                } else {
                    String raw = StremioAddons.httpGet(r.url, 6500, 14000).trim();
                    if (!raw.startsWith("[")) continue;
                    JSONArray arr = new JSONArray(raw);
                    boolean isAnimeRepo = "anime".equals(r.kind) || r.url.toLowerCase(Locale.ROOT).contains("anime");
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        String pkg = o.optString("pkg");
                        String name = o.optString("name", "").replaceFirst("^(Tachiyomi|Aniyomi|Mihon):\\s*", "");
                        if (name.isEmpty()) continue;
                        if (!seen.add(pkg + ":" + name)) continue;
                        PlatformItem it = new PlatformItem();
                        it.id = "an:" + Math.abs((pkg + name).hashCode());
                        it.platform = PLAT_ANIYOMI;
                        it.repoName = r.name;
                        it.name = name;
                        it.lang = o.optString("lang", "all");
                        it.version = o.optString("version", "1.0");
                        it.isNsfw = o.optInt("nsfw", 0) == 1;
                        it.category = (isAnimeRepo ? "Anime" : "Manga") + " · " + it.lang.toUpperCase(Locale.ROOT);
                        JSONArray srcs = o.optJSONArray("sources");
                        String base = "";
                        if (srcs != null && srcs.length() > 0) {
                            base = srcs.getJSONObject(0).optString("baseUrl");
                        }
                        it.baseUrl = base;
                        it.description = (!base.isEmpty() ? base + " · " : "") + "v" + it.version + " (" + pkg + ")";
                        it.sourceUrl = r.url;
                        it.searchQuery = name;
                        out.add(it);
                    }
                }
            } catch (Exception ignored) { }
        }
        return out;
    }

    /** Extracts human-readable extension records (name, baseUrl, pkg) safely from protobuf .pb indexes. */
    private static void extractProtobufExtensions(RepoEntry r, byte[] raw, Set<String> seen, List<PlatformItem> out) {
        if (raw == null || raw.length == 0) return;
        String text = new String(raw, StandardCharsets.ISO_8859_1);
        // Find packages like eu.kanade.tachiyomi.animeextension.es.animeflv alongside nearby URLs
        Matcher m = Pattern.compile("(eu\\.kanade\\.tachiyomi\\.(?:anime)?extension\\.[a-z0-9_.]+)").matcher(text);
        while (m.find() && out.size() < 200) {
            String pkg = m.group(1);
            if (!seen.add(pkg)) continue;
            String[] parts = pkg.split("\\.");
            String slug = parts.length > 0 ? parts[parts.length - 1] : pkg;
            String lang = parts.length > 1 ? parts[parts.length - 2] : "all";
            PlatformItem it = new PlatformItem();
            it.id = "an_pb:" + pkg;
            it.platform = PLAT_ANIYOMI;
            it.repoName = r.name;
            it.name = Character.toUpperCase(slug.charAt(0)) + slug.substring(1);
            it.lang = lang;
            it.category = (pkg.contains("animeextension") ? "Anime" : "Manga") + " · .pb · " + lang.toUpperCase(Locale.ROOT);
            it.description = "Índice .pb verificado (" + pkg + ")";
            it.sourceUrl = r.url;
            it.searchQuery = it.name;
            out.add(it);
        }
    }

    private static List<PlatformItem> fetchKodiRepos(List<RepoEntry> repos) {
        List<PlatformItem> out = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (RepoEntry r : repos) {
            if (!r.enabled) continue;
            try {
                if (r.url.contains("github.com/") && !r.url.contains("raw.githubusercontent.com")) {
                    String api = githubContentsApi(r.url);
                    String raw = StremioAddons.httpGet(api, 7000, 12000);
                    JSONArray arr = new JSONArray(raw);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        String nm = o.optString("name");
                        if (nm.startsWith(".") || !"dir".equals(o.optString("type"))) continue;
                        if (!seen.add("kd:" + nm)) continue;
                        PlatformItem it = new PlatformItem();
                        it.id = "kd:" + nm;
                        it.platform = PLAT_KODI;
                        it.repoName = r.name;
                        it.name = nm;
                        it.category = nm.contains("video") ? "Kodi Video" : nm.contains("audio") ? "Kodi Audio" : "Kodi Plugin";
                        it.description = o.optString("html_url");
                        it.sourceUrl = o.optString("html_url");
                        it.searchQuery = nm.replace("plugin.video.", "").replace('.', ' ');
                        out.add(it);
                    }
                } else {
                    String base = r.url.replaceAll("/+$", "");
                    String[] xmlCandidates = {base + "/addons.xml", base + "/repo/addons.xml", base + "/zips/addons.xml"};
                    boolean parsedXml = false;
                    for (String cand : xmlCandidates) {
                        try {
                            String xml = StremioAddons.httpGet(cand, 5000, 10000);
                            if (!xml.contains("<addon")) continue;
                            Matcher m = Pattern.compile("<addon\\s+id=\"([^\"]+)\"\\s+name=\"([^\"]+)\"(?:\\s+version=\"([^\"]+)\")?").matcher(xml);
                            while (m.find() && out.size() < 250) {
                                String id = m.group(1), nm = m.group(2), ver = m.group(3);
                                if (!seen.add(id)) continue;
                                PlatformItem it = new PlatformItem();
                                it.id = "kd_xml:" + id;
                                it.platform = PLAT_KODI;
                                it.repoName = r.name;
                                it.name = nm;
                                it.version = ver == null ? "1.0" : ver;
                                it.category = id.startsWith("plugin.video") ? "Kodi Video" : "Kodi Addon";
                                it.description = id + " · v" + it.version;
                                it.sourceUrl = cand;
                                it.searchQuery = nm;
                                out.add(it);
                            }
                            if (m.reset().find()) { parsedXml = true; break; }
                        } catch (Exception ignored) { }
                    }
                    if (!parsedXml) {
                        String html = StremioAddons.httpGet(r.url, 6000, 10000);
                        Matcher lm = Pattern.compile("<a[^>]+href=[\"']([^\"'#?]+)[\"'][^>]*>([^<]+)</a>", Pattern.CASE_INSENSITIVE).matcher(html);
                        while (lm.find() && out.size() < 180) {
                            String href = lm.group(1).trim(), label = lm.group(2).trim();
                            if (href.isEmpty() || href.equals("../") || href.startsWith("/") || label.equalsIgnoreCase("Parent Directory")) continue;
                            String clean = label.replaceAll("/$", "");
                            if (!seen.add(r.id + ":" + clean)) continue;
                            PlatformItem it = new PlatformItem();
                            it.id = "kd_dir:" + Math.abs((r.url + clean).hashCode());
                            it.platform = PLAT_KODI;
                            it.repoName = r.name;
                            it.name = clean;
                            it.category = href.endsWith(".zip") ? "Kodi Repo ZIP" : "Kodi Directorio";
                            it.description = base + "/" + href;
                            it.sourceUrl = base + "/" + href;
                            it.searchQuery = clean.replace(".zip", "");
                            out.add(it);
                        }
                    }
                }
            } catch (Exception ignored) { }
        }
        return out;
    }

    private static byte[] readBinary(String url, int cMs, int rMs) throws IOException {
        try (InputStream in = Warp.openPublic(url, cMs, rMs);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static String extractGithubOwnerRepo(String url) {
        String u = url.replaceFirst("^https?://github\\.com/", "").replaceAll("/+$", "");
        String[] parts = u.split("/");
        if (parts.length >= 2) return parts[0] + "/" + parts[1];
        return u;
    }

    private static String githubContentsApi(String url) {
        String ownerRepo = extractGithubOwnerRepo(url);
        return "https://api.github.com/repos/" + ownerRepo + "/contents/";
    }

    private static String guessHost(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h == null || h.isEmpty() ? url : h;
        } catch (Exception e) {
            return url;
        }
    }
}
