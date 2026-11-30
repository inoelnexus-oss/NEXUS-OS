package me.champdev.weblock;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.TrafficStats;
import android.os.Build;
import android.os.Process;
import android.os.SystemClock;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Semaphore;
import java.util.zip.GZIPInputStream;
import java.util.zip.InflaterInputStream;

/**
 * Continuous live-monitoring Low-Bandwidth (50-100 KB/s) performance engine for NEXUS OS.
 * Monitors the user's real connection continuously via:
 *   1. ConnectivityManager.NetworkCallback (link downstream bandwidth & network recovery)
 *   2. Real HTTP transfer stream speed (openDecodedStream / recordTransfer)
 *   3. Periodic foreground TrafficStats UID RX sampler (ExoPlayer, LibVLC, WebView traffic)
 * Automatically activates and deactivates Slow-Connection Mode in real time when mode == "auto".
 */
final class NetSpeedGuard {
    static final long ULTRA_SLOW_BYTES_PER_SEC = 110_000L; // ~110 KB/s activation threshold
    static final long RECOVER_FAST_BYTES_PER_SEC = 160_000L; // ~160 KB/s hysteresis deactivation threshold
    static final int SLOW_LINK_KBPS_THRESHOLD = 900;       // <= ~110 KB/s reported link bandwidth
    static final int FAST_LINK_KBPS_THRESHOLD = 2500;      // >= ~310 KB/s broadband recovery

    static final String MODE_AUTO = "auto";
    static final String MODE_ON = "on";
    static final String MODE_OFF = "off";
    private static final String PREF_MODE = "slowNetMode";

    private static volatile long lastMeasuredBps = 250_000L;
    private static volatile long lastMeasuredAtMs = 0L;
    private static volatile int lastLinkKbps = -1;
    private static volatile boolean autoSlowActive = false;
    private static volatile String lastReason = "Monitoreo continuo activo";
    private static volatile boolean monitoring = false;

    private static final Semaphore imageGate = new Semaphore(5);
    private static final Semaphore slowImageGate = new Semaphore(2);
    private static final List<Runnable> listeners = new ArrayList<>();

    private static volatile Context monitorCtx;
    private static volatile long prevUidRxBytes = -1L;
    private static volatile long prevUidSampleMs = 0L;

    private NetSpeedGuard() { }

    static String mode() {
        if (App.prefs == null) return MODE_AUTO;
        String m = App.prefs.getString(PREF_MODE, MODE_AUTO);
        return (MODE_ON.equals(m) || MODE_OFF.equals(m)) ? m : MODE_AUTO;
    }

    static void setMode(String nextMode) {
        String clean = MODE_ON.equals(nextMode) ? MODE_ON : (MODE_OFF.equals(nextMode) ? MODE_OFF : MODE_AUTO);
        if (App.prefs != null) {
            App.prefs.edit()
                .putString(PREF_MODE, clean)
                .putBoolean("slowNet", MODE_ON.equals(clean))
                .apply();
        }
        notifyListeners();
    }

    static String cycleMode() {
        String cur = mode();
        String next = MODE_AUTO.equals(cur) ? MODE_ON : (MODE_ON.equals(cur) ? MODE_OFF : MODE_AUTO);
        setMode(next);
        return next;
    }

    static boolean isUltraSlow() {
        String m = mode();
        if (MODE_ON.equals(m)) return true;
        if (MODE_OFF.equals(m)) return false;
        if (autoSlowActive) return true;
        long now = System.currentTimeMillis();
        return lastMeasuredAtMs > 0 && (now - lastMeasuredAtMs) < 120_000L && lastMeasuredBps < ULTRA_SLOW_BYTES_PER_SEC;
    }

    static boolean isAutoSlowActive() {
        return autoSlowActive;
    }

    static long lastMeasuredKbps() {
        return Math.max(1L, lastMeasuredBps / 1024L);
    }

    static int lastLinkKbps() {
        return lastLinkKbps;
    }

    static String lastReason() {
        return lastReason;
    }

    static void addListener(Runnable r) {
        if (r == null) return;
        synchronized (listeners) {
            if (!listeners.contains(r)) listeners.add(r);
        }
    }

    static void removeListener(Runnable r) {
        if (r == null) return;
        synchronized (listeners) {
            listeners.remove(r);
        }
    }

