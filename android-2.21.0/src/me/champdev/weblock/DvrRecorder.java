package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * IPTV DVR Recorder:
 * - Captures continuous MPEG-TS live streams OR HLS (.m3u8) live segments into local .ts files under Downloads/NEXUS_DVR
 * - Supports instant Record/Stop in PlayerActivity AND scheduled EPG program recording timers
 */
final class DvrRecorder {
    private static final String PREF_TIMERS = "dvr_timers_v1";

    private static volatile boolean recording;
    private static volatile boolean stopRequested;
    private static volatile long recordedBytes;
    private static volatile long startedMs;
    private static volatile String activeChannelName = "";
    private static volatile File activeOutFile;
    private static volatile Thread worker;

    static boolean isRecording() { return recording; }
    static long recordedBytes() { return recordedBytes; }
    static long elapsedSec() { return recording ? Math.max(0L, (System.currentTimeMillis() - startedMs) / 1000L) : 0L; }
    static String activeTitle() { return activeChannelName; }
    static File activeFile() { return activeOutFile; }

    static File dvrDir() {
        File base = null;
        try {
            if (App.app != null) base = App.app.getExternalFilesDir(Environment.DIRECTORY_MOVIES);
        } catch (Throwable ignored) { }
        if (base == null && App.app != null) base = App.app.getFilesDir();
        if (base == null) base = new File(System.getProperty("java.io.tmpdir", "/tmp"));
        File dir = new File(base, "NEXUS_DVR");
        dir.mkdirs();
        return dir;
    }

    static synchronized boolean startRecording(String channelName, String streamUrl, File customOut, Runnable onTick) {
        if (recording) return false;
        if (streamUrl == null || streamUrl.trim().isEmpty()) return false;
        recording = true;
        stopRequested = false;
        recordedBytes = 0L;
        startedMs = System.currentTimeMillis();
        activeChannelName = (channelName == null || channelName.trim().isEmpty()) ? "IPTV_DVR" : channelName.trim();

        String safe = activeChannelName.replaceAll("[^a-zA-Z0-9._-]+", "_");
        String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        activeOutFile = customOut != null ? customOut : new File(dvrDir(), safe + "_" + ts + ".ts");
        if (activeOutFile.getParentFile() != null) activeOutFile.getParentFile().mkdirs();

        worker = new Thread(() -> {
            try (FileOutputStream fos = new FileOutputStream(activeOutFile)) {
                String low = streamUrl.toLowerCase(Locale.ROOT);
                if (low.contains(".m3u8")) recordHlsLoop(streamUrl, fos, onTick);
                else recordContinuous(streamUrl, fos, onTick);
            } catch (Exception ignored) {
            } finally {
                recording = false;
                if (onTick != null) App.main.post(onTick);
            }
        }, "dvr-rec");
        worker.start();
        return true;
    }

    static synchronized void stopRecording() {
        stopRequested = true;
        if (worker != null) worker.interrupt();
        recording = false;
    }

