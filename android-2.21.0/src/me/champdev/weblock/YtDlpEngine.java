package me.champdev.weblock;

import android.content.Context;
import android.os.Build;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Modular On-Demand yt-dlp + FFmpeg Engine (#1).
 *
 * Uses OnDemandModules (Python 3.12 + yt-dlp zipapp + FFmpeg codec libs downloaded on demand
 * ONLY for the device's primary ABI) executed cleanly via signed native launchers in
 * nativeLibraryDir (`libpython.so`, `libffmpeg.so`, `libqjs.so`), cutting APK size by ~45-190 MB.
 */
final class YtDlpEngine {

    private static final String TAG = "YtDlpEngine";
    static final long AUTO_UPDATE_INTERVAL_MS = 24L * 60L * 60L * 1000L;
    private static final String PREF_AUTO_UPDATE = "ytdlp_auto_update";
    private static final String PREF_LAST_CHECK = "ytdlp_last_check_ms";
    private static final String PREF_LAST_STATUS = "ytdlp_last_status";
    private static final String PREF_VERSION = "ytdlp_version";

    static final class FormatItem {
        String formatId = "";
        String url = "";
        String ext = "mp4";
        String label = "";
        int height;
        long filesize;
        boolean hasVideo;
        boolean hasAudio;
        boolean isHls;
    }

    static final class ResolvedMedia {
        String sourceUrl = "";
        String title = "";
        String uploader = "";
        String thumbnail = "";
        long durationSec;
        String directPlayUrl = "";
        String directAudioUrl = "";
        String directExt = "mp4";
        String extractor = "yt-dlp";
        String error = "";
        final List<FormatItem> formats = new ArrayList<>();
    }

    static final class UpdateResult {
        boolean attempted;
        boolean success;
        boolean updated;
        String version = "";
        String statusText = "";
        String error = "";
    }

    interface ProgressListener {
        void onProgress(float progress, long etaInSeconds, String line);
    }

    private static volatile boolean initialized;
    private static volatile boolean ffmpegInitialized;
    private static volatile boolean updatingNow;
    private static volatile String lastInitError = "";

    private YtDlpEngine() { }

    static boolean isInitialized() {
        return initialized;
    }

    static boolean isFfmpegReady() {
        return ffmpegInitialized;
    }

    static boolean isUpdating() {
        return updatingNow;
    }

    static String lastInitError() {
        return lastInitError;
    }

    static synchronized void resetInitState() {
        initialized = false;
        ffmpegInitialized = false;
        lastInitError = "";
    }

    static boolean isAutoUpdateEnabled() {
        return App.prefs == null || App.prefs.getBoolean(PREF_AUTO_UPDATE, true);
    }

    static void setAutoUpdateEnabled(boolean enabled) {
        if (App.prefs != null) {
            App.prefs.edit().putBoolean(PREF_AUTO_UPDATE, enabled).apply();
        }
    }

    static long lastCheckMs() {
        return App.prefs == null ? 0L : App.prefs.getLong(PREF_LAST_CHECK, 0L);
    }

    static String cachedVersion() {
        String v = App.prefs == null ? "" : App.prefs.getString(PREF_VERSION, "");
        if (!v.isEmpty()) return v;
        return initialized ? "Modular" : "Bajo demanda";
    }

    static String lastStatusText() {
        String s = App.prefs == null ? "" : App.prefs.getString(PREF_LAST_STATUS, "");
        if (!s.isEmpty()) return s;
        if (!initialized) return "Módulo opcional (ahorra ~50 MB)";
        return isAutoUpdateEnabled() ? "Auto-actualización activa (cada 24h)" : "Auto-actualización pausada";
    }

    static boolean shouldAutoUpdate(long lastCheck, long nowMs, boolean autoEnabled) {
        if (!autoEnabled) return false;
        if (lastCheck <= 0L) return true;
        return (nowMs - lastCheck) >= AUTO_UPDATE_INTERVAL_MS;
    }

    static synchronized boolean init(Context ctx) {
        if (ctx == null) return false;
        Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        boolean pyReady = OnDemandModules.isInstalled(appCtx, OnDemandModules.MOD_PYTHON);
        boolean ytReady = OnDemandModules.isInstalled(appCtx, OnDemandModules.MOD_YTDLP);
        boolean ffReady = OnDemandModules.isInstalled(appCtx, OnDemandModules.MOD_FFMPEG);
        ffmpegInitialized = ffReady && OnDemandModules.ffmpegLauncher(appCtx).exists();

        if (!pyReady || !ytReady) {
            initialized = false;
            lastInitError = "Módulo bajo demanda pendiente (Python/yt-dlp no descargados)";
            return false;
        }
        File pyBin = OnDemandModules.pythonLauncher(appCtx);
        if (!pyBin.exists()) {
            initialized = false;
            lastInitError = "Lanzador nativo libpython.so no encontrado en APK";
            return false;
        }
        initialized = true;
        lastInitError = "";
        if (App.prefs != null && App.prefs.getString(PREF_VERSION, "").isEmpty()) {
            refreshStoredVersion(appCtx);
        }
        return true;
    }

    private static void refreshStoredVersion(Context appCtx) {
        try {
            List<String> args = Collections.singletonList("--version");
            ProcessOutput po = runYtDlp(appCtx, args, null, 8000L);
            if (po.exitCode == 0 && !po.stdout.trim().isEmpty() && App.prefs != null) {
                String v = po.stdout.trim().split("\\s+")[0];
                App.prefs.edit().putString(PREF_VERSION, v).apply();
            }
        } catch (Throwable ignored) { }
    }

    /** Background initialization + silent 24h automatic self-update (only when modules are already installed). */
    static void initAsync(Context ctx) {
        if (ctx == null) return;
        final Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        App.io.execute(() -> {
            if (init(appCtx)) {
                autoUpdateIfDue(appCtx, false);
            }
        });
    }

    /** Automatically updates the on-demand yt-dlp zipapp cleanly without throwing. */
    static synchronized UpdateResult autoUpdateIfDue(Context ctx, boolean force) {
        UpdateResult out = new UpdateResult();
        long now = System.currentTimeMillis();
        if (!force && !shouldAutoUpdate(lastCheckMs(), now, isAutoUpdateEnabled())) {
            out.attempted = false;
            out.success = true;
            out.version = cachedVersion();
            out.statusText = lastStatusText();
            return out;
        }
        if (ctx == null) {
            out.error = "Contexto nulo";
            out.statusText = out.error;
            return out;
        }
        Context appCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        if (!OnDemandModules.isInstalled(appCtx, OnDemandModules.MOD_YTDLP)) {
            out.attempted = false;
            out.success = false;
            out.error = "yt-dlp no instalado aún (módulo bajo demanda)";
            out.statusText = out.error;
            return out;
        }

        out.attempted = true;
        updatingNow = true;
        try {
            long prevSize = OnDemandModules.diskUsageBytes(appCtx, OnDemandModules.MOD_YTDLP);
            OnDemandModules.InstallResult res = OnDemandModules.installModule(appCtx, OnDemandModules.MOD_YTDLP, null);
            init(appCtx);
            refreshStoredVersion(appCtx);
            out.version = cachedVersion();
            out.success = res.success;
            out.updated = res.success && res.bytesWritten != prevSize;
            String stamp = new SimpleDateFormat("dd/MM HH:mm", Locale.ROOT).format(new Date(now));
            if (res.success) {
                out.statusText = out.updated
                    ? "Actualizado a " + out.version + " (" + stamp + ")"
                    : "Al día · " + out.version + " (" + stamp + ")";
                if (App.prefs != null) {
                    App.prefs.edit()
                        .putLong(PREF_LAST_CHECK, now)
                        .putString(PREF_LAST_STATUS, out.statusText)
                        .apply();
                }
            } else {
                out.error = res.message;
                out.statusText = "Reintento pendiente (" + trimErr(res.message) + ")";
            }
        } catch (Throwable t) {
            out.success = false;
            out.error = String.valueOf(t.getMessage());
            out.version = cachedVersion();
            out.statusText = "Reintento pendiente (" + trimErr(out.error) + ")";
            if (App.prefs != null) {
                App.prefs.edit().putString(PREF_LAST_STATUS, out.statusText).apply();
            }
            Log.w(TAG, "yt-dlp auto-update deferred cleanly", t);
        } finally {
            updatingNow = false;
        }
        return out;
    }

    static boolean isSupportedUrl(String rawUrl) {
        if (rawUrl == null) return false;
        String u = rawUrl.trim().toLowerCase(Locale.ROOT);
        return u.startsWith("http://") || u.startsWith("https://");
    }

    /** Builds deterministic CLI option pairs (exposed for both runtime requests and unit tests). */
    static Map<String, String> buildRequestOptionsMap(boolean audioOnly, boolean useWarpProxy, int warpPort, boolean slowNet) {
        Map<String, String> opts = new LinkedHashMap<>();
        opts.put("--no-playlist", "");
        opts.put("--no-warnings", "");
        opts.put("--no-check-certificates", "");
        opts.put("--socket-timeout", slowNet ? "25" : "12");
        if (audioOnly) {
            opts.put("-f", "bestaudio[ext=m4a]/bestaudio[ext=mp3]/bestaudio/best");
        } else if (slowNet) {
            opts.put("-f", "best[height<=480][ext=mp4]/best[height<=480]/best");
        } else {
            opts.put("-f", "best[height<=1080][ext=mp4]/bestvideo[height<=1080][ext=mp4]+bestaudio[ext=m4a]/best");
        }
        if (useWarpProxy && warpPort > 0) {
            opts.put("--proxy", "http://127.0.0.1:" + warpPort);
        }
        return Collections.unmodifiableMap(opts);
    }

    static List<String> buildCliArgs(String url, boolean audioOnly, boolean useWarpProxy, boolean slowNet) {
        List<String> args = new ArrayList<>();
        int port = (useWarpProxy && Warp.state == Warp.State.ON) ? Warp.port : 0;
        Map<String, String> map = buildRequestOptionsMap(audioOnly, useWarpProxy && port > 0, port, slowNet);
        for (Map.Entry<String, String> e : map.entrySet()) {
            args.add(e.getKey());
            if (!e.getValue().isEmpty()) {
                args.add(e.getValue());
            }
        }
        args.add("--user-agent");
        args.add("Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36");
        args.add("--dump-single-json");
        args.add(url);
        return args;
    }

    /** Resolves playable video/audio formats from +1000 sites using on-demand modular yt-dlp. */
    static ResolvedMedia resolve(Context ctx, String url, boolean audioOnly) {
        ResolvedMedia out = new ResolvedMedia();
        out.sourceUrl = url == null ? "" : url.trim();
        if (!isSupportedUrl(out.sourceUrl)) {
            out.error = "URL inválida para yt-dlp";
            return out;
        }
        if (!init(ctx)) {
            out.error = lastInitError.isEmpty() ? "Módulo yt-dlp bajo demanda no instalado" : lastInitError;
            return out;
        }
        boolean slow = NetSpeedGuard.isUltraSlow();
        boolean useWarp = Warp.state == Warp.State.ON && Warp.port > 0;
        try {
            ProcessOutput po = runYtDlp(ctx, buildCliArgs(out.sourceUrl, audioOnly, useWarp, slow), null, slow ? 45000L : 25000L);
            ResolvedMedia parsed = parseVideoInfoJson(po.stdout, out.sourceUrl, audioOnly);
            if ((parsed.directPlayUrl.isEmpty() && parsed.formats.isEmpty()) && useWarp) {
                ProcessOutput direct = runYtDlp(ctx, buildCliArgs(out.sourceUrl, audioOnly, false, slow), null, slow ? 45000L : 25000L);
                parsed = parseVideoInfoJson(direct.stdout, out.sourceUrl, audioOnly);
                if (parsed.error.isEmpty() && direct.exitCode != 0 && !direct.stderr.isEmpty()) {
                    parsed.error = trimErr(direct.stderr);
                }
            } else if (parsed.error.isEmpty() && parsed.formats.isEmpty() && po.exitCode != 0 && !po.stderr.isEmpty()) {
                parsed.error = trimErr(po.stderr);
            }
            return parsed;
        } catch (Throwable t) {
            out.error = trimErr(t.getMessage());
            return out;
        }
    }

    /** Pure JSON parser for yt-dlp `--dump-single-json` output (used cleanly across unit tests too). */
    static ResolvedMedia parseVideoInfoJson(String rawJson, String sourceUrl, boolean audioOnly) {
        ResolvedMedia out = new ResolvedMedia();
        out.sourceUrl = sourceUrl == null ? "" : sourceUrl;
        if (rawJson == null || !rawJson.trim().startsWith("{")) {
            out.error = "JSON vacío de yt-dlp";
            return out;
        }
        try {
            JSONObject j = new JSONObject(rawJson);
            out.title = j.optString("title", "");
            out.uploader = j.optString("uploader", j.optString("channel", ""));
            out.thumbnail = Warp.normalizeUrl(j.optString("thumbnail", ""));
            out.durationSec = j.optLong("duration", 0L);
            String extKey = j.optString("extractor_key", j.optString("extractor", "yt-dlp"));
            out.extractor = "yt-dlp (" + extKey + ")";

            JSONArray arr = j.optJSONArray("formats");
            String bestAudio = "";
            String bestAudioExt = "m4a";
            String bestMuxed = "";
            int bestMuxedH = -1;
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject f = arr.optJSONObject(i);
                    if (f == null) continue;
                    String u = f.optString("url", "").trim();
                    if (u.isEmpty()) continue;
                    String ext = f.optString("ext", "mp4").toLowerCase(Locale.ROOT);
                    String vc = f.optString("vcodec", "none").toLowerCase(Locale.ROOT);
                    String ac = f.optString("acodec", "none").toLowerCase(Locale.ROOT);
                    boolean hasV = !vc.isEmpty() && !"none".equals(vc);
                    boolean hasA = !ac.isEmpty() && !"none".equals(ac);
                    int h = f.optInt("height", 0);
                    FormatItem item = new FormatItem();
                    item.formatId = f.optString("format_id", "");
                    item.url = u;
                    item.ext = ext;
                    item.height = h;
                    item.filesize = f.optLong("filesize", 0L);
                    item.hasVideo = hasV;
                    item.hasAudio = hasA;
                    item.isHls = u.contains(".m3u8");
                    item.label = (!hasV && hasA ? "Audio " : (h > 0 ? h + "p " : "")) + ext.toUpperCase(Locale.ROOT);
                    out.formats.add(item);

                    if (!hasV && hasA && (bestAudio.isEmpty() || "m4a".equals(ext) || "mp3".equals(ext))) {
                        bestAudio = u;
                        bestAudioExt = ext;
                    } else if (hasV && hasA && h > bestMuxedH && h <= 1080) {
                        bestMuxedH = h;
                        bestMuxed = u;
                    }
                }
            }
            String topUrl = j.optString("url", "").trim();
            out.directAudioUrl = bestAudio;
            if (audioOnly) {
                out.directPlayUrl = !bestAudio.isEmpty() ? bestAudio : (!bestMuxed.isEmpty() ? bestMuxed : topUrl);
                out.directExt = !bestAudio.isEmpty() ? bestAudioExt : j.optString("ext", "m4a");
            } else {
                out.directPlayUrl = !bestMuxed.isEmpty() ? bestMuxed : (!topUrl.isEmpty() ? topUrl : bestAudio);
                out.directExt = j.optString("ext", "mp4");
            }
        } catch (Throwable t) {
            out.error = trimErr(t.getMessage());
        }
        return out;
    }

    /** Direct local file download via modular yt-dlp + on-demand FFmpeg (handles DASH/HLS merging). */
    static boolean downloadToDir(Context ctx, String url, File destDir, boolean audioOnly, ProgressListener cb) {
        if (!init(ctx) || destDir == null) return false;
        if (!destDir.exists()) destDir.mkdirs();
        try {
            List<String> args = new ArrayList<>();
            args.add("--newline");
            args.add("--no-playlist");
            args.add("--no-check-certificates");
            args.add("-o");
            args.add(new File(destDir, "%(title).80s.%(ext)s").getAbsolutePath());
            if (audioOnly) {
                args.add("-x");
                args.add("--audio-format");
                args.add(ffmpegInitialized ? "mp3" : "m4a");
            } else {
                args.add("-f");
                args.add(ffmpegInitialized
                    ? "bestvideo[height<=1080][ext=mp4]+bestaudio[ext=m4a]/best[height<=1080]/best"
                    : "best[height<=1080][ext=mp4]/best");
            }
            if (ffmpegInitialized) {
                args.add("--ffmpeg-location");
                args.add(OnDemandModules.ffmpegLauncher(ctx).getAbsolutePath());
            }
            if (Warp.state == Warp.State.ON && Warp.port > 0) {
                args.add("--proxy");
                args.add("http://127.0.0.1:" + Warp.port);
            }
            args.add(url);
            ProcessOutput po = runYtDlp(ctx, args, cb, 15L * 60L * 1000L);
            return po.exitCode == 0;
        } catch (Throwable t) {
            Log.w(TAG, "yt-dlp direct download error", t);
            return false;
        }
    }

    private static final class ProcessOutput {
        int exitCode = -1;
        String stdout = "";
        String stderr = "";
    }

    private static ProcessOutput runYtDlp(Context ctx, List<String> args, ProgressListener cb, long timeoutMs) throws Exception {
        ProcessOutput out = new ProcessOutput();
        File pyLauncher = OnDemandModules.pythonLauncher(ctx);
        File ytdlp = OnDemandModules.ytdlpFile(ctx);
        File pyPkg = OnDemandModules.pythonDir(ctx);
        File ffPkg = OnDemandModules.ffmpegDir(ctx);
        String nativeDir = ctx.getApplicationInfo().nativeLibraryDir;

        List<String> cmd = new ArrayList<>();
        cmd.add(pyLauncher.getAbsolutePath());
        cmd.add(ytdlp.getAbsolutePath());
        cmd.addAll(args);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        Map<String, String> env = pb.environment();
        String ldPath = pyPkg.getAbsolutePath() + "/usr/lib:" + ffPkg.getAbsolutePath() + "/usr/lib:" + nativeDir;
        env.put("LD_LIBRARY_PATH", ldPath);
        env.put("PYTHONHOME", pyPkg.getAbsolutePath() + "/usr");
        env.put("SSL_CERT_FILE", pyPkg.getAbsolutePath() + "/usr/etc/tls/cert.pem");
        env.put("TMPDIR", ctx.getCacheDir().getAbsolutePath());
        String existingPath = env.get("PATH");
        env.put("PATH", nativeDir + (existingPath != null && !existingPath.isEmpty() ? ":" + existingPath : ""));

        Process proc = pb.start();
        StringBuilder sbOut = new StringBuilder();
        StringBuilder sbErr = new StringBuilder();
        Pattern pctRx = Pattern.compile("\\[download\\]\\s+(\\d+(?:\\.\\d+)?)%");

        Thread errReader = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (sbErr.length() < 32768) sbErr.append(line).append('\n');
                }
            } catch (Throwable ignored) { }
        }, "ytdlp-err");
        errReader.start();

        try (BufferedReader br = new BufferedReader(new InputStreamReader(proc.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (sbOut.length() < 1_500_000) sbOut.append(line).append('\n');
                if (cb != null) {
                    Matcher m = pctRx.matcher(line);
                    if (m.find()) {
                        try {
                            cb.onProgress(Float.parseFloat(m.group(1)), 0L, line);
                        } catch (Throwable ignored) { }
                    } else {
                        cb.onProgress(-1f, 0L, line);
                    }
                }
            }
        }
        boolean finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        if (!finished) {
            proc.destroyForcibly();
            throw new IllegalStateException("yt-dlp timeout");
        }
        errReader.join(1000L);
        out.exitCode = proc.exitValue();
        out.stdout = sbOut.toString();
        out.stderr = sbErr.toString();
        return out;
    }

    static String statusSummary() {
        String ver = cachedVersion();
        String auto = isAutoUpdateEnabled() ? "Auto ON (24h)" : "Manual";
        String arch = TextUtils.join(",", Build.SUPPORTED_ABIS);
        return (initialized ? ver : "Modular bajo demanda") + " · " + auto + (arch.isEmpty() ? "" : " · " + Build.SUPPORTED_ABIS[0]);
    }

    private static String trimErr(String msg) {
        if (msg == null || msg.trim().isEmpty()) return "error de red/extractor";
        String clean = msg.replace('\n', ' ').trim();
        return clean.length() > 90 ? clean.substring(0, 87) + "..." : clean;
    }
}
