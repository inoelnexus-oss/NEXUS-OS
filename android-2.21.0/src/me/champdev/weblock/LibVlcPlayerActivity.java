package me.champdev.weblock;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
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
 * In-app libVLC player backed by the on-demand libVLC module downloaded via OnDemandModules.
 * Uses SurfaceView + IVLCVout directly so zero org.videolan.R XML resources are required.
 */
public class LibVlcPlayerActivity extends Activity implements IVLCVout.OnNewVideoLayoutListener {

    static final String EXTRA_URI = "uri";
    static final String EXTRA_TITLE = "title";
    static final String EXTRA_POS_MS = "pos_ms";

    private LibVLC libVlc;
    private MediaPlayer mediaPlayer;
    private SurfaceView videoSurface;
    private android.view.TextureView mirrorTexture;
    private LinearLayout topBar;
    private LinearLayout bottomBar;
    private LinearLayout unlockPill;
    private SeekBar seekBar;
    private TextView timeTv;
    private ImageButton playPauseBtn;
    private ImageButton mirrorBtn;
    private boolean controlsVisible = true;
    private boolean userSeeking;
    private boolean screenLocked;
    private boolean mirrorMode;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Runnable hideUnlock = () -> { if (unlockPill != null) unlockPill.setVisibility(View.GONE); };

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
                long pos = mediaPlayer.getTime();
                if (len > 0L) {
                    seekBar.setProgress((int) Math.min(1000L, (pos * 1000L) / len));
                    timeTv.setText(fmt(pos) + " / " + fmt(len));
                } else {
                    timeTv.setText(fmt(pos));
                }
                playPauseBtn.setImageResource(mediaPlayer.isPlaying() ? R.drawable.ic_pb_pause : R.drawable.ic_pb_play);
            }
            ui.postDelayed(this, 500L);
        }
    };

    private final Runnable autoHide = () -> setControlsVisible(false);

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        String uriStr = getIntent().getStringExtra(EXTRA_URI);
        String title = getIntent().getStringExtra(EXTRA_TITLE);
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
        mirrorTexture = new android.view.TextureView(this);
        mirrorTexture.setVisibility(View.GONE);
        root.addView(mirrorTexture, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));

        root.setOnClickListener(v -> {
            if (screenLocked) {
                flashUnlock();
                return;
            }
            setControlsVisible(!controlsVisible);
        });

        // Top overlay bar
        topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(0x99000000);
        int p12 = dp(12);
        topBar.setPadding(p12, dp(28), p12, p12);

        ImageButton back = iconBtn(R.drawable.ic_p_close, "Cerrar", v -> finish());
        topBar.addView(back);

        TextView titleTv = new TextView(this);
        titleTv.setText((title == null || title.isEmpty()) ? "VLC" : title);
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(15f);
        titleTv.setSingleLine();
        titleTv.setPadding(dp(8), 0, dp(8), 0);
        topBar.addView(titleTv, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView exoBtn = new TextView(this);
        exoBtn.setText("ExoPlayer");
        exoBtn.setTextColor(0xFF38BDF8);
        exoBtn.setTextSize(12f);
        exoBtn.setGravity(Gravity.CENTER);
        exoBtn.setMinimumHeight(dp(48));
        exoBtn.setPadding(dp(10), 0, dp(10), 0);
        exoBtn.setOnClickListener(v -> {
            long pos = mediaPlayer != null ? Math.max(0L, mediaPlayer.getTime()) : 0L;
            Intent in = PlayerActivity.open(this, uriStr, false, new java.util.HashMap<>(), new ArrayList<>(), title == null ? "" : title)
                .putExtra("localFile", uriStr.startsWith("file://") || uriStr.startsWith("content://") || uriStr.startsWith("/"))
                .putExtra("castAt", pos);
            startActivity(in);
            finish();
        });
        topBar.addView(exoBtn);

        mirrorBtn = iconBtn(R.drawable.ic_mirror_flip, "Modo espejo", v -> toggleMirror());
        ImageButton lockBtn = iconBtn(R.drawable.ic_lock_closed, "Bloquear pantalla", v -> toggleLock());
        ImageButton audioBtn = iconBtn(R.drawable.ic_p_audio, "Audio", v -> showTrackDialog(false));
        ImageButton subBtn = iconBtn(R.drawable.ic_p_subs, "Subtítulos", v -> showTrackDialog(true));
        topBar.addView(mirrorBtn);
        topBar.addView(lockBtn);
        topBar.addView(audioBtn);
        topBar.addView(subBtn);
        root.addView(topBar, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        unlockPill = new LinearLayout(this);
        unlockPill.setOrientation(LinearLayout.HORIZONTAL);
        unlockPill.setGravity(Gravity.CENTER_VERTICAL);
        unlockPill.setPadding(dp(16), dp(10), dp(18), dp(10));
        unlockPill.setMinimumHeight(dp(48));
        android.graphics.drawable.GradientDrawable upBg = new android.graphics.drawable.GradientDrawable();
        upBg.setCornerRadius(dp(24));
        upBg.setColor(0xD90B1120);
        upBg.setStroke(dp(1), 0x80FBBF24);
        unlockPill.setBackground(upBg);
        android.widget.ImageView upIv = new android.widget.ImageView(this);
        upIv.setImageResource(R.drawable.ic_lock_closed);
        upIv.setColorFilter(0xFFFBBF24);
        upIv.setContentDescription("Desbloquear pantalla");
        LinearLayout.LayoutParams ulpIcon = new LinearLayout.LayoutParams(dp(20), dp(20));
        ulpIcon.rightMargin = dp(8);
        unlockPill.addView(upIv, ulpIcon);
        TextView upTv = new TextView(this);
        upTv.setText("Desbloquear");
        upTv.setTextColor(Color.WHITE);
        upTv.setTextSize(13.5f);
        unlockPill.addView(upTv);
        unlockPill.setOnClickListener(v -> toggleLock());
        unlockPill.setVisibility(View.GONE);
        FrameLayout.LayoutParams upLp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER_HORIZONTAL | Gravity.TOP);
        upLp.topMargin = dp(48);
        root.addView(unlockPill, upLp);

        // Bottom overlay bar
        bottomBar = new LinearLayout(this);
        bottomBar.setOrientation(LinearLayout.VERTICAL);
        bottomBar.setBackgroundColor(0x99000000);
        bottomBar.setPadding(p12, dp(10), p12, dp(24));

        seekBar = new SeekBar(this);
        seekBar.setMax(1000);
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar sb, int prog, boolean fromUser) { }
            @Override public void onStartTrackingTouch(SeekBar sb) { userSeeking = true; }
            @Override public void onStopTrackingTouch(SeekBar sb) {
                userSeeking = false;
                if (mediaPlayer != null) {
                    long len = mediaPlayer.getLength();
                    if (len > 0L) mediaPlayer.setTime((len * sb.getProgress()) / 1000L);
                }
                scheduleHide();
            }
        });
        bottomBar.addView(seekBar, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout ctrl = new LinearLayout(this);
        ctrl.setGravity(Gravity.CENTER_VERTICAL);
        timeTv = new TextView(this);
        timeTv.setTextColor(0xFFE2E8F0);
        timeTv.setTextSize(12f);
        timeTv.setText("0:00");
        ctrl.addView(timeTv, new LinearLayout.LayoutParams(0, -2, 1f));

        ctrl.addView(iconBtn(R.drawable.ic_p_replay, "-10s", v -> seekDelta(-10_000L)));
        playPauseBtn = iconBtn(R.drawable.ic_pb_pause, "Pausa", v -> togglePlay());
        ctrl.addView(playPauseBtn);
        ctrl.addView(iconBtn(R.drawable.ic_p_speed, "+10s", v -> seekDelta(10_000L)));
        bottomBar.addView(ctrl, new LinearLayout.LayoutParams(-1, -2));
        root.addView(bottomBar, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        setContentView(root);

        try {
            ArrayList<String> opts = new ArrayList<>();
            opts.add("--network-caching=2000");
            opts.add("--file-caching=1500");
            opts.add("--avcodec-hw=any");
            libVlc = new LibVLC(this, opts);
            mediaPlayer = new MediaPlayer(libVlc);
            IVLCVout vout = mediaPlayer.getVLCVout();
            vout.setVideoView(videoSurface);
            vout.attachViews(this);
            videoSurface.post(() -> {
                if (mediaPlayer != null) {
                    mediaPlayer.getVLCVout().setWindowSize(videoSurface.getWidth(), videoSurface.getHeight());
                }
            });

            Uri uri = Uri.parse(uriStr);
            Media media = (uriStr.startsWith("http://") || uriStr.startsWith("https://") || uriStr.startsWith("rtsp://") || uriStr.startsWith("content://") || uriStr.startsWith("file://"))
                ? new Media(libVlc, uri)
                : new Media(libVlc, uriStr);
            media.setHWDecoderEnabled(true, false);
            mediaPlayer.setMedia(media);
            media.release();
            mediaPlayer.play();
            if (startPos > 0L) {
                ui.postDelayed(() -> {
                    if (mediaPlayer != null) mediaPlayer.setTime(startPos);
                }, 400L);
            }
            mediaPlayer.setEventListener(ev -> {
                if (ev.type == MediaPlayer.Event.EncounteredError) {
                    runOnUiThread(() -> Toast.makeText(this, "VLC no pudo abrir este archivo", Toast.LENGTH_LONG).show());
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

    @Override public void onNewVideoLayout(IVLCVout vlcVout, int width, int height, int visibleWidth, int visibleHeight, int sarNum, int sarDen) {
        if (width * height == 0 || videoSurface == null) return;
        runOnUiThread(() -> {
            if (mediaPlayer != null) {
                mediaPlayer.getVLCVout().setWindowSize(videoSurface.getWidth(), videoSurface.getHeight());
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
            .setTitle(subs ? "Subtítulos" : "Audio")
            .setItems(labels, (d, which) -> {
                if (subs) mediaPlayer.setSpuTrack(tracks[which].id);
                else mediaPlayer.setAudioTrack(tracks[which].id);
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
            Toast.makeText(this, "Pantalla bloqueada", Toast.LENGTH_SHORT).show();
        } else {
            ui.removeCallbacks(hideUnlock);
            if (unlockPill != null) unlockPill.setVisibility(View.GONE);
            setControlsVisible(true);
            Toast.makeText(this, "Pantalla desbloqueada", Toast.LENGTH_SHORT).show();
        }
    }

    private void flashUnlock() {
        if (unlockPill == null) return;
        unlockPill.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideUnlock);
        ui.postDelayed(hideUnlock, 3000L);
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
                if (mirrorBtn != null) mirrorBtn.setColorFilter(0xFF38BDF8);
                Toast.makeText(this, "Modo espejo activado", Toast.LENGTH_SHORT).show();
            } else {
                mirrorTexture.setScaleX(1f);
                mirrorTexture.setVisibility(View.GONE);
                videoSurface.setVisibility(View.VISIBLE);
                vout.setVideoView(videoSurface);
                vout.attachViews(this);
                videoSurface.post(() -> {
                    if (mediaPlayer != null) mediaPlayer.getVLCVout().setWindowSize(videoSurface.getWidth(), videoSurface.getHeight());
                });
                if (mirrorBtn != null) mirrorBtn.setColorFilter(Color.WHITE);
                Toast.makeText(this, "Modo espejo desactivado", Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable t) {
            Toast.makeText(this, "Error modo espejo: " + t.getMessage(), Toast.LENGTH_SHORT).show();
        }
        scheduleHide();
    }

    private void setControlsVisible(boolean show) {
        if (screenLocked && show) {
            flashUnlock();
            return;
        }
        controlsVisible = show;
        int vis = show ? View.VISIBLE : View.GONE;
        if (topBar != null) topBar.setVisibility(vis);
        if (bottomBar != null) bottomBar.setVisibility(vis);
        if (show) scheduleHide();
        else ui.removeCallbacks(autoHide);
    }

    private void scheduleHide() {
        ui.removeCallbacks(autoHide);
        ui.postDelayed(autoHide, 4000L);
    }

    private ImageButton iconBtn(int iconRes, String desc, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(iconRes);
        b.setColorFilter(Color.WHITE);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setContentDescription(desc);
        int sz = dp(48);
        b.setLayoutParams(new LinearLayout.LayoutParams(sz, sz));
        b.setOnClickListener(click);
        return b;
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

    @Override public void onBackPressed() {
        if (screenLocked) {
            flashUnlock();
            Toast.makeText(this, "Pantalla bloqueada", Toast.LENGTH_SHORT).show();
            return;
        }
        super.onBackPressed();
    }

    @Override protected void onPause() {
        super.onPause();
        if (mediaPlayer != null && mediaPlayer.isPlaying()) mediaPlayer.pause();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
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
        super.onDestroy();
    }
}