    private static void recordContinuous(String url, FileOutputStream fos, Runnable onTick) throws IOException {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream()) {
            byte[] buf = new byte[32768];
            int n;
            while (!stopRequested && (n = in.read(buf)) > 0) {
                fos.write(buf, 0, n);
                recordedBytes += n;
                if (onTick != null) App.main.post(onTick);
            }
            fos.flush();
        } finally {
            c.disconnect();
        }
    }

    private static void recordHlsLoop(String m3u8Url, FileOutputStream fos, Runnable onTick) throws Exception {
        Set<String> seenSegs = new HashSet<>();
        String activePlaylist = m3u8Url;
        while (!stopRequested) {
            String playlist = readText(activePlaylist);
            if (playlist.contains("#EXT-X-STREAM-INF")) {
                String bestSub = pickVariantUrl(activePlaylist, playlist);
                if (!bestSub.isEmpty()) {
                    activePlaylist = bestSub;
                    playlist = readText(activePlaylist);
                }
            }
            List<String> segs = extractSegments(activePlaylist, playlist);
            for (String seg : segs) {
                if (stopRequested) break;
                if (!seenSegs.add(seg)) continue;
                while (seenSegs.size() > 300) seenSegs.remove(seenSegs.iterator().next());
                HttpURLConnection sc = open(seg);
                try (InputStream in = sc.getInputStream()) {
                    byte[] buf = new byte[32768];
                    int n;
                    while (!stopRequested && (n = in.read(buf)) > 0) {
                        fos.write(buf, 0, n);
                        recordedBytes += n;
                    }
                    fos.flush();
                    if (onTick != null) App.main.post(onTick);
                } catch (Exception ignored) {
                } finally {
                    sc.disconnect();
                }
            }
            if (!stopRequested) Thread.sleep(2000);
        }
    }

    private static HttpURLConnection open(String url) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setInstanceFollowRedirects(true);
        c.setRequestProperty("User-Agent", "Mozilla/5.0");
        return c;
    }

    private static String readText(String url) throws IOException {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            c.disconnect();
        }
    }

    private static String pickVariantUrl(String baseUrl, String m3u8) {
        String best = "";
        int bestBw = -1;
        String[] lines = m3u8.split("\r?\n");
        for (int i = 0; i < lines.length; i++) {
            String l = lines[i].trim();
            if (l.startsWith("#EXT-X-STREAM-INF") && i + 1 < lines.length) {
                int bw = 0;
                int bIdx = l.indexOf("BANDWIDTH=");
                if (bIdx >= 0) {
                    try { bw = Integer.parseInt(l.substring(bIdx + 10).split("[,\\s]")[0]); } catch (Exception ignored) { }
                }
                String next = lines[i + 1].trim();
                if (!next.isEmpty() && !next.startsWith("#") && bw >= bestBw) {
                    bestBw = bw;
                    best = resolveUrl(baseUrl, next);
                }
            }
        }
        return best;
    }

    private static List<String> extractSegments(String baseUrl, String m3u8) {
        List<String> out = new ArrayList<>();
        for (String line : m3u8.split("\r?\n")) {
            String t = line.trim();
            if (t.isEmpty() || t.startsWith("#")) continue;
            out.add(resolveUrl(baseUrl, t));
        }
        return out;
    }

    private static String resolveUrl(String base, String rel) {
        try { return new URL(new URL(base), rel).toString(); } catch (Exception e) { return rel; }
    }

    // ---- Scheduled DVR Timers ----

    static void scheduleProgram(Iptv.Channel ch, EpgManager.Program p) {
        if (ch == null || p == null || App.prefs == null) return;
        long now = System.currentTimeMillis();
        if (p.startMs <= now && p.stopMs > now) {
            startRecording(ch.name + "_" + p.title, ch.url, null, null);
            return;
        }
        try {
            JSONArray arr = new JSONArray(App.prefs.getString(PREF_TIMERS, "[]"));
            arr.put(new JSONObject()
                .put("ch", ch.name)
                .put("url", ch.url)
                .put("title", p.title)
                .put("start", p.startMs)
                .put("stop", p.stopMs));
            App.prefs.edit().putString(PREF_TIMERS, arr.toString()).apply();
            long delay = Math.max(1000L, p.startMs - now);
            App.main.postDelayed(() -> {
                if (!recording) startRecording(ch.name + "_" + p.title, ch.url, null, null);
            }, Math.min(delay, 12L * 3600 * 1000));
        } catch (Exception ignored) { }
    }

    static List<File> listRecordings() {
        File[] files = dvrDir().listFiles((d, name) -> name.endsWith(".ts") || name.endsWith(".mp4"));
        List<File> out = new ArrayList<>();
        if (files != null) Collections.addAll(out, files);
        out.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }

    static void showRecordingsDialog(Activity a) {
        if (a == null || a.isFinishing()) return;
        List<File> recs = listRecordings();
        if (recs.isEmpty()) {
            new AlertDialog.Builder(a)
                .setTitle("⏺ Grabaciones DVR")
                .setMessage("Aún no tienes grabaciones guardadas.\n\nReproduce cualquier canal IPTV o abre la Guía EPG para grabar programas en vivo.")
                .setPositiveButton(android.R.string.ok, null)
                .show();
            return;
        }
        String[] labels = new String[recs.size()];
        for (int i = 0; i < recs.size(); i++) {
            File f = recs.get(i);
            labels[i] = "▶ " + f.getName() + " (" + android.text.format.Formatter.formatShortFileSize(a, f.length()) + ")";
        }
        new AlertDialog.Builder(a)
            .setTitle("⏺ Grabaciones DVR (" + recs.size() + ")")
            .setItems(labels, (d, i) -> {
                File f = recs.get(i);
                a.startActivity(PlayerActivity.open(a, Uri.fromFile(f).toString(), false, new java.util.HashMap<>(), new ArrayList<>(), f.getName())
                    .putExtra("localFile", true)
                    .putExtra("useVlc", true));
            })
            .setNegativeButton(R.string.home_close, null)
            .show();
    }
}
