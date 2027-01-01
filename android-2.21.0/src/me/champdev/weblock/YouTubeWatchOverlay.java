package me.champdev.weblock;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.MergingMediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * In-app YouTube Watch screen + persistent floating bottom-right Mini-Player,
 * matching the dark YouTube mobile layout with zero emojis (vector SVG icons only).
 */
final class YouTubeWatchOverlay {

    interface Host {
        void onDownload(YouTubeEngine.VideoItem v);
        void onOpenChannel(String channelId);
        void onRequireLogin(String reason, Runnable onAuthed);
        void onLoadImage(ImageView iv, String url, int maxPx);
        void onMinimizeStateChanged(boolean minimized);
    }

    static final int YT_BG = 0xFF0F0F0F;
    static final int YT_SURFACE = 0xFF212121;
    static final int YT_CHIP = 0xFF272727;
    static final int YT_CHIP_HI = 0xFF3F3F3F;
    static final int YT_TEXT = 0xFFFFFFFF;
    static final int YT_MUTED = 0xFFAAAAAA;
    static final int YT_RED = 0xFFFF0033;

    private final YouTubeActivity act;
    private final Host host;
    private final FrameLayout rootParent;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private FrameLayout fullWrap;
    private FrameLayout videoFrame;
    private TextureView videoView;
    private ImageView thumbFallback;
    private ProgressBar videoSpinner;
    private FrameLayout ctrlOverlay;
    private ImageView playPauseBtn;
    private SeekBar seekBar;
    private TextView timeTv;
    private TextView liveBadge;
    private ScrollView bodyScroll;
    private LinearLayout bodyCol;
    private FrameLayout commentsPanel;

    // Floating mini-player docked at bottom-right above bottom nav
    private FrameLayout miniCard;
    private ImageView miniThumb;
    private ImageView miniPlayBtn;

    private ExoPlayer player;
    private YouTubeEngine.VideoItem currentVideo;
    private YouTubeEngine.VideoDetail currentDetail;
    private YouTubeEngine.PlaybackBundle currentBundle;
    private boolean expanded;
    private boolean active;
    private boolean controlsShown = true;
    private boolean userSeeking;
    private int watchGen;

