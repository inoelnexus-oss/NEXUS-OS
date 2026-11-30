package me.champdev.weblock;

import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.UriPermission;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.util.Size;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * In-screen media & installed apps indexer for NearbyShareActivity.
 * Compliant with Google Play scoped-storage & package-visibility rules:
 * - Uses <queries> launcher intent for installed APKs ("Aplicaciones")
 * - Combines NEXUS Downloads, Received files, app-accessible MediaStore, Android Photo Picker selections,
 *   and persistent Storage Access Framework (SAF) linked folders ("Galería", "Video", "Audio", "Buscar").
 */
final class NearbyMediaIndexer {

    static final class Entry {
        String key = "";        // unique dedup key (uri string or file path)
        String tab = "gallery"; // app, gallery, video, audio
        String title = "";
        String sub = "";
        String mime = "application/octet-stream";
        long size = 0L;
        long dateSec = 0L;
        long durationMs = 0L;
        Uri contentUri;
        File localFile;
        String packageName = "";
        Drawable appIcon;
    }

    static List<Entry> loadInstalledApps(Context ctx) {
        List<Entry> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            PackageManager pm = ctx.getPackageManager();
            Intent main = new Intent(Intent.ACTION_MAIN, null);
            main.addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> resolved = pm.queryIntentActivities(main, 0);
            Set<String> seen = new HashSet<>();
            for (ResolveInfo ri : resolved) {
                if (ri.activityInfo == null || ri.activityInfo.applicationInfo == null) continue;
                ApplicationInfo ai = ri.activityInfo.applicationInfo;
                String pkg = ai.packageName;
                if (pkg == null || !seen.add(pkg)) continue;
                String src = ai.publicSourceDir != null && !ai.publicSourceDir.isEmpty() ? ai.publicSourceDir : ai.sourceDir;
                if (src == null || src.isEmpty()) continue;
                File apk = new File(src);
                if (!apk.exists() || apk.length() <= 0) continue;

                Entry e = new Entry();
                e.tab = "app";
                e.packageName = pkg;
                CharSequence lbl = ai.loadLabel(pm);
                String appName = lbl != null ? lbl.toString().trim() : pkg;
                String ver = "";
                try {
                    PackageInfo pi = pm.getPackageInfo(pkg, 0);
                    if (pi != null && pi.versionName != null) ver = "v" + pi.versionName;
                } catch (Exception ignored) { }
                e.title = appName;
                e.sub = (ver.isEmpty() ? "" : ver + " · ") + pkg;
                e.mime = "application/vnd.android.package-archive";
                e.localFile = apk;
                e.size = apk.length();
                e.dateSec = apk.lastModified() / 1000L;
                e.key = "app:" + pkg;
                try { e.appIcon = ai.loadIcon(pm); } catch (Throwable ignored) { }
                out.add(e);
            }
            Collections.sort(out, (a, b) -> {
                if (ctx.getPackageName().equals(a.packageName)) return -1;
                if (ctx.getPackageName().equals(b.packageName)) return 1;
                return a.title.compareToIgnoreCase(b.title);
            });
        } catch (Throwable ignored) { }
        return out;
    }

    static List<Entry> loadMediaTab(Context ctx, String tab, List<NearbyShareActivity.ReceivedItem> received) {
        List<Entry> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        // 1. Add NEXUS Downloads matching the category
        for (Downloads.Item it : Downloads.list()) {
            if (!"done".equals(it.status) && !Downloads.hasPlayableData(it)) continue;
            if (it.out == null || it.out.isEmpty()) continue;
            String mime = Downloads.mimeOf(it.ext);
            String targetTab = mime.startsWith("audio/") ? "audio" : "video";
            if (!"gallery".equals(tab) && !tab.equals(targetTab)) continue;
            Entry e = new Entry();
            e.tab = targetTab;
            e.title = it.name + (it.ext == null || it.ext.isEmpty() ? "" : "." + it.ext);
            e.mime = mime;
            e.dateSec = it.created / 1000L;
            if (it.out.startsWith("content://")) {
                e.contentUri = Uri.parse(it.out);
                e.size = it.total > 0 ? it.total : it.doneBytes();
                e.key = it.out;
            } else {
                File f = new File(it.out);
                if (!f.exists() || f.length() <= 0) continue;
                e.localFile = f;
                e.size = f.length();
                e.key = f.getAbsolutePath();
            }
            e.sub = "Descargas NEXUS";
            if (seen.add(e.key)) out.add(e);
        }

        // 2. Add Received items matching category
        if (received != null) {
            for (NearbyShareActivity.ReceivedItem r : received) {
                if (r.uriOrPath == null || r.uriOrPath.isEmpty()) continue;
                String low = r.name.toLowerCase(Locale.ROOT);
                boolean isImg = r.mime.startsWith("image/") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp");
                boolean isVid = r.mime.startsWith("video/") || low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm") || low.endsWith(".ts");
                boolean isAud = r.mime.startsWith("audio/") || low.endsWith(".mp3") || low.endsWith(".m4a") || low.endsWith(".aac") || low.endsWith(".flac") || low.endsWith(".wav");
                if ("gallery".equals(tab) && !(isImg || isVid)) continue;
                if ("video".equals(tab) && !isVid) continue;
                if ("audio".equals(tab) && !isAud) continue;

                Entry e = new Entry();
                e.tab = isAud ? "audio" : (isVid ? "video" : "gallery");
                e.title = r.name;
                e.mime = r.mime;
                e.size = r.size;
                e.dateSec = r.ts / 1000L;
                e.sub = "Recibido";
                if (r.uriOrPath.startsWith("content://")) e.contentUri = Uri.parse(r.uriOrPath);
                else e.localFile = new File(r.uriOrPath);
                e.key = r.uriOrPath;
                if (seen.add(e.key)) out.add(e);
            }
        }

        // 3. Query MediaStore (returns app-owned media & any accessible device media)
        if ("gallery".equals(tab) || "video".equals(tab)) {
            queryMediaStore(ctx, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video", out, seen);
        }
        if ("gallery".equals(tab)) {
            queryMediaStore(ctx, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "gallery", out, seen);
        }
        if ("audio".equals(tab)) {
            queryMediaStore(ctx, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, "audio", out, seen);
        }

        // 4. Query persisted SAF linked folders (Movies, Music, DCIM, Download, etc.)
        scanPersistedSafTrees(ctx, tab, out, seen);

        // 5. Direct storage scan when "Acceso a todos los archivos" (MANAGE_EXTERNAL_STORAGE) is granted
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) {
            scanDirectStorageRoots(tab, out, seen);
        }

        Collections.sort(out, (a, b) -> Long.compare(b.dateSec, a.dateSec));
        return out;
    }

    private static void queryMediaStore(Context ctx, Uri collection, String tabKind, List<Entry> out, Set<String> seen) {
        if (ctx == null) return;
        ContentResolver cr = ctx.getContentResolver();
        List<String> cols = new ArrayList<>();
        cols.add(MediaStore.MediaColumns._ID);
        cols.add(MediaStore.MediaColumns.DISPLAY_NAME);
        cols.add(MediaStore.MediaColumns.MIME_TYPE);
        cols.add(MediaStore.MediaColumns.SIZE);
        cols.add(MediaStore.MediaColumns.DATE_MODIFIED);
        if ("video".equals(tabKind) || "audio".equals(tabKind)) {
            cols.add(MediaStore.MediaColumns.DURATION);
        }
        try (Cursor c = cr.query(collection, cols.toArray(new String[0]), null, null,
            MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
            if (c == null) return;
            int idCol = c.getColumnIndex(MediaStore.MediaColumns._ID);
            int nmCol = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME);
            int mmCol = c.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE);
            int szCol = c.getColumnIndex(MediaStore.MediaColumns.SIZE);
            int dtCol = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED);
            int duCol = c.getColumnIndex(MediaStore.MediaColumns.DURATION);
            int count = 0;
            while (c.moveToNext() && count < 250) {
                long id = idCol >= 0 ? c.getLong(idCol) : -1L;
                if (id < 0) continue;
                Uri uri = Uri.withAppendedPath(collection, String.valueOf(id));
                String key = uri.toString();
                if (!seen.add(key)) continue;
                Entry e = new Entry();
                e.key = key;
                e.tab = tabKind;
                e.contentUri = uri;
                e.title = nmCol >= 0 && c.getString(nmCol) != null ? c.getString(nmCol) : ("archivo_" + id);
                e.mime = mmCol >= 0 && c.getString(mmCol) != null ? c.getString(mmCol) : ("audio".equals(tabKind) ? "audio/*" : ("video".equals(tabKind) ? "video/*" : "image/*"));
                e.size = szCol >= 0 ? Math.max(0L, c.getLong(szCol)) : 0L;
                e.dateSec = dtCol >= 0 ? Math.max(0L, c.getLong(dtCol)) : 0L;
                e.durationMs = duCol >= 0 ? Math.max(0L, c.getLong(duCol)) : 0L;
                if (e.size <= 0L) continue;
                out.add(e);
                count++;
            }
        } catch (Throwable ignored) { }
    }

    private static void scanPersistedSafTrees(Context ctx, String tab, List<Entry> out, Set<String> seen) {
        if (ctx == null) return;
        try {
            ContentResolver cr = ctx.getContentResolver();
            List<UriPermission> perms = cr.getPersistedUriPermissions();
            if (perms == null || perms.isEmpty()) return;
            for (UriPermission p : perms) {
                if (!p.isReadPermission()) continue;
                Uri treeUri = p.getUri();
                if (!DocumentsContract.isTreeUri(treeUri)) continue;
                String rootDocId = DocumentsContract.getTreeDocumentId(treeUri);
                scanSafFolder(cr, treeUri, rootDocId, tab, out, seen, 0);
            }
        } catch (Throwable ignored) { }
    }

    private static void scanSafFolder(ContentResolver cr, Uri treeUri, String parentDocId, String tab,
                                      List<Entry> out, Set<String> seen, int depth) {
        if (depth > 2 || out.size() > 300) return;
        Uri childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId);
        String[] proj = {
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        };
        try (Cursor c = cr.query(childrenUri, proj, null, null, null)) {
            if (c == null) return;
            while (c.moveToNext() && out.size() <= 300) {
                String docId = c.getString(0);
                String name = c.getString(1);
                String mime = c.getString(2);
                long size = c.isNull(3) ? 0L : c.getLong(3);
                long lastMod = c.isNull(4) ? 0L : c.getLong(4);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                    scanSafFolder(cr, treeUri, docId, tab, out, seen, depth + 1);
                    continue;
                }
                if (mime == null) mime = "application/octet-stream";
                String low = name == null ? "" : name.toLowerCase(Locale.ROOT);
                boolean isImg = mime.startsWith("image/") || low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp");
                boolean isVid = mime.startsWith("video/") || low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm") || low.endsWith(".mov") || low.endsWith(".avi") || low.endsWith(".ts");
                boolean isAud = mime.startsWith("audio/") || low.endsWith(".mp3") || low.endsWith(".m4a") || low.endsWith(".aac") || low.endsWith(".flac") || low.endsWith(".wav") || low.endsWith(".ogg");
                if ("gallery".equals(tab) && !(isImg || isVid)) continue;
                if ("video".equals(tab) && !isVid) continue;
                if ("audio".equals(tab) && !isAud) continue;
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
                String key = docUri.toString();
                if (!seen.add(key)) continue;

                Entry e = new Entry();
                e.key = key;
                e.tab = isAud ? "audio" : (isVid ? "video" : "gallery");
                e.title = name != null ? name : "archivo";
                e.sub = "Carpeta vinculada";
                e.mime = mime;
                e.size = size;
                e.dateSec = lastMod / 1000L;
                e.contentUri = docUri;
                out.add(e);
            }
        } catch (Throwable ignored) { }
    }

    static boolean hasFullStorageAccess(Context ctx) {
        if (Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()) return true;
        return hasLinkedSafFolder(ctx);
    }

    static boolean hasLinkedSafFolder(Context ctx) {
        if (ctx == null) return false;
        try {
            List<UriPermission> perms = ctx.getContentResolver().getPersistedUriPermissions();
            return perms != null && !perms.isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void scanDirectStorageRoots(String tab, List<Entry> out, Set<String> seen) {
        try {
            File ext = Environment.getExternalStorageDirectory();
            if (ext == null || !ext.exists()) return;
            String[] roots = {"DCIM", "Pictures", "Movies", "Download", "Music", "Documents"};
            for (String rootName : roots) {
                if (out.size() > 350) break;
                File dir = new File(ext, rootName);
                if (dir.isDirectory()) scanDirRecursive(dir, rootName, tab, out, seen, 0);
            }
        } catch (Throwable ignored) { }
    }

    private static void scanDirRecursive(File dir, String rootName, String tab, List<Entry> out, Set<String> seen, int depth) {
        if (depth > 2 || out.size() > 350) return;
        File[] files = dir.listFiles();
        if (files == null) return;
        for (File f : files) {
            if (out.size() > 350) break;
            String name = f.getName();
            if (name == null || name.startsWith(".")) continue;
            if (f.isDirectory()) {
                if (!"Android".equals(name)) scanDirRecursive(f, rootName, tab, out, seen, depth + 1);
                continue;
            }
            if (f.length() <= 0L) continue;
            String low = name.toLowerCase(Locale.ROOT);
            boolean isImg = low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp") || low.endsWith(".gif");
            boolean isVid = low.endsWith(".mp4") || low.endsWith(".mkv") || low.endsWith(".webm") || low.endsWith(".mov") || low.endsWith(".avi") || low.endsWith(".ts") || low.endsWith(".m4v");
            boolean isAud = low.endsWith(".mp3") || low.endsWith(".m4a") || low.endsWith(".aac") || low.endsWith(".flac") || low.endsWith(".wav") || low.endsWith(".ogg");
            if ("gallery".equals(tab) && !(isImg || isVid)) continue;
            if ("video".equals(tab) && !isVid) continue;
            if ("audio".equals(tab) && !isAud) continue;
            String key = f.getAbsolutePath();
            if (!seen.add(key)) continue;

            Entry e = new Entry();
            e.key = key;
            e.tab = isAud ? "audio" : (isVid ? "video" : "gallery");
            e.title = name;
            e.sub = rootName;
            e.mime = isImg ? "image/*" : (isVid ? "video/*" : "audio/*");
            e.localFile = f;
            e.size = f.length();
            e.dateSec = f.lastModified() / 1000L;
            out.add(e);
        }
    }

    static Bitmap loadThumbnailBitmap(Context ctx, Entry e, int sizePx) {
        if (ctx == null || e == null) return null;
        try {
            if (e.contentUri != null) {
                if (Build.VERSION.SDK_INT >= 29) {
                    try {
                        return ctx.getContentResolver().loadThumbnail(e.contentUri, new Size(sizePx, sizePx), null);
                    } catch (Throwable ignored) { }
                }
                if (e.mime.startsWith("image/")) {
                    try (java.io.InputStream in = ctx.getContentResolver().openInputStream(e.contentUri)) {
                        BitmapFactory.Options opts = new BitmapFactory.Options();
                        opts.inSampleSize = 4;
                        return BitmapFactory.decodeStream(in, null, opts);
                    }
                }
            } else if (e.localFile != null && e.localFile.exists()) {
                if (e.mime.startsWith("video/")) {
                    if (Build.VERSION.SDK_INT >= 29) {
                        return ThumbnailUtils.createVideoThumbnail(e.localFile, new Size(sizePx, sizePx), null);
                    }
                } else if (e.mime.startsWith("image/")) {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inSampleSize = 4;
                    return BitmapFactory.decodeFile(e.localFile.getAbsolutePath(), opts);
                }
            }
        } catch (Throwable ignored) { }
        return null;
    }

    static String formatDuration(long ms) {
        if (ms <= 0L) return "";
        long sec = ms / 1000L;
        long m = sec / 60L;
        long s = sec % 60L;
        long h = m / 60L;
        if (h > 0) return String.format(Locale.ROOT, "%d:%02d:%02d", h, m % 60L, s);
        return String.format(Locale.ROOT, "%02d:%02d", m, s);
    }
}
