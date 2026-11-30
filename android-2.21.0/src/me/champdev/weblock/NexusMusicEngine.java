package me.champdev.weblock;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Online & Multi-Addon Music Search / Stream / Free Download Engine for NEXUS Player.
 * Combines YouTube Music (Piped/InnerTube/Invidious audio-only streams), Stremio Crunch
 * (`stremio-crunch-addon.onrender.com`), Flix-Music / Last.fm (`flix-music.vercel.app`),
 * Audius Free Music API, SoundCloud search + hydration resolution, and official registries
 * for Kodi (MP3 Streams / Music Box / YouTube / kodi.tv/addons/omega/category/music-addons/),
 * CloudStream (MegaRepo Invidious), and Metrolist (Aniyomi/Seanime companion note).
 */
final class NexusMusicEngine {

    static final class MusicAddonInfo {
        final String id;
        final String platform;
        final String name;
        final String description;
        final String installUrl;
        final String pageUrl;
        final String note;
        final boolean installableAsStremio;

        MusicAddonInfo(String id, String platform, String name, String description,
                       String installUrl, String pageUrl, String note, boolean installableAsStremio) {
            this.id = id;
            this.platform = platform;
            this.name = name;
            this.description = description;
            this.installUrl = installUrl;
            this.pageUrl = pageUrl;
            this.note = note;
            this.installableAsStremio = installableAsStremio;
        }
    }

    static final class MusicTrack {
        String id = "";
        String title = "";
        String artist = "";
        String duration = "";
        String thumbnail = "";
        String source = ""; // "YouTube Music", "Crunch (Stremio)", "Flix-Music", "Audius", "SoundCloud"
        String videoId = ""; // YouTube ID when backed by YouTube/Piped/Invidious
        String directAudioUrl = "";
        String directExt = "m4a";
        String stremioId = "";
        String stremioType = "music";
        String headersJson = "{}";
        String sourcePageUrl = "";
    }

    static final class MusicSearchResult {
        final List<MusicTrack> tracks = new ArrayList<>();
        String sourceSummary = "";
        String error = "";
    }

