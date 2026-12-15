package me.champdev.weblock;

import android.app.Activity;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Online & Multi-Addon Music Search / Stream / Free Download Engine for NEXUS Player.
 * Combines YouTube Music (NewPipeExtractor + InnerTube + Piped + Invidious + WebView fallback),
 * Dynamic Audius Discovery Nodes, SoundCloud, Archive.org Audio, Deezer/iTunes Metadata Bridge,
 * Curated 24/7 HTTPS Radio Stations, Stremio Crunch & Flix-Music, Kodi/CloudStream/Metrolist registries.
 */
final class NexusMusicEngine {

    static volatile String AUDIUS_DIRECTORY_URL = "https://api.audius.co";
    static volatile String DEEZER_SEARCH_URL = "https://api.deezer.com/search";
    static volatile String ARCHIVE_SEARCH_URL = "https://archive.org/advancedsearch.php";
    static volatile String ARCHIVE_META_BASE = "https://archive.org/metadata";
    static volatile String ARCHIVE_DOWNLOAD_BASE = "https://archive.org/download";

    private static volatile List<String> cachedAudiusHosts = Collections.emptyList();
    private static volatile long cachedAudiusHostsAt = 0L;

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

    static final class AudioCandidate {
        String url = "";
        String ext = "m4a";
        String mime = "";
        String headersJson = "{}";
        String sourceLabel = "";
        long sizeBytes = 0L;
        boolean verified = false;
    }

    static final class MusicTrack {
        String id = "";
        String title = "";
        String artist = "";
        String album = "";
        String duration = "";
        String thumbnail = "";
        String source = ""; // "YouTube Music", "Audius", "SoundCloud", "Archive.org", "Radio 24/7", "Crunch (Stremio)", etc.
        String videoId = ""; // YouTube ID when backed by YouTube/Piped/Invidious
        String directAudioUrl = "";
        String directExt = "m4a";
        String stremioId = "";
        String stremioType = "music";
        String headersJson = "{}";
        String sourcePageUrl = "";
        String localPath = "";
        String audiusTrackId = "";
        boolean isLive = false;
        final List<AudioCandidate> candidates = new ArrayList<>();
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

