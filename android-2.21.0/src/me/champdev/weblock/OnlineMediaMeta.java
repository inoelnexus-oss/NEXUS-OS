package me.champdev.weblock;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Automatic online enrichment for NEXUS Music Player:
 * - Synced .LRC & plain lyrics lookup via LRCLIB (https://lrclib.net/api/get & /api/search)
 * - Missing cover art lookup via iTunes Search API (600x600px) & CoverArtArchive/thumbnail fallback
 * Results are cached locally via LocalMediaMeta so subsequent offline plays are instant.
 */
final class OnlineMediaMeta {

    static volatile String LRCLIB_BASE = "https://lrclib.net";
    static volatile String ITUNES_SEARCH_URL = "https://itunes.apple.com/search";

    private static final Set<String> attemptedAutoLyrics = ConcurrentHashMap.newKeySet();
    private static final Set<String> attemptedAutoCover = ConcurrentHashMap.newKeySet();

    private OnlineMediaMeta() { }

    static void resetAttemptsForTest() {
        attemptedAutoLyrics.clear();
        attemptedAutoCover.clear();
    }

    static String cleanQueryToken(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("\\.[a-zA-Z0-9]{2,5}$", "");
        s = s.replaceAll("\\[[^\\]]{1,45}\\]", " ");
        s = s.replaceAll("(?i)\\((?:official\\s*(?:video|audio|lyric|music\\s*video)|lyric\\s*video|audio|hd|hq|4k|live|en\\s*vivo|explicit)\\)", " ");
        s = s.replace('_', ' ').replaceAll("\\s+", " ").trim();
        return s;
    }

    static String cleanArtistToken(String artist) {
        if (artist == null) return "";
        String a = artist.trim();
        String low = a.toLowerCase(Locale.ROOT);
        if (low.isEmpty() || "artista desconocido".equals(low) || "interno".equals(low)
            || "local".equals(low) || "music".equals(low) || "musica".equals(low)
            || "download".equals(low) || "downloads".equals(low) || "descargas".equals(low)
            || "mp3".equals(low) || "m4a".equals(low) || "flac".equals(low)) {
            return "";
        }
        return a;
    }

    /**
     * Fetches synced .lrc (preferred) or plain lyrics from LRCLIB.
     * Returns "" if not found or offline.
     */
    static String fetchOnlineLyrics(String title, String artist, String album, long durationSec) {
        String cleanTitle = cleanQueryToken(title);
        String cleanArtist = cleanArtistToken(artist);
        if (cleanTitle.isEmpty()) return "";

        // Handle "Artist - Title" filenames when artist tag is blank
        if (cleanArtist.isEmpty() && cleanTitle.contains(" - ")) {
            String[] parts = cleanTitle.split("\\s+-\\s+", 2);
            if (parts.length == 2 && !parts[0].trim().isEmpty() && !parts[1].trim().isEmpty()) {
                cleanArtist = parts[0].trim();
                cleanTitle = parts[1].trim();
            }
        }

        try {
            if (!cleanArtist.isEmpty()) {
                StringBuilder u = new StringBuilder(LRCLIB_BASE)
                    .append("/api/get?track_name=").append(Uri.encode(cleanTitle))
                    .append("&artist_name=").append(Uri.encode(cleanArtist));
                if (album != null && !album.trim().isEmpty()) {
                    u.append("&album_name=").append(Uri.encode(album.trim()));
                }
                if (durationSec > 0) {
                    u.append("&duration=").append(durationSec);
                }
                String raw = httpGetString(u.toString(), 4500, 7500);
                if (raw != null && raw.trim().startsWith("{")) {
                    String picked = extractLyricsFromObject(new JSONObject(raw));
                    if (!picked.isEmpty()) return picked;
                }
            }

            String q = (cleanTitle + (cleanArtist.isEmpty() ? "" : " " + cleanArtist)).trim();
            String searchRaw = httpGetString(LRCLIB_BASE + "/api/search?q=" + Uri.encode(q), 4500, 8000);
            if (searchRaw != null && searchRaw.trim().startsWith("[")) {
                JSONArray arr = new JSONArray(searchRaw);
                // Prefer synced lyrics across top matches first
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String synced = o.optString("syncedLyrics", "").trim();
                    if (!synced.isEmpty() && !"null".equals(synced)) return synced;
                }
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    String plain = o.optString("plainLyrics", "").trim();
                    if (!plain.isEmpty() && !"null".equals(plain)) return plain;
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    private static String extractLyricsFromObject(JSONObject o) {
        if (o == null) return "";
        String synced = o.optString("syncedLyrics", "").trim();
        if (!synced.isEmpty() && !"null".equals(synced)) return synced;
        String plain = o.optString("plainLyrics", "").trim();
        if (!plain.isEmpty() && !"null".equals(plain)) return plain;
        return "";
    }

    /** Looks up a high-resolution album cover URL from iTunes Search API. */
    static String findOnlineCoverUrl(String title, String artist) {
        String cleanTitle = cleanQueryToken(title);
        String cleanArtist = cleanArtistToken(artist);
        if (cleanTitle.isEmpty()) return "";
        if (cleanArtist.isEmpty() && cleanTitle.contains(" - ")) {
            String[] parts = cleanTitle.split("\\s+-\\s+", 2);
            if (parts.length == 2) {
                cleanArtist = parts[0].trim();
                cleanTitle = parts[1].trim();
            }
        }
        String term = (cleanTitle + (cleanArtist.isEmpty() ? "" : " " + cleanArtist)).trim();
        try {
            String raw = httpGetString(ITUNES_SEARCH_URL + "?term=" + Uri.encode(term) + "&entity=song&limit=5", 4500, 7500);
            if (raw != null && raw.trim().startsWith("{")) {
                JSONArray results = new JSONObject(raw).optJSONArray("results");
                if (results != null) {
                    for (int i = 0; i < results.length(); i++) {
                        JSONObject item = results.optJSONObject(i);
                        if (item == null) continue;
                        String art = item.optString("artworkUrl100", "").trim();
                        if (art.isEmpty()) art = item.optString("artworkUrl60", "").trim();
                        if (!art.isEmpty()) {
                            return art.replace("100x100bb", "600x600bb")
                                .replace("100x100", "600x600")
                                .replace("60x60bb", "600x600bb");
                        }
                    }
                }
            }
        } catch (Throwable ignored) { }
        return "";
    }

    /** Downloads & caches cover art into LocalMediaMeta.customCoverFile(ctx, trackKey). */
    static byte[] fetchAndCacheOnlineCover(Context ctx, String trackKey, String title, String artist, String fallbackUrl) {
        if (ctx == null || trackKey == null || trackKey.isEmpty()) return null;
        String artUrl = findOnlineCoverUrl(title, artist);
        if (artUrl.isEmpty() && fallbackUrl != null && fallbackUrl.startsWith("http")) {
            artUrl = fallbackUrl;
        }
        if (artUrl.isEmpty()) return null;
        byte[] bytes = httpGetBytes(artUrl, 4500, 8500);
        if (bytes == null || bytes.length < 128) return null;
        File out = LocalMediaMeta.customCoverFile(ctx, trackKey);
        if (out != null) {
            try (FileOutputStream fos = new FileOutputStream(out)) {
                fos.write(bytes);
                fos.flush();
            } catch (Throwable ignored) { }
        }
        return bytes;
    }

    /** Automatic background enrichment when playing a track lacking lyrics or cover art. */
    static void enrichTrackInBackground(Context ctx, NexusMusicEngine.MusicTrack track, Runnable onUpdated) {
        if (ctx == null || track == null) return;
        final String key = LocalMediaMeta.safeTrackKey(track);
        if (key.isEmpty()) return;

        App.io.execute(() -> {
            boolean changed = false;

            // 1. Auto-fetch lyrics if absent locally and not already attempted this session
            String existingLyrics = LocalMediaMeta.loadLyricsForTrack(key, track.localPath);
            if (existingLyrics.trim().isEmpty() && attemptedAutoLyrics.add(key)) {
                long durSec = parseDurationSeconds(track.duration);
                String fetched = fetchOnlineLyrics(track.title, track.artist, track.album, durSec);
                if (!fetched.trim().isEmpty()) {
                    LocalMediaMeta.saveCustomLyrics(key, fetched);
                    if (Id3TagWriter.isMp3Target(track.localPath, track.directExt)) {
                        Id3TagWriter.TagPatch p = new Id3TagWriter.TagPatch();
                        p.lyrics = fetched;
                        Id3TagWriter.writePatch(ctx, track.localPath, track.directAudioUrl, p);
                    }
                    changed = true;
                }
            }

            // 2. Auto-fetch cover if missing locally (no custom cover, no embedded art, no online thumb)
            boolean hasLocalArt = LocalMediaMeta.hasCustomCover(ctx, key)
                || (track.thumbnail != null && track.thumbnail.startsWith("http"));
            if (!hasLocalArt && attemptedAutoCover.add(key)) {
                android.graphics.Bitmap existingBmp = LocalMediaMeta.loadCoverBitmap(ctx, track, track.localPath, 240);
                if (existingBmp == null) {
                    byte[] artBytes = fetchAndCacheOnlineCover(ctx, key, track.title, track.artist, track.thumbnail);
                    if (artBytes != null && artBytes.length > 0) {
                        if (Id3TagWriter.isMp3Target(track.localPath, track.directExt)) {
                            Id3TagWriter.TagPatch p = new Id3TagWriter.TagPatch();
                            p.coverBytes = artBytes;
                            p.coverMime = "image/jpeg";
                            Id3TagWriter.writePatch(ctx, track.localPath, track.directAudioUrl, p);
                        }
                        changed = true;
                    }
                } else {
                    existingBmp.recycle();
                }
            }

            if (changed && onUpdated != null) {
                App.main.post(onUpdated);
            }
        });
    }

    static long parseDurationSeconds(String dur) {
        if (dur == null || dur.trim().isEmpty()) return 0L;
        String[] parts = dur.trim().split(":");
        try {
            if (parts.length == 2) return Long.parseLong(parts[0]) * 60L + Long.parseLong(parts[1]);
            if (parts.length == 3) return Long.parseLong(parts[0]) * 3600L + Long.parseLong(parts[1]) * 60L + Long.parseLong(parts[2]);
        } catch (Exception ignored) { }
        return 0L;
    }

    private static String httpGetString(String url, int connectMs, int readMs) {
        byte[] b = httpGetBytes(url, connectMs, readMs);
        return b == null ? null : new String(b, StandardCharsets.UTF_8);
    }

    private static byte[] httpGetBytes(String url, int connectMs, int readMs) {
        try {
            return execGetBytes(url, connectMs, readMs, Proxy.NO_PROXY);
        } catch (Throwable direct) {
            try {
                if (Warp.state == Warp.State.ON && Warp.port > 0) {
                    return execGetBytes(url, connectMs, readMs, Warp.proxyFor(Uri.parse(url).getHost()));
                }
            } catch (Throwable ignored) { }
        }
        return null;
    }

    private static byte[] execGetBytes(String url, int connectMs, int readMs, Proxy proxy) throws Exception {
        HttpURLConnection c = Warp.connect(url, proxy, NetSpeedGuard.connectTimeoutMs(connectMs), NetSpeedGuard.readTimeoutMs(readMs));
        c.setRequestProperty("User-Agent", "NEXUS-OS-Player/1.0 (https://github.com/nexus-player)");
        c.setRequestProperty("Accept", "application/json, image/*");
        c.setRequestProperty("Accept-Encoding", "gzip, deflate");
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) {
            c.disconnect();
            return null;
        }
        try (InputStream in = NetSpeedGuard.openDecodedStream(c)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) >= 0) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }
}
