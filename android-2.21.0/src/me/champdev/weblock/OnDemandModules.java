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
    static final String MOD_LIBVLC = "libvlc";
    static final String MOD_TRANSLATE = "translate";

    static String MAVEN_FFMPEG_AAR =
        "https://repo1.maven.org/maven2/io/github/junkfood02/youtubedl-android/ffmpeg/0.18.1/ffmpeg-0.18.1.aar";
    static String MAVEN_LIBVLC_AAR =
        "https://repo1.maven.org/maven2/org/videolan/android/libvlc-all/3.6.2/libvlc-all-3.6.2.aar";

    static final String[] LIBVLC_SO_NAMES = {"libc++_shared.so", "libvlc.so", "libvlcjni.so"};

    private static final String PREF_PREFIX = "nexus_mod_";
    private static volatile boolean sLibVlcLoaded;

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
        public final long partialBytes;
        public final int downloadedPercent;

        ModuleInfo(String id, String title, String subtitle, String version,
                   long estimatedBytes, boolean installed, long diskBytes, String abi) {
            this(id, title, subtitle, version, estimatedBytes, installed, diskBytes, abi,
                0L, installed ? 100 : 0);
        }

        ModuleInfo(String id, String title, String subtitle, String version,
                   long estimatedBytes, boolean installed, long diskBytes, String abi,
                   long partialBytes, int downloadedPercent) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.version = version;
            this.estimatedBytes = estimatedBytes;
            this.installed = installed;
            this.diskBytes = diskBytes;
            this.abi = abi;
            this.partialBytes = Math.max(0L, partialBytes);
            this.downloadedPercent = Math.max(0, Math.min(100, downloadedPercent));
        }

        public boolean hasAnyData() {
            return installed || diskBytes > 0L || partialBytes > 0L;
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

    static File libvlcDir(Context ctx) {
        return new File(new File(modulesRoot(ctx), "packages"), "libvlc");
    }

    static File translateDir(Context ctx) {
        File dir = new File(new File(modulesRoot(ctx), "packages"), "translate");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    static File translationPackFile(Context ctx, String langCode) {
        if (ctx == null || langCode == null || langCode.trim().isEmpty()) return null;
        String safe = langCode.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "");
        if (safe.isEmpty()) return null;
        return new File(translateDir(ctx), safe + ".json");
    }

    static boolean hasTranslationPack(Context ctx, String langCode) {
        File f = translationPackFile(ctx, langCode);
        return f != null && f.isFile() && f.length() > 32L;
    }

    static java.util.Set<String> listInstalledTranslationPacks(Context ctx) {
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        if (ctx == null) return out;
        File dir = new File(new File(modulesRoot(ctx), "packages"), "translate");
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (f != null && f.isFile() && f.getName().endsWith(".json") && f.length() > 32L) {
                String name = f.getName();
                out.add(name.substring(0, name.length() - 5));
            }
        }
        return out;
    }

    static boolean deleteTranslationPack(Context ctx, String langCode) {
        File f = translationPackFile(ctx, langCode);
        return f != null && (!f.exists() || f.delete());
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
        if (MOD_LIBVLC.equals(id)) {
            File dir = libvlcDir(ctx);
            File marker = new File(dir, ".ready");
            if (!marker.isFile()) return false;
            for (String so : LIBVLC_SO_NAMES) {
                File f = new File(dir, so);
                if (!f.isFile() || f.length() == 0L) return false;
            }
            return true;
        }
        if (MOD_TRANSLATE.equals(id)) {
            return !listInstalledTranslationPacks(ctx).isEmpty();
        }
        return false;
    }

    /** Safely loads downloaded libVLC .so libraries and marks LibVLC.sLoaded=true to prevent System.exit(1). */
    static synchronized boolean loadLibVlcIfInstalled(Context ctx) {
        if (sLibVlcLoaded) return true;
        if (ctx == null || !isInstalled(ctx, MOD_LIBVLC)) return false;
        File dir = libvlcDir(ctx);
        try {
            for (String so : LIBVLC_SO_NAMES) {
                File f = new File(dir, so);
                if (!f.isFile() || f.length() == 0L) return false;
                try { f.setReadOnly(); } catch (Throwable ignored) { }
            }
            File cpp = new File(dir, "libc++_shared.so");
            File vlc = new File(dir, "libvlc.so");
            File jni = new File(dir, "libvlcjni.so");
            try {
                System.load(cpp.getAbsolutePath());
            } catch (UnsatisfiedLinkError already) {
                Log.i(TAG, "libc++_shared notice: " + already.getMessage());
            }
            System.load(vlc.getAbsolutePath());
            System.load(jni.getAbsolutePath());
            try {
                java.lang.reflect.Field f = Class.forName("org.videolan.libvlc.LibVLC").getDeclaredField("sLoaded");
                f.setAccessible(true);
                f.setBoolean(null, true);
            } catch (Throwable reflectErr) {
                Log.w(TAG, "Could not flip LibVLC.sLoaded", reflectErr);
            }
            sLibVlcLoaded = true;
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "loadLibVlcIfInstalled failed", t);
            return false;
        }
    }

    private static File packageDirNoCreate(Context ctx, String id) {
        return new File(new File(modulesRoot(ctx), "packages"), id);
    }

    static long diskUsageBytes(Context ctx, String id) {
        if (ctx == null || id == null) return 0L;
        return dirSize(packageDirNoCreate(ctx, id));
    }

    static long partialBytes(Context ctx, String id) {
        if (ctx == null || id == null || isInstalled(ctx, id)) return 0L;
        long total = 0L;
        try {
            File pkgDir = packageDirNoCreate(ctx, id);
            if (pkgDir.exists()) total += dirSize(pkgDir);
            File parent = pkgDir.getParentFile();
            if (parent != null) {
                File tmpDir = new File(parent, pkgDir.getName() + "_tmp");
                if (tmpDir.exists()) total += dirSize(tmpDir);
            }
            File cacheDir = ctx.getCacheDir();
            if (cacheDir != null && cacheDir.isDirectory()) {
                File[] files = cacheDir.listFiles();
                if (files != null) {
                    String modPrefix = "mod_" + id + "_";
                    String innerPrefix = "inner_" + id + "_";
                    for (File f : files) {
                        if (f == null) continue;
                        String name = f.getName();
                        if (name.startsWith(modPrefix) || name.startsWith(innerPrefix)) {
                            total += dirSize(f);
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "partialBytes error for " + id, t);
        }
        return total;
    }

    static long totalInstalledBytes(Context ctx) {
        return diskUsageBytes(ctx, MOD_FFMPEG) + diskUsageBytes(ctx, MOD_LIBVLC) + diskUsageBytes(ctx, MOD_TRANSLATE);
    }

    static long totalUsedOrPartialBytes(Context ctx) {
        return totalInstalledBytes(ctx)
            + partialBytes(ctx, MOD_LIBVLC)
            + partialBytes(ctx, MOD_FFMPEG)
            + partialBytes(ctx, MOD_TRANSLATE);
    }

    private static int estimatePartialPercent(boolean installed, long partial, long estimated) {
        if (installed) return 100;
        if (partial <= 0L) return 0;
        long denom = Math.max(1L, estimated);
        return (int) Math.max(1L, Math.min(99L, (partial * 100L) / denom));
    }

    static List<ModuleInfo> catalog(Context ctx) {
        String abi = primaryAbi();
        List<ModuleInfo> list = new ArrayList<>();

        long vlcEst = 20_000_000L;
        boolean vlcOk = isInstalled(ctx, MOD_LIBVLC);
        long vlcDisk = vlcOk ? diskUsageBytes(ctx, MOD_LIBVLC) : 0L;
        long vlcPart = vlcOk ? 0L : partialBytes(ctx, MOD_LIBVLC);
        list.add(new ModuleInfo(
            MOD_LIBVLC,
            "VLC (Integrado)",
            "Códecs raros: AVI, DivX, WMV, RMVB, VOB, DTS, AC3, Hi10P",
            "3.6.2 · " + abi,
            vlcEst,
            vlcOk,
            vlcDisk,
            abi,
            vlcPart,
            estimatePartialPercent(vlcOk, vlcPart, vlcEst)
        ));

        long ffEst = 33_500_000L;
        boolean ffOk = isInstalled(ctx, MOD_FFMPEG);
        long ffDisk = ffOk ? diskUsageBytes(ctx, MOD_FFMPEG) : 0L;
        long ffPart = ffOk ? 0L : partialBytes(ctx, MOD_FFMPEG);
        list.add(new ModuleInfo(
            MOD_FFMPEG,
            "FFmpeg + FFprobe",
            "Fusión DASH HD, audio MP3/M4A y metadatos",
            "7.1 · " + abi,
            ffEst,
            ffOk,
            ffDisk,
            abi,
            ffPart,
            estimatePartialPercent(ffOk, ffPart, ffEst)
        ));

        long trEst = 320_000L;
        boolean trOk = isInstalled(ctx, MOD_TRANSLATE);
        long trDisk = trOk ? diskUsageBytes(ctx, MOD_TRANSLATE) : 0L;
        long trPart = trOk ? 0L : partialBytes(ctx, MOD_TRANSLATE);
        java.util.Set<String> packs = listInstalledTranslationPacks(ctx);
        String packSub = trOk
            ? ("Diccionarios offline guardados: " + String.join(", ", packs).toUpperCase(Locale.ROOT)
                + " · Traducción automática de sinopsis")
            : "Descarga el paquete de tu idioma para traducir sinopsis y géneros sin APK extra";
        String langName = "Español";
        String langBcp47 = "es";
        try {
            AppLanguages.LangInfo curLang = App.currentLanguageInfo();
            if (curLang != null) {
                if (curLang.nameEs != null && !curLang.nameEs.trim().isEmpty()) langName = curLang.nameEs;
                if (curLang.bcp47 != null && !curLang.bcp47.trim().isEmpty()) langBcp47 = curLang.bcp47;
            }
        } catch (Throwable ignored) { }
        list.add(new ModuleInfo(
            MOD_TRANSLATE,
            "Paquete de Traducción",
            packSub,
            langName + " · Sin APK",
            trEst,
            trOk,
            trDisk,
            langBcp47,
            trPart,
            estimatePartialPercent(trOk, trPart, trEst)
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
            if (MOD_LIBVLC.equals(id)) {
                File pkgDir = libvlcDir(appCtx);
                res = installAarMultiSoModule(appCtx, id, MAVEN_LIBVLC_AAR, abi, LIBVLC_SO_NAMES, pkgDir, cb);
                if (res.success) markInstalled(id, "3.6.2-" + abi);
                return res;
            }
            if (MOD_TRANSLATE.equals(id)) {
                AppLanguages.LangInfo cur = App.currentLanguageInfo();
                return installTranslationPack(appCtx, cur.translateCode, cb);
            }

            res.message = "Módulo desconocido: " + id;
        } catch (Throwable t) {
            Log.w(TAG, "Error installing module " + id, t);
            res.success = false;
            res.message = "Error instalando " + id + ": " + t.getMessage();
        }
        return res;
    }

    /** Core UI, genre & synopsis terms downloaded into an offline per-language JSON pack (no external APK). */
    private static final String[] TRANSLATION_SEED_TERMS = {
        "Action", "Adventure", "Animation", "Comedy", "Crime", "Documentary", "Drama",
        "Family", "Fantasy", "History", "Horror", "Music", "Mystery", "Romance",
        "Science Fiction", "Sci-Fi", "Thriller", "War", "Western", "Sports", "Slice of Life",
        "Supernatural", "Psychological", "Mecha", "Historical", "School", "Shounen", "Seinen",
        "Shoujo", "Martial Arts", "Isekai", "Fantasy", "Movie", "Series", "Episode", "Season",
        "Continue Watching", "Trending", "Popular", "Recommended", "Favorites", "My List",
        "Downloads", "Settings", "Search", "Watch Now", "Trailer", "Synopsis", "Cast",
        "Director", "Country", "Awards", "Subtitles", "Audio", "Quality", "Loading",
        "Error", "Retry", "Play", "Pause", "Next Episode", "Language", "Modules",
        "Dark Mode", "Completed", "Ongoing", "Released", "Rating", "Genres", "Year"
    };

    static InstallResult installTranslationPack(Context ctx, String targetCodeRaw, ProgressCallback cb) {
        InstallResult res = new InstallResult();
        res.moduleId = MOD_TRANSLATE;
        AppLanguages.LangInfo info = AppLanguages.findByTag(targetCodeRaw);
        String tgt = info != null ? info.translateCode : (targetCodeRaw == null || targetCodeRaw.trim().isEmpty() ? App.currentLanguageCode() : targetCodeRaw.trim());
        String displayName = info != null ? info.nameEs : tgt.toUpperCase(Locale.ROOT);
        File outFile = translationPackFile(ctx, tgt);
        if (outFile == null) {
            res.message = "Código de idioma inválido";
            return res;
        }
        try {
            report(cb, 5, "Descargando paquete de traducción (" + displayName + ")…");
            org.json.JSONObject entries = new org.json.JSONObject();
            int total = TRANSLATION_SEED_TERMS.length;
            int done = 0;
            int okCount = 0;
            for (String term : TRANSLATION_SEED_TERMS) {
                String tr = "en".equalsIgnoreCase(tgt)
                    ? term
                    : TextTranslator.translate(term, "en", tgt);
                if (tr != null && !tr.trim().isEmpty()) {
                    entries.put(term, tr.trim());
                    okCount++;
                }
                done++;
                int pct = 5 + ((done * 90) / total);
                report(cb, pct, "Traduciendo diccionario " + displayName + " (" + done + "/" + total + ")…");
            }
            if (okCount == 0) {
                res.message = "No se pudo descargar el diccionario de " + displayName + ". Revisa tu conexión.";
                return res;
            }
            org.json.JSONObject root = new org.json.JSONObject();
            root.put("lang", tgt);
            root.put("name", displayName);
            root.put("updatedAt", System.currentTimeMillis());
            root.put("count", okCount);
            root.put("entries", entries);
            if (outFile.getParentFile() != null && !outFile.getParentFile().exists()) {
                outFile.getParentFile().mkdirs();
            }
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
            }
            TextTranslator.loadPackJsonIntoMem(tgt, outFile);
            TextTranslator.invalidateCacheForLangChange();
            markInstalled(MOD_TRANSLATE, tgt);
            res.success = true;
            res.bytesWritten = outFile.length();
            res.message = "Paquete " + displayName + " listo (" + okCount + " términos offline)";
            report(cb, 100, res.message);
            return res;
        } catch (Throwable t) {
            Log.w(TAG, "Translation pack install failed for " + tgt, t);
            res.message = "Error descargando paquete " + displayName + ": " + t.getMessage();
            return res;
        }
    }

    /** Convenience helper: installs modular in-app codecs (VLC + FFmpeg + active Translation Pack). */
    static InstallResult installStack(Context ctx, boolean includeFfmpeg, ProgressCallback cb) {
        if (!includeFfmpeg) {
            return okResult("stack", "Base ligera activa", 0L);
        }
        InstallResult vlc = isInstalled(ctx, MOD_LIBVLC)
            ? okResult(MOD_LIBVLC, "VLC ya instalado", diskUsageBytes(ctx, MOD_LIBVLC))
            : installModule(ctx, MOD_LIBVLC, cb);
        if (!vlc.success) return vlc;
        InstallResult ff = isInstalled(ctx, MOD_FFMPEG)
            ? okResult(MOD_FFMPEG, "FFmpeg ya instalado", diskUsageBytes(ctx, MOD_FFMPEG))
            : installModule(ctx, MOD_FFMPEG, cb);
        if (!ff.success) return ff;
        if (!isInstalled(ctx, MOD_TRANSLATE)) {
            installModule(ctx, MOD_TRANSLATE, cb);
        }

        InstallResult done = new InstallResult();
        done.success = true;
        done.moduleId = "stack";
        done.bytesWritten = totalInstalledBytes(ctx);
        done.message = "Módulos listos (" + formatBytes(done.bytesWritten) + ")";
        report(cb, 100, done.message);
        return done;
    }

    static synchronized boolean uninstallModule(Context ctx, String id) {
        if (ctx == null || id == null) return false;
        boolean removed = false;
        File pkgDir = packageDirNoCreate(ctx, id);
        if (pkgDir.exists()) {
            removed = deleteRecursive(pkgDir) || removed;
        }
        File parent = pkgDir.getParentFile();
        if (parent != null) {
            File tmpDir = new File(parent, pkgDir.getName() + "_tmp");
            if (tmpDir.exists()) {
                removed = deleteRecursive(tmpDir) || removed;
            }
        }
        try {
            File cacheDir = ctx.getCacheDir();
            if (cacheDir != null && cacheDir.isDirectory()) {
                File[] files = cacheDir.listFiles();
                if (files != null) {
                    String modPrefix = "mod_" + id + "_";
                    String innerPrefix = "inner_" + id + "_";
                    for (File f : files) {
                        if (f == null) continue;
                        String name = f.getName();
                        if (name.startsWith(modPrefix) || name.startsWith(innerPrefix)) {
                            removed = deleteRecursive(f) || removed;
                        }
                    }
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Error deleting cached partial files for " + id, t);
        }
        if (MOD_LIBVLC.equals(id)) {
            sLibVlcLoaded = false;
        } else if (MOD_TRANSLATE.equals(id)) {
            TextTranslator.invalidateCacheForLangChange();
        }
        if (App.prefs != null) {
            App.prefs.edit().remove(PREF_PREFIX + id).apply();
        }
        return removed;
    }

    static synchronized void uninstallAll(Context ctx) {
        uninstallModule(ctx, MOD_LIBVLC);
        uninstallModule(ctx, MOD_FFMPEG);
        uninstallModule(ctx, MOD_TRANSLATE);
    }

    private static InstallResult installAarMultiSoModule(
        Context ctx, String moduleId, String aarUrl, String abi, String[] soNames, File targetDir,
        ProgressCallback cb
    ) throws Exception {
        InstallResult res = new InstallResult();
        res.moduleId = moduleId;
        File cacheTmp = new File(ctx.getCacheDir(), "mod_" + moduleId + "_" + abi + ".aar.part");
        boolean success = false;
        try {
            String dlLabel = MOD_LIBVLC.equals(moduleId) ? "VLC" : moduleId;
            report(cb, 4, "Descargando " + dlLabel + " (" + abi + ")…");
            if (!downloadFileWithWarp(aarUrl, cacheTmp, cb, 4, 78, "Descargando " + dlLabel)) {
                res.message = "Falló la descarga de " + dlLabel + ". Se conserva el progreso para reanudar.";
                return res;
            }
            report(cb, 82, "Extrayendo librerías (" + abi + ")…");
            File stageDir = new File(targetDir.getParentFile(), targetDir.getName() + "_tmp");
            if (stageDir.exists()) deleteRecursive(stageDir);
            stageDir.mkdirs();

            String prefix = "jni/" + abi + "/";
            int extracted = 0;
            try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(new FileInputStream(cacheTmp)))) {
                ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    String name = ze.getName();
                    if (name.startsWith(prefix)) {
                        String fileName = name.substring(prefix.length());
                        for (String wanted : soNames) {
                            if (wanted.equals(fileName)) {
                                File dest = new File(stageDir, wanted);
                                streamToFile(zis, dest);
                                try { dest.setReadable(true, false); } catch (Throwable ignored) { }
                                try { dest.setReadOnly(); } catch (Throwable ignored) { }
                                extracted++;
                            }
                        }
                    }
                    zis.closeEntry();
                }
            }
            if (extracted < soNames.length) {
                deleteRecursive(stageDir);
                res.message = "Faltan librerías " + abi + " en el paquete (" + extracted + "/" + soNames.length + ").";
                return res;
            }
            File marker = new File(stageDir, ".ready");
            try (FileOutputStream fos = new FileOutputStream(marker)) {
                fos.write(abi.getBytes(StandardCharsets.UTF_8));
            }
            if (targetDir.exists()) deleteRecursive(targetDir);
            if (!stageDir.renameTo(targetDir)) {
                targetDir.mkdirs();
                for (String wanted : soNames) {
                    File src = new File(stageDir, wanted);
                    File dst = new File(targetDir, wanted);
                    copyFile(src, dst);
                    try { dst.setReadOnly(); } catch (Throwable ignored) { }
                }
                copyFile(marker, new File(targetDir, ".ready"));
                deleteRecursive(stageDir);
            }
            sLibVlcLoaded = false;
            success = true;
            res.success = true;
            res.bytesWritten = dirSize(targetDir);
            String dispLabel = MOD_LIBVLC.equals(moduleId) ? "VLC" : moduleId;
            res.message = dispLabel + " listo (" + formatBytes(res.bytesWritten) + ")";
            report(cb, 100, res.message);
            return res;
        } finally {
            if (success && cacheTmp.exists()) cacheTmp.delete();
        }
    }

    private static InstallResult installAarNativeZipModule(
        Context ctx, String moduleId, String aarUrl, String entryPath, File targetDir,
        ProgressCallback cb
    ) throws Exception {
        InstallResult res = new InstallResult();
        res.moduleId = moduleId;
        File cacheTmp = new File(ctx.getCacheDir(), "mod_" + moduleId + "_" + primaryAbi() + ".aar.part");
        File innerZip = new File(ctx.getCacheDir(), "inner_" + moduleId + "_" + System.currentTimeMillis() + ".zip");
        boolean success = false;
        try {
            report(cb, 4, "Descargando " + moduleId + " (" + primaryAbi() + ")…");
            if (!downloadFileWithWarp(aarUrl, cacheTmp, cb, 4, 72, "Descargando " + moduleId)) {
                res.message = "Falló la descarga de " + moduleId + ". Se conserva el progreso para reanudar.";
                return res;
            }
            report(cb, 75, "Extrayendo librería (" + primaryAbi() + ")…");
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
            report(cb, 86, "Instalando módulo…");
            if (targetDir.exists()) deleteRecursive(targetDir);
            targetDir.mkdirs();
            unzipWithSymlinks(innerZip, targetDir);
            File marker = new File(targetDir, ".ready");
            try (FileOutputStream fos = new FileOutputStream(marker)) {
                fos.write(primaryAbi().getBytes(StandardCharsets.UTF_8));
            }
            success = true;
            res.success = true;
            res.bytesWritten = dirSize(targetDir);
            res.message = moduleId.toUpperCase(Locale.ROOT) + " listo (" + formatBytes(res.bytesWritten) + ")";
            report(cb, 100, res.message);
            return res;
        } finally {
            if (success && cacheTmp.exists()) cacheTmp.delete();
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
        long existing = dest.isFile() ? dest.length() : 0L;
        for (int hops = 0; hops < 6; hops++) {
            HttpURLConnection conn = null;
            try {
                int cMs = NetSpeedGuard.isUltraSlow() ? 18000 : 12000;
                int rMs = NetSpeedGuard.isUltraSlow() ? 40000 : 25000;
                conn = Warp.connect(current, proxy, cMs, rMs);
                conn.setRequestProperty("Accept-Encoding", "identity");
                conn.setRequestProperty("User-Agent", "NEXUS-OS/1.0 Android");
                if (existing > 0L) {
                    conn.setRequestProperty("Range", "bytes=" + existing + "-");
                }
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc == null || loc.trim().isEmpty()) return false;
                    current = new URL(new URL(current), loc).toString();
                    continue;
                }
                if (code == 416 && existing > 0L) {
                    return true;
                }
                if (code < 200 || code >= 300) {
                    return false;
                }
                boolean append = existing > 0L && code == 206;
                long startOffset = append ? existing : 0L;
                long contentLen = conn.getContentLengthLong();
                long total = contentLen > 0L ? startOffset + contentLen : -1L;
                if (code == 206) {
                    String cr = conn.getHeaderField("Content-Range");
                    int slash = cr == null ? -1 : cr.lastIndexOf('/');
                    if (slash > 0) {
                        try { total = Long.parseLong(cr.substring(slash + 1).trim()); } catch (NumberFormatException ignored) { }
                    }
                }
                if (dest.getParentFile() != null && !dest.getParentFile().exists()) {
                    dest.getParentFile().mkdirs();
                }
                try (InputStream in = new BufferedInputStream(conn.getInputStream());
                     FileOutputStream out = new FileOutputStream(dest, append)) {
                    byte[] buf = new byte[128 * 1024];
                    long read = startOffset;
                    int n;
                    int lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        read += n;
                        if (total > 0L) {
                            int p = pctStart + (int) (((pctEnd - pctStart) * read) / total);
                            if (p != lastPct) {
                                lastPct = p;
                                report(cb, p, label + " (" + formatBytes(read) + " / " + formatBytes(total) + ")");
                            }
                        }
                    }
                }
                return dest.isFile() && dest.length() > 0L;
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
        int count = 0;
        if (isInstalled(ctx, MOD_LIBVLC)) count++;
        if (isInstalled(ctx, MOD_FFMPEG)) count++;
        if (isInstalled(ctx, MOD_TRANSLATE)) count++;
        if (count == 0) return "0/3 módulos";
        return count + "/3 módulos · " + formatBytes(totalInstalledBytes(ctx));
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
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) fos.write(buf, 0, n);
        }
    }

    private static void copyFile(File src, File dst) throws Exception {
        try (FileInputStream in = new FileInputStream(src);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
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