    static final List<MusicAddonInfo> ADDON_CATALOG = java.util.Arrays.asList(
        new MusicAddonInfo(
            "crunch_stremio",
            "STREMIO",
            "Crujido (Crunch)",
            "Addon de música más popular para Stremio. Busca canciones y las reproduce con enlaces MP3 indexados.",
            "https://stremio-crunch-addon.onrender.com/manifest.json",
            "https://stremio-crunch-addon.onrender.com",
            "Integrado en vivo en el buscador de Música de NEXUS Player y disponible para Stremio.",
            true
        ),
        new MusicAddonInfo(
            "flix_music_stremio",
            "STREMIO",
            "Flix-Música (Last.fm)",
            "Usa Last.fm para catálogos de descubrimiento musical (Top Tracks, Trending, Artistas) y reproducción.",
            "https://flix-music.vercel.app/manifest.json",
            "https://flix-music.vercel.app/configure",
            "Instalación rápida: stremio://flix-music.vercel.app/manifest.json",
            true
        ),
        new MusicAddonInfo(
            "kodi_mp3_streams",
            "KODI",
            "Transmisiones MP3 (MP3 Streams)",
            "Addon clásico de música para Kodi con acceso a artistas, álbumes y listas de éxitos.",
            "https://repo.redwizard.xyz",
            "https://repo.redwizard.xyz",
            "En Kodi: Ajustes > Explorador > Añadir fuente (https://repo.redwizard.xyz) > Instalar repositorio > Complementos de música > MP3 Streams.",
            false
        ),
        new MusicAddonInfo(
            "kodi_music_box",
            "KODI",
            "Caja de música (Music Box)",
            "Recomendado para buscar y reproducir casi cualquier canción y videoclip musical dentro de Kodi.",
            "https://kodi.tv/addons/omega/category/music-addons/",
            "https://kodi.tv/addons/omega/category/music-addons/",
            "No tiene una web oficial fija; revisa el repositorio activo o usa la búsqueda de Music Box desde el directorio Kodi.",
            false
        ),
        new MusicAddonInfo(
            "kodi_youtube",
            "KODI",
            "YouTube (Complemento oficial Kodi)",
            "Addon oficial de YouTube para Kodi: permite buscar y reproducir canciones y videoclips musicales.",
            "https://kodi.wiki/view/Add-on:YouTube",
            "https://kodi.wiki/view/Add-on:YouTube",
            "Ruta en Kodi: Ajustes > Complementos > Instalar desde repositorio > Repositorio de complementos Kodi > Complementos de vídeo > YouTube.",
            false
        ),
        new MusicAddonInfo(
            "kodi_omega_music_dir",
            "KODI",
            "Directorio Oficial Música Kodi Omega",
            "Catálogo web oficial de addons musicales gratuitos de Kodi (Spotify, SoundCloud, Bandcamp, Radio, etc.).",
            "https://kodi.tv/addons/omega/category/music-addons/",
            "https://kodi.tv/addons/omega/category/music-addons/",
            "Abre el directorio oficial para explorar y copiar repositorios musicales compatibles.",
            false
        ),
        new MusicAddonInfo(
            "cs_invidious_music",
            "CLOUDSTREAM",
            "Extensión Invidious (MegaRepo)",
            "Extensión popular para CloudStream que accede a YouTube y YouTube Music sin anuncios mediante Invidious.",
            "https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json",
            "https://cloudstream.miraheze.org/wiki/List_of_extensions",
            "Pega el repo en CloudStream > Extensiones > Repositorios e instala Invidious. En NEXUS ya funciona nativamente.",
            false
        ),
        new MusicAddonInfo(
            "aniyomi_seanime_metrolist",
            "ANIYOMI / SEANIME",
            "Metrolist (Alternativa Android YouTube Music)",
            "Aniyomi/Anyyomi (anime/manga) y Seanime (servidor anime/manga) no incluyen addons musicales; Metrolist ofrece streaming y descargas de YouTube Music.",
            "https://github.com/mostafaalagamy/Metrolist/releases",
            "https://github.com/mostafaalagamy/Metrolist",
            "Motor YouTube Music sin anuncios también integrado nativamente aquí para reproducir y descargar gratis en M4A/MP3.",
            false
        )
    );

    private static final String[] AUDIUS_HOSTS = {
        "https://discoveryprovider.audius.co",
        "https://audius-discovery-1.altego.net",
        "https://dn1.monophonic.digital"
    };

    private NexusMusicEngine() { }

    /** Pre-seeds Crunch and Flix-Music manifests if missing so Stremio music catalogs work out-of-the-box. */
    static void ensureMusicAddonsSeeded() {
        try {
            StremioAddons.seedDefaultStreamAddons();
        } catch (Throwable ignored) { }
    }

    static MusicSearchResult searchOnline(String query, String filterSource) {
        MusicSearchResult res = new MusicSearchResult();
        String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            res.error = "Escribe el nombre de una canción, artista o álbum.";
            return res;
        }
        String src = filterSource == null ? "all" : filterSource.toLowerCase(Locale.ROOT);
        Set<String> dedup = new LinkedHashSet<>();
        List<String> usedSources = new ArrayList<>();

        // 1. YouTube Music / Piped ("music_songs") & Invidious (Audio + Video clips, M4A download!)
        if ("all".equals(src) || "ytmusic".equals(src)) {
            int before = res.tracks.size();
            searchPipedMusic(q, res.tracks, dedup);
            if (res.tracks.size() == before) {
                searchYouTubeMusicFallback(q, res.tracks, dedup);
            }
            if (res.tracks.size() > before) usedSources.add("YouTube Music");
        }

