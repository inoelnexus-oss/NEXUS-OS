package me.champdev.weblock;

import android.content.ContentResolver;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Rich metadata, cover art, synced .lrc lyrics, favorites & custom playlists engine
 * for NEXUS Player (Lark-style local & online music experience).
 * Strictly zero-permission compliant: works with Android Photo Picker / SAF URIs and private app storage.
 */
final class LocalMediaMeta {

    static final String PREF_META_OVERRIDES = "nexus_meta_overrides_v1";
    static final String PREF_CUSTOM_LYRICS = "nexus_custom_lyrics_v1";
    static final String PREF_MUSIC_FAVS = "nexus_music_favs_v1";
    static final String PREF_MUSIC_PLAYLISTS = "nexus_music_playlists_v1";

    private static final Pattern LRC_TAG_PATTERN = Pattern.compile("\\[(\\d{1,3}):(\\d{2})(?:[.:](\\d{1,3}))?]");
    private static final Pattern LRC_META_LINE = Pattern.compile("^\\[(?:ar|ti|al|au|by|length|offset|re|ve):.*]$", Pattern.CASE_INSENSITIVE);
    private static final String[] FOLDER_ART_NAMES = {
        "cover.jpg", "cover.png", "folder.jpg", "folder.png",
        "album.jpg", "album.png", "front.jpg", "artwork.jpg", "thumb.jpg"
    };

    static final class TrackMetadata {
        String title = "";
        String artist = "";
        String album = "";
        String genre = "";
        String year = "";
        int bitrateKbps;
        long durationMs;
        boolean hasEmbeddedArt;
    }

    static final class LyricLine {
        final long timeMs; // -1 for plain un-synced lines
        final String text;

        LyricLine(long timeMs, String text) {
            this.timeMs = timeMs;
            this.text = text == null ? "" : text;
        }
    }

    static final class Playlist {
        String id = "";
        String name = "";
        final List<NexusMusicEngine.MusicTrack> tracks = new ArrayList<>();
    }

    private LocalMediaMeta() { }

    static String safeTrackKey(NexusMusicEngine.MusicTrack t) {
        if (t == null) return "";
        if (t.id != null && !t.id.isEmpty()) return t.id;
        if (t.directAudioUrl != null && !t.directAudioUrl.isEmpty()) return t.directAudioUrl;
        return (t.title == null ? "" : t.title) + "|" + (t.artist == null ? "" : t.artist);
    }