    private final Runnable hideCtrl = () -> setControlsVisible(false);
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (player != null && active) {
                boolean playing = player.getPlayWhenReady();
                int icon = playing ? R.drawable.ic_p_pause : R.drawable.ic_p_play;
                if (playPauseBtn != null) playPauseBtn.setImageResource(icon);
                if (miniPlayBtn != null) miniPlayBtn.setImageResource(icon);
                if (!userSeeking) {
                    long dur = player.getDuration();
                    long pos = Math.max(0L, player.getCurrentPosition());
                    boolean isLive = currentVideo != null && currentVideo.isLive;
                    if (isLive) {
                        if (liveBadge != null) liveBadge.setVisibility(View.VISIBLE);
                        if (timeTv != null) timeTv.setText("EN VIVO");
                    } else if (dur > 0 && dur != C.TIME_UNSET) {
                        if (liveBadge != null) liveBadge.setVisibility(View.GONE);
                        if (seekBar != null) seekBar.setProgress((int) Math.min(1000L, (pos * 1000L) / dur));
                        if (timeTv != null) timeTv.setText(fmt(pos) + " / " + fmt(dur));
                    } else {
                        if (liveBadge != null) liveBadge.setVisibility(View.GONE);
                        if (timeTv != null) timeTv.setText(fmt(pos));
                    }
                }
            }
            ui.postDelayed(this, 500L);
        }
    };

    YouTubeWatchOverlay(YouTubeActivity act, FrameLayout rootParent, Host host) {
        this.act = act;
        this.rootParent = rootParent;
        this.host = host;
        buildFullWatchView();
        buildMiniPlayerView();
    }

    boolean isExpanded() { return active && expanded; }
    boolean isActive() { return active; }
    boolean isCommentsOpen() { return commentsPanel != null && commentsPanel.getVisibility() == View.VISIBLE; }

    boolean closeCommentsIfOpen() {
        if (!isCommentsOpen()) return false;
        hideCommentsPanel();
        return true;
    }

    private void hideCommentsPanel() {
        if (commentsPanel != null) {
            commentsPanel.setVisibility(View.GONE);
            commentsPanel.removeAllViews();
        }
        if (bodyScroll != null) bodyScroll.setVisibility(View.VISIBLE);
        try {
            android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
            if (imm != null && act.getCurrentFocus() != null) {
                imm.hideSoftInputFromWindow(act.getCurrentFocus().getWindowToken(), 0);
            }
        } catch (Throwable ignored) { }
    }

    private void buildFullWatchView() {
        fullWrap = new FrameLayout(act);
        fullWrap.setBackgroundColor(YT_BG);
        fullWrap.setClickable(true);
        fullWrap.setVisibility(View.GONE);

        LinearLayout col = new LinearLayout(act);
        col.setOrientation(LinearLayout.VERTICAL);

        // 16:9 pinned inline player container
        videoFrame = new FrameLayout(act);
        videoFrame.setBackgroundColor(Color.BLACK);
        int vw = act.getResources().getDisplayMetrics().widthPixels;
        int vh = Math.round(vw * 9f / 16f);

        videoView = new TextureView(act);
        videoFrame.addView(videoView, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        thumbFallback = new ImageView(act);
        thumbFallback.setScaleType(ImageView.ScaleType.CENTER_CROP);
        thumbFallback.setBackgroundColor(0xFF0A0A0A);
        videoFrame.addView(thumbFallback, new FrameLayout.LayoutParams(-1, -1));

        videoSpinner = new ProgressBar(act);
        videoSpinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        videoFrame.addView(videoSpinner, new FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER));

        // Player overlay controls (pure SVG icons)
        ctrlOverlay = new FrameLayout(act);
        ctrlOverlay.setBackgroundColor(0x66000000);

        LinearLayout topRow = new LinearLayout(act);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        topRow.setPadding(dp(4), dp(4), dp(4), dp(4));

        ImageView minBtn = svgIconBtn(R.drawable.ic_yt_minimize, "Minimizar", v -> minimize());
        topRow.addView(minBtn);
        topRow.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));

        ImageView fullBtn = svgIconBtn(R.drawable.ic_p_fullscreen, "Pantalla completa y controles avanzados", v -> openInProPlayer());
        topRow.addView(fullBtn);
        ctrlOverlay.addView(topRow, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        LinearLayout centerRow = new LinearLayout(act);
        centerRow.setGravity(Gravity.CENTER);
        centerRow.addView(svgIconBtn(R.drawable.ic_p_replay, "-10 s", v -> seekDelta(-10_000L)));
        playPauseBtn = svgIconBtn(R.drawable.ic_p_pause, "Reproducir / Pausar", v -> togglePlayPause());
        FrameLayout.LayoutParams pplp = new FrameLayout.LayoutParams(dp(56), dp(56));
        playPauseBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(56)));
        playPauseBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        playPauseBtn.setBackground(circleBg(0x66000000));
        centerRow.addView(playPauseBtn);
        centerRow.addView(svgIconBtn(R.drawable.ic_p_forward, "+10 s", v -> seekDelta(10_000L)));
        ctrlOverlay.addView(centerRow, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        LinearLayout botRow = new LinearLayout(act);
        botRow.setOrientation(LinearLayout.VERTICAL);
        botRow.setPadding(dp(10), 0, dp(10), dp(4));

        LinearLayout timeRow = new LinearLayout(act);
        timeRow.setGravity(Gravity.CENTER_VERTICAL);
        liveBadge = new TextView(act);
        liveBadge.setText("EN VIVO");
        liveBadge.setTextColor(Color.WHITE);
        liveBadge.setTextSize(10f);
        liveBadge.setTypeface(Typeface.DEFAULT_BOLD);
        liveBadge.setPadding(dp(6), dp(2), dp(6), dp(2));
        liveBadge.setBackground(roundBg(YT_RED, dp(4)));
        liveBadge.setVisibility(View.GONE);
        LinearLayout.LayoutParams lblp = new LinearLayout.LayoutParams(-2, -2);
        lblp.rightMargin = dp(8);
        timeRow.addView(liveBadge, lblp);

        timeTv = new TextView(act);
        timeTv.setText("0:00 / 0:00");
        timeTv.setTextColor(Color.WHITE);
        timeTv.setTextSize(11.5f);
        timeRow.addView(timeTv, new LinearLayout.LayoutParams(0, -2, 1f));
        botRow.addView(timeRow);

        seekBar = new SeekBar(act);
        seekBar.setMax(1000);
        seekBar.setProgressTintList(android.content.res.ColorStateList.valueOf(YT_RED));
        seekBar.setThumbTintList(android.content.res.ColorStateList.valueOf(YT_RED));
        seekBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(0x66FFFFFF));
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int p, boolean u) { }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; ui.removeCallbacks(hideCtrl); }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (player != null) {
                    long d = player.getDuration();
                    if (d > 0 && d != C.TIME_UNSET) player.seekTo((d * sb.getProgress()) / 1000L);
                }
                scheduleHideControls();
            }
        });
        botRow.addView(seekBar, new LinearLayout.LayoutParams(-1, -2));
        ctrlOverlay.addView(botRow, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        videoFrame.addView(ctrlOverlay, new FrameLayout.LayoutParams(-1, -1));
        videoFrame.setOnClickListener(v -> setControlsVisible(!controlsShown));
        col.addView(videoFrame, new LinearLayout.LayoutParams(-1, vh));

        // Scrollable detail + actions + comments preview + related feed
        bodyScroll = new ScrollView(act);
        bodyScroll.setFillViewport(true);
        bodyScroll.setBackgroundColor(YT_BG);
        bodyCol = new LinearLayout(act);
        bodyCol.setOrientation(LinearLayout.VERTICAL);
        bodyCol.setPadding(0, dp(10), 0, dp(24));
        bodyScroll.addView(bodyCol);
        col.addView(bodyScroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Docked comments panel sits directly BELOW the pinned 16:9 video so viewing/writing comments never covers it
        commentsPanel = new FrameLayout(act);
        commentsPanel.setBackgroundColor(YT_BG);
        commentsPanel.setClickable(true);
        commentsPanel.setVisibility(View.GONE);
        col.addView(commentsPanel, new LinearLayout.LayoutParams(-1, 0, 1f));

        fullWrap.addView(col, new FrameLayout.LayoutParams(-1, -1));
        rootParent.addView(fullWrap, new FrameLayout.LayoutParams(-1, -1));
    }

    private void buildMiniPlayerView() {
        miniCard = new FrameLayout(act);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(10));
        bg.setColor(0xFF181818);
        bg.setStroke(dp(1), 0x44FFFFFF);
        miniCard.setBackground(bg);
        miniCard.setClipToOutline(true);
        miniCard.setElevation(dp(10));
        miniCard.setVisibility(View.GONE);

        miniThumb = new ImageView(act);
        miniThumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        miniCard.addView(miniThumb, new FrameLayout.LayoutParams(-1, -1));

        // Subtle scrim
        View scrim = new View(act);
        scrim.setBackgroundColor(0x55000000);
        miniCard.addView(scrim, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout miniCtrls = new LinearLayout(act);
        miniCtrls.setGravity(Gravity.CENTER_VERTICAL);
        miniCtrls.setPadding(dp(4), dp(4), dp(4), dp(4));

        miniPlayBtn = new ImageView(act);
        miniPlayBtn.setImageResource(R.drawable.ic_p_pause);
        miniPlayBtn.setColorFilter(Color.WHITE);
        miniPlayBtn.setPadding(dp(8), dp(8), dp(8), dp(8));
        miniPlayBtn.setContentDescription("Reproducir o pausar");
        miniPlayBtn.setMinimumWidth(dp(48));
        miniPlayBtn.setMinimumHeight(dp(48));
        miniPlayBtn.setOnClickListener(v -> togglePlayPause());
        miniCtrls.addView(miniPlayBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        miniCtrls.addView(new View(act), new LinearLayout.LayoutParams(0, 1, 1f));

        ImageView closeBtn = new ImageView(act);
        closeBtn.setImageResource(R.drawable.ic_p_close);
        closeBtn.setColorFilter(Color.WHITE);
        closeBtn.setPadding(dp(10), dp(10), dp(10), dp(10));
        closeBtn.setContentDescription("Cerrar reproductor");
        closeBtn.setMinimumWidth(dp(48));
        closeBtn.setMinimumHeight(dp(48));
        closeBtn.setOnClickListener(v -> closeAndRelease());
        miniCtrls.addView(closeBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        miniCard.addView(miniCtrls, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        miniCard.setOnClickListener(v -> expand());

        FrameLayout.LayoutParams mlp = new FrameLayout.LayoutParams(dp(172), dp(97), Gravity.BOTTOM | Gravity.END);
        mlp.setMargins(0, 0, dp(10), dp(68)); // sits cleanly above the bottom navigation bar
        rootParent.addView(miniCard, mlp);
    }

    void openVideo(YouTubeEngine.VideoItem v) {
        if (v == null || v.videoId.isEmpty()) return;
        currentVideo = v;
        currentDetail = null;
        currentBundle = null;
        active = true;
        expanded = true;
        final int runId = ++watchGen;

        YouTubeEngine.recordLocalHistory(v);
        miniCard.setVisibility(View.GONE);
        fullWrap.setVisibility(View.VISIBLE);
        fullWrap.bringToFront();
        thumbFallback.setVisibility(View.VISIBLE);
        videoSpinner.setVisibility(View.VISIBLE);
        host.onLoadImage(thumbFallback, v.bestThumb(), 640);
        host.onLoadImage(miniThumb, v.bestThumb(), 320);
        setControlsVisible(true);
        bodyScroll.scrollTo(0, 0);
        renderWatchSkeleton(v);
        host.onMinimizeStateChanged(false);

        stopExoOnly();
        ui.removeCallbacks(tick);
        ui.post(tick);

        // Fetch metadata/comments + real dislike count + resolve stream in parallel
        App.io.execute(() -> {
            YouTubeEngine.VideoDetail detail = YouTubeEngine.fetchVideoDetail(v.videoId);
            YouTubeEngine.FeedResult rel = YouTubeEngine.fetchFeed("for_you", "all", YouTubeEngine.defaultRegionCode(), "");
            YouTubeEngine.RydVotes votes = YouTubeEngine.fetchDislikesRyd(v.videoId);
            if (detail != null && votes != null) {
                detail.dislikesCount = votes.dislikes;
                detail.dislikesText = YouTubeEngine.formatCompactCount(votes.dislikes);
                detail.dislikesExactText = YouTubeEngine.formatExactCount(votes.dislikes);
                if (votes.likes >= 0L) {
                    detail.likesCount = votes.likes;
                    if (detail.likesText.isEmpty()) detail.likesText = YouTubeEngine.formatCompactCount(votes.likes);
                }
            }
            act.runOnUiThread(() -> {
                if (runId != watchGen || act.isFinishing() || act.isDestroyed()) return;
                currentDetail = detail;
                renderWatchBody(v, detail, rel.videos);
            });
        });

        App.io.execute(() -> {
            YouTubeEngine.PlaybackBundle bundle = YouTubeEngine.resolvePlayback(v.videoId);
            act.runOnUiThread(() -> {
                if (runId != watchGen || act.isFinishing() || act.isDestroyed()) return;
                if (!bundle.bestPlayUrl.isEmpty() && bundle.hasVerifiedPlayable()) {
                    currentBundle = bundle;
                    startInlineExo(v, bundle);
                } else {
                    YouTubeWebResolver.resolve(act, bundle, null, resolved -> {
                        if (runId != watchGen || act.isFinishing() || act.isDestroyed()) return;
                        currentBundle = resolved;
                        if (resolved != null && !resolved.bestPlayUrl.isEmpty()) {
                            startInlineExo(v, resolved);
                        } else {
                            videoSpinner.setVisibility(View.GONE);
                            Toast.makeText(act, "No se pudo reproducir directo; abriendo vista alternativa…", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            });
        });
    }

    private void startInlineExo(YouTubeEngine.VideoItem v, YouTubeEngine.PlaybackBundle bundle) {
        stopExoOnly();
        try {
            Map<String, String> headers = new HashMap<>();
            String hdrJson = YouTubeEngine.headersJsonForStreamUrl(bundle.bestPlayUrl, "");
            if (hdrJson != null && hdrJson.startsWith("{")) {
                try {
                    org.json.JSONObject jo = new org.json.JSONObject(hdrJson);
                    java.util.Iterator<String> keys = jo.keys();
                    while (keys.hasNext()) {
                        String k = keys.next();
                        headers.put(k, jo.optString(k, ""));
                    }
                } catch (Throwable ignored) { }
            }
            DefaultHttpDataSource.Factory httpFactory = new DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(12_000)
                .setReadTimeoutMs(15_000);
            if (!headers.isEmpty()) httpFactory.setDefaultRequestProperties(headers);

            player = new ExoPlayer.Builder(act)
                .setMediaSourceFactory(new DefaultMediaSourceFactory(httpFactory))
                .build();
            player.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), true);
            player.setVideoTextureView(videoView);

            MediaSource mediaSource;
            if (bundle.bestPlayAudioUrl != null && !bundle.bestPlayAudioUrl.isEmpty()
                && !bundle.bestPlayUrl.contains(".m3u8")) {
                MediaSource vSrc = new ProgressiveMediaSource.Factory(httpFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(bundle.bestPlayUrl)));
                MediaSource aSrc = new ProgressiveMediaSource.Factory(httpFactory)
                    .createMediaSource(MediaItem.fromUri(Uri.parse(bundle.bestPlayAudioUrl)));
                mediaSource = new MergingMediaSource(vSrc, aSrc);
                player.setMediaSource(mediaSource);
            } else {
                player.setMediaItem(MediaItem.fromUri(Uri.parse(bundle.bestPlayUrl)));
            }

            player.addListener(new Player.Listener() {
                @Override public void onRenderedFirstFrame() {
                    thumbFallback.setVisibility(View.GONE);
                    videoSpinner.setVisibility(View.GONE);
                }
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_BUFFERING) videoSpinner.setVisibility(View.VISIBLE);
                    else if (state == Player.STATE_READY) videoSpinner.setVisibility(View.GONE);
                }
                @Override public void onPlayerError(PlaybackException error) {
                    videoSpinner.setVisibility(View.GONE);
                    Toast.makeText(act, "Error inline · abriendo reproductor avanzado", Toast.LENGTH_SHORT).show();
                    openInProPlayer();
                }
            });
            player.prepare();
            player.setPlayWhenReady(true);
            scheduleHideControls();
        } catch (Throwable t) {
            videoSpinner.setVisibility(View.GONE);
            openInProPlayer();
        }
    }

    private void renderWatchSkeleton(YouTubeEngine.VideoItem v) {
        bodyCol.removeAllViews();
        LinearLayout pad = new LinearLayout(act);
        pad.setOrientation(LinearLayout.VERTICAL);
        pad.setPadding(dp(12), dp(4), dp(12), dp(12));

        TextView t = new TextView(act);
        t.setText(v.title);
        t.setTextColor(YT_TEXT);
        t.setTextSize(17.5f);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setMaxLines(2);
        t.setEllipsize(TextUtils.TruncateAt.END);
        pad.addView(t);

        pad.addView(skelBar(dp(160), dp(12), dp(8)));
        LinearLayout chSkel = new LinearLayout(act);
        chSkel.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams chlp = new LinearLayout.LayoutParams(-1, -2);
        chlp.topMargin = dp(12);
        View av = skelBar(dp(36), dp(36), 0);
        av.setBackground(roundBg(YT_CHIP, dp(18)));
        chSkel.addView(av);
        View nm = skelBar(dp(130), dp(14), 0);
        LinearLayout.LayoutParams nmlp = (LinearLayout.LayoutParams) nm.getLayoutParams();
        nmlp.leftMargin = dp(10);
        chSkel.addView(nm);
        pad.addView(chSkel, chlp);

        LinearLayout pillRow = new LinearLayout(act);
        pillRow.setPadding(0, dp(14), 0, dp(12));
        for (int i = 0; i < 4; i++) {
            View p = skelBar(dp(80), dp(34), 0);
            p.setBackground(roundBg(YT_CHIP, dp(17)));
            LinearLayout.LayoutParams plp = (LinearLayout.LayoutParams) p.getLayoutParams();
            plp.rightMargin = dp(8);
            pillRow.addView(p);
        }
        pad.addView(pillRow);

        View cBox = skelBar(ViewGroup.LayoutParams.MATCH_PARENT, dp(68), 0);
        cBox.setBackground(roundBg(YT_SURFACE, dp(12)));
        pad.addView(cBox);

        bodyCol.addView(pad);
    }

    private void renderWatchBody(YouTubeEngine.VideoItem v, YouTubeEngine.VideoDetail d, List<YouTubeEngine.VideoItem> related) {
        bodyCol.removeAllViews();

        LinearLayout info = new LinearLayout(act);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(12), dp(2), dp(12), 0);

        String titleStr = (d != null && !d.title.isEmpty()) ? d.title : v.title;
        String viewsStr = (d != null && !d.viewsText.isEmpty()) ? d.viewsText : v.viewsText;
        String pubStr = (d != null && !d.publishedText.isEmpty()) ? d.publishedText : v.publishedText;

        // 1) Title + stats (...más opens Description sheet)
        LinearLayout titleWrap = new LinearLayout(act);
        titleWrap.setOrientation(LinearLayout.VERTICAL);
        TextView titleTv = new TextView(act);
        titleTv.setText(titleStr);
        titleTv.setTextColor(YT_TEXT);
        titleTv.setTextSize(17.5f);
        titleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titleTv.setMaxLines(2);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titleWrap.addView(titleTv);

        String statsLine = (viewsStr.isEmpty() ? "" : viewsStr)
            + (pubStr.isEmpty() ? "" : "  " + pubStr)
            + "  ...más";
        TextView statsTv = new TextView(act);
        statsTv.setText(statsLine.trim());
        statsTv.setTextColor(YT_MUTED);
        statsTv.setTextSize(12.5f);
        statsTv.setPadding(0, dp(4), 0, dp(10));
        titleWrap.addView(statsTv);
        titleWrap.setOnClickListener(x -> showDescriptionSheet(v, d));
        info.addView(titleWrap);

        // 2) Channel Row + White Subscribe Pill
        LinearLayout chRow = new LinearLayout(act);
        chRow.setGravity(Gravity.CENTER_VERTICAL);
        chRow.setPadding(0, dp(2), 0, dp(12));

        ImageView chAv = new ImageView(act);
        chAv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        chAv.setBackground(roundBg(YT_CHIP, dp(18)));
        chAv.setClipToOutline(true);
        String avUrl = (d != null && !d.channelAvatar.isEmpty()) ? d.channelAvatar : v.channelAvatar;
        host.onLoadImage(chAv, avUrl, 120);
        LinearLayout.LayoutParams calp = new LinearLayout.LayoutParams(dp(36), dp(36));
        calp.rightMargin = dp(10);
        chRow.addView(chAv, calp);

        LinearLayout chMeta = new LinearLayout(act);
        chMeta.setOrientation(LinearLayout.VERTICAL);
        String chName = (d != null && !d.channelName.isEmpty()) ? d.channelName : v.channelName;
        TextView chNameTv = new TextView(act);
        chNameTv.setText(chName.isEmpty() ? "Canal" : chName);
        chNameTv.setTextColor(YT_TEXT);
        chNameTv.setTextSize(14f);
        chNameTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        chNameTv.setMaxLines(1);
        chNameTv.setEllipsize(TextUtils.TruncateAt.END);
        chMeta.addView(chNameTv);

        if (d != null && !d.subscribersText.isEmpty()) {
            TextView subCount = new TextView(act);
            subCount.setText(d.subscribersText);
            subCount.setTextColor(YT_MUTED);
            subCount.setTextSize(11.5f);
            chMeta.addView(subCount);
        }
        String targetChId = (d != null && !d.channelId.isEmpty()) ? d.channelId : v.channelId;
        chMeta.setOnClickListener(x -> {
            if (!targetChId.isEmpty()) {
                minimize();
                host.onOpenChannel(targetChId);
            }
        });
        chRow.addView(chMeta, new LinearLayout.LayoutParams(0, -2, 1f));

        final boolean[] subState = {d != null && d.channelSubscribed};
        TextView subBtn = new TextView(act);
        subBtn.setGravity(Gravity.CENTER);
        subBtn.setTextSize(13f);
        subBtn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        subBtn.setPadding(dp(16), dp(8), dp(16), dp(8));
        subBtn.setMinimumHeight(dp(40));
        Runnable styleSub = () -> {
            subBtn.setText(subState[0] ? "Suscrito" : "Suscribirse");
            subBtn.setTextColor(subState[0] ? YT_TEXT : 0xFF0F0F0F);
            subBtn.setBackground(roundBg(subState[0] ? YT_CHIP : YT_TEXT, dp(20)));
        };
        styleSub.run();
        subBtn.setOnClickListener(x -> host.onRequireLogin("suscribirte a este canal", () -> {
            boolean next = !subState[0];
            subState[0] = next;
            styleSub.run();
            YouTubeEngine.ChannelItem ci = new YouTubeEngine.ChannelItem();
            ci.channelId = targetChId;
            ci.name = chName;
            ci.avatarUrl = avUrl;
            App.io.execute(() -> {
                boolean ok = YouTubeEngine.toggleSubscribeChannel(ci, next);
                act.runOnUiThread(() -> Toast.makeText(act,
                    ok ? (next ? "Suscrito" : "Suscripción cancelada") : "Estado actualizado",
                    Toast.LENGTH_SHORT).show());
            });
        }));
        chRow.addView(subBtn);
        info.addView(chRow);

        // 3) Horizontal Action Pills Row (pure SVG icons, NO emojis)
        HorizontalScrollView actScroll = new HorizontalScrollView(act);
        actScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout actRow = new LinearLayout(act);
        actRow.setGravity(Gravity.CENTER_VERTICAL);
        actRow.setPadding(0, 0, 0, dp(12));

        // Combined Like | Dislike pill (exact YouTube style)
        final String[] likeSt = {(d != null && !d.likeStatus.isEmpty()) ? d.likeStatus : "INDIFFERENT"};
        final String likeLbl = (d != null && !d.likesText.isEmpty()) ? d.likesText : "Me gusta";

        LinearLayout ldPill = new LinearLayout(act);
        ldPill.setOrientation(LinearLayout.HORIZONTAL);
        ldPill.setGravity(Gravity.CENTER_VERTICAL);
        ldPill.setBackground(roundBg(YT_CHIP, dp(20)));
        LinearLayout.LayoutParams ldlp = new LinearLayout.LayoutParams(-2, dp(40));
        ldlp.rightMargin = dp(8);
        ldPill.setLayoutParams(ldlp);

        LinearLayout likeHalf = new LinearLayout(act);
        likeHalf.setGravity(Gravity.CENTER_VERTICAL);
        likeHalf.setPadding(dp(12), 0, dp(10), 0);
        ImageView likeIv = new ImageView(act);
        likeIv.setContentDescription("Me gusta");
        likeHalf.addView(likeIv, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView likeTv = new TextView(act);
        likeTv.setTextSize(12.5f);
        likeTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        likeTv.setPadding(dp(6), 0, 0, 0);
        likeHalf.addView(likeTv);

        View vDiv = new View(act);
        vDiv.setBackgroundColor(0x33FFFFFF);

        LinearLayout disHalf = new LinearLayout(act);
        disHalf.setGravity(Gravity.CENTER_VERTICAL);
        disHalf.setPadding(dp(10), 0, dp(12), 0);
        ImageView disIv = new ImageView(act);
        disIv.setContentDescription("No me gusta");
        disHalf.addView(disIv, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView disTv = new TextView(act);
        disTv.setTextSize(12.5f);
        disTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        disTv.setPadding(dp(5), 0, 0, 0);
        disHalf.addView(disTv);

        final String dislikeLbl = (d != null && !d.dislikesText.isEmpty()) ? d.dislikesText : "—";

        Runnable refreshLd = () -> {
            boolean l = "LIKE".equals(likeSt[0]);
            boolean di = "DISLIKE".equals(likeSt[0]);
            likeIv.setImageResource(l ? R.drawable.ic_thumb_up_filled : R.drawable.ic_thumb_up_outline);
            likeIv.setColorFilter(YT_TEXT);
            likeTv.setText(likeLbl);
            likeTv.setTextColor(YT_TEXT);
            disIv.setImageResource(di ? R.drawable.ic_thumb_down_filled : R.drawable.ic_thumb_down_outline);
            disIv.setColorFilter(di ? 0xFFF87171 : YT_TEXT);
            disTv.setText(dislikeLbl);
            disTv.setTextColor(di ? 0xFFF87171 : YT_TEXT);
            disTv.setVisibility(View.VISIBLE);
        };
        refreshLd.run();
        likeHalf.setOnClickListener(x -> host.onRequireLogin("dar Me gusta", () -> {
            String next = "LIKE".equals(likeSt[0]) ? "INDIFFERENT" : "LIKE";
            likeSt[0] = next;
            refreshLd.run();
            App.io.execute(() -> YouTubeEngine.likeVideo(v.videoId, next));
        }));
        disHalf.setOnClickListener(x -> {
            likeSt[0] = "DISLIKE".equals(likeSt[0]) ? "INDIFFERENT" : "DISLIKE";
            refreshLd.run();
            if ("DISLIKE".equals(likeSt[0])) showDislikeFeedbackSheet(v);
            App.io.execute(() -> YouTubeEngine.likeVideo(v.videoId, likeSt[0]));
        });
        ldPill.addView(likeHalf, new LinearLayout.LayoutParams(-2, -1));
        ldPill.addView(vDiv, new LinearLayout.LayoutParams(dp(1), dp(18)));
        ldPill.addView(disHalf, new LinearLayout.LayoutParams(-2, -1));
        actRow.addView(ldPill);

        actRow.addView(svgPill(R.drawable.ic_share, "Compartir", x -> showShareSheet(v)));
        actRow.addView(svgPill(R.drawable.ic_download, "Descargar", x -> host.onDownload(v)));

        final boolean[] saved = {YouTubeEngine.isInWatchLater(v.videoId)};
        LinearLayout savePill = svgPill(saved[0] ? R.drawable.ic_yt_bookmark_filled : R.drawable.ic_yt_bookmark,
            saved[0] ? "Guardado" : "Guardar", null);
        savePill.setOnClickListener(x -> {
            saved[0] = YouTubeEngine.toggleWatchLater(v);
            ((ImageView) savePill.getChildAt(0)).setImageResource(saved[0] ? R.drawable.ic_yt_bookmark_filled : R.drawable.ic_yt_bookmark);
            ((TextView) savePill.getChildAt(1)).setText(saved[0] ? "Guardado" : "Guardar");
            Toast.makeText(act, saved[0] ? "Guardado en Ver más tarde" : "Quitado de Ver más tarde", Toast.LENGTH_SHORT).show();
        });
        actRow.addView(savePill);
        actRow.addView(svgPill(R.drawable.ic_yt_flag, "Denunciar", x ->
            Toast.makeText(act, "Reporte enviado a tu historial local", Toast.LENGTH_SHORT).show()));
        actScroll.addView(actRow);
        info.addView(actScroll);

        // 4) Comments Preview Card (tapping opens full YouTube-style Comments sheet)
        LinearLayout cCard = new LinearLayout(act);
        cCard.setOrientation(LinearLayout.VERTICAL);
        cCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        cCard.setBackground(roundBg(YT_SURFACE, dp(12)));
        LinearLayout cHead = new LinearLayout(act);
        cHead.setGravity(Gravity.CENTER_VERTICAL);
        TextView cTitle = new TextView(act);
        cTitle.setText("Comentarios");
        cTitle.setTextColor(YT_TEXT);
        cTitle.setTextSize(13.5f);
        cTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        cHead.addView(cTitle);
        String cCount = (d != null && !d.commentsCountText.isEmpty()) ? ("  " + d.commentsCountText)
            : (d != null && !d.comments.isEmpty() ? ("  " + d.comments.size()) : "");
        TextView cCntTv = new TextView(act);
        cCntTv.setText(cCount);
        cCntTv.setTextColor(YT_MUTED);
        cCntTv.setTextSize(12.5f);
        cHead.addView(cCntTv);
        cCard.addView(cHead);

        LinearLayout cPreview = new LinearLayout(act);
        cPreview.setGravity(Gravity.CENTER_VERTICAL);
        cPreview.setPadding(0, dp(6), 0, 0);
        if (d != null && !d.comments.isEmpty()) {
            YouTubeEngine.CommentItem first = d.comments.get(0);
            ImageView cav = new ImageView(act);
            cav.setScaleType(ImageView.ScaleType.CENTER_CROP);
            cav.setBackground(roundBg(YT_CHIP, dp(12)));
            cav.setClipToOutline(true);
            host.onLoadImage(cav, first.authorAvatar, 72);
            LinearLayout.LayoutParams cavLp = new LinearLayout.LayoutParams(dp(24), dp(24));
            cavLp.rightMargin = dp(8);
            cPreview.addView(cav, cavLp);

            TextView cTxt = new TextView(act);
            cTxt.setText(first.text);
            cTxt.setTextColor(YT_TEXT);
            cTxt.setTextSize(12.5f);
            cTxt.setMaxLines(2);
            cTxt.setEllipsize(TextUtils.TruncateAt.END);
            cPreview.addView(cTxt, new LinearLayout.LayoutParams(0, -2, 1f));
        } else {
            TextView cTxt = new TextView(act);
            cTxt.setText("Toca para ver o escribir un comentario...");
            cTxt.setTextColor(YT_MUTED);
            cTxt.setTextSize(12.5f);
            cPreview.addView(cTxt);
        }
        cCard.addView(cPreview);
        cCard.setOnClickListener(x -> showCommentsSheet(v, d));
        LinearLayout.LayoutParams cclp = new LinearLayout.LayoutParams(-1, -2);
        cclp.bottomMargin = dp(14);
        info.addView(cCard, cclp);

        bodyCol.addView(info);

        // 5) Related Videos Feed (edge-to-edge thumbnails)
        if (related != null && !related.isEmpty()) {
            int added = 0;
            for (YouTubeEngine.VideoItem rv : related) {
                if (rv == null || rv.videoId.equals(v.videoId)) continue;
                bodyCol.addView(act.buildCompactFeedCard(rv, x -> openVideo(rv)));
                added++;
                if (added >= 10) break;
            }
        }
    }

    private void showDescriptionSheet(YouTubeEngine.VideoItem v, YouTubeEngine.VideoDetail d) {
        ScrollView sv = new ScrollView(act);
        sv.setBackgroundColor(YT_BG);
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(14), dp(16), dp(18));
        sv.addView(box);

        TextView head = new TextView(act);
        head.setText("Descripción");
        head.setTextColor(YT_TEXT);
        head.setTextSize(18f);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setPadding(0, 0, 0, dp(10));
        box.addView(head);

        TextView t = new TextView(act);
        t.setText((d != null && !d.title.isEmpty()) ? d.title : v.title);
        t.setTextColor(YT_TEXT);
        t.setTextSize(15f);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        box.addView(t);

        // Metrics row: Likes | Dislikes | Views | Date
        LinearLayout stats = new LinearLayout(act);
        stats.setPadding(0, dp(12), 0, dp(12));
        stats.addView(metricCol((d != null && !d.likesText.isEmpty()) ? d.likesText : "—", "Me gusta"), new LinearLayout.LayoutParams(0, -2, 1f));
        String disExact = (d != null && !d.dislikesExactText.isEmpty()) ? d.dislikesExactText
            : (d != null && !d.dislikesText.isEmpty() ? d.dislikesText : "—");
        stats.addView(metricCol(disExact, "No me gusta"), new LinearLayout.LayoutParams(0, -2, 1f));
        stats.addView(metricCol((d != null && !d.viewsText.isEmpty()) ? d.viewsText : v.viewsText, "Vistas"), new LinearLayout.LayoutParams(0, -2, 1f));
        stats.addView(metricCol((d != null && !d.publishedText.isEmpty()) ? d.publishedText : v.publishedText, "Fecha"), new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(stats);

        TextView desc = new TextView(act);
        desc.setText((d != null && !d.description.isEmpty()) ? d.description : "Sin descripción disponible.");
        desc.setTextColor(0xFFE5E5E5);
        desc.setTextSize(13.5f);
        desc.setLineSpacing(dp(3), 1f);
        desc.setPadding(dp(12), dp(12), dp(12), dp(12));
        desc.setBackground(roundBg(YT_SURFACE, dp(12)));
        box.addView(desc);

        AlertDialog dlg = new AlertDialog.Builder(act)
            .setView(sv)
            .setNegativeButton("Cerrar", null)
            .create();
        dlg.show();
    }

    private LinearLayout metricCol(String val, String lbl) {
        LinearLayout c = new LinearLayout(act);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setGravity(Gravity.CENTER);
        TextView v = new TextView(act);
        v.setText(val == null || val.isEmpty() ? "—" : val);
        v.setTextColor(YT_TEXT);
        v.setTextSize(15f);
        v.setTypeface(Typeface.DEFAULT_BOLD);
        c.addView(v);
        TextView l = new TextView(act);
        l.setText(lbl);
        l.setTextColor(YT_MUTED);
        l.setTextSize(11.5f);
        c.addView(l);
        return c;
    }

    private void showDislikeFeedbackSheet(YouTubeEngine.VideoItem v) {
        String[] reasons = {"Me genera incomodidad", "No estoy de acuerdo con el contenido", "No me interesa este canal"};
        new AlertDialog.Builder(act)
            .setTitle("¿Por qué no te gustó este video?")
            .setItems(reasons, (d, which) -> Toast.makeText(act, "Gracias por tus comentarios", Toast.LENGTH_SHORT).show())
            .setNegativeButton("Cerrar", null)
            .show();
    }

    private void showShareSheet(YouTubeEngine.VideoItem v) {
        String link = "https://youtu.be/" + v.videoId;
        String[] opts = {"Copiar enlace", "Compartir con otra app", "Abrir en navegador"};
        new AlertDialog.Builder(act)
            .setTitle("Compartir")
            .setItems(opts, (d, w) -> {
                if (w == 0) {
                    ClipboardManager cm = (ClipboardManager) act.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("YouTube", link));
                    Toast.makeText(act, "Enlace copiado", Toast.LENGTH_SHORT).show();
                } else if (w == 1) {
                    Intent sh = new Intent(Intent.ACTION_SEND);
                    sh.setType("text/plain");
                    sh.putExtra(Intent.EXTRA_TEXT, v.title + " " + link);
                    act.startActivity(Intent.createChooser(sh, "Compartir video"));
                } else {
                    act.startActivity(WebActivity.open(act, "YouTube", "https://m.youtube.com/watch?v=" + v.videoId,
                        "https://m.youtube.com/watch?v=" + v.videoId));
                }
            })
            .setNegativeButton("Cerrar", null)
            .show();
    }

    private void showCommentsSheet(YouTubeEngine.VideoItem v, YouTubeEngine.VideoDetail d) {
        if (commentsPanel == null) return;
        commentsPanel.removeAllViews();

        LinearLayout root = new LinearLayout(act);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(YT_BG);

        // Top subtle drag handle matching YouTube mobile comments sheet
        View handle = new View(act);
        handle.setBackground(roundBg(0xFF4A4A4A, dp(3)));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(36), dp(4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.topMargin = dp(8);
        hlp.bottomMargin = dp(4);
        root.addView(handle, hlp);

        // Header: Comentarios + count + info + close
        LinearLayout header = new LinearLayout(act);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(16), dp(2), dp(4), dp(2));
        TextView h = new TextView(act);
        String cCount = (d != null && !d.commentsCountText.isEmpty()) ? ("  " + d.commentsCountText) : "";
        h.setText("Comentarios" + cCount);
        h.setTextColor(YT_TEXT);
        h.setTextSize(18f);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        header.addView(h, new LinearLayout.LayoutParams(0, -2, 1f));

        header.addView(svgIconBtn(R.drawable.ic_info, "Información de comentarios", x ->
            new AlertDialog.Builder(act)
                .setTitle("Comentarios")
                .setMessage("Puedes dar Me gusta o No me gusta a cada comentario, responder a un comentario específico y desplegar todas sus respuestas sin interrumpir el video.")
                .setPositiveButton("Entendido", null)
                .show()));
        header.addView(svgIconBtn(R.drawable.ic_p_close, "Cerrar comentarios", x -> hideCommentsPanel()));
        root.addView(header);

        // Filter pills: Principales | Más recientes
        LinearLayout filters = new LinearLayout(act);
        filters.setPadding(dp(16), dp(2), dp(16), dp(8));
        TextView topPill = filterPill("Principales", true);
        TextView newPill = filterPill("Más recientes", false);
        topPill.setMinimumHeight(dp(40));
        topPill.setGravity(Gravity.CENTER);
        newPill.setMinimumHeight(dp(40));
        newPill.setGravity(Gravity.CENTER);
        filters.addView(topPill);
        filters.addView(newPill);
        root.addView(filters);

        View dividerTop = new View(act);
        dividerTop.setBackgroundColor(0xFF262626);
        root.addView(dividerTop, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        // Scrollable comments list
        ScrollView sv = new ScrollView(act);
        sv.setFillViewport(true);
        LinearLayout listCol = new LinearLayout(act);
        listCol.setOrientation(LinearLayout.VERTICAL);
        listCol.setPadding(dp(16), dp(6), dp(16), dp(14));
        sv.addView(listCol);
        root.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        // Divider + Reply target bar + Fixed bottom composer ("Comentar...")
        View dividerBot = new View(act);
        dividerBot.setBackgroundColor(0xFF262626);
        root.addView(dividerBot, new LinearLayout.LayoutParams(-1, Math.max(1, dp(1))));

        LinearLayout replyBanner = new LinearLayout(act);
        replyBanner.setOrientation(LinearLayout.HORIZONTAL);
        replyBanner.setGravity(Gravity.CENTER_VERTICAL);
        replyBanner.setBackgroundColor(0xFF1A1A1A);
        replyBanner.setPadding(dp(16), dp(4), dp(4), dp(4));
        replyBanner.setVisibility(View.GONE);
        TextView replyTargetTv = new TextView(act);
        replyTargetTv.setTextColor(0xFF3EA6FF);
        replyTargetTv.setTextSize(12.5f);
        replyTargetTv.setSingleLine(true);
        replyTargetTv.setEllipsize(TextUtils.TruncateAt.END);
        replyBanner.addView(replyTargetTv, new LinearLayout.LayoutParams(0, -2, 1f));

        final YouTubeEngine.CommentItem[] replyTarget = {null};
        final EditText[] composerEtRef = new EditText[1];
        Runnable clearReplyTarget = () -> {
            replyTarget[0] = null;
            replyBanner.setVisibility(View.GONE);
            if (composerEtRef[0] != null) composerEtRef[0].setHint("Comentar...");
        };
        replyBanner.addView(svgIconBtn(R.drawable.ic_p_close, "Cancelar respuesta", x -> clearReplyTarget.run()));
        root.addView(replyBanner);

        LinearLayout composerWrap = new LinearLayout(act);
        composerWrap.setGravity(Gravity.CENTER_VERTICAL);
        composerWrap.setBackgroundColor(YT_BG);
        composerWrap.setPadding(dp(12), dp(8), dp(8), dp(10));

        LinearLayout composer = new LinearLayout(act);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(14), dp(2), dp(4), dp(2));
        composer.setBackground(roundBg(YT_CHIP, dp(24)));
        composer.setMinimumHeight(dp(48));

        EditText et = new EditText(act);
        composerEtRef[0] = et;
        et.setHint("Comentar...");
        et.setHintTextColor(YT_MUTED);
        et.setTextColor(YT_TEXT);
        et.setTextSize(14f);
        et.setBackground(null);
        et.setMaxLines(4);
        et.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        composer.addView(et, new LinearLayout.LayoutParams(0, -2, 1f));

        final List<YouTubeEngine.CommentItem> loaded = d != null ? new ArrayList<>(d.comments) : new ArrayList<>();
        final List<YouTubeEngine.CommentItem> originalOrder = new ArrayList<>(loaded);
        final java.util.Set<String> expandedIds = new java.util.HashSet<>();
        final java.util.Set<String> loadingReplyIds = new java.util.HashSet<>();

        final Runnable[] populateRef = new Runnable[1];
        final java.util.function.Consumer<YouTubeEngine.CommentItem> startReply = target -> {
            replyTarget[0] = target;
            String who = target.authorName.isEmpty() ? "@usuario" : target.authorName;
            replyTargetTv.setText("Respondiendo a " + who);
            replyBanner.setVisibility(View.VISIBLE);
            et.setHint("Responder a " + who + "...");
            et.requestFocus();
            try {
                android.view.inputmethod.InputMethodManager imm = (android.view.inputmethod.InputMethodManager)
                    act.getSystemService(android.content.Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(et, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
            } catch (Throwable ignored) { }
        };

        populateRef[0] = () -> {
            listCol.removeAllViews();
            if (loaded.isEmpty()) {
                TextView empty = new TextView(act);
                empty.setText("Sin comentarios cargados todavía. ¡Sé el primero en comentar!");
                empty.setTextColor(YT_MUTED);
                empty.setTextSize(13.5f);
                empty.setPadding(0, dp(24), 0, dp(24));
                listCol.addView(empty);
            } else {
                for (YouTubeEngine.CommentItem c : loaded) {
                    listCol.addView(commentRow(c, null, expandedIds, loadingReplyIds, startReply, populateRef[0]));
                }
            }
        };
        populateRef[0].run();

        topPill.setOnClickListener(x -> {
            styleFilterPill(topPill, true);
            styleFilterPill(newPill, false);
            loaded.clear();
            loaded.addAll(originalOrder);
            populateRef[0].run();
        });
        newPill.setOnClickListener(x -> {
            styleFilterPill(topPill, false);
            styleFilterPill(newPill, true);
            loaded.clear();
            loaded.addAll(originalOrder);
            java.util.Collections.reverse(loaded);
            populateRef[0].run();
        });

        String createParams = d != null ? d.createCommentParams : "";
        composer.addView(svgIconBtn(R.drawable.ic_yt_send, "Enviar comentario", x -> {
            String txt = et.getText().toString().trim();
            if (txt.isEmpty()) return;
            final YouTubeEngine.CommentItem target = replyTarget[0];
            host.onRequireLogin(target != null ? "responder en YouTube" : "comentar en YouTube", () -> App.io.execute(() -> {
                YouTubeEngine.CommentItem posted;
                if (target != null) {
                    posted = YouTubeEngine.postCommentReply(target.createReplyParams, txt);
                    if (posted == null) {
                        // Graceful local echo only if InnerTube requires refreshed token? No — report failure clearly.
                        act.runOnUiThread(() -> Toast.makeText(act, "No se pudo publicar la respuesta", Toast.LENGTH_SHORT).show());
                        return;
                    }
                    act.runOnUiThread(() -> {
                        target.replies.add(posted);
                        target.replyCount = Math.max(target.replyCount + 1, target.replies.size());
                        target.repliesLoaded = true;
                        expandedIds.add(commentKey(target));
                        et.setText("");
                        clearReplyTarget.run();
                        populateRef[0].run();
                        Toast.makeText(act, "Respuesta publicada", Toast.LENGTH_SHORT).show();
                    });
                } else {
                    posted = YouTubeEngine.postComment(v.videoId, createParams, txt);
                    act.runOnUiThread(() -> {
                        if (posted != null) {
                            et.setText("");
                            loaded.add(0, posted);
                            originalOrder.add(0, posted);
                            populateRef[0].run();
                            sv.smoothScrollTo(0, 0);
                            Toast.makeText(act, "Comentario publicado", Toast.LENGTH_SHORT).show();
                        } else {
                            Toast.makeText(act, "No se pudo publicar el comentario", Toast.LENGTH_SHORT).show();
                        }
                    });
                }
            }));
        }));
        composerWrap.addView(composer, new LinearLayout.LayoutParams(-1, -2));
        root.addView(composerWrap, new LinearLayout.LayoutParams(-1, -2));

        commentsPanel.addView(root, new FrameLayout.LayoutParams(-1, -1));
        if (bodyScroll != null) bodyScroll.setVisibility(View.GONE);
        commentsPanel.setVisibility(View.VISIBLE);
        commentsPanel.bringToFront();

        // If comments were empty and we have a continuation token, fetch them automatically
        if (loaded.isEmpty() && d != null && !d.commentsContinuation.isEmpty()) {
            App.io.execute(() -> {
                YouTubeEngine.VideoDetail more = YouTubeEngine.fetchCommentsByContinuation(d.commentsContinuation);
                if (more != null && !more.comments.isEmpty()) {
                    act.runOnUiThread(() -> {
                        if (!isCommentsOpen()) return;
                        d.comments.addAll(more.comments);
                        loaded.addAll(more.comments);
                        originalOrder.addAll(more.comments);
                        populateRef[0].run();
                    });
                }
            });
        }
    }

    private String commentKey(YouTubeEngine.CommentItem c) {
        if (c == null) return "";
        if (c.commentId != null && !c.commentId.isEmpty()) return c.commentId;
        return c.authorName + "|" + c.publishedText + "|" + c.text.hashCode();
    }

    private LinearLayout commentRow(YouTubeEngine.CommentItem c,
                                    YouTubeEngine.CommentItem parentForReply,
                                    java.util.Set<String> expandedIds,
                                    java.util.Set<String> loadingReplyIds,
                                    java.util.function.Consumer<YouTubeEngine.CommentItem> onReply,
                                    Runnable refreshList) {
        boolean isReply = parentForReply != null;
        LinearLayout outer = new LinearLayout(act);
        outer.setOrientation(LinearLayout.VERTICAL);
        outer.setPadding(0, dp(isReply ? 6 : 10), 0, dp(isReply ? 4 : 6));

        LinearLayout row = new LinearLayout(act);
        row.setOrientation(LinearLayout.HORIZONTAL);

        // Left column: avatar + optional curved thread connector line for replies
        LinearLayout leftCol = new LinearLayout(act);
        leftCol.setOrientation(LinearLayout.VERTICAL);
        leftCol.setGravity(Gravity.CENTER_HORIZONTAL);
        int avSize = dp(isReply ? 24 : 34);
        ImageView av = new ImageView(act);
        av.setScaleType(ImageView.ScaleType.CENTER_CROP);
        av.setBackground(roundBg(YT_CHIP, avSize / 2));
        av.setClipToOutline(true);
        av.setContentDescription("Avatar de " + (c.authorName.isEmpty() ? "usuario" : c.authorName));
        host.onLoadImage(av, c.authorAvatar, 96);
        leftCol.addView(av, new LinearLayout.LayoutParams(avSize, avSize));

        boolean hasThread = !isReply && (c.replyCount > 0 || !c.replies.isEmpty() || !c.repliesContinuation.isEmpty());
        if (hasThread) {
            View threadLine = new View(act);
            threadLine.setBackgroundColor(0xFF3A3A3A);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(dp(1), 0, 1f);
            tlp.topMargin = dp(6);
            leftCol.addView(threadLine, tlp);
        }
        LinearLayout.LayoutParams lclp = new LinearLayout.LayoutParams(dp(isReply ? 28 : 36), hasThread ? -1 : -2);
        lclp.rightMargin = dp(10);
        row.addView(leftCol, lclp);

        // Right column: author header + text + Read more + Translate + Like/Dislike/Reply/Heart + replies
        LinearLayout txtCol = new LinearLayout(act);
        txtCol.setOrientation(LinearLayout.VERTICAL);

        LinearLayout headRow = new LinearLayout(act);
        headRow.setGravity(Gravity.CENTER_VERTICAL);
        String handle = c.authorName.isEmpty() ? "@usuario" : c.authorName;
        String metaTxt = handle
            + (c.isVerified ? " ✓" : "")
            + (c.publishedText.isEmpty() ? "" : " · " + c.publishedText)
            + (c.isPinned ? " · Fijado" : "");
        TextView head = new TextView(act);
        head.setText(metaTxt);
        head.setTextColor(c.isCreator ? 0xFFFFFFFF : YT_MUTED);
        head.setTextSize(12f);
        head.setSingleLine(true);
        head.setEllipsize(TextUtils.TruncateAt.END);
        if (c.isCreator) {
            head.setPadding(dp(6), dp(1), dp(6), dp(1));
            head.setBackground(roundBg(0xFF555555, dp(8)));
        }
        headRow.addView(head, new LinearLayout.LayoutParams(0, -2, 1f));

        // Overflow menu (...) for Copy / Translate
        ImageView moreBtn = new ImageView(act);
        moreBtn.setImageResource(R.drawable.ic_yt_more_vert);
        moreBtn.setColorFilter(YT_MUTED);
        moreBtn.setContentDescription("Opciones del comentario");
        moreBtn.setPadding(dp(12), dp(8), dp(8), dp(8));
        moreBtn.setMinimumWidth(dp(44));
        moreBtn.setMinimumHeight(dp(36));
        headRow.addView(moreBtn);
        txtCol.addView(headRow);

        // Comment text with Leer más toggle
        final TextView body = new TextView(act);
        body.setText(c.text);
        body.setTextColor(YT_TEXT);
        body.setTextSize(14f);
        body.setLineSpacing(dp(2), 1f);
        body.setPadding(0, dp(2), 0, dp(2));
        final boolean isLong = c.text.length() > 160 || c.text.contains("\n\n");
        if (isLong) body.setMaxLines(4);
        txtCol.addView(body);

        if (isLong) {
            final boolean[] expandedText = {false};
            TextView readMore = new TextView(act);
            readMore.setText("Leer más");
            readMore.setTextColor(YT_MUTED);
            readMore.setTextSize(13f);
            readMore.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            readMore.setPadding(0, dp(2), dp(12), dp(4));
            readMore.setOnClickListener(x -> {
                expandedText[0] = !expandedText[0];
                body.setMaxLines(expandedText[0] ? Integer.MAX_VALUE : 4);
                readMore.setText(expandedText[0] ? "Mostrar menos" : "Leer más");
            });
            txtCol.addView(readMore);
        }

        // Inline "Traducir al español" matching Screenshot 2
        final String originalText = c.text;
        final boolean[] translated = {false};
        final String[] cachedTrans = {null};
        TextView trTv = new TextView(act);
        trTv.setText("Traducir al español");
        trTv.setTextColor(YT_MUTED);
        trTv.setTextSize(12.5f);
        trTv.setPadding(0, dp(2), dp(12), dp(4));
        Runnable doTranslate = () -> {
            if (translated[0]) {
                body.setText(originalText);
                translated[0] = false;
                trTv.setText("Traducir al español");
                return;
            }
            if (cachedTrans[0] != null) {
                body.setText(cachedTrans[0]);
                translated[0] = true;
                trTv.setText("Ver original");
                return;
            }
            trTv.setText("Traduciendo...");
            App.io.execute(() -> {
                String res = TextTranslator.translate(originalText, "auto", "es");
                act.runOnUiThread(() -> {
                    if (res != null && !res.trim().isEmpty()) {
                        cachedTrans[0] = res.trim();
                        body.setText(cachedTrans[0]);
                        translated[0] = true;
                        trTv.setText("Ver original");
                    } else {
                        trTv.setText("Traducir al español");
                        Toast.makeText(act, "No se pudo traducir el comentario", Toast.LENGTH_SHORT).show();
                    }
                });
            });
        };
        trTv.setOnClickListener(x -> doTranslate.run());
        txtCol.addView(trTv);

        moreBtn.setOnClickListener(x -> new AlertDialog.Builder(act)
            .setItems(new String[]{"Traducir al español", "Copiar comentario", "Responder"}, (dlg, which) -> {
                if (which == 0) doTranslate.run();
                else if (which == 1) {
                    android.content.ClipboardManager cm = (android.content.ClipboardManager) act.getSystemService(android.content.Context.CLIPBOARD_SERVICE);
                    if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Comentario", c.text));
                    Toast.makeText(act, "Copiado", Toast.LENGTH_SHORT).show();
                } else {
                    onReply.accept(isReply ? parentForReply : c);
                }
            }).show());

        // Action row: Like + count | Dislike | Reply | Creator Heart
        LinearLayout meta = new LinearLayout(act);
        meta.setGravity(Gravity.CENTER_VERTICAL);
        meta.setPadding(0, dp(2), 0, dp(2));

        // Like button (min 48dp height touch target)
        LinearLayout likeWrap = new LinearLayout(act);
        likeWrap.setGravity(Gravity.CENTER_VERTICAL);
        likeWrap.setMinimumHeight(dp(44));
        likeWrap.setMinimumWidth(dp(48));
        likeWrap.setPadding(0, dp(6), dp(14), dp(6));
        ImageView tu = new ImageView(act);
        TextView lk = new TextView(act);
        lk.setTextSize(12f);
        lk.setPadding(dp(5), 0, 0, 0);
        likeWrap.addView(tu, new LinearLayout.LayoutParams(dp(17), dp(17)));
        likeWrap.addView(lk);

        // Dislike button
        LinearLayout disWrap = new LinearLayout(act);
        disWrap.setGravity(Gravity.CENTER);
        disWrap.setMinimumHeight(dp(44));
        disWrap.setMinimumWidth(dp(44));
        disWrap.setPadding(dp(6), dp(6), dp(10), dp(6));
        ImageView td = new ImageView(act);
        disWrap.addView(td, new LinearLayout.LayoutParams(dp(17), dp(17)));

        Runnable refreshVotes = () -> {
            tu.setImageResource(c.liked ? R.drawable.ic_thumb_up_filled : R.drawable.ic_thumb_up_outline);
            tu.setColorFilter(c.liked ? YT_TEXT : YT_MUTED);
            lk.setText(c.likesText);
            lk.setTextColor(c.liked ? YT_TEXT : YT_MUTED);
            td.setImageResource(c.disliked ? R.drawable.ic_thumb_down_filled : R.drawable.ic_thumb_down_outline);
            td.setColorFilter(c.disliked ? YT_TEXT : YT_MUTED);
        };
        refreshVotes.run();

        likeWrap.setOnClickListener(x -> {
            boolean wasLiked = c.liked;
            c.liked = !wasLiked;
            if (c.liked) {
                c.disliked = false;
                c.likesText = YouTubeEngine.formatLikesAfterToggle(c.likesText, 1);
            } else {
                c.likesText = YouTubeEngine.formatLikesAfterToggle(c.likesText, -1);
            }
            refreshVotes.run();
            String params = c.liked ? c.likeActionParams : c.removeLikeActionParams;
            if (!params.isEmpty() && YouTubeEngine.isLoggedIn()) {
                App.io.execute(() -> YouTubeEngine.performCommentAction(params));
            }
        });
        disWrap.setOnClickListener(x -> {
            boolean wasDis = c.disliked;
            if (c.liked) {
                c.liked = false;
                c.likesText = YouTubeEngine.formatLikesAfterToggle(c.likesText, -1);
            }
            c.disliked = !wasDis;
            refreshVotes.run();
            if (c.disliked && !c.dislikeActionParams.isEmpty() && YouTubeEngine.isLoggedIn()) {
                App.io.execute(() -> YouTubeEngine.performCommentAction(c.dislikeActionParams));
            }
        });
        meta.addView(likeWrap);
        meta.addView(disWrap);

        // Reply icon button
        LinearLayout replyBtn = new LinearLayout(act);
        replyBtn.setGravity(Gravity.CENTER_VERTICAL);
        replyBtn.setMinimumHeight(dp(44));
        replyBtn.setMinimumWidth(dp(44));
        replyBtn.setPadding(dp(8), dp(6), dp(12), dp(6));
        ImageView rIv = new ImageView(act);
        rIv.setImageResource(R.drawable.ic_yt_comment);
        rIv.setColorFilter(YT_MUTED);
        rIv.setContentDescription("Responder comentario");
        replyBtn.addView(rIv, new LinearLayout.LayoutParams(dp(16), dp(16)));
        replyBtn.setOnClickListener(x -> onReply.accept(isReply ? parentForReply : c));
        meta.addView(replyBtn);

        if (c.isHearted) {
            ImageView ht = new ImageView(act);
            ht.setImageResource(R.drawable.ic_heart);
            ht.setColorFilter(YT_RED);
            ht.setContentDescription("Me encanta del creador");
            LinearLayout.LayoutParams htp = new LinearLayout.LayoutParams(dp(15), dp(15));
            htp.leftMargin = dp(4);
            meta.addView(ht, htp);
        }
        txtCol.addView(meta);

        // Expandable replies section (only on top-level comments)
        String key = commentKey(c);
        boolean isExpanded = expandedIds.contains(key);
        boolean isLoading = loadingReplyIds.contains(key);
        int shownReplyTotal = Math.max(c.replyCount, c.replies.size());
        if (!isReply && (shownReplyTotal > 0 || !c.repliesContinuation.isEmpty())) {
            TextView repToggle = new TextView(act);
            String label = isLoading
                ? "Cargando respuestas..."
                : (isExpanded
                    ? "Ocultar respuestas ⌃"
                    : (shownReplyTotal == 1 ? "1 respuesta ⌄" : (shownReplyTotal + " respuestas ⌄")));
            repToggle.setText(label);
            repToggle.setTextColor(0xFF3EA6FF);
            repToggle.setTextSize(13f);
            repToggle.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            repToggle.setMinimumHeight(dp(40));
            repToggle.setGravity(Gravity.CENTER_VERTICAL);
            repToggle.setPadding(0, dp(2), dp(12), dp(4));
            repToggle.setOnClickListener(x -> {
                if (loadingReplyIds.contains(key)) return;
                if (expandedIds.contains(key)) {
                    expandedIds.remove(key);
                    refreshList.run();
                    return;
                }
                expandedIds.add(key);
                if (!c.repliesLoaded && !c.repliesContinuation.isEmpty()) {
                    loadingReplyIds.add(key);
                    refreshList.run();
                    App.io.execute(() -> {
                        List<YouTubeEngine.CommentItem> fetched = YouTubeEngine.fetchAllCommentReplies(c.repliesContinuation, 5);
                        act.runOnUiThread(() -> {
                            loadingReplyIds.remove(key);
                            c.repliesLoaded = true;
                            for (YouTubeEngine.CommentItem r : fetched) {
                                boolean dup = false;
                                for (YouTubeEngine.CommentItem ex : c.replies) {
                                    if (!r.commentId.isEmpty() && r.commentId.equals(ex.commentId)) { dup = true; break; }
                                }
                                if (!dup) c.replies.add(r);
                            }
                            if (c.replies.size() > c.replyCount) c.replyCount = c.replies.size();
                            refreshList.run();
                        });
                    });
                } else {
                    refreshList.run();
                }
            });
            txtCol.addView(repToggle);

            if (isExpanded && !c.replies.isEmpty()) {
                LinearLayout repliesCol = new LinearLayout(act);
                repliesCol.setOrientation(LinearLayout.VERTICAL);
                repliesCol.setPadding(0, dp(2), 0, dp(4));
                for (YouTubeEngine.CommentItem rep : c.replies) {
                    repliesCol.addView(commentRow(rep, c, expandedIds, loadingReplyIds, onReply, refreshList));
                }
                txtCol.addView(repliesCol);
            } else if (isExpanded && !isLoading && c.replies.isEmpty()) {
                TextView noneRep = new TextView(act);
                noneRep.setText("No hay más respuestas disponibles.");
                noneRep.setTextColor(YT_MUTED);
                noneRep.setTextSize(12f);
                noneRep.setPadding(0, dp(2), 0, dp(6));
                txtCol.addView(noneRep);
            }
        }

        row.addView(txtCol, new LinearLayout.LayoutParams(0, -2, 1f));
        outer.addView(row);
        return outer;
    }

    void minimize() {
        if (!active) return;
        hideCommentsPanel();
        expanded = false;
        fullWrap.setVisibility(View.GONE);
        miniCard.setVisibility(View.VISIBLE);
        miniCard.bringToFront();
        host.onMinimizeStateChanged(true);
    }

    void expand() {
        if (!active) return;
        expanded = true;
        miniCard.setVisibility(View.GONE);
        fullWrap.setVisibility(View.VISIBLE);
        fullWrap.bringToFront();
        host.onMinimizeStateChanged(false);
    }

    void openInProPlayer() {
        if (currentVideo == null) return;
        long pos = player != null ? Math.max(0L, player.getCurrentPosition()) : 0L;
        YouTubeEngine.VideoItem v = currentVideo;
        YouTubeEngine.PlaybackBundle b = currentBundle;
        closeAndRelease();
        if (b != null && !b.bestPlayUrl.isEmpty()) {
            Intent in = YouTubeActivity.buildPlayIntent(act, v, b);
            in.putExtra("castAt", pos);
            act.startActivity(in);
        } else {
            act.playVideoInProPlayer(v);
        }
    }

    void closeAndRelease() {
        watchGen++;
        active = false;
        expanded = false;
        hideCommentsPanel();
        ui.removeCallbacksAndMessages(null);
        stopExoOnly();
        fullWrap.setVisibility(View.GONE);
        miniCard.setVisibility(View.GONE);
        host.onMinimizeStateChanged(false);
    }

    void onPause() {
        if (player != null && player.isPlaying()) player.pause();
    }

    void onDestroy() {
        closeAndRelease();
    }

    private void stopExoOnly() {
        if (player != null) {
            try { player.stop(); player.release(); } catch (Throwable ignored) { }
            player = null;
        }
    }

    private void togglePlayPause() {
        if (player == null) return;
        if (player.getPlayWhenReady()) player.pause();
        else player.play();
        scheduleHideControls();
    }

    private void seekDelta(long ms) {
        if (player == null) return;
        long next = Math.max(0L, player.getCurrentPosition() + ms);
        player.seekTo(next);
        scheduleHideControls();
    }

    private void setControlsVisible(boolean show) {
        controlsShown = show;
        ctrlOverlay.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) scheduleHideControls();
        else ui.removeCallbacks(hideCtrl);
    }

    private void scheduleHideControls() {
        ui.removeCallbacks(hideCtrl);
        ui.postDelayed(hideCtrl, 3200L);
    }

    private LinearLayout svgPill(int iconRes, String label, View.OnClickListener click) {
        LinearLayout p = new LinearLayout(act);
        p.setGravity(Gravity.CENTER_VERTICAL);
        p.setPadding(dp(12), 0, dp(14), 0);
        p.setBackground(roundBg(YT_CHIP, dp(20)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(40));
        lp.rightMargin = dp(8);
        p.setLayoutParams(lp);
        ImageView iv = new ImageView(act);
        iv.setImageResource(iconRes);
        iv.setColorFilter(YT_TEXT);
        p.addView(iv, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView tv = new TextView(act);
        tv.setText(label);
        tv.setTextColor(YT_TEXT);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setPadding(dp(6), 0, 0, 0);
        p.addView(tv);
        if (click != null) p.setOnClickListener(click);
        return p;
    }

    private ImageView svgIconBtn(int iconRes, String desc, View.OnClickListener click) {
        ImageView iv = new ImageView(act);
        iv.setImageResource(iconRes);
        iv.setColorFilter(YT_TEXT);
        iv.setContentDescription(desc);
        iv.setPadding(dp(12), dp(12), dp(12), dp(12));
        iv.setMinimumWidth(dp(48));
        iv.setMinimumHeight(dp(48));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        iv.setOnClickListener(click);
        return iv;
    }

    private TextView filterPill(String lbl, boolean active) {
        TextView tv = new TextView(act);
        tv.setText(lbl);
        tv.setTextSize(12.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.rightMargin = dp(8);
        tv.setLayoutParams(lp);
        styleFilterPill(tv, active);
        return tv;
    }

    private void styleFilterPill(TextView tv, boolean active) {
        tv.setTextColor(active ? 0xFF0F0F0F : YT_TEXT);
        tv.setBackground(roundBg(active ? YT_TEXT : YT_CHIP, dp(8)));
    }

    private View skelBar(int w, int h, int topMargin) {
        View v = new View(act);
        v.setBackground(roundBg(YT_CHIP, dp(6)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.topMargin = topMargin;
        v.setLayoutParams(lp);
        return v;
    }

    private GradientDrawable roundBg(int color, int radius) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(radius);
        return gd;
    }

    private GradientDrawable circleBg(int color) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(color);
        return gd;
    }

    private int dp(int v) {
        return Math.round(v * act.getResources().getDisplayMetrics().density);
    }

    private static String fmt(long ms) {
        long s = Math.max(0L, ms / 1000L);
        long h = s / 3600L;
        long m = (s % 3600L) / 60L;
        long sec = s % 60L;
        if (h > 0L) return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        return String.format(Locale.US, "%d:%02d", m, sec);
    }
}
