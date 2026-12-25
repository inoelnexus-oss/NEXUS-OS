package me.champdev.weblock;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.net.HttpURLConnection;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Link-to-Video & Music Resolver for NEXUS.
 * Extracts playable & downloadable Video/Audio/Torrent streams from any URL
 * (YouTube, YouTube Music, SoundCloud, TikTok, Vimeo, Bandcamp, direct MP4/MKV/MP3/M4A,
 * HLS .m3u8, DASH .mpd, magnet/torrent, Stremio stream URLs, and generic HTML pages)
 * while exposing Offlinio (Stremio), SendToKodi, and CloudStream Invidious (MegaRepo).
 */
final class NexusLinkDownloader {

    static final class LinkAddonInfo {
        final String id;
        final String platform;
        final String name;
        final String description;
        final String pageUrl;
        final String extraUrl;
        final String note;

        LinkAddonInfo(String id, String platform, String name, String description,
                      String pageUrl, String extraUrl, String note) {
            this.id = id;
            this.platform = platform;
            this.name = name;
            this.description = description;
            this.pageUrl = pageUrl;
            this.extraUrl = extraUrl;
            this.note = note;
        }
    }

    static final class DownloadOption {
        String label = "";
        String url = "";
        String audioUrl = "";
        String ext = "mp4";
        int height;
        long sizeBytes;
        boolean isAudioOnly;
        boolean isTorrent;
        boolean isDash;
        String headersJson = "{}";
        String infoHash = "";
    }

    static final class ResolvedLink {
        String sourceUrl = "";
        String title = "";
        String thumbnail = "";
        String extractor = "";
        String error = "";
        final List<DownloadOption> streams = new ArrayList<>();
    }

    static final List<LinkAddonInfo> LINK_ADDON_CATALOG = java.util.Arrays.asList(
        new LinkAddonInfo(
            "stremio_offlinio",
            "STREMIO",
            "Offlinio (Descargador Universal)",
            "Convierte cualquier stream de Stremio o enlace compatible en una descarga nativa (Móvil, Escritorio, Web y Android TV).",
            "https://github.com/broddo-baggins/offlinio",
            "https://github.com/broddo-baggins/offlinio",
            "NEXUS ya incluye descarga nativa directa de cualquier stream Stremio / P2P Torrent / HLS / DASH / MP4."
        ),
        new LinkAddonInfo(
            "kodi_sendtokodi",
            "KODI",
            "SendToKodi (Extractor Web)",
            "Recibe enlaces desde navegador o app y reproduce/descarga sitios compatibles (YouTube, SoundCloud, Bandcamp, Vimeo, TikTok, etc.).",
            "https://firsttris.github.io/plugin.video.sendtokodi/",
            "https://firsttris.github.io/plugin.video.sendtokodi/",
            "El extractor integrado de NEXUS reproduce por URL siguiendo el mismo estándar multiproveedor."
        ),
        new LinkAddonInfo(
            "cs_invidious_link",
            "CLOUDSTREAM",
            "Extensión Invidious (MegaRepo)",
            "Accede al catálogo de YouTube/música sin anuncios.",
            "https://raw.githubusercontent.com/self-similarity/MegaRepo/builds/repo.json",
            "https://cloudstream.miraheze.org/wiki/List_of_extensions",
            "Repositorio oficial para CloudStream: self-similarity MegaRepo."
        )
    );

    private NexusLinkDownloader() { }

    static String extractFirstUrl(String text) {
        if (text == null) return "";
        String t = text.trim();
        if (t.isEmpty()) return "";
        if (t.startsWith("magnet:") || t.startsWith("stremio://") || t.startsWith("content://") || t.startsWith("file://")) {
            return t;
        }
        Matcher m = Pattern.compile("((?:https?|magnet|stremio)://[^\\s\"'<>]+)").matcher(t);
        if (m.find()) {
            String found = m.group(1);
            while (found.length() > 10 && ".,;:)]}".indexOf(found.charAt(found.length() - 1)) >= 0) {
                found = found.substring(0, found.length() - 1);
            }
            return found;
        }
        if (!t.contains(" ") && t.contains(".") && !t.startsWith("/")) return "https://" + t;
        return t;
    }