    private static void notifyListeners() {
        final List<Runnable> snap;
        synchronized (listeners) {
            snap = new ArrayList<>(listeners);
        }
        if (snap.isEmpty()) return;
        try {
            App.main.post(() -> {
                for (Runnable r : snap) {
                    try { r.run(); } catch (Throwable ignored) { }
                }
            });
        } catch (Throwable ignored) {
            for (Runnable r : snap) {
                try { r.run(); } catch (Throwable ignored2) { }
            }
        }
    }

    private static void setAutoSlow(boolean slow, String reason) {
        boolean changed = (autoSlowActive != slow);
        autoSlowActive = slow;
        if (reason != null && !reason.isEmpty()) lastReason = reason;
        if (changed) notifyListeners();
    }

    /** Starts continuous background monitoring of network capabilities and live byte throughput. */
    static synchronized void startMonitor(Context ctx) {
        if (ctx == null || monitoring) return;
        monitorCtx = ctx.getApplicationContext() != null ? ctx.getApplicationContext() : ctx;
        monitoring = true;

        try {
            ConnectivityManager cm = (ConnectivityManager) monitorCtx.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null && Build.VERSION.SDK_INT >= 24) {
                evaluateActiveNetwork(cm);
                cm.registerDefaultNetworkCallback(new ConnectivityManager.NetworkCallback() {
                    @Override public void onAvailable(Network network) {
                        evaluateActiveNetwork(cm);
                        Warp.onNetworkAvailable();
                    }

                    @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities nc) {
                        evaluateCapabilities(nc);
                    }

                    @Override public void onLost(Network network) {
                        lastReason = "Red desconectada · esperando señal";
                        notifyListeners();
                    }
                });
            }
        } catch (Throwable ignored) { }

        schedulePeriodicSample();
    }

    private static void schedulePeriodicSample() {
        App.main.postDelayed(new Runnable() {
            @Override public void run() {
                try {
                    sampleTrafficAndNetwork();
                } catch (Throwable ignored) { }
                if (monitoring) App.main.postDelayed(this, 4000L);
            }
        }, 4000L);
    }

    private static void sampleTrafficAndNetwork() {
        Context c = monitorCtx;
        if (c == null) return;
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) evaluateActiveNetwork(cm);
        } catch (Throwable ignored) { }

        try {
            long rx = TrafficStats.getUidRxBytes(Process.myUid());
            long now = SystemClock.elapsedRealtime();
            if (rx != TrafficStats.UNSUPPORTED && rx >= 0) {
                if (prevUidRxBytes >= 0 && prevUidSampleMs > 0) {
                    long deltaBytes = rx - prevUidRxBytes;
                    long deltaMs = now - prevUidSampleMs;
                    // Only infer speed when meaningful active download/stream bytes occurred (> 24 KB in window)
                    if (deltaBytes >= 24_576L && deltaMs >= 500L) {
                        recordTransfer(deltaBytes, deltaMs);
                    }
                }
                prevUidRxBytes = rx;
                prevUidSampleMs = now;
            }
        } catch (Throwable ignored) { }
    }

    private static void evaluateActiveNetwork(ConnectivityManager cm) {
        if (cm == null) return;
        try {
            Network active = cm.getActiveNetwork();
            if (active == null) return;
            evaluateCapabilities(cm.getNetworkCapabilities(active));
        } catch (Throwable ignored) { }
    }

    static void evaluateCapabilities(NetworkCapabilities nc) {
        if (nc == null) return;
        boolean hasInternet = nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        int downKbps = nc.getLinkDownstreamBandwidthKbps();
        onLinkCapabilitiesChanged(hasInternet, downKbps);
    }

    /** Testable entry point for ConnectivityManager link bandwidth updates. */
    static void onLinkCapabilitiesChanged(boolean hasInternet, int downstreamKbps) {
        if (!hasInternet || downstreamKbps <= 0) return;
        lastLinkKbps = downstreamKbps;
        long now = System.currentTimeMillis();
        if (downstreamKbps <= SLOW_LINK_KBPS_THRESHOLD) {
            lastMeasuredBps = Math.min(lastMeasuredBps, (downstreamKbps * 1024L) / 8L);
            lastMeasuredAtMs = now;
            setAutoSlow(true, "Enlace detectado: " + downstreamKbps + " Kbps (auto-activado)");
        } else if (downstreamKbps >= FAST_LINK_KBPS_THRESHOLD) {
            boolean recentSlowTransfer = lastMeasuredAtMs > 0
                && (now - lastMeasuredAtMs) < 20_000L
                && lastMeasuredBps < ULTRA_SLOW_BYTES_PER_SEC;
            if (!recentSlowTransfer) {
                setAutoSlow(false, "Enlace rápido: " + String.format(Locale.US, "%.1f", downstreamKbps / 1000f) + " Mbps (auto-desactivado)");
            }
        }
    }

    static void recordTransfer(long bytes, long elapsedMs) {
        if (bytes < 4096 || elapsedMs <= 20) return;
        long bps = (bytes * 1000L) / elapsedMs;
        if (bps > 0) {
            lastMeasuredBps = (lastMeasuredBps * 2 + bps) / 3;
            lastMeasuredAtMs = System.currentTimeMillis();
            if (lastMeasuredBps < ULTRA_SLOW_BYTES_PER_SEC) {
                setAutoSlow(true, "Tráfico real: " + lastMeasuredKbps() + " KB/s (auto-activado)");
            } else if (lastMeasuredBps >= RECOVER_FAST_BYTES_PER_SEC) {
                if (lastLinkKbps <= 0 || lastLinkKbps > SLOW_LINK_KBPS_THRESHOLD) {
                    setAutoSlow(false, "Tráfico real: " + lastMeasuredKbps() + " KB/s (auto-desactivado)");
                }
            }
        }
    }

    /** Reset throughput state cleanly (primarily for unit tests). */
    static void resetForTest() {
        lastMeasuredBps = 250_000L;
        lastMeasuredAtMs = 0L;
        lastLinkKbps = -1;
        autoSlowActive = false;
        lastReason = "Monitoreo continuo activo";
        if (App.prefs != null) {
            App.prefs.edit().putString(PREF_MODE, MODE_AUTO).putBoolean("slowNet", false).apply();
        }
    }

    static String statusSummary() {
        String m = mode();
        boolean slow = isUltraSlow();
        String bw = lastMeasuredKbps() + " KB/s" + (lastLinkKbps > 0 ? " · Enlace " + lastLinkKbps + " Kbps" : "");
        if (MODE_ON.equals(m)) return "FORZADO ON (50–100 KB/s) · " + bw;
        if (MODE_OFF.equals(m)) return "DESACTIVADO manual · " + bw;
        return (slow ? "AUTO ON ⚡ (red lenta)" : "AUTO · Conexión normal") + " · " + bw;
    }

    /** Wraps HttpURLConnection stream with transparent gzip/deflate decoding and speed measurement. */
    static InputStream openDecodedStream(HttpURLConnection c) throws IOException {
        final long start = System.currentTimeMillis();
        InputStream raw = c.getInputStream();
        String enc = c.getContentEncoding();
        InputStream decoded;
        if (enc != null && enc.toLowerCase(Locale.ROOT).contains("gzip")) {
            decoded = new GZIPInputStream(raw);
        } else if (enc != null && enc.toLowerCase(Locale.ROOT).contains("deflate")) {
            decoded = new InflaterInputStream(raw);
        } else {
            decoded = raw;
        }
        return new InputStream() {
            long total = 0;
            @Override public int read() throws IOException {
                int r = decoded.read();
                if (r >= 0) total++;
                return r;
            }
            @Override public int read(byte[] b, int off, int len) throws IOException {
                int n = decoded.read(b, off, len);
                if (n > 0) total += n;
                return n;
            }
            @Override public void close() throws IOException {
                try {
                    recordTransfer(total, System.currentTimeMillis() - start);
                } finally {
                    decoded.close();
                }
            }
        };
    }

    static boolean acquireImageSlot() {
        boolean acquiredSlow = isUltraSlow();
        try {
            if (acquiredSlow) slowImageGate.acquire();
            else imageGate.acquire();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return acquiredSlow;
    }

    static void releaseImageSlot(boolean acquiredSlow) {
        if (acquiredSlow) slowImageGate.release();
        else imageGate.release();
    }

    static int connectTimeoutMs(int normalMs) {
        if (isUltraSlow()) return Math.max(normalMs * 2, 14000);
        return Math.max(normalMs, 7000);
    }

    static int readTimeoutMs(int normalMs) {
        if (isUltraSlow()) return Math.max((int) (normalMs * 2.5f), 28000);
        return Math.max(normalMs, 14000);
    }
}