    private static final String[] AUDIUS_STATIC_HOSTS = {
        "https://discoveryprovider.audius.co",
        "https://discoveryprovider2.audius.co",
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

    static List<String> getAudiusHosts() {
        long now = System.currentTimeMillis();
        if (!cachedAudiusHosts.isEmpty() && (now - cachedAudiusHostsAt) < 10 * 60_000L) {
            return cachedAudiusHosts;
        }
        Set<String> hosts = new LinkedHashSet<>();
        try {
            String raw = httpGet(AUDIUS_DIRECTORY_URL, 3500, 5000);
            if (raw != null && raw.trim().startsWith("{")) {
                JSONArray arr = new JSONObject(raw).optJSONArray("data");
                if (arr != null) {
                    for (int i = 0; i < arr.length() && hosts.size() < 6; i++) {
                        String h = arr.optString(i, "").trim();
                        if (h.startsWith("http")) {
                            if (h.endsWith("/")) h = h.substring(0, h.length() - 1);
                            hosts.add(h);
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        Collections.addAll(hosts, AUDIUS_STATIC_HOSTS);
        List<String> out = new ArrayList<>(hosts);
        cachedAudiusHosts = Collections.unmodifiableList(out);
        cachedAudiusHostsAt = now;
        return out;
    }

    static void resetTestCaches() {
        cachedAudiusHosts = Collections.emptyList();
        cachedAudiusHostsAt = 0L;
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

        // 1. YouTube Music (NewPipeExtractor + Piped "music_songs" + InnerTube)
        if ("all".equals(src) || "ytmusic".equals(src)) {
            int before = res.tracks.size();
            searchYouTubeMusicDirect(q, res.tracks, dedup);
            if (res.tracks.size() == before) {
                searchPipedMusic(q, res.tracks, dedup);
            }
            if (res.tracks.size() > before) usedSources.add("YouTube Music");
        }

        // 2. Audius Free Open Streaming API (Dynamic Discovery Nodes + direct MP3)
        if ("all".equals(src) || "audius".equals(src)) {
            int before = res.tracks.size();
            searchAudius(q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("Audius");
        }

        // 3. SoundCloud Public Search + Hydration / Audio Resolution
        if ("all".equals(src) || "soundcloud".equals(src)) {
            int before = res.tracks.size();
            searchSoundCloud(q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("SoundCloud");
        }

        // 4. Stremio Crunch & Flix-Music
        if ("all".equals(src) || "crunch".equals(src) || "stremio".equals(src)) {
            int before = res.tracks.size();
            searchStremioMusicCatalog("https://stremio-crunch-addon.onrender.com", "Crujido (Crunch)", q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("Crunch");
        }
        if ("all".equals(src) || "flix".equals(src) || "stremio".equals(src)) {
            int before = res.tracks.size();
            searchStremioMusicCatalog("https://flix-music.vercel.app", "Flix-Música", q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("Flix-Música");
        }

        // 5. Internet Archive Audio Library (Full-length legal MP3/OGG concerts, jazz, indie, retro)
        if ("all".equals(src) || "archive".equals(src)) {
            int before = res.tracks.size();
            searchArchiveAudio(q, res.tracks, dedup);
            if (res.tracks.size() > before) usedSources.add("Archive.org");
        }

        // 6. Deezer / iTunes Global Metadata Bridge (Full-track resolved via YouTube Music / Audius)
        if ("spotify".equals(src) || "deezer".equals(src) || ("all".equals(src) && res.tracks.size() < 6)) {
            int before = res.tracks.size();
            searchDeezerMetadata(q, res.tracks, dedup);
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
        return fetchMoodOrRadio("trending");
    }

    /** Loads curated 24/7 radio stations, genre feeds, or trending music tracks ready to play immediately. */
    static List<MusicTrack> fetchMoodOrRadio(String moodKey) {
        String key = moodKey == null ? "trending" : moodKey.toLowerCase(Locale.ROOT);
        if ("radio".equals(key)) {
            return buildCuratedRadioStations();
        }
        List<MusicTrack> list = new ArrayList<>();
        Set<String> dedup = new LinkedHashSet<>();
        try {
            if ("trending".equals(key)) {
                searchAudiusTrending(list, dedup);
                if (list.size() < 12) {
                    searchYouTubeMusicDirect("Top Music Hits 2025", list, dedup);
                }
            } else {
                String q;
                if ("lofi".equals(key)) q = "lofi hip hop beats chill study";
                else if ("urbano".equals(key)) q = "reggaeton urbano latin hits";
                else if ("rock".equals(key)) q = "rock classics alternative hits";
                else if ("anime".equals(key)) q = "anime opening ost jpop";
                else if ("phonk".equals(key)) q = "phonk gaming electronic bass";
                else q = key + " music";

                searchAudius(q, list, dedup);
                if (list.size() < 14) {
                    searchYouTubeMusicDirect(q, list, dedup);
                }
                if (list.isEmpty()) {
                    searchPipedMusic(q, list, dedup);
                }
            }
        } catch (Throwable ignored) { }
        if (list.isEmpty()) {
            list.addAll(buildCuratedRadioStations());
        }
        return list;
    }

    static List<MusicTrack> buildCuratedRadioStations() {
        List<MusicTrack> list = new ArrayList<>();
        String[][] stations = {
            {"radio_groove", "SomaFM · Groove Salad", "Ambient / Downtempo 24/7", "https://ice1.somafm.com/groovesalad-128-mp3", "https://api.somafm.com/logos/512/groovesalad512.png"},
            {"radio_lofi", "SomaFM · Vaporwaves", "Lo-Fi / Synth / Chillwave", "https://ice1.somafm.com/vaporwaves-128-mp3", "https://api.somafm.com/logos/512/vaporwaves512.png"},
            {"radio_lush", "SomaFM · Lush", "Vocals & Dreamy Electronica", "https://ice1.somafm.com/lush-128-mp3", "https://api.somafm.com/logos/512/lush512.png"},
            {"radio_defcon", "SomaFM · DEF CON Radio", "Cyberpunk / Hacker Beats", "https://ice1.somafm.com/defcon-128-mp3", "https://api.somafm.com/logos/512/defcon512.png"},
            {"radio_spacestation", "SomaFM · Space Station", "Spaced-Out Mid-Tempo Electronica", "https://ice1.somafm.com/spacestation-128-mp3", "https://api.somafm.com/logos/512/spacestation512.png"},
            {"radio_indie", "SomaFM · Indie Pop Rocks!", "Indie Rock / Alt 24/7", "https://ice1.somafm.com/indiepop-128-mp3", "https://api.somafm.com/logos/512/indiepop512.png"},
            {"radio_rp", "Radio Paradise · Main Mix", "Eclectic Hi-Fi Rock/World", "https://stream.radioparadise.com/aac-320", "https://radioparadise.com/apple-touch-icon.png"}
        };
        for (String[] s : stations) {
            MusicTrack t = new MusicTrack();
            t.id = s[0];
            t.title = s[1];
            t.artist = s[2];
            t.album = "Radio En Vivo";
            t.duration = "EN VIVO";
            t.directAudioUrl = s[3];
            t.directExt = s[3].contains("aac") ? "aac" : "mp3";
            t.thumbnail = s[4];
            t.source = "Radio 24/7";
            t.isLive = true;
            list.add(t);
        }
        return list;
    }

    /**
     * Resolves an ordered, validated list of playable AudioCandidates (primary + failovers).
     * Never stops at an unverified prefilled URL; populates track.candidates & best candidate fields.
     */
    static List<AudioCandidate> resolveAudioCandidates(MusicTrack track) {
        return resolveAudioCandidates(track, null);
    }

    static List<AudioCandidate> resolveAudioCandidates(MusicTrack track, Activity webFallbackHost) {
        List<AudioCandidate> out = new ArrayList<>();
        if (track == null) return out;
        Set<String> seenUrls = new LinkedHashSet<>();

        // 0. Local file / content URI -> immediate local candidate
        String localCandidateUrl = !track.localPath.isEmpty() ? ("file://" + track.localPath) : track.directAudioUrl;
        if (localCandidateUrl != null && (localCandidateUrl.startsWith("file://") || localCandidateUrl.startsWith("content://"))) {
            AudioCandidate c = new AudioCandidate();
            c.url = localCandidateUrl;
            c.ext = track.directExt.isEmpty() ? guessExtFromUrl(localCandidateUrl, "mp3") : track.directExt;
            c.sourceLabel = "Archivo Local";
            c.verified = true;
            addCandidateUnique(out, seenUrls, c);
            syncTrackCandidates(track, out);
            return out;
        }

        // 1. Live radio stream
        if (track.isLive && track.directAudioUrl != null && !track.directAudioUrl.isEmpty()) {
            AudioCandidate c = makeHttpCandidate(track.directAudioUrl, track.directExt, track.headersJson, track.source, 0L, false);
            addCandidateUnique(out, seenUrls, c);
            syncTrackCandidates(track, out);
            return out;
        }

        // 2. If directAudioUrl was pre-populated (e.g. Audius, Archive, direct MP3) — probe & collect alternate hosts!
        if (track.directAudioUrl != null && !track.directAudioUrl.isEmpty() && !"null".equals(track.directAudioUrl)) {
            AudioCandidate c = makeHttpCandidate(track.directAudioUrl, track.directExt, track.headersJson,
                track.source.isEmpty() ? "Stream Directo" : track.source, 0L, true);
            if (c != null) addCandidateUnique(out, seenUrls, c);

            // Alternate healthy Audius discovery nodes if primary host fails or throttles
            if ("Audius".equals(track.source) || !track.audiusTrackId.isEmpty() || track.id.startsWith("audius:")) {
                String aid = !track.audiusTrackId.isEmpty() ? track.audiusTrackId : track.id.replace("audius:", "");
                if (!aid.isEmpty()) {
                    for (String host : getAudiusHosts()) {
                        String u = host + "/v1/tracks/" + aid + "/stream?app_name=NEXUS";
                        if (seenUrls.contains(u)) continue;
                        AudioCandidate alt = makeHttpCandidate(u, "mp3", "{}", "Audius (" + safeHost(host) + ")", 0L, true);
                        if (alt != null) addCandidateUnique(out, seenUrls, alt);
                        if (out.size() >= 3) break;
                    }
                }
            }
        }

        // 3. Stremio Crunch / Flix-Music /stream endpoint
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
                            if (u.isEmpty()) u = s.optString("externalUrl", "");
                            String yt = s.optString("ytId", "");
                            if (!u.isEmpty() && !u.contains("youtube.com/") && !u.contains("youtu.be/")) {
                                String hdrs = extractBehaviorHeadersJson(s);
                                String ext = guessExtFromUrl(u, "mp3");
                                AudioCandidate c = makeHttpCandidate(u, ext, hdrs, track.source, 0L, out.isEmpty());
                                if (c != null) addCandidateUnique(out, seenUrls, c);
                            } else if (!u.isEmpty() && yt.isEmpty()) {
                                yt = extractYtId(u);
                            }
                            if (!yt.isEmpty() && track.videoId.isEmpty()) {
                                track.videoId = yt;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) { }
        }

        // 4. Internet Archive metadata -> direct MP3/OGG files
        if ("Archive.org".equals(track.source) && !track.sourcePageUrl.isEmpty() && out.isEmpty()) {
            resolveArchiveCandidates(track, out, seenUrls);
        }

        // 5. SoundCloud link hydration
        if ("SoundCloud".equals(track.source) && !track.sourcePageUrl.isEmpty()) {
            NexusLinkDownloader.ResolvedLink sc = NexusLinkDownloader.analyzeSoundCloud(track.sourcePageUrl);
            if (sc != null) {
                for (NexusLinkDownloader.DownloadOption opt : sc.streams) {
                    if (opt.url == null || opt.url.isEmpty()) continue;
                    String ext = opt.ext.isEmpty() ? "mp3" : opt.ext;
                    boolean needProbe = !ext.equalsIgnoreCase("ts") && !opt.url.contains(".m3u8");
                    AudioCandidate c = makeHttpCandidate(opt.url, ext, opt.headersJson, "SoundCloud (" + ext.toUpperCase(Locale.ROOT) + ")", opt.sizeBytes, needProbe);
                    if (c != null) addCandidateUnique(out, seenUrls, c);
                }
            }
        }

        // 6. YouTube videoId -> NewPipe / InnerTube / Piped / Invidious -> WebView fallback if needed
        if (!track.videoId.isEmpty()) {
            collectYouTubeCandidates(track.videoId, webFallbackHost, out, seenUrls, "YouTube Music");
        }

        // 7. Cross-resolve backup candidates by Title + Artist ONLY if primary resolution yielded zero working sources
        if (out.isEmpty()) {
            String cleanTitle = OnlineMediaMeta.cleanQueryToken(track.title);
            String cleanArtist = OnlineMediaMeta.cleanArtistToken(track.artist);
            String q = (cleanTitle + (cleanArtist.isEmpty() ? "" : " " + cleanArtist)).trim();
            if (!q.isEmpty()) {
                List<MusicTrack> backups = new ArrayList<>();
                searchYouTubeMusicDirect(q, backups, new LinkedHashSet<>());
                if (backups.isEmpty()) searchPipedMusic(q, backups, new LinkedHashSet<>());
                for (int i = 0; i < backups.size() && out.size() < 4; i++) {
                    MusicTrack cand = backups.get(i);
                    if (cand.videoId.isEmpty() || cand.videoId.equals(track.videoId)) continue;
                    int before = out.size();
                    collectYouTubeCandidates(cand.videoId, (out.isEmpty() && i == 0) ? webFallbackHost : null, out, seenUrls, "YouTube Music (Alternativa)");
                    if (out.size() > before && i >= 1) break;
                }
                if (out.isEmpty()) {
                    List<MusicTrack> audBackups = new ArrayList<>();
                    searchAudius(q, audBackups, new LinkedHashSet<>());
                    for (int i = 0; i < Math.min(2, audBackups.size()); i++) {
                        MusicTrack ab = audBackups.get(i);
                        AudioCandidate c = makeHttpCandidate(ab.directAudioUrl, "mp3", "{}", "Audius (Alternativa)", 0L, true);
                        if (c != null) addCandidateUnique(out, seenUrls, c);
                    }
                }
            }
        }

        syncTrackCandidates(track, out);
        return out;
    }

    /** Backwards-compatible single-track resolver returning track updated with primary valid stream. */
    static MusicTrack resolveAudioStream(MusicTrack track) {
        return resolveAudioStream(track, null);
    }

    static MusicTrack resolveAudioStream(MusicTrack track, Activity webFallbackHost) {
        if (track == null) return null;
        resolveAudioCandidates(track, webFallbackHost);
        return track;
    }

    private static void collectYouTubeCandidates(String videoId, Activity webFallbackHost,
                                                 List<AudioCandidate> out, Set<String> seenUrls, String sourcePrefix) {
        if (videoId == null || videoId.isEmpty()) return;
        YouTubeEngine.PlaybackBundle b = YouTubeEngine.resolvePlayback(videoId);
        if ((b.streams.isEmpty() && b.hlsUrl.isEmpty()) && webFallbackHost != null) {
            b = resolveYouTubeViaWebBlocking(webFallbackHost, b);
        }
        if (b == null) return;

        List<YouTubeEngine.StreamOption> audioOnly = new ArrayList<>();
        List<YouTubeEngine.StreamOption> muxed = new ArrayList<>();
        List<YouTubeEngine.StreamOption> hls = new ArrayList<>();
        for (YouTubeEngine.StreamOption s : b.streams) {
            if (s == null || s.url == null || s.url.isEmpty()) continue;
            if (s.isAudioOnly) audioOnly.add(s);
            else if (s.isHls || s.url.contains(".m3u8")) hls.add(s);
            else if (s.audioUrl == null || s.audioUrl.isEmpty()) muxed.add(s);
        }

        // Order M4A/MP4 audio first (broadest compatibility), then WEBM/Opus, then muxed MP4, then HLS
        for (YouTubeEngine.StreamOption s : audioOnly) {
            String ext = s.ext.isEmpty() ? "m4a" : s.ext;
            if ("m4a".equalsIgnoreCase(ext) || "mp4".equalsIgnoreCase(ext)) {
                AudioCandidate c = makeHttpCandidate(s.url, ext, s.headersJson, sourcePrefix + " (" + ext.toUpperCase(Locale.ROOT) + ")", s.sizeBytes, out.isEmpty());
                if (c != null) addCandidateUnique(out, seenUrls, c);
            }
        }
        for (YouTubeEngine.StreamOption s : audioOnly) {
            String ext = s.ext.isEmpty() ? "webm" : s.ext;
            if (!"m4a".equalsIgnoreCase(ext) && !"mp4".equalsIgnoreCase(ext)) {
                AudioCandidate c = makeHttpCandidate(s.url, ext, s.headersJson, sourcePrefix + " (" + ext.toUpperCase(Locale.ROOT) + ")", s.sizeBytes, false);
                if (c != null) addCandidateUnique(out, seenUrls, c);
            }
        }
        if (!b.bestDlAudioUrl.isEmpty()) {
            AudioCandidate c = makeHttpCandidate(b.bestDlAudioUrl, "m4a", "{}", sourcePrefix + " M4A", 0L, false);
            if (c != null) addCandidateUnique(out, seenUrls, c);
        }
        for (YouTubeEngine.StreamOption s : muxed) {
            AudioCandidate c = makeHttpCandidate(s.url, "mp4", s.headersJson, sourcePrefix + " MP4 Audio", s.sizeBytes, false);
            if (c != null) {
                addCandidateUnique(out, seenUrls, c);
                break;
            }
        }
        for (YouTubeEngine.StreamOption s : hls) {
            AudioCandidate c = makeHttpCandidate(s.url, "m3u8", s.headersJson, sourcePrefix + " HLS", 0L, false);
            if (c != null) {
                c.mime = "application/x-mpegURL";
                addCandidateUnique(out, seenUrls, c);
                break;
            }
        }
        if (!b.hlsUrl.isEmpty()) {
            AudioCandidate c = makeHttpCandidate(b.hlsUrl, "m3u8", "{}", sourcePrefix + " HLS", 0L, false);
            if (c != null) {
                c.mime = "application/x-mpegURL";
                addCandidateUnique(out, seenUrls, c);
            }
        }
    }

    private static YouTubeEngine.PlaybackBundle resolveYouTubeViaWebBlocking(Activity host, YouTubeEngine.PlaybackBundle b) {
        if (host == null || host.isFinishing() || host.isDestroyed() || b == null || b.videoId.isEmpty()) {
            return b;
        }
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<YouTubeEngine.PlaybackBundle> ref = new AtomicReference<>(b);
        try {
            YouTubeWebResolver.resolve(host, b, null, resolved -> {
                if (resolved != null) ref.set(resolved);
                latch.countDown();
            });
            latch.await(12, TimeUnit.SECONDS);
        } catch (Throwable ignored) { }
        return ref.get();
    }

    private static AudioCandidate makeHttpCandidate(String rawUrl, String ext, String headersJson,
                                                    String sourceLabel, long knownSize, boolean probeRedirect) {
        if (rawUrl == null || rawUrl.trim().isEmpty()) return null;
        String url = rawUrl.trim();
        String safeHeaders = (headersJson == null || headersJson.trim().isEmpty()) ? "{}" : headersJson.trim();
        if (probeRedirect && (url.startsWith("http://") || url.startsWith("https://"))) {
            ProbeResult pr = resolveRedirectsAndProbe(url, safeHeaders);
            if (pr.deadHttpError) {
                return null;
            }
            if (!pr.finalUrl.isEmpty()) {
                url = pr.finalUrl;
            }
            if (knownSize <= 0L && pr.contentLength > 0L) {
                knownSize = pr.contentLength;
            }
        }
        AudioCandidate c = new AudioCandidate();
        c.url = url;
        c.ext = (ext == null || ext.isEmpty()) ? guessExtFromUrl(url, "m4a") : ext;
        c.headersJson = safeHeaders;
        c.sourceLabel = sourceLabel == null ? "" : sourceLabel;
        c.sizeBytes = Math.max(0L, knownSize);
        c.verified = probeRedirect;
        return c;
    }

    static final class ProbeResult {
        String finalUrl = "";
        int statusCode = 0;
        long contentLength = 0L;
        boolean deadHttpError = false;
    }

    /** Follows HTTP 301/302/303/307/308 redirects (even cross-protocol) and checks stream availability. */
    static ProbeResult resolveRedirectsAndProbe(String startUrl, String headersJson) {
        ProbeResult out = new ProbeResult();
        out.finalUrl = startUrl;
        if (startUrl == null || (!startUrl.startsWith("http://") && !startUrl.startsWith("https://"))) {
            return out;
        }
        Map<String, String> hdrs = parseHeadersMap(headersJson);
        String cur = startUrl;
        try {
            for (int hop = 0; hop < 6; hop++) {
                HttpURLConnection c = Warp.connect(cur, Proxy.NO_PROXY,
                    NetSpeedGuard.connectTimeoutMs(3200), NetSpeedGuard.readTimeoutMs(4500));
                c.setInstanceFollowRedirects(false);
                c.setRequestMethod("GET");
                boolean hasUa = false;
                for (Map.Entry<String, String> e : hdrs.entrySet()) {
                    if ("User-Agent".equalsIgnoreCase(e.getKey())) hasUa = true;
                    c.setRequestProperty(e.getKey(), e.getValue());
                }
                if (!hasUa) {
                    c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36");
                }
                c.setRequestProperty("Range", "bytes=0-1023");
                int code = c.getResponseCode();
                out.statusCode = code;
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    c.disconnect();
                    if (loc != null && !loc.trim().isEmpty()) {
                        cur = new URL(new URL(cur), loc.trim()).toString();
                        out.finalUrl = cur;
                        continue;
                    }
                    break;
                }
                if (code == 403 || code == 404 || code == 410 || code >= 500) {
                    out.deadHttpError = true;
                    c.disconnect();
                    return out;
                }
                String cr = c.getHeaderField("Content-Range");
                if (cr != null && cr.contains("/")) {
                    try {
                        String tot = cr.substring(cr.lastIndexOf('/') + 1).trim();
                        if (!"*".equals(tot)) out.contentLength = Long.parseLong(tot);
                    } catch (Throwable ignored) { }
                }
                if (out.contentLength <= 0L) {
                    long cl = c.getContentLengthLong();
                    if (cl > 0L) out.contentLength = cl;
                }
                c.disconnect();
                out.finalUrl = cur;
                return out;
            }
        } catch (Throwable ignored) { }
        return out;
    }

    static Map<String, String> parseHeadersMap(String headersJson) {
        Map<String, String> map = new LinkedHashMap<>();
        if (headersJson == null || headersJson.trim().isEmpty() || "{}".equals(headersJson.trim())) {
            return map;
        }
        try {
            JSONObject obj = new JSONObject(headersJson);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = obj.optString(k, "");
                if (!k.isEmpty() && !v.isEmpty()) map.put(k, v);
            }
        } catch (Throwable ignored) { }
        return map;
    }

    private static void syncTrackCandidates(MusicTrack track, List<AudioCandidate> list) {
        track.candidates.clear();
        track.candidates.addAll(list);
        if (!list.isEmpty()) {
            AudioCandidate first = list.get(0);
            track.directAudioUrl = first.url;
            if (!first.ext.isEmpty()) track.directExt = first.ext;
            if (!first.headersJson.isEmpty()) track.headersJson = first.headersJson;
        } else if (track.directAudioUrl == null) {
            track.directAudioUrl = "";
        }
    }

    private static void addCandidateUnique(List<AudioCandidate> list, Set<String> seen, AudioCandidate c) {
        if (c == null || c.url == null || c.url.isEmpty()) return;
        if (seen.add(c.url)) list.add(c);
    }

    private static String extractBehaviorHeadersJson(JSONObject streamObj) {
        try {
            JSONObject bh = streamObj.optJSONObject("behaviorHints");
            if (bh == null) return "{}";
            JSONObject ph = bh.optJSONObject("proxyHeaders");
            if (ph == null) return "{}";
            JSONObject req = ph.optJSONObject("request");
            return req != null ? req.toString() : "{}";
        } catch (Throwable ignored) {
            return "{}";
        }
    }

    private static String guessExtFromUrl(String url, String fallback) {
        if (url == null) return fallback;
        String low = url.toLowerCase(Locale.ROOT);
        if (low.contains(".m3u8")) return "m3u8";
        if (low.contains(".mpd")) return "mpd";
        if (low.contains(".flac")) return "flac";
        if (low.contains(".ogg") || low.contains(".opus")) return "ogg";
        if (low.contains(".webm")) return "webm";
        if (low.contains(".mp3")) return "mp3";
        if (low.contains(".aac")) return "aac";
        if (low.contains(".wav")) return "wav";
        if (low.contains(".m4a")) return "m4a";
        if (low.contains(".mp4")) return "mp4";
        return fallback;
    }

    private static String safeHost(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h;
        } catch (Throwable ignored) {
            return "";
        }
    }

    // ---- Search Providers ----

    private static void searchYouTubeMusicDirect(String q, List<MusicTrack> out, Set<String> dedup) {
        try {
            YouTubeEngine.FeedResult feed = YouTubeEngine.search(q, "music", null);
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
                if (++added >= 18) break;
            }
        } catch (Throwable ignored) { }
    }

    private static void searchPipedMusic(String q, List<MusicTrack> out, Set<String> dedup) {
        for (String base : YouTubeEngine.PIPED_INSTANCES) {
            try {
                String raw = httpGet(base + "/search?q=" + Uri.encode(q) + "&filter=music_songs", 3500, 6500);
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

    private static void searchStremioMusicCatalog(String baseUrl, String label, String q, List<MusicTrack> out, Set<String> dedup) {
        try {
            String mRaw = httpGet(baseUrl + "/manifest.json", 3500, 6500);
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
            String cRaw = httpGet(catUrl, 4000, 7500);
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

    static void searchAudius(String q, List<MusicTrack> out, Set<String> dedup) {
        for (String host : getAudiusHosts()) {
            try {
                String raw = httpGet(host + "/v1/tracks/search?query=" + Uri.encode(q) + "&app_name=NEXUS", 3800, 7000);
                if (raw == null || !raw.trim().startsWith("{")) continue;
                JSONArray data = new JSONObject(raw).optJSONArray("data");
                if (data == null) continue;
                int added = 0;
                for (int i = 0; i < data.length() && added < 12; i++) {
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
                    t.audiusTrackId = id;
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
        for (String host : getAudiusHosts()) {
            try {
                String raw = httpGet(host + "/v1/tracks/trending?app_name=NEXUS&limit=14", 3800, 7000);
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
                    t.audiusTrackId = id;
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
            String html = httpGet("https://soundcloud.com/search/sounds?q=" + Uri.encode(q), 4500, 8000);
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

    static void searchArchiveAudio(String q, List<MusicTrack> out, Set<String> dedup) {
        try {
            String queryUrl = ARCHIVE_SEARCH_URL
                + "?q=" + Uri.encode("mediatype:(audio) AND (" + q + ")")
                + "&fl[]=identifier&fl[]=title&fl[]=creator&rows=8&output=json";
            String raw = httpGet(queryUrl, 3800, 7000);
            if (raw == null || !raw.trim().startsWith("{")) return;
            JSONObject resp = new JSONObject(raw).optJSONObject("response");
            if (resp == null) return;
            JSONArray docs = resp.optJSONArray("docs");
            if (docs == null) return;
            for (int i = 0; i < docs.length(); i++) {
                JSONObject d = docs.optJSONObject(i);
                if (d == null) continue;
                String id = d.optString("identifier", "").trim();
                String title = d.optString("title", "").trim();
                if (id.isEmpty() || title.isEmpty()) continue;
                if (!dedup.add("archive:" + id)) continue;
                MusicTrack t = new MusicTrack();
                t.id = "archive:" + id;
                t.title = title;
                t.artist = d.optString("creator", "Internet Archive");
                t.thumbnail = "https://archive.org/services/img/" + Uri.encode(id);
                t.source = "Archive.org";
                t.sourcePageUrl = id;
                t.directExt = "mp3";
                out.add(t);
            }
        } catch (Throwable ignored) { }
    }

    private static void resolveArchiveCandidates(MusicTrack track, List<AudioCandidate> out, Set<String> seenUrls) {
        try {
            String id = track.sourcePageUrl;
            String raw = httpGet(ARCHIVE_META_BASE + "/" + Uri.encode(id) + "/files", 4000, 7000);
            if (raw == null || !raw.trim().startsWith("{")) return;
            JSONArray files = new JSONObject(raw).optJSONArray("result");
            if (files == null) return;
            for (int i = 0; i < files.length() && out.size() < 4; i++) {
                JSONObject f = files.optJSONObject(i);
                if (f == null) continue;
                String name = f.optString("name", "");
                String low = name.toLowerCase(Locale.ROOT);
                if (!(low.endsWith(".mp3") || low.endsWith(".ogg") || low.endsWith(".m4a") || low.endsWith(".flac"))) {
                    continue;
                }
                long sz = 0L;
                try { sz = Long.parseLong(f.optString("size", "0")); } catch (Throwable ignored) { }
                String dl = ARCHIVE_DOWNLOAD_BASE + "/" + Uri.encode(id) + "/" + Uri.encode(name, "/");
                String ext = guessExtFromUrl(name, "mp3");
                AudioCandidate c = makeHttpCandidate(dl, ext, "{}", "Archive.org (" + ext.toUpperCase(Locale.ROOT) + ")", sz, out.isEmpty());
                if (c != null) addCandidateUnique(out, seenUrls, c);
            }
        } catch (Throwable ignored) { }
    }

    static void searchDeezerMetadata(String q, List<MusicTrack> out, Set<String> dedup) {
        try {
            String raw = httpGet(DEEZER_SEARCH_URL + "?q=" + Uri.encode(q) + "&limit=8", 3500, 6500);
            if (raw == null || !raw.trim().startsWith("{")) return;
            JSONArray data = new JSONObject(raw).optJSONArray("data");
            if (data == null) return;
            for (int i = 0; i < data.length(); i++) {
                JSONObject r = data.optJSONObject(i);
                if (r == null) continue;
                String title = r.optString("title", "");
                JSONObject art = r.optJSONObject("artist");
                JSONObject alb = r.optJSONObject("album");
                String artist = art != null ? art.optString("name", "") : "";
                if (title.isEmpty()) continue;
                String key = "cat:" + title.toLowerCase(Locale.ROOT) + ":" + artist.toLowerCase(Locale.ROOT);
                if (!dedup.add(key)) continue;
                MusicTrack t = new MusicTrack();
                t.id = key;
                t.title = title;
                t.artist = artist;
                t.album = alb != null ? alb.optString("title", "") : "";
                t.duration = formatSec(r.optLong("duration", 0L));
                t.thumbnail = alb != null ? alb.optString("cover_xl", alb.optString("cover_medium", "")) : "";
                t.source = "Spotify / Global";
                t.directExt = "m4a";
                out.add(t);
            }
        } catch (Throwable ignored) { }
    }

    private static void searchItunesMetadata(String q, List<MusicTrack> out, Set<String> dedup) {
        try {
            String raw = httpGet("https://itunes.apple.com/search?term=" + Uri.encode(q) + "&media=music&limit=8", 4000, 7000);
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
                t.album = r.optString("collectionName", "");
                t.duration = formatSec(r.optLong("trackTimeMillis", 0L) / 1000L);
                t.thumbnail = r.optString("artworkUrl100", "").replace("100x100", "500x500");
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
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0 Mobile Safari/537.36");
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
