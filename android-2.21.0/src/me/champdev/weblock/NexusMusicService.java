package me.champdev.weblock;

import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.webkit.CookieManager;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * Background Foreground Service for Lark-style music playback in NEXUS Player.
 * Powered by Media3 ExoPlayer (HTTP headers, redirects, cookies, M4A, MP3, Opus/WebM,
 * FLAC, HLS .m3u8, DASH .mpd & Icecast Radio) with automatic multi-candidate failover,
 * legacy MediaPlayer backup, LocalAudioFx (300% booster & 5-band EQ), A-B loop,
 * sleep timer, MediaSession lock-screen/Bluetooth controls, and Notification.MediaStyle.
 */
public class NexusMusicService extends Service {

    private static final String TAG = "NexusMusicService";
    static final String CHANNEL_ID = "nexus_music";
    static final int NOTIF_ID = 7741;

    static final String ACTION_START = "me.champdev.weblock.music.START";
    static final String ACTION_PLAY_PAUSE = "me.champdev.weblock.music.PLAY_PAUSE";
    static final String ACTION_NEXT = "me.champdev.weblock.music.NEXT";
    static final String ACTION_PREV = "me.champdev.weblock.music.PREV";
    static final String ACTION_STOP = "me.champdev.weblock.music.STOP";

    private static final String DEFAULT_UA =
        "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36";

    interface Listener {
        void onMusicStateChanged();
        void onMusicToast(String msg);
        void onFallbackExternalPlayer(NexusMusicEngine.MusicTrack track);
    }

    private static final CopyOnWriteArraySet<Listener> listeners = new CopyOnWriteArraySet<>();
    private static volatile NexusMusicService liveService;

    private static ExoPlayer exoPlayer;
    private static MediaPlayer fallbackPlayer;
    private static boolean usingFallbackMp = false;

    private static NexusMusicEngine.MusicTrack currentTrack;
    private static final List<NexusMusicEngine.AudioCandidate> activeCandidates = new ArrayList<>();
    private static int activeCandidateIndex = -1;
    private static int attachedAudioSessionId = 0;

    private static Bitmap currentArtwork;
    private static final List<NexusMusicEngine.MusicTrack> queue = Collections.synchronizedList(new ArrayList<>());
    private static int queueIndex = -1;
    private static boolean prepared = false;
    private static int repeatMode = 0; // 0=OFF, 1=ALL, 2=ONE
    private static boolean shuffle = false;
    private static float playbackSpeed = 1.0f;
    private static int abStartMs = -1;
    private static int abEndMs = -1;
    private static long sleepStopAtMs = 0L;
    private static final LocalAudioFx audioFx = new LocalAudioFx();

    private static MediaSession mediaSession;
    private static AudioManager audioManager;
    private static Object focusRequest; // AudioFocusRequest
    private static boolean pausedForTransientFocus = false;

    private static final Handler bgHandler = new Handler(Looper.getMainLooper());
    private static boolean bgLoopRunning = false;
    private static final Runnable bgTicker = new Runnable() {
        @Override public void run() {
            if (currentTrack == null) {
                bgLoopRunning = false;
                return;
            }
            if (prepared) {
                try {
                    int pos = currentPosMs();
                    if (abStartMs >= 0 && abEndMs > abStartMs && pos >= abEndMs) {
                        seekToMs(abStartMs);
                    }
                    if (sleepStopAtMs > 0L && System.currentTimeMillis() >= sleepStopAtMs) {
                        sleepStopAtMs = 0L;
                        if (isPlaying()) {
                            pauseInternal(null);
                        }
                        notifyToast("⏱ Temporizador finalizado: audio pausado");
                        notifyChanged();
                    }
                } catch (Throwable ignored) { }
            }
            if (bgLoopRunning) bgHandler.postDelayed(this, 500);
        }
    };

    private BroadcastReceiver noisyReceiver;

    private static final AudioManager.OnAudioFocusChangeListener focusListener = focusChange -> {
        if (focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT
            || focusChange == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) {
            if (isPlaying()) {
                pausedForTransientFocus = true;
                pauseInternal(true);
            }
        } else if (focusChange == AudioManager.AUDIOFOCUS_LOSS) {
            pausedForTransientFocus = false;
            if (isPlaying()) pauseInternal(true);
        } else if (focusChange == AudioManager.AUDIOFOCUS_GAIN) {
            if (pausedForTransientFocus) {
                pausedForTransientFocus = false;
                resumeInternal(null);
            }
        }
    };

    static void addListener(Listener l) {
        if (l != null) listeners.add(l);
    }

    static void removeListener(Listener l) {
        if (l != null) listeners.remove(l);
    }

    private static void notifyChanged() {
        bgHandler.post(() -> {
            for (Listener l : listeners) {
                try { l.onMusicStateChanged(); } catch (Throwable ignored) { }
            }
        });
    }

    private static void notifyToast(String msg) {
        bgHandler.post(() -> {
            if (!listeners.isEmpty()) {
                for (Listener l : listeners) {
                    try { l.onMusicToast(msg); } catch (Throwable ignored) { }
                }
            }
        });
    }

    private static void ensureBgLoop() {
        if (!bgLoopRunning && currentTrack != null) {
            bgLoopRunning = true;
            bgHandler.removeCallbacks(bgTicker);
            bgHandler.postDelayed(bgTicker, 500);
        }
    }