    /** Analyzes any pasted URL and returns Video/Audio/Torrent streams ready to play or download. */
    static ResolvedLink analyzeUrl(String rawInput) {
        ResolvedLink out = new ResolvedLink();
        String url = extractFirstUrl(rawInput);
        out.sourceUrl = url;
        if (url.isEmpty()) {
            out.error = "Pega un enlace válido (YouTube, TikTok, SoundCloud, Vimeo, Bandcamp, MP4, M3U8, Magnet…).";
            return out;
        }

        String low = url.toLowerCase(Locale.ROOT);

        // 1. Magnet / .torrent -> Direct P2P Download
        if (low.startsWith("magnet:") || low.endsWith(".torrent") || low.contains(".torrent?")) {
            String hash = TorrentEngine.extractHash(url);
            String dn = "";
            try {
                String safeUri = low.startsWith("magnet:?") ? "magnet://nx/?" + url.substring(8) : url;
                String qDn = Uri.parse(safeUri).getQueryParameter("dn");
                if (qDn != null) dn = qDn;
            } catch (Throwable ignored) { }
            out.title = !dn.isEmpty() ? dn : (!hash.isEmpty() ? "Torrent_" + hash.substring(0, Math.min(8, hash.length())) : "Torrent_NEXUS");
            out.extractor = "Offlinio / P2P Torrent";
            DownloadOption opt = new DownloadOption();
            opt.label = "⬇ Descargar Torrent completo (o ver mientras baja)";
            opt.url = url;
            opt.infoHash = hash;
            opt.ext = "mkv";
            opt.isTorrent = true;
            out.streams.add(opt);
            return out;
        }

        // 2. YouTube / YouTube Music / Shorts -> InnerTube + Piped + Invidious
        String ytId = NexusMusicEngine.extractYtId(url);
        if (ytId.isEmpty() && (low.contains("youtube.com/") || low.contains("youtu.be/"))) {
            try {
                String vParam = Uri.parse(url).getQueryParameter("v");
                if (vParam != null && vParam.length() == 11) ytId = vParam;
            } catch (Throwable ignored) { }
        }
        if (!ytId.isEmpty()) {
            YouTubeEngine.PlaybackBundle b = YouTubeEngine.resolvePlayback(ytId);
            out.title = b.title.isEmpty() ? ("YouTube_" + ytId) : b.title;
            out.thumbnail = b.thumbnail;
            out.extractor = "YouTube / Invidious / SendToKodi";
            for (YouTubeEngine.StreamOption so : b.streams) {
                if (so.url == null || so.url.isEmpty()) continue;
                DownloadOption opt = new DownloadOption();
                opt.label = so.label;
                opt.url = so.url;
                opt.audioUrl = so.audioUrl;
                opt.ext = so.ext.isEmpty() ? (so.isAudioOnly ? "m4a" : "mp4") : so.ext;
                opt.height = so.height;
                opt.sizeBytes = so.sizeBytes;
                opt.isAudioOnly = so.isAudioOnly;
                opt.headersJson = so.headersJson;
                out.streams.add(opt);
            }
            if (out.streams.isEmpty()) {
                out.error = b.error.isEmpty() ? "No se pudieron extraer streams de YouTube." : b.error;
            }
            return out;
        }

        // 3. SoundCloud -> Hydration MP3 / HLS + Audio search fallback
        if (low.contains("soundcloud.com/") || low.contains("on.soundcloud.com/")) {
            ResolvedLink sc = analyzeSoundCloud(url);
            if (!sc.streams.isEmpty()) return sc;
        }

        // 4. TikTok (Watermark-free MP4 + direct MP3)
        if (low.contains("tiktok.com/")) {
            ResolvedLink tt = analyzeTikTok(url);
            if (!tt.streams.isEmpty()) return tt;
        }

        // 5. Vimeo (Config progressive MP4 + HLS)
        if (low.contains("vimeo.com/")) {
            ResolvedLink vm = analyzeVimeo(url);
            if (!vm.streams.isEmpty()) return vm;
        }

        // 6. Bandcamp (Embedded tralbum MP3 streams)
        if (low.contains("bandcamp.com/")) {
            ResolvedLink bc = analyzeBandcamp(url);
            if (!bc.streams.isEmpty()) return bc;
        }

        // 6b. Spotify track URL -> oEmbed / HTML meta -> Audio stream candidates
        if (low.contains("open.spotify.com/") || low.contains("spotify.link/")) {
            ResolvedLink sp = analyzeSpotifyLink(url);
            if (!sp.streams.isEmpty()) return sp;
        }

        // 7. Audius track URL
        if (low.contains("audius.co/")) {
            ResolvedLink au = analyzeAudiusLink(url);
            if (!au.streams.isEmpty()) return au;
        }

        // 7b. External Updateable JSON Web Extractors (#3) — Doramas, Anime, Video, +18 (blocked in Kid mode)
        ExternalExtractors.ExtractionResult extRes = ExternalExtractors.extractMedia(url, null);
        if (extRes.matched) {
            if (extRes.blockedByKidMode) {
                ResolvedLink blocked = new ResolvedLink();
                blocked.sourceUrl = url;
                blocked.extractor = extRes.extractorName;
                blocked.error = extRes.error;
                return blocked;
            }
            if (!extRes.mediaUrls.isEmpty()) {
                ResolvedLink er = new ResolvedLink();
                er.sourceUrl = url;
                er.title = extRes.title.isEmpty() ? guessNameFromUrl(url) : extRes.title;
                er.thumbnail = extRes.poster;
                er.extractor = "Extractor Externo: " + extRes.extractorName;
                for (String mu : extRes.mediaUrls) {
                    addUniqueStream(er, "Stream · " + extRes.extractorName, mu);
                }
                if (!er.streams.isEmpty()) return er;
            }
        }

        // 8. Generic HTTP(S) probe -> Direct Video/Audio/HLS/DASH OR HTML page media scraper
        ResolvedLink generic = analyzeGenericHttp(url);
        if (!generic.streams.isEmpty()) return populateOptionSizes(generic);
        return populateOptionSizes(generic);
    }

