package me.champdev.weblock;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.graphics.SurfaceTexture;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;

/**
 * Crunchyroll-Premium-inspired vertical full-screen NEXUS OS startup intro video bumper (H.264 + stereo anime chime).
 * Plays once per cold app launch when enabled in Settings, or on-demand via replayIntent().
 */
public class IntroActivity extends Activity {
    private static final String PREF_INTRO_ENABLED = "pref_startup_intro";
    private static final String EXTRA_REPLAY = "replay_intro";
    private static volatile boolean playedThisLaunch = false;

    private ExoPlayer player;
    private TextureView textureView;
    private FrameLayout root;
    private volatile boolean exiting = false;
    private volatile boolean replayMode = false;
    private float videoAspect = 9f / 16f;
    private final Runnable autoNextTask = () -> {
        if (!exiting) goNext(replayMode);
    };

    static boolean isEnabled() {
        return App.prefs == null || App.prefs.getBoolean(PREF_INTRO_ENABLED, true);
    }

    static void setEnabled(boolean on) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_INTRO_ENABLED, on).apply();
    }

    static Intent replayIntent(Context c) {
        return new Intent(c, IntroActivity.class).putExtra(EXTRA_REPLAY, true);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        boolean replay = getIntent().getBooleanExtra(EXTRA_REPLAY, false);
        replayMode = replay;

        if (!replay && (!isEnabled() || playedThisLaunch)) {
            goNext(false);
            return;
        }
        if (!replay) playedThisLaunch = true;

        AppAudioEngine.setPlaybackActive("intro", true);
        if (!App.tv) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams wlp = getWindow().getAttributes();
            wlp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(wlp);
        }
        getWindow().getDecorView().setSystemUiVisibility(
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);

        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF040711);

        textureView = new TextureView(this);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER);
        root.addView(textureView, slp);

        TextView skip = new TextView(this);
        skip.setText("Saltar");
        skip.setTextColor(Color.WHITE);
        skip.setTextSize(13f);
        skip.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        int hp = Home.dp(this, 16), vp = Home.dp(this, 10);
        skip.setPadding(hp, vp, hp, vp);
        skip.setMinHeight(Home.dp(this, 48));
        skip.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x99111827);
        bg.setStroke(Math.max(1, Home.dp(this, 1)), 0x8838BDF8);
        bg.setCornerRadius(Home.dp(this, 24));
        skip.setBackground(bg);
        skip.setFocusable(true);
        skip.setClickable(true);
        skip.setAlpha(0f);
        skip.setOnClickListener(v -> {
            AppAudioEngine.playTap(v);
            goNext(replay);
        });

        FrameLayout.LayoutParams klp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        klp.setMargins(0, 0, Home.dp(this, 22), Home.dp(this, 36));
        root.addView(skip, klp);

        root.setOnClickListener(v -> goNext(replay));
        setContentView(root);

        skip.animate().alpha(1f).setStartDelay(300).setDuration(280).start();

        textureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                startVideo(replay);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
                fitSurface(videoAspect);
            }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) { }
        });

        // Safety fallback for the ~9s uploaded Nexus_OS_intro video; Player.STATE_ENDED advances immediately when done.
        App.main.postDelayed(autoNextTask, 14000);
    }

    /** Full-screen edge-to-edge aspect-fill on portrait phones (zero black bars), aspect-fit on wide TVs. */
    private void fitSurface(float aspect) {
        if (root == null || textureView == null || aspect <= 0f) return;
        int rw = root.getWidth(), rh = root.getHeight();
        if (rw <= 0 || rh <= 0) {
            rw = getResources().getDisplayMetrics().widthPixels;
            rh = getResources().getDisplayMetrics().heightPixels;
        }
        if (rw <= 0 || rh <= 0) return;
        float viewAspect = rw / (float) rh;
        int w, h;
        if (!App.tv) {
            // Vertical full-screen edge-to-edge crop fill on phones
            if (viewAspect > aspect) {
                w = rw;
                h = Math.round(rw / aspect);
            } else {
                h = rh;
                w = Math.round(rh * aspect);
            }
        } else {
            if (viewAspect > aspect) {
                w = Math.round(rh * aspect);
                h = rh;
            } else {
                w = rw;
                h = Math.round(rw / aspect);
            }
        }
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) textureView.getLayoutParams();
        if (lp != null && (lp.width != w || lp.height != h)) {
            lp.width = w;
            lp.height = h;
            lp.gravity = Gravity.CENTER;
            textureView.setLayoutParams(lp);
        }
    }

    private void startVideo(boolean replay) {
        if (exiting || player != null) return;
        try {
            player = new ExoPlayer.Builder(this).build();
            player.setAudioAttributes(
                new AudioAttributes.Builder()
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .setUsage(C.USAGE_MEDIA)
                    .build(),
                false);
            player.setVideoScalingMode(C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING);
            player.setVideoTextureView(textureView);
            player.addListener(new Player.Listener() {
                @Override public void onVideoSizeChanged(VideoSize videoSize) {
                    if (videoSize.width > 0 && videoSize.height > 0) {
                        videoAspect = videoSize.width / (float) videoSize.height;
                        fitSurface(videoAspect);
                    }
                }
                @Override public void onPlaybackStateChanged(int state) {
                    if (state == Player.STATE_ENDED) goNext(replay);
                }
                @Override public void onPlayerError(PlaybackException error) {
                    goNext(replay);
                }
            });
            Uri uri = Uri.parse("android.resource://" + getPackageName() + "/" + R.raw.nexus_intro);
            player.setMediaItem(MediaItem.fromUri(uri));
            player.prepare();
            player.play();
        } catch (Throwable t) {
            goNext(replay);
        }
    }

    private void goNext(boolean replay) {
        if (exiting) return;
        exiting = true;
        App.main.removeCallbacks(autoNextTask);
        releasePlayer();
        AppAudioEngine.setPlaybackActive("intro", false);
        if (!replay) {
            startActivity(new Intent(this, Home.class));
        }
        finish();
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out);
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.stop(); } catch (Throwable ignored) { }
            try { player.release(); } catch (Throwable ignored) { }
            player = null;
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER
            || keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
            goNext(getIntent().getBooleanExtra(EXTRA_REPLAY, false));
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override protected void onDestroy() {
        App.main.removeCallbacks(autoNextTask);
        releasePlayer();
        AppAudioEngine.setPlaybackActive("intro", false);
        super.onDestroy();
    }
}