    private static void stopBgLoop() {
        bgLoopRunning = false;
        bgHandler.removeCallbacks(bgTicker);
    }

    // ---- Static State Accessors ----

    static NexusMusicEngine.MusicTrack currentTrack() { return currentTrack; }
    static boolean isPrepared() { return prepared; }
    static boolean isLiveStream() {
        if (currentTrack != null && currentTrack.isLive) return true;
        try {
            return exoPlayer != null && prepared && exoPlayer.isCurrentMediaItemLive();
        } catch (Throwable ignored) {
            return false;
        }
    }
    static List<NexusMusicEngine.AudioCandidate> activeCandidates() {
        synchronized (activeCandidates) { return new ArrayList<>(activeCandidates); }
    }
    static int activeCandidateIndex() { return activeCandidateIndex; }

    static boolean isPlaying() {
        try {
            if (!prepared) return false;
            if (usingFallbackMp) return fallbackPlayer != null && fallbackPlayer.isPlaying();
            return exoPlayer != null && exoPlayer.isPlaying();
        } catch (Throwable ignored) { return false; }
    }

    static int currentPosMs() {
        try {
            if (!prepared) return 0;
            if (usingFallbackMp) return fallbackPlayer != null ? Math.max(0, fallbackPlayer.getCurrentPosition()) : 0;
            return exoPlayer != null ? (int) Math.max(0L, exoPlayer.getCurrentPosition()) : 0;
        } catch (Throwable ignored) { return 0; }
    }

    static int durationMs() {
        try {
            if (!prepared || isLiveStream()) return 0;
            if (usingFallbackMp) return fallbackPlayer != null ? Math.max(0, fallbackPlayer.getDuration()) : 0;
            long d = exoPlayer != null ? exoPlayer.getDuration() : C.TIME_UNSET;
            return (d == C.TIME_UNSET || d < 0L) ? 0 : (int) d;
        } catch (Throwable ignored) { return 0; }
    }

    static LocalAudioFx audioFx() { return audioFx; }
    static List<NexusMusicEngine.MusicTrack> queue() {
        synchronized (queue) { return new ArrayList<>(queue); }
    }
    static int queueIndex() { return queueIndex; }
    static int repeatMode() { return repeatMode; }
    static boolean isShuffle() { return shuffle; }
    static float playbackSpeed() { return playbackSpeed; }
    static int abStartMs() { return abStartMs; }
    static int abEndMs() { return abEndMs; }
    static long sleepRemainingMs() {
        return sleepStopAtMs <= 0L ? 0L : Math.max(0L, sleepStopAtMs - System.currentTimeMillis());
    }
    static Bitmap currentArtwork() { return currentArtwork; }

    static void setSleepTimerMinutes(int mins) {
        if (mins <= 0) {
            sleepStopAtMs = 0L;
            notifyToast("Temporizador desactivado");
        } else {
            sleepStopAtMs = System.currentTimeMillis() + mins * 60_000L;
            notifyToast("⏱ Audio se pausará en " + mins + " minutos");
        }
        notifyChanged();
    }

    static void cycleRepeatMode() {
        repeatMode = (repeatMode + 1) % 3;
        notifyToast(repeatMode == 2 ? "🔂 Repetir canción" : repeatMode == 1 ? "🔁 Repetir cola" : "Repetir desactivado");
        notifyChanged();
    }

    static void toggleShuffle() {
        shuffle = !shuffle;
        notifyToast(shuffle ? "🔀 Aleatorio activado" : "Orden secuencial");
        notifyChanged();
    }

    static void cycleAbLoopPoint() {
        if (!prepared || isLiveStream()) return;
        int pos = currentPosMs();
        if (abStartMs < 0) {
            abStartMs = pos;
            abEndMs = -1;
            notifyToast("Punto A fijado en " + NearbyMediaIndexer.formatDuration(pos) + " · toca otra vez para B");
        } else if (abEndMs < 0) {
            if (pos > abStartMs + 500) {
                abEndMs = pos;
                notifyToast("🔁 Bucle A-B activo: " + NearbyMediaIndexer.formatDuration(abStartMs) + " – " + NearbyMediaIndexer.formatDuration(abEndMs));
            } else {
                abStartMs = -1;
                notifyToast("Punto B debe ir después de A");
            }
        } else {
            abStartMs = -1;
            abEndMs = -1;
            notifyToast("Bucle A-B desactivado");
        }
        notifyChanged();
    }

    static void setPlaybackSpeed(float spd) {
        playbackSpeed = Math.max(0.5f, Math.min(2.0f, spd));
        if (prepared) {
            try {
                if (usingFallbackMp && fallbackPlayer != null && Build.VERSION.SDK_INT >= 23) {
                    boolean wasPlaying = fallbackPlayer.isPlaying();
                    android.media.PlaybackParams pp = fallbackPlayer.getPlaybackParams();
                    pp.setSpeed(playbackSpeed);
                    fallbackPlayer.setPlaybackParams(pp);
                    if (!wasPlaying && fallbackPlayer.isPlaying()) fallbackPlayer.pause();
                } else if (exoPlayer != null) {
                    exoPlayer.setPlaybackParameters(new PlaybackParameters(playbackSpeed));
                }
            } catch (Throwable ignored) { }
        }
        updateSessionState();
        notifyToast(String.format(Locale.US, "Velocidad: %.2gx", playbackSpeed));
        notifyChanged();
    }