    private static ResolvedLink populateOptionSizes(ResolvedLink link) {
        if (link == null || link.streams.isEmpty()) return link;
        int probed = 0;
        for (DownloadOption opt : link.streams) {
            if (opt == null || opt.isTorrent || opt.url.isEmpty()) continue;
            String low = opt.url.toLowerCase(Locale.ROOT);
            if (opt.sizeBytes <= 0L && !low.contains(".m3u8") && !opt.isDash && probed < 4) {
                probed++;
                long vLen = Downloads.probeContentLength(opt.url, opt.headersJson);
                long aLen = !opt.audioUrl.isEmpty() ? Downloads.probeContentLength(opt.audioUrl, opt.headersJson) : 0L;
                if (vLen > 0L) opt.sizeBytes = vLen + Math.max(0L, aLen);
            }
            if (opt.sizeBytes > 0L) {
                String sz = Downloads.formatSize(opt.sizeBytes);
                if (!sz.isEmpty() && !opt.label.contains(sz)) {
                    opt.label = opt.label + " · " + sz;
                }
            }
        }
        return link;
    }

    static ResolvedLink analyzeSoundCloud(String url) {
        ResolvedLink out = new ResolvedLink();
        out.sourceUrl = url;
        out.extractor = "SoundCloud / SendToKodi";
        try {
            String html = NexusMusicEngine.httpGet(url, 6000, 10000);
            if (html != null && !html.isEmpty()) {
                out.title = extractHtmlMetaTitle(html, "SoundCloud_Audio");
                Matcher artM = Pattern.compile("\"artwork_url\"\\s*:\\s*\"(https:[^\"]+)\"").matcher(html);
                if (artM.find()) out.thumbnail = artM.group(1).replace("\\u0026", "&").replace("-large", "-t500x500");

                // Look for SoundCloud transcoding URL + client_id in script bundles or progressive mp3
                Matcher cidM = Pattern.compile("client_id=([A-Za-z0-9]{20,40})").matcher(html);
                String clientId = cidM.find() ? cidM.group(1) : "";
                Matcher trM = Pattern.compile("\"(https://api-v2\\.soundcloud\\.com/media/[^\"]+)\"").matcher(html);
                List<String> candidates = new ArrayList<>();
                while (trM.find() && candidates.size() < 4) candidates.add(trM.group(1));

                if (!candidates.isEmpty()) {
                    if (clientId.isEmpty()) clientId = findSoundCloudClientId(html);
                    for (String transUrl : candidates) {
                        if (clientId.isEmpty()) break;
                        try {
                            String api = transUrl + (transUrl.contains("?") ? "&" : "?") + "client_id=" + Uri.encode(clientId);
                            String json = NexusMusicEngine.httpGet(api, 4500, 8000);
                            if (json != null && json.contains("\"url\"")) {
                                String streamUrl = new JSONObject(json).optString("url", "");
                                if (!streamUrl.isEmpty()) {
                                    DownloadOption opt = new DownloadOption();
                                    boolean hls = transUrl.contains("hls");
                                    opt.label = hls ? "Audio SoundCloud (HLS)" : "Audio MP3 Directo (SoundCloud)";
                                    opt.url = streamUrl;
                                    opt.ext = hls ? "ts" : "mp3";
                                    opt.isAudioOnly = true;
                                    out.streams.add(opt);
                                }
                            }
                        } catch (Exception ignored) { }
                    }
                }
            }
            // Reliable fallback: resolve the exact track title on YouTube Music Audio if SoundCloud rotates client_id
            if (out.streams.isEmpty() && !out.title.isEmpty()) {
                NexusMusicEngine.MusicTrack mt = new NexusMusicEngine.MusicTrack();
                mt.title = out.title;
                mt.artist = "";
                NexusMusicEngine.resolveAudioStream(mt);
                if (!mt.directAudioUrl.isEmpty()) {
                    DownloadOption opt = new DownloadOption();
                    opt.label = "Audio Alta Calidad (" + mt.directExt.toUpperCase(Locale.ROOT) + " · vía YouTube Music)";
                    opt.url = mt.directAudioUrl;
                    opt.ext = mt.directExt;
                    opt.isAudioOnly = true;
                    out.streams.add(opt);
                }
            }
        } catch (Throwable t) {
            out.error = String.valueOf(t.getMessage());
        }
        return out;
    }

