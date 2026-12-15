package me.champdev.weblock;

import android.media.audiofx.BassBoost;
import android.media.audiofx.DynamicsProcessing;
import android.media.audiofx.Equalizer;
import android.media.audiofx.LoudnessEnhancer;
import android.media.audiofx.Virtualizer;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Distortion-free 100%-300% Volume Booster + 5-Band Equalizer + BassBoost + 3D Virtualizer
 * controller for NEXUS Player's built-in audio stage.
 * Uses soft-knee logarithmic headroom clamping above 200% and optional DynamicsProcessing
 * limiter (API 28+) so speaker clipping and harsh distortion are eliminated.
 */
final class LocalAudioFx {

    private static final String PREF_FX = "nexus_audio_fx_v1";

    static final String[] PRESET_NAMES = {
        "Normal", "Bajos Profundos", "Pop", "Rock", "Clásica", "Urbano / Reggaetón", "Podcast / Voz", "Personalizado"
    };

    // Preset offsets in millibels (5 bands: ~60Hz, 230Hz, 910Hz, 3.6kHz, 14kHz)
    private static final int[][] PRESET_BANDS_MB = {
        {0, 0, 0, 0, 0},             // Normal
        {520, 340, 40, -60, 80},     // Bajos Profundos
        {-120, 220, 340, 260, -80},  // Pop
        {380, 200, -140, 280, 420},  // Rock
        {240, 140, -40, 180, 320},   // Clásica
        {480, 260, -80, 180, 340},   // Urbano / Reggaetón
        {-260, 60, 420, 380, 120},   // Podcast / Voz
        {0, 0, 0, 0, 0}              // Personalizado (reads userBandsMb)
    };

    private int volumePercent = 100; // 100..300
    private int presetIndex = 0;
    private int bassStrength = 0;    // 0..1000
    private int virtStrength = 0;    // 0..1000
    private final int[] userBandsMb = new int[]{0, 0, 0, 0, 0};

    private int attachedSessionId = 0;
    private LoudnessEnhancer loudness;
    private Equalizer equalizer;
    private BassBoost bassBoost;
    private Virtualizer virtualizer;
    private Object dynamicsProc; // DynamicsProcessing on API 28+

    LocalAudioFx() {
        load();
    }

    /**
     * Pure distortion-safe gain curve:
     * 100% -> 0 mB (unity)
     * 100%..200% -> linear 0..1000 mB
     * 200%..300% -> smooth logarithmic taper 1000..1550 mB to prevent digital square-wave clipping.
     */
    static int computeSafeBoostMb(int volumePercent) {
        int clamped = Math.max(100, Math.min(300, volumePercent));
        if (clamped <= 100) return 0;
        if (clamped <= 200) return (clamped - 100) * 10;
        double t = (clamped - 200) / 100.0;
        return 1000 + (int) Math.round(550.0 * Math.log1p(t * 2.0) / Math.log1p(2.0));
    }

    void attach(int audioSessionId) {
        release();
        if (audioSessionId <= 0) return;
        attachedSessionId = audioSessionId;
        try {
            loudness = new LoudnessEnhancer(audioSessionId);
        } catch (Throwable ignored) { loudness = null; }
        try {
            equalizer = new Equalizer(0, audioSessionId);
        } catch (Throwable ignored) { equalizer = null; }
        try {
            bassBoost = new BassBoost(0, audioSessionId);
        } catch (Throwable ignored) { bassBoost = null; }
        try {
            virtualizer = new Virtualizer(0, audioSessionId);
        } catch (Throwable ignored) { virtualizer = null; }
        if (Build.VERSION.SDK_INT >= 28) {
            try {
                DynamicsProcessing.Config cfg = new DynamicsProcessing.Config.Builder(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION, 2,
                    true, 5, true, 5, false, 0, true).build();
                DynamicsProcessing dp = new DynamicsProcessing(0, audioSessionId, cfg);
                dp.setEnabled(true);
                dynamicsProc = dp;
            } catch (Throwable ignored) { dynamicsProc = null; }
        }
        apply();
    }

