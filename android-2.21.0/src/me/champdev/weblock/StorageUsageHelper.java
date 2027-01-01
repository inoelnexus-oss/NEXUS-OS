package me.champdev.weblock;

import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Environment;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.File;

/**
 * Computes real app storage breakdown (Room databases, torrent cache, offline metadata,
 * and temporary app/image caches), renders a compact Settings usage card, and warns
 * the user when accumulated cache exceeds the recommended threshold.
 */
final class StorageUsageHelper {
    private StorageUsageHelper() { }

    /** Threshold above which a high-cache warning is surfaced (200 MB). */
    static final long HIGH_CACHE_THRESHOLD_BYTES = 200L * 1024L * 1024L;
    private static final String PREF_LAST_CACHE_WARN = "storage_last_cache_warn_ts";
    static final String CHANNEL_STORAGE = "nexus_storage";
    static final int NOTIF_HIGH_CACHE = 4100;

    static final class Snapshot {
        final long roomDbBytes;
        final long roomDbFiles;
        final long torrentCacheMetaBytes;
        final long torrentFilesBytes;
        final long offlineOtherBytes;
        final long appCacheBytes;

        Snapshot(long roomDbBytes, long roomDbFiles,
                 long torrentCacheMetaBytes, long torrentFilesBytes,
                 long offlineOtherBytes, long appCacheBytes) {
            this.roomDbBytes = roomDbBytes;
            this.roomDbFiles = roomDbFiles;
            this.torrentCacheMetaBytes = torrentCacheMetaBytes;
            this.torrentFilesBytes = torrentFilesBytes;
            this.offlineOtherBytes = offlineOtherBytes;
            this.appCacheBytes = appCacheBytes;
        }

        long totalTorrentCacheBytes() {
            return torrentCacheMetaBytes + torrentFilesBytes;
        }

        long totalClearableCacheBytes() {
            return torrentCacheMetaBytes + offlineOtherBytes + appCacheBytes;
        }

        long totalTrackedBytes() {
            return roomDbBytes + totalTorrentCacheBytes() + offlineOtherBytes + appCacheBytes;
        }

        boolean isHighCache() {
            return totalClearableCacheBytes() >= HIGH_CACHE_THRESHOLD_BYTES
                || totalTorrentCacheBytes() >= (512L * 1024L * 1024L);
        }
    }

