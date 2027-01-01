package me.champdev.weblock;

import android.animation.ValueAnimator;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Floating "mod menu" download overlay that stays visible over any app (even when NEXUS OS is closed
 * in the background). Stays muted grey while idle and lights up with vibrant color + badge count
 * as soon as any video or audio stream is detected. Tapping it opens a panel listing every detected
 * item with title, quality, details, weight (file size), and duration so users can choose what to download.
 */
public class FloatingDownloadService extends Service {
    private static final String TAG = "FloatingDL";
    static final String CHANNEL_ID = "floating_dl_channel";
    static final int NOTIF_ID = 3901;

    static final String ACTION_START = "me.champdev.weblock.float.START";
    static final String ACTION_STOP = "me.champdev.weblock.float.STOP";
    static final String ACTION_OPEN_MENU = "me.champdev.weblock.float.OPEN_MENU";
    static final String ACTION_TOGGLE = "me.champdev.weblock.float.TOGGLE";
    static final String PREF_ENABLED = "floating_dl_enabled";

    public static final class MediaCandidate {
        public final String url;
        public String title;
        public String quality;
        public String details;
        public String mimeType;
        public long sizeBytes;
        public long durationMs;
        public boolean isAudio;
        public boolean dash;
        public String headersJson;
        public long detectedAt;
        public boolean selected = true;

        public MediaCandidate(String url, String title, String quality, String details,
                              String mimeType, long sizeBytes, long durationMs,
                              boolean isAudio, boolean dash, String headersJson) {
            this.url = url == null ? "" : url.trim();
            this.title = (title == null || title.trim().isEmpty()) ? guessTitleFromUrl(this.url) : title.trim();
            this.quality = (quality == null || quality.trim().isEmpty()) ? (isAudio ? "Audio" : (dash ? "DASH" : (this.url.contains(".m3u8") ? "HLS" : "MP4"))) : quality.trim();
            this.details = details == null ? "" : details.trim();
            this.mimeType = mimeType == null ? "" : mimeType.trim();
            this.sizeBytes = Math.max(0L, sizeBytes);
            this.durationMs = Math.max(0L, durationMs);
            this.isAudio = isAudio;
            this.dash = dash;
            this.headersJson = headersJson == null ? "{}" : headersJson;
            this.detectedAt = System.currentTimeMillis();
        }
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final LinkedHashMap<String, MediaCandidate> DETECTED = new LinkedHashMap<>();
    private static volatile FloatingDownloadService live;
    private static final Pattern EXTINF_PAT = Pattern.compile("#EXTINF:([0-9]+(?:\\.[0-9]+)?)");
    private static final Pattern DASH_DUR_PAT = Pattern.compile("mediaPresentationDuration=\"PT(?:(\\d+)H)?(?:(\\d+)M)?(?:([0-9.]+)S)?\"", Pattern.CASE_INSENSITIVE);
    private static final Pattern RES_PAT = Pattern.compile("(2160|1440|1080|720|480|360)p", Pattern.CASE_INSENSITIVE);

    private WindowManager wm;
    private FrameLayout bubbleRoot;
    private FrameLayout bubbleCircle;
    private TextView badgeTv;
    private LinearLayout menuOverlay;
    private WindowManager.LayoutParams bubbleLp;
    private WindowManager.LayoutParams menuLp;
    private boolean menuOpen;
    private boolean wasActiveColor;

    public static boolean isRunning() {
        return live != null;
    }

    public static boolean isEnabledPref(Context ctx) {
        if (App.prefs != null) return App.prefs.getBoolean(PREF_ENABLED, false);
        return ctx != null && ctx.getSharedPreferences("fmhyplay", MODE_PRIVATE).getBoolean(PREF_ENABLED, false);
    }

    public static int detectedCount() {
        synchronized (DETECTED) { return DETECTED.size(); }
    }

    public static boolean canDraw(Context ctx) {
        return ctx != null && (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx));
    }