    void release() {
        attachedSessionId = 0;
        if (loudness != null) { try { loudness.release(); } catch (Throwable ignored) { } loudness = null; }
        if (equalizer != null) { try { equalizer.release(); } catch (Throwable ignored) { } equalizer = null; }
        if (bassBoost != null) { try { bassBoost.release(); } catch (Throwable ignored) { } bassBoost = null; }
        if (virtualizer != null) { try { virtualizer.release(); } catch (Throwable ignored) { } virtualizer = null; }
        if (dynamicsProc != null && Build.VERSION.SDK_INT >= 28) {
            try { ((DynamicsProcessing) dynamicsProc).release(); } catch (Throwable ignored) { }
            dynamicsProc = null;
        }
    }

    void apply() {
        int safeMb = computeSafeBoostMb(volumePercent);
        if (loudness != null) {
            try {
                loudness.setTargetGain(safeMb);
                loudness.setEnabled(safeMb > 0);
            } catch (Throwable ignored) { }
        }
        if (dynamicsProc != null && Build.VERSION.SDK_INT >= 28) {
            try {
                DynamicsProcessing dp = (DynamicsProcessing) dynamicsProc;
                float over200 = Math.max(0f, (volumePercent - 160f) / 140f);
                float[] preFreq = {65f, 160f, 650f, 2600f, 10000f};
                float[] preGain = {-3.2f * over200, -1.4f * over200, 0f, 0.8f * over200, -0.9f * over200};
                DynamicsProcessing.Eq preEq = new DynamicsProcessing.Eq(true, true, 5);
                for (int i = 0; i < 5; i++) {
                    preEq.setBand(i, new DynamicsProcessing.EqBand(true, preFreq[i], preGain[i]));
                }
                dp.setPreEqAllChannelsTo(preEq);

                float[] mbcFreq = {110f, 340f, 1150f, 4000f, 11500f};
                DynamicsProcessing.Mbc mbc = new DynamicsProcessing.Mbc(true, true, 5);
                for (int i = 0; i < 5; i++) {
                    float thresh = i == 0 ? (-18f - 4f * over200) : (i == 4 ? -16f : -14f - 2f * over200);
                    float ratio = i == 0 ? (2.4f + 0.8f * over200) : 2.1f;
                    mbc.setBand(i, new DynamicsProcessing.MbcBand(
                        true, mbcFreq[i], 3.0f, 80.0f, ratio, thresh, 6.0f, -75.0f, 1.0f, 0.0f, 0.0f));
                }
                dp.setMbcAllChannelsTo(mbc);

                dp.setLimiterAllChannelsTo(new DynamicsProcessing.Limiter(
                    true, true, 0, 0.5f, 50.0f, 12.0f, -1.2f, 0.0f));
                dp.setEnabled(true);
            } catch (Throwable ignored) { }
        }
        if (equalizer != null) {
            try {
                short bands = equalizer.getNumberOfBands();
                short[] range = equalizer.getBandLevelRange();
                short minLv = range[0], maxLv = range[1];
                int[] target = presetIndex == PRESET_NAMES.length - 1
                    ? userBandsMb
                    : PRESET_BANDS_MB[Math.max(0, Math.min(presetIndex, PRESET_BANDS_MB.length - 1))];
                // Mild protective edge trim when boost > 200% to eliminate speaker buzz
                int edgeTrim = volumePercent > 200 ? ((volumePercent - 200) * 140) / 100 : 0;
                for (short b = 0; b < bands; b++) {
                    int idx = Math.min(target.length - 1, Math.round((b * (target.length - 1f)) / Math.max(1, bands - 1)));
                    int mb = target[idx];
                    if (b == 0 || b == bands - 1) mb -= edgeTrim;
                    short clamped = (short) Math.max(minLv, Math.min(maxLv, mb));
                    equalizer.setBandLevel(b, clamped);
                }
                equalizer.setEnabled(true);
            } catch (Throwable ignored) { }
        }
        if (bassBoost != null) {
            try {
                if (bassBoost.getStrengthSupported()) {
                    // Gently taper extreme bass when boosted close to 300%
                    int effBass = volumePercent > 240 ? Math.min(bassStrength, 720) : bassStrength;
                    bassBoost.setStrength((short) Math.max(0, Math.min(1000, effBass)));
                }
                bassBoost.setEnabled(bassStrength > 0);
            } catch (Throwable ignored) { }
        }
        if (virtualizer != null) {
            try {
                if (virtualizer.getStrengthSupported()) {
                    virtualizer.setStrength((short) Math.max(0, Math.min(1000, virtStrength)));
                }
                virtualizer.setEnabled(virtStrength > 0);
            } catch (Throwable ignored) { }
        }
    }