    private static String findSoundCloudClientId(String html) {
        try {
            Matcher jsM = Pattern.compile("src=\"(https://a-v2\\.sndcdn\\.com/assets/[^\"]+\\.js)\"").matcher(html);
            List<String> scripts = new ArrayList<>();
            while (jsM.find()) scripts.add(jsM.group(1));
            for (int i = scripts.size() - 1; i >= Math.max(0, scripts.size() - 3); i--) {
                String js = NexusMusicEngine.httpGet(scripts.get(i), 4000, 7000);
                if (js == null) continue;
                Matcher m = Pattern.compile("client_id\\s*[:=]\\s*[\"']([A-Za-z0-9]{20,40})[\"']").matcher(js);
                if (m.find()) return m.group(1);
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private static ResolvedLink analyzeTikTok(String url) {
        ResolvedLink out = new ResolvedLink();
        out.sourceUrl = url;
        out.extractor = "TikTok / SendToKodi";
        try {
            String raw = NexusMusicEngine.httpGet("https://www.tikwm.com/api/?url=" + Uri.encode(url) + "&hd=1", 5500, 10000);
            if (raw != null && raw.trim().startsWith("{")) {
                JSONObject data = new JSONObject(raw).optJSONObject("data");
                if (data != null) {
                    out.title = !data.isNull("title") ? data.optString("title", "TikTok_Video").trim() : "TikTok_Video";
                    if (out.title.isEmpty()) out.title = "TikTok_Video";
                    out.thumbnail = !data.isNull("cover") ? data.optString("cover", "") : "";
                    String hd = !data.isNull("hdplay") ? data.optString("hdplay", "") : "";
                    String play = !data.isNull("play") ? data.optString("play", "") : "";
                    String music = !data.isNull("music") ? data.optString("music", "") : "";
                    if (!hd.isEmpty()) {
                        DownloadOption opt = new DownloadOption();
                        opt.label = "Video HD Sin Marca de Agua (MP4)";
                        opt.url = hd;
                        opt.ext = "mp4";
                        opt.height = 1080;
                        out.streams.add(opt);
                    }
                    if (!play.isEmpty() && !play.equals(hd)) {
                        DownloadOption opt = new DownloadOption();
                        opt.label = "Video Estándar Sin Marca de Agua (MP4)";
                        opt.url = play;
                        opt.ext = "mp4";
                        opt.height = 720;
                        out.streams.add(opt);
                    }
                    if (!music.isEmpty()) {
                        DownloadOption opt = new DownloadOption();
                        opt.label = "Solo Audio / Música (MP3)";
                        opt.url = music;
                        opt.ext = "mp3";
                        opt.isAudioOnly = true;
                        out.streams.add(opt);
                    }
                }
            }
        } catch (Throwable t) {
            out.error = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
        }
        return out;
    }

    private static ResolvedLink analyzeVimeo(String url) {
        ResolvedLink out = new ResolvedLink();
        out.sourceUrl = url;
        out.extractor = "Vimeo / Extractor Directo";
        try {
            Matcher idM = Pattern.compile("vimeo\\.com/(?:video/|channels/[^/]+/|groups/[^/]+/videos/)?(\\d+)").matcher(url);
            if (!idM.find()) return out;
            String id = idM.group(1);
            String raw = NexusMusicEngine.httpGet("https://player.vimeo.com/video/" + id + "/config", 5500, 9000);
            if (raw != null && raw.trim().startsWith("{")) {
                JSONObject j = new JSONObject(raw);
                JSONObject v = j.optJSONObject("video");
                if (v != null && !v.isNull("title")) out.title = v.optString("title", "Vimeo_" + id);
                JSONObject req = j.optJSONObject("request");
                JSONObject files = req != null ? req.optJSONObject("files") : null;
                if (files != null) {
                    JSONArray prog = files.optJSONArray("progressive");
                    if (prog != null) {
                        for (int i = 0; i < prog.length(); i++) {
                            JSONObject p = prog.optJSONObject(i);
                            if (p == null) continue;
                            String u = !p.isNull("url") ? p.optString("url", "") : "";
                            if (u.isEmpty()) continue;
                            int h = p.optInt("height", 720);
                            DownloadOption opt = new DownloadOption();
                            opt.label = h + "p MP4 Directo (Vimeo)";
                            opt.url = u;
                            opt.ext = "mp4";
                            opt.height = h;
                            out.streams.add(opt);
                        }
                    }
                    JSONObject hls = files.optJSONObject("hls");
                    if (hls != null) {
                        JSONObject cdns = hls.optJSONObject("cdns");
                        if (cdns != null && cdns.keys().hasNext()) {
                            String firstKey = cdns.keys().next();
                            JSONObject cdnObj = cdns.optJSONObject(firstKey);
                            String hu = cdnObj != null && !cdnObj.isNull("url") ? cdnObj.optString("url", "") : "";
                            if (!hu.isEmpty()) {
                                DownloadOption opt = new DownloadOption();
                                opt.label = "Auto HD HLS (.m3u8)";
                                opt.url = hu;
                                opt.ext = "mp4";
                                out.streams.add(opt);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            out.error = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
        }
        return out;
    }

    private static ResolvedLink analyzeBandcamp(String url) {
        ResolvedLink out = new ResolvedLink();
        out.sourceUrl = url;
        out.extractor = "Bandcamp / SendToKodi";
        try {
            String html = NexusMusicEngine.httpGet(url, 5500, 9000);
            if (html == null) return out;
            out.title = extractHtmlMetaTitle(html, "Bandcamp_Audio");
            Matcher m = Pattern.compile("\"(mp3-128|mp3-v0|flac)\"\\s*:\\s*\"(https:[^\"]+)\"").matcher(html);
            while (m.find()) {
                String fmt = m.group(1);
                String u = m.group(2).replace("\\u0026", "&").replace("\\/", "/");
                DownloadOption opt = new DownloadOption();
                opt.label = "Audio Bandcamp (" + fmt.toUpperCase(Locale.ROOT) + ")";
                opt.url = u;
                opt.ext = fmt.contains("flac") ? "flac" : "mp3";
                opt.isAudioOnly = true;
                out.streams.add(opt);
            }
        } catch (Throwable t) {
            out.error = String.valueOf(t.getMessage());
        }
        return out;
    }

    static String SPOTIFY_OEMBED_BASE = "https://open.spotify.com/oembed?url=";

    static ResolvedLink analyzeSpotifyLink(String url) {
        ResolvedLink out = new ResolvedLink();
        out.sourceUrl = url;
        out.extractor = "Spotify Bridge (Audio Directo)";
        try {
            String query = "";
            String oembedUrl = SPOTIFY_OEMBED_BASE + Uri.encode(url);
            String oeRaw = NexusMusicEngine.httpGet(oembedUrl, 4500, 7500);
            if (oeRaw != null && oeRaw.trim().startsWith("{")) {
                JSONObject j = new JSONObject(oeRaw);
                String t = j.optString("title", "").trim();
                String au = j.optString("author_name", "").trim();
                String thumb = j.optString("thumbnail_url", "").trim();
                if (!thumb.isEmpty()) out.thumbnail = thumb;
                if (!t.isEmpty()) {
                    out.title = au.isEmpty() ? t : (t + " - " + au);
                    query = t + (au.isEmpty() ? "" : " " + au);
                }
            }
            if (query.isEmpty()) {
                String html = NexusMusicEngine.httpGet(url, 4500, 7500);
                if (html != null && !html.isEmpty()) {
                    String title = extractHtmlMetaTitle(html, "");
                    if (!title.isEmpty()) {
                        title = title.replace(" | Spotify", "").replace(" - song and lyrics by ", " ")
                            .replace(" - Canción de ", " ").trim();
                        out.title = title;
                        query = title;
                    }
                }
            }
            if (!query.isEmpty()) {
                NexusMusicEngine.MusicSearchResult sr = NexusMusicEngine.searchOnline(query, "all");
                for (int i = 0; i < Math.min(3, sr.tracks.size()) && out.streams.size() < 4; i++) {
                    NexusMusicEngine.MusicTrack tr = sr.tracks.get(i);
                    List<NexusMusicEngine.AudioCandidate> cands = NexusMusicEngine.resolveAudioCandidates(tr);
                    for (NexusMusicEngine.AudioCandidate c : cands) {
                        if (c == null || c.url == null || c.url.isEmpty()) continue;
                        DownloadOption opt = new DownloadOption();
                        String ext = (c.ext == null || c.ext.isEmpty()) ? "m4a" : c.ext;
                        String sz = c.sizeBytes > 0L ? " · " + Downloads.formatSize(c.sizeBytes) : "";
                        opt.label = "Audio " + ext.toUpperCase(Locale.ROOT) + " (" + c.sourceLabel + ")" + sz;
                        opt.url = c.url;
                        opt.ext = ext;
                        opt.sizeBytes = c.sizeBytes;
                        opt.headersJson = c.headersJson;
                        opt.isAudioOnly = true;
                        out.streams.add(opt);
                        if (out.streams.size() >= 4) break;
                    }
                }
            }
            if (out.streams.isEmpty()) {
                out.error = "No se encontró stream descargable para ese enlace de Spotify.";
            }
        } catch (Throwable t) {
            out.error = "Spotify: " + t.getMessage();
        }
        return out;
    }

    private static ResolvedLink analyzeAudiusLink(String url) {
        ResolvedLink out = new ResolvedLink();
        out.sourceUrl = url;
        out.extractor = "Audius Directo";
        try {
            String cleanPath = Uri.parse(url).getPath();
            String query = cleanPath == null ? "" : cleanPath.replace('/', ' ').replace('-', ' ').trim();
            if (!query.isEmpty()) {
                NexusMusicEngine.MusicSearchResult sr = NexusMusicEngine.searchOnline(query, "audius");
                if (!sr.tracks.isEmpty()) {
                    NexusMusicEngine.MusicTrack t = sr.tracks.get(0);
                    out.title = t.title + (t.artist.isEmpty() ? "" : " - " + t.artist);
                    out.thumbnail = t.thumbnail;
                    DownloadOption opt = new DownloadOption();
                    opt.label = "Audio MP3 Directo (Audius)";
                    opt.url = t.directAudioUrl;
                    opt.ext = "mp3";
                    opt.isAudioOnly = true;
                    out.streams.add(opt);
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static ResolvedLink analyzeGenericHttp(String url) {
        ResolvedLink out = new ResolvedLink();
        out.sourceUrl = url;
        out.extractor = "Enlace Directo / Sniffer Universal";
        try {
            // Check fast plan first if URL looks like a direct file/stream or probe headers
            String lowUrl = url.toLowerCase(Locale.ROOT);
            boolean looksDash = lowUrl.contains(".mpd");
            boolean looksHls = lowUrl.contains(".m3u8");
            boolean looksDirectMediaExt = lowUrl.matches("(?i).*\\.(mp4|mkv|webm|mov|avi|ts|flv|mp3|m4a|flac|aac|ogg|opus|wav|m3u8|mpd)(\\?.*)?$");
            String fileName = guessNameFromUrl(url);
            Downloads.Plan p = null;
            try {
                p = Downloads.plan(url, "{}", looksDash);
            } catch (Throwable ignored) { }

            if (p != null && ("hls".equals(p.kind) || "dash".equals(p.kind)
                || NexusMediaOrganizer.isVideoExt(p.ext)
                || NexusMediaOrganizer.isAudioExt(p.ext))) {
                out.title = fileName;
                if (!p.qualities.isEmpty()) {
                    for (Downloads.Plan.QualityOption qo : p.qualities) {
                        DownloadOption opt = new DownloadOption();
                        opt.label = qo.label + " (." + qo.ext + ")";
                        opt.url = url;
                        opt.ext = qo.ext;
                        opt.height = qo.height;
                        opt.sizeBytes = qo.sizeBytes > 0L ? qo.sizeBytes : p.total;
                        opt.isDash = "dash".equals(p.kind);
                        out.streams.add(opt);
                    }
                } else {
                    DownloadOption opt = new DownloadOption();
                    boolean aud = NexusMediaOrganizer.isAudioExt(p.ext);
                    String sz = p.total > 0L ? " · " + Downloads.formatSize(p.total) : "";
                    opt.label = (aud ? "Audio directo ." : "Archivo/Stream directo .") + p.ext.toUpperCase(Locale.ROOT) + sz;
                    opt.url = url;
                    opt.ext = p.ext.isEmpty() ? "mp4" : p.ext;
                    opt.height = p.height;
                    opt.sizeBytes = p.total;
                    opt.isAudioOnly = aud;
                    opt.isDash = "dash".equals(p.kind);
                    out.streams.add(opt);
                }
                return populateOptionSizes(out);
            }

            // Fallback directo si la extensión es de video/audio aunque el servidor bloquee HEAD o tarde demasiado
            if (looksDirectMediaExt) {
                String cleanSeg = null;
                try { cleanSeg = Uri.parse(url).getLastPathSegment(); } catch (Throwable ignored) { }
                String ext = cleanSeg == null ? "" : NexusMediaOrganizer.extOf(cleanSeg);
                if (looksHls || looksDash || ext.isEmpty()) ext = "mp4";
                boolean aud = NexusMediaOrganizer.isAudioExt(ext);
                out.title = fileName;
                DownloadOption opt = new DownloadOption();
                opt.label = looksHls ? "Stream HLS directo (.m3u8)"
                    : (looksDash ? "Stream DASH directo (.mpd)"
                    : ((aud ? "Audio directo ." : "Video directo .") + ext.toUpperCase(Locale.ROOT)));
                opt.url = url;
                opt.ext = ext;
                opt.isAudioOnly = aud;
                opt.isDash = looksDash;
                out.streams.add(opt);
                return out;
            }

            // Otherwise fetch HTML page and look for OpenGraph / <video> / <audio> / .m3u8 / .mp4 / .mp3 links
            String html = NexusMusicEngine.httpGet(url, 6000, 10000);
            if (html != null && !html.isEmpty()) {
                out.title = extractHtmlMetaTitle(html, fileName);
                Matcher ogVid = Pattern.compile("(?i)(?:property=[\"']og:video(?::url|:secure_url)?[\"'][^>]*content=[\"']([^\"']+)[\"']|content=[\"']([^\"']+)[\"'][^>]*property=[\"']og:video(?::url|:secure_url)?[\"'])").matcher(html);
                while (ogVid.find()) {
                    String u = ogVid.group(1) != null ? ogVid.group(1) : ogVid.group(2);
                    addUniqueStream(out, "Video Web Detectado (og:video)", u);
                }

                Matcher ogAud = Pattern.compile("(?i)(?:property=[\"']og:audio(?::url)?[\"'][^>]*content=[\"']([^\"']+)[\"']|content=[\"']([^\"']+)[\"'][^>]*property=[\"']og:audio(?::url)?[\"'])").matcher(html);
                while (ogAud.find()) {
                    String u = ogAud.group(1) != null ? ogAud.group(1) : ogAud.group(2);
                    addUniqueStream(out, "Audio Web Detectado (og:audio)", u);
                }

                Matcher mediaRx = Pattern.compile("(https?://[^\"'\\s<>\\\\]+\\.(?:mp4|m3u8|mpd|mkv|webm|mp3|m4a|aac|flac)(?:\\?[^\"'\\s<>\\\\]*)?)", Pattern.CASE_INSENSITIVE).matcher(html);
                int hits = 0;
                while (mediaRx.find() && hits < 8) {
                    String found = mediaRx.group(1).replace("\\u0026", "&").replace("\\/", "/");
                    String ext = NexusMediaOrganizer.extOf(Uri.parse(found).getLastPathSegment());
                    if (addUniqueStream(out, "Stream detectado (." + (ext.isEmpty() ? "media" : ext.toUpperCase(Locale.ROOT)) + ")", found)) {
                        hits++;
                    }
                }
            }
            if (out.streams.isEmpty()) {
                out.error = "No se encontró video ni audio directo en esa página (requiere enlace directo, YouTube, SoundCloud, TikTok, Vimeo, Bandcamp o .m3u8/magnet).";
            }
        } catch (Throwable t) {
            String msg = t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
            out.error = "Error analizando el enlace: " + msg;
        }
        return out;
    }

    private static boolean addUniqueStream(ResolvedLink out, String label, String u) {
        if (u == null || u.isEmpty() || out.streams.size() >= 25) return false;
        for (DownloadOption ex : out.streams) {
            if (u.equals(ex.url)) return false;
        }
        DownloadOption opt = new DownloadOption();
        opt.label = label;
        opt.url = u;
        String cleanSeg = Uri.parse(u).getLastPathSegment();
        String ext = cleanSeg == null ? "" : NexusMediaOrganizer.extOf(cleanSeg);
        if (ext.equals("m3u8")) ext = "mp4";
        if (ext.equals("mpd")) { ext = "mp4"; opt.isDash = true; }
        if (ext.isEmpty()) ext = label.toLowerCase(Locale.ROOT).contains("audio") ? "mp3" : "mp4";
        opt.ext = ext;
        opt.isAudioOnly = NexusMediaOrganizer.isAudioExt(ext);
        out.streams.add(opt);
        return true;
    }

    static String guessNameFromUrl(String url) {
        try {
            String seg = Uri.parse(url).getLastPathSegment();
            if (seg != null && !seg.trim().isEmpty()) {
                return NexusMediaOrganizer.stripExtension(seg).replaceAll("[^\\p{L}\\p{N}._-]+", " ").trim();
            }
        } catch (Exception ignored) { }
        return "NEXUS_Descarga";
    }

    static String extractHtmlMetaTitle(String html, String fallback) {
        if (html == null || html.isEmpty()) return fallback;
        Matcher ogT = Pattern.compile("(?i)(?:property=[\"']og:title[\"'][^>]*content=[\"']([^\"']+)[\"']|content=[\"']([^\"']+)[\"'][^>]*property=[\"']og:title[\"'])").matcher(html);
        if (ogT.find()) {
            String val = ogT.group(1) != null ? ogT.group(1) : ogT.group(2);
            return android.text.Html.fromHtml(val, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
        }
        Matcher t = Pattern.compile("(?is)<title[^>]*>(.*?)</title>").matcher(html);
        if (t.find()) return android.text.Html.fromHtml(t.group(1), android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
        return fallback;
    }
}
