package me.champdev.weblock;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;

/**
 * Lightweight dependency-free ContentProvider that shares the currently installed APK
 * for "Compartir aplicación" without needing external storage permissions.
 */
public class ApkProvider extends ContentProvider {
    static final String AUTHORITY = "me.champdev.weblock.apkprovider";
    static final String APK_FILE_NAME = "Nexus_OS.apk";

    static Uri apkUri() {
        return Uri.parse("content://" + AUTHORITY + "/" + APK_FILE_NAME);
    }

    private static final java.util.Set<String> MEDIA_EXTS = new java.util.HashSet<>(java.util.Arrays.asList(
        "mp4", "mkv", "webm", "m4v", "mov", "avi", "flv", "wmv", "divx", "rmvb", "vob", "ogv", "ts", "m2ts",
        "3gp", "asf", "mp3", "m4a", "aac", "flac", "ogg", "opus", "wav"
    ));

    static Uri receivedFileUri(String fileName) {
        return Uri.parse("content://" + AUTHORITY + "/received/" + Uri.encode(fileName));
    }

    static Uri mediaUri(File file) {
        if (file == null) return null;
        return Uri.parse("content://" + AUTHORITY + "/media" + Uri.encode(file.getAbsolutePath(), "/"));
    }

    private static boolean isAllowedMediaFile(Context ctx, File target) {
        try {
            if (target == null || !target.isFile()) return false;
            String name = target.getName();
            int dot = name.lastIndexOf('.');
            if (dot <= 0) return false;
            String ext = name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT);
            if (!MEDIA_EXTS.contains(ext)) return false;

            String canon = target.getCanonicalPath();
            String extRoot = android.os.Environment.getExternalStorageDirectory().getCanonicalPath();
            if (canon.startsWith(extRoot + File.separator)) return true;
            File appExt = ctx.getExternalFilesDir(null);
            if (appExt != null && canon.startsWith(appExt.getCanonicalPath() + File.separator)) return true;
            File recDir = new File(ctx.getFilesDir(), "recibidos");
            if (canon.startsWith(recDir.getCanonicalPath() + File.separator)) return true;
            return false;
        } catch (Throwable t) {
            return false;
        }
    }

    private static File resolveTarget(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return null;
        String path = uri.getPath();
        if (path != null && path.startsWith("/received/")) {
            String name = new File(Uri.decode(path.substring("/received/".length()))).getName();
            if (name.isEmpty()) return null;
            return new File(new File(ctx.getFilesDir(), "recibidos"), name);
        }
        if (path != null && path.startsWith("/media/")) {
            String decoded = Uri.decode(path.substring("/media".length()));
            File f = new File(decoded);
            return isAllowedMediaFile(ctx, f) ? f : null;
        }
        String src = ctx.getApplicationInfo() != null ? ctx.getApplicationInfo().sourceDir : null;
        return (src == null || src.isEmpty()) ? null : new File(src);
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File target = resolveTarget(getContext(), uri);
        if (target == null || !target.exists() || !target.canRead()) {
            throw new FileNotFoundException("File unreadable");
        }
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File target = resolveTarget(getContext(), uri);
        long size = target != null && target.exists() ? target.length() : 0L;
        String path = uri != null ? uri.getPath() : null;
        String disp = target != null && path != null && (path.startsWith("/received/") || path.startsWith("/media/"))
            ? target.getName() : APK_FILE_NAME;
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor cur = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = disp;
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = size;
        }
        cur.addRow(row);
        return cur;
    }

    @Override public String getType(Uri uri) {
        String path = uri != null ? uri.getPath() : null;
        if (path != null && (path.startsWith("/received/") || path.startsWith("/media/"))) {
            String ext = android.webkit.MimeTypeMap.getFileExtensionFromUrl(uri.toString());
            if (ext != null && !ext.isEmpty()) {
                String mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(java.util.Locale.ROOT));
                if (mime != null) return mime;
            }
            return path.startsWith("/media/") ? "video/*" : "application/octet-stream";
        }
        return "application/vnd.android.package-archive";
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
