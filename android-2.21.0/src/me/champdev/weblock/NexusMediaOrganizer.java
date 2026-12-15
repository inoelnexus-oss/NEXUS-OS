package me.champdev.weblock;

import android.content.ContentResolver;
import android.content.Context;
import android.content.UriPermission;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.format.Formatter;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * PC-class Offline Video & Audio Organizer for NEXUS Player.
 * Scans ALL local device storage (MediaStore + MANAGE_EXTERNAL_STORAGE direct roots + Downloads + SAF),
 * extracts series/episode numbers naturally (1, 2, 3 ... 10), pairs local sidecar subtitles (.srt/.ass/.vtt),
 * and supports hybrid Series-Date+Chapter, Folder, Date, Natural Name, Size, Duration, and Format sorting.
 */
final class NexusMediaOrganizer {

    static final int SORT_SERIES_DATE_NAME = 0; // Newest series/batch first, episodes 1,2,3... ascending!
    static final int SORT_DATE_DESC = 1;
    static final int SORT_DATE_ASC = 2;
    static final int SORT_NAME_ASC = 3;
    static final int SORT_NAME_DESC = 4;
    static final int SORT_SIZE_DESC = 5;
    static final int SORT_DURATION_DESC = 6;
    static final int SORT_FORMAT_EXT = 7;

    private static final String PREF_LOCAL_POS = "nexus_player_local_pos_";
    private static final String PREF_LOCAL_DUR = "nexus_player_local_dur_";

    private static final Set<String> GENERIC_FOLDERS = new HashSet<>(java.util.Arrays.asList(
        "download", "downloads", "descargas", "movies", "movie", "peliculas",
        "video", "videos", "dcim", "camera", "pictures", "music", "musica",
        "documents", "nexus", "internal storage", "0", "emulated", "storage",
        "whatsapp video", "telegram", "telegram video", "recibido", "received", "screenrecordings", "screenshots"
    ));

    private static final Pattern P_S_E = Pattern.compile("(?i)(?:\\bS(\\d{1,3})[ ._-]*E(\\d{1,4})|\\b(\\d{1,2})x(\\d{1,4}))");
    private static final Pattern P_EP_TAG = Pattern.compile("(?i)(?:\\b(?:ep|eps|episodio|episode|cap|capitulo|chapter|part|parte)[ ._#-]*(\\d{1,4})\\b|\\s-\\s*(\\d{1,4})(?=\\s|\\[|\\(|\\.|$))");
    private static final Pattern P_TRAILING_NUM = Pattern.compile("(?:^|[ ._-])(\\d{1,4})(?:v\\d)?$");

    static final class MediaItem {
        String key = "";
        String title = "";
        String fileName = "";
        String folderName = "Interno";
        String folderPath = "";
        String seriesKey = "";
        int seasonNum = Integer.MAX_VALUE;
        int episodeNum = Integer.MAX_VALUE;
        String ext = "";
        String mime = "video/*";
        long size;
        long modifiedMs;
        long durationMs;
        int width;
        int height;
        String uriString = "";
        String localPath = "";
        String sourceBadge = "";
        String artist = "";
        String album = "";
        boolean isAudio;

        String playableUri() {
            if (localPath != null && !localPath.isEmpty()) {
                return Uri.fromFile(new File(localPath)).toString();
            }
            return uriString;
        }

        String resolutionLabel() {
            if (height >= 2000) return "4K";
            if (height >= 1000) return "1080p";
            if (height >= 700) return "720p";
            if (height >= 450) return "480p";
            if (height > 0) return height + "p";
            return ext.toUpperCase(Locale.ROOT);
        }

        long savedPosMs() {
            if (App.prefs == null || key.isEmpty()) return 0L;
            return App.prefs.getLong(PREF_LOCAL_POS + key.hashCode(), 0L);
        }

        int watchedPercent() {
            if (App.prefs == null || key.isEmpty()) return 0;
            long pos = savedPosMs();
            long dur = Math.max(durationMs, App.prefs.getLong(PREF_LOCAL_DUR + key.hashCode(), 0L));
            if (pos <= 2000L || dur <= 0L) return 0;
            return (int) Math.min(100, (pos * 100L) / dur);
        }
    }

    static final class FolderGroup {
        String folderName = "";
        String folderPath = "";
        long latestMs;
        long totalSize;
        final List<MediaItem> items = new ArrayList<>();
    }

    static final class DisplayGroup {
        String headerTitle = "";
        long latestMs;
        final List<MediaItem> items = new ArrayList<>();
    }

    private NexusMediaOrganizer() { }