    static Snapshot measure(Context ctx) {
        if (ctx == null) return new Snapshot(0, 0, 0, 0, 0, 0);
        Context app = ctx.getApplicationContext();

        // 1. Room databases (nexus_local_taste.db, nexus_watch_history.db + WAL/SHM/journal + any other .db)
        long roomBytes = 0L;
        long roomCount = 0L;
        File sampleDb = app.getDatabasePath("nexus_watch_history.db");
        File dbDir = sampleDb != null ? sampleDb.getParentFile() : new File(app.getApplicationInfo().dataDir, "databases");
        if (dbDir != null && dbDir.isDirectory()) {
            File[] files = dbDir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f != null && f.isFile()) {
                        String n = f.getName().toLowerCase(java.util.Locale.ROOT);
                        if (n.contains("nexus_local_taste") || n.contains("nexus_watch_history")
                                || n.endsWith(".db") || n.endsWith(".db-wal") || n.endsWith(".db-shm") || n.endsWith(".db-journal")) {
                            roomBytes += f.length();
                            if (n.endsWith(".db")) roomCount++;
                        }
                    }
                }
            }
        }

        // 2. Torrent cache metadata (offline_cache/torrents) & downloaded torrent files
        File offlineRoot = new File(app.getFilesDir(), "offline_cache");
        long torrentMeta = dirSize(new File(offlineRoot, "torrents"));
        File extDl = app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
        File torrentDir = new File(extDl != null ? extDl : app.getFilesDir(), "Torrents");
        long torrentFiles = dirSize(torrentDir);

        // 3. Other offline metadata caches (meta, streams, cats, manga)
        long offlineOther = 0L;
        String[] others = {"meta", "streams", "cats", "manga"};
        for (String sub : others) {
            offlineOther += dirSize(new File(offlineRoot, sub));
        }

        // 4. App temp / image / WebView cache
        long appCache = dirSize(app.getCacheDir()) + dirSize(app.getCodeCacheDir());

        return new Snapshot(roomBytes, roomCount, torrentMeta, torrentFiles, offlineOther, appCache);
    }

    static long clearCaches(Context ctx, boolean includeTorrentDownloads) {
        if (ctx == null) return 0L;
        Snapshot before = measure(ctx);
        try { OfflineCache.clearAll(); } catch (Throwable ignored) { }
        try { deleteDirContents(ctx.getCacheDir()); } catch (Throwable ignored) { }
        try { if (Home.images != null) Home.images.evictAll(); } catch (Throwable ignored) { }
        if (includeTorrentDownloads) {
            try {
                File extDl = ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
                File torrentDir = new File(extDl != null ? extDl : ctx.getFilesDir(), "Torrents");
                deleteDirContents(torrentDir);
            } catch (Throwable ignored) { }
        }
        Snapshot after = measure(ctx);
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) nm.cancel(NOTIF_HIGH_CACHE);
        } catch (Throwable ignored) { }
        return Math.max(0L, before.totalTrackedBytes() - after.totalTrackedBytes());
    }

    /** Checks cache usage on background thread; warns user once per 12h if cache accumulates too much. */
    static void checkAndWarnIfHigh(Home home) {
        if (home == null || home.isFinishing()) return;
        long lastWarn = App.prefs != null ? App.prefs.getLong(PREF_LAST_CACHE_WARN, 0L) : 0L;
        long now = System.currentTimeMillis();
        if (now - lastWarn < 12L * 60L * 60L * 1000L) return;

        App.io.execute(() -> {
            Snapshot snap = measure(home);
            if (!snap.isHighCache()) return;
            if (App.prefs != null) App.prefs.edit().putLong(PREF_LAST_CACHE_WARN, now).apply();
            postHighCacheNotification(home, snap);
            home.runOnUiThread(() -> {
                if (home.isFinishing() || home.isDestroyed()) return;
                showHighCacheDialog(home, snap, () -> {
                    if (home.tabs() && home.tab == Home.SETTINGS) home.rebuild();
                });
            });
        });
    }

    static void showHighCacheDialog(Context ctx, Snapshot snap, Runnable onCleared) {
        String cacheTxt = Formatter.formatShortFileSize(ctx, snap.totalClearableCacheBytes());
        String torTxt = Formatter.formatShortFileSize(ctx, snap.totalTorrentCacheBytes());
        String roomTxt = Formatter.formatShortFileSize(ctx, snap.roomDbBytes);
        new AlertDialog.Builder(ctx)
            .setTitle("⚠ Almacenamiento y caché altos")
            .setMessage("Se ha acumulado bastante caché en NEXUS OS:\n\n"
                + "• Base de datos Room: " + roomTxt + "\n"
                + "• Caché y archivos de torrents: " + torTxt + "\n"
                + "• Caché total limpiable: " + cacheTxt + "\n\n"
                + "¿Deseas borrar la caché ahora para liberar espacio? (Tu historial, favoritos y descargas terminadas se conservan).")
            .setPositiveButton("Borrar caché", (d, w) -> {
                App.io.execute(() -> {
                    long freed = clearCaches(ctx, false);
                    String freedTxt = Formatter.formatShortFileSize(ctx, freed);
                    App.main.post(() -> {
                        android.widget.Toast.makeText(ctx, "✓ Espacio liberado: " + freedTxt, android.widget.Toast.LENGTH_LONG).show();
                        if (onCleared != null) onCleared.run();
                    });
                });
            })
            .setNeutralButton("Solo ahora no", null)
            .show();
    }

    static void postHighCacheNotification(Context ctx, Snapshot snap) {
        try {
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm == null) return;
            NotificationChannel ch = new NotificationChannel(CHANNEL_STORAGE, "Almacenamiento y caché", NotificationManager.IMPORTANCE_DEFAULT);
            ch.setDescription("Avisos cuando se acumula demasiada caché en NEXUS OS");
            nm.createNotificationChannel(ch);

            String cacheTxt = Formatter.formatShortFileSize(ctx, snap.totalClearableCacheBytes());
            Intent openIntent = new Intent(ctx, Home.class).putExtra("open_tab", Home.SETTINGS);
            PendingIntent openPi = PendingIntent.getActivity(ctx, NOTIF_HIGH_CACHE, openIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            Intent clearIntent = new Intent(ctx, NexusQuickActionReceiver.class)
                .setAction(NexusQuickActionReceiver.ACTION_CLEAR_CACHE);
            PendingIntent clearPi = PendingIntent.getBroadcast(ctx, NOTIF_HIGH_CACHE + 1, clearIntent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

            Notification.Builder b = new Notification.Builder(ctx, CHANNEL_STORAGE)
                .setSmallIcon(R.drawable.ic_folder)
                .setColor(0xFFF59E0B)
                .setContentTitle("Caché acumulada (" + cacheTxt + ")")
                .setContentText("Toca para revisar el almacenamiento o limpiar la caché")
                .setStyle(new Notification.BigTextStyle().bigText(
                    "Room: " + Formatter.formatShortFileSize(ctx, snap.roomDbBytes)
                    + " · Torrents: " + Formatter.formatShortFileSize(ctx, snap.totalTorrentCacheBytes())
                    + " · Caché app: " + Formatter.formatShortFileSize(ctx, snap.appCacheBytes)
                    + ". Libera espacio con un toque."))
                .setAutoCancel(true)
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "Limpiar caché", clearPi).build());
            if (Build.VERSION.SDK_INT >= 31) {
                b.setColorized(false);
            }
            nm.notify(NOTIF_HIGH_CACHE, b.build());
        } catch (Throwable ignored) { }
    }

    /** Builds the sleek Storage Usage card inside Home Settings. */
    static View buildSettingsCard(final Home home, final Runnable onRefresh) {
        final LinearLayout card = new LinearLayout(home);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Home.CARD);
        bg.setCornerRadius(home.dp(16));
        bg.setStroke(home.dp(1), Home.BORDER);
        card.setBackground(bg);
        int pad = home.dp(14);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(-1, -2);
        cardLp.setMargins(0, home.dp(4), 0, home.dp(10));
        card.setLayoutParams(cardLp);

        LinearLayout header = new LinearLayout(home);
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = home.text("Almacenamiento de NEXUS OS", 14.5f, Color.WHITE, true);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        final TextView badge = home.text("Calculando…", 11.5f, Home.ACCENT_LIGHT, true);
        header.addView(badge);
        card.addView(header);

        final TextView warningBanner = home.text("", 12f, 0xFFFEF3C7, true);
        GradientDrawable warnBg = new GradientDrawable();
        warnBg.setColor(0x33F59E0B);
        warnBg.setStroke(home.dp(1), 0xFFF59E0B);
        warnBg.setCornerRadius(home.dp(10));
        warningBanner.setBackground(warnBg);
        warningBanner.setPadding(home.dp(10), home.dp(8), home.dp(10), home.dp(8));
        LinearLayout.LayoutParams wLp = new LinearLayout.LayoutParams(-1, -2);
        wLp.topMargin = home.dp(10);
        warningBanner.setLayoutParams(wLp);
        warningBanner.setVisibility(View.GONE);
        card.addView(warningBanner);

        // Dual stacked horizontal indicator bars
        final ProgressBar barRoom = makeBar(home, 0xFF38BDF8);
        final ProgressBar barTorrent = makeBar(home, 0xFF34D399);
        final ProgressBar barCache = makeBar(home, 0xFFFBBF24);

        final TextView rowRoom = metricRow(home, "Base de datos Room", "Midiendo…", 0xFF38BDF8);
        final TextView rowTorrent = metricRow(home, "Caché de torrents", "Midiendo…", 0xFF34D399);
        final TextView rowAppCache = metricRow(home, "Caché offline y temporal", "Midiendo…", 0xFFFBBF24);

        card.addView(rowRoom);
        card.addView(barRoom);
        card.addView(rowTorrent);
        card.addView(barTorrent);
        card.addView(rowAppCache);
        card.addView(barCache);

        // Actions row
        LinearLayout actions = new LinearLayout(home);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams aLp = new LinearLayout.LayoutParams(-1, -2);
        aLp.topMargin = home.dp(12);
        actions.setLayoutParams(aLp);

        final TextView cleanBtn = actionPill(home, "Borrar caché", 0xFF0284C7, Color.WHITE);
        cleanBtn.setTag("storage_clear_cache_btn");
        actions.addView(cleanBtn, new LinearLayout.LayoutParams(0, home.dp(44), 1f));

        View gap = new View(home);
        actions.addView(gap, new LinearLayout.LayoutParams(home.dp(8), 1));

        final TextView cleanTorBtn = actionPill(home, "Borrar torrents", Home.CARD_HI, 0xFFF87171);
        cleanTorBtn.setTag("storage_clear_torrents_btn");
        actions.addView(cleanTorBtn, new LinearLayout.LayoutParams(0, home.dp(44), 1f));
        card.addView(actions);

        // Measure off the UI thread
        App.io.execute(() -> {
            final Snapshot s = measure(home);
            final long denom = Math.max(1024L, Math.max(s.totalTrackedBytes(), 50L * 1024L * 1024L));
            final String roomTxt = Formatter.formatShortFileSize(home, s.roomDbBytes)
                + (s.roomDbFiles > 0 ? (" (" + s.roomDbFiles + " DB)") : "");
            final String torTxt = Formatter.formatShortFileSize(home, s.totalTorrentCacheBytes())
                + " (meta " + Formatter.formatShortFileSize(home, s.torrentCacheMetaBytes)
                + " · arch. " + Formatter.formatShortFileSize(home, s.torrentFilesBytes) + ")";
            final String appTxt = Formatter.formatShortFileSize(home, s.offlineOtherBytes + s.appCacheBytes);
            final String totTxt = Formatter.formatShortFileSize(home, s.totalTrackedBytes());

            home.runOnUiThread(() -> {
                if (home.isFinishing() || home.isDestroyed()) return;
                badge.setText("Total: " + totTxt);
                rowRoom.setText("● Base de datos Room:  " + roomTxt);
                rowTorrent.setText("● Caché de torrents:  " + torTxt);
                rowAppCache.setText("● Caché offline y temporal:  " + appTxt);
                barRoom.setProgress((int) Math.min(100, Math.round((s.roomDbBytes * 100.0) / denom)));
                barTorrent.setProgress((int) Math.min(100, Math.round((s.totalTorrentCacheBytes() * 100.0) / denom)));
                barCache.setProgress((int) Math.min(100, Math.round(((s.offlineOtherBytes + s.appCacheBytes) * 100.0) / denom)));
                if (s.isHighCache()) {
                    warningBanner.setVisibility(View.VISIBLE);
                    warningBanner.setText("⚠ Caché acumulada alta ("
                        + Formatter.formatShortFileSize(home, s.totalClearableCacheBytes())
                        + "). Toca «Borrar caché» para liberar espacio.");
                    badge.setTextColor(0xFFFBBF24);
                } else {
                    warningBanner.setVisibility(View.GONE);
                    badge.setTextColor(Home.ACCENT_LIGHT);
                }
                cleanBtn.setOnClickListener(v ->
                    showHighCacheDialog(home, s, onRefresh));
                cleanTorBtn.setOnClickListener(v ->
                    home.confirm(
                        "¿Borrar archivos de torrents?",
                        "Esto eliminará " + Formatter.formatShortFileSize(home, s.torrentFilesBytes)
                            + " descargados en la carpeta Torrents y la caché de metadatos.",
                        "Eliminar",
                        () -> App.io.execute(() -> {
                            long freed = clearCaches(home, true);
                            String ft = Formatter.formatShortFileSize(home, freed);
                            home.runOnUiThread(() -> {
                                home.toast("✓ Torrents y caché borrados (" + ft + ")");
                                if (onRefresh != null) onRefresh.run();
                            });
                        })
                    ));
            });
        });

        return card;
    }

    private static TextView metricRow(Home home, String label, String val, int color) {
        TextView tv = new TextView(home);
        tv.setText("● " + label + ":  " + val);
        tv.setTextColor(Home.TEXT);
        tv.setTextSize(12.5f);
        tv.setTypeface(null, Typeface.NORMAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = home.dp(10);
        lp.bottomMargin = home.dp(4);
        tv.setLayoutParams(lp);
        tv.setContentDescription(label + " " + val);
        return tv;
    }

    private static ProgressBar makeBar(Home home, int fillColor) {
        ProgressBar pb = new ProgressBar(home, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(100);
        pb.setProgress(0);
        GradientDrawable track = new GradientDrawable();
        track.setColor(0x28FFFFFF);
        track.setCornerRadius(home.dp(4));
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(fillColor);
        fill.setCornerRadius(home.dp(4));
        android.graphics.drawable.ClipDrawable clip = new android.graphics.drawable.ClipDrawable(fill, Gravity.START, android.graphics.drawable.ClipDrawable.HORIZONTAL);
        android.graphics.drawable.LayerDrawable layers = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{track, clip});
        layers.setId(0, android.R.id.background);
        layers.setId(1, android.R.id.progress);
        pb.setProgressDrawable(layers);
        pb.setLayoutParams(new LinearLayout.LayoutParams(-1, home.dp(6)));
        return pb;
    }

    private static TextView actionPill(Home home, String label, int bgColor, int txtColor) {
        TextView tv = new TextView(home);
        tv.setText(label);
        tv.setTextColor(txtColor);
        tv.setTextSize(12.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setMinimumHeight(home.dp(48));
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(home.dp(12));
        tv.setBackground(gd);
        tv.setContentDescription(label);
        return tv;
    }

    static long dirSize(File f) {
        if (f == null || !f.exists()) return 0L;
        if (f.isFile()) return f.length();
        long sum = 0L;
        File[] list = f.listFiles();
        if (list != null) {
            for (File c : list) {
                sum += dirSize(c);
            }
        }
        return sum;
    }

    static void deleteDirContents(File dir) {
        if (dir == null || !dir.exists()) return;
        File[] list = dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f == null) continue;
            if (f.isDirectory()) deleteDirContents(f);
            //noinspection ResultOfMethodCallIgnored
            f.delete();
        }
    }
}
