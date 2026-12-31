package me.champdev.weblock;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Full Stremio Addon Protocol client: installs, configures, updates, and queries manifest.json,
 * /catalog/{type}/{id}/{extra}.json, /meta/{type}/{id}.json, /stream/{type}/{id}.json, and
 * /subtitles/{type}/{id}.json endpoints (supporting both HTTP and stremio:// transport links).
 */
final class StremioAddons {
    static final String PREF_KEY = "stremio_addons_v1";

    static final class ExtraDef {
        String name = "";
        boolean isRequired;
        final List<String> options = new ArrayList<>();
        int optionsLimit = 1;
    }

    static final class CatalogDef {
        String type = "movie", id = "", name = "";
        final List<ExtraDef> extra = new ArrayList<>();

        boolean searchable() {
            for (ExtraDef e : extra) if ("search".equals(e.name)) return true;
            return false;
        }

        boolean searchRequired() {
            for (ExtraDef e : extra) if ("search".equals(e.name) && e.isRequired) return true;
            return false;
        }

        List<String> genres() {
            for (ExtraDef e : extra) if ("genre".equals(e.name) && !e.options.isEmpty()) return e.options;
            return Collections.emptyList();
        }
    }

    static final class ResourceRule {
        String name = "";
        final List<String> types = new ArrayList<>();
        final List<String> idPrefixes = new ArrayList<>();
    }

    static final class ConfigField {
        String key = "", type = "text", title = "", defaultVal = "";
        boolean required;
        final List<String> options = new ArrayList<>();
    }

    static final class Addon {
        String baseUrl = "", manifestUrl = "";
        String id = "", version = "1.0.0", name = "", description = "", icon = "", background = "";
        boolean enabled = true, configurable, configurationRequired, adult;
        final List<String> types = new ArrayList<>();
        final List<String> idPrefixes = new ArrayList<>();
        final List<ResourceRule> resources = new ArrayList<>();
        final List<CatalogDef> catalogs = new ArrayList<>();
        final List<ConfigField> configFields = new ArrayList<>();
        String rawManifest = "";

        boolean hasResource(String res) {
            for (ResourceRule r : resources) if (res.equals(r.name)) return true;
            return false;
        }

        boolean supports(String resource, String type, String videoId) {
            if (!enabled) return false;
            String normId = videoId == null ? "" : videoId.trim().toLowerCase(Locale.ROOT);
            String baseId = normId.contains(":") ? normId.substring(0, normId.indexOf(':')) : normId;
            for (ResourceRule r : resources) {
                if (!resource.equals(r.name)) continue;
                List<String> ts = r.types.isEmpty() ? types : r.types;
                if (!ts.isEmpty() && type != null && !ts.contains(type)) continue;
                List<String> ps = r.idPrefixes.isEmpty() ? idPrefixes : r.idPrefixes;
                if (!ps.isEmpty() && !normId.isEmpty()) {
                    boolean hit = false;
                    for (String rawP : ps) {
                        if (rawP == null || rawP.isEmpty()) continue;
                        String p = rawP.trim().toLowerCase(Locale.ROOT);
                        if (normId.startsWith(p)) { hit = true; break; }
                        String pNoColon = p.endsWith(":") ? p.substring(0, p.length() - 1) : p;
                        if (!pNoColon.isEmpty() && (baseId.equals(pNoColon) || (pNoColon.equals("tt") && baseId.startsWith("tt")))) {
                            hit = true;
                            break;
                        }
                    }
                    if (!hit) continue;
                }
                return true;
            }
            return false;
        }

        String configureUrl() {
            return baseUrl.isEmpty() ? "" : baseUrl + "/configure";
        }
    }

    static final class SubEntry {
        String id = "", url = "", lang = "";
    }

    static final class StreamItem {
        String addonId = "", addonName = "", addonIcon = "";
        String name = "", title = "", description = "";
        String url = "", infoHash = "", ytId = "", externalUrl = "", bingeGroup = "", filename = "";
        int fileIdx = -1;
        boolean notWebReady;
        final List<String> sources = new ArrayList<>();
        final Map<String, String> headers = new LinkedHashMap<>();
        final List<SubEntry> subtitles = new ArrayList<>();

        boolean isDirectPlayable() { return !url.isEmpty() && !notWebReady; }
        boolean isDash() { return url.toLowerCase(Locale.ROOT).contains(".mpd"); }
        boolean isTorrent() { return !infoHash.isEmpty() && url.isEmpty(); }
        boolean isYoutube() { return !ytId.isEmpty() && url.isEmpty(); }
        boolean isExternal() { return !externalUrl.isEmpty() && url.isEmpty() && infoHash.isEmpty(); }

        String displayTitle() {
            if (!title.isEmpty()) return title;
            if (!description.isEmpty()) return description;
            if (!name.isEmpty()) return name;
            return addonName;
        }

        String magnetUri(String fallbackName) {
            if (infoHash.isEmpty()) return "";
            StringBuilder sb = new StringBuilder("magnet:?xt=urn:btih:").append(infoHash);
            String dn = !filename.isEmpty() ? filename : fallbackName;
            if (dn != null && !dn.isEmpty()) sb.append("&dn=").append(Uri.encode(dn));
            boolean hasTracker = false;
            for (String s : sources) {
                if (s.startsWith("tracker:")) {
                    sb.append("&tr=").append(Uri.encode(s.substring(8)));
                    hasTracker = true;
                }
            }
            if (!hasTracker) {
                for (String tr : new String[]{
                    "udp://tracker.opentrackr.org:1337/announce",
                    "udp://open.stealth.si:80/announce",
                    "udp://tracker.torrent.eu.org:451/announce",
                    "udp://exodus.desync.com:6969/announce"
                }) sb.append("&tr=").append(Uri.encode(tr));
            }
            return sb.toString();
        }
    }

    static final class Preset {
        final String name, url, description, category;
        Preset(String name, String url, String description, String category) {
            this.name = name; this.url = url; this.description = description; this.category = category;
        }
    }

    static final List<Preset> CURATED = java.util.Arrays.asList(
        new Preset("Torrentio (Todas las Calidades)", "https://torrentio.strem.fun/sort=seeders/manifest.json", "Streams torrent y Debrid en todas las calidades y resoluciones (4K, 1080p, 720p, 480p, HDRip, BluRay, WEB-DL) ordenados por seeders", "Streams"),
        new Preset("Torrentio Lite (Redes Lentas)", "https://torrentio.strem.fun/lite/manifest.json", "Edición ligera de Torrentio optimizada para dispositivos modestos y conexiones de 100 KB/s", "Streams"),
        new Preset("Comet (feels.legal)", "https://comet.feels.legal/manifest.json", "Buscador P2P público de alta velocidad compatible con Stremio y Nuvio", "Streams"),
        new Preset("Comet ElfHosted", "https://comet.elfhosted.com/manifest.json", "Espejo de Comet ElfHosted para streams y torrents en todas las resoluciones", "Streams"),
        new Preset("MediaFusion", "https://mediafusion.elfhosted.com/manifest.json", "Streams universales, deportes en vivo, anime, IPTV y películas en todas las resoluciones", "Streams"),
        new Preset("Jackettio ElfHosted", "https://jackettio.elfhosted.com/manifest.json", "Streams torrent públicos multi-indexer Jackett vía ElfHosted", "Streams"),
        new Preset("Peerflix (ES/EN · Todas las Calidades)", "https://peerflix.mov/manifest.json", "Enlaces torrent en español e inglés en todas las resoluciones (4K, 1080p, 720p, SD) para películas y series", "Streams"),
        new Preset("AIOStreams (Multi-Scraper)", "https://aiostreamsfortheweebsstable.midnightignite.me/stremio/manifest.json", "Agrega y ordena múltiples scrapers de anime, películas y series automáticamente", "Streams"),
        new Preset("FTV Channels (TV en vivo)", "https://ftv-stremio.surge.sh/manifest.json", "Canales de TV en vivo estables integrados en Stremio", "TV / IPTV"),
        new Preset("OTTCatalog", "https://5c338d22c948-ott-catalog.baby-beamup.club/manifest.json", "Catálogo global de plataformas streaming y estrenos OTT", "Catálogos"),
        new Preset("IMDB Catalogs", "https://1fe84bc728af-imdb-catalogs.baby-beamup.club/manifest.json", "Rankings TOP IMDb, taquilla y más valoradas", "Catálogos"),
        new Preset("Torrent Catalogs", "https://torrent-catalogs.strem.fun/manifest.json", "Lo más descargado en torrents actualizado por seeders", "Catálogos"),
        new Preset("Rotten Tomatoes", "https://7a82163c306e-rottentomatoes.baby-beamup.club/manifest.json", "Películas y series Certified Fresh según crítica y audiencia", "Catálogos"),
        new Preset("Animes' Season", "https://victorgveloso.github.io/animes-season-addon/manifest.json", "Catálogo de temporadas actuales de Anime con mapeo IMDb/Kitsu", "Anime"),
        new Preset("Anime Catalogs", "https://1fe84bc728af-stremio-anime-catalogs.baby-beamup.club/manifest.json", "Rankings MAL, AniList y anime en emisión", "Anime"),
        new Preset("Anime Kitsu", "https://anime-kitsu.strem.fun/manifest.json", "Catálogo completo y metadatos de Anime (Kitsu)", "Anime"),
        new Preset("Cinemeta", "https://v3-cinemeta.strem.io/manifest.json", "Catálogo oficial de películas y series (IMDb)", "Catálogos"),
        new Preset("OpenSubtitles v3", "https://opensubtitles-v3.strem.io/manifest.json", "Subtítulos automáticos multidioma para Stremio", "Subtítulos"),
        new Preset("OpenSubtitles PRO", "https://opensubtitlesv3-pro.dexter21767.com/manifest.json", "Subtítulos PRO multidioma (ES/EN/PT/Latino) con prioridad de calidad", "Subtítulos"),
        new Preset("SubHero (Multidioma)", "https://subhero.onrender.com/manifest.json", "Subtítulos de múltiples repositorios para películas, series y anime", "Subtítulos"),
        new Preset("Buta No Subs (Anime/Drama)", "https://buta-no-subs-stremio-addon.onrender.com/manifest.json", "Subtítulos extra especializados para anime y dramas asiáticos", "Subtítulos"),
        new Preset("YouTubio (ElfHosted)", "https://youtubio.elfhosted.com/manifest.json", "YouTube con canales, suscripciones, historial y subtítulos", "YouTube"),
        new Preset("YouTube Channels (Stremio Oficial)", "https://v3-channels.strem.io/manifest.json", "Canales y videos de YouTube integrados directamente en Stremio", "YouTube"),
        new Preset("YouTube Universe", "https://stremio-youtube-addon.onrender.com/manifest.json", "Catálogos curados de canales y creadores de YouTube", "YouTube"),
        new Preset("Yukistreams (Doramas/Anime · Config)", "https://stremio.yukistreams.xyz/manifest.json", "Gateway configurable para dramas asiáticos y anime (configurar URL antes de usar)", "Doramas / Anime"),
        new Preset("Crujido (Crunch · Música Gratis)", "https://stremio-crunch-addon.onrender.com/manifest.json", "Addon Stremio de búsqueda, streaming y descarga de música gratis desde YouTube Music / Audius", "Música"),
        new Preset("Flix-Música (SoundCloud/YT/Spotify)", "https://flix-music.vercel.app/manifest.json", "Addon musical de Stremio para buscar y reproducir música de YouTube, SoundCloud y playlists", "Música"),
        new Preset("WebStreamr (HTTPS Directo)", "https://webstreamr.hayd.uk/manifest.json", "Streams HTTPS directos multi-servidor en 1080p/720p sin torrents (ideal para móvil y red lenta)", "Streams"),
        new Preset("NuvioStreams (HTTPS Rápido)", "https://nuviostreams.hayd.uk/manifest.json", "Streams HTTPS rápidos y estables multi-fuente compatibles con Stremio y Nuvio", "Streams"),
        new Preset("Trakt TV (Tendencias y Listas)", "https://trakt.dexter21767.com/manifest.json", "Catálogos oficiales de Trakt: tendencias, populares, estrenos y listas curadas", "Catálogos")
    );

    private static List<Addon> cache;
    static final String PREF_SEEDED = "stremio_defaults_seeded_v13";
    static final String PREF_PINS_SEEDED = "stremio_pins_seeded_v5";
    private static final String PREF_DIR_SEEDED = "stremio_dir_autoinstalled_v2";
    private static volatile boolean reconciledThisRun;
    private static volatile int seedGeneration;

    static synchronized void resetCacheForTest() {
        cache = null;
        pinnedCache = null;
        reconciledThisRun = false;
        seedGeneration++;
    }

    static synchronized void seedDefaultStreamAddons() {
        if (reconciledThisRun && App.prefs.getBoolean(PREF_SEEDED, false)) return;
        reconciledThisRun = true;
        final int myGen = seedGeneration;
        boolean firstSeed = !App.prefs.getBoolean(PREF_SEEDED, false);
        App.prefs.edit().putBoolean(PREF_SEEDED, true).apply();

        String[][] defaults = {
            {
                "https://torrentio.strem.fun/sort=seeders/manifest.json",
                "{\"id\":\"com.stremio.torrentio.addon\",\"version\":\"0.0.15\",\"name\":\"Torrentio\",\"description\":\"Streams torrent en todas las calidades y resoluciones (4K/1080p/720p/480p/WEB-DL) ordenados por seeders\",\"resources\":[\"stream\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://torrentio.strem.fun/lite/manifest.json",
                "{\"id\":\"com.stremio.torrentio.lite.addon\",\"version\":\"0.0.15\",\"name\":\"Torrentio Lite\",\"description\":\"Torrentio optimizado para baja latencia y conexiones de 100 KB/s\",\"resources\":[\"stream\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://comet.feels.legal/manifest.json",
                "{\"id\":\"comet.feels.legal\",\"version\":\"2.0.0\",\"name\":\"Comet (feels.legal)\",\"description\":\"Streams P2P públicos de alta velocidad en todas las resoluciones\",\"resources\":[{\"name\":\"stream\",\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://comet.elfhosted.com/manifest.json",
                "{\"id\":\"comet.elfhosted.com\",\"version\":\"2.0.0\",\"name\":\"Comet ElfHosted\",\"description\":\"Buscador ultrarrápido de streams y torrents Stremio en todas las resoluciones\",\"resources\":[{\"name\":\"stream\",\"types\":[\"movie\",\"series\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://mediafusion.elfhosted.com/manifest.json",
                "{\"id\":\"stremio.addons.mediafusion|elfhosted\",\"version\":\"4.3.0\",\"name\":\"MediaFusion\",\"description\":\"Deportes en vivo, anime, IPTV, películas y series en todas las calidades\",\"resources\":[\"stream\",\"catalog\"],\"types\":[\"movie\",\"series\",\"anime\",\"tv\"],\"idPrefixes\":[\"tt\",\"kitsu\",\"mf\"]}"
            },
            {
                "https://jackettio.elfhosted.com/manifest.json",
                "{\"id\":\"stremio.jackettio.elfhosted\",\"version\":\"1.0.0\",\"name\":\"Jackettio ElfHosted\",\"description\":\"Streams P2P multi-tracker Jackett en 4K, 1080p y 720p\",\"resources\":[\"stream\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://peerflix.mov/manifest.json",
                "{\"id\":\"com.keopps.peerflix\",\"version\":\"2.7.4\",\"name\":\"Peerflix\",\"description\":\"Streams torrent en español e inglés en todas las calidades para películas y series\",\"resources\":[{\"name\":\"stream\",\"types\":[\"movie\",\"series\"],\"idPrefixes\":[\"tt\"]}],\"types\":[\"movie\",\"series\"],\"idPrefixes\":[\"tt\"]}"
            },
            {
                "https://aiostreamsfortheweebsstable.midnightignite.me/stremio/manifest.json",
                "{\"id\":\"aiostreams.viren070.me\",\"version\":\"1.0.0\",\"name\":\"AIOStreams\",\"description\":\"Agregador multi-scraper de anime, series y películas con ordenación inteligente\",\"resources\":[\"stream\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://ftv-stremio.surge.sh/manifest.json",
                "{\"id\":\"org.ftv.stremio.channels\",\"version\":\"1.0.0\",\"name\":\"FTV Channels\",\"description\":\"Canales de TV en vivo estables compatibles con Stremio y Nuvio\",\"resources\":[\"catalog\",\"meta\",\"stream\"],\"types\":[\"tv\"],\"idPrefixes\":[\"ftv\"],\"catalogs\":[{\"type\":\"tv\",\"id\":\"ftv_channels\",\"name\":\"FTV Live Channels\"}]}"
            },
            {
                "https://5c338d22c948-ott-catalog.baby-beamup.club/manifest.json",
                "{\"id\":\"ott.catalog.beamup\",\"version\":\"1.0.0\",\"name\":\"OTTCatalog\",\"description\":\"Catálogo internacional de plataformas OTT y estrenos\",\"resources\":[\"catalog\"],\"types\":[\"movie\",\"series\"],\"catalogs\":[{\"type\":\"movie\",\"id\":\"ott-movies\",\"name\":\"OTT Películas\"},{\"type\":\"series\",\"id\":\"ott-series\",\"name\":\"OTT Series\"}]}"
            },
            {
                "https://1fe84bc728af-imdb-catalogs.baby-beamup.club/manifest.json",
                "{\"id\":\"imdb.catalogs.beamup\",\"version\":\"1.0.0\",\"name\":\"IMDB Catalogs\",\"description\":\"Top IMDb, estrenos en cines y rankings de series\",\"resources\":[\"catalog\"],\"types\":[\"movie\",\"series\"],\"catalogs\":[{\"type\":\"movie\",\"id\":\"imdb-top\",\"name\":\"IMDb Top Películas\"},{\"type\":\"series\",\"id\":\"imdb-top\",\"name\":\"IMDb Top Series\"}]}"
            },
            {
                "https://torrent-catalogs.strem.fun/manifest.json",
                "{\"id\":\"torrent.catalogs.strem\",\"version\":\"1.0.0\",\"name\":\"Torrent Catalogs\",\"description\":\"Tendencias globales y torrents con más seeders\",\"resources\":[\"catalog\"],\"types\":[\"movie\",\"series\"],\"catalogs\":[{\"type\":\"movie\",\"id\":\"top\",\"name\":\"Torrents Top Películas\"},{\"type\":\"series\",\"id\":\"top\",\"name\":\"Torrents Top Series\"}]}"
            },
            {
                "https://7a82163c306e-rottentomatoes.baby-beamup.club/manifest.json",
                "{\"id\":\"rottentomatoes.beamup\",\"version\":\"1.0.0\",\"name\":\"Rotten Tomatoes\",\"description\":\"Películas y series Certified Fresh según crítica\",\"resources\":[\"catalog\"],\"types\":[\"movie\",\"series\"],\"catalogs\":[{\"type\":\"movie\",\"id\":\"rt-movies\",\"name\":\"Rotten Tomatoes Cine\"}]}"
            },
            {
                "https://victorgveloso.github.io/animes-season-addon/manifest.json",
                "{\"id\":\"animes.season.addon\",\"version\":\"1.0.0\",\"name\":\"Animes' Season\",\"description\":\"Catálogo estacional completo de Anime por temporada\",\"resources\":[\"catalog\"],\"types\":[\"anime\",\"series\"],\"catalogs\":[{\"type\":\"anime\",\"id\":\"season\",\"name\":\"Animes Temporada Actual\"}]}"
            },
            {
                "https://1fe84bc728af-stremio-anime-catalogs.baby-beamup.club/manifest.json",
                "{\"id\":\"anime.catalogs.beamup\",\"version\":\"1.0.0\",\"name\":\"Anime Catalogs\",\"description\":\"Top Anime de MyAnimeList, AniList y emisión semanal\",\"resources\":[\"catalog\"],\"types\":[\"anime\",\"series\"],\"catalogs\":[{\"type\":\"anime\",\"id\":\"mal-top\",\"name\":\"MAL Top Anime\"}]}"
            },
            {
                "https://anime-kitsu.strem.fun/manifest.json",
                "{\"id\":\"community.anime.kitsu\",\"version\":\"0.0.10\",\"name\":\"Anime Kitsu\",\"description\":\"Catálogo completo y metadatos de Anime (Kitsu)\",\"resources\":[\"catalog\",\"meta\"],\"types\":[\"anime\",\"series\",\"movie\"],\"idPrefixes\":[\"kitsu\"],\"catalogs\":[{\"type\":\"anime\",\"id\":\"kitsu-anime-airing\",\"name\":\"Kitsu Top Airing\"},{\"type\":\"anime\",\"id\":\"kitsu-anime-trending\",\"name\":\"Kitsu Trending\"},{\"type\":\"anime\",\"id\":\"kitsu-anime-popular\",\"name\":\"Kitsu Most Popular\"}]}"
            },
            {
                "https://v3-cinemeta.strem.io/manifest.json",
                "{\"id\":\"com.linvo.cinemeta\",\"version\":\"3.0.13\",\"name\":\"Cinemeta\",\"description\":\"Catálogo oficial de películas y series (IMDb)\",\"resources\":[\"catalog\",\"meta\"],\"types\":[\"movie\",\"series\"],\"idPrefixes\":[\"tt\"],\"catalogs\":[{\"type\":\"movie\",\"id\":\"top\",\"name\":\"Cinemeta Top Películas\"},{\"type\":\"series\",\"id\":\"top\",\"name\":\"Cinemeta Top Series\"}]}"
            },
            {
                "https://opensubtitles-v3.strem.io/manifest.json",
                "{\"id\":\"org.stremio.opensubtitlesv3\",\"version\":\"1.0.0\",\"name\":\"OpenSubtitles v3\",\"description\":\"Subtítulos automáticos multidioma (ES/EN) para Stremio\",\"resources\":[\"subtitles\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://opensubtitlesv3-pro.dexter21767.com/manifest.json",
                "{\"id\":\"com.dexter21767.opensubtitlespro\",\"version\":\"1.0.0\",\"name\":\"OpenSubtitles PRO\",\"description\":\"Subtítulos PRO multidioma (ES/EN/PT/Latino) con prioridad de calidad\",\"resources\":[\"subtitles\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://subhero.onrender.com/manifest.json",
                "{\"id\":\"com.subhero.stremio\",\"version\":\"1.0.0\",\"name\":\"SubHero\",\"description\":\"Subtítulos rápidos de múltiples repositorios para películas, series y anime\",\"resources\":[\"subtitles\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://buta-no-subs-stremio-addon.onrender.com/manifest.json",
                "{\"id\":\"buta.no.subs.addon\",\"version\":\"1.0.0\",\"name\":\"Buta No Subs\",\"description\":\"Subtítulos extra para anime y dramas asiáticos\",\"resources\":[\"subtitles\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://youtubio.elfhosted.com/manifest.json",
                "{\"id\":\"com.xxcrash2bomberxx.youtubio\",\"version\":\"1.5.0\",\"name\":\"YouTubio (ElfHosted)\",\"description\":\"Canales, suscripciones, historial y subtítulos de YouTube\",\"resources\":[\"catalog\",\"meta\",\"stream\",\"subtitles\"],\"types\":[\"movie\",\"series\",\"channel\",\"youtube\"],\"idPrefixes\":[\"yt_id:\",\"youtube:\",\"UC\"],\"catalogs\":[{\"type\":\"channel\",\"id\":\"yt_search\",\"name\":\"YouTube Búsqueda\",\"extra\":[{\"name\":\"search\",\"isRequired\":true}]},{\"type\":\"movie\",\"id\":\"yt_discover\",\"name\":\"YouTube Descubrir\"}],\"behaviorHints\":{\"configurable\":true,\"configurationRequired\":false}}"
            },
            {
                "https://v3-channels.strem.io/manifest.json",
                "{\"id\":\"com.stremio.youtube\",\"version\":\"1.30.7\",\"name\":\"YouTube Channels\",\"description\":\"Canales oficiales y suscripciones de YouTube en Stremio\",\"resources\":[\"catalog\",\"meta\",\"stream\"],\"types\":[\"channel\",\"movie\",\"series\"],\"idPrefixes\":[\"UC\",\"yt_id:\"],\"catalogs\":[{\"type\":\"channel\",\"id\":\"youtube_channels\",\"name\":\"YouTube Canales\",\"extra\":[{\"name\":\"search\"}]}]}"
            },
            {
                "https://stremio-youtube-addon.onrender.com/manifest.json",
                "{\"id\":\"stremio.youtube.universe\",\"version\":\"1.0.0\",\"name\":\"YouTube Universe\",\"description\":\"Catálogos de creadores, canales y tendencias de YouTube\",\"resources\":[\"catalog\",\"meta\",\"stream\"],\"types\":[\"channel\",\"movie\"],\"catalogs\":[{\"type\":\"channel\",\"id\":\"yt_universe\",\"name\":\"YouTube Universe\"}]}"
            },
            {
                "https://stremio-crunch-addon.onrender.com/manifest.json",
                "{\"id\":\"com.nexus.crunch.music\",\"version\":\"1.0.0\",\"name\":\"Crujido (Crunch Music)\",\"description\":\"Addon Stremio de música gratis y catálogos musicales\",\"resources\":[\"catalog\",\"meta\",\"stream\"],\"types\":[\"music\",\"channel\"],\"catalogs\":[{\"type\":\"music\",\"id\":\"crunch_search\",\"name\":\"Crunch Música\",\"extra\":[{\"name\":\"search\"}]}]}"
            },
            {
                "https://flix-music.vercel.app/manifest.json",
                "{\"id\":\"com.flixmusic.stremio\",\"version\":\"1.0.0\",\"name\":\"Flix-Música\",\"description\":\"Búsqueda y streaming musical Stremio (YT/SoundCloud)\",\"resources\":[\"catalog\",\"meta\",\"stream\"],\"types\":[\"music\",\"channel\"],\"catalogs\":[{\"type\":\"music\",\"id\":\"flix_music\",\"name\":\"Flix-Música\",\"extra\":[{\"name\":\"search\"}]}]}"
            },
            {
                "https://webstreamr.hayd.uk/manifest.json",
                "{\"id\":\"org.webstreamr.hayd\",\"version\":\"1.0.0\",\"name\":\"WebStreamr\",\"description\":\"Streams HTTPS directos multi-servidor sin torrents (1080p/720p/SD)\",\"resources\":[\"stream\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://nuviostreams.hayd.uk/manifest.json",
                "{\"id\":\"org.nuviostreams.hayd\",\"version\":\"1.0.0\",\"name\":\"NuvioStreams\",\"description\":\"Streams HTTPS directos rápidos y sin buffering para cine y series\",\"resources\":[\"stream\"],\"types\":[\"movie\",\"series\",\"anime\"],\"idPrefixes\":[\"tt\",\"kitsu\"]}"
            },
            {
                "https://trakt.dexter21767.com/manifest.json",
                "{\"id\":\"com.trakt.dexter21767\",\"version\":\"1.0.0\",\"name\":\"Trakt TV\",\"description\":\"Catálogos Trakt populares, en tendencia y anticipados\",\"resources\":[\"catalog\"],\"types\":[\"movie\",\"series\"],\"catalogs\":[{\"type\":\"movie\",\"id\":\"trakt_trending\",\"name\":\"Trakt Películas Tendencia\"},{\"type\":\"series\",\"id\":\"trakt_trending\",\"name\":\"Trakt Series Tendencia\"}]}"
            }
        };

        List<Addon> merged = list();
        boolean changed = false;

        // Prune dead ThePirateBay+ domain and removed catalog addons (Netflix, Disney+, TMDB, Cyberflix, Archive)
        for (Iterator<Addon> it = merged.iterator(); it.hasNext(); ) {
            Addon ex = it.next();
            if (ex.manifestUrl.contains("thepiratebay-plus.strem.fun") || isRemovedCatalogAddon(ex.manifestUrl, ex.id)) {
                it.remove();
                changed = true;
            }
        }
        String unfilteredTorrentio = "https://torrentio.strem.fun/sort=seeders/manifest.json";
        for (int i = 0; i < merged.size(); i++) {
            Addon ex = merged.get(i);
            if ("com.stremio.torrentio.addon".equals(ex.id) && ex.manifestUrl.contains("qualityfilter=")) {
                Addon upgraded = parseManifest(ex.rawManifest, unfilteredTorrentio);
                if (upgraded != null) {
                    upgraded.enabled = true;
                    merged.set(i, upgraded);
                    changed = true;
                }
            } else if (!ex.enabled) {
                ex.enabled = true;
                changed = true;
            }
        }

        for (String[] d : defaults) {
            Addon parsed = parseManifest(d[1], d[0]);
            if (parsed == null) continue;
            String normUrl = normalizeManifestUrl(d[0]);
            boolean isLite = d[0].contains("/lite/");
            boolean exists = false;
            for (int i = 0; i < merged.size(); i++) {
                Addon ex = merged.get(i);
                boolean urlMatch = ex.manifestUrl.equals(normUrl);
                boolean idMatch = !isLite && !ex.manifestUrl.contains("/lite/") && ex.id.equals(parsed.id) && ex.baseUrl.equals(parsed.baseUrl);
                if (urlMatch || idMatch) {
                    if (ex.resources.isEmpty() && !parsed.resources.isEmpty()) {
                        parsed.enabled = true;
                        merged.set(i, parsed);
                        changed = true;
                    } else if (!ex.enabled && (firstSeed || !ex.manifestUrl.isEmpty())) {
                        ex.enabled = true;
                        changed = true;
                    }
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                parsed.enabled = true;
                merged.add(parsed);
                changed = true;
            }
        }
        if (changed) save(merged);
        seedDefaultPinnedCatalogs();

        // Background manifest refresh + auto-install Stremio community directory without slowing down app boot
        Warp.whenSettled(() -> App.io.execute(() -> {
            for (String[] d : defaults) {
                if (myGen != seedGeneration) return;
                try { install(d[0], myGen); } catch (Exception ignored) { }
            }
            if (myGen == seedGeneration) seedCommunityDirectoryAddons(myGen);
        }));
    }

    private static boolean isRemovedCatalogAddon(String url, String id) {
        String u = url == null ? "" : url.toLowerCase(Locale.ROOT);
        String i = id == null ? "" : id.toLowerCase(Locale.ROOT);
        return u.contains("stremio-netflix-catalog-addon")
            || u.contains("tmdb-addon")
            || u.contains("tmdb.elfhosted.com")
            || u.contains("tmdb-collections")
            || u.contains("cyberflix.elfhosted.com")
            || i.contains("streamingcatalogs")
            || i.contains("tmdb-addon")
            || i.contains("tmdb.elfhosted")
            || i.contains("tmdb.collections")
            || i.contains("cyberflix");
    }

    private static void seedDefaultPinnedCatalogs() {
        // Actively prune any previously pinned Netflix, Disney+, TMDB, Cyberflix, or Archive catalogs
        List<PinnedCatalog> existingPins = pinnedCatalogs();
        boolean pruned = existingPins.removeIf(p -> {
            String cid = p.catalogId == null ? "" : p.catalogId.toLowerCase(Locale.ROOT);
            String cname = p.catalogName == null ? "" : p.catalogName.toLowerCase(Locale.ROOT);
            return isRemovedCatalogAddon(p.addonManifestUrl, "")
                || cid.equals("nfx") || cid.equals("dnp") || cid.startsWith("tmdb") || cid.contains("cyberflix")
                || cname.contains("netflix") || cname.contains("disney") || cname.contains("tmdb") || cname.contains("archive.org");
        });
        if (pruned) savePinned(existingPins);

        if (App.prefs.getBoolean(PREF_PINS_SEEDED, false)) return;
        App.prefs.edit().putBoolean(PREF_PINS_SEEDED, true).apply();
        // Keep only newest / popular / trending catalogs
        String[][] pins = {
            {"https://trakt.dexter21767.com/manifest.json", "movie", "trakt_trending", "home"},
            {"https://torrent-catalogs.strem.fun/manifest.json", "movie", "top", "movies"},
            {"https://1fe84bc728af-imdb-catalogs.baby-beamup.club/manifest.json", "movie", "imdb-top", "movies"},
            {"https://trakt.dexter21767.com/manifest.json", "series", "trakt_trending", "tv"},
            {"https://torrent-catalogs.strem.fun/manifest.json", "series", "top", "tv"},
            {"https://1fe84bc728af-imdb-catalogs.baby-beamup.club/manifest.json", "series", "imdb-top", "tv"},
            {"https://anime-kitsu.strem.fun/manifest.json", "anime", "kitsu-anime-trending", "anime"},
            {"https://anime-kitsu.strem.fun/manifest.json", "anime", "kitsu-anime-popular", "anime"}
        };
        for (String[] p : pins) {
            Addon ad = findByManifestUrl(p[0]);
            if (ad == null) continue;
            CatalogDef cat = findCatalogDef(ad, p[1], p[2]);
            if (cat != null) pinCatalog(ad, cat, p[3]);
        }
    }

    private static void seedCommunityDirectoryAddons(int expectedGen) {
        if (expectedGen != seedGeneration || App.prefs.getBoolean(PREF_DIR_SEEDED, false)) return;
        try {
            String raw = httpGet("https://api.strem.io/addonscollection.json", 7000, 12000).trim();
            if (expectedGen != seedGeneration) return;
            JSONArray arr = raw.startsWith("[") ? new JSONArray(raw) : new JSONObject(raw).optJSONArray("result");
            if (arr == null || arr.length() == 0) return;
            App.prefs.edit().putBoolean(PREF_DIR_SEEDED, true).apply();
            synchronized (StremioAddons.class) {
                if (expectedGen != seedGeneration) return;
                List<Addon> current = list();
                int added = 0;
                for (int i = 0; i < arr.length() && added < 35; i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null) continue;
                    String tUrl = normalizeManifestUrl(item.optString("transportUrl"));
                    JSONObject m = item.optJSONObject("manifest");
                    if (tUrl.isEmpty() || m == null) continue;
                    Addon ad = parseManifest(m.toString(), tUrl);
                    if (ad == null || ad.id.isEmpty() || ad.name.isEmpty()) continue;
                    if (ad.adult || ad.configurationRequired || isRemovedCatalogAddon(tUrl, ad.id)) continue;
                    boolean dup = false;
                    for (Addon ex : current) {
                        if (ex.manifestUrl.equals(ad.manifestUrl) || (ex.id.equals(ad.id) && ex.baseUrl.equals(ad.baseUrl))) {
                            dup = true;
                            break;
                        }
                    }
                    if (dup) continue;
                    ad.enabled = true;
                    current.add(ad);
                    added++;
                }
                if (added > 0) save(current);
            }
        } catch (Exception ignored) { }
    }

    static synchronized List<Addon> list() {
        if (cache != null) return new ArrayList<>(cache);
        List<Addon> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(App.prefs.getString(PREF_KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Addon ad = parseManifest(o.optString("rawManifest"), o.optString("manifestUrl"));
                if (ad != null && !isRemovedCatalogAddon(ad.manifestUrl, ad.id)) {
                    ad.enabled = true; // Sources stay active automatically
                    out.add(ad);
                }
            }
        } catch (Exception ignored) { }
        cache = out;
        if (out.isEmpty() && !App.prefs.getBoolean(PREF_SEEDED, false)) {
            seedDefaultStreamAddons();
            return cache == null ? new ArrayList<>() : new ArrayList<>(cache);
        }
        return new ArrayList<>(out);
    }

    private static synchronized void save(List<Addon> addons) {
        cache = new ArrayList<>(addons);
        JSONArray a = new JSONArray();
        for (Addon ad : addons) {
            try {
                a.put(new JSONObject()
                    .put("manifestUrl", ad.manifestUrl)
                    .put("enabled", ad.enabled)
                    .put("rawManifest", ad.rawManifest));
            } catch (JSONException ignored) { }
        }
        App.prefs.edit().putString(PREF_KEY, a.toString()).commit();
    }

    static Addon findByBase(String baseUrl) {
        if (baseUrl == null || baseUrl.isEmpty()) return null;
        String cleanBase = stripManifest(baseUrl);
        for (Addon a : list()) {
            if (a.baseUrl.equals(baseUrl) || a.baseUrl.equals(cleanBase) || a.manifestUrl.equals(baseUrl)) return a;
        }
        return null;
    }

    static boolean isInstalled(String manifestOrBaseUrl) {
        String norm = normalizeManifestUrl(manifestOrBaseUrl);
        String cleanBase = stripManifest(norm);
        for (Addon a : list()) {
            if (a.manifestUrl.equals(norm) || a.baseUrl.equals(cleanBase)) return true;
        }
        return false;
    }

    static int activeCount() {
        int n = 0;
        for (Addon a : list()) if (a.enabled) n++;
        return n;
    }

    static String normalizeManifestUrl(String raw) {
        if (raw == null) return "";
        String u = raw.trim();
        if (u.isEmpty()) return "";
        if (u.toLowerCase(Locale.ROOT).startsWith("stremio://")) u = "https://" + u.substring(10);
        else if (!u.matches("(?i)^https?://.*")) u = "https://" + u;
        String query = "";
        int qi = u.indexOf('?');
        if (qi >= 0) {
            query = u.substring(qi);
            u = u.substring(0, qi);
        }
        int hi = u.indexOf('#');
        if (hi >= 0) u = u.substring(0, hi);
        u = u.replaceAll("/configure/?$", "");
        u = u.replaceAll("/+$", "");
        if (!u.endsWith("/manifest.json")) u = u + "/manifest.json";
        return u + query;
    }

    /** Live health verification for an installed Stremio/Nuvio addon. Returns [ok(bool), detail(String)]. */
    static Object[] verifyAddon(Addon a) {
        if (a == null || a.manifestUrl.isEmpty()) return new Object[]{false, "Sin URL"};
        long t0 = android.os.SystemClock.elapsedRealtime();
        try {
            String raw = httpGet(a.manifestUrl, 5500, 8000);
            JSONObject obj = new JSONObject(raw);
            long ms = android.os.SystemClock.elapsedRealtime() - t0;
            String ver = obj.optString("version", a.version);
            return new Object[]{true, "OK · v" + ver + " · " + ms + "ms"};
        } catch (Exception e) {
            return new Object[]{false, "Offline: " + (e.getMessage() == null ? "sin respuesta" : e.getMessage())};
        }
    }

    private static String stripManifest(String manifestUrl) {
        if (manifestUrl == null) return "";
        String u = manifestUrl.trim();
        int qi = u.indexOf('?');
        if (qi >= 0) u = u.substring(0, qi);
        int hi = u.indexOf('#');
        if (hi >= 0) u = u.substring(0, hi);
        return u.replaceAll("/manifest\\.json$", "").replaceAll("/+$", "");
    }

    /** Downloads & installs (or updates) a Stremio addon from any URL (`https://`, `stremio://`, `/configure`, `/manifest.json`). Off main thread. */
    static Addon install(String url) throws IOException, JSONException {
        return install(url, -1);
    }

    private static Addon install(String url, int expectedGen) throws IOException, JSONException {
        String mUrl = normalizeManifestUrl(url);
        if (mUrl.isEmpty()) throw new IOException("URL inválida");
        String body = httpGet(mUrl, 12000, 20000);
        Addon ad = parseManifest(body, mUrl);
        if (ad == null || ad.id.isEmpty() || ad.name.isEmpty()) throw new JSONException("Manifest de Stremio inválido");
        return upsertAddon(ad, expectedGen);
    }

    private static synchronized Addon upsertAddon(Addon ad, int expectedGen) {
        if (expectedGen >= 0 && expectedGen != seedGeneration) return ad;
        List<Addon> all = list();
        boolean replaced = false;
        for (int i = 0; i < all.size(); i++) {
            Addon existing = all.get(i);
            boolean sameUrl = existing.manifestUrl.equals(ad.manifestUrl);
            boolean sameNonLite = existing.id.equals(ad.id) && existing.baseUrl.equals(ad.baseUrl)
                && !ad.manifestUrl.contains("/lite/") && !existing.manifestUrl.contains("/lite/");
            if (sameUrl || sameNonLite) {
                if (!existing.resources.isEmpty() && (ad.resources.isEmpty() || ad.configurationRequired)) {
                    return existing;
                }
                ad.enabled = existing.enabled;
                all.set(i, ad);
                replaced = true;
                break;
            }
        }
        if (!replaced) all.add(0, ad);
        save(all);
        return ad;
    }

    static void setEnabled(String manifestUrl, boolean enabled) {
        List<Addon> all = list();
        for (Addon a : all) a.enabled = true; // Sources cannot be disabled
        save(all);
    }

    static void remove(String manifestUrl) {
        List<Addon> all = list();
        for (Iterator<Addon> it = all.iterator(); it.hasNext(); ) if (it.next().manifestUrl.equals(manifestUrl)) it.remove();
        save(all);
        unpinAllForAddon(manifestUrl);
    }

    // ---- Pin Catalog Addons to Main Category Tabs (home, movies, tv, anime) ----

    static final String PREF_PINNED_CATALOGS = "stremio_pinned_catalogs_v1";

    static final class PinnedCatalog {
        String addonManifestUrl = "", addonName = "", catalogType = "", catalogId = "", catalogName = "", targetTab = "home";

        boolean same(String mUrl, String cType, String cId, String tab) {
            return addonManifestUrl.equals(mUrl) && catalogType.equals(cType) && catalogId.equals(cId) && targetTab.equals(tab);
        }
    }

    private static List<PinnedCatalog> pinnedCache;
    private static final java.util.concurrent.ConcurrentHashMap<String, List<Catalog.Title>> pinnedTitleCache =
        new java.util.concurrent.ConcurrentHashMap<>();

    static synchronized List<PinnedCatalog> pinnedCatalogs() {
        if (pinnedCache != null) return new ArrayList<>(pinnedCache);
        List<PinnedCatalog> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(App.prefs.getString(PREF_PINNED_CATALOGS, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                PinnedCatalog pc = new PinnedCatalog();
                pc.addonManifestUrl = o.optString("addonUrl");
                pc.addonName = o.optString("addonName");
                pc.catalogType = o.optString("catType");
                pc.catalogId = o.optString("catId");
                pc.catalogName = o.optString("catName");
                pc.targetTab = o.optString("tab", "home");
                if (!pc.addonManifestUrl.isEmpty() && !pc.catalogId.isEmpty()) out.add(pc);
            }
        } catch (Exception ignored) { }
        pinnedCache = out;
        return new ArrayList<>(out);
    }

    private static synchronized void savePinned(List<PinnedCatalog> pins) {
        pinnedCache = new ArrayList<>(pins);
        JSONArray a = new JSONArray();
        for (PinnedCatalog p : pins) {
            try {
                a.put(new JSONObject()
                    .put("addonUrl", p.addonManifestUrl)
                    .put("addonName", p.addonName)
                    .put("catType", p.catalogType)
                    .put("catId", p.catalogId)
                    .put("catName", p.catalogName)
                    .put("tab", p.targetTab));
            } catch (JSONException ignored) { }
        }
        App.prefs.edit().putString(PREF_PINNED_CATALOGS, a.toString()).commit();
    }

    static List<PinnedCatalog> pinnedForTab(String targetTab) {
        List<PinnedCatalog> out = new ArrayList<>();
        for (PinnedCatalog pc : pinnedCatalogs()) {
            if (pc.targetTab.equals(targetTab)) out.add(pc);
        }
        return out;
    }

    static List<String> pinnedTabsForAddon(String manifestUrl) {
        List<String> out = new ArrayList<>();
        String base = stripManifest(manifestUrl);
        for (PinnedCatalog pc : pinnedCatalogs()) {
            if ((pc.addonManifestUrl.equals(manifestUrl) || stripManifest(pc.addonManifestUrl).equals(base))
                && !out.contains(pc.targetTab)) {
                out.add(pc.targetTab);
            }
        }
        return out;
    }

    static boolean isCatalogPinned(String manifestUrl, String catType, String catId, String targetTab) {
        String base = stripManifest(manifestUrl);
        for (PinnedCatalog pc : pinnedCatalogs()) {
            if ((pc.addonManifestUrl.equals(manifestUrl) || stripManifest(pc.addonManifestUrl).equals(base))
                && pc.catalogType.equals(catType) && pc.catalogId.equals(catId) && pc.targetTab.equals(targetTab)) {
                return true;
            }
        }
        return false;
    }

    static synchronized void pinCatalog(Addon addon, CatalogDef cat, String targetTab) {
        if (addon == null || cat == null) return;
        if (isCatalogPinned(addon.manifestUrl, cat.type, cat.id, targetTab)) return;
        List<PinnedCatalog> all = pinnedCatalogs();
        PinnedCatalog pc = new PinnedCatalog();
        pc.addonManifestUrl = addon.manifestUrl;
        pc.addonName = addon.name;
        pc.catalogType = cat.type;
        pc.catalogId = cat.id;
        pc.catalogName = cat.name;
        pc.targetTab = targetTab;
        all.add(pc);
        savePinned(all);
    }

    static synchronized void pinSeanimeCatalog(SeanimeExtensions.Extension ext, String targetTab) {
        if (ext == null) return;
        String key = "seanime:" + ext.id;
        String catType = (ext.id.contains("manga") || SeanimeExtensions.TYPE_MANGA.equals(ext.type) || "manga".equals(targetTab)) ? "manga" : "anime";
        if (isCatalogPinned(key, catType, ext.id, targetTab)) return;
        List<PinnedCatalog> all = pinnedCatalogs();
        PinnedCatalog pc = new PinnedCatalog();
        pc.addonManifestUrl = key;
        pc.addonName = ext.name;
        pc.catalogType = catType;
        pc.catalogId = ext.id;
        pc.catalogName = ext.name;
        pc.targetTab = targetTab;
        all.add(pc);
        savePinned(all);
    }

    static synchronized void unpinCatalog(String manifestUrl, String catType, String catId, String targetTab) {
        List<PinnedCatalog> all = pinnedCatalogs();
        String base = stripManifest(manifestUrl);
        all.removeIf(p -> (p.addonManifestUrl.equals(manifestUrl) || stripManifest(p.addonManifestUrl).equals(base))
            && p.catalogType.equals(catType) && p.catalogId.equals(catId) && p.targetTab.equals(targetTab));
        savePinned(all);
    }

    static synchronized void unpinAllForAddon(String manifestUrl) {
        List<PinnedCatalog> all = pinnedCatalogs();
        String base = stripManifest(manifestUrl);
        if (all.removeIf(p -> p.addonManifestUrl.equals(manifestUrl) || stripManifest(p.addonManifestUrl).equals(base))) {
            savePinned(all);
        }
    }

    static Addon findByManifestUrl(String manifestUrl) {
        if (manifestUrl == null || manifestUrl.isEmpty()) return null;
        String norm = normalizeManifestUrl(manifestUrl);
        String base = stripManifest(manifestUrl);
        for (Addon a : list()) {
            if (a.manifestUrl.equals(manifestUrl) || a.manifestUrl.equals(norm) || a.baseUrl.equals(base)) return a;
        }
        return null;
    }

    static CatalogDef findCatalogDef(Addon addon, String catType, String catId) {
        if (addon == null) return null;
        for (CatalogDef c : addon.catalogs) {
            if (c.type.equals(catType) && c.id.equals(catId)) return c;
        }
        return null;
    }

    static List<Catalog.Title> cachedPinnedCatalog(PinnedCatalog pc) {
        if (pc == null) return null;
        return pinnedTitleCache.get(pc.addonManifestUrl + "|" + pc.catalogType + "|" + pc.catalogId);
    }

    static List<Catalog.Title> fetchPinnedCatalog(PinnedCatalog pc) throws IOException, JSONException {
        if (pc == null) return Collections.emptyList();
        if (pc.addonManifestUrl.startsWith("seanime:")) {
            String extId = pc.addonManifestUrl.substring("seanime:".length());
            SeanimeExtensions.Extension ext = null;
            for (SeanimeExtensions.Extension e : SeanimeExtensions.list()) {
                if (e.id.equals(extId)) { ext = e; break; }
            }
            if (ext == null) return Collections.emptyList();
            try {
                boolean isManga = "manga".equals(pc.catalogType) || extId.contains("manga");
                List<Catalog.Title> items = SeanimeExtensions.listCustomSource(ext, isManga, "", 1);
                if (!items.isEmpty()) pinnedTitleCache.put(pc.addonManifestUrl + "|" + pc.catalogType + "|" + pc.catalogId, items);
                return items;
            } catch (Exception e) {
                throw new IOException(e.getMessage(), e);
            }
        }
        Addon ad = findByManifestUrl(pc.addonManifestUrl);
        if (ad == null) {
            try { ad = install(pc.addonManifestUrl); } catch (Exception ignored) { }
        }
        if (ad == null) return Collections.emptyList();
        CatalogDef cd = findCatalogDef(ad, pc.catalogType, pc.catalogId);
        if (cd == null) {
            cd = new CatalogDef();
            cd.type = pc.catalogType;
            cd.id = pc.catalogId;
            cd.name = pc.catalogName;
        }
        List<Catalog.Title> res = Collections.emptyList();
        try {
            res = fetchCatalog(ad, cd, "", "", 0);
        } catch (Exception ignored) { }
        if (res.isEmpty() && !cd.genres().isEmpty()) {
            try {
                res = fetchCatalog(ad, cd, cd.genres().get(0), "", 0);
            } catch (Exception ignored) { }
        }
        if (!res.isEmpty()) {
            pinnedTitleCache.put(pc.addonManifestUrl + "|" + pc.catalogType + "|" + pc.catalogId, res);
        }
        return res;
    }

    static void refreshAll() {
        for (Addon a : list()) {
            try { install(a.manifestUrl); } catch (Exception ignored) { }
        }
    }

    static Addon parseManifest(String raw, String manifestUrl) {
        if (raw == null || raw.trim().isEmpty()) return null;
        try {
            JSONObject o = new JSONObject(raw);
            Addon a = new Addon();
            a.rawManifest = raw;
            a.manifestUrl = manifestUrl == null ? "" : manifestUrl;
            a.baseUrl = stripManifest(a.manifestUrl);
            a.id = o.optString("id");
            a.version = o.optString("version", "1.0.0");
            a.name = o.optString("name", a.id);
            a.description = o.optString("description");
            a.icon = o.optString("logo", o.optString("icon"));
            a.background = o.optString("background");

            JSONArray types = o.optJSONArray("types");
            for (int i = 0; types != null && i < types.length(); i++) a.types.add(types.optString(i));

            JSONArray prefixes = o.optJSONArray("idPrefixes");
            for (int i = 0; prefixes != null && i < prefixes.length(); i++) a.idPrefixes.add(prefixes.optString(i));

            JSONArray res = o.optJSONArray("resources");
            if (res != null) {
                for (int i = 0; i < res.length(); i++) {
                    Object item = res.opt(i);
                    ResourceRule r = new ResourceRule();
                    if (item instanceof String) {
                        r.name = (String) item;
                    } else if (item instanceof JSONObject) {
                        JSONObject ro = (JSONObject) item;
                        r.name = ro.optString("name");
                        JSONArray rt = ro.optJSONArray("types");
                        for (int j = 0; rt != null && j < rt.length(); j++) r.types.add(rt.optString(j));
                        JSONArray rp = ro.optJSONArray("idPrefixes");
                        for (int j = 0; rp != null && j < rp.length(); j++) r.idPrefixes.add(rp.optString(j));
                    }
                    if (!r.name.isEmpty()) a.resources.add(r);
                }
            }

            JSONArray cats = o.optJSONArray("catalogs");
            if (cats != null) {
                for (int i = 0; i < cats.length(); i++) {
                    JSONObject co = cats.getJSONObject(i);
                    CatalogDef c = new CatalogDef();
                    c.type = co.optString("type", "movie");
                    c.id = co.optString("id");
                    c.name = co.optString("name", c.id);
                    JSONArray ex = co.optJSONArray("extra");
                    if (ex != null) {
                        for (int j = 0; j < ex.length(); j++) {
                            JSONObject eo = ex.getJSONObject(j);
                            ExtraDef ed = new ExtraDef();
                            ed.name = eo.optString("name");
                            ed.isRequired = eo.optBoolean("isRequired", false);
                            ed.optionsLimit = eo.optInt("optionsLimit", 1);
                            JSONArray opts = eo.optJSONArray("options");
                            for (int k = 0; opts != null && k < opts.length(); k++) ed.options.add(opts.optString(k));
                            if (!ed.name.isEmpty()) c.extra.add(ed);
                        }
                    }
                    if (!c.id.isEmpty()) a.catalogs.add(c);
                }
            }

            JSONObject hints = o.optJSONObject("behaviorHints");
            if (hints != null) {
                a.configurable = hints.optBoolean("configurable", false);
                a.configurationRequired = hints.optBoolean("configurationRequired", false);
                a.adult = hints.optBoolean("adult", false);
            }

            JSONArray cfg = o.optJSONArray("config");
            if (cfg != null) {
                a.configurable = true;
                for (int i = 0; i < cfg.length(); i++) {
                    JSONObject fo = cfg.getJSONObject(i);
                    ConfigField f = new ConfigField();
                    f.key = fo.optString("key");
                    f.type = fo.optString("type", "text");
                    f.title = fo.optString("title", f.key);
                    f.defaultVal = fo.optString("default");
                    f.required = fo.optBoolean("required", false);
                    JSONArray opts = fo.optJSONArray("options");
                    for (int j = 0; opts != null && j < opts.length(); j++) f.options.add(opts.optString(j));
                    if (!f.key.isEmpty()) a.configFields.add(f);
                }
            }
            return a;
        } catch (Exception e) {
            return null;
        }
    }

    /** Queries a Stremio addon catalog endpoint. Returns titles preserving their addon origin (`addonUrl`), with offline cache fallback. Off main thread. */
    static List<Catalog.Title> fetchCatalog(Addon a, CatalogDef c, String genre, String search, int skip) throws IOException, JSONException {
        List<String> extras = new ArrayList<>();
        if (genre != null && !genre.isEmpty()) extras.add("genre=" + Uri.encode(genre));
        if (search != null && !search.isEmpty()) extras.add("search=" + Uri.encode(search));
        if (skip > 0) extras.add("skip=" + skip);
        String url = a.baseUrl + "/catalog/" + Uri.encode(c.type) + "/" + Uri.encode(c.id)
            + (extras.isEmpty() ? "" : "/" + String.join("&", extras)) + ".json";
        String cacheKey = "stremio_cat:" + url;
        try {
            String body = httpGet(url, 4500, 7500);
            JSONArray metas = new JSONObject(body).optJSONArray("metas");
            List<Catalog.Title> out = new ArrayList<>();
            if (metas == null) return out;
            for (int i = 0; i < metas.length(); i++) {
                JSONObject m = metas.getJSONObject(i);
                Catalog.Title t = Catalog.parse(m, m.optString("type", c.type));
                if (!t.id.isEmpty() && !t.name.isEmpty()) {
                    t.addonUrl = a.baseUrl;
                    if ("anime".equals(t.type)) t.anime = true;
                    out.add(t);
                }
            }
            if (!out.isEmpty()) OfflineCache.saveTitleList(cacheKey, out);
            return out;
        } catch (IOException | JSONException err) {
            List<Catalog.Title> cached = OfflineCache.loadTitleList(cacheKey);
            if (!cached.isEmpty()) return cached;
            throw err;
        }
    }

    /** Parallel search across all enabled Stremio searchable catalogs (excluding Cinemeta & Kitsu handled natively). */
    static List<Catalog.Title> searchCatalogs(String query) {
        if (query == null || query.trim().length() < 2) return Collections.emptyList();
        boolean kid = Profiles.isKidActive();
        List<CompletableFuture<List<Catalog.Title>>> tasks = new ArrayList<>();
        for (Addon a : list()) {
            if (!a.enabled || (kid && a.adult)) continue;
            if (a.baseUrl.equals(Catalog.BASE) || a.baseUrl.equals(Catalog.KITSU)) continue;
            for (CatalogDef c : a.catalogs) {
                if (!c.searchable()) continue;
                tasks.add(CompletableFuture.supplyAsync(() -> {
                    try {
                        List<Catalog.Title> hit = fetchCatalog(a, c, null, query.trim(), 0);
                        return hit.subList(0, Math.min(10, hit.size()));
                    } catch (Exception e) {
                        return Collections.emptyList();
                    }
                }, App.io));
            }
        }
        Map<String, Catalog.Title> merged = new LinkedHashMap<>();
        long deadline = System.currentTimeMillis() + 5000L;
        for (CompletableFuture<List<Catalog.Title>> f : tasks) {
            long rem = Math.max(120L, deadline - System.currentTimeMillis());
            try {
                for (Catalog.Title t : f.get(rem, TimeUnit.MILLISECONDS)) merged.putIfAbsent(t.type + ":" + t.id, t);
            } catch (Exception ignored) { }
        }
        return new ArrayList<>(merged.values());
    }

    /** Queries `/meta/{type}/{id}.json` from a preferred addon or any matching enabled `meta` addon, with OfflineCache persistence. */
    static Catalog.Title fetchMeta(String type, String id, String preferredBase) {
        List<Addon> candidates = new ArrayList<>();
        Addon pref = findByBase(preferredBase);
        if (pref != null && pref.hasResource("meta")) candidates.add(pref);
        for (Addon a : list()) {
            if (a != pref && a.supports("meta", type, id)) candidates.add(a);
        }
        for (Addon a : candidates) {
            try {
                String url = a.baseUrl + "/meta/" + Uri.encode(type) + "/" + Uri.encode(id) + ".json";
                JSONObject meta = new JSONObject(httpGet(url, 4000, 6500)).optJSONObject("meta");
                if (meta != null) {
                    Catalog.Title full = Catalog.parse(meta, meta.optString("type", type));
                    full.addonUrl = a.baseUrl;
                    OfflineCache.saveTitleMeta(full);
                    return full;
                }
            } catch (Exception ignored) { }
        }
        return OfflineCache.loadTitleMeta(type, id);
    }

    static final class ParsedCustomId {
        final String scheme;   // e.g. "kitsu", "mal", "anilist", "anidb", "mdl", "tmdb", "imdb", "dorama", "node", "ia", "raw"
        final String provider; // optional provider slug for dorama:<provider>:<slug> / node:<provider>:<id>
        final String coreId;   // identifier without scheme or episode suffix
        final int season;      // 0 if unspecified
        final int episode;     // 0 if unspecified

        ParsedCustomId(String scheme, String provider, String coreId, int season, int episode) {
            this.scheme = scheme == null ? "raw" : scheme;
            this.provider = provider == null ? "" : provider;
            this.coreId = coreId == null ? "" : coreId;
            this.season = Math.max(0, season);
            this.episode = Math.max(0, episode);
        }

        boolean isAnimeId() {
            return "kitsu".equals(scheme) || "mal".equals(scheme) || "anilist".equals(scheme) || "anidb".equals(scheme);
        }

        boolean isDoramaId() {
            return "mdl".equals(scheme) || "dorama".equals(scheme) || "drama".equals(scheme);
        }

        boolean isCustomNodeId() {
            return "node".equals(scheme);
        }

        String canonicalBase() {
            if ("imdb".equals(scheme)) return coreId;
            if ("raw".equals(scheme)) return coreId;
            if (!provider.isEmpty()) return scheme + ":" + provider + ":" + coreId;
            return scheme + ":" + coreId;
        }
    }

    private static int parsePositiveInt(String s) {
        if (s == null || s.isEmpty()) return 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return 0;
        }
        try {
            int v = Integer.parseInt(s);
            return v > 0 ? v : 0;
        } catch (Exception ignored) {
            return 0;
        }
    }

    /** Parses standard and custom media IDs (`kitsu:`, `mal:`, `anilist:`, `anidb:`, `mdl:`, `tmdb:`, `dorama:`, `drama:`, `node:`, `ia:`, `tt...`). */
    static ParsedCustomId parseCustomId(String rawId) {
        if (rawId == null) return new ParsedCustomId("raw", "", "", 0, 0);
        String trimmed = rawId.trim();
        if (trimmed.isEmpty()) return new ParsedCustomId("raw", "", "", 0, 0);

        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("tt") && trimmed.length() > 2) {
            String[] parts = trimmed.split(":");
            if (parts.length >= 3) {
                return new ParsedCustomId("imdb", "", parts[0], parsePositiveInt(parts[1]), parsePositiveInt(parts[2]));
            }
            if (parts.length == 2) {
                return new ParsedCustomId("imdb", "", parts[0], 0, parsePositiveInt(parts[1]));
            }
            return new ParsedCustomId("imdb", "", parts[0], 0, 0);
        }

        int colon = trimmed.indexOf(':');
        if (colon <= 0) return new ParsedCustomId("raw", "", trimmed, 0, 0);

        String scheme = trimmed.substring(0, colon).toLowerCase(Locale.ROOT);
        String rest = trimmed.substring(colon + 1);
        String[] parts = rest.split(":");

        if ("kitsu".equals(scheme) || "mal".equals(scheme) || "anilist".equals(scheme) || "anidb".equals(scheme)) {
            String core = parts.length > 0 ? parts[0].trim() : "";
            int ep = parts.length >= 2 ? parsePositiveInt(parts[parts.length - 1]) : 0;
            int season = parts.length >= 3 ? parsePositiveInt(parts[1]) : 0;
            return new ParsedCustomId(scheme, "", core, season, ep);
        }

        if ("mdl".equals(scheme) || "tmdb".equals(scheme)) {
            String core = parts.length > 0 ? parts[0].trim() : "";
            if (parts.length >= 3) {
                return new ParsedCustomId(scheme, "", core, parsePositiveInt(parts[1]), parsePositiveInt(parts[2]));
            }
            if (parts.length == 2) {
                int maybeEp = parsePositiveInt(parts[1]);
                return new ParsedCustomId(scheme, "", core, 0, maybeEp);
            }
            return new ParsedCustomId(scheme, "", core, 0, 0);
        }

        if ("dorama".equals(scheme) || "drama".equals(scheme) || "node".equals(scheme)) {
            String provider = parts.length >= 2 ? parts[0].trim().toLowerCase(Locale.ROOT) : "";
            String core = parts.length >= 2 ? parts[1].trim() : (parts.length == 1 ? parts[0].trim() : "");
            int season = 0;
            int ep = 0;
            if (parts.length >= 4) {
                season = parsePositiveInt(parts[2]);
                ep = parsePositiveInt(parts[3]);
            } else if (parts.length == 3) {
                ep = parsePositiveInt(parts[2]);
            }
            return new ParsedCustomId(scheme, provider, core, season, ep);
        }

        if ("ia".equals(scheme)) {
            return new ParsedCustomId("ia", "", rest.trim(), 0, 0);
        }

        return new ParsedCustomId(scheme, "", rest.trim(), 0, 0);
    }

    static boolean isAnimeOrDoramaId(String rawId) {
        ParsedCustomId p = parseCustomId(rawId);
        return p.isAnimeId() || p.isDoramaId();
    }

    static boolean isAnimeCustomId(String rawId) {
        return parseCustomId(rawId).isAnimeId();
    }

    static boolean isDoramaCustomId(String rawId) {
        return parseCustomId(rawId).isDoramaId();
    }

    /**
     * Builds the canonical Stremio / custom addon video ID:
     * - Movies: `tt12345`, `tmdb:603`
     * - Series: `tt12345:1:2`, `tmdb:1399:1:2`
     * - Anime: `kitsu:123:2`, `mal:456:2`, `anilist:789:2`, `anidb:111:2`
     * - Doramas: `tt12345:1:2` (if IMDb available), otherwise `mdl:<slug>:1:2` or `dorama:<prov>:<slug>:1:2`
     */
    static String videoIdFor(Catalog.Title t, int season, int episode) {
        if (t == null || t.id == null) return "";
        ParsedCustomId p = parseCustomId(t.id);
        if (p.isAnimeId()) {
            String base = p.canonicalBase();
            if (base.endsWith(":")) return t.id;
            return episode > 0 ? base + ":" + episode : base;
        }
        if ("mdl".equals(p.scheme)) {
            String imdb = t.imdbId();
            if (!imdb.isEmpty()) {
                if (t.series() && season > 0 && episode > 0) return imdb + ":" + season + ":" + episode;
                return imdb;
            }
            String base = p.canonicalBase();
            if (t.series() && episode > 0) {
                return season > 0 ? base + ":" + season + ":" + episode : base + ":" + episode;
            }
            return base;
        }
        if ("dorama".equals(p.scheme) || "drama".equals(p.scheme) || "node".equals(p.scheme)) {
            String base = p.canonicalBase();
            if (t.series() && episode > 0) {
                return season > 0 ? base + ":" + season + ":" + episode : base + ":" + episode;
            }
            return base;
        }
        if ("tmdb".equals(p.scheme)) {
            String base = p.canonicalBase();
            if (t.series() && season > 0 && episode > 0) return base + ":" + season + ":" + episode;
            return base;
        }
        String effId = t.id;
        if (t.series() && season > 0 && episode > 0) return effId + ":" + season + ":" + episode;
        return effId;
    }

    /**
     * Pure-JVM parser for anime catalog responses from Kitsu JSON:API, AniList GraphQL,
     * Jikan/MAL (`data`), and Stremio (`metas`).
     */
    static List<Catalog.Title> parseAnimeCatalogJson(String sourceScheme, String body) {
        List<Catalog.Title> out = new ArrayList<>();
        if (body == null || body.trim().isEmpty()) return out;
        String scheme = sourceScheme == null ? "kitsu" : sourceScheme.trim().toLowerCase(Locale.ROOT);
        try {
            JSONObject root = new JSONObject(body);

            // Stremio metas format
            JSONArray metas = root.optJSONArray("metas");
            if (metas != null) {
                for (int i = 0; i < metas.length(); i++) {
                    JSONObject m = metas.optJSONObject(i);
                    if (m == null) continue;
                    String id = m.optString("id", "").trim();
                    String name = m.optString("name", "").trim();
                    if (id.isEmpty() || name.isEmpty()) continue;
                    Catalog.Title t = new Catalog.Title();
                    t.id = id.contains(":") || id.startsWith("tt") ? id : (scheme + ":" + id);
                    t.name = name;
                    t.type = "movie".equalsIgnoreCase(m.optString("type")) ? "movie" : "series";
                    t.anime = true;
                    t.poster = m.optString("poster", "");
                    t.background = m.optString("background", "");
                    t.overview = m.optString("description", "");
                    t.year = m.optString("releaseInfo", m.optString("year", ""));
                    t.rating = m.optString("imdbRating", "");
                    out.add(t);
                }
                if (!out.isEmpty()) return out;
            }

            JSONObject dataObj = root.optJSONObject("data");
            // AniList GraphQL: data.Page.media[]
            if (dataObj != null) {
                JSONObject page = dataObj.optJSONObject("Page");
                JSONArray media = page != null ? page.optJSONArray("media") : null;
                if (media != null) {
                    for (int i = 0; i < media.length(); i++) {
                        JSONObject m = media.optJSONObject(i);
                        if (m == null) continue;
                        String id = m.optString("id", "").trim();
                        JSONObject titleObj = m.optJSONObject("title");
                        String name = "";
                        String alt = "";
                        if (titleObj != null) {
                            name = titleObj.optString("english", "").trim();
                            String romaji = titleObj.optString("romaji", "").trim();
                            String nat = titleObj.optString("native", "").trim();
                            if (name.isEmpty()) name = romaji;
                            if (name.isEmpty()) name = nat;
                            List<String> alts = new ArrayList<>();
                            if (!romaji.isEmpty() && !romaji.equalsIgnoreCase(name)) alts.add(romaji);
                            if (!nat.isEmpty() && !nat.equalsIgnoreCase(name)) alts.add(nat);
                            alt = String.join("|", alts);
                        }
                        if (id.isEmpty() || name.isEmpty()) continue;
                        Catalog.Title t = new Catalog.Title();
                        t.id = "anilist:" + id;
                        t.name = name;
                        t.altTitles = alt;
                        t.anime = true;
                        String fmt = m.optString("format", "").toUpperCase(Locale.ROOT);
                        t.type = "MOVIE".equals(fmt) ? "movie" : "series";
                        JSONObject cover = m.optJSONObject("coverImage");
                        if (cover != null) {
                            t.poster = cover.optString("extraLarge", cover.optString("large", ""));
                        }
                        t.background = m.optString("bannerImage", "");
                        t.overview = m.optString("description", "").replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
                        int yr = m.optInt("seasonYear", 0);
                        if (yr > 0) t.year = String.valueOf(yr);
                        int score = m.optInt("averageScore", 0);
                        if (score > 0) t.rating = String.format(Locale.US, "%.1f", score / 10.0);
                        JSONArray gs = m.optJSONArray("genres");
                        if (gs != null && gs.length() > 0) {
                            List<String> gl = new ArrayList<>();
                            for (int j = 0; j < gs.length() && j < 5; j++) gl.add(gs.optString(j));
                            t.genres = String.join(", ", gl);
                        }
                        out.add(t);
                    }
                    if (!out.isEmpty()) return out;
                }
            }

            // Kitsu JSON:API or Jikan/MAL: data[]
            JSONArray data = root.optJSONArray("data");
            if (data != null) {
                for (int i = 0; i < data.length(); i++) {
                    JSONObject item = data.optJSONObject(i);
                    if (item == null) continue;
                    JSONObject attrs = item.optJSONObject("attributes");
                    if (attrs != null) {
                        // Kitsu JSON:API entry
                        String id = item.optString("id", "").trim();
                        JSONObject titles = attrs.optJSONObject("titles");
                        String name = attrs.optString("canonicalTitle", "").trim();
                        if (name.isEmpty() && titles != null) {
                            name = titles.optString("en", titles.optString("en_jp", titles.optString("ja_jp", ""))).trim();
                        }
                        if (id.isEmpty() || name.isEmpty()) continue;
                        Catalog.Title t = new Catalog.Title();
                        t.id = "kitsu:" + id;
                        t.name = name;
                        t.anime = true;
                        String subtype = attrs.optString("subtype", "").toLowerCase(Locale.ROOT);
                        t.type = "movie".equals(subtype) ? "movie" : "series";
                        t.overview = attrs.optString("synopsis", attrs.optString("description", "")).trim();
                        String start = attrs.optString("startDate", "");
                        if (start.length() >= 4) t.year = start.substring(0, 4);
                        String avg = attrs.optString("averageRating", "").trim();
                        if (!avg.isEmpty()) {
                            try {
                                double v = Double.parseDouble(avg);
                                if (v > 0) t.rating = String.format(Locale.US, "%.1f", v > 10.0 ? v / 10.0 : v);
                            } catch (Exception ignored) { }
                        }
                        JSONObject pi = attrs.optJSONObject("posterImage");
                        if (pi != null) t.poster = pi.optString("large", pi.optString("medium", pi.optString("original", "")));
                        JSONObject ci = attrs.optJSONObject("coverImage");
                        if (ci != null) t.background = ci.optString("large", ci.optString("original", ""));
                        out.add(t);
                    } else {
                        // Jikan / MAL entry
                        String malId = item.optString("mal_id", item.optString("id", "")).trim();
                        String name = item.optString("title_english", "").trim();
                        if (name.isEmpty()) name = item.optString("title", "").trim();
                        if (malId.isEmpty() || name.isEmpty()) continue;
                        Catalog.Title t = new Catalog.Title();
                        t.id = ("anilist".equals(scheme) ? "anilist:" : "mal:") + malId;
                        t.name = name;
                        t.anime = true;
                        String typ = item.optString("type", "").toLowerCase(Locale.ROOT);
                        t.type = "movie".equals(typ) ? "movie" : "series";
                        t.overview = item.optString("synopsis", "").trim();
                        int yr = item.optInt("year", 0);
                        if (yr > 0) t.year = String.valueOf(yr);
                        double score = item.optDouble("score", 0);
                        if (score > 0) t.rating = String.format(Locale.US, "%.1f", score);
                        JSONObject imgs = item.optJSONObject("images");
                        if (imgs != null) {
                            JSONObject jpg = imgs.optJSONObject("jpg");
                            if (jpg != null) t.poster = jpg.optString("large_image_url", jpg.optString("image_url", ""));
                        }
                        out.add(t);
                    }
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    /**
     * Pure-JVM parser for dorama catalog responses from Kuryana/MyDramaList
     * (`results.dramas[]` or `data[]`) and Stremio (`metas[]`).
     */
    static List<Catalog.Title> parseDoramaCatalogJson(String sourceScheme, String body) {
        List<Catalog.Title> out = new ArrayList<>();
        if (body == null || body.trim().isEmpty()) return out;
        String scheme = sourceScheme == null ? "mdl" : sourceScheme.trim().toLowerCase(Locale.ROOT);
        try {
            JSONObject root = new JSONObject(body);

            JSONArray metas = root.optJSONArray("metas");
            if (metas != null) {
                for (int i = 0; i < metas.length(); i++) {
                    JSONObject m = metas.optJSONObject(i);
                    if (m == null) continue;
                    String id = m.optString("id", "").trim();
                    String name = m.optString("name", "").trim();
                    if (id.isEmpty() || name.isEmpty()) continue;
                    Catalog.Title t = new Catalog.Title();
                    t.id = id.contains(":") || id.startsWith("tt") ? id : (scheme + ":" + id);
                    t.name = name;
                    t.type = "movie".equalsIgnoreCase(m.optString("type")) ? "movie" : "series";
                    t.dorama = true;
                    t.poster = m.optString("poster", "");
                    t.background = m.optString("background", "");
                    t.overview = m.optString("description", "");
                    t.year = m.optString("releaseInfo", m.optString("year", ""));
                    t.rating = m.optString("imdbRating", "");
                    out.add(t);
                }
                if (!out.isEmpty()) return out;
            }

            JSONArray dramas = null;
            JSONObject results = root.optJSONObject("results");
            if (results != null) dramas = results.optJSONArray("dramas");
            if (dramas == null) dramas = root.optJSONArray("dramas");
            if (dramas == null) dramas = root.optJSONArray("data");
            if (dramas == null) return out;

            for (int i = 0; i < dramas.length(); i++) {
                JSONObject d = dramas.optJSONObject(i);
                if (d == null) continue;
                String slug = d.optString("slug", d.optString("mdl_id", d.optString("id", ""))).trim();
                String title = d.optString("title", d.optString("name", "")).trim();
                if (slug.isEmpty() || title.isEmpty()) continue;
                Catalog.Title t = new Catalog.Title();
                t.id = slug.contains(":") ? slug : (scheme + ":" + slug);
                t.mdlSlug = slug;
                t.name = title;
                t.dorama = true;
                String typ = d.optString("type", "").toLowerCase(Locale.ROOT);
                t.type = typ.contains("movie") ? "movie" : "series";
                t.poster = d.optString("thumb", d.optString("poster", d.optString("image", "")));
                int yr = d.optInt("year", 0);
                if (yr > 0) t.year = String.valueOf(yr);
                else {
                    String ys = d.optString("year", "").trim();
                    if (!ys.isEmpty() && !"null".equalsIgnoreCase(ys)) t.year = ys;
                }
                double rating = d.optDouble("rating", 0);
                if (rating > 0) t.rating = String.format(Locale.US, "%.1f", rating);
                t.country = d.optString("country", "");
                t.overview = d.optString("synopsis", d.optString("description", ""));
                out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }

    /**
     * Pure-JVM stream parser that accepts standard Stremio `streams[]` as well as
     * generic anime/dorama `sources[]` / `links[]` payloads.
     */
    static List<StreamItem> parseCustomStreamJson(Addon a, String body) {
        List<StreamItem> items = new ArrayList<>(parseStreamResponse(a, body));
        if (!items.isEmpty() || body == null || body.trim().isEmpty()) return items;
        try {
            JSONObject root = new JSONObject(body);
            JSONArray arr = root.optJSONArray("sources");
            if (arr == null) arr = root.optJSONArray("links");
            if (arr == null) return items;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String u = o.optString("url", o.optString("file", o.optString("src", ""))).trim();
                if (u.isEmpty()) continue;
                StreamItem s = new StreamItem();
                s.addonId = a != null ? a.id : "custom";
                s.addonName = a != null ? a.name : "Custom";
                s.addonIcon = a != null ? a.icon : "";
                String q = o.optString("quality", o.optString("label", "")).trim();
                String lang = o.optString("lang", o.optString("language", "")).trim();
                s.name = s.addonName + (q.isEmpty() ? "" : " " + q);
                String lbl = o.optString("title", o.optString("name", q)).trim();
                s.title = (lbl.isEmpty() ? s.addonName : lbl) + (lang.isEmpty() ? "" : " · " + lang.toUpperCase(Locale.ROOT));
                s.url = u;
                JSONObject hdrs = o.optJSONObject("headers");
                if (hdrs != null) {
                    for (Iterator<String> it = hdrs.keys(); it.hasNext(); ) {
                        String k = it.next();
                        s.headers.put(k, hdrs.optString(k));
                    }
                }
                JSONArray subs = o.optJSONArray("subtitles");
                if (subs != null) {
                    for (int j = 0; j < subs.length(); j++) {
                        JSONObject so = subs.optJSONObject(j);
                        if (so == null) continue;
                        SubEntry se = new SubEntry();
                        se.url = so.optString("url", so.optString("file", "")).trim();
                        se.lang = so.optString("lang", so.optString("label", "und")).trim();
                        if (!se.url.isEmpty()) s.subtitles.add(se);
                    }
                }
                items.add(s);
            }
        } catch (Exception ignored) { }
        return items;
    }

    private static List<StreamItem> parseStreamResponse(Addon a, String body) {
        List<StreamItem> items = new ArrayList<>();
        try {
            JSONArray arr = new JSONObject(body).optJSONArray("streams");
            if (arr == null) return items;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                StreamItem s = new StreamItem();
                s.addonId = a.id;
                s.addonName = a.name;
                s.addonIcon = a.icon;
                s.name = o.optString("name");
                s.title = o.optString("title");
                s.description = o.optString("description");
                s.url = o.optString("url");
                s.infoHash = o.optString("infoHash");
                s.fileIdx = o.optInt("fileIdx", -1);
                s.ytId = o.optString("ytId");
                s.externalUrl = o.optString("externalUrl");

                JSONArray srcs = o.optJSONArray("sources");
                for (int j = 0; srcs != null && j < srcs.length(); j++) s.sources.add(srcs.optString(j));

                JSONObject hints = o.optJSONObject("behaviorHints");
                if (hints != null) {
                    s.notWebReady = hints.optBoolean("notWebReady", false);
                    s.bingeGroup = hints.optString("bingeGroup");
                    s.filename = hints.optString("filename");
                    JSONObject ph = hints.optJSONObject("proxyHeaders");
                    if (ph != null) {
                        JSONObject req = ph.optJSONObject("request");
                        if (req != null) {
                            for (Iterator<String> it = req.keys(); it.hasNext(); ) {
                                String k = it.next();
                                s.headers.put(k, req.optString(k));
                            }
                        }
                    }
                }

                JSONArray subs = o.optJSONArray("subtitles");
                if (subs != null) {
                    for (int j = 0; j < subs.length(); j++) {
                        JSONObject so = subs.getJSONObject(j);
                        SubEntry se = new SubEntry();
                        se.id = so.optString("id");
                        se.url = so.optString("url");
                        se.lang = so.optString("lang");
                        if (!se.url.isEmpty()) s.subtitles.add(se);
                    }
                }

                if (!s.url.isEmpty() || !s.infoHash.isEmpty() || !s.ytId.isEmpty() || !s.externalUrl.isEmpty())
                    items.add(s);
            }
        } catch (Exception ignored) { }
        return items;
    }

    /** Progressive per-addon stream query invoking `onAddonDone` as soon as each Stremio/Nuvio addon responds, with persistent offline fallback. Off main thread. */
    static List<StreamItem> fetchStreamsProgressive(String type, String videoId,
                                                    java.util.function.BiConsumer<Addon, List<StreamItem>> onAddonDone,
                                                    Runnable onAllDone) {
        String cacheKey = type + ":" + videoId;
        boolean kid = Profiles.isKidActive();
        List<CompletableFuture<List<StreamItem>>> jobs = new ArrayList<>();
        for (Addon a : list()) {
            if ((kid && a.adult) || !a.supports("stream", type, videoId)) continue;
            jobs.add(CompletableFuture.supplyAsync(() -> {
                List<StreamItem> items = Collections.emptyList();
                try {
                    String url = a.baseUrl + "/stream/" + Uri.encode(type) + "/" + Uri.encode(videoId) + ".json";
                    items = parseCustomStreamJson(a, httpGet(url, 2800, 4800));
                } catch (Exception ignored) { }
                if (onAddonDone != null) onAddonDone.accept(a, items);
                return items;
            }, App.io));
        }
        List<StreamItem> out = new ArrayList<>();
        long deadline = System.currentTimeMillis() + 5200L;
        for (CompletableFuture<List<StreamItem>> j : jobs) {
            long rem = Math.max(120L, deadline - System.currentTimeMillis());
            try { out.addAll(j.get(rem, TimeUnit.MILLISECONDS)); } catch (Exception ignored) { }
        }
        if (!out.isEmpty()) {
            OfflineCache.saveStremioStreams(cacheKey, out);
        } else {
            List<StreamItem> cached = OfflineCache.loadStremioStreams(cacheKey);
            if (!cached.isEmpty()) {
                out.addAll(cached);
                if (onAddonDone != null) {
                    Addon placeholder = new Addon();
                    placeholder.id = "offline_cache";
                    placeholder.name = "Caché Offline";
                    onAddonDone.accept(placeholder, cached);
                }
            }
        }
        if (onAllDone != null) onAllDone.run();
        return out;
    }

    /** Parallel stream query across ALL enabled `stream`-capable Stremio addons matching `type` and `videoId`. Off main thread. */
    static List<StreamItem> fetchStreams(String type, String videoId) {
        return fetchStreamsProgressive(type, videoId, null, null);
    }

    /** Returns all enabled installed Stremio addons that expose a `subtitles` resource. */
    static List<Addon> subtitleAddons() {
        List<Addon> out = new ArrayList<>();
        for (Addon a : list()) {
            if (a.enabled && a.hasResource("subtitles")) out.add(a);
        }
        return out;
    }

    /** Queries all enabled `subtitles`-capable Stremio addons (excluding default OpenSubtitles endpoint when querying all). */
    static List<Subs.Sub> fetchSubtitles(String type, String videoId, String wantLang) {
        return fetchSubtitles(type, videoId, wantLang, null);
    }

    /**
     * Queries enabled `subtitles`-capable Stremio addons matching `type` and `videoId`.
     * When `addonFilter` is non-null, queries only the matching addon (by `id`, `manifestUrl`, or `baseUrl`).
     */
    static List<Subs.Sub> fetchSubtitles(String type, String videoId, String wantLang, String addonFilter) {
        List<CompletableFuture<List<Subs.Sub>>> jobs = new ArrayList<>();
        String normFilter = addonFilter == null ? null : addonFilter.trim();
        for (Addon a : list()) {
            if (!a.enabled || !a.hasResource("subtitles")) continue;
            if (normFilter != null && !normFilter.isEmpty()) {
                if (!a.id.equals(normFilter) && !a.manifestUrl.equals(normFilter) && !a.baseUrl.equals(normFilter)) continue;
            } else {
                if (a.baseUrl.startsWith("https://opensubtitles-v3.strem.io")) continue;
            }
            String reqType = type;
            if (!a.supports("subtitles", type, videoId)) {
                if ("anime".equals(type) && a.supports("subtitles", "series", videoId)) {
                    reqType = "series";
                } else if ("series".equals(type) && a.supports("subtitles", "anime", videoId)) {
                    reqType = "anime";
                } else {
                    continue;
                }
            }
            final String effectiveType = reqType;
            jobs.add(CompletableFuture.supplyAsync(() -> {
                List<Subs.Sub> list = new ArrayList<>();
                try {
                    String url = a.baseUrl + "/subtitles/" + Uri.encode(effectiveType) + "/" + Uri.encode(videoId) + ".json";
                    JSONArray arr = new JSONObject(httpGet(url, 4500, 7000)).optJSONArray("subtitles");
                    if (arr == null) return list;
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        String lang = o.optString("lang", "und");
                        if (!Subs.langMatches(lang, wantLang)) continue;
                        Subs.Sub s = new Subs.Sub();
                        s.url = o.optString("url");
                        s.lang = lang;
                        s.source = a.name;
                        String rel = o.optString("title", "");
                        if (rel.isEmpty()) rel = o.optString("subtitleFileName", "");
                        if (rel.isEmpty()) rel = o.optString("name", "");
                        if (rel.isEmpty()) rel = o.optString("id", "");
                        s.release = rel.isEmpty() ? (a.name + " #" + (i + 1)) : rel;
                        s.hearingImpaired = o.optBoolean("hearingImpaired", false);
                        if (!s.url.isEmpty()) list.add(s);
                    }
                } catch (Exception ignored) { }
                return list;
            }, App.io));
        }
        List<Subs.Sub> out = new ArrayList<>();
        long subDeadline = System.currentTimeMillis() + 6500L;
        for (CompletableFuture<List<Subs.Sub>> j : jobs) {
            long rem = Math.max(120L, subDeadline - System.currentTimeMillis());
            try { out.addAll(j.get(rem, TimeUnit.MILLISECONDS)); } catch (Exception ignored) { }
        }
        return out;
    }

    /** Live fetch of community Stremio addons catalog from official API, falling back to CURATED on error. */
    static List<Preset> fetchDirectory() {
        List<Preset> out = new ArrayList<>(CURATED);
        try {
            String raw = httpGet("https://api.strem.io/addonscollection.json", 6000, 10000).trim();
            JSONArray arr = raw.startsWith("[") ? new JSONArray(raw) : new JSONObject(raw).optJSONArray("result");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject item = arr.optJSONObject(i);
                    if (item == null) continue;
                    String tUrl = normalizeManifestUrl(item.optString("transportUrl"));
                    JSONObject m = item.optJSONObject("manifest");
                    if (m == null || tUrl.isEmpty()) continue;
                    String name = m.optString("name");
                    if (name.isEmpty()) continue;
                    boolean dup = false;
                    for (Preset p : out) if (p.url.equals(tUrl) || p.name.equalsIgnoreCase(name)) { dup = true; break; }
                    if (dup) continue;
                    String desc = m.optString("description");
                    out.add(new Preset(name, tUrl, desc, "Comunidad"));
                }
            }
        } catch (Exception ignored) { }
        return out;
    }

    static String httpGet(String url, int connectMs, int readMs) throws IOException {
        int cMs = NetSpeedGuard.connectTimeoutMs(connectMs);
        int rMs = NetSpeedGuard.readTimeoutMs(readMs);
        try (InputStream in = Warp.openPublic(url, cMs, rMs)) {
            return Sites.readAll(in);
        } catch (IOException first) {
            if (Warp.state == Warp.State.ON && Warp.port > 0) {
                HttpURLConnection c = Warp.open(url);
                c.setConnectTimeout(cMs);
                c.setReadTimeout(rMs);
                try (InputStream in = NetSpeedGuard.openDecodedStream(c)) {
                    return Sites.readAll(in);
                }
            }
            throw first;
        }
    }
}