    int getVolumePercent() { return volumePercent; }
    void setVolumePercent(int pct) {
        volumePercent = Math.max(100, Math.min(300, pct));
        save();
        apply();
    }

    int getPresetIndex() { return presetIndex; }
    void setPresetIndex(int idx) {
        presetIndex = Math.max(0, Math.min(PRESET_NAMES.length - 1, idx));
        save();
        apply();
    }

    int getBandLevelMb(int bandIdx) {
        int i = Math.max(0, Math.min(4, bandIdx));
        if (presetIndex < PRESET_BANDS_MB.length - 1) return PRESET_BANDS_MB[presetIndex][i];
        return userBandsMb[i];
    }

    void setUserBandMb(int bandIdx, int mb) {
        int i = Math.max(0, Math.min(4, bandIdx));
        if (presetIndex != PRESET_NAMES.length - 1) {
            int[] base = PRESET_BANDS_MB[Math.max(0, Math.min(presetIndex, PRESET_BANDS_MB.length - 1))];
            System.arraycopy(base, 0, userBandsMb, 0, 5);
            presetIndex = PRESET_NAMES.length - 1;
        }
        userBandsMb[i] = Math.max(-1200, Math.min(1200, mb));
        save();
        apply();
    }

    int getBassStrength() { return bassStrength; }
    void setBassStrength(int val) {
        bassStrength = Math.max(0, Math.min(1000, val));
        save();
        apply();
    }

    int getVirtualizerStrength() { return virtStrength; }
    void setVirtualizerStrength(int val) {
        virtStrength = Math.max(0, Math.min(1000, val));
        save();
        apply();
    }

    private void load() {
        if (App.prefs == null) return;
        try {
            String raw = App.prefs.getString(PREF_FX, "");
            if (raw.isEmpty()) return;
            JSONObject o = new JSONObject(raw);
            volumePercent = Math.max(100, Math.min(300, o.optInt("vol", 100)));
            presetIndex = Math.max(0, Math.min(PRESET_NAMES.length - 1, o.optInt("preset", 0)));
            bassStrength = Math.max(0, Math.min(1000, o.optInt("bass", 0)));
            virtStrength = Math.max(0, Math.min(1000, o.optInt("virt", 0)));
            JSONArray bands = o.optJSONArray("bands");
            for (int i = 0; bands != null && i < Math.min(5, bands.length()); i++) {
                userBandsMb[i] = bands.optInt(i, 0);
            }
        } catch (Exception ignored) { }
    }

    private void save() {
        if (App.prefs == null) return;
        try {
            JSONArray bands = new JSONArray();
            for (int v : userBandsMb) bands.put(v);
            App.prefs.edit().putString(PREF_FX, new JSONObject()
                .put("vol", volumePercent)
                .put("preset", presetIndex)
                .put("bass", bassStrength)
                .put("virt", virtStrength)
                .put("bands", bands)
                .toString()).apply();
        } catch (Exception ignored) { }
    }
}
