package me.champdev.weblock;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.view.HapticFeedbackConstants;
import android.view.View;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * Ambient background music (soft volume while browsing, auto-muted/paused during video/series/movie/intro playback)
 * and entertaining SoundPool + haptic feedback for modern touches and gestures across the app & player.
 */
final class AppAudioEngine {
    static final String PREF_BGM_ON = "pref_bgm_enabled";
    static final String PREF_SFX_ON = "pref_sfx_enabled";
    static final float DEFAULT_BGM_VOL = 0.14f;   // Soft ambient background level, never loud

    private static final Set<String> suppressors = Collections.synchronizedSet(new HashSet<>());
    private static MediaPlayer bgmPlayer;
    private static SoundPool soundPool;
    private static int sfxTap, sfxSwipe, sfxOn, sfxOff, sfxBoost, sfxUnlock;
    private static volatile boolean sfxLoaded;
    private static volatile boolean appInForeground;

    private AppAudioEngine() { }

    static boolean isBgmEnabled() {
        return App.prefs == null || App.prefs.getBoolean(PREF_BGM_ON, true);
    }

    static void setBgmEnabled(boolean on) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_BGM_ON, on).apply();
        if (!on) pauseBgm();
        else syncBgmState();
    }

    static boolean isSfxEnabled() {
        return App.prefs == null || App.prefs.getBoolean(PREF_SFX_ON, true);
    }

    static void setSfxEnabled(boolean on) {
        if (App.prefs != null) App.prefs.edit().putBoolean(PREF_SFX_ON, on).apply();
    }

    static boolean isBgmSuppressed() {
        return !suppressors.isEmpty();
    }

    static void setAppForeground(boolean fg) {
        appInForeground = fg;
        if (!fg) pauseBgm();
        else syncBgmState();
    }

    /** Suppresses (pauses) BGM whenever watching a video, movie, series, YouTube, IPTV, or Intro. */
    static void setPlaybackActive(String tag, boolean active) {
        if (tag == null) return;
        if (active) {
            suppressors.add(tag);
            pauseBgm();
        } else {
            suppressors.remove(tag);
            syncBgmState();
        }
    }

    static synchronized void syncBgmState() {
        if (App.app == null) return;
        if (!appInForeground || !isBgmEnabled() || !suppressors.isEmpty()) {
            pauseBgm();
            return;
        }
        try {
            AudioManager am = (AudioManager) App.app.getSystemService(Context.AUDIO_SERVICE);
            if (am != null && am.getRingerMode() == AudioManager.RINGER_MODE_SILENT) {
                pauseBgm();
                return;
            }
            if (bgmPlayer == null) {
                MediaPlayer mp = new MediaPlayer();
                try {
                    AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build();
                    mp.setAudioAttributes(attrs);
                    try (android.content.res.AssetFileDescriptor afd = App.app.getResources().openRawResourceFd(R.raw.nexus_bgm)) {
                        if (afd == null) {
                            mp.release();
                            return;
                        }
                        mp.setDataSource(afd.getFileDescriptor(), afd.getStartOffset(), afd.getLength());
                    }
                    mp.setLooping(true);
                    mp.setVolume(DEFAULT_BGM_VOL, DEFAULT_BGM_VOL);
                    mp.setOnErrorListener((player, what, extra) -> {
                        releaseBgm();
                        return true;
                    });
                    mp.prepare();
                    bgmPlayer = mp;
                } catch (Throwable createErr) {
                    try { mp.release(); } catch (Throwable ignored) { }
                    return;
                }
            }
            if (!bgmPlayer.isPlaying()) {
                bgmPlayer.setVolume(DEFAULT_BGM_VOL, DEFAULT_BGM_VOL);
                bgmPlayer.start();
            }
        } catch (Throwable ignored) { }
    }

    static synchronized void pauseBgm() {
        if (bgmPlayer != null) {
            try {
                if (bgmPlayer.isPlaying()) bgmPlayer.pause();
            } catch (Throwable ignored) { }
        }
    }

    static synchronized void releaseBgm() {
        if (bgmPlayer != null) {
            try {
                if (bgmPlayer.isPlaying()) bgmPlayer.stop();
            } catch (Throwable ignored) { }
            try { bgmPlayer.release(); } catch (Throwable ignored) { }
            bgmPlayer = null;
        }
    }

    static boolean isBgmActuallyPlaying() {
        try {
            return bgmPlayer != null && bgmPlayer.isPlaying();
        } catch (Throwable t) {
            return false;
        }
    }

    private static synchronized void ensureSfx() {
        if (sfxLoaded || App.app == null) return;
        try {
            AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build();
            soundPool = new SoundPool.Builder().setMaxStreams(4).setAudioAttributes(attrs).build();
            sfxTap = soundPool.load(App.app, R.raw.sfx_tap, 1);
            sfxSwipe = soundPool.load(App.app, R.raw.sfx_swipe, 1);
            sfxOn = soundPool.load(App.app, R.raw.sfx_toggle_on, 1);
            sfxOff = soundPool.load(App.app, R.raw.sfx_toggle_off, 1);
            sfxBoost = soundPool.load(App.app, R.raw.sfx_boost, 1);
            sfxUnlock = soundPool.load(App.app, R.raw.sfx_unlock, 1);
            sfxLoaded = true;
        } catch (Throwable ignored) { }
    }

    private static void playSample(int id, float vol, View hapticView, int hapticConst) {
        if (hapticView != null) {
            try { hapticView.performHapticFeedback(hapticConst); } catch (Throwable ignored) { }
        }
        if (!isSfxEnabled() || App.app == null) return;
        try {
            ensureSfx();
            if (soundPool != null && id != 0) {
                soundPool.play(id, vol, vol, 1, 0, 1.0f);
            }
        } catch (Throwable ignored) { }
    }

    static void playTap(View v) {
        playSample(sfxTap, 0.35f, v, HapticFeedbackConstants.KEYBOARD_TAP);
    }

    static void playSwipe(View v) {
        playSample(sfxSwipe, 0.36f, v, HapticFeedbackConstants.CLOCK_TICK);
    }

    static void playToggle(View v, boolean on) {
        playSample(on ? sfxOn : sfxOff, 0.42f, v, HapticFeedbackConstants.CONTEXT_CLICK);
    }

    static void playBoost(View v) {
        playSample(sfxBoost, 0.45f, v, HapticFeedbackConstants.LONG_PRESS);
    }

    static void playUnlock(View v) {
        playSample(sfxUnlock, 0.50f, v, HapticFeedbackConstants.LONG_PRESS);
    }
}