    /** Starts the floating button overlay; prompts for overlay permission if missing. */
    public static void startOrRequest(Context ctx) {
        if (ctx == null) return;
        if (!canDraw(ctx)) {
            if (ctx instanceof android.app.Activity) {
                new android.app.AlertDialog.Builder(ctx)
                    .setTitle("Permiso de superposición")
                    .setMessage("Para mantener el botón flotante de descargas sobre otras apps y en segundo plano, activa «Mostrar sobre otras apps» para NEXUS OS.")
                    .setPositiveButton("Activar permiso", (d, w) -> {
                        try {
                            Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:" + ctx.getPackageName()));
                            ctx.startActivity(i);
                        } catch (Throwable ignored) { }
                    })
                    .setNegativeButton(android.R.string.cancel, null)
                    .show();
            } else {
                try {
                    Intent i = new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + ctx.getPackageName()));
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(i);
                } catch (Throwable ignored) { }
            }
            return;
        }
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_ENABLED, true).apply();
        Intent i = new Intent(ctx, FloatingDownloadService.class).setAction(ACTION_START);
        try {
            ctx.startForegroundService(i);
        } catch (Throwable t) {
            Log.w(TAG, "startForegroundService failed", t);
        }
        NexusQuickWidgetProvider.refreshAll(ctx);
    }

    public static void stop(Context ctx) {
        if (ctx == null) return;
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_ENABLED, false).apply();
        try {
            ctx.stopService(new Intent(ctx, FloatingDownloadService.class));
        } catch (Throwable ignored) { }
        NexusQuickWidgetProvider.refreshAll(ctx);
    }

    public static void toggle(Context ctx) {
        if (isRunning()) stop(ctx); else startOrRequest(ctx);
    }

    /**
     * Reports a newly detected video or audio stream from WebActivity, Sniffer, PlayerActivity,
     * YouTube, or shared links. Probes file size / duration off the main thread and lights up
     * the floating button immediately if active.
     */
    public static void reportDetected(Context ctx, MediaCandidate c) {
        if (c == null || c.url.isEmpty()) return;
        if (!c.url.startsWith("http://") && !c.url.startsWith("https://")) return;
        if (Sniffer.isSegmentUrl(c.url) && !c.url.toLowerCase(Locale.ROOT).contains(".mp4")) return;

        final boolean isNew;
        synchronized (DETECTED) {
            MediaCandidate existing = DETECTED.get(c.url);
            if (existing != null) {
                if (!c.title.isEmpty() && existing.title.equals(guessTitleFromUrl(existing.url))) existing.title = c.title;
                if (c.sizeBytes > existing.sizeBytes) existing.sizeBytes = c.sizeBytes;
                if (c.durationMs > existing.durationMs) existing.durationMs = c.durationMs;
                if (!c.details.isEmpty()) existing.details = c.details;
                if (c.headersJson != null && c.headersJson.length() > existing.headersJson.length()) existing.headersJson = c.headersJson;
                isNew = false;
            } else {
                // Cap list at 25 most recent detections
                while (DETECTED.size() >= 25) {
                    String oldestKey = DETECTED.keySet().iterator().next();
                    DETECTED.remove(oldestKey);
                }
                DETECTED.put(c.url, c);
                isNew = true;
            }
        }
        MAIN.post(() -> {
            FloatingDownloadService s = live;
            if (s != null) {
                s.refreshBubbleState(isNew);
                s.updateNotification();
                if (s.menuOpen) s.renderMenuList();
            }
        });
        if (isNew && (c.sizeBytes <= 0L || c.durationMs <= 0L)) {
            probeMetadataAsync(c);
        }
    }

    /** Convenience overload used by Sniffer / WebActivity / PlayerActivity. */
    public static void reportUrl(Context ctx, String url, String title, boolean dash, boolean isAudio, String headersJson) {
        if (url == null || url.trim().isEmpty()) return;
        String host = hostOf(url);
        String mime = isAudio ? "audio/*" : (dash ? "application/dash+xml" : (url.toLowerCase(Locale.ROOT).contains(".m3u8") ? "application/x-mpegURL" : "video/mp4"));
        String qual = guessQualityFromUrl(url, isAudio, dash);
        String details = (isAudio ? "Audio" : (dash ? "DASH" : (url.toLowerCase(Locale.ROOT).contains(".m3u8") ? "HLS" : "Directo")))
            + (host.isEmpty() ? "" : (" · " + host));
        reportDetected(ctx, new MediaCandidate(url, title, qual, details, mime, 0L, 0L, isAudio, dash, headersJson));
    }

    private static void probeMetadataAsync(final MediaCandidate c) {
        App.io.execute(() -> {
            HttpURLConnection conn = null;
            try {
                String low = c.url.toLowerCase(Locale.ROOT);
                boolean isHls = low.contains(".m3u8");
                boolean isDash = c.dash || low.contains(".mpd");
                URL u = new URL(c.url);
                conn = (HttpURLConnection) u.openConnection();
                conn.setRequestMethod((isHls || isDash) ? "GET" : "HEAD");
                conn.setConnectTimeout(6000);
                conn.setReadTimeout(6000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36");
                try {
                    org.json.JSONObject h = new org.json.JSONObject(c.headersJson);
                    java.util.Iterator<String> it = h.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        String v = h.optString(k, "");
                        if (!v.isEmpty()) conn.setRequestProperty(k, v);
                    }
                } catch (Throwable ignored) { }

                long len = conn.getContentLengthLong();
                String ct = conn.getContentType();
                if (ct != null && !ct.isEmpty()) c.mimeType = ct.split(";")[0].trim();
                if (len > 0L && !isHls && !isDash) {
                    c.sizeBytes = len;
                }
                if (isHls || isDash) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream()));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    int lines = 0;
                    while ((line = br.readLine()) != null && lines < 800 && sb.length() < 96_000) {
                        sb.append(line).append('\n');
                        lines++;
                    }
                    br.close();
                    String body = sb.toString();
                    if (isHls) {
                        double totalSec = 0;
                        Matcher em = EXTINF_PAT.matcher(body);
                        while (em.find()) {
                            try { totalSec += Double.parseDouble(em.group(1)); } catch (Throwable ignored) { }
                        }
                        if (totalSec > 0) c.durationMs = (long) (totalSec * 1000.0);
                        // Extract best resolution & estimate weight from BANDWIDTH * duration
                        Matcher rm = Pattern.compile("RESOLUTION=\\d+x(\\d+)", Pattern.CASE_INSENSITIVE).matcher(body);
                        int maxH = 0;
                        while (rm.find()) {
                            try { maxH = Math.max(maxH, Integer.parseInt(rm.group(1))); } catch (Throwable ignored) { }
                        }
                        if (maxH > 0) c.quality = maxH + "p HD";
                        Matcher bm = Pattern.compile("BANDWIDTH=(\\d+)", Pattern.CASE_INSENSITIVE).matcher(body);
                        long maxBw = 0;
                        while (bm.find()) {
                            try { maxBw = Math.max(maxBw, Long.parseLong(bm.group(1))); } catch (Throwable ignored) { }
                        }
                        if (maxBw > 0 && c.durationMs > 0 && c.sizeBytes <= 0) {
                            c.sizeBytes = (long) ((maxBw / 8.0) * (c.durationMs / 1000.0));
                        }
                    } else {
                        Matcher dm = DASH_DUR_PAT.matcher(body);
                        if (dm.find()) {
                            double hh = dm.group(1) != null ? Double.parseDouble(dm.group(1)) : 0;
                            double mm = dm.group(2) != null ? Double.parseDouble(dm.group(2)) : 0;
                            double ss = dm.group(3) != null ? Double.parseDouble(dm.group(3)) : 0;
                            c.durationMs = (long) ((hh * 3600 + mm * 60 + ss) * 1000.0);
                        }
                    }
                }
                if (c.sizeBytes > 0 && c.mimeType != null && !c.mimeType.isEmpty()) {
                    String host = hostOf(c.url);
                    c.details = c.mimeType + (host.isEmpty() ? "" : (" · " + host));
                }
                MAIN.post(() -> {
                    FloatingDownloadService s = live;
                    if (s != null && s.menuOpen) s.renderMenuList();
                });
            } catch (Throwable ignored) {
            } finally {
                if (conn != null) try { conn.disconnect(); } catch (Throwable ignored) { }
            }
        });
    }

    @Override public void onCreate() {
        super.onCreate();
        live = this;
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        createChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            if (App.prefs != null) App.prefs.edit().putBoolean(PREF_ENABLED, false).apply();
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
            NexusQuickWidgetProvider.refreshAll(this);
            return START_NOT_STICKY;
        }
        if (ACTION_TOGGLE.equals(action)) {
            toggle(this);
            return START_NOT_STICKY;
        }

        Notification n = buildNotification();
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (Throwable t) {
            Log.w(TAG, "startForeground failed", t);
        }

        if (!canDraw(this)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        ensureBubbleShown();
        if (ACTION_OPEN_MENU.equals(action)) {
            openMenu();
        }
        return START_STICKY;
    }

    @Override public void onDestroy() {
        closeMenu();
        removeBubble();
        live = null;
        NexusQuickWidgetProvider.refreshAll(this);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Botón flotante de descargas", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Mantiene activo el menú flotante para detectar y descargar videos o audio");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        int count = detectedCount();
        Intent openMenuIntent = new Intent(this, FloatingDownloadService.class).setAction(ACTION_OPEN_MENU);
        PendingIntent openPi = PendingIntent.getService(this, 10, openMenuIntent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent stopIntent = new Intent(this, FloatingDownloadService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 11, stopIntent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent appPiIntent = new Intent(this, Home.class);
        PendingIntent appPi = PendingIntent.getActivity(this, 12, appPiIntent,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        String title = count > 0
            ? ("NEXUS Flotante · " + count + (count == 1 ? " medio listo" : " medios listos"))
            : "NEXUS Flotante activo";
        String text = count > 0
            ? "Toca la burbuja azul o «Abrir menú» para elegir calidad y descargar"
            : "En espera (gris) · se iluminará al detectar video o audio";

        return new Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setColor(count > 0 ? 0xFF0EA5E9 : 0xFF64748B)
            .setSubText("NEXUS OS")
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(appPi)
            .addAction(new Notification.Action.Builder(null, "Abrir menú", openPi).build())
            .addAction(new Notification.Action.Builder(null, "Ocultar", stopPi).build())
            .build();
    }

    private void updateNotification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) nm.notify(NOTIF_ID, buildNotification());
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void ensureBubbleShown() {
        if (bubbleRoot != null || wm == null) return;
        int size = dp(58);
        bubbleRoot = new FrameLayout(this);
        bubbleCircle = new FrameLayout(this);
        bubbleCircle.setElevation(dp(8));

        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_download);
        icon.setColorFilter(Color.WHITE);
        FrameLayout.LayoutParams iLp = new FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER);
        bubbleCircle.addView(icon, iLp);

        FrameLayout.LayoutParams cLp = new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER);
        bubbleRoot.addView(bubbleCircle, cLp);

        badgeTv = new TextView(this);
        badgeTv.setTextColor(Color.WHITE);
        badgeTv.setTextSize(10f);
        badgeTv.setTypeface(null, Typeface.BOLD);
        badgeTv.setGravity(Gravity.CENTER);
        GradientDrawable bBg = new GradientDrawable();
        bBg.setShape(GradientDrawable.OVAL);
        bBg.setColor(0xFFEF4444);
        bBg.setStroke(dp(1.5f), Color.WHITE);
        badgeTv.setBackground(bBg);
        badgeTv.setVisibility(View.GONE);
        FrameLayout.LayoutParams bLp = new FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP | Gravity.END);
        bubbleRoot.addView(badgeTv, bLp);

        bubbleRoot.setContentDescription("Botón flotante de descargas NEXUS OS");

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
        bubbleLp = new WindowManager.LayoutParams(
            size, size, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
        bubbleLp.gravity = Gravity.TOP | Gravity.START;
        bubbleLp.x = getResources().getDisplayMetrics().widthPixels - size - dp(8);
        bubbleLp.y = (int) (getResources().getDisplayMetrics().heightPixels * 0.45f);

        bubbleRoot.setOnTouchListener(new View.OnTouchListener() {
            int initX, initY;
            float downRawX, downRawY;
            boolean moved;

            @Override public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        initX = bubbleLp.x;
                        initY = bubbleLp.y;
                        downRawX = ev.getRawX();
                        downRawY = ev.getRawY();
                        moved = false;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = ev.getRawX() - downRawX;
                        float dy = ev.getRawY() - downRawY;
                        if (Math.hypot(dx, dy) > dp(8)) moved = true;
                        bubbleLp.x = initX + Math.round(dx);
                        bubbleLp.y = Math.max(dp(24), Math.min(getResources().getDisplayMetrics().heightPixels - dp(80), initY + Math.round(dy)));
                        try { wm.updateViewLayout(bubbleRoot, bubbleLp); } catch (Throwable ignored) { }
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (!moved) {
                            if (menuOpen) closeMenu(); else openMenu();
                        } else {
                            // Snap to closest horizontal edge
                            int screenW = getResources().getDisplayMetrics().widthPixels;
                            int targetX = (bubbleLp.x + size / 2 < screenW / 2) ? dp(6) : (screenW - size - dp(6));
                            ValueAnimator anim = ValueAnimator.ofInt(bubbleLp.x, targetX);
                            anim.setDuration(180);
                            anim.addUpdateListener(a -> {
                                bubbleLp.x = (int) a.getAnimatedValue();
                                try { wm.updateViewLayout(bubbleRoot, bubbleLp); } catch (Throwable ignored) { }
                            });
                            anim.start();
                        }
                        return true;
                }
                return false;
            }
        });

        try {
            wm.addView(bubbleRoot, bubbleLp);
            refreshBubbleState(false);
        } catch (Throwable t) {
            Log.w(TAG, "addView bubble failed", t);
        }
    }

    private void refreshBubbleState(boolean pulse) {
        if (bubbleCircle == null) return;
        int count = detectedCount();
        boolean active = count > 0;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        if (active) {
            // Vibrant NEXUS blue/cyan gradient when audio or video is detected
            bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0xFF06B6D4, 0xFF2563EB});
            bg.setShape(GradientDrawable.OVAL);
            bg.setStroke(dp(2), 0xB3FFFFFF);
        } else {
            // Muted grey circular style when idle (inspired by user reference image)
            bg.setColor(0xE68A8E96);
            bg.setStroke(dp(1.5f), 0x55FFFFFF);
        }
        bubbleCircle.setBackground(bg);
        if (badgeTv != null) {
            badgeTv.setVisibility(active ? View.VISIBLE : View.GONE);
            badgeTv.setText(count > 99 ? "99+" : String.valueOf(count));
        }
        if (pulse || (active && !wasActiveColor)) {
            bubbleCircle.animate().scaleX(1.22f).scaleY(1.22f).setDuration(130)
                .withEndAction(() -> bubbleCircle.animate().scaleX(1f).scaleY(1f).setDuration(130).start())
                .start();
        }
        wasActiveColor = active;
    }

    private void removeBubble() {
        if (bubbleRoot != null && wm != null) {
            try { wm.removeView(bubbleRoot); } catch (Throwable ignored) { }
            bubbleRoot = null;
        }
    }

    private void openMenu() {
        if (menuOpen || wm == null) return;
        menuOpen = true;
        menuOverlay = new LinearLayout(this);
        menuOverlay.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable panelBg = new GradientDrawable();
        panelBg.setColor(0xF50B1220);
        panelBg.setCornerRadius(dp(20));
        panelBg.setStroke(dp(1.2f), 0x6638BDF8);
        menuOverlay.setBackground(panelBg);
        menuOverlay.setElevation(dp(16));
        int p = dp(14);
        menuOverlay.setPadding(p, p, p, p);

        renderMenuList();

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            : WindowManager.LayoutParams.TYPE_PHONE;
        int w = Math.min(dp(360), getResources().getDisplayMetrics().widthPixels - dp(24));
        int maxH = Math.min(dp(500), (int) (getResources().getDisplayMetrics().heightPixels * 0.72f));
        menuLp = new WindowManager.LayoutParams(
            w, maxH, type,
            WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT);
        menuLp.dimAmount = 0.45f;
        menuLp.gravity = Gravity.CENTER;

        try {
            wm.addView(menuOverlay, menuLp);
        } catch (Throwable t) {
            Log.w(TAG, "addView menu failed", t);
            menuOpen = false;
            menuOverlay = null;
        }
    }

    private void closeMenu() {
        menuOpen = false;
        if (menuOverlay != null && wm != null) {
            try { wm.removeView(menuOverlay); } catch (Throwable ignored) { }
            menuOverlay = null;
        }
    }

    private void renderMenuList() {
        if (menuOverlay == null) return;
        menuOverlay.removeAllViews();

        final List<MediaCandidate> snapshot;
        synchronized (DETECTED) {
            snapshot = new ArrayList<>(DETECTED.values());
        }

        // Header
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView dot = new TextView(this);
        dot.setText("●");
        dot.setTextColor(snapshot.isEmpty() ? 0xFF94A3B8 : 0xFF22D3EE);
        dot.setTextSize(14f);
        head.addView(dot);

        TextView title = new TextView(this);
        title.setText("  Descargador Flotante");
        title.setTextColor(Color.WHITE);
        title.setTextSize(15.5f);
        title.setTypeface(null, Typeface.BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView countPill = new TextView(this);
        countPill.setText(snapshot.isEmpty() ? "En espera" : (snapshot.size() + " detect."));
        countPill.setTextColor(snapshot.isEmpty() ? 0xFFCBD5E1 : Color.WHITE);
        countPill.setTextSize(11f);
        countPill.setTypeface(null, Typeface.BOLD);
        GradientDrawable cpBg = new GradientDrawable();
        cpBg.setColor(snapshot.isEmpty() ? 0x3364748B : 0xFF0284C7);
        cpBg.setCornerRadius(dp(10));
        countPill.setBackground(cpBg);
        countPill.setPadding(dp(8), dp(4), dp(8), dp(4));
        head.addView(countPill);

        TextView closeX = new TextView(this);
        closeX.setText("✕");
        closeX.setTextColor(0xFFCBD5E1);
        closeX.setTextSize(16f);
        closeX.setGravity(Gravity.CENTER);
        closeX.setMinimumWidth(dp(44));
        closeX.setMinimumHeight(dp(44));
        closeX.setContentDescription("Cerrar menú flotante");
        closeX.setOnClickListener(v -> closeMenu());
        head.addView(closeX);
        menuOverlay.addView(head);

        // Quick tools strip: Paste clipboard link, Clear list, Open NEXUS OS
        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-1, -2);
        tLp.setMargins(0, dp(6), 0, dp(8));
        tools.setLayoutParams(tLp);
        tools.addView(miniBtn("Pegar enlace", 0xFF1E293B, 0xFF38BDF8, v -> analyzeClipboardLink()), new LinearLayout.LayoutParams(0, dp(36), 1f));
        View g1 = new View(this);
        tools.addView(g1, new LinearLayout.LayoutParams(dp(6), 1));
        tools.addView(miniBtn("Limpiar", 0xFF1E293B, 0xFFF87171, v -> {
            synchronized (DETECTED) { DETECTED.clear(); }
            refreshBubbleState(false);
            updateNotification();
            renderMenuList();
        }), new LinearLayout.LayoutParams(0, dp(36), 1f));
        View g2 = new View(this);
        tools.addView(g2, new LinearLayout.LayoutParams(dp(6), 1));
        tools.addView(miniBtn("Abrir App", 0xFF1E293B, Color.WHITE, v -> {
            closeMenu();
            Intent i = new Intent(this, Home.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }), new LinearLayout.LayoutParams(0, dp(36), 1f));
        menuOverlay.addView(tools);

        // Scrollable list
        ScrollView sv = new ScrollView(this);
        LinearLayout listCol = new LinearLayout(this);
        listCol.setOrientation(LinearLayout.VERTICAL);

        if (snapshot.isEmpty()) {
            LinearLayout empty = new LinearLayout(this);
            empty.setOrientation(LinearLayout.VERTICAL);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(36), dp(16), dp(36));
            TextView et = new TextView(this);
            et.setText("Sin medios detectados aún");
            et.setTextColor(Color.WHITE);
            et.setTextSize(14f);
            et.setTypeface(null, Typeface.BOLD);
            et.setGravity(Gravity.CENTER);
            empty.addView(et);
            TextView es = new TextView(this);
            es.setText("Reproduce un video/audio en NEXUS OS o pega un enlace directo (.mp4, .m3u8, .mpd, .mp3).\nEl botón flotante cambiará de gris a azul al detectar contenido.");
            es.setTextColor(0xFF94A3B8);
            es.setTextSize(12f);
            es.setGravity(Gravity.CENTER);
            es.setPadding(0, dp(8), 0, 0);
            empty.addView(es);
            listCol.addView(empty);
        } else {
            for (final MediaCandidate mc : snapshot) {
                listCol.addView(candidateCard(mc));
            }
        }
        sv.addView(listCol);
        menuOverlay.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Footer
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fLp = new LinearLayout.LayoutParams(-1, -2);
        fLp.topMargin = dp(10);
        foot.setLayoutParams(fLp);

        int selCount = 0;
        for (MediaCandidate m : snapshot) if (m.selected) selCount++;
        final int finalSel = selCount;

        TextView dlSelBtn = miniBtn(
            finalSel > 0 ? ("Descargar selec. (" + finalSel + ")") : "Descargar seleccionados",
            finalSel > 0 ? 0xFF0284C7 : 0xFF334155,
            Color.WHITE,
            v -> {
                if (finalSel == 0) {
                    Toast.makeText(this, "Selecciona al menos un medio", Toast.LENGTH_SHORT).show();
                    return;
                }
                int started = 0;
                for (MediaCandidate m : snapshot) {
                    if (m.selected) {
                        enqueueCandidate(m);
                        started++;
                    }
                }
                Toast.makeText(this, "✓ " + started + (started == 1 ? " descarga iniciada" : " descargas iniciadas"), Toast.LENGTH_SHORT).show();
                closeMenu();
            });
        foot.addView(dlSelBtn, new LinearLayout.LayoutParams(0, dp(42), 1.4f));

        View fg = new View(this);
        foot.addView(fg, new LinearLayout.LayoutParams(dp(8), 1));

        TextView hideBtn = miniBtn("Ocultar", 0xFF1E293B, 0xFFCBD5E1, v -> {
            closeMenu();
            stop(this);
        });
        foot.addView(hideBtn, new LinearLayout.LayoutParams(0, dp(42), 0.8f));
        menuOverlay.addView(foot);
    }

    private View candidateCard(final MediaCandidate mc) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFF141E33);
        bg.setCornerRadius(dp(12));
        bg.setStroke(dp(1), mc.selected ? 0x9938BDF8 : 0x22FFFFFF);
        card.setBackground(bg);
        int pad = dp(10);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        card.setLayoutParams(lp);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);

        CheckBox cb = new CheckBox(this);
        cb.setChecked(mc.selected);
        cb.setButtonTintList(android.content.res.ColorStateList.valueOf(0xFF38BDF8));
        cb.setOnCheckedChangeListener((buttonView, isChecked) -> {
            mc.selected = isChecked;
            renderMenuList();
        });
        top.addView(cb);

        TextView title = new TextView(this);
        title.setText(mc.title);
        title.setTextColor(Color.WHITE);
        title.setTextSize(13f);
        title.setTypeface(null, Typeface.BOLD);
        title.setMaxLines(2);
        title.setEllipsize(TextUtils.TruncateAt.END);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView qBadge = new TextView(this);
        qBadge.setText(mc.quality);
        qBadge.setTextColor(Color.WHITE);
        qBadge.setTextSize(10.5f);
        qBadge.setTypeface(null, Typeface.BOLD);
        GradientDrawable qb = new GradientDrawable();
        qb.setColor(mc.isAudio ? 0xFF059669 : (mc.dash ? 0xFFD97706 : 0xFF0284C7));
        qb.setCornerRadius(dp(6));
        qBadge.setBackground(qb);
        qBadge.setPadding(dp(7), dp(3), dp(7), dp(3));
        top.addView(qBadge);
        card.addView(top);

        // Weight, duration & format details
        String weight = mc.sizeBytes > 0L ? Formatter.formatShortFileSize(this, mc.sizeBytes) : "Peso: auto";
        String dur = mc.durationMs > 0L ? formatDuration(mc.durationMs) : "Duración: auto";
        String typeLabel = mc.isAudio ? "AUDIO" : (mc.dash ? "DASH" : (mc.url.toLowerCase(Locale.ROOT).contains(".m3u8") ? "HLS" : "VIDEO"));
        TextView meta = new TextView(this);
        meta.setText(typeLabel + " · " + weight + " · " + dur + (mc.details.isEmpty() ? "" : ("\n" + mc.details)));
        meta.setTextColor(0xFF94A3B8);
        meta.setTextSize(11f);
        meta.setPadding(dp(34), dp(2), 0, dp(6));
        card.addView(meta);

        LinearLayout bot = new LinearLayout(this);
        bot.setGravity(Gravity.END);
        TextView dlOne = miniBtn("⬇ Descargar", 0xFF0EA5E9, Color.WHITE, v -> {
            enqueueCandidate(mc);
            Toast.makeText(this, "✓ Descargando: " + mc.title, Toast.LENGTH_SHORT).show();
        });
        bot.addView(dlOne, new LinearLayout.LayoutParams(dp(116), dp(34)));
        card.addView(bot);

        return card;
    }

    private void enqueueCandidate(final MediaCandidate mc) {
        App.io.execute(() -> {
            try {
                boolean isHlsOrDash = mc.dash || mc.url.toLowerCase(Locale.ROOT).contains(".m3u8");
                if (isHlsOrDash) {
                    Downloads.Plan plan = Downloads.plan(mc.url, mc.headersJson, mc.dash);
                    Downloads.enqueue(mc.url, mc.headersJson, mc.title, mc.dash, plan);
                } else {
                    Downloads.Plan plan = new Downloads.Plan();
                    plan.total = mc.sizeBytes;
                    plan.kind = "file";
                    plan.audioOnly = mc.isAudio;
                    plan.ext = mc.isAudio ? "m4a" : "mp4";
                    Downloads.enqueue(mc.url, mc.headersJson, mc.title, false, plan);
                }
            } catch (Throwable t) {
                Log.w(TAG, "enqueueCandidate failed", t);
            }
        });
    }

    private void analyzeClipboardLink() {
        try {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm == null || !cm.hasPrimaryClip()) {
                Toast.makeText(this, "No hay enlace en el portapapeles", Toast.LENGTH_SHORT).show();
                return;
            }
            ClipData clip = cm.getPrimaryClip();
            CharSequence raw = (clip != null && clip.getItemCount() > 0) ? clip.getItemAt(0).coerceToText(this) : null;
            String txt = raw == null ? "" : raw.toString().trim();
            if (!txt.startsWith("http://") && !txt.startsWith("https://")) {
                Toast.makeText(this, "Copia una URL válida (http/https)", Toast.LENGTH_SHORT).show();
                return;
            }
            String low = txt.toLowerCase(Locale.ROOT);
            boolean isAudio = low.contains(".mp3") || low.contains(".m4a") || low.contains(".opus") || low.contains(".flac") || low.contains("audio");
            boolean isDash = low.contains(".mpd");
            reportUrl(this, txt, guessTitleFromUrl(txt), isDash, isAudio, "{}");
            Toast.makeText(this, "✓ Analizando enlace en menú flotante…", Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Toast.makeText(this, "Error leyendo portapapeles", Toast.LENGTH_SHORT).show();
        }
    }

    private TextView miniBtn(String label, int bgColor, int txtColor, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextColor(txtColor);
        tv.setTextSize(11.5f);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setGravity(Gravity.CENTER);
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(10));
        tv.setBackground(gd);
        tv.setOnClickListener(click);
        tv.setContentDescription(label);
        return tv;
    }

    static String formatDuration(long ms) {
        long totalSec = Math.max(0L, ms / 1000L);
        long h = totalSec / 3600L;
        long m = (totalSec % 3600L) / 60L;
        long s = totalSec % 60L;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
            : String.format(Locale.ROOT, "%02d:%02d", m, s);
    }

    static String guessQualityFromUrl(String url, boolean isAudio, boolean dash) {
        if (isAudio) return "Audio";
        Matcher m = RES_PAT.matcher(url == null ? "" : url);
        if (m.find()) return m.group(1) + "p";
        if (dash) return "DASH";
        if (url != null && url.toLowerCase(Locale.ROOT).contains(".m3u8")) return "HLS";
        return "HD / Auto";
    }

    static String guessTitleFromUrl(String url) {
        if (url == null || url.isEmpty()) return "Video detectado";
        try {
            Uri u = Uri.parse(url);
            String last = u.getLastPathSegment();
            if (last != null && !last.trim().isEmpty()) {
                last = last.replaceAll("(?i)\\.(m3u8|mpd|mp4|mkv|webm|mp3|m4a)$", "")
                    .replace('_', ' ').replace('-', ' ').trim();
                if (last.length() >= 3) return last;
            }
            if (u.getHost() != null) return u.getHost();
        } catch (Throwable ignored) { }
        return "Video detectado";
    }

    private static String hostOf(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h == null ? "" : h.replaceFirst("^www\\.", "");
        } catch (Throwable ignored) { return ""; }
    }
}