    static void seekToMs(int ms) {
        if (!prepared || isLiveStream()) return;
        try {
            int clamped = Math.max(0, ms);
            if (usingFallbackMp && fallbackPlayer != null) {
                fallbackPlayer.seekTo(clamped);
            } else if (exoPlayer != null) {
                exoPlayer.seekTo(clamped);
            }
            updateSessionState();
            notifyChanged();
        } catch (Throwable ignored) { }
    }

    /** Switches live playback to another resolved AudioCandidate for the active song. */
    static void switchCandidate(Context ctx, int idx) {
        if (ctx == null || currentTrack == null) return;
        NexusMusicEngine.AudioCandidate chosen;
        synchronized (activeCandidates) {
            if (idx < 0 || idx >= activeCandidates.size()) return;
            activeCandidateIndex = idx;
            chosen = activeCandidates.get(idx);
        }
        Context appCtx = ctx.getApplicationContext();
        applyCandidateToTrack(currentTrack, chosen);
        notifyToast("🔀 Fuente: " + (chosen.sourceLabel.isEmpty() ? chosen.ext.toUpperCase(Locale.ROOT) : chosen.sourceLabel));
        startCandidatePlayback(appCtx, currentTrack, idx, true);
    }

    // ---- Transport Commands ----

    static void playTrack(Context ctx, NexusMusicEngine.MusicTrack t, List<NexusMusicEngine.MusicTrack> newQueue, int idx) {
        if (ctx == null || t == null) return;
        Context appCtx = ctx.getApplicationContext();
        WeakReference<Activity> actRef = (ctx instanceof Activity) ? new WeakReference<>((Activity) ctx) : null;

        if (currentTrack != null && LocalMediaMeta.safeTrackKey(currentTrack).equals(LocalMediaMeta.safeTrackKey(t))
            && prepared && (exoPlayer != null || fallbackPlayer != null)) {
            togglePlayPause(appCtx);
            return;
        }
        synchronized (queue) {
            queue.clear();
            if (newQueue != null) queue.addAll(newQueue);
            else queue.add(t);
        }
        queueIndex = Math.max(0, idx);
        currentTrack = t;
        synchronized (activeCandidates) {
            activeCandidates.clear();
            activeCandidateIndex = -1;
        }
        currentArtwork = null;
        prepared = false;
        abStartMs = -1;
        abEndMs = -1;
        releasePlayerInternal();
        ensureBgLoop();
        notifyToast("Preparando audio: " + t.title + "…");
        notifyChanged();
        startOrUpdateService(appCtx);

        // Background metadata/lyrics/cover auto-enrichment
        OnlineMediaMeta.enrichTrackInBackground(appCtx, t, () -> {
            refreshArtworkAsync(appCtx, currentTrack);
            notifyChanged();
        });
        refreshArtworkAsync(appCtx, t);

        final String tapKey = LocalMediaMeta.safeTrackKey(t);
        App.io.execute(() -> {
            Activity hostAct = actRef != null ? actRef.get() : null;
            List<NexusMusicEngine.AudioCandidate> candidates = NexusMusicEngine.resolveAudioCandidates(t, hostAct);
            bgHandler.post(() -> {
                if (currentTrack == null || !LocalMediaMeta.safeTrackKey(currentTrack).equals(tapKey)) {
                    return; // superseded by newer user tap
                }
                if (candidates == null || candidates.isEmpty()) {
                    notifyToast("No se pudo obtener el audio directo; prueba otro resultado.");
                    notifyChanged();
                    return;
                }
                synchronized (activeCandidates) {
                    activeCandidates.clear();
                    activeCandidates.addAll(candidates);
                    activeCandidateIndex = 0;
                }
                startCandidatePlayback(appCtx, t, 0, true);
            });
        });
    }

    static void togglePlayPause(Context ctx) {
        if (!prepared || (exoPlayer == null && fallbackPlayer == null)) return;
        if (isPlaying()) {
            pauseInternal(ctx);
        } else {
            resumeInternal(ctx);
        }
    }

    private static void pauseInternal(boolean keepNotification) {
        pauseInternal((Context) null);
    }

    private static void pauseInternal(Context ctx) {
        if (prepared) {
            try {
                if (usingFallbackMp && fallbackPlayer != null && fallbackPlayer.isPlaying()) {
                    fallbackPlayer.pause();
                } else if (exoPlayer != null && exoPlayer.isPlaying()) {
                    exoPlayer.pause();
                }
            } catch (Throwable ignored) { }
        }
        AppAudioEngine.setPlaybackActive("nexus_music", false);
        updateMediaSessionAndNotification(false);
        notifyChanged();
    }

    private static void resumeInternal(Context ctx) {
        if (prepared) {
            Context appCtx = ctx != null ? ctx.getApplicationContext() : App.app;
            requestAudioFocus(appCtx);
            AppAudioEngine.setPlaybackActive("nexus_music", true);
            try {
                if (usingFallbackMp && fallbackPlayer != null) {
                    fallbackPlayer.start();
                } else if (exoPlayer != null) {
                    exoPlayer.play();
                }
            } catch (Throwable ignored) { }
            startOrUpdateService(appCtx);
            updateMediaSessionAndNotification(true);
            notifyChanged();
        }
    }