    static void saveLocalProgress(String key, long posMs, long durMs) {
        if (App.prefs == null || key == null || key.isEmpty()) return;
        App.prefs.edit()
            .putLong(PREF_LOCAL_POS + key.hashCode(), Math.max(0L, posMs))
            .putLong(PREF_LOCAL_DUR + key.hashCode(), Math.max(0L, durMs))
            .apply();
    }

    static String sortLabel(int mode) {
        switch (mode) {
            case SORT_SERIES_DATE_NAME: return "Serie Reciente + Capítulos (1,2,3…)";
            case SORT_DATE_DESC: return "Fecha (Más recientes)";
            case SORT_DATE_ASC: return "Fecha (Más antiguos)";
            case SORT_NAME_ASC: return "Nombre A → Z (Natural)";
            case SORT_NAME_DESC: return "Nombre Z → A (Natural)";
            case SORT_SIZE_DESC: return "Tamaño (Mayor → Menor)";
            case SORT_DURATION_DESC: return "Duración (Más largos)";
            case SORT_FORMAT_EXT: return "Formato / Extensión";
            default: return "Serie Reciente + Capítulos";
        }
    }

    /** Natural PC-style comparison: "Cap 2" < "Cap 10" < "Solo Leveling 2" < "Solo Leveling 10". */
    static int compareNatural(String a, String b) {
        String sa = a == null ? "" : a.toLowerCase(Locale.ROOT);
        String sb = b == null ? "" : b.toLowerCase(Locale.ROOT);
        int ia = 0, ib = 0;
        int la = sa.length(), lb = sb.length();
        while (ia < la && ib < lb) {
            char ca = sa.charAt(ia), cb = sb.charAt(ib);
            if (Character.isDigit(ca) && Character.isDigit(cb)) {
                int za = ia; while (ia < la && sa.charAt(ia) == '0') ia++;
                int zb = ib; while (ib < lb && sb.charAt(ib) == '0') ib++;
                int naStart = ia; while (ia < la && Character.isDigit(sa.charAt(ia))) ia++;
                int nbStart = ib; while (ib < lb && Character.isDigit(sb.charAt(ib))) ib++;
                int naLen = ia - naStart, nbLen = ib - nbStart;
                if (naLen != nbLen) return Integer.compare(naLen, nbLen);
                for (int k = 0; k < naLen; k++) {
                    char da = sa.charAt(naStart + k), db = sb.charAt(nbStart + k);
                    if (da != db) return Character.compare(da, db);
                }
                int zerosA = naStart - za, zerosB = nbStart - zb;
                if (zerosA != zerosB) return Integer.compare(zerosA, zerosB);
            } else {
                if (ca != cb) return Character.compare(ca, cb);
                ia++; ib++;
            }
        }
        return Integer.compare(la - ia, lb - ib);
    }

    static int[] extractSeasonEpisode(String fileNameOrTitle) {
        if (fileNameOrTitle == null) return new int[]{Integer.MAX_VALUE, Integer.MAX_VALUE};
        String clean = stripExtAndTags(fileNameOrTitle);
        Matcher m1 = P_S_E.matcher(clean);
        if (m1.find()) {
            try {
                int s = Integer.parseInt(m1.group(1) != null ? m1.group(1) : m1.group(3));
                int e = Integer.parseInt(m1.group(2) != null ? m1.group(2) : m1.group(4));
                return new int[]{s, e};
            } catch (Exception ignored) { }
        }
        Matcher m2 = P_EP_TAG.matcher(clean);
        if (m2.find()) {
            try {
                int e = Integer.parseInt(m2.group(1) != null ? m2.group(1) : m2.group(2));
                return new int[]{1, e};
            } catch (Exception ignored) { }
        }
        Matcher m3 = P_TRAILING_NUM.matcher(clean.trim());
        if (m3.find()) {
            try {
                int e = Integer.parseInt(m3.group(1));
                if (e >= 0 && e < 5000) return new int[]{1, e};
            } catch (Exception ignored) { }
        }
        return new int[]{Integer.MAX_VALUE, Integer.MAX_VALUE};
    }

    static String stripExtAndTags(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("\\.[a-zA-Z0-9]{2,5}$", "");
        s = s.replaceAll("(?i)\\.(NEXUS|WEB-DL|WEBRip|BluRay|HDRip|BDRip|x264|x265|HEVC|H264|AAC)\\b", " ");
        s = s.replaceAll("\\[[^\\]]{1,40}\\]", " ");
        s = s.replaceAll("\\([^)]{1,30}\\)", " ");
        s = s.replaceAll("(?i)\\b(2160p|1080p|720p|480p|360p|4k|uhd|sub|dub|latino|castellano|vose|multi)\\b", " ");
        return s.replace('_', ' ').replace('.', ' ').replaceAll("\\s+", " ").trim();
    }