        // 2. Stremio Crunch Music Addon (`stremio-crunch-addon.onrender.com`)
        if ("all".equals(src) || "crunch".equals(src) || "stremio".equals(src)) {
            int before = res.tracks.size();
            searchStremioMusicCatalog("https://stremio-crunch-addon.onrender.com", "Crujido (Crunch)", q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("Crunch");
        }

        // 3. Stremio Flix-Music (`flix-music.vercel.app`)
        if ("all".equals(src) || "flix".equals(src) || "stremio".equals(src)) {
            int before = res.tracks.size();
            searchStremioMusicCatalog("https://flix-music.vercel.app", "Flix-Música", q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("Flix-Música");
        }

        // 4. SoundCloud Public Search + Hydration / Direct Audio Resolution
        if ("all".equals(src) || "soundcloud".equals(src)) {
            int before = res.tracks.size();
            searchSoundCloud(q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("SoundCloud");
        }

        // 5. Audius Free Open Streaming API (direct playable MP3 endpoints)
        if ("all".equals(src) || "audius".equals(src)) {
            int before = res.tracks.size();
            searchAudius(q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("Audius");
        }

        // 6. Spotify Metadata Bridge (iTunes/Last.fm/Spotify query -> instant playable YT Music / Crunch stream)
        if ("spotify".equals(src) || ("all".equals(src) && res.tracks.size() < 4)) {
            int before = res.tracks.size();
            searchItunesMetadata(q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("Catálogo Global");
        }

        if (res.tracks.isEmpty()) {
            res.error = "Sin resultados en línea para \"" + q + "\". Prueba otra palabra o verifica tu conexión.";
        } else {
            res.sourceSummary = String.join(" · ", usedSources);
        }
        return res;
    }

    static List<MusicTrack> fetchTrendingMusic() {
        List<MusicTrack> list = new ArrayList<>();
        Set<String> dedup = new LinkedHashSet<>();
        try {
            // Try Audius trending first (direct MP3 streams) + Flix-Music catalog + YouTube Music trending
            searchAudiusTrending(list, dedup);
            if (list.size() < 10) {
                YouTubeEngine.FeedResult yt = YouTubeEngine.search("Top Music Hits", "music", null);
                for (YouTubeEngine.VideoItem v : yt.videos) {
                    MusicTrack t = new MusicTrack();
                    t.id = "yt:" + v.videoId;
                    t.videoId = v.videoId;
                    t.title = v.title;
                    t.artist = v.channelName;
                    t.duration = v.durationText;
                    t.thumbnail = v.bestThumb();
                    t.source = "YouTube Music";
                    t.directExt = "m4a";
                    if (dedup.add(t.id)) list.add(t);
                    if (list.size() >= 25) break;
                }
            }
        } catch (Throwable ignored) { }
        return list;
    }

    /** Resolves playable + downloadable direct audio stream (M4A / MP3 / OPUS) for any search result. */
    static MusicTrack resolveAudioStream(MusicTrack track) {
        if (track == null) return null;
        if (track.directAudioUrl != null && !track.directAudioUrl.isEmpty() && !"null".equals(track.directAudioUrl)) {
            return track;
        }
        // 1. Stremio Crunch / Flix-Music /stream endpoint
        if (("Crujido (Crunch)".equals(track.source) || "Flix-Música".equals(track.source))
            && !track.stremioId.isEmpty() && !track.sourcePageUrl.isEmpty()) {
            try {
                String streamUrl = track.sourcePageUrl + "/stream/" + Uri.encode(track.stremioType) + "/" + Uri.encode(track.stremioId) + ".json";
                String raw = httpGet(streamUrl, 5000, 9000);
                if (raw != null && raw.trim().startsWith("{")) {
                    JSONArray arr = new JSONObject(raw).optJSONArray("streams");
                    if (arr != null) {
                        for (int i = 0; i < arr.length(); i++) {
                            JSONObject s = arr.optJSONObject(i);
                            if (s == null) continue;
                            String u = s.optString("url", "");
                            String yt = s.optString("ytId", "");
                            if (!u.isEmpty()) {
                                track.directAudioUrl = u;
                                track.directExt = u.toLowerCase(Locale.ROOT).contains(".m4a") ? "m4a"
                                    : u.toLowerCase(Locale.ROOT).contains(".flac") ? "flac" : "mp3";
                                return track;
                            }
                            if (!yt.isEmpty() && track.videoId.isEmpty()) {
                                track.videoId = yt;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }

        // 2. SoundCloud link hydration
        if ("SoundCloud".equals(track.source) && !track.sourcePageUrl.isEmpty()) {
            NexusLinkDownloader.ResolvedLink sc = NexusLinkDownloader.analyzeSoundCloud(track.sourcePageUrl);
            if (sc != null && !sc.streams.isEmpty()) {
                for (NexusLinkDownloader.DownloadOption opt : sc.streams) {
                    if (!opt.url.isEmpty()) {
                        track.directAudioUrl = opt.url;
                        track.directExt = opt.ext.isEmpty() ? "mp3" : opt.ext;
                        track.headersJson = opt.headersJson;
                        return track;
                    }
                }
            }
        }

        // 3. Direct YouTube videoId -> InnerTube / Piped / Invidious best M4A Audio
        if (!track.videoId.isEmpty()) {
            YouTubeEngine.PlaybackBundle b = YouTubeEngine.resolvePlayback(track.videoId);
            for (YouTubeEngine.StreamOption s : b.streams) {
                if (s.isAudioOnly && !s.url.isEmpty()) {
                    track.directAudioUrl = s.url;
                    track.directExt = s.ext.isEmpty() ? "m4a" : s.ext;
                    track.headersJson = s.headersJson;
                    return track;
                }
            }
            if (!b.bestDlAudioUrl.isEmpty()) {
                track.directAudioUrl = b.bestDlAudioUrl;
                track.directExt = "m4a";
                return track;
            }
            if (!b.bestPlayUrl.isEmpty()) {
                track.directAudioUrl = b.bestPlayUrl;
                track.directExt = b.bestPlayUrl.contains(".m3u8") ? "ts" : "mp4";
                return track;
            }
        }

        // 4. Cross-resolve metadata track ("Flix-Música", "Catálogo Global", SoundCloud fallback) via YouTube Music Search -> Audio
        String q = (track.title + " " + track.artist + " audio").trim();
        if (!q.isEmpty()) {
            List<MusicTrack> fallback = new ArrayList<>();
            searchPipedMusic(q, fallback, new LinkedHashSet<>());
            if (fallback.isEmpty()) searchYouTubeMusicFallback(q, fallback, new LinkedHashSet<>());
            for (MusicTrack cand : fallback) {
                if (!cand.videoId.isEmpty()) {
                    YouTubeEngine.PlaybackBundle b = YouTubeEngine.resolvePlayback(cand.videoId);
                    if (!b.bestDlAudioUrl.isEmpty()) {
                        track.directAudioUrl = b.bestDlAudioUrl;
                        track.directExt = "m4a";
                        return track;
                    }
                    for (YouTubeEngine.StreamOption s : b.streams) {
                        if (!s.url.isEmpty()) {
                            track.directAudioUrl = s.url;
                            track.directExt = s.isAudioOnly ? "m4a" : "mp4";
                            return track;
                        }
                    }
                }
            }
        }
        // 5. Embedded yt-dlp fallback for any track URL (YouTube, SoundCloud, Bandcamp, etc.)
        if (App.app != null && (track.directAudioUrl == null || track.directAudioUrl.isEmpty())) {
            String target = !track.sourcePageUrl.isEmpty() ? track.sourcePageUrl
                : (!track.videoId.isEmpty() ? "https://www.youtube.com/watch?v=" + track.videoId : "");
            if (YtDlpEngine.isSupportedUrl(target)) {
                YtDlpEngine.ResolvedMedia rm = YtDlpEngine.resolve(App.app, target, true);
                if (rm != null && !rm.directPlayUrl.isEmpty()) {
                    track.directAudioUrl = rm.directPlayUrl;
                    track.directExt = rm.directExt.isEmpty() ? "m4a" : rm.directExt;
                    return track;
                }
            }
        }
        return track;
    }

    private static void searchPipedMusic(String q, List<MusicTrack> out, Set<String> dedup) {
        for (String base : YouTubeEngine.PIPED_INSTANCES) {
            try {
                String raw = httpGet(base + "/search?q=" + Uri.encode(q) + "&filter=music_songs", 4500, 8000);
                if (raw == null || !raw.trim().startsWith("{")) continue;
                JSONArray items = new JSONObject(raw).optJSONArray("items");
                if (items == null) continue;
                int added = 0;
                for (int i = 0; i < items.length() && added < 18; i++) {
                    JSONObject o = items.optJSONObject(i);
                    if (o == null) continue;
                    String url = o.optString("url", "");
                    String vid = extractYtId(url);
                    if (vid.isEmpty()) continue;
                    if (!dedup.add("yt:" + vid)) continue;
                    MusicTrack t = new MusicTrack();
                    t.id = "yt:" + vid;
                    t.videoId = vid;
                    t.title = o.optString("title", "");
                    t.artist = o.optString("uploaderName", "");
                    long sec = o.optLong("duration", 0L);
                    t.duration = formatSec(sec);
                    t.thumbnail = o.optString("thumbnail", "https://i.ytimg.com/vi/" + vid + "/hqdefault.jpg");
                    t.source = "YouTube Music";
                    t.directExt = "m4a";
                    out.add(t);
                    added++;
                }
                if (added > 0) return;
            } catch (Exception ignored) { }
        }
    }

    private static void searchYouTubeMusicFallback(String q, List<MusicTrack> out, Set<String> dedup) {
        try {
            YouTubeEngine.FeedResult feed = YouTubeEngine.search(q + " music", "all", null);
            int added = 0;
            for (YouTubeEngine.VideoItem v : feed.videos) {
                if (v.videoId.isEmpty() || !dedup.add("yt:" + v.videoId)) continue;
                MusicTrack t = new MusicTrack();
                t.id = "yt:" + v.videoId;
                t.videoId = v.videoId;
                t.title = v.title;
                t.artist = v.channelName;
                t.duration = v.durationText;
                t.thumbnail = v.bestThumb();
                t.source = "YouTube Music";
                t.directExt = "m4a";
                out.add(t);
                if (++added >= 15) break;
            }
        } catch (Throwable ignored) { }
    }

    private static void searchStremioMusicCatalog(String baseUrl, String label, String q, List<MusicTrack> out, Set<String> dedup) {
        try {
            String mRaw = httpGet(baseUrl + "/manifest.json", 4000, 7500);
            if (mRaw == null || !mRaw.trim().startsWith("{")) return;
            JSONObject manifest = new JSONObject(mRaw);
            JSONArray catalogs = manifest.optJSONArray("catalogs");
            if (catalogs == null || catalogs.length() == 0) return;
            String catType = "music";
            String catId = "";
            for (int i = 0; i < catalogs.length(); i++) {
                JSONObject c = catalogs.optJSONObject(i);
                if (c == null) continue;
                String id = c.optString("id", "");
                String type = c.optString("type", "music");
                if (catId.isEmpty()) { catType = type; catId = id; }
                String extraStr = String.valueOf(c.optJSONArray("extra"));
                if (extraStr.contains("search")) {
                    catType = type;
                    catId = id;
                    break;
                }
            }
            if (catId.isEmpty()) return;
            String catUrl = baseUrl + "/catalog/" + Uri.encode(catType) + "/" + Uri.encode(catId) + "/search=" + Uri.encode(q) + ".json";
            String cRaw = httpGet(catUrl, 4500, 8500);
            if (cRaw == null || !cRaw.trim().startsWith("{")) return;
            JSONArray metas = new JSONObject(cRaw).optJSONArray("metas");
            if (metas == null) return;
            int added = 0;
            for (int i = 0; i < metas.length() && added < 12; i++) {
                JSONObject m = metas.optJSONObject(i);
                if (m == null) continue;
                String id = m.optString("id", "");
                String name = m.optString("name", "");
                if (name.isEmpty()) continue;
                String key = label + ":" + id + ":" + name.toLowerCase(Locale.ROOT);
                if (!dedup.add(key)) continue;
                MusicTrack t = new MusicTrack();
                t.id = key;
                t.title = name;
                t.artist = m.optString("artist", m.optString("description", label));
                t.thumbnail = m.optString("poster", m.optString("logo", ""));
                t.source = label;
                t.stremioId = id;
                t.stremioType = m.optString("type", catType);
                t.sourcePageUrl = baseUrl;
                t.directExt = "mp3";
                out.add(t);
                added++;
            }
        } catch (Throwable ignored) { }
    }

    private static void searchAudius(String q, List<MusicTrack> out, Set<String> dedup) {
        for (String host : AUDIUS_HOSTS) {
            try {
                String raw = httpGet(host + "/v1/tracks/search?query=" + Uri.encode(q) + "&app_name=NEXUS", 4500, 8000);
                if (raw == null || !raw.trim().startsWith("{")) continue;
                JSONArray data = new JSONObject(raw).optJSONArray("data");
                if (data == null) continue;
                int added = 0;
                for (int i = 0; i < data.length() && added < 10; i++) {
                    JSONObject o = data.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("id", "");
                    String title = o.optString("title", "");
                    if (id.isEmpty() || title.isEmpty()) continue;
                    if (!dedup.add("audius:" + id)) continue;
                    JSONObject u = o.optJSONObject("user");
                    JSONObject art = o.optJSONObject("artwork");
                    MusicTrack t = new MusicTrack();
                    t.id = "audius:" + id;
                    t.title = title;
                    t.artist = u != null ? u.optString("name", "Audius") : "Audius";
                    t.duration = formatSec(o.optLong("duration", 0L));
                    t.thumbnail = art != null ? art.optString("480x480", art.optString("150x150", "")) : "";
                    t.source = "Audius";
                    t.directAudioUrl = host + "/v1/tracks/" + id + "/stream?app_name=NEXUS";
                    t.directExt = "mp3";
                    out.add(t);
                    added++;
                }
                if (added > 0) return;
            } catch (Exception ignored) { }
        }
    }

    private static void searchAudiusTrending(List<MusicTrack> out, Set<String> dedup) {
        for (String host : AUDIUS_HOSTS) {
            try {
                String raw = httpGet(host + "/v1/tracks/trending?app_name=NEXUS&limit=12", 4500, 8000);
                if (raw == null || !raw.trim().startsWith("{")) continue;
                JSONArray data = new JSONObject(raw).optJSONArray("data");
                if (data == null) continue;
                for (int i = 0; i < data.length(); i++) {
                    JSONObject o = data.optJSONObject(i);
                    if (o == null) continue;
                    String id = o.optString("id", "");
                    String title = o.optString("title", "");
                    if (id.isEmpty() || title.isEmpty() || !dedup.add("audius:" + id)) continue;
                    JSONObject u = o.optJSONObject("user");
                    JSONObject art = o.optJSONObject("artwork");
                    MusicTrack t = new MusicTrack();
                    t.id = "audius:" + id;
                    t.title = title;
                    t.artist = u != null ? u.optString("name", "Audius") : "Audius";
                    t.duration = formatSec(o.optLong("duration", 0L));
                    t.thumbnail = art != null ? art.optString("480x480", art.optString("150x150", "")) : "";
                    t.source = "Audius";
                    t.directAudioUrl = host + "/v1/tracks/" + id + "/stream?app_name=NEXUS";
                    t.directExt = "mp3";
                    out.add(t);
                }
                if (!out.isEmpty()) return;
            } catch (Exception ignored) { }
        }
    }

    private static void searchSoundCloud(String q, List<MusicTrack> out, Set<String> dedup) {
        try {
            // Query public SoundCloud search web page and inspect __sc_hydration track entries
            String html = httpGet("https://soundcloud.com/search/sounds?q=" + Uri.encode(q), 5000, 9000);
            if (html == null || html.isEmpty()) return;
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("<h2><a href=\"(/[^\"?#]+/[^\"?#]+)\">([^<]+)</a>").matcher(html);
            int added = 0;
            while (m.find() && added < 8) {
                String path = m.group(1);
                String title = android.text.Html.fromHtml(m.group(2), android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
                if (path == null || path.startsWith("/discover") || path.startsWith("/charts")) continue;
                String fullUrl = "https://soundcloud.com" + path;
                if (!dedup.add("sc:" + fullUrl)) continue;
                MusicTrack t = new MusicTrack();
                t.id = "sc:" + fullUrl;
                t.title = title;
                String[] parts = path.split("/");
                t.artist = parts.length > 1 ? parts[1] : "SoundCloud";
                t.source = "SoundCloud";
                t.sourcePageUrl = fullUrl;
                t.directExt = "mp3";
                out.add(t);
                added++;
            }
        } catch (Throwable ignored) { }
    }

    private static void searchItunesMetadata(String q, List<MusicTrack> out, Set<String> dedup) {
        try {
            String raw = httpGet("https://itunes.apple.com/search?term=" + Uri.encode(q) + "&media=music&limit=8", 4500, 8000);
            if (raw == null || !raw.trim().startsWith("{")) return;
            JSONArray results = new JSONObject(raw).optJSONArray("results");
            if (results == null) return;
            for (int i = 0; i < results.length(); i++) {
                JSONObject r = results.optJSONObject(i);
                if (r == null) continue;
                String track = r.optString("trackName", "");
                String artist = r.optString("artistName", "");
                if (track.isEmpty()) continue;
                String key = "cat:" + track.toLowerCase(Locale.ROOT) + ":" + artist.toLowerCase(Locale.ROOT);
                if (!dedup.add(key)) continue;
                MusicTrack t = new MusicTrack();
                t.id = key;
                t.title = track;
                t.artist = artist;
                t.duration = formatSec(r.optLong("trackTimeMillis", 0L) / 1000L);
                t.thumbnail = r.optString("artworkUrl100", "").replace("100x100", "300x300");
                t.source = "Spotify / Global";
                t.directExt = "m4a";
                out.add(t);
            }
        } catch (Throwable ignored) { }
    }

    static String extractYtId(String url) {
        if (url == null) return "";
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?:v=|/watch\\?v=|youtu\\.be/|/shorts/)([A-Za-z0-9_-]{11})").matcher(url);
        return m.find() ? m.group(1) : "";
    }

    static String formatSec(long sec) {
        if (sec <= 0L) return "";
        long m = sec / 60L, s = sec % 60L;
        return String.format(Locale.US, "%d:%02d", m, s);
    }

    static String httpGet(String url, int connectMs, int readMs) throws IOException {
        try {
            return execGet(url, connectMs, readMs, Proxy.NO_PROXY);
        } catch (IOException direct) {
            if (Warp.state == Warp.State.ON && Warp.port > 0) {
                return execGet(url, connectMs, readMs, Warp.proxyFor(Uri.parse(url).getHost()));
            }
            throw direct;
        }
    }

    private static String execGet(String url, int connectMs, int readMs, Proxy proxy) throws IOException {
        HttpURLConnection c = Warp.connect(url, proxy, NetSpeedGuard.connectTimeoutMs(connectMs), NetSpeedGuard.readTimeoutMs(readMs));
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36");
        c.setRequestProperty("Accept-Encoding", "gzip, deflate");
        int code = c.getResponseCode();
        if (code >= 400) throw new IOException("HTTP " + code);
        try (InputStream in = NetSpeedGuard.openDecodedStream(c)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toString(StandardCharsets.UTF_8.name());
        } finally {
            c.disconnect();
        }
    }
}