    static void playPrev(Context ctx) {
        List<NexusMusicEngine.MusicTrack> snap = queue();
        if (snap.isEmpty()) return;
        if (queueIndex > 0 && queueIndex - 1 < snap.size()) {
            playTrack(ctx, snap.get(queueIndex - 1), snap, queueIndex - 1);
        } else if (repeatMode == 1) {
            int last = snap.size() - 1;
            playTrack(ctx, snap.get(last), snap, last);
        }
    }

    static void playNext(Context ctx, boolean manual) {
        List<NexusMusicEngine.MusicTrack> snap = queue();
        if (snap.isEmpty()) return;
        if (shuffle && snap.size() > 1) {
            int nextIdx;
            Random rng = new Random();
            do {
                nextIdx = rng.nextInt(snap.size());
            } while (nextIdx == queueIndex);
            playTrack(ctx, snap.get(nextIdx), snap, nextIdx);
        } else if (queueIndex + 1 < snap.size()) {
            playTrack(ctx, snap.get(queueIndex + 1), snap, queueIndex + 1);
        } else if (repeatMode == 1 || manual) {
            playTrack(ctx, snap.get(0), snap, 0);
        } else {
            AppAudioEngine.setPlaybackActive("nexus_music", false);
            updateMediaSessionAndNotification(false);
            notifyChanged();
        }
    }

    static void stopAndClear(Context ctx) {
        stopBgLoop();
        releasePlayerInternal();
        currentTrack = null;
        synchronized (activeCandidates) {
            activeCandidates.clear();
            activeCandidateIndex = -1;
        }
        currentArtwork = null;
        synchronized (queue) { queue.clear(); }
        queueIndex = -1;
        abStartMs = -1;
        abEndMs = -1;
        sleepStopAtMs = 0L;
        if (mediaSession != null) {
            try { mediaSession.setActive(false); } catch (Throwable ignored) { }
        }
        NexusMusicService svc = liveService;
        if (svc != null) {
            try { svc.stopForeground(Service.STOP_FOREGROUND_REMOVE); } catch (Throwable ignored) { }
            try { svc.stopSelf(); } catch (Throwable ignored) { }
        } else if (ctx != null) {
            try {
                NotificationManager nm = ctx.getSystemService(NotificationManager.class);
                if (nm != null) nm.cancel(NOTIF_ID);
            } catch (Throwable ignored) { }
        }
        notifyChanged();
    }

    static void refreshArtworkAsync(Context ctx, NexusMusicEngine.MusicTrack t) {
        if (ctx == null || t == null) return;
        final String k = LocalMediaMeta.safeTrackKey(t);
        App.io.execute(() -> {
            Bitmap bmp = LocalMediaMeta.loadCoverBitmap(ctx, t, t.localPath, 512);
            bgHandler.post(() -> {
                if (currentTrack != null && k.equals(LocalMediaMeta.safeTrackKey(currentTrack))) {
                    currentArtwork = bmp;
                    updateMediaSessionAndNotification(isPlaying());
                }
            });
        });
    }

    // ---- Media3 ExoPlayer + Failover Pipeline ----

    private static void applyCandidateToTrack(NexusMusicEngine.MusicTrack t, NexusMusicEngine.AudioCandidate cand) {
        if (t == null || cand == null) return;
        t.directAudioUrl = cand.url;
        if (!cand.ext.isEmpty()) t.directExt = cand.ext;
        if (!cand.headersJson.isEmpty()) t.headersJson = cand.headersJson;
    }

    private static void startCandidatePlayback(Context appCtx, NexusMusicEngine.MusicTrack t, int candIdx, boolean preferExo) {
        releasePlayerInternal();
        final NexusMusicEngine.AudioCandidate cand;
        synchronized (activeCandidates) {
            if (candIdx < 0 || candIdx >= activeCandidates.size()) {
                notifyToast("No se encontró ninguna fuente compatible para reproducir este audio.");
                notifyChanged();
                return;
            }
            activeCandidateIndex = candIdx;
            cand = activeCandidates.get(candIdx);
        }
        applyCandidateToTrack(t, cand);

        if (preferExo) {
            startExoAudioPlayer(appCtx, t, cand, candIdx);
        } else {
            startLegacyMediaPlayer(appCtx, t, cand, candIdx);
        }
    }