    static String extractSeriesKey(String fileNameOrTitle, String folderName) {
        String folder = folderName == null ? "" : folderName.trim();
        String folderClean = stripExtAndTags(folder).toLowerCase(Locale.ROOT);
        boolean specificFolder = !folderClean.isEmpty() && !GENERIC_FOLDERS.contains(folderClean);

        String base = stripExtAndTags(fileNameOrTitle);
        base = base.replaceAll("(?i)\\bS\\d{1,3}[ ._-]*E\\d{1,4}.*$", "");
        base = base.replaceAll("(?i)\\b\\d{1,2}x\\d{1,4}.*$", "");
        base = base.replaceAll("(?i)\\b(?:ep|eps|episodio|episode|cap|capitulo|chapter|part|parte)[ ._#-]*\\d{1,4}.*$", "");
        base = base.replaceAll("\\s+-\\s*\\d{1,4}.*$", "");
        base = base.replaceAll("(?:^|\\s)\\d{1,4}(?:v\\d)?$", "");
        base = base.replaceAll("[-_]+$", "").replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);

        if (specificFolder && (base.isEmpty() || base.length() <= 3 || base.contains(folderClean) || folderClean.contains(base))) {
            return folderClean;
        }
        if (!base.isEmpty()) return base;
        return specificFolder ? folderClean : "sin clasificar";
    }

    /** Formats a clean, friendly group header like "Solo Leveling" from seriesKey. */
    static String displaySeriesName(String key) {
        if (key == null || key.isEmpty()) return "Videos";
        String[] parts = key.split("\\s+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0)));
            if (p.length() > 1) sb.append(p.substring(1));
        }
        return sb.toString();
    }

    static List<MediaItem> sortItems(List<MediaItem> raw, int sortMode) {
        List<MediaItem> list = new ArrayList<>(raw);
        if (sortMode == SORT_SERIES_DATE_NAME) {
            final Map<String, Long> groupLatest = new HashMap<>();
            for (MediaItem m : list) {
                String gk = m.seriesKey.isEmpty() ? extractSeriesKey(m.title, m.folderName) : m.seriesKey;
                Long cur = groupLatest.get(gk);
                if (cur == null || m.modifiedMs > cur) groupLatest.put(gk, m.modifiedMs);
            }
            Collections.sort(list, (a, b) -> {
                String ka = a.seriesKey.isEmpty() ? extractSeriesKey(a.title, a.folderName) : a.seriesKey;
                String kb = b.seriesKey.isEmpty() ? extractSeriesKey(b.title, b.folderName) : b.seriesKey;
                if (!ka.equals(kb)) {
                    long la = groupLatest.containsKey(ka) ? groupLatest.get(ka) : a.modifiedMs;
                    long lb = groupLatest.containsKey(kb) ? groupLatest.get(kb) : b.modifiedMs;
                    int cmpDate = Long.compare(lb, la); // Newest series/batch FIRST!
                    if (cmpDate != 0) return cmpDate;
                    return compareNatural(ka, kb);
                }
                if (a.seasonNum != b.seasonNum) return Integer.compare(a.seasonNum, b.seasonNum);
                if (a.episodeNum != b.episodeNum) return Integer.compare(a.episodeNum, b.episodeNum);
                int nat = compareNatural(a.title, b.title);
                if (nat != 0) return nat;
                return Long.compare(a.modifiedMs, b.modifiedMs);
            });
            return list;
        }

        Comparator<MediaItem> cmp;
        switch (sortMode) {
            case SORT_DATE_ASC:
                cmp = (a, b) -> Long.compare(a.modifiedMs, b.modifiedMs);
                break;
            case SORT_NAME_ASC:
                cmp = (a, b) -> compareNatural(a.title, b.title);
                break;
            case SORT_NAME_DESC:
                cmp = (a, b) -> compareNatural(b.title, a.title);
                break;
            case SORT_SIZE_DESC:
                cmp = (a, b) -> Long.compare(b.size, a.size);
                break;
            case SORT_DURATION_DESC:
                cmp = (a, b) -> Long.compare(b.durationMs, a.durationMs);
                break;
            case SORT_FORMAT_EXT:
                cmp = (a, b) -> {
                    int ec = a.ext.compareToIgnoreCase(b.ext);
                    return ec != 0 ? ec : compareNatural(a.title, b.title);
                };
                break;
            case SORT_DATE_DESC:
            default:
                cmp = (a, b) -> Long.compare(b.modifiedMs, a.modifiedMs);
                break;
        }
        Collections.sort(list, cmp);
        return list;
    }

    static List<DisplayGroup> buildSeriesDisplayGroups(List<MediaItem> sortedHybridList) {
        Map<String, DisplayGroup> map = new LinkedHashMap<>();
        for (MediaItem m : sortedHybridList) {
            String gk = m.seriesKey.isEmpty() ? extractSeriesKey(m.title, m.folderName) : m.seriesKey;
            DisplayGroup g = map.get(gk);
            if (g == null) {
                g = new DisplayGroup();
                g.headerTitle = displaySeriesName(gk);
                map.put(gk, g);
            }
            if (m.modifiedMs > g.latestMs) g.latestMs = m.modifiedMs;
            g.items.add(m);
        }
        return new ArrayList<>(map.values());
    }

    static List<FolderGroup> buildFolderGroups(List<MediaItem> raw, int sortMode) {
        Map<String, FolderGroup> map = new LinkedHashMap<>();
        for (MediaItem m : raw) {
            String fk = m.folderPath != null && !m.folderPath.isEmpty() ? m.folderPath : m.folderName;
            FolderGroup g = map.get(fk);
            if (g == null) {
                g = new FolderGroup();
                g.folderName = m.folderName.isEmpty() ? "Interno" : m.folderName;
                g.folderPath = fk;
                map.put(fk, g);
            }
            g.totalSize += m.size;
            if (m.modifiedMs > g.latestMs) g.latestMs = m.modifiedMs;
            g.items.add(m);
        }
        List<FolderGroup> folders = new ArrayList<>(map.values());
        for (FolderGroup fg : folders) {
            int innerSort = sortMode == SORT_SERIES_DATE_NAME ? SORT_NAME_ASC : sortMode;
            List<MediaItem> sortedInner = sortItems(fg.items, innerSort);
            fg.items.clear();
            fg.items.addAll(sortedInner);
        }
        Collections.sort(folders, (a, b) -> {
            if (sortMode == SORT_NAME_ASC) return compareNatural(a.folderName, b.folderName);
            if (sortMode == SORT_NAME_DESC) return compareNatural(b.folderName, a.folderName);
            if (sortMode == SORT_SIZE_DESC) return Long.compare(b.totalSize, a.totalSize);
            if (sortMode == SORT_DATE_ASC) return Long.compare(a.latestMs, b.latestMs);
            return Long.compare(b.latestMs, a.latestMs);
        });
        return folders;
    }

    /** Finds matching local .srt / .ass / .vtt subtitles in the same folder (classic PC player feature!). */
    static ArrayList<String> findSidecarSubtitles(String localPath) {
        ArrayList<String> subs = new ArrayList<>();
        if (localPath == null || localPath.isEmpty()) return subs;
        try {
            File video = new File(localPath);
            File dir = video.getParentFile();
            if (dir == null || !dir.isDirectory()) return subs;
            String base = video.getName().replaceAll("\\.[a-zA-Z0-9]{2,5}$", "").toLowerCase(Locale.ROOT);
            File[] siblings = dir.listFiles();
            if (siblings == null) return subs;
            for (File f : siblings) {
                if (!f.isFile() || f.length() == 0) continue;
                String fn = f.getName().toLowerCase(Locale.ROOT);
                if (!(fn.endsWith(".srt") || fn.endsWith(".vtt") || fn.endsWith(".ass") || fn.endsWith(".ssa"))) continue;
                String sBase = fn.replaceAll("\\.[a-zA-Z0-9]{2,5}$", "");
                if (sBase.startsWith(base) || base.startsWith(sBase)) {
                    subs.add(Uri.fromFile(f).toString());
                }
            }
        } catch (Throwable ignored) { }
        return subs;
    }

    static List<MediaItem> scanAllVideos(Context ctx) {
        return scanAll(ctx, false);
    }

    static List<MediaItem> scanAllAudio(Context ctx) {
        return scanAll(ctx, true);
    }

    private static List<MediaItem> scanAll(Context ctx, boolean audioMode) {
        List<MediaItem> out = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();

        // 1. Completed NEXUS Downloads (direct file / content URI)
        for (Downloads.Item it : Downloads.list()) {
            if (!"done".equals(it.status) && !Downloads.hasPlayableData(it)) continue;
            if (it.out == null || it.out.isEmpty()) continue;
            String mime = Downloads.mimeOf(it.ext);
            boolean isAud = it.isAudioItem() || mime.startsWith("audio/");
            if (audioMode != isAud) continue;
            if (isAud && "webm".equalsIgnoreCase(it.ext)) mime = "audio/webm";
            MediaItem m = new MediaItem();
            m.isAudio = audioMode;
            m.title = it.name;
            m.ext = it.ext == null || it.ext.isEmpty() ? (audioMode ? "mp3" : "mp4") : it.ext;
            m.fileName = it.name + "." + m.ext;
            m.mime = mime;
            m.sourceBadge = "Descargas NEXUS";
            m.modifiedMs = it.created > 0 ? it.created : System.currentTimeMillis();
            if (it.out.startsWith("content://")) {
                m.uriString = it.out;
                m.size = it.total > 0 ? it.total : it.doneBytes();
                m.folderName = "NEXUS";
                m.folderPath = "NEXUS";
                m.key = m.uriString;
            } else {
                File f = new File(it.out);
                if (!f.exists() || f.length() <= 0) continue;
                m.localPath = f.getAbsolutePath();
                m.size = f.length();
                m.modifiedMs = Math.max(m.modifiedMs, f.lastModified());
                m.folderName = f.getParentFile() != null ? f.getParentFile().getName() : "NEXUS";
                m.folderPath = f.getParent() != null ? f.getParent() : "NEXUS";
                m.key = m.localPath;
            }
            enrichMetadata(m);
            if (seenKeys.add(m.key)) out.add(m);
        }

        // 2. Direct App-External & Readable Music/Downloads Directories + optional Full Storage Scan
        if (ctx != null && audioMode) {
            for (String type : new String[]{Environment.DIRECTORY_MUSIC, Environment.DIRECTORY_DOWNLOADS, Environment.DIRECTORY_PODCASTS}) {
                try {
                    File appDir = ctx.getExternalFilesDir(type);
                    if (appDir != null && appDir.exists()) {
                        scanDirectoryTree(appDir, true, out, seenKeys, 0);
                    }
                } catch (Throwable ignored) { }
            }
            String[] knownPublicRel = {
                Environment.DIRECTORY_MUSIC,
                Environment.DIRECTORY_MUSIC + "/NEXUS",
                Environment.DIRECTORY_DOWNLOADS,
                Environment.DIRECTORY_DOWNLOADS + "/NEXUS",
                Environment.DIRECTORY_PODCASTS,
                "Download/Spowlo", "Downloads/Spowlo", "Music/Spowlo",
                "Download/Seal", "Music/Seal", "Download/YTDLnis",
                "Music/Spotify", "Download/Spotify", "snaptube/download/SnapTube Audio", "VidMate/download"
            };
            File extRoot = null;
            try { extRoot = Environment.getExternalStorageDirectory(); } catch (Throwable ignored) { }
            if (extRoot != null) {
                for (String rel : knownPublicRel) {
                    try {
                        File d = new File(extRoot, rel);
                        if (d.isDirectory() && d.canRead()) {
                            scanDirectoryTree(d, true, out, seenKeys, 0);
                        }
                    } catch (Throwable ignored) { }
                }
            }
        }
        try {
            if ((Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) || Build.VERSION.SDK_INT < 30) {
                File root = Environment.getExternalStorageDirectory();
                if (root != null && root.exists()) {
                    scanDirectoryTree(root, audioMode, out, seenKeys, 0);
                }
            }
        } catch (Throwable ignored) { }

        // 3. MediaStore Query (captures scoped/external volumes & DownloadManager/Spotify/YouTube Music tracks!)
        if (ctx != null) {
            Uri colUri = audioMode ? MediaStore.Audio.Media.EXTERNAL_CONTENT_URI : MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            queryMediaStore(ctx, colUri, audioMode, out, seenKeys);
            if (audioMode && Build.VERSION.SDK_INT >= 29) {
                try {
                    queryExtraAudioFromMediaStore(ctx, MediaStore.Downloads.EXTERNAL_CONTENT_URI, out, seenKeys);
                    queryExtraAudioFromMediaStore(ctx, MediaStore.Files.getContentUri("external"), out, seenKeys);
                } catch (Throwable ignored) { }
            }
            scanSafTrees(ctx, audioMode, out, seenKeys);
        }
        return out;
    }

    private static void queryExtraAudioFromMediaStore(Context ctx, Uri colUri, List<MediaItem> out, Set<String> seen) {
        if (ctx == null || colUri == null) return;
        ContentResolver cr = ctx.getContentResolver();
        List<String> cols = new ArrayList<>();
        cols.add(MediaStore.MediaColumns._ID);
        cols.add(MediaStore.MediaColumns.DISPLAY_NAME);
        cols.add(MediaStore.MediaColumns.MIME_TYPE);
        cols.add(MediaStore.MediaColumns.SIZE);
        cols.add(MediaStore.MediaColumns.DATE_MODIFIED);
        cols.add(MediaStore.MediaColumns.DATA);
        if (Build.VERSION.SDK_INT >= 29) {
            cols.add(MediaStore.MediaColumns.RELATIVE_PATH);
        }
        try (Cursor c = cr.query(colUri, cols.toArray(new String[0]), null, null,
            MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
            if (c == null) return;
            int idI = c.getColumnIndex(MediaStore.MediaColumns._ID);
            int nmI = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
            int mmI = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE);
            int szI = c.getColumnIndex(MediaStore.MediaColumns.SIZE);
            int dtI = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
            int daI = c.getColumnIndex(MediaStore.MediaColumns.DATA);
            int rpI = Build.VERSION.SDK_INT >= 29 ? c.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH) : -1;
            int count = 0;
            while (c.moveToNext() && count++ < 1500 && out.size() < 1500) {
                long id = idI >= 0 ? c.getLong(idI) : -1L;
                if (id < 0) continue;
                String dn = nmI >= 0 ? c.getString(nmI) : "";
                String mime = mmI >= 0 ? c.getString(mmI) : "";
                String relPath = rpI >= 0 ? c.getString(rpI) : "";
                String dataPath = daI >= 0 ? c.getString(daI) : "";
                String ext = extOf(dn);
                String mimeLow = mime == null ? "" : mime.toLowerCase(Locale.ROOT);
                String relLow = (relPath == null ? "" : relPath) + " " + (dataPath == null ? "" : dataPath);
                relLow = relLow.toLowerCase(Locale.ROOT);
                boolean isWebmMusic = "webm".equals(ext)
                    && (mimeLow.startsWith("audio/") || relLow.contains("/music") || relLow.contains("spowlo") || relLow.contains("spotify") || relLow.contains("/nexus"));
                if (!isAudioExt(ext) && !mimeLow.startsWith("audio/") && !isWebmMusic) continue;

                long sz = szI >= 0 ? c.getLong(szI) : 0L;
                if (sz <= 1024L) continue;
                Uri uri = Uri.withAppendedPath(colUri, String.valueOf(id));
                String key = (dataPath != null && !dataPath.isEmpty()) ? dataPath : uri.toString();
                if (!seen.add(key)) continue;

                MediaItem m = new MediaItem();
                m.key = key;
                m.uriString = uri.toString();
                if (dataPath != null && !dataPath.isEmpty()) {
                    File f = new File(dataPath);
                    if (f.exists()) m.localPath = dataPath;
                }
                m.fileName = (dn == null || dn.isEmpty()) ? ("audio_" + id) : dn;
                m.title = stripExtension(m.fileName);
                m.ext = ext.isEmpty() ? "mp3" : ext;
                m.mime = isWebmMusic ? "audio/webm" : (mime != null && !mime.isEmpty() ? mime : "audio/*");
                m.size = sz;
                m.modifiedMs = dtI >= 0 ? c.getLong(dtI) * 1000L : 0L;
                m.isAudio = true;
                m.folderName = (relPath != null && !relPath.trim().isEmpty())
                    ? relPath.replaceAll("/+$", "") : "Descargas";
                m.folderPath = "mediastore/" + m.folderName;
                m.sourceBadge = "Descargas";
                enrichMetadata(m);
                out.add(m);
            }
        } catch (Throwable ignored) { }
    }

    private static void scanDirectoryTree(File dir, boolean audioMode, List<MediaItem> out, Set<String> seen, int depth) {
        if (depth > 5 || out.size() > 1500) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (out.size() > 1500) break;
            String name = f.getName();
            if (name == null || name.startsWith(".")) continue;
            if (f.isDirectory()) {
                if ("Android".equalsIgnoreCase(name)) continue;
                scanDirectoryTree(f, audioMode, out, seen, depth + 1);
                continue;
            }
            if (f.length() <= 1024L) continue;
            String ext = extOf(name);
            boolean match = audioMode ? isAudioExt(ext) : isVideoExt(ext);
            if (!match) continue;
            String path = f.getAbsolutePath();
            if (!seen.add(path)) continue;

            MediaItem m = new MediaItem();
            m.key = path;
            m.localPath = path;
            m.fileName = name;
            m.title = stripExtension(name);
            m.ext = ext;
            m.mime = audioMode ? "audio/*" : "video/*";
            m.size = f.length();
            m.modifiedMs = f.lastModified();
            m.isAudio = audioMode;
            File p = f.getParentFile();
            m.folderName = p != null ? p.getName() : "Interno";
            m.folderPath = p != null ? p.getAbsolutePath() : "/";
            m.sourceBadge = "Memoria";
            enrichMetadata(m);
            out.add(m);
        }
    }

    private static void queryMediaStore(Context ctx, Uri colUri, boolean audioMode, List<MediaItem> out, Set<String> seen) {
        ContentResolver cr = ctx.getContentResolver();
        List<String> cols = new ArrayList<>();
        cols.add(MediaStore.MediaColumns._ID);
        cols.add(MediaStore.MediaColumns.DISPLAY_NAME);
        cols.add(MediaStore.MediaColumns.MIME_TYPE);
        cols.add(MediaStore.MediaColumns.SIZE);
        cols.add(MediaStore.MediaColumns.DATE_MODIFIED);
        cols.add(MediaStore.MediaColumns.DURATION);
        cols.add(MediaStore.MediaColumns.DATA);
        if (Build.VERSION.SDK_INT >= 29) {
            cols.add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME);
        }
        if (audioMode) {
            cols.add(MediaStore.Audio.AudioColumns.ARTIST);
            cols.add(MediaStore.Audio.AudioColumns.ALBUM);
        } else {
            cols.add(MediaStore.MediaColumns.WIDTH);
            cols.add(MediaStore.MediaColumns.HEIGHT);
        }
        try (Cursor c = cr.query(colUri, cols.toArray(new String[0]), null, null,
            MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
            if (c == null) return;
            int idI = c.getColumnIndex(MediaStore.MediaColumns._ID);
            int nmI = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
            int mmI = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE);
            int szI = c.getColumnIndex(MediaStore.MediaColumns.SIZE);
            int dtI = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
            int duI = c.getColumnIndex(MediaStore.MediaColumns.DURATION);
            int daI = c.getColumnIndex(MediaStore.MediaColumns.DATA);
            int bktI = Build.VERSION.SDK_INT >= 29 ? c.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME) : -1;
            int artI = audioMode ? c.getColumnIndex(MediaStore.Audio.AudioColumns.ARTIST) : -1;
            int albI = audioMode ? c.getColumnIndex(MediaStore.Audio.AudioColumns.ALBUM) : -1;
            int wI = !audioMode ? c.getColumnIndex(MediaStore.MediaColumns.WIDTH) : -1;
            int hI = !audioMode ? c.getColumnIndex(MediaStore.MediaColumns.HEIGHT) : -1;
            int count = 0;
            while (c.moveToNext() && count++ < 1500) {
                long id = idI >= 0 ? c.getLong(idI) : -1L;
                if (id < 0) continue;
                String dataPath = daI >= 0 ? c.getString(daI) : "";
                Uri uri = Uri.withAppendedPath(colUri, String.valueOf(id));
                String dedupKey = (dataPath != null && !dataPath.isEmpty()) ? dataPath : uri.toString();

                long durMs = duI >= 0 ? Math.max(0L, c.getLong(duI)) : 0L;
                int vw = wI >= 0 ? c.getInt(wI) : 0;
                int vh = hI >= 0 ? c.getInt(hI) : 0;
                String msArtist = artI >= 0 ? c.getString(artI) : "";
                if (msArtist == null || "<unknown>".equalsIgnoreCase(msArtist.trim())) msArtist = "";
                String msAlbum = albI >= 0 ? c.getString(albI) : "";
                if (msAlbum == null || "<unknown>".equalsIgnoreCase(msAlbum.trim())) msAlbum = "";

                // Enrich existing file-scanned entry if it already exists!
                if (!seen.add(dedupKey)) {
                    for (MediaItem ex : out) {
                        if (dedupKey.equals(ex.key)) {
                            if (ex.durationMs <= 0 && durMs > 0) ex.durationMs = durMs;
                            if (ex.height <= 0 && vh > 0) { ex.width = vw; ex.height = vh; }
                            if (ex.uriString.isEmpty()) ex.uriString = uri.toString();
                            if (ex.artist.isEmpty() && !msArtist.isEmpty()) ex.artist = msArtist.trim();
                            if (ex.album.isEmpty() && !msAlbum.isEmpty()) ex.album = msAlbum.trim();
                            break;
                        }
                    }
                    continue;
                }

                long sz = szI >= 0 ? c.getLong(szI) : 0L;
                if (sz <= 0L) continue;
                String dn = nmI >= 0 ? c.getString(nmI) : ("media_" + id);
                MediaItem m = new MediaItem();
                m.key = dedupKey;
                m.uriString = uri.toString();
                if (dataPath != null && !dataPath.isEmpty()) {
                    File f = new File(dataPath);
                    if (f.exists()) {
                        m.localPath = dataPath;
                        m.folderName = f.getParentFile() != null ? f.getParentFile().getName() : "Galería";
                        m.folderPath = f.getParent() != null ? f.getParent() : "/";
                    }
                }
                if (m.folderPath.isEmpty()) {
                    String bkt = bktI >= 0 ? c.getString(bktI) : "";
                    m.folderName = (bkt != null && !bkt.trim().isEmpty()) ? bkt.trim() : (audioMode ? "Música" : "Galería");
                    m.folderPath = "mediastore/" + m.folderName;
                }
                m.fileName = dn != null ? dn : "video";
                m.title = stripExtension(m.fileName);
                m.ext = extOf(m.fileName);
                m.mime = mmI >= 0 && c.getString(mmI) != null ? c.getString(mmI) : (audioMode ? "audio/*" : "video/*");
                m.size = sz;
                m.modifiedMs = dtI >= 0 ? c.getLong(dtI) * 1000L : 0L;
                m.durationMs = durMs;
                m.width = vw;
                m.height = vh;
                m.artist = msArtist.trim();
                m.album = msAlbum.trim();
                m.isAudio = audioMode;
                m.sourceBadge = "MediaStore";
                enrichMetadata(m);
                out.add(m);
            }
        } catch (Throwable ignored) { }
    }

    static List<UriPermission> persistedSafFolders(Context ctx) {
        List<UriPermission> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            List<UriPermission> perms = ctx.getContentResolver().getPersistedUriPermissions();
            if (perms != null) {
                for (UriPermission p : perms) {
                    if (p.isReadPermission() && DocumentsContract.isTreeUri(p.getUri())) out.add(p);
                }
            }
        } catch (Throwable ignored) { }
        return out;
    }

    private static void scanSafTrees(Context ctx, boolean audioMode, List<MediaItem> out, Set<String> seen) {
        try {
            ContentResolver cr = ctx.getContentResolver();
            List<UriPermission> perms = cr.getPersistedUriPermissions();
            if (perms == null) return;
            for (UriPermission p : perms) {
                if (!p.isReadPermission()) continue;
                Uri tree = p.getUri();
                if (DocumentsContract.isTreeUri(tree)) {
                    scanSafDir(cr, tree, DocumentsContract.getTreeDocumentId(tree), "Carpeta", audioMode, out, seen, 0);
                }
            }
        } catch (Throwable ignored) { }
    }

    private static void scanSafDir(ContentResolver cr, Uri tree, String docId, String folderLabel,
                                   boolean audioMode, List<MediaItem> out, Set<String> seen, int depth) {
        if (depth > 3 || out.size() > 1500) return;
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId);
        String[] proj = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        };
        try (Cursor c = cr.query(children, proj, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext() && out.size() < 1500) {
                String id = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                long sz = c.isNull(3) ? 0L : c.getLong(3);
                long mod = c.isNull(4) ? 0L : c.getLong(4);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    scanSafDir(cr, tree, id, name != null ? name : folderLabel, audioMode, out, seen, depth + 1);
                    continue;
                }
                if (name == null || sz <= 1024L) continue;
                String ext = extOf(name);
                boolean ok = audioMode
                    ? (isAudioExt(ext) || (mime != null && mime.startsWith("audio/")))
                    : (isVideoExt(ext) || (mime != null && mime.startsWith("video/")));
                if (!ok) continue;
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(tree, id);
                String key = docUri.toString();
                if (!seen.add(key)) continue;

                MediaItem m = new MediaItem();
                m.key = key;
                m.uriString = key;
                m.fileName = name;
                m.title = stripExtension(name);
                m.ext = ext;
                m.mime = mime != null ? mime : (audioMode ? "audio/*" : "video/*");
                m.size = sz;
                m.modifiedMs = mod;
                m.isAudio = audioMode;
                m.folderName = folderLabel;
                m.folderPath = "saf://" + folderLabel;
                m.sourceBadge = "SAF";
                enrichMetadata(m);
                out.add(m);
            }
        } catch (Throwable ignored) { }
    }

    static void enrichMetadata(MediaItem m) {
        m.seriesKey = extractSeriesKey(m.fileName.isEmpty() ? m.title : m.fileName, m.folderName);
        int[] se = extractSeasonEpisode(m.fileName.isEmpty() ? m.title : m.fileName);
        m.seasonNum = se[0];
        m.episodeNum = se[1];
    }

    static String extOf(String name) {
        if (name == null) return "";
        int d = name.lastIndexOf('.');
        return d >= 0 && d + 1 < name.length() ? name.substring(d + 1).toLowerCase(Locale.ROOT) : "";
    }

    static String stripExtension(String name) {
        if (name == null) return "";
        int d = name.lastIndexOf('.');
        return d > 0 ? name.substring(0, d) : name;
    }

    static boolean isVideoExt(String ext) {
        switch (ext) {
            case "mp4": case "mkv": case "webm": case "mov": case "avi":
            case "ts": case "m2ts": case "mts": case "flv": case "m4v":
            case "3gp": case "wmv": case "divx": case "ogv": case "mpg": case "mpeg":
                return true;
            default:
                return false;
        }
    }

    static boolean isAudioExt(String ext) {
        switch (ext) {
            case "mp3": case "m4a": case "aac": case "flac": case "wav":
            case "ogg": case "opus": case "wma": case "alac": case "mka":
                return true;
            default:
                return false;
        }
    }

    static String formatDateShort(long ms) {
        if (ms <= 0L) return "";
        return new java.text.SimpleDateFormat("dd/MM/yy", Locale.getDefault()).format(new java.util.Date(ms));
    }

    static String formatSize(Context ctx, long bytes) {
        if (bytes <= 0) return "";
        return Formatter.formatFileSize(ctx, bytes);
    }
}
