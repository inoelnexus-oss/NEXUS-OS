package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.media.AudioManager;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;

import org.json.JSONObject;
import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.interfaces.IVLCVout;

import java.io.IOException;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Plays streams, torrents, and local files via ExoPlayer or LibVLC 3.6.2 (hardware decoding, MKV/AVI/HEVC/DTS + auto-fallback). */
public class PlayerActivity extends Activity implements IVLCVout.OnNewVideoLayoutListener {
    static final String TAG = "player";
    // Where each stream was left, so Back to the page and "Play natively" again picks up there (until the app is closed)
    static final Map<String, Long> resume = new HashMap<>();
    // A server/quality switch happens on the page and starts a new stream: keep the position across it
    static long carryMs, carryAt;
    static PlayerActivity current;   // the open player, for casts to this TV (Cast)
    static final int REQ_CAST = 7;
    String casting;                  // the TV this video was sent to, while the phone is its remote
    static final float[] SPEEDS = {0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f};
    static final int GESTURE_BAR_DP = 140;

    ExoPlayer player;
    volatile LibVLC libVLC;
    volatile org.videolan.libvlc.MediaPlayer vlcPlayer;
    android.os.ParcelFileDescriptor vlcPfd;
    volatile boolean usingVlc, vlcTriedFallback, exoTriedFallback, vlcPlayingFlag, vlcPausedByStop, receiverRegistered;
    volatile long vlcDurationMs, vlcTimeMs, vlcPendingSeekMs = -1;
    volatile int vlcStateFlag = Player.STATE_IDLE;
    volatile float vlcRate = 1f;
    final java.util.concurrent.atomic.AtomicInteger vlcGen = new java.util.concurrent.atomic.AtomicInteger(0);
    final java.util.concurrent.ExecutorService vlcExec = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NexusVlcCtrl");
        t.setDaemon(true);
        return t;
    });
    final java.util.concurrent.ExecutorService vlcReleaseExec = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "NexusVlcRelease");
        t.setDaemon(true);
        return t;
    });
    android.view.SurfaceHolder.Callback pendingVlcSurfaceCb;
    Runnable vlcWatchdog;
    LinearLayout loadingEscapeBar;
    TextView loadingStatusTv;
    String activeUrl = "";
    String activeMime = "";
    String activeYtAudioUrl = "";
    String activeYtAudioLabel = "";
    final List<String> ytAudioUrls = new ArrayList<>();
    final List<String> ytAudioMimes = new ArrayList<>();
    final List<String> ytAudioLangs = new ArrayList<>();
    final List<String> ytAudioLabels = new ArrayList<>();
    volatile long lastValidPositionMs;
    long pendingFailoverSeekMs = -1L;
    String failoverSessionId = "";
    boolean failoverInProgress;
    YouTubeEngine.VideoDetail activeYtDetail;
    Map<String, String> streamHeaders = new HashMap<>();
    String streamUa = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36";
    SubFetch.Fetched activeRawSub;
    Subs.Sub activeSubMeta;
    String lastRawCueText = "";
    boolean lastSubTranslateState;
    SurfaceView surface;
    SurfaceView vlcSubSurface;
    int lastVlcW = -1, lastVlcH = -1;
    TextView subtitle, title, time, timeTotal, notice;
    ProgressBar spinner;
    ImageView playPause;
    SeekBar seek;
    View controls;
    String base;
    ProxySelector previousProxy;
    boolean dragging;
    long pending = -1; // where the last seek key press is heading; the real seek happens once the key rests
    float videoRatio;
    boolean manualOrientation, autoOriented;
    boolean lockWarnedThisSwipe;
    long hideAt;
    LinearLayout chipRow;
    final List<LinearLayout> chips = new ArrayList<>();
    LinearLayout chipCast, chipLocalParty, chipRotate, chipEpisodes, chipPrev, chipNext, chipDub, chipServers, chipQuality, chipAudio, chipSubs, chipYtInfo, chipDownload, chipFav, chipMore;
    LocalWatchPartyUi localPartyUi;
    boolean suppressPartySync = false;
    boolean manualAudioTrackChosen;
    boolean manualSubTrackChosen;
    boolean openSubsFallbackTriggered;
    Catalog.Title seriesInfo;   // the series playing, with its episodes (for Episodes and Next)
    View panel;                 // the Episodes list, over the video
    boolean shelfOpen;          // the panel is the strip of cards along the bottom (the controls stay on with it)
    TextView skipBtn;           // Skip intro / Skip recap / Next episode, over the picture
    TextView tip;               // the name of the button the remote is on (icons only otherwise)
    View tipFor;                // the button the label above is showing the name of
    final SpeechMeter meter = new SpeechMeter();   // how loud the dialogue is, every 0.1 s (subtitle auto-sync)
    List<long[]> syncCues;      // the downloaded subtitle file's lines, to line up with the speech
    int syncTries;
    long syncSet;               // the timing auto-sync last set (a different one means you set it yourself: then it stops)
    List<Skips.Part> skips = new ArrayList<>();
    final java.util.Set<Skips.Part> skipDone = new java.util.HashSet<>();   // skipped, or the next episode was refused by seeking back
    Skips.Part skipShown;
    boolean skipsAsked;
    Skips.Part tail;            // the last 30 s, when no credits are known for this copy
    int cutTop, cutRight;       // the camera cutout's room at the top and right (the Episodes list keeps clear of it)
    String chipLayoutKey = "";
    LinearLayout topBar, bottomBar;      // padded for notches; the centre buttons stay centred
    View rew, fwd;                       // the -10 / +10 buttons beside play
    TextView epLine;                     // "Season 1 · Episode 3" under the title
    TextView torrentStatusTv;            // Live P2P progress indicator when watching + downloading a torrent
    boolean videoCounted;
    boolean tasteStartRecorded;
    boolean tasteCompleteRecorded;
    LinearLayout gesture;                // brightness / volume swipe indicator
    ImageView gestureIcon;
    View gestureFill;                    // the filled part of the indicator's vertical bar
    TextView gestureText;
    int zoom = 0;   // Fit at the start of every playback (the choice is not remembered)
    static final int[] ZOOMS = {R.string.player_zoom_fit, R.string.player_zoom_fill, R.string.player_zoom_stretch, R.string.player_zoom_16_9, R.string.player_zoom_4_3};
    android.media.audiofx.LoudnessEnhancer booster;   // Fallback boost on API 26-27
    android.media.audiofx.Equalizer voices;           // Dialog boost on API 26-27
    android.media.audiofx.DynamicsProcessing dpAudio; // API 28+ distortion-free multiband compressor + brickwall limiter
    // Every video starts with the Settings defaults; the Audio button changes them for this video only
    int boost = boostDb();
    int gestureBoostDb = 0;
    int voice = dialogLevel();
    boolean subsTried;   // the remembered or automatic subtitles were looked at for this video
    MediaItem.Builder mediaItem;   // kept so an OpenSubtitles pick can be added to the playing stream
    List<MediaItem.SubtitleConfiguration> subList;

    private float shownFps;

    long startedAt;   // where this video was resumed (0: from the start)
    long loopStartMs = -1L, loopEndMs = -1L; // PC-grade A-B loop points
    int saveTicks;
    final Runnable tick = new Runnable() {
        @Override public void run() {
            if (hasPlayer() && !failoverInProgress) {
                long curPos = posMs();
                if (curPos > 0L) lastValidPositionMs = curPos;
            }
            update();
            checkSkip();
            if (loopStartMs >= 0 && loopEndMs > loopStartMs + 500 && hasPlayer() && posMs() >= loopEndMs) {
                seekToMs(loopStartMs);
            }
            if (++saveTicks >= 20) {
                saveTicks = 0;
                if (hasPlayer() && isPlayingNow()) {
                    savePosition();
                    checkSmartDownloadProgress(false);
                }
            }   // every 10 s: a killed app still has the place
            if (Math.round(measuredFps) != Math.round(shownFps)) { shownFps = measuredFps; refreshChips(); }
            App.main.postDelayed(this, 500);
        }
    };

    boolean isIptvIntent() {
        Intent in = getIntent();
        if (in == null) return false;
        if (in.getBooleanExtra("localFile", false) || in.hasExtra("torrentItemId") || in.hasExtra("ytId")) return false;
        if (in.getBooleanExtra("iptv", false)) return true;
        if (in.hasExtra("channel") && !in.getBooleanExtra("useVlc", false)) return true;
        String mime = in.getStringExtra("mime");
        if (mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/")) return false;
        if (in.hasExtra("site") || in.hasExtra("pageUrl") || in.hasExtra("imdb")) return false;
        String u = in.getStringExtra("url");
        if (u != null && (u.startsWith("file://") || u.startsWith("content://") || u.startsWith("/"))) return false;
        return false;
    }

    boolean hasLocalStep(int dir) {
        Intent in = getIntent();
        ArrayList<String> urls = in.getStringArrayListExtra("localPlaylistUrls");
        if (urls == null || urls.size() <= 1) return false;
        int next = in.getIntExtra("localPlaylistIdx", -1) + dir;
        return next >= 0 && next < urls.size();
    }

    String localStepTitle(int dir) {
        Intent in = getIntent();
        ArrayList<String> titles = in.getStringArrayListExtra("localPlaylistTitles");
        int next = in.getIntExtra("localPlaylistIdx", -1) + dir;
        if (titles != null && next >= 0 && next < titles.size()) return titles.get(next);
        return "";
    }

    void stepLocalPlaylist(int dir) {
        Intent in = getIntent();
        ArrayList<String> urls = in.getStringArrayListExtra("localPlaylistUrls");
        ArrayList<String> titles = in.getStringArrayListExtra("localPlaylistTitles");
        int idx = in.getIntExtra("localPlaylistIdx", -1) + dir;
        if (urls == null || idx < 0 || idx >= urls.size()) return;
        savePosition();
        String u = urls.get(idx);
        String t = (titles != null && idx < titles.size()) ? titles.get(idx) : "Video " + (idx + 1);
        ArrayList<String> subs = new ArrayList<>();
        try {
            if (u.startsWith("file://")) {
                subs = NexusMediaOrganizer.findSidecarSubtitles(Uri.parse(u).getPath());
            }
        } catch (Throwable ignored) { }
        Intent nextIn = PlayerActivity.open(this, u, false, new HashMap<>(), subs, t)
            .putExtra("localFile", true)
            .putStringArrayListExtra("localPlaylistUrls", urls)
            .putExtra("localPlaylistIdx", idx)
            .putExtra("useVlc", usingVlc)
            .putExtra("forceEngine", usingVlc ? "vlc" : "exo");
        if (titles != null) nextIn.putStringArrayListExtra("localPlaylistTitles", titles);
        startActivity(nextIn);
        finish();
    }

    static boolean isEmulatorDevice() {
        String hw = String.valueOf(android.os.Build.HARDWARE).toLowerCase(Locale.ROOT);
        String fp = String.valueOf(android.os.Build.FINGERPRINT).toLowerCase(Locale.ROOT);
        String md = String.valueOf(android.os.Build.MODEL).toLowerCase(Locale.ROOT);
        String pr = String.valueOf(android.os.Build.PRODUCT).toLowerCase(Locale.ROOT);
        return hw.contains("goldfish") || hw.contains("ranchu")
            || fp.startsWith("generic") || fp.startsWith("unknown") || fp.contains("emulator")
            || md.contains("emulator") || md.contains("android sdk built for")
            || pr.contains("sdk") || pr.contains("emulator") || pr.contains("vbox86p");
    }

    boolean shouldStartWithVlc(String url) {
        Intent in = getIntent();
        if (in.hasExtra("forceEngine")) return "vlc".equals(in.getStringExtra("forceEngine"));
        if (in.getBooleanExtra("useVlc", false)) return true;
        String low = url == null ? "" : url.toLowerCase(Locale.ROOT);
        if (low.matches(".*\\.(mkv|avi|flv|ts|m2ts|divx|wmv|mov|vob|ogv|rmvb)(\\?.*)?$")) return true;
        if (low.startsWith("http://127.0.0.1:")) return !low.matches(".*\\.(mp4|m4v|webm|m3u8|mpd|mp3|m4a|aac)(\\?.*)?$");
        return false;
    }

    boolean hasPlayer() { return usingVlc ? (vlcPlayer != null || vlcStateFlag == Player.STATE_BUFFERING) : player != null; }

    boolean isPlayingNow() {
        return usingVlc ? (vlcPlayer != null && vlcPlayingFlag)
            : (player != null && player.isPlaying());
    }

    boolean playWhenReadyNow() {
        return usingVlc ? (vlcPlayer != null && vlcPlayingFlag && vlcStateFlag != Player.STATE_ENDED)
            : (player != null && player.getPlayWhenReady() && player.getPlaybackState() != Player.STATE_ENDED);
    }

    boolean playbackEnded() {
        return usingVlc ? vlcStateFlag == Player.STATE_ENDED
            : (player != null && player.getPlaybackState() == Player.STATE_ENDED);
    }

    long durMs() {
        if (usingVlc) {
            long d = vlcDurationMs;
            return d > 0 ? d : C.TIME_UNSET;
        }
        return player == null ? C.TIME_UNSET : player.getDuration();
    }

    long posMs() {
        if (usingVlc) return Math.max(0L, vlcTimeMs);
        return player == null ? 0L : Math.max(0L, player.getCurrentPosition());
    }

    long bufferedMs() { return usingVlc ? posMs() : (player == null ? 0L : player.getBufferedPosition()); }

    boolean isLiveNow() {
        Intent in = getIntent();
        boolean isLocal = (in != null && in.getBooleanExtra("localFile", false)) || isLocalOrVodUrl(activeUrl);
        boolean isIptv = isIptvIntent();
        boolean isYtLive = in != null && in.getBooleanExtra("ytLive", false);
        long dur = durMs();
        boolean vlcReady = usingVlc && vlcPlayer != null && vlcStateFlag == Player.STATE_READY && readyAt > 0;
        boolean exoLive = !usingVlc && player != null && player.isCurrentMediaItemLive();
        boolean exoDyn = !usingVlc && player != null && player.isCurrentMediaItemDynamic();
        return computeIsLive(isIptv, isYtLive, isLocal, activeUrl, usingVlc, vlcReady, dur, exoLive, exoDyn);
    }

    static boolean isLocalOrVodUrl(String url) {
        if (url == null || url.isEmpty()) return false;
        String low = url.toLowerCase(Locale.ROOT);
        if (low.startsWith("file://") || low.startsWith("content://") || low.startsWith("/storage/")
            || low.startsWith("/sdcard/") || low.startsWith("/data/")) return true;
        return low.matches(".*\\.(mp4|mkv|avi|mov|wmv|flv|webm|m4v|3gp|mp3|m4a|flac|ogg|wav|aac|opus)(\\?.*)?$");
    }

    /** Authoritative live-stream detector: never marks local/downloaded files or finite VOD streams as LIVE. */
    static boolean computeIsLive(boolean isIptv, boolean isYtLive, boolean isLocalFile, String url,
                                 boolean usingVlc, boolean vlcReady, long durMs,
                                 boolean exoItemLive, boolean exoItemDynamic) {
        if (isLocalFile || isLocalOrVodUrl(url)) return false;
        if (isIptv || isYtLive) return true;
        if (durMs > 0 && durMs != C.TIME_UNSET) return false;
        if (usingVlc) {
            if (!vlcReady) return false;
            String low = url == null ? "" : url.toLowerCase(Locale.ROOT);
            boolean liveProtocol = low.contains(".m3u8") || low.startsWith("rtmp://") || low.startsWith("rtsp://")
                || low.startsWith("udp://") || low.startsWith("rtp://");
            return liveProtocol && (durMs <= 0 || durMs == C.TIME_UNSET);
        }
        return exoItemLive && exoItemDynamic;
    }

    void seekToMs(long ms) {
        long t = Math.max(0L, ms);
        if (usingVlc) {
            final org.videolan.libvlc.MediaPlayer vp = vlcPlayer;
            vlcTimeMs = t;
            if (vp != null) {
                vlcExec.execute(() -> {
                    try { if (vlcPlayer == vp) vp.setTime(t); } catch (Throwable ignored) { }
                });
            }
        } else if (player != null) {
            player.seekTo(t);
        }
        if (!suppressPartySync && LocalWatchPartyManager.isActive()) {
            LocalWatchPartyManager.broadcastSync("seek", t, isPlayingNow(), speedNow());
        }
    }

    void playNow() {
        if (usingVlc) {
            final org.videolan.libvlc.MediaPlayer vp = vlcPlayer;
            if (vp != null) {
                vlcPlayingFlag = true;
                vlcExec.execute(() -> {
                    try { if (vlcPlayer == vp) vp.play(); } catch (Throwable ignored) { }
                });
            }
        } else if (player != null) player.play();
        if (!suppressPartySync && LocalWatchPartyManager.isActive()) {
            LocalWatchPartyManager.broadcastSync("play", posMs(), true, speedNow());
        }
    }

    void pauseNow() {
        long cur = posMs();
        if (cur > 0L && !failoverInProgress) lastValidPositionMs = cur;
        if (usingVlc) {
            final org.videolan.libvlc.MediaPlayer vp = vlcPlayer;
            vlcPlayingFlag = false;
            if (vp != null) {
                vlcExec.execute(() -> {
                    try { if (vlcPlayer == vp) vp.pause(); } catch (Throwable ignored) { }
                });
            }
        } else if (player != null) player.pause();
        if (!suppressPartySync && LocalWatchPartyManager.isActive()) {
            LocalWatchPartyManager.broadcastSync("pause", Math.max(0L, cur), false, speedNow());
        }
    }

    float speedNow() { return usingVlc ? vlcRate : (player == null ? 1f : player.getPlaybackParameters().speed); }

    void setSpeedNow(float sp) {
        if (usingVlc) {
            vlcRate = sp;
            final org.videolan.libvlc.MediaPlayer vp = vlcPlayer;
            if (vp != null) {
                vlcExec.execute(() -> {
                    try { if (vlcPlayer == vp) vp.setRate(sp); } catch (Throwable ignored) { }
                });
            }
            refreshChips();
        } else if (player != null) {
            player.setPlaybackSpeed(sp);
        }
    }

    static android.content.Intent open(android.content.Context c, String url, boolean dash, Map<String, String> headers, List<String> subs, String title) {
        return new android.content.Intent(c, PlayerActivity.class).putExtra("url", url).putExtra("dash", dash)
            .putExtra("headers", new JSONObject(headers).toString()).putStringArrayListExtra("subs", new ArrayList<>(subs)).putExtra("title", title);
    }

    /** True when playing a downloaded or device-local file (file://, content://, localFile extra, or raw path). */
    boolean isLocalPlayback() {
        Intent in = getIntent();
        if (in != null && in.getBooleanExtra("localFile", false)) return true;
        String u = activeUrl != null ? activeUrl : (in != null ? in.getStringExtra("url") : "");
        if (u == null) return false;
        String low = u.trim().toLowerCase(java.util.Locale.ROOT);
        return low.startsWith("file://") || low.startsWith("content://") || low.startsWith("/");
    }

    /** The IPTV channel's own address for its records; a Stalker channel plays from a link made for this one play. */
    String channel() {
        String c = getIntent().getStringExtra("channel");
        return c != null ? c : getIntent().getStringExtra("url");
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        current = this;
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        String url = getIntent().getStringExtra("url");
        if (url == null || url.isEmpty()) { finish(); return; }
        if (url.startsWith("/")) {
            java.io.File rawF = new java.io.File(url);
            if (rawF.exists()) url = Uri.fromFile(rawF).toString();
        }
        activeUrl = url;
        base = Sniffer.path(url);
        Subs.delayMs = 0;   // timing belongs to one video
        // The manifest says fullUser: a phone opens the player the way it is held (no landscape flash), a TV is landscape anyway.
        // The Full screen button turns a phone by hand.
        if (isIptvIntent()) sibs = Iptv.siblings(channel());   // a live channel: its neighbours
        buildUi();
        AppAudioEngine.setPlaybackActive("player", true);
        if (!isLocalPlayback() && !url.startsWith("file://") && !url.startsWith("content://") && !url.startsWith("http://127.0.0.1:")) {
            routeThroughWarp();
        }
        startPlayer(url);
    }

    List<Iptv.Channel> sibs = new ArrayList<>();   // a live channel's category and then the country's other ones, for Channels and the +/- keys

    /** The channel `dir` places on in its category (wraps round); null when this is not a listed channel. */
    Iptv.Channel channelStep(int dir) {
        for (int i = 0; i < sibs.size() && sibs.size() > 1; i++)
            if (sibs.get(i).url.equals(channel())) return sibs.get(((i + dir) % sibs.size() + sibs.size()) % sibs.size());
        return null;
    }

    void playChannel(Iptv.Channel c) {
        if (c == null) return;
        say(c.name);
        Iptv.play(this, c);
        finish();
    }

    /** The channels of this one's category, then the country's other categories, as a strip of cards along the bottom (a window of them around the one playing). */
    void channelsShelf() {
        int at = 0;
        for (int i = 0; i < sibs.size(); i++) if (sibs.get(i).url.equals(channel())) at = i;
        int from = Math.max(0, at - 20);
        List<Iptv.Channel> list = sibs.subList(from, sibs.size());   // this category, then the country's other ones; the strip adds cards as it is scrolled
        Iptv.Channel me = sibs.get(at);
        shelf(App.t(R.string.player_channels) + "  \u00B7  " + Home.groupName(me.cats[0]) + (me.country.isEmpty() ? "" : "  \u00B7  " + me.country), list.size(), 0,
            i -> new String[]{list.get(i).name, list.get(i).logo}, i -> { if (list.get(i) != me) playChannel(list.get(i)); }, at - from);
    }

    /** A movie or YouTube video: other movies or @InoelNexus / related videos to go to, as a bottom strip. */
    void moreShelf() {
        String ytId = getIntent() != null ? getIntent().getStringExtra("ytId") : null;
        if (ytId != null && !ytId.isEmpty()) {
            say(App.t(R.string.home_loading));
            App.io.execute(() -> {
                List<YouTubeEngine.VideoItem> recs = new ArrayList<>();
                try {
                    YouTubeEngine.FeedResult fy = YouTubeEngine.fetchFeed("for_you", "all", YouTubeEngine.defaultRegionCode(), "");
                    if (fy != null && fy.videos != null) recs.addAll(fy.videos);
                } catch (Throwable ignored) { }
                try {
                    YouTubeEngine.injectInoelNexusRecommendations(recs, false);
                } catch (Throwable ignored) { }
                List<YouTubeEngine.VideoItem> finalRecs = new ArrayList<>();
                for (YouTubeEngine.VideoItem v : recs) {
                    if (v != null && v.videoId != null && !v.videoId.equals(ytId)) {
                        finalRecs.add(v);
                        if (finalRecs.size() >= 25) break;
                    }
                }
                runOnUiThread(() -> {
                    if (isFinishing()) return;
                    if (finalRecs.isEmpty()) { say("Sin videos relacionados disponibles"); return; }
                    shelf("Recomendados · ⭐ @InoelNexus", finalRecs.size(), 2,
                        i -> new String[]{(finalRecs.get(i).isPromotedCreator ? "⭐ " : "") + finalRecs.get(i).title, finalRecs.get(i).bestThumb()},
                        i -> openRelatedYouTubeVideo(finalRecs.get(i)), -1);
                });
            });
            return;
        }
        String region = App.region();
        List<Catalog.Title> hit = Catalog.languages(region).length > 0 ? Catalog.cachedStale("movie", "local=" + region) : null;
        if (hit == null || hit.isEmpty()) hit = Catalog.cachedStale("movie", "genre=" + Catalog.GENRE_INTL);
        if (hit == null || hit.isEmpty()) hit = Catalog.cachedStale("movie", "genre=" + Catalog.NEW);
        if (hit == null || hit.isEmpty()) hit = Catalog.cachedStale("movie", "");
        if (hit == null || hit.isEmpty()) {   // nothing on disk (a first run, or the lists ran out): ask, then open
            say(App.t(R.string.home_loading));
            App.io.execute(() -> {
                List<Catalog.Title> got = Catalog.list("movie", "");
                runOnUiThread(() -> { if (isFinishing()) return; if (got == null || got.isEmpty()) say(App.t(R.string.home_catalog_offline)); else moreShelf(got); });
            });
            return;
        }
        moreShelf(hit);
    }

    void openRelatedYouTubeVideo(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId == null || v.videoId.isEmpty() || isFinishing()) return;
        if (YouTubeEngine.requiresLoginForOpenVideo()) {
            say("🔐 Inicia sesión en YouTube primero");
            startActivityForResult(new Intent(this, YouTubeAuthActivity.class), 945);
            return;
        }
        say("Cargando: " + v.title);
        App.io.execute(() -> {
            YouTubeEngine.PlaybackBundle b = YouTubeEngine.resolvePlayback(v.videoId);
            runOnUiThread(() -> {
                if (isFinishing()) return;
                if (b.bestPlayUrl.isEmpty()) {
                    startActivity(YouTubeActivity.openTab(this, "for_you"));
                    return;
                }
                YouTubeEngine.recordLocalHistory(v);
                startActivity(YouTubeActivity.buildPlayIntent(this, v, b));
                finish();
            });
        });
    }

    void moreShelf(List<Catalog.Title> l) {
        String playing = String.valueOf(getIntent().getStringExtra("imdb"));
        List<Catalog.Title> list = new ArrayList<>();
        for (Catalog.Title t : l) if (!t.id.equals(playing) && list.size() < 40) list.add(t);
        shelf(App.t(R.string.player_more_watch), list.size(), 1, i -> new String[]{list.get(i).name, list.get(i).poster}, i -> {
            Catalog.Title t = list.get(i);
            startActivity(new Intent(this, TitleActivity.class).putExtra("id", t.id).putExtra("type", t.type).putExtra("name", t.name)
                .putExtra("year", t.year).putExtra("poster", t.poster).putExtra("tmdb", t.tmdb)
                .putExtra("adult", t.adult).putExtra("genres", t.genres));
            finish();
        }, -1);
    }

    /**
     * A strip of cards along the bottom, over the picture (the video keeps playing): `n` cards, each {name, picture} from `item`;
     * `kind`: 0 = wide tiles with a logo, 1 = upright posters, 2 = wide pictures. The buttons move up and sit above it. Left/Right move, OK picks, Back or a tap outside closes. `current` is marked.
     */
    void shelf(String title, int n, int kind, java.util.function.IntFunction<String[]> item, java.util.function.IntConsumer pick, int current) {
        boolean posters = kind == 1;
        FrameLayout root = (FrameLayout) controls.getParent();
        if (panel != null) root.removeView(panel);
        // The title and the buttons (Previous, Next...) stay on screen: they move up and the strip takes the bottom edge
        showControls();
        rowFocus(false);
        controls.setVisibility(View.VISIBLE);
        tip.setVisibility(View.GONE);
        hideAt = Long.MAX_VALUE;
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        p.setClickable(true);   // a tap on the strip is not a tap on the picture
        p.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x73000000, 0x99000000}));   // see-through: the picture shows behind the cards
        p.setPadding(0, dp(8), 0, dp(12));
        p.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> bottomBar.setTranslationY(t - b));   // the buttons ride on top of it
        // One shade from the buttons down: the bar's fade ends where the strip's begins (no darker band between them)
        bottomBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0x73000000}));
        TextView head = new TextView(this);
        head.setText(title);
        head.setTextColor(Color.WHITE);
        head.setTextSize(15);
        head.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        head.setPadding(dp(24), 0, dp(24), dp(6));
        head.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);
        p.addView(head);
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipChildren(false);
        LinearLayout row = new LinearLayout(this);
        row.setClipChildren(false);
        row.setPadding(dp(20), dp(6), dp(20), dp(4));
        int w = dp(posters ? 92 : 128), h = dp(posters ? 138 : 72);
        View[] start = {null};
        int[] built = {0};
        java.util.function.IntConsumer[] grow = new java.util.function.IntConsumer[1];
        // The cards are built a batch at a time: the next batch is added when the remote gets near the last one (a long list stays light)
        grow[0] = to -> {
            for (int i = built[0]; i < to; i++) {
                final int at = i;
                String[] it = item.apply(i);
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                FrameLayout art = new FrameLayout(this);
                art.setBackground(Home.rounded(Home.CARD_HI, dp(10)));
                art.setClipToOutline(true);
                ImageView img = new ImageView(this);
                img.setScaleType(kind == 0 ? ImageView.ScaleType.FIT_CENTER : ImageView.ScaleType.CENTER_CROP);
                if (kind == 0) img.setPadding(dp(14), dp(10), dp(14), dp(10));
                art.addView(img, new FrameLayout.LayoutParams(-1, -1));
                if (it[1] != null && it[1].startsWith("http")) loadStill(img, it[1], w);
                card.addView(art, new LinearLayout.LayoutParams(w, h));
                TextView name = new TextView(this);
                name.setText(it[0]);
                name.setTextColor(i == current ? Home.ACCENT : Color.WHITE);
                name.setTextSize(12);
                name.setSingleLine();
                name.setEllipsize(android.text.TextUtils.TruncateAt.END);
                name.setPadding(dp(2), dp(5), dp(2), 0);
                name.setShadowLayer(dp(3), 0, dp(1), 0xCC000000);   // readable over a bright picture
                card.addView(name, new LinearLayout.LayoutParams(w, -2));
                GradientDrawable ring = Home.rounded(0, dp(10));
                ring.setStroke(dp(i == current ? 2 : 3), i == current ? Home.ACCENT : Color.WHITE);
                if (i == current) art.setForeground(ring);
                card.setFocusable(true);
                card.setFocusableInTouchMode(App.tv);
                card.setDefaultFocusHighlightEnabled(false);
                GradientDrawable white = Home.rounded(0, dp(10));
                white.setStroke(dp(3), Color.WHITE);
                card.setOnFocusChangeListener((v, has) -> {
                    art.setForeground(has ? white : at == current ? ring : null);
                    if (has) hs.smoothScrollTo(Math.max(0, v.getLeft() - hs.getWidth() / 2 + w / 2), 0);
                    if (has && at >= built[0] - 8 && built[0] < n) grow[0].accept(Math.min(n, built[0] + 60));
                });
                card.setOnClickListener(v -> { closePanel(); pick.accept(at); });
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(-2, -2);
                cp.rightMargin = dp(10);
                row.addView(card, cp);
                if (start[0] == null || i == current) start[0] = card;
            }
            built[0] = to;
        };
        grow[0].accept(Math.min(n, Math.max(80, current + 40)));
        hs.addView(row);
        p.addView(hs);
        root.addView(p, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        panel = p;
        shelfOpen = true;
        if (start[0] != null) { View f = start[0]; f.post(() -> { hs.scrollTo(Math.max(0, f.getLeft() - hs.getWidth() / 2 + w / 2), 0); f.requestFocus(); }); }
    }

    int dp(float v) { return Home.dp(this, v); }

    /** A round, semi-transparent icon button (back, play, +/-10). */
    ImageView circle(int icon, int sizeDp, Runnable click) {
        ImageView b = new ImageView(this);
        b.setImageResource(icon);
        b.setColorFilter(Color.WHITE);
        int pad = dp(sizeDp / 6f);   // a big icon in a tight, faint disc
        b.setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x40000000);
        b.setBackground(bg);
        b.setFocusable(false);
        b.setOnClickListener(v -> click.run());
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return b;
    }

    /** -10 / +10 (the icon carries the number). */
    View skip(int icon, long ms) {
        ImageView b = circle(icon, 52, () -> seekBy(ms));
        LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(dp(52), dp(52));
        ll.setMargins(dp(20), 0, dp(20), 0);
        b.setLayoutParams(ll);
        return b;
    }

    void showCues(CueGroup group) {
        StringBuilder sb = new StringBuilder();
        for (Cue c : group.cues) {
            if (c.text == null) continue;
            if (sb.length() > 0) sb.append('\n');
            int at = sb.length();
            sb.append(c.text);
            // The file's own line breaks (made for narrow screens) become spaces and the width cap wraps instead; "- " lines are two speakers, kept apart
            for (int i = at; i < sb.length() - 1; i++)
                if (sb.charAt(i) == '\n' && sb.charAt(i + 1) != '-' && sb.charAt(i + 1) != '\u2013') sb.setCharAt(i, ' ');
        }
        String raw = sb.toString();
        lastRawCueText = raw;
        if (raw.isEmpty()) {
            subtitle.setText("");
            subtitle.setVisibility(View.GONE);
            return;
        }
        if (Subs.translateEnabled()) {
            String tr = SubTranslator.liveCueOrTranslateAsync(raw, TextTranslator.deviceTargetLang(), () -> {
                if (isFinishing() || !Subs.translateEnabled() || !raw.equals(lastRawCueText)) return;
                String hit = SubTranslator.liveCueOrTranslateAsync(raw, TextTranslator.deviceTargetLang(), null);
                if (hit != null && !hit.isEmpty()) {
                    subtitle.setText(hit);
                    subtitle.setVisibility(View.VISIBLE);
                }
            });
            subtitle.setText(tr != null && !tr.isEmpty() ? tr : raw);
        } else {
            subtitle.setText(raw);
        }
        subtitle.setVisibility(View.VISIBLE);
    }

    /** Subtitle size, background and distance from the bottom: 22 sp and 20 dp, changed by the Subtitles panel. */
    void placeSubtitle() {
        subtitle.setTextSize(22f * Subs.size() / 100);
        subtitle.setBackgroundColor((Subs.background() * 255 / 100) << 24);
        subtitle.setTextColor(Subs.color());
        ((FrameLayout.LayoutParams) subtitle.getLayoutParams()).bottomMargin = dp(Math.max(0, 20 + Subs.offset()));
        subtitle.requestLayout();
    }

    /** The subtitle panel (size, position, timing, manual translation), with a sample line on screen when nothing is being said right now. */
    void subtitleStyle() {
        lastSubTranslateState = Subs.translateEnabled();
        if (subtitle.getVisibility() != View.VISIBLE) { subtitle.setText(App.t(R.string.player_subs_sample)); subtitle.setVisibility(View.VISIBLE); }
        Subs.panel(this, true, this::placeSubtitle, () -> {
            if (Subs.translateEnabled() != lastSubTranslateState) refreshActiveSubTranslation();
            else if (!usingVlc && player != null) showCues(player.getCurrentCues());
            else subtitle.setVisibility(View.GONE);
        });
    }

    void buildUi() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        root.setDefaultFocusHighlightEnabled(false);   // a remote key would grey out the whole picture
        surface = new SurfaceView(this);
        root.addView(surface, new FrameLayout.LayoutParams(-1, -1));
        vlcSubSurface = new SurfaceView(this);
        vlcSubSurface.setZOrderMediaOverlay(true);
        vlcSubSurface.getHolder().setFormat(android.graphics.PixelFormat.TRANSLUCENT);
        vlcSubSurface.setVisibility(View.GONE);
        root.addView(vlcSubSurface, new FrameLayout.LayoutParams(-1, -1));
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            fit();
            if (r - l != or - ol) {
                subtitle.setMaxWidth((r - l) * 3 / 4);   // long lines wrap in two instead of running edge to edge
                debug.setMaxWidth((r - l) * 3 / 5);      // the panel never takes more than 60% of the width
            }
        });

        subtitle = new TextView(this);
        subtitle.setGravity(Gravity.CENTER);
        subtitle.setShadowLayer(6, 0, 0, Color.BLACK);
        subtitle.setPadding(dp(10), dp(4), dp(10), dp(4));
        subtitle.setVisibility(View.GONE);
        root.addView(subtitle, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        placeSubtitle();

        spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Home.ACCENT));
        root.addView(spinner, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));

        // Barra de escape siempre accesible mientras carga: nunca deja al usuario atrapado en pantalla negra
        loadingEscapeBar = new LinearLayout(this);
        loadingEscapeBar.setOrientation(LinearLayout.HORIZONTAL);
        loadingEscapeBar.setGravity(Gravity.CENTER_VERTICAL);
        loadingEscapeBar.setPadding(dp(10), dp(6), dp(12), dp(6));
        loadingEscapeBar.setBackground(Home.rounded(0xCC0B1120, dp(24)));
        ImageView escBack = circle(R.drawable.ic_p_back, 48, this::finish);
        escBack.setContentDescription("Salir del reproductor");
        loadingEscapeBar.addView(escBack);
        loadingStatusTv = new TextView(this);
        loadingStatusTv.setText("Cargando video…");
        loadingStatusTv.setTextColor(Color.WHITE);
        loadingStatusTv.setTextSize(12.5f);
        loadingStatusTv.setPadding(dp(8), 0, dp(10), 0);
        loadingEscapeBar.addView(loadingStatusTv);
        TextView escSwitch = new TextView(this);
        escSwitch.setText("Cambiar motor");
        escSwitch.setTextColor(0xFF38BDF8);
        escSwitch.setTextSize(12f);
        escSwitch.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        escSwitch.setGravity(Gravity.CENTER);
        escSwitch.setMinHeight(dp(48));
        escSwitch.setPadding(dp(10), dp(6), dp(10), dp(6));
        escSwitch.setBackground(Home.rounded(0x2838BDF8, dp(14)));
        escSwitch.setOnClickListener(v -> switchEngine());
        loadingEscapeBar.addView(escSwitch);
        FrameLayout.LayoutParams elp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        elp.bottomMargin = dp(86);
        loadingEscapeBar.setVisibility(View.VISIBLE);
        root.addView(loadingEscapeBar, elp);

        notice = new TextView(this);
        notice.setTextColor(Color.WHITE);
        notice.setTextSize(18);
        notice.setBackgroundColor(0xAA000000);
        notice.setPadding(dp(14), dp(6), dp(14), dp(6));
        notice.setVisibility(View.GONE);
        FrameLayout.LayoutParams np = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        np.topMargin = dp(80);
        root.addView(notice, np);

        // Swipe indicator (brightness on the left half, volume on the right half)
        gesture = new LinearLayout(this);
        gesture.setOrientation(LinearLayout.VERTICAL);
        gesture.setGravity(Gravity.CENTER_HORIZONTAL);
        gesture.setPadding(dp(16), dp(14), dp(16), dp(12));
        GradientDrawable gbg = new GradientDrawable();
        gbg.setCornerRadius(dp(18));
        gbg.setColor(0xB0000000);
        gesture.setBackground(gbg);
        gestureIcon = new ImageView(this);
        gestureIcon.setColorFilter(Color.WHITE);
        gesture.addView(gestureIcon, new LinearLayout.LayoutParams(dp(28), dp(28)));
        // A vertical bar that fills from the bottom, like the finger's up and down
        FrameLayout track = new FrameLayout(this);
        track.setBackground(Home.rounded(0x40FFFFFF, dp(4)));
        gestureFill = new View(this);
        gestureFill.setBackground(Home.rounded(Home.ACCENT, dp(4)));
        track.addView(gestureFill, new FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(8), dp(GESTURE_BAR_DP));
        gp.topMargin = dp(10);
        gesture.addView(track, gp);
        gestureText = new TextView(this);
        gestureText.setTextColor(Color.WHITE);
        gestureText.setTextSize(13);
        gestureText.setPadding(dp(4), dp(6), dp(4), 0);
        gestureText.setSingleLine(true);
        gestureText.setMinWidth(dp(76));
        gestureText.setGravity(Gravity.CENTER);
        gesture.addView(gestureText, new LinearLayout.LayoutParams(-2, -2));   // fits "300%" or "+25s · 14:20" cleanly
        gesture.setVisibility(View.GONE);
        root.addView(gesture, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // Everything that hides after a few seconds lives in one overlay
        FrameLayout overlay = new FrameLayout(this);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(16);
        top.setPadding(dp(4), dp(10), pad, dp(26));
        topBar = top;
        top.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xCC000000, 0x00000000}));
        ImageView back = circle(R.drawable.ic_p_back, 48, this::finish);
        top.addView(back);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(4), 0, 0, 0);
        title = new TextView(this);
        title.setTextColor(Color.WHITE);
        title.setTextSize(18);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        title.setSingleLine();
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        // A page's title carries the site name ("Game of Thrones | SiteName"): show just the title
        String shown = getIntent().getStringExtra("title");
        if (getIntent().hasExtra("pageTitle")) {
            String clean = History.cleanTitle(String.valueOf(getIntent().getStringExtra("pageTitle")), String.valueOf(getIntent().getStringExtra("site")));
            if (!clean.isEmpty()) shown = clean;
            // The show's own name when the page came from the catalog (a page title may be just the site's name)
            WebActivity pg = WebActivity.active;
            if (pg != null && pg.show != null && !pg.show.name.isEmpty() && !pg.show.name.equals("null")) shown = pg.show.name;
        }
        title.setText(shown);
        titles.addView(title);
        epLine = new TextView(this);
        epLine.setTextColor(0xCCFFFFFF);
        epLine.setTextSize(13);
        epLine.setSingleLine();
        epLine.setEllipsize(android.text.TextUtils.TruncateAt.END);
        epLine.setPadding(0, dp(2), 0, 0);
        epLine.setVisibility(View.GONE);
        titles.addView(epLine);
        torrentStatusTv = new TextView(this);
        torrentStatusTv.setTextColor(Home.ACCENT_LIGHT);
        torrentStatusTv.setTextSize(12);
        torrentStatusTv.setSingleLine();
        torrentStatusTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        torrentStatusTv.setPadding(0, dp(2), 0, 0);
        torrentStatusTv.setVisibility(View.GONE);
        titles.addView(torrentStatusTv);
        top.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        boolean localVideo = isLocalPlayback();
        final int[] voteState = {0}; // 0=none, 1=like, -1=dislike
        ImageView likeBtn = new ImageView(this);
        likeBtn.setImageResource(R.drawable.ic_thumb_up_outline);
        likeBtn.setColorFilter(Color.WHITE);
        likeBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        likeBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        likeBtn.setContentDescription("Me gusta");
        likeBtn.setBackground(Home.rounded(0x33FFFFFF, dp(24)));
        ImageView dislikeBtn = new ImageView(this);
        dislikeBtn.setImageResource(R.drawable.ic_thumb_down_outline);
        dislikeBtn.setColorFilter(Color.WHITE);
        dislikeBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        dislikeBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        dislikeBtn.setContentDescription("No me gusta");
        dislikeBtn.setBackground(Home.rounded(0x33FFFFFF, dp(24)));
        Runnable refreshVoteUi = () -> {
            likeBtn.setImageResource(voteState[0] == 1 ? R.drawable.ic_thumb_up_filled : R.drawable.ic_thumb_up_outline);
            likeBtn.setColorFilter(voteState[0] == 1 ? 0xFF38BDF8 : Color.WHITE);
            likeBtn.setBackground(Home.rounded(voteState[0] == 1 ? 0x4438BDF8 : 0x33FFFFFF, dp(24)));
            dislikeBtn.setImageResource(voteState[0] == -1 ? R.drawable.ic_thumb_down_filled : R.drawable.ic_thumb_down_outline);
            dislikeBtn.setColorFilter(voteState[0] == -1 ? 0xFFF87171 : Color.WHITE);
            dislikeBtn.setBackground(Home.rounded(voteState[0] == -1 ? 0x44EF4444 : 0x33FFFFFF, dp(24)));
        };
        likeBtn.setOnClickListener(v -> {
            voteState[0] = voteState[0] == 1 ? 0 : 1;
            refreshVoteUi.run();
            if (voteState[0] == 1) {
                recordTasteEvent(LocalTasteEngine.EVENT_LIKE);
                say("Me gusta guardado en tu perfil");
            }
        });
        LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lbp.rightMargin = dp(4);
        likeBtn.setVisibility(localVideo ? View.GONE : View.VISIBLE);
        top.addView(likeBtn, lbp);
        dislikeBtn.setOnClickListener(v -> {
            voteState[0] = voteState[0] == -1 ? 0 : -1;
            refreshVoteUi.run();
            if (voteState[0] == -1) {
                recordTasteEvent(LocalTasteEngine.EVENT_DISLIKE);
                say("Mostraremos menos títulos similares");
            }
        });
        LinearLayout.LayoutParams dbp = new LinearLayout.LayoutParams(dp(48), dp(48));
        dbp.rightMargin = dp(4);
        dislikeBtn.setVisibility(localVideo ? View.GONE : View.VISIBLE);
        top.addView(dislikeBtn, dbp);
        if (!App.tv) {   // a TV has More, Home
            ImageView house = circle(R.drawable.ic_p_home, 40, () -> Home.goHome(this));
            top.addView(house);
        }
        overlay.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // -10  PLAY  +10
        LinearLayout cluster = new LinearLayout(this);
        cluster.setGravity(Gravity.CENTER);
        rew = skip(R.drawable.ic_p_replay, -10000);
        playPause = circle(R.drawable.ic_p_play, 68, this::toggle);
        playPause.setColorFilter(Color.WHITE);
        fwd = skip(R.drawable.ic_p_forward, 10000);
        cluster.addView(rew);
        cluster.addView(playPause);
        cluster.addView(fwd);
        overlay.addView(cluster, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        bar.setPadding(pad, dp(30), pad, dp(10));
        bottomBar = bar;
        bar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xCC000000}));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        seek = new SeekBar(this);
        seek.setFocusable(false);
        seek.setPadding(dp(14), dp(14), dp(14), dp(14));   // a finger-sized strip to grab
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(Home.ACCENT));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(Home.ACCENT));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean user) {
                if (user) pending = p;
            }

            @Override public void onStartTrackingTouch(SeekBar s) { dragging = true; }

            @Override public void onStopTrackingTouch(SeekBar s) { dragging = false; commitSeek(); }
        });
        time = new TextView(this);
        time.setTextColor(Color.WHITE);
        time.setTextSize(14);
        time.setPadding(0, 0, dp(10), 0);
        row.addView(time);
        row.addView(seek, new LinearLayout.LayoutParams(0, -2, 1));
        timeTotal = new TextView(this);
        timeTotal.setTextColor(Color.WHITE);
        timeTotal.setTextSize(14);
        timeTotal.setPadding(dp(10), 0, 0, 0);
        row.addView(timeTotal);
        bar.addView(row);
        // One row of icon buttons: Previous / Next episode, Quality, Audio, Sub / Dub, Episodes, Servers, Subtitles, More (speed,
        // boosts, zoom, from the start), Cast, Full screen. What each is set to shows under the title. Down puts the remote on them.
        chipRow = new LinearLayout(this);
        chipRow.setGravity(Gravity.CENTER);
        chipRow.setPadding(0, dp(4), 0, dp(4));   // room for the focus ring, top and bottom
        chipRow.setClipChildren(false);
        chipRow.setClipToPadding(false);
        bar.setClipChildren(false);
        chipPrev = chip(R.drawable.ic_p_prev, () -> { int[] n = episodeStep(-1); if (n != null) playEpisode(n[0], n[1]); else if (hasLocalStep(-1)) stepLocalPlaylist(-1); else playChannel(channelStep(-1)); });
        chipNext = chip(R.drawable.ic_p_next, () -> { int[] n = episodeStep(1); if (n != null) playEpisode(n[0], n[1]); else if (hasLocalStep(1)) stepLocalPlaylist(1); else playChannel(channelStep(1)); });
        chipQuality = chip(R.drawable.ic_p_quality, this::pickQuality);
        chipAudio = chip(R.drawable.ic_p_language, this::openAudioPicker);
        chipDub = chip(R.drawable.ic_p_language, this::pickSubDub);
        chipEpisodes = chip(R.drawable.ic_p_episodes, () -> {
            if (shelfOpen) { closePanel(); return; }   // pressed again: the strip closes
            if (sibs.size() > 1) channelsShelf(); else if (seriesInfo != null) episodesPanel(); else moreShelf();
        });
        chipServers = chip(R.drawable.ic_p_servers, () -> pickServer());
        chipSubs = chip(R.drawable.ic_p_subs, this::openSubsPicker);
        chipYtInfo = chip(R.drawable.ic_info, this::showYouTubeInfoAndCommentsSheet);
        chipDownload = chip(R.drawable.ic_download, this::confirmDownload);
        chipFav = chip(R.drawable.ic_heart, this::toggleCurrentFavorite);
        chipMore = chip(R.drawable.ic_p_tune, this::more);
        chipCast = chip(R.drawable.ic_p_cast, () -> { if (casting != null) openRemote(); else pickTv(); });
        chipLocalParty = chip(R.drawable.ic_p_episodes, () -> { if (localPartyUi != null) localPartyUi.toggle(); });
        chipRotate = chip(R.drawable.ic_p_fullscreen, () -> {
            manualOrientation = true;
            setRequestedOrientation(landscape()
                ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        });
        bar.addView(chipRow, new LinearLayout.LayoutParams(-1, -2));
        overlay.addView(bar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        controls = overlay;
        root.addView(overlay, new FrameLayout.LayoutParams(-1, -1));
        tip = new TextView(this);
        tip.setTextColor(Color.WHITE);
        tip.setTextSize(14);
        tip.setSingleLine();
        tip.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable tbg = new GradientDrawable();
        tbg.setCornerRadius(dp(8));
        tbg.setColor(0xFF0B1120);   // solid: it can sit over the LIVE mark
        tip.setBackground(tbg);
        tip.setVisibility(View.GONE);
        overlay.addView(tip, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));

        // Skip intro / Skip recap / Next episode: bottom right, over the picture, also while the controls are hidden
        skipBtn = new TextView(this);
        skipBtn.setTextColor(Color.WHITE);
        skipBtn.setTextSize(15);
        skipBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        skipBtn.setPadding(dp(18), dp(9), dp(18), dp(9));
        skipBtn.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_p_next, 0, 0, 0);
        skipBtn.setCompoundDrawablePadding(dp(6));
        skipBtn.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        GradientDrawable sbg = new GradientDrawable(), sfocus = new GradientDrawable();   // the same faint dark backdrop as the play buttons, with a thin edge
        sbg.setCornerRadius(dp(22));
        sbg.setColor(0x73000000);
        sbg.setStroke(dp(1), 0x59FFFFFF);
        sfocus.setCornerRadius(dp(22));
        sfocus.setColor(0x73000000);
        sfocus.setStroke(dp(2), Color.WHITE);   // the remote is on it
        android.graphics.drawable.StateListDrawable sstates = new android.graphics.drawable.StateListDrawable();
        sstates.addState(new int[]{android.R.attr.state_focused}, sfocus);
        sstates.addState(new int[0], sbg);
        skipBtn.setBackground(sstates);
        skipBtn.setFocusable(true);
        skipBtn.setDefaultFocusHighlightEnabled(false);
        skipBtn.setVisibility(View.GONE);
        skipBtn.setOnClickListener(v -> pressSkip());
        FrameLayout.LayoutParams skp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        skp.setMargins(0, 0, dp(24), dp(150));
        root.addView(skipBtn, skp);

        // The debug overlay: monospace, a panel down the whole right edge, never takes a touch (the controls under it still work)
        debug = new TextView(this);
        debug.setTypeface(android.graphics.Typeface.MONOSPACE);
        debug.setTextSize(App.tv ? 13 : 10.5f);
        debug.setTextColor(0xFFE8E8E8);
        debug.setBackgroundColor(0x99000000);
        debug.setPadding(dp(8), dp(5), dp(8), dp(5));
        debug.setClickable(false);
        debug.setFocusable(false);
        debug.setVisibility(View.GONE);
        root.addView(debug, new FrameLayout.LayoutParams(-2, -1, Gravity.END));

        if (android.os.Build.VERSION.SDK_INT >= 28) getWindow().getAttributes().layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        root.setOnApplyWindowInsetsListener((v, in) -> {
            int l = 0, t = 0, r = 0, bt = 0;
            if (android.os.Build.VERSION.SDK_INT >= 28 && in.getDisplayCutout() != null) {
                l = in.getDisplayCutout().getSafeInsetLeft();
                t = in.getDisplayCutout().getSafeInsetTop();
                r = in.getDisplayCutout().getSafeInsetRight();
                bt = in.getDisplayCutout().getSafeInsetBottom();
            }
            cutTop = t;
            cutRight = r;
            debug.setPadding(dp(8), dp(10) + t, dp(8) + r, dp(10) + bt);   // clear of a camera cutout and the bottom edge
            int pad2 = dp(16);
            topBar.setPadding(dp(4) + l, dp(10) + t, pad2 + r, dp(26));
            bottomBar.setPadding(pad2 + l, dp(30), pad2 + r, dp(10) + bt);
            return in;
        });
        root.setOnClickListener(v -> { if (panel != null) closePanel(); else if (controls.getVisibility() == View.VISIBLE) hideControls(); else showControls(); });
        root.setOnTouchListener(this::swipe);
        setContentView(root);
        localPartyUi = new LocalWatchPartyUi(this, root, new LocalWatchPartyUi.HostCallbacks() {
            @Override public String currentTitle() { return title != null ? String.valueOf(title.getText()) : ""; }
            @Override public long currentPositionMs() { return posMs(); }
            @Override public boolean isPlayingNow() { return PlayerActivity.this.isPlayingNow(); }
            @Override public void onRemoteSync(LocalWatchPartyManager.SyncState st) {
                applyRemoteLocalPartySync(st);
            }
        });
        if (getIntent() != null && getIntent().getBooleanExtra("openLocalParty", false)) {
            root.post(() -> {
                if (isFinishing() || isDestroyed() || localPartyUi == null) return;
                if (getIntent().getBooleanExtra("partyHost", false) && !LocalWatchPartyManager.isActive()) {
                    LocalWatchPartyManager.startHost(this, title != null ? String.valueOf(title.getText()) : "Fiesta Local", true, true);
                }
                localPartyUi.show();
            });
        }
        root.setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void applyRemoteLocalPartySync(LocalWatchPartyManager.SyncState st) {
        if (!hasPlayer() || st == null) return;
        suppressPartySync = true;
        try {
            long target = Math.max(0L, st.getPosMs());
            long drift = Math.abs(posMs() - target);
            if ("seek".equals(st.getAction()) || drift > 1500L) {
                seekToMs(target);
            }
            if ("play".equals(st.getAction()) && !isPlayingNow()) {
                playNow();
            } else if ("pause".equals(st.getAction()) && isPlayingNow()) {
                pauseNow();
            } else if ("heartbeat".equals(st.getAction())) {
                if (st.getPlaying() && !isPlayingNow()) playNow();
                else if (!st.getPlaying() && isPlayingNow()) pauseNow();
            }
        } finally {
            suppressPartySync = false;
        }
    }

    // ---- swipe: up/down on left/right = brightness/volume, horizontal = scrub, pinch = zoom, 2-finger tap = play/pause ----

    float downX, downY, startLevel;
    int swipeKind;   // 0 undecided, 1 brightness, 2 volume, 3 horizontal scrub, -1 ignored
    private android.view.ScaleGestureDetector pinchDetector;
    private boolean pinchUsed;
    private long scrubStartMs, scrubTargetMs = -1L;
    private long twoFingerDownAt;
    private float twoFingerX0, twoFingerY0, twoFingerX1, twoFingerY1;
    private boolean twoFingerArmed;

    float brightnessNow() {
        float b = getWindow().getAttributes().screenBrightness;
        if (b >= 0) return b;
        try {
            return android.provider.Settings.System.getInt(getContentResolver(), android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f;
        } catch (android.provider.Settings.SettingNotFoundException e) {
            return 0.5f;
        }
    }

    float volumeNow() {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        int max = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
        float base = am.getStreamVolume(AudioManager.STREAM_MUSIC) / (float) max;
        if (base >= 0.99f && gestureBoostDb > 0) {
            return 1f + Math.min(2f, gestureBoostDb / 15f);
        }
        return base;
    }

    private android.view.GestureDetector taps;

    int holding;          // 1 = 2x forward, -1 = 2x back, 0 = not held
    float heldSpeed;
    long backTo;

    final Runnable backStep = new Runnable() {
        @Override public void run() {
            if (holding != -1 || !hasPlayer()) return;
            backTo = Math.max(0, backTo - 500);   // half a second back every quarter second: 2x
            seekToMs(backTo);
            if (backTo > 0) App.main.postDelayed(this, 250);
        }
    };

    void holdStart(boolean forward) {
        holding = forward ? 1 : -1;
        hideControls();   // just the picture and the 2x label while held
        notice.setText(forward ? "2x  \u25B6\u25B6" : "\u25C0\u25C0  2x");
        notice.setVisibility(View.VISIBLE);
        AppAudioEngine.playBoost(notice);
        App.main.removeCallbacks(hideNotice);
        if (forward) {
            heldSpeed = speedNow();
            setSpeedNow(2f);
        } else {
            backTo = posMs();
            App.main.post(backStep);
        }
    }

    void holdEnd() {
        if (holding == 1) setSpeedNow(heldSpeed);
        App.main.removeCallbacks(backStep);
        holding = 0;
        notice.setVisibility(View.GONE);
    }

    boolean swipe(View v, MotionEvent ev) {
        if (taps == null) taps = new android.view.GestureDetector(this, new android.view.GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            // Hold: the right half plays at 2x, the left half goes back at 2x, until you let go
            @Override public void onLongPress(MotionEvent e) {
                if (swipeKind != 0 || pinchUsed || !hasPlayer() || isLiveNow()) return;
                MotionEvent c = MotionEvent.obtain(e);   // not a tap any more: the controls stay as they are
                c.setAction(MotionEvent.ACTION_CANCEL);
                v.onTouchEvent(c);
                c.recycle();
                holdStart(e.getX() > v.getWidth() / 2f);
            }

            @Override public boolean onDoubleTap(MotionEvent e) {
                float third = v.getWidth() / 3f;
                AppAudioEngine.playTap(v);
                if (e.getX() < third) seekBy(-10000);
                else if (e.getX() > 2 * third) seekBy(10000);
                else toggle();
                return true;
            }
        });
        if (pinchDetector == null) {
            pinchDetector = new android.view.ScaleGestureDetector(this, new android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override public boolean onScaleBegin(android.view.ScaleGestureDetector det) {
                    return swipeKind == 0 && hasPlayer();
                }

                @Override public boolean onScale(android.view.ScaleGestureDetector det) {
                    float sf = det.getScaleFactor();
                    if (sf > 1.12f && zoom != 1) {
                        zoom = 1;
                        fit();
                        AppAudioEngine.playBoost(v);
                        say(App.t(ZOOMS[zoom]));
                        pinchUsed = true;
                        swipeKind = -1;
                        return true;
                    }
                    if (sf < 0.88f && zoom != 0) {
                        zoom = 0;
                        fit();
                        AppAudioEngine.playSwipe(v);
                        say(App.t(ZOOMS[zoom]));
                        pinchUsed = true;
                        swipeKind = -1;
                        return true;
                    }
                    return false;
                }
            });
        }

        int act = ev.getActionMasked();
        if (act == MotionEvent.ACTION_POINTER_DOWN && ev.getPointerCount() == 2) {
            twoFingerDownAt = SystemClock.uptimeMillis();
            twoFingerX0 = ev.getX(0); twoFingerY0 = ev.getY(0);
            twoFingerX1 = ev.getX(1); twoFingerY1 = ev.getY(1);
            twoFingerArmed = true;
            MotionEvent c = MotionEvent.obtain(ev);
            c.setAction(MotionEvent.ACTION_CANCEL);
            v.onTouchEvent(c);
            c.recycle();
        } else if (act == MotionEvent.ACTION_MOVE && twoFingerArmed && ev.getPointerCount() >= 2) {
            float d0 = Math.abs(ev.getX(0) - twoFingerX0) + Math.abs(ev.getY(0) - twoFingerY0);
            float d1 = Math.abs(ev.getX(1) - twoFingerX1) + Math.abs(ev.getY(1) - twoFingerY1);
            if (d0 > dp(24) || d1 > dp(24)) twoFingerArmed = false;
        } else if (act == MotionEvent.ACTION_POINTER_UP && twoFingerArmed && ev.getPointerCount() == 2) {
            twoFingerArmed = false;
            if (!pinchUsed && SystemClock.uptimeMillis() - twoFingerDownAt < 280L && hasPlayer()) {
                pinchUsed = true;
                swipeKind = -1;
                toggle();
                AppAudioEngine.playTap(v);
                return true;
            }
        }

        if (hasPlayer()) pinchDetector.onTouchEvent(ev);
        if (ev.getPointerCount() >= 2 && act == MotionEvent.ACTION_MOVE) {
            swipeKind = -1;
            return true;
        }
        if (pinchUsed) {
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                pinchUsed = false;
                swipeKind = 0;
                twoFingerArmed = false;
            }
            return true;
        }

        taps.onTouchEvent(ev);
        if (holding != 0) {
            if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) holdEnd();
            return true;
        }
        switch (act) {
            case MotionEvent.ACTION_DOWN:
                downX = ev.getX();
                downY = ev.getY();
                swipeKind = 0;
                pinchUsed = false;
                twoFingerArmed = false;
                scrubTargetMs = -1L;
                lockWarnedThisSwipe = false;
                return false;
            case MotionEvent.ACTION_MOVE: {
                if (swipeKind < 0) return false;
                float dx = ev.getX() - downX, dy = ev.getY() - downY;
                if (swipeKind == 0) {
                    float slop = dp(12);
                    if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy)) {
                        long dur = durMs();
                        if (downY > dp(48) && downY < v.getHeight() - dp(48) && hasPlayer() && !isLiveNow() && dur > 0 && dur != C.TIME_UNSET) {
                            swipeKind = 3;
                            scrubStartMs = posMs();
                            scrubTargetMs = scrubStartMs;
                            MotionEvent c = MotionEvent.obtain(ev);
                            c.setAction(MotionEvent.ACTION_CANCEL);
                            v.onTouchEvent(c);
                            c.recycle();
                        } else {
                            swipeKind = -1;
                            return false;
                        }
                    } else if (Math.abs(dy) < slop) {
                        return false;
                    } else if (downX < dp(12) || downX > v.getWidth() - dp(12)) {
                        swipeKind = -1;
                        return false;
                    } else {
                        swipeKind = downX < v.getWidth() / 2f ? 1 : 2;
                        startLevel = swipeKind == 1 ? brightnessNow() : volumeNow();
                        MotionEvent c = MotionEvent.obtain(ev);   // the view saw a press: end it so it does not count as a tap
                        c.setAction(MotionEvent.ACTION_CANCEL);
                        v.onTouchEvent(c);
                        c.recycle();
                    }
                }
                if (swipeKind == 3) {
                    long dur = durMs();
                    long spanMs = Math.min(Math.max(dur, 60_000L), 180_000L);
                    long deltaMs = Math.round((dx / Math.max(1f, v.getWidth() * 0.85f)) * spanMs);
                    scrubTargetMs = Math.max(0L, Math.min(dur, scrubStartMs + deltaMs));
                    long diffSec = (scrubTargetMs - scrubStartMs) / 1000L;
                    gestureIcon.setImageResource(diffSec >= 0 ? R.drawable.ic_p_forward : R.drawable.ic_p_replay);
                    gestureFill.setBackground(Home.rounded(Home.ACCENT_LIGHT, dp(4)));
                    float fillRatio = dur > 0 ? Math.max(0f, Math.min(1f, scrubTargetMs / (float) dur)) : 0f;
                    gestureFill.getLayoutParams().height = Math.max(0, Math.round(fillRatio * dp(GESTURE_BAR_DP)));
                    gestureFill.requestLayout();
                    gestureText.setText((diffSec >= 0 ? "+" : "") + diffSec + "s · " + clock(scrubTargetMs));
                    FrameLayout.LayoutParams gl = (FrameLayout.LayoutParams) gesture.getLayoutParams();
                    gl.gravity = Gravity.CENTER;
                    gl.setMargins(0, 0, 0, 0);
                    gesture.setLayoutParams(gl);
                    gesture.setVisibility(View.VISIBLE);
                    return true;
                }
                float level;
                float maxScale = swipeKind == 1 ? 1f : 3f;
                if (swipeKind == 1) {
                    level = Math.max(0.01f, Math.min(1f, startLevel - dy / (v.getHeight() * 0.7f)));
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    lp.screenBrightness = level;
                    getWindow().setAttributes(lp);
                    gestureFill.setBackground(Home.rounded(Home.ACCENT, dp(4)));
                } else {
                    float rawLevel = startLevel - dy / (v.getHeight() * 0.50f);
                    level = Math.max(0f, Math.min(maxScale, rawLevel));
                    AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
                    int maxVol = Math.max(1, am.getStreamMaxVolume(AudioManager.STREAM_MUSIC));
                    if (level <= 1f) {
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, Math.round(level * maxVol), 0);
                        if (gestureBoostDb != 0) {
                            gestureBoostDb = 0;
                            applyBoost(false);
                        }
                        gestureFill.setBackground(Home.rounded(Home.ACCENT, dp(4)));
                    } else {
                        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) != maxVol) {
                            am.setStreamVolume(AudioManager.STREAM_MUSIC, maxVol, 0);
                        }
                        int nextBoost = Math.max(0, Math.min(BOOST_ULTRA_MAX, Math.round((level - 1f) * 15f)));
                        if (nextBoost != gestureBoostDb) {
                            gestureBoostDb = nextBoost;
                            applyBoost(false);
                        }
                        gestureFill.setBackground(Home.rounded(level > 2f ? 0xFFEC4899 : Home.AMBER, dp(4)));
                    }
                }
                gestureIcon.setImageResource(swipeKind == 1 ? R.drawable.ic_p_sun : R.drawable.ic_p_volume);
                float fillRatio = swipeKind == 1 ? level : (level / maxScale);
                gestureFill.getLayoutParams().height = Math.max(0, Math.round(fillRatio * dp(GESTURE_BAR_DP)));
                gestureFill.requestLayout();
                gestureText.setText(Math.round(level * 100) + "%");
                FrameLayout.LayoutParams gl = (FrameLayout.LayoutParams) gesture.getLayoutParams();
                gl.gravity = (swipeKind == 1 ? Gravity.START : Gravity.END) | Gravity.CENTER_VERTICAL;
                gl.setMargins(dp(48), 0, dp(48), 0);
                gesture.setLayoutParams(gl);
                gesture.setVisibility(View.VISIBLE);
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                int kind = swipeKind;
                swipeKind = 0;
                twoFingerArmed = false;
                lockWarnedThisSwipe = false;
                if (kind == 3) {
                    if (act == MotionEvent.ACTION_UP && scrubTargetMs >= 0L && hasPlayer()) {
                        seekToMs(scrubTargetMs);
                        AppAudioEngine.playSwipe(v);
                    }
                    scrubTargetMs = -1L;
                    App.main.postDelayed(() -> gesture.setVisibility(View.GONE), 600);
                    return true;
                }
                boolean was = kind > 0;
                if (was) {
                    AppAudioEngine.playSwipe(v);
                    App.main.postDelayed(() -> gesture.setVisibility(View.GONE), 600);
                }
                return was;
            }
            default:
                return swipeKind > 0;
        }
    }

    /** A round icon button. Its name shows on a long press (phone) and is read out by TalkBack. */
    LinearLayout chip(int icon, Runnable action) {
        LinearLayout t = new LinearLayout(this);
        t.setGravity(Gravity.CENTER);
        ImageView img = new ImageView(this);
        img.setImageResource(icon);
        img.setColorFilter(Color.WHITE);
        t.addView(img, new LinearLayout.LayoutParams(dp(24), dp(24)));
        android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
        GradientDrawable focused = new GradientDrawable(), pressed = new GradientDrawable();
        focused.setShape(GradientDrawable.OVAL);
        pressed.setShape(GradientDrawable.OVAL);
        focused.setColor(0x40FFFFFF);   // the remote's place: the app's white ring
        focused.setStroke(dp(2), Color.WHITE);
        pressed.setColor(0x33FFFFFF);
        bg.addState(new int[]{android.R.attr.state_focused}, focused);
        bg.addState(new int[]{android.R.attr.state_pressed}, pressed);
        t.setBackground(bg);
        t.setClickable(true);
        t.setFocusable(false);
        t.setOnClickListener(v -> { AppAudioEngine.playTap(v); showControls(); action.run(); });
        t.setOnFocusChangeListener((v, has) -> { if (has) showTip(v); else if (!inRow()) tip.setVisibility(View.GONE); });
        chips.add(t);
        return t;
    }

    /** A white rounded badge with the letters cut out of it, like the CC icon: "SUB", "DUB". */
    android.graphics.drawable.Drawable badge(String text) {
        int w = dp(30), h = dp(20);
        android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas c = new android.graphics.Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        c.drawRoundRect(0, 0, w, h, dp(4), dp(4), p);
        p.setXfermode(new android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR));
        p.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD));
        p.setTextSize(dp(11));
        p.setTextAlign(android.graphics.Paint.Align.CENTER);
        p.setLetterSpacing(0.04f);
        android.graphics.Paint.FontMetrics fm = p.getFontMetrics();
        c.drawText(text, w / 2f, h / 2f - (fm.ascent + fm.descent) / 2, p);
        return new android.graphics.drawable.BitmapDrawable(getResources(), b);
    }

    /** Show or hide a button and give it its name (long press, TalkBack). What it is set to shows in the line under the title. */
    void show(LinearLayout t, boolean visible, String label) {
        t.setVisibility(visible ? View.VISIBLE : View.GONE);
        t.setContentDescription(label);
        t.setTooltipText(label);
        if (t == tipFor && tip.getVisibility() == View.VISIBLE) showTip(t);   // the state changed under the remote (subtitles off): the label above follows
    }

    static void show(TextView t, boolean visible, String text) {
        t.setVisibility(visible ? View.VISIBLE : View.GONE);
        t.setText(text);
    }

    /** "German", "English 5.1", "English · Commentary": the language first; a stream's own name only when it says more ("stream_4" doesn't). */
    static String labelOf(androidx.media3.common.Format f, int numbered, int n) {
        String lang = f.language != null && !f.language.equals("und") ? new Locale(f.language).getDisplayLanguage() : null;
        String label = f.label == null || f.label.matches("(?i)(stream|audio|track|subtitles?|text)[ _-]?\\d*") ? null : f.label;
        String name = lang == null ? (label != null ? label : App.t(numbered, n))
            : label == null || label.toLowerCase(Locale.ROOT).contains(lang.toLowerCase(Locale.ROOT)) ? (label != null ? label : lang) : lang + " \u00B7 " + label;
        return f.channelCount > 2 ? name + " " + (f.channelCount == 6 ? "5.1" : f.channelCount == 8 ? "7.1" : f.channelCount + "ch") : name;
    }

    /** "1080p" for 1080, "4K" for 2160 and up, "" when unknown. */
    static String heightLabel(int h) {
        return h <= 0 ? "" : h >= 2160 ? "4K" : h + "p";
    }

    /** "1080p60": the height and, when the frame rate is known, the rate rounded (23.976 is 24, 59.94 is 60). */
    static String qualityLabel(int h, float fps) {
        String base = heightLabel(h);
        return base.isEmpty() || fps <= 0 ? base : base + Math.round(fps);
    }

    // The stream's frame rate, read off the frames' own timestamps: the shortest gap between two frames in a row. A slow decoder that
    // drops frames makes the gaps longer, never shorter, so the shortest gap is still the true frame duration.
    volatile float measuredFps;

    // The debug overlay (More, Debug overlay): PlayerStats keeps the numbers, the text refreshes once a second while it is on
    final PlayerStats stats = new PlayerStats();
    TextView debug;
    boolean debugOn;
    final long createdAt = SystemClock.elapsedRealtime();
    long readyAt;   // the first time the video was ready to play, for "opened in"
    final Runnable debugTick = new Runnable() {
        @Override public void run() {
            if (!debugOn || !hasPlayer() || isFinishing() || offScreen) return;
            debug.setText(usingVlc ? stats.vlcText(vlcPlayer, PlayerActivity.this) : stats.text(player, PlayerActivity.this));
            App.main.postDelayed(this, 1000);
        }
    };

    void setDebug(boolean on) {
        debugOn = on;
        App.prefs.edit().putBoolean("playerDebug", on).apply();
        debug.setVisibility(on && !inPip ? View.VISIBLE : View.GONE);
        App.main.removeCallbacks(debugTick);
        if (on) debugTick.run();
    }
    private long fpsLastUs = -1, fpsMinGapUs = Long.MAX_VALUE;
    private int fpsFrames;
    static final float[] RATES = {23.976f, 24, 25, 29.97f, 30, 48, 50, 59.94f, 60, 100, 119.88f, 120};
    final androidx.media3.exoplayer.video.VideoFrameMetadataListener fpsMeter = (ptsUs, releaseNs, format, media) -> {
        long gap = ptsUs - fpsLastUs;
        fpsLastUs = ptsUs;
        if (gap > 4000 && gap < 200000) fpsMinGapUs = Math.min(fpsMinGapUs, gap);   // 5 to 250 frames a second; seeks and splices give odd gaps
        if (++fpsFrames < 40 || fpsMinGapUs == Long.MAX_VALUE) return;
        float fps = 1_000_000f / fpsMinGapUs, best = fps;
        for (float r : RATES) if (Math.abs(r - fps) / r < 0.03f) best = r;   // snap to a standard rate
        measuredFps = Math.max(measuredFps, best);   // a decoder that falls behind only ever reads low: keep the highest reading for this quality
        fpsMinGapUs = Long.MAX_VALUE;
        fpsFrames = 0;
    };

    // What each button shows right now: the actual quality, audio, subtitles, speed, zoom, server and episode
    void refreshChips() {
        if (!hasPlayer()) return;
        WebActivity page = WebActivity.active;
        String cur = "";
        if (page != null) for (String[] v : page.servers.values()) if (!v[1].isEmpty()) cur = v[0];
        show(chipServers, page != null && !page.servers.isEmpty(), cur.isEmpty() ? App.t(R.string.player_servers) : App.t(R.string.player_servers_now, cur));

        int video = 0, audio = 0, text = 0;
        String audioNow = "", textNow = null, h = "";
        boolean manual = false;
        String pq = "";
        if (page != null) for (String[] v : page.qualities.values()) if (!v[1].isEmpty()) pq = v[0];

        if (usingVlc && vlcPlayer != null) {
            org.videolan.libvlc.MediaPlayer.TrackDescription[] at = vlcPlayer.getAudioTracks();
            int curA = vlcPlayer.getAudioTrack();
            if (at != null) {
                for (org.videolan.libvlc.MediaPlayer.TrackDescription d : at) {
                    if (d.id < 0) continue;
                    audio++;
                    if (d.id == curA) audioNow = d.name;
                }
            }
            org.videolan.libvlc.MediaPlayer.TrackDescription[] st = vlcPlayer.getSpuTracks();
            int curS = vlcPlayer.getSpuTrack();
            if (st != null) {
                for (org.videolan.libvlc.MediaPlayer.TrackDescription d : st) {
                    if (d.id < 0) continue;
                    text++;
                    if (d.id == curS) textNow = d.name;
                }
            }
            h = "LibVLC";
            show(chipQuality, page != null && !page.qualities.isEmpty(),
                App.t(R.string.player_quality_now, pq.isEmpty() ? h : pq));
        } else if (player != null) {
            Tracks t = player.getCurrentTracks();
            for (Tracks.Group g : t.getGroups()) {
                for (int i = 0; i < g.length; i++) {
                    if (!g.isTrackSupported(i)) continue;
                    if (g.getType() == C.TRACK_TYPE_VIDEO) video++;
                    else if (g.getType() == C.TRACK_TYPE_AUDIO) { audio++; if (g.isTrackSelected(i)) audioNow = labelOf(g.getTrackFormat(i), R.string.player_audio_n, audio); }
                    else if (g.getType() == C.TRACK_TYPE_TEXT) { text++; if (g.isTrackSelected(i)) textNow = labelOf(g.getTrackFormat(i), R.string.player_subs_n, text); }
                }
            }
            for (TrackSelectionOverride o : player.getTrackSelectionParameters().overrides.values()) if (o.getType() == C.TRACK_TYPE_VIDEO) manual = true;
            androidx.media3.common.Format vf = player.getVideoFormat();
            float rate = vf != null && vf.frameRate > 0 ? vf.frameRate : measuredFps;
            h = vf == null ? "" : qualityLabel(vf.height, rate);
            if (video <= 1 && page != null && !page.qualities.isEmpty()) {
                show(chipQuality, true, App.t(R.string.player_quality_now, pq.isEmpty() ? (h.isEmpty() ? App.t(R.string.player_auto) : h) : pq));
            } else {
                boolean hasYtQuals = video <= 1 && ytQualityCandidates().size() > 1;
                show(chipQuality, video > 1 || hasYtQuals,
                    App.t(R.string.player_quality_now, manual ? h : h.isEmpty() ? App.t(R.string.player_auto) : App.t(R.string.player_auto_quality, h)));
            }
        }
        boolean hasYtMultiAudio = !usingVlc && ytAudioUrls.size() > 1;
        if (hasYtMultiAudio && (audio <= 1 || !activeYtAudioLabel.isEmpty())) {
            audioNow = !activeYtAudioLabel.isEmpty() ? activeYtAudioLabel : "Audio YouTube";
        }
        show(chipAudio, audio > 1 || hasYtMultiAudio, App.t(R.string.player_audio_now, audioNow));
        boolean subsOn = textNow != null;
        String off = App.t(R.string.player_off);
        show(chipSubs, text > 0 || canSearchSubs() || activeRawSub != null, App.t(R.string.player_subs_now, subsOn ? textNow : off));
        float sp = speedNow();
        boolean isYtVideo = getIntent() != null && getIntent().hasExtra("ytId") && !String.valueOf(getIntent().getStringExtra("ytId")).isEmpty();
        if (chipYtInfo != null) show(chipYtInfo, isYtVideo, "Descripción y Comentarios YT");
        show(chipDownload, canDownload(), App.t(R.string.player_download));
        boolean canFav = canFavoriteCurrent();
        boolean favNow = canFav && isCurrentFavorite();
        if (chipFav != null) {
            ((ImageView) chipFav.getChildAt(0)).setColorFilter(favNow ? 0xFFF43F5E : Color.WHITE);
        }
        show(chipFav, canFav, App.t(favNow ? R.string.player_fav_on : R.string.player_fav_off));
        show(chipMore, true, App.t(R.string.player_more));
        int[] next = episodeStep(1), prev = episodeStep(-1);
        Iptv.Channel up = channelStep(1), dn = channelStep(-1);   // a live channel: the same three buttons move through its category
        boolean locPrev = hasLocalStep(-1), locNext = hasLocalStep(1);
        show(chipPrev, prev != null || dn != null || locPrev, prev != null ? App.t(R.string.player_prev_episode, prev[0], prev[1]) : locPrev ? localStepTitle(-1) : dn != null ? dn.name : "");
        boolean movie = seriesInfo == null && !isIptvIntent();   // a movie: the same button offers other movies
        show(chipEpisodes, seriesInfo != null || up != null || movie, App.t(up != null ? R.string.player_channels : movie ? R.string.player_more_watch : R.string.player_episodes));
        show(chipNext, next != null || up != null || locNext, next != null ? App.t(R.string.player_next_episode, next[0], next[1]) : locNext ? localStepTitle(1) : up != null ? up.name : "");
        String sd = subDubNow();
        show(chipDub, subDub().size() >= 2, App.t(R.string.player_sub_dub, sd));
        if (!sd.equals(chipDub.getTag())) {   // its icon says which: SUB or DUB (or the first letters of another, like HIN)
            chipDub.setTag(sd);
            ImageView img = (ImageView) chipDub.getChildAt(0);
            img.setImageDrawable(badge(sd.isEmpty() ? "SUB" : sd.substring(0, Math.min(3, sd.length())).toUpperCase(Locale.ROOT)));
            img.getLayoutParams().width = dp(30);
            img.requestLayout();
        }
        show(chipCast, true, casting != null ? App.t(R.string.cast_playing_on, casting) : App.t(R.string.cast_to_tv));
        if (chipLocalParty != null) {
            boolean partyOn = LocalWatchPartyManager.isActive();
            ((ImageView) chipLocalParty.getChildAt(0)).setColorFilter(partyOn ? 0xFF38BDF8 : Color.WHITE);
            show(chipLocalParty, true, partyOn ? ("Fiesta Local (" + LocalWatchPartyManager.peerCount() + ")") : "Fiesta Local");
        }
        // Under the title: the episode, then what is picked (quality, audio, Sub / Dub, subtitles, server)
        List<String> info = new ArrayList<>();
        if (!epText.isEmpty()) info.add(epText);
        String q = !pq.isEmpty() ? pq : h;
        if (!q.isEmpty()) info.add(q);
        if (audio > 1 && !audioNow.isEmpty()) info.add(audioNow);   // only when there is a choice ("Audio 1" says nothing)
        if (subDub().size() >= 2) info.add(sd);
        if (subsOn) info.add("CC " + textNow);
        if (!cur.isEmpty()) info.add(cur);
        if (sp != 1f) info.add(speedLabel(sp));
        epLine.setText(String.join("  \u00B7  ", info));
        epLine.setVisibility(info.isEmpty() ? View.GONE : View.VISIBLE);
        ((ImageView) chipRotate.getChildAt(0)).setImageResource(landscape() ? R.drawable.ic_p_fullscreen_exit : R.drawable.ic_p_fullscreen);
        show(chipRotate, !App.tv, App.t(landscape() ? R.string.player_portrait : R.string.player_full_screen));
        fitChips();
    }

    // One compact centred row of icon buttons; on a narrow screen they shrink to fit, never wrapping.
    // Rebuilt only when what is shown changes, so the remote keeps its place.
    void fitChips() {
        StringBuilder key = new StringBuilder(landscape() ? "L" : "P");
        for (LinearLayout c : chips) key.append(c.getVisibility() == View.VISIBLE ? '1' : '0');
        if (key.toString().equals(chipLayoutKey)) return;
        chipLayoutKey = key.toString();
        View had = getCurrentFocus();
        chipRow.removeAllViews();
        int n = 0;
        for (LinearLayout c : chips) if (c.getVisibility() == View.VISIBLE) n++;
        int max = getResources().getDisplayMetrics().widthPixels - 2 * dp(24);
        int size = n == 0 ? dp(48) : Math.min(dp(48), max / n);
        // Left: what moves between videos (Previous, Next, Episodes or Channels). Right: how this one plays (quality, audio, subtitles, More...)
        List<LinearLayout> order = new ArrayList<>(java.util.Arrays.asList(chipPrev, chipNext, chipEpisodes));
        for (LinearLayout c : chips) if (!order.contains(c)) order.add(c);
        for (int i = 0; i < order.size(); i++) {
            LinearLayout c = order.get(i);
            if (c.getParent() instanceof android.view.ViewGroup) ((android.view.ViewGroup) c.getParent()).removeView(c);
            if (i == 3) chipRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));   // the gap between the two groups
            if (c.getVisibility() == View.VISIBLE) chipRow.addView(c, new LinearLayout.LayoutParams(size, size));
        }
        if (had != null && chips.contains(had)) had.requestFocus();
    }

    /** The focused button's name in a small label just above it (a remote has no long press for the tooltip). */
    void showTip(View v) {
        CharSequence name = v.getContentDescription();
        if (name == null || name.length() == 0) { tip.setVisibility(View.GONE); return; }
        tipFor = v;
        tip.setText(name);
        tip.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int[] at = new int[2], base = new int[2];
        v.getLocationInWindow(at);
        controls.getLocationInWindow(base);
        int w = tip.getMeasuredWidth(), x = at[0] - base[0] + v.getWidth() / 2 - w / 2;
        tip.setTranslationX(Math.max(dp(8), Math.min(controls.getWidth() - w - dp(8), x)));
        tip.setTranslationY(at[1] - base[1] - tip.getMeasuredHeight() - dp(6));
        tip.setVisibility(View.VISIBLE);
    }

    // Put the remote on the action row (on) or give it back to play/seek (off)
    void rowFocus(boolean on) {
        LinearLayout first = null;
        for (LinearLayout c : chips) {
            c.setFocusableInTouchMode(on);   // the emulator/phone may be in touch mode; focus must still work
            c.setFocusable(on);
            if (on && first == null && c.getVisibility() == View.VISIBLE) first = c;
        }
        if (on) { showControls(); if (first != null) first.requestFocus(); }
    }

    boolean inRow() {
        View f = getCurrentFocus();
        return controls.getVisibility() == View.VISIBLE && f != null && chips.contains(f);
    }

    // The stream's own requests go through WARP like the page's did (and straight out for LAN or a site on the bypass list)
    void routeThroughWarp() {
        previousProxy = ProxySelector.getDefault();
        ProxySelector.setDefault(new ProxySelector() {
            @Override public List<Proxy> select(URI uri) {
                return Collections.singletonList(Warp.proxyFor(uri.getHost()));
            }

            @Override public void connectFailed(URI uri, SocketAddress a, IOException e) { }
        });
    }

    void startPlayer(String url) {
        activeUrl = url;
        manualAudioTrackChosen = false;
        manualSubTrackChosen = false;
        openSubsFallbackTriggered = false;
        activeMime = getIntent().hasExtra("mime") ? String.valueOf(getIntent().getStringExtra("mime")) : "";
        activeYtAudioUrl = getIntent().hasExtra("ytAudioUrl") ? String.valueOf(getIntent().getStringExtra("ytAudioUrl")) : "";
        activeYtAudioLabel = getIntent().hasExtra("ytAudioLabel") ? String.valueOf(getIntent().getStringExtra("ytAudioLabel")) : "";
        if ("null".equals(activeMime)) activeMime = "";
        if ("null".equals(activeYtAudioUrl)) activeYtAudioUrl = "";
        if ("null".equals(activeYtAudioLabel)) activeYtAudioLabel = "";
        ytAudioUrls.clear();
        ytAudioMimes.clear();
        ytAudioLangs.clear();
        ytAudioLabels.clear();
        YouTubeEngine.PlaybackPayload ytPayload = YouTubeEngine.peekPlaybackPayload(getIntent().getStringExtra("ytPayloadId"));
        ArrayList<String> au = getIntent().getStringArrayListExtra("ytAudioUrls");
        ArrayList<String> am = getIntent().getStringArrayListExtra("ytAudioMimes");
        ArrayList<String> al = getIntent().getStringArrayListExtra("ytAudioLangs");
        ArrayList<String> an = getIntent().getStringArrayListExtra("ytAudioLabels");
        if ((au == null || au.isEmpty()) && ytPayload != null && !ytPayload.audioUrls.isEmpty()) {
            au = new ArrayList<>(ytPayload.audioUrls);
            am = new ArrayList<>(ytPayload.audioMimes);
            al = new ArrayList<>(ytPayload.audioLangs);
            an = new ArrayList<>(ytPayload.audioLabels);
        }
        if (au != null) {
            for (int i = 0; i < au.size(); i++) {
                String u = au.get(i);
                if (u == null || u.isEmpty()) continue;
                ytAudioUrls.add(u);
                ytAudioMimes.add(am != null && i < am.size() ? am.get(i) : "audio/mp4");
                ytAudioLangs.add(al != null && i < al.size() ? al.get(i) : "");
                ytAudioLabels.add(an != null && i < an.size() && !an.get(i).isEmpty() ? an.get(i) : ("Pista " + (i + 1)));
            }
        }
        PlaybackFailoverManager.FailoverSession initFs = PlaybackFailoverManager.getOrCreateFromIntent(getIntent());
        failoverSessionId = initFs != null ? initFs.id : "";
        lastValidPositionMs = 0L;
        pendingFailoverSeekMs = -1L;
        failoverInProgress = false;
        activeYtDetail = null;

        Log.i(TAG, "stream " + url + " headers " + getIntent().getStringExtra("headers"));
        streamHeaders.clear();
        streamUa = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36";
        try {
            JSONObject h = new JSONObject(getIntent().getStringExtra("headers"));
            for (java.util.Iterator<String> it = h.keys(); it.hasNext(); ) {
                String k = it.next();
                if (k.equalsIgnoreCase("User-Agent")) streamUa = h.getString(k); else streamHeaders.put(k, h.getString(k));
            }
        } catch (Exception ignored) { }

        List<MediaItem.SubtitleConfiguration> subs = subList = new ArrayList<>();
        List<String> found = getIntent().getStringArrayListExtra("subs");
        List<String> subLabels = getIntent().getStringArrayListExtra("subLabels");
        List<String> subLangs = getIntent().getStringArrayListExtra("subLangs");
        if ((found == null || found.isEmpty()) && ytPayload != null && !ytPayload.subs.isEmpty()) {
            found = ytPayload.subs;
            subLabels = ytPayload.subLabels;
            subLangs = ytPayload.subLangs;
        }
        for (int i = 0; found != null && i < found.size(); i++) {
            String s = found.get(i);
            String label = (subLabels != null && i < subLabels.size() && subLabels.get(i) != null && !subLabels.get(i).isEmpty())
                ? subLabels.get(i)
                : App.t(R.string.player_subs_file, i + 1, fileName(s));
            MediaItem.SubtitleConfiguration.Builder sb = new MediaItem.SubtitleConfiguration.Builder(Uri.parse(s))
                .setMimeType(Sniffer.path(s).endsWith(".srt") ? MimeTypes.APPLICATION_SUBRIP : MimeTypes.TEXT_VTT)
                .setLabel(label);
            if (subLangs != null && i < subLangs.size() && subLangs.get(i) != null && !subLangs.get(i).isEmpty()) {
                sb.setLanguage(subLangs.get(i));
            }
            subs.add(sb.build());
        }

        // Where to start: a server switch from the Servers button, else where this title was last left on any site or server
        Long at = null;
        if (!isIptvIntent()) {
            long saved = History.position(getIntent().getStringExtra("site"), getIntent().getStringExtra("pageTitle"), getIntent().getStringExtra("pageUrl"));
            if (saved > 0) at = saved;
        }
        if (at == null) at = resume.get(base);
        if (carryMs > 0 && SystemClock.elapsedRealtime() - carryAt < 45000) at = carryMs;
        carryMs = 0;
        if (getIntent().hasExtra("castAt")) at = getIntent().getLongExtra("castAt", 0);   // sent from a phone: carry on where it was
        startedAt = at == null ? 0 : at;
        if (at != null && at > 10000) say(App.t(R.string.player_resumed_at, clock(at)));

        if (shouldStartWithVlc(url)) {
            startLibVlc(url, startedAt);
        } else {
            startExoPlayer(url, startedAt);
        }
        setDebug(App.prefs.getBoolean("playerDebug", false));
        episodeLine();
        loadSeries();
        showControls();
        App.main.removeCallbacks(tick);
        App.main.post(tick);
        if (!receiverRegistered) {
            receiverRegistered = true;
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                pipToggle,
                new android.content.IntentFilter(PIP_TOGGLE),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            );
        }
    }

    void startExoPlayer(String url, long seekMs) {
        releaseVlcOnly();
        releaseExoOnly();
        usingVlc = false;
        videoCounted = false;
        if (vlcSubSurface != null) vlcSubSurface.setVisibility(View.GONE);
        boolean localProxy = url.startsWith("http://127.0.0.1:");
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory().setUserAgent(streamUa).setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(NetSpeedGuard.connectTimeoutMs(localProxy ? 15000 : 10000))
            .setReadTimeoutMs(NetSpeedGuard.readTimeoutMs(localProxy ? 45000 : 18000))
            .setDefaultRequestProperties(streamHeaders);
        DataSource.Factory web = new ResolvingDataSource.Factory(http, spec -> {
            String uri = spec.uri.toString();
            Map<String, String> extra = new java.util.HashMap<>();
            String cParam = YouTubeEngine.extractClientParam(uri);
            if (!cParam.isEmpty()) {
                try {
                    JSONObject h = new JSONObject(YouTubeEngine.headersJsonForStreamUrl(uri, streamUa));
                    String matchedUa = h.optString("User-Agent", "");
                    if (!matchedUa.isEmpty()) extra.put("User-Agent", matchedUa);
                } catch (Throwable ignored) { }
            }
            if (!streamHeaders.containsKey("Cookie")
                && !YouTubeEngine.isNativeAppUa(streamUa)
                && YouTubeEngine.shouldSendWebCookiesForStream(uri, "{}")) {
                String cookie = CookieManager.getInstance().getCookie(uri);
                if (cookie != null && !cookie.isEmpty()) {
                    extra.put("Cookie", cookie);
                }
            }
            return extra.isEmpty() ? spec : spec.withAdditionalHeaders(extra);
        });
        DataSource.Factory data = new androidx.media3.datasource.DefaultDataSource.Factory(this, web);

        String pathLow = Sniffer.path(url).toLowerCase(Locale.ROOT);
        boolean localUri = url.startsWith("file://") || url.startsWith("content://") || url.startsWith("/");
        boolean knownProgressive = pathLow.matches(".*\\.(mp4|m4v|webm|mkv|avi|mov|ts|3gp|mp3|m4a|aac|ogg|opus|wav|flac)$");
        String concreteMime = (activeMime != null && !activeMime.isEmpty() && !activeMime.endsWith("/*")) ? activeMime : "";
        String mime = !concreteMime.isEmpty() ? concreteMime
            : getIntent().getBooleanExtra("dash", false) ? MimeTypes.APPLICATION_MPD
            : pathLow.endsWith(".flv") ? MimeTypes.VIDEO_FLV
            : (pathLow.endsWith(".m3u8") || pathLow.endsWith(".m3u") || (!localUri && !knownProgressive)) ? MimeTypes.APPLICATION_M3U8
            : null;
        String safePlayUri = url.startsWith("/") ? Uri.fromFile(new java.io.File(url)).toString() : url;
        MediaItem.Builder item = mediaItem = new MediaItem.Builder().setUri(safePlayUri);
        if (mime != null && !mime.isEmpty()) item.setMimeType(mime);
        if (subList == null) subList = new ArrayList<>();
        item.setSubtitleConfigurations(subList);

        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this) {
            @Override protected void buildTextRenderers(android.content.Context c, androidx.media3.exoplayer.text.TextOutput out, android.os.Looper l, int mode,
                                                        ArrayList<androidx.media3.exoplayer.Renderer> list) {
                int from = list.size();
                super.buildTextRenderers(c, out, l, mode, list);
                for (int i = from; i < list.size(); i++) list.set(i, new androidx.media3.exoplayer.ForwardingRenderer(list.get(i)) {
                    @Override public void render(long pos, long elapsed) throws androidx.media3.exoplayer.ExoPlaybackException { super.render(pos - Subs.delayMs * 1000, elapsed); }

                    @Override public void resetPosition(long pos, boolean joining) throws androidx.media3.exoplayer.ExoPlaybackException { super.resetPosition(pos - Subs.delayMs * 1000, joining); }
                });
            }

            @Override protected androidx.media3.exoplayer.audio.AudioSink buildAudioSink(android.content.Context c, boolean floatOut, boolean params) {
                return new androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(c).setEnableFloatOutput(floatOut).setEnableAudioTrackPlaybackParams(params)
                    .setAudioProcessors(new androidx.media3.common.audio.AudioProcessor[]{meter}).build();
            }
        };
        boolean slowMode = NetSpeedGuard.isUltraSlow();
        DefaultBandwidthMeter bandwidthMeter = new DefaultBandwidthMeter.Builder(this)
            .setInitialBitrateEstimate(slowMode ? 120_000L : 500_000L)
            .build();
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
            .setBufferDurationsMs(slowMode ? 1500 : 2500, slowMode ? 14000 : 15000, slowMode ? 500 : 750, slowMode ? 1200 : 1400)
            .setPrioritizeTimeOverSizeThresholds(true)
            .build();
        DefaultTrackSelector trackSelector = new DefaultTrackSelector(this,
            new AdaptiveTrackSelection.Factory(1500, 5000, 5000, 0.7f));
        DefaultTrackSelector.Parameters.Builder tsParams = trackSelector.buildUponParameters()
            .setAllowVideoMixedMimeTypeAdaptiveness(true)
            .setAllowVideoNonSeamlessAdaptiveness(true);
        if (slowMode) {
            tsParams.setMaxVideoSize(640, 360).setMaxVideoBitrate(450_000);
        } else if (!NexusVipEntitlements.isVipUnlocked(this)) {
            tsParams.setMaxVideoSize(1920, 1080);
        }
        trackSelector.setParameters(tsParams);

        DefaultMediaSourceFactory msf = new DefaultMediaSourceFactory(data);
        player = new ExoPlayer.Builder(this, renderers.setEnableDecoderFallback(true).setMediaCodecSelector(PlayerActivity::decoders))
            .setMediaSourceFactory(msf)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidthMeter)
            .setHandleAudioBecomingNoisy(true).build();
        player.setAudioAttributes(new androidx.media3.common.AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true);
        player.setVideoSurfaceView(surface);
        player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC);
        player.setVideoFrameMetadataListener(fpsMeter);
        player.setAudioSessionId(((AudioManager) getSystemService(AUDIO_SERVICE)).generateAudioSessionId());
        applyBoost(false);
        String savedTitleAudio = Subs.rememberedAudioForTitle(primarySubKey());
        String prefUserLang = NhostVipManager.preferredLanguage(this);
        String legacyAudio = App.prefs.getString("audioLang", "");
        String detectedLang = NexusVipEntitlements.detectedUserLanguageCode();
        List<String> prefLangs = new ArrayList<>();
        if (!savedTitleAudio.isEmpty()) prefLangs.add(savedTitleAudio);
        if (!prefUserLang.isEmpty() && !prefLangs.contains(prefUserLang)) prefLangs.add(prefUserLang);
        if (!legacyAudio.isEmpty() && !prefLangs.contains(legacyAudio)) prefLangs.add(legacyAudio);
        if (!detectedLang.isEmpty() && !prefLangs.contains(detectedLang)) prefLangs.add(detectedLang);
        String devLang = Locale.getDefault().getLanguage();
        if (!devLang.isEmpty() && !prefLangs.contains(devLang)) prefLangs.add(devLang);
        String[] prefLangArr = prefLangs.toArray(new String[0]);
        androidx.media3.common.TrackSelectionParameters.Builder tsp = player.getTrackSelectionParameters().buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .setPreferredAudioLanguages(prefLangArr)
            .setPreferredTextLanguages(prefLangArr);
        if (!prefUserLang.isEmpty()) {
            tsp.setPreferredAudioLanguage(prefUserLang)
               .setPreferredTextLanguage(prefUserLang);
        }
        player.setTrackSelectionParameters(tsp.build());
        player.addAnalyticsListener(stats);
        player.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int s) {
                if (s == Player.STATE_READY) {
                    if (readyAt == 0) readyAt = SystemClock.elapsedRealtime();
                    if (loadingEscapeBar != null) loadingEscapeBar.setVisibility(View.GONE);
                    if (pendingFailoverSeekMs > 0L) {
                        long targetMs = pendingFailoverSeekMs;
                        pendingFailoverSeekMs = -1L;
                        if (Math.abs(player.getCurrentPosition() - targetMs) > 1500L) {
                            player.seekTo(targetMs);
                        }
                    }
                }
                spinner.setVisibility(s == Player.STATE_BUFFERING ? View.VISIBLE : View.GONE);
                if (loadingEscapeBar != null && s == Player.STATE_BUFFERING && readyAt == 0) {
                    loadingEscapeBar.setVisibility(View.VISIBLE);
                    if (loadingStatusTv != null) loadingStatusTv.setText("Cargando con ExoPlayer…");
                }
                if (s == Player.STATE_READY && isIptvIntent()) Iptv.played(channel());
                if (s == Player.STATE_READY && !videoCounted && player.getPlayWhenReady()) { videoCounted = true; App.recordVideoStarted(); }
                if (s == Player.STATE_READY && !scrobbled && player.getPlayWhenReady()) { scrobbled = true; scrobble("start"); }
                if (s == Player.STATE_READY && !tasteStartRecorded && player.getPlayWhenReady()) {
                    tasteStartRecorded = true;
                    recordTasteEvent(LocalTasteEngine.EVENT_VIEW_START);
                }
                if (s == Player.STATE_READY && !subsTried) { subsTried = true; autoSubs(); loadSkips(); }
                if (s == Player.STATE_ENDED) {
                    if (isPrematureStreamEnd()) {
                        if (attemptProviderFailover("EOF")) return;
                    }
                    resume.remove(base);
                    checkSmartDownloadProgress(true);
                    scrobble("stop");
                    if (!tasteCompleteRecorded) {
                        tasteCompleteRecorded = true;
                        recordTasteEvent(LocalTasteEngine.EVENT_VIEW_COMPLETE);
                    }
                    int[] n = episodeStep(1);
                    if (n != null && !inPip) playEpisode(n[0], n[1]);
                    else if (hasLocalStep(1) && !inPip) stepLocalPlaylist(1);
                    else if (!inPip) finish();
                }
                update();
            }

            @Override public void onPlayWhenReadyChanged(boolean play, int reason) {
                if (scrobbled && !isFinishing()) scrobble(play ? "start" : "pause");
            }

            @Override public void onIsPlayingChanged(boolean playing) {
                update();
                updatePip();
                if (playing) hideAt = System.currentTimeMillis() + 3500; else showControls();
            }

            @Override public void onVideoSizeChanged(VideoSize v) {
                measuredFps = 0;
                fpsMinGapUs = Long.MAX_VALUE;
                fpsFrames = 0;
                if (v.width > 0 && v.height > 0) {
                    videoRatio = v.width * v.pixelWidthHeightRatio / v.height;
                    maybeAutoOrient(videoRatio);
                }
                fit();
                updatePip();
                refreshChips();
            }

            @Override public void onTracksChanged(Tracks t) {
                applyLanguageTrackSelectionIfNeeded(t);
                refreshChips();
            }

            @Override public void onPlaybackParametersChanged(androidx.media3.common.PlaybackParameters p) { refreshChips(); }

            @Override public void onCues(CueGroup group) { showCues(group); }

            @Override public void onPlayerError(PlaybackException e) {
                Log.w(TAG, "playback error", e);
                long curPos = posMs();
                if (curPos > lastValidPositionMs) lastValidPositionMs = curPos;
                boolean terminalHttp = false;
                for (Throwable c = e.getCause(); c != null; c = c.getCause()) {
                    if (c instanceof androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) {
                        androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException r = (androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException) c;
                        if (PlaybackFailoverManager.isTerminalHttpStatus(r.responseCode)) terminalHttp = true;
                        Log.w(TAG, "FAILED " + r.responseCode + " " + r.dataSpec.uri + " sent " + r.dataSpec.httpRequestHeaders.keySet() + " + " + getIntent().getStringExtra("headers")
                            + " answer " + r.headerFields.get("content-type") + " server " + r.headerFields.get("server"));
                    } else if (c instanceof androidx.media3.datasource.HttpDataSource.HttpDataSourceException) {
                        Log.w(TAG, "FAILED " + c + " " + ((androidx.media3.datasource.HttpDataSource.HttpDataSourceException) c).dataSpec.uri);
                    } else if (c instanceof androidx.media3.common.ParserException) {
                        terminalHttp = true;
                        Log.w(TAG, "FAILED parse " + c.getMessage() + " stream " + activeUrl);
                    }
                }
                if (terminalHttp && !isIptvIntent()) {
                    if (attemptProviderFailover(e.getErrorCodeName())) return;
                }
                if (!vlcTriedFallback && !isIptvIntent()) {
                    vlcTriedFallback = true;
                    say(App.t(R.string.player_vlc_fallback));
                    long pos = Math.max(0L, lastValidPositionMs);
                    releaseExoOnly();
                    startLibVlc(activeUrl, pos);
                    return;
                }
                if (!isIptvIntent() && attemptProviderFailover(e.getErrorCodeName())) {
                    return;
                }
                boolean isIptv = isIptvIntent();
                if (isIptv) { Iptv.mark(channel(), false); Iptv.saveHealth(); }
                Toast.makeText(PlayerActivity.this, App.t(isIptv ? R.string.player_channel_offline : R.string.player_cant_play, e.getErrorCodeName()),
                    Toast.LENGTH_LONG).show();
                setResult(RESULT_CANCELED);
                finish();
            }
        });
        long effSeek = pendingFailoverSeekMs > 0L ? pendingFailoverSeekMs : seekMs;
        if (activeYtAudioUrl != null && !activeYtAudioUrl.isEmpty() && !url.contains(".m3u8")) {
            androidx.media3.exoplayer.source.MediaSource vSrc = msf.createMediaSource(item.build());
            String audMime = (activeYtAudioUrl.contains("audio%2Fwebm") || activeYtAudioUrl.contains("audio/webm"))
                ? MimeTypes.AUDIO_WEBM : MimeTypes.AUDIO_MP4;
            androidx.media3.exoplayer.source.MediaSource aSrc = msf.createMediaSource(new MediaItem.Builder().setUri(activeYtAudioUrl).setMimeType(audMime).build());
            androidx.media3.exoplayer.source.MergingMediaSource merged = new androidx.media3.exoplayer.source.MergingMediaSource(true, vSrc, aSrc);
            if (effSeek > 10000 || (pendingFailoverSeekMs > 0L && effSeek > 0L)) player.setMediaSource(merged, effSeek); else player.setMediaSource(merged);
        } else {
            if (effSeek > 10000 || (pendingFailoverSeekMs > 0L && effSeek > 0L)) player.setMediaItem(item.build(), effSeek); else player.setMediaItem(item.build());
        }
        player.prepare();
        player.play();
    }

    void startLibVlc(String url, long seekMs) {
        releaseExoOnly();
        releaseVlcOnly();
        usingVlc = true;
        videoCounted = false;
        vlcStateFlag = Player.STATE_BUFFERING;
        vlcPlayingFlag = false;
        vlcDurationMs = 0;
        long effSeek = pendingFailoverSeekMs > 0L ? pendingFailoverSeekMs : seekMs;
        vlcTimeMs = effSeek > 0 ? effSeek : 0;
        vlcPendingSeekMs = (pendingFailoverSeekMs > 0L || effSeek > 10000) ? effSeek : -1;
        spinner.setVisibility(View.VISIBLE);
        if (loadingEscapeBar != null) loadingEscapeBar.setVisibility(View.VISIBLE);
        if (loadingStatusTv != null) loadingStatusTv.setText("Cargando con LibVLC…");

        final int myGen = vlcGen.incrementAndGet();
        final String safeUrl = url.startsWith("/") ? Uri.fromFile(new java.io.File(url)).toString() : url;

        Runnable launchAfterSurface = () -> {
            if (isFinishing() || isDestroyed() || myGen != vlcGen.get() || !usingVlc) return;
            lastVlcW = -1;
            lastVlcH = -1;
            if (vlcSubSurface != null) vlcSubSurface.setVisibility(View.VISIBLE);

            // Watchdog de 10 s: si LibVLC no responde nunca, evita pantalla negra infinita
            if (vlcWatchdog != null) App.main.removeCallbacks(vlcWatchdog);
            vlcWatchdog = () -> {
                if (isFinishing() || isDestroyed() || myGen != vlcGen.get() || !usingVlc) return;
                if (vlcStateFlag == Player.STATE_BUFFERING && readyAt == 0) {
                    Log.w(TAG, "LibVLC startup timeout on " + safeUrl);
                    if (!exoTriedFallback) {
                        exoTriedFallback = true;
                        say("Cambiando a ExoPlayer…");
                        releaseVlcOnly();
                        startExoPlayer(safeUrl, Math.max(0L, vlcTimeMs));
                    } else if (loadingStatusTv != null) {
                        loadingStatusTv.setText("Tarda demasiado · pulsa Salir o Cambiar motor");
                    }
                }
            };
            App.main.postDelayed(vlcWatchdog, 10_000L);

            final boolean emu = isEmulatorDevice();
            final boolean localOrTorrent = safeUrl.startsWith("http://127.0.0.1:")
                || safeUrl.startsWith("file://") || safeUrl.startsWith("content://");
            final String uaCopy = streamUa;
            final String refCopy = streamHeaders.get("Referer") != null
                ? streamHeaders.get("Referer") : streamHeaders.get("referer");
            final int swInit = surface.getWidth() > 0 ? surface.getWidth() : getResources().getDisplayMetrics().widthPixels;
            final int shInit = surface.getHeight() > 0 ? surface.getHeight() : getResources().getDisplayMetrics().heightPixels;
            final float startRate = vlcRate;

            vlcExec.execute(() -> {
                LibVLC newLib = null;
                org.videolan.libvlc.MediaPlayer newMp = null;
                android.os.ParcelFileDescriptor newPfd = null;
                try {
                    if (myGen != vlcGen.get()) return;
                    ArrayList<String> opts = new ArrayList<>();
                    opts.add("--quiet");
                    opts.add("--drop-late-frames");
                    opts.add("--skip-frames");
                    opts.add("--network-caching=" + (localOrTorrent ? 1500 : (NetSpeedGuard.isUltraSlow() ? 4500 : 2000)));
                    opts.add("--file-caching=1000");
                    opts.add("--live-caching=1500");
                    if (emu) opts.add("--no-mediacodec-dr");
                    if (!localOrTorrent) opts.add("--http-reconnect");
                    opts.add("--aout=audiotrack");
                    if (uaCopy != null && !uaCopy.isEmpty()) opts.add("--http-user-agent=" + uaCopy);
                    if (refCopy != null && !refCopy.isEmpty()) opts.add("--http-referrer=" + refCopy);

                    newLib = new LibVLC(getApplicationContext(), opts);
                    if (myGen != vlcGen.get()) {
                        try { newLib.release(); } catch (Throwable ignored) { }
                        return;
                    }
                    newMp = new org.videolan.libvlc.MediaPlayer(newLib);

                    Media media;
                    if (safeUrl.startsWith("content://")) {
                        newPfd = getContentResolver().openFileDescriptor(Uri.parse(safeUrl), "r");
                        media = newPfd != null ? new Media(newLib, newPfd.getFileDescriptor()) : new Media(newLib, Uri.parse(safeUrl));
                    } else if (safeUrl.startsWith("file://")) {
                        String path = Uri.parse(safeUrl).getPath();
                        media = (path != null && !path.isEmpty()) ? new Media(newLib, path) : new Media(newLib, Uri.parse(safeUrl));
                    } else {
                        media = new Media(newLib, Uri.parse(safeUrl));
                    }
                    media.setHWDecoderEnabled(!emu && !localOrTorrent, false);

                    final org.videolan.libvlc.MediaPlayer mpRef = newMp;
                    final LibVLC libRef = newLib;
                    final android.os.ParcelFileDescriptor pfdRef = newPfd;
                    final Media mediaRef = media;

                    App.main.post(() -> {
                        if (isFinishing() || isDestroyed() || myGen != vlcGen.get() || !usingVlc) {
                            try { mediaRef.release(); } catch (Throwable ignored) { }
                            releaseVlcObjectsAsync(mpRef, libRef, pfdRef);
                            return;
                        }
                        if (!surface.getHolder().getSurface().isValid()) {
                            try { mediaRef.release(); } catch (Throwable ignored) { }
                            releaseVlcObjectsAsync(mpRef, libRef, pfdRef);
                            return;
                        }
                        try {
                            libVLC = libRef;
                            vlcPlayer = mpRef;
                            vlcPfd = pfdRef;
                            IVLCVout vout = mpRef.getVLCVout();
                            vout.setVideoView(surface);
                            if (vlcSubSurface != null && vlcSubSurface.getHolder().getSurface().isValid()) {
                                vout.setSubtitlesView(vlcSubSurface);
                            }
                            if (swInit > 0 && shInit > 0) {
                                vout.setWindowSize(swInit, shInit);
                                lastVlcW = swInit;
                                lastVlcH = shInit;
                            }
                            vout.attachViews(this);
                            mpRef.setEventListener(ev -> {
                                final int type = ev.type;
                                final float buf = ev.getBuffering();
                                final long t = ev.getTimeChanged();
                                final long l = ev.getLengthChanged();
                                if (myGen != vlcGen.get()) return;
                                App.main.post(() -> {
                                    if (myGen == vlcGen.get()) handleVlcEvent(type, buf, t, l);
                                });
                            });
                            vlcExec.execute(() -> {
                                try {
                                    if (myGen != vlcGen.get()) return;
                                    mpRef.setMedia(mediaRef);
                                    mediaRef.release();
                                    mpRef.setRate(startRate);
                                    mpRef.play();
                                } catch (Throwable playErr) {
                                    Log.e(TAG, "LibVLC play failed", playErr);
                                    App.main.post(() -> {
                                        if (myGen != vlcGen.get() || isFinishing()) return;
                                        if (!exoTriedFallback) {
                                            exoTriedFallback = true;
                                            releaseVlcOnly();
                                            startExoPlayer(safeUrl, Math.max(0L, vlcTimeMs));
                                        }
                                    });
                                }
                            });
                            refreshChips();
                        } catch (Throwable attachErr) {
                            Log.e(TAG, "LibVLC attachViews failed", attachErr);
                            try { mediaRef.release(); } catch (Throwable ignored) { }
                            releaseVlcOnly();
                            if (!exoTriedFallback) {
                                exoTriedFallback = true;
                                startExoPlayer(safeUrl, Math.max(0L, vlcTimeMs));
                            }
                        }
                    });
                } catch (Throwable e) {
                    Log.e(TAG, "LibVLC init failed", e);
                    releaseVlcObjectsAsync(newMp, newLib, newPfd);
                    App.main.post(() -> {
                        if (isFinishing() || myGen != vlcGen.get()) return;
                        if (!exoTriedFallback) {
                            exoTriedFallback = true;
                            releaseVlcOnly();
                            startExoPlayer(safeUrl, Math.max(0L, vlcTimeMs));
                        } else {
                            Toast.makeText(this, App.t(R.string.player_cant_play, "VLC_INIT"), Toast.LENGTH_LONG).show();
                            setResult(RESULT_CANCELED);
                            finish();
                        }
                    });
                }
            });
        };

        if (surface.getHolder().getSurface() != null && surface.getHolder().getSurface().isValid()) {
            launchAfterSurface.run();
        } else {
            pendingVlcSurfaceCb = new android.view.SurfaceHolder.Callback() {
                @Override public void surfaceCreated(android.view.SurfaceHolder holder) {
                    if (pendingVlcSurfaceCb == this) {
                        surface.getHolder().removeCallback(this);
                        pendingVlcSurfaceCb = null;
                    }
                    launchAfterSurface.run();
                }
                @Override public void surfaceChanged(android.view.SurfaceHolder holder, int f, int w, int h) { }
                @Override public void surfaceDestroyed(android.view.SurfaceHolder holder) { }
            };
            surface.getHolder().addCallback(pendingVlcSurfaceCb);
            // Si el Surface no se crea en 3s, intentar con ExoPlayer sin quedarse en negro
            App.main.postDelayed(() -> {
                if (myGen == vlcGen.get() && pendingVlcSurfaceCb != null && !isFinishing() && !isDestroyed()) {
                    surface.getHolder().removeCallback(pendingVlcSurfaceCb);
                    pendingVlcSurfaceCb = null;
                    if (!exoTriedFallback) {
                        exoTriedFallback = true;
                        startExoPlayer(safeUrl, Math.max(0L, vlcTimeMs));
                    }
                }
            }, 3000L);
        }
    }

    void handleVlcEvent(int type, float buffering, long timeChanged, long lenChanged) {
        if (!usingVlc || vlcPlayer == null || isFinishing()) return;
        switch (type) {
            case org.videolan.libvlc.MediaPlayer.Event.Opening:
                vlcStateFlag = Player.STATE_BUFFERING;
                spinner.setVisibility(View.VISIBLE);
                if (loadingEscapeBar != null && readyAt == 0) loadingEscapeBar.setVisibility(View.VISIBLE);
                break;
            case org.videolan.libvlc.MediaPlayer.Event.Buffering:
                spinner.setVisibility(buffering >= 99.5f ? View.GONE : View.VISIBLE);
                if (buffering >= 99.5f && vlcStateFlag == Player.STATE_BUFFERING) {
                    vlcStateFlag = Player.STATE_READY;
                    onVlcReady();
                }
                break;
            case org.videolan.libvlc.MediaPlayer.Event.Playing:
                vlcStateFlag = Player.STATE_READY;
                vlcPlayingFlag = true;
                spinner.setVisibility(View.GONE);
                if (vlcWatchdog != null) App.main.removeCallbacks(vlcWatchdog);
                if (loadingEscapeBar != null) loadingEscapeBar.setVisibility(View.GONE);
                onVlcReady();
                if (vlcPendingSeekMs > 0L) {
                    final long t = vlcPendingSeekMs;
                    vlcPendingSeekMs = -1;
                    pendingFailoverSeekMs = -1L;
                    vlcTimeMs = t;
                    final org.videolan.libvlc.MediaPlayer vp = vlcPlayer;
                    vlcExec.execute(() -> {
                        try { if (vp != null) vp.setTime(t); } catch (Throwable ignored) { }
                    });
                }
                if (boost > 0 || voice > 0 || gestureBoostDb > 0) applyBoost(false);
                update();
                updatePip();
                hideAt = System.currentTimeMillis() + 3500;
                refreshChips();
                break;
            case org.videolan.libvlc.MediaPlayer.Event.Paused:
                vlcPlayingFlag = false;
                spinner.setVisibility(View.GONE);
                if (scrobbled && !isFinishing()) scrobble("pause");
                update();
                updatePip();
                showControls();
                break;
            case org.videolan.libvlc.MediaPlayer.Event.TimeChanged:
                if (timeChanged >= 0) {
                    vlcTimeMs = timeChanged;
                    if (!failoverInProgress && timeChanged > 0L) lastValidPositionMs = timeChanged;
                }
                break;
            case org.videolan.libvlc.MediaPlayer.Event.LengthChanged:
                if (lenChanged > 0) vlcDurationMs = lenChanged;
                break;
            case org.videolan.libvlc.MediaPlayer.Event.ESAdded:
            case org.videolan.libvlc.MediaPlayer.Event.ESSelected:
                refreshChips();
                break;
            case org.videolan.libvlc.MediaPlayer.Event.EndReached:
                if (isPrematureStreamEnd()) {
                    if (attemptProviderFailover("VLC_EOF")) break;
                }
                vlcStateFlag = Player.STATE_ENDED;
                vlcPlayingFlag = false;
                resume.remove(base);
                checkSmartDownloadProgress(true);
                scrobble("stop");
                int[] n = episodeStep(1);
                if (n != null && !inPip) playEpisode(n[0], n[1]);
                else if (hasLocalStep(1) && !inPip) stepLocalPlaylist(1);
                else if (!inPip) finish();
                break;
            case org.videolan.libvlc.MediaPlayer.Event.EncounteredError:
                Log.w(TAG, "LibVLC error on " + activeUrl);
                long vCur = posMs();
                if (vCur > lastValidPositionMs) lastValidPositionMs = vCur;
                if (!exoTriedFallback && !isIptvIntent()) {
                    exoTriedFallback = true;
                    long pos = Math.max(0L, lastValidPositionMs);
                    releaseVlcOnly();
                    startExoPlayer(activeUrl, pos);
                    break;
                }
                if (!isIptvIntent() && attemptProviderFailover("VLC_ERROR")) {
                    break;
                }
                boolean isIptv = isIptvIntent();
                if (isIptv) { Iptv.mark(channel(), false); Iptv.saveHealth(); }
                Toast.makeText(this, App.t(isIptv ? R.string.player_channel_offline : R.string.player_cant_play, "VLC_ERROR"), Toast.LENGTH_LONG).show();
                setResult(RESULT_CANCELED);
                finish();
                break;
        }
    }

    boolean isPrematureStreamEnd() {
        if (failoverInProgress || isLiveNow() || isIptvIntent()) return false;
        if (activeUrl == null || (!activeUrl.startsWith("http://") && !activeUrl.startsWith("https://"))
            || activeUrl.startsWith("http://127.0.0.1:")) return false;
        long dur = durMs();
        long cur = Math.max(posMs(), lastValidPositionMs);
        return dur > 90_000L && cur > 5_000L && cur < dur - 45_000L;
    }

    boolean attemptProviderFailover(String reason) {
        if (failoverInProgress || isFinishing() || isDestroyed() || isIptvIntent()) return false;
        if (activeUrl != null && (activeUrl.startsWith("file://") || activeUrl.startsWith("content://")
            || activeUrl.startsWith("/storage/") || activeUrl.startsWith("http://127.0.0.1:"))) return false;
        if (failoverSessionId == null || failoverSessionId.isEmpty()) {
            PlaybackFailoverManager.FailoverSession created = PlaybackFailoverManager.getOrCreateFromIntent(getIntent());
            failoverSessionId = created != null ? created.id : "";
        }
        PlaybackFailoverManager.FailoverSession sess = PlaybackFailoverManager.getSession(failoverSessionId);
        if (sess == null || sess.attempts >= PlaybackFailoverManager.MAX_FAILOVER_HOPS) return false;

        final long sceneMs = Math.max(lastValidPositionMs, Math.max(startedAt, posMs()));
        lastValidPositionMs = sceneMs;
        failoverInProgress = true;
        final String failedUrl = activeUrl;
        final String failedProvider = (getIntent() != null && getIntent().hasExtra("site"))
            ? String.valueOf(getIntent().getStringExtra("site")) : "";
        spinner.setVisibility(View.VISIBLE);
        say("⚠ Proveedor caído (" + reason + ") · Cambiando de servidor en " + clock(sceneMs) + "…");
        releaseExoOnly();
        releaseVlcOnly();

        App.io.execute(() -> {
            PlaybackFailoverManager.SourceCandidate next = PlaybackFailoverManager.findReplacementStream(
                failoverSessionId, failedUrl, failedProvider);
            runOnUiThread(() -> {
                failoverInProgress = false;
                if (isFinishing() || isDestroyed()) return;
                if (next == null) {
                    spinner.setVisibility(View.GONE);
                    Toast.makeText(this, "No se encontró otro proveedor activo para continuar (" + reason + ")", Toast.LENGTH_LONG).show();
                    setResult(RESULT_CANCELED);
                    finish();
                    return;
                }
                activeUrl = next.url;
                activeMime = next.mime != null ? next.mime : "";
                activeYtAudioUrl = next.audioUrl != null ? next.audioUrl : "";
                base = Sniffer.path(activeUrl);
                streamHeaders.clear();
                streamUa = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36";
                try {
                    if (next.headersJson != null && !next.headersJson.isEmpty()) {
                        JSONObject hj = new JSONObject(next.headersJson);
                        for (java.util.Iterator<String> it = hj.keys(); it.hasNext(); ) {
                            String k = it.next();
                            if (k.equalsIgnoreCase("User-Agent")) streamUa = hj.getString(k);
                            else streamHeaders.put(k, hj.getString(k));
                        }
                    }
                } catch (Exception ignored) { }
                if (getIntent() != null) {
                    getIntent().putExtra("url", activeUrl);
                    getIntent().putExtra("mime", activeMime);
                    getIntent().putExtra("ytAudioUrl", activeYtAudioUrl);
                    getIntent().putExtra("dash", next.isDash);
                    if (next.providerName != null && !next.providerName.isEmpty()) {
                        getIntent().putExtra("site", next.providerName);
                    }
                    if (!next.subs.isEmpty()) {
                        getIntent().putStringArrayListExtra("subs", new ArrayList<>(next.subs));
                        if (!next.subLabels.isEmpty()) getIntent().putStringArrayListExtra("subLabels", new ArrayList<>(next.subLabels));
                        if (!next.subLangs.isEmpty()) getIntent().putStringArrayListExtra("subLangs", new ArrayList<>(next.subLangs));
                    }
                    getIntent().putExtra("headers", next.headersJson != null ? next.headersJson : "{}");
                }
                vlcTriedFallback = false;
                exoTriedFallback = false;
                pendingFailoverSeekMs = sceneMs;
                String provLabel = (next.providerName != null && !next.providerName.isEmpty()) ? next.providerName : "Servidor respaldo";
                say("✓ " + provLabel + " · Reanudando en " + clock(sceneMs));
                if (shouldStartWithVlc(activeUrl)) {
                    startLibVlc(activeUrl, sceneMs);
                } else {
                    startExoPlayer(activeUrl, sceneMs);
                }
                refreshChips();
            });
        });
        return true;
    }

    void onVlcReady() {
        if (readyAt == 0) readyAt = SystemClock.elapsedRealtime();
        if (isIptvIntent()) Iptv.played(channel());
        if (!videoCounted) { videoCounted = true; App.recordVideoStarted(); }
        if (!scrobbled) { scrobbled = true; scrobble("start"); }
        if (!subsTried) { subsTried = true; autoSubs(); loadSkips(); }
    }

    @Override public void onNewVideoLayout(IVLCVout vlcVout, int width, int height, int visibleWidth, int visibleHeight, int sarNum, int sarDen) {
        if (width <= 0 || height <= 0) return;
        int vw = visibleWidth > 0 ? visibleWidth : width;
        int vh = visibleHeight > 0 ? visibleHeight : height;
        float sar = (sarNum > 0 && sarDen > 0 && sarNum != sarDen) ? ((float) sarNum / sarDen) : 1f;
        videoRatio = (vw * sar) / vh;
        runOnUiThread(() -> {
            if (isFinishing()) return;
            maybeAutoOrient(videoRatio);
            fit();
            updatePip();
            refreshChips();
        });
    }

    void switchEngine() {
        long at = Math.max(0L, posMs());
        boolean toVlc = !usingVlc;
        say(App.t(R.string.player_engine_now, toVlc ? "LibVLC" : "ExoPlayer"));
        if (toVlc) startLibVlc(activeUrl, at);
        else startExoPlayer(activeUrl, at);
        refreshChips();
    }

    void releaseExoOnly() {
        releaseAudioFx();
        if (player != null) {
            try { player.release(); } catch (Throwable ignored) { }
            player = null;
        }
    }

    void releaseVlcObjectsAsync(final org.videolan.libvlc.MediaPlayer oldMp,
                                final LibVLC oldLib,
                                final android.os.ParcelFileDescriptor oldPfd) {
        if (oldMp == null && oldLib == null && oldPfd == null) return;
        vlcReleaseExec.execute(() -> {
            if (oldMp != null) {
                try { oldMp.setEventListener(null); } catch (Throwable ignored) { }
                try { oldMp.stop(); } catch (Throwable ignored) { }
                try { oldMp.getVLCVout().detachViews(); } catch (Throwable ignored) { }
                try { oldMp.release(); } catch (Throwable ignored) { }
            }
            if (oldLib != null) {
                try { oldLib.release(); } catch (Throwable ignored) { }
            }
            if (oldPfd != null) {
                try { oldPfd.close(); } catch (Throwable ignored) { }
            }
        });
    }

    void releaseVlcOnly() {
        vlcGen.incrementAndGet();
        if (vlcWatchdog != null) {
            App.main.removeCallbacks(vlcWatchdog);
            vlcWatchdog = null;
        }
        if (pendingVlcSurfaceCb != null && surface != null) {
            try { surface.getHolder().removeCallback(pendingVlcSurfaceCb); } catch (Throwable ignored) { }
            pendingVlcSurfaceCb = null;
        }
        final org.videolan.libvlc.MediaPlayer oldMp = vlcPlayer;
        final LibVLC oldLib = libVLC;
        final android.os.ParcelFileDescriptor oldPfd = vlcPfd;
        vlcPlayer = null;
        libVLC = null;
        vlcPfd = null;
        if (oldMp != null) {
            try { oldMp.setEventListener(null); } catch (Throwable ignored) { }
            try { oldMp.getVLCVout().detachViews(); } catch (Throwable ignored) { }
        }
        releaseVlcObjectsAsync(oldMp, oldLib, oldPfd);
        if (vlcSubSurface != null) vlcSubSurface.setVisibility(View.GONE);
        lastVlcW = -1;
        lastVlcH = -1;
        vlcPlayingFlag = false;
        vlcStateFlag = Player.STATE_IDLE;
    }

    /**
     * The emulator's software H.264 decoder (c2.goldfish) does not report the new picture size when the quality changes mid-stream, so
     * the picture comes out zoomed. There the decoder is restarted on a size change instead; real devices keep seamless switching.
     */
    static java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> decoders(String mime, boolean secure, boolean tunneling)
        throws androidx.media3.exoplayer.mediacodec.MediaCodecUtil.DecoderQueryException {
        java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> in = androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT.getDecoderInfos(mime, secure, tunneling);
        java.util.List<androidx.media3.exoplayer.mediacodec.MediaCodecInfo> out = new ArrayList<>();
        for (androidx.media3.exoplayer.mediacodec.MediaCodecInfo i : in) {
            out.add(i.name.startsWith("c2.goldfish") && i.adaptive
                ? androidx.media3.exoplayer.mediacodec.MediaCodecInfo.newInstance(i.name, i.mimeType, i.codecMimeType, i.capabilities, i.hardwareAccelerated, i.softwareOnly, i.vendor, true, i.secure)
                : i);
        }
        return out;
    }

    boolean landscape() {
        return getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
    }

    static int recommendedOrientationForRatio(float ratio, boolean isTv) {
        if (isTv || ratio <= 0f) return android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
        if (ratio >= 1.05f) return android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        if (ratio <= 0.95f) return android.content.pm.ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT;
        return android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    }

    void maybeAutoOrient(float ratio) {
        if (App.tv || manualOrientation || inPip || ratio <= 0f) return;
        int target = recommendedOrientationForRatio(ratio, false);
        if (target == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) return;
        boolean targetLand = target == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE;
        if (!autoOriented || landscape() != targetLand) {
            autoOriented = true;
            setRequestedOrientation(target);
        }
    }

    // Phone turned (or the Full screen button): the button row gets the new width, the picture refits through the layout listener
    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (chipRow == null) return;
        int pad = dp(24);
        chipRow.getLayoutParams().width = getResources().getDisplayMetrics().widthPixels - 2 * pad;
        chipLayoutKey = "";
        refreshChips();
    }

    // The surface is sized to the picture: Fit letterboxes (nothing stretched), Fill crops to cover the screen, Stretch fills it,
    // 16:9 and 4:3 force that shape
    void fit() {
        View root = (View) surface.getParent();
        int w = root.getWidth(), h = root.getHeight();
        if (w == 0 || h == 0 || (videoRatio <= 0 && zoom != 2)) return;
        float r = zoom == 3 ? 16f / 9 : zoom == 4 ? 4f / 3 : videoRatio;
        int vw = w, vh = h;
        if (zoom == 1) {
            vh = Math.round(w / r);
            if (vh < h) { vh = h; vw = Math.round(h * r); }
        } else if (zoom != 2) {
            vh = Math.round(w / r);
            if (vh > h) { vh = h; vw = Math.round(h * r); }
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) surface.getLayoutParams();
        if (lp.width != vw || lp.height != vh) {
            surface.setLayoutParams(new FrameLayout.LayoutParams(vw, vh, Gravity.CENTER));
        }
        if (vlcSubSurface != null && vlcSubSurface.getVisibility() == View.VISIBLE) {
            FrameLayout.LayoutParams slp = (FrameLayout.LayoutParams) vlcSubSurface.getLayoutParams();
            if (slp.width != vw || slp.height != vh) {
                vlcSubSurface.setLayoutParams(new FrameLayout.LayoutParams(vw, vh, Gravity.CENTER));
            }
        }
        if (usingVlc && vlcPlayer != null && (vw != lastVlcW || vh != lastVlcH)) {
            lastVlcW = vw;
            lastVlcH = vh;
            try { vlcPlayer.getVLCVout().setWindowSize(vw, vh); } catch (Throwable ignored) { }
        }
    }

    void cycleZoom() {
        zoom = (zoom + 1) % ZOOMS.length;
        fit();
        say(App.t(R.string.player_zoom_say, App.t(ZOOMS[zoom])));
        refreshChips();
    }

    static String fileName(String url) {
        String p = Sniffer.path(url);
        return p.substring(p.lastIndexOf('/') + 1);
    }

    void toggle() {
        if (isPlayingNow()) pauseNow(); else playNow();
        showControls();
    }

    void seekBy(long ms) {
        long dur = durMs();
        long to = (pending >= 0 ? pending : posMs()) + ms;
        pending = Math.max(0, dur == C.TIME_UNSET ? to : Math.min(to, Math.max(0, dur - 1000)));
        App.main.removeCallbacks(commit);
        App.main.postDelayed(commit, 400);
        say(clock(pending));
        showControls();
    }

    final Runnable commit = this::commitSeek;

    void commitSeek() {
        App.main.removeCallbacks(commit);
        if (pending >= 0 && hasPlayer()) {
            seekToMs(pending);
        }
        pending = -1;
        update();
    }

    void say(String s) {
        notice.setText(s);
        notice.setVisibility(View.VISIBLE);
        App.main.removeCallbacks(hideNotice);
        App.main.postDelayed(hideNotice, 1200);
    }

    final Runnable hideNotice = () -> notice.setVisibility(View.GONE);

    void showControls() {
        if (inPip) return;
        controls.setVisibility(View.VISIBLE);
        hideAt = System.currentTimeMillis() + (inRow() ? 8000 : 3500);
        refreshChips();
        update();
    }

    void hideControls() {
        tip.setVisibility(View.GONE);
        rowFocus(false);
        controls.setVisibility(View.GONE);
    }

    void update() {
        if (!hasPlayer()) return;
        boolean playing = playWhenReadyNow();
        playPause.setImageResource(playing ? R.drawable.ic_p_pause : R.drawable.ic_p_play);
        long dur = durMs(), pos = pending >= 0 ? pending : posMs();
        boolean live = isLiveNow();
        boolean seekable = !live && dur > 0 && dur != C.TIME_UNSET;
        seek.setVisibility(seekable ? View.VISIBLE : View.INVISIBLE);
        rew.setVisibility(live ? View.GONE : View.VISIBLE);
        fwd.setVisibility(live ? View.GONE : View.VISIBLE);
        if (seekable && !dragging) {
            seek.setMax((int) dur);
            seek.setProgress((int) pos);
            seek.setSecondaryProgress((int) bufferedMs());
        }
        if (live) {   // a red dot before the word — shown ONLY for actual live streams
            android.text.SpannableString on = new android.text.SpannableString("\u25CF  " + App.t(R.string.player_live));
            on.setSpan(new android.text.style.ForegroundColorSpan(Home.ACCENT), 0, 1, 0);
            time.setText(on);
            timeTotal.setText("");
        } else {
            time.setText(clock(pos));
            timeTotal.setText(dur > 0 && dur != C.TIME_UNSET ? clock(dur) : "--:--");
        }
        if (torrentStatusTv != null) {
            String tid = getIntent().getStringExtra("torrentItemId");
            if (tid != null && !tid.isEmpty()) {
                Downloads.Item td = null;
                for (Downloads.Item item : Downloads.list()) {
                    if (tid.equals(item.id)) { td = item; break; }
                }
                if (td != null) {
                    torrentStatusTv.setVisibility(View.VISIBLE);
                    if ("done".equals(td.status)) {
                        torrentStatusTv.setTextColor(Home.GREEN);
                        torrentStatusTv.setText("✓ Descarga torrent completa");
                    } else {
                        torrentStatusTv.setTextColor(Home.ACCENT_LIGHT);
                        torrentStatusTv.setText("⬇ Torrent: " + td.percent() + "% · "
                            + android.text.format.Formatter.formatFileSize(this, td.speed) + "/s · "
                            + td.conns + " peers");
                    }
                }
            }
        }
        if (playing && controls.getVisibility() == View.VISIBLE && !dragging && hasWindowFocus() && System.currentTimeMillis() > hideAt) hideControls();
    }

    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60) : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (Home.holdBack(this, e)) return true;
        if (!hasPlayer()) return super.dispatchKeyEvent(e);
        if (panel != null) {   // the Episodes list: normal focus keys, Back closes it
            if (shelfOpen && e.getKeyCode() == KeyEvent.KEYCODE_DPAD_UP) {   // Up from the strip at the bottom closes it, the remote goes back to its button
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                    closePanel();
                    rowFocus(true);
                    if (chipEpisodes.getVisibility() == View.VISIBLE) chipEpisodes.requestFocus();
                }
                return true;
            }
            if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) { if (e.getAction() == KeyEvent.ACTION_UP) closePanel(); return true; }
            return super.dispatchKeyEvent(e);
        }
        int k = e.getKeyCode(), r = e.getRepeatCount();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        // The remote's Channel + / - (and Next / Previous, Page up / down): the next channel of this one's category
        int step = k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_MEDIA_NEXT || k == KeyEvent.KEYCODE_PAGE_UP ? 1
            : k == KeyEvent.KEYCODE_CHANNEL_DOWN || k == KeyEvent.KEYCODE_MEDIA_PREVIOUS || k == KeyEvent.KEYCODE_PAGE_DOWN ? -1 : 0;
        if (step != 0 && channelStep(step) != null) {
            if (down && r == 0) playChannel(channelStep(step));
            return true;
        }
        if (inRow()) {
            // On the action row the normal focus keys work: Left/Right move, OK presses (it clicks on key up, so pass both)
            if (down) showControls();
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_CENTER
                || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER) return super.dispatchKeyEvent(e);
            // Up hands the remote back to play/seek
            if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (down) {
                    View at = getCurrentFocus(), n = at == null ? null : at.focusSearch(k == KeyEvent.KEYCODE_DPAD_UP ? View.FOCUS_UP : View.FOCUS_DOWN);
                    if (n != null && chips.contains(n)) n.requestFocus();
                    else if (k == KeyEvent.KEYCODE_DPAD_UP) rowFocus(false);
                    else if (chipEpisodes.getVisibility() == View.VISIBLE && r == 0) chipEpisodes.performClick();   // Down again: the strip of channels / more to watch
                }
                return true;
            }
        }
        if (!down) return super.dispatchKeyEvent(e);
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (r == 0) { if (skipBtn.getVisibility() == View.VISIBLE) pressSkip(); else toggle(); }   // the row has its own keys (inRow above)
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: case KeyEvent.KEYCODE_SPACE:
                if (r == 0) toggle();
                return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY: playNow(); showControls(); return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE: pauseNow(); return true;
            case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_MEDIA_REWIND:
            case KeyEvent.KEYCODE_DPAD_RIGHT: case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD:
                // Holding the key speeds up: 10 s steps, then 30 s, then 60 s
                if (r == 0 || r % 3 == 0) {
                    boolean back = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_MEDIA_REWIND;
                    seekBy((back ? -1 : 1) * (r < 12 ? 10000L : r < 40 ? 30000L : 60000L));
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                showControls();
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_MENU:
                if (r == 0) rowFocus(true);
                return true;
            default:
                return super.dispatchKeyEvent(e);
        }
    }

    static String speedLabel(float s) {
        return (s == (int) s ? String.valueOf((int) s) : String.valueOf(s)) + "x";
    }

    // The page's own server list, read from the page when the stream started
    void pickServer() {
        WebActivity page = WebActivity.active;
        if (page == null) { pickFromPage(null, App.t(R.string.player_servers), App.t(R.string.player_no_servers)); return; }
        pickFromPage(page.servers, App.t(R.string.player_servers), App.t(R.string.player_no_servers));
    }

    // Quality: the stream's own choices if it has several, else YouTube session qualities or the page's quality list
    void pickQuality() {
        WebActivity page = WebActivity.active;
        if (page != null && !page.qualities.isEmpty() && (usingVlc || player == null || countVideo(player.getCurrentTracks()) <= 1)) {
            pickFromPage(page.qualities, App.t(R.string.player_quality), App.t(R.string.player_no_quality));
        } else if (!usingVlc && player != null && countVideo(player.getCurrentTracks()) > 1) {
            pickVideo(player.getCurrentTracks());
        } else if (!usingVlc && player != null && ytQualityCandidates().size() > 1) {
            pickYouTubeQuality();
        } else {
            say(App.t(R.string.player_no_quality));
        }
    }

    private List<PlaybackFailoverManager.SourceCandidate> ytQualityCandidates() {
        List<PlaybackFailoverManager.SourceCandidate> out = new ArrayList<>();
        PlaybackFailoverManager.FailoverSession fs = PlaybackFailoverManager.getSession(failoverSessionId);
        if (fs == null) return out;
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        synchronized (fs) {
            for (PlaybackFailoverManager.SourceCandidate c : fs.candidates) {
                if (c == null || c.url.isEmpty() || fs.deadUrls.contains(c.url)) continue;
                String key = c.height + "|" + c.fps + "|" + c.ext + "|" + (c.mime != null && c.mime.contains("mpegURL"));
                if (seen.add(key)) out.add(c);
            }
        }
        return out;
    }

    private void pickYouTubeQuality() {
        List<PlaybackFailoverManager.SourceCandidate> cands = ytQualityCandidates();
        if (cands.isEmpty()) { say(App.t(R.string.player_no_quality)); return; }
        String[] labels = new String[cands.size()];
        boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(this);
        for (int i = 0; i < cands.size(); i++) {
            PlaybackFailoverManager.SourceCandidate c = cands.get(i);
            String baseLbl = !c.providerName.isEmpty() ? c.providerName : (c.height > 0 ? c.height + "p" : "Auto HD");
            boolean needVip = !vipUnlocked && NexusVipEntitlements.isQualityBlockedForPlan(false, c.height, baseLbl);
            labels[i] = baseLbl + (needVip ? "  👑 4K VIP" : "") + (c.url.equals(activeUrl) ? "  \u2713" : "");
        }
        sheet(App.t(R.string.player_quality), labels, (d, i) -> {
            PlaybackFailoverManager.SourceCandidate c = cands.get(i);
            String baseLbl = !c.providerName.isEmpty() ? c.providerName : (c.height > 0 ? c.height + "p" : "");
            if (NexusVipEntitlements.isQualityRequiresVip(this, c.height, baseLbl)) {
                NexusVipEntitlements.showVipUpgradeDialog(
                    this,
                    "La reproducción en calidad superior a HD 1080p (" + (c.height > 0 ? c.height + "p" : baseLbl) + ") requiere Nexus VIP (10 USDT/mes)."
                );
                return;
            }
            long at = Math.max(0L, posMs());
            activeUrl = c.url;
            activeMime = c.mime != null ? c.mime : "";
            if (activeMime.contains("mpegURL")) {
                activeYtAudioUrl = "";
            } else if (!c.audioUrl.isEmpty()) {
                if (activeYtAudioUrl.isEmpty() || !ytAudioUrls.contains(activeYtAudioUrl)) {
                    activeYtAudioUrl = c.audioUrl;
                }
            } else {
                activeYtAudioUrl = "";
            }
            applyStreamHeadersJson(c.headersJson);
            if (getIntent() != null) {
                getIntent().putExtra("url", activeUrl);
                getIntent().putExtra("mime", activeMime);
                getIntent().putExtra("ytAudioUrl", activeYtAudioUrl);
                getIntent().putExtra("headers", c.headersJson != null ? c.headersJson : "{}");
            }
            pendingFailoverSeekMs = at;
            say(!c.providerName.isEmpty() ? c.providerName : (c.height > 0 ? c.height + "p" : App.t(R.string.player_auto)));
            startExoPlayer(activeUrl, at);
            refreshChips();
        });
    }

    private void applyStreamHeadersJson(String headersJson) {
        streamHeaders.clear();
        streamUa = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36";
        if (headersJson == null || headersJson.isEmpty()) return;
        try {
            JSONObject hj = new JSONObject(headersJson);
            for (java.util.Iterator<String> it = hj.keys(); it.hasNext(); ) {
                String k = it.next();
                if (k.equalsIgnoreCase("User-Agent")) streamUa = hj.getString(k);
                else streamHeaders.put(k, hj.getString(k));
            }
        } catch (Exception ignored) { }
    }

    void pickFromPage(Map<String, String[]> list, String title, String none) {
        WebActivity page = WebActivity.active;
        if (page == null || list == null || list.isEmpty()) { say(none); return; }
        List<String> keys = new ArrayList<>(list.keySet()), labels = new ArrayList<>();
        for (String k : keys) labels.add(list.get(k)[0] + (list.get(k)[1].isEmpty() ? "" : "  \u2713"));
        sheet(title, labels.toArray(new String[0]), (d, i) -> {
            carryMs = posMs();
            carryAt = SystemClock.elapsedRealtime();
            page.switchServer(keys.get(i));
            finish();
        });
    }

    static int countVideo(Tracks t) {
        int n = 0;
        for (Tracks.Group g : t.getGroups()) if (g.getType() == C.TRACK_TYPE_VIDEO) for (int i = 0; i < g.length; i++) if (g.isTrackSupported(i)) n++;
        return n;
    }

    static int countAudio(Tracks t) {
        int n = 0;
        for (Tracks.Group g : t.getGroups()) if (g.getType() == C.TRACK_TYPE_AUDIO) for (int i = 0; i < g.length; i++) if (g.isTrackSupported(i)) n++;
        return n;
    }

    void pickSpeed() {
        String[] labels = new String[SPEEDS.length];
        float cur = speedNow();
        for (int i = 0; i < labels.length; i++) labels[i] = speedLabel(SPEEDS[i]) + (SPEEDS[i] == cur ? "  \u2713" : "");
        sheet(App.t(R.string.player_speed), labels, (d, i) -> setSpeedNow(SPEEDS[i]));
    }

    // Quality: the best track of each height, plus Auto
    void pickVideo(Tracks tracks) {
        if (player == null) return;
        // key = height * 1000 + frame rate, so 1080p30 and 1080p60 are two entries; the best bitrate of each is kept
        TreeMap<Integer, TrackSelectionOverride> byKey = new TreeMap<>(Collections.reverseOrder());
        TreeMap<Integer, Integer> bitrate = new TreeMap<>();
        TreeMap<Integer, String> names = new TreeMap<>();
        androidx.media3.common.Format playing = player.getVideoFormat();   // an adaptive stream marks every quality as selected, so the playing one is found by its size and bitrate
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_VIDEO) continue;
            for (int t = 0; t < g.length; t++) {
                androidx.media3.common.Format f = g.getTrackFormat(t);
                int h = f.height, br = f.bitrate, key = h * 1000 + (f.frameRate > 0 ? Math.round(f.frameRate) : 0);
                if (h <= 0 || !g.isTrackSupported(t) || (bitrate.containsKey(key) && bitrate.get(key) >= br)) continue;
                bitrate.put(key, br);
                byKey.put(key, new TrackSelectionOverride(g.getMediaTrackGroup(), t));
                // The declared rate, else (only for the quality playing right now) the measured one; never a guess for the others
                names.put(key, qualityLabel(h, f.frameRate > 0 ? f.frameRate : playing != null && f.height == playing.height && f.bitrate == playing.bitrate ? measuredFps : 0));
            }
        }
        List<String> labels = new ArrayList<>();
        List<Integer> heights = new ArrayList<>();
        List<TrackSelectionOverride> picks = new ArrayList<>();
        boolean vipUnlocked = NexusVipEntitlements.isVipUnlocked(this);
        labels.add(vipUnlocked ? App.t(R.string.player_auto) : App.t(R.string.player_auto) + " (máx HD 1080p)");
        heights.add(0);
        picks.add(null);
        for (Map.Entry<Integer, TrackSelectionOverride> en : byKey.entrySet()) {
            int trackHeight = en.getKey() / 1000;
            String lbl = names.get(en.getKey());
            if (!vipUnlocked && NexusVipEntitlements.isQualityBlockedForPlan(false, trackHeight, lbl)) {
                lbl = lbl + "  👑 VIP";
            }
            labels.add(lbl);
            heights.add(trackHeight);
            picks.add(en.getValue());
        }
        sheet(App.t(R.string.player_quality), labels.toArray(new String[0]), (d, i) -> {
            int selHeight = heights.get(i);
            String selLabel = labels.get(i);
            if (NexusVipEntitlements.isQualityRequiresVip(this, selHeight, selLabel)) {
                NexusVipEntitlements.showVipUpgradeDialog(
                    this,
                    "La calidad " + (selHeight > 0 ? selHeight + "p" : "4K+") + " es exclusiva de Nexus VIP (10 USDT/mes). En plan gratis solo está disponible hasta HD 1080p."
                );
                return;
            }
            androidx.media3.common.TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO);
            if (picks.get(i) != null) b.addOverride(picks.get(i));
            player.setTrackSelectionParameters(b.build());
            say(labels.get(i));
        });
    }

    void openAudioPicker() {
        if (usingVlc && vlcPlayer != null) {
            org.videolan.libvlc.MediaPlayer.TrackDescription[] tds = vlcPlayer.getAudioTracks();
            int cur = vlcPlayer.getAudioTrack();
            List<String> labels = new ArrayList<>();
            List<Integer> ids = new ArrayList<>();
            if (tds != null) {
                for (org.videolan.libvlc.MediaPlayer.TrackDescription td : tds) {
                    if (td.id < 0) continue;
                    labels.add(td.name + (td.id == cur ? "  \u2713" : ""));
                    ids.add(td.id);
                }
            }
            if (labels.isEmpty()) { say(App.t(R.string.player_no_audio)); return; }
            sheet(App.t(R.string.player_audio), labels.toArray(new String[0]), (d, i) -> {
                if (vlcPlayer != null) vlcPlayer.setAudioTrack(ids.get(i));
                refreshChips();
            });
            return;
        }
        if (player != null && ytAudioUrls.size() > 1 && countAudio(player.getCurrentTracks()) <= 1) {
            String[] labels = new String[ytAudioUrls.size()];
            for (int i = 0; i < ytAudioUrls.size(); i++) {
                boolean active = ytAudioUrls.get(i).equals(activeYtAudioUrl);
                labels[i] = ytAudioLabels.get(i) + (active ? "  \u2713" : "");
            }
            sheet("🔊 Pista de audio / Auto-doblaje", labels, (d, i) -> {
                long at = Math.max(0L, posMs());
                activeYtAudioUrl = ytAudioUrls.get(i);
                activeYtAudioLabel = ytAudioLabels.get(i);
                // If currently playing HLS manifest, switch to adaptive video+audio pair so the chosen dub plays immediately
                if (activeUrl.contains(".m3u8")) {
                    for (PlaybackFailoverManager.SourceCandidate c : ytQualityCandidates()) {
                        if (!c.url.contains(".m3u8") && !c.url.isEmpty()) {
                            activeUrl = c.url;
                            activeMime = c.mime != null ? c.mime : "video/mp4";
                            applyStreamHeadersJson(c.headersJson);
                            break;
                        }
                    }
                }
                if (getIntent() != null) {
                    getIntent().putExtra("url", activeUrl);
                    getIntent().putExtra("mime", activeMime);
                    getIntent().putExtra("ytAudioUrl", activeYtAudioUrl);
                    getIntent().putExtra("ytAudioLabel", activeYtAudioLabel);
                }
                String lang = ytAudioLangs.get(i);
                if (!lang.isEmpty()) App.prefs.edit().putString("audioLang", lang).apply();
                pendingFailoverSeekMs = at;
                say("🔊 " + activeYtAudioLabel);
                startExoPlayer(activeUrl, at);
                refreshChips();
            });
            return;
        }
        if (player != null) pickTrack(player.getCurrentTracks(), C.TRACK_TYPE_AUDIO, App.t(R.string.player_audio), false);
    }

    void openSubsPicker() {
        if (usingVlc && vlcPlayer != null) {
            org.videolan.libvlc.MediaPlayer.TrackDescription[] tds = vlcPlayer.getSpuTracks();
            int cur = vlcPlayer.getSpuTrack();
            List<String> labels = new ArrayList<>();
            List<Integer> ids = new ArrayList<>();
            labels.add(App.t(R.string.player_off) + (cur < 0 ? "  \u2713" : ""));
            ids.add(-1);
            if (tds != null) {
                for (org.videolan.libvlc.MediaPlayer.TrackDescription td : tds) {
                    if (td.id < 0) continue;
                    labels.add(td.name + (td.id == cur ? "  \u2713" : ""));
                    ids.add(td.id);
                }
            }
            boolean search = canSearchSubs();
            int searchAt = search ? labels.size() : -1;
            if (search) labels.add(App.t(R.string.player_search_subs));
            int addonSearchAt = search ? labels.size() : -1;
            if (search) labels.add("🧩 Buscar con Addon de Subtítulos…");
            int translateAt = labels.size();
            labels.add("🌐 " + App.t(R.string.player_subs_translate) + ": " + Subs.translateLabel());
            int styleAt = labels.size();
            labels.add(App.t(R.string.home_tab_settings));
            sheet(App.t(R.string.player_subtitles), labels.toArray(new String[0]), (d, i) -> {
                if (i == searchAt) { searchSubs(null); return; }
                if (i == addonSearchAt) { pickSubtitleAddonAndSearch(); return; }
                if (i == translateAt) {
                    Subs.setTranslateEnabled(!Subs.translateEnabled());
                    refreshActiveSubTranslation();
                    return;
                }
                if (i == styleAt) { subtitleStyle(); return; }
                int pickId = ids.get(i);
                if (pickId < 0) {
                    for (String k : subKeys(false)) { Subs.remember(k, null); Subs.rememberTrack(k, null, "", 0); }
                }
                if (vlcPlayer != null) vlcPlayer.setSpuTrack(pickId);
                refreshChips();
            });
            return;
        }
        if (player != null) pickTrack(player.getCurrentTracks(), C.TRACK_TYPE_TEXT, App.t(R.string.player_subtitles), true);
    }

    void pickTrack(Tracks tracks, int type, String name, boolean canOff) {
        if (player == null) return;
        List<String> labels = new ArrayList<>(), plain = new ArrayList<>(), langs = new ArrayList<>();   // plain, langs: the same rows without the check mark, for remembering the pick
        List<Integer> nums = new ArrayList<>();
        List<TrackSelectionOverride> picks = new ArrayList<>();
        if (canOff) { labels.add(App.t(R.string.player_off)); picks.add(null); plain.add(""); langs.add(""); nums.add(0); }
        int n = 0;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != type) continue;
            TrackGroup tg = g.getMediaTrackGroup();
            for (int t = 0; t < g.length; t++) {
                if (!g.isTrackSupported(t)) continue;
                androidx.media3.common.Format f = g.getTrackFormat(t);
                String label = labelOf(f, type == C.TRACK_TYPE_TEXT ? R.string.player_subs_n : R.string.player_audio_n, ++n);
                labels.add(label + (g.isTrackSelected(t) ? "  ✓" : ""));
                picks.add(new TrackSelectionOverride(tg, t));
                plain.add(label);
                langs.add(f.language == null ? "" : f.language);
                nums.add(n);
            }
        }
        boolean search = type == C.TRACK_TYPE_TEXT && canSearchSubs();
        if (!search && type != C.TRACK_TYPE_TEXT && (labels.isEmpty() || (canOff && labels.size() == 1))) { say(App.t(R.string.player_no_audio)); return; }
        int searchAt = search ? labels.size() : -1;
        if (search) labels.add(App.t(R.string.player_search_subs));
        int addonSearchAt = search ? labels.size() : -1;
        if (search) labels.add("🧩 Buscar con Addon de Subtítulos…");
        int translateAt = type == C.TRACK_TYPE_TEXT ? labels.size() : -1;
        if (translateAt >= 0) labels.add("🌐 " + App.t(R.string.player_subs_translate) + ": " + Subs.translateLabel());
        int positionAt = type == C.TRACK_TYPE_TEXT ? labels.size() : -1;
        if (positionAt >= 0) labels.add(App.t(R.string.home_tab_settings));   // size, position, color, background, timing
        sheet(name, labels.toArray(new String[0]), (d, i) -> {
            if (i == searchAt) { searchSubs(null); return; }
            if (i == addonSearchAt) { pickSubtitleAddonAndSearch(); return; }
            if (i == translateAt) {
                Subs.setTranslateEnabled(!Subs.translateEnabled());
                refreshActiveSubTranslation();
                return;
            }
            if (i == positionAt) { subtitleStyle(); return; }
            // Off keeps a file or track picked before from coming back; a track of the stream replaces a file; either way the next resume does the same
            if (type == C.TRACK_TYPE_TEXT) {
                manualSubTrackChosen = true;
                for (String k : subKeys(false)) {
                    Subs.remember(k, null);
                    Subs.rememberTrack(k, picks.get(i) == null ? null : langs.get(i), plain.get(i), nums.get(i));
                }
            }
            androidx.media3.common.TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon().clearOverridesOfType(type);
            if (picks.get(i) == null) b.setTrackTypeDisabled(type, true); else b.setTrackTypeDisabled(type, false).addOverride(picks.get(i));
            player.setTrackSelectionParameters(b.build());
            // A language picked for the audio becomes the one every next video starts in, when it has it (plus per-title remember)
            if (type == C.TRACK_TYPE_AUDIO && picks.get(i) != null) {
                manualAudioTrackChosen = true;
                String lang = picks.get(i).mediaTrackGroup.getFormat(picks.get(i).trackIndices.get(0)).language;
                if (lang != null && !lang.isEmpty() && !lang.equals("und")) {
                    App.prefs.edit().putString("audioLang", lang).apply();
                    Subs.rememberAudioForTitle(primarySubKey(), lang);
                }
            }
        });
    }

    String primarySubKey() {
        List<String> keys = subKeys(false);
        return keys.isEmpty() ? base : keys.get(0);
    }

    /**
     * Selección automática de pistas ExoPlayer basada en `preferred_language` del usuario:
     * 1) Si existe pista de audio coincidente (BCP-47 parcial, p.ej. es / es-ES / es-419), la selecciona.
     * 2) Si NO hay audio coincidente, busca subtítulo incrustado en `preferred_language`.
     * 3) Si tampoco hay subtítulo incrustado, apaga los subtítulos del flujo y consulta OpenSubtitles una vez.
     */
    void applyLanguageTrackSelectionIfNeeded(Tracks tracks) {
        if (player == null || usingVlc || manualAudioTrackChosen || manualSubTrackChosen || tracks == null) return;
        String savedAudio = Subs.rememberedAudioForTitle(primarySubKey());
        String targetLang = !savedAudio.isEmpty() ? savedAudio : NhostVipManager.preferredLanguage(this);
        if (targetLang == null || targetLang.trim().isEmpty()) return;

        Tracks.Group matchedAudioGroup = null;
        int matchedAudioIndex = -1;
        boolean audioAlreadySelected = false;
        int totalAudioTracks = 0;

        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int t = 0; t < g.length; t++) {
                if (!g.isTrackSupported(t)) continue;
                totalAudioTracks++;
                androidx.media3.common.Format f = g.getTrackFormat(t);
                if (Subs.tagMatchesLanguage(f.language, targetLang) && matchedAudioGroup == null) {
                    matchedAudioGroup = g;
                    matchedAudioIndex = t;
                    audioAlreadySelected = g.isTrackSelected(t);
                }
            }
        }

        if (matchedAudioGroup != null && matchedAudioIndex >= 0) {
            if (!audioAlreadySelected) {
                player.setTrackSelectionParameters(
                    player.getTrackSelectionParameters().buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .addOverride(new TrackSelectionOverride(matchedAudioGroup.getMediaTrackGroup(), matchedAudioIndex))
                        .build()
                );
            }
            return;
        }

        if (totalAudioTracks == 0) return;

        // No hay pista de audio en idioma preferido -> buscar subtítulo incrustado coincidente
        Tracks.Group matchedSubGroup = null;
        int matchedSubIndex = -1;
        boolean subAlreadySelected = false;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int t = 0; t < g.length; t++) {
                if (!g.isTrackSupported(t)) continue;
                androidx.media3.common.Format f = g.getTrackFormat(t);
                if (Subs.tagMatchesLanguage(f.language, targetLang)) {
                    matchedSubGroup = g;
                    matchedSubIndex = t;
                    subAlreadySelected = g.isTrackSelected(t);
                    break;
                }
            }
            if (matchedSubGroup != null) break;
        }

        if (matchedSubGroup != null && matchedSubIndex >= 0) {
            if (!subAlreadySelected || player.getTrackSelectionParameters().disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)) {
                player.setTrackSelectionParameters(
                    player.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                        .addOverride(new TrackSelectionOverride(matchedSubGroup.getMediaTrackGroup(), matchedSubIndex))
                        .build()
                );
            }
            return;
        }

        // Tampoco hay subtítulo incrustado en el idioma preferido -> apagar incrustados y fallback OpenSubtitles
        if (!openSubsFallbackTriggered && activeRawSub == null) {
            openSubsFallbackTriggered = true;
            player.setTrackSelectionParameters(
                player.getTrackSelectionParameters().buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                    .build()
            );
            if (canSearchSubs()) {
                String osLang = Subs.osCode(targetLang);
                findSubs(osLang, found -> {
                    if (!found.isEmpty() && !manualSubTrackChosen) {
                        addSubtitle(found.get(0));
                    }
                }, false);
            }
        }
    }

    // ---- seasons and episodes ----

    /** {season, episode} of what is playing: what the page's URL or title say, else what the catalog screen passed; null for a movie. */
    int[] pageEpisode() {
        Intent in = getIntent();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("S(\\d+) E(\\d+)|E(\\d+)")
            .matcher(History.episode(String.valueOf(in.getStringExtra("pageUrl")), String.valueOf(in.getStringExtra("pageTitle"))));
        if (m.find()) return new int[]{m.group(1) != null ? Integer.parseInt(m.group(1)) : 1, Integer.parseInt(m.group(1) != null ? m.group(2) : m.group(3))};
        int s = in.getIntExtra("season", 0), e = in.getIntExtra("episode", 0);
        return s > 0 || e > 0 ? new int[]{s, e} : null;
    }

    String epText = "";   // "Season 1 · Episode 3", first on the line under the title

    void episodeLine() {
        int[] pe = pageEpisode();
        epText = pe == null ? "" : pe[0] > 0 ? App.t(R.string.player_season_episode, pe[0], pe[1]) : App.t(R.string.player_episode, pe[1]);
        refreshChips();
    }

    /**
     * Every menu of the player: a panel on the right edge (along the bottom on an upright phone), so the picture stays in view.
     * A row reads "name   value"; the one in use has a tick. Rows are the old lists' texts: "Speed · 1x", "720p  ✓".
     */
    void sheet(String title, CharSequence[] items, android.content.DialogInterface.OnClickListener pick) {
        sheet(title, items, null, pick);
    }

    /** icons: one drawable id per item (0: none), drawn before its words. */
    void sheet(String title, CharSequence[] items, int[] icons, android.content.DialogInterface.OnClickListener pick) {
        android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        boolean wide = getResources().getConfiguration().orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xFA0D1526);
        float r = dp(18);
        bg.setCornerRadii(wide ? new float[]{r, r, 0, 0, 0, 0, r, r} : new float[]{r, r, r, r, 0, 0, 0, 0});
        box.setBackground(bg);
        box.setPadding(0, dp(18) + (wide ? cutTop : 0), wide ? cutRight : 0, dp(10));
        TextView head = new TextView(this);
        head.setText(title);
        head.setTextColor(Home.MUTED);
        head.setTextSize(14);
        head.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        head.setPadding(dp(22), 0, dp(22), dp(10));
        box.addView(head);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        View first = null;
        java.util.regex.Pattern two = java.util.regex.Pattern.compile("^(.*?)(?:\\s+\u00B7\\s+|:\\s+)(.*)$");
        for (int i = 0; i < items.length; i++) {
            final int n = i;
            String text = items[i].toString();
            boolean on = text.endsWith("\u2713");
            text = text.replaceAll("\\s*\u2713$", "");
            java.util.regex.Matcher m = two.matcher(text);
            boolean split = m.matches();
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(46));
            row.setPadding(dp(14), dp(6), dp(12), dp(6));
            if (icons != null && icons[i] != 0) {
                ImageView lead = new ImageView(this);
                lead.setImageResource(icons[i]);
                lead.setColorFilter(on ? Home.ACCENT_LIGHT : Home.MUTED);
                LinearLayout.LayoutParams ll = new LinearLayout.LayoutParams(dp(22), dp(22));
                ll.rightMargin = dp(14);
                row.addView(lead, ll);
            }
            TextView name = new TextView(this);
            name.setText(split ? m.group(1) : text);
            name.setTextColor(on ? Home.ACCENT_LIGHT : Color.WHITE);
            name.setTextSize(15);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            if (split) {
                TextView value = new TextView(this);
                value.setText(m.group(2));
                value.setTextColor(Home.MUTED);
                value.setTextSize(14);
                value.setPadding(dp(10), 0, 0, 0);
                row.addView(value);
            }
            if (on) {
                ImageView tick = new ImageView(this);
                tick.setImageResource(R.drawable.ic_p_check);
                tick.setColorFilter(Home.ACCENT);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(dp(20), dp(20));
                tl.leftMargin = dp(10);
                row.addView(tick, tl);
            }
            android.graphics.drawable.StateListDrawable st = new android.graphics.drawable.StateListDrawable();
            GradientDrawable focused = Home.rounded(0x29FFFFFF, dp(10));
            focused.setStroke(dp(2), Color.WHITE);
            st.addState(new int[]{android.R.attr.state_focused}, focused);
            st.addState(new int[]{android.R.attr.state_pressed}, Home.rounded(0x1FFFFFFF, dp(10)));
            row.setBackground(st);
            row.setFocusable(true);
            row.setDefaultFocusHighlightEnabled(false);
            row.setOnClickListener(v -> { d.dismiss(); pick.onClick(d, n); });
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.setMargins(dp(8), dp(1), dp(8), dp(1));
            list.addView(row, rp);
            if (first == null || on) first = row;
        }
        android.widget.ScrollView sc = new android.widget.ScrollView(this);
        sc.setVerticalScrollBarEnabled(false);
        sc.addView(list);
        box.addView(sc, wide ? new LinearLayout.LayoutParams(-1, 0, 1) : new LinearLayout.LayoutParams(-1, -2));
        d.setContentView(box);
        android.view.Window w = d.getWindow();
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0));
        w.getDecorView().setPadding(0, 0, 0, 0);
        w.setGravity(wide ? Gravity.END : Gravity.BOTTOM);
        w.setLayout(wide ? dp(340) : -1, wide ? -1 : -2);
        w.setDimAmount(0.3f);
        d.show();
        if (first != null) { View f = first; f.post(f::requestFocus); }
    }

    /** More: the settings changed less often, each with its value now. */
    void more() {
        List<String> labels = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        List<Integer> icons = new ArrayList<>();
        labels.add(App.t(R.string.player_speed_now, speedLabel(speedNow())));
        acts.add(this::pickSpeed);
        icons.add(R.drawable.ic_p_speed);
        icons.add(R.drawable.ic_p_volume);
        labels.add(App.t(R.string.player_sound_boost_now, boostLabel(boost), voice == 0 ? App.t(R.string.player_off) : String.valueOf(voice)));
        acts.add(() -> audioPanel(this, () -> boost, v -> { boost = v; applyBoost(true); refreshChips(); }, () -> voice, v -> { voice = v; applyBoost(true); }, () -> { }));
        if (!activeUrl.startsWith("http://127.0.0.1:")) {
            labels.add(App.t(R.string.player_engine_now, usingVlc ? "LibVLC" : "ExoPlayer"));
            acts.add(this::switchEngine);
            icons.add(R.drawable.ic_p_tune);
        }
        if (canDownload()) {
            labels.add(App.t(R.string.player_downloads));
            acts.add(() -> startActivity(new android.content.Intent(this, DownloadsActivity.class)));
            icons.add(R.drawable.ic_download);
        }
        labels.add(App.t(R.string.player_zoom_now, App.t(ZOOMS[zoom])));
        acts.add(this::cycleZoom);
        icons.add(R.drawable.ic_p_zoom);
        if (!isLiveNow()) {
            String abLabel = loopStartMs < 0 ? "🔁 Bucle A-B: Fijar punto A"
                : loopEndMs < 0 ? "🔁 Bucle A-B: Fijar punto B (" + clock(loopStartMs) + ")"
                : "🔁 Bucle A-B ON (" + clock(loopStartMs) + " → " + clock(loopEndMs) + ") · Quitar";
            labels.add(abLabel);
            acts.add(() -> {
                if (loopStartMs < 0) {
                    loopStartMs = posMs();
                    say("🔁 Punto A fijado: " + clock(loopStartMs));
                } else if (loopEndMs < 0) {
                    long curP = posMs();
                    if (curP <= loopStartMs + 500) {
                        loopStartMs = -1L;
                        say("Bucle A-B cancelado");
                    } else {
                        loopEndMs = curP;
                        seekToMs(loopStartMs);
                        say("🔁 Bucle A-B activo: " + clock(loopStartMs) + " → " + clock(loopEndMs));
                    }
                } else {
                    loopStartMs = -1L;
                    loopEndMs = -1L;
                    say("🔁 Bucle A-B desactivado");
                }
            });
            icons.add(R.drawable.ic_p_restart);
        }
        labels.add(App.t(R.string.player_debug_now, App.t(debugOn ? R.string.player_on : R.string.player_off)));
        acts.add(() -> setDebug(!debugOn));
        icons.add(R.drawable.ic_info);
        if (!isLiveNow()) {
            labels.add(App.t(R.string.player_restart));
            acts.add(() -> { seekToMs(0); playNow(); say(App.t(R.string.player_from_start)); });
            icons.add(R.drawable.ic_p_restart);
        }
        if (canFavoriteCurrent()) {
            boolean favNow = isCurrentFavorite();
            labels.add(App.t(favNow ? R.string.player_fav_on : R.string.player_fav_off));
            acts.add(this::toggleCurrentFavorite);
            icons.add(R.drawable.ic_heart);
        }
        labels.add(casting != null ? "📺 Control TV (" + casting + ")" : "📺 Transmitir a la TV");
        acts.add(() -> { if (casting != null) openRemote(); else pickTv(); });
        icons.add(R.drawable.ic_p_cast);
        if (!isLiveNow() && !isIptvIntent()) {
            labels.add("✂ Marcar Intro / Outro");
            acts.add(this::markSkipDialog);
            icons.add(R.drawable.ic_p_next);
        }
        if (isIptvIntent()) {
            labels.add(DvrRecorder.isRecording() ? "⏹ Detener grabación DVR (" + DvrRecorder.elapsedSec() + "s)" : "⏺ Grabar canal (DVR)");
            acts.add(() -> {
                if (DvrRecorder.isRecording()) {
                    DvrRecorder.stopRecording();
                    say("✓ Grabación DVR guardada");
                } else {
                    DvrRecorder.startRecording(title.getText().toString(), activeUrl, null, null);
                    say("⏺ Grabando DVR en NEXUS_DVR");
                }
            });
            icons.add(R.drawable.ic_download);
            labels.add("📡 Guía TV (EPG)");
            acts.add(() -> EpgManager.showGuideDialog(this, currentFavoriteChannel(), DvrRecorder::scheduleProgram));
            icons.add(R.drawable.ic_live);
        }
        if (getIntent() != null && getIntent().hasExtra("ytId") && !String.valueOf(getIntent().getStringExtra("ytId")).isEmpty()) {
            labels.add("💬 Descripción, Likes y Comentarios");
            acts.add(this::showYouTubeInfoAndCommentsSheet);
            icons.add(R.drawable.ic_info);
        }
        labels.add(App.t(R.string.player_home));
        acts.add(() -> Home.goHome(this));
        icons.add(R.drawable.ic_p_home);
        int[] ids = new int[icons.size()];
        for (int i = 0; i < ids.length; i++) ids[i] = icons.get(i);
        sheet(App.t(R.string.player_more), labels.toArray(new String[0]), ids, (d, i) -> acts.get(i).run());
    }

    void showYouTubeInfoAndCommentsSheet() {
        String ytId = getIntent() != null ? getIntent().getStringExtra("ytId") : null;
        if (ytId == null || ytId.isEmpty() || isFinishing()) return;
        android.widget.ScrollView sv = new android.widget.ScrollView(this);
        sv.setBackgroundColor(Home.BG);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(16));
        sv.addView(box);

        String baseTitle = title != null ? title.getText().toString() : "";
        TextView headTv = new TextView(this);
        headTv.setText(baseTitle);
        headTv.setTextColor(Color.WHITE);
        headTv.setTextSize(16f);
        headTv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        box.addView(headTv);

        ProgressBar pb = new ProgressBar(this);
        box.addView(pb, new LinearLayout.LayoutParams(dp(26), dp(26)));

        AlertDialog dlg = new AlertDialog.Builder(this)
            .setView(sv)
            .setNegativeButton(R.string.home_close, null)
            .create();
        dlg.show();

        App.io.execute(() -> {
            YouTubeEngine.VideoDetail detail = activeYtDetail != null ? activeYtDetail : YouTubeEngine.fetchVideoDetail(ytId);
            activeYtDetail = detail;
            runOnUiThread(() -> {
                if (!dlg.isShowing() || isFinishing()) return;
                box.removeAllViews();

                TextView tTv = new TextView(this);
                tTv.setText(detail.title.isEmpty() ? baseTitle : detail.title);
                tTv.setTextColor(Color.WHITE);
                tTv.setTextSize(16f);
                tTv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                box.addView(tTv);

                if (!detail.viewsText.isEmpty() || !detail.publishedText.isEmpty()) {
                    TextView mTv = new TextView(this);
                    mTv.setText(detail.viewsText + (detail.publishedText.isEmpty() ? "" : " · " + detail.publishedText));
                    mTv.setTextColor(Home.MUTED);
                    mTv.setTextSize(12f);
                    mTv.setPadding(0, dp(3), 0, dp(8));
                    box.addView(mTv);
                }

                // Channel + Subscribe + Like buttons
                LinearLayout actBar = new LinearLayout(this);
                actBar.setGravity(Gravity.CENTER_VERTICAL);
                actBar.setPadding(0, dp(4), 0, dp(8));

                final boolean[] sub = {detail.channelSubscribed};
                TextView subBtn = new TextView(this);
                subBtn.setText(sub[0] ? "✓ Suscrito" : "Suscribirse");
                subBtn.setTextColor(Color.WHITE);
                subBtn.setTextSize(12.5f);
                subBtn.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                subBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
                subBtn.setBackground(Home.rounded(sub[0] ? 0xFF22C55E : 0xFFFF2D55, dp(12)));
                subBtn.setOnClickListener(v -> {
                    if (!YouTubeEngine.isLoggedIn()) {
                        startActivityForResult(new Intent(this, YouTubeAuthActivity.class), 945);
                        return;
                    }
                    boolean next = !sub[0];
                    sub[0] = next;
                    subBtn.setText(next ? "✓ Suscrito" : "Suscribirse");
                    subBtn.setBackground(Home.rounded(next ? 0xFF22C55E : 0xFFFF2D55, dp(12)));
                    YouTubeEngine.ChannelItem ci = new YouTubeEngine.ChannelItem();
                    ci.channelId = !detail.channelId.isEmpty() ? detail.channelId : String.valueOf(getIntent().getStringExtra("ytChannelId"));
                    ci.name = detail.channelName;
                    App.io.execute(() -> YouTubeEngine.toggleSubscribeChannel(ci, next));
                });
                actBar.addView(subBtn);

                final String[] lk = {detail.likeStatus.isEmpty() ? "INDIFFERENT" : detail.likeStatus};
                LinearLayout likeBtn = new LinearLayout(this);
                likeBtn.setGravity(Gravity.CENTER_VERTICAL);
                likeBtn.setMinimumHeight(dp(48));
                likeBtn.setPadding(dp(12), dp(8), dp(12), dp(8));
                likeBtn.setBackground(Home.rounded(Home.CARD_HI, dp(12)));
                LinearLayout.LayoutParams lbp = new LinearLayout.LayoutParams(-2, -2);
                lbp.leftMargin = dp(8);
                likeBtn.setLayoutParams(lbp);
                ImageView likeIc = new ImageView(this);
                TextView likeLbl = new TextView(this);
                likeLbl.setText(detail.likesText.isEmpty() ? "Me gusta" : detail.likesText);
                likeLbl.setTextSize(12.5f);
                likeLbl.setPadding(dp(6), 0, 0, 0);
                likeBtn.addView(likeIc, new LinearLayout.LayoutParams(dp(18), dp(18)));
                likeBtn.addView(likeLbl);
                Runnable styleYtLike = () -> {
                    boolean liked = "LIKE".equals(lk[0]);
                    likeIc.setImageResource(liked ? R.drawable.ic_thumb_up_filled : R.drawable.ic_thumb_up_outline);
                    likeIc.setColorFilter(liked ? 0xFF38BDF8 : Color.WHITE);
                    likeLbl.setTextColor(liked ? 0xFF38BDF8 : Color.WHITE);
                };
                styleYtLike.run();
                likeBtn.setOnClickListener(v -> {
                    if (!YouTubeEngine.isLoggedIn()) {
                        startActivityForResult(new Intent(this, YouTubeAuthActivity.class), 945);
                        return;
                    }
                    String act = "LIKE".equals(lk[0]) ? "INDIFFERENT" : "LIKE";
                    lk[0] = act;
                    styleYtLike.run();
                    App.io.execute(() -> YouTubeEngine.likeVideo(ytId, act));
                });
                actBar.addView(likeBtn);
                box.addView(actBar);

                if (!detail.description.isEmpty()) {
                    TextView dTv = new TextView(this);
                    dTv.setText(detail.description);
                    dTv.setTextColor(Home.TEXT);
                    dTv.setTextSize(12.5f);
                    dTv.setPadding(dp(10), dp(8), dp(10), dp(8));
                    dTv.setBackground(Home.rounded(Home.CARD, dp(10)));
                    LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
                    dlp.bottomMargin = dp(10);
                    box.addView(dTv, dlp);
                }

                TextView cHead = new TextView(this);
                cHead.setText("Comentarios (" + detail.comments.size() + ")");
                cHead.setTextColor(Home.ACCENT_LIGHT);
                cHead.setTextSize(14f);
                cHead.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
                cHead.setPadding(0, dp(4), 0, dp(6));
                box.addView(cHead);

                LinearLayout listWrap = new LinearLayout(this);
                listWrap.setOrientation(LinearLayout.VERTICAL);

                LinearLayout comp = new LinearLayout(this);
                comp.setGravity(Gravity.CENTER_VERTICAL);
                comp.setPadding(dp(8), dp(4), dp(4), dp(4));
                comp.setBackground(Home.rounded(Home.CARD, dp(10)));
                android.widget.EditText inp = new android.widget.EditText(this);
                inp.setHint("Escribe un comentario…");
                inp.setTextColor(Color.WHITE);
                inp.setHintTextColor(Home.MUTED);
                inp.setTextSize(13f);
                inp.setBackground(null);
                comp.addView(inp, new LinearLayout.LayoutParams(0, -2, 1));
                TextView send = new TextView(this);
                send.setText("Enviar");
                send.setTextColor(Color.WHITE);
                send.setPadding(dp(10), dp(8), dp(10), dp(8));
                send.setBackground(Home.rounded(0xFFFF2D55, dp(10)));
                send.setOnClickListener(btn -> {
                    String msgTxt = inp.getText().toString().trim();
                    if (msgTxt.isEmpty()) return;
                    if (!YouTubeEngine.isLoggedIn()) {
                        startActivityForResult(new Intent(this, YouTubeAuthActivity.class), 945);
                        return;
                    }
                    App.io.execute(() -> {
                        YouTubeEngine.CommentItem posted = YouTubeEngine.postComment(ytId, detail.createCommentParams, msgTxt);
                        runOnUiThread(() -> {
                            if (posted != null) {
                                inp.setText("");
                                addSimpleCommentRow(listWrap, posted, ytId, true);
                                say("✓ Comentario publicado");
                            } else {
                                say("No se pudo publicar el comentario");
                            }
                        });
                    });
                });
                comp.addView(send);
                LinearLayout.LayoutParams cplp = new LinearLayout.LayoutParams(-1, -2);
                cplp.bottomMargin = dp(8);
                box.addView(comp, cplp);
                box.addView(listWrap, new LinearLayout.LayoutParams(-1, -2));

                if (detail.comments.isEmpty()) {
                    TextView em = new TextView(this);
                    em.setText("No hay comentarios públicos.");
                    em.setTextColor(Home.MUTED);
                    listWrap.addView(em);
                } else {
                    for (YouTubeEngine.CommentItem c : detail.comments) {
                        addSimpleCommentRow(listWrap, c, ytId, false);
                    }
                }
            });
        });
    }

    private void addSimpleCommentRow(LinearLayout wrap, YouTubeEngine.CommentItem c, String ytId, boolean atTop) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(10), dp(8), dp(10), dp(8));
        row.setBackground(Home.rounded(Home.CARD, dp(10)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);
        if (c.isPinned) {
            TextView pin = new TextView(this);
            pin.setText("📌 Comentario fijado");
            pin.setTextColor(0xFF4ADE80);
            pin.setTextSize(11f);
            pin.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            row.addView(pin);
        }
        TextView au = new TextView(this);
        au.setText((c.authorName.isEmpty() ? "Usuario" : c.authorName)
            + (c.isCreator ? " ✓" : "")
            + (c.publishedText.isEmpty() ? "" : " · " + c.publishedText)
            + (c.isHearted ? " ❤️" : ""));
        au.setTextColor(Home.MUTED);
        au.setTextSize(11.5f);
        row.addView(au);
        TextView tx = new TextView(this);
        tx.setText(c.text);
        tx.setTextColor(Color.WHITE);
        tx.setTextSize(13f);
        tx.setPadding(0, dp(3), 0, dp(3));
        row.addView(tx);
        TextView st = new TextView(this);
        st.setText("👍 " + (c.likesText.isEmpty() ? "0" : c.likesText)
            + (c.replyCount > 0 ? "  ·  💬 " + c.replyCount : ""));
        st.setTextColor(Home.ACCENT_LIGHT);
        st.setTextSize(11f);
        row.addView(st);
        if (atTop) wrap.addView(row, 0); else wrap.addView(row);
    }

    void checkSmartDownloadProgress(boolean forceEnd) {
        if (!SmartFeatures.isSmartDownloadsEnabled() || isLiveNow() || isIptvIntent() || !hasPlayer()) return;
        int[] pe = pageEpisode();
        if (pe == null) return;
        Catalog.Title st = seriesInfo != null ? seriesInfo : currentFavoriteTitle();
        if (st == null) return;
        st.type = "series";
        long dur = durMs();
        long pos = forceEnd && dur > 0 ? dur : posMs();
        if (dur > 0 && dur != C.TIME_UNSET) {
            SmartFeatures.onPlaybackProgress(this, st, pe[0], pe[1], pos, dur);
        }
    }

    void markSkipDialog() {
        long cur = posMs();
        Catalog.Title st = seriesInfo != null ? seriesInfo : currentFavoriteTitle();
        String tid = st != null && st.id != null ? st.id : String.valueOf(getIntent().getStringExtra("imdb"));
        if (tid.isEmpty() || "null".equals(tid)) {
            say("Título sin ID para guardar marca");
            return;
        }
        int[] pe = pageEpisode();
        int s = pe != null ? pe[0] : 0;
        int e = pe != null ? pe[1] : 0;
        new android.app.AlertDialog.Builder(this)
            .setTitle("✂ Marcar segmento en " + clock(cur))
            .setItems(new String[]{
                "🎬 Marcar Intro aquí (+90 s)",
                "⏭ Marcar Credits / Outro desde aquí",
                "🔁 Marcar Recap aquí (+60 s)"
            }, (d, w) -> {
                Skips.Part p = w == 0 ? new Skips.Part("intro", cur, cur + 90000L)
                    : w == 1 ? new Skips.Part("credits", cur, -1)
                    : new Skips.Part("recap", cur, cur + 60000L);
                Skips.saveUserSkip(tid, s, e, p);
                skips.add(p);
                say("✓ Segmento guardado (" + p.kind + ")");
            }).show();
    }

    private Catalog.Title currentFavoriteTitle() {
        Intent in = getIntent();
        String id = in.getStringExtra("imdb");
        if ((id == null || id.isEmpty()) && WebActivity.active != null && WebActivity.active.show != null) {
            return WebActivity.active.show;
        }
        if (id == null || id.isEmpty()) return null;
        Catalog.Title t = new Catalog.Title();
        t.id = id;
        t.type = in.getBooleanExtra("series", false) ? "series" : "movie";
        String nm = in.getStringExtra("pageTitle");
        if (nm == null || nm.isEmpty()) nm = in.getStringExtra("title");
        t.name = nm == null ? "" : nm.replaceAll("\\s*·\\s*T\\d+\\s*E\\d+.*$", "").trim();
        t.poster = in.getStringExtra("image") != null ? in.getStringExtra("image") : "";
        t.tmdb = in.getStringExtra("tmdb") != null ? in.getStringExtra("tmdb") : "";
        t.anime = in.getBooleanExtra("anime", false);
        t.dorama = in.getBooleanExtra("dorama", false);
        return t.name.isEmpty() ? null : t;
    }

    private Iptv.Channel currentFavoriteChannel() {
        String u = channel();
        if (u == null || u.isEmpty()) return null;
        for (Iptv.Channel c : Iptv.all()) if (u.equals(c.url)) return c;
        Iptv.Channel c = new Iptv.Channel();
        c.url = u;
        String nm = getIntent().getStringExtra("title");
        c.name = nm == null || nm.isEmpty() ? "IPTV" : nm;
        return c;
    }

    boolean canFavoriteCurrent() {
        return isIptvIntent() || currentFavoriteTitle() != null;
    }

    boolean isCurrentFavorite() {
        if (isIptvIntent()) {
            Iptv.Channel c = currentFavoriteChannel();
            return c != null && Iptv.isFavorite(c);
        }
        Catalog.Title t = currentFavoriteTitle();
        return t != null && Catalog.isMine(t.id);
    }

    void toggleCurrentFavorite() {
        if (isIptvIntent()) {
            Iptv.Channel c = currentFavoriteChannel();
            if (c == null) return;
            Iptv.toggleFavorite(c);
            boolean now = Iptv.isFavorite(c);
            say(App.t(now ? R.string.player_fav_on : R.string.player_fav_off));
        } else {
            Catalog.Title t = currentFavoriteTitle();
            if (t == null) return;
            boolean now = Catalog.toggleMine(t);
            say(App.t(now ? R.string.title_added : R.string.title_removed));
        }
        refreshChips();
    }

    // ---- Download ----

    boolean canDownload() {
        String url = String.valueOf(getIntent().getStringExtra("url")).trim().toLowerCase(java.util.Locale.ROOT);
        return hasPlayer() && !isLiveNow() && !isIptvIntent()
            && !url.startsWith("http://127.0.0.1:")
            && (url.startsWith("http://") || url.startsWith("https://"));
    }

    /** The file name: "Movie (2024)", or "Show - S01E02 - Episode title" when the episode is known. */
    String downloadName() {
        String show = title.getText().toString();
        int[] pe = pageEpisode();
        if (seriesInfo != null && pe != null) {
            String ep = String.format(java.util.Locale.ROOT, "S%02dE%02d", pe[0], pe[1]), epTitle = "";
            for (Catalog.Episode e : seriesInfo.episodes) if (e.season == pe[0] && e.number == pe[1]) epTitle = e.title;
            return show + " - " + ep + (epTitle.isEmpty() ? "" : " - " + epTitle);
        }
        WebActivity page = WebActivity.active;
        String year = page != null && page.show != null ? String.valueOf(page.show.year) : "";
        return show + (year.matches("\\d{4}.*") ? " (" + year.substring(0, 4) + ")" : "");
    }

    void confirmDownload() {
        String url = String.valueOf(getIntent().getStringExtra("url")), headers = getIntent().getStringExtra("headers"), base = downloadName();
        String ytAudio = getIntent().getStringExtra("ytAudioUrl");
        if (ytAudio != null && !ytAudio.isEmpty()) {
            Downloads.Plan plan = new Downloads.Plan();
            plan.kind = "av";
            plan.ext = "mp4";
            plan.height = getIntent().getIntExtra("ytHeight", 1080);
            long ytSz = getIntent().getLongExtra("ytSizeBytes", 0L);
            if (ytSz > 0L) {
                plan.total = ytSz;
                showConfirm(base, plan, null);
                return;
            }
            say(App.t(R.string.dl_checking));
            App.io.execute(() -> {
                long vs = Downloads.probeContentLength(url, headers);
                long as = Downloads.probeContentLength(ytAudio, headers);
                if (vs > 0L) plan.total = vs + Math.max(0L, as);
                runOnUiThread(() -> showConfirm(base, plan, null));
            });
            return;
        }
        boolean dash = getIntent().getBooleanExtra("dash", false);
        androidx.media3.common.Format vf = player != null ? player.getVideoFormat() : null;
        int playing = vf == null ? 0 : vf.height;
        say(App.t(R.string.dl_checking));
        App.io.execute(() -> {
            Downloads.Plan plan = Downloads.plan(url, headers, dash);
            if (plan.height == 0) plan.height = playing;
            runOnUiThread(() -> showConfirm(base, plan, null));
        });
    }

    /**
     * The question itself. The file name and the folder lines can be pressed: each opens its choice and then asks again with the change.
     * custom: the name the user typed (the extension is added), or null for the one made from the title.
     */
    void showConfirm(String base, Downloads.Plan plan, String custom) {
        if (isFinishing()) return;
        String name = custom != null ? custom : Downloads.fileBase(base, plan.height);
        if (plan.qualities.size() > 1) {
            Downloads.Plan.QualityOption curQ = plan.qualities.get(Math.max(0, Math.min(plan.selectedQuality, plan.qualities.size() - 1)));
            long qBytes = curQ.sizeBytes > 0L ? curQ.sizeBytes : plan.total;
            String qSizeNote = qBytes > 0L ? "  (" + Downloads.formatSize(qBytes) + ")" : "";
            Runnable[] edits = {
                () -> Subs.pickName(this, name, n -> showConfirm(base, plan, n)),
                () -> {
                    String[] qLabels = new String[plan.qualities.size()];
                    for (int i = 0; i < plan.qualities.size(); i++) qLabels[i] = plan.qualities.get(i).label;
                    new android.app.AlertDialog.Builder(this)
                        .setTitle(App.t(R.string.dl_quality))
                        .setItems(qLabels, (d, i) -> {
                            plan.selectedQuality = i;
                            Downloads.Plan.QualityOption chosen = plan.qualities.get(i);
                            if (chosen.height > 0) plan.height = chosen.height;
                            if (!chosen.ext.isEmpty()) plan.ext = chosen.ext;
                            if (chosen.sizeBytes > 0L) plan.total = chosen.sizeBytes;
                            showConfirm(base, plan, custom);
                        })
                        .setNegativeButton(android.R.string.cancel, (d, w) -> showConfirm(base, plan, custom))
                        .setOnCancelListener(d -> showConfirm(base, plan, custom))
                        .show();
                },
                () -> Subs.pickFolder(this, () -> showConfirm(base, plan, custom))};
            Subs.ask(this, App.t(R.string.dl_confirm_title),
                new int[]{R.drawable.ic_movie, R.drawable.ic_p_quality, R.drawable.ic_folder},
                new String[]{name + "." + plan.ext + qSizeNote, App.t(R.string.dl_quality) + ": " + curQ.label, Downloads.folderPath()},
                R.drawable.ic_download, App.t(R.string.player_download), () -> download(name, plan),
                edits, new String[]{App.t(R.string.dl_name_change), App.t(R.string.dl_quality_change), App.t(R.string.dl_folder_change)});
            return;
        }
        String singleSz = plan.total > 0L ? "  (" + Downloads.formatSize(plan.total) + ")" : "";
        Runnable[] edits = {
            () -> Subs.pickName(this, name, n -> showConfirm(base, plan, n)),
            () -> Subs.pickFolder(this, () -> showConfirm(base, plan, custom))};
        Subs.ask(this, App.t(R.string.dl_confirm_title), new int[]{R.drawable.ic_movie, R.drawable.ic_folder},
            new String[]{name + "." + plan.ext + singleSz, Downloads.folderPath()},
            R.drawable.ic_download, App.t(R.string.player_download), () -> download(name, plan),
            edits, new String[]{App.t(R.string.dl_name_change), App.t(R.string.dl_folder_change)});
    }

    void download(String base, Downloads.Plan plan) {
        if (android.os.Build.VERSION.SDK_INT >= 33 && !App.tv && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 77);   // so the progress shows in the notification shade
        String ytAudio = getIntent().getStringExtra("ytAudioUrl");
        Downloads.Item it = (ytAudio != null && !ytAudio.isEmpty())
            ? Downloads.enqueueAv(getIntent().getStringExtra("url"), ytAudio, getIntent().getStringExtra("headers"), base, plan.height, plan.ext)
            : Downloads.enqueue(getIntent().getStringExtra("url"), getIntent().getStringExtra("headers"), base, getIntent().getBooleanExtra("dash", false), plan);
        say(App.t(R.string.dl_added, it.name + "." + it.ext));
    }

    // ---- Skip intro, recap and credits ----

    /** Where the intro, recap and credits are (TheIntroDB, AniSkip, or SponsorBlock for YouTube), once the title is known. */
    void loadSkips() {
        String ytId = getIntent().getStringExtra("ytId");
        if (ytId != null && !ytId.isEmpty() && !skipsAsked) {
            skipsAsked = true;
            App.io.execute(() -> {
                List<Skips.Part> found = Skips.sponsorBlock(ytId);
                runOnUiThread(() -> skips = found);
            });
            return;
        }
        WebActivity page = WebActivity.active;
        Catalog.Title t = seriesInfo != null ? seriesInfo : page != null ? page.show : null;
        if (t == null || skipsAsked || !getIntent().hasExtra("pageTitle")) return;
        int[] pe = pageEpisode();
        if (t.series() && pe == null) return;
        skipsAsked = true;
        App.io.execute(() -> {
            if (t.tmdb.isEmpty() && t.id.startsWith("tt")) Catalog.fill(t);   // the catalog's detail page has the TMDB id
            List<Skips.Part> found = Skips.find(t, pe == null ? 0 : pe[0], pe == null ? 0 : pe[1]);
            runOnUiThread(() -> skips = found);
        });
    }

    /**
     * Every half second: in an intro or recap, offer to skip it; in the credits (or the next-episode preview), offer the next
     * episode (only a press moves on), or to skip the credits when they don't run to the end.
     */
    void checkSkip() {
        if (!hasPlayer() || inPip) return;   // the small window is just the picture
        long pos = posMs(), dur = durMs();
        Skips.Part now = null;
        int[] next = episodeStep(1);
        if (dur > 0 && dur != C.TIME_UNSET && panel == null) {
            for (Skips.Part p : skips) if (p.has(pos, dur) && !skipDone.contains(p)) { now = p; break; }
            if (now == null && next != null && dur - pos < 30000) {
                boolean known = false;
                for (Skips.Part p : skips) if (p.closing() && p.usable(dur) && p.start < dur) known = true;
                if (!known) {
                    if (tail == null || tail.start != dur - 30000) tail = new Skips.Part("credits", dur - 30000, -1);
                    if (!skipDone.contains(tail)) now = tail;
                }
            }
        }
        boolean end = now != null && now.closing();
        if (now == null || (end && next == null && now.end < 0)) { skipShown = null; skipBtn.setVisibility(View.GONE); return; }
        skipShown = now;
        if (end && next != null) {
            skipBtn.setText(App.t(R.string.player_next_episode, next[0], next[1]));
        } else {
            boolean ytSponsorAuto = "sponsor".equals(now.kind) && App.prefs.getBoolean("ytSponsorBlock", true);
            if (!end && (ytSponsorAuto || App.prefs.getBoolean("autoSkip", true)) && isPlayingNow()) {
                skipShown = now;
                pressSkip();
                say("sponsor".equals(now.kind) ? App.t(R.string.yt_sponsorblock_skipped)
                    : App.t(now.kind.equals("recap") ? R.string.player_skipped_recap : R.string.player_skipped_intro));
                return;
            }
            skipBtn.setText("sponsor".equals(now.kind) ? "⚡ Saltar Patrocinio"
                : App.t(now.kind.equals("recap") ? R.string.player_skip_recap : end ? R.string.player_skip_credits : R.string.player_skip_intro));
        }
        if (skipBtn.getVisibility() != View.VISIBLE) {
            skipBtn.setVisibility(View.VISIBLE);
            if (!inRow() && panel == null) skipBtn.requestFocus();
        }
    }

    void pressSkip() {
        Skips.Part p = skipShown;
        if (p == null || !hasPlayer()) return;
        skipDone.add(p);
        skipBtn.setVisibility(View.GONE);
        int[] next = episodeStep(1);
        if (p.closing() && next != null) { playEpisode(next[0], next[1]); return; }
        long dur = durMs();
        long target = p.end < 0 ? (dur == C.TIME_UNSET ? posMs() : dur) : p.end;
        if (!usingVlc && player != null) {
            player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.NEXT_SYNC);
            player.seekTo(target);
            player.setSeekParameters(androidx.media3.exoplayer.SeekParameters.CLOSEST_SYNC);
        } else {
            seekToMs(target);
        }
    }

    // ---- Episodes, Next, Sub / Dub ----

    /** The series playing, with its episodes: the page's (opened from the catalog), else looked up by the page's title. Once, in the background. */
    void loadSeries() {
        WebActivity page = WebActivity.active;
        if (page == null || seriesInfo != null || !getIntent().hasExtra("pageTitle")) return;
        Catalog.Title known = page.show;
        if (known != null && !known.series()) return;
        if (known == null && pageEpisode() == null) return;   // a movie, or a page that doesn't say it is an episode
        String name = History.cleanTitle(String.valueOf(getIntent().getStringExtra("pageTitle")), String.valueOf(getIntent().getStringExtra("site")));
        App.io.execute(() -> {
            Catalog.Title t = known;
            if (t == null) {
                String id = Subs.imdbFor(name.replaceAll("(?i)\\b(S\\d+\\s*E\\d+|season \\d+|episode \\d+)\\b.*", "").trim(), true);
                if (id.isEmpty()) return;
                t = new Catalog.Title();
                t.id = id;
                t.type = "series";
                t.name = name;
            }
            if (t.episodes.isEmpty()) Catalog.fill(t);
            Catalog.Title done = t;
            runOnUiThread(() -> {
                if (isFinishing() || done.episodes.isEmpty()) return;
                seriesInfo = done;
                if (page.show == null) page.show = done;
                refreshChips();
                loadSkips();
            });
        });
    }

    /** The episode after (dir 1) or before (dir -1) the one playing, by season then number; null at either end or when unknown. */
    int[] episodeStep(int dir) {
        int[] pe = pageEpisode();
        if (seriesInfo == null || pe == null) return null;
        long now = Math.max(1, pe[0]) * 100000L + pe[1], best = 0;
        for (Catalog.Episode e : seriesInfo.episodes) {
            long k = e.season * 100000L + e.number;
            if ((k - now) * dir > 0 && (best == 0 || (k - best) * dir < 0)) best = k;
        }
        return best == 0 ? null : new int[]{(int) (best / 100000), (int) (best % 100000)};
    }

    /** Leave the player and let the page open that episode (WebActivity.openEpisode); its stream comes back here. */
    void playEpisode(int season, int episode) {
        WebActivity page = WebActivity.active;
        if (page == null) { finish(); return; }
        page.pendingEpisode = new int[]{season, episode};
        Toast.makeText(this, App.t(R.string.player_season_episode, season, episode), Toast.LENGTH_SHORT).show();
        finish();
    }

    int panelSeason;

    /** A series' episodes in the same strip as channels and movies: every season in order (a window of them around the one playing). */
    void episodesPanel() {
        if (seriesInfo == null) return;
        List<Catalog.Episode> all = seriesInfo.episodes;
        int[] pe = pageEpisode();
        int at = -1;
        for (int i = 0; i < all.size(); i++) if (pe != null && all.get(i).season == Math.max(1, pe[0]) && all.get(i).number == pe[1]) at = i;
        int from = Math.max(0, Math.min(Math.max(at, 0) - 20, all.size() - 60)), now = at;
        List<Catalog.Episode> list = all.subList(from, Math.min(all.size(), from + 60));
        shelf(App.t(R.string.player_episodes), list.size(), 2, i -> {
            Catalog.Episode e = list.get(i);
            return new String[]{"S" + e.season + " E" + e.number + (e.title.isEmpty() ? "" : "  " + e.title), e.thumb};
        }, i -> { if (i != now - from) playEpisode(list.get(i).season, list.get(i).number); }, at - from);
    }

    GradientDrawable pill(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(18));
        d.setColor(color);
        return d;
    }

    GradientDrawable rounded(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setCornerRadius(dp(12));
        d.setColor(color);
        return d;
    }

    /** `min`: the card's width in pixels (the picture is kept no bigger). */
    void loadStill(ImageView into, String url, int min) {
        String key = url + "@" + min;
        into.setTag(key);
        android.graphics.Bitmap hit = Home.images.get(key);
        if (hit != null) { into.setImageBitmap(hit); return; }
        Home.imagePool.execute(() -> {
            android.graphics.Bitmap b = Home.fetch(url, min);
            if (b == null) return;
            Home.images.put(key, b);
            runOnUiThread(() -> { if (key.equals(into.getTag())) into.setImageBitmap(b); });
        });
    }

    void closePanel() {
        if (panel == null) return;
        ((android.view.ViewGroup) panel.getParent()).removeView(panel);
        panel = null;
        bottomBar.setTranslationY(0);
        bottomBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xCC000000}));
        if (shelfOpen) { shelfOpen = false; showControls(); }   // the controls were held open for the strip: their timer runs again
    }

    /** Sub / Dub: the page's own choice (a dropdown or toggle that frame.js found: label -> its key), else Sub and Dub by the site's address (key ""). */
    Map<String, String> subDub() {
        Map<String, String> out = new java.util.LinkedHashMap<>();
        WebActivity page = WebActivity.active;
        if (page == null) return out;
        if (page.audios.size() >= 2) for (Map.Entry<String, String[]> e : page.audios.entrySet()) out.put(e.getValue()[0], e.getKey());
        else if (page.show != null && page.show.anime && Sites.hasAudioLink(page.siteUrl) && pageEpisode() != null) {
            out.put("Sub", "");
            out.put("Dub", "");
        }
        return out;
    }

    /** The Sub / Dub playing: the page's selected one, else the one picked for this site before, else Sub. */
    String subDubNow() {
        WebActivity page = WebActivity.active;
        if (page == null) return "";
        for (String[] v : page.audios.values()) if (!v[1].isEmpty()) return v[0];
        String want = App.prefs.getString("siteAudio:" + page.siteKey(), "");
        return want.isEmpty() ? "Sub" : want;
    }

    /** One tap switches between two (Sub, Dub); more than two (Sub, Dub, Hindi) are listed. */
    void pickSubDub() {
        Map<String, String> m = subDub();
        if (m.size() < 2) return;
        List<String> labels = new ArrayList<>(m.keySet());
        String now = subDubNow();
        if (labels.size() == 2) {
            String other = labels.get(labels.get(0).equalsIgnoreCase(now) ? 1 : 0);
            switchSubDub(other, m.get(other));
            return;
        }
        List<String> shown = new ArrayList<>();
        for (String l : labels) shown.add(l + (l.equalsIgnoreCase(now) ? "  \u2713" : ""));
        sheet(App.t(R.string.player_sub_dub, now), shown.toArray(new String[0]), (d, i) -> switchSubDub(labels.get(i), m.get(labels.get(i))));
    }

    void switchSubDub(String label, String key) {
        WebActivity page = WebActivity.active;
        if (page == null) return;
        page.rememberAudio(label);
        carryMs = posMs();   // the same episode in the other language: carry on from here
        carryAt = SystemClock.elapsedRealtime();
        if (!key.isEmpty()) {
            for (Map.Entry<String, String[]> e : page.audios.entrySet()) e.getValue()[1] = e.getKey().equals(key) ? "1" : "";   // the pick is now the one playing
            page.switchServer(key);
        }
        else {
            int[] pe = pageEpisode();
            page.pendingEpisode = new int[]{Math.max(1, pe[0]), pe[1]};
        }
        say(label);
        finish();
    }

    // ---- OpenSubtitles ----

    /** Movies, series, anime and catalog items (never a live channel). */
    boolean canSearchSubs() {
        return (getIntent().hasExtra("pageTitle") || getIntent().hasExtra("imdb")) && hasPlayer() && !isLiveNow();
    }

    /** Pick which installed Subtitle Addon (or All) to query, then choose subtitle language. */
    void pickSubtitleAddonAndSearch() {
        List<StremioAddons.Addon> addons = StremioAddons.subtitleAddons();
        List<String> labels = new ArrayList<>();
        List<String> filters = new ArrayList<>();
        labels.add("✨ Todos los Addons + OpenSubtitles (" + addons.size() + ")");
        filters.add(null);
        labels.add("🌐 OpenSubtitles Directo");
        filters.add("__direct_os__");
        for (StremioAddons.Addon a : addons) {
            labels.add("🧩 " + a.name);
            filters.add(a.manifestUrl);
        }
        int manageIdx = labels.size();
        labels.add("⚙ Instalar más Addons de Subtítulos…");
        sheet("🧩 Addons de Subtítulos", labels.toArray(new String[0]), (d, i) -> {
            if (i == manageIdx) {
                startActivity(new Intent(this, AddonsActivity.class));
            } else {
                searchSubs(filters.get(i));
            }
        });
    }

    /** Search: pick a language (the one picked last, the device's and English first), then a file in it. */
    void searchSubs() {
        searchSubs(null);
    }

    void searchSubs(String addonFilter) {
        List<String> codes = Subs.languages(), names = new ArrayList<>();
        for (String c : codes) names.add(Subs.language(c));
        sheet(App.t(R.string.player_subs_language), names.toArray(new String[0]), (d, i) -> {
            say(App.t(R.string.player_searching_subs));
            findSubs(codes.get(i), addonFilter, found -> pickRelease(codes.get(i), found), true);
        });
    }

    /** The files in one language for what is playing go to `then` (main thread) when there are any; `loud` says why when there are none. */
    void findSubs(String lang, java.util.function.Consumer<List<Subs.Sub>> then, boolean loud) {
        findSubs(lang, null, then, loud);
    }

    void findSubs(String lang, String addonFilter, java.util.function.Consumer<List<Subs.Sub>> then, boolean loud) {
        Intent in = getIntent();
        String imdb = in.getStringExtra("imdb");
        String rawTitle = in.hasExtra("pageTitle") ? in.getStringExtra("pageTitle") : in.getStringExtra("title");
        String title = History.cleanTitle(String.valueOf(rawTitle), String.valueOf(in.getStringExtra("site")));
        int[] pe = pageEpisode();
        final int s = pe == null ? 0 : Math.max(1, pe[0]), e = pe == null ? 0 : pe[1];
        final boolean isAnime = in.getBooleanExtra("anime", false) || (imdb != null && imdb.startsWith("kitsu:"));
        final boolean needsEpisode = in.getBooleanExtra("series", false) && pe == null;
        final String mediaType = isAnime ? "anime" : (s > 0 ? "series" : "movie");
        App.io.execute(() -> {
            boolean hasKnownId = imdb != null && !imdb.isEmpty() && !"null".equals(imdb)
                && (imdb.startsWith("tt") || imdb.startsWith("kitsu:") || imdb.startsWith("tmdb:"));
            String id = needsEpisode ? "" : (hasKnownId ? imdb : Subs.imdbFor(title, s > 0 || isAnime));
            List<Subs.Sub> found = id.isEmpty() ? null : Subs.search(id, s, e, lang, mediaType, addonFilter);
            runOnUiThread(() -> {
                if (isFinishing() || !hasPlayer()) return;
                if (found == null) { if (loud) say(App.t(needsEpisode ? R.string.player_open_episode : R.string.player_not_on_opensubs)); }
                else if (found.isEmpty()) { if (loud) say(App.t(R.string.player_no_subs_lang, Subs.language(lang))); }
                else then.accept(found);
            });
        });
    }

    void pickRelease(String lang, List<Subs.Sub> found) {
        List<Subs.Sub> files = found.subList(0, Math.min(60, found.size()));
        List<String> names = new ArrayList<>();
        for (Subs.Sub f : files) names.add(f.release + (f.hearingImpaired ? "  \u00B7  CC" : "") + (f.source.equals("OpenSubtitles") ? "" : "  \u00B7  " + f.source));
        sheet(App.t(R.string.player_pick_release, Subs.language(lang)), names.toArray(new String[0]), (d, j) -> {
                for (String k : subKeys(false)) { Subs.remember(k, files.get(j)); Subs.rememberTrack(k, null, "", 0); }   // the file replaces a track picked before
                addSubtitle(files.get(j));
            });
    }

    /** Which movie or episode is playing, to remember its subtitle file: IMDb id (else the page's title), plus season and episode. Null for an episode we can't tell. */
    List<String> subKeys(boolean older) {
        Intent in = getIntent();
        List<String> keys = new ArrayList<>();
        int[] pe = pageEpisode();
        if (pe == null && in.getBooleanExtra("series", false)) return keys;
        String tail = pe == null ? "" : ":" + pe[0] + ":" + pe[1], site = String.valueOf(in.getStringExtra("site")), raw = String.valueOf(in.getStringExtra("pageTitle"));
        String imdb = in.getStringExtra("imdb");
        boolean hasImdb = imdb != null && !imdb.isEmpty() && !imdb.equals("null");
        if (hasImdb) keys.add(imdb + tail);
        String title = History.same(History.titleOf(raw, site));
        if (!title.isEmpty()) keys.add("t:" + title + tail);
        if (older && !hasImdb) keys.add(History.cleanTitle(raw, site).toLowerCase(Locale.ROOT) + tail);   // how earlier versions filed a title without an IMDb id
        return keys;
    }

    /** The stream's own subtitle track picked for this video before: the same language and name, else the same place in the list; false when none fits. */
    boolean restoreTrack(JSONObject r) {
        String want = androidx.media3.common.util.Util.normalizeLanguageCode(r.optString("lang")), label = r.optString("label");
        int idx = r.optInt("index"), n = 0, score = 0, bestT = -1;
        Tracks.Group best = null;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int t = 0; t < g.length; t++) {
                if (!g.isTrackSupported(t)) continue;
                androidx.media3.common.Format f = g.getTrackFormat(t);
                n++;
                int sc = (!want.isEmpty() && f.language != null && androidx.media3.common.util.Util.normalizeLanguageCode(f.language).equals(want) ? 2 : 0)
                    + (labelOf(f, R.string.player_subs_n, n).equals(label) ? 2 : 0) + (n == idx ? 1 : 0);
                if (sc > score) { score = sc; best = g; bestT = t; }
            }
        }
        if (best == null || score < 2) return false;   // neither the language nor the name matches: leave it off
        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .clearOverridesOfType(C.TRACK_TYPE_TEXT).addOverride(new TrackSelectionOverride(best.getMediaTrackGroup(), bestT)).build());
        say(App.t(R.string.player_subs_lang, labelOf(best.getTrackFormat(bestT), R.string.player_subs_n, n)));
        return true;
    }

    /** At the start: the file picked for this video before; else, with Auto subtitles on, the stream's own track or OpenSubtitles' first file in your language. */
    void autoSubs() {
        if (!canSearchSubs()) return;
        Subs.Sub kept = null;
        JSONObject track = null;
        for (String k : subKeys(true)) {
            if (kept == null) kept = Subs.remembered(k);
            if (track == null) track = Subs.rememberedTrack(k);
        }
        // A pick found under one key is filed under the others too: opened from the catalog or from Continue watching, it is the same video
        if (kept != null) { for (String k : subKeys(false)) Subs.remember(k, kept); addSubtitle(kept); return; }
        if (usingVlc || player == null) return;
        if (track != null) {
            for (String k : subKeys(false)) Subs.rememberTrack(k, track.optString("lang"), track.optString("label"), track.optInt("index"));
            if (restoreTrack(track)) return;
        }
        if (!Subs.auto()) return;
        String lang = Subs.preferred(), want = androidx.media3.common.util.Util.normalizeLanguageCode(lang);
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int t = 0; t < g.length; t++) {
                String l = g.getTrackFormat(t).language;
                if (!g.isTrackSupported(t) || l == null || !androidx.media3.common.util.Util.normalizeLanguageCode(l).equals(want)) continue;
                player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                    .addOverride(new TrackSelectionOverride(g.getMediaTrackGroup(), t)).build());
                say(App.t(R.string.player_subs_lang, Subs.language(lang)));
                return;
            }
        }
        findSubs(lang, found -> addSubtitle(found.get(0)), false);   // the most downloaded file in your language
    }

    // ---- Volume boost (200% base, 300% unlocked at Level 15 > Swipe Bar Level 10) ----

    static final int BOOST_MAX = 20;        // legacy dialog & base boost cap
    static final int BOOST_BASE_MAX = 20;   // up to 200% (+20 dB) before Level 15
    static final int BOOST_ULTRA_MAX = 30;  // up to 300% (+30 dB) unlocked at Level 15

    static int maxBoostAllowed() {
        return BOOST_ULTRA_MAX;
    }

    /** Settings, Volume boost: the dB every video starts with. */
    static int boostDb() {
        return Math.max(0, Math.min(maxBoostAllowed(), App.prefs.getInt("boost", 0)));
    }

    /** Settings, Dialog boost: the level every video starts with. 10 is what the old on / off switch meant by On. */
    static int dialogLevel() {
        int level = App.prefs.contains("dialogLevel") ? App.prefs.getInt("dialogLevel", 0) : App.prefs.getBoolean("dialogBoost", false) ? 10 : 0;
        return Math.max(0, Math.min(BOOST_MAX, level));
    }

    static String boostLabel(int db) {
        if (db == 0) return App.t(R.string.player_off);
        if (db > BOOST_BASE_MAX) return App.t(R.string.player_db, db) + " · 300%";
        return App.t(R.string.player_db, db);
    }

    void releaseAudioFx() {
        if (dpAudio != null) {
            try { dpAudio.release(); } catch (Throwable ignored) { }
            dpAudio = null;
        }
        if (booster != null) {
            try { booster.release(); } catch (Throwable ignored) { }
            booster = null;
        }
        if (voices != null) {
            try { voices.release(); } catch (Throwable ignored) { }
            voices = null;
        }
    }

    /**
     * Distortion-free Super Volume (up to 300%) & Dialog clarity.
     * On API 28+, uses DynamicsProcessing (sub-bass speaker protection pre-EQ + 5-band MBC
     * + brickwall -1.2dB limiter) so loud gains stay crystal clear with zero clipping/distortion.
     * On LibVLC, pairs --audio-filter=compressor with smooth 100..300% scaling.
     */
    void applyBoost(boolean told) {
        boolean had = dpAudio != null || booster != null || voices != null;
        releaseAudioFx();
        if (usingVlc && vlcPlayer != null) {
            float rawVlcBoost = Math.max(0f, boost + gestureBoostDb + voice * 0.25f);
            int vol = Math.min(300, Math.max(100, 100 + Math.round(rawVlcBoost * (200f / 30f))));
            try { vlcPlayer.setVolume(vol); } catch (Throwable ignored) { }
            return;
        }
        if (player == null) return;
        float rawDb = Math.min(34f, Math.max(0f, boost + gestureBoostDb + voice * 0.35f));
        if (rawDb <= 0.01f && voice <= 0) {
            if (had) player.setAudioSessionId(((AudioManager) getSystemService(AUDIO_SERVICE)).generateAudioSessionId());
            return;
        }
        // Smooth perceptual gain curve keeps generous dynamic headroom all the way to 300%
        float safeGainDb = rawDb <= 15f
            ? (rawDb * 0.92f)
            : (rawDb <= 24f ? (13.8f + (rawDb - 15f) * 0.65f) : (19.65f + (rawDb - 24f) * 0.45f));
        float boostRatio = Math.min(1f, rawDb / 30f);
        int sessionId = player.getAudioSessionId();
        if (sessionId == 0) return;

        if (android.os.Build.VERSION.SDK_INT >= 28) {
            try {
                android.media.audiofx.DynamicsProcessing.Config.Builder cfg =
                    new android.media.audiofx.DynamicsProcessing.Config.Builder(
                        android.media.audiofx.DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                        2,
                        true, 5,
                        true, 5,
                        false, 0,
                        true
                    );
                cfg.setInputGainAllChannelsTo(safeGainDb);

                // Always engage Pre-EQ to protect mobile speakers from sub-bass overload at 200-300%
                float[] preFreq = {65f, 150f, 550f, 2400f, 9500f};
                float voiceRatio = voice / 20f;
                float subCut = -3.5f * boostRatio - 4.0f * voiceRatio;
                float lowCut = -1.5f * boostRatio - 2.0f * voiceRatio;
                float midDip = -0.8f * voiceRatio;
                float presLift = 1.2f * boostRatio + 2.2f * voiceRatio;
                float airTame = -0.8f * boostRatio - 0.6f * voiceRatio;
                float[] preGain = {subCut, lowCut, midDip, presLift, airTame};
                android.media.audiofx.DynamicsProcessing.Eq preEq =
                    new android.media.audiofx.DynamicsProcessing.Eq(true, true, 5);
                for (int i = 0; i < 5; i++) {
                    preEq.setBand(i, new android.media.audiofx.DynamicsProcessing.EqBand(true, preFreq[i], preGain[i]));
                }
                cfg.setPreEqAllChannelsTo(preEq);

                // 5-band smooth multiband compressor tames bass bursts & sibilance before the brickwall stage
                float[] mbcFreq = {110f, 350f, 1200f, 4200f, 12000f};
                android.media.audiofx.DynamicsProcessing.Mbc mbc =
                    new android.media.audiofx.DynamicsProcessing.Mbc(true, true, 5);
                for (int i = 0; i < 5; i++) {
                    float bandThresh = i == 0 ? -22f : (i == 4 ? -18f : -16f);
                    float bandRatio = i == 0 ? 3.2f : (i == 1 ? 2.6f : 2.3f);
                    mbc.setBand(i, new android.media.audiofx.DynamicsProcessing.MbcBand(
                        true, mbcFreq[i], 2.5f, 75.0f, bandRatio, bandThresh, 6.0f, -75.0f, 1.0f, 0.0f, 0.0f));
                }
                cfg.setMbcAllChannelsTo(mbc);

                // Brickwall anti-clipping limiter guarantees zero digital distortion at 200% & 300%
                android.media.audiofx.DynamicsProcessing.Limiter limiter =
                    new android.media.audiofx.DynamicsProcessing.Limiter(
                        true, true, 0, 0.4f, 55.0f, 12.0f, -1.2f, 0.0f);
                cfg.setLimiterAllChannelsTo(limiter);

                dpAudio = new android.media.audiofx.DynamicsProcessing(0, sessionId, cfg.build());
                dpAudio.setEnabled(true);
                return;
            } catch (Throwable e) {
                Log.w(TAG, "DynamicsProcessing fallback", e);
                if (dpAudio != null) {
                    try { dpAudio.release(); } catch (Throwable ignored) { }
                    dpAudio = null;
                }
            }
        }

        // Safe API 26-27 fallback capped cleanly to avoid clipping
        try {
            int safeGainMb = Math.min(1650, Math.round(rawDb * 55f));
            if (safeGainMb > 0) {
                booster = new android.media.audiofx.LoudnessEnhancer(sessionId);
                booster.setTargetGain(safeGainMb);
                booster.setEnabled(true);
            }
            if (voice > 0 || rawDb > 12f) {
                voices = new android.media.audiofx.Equalizer(0, sessionId);
                short[] range = voices.getBandLevelRange();
                for (short b = 0; b < voices.getNumberOfBands(); b++) {
                    int hz = voices.getCenterFreq(b) / 1000;
                    int level = (hz < 120 ? -850 : hz < 350 ? -450 : hz <= 4500 ? 150 : -200);
                    voices.setBandLevel(b, (short) Math.max(range[0], Math.min(range[1], level)));
                }
                voices.setEnabled(true);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "audio boost", e);
            if (told) say(App.t(R.string.player_boost_unsupported));
        }
    }

    /**
     * Volume boost (0-30 / up to 300% distortion-free) and Dialog boost (0-20) with − and +.
     * From Settings they are saved; from the player they change this video only.
     */
    static void audioPanel(android.app.Activity a, java.util.function.IntSupplier boost, java.util.function.IntConsumer setBoost,
                           java.util.function.IntSupplier level, java.util.function.IntConsumer setLevel, Runnable closed) {
        LinearLayout body = new LinearLayout(a);
        body.setOrientation(LinearLayout.VERTICAL);
        List<Runnable> refresh = new ArrayList<>();
        Runnable after = () -> { for (Runnable r : refresh) r.run(); };
        Subs.row(a, body, refresh, App.t(R.string.home_volume_boost), () -> boostLabel(boost.getAsInt()),
            by -> {
                int next = boost.getAsInt() + by;
                int cap = maxBoostAllowed();
                setBoost.accept(Math.max(0, Math.min(cap, next)));
            }, after);
        Subs.row(a, body, refresh, App.t(R.string.home_dialog_boost), () -> level.getAsInt() == 0 ? App.t(R.string.player_off) : String.valueOf(level.getAsInt()),
            by -> setLevel.accept(Math.max(0, Math.min(BOOST_MAX, level.getAsInt() + by))), after);
        String help = App.t(R.string.audio_help)
            + "\n⚡ Modo Super Volumen 300% (+30 dB) con limitador anti-distorsión activo.";
        Subs.show(a, App.t(R.string.audio_title), body, help, () -> { setBoost.accept(0); setLevel.accept(0); after.run(); }, closed);
    }

    // Side-load the file and restart the stream at the same spot with it switched on
    /** Downloads the file (unpacked, converted to UTF-8, kept for next time), then shows it as the subtitle track. */
    void addSubtitle(Subs.Sub sub) {
        App.io.execute(() -> {
            SubFetch.Fetched f;
            try {
                f = Subs.fetch(sub);
            } catch (java.io.IOException e) {
                runOnUiThread(() -> say(App.t(R.string.player_subs_failed)));
                return;
            }
            runOnUiThread(() -> { if (hasPlayer() && !isFinishing()) showSubtitle(sub, f); });
        });
    }

    void showSubtitle(Subs.Sub sub, SubFetch.Fetched f) {
        activeSubMeta = sub;
        activeRawSub = f;
        if (Subs.translateEnabled()) {
            final String tgt = TextTranslator.deviceTargetLang();
            say(App.t(R.string.player_subs_translating, tgt.toUpperCase(Locale.ROOT)));
            App.io.execute(() -> {
                SubFetch.Fetched tr = SubTranslator.translateFile(f, tgt);
                runOnUiThread(() -> {
                    if (isFinishing() || !hasPlayer() || activeRawSub != f) return;
                    applyFetchedSubtitle(sub, tr);
                });
            });
            return;
        }
        applyFetchedSubtitle(sub, f);
    }

    void applyFetchedSubtitle(Subs.Sub sub, SubFetch.Fetched eff) {
        if (usingVlc && vlcPlayer != null) {
            try {
                vlcPlayer.addSlave(Media.Slave.Type.Subtitle, Uri.fromFile(eff.file), true);
            } catch (Throwable ignored) { }
            say(App.t(R.string.player_subs_lang, Subs.language(sub.lang)
                + (Subs.translateEnabled() ? " -> " + TextTranslator.deviceTargetLang().toUpperCase(Locale.ROOT) : "")));
            refreshChips();
        } else if (player != null) {
            String mime = eff.ext.equals("vtt") ? MimeTypes.TEXT_VTT : eff.ext.equals("srt") ? MimeTypes.APPLICATION_SUBRIP : MimeTypes.TEXT_SSA;
            if (subList == null) subList = new ArrayList<>();
            subList.removeIf(c -> "opensubtitles".equals(c.id));
            String label = Subs.language(sub.lang) + " (" + sub.source
                + (Subs.translateEnabled() ? " -> " + TextTranslator.deviceTargetLang().toUpperCase(Locale.ROOT) : "") + ")";
            subList.add(new MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(eff.file)).setId("opensubtitles").setMimeType(mime)
                .setLanguage(sub.lang).setLabel(label).setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build());
            mediaItem.setSubtitleConfigurations(subList);
            long pos = player.getCurrentPosition();
            boolean playing = player.getPlayWhenReady();
            player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon().clearOverridesOfType(C.TRACK_TYPE_TEXT).setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build());
            player.setMediaItem(mediaItem.build(), pos);
            player.prepare();
            player.setPlayWhenReady(playing);
            say(App.t(R.string.player_subs_lang, Subs.language(sub.lang)));
        }
        syncCues = null;
        syncTries = 0;
        syncSet = Subs.delayMs;
        App.io.execute(() -> {
            try {
                List<long[]> cues = SubSync.cues(eff.file);
                runOnUiThread(() -> syncCues = cues);
            } catch (java.io.IOException ignored) { }
        });
        App.main.removeCallbacks(syncCheck);
        App.main.postDelayed(syncCheck, 45000);
    }

    void refreshActiveSubTranslation() {
        if (activeRawSub != null && activeSubMeta != null) {
            showSubtitle(activeSubMeta, activeRawSub);
        } else if (!usingVlc && player != null) {
            showCues(player.getCurrentCues());
            say(App.t(R.string.player_subs_translate) + ": " + Subs.translateLabel());
        } else {
            say(App.t(R.string.player_subs_translate) + ": " + Subs.translateLabel());
        }
    }

    /** Every 45 s (8 times at most) until the file is lined up with the speech, unless you set the timing yourself. */
    final Runnable syncCheck = new Runnable() {
        @Override public void run() {
            if (!hasPlayer() || usingVlc || isFinishing() || syncCues == null || Subs.delayMs != syncSet || syncTries++ >= 8) return;
            float[] level = meter.snapshot();
            List<long[]> cues = syncCues;
            App.io.execute(() -> {
                Long d = SubSync.offset(level, cues);
                Log.i("SubSync", "try " + syncTries + ": " + (d == null ? "not sure yet" : d + " ms"));
                runOnUiThread(() -> {
                    if (player == null || isFinishing() || Subs.delayMs != syncSet) return;
                    if (d == null) { App.main.postDelayed(syncCheck, 45000); return; }
                    if (Math.abs(d - Subs.delayMs) < 250) return;   // already in sync
                    boolean jump = Math.abs(d - Subs.delayMs) > 5000;
                    Subs.delayMs = syncSet = d;
                    if (jump) seekToMs(posMs());
                    say(App.t(R.string.player_subs_synced, Subs.delayLabel()));
                });
            });
        }
    };

    // ---- Picture in picture (phone): Home while a video plays keeps it playing in a small window ----

    static final String PIP_TOGGLE = "me.champdev.weblock.PIP_TOGGLE";
    boolean inPip, offScreen;   // in the small window; stopped (not seen at all)
    final android.content.BroadcastReceiver pipToggle = new android.content.BroadcastReceiver() {
        @Override public void onReceive(android.content.Context c, Intent i) {
            if (!hasPlayer()) return;
            if (isPlayingNow()) pauseNow(); else playNow();
        }
    };

    boolean canPip() {
        return !App.tv && hasPlayer() && casting == null && !isFinishing()
            && getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE);
    }

    /** The window's shape (the picture's, within what Android allows), a play / pause button, and (Android 12+) going in by itself on Home while playing. */
    android.app.PictureInPictureParams pipParams() {
        float r = videoRatio > 0 ? Math.max(0.42f, Math.min(2.38f, videoRatio)) : 16f / 9;
        boolean playing = isPlayingNow();
        String label = App.t(playing ? R.string.player_pause : R.string.player_play);
        android.app.PendingIntent pi = android.app.PendingIntent.getBroadcast(this, 0, new Intent(PIP_TOGGLE).setPackage(getPackageName()),
            android.app.PendingIntent.FLAG_IMMUTABLE | android.app.PendingIntent.FLAG_UPDATE_CURRENT);
        android.app.RemoteAction act = new android.app.RemoteAction(android.graphics.drawable.Icon.createWithResource(this, playing ? R.drawable.ic_p_pause : R.drawable.ic_p_play), label, label, pi);
        android.app.PictureInPictureParams.Builder b = new android.app.PictureInPictureParams.Builder()
            .setAspectRatio(new android.util.Rational(Math.round(r * 1000), 1000)).setActions(Collections.singletonList(act));
        if (android.os.Build.VERSION.SDK_INT >= 31) b.setAutoEnterEnabled(playing).setSeamlessResizeEnabled(true);
        return b.build();
    }

    void updatePip() {
        if (canPip()) try { setPictureInPictureParams(pipParams()); } catch (IllegalStateException ignored) { }
    }

    // Before Android 12 there is no going in by itself: Home (leaving while it plays) asks for it
    @Override protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (android.os.Build.VERSION.SDK_INT < 31 && canPip() && isPlayingNow()) {
            try { enterPictureInPictureMode(pipParams()); } catch (IllegalStateException ignored) { }
        }
    }

    @Override public void onPictureInPictureModeChanged(boolean in, android.content.res.Configuration c) {
        super.onPictureInPictureModeChanged(in, c);
        inPip = in;
        if (debug != null) debug.setVisibility(debugOn && !in ? View.VISIBLE : View.GONE);
        if (in) {
            closePanel();
            hideControls();
            skipBtn.setVisibility(View.GONE);
            notice.setVisibility(View.GONE);
        } else if (offScreen) finishAndRemoveTask();   // the small window was closed: the video is done with
    }

    @Override protected void onResume() {
        super.onResume();
        AppAudioEngine.setPlaybackActive("player", true);
    }

    @Override protected void onPause() {
        super.onPause();
        if (!inPip) AppAudioEngine.setPlaybackActive("player", false);
    }

    @Override protected void onStart() {
        super.onStart();
        offScreen = false;
        AppAudioEngine.setPlaybackActive("player", true);
        if (hasPlayer()) {
            if (usingVlc && vlcPausedByStop && vlcPlayer != null) {
                vlcPausedByStop = false;
                playNow();
            }
            App.main.removeCallbacks(tick);
            App.main.post(tick);
        }
        if (debugOn && hasPlayer()) debugTick.run();
    }

    @Override protected void onStop() {
        super.onStop();
        offScreen = true;
        if (!inPip) AppAudioEngine.setPlaybackActive("player", false);
        App.main.removeCallbacks(tick);
        if (!hasPlayer()) return;
        vlcPausedByStop = usingVlc && isPlayingNow();
        pauseNow();
        savePosition();
    }

    /**
     * Remembers where this video is, for Continue watching and the next time it opens: on leaving and every 10 s while it plays.
     * Not a spot under 10 s of a video that was resumed (leaving right after opening must not wipe the saved place).
     */
    void savePosition() {
        if (!hasPlayer()) return;
        long dur = durMs(), pos = posMs();
        if (pos < 10000 && startedAt > 10000) return;
        if (dur != C.TIME_UNSET && !isLiveNow() && pos < dur - 30000) resume.put(base, pos); else resume.remove(base);
        if (dur != C.TIME_UNSET && dur > 0 && !isLiveNow() && !isIptvIntent()) {
            Intent in = getIntent();
            if (in.hasExtra("localKey")) {
                NexusMediaOrganizer.saveLocalProgress(in.getStringExtra("localKey"), pos, dur);
            }
            if (in.getStringExtra("siteUrl") != null && in.getStringExtra("pageUrl") != null)
                History.record(in.getStringExtra("site"), in.getStringExtra("siteUrl"), in.getStringExtra("pageUrl"), in.getStringExtra("pageTitle"), in.getStringExtra("image"));
            History.savePosition(in.getStringExtra("site"), in.getStringExtra("pageTitle"), in.getStringExtra("pageUrl"), pos, dur);
        }
    }

    // ---- Simkl ----

    boolean scrobbled, stopped;   // a start went out for this video; the stop went out
    final String session = java.util.UUID.randomUUID().toString();   // PunchPlay's playback_session_id for this video

    /** Tells Simkl and PunchPlay where the video is, for a movie or an episode from the catalog (live streams and unknown episodes are left out). */
    void scrobble(String action) {
        if (!hasPlayer() || isLiveNow() || stopped || !scrobbled) return;
        long dur = durMs();
        if (dur == C.TIME_UNSET || dur <= 0) return;
        boolean series = getIntent().getBooleanExtra("series", false);
        int[] episode = series ? pageEpisode() : null;
        if (series && episode == null) return;
        if (action.equals("stop")) stopped = true;
        boolean ended = playbackEnded();
        long cur = posMs();
        Simkl.scrobble(action, getIntent().getStringExtra("imdb"), episode,
            ended ? 100 : cur * 100.0 / dur);
        PunchPlay.scrobble(action, getIntent().getStringExtra("imdb"), title.getText().toString(), episode,
            ended ? dur : cur, dur, session);
        Trackers.scrobbleVideoAll(action, getIntent().getStringExtra("imdb"), title.getText().toString(), episode,
            ended ? dur : cur, dur, getIntent().getBooleanExtra("anime", false), session);
    }

    // ---- Cast (phone): send this video to an AnantPlay TV on the same Wi-Fi, then be its remote ----

    void pickTv() {
        Cast.showCastDialog(this, title.getText().toString(), activeUrl, this::castTo);
    }

    String readActiveSubUtf8() {
        if (activeRawSub == null || activeRawSub.file == null || !activeRawSub.file.exists()) return null;
        try (java.io.FileInputStream fis = new java.io.FileInputStream(activeRawSub.file);
             java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) {
            return null;
        }
    }

    /** t = {label, "cast" or "app", name, host:port}: Google Cast through the phone, or AnantPlay on the TV. */
    void castTo(String[] t) {
        String name = t[2];
        say(App.t(R.string.cast_sending, name));
        final org.json.JSONObject m;
        try {
            String subLang = activeSubMeta != null ? activeSubMeta.lang : Subs.preferred();
            m = Cast.describe(getIntent(), posMs(), readActiveSubUtf8(), subLang)
                .put("live", isLiveNow()).put("title", title.getText().toString());
        } catch (Exception e) { say(App.t(R.string.cast_failed)); return; }
        Cast.Tv tv = t[1].equals("cast") ? new Chromecast(t[3]) : t[1].equals("dlna") ? new Dlna(t[3]) : new Cast.App2Tv(t[3]);
        App.io.execute(() -> {
            String why;
            try { why = tv.start(m); } catch (Exception e) { android.util.Log.w(TAG, "cast", e); why = App.t(R.string.cast_unreachable, name); tv.close(); }
            String err = why;
            App.main.post(() -> {
                if (isFinishing()) { if (err == null) tv.close(); return; }
                if (err != null) { Toast.makeText(this, err, Toast.LENGTH_LONG).show(); return; }
                if (Cast.session != null) Cast.session.close();
                Cast.session = tv;
                pauseNow();
                casting = name;
                refreshChips();
                openRemote();
            });
        });
    }

    void openRemote() {
        if (Cast.session == null) { casting = null; refreshChips(); return; }
        startActivityForResult(new android.content.Intent(this, Cast.Remote.class).putExtra("name", casting)
            .putExtra("title", title.getText().toString()), REQ_CAST);
    }

    @Override protected void onActivityResult(int req, int res, android.content.Intent data) {
        super.onActivityResult(req, res, data);
        if (req == LocalWatchPartyUi.REQ_PICK_PARTY_IMAGE) {
            if (localPartyUi != null) localPartyUi.onActivityResult(req, res, data);
            return;
        }
        if (req != REQ_CAST || !hasPlayer()) return;
        if (data != null && data.hasExtra("at")) {
            casting = null;
            long at = data.getLongExtra("at", 0);
            if (at > 0) seekToMs(at);
            playNow();
            say(App.t(R.string.cast_back));
        } else say(App.t(R.string.cast_playing_remote, casting));
        refreshChips();
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (localPartyUi != null) localPartyUi.onRequestPermissionsResult(req, grants);
    }

    @Override protected void onDestroy() {
        AppAudioEngine.setPlaybackActive("player", false);
        try { if (receiverRegistered) unregisterReceiver(pipToggle); } catch (IllegalArgumentException ignored) { }
        receiverRegistered = false;
        if (!isChangingConfigurations()) {
            String tid = getIntent().getStringExtra("torrentItemId");
            if (tid != null && !tid.isEmpty()) {
                Downloads.Item activeDl = Downloads.findById(tid);
                if (activeDl != null && activeDl.active()) {
                    Toast.makeText(getApplicationContext(), App.t(R.string.torrent_keep_bg_toast), Toast.LENGTH_LONG).show();
                }
            }
        }
        if (current == this) current = null;
        if (tasteStartRecorded && !tasteCompleteRecorded && !isChangingConfigurations()) {
            long dur = durMs();
            long pos = posMs();
            if (dur > 0 && pos > 5000L && pos < (long) (dur * 0.30)) {
                recordTasteEvent(LocalTasteEngine.EVENT_SKIP);
            }
        }
        scrobble("stop");
        if (isIptvIntent()) Iptv.saveHealth();
        App.main.removeCallbacks(tick);
        App.main.removeCallbacks(debugTick);
        App.main.removeCallbacks(hideNotice);
        App.main.removeCallbacks(syncCheck);
        releaseExoOnly();
        releaseVlcOnly();
        if (localPartyUi != null) { localPartyUi.destroy(); localPartyUi = null; }
        vlcExec.shutdownNow();
        if (previousProxy != null) ProxySelector.setDefault(previousProxy);
        super.onDestroy();
    }

    private String tasteItemId() {
        Intent in = getIntent();
        if (in == null) return "";
        String imdb = in.getStringExtra("imdb");
        if (imdb != null && !imdb.trim().isEmpty() && !"null".equals(imdb)) return imdb.trim();
        String id = in.getStringExtra("id");
        if (id != null && !id.trim().isEmpty() && !"null".equals(id)) return id.trim();
        String rawTitle = in.hasExtra("pageTitle") ? in.getStringExtra("pageTitle") : in.getStringExtra("title");
        return rawTitle == null ? "" : History.same(History.cleanTitle(rawTitle, String.valueOf(in.getStringExtra("site"))));
    }

    private void recordTasteEvent(String eventType) {
        String itemId = tasteItemId();
        if (itemId.isEmpty()) return;
        Intent in = getIntent();
        String rawTitle = in.hasExtra("pageTitle") ? in.getStringExtra("pageTitle") : in.getStringExtra("title");
        String displayTitle = rawTitle == null ? "" : History.cleanTitle(rawTitle, String.valueOf(in.getStringExtra("site")));
        String genres = in.getStringExtra("genres");
        if (genres == null) genres = "";
        boolean isSeries = in.getBooleanExtra("series", false);
        boolean isAnime = in.getBooleanExtra("anime", false) || itemId.startsWith("kitsu:");
        String tags = (isAnime ? "animación," : "") + (isSeries ? "serie" : "película");
        String mediaType = isSeries ? "series" : "movie";
        LocalTasteEngine.recordInteractionAsync(this, itemId, eventType, displayTitle, genres, tags, mediaType);
    }
}