    static File coverDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "covers");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    static File customCoverFile(Context ctx, String trackKey) {
        if (ctx == null || trackKey == null || trackKey.isEmpty()) return null;
        String hash = Integer.toHexString(trackKey.hashCode()) + "_" + Math.abs(trackKey.length());
        return new File(coverDir(ctx), "cov_" + hash + ".jpg");
    }

    static boolean hasCustomCover(Context ctx, String trackKey) {
        File f = customCoverFile(ctx, trackKey);
        return f != null && f.exists() && f.length() > 64;
    }

    static File saveCustomCoverFromUri(Context ctx, String trackKey, Uri srcUri) {
        if (ctx == null || trackKey == null || trackKey.isEmpty() || srcUri == null) return null;
        try {
            ContentResolver cr = ctx.getContentResolver();
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = cr.openInputStream(srcUri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            int maxDim = Math.max(bounds.outWidth, bounds.outHeight);
            while (maxDim / sample > 720) sample *= 2;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream in = cr.openInputStream(srcUri)) {
                if (in == null) return null;
                bmp = BitmapFactory.decodeStream(in, null, opts);
            }
            if (bmp == null) return null;
            Bitmap scaled = bmp;
            int w = bmp.getWidth(), h = bmp.getHeight();
            if (Math.max(w, h) > 720) {
                float r = 720f / Math.max(w, h);
                scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * r)), Math.max(1, Math.round(h * r)), true);
            }
            File out = customCoverFile(ctx, trackKey);
            try (FileOutputStream fos = new FileOutputStream(out)) {
                scaled.compress(Bitmap.CompressFormat.JPEG, 88, fos);
            }
            if (scaled != bmp) bmp.recycle();
            scaled.recycle();
            return out;
        } catch (Throwable ignored) {
            return null;
        }
    }

    static boolean removeCustomCover(Context ctx, String trackKey) {
        File f = customCoverFile(ctx, trackKey);
        return f != null && f.exists() && f.delete();
    }

    static TrackMetadata extractLocalMetadata(Context ctx, String localPath, String uriString, String trackKey, String fallbackTitle) {
        TrackMetadata meta = new TrackMetadata();
        meta.title = fallbackTitle == null ? "" : fallbackTitle;

        MediaMetadataRetriever mmr = null;
        try {
            mmr = new MediaMetadataRetriever();
            boolean set = false;
            if (localPath != null && !localPath.isEmpty()) {
                File f = new File(localPath);
                if (f.exists() && f.canRead()) {
                    mmr.setDataSource(localPath);
                    set = true;
                }
            }
            if (!set && ctx != null && uriString != null && !uriString.isEmpty()) {
                mmr.setDataSource(ctx, Uri.parse(uriString));
                set = true;
            }
            if (set) {
                String t = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
                String ar = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
                if (ar == null || ar.trim().isEmpty()) {
                    ar = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
                }
                String al = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM);
                String gn = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_GENRE);
                String yr = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR);
                String br = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE);
                String dur = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);

                if (t != null && !t.trim().isEmpty()) meta.title = t.trim();
                if (ar != null && !ar.trim().isEmpty()) meta.artist = ar.trim();
                if (al != null && !al.trim().isEmpty()) meta.album = al.trim();
                if (gn != null && !gn.trim().isEmpty()) meta.genre = gn.trim();
                if (yr != null && !yr.trim().isEmpty()) meta.year = yr.trim();
                if (br != null && !br.trim().isEmpty()) {
                    try { meta.bitrateKbps = Integer.parseInt(br.trim()) / 1000; } catch (Exception ignored) { }
                }
                if (dur != null && !dur.trim().isEmpty()) {
                    try { meta.durationMs = Long.parseLong(dur.trim()); } catch (Exception ignored) { }
                }
                meta.hasEmbeddedArt = mmr.getEmbeddedPicture() != null;
            }
        } catch (Throwable ignored) {
        } finally {
            if (mmr != null) {
                try { mmr.release(); } catch (Throwable ignored) { }
            }
        }

        applyMetadataOverride(trackKey, meta);
        return meta;
    }

    static void applyMetadataOverride(String trackKey, TrackMetadata meta) {
        if (meta == null || trackKey == null || trackKey.isEmpty() || App.prefs == null) return;
        try {
            JSONObject all = new JSONObject(App.prefs.getString(PREF_META_OVERRIDES, "{}"));
            JSONObject ov = all.optJSONObject(trackKey);
            if (ov != null) {
                String t = ov.optString("title", "").trim();
                String ar = ov.optString("artist", "").trim();
                String al = ov.optString("album", "").trim();
                if (!t.isEmpty()) meta.title = t;
                if (!ar.isEmpty()) meta.artist = ar;
                if (!al.isEmpty()) meta.album = al;
            }
        } catch (Exception ignored) { }
    }

    static void saveMetadataOverride(String trackKey, String title, String artist, String album) {
        if (trackKey == null || trackKey.isEmpty() || App.prefs == null) return;
        try {
            JSONObject all = new JSONObject(App.prefs.getString(PREF_META_OVERRIDES, "{}"));
            all.put(trackKey, new JSONObject()
                .put("title", title == null ? "" : title.trim())
                .put("artist", artist == null ? "" : artist.trim())
                .put("album", album == null ? "" : album.trim()));
            App.prefs.edit().putString(PREF_META_OVERRIDES, all.toString()).apply();
        } catch (Exception ignored) { }
    }

    static void applyOverridesToTrack(NexusMusicEngine.MusicTrack t) {
        if (t == null || App.prefs == null) return;
        String k = safeTrackKey(t);
        if (k.isEmpty()) return;
        try {
            JSONObject all = new JSONObject(App.prefs.getString(PREF_META_OVERRIDES, "{}"));
            JSONObject ov = all.optJSONObject(k);
            if (ov != null) {
                String tt = ov.optString("title", "").trim();
                String ar = ov.optString("artist", "").trim();
                String al = ov.optString("album", "").trim();
                if (!tt.isEmpty()) t.title = tt;
                if (!ar.isEmpty()) t.artist = ar;
                if (!al.isEmpty()) t.album = al;
            }
        } catch (Exception ignored) { }
    }

    static Bitmap loadCoverBitmap(Context ctx, NexusMusicEngine.MusicTrack track, String localPath, int maxDimPx) {
        if (ctx == null || track == null) return null;
        String key = safeTrackKey(track);

        // 1. User-selected custom cover art
        File custom = customCoverFile(ctx, key);
        if (custom != null && custom.exists() && custom.length() > 64) {
            Bitmap b = decodeSampledFile(custom.getAbsolutePath(), maxDimPx);
            if (b != null) return b;
        }

        // 2. Embedded ID3/MP4 album art
        String path = localPath;
        if ((path == null || path.isEmpty()) && track.directAudioUrl != null && track.directAudioUrl.startsWith("file://")) {
            path = Uri.parse(track.directAudioUrl).getPath();
        }
        MediaMetadataRetriever mmr = null;
        try {
            mmr = new MediaMetadataRetriever();
            boolean set = false;
            if (path != null && !path.isEmpty() && new File(path).exists()) {
                mmr.setDataSource(path);
                set = true;
            } else if (track.directAudioUrl != null && track.directAudioUrl.startsWith("content://")) {
                mmr.setDataSource(ctx, Uri.parse(track.directAudioUrl));
                set = true;
            }
            if (set) {
                byte[] art = mmr.getEmbeddedPicture();
                if (art != null && art.length > 0) {
                    Bitmap b = decodeSampledBytes(art, maxDimPx);
                    if (b != null) return b;
                }
            }
        } catch (Throwable ignored) {
        } finally {
            if (mmr != null) try { mmr.release(); } catch (Throwable ignored) { }
        }

        // 3. Sidecar folder artwork
        if (path != null && !path.isEmpty()) {
            File parent = new File(path).getParentFile();
            if (parent != null && parent.isDirectory()) {
                for (String name : FOLDER_ART_NAMES) {
                    File img = new File(parent, name);
                    if (img.exists() && img.isFile()) {
                        Bitmap b = decodeSampledFile(img.getAbsolutePath(), maxDimPx);
                        if (b != null) return b;
                    }
                }
            }
        }

        // 4. Online thumbnail (off main thread only)
        if (track.thumbnail != null && track.thumbnail.startsWith("http")) {
            try (InputStream in = Warp.openPublic(track.thumbnail, 4000, 7000)) {
                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                byte[] raw = bos.toByteArray();
                if (raw.length > 0) return decodeSampledBytes(raw, maxDimPx);
            } catch (Throwable ignored) { }
        }

        return null;
    }

    private static Bitmap decodeSampledFile(String path, int reqSize) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(path, o);
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / s > reqSize) s *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = s;
        return BitmapFactory.decodeFile(path, d);
    }

    private static Bitmap decodeSampledBytes(byte[] data, int reqSize) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        int s = 1;
        while (Math.max(o.outWidth, o.outHeight) / s > reqSize) s *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = s;
        return BitmapFactory.decodeByteArray(data, 0, data.length, d);
    }

    /** Extracts a vibrant ambient glow color from album art for Lark Player's dynamic Now Playing stage. */
    static int extractDominantAccent(Bitmap bmp, int fallbackColor) {
        if (bmp == null || bmp.isRecycled()) return fallbackColor;
        int w = bmp.getWidth(), h = bmp.getHeight();
        if (w <= 0 || h <= 0) return fallbackColor;
        long rSum = 0, gSum = 0, bSum = 0;
        int count = 0;
        int stepX = Math.max(1, w / 8);
        int stepY = Math.max(1, h / 8);
        for (int y = stepY; y < h - stepY; y += stepY) {
            for (int x = stepX; x < w - stepX; x += stepX) {
                int px = bmp.getPixel(x, y);
                int r = Color.red(px), g = Color.green(px), b = Color.blue(px);
                int max = Math.max(r, Math.max(g, b));
                int min = Math.min(r, Math.min(g, b));
                if (max < 25 || (max > 235 && min > 220)) continue;
                rSum += r; gSum += g; bSum += b; count++;
            }
        }
        if (count == 0) return fallbackColor;
        int avg = Color.rgb((int) (rSum / count), (int) (gSum / count), (int) (bSum / count));
        float[] hsv = new float[3];
        Color.colorToHSV(avg, hsv);
        hsv[1] = Math.max(0.45f, Math.min(0.88f, hsv[1]));
        hsv[2] = Math.max(0.42f, Math.min(0.75f, hsv[2]));
        return Color.HSVToColor(hsv);
    }

    // ---- Synced .LRC & Plain Lyrics Engine ----

    static List<LyricLine> parseLyrics(String raw) {
        List<LyricLine> synced = new ArrayList<>();
        List<LyricLine> plain = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) return synced;

        String[] lines = raw.replace("\r\n", "\n").replace('\r', '\n').split("\n");
        for (String line : lines) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || LRC_META_LINE.matcher(trimmed).matches()) continue;
            Matcher m = LRC_TAG_PATTERN.matcher(trimmed);
            List<Long> stamps = new ArrayList<>();
            int lastEnd = 0;
            while (m.find()) {
                long min = Long.parseLong(m.group(1));
                long sec = Long.parseLong(m.group(2));
                String msStr = m.group(3);
                long ms = 0;
                if (msStr != null) {
                    if (msStr.length() == 1) ms = Long.parseLong(msStr) * 100L;
                    else if (msStr.length() == 2) ms = Long.parseLong(msStr) * 10L;
                    else ms = Long.parseLong(msStr.substring(0, 3));
                }
                stamps.add(min * 60_000L + sec * 1000L + ms);
                lastEnd = m.end();
            }
            if (!stamps.isEmpty()) {
                String txt = trimmed.substring(lastEnd).trim();
                if (!txt.isEmpty()) {
                    for (long ts : stamps) synced.add(new LyricLine(ts, txt));
                }
            } else {
                plain.add(new LyricLine(-1L, trimmed));
            }
        }
        if (!synced.isEmpty()) {
            Collections.sort(synced, (a, b) -> Long.compare(a.timeMs, b.timeMs));
            return synced;
        }
        return plain;
    }

    static int findActiveLyricLine(List<LyricLine> lines, long posMs) {
        if (lines == null || lines.isEmpty() || lines.get(0).timeMs < 0) return -1;
        int active = -1;
        for (int i = 0; i < lines.size(); i++) {
            long ts = lines.get(i).timeMs;
            if (ts < 0) continue;
            if (ts <= posMs) active = i;
            else break;
        }
        return active;
    }

    static String formatTimestampTag(long posMs) {
        long safe = Math.max(0L, posMs);
        long min = safe / 60_000L;
        long sec = (safe / 1000L) % 60L;
        long cs = (safe % 1000L) / 10L;
        return String.format(Locale.US, "[%02d:%02d.%02d] ", min, sec, cs);
    }

    static String loadLyricsForTrack(String trackKey, String localPath) {
        if (App.prefs != null && trackKey != null && !trackKey.isEmpty()) {
            try {
                JSONObject all = new JSONObject(App.prefs.getString(PREF_CUSTOM_LYRICS, "{}"));
                String saved = all.optString(trackKey, "");
                if (!saved.trim().isEmpty()) return saved;
            } catch (Exception ignored) { }
        }
        if (localPath != null && !localPath.isEmpty()) {
            int dot = localPath.lastIndexOf('.');
            String base = dot > 0 ? localPath.substring(0, dot) : localPath;
            for (String ext : new String[]{".lrc", ".LRC", ".txt"}) {
                File f = new File(base + ext);
                if (f.exists() && f.isFile() && f.length() < 512_000L) {
                    try (InputStream in = new java.io.FileInputStream(f)) {
                        return new String(readAllBytes(in), StandardCharsets.UTF_8);
                    } catch (Exception ignored) { }
                }
            }
            if (Id3TagWriter.isMp3Target(localPath, "")) {
                Id3TagWriter.ParsedTags tags = Id3TagWriter.readTags(new File(localPath));
                if (tags.lyrics != null && !tags.lyrics.trim().isEmpty()) {
                    return tags.lyrics;
                }
            }
        }
        return "";
    }

    static void saveCustomLyrics(String trackKey, String rawLyrics) {
        if (App.prefs == null || trackKey == null || trackKey.isEmpty()) return;
        try {
            JSONObject all = new JSONObject(App.prefs.getString(PREF_CUSTOM_LYRICS, "{}"));
            if (rawLyrics == null || rawLyrics.trim().isEmpty()) all.remove(trackKey);
            else all.put(trackKey, rawLyrics);
            App.prefs.edit().putString(PREF_CUSTOM_LYRICS, all.toString()).apply();
        } catch (Exception ignored) { }
    }

    static String readTextFromUri(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return "";
        try (InputStream in = ctx.getContentResolver().openInputStream(uri)) {
            if (in == null) return "";
            return new String(readAllBytes(in), StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static byte[] readAllBytes(InputStream in) throws java.io.IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0 && bos.size() < 1024 * 1024) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    // ---- Favorites & Custom Playlists ----

    static List<NexusMusicEngine.MusicTrack> favoriteTracks() {
        List<NexusMusicEngine.MusicTrack> out = new ArrayList<>();
        if (App.prefs == null) return out;
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_MUSIC_FAVS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                NexusMusicEngine.MusicTrack t = trackFromJson(arr.optJSONObject(i));
                if (t != null) out.add(t);
            }
        } catch (Exception ignored) { }
        return out;
    }

    static boolean isFavorite(String trackId) {
        if (trackId == null || trackId.isEmpty()) return false;
        for (NexusMusicEngine.MusicTrack t : favoriteTracks()) {
            if (trackId.equals(safeTrackKey(t))) return true;
        }
        return false;
    }

    static boolean toggleFavorite(NexusMusicEngine.MusicTrack track) {
        if (track == null || App.prefs == null) return false;
        String key = safeTrackKey(track);
        List<NexusMusicEngine.MusicTrack> list = favoriteTracks();
        boolean removed = list.removeIf(x -> key.equals(safeTrackKey(x)));
        if (!removed) list.add(0, track);
        JSONArray a = new JSONArray();
        for (NexusMusicEngine.MusicTrack t : list) a.put(trackToJson(t));
        App.prefs.edit().putString(PREF_MUSIC_FAVS, a.toString()).apply();
        return !removed;
    }

    static List<Playlist> playlists() {
        List<Playlist> out = new ArrayList<>();
        if (App.prefs == null) return out;
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_MUSIC_PLAYLISTS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                Playlist p = new Playlist();
                p.id = o.optString("id");
                p.name = o.optString("name");
                JSONArray ts = o.optJSONArray("tracks");
                for (int j = 0; ts != null && j < ts.length(); j++) {
                    NexusMusicEngine.MusicTrack t = trackFromJson(ts.optJSONObject(j));
                    if (t != null) p.tracks.add(t);
                }
                if (!p.id.isEmpty() && !p.name.isEmpty()) out.add(p);
            }
        } catch (Exception ignored) { }
        return out;
    }

    private static void savePlaylists(List<Playlist> list) {
        if (App.prefs == null) return;
        JSONArray arr = new JSONArray();
        for (Playlist p : list) {
            try {
                JSONArray ts = new JSONArray();
                for (NexusMusicEngine.MusicTrack t : p.tracks) ts.put(trackToJson(t));
                arr.put(new JSONObject().put("id", p.id).put("name", p.name).put("tracks", ts));
            } catch (JSONException ignored) { }
        }
        App.prefs.edit().putString(PREF_MUSIC_PLAYLISTS, arr.toString()).apply();
    }

    static Playlist createPlaylist(String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) return null;
        List<Playlist> all = playlists();
        Playlist p = new Playlist();
        p.id = "pl_" + System.currentTimeMillis() + "_" + (all.size() + 1);
        p.name = clean;
        all.add(0, p);
        savePlaylists(all);
        return p;
    }

    static void deletePlaylist(String playlistId) {
        List<Playlist> all = playlists();
        all.removeIf(p -> p.id.equals(playlistId));
        savePlaylists(all);
    }

    static boolean addToPlaylist(String playlistId, NexusMusicEngine.MusicTrack track) {
        if (playlistId == null || track == null) return false;
        String key = safeTrackKey(track);
        List<Playlist> all = playlists();
        for (Playlist p : all) {
            if (!p.id.equals(playlistId)) continue;
            for (NexusMusicEngine.MusicTrack ex : p.tracks) {
                if (key.equals(safeTrackKey(ex))) return false;
            }
            p.tracks.add(track);
            savePlaylists(all);
            return true;
        }
        return false;
    }

    static void removeFromPlaylist(String playlistId, String trackKey) {
        List<Playlist> all = playlists();
        for (Playlist p : all) {
            if (p.id.equals(playlistId)) {
                p.tracks.removeIf(t -> trackKey.equals(safeTrackKey(t)));
            }
        }
        savePlaylists(all);
    }

    private static JSONObject trackToJson(NexusMusicEngine.MusicTrack t) {
        JSONObject o = new JSONObject();
        try {
            o.put("id", safeTrackKey(t));
            o.put("title", t.title);
            o.put("artist", t.artist);
            o.put("album", t.album);
            o.put("duration", t.duration);
            o.put("thumbnail", t.thumbnail);
            o.put("source", t.source);
            o.put("videoId", t.videoId);
            o.put("directAudioUrl", t.directAudioUrl);
            o.put("directExt", t.directExt);
            o.put("headersJson", t.headersJson);
            o.put("sourcePageUrl", t.sourcePageUrl);
        } catch (JSONException ignored) { }
        return o;
    }

    private static NexusMusicEngine.MusicTrack trackFromJson(JSONObject o) {
        if (o == null) return null;
        NexusMusicEngine.MusicTrack t = new NexusMusicEngine.MusicTrack();
        t.id = o.optString("id");
        t.title = o.optString("title");
        t.artist = o.optString("artist");
        t.album = o.optString("album");
        t.duration = o.optString("duration");
        t.thumbnail = o.optString("thumbnail");
        t.source = o.optString("source");
        t.videoId = o.optString("videoId");
        t.directAudioUrl = o.optString("directAudioUrl");
        t.directExt = o.optString("directExt", "mp3");
        t.headersJson = o.optString("headersJson", "{}");
        t.sourcePageUrl = o.optString("sourcePageUrl");
        return t.title.isEmpty() ? null : t;
    }
}