    private static void startExoAudioPlayer(Context appCtx, NexusMusicEngine.MusicTrack t,
                                            NexusMusicEngine.AudioCandidate cand, int candIdx) {
        usingFallbackMp = false;
        final String trackKey = LocalMediaMeta.safeTrackKey(t);
        try {
            requestAudioFocus(appCtx);
            AppAudioEngine.setPlaybackActive("nexus_music", true);

            Map<String, String> headers = NexusMusicEngine.parseHeadersMap(cand.headersJson);
            String ua = headers.containsKey("User-Agent") ? headers.get("User-Agent")
                : (headers.containsKey("user-agent") ? headers.get("user-agent") : "");
            if (ua == null || ua.isEmpty()) {
                try {
                    String defJson = YouTubeEngine.headersJsonForStreamUrl(cand.url, DEFAULT_UA);
                    ua = new org.json.JSONObject(defJson).optString("User-Agent", DEFAULT_UA);
                } catch (Throwable ignored) {
                    ua = DEFAULT_UA;
                }
            }
            final String resolvedUa = ua;
            if (YouTubeEngine.isNativeStreamUrl(cand.url)) {
                headers.remove("Cookie");
                headers.remove("cookie");
                headers.remove("Origin");
                headers.remove("origin");
                headers.remove("Referer");
                headers.remove("referer");
            }

            DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                .setUserAgent(resolvedUa)
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(NetSpeedGuard.connectTimeoutMs(9000))
                .setReadTimeoutMs(NetSpeedGuard.readTimeoutMs(18000))
                .setDefaultRequestProperties(headers);

            DataSource.Factory cookieWrappedHttp = new ResolvingDataSource.Factory(httpFactory, spec -> {
                String uri = spec.uri.toString();
                Map<String, String> extra = new java.util.HashMap<>();
                if (!YouTubeEngine.extractClientParam(uri).isEmpty()) {
                    try {
                        String cj = YouTubeEngine.headersJsonForStreamUrl(uri, resolvedUa);
                        String mua = new org.json.JSONObject(cj).optString("User-Agent", "");
                        if (!mua.isEmpty()) extra.put("User-Agent", mua);
                    } catch (Throwable ignored) { }
                }
                try {
                    if (!headers.containsKey("Cookie")
                        && !YouTubeEngine.isNativeAppUa(resolvedUa)
                        && YouTubeEngine.shouldSendWebCookiesForStream(uri, "{}")) {
                        String cookie = CookieManager.getInstance().getCookie(uri);
                        if (cookie != null && !cookie.isEmpty()) {
                            extra.put("Cookie", cookie);
                        }
                    }
                } catch (Throwable ignored) { }
                return extra.isEmpty() ? spec : spec.withAdditionalHeaders(extra);
            });
            DataSource.Factory dsFactory = new DefaultDataSource.Factory(appCtx, cookieWrappedHttp);

            DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
                .setBufferDurationsMs(1500, 15000, 600, 1200)
                .setPrioritizeTimeOverSizeThresholds(true)
                .build();

            DefaultRenderersFactory renderers = new DefaultRenderersFactory(appCtx)
                .setEnableDecoderFallback(true);

            ExoPlayer player = new ExoPlayer.Builder(appCtx, renderers)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(dsFactory))
                .setLoadControl(loadControl)
                .setHandleAudioBecomingNoisy(true)
                .build();
            exoPlayer = player;

            player.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                .build(), false);

            try {
                AudioManager am = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
                if (am != null) {
                    int sid = am.generateAudioSessionId();
                    if (sid > 0) {
                        player.setAudioSessionId(sid);
                        attachedAudioSessionId = sid;
                        audioFx.attach(sid);
                    }
                }
            } catch (Throwable ignored) { }

            if (Math.abs(playbackSpeed - 1.0f) > 0.02f) {
                player.setPlaybackParameters(new PlaybackParameters(playbackSpeed));
            }

            player.addListener(new Player.Listener() {
                @Override public void onAudioSessionIdChanged(int audioSessionId) {
                    if (audioSessionId > 0 && audioSessionId != attachedAudioSessionId) {
                        attachedAudioSessionId = audioSessionId;
                        try { audioFx.attach(audioSessionId); } catch (Throwable ignored) { }
                    }
                }

                @Override public void onPlaybackStateChanged(int playbackState) {
                    if (exoPlayer != player || currentTrack == null
                        || !trackKey.equals(LocalMediaMeta.safeTrackKey(currentTrack))) {
                        return;
                    }
                    if (playbackState == Player.STATE_READY) {
                        boolean firstReady = !prepared;
                        prepared = true;
                        int sid = player.getAudioSessionId();
                        if (sid > 0 && sid != attachedAudioSessionId) {
                            attachedAudioSessionId = sid;
                            try { audioFx.attach(sid); } catch (Throwable ignored) { }
                        }
                        if (firstReady) {
                            startOrUpdateService(appCtx);
                        }
                        updateMediaSessionAndNotification(player.isPlaying());
                        notifyChanged();
                    } else if (playbackState == Player.STATE_ENDED) {
                        if (repeatMode == 2) {
                            player.seekTo(0);
                            player.play();
                            updateSessionState();
                        } else {
                            playNext(appCtx, false);
                        }
                    } else if (playbackState == Player.STATE_BUFFERING) {
                        updateSessionState();
                        notifyChanged();
                    }
                }

                @Override public void onIsPlayingChanged(boolean isPlaying) {
                    if (exoPlayer != player) return;
                    AppAudioEngine.setPlaybackActive("nexus_music", isPlaying);
                    updateMediaSessionAndNotification(isPlaying);
                    notifyChanged();
                }

                @Override public void onPlayerError(PlaybackException error) {
                    if (exoPlayer != player || currentTrack == null
                        || !trackKey.equals(LocalMediaMeta.safeTrackKey(currentTrack))) {
                        return;
                    }
                    Log.w(TAG, "ExoPlayer audio failed on cand#" + candIdx + " (" + cand.sourceLabel + "): " + error.getMessage());
                    handlePlaybackCandidateFailure(appCtx, t, cand, candIdx, true);
                }
            });

