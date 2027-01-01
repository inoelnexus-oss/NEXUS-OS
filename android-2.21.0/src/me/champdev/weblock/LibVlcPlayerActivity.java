package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PictureInPictureParams;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.videolan.libvlc.LibVLC;
import org.videolan.libvlc.Media;
import org.videolan.libvlc.MediaPlayer;
import org.videolan.libvlc.interfaces.IVLCVout;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Integrated on-demand libVLC player mirroring PlayerActivity (ExoPlayer) layout and features,
 * themed in signature VLC Orange (#FF7A00) so users can instantly distinguish the active engine.
 */
public class LibVlcPlayerActivity extends Activity implements IVLCVout.OnNewVideoLayoutListener {

    static final String EXTRA_URI = "uri";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_POS_MS = "pos_ms";

    // Distinct VLC Orange palette matching ExoPlayer's dark glass design
    static final int VLC_ORANGE = 0xFFFF7A00;
    static final int VLC_ORANGE_LIGHT = 0xFFFFB74D;
    static final int VLC_ORANGE_SOFT = 0x44FF7A00;
    static final int VLC_ORANGE_STROKE = 0xB3FF9800;

    private static final float[] SPEEDS = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f};
    private static final String[] ASPECT_LABELS = {"Ajustar", "Rellenar", "16:9", "4:3", "Original"};
    private static final String[] ASPECT_VALUES = {null, "fill", "16:9", "4:3", "original"};
    private static final int[] VOL_LEVELS = {100, 125, 150, 200, 250, 300};

    private LibVLC libVlc;
    private MediaPlayer mediaPlayer;
    private SurfaceView videoSurface;
    private TextureView mirrorTexture;
    private ProgressBar loadingSpinner;
    private FrameLayout controlsOverlay;
    private LinearLayout topBar;
    private LinearLayout bottomBar;
    private LinearLayout unlockPill;
    private TextView statusSubTv;
    private TextView timeTv;
    private TextView timeTotalTv;
    private TextView tipTv;
    private SeekBar seekBar;
    private ImageView playPauseBtn;
    private ImageView mirrorChipIv;
    private ImageView rotateChipIv;
    private ImageView lockChipIv;

    // Gesture indicator matching ExoPlayer
    private LinearLayout gestureBox;
    private ImageView gestureIcon;
    private View gestureFill;
    private TextView gestureText;
    private FrameLayout gestureTrack;

    private String uriStr = "";
    private String videoTitle = "VLC";
    private boolean controlsVisible = true;
    private boolean userSeeking;
    private boolean screenLocked;
    private boolean mirrorMode;
    private boolean backgroundAudio;
    private boolean hwDecode = true;
    private int speedIdx = 2; // 1.0x
    private int aspectIdx = 0; // Ajustar
    private int vlcVolumePct = 100;
    private long audioDelayMs = 0L;
    private long subDelayMs = 0L;
    private int voteState = 0; // 0=none, 1=like, -1=dislike
    private boolean inPipMode;

    // Gesture tracking
    private GestureDetector gestureDetector;
    private int gestureMode; // 0=none, 1=brightness, 2=volume, 3=seek
    private float startX, startY, startBright, startVolPct;
    private long seekStartPos, seekTargetPos;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable hideUnlock = () -> { if (unlockPill != null) unlockPill.setVisibility(View.GONE); };
    private final Runnable hideTip = () -> { if (tipTv != null) tipTv.setVisibility(View.GONE); };
    private final Runnable hideGesture = () -> { if (gestureBox != null) gestureBox.setVisibility(View.GONE); };
    private final Runnable autoHide = () -> setControlsVisible(false);
    private Runnable sleepRunnable;

    static void open(Context ctx, String uri, String title, long posMs) {
        Intent i = new Intent(ctx, LibVlcPlayerActivity.class);
        i.putExtra(EXTRA_URI, uri == null ? "" : uri);
        i.putExtra(EXTRA_TITLE, title == null ? "" : title);
        i.putExtra(EXTRA_POS_MS, Math.max(0L, posMs));
        if (!(ctx instanceof Activity)) i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ctx.startActivity(i);
    }

    private final Runnable progressTick = new Runnable() {
        @Override public void run() {
            if (mediaPlayer != null && !userSeeking) {
                long len = mediaPlayer.getLength();
                long pos = Math.max(0L, mediaPlayer.getTime());
                if (len > 0L) {
                    seekBar.setProgress((int) Math.min(1000L, (pos * 1000L) / len));
                    timeTv.setText(fmt(pos));
                    timeTotalTv.setText(fmt(len));
                } else {
                    timeTv.setText(fmt(pos));
                    timeTotalTv.setText("EN VIVO");
                }
                if (playPauseBtn != null) {
                    playPauseBtn.setImageResource(mediaPlayer.isPlaying() ? R.drawable.ic_p_pause : R.drawable.ic_p_play);
                }
            }
            ui.postDelayed(this, 450L);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        hideSystemBars();

        uriStr = getIntent().getStringExtra(EXTRA_URI);
        String rawTitle = getIntent().getStringExtra(EXTRA_TITLE);
        videoTitle = (rawTitle == null || rawTitle.trim().isEmpty()) ? "Reproduciendo en VLC" : rawTitle.trim();
        long startPos = getIntent().getLongExtra(EXTRA_POS_MS, 0L);

        if (uriStr == null || uriStr.trim().isEmpty()) {
            finish();
            return;
        }

        if (!OnDemandModules.loadLibVlcIfInstalled(this)) {
            new AlertDialog.Builder(this)
                .setTitle("VLC no instalado")
                .setMessage("Descarga el módulo integrado VLC en Módulos para reproducir códecs raros.")
                .setPositiveButton("Ir a Módulos", (d, w) -> {
                    startActivity(NexusComposeActivity.open(this, NexusComposeActivity.TAB_MODULES));
                    finish();
                })
                .setNegativeButton(android.R.string.cancel, (d, w) -> finish())
                .setOnCancelListener(d -> finish())
                .show();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        videoSurface = new SurfaceView(this);
        root.addView(videoSurface, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        mirrorTexture = new TextureView(this);
        mirrorTexture.setVisibility(View.GONE);
        root.addView(mirrorTexture, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        loadingSpinner = new ProgressBar(this);
        loadingSpinner.setIndeterminateTintList(ColorStateList.valueOf(VLC_ORANGE));
        root.addView(loadingSpinner, new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER));

        // Gesture indicator (orange-accented matching ExoPlayer)
        gestureBox = new LinearLayout(this);
        gestureBox.setOrientation(LinearLayout.VERTICAL);
        gestureBox.setGravity(Gravity.CENTER_HORIZONTAL);
        gestureBox.setPadding(dp(16), dp(14), dp(16), dp(12));
        GradientDrawable gbg = new GradientDrawable();
        gbg.setColor(0xD90E0B08);
        gbg.setCornerRadius(dp(16));
        gbg.setStroke(dp(1), VLC_ORANGE_STROKE);
        gestureBox.setBackground(gbg);
        gestureIcon = new ImageView(this);
        gestureIcon.setColorFilter(VLC_ORANGE_LIGHT);
        gestureBox.addView(gestureIcon, new LinearLayout.LayoutParams(dp(28), dp(28)));
        gestureTrack = new FrameLayout(this);
        gestureTrack.setBackground(roundBg(0x44FFFFFF, dp(4)));
        gestureFill = new View(this);
        gestureFill.setBackground(roundBg(VLC_ORANGE, dp(4)));
        gestureTrack.addView(gestureFill, new FrameLayout.LayoutParams(-1, 0, Gravity.BOTTOM));
        LinearLayout.LayoutParams gp = new LinearLayout.LayoutParams(dp(6), dp(90));
        gp.topMargin = dp(8);
        gestureBox.addView(gestureTrack, gp);
        gestureText = new TextView(this);
        gestureText.setTextColor(Color.WHITE);
        gestureText.setTextSize(13f);
        gestureText.setTypeface(Typeface.DEFAULT_BOLD);
        gestureText.setPadding(dp(4), dp(6), dp(4), 0);
        gestureText.setSingleLine(true);
        gestureText.setMinWidth(dp(76));
        gestureText.setGravity(Gravity.CENTER);
        gestureBox.addView(gestureText, new LinearLayout.LayoutParams(-2, -2));
        gestureBox.setVisibility(View.GONE);
        root.addView(gestureBox, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // Full ExoPlayer-style controls overlay
        controlsOverlay = new FrameLayout(this);

        // ---- TOP BAR (exact ExoPlayer gradient structure, orange VLC badge) ----
        topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(16);
        topBar.setPadding(dp(4), dp(14), pad, dp(24));
        topBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xD9000000, 0x00000000}));

        topBar.addView(circleBtn(R.drawable.ic_p_back, 48, "Cerrar", this::finish));

        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPadding(dp(6), 0, dp(6), 0);
        TextView titleTv = new TextView(this);
        titleTv.setText(videoTitle);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(17f);
        titleTv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titleTv.setSingleLine();
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(titleTv);

        statusSubTv = new TextView(this);
        statusSubTv.setTextColor(VLC_ORANGE_LIGHT);
        statusSubTv.setTextSize(12f);
        statusSubTv.setSingleLine();
        statusSubTv.setEllipsize(TextUtils.TruncateAt.END);
        statusSubTv.setPadding(0, dp(2), 0, 0);
        titles.addView(statusSubTv);
        topBar.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        // Like / Dislike circles (matching ExoPlayer top bar, orange active state)
        ImageView likeBtn = circleBtn(R.drawable.ic_thumb_up_outline, 48, "Me gusta", null);
        ImageView disBtn = circleBtn(R.drawable.ic_thumb_down_outline, 48, "No me gusta", null);
        Runnable refreshVote = () -> {
            likeBtn.setImageResource(voteState == 1 ? R.drawable.ic_thumb_up_filled : R.drawable.ic_thumb_up_outline);
            likeBtn.setColorFilter(voteState == 1 ? VLC_ORANGE : Color.WHITE);
            likeBtn.setBackground(roundBg(voteState == 1 ? VLC_ORANGE_SOFT : 0x33FFFFFF, dp(24)));
            disBtn.setImageResource(voteState == -1 ? R.drawable.ic_thumb_down_filled : R.drawable.ic_thumb_down_outline);
            disBtn.setColorFilter(voteState == -1 ? 0xFFF87171 : Color.WHITE);
            disBtn.setBackground(roundBg(voteState == -1 ? 0x44EF4444 : 0x33FFFFFF, dp(24)));
        };
        likeBtn.setOnClickListener(v -> {
            voteState = voteState == 1 ? 0 : 1;
            refreshVote.run();
            if (voteState == 1) showTip("Me gusta guardado");
        });
        disBtn.setOnClickListener(v -> {
            voteState = voteState == -1 ? 0 : -1;
            refreshVote.run();
            if (voteState == -1) showTip("Marcado como No me gusta");
        });
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(dp(48), dp(48));
        vlp.rightMargin = dp(4);
        topBar.addView(likeBtn, vlp);
        topBar.addView(disBtn, new LinearLayout.LayoutParams(dp(48), dp(48)));

        // Switch back to ExoPlayer button
        TextView exoBtn = new TextView(this);
        exoBtn.setText("Exo");
        exoBtn.setTextColor(0xFF38BDF8);
        exoBtn.setTextSize(12f);
        exoBtn.setTypeface(Typeface.DEFAULT_BOLD);
        exoBtn.setGravity(Gravity.CENTER);
        exoBtn.setMinimumHeight(dp(48));
        exoBtn.setMinimumWidth(dp(48));
        exoBtn.setPadding(dp(10), 0, dp(10), 0);
        GradientDrawable exoBg = new GradientDrawable();
        exoBg.setCornerRadius(dp(18));
        exoBg.setColor(0x330EA5E9);
        exoBg.setStroke(dp(1), 0x8038BDF8);
        exoBtn.setBackground(exoBg);
        exoBtn.setOnClickListener(v -> switchToExoPlayer());
        LinearLayout.LayoutParams eLp = new LinearLayout.LayoutParams(-2, dp(36));
        eLp.leftMargin = dp(6);
        eLp.rightMargin = dp(4);
        topBar.addView(exoBtn, eLp);

        topBar.addView(circleBtn(R.drawable.ic_p_home, 48, "Inicio", () -> Home.goHome(this)));
        controlsOverlay.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        // ---- CENTER CLUSTER: -10  PLAY  +10 (orange ring on Play/Pause) ----
        LinearLayout cluster = new LinearLayout(this);
        cluster.setGravity(Gravity.CENTER);
        ImageView rew = skipCircle(R.drawable.ic_p_replay, "-10 s", () -> seekDelta(-10_000L));
        playPauseBtn = new ImageView(this);
        playPauseBtn.setImageResource(R.drawable.ic_p_pause);
        playPauseBtn.setColorFilter(Color.WHITE);
        playPauseBtn.setContentDescription("Reproducir o pausar");
        playPauseBtn.setPadding(dp(16), dp(16), dp(16), dp(16));
        GradientDrawable ppBg = new GradientDrawable();
        ppBg.setShape(GradientDrawable.OVAL);
        ppBg.setColor(0x99120A00);
        ppBg.setStroke(dp(2), VLC_ORANGE);
        playPauseBtn.setBackground(ppBg);
        LinearLayout.LayoutParams pplp = new LinearLayout.LayoutParams(dp(68), dp(68));
        pplp.leftMargin = dp(28);
        pplp.rightMargin = dp(28);
        playPauseBtn.setOnClickListener(v -> togglePlay());
        ImageView fwd = skipCircle(R.drawable.ic_p_forward, "+10 s", () -> seekDelta(10_000L));
        cluster.addView(rew);
        cluster.addView(playPauseBtn, pplp);
        cluster.addView(fwd);
        controlsOverlay.addView(cluster, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        // ---- BOTTOM BAR (exact ExoPlayer seek row + scrollable orange chip row) ----
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setPadding(pad, dp(26), pad, dp(12));
        bottomBar.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0x00000000, 0xD9000000}));

        LinearLayout seekRow = new LinearLayout(this);
        seekRow.setGravity(Gravity.CENTER_VERTICAL);
        timeTv = new TextView(this);
        timeTv.setText("0:00");
        timeTv.setTextColor(Color.WHITE);
        timeTv.setTextSize(13.5f);
        timeTv.setPadding(0, 0, dp(8), 0);
        seekRow.addView(timeTv);

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setPadding(dp(12), dp(14), dp(12), dp(14));
        seekBar.setProgressTintList(ColorStateList.valueOf(VLC_ORANGE));
        seekBar.setThumbTintList(ColorStateList.valueOf(VLC_ORANGE));
        seekBar.setProgressBackgroundTintList(ColorStateList.valueOf(0x66FFFFFF));
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int prog, boolean fromUser) {
                if (fromUser && mediaPlayer != null) {
                    long len = mediaPlayer.getLength();
                    if (len > 0L) timeTv.setText(fmt((len * prog) / 1000L));
                }
            }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; ui.removeCallbacks(autoHide); }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (mediaPlayer != null) {
                    long len = mediaPlayer.getLength();
                    if (len > 0L) mediaPlayer.setTime((len * sb.getProgress()) / 1000L);
                }
                scheduleHide();
            }
        });
        seekRow.addView(seekBar, new LinearLayout.LayoutParams(0, -2, 1f));

        timeTotalTv = new TextView(this);
        timeTotalTv.setText("0:00");
        timeTotalTv.setTextColor(Color.WHITE);
        timeTotalTv.setTextSize(13.5f);
        timeTotalTv.setPadding(dp(8), 0, 0, 0);
        seekRow.addView(timeTotalTv);
        bottomBar.addView(seekRow);

        HorizontalScrollView chipScroll = new HorizontalScrollView(this);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setGravity(Gravity.CENTER_VERTICAL);
        chipRow.setPadding(0, dp(4), 0, dp(4));

        chipRow.addView(chip(R.drawable.ic_p_audio, "Audio", () -> showTrackDialog(false)));
        chipRow.addView(chip(R.drawable.ic_p_subs, "Subtítulos", () -> showTrackDialog(true)));
        chipRow.addView(chip(R.drawable.ic_p_speed, "Velocidad", this::pickSpeed));
        chipRow.addView(chip(R.drawable.ic_p_zoom, "Aspecto y zoom", this::pickAspect));
        chipRow.addView(chip(R.drawable.ic_p_volume, "Boost de volumen 300%", this::pickVolumeBoost));
        chipRow.addView(chip(R.drawable.ic_p_restart, "Reiniciar", () -> {
            if (mediaPlayer != null) {
                mediaPlayer.setTime(0L);
                showTip("Reiniciado");
            }
        }));
        mirrorChipIv = chip(R.drawable.ic_mirror_flip, "Modo espejo", this::toggleMirror);
        chipRow.addView(mirrorChipIv);
        lockChipIv = chip(R.drawable.ic_lock_closed, "Bloquear pantalla", this::toggleLock);
        chipRow.addView(lockChipIv);
        chipRow.addView(chip(R.drawable.ic_p_tune, "Más ajustes VLC", this::showMoreSheet));
        rotateChipIv = chip(R.drawable.ic_p_fullscreen, "Rotar pantalla", this::toggleOrientation);
        chipRow.addView(rotateChipIv);

        chipScroll.addView(chipRow);
        bottomBar.addView(chipScroll, new LinearLayout.LayoutParams(-1, -2));
        controlsOverlay.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        root.addView(controlsOverlay, new FrameLayout.LayoutParams(-1, -1));

        // Floating orange Unlock pill shown when screen is locked
        unlockPill = new LinearLayout(this);
        unlockPill.setOrientation(LinearLayout.HORIZONTAL);
        unlockPill.setGravity(Gravity.CENTER_VERTICAL);
        unlockPill.setPadding(dp(16), dp(10), dp(18), dp(10));
        unlockPill.setMinimumHeight(dp(48));
        GradientDrawable upBg = new GradientDrawable();
        upBg.setCornerRadius(dp(24));
        upBg.setColor(0xE6140C02);
        upBg.setStroke(dp(1), VLC_ORANGE);
        unlockPill.setBackground(upBg);
        ImageView upIv = new ImageView(this);
        upIv.setImageResource(R.drawable.ic_lock_closed);
        upIv.setColorFilter(VLC_ORANGE);
        upIv.setContentDescription("Desbloquear pantalla");
        LinearLayout.LayoutParams ulpIcon = new LinearLayout.LayoutParams(dp(20), dp(20));
        ulpIcon.rightMargin = dp(8);
        unlockPill.addView(upIv, ulpIcon);
        TextView upTv = new TextView(this);
        upTv.setText("Desbloquear");
        upTv.setTextColor(Color.WHITE);
        upTv.setTextSize(13.5f);
        upTv.setTypeface(Typeface.DEFAULT_BOLD);
        unlockPill.addView(upTv);
        unlockPill.setOnClickListener(v -> toggleLock());
        unlockPill.setVisibility(View.GONE);
        FrameLayout.LayoutParams upLp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        upLp.topMargin = dp(48);
        root.addView(unlockPill, upLp);

        // Quick tip badge
        tipTv = new TextView(this);
        tipTv.setTextColor(Color.WHITE);
        tipTv.setTextSize(13.5f);
        tipTv.setSingleLine();
        tipTv.setPadding(dp(14), dp(8), dp(14), dp(8));
        GradientDrawable tbg = new GradientDrawable();
        tbg.setCornerRadius(dp(10));
        tbg.setColor(0xE61A0E00);
        tbg.setStroke(dp(1), VLC_ORANGE_STROKE);
        tipTv.setBackground(tbg);
        tipTv.setVisibility(View.GONE);
        FrameLayout.LayoutParams tLp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        tLp.topMargin = dp(84);
        root.addView(tipTv, tLp);

        setupGestures(root);
        setContentView(root);
        updateStatusLine();

        initVlc(startPos);
    }

    private void initVlc(long startPos) {
        try {
            ArrayList<String> opts = new ArrayList<>();
            opts.add("--network-caching=2000");
            opts.add("--file-caching=1500");
            opts.add("--avcodec-hw=" + (hwDecode ? "any" : "none"));
            libVlc = new LibVLC(this, opts);
            mediaPlayer = new MediaPlayer(libVlc);
            IVLCVout vout = mediaPlayer.getVLCVout();
            if (mirrorMode) vout.setVideoView(mirrorTexture);
            else vout.setVideoView(videoSurface);
            vout.attachViews(this);
            View targetView = mirrorMode ? mirrorTexture : videoSurface;
            targetView.post(() -> {
                if (mediaPlayer != null) {
                    mediaPlayer.getVLCVout().setWindowSize(targetView.getWidth(), targetView.getHeight());
                }
            });

            Uri uri = Uri.parse(uriStr);
            Media media = (uriStr.startsWith("http://") || uriStr.startsWith("https://")
                || uriStr.startsWith("rtsp://") || uriStr.startsWith("content://") || uriStr.startsWith("file://"))
                ? new Media(libVlc, uri)
                : new Media(libVlc, uriStr);
            media.setHWDecoderEnabled(hwDecode, false);
            mediaPlayer.setMedia(media);
            media.release();
            mediaPlayer.setVolume(vlcVolumePct);
            mediaPlayer.setRate(SPEEDS[speedIdx]);
            mediaPlayer.play();
            if (startPos > 0L) {
                ui.postDelayed(() -> {
                    if (mediaPlayer != null) mediaPlayer.setTime(startPos);
                }, 400L);
            }
            mediaPlayer.setEventListener(ev -> {
                if (ev.type == MediaPlayer.Event.Playing || ev.type == MediaPlayer.Event.Vout) {
                    runOnUiThread(() -> {
                        if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
                    });
                } else if (ev.type == MediaPlayer.Event.Buffering) {
                    float buf = ev.getBuffering();
                    runOnUiThread(() -> {
                        if (loadingSpinner != null) loadingSpinner.setVisibility(buf < 99f ? View.VISIBLE : View.GONE);
                    });
                } else if (ev.type == MediaPlayer.Event.EncounteredError) {
                    runOnUiThread(() -> {
                        if (loadingSpinner != null) loadingSpinner.setVisibility(View.GONE);
                        Toast.makeText(this, "VLC no pudo abrir este archivo", Toast.LENGTH_LONG).show();
                    });
                } else if (ev.type == MediaPlayer.Event.EndReached) {
                    runOnUiThread(this::finish);
                }
            });
            ui.post(progressTick);
            scheduleHide();
        } catch (Throwable t) {
            Toast.makeText(this, "Error VLC: " + t.getMessage(), Toast.LENGTH_LONG).show();
            finish();
        }
    }

    private void setupGestures(View root) {
        gestureDetector = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                if (screenLocked) {
                    flashUnlock();
                    return true;
                }
                setControlsVisible(!controlsVisible);
                return true;
            }
            @Override public boolean onDoubleTap(MotionEvent e) {
                if (screenLocked) { flashUnlock(); return true; }
                int w = Math.max(1, root.getWidth());
                if (e.getX() < w / 2f) {
                    seekDelta(-10_000L);
                    showTip("⏪ -10s");
                } else {
                    seekDelta(10_000L);
                    showTip("+10s ⏩");
                }
                return true;
            }
        });

        root.setOnTouchListener((v, ev) -> {
            if (screenLocked) {
                if (ev.getAction() == MotionEvent.ACTION_UP) flashUnlock();
                return true;
            }
            gestureDetector.onTouchEvent(ev);
            int w = Math.max(1, v.getWidth());
            int h = Math.max(1, v.getHeight());
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    startX = ev.getX();
                    startY = ev.getY();
                    gestureMode = 0;
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    startBright = lp.screenBrightness < 0f ? 0.5f : lp.screenBrightness;
                    startVolPct = vlcVolumePct;
                    seekStartPos = mediaPlayer != null ? Math.max(0L, mediaPlayer.getTime()) : 0L;
                    seekTargetPos = seekStartPos;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = ev.getX() - startX;
                    float dy = startY - ev.getY();
                    if (gestureMode == 0 && (Math.abs(dx) > dp(24) || Math.abs(dy) > dp(24))) {
                        if (Math.abs(dx) > Math.abs(dy) * 1.4f) gestureMode = 3;
                        else gestureMode = startX < w / 2f ? 1 : 2;
                    }
                    if (gestureMode == 1) {
                        float next = Math.max(0.05f, Math.min(1f, startBright + dy / (h * 0.65f)));
                        WindowManager.LayoutParams p = getWindow().getAttributes();
                        p.screenBrightness = next;
                        getWindow().setAttributes(p);
                        showGesture(R.drawable.ic_p_sun, Math.round(next * 100f) + "%", next);
                    } else if (gestureMode == 2) {
                        int pct = Math.round(Math.max(0f, Math.min(300f, startVolPct + (dy / (h * 0.55f)) * 200f)));
                        vlcVolumePct = pct;
                        if (mediaPlayer != null) mediaPlayer.setVolume(pct);
                        showGesture(R.drawable.ic_p_volume, pct + "%", pct / 300f);
                        updateStatusLine();
                    } else if (gestureMode == 3 && mediaPlayer != null) {
                        long len = mediaPlayer.getLength();
                        long delta = Math.round((dx / w) * 120_000f);
                        seekTargetPos = Math.max(0L, len > 0L ? Math.min(len, seekStartPos + delta) : seekStartPos + delta);
                        String sign = delta >= 0 ? "+" : "";
                        showGesture(delta >= 0 ? R.drawable.ic_p_forward : R.drawable.ic_p_replay,
                            sign + (delta / 1000L) + "s · " + fmt(seekTargetPos),
                            len > 0L ? (float) seekTargetPos / len : 0.5f);
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (gestureMode == 3 && mediaPlayer != null) {
                        mediaPlayer.setTime(seekTargetPos);
                    }
                    if (gestureMode != 0) {
                        ui.removeCallbacks(hideGesture);
                        ui.postDelayed(hideGesture, 650L);
                    }
                    gestureMode = 0;
                    return true;
            }
            return false;
        });
    }

    private void showGesture(int iconRes, String label, float frac) {
        if (gestureBox == null) return;
        ui.removeCallbacks(hideGesture);
        gestureIcon.setImageResource(iconRes);
        gestureText.setText(label);
        int maxH = dp(90);
        FrameLayout.LayoutParams fp = (FrameLayout.LayoutParams) gestureFill.getLayoutParams();
        fp.height = Math.max(0, Math.min(maxH, Math.round(maxH * Math.max(0f, Math.min(1f, frac)))));
        gestureFill.setLayoutParams(fp);
        gestureBox.setVisibility(View.VISIBLE);
    }

    private void updateStatusLine() {
        if (statusSubTv == null) return;
        StringBuilder sb = new StringBuilder("VLC");
        if (SPEEDS[speedIdx] != 1.0f) sb.append(" · ").append(SPEEDS[speedIdx]).append("x");
        if (aspectIdx != 0) sb.append(" · ").append(ASPECT_LABELS[aspectIdx]);
        if (vlcVolumePct != 100) sb.append(" · Vol ").append(vlcVolumePct).append("%");
        if (backgroundAudio) sb.append(" · 2º plano");
        if (mirrorMode) sb.append(" · Espejo");
        statusSubTv.setText(sb.toString());
    }

    private void pickSpeed() {
        String[] labels = new String[SPEEDS.length];
        for (int i = 0; i < SPEEDS.length; i++) labels[i] = SPEEDS[i] + "x" + (i == speedIdx ? "  ✓" : "");
        new AlertDialog.Builder(this)
            .setTitle("Velocidad (VLC)")
            .setItems(labels, (d, which) -> {
                speedIdx = which;
                if (mediaPlayer != null) mediaPlayer.setRate(SPEEDS[which]);
                updateStatusLine();
                showTip("Velocidad " + SPEEDS[which] + "x");
            }).show();
    }

    private void pickAspect() {
        String[] labels = new String[ASPECT_LABELS.length];
        for (int i = 0; i < ASPECT_LABELS.length; i++) labels[i] = ASPECT_LABELS[i] + (i == aspectIdx ? "  ✓" : "");
        new AlertDialog.Builder(this)
            .setTitle("Relación de aspecto y zoom (VLC)")
            .setItems(labels, (d, which) -> {
                aspectIdx = which;
                if (mediaPlayer != null) {
                    String val = ASPECT_VALUES[which];
                    if ("fill".equals(val)) {
                        mediaPlayer.setAspectRatio(null);
                        mediaPlayer.setScale(1.3f);
                    } else if ("original".equals(val)) {
                        mediaPlayer.setAspectRatio(null);
                        mediaPlayer.setScale(1.0f);
                    } else {
                        mediaPlayer.setScale(0f);
                        mediaPlayer.setAspectRatio(val);
                    }
                }
                updateStatusLine();
                showTip(ASPECT_LABELS[which]);
            }).show();
    }

    private void pickVolumeBoost() {
        String[] labels = new String[VOL_LEVELS.length];
        for (int i = 0; i < VOL_LEVELS.length; i++) labels[i] = VOL_LEVELS[i] + "%" + (VOL_LEVELS[i] == vlcVolumePct ? "  ✓" : "");
        new AlertDialog.Builder(this)
            .setTitle("Amplificador de volumen VLC")
            .setItems(labels, (d, which) -> {
                vlcVolumePct = VOL_LEVELS[which];
                if (mediaPlayer != null) mediaPlayer.setVolume(vlcVolumePct);
                updateStatusLine();
                showTip("Volumen " + vlcVolumePct + "%");
            }).show();
    }

    private void showMoreSheet() {
        String[] opts = new String[]{
            "Velocidad: " + SPEEDS[speedIdx] + "x",
            "Aspecto / Zoom: " + ASPECT_LABELS[aspectIdx],
            "Boost volumen: " + vlcVolumePct + "%",
            "Retraso de audio: " + audioDelayMs + " ms (+50 / -50)",
            "Retraso de subtítulos: " + subDelayMs + " ms (+50 / -50)",
            "Temporizador de apagado",
            "Reproducción en 2º plano: " + (backgroundAudio ? "ON" : "OFF"),
            "Decodificación por hardware: " + (hwDecode ? "HW" : "SW"),
            "Ventana flotante (PiP)",
            "Cambiar a motor ExoPlayer"
        };
        new AlertDialog.Builder(this)
            .setTitle("Ajustes VLC")
            .setItems(opts, (d, which) -> {
                switch (which) {
                    case 0: pickSpeed(); break;
                    case 1: pickAspect(); break;
                    case 2: pickVolumeBoost(); break;
                    case 3: adjustDelay(false); break;
                    case 4: adjustDelay(true); break;
                    case 5: pickSleepTimer(); break;
                    case 6:
                        backgroundAudio = !backgroundAudio;
                        updateStatusLine();
                        showTip(backgroundAudio ? "Audio en 2º plano activado" : "Audio en 2º plano desactivado");
                        break;
                    case 7:
                        long curPos = mediaPlayer != null ? Math.max(0L, mediaPlayer.getTime()) : 0L;
                        hwDecode = !hwDecode;
                        releaseVlc();
                        initVlc(curPos);
                        showTip(hwDecode ? "Decodificación HW" : "Decodificación SW");
                        break;
                    case 8: enterPipIfPossible(); break;
                    case 9: switchToExoPlayer(); break;
                }
            }).show();
    }

    private void adjustDelay(boolean subs) {
        String[] opts = {"-250 ms", "-50 ms", "0 ms (Reset)", "+50 ms", "+250 ms"};
        long[] deltas = {-250_000L, -50_000L, 0L, 50_000L, 250_000L};
        new AlertDialog.Builder(this)
            .setTitle(subs ? "Sincronizar subtítulos" : "Sincronizar audio")
            .setItems(opts, (d, w) -> {
                if (mediaPlayer == null) return;
                if (subs) {
                    subDelayMs = w == 2 ? 0L : subDelayMs + deltas[w] / 1000L;
                    mediaPlayer.setSpuDelay(subDelayMs * 1000L);
                    showTip("Subtítulos " + subDelayMs + " ms");
                } else {
                    audioDelayMs = w == 2 ? 0L : audioDelayMs + deltas[w] / 1000L;
                    mediaPlayer.setAudioDelay(audioDelayMs * 1000L);
                    showTip("Audio " + audioDelayMs + " ms");
                }
            }).show();
    }

    private void pickSleepTimer() {
        String[] labels = {"Desactivar", "15 minutos", "30 minutos", "60 minutos"};
        long[] mins = {0, 15, 30, 60};
        new AlertDialog.Builder(this)
            .setTitle("Temporizador de apagado")
            .setItems(labels, (d, w) -> {
                if (sleepRunnable != null) { ui.removeCallbacks(sleepRunnable); sleepRunnable = null; }
                if (mins[w] > 0) {
                    sleepRunnable = () -> {
                        if (mediaPlayer != null && mediaPlayer.isPlaying()) mediaPlayer.pause();
                        showTip("Temporizador finalizado");
                    };
                    ui.postDelayed(sleepRunnable, mins[w] * 60_000L);
                    showTip("Se pausará en " + mins[w] + " min");
                } else {
                    showTip("Temporizador desactivado");
                }
            }).show();
    }

    private void enterPipIfPossible() {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                PictureInPictureParams params = new PictureInPictureParams.Builder()
                    .setAspectRatio(new Rational(16, 9))
                    .build();
                enterPictureInPictureMode(params);
            } catch (Throwable t) {
                Toast.makeText(this, "PiP no disponible", Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void switchToExoPlayer() {
        long pos = mediaPlayer != null ? Math.max(0L, mediaPlayer.getTime()) : 0L;
        Intent in = PlayerActivity.open(this, uriStr, false, new java.util.HashMap<>(), new ArrayList<>(), videoTitle)
            .putExtra("localFile", uriStr.startsWith("file://") || uriStr.startsWith("content://") || uriStr.startsWith("/"))
            .putExtra("castAt", pos);
        startActivity(in);
        finish();
    }

    private void toggleOrientation() {
        boolean isLand = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        setRequestedOrientation(isLand
            ? ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        if (rotateChipIv != null) {
            rotateChipIv.setImageResource(isLand ? R.drawable.ic_p_fullscreen : R.drawable.ic_p_fullscreen_exit);
        }
        scheduleHide();
    }

    @Override public void onNewVideoLayout(IVLCVout vlcVout, int width, int height, int visibleWidth, int visibleHeight, int sarNum, int sarDen) {
        if (width * height == 0) return;
        runOnUiThread(() -> {
            View target = mirrorMode ? mirrorTexture : videoSurface;
            if (mediaPlayer != null && target != null) {
                mediaPlayer.getVLCVout().setWindowSize(target.getWidth(), target.getHeight());
            }
        });
    }

    private void showTrackDialog(boolean subs) {
        if (mediaPlayer == null) return;
        MediaPlayer.TrackDescription[] tracks = subs ? mediaPlayer.getSpuTracks() : mediaPlayer.getAudioTracks();
        if (tracks == null || tracks.length == 0) {
            Toast.makeText(this, subs ? "Sin subtítulos" : "Sin pistas de audio", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] labels = new String[tracks.length];
        for (int i = 0; i < tracks.length; i++) labels[i] = tracks[i].name;
        new AlertDialog.Builder(this)
            .setTitle(subs ? "Subtítulos (VLC)" : "Audio (VLC)")
            .setItems(labels, (d, which) -> {
                if (subs) mediaPlayer.setSpuTrack(tracks[which].id);
                else mediaPlayer.setAudioTrack(tracks[which].id);
                showTip(tracks[which].name);
            })
            .show();
    }

    private void togglePlay() {
        if (mediaPlayer == null) return;
        if (mediaPlayer.isPlaying()) mediaPlayer.pause();
        else mediaPlayer.play();
        scheduleHide();
    }

    private void seekDelta(long deltaMs) {
        if (mediaPlayer == null) return;
        long next = Math.max(0L, mediaPlayer.getTime() + deltaMs);
        mediaPlayer.setTime(next);
        scheduleHide();
    }

    private void toggleLock() {
        screenLocked = !screenLocked;
        if (screenLocked) {
            setControlsVisible(false);
            flashUnlock();
            showTip("Pantalla bloqueada");
        } else {
            ui.removeCallbacks(hideUnlock);
            if (unlockPill != null) unlockPill.setVisibility(View.GONE);
            setControlsVisible(true);
            showTip("Pantalla desbloqueada");
        }
        if (lockChipIv != null) lockChipIv.setColorFilter(screenLocked ? VLC_ORANGE : Color.WHITE);
    }

    private void flashUnlock() {
        if (unlockPill == null) return;
        unlockPill.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideUnlock);
        ui.postDelayed(hideUnlock, 3000L);
    }

    private void showTip(String msg) {
        if (tipTv == null || msg == null) return;
        tipTv.setText(msg);
        tipTv.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideTip);
        ui.postDelayed(hideTip, 1800L);
    }

    private void toggleMirror() {
        mirrorMode = !mirrorMode;
        if (mediaPlayer == null) return;
        try {
            IVLCVout vout = mediaPlayer.getVLCVout();
            vout.detachViews();
            if (mirrorMode) {
                videoSurface.setVisibility(View.GONE);
                mirrorTexture.setVisibility(View.VISIBLE);
                mirrorTexture.setScaleX(-1f);
                vout.setVideoView(mirrorTexture);
                vout.attachViews(this);
                mirrorTexture.post(() -> {
                    if (mediaPlayer != null) mediaPlayer.getVLCVout().setWindowSize(mirrorTexture.getWidth(), mirrorTexture.getHeight());
                });
                if (mirrorChipIv != null) mirrorChipIv.setColorFilter(VLC_ORANGE);
                showTip("Modo espejo activado");
            } else {
                mirrorTexture.setScaleX(1f);
                mirrorTexture.setVisibility(View.GONE);
                videoSurface.setVisibility(View.VISIBLE);
                vout.setVideoView(videoSurface);
                vout.attachViews(this);
                videoSurface.post(() -> {
                    if (mediaPlayer != null) mediaPlayer.getVLCVout().setWindowSize(videoSurface.getWidth(), videoSurface.getHeight());
                });
                if (mirrorChipIv != null) mirrorChipIv.setColorFilter(Color.WHITE);
                showTip("Modo espejo desactivado");
            }
            updateStatusLine();
        } catch (Throwable t) {
            Toast.makeText(this, "Error modo espejo: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
        scheduleHide();
    }

    private void setControlsVisible(boolean show) {
        if (inPipMode && show) return;
        if (screenLocked && show) {
            flashUnlock();
            return;
        }
        controlsVisible = show;
        if (controlsOverlay != null) controlsOverlay.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) scheduleHide();
        else ui.removeCallbacks(autoHide);
    }

    private void scheduleHide() {
        ui.removeCallbacks(autoHide);
        ui.postDelayed(autoHide, 4000L);
    }

    private void hideSystemBars() {
        try {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        } catch (Throwable ignored) { }
    }

    private ImageView circleBtn(int iconRes, int sizeDp, String desc, Runnable click) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(Color.WHITE);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(dp(12), dp(12), dp(12), dp(12));
        iv.setContentDescription(desc);
        iv.setBackground(roundBg(0x33FFFFFF, dp(sizeDp / 2)));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp));
        lp.rightMargin = dp(4);
        iv.setLayoutParams(lp);
        if (click != null) iv.setOnClickListener(v -> click.run());
        return iv;
    }

    private ImageView skipCircle(int iconRes, String desc, Runnable click) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(Color.WHITE);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(dp(14), dp(14), dp(14), dp(14));
        iv.setContentDescription(desc);
        iv.setBackground(roundBg(0x66000000, dp(28)));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(56), dp(56)));
        iv.setOnClickListener(v -> click.run());
        return iv;
    }

    private ImageView chip(int iconRes, String desc, Runnable click) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(Color.WHITE);
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        iv.setPadding(dp(12), dp(12), dp(12), dp(12));
        iv.setContentDescription(desc);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x401A0C00);
        bg.setStroke(dp(1), VLC_ORANGE_STROKE);
        iv.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.rightMargin = dp(10);
        iv.setLayoutParams(lp);
        iv.setOnClickListener(v -> {
            click.run();
            scheduleHide();
        });
        return iv;
    }

    private GradientDrawable roundBg(int color, int radius) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(color);
        gd.setCornerRadius(radius);
        return gd;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static String fmt(long ms) {
        long s = Math.max(0L, ms / 1000L);
        long h = s / 3600L;
        long m = (s % 3600L) / 60L;
        long sec = s % 60L;
        if (h > 0L) return String.format(Locale.US, "%d:%02d:%02d", h, m, sec);
        return String.format(Locale.US, "%d:%02d", m, sec);
    }

    @Override public void onPictureInPictureModeChanged(boolean isInPictureInPictureMode, Configuration newConfig) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig);
        inPipMode = isInPictureInPictureMode;
        if (controlsOverlay != null) controlsOverlay.setVisibility(isInPictureInPictureMode ? View.GONE : (controlsVisible ? View.VISIBLE : View.GONE));
    }

    @Override public void onBackPressed() {
        if (screenLocked) {
            flashUnlock();
            showTip("Pantalla bloqueada");
            return;
        }
        super.onBackPressed();
    }

    @Override protected void onPause() {
        super.onPause();
        if (!inPipMode && !backgroundAudio && mediaPlayer != null && mediaPlayer.isPlaying()) {
            mediaPlayer.pause();
        }
    }

    private void releaseVlc() {
        try {
            if (mediaPlayer != null) {
                mediaPlayer.stop();
                mediaPlayer.getVLCVout().detachViews();
                mediaPlayer.release();
                mediaPlayer = null;
            }
        } catch (Throwable ignored) { }
        try {
            if (libVlc != null) {
                libVlc.release();
                libVlc = null;
            }
        } catch (Throwable ignored) { }
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        releaseVlc();
        super.onDestroy();
    }
}
