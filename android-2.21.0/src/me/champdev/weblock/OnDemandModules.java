package me.champdev.weblock;

import android.content.Context;
import android.os.Build;
import android.system.Os;
import android.util.Log;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * #1 On-Demand Module Manager for NEXUS OS.
 *
 * Keeps the base APK ~45-190 MB smaller by storing FFmpeg codecs externally on demand
 * (downloading ONLY the single ABI needed by the user's device from official Maven Central AARs).
 *
 * Notice: tiny native ELF launchers (libffmpeg.so, libffprobe.so, libqjs.so)
 * reside inside signed nativeLibraryDir so ProcessBuilder execution complies with Android 10+
 * SELinux app_exec restrictions.
 */
public final class OnDemandModules {

    private static final String TAG = "OnDemandModules";

    static final String MOD_FFMPEG = "ffmpeg";

    static String MAVEN_FFMPEG_AAR =
        "https://repo1.maven.org/maven2/io/github/junkfood02/youtubedl-android/ffmpeg/0.18.1/ffmpeg-0.18.1.aar";

    private static final String PREF_PREFIX = "nexus_mod_";

    interface ProgressCallback {
        void onProgress(int percent, String statusMessage);
    }

    public static final class ModuleInfo {
        public final String id;
        public final String title;
        public final String subtitle;
        public final String version;
        public final long estimatedBytes;
        public final boolean installed;
        public final long diskBytes;
        public final String abi;

        ModuleInfo(String id, String title, String subtitle, String version,
                   long estimatedBytes, boolean installed, long diskBytes, String abi) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.version = version;
            this.estimatedBytes = estimatedBytes;
            this.installed = installed;
            this.diskBytes = diskBytes;
            this.abi = abi;
        }
    }

    static final class InstallResult {
        boolean success;
        String moduleId = "";
        String message = "";
        long bytesWritten;
    }

    private OnDemandModules() { }

    static String primaryAbi() {
        String[] abis = Build.SUPPORTED_ABIS;
        if (abis != null) {
            for (String a : abis) {
                if ("arm64-v8a".equals(a) || "armeabi-v7a".equals(a) || "x86_64".equals(a) || "x86".equals(a)) {
                    return a;
                }
            }
            if (abis.length > 0 && abis[0] != null && !abis[0].trim().isEmpty()) {
                return abis[0].trim();
            }
        }
        return "arm64-v8a";
    }

    static File modulesRoot(Context ctx) {
        File base = ctx.getNoBackupFilesDir() != null ? ctx.getNoBackupFilesDir() : ctx.getFilesDir();
        File root = new File(base, "nexus_modules");
        if (!root.exists()) root.mkdirs();
        return root;
    }

    static File ffmpegDir(Context ctx) {
        return new File(new File(modulesRoot(ctx), "packages"), "ffmpeg");
    }

    static File ffmpegLauncher(Context ctx) {
        return new File(ctx.getApplicationInfo().nativeLibraryDir, "libffmpeg.so");
    }

    static File ffprobeLauncher(Context ctx) {
        return new File(ctx.getApplicationInfo().nativeLibraryDir, "libffprobe.so");
    }

    static File quickJsLauncher(Context ctx) {
        return new File(ctx.getApplicationInfo().nativeLibraryDir, "libqjs.so");
    }

    static boolean isInstalled(Context ctx, String id) {
        if (ctx == null || id == null) return false;
        if (MOD_FFMPEG.equals(id)) {
            File dir = ffmpegDir(ctx);
            File marker = new File(dir, ".ready");
            File usr = new File(dir, "usr/lib");
            return marker.isFile() || (usr.isDirectory() && usr.list() != null && usr.list().length > 0);
        }
        return false;
    }

    static long diskUsageBytes(Context ctx, String id) {
        if (ctx == null || id == null) return 0L;
        if (MOD_FFMPEG.equals(id)) return dirSize(ffmpegDir(ctx));
        return 0L;
    }

    static long totalInstalledBytes(Context ctx) {
        return diskUsageBytes(ctx, MOD_FFMPEG);
    }

    static List<ModuleInfo> catalog(Context ctx) {
        String abi = primaryAbi();
        List<ModuleInfo> list = new ArrayList<>();
        boolean ffOk = isInstalled(ctx, MOD_FFMPEG);
        list.add(new ModuleInfo(
            MOD_FFMPEG,
            "FFmpeg + FFprobe Media Toolkit",
            "Fusión DASH video+audio HD, conversión MP3/M4A y extracción de metadatos (" + abi + ")",
            "7.1 · " + abi,
            33_500_000L,
            ffOk,
            ffOk ? diskUsageBytes(ctx, MOD_FFMPEG) : 0L,
            abi
        ));
        return list;
    }

    /** Downloads and installs a module on demand for ONLY the device's ABI. */
    static InstallResult installModule(Context ctx, String id, ProgressCallback cb) {
        InstallResult res = new InstallResult();
        res.moduleId = id == null ? "" : id;
        if (ctx == null) {
            res.message = "Contexto no disponible";
            return res;
        }
        Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        String abi = primaryAbi();
        try {
            if (MOD_FFMPEG.equals(id)) {
                File pkgDir = ffmpegDir(appCtx);
                res = installAarNativeZipModule(appCtx, id, MAVEN_FFMPEG_AAR,
                    "jni/" + abi + "/libffmpeg.zip.so", pkgDir, cb);
                if (res.success) markInstalled(id, "0.18.1-" + abi);
                return res;
            }

            res.message = "Módulo desconocido: " + id;
        } catch (Throwable t) {
            Log.w(TAG, "Error installing module " + id, t);
            res.success = false;
            res.message = "Error instalando " + id + ": " + t.getMessage();
        }
        return res;
    }

    /** Convenience helper: installs modular FFmpeg toolkit for single-ABI execution. */
    static InstallResult installStack(Context ctx, boolean includeFfmpeg, ProgressCallback cb) {
        if (!includeFfmpeg) {
            return okResult("stack", "Base ligera activa", 0L);
        }
        InstallResult ff = isInstalled(ctx, MOD_FFMPEG)
            ? okResult(MOD_FFMPEG, "FFmpeg ya instalado", diskUsageBytes(ctx, MOD_FFMPEG))
            : installModule(ctx, MOD_FFMPEG, cb);
        if (!ff.success) return ff;

        InstallResult done = new InstallResult();
        done.success = true;
        done.moduleId = "stack";
        done.bytesWritten = totalInstalledBytes(ctx);
        done.message = "FFmpeg listo (" + formatBytes(done.bytesWritten) + ")";
        report(cb, 100, done.message);
        return done;
    }

    static synchronized boolean uninstallModule(Context ctx, String id) {
        if (ctx == null || id == null) return false;
        boolean removed = false;
        if (MOD_FFMPEG.equals(id)) {
            removed = deleteRecursive(ffmpegDir(ctx));
        }
        if (App.prefs != null) {
            App.prefs.edit().remove(PREF_PREFIX + id).apply();
        }
        return removed;
    }

    static synchronized void uninstallAll(Context ctx) {
        uninstallModule(ctx, MOD_FFMPEG);
    }

    private static InstallResult installAarNativeZipModule(
        Context ctx, String moduleId, String aarUrl, String entryPath, File targetDir,
        ProgressCallback cb
    ) throws Exception {
        InstallResult res = new InstallResult();
        res.moduleId = moduleId;
        File cacheTmp = new File(ctx.getCacheDir(), "mod_" + moduleId + "_" + System.currentTimeMillis() + ".aar");
        File innerZip = new File(ctx.getCacheDir(), "inner_" + moduleId + "_" + System.currentTimeMillis() + ".zip");
        try {
            report(cb, 4, "Descargando paquete oficial (" + primaryAbi() + ")…");
            if (!downloadFileWithWarp(aarUrl, cacheTmp, cb, 4, 72, "Descargando módulo " + moduleId)) {
                res.message = "Falló la descarga de " + moduleId + ". Comprueba red o WARP.";
                return res;
            }
            report(cb, 75, "Extrayendo librería para " + primaryAbi() + "…");
            boolean found = false;
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(cacheTmp)))) {
                ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    String name = ze.getName();
                    if (entryPath.equals(name)) {
                        streamToFile(zis, innerZip);
                        found = true;
                    }
                    zis.closeEntry();
                }
            }
            if (!found || !innerZip.isFile()) {
                res.message = "No se encontró arquitectura " + primaryAbi() + " en el paquete.";
                return res;
            }
            report(cb, 86, "Descomprimiendo módulos en almacenamiento interno…");
            if (targetDir.exists()) deleteRecursive(targetDir);
            targetDir.mkdirs();
            unzipWithSymlinks(innerZip, targetDir);
            File marker = new File(targetDir, ".ready");
            try (FileOutputStream fos = new FileOutputStream(marker)) {
                fos.write(primaryAbi().getBytes(StandardCharsets.UTF_8));
            }
            res.success = true;
            res.bytesWritten = dirSize(targetDir);
            res.message = moduleId.toUpperCase(Locale.ROOT) + " listo (" + formatBytes(res.bytesWritten) + ")";
            report(cb, 100, res.message);
            return res;
        } finally {
            if (cacheTmp.exists()) cacheTmp.delete();
            if (innerZip.exists()) innerZip.delete();
        }
    }

    /**
     * Extracts POSIX zip archives including Unix symlinks
     * safely (with Zip-Slip path traversal guard).
     */
    static void unzipWithSymlinks(File archiveFile, File targetDir) throws Exception {
        String targetCanonical = targetDir.getCanonicalPath();
        List<String[]> pendingLinks = new ArrayList<>();
        try (ZipFile zip = ZipFile.builder().setFile(archiveFile).get()) {
            Enumeration<ZipArchiveEntry> entries = zip.getEntries();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                File dest = new File(targetDir, entry.getName());
                String destCanonical = dest.getCanonicalPath();
                if (!destCanonical.equals(targetCanonical) && !destCanonical.startsWith(targetCanonical + File.separator)) {
                    throw new SecurityException("Entrada ZIP fuera de destino: " + entry.getName());
                }
                if (entry.isDirectory()) {
                    dest.mkdirs();
                } else if (entry.isUnixSymlink()) {
                    String linkTarget = zip.getUnixSymlink(entry);
                    if (linkTarget != null && !linkTarget.isEmpty()) {
                        pendingLinks.add(new String[]{linkTarget, dest.getAbsolutePath()});
                    }
                } else {
                    if (dest.getParentFile() != null && !dest.getParentFile().exists()) {
                        dest.getParentFile().mkdirs();
                    }
                    try (InputStream is = zip.getInputStream(entry);
                         FileOutputStream fos = new FileOutputStream(dest)) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                    if ((entry.getUnixMode() & 0111) != 0) {
                        dest.setExecutable(true, false);
                    }
                }
            }
        }
        for (String[] pair : pendingLinks) {
            File linkFile = new File(pair[1]);
            if (linkFile.getParentFile() != null && !linkFile.getParentFile().exists()) {
                linkFile.getParentFile().mkdirs();
            }
            if (linkFile.exists()) linkFile.delete();
            try {
                Os.symlink(pair[0], pair[1]);
            } catch (Throwable err) {
                // On filesystems without symlink support, fall back to copying sibling if resolved
                File resolved = new File(linkFile.getParentFile(), pair[0]);
                if (resolved.isFile()) {
                    try { copyFile(resolved, linkFile); } catch (Throwable ignored) { }
                }
            }
        }
    }

    private static boolean downloadFileWithWarp(
        String rawUrl, File dest, ProgressCallback cb, int pctStart, int pctEnd, String label
    ) {
        if (downloadFileInternal(rawUrl, java.net.Proxy.NO_PROXY, dest, cb, pctStart, pctEnd, label)) {
            return true;
        }
        if (Warp.state == Warp.State.ON && Warp.port > 0) {
            java.net.Proxy warpProxy = new java.net.Proxy(
                java.net.Proxy.Type.HTTP,
                new java.net.InetSocketAddress("127.0.0.1", Warp.port)
            );
            return downloadFileInternal(rawUrl, warpProxy, dest, cb, pctStart, pctEnd, label);
        }
        return false;
    }

    private static boolean downloadFileInternal(
        String rawUrl, java.net.Proxy proxy, File dest, ProgressCallback cb, int pctStart, int pctEnd, String label
    ) {
        String current = rawUrl;
        for (int hops = 0; hops < 6; hops++) {
            HttpURLConnection conn = null;
            try {
                int cMs = NetSpeedGuard.isUltraSlow() ? 18000 : 10000;
                int rMs = NetSpeedGuard.isUltraSlow() ? 35000 : 20000;
                conn = Warp.connect(current, proxy, cMs, rMs);
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setRequestProperty("User-Agent", "NEXUS-OS/1.0 Android");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) return false;
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code < 200 || code >= 300) {
                    return false;
                }
                long total = conn.getContentLengthLong();
                if (dest.getParentFile() != null && !dest.getParentFile().exists()) {
                    dest.getParentFile().mkdirs();
                }
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream out = new FileOutputStream(dest)) {
                    byte[] buf = new byte[16384];
                    long read = 0;
                    int n;
                    int lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        read += n;
                        if (total > 0) {
                            int p = pctStart + (int) (((pctEnd - pctStart) * read) / total);
                            if (p != lastPct) {
                                lastPct = p;
                                report(cb, p, label + " (" + formatBytes(read) + " / " + formatBytes(total) + ")");
                            }
                        }
                    }
                }
                return dest.isFile() && dest.length() > 0;
            } catch (Throwable t) {
                Log.w(TAG, "Download error for " + current + ": " + t.getMessage());
                return false;
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return false;
    }

    static String formatBytes(long bytes) {
        if (bytes <= 0L) return "0 B";
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1024L * 1024L) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024L * 1024L) return String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }

    static String summaryBadgeText(Context ctx) {
        if (!isInstalled(ctx, MOD_FFMPEG)) return "0/1 módulos · Base ligera";
        return "FFmpeg activo · " + formatBytes(totalInstalledBytes(ctx));
    }

    private static InstallResult okResult(String id, String msg, long bytes) {
        InstallResult r = new InstallResult();
        r.success = true;
        r.moduleId = id;
        r.message = msg;
        r.bytesWritten = bytes;
        return r;
    }

    private static void markInstalled(String id, String version) {
        if (App.prefs != null) {
            App.prefs.edit().putString(PREF_PREFIX + id, version).apply();
        }
    }

    private static void report(ProgressCallback cb, int pct, String msg) {
        if (cb != null) cb.onProgress(Math.max(0, Math.min(100, pct)), msg == null ? "" : msg);
    }

    private static void streamToFile(InputStream in, File outFile) throws Exception {
        if (outFile.getParentFile() != null && !outFile.getParentFile().exists()) {
            outFile.getParentFile().mkdirs();
        }
        try (FileOutputStream fos = new FileOutputStream(outFile)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private static long dirSize(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        long sum = 0L;
        File[] children = f.listFiles();
        if (children != null) {
            for (File c : children) sum += dirSize(c);
        }
        return sum;
    }

    private static boolean deleteRecursive(File f) {
        if (f == null || !f.exists()) return true;
        if (f.isDirectory()) {
            File[] children = f.listFiles();
            if (children != null) {
                for (File c : children) deleteRecursive(c);
            }
        }
        return f.delete();
    }
}