            MediaItem.Builder item = new MediaItem.Builder().setUri(Uri.parse(cand.url));
            String mime = inferAudioMimeType(cand);
            if (mime != null && !mime.isEmpty()) {
                item.setMimeType(mime);
            }
            player.setMediaItem(item.build());
            player.prepare();
            player.play();
        } catch (Throwable ex) {
            Log.w(TAG, "ExoPlayer setup threw on cand#" + candIdx, ex);
            handlePlaybackCandidateFailure(appCtx, t, cand, candIdx, true);
        }
    }

    private static void startLegacyMediaPlayer(Context appCtx, NexusMusicEngine.MusicTrack t,
                                               NexusMusicEngine.AudioCandidate cand, int candIdx) {
        usingFallbackMp = true;
        final String trackKey = LocalMediaMeta.safeTrackKey(t);
        try {
            requestAudioFocus(appCtx);
            AppAudioEngine.setPlaybackActive("nexus_music", true);
            MediaPlayer mp = new MediaPlayer();
            fallbackPlayer = mp;
            mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build());
            if (cand.url.startsWith("file://") || cand.url.startsWith("content://")) {
                mp.setDataSource(appCtx, Uri.parse(cand.url));
            } else {
                Map<String, String> hdrs = NexusMusicEngine.parseHeadersMap(cand.headersJson);
                if (YouTubeEngine.isNativeStreamUrl(cand.url)) {
                    hdrs.remove("Cookie");
                    hdrs.remove("Origin");
                    hdrs.remove("Referer");
                }
                if (!hdrs.containsKey("User-Agent") && !hdrs.containsKey("user-agent")) {
                    String lua = DEFAULT_UA;
                    try {
                        lua = new org.json.JSONObject(YouTubeEngine.headersJsonForStreamUrl(cand.url, DEFAULT_UA))
                            .optString("User-Agent", DEFAULT_UA);
                    } catch (Throwable ignored) { }
                    hdrs.put("User-Agent", lua);
                }
                mp.setDataSource(appCtx, Uri.parse(cand.url), hdrs);
            }
            mp.setOnPreparedListener(readyMp -> {
                if (fallbackPlayer != readyMp || currentTrack == null
                    || !trackKey.equals(LocalMediaMeta.safeTrackKey(currentTrack))) {
                    return;
                }
                prepared = true;
                try {
                    int sid = readyMp.getAudioSessionId();
                    if (sid > 0) {
                        attachedAudioSessionId = sid;
                        audioFx.attach(sid);
                    }
                } catch (Throwable ignored) { }
                if (Math.abs(playbackSpeed - 1.0f) > 0.02f && Build.VERSION.SDK_INT >= 23) {
                    try {
                        android.media.PlaybackParams pp = readyMp.getPlaybackParams();
                        pp.setSpeed(playbackSpeed);
                        readyMp.setPlaybackParams(pp);
                    } catch (Throwable ignored) { }
                }
                readyMp.start();
                startOrUpdateService(appCtx);
                updateMediaSessionAndNotification(true);
                notifyChanged();
            });
            mp.setOnCompletionListener(doneMp -> {
                if (repeatMode == 2) {
                    doneMp.seekTo(0);
                    doneMp.start();
                    updateSessionState();
                } else {
                    playNext(appCtx, false);
                }
            });
            mp.setOnErrorListener((errMp, what, extra) -> {
                if (fallbackPlayer != errMp || currentTrack == null
                    || !trackKey.equals(LocalMediaMeta.safeTrackKey(currentTrack))) {
                    return true;
                }
                Log.w(TAG, "Legacy MediaPlayer failed on cand#" + candIdx + " what=" + what + " extra=" + extra);
                handlePlaybackCandidateFailure(appCtx, t, cand, candIdx, false);
                return true;
            });
            mp.prepareAsync();
        } catch (Throwable ex) {
            Log.w(TAG, "Legacy MediaPlayer setup failed on cand#" + candIdx, ex);
            handlePlaybackCandidateFailure(appCtx, t, cand, candIdx, false);
        }
    }

    private static void handlePlaybackCandidateFailure(Context appCtx, NexusMusicEngine.MusicTrack t,
                                                       NexusMusicEngine.AudioCandidate failedCand,
                                                       int candIdx, boolean wasExo) {
        int total;
        synchronized (activeCandidates) {
            total = activeCandidates.size();
        }
        if (candIdx + 1 < total) {
            notifyToast("Probando fuente alternativa (" + (candIdx + 2) + "/" + total + ")…");
            startCandidatePlayback(appCtx, t, candIdx + 1, true);
            return;
        }
        if (wasExo && failedCand != null
            && !failedCand.url.contains(".m3u8")
            && !"m3u8".equalsIgnoreCase(failedCand.ext)
            && !"mpd".equalsIgnoreCase(failedCand.ext)) {
            startCandidatePlayback(appCtx, t, 0, false);
            return;
        }
        releasePlayerInternal();
        updateMediaSessionAndNotification(false);
        notifyToast("No se pudo reproducir este enlace de audio. Prueba «🔀 Cambiar fuente» o busca otra versión.");
        notifyChanged();
    }

    private static String inferAudioMimeType(NexusMusicEngine.AudioCandidate cand) {
        if (cand == null) return null;
        if (cand.mime != null && !cand.mime.isEmpty()) return cand.mime;
        String u = cand.url == null ? "" : cand.url.toLowerCase(Locale.ROOT);
        String ext = cand.ext == null ? "" : cand.ext.toLowerCase(Locale.ROOT);
        if ("m3u8".equals(ext) || "ts".equals(ext) || u.contains(".m3u8")) {
            return MimeTypes.APPLICATION_M3U8;
        }
        if ("mpd".equals(ext) || u.contains(".mpd")) {
            return MimeTypes.APPLICATION_MPD;
        }
        return null;
    }

    private static void releasePlayerInternal() {
        AppAudioEngine.setPlaybackActive("nexus_music", false);
        prepared = false;
        attachedAudioSessionId = 0;
        audioFx.release();
        if (exoPlayer != null) {
            try { exoPlayer.stop(); } catch (Throwable ignored) { }
            try { exoPlayer.release(); } catch (Throwable ignored) { }
            exoPlayer = null;
        }
        if (fallbackPlayer != null) {
            try { fallbackPlayer.stop(); } catch (Throwable ignored) { }
            try { fallbackPlayer.release(); } catch (Throwable ignored) { }
            fallbackPlayer = null;
        }
        usingFallbackMp = false;
    }

    private static void requestAudioFocus(Context appCtx) {
        if (appCtx == null) return;
        try {
            if (audioManager == null) {
                audioManager = (AudioManager) appCtx.getSystemService(Context.AUDIO_SERVICE);
            }
            if (audioManager == null) return;
            if (Build.VERSION.SDK_INT >= 26) {
                if (focusRequest == null) {
                    focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build())
                        .setOnAudioFocusChangeListener(focusListener)
                        .build();
                }
                audioManager.requestAudioFocus((AudioFocusRequest) focusRequest);
            } else {
                audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
            }
        } catch (Throwable ignored) { }
    }

    private static void startOrUpdateService(Context appCtx) {
        if (appCtx == null) return;
        try {
            Intent i = new Intent(appCtx, NexusMusicService.class).setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) appCtx.startForegroundService(i);
            else appCtx.startService(i);
        } catch (Throwable e) {
            Log.w(TAG, "Foreground service start fallback", e);
            updateMediaSessionAndNotification(isPlaying());
        }
    }

    // ---- MediaSession & MediaStyle Notification ----

    private static void ensureMediaSession(Context ctx) {
        if (mediaSession != null || ctx == null) return;
        try {
            mediaSession = new MediaSession(ctx.getApplicationContext(), "NEXUS_LARK_MUSIC");
            mediaSession.setCallback(new MediaSession.Callback() {
                @Override public void onPlay() { resumeInternal(ctx); }
                @Override public void onPause() { pauseInternal(ctx); }
                @Override public void onSkipToNext() { playNext(ctx, true); }
                @Override public void onSkipToPrevious() { playPrev(ctx); }
                @Override public void onSeekTo(long pos) { seekToMs((int) pos); }
                @Override public void onStop() { stopAndClear(ctx); }
            });
            mediaSession.setActive(true);
        } catch (Throwable ignored) { }
    }

    static PlaybackState buildPlaybackState(boolean playing, long posMs, float speed) {
        int state = currentTrack == null
            ? PlaybackState.STATE_STOPPED
            : (playing ? PlaybackState.STATE_PLAYING : (prepared ? PlaybackState.STATE_PAUSED : PlaybackState.STATE_BUFFERING));
        long actions = PlaybackState.ACTION_PLAY
            | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_PLAY_PAUSE
            | PlaybackState.ACTION_SKIP_TO_NEXT
            | PlaybackState.ACTION_SKIP_TO_PREVIOUS
            | PlaybackState.ACTION_SEEK_TO
            | PlaybackState.ACTION_STOP;
        return new PlaybackState.Builder()
            .setActions(actions)
            .setState(state, Math.max(0L, posMs), playing ? Math.max(0.25f, speed) : 0f)
            .build();
    }

    private static void updateSessionState() {
        if (mediaSession == null) return;
        try {
            mediaSession.setPlaybackState(buildPlaybackState(isPlaying(), currentPosMs(), playbackSpeed));
        } catch (Throwable ignored) { }
    }

    private static void updateMediaSessionAndNotification(boolean playing) {
        Context ctx = liveService != null ? liveService : App.app;
        if (ctx == null || currentTrack == null) return;

        ensureMediaSession(ctx);
        if (mediaSession != null) {
            try {
                MediaMetadata.Builder mb = new MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, currentTrack.title == null ? "" : currentTrack.title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST,
                        currentTrack.artist == null || currentTrack.artist.isEmpty() ? currentTrack.source : currentTrack.artist)
                    .putString(MediaMetadata.METADATA_KEY_ALBUM,
                        currentTrack.album == null || currentTrack.album.isEmpty() ? "NEXUS Player" : currentTrack.album)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs());
                if (currentArtwork != null && !currentArtwork.isRecycled()) {
                    mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, currentArtwork);
                }
                mediaSession.setMetadata(mb.build());
                mediaSession.setPlaybackState(buildPlaybackState(playing, currentPosMs(), playbackSpeed));
                mediaSession.setActive(true);
            } catch (Throwable ignored) { }
        }

        try {
            Notification n = buildNotification(ctx, currentTrack, playing, currentArtwork);
            NotificationManager nm = ctx.getSystemService(NotificationManager.class);
            if (nm != null) {
                if (Build.VERSION.SDK_INT >= 26) {
                    NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Música NEXUS", NotificationManager.IMPORTANCE_LOW);
                    ch.setShowBadge(false);
                    nm.createNotificationChannel(ch);
                }
                nm.notify(NOTIF_ID, n);
            }
            if (liveService != null && !playing) {
                liveService.stopForeground(Service.STOP_FOREGROUND_DETACH);
            }
        } catch (Throwable ignored) { }
    }

    static Notification buildNotification(Context ctx, NexusMusicEngine.MusicTrack t, boolean playing, Bitmap art) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                NotificationManager nm = ctx.getSystemService(NotificationManager.class);
                if (nm != null) {
                    NotificationChannel ch = new NotificationChannel(CHANNEL_ID, "Música NEXUS", NotificationManager.IMPORTANCE_LOW);
                    ch.setShowBadge(false);
                    nm.createNotificationChannel(ch);
                }
            } catch (Throwable ignored) { }
        }

        Intent openUi = new Intent(ctx, NexusPlayerActivity.class)
            .putExtra("tab", 1)
            .putExtra("openLark", true)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentPi = PendingIntent.getActivity(ctx, 100, openUi,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        PendingIntent prevPi = serviceActionPi(ctx, ACTION_PREV, 101);
        PendingIntent playPausePi = serviceActionPi(ctx, ACTION_PLAY_PAUSE, 102);
        PendingIntent nextPi = serviceActionPi(ctx, ACTION_NEXT, 103);
        PendingIntent stopPi = serviceActionPi(ctx, ACTION_STOP, 104);

        Notification.Builder b = new Notification.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_pb_play)
            .setContentTitle(t.title == null || t.title.isEmpty() ? "NEXUS Música" : t.title)
            .setContentText((t.artist == null || t.artist.isEmpty() ? t.source : t.artist)
                + (audioFx.getVolumePercent() > 100 ? " · Vol " + audioFx.getVolumePercent() + "%" : ""))
            .setSubText(t.isLive ? "NEXUS Player · EN VIVO" : "NEXUS Player · Audio Pro")
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setContentIntent(contentPi)
            .setDeleteIntent(stopPi)
            .addAction(new Notification.Action.Builder(R.drawable.ic_p_prev, "Anterior", prevPi).build())
            .addAction(new Notification.Action.Builder(
                playing ? R.drawable.ic_pb_pause : R.drawable.ic_pb_play,
                playing ? "Pausar" : "Reproducir", playPausePi).build())
            .addAction(new Notification.Action.Builder(R.drawable.ic_p_next, "Siguiente", nextPi).build());

        if (art != null && !art.isRecycled()) {
            b.setLargeIcon(art);
        }

        Notification.MediaStyle ms = new Notification.MediaStyle()
            .setShowActionsInCompactView(0, 1, 2);
        if (mediaSession != null) {
            ms.setMediaSession(mediaSession.getSessionToken());
        }
        b.setStyle(ms);
        return b.build();
    }

    private static PendingIntent serviceActionPi(Context ctx, String action, int reqCode) {
        Intent i = new Intent(ctx, NexusMusicService.class).setAction(action);
        return PendingIntent.getService(ctx, reqCode, i,
            PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    // ---- Android Service Lifecycle ----

    @Override public void onCreate() {
        super.onCreate();
        liveService = this;
        ensureMediaSession(this);
        noisyReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                if (AudioManager.ACTION_AUDIO_BECOMING_NOISY.equals(intent.getAction()) && isPlaying()) {
                    pauseInternal(context);
                }
            }
        };
        try {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                noisyReceiver,
                new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            );
        } catch (Throwable ignored) { }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        liveService = this;
        String action = intent != null ? intent.getAction() : ACTION_START;

        if (ACTION_PLAY_PAUSE.equals(action)) {
            togglePlayPause(this);
            return START_NOT_STICKY;
        } else if (ACTION_NEXT.equals(action)) {
            playNext(this, true);
            return START_NOT_STICKY;
        } else if (ACTION_PREV.equals(action)) {
            playPrev(this);
            return START_NOT_STICKY;
        } else if (ACTION_STOP.equals(action)) {
            stopAndClear(this);
            return START_NOT_STICKY;
        }

        NexusMusicEngine.MusicTrack t = currentTrack;
        if (t == null) {
            stopSelf();
            return START_NOT_STICKY;
        }

        ensureMediaSession(this);
        Notification n = buildNotification(this, t, isPlaying(), currentArtwork);
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
            } else {
                startForeground(NOTIF_ID, n);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "startForeground failed", e);
        }
        return isPlaying() ? START_STICKY : START_NOT_STICKY;
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        if (!isPlaying()) {
            stopAndClear(this);
        }
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        if (noisyReceiver != null) {
            try { unregisterReceiver(noisyReceiver); } catch (Throwable ignored) { }
            noisyReceiver = null;
        }
        liveService = null;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
