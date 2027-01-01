package me.champdev.weblock;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

/**
 * Keeps the app alive in the background while downloads run and shows a rich live notification with
 * the anime/video name, download speed, and completion percentage. Stops itself when idle.
 */
public class DownloadService extends Service {
    static final String TAG = "DownloadService";
    static final int ID = 2;
    static volatile DownloadService live;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    static void start(Context c) {
        try {
            c.startForegroundService(new Intent(c, DownloadService.class));
        } catch (RuntimeException e) {
            Log.w(TAG, e);   // fallback: downloads still continue while app is in foreground
        }
    }

    private void acquireLocks() {
        try {
            if (wakeLock == null) {
                PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                if (pm != null) {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "NEXUS:DownloadsWake");
                    wakeLock.setReferenceCounted(false);
                }
            }
            if (wakeLock != null && !wakeLock.isHeld()) {
                wakeLock.acquire(4L * 60L * 60L * 1000L);
            }
        } catch (Throwable t) {
            Log.w(TAG, "wakeLock", t);
        }
        try {
            if (wifiLock == null) {
                WifiManager wm = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
                if (wm != null) {
                    int mode = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                        : WifiManager.WIFI_MODE_FULL_HIGH_PERF;
                    wifiLock = wm.createWifiLock(mode, "NEXUS:DownloadsWifi");
                    wifiLock.setReferenceCounted(false);
                }
            }
            if (wifiLock != null && !wifiLock.isHeld()) {
                wifiLock.acquire();
            }
        } catch (Throwable t) {
            Log.w(TAG, "wifiLock", t);
        }
    }

    private void releaseLocks() {
        try { if (wifiLock != null && wifiLock.isHeld()) wifiLock.release(); } catch (Throwable ignored) { }
        try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); } catch (Throwable ignored) { }
    }

    static final String ACTION_CANCEL_ALL = "me.champdev.weblock.action.CANCEL_ALL_DOWNLOADS";

    @Override public int onStartCommand(Intent i, int flags, int startId) {
        live = this;
        if (i != null && ACTION_CANCEL_ALL.equals(i.getAction())) {
            Downloads.pauseAll();
            releaseLocks();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            return START_NOT_STICKY;
        }
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("downloads", App.t(R.string.dl_title), NotificationManager.IMPORTANCE_LOW));
        Notification n = build(this, -1, App.t(R.string.dl_title), App.t(R.string.dl_starting), "", "");
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            else startForeground(ID, n);
            acquireLocks();
        } catch (RuntimeException e) {
            Log.w(TAG, e);
            releaseLocks();
            stopSelf();
        }
        return Downloads.active() > 0 ? START_STICKY : START_NOT_STICKY;
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        if (Downloads.active() <= 0) {
            stopSelf();
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        releaseLocks();
        live = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent i) { return null; }

    static Notification build(Context c, int pct, String title, String text, String sub, String bigText) {
        Intent cancelIntent = new Intent(c, DownloadService.class).setAction(ACTION_CANCEL_ALL);
        PendingIntent cancelPi = PendingIntent.getService(c, 2, cancelIntent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        PendingIntent openPi = PendingIntent.getActivity(c, 0, new Intent(c, DownloadsActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder b = new Notification.Builder(c, "downloads")
            .setSmallIcon(R.drawable.ic_download)
            .setColor(0xFF0EA5E9)
            .setContentTitle(title)
            .setContentText(text)
            .setSubText((sub != null && !sub.isEmpty()) ? sub : "NEXUS OS")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .addAction(new Notification.Action.Builder(null, "Abrir", openPi).build())
            .addAction(new Notification.Action.Builder(null, "Cancelar", cancelPi).build())
            .setContentIntent(openPi);
        if (bigText != null && !bigText.isEmpty()) {
            b.setStyle(new Notification.BigTextStyle().setBigContentTitle(title).bigText(bigText));
        }
        if (pct >= 0) b.setProgress(100, Math.min(100, pct), false);
        else b.setProgress(0, 0, true);
        return b.build();
    }

    /** Updates progress notification with title (anime/video), speed, percentage and expanded details. */
    static void update(int pct, String title, String text, String sub, String bigText) {
        DownloadService s = live;
        Notification n = build(s != null ? s : App.app, pct, title, text, sub, bigText);
        NotificationManager nm = (s != null ? s : App.app).getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(ID, n);
        NexusQuickWidgetProvider.refreshAll(s != null ? s : App.app);
    }

    /** A download finished: a polished dismissible notification in the shade. */
    static void finished(String name) {
        Context c = App.app;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel("downloads_done", App.t(R.string.dl_done_channel), NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent openPi = PendingIntent.getActivity(c, 1, new Intent(c, DownloadsActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, "downloads_done")
            .setSmallIcon(R.drawable.ic_download)
            .setColor(0xFF10B981)
            .setSubText("NEXUS OS · Completada")
            .setContentTitle(name)
            .setContentText("100% · " + App.t(R.string.dl_done))
            .setStyle(new Notification.BigTextStyle().bigText("Descarga finalizada: " + name + "\nToca para ver o reproducir offline."))
            .setAutoCancel(true)
            .addAction(new Notification.Action.Builder(null, "Ver descargas", openPi).build())
            .setContentIntent(openPi)
            .build();
        nm.notify(1000 + (name.hashCode() & 0xFFFF), n);
        NexusQuickWidgetProvider.refreshAll(c);
    }

    /** A download failed: a dismissible error notification reusing the existing done channel. */
    static void failed(String name, String reason) {
        Context c = App.app;
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        if (nm == null) return;
        nm.createNotificationChannel(new NotificationChannel("downloads_done", App.t(R.string.dl_done_channel), NotificationManager.IMPORTANCE_DEFAULT));
        String detail = (reason == null || reason.trim().isEmpty()) ? "Error al descargar" : reason.trim();
        PendingIntent openPi = PendingIntent.getActivity(c, 3, new Intent(c, DownloadsActivity.class),
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n = new Notification.Builder(c, "downloads_done")
            .setSmallIcon(R.drawable.ic_download)
            .setColor(0xFFEF4444)
            .setSubText("NEXUS OS · Error")
            .setContentTitle(name == null ? App.t(R.string.dl_title) : name)
            .setContentText("Error · " + detail)
            .setStyle(new Notification.BigTextStyle().bigText(detail))
            .setAutoCancel(true)
            .addAction(new Notification.Action.Builder(null, "Abrir cola", openPi).build())
            .setContentIntent(openPi)
            .build();
        nm.notify(2000 + ((name == null ? "" : name).hashCode() & 0xFFFF), n);
        NexusQuickWidgetProvider.refreshAll(c);
    }

    /** Called when a download ends: stops foreground service if nothing remains active. */
    static void stopIfIdle() {
        DownloadService s = live;
        if (s != null && Downloads.active() == 0) s.stopSelf();
        NexusQuickWidgetProvider.refreshAll(App.app);
    }
}
