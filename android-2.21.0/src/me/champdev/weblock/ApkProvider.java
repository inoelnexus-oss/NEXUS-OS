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
    static final String APK_FILE_NAME = "NEXUS_OS_V1.0.apk";

    static Uri apkUri() {
        return Uri.parse("content://" + AUTHORITY + "/" + APK_FILE_NAME);
    }

    static Uri receivedFileUri(String fileName) {
        return Uri.parse("content://" + AUTHORITY + "/received/" + Uri.encode(fileName));
    }

    private static File resolveTarget(Context ctx, Uri uri) {
        if (ctx == null || uri == null) return null;
        String path = uri.getPath();
        if (path != null && path.startsWith("/received/")) {
            String name = new File(Uri.decode(path.substring("/received/".length()))).getName();
            if (name.isEmpty()) return null;
            return new File(new File(ctx.getFilesDir(), "recibidos"), name);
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
        String disp = target != null && uri.getPath() != null && uri.getPath().startsWith("/received/")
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
        if (uri != null && uri.getPath() != null && uri.getPath().startsWith("/received/")) {
            String ext = android.webkit.MimeTypeMap.getFileExtensionFromUrl(uri.toString());
            if (ext != null && !ext.isEmpty()) {
                String mime = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.toLowerCase(java.util.Locale.ROOT));
                if (mime != null) return mime;
            }
            return "application/octet-stream";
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
